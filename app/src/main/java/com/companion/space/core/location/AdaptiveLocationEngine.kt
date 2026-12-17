package com.companion.space.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.GnssStatus
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import com.companion.space.core.signals.WifiAnchorDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class GnssQualitySnapshot(
    val satellitesInView: Int = 0,
    val satellitesUsed: Int = 0,
    val strongSatellitesUsed: Int = 0,
    val avgCn0DbHz: Float = 0f,
    val dualFreqL5Locked: Boolean = false,
    val updatedAtMs: Long = 0L,
)

data class RawLocationFix(
    val latitude: Double,
    val longitude: Double,
    val provider: String,
    val accuracyMeters: Float,
    val altitudeMeters: Double?,
    val speedMps: Float,
    val bearing: Float?,
    val timestampMs: Long,
    val elapsedRealtimeNanos: Long = 0L,
    val satellitesUsed: Int? = null,
    val strongSatellitesUsed: Int? = null,
    val avgCn0DbHz: Float? = null,
    val dualFreqL5Locked: Boolean = false,
    val extrasHint: LocationExtrasHint? = null,
    val speedAccuracyMps: Float? = null,
    val hasSpeedAccuracy: Boolean? = null,
)

/**
 * Pure JVM-testable rolling step-window accumulator gating low-power GPS wakeups:
 * requires at least [minStepsToWake] (`20`) hardware steps within [windowMs] (`15s`),
 * eliminating indoor 1-step water-break / bedside-turn wakeups.
 */
class StepWakeAccumulator(
    private val windowMs: Long = STEP_WAKE_WINDOW_MS,
    private val minStepsToWake: Int = STEP_WAKE_MIN_STEPS,
) {
    private val lock = Any()
    private val timestamps = ArrayDeque<Long>()

    fun recordStep(nowMs: Long): Boolean = synchronized(lock) {
        val cutoff = nowMs - windowMs
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
        timestamps.addLast(nowMs)
        if (timestamps.size >= minStepsToWake) {
            timestamps.clear()
            true
        } else {
            false
        }
    }

    fun currentCount(nowMs: Long): Int = synchronized(lock) {
        val cutoff = nowMs - windowMs
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
        timestamps.size
    }

    fun reset() = synchronized(lock) {
        timestamps.clear()
    }

    companion object {
        const val STEP_WAKE_WINDOW_MS = 15_000L
        const val STEP_WAKE_MIN_STEPS = 20
    }
}

/**
 * Native AOSP LocationManager + GnssStatus + SensorManager ultra-precision adaptive engine.
 * - Prefers explicit `GPS_PROVIDER` (guaranteed hardware WGS-84!) alongside `FUSED_PROVIDER`
 *   during high-accuracy tracking and 3-5s multi-sample best-fix bursts.
 * - Tracks live `GnssStatus.Callback` metadata (`satellitesUsed`, `avgCn0DbHz`, L5/E5a/B2a
 *   dual-frequency lock ~1176 MHz) and recent hardware GPS reference fixes for empirical
 *   WGS-84 vs GCJ-02 cross-checking.
 * - Enforces a Home/Work Wi-Fi Anchor iron gate: while connected to bound Home or Work Wi-Fi,
 *   indoor GPS/GNSS wakeups and background bursts are strictly suppressed!
 * - ACTUALLY unregisters high-power GPS/FUSED/GNSS listeners when [LocationPowerMode.LOW_POWER_GEOFENCE]
 *   is active, arming hardware Significant Motion / 20-step-in-15s Step Detector to wake gently
 *   into [LocationPowerMode.BALANCED_MOTION].
 */
@Singleton
class AdaptiveLocationEngine private constructor(
    private val context: Context,
    private val wifiAnchorDetector: WifiAnchorDetector?,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        wifiAnchorDetector: WifiAnchorDetector,
    ) : this(context, wifiAnchorDetector, true)

    constructor(context: Context) : this(context, null, false)

    private val locationManager: LocationManager? =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _fixes = MutableSharedFlow<RawLocationFix>(extraBufferCapacity = 16)
    val fixes: SharedFlow<RawLocationFix> = _fixes.asSharedFlow()

    private val _significantMotionEvents = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val significantMotionEvents: SharedFlow<Long> = _significantMotionEvents.asSharedFlow()

    private val _powerMode = MutableStateFlow(LocationPowerMode.HIGH_ACCURACY_GPS)
    val powerMode: StateFlow<LocationPowerMode> = _powerMode.asStateFlow()

    private val _gpsHardwareActive = MutableStateFlow(false)
    val gpsHardwareActive: StateFlow<Boolean> = _gpsHardwareActive.asStateFlow()

    private val _gnssQuality = MutableStateFlow(GnssQualitySnapshot())
    val gnssQuality: StateFlow<GnssQualitySnapshot> = _gnssQuality.asStateFlow()

    private val _lastHardwareGpsFix = MutableStateFlow<ReferenceGpsFix?>(null)
    val lastHardwareGpsFix: StateFlow<ReferenceGpsFix?> = _lastHardwareGpsFix.asStateFlow()

    private val started = AtomicBoolean(false)
    private val gnssCallbackRegistered = AtomicBoolean(false)
    private val listenerLock = Any()
    private val stepWakeAccumulator = StepWakeAccumulator()

    @Volatile
    private var appliedPowerMode: LocationPowerMode? = null
    private var stepListenerRegistered = false

    @Volatile
    private var wifiAnchorOverride: String? = null

    internal val currentAppliedPowerMode: LocationPowerMode?
        get() = appliedPowerMode

    fun currentWifiAnchor(): String? =
        wifiAnchorOverride ?: wifiAnchorDetector?.snapshot?.value?.matchedAnchor

    fun isAnchoredAtHomeOrWorkWifi(): Boolean =
        isHomeOrWorkWifiAnchor(currentWifiAnchor())

    internal fun setWifiAnchorOverrideForTest(anchor: String?) {
        wifiAnchorOverride = anchor
    }

    /**
     * Enforces the Home/Work Wi-Fi anchor iron gate immediately when anchor state changes.
     */
    fun onWifiAnchorChanged(matchedAnchor: String?) {
        synchronized(listenerLock) {
            if (isHomeOrWorkWifiAnchor(matchedAnchor)) {
                stepWakeAccumulator.reset()
                if (started.get()) {
                    applyPowerModeLocked(LocationPowerMode.LOW_POWER_GEOFENCE)
                    // While anchored on Home/Work Wi-Fi, unregister continuous step detector to avoid indoor CPU wakes
                    if (stepListenerRegistered) {
                        runCatching { sensorManager?.unregisterListener(stepDetectorListener) }
                        stepListenerRegistered = false
                    }
                }
            } else if (started.get() && _powerMode.value == LocationPowerMode.LOW_POWER_GEOFENCE) {
                // Left Home/Work Wi-Fi while in LOW_POWER_GEOFENCE -> re-arm batched step detector & significant motion
                armMotionSensors()
            }
        }
    }

    private val gpsLocationListener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) {
            recordHardwareGpsIfApplicable(location)
            emitFix(location)
        }
    }

    private val fusedLocationListener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) {
            recordHardwareGpsIfApplicable(location)
            emitFix(location)
        }
    }

    private val networkLocationListener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) {
            emitFix(location)
        }
    }

    private val gnssStatusCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val total = status.satelliteCount
            var used = 0
            var strongUsed = 0
            var cn0Sum = 0f
            var l5Locked = false
            for (i in 0 until total) {
                if (status.usedInFix(i)) {
                    used++
                    val cn0 = status.getCn0DbHz(i)
                    cn0Sum += cn0
                    if (cn0 >= STRONG_SAT_CN0_DBHZ) {
                        strongUsed++
                    }
                    if (status.hasCarrierFrequencyHz(i)) {
                        val freqHz = status.getCarrierFrequencyHz(i)
                        if (isDualFreqL5Carrier(freqHz)) {
                            l5Locked = true
                        }
                    }
                }
            }
            val avgCn0 = if (used > 0) cn0Sum / used else 0f
            _gnssQuality.value = GnssQualitySnapshot(
                satellitesInView = total,
                satellitesUsed = used,
                strongSatellitesUsed = strongUsed,
                avgCn0DbHz = avgCn0,
                dualFreqL5Locked = l5Locked,
                updatedAtMs = System.currentTimeMillis(),
            )
        }

        override fun onStopped() {
            // Preserve last known counts briefly unless cleared on stop()
        }
    }

    private val significantMotionTrigger = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            val anchor = currentWifiAnchor()
            if (!shouldAllowMotionWake(matchedAnchor = anchor, stepsIn15s = 0, isSignificantMotionTrigger = true)) {
                // TYPE_SIGNIFICANT_MOTION is a hardware one-shot trigger: re-arm after brief cooldown
                // so future exits from Home/Work Wi-Fi are never left permanently unarmed!
                scheduleSignificantMotionRearm()
                return
            }
            stepWakeAccumulator.reset()
            _significantMotionEvents.tryEmit(System.currentTimeMillis())
            if (started.get() && _powerMode.value == LocationPowerMode.LOW_POWER_GEOFENCE) {
                applyPowerMode(LocationPowerMode.BALANCED_MOTION)
            } else if (started.get() && _powerMode.value == LocationPowerMode.LOW_POWER_GEOFENCE) {
                scheduleSignificantMotionRearm()
            }
        }
    }

    private val significantMotionRearmRunnable = Runnable {
        synchronized(listenerLock) {
            if (started.get() && _powerMode.value == LocationPowerMode.LOW_POWER_GEOFENCE) {
                val sm = sensorManager ?: return@synchronized
                val sigMotion = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
                if (sigMotion != null) {
                    runCatching { sm.requestTriggerSensor(significantMotionTrigger, sigMotion) }
                }
            }
        }
    }

    private fun scheduleSignificantMotionRearm() {
        mainHandler.removeCallbacks(significantMotionRearmRunnable)
        mainHandler.postDelayed(significantMotionRearmRunnable, SIGNIFICANT_MOTION_REARM_DELAY_MS)
    }

    private val stepDetectorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (!started.get() || _powerMode.value != LocationPowerMode.LOW_POWER_GEOFENCE) return
            val anchor = currentWifiAnchor()
            if (isHomeOrWorkWifiAnchor(anchor)) {
                stepWakeAccumulator.reset()
                return
            }
            val nowMs = sensorSampleTimeMs(event?.timestamp ?: return) ?: return
            if (stepWakeAccumulator.recordStep(nowMs)) {
                _significantMotionEvents.tryEmit(nowMs)
                applyPowerMode(LocationPowerMode.BALANCED_MOTION)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun start(initialMode: LocationPowerMode = LocationPowerMode.HIGH_ACCURACY_GPS) {
        synchronized(listenerLock) {
            if (!hasLocationPermission()) return
            val wasStarted = started.getAndSet(true)
            if (!wasStarted) {
                appliedPowerMode = null
            }
            applyPowerModeLocked(initialMode)
        }
    }

    fun stop() {
        synchronized(listenerLock) {
            started.set(false)
            mainHandler.removeCallbacks(finishConfirmation)
            confirmingMotion = false
            appliedPowerMode = null
            unregisterGpsUpdates()
            unregisterNetworkUpdates()
            unregisterGnssStatus()
            disarmMotionSensors()
            stepWakeAccumulator.reset()
            _powerMode.value = LocationPowerMode.LOW_POWER_GEOFENCE
        }
    }

    /**
     * Switches hardware location listeners to match [mode].
     * No-ops cleanly when already running with the same [appliedPowerMode] so repeated fixes
     * never re-register `LocationManager` listeners or trigger immediate cached-fix loops.
     * In [LocationPowerMode.LOW_POWER_GEOFENCE], high-power GPS & GNSS listeners are explicitly
     * unregistered and replaced by hardware significant-motion / step triggers.
     */
    fun applyPowerMode(mode: LocationPowerMode) {
        synchronized(listenerLock) {
            applyPowerModeLocked(mode)
        }
    }

    private var confirmingMotion = false
    private val finishConfirmation = Runnable {
        synchronized(listenerLock) {
            if (confirmingMotion && started.get() && appliedPowerMode == LocationPowerMode.BALANCED_MOTION) {
                appliedPowerMode = null
                applyPowerModeLocked(LocationPowerMode.BALANCED_MOTION)
            }
        }
    }

    fun confirmMotionIfNeeded() = synchronized(listenerLock) {
        if (!started.get() || confirmingMotion || appliedPowerMode != LocationPowerMode.BALANCED_MOTION ||
            isAnchoredAtHomeOrWorkWifi() || !hasFineLocationPermission()
        ) return@synchronized
        confirmingMotion = true
        registerGpsUpdates(MotionGeofenceEngine.CONFIRM_INTERVAL_MS, 10f, includeFusedSecondary = false)
        mainHandler.postDelayed(finishConfirmation, MotionGeofenceEngine.MOTION_WINDOW_MAX_AGE_MS)
    }

    private fun applyPowerModeLocked(requested: LocationPowerMode) {
        val mode = if (isAnchoredAtHomeOrWorkWifi()) LocationPowerMode.LOW_POWER_GEOFENCE else requested
        _powerMode.value = mode
        if (!started.get() || !hasLocationPermission()) return
        if (appliedPowerMode == mode) return

        mainHandler.removeCallbacks(finishConfirmation)
        confirmingMotion = false
        appliedPowerMode = mode
        when (mode) {
            LocationPowerMode.HIGH_ACCURACY_GPS -> {
                disarmMotionSensors()
                registerGpsUpdates(minTimeMs = MotionGeofenceEngine.CONFIRM_INTERVAL_MS, minDistanceM = 10f, includeFusedSecondary = true)
                registerGnssStatus()
                registerNetworkUpdates(minTimeMs = 45_000L, minDistanceM = 30f)
            }
            LocationPowerMode.BALANCED_MOTION -> {
                disarmMotionSensors()
                registerGpsUpdates(minTimeMs = MotionGeofenceEngine.BALANCED_INTERVAL_MS, minDistanceM = 35f, includeFusedSecondary = false)
                registerGnssStatus()
                registerNetworkUpdates(minTimeMs = 90_000L, minDistanceM = 50f)
            }
            LocationPowerMode.LOW_POWER_GEOFENCE -> {
                // CRITICAL: Actually release GPS + GNSS hardware so battery stays cool while stationary!
                unregisterGpsUpdates()
                unregisterGnssStatus()
                stepWakeAccumulator.reset()
                registerNetworkUpdates(minTimeMs = 10L * 60L * 1000L, minDistanceM = 150f)
                armMotionSensors()
            }
        }
    }

    /**
     * Multi-sample ultra-precision GNSS burst (`3–5s`) used on manual 1-tap upload, Tailscale/VPN
     * reconnect, or high-accuracy tick:
     * - Collects candidate fixes in parallel from BOTH [LocationManager.GPS_PROVIDER] (guaranteed
     *   hardware WGS-84!) and [LocationManager.FUSED_PROVIDER] (API 31+).
     * - Rejects fixes with `accuracy > 50m` or `elapsedRealtimeNanos` age `> 10s`.
     * - Picks the lowest-error fix (preferring hardware GPS_PROVIDER) and attaches live
     *   [GnssStatus] metadata (`satellitesUsed`, `avgCn0DbHz`, `dualFreqL5Locked`).
     */
    /**
     * Background-safe GNSS burst wrapper honoring the Home/Work Wi-Fi Anchor iron gate:
     * returns `null` immediately with ZERO GNSS hardware wake when anchored on Home or Work Wi-Fi.
     */
    suspend fun requestBackgroundHighPrecisionBurstFix(
        burstWindowMs: Long = DEFAULT_BURST_WINDOW_MS,
        hardTimeoutMs: Long = DEFAULT_BURST_HARD_TIMEOUT_MS,
    ): RawLocationFix? {
        if (shouldSuppressGnssBurstForWifiAnchor(currentWifiAnchor(), isManualUserAction = false)) {
            return null
        }
        return requestHighPrecisionBurstFix(burstWindowMs, hardTimeoutMs)
    }

    @SuppressLint("MissingPermission")
    suspend fun requestHighPrecisionBurstFix(
        burstWindowMs: Long = DEFAULT_BURST_WINDOW_MS,
        hardTimeoutMs: Long = DEFAULT_BURST_HARD_TIMEOUT_MS,
    ): RawLocationFix? {
        if (!hasLocationPermission()) return null
        val lm = locationManager ?: return null

        val wasGnssRegistered = gnssCallbackRegistered.get()
        if (!wasGnssRegistered) {
            registerGnssStatus()
        }

        val candidates = CopyOnWriteArrayList<RawLocationFix>()
        val earlyGoodFixSignal = CompletableDeferred<Unit>()
        val burstStartMs = SystemClock.elapsedRealtime()
        val signals = CopyOnWriteArrayList<CancellationSignal>()
        val tempListeners = mutableListOf<LocationListenerCompat>()

        fun acceptCandidate(location: Location) {
            recordHardwareGpsIfApplicable(location)
            val raw = location.toRawFix(gnssSnapshot = currentFreshGnssSnapshot())
            candidates.add(raw)

            val nowElapsed = SystemClock.elapsedRealtimeNanos()
            val ageMs = if (raw.elapsedRealtimeNanos > 0L && nowElapsed >= raw.elapsedRealtimeNanos) {
                (nowElapsed - raw.elapsedRealtimeNanos) / 1_000_000L
            } else {
                (System.currentTimeMillis() - raw.timestampMs).coerceAtLeast(0L)
            }
            val elapsedBurstMs = SystemClock.elapsedRealtime() - burstStartMs
            val isTrustedGps = isTrustedHardwareGnssFix(
                provider = raw.provider,
                extrasHint = raw.extrasHint,
                satellitesUsed = raw.satellitesUsed,
            )
            val isCrispHardwareGps = isTrustedGps &&
                raw.accuracyMeters in 0.1f..EARLY_EXIT_GPS_ACCURACY_M &&
                ageMs <= MAX_BURST_AGE_MS
            val isL5CrispFix = raw.dualFreqL5Locked &&
                isTrustedGps &&
                raw.accuracyMeters in 0.1f..EARLY_EXIT_L5_ACCURACY_M &&
                ageMs <= MAX_BURST_AGE_MS
            if ((isCrispHardwareGps || isL5CrispFix) &&
                candidates.size >= 2 &&
                elapsedBurstMs >= MIN_BURST_EARLY_EXIT_MS
            ) {
                earlyGoodFixSignal.complete(Unit)
            }
        }

        val providersToSample = buildList {
            if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
            ) {
                add(LocationManager.FUSED_PROVIDER)
            }
        }

        try {
            providersToSample.forEach { provider ->
                val listener = object : LocationListenerCompat {
                    override fun onLocationChanged(location: Location) {
                        acceptCandidate(location)
                    }
                }
                tempListeners += listener
                runCatching {
                    lm.requestLocationUpdates(
                        provider,
                        BURST_SAMPLE_INTERVAL_MS,
                        0f,
                        listener,
                        Looper.getMainLooper(),
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val signal = CancellationSignal()
                    signals += signal
                    runCatching {
                        lm.getCurrentLocation(provider, signal, callbackExecutor) { loc ->
                            if (loc != null) {
                                acceptCandidate(loc)
                            }
                        }
                    }
                }
            }

            if (providersToSample.isEmpty()) {
                return requestSingleFix(timeoutMs = hardTimeoutMs)
            }

            // Wait up to burstWindowMs (3.8s), allowing early exit once crisp hardware GPS locks
            withTimeoutOrNull(burstWindowMs) {
                earlyGoodFixSignal.await()
            }

            // If no valid fresh candidate arrived yet, extend up to hardTimeoutMs (5.0s)
            val remainingMs = (hardTimeoutMs - (SystemClock.elapsedRealtime() - burstStartMs)).coerceAtLeast(0L)
            if (remainingMs > 200L && selectBestBurstFix(
                    candidates = candidates,
                    nowElapsedNanos = SystemClock.elapsedRealtimeNanos(),
                    nowWallMs = System.currentTimeMillis(),
                ) == null
            ) {
                withTimeoutOrNull(remainingMs) {
                    while (candidates.none { isValidBurstCandidate(it, SystemClock.elapsedRealtimeNanos(), System.currentTimeMillis()) }) {
                        delay(200L)
                    }
                }
            }

            val gnss = currentFreshGnssSnapshot()
            val bestStrict = selectBestBurstFix(
                candidates = candidates,
                nowElapsedNanos = SystemClock.elapsedRealtimeNanos(),
                nowWallMs = System.currentTimeMillis(),
            )
            if (bestStrict != null) {
                return bestStrict.withGnss(gnss)
            }

            // Indoor fallback: pick lowest-error candidate collected during burst even if >50m
            val bestCollected = candidates
                .filter { it.accuracyMeters > 0f }
                .minByOrNull { candidate ->
                    val providerBias = if (isTrustedHardwareGnssFix(
                            provider = candidate.provider,
                            extrasHint = candidate.extrasHint,
                            satellitesUsed = candidate.satellitesUsed,
                        )
                    ) 0f else 15f
                    candidate.accuracyMeters + providerBias
                }
            if (bestCollected != null) {
                return bestCollected.withGnss(gnss)
            }
        } finally {
            signals.forEach { runCatching { it.cancel() } }
            tempListeners.forEach { listener -> runCatching { lm.removeUpdates(listener) } }
            if (!wasGnssRegistered && (!_gpsHardwareActive.value || !started.get())) {
                unregisterGnssStatus()
            }
        }

        // Last resort fallback (e.g., network provider or cached fix when deeply indoors)
        return requestSingleFix(timeoutMs = 3_500L)
    }

    @SuppressLint("MissingPermission")
    suspend fun requestSingleFix(
        timeoutMs: Long = 10_000L,
        allowHardwareGps: Boolean = !isAnchoredAtHomeOrWorkWifi(),
    ): RawLocationFix? {
        if (!hasLocationPermission()) return null
        val lm = locationManager ?: return null

        val anchored = isAnchoredAtHomeOrWorkWifi()
        val effectiveAllowGps = allowHardwareGps && !anchored
        val effectiveTimeoutMs = if (!effectiveAllowGps) {
            minOf(timeoutMs, WIFI_ANCHOR_NETWORK_TIMEOUT_MS)
        } else {
            timeoutMs
        }
        val preferredProvider = selectBestEnabledProvider(
            lm = lm,
            isAnchoredAtHomeOrWorkWifi = anchored,
            allowHardwareGps = effectiveAllowGps,
        )
        val liveFix = if (preferredProvider != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            withTimeoutOrNull(effectiveTimeoutMs) {
                suspendCancellableCoroutine<RawLocationFix?> { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    runCatching {
                        lm.getCurrentLocation(preferredProvider, signal, callbackExecutor) { loc ->
                            if (loc != null) {
                                recordHardwareGpsIfApplicable(loc)
                            }
                            if (cont.isActive) {
                                cont.resume(loc?.toRawFix(gnssSnapshot = currentFreshGnssSnapshot()))
                            }
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        } else {
            null
        }

        if (liveFix != null && System.currentTimeMillis() - liveFix.timestampMs in 0L..60_000L) return liveFix
        return getBestLastKnownFix(lm, effectiveAllowGps)
    }

    @SuppressLint("MissingPermission")
    private fun registerGpsUpdates(
        minTimeMs: Long,
        minDistanceM: Float,
        includeFusedSecondary: Boolean,
    ) {
        val lm = locationManager ?: return
        unregisterGpsUpdates()

        val gpsEnabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val fusedEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)

        var anyRegistered = false
        // ALWAYS prefer explicit GPS_PROVIDER (guaranteed hardware WGS-84!)
        if (gpsEnabled) {
            runCatching {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    minTimeMs,
                    minDistanceM,
                    gpsLocationListener,
                    Looper.getMainLooper(),
                )
                anyRegistered = true
            }
        }
        // Optionally listen to FUSED_PROVIDER as secondary (or primary only if GPS is unavailable)
        if (fusedEnabled && (includeFusedSecondary || !gpsEnabled)) {
            runCatching {
                lm.requestLocationUpdates(
                    LocationManager.FUSED_PROVIDER,
                    if (gpsEnabled) maxOf(minTimeMs * 2L, 30_000L) else minTimeMs,
                    minDistanceM,
                    fusedLocationListener,
                    Looper.getMainLooper(),
                )
                anyRegistered = true
            }
        }
        _gpsHardwareActive.value = anyRegistered
    }

    private fun unregisterGpsUpdates() {
        val lm = locationManager ?: return
        runCatching { lm.removeUpdates(gpsLocationListener) }
        runCatching { lm.removeUpdates(fusedLocationListener) }
        _gpsHardwareActive.value = false
    }

    @SuppressLint("MissingPermission")
    private fun registerGnssStatus() {
        val lm = locationManager ?: return
        if (!hasFineLocationPermission()) return
        if (!gnssCallbackRegistered.compareAndSet(false, true)) return
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                lm.registerGnssStatusCallback(callbackExecutor, gnssStatusCallback)
            } else {
                @Suppress("DEPRECATION")
                lm.registerGnssStatusCallback(gnssStatusCallback, mainHandler)
            }
        }.getOrDefault(false)
        if (!ok) {
            gnssCallbackRegistered.set(false)
        }
    }

    private fun unregisterGnssStatus() {
        val lm = locationManager ?: return
        if (!gnssCallbackRegistered.compareAndSet(true, false)) return
        runCatching { lm.unregisterGnssStatusCallback(gnssStatusCallback) }
    }

    @SuppressLint("MissingPermission")
    private fun registerNetworkUpdates(minTimeMs: Long, minDistanceM: Float) {
        val lm = locationManager ?: return
        unregisterNetworkUpdates()
        if (!runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
            return
        }
        runCatching {
            lm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                minTimeMs,
                minDistanceM,
                networkLocationListener,
                Looper.getMainLooper(),
            )
        }
    }

    private fun unregisterNetworkUpdates() {
        val lm = locationManager ?: return
        runCatching { lm.removeUpdates(networkLocationListener) }
    }

    fun hasActivityRecognitionPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun armMotionSensors() {
        val sm = sensorManager ?: return
        val sigMotion = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        if (sigMotion != null) {
            runCatching { sm.requestTriggerSensor(significantMotionTrigger, sigMotion) }
        }
        if (isAnchoredAtHomeOrWorkWifi()) {
            // Skip TYPE_STEP_DETECTOR while anchored at Home/Work Wi-Fi (re-armed automatically on Wi-Fi exit)
            if (stepListenerRegistered) {
                runCatching { sm.unregisterListener(stepDetectorListener) }
                stepListenerRegistered = false
            }
            return
        }
        if (hasActivityRecognitionPermission()) {
            val stepDetector = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
            if (stepDetector != null && !stepListenerRegistered) {
                stepListenerRegistered = runCatching {
                    sm.registerListener(
                        stepDetectorListener,
                        stepDetector,
                        SensorManager.SENSOR_DELAY_NORMAL,
                        STEP_DETECTOR_BATCH_LATENCY_US,
                    )
                }.getOrDefault(false)
            }
        }
    }

    private fun disarmMotionSensors() {
        mainHandler.removeCallbacks(significantMotionRearmRunnable)
        val sm = sensorManager ?: return
        val sigMotion = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        if (sigMotion != null) {
            runCatching { sm.cancelTriggerSensor(significantMotionTrigger, sigMotion) }
        }
        if (stepListenerRegistered) {
            runCatching { sm.unregisterListener(stepDetectorListener) }
            stepListenerRegistered = false
        }
    }

    private fun selectBestEnabledProvider(
        lm: LocationManager,
        isAnchoredAtHomeOrWorkWifi: Boolean = isAnchoredAtHomeOrWorkWifi(),
        allowHardwareGps: Boolean = !isAnchoredAtHomeOrWorkWifi,
    ): String? {
        val allCandidates = buildList {
            add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        val enabled = allCandidates.filterTo(LinkedHashSet()) { provider ->
            runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
        }
        return selectPreferredSingleFixProvider(
            enabledProviders = enabled,
            isAnchoredAtHomeOrWorkWifi = isAnchoredAtHomeOrWorkWifi,
            allowHardwareGps = allowHardwareGps,
        )
    }

    @SuppressLint("MissingPermission")
    private fun getBestLastKnownFix(lm: LocationManager, allowGps: Boolean): RawLocationFix? {
        val nowMs = System.currentTimeMillis()
        val providers = buildList {
            if (allowGps) add(LocationManager.GPS_PROVIDER)
            if (allowGps && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        val fixes = providers.mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()?.takeIf {
                nowMs - it.time in 0L..60_000L && (allowGps || it.provider == LocationManager.NETWORK_PROVIDER)
            }
        }
        fixes.firstOrNull { isHardwareGpsProvider(it.provider) }?.let { recordHardwareGpsIfApplicable(it) }
        val freshGnss = currentFreshGnssSnapshot()
        // Prefer recent trusted hardware GPS fix within 60s before older/coarser cached fixes
        val recentGps = fixes.firstOrNull {
            isTrustedHardwareGnssFix(
                provider = it.provider,
                extrasHint = LocationExtrasHint.fromBundle(it.extras),
                satellitesUsed = freshGnss?.satellitesUsed,
            ) && (nowMs - it.time) in 0L..60_000L && it.accuracy <= 50f
        }
        val best = recentGps ?: fixes.maxByOrNull { it.time }
        return best?.toRawFix(gnssSnapshot = freshGnss)
    }

    private fun recordHardwareGpsIfApplicable(location: Location) {
        val extrasHint = LocationExtrasHint.fromBundle(location.extras)
        val gnssSnap = currentFreshGnssSnapshot()
        if (!isTrustedHardwareGnssFix(location.provider, extrasHint, gnssSnap?.satellitesUsed)) return
        if (location.accuracy <= 0f || location.accuracy > 80f) return
        val ts = if (location.time > 0L) location.time else System.currentTimeMillis()
        _lastHardwareGpsFix.value = ReferenceGpsFix(
            latitude = CoordinateSystemDetector.roundSixDecimals(location.latitude),
            longitude = CoordinateSystemDetector.roundSixDecimals(location.longitude),
            accuracyMeters = location.accuracy,
            timestampMs = ts,
        )
    }

    private fun currentFreshGnssSnapshot(): GnssQualitySnapshot? {
        val snap = _gnssQuality.value
        if (snap.updatedAtMs <= 0L) return null
        if ((System.currentTimeMillis() - snap.updatedAtMs) > GNSS_SNAPSHOT_MAX_AGE_MS) return null
        return snap
    }

    private fun emitFix(location: Location) {
        val raw = location.toRawFix(gnssSnapshot = currentFreshGnssSnapshot())
        if (shouldDropSecondaryProviderFix(raw, _lastHardwareGpsFix.value)) {
            return
        }
        _fixes.tryEmit(raw)
    }

    private fun Location.toRawFix(gnssSnapshot: GnssQualitySnapshot? = null): RawLocationFix {
        val extrasHint = LocationExtrasHint.fromBundle(extras)
        val providerName = provider ?: LocationManager.GPS_PROVIDER
        val satUsed = gnssSnapshot?.satellitesUsed
        val strongSats = gnssSnapshot?.strongSatellitesUsed
        val avgCn0 = gnssSnapshot?.avgCn0DbHz?.takeIf { it > 0f }
        val indoorWeak = isIndoorWeakFix(
            provider = providerName,
            accuracyMeters = accuracy,
            strongSatellitesUsed = strongSats,
            satellitesUsed = satUsed,
            avgCn0DbHz = avgCn0,
            extrasHint = extrasHint,
        )
        val rawHasSpeed = hasSpeed()
        val rawHasSpeedAcc = hasSpeedAccuracy()
        val rawSpeedAcc = if (rawHasSpeedAcc) speedAccuracyMetersPerSecond else null
        val gatedSpeed = if (rawHasSpeed) {
            resolveGatedSpeedMps(
                rawSpeedMps = speed,
                hasSpeedAccuracy = rawHasSpeedAcc,
                speedAccuracyMps = rawSpeedAcc,
                indoorWeak = indoorWeak,
            )
        } else {
            0f
        }
        return RawLocationFix(
            latitude = CoordinateSystemDetector.roundSixDecimals(latitude),
            longitude = CoordinateSystemDetector.roundSixDecimals(longitude),
            provider = providerName,
            accuracyMeters = accuracy,
            altitudeMeters = if (hasAltitude()) altitude else null,
            speedMps = gatedSpeed,
            bearing = if (hasBearing()) bearing else null,
            timestampMs = if (time > 0L) time else System.currentTimeMillis(),
            elapsedRealtimeNanos = elapsedRealtimeNanos,
            satellitesUsed = satUsed,
            strongSatellitesUsed = strongSats,
            avgCn0DbHz = avgCn0,
            dualFreqL5Locked = gnssSnapshot?.dualFreqL5Locked == true,
            extrasHint = extrasHint,
            speedAccuracyMps = rawSpeedAcc,
            hasSpeedAccuracy = rawHasSpeedAcc,
        )
    }

    private fun RawLocationFix.withGnss(gnss: GnssQualitySnapshot?): RawLocationFix {
        if (gnss == null) return this
        val mergedSatellites = when {
            gnss.satellitesUsed > 0 -> gnss.satellitesUsed
            satellitesUsed != null && satellitesUsed > 0 -> satellitesUsed
            else -> gnss.satellitesUsed
        }
        val mergedStrong = when {
            gnss.strongSatellitesUsed > 0 -> gnss.strongSatellitesUsed
            strongSatellitesUsed != null && strongSatellitesUsed > 0 -> strongSatellitesUsed
            else -> gnss.strongSatellitesUsed
        }
        return copy(
            satellitesUsed = mergedSatellites,
            strongSatellitesUsed = mergedStrong,
            avgCn0DbHz = gnss.avgCn0DbHz.takeIf { it > 0f } ?: avgCn0DbHz,
            dualFreqL5Locked = dualFreqL5Locked || gnss.dualFreqL5Locked,
        )
    }

    companion object {
        const val DEFAULT_BURST_WINDOW_MS = 3_800L
        const val DEFAULT_BURST_HARD_TIMEOUT_MS = 5_000L
        const val WIFI_ANCHOR_NETWORK_TIMEOUT_MS = 2_500L
        const val BURST_SAMPLE_INTERVAL_MS = 500L
        const val MIN_BURST_EARLY_EXIT_MS = 1_500L
        const val EARLY_EXIT_GPS_ACCURACY_M = 8f
        const val EARLY_EXIT_L5_ACCURACY_M = 10f
        const val MAX_BURST_ACCURACY_METERS = 50f
        const val MAX_BURST_AGE_MS = 10_000L
        const val MAX_BURST_AGE_NANOS = MAX_BURST_AGE_MS * 1_000_000L
        internal const val GNSS_SNAPSHOT_MAX_AGE_MS = 30_000L
        const val STEP_DETECTOR_BATCH_LATENCY_US = 5_000_000
        const val SIGNIFICANT_MOTION_REARM_DELAY_MS = 5_000L

        const val GNSS_MIN_STRONG_SATS = 4
        const val GNSS_MIN_STRONG_SATS_CYCLING = 5
        const val STRONG_SAT_CN0_DBHZ = 25.0f
        const val MIN_MEAN_CN0_DBHZ = 23.0f
        const val INDOOR_WEAK_MAX_ACCURACY_M = 45.0f
        const val MAX_SPEED_ACCURACY_MPS = 1.5f
        const val GPS_ARBITRATION_WINDOW_MS = 30_000L
        const val GPS_ARBITRATION_MAX_ACCURACY_M = 30.0f

        // GPS L5 / Galileo E5a / BeiDou B2a carrier band (~1176.45 MHz)
        const val L5_CARRIER_MIN_HZ = 1_164_000_000f
        const val L5_CARRIER_MAX_HZ = 1_189_000_000f

        fun isHomeOrWorkWifiAnchor(matchedAnchor: String?): Boolean =
            matchedAnchor == "home" || matchedAnchor == "work"

        /**
         * Pure JVM-testable provider selector for `requestSingleFix`:
         * - When anchored on Home/Work Wi-Fi OR [allowHardwareGps] is `false`, strictly skips
         *   `GPS_PROVIDER` (and `FUSED_PROVIDER`) so indoor devices NEVER spin up GNSS hardware
         *   for 10s on 409 heartbeat fallback; picks fast zero-GPS `NETWORK_PROVIDER` / `PASSIVE_PROVIDER`.
         * - Otherwise prefers explicit hardware `GPS_PROVIDER` (guaranteed WGS-84) before `FUSED` / `NETWORK`.
         */
        fun selectPreferredSingleFixProvider(
            enabledProviders: Set<String>,
            isAnchoredAtHomeOrWorkWifi: Boolean,
            allowHardwareGps: Boolean = !isAnchoredAtHomeOrWorkWifi,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): String? {
            val orderedCandidates = if (isAnchoredAtHomeOrWorkWifi || !allowHardwareGps) {
                listOf(
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER,
                )
            } else {
                buildList {
                    add(LocationManager.GPS_PROVIDER)
                    if (sdkInt >= Build.VERSION_CODES.S) {
                        add(LocationManager.FUSED_PROVIDER)
                    }
                    add(LocationManager.NETWORK_PROVIDER)
                    add(LocationManager.PASSIVE_PROVIDER)
                }
            }
            return orderedCandidates.firstOrNull { it in enabledProviders }
        }

        /**
         * Home/Work Wi-Fi Anchor iron gate: suppresses background indoor GNSS bursts & GPS wakes
         * while connected to bound Home or Work Wi-Fi (manual 1-tap user actions remain allowed).
         */
        fun shouldSuppressGnssBurstForWifiAnchor(
            matchedAnchor: String?,
            isManualUserAction: Boolean = false,
        ): Boolean = !isManualUserAction && isHomeOrWorkWifiAnchor(matchedAnchor)

        /**
         * Evaluates whether stationary low-power geofence mode may wake GPS:
         * - Blocked unconditionally while connected to bound Home or Work Wi-Fi.
         * - For step detector wakes, requires `>= 20` steps within 15 seconds.
         */
        fun shouldAllowMotionWake(
            matchedAnchor: String?,
            stepsIn15s: Int,
            isSignificantMotionTrigger: Boolean = false,
        ): Boolean {
            if (isHomeOrWorkWifiAnchor(matchedAnchor)) return false
            if (isSignificantMotionTrigger) return true
            return stepsIn15s >= StepWakeAccumulator.STEP_WAKE_MIN_STEPS
        }

        fun isDualFreqL5Carrier(carrierFrequencyHz: Float): Boolean =
            carrierFrequencyHz in L5_CARRIER_MIN_HZ..L5_CARRIER_MAX_HZ

        fun isHardwareGpsProvider(provider: String?): Boolean {
            val norm = provider?.trim()?.lowercase().orEmpty()
            return norm == "gps" || norm == "gnss"
        }

        /**
         * Classifies whether a fix originates indoors or under weak GNSS reception.
         * Catches optimistic indoor accuracy reports (`accuracy=3m`) by enforcing provider,
         * strong satellite count (`usedInFix && Cn0 >= 25 dB-Hz`), and mean C/N0 gates.
         */
        fun isIndoorWeakFix(
            provider: String?,
            accuracyMeters: Float,
            strongSatellitesUsed: Int? = null,
            satellitesUsed: Int? = null,
            avgCn0DbHz: Float? = null,
            extrasHint: LocationExtrasHint? = null,
        ): Boolean {
            if (!isTrustedHardwareGnssFix(provider, extrasHint, satellitesUsed)) return true
            if (accuracyMeters <= 0f || accuracyMeters > INDOOR_WEAK_MAX_ACCURACY_M) return true
            if (strongSatellitesUsed != null && strongSatellitesUsed < GNSS_MIN_STRONG_SATS) return true
            if (strongSatellitesUsed == null && satellitesUsed != null && satellitesUsed < GNSS_MIN_STRONG_SATS) return true
            if (avgCn0DbHz != null && avgCn0DbHz > 0f && avgCn0DbHz < MIN_MEAN_CN0_DBHZ) return true
            return false
        }

        /**
         * Gates `Location.speed` strictly on API 26+ speed accuracy (`<= 1.5 m/s`) and outdoor GNSS.
         * Indoor multipath Doppler spikes (`speedAcc > 1.5 m/s` or `indoorWeak`) are clamped to `0f`.
         */
        fun resolveGatedSpeedMps(
            rawSpeedMps: Float,
            hasSpeedAccuracy: Boolean? = null,
            speedAccuracyMps: Float? = null,
            indoorWeak: Boolean = false,
        ): Float {
            if (!rawSpeedMps.isFinite() || rawSpeedMps <= 0f) return 0f
            if (indoorWeak) return 0f
            if (hasSpeedAccuracy == false) return 0f
            if (speedAccuracyMps != null) {
                if (!speedAccuracyMps.isFinite() || speedAccuracyMps < 0f || speedAccuracyMps > MAX_SPEED_ACCURACY_MPS) {
                    return 0f
                }
            }
            return rawSpeedMps
        }

        /**
         * Drops concurrent `NETWORK` / `FUSED` / zero-satellite fixes while hardware `GPS_PROVIDER`
         * delivered a recent good fix (`<= 30 s` old and `accuracy <= 30 m`), preventing dual-provider
         * datum/position ping-pong.
         */
        fun shouldDropSecondaryProviderFix(
            incoming: RawLocationFix,
            recentHardwareGpsFix: ReferenceGpsFix?,
        ): Boolean {
            if (recentHardwareGpsFix == null) return false
            if (isTrustedHardwareGnssFix(incoming.provider, incoming.extrasHint, incoming.satellitesUsed)) {
                return false
            }
            if (recentHardwareGpsFix.accuracyMeters <= 0f ||
                recentHardwareGpsFix.accuracyMeters > GPS_ARBITRATION_MAX_ACCURACY_M
            ) {
                return false
            }
            val ageMs = incoming.timestampMs - recentHardwareGpsFix.timestampMs
            return ageMs in 0L..GPS_ARBITRATION_WINDOW_MS
        }

        /**
         * True when a fix comes from `gps`/`gnss` WITHOUT Chinese map SDK markers, network
         * fallback tags, or explicit zero-satellite assisted status.
         */
        fun isTrustedHardwareGnssFix(
            provider: String?,
            extrasHint: LocationExtrasHint? = null,
            satellitesUsed: Int? = null,
        ): Boolean {
            if (!isHardwareGpsProvider(provider)) return false
            if (CoordinateSystemDetector.hasChineseMapSdkHint(extrasHint)) return false
            if (CoordinateSystemDetector.isZeroSatelliteAssistedGpsFix(extrasHint, satellitesUsed)) return false
            return true
        }

        fun isValidBurstCandidate(
            fix: RawLocationFix,
            nowElapsedNanos: Long,
            nowWallMs: Long,
        ): Boolean {
            if (fix.accuracyMeters <= 0f || fix.accuracyMeters > MAX_BURST_ACCURACY_METERS) {
                return false
            }
            if (fix.elapsedRealtimeNanos > 0L && nowElapsedNanos > 0L) {
                val ageNanos = nowElapsedNanos - fix.elapsedRealtimeNanos
                if (ageNanos > MAX_BURST_AGE_NANOS || ageNanos < -5_000_000_000L) {
                    return false
                }
            } else if (fix.timestampMs > 0L && nowWallMs > 0L) {
                val ageMs = nowWallMs - fix.timestampMs
                if (ageMs > MAX_BURST_AGE_MS || ageMs < -5_000L) {
                    return false
                }
            }
            return true
        }

        /**
         * Pure, deterministic multi-sample burst selector:
         * - Rejects fixes with `accuracy > 50m` or `elapsedRealtimeNanos` age `> 10s`.
         * - Strongly prefers explicit hardware `GPS_PROVIDER` (guaranteed WGS-84) over `FUSED_PROVIDER`
         *   unless FUSED is dramatically sharper (> 12m better accuracy).
         * - Among same-tier candidates, picks the lowest-error fix.
         */
        fun selectBestBurstFix(
            candidates: List<RawLocationFix>,
            nowElapsedNanos: Long,
            nowWallMs: Long,
        ): RawLocationFix? {
            val valid = candidates.filter { isValidBurstCandidate(it, nowElapsedNanos, nowWallMs) }
            if (valid.isEmpty()) return null

            val bestGps = valid.filter {
                isTrustedHardwareGnssFix(
                    provider = it.provider,
                    extrasHint = it.extrasHint,
                    satellitesUsed = it.satellitesUsed,
                )
            }.minByOrNull { it.accuracyMeters }
            val bestAny = valid.minByOrNull { it.accuracyMeters } ?: return null

            if (bestGps != null &&
                (bestGps.accuracyMeters <= 25f || bestGps.accuracyMeters <= bestAny.accuracyMeters + 12f)
            ) {
                return bestGps
            }
            return bestAny
        }
    }
}
