package com.companion.space.feature.notebook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.MomentLocationPayload
import com.companion.space.core.model.asSharePreview
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class NoteEditorUiState(
    val noteId: Long = 0L,
    val isLoaded: Boolean = false,
    val roleName: String = "伙伴",
    val pairingId: String = "",
    val title: String = "",
    val content: String = "",
    val moodEmoji: String = "🌿",
    val tags: List<String> = emptyList(),
    val weatherLabel: String = "",
    val locationLabel: String = "",
    val preview: MomentLocationPayload? = null,
    val shareLocation: Boolean = false,
    val locationGrantId: String = "",
    val imageUri: String = "",
    val audioUri: String = "",
    val isPinned: Boolean = false,
    val isDraft: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val syncedAtMs: Long = 0L,
    val syncMomentId: String = "",
    val saveStatusText: String = "本机手记",
    val isSharing: Boolean = false,
    val feedbackMessage: String? = null,
    val isDeleted: Boolean = false,
) {
    val wordCount: Int
        get() = DiaryEntry.countNoteWords(title, content)

    val hasMeaningfulContent: Boolean
        get() = title.isNotBlank() || content.isNotBlank() || imageUri.isNotBlank() || audioUri.isNotBlank()

    val syncStatus: NoteSyncStatus
        get() = when {
            syncedAtMs > 0L -> NoteSyncStatus.SYNCED
            syncMomentId == DiaryEntry.PENDING_SYNC_MARKER -> NoteSyncStatus.PENDING_SYNC
            else -> NoteSyncStatus.LOCAL_ONLY
        }
}

@HiltViewModel
class NoteEditorViewModel @Inject constructor(
    private val localJournalRepository: LocalJournalRepository,
    private val momentRepository: MomentRepository,
    private val companionRepository: CompanionRepository,
    private val locationRepository: LocationRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NoteEditorUiState())
    val uiState: StateFlow<NoteEditorUiState> = _uiState.asStateFlow()

    private val saveMutex = Mutex()
    private var autoSaveJob: Job? = null
    private var loadedForId: Long? = null
    private var savedNote: DiaryEntry? = null
    private var editVersion = 0L
    private var savedVersion = 0L
    private var loadJob: Job? = null

    fun loadNote(rawNoteId: Long) {
        if (loadedForId == rawNoteId && _uiState.value.isLoaded) return
        loadedForId = rawNoteId
        loadJob?.cancel()
        autoSaveJob?.cancel()
        savedNote = null
        editVersion = 0L
        savedVersion = 0L
        _uiState.value = NoteEditorUiState()
        loadJob = viewModelScope.launch {
            val settings = runCatching { privacySettingsRepository.settings.first() }.getOrNull()
            val presence = companionRepository.presence.value
            val role = settings?.customRoleAlias?.trim().orEmpty()
                .ifBlank { presence.roleName.trim() }
                .ifBlank { "伙伴" }

            val preview = locationRepository.latestSnapshot.value?.takeIf {
                settings != null && settings.effectiveLocationShareMode != LocationShareMode.OFF &&
                    !settings.isLocationStealthActive()
            }?.asSharePreview()

            if (rawNoteId > 0L) {
                val existing = runCatching { localJournalRepository.getById(rawNoteId) }.getOrNull()
                if (loadedForId != rawNoteId) return@launch
                if (existing != null) {
                    savedNote = existing
                    _uiState.value = NoteEditorUiState(
                        noteId = existing.id,
                        isLoaded = true,
                        roleName = role,
                        pairingId = settings?.pairingId.orEmpty(),
                        title = existing.title,
                        content = existing.content,
                        moodEmoji = existing.moodEmoji.ifBlank { "🌿" },
                        tags = existing.tags,
                        weatherLabel = existing.weatherLabel,
                        locationLabel = existing.locationLabel,
                        preview = preview,
                        locationGrantId = settings?.locationGrantId.orEmpty(),
                        imageUri = existing.imageUri,
                        audioUri = existing.audioUri,
                        isPinned = existing.isPinned,
                        isDraft = existing.isDraft,
                        createdAtMs = existing.createdAtMs,
                        updatedAtMs = existing.effectiveUpdatedAtMs,
                        syncedAtMs = existing.syncedAtMs,
                        syncMomentId = existing.syncMomentId,
                        saveStatusText = existing.deliveryLabel,
                    )
                    return@launch
                }
                _uiState.update { it.copy(feedbackMessage = "没有读到这篇手记，请返回后重试") }
                return@launch
            }

            // New note: auto-attach current weather & city context cleanly (zero hardcoded cities!)
            val now = System.currentTimeMillis()
            val weatherChip = buildString {
                val label = presence.weather.label.trim()
                val temp = presence.weather.temperatureC
                if (label.isNotBlank()) append(label)
                if (temp != null) {
                    if (isNotEmpty()) append(" ")
                    append("${temp.toInt()}°C")
                }
            }
            val locationChip = locationRepository.latestSnapshot.value?.let { snap ->
                snap.resolvedPreview.trim()
                    .ifBlank { snap.label.trim() }
                    .ifBlank { snap.resolvedAmap?.city?.trim().orEmpty() }
            }.orEmpty().ifBlank { presence.userCity.trim() }

            _uiState.value = NoteEditorUiState(
                noteId = 0L,
                isLoaded = true,
                roleName = role,
                pairingId = settings?.pairingId.orEmpty(),
                createdAtMs = now,
                updatedAtMs = now,
                weatherLabel = weatherChip,
                locationLabel = locationChip,
                preview = preview,
                locationGrantId = settings?.locationGrantId.orEmpty(),
                isDraft = true,
                saveStatusText = "自动保存已就绪",
            )
        }
    }

    fun updateTitle(title: String) {
        _uiState.update { it.copy(title = title.take(120), saveStatusText = "正在编辑…") }
        scheduleDebouncedDraftSave()
    }

    fun updateContent(content: String) {
        _uiState.update { it.copy(content = content, saveStatusText = "正在编辑…") }
        scheduleDebouncedDraftSave()
    }

    fun selectMood(emoji: String) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        _uiState.update { it.copy(moodEmoji = emoji, saveStatusText = "正在编辑…") }
        scheduleDebouncedDraftSave()
    }

    fun togglePin() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        _uiState.update { it.copy(isPinned = !it.isPinned) }
        scheduleDebouncedDraftSave()
    }

    fun addTag(rawTag: String) {
        val clean = rawTag.trim().replace(",", "").take(16)
        if (clean.isBlank()) return
        _uiState.update { cur ->
            if (cur.tags.contains(clean) || cur.tags.size >= 8) cur
            else cur.copy(tags = cur.tags + clean, saveStatusText = "正在编辑…")
        }
        scheduleDebouncedDraftSave()
    }

    fun removeTag(tag: String) {
        _uiState.update { cur ->
            cur.copy(tags = cur.tags.filterNot { it == tag }, saveStatusText = "正在编辑…")
        }
        scheduleDebouncedDraftSave()
    }

    fun clearWeatherLabel() {
        _uiState.update { it.copy(weatherLabel = "") }
        scheduleDebouncedDraftSave()
    }

    fun selectLocation(selected: Boolean) {
        _uiState.update { it.copy(shareLocation = selected && it.preview != null) }
    }

    fun clearLocationLabel() {
        _uiState.update { it.copy(locationLabel = "", shareLocation = false, preview = null) }
        scheduleDebouncedDraftSave()
    }

    fun attachImage(localPath: String) {
        if (localPath.isBlank()) return
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        _uiState.update { it.copy(imageUri = localPath, saveStatusText = "已添加图片") }
        scheduleDebouncedDraftSave()
    }

    fun removeImage() {
        _uiState.update { it.copy(imageUri = "") }
        scheduleDebouncedDraftSave()
    }

    fun attachAudio(localPath: String) {
        if (localPath.isBlank()) return
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        _uiState.update { it.copy(audioUri = localPath, saveStatusText = "已添加语音备忘") }
        scheduleDebouncedDraftSave()
    }

    fun removeAudio() {
        _uiState.update { it.copy(audioUri = "") }
        scheduleDebouncedDraftSave()
    }

    private fun scheduleDebouncedDraftSave() {
        editVersion++
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(AUTO_DRAFT_DEBOUNCE_MS)
            persistNow(markAsFinal = false)
        }
    }

    /**
     * Immediate flush invoked on `Lifecycle.Event.ON_PAUSE` and before back navigation.
     */
    fun flushDraftNow(markAsFinal: Boolean = false) {
        autoSaveJob?.cancel()
        viewModelScope.launch {
            withContext(NonCancellable) {
                persistNow(markAsFinal = markAsFinal)
            }
        }
    }

    internal suspend fun persistNow(markAsFinal: Boolean): DiaryEntry? = saveMutex.withLock {
        val cur = _uiState.value
        if (!cur.isLoaded || cur.isDeleted || !cur.hasMeaningfulContent) return@withLock null
        val previous = savedNote
        val revision = editVersion
        if (previous != null && revision == savedVersion && (!markAsFinal || !previous.isDraft)) {
            return@withLock previous
        }
        val now = System.currentTimeMillis()
        val resolvedTitle = cur.title.trim().ifBlank {
            cur.content.trim().lineSequence().firstOrNull()?.take(24)?.trim().orEmpty().ifBlank { "随手一记" }
        }
        val entry = DiaryEntry(
            id = cur.noteId,
            title = resolvedTitle,
            content = cur.content,
            moodEmoji = cur.moodEmoji.ifBlank { "🌿" },
            authorRole = previous?.authorRole ?: cur.roleName,
            createdAtMs = cur.createdAtMs.takeIf { it > 0L } ?: now,
            updatedAtMs = previous?.updatedAtMs ?: now,
            tagsCsv = cur.tags.joinToString(","),
            weatherLabel = cur.weatherLabel,
            locationLabel = cur.locationLabel,
            imageUri = cur.imageUri,
            audioUri = cur.audioUri,
            isPinned = cur.isPinned,
            isDraft = if (markAsFinal) false else cur.isDraft && cur.syncedAtMs == 0L,
            syncedAtMs = cur.syncedAtMs,
            syncMomentId = cur.syncMomentId,
            stableId = previous?.stableId ?: java.util.UUID.randomUUID().toString(),
            delivery = previous?.delivery.orEmpty(),
        )
        if (entry == previous) return@withLock previous
        val changed = entry.copy(
            updatedAtMs = now,
            syncedAtMs = 0L,
            syncMomentId = "",
            delivery = if (previous != null && previous.syncedAtMs > 0L) "modified" else "",
        )
        val savedId = runCatching { localJournalRepository.upsert(changed) }.getOrElse {
            _uiState.update { it.copy(feedbackMessage = "保存失败，已保留当前内容，请重试") }
            return@withLock null
        }
        val finalId = if (savedId > 0L) savedId else cur.noteId
        val savedEntry = changed.copy(id = finalId)
        savedNote = savedEntry
        savedVersion = revision
        _uiState.update {
            it.copy(
                noteId = finalId,
                updatedAtMs = now,
                syncedAtMs = savedEntry.syncedAtMs,
                syncMomentId = savedEntry.syncMomentId,
                isDraft = savedEntry.isDraft,
                saveStatusText = when (savedEntry.syncStatus) {
                    NoteSyncStatus.SYNCED -> "已分享 · 已保存"
                    NoteSyncStatus.PENDING_SYNC -> "待联网发送 · 已保存"
                    NoteSyncStatus.LOCAL_ONLY -> "已自动保存"
                },
            )
        }
        savedEntry
    }

    fun shareToCompanion() {
        val current = _uiState.value
        if (!current.isLoaded || current.isSharing || current.isDeleted) return
        if (!current.hasMeaningfulContent) {
            _uiState.update { it.copy(feedbackMessage = "先写点什么或添张照片再分享吧") }
            return
        }
        if (current.imageUri.isNotBlank() && current.audioUri.isNotBlank()) {
            _uiState.update { it.copy(feedbackMessage = "小屋一次可接收一个附件，请选择照片或语音后再分享") }
            return
        }
        autoSaveJob?.cancel()
        _uiState.update { it.copy(isSharing = true, feedbackMessage = null) }
        val revision = editVersion
        viewModelScope.launch {
            try {
                val note = persistNow(markAsFinal = true) ?: return@launch
                val result = if (note.syncStatus == NoteSyncStatus.PENDING_SYNC) {
                    momentRepository.retryDiary(note.id)
                } else {
                    val attachment = NotebookMediaStorage.encodeAttachmentForMoment(note.imageUri, note.audioUri)
                    if (attachment == null && (note.imageUri.isNotBlank() || note.audioUri.isNotBlank())) {
                        _uiState.update { it.copy(feedbackMessage = "附件无法读取或超过 3 MB，已保留手记") }
                        return@launch
                    }
                    if (revision != editVersion || _uiState.value.isDeleted) {
                        _uiState.update { it.copy(feedbackMessage = "手记已变更，请重新确认分享") }
                        return@launch
                    }
                    val request = NotebookFormatter.buildMomentRequest(
                        entry = note, mediaBase64 = attachment?.first, mimeType = attachment?.second,
                        locationSnapshot = null,
                    ).copy(
                        pairingId = current.pairingId,
                        weatherHint = "",
                        locationGrantId = current.locationGrantId,
                        location = current.preview?.takeIf {
                            current.shareLocation && current.locationLabel.isNotBlank() && it.isRecent()
                        },
                    )
                    if (request.caption.length > 1500) {
                        _uiState.update { it.copy(feedbackMessage = "分享内容超过 1500 字，请精简后再发送，原手记已保留") }
                        return@launch
                    }
                    momentRepository.sendDiary(note, request)
                }
                val status = when (result) {
                    is GatewayResult.Error -> result.message
                    is GatewayResult.Success -> result.data.receiptLabel()
                }
                val delivered = result is GatewayResult.Success && result.data.confirmedChat
                hapticEngine.perform(if (delivered) HapticEmotion.MOMENT_SENT else HapticEmotion.TAB_TICK)
                val stored = localJournalRepository.getById(note.id)
                if (stored != null && revision == editVersion && stored.stableId == note.stableId) {
                    savedNote = stored
                    _uiState.update {
                        it.copy(
                            syncedAtMs = stored.syncedAtMs, syncMomentId = stored.syncMomentId,
                            saveStatusText = stored.deliveryLabel, feedbackMessage = status,
                        )
                    }
                } else _uiState.update { it.copy(feedbackMessage = "上一个版本 · $status") }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _uiState.update { it.copy(feedbackMessage = "暂时无法确认分享结果，请先核对手记") }
            } finally {
                _uiState.update { it.copy(isSharing = false, shareLocation = false) }
            }
        }
    }

    fun stopRetrying() {
        val id = _uiState.value.noteId
        viewModelScope.launch {
            val stopped = momentRepository.cancelDiary(id)
            val note = localJournalRepository.getById(id) ?: return@launch
            if (_uiState.value.noteId != id) return@launch
            savedNote = note
            _uiState.update {
                it.copy(
                    syncedAtMs = note.syncedAtMs, syncMomentId = note.syncMomentId,
                    saveStatusText = note.deliveryLabel,
                    feedbackMessage = if (stopped) "已停止重试，已发出的内容无法撤回" else "发送状态已更新，请核对回执",
                )
            }
        }
    }

    fun saveAndLeave(onSaved: () -> Unit) {
        autoSaveJob?.cancel()
        viewModelScope.launch {
            val state = _uiState.value
            if (!state.isLoaded || state.isDeleted || !state.hasMeaningfulContent || persistNow(false) != null) {
                onSaved()
            }
        }
    }

    fun deleteCurrentNote(onDeleted: () -> Unit) {
        autoSaveJob?.cancel()
        _uiState.update { it.copy(isDeleted = true) }
        viewModelScope.launch {
            val deleted = runCatching {
                saveMutex.withLock {
                    val id = _uiState.value.noteId
                    if (id > 0L) localJournalRepository.deleteById(id)
                }
            }
            if (deleted.isFailure) {
                _uiState.update { it.copy(isDeleted = false, feedbackMessage = "删除失败，原手记已保留") }
                return@launch
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            onDeleted()
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    companion object {
        const val AUTO_DRAFT_DEBOUNCE_MS = 800L
    }
}
