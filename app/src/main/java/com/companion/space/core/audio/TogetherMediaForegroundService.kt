package com.companion.space.core.audio

import android.Manifest
import android.app.ActivityManager
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.companion.space.R
import com.companion.space.core.model.TogetherMediaServiceController
import com.companion.space.core.model.TogetherMediaSessionKind
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure JVM-testable Android 14–16 (`targetSdk = 36`) foreground-service eligibility policy
 * for [TogetherMediaForegroundService].
 *
 * Enforces hard Android 15/16 safety red lines:
 * - Never starts when `together.background_voice_fgs_enabled` is disabled.
 * - Never starts from `BOOT_COMPLETED` or cold background (`isAppInForeground == false`).
 * - Never requests `FOREGROUND_SERVICE_TYPE_MICROPHONE` without runtime `RECORD_AUDIO` permission.
 */
object TogetherMediaServicePolicy {

    enum class StartBlockReason {
        FEATURE_DISABLED,
        NOT_IN_FOREGROUND,
        MISSING_RECORD_AUDIO_PERMISSION,
    }

    data class StartDecision(
        val allowed: Boolean,
        val foregroundServiceTypes: Int,
        val blockReason: StartBlockReason? = null,
    )

    fun isProcessImportanceForeground(importance: Int): Boolean =
        importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    fun evaluateStartPolicy(
        kind: TogetherMediaSessionKind,
        featureEnabled: Boolean,
        isAppInForeground: Boolean,
        hasRecordAudioPermission: Boolean,
        listenOnlyCall: Boolean = false,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): StartDecision {
        if (!featureEnabled) {
            return StartDecision(
                allowed = false,
                foregroundServiceTypes = 0,
                blockReason = StartBlockReason.FEATURE_DISABLED,
            )
        }
        if (!isAppInForeground) {
            return StartDecision(
                allowed = false,
                foregroundServiceTypes = 0,
                blockReason = StartBlockReason.NOT_IN_FOREGROUND,
            )
        }

        return when (kind) {
            TogetherMediaSessionKind.VOICE_CALL -> {
                if (!listenOnlyCall && !hasRecordAudioPermission) {
                    return StartDecision(
                        allowed = false,
                        foregroundServiceTypes = 0,
                        blockReason = StartBlockReason.MISSING_RECORD_AUDIO_PERMISSION,
                    )
                }
                val types = when {
                    sdkInt < Build.VERSION_CODES.Q -> 0
                    sdkInt == Build.VERSION_CODES.Q -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    listenOnlyCall -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                }
                StartDecision(allowed = true, foregroundServiceTypes = types)
            }

            TogetherMediaSessionKind.WATCH_AUDIO -> {
                val types = if (sdkInt >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    0
                }
                StartDecision(allowed = true, foregroundServiceTypes = types)
            }
        }
    }
}

/**
 * Lightweight in-process action & audio-focus bridge between [TogetherMediaForegroundService]
 * and the active call / watch-together session without retaining Activity or ViewModel references.
 */
object TogetherMediaSessionBridge {

    data class VoiceCallCallbacks(
        val onToggleMute: () -> Unit,
        val onHangUp: () -> Unit,
        val onAudioFocusChanged: (paused: Boolean) -> Unit,
    )

    data class WatchAudioCallbacks(
        val onTogglePause: () -> Unit,
        val onStopListening: () -> Unit,
        val onAudioFocusChanged: (paused: Boolean) -> Unit,
        val onPauseForNoisy: () -> Unit = { onAudioFocusChanged(true) },
    )

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val voiceCallbacks = AtomicReference<VoiceCallCallbacks?>(null)
    private val watchCallbacks = AtomicReference<WatchAudioCallbacks?>(null)

    fun registerVoiceCall(callbacks: VoiceCallCallbacks) {
        voiceCallbacks.set(callbacks)
    }

    fun unregisterVoiceCall(callbacks: VoiceCallCallbacks? = null) {
        if (callbacks == null) {
            voiceCallbacks.set(null)
        } else {
            voiceCallbacks.compareAndSet(callbacks, null)
        }
    }

    fun registerWatchAudio(callbacks: WatchAudioCallbacks) {
        watchCallbacks.set(callbacks)
    }

    fun unregisterWatchAudio(callbacks: WatchAudioCallbacks? = null) {
        if (callbacks == null) {
            watchCallbacks.set(null)
        } else {
            watchCallbacks.compareAndSet(callbacks, null)
        }
    }

    internal fun dispatchToggleMute() {
        val cb = voiceCallbacks.get() ?: return
        runOnMain { cb.onToggleMute() }
    }

    internal fun dispatchHangUp() {
        val cb = voiceCallbacks.get() ?: return
        runOnMain { cb.onHangUp() }
    }

    internal fun dispatchVoiceAudioFocus(paused: Boolean) {
        voiceCallbacks.get()?.onAudioFocusChanged?.invoke(paused)
    }

    internal fun dispatchToggleWatchPause() {
        val cb = watchCallbacks.get() ?: return
        runOnMain { cb.onTogglePause() }
    }

    internal fun dispatchStopWatch() {
        val cb = watchCallbacks.get() ?: return
        runOnMain { cb.onStopListening() }
    }

    internal fun dispatchWatchAudioFocus(paused: Boolean) {
        val cb = watchCallbacks.get() ?: return
        runOnMain { cb.onAudioFocusChanged(paused) }
    }

    internal fun dispatchWatchBecomingNoisy() {
        val cb = watchCallbacks.get() ?: return
        runOnMain { cb.onPauseForNoisy() }
    }

    fun resetForTest() {
        voiceCallbacks.set(null)
        watchCallbacks.set(null)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            runCatching { mainHandler.post(block) }.onFailure { block() }
        }
    }
}

/**
 * Lightweight Android 14–16 foreground service keeping voice calls (`microphone|mediaPlayback`)
 * and background watch-together listening (`mediaPlayback`) alive across screen-off / app switching.
 *
 * Strictly foreground-initiated only (`START_NOT_STICKY`), validates `RECORD_AUDIO` before requesting
 * microphone FGS type, acquires & releases [AudioFocusRequest], and tears down cleanly on hang-up
 * (`STOP_FOREGROUND_REMOVE` + audio focus release + `stopSelf()`) for zero background battery drain.
 */
class TogetherMediaForegroundService : Service() {

    private var audioManager: AudioManager? = null
    private var activeFocusRequest: AudioFocusRequest? = null
    private var activeKind: TogetherMediaSessionKind? = null
    private var currentRoleName: String = "伙伴"
    private var currentMuted: Boolean = false
    private var currentListenOnly: Boolean = false
    private var currentCallStatus: String? = null
    private var currentMediaTitle: String = ""
    private var currentWatchPlaying: Boolean = true
    private var activeForegroundTypes: Int = 0
    private var isInForeground: Boolean = false
    private var foregroundStartCount: Int = 0
    private var noisyReceiverRegistered: Boolean = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            if (activeKind == TogetherMediaSessionKind.WATCH_AUDIO) {
                currentWatchPlaying = false
                postNotificationUpdate(buildWatchNotification())
                TogetherMediaSessionBridge.dispatchWatchBecomingNoisy()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ensureMediaNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CALL -> handleStartCall(intent)
            ACTION_UPDATE_CALL -> handleUpdateCall(intent)
            ACTION_TOGGLE_MUTE -> handleToggleMute()
            ACTION_HANG_UP -> {
                TogetherMediaSessionBridge.dispatchHangUp()
                stopAndCleanup()
            }

            ACTION_START_WATCH -> handleStartWatch(intent)
            ACTION_UPDATE_WATCH -> handleUpdateWatch(intent)
            ACTION_TOGGLE_PAUSE -> handleToggleWatchPause()
            ACTION_STOP -> {
                val targetKind = TogetherMediaSessionKind.fromWire(intent.getStringExtra(EXTRA_TARGET_KIND))
                if (targetKind == null || targetKind == activeKind) {
                    if (intent.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false) &&
                        activeKind == TogetherMediaSessionKind.WATCH_AUDIO
                    ) {
                        TogetherMediaSessionBridge.dispatchStopWatch()
                    }
                    stopAndCleanup()
                }
            }

            else -> {
                // Never allow unexpected null/cold restart intents to linger in the background.
                satisfyForegroundContractAndStop(intent)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterBecomingNoisyReceiver()
        abandonAudioFocus()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        isInForeground = false
        activeKind = null
        activeForegroundTypes = 0
        markSessionStopped()
        super.onDestroy()
    }

    private fun handleStartCall(intent: Intent) {
        val reqGen = intent.getLongExtra(EXTRA_SESSION_GENERATION, 0L)
        if (isStartRequestRevoked(reqGen)) {
            satisfyForegroundContractAndStop(intent)
            return
        }
        val foregroundInitiated = intent.getBooleanExtra(EXTRA_FOREGROUND_INITIATED, false)
        val listenOnly = intent.getBooleanExtra(EXTRA_LISTEN_ONLY, false)
        val hasMic = hasRecordAudioPermission(this)
        val decision = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.VOICE_CALL,
            featureEnabled = true,
            isAppInForeground = foregroundInitiated,
            hasRecordAudioPermission = hasMic,
            listenOnlyCall = listenOnly,
        )
        if (!decision.allowed) {
            satisfyForegroundContractAndStop(intent)
            return
        }

        currentRoleName = intent.getStringExtra(EXTRA_ROLE_NAME)?.trim().orEmpty().ifBlank { "伙伴" }
        currentMuted = intent.getBooleanExtra(EXTRA_IS_MUTED, false)
        currentListenOnly = listenOnly
        currentCallStatus = intent.getStringExtra(EXTRA_STATUS_SUBTITLE)?.trim()?.takeIf { it.isNotEmpty() }

        val notification = buildCallNotification()
        if (!enterForegroundSafely(notification, decision.foregroundServiceTypes)) {
            satisfyForegroundContractAndStop(intent)
            return
        }

        unregisterBecomingNoisyReceiver()
        val switchingKind = activeKind != TogetherMediaSessionKind.VOICE_CALL
        activeKind = TogetherMediaSessionKind.VOICE_CALL
        activeForegroundTypes = decision.foregroundServiceTypes
        markSessionRunning(TogetherMediaSessionKind.VOICE_CALL, reqGen)
        if (switchingKind || activeFocusRequest == null) {
            acquireAudioFocus(TogetherMediaSessionKind.VOICE_CALL)
        }
    }

    private fun handleUpdateCall(intent: Intent) {
        if (activeKind != TogetherMediaSessionKind.VOICE_CALL) return
        intent.getStringExtra(EXTRA_ROLE_NAME)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            currentRoleName = it
        }
        if (intent.hasExtra(EXTRA_IS_MUTED)) {
            currentMuted = intent.getBooleanExtra(EXTRA_IS_MUTED, currentMuted)
        }
        if (intent.hasExtra(EXTRA_STATUS_SUBTITLE)) {
            currentCallStatus = intent.getStringExtra(EXTRA_STATUS_SUBTITLE)?.trim()?.takeIf { it.isNotEmpty() }
        }
        postNotificationUpdate(buildCallNotification())
    }

    private fun handleToggleMute() {
        if (activeKind != TogetherMediaSessionKind.VOICE_CALL) return
        currentMuted = !currentMuted
        postNotificationUpdate(buildCallNotification())
        TogetherMediaSessionBridge.dispatchToggleMute()
    }

    private fun handleStartWatch(intent: Intent) {
        val reqGen = intent.getLongExtra(EXTRA_SESSION_GENERATION, 0L)
        if (isStartRequestRevoked(reqGen)) {
            satisfyForegroundContractAndStop(intent)
            return
        }
        val foregroundInitiated = intent.getBooleanExtra(EXTRA_FOREGROUND_INITIATED, false)
        val decision = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.WATCH_AUDIO,
            featureEnabled = true,
            isAppInForeground = foregroundInitiated,
            hasRecordAudioPermission = false,
        )
        if (!decision.allowed) {
            satisfyForegroundContractAndStop(intent)
            return
        }

        currentRoleName = intent.getStringExtra(EXTRA_ROLE_NAME)?.trim().orEmpty().ifBlank { "伙伴" }
        currentMediaTitle = intent.getStringExtra(EXTRA_MEDIA_TITLE)?.trim().orEmpty()
        currentWatchPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, true)

        val notification = buildWatchNotification()
        if (!enterForegroundSafely(notification, decision.foregroundServiceTypes)) {
            satisfyForegroundContractAndStop(intent)
            return
        }

        registerBecomingNoisyReceiver()
        val switchingKind = activeKind != TogetherMediaSessionKind.WATCH_AUDIO
        activeKind = TogetherMediaSessionKind.WATCH_AUDIO
        activeForegroundTypes = decision.foregroundServiceTypes
        markSessionRunning(TogetherMediaSessionKind.WATCH_AUDIO, reqGen)
        if (switchingKind || activeFocusRequest == null) {
            acquireAudioFocus(TogetherMediaSessionKind.WATCH_AUDIO)
        }
    }

    private fun handleUpdateWatch(intent: Intent) {
        if (activeKind != TogetherMediaSessionKind.WATCH_AUDIO) return
        intent.getStringExtra(EXTRA_ROLE_NAME)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            currentRoleName = it
        }
        if (intent.hasExtra(EXTRA_MEDIA_TITLE)) {
            currentMediaTitle = intent.getStringExtra(EXTRA_MEDIA_TITLE)?.trim().orEmpty()
        }
        if (intent.hasExtra(EXTRA_IS_PLAYING)) {
            currentWatchPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, currentWatchPlaying)
        }
        postNotificationUpdate(buildWatchNotification())
    }

    private fun handleToggleWatchPause() {
        if (activeKind != TogetherMediaSessionKind.WATCH_AUDIO) return
        currentWatchPlaying = !currentWatchPlaying
        postNotificationUpdate(buildWatchNotification())
        TogetherMediaSessionBridge.dispatchToggleWatchPause()
    }

    private fun enterForegroundSafely(notification: Notification, foregroundServiceTypes: Int): Boolean {
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                foregroundServiceTypes,
            )
            isInForeground = true
            foregroundStartCount++
            true
        } catch (err: Throwable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && err is ForegroundServiceStartNotAllowedException) {
                false
            } else if (err is SecurityException || err is IllegalStateException) {
                false
            } else {
                false
            }
        }
    }

    /**
     * Satisfies the Android 12–16 `startForegroundService()` contract before calling `stopSelf()`
     * when a start request is rejected or revoked inside `onStartCommand()`, eliminating
     * `RemoteServiceException$ForegroundServiceDidNotStartInTimeException`.
     */
    private fun satisfyForegroundContractAndStop(intent: Intent?) {
        val needsContract = intent?.getBooleanExtra(EXTRA_STARTED_AS_FOREGROUND_SERVICE, false) == true ||
            intent?.action == ACTION_START_CALL ||
            intent?.action == ACTION_START_WATCH
        if (needsContract && !isInForeground) {
            val minimalTypes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            enterForegroundSafely(buildMinimalStoppingNotification(), minimalTypes)
        }
        stopAndCleanup()
    }

    private fun buildMinimalStoppingNotification(): Notification =
        NotificationCompat.Builder(this, LiveUpdateNotificationManager.CHANNEL_TOGETHER_MEDIA)
            .setSmallIcon(R.drawable.ic_notification_companion)
            .setContentTitle("正在结束后台音频")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    private fun registerBecomingNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        runCatching {
            ContextCompat.registerReceiver(
                this,
                becomingNoisyReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterBecomingNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { unregisterReceiver(becomingNoisyReceiver) }
    }

    private fun postNotificationUpdate(notification: Notification) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private fun stopAndCleanup() {
        unregisterBecomingNoisyReceiver()
        abandonAudioFocus()
        activeKind = null
        activeForegroundTypes = 0
        markSessionStopped()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        isInForeground = false
        stopSelf()
    }

    private fun acquireAudioFocus(kind: TogetherMediaSessionKind) {
        val am = audioManager ?: return
        abandonAudioFocus()
        val attrs = when (kind) {
            TogetherMediaSessionKind.VOICE_CALL -> AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            TogetherMediaSessionKind.WATCH_AUDIO -> AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
        }
        val focusGain = when (kind) {
            TogetherMediaSessionKind.VOICE_CALL -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
            TogetherMediaSessionKind.WATCH_AUDIO -> AudioManager.AUDIOFOCUS_GAIN
        }
        val request = AudioFocusRequest.Builder(focusGain)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { focusChange ->
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    -> {
                        when (kind) {
                            TogetherMediaSessionKind.VOICE_CALL ->
                                TogetherMediaSessionBridge.dispatchVoiceAudioFocus(paused = true)
                            TogetherMediaSessionKind.WATCH_AUDIO ->
                                TogetherMediaSessionBridge.dispatchWatchAudioFocus(paused = true)
                        }
                    }

                    AudioManager.AUDIOFOCUS_GAIN -> {
                        when (kind) {
                            TogetherMediaSessionKind.VOICE_CALL ->
                                TogetherMediaSessionBridge.dispatchVoiceAudioFocus(paused = false)
                            TogetherMediaSessionKind.WATCH_AUDIO ->
                                TogetherMediaSessionBridge.dispatchWatchAudioFocus(paused = false)
                        }
                    }
                }
            }
            .build()

        val result = runCatching { am.requestAudioFocus(request) }.getOrNull()
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            activeFocusRequest = request
            when (kind) {
                TogetherMediaSessionKind.VOICE_CALL ->
                    TogetherMediaSessionBridge.dispatchVoiceAudioFocus(paused = false)
                TogetherMediaSessionKind.WATCH_AUDIO ->
                    TogetherMediaSessionBridge.dispatchWatchAudioFocus(paused = false)
            }
        } else {
            // System rejected audio focus (e.g., active cellular call): pause session immediately.
            if (kind == TogetherMediaSessionKind.WATCH_AUDIO) {
                currentWatchPlaying = false
                postNotificationUpdate(buildWatchNotification())
            }
            when (kind) {
                TogetherMediaSessionKind.VOICE_CALL ->
                    TogetherMediaSessionBridge.dispatchVoiceAudioFocus(paused = true)
                TogetherMediaSessionKind.WATCH_AUDIO ->
                    TogetherMediaSessionBridge.dispatchWatchAudioFocus(paused = true)
            }
        }
    }

    private fun abandonAudioFocus() {
        val request = activeFocusRequest ?: return
        activeFocusRequest = null
        runCatching { audioManager?.abandonAudioFocusRequest(request) }
    }

    internal fun buildCallNotification(): Notification {
        val contentIntent = buildReturnToAppPendingIntent(REQUEST_CODE_OPEN_CALL)
        val muteIntent = buildServiceActionPendingIntent(ACTION_TOGGLE_MUTE, REQUEST_CODE_TOGGLE_MUTE)
        val hangUpIntent = buildServiceActionPendingIntent(ACTION_HANG_UP, REQUEST_CODE_HANG_UP)

        val title = "正在与${currentRoleName}语音通话"
        val subtitle = currentCallStatus ?: when {
            currentListenOnly -> "仅收听模式 · 锁屏仍可听到伙伴声音"
            currentMuted -> "麦克风已静音 · 锁屏保持连线"
            else -> "息屏语音保活中 · 轻点返回通话界面"
        }
        val muteActionTitle = if (currentMuted) "取消静音" else "静音"

        val builder = NotificationCompat.Builder(this, LiveUpdateNotificationManager.CHANNEL_TOGETHER_MEDIA)
            .setSmallIcon(R.drawable.ic_notification_companion)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentIntent)

        if (!currentListenOnly) {
            builder.addAction(0, muteActionTitle, muteIntent)
        }
        builder.addAction(0, "挂断", hangUpIntent)
        return builder.build()
    }

    internal fun buildWatchNotification(): Notification {
        val contentIntent = buildReturnToAppPendingIntent(REQUEST_CODE_OPEN_WATCH)
        val pauseIntent = buildServiceActionPendingIntent(ACTION_TOGGLE_PAUSE, REQUEST_CODE_TOGGLE_PAUSE)
        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP_WATCH,
            Intent(this, TogetherMediaForegroundService::class.java).apply {
                action = ACTION_STOP
                putExtra(EXTRA_TARGET_KIND, TogetherMediaSessionKind.WATCH_AUDIO.wireValue)
                putExtra(EXTRA_FROM_NOTIFICATION, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = currentMediaTitle.ifBlank { "和${currentRoleName}一起听剧" }
        val subtitle = if (currentWatchPlaying) {
            "后台伴听播放中 · 轻点返回观影界面"
        } else {
            "已暂停播放 · 轻点继续或返回"
        }
        val toggleActionTitle = if (currentWatchPlaying) "暂停" else "继续播放"

        return NotificationCompat.Builder(this, LiveUpdateNotificationManager.CHANNEL_TOGETHER_MEDIA)
            .setSmallIcon(R.drawable.ic_notif_music_note)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentIntent)
            .addAction(0, toggleActionTitle, pauseIntent)
            .addAction(0, "结束伴听", stopIntent)
            .build()
    }

    private fun buildReturnToAppPendingIntent(requestCode: Int): PendingIntent {
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(packageName, "com.companion.space.MainActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildServiceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, TogetherMediaForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    internal val currentActiveKindForTest: TogetherMediaSessionKind?
        get() = activeKind

    internal val currentActiveTypesForTest: Int
        get() = activeForegroundTypes

    internal val hasActiveAudioFocusForTest: Boolean
        get() = activeFocusRequest != null

    internal val foregroundStartCountForTest: Int
        get() = foregroundStartCount

    companion object {
        const val NOTIFICATION_ID = 4301

        const val ACTION_START_CALL = "com.companion.space.action.TOGETHER_FGS_START_CALL"
        const val ACTION_UPDATE_CALL = "com.companion.space.action.TOGETHER_FGS_UPDATE_CALL"
        const val ACTION_TOGGLE_MUTE = "com.companion.space.action.TOGETHER_FGS_TOGGLE_MUTE"
        const val ACTION_HANG_UP = "com.companion.space.action.TOGETHER_FGS_HANG_UP"

        const val ACTION_START_WATCH = "com.companion.space.action.TOGETHER_FGS_START_WATCH"
        const val ACTION_UPDATE_WATCH = "com.companion.space.action.TOGETHER_FGS_UPDATE_WATCH"
        const val ACTION_TOGGLE_PAUSE = "com.companion.space.action.TOGETHER_FGS_TOGGLE_PAUSE"
        const val ACTION_STOP = "com.companion.space.action.TOGETHER_FGS_STOP"

        const val EXTRA_ROLE_NAME = "extra_role_name"
        const val EXTRA_IS_MUTED = "extra_is_muted"
        const val EXTRA_LISTEN_ONLY = "extra_listen_only"
        const val EXTRA_STATUS_SUBTITLE = "extra_status_subtitle"
        const val EXTRA_MEDIA_TITLE = "extra_media_title"
        const val EXTRA_IS_PLAYING = "extra_is_playing"
        const val EXTRA_TARGET_KIND = "extra_target_kind"
        const val EXTRA_FROM_NOTIFICATION = "extra_from_notification"
        const val EXTRA_FOREGROUND_INITIATED = "extra_foreground_initiated"
        const val EXTRA_STARTED_AS_FOREGROUND_SERVICE = "extra_started_as_foreground_service"
        const val EXTRA_SESSION_GENERATION = "extra_session_generation"

        private const val REQUEST_CODE_OPEN_CALL = 4310
        private const val REQUEST_CODE_TOGGLE_MUTE = 4311
        private const val REQUEST_CODE_HANG_UP = 4312
        private const val REQUEST_CODE_OPEN_WATCH = 4320
        private const val REQUEST_CODE_TOGGLE_PAUSE = 4321
        private const val REQUEST_CODE_STOP_WATCH = 4322

        private val sessionStateLock = Any()
        private var sessionGeneration: Long = 0L
        private var pendingStartKind: TogetherMediaSessionKind? = null
        private var pendingStartGeneration: Long = 0L

        @Volatile
        internal var runningSessionKind: TogetherMediaSessionKind? = null

        fun isRunningFor(kind: TogetherMediaSessionKind): Boolean = runningSessionKind == kind

        fun isAnySessionActiveOrPending(): Boolean = synchronized(sessionStateLock) {
            runningSessionKind != null || pendingStartKind != null
        }

        internal fun isActiveOrPendingFor(kind: TogetherMediaSessionKind): Boolean = synchronized(sessionStateLock) {
            runningSessionKind == kind || pendingStartKind == kind
        }

        internal fun beginPendingStart(kind: TogetherMediaSessionKind): Long = synchronized(sessionStateLock) {
            val gen = ++sessionGeneration
            pendingStartKind = kind
            pendingStartGeneration = gen
            gen
        }

        internal fun cancelPendingStart(generation: Long) = synchronized(sessionStateLock) {
            if (pendingStartGeneration == generation) {
                pendingStartKind = null
            }
        }

        internal fun isStartRequestRevoked(generation: Long): Boolean = synchronized(sessionStateLock) {
            generation > 0L && generation != sessionGeneration
        }

        internal fun markSessionRunning(kind: TogetherMediaSessionKind, generation: Long) = synchronized(sessionStateLock) {
            if (generation == 0L || generation == pendingStartGeneration) {
                pendingStartKind = null
            }
            runningSessionKind = kind
        }

        internal fun markSessionStopped() = synchronized(sessionStateLock) {
            runningSessionKind = null
        }

        internal data class StopActionPlan(
            val hasRunningMatch: Boolean,
            val revokedPendingStart: Boolean,
        )

        internal fun planStopSession(kind: TogetherMediaSessionKind?): StopActionPlan = synchronized(sessionStateLock) {
            val pendingMatches = (kind == null && pendingStartKind != null) || (kind != null && pendingStartKind == kind)
            val runningMatches = (kind == null && runningSessionKind != null) || (kind != null && runningSessionKind == kind)
            if (pendingMatches || runningMatches) {
                sessionGeneration++
                if (pendingMatches) {
                    pendingStartKind = null
                }
            }
            StopActionPlan(
                hasRunningMatch = runningMatches,
                revokedPendingStart = pendingMatches,
            )
        }

        internal fun resetSessionStateForTest() = synchronized(sessionStateLock) {
            sessionGeneration = 0L
            pendingStartKind = null
            pendingStartGeneration = 0L
            runningSessionKind = null
        }

        fun hasRecordAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        fun ensureMediaNotificationChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                LiveUpdateNotificationManager.CHANNEL_TOGETHER_MEDIA,
                "息屏通话与后台伴听",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持语音通话与一起听剧在锁屏或切换应用期间持续运行，挂断即自动关闭"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            runCatching { manager.createNotificationChannel(channel) }
        }

        fun buildStartCallIntent(
            context: Context,
            roleName: String,
            isMuted: Boolean,
            listenOnly: Boolean,
            foregroundInitiated: Boolean = true,
        ): Intent = Intent(context, TogetherMediaForegroundService::class.java).apply {
            action = ACTION_START_CALL
            putExtra(EXTRA_ROLE_NAME, roleName)
            putExtra(EXTRA_IS_MUTED, isMuted)
            putExtra(EXTRA_LISTEN_ONLY, listenOnly)
            putExtra(EXTRA_FOREGROUND_INITIATED, foregroundInitiated)
        }

        fun buildStartWatchIntent(
            context: Context,
            roleName: String,
            mediaTitle: String,
            isPlaying: Boolean,
            foregroundInitiated: Boolean = true,
        ): Intent = Intent(context, TogetherMediaForegroundService::class.java).apply {
            action = ACTION_START_WATCH
            putExtra(EXTRA_ROLE_NAME, roleName)
            putExtra(EXTRA_MEDIA_TITLE, mediaTitle)
            putExtra(EXTRA_IS_PLAYING, isPlaying)
            putExtra(EXTRA_FOREGROUND_INITIATED, foregroundInitiated)
        }

        fun buildStopIntent(
            context: Context,
            targetKind: TogetherMediaSessionKind? = null,
        ): Intent = Intent(context, TogetherMediaForegroundService::class.java).apply {
            action = ACTION_STOP
            if (targetKind != null) {
                putExtra(EXTRA_TARGET_KIND, targetKind.wireValue)
            }
        }
    }
}

/**
 * Singleton Hilt-bound controller bridging ViewModels and [TogetherMediaForegroundService]
 * while guarding Android 14–16 foreground-start and runtime permission prerequisites.
 */
@Singleton
class AndroidTogetherMediaServiceController @Inject constructor(
    @ApplicationContext private val context: Context,
) : TogetherMediaServiceController {

    private fun isProcessForeground(callerReportsForeground: Boolean): Boolean {
        if (!callerReportsForeground) return false
        val info = ActivityManager.RunningAppProcessInfo()
        val populated = runCatching {
            ActivityManager.getMyMemoryState(info)
            true
        }.getOrDefault(false)
        if (!populated || info.importance == 0) return callerReportsForeground
        // Strictly require IMPORTANCE_FOREGROUND (100): never allow IMPORTANCE_FOREGROUND_SERVICE (125)
        // from LocationShareService to bypass Android 14–16 cross-type FGS start restrictions.
        return TogetherMediaServicePolicy.isProcessImportanceForeground(info.importance)
    }

    override fun startVoiceCall(
        roleName: String,
        isMuted: Boolean,
        listenOnly: Boolean,
        isAppInForeground: Boolean,
    ): Boolean {
        val foregroundAllowed = isProcessForeground(isAppInForeground)
        val hasMic = TogetherMediaForegroundService.hasRecordAudioPermission(context)
        val decision = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.VOICE_CALL,
            featureEnabled = true,
            isAppInForeground = foregroundAllowed,
            hasRecordAudioPermission = hasMic,
            listenOnlyCall = listenOnly,
        )
        if (!decision.allowed) return false

        val generation = TogetherMediaForegroundService.beginPendingStart(TogetherMediaSessionKind.VOICE_CALL)
        val intent = TogetherMediaForegroundService.buildStartCallIntent(
            context = context,
            roleName = roleName,
            isMuted = isMuted,
            listenOnly = listenOnly,
            foregroundInitiated = true,
        ).apply {
            putExtra(TogetherMediaForegroundService.EXTRA_SESSION_GENERATION, generation)
        }
        val started = startForegroundSafely(intent)
        if (!started) {
            TogetherMediaForegroundService.cancelPendingStart(generation)
        }
        return started
    }

    override fun updateVoiceCall(
        roleName: String,
        isMuted: Boolean,
        statusSubtitle: String?,
    ) {
        if (!TogetherMediaForegroundService.isActiveOrPendingFor(TogetherMediaSessionKind.VOICE_CALL)) return
        val intent = Intent(context, TogetherMediaForegroundService::class.java).apply {
            action = TogetherMediaForegroundService.ACTION_UPDATE_CALL
            putExtra(TogetherMediaForegroundService.EXTRA_ROLE_NAME, roleName)
            putExtra(TogetherMediaForegroundService.EXTRA_IS_MUTED, isMuted)
            putExtra(TogetherMediaForegroundService.EXTRA_STATUS_SUBTITLE, statusSubtitle.orEmpty())
        }
        runCatching { context.startService(intent) }
    }

    override fun startWatchAudio(
        roleName: String,
        mediaTitle: String,
        isPlaying: Boolean,
        isAppInForeground: Boolean,
    ): Boolean {
        val foregroundAllowed = isProcessForeground(isAppInForeground)
        val decision = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.WATCH_AUDIO,
            featureEnabled = true,
            isAppInForeground = foregroundAllowed,
            hasRecordAudioPermission = false,
        )
        if (!decision.allowed) return false

        val generation = TogetherMediaForegroundService.beginPendingStart(TogetherMediaSessionKind.WATCH_AUDIO)
        val intent = TogetherMediaForegroundService.buildStartWatchIntent(
            context = context,
            roleName = roleName,
            mediaTitle = mediaTitle,
            isPlaying = isPlaying,
            foregroundInitiated = true,
        ).apply {
            putExtra(TogetherMediaForegroundService.EXTRA_SESSION_GENERATION, generation)
        }
        val started = startForegroundSafely(intent)
        if (!started) {
            TogetherMediaForegroundService.cancelPendingStart(generation)
        }
        return started
    }

    override fun updateWatchAudio(
        roleName: String,
        mediaTitle: String,
        isPlaying: Boolean,
    ) {
        if (!TogetherMediaForegroundService.isActiveOrPendingFor(TogetherMediaSessionKind.WATCH_AUDIO)) return
        val intent = Intent(context, TogetherMediaForegroundService::class.java).apply {
            action = TogetherMediaForegroundService.ACTION_UPDATE_WATCH
            putExtra(TogetherMediaForegroundService.EXTRA_ROLE_NAME, roleName)
            putExtra(TogetherMediaForegroundService.EXTRA_MEDIA_TITLE, mediaTitle)
            putExtra(TogetherMediaForegroundService.EXTRA_IS_PLAYING, isPlaying)
        }
        runCatching { context.startService(intent) }
    }

    override fun stopSession(kind: TogetherMediaSessionKind?) {
        val plan = TogetherMediaForegroundService.planStopSession(kind)
        if (!plan.hasRunningMatch && !plan.revokedPendingStart) {
            return
        }
        if (!plan.hasRunningMatch && plan.revokedPendingStart) {
            // Generation already revoked so any in-flight startForegroundService() will self-terminate cleanly
            // after satisfying Android's startForeground() contract; only stopService if no other kind is running.
            if (TogetherMediaForegroundService.runningSessionKind == null) {
                runCatching { context.stopService(Intent(context, TogetherMediaForegroundService::class.java)) }
            }
            return
        }
        val stopIntent = TogetherMediaForegroundService.buildStopIntent(context, targetKind = kind)
        val stopped = runCatching {
            context.startService(stopIntent)
            true
        }.getOrDefault(false)
        if (!stopped) {
            runCatching { context.stopService(Intent(context, TogetherMediaForegroundService::class.java)) }
        }
    }

    override fun isActive(kind: TogetherMediaSessionKind): Boolean =
        TogetherMediaForegroundService.isActiveOrPendingFor(kind)

    private fun startForegroundSafely(intent: Intent): Boolean {
        intent.putExtra(TogetherMediaForegroundService.EXTRA_STARTED_AS_FOREGROUND_SERVICE, true)
        return try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (err: Throwable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && err is ForegroundServiceStartNotAllowedException) {
                false
            } else {
                false
            }
        }
    }
}
