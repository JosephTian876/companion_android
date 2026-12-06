package com.companion.space.feature.together

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.audio.WatchMediaSourceHelper
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.model.WatchSyncEvent
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class WatchCommentBubble(
    val id: Long,
    val fromCompanion: Boolean,
    val text: String,
)

data class WatchTogetherUiState(
    val roleName: String = "伙伴",
    val mediaUrl: String = "",
    val audioUrl: String = "",
    val mediaTitle: String = "",
    val mediaSource: String = "url",
    val qualityLabel: String = "",
    val initialSeekPositionMs: Long = 0L,
    val isResolvingMedia: Boolean = false,
    val resolvingMessage: String? = null,
    val autoDuckAudioEnabled: Boolean = false,
    val isCompanionSpeaking: Boolean = false,
    val currentDuckVolume: Float = 1.0f,
    val isConnectedToRoom: Boolean = false,
    val reconnectingInSeconds: Int? = null,
    val comments: List<WatchCommentBubble> = emptyList(),
    val latestSyncEvent: WatchSyncEvent? = null,
    val statusNote: String? = null,
)

private data class WatchInternalState(
    val mediaUrl: String = "",
    val audioUrl: String = "",
    val mediaTitle: String = "",
    val mediaSource: String = "url",
    val qualityLabel: String = "",
    val initialSeekPositionMs: Long = 0L,
    val isResolvingMedia: Boolean = false,
    val resolvingMessage: String? = null,
    val isConnectedToRoom: Boolean = false,
    val reconnectingInSeconds: Int? = null,
    val comments: List<WatchCommentBubble> = emptyList(),
    val latestSyncEvent: WatchSyncEvent? = null,
    val statusNote: String? = null,
)

@HiltViewModel
class WatchTogetherViewModel @Inject constructor(
    private val duckingController: WatchDuckingSessionController,
    private val togetherRepository: TogetherRepository,
    private val companionRepository: CompanionRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val liveUpdatesController: LiveUpdatesController,
) : ViewModel() {

    private val internal = MutableStateFlow(WatchInternalState())
    private var initialized = false
    private val hasLeftWatch = AtomicBoolean(false)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pendingResolveUrl: String? = null
    private var lastPlaybackIsPlaying: Boolean = false
    private var lastPlaybackPosMs: Long = 0L
    private var lastPlaybackDurationMs: Long = 0L
    private var lastPlaybackRate: Float = 1.0f

    val uiState: StateFlow<WatchTogetherUiState> = combine(
        internal,
        companionRepository.presence,
        privacySettingsRepository.settings,
        duckingController.isCompanionSpeaking,
        duckingController.currentDuckVolume,
    ) { local, presence: CompanionPresence, settings, speaking, duckVolume ->
        val role = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
        WatchTogetherUiState(
            roleName = role,
            mediaUrl = local.mediaUrl,
            audioUrl = local.audioUrl,
            mediaTitle = local.mediaTitle,
            mediaSource = local.mediaSource,
            qualityLabel = local.qualityLabel,
            initialSeekPositionMs = local.initialSeekPositionMs,
            isResolvingMedia = local.isResolvingMedia,
            resolvingMessage = local.resolvingMessage,
            autoDuckAudioEnabled = settings.watchTogetherAutoDuckAudio,
            isCompanionSpeaking = speaking,
            currentDuckVolume = if (settings.watchTogetherAutoDuckAudio) duckVolume else 1.0f,
            isConnectedToRoom = local.isConnectedToRoom,
            reconnectingInSeconds = local.reconnectingInSeconds,
            comments = local.comments,
            latestSyncEvent = local.latestSyncEvent,
            statusNote = local.statusNote,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = WatchTogetherUiState(),
    )

    init {
        viewModelScope.launch {
            duckingController.events.collect { event ->
                internal.update { cur ->
                    val nextComments = if (!event.companionComment.isNullOrBlank()) {
                        (cur.comments + WatchCommentBubble(
                            id = System.currentTimeMillis(),
                            fromCompanion = true,
                            text = event.companionComment,
                        )).takeLast(30)
                    } else {
                        cur.comments
                    }
                    val hasNewMedia = !event.mediaUrl.isNullOrBlank()
                    val resolvedSource = if (hasNewMedia) {
                        WatchMediaSourceHelper.classifySource(
                            event.mediaUrl!!,
                            resolvedFromBilibili = cur.mediaSource == "bilibili" || !event.audioUrl.isNullOrBlank(),
                        )
                    } else {
                        cur.mediaSource
                    }
                    cur.copy(
                        mediaUrl = event.mediaUrl?.takeIf { it.isNotBlank() } ?: cur.mediaUrl,
                        audioUrl = if (hasNewMedia) event.audioUrl.orEmpty() else cur.audioUrl,
                        mediaTitle = event.mediaTitle?.takeIf { it.isNotBlank() } ?: cur.mediaTitle,
                        mediaSource = resolvedSource,
                        qualityLabel = event.qualityLabel?.takeIf { it.isNotBlank() }
                            ?: if (hasNewMedia) "" else cur.qualityLabel,
                        initialSeekPositionMs = if (hasNewMedia) (event.positionMs ?: 0L) else cur.initialSeekPositionMs,
                        isResolvingMedia = if (event.isResolving) true else if (hasNewMedia || event.errorMessage != null) false else cur.isResolvingMedia,
                        resolvingMessage = if (event.isResolving) event.resolvingMessage else if (hasNewMedia || event.errorMessage != null) null else cur.resolvingMessage,
                        isConnectedToRoom = event.isConnected ?: cur.isConnectedToRoom,
                        reconnectingInSeconds = if (event.isConnected == true) null else event.reconnectingInSeconds ?: cur.reconnectingInSeconds,
                        comments = nextComments,
                        latestSyncEvent = event,
                        statusNote = event.errorMessage ?: if (hasNewMedia) null else cur.statusNote,
                    )
                }
                val autoDuckEnabled = privacySettingsRepository.currentSettings().watchTogetherAutoDuckAudio
                if (event.companionAudioSpeaking && autoDuckEnabled) {
                    duckingController.applyDucking(true)
                }
                if (!event.companionComment.isNullOrBlank()) {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                }
                if (event.isConnected == true) {
                    val pending = pendingResolveUrl
                    if (!pending.isNullOrBlank()) {
                        pendingResolveUrl = null
                        duckingController.resolveMedia(pending)
                    }
                }
            }
        }
    }

    fun initialize(roomUrl: String?, initialMediaUrl: String?) {
        if (initialized) return
        initialized = true

        viewModelScope.launch {
            val saved = togetherRepository.lastWatched.firstOrNull()
            if (!initialMediaUrl.isNullOrBlank()) {
                if (WatchMediaSourceHelper.isBilibiliUrl(initialMediaUrl)) {
                    pendingResolveUrl = initialMediaUrl
                    internal.update {
                        it.copy(
                            mediaSource = "bilibili",
                            isResolvingMedia = true,
                            resolvingMessage = "正在连接房间并解析 B站 视频流…",
                        )
                    }
                } else {
                    val seek = if (saved?.mediaUrl == initialMediaUrl) saved.positionMs else 0L
                    val title = if (saved?.mediaUrl == initialMediaUrl) saved.title else "一起观影"
                    internal.update {
                        it.copy(
                            mediaUrl = initialMediaUrl,
                            audioUrl = "",
                            mediaTitle = title,
                            mediaSource = WatchMediaSourceHelper.classifySource(initialMediaUrl),
                            initialSeekPositionMs = seek,
                        )
                    }
                }
            } else if (saved != null && !WatchMediaSourceHelper.isBilibiliUrl(saved.mediaUrl)) {
                internal.update {
                    it.copy(
                        mediaUrl = saved.mediaUrl,
                        audioUrl = "",
                        mediaTitle = saved.title,
                        mediaSource = WatchMediaSourceHelper.classifySource(saved.mediaUrl),
                        initialSeekPositionMs = saved.positionMs,
                    )
                }
            }

            val targetRoomUrl = if (!roomUrl.isNullOrBlank()) {
                roomUrl
            } else {
                when (val res = togetherRepository.createTogetherRoom("watch")) {
                    is GatewayResult.Success -> res.data.url
                    is GatewayResult.Error -> {
                        internal.update {
                            it.copy(
                                isResolvingMedia = false,
                                resolvingMessage = null,
                                statusNote = "当前处于本地观影模式（${res.message.ifBlank { "未连接电脑端服务" }}）",
                            )
                        }
                        null
                    }
                }
            }

            if (!targetRoomUrl.isNullOrBlank()) {
                runCatching { duckingController.connect(targetRoomUrl) }
                    .onSuccess {
                        internal.update { it.copy(isConnectedToRoom = true, statusNote = null) }
                        val toResolve = pendingResolveUrl
                        if (!toResolve.isNullOrBlank()) {
                            pendingResolveUrl = null
                            duckingController.resolveMedia(toResolve)
                        }
                        if (privacySettingsRepository.currentSettings().liveUpdatesEnabled) {
                            liveUpdatesController.showActiveLiveUpdate(
                                id = LIVE_UPDATE_WATCH_ID,
                                title = "和${uiState.value.roleName}一起看",
                                subtitle = uiState.value.mediaTitle.ifBlank { "同步观影进行中" },
                                progressPercent = null,
                                categoryTag = "watch",
                            )
                        }
                    }
                    .onFailure { err ->
                        internal.update {
                            it.copy(
                                isResolvingMedia = false,
                                resolvingMessage = null,
                                statusNote = err.message ?: "房间同步未连接，仍可播放本地视频",
                            )
                        }
                    }
            }
        }
    }

    fun selectMedia(url: String, title: String) {
        val clean = url.trim()
        if (clean.isBlank()) return
        if (WatchMediaSourceHelper.isBilibiliUrl(clean)) {
            if (!internal.value.isConnectedToRoom) {
                internal.update {
                    it.copy(
                        statusNote = "解析 B站 链接需要先连接到电脑端「一起看」房间",
                        isResolvingMedia = false,
                    )
                }
                return
            }
            internal.update {
                it.copy(
                    mediaSource = "bilibili",
                    mediaTitle = title.trim().ifBlank { "正在解析 B站 视频" },
                    isResolvingMedia = true,
                    resolvingMessage = "正在通过陪伴小屋解析 B站 高清音视频流…",
                    statusNote = null,
                )
            }
            viewModelScope.launch {
                runCatching { duckingController.resolveMedia(clean) }
                    .onFailure { err ->
                        internal.update {
                            it.copy(
                                isResolvingMedia = false,
                                resolvingMessage = null,
                                statusNote = err.message ?: "视频解析请求失败，请稍后重试",
                            )
                        }
                    }
            }
            return
        }

        val source = WatchMediaSourceHelper.classifySource(clean)
        internal.update {
            it.copy(
                mediaUrl = clean,
                audioUrl = "",
                mediaTitle = title.trim().ifBlank { if (source == "local") "本地影片" else "正在播放" },
                mediaSource = source,
                qualityLabel = "",
                initialSeekPositionMs = 0L,
                isResolvingMedia = false,
                resolvingMessage = null,
                statusNote = if (source == "local") "本地影片 · 原文件不会上传到服务器" else null,
            )
        }
    }

    fun reportPlaybackState(
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        playbackRate: Float = 1.0f,
        event: String? = null,
    ) {
        val current = internal.value
        lastPlaybackIsPlaying = isPlaying
        lastPlaybackPosMs = positionMs.coerceAtLeast(0L)
        lastPlaybackDurationMs = durationMs.coerceAtLeast(0L)
        lastPlaybackRate = playbackRate.coerceIn(0.25f, 4.0f)

        if (current.mediaUrl.isBlank()) return
        viewModelScope.launch {
            if (current.isConnectedToRoom) {
                runCatching {
                    duckingController.sendPlaybackState(
                        isPlaying = isPlaying,
                        positionMs = lastPlaybackPosMs,
                        title = current.mediaTitle,
                        durationMs = lastPlaybackDurationMs,
                        source = current.mediaSource,
                        playbackRate = lastPlaybackRate,
                        event = event,
                    )
                }
            }
            if (lastPlaybackPosMs > 0L && current.mediaSource != "bilibili") {
                togetherRepository.saveWatchProgress(
                    WatchResumeRecord(
                        mediaUrl = current.mediaUrl,
                        title = current.mediaTitle.ifBlank { "上次观影" },
                        positionMs = lastPlaybackPosMs,
                        durationMs = lastPlaybackDurationMs,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    fun sendComment(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        internal.update {
            it.copy(
                comments = (it.comments + WatchCommentBubble(
                    id = System.currentTimeMillis(),
                    fromCompanion = false,
                    text = clean,
                )).takeLast(30),
            )
        }
        viewModelScope.launch {
            val cur = internal.value
            if (cur.isConnectedToRoom) {
                runCatching {
                    duckingController.sendComment(
                        text = clean,
                        isPlaying = lastPlaybackIsPlaying,
                        positionMs = lastPlaybackPosMs,
                        durationMs = lastPlaybackDurationMs,
                        title = cur.mediaTitle,
                        source = cur.mediaSource,
                        playbackRate = lastPlaybackRate,
                    )
                }
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setAutoDuckAudioEnabled(enabled: Boolean) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        if (!enabled) {
            duckingController.applyDucking(false)
        }
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(watchTogetherAutoDuckAudio = enabled) }
        }
    }

    fun reconnectNow() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            runCatching { duckingController.reconnectNow() }
        }
    }

    fun leaveWatch() {
        liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_WATCH_ID)
        if (!hasLeftWatch.compareAndSet(false, true)) return
        cleanupScope.launch {
            withContext(NonCancellable) {
                withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                    runCatching { duckingController.disconnect() }
                }
            }
        }
    }

    override fun onCleared() {
        leaveWatch()
        super.onCleared()
    }

    companion object {
        private const val LIVE_UPDATE_WATCH_ID = 4202
        private const val DISCONNECT_TIMEOUT_MS = 5_000L
    }
}
