package com.companion.space.core.model

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class HapticEmotion {
    COMPANION_REPLY,
    HOME_ARRIVAL,
    TAB_TICK,
    CALL_CONNECT,
    CALL_END,
    MOMENT_SENT,
    GENTLE_ALERT,
}

interface HapticFeedbackEngine {
    fun perform(emotion: HapticEmotion)
    fun preview(intensity: HapticIntensity) {
        if (intensity != HapticIntensity.OFF) perform(HapticEmotion.COMPANION_REPLY)
    }
}

enum class CallTtsLanguage(
    val wireValue: String,
    val label: String,
    val shortLabel: String,
    val subtitle: String,
) {
    FOLLOW_PLUGIN(
        wireValue = "follow_plugin_tts",
        label = "跟随陪伴插件 TTS 语种",
        shortLabel = "跟随",
        subtitle = "默认与桌面端陪伴插件语音语种保持一致",
    ),
    ZH(
        wireValue = "zh",
        label = "中文",
        shortLabel = "中文",
        subtitle = "伙伴始终使用中文播报语音",
    ),
    JA(
        wireValue = "ja",
        label = "日语",
        shortLabel = "日语",
        subtitle = "伙伴使用日语播报，同时保留自然字幕",
    ),
    EN(
        wireValue = "en",
        label = "英语",
        shortLabel = "英语",
        subtitle = "伙伴使用英语播报，同时保留自然字幕",
    ),
    KO(
        wireValue = "ko",
        label = "韩语",
        shortLabel = "韩语",
        subtitle = "伙伴使用韩语播报，同时保留自然字幕",
    ),
    AUTO(
        wireValue = "auto",
        label = "自动",
        shortLabel = "自动",
        subtitle = "随对话内容自动决定语音播报语种",
    );

    fun chipLabel(effectiveLanguage: String = "", pluginLanguage: String = ""): String {
        if (this != FOLLOW_PLUGIN) {
            return "语种·$shortLabel"
        }
        val tag = shortBadgeForCode(effectiveLanguage.ifBlank { pluginLanguage })
        return if (tag.isNotBlank()) "语种·跟随($tag)" else "语种·跟随"
    }

    companion object {
        fun fromWire(raw: String?): CallTtsLanguage {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return when (clean) {
                "", "follow_plugin_tts", "follow", "follow_plugin", "plugin", "default" -> FOLLOW_PLUGIN
                "zh", "zh-cn", "zh_cn", "cn", "chinese", "中文" -> ZH
                "ja", "ja-jp", "ja_jp", "jp", "japanese", "日语", "日文" -> JA
                "en", "en-us", "en_us", "english", "英语", "英文" -> EN
                "ko", "ko-kr", "ko_kr", "kr", "korean", "韩语", "韩文" -> KO
                "auto", "自动" -> AUTO
                else -> FOLLOW_PLUGIN
            }
        }

        fun displayNameForCode(raw: String?): String = when (raw?.trim()?.lowercase().orEmpty()) {
            "zh", "zh-cn", "zh_cn", "cn" -> "中文"
            "ja", "ja-jp", "ja_jp", "jp" -> "日语"
            "en", "en-us", "en_us" -> "英语"
            "ko", "ko-kr", "ko_kr", "kr" -> "韩语"
            "auto" -> "自动"
            else -> ""
        }

        fun shortBadgeForCode(raw: String?): String = when (raw?.trim()?.lowercase().orEmpty()) {
            "zh", "zh-cn", "zh_cn", "cn" -> "中"
            "ja", "ja-jp", "ja_jp", "jp" -> "日"
            "en", "en-us", "en_us" -> "英"
            "ko", "ko-kr", "ko_kr", "kr" -> "韩"
            else -> ""
        }
    }
}

data class CallTranscriptEntry(
    val id: Long,
    val fromCompanion: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val speakerLabel: String = "",
    val utteranceId: String = "",
    val streamTurnId: String = "",
)

data class CallAudioState(
    val isConnected: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = true,
    val isAecActive: Boolean = false,
    val isNoiseSuppressorActive: Boolean = false,
    val isUserSpeaking: Boolean = false,
    val isCompanionSpeaking: Boolean = false,
    val inputLevel: Float = 0f,
    val outputLevel: Float = 0f,
    val lastTranscript: String = "",
    val lastCompanionReply: String = "",
    val talkMode: CallTalkMode = CallTalkMode.CONTINUOUS_VAD,
    val isPttPressed: Boolean = false,
    val isPttFull: Boolean = false,
    val isRoomOwner: Boolean = false,
    val isCompanionTtsEnabled: Boolean = true,
    val callTtsLanguage: CallTtsLanguage = CallTtsLanguage.FOLLOW_PLUGIN,
    val effectiveTtsLanguage: String = "",
    val pluginTtsLanguage: String = "",
    val reconnectingInSeconds: Int? = null,
    val statusText: String = "",
    val lastErrorMessage: String? = null,
    val lastErrorCode: String? = null,
    val transcriptHistory: List<CallTranscriptEntry> = emptyList(),
    val remoteHangupRequested: Boolean = false,
    val unrecoverableDisconnect: Boolean = false,
)

interface CallSessionController {
    val state: StateFlow<CallAudioState>
    suspend fun connect(roomUrl: String, roleName: String)
    suspend fun disconnect()
    fun setMuted(muted: Boolean)
    fun setSpeaker(enabled: Boolean)
    fun setTalkMode(mode: CallTalkMode) {}
    fun setPttPressed(pressed: Boolean) {}
    fun cancelPtt() {}
    fun setCallVisible(visible: Boolean) {}
    fun setBackgroundKeepAlive(enabled: Boolean, externalFocusManaged: Boolean = false) {}
    fun onExternalAudioFocusChanged(paused: Boolean) {}
    suspend fun setCompanionTtsEnabled(enabled: Boolean) {}
    suspend fun setCallTtsLanguage(language: CallTtsLanguage) {}
    fun clearErrorNotice() {}
    fun retryMicrophoneCapture() {}
    suspend fun setCameraActive(active: Boolean) {}
    fun updateLatestCameraFrame(jpegBytes: ByteArray?) {}
    suspend fun sendVideoFrame(jpegBytes: ByteArray)
    suspend fun sendTextPrompt(text: String)
    fun interruptCompanionAudio() {}
    suspend fun reconnectNow() {}
}

/** Held by one open dialog. Never persisted or included in a sync event. */
class WatchMediaOffer internal constructor(
    private val offerId: String,
    val expiresInSeconds: Int,
    private val stillCurrent: () -> Boolean,
) {
    private val issuedAt = System.nanoTime()
    private val used = java.util.concurrent.atomic.AtomicBoolean()

    internal fun take(): String? = offerId.takeIf {
        System.nanoTime() - issuedAt < expiresInSeconds * 1_000_000_000L &&
            stillCurrent() && used.compareAndSet(false, true)
    }
}

enum class WatchAccountMode { AUTHORIZED, ANONYMOUS, AUTHORIZATION_CHANGED }

data class WatchSyncEvent(
    val isPlaying: Boolean? = null,
    val positionMs: Long? = null,
    val companionComment: String? = null,
    val companionAudioSpeaking: Boolean = false,
    val mediaUrl: String? = null,
    val requestId: String? = null,
    val audioUrl: String? = null,
    val mediaTitle: String? = null,
    val qualityLabel: String? = null,
    val accountMode: WatchAccountMode? = null,
    val isResolving: Boolean = false,
    val resolvingMessage: String? = null,
    val errorMessage: String? = null,
    val isConnected: Boolean? = null,
    val reconnectingInSeconds: Int? = null,
)

interface WatchDuckingSessionController {
    val events: Flow<WatchSyncEvent>
    val isCompanionSpeaking: StateFlow<Boolean>
    val currentDuckVolume: StateFlow<Float>
    val isConnected: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val reconnectingInSeconds: StateFlow<Int?>
        get() = MutableStateFlow(null)

    suspend fun connect(roomUrl: String)
    suspend fun disconnect()
    val canControlRoom: Boolean get() = false
    fun setWatchVisible(visible: Boolean) {}
    fun setBackgroundKeepAlive(enabled: Boolean) {}
    suspend fun requestMediaAccess(): WatchMediaOffer? = null
    suspend fun resolveMedia(url: String, requestId: String, offer: WatchMediaOffer? = null) {}
    suspend fun sendPlaybackState(
        isPlaying: Boolean,
        positionMs: Long,
        title: String,
        durationMs: Long = 0L,
        source: String = "url",
        playbackRate: Float = 1.0f,
        event: String? = null,
    )
    suspend fun sendComment(
        text: String,
        isPlaying: Boolean = false,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        title: String = "",
        source: String = "url",
        playbackRate: Float = 1.0f,
    )
    fun applyDucking(speaking: Boolean)
    suspend fun reconnectNow() {}
}

data class ImportedBookContent(
    val title: String,
    val fileName: String,
    val mimeType: String,
    val chapters: List<BookChapter>,
    val rawBytes: ByteArray,
)

data class BookChapter(
    val title: String,
    val paragraphs: List<String>,
)

interface BookFileImporter {
    suspend fun importFromUri(uri: Uri): Result<ImportedBookContent>
    suspend fun loadSavedBook(localPath: String): Result<ImportedBookContent>
    suspend fun readOriginal(localPath: String): Result<ByteArray> = loadSavedBook(localPath).map { it.rawBytes }
}

interface LiveUpdatesController {
    fun ensureChannels()
    fun showActiveLiveUpdate(
        id: Int,
        title: String,
        subtitle: String,
        progressPercent: Int?,
        categoryTag: String,
    )
    fun showSegmentedLiveUpdate(
        id: Int,
        title: String,
        subtitle: String,
        progressPercent: Int?,
        categoryTag: String,
        stageHint: String? = null,
        shortCriticalText: String? = null,
    ) {
        showActiveLiveUpdate(
            id = id,
            title = title,
            subtitle = subtitle,
            progressPercent = progressPercent,
            categoryTag = categoryTag,
        )
    }
    fun cancelLiveUpdate(id: Int)
    fun updateLiveUpdatePolicy(pairingId: String, enabled: Boolean) {}
    fun refreshActiveNotifications() {}
    fun isPromotedNotificationSupported(): Boolean
}

data class SystemPermissionSnapshot(
    val hasUsageAccessPermission: Boolean = false,
    val hasNotificationListenerPermission: Boolean = false,
    val hasHealthConnectPermission: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val hasBackgroundLocationPermission: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val hasActivityRecognitionPermission: Boolean = false,
    val hasStepCounterSensor: Boolean = false,
    val hasHealthStepsPermission: Boolean = false,
)

interface SystemPermissionChecker {
    suspend fun checkAll(): SystemPermissionSnapshot
}

object NoOpSystemPermissionChecker : SystemPermissionChecker {
    override suspend fun checkAll(): SystemPermissionSnapshot = SystemPermissionSnapshot()
}

interface TravelCompanionController {
    val travelState: StateFlow<TravelLiveSnapshot>
    suspend fun refreshTripPlan(): GatewayResult<TripPlan?> = GatewayResult.Success(null)
    suspend fun saveTripPlan(plan: TripPlan): GatewayResult<TripPlan> = GatewayResult.Success(plan)
    suspend fun clearTripPlan(): GatewayResult<Boolean> = GatewayResult.Success(true)
    suspend fun editTripPlan(plan: TripPlan?, version: String): GatewayResult<Boolean> =
        GatewayResult.Error("当前无法编辑行程")
    suspend fun resolveTripPlan(version: String, useLocal: Boolean): GatewayResult<Boolean> =
        GatewayResult.Error("请刷新行程后重试")
    suspend fun setReactionMode(mode: TravelReactionMode) {}
    suspend fun replayPendingQueueNow(): Int = 0
}

object NoOpTravelCompanionController : TravelCompanionController {
    override val travelState: StateFlow<TravelLiveSnapshot> = MutableStateFlow(TravelLiveSnapshot())
}

enum class TogetherMediaSessionKind(val wireValue: String) {
    VOICE_CALL("voice_call"),
    WATCH_AUDIO("watch_audio");

    companion object {
        fun fromWire(raw: String?): TogetherMediaSessionKind? =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) }
    }
}

interface TogetherMediaServiceController {
    fun startVoiceCall(
        roleName: String,
        isMuted: Boolean,
        listenOnly: Boolean,
        isAppInForeground: Boolean = true,
    ): Boolean = false

    fun updateVoiceCall(
        roleName: String,
        isMuted: Boolean,
        statusSubtitle: String? = null,
    ) {}

    fun startWatchAudio(
        roleName: String,
        mediaTitle: String,
        isPlaying: Boolean,
        isAppInForeground: Boolean = true,
    ): Boolean = false

    fun updateWatchAudio(
        roleName: String,
        mediaTitle: String,
        isPlaying: Boolean,
    ) {}

    fun stopSession(kind: TogetherMediaSessionKind? = null) {}

    fun isActive(kind: TogetherMediaSessionKind): Boolean = false
}

object NoOpTogetherMediaServiceController : TogetherMediaServiceController
