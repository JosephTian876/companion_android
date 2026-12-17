package com.companion.space.core.location

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.companion.space.R
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.discovery.NetworkTransportKind
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import com.companion.space.core.signals.WifiAnchorDetector
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.core.travel.TravelPhase
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocationRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Adaptive Location Foreground Service (`foregroundServiceType="location"`).
 * Runs [AdaptiveLocationEngine] + [MotionGeofenceEngine] + [DozeHeartbeatScheduler]
 * and piggybacks 60-second [DeviceContextSyncManager] activity/routine ticks cleanly.
 */
@AndroidEntryPoint
class LocationShareService : LifecycleService() {

    @Inject lateinit var adaptiveLocationEngine: AdaptiveLocationEngine
    @Inject lateinit var dozeHeartbeatScheduler: DozeHeartbeatScheduler
    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var locationRepository: LocationRepository
    @Inject lateinit var healthTelemetryRepository: HealthTelemetryRepository
    @Inject lateinit var liveUpdateNotificationManager: LiveUpdateNotificationManager
    @Inject lateinit var hapticFeedbackEngine: HapticFeedbackEngine
    @Inject lateinit var deviceContextSyncManager: DeviceContextSyncManager
    @Inject lateinit var motionGeofenceEngine: MotionGeofenceEngine
    @Inject lateinit var inertialMotionMonitor: InertialMotionMonitor
    @Inject lateinit var hardwareStepCounterEngine: HardwareStepCounterEngine
    @Inject lateinit var appIconManager: AppIconManager
    @Inject lateinit var travelCompanionCoordinator: TravelCompanionCoordinator
    @Inject lateinit var networkReconnectMonitor: NetworkReconnectMonitor
    @Inject lateinit var wifiAnchorDetector: WifiAnchorDetector

    private var collectorJob: Job? = null
    private var motionWakeJob: Job? = null
    private var wifiGeofenceJob: Job? = null
    private var wifiAnchorGateJob: Job? = null
    private var wifiAnchorExitDebounceJob: Job? = null
    private var activityPiggybackJob: Job? = null
    private var trackingBootstrapJob: Job? = null
    private val trackingGate = AtomicBoolean(false)
    private var lastHealthSyncAtMs: Long = 0L
    private var lastHeartbeatPiggybackElapsedMs: Long = 0L
    private var wasOnWifi: Boolean = false
    private var wasAnchoredAtHomeOrWork: Boolean = false
    private var lastProcessedFix: RawLocationFix? = null
    private var lastNotificationTitle: String = "位置陪伴已开启"
    private var lastNotificationSubtitle: String = "正在自适应节能定位"

    override fun onCreate() {
        super.onCreate()
        liveUpdateNotificationManager.ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                // Keep foreground exemption alive until the server revoke request finishes (up to 4s)
                // so Android 14–16 never freezes the process mid-revocation!
                stopTracking(removeForegroundNotification = false)
                lifecycleScope.launch {
                    try {
                        if (::locationRepository.isInitialized) {
                            withContext(NonCancellable) {
                                withTimeoutOrNull(REVOKE_NETWORK_TIMEOUT_MS) {
                                    runCatching { locationRepository.stopSharing() }
                                }
                            }
                        }
                    } finally {
                        runCatching { ServiceCompat.stopForeground(this@LocationShareService, ServiceCompat.STOP_FOREGROUND_REMOVE) }
                        stopSelf()
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_STEALTH_ONE_HOUR -> {
                stopTracking(removeForegroundNotification = false)
                lifecycleScope.launch {
                    try {
                        if (::locationRepository.isInitialized) {
                            withContext(NonCancellable) {
                                withTimeoutOrNull(REVOKE_NETWORK_TIMEOUT_MS) {
                                    runCatching { locationRepository.pauseStealthOneHour() }
                                }
                            }
                        }
                    } finally {
                        runCatching { ServiceCompat.stopForeground(this@LocationShareService, ServiceCompat.STOP_FOREGROUND_REMOVE) }
                        stopSelf()
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_REFRESH_ICON -> {
                if (collectorJob?.isActive == true || isServiceRunning) {
                    enterForegroundSafely(lastNotificationTitle, lastNotificationSubtitle, forceUpdate = true)
                    return START_STICKY
                }
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                if (!enterForegroundSafely(lastNotificationTitle, lastNotificationSubtitle, forceUpdate = true)) {
                    BootRecoveryReceiver.postGracefulResumeNotification(this)
                    stopSelf()
                    return START_NOT_STICKY
                }
                startTracking()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        stopTracking()
        super.onDestroy()
    }

    private fun startTracking() {
        if (collectorJob?.isActive == true || !trackingGate.compareAndSet(false, true)) return
        if (!adaptiveLocationEngine.hasLocationPermission()) {
            trackingGate.set(false)
            stopSelf()
            return
        }

        // Gate ALL GPS/sensor/WorkManager activation strictly behind persisted user consent!
        trackingBootstrapJob?.cancel()
        trackingBootstrapJob = lifecycleScope.launch {
            val initialSettings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()
            if (initialSettings?.allowsBackgroundLocationWork() != true) {
                stopTracking()
                stopSelf()
                return@launch
            }

            val initiallyAnchored = wifiAnchorDetector.isAnchoredAtHomeOrWork()
            wasAnchoredAtHomeOrWork = initiallyAnchored
            networkReconnectMonitor.acquireMonitoring(NetworkReconnectMonitor.OWNER_LOCATION_SERVICE)
            lastHeartbeatPiggybackElapsedMs = SystemClock.elapsedRealtime()
            adaptiveLocationEngine.start(
                if (initiallyAnchored) LocationPowerMode.LOW_POWER_GEOFENCE else LocationPowerMode.BALANCED_MOTION,
            )
            // Strictly opt-in hardware step batching: NEVER start when health/steps toggle is OFF!
            if (initialSettings.allowsHardwareStepTracking && initialSettings.healthBackgroundEnabled) {
                hardwareStepCounterEngine.startContinuousBatchTracking()
            } else {
                hardwareStepCounterEngine.stopContinuousBatchTracking()
            }
            if (initiallyAnchored) {
                inertialMotionMonitor.stop()
                travelCompanionCoordinator.suspendBarometerIfNotFlying()
            } else {
                inertialMotionMonitor.start()
                travelCompanionCoordinator.startTrackingSensors()
            }
            dozeHeartbeatScheduler.scheduleAll()
            startTrackingCollectors()
        }
    }

    private fun startTrackingCollectors() {

        motionWakeJob = lifecycleScope.launch {
            adaptiveLocationEngine.significantMotionEvents.collect {
                // Iron gate: never wake GPS or fire GNSS burst while anchored on Home/Work Wi-Fi!
                if (wifiAnchorDetector.isAnchoredAtHomeOrWork()) {
                    adaptiveLocationEngine.applyPowerMode(LocationPowerMode.LOW_POWER_GEOFENCE)
                    return@collect
                }
                val nextMode = motionGeofenceEngine.onSustainedStepWakeTriggered()
                adaptiveLocationEngine.applyPowerMode(nextMode)
                inertialMotionMonitor.start()
                travelCompanionCoordinator.resumeBarometerIfTracking()
                triggerStaleSingleFixIfAllowed()
            }
        }

        // Home/Work Wi-Fi Anchor iron gate:
        // - Connected to Home/Work Wi-Fi -> release GPS/GNSS + suspend Inertial & Barometer sensors!
        // - Disconnected from Home/Work Wi-Fi -> wait 45s anti-flap debounce before re-arming sensors & passive probe!
        wifiAnchorGateJob?.cancel()
        wifiAnchorGateJob = lifecycleScope.launch {
            wifiAnchorDetector.snapshot.collect { snap ->
                val anchored = AdaptiveLocationEngine.isHomeOrWorkWifiAnchor(snap.matchedAnchor)
                adaptiveLocationEngine.onWifiAnchorChanged(snap.matchedAnchor)
                if (anchored) {
                    wifiAnchorExitDebounceJob?.cancel()
                    wifiAnchorExitDebounceJob = null
                    wasAnchoredAtHomeOrWork = true
                    adaptiveLocationEngine.applyPowerMode(LocationPowerMode.LOW_POWER_GEOFENCE)
                    inertialMotionMonitor.stop()
                    travelCompanionCoordinator.suspendBarometerIfNotFlying()
                } else if (wasAnchoredAtHomeOrWork) {
                    wasAnchoredAtHomeOrWork = false
                    wifiAnchorExitDebounceJob?.cancel()
                    wifiAnchorExitDebounceJob = lifecycleScope.launch {
                        delay(WIFI_ANCHOR_EXIT_DEBOUNCE_MS)
                        if (!wifiAnchorDetector.isAnchoredAtHomeOrWork()) {
                            inertialMotionMonitor.start()
                            travelCompanionCoordinator.resumeBarometerIfTracking()
                            adaptiveLocationEngine.applyPowerMode(LocationPowerMode.BALANCED_MOTION)
                            triggerPassiveWifiProbeIfStale()
                        }
                    }
                }
            }
        }

        // Wi-Fi transition observer: NEVER force WALKING or HIGH_ACCURACY_GPS on router/AP drops;
        // only schedule a passive single-fix probe when location telemetry is already stale.
        wasOnWifi = networkReconnectMonitor.currentTransport.value == NetworkTransportKind.WIFI
        wifiGeofenceJob?.cancel()
        wifiGeofenceJob = lifecycleScope.launch {
            networkReconnectMonitor.transitions.collect { transition ->
                val isWifiNow = transition.transport == NetworkTransportKind.WIFI
                val exitedWifi = wasOnWifi && !isWifiNow && transition.isOnline
                wasOnWifi = isWifiNow
                if (exitedWifi && !wifiAnchorDetector.isAnchoredAtHomeOrWork()) {
                    triggerPassiveWifiProbeIfStale()
                }
            }
        }

        // Piggyback /device/activity, /device/status, health sync, AND zero-GPS /location/heartbeat
        // (>= 8 min real elapsedRealtime) so an awake FGS never lets the server TTL expire!
        activityPiggybackJob?.cancel()
        activityPiggybackJob = lifecycleScope.launch {
            while (isActive) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val isInteractive = runCatching { pm?.isInteractive == true }.getOrDefault(false)
                val isAnchored = wifiAnchorDetector.isAnchoredAtHomeOrWork()
                val waitMs = resolvePiggybackIntervalMs(
                    isScreenInteractive = isInteractive,
                    isAnchoredAtHomeOrWork = isAnchored,
                )
                val wakeTargetElapsedMs = SystemClock.elapsedRealtime() + waitMs
                while (isActive) {
                    val remainingMs = wakeTargetElapsedMs - SystemClock.elapsedRealtime()
                    if (remainingMs <= 0L) break
                    delay(minOf(remainingMs, PIGGYBACK_SLEEP_SLICE_MS))
                }
                if (!isActive) break

                runCatching { deviceContextSyncManager.onPeriodicBackgroundTick() }

                val nowElapsedMs = SystemClock.elapsedRealtime()
                val nowMs = System.currentTimeMillis()
                val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()

                // Tier (a) zero-GPS piggyback heartbeat: fires whenever real elapsed time (including
                // CPU deep sleep) reaches >= 8 minutes and no recent location upload already refreshed TTL.
                if (settings?.allowsBackgroundLocationWork() == true &&
                    shouldPiggybackLocationHeartbeat(
                        elapsedSinceLastAttemptMs = (nowElapsedMs - lastHeartbeatPiggybackElapsedMs).coerceAtLeast(0L),
                        lastSuccessfulUploadAtMs = locationRepository.lastSuccessfulUploadAtMs.value,
                        nowWallMs = nowMs,
                    )
                ) {
                    lastHeartbeatPiggybackElapsedMs = nowElapsedMs
                    val hb = runCatching { locationRepository.sendHeartbeat() }.getOrNull()
                    if (hb is com.companion.space.core.model.GatewayResult.Error && hb.reacquireLocation) {
                        runCatching { locationRepository.reacquireExpiredLocation() }
                    }
                }

                if (nowMs - lastHealthSyncAtMs >= HEALTH_PIGGYBACK_INTERVAL_MS) {
                    if (settings?.healthConnectEnabled == true && settings.healthBackgroundEnabled) {
                        if (settings.allowsHardwareStepTracking) {
                            hardwareStepCounterEngine.startContinuousBatchTracking()
                        } else {
                            hardwareStepCounterEngine.stopContinuousBatchTracking()
                        }
                        lastHealthSyncAtMs = nowMs
                        runCatching { healthTelemetryRepository.syncHealthIfEnabled(isBackground = true) }
                    } else {
                        hardwareStepCounterEngine.stopContinuousBatchTracking()
                    }
                }
            }
        }

        collectorJob = lifecycleScope.launch {
            adaptiveLocationEngine.fixes.collect { fix ->
                val settings = privacySettingsStore.currentSettings()
                if (!settings.allowsBackgroundLocationWork()) {
                    stopTracking()
                    stopSelf()
                    return@collect
                }

                // Skip rapid cached/duplicate OS redeliveries without real position, timestamp,
                // or accuracy progression (explicit user 1-tap uploads bypass this collector).
                if (isRedundantBackgroundFix(lastProcessedFix, fix)) {
                    return@collect
                }
                lastProcessedFix = fix

                // Route every raw fix through the unified 5-stage pipeline in LocationRepository
                // (Arbitration/C/N0 -> Canonical WGS-84 -> ZVU/Kalman -> Motion FSM -> Geofence/Travel -> Upload).
                val outcome = locationRepository.processBackgroundLocationFix(fix)
                val decision = outcome.decision ?: return@collect

                // Auto-suspend inertial & barometer sensors when stationary in low-power geofence!
                if (decision.powerMode == LocationPowerMode.LOW_POWER_GEOFENCE ||
                    wifiAnchorDetector.isAnchoredAtHomeOrWork()
                ) {
                    inertialMotionMonitor.stop()
                    travelCompanionCoordinator.suspendBarometerIfNotFlying()
                } else {
                    inertialMotionMonitor.start()
                    travelCompanionCoordinator.resumeBarometerIfTracking()
                }

                if (decision.geofenceEvent == GeofenceEventType.ENTER &&
                    decision.matchedPlace.kind.equals("home", ignoreCase = true)
                ) {
                    hapticFeedbackEngine.perform(HapticEmotion.HOME_ARRIVAL)
                }

                val travelPhase = travelCompanionCoordinator.travelState.value.phase
                val subtitle = when {
                    travelPhase == TravelPhase.IN_FLIGHT.wireValue -> "飞行中 · 连接恢复后更新位置"
                    travelPhase == TravelPhase.AIRPORT.wireValue -> "机场候机守护中 · 旅途陪伴就绪"
                    travelPhase == TravelPhase.COMMUTING.wireValue -> "出行途中 · 按共享设置更新位置"
                    decision.powerMode == LocationPowerMode.LOW_POWER_GEOFENCE ->
                        if (decision.matchedPlace.matched) {
                            "已在「${decision.matchedPlace.name}」静止 · 低功耗围栏待机"
                        } else {
                            "低功耗围栏待机中"
                        }
                    decision.powerMode == LocationPowerMode.HIGH_ACCURACY_GPS -> "移动中 · 实时高精度共享"
                    else -> "均衡节能定位守护中"
                }
                enterForegroundSafely("位置陪伴运行中", subtitle, forceUpdate = false)
            }
        }
    }

    private suspend fun triggerStaleSingleFixIfAllowed() {
        if (wifiAnchorDetector.isAnchoredAtHomeOrWork()) return
        val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull() ?: return
        if (!settings.allowsBackgroundLocationWork()) return
        val lastSyncMs = locationRepository.lastSuccessfulUploadAtMs.value
        val nowMs = System.currentTimeMillis()
        if (lastSyncMs <= 0L || (nowMs - lastSyncMs) > MOTION_WAKE_STALE_THRESHOLD_MS) {
            // Lightweight single fix instead of a 5-second dual-provider GNSS burst on background wake!
            val fix = runCatching { adaptiveLocationEngine.requestSingleFix(timeoutMs = 4_000L) }.getOrNull()
            if (fix != null) {
                runCatching { locationRepository.processBackgroundLocationFix(fix) }
            }
        }
    }

    private suspend fun triggerPassiveWifiProbeIfStale() {
        if (wifiAnchorDetector.isAnchoredAtHomeOrWork()) return
        val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull() ?: return
        if (!settings.allowsBackgroundLocationWork()) return
        val lastSyncMs = locationRepository.lastSuccessfulUploadAtMs.value
        val nowMs = System.currentTimeMillis()
        if (lastSyncMs <= 0L || (nowMs - lastSyncMs) > WIFI_PASSIVE_PROBE_STALE_MS) {
            val probeFix = runCatching { adaptiveLocationEngine.requestSingleFix(timeoutMs = 4_000L) }.getOrNull()
            if (probeFix != null) {
                runCatching { locationRepository.processBackgroundLocationFix(probeFix) }
            }
        }
    }

    private fun stopTracking(removeForegroundNotification: Boolean = true) {
        trackingGate.set(false)
        trackingBootstrapJob?.cancel()
        trackingBootstrapJob = null
        collectorJob?.cancel()
        collectorJob = null
        motionWakeJob?.cancel()
        motionWakeJob = null
        wifiGeofenceJob?.cancel()
        wifiGeofenceJob = null
        wifiAnchorGateJob?.cancel()
        wifiAnchorGateJob = null
        wifiAnchorExitDebounceJob?.cancel()
        wifiAnchorExitDebounceJob = null
        activityPiggybackJob?.cancel()
        activityPiggybackJob = null
        lastProcessedFix = null
        adaptiveLocationEngine.stop()
        inertialMotionMonitor.stop()
        hardwareStepCounterEngine.stopContinuousBatchTracking()
        travelCompanionCoordinator.stopTrackingSensors()
        networkReconnectMonitor.releaseMonitoring(NetworkReconnectMonitor.OWNER_LOCATION_SERVICE)
        // Intentionally preserve MotionGeofenceEngine active place & dwell state across restarts/Doze!
        isServiceRunning = false
        dozeHeartbeatScheduler.cancelAll()
        if (removeForegroundNotification) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        }
    }

    private fun enterForegroundSafely(
        title: String,
        subtitle: String,
        forceUpdate: Boolean = false,
    ): Boolean {
        if (!forceUpdate &&
            isServiceRunning &&
            lastNotificationTitle == title &&
            lastNotificationSubtitle == subtitle
        ) {
            return true
        }
        lastNotificationTitle = title
        lastNotificationSubtitle = subtitle
        val notification = buildNotification(title, subtitle)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isServiceRunning = true
            true
        }.getOrDefault(false)
    }

    internal fun buildNotification(title: String, subtitle: String): Notification {
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(packageName, "com.companion.space.MainActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            1001,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, LocationShareService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stealthIntent = Intent(this, LocationShareService::class.java).apply {
            action = ACTION_STEALTH_ONE_HOUR
        }
        val stealthPendingIntent = PendingIntent.getService(
            this,
            1003,
            stealthIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val smallIconRes = if (::appIconManager.isInitialized) {
            appIconManager.activeSmallNotificationIconRes()
        } else {
            R.drawable.ic_notification_companion
        }
        val builder = NotificationCompat.Builder(this, LiveUpdateNotificationManager.CHANNEL_LOCATION)
            .setSmallIcon(smallIconRes)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "隐身1小时", stealthPendingIntent)
            .addAction(0, "暂停共享", stopPendingIntent)

        if (::appIconManager.isInitialized) {
            builder.setColor(appIconManager.activePresetAccentColor())
            runCatching {
                appIconManager.loadActiveNotificationBitmap(AppIconManager.DEFAULT_NOTIFICATION_ICON_SIZE_PX)
            }.getOrNull()?.let { bmp ->
                builder.setLargeIcon(bmp)
            }
        }
        return builder.build()
    }

    companion object {
        const val ACTION_START = "com.companion.space.action.LOCATION_START"
        const val ACTION_STOP = "com.companion.space.action.LOCATION_STOP"
        const val ACTION_STEALTH_ONE_HOUR = "com.companion.space.action.LOCATION_STEALTH_1H"
        const val ACTION_REFRESH_ICON = "com.companion.space.action.LOCATION_REFRESH_ICON"
        const val NOTIFICATION_ID = 2001
        private const val ACTIVITY_PIGGYBACK_SCREEN_ON_MS = 60_000L
        private const val ACTIVITY_PIGGYBACK_SCREEN_ON_ANCHORED_MS = 2L * 60L * 1000L
        private const val ACTIVITY_PIGGYBACK_SCREEN_OFF_MS = 6L * 60L * 1000L
        private const val ACTIVITY_PIGGYBACK_SCREEN_OFF_ANCHORED_MS = 10L * 60L * 1000L
        private const val WIFI_ANCHOR_EXIT_DEBOUNCE_MS = 45_000L
        private const val HEALTH_PIGGYBACK_INTERVAL_MS = 10L * 60L * 1000L
        const val LOCATION_HEARTBEAT_PIGGYBACK_INTERVAL_MS = 8L * 60L * 1000L
        private const val PIGGYBACK_SLEEP_SLICE_MS = 60_000L
        private const val MOTION_WAKE_STALE_THRESHOLD_MS = 60_000L
        private const val WIFI_PASSIVE_PROBE_STALE_MS = 2L * 60L * 1000L
        private const val RAPID_DUPLICATE_WINDOW_MS = 2_000L
        private const val REVOKE_NETWORK_TIMEOUT_MS = 4_000L
        private const val RAPID_DUPLICATE_DISTANCE_M = 2.0
        private const val MEANINGFUL_ACCURACY_IMPROVEMENT_M = 5f

        /**
         * Pure JVM-testable adaptive polling backoff for background activity piggyback:
         * backs off to 6–10 minutes when the screen is off so the CPU stays in deep sleep.
         */
        fun resolvePiggybackIntervalMs(
            isScreenInteractive: Boolean,
            isAnchoredAtHomeOrWork: Boolean,
        ): Long = when {
            !isScreenInteractive && isAnchoredAtHomeOrWork -> ACTIVITY_PIGGYBACK_SCREEN_OFF_ANCHORED_MS
            !isScreenInteractive -> ACTIVITY_PIGGYBACK_SCREEN_OFF_MS
            isAnchoredAtHomeOrWork -> ACTIVITY_PIGGYBACK_SCREEN_ON_ANCHORED_MS
            else -> ACTIVITY_PIGGYBACK_SCREEN_ON_MS
        }

        /**
         * Pure JVM-testable gate for Tier (a) piggyback `/location/heartbeat`:
         * returns `true` when BOTH real elapsed time since last piggyback attempt AND age since
         * last successful location upload/heartbeat are >= 8 minutes.
         */
        fun shouldPiggybackLocationHeartbeat(
            elapsedSinceLastAttemptMs: Long,
            lastSuccessfulUploadAtMs: Long,
            nowWallMs: Long,
        ): Boolean {
            if (elapsedSinceLastAttemptMs < LOCATION_HEARTBEAT_PIGGYBACK_INTERVAL_MS) return false
            if (lastSuccessfulUploadAtMs <= 0L) return true
            return (nowWallMs - lastSuccessfulUploadAtMs) >= LOCATION_HEARTBEAT_PIGGYBACK_INTERVAL_MS
        }

        private val running = MutableStateFlow(false)
        internal val serviceRunning = running.asStateFlow()
        internal var isServiceRunning: Boolean
            get() = running.value
            set(value) {
                running.value = value
                startPending = false
            }

        @Volatile private var startPending = false

        internal fun isRedundantBackgroundFix(
            previous: RawLocationFix?,
            incoming: RawLocationFix,
        ): Boolean {
            if (previous == null) return false
            val sameOrOlderElapsed = previous.elapsedRealtimeNanos > 0L &&
                incoming.elapsedRealtimeNanos > 0L &&
                incoming.elapsedRealtimeNanos <= previous.elapsedRealtimeNanos
            val sameOrOlderWall = incoming.timestampMs <= previous.timestampMs
            val sameCoords = kotlin.math.abs(incoming.latitude - previous.latitude) < 1e-7 &&
                kotlin.math.abs(incoming.longitude - previous.longitude) < 1e-7
            val accuracyImproved = incoming.accuracyMeters > 0f &&
                previous.accuracyMeters > 0f &&
                (previous.accuracyMeters - incoming.accuracyMeters) >= MEANINGFUL_ACCURACY_IMPROVEMENT_M
            val upgradedToHardwareGps = !AdaptiveLocationEngine.isTrustedHardwareGnssFix(
                provider = previous.provider,
                extrasHint = previous.extrasHint,
                satellitesUsed = previous.satellitesUsed,
            ) && AdaptiveLocationEngine.isTrustedHardwareGnssFix(
                provider = incoming.provider,
                extrasHint = incoming.extrasHint,
                satellitesUsed = incoming.satellitesUsed,
            ) && (incoming.satellitesUsed ?: incoming.extrasHint?.satellitesInFix ?: 0) >= 4

            if (sameCoords && (sameOrOlderElapsed || sameOrOlderWall) && !accuracyImproved && !upgradedToHardwareGps) {
                return true
            }

            val deltaWallMs = incoming.timestampMs - previous.timestampMs
            if (deltaWallMs in 0L until RAPID_DUPLICATE_WINDOW_MS && !accuracyImproved && !upgradedToHardwareGps) {
                val distM = CoordinateSystemDetector.distanceMeters(
                    previous.latitude,
                    previous.longitude,
                    incoming.latitude,
                    incoming.longitude,
                )
                if (distM < RAPID_DUPLICATE_DISTANCE_M) {
                    return true
                }
            }
            return false
        }

        @Synchronized
        fun startServiceSafely(
            context: Context,
            fromBackground: Boolean = false,
        ): Boolean {
            val hasFg = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            if (!hasFg) return false
            if (fromBackground && !BootRecoveryReceiver.hasBackgroundLocationFgsPermissions(context)) {
                return false
            }
            if (isServiceRunning || startPending) return true
            startPending = true
            val intent = Intent(context, LocationShareService::class.java).apply {
                action = ACTION_START
            }
            val requested = runCatching { context.startForegroundService(intent) }.getOrNull() != null
            if (!requested) startPending = false
            return requested
        }

        fun refreshNotificationIconSafely(context: Context): Boolean {
            if (!isServiceRunning) return false
            val intent = Intent(context, LocationShareService::class.java).apply {
                action = ACTION_REFRESH_ICON
            }
            return runCatching {
                context.startService(intent)
                true
            }.getOrDefault(false)
        }

        @Synchronized
        fun stopServiceSafely(context: Context) {
            isServiceRunning = false
            val intent = Intent(context, LocationShareService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
