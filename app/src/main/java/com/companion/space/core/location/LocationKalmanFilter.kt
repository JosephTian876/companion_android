package com.companion.space.core.location

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Output of [LocationKalmanFilter.process].
 */
data class KalmanFilteredFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val speedMps: Float,
    val timestampMs: Long,
    val rejectedAsOutlier: Boolean = false,
    val mahalanobisDistance: Double = 0.0,
    val wasReset: Boolean = false,
    val effectiveDisplacementMeters: Double = 0.0,
    val stationaryAnchorLocked: Boolean = false,
)

/**
 * Lightweight 2D Constant-Velocity Kalman Filter in local East-North meters tangent plane.
 *
 * - Smooths stationary indoor multipath jitter while preserving true motion responsiveness.
 * - Rejects sudden single-sample GPS teleportation spikes via a 2D Mahalanobis innovation gate.
 * - Cleanly bypasses & re-anchors on explicit [forceReset] (manual upload burst / VPN reconnect),
 *   long temporal gaps (> [maxGapSeconds]), or two consecutive consistent fixes at a genuinely new
 *   location (preventing filter lockup after tunnels, subways, or flight landings).
 */
@Singleton
class LocationKalmanFilter(
    private val processAccelSigmaMps2: Double = DEFAULT_PROCESS_ACCEL_SIGMA,
    private val mahalanobisGateSigma: Double = DEFAULT_MAHALANOBIS_GATE_SIGMA,
    private val minOutlierJumpMeters: Double = DEFAULT_MIN_OUTLIER_JUMP_METERS,
    private val maxGapSeconds: Double = DEFAULT_MAX_GAP_SECONDS,
    private val relocationConfirmRadiusMeters: Double = DEFAULT_RELOCATION_CONFIRM_RADIUS_METERS,
) {
    @Inject
    constructor() : this(
        processAccelSigmaMps2 = DEFAULT_PROCESS_ACCEL_SIGMA,
        mahalanobisGateSigma = DEFAULT_MAHALANOBIS_GATE_SIGMA,
        minOutlierJumpMeters = DEFAULT_MIN_OUTLIER_JUMP_METERS,
        maxGapSeconds = DEFAULT_MAX_GAP_SECONDS,
        relocationConfirmRadiusMeters = DEFAULT_RELOCATION_CONFIRM_RADIUS_METERS,
    )

    private var initialized: Boolean = false
    private var originLat: Double = 0.0
    private var originLon: Double = 0.0
    private var cosOriginLat: Double = 1.0
    private var lastTimestampMs: Long = 0L

    // State vector in local East-North meters: [px, vx] and [py, vy]
    private var px: Double = 0.0
    private var vx: Double = 0.0
    private var py: Double = 0.0
    private var vy: Double = 0.0

    // Symmetric 2x2 covariance per axis: [[p00, p01], [p01, p11]]
    private var px00: Double = 0.0
    private var px01: Double = 0.0
    private var px11: Double = 0.0
    private var py00: Double = 0.0
    private var py01: Double = 0.0
    private var py11: Double = 0.0

    // Stationary anchor for accuracy-circle overlap & inverse-variance centroid smoothing
    private var anchorLat: Double = 0.0
    private var anchorLon: Double = 0.0
    private var anchorAccuracyM: Double = MIN_INDOOR_ACCURACY_METERS
    private var anchorWeightSum: Double = 0.0

    // Pending relocation confirmation (two consecutive fixes near the new point confirm real move)
    private var pendingOutlierLat: Double? = null
    private var pendingOutlierLon: Double? = null

    @Synchronized
    fun reset() {
        initialized = false
        originLat = 0.0
        originLon = 0.0
        cosOriginLat = 1.0
        lastTimestampMs = 0L
        px = 0.0
        vx = 0.0
        py = 0.0
        vy = 0.0
        px00 = 0.0
        px01 = 0.0
        px11 = 0.0
        py00 = 0.0
        py01 = 0.0
        py11 = 0.0
        anchorLat = 0.0
        anchorLon = 0.0
        anchorAccuracyM = MIN_INDOOR_ACCURACY_METERS
        anchorWeightSum = 0.0
        pendingOutlierLat = null
        pendingOutlierLon = null
    }

    @Synchronized
    fun process(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        timestampMs: Long,
        reportedSpeedMps: Float = 0f,
        forceReset: Boolean = false,
        indoorWeak: Boolean = false,
        inertialStationary: Boolean = false,
    ): KalmanFilteredFix {
        val rawSigmaM = accuracyMeters.toDouble().coerceIn(MIN_ACCURACY_METERS, MAX_ACCURACY_METERS)
        val noiseMult = if (indoorWeak) KALMAN_NOISE_MULT_INDOOR else 1.0
        val effectiveSigmaM = (max(rawSigmaM, if (indoorWeak) MIN_INDOOR_ACCURACY_METERS else MIN_ACCURACY_METERS) * noiseMult)
            .coerceAtMost(MAX_EFFECTIVE_SIGMA_METERS)
        val measVar = effectiveSigmaM * effectiveSigmaM
        val safeReportedSpeed = if (inertialStationary || indoorWeak) 0f else reportedSpeedMps.coerceAtLeast(0f)

        if (!initialized || forceReset) {
            anchorAt(latitude, longitude, measVar, rawSigmaM, timestampMs)
            return KalmanFilteredFix(
                latitude = CoordinateSystemDetector.roundSixDecimals(latitude),
                longitude = CoordinateSystemDetector.roundSixDecimals(longitude),
                accuracyMeters = rawSigmaM.toFloat(),
                speedMps = safeReportedSpeed,
                timestampMs = timestampMs,
                rejectedAsOutlier = false,
                mahalanobisDistance = 0.0,
                wasReset = true,
                effectiveDisplacementMeters = 0.0,
                stationaryAnchorLocked = inertialStationary,
            )
        }

        val dtSec = (timestampMs - lastTimestampMs) / 1000.0
        if (dtSec > maxGapSeconds || dtSec < -5.0) {
            anchorAt(latitude, longitude, measVar, rawSigmaM, timestampMs)
            return KalmanFilteredFix(
                latitude = CoordinateSystemDetector.roundSixDecimals(latitude),
                longitude = CoordinateSystemDetector.roundSixDecimals(longitude),
                accuracyMeters = rawSigmaM.toFloat(),
                speedMps = safeReportedSpeed,
                timestampMs = timestampMs,
                rejectedAsOutlier = false,
                mahalanobisDistance = 0.0,
                wasReset = true,
                effectiveDisplacementMeters = 0.0,
                stationaryAnchorLocked = inertialStationary,
            )
        }

        // Accuracy-circle overlap test against stationary anchor
        val distFromAnchor = CoordinateSystemDetector.distanceMeters(anchorLat, anchorLon, latitude, longitude)
        val overlapK = if (indoorWeak) OVERLAP_K_INDOOR else OVERLAP_K_OUTDOOR
        val effectiveDisp = max(0.0, distFromAnchor - overlapK * (rawSigmaM + anchorAccuracyM))
        val withinOverlap = effectiveDisp == 0.0 || distFromAnchor < MIN_STATIONARY_DRIFT_RADIUS_M

        // Inertial ZVU lock: zero out velocity and keep anchor tightly locked via inverse-variance centroid
        if (inertialStationary && (withinOverlap || indoorWeak || distFromAnchor < max(minOutlierJumpMeters, rawSigmaM * 2.5))) {
            vx = 0.0
            vy = 0.0
            updateAnchorCentroid(latitude, longitude, effectiveSigmaM, rawSigmaM)
            px = (anchorLon - originLon) * METERS_PER_DEG_LAT * cosOriginLat
            py = (anchorLat - originLat) * METERS_PER_DEG_LAT
            lastTimestampMs = timestampMs
            pendingOutlierLat = null
            pendingOutlierLon = null
            return KalmanFilteredFix(
                latitude = CoordinateSystemDetector.roundSixDecimals(anchorLat),
                longitude = CoordinateSystemDetector.roundSixDecimals(anchorLon),
                accuracyMeters = minOf(rawSigmaM, anchorAccuracyM).coerceIn(MIN_ACCURACY_METERS, MAX_ACCURACY_METERS).toFloat(),
                speedMps = 0f,
                timestampMs = timestampMs,
                rejectedAsOutlier = false,
                mahalanobisDistance = 0.0,
                wasReset = false,
                effectiveDisplacementMeters = 0.0,
                stationaryAnchorLocked = true,
            )
        }

        // Convert incoming measurement to local East-North meters
        val zx = (longitude - originLon) * METERS_PER_DEG_LAT * cosOriginLat
        val zy = (latitude - originLat) * METERS_PER_DEG_LAT

        val dt = dtSec.coerceAtLeast(0.05)

        // Adaptive velocity damping: clamp to zero under ZVU, strongly damp under overlap/indoor
        val damping = when {
            inertialStationary -> 0.0
            withinOverlap && safeReportedSpeed <= 0.4f -> 0.35
            safeReportedSpeed in 0f..0.4f -> 0.65
            else -> 0.96
        }
        val predPx = px + (if (inertialStationary) 0.0 else vx * dt)
        val predVx = vx * damping
        val predPy = py + (if (inertialStationary) 0.0 else vy * dt)
        val predVy = vy * damping

        // Adaptive process acceleration noise: tighter when stationary, responsive when moving
        val effectiveAccelSigma = if (!inertialStationary && !indoorWeak && safeReportedSpeed >= 1.5f) {
            max(processAccelSigmaMps2, 2.2)
        } else {
            processAccelSigmaMps2
        }
        val q = effectiveAccelSigma * effectiveAccelSigma
        val dt2 = dt * dt
        val dt3 = dt2 * dt
        val dt4 = dt2 * dt2

        val q00 = 0.25 * dt4 * q
        val q01 = 0.5 * dt3 * q
        val q11 = dt2 * q

        val predPx00 = px00 + dt * (2.0 * px01 + dt * px11) + q00
        val predPx01 = px01 + dt * px11 + q01
        val predPx11 = px11 + q11

        val predPy00 = py00 + dt * (2.0 * py01 + dt * py11) + q00
        val predPy01 = py01 + dt * py11 + q01
        val predPy11 = py11 + q11

        // Innovation & innovation covariance
        val yx = zx - predPx
        val yy = zy - predPy
        val sx = (predPx00 + measVar).coerceAtLeast(1.0)
        val sy = (predPy00 + measVar).coerceAtLeast(1.0)

        val mahalanobisSq = (yx * yx) / sx + (yy * yy) / sy
        val mahalanobisDist = sqrt(mahalanobisSq)
        val jumpMeters = sqrt(yx * yx + yy * yy)

        // 2D Mahalanobis outlier gate: reject single teleportation spikes while self-healing on real relocations
        val exceedsGate = mahalanobisDist > mahalanobisGateSigma &&
            jumpMeters > max(minOutlierJumpMeters, rawSigmaM * 2.0)

        if (exceedsGate) {
            val prevOutLat = pendingOutlierLat
            val prevOutLon = pendingOutlierLon
            if (prevOutLat != null && prevOutLon != null && !inertialStationary) {
                val distToPrevOutlier = CoordinateSystemDetector.distanceMeters(
                    prevOutLat,
                    prevOutLon,
                    latitude,
                    longitude,
                )
                if (distToPrevOutlier <= max(relocationConfirmRadiusMeters, rawSigmaM * 3.0)) {
                    // Two consecutive consistent fixes at the new region -> real relocation, re-anchor!
                    anchorAt(latitude, longitude, measVar, rawSigmaM, timestampMs)
                    return KalmanFilteredFix(
                        latitude = CoordinateSystemDetector.roundSixDecimals(latitude),
                        longitude = CoordinateSystemDetector.roundSixDecimals(longitude),
                        accuracyMeters = rawSigmaM.toFloat(),
                        speedMps = safeReportedSpeed,
                        timestampMs = timestampMs,
                        rejectedAsOutlier = false,
                        mahalanobisDistance = mahalanobisDist,
                        wasReset = true,
                        effectiveDisplacementMeters = effectiveDisp,
                        stationaryAnchorLocked = false,
                    )
                }
            }

            // Record first outlier candidate & keep current filtered estimate untouched
            pendingOutlierLat = latitude
            pendingOutlierLon = longitude
            val (curLat, curLon) = localMetersToLatLon(px, py)
            val estAcc = sqrt(((px00 + py00) * 0.5).coerceAtLeast(1.0)).toFloat()
            val estSpeed = if (inertialStationary || indoorWeak) 0f else sqrt(vx * vx + vy * vy).toFloat()
            return KalmanFilteredFix(
                latitude = CoordinateSystemDetector.roundSixDecimals(curLat),
                longitude = CoordinateSystemDetector.roundSixDecimals(curLon),
                accuracyMeters = estAcc.coerceIn(MIN_ACCURACY_METERS.toFloat(), MAX_ACCURACY_METERS.toFloat()),
                speedMps = estSpeed,
                timestampMs = lastTimestampMs,
                rejectedAsOutlier = true,
                mahalanobisDistance = mahalanobisDist,
                wasReset = false,
                effectiveDisplacementMeters = 0.0,
                stationaryAnchorLocked = inertialStationary,
            )
        }

        // Accepted measurement -> clear any pending outlier candidate and apply Kalman update
        pendingOutlierLat = null
        pendingOutlierLon = null

        val kx0 = predPx00 / sx
        val kx1 = predPx01 / sx
        val ky0 = predPy00 / sy
        val ky1 = predPy01 / sy

        px = predPx + kx0 * yx
        vx = if (inertialStationary) 0.0 else predVx + kx1 * yx
        py = predPy + ky0 * yy
        vy = if (inertialStationary) 0.0 else predVy + ky1 * yy

        // Joseph-safe covariance update clamped to stay strictly positive-definite
        px00 = ((1.0 - kx0) * predPx00).coerceAtLeast(MIN_VARIANCE_M2)
        px01 = (1.0 - kx0) * predPx01
        px11 = (predPx11 - kx1 * predPx01).coerceAtLeast(MIN_VEL_VARIANCE)

        py00 = ((1.0 - ky0) * predPy00).coerceAtLeast(MIN_VARIANCE_M2)
        py01 = (1.0 - ky0) * predPy01
        py11 = (predPy11 - ky1 * predPy01).coerceAtLeast(MIN_VEL_VARIANCE)

        lastTimestampMs = timestampMs

        val (outLat, outLon) = localMetersToLatLon(px, py)

        // Update stationary anchor centroid when inside overlap, or re-anchor when genuinely moving
        if (withinOverlap) {
            updateAnchorCentroid(outLat, outLon, effectiveSigmaM, rawSigmaM)
        } else {
            anchorLat = outLat
            anchorLon = outLon
            anchorAccuracyM = rawSigmaM
            anchorWeightSum = 1.0 / (effectiveSigmaM * effectiveSigmaM)
        }

        // Re-center tangent plane periodically if user travels > 5km from anchor to avoid flat-Earth distortion
        if (px * px + py * py > RECENTER_DISTANCE_M * RECENTER_DISTANCE_M) {
            originLat = outLat
            originLon = outLon
            cosOriginLat = cos(Math.toRadians(originLat)).coerceAtLeast(0.05)
            px = 0.0
            py = 0.0
        }

        val filteredAcc = sqrt(((px00 + py00) * 0.5).coerceAtLeast(1.0))
            .coerceIn(1.5, rawSigmaM)
            .toFloat()
        // Never emit raw hypot(vx, vy) while stationary, within accuracy overlap, or indoorWeak
        val filteredSpeed = when {
            inertialStationary -> 0f
            indoorWeak -> 0f
            withinOverlap && safeReportedSpeed <= 0.5f -> 0f
            safeReportedSpeed > 0.2f -> safeReportedSpeed
            else -> sqrt(vx * vx + vy * vy).toFloat()
        }

        return KalmanFilteredFix(
            latitude = CoordinateSystemDetector.roundSixDecimals(outLat),
            longitude = CoordinateSystemDetector.roundSixDecimals(outLon),
            accuracyMeters = filteredAcc,
            speedMps = filteredSpeed,
            timestampMs = timestampMs,
            rejectedAsOutlier = false,
            mahalanobisDistance = mahalanobisDist,
            wasReset = false,
            effectiveDisplacementMeters = effectiveDisp,
            stationaryAnchorLocked = withinOverlap && filteredSpeed == 0f,
        )
    }

    private fun updateAnchorCentroid(lat: Double, lon: Double, effectiveSigmaM: Double, rawSigmaM: Double) {
        val wNew = 1.0 / (effectiveSigmaM * effectiveSigmaM).coerceAtLeast(4.0)
        val cappedExisting = anchorWeightSum.coerceAtMost(wNew * 20.0)
        val total = cappedExisting + wNew
        if (total > 0.0) {
            anchorLat = (anchorLat * cappedExisting + lat * wNew) / total
            anchorLon = (anchorLon * cappedExisting + lon * wNew) / total
            anchorWeightSum = total
            anchorAccuracyM = (anchorAccuracyM * 0.8 + rawSigmaM * 0.2)
                .coerceIn(MIN_ACCURACY_METERS, MAX_ACCURACY_METERS)
        }
    }

    private fun anchorAt(
        lat: Double,
        lon: Double,
        measVar: Double,
        rawSigmaM: Double,
        timestampMs: Long,
    ) {
        initialized = true
        originLat = lat
        originLon = lon
        cosOriginLat = cos(Math.toRadians(lat)).coerceAtLeast(0.05)
        lastTimestampMs = timestampMs
        px = 0.0
        py = 0.0
        vx = 0.0
        vy = 0.0
        px00 = measVar
        px01 = 0.0
        px11 = INITIAL_VELOCITY_VARIANCE
        py00 = measVar
        py01 = 0.0
        py11 = INITIAL_VELOCITY_VARIANCE
        anchorLat = lat
        anchorLon = lon
        anchorAccuracyM = rawSigmaM
        anchorWeightSum = 1.0 / measVar.coerceAtLeast(4.0)
        pendingOutlierLat = null
        pendingOutlierLon = null
    }

    private fun localMetersToLatLon(eastM: Double, northM: Double): Pair<Double, Double> {
        val lat = originLat + (northM / METERS_PER_DEG_LAT)
        val lon = originLon + (eastM / (METERS_PER_DEG_LAT * cosOriginLat))
        return lat to lon
    }

    companion object {
        private const val METERS_PER_DEG_LAT = 111_320.0
        private const val MIN_ACCURACY_METERS = 2.0
        private const val MIN_INDOOR_ACCURACY_METERS = 5.0
        private const val MAX_ACCURACY_METERS = 150.0
        private const val MAX_EFFECTIVE_SIGMA_METERS = 525.0
        private const val MIN_VARIANCE_M2 = 1.0
        private const val MIN_VEL_VARIANCE = 0.05
        private const val INITIAL_VELOCITY_VARIANCE = 4.0
        private const val RECENTER_DISTANCE_M = 5_000.0

        const val OVERLAP_K_OUTDOOR = 0.65
        const val OVERLAP_K_INDOOR = 0.85
        const val MIN_STATIONARY_DRIFT_RADIUS_M = 20.0
        const val KALMAN_NOISE_MULT_INDOOR = 3.5

        const val DEFAULT_PROCESS_ACCEL_SIGMA = 0.6
        const val DEFAULT_MAHALANOBIS_GATE_SIGMA = 4.5
        const val DEFAULT_MIN_OUTLIER_JUMP_METERS = 40.0
        const val DEFAULT_MAX_GAP_SECONDS = 120.0
        const val DEFAULT_RELOCATION_CONFIRM_RADIUS_METERS = 150.0
    }
}
