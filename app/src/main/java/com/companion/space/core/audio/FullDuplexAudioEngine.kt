package com.companion.space.core.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import androidx.core.content.ContextCompat
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.CallAudioState
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CallTranscriptEntry
import com.companion.space.core.model.CallTtsLanguage
import com.companion.space.core.network.TogetherHandshakeHttpException
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.network.TogetherTextSanitizer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.math.sqrt

/**
 * Full-duplex voice/video call audio engine implementing [CallSessionController]:
 * - Hardware `AcousticEchoCanceler` + `NoiseSuppressor` + `MODE_IN_COMMUNICATION` BT/Speaker routing
 * - Continuous VAD vs Push-to-Talk (`CallTalkMode`) persisted in [PrivacySettingsStore]
 * - Immediate **Barge-In** interrupting active server TTS & local Android [TextToSpeech] fallback
 * - `set_call_tts` mute toggle + inbound `call_tts` state sync + `tts_fallback` local speech
 * - `call_idle` heartbeat timer (`ready.room.call.idle_seconds`, default 120s)
 * - Camera frame attachment (`frame`) in `audio_utterance` & `user_text`, plus `call_frame:{active}`
 * - Multi-turn transcript history with `<pc_tts>` / `<tts>` sanitization
 * - Automatic WS reconnect countdown using `resume_token` on unexpected drops
 */
class FullDuplexAudioEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val togetherSocketClient: TogetherSocketClient,
    private val privacySettingsStore: PrivacySettingsStore,
    private val localTtsPlayer: LocalTtsFallbackPlayer,
) : CallSessionController {

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(CallAudioState())
    override val state: StateFlow<CallAudioState> = _state.asStateFlow()

    private var recordJob: Job? = null
    private var incomingJob: Job? = null
    private var connectionWatchJob: Job? = null
    private var disconnectWatchJob: Job? = null
    private var idleWatchJob: Job? = null
    private var reconnectJob: Job? = null

    private val audioRecordLock = Any()
    private val captureStartLock = Any()
    private val playbackLock = Any()
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var audioTrackSampleRate: Int = 0
    private var activeCallFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var audioFocusPaused: Boolean = false

    @Volatile
    private var legacyBtScoStarted: Boolean = false

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    @Volatile
    private var activeMediaTempFile: File? = null

    @Volatile
    private var activeMediaDoneSignal: CompletableDeferred<Unit>? = null

    @Volatile
    private var activeMediaEpoch: Long = -1L

    private val audioTempFileSeq = AtomicLong(1L)

    @Volatile
    private var latestCameraFrameJpeg: ByteArray? = null

    @Volatile
    private var activeCallSession: Boolean = false

    @Volatile
    private var idleSecondsThreshold: Int = DEFAULT_IDLE_SECONDS

    @Volatile
    private var lastActivityAtMs: Long = System.currentTimeMillis()

    @Volatile
    private var reconnectAttempt: Int = 0

    @Volatile
    private var reconnectStartedAtMs: Long = 0L

    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var scoStateReceiver: BroadcastReceiver? = null

    private val heldSpeech = HoldToTalkBuffer(MAX_UTTERANCE_BYTES)
    private val captureEpoch = AtomicLong()
    private val playbackEpoch = AtomicLong()
    private val localSpeechSession = LocalTtsFallbackPlayer.Session {
        audioAvailable() && localSpeechEnabled && _state.value.isCompanionTtsEnabled
    }
    @Volatile private var visible = true
    @Volatile private var backgroundKeepAlive = false
    @Volatile private var externalFocusManaged = false
    @Volatile private var localSpeechEnabled = true
    @Volatile private var roomSpeechEnabled = true
    @Volatile private var memberId = ""
    private val outgoingUtterances = java.util.Collections.synchronizedSet(linkedSetOf<String>())

    @Volatile
    private var desiredTtsLanguage: CallTtsLanguage = CallTtsLanguage.FOLLOW_PLUGIN

    private var aec: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private val streamingReplyBuffer = StringBuilder()
    private val transcriptIdSeq = AtomicLong(1L)

    private val encodedAudioQueue by lazy {
        SequentialAudioQueue(
            scope = ioScope,
            epochCounter = playbackEpoch,
            isPlaybackAllowed = { audioAvailable() && localSpeechEnabled && _state.value.isCompanionTtsEnabled },
            playClip = { clip, epoch -> playEncodedAudioClipSuspend(clip, epoch) },
            onAbortActiveClip = { abortActiveMediaPlayerLocked() },
            onQueueStarted = {
                _state.update {
                    it.copy(
                        isCompanionSpeaking = true,
                        outputLevel = 0.65f,
                        lastErrorMessage = null,
                        lastErrorCode = null,
                    )
                }
            },
            onQueueIdle = { hangupRequested ->
                _state.update {
                    it.copy(
                        isCompanionSpeaking = false,
                        outputLevel = 0f,
                        remoteHangupRequested = it.remoteHangupRequested || hangupRequested,
                    )
                }
            },
        )
    }

    override suspend fun connect(roomUrl: String, roleName: String) {
        val initiallyMuted = _state.value.isMuted
        disconnect()
        _state.update { it.copy(isMuted = initiallyMuted) }
        val initialSpeakerOn = detectInitialSpeakerState()
        activeCallSession = true
        reconnectAttempt = 0
        reconnectStartedAtMs = 0L
        idleSecondsThreshold = DEFAULT_IDLE_SECONDS
        lastActivityAtMs = System.currentTimeMillis()
        streamingReplyBuffer.clear()
        latestCameraFrameJpeg = null
        heldSpeech.cancel()
        captureEpoch.incrementAndGet()

        val savedSettings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()
        val savedMode = savedSettings?.callTalkMode ?: CallTalkMode.CONTINUOUS_VAD
        val savedLang = CallTtsLanguage.fromWire(savedSettings?.callTtsLanguage)
        desiredTtsLanguage = savedLang
        _state.update {
            it.copy(
                isSpeakerOn = initialSpeakerOn,
                talkMode = savedMode,
                callTtsLanguage = savedLang,
                lastErrorMessage = null,
                lastErrorCode = null,
                remoteHangupRequested = false,
                unrecoverableDisconnect = false,
                reconnectingInSeconds = null,
            )
        }

        connectionWatchJob = ioScope.launch {
            togetherSocketClient.isConnected.collect { connected ->
                _state.update {
                    it.copy(
                        isConnected = connected,
                        reconnectingInSeconds = if (connected) null else it.reconnectingInSeconds,
                    )
                }
                if (connected) {
                    reconnectAttempt = 0
                    reconnectStartedAtMs = 0L
                    reconnectJob = null
                    touchActivity()
                    if (activeCallFocusRequest != null || externalFocusManaged) startMicrophoneCaptureOnIo()
                } else {
                    stopCapture()
                    latestCameraFrameJpeg = null
                }
            }
        }

        disconnectWatchJob = ioScope.launch {
            togetherSocketClient.disconnectEvents.collect { reason ->
                if (activeCallSession) {
                    scheduleReconnectCountdown(reason)
                }
            }
        }

        incomingJob = ioScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            togetherSocketClient.frames.collect { frame ->
                handleIncomingFrameOnIo(frame)
            }
        }

        val result = togetherSocketClient.connect(
            roomUrl = roomUrl,
            nativeClientHeader = TogetherSocketClient.CLIENT_HEADER_CALL,
            expectedMode = "call",
        )
        if (result.isFailure || !activeCallSession || !togetherSocketClient.isConnected.value) {
            disconnect()
            throw IllegalStateException("通话房间未就绪，请重新进入")
        }
        configureCommunicationAudioMode(speakerOn = initialSpeakerOn)
        startIdleHeartbeatLoop()
        startMicrophoneCaptureOnIo()
    }

    override suspend fun disconnect() {
        activeCallSession = false
        audioFocusPaused = false
        backgroundKeepAlive = false
        externalFocusManaged = false
        heldSpeech.cancel()
        captureEpoch.incrementAndGet()
        reconnectJob?.cancel()
        reconnectJob = null
        idleWatchJob?.cancel()
        idleWatchJob = null
        val activeRecordJob = recordJob
        recordJob = null
        activeRecordJob?.cancel()
        incomingJob?.cancel()
        incomingJob = null
        connectionWatchJob?.cancel()
        connectionWatchJob = null
        disconnectWatchJob?.cancel()
        disconnectWatchJob = null
        latestCameraFrameJpeg = null
        streamingReplyBuffer.clear()

        withContext(Dispatchers.IO) {
            if (togetherSocketClient.isConnected.value) {
                runCatching { togetherSocketClient.sendCallState(active = false) }
            }
            // Stop active AudioRecord first so any blocking AudioRecord.read() wakes immediately
            synchronized(audioRecordLock) {
                runCatching { audioRecord?.stop() }
            }
            if (activeRecordJob != null) {
                withTimeoutOrNull(400L) { activeRecordJob.join() }
            }
            stopActivePlaybackOnIo()
            releaseAudioEffects()
            synchronized(audioRecordLock) {
                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
                audioRecord = null
            }

            runCatching { audioTrack?.stop() }
            runCatching { audioTrack?.release() }
            audioTrack = null

            togetherSocketClient.disconnect()
        }

        restoreAudioMode()
        outgoingUtterances.clear()
        memberId = ""
        _state.value = CallAudioState()
    }

    override fun setMuted(muted: Boolean) {
        _state.update { it.copy(isMuted = muted) }
        if (muted) stopCapture() else retryMicrophoneCapture()
    }

    private fun stopCapture() {
        captureEpoch.incrementAndGet()
        heldSpeech.cancel()
        recordJob?.cancel()
        _state.update { it.copy(isPttPressed = false, isPttFull = false, isUserSpeaking = false, inputLevel = 0f) }
    }

    private fun audioAvailable() =
        activeCallSession && (visible || backgroundKeepAlive) && !audioFocusPaused && togetherSocketClient.isConnected.value

    private fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    override fun setBackgroundKeepAlive(enabled: Boolean, externalFocusManaged: Boolean) {
        val wasExternal = this.externalFocusManaged
        this.backgroundKeepAlive = enabled
        this.externalFocusManaged = enabled && externalFocusManaged
        if (this.externalFocusManaged) {
            // Foreground service owns the call AudioFocusRequest; release local duplicate without pausing audio.
            abandonCallAudioFocus(clearPaused = false)
        } else if (wasExternal && activeCallSession && visible && togetherSocketClient.isConnected.value) {
            requestCallAudioFocus()
        }
        if (!enabled && !visible) {
            stopCapture()
            latestCameraFrameJpeg = null
            ioScope.launch { stopActivePlaybackOnIo() }
            abandonCallAudioFocus()
        } else if (enabled && activeCallSession && togetherSocketClient.isConnected.value) {
            retryMicrophoneCapture()
        }
    }

    override fun onExternalAudioFocusChanged(paused: Boolean) {
        if (!activeCallSession) return
        if (paused) {
            audioFocusPaused = true
            stopCapture()
            ioScope.launch { stopActivePlaybackOnIo() }
            _state.update {
                it.copy(
                    isCompanionSpeaking = false,
                    isUserSpeaking = false,
                    inputLevel = 0f,
                    outputLevel = 0f,
                )
            }
        } else {
            audioFocusPaused = false
            retryMicrophoneCapture()
        }
    }

    override fun setCallVisible(visible: Boolean) {
        if (this.visible == visible) return
        this.visible = visible
        if (!visible) {
            // Camera frames are never captured in background; audio stays live when FGS keep-alive is enabled.
            latestCameraFrameJpeg = null
            if (!backgroundKeepAlive) {
                stopCapture()
                ioScope.launch { stopActivePlaybackOnIo() }
                abandonCallAudioFocus()
            }
        } else if (activeCallSession && togetherSocketClient.isConnected.value) {
            if (!externalFocusManaged) requestCallAudioFocus()
            retryMicrophoneCapture()
        }
    }

    override fun retryMicrophoneCapture() {
        if (!audioAvailable() || _state.value.isMuted || !hasMic()) return
        _state.update { cur ->
            if (cur.lastErrorCode == "mic_permission_denied") cur.copy(lastErrorMessage = null, lastErrorCode = null)
            else cur
        }
        startMicrophoneCaptureOnIo()
    }

    override fun setSpeaker(enabled: Boolean) {
        _state.update { it.copy(isSpeakerOn = enabled) }
        applyAudioRouting(speakerOn = enabled)
    }

    override fun setTalkMode(mode: CallTalkMode) {
        if (mode == _state.value.talkMode) return
        stopCapture()
        _state.update { it.copy(talkMode = mode) }
        if (mode == CallTalkMode.CONTINUOUS_VAD) startMicrophoneCaptureOnIo()
        ioScope.launch { privacySettingsStore.update { it.copy(callTalkMode = mode) } }
    }

    override fun cancelPtt() {
        if (_state.value.talkMode == CallTalkMode.PUSH_TO_TALK) stopCapture()
    }

    override fun setPttPressed(pressed: Boolean) {
        val current = _state.value
        if (current.talkMode != CallTalkMode.PUSH_TO_TALK) return
        if (!audioAvailable() || current.isMuted || !hasMic()) {
            cancelPtt()
            return
        }
        if (pressed) {
            if (!heldSpeech.begin()) return
            touchActivity()
            _state.update { it.copy(isPttPressed = true, isPttFull = false) }
            startMicrophoneCaptureOnIo()
        } else {
            val pcm = heldSpeech.release() ?: return
            recordJob?.cancel()
            _state.update { it.copy(isPttPressed = false, isPttFull = false, isUserSpeaking = false, inputLevel = 0f) }
            val epoch = captureEpoch.get()
            ioScope.launch { submitUtterance(pcm, fromPtt = true, epoch) }
        }
    }

    override suspend fun setCompanionTtsEnabled(enabled: Boolean) {
        localSpeechEnabled = enabled
        _state.update { it.copy(isCompanionTtsEnabled = enabled && (it.isRoomOwner || roomSpeechEnabled)) }
        if (!enabled) {
            withContext(Dispatchers.IO) { stopActivePlaybackOnIo() }
        }
        if (togetherSocketClient.isOwner && togetherSocketClient.isConnected.value) {
            togetherSocketClient.sendSetCallTts(enabled)
        }
    }

    override suspend fun setCallTtsLanguage(language: CallTtsLanguage) {
        if (!togetherSocketClient.isOwner) return
        desiredTtsLanguage = language
        _state.update { cur ->
            val previewEffective = when (language) {
                CallTtsLanguage.FOLLOW_PLUGIN -> cur.pluginTtsLanguage.ifBlank { cur.effectiveTtsLanguage }
                else -> language.wireValue
            }
            cur.copy(
                callTtsLanguage = language,
                effectiveTtsLanguage = previewEffective,
            )
        }
        runCatching {
            privacySettingsStore.update { it.copy(callTtsLanguage = language.wireValue) }
        }
        if (togetherSocketClient.isConnected.value) {
            togetherSocketClient.sendSetCallTtsLanguage(language.wireValue)
        }
    }

    override fun clearErrorNotice() {
        _state.update { it.copy(lastErrorMessage = null, lastErrorCode = null) }
    }

    override suspend fun setCameraActive(active: Boolean) {
        if (!active) {
            latestCameraFrameJpeg = null
        }
        if (togetherSocketClient.isConnected.value) {
            togetherSocketClient.sendCallFrameActive(active)
        }
    }

    override fun updateLatestCameraFrame(jpegBytes: ByteArray?) {
        latestCameraFrameJpeg = jpegBytes?.takeIf { it.isNotEmpty() }
    }

    override suspend fun sendVideoFrame(jpegBytes: ByteArray) {
        if (jpegBytes.isEmpty()) return
        latestCameraFrameJpeg = jpegBytes
        togetherSocketClient.sendVideoFrame(jpegBytes)
    }

    override suspend fun sendTextPrompt(text: String) {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty() && togetherSocketClient.isConnected.value) { "通话尚未就绪" }
        touchActivity()
        withContext(Dispatchers.IO) { stopActivePlaybackOnIo() }
        streamingReplyBuffer.clear()
        val id = java.util.UUID.randomUUID().toString()
        rememberUtterance(id)
        val sent = togetherSocketClient.sendTextPrompt(
            text = trimmed,
            frameJpegBytes = latestCameraFrameJpeg,
            source = "android_native",
            utteranceId = id,
        )
        if (!sent) outgoingUtterances.remove(id)
        check(sent) { "文字未发出，请稍后重试" }
        appendTranscriptEntry(fromCompanion = false, text = trimmed, speaker = "你", utteranceId = id)
        _state.update { it.copy(lastTranscript = trimmed, isCompanionSpeaking = false, outputLevel = 0f) }
    }

    private fun rememberUtterance(id: String) = synchronized(outgoingUtterances) {
        outgoingUtterances.add(id)
        if (outgoingUtterances.size > MAX_TRANSCRIPT_HISTORY) outgoingUtterances.remove(outgoingUtterances.first())
    }

    override fun interruptCompanionAudio() {
        ioScope.launch {
            stopActivePlaybackOnIo()
            if (togetherSocketClient.isConnected.value) {
                runCatching { togetherSocketClient.sendInterrupt() }
            }
        }
    }

    override suspend fun reconnectNow() {
        if (!activeCallSession) return
        reconnectJob?.cancel()
        reconnectJob = null
        _state.update { it.copy(reconnectingInSeconds = null, statusText = "正在重新连线…") }
        val res = togetherSocketClient.reconnect()
        if (res.isFailure && activeCallSession) {
            val err = res.exceptionOrNull()
            if (isUnrecoverableReconnectFailure(err, err?.message)) {
                handleUnrecoverableDisconnect(err?.message ?: "通话房间已关闭，请重新拨号")
            } else {
                scheduleReconnectCountdown(err?.message ?: "重连失败，稍后重试")
            }
        }
    }

    private fun startIdleHeartbeatLoop() {
        idleWatchJob?.cancel()
        idleWatchJob = ioScope.launch {
            while (isActive && activeCallSession) {
                delay(5_000L)
                if (!togetherSocketClient.isConnected.value || !togetherSocketClient.isOwner) continue
                val idleMs = System.currentTimeMillis() - lastActivityAtMs
                val thresholdMs = idleSecondsThreshold.coerceIn(30, 600) * 1000L
                if (idleMs >= thresholdMs && !_state.value.isUserSpeaking && !_state.value.isCompanionSpeaking) {
                    touchActivity()
                    runCatching { togetherSocketClient.sendCallIdle() }
                }
            }
        }
    }

    private fun scheduleReconnectCountdown(reason: String) {
        if (reconnectJob?.isActive == true || !activeCallSession) return
        if (isUnrecoverableReconnectFailure(null, reason)) {
            handleUnrecoverableDisconnect(reason.ifBlank { "通话连接已失效，请重新拨号" })
            return
        }
        val now = System.currentTimeMillis()
        if (reconnectStartedAtMs == 0L) {
            reconnectStartedAtMs = now
        }
        val elapsedMs = (now - reconnectStartedAtMs).coerceAtLeast(0L)
        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS || (reconnectAttempt > 0 && elapsedMs >= MAX_RECONNECT_ELAPSED_MS)) {
            handleUnrecoverableDisconnect("网络长时间中断，通话已自动结束")
            return
        }
        reconnectJob = ioScope.launch {
            val backoffSec = RECONNECT_BACKOFF_SECONDS[reconnectAttempt.coerceAtMost(RECONNECT_BACKOFF_SECONDS.lastIndex)]
            reconnectAttempt++
            for (remaining in backoffSec downTo 1) {
                if (!activeCallSession || togetherSocketClient.isConnected.value) {
                    _state.update { it.copy(reconnectingInSeconds = null) }
                    return@launch
                }
                _state.update {
                    it.copy(
                        reconnectingInSeconds = remaining,
                        statusText = "连接中断 · ${remaining} 秒后自动恢复",
                    )
                }
                delay(1_000L)
            }
            if (!activeCallSession || togetherSocketClient.isConnected.value) return@launch
            _state.update { it.copy(reconnectingInSeconds = 0, statusText = "正在自动恢复通话…") }
            val res = togetherSocketClient.reconnect()
            if (res.isFailure && activeCallSession) {
                reconnectJob = null
                val err = res.exceptionOrNull()
                val totalElapsed = (System.currentTimeMillis() - reconnectStartedAtMs).coerceAtLeast(0L)
                if (isUnrecoverableReconnectFailure(err, err?.message)) {
                    handleUnrecoverableDisconnect(err?.message ?: "通话房间已失效，请重新拨号")
                } else if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS || totalElapsed >= MAX_RECONNECT_ELAPSED_MS) {
                    handleUnrecoverableDisconnect("多次重连失败，已自动释放麦克风并结束通话")
                } else {
                    scheduleReconnectCountdown(reason)
                }
            }
        }
    }

    private fun handleUnrecoverableDisconnect(message: String) {
        activeCallSession = false
        reconnectJob?.cancel()
        reconnectJob = null
        idleWatchJob?.cancel()
        idleWatchJob = null
        stopCapture()
        latestCameraFrameJpeg = null
        ioScope.launch { stopActivePlaybackOnIo() }
        restoreAudioMode()
        togetherSocketClient.disconnect(clearResumeState = true)
        _state.update {
            it.copy(
                isConnected = false,
                reconnectingInSeconds = null,
                isCompanionSpeaking = false,
                isUserSpeaking = false,
                inputLevel = 0f,
                outputLevel = 0f,
                lastErrorCode = "reconnect_exhausted",
                lastErrorMessage = message,
                statusText = message,
                unrecoverableDisconnect = true,
            )
        }
    }

    private fun touchActivity() {
        lastActivityAtMs = System.currentTimeMillis()
    }



    private fun detectInitialSpeakerState(): Boolean {
        val am = audioManager ?: return true
        val outputTypes = runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        }.getOrDefault(emptyList())
        return resolveInitialSpeakerState(outputTypes)
    }

    private fun requestCallAudioFocus() {
        val am = audioManager ?: return
        if (activeCallFocusRequest != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { focusChange ->
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    -> {
                        audioFocusPaused = true
                        stopCapture()
                        ioScope.launch { stopActivePlaybackOnIo() }
                        _state.update {
                            it.copy(
                                isCompanionSpeaking = false,
                                isUserSpeaking = false,
                                inputLevel = 0f,
                                outputLevel = 0f,
                            )
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        audioFocusPaused = false
                        retryMicrophoneCapture()
                    }
                }
            }
            .build()
        val granted = runCatching { am.requestAudioFocus(req) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        activeCallFocusRequest = req.takeIf { granted }
        audioFocusPaused = !granted
        if (!granted) {
            stopCapture()
            _state.update { it.copy(statusText = "音频暂不可用，仍可发文字") }
        }
    }

    private fun abandonCallAudioFocus(clearPaused: Boolean = true) {
        val am = audioManager ?: return
        val req = activeCallFocusRequest ?: return
        activeCallFocusRequest = null
        if (clearPaused) audioFocusPaused = false
        runCatching { am.abandonAudioFocusRequest(req) }
    }

    private fun configureCommunicationAudioMode(speakerOn: Boolean) {
        val am = audioManager ?: return
        previousAudioMode = am.mode
        if (!externalFocusManaged) {
            requestCallAudioFocus()
        }
        runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
        registerAudioRouteCallbacks(am)
        applyAudioRouting(speakerOn)
    }

    private fun registerAudioRouteCallbacks(am: AudioManager) {
        if (audioDeviceCallback == null) {
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    if (!activeCallSession || addedDevices.isNullOrEmpty()) return
                    val headsetAdded = addedDevices.any { isExternalHeadsetDeviceType(it.type) }
                    if (headsetAdded) {
                        _state.update { it.copy(isSpeakerOn = false) }
                        applyAudioRouting(speakerOn = false)
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    if (!activeCallSession || removedDevices.isNullOrEmpty()) return
                    val headsetRemoved = removedDevices.any { isExternalHeadsetDeviceType(it.type) }
                    if (headsetRemoved) {
                        applyAudioRouting(speakerOn = _state.value.isSpeakerOn)
                    }
                }
            }
            runCatching {
                am.registerAudioDeviceCallback(callback, null)
                audioDeviceCallback = callback
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && scoStateReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (!activeCallSession || intent?.action != AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) return
                    val scoState = intent.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
                    )
                    if (scoState == AudioManager.SCO_AUDIO_STATE_DISCONNECTED && legacyBtScoStarted) {
                        legacyBtScoStarted = false
                        @Suppress("DEPRECATION")
                        runCatching { audioManager?.isBluetoothScoOn = false }
                        applyAudioRouting(speakerOn = _state.value.isSpeakerOn)
                    }
                }
            }
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    receiver,
                    IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                scoStateReceiver = receiver
            }
        }
    }

    private fun unregisterAudioRouteCallbacks(am: AudioManager?) {
        val cb = audioDeviceCallback
        audioDeviceCallback = null
        if (cb != null && am != null) {
            runCatching { am.unregisterAudioDeviceCallback(cb) }
        }
        val receiver = scoStateReceiver
        scoStateReceiver = null
        if (receiver != null) {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    private fun applyAudioRouting(speakerOn: Boolean) {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = am.availableCommunicationDevices
                val preferred = if (speakerOn) {
                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                } else {
                    devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_HEARING_AID
                    } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
                if (preferred != null) {
                    am.setCommunicationDevice(preferred)
                } else {
                    am.clearCommunicationDevice()
                }
            } else {
                val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
                val hasBtSco = outputs.any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                }
                @Suppress("DEPRECATION")
                if (!speakerOn && hasBtSco) {
                    am.isSpeakerphoneOn = false
                    runCatching {
                        am.startBluetoothSco()
                        am.isBluetoothScoOn = true
                        legacyBtScoStarted = true
                    }
                } else {
                    if (legacyBtScoStarted) {
                        runCatching {
                            am.isBluetoothScoOn = false
                            am.stopBluetoothSco()
                        }
                        legacyBtScoStarted = false
                    }
                    am.isSpeakerphoneOn = speakerOn
                }
            }
        }
    }

    private fun restoreAudioMode() {
        val am = audioManager
        unregisterAudioRouteCallbacks(am)
        if (am == null) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                if (legacyBtScoStarted) {
                    runCatching {
                        am.isBluetoothScoOn = false
                        am.stopBluetoothSco()
                    }
                    legacyBtScoStarted = false
                }
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = previousAudioMode
        }
        abandonCallAudioFocus()
    }

    private suspend fun submitUtterance(pcmBytes: ByteArray, fromPtt: Boolean, epoch: Long) {
        if (epoch != captureEpoch.get() || !audioAvailable() || _state.value.isMuted || !hasMic()) return
        if (pcmBytes.size < MIN_UTTERANCE_BYTES) {
            if (fromPtt) {
                _state.update { it.copy(statusText = "按住时间太短，请稍多说几个字") }
            }
            return
        }
        if (fromPtt) stopActivePlaybackOnIo()
        touchActivity()
        streamingReplyBuffer.clear()
        _state.update {
            it.copy(
                lastErrorMessage = null,
                lastErrorCode = null,
                statusText = "正在识别语音…",
            )
        }
        val id = java.util.UUID.randomUUID().toString()
        rememberUtterance(id)
        val sent = togetherSocketClient.sendPcmAudioChunk(
            utteranceId = id,
            pcmBytes = pcmBytes,
            sampleRate = CAPTURE_SAMPLE_RATE,
            frameJpegBytes = latestCameraFrameJpeg,
        )
        if (!sent) {
            outgoingUtterances.remove(id)
            _state.update {
                it.copy(
                    lastErrorMessage = "语音发送失败，请检查通话网络连接",
                    lastErrorCode = "ws_send_failed",
                    statusText = "语音发送失败，请检查网络连接",
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicrophoneCaptureOnIo() = synchronized(captureStartLock) {
        val state = _state.value
        if (!audioAvailable() || state.isMuted || recordJob?.isActive == true ||
            (state.talkMode == CallTalkMode.PUSH_TO_TALK && !state.isPttPressed)
        ) return
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            _state.update {
                it.copy(
                    lastErrorMessage = "未获得麦克风权限，暂时无法语音输入",
                    lastErrorCode = "mic_permission_denied",
                )
            }
            return
        }

        val previous = recordJob
        val epoch = captureEpoch.get()
        recordJob = ioScope.launch {
            previous?.join()
            if (epoch != captureEpoch.get() || !audioAvailable()) return@launch
            val minBuf = AudioRecord.getMinBufferSize(
                CAPTURE_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(3200)

            val recorder = createInitializedRecorder(minBuf * 2)
            if (recorder == null) {
                cancelPtt()
                _state.update {
                    it.copy(
                        lastErrorMessage = "麦克风启动失败，请关闭其他占用录音的应用后重试",
                        lastErrorCode = "mic_init_failed",
                    )
                }
                return@launch
            }

            val accepted = synchronized(audioRecordLock) {
                if (!activeCallSession || !isActive) {
                    false
                } else {
                    audioRecord = recorder
                    true
                }
            }
            if (!accepted) {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                return@launch
            }

            try {
                attachHardwareAudioEffects(recorder.audioSessionId)

                val frameSizeShorts = CAPTURE_SAMPLE_RATE / 25 // 40ms frames
                val shortBuffer = ShortArray(frameSizeShorts)
                val byteBuffer = ByteArray(frameSizeShorts * 2)
                val utteranceBuffer = ByteArrayOutputStream(32_768)
                val preRollFrames = ArrayDeque<ByteArray>(PRE_ROLL_FRAMES + 1)
                var inSpeech = false
                var trailingSilenceFrames = 0
                var bargeInFrames = 0
                var consecutiveReadErrors = 0

                suspend fun flushUtteranceIfReady() {
                    val pcmBytes = utteranceBuffer.toByteArray()
                    utteranceBuffer.reset()
                    preRollFrames.clear()
                    inSpeech = false
                    trailingSilenceFrames = 0
                    submitUtterance(pcmBytes, fromPtt = false, epoch)
                }

                while (isActive && audioAvailable() && epoch == captureEpoch.get()) {
                    val readCount = runCatching { recorder.read(shortBuffer, 0, shortBuffer.size) }
                        .getOrDefault(AudioRecord.ERROR_INVALID_OPERATION)
                    if (readCount < 0) {
                        consecutiveReadErrors++
                        val fatal = readCount == AudioRecord.ERROR_DEAD_OBJECT ||
                            readCount == AudioRecord.ERROR_INVALID_OPERATION ||
                            consecutiveReadErrors >= MAX_CONSECUTIVE_READ_ERRORS
                        if (fatal) {
                            if (activeCallSession) {
                                _state.update {
                                    it.copy(
                                        inputLevel = 0f,
                                        isUserSpeaking = false,
                                        lastErrorMessage = "麦克风采集已中断（可能被其他应用占用），请点击重试",
                                        lastErrorCode = "mic_read_error",
                                    )
                                }
                            }
                            break
                        }
                        delay(40L)
                        continue
                    }
                    if (readCount == 0) {
                        delay(20L)
                        continue
                    }
                    consecutiveReadErrors = 0

                    if (!isActive || epoch != captureEpoch.get()) break
                    val currentState = _state.value
                    if (currentState.isMuted || audioFocusPaused) {
                        if (inSpeech) {
                            utteranceBuffer.reset()
                            inSpeech = false
                            trailingSilenceFrames = 0
                        }
                        preRollFrames.clear()
                        bargeInFrames = 0
                        _state.update { it.copy(inputLevel = 0f, isUserSpeaking = false) }
                        continue
                    }

                    val rms = computeNormalizedRms(shortBuffer, readCount)

                    if (currentState.talkMode == CallTalkMode.PUSH_TO_TALK) {
                        if (!currentState.isPttPressed) break
                        val full = heldSpeech.append(encodeShortsLeCopy(shortBuffer, readCount))
                        if (!isActive || epoch != captureEpoch.get()) break
                        _state.update { it.copy(inputLevel = rms, isUserSpeaking = !full, isPttFull = full) }
                        if (full) break
                        continue
                    }

                    val speakingThreshold = if (currentState.isCompanionSpeaking) BARGE_IN_RMS_THRESHOLD else VAD_RMS_THRESHOLD
                    val speaking = rms >= speakingThreshold
                    if (currentState.isCompanionSpeaking) {
                        if (speaking) {
                            bargeInFrames++
                            if (bargeInFrames >= BARGE_IN_CONSECUTIVE_FRAMES) {
                                bargeInFrames = 0
                                interruptCompanionAudio()
                            }
                        } else {
                            bargeInFrames = 0
                        }
                    } else {
                        bargeInFrames = 0
                    }

                    _state.update { it.copy(inputLevel = rms, isUserSpeaking = speaking || inSpeech) }

                    if (speaking || inSpeech) {
                        if (speaking && !inSpeech) {
                            inSpeech = true
                            touchActivity()
                            _state.update { it.copy(lastErrorMessage = null, lastErrorCode = null) }
                            while (preRollFrames.isNotEmpty()) {
                                utteranceBuffer.write(preRollFrames.removeFirst())
                            }
                            togetherSocketClient.sendCallActivity()
                        }
                        appendShortsLe(shortBuffer, readCount, byteBuffer, utteranceBuffer)
                        if (speaking) {
                            trailingSilenceFrames = 0
                        } else {
                            trailingSilenceFrames++
                        }

                        val reachedHangTimeout = trailingSilenceFrames >= SILENCE_HANG_FRAMES
                        val reachedMaxDuration = utteranceBuffer.size() >= MAX_UTTERANCE_BYTES
                        if (reachedHangTimeout || reachedMaxDuration) {
                            flushUtteranceIfReady()
                        }
                    } else {
                        val frameCopy = encodeShortsLeCopy(shortBuffer, readCount)
                        if (preRollFrames.size >= PRE_ROLL_FRAMES) {
                            preRollFrames.removeFirst()
                        }
                        preRollFrames.addLast(frameCopy)
                    }
                }
            } finally {
                releaseAudioEffects()
                synchronized(audioRecordLock) {
                    if (audioRecord === recorder) {
                        audioRecord = null
                    }
                    runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createInitializedRecorder(bufferSizeBytes: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC,
        )
        for (source in sources) {
            val candidate = runCatching {
                AudioRecord(
                    source,
                    CAPTURE_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes,
                )
            }.getOrNull() ?: continue

            if (candidate.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { candidate.release() }
                continue
            }
            val started = runCatching { candidate.startRecording() }.isSuccess
            if (started) {
                return candidate
            }
            runCatching { candidate.release() }
        }
        return null
    }

    private fun encodeShortsLeCopy(shortBuffer: ShortArray, readCount: Int): ByteArray {
        val out = ByteArray(readCount * 2)
        var byteIdx = 0
        for (i in 0 until readCount) {
            val s = shortBuffer[i].toInt()
            out[byteIdx++] = (s and 0xFF).toByte()
            out[byteIdx++] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun appendShortsLe(
        shortBuffer: ShortArray,
        readCount: Int,
        byteBuffer: ByteArray,
        target: ByteArrayOutputStream,
    ) {
        var byteIdx = 0
        for (i in 0 until readCount) {
            val s = shortBuffer[i].toInt()
            byteBuffer[byteIdx++] = (s and 0xFF).toByte()
            byteBuffer[byteIdx++] = ((s ushr 8) and 0xFF).toByte()
        }
        target.write(byteBuffer, 0, readCount * 2)
    }

    private fun attachHardwareAudioEffects(audioSessionId: Int) {
        releaseAudioEffects()
        var aecEnabled = false
        var nsEnabled = false

        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching {
                AcousticEchoCanceler.create(audioSessionId)?.apply {
                    enabled = true
                    aecEnabled = enabled
                }
            }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = runCatching {
                NoiseSuppressor.create(audioSessionId)?.apply {
                    enabled = true
                    nsEnabled = enabled
                }
            }.getOrNull()
        }
        _state.update {
            it.copy(
                isAecActive = aecEnabled,
                isNoiseSuppressorActive = nsEnabled,
            )
        }
    }

    private fun releaseAudioEffects() {
        runCatching { aec?.release() }
        aec = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
    }

    internal suspend fun handleIncomingFrameOnIo(frame: TogetherSocketFrame) = withContext(Dispatchers.IO) {
        when (frame) {
            is TogetherSocketFrame.Ready -> {
                idleSecondsThreshold = frame.callIdleSeconds.coerceIn(30, 600)
                touchActivity()
                memberId = frame.memberId
                roomSpeechEnabled = frame.callTtsEnabled
                val serverLang = CallTtsLanguage.fromWire(frame.callTtsLanguage)
                val targetLang = if (frame.memberRole == "owner") desiredTtsLanguage else serverLang
                _state.update {
                    it.copy(
                        isRoomOwner = frame.memberRole == "owner",
                        isCompanionTtsEnabled = localSpeechEnabled && roomSpeechEnabled,
                        callTtsLanguage = targetLang,
                        effectiveTtsLanguage = if (targetLang == serverLang) {
                            frame.effectiveTtsLanguage
                        } else if (targetLang == CallTtsLanguage.FOLLOW_PLUGIN) {
                            frame.pluginTtsLanguage.ifBlank { frame.effectiveTtsLanguage }
                        } else {
                            targetLang.wireValue
                        },
                        pluginTtsLanguage = frame.pluginTtsLanguage,
                        reconnectingInSeconds = null,
                        statusText = "",
                        lastErrorMessage = null,
                        lastErrorCode = null,
                    )
                }
                togetherSocketClient.sendCallState(active = true)
                if (togetherSocketClient.isOwner && targetLang != serverLang) {
                    togetherSocketClient.sendSetCallTtsLanguage(targetLang.wireValue)
                }
            }

            is TogetherSocketFrame.CallTtsChanged -> {
                roomSpeechEnabled = frame.enabled
                _state.update { it.copy(isCompanionTtsEnabled = frame.enabled && localSpeechEnabled) }
                if (!frame.enabled) {
                    stopActivePlaybackOnIo()
                }
            }

            is TogetherSocketFrame.CallTtsLanguageChanged -> {
                val parsed = CallTtsLanguage.fromWire(frame.language)
                desiredTtsLanguage = parsed
                _state.update {
                    it.copy(
                        callTtsLanguage = parsed,
                        effectiveTtsLanguage = frame.effectiveLanguage.ifBlank { it.effectiveTtsLanguage },
                        pluginTtsLanguage = frame.pluginLanguage.ifBlank { it.pluginTtsLanguage },
                    )
                }
            }

            is TogetherSocketFrame.ErrorNotice -> {
                val friendly = formatVoiceErrorNotice(frame.message, frame.code)
                _state.update {
                    it.copy(
                        lastErrorMessage = friendly,
                        lastErrorCode = frame.code,
                        statusText = friendly,
                    )
                }
            }

            is TogetherSocketFrame.StopAudio -> {
                stopActivePlaybackOnIo()
            }

            is TogetherSocketFrame.StatusUpdate -> {
                if (frame.text.isNotBlank()) {
                    _state.update { it.copy(statusText = frame.text) }
                }
            }

            is TogetherSocketFrame.SpeakingState -> {
                touchActivity()
                _state.update {
                    it.copy(
                        isCompanionSpeaking = frame.companionSpeaking,
                        outputLevel = if (frame.companionSpeaking) 0.55f else 0f,
                    )
                }
            }

            is TogetherSocketFrame.Transcript -> {
                touchActivity()
                if (frame.fromCompanion) {
                    if (frame.isDelta) {
                        streamingReplyBuffer.append(frame.text)
                        val partial = TogetherTextSanitizer.cleanStreamBuffer(streamingReplyBuffer.toString())
                        if (partial.isNotBlank()) {
                            _state.update {
                                it.copy(
                                    lastCompanionReply = partial,
                                    lastErrorMessage = null,
                                    lastErrorCode = null,
                                )
                            }
                        }
                    } else {
                        streamingReplyBuffer.clear()
                        val clean = TogetherTextSanitizer.cleanForDisplay(frame.text)
                        if (clean.isNotBlank()) {
                            val mergedText = appendTranscriptEntry(
                                fromCompanion = true,
                                text = clean,
                                streamTurnId = frame.streamTurnId,
                                replaceStreamBubble = frame.replaceStreamBubble,
                            )
                            _state.update {
                                it.copy(
                                    lastCompanionReply = mergedText.ifBlank { clean },
                                    lastErrorMessage = null,
                                    lastErrorCode = null,
                                )
                            }
                        }
                    }
                } else {
                    streamingReplyBuffer.clear()
                    val clean = TogetherTextSanitizer.cleanForDisplay(frame.text)
                    if (clean.isNotBlank()) {
                        val own = (memberId.isNotBlank() && frame.memberId == memberId) ||
                            (frame.utteranceId.isNotBlank() && frame.utteranceId in outgoingUtterances)
                        val speaker = if (own) "你" else frame.speakerLabel.ifBlank { "房间成员" }
                        appendTranscriptEntry(false, clean, speaker, frame.utteranceId)
                        _state.update {
                            it.copy(
                                lastTranscript = clean,
                                lastErrorMessage = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                }
            }

            is TogetherSocketFrame.TtsFallback -> {
                touchActivity()
                val spoken = TogetherTextSanitizer.cleanForDisplay(frame.text.ifBlank { frame.displayText })
                val langCode = frame.language
                    .ifBlank { _state.value.effectiveTtsLanguage }
                    .ifBlank { _state.value.pluginTtsLanguage }
                if (audioAvailable() && _state.value.isCompanionTtsEnabled && spoken.isNotBlank()) {
                    stopActivePlaybackOnIo(replacingSpeech = true)
                    val epoch = playbackEpoch.get()
                    _state.update { it.copy(lastErrorMessage = null, lastErrorCode = null) }
                    localTtsPlayer.speak(
                        session = localSpeechSession,
                        text = spoken,
                        languageCode = langCode.takeIf { it.isNotBlank() },
                        onStart = {
                            _state.update {
                                if (epoch == playbackEpoch.get() && localSpeechSession.isActive()) {
                                    it.copy(isCompanionSpeaking = true, outputLevel = 0.55f)
                                } else it
                            }
                        },
                        onComplete = {
                            _state.update {
                                if (epoch == playbackEpoch.get()) it.copy(isCompanionSpeaking = false, outputLevel = 0f)
                                else it
                            }
                        },
                    )
                }
            }

            is TogetherSocketFrame.AudioChunk -> {
                touchActivity()
                val cleanDisplay = TogetherTextSanitizer.cleanForDisplay(frame.displayText)
                val hangupAfter = frame.afterPlaybackAction.equals("hangup", ignoreCase = true)
                if (!audioAvailable() || !_state.value.isCompanionTtsEnabled) {
                    _state.update { cur ->
                        cur.copy(
                            isCompanionSpeaking = false,
                            outputLevel = 0f,
                            lastCompanionReply = cleanDisplay.ifBlank { cur.lastCompanionReply },
                            remoteHangupRequested = cur.remoteHangupRequested || hangupAfter,
                        )
                    }
                    return@withContext
                }
                if (frame.isRawPcm) {
                    _state.update { cur ->
                        cur.copy(
                            isCompanionSpeaking = true,
                            outputLevel = 0.65f,
                            lastCompanionReply = cleanDisplay.ifBlank { cur.lastCompanionReply },
                            lastErrorMessage = null,
                            lastErrorCode = null,
                        )
                    }
                    playPcmChunkOnIo(frame.bytes, frame.sampleRate)
                } else {
                    if (cleanDisplay.isNotBlank()) {
                        _state.update { cur ->
                            cur.copy(
                                lastCompanionReply = cleanDisplay,
                                lastErrorMessage = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                    localTtsPlayer.stop(localSpeechSession)
                    encodedAudioQueue.enqueue(
                        QueuedAudioClip(
                            bytes = frame.bytes,
                            mimeType = frame.mimeType,
                            streamTurnId = frame.streamTurnId,
                            seq = frame.seq,
                            hangupAfterPlayback = hangupAfter,
                        ),
                    )
                }
            }

            is TogetherSocketFrame.AfterPlaybackAction -> {
                if (frame.action.equals("hangup", ignoreCase = true)) {
                    val triggerImmediately = encodedAudioQueue.requestHangupAfterPlayback(frame.streamTurnId)
                    if (triggerImmediately) {
                        _state.update { it.copy(remoteHangupRequested = true) }
                    }
                }
            }

            is TogetherSocketFrame.CompanionComment -> {
                touchActivity()
                streamingReplyBuffer.clear()
                val clean = TogetherTextSanitizer.cleanForDisplay(frame.text)
                if (clean.isNotBlank()) {
                    val alreadyRecorded = _state.value.transcriptHistory.lastOrNull()?.let { last ->
                        last.fromCompanion && (last.text == clean || last.text.endsWith(clean))
                    } == true
                    if (!alreadyRecorded) {
                        appendTranscriptEntry(fromCompanion = true, text = clean)
                    }
                    _state.update {
                        it.copy(
                            lastCompanionReply = if (alreadyRecorded) it.lastCompanionReply.ifBlank { clean } else clean,
                            lastErrorMessage = null,
                            lastErrorCode = null,
                        )
                    }
                }
            }

            else -> Unit
        }
    }

    private fun formatVoiceErrorNotice(rawMessage: String, code: String?): String {
        val clean = rawMessage.trim()
        return when (code?.trim()?.lowercase()) {
            "stt_unavailable" -> clean.ifBlank { "语音识别服务暂不可用，请在电脑端检查 STT 配置或改用下方文字发送" }
            "stt_empty" -> clean.ifBlank { "刚才没听清你说的话，请靠近麦克风再试一次" }
            "stt_failed" -> clean.ifBlank { "语音识别暂时失败，请再说一次或改用文字发送" }
            else -> clean.ifBlank { "语音通话出现异常，请稍后重试" }
        }
    }

    private fun appendTranscriptEntry(
        fromCompanion: Boolean,
        text: String,
        speaker: String = "",
        utteranceId: String = "",
        streamTurnId: String = "",
        replaceStreamBubble: Boolean = false,
    ): String {
        val clean = text.trim()
        if (clean.isEmpty()) return ""
        var resolvedDisplay = clean
        _state.update { cur ->
            if (utteranceId.isNotBlank() && cur.transcriptHistory.any { it.utteranceId == utteranceId }) {
                return@update cur
            }
            if (fromCompanion && streamTurnId.isNotBlank()) {
                val existingIdx = cur.transcriptHistory.indexOfLast {
                    it.fromCompanion && it.streamTurnId == streamTurnId
                }
                if (existingIdx >= 0) {
                    val existing = cur.transcriptHistory[existingIdx]
                    val merged = if (replaceStreamBubble) {
                        clean
                    } else if (existing.text.endsWith(clean)) {
                        existing.text
                    } else {
                        "${existing.text}$clean"
                    }
                    resolvedDisplay = merged
                    val updatedList = cur.transcriptHistory.toMutableList()
                    updatedList[existingIdx] = existing.copy(text = merged)
                    return@update cur.copy(transcriptHistory = updatedList)
                }
            }
            val next = (cur.transcriptHistory + CallTranscriptEntry(
                id = transcriptIdSeq.getAndIncrement(),
                fromCompanion = fromCompanion,
                text = clean,
                speakerLabel = speaker,
                utteranceId = utteranceId,
                streamTurnId = streamTurnId,
            )).takeLast(MAX_TRANSCRIPT_HISTORY)
            cur.copy(transcriptHistory = next)
        }
        return resolvedDisplay
    }

    private fun stopActivePlaybackOnIo(replacingSpeech: Boolean = false) {
        encodedAudioQueue.stopAll()
        if (!replacingSpeech) localTtsPlayer.stop(localSpeechSession)
        // The old completion is now stale, so barge-in and backgrounding must reset the UI here.
        _state.update { it.copy(isCompanionSpeaking = false, outputLevel = 0f) }
        synchronized(playbackLock) {
            runCatching {
                audioTrack?.let { track ->
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.pause()
                        track.flush()
                    }
                }
            }
        }
    }

    private fun abortActiveMediaPlayerLocked() = synchronized(playbackLock) {
        if (activeMediaEpoch >= playbackEpoch.get()) {
            return@synchronized
        }
        val done = activeMediaDoneSignal
        activeMediaDoneSignal = null
        val player = activeMediaPlayer
        activeMediaPlayer = null
        activeMediaEpoch = -1L
        if (player != null) {
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
        val tmp = activeMediaTempFile
        activeMediaTempFile = null
        if (tmp != null) {
            runCatching { tmp.delete() }
        }
        done.completeQuietly()
    }

    private fun playPcmChunkOnIo(pcmBytes: ByteArray, sampleRate: Int) {
        synchronized(playbackLock) {
            val track = ensureAudioTrackLocked(sampleRate) ?: return
            runCatching {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    track.play()
                }
                track.write(pcmBytes, 0, pcmBytes.size)
            }
        }
    }

    internal fun ensureAudioTrackForTest(sampleRate: Int): Int = synchronized(playbackLock) {
        if (audioTrackSampleRate != sampleRate && audioTrack != null) {
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.release()
            }
            audioTrack = null
            audioTrackSampleRate = 0
        }
        audioTrackSampleRate = sampleRate
        audioTrackSampleRate
    }

    private fun ensureAudioTrackLocked(sampleRate: Int): AudioTrack? {
        val safeSampleRate = sampleRate.coerceIn(8_000, 96_000)
        val existing = audioTrack
        if (existing != null &&
            existing.state == AudioTrack.STATE_INITIALIZED &&
            audioTrackSampleRate == safeSampleRate
        ) {
            return existing
        }
        if (existing != null) {
            runCatching {
                if (existing.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    existing.pause()
                    existing.flush()
                }
                existing.release()
            }
            audioTrack = null
            audioTrackSampleRate = 0
        }
        val minBuf = AudioTrack.getMinBufferSize(
            safeSampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val created = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(safeSampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()
        audioTrack = created
        if (created != null) {
            audioTrackSampleRate = safeSampleRate
        }
        return created
    }

    private suspend fun playEncodedAudioClipSuspend(
        clip: QueuedAudioClip,
        epoch: Long,
    ) {
        val ext = when {
            clip.mimeType.contains("ogg", ignoreCase = true) -> ".ogg"
            clip.mimeType.contains("wav", ignoreCase = true) -> ".wav"
            clip.mimeType.contains("mp4", ignoreCase = true) || clip.mimeType.contains("m4a", ignoreCase = true) -> ".m4a"
            else -> ".mp3"
        }
        val tmpFile = File(context.cacheDir, "reply-$epoch-${audioTempFileSeq.getAndIncrement()}$ext")
        val done = CompletableDeferred<Unit>()
        var createdPlayer: MediaPlayer? = null
        try {
            tmpFile.writeBytes(clip.bytes)
            val started = synchronized(playbackLock) {
                if (epoch != playbackEpoch.get() || !audioAvailable() || !localSpeechEnabled) {
                    false
                } else {
                    val player = MediaPlayer()
                    createdPlayer = player
                    activeMediaPlayer = player
                    activeMediaTempFile = tmpFile
                    activeMediaDoneSignal = done
                    activeMediaEpoch = epoch
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    player.setDataSource(tmpFile.absolutePath)
                    player.setOnCompletionListener { mp ->
                        releaseMediaPlayerIfCurrent(mp, tmpFile, done)
                    }
                    player.setOnErrorListener { mp, _, _ ->
                        releaseMediaPlayerIfCurrent(mp, tmpFile, done)
                        true
                    }
                    player.prepare()
                    if (epoch != playbackEpoch.get() || activeMediaPlayer !== player || !audioAvailable() || !localSpeechEnabled) {
                        false
                    } else {
                        player.start()
                        true
                    }
                }
            }
            if (!started) return
            done.await()
        } finally {
            releaseMediaPlayerIfCurrent(createdPlayer, tmpFile, done)
        }
    }

    private fun releaseMediaPlayerIfCurrent(
        player: MediaPlayer?,
        tmpFile: File,
        done: CompletableDeferred<Unit>,
    ) = synchronized(playbackLock) {
        if (player != null && activeMediaPlayer === player) {
            activeMediaPlayer = null
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
        if (activeMediaTempFile === tmpFile) activeMediaTempFile = null
        if (activeMediaDoneSignal === done) activeMediaDoneSignal = null
        runCatching { tmpFile.delete() }
        done.completeQuietly()
    }

    private fun computeNormalizedRms(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sumSquares = 0.0
        for (i in 0 until count) {
            val norm = samples[i] / 32768.0
            sumSquares += norm * norm
        }
        return (sqrt(sumSquares / count).toFloat() * 3.5f).coerceIn(0f, 1f)
    }

    companion object {
        private const val CAPTURE_SAMPLE_RATE = 16000
        private const val VAD_RMS_THRESHOLD = 0.032f
        private const val BARGE_IN_RMS_THRESHOLD = 0.095f
        private const val BARGE_IN_CONSECUTIVE_FRAMES = 3 // ~120ms sustained user voice triggers barge-in
        private const val PRE_ROLL_FRAMES = 5 // ~200ms onset pre-roll so initial syllables are not clipped
        private const val SILENCE_HANG_FRAMES = 22 // ~880ms trailing silence
        private const val MIN_UTTERANCE_BYTES = 16000 * 2 / 4 // >= 250ms audio
        private const val MAX_UTTERANCE_BYTES = 16000 * 2 * 18 // 18s cap per utterance
        private const val MAX_CONSECUTIVE_READ_ERRORS = 5
        private const val DEFAULT_IDLE_SECONDS = 120
        private const val MAX_TRANSCRIPT_HISTORY = 100
        internal const val MAX_RECONNECT_ATTEMPTS = 6
        internal const val MAX_RECONNECT_ELAPSED_MS = 90_000L
        private val RECONNECT_BACKOFF_SECONDS = intArrayOf(2, 4, 8, 15)
        private val UNRECOVERABLE_HTTP_CODES = setOf(401, 403, 404, 410)
        private val UNRECOVERABLE_MESSAGE_MARKERS = listOf(
            "配对已变化",
            "登录状态已变化",
            "房间票据已失效",
            "房间拒绝了连接",
            "尚未建立房间连接",
            "请重新进入房间",
            "HTTP 401",
            "HTTP 403",
            "HTTP 404",
            "HTTP 410",
        )

        internal fun isUnrecoverableReconnectFailure(error: Throwable?, reason: String?): Boolean {
            if (error is TogetherHandshakeHttpException && error.httpCode in UNRECOVERABLE_HTTP_CODES) {
                return true
            }
            val combined = listOfNotNull(error?.message, reason).joinToString(" ")
            return UNRECOVERABLE_MESSAGE_MARKERS.any { combined.contains(it, ignoreCase = true) }
        }

        internal fun isExternalHeadsetDeviceType(type: Int): Boolean =
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                type == AudioDeviceInfo.TYPE_HEARING_AID

        /**
         * Pure JVM-testable headset-aware default speaker routing policy:
         * respects wired/USB/Bluetooth headsets instead of forcing speakerphone on call connect.
         */
        fun resolveInitialSpeakerState(connectedOutputDeviceTypes: Collection<Int>): Boolean {
            val hasExternalHeadset = connectedOutputDeviceTypes.any(::isExternalHeadsetDeviceType)
            return !hasExternalHeadset
        }
    }
}
