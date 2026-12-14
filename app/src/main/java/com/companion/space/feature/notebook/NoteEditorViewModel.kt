package com.companion.space.feature.notebook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.moment.MomentFallbackPolicy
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
    val title: String = "",
    val content: String = "",
    val moodEmoji: String = "🌿",
    val tags: List<String> = emptyList(),
    val weatherLabel: String = "",
    val locationLabel: String = "",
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

            if (rawNoteId > 0L) {
                val existing = runCatching { localJournalRepository.getById(rawNoteId) }.getOrNull()
                if (loadedForId != rawNoteId) return@launch
                if (existing != null) {
                    savedNote = existing
                    _uiState.value = NoteEditorUiState(
                        noteId = existing.id,
                        isLoaded = true,
                        roleName = role,
                        title = existing.title,
                        content = existing.content,
                        moodEmoji = existing.moodEmoji.ifBlank { "🌿" },
                        tags = existing.tags,
                        weatherLabel = existing.weatherLabel,
                        locationLabel = existing.locationLabel,
                        imageUri = existing.imageUri,
                        audioUri = existing.audioUri,
                        isPinned = existing.isPinned,
                        isDraft = existing.isDraft,
                        createdAtMs = existing.createdAtMs,
                        updatedAtMs = existing.effectiveUpdatedAtMs,
                        syncedAtMs = existing.syncedAtMs,
                        syncMomentId = existing.syncMomentId,
                        saveStatusText = existing.syncStatus.label,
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
                createdAtMs = now,
                updatedAtMs = now,
                weatherLabel = weatherChip,
                locationLabel = locationChip,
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

    fun clearLocationLabel() {
        _uiState.update { it.copy(locationLabel = "") }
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

    /**
     * 1-tap 「分享给伙伴」:
     * Saves the note locally, attempts to send via [MomentRepository.sendMoment],
     * marks synced on success, or marks `pendingSync` cleanly when offline!
     */
    fun shareToCompanion() {
        val cur = _uiState.value
        if (cur.isSharing) return
        if (!cur.hasMeaningfulContent) {
            _uiState.update { it.copy(feedbackMessage = "先写点什么或添张照片再分享吧") }
            return
        }
        autoSaveJob?.cancel()
        viewModelScope.launch {
            _uiState.update { it.copy(isSharing = true, feedbackMessage = null) }
            val saved = persistNow(markAsFinal = true)
            if (saved == null || saved.id <= 0L) {
                _uiState.update {
                    it.copy(isSharing = false, feedbackMessage = "保存手记失败，请稍后重试")
                }
                return@launch
            }
            val attachment = NotebookMediaStorage.encodeAttachmentForMoment(
                imagePath = saved.imageUri,
                audioPath = saved.audioUri,
            )
            val request = NotebookFormatter.buildMomentRequest(
                entry = saved,
                mediaBase64 = attachment?.first,
                mimeType = attachment?.second,
                locationSnapshot = locationRepository.latestSnapshot.value,
            )
            when (val res = momentRepository.sendMoment(request)) {
                is GatewayResult.Success -> {
                    if (res.data.isSavedLocalOnly) {
                        hapticEngine.perform(HapticEmotion.TAB_TICK)
                        _uiState.update {
                            it.copy(
                                isSharing = false,
                                isDraft = false,
                                saveStatusText = "已保存在本机",
                                feedbackMessage = "当前电脑端暂不支持此刻直传，这篇手记已安全保存在本机「时光」中",
                            )
                        }
                    } else {
                        val now = System.currentTimeMillis()
                        val momentId = res.data.momentId.ifBlank { "mom_$now" }
                        localJournalRepository.markSynced(saved.id, momentId, now)
                        hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                        _uiState.update {
                            it.copy(
                                isSharing = false,
                                isDraft = false,
                                syncedAtMs = now,
                                syncMomentId = momentId,
                                saveStatusText = "已分享给${it.roleName}",
                                feedbackMessage = "已将这篇手记分享给${it.roleName}",
                            )
                        }
                    }
                }
                is GatewayResult.Error -> {
                    val now = System.currentTimeMillis()
                    if (MomentFallbackPolicy.isServerMomentUnsupported(res)) {
                        hapticEngine.perform(HapticEmotion.TAB_TICK)
                        _uiState.update {
                            it.copy(
                                isSharing = false,
                                isDraft = false,
                                saveStatusText = "已保存在本机",
                                feedbackMessage = "当前电脑端暂不支持此刻直传，这篇手记已安全保存在本机「时光」中",
                            )
                        }
                    } else {
                        localJournalRepository.markPendingSync(saved.id, now)
                        hapticEngine.perform(HapticEmotion.TAB_TICK)
                        _uiState.update {
                            it.copy(
                                isSharing = false,
                                isDraft = false,
                                syncedAtMs = 0L,
                                syncMomentId = DiaryEntry.PENDING_SYNC_MARKER,
                                saveStatusText = "待联网发送",
                                feedbackMessage = "当前暂未连通伙伴空间，已保存至本机并加入「待联网发送」队列",
                            )
                        }
                    }
                }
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
