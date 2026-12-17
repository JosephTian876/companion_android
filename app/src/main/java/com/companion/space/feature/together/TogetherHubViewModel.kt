package com.companion.space.feature.together

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

data class TogetherHubUiState(
    val roleName: String = "伙伴",
    val presence: CompanionPresence = CompanionPresence(),
    val gatewayStatus: GatewayStatusData? = null,
    val lastWatched: WatchResumeRecord? = null,
    val localBooks: List<LocalBookRecord> = emptyList(),
    val isCreatingRoom: Boolean = false,
    val creatingElapsedSeconds: Int = 0,
    val pendingWorkRoomUrl: String? = null,
    val errorMessage: String? = null,
) {
    val isTogetherReady: Boolean
        get() = gatewayStatus?.together?.ready == true
}

private data class TogetherCoreBundle(
    val presence: CompanionPresence,
    val gatewayStatus: GatewayStatusData?,
    val settings: PrivacySettings,
    val lastWatched: WatchResumeRecord?,
    val books: List<LocalBookRecord>,
)

@HiltViewModel
class TogetherHubViewModel @Inject constructor(
    private val companionRepository: CompanionRepository,
    private val togetherRepository: TogetherRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
) : ViewModel() {

    private val isCreatingRoom = MutableStateFlow(false)
    private val creatingElapsedSeconds = MutableStateFlow(0)
    private val pendingWorkRoomUrl = MutableStateFlow<String?>(null)
    private val errorMessage = MutableStateFlow<String?>(null)
    private val _workRoomNavigationEvents = Channel<String>(Channel.BUFFERED)
    val workRoomNavigationEvents: Flow<String> = _workRoomNavigationEvents.receiveAsFlow()

    private var createRoomJob: Job? = null
    private var requestSequence = 0L
    private var elapsedTickerJob: Job? = null

    private val coreBundle = combine(
        companionRepository.presence,
        companionRepository.gatewayStatus,
        privacySettingsRepository.settings,
        togetherRepository.lastWatched,
        togetherRepository.localBooks,
    ) { presence, gateway, settings, lastWatched, books ->
        TogetherCoreBundle(presence, gateway, settings, lastWatched, books)
    }

    val uiState: StateFlow<TogetherHubUiState> = combine(
        coreBundle,
        isCreatingRoom,
        creatingElapsedSeconds,
        pendingWorkRoomUrl,
        errorMessage,
    ) { core, creating, elapsedSec, workUrl, err ->
        val role = core.settings.customRoleAlias.trim()
            .ifBlank { core.presence.roleName.trim() }
            .ifBlank { "伙伴" }
        TogetherHubUiState(
            roleName = role,
            presence = core.presence,
            gatewayStatus = core.gatewayStatus,
            lastWatched = core.lastWatched,
            localBooks = core.books,
            isCreatingRoom = creating,
            creatingElapsedSeconds = elapsedSec,
            pendingWorkRoomUrl = workUrl,
            errorMessage = err,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TogetherHubUiState(),
    )

    fun launchWorkTogether() {
        if (isCreatingRoom.value) return
        createRoomJob?.cancel()
        elapsedTickerJob?.cancel()

        val sequence = ++requestSequence
        pendingWorkRoomUrl.value = null
        isCreatingRoom.value = true
        creatingElapsedSeconds.value = 0
        errorMessage.value = null

        elapsedTickerJob = viewModelScope.launch {
            while (isActive && sequence == requestSequence) {
                delay(1_000L)
                if (isCreatingRoom.value && sequence == requestSequence) {
                    creatingElapsedSeconds.value += 1
                }
            }
        }

        createRoomJob = viewModelScope.launch {
            try {
                val owner = privacySettingsRepository.currentSettings().pairingId
                val res = withTimeoutOrNull(WORK_ROOM_CREATE_TIMEOUT_MS) {
                    togetherRepository.createTogetherRoom("work")
                }
                if (sequence != requestSequence || !isActive) return@launch
                if (owner != privacySettingsRepository.currentSettings().pairingId) {
                    errorMessage.value = "已切换小屋，请重新进入"
                    return@launch
                }
                when (res) {
                    is GatewayResult.Success -> {
                        val url = res.data.resolvedUrl
                        if (url.isBlank() || (res.data.mode.isNotBlank() && res.data.mode != "work")) {
                            errorMessage.value = "小屋未确认可用的工作房间，请核对连接后重试"
                        } else {
                            pendingWorkRoomUrl.value = url
                            _workRoomNavigationEvents.trySend(url)
                        }
                    }

                    is GatewayResult.Error -> {
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                        errorMessage.value = res.message.ifBlank {
                            "电脑端尚未启用工作协同房间，或创建失败，请检查电脑端陪伴插件状态后重试"
                        }
                    }

                    null -> {
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                        errorMessage.value = "创建「工作协同」房间超时，请检查电脑端陪伴插件状态后重试"
                    }
                }
            } finally {
                if (sequence == requestSequence) {
                    elapsedTickerJob?.cancel()
                    elapsedTickerJob = null
                    isCreatingRoom.value = false
                    creatingElapsedSeconds.value = 0
                }
            }
        }
    }

    fun cancelWorkRoomCreation() {
        abandonWorkRequest()
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun abandonWorkRequest() {
        requestSequence++
        createRoomJob?.cancel()
        createRoomJob = null
        elapsedTickerJob?.cancel()
        elapsedTickerJob = null
        pendingWorkRoomUrl.value = null
        isCreatingRoom.value = false
        creatingElapsedSeconds.value = 0
    }

    fun claimWorkRoom(url: String): Boolean =
        url.isNotBlank() && pendingWorkRoomUrl.compareAndSet(url, null)

    fun consumeWorkRoomUrl() {
        pendingWorkRoomUrl.value = null
    }

    fun clearError() {
        errorMessage.value = null
    }

    fun performTapHaptic() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    companion object {
        /** Aligned with GatewayApiClient.LONG_REQUEST_READ_TIMEOUT_SEC (90s) and 60s tunnel cold-start. */
        const val WORK_ROOM_CREATE_TIMEOUT_MS = 90_000L
    }
}
