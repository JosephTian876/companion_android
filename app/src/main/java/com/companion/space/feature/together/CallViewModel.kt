package com.companion.space.feature.together

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.CallAudioState
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CallTtsLanguage
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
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
    val elapsedSeconds: Long = 0L,
    val statusNote: String? = null,
)

private data class CallLocalMeta(
    val isCameraEnabled: Boolean = false,
    val useFrontCamera: Boolean = true,
    val isRearTorchOn: Boolean = false,
    val isFrontScreenFlashOn: Boolean = false,
    val zoomRatio: Float = 1.0f,
    val isConnecting: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val statusNote: String? = null,
)

@HiltViewModel
class CallViewModel @Inject constructor(
    private val callSessionController: CallSessionController,
    private val togetherRepository: TogetherRepository,
    private val companionRepository: CompanionRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val liveUpdatesController: LiveUpdatesController,
) : ViewModel() {

    private val meta = MutableStateFlow(CallLocalMeta())
    private var started = false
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
            elapsedSeconds = local.elapsedSeconds,
            statusNote = local.statusNote,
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
    }

    fun startCallIfNeeded(initialRoomUrl: String?) {
        if (started) return
        started = true
        viewModelScope.launch {
            meta.update { it.copy(isConnecting = true, statusNote = "正在建立加密通话通道…") }
            val roleName = uiState.value.roleName
            val roomUrl = if (!initialRoomUrl.isNullOrBlank()) {
                initialRoomUrl
            } else {
                when (val res = togetherRepository.createTogetherRoom("call")) {
                    is GatewayResult.Success -> res.data.url
                    is GatewayResult.Error -> {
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
            runCatching {
                callSessionController.connect(roomUrl, roleName)
            }.onSuccess {
                hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                meta.update { it.copy(isConnecting = false, statusNote = null) }
                if (privacySettingsRepository.currentSettings().liveUpdatesEnabled) {
                    liveUpdatesController.showActiveLiveUpdate(
                        id = LIVE_UPDATE_CALL_ID,
                        title = "正在与${roleName}通话",
                        subtitle = "全双工语音连线中 · 支持返回画中画",
                        progressPercent = null,
                        categoryTag = "call",
                    )
                }
            }.onFailure { err ->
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
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun onMicPermissionGranted(roomUrl: String?) {
        if (!started) {
            startCallIfNeeded(roomUrl)
        } else {
            callSessionController.retryMicrophoneCapture()
        }
    }

    fun startListenOnlyCallIfNeeded(roomUrl: String?) {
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
        meta.update {
            it.copy(
                isCameraEnabled = enabled,
                isRearTorchOn = if (enabled) it.isRearTorchOn else false,
                isFrontScreenFlashOn = if (enabled) it.isFrontScreenFlashOn else false,
                zoomRatio = if (enabled) it.zoomRatio else 1.0f,
            )
        }
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            runCatching { callSessionController.setCameraActive(enabled) }
        }
    }

    fun flipCamera() {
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

    fun updateLatestCameraFrame(jpegBytes: ByteArray) {
        if (!meta.value.isCameraEnabled) return
        callSessionController.updateLatestCameraFrame(jpegBytes)
    }

    fun sendVideoFrame(jpegBytes: ByteArray) {
        if (!meta.value.isCameraEnabled || !callSessionController.state.value.isConnected) return
        viewModelScope.launch {
            runCatching { callSessionController.sendVideoFrame(jpegBytes) }
        }
    }

    fun sendWhisper(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            runCatching { callSessionController.sendTextPrompt(clean) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    /**
     * Unconditionally exits the call immediately without EVER blocking UI navigation on socket teardown.
     * Disconnects the audio/WS session on an independent non-cancellable 5s-bounded coroutine.
     */
    fun hangUp(onFinished: () -> Unit) {
        if (!hasHungUp.compareAndSet(false, true)) return
        elapsedTimerJob?.cancel()
        elapsedTimerJob = null
        liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_CALL_ID)
        hapticEngine.perform(HapticEmotion.CALL_END)
        cleanupScope.launch {
            withContext(NonCancellable) {
                withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                    runCatching { callSessionController.disconnect() }
                }
            }
        }
        onFinished()
    }

    override fun onCleared() {
        liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_CALL_ID)
        if (hasHungUp.compareAndSet(false, true)) {
            cleanupScope.launch {
                withContext(NonCancellable) {
                    withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                        runCatching { callSessionController.disconnect() }
                    }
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
