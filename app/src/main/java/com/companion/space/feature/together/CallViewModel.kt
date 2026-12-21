package com.companion.space.feature.together

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.audio.TogetherMediaSessionBridge
import com.companion.space.core.model.CallAudioState
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CallTtsLanguage
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.NoOpTogetherMediaServiceController
import com.companion.space.core.model.TogetherMediaServiceController
import com.companion.space.core.model.TogetherMediaSessionKind
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class CallAudioLevels(
    val inputLevel: Float = 0f,
    val outputLevel: Float = 0f,
)

data class CallUiState(
    val roleName: String = "伙伴",
    val avatarUrl: String = "",
    val moodLabel: String = "",
    val audioState: CallAudioState = CallAudioState(),
    val isCameraEnabled: Boolean = false,
    val useFrontCamera: Boolean = true,
    val isRearTorchOn: Boolean = false,
    val isFrontScreenFlashOn: Boolean = false,
    val zoomRatio: Float = 1.0f,
    val isConnecting: Boolean = false,
    val entered: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val statusNote: String? = null,
    val backgroundVoiceFgsEnabled: Boolean = true,
    val isBackgroundKeepAliveActive: Boolean = false,
    val serviceHangupRequested: Boolean = false,
)

private data class CallLocalMeta(
    val isCameraEnabled: Boolean = false,
    val useFrontCamera: Boolean = true,
    val isRearTorchOn: Boolean = false,
    val isFrontScreenFlashOn: Boolean = false,
    val zoomRatio: Float = 1.0f,
    val isConnecting: Boolean = false,
    val entered: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val statusNote: String? = null,
    val isBackgroundKeepAliveActive: Boolean = false,
    val serviceHangupRequested: Boolean = false,
)

@HiltViewModel
class CallViewModel @Inject constructor(
    private val callSessionController: CallSessionController,
    private val togetherRepository: TogetherRepository,
    private val companionRepository: CompanionRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val liveUpdatesController: LiveUpdatesController,
    private val mediaServiceController: TogetherMediaServiceController = NoOpTogetherMediaServiceController,
) : ViewModel() {

    private val meta = MutableStateFlow(CallLocalMeta())
    private var started = false
    private var listenOnlySession = false
    private var isForegroundVisible = true
    private var registeredVoiceCallbacks: TogetherMediaSessionBridge.VoiceCallCallbacks? = null
    private var connectJob: Job? = null
    private var pendingWhisper: Job? = null
    private var cameraEpoch = 0L
    private var cameraReady = false
    private val hasHungUp = AtomicBoolean(false)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var elapsedTimerJob: Job? = null

    /**
     * High-frequency (25 Hz) mic/speaker RMS levels isolated from [uiState] so [CallScreen]
     * reads audio levels exclusively inside the Canvas draw phase with ZERO screen recompositions.
     */
    val audioLevels: StateFlow<CallAudioLevels> = callSessionController.state
        .map { CallAudioLevels(inputLevel = it.inputLevel, outputLevel = it.outputLevel) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = CallAudioLevels(),
        )

    private val discreteAudioState = callSessionController.state
        .map { it.copy(inputLevel = 0f, outputLevel = 0f) }
        .distinctUntilChanged()

    val uiState: StateFlow<CallUiState> = combine(
        discreteAudioState,
        companionRepository.presence,
        privacySettingsRepository.settings,
        meta,
    ) { audio: CallAudioState, presence: CompanionPresence, settings, local: CallLocalMeta ->
        val role = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
        val resolvedAvatar = settings.customAvatarPath.trim().ifBlank { presence.avatarUrl }
        CallUiState(
            roleName = role,
            avatarUrl = resolvedAvatar,
            moodLabel = presence.moodLabel,
            audioState = audio,
            isCameraEnabled = local.isCameraEnabled,
            useFrontCamera = local.useFrontCamera,
            isRearTorchOn = local.isRearTorchOn,
            isFrontScreenFlashOn = local.isFrontScreenFlashOn,
            zoomRatio = local.zoomRatio,
            isConnecting = local.isConnecting,
            entered = local.entered,
            elapsedSeconds = local.elapsedSeconds,
            statusNote = local.statusNote,
            backgroundVoiceFgsEnabled = settings.backgroundVoiceFgsEnabled,
            isBackgroundKeepAliveActive = local.isBackgroundKeepAliveActive,
            serviceHangupRequested = local.serviceHangupRequested,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CallUiState(),
    )

    init {
        elapsedTimerJob = viewModelScope.launch {
            while (!hasHungUp.get()) {
                delay(1000L)
                if (!hasHungUp.get() && callSessionController.state.value.isConnected) {
                    meta.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1L) }
                }
            }
        }

        // Non-UI lifecycle observer: handle server hangup, unrecoverable disconnect, and reconnect
        // notification subtitle updates even while the screen is locked or app is backgrounded.
        viewModelScope.launch {
            var lastReconnectingSubtitleShown = false
            callSessionController.state
                .map {
                    Triple(
                        it.remoteHangupRequested,
                        it.unrecoverableDisconnect,
                        it.reconnectingInSeconds != null,
                    )
                }
                .distinctUntilChanged()
                .collect { (remoteHangup, unrecoverable, isReconnecting) ->
                    if (remoteHangup && !hasHungUp.get()) {
                        meta.update { it.copy(statusNote = "本次通话已温柔结束") }
                        requestHangUpFromService()
                        return@collect
                    }
                    if (unrecoverable && !hasHungUp.get()) {
                        elapsedTimerJob?.cancel()
                        elapsedTimerJob = null
                        registeredVoiceCallbacks?.let { TogetherMediaSessionBridge.unregisterVoiceCall(it) }
                        registeredVoiceCallbacks = null
                        callSessionController.setBackgroundKeepAlive(enabled = false, externalFocusManaged = false)
                        mediaServiceController.stopSession(TogetherMediaSessionKind.VOICE_CALL)
                        liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_CALL_ID)
                        val note = callSessionController.state.value.lastErrorMessage
                            ?: "通话连接已中断，已自动结束后台保活"
                        meta.update {
                            it.copy(
                                isBackgroundKeepAliveActive = false,
                                statusNote = note,
                            )
                        }
                        return@collect
                    }
                    if (meta.value.isBackgroundKeepAliveActive && !hasHungUp.get()) {
                        if (isReconnecting) {
                            lastReconnectingSubtitleShown = true
                            mediaServiceController.updateVoiceCall(
                                roleName = uiState.value.roleName,
                                isMuted = callSessionController.state.value.isMuted,
                                statusSubtitle = "正在重连…",
                            )
                        } else if (lastReconnectingSubtitleShown && callSessionController.state.value.isConnected) {
                            lastReconnectingSubtitleShown = false
                            mediaServiceController.updateVoiceCall(
                                roleName = uiState.value.roleName,
                                isMuted = callSessionController.state.value.isMuted,
                                statusSubtitle = null,
                            )
                        }
                    }
                }
        }
    }

    fun startCallIfNeeded(initialRoomUrl: String?) {
        if (started || hasHungUp.get()) return
        started = true
        connectJob = viewModelScope.launch {
            meta.update { it.copy(isConnecting = true, statusNote = "正在连接通话房间…") }
            val roleName = uiState.value.roleName
            val roomUrl = if (!initialRoomUrl.isNullOrBlank()) {
                initialRoomUrl
            } else {
                when (val res = togetherRepository.createTogetherRoom("call")) {
                    is GatewayResult.Success -> res.data.resolvedUrl
                    is GatewayResult.Error -> {
                        started = false
                        meta.update {
                            it.copy(
                                isConnecting = false,
                                statusNote = res.message.ifBlank { "未能创建通话房间，请确认电脑端一起陪伴服务已运行" },
                            )
                        }
                        return@launch
                    }
                }
            }
            if (hasHungUp.get()) return@launch
            runCatching {
                check(roomUrl.isNotBlank()) { "通话地址尚未就绪，请稍后重试" }
                callSessionController.connect(roomUrl, roleName)
            }.onSuccess {
                if (hasHungUp.get()) return@launch
                hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                meta.update { it.copy(isConnecting = false, entered = true, statusNote = null) }
                val currentSettings = privacySettingsRepository.currentSettings()
                registerVoiceServiceCallbacks()
                val fgsActive = syncVoiceForegroundService(
                    roleName = roleName,
                    enabled = currentSettings.backgroundVoiceFgsEnabled,
                    isAppInForeground = isForegroundVisible,
                )
                if (!fgsActive && currentSettings.liveUpdatesEnabled && !hasHungUp.get()) {
                    liveUpdatesController.showActiveLiveUpdate(
                        id = LIVE_UPDATE_CALL_ID,
                        title = "正在与${roleName}通话",
                        subtitle = "全双工语音连线中 · 支持返回画中画",
                        progressPercent = null,
                        categoryTag = "call",
                    )
                }
            }.onFailure { err ->
                if (hasHungUp.get()) return@launch
                started = false
                meta.update {
                    it.copy(
                        isConnecting = false,
                        statusNote = err.message ?: "连接通话失败",
                    )
                }
            }
        }
    }

    fun toggleMute() {
        val next = !callSessionController.state.value.isMuted
        callSessionController.setMuted(next)
        if (meta.value.isBackgroundKeepAliveActive) {
            mediaServiceController.updateVoiceCall(
                roleName = uiState.value.roleName,
                isMuted = next,
            )
        }
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun toggleBackgroundVoiceKeepAlive() {
        if (hasHungUp.get()) return
        val next = !uiState.value.backgroundVoiceFgsEnabled
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(backgroundVoiceFgsEnabled = next) }
            if (meta.value.entered && !hasHungUp.get()) {
                val fgsActive = syncVoiceForegroundService(
                    roleName = uiState.value.roleName,
                    enabled = next,
                    isAppInForeground = isForegroundVisible,
                )
                if (fgsActive) {
                    liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_CALL_ID)
                } else if (privacySettingsRepository.currentSettings().liveUpdatesEnabled && !hasHungUp.get()) {
                    liveUpdatesController.showActiveLiveUpdate(
                        id = LIVE_UPDATE_CALL_ID,
                        title = "正在与${uiState.value.roleName}通话",
                        subtitle = "全双工语音连线中 · 支持返回画中画",
                        progressPercent = null,
                        categoryTag = "call",
                    )
                }
            }
        }
    }

    fun onMicPermissionGranted(roomUrl: String?) {
        if (hasHungUp.get()) return
        listenOnlySession = false
        if (!started) {
            startCallIfNeeded(roomUrl)
        } else {
            callSessionController.setMuted(false)
            callSessionController.retryMicrophoneCapture()
            if (meta.value.entered && uiState.value.backgroundVoiceFgsEnabled && isForegroundVisible) {
                syncVoiceForegroundService(
                    roleName = uiState.value.roleName,
                    enabled = true,
                    isAppInForeground = true,
                )
            }
        }
    }

    fun startListenOnlyCallIfNeeded(roomUrl: String?) {
        listenOnlySession = true
        callSessionController.setMuted(true)
        startCallIfNeeded(roomUrl)
    }

    fun toggleSpeaker() {
        val next = !callSessionController.state.value.isSpeakerOn
        callSessionController.setSpeaker(next)
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun refreshAudioRouting() {
        val currentSpeaker = callSessionController.state.value.isSpeakerOn
        callSessionController.setSpeaker(currentSpeaker)
    }

    fun setTalkMode(mode: CallTalkMode) {
        callSessionController.setTalkMode(mode)
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun cancelPtt() = callSessionController.cancelPtt()

    fun onVisibilityChanged(visible: Boolean, micAllowed: Boolean) {
        if (hasHungUp.get()) return
        isForegroundVisible = visible
        if (!visible) {
            if (meta.value.isCameraEnabled) setCameraEnabled(false)
            if (meta.value.isConnecting) {
                connectJob?.cancel()
                started = false
                meta.update { it.copy(isConnecting = false, statusNote = "已停止连接，可重新拨号") }
                viewModelScope.launch { callSessionController.disconnect() }
            }
        } else {
            if (!micAllowed && started && !listenOnlySession) {
                callSessionController.setMuted(true)
            }
            if (started && meta.value.entered) {
                val keepAlivePref = uiState.value.backgroundVoiceFgsEnabled
                if (keepAlivePref && !meta.value.isBackgroundKeepAliveActive) {
                    syncVoiceForegroundService(
                        roleName = uiState.value.roleName,
                        enabled = true,
                        isAppInForeground = true,
                    )
                } else if (!keepAlivePref && meta.value.isBackgroundKeepAliveActive) {
                    syncVoiceForegroundService(
                        roleName = uiState.value.roleName,
                        enabled = false,
                        isAppInForeground = true,
                    )
                }
            }
        }
        callSessionController.setCallVisible(visible)
    }

    private fun registerVoiceServiceCallbacks() {
        registeredVoiceCallbacks?.let { TogetherMediaSessionBridge.unregisterVoiceCall(it) }
        val callbacks = TogetherMediaSessionBridge.VoiceCallCallbacks(
            onToggleMute = {
                if (!hasHungUp.get()) toggleMute()
            },
            onHangUp = {
                requestHangUpFromService()
            },
            onAudioFocusChanged = { paused ->
                if (!hasHungUp.get()) {
                    callSessionController.onExternalAudioFocusChanged(paused)
                }
            },
        )
        registeredVoiceCallbacks = callbacks
        TogetherMediaSessionBridge.registerVoiceCall(callbacks)
    }

    private fun syncVoiceForegroundService(
        roleName: String,
        enabled: Boolean,
        isAppInForeground: Boolean,
    ): Boolean {
        if (!enabled || !meta.value.entered || hasHungUp.get()) {
            callSessionController.setBackgroundKeepAlive(enabled = false, externalFocusManaged = false)
            mediaServiceController.stopSession(TogetherMediaSessionKind.VOICE_CALL)
            meta.update { it.copy(isBackgroundKeepAliveActive = false) }
            return false
        }
        val startedFgs = mediaServiceController.startVoiceCall(
            roleName = roleName,
            isMuted = callSessionController.state.value.isMuted,
            listenOnly = listenOnlySession,
            isAppInForeground = isAppInForeground,
        )
        callSessionController.setBackgroundKeepAlive(
            enabled = startedFgs,
            externalFocusManaged = startedFgs,
        )
        meta.update { it.copy(isBackgroundKeepAliveActive = startedFgs) }
        return startedFgs
    }

    internal fun requestHangUpFromService() {
        meta.update { it.copy(serviceHangupRequested = true, isBackgroundKeepAliveActive = false) }
        hangUp(onFinished = {})
    }

    fun setPttPressed(pressed: Boolean) {
        callSessionController.setPttPressed(pressed)
        if (pressed) {
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun toggleCompanionTts() {
        val next = !callSessionController.state.value.isCompanionTtsEnabled
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            runCatching { callSessionController.setCompanionTtsEnabled(next) }
        }
    }

    fun setCallTtsLanguage(language: CallTtsLanguage) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            runCatching { callSessionController.setCallTtsLanguage(language) }
        }
    }

    fun dismissErrorNotice() {
        callSessionController.clearErrorNotice()
    }

    fun interruptCompanionVoice() {
        callSessionController.interruptCompanionAudio()
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun reconnectNow() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            runCatching { callSessionController.reconnectNow() }
        }
    }

    fun setCameraEnabled(enabled: Boolean) {
        if (hasHungUp.get() || (enabled && !callSessionController.state.value.isConnected)) return
        resetCameraFrame()
        meta.update {
            it.copy(
                isCameraEnabled = enabled,
                isRearTorchOn = if (enabled) it.isRearTorchOn else false,
                isFrontScreenFlashOn = if (enabled) it.isFrontScreenFlashOn else false,
                zoomRatio = if (enabled) it.zoomRatio else 1.0f,
            )
        }
        hapticEngine.perform(HapticEmotion.TAB_TICK)

    }

    private fun resetCameraFrame() {
        cameraEpoch++
        cameraReady = false
        callSessionController.updateLatestCameraFrame(null)
        viewModelScope.launch { callSessionController.setCameraActive(false) }
    }

    fun flipCamera() {
        resetCameraFrame()
        meta.update {
            it.copy(
                useFrontCamera = !it.useFrontCamera,
                isRearTorchOn = false,
                isFrontScreenFlashOn = false,
                zoomRatio = 1.0f,
            )
        }
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun toggleRearTorch() {
        if (meta.value.useFrontCamera) return
        meta.update { it.copy(isRearTorchOn = !it.isRearTorchOn) }
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun toggleFrontScreenFlash() {
        if (!meta.value.useFrontCamera) return
        meta.update { it.copy(isFrontScreenFlashOn = !it.isFrontScreenFlashOn) }
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun updateZoomRatio(ratio: Float) {
        meta.update { it.copy(zoomRatio = ratio.coerceIn(1.0f, 8.0f)) }
    }

    fun onCameraFrame(jpegBytes: ByteArray, periodic: Boolean) {
        if (!meta.value.isCameraEnabled || !callSessionController.state.value.isConnected || hasHungUp.get()) return
        val epoch = cameraEpoch
        callSessionController.updateLatestCameraFrame(jpegBytes)
        viewModelScope.launch {
            if (!cameraReady) {
                cameraReady = true
                callSessionController.setCameraActive(true)
            }
            if (epoch == cameraEpoch && periodic) callSessionController.sendVideoFrame(jpegBytes)
        }
    }

    fun onCameraFailed() {
        setCameraEnabled(false)
        meta.update { it.copy(statusNote = "暂时无法使用摄像头，语音和文字仍可用") }
    }

    fun sendWhisper(text: String, onSent: () -> Unit = {}) {
        val clean = text.trim()
        if (clean.isBlank() || pendingWhisper?.isActive == true || hasHungUp.get()) return
        pendingWhisper = viewModelScope.launch {
            runCatching { callSessionController.sendTextPrompt(clean) }.onSuccess {
                if (hasHungUp.get()) return@launch
                hapticEngine.perform(HapticEmotion.TAB_TICK)
                meta.update { it.copy(statusNote = null) }
                onSent()
            }.onFailure {
                meta.update { it.copy(statusNote = "文字未发出，请检查连接后重试") }
            }
        }
    }

    fun hangUp(onFinished: () -> Unit) {
        if (!hasHungUp.compareAndSet(false, true)) return
        connectJob?.cancel()
        pendingWhisper?.cancel()
        elapsedTimerJob?.cancel()
        elapsedTimerJob = null
        registeredVoiceCallbacks?.let { TogetherMediaSessionBridge.unregisterVoiceCall(it) }
        registeredVoiceCallbacks = null
        callSessionController.setBackgroundKeepAlive(enabled = false, externalFocusManaged = false)
        mediaServiceController.stopSession(TogetherMediaSessionKind.VOICE_CALL)
        meta.update { it.copy(isBackgroundKeepAliveActive = false) }
        liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_CALL_ID)
        hapticEngine.perform(HapticEmotion.CALL_END)
        cleanupScope.launch {
            try {
                withContext(NonCancellable) {
                    withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                        runCatching { callSessionController.disconnect() }
                    }
                }
            } finally {
                cleanupScope.cancel()
            }
        }
        onFinished()
    }

    override fun onCleared() {
        registeredVoiceCallbacks?.let { TogetherMediaSessionBridge.unregisterVoiceCall(it) }
        registeredVoiceCallbacks = null
        callSessionController.setBackgroundKeepAlive(enabled = false, externalFocusManaged = false)
        mediaServiceController.stopSession(TogetherMediaSessionKind.VOICE_CALL)
        liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_CALL_ID)
        if (hasHungUp.compareAndSet(false, true)) {
            cleanupScope.launch {
                try {
                    withContext(NonCancellable) {
                        withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                            runCatching { callSessionController.disconnect() }
                        }
                    }
                } finally {
                    cleanupScope.cancel()
                }
            }
        }
        super.onCleared()
    }

    companion object {
        private const val LIVE_UPDATE_CALL_ID = 4201
        private const val DISCONNECT_TIMEOUT_MS = 5_000L
    }
}
