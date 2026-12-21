package com.companion.space.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.WatchAccountMode
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.model.WatchMediaOffer
import com.companion.space.core.model.WatchSyncEvent
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.network.TogetherTextSanitizer
import com.companion.space.core.network.WatchMediaStatePayload
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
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

/**
 * Watch Together audio ducking & sync controller implementing [WatchDuckingSessionController].
 * - Connects using `X-Together-Native-Client: android-watch-v1` + automatic `resume_token` reconnect + 30s ping.
 * - Supports `resolve_media` -> `media_resolving` / `media_ready` (incl. DASH `audio_url`, `quality_label`, `resume_time`).
 * - Strictly honors persisted `watchTogetherAutoDuckAudio` preference (DEFAULT OFF):
 *   - When OFF, video volume stays at full `1.0f` during companion commentary.
 *   - When ON, smoothly ducks ExoPlayer volume to 30% (`0.3f`) during TTS speech and restores to `1.0f`.
 */
class AudioDuckingController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val togetherSocketClient: TogetherSocketClient,
    private val privacySettingsStore: PrivacySettingsStore,
    private val localTtsPlayer: LocalTtsFallbackPlayer,
) : WatchDuckingSessionController {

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

    private val playbackLock = Any()

    @Volatile
    private var commentaryPlayer: MediaPlayer? = null

    @Volatile
    private var autoDuckEnabled: Boolean = false

    @Volatile
    private var commentaryTempFile: File? = null

    @Volatile
    private var commentaryDoneSignal: CompletableDeferred<Unit>? = null

    @Volatile
    private var commentaryMediaEpoch: Long = -1L

    private val commentaryTempFileSeq = java.util.concurrent.atomic.AtomicLong(1L)

    private var settingsJob: Job? = null
    private val playbackEpoch = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var visible = true
    @Volatile private var backgroundKeepAlive = false
    private val localSpeechSession = LocalTtsFallbackPlayer.Session { audioPlaybackAllowed() }

    private val commentaryQueue by lazy {
        SequentialAudioQueue(
            scope = scope,
            epochCounter = playbackEpoch,
            isPlaybackAllowed = { audioPlaybackAllowed() },
            playClip = { clip, epoch -> playCommentaryClipSuspend(clip, epoch) },
            onAbortActiveClip = { abortCommentaryPlayerLocked() },
            onQueueStarted = { applyDucking(true) },
            onQueueIdle = { applyDucking(false) },
        )
    }

    private fun audioPlaybackAllowed(): Boolean = activeWatchSession && (visible || backgroundKeepAlive)

    override val canControlRoom: Boolean get() = togetherSocketClient.isOwner

    override fun setBackgroundKeepAlive(enabled: Boolean) {
        backgroundKeepAlive = enabled
        if (!enabled && !visible) {
            stopCommentaryAudioOnIo()
        }
    }

    override fun setWatchVisible(visible: Boolean) {
        this.visible = visible
        if (!visible && !backgroundKeepAlive) {
            stopCommentaryAudioOnIo()
        }
    }


    private fun observeSettings() {
        settingsJob = scope.launch {
            privacySettingsStore.settings
                .map { it.watchTogetherAutoDuckAudio }
                .distinctUntilChanged()
                .collect { enabled ->
                    autoDuckEnabled = enabled
                    if (enabled && _isCompanionSpeaking.value) applyDucking(true)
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
        observeSettings()
        reconnectAttempt = 0
        connWatchJob = scope.launch {
            togetherSocketClient.isConnected.collect { connected ->
                _isConnected.value = connected
                if (!connected) {
                    stopCommentaryAudioOnIo()
                }
                if (connected) {
                    reconnectAttempt = 0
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

        socketJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            togetherSocketClient.frames.collect { frame ->
                when (frame) {
                    is TogetherSocketFrame.Ready -> {
                        _reconnectingInSeconds.value = null
                    }
                    is TogetherSocketFrame.MediaReady -> {
                        val mediaUrl = togetherSocketClient.roomMediaUrl(frame.url)
                        if (mediaUrl == null) {
                            _events.emit(WatchSyncEvent(requestId = frame.requestId, errorMessage = "无法识别房间视频链接"))
                            return@collect
                        }
                        val account = when (frame.accountMode) {
                            "authorized" -> WatchAccountMode.AUTHORIZED
                            "anonymous" -> if (frame.accountReason == "authorization_changed") {
                                WatchAccountMode.AUTHORIZATION_CHANGED
                            } else WatchAccountMode.ANONYMOUS
                            else -> null
                        }
                        _events.emit(
                            WatchSyncEvent(
                                mediaUrl = mediaUrl,
                                accountMode = account,
                                requestId = frame.requestId,
                                audioUrl = togetherSocketClient.roomMediaUrl(frame.audioUrl),
                                mediaTitle = frame.title.takeIf { it.isNotBlank() },
                                qualityLabel = frame.qualityLabel.takeIf { it.isNotBlank() },
                                positionMs = (frame.resumeTimeSeconds * 1000.0).toLong().takeIf { it > 0L },
                                isResolving = false,
                                companionAudioSpeaking = _isCompanionSpeaking.value,
                            ),
                        )
                    }
                    is TogetherSocketFrame.PlaybackSync -> {
                        val mediaUrl = frame.mediaUrl?.let { togetherSocketClient.roomMediaUrl(it) ?: return@collect }
                        _events.emit(
                            WatchSyncEvent(
                                isPlaying = frame.isPlaying,
                                positionMs = frame.positionMs,
                                mediaUrl = mediaUrl,
                                requestId = frame.requestId,
                                audioUrl = frame.audioUrl?.let(togetherSocketClient::roomMediaUrl),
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
                                    requestId = frame.requestId,
                                    resolvingMessage = frame.text.ifBlank { "正在解析视频链接…" },
                                ),
                            )
                        }
                    }
                    is TogetherSocketFrame.ErrorNotice -> {
                        _events.emit(
                            WatchSyncEvent(
                                isResolving = false,
                                requestId = frame.requestId,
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
                        if (spoken.isNotBlank() && audioPlaybackAllowed()) {
                            stopCommentaryAudioOnIo(replacingSpeech = true)
                            val epoch = playbackEpoch.get()
                            localTtsPlayer.speak(
                                session = localSpeechSession,
                                text = spoken,
                                languageCode = frame.language.takeIf { it.isNotBlank() },
                                onStart = { updateSpeechVolume(epoch, true) },
                                onComplete = { updateSpeechVolume(epoch, false) },
                            )
                        }
                    }
                    is TogetherSocketFrame.StopAudio -> {
                        stopCommentaryAudioOnIo()
                        _events.emit(WatchSyncEvent(companionAudioSpeaking = false))
                    }
                    is TogetherSocketFrame.SpeakingState -> Unit
                    is TogetherSocketFrame.AudioChunk -> {
                        if (audioPlaybackAllowed() && !frame.isRawPcm && frame.bytes.isNotEmpty()) {
                            localTtsPlayer.stop(localSpeechSession)
                            commentaryQueue.enqueue(
                                QueuedAudioClip(
                                    bytes = frame.bytes,
                                    mimeType = frame.mimeType,
                                    streamTurnId = frame.streamTurnId,
                                    seq = frame.seq,
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
        val result = togetherSocketClient.connect(
            roomUrl = roomUrl,
            nativeClientHeader = TogetherSocketClient.CLIENT_HEADER_WATCH,
            expectedMode = "watch",
        )
        if (result.isFailure || !activeWatchSession || !togetherSocketClient.isConnected.value) {
            disconnect()
            throw IllegalStateException("观影房间未就绪，请重新进入")
        }
    }

    override suspend fun disconnect() {
        activeWatchSession = false
        backgroundKeepAlive = false
        settingsJob?.cancel()
        settingsJob = null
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
        togetherSocketClient.disconnect()
    }

    override suspend fun requestMediaAccess(): WatchMediaOffer? =
        if (activeWatchSession && visible) togetherSocketClient.requestMediaAccess() else null

    override suspend fun resolveMedia(url: String, requestId: String, offer: WatchMediaOffer?) {
        check(activeWatchSession && canControlRoom && togetherSocketClient.sendResolveMedia(url, requestId, offer))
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
            check(togetherSocketClient.sendWatchComment(trimmed, mediaState = mediaState)) { "评论未能发出" }
        }
    }

    override suspend fun reconnectNow() {
        if (!activeWatchSession) return
        reconnectJob?.cancel()
        reconnectJob = null
        _reconnectingInSeconds.value = null
        val res = togetherSocketClient.reconnect()
        if (res.isFailure && activeWatchSession) {
            scheduleReconnectCountdown()
        }
    }

    @Synchronized
    private fun updateSpeechVolume(epoch: Long, speaking: Boolean) {
        if (playbackEpoch.get() == epoch && (!speaking || localSpeechSession.isActive())) {
            applyDucking(speaking)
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
            val res = togetherSocketClient.reconnect()
            if (res.isFailure && activeWatchSession) {
                reconnectJob = null
                scheduleReconnectCountdown()
            }
        }
    }

    private suspend fun playCommentaryClipSuspend(clip: QueuedAudioClip, epoch: Long) {
        val ext = when {
            clip.mimeType.contains("ogg", ignoreCase = true) -> ".ogg"
            clip.mimeType.contains("wav", ignoreCase = true) -> ".wav"
            clip.mimeType.contains("mp4", ignoreCase = true) || clip.mimeType.contains("m4a", ignoreCase = true) -> ".m4a"
            else -> ".mp3"
        }
        val tmpFile = File(context.cacheDir, "watch-reply-$epoch-${commentaryTempFileSeq.getAndIncrement()}$ext")
        val done = CompletableDeferred<Unit>()
        var createdPlayer: MediaPlayer? = null
        try {
            tmpFile.writeBytes(clip.bytes)
            val started = synchronized(playbackLock) {
                if (!audioPlaybackAllowed() || playbackEpoch.get() != epoch) {
                    false
                } else {
                    val player = MediaPlayer()
                    createdPlayer = player
                    commentaryPlayer = player
                    commentaryTempFile = tmpFile
                    commentaryDoneSignal = done
                    commentaryMediaEpoch = epoch
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    player.setDataSource(tmpFile.absolutePath)
                    player.setOnCompletionListener { mp ->
                        releaseCommentaryPlayerIfCurrent(mp, tmpFile, done)
                    }
                    player.setOnErrorListener { mp, _, _ ->
                        releaseCommentaryPlayerIfCurrent(mp, tmpFile, done)
                        true
                    }
                    player.prepare()
                    if (!audioPlaybackAllowed() || playbackEpoch.get() != epoch || commentaryPlayer !== player) {
                        false
                    } else {
                        player.start()
                        watchForPlaybackEnd(player, epoch, done)
                        true
                    }
                }
            }
            if (!started) return
            done.await()
        } finally {
            autoUnduckJob?.cancel()
            releaseCommentaryPlayerIfCurrent(createdPlayer, tmpFile, done)
        }
    }

    private fun releaseCommentaryPlayerIfCurrent(
        player: MediaPlayer?,
        tmpFile: File,
        done: CompletableDeferred<Unit>,
    ) = synchronized(playbackLock) {
        if (player != null && commentaryPlayer === player) {
            commentaryPlayer = null
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
        if (commentaryTempFile === tmpFile) commentaryTempFile = null
        if (commentaryDoneSignal === done) commentaryDoneSignal = null
        runCatching { tmpFile.delete() }
        done.completeQuietly()
    }

    private fun abortCommentaryPlayerLocked() = synchronized(playbackLock) {
        if (commentaryMediaEpoch >= playbackEpoch.get()) {
            return@synchronized
        }
        autoUnduckJob?.cancel()
        val done = commentaryDoneSignal
        commentaryDoneSignal = null
        val player = commentaryPlayer
        commentaryPlayer = null
        commentaryMediaEpoch = -1L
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
        done.completeQuietly()
    }

    @Synchronized
    private fun stopCommentaryAudioOnIo(replacingSpeech: Boolean = false) {
        commentaryQueue.stopAll()
        if (!replacingSpeech) localTtsPlayer.stop(localSpeechSession)
        if (_isCompanionSpeaking.value) applyDucking(false)
    }

    private fun watchForPlaybackEnd(player: MediaPlayer, epoch: Long, done: CompletableDeferred<Unit>) {
        autoUnduckJob?.cancel()
        autoUnduckJob = scope.launch {
            while (isActive && playbackEpoch.get() == epoch && commentaryPlayer === player) {
                delay(AUTO_UNDUCK_SILENCE_MS)
                val stillPlaying = synchronized(playbackLock) {
                    playbackEpoch.get() == epoch && commentaryPlayer === player &&
                        runCatching { player.isPlaying }.getOrDefault(false)
                }
                if (!stillPlaying) {
                    done.completeQuietly()
                    break
                }
            }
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
