package com.companion.space.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.model.WatchSyncEvent
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.network.TogetherTextSanitizer
import com.companion.space.core.network.WatchMediaStatePayload
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultReadResult
import com.companion.space.data.repository.AuthRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watch Together audio ducking & sync controller implementing [WatchDuckingSessionController].
 * - Connects using `X-Together-Native-Client: android-watch-v1` + automatic `resume_token` reconnect + 30s ping.
 * - Supports `resolve_media` -> `media_resolving` / `media_ready` (incl. DASH `audio_url`, `quality_label`, `resume_time`).
 * - Strictly honors persisted `watchTogetherAutoDuckAudio` preference (DEFAULT OFF):
 *   - When OFF, video volume stays at full `1.0f` during companion commentary.
 *   - When ON, smoothly ducks ExoPlayer volume to 30% (`0.3f`) during TTS speech and restores to `1.0f`.
 */
@Singleton
class AudioDuckingController private constructor(
    private val context: Context,
    private val togetherSocketClient: TogetherSocketClient,
    private val tokenVault: ResilientTokenVault,
    private val localTtsPlayer: LocalTtsFallbackPlayer,
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository?,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean,
) : WatchDuckingSessionController {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        togetherSocketClient: TogetherSocketClient,
        tokenVault: ResilientTokenVault,
        localTtsPlayer: LocalTtsFallbackPlayer,
        privacySettingsStore: PrivacySettingsStore,
        authRepository: AuthRepository,
    ) : this(context, togetherSocketClient, tokenVault, localTtsPlayer, privacySettingsStore, authRepository, true)

    constructor(
        context: Context,
        togetherSocketClient: TogetherSocketClient,
        tokenVault: ResilientTokenVault,
        localTtsPlayer: LocalTtsFallbackPlayer,
        privacySettingsStore: PrivacySettingsStore,
    ) : this(context, togetherSocketClient, tokenVault, localTtsPlayer, privacySettingsStore, null, false)

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _events = MutableSharedFlow<WatchSyncEvent>(extraBufferCapacity = 32)
    override val events: Flow<WatchSyncEvent> = _events.asSharedFlow()

    private val _isCompanionSpeaking = MutableStateFlow(false)
    override val isCompanionSpeaking: StateFlow<Boolean> = _isCompanionSpeaking.asStateFlow()

    private val _currentDuckVolume = MutableStateFlow(FULL_VOLUME)
    override val currentDuckVolume: StateFlow<Float> = _currentDuckVolume.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _reconnectingInSeconds = MutableStateFlow<Int?>(null)
    override val reconnectingInSeconds: StateFlow<Int?> = _reconnectingInSeconds.asStateFlow()

    private var socketJob: Job? = null
    private var connWatchJob: Job? = null
    private var disconnectWatchJob: Job? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var rampJob: Job? = null
    private var autoUnduckJob: Job? = null
    private var activeFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var activeWatchSession: Boolean = false

    @Volatile
    private var reconnectAttempt: Int = 0

    @Volatile
    private var commentaryPlayer: MediaPlayer? = null

    @Volatile
    private var autoDuckEnabled: Boolean = false

    @Volatile
    private var commentaryTempFile: File? = null

    init {
        scope.launch {
            privacySettingsStore.settings
                .map { it.watchTogetherAutoDuckAudio }
                .distinctUntilChanged()
                .collect { enabled ->
                    autoDuckEnabled = enabled
                    if (!enabled) {
                        autoUnduckJob?.cancel()
                        abandonDuckAudioFocus()
                        animateVolumeTo(target = FULL_VOLUME, steps = 4, stepDelayMs = 20L)
                    }
                }
        }
    }

    override suspend fun connect(roomUrl: String) {
        disconnect()
        activeWatchSession = true
        reconnectAttempt = 0
        val token = resolveFreshSessionToken()

        val result = togetherSocketClient.connect(
            roomUrl = roomUrl,
            sessionToken = token,
            nativeClientHeader = TogetherSocketClient.CLIENT_HEADER_WATCH,
        )
        if (result.isFailure) {
            activeWatchSession = false
            return
        }

        connWatchJob = scope.launch {
            togetherSocketClient.isConnected.collect { connected ->
                _isConnected.value = connected
                if (connected) {
                    reconnectAttempt = 0
                    reconnectJob?.cancel()
                    reconnectJob = null
                    _reconnectingInSeconds.value = null
                }
                _events.emit(
                    WatchSyncEvent(
                        isConnected = connected,
                        reconnectingInSeconds = _reconnectingInSeconds.value,
                    ),
                )
            }
        }

        disconnectWatchJob = scope.launch {
            togetherSocketClient.disconnectEvents.collect {
                if (activeWatchSession) {
                    scheduleReconnectCountdown()
                }
            }
        }

        pingJob = scope.launch {
            while (isActive && activeWatchSession) {
                delay(WATCH_PING_INTERVAL_MS)
                if (togetherSocketClient.isConnected.value) {
                    runCatching { togetherSocketClient.sendPing() }
                }
            }
        }

        socketJob = scope.launch {
            togetherSocketClient.frames.collect { frame ->
                when (frame) {
                    is TogetherSocketFrame.Ready -> {
                        _reconnectingInSeconds.value = null
                    }
                    is TogetherSocketFrame.MediaReady -> {
                        _events.emit(
                            WatchSyncEvent(
                                mediaUrl = frame.url.takeIf { it.isNotBlank() },
                                audioUrl = frame.audioUrl.takeIf { it.isNotBlank() },
                                mediaTitle = frame.title.takeIf { it.isNotBlank() },
                                qualityLabel = frame.qualityLabel.takeIf { it.isNotBlank() },
                                positionMs = (frame.resumeTimeSeconds * 1000.0).toLong().takeIf { it > 0L },
                                isResolving = false,
                                companionAudioSpeaking = _isCompanionSpeaking.value,
                            ),
                        )
                    }
                    is TogetherSocketFrame.PlaybackSync -> {
                        _events.emit(
                            WatchSyncEvent(
                                isPlaying = frame.isPlaying,
                                positionMs = frame.positionMs,
                                mediaUrl = frame.mediaUrl,
                                audioUrl = frame.audioUrl,
                                mediaTitle = frame.mediaTitle,
                                companionAudioSpeaking = _isCompanionSpeaking.value,
                            ),
                        )
                    }
                    is TogetherSocketFrame.StatusUpdate -> {
                        if (frame.state.equals("media_resolving", ignoreCase = true)) {
                            _events.emit(
                                WatchSyncEvent(
                                    isResolving = true,
                                    resolvingMessage = frame.text.ifBlank { "正在解析视频链接…" },
                                ),
                            )
                        }
                    }
                    is TogetherSocketFrame.ErrorNotice -> {
                        _events.emit(
                            WatchSyncEvent(
                                isResolving = false,
                                errorMessage = frame.message,
                            ),
                        )
                    }
                    is TogetherSocketFrame.CompanionComment -> {
                        val clean = TogetherTextSanitizer.cleanForDisplay(frame.text)
                        if (clean.isNotBlank()) {
                            _events.emit(
                                WatchSyncEvent(
                                    companionComment = clean,
                                    companionAudioSpeaking = _isCompanionSpeaking.value,
                                ),
                            )
                        }
                    }
                    is TogetherSocketFrame.TtsFallback -> {
                        val spoken = TogetherTextSanitizer.cleanForDisplay(frame.text.ifBlank { frame.displayText })
                        if (spoken.isNotBlank()) {
                            applyDucking(true)
                            scheduleAutoUnduckFallback()
                            localTtsPlayer.speak(
                                text = spoken,
                                onStart = { applyDucking(true) },
                                onComplete = { applyDucking(false) },
                            )
                            _events.emit(WatchSyncEvent(companionAudioSpeaking = true))
                        }
                    }
                    is TogetherSocketFrame.StopAudio -> {
                        stopCommentaryAudioOnIo()
                        applyDucking(false)
                        _events.emit(WatchSyncEvent(companionAudioSpeaking = false))
                    }
                    is TogetherSocketFrame.SpeakingState -> {
                        applyDucking(frame.companionSpeaking)
                        _events.emit(WatchSyncEvent(companionAudioSpeaking = frame.companionSpeaking))
                    }
                    is TogetherSocketFrame.AudioChunk -> {
                        applyDucking(true)
                        scheduleAutoUnduckFallback()
                        if (!frame.isRawPcm && frame.bytes.isNotEmpty()) {
                            playCommentaryAudioOnIo(frame.bytes, frame.mimeType)
                        }
                        _events.emit(WatchSyncEvent(companionAudioSpeaking = true))
                    }
                    else -> Unit
                }
            }
        }
    }

    override suspend fun disconnect() {
        activeWatchSession = false
        reconnectJob?.cancel()
        reconnectJob = null
        pingJob?.cancel()
        pingJob = null
        socketJob?.cancel()
        socketJob = null
        connWatchJob?.cancel()
        connWatchJob = null
        disconnectWatchJob?.cancel()
        disconnectWatchJob = null
        autoUnduckJob?.cancel()
        autoUnduckJob = null
        _isConnected.value = false
        _reconnectingInSeconds.value = null
        stopCommentaryAudioOnIo()
        applyDucking(false)
        togetherSocketClient.disconnect()
    }

    override suspend fun resolveMedia(url: String) {
        val clean = url.trim()
        if (clean.isBlank()) return
        togetherSocketClient.sendResolveMedia(clean)
    }

    override suspend fun sendPlaybackState(
        isPlaying: Boolean,
        positionMs: Long,
        title: String,
        durationMs: Long,
        source: String,
        playbackRate: Float,
        event: String?,
    ) {
        togetherSocketClient.sendPlaybackSync(
            isPlaying = isPlaying,
            positionMs = positionMs,
            title = title,
            durationMs = durationMs,
            event = event,
            source = source,
            playbackRate = playbackRate,
        )
    }

    override suspend fun sendComment(
        text: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        title: String,
        source: String,
        playbackRate: Float,
    ) {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            val mediaState = WatchMediaStatePayload(
                paused = !isPlaying,
                currentTimeSeconds = positionMs.coerceAtLeast(0L) / 1000.0,
                durationSeconds = durationMs.coerceAtLeast(0L) / 1000.0,
                title = title,
                source = source,
                playbackRate = playbackRate,
            )
            togetherSocketClient.sendWatchComment(trimmed, mediaState = mediaState)
        }
    }

    override suspend fun reconnectNow() {
        if (!activeWatchSession) return
        reconnectJob?.cancel()
        reconnectJob = null
        _reconnectingInSeconds.value = null
        val freshToken = resolveFreshSessionToken()
        val res = togetherSocketClient.reconnect(sessionTokenOverride = freshToken)
        if (res.isFailure && activeWatchSession) {
            scheduleReconnectCountdown()
        }
    }

    override fun applyDucking(speaking: Boolean) {
        _isCompanionSpeaking.value = speaking
        if (speaking && autoDuckEnabled) {
            requestDuckAudioFocus()
            animateVolumeTo(target = DUCKED_VOLUME, steps = 6, stepDelayMs = 28L)
        } else {
            autoUnduckJob?.cancel()
            abandonDuckAudioFocus()
            animateVolumeTo(target = FULL_VOLUME, steps = 8, stepDelayMs = 30L)
        }
    }

    private fun scheduleReconnectCountdown() {
        if (reconnectJob?.isActive == true || !activeWatchSession) return
        reconnectJob = scope.launch {
            val waitSec = RECONNECT_BACKOFF_SECONDS[reconnectAttempt.coerceAtMost(RECONNECT_BACKOFF_SECONDS.lastIndex)]
            reconnectAttempt++
            for (sec in waitSec downTo 1) {
                if (!activeWatchSession || togetherSocketClient.isConnected.value) {
                    _reconnectingInSeconds.value = null
                    return@launch
                }
                _reconnectingInSeconds.value = sec
                _events.emit(WatchSyncEvent(isConnected = false, reconnectingInSeconds = sec))
                delay(1_000L)
            }
            if (!activeWatchSession || togetherSocketClient.isConnected.value) return@launch
            _reconnectingInSeconds.value = 0
            val freshToken = resolveFreshSessionToken()
            val res = togetherSocketClient.reconnect(sessionTokenOverride = freshToken)
            if (res.isFailure && activeWatchSession) {
                reconnectJob = null
                scheduleReconnectCountdown()
            }
        }
    }

    private suspend fun resolveFreshSessionToken(): String? {
        runCatching { authRepository?.getActiveSessionToken() }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }
        return when (val res = tokenVault.readTokens()) {
            is VaultReadResult.Success -> res.value.sessionToken?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }
    }

    private fun playCommentaryAudioOnIo(bytes: ByteArray, mimeType: String) {
        stopCommentaryAudioOnIo()
        val ext = when {
            mimeType.contains("ogg", ignoreCase = true) -> ".ogg"
            mimeType.contains("wav", ignoreCase = true) -> ".wav"
            mimeType.contains("mp4", ignoreCase = true) || mimeType.contains("m4a", ignoreCase = true) -> ".m4a"
            else -> ".mp3"
        }
        val tmpFile = File(context.cacheDir, "watch-reply-${System.currentTimeMillis()}$ext")
        runCatching {
            tmpFile.writeBytes(bytes)
            commentaryTempFile = tmpFile
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(tmpFile.absolutePath)
                setOnCompletionListener { mp ->
                    if (commentaryPlayer === mp) commentaryPlayer = null
                    if (commentaryTempFile === tmpFile) commentaryTempFile = null
                    runCatching { mp.release() }
                    runCatching { tmpFile.delete() }
                    applyDucking(false)
                }
                setOnErrorListener { mp, _, _ ->
                    if (commentaryPlayer === mp) commentaryPlayer = null
                    if (commentaryTempFile === tmpFile) commentaryTempFile = null
                    runCatching { mp.release() }
                    runCatching { tmpFile.delete() }
                    applyDucking(false)
                    true
                }
                prepare()
                start()
            }
            commentaryPlayer = player
        }.onFailure {
            if (commentaryTempFile === tmpFile) commentaryTempFile = null
            runCatching { tmpFile.delete() }
        }
    }

    private fun stopCommentaryAudioOnIo() {
        localTtsPlayer.stop()
        val player = commentaryPlayer
        commentaryPlayer = null
        if (player != null) {
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
        val tmp = commentaryTempFile
        commentaryTempFile = null
        if (tmp != null) {
            runCatching { tmp.delete() }
        }
    }

    private fun scheduleAutoUnduckFallback() {
        autoUnduckJob?.cancel()
        autoUnduckJob = scope.launch {
            delay(AUTO_UNDUCK_SILENCE_MS)
            applyDucking(false)
        }
    }

    private fun animateVolumeTo(target: Float, steps: Int, stepDelayMs: Long) {
        rampJob?.cancel()
        rampJob = scope.launch {
            val start = _currentDuckVolume.value
            if (steps <= 1 || start == target) {
                _currentDuckVolume.value = target
                return@launch
            }
            for (i in 1..steps) {
                val fraction = i.toFloat() / steps.toFloat()
                _currentDuckVolume.value = (start + (target - start) * fraction).coerceIn(0f, 1f)
                delay(stepDelayMs)
            }
            _currentDuckVolume.value = target
        }
    }

    private fun requestDuckAudioFocus() {
        val am = audioManager ?: return
        if (activeFocusRequest != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { }
            .build()
        activeFocusRequest = req
        runCatching { am.requestAudioFocus(req) }
    }

    private fun abandonDuckAudioFocus() {
        val am = audioManager ?: return
        val req = activeFocusRequest ?: return
        activeFocusRequest = null
        runCatching { am.abandonAudioFocusRequest(req) }
    }

    companion object {
        const val DUCKED_VOLUME = 0.3f
        const val FULL_VOLUME = 1.0f
        private const val AUTO_UNDUCK_SILENCE_MS = 12_000L
        private const val WATCH_PING_INTERVAL_MS = 30_000L
        private val RECONNECT_BACKOFF_SECONDS = intArrayOf(2, 4, 8, 15)
    }
}
