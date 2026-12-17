package com.companion.space.core.location

import com.companion.space.core.model.PlaceMatchPayload
import com.companion.space.core.model.SavedPlace
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

enum class MotionState(val wireValue: String) {
    STATIONARY("stationary"),
    WALKING("walking"),
    RUNNING("running"),
    CYCLING("cycling"),
    DRIVING("driving"),
    UNKNOWN("unknown"),
}

enum class GeofenceEventType(val wireValue: String) {
    ENTER("enter"),
    DWELL("dwell"),
    EXIT("exit"),
}

enum class LocationPowerMode {
    HIGH_ACCURACY_GPS,
    BALANCED_MOTION,
    LOW_POWER_GEOFENCE,
}

data class MotionGeofenceDecision(
    val motionState: MotionState,
    val powerMode: LocationPowerMode,
    val matchedPlace: PlaceMatchPayload,
    val geofenceEvent: GeofenceEventType?,
    val shouldReleaseGps: Boolean,
    val shouldUpload: Boolean,
    val reason: String,
    val confirmMotion: Boolean = false,
)

/**
 * Pure, deterministic state machine for motion classification, 2-consecutive-fix geofence
 * hysteresis (`confirmed` / `confirming` / `boundary_uncertain` / `departure_confirming` /
 * `uncertain` / `outside`), enter/dwell/exit transitions, and adaptive GPS power gating.
 *
 * Eliminates GPS jitter flaps near geofence boundaries while allowing unambiguous deep-core
 * fixes (<= 50% radius with high accuracy) and far-away departures (> radius + 150m) to respond
 * promptly. Set [strictTwoFixHysteresis] = true to enforce 2 consecutive fixes unconditionally.
 */
@Singleton
class MotionGeofenceEngine(
    private val dwellThresholdMs: Long = DEFAULT_DWELL_THRESHOLD_MS,
    private val minUploadIntervalMs: Long = DEFAULT_MIN_UPLOAD_INTERVAL_MS,
    private val significantDisplacementMeters: Double = DEFAULT_SIGNIFICANT_DISPLACEMENT_M,
    private val strictTwoFixHysteresis: Boolean = false,
) {
    @Inject
    constructor() : this(
        dwellThresholdMs = DEFAULT_DWELL_THRESHOLD_MS,
        minUploadIntervalMs = DEFAULT_MIN_UPLOAD_INTERVAL_MS,
        significantDisplacementMeters = DEFAULT_SIGNIFICANT_DISPLACEMENT_M,
        strictTwoFixHysteresis = false,
    )

    private data class MotionSample(
        val latitude: Double,
        val longitude: Double,
        val timestampMs: Long,
        val accuracyMeters: Float,
        val speedMps: Double,
        val indoorWeak: Boolean,
        val strongSatellitesUsed: Int?,
        val bearingDegrees: Float?,
        val stepDistMeters: Double,
    )

    private val stateLock = Any()

    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var lastAccuracyM: Float = 15f
    private var lastFixAtMs: Long = 0L
    private var lastUploadAtMs: Long = 0L

    private var activePlaceId: Long? = null
    private var activePlaceSnapshot: SavedPlace? = null
    private var activePlaceEnteredAtMs: Long = 0L
    private var dwellReportedForPlaceId: Long? = null

    // Dual-radius Schmitt-trigger geofence hysteresis counters
    private var pendingEnterPlaceId: Long? = null
    private var pendingEnterCount: Int = 0
    private var pendingExitCount: Int = 0
    private var pendingExitFirstAtMs: Long = 0L
    private var lastConfirmedPlaceName: String = ""
    private var lastConfirmedPlaceKind: String = "custom"

    // Multi-sample hysteresis Motion FSM state
    private val motionWindow = ArrayDeque<MotionSample>()
    private var movingConfirmStreak: Int = 0
    private var movingConfirmStartMs: Long = 0L
    private var stationaryConfirmStreak: Int = 0
    private var stationaryConfirmStartMs: Long = 0L

    private var currentPowerMode: LocationPowerMode = LocationPowerMode.BALANCED_MOTION
    private var currentMotionState: MotionState = MotionState.UNKNOWN
    private var lastDecision: MotionGeofenceDecision? = null

    fun powerMode(): LocationPowerMode = synchronized(stateLock) { currentPowerMode }

    fun motionState(): MotionState = synchronized(stateLock) { currentMotionState }

    fun activePlaceEnteredAtMs(): Long = synchronized(stateLock) { activePlaceEnteredAtMs }

    fun exportPersistedState(): PersistedGeofenceState = synchronized(stateLock) {
        PersistedGeofenceState(
            activePlaceId = activePlaceId,
            activePlaceEnteredAtMs = activePlaceEnteredAtMs,
            dwellReportedForPlaceId = dwellReportedForPlaceId,
            lastConfirmedPlaceName = lastConfirmedPlaceName,
            lastConfirmedPlaceKind = lastConfirmedPlaceKind,
        )
    }

    fun restorePersistedState(
        state: PersistedGeofenceState,
        savedPlaces: List<SavedPlace> = emptyList(),
    ) = synchronized(stateLock) {
        val active = savedPlaces.firstOrNull { it.id == state.activePlaceId }
        activePlaceId = active?.id
        activePlaceSnapshot = active
        activePlaceEnteredAtMs = if (active == null) 0L else state.activePlaceEnteredAtMs
        dwellReportedForPlaceId = state.dwellReportedForPlaceId?.takeIf { it == activePlaceId }
        lastConfirmedPlaceName = active?.name.orEmpty()
        lastConfirmedPlaceKind = active?.kind ?: "custom"
        pendingEnterPlaceId = null
        pendingEnterCount = 0
        pendingExitCount = 0
        pendingExitFirstAtMs = 0L
        lastDecision = null
    }

    /** Forget a retired fence without generating an arrival or departure. */
    fun invalidatePlace(id: Long, replacement: SavedPlace? = null) = synchronized(stateLock) {
        if (activePlaceId == id && replacement != null && activePlaceSnapshot?.let {
                it.latitude == replacement.latitude && it.longitude == replacement.longitude &&
                    it.coordSystem == replacement.coordSystem && it.radiusMeters == replacement.radiusMeters
            } == true
        ) {
            activePlaceSnapshot = replacement
            lastConfirmedPlaceName = replacement.name
            lastConfirmedPlaceKind = replacement.kind
            lastDecision = null
            return@synchronized
        }
        if (activePlaceId == id) {
            activePlaceId = null
            activePlaceSnapshot = null
            activePlaceEnteredAtMs = 0L
            dwellReportedForPlaceId = null
            pendingExitCount = 0
            pendingExitFirstAtMs = 0L
            lastConfirmedPlaceName = ""
            lastConfirmedPlaceKind = "custom"
        }
        if (pendingEnterPlaceId == id) {
            pendingEnterPlaceId = null
            pendingEnterCount = 0
        }
        lastDecision = null
    }

    fun onSignificantMotionTriggered(): LocationPowerMode = synchronized(stateLock) {
        currentPowerMode = LocationPowerMode.HIGH_ACCURACY_GPS
        // Never force WALKING without GPS + IMU confirmation
        currentPowerMode
    }

    /**
     * Low-power gentle wake from stationary geofence after >= 20 steps in 15s (off Home/Work Wi-Fi):
     * starts in [LocationPowerMode.BALANCED_MOTION] (60s) and only escalates to HIGH_ACCURACY_GPS
     * after real displacement is confirmed.
     */
    fun onSustainedStepWakeTriggered(): LocationPowerMode = synchronized(stateLock) {
        currentPowerMode = LocationPowerMode.BALANCED_MOTION
        currentPowerMode
    }

    fun reset() = synchronized(stateLock) {
        lastLat = null
        lastLon = null
        lastAccuracyM = 15f
        lastFixAtMs = 0L
        lastUploadAtMs = 0L
        activePlaceId = null
        activePlaceSnapshot = null
        activePlaceEnteredAtMs = 0L
        dwellReportedForPlaceId = null
        lastConfirmedPlaceName = ""
        lastConfirmedPlaceKind = "custom"
        pendingEnterPlaceId = null
        pendingEnterCount = 0
        pendingExitCount = 0
        pendingExitFirstAtMs = 0L
        motionWindow.clear()
        movingConfirmStreak = 0
        movingConfirmStartMs = 0L
        stationaryConfirmStreak = 0
        stationaryConfirmStartMs = 0L
        currentPowerMode = LocationPowerMode.BALANCED_MOTION
        currentMotionState = MotionState.UNKNOWN
        lastDecision = null
    }

    fun evaluate(
        latitude: Double,
        longitude: Double,
        speedMps: Float,
        accuracyMeters: Float,
        timestampMs: Long,
        savedPlaces: List<SavedPlace>,
        isSleepingRoutine: Boolean = false,
        significantMotionDetected: Boolean = false,
        indoorWeak: Boolean = false,
        strongSatellitesUsed: Int? = null,
        inertialSnapshot: InertialMotionSnapshot? = null,
        bearingDegrees: Float? = null,
        effectiveDisplacementMeters: Double? = null,
        stationaryAnchorLocked: Boolean = false,
    ): MotionGeofenceDecision = synchronized(stateLock) {
        evaluateLocked(
            latitude = latitude,
            longitude = longitude,
            speedMps = speedMps,
            accuracyMeters = accuracyMeters,
            timestampMs = timestampMs,
            savedPlaces = savedPlaces,
            isSleepingRoutine = isSleepingRoutine,
            significantMotionDetected = significantMotionDetected,
            indoorWeak = indoorWeak,
            strongSatellitesUsed = strongSatellitesUsed,
            inertialSnapshot = inertialSnapshot,
            bearingDegrees = bearingDegrees,
            effectiveDisplacementMeters = effectiveDisplacementMeters,
            stationaryAnchorLocked = stationaryAnchorLocked,
        )
    }

    private fun evaluateLocked(
        latitude: Double,
        longitude: Double,
        speedMps: Float,
        accuracyMeters: Float,
        timestampMs: Long,
        savedPlaces: List<SavedPlace>,
        isSleepingRoutine: Boolean,
        significantMotionDetected: Boolean,
        indoorWeak: Boolean,
        strongSatellitesUsed: Int?,
        inertialSnapshot: InertialMotionSnapshot?,
        bearingDegrees: Float?,
        effectiveDisplacementMeters: Double?,
        stationaryAnchorLocked: Boolean,
    ): MotionGeofenceDecision {
        // Idempotent duplicate-fix guard: if the exact same GPS fix is evaluated back-to-back,
        // return the cached decision instead of re-mutating hysteresis or dropping geofence events.
        activePlaceSnapshot?.let { previous ->
            if (savedPlaces.none { it == previous }) invalidatePlace(previous.id)
        }
        val prevLat = lastLat
        val prevLon = lastLon
        val cached = lastDecision
        if (cached != null &&
            prevLat != null &&
            prevLon != null &&
            timestampMs == lastFixAtMs &&
            abs(latitude - prevLat) < 1e-7 &&
            abs(longitude - prevLon) < 1e-7
        ) {
            return cached
        }
        val displacementMeters = computeDisplacement(latitude, longitude)
        val elapsedSec = if (lastFixAtMs > 0L && timestampMs > lastFixAtMs) {
            (timestampMs - lastFixAtMs) / 1000.0
        } else {
            0.0
        }

        val inertialStationary = inertialSnapshot?.isInertialStationary == true
        val overlapK = if (indoorWeak) LocationKalmanFilter.OVERLAP_K_INDOOR else LocationKalmanFilter.OVERLAP_K_OUTDOOR
        val computedEffDisp = if (prevLat == null || displacementMeters < LocationKalmanFilter.MIN_STATIONARY_DRIFT_RADIUS_M) {
            0.0
        } else {
            max(0.0, displacementMeters - overlapK * (accuracyMeters.toDouble() + lastAccuracyM.toDouble()))
        }
        val dEff = effectiveDisplacementMeters ?: computedEffDisp

        val sampleSpeed = when {
            inertialStationary || stationaryAnchorLocked -> 0.0
            indoorWeak -> 0.0
            speedMps > 0.1f -> speedMps.toDouble()
            elapsedSec >= 3.0 && dEff > 0.0 -> dEff / elapsedSec
            else -> 0.0
        }

        val motionState = classifyMotionWithHysteresis(
            latitude = latitude,
            longitude = longitude,
            timestampMs = timestampMs,
            accuracyMeters = accuracyMeters,
            sampleSpeedMps = sampleSpeed,
            stepDispMeters = displacementMeters,
            effectiveDispMeters = dEff,
            indoorWeak = indoorWeak,
            strongSatellitesUsed = strongSatellitesUsed,
            inertialSnapshot = inertialSnapshot,
            bearingDegrees = bearingDegrees,
            stationaryAnchorLocked = stationaryAnchorLocked,
        )

        val distances = savedPlaces.map { place ->
            val (placeWgsLat, placeWgsLon) = CoordinateSystemDetector.toCanonicalWgs84(
                place.latitude,
                place.longitude,
                place.coordSystem,
            )
            place to CoordinateSystemDetector.distanceMeters(
                latitude,
                longitude,
                placeWgsLat,
                placeWgsLon,
            )
        }
        val nearestPair = distances.minByOrNull { (_, dist) -> dist }
        val insideCandidate = distances
            .filter { (place, dist) -> dist <= computeEnterRadiusMeters(place) }
            .minByOrNull { (_, dist) -> dist }

        val matchedPlacePayload: PlaceMatchPayload
        val geofenceEvent: GeofenceEventType?

        val currentActive = activePlaceId?.let { id ->
            savedPlaces.firstOrNull { it.id == id }
        }

        if (currentActive != null) {
            val (activeWgsLat, activeWgsLon) = CoordinateSystemDetector.toCanonicalWgs84(
                currentActive.latitude,
                currentActive.longitude,
                currentActive.coordSystem,
            )
            val distFromActive = CoordinateSystemDetector.distanceMeters(
                latitude,
                longitude,
                activeWgsLat,
                activeWgsLon,
            )
            val enterRadiusM = computeEnterRadiusMeters(currentActive)
            val exitRadiusM = computeExitRadiusMeters(currentActive, accuracyMeters)

            if (distFromActive <= exitRadiusM) {
                // Inside Schmitt-trigger hold zone (R_enter or hysteresis deadband up to R_exit)
                pendingEnterPlaceId = null
                pendingEnterCount = 0
                pendingExitCount = 0
                pendingExitFirstAtMs = 0L
                activePlaceSnapshot = currentActive
                lastConfirmedPlaceName = currentActive.name
                lastConfirmedPlaceKind = currentActive.kind
                val poorAccuracy = accuracyMeters > GEOFENCE_MAX_ACCURACY_M
                val inDeadband = distFromActive > enterRadiusM
                val confidence = when {
                    poorAccuracy -> CONFIDENCE_UNCERTAIN
                    inDeadband -> CONFIDENCE_BOUNDARY_UNCERTAIN
                    else -> CONFIDENCE_CONFIRMED
                }
                matchedPlacePayload = buildPlacePayload(currentActive, distFromActive, matched = true, confidence = confidence)
                geofenceEvent = if (dwellReportedForPlaceId != currentActive.id &&
                    activePlaceEnteredAtMs > 0L &&
                    (timestampMs - activePlaceEnteredAtMs) >= dwellThresholdMs
                ) {
                    dwellReportedForPlaceId = currentActive.id
                    GeofenceEventType.DWELL
                } else {
                    null
                }
            } else {
                // Outside R_exit: enforce strict Schmitt-trigger EXIT gates (no single-fix exit!)
                pendingEnterPlaceId = null
                pendingEnterCount = 0
                val coarseFixVeto = accuracyMeters <= 0f || accuracyMeters > GEOFENCE_MAX_ACCURACY_M
                if (inertialStationary) {
                    // Inertial ZVU hard-vetoes departure while phone is physically still
                    pendingExitCount = 0
                    pendingExitFirstAtMs = 0L
                    matchedPlacePayload = buildPlacePayload(
                        place = currentActive,
                        distanceM = distFromActive,
                        matched = true,
                        confidence = CONFIDENCE_BOUNDARY_UNCERTAIN,
                    )
                    geofenceEvent = null
                } else if (coarseFixVeto) {
                    // Coarse accuracy (> 60m) can NEVER trigger EXIT
                    matchedPlacePayload = buildPlacePayload(
                        place = currentActive,
                        distanceM = distFromActive,
                        matched = true,
                        confidence = CONFIDENCE_UNCERTAIN,
                    )
                    geofenceEvent = null
                } else {
                    if (pendingExitCount == 0 || pendingExitFirstAtMs == 0L) {
                        pendingExitFirstAtMs = timestampMs
                    }
                    pendingExitCount++
                    val outsideSpanMs = (timestampMs - pendingExitFirstAtMs).coerceAtLeast(0L)
                    val exitConfirmed = pendingExitCount >= EXIT_REQUIRED_FIXES &&
                        outsideSpanMs >= EXIT_MIN_DURATION_MS
                    if (exitConfirmed) {
                        pendingExitCount = 0
                        pendingExitFirstAtMs = 0L
                        activePlaceId = null
                        activePlaceSnapshot = null
                        lastConfirmedPlaceName = ""
                        lastConfirmedPlaceKind = "custom"
                        activePlaceEnteredAtMs = 0L
                        dwellReportedForPlaceId = null
                        matchedPlacePayload = PlaceMatchPayload(
                            matched = false,
                            confidence = CONFIDENCE_OUTSIDE,
                        )
                        geofenceEvent = GeofenceEventType.EXIT
                    } else {
                        matchedPlacePayload = buildPlacePayload(
                            place = currentActive,
                            distanceM = distFromActive,
                            matched = true,
                            confidence = CONFIDENCE_DEPARTURE_CONFIRMING,
                        )
                        geofenceEvent = null
                    }
                }
            }
        } else if (insideCandidate != null) {
            val (place, distanceM) = insideCandidate
            val enterRadiusM = computeEnterRadiusMeters(place)
            val poorAccuracy = accuracyMeters <= 0f || accuracyMeters > GEOFENCE_MAX_ACCURACY_M
            val nearBoundary = abs(enterRadiusM - distanceM) <= max(15.0, accuracyMeters.toDouble())
            val deepCoreImmediate = !strictTwoFixHysteresis &&
                !indoorWeak &&
                !poorAccuracy &&
                distanceM <= enterRadiusM * 0.5 &&
                accuracyMeters <= 20f

            pendingExitCount = 0
            pendingExitFirstAtMs = 0L

            when {
                poorAccuracy -> {
                    matchedPlacePayload = buildPlacePayload(place, distanceM, matched = false, confidence = CONFIDENCE_UNCERTAIN)
                    geofenceEvent = null
                }

                deepCoreImmediate -> {
                    pendingEnterPlaceId = null
                    pendingEnterCount = 0
                    activePlaceId = place.id
                    activePlaceSnapshot = place
                    activePlaceEnteredAtMs = timestampMs
                    dwellReportedForPlaceId = null
                    lastConfirmedPlaceName = place.name
                    lastConfirmedPlaceKind = place.kind
                    matchedPlacePayload = buildPlacePayload(place, distanceM, matched = true, confidence = CONFIDENCE_CONFIRMED)
                    geofenceEvent = GeofenceEventType.ENTER
                }

                else -> {
                    if (pendingEnterPlaceId == place.id) {
                        pendingEnterCount++
                    } else {
                        pendingEnterPlaceId = place.id
                        pendingEnterCount = 1
                    }

                    if (pendingEnterCount >= HYSTERESIS_REQUIRED_FIXES) {
                        pendingEnterPlaceId = null
                        pendingEnterCount = 0
                        activePlaceId = place.id
                        activePlaceSnapshot = place
                        activePlaceEnteredAtMs = timestampMs
                        dwellReportedForPlaceId = null
                        lastConfirmedPlaceName = place.name
                        lastConfirmedPlaceKind = place.kind
                        matchedPlacePayload = buildPlacePayload(place, distanceM, matched = true, confidence = CONFIDENCE_CONFIRMED)
                        geofenceEvent = GeofenceEventType.ENTER
                    } else {
                        val conf = if (nearBoundary) CONFIDENCE_BOUNDARY_UNCERTAIN else CONFIDENCE_CONFIRMING
                        matchedPlacePayload = buildPlacePayload(place, distanceM, matched = false, confidence = conf)
                        geofenceEvent = null
                    }
                }
            }
        } else {
            pendingEnterPlaceId = null
            pendingEnterCount = 0
            pendingExitCount = 0
            pendingExitFirstAtMs = 0L
            val nearEdge = nearestPair?.let { (p, d) ->
                d <= computeEnterRadiusMeters(p) + max(25.0, accuracyMeters.toDouble())
            } == true
            val conf = when {
                nearestPair != null && accuracyMeters > GEOFENCE_MAX_ACCURACY_M -> CONFIDENCE_UNCERTAIN
                nearEdge -> CONFIDENCE_BOUNDARY_UNCERTAIN
                else -> CONFIDENCE_OUTSIDE
            }
            matchedPlacePayload = PlaceMatchPayload(matched = false, confidence = conf)
            geofenceEvent = null
        }

        val confirmedInside = matchedPlacePayload.matched &&
            matchedPlacePayload.confidence != CONFIDENCE_DEPARTURE_CONFIRMING
        val insideHomeOrWork = confirmedInside &&
            matchedPlacePayload.kind.lowercase() in setOf("home", "work")

        val (nextPowerMode, releaseGps, reason) = when {
            geofenceEvent == GeofenceEventType.EXIT -> Triple(
                LocationPowerMode.HIGH_ACCURACY_GPS,
                false,
                "已离开常用地点范围，恢复高精度定位",
            )
            significantMotionDetected && !inertialStationary && !indoorWeak -> Triple(
                LocationPowerMode.HIGH_ACCURACY_GPS,
                false,
                "检测到显著位移，唤醒高精度定位",
            )
            isSleepingRoutine -> Triple(
                LocationPowerMode.LOW_POWER_GEOFENCE,
                true,
                "夜间休眠作息中，已切换低功耗节能待机",
            )
            motionState == MotionState.STATIONARY && (insideHomeOrWork || confirmedInside) -> Triple(
                LocationPowerMode.LOW_POWER_GEOFENCE,
                true,
                "已在常用地点内静止停留，切换低功耗节能模式",
            )
            motionState in setOf(MotionState.WALKING, MotionState.RUNNING, MotionState.CYCLING, MotionState.DRIVING) &&
                !indoorWeak -> Triple(
                LocationPowerMode.HIGH_ACCURACY_GPS,
                false,
                "检测到移动状态（${motionState.wireValue}），保持高精度定位",
            )
            else -> Triple(
                LocationPowerMode.BALANCED_MOTION,
                false,
                "均衡节能模式监听位置变化",
            )
        }

        val sinceLastUploadMs = (timestampMs - lastUploadAtMs).coerceAtLeast(0L)
        val shouldUpload = lastUploadAtMs == 0L ||
            geofenceEvent != null ||
            (dEff >= significantDisplacementMeters && !inertialStationary && sinceLastUploadMs >= MIN_DISPLACEMENT_UPLOAD_COOLDOWN_MS) ||
            sinceLastUploadMs >= minUploadIntervalMs ||
            nextPowerMode != currentPowerMode

        lastLat = latitude
        lastLon = longitude
        lastAccuracyM = accuracyMeters.coerceAtLeast(1f)
        lastFixAtMs = timestampMs
        if (shouldUpload) {
            lastUploadAtMs = timestampMs
        }
        currentPowerMode = nextPowerMode
        currentMotionState = motionState

        val decision = MotionGeofenceDecision(
            motionState = motionState,
            powerMode = nextPowerMode,
            matchedPlace = matchedPlacePayload,
            geofenceEvent = geofenceEvent,
            shouldReleaseGps = releaseGps,
            shouldUpload = shouldUpload,
            reason = reason,
            confirmMotion = nextPowerMode == LocationPowerMode.BALANCED_MOTION && movingConfirmStreak == 1 &&
                dEff >= WALKING_MIN_NET_DISP_M && !indoorWeak && !inertialStationary,
        )
        lastDecision = decision
        return decision
    }

    private fun buildPlacePayload(
        place: SavedPlace,
        distanceM: Double,
        matched: Boolean,
        confidence: String,
    ): PlaceMatchPayload = PlaceMatchPayload(
        id = if (place.id > 0L) place.id.toString() else "",
        matched = matched,
        name = place.name,
        kind = place.kind,
        distanceM = CoordinateSystemDetector.roundSixDecimals(distanceM),
        radiusM = place.radiusMeters.toDouble(),
        confidence = confidence,
        aliases = place.aliases.take(8),
        parentName = place.parentName,
    )

    private fun computeDisplacement(latitude: Double, longitude: Double): Double {
        val prevLat = lastLat ?: return 0.0
        val prevLon = lastLon ?: return 0.0
        return CoordinateSystemDetector.distanceMeters(prevLat, prevLon, latitude, longitude)
    }

    private fun classifyMotionWithHysteresis(
        latitude: Double,
        longitude: Double,
        timestampMs: Long,
        accuracyMeters: Float,
        sampleSpeedMps: Double,
        stepDispMeters: Double,
        effectiveDispMeters: Double,
        indoorWeak: Boolean,
        strongSatellitesUsed: Int?,
        inertialSnapshot: InertialMotionSnapshot?,
        bearingDegrees: Float?,
        stationaryAnchorLocked: Boolean,
    ): MotionState {
        // Record valid sample in rolling 20-45s window (last 5 fixes)
        if (motionWindow.isNotEmpty() && timestampMs < motionWindow.last().timestampMs) {
            motionWindow.clear()
        }
        val stepInWindow = if (motionWindow.isEmpty()) 0.0 else stepDispMeters
        motionWindow.addLast(
            MotionSample(
                latitude = latitude,
                longitude = longitude,
                timestampMs = timestampMs,
                accuracyMeters = accuracyMeters,
                speedMps = sampleSpeedMps,
                indoorWeak = indoorWeak,
                strongSatellitesUsed = strongSatellitesUsed,
                bearingDegrees = bearingDegrees,
                stepDistMeters = stepInWindow,
            ),
        )
        while (motionWindow.size > MOTION_WINDOW_MAX_SAMPLES ||
            (motionWindow.size > MOTION_MIN_SAMPLES && (timestampMs - motionWindow.first().timestampMs) > MOTION_WINDOW_MAX_AGE_MS) ||
            (motionWindow.size > 1 && (timestampMs - motionWindow.first().timestampMs) > MOTION_WINDOW_HARD_MAX_AGE_MS)
        ) {
            motionWindow.removeFirst()
        }

        val inertialStationary = inertialSnapshot?.isInertialStationary == true
        val hasImuData = inertialSnapshot != null && (inertialSnapshot.hasAccelData || inertialSnapshot.hasStepData)
        val steps15s = inertialSnapshot?.stepsInLast15s ?: 0
        val accelVar = inertialSnapshot?.accelVariance

        val firstSample = motionWindow.first()
        val windowDurationSec = ((timestampMs - firstSample.timestampMs) / 1000.0).coerceAtLeast(0.0)
        val netDisp = CoordinateSystemDetector.distanceMeters(
            firstSample.latitude,
            firstSample.longitude,
            latitude,
            longitude,
        )
        var sumSteps = 0.0
        for (i in 1 until motionWindow.size) {
            sumSteps += motionWindow[i].stepDistMeters
        }
        val pathEfficiency = if (sumSteps > 1.0) (netDisp / sumSteps).coerceIn(0.0, 1.0) else 0.0
        val medianSpeed = computeMedian(motionWindow.map { it.speedMps })
        val headingConsistent = isHeadingConsistent(motionWindow)

        val windowReady = motionWindow.size >= MOTION_MIN_SAMPLES && windowDurationSec >= MOTION_MIN_DURATION_SEC
        val outdoorCyclingGnssOk = !indoorWeak &&
            accuracyMeters <= CYCLING_MAX_ACCURACY_M &&
            (strongSatellitesUsed == null || strongSatellitesUsed >= AdaptiveLocationEngine.GNSS_MIN_STRONG_SATS_CYCLING)
        val outdoorDrivingGnssOk = !indoorWeak &&
            accuracyMeters <= DRIVING_MAX_ACCURACY_M &&
            (strongSatellitesUsed == null || strongSatellitesUsed >= AdaptiveLocationEngine.GNSS_MIN_STRONG_SATS)

        // Driving/transit can still resolve if smoothly riding in a vehicle with strong outdoor GNSS
        val isDrivingCandidate = outdoorDrivingGnssOk &&
            windowReady &&
            medianSpeed >= DRIVING_MIN_SPEED_MPS &&
            netDisp >= DRIVING_MIN_NET_DISP_M &&
            headingConsistent

        // ZVU hard-veto blocks WALKING / RUNNING / CYCLING unconditionally
        val rawCandidate = when {
            isDrivingCandidate -> MotionState.DRIVING
            inertialStationary || stationaryAnchorLocked -> MotionState.STATIONARY
            outdoorCyclingGnssOk &&
                windowReady &&
                medianSpeed in CYCLING_MIN_SPEED_MPS..CYCLING_MAX_SPEED_MPS &&
                netDisp >= CYCLING_MIN_NET_DISP_M &&
                pathEfficiency >= CYCLING_MIN_PATH_EFFICIENCY &&
                (!hasImuData || inertialSnapshot?.hasCyclingCadenceOrVibration == true) -> MotionState.CYCLING
            !indoorWeak &&
                windowReady &&
                medianSpeed in RUNNING_MIN_SPEED_MPS..CYCLING_MIN_SPEED_MPS &&
                netDisp >= RUNNING_MIN_NET_DISP_M &&
                (!hasImuData || steps15s >= RUNNING_MIN_STEPS_15S || (accelVar != null && accelVar >= RUNNING_MIN_ACCEL_VAR)) -> MotionState.RUNNING
            !indoorWeak &&
                windowReady &&
                medianSpeed in WALKING_MIN_SPEED_MPS..WALKING_MAX_SPEED_MPS &&
                netDisp >= WALKING_MIN_NET_DISP_M &&
                (!hasImuData || inertialSnapshot?.hasWalkingCadence == true) -> MotionState.WALKING
            effectiveDispMeters == 0.0 || medianSpeed < STATIONARY_SPEED_THRESHOLD_MPS -> MotionState.STATIONARY
            else -> MotionState.STATIONARY
        }

        val isMovingCandidate = rawCandidate in setOf(
            MotionState.WALKING,
            MotionState.RUNNING,
            MotionState.CYCLING,
            MotionState.DRIVING,
        )
        val hasSingleFixMovingSignal = !inertialStationary &&
            !stationaryAnchorLocked &&
            !indoorWeak &&
            sampleSpeedMps >= WALKING_MIN_SPEED_MPS &&
            effectiveDispMeters > 0.0

        val currentlyMoving = currentMotionState in setOf(
            MotionState.WALKING,
            MotionState.RUNNING,
            MotionState.CYCLING,
            MotionState.DRIVING,
        )

        return if (isMovingCandidate || hasSingleFixMovingSignal) {
            stationaryConfirmStreak = 0
            stationaryConfirmStartMs = 0L
            if (movingConfirmStreak == 0) {
                movingConfirmStartMs = firstSample.timestampMs.takeIf { it > 0L && it < timestampMs } ?: timestampMs
            }
            movingConfirmStreak++
            val movingElapsedMs = (timestampMs - movingConfirmStartMs).coerceAtLeast(0L)
            if (isMovingCandidate &&
                (currentlyMoving || (movingConfirmStreak >= MOTION_MIN_SAMPLES && movingElapsedMs >= MOTION_MIN_DURATION_MS))
            ) {
                rawCandidate
            } else if (currentlyMoving && !inertialStationary) {
                currentMotionState
            } else {
                MotionState.STATIONARY
            }
        } else {
            movingConfirmStreak = 0
            movingConfirmStartMs = 0L
            if (inertialStationary || stationaryAnchorLocked || !currentlyMoving) {
                stationaryConfirmStreak = 0
                stationaryConfirmStartMs = 0L
                MotionState.STATIONARY
            } else {
                if (stationaryConfirmStreak == 0) {
                    stationaryConfirmStartMs = timestampMs
                }
                stationaryConfirmStreak++
                val statElapsedMs = (timestampMs - stationaryConfirmStartMs).coerceAtLeast(0L)
                if (stationaryConfirmStreak >= STATIONARY_CONFIRM_FIXES || statElapsedMs >= STATIONARY_CONFIRM_MS) {
                    stationaryConfirmStreak = 0
                    stationaryConfirmStartMs = 0L
                    MotionState.STATIONARY
                } else {
                    currentMotionState
                }
            }
        }
    }

    private fun computeMedian(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) * 0.5
        }
    }

    private fun isHeadingConsistent(samples: ArrayDeque<MotionSample>): Boolean {
        if (samples.size < 2) return true
        val bearings = mutableListOf<Double>()
        for (i in 1 until samples.size) {
            val prev = samples[i - 1]
            val cur = samples[i]
            val explicit = cur.bearingDegrees?.toDouble()
            if (explicit != null && explicit.isFinite()) {
                bearings += ((explicit % 360.0) + 360.0) % 360.0
            } else {
                val dist = CoordinateSystemDetector.distanceMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
                if (dist >= 15.0) {
                    bearings += computeSegmentBearing(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
                }
            }
        }
        if (bearings.size < 2) return true
        for (i in 1 until bearings.size) {
            val delta = angularDeltaDegrees(bearings[i - 1], bearings[i])
            if (delta >= DRIVING_MAX_HEADING_DELTA_DEG) return false
        }
        return true
    }

    private fun computeSegmentBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(lon2 - lon1)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    private fun angularDeltaDegrees(a: Double, b: Double): Double {
        val diff = abs(a - b) % 360.0
        return if (diff > 180.0) 360.0 - diff else diff
    }

    companion object {
        const val DEFAULT_DWELL_THRESHOLD_MS = 3L * 60L * 1000L
        const val DEFAULT_MIN_UPLOAD_INTERVAL_MS = 2L * 60L * 1000L
        const val MIN_DISPLACEMENT_UPLOAD_COOLDOWN_MS = 15_000L
        const val DEFAULT_SIGNIFICANT_DISPLACEMENT_M = 35.0
        const val HYSTERESIS_REQUIRED_FIXES = 2
        const val GEOFENCE_MIN_ENTER_RADIUS_M = 60.0
        const val GEOFENCE_EXIT_BUFFER_MIN_M = 50.0
        const val GEOFENCE_EXIT_ACC_MULTIPLIER = 1.5
        const val GEOFENCE_MAX_ACCURACY_M = 60.0f
        const val EXIT_REQUIRED_FIXES = 3
        const val EXIT_MIN_DURATION_MS = 60_000L

        fun computeEnterRadiusMeters(place: SavedPlace): Double =
            max(GEOFENCE_MIN_ENTER_RADIUS_M, place.radiusMeters.toDouble())

        fun computeExitRadiusMeters(place: SavedPlace, accuracyMeters: Float): Double =
            computeEnterRadiusMeters(place) + max(
                GEOFENCE_EXIT_BUFFER_MIN_M,
                GEOFENCE_EXIT_ACC_MULTIPLIER * accuracyMeters.toDouble().coerceAtLeast(0.0),
            )

        const val BALANCED_INTERVAL_MS = 60_000L
        const val CONFIRM_INTERVAL_MS = 15_000L
        const val MOTION_WINDOW_MAX_SAMPLES = 5
        const val MOTION_MIN_SAMPLES = 3
        const val MOTION_WINDOW_MAX_AGE_MS = MOTION_MIN_SAMPLES * CONFIRM_INTERVAL_MS
        const val MOTION_WINDOW_HARD_MAX_AGE_MS = (MOTION_MIN_SAMPLES - 1) * BALANCED_INTERVAL_MS + CONFIRM_INTERVAL_MS
        const val MOTION_MIN_DURATION_SEC = 20.0
        const val MOTION_MIN_DURATION_MS = 20_000L
        const val STATIONARY_CONFIRM_FIXES = 2
        const val STATIONARY_CONFIRM_MS = 45_000L

        const val STATIONARY_SPEED_THRESHOLD_MPS = 0.5
        const val WALKING_MIN_SPEED_MPS = 0.5
        const val WALKING_MAX_SPEED_MPS = 2.6
        const val WALKING_MIN_NET_DISP_M = 30.0
        const val RUNNING_MIN_SPEED_MPS = 2.6
        const val RUNNING_MIN_NET_DISP_M = 50.0
        const val RUNNING_MIN_STEPS_15S = 12
        const val RUNNING_MIN_ACCEL_VAR = 0.35

        const val CYCLING_MIN_SPEED_MPS = 3.5
        const val CYCLING_MAX_SPEED_MPS = 9.5
        const val CYCLING_MIN_NET_DISP_M = 120.0
        const val CYCLING_MIN_PATH_EFFICIENCY = 0.65
        const val CYCLING_MAX_ACCURACY_M = 25.0f

        const val DRIVING_MIN_SPEED_MPS = 10.0
        const val DRIVING_MIN_NET_DISP_M = 250.0
        const val DRIVING_MAX_HEADING_DELTA_DEG = 45.0
        const val DRIVING_MAX_ACCURACY_M = 35.0f

        const val CONFIDENCE_CONFIRMED = "confirmed"
        const val CONFIDENCE_CONFIRMING = "confirming"
        const val CONFIDENCE_BOUNDARY_UNCERTAIN = "boundary_uncertain"
        const val CONFIDENCE_DEPARTURE_CONFIRMING = "departure_confirming"
        const val CONFIDENCE_UNCERTAIN = "uncertain"
        const val CONFIDENCE_OUTSIDE = "outside"
    }
}
