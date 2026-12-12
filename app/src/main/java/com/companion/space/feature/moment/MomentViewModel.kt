package com.companion.space.feature.moment

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocationSnapshot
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
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import kotlin.math.max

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
    val weatherTag: String = "",
    val isSending: Boolean = false,
    val statusMessage: String? = null,
    val sentSuccess: Boolean = false,
    val savedLocalFallback: Boolean = false,
    val recentMoments: List<MomentHistoryRecord> = emptyList(),
)

private data class MomentDraftState(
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
        MomentUiState(
            roleName = role,
            mode = d.mode,
            caption = d.caption,
            selectedPhotoUri = d.selectedPhotoUri,
            recordedVoicePath = d.recordedVoicePath,
            voiceDurationMs = d.voiceDurationMs,
            isRecordingVoice = d.isRecordingVoice,
            attachLocation = d.attachLocation,
            pinToMap = MomentFallbackPolicy.resolveEffectivePinToMap(effectiveMap, d.pinToMap),
            saveToNotebook = d.saveToNotebook,
            effectiveMapEnabled = effectiveMap,
            locationPreview = ctx.location?.takeIf { it.available }?.resolvedPreview.orEmpty(),
            weatherTag = weatherTag,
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
        draft.update { it.copy(mode = mode, statusMessage = null) }
    }

    fun updateCaption(value: String) {
        draft.update { it.copy(caption = value, statusMessage = null) }
    }

    fun setPhotoUri(uri: Uri?) {
        draft.update {
            it.copy(
                mode = MomentCaptureMode.PHOTO,
                selectedPhotoUri = uri,
                statusMessage = null,
            )
        }
    }

    fun setVoiceRecordingState(isRecording: Boolean, durationMs: Long = draft.value.voiceDurationMs) {
        draft.update {
            it.copy(
                isRecordingVoice = isRecording,
                voiceDurationMs = durationMs,
            )
        }
    }

    fun setRecordedVoice(path: String?, durationMs: Long) {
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
        draft.update { it.copy(attachLocation = attach) }
    }

    fun setPinToMap(pin: Boolean) {
        draft.update { it.copy(pinToMap = pin) }
    }

    fun setSaveToNotebook(save: Boolean) {
        draft.update { it.copy(saveToNotebook = save) }
    }

    fun resetSentFlag() {
        draft.update { it.copy(sentSuccess = false, savedLocalFallback = false, statusMessage = null) }
    }

    fun sendMoment(effectiveMapEnabledOverride: Boolean? = null) {
        val current = draft.value
        if (current.isSending) return
        val hasPhoto = current.mode == MomentCaptureMode.PHOTO && current.selectedPhotoUri != null
        val hasVoice = current.mode == MomentCaptureMode.VOICE && !current.recordedVoicePath.isNullOrBlank()
        val hasCaption = current.caption.trim().isNotBlank()

        if (!hasPhoto && !hasVoice && !hasCaption) {
            draft.update { it.copy(statusMessage = "请先拍一张照片、录一段语音，或写下一句话") }
            return
        }

        val currentUi = uiState.value
        val effectiveMap = effectiveMapEnabledOverride ?: currentUi.effectiveMapEnabled
        val effectivePinToMap = MomentFallbackPolicy.resolveEffectivePinToMap(
            effectiveMapEnabled = effectiveMap,
            requestedPinToMap = current.pinToMap,
        )

        viewModelScope.launch {
            draft.update {
                it.copy(
                    isSending = true,
                    statusMessage = null,
                    sentSuccess = false,
                    savedLocalFallback = false,
                )
            }
            val (kind, encodedMedia, mimeType) = if (hasPhoto || hasVoice) {
                withContext(ioDispatcher) {
                    if (hasPhoto) {
                        val b64 = encodePhotoUriToBase64(current.selectedPhotoUri!!)
                        Triple("photo", b64, "image/jpeg")
                    } else {
                        val b64 = encodeVoiceFileToBase64(current.recordedVoicePath!!)
                        Triple("voice", b64, "audio/mp4")
                    }
                }
            } else {
                Triple("text", null, null)
            }

            if ((hasPhoto || hasVoice) && encodedMedia.isNullOrBlank()) {
                draft.update {
                    it.copy(
                        isSending = false,
                        statusMessage = "读取本地媒体失败，请重新选择或录制",
                    )
                }
                return@launch
            }

            val locSnap = locationRepository.latestSnapshot.value
            val locPayload = if (current.attachLocation && locSnap != null && locSnap.available) {
                MomentLocationPayload(
                    latitude = locSnap.exactLatitude ?: locSnap.latitude,
                    longitude = locSnap.exactLongitude ?: locSnap.longitude,
                    coordSystem = locSnap.coordSystem.ifBlank { "wgs84" },
                    label = locSnap.resolvedPreview,
                )
            } else {
                null
            }

            val voiceDurationMs = if (kind == "voice") current.voiceDurationMs else 0L
            val voiceDurationSec = if (kind == "voice" && voiceDurationMs > 0L) {
                kotlin.math.round((voiceDurationMs / 1000.0) * 10.0) / 10.0
            } else {
                null
            }
            val request = MomentUploadRequest(
                kind = kind,
                caption = current.caption.trim(),
                mediaBase64 = encodedMedia,
                mimeType = mimeType,
                durationMs = voiceDurationMs,
                durationSeconds = voiceDurationSec,
                capturedAt = System.currentTimeMillis() / 1000.0,
                location = locPayload,
                weatherHint = currentUi.weatherTag,
                pinToMap = effectivePinToMap,
                deliverToChat = true,
                mediaType = when (kind) {
                    "voice" -> "audio"
                    "photo" -> "image"
                    else -> null
                },
                audioBase64 = if (kind == "voice") encodedMedia else null,
                audioDurationSec = voiceDurationSec,
            )

            when (val result = momentRepository.sendMoment(request)) {
                is GatewayResult.Success -> {
                    if (result.data.isSavedLocalOnly) {
                        // Graceful degradation when server does not expose /moment (S1 upstream):
                        // persist directly into「时光」notebook locally with warm confirmation.
                        saveMomentToLocalNotebook(
                            draftState = current,
                            roleName = currentUi.roleName,
                            weatherTag = currentUi.weatherTag,
                            locationLabel = locPayload?.label.orEmpty(),
                            syncMomentId = "",
                            markSynced = false,
                        )
                        hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                        draft.update {
                            MomentDraftState(
                                pinToMap = false,
                                attachLocation = it.attachLocation,
                                saveToNotebook = it.saveToNotebook,
                                statusMessage = "当前电脑端暂不支持此刻直传，已为你温柔保存在「时光」手记中",
                                sentSuccess = true,
                                savedLocalFallback = true,
                            )
                        }
                    } else {
                        if (current.saveToNotebook) {
                            saveMomentToLocalNotebook(
                                draftState = current,
                                roleName = currentUi.roleName,
                                weatherTag = currentUi.weatherTag,
                                locationLabel = locPayload?.label.orEmpty(),
                                syncMomentId = result.data.momentId.ifBlank { "mom_${System.currentTimeMillis()}" },
                                markSynced = true,
                            )
                        }
                        hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                        val suffix = when {
                            effectiveMap && result.data.pinnedToMap -> "，并已留存在地图照片墙"
                            current.saveToNotebook -> "，已同步收进「时光」手记"
                            else -> ""
                        }
                        draft.update {
                            MomentDraftState(
                                pinToMap = it.pinToMap,
                                attachLocation = it.attachLocation,
                                saveToNotebook = it.saveToNotebook,
                                statusMessage = "已发给${currentUi.roleName}$suffix",
                                sentSuccess = true,
                            )
                        }
                    }
                }

                is GatewayResult.Error -> {
                    val isUnsupported = MomentFallbackPolicy.isServerMomentUnsupported(result)
                    if (isUnsupported) {
                        // Graceful degradation for S1 pure-upstream gateways: save locally into「时光」with ZERO harsh error!
                        saveMomentToLocalNotebook(
                            draftState = current,
                            roleName = currentUi.roleName,
                            weatherTag = currentUi.weatherTag,
                            locationLabel = locPayload?.label.orEmpty(),
                            syncMomentId = "",
                            markSynced = false,
                        )
                        hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                        draft.update {
                            MomentDraftState(
                                pinToMap = false,
                                attachLocation = it.attachLocation,
                                saveToNotebook = it.saveToNotebook,
                                statusMessage = "当前电脑端暂不支持此刻直传，已为你温柔保存在「时光」手记中",
                                sentSuccess = true,
                                savedLocalFallback = true,
                            )
                        }
                    } else if (current.saveToNotebook) {
                        saveMomentToLocalNotebook(
                            draftState = current,
                            roleName = currentUi.roleName,
                            weatherTag = currentUi.weatherTag,
                            locationLabel = locPayload?.label.orEmpty(),
                            syncMomentId = DiaryEntry.PENDING_SYNC_MARKER,
                            markSynced = false,
                        )
                        hapticEngine.perform(HapticEmotion.TAB_TICK)
                        draft.update {
                            MomentDraftState(
                                pinToMap = it.pinToMap,
                                attachLocation = it.attachLocation,
                                saveToNotebook = it.saveToNotebook,
                                statusMessage = "暂未连上电脑端小屋，已先帮你温柔存进「时光」手记",
                                sentSuccess = true,
                                savedLocalFallback = true,
                            )
                        }
                    } else {
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                        draft.update {
                            it.copy(
                                isSending = false,
                                statusMessage = result.message.ifBlank { "发送失败，请检查电脑端连接" },
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun saveMomentToLocalNotebook(
        draftState: MomentDraftState,
        roleName: String,
        weatherTag: String,
        locationLabel: String,
        syncMomentId: String,
        markSynced: Boolean,
    ) {
        val nowMs = System.currentTimeMillis()
        val copiedPhotoPath = if (draftState.mode == MomentCaptureMode.PHOTO && draftState.selectedPhotoUri != null && appContext != null) {
            NotebookMediaStorage.copyPickedPhotoToLocal(appContext, draftState.selectedPhotoUri).orEmpty()
        } else {
            ""
        }
        val copiedVoicePath = if (draftState.mode == MomentCaptureMode.VOICE && !draftState.recordedVoicePath.isNullOrBlank()) {
            copyVoiceToNotesMedia(draftState.recordedVoicePath)
        } else {
            ""
        }
        val cleanCaption = draftState.caption.trim()
        val resolvedTitle = when {
            cleanCaption.isNotBlank() -> cleanCaption.lineSequence().first().take(24)
            copiedPhotoPath.isNotBlank() || draftState.selectedPhotoUri != null -> "此刻留影"
            copiedVoicePath.isNotBlank() || !draftState.recordedVoicePath.isNullOrBlank() -> "此刻语音"
            else -> "此刻片段"
        }
        val mood = when {
            copiedPhotoPath.isNotBlank() || draftState.selectedPhotoUri != null -> "☀️"
            copiedVoicePath.isNotBlank() || !draftState.recordedVoicePath.isNullOrBlank() -> "🎵"
            else -> "✨"
        }
        val entry = DiaryEntry(
            title = resolvedTitle,
            content = cleanCaption,
            moodEmoji = mood,
            authorRole = roleName,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            tagsCsv = "此刻",
            weatherLabel = weatherTag,
            locationLabel = locationLabel,
            imageUri = copiedPhotoPath,
            audioUri = copiedVoicePath,
            isPinned = false,
            isDraft = false,
            syncedAtMs = if (markSynced) nowMs else 0L,
            syncMomentId = syncMomentId,
        )
        runCatching { localJournalRepository.upsert(entry) }
    }

    private suspend fun copyVoiceToNotesMedia(sourcePath: String): String = withContext(ioDispatcher) {
        val src = File(sourcePath)
        if (!src.exists() || src.length() <= 0L) return@withContext ""
        val ctx = appContext ?: return@withContext sourcePath
        runCatching {
            val dest = NotebookMediaStorage.newVoiceMemoFile(ctx)
            src.copyTo(dest, overwrite = true)
            dest.absolutePath
        }.getOrDefault(sourcePath)
    }

    private fun encodePhotoUriToBase64(uri: Uri): String? = runCatching {
        val ctx = appContext ?: return null
        val rawBytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return null
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: return Base64.encodeToString(rawBytes, Base64.NO_WRAP)
        val maxDim = 1280
        val longest = max(decoded.width, decoded.height)
        val scaled = if (longest > maxDim) {
            val ratio = maxDim.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * ratio).toInt().coerceAtLeast(1),
                (decoded.height * ratio).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            decoded
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }.getOrNull()

    private fun encodeVoiceFileToBase64(path: String): String? = runCatching {
        val file = File(path)
        if (!file.exists()) return null
        Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    }.getOrNull()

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
