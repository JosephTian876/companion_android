package com.companion.space.core.signals

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.companion.space.core.activity.DeviceBatteryReceiver
import com.companion.space.core.activity.DeviceBatterySnapshot
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalPushResponse
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SystemContextSignalPayload
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.travel.TravelAppCategorySignal
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class DndSignalSnapshot(
    val dndActive: Boolean = false,
    val filterMode: String = "all", // "all" | "priority" | "none" | "alarms"
)

data class NextAlarmSnapshot(
    val triggerEpochMs: Long? = null,
    val creatorPackage: String? = null,
    val hourBucket: String? = null, // e.g. "06:00-06:59"
    val isEarlyRise: Boolean = false,
)

data class BatteryContextSnapshot(
    val batteryPercent: Double? = null,
    val charging: Boolean = false,
    val lowBatteryAlert: Boolean = false,
    val morningUnplug: Boolean = false,
)

data class SystemContextSnapshot(
    val wifi: WifiAnchorSnapshot = WifiAnchorSnapshot(),
    val route: DeviceRouteSnapshot = DeviceRouteSnapshot(),
    val dnd: DndSignalSnapshot = DndSignalSnapshot(),
    val nextAlarm: NextAlarmSnapshot = NextAlarmSnapshot(),
    val battery: BatteryContextSnapshot = BatteryContextSnapshot(),
    val updatedAtMs: Long = 0L,
    val quietConfirmedUntilMs: Long = 0L,
    val quietReleasePending: Boolean = false,
)

/**
 * Pure JVM-testable System DND, Next Alarm (clock-app allowlist modeled on Apache-2.0
 * `home-assistant/android` NextAlarmSensorManager), and Battery/Charging evaluators.
 */
object SystemNativeSignalEvaluators {

    /**
     * Clock-app package allowlist preventing false Next Alarm triggers from Tasker, Calendar,
     * Health trackers, or OEM maintenance schedulers (modeled on Apache-2.0 `home-assistant/android`).
     */
    val CLOCK_APP_ALLOWLIST: Set<String> = setOf(
        "com.google.android.deskclock",
        "com.android.deskclock",
        "com.sec.android.app.clockpackage",
        "com.miui.clock",
        "com.coloros.alarmclock",
        "com.heytap.alarmclock",
        "com.oneplus.deskclock",
        "com.huawei.deskclock",
        "com.hihonor.deskclock",
        "com.vivo.alarmclock",
        "com.bbk.alarmclock",
        "com.asus.deskclock",
        "com.sonyericsson.organizer",
        "com.motorola.timeweatherwidget",
        "com.urbandroid.sleep",
        "droom.sleepifucan",
        "com.alarmclock.xtreme",
        "com.alarmclock.xtreme.free",
        "com.better.alarm",
        "com.amdroidalarmclock.amdroid",
        "com.simplemobiletools.clock",
        "org.fossify.clock",
    )

    fun evaluateDnd(interruptionFilter: Int): DndSignalSnapshot = when (interruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_PRIORITY ->
            DndSignalSnapshot(dndActive = true, filterMode = "priority")
        NotificationManager.INTERRUPTION_FILTER_NONE ->
            DndSignalSnapshot(dndActive = true, filterMode = "none")
        NotificationManager.INTERRUPTION_FILTER_ALARMS ->
            DndSignalSnapshot(dndActive = true, filterMode = "alarms")
        else ->
            DndSignalSnapshot(dndActive = false, filterMode = "all")
    }

    fun isAllowedClockPackage(packageName: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (pkg.isBlank()) return false
        return pkg in CLOCK_APP_ALLOWLIST ||
            pkg.endsWith(".deskclock") ||
            pkg.endsWith(".alarmclock") ||
            pkg.endsWith(".clockpackage")
    }

    fun evaluateNextAlarm(
        triggerTimeMs: Long?,
        creatorPackage: String?,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): NextAlarmSnapshot {
        if (triggerTimeMs == null || triggerTimeMs <= nowMs) {
            return NextAlarmSnapshot()
        }
        // Only honor real clock apps (unless creatorPackage is null on restricted OEMs where
        // AlarmClockInfo.showIntent is null, in which case still guard within 48h window).
        if (!creatorPackage.isNullOrBlank() && !isAllowedClockPackage(creatorPackage)) {
            return NextAlarmSnapshot()
        }
        // Ignore far-future alarms (> 36h away)
        if (triggerTimeMs - nowMs > 36L * 60L * 60L * 1000L) {
            return NextAlarmSnapshot()
        }
        val local = Instant.ofEpochMilli(triggerTimeMs).atZone(zoneId).toLocalTime()
        val hour = local.hour
        val bucket = String.format(Locale.US, "%02d:00-%02d:59", hour, hour)
        val isEarlyRise = hour in 4..6
        return NextAlarmSnapshot(
            triggerEpochMs = triggerTimeMs,
            creatorPackage = creatorPackage,
            hourBucket = bucket,
            isEarlyRise = isEarlyRise,
        )
    }

    fun evaluateBattery(
        current: DeviceBatterySnapshot,
        wasChargingPreviously: Boolean,
        localHour: Int,
    ): BatteryContextSnapshot {
        val pct = current.batteryPercent
        val lowAlert = current.chargingKnown && pct != null && pct <= 15.0 && !current.isCharging
        val morningUnplug = current.chargingKnown && wasChargingPreviously && !current.isCharging && localHour in 5..11
        return BatteryContextSnapshot(
            batteryPercent = pct,
            charging = current.isCharging,
            lowBatteryAlert = lowAlert,
            morningUnplug = morningUnplug,
        )
    }

    fun buildOutboundPayload(
        snapshot: SystemContextSnapshot,
        settings: PrivacySettings,
    ): SystemContextSignalPayload? {
        if (!settings.systemContextSignalsEnabled) return null
        val device = snapshot.battery.takeIf { settings.deviceStatusSharingEnabled }
        return SystemContextSignalPayload(
            wifiAnchor = snapshot.wifi.matchedAnchor.takeUnless { settings.isLocationStealthActive() },
            audioRoute = snapshot.route.audioRoute,
            carBluetoothConnected = snapshot.route.audioRoute == "car_audio",
            drivingQuietShield = snapshot.route.drivingQuietShield,
            dndActive = snapshot.dnd.dndActive,
            dndFilterMode = snapshot.dnd.filterMode,
            nextAlarmHourBucket = snapshot.nextAlarm.hourBucket,
            isEarlyRise = snapshot.nextAlarm.isEarlyRise,
            batteryPercent = device?.batteryPercent,
            charging = device?.charging,
            lowBatteryAlert = device?.lowBatteryAlert,
            morningUnplug = device?.morningUnplug,
            capturedAt = (snapshot.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()) / 1000.0,
        )
    }
}

/**
 * Orchestrates all zero-dependency system native signals:
 * 1. Wi-Fi Home/Work anchor (`<2s` instant home arrival)
 * 2. Audio/Bluetooth route (`car_audio` + driving quiet shield, `headphones` commute)
 * 3. System DND (`INTERRUPTION_FILTER`)
 * 4. Next System Alarm (`AlarmManager.nextAlarmClock` with clock-app allowlist)
 * 5. Battery / Charging (`low_battery_alert`, `charging`, `morning_unplug`)
 * (Signal #6: Health Connect `ExerciseSessionRecord` runs through `HealthConnectBridge`.)
 */
@Singleton
class SystemContextSignalManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val wifiAnchorDetector: WifiAnchorDetector,
    private val deviceRouteDetector: DeviceRouteDetector,
    private val travelAppCategorySignal: TravelAppCategorySignal,
    private val travelCompanionCoordinator: TravelCompanionCoordinator,
    private val network: NetworkReconnectMonitor? = null,
) {
    private val delivery = Mutex()
    private data class QuietWindow(val pairing: String, val expiresMs: Long)
    private val quietWindow = MutableStateFlow<QuietWindow?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val systemReceiverRegistered = AtomicBoolean(false)

    private val _snapshot = MutableStateFlow(SystemContextSnapshot())
    val snapshot: StateFlow<SystemContextSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var lastChargingState: Boolean = false

    @Volatile
    private var lastPushedSignature: String = ""

    @Volatile
    private var lastPushAtMs: Long = 0L

    private val systemSignalReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED,
                AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED,
                Intent.ACTION_BATTERY_LOW,
                -> {
                    refreshAndPushIfChanged()
                }
            }
        }
    }

    internal fun isSystemReceiverRegistered(): Boolean = systemReceiverRegistered.get()
    internal fun isRouteDetectorActive(): Boolean = deviceRouteDetector.isMonitoringActive()
    internal fun isWifiAnchorActive(): Boolean = wifiAnchorDetector.isMonitoringActive()

    /**
     * Unified power-state callback invoked by [com.companion.space.core.activity.DeviceContextSyncManager]'s
     * single `ACTION_POWER_CONNECTED` / `ACTION_POWER_DISCONNECTED` BroadcastReceiver so power
     * broadcasts are never registered twice.
     */
    fun onPowerStateBroadcastReceived() {
        if (!systemReceiverRegistered.get()) return
        refreshAndPushIfChanged()
    }

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return

        wifiAnchorDetector.setListeners(
            onHomeArrived = { handleInstantWifiHomeArrival() },
            onSnapshotChanged = { refreshAndPushIfChanged(forcePush = true) },
        )
        deviceRouteDetector.setOnRouteChangedListener { route ->
            if (route.travelModeHint == "car") {
                travelAppCategorySignal.record("navigation")
            }
            refreshAndPushIfChanged(forcePush = true)
        }

        // Lazy lifecycle binding: only register OS callbacks & receivers when switches are enabled!
        scope.launch {
            combine(quietWindow, snapshot) { window, state ->
                listOfNotNull(window?.expiresMs, state.quietConfirmedUntilMs.takeIf { it > 0 }).minOrNull()
            }.distinctUntilChanged().collectLatest { deadline ->
                if (deadline == null) return@collectLatest
                delay((deadline - System.currentTimeMillis()).coerceAtLeast(0))
                expireQuietWindow(System.currentTimeMillis())
            }
        }
        scope.launch {
            network?.transitions?.collect { transition ->
                if (!transition.isOnline || (quietWindow.value == null && !_snapshot.value.route.drivingQuietShield)) return@collect
                if (privacySettingsStore.currentSettings().systemContextSignalsEnabled) {
                    pushSystemContextNow(forcePush = true)
                } else releaseQuietWindow()
            }
        }
        scope.launch {
            var observedPairing: String? = null
            privacySettingsStore.settings
                .map { settings ->
                    Triple(
                        settings.pairingId,
                        settings.systemContextSignalsEnabled,
                        shouldKeepWifiAnchorActive(settings),
                    )
                }
                .distinctUntilChanged()
                .collect { (pairing, systemSignalsOn, wifiAnchorNeeded) ->
                    if (observedPairing != pairing) {
                        observedPairing = pairing
                        quietWindow.value = null
                        _snapshot.value = SystemContextSnapshot()
                        lastPushedSignature = ""
                    }
                    applyMonitoringState(
                        systemSignalsEnabled = systemSignalsOn,
                        wifiAnchorEnabled = wifiAnchorNeeded,
                    )
                }
        }
    }

    internal fun applyMonitoringState(
        systemSignalsEnabled: Boolean,
        wifiAnchorEnabled: Boolean,
    ) {
        if (wifiAnchorEnabled) {
            wifiAnchorDetector.startMonitoring()
        } else {
            wifiAnchorDetector.stopMonitoring()
        }

        if (systemSignalsEnabled) {
            deviceRouteDetector.startMonitoring()
            registerSystemSignalReceiverIfNeeded()
            refreshSnapshot()
        } else {
            deviceRouteDetector.stopMonitoring()
            unregisterSystemSignalReceiverIfNeeded()
            _snapshot.value = SystemContextSnapshot(quietReleasePending = quietWindow.value != null)
            if (quietWindow.value != null) scope.launch { releaseQuietWindow() }
            lastChargingState = false
            lastPushedSignature = ""
            lastPushAtMs = 0L
        }
    }

    private fun registerSystemSignalReceiverIfNeeded() {
        if (!systemReceiverRegistered.compareAndSet(false, true)) return
        // Power connected/disconnected is unified through DeviceContextSyncManager -> onPowerStateBroadcastReceived()
        val filter = IntentFilter().apply {
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                systemSignalReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure {
            systemReceiverRegistered.set(false)
        }
    }

    private fun unregisterSystemSignalReceiverIfNeeded() {
        if (!systemReceiverRegistered.compareAndSet(true, false)) return
        runCatching { context.unregisterReceiver(systemSignalReceiver) }
    }

    fun ensureWifiAnchorHydrated(settings: PrivacySettings): WifiAnchorSnapshot {
        val currentWifi = _snapshot.value.wifi
        if (currentWifi.updatedAtMs > 0L || currentWifi.matchedAnchor != null) {
            return currentWifi
        }
        val hydrated = wifiAnchorDetector.ensureHydrated(settings)
        _snapshot.value = _snapshot.value.copy(wifi = hydrated)
        return hydrated
    }

    fun refreshSnapshot(): SystemContextSnapshot {
        val nowMs = System.currentTimeMillis()
        val wifi = wifiAnchorDetector.refreshCurrentWifiNow()
        val route = deviceRouteDetector.refreshNow()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val filterVal = runCatching { nm?.currentInterruptionFilter }
            .getOrNull() ?: NotificationManager.INTERRUPTION_FILTER_ALL
        val dnd = SystemNativeSignalEvaluators.evaluateDnd(filterVal)

        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val nextClock = runCatching { am?.nextAlarmClock }.getOrNull()
        val creatorPkg = runCatching { nextClock?.showIntent?.creatorPackage }.getOrNull()
        val nextAlarm = SystemNativeSignalEvaluators.evaluateNextAlarm(
            triggerTimeMs = nextClock?.triggerTime,
            creatorPackage = creatorPkg,
            nowMs = nowMs,
        )

        val rawBattery = DeviceBatteryReceiver.readCurrentBattery(context)
        val localHour = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).hour
        val battery = SystemNativeSignalEvaluators.evaluateBattery(
            current = rawBattery,
            wasChargingPreviously = lastChargingState,
            localHour = localHour,
        )
        if (rawBattery.chargingKnown) lastChargingState = rawBattery.isCharging

        val next = SystemContextSnapshot(
            wifi = wifi,
            route = route,
            dnd = dnd,
            nextAlarm = nextAlarm,
            battery = battery,
            updatedAtMs = nowMs,
            quietConfirmedUntilMs = if (route.drivingQuietShield) _snapshot.value.quietConfirmedUntilMs else 0L,
            quietReleasePending = !route.drivingQuietShield && quietWindow.value != null,
        )
        _snapshot.value = next
        return next
    }

    fun currentOutboundPayload(settings: PrivacySettings): SystemContextSignalPayload? =
        SystemNativeSignalEvaluators.buildOutboundPayload(_snapshot.value, settings)

    suspend fun bindCurrentWifiAs(kind: String): Result<String> {
        val res = wifiAnchorDetector.bindCurrentWifiAs(kind)
        refreshAndPushIfChanged(forcePush = true)
        return res
    }

    suspend fun clearWifiAnchor(kind: String) {
        wifiAnchorDetector.clearWifiAnchor(kind)
        refreshAndPushIfChanged(forcePush = true)
    }

    fun refreshAndPushIfChanged(forcePush: Boolean = false) {
        scope.launch {
            pushSystemContextNow(forcePush = forcePush)
        }
    }

    /**
     * Refreshes current system native signals and pushes to `POST /device/life-signals` with
     * unified HTTP 401 session-refresh retry ([withAutoAuthRetry]) so expired tokens never
     * silently drop Home Wi-Fi / DND / car-shield / morning-unplug events.
     */
    internal suspend fun pushSystemContextNow(
        forcePush: Boolean = false,
        snapshotOverride: SystemContextSnapshot? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): GatewayResult<LifeSignalPushResponse>? = delivery.withLock {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.systemContextSignalsEnabled) return@withLock null
        val snap = snapshotOverride ?: refreshSnapshot()

        val payload = SystemNativeSignalEvaluators.buildOutboundPayload(snap, settings) ?: return@withLock null
        val sig = "${payload.wifiAnchor}|${payload.wifiSsid}|${payload.audioRoute}|${payload.drivingQuietShield}|${payload.dndActive}|${payload.nextAlarmHourBucket}|${payload.lowBatteryAlert}|${payload.morningUnplug}"
        if (!forcePush && sig == lastPushedSignature && (nowMs - lastPushAtMs) < MIN_PUSH_INTERVAL_MS) {
            return@withLock null
        }
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return@withLock null

        val batch = LifeSignalBatchRequest(
            capturedAt = nowMs / 1000.0,
            detailLevel = settings.lifeSignalDetailLevel.wireValue,
            proactiveTravelMode = settings.proactiveTravelMode.wireValue,
            systemContext = payload,
        )
        val expiry = (payload.capturedAt * 1000L).toLong() + payload.ttlSeconds * 1000L
        if (expiry <= nowMs) return@withLock null
        if (payload.drivingQuietShield) quietWindow.value = QuietWindow(settings.pairingId, expiry)
        val res = authRepository.executeWithAutoAuthRetry(baseUrl) { activeBase, token ->
            val current = privacySettingsStore.currentSettings()
            if (current.pairingId != settings.pairingId || !current.systemContextSignalsEnabled ||
                current.deviceStatusSharingEnabled != settings.deviceStatusSharingEnabled ||
                current.locationGrantId != settings.locationGrantId
            ) GatewayResult.Error("系统情景授权已变化")
            else apiClient.uploadLifeSignals(activeBase, token, batch)
        }
        if (res is GatewayResult.Success && res.data.accepted && !res.data.serverUnsupported) {
            val current = privacySettingsStore.currentSettings()
            if (current.pairingId == settings.pairingId && current.systemContextSignalsEnabled) {
                lastPushedSignature = sig
                lastPushAtMs = nowMs
                if (res.data.drivingQuietShield == payload.drivingQuietShield) {
                    if (!payload.drivingQuietShield) quietWindow.value = null
                    _snapshot.update {
                        if (it.route.drivingQuietShield != payload.drivingQuietShield) it
                        else it.copy(
                            quietConfirmedUntilMs = if (payload.drivingQuietShield) expiry else 0L,
                            quietReleasePending = false,
                        )
                    }
                }
            }
        }
        res
    }

    private fun expireQuietWindow(nowMs: Long) {
        quietWindow.update { it?.takeIf { window -> window.expiresMs > nowMs } }
        _snapshot.update {
            it.copy(
                quietReleasePending = it.quietReleasePending && quietWindow.value != null,
                quietConfirmedUntilMs = it.quietConfirmedUntilMs.takeIf { until -> until > nowMs } ?: 0L,
            )
        }
    }

    private suspend fun releaseQuietWindow() = delivery.withLock {
        val previous = quietWindow.value ?: return@withLock
        val settings = privacySettingsStore.currentSettings()
        if (settings.systemContextSignalsEnabled) return@withLock
        val now = System.currentTimeMillis()
        if (previous.pairing != settings.pairingId || now >= previous.expiresMs) {
            quietWindow.value = null
            _snapshot.update { it.copy(quietReleasePending = false) }
            return@withLock
        }
        val result = authRepository.executeWithAutoAuthRetry { base, token ->
            val latest = privacySettingsStore.currentSettings()
            if (latest.pairingId != previous.pairing || latest.systemContextSignalsEnabled) {
                GatewayResult.Error("共享设置已变更")
            } else apiClient.clearDrivingQuiet(base, token, now / 1000.0)
        }
        if (result is GatewayResult.Success && result.data.accepted && result.data.drivingQuietShield == false) {
            quietWindow.value = null
            _snapshot.update { it.copy(quietReleasePending = false, quietConfirmedUntilMs = 0L) }
        }
    }

    private suspend fun handleInstantWifiHomeArrival() {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.systemContextSignalsEnabled || settings.isLocationStealthActive()) return
        runCatching {
            travelCompanionCoordinator.onWifiHomeArrived(
                modeHint = _snapshot.value.route.travelModeHint,
                homePlaceName = "家",
            )
        }
    }

    companion object {
        private const val MIN_PUSH_INTERVAL_MS = 30_000L

        /**
         * Determines whether [WifiAnchorDetector] needs active OS NetworkCallback monitoring:
         * enabled whenever System Context Signals are ON, OR a Home/Work Wi-Fi anchor is bound
         * and needed by GPS low-power gating (`locationSharingEnabled`) or bedtime sensing
         * (`gentleRoutineEnabled`).
         */
        fun shouldKeepWifiAnchorActive(settings: PrivacySettings): Boolean {
            if (settings.systemContextSignalsEnabled) return true
            val hasBoundAnchor = settings.homeWifiAnchorHash.isNotBlank() ||
                settings.homeWifiAnchorLabel.isNotBlank() ||
                settings.workWifiAnchorHash.isNotBlank() ||
                settings.workWifiAnchorLabel.isNotBlank()
            return hasBoundAnchor && (settings.locationSharingEnabled || settings.gentleRoutineEnabled)
        }
    }
}
