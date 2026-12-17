package com.companion.space.feature.moment

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.asSharePreview
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.MomentLocationPayload
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.notebook.NotebookMediaStorage
import com.companion.space.ui.navigation.MapExperienceGate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

enum class MomentCaptureMode {
    PHOTO,
    VOICE,
}

/**
 * Pure JVM-testable policy detecting when a paired server (e.g., pure upstream S1 V1 gateway)
 * does not expose `POST /moment`, allowing seamless local fallback into the Moments Notebook.
 */
object MomentFallbackPolicy {
    private val UNSUPPORTED_ERROR_CODES = setOf(
        "moment_unsupported",
        "endpoint_not_found",
        "feature_unsupported",
        "upgrade_required",
        "v2_required",
        "not_implemented",
        "route_not_found",
    )

    /**
     * Authoritative machine-readable check (`httpCode` + `errorCode`, zero Chinese prose guessing)
     * detecting when a paired legacy server does not expose `POST /moment`.
     */
    fun isServerMomentUnsupported(error: GatewayResult.Error): Boolean {
        if (error.httpCode in setOf(404, 405, 501)) return true
        val errCode = error.errorCode.trim().lowercase()
        return errCode in UNSUPPORTED_ERROR_CODES
    }

    fun resolveEffectivePinToMap(
        effectiveMapEnabled: Boolean,
        requestedPinToMap: Boolean,
    ): Boolean = effectiveMapEnabled && requestedPinToMap
}

data class MomentUiState(
    val roleName: String = "伙伴",
    val mode: MomentCaptureMode = MomentCaptureMode.PHOTO,
    val caption: String = "",
    val selectedPhotoUri: Uri? = null,
    val recordedVoicePath: String? = null,
    val voiceDurationMs: Long = 0L,
    val isRecordingVoice: Boolean = false,
    val attachLocation: Boolean = false,
    val pinToMap: Boolean = false,
    val saveToNotebook: Boolean = true,
    val effectiveMapEnabled: Boolean = false,
    val locationPreview: String = "",
    val preview: MomentLocationPayload? = null,
    val pairingId: String = "",
    val grantId: String = "",
    val weatherTag: String = "",
    val isSending: Boolean = false,
    val statusMessage: String? = null,
    val sentSuccess: Boolean = false,
    val savedLocalFallback: Boolean = false,
    val recentMoments: List<MomentHistoryRecord> = emptyList(),
)

private data class MomentDraftState(
    val selectedLocation: MomentLocationPayload? = null,
    val selectedGrant: String = "",
    val selectedWeather: String = "",
    val mode: MomentCaptureMode = MomentCaptureMode.PHOTO,
    val caption: String = "",
    val selectedPhotoUri: Uri? = null,
    val recordedVoicePath: String? = null,
    val voiceDurationMs: Long = 0L,
    val isRecordingVoice: Boolean = false,
    val attachLocation: Boolean = false,
    val pinToMap: Boolean = false,
    val saveToNotebook: Boolean = true,
    val isSending: Boolean = false,
    val statusMessage: String? = null,
    val sentSuccess: Boolean = false,
    val savedLocalFallback: Boolean = false,
)

private data class MomentContextBundle(
    val presence: CompanionPresence,
    val gatewayStatus: GatewayStatusData?,
    val location: LocationSnapshot?,
    val gateMapEnabled: Boolean,
    val serverCapabilities: ServerCapabilities,
)

@HiltViewModel
class MomentViewModel private constructor(
    private val appContext: Context?,
    private val momentRepository: MomentRepository,
    private val localJournalRepository: LocalJournalRepository,
    private val companionRepository: CompanionRepository,
    private val locationRepository: LocationRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext appContext: Context,
        momentRepository: MomentRepository,
        localJournalRepository: LocalJournalRepository,
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        hapticEngine: HapticFeedbackEngine,
    ) : this(
        appContext = appContext,
        momentRepository = momentRepository,
        localJournalRepository = localJournalRepository,
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        privacySettingsRepository = privacySettingsRepository,
        hapticEngine = hapticEngine,
        ioDispatcher = Dispatchers.IO,
    )

    private val draft = MutableStateFlow(MomentDraftState())
    private var sending: kotlinx.coroutines.Job? = null

    fun cancelSending() {
        sending?.cancel()
    }

    private val contextBundle = combine(
        companionRepository.presence,
        companionRepository.gatewayStatus,
        locationRepository.latestSnapshot,
        companionRepository.effectiveMapEnabled,
        companionRepository.serverCapabilities,
    ) { presence, gwStatus, location, gateMapEnabled, serverCaps ->
        MomentContextBundle(
            presence = presence,
            gatewayStatus = gwStatus,
            location = location,
            gateMapEnabled = gateMapEnabled,
            serverCapabilities = serverCaps,
        )
    }

    val uiState: StateFlow<MomentUiState> = combine(
        draft,
        contextBundle,
        privacySettingsRepository.settings,
        momentRepository.recentMoments.onStart { emit(emptyList()) },
    ) { d: MomentDraftState, ctx: MomentContextBundle, settings, recents ->
        val role = settings.customRoleAlias.trim()
            .ifBlank { ctx.presence.roleName.trim() }
            .ifBlank { "伙伴" }
        val weatherTag = buildString {
            val label = ctx.presence.weather.label.trim()
            if (label.isNotBlank()) append(label)
            ctx.presence.weather.temperatureC?.let {
                if (isNotEmpty()) append(" ")
                append("${it.toInt()}°C")
            }
        }
        val effectiveMap = when {
            settings.mapFeatureMode == MapFeatureMode.PURE_COMPANION -> false
            settings.mapFeatureMode == MapFeatureMode.FULL_MAP -> true
            ctx.serverCapabilities.statusProbed -> ctx.gateMapEnabled
            else -> ctx.gateMapEnabled || MapExperienceGate.resolveServerMapAvailable(
                gatewayStatus = ctx.gatewayStatus,
                presence = ctx.presence,
            )
        }
        val locationAllowed = settings.effectiveLocationShareMode != LocationShareMode.OFF &&
            !settings.isLocationStealthActive()
        val selected = d.selectedLocation?.takeIf { locationAllowed && d.selectedGrant == settings.locationGrantId }
        val preview = selected ?: ctx.location?.takeIf { locationAllowed }?.asSharePreview()
        MomentUiState(
            pairingId = settings.pairingId,
            grantId = settings.locationGrantId,
            preview = preview,
            roleName = role,
            mode = d.mode,
            caption = d.caption,
            selectedPhotoUri = d.selectedPhotoUri,
            recordedVoicePath = d.recordedVoicePath,
            voiceDurationMs = d.voiceDurationMs,
            isRecordingVoice = d.isRecordingVoice,
            attachLocation = d.attachLocation && selected != null,
            pinToMap = MomentFallbackPolicy.resolveEffectivePinToMap(effectiveMap, d.pinToMap),
            saveToNotebook = d.saveToNotebook,
            effectiveMapEnabled = effectiveMap,
            locationPreview = preview?.label.orEmpty(),
            weatherTag = if (selected != null) d.selectedWeather else weatherTag,
            isSending = d.isSending,
            statusMessage = d.statusMessage,
            sentSuccess = d.sentSuccess,
            savedLocalFallback = d.savedLocalFallback,
            recentMoments = recents,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MomentUiState(),
    )

    fun setMode(mode: MomentCaptureMode) {
        if (draft.value.isSending) return
        draft.update { it.copy(mode = mode, statusMessage = null) }
    }

    fun updateCaption(value: String) {
        if (draft.value.isSending) return
        draft.update { it.copy(caption = value, statusMessage = null) }
    }

    fun setPhotoUri(uri: Uri?) {
        if (draft.value.isSending) return
        draft.update {
            it.copy(
                mode = MomentCaptureMode.PHOTO,
                selectedPhotoUri = uri,
                statusMessage = null,
            )
        }
    }

    fun setVoiceRecordingState(isRecording: Boolean, durationMs: Long = draft.value.voiceDurationMs) {
        if (draft.value.isSending) return
        draft.update {
            it.copy(
                isRecordingVoice = isRecording,
                voiceDurationMs = durationMs,
            )
        }
    }

    fun setRecordedVoice(path: String?, durationMs: Long) {
        if (draft.value.isSending) return
        draft.update {
            it.copy(
                mode = MomentCaptureMode.VOICE,
                recordedVoicePath = path,
                voiceDurationMs = durationMs,
                isRecordingVoice = false,
                statusMessage = null,
            )
        }
    }

    fun setAttachLocation(attach: Boolean) {
        if (draft.value.isSending) return
        val current = uiState.value
        val preview = current.preview?.takeIf { attach }
        draft.update {
            it.copy(
                attachLocation = preview != null, selectedLocation = preview,
                selectedGrant = if (attach) current.grantId else "",
                selectedWeather = if (attach) current.weatherTag else "",
            )
        }
    }

    fun clearShareOptions() {
        draft.update {
            it.copy(attachLocation = false, pinToMap = false, selectedLocation = null,
                selectedGrant = "", selectedWeather = "", isRecordingVoice = false)
        }
    }

    fun setPinToMap(pin: Boolean) {
        if (draft.value.isSending) return
        draft.update { it.copy(pinToMap = pin) }
    }

    fun setSaveToNotebook(save: Boolean) {
        if (draft.value.isSending) return
        draft.update { it.copy(saveToNotebook = save) }
    }

    fun resetSentFlag() {
        draft.update { it.copy(sentSuccess = false, savedLocalFallback = false, statusMessage = null) }
    }

    fun sendMoment(effectiveMapEnabledOverride: Boolean? = null) {
        val current = draft.value
        if (current.isSending || current.isRecordingVoice) return
        val ui = uiState.value
        val photo = current.selectedPhotoUri?.takeIf { current.mode == MomentCaptureMode.PHOTO }
        val voice = current.recordedVoicePath?.takeIf { current.mode == MomentCaptureMode.VOICE && it.isNotBlank() }
        val caption = current.caption.trim()
        if (photo == null && voice == null && caption.isBlank()) {
            draft.update { it.copy(statusMessage = "请先选择照片、录制语音或写下一句话") }
            return
        }
        if (caption.length > 1500) {
            draft.update { it.copy(statusMessage = "文字超过 1500 字，请精简后再分享") }
            return
        }
        val selected = current.selectedLocation?.takeIf { ui.attachLocation && it.isRecent() }
        val pin = (effectiveMapEnabledOverride ?: ui.effectiveMapEnabled) && ui.pinToMap
        val now = System.currentTimeMillis()
        draft.update { it.copy(isSending = true, statusMessage = null, savedLocalFallback = false) }
        sending = viewModelScope.launch {
            var noteId = 0L
            var imagePath = ""
            var copiedVoice = ""
            var saved = false
            try {
                if (photo != null) {
                    imagePath = appContext?.let { NotebookMediaStorage.copyPickedPhotoToLocal(it, photo) }.orEmpty()
                    if (imagePath.isBlank()) throw java.io.IOException()
                }
                val audioPath = if (voice != null && current.saveToNotebook) copyVoiceToNotesMedia(voice) else voice.orEmpty()
                if (audioPath != voice) copiedVoice = audioPath
                val attachment = NotebookMediaStorage.encodeAttachmentForMoment(imagePath, audioPath)
                if ((photo != null || voice != null) && attachment == null) {
                    draft.update { it.copy(statusMessage = "附件无法读取或超过 3 MB，请重新选择") }
                    return@launch
                }
                val kind = when {
                    photo != null -> "photo"
                    voice != null -> "voice"
                    else -> "text"
                }
                val request = MomentUploadRequest(
                    kind = kind,
                    caption = caption,
                    mediaBase64 = attachment?.first,
                    mimeType = attachment?.second,
                    durationMs = if (voice != null) current.voiceDurationMs else 0L,
                    capturedAt = now / 1000.0,
                    location = selected,
                    weatherHint = current.selectedWeather.takeIf { selected != null }.orEmpty(),
                    pinToMap = pin,
                    mediaType = when (kind) {
                        "photo" -> "image"
                        "voice" -> "audio"
                        else -> null
                    },
                    audioBase64 = attachment?.first?.takeIf { voice != null },
                    pairingId = ui.pairingId,
                    locationGrantId = ui.grantId,
                )
                val result = if (current.saveToNotebook) {
                    val entry = DiaryEntry(
                        title = caption.lineSequence().first().take(24).ifBlank {
                            if (photo != null) "此刻留影" else "此刻语音"
                        },
                        content = caption,
                        moodEmoji = if (photo != null) "☀️" else "✨",
                        authorRole = ui.roleName,
                        createdAtMs = now,
                        tagsCsv = "此刻",
                        weatherLabel = request.weatherHint,
                        locationLabel = selected?.label.orEmpty(),
                        imageUri = imagePath,
                        audioUri = audioPath,
                    )
                    val id = localJournalRepository.upsert(entry)
                    check(id > 0)
                    saved = true
                    noteId = id
                    momentRepository.sendDiary(entry.copy(id = id), request)
                } else momentRepository.sendMoment(request)

                val receipt = (result as? GatewayResult.Success)?.data
                val unsupported = receipt?.isSavedLocalOnly == true ||
                    (result is GatewayResult.Error && MomentFallbackPolicy.isServerMomentUnsupported(result))
                val delivered = receipt?.confirmedChat == true
                val status = when {
                    unsupported && saved -> "小屋暂不支持直传，已保存在「时光」手记中"
                    unsupported -> "小屋暂不支持直传，请选择留存手记后再试"
                    receipt != null -> receipt.receiptLabel(pin) + if (receipt.historySaved) "" else "，本机历史保存失败"
                    result is GatewayResult.Error -> result.message
                    else -> "请核对分享状态"
                }
                hapticEngine.perform(if (delivered) HapticEmotion.MOMENT_SENT else HapticEmotion.TAB_TICK)
                if ((saved || delivered) && voice != null && appContext != null) {
                    withContext(ioDispatcher) {
                        val file = File(voice)
                        if (file.parentFile == appContext.cacheDir && file.name.startsWith("voice-moment-")) file.delete()
                    }
                }
                draft.update {
                    if (saved || delivered) MomentDraftState(
                        saveToNotebook = current.saveToNotebook, statusMessage = status,
                        sentSuccess = delivered || (saved && unsupported), savedLocalFallback = saved && !delivered,
                    ) else it.copy(isSending = false, statusMessage = status)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                if (noteId > 0L) withContext(kotlinx.coroutines.NonCancellable) {
                    momentRepository.cancelDiary(noteId)
                }
                draft.update { it.copy(statusMessage = "已停止发送，已发出的内容无法撤回") }
                throw cancel
            } catch (_: Exception) {
                val message = if (saved) "手记已保存，请先核对送达状态" else "保存失败，已保留草稿，请检查附件和存储空间"
                draft.update { it.copy(statusMessage = message) }
            } finally {
                if (!saved) withContext(kotlinx.coroutines.NonCancellable + ioDispatcher) {
                    NotebookMediaStorage.deleteLocalFileSafely(imagePath)
                    NotebookMediaStorage.deleteLocalFileSafely(copiedVoice)
                }
                draft.update { it.copy(isSending = false) }
            }
        }
    }

    private suspend fun copyVoiceToNotesMedia(sourcePath: String): String = withContext(ioDispatcher) {
        val src = File(sourcePath)
        require(src.isFile && src.length() in 1L..3L * 1024 * 1024)
        val ctx = appContext ?: return@withContext sourcePath
        val dest = NotebookMediaStorage.newVoiceMemoFile(ctx)
        src.copyTo(dest, overwrite = false)
        dest.absolutePath
    }

    companion object {
        internal fun createForTest(
            momentRepository: MomentRepository,
            localJournalRepository: LocalJournalRepository,
            companionRepository: CompanionRepository,
            locationRepository: LocationRepository,
            privacySettingsRepository: PrivacySettingsRepository,
            hapticEngine: HapticFeedbackEngine,
            appContext: Context? = null,
            ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        ): MomentViewModel = MomentViewModel(
            appContext = appContext,
            momentRepository = momentRepository,
            localJournalRepository = localJournalRepository,
            companionRepository = companionRepository,
            locationRepository = locationRepository,
            privacySettingsRepository = privacySettingsRepository,
            hapticEngine = hapticEngine,
            ioDispatcher = ioDispatcher,
        )
    }
}
