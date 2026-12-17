package com.companion.space.core.activity

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.DeviceActivityRequest
import com.companion.space.core.model.DeviceStatusRequest
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ScreenHeartbeatRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.core.travel.TravelAppCategorySignal
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import com.companion.space.data.repository.LocationRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class ForegroundUsageSample(
    val packageName: String,
    val appLabel: String,
    val applicationCategory: Int = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
)

/**
 * Coordinates real-time & throttled device context uploads:
 * 1. `POST /device/status` — battery %, charging state, screen on/off, app foreground/background,
 *    local time & timezone (debounced >= 15s unless state transitions).
 * 2. `POST /device/activity` — strictly gated on opt-in toggles (`foregroundActivityEnabled`,
 *    `nowPlayingEnabled`, `gentleRoutineEnabled`). If ALL three are OFF, ZERO calls are made!
 * 3. Optional `POST /screen/heartbeat` — strictly gated on `screenHeartbeatEnabled` (default OFF).
 */
@Singleton
class DeviceContextSyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository,
    private val locationRepository: LocationRepository,
    private val apiClient: GatewayApiClient,
    private val routineDetector: GentleRoutineDetector,
    private val travelAppCategorySignal: TravelAppCategorySignal,
    private val systemContextSignalManager: SystemContextSignalManager,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)

    @Volatile
    private var appInForeground: Boolean = false

    @Volatile
    private var screenOffSinceMs: Long = 0L

    @Volatile
    private var lastStatusSignature: String = ""

    @Volatile
    private var lastCriticalStatusSignature: String = ""

    @Volatile
    private var lastStatusUploadAtMs: Long = 0L

    @Volatile
    private var lastActivityUploadAtMs: Long = 0L

    @Volatile
    private var lastRoutineScreenActivityAtMs: Long = 0L

    @Volatile
    private var lastUnlockLocationHeartbeatElapsedMs: Long = 0L

    @Volatile
    private var latestOptInCategory: String? = null

    @Volatile
    private var latestOptInCategoryAtMs: Long = 0L

    fun currentTravelAppCategoryHint(nowMs: Long = System.currentTimeMillis()): String? {
        val cat = latestOptInCategory ?: return null
        if ((nowMs - latestOptInCategoryAtMs) > TRAVEL_APP_HINT_TTL_MS) return null
        return cat.takeIf { it == "navigation" || it == "travel" }
    }

    private var nowPlayingDebounceJob: Job? = null
    private val activityWrites = Mutex()
    @Volatile private var retryRoutine: Job? = null

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> {
                    DeviceBatteryReceiver.readCurrentBattery(ctx)
                    // Single unified power broadcast fan-out (eliminates duplicate receiver in SystemContextSignalManager)
                    systemContextSignalManager.onPowerStateBroadcastReceived()
                    scope.launch {
                        syncDeviceStatus(force = false)
                        syncDeviceActivity(force = false)
                    }
                }
                Intent.ACTION_SCREEN_OFF -> {
                    screenOffSinceMs = System.currentTimeMillis()
                    scope.launch {
                        syncDeviceStatus(force = false)
                        syncRoutineScreenTransitionActivity(isUnlockEvent = false, previousScreenOffAtMs = screenOffSinceMs)
                    }
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    val wasOffAt = screenOffSinceMs
                    screenOffSinceMs = 0L
                    val isUnlock = action == Intent.ACTION_USER_PRESENT
                    scope.launch {
                        syncDeviceStatus(force = false)
                        syncRoutineScreenTransitionActivity(
                            isUnlockEvent = isUnlock,
                            previousScreenOffAtMs = wasOffAt,
                        )
                        if (isUnlock) {
                            pulseLocationHeartbeatOnUnlock()
                        }
                    }
                }
            }
        }
    }

    private suspend fun syncRoutineScreenTransitionActivity(
        isUnlockEvent: Boolean,
        previousScreenOffAtMs: Long,
    ) {
        val nowMs = System.currentTimeMillis()
        val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull() ?: return
        if (!hasAnyActivityOptIn(settings)) return

        // Only bypass screen-toggle throttle for genuine morning unlock after prolonged screen-off
        val wasLongSleepOff = previousScreenOffAtMs > 0L &&
            (nowMs - previousScreenOffAtMs) >= GentleRoutineDetector.BEDTIME_SCREEN_OFF_MIN_MS
        val isMorningHour = LocalTime.now().hour in 5..11
        val isMeaningfulWake = settings.gentleRoutineEnabled && isUnlockEvent && (wasLongSleepOff || isMorningHour)
        if (isMeaningfulWake) {
            syncDeviceActivity(force = true)
            lastRoutineScreenActivityAtMs = nowMs
            return
        }

        // Throttle routine screen on/off background activity uploads to 6 minutes (preserves cellular radio & battery)
        if ((nowMs - lastRoutineScreenActivityAtMs) >= ROUTINE_SCREEN_STATUS_THROTTLE_MS) {
            syncDeviceActivity(force = false)
            lastRoutineScreenActivityAtMs = nowMs
        }
    }

    /**
     * Tier (b) zero-GPS unlock pulse (`ACTION_USER_PRESENT`):
     * When background location sharing is enabled and the last successful upload/heartbeat is
     * stale (>= 10 min), fires a single ~100-byte pure-network `/location/heartbeat` so the
     * companion map refreshes within seconds of unlocking the phone.
     */
    internal suspend fun pulseLocationHeartbeatOnUnlock(
        nowMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): Boolean {
        val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull() ?: return false
        val elapsedSinceLastAttempt = if (lastUnlockLocationHeartbeatElapsedMs > 0L) {
            (nowElapsedMs - lastUnlockLocationHeartbeatElapsedMs).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }
        if (!shouldTriggerUnlockLocationHeartbeat(
                allowsBackgroundLocation = settings.allowsBackgroundLocationWork(),
                lastSuccessfulUploadAtMs = locationRepository.lastSuccessfulUploadAtMs.value,
                nowWallMs = nowMs,
                elapsedSinceLastAttemptMs = elapsedSinceLastAttempt,
            )
        ) {
            return false
        }
        lastUnlockLocationHeartbeatElapsedMs = nowElapsedMs
        val hb = runCatching { locationRepository.sendHeartbeat() }.getOrNull()
        if (hb is GatewayResult.Error && hb.reacquireLocation) {
            runCatching { locationRepository.reacquireExpiredLocation() }
        }
        return true
    }

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return

        DeviceBatteryReceiver.readCurrentBattery(context)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                systemStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }

        // Schedule/cancel independent opt-in GentleRoutineWorker so routine sensing works
        // even when continuous background location sharing is OFF!
        scope.launch {
            privacySettingsStore.settings
                .map { it.pairingId to it.gentleRoutineEnabled }
                .distinctUntilChanged()
                .collect { (_, enabled) ->
                    retryRoutine?.cancel()
                    routineDetector.reset()
                    if (enabled) {
                        GentleRoutineWorker.schedulePeriodicCheck(context)
                    } else {
                        GentleRoutineWorker.cancelPeriodicCheck(context)
                    }
                }
        }

        // Observe Now Playing metadata transitions (debounced 5s; StateFlow already conflates equal states)
        scope.launch {
            NowPlayingListenerService.nowPlaying.collect {
                    nowPlayingDebounceJob?.cancel()
                    nowPlayingDebounceJob = scope.launch {
                        delay(NOW_PLAYING_DEBOUNCE_MS)
                        val settings = privacySettingsStore.currentSettings()
                        if (settings.nowPlayingEnabled) {
                            syncDeviceActivity(force = true)
                        }
                    }
                }
        }
    }

    fun onAppForegrounded() {
        appInForeground = true
        scope.launch {
            syncDeviceStatus(force = true)
            syncDeviceActivity(force = true)
            syncScreenHeartbeatIfEnabled(streaming = false)
        }
    }

    fun onAppBackgrounded() {
        appInForeground = false
        scope.launch {
            syncDeviceStatus(force = true)
        }
    }

    /**
     * Called every 60s from [com.companion.space.core.location.LocationShareService]
     * to keep activity, now-playing, and gentle routine signals fresh while sharing.
     */
    suspend fun onPeriodicBackgroundTick() {
        syncDeviceStatus(force = false)
        syncDeviceActivity(force = false)
    }

    suspend fun syncDeviceStatus(force: Boolean = false): GatewayResult<Boolean> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")

        val settings = privacySettingsStore.currentSettings()
        if (!settings.deviceStatusSharingEnabled) {
            return GatewayResult.Success(false)
        }
        val battery = DeviceBatteryReceiver.readCurrentBattery(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val screenOn = runCatching { pm?.isInteractive }.getOrNull() ?: appInForeground
        val appState = if (appInForeground) "foreground" else "background"
        val nowMs = System.currentTimeMillis()
        val isLowBattery = battery.batteryPercent != null && battery.batteryPercent <= 15.0 && !battery.isCharging
        val criticalSignature = "$appState|${battery.isCharging}|$isLowBattery"
        val signature = "$criticalSignature|$screenOn|${battery.batteryPercent?.toInt()}"

        if (!shouldUploadDeviceStatus(
                force = force,
                fullSignature = signature,
                lastFullSignature = lastStatusSignature,
                criticalSignature = criticalSignature,
                lastCriticalSignature = lastCriticalStatusSignature,
                elapsedSinceLastUploadMs = (nowMs - lastStatusUploadAtMs).coerceAtLeast(0L),
                hasUploadedBefore = lastStatusUploadAtMs > 0L,
            )
        ) {
            return GatewayResult.Success(true)
        }

        val deviceName = settings.deviceName.trim().ifBlank {
            listOf(Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty())
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
                .ifBlank { "Android 设备" }
        }
        val request = DeviceStatusRequest(
            deviceName = deviceName,
            platform = "android",
            appState = appState,
            batteryPercent = battery.batteryPercent,
            charging = battery.isCharging,
            capturedAt = nowMs / 1000.0,
            screenOn = screenOn,
            localTime = OffsetDateTime.now().toString(),
            timezone = ZoneId.systemDefault().id,
            proactiveTravelMode = settings.proactiveTravelMode.wireValue,
        )

        val res = withAuthRetry(baseUrl, settings) { activeBase, tok ->
            apiClient.uploadDeviceStatus(activeBase, tok, request)
        }
        return when (res) {
            is GatewayResult.Success -> {
                lastStatusSignature = signature
                lastCriticalStatusSignature = criticalSignature
                lastStatusUploadAtMs = nowMs
                GatewayResult.Success(true)
            }
            is GatewayResult.Error -> res
        }
    }

    suspend fun syncDeviceActivity(force: Boolean = false): GatewayResult<Boolean> =
        activityWrites.withLock { uploadActivity(force, retryOnly = false) }

    internal fun mayRetryRoutine(): Boolean = routineDetector.canRetry(System.currentTimeMillis())

    private suspend fun uploadActivity(force: Boolean, retryOnly: Boolean): GatewayResult<Boolean> {
        val settings = privacySettingsStore.currentSettings()
        if (!hasAnyActivityOptIn(settings)) {
            return GatewayResult.Success(false)
        }

        val nowMs = System.currentTimeMillis()
        if (!force && (nowMs - lastActivityUploadAtMs) < ACTIVITY_MIN_INTERVAL_MS) {
            return GatewayResult.Success(true)
        }

        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")

        val usageSample = if (settings.foregroundActivityEnabled && hasUsageStatsPermission(context)) {
            queryRecentForegroundApp(context, nowMs)
        } else {
            null
        }

        val audioMusicActive = settings.nowPlayingEnabled && runCatching {
            (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.isMusicActive == true
        }.getOrDefault(false)
        val nowPlaying = if (settings.nowPlayingEnabled) {
            NowPlayingListenerService.nowPlaying.value
        } else {
            null
        }

        val routineSignal = if (settings.gentleRoutineEnabled) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val isScreenOn = runCatching { pm?.isInteractive == true }.getOrDefault(appInForeground)
            val isUnlocked = runCatching { km?.isKeyguardLocked == false }.getOrDefault(appInForeground)
            val battery = DeviceBatteryReceiver.readCurrentBattery(context)
            val savedPlacesList = runCatching { locationRepository.savedPlaces.first() }.getOrDefault(emptyList())
            val hasSavedHomePlace = savedPlacesList.any { it.kind.equals("home", ignoreCase = true) }
            val homeMatched = locationRepository.latestSnapshot.value?.place?.let { place ->
                place.matched && place.kind.equals("home", ignoreCase = true)
            } == true
            val currentWifi = systemContextSignalManager.snapshot.value.wifi
            val resolvedWifi = if (
                currentWifi.updatedAtMs == 0L &&
                currentWifi.matchedAnchor == null &&
                (settings.homeWifiAnchorHash.isNotBlank() || settings.homeWifiAnchorLabel.isNotBlank())
            ) {
                runCatching { systemContextSignalManager.ensureWifiAnchorHydrated(settings) }
                    .getOrNull() ?: currentWifi
            } else {
                currentWifi
            }
            val isOnHomeWifi = resolvedWifi.matchedAnchor == "home"
            val screenOffDuration = if (!isScreenOn && screenOffSinceMs > 0L) {
                (nowMs - screenOffSinceMs).coerceAtLeast(0L)
            } else {
                0L
            }
            routineDetector.evaluate(
                enabled = true,
                observation = RoutineObservation(
                    hourOfDay = LocalTime.now().hour,
                    isInsideHomeGeofence = homeMatched,
                    isCharging = battery.isCharging,
                    isScreenOn = isScreenOn,
                    isDeviceUnlocked = isUnlocked,
                    screenOffDurationMs = screenOffDuration,
                    nowMs = nowMs,
                    hasSavedHomePlace = hasSavedHomePlace,
                    isOnHomeWifi = isOnHomeWifi,
                    locationSharingEnabled = settings.locationSharingEnabled,
                ),
            )
        } else {
            null
        }

        if (retryOnly && routineSignal == null) return GatewayResult.Success(false)
        val payload = buildDeviceActivityPayload(
            settings = settings,
            usageSample = usageSample,
            audioMusicActive = audioMusicActive,
            nowPlaying = nowPlaying,
            routineSignal = routineSignal,
            appInForeground = appInForeground,
            nowEpochSec = nowMs / 1000.0,
        ) ?: return GatewayResult.Success(false)

        if (settings.foregroundActivityEnabled && (payload.category == "navigation" || payload.category == "travel")) {
            latestOptInCategory = payload.category
            latestOptInCategoryAtMs = nowMs
            travelAppCategorySignal.record(payload.category, nowMs)
        } else if (!settings.foregroundActivityEnabled) {
            latestOptInCategory = null
            latestOptInCategoryAtMs = 0L
            travelAppCategorySignal.record(null, nowMs)
        }

        val res = withAuthRetry(baseUrl, settings) { activeBase, tok ->
            apiClient.uploadDeviceActivity(activeBase, tok, payload)
        }
        val acknowledged = res is GatewayResult.Success && res.data.available &&
            (routineSignal == null || res.data.routineSignal == routineSignal)
        if (acknowledged) {
            if (routineSignal != null) routineDetector.confirm(routineSignal, nowMs)
            lastActivityUploadAtMs = nowMs
            return GatewayResult.Success(true)
        }
        if (routineSignal != null) {
            val temporary = res is GatewayResult.Error &&
                (res.httpCode == 0 || res.httpCode == 429 || res.httpCode in 500..599)
            if (temporary && mayRetryRoutine()) {
                retryRoutine = scope.launch {
                    delay(GentleRoutineDetector.RETRY_INTERVAL_MS)
                    activityWrites.withLock {
                        val current = privacySettingsStore.currentSettings()
                        if (current.gentleRoutineEnabled && current.pairingId == settings.pairingId && mayRetryRoutine()) {
                            uploadActivity(force = true, retryOnly = true)
                        }
                    }
                }
            } else routineDetector.stopRetrying(nowMs)
        }
        return if (res is GatewayResult.Error) res else GatewayResult.Error("小屋未确认活动摘要")
    }

    suspend fun syncScreenHeartbeatIfEnabled(streaming: Boolean = false): GatewayResult<Boolean> {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.screenHeartbeatEnabled) return GatewayResult.Success(false)
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        val clientId = authRepository.authState.value.deviceId.ifBlank { "android_client" }
        return withAuthRetry(baseUrl, settings) { activeBase, tok ->
            apiClient.sendScreenHeartbeat(
                baseUrl = activeBase,
                sessionToken = tok,
                request = ScreenHeartbeatRequest(clientId = clientId, streaming = streaming),
            )
        }
    }

    private suspend fun <T> withAuthRetry(
        initialBaseUrl: String,
        settings: PrivacySettings,
        call: suspend (activeBaseUrl: String, token: String) -> GatewayResult<T>,
    ): GatewayResult<T> = authRepository.executeWithAutoAuthRetry(initialBaseUrl) { url, token ->
        val current = privacySettingsStore.currentSettings()
        if (current.pairingId != settings.pairingId ||
            current.deviceStatusSharingEnabled != settings.deviceStatusSharingEnabled ||
            current.screenHeartbeatEnabled != settings.screenHeartbeatEnabled ||
            current.foregroundActivityEnabled != settings.foregroundActivityEnabled ||
            current.activityPrivacyMode != settings.activityPrivacyMode ||
            current.gentleRoutineEnabled != settings.gentleRoutineEnabled ||
            current.nowPlayingEnabled != settings.nowPlayingEnabled ||
            current.locationGrantId != settings.locationGrantId
        ) GatewayResult.Error("设备共享设置已变化") else call(url, token)
    }

    companion object {
        private const val CRITICAL_STATUS_DEBOUNCE_MS = 5_000L
        const val ROUTINE_SCREEN_STATUS_THROTTLE_MS = 6L * 60L * 1000L // 6 min (5–10m radio-friendly window)
        const val UNLOCK_LOCATION_HEARTBEAT_STALE_MS = 10L * 60L * 1000L
        const val UNLOCK_LOCATION_HEARTBEAT_COOLDOWN_MS = 2L * 60L * 1000L
        private const val ACTIVITY_MIN_INTERVAL_MS = 20_000L
        private const val NOW_PLAYING_DEBOUNCE_MS = 5_000L
        private const val USAGE_QUERY_WINDOW_MS = 2L * 60L * 1000L
        private const val TRAVEL_APP_HINT_TTL_MS = 15L * 60L * 1000L

        /**
         * Pure JVM-testable device status upload throttle policy:
         * - Explicit [force] or first upload always passes.
         * - Critical transitions (foreground/background switch, charger plug/unplug, <=15% low battery)
         *   use a short 30s debounce.
         * - Routine screen on/off toggles & minor battery percentage ticks are throttled to
         *   [ROUTINE_SCREEN_STATUS_THROTTLE_MS] (6 minutes) to prevent waking cellular radios dozens
         *   of times a day.
         */
        fun shouldUploadDeviceStatus(
            force: Boolean,
            fullSignature: String,
            lastFullSignature: String,
            criticalSignature: String,
            lastCriticalSignature: String,
            elapsedSinceLastUploadMs: Long,
            hasUploadedBefore: Boolean,
        ): Boolean {
            if (force || !hasUploadedBefore) return true
            if (criticalSignature != lastCriticalSignature) {
                return elapsedSinceLastUploadMs >= CRITICAL_STATUS_DEBOUNCE_MS
            }
            if (fullSignature == lastFullSignature) {
                return elapsedSinceLastUploadMs >= ROUTINE_SCREEN_STATUS_THROTTLE_MS
            }
            // Non-critical change (e.g. routine screen on/off or 1% battery tick): throttle to 6 minutes!
            return elapsedSinceLastUploadMs >= ROUTINE_SCREEN_STATUS_THROTTLE_MS
        }

        fun hasAnyActivityOptIn(settings: PrivacySettings): Boolean =
            settings.foregroundActivityEnabled ||
                settings.nowPlayingEnabled ||
                settings.gentleRoutineEnabled

        /**
         * Pure JVM-testable policy for Tier (b) `ACTION_USER_PRESENT` zero-GPS heartbeat pulse.
         * Never fires when location sharing is disabled or stealth mode is active.
         */
        fun shouldTriggerUnlockLocationHeartbeat(
            allowsBackgroundLocation: Boolean,
            lastSuccessfulUploadAtMs: Long,
            nowWallMs: Long,
            elapsedSinceLastAttemptMs: Long,
        ): Boolean {
            if (!allowsBackgroundLocation) return false
            if (elapsedSinceLastAttemptMs < UNLOCK_LOCATION_HEARTBEAT_COOLDOWN_MS) return false
            if (lastSuccessfulUploadAtMs <= 0L) return true
            return (nowWallMs - lastSuccessfulUploadAtMs) >= UNLOCK_LOCATION_HEARTBEAT_STALE_MS
        }

        /**
         * Pure, unit-testable builder enforcing ALL privacy opt-in gates:
         * - Returns `null` if ALL three opt-in switches are OFF (`false`).
         * - Never emits `nowPlaying` when `nowPlayingEnabled == false`.
         * - Never emits `routineSignal` when `gentleRoutineEnabled == false`.
         * - Never reads/emits foreground app package when `foregroundActivityEnabled == false`.
         */
        fun buildDeviceActivityPayload(
            settings: PrivacySettings,
            usageSample: ForegroundUsageSample?,
            audioMusicActive: Boolean,
            nowPlaying: NowPlayingInfo?,
            routineSignal: String?,
            appInForeground: Boolean = true,
            nowEpochSec: Double = System.currentTimeMillis() / 1000.0,
        ): DeviceActivityRequest? {
            if (!hasAnyActivityOptIn(settings)) return null

            val classified = if (settings.foregroundActivityEnabled && usageSample != null && usageSample.packageName.isNotBlank()) {
                AppActivityClassifier.classify(
                    packageName = usageSample.packageName,
                    rawAppLabel = usageSample.appLabel,
                    privacyMode = settings.activityPrivacyMode,
                    applicationCategory = usageSample.applicationCategory,
                )
            } else {
                null
            }

            val allowedNowPlaying = if (settings.nowPlayingEnabled) nowPlaying else null
            val allowedRoutine = if (settings.gentleRoutineEnabled) routineSignal?.takeIf { it.isNotBlank() } else null
            val effectiveMusicPlaying = settings.nowPlayingEnabled &&
                (allowedNowPlaying?.isPlaying == true || audioMusicActive || classified?.isMusicApp == true)

            // If nothing meaningful is available to report right now, skip uploading noise
            if (classified == null && allowedNowPlaying == null && allowedRoutine == null && !effectiveMusicPlaying) {
                return null
            }

            val appId = classified?.appId ?: when {
                allowedNowPlaying != null -> "media_session"
                allowedRoutine != null -> "routine"
                else -> "music"
            }
            val appLabel = classified?.appLabel ?: when {
                allowedNowPlaying != null -> allowedNowPlaying.app.ifBlank { "音乐播放器" }
                allowedRoutine != null -> "日常作息"
                else -> "音乐播放"
            }
            val displayTitle = when {
                allowedNowPlaying != null && allowedNowPlaying.isPlaying -> {
                    if (allowedNowPlaying.artist.isNotBlank()) {
                        "${allowedNowPlaying.title} - ${allowedNowPlaying.artist}"
                    } else {
                        allowedNowPlaying.title
                    }
                }
                classified != null -> classified.displayTitle
                allowedRoutine == GentleRoutineDetector.SIGNAL_BEDTIME_LIKELY -> "准备休息"
                allowedRoutine == GentleRoutineDetector.SIGNAL_MORNING_AWAKE -> "刚刚醒来"
                effectiveMusicPlaying -> "正在听歌"
                else -> appLabel
            }
            val category = classified?.category ?: when {
                effectiveMusicPlaying || allowedNowPlaying != null -> "music"
                allowedRoutine != null -> "routine"
                else -> "other"
            }
            val musicSource = if (!settings.nowPlayingEnabled) "" else allowedNowPlaying?.app?.takeIf { it.isNotBlank() }
                ?: if (classified?.isMusicApp == true) classified.appLabel else ""

            return DeviceActivityRequest(
                consent = true,
                capturedAt = nowEpochSec,
                appId = appId,
                appLabel = appLabel,
                displayTitle = displayTitle,
                category = category,
                appState = if (appInForeground) "foreground" else "background",
                privacyMode = settings.activityPrivacyMode,
                musicPlaying = effectiveMusicPlaying,
                musicSource = musicSource,
                nowPlaying = allowedNowPlaying,
                routineSignal = allowedRoutine,
            )
        }

        fun hasUsageStatsPermission(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }

        private fun queryRecentForegroundApp(context: Context, nowMs: Long): ForegroundUsageSample? {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
            val events = runCatching { usm.queryEvents(nowMs - USAGE_QUERY_WINDOW_MS, nowMs) }.getOrNull()
                ?: return null
            val event = UsageEvents.Event()
            var latestPkg: String? = null
            var latestTs = 0L
            val ownPkg = context.packageName
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForegroundEvent = event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    @Suppress("DEPRECATION")
                    (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                if (isForegroundEvent && event.timeStamp >= latestTs) {
                    val pkg = event.packageName.orEmpty()
                    if (pkg.isNotBlank() && pkg != ownPkg && !isSystemLauncherPackage(pkg)) {
                        latestPkg = pkg
                        latestTs = event.timeStamp
                    }
                }
            }
            val pkg = latestPkg ?: return null
            var appCategory = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED
            val label = runCatching {
                val pm = context.packageManager
                val appInfo = pm.getApplicationInfo(pkg, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCategory = appInfo.category
                }
                pm.getApplicationLabel(appInfo)?.toString().orEmpty()
            }.getOrDefault("")
            return ForegroundUsageSample(
                packageName = pkg,
                appLabel = label,
                applicationCategory = appCategory,
            )
        }

        private fun isSystemLauncherPackage(pkg: String): Boolean {
            val lower = pkg.lowercase()
            return lower.contains("launcher") ||
                lower == "com.android.systemui" ||
                lower == "com.android.settings"
        }
    }
}
