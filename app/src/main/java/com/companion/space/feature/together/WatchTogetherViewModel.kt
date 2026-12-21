package com.companion.space.feature.together

import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.audio.WatchMediaSourceHelper
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.NoOpTogetherMediaServiceController
import com.companion.space.core.model.TogetherMediaServiceController
import com.companion.space.core.model.TogetherMediaSessionKind
import com.companion.space.core.model.WatchAccountMode
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.model.WatchMediaOffer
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
import kotlinx.coroutines.cancel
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
    val playOnOpen: Boolean = false,
    val isResolvingMedia: Boolean = false,
    val resolvingMessage: String? = null,
    val autoDuckAudioEnabled: Boolean = false,
    val backgroundKeepAliveEnabled: Boolean = true,
    val isBackgroundListeningActive: Boolean = false,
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
    val playOnOpen: Boolean = false,
    val isResolvingMedia: Boolean = false,
    val resolvingMessage: String? = null,
    val isConnectedToRoom: Boolean = false,
    val reconnectingInSeconds: Int? = null,
    val comments: List<WatchCommentBubble> = emptyList(),
    val latestSyncEvent: WatchSyncEvent? = null,
    val statusNote: String? = null,
    val isBackgroundListeningActive: Boolean = false,
)

@HiltViewModel
class WatchTogetherViewModel @Inject constructor(
    private val duckingController: WatchDuckingSessionController,
    private val togetherRepository: TogetherRepository,
    private val companionRepository: CompanionRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val liveUpdatesController: LiveUpdatesController,
    private val mediaServiceController: TogetherMediaServiceController = NoOpTogetherMediaServiceController,
) : ViewModel() {

    private val internal = MutableStateFlow(WatchInternalState())
    private var initialized = false
    private val hasLeftWatch = AtomicBoolean(false)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connecting: Job? = null
    private var pendingResolveUrl: String? = null
    private var pendingId: String? = null
    private var requestedAccount = false
    private var allowLegacyReply = true
    private var resolutionTimeout: Job? = null
    private val saveLock = Mutex()
    private val reportLock = Mutex()
    private var visible = true
    private var sequence = 0L
    private val nextCommentId = java.util.concurrent.atomic.AtomicLong(1L)
    private var playbackVersion = 0L
    private var hasUserSelection = false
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
            playOnOpen = local.playOnOpen,
            isResolvingMedia = local.isResolvingMedia,
            resolvingMessage = local.resolvingMessage,
            autoDuckAudioEnabled = settings.watchTogetherAutoDuckAudio,
            backgroundKeepAliveEnabled = settings.backgroundVoiceFgsEnabled,
            isBackgroundListeningActive = local.isBackgroundListeningActive,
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
                if (hasLeftWatch.get()) return@collect
                val media = event.mediaUrl?.takeIf { it.isNotBlank() }
                val different = media != null && media != internal.value.mediaUrl
                if (event.requestId != null && event.requestId != pendingId &&
                    (pendingId != null || hasUserSelection || duckingController.canControlRoom)
                ) return@collect
                val matches = pendingId != null && (event.requestId == pendingId ||
                    (event.requestId == null && allowLegacyReply))
                val resolved = media != null && matches
                if (pendingId != null && !matches && (event.isResolving || event.errorMessage != null)) return@collect
                if (different && hasUserSelection && !resolved) return@collect
                if (event.isResolving && pendingId == null && hasUserSelection) return@collect
                val accountNote = if (!resolved) null else when (event.accountMode) {
                    WatchAccountMode.AUTHORIZED -> "本次使用已授权账号"
                    WatchAccountMode.AUTHORIZATION_CHANGED -> "授权已变化，当前为访客"
                    WatchAccountMode.ANONYMOUS -> if (requestedAccount) "授权已变化，当前为访客" else "本次以访客身份观看"
                    null -> if (requestedAccount) "小屋未确认本次账号状态" else null
                }
                if (resolved || (matches && event.errorMessage != null)) {
                    resolutionTimeout?.cancel()
                    pendingId = null
                    pendingResolveUrl = null
                }
                if (different) {
                    playbackVersion++
                    resetProgress(event.positionMs ?: 0L)
                }
                internal.update { cur ->
                    val nextComments = if (!event.companionComment.isNullOrBlank()) {
                        (cur.comments + WatchCommentBubble(
                            id = nextCommentId.getAndIncrement(),
                            fromCompanion = true,
                            text = event.companionComment,
                        )).takeLast(30)
                    } else {
                        cur.comments
                    }
                    val hasNewMedia = different
                    val resolvedSource = if (hasNewMedia) {
                        WatchMediaSourceHelper.classifySource(
                            event.mediaUrl!!,
                            resolvedFromBilibili = resolved || !event.audioUrl.isNullOrBlank(),
                        )
                    } else {
                        cur.mediaSource
                    }
                    cur.copy(
                        mediaUrl = event.mediaUrl?.takeIf { it.isNotBlank() } ?: cur.mediaUrl,
                        audioUrl = event.audioUrl?.takeIf { it.isNotBlank() } ?: if (hasNewMedia) "" else cur.audioUrl,
                        playOnOpen = if (hasNewMedia) resolved || event.isPlaying == true else cur.playOnOpen,
                        mediaTitle = event.mediaTitle?.takeIf { it.isNotBlank() } ?: cur.mediaTitle,
                        mediaSource = resolvedSource,
                        qualityLabel = event.qualityLabel?.takeIf { it.isNotBlank() }
                            ?: if (hasNewMedia) "" else cur.qualityLabel,
                        initialSeekPositionMs = if (hasNewMedia) (event.positionMs ?: 0L) else cur.initialSeekPositionMs,
                        isResolvingMedia = if (event.isResolving) true else if (resolved || hasNewMedia || event.errorMessage != null) false else cur.isResolvingMedia,
                        resolvingMessage = if (event.isResolving) event.resolvingMessage else if (resolved || hasNewMedia || event.errorMessage != null) null else cur.resolvingMessage,
                        isConnectedToRoom = event.isConnected ?: cur.isConnectedToRoom,
                        reconnectingInSeconds = if (event.isConnected == true) null else event.reconnectingInSeconds ?: cur.reconnectingInSeconds,
                        comments = nextComments,
                        latestSyncEvent = if (event.positionMs != null || event.isPlaying != null) event else cur.latestSyncEvent,
                        statusNote = event.errorMessage ?: accountNote ?: if (hasNewMedia) null else cur.statusNote,
                    )
                }
                if (!event.companionComment.isNullOrBlank()) {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                }
                if (event.isConnected == true) resolvePending()
            }
        }
    }

    fun initialize(roomUrl: String?, initialMediaUrl: String?) {
        if (initialized) return
        initialized = true

        connecting = viewModelScope.launch {
            if (!initialMediaUrl.isNullOrBlank()) {
                hasUserSelection = true
                val saved = togetherRepository.lastWatched.firstOrNull()
                if (WatchMediaSourceHelper.isBilibiliUrl(initialMediaUrl)) {
                    pendingResolveUrl = initialMediaUrl
                    pendingId = java.util.UUID.randomUUID().toString()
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
                            playOnOpen = true,
                        )
                    }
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

            if (!hasLeftWatch.get() && !targetRoomUrl.isNullOrBlank()) {
                runCatching { duckingController.connect(targetRoomUrl) }
                    .onSuccess {
                        internal.update { it.copy(isConnectedToRoom = true, statusNote = null) }
                        if (hasLeftWatch.get()) return@launch
                        resolvePending()
                        if (privacySettingsRepository.currentSettings().liveUpdatesEnabled && !hasLeftWatch.get()) {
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

    private fun resetProgress(positionMs: Long) {
        lastPlaybackIsPlaying = false
        lastPlaybackPosMs = positionMs.coerceAtLeast(0L)
        lastPlaybackDurationMs = 0L
        lastPlaybackRate = 1f
    }

    suspend fun requestMediaAccess(): WatchMediaOffer? =
        if (hasLeftWatch.get() || !duckingController.canControlRoom) null
        else duckingController.requestMediaAccess()

    private fun resolvePending(offer: WatchMediaOffer? = null) {
        val url = pendingResolveUrl ?: return
        val request = pendingId ?: return
        pendingResolveUrl = null
        if (!duckingController.canControlRoom) {
            pendingId = null
            internal.update { it.copy(isResolvingMedia = false, resolvingMessage = null, statusNote = "请由房主选择线上影片") }
            return
        }
        resolutionTimeout?.cancel()
        requestedAccount = offer != null
        resolutionTimeout = viewModelScope.launch {
            val sent = runCatching { duckingController.resolveMedia(url, request, offer) }.isSuccess
            if (sent) kotlinx.coroutines.delay(30_000L)
            if (pendingId == request) {
                allowLegacyReply = false
                pendingId = null
                internal.update { it.copy(isResolvingMedia = false, resolvingMessage = null, statusNote = "请核对解析结果后重新选择影片") }
            }
        }
    }

    fun selectMedia(url: String, title: String, offer: WatchMediaOffer? = null) {
        val clean = url.trim()
        if (clean.isBlank() || hasLeftWatch.get()) return
        hasUserSelection = true
        if (pendingId != null) allowLegacyReply = false
        pendingId = null
        pendingResolveUrl = null
        resolutionTimeout?.cancel()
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
            pendingResolveUrl = clean
            pendingId = java.util.UUID.randomUUID().toString()
            internal.update {
                it.copy(
                    isResolvingMedia = true,
                    resolvingMessage = "正在通过小屋解析影片…",
                    latestSyncEvent = null,
                    statusNote = null,
                )
            }
            resolvePending(offer)
            return
        }

        val source = WatchMediaSourceHelper.classifySource(clean)
        playbackVersion++
        resetProgress(0L)
        internal.update {
            it.copy(
                mediaUrl = clean,
                audioUrl = "",
                mediaTitle = title.trim().ifBlank { if (source == "local") "本地影片" else "正在播放" },
                mediaSource = source,
                qualityLabel = "",
                initialSeekPositionMs = 0L,
                playOnOpen = true,
                latestSyncEvent = null,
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
        mediaUrl: String = internal.value.mediaUrl,
        localOnly: Boolean = false,
    ) {
        val current = internal.value
        if (mediaUrl.isBlank() || current.mediaUrl != mediaUrl || hasLeftWatch.get()) return
        val position = positionMs.coerceAtLeast(0L)
        val duration = durationMs.coerceAtLeast(0L)
        val rate = playbackRate.coerceIn(0.25f, 4.0f)
        val version = playbackVersion
        lastPlaybackIsPlaying = isPlaying
        lastPlaybackPosMs = position
        lastPlaybackDurationMs = duration
        lastPlaybackRate = rate
        if (localOnly) {
            internal.update { it.copy(initialSeekPositionMs = position, playOnOpen = isPlaying, latestSyncEvent = null) }
        }
        if (current.mediaSource != "bilibili") {
            val record = WatchResumeRecord(
                mediaUrl = current.mediaUrl, title = current.mediaTitle.ifBlank { "上次观影" },
                positionMs = position, durationMs = duration,
                updatedAtMs = maxOf(System.currentTimeMillis(), sequence + 1),
            )
            sequence = record.updatedAtMs
            cleanupScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                saveLock.withLock {
                    try {
                        togetherRepository.saveWatchProgress(record)
                    } catch (_: Exception) {
                        if (playbackVersion == version) internal.update { it.copy(statusNote = "本机播放进度暂未保存") }
                    }
                }
            }
        }
        if (localOnly || !current.isConnectedToRoom || !duckingController.canControlRoom ||
            (!visible && !current.isBackgroundListeningActive)
        ) return
        viewModelScope.launch {
            reportLock.withLock {
                if (hasLeftWatch.get() || playbackVersion != version) return@withLock
                duckingController.sendPlaybackState(
                    isPlaying, position, current.mediaTitle, duration, current.mediaSource, rate, event,
                )
            }
        }
    }

    fun setVisible(active: Boolean) {
        visible = active
        duckingController.setWatchVisible(active)
    }

    fun syncBackgroundAudioService(
        isPlaying: Boolean,
        mediaTitle: String,
        hasMedia: Boolean,
        isAppInForeground: Boolean,
    ): Boolean {
        if (hasLeftWatch.get()) return false
        val keepAlivePref = uiState.value.backgroundKeepAliveEnabled
        if (!keepAlivePref || !hasMedia) {
            stopBackgroundAudioService()
            return false
        }
        val roleName = uiState.value.roleName
        val resolvedTitle = mediaTitle.trim().ifBlank { internal.value.mediaTitle }
        val alreadyActive = internal.value.isBackgroundListeningActive ||
            mediaServiceController.isActive(TogetherMediaSessionKind.WATCH_AUDIO)
        if (isPlaying) {
            val active = if (alreadyActive) {
                mediaServiceController.updateWatchAudio(
                    roleName = roleName,
                    mediaTitle = resolvedTitle,
                    isPlaying = true,
                )
                true
            } else if (isAppInForeground) {
                mediaServiceController.startWatchAudio(
                    roleName = roleName,
                    mediaTitle = resolvedTitle,
                    isPlaying = true,
                    isAppInForeground = true,
                )
            } else {
                false
            }
            duckingController.setBackgroundKeepAlive(active)
            internal.update { it.copy(isBackgroundListeningActive = active) }
            if (active) {
                liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_WATCH_ID)
            }
            return active
        }
        if (alreadyActive) {
            mediaServiceController.updateWatchAudio(
                roleName = roleName,
                mediaTitle = resolvedTitle,
                isPlaying = false,
            )
            return true
        }
        return false
    }

    fun stopBackgroundAudioService() {
        duckingController.setBackgroundKeepAlive(false)
        mediaServiceController.stopSession(TogetherMediaSessionKind.WATCH_AUDIO)
        internal.update { it.copy(isBackgroundListeningActive = false) }
    }

    fun sendComment(text: String, onSent: () -> Unit = {}) {
        val clean = text.trim()
        val current = internal.value
        if (clean.isBlank() || !current.isConnectedToRoom || hasLeftWatch.get()) return
        val playing = lastPlaybackIsPlaying
        val position = lastPlaybackPosMs
        val duration = lastPlaybackDurationMs
        val rate = lastPlaybackRate
        val version = playbackVersion
        viewModelScope.launch {
            if (version != playbackVersion || !visible) return@launch
            val sent = runCatching {
                duckingController.sendComment(
                    clean, playing, position, duration, current.mediaTitle, current.mediaSource, rate,
                )
            }.isSuccess
            if (version != playbackVersion || hasLeftWatch.get()) return@launch
            if (!sent) {
                internal.update { it.copy(statusNote = "评论未能发出，请稍后重试") }
                return@launch
            }
            internal.update {
                it.copy(comments = (it.comments + WatchCommentBubble(
                    id = nextCommentId.getAndIncrement(),
                    fromCompanion = false,
                    text = clean,
                )).takeLast(30))
            }
            onSent()
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setAutoDuckAudioEnabled(enabled: Boolean) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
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
        stopBackgroundAudioService()
        if (!hasLeftWatch.compareAndSet(false, true)) return
        connecting?.cancel()
        resolutionTimeout?.cancel()
        setVisible(false)
        cleanupScope.launch {
            try {
                withContext(NonCancellable) {
                    withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                        runCatching { duckingController.disconnect() }
                    }
                }
            } finally {
                cleanupScope.cancel()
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
