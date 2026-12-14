package com.companion.space.feature.notebook

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.home.AnniversaryCountdown
import com.companion.space.feature.home.AnniversaryCountdownMath
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NotebookUiState(
    val roleName: String = "伙伴",
    val isOnline: Boolean = false,
    val searchQuery: String = "",
    val selectedMoodFilter: String? = null,
    val selectedTagFilter: String? = null,
    val showPendingOnly: Boolean = false,
    val allEntries: List<DiaryEntry> = emptyList(),
    val pinnedEntries: List<DiaryEntry> = emptyList(),
    val dateGroupedEntries: List<Pair<String, List<DiaryEntry>>> = emptyList(),
    val availableTags: List<String> = emptyList(),
    val anniversaries: List<AnniversaryItem> = emptyList(),
    val nearestAnniversary: AnniversaryCountdown? = null,
    val recentMoments: List<MomentHistoryRecord> = emptyList(),
    val memorySummary: CompanionMemorySummary? = null,
    val pendingSyncCount: Int = 0,
    val isBatchSyncing: Boolean = false,
    val feedbackMessage: String? = null,
) {
    val visibleCount: Int
        get() = pinnedEntries.size + dateGroupedEntries.sumOf { it.second.size }
}

private data class NotebookFilterState(
    val searchQuery: String = "",
    val selectedMoodFilter: String? = null,
    val selectedTagFilter: String? = null,
    val showPendingOnly: Boolean = false,
    val isBatchSyncing: Boolean = false,
    val feedbackMessage: String? = null,
)

private data class NotebookContextBundle(
    val roleName: String,
    val isOnline: Boolean,
    val pendingCount: Int,
    val anniversaries: List<AnniversaryItem>,
    val recentMoments: List<MomentHistoryRecord>,
    val memorySummary: CompanionMemorySummary?,
)

@HiltViewModel
class NotebookViewModel private constructor(
    private val localJournalRepository: LocalJournalRepository,
    private val momentRepository: MomentRepository,
    private val authRepository: AuthRepository,
    private val companionRepository: CompanionRepository,
    private val locationRepository: LocationRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val anniversaryDao: AnniversaryDao?,
    private val anniversariesFlow: Flow<List<AnniversaryItem>>,
    private val appContext: Context?,
) : ViewModel() {

    @Inject
    constructor(
        localJournalRepository: LocalJournalRepository,
        momentRepository: MomentRepository,
        authRepository: AuthRepository,
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        hapticEngine: HapticFeedbackEngine,
        anniversaryDao: AnniversaryDao,
        @ApplicationContext appContext: Context,
    ) : this(
        localJournalRepository = localJournalRepository,
        momentRepository = momentRepository,
        authRepository = authRepository,
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        privacySettingsRepository = privacySettingsRepository,
        hapticEngine = hapticEngine,
        anniversaryDao = anniversaryDao,
        anniversariesFlow = anniversaryDao.observeAll().map { list -> list.map { it.toDomain() } },
        appContext = appContext,
    )

    // Backwards-compatible 7-arg constructor preserving existing JUnit tests!
    constructor(
        localJournalRepository: LocalJournalRepository,
        momentRepository: MomentRepository,
        authRepository: AuthRepository,
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        hapticEngine: HapticFeedbackEngine,
    ) : this(
        localJournalRepository = localJournalRepository,
        momentRepository = momentRepository,
        authRepository = authRepository,
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        privacySettingsRepository = privacySettingsRepository,
        hapticEngine = hapticEngine,
        anniversaryDao = null,
        anniversariesFlow = flowOf(emptyList()),
        appContext = null,
    )

    private val searchQueryFlow = MutableStateFlow("")
    private val filterState = MutableStateFlow(NotebookFilterState())

    private val queriedEntriesFlow = searchQueryFlow.flatMapLatest { q ->
        localJournalRepository.search(q)
    }

    private val baseContextFlow = combine(
        authRepository.authState,
        companionRepository.presence,
        privacySettingsRepository.settings,
        localJournalRepository.observePendingSync().onStart { emit(emptyList()) },
    ) { auth, presence, settings, pending ->
        val role = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
        val online = auth.connectionState in setOf(
            ConnectionState.CONNECTED_V2,
            ConnectionState.CONNECTED_V1,
        )
        Triple(role, online, pending.size)
    }

    private val contextBundle = combine(
        baseContextFlow,
        anniversariesFlow.onStart { emit(emptyList()) },
        momentRepository.recentMoments.onStart { emit(emptyList()) },
        companionRepository.memorySummary,
    ) { (role, online, pendingCount), anniversaries, recentMoments, memSummary ->
        NotebookContextBundle(
            roleName = role,
            isOnline = online,
            pendingCount = pendingCount,
            anniversaries = anniversaries,
            recentMoments = recentMoments,
            memorySummary = memSummary,
        )
    }

    init {
        viewModelScope.launch {
            runCatching { companionRepository.refreshMemorySummary() }
        }
    }

    val uiState: StateFlow<NotebookUiState> = combine(
        queriedEntriesFlow,
        localJournalRepository.diaryEntries,
        filterState,
        contextBundle,
    ) { queried, allEntries, filter, ctx ->
        val filtered = queried.filter { entry ->
            val moodMatch = filter.selectedMoodFilter == null || entry.moodEmoji == filter.selectedMoodFilter
            val tagMatch = filter.selectedTagFilter == null || entry.tags.contains(filter.selectedTagFilter)
            val pendingMatch = !filter.showPendingOnly || entry.syncStatus == NoteSyncStatus.PENDING_SYNC
            moodMatch && tagMatch && pendingMatch
        }
        val pinned = filtered.filter { it.isPinned }
        val unpinned = filtered.filterNot { it.isPinned }
        val grouped = NotebookFormatter.groupEntriesByDate(unpinned)
        val tags = allEntries.flatMap { it.tags }.distinct().take(16)
        val nearestAnniversary = AnniversaryCountdownMath.resolveNearest(ctx.anniversaries)

        NotebookUiState(
            roleName = ctx.roleName,
            isOnline = ctx.isOnline,
            searchQuery = filter.searchQuery,
            selectedMoodFilter = filter.selectedMoodFilter,
            selectedTagFilter = filter.selectedTagFilter,
            showPendingOnly = filter.showPendingOnly,
            allEntries = allEntries,
            pinnedEntries = pinned,
            dateGroupedEntries = grouped,
            availableTags = tags,
            anniversaries = ctx.anniversaries,
            nearestAnniversary = nearestAnniversary,
            recentMoments = ctx.recentMoments,
            memorySummary = ctx.memorySummary,
            pendingSyncCount = ctx.pendingCount,
            isBatchSyncing = filter.isBatchSyncing,
            feedbackMessage = filter.feedbackMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NotebookUiState(),
    )

    fun saveAnniversary(item: AnniversaryItem) {
        val cleanTitle = item.title.trim()
        val cleanDate = item.targetDateIso.trim()
        if (cleanTitle.isBlank() || !AnniversaryCountdownMath.isValidIsoDate(cleanDate)) return
        viewModelScope.launch {
            val dao = anniversaryDao
            if (dao != null) {
                dao.upsert(
                    AnniversaryEntity.fromDomain(
                        item.copy(
                            title = cleanTitle,
                            targetDateIso = cleanDate,
                            emoji = item.emoji.trim().ifBlank { "✨" },
                            note = item.note.trim(),
                        ),
                    ),
                )
                val all = dao.getAll().map { it.toDomain() }
                val nearest = AnniversaryCountdownMath.resolveNearest(all)
                appContext?.let { ctx ->
                    nearest?.item?.let { target ->
                        runCatching {
                            WidgetStateStore.updateNextAnniversary(ctx, target.title, target.targetDateIso)
                        }
                    }
                }
            }
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
            filterState.update { it.copy(feedbackMessage = "已保存纪念日「$cleanTitle」") }
        }
    }

    fun onSearchQueryChanged(query: String) {
        searchQueryFlow.value = query
        filterState.update { it.copy(searchQuery = query) }
    }

    fun toggleMoodFilter(mood: String) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        filterState.update {
            it.copy(
                selectedMoodFilter = if (it.selectedMoodFilter == mood) null else mood,
                showPendingOnly = false,
            )
        }
    }

    fun toggleTagFilter(tag: String) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        filterState.update {
            it.copy(selectedTagFilter = if (it.selectedTagFilter == tag) null else tag)
        }
    }

    fun togglePendingOnlyFilter() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        filterState.update { it.copy(showPendingOnly = !it.showPendingOnly) }
    }

    fun clearFilters() {
        searchQueryFlow.value = ""
        filterState.update {
            it.copy(
                searchQuery = "",
                selectedMoodFilter = null,
                selectedTagFilter = null,
                showPendingOnly = false,
            )
        }
    }

    fun togglePin(entry: DiaryEntry) {
        viewModelScope.launch {
            localJournalRepository.togglePin(entry.id, !entry.isPinned)
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun deleteEntry(entry: DiaryEntry) {
        viewModelScope.launch {
            if (runCatching { localJournalRepository.deleteById(entry.id) }.isFailure) {
                filterState.update { it.copy(feedbackMessage = "没有删除这篇手记，请重试") }
                return@launch
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            filterState.update { it.copy(feedbackMessage = "已删除该篇手记") }
        }
    }

    fun syncAllPending() {
        if (filterState.value.isBatchSyncing) return
        viewModelScope.launch {
            filterState.update { it.copy(isBatchSyncing = true, feedbackMessage = null) }
            val pending = localJournalRepository.getPendingSync()
            if (pending.isEmpty()) {
                filterState.update {
                    it.copy(isBatchSyncing = false, feedbackMessage = "所有手记都已同步完毕")
                }
                return@launch
            }
            var successCount = 0
            var failCount = 0
            val loc = locationRepository.latestSnapshot.value
            for (entry in pending) {
                val attachment = NotebookMediaStorage.encodeAttachmentForMoment(
                    imagePath = entry.imageUri,
                    audioPath = entry.audioUri,
                )
                val req = NotebookFormatter.buildMomentRequest(
                    entry = entry,
                    mediaBase64 = attachment?.first,
                    mimeType = attachment?.second,
                    locationSnapshot = loc,
                )
                when (val res = momentRepository.sendMoment(req)) {
                    is GatewayResult.Success -> {
                        val momentId = res.data.momentId.ifBlank { "mom_${System.currentTimeMillis()}" }
                        localJournalRepository.markSynced(entry.id, momentId, System.currentTimeMillis())
                        successCount++
                    }
                    is GatewayResult.Error -> {
                        failCount++
                    }
                }
            }
            hapticEngine.perform(
                if (successCount > 0) HapticEmotion.MOMENT_SENT else HapticEmotion.GENTLE_ALERT,
            )
            val msg = when {
                successCount > 0 && failCount == 0 -> "已将 $successCount 篇待发送手记分享给${uiState.value.roleName}"
                successCount > 0 -> "已发送 $successCount 篇，$failCount 篇将在网络恢复后重试"
                else -> "当前未能连接到伙伴空间，手记仍安全保存在本机待发送队列"
            }
            filterState.update { it.copy(isBatchSyncing = false, feedbackMessage = msg) }
        }
    }

    fun clearFeedback() {
        filterState.update { it.copy(feedbackMessage = null) }
    }

    companion object {
        internal fun createForTest(
            localJournalRepository: LocalJournalRepository,
            momentRepository: MomentRepository,
            authRepository: AuthRepository,
            companionRepository: CompanionRepository,
            locationRepository: LocationRepository,
            privacySettingsRepository: PrivacySettingsRepository,
            hapticEngine: HapticFeedbackEngine,
            anniversaryDao: AnniversaryDao? = null,
            anniversariesFlow: Flow<List<AnniversaryItem>> = anniversaryDao?.observeAll()
                ?.map { list -> list.map { it.toDomain() } } ?: flowOf(emptyList()),
            appContext: Context? = null,
        ): NotebookViewModel = NotebookViewModel(
            localJournalRepository = localJournalRepository,
            momentRepository = momentRepository,
            authRepository = authRepository,
            companionRepository = companionRepository,
            locationRepository = locationRepository,
            privacySettingsRepository = privacySettingsRepository,
            hapticEngine = hapticEngine,
            anniversaryDao = anniversaryDao,
            anniversariesFlow = anniversariesFlow,
            appContext = appContext,
        )
    }
}
