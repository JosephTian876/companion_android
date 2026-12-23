package com.companion.space.feature.notebook

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.PostcardMemoryItem
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.home.AnniversaryCountdown
import com.companion.space.feature.home.AnniversaryEditor
import com.companion.space.feature.home.AnniversarySchedule
import com.companion.space.feature.home.scheduleByDay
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
import java.time.LocalDate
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
    val today: LocalDate = LocalDate.now(),
    val recentMoments: List<MomentHistoryRecord> = emptyList(),
    val mapPostcards: List<PostcardMemoryItem> = emptyList(),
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
    val mapPostcards: List<PostcardMemoryItem> = emptyList(),
)

private data class NotebookOwner(
    val role: String,
    val online: Boolean,
    val pairing: String,
    val pending: Int,
)

private data class NotebookContextBundle(
    val roleName: String,
    val isOnline: Boolean,
    val pendingCount: Int,
    val pairingId: String,
    val schedule: AnniversarySchedule,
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
        localJournalRepository.search(q).map { q to it }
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
        NotebookOwner(role, online, auth.pairingId, pending.count { it.pendingFor(auth.pairingId) })
    }

    private val contextBundle = combine(
        baseContextFlow,
        anniversariesFlow.scheduleByDay(),
        momentRepository.recentMoments.onStart { emit(emptyList()) },
        companionRepository.memorySummary,
    ) { (role, online, pairing, pendingCount), anniversaries, recentMoments, memSummary ->
        NotebookContextBundle(
            roleName = role,
            isOnline = online,
            pairingId = pairing,
            pendingCount = pendingCount,
            schedule = anniversaries,
            recentMoments = recentMoments,
            memorySummary = memSummary,
        )
    }

    init {
        viewModelScope.launch {
            runCatching { companionRepository.refreshMemorySummary() }
        }
        viewModelScope.launch {
            runCatching {
                val res = companionRepository.fetchMapPostcards()
                if (res is GatewayResult.Success && res.data.isNotEmpty()) {
                    filterState.update { it.copy(mapPostcards = res.data) }
                    appContext?.let { ctx ->
                        val top = res.data.first()
                        WidgetStateStore.updateLatestPostcard(
                            context = ctx,
                            caption = top.caption.ifBlank { top.title },
                            city = top.city.ifBlank { top.locationLabel },
                            pinId = top.pinId,
                            weatherLabel = top.weatherLabel,
                        )
                    }
                }
            }
        }
    }

    val uiState: StateFlow<NotebookUiState> = combine(
        queriedEntriesFlow,
        localJournalRepository.diaryEntries,
        filterState,
        contextBundle,
    ) { queried, allEntries, filter, ctx ->
        val filtered = queried.second.takeIf { queried.first == filter.searchQuery }.orEmpty().filter { entry ->
            val moodMatch = filter.selectedMoodFilter == null || entry.moodEmoji == filter.selectedMoodFilter
            val tagMatch = filter.selectedTagFilter == null || entry.tags.contains(filter.selectedTagFilter)
            val pendingMatch = !filter.showPendingOnly || entry.pendingFor(ctx.pairingId)
            moodMatch && tagMatch && pendingMatch
        }
        val pinned = filtered.filter { it.isPinned }
        val unpinned = filtered.filterNot { it.isPinned }
        val grouped = NotebookFormatter.groupEntriesByDate(unpinned)
        val tags = (listOfNotNull(filter.selectedTagFilter) + allEntries.asSequence()
            .flatMap { it.tags }.distinct().take(16)).distinct().take(16)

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
            anniversaries = ctx.schedule.items,
            nearestAnniversary = ctx.schedule.nearest,
            today = ctx.schedule.today,
            recentMoments = ctx.recentMoments,
            mapPostcards = filter.mapPostcards,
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

    internal val anniversaryEditor = AnniversaryEditor(
        scope = viewModelScope,
        dao = anniversaryDao,
        refreshWidgets = { appContext?.let { WidgetStateStore.refreshAll(it) } ?: true },
    ) { message ->
        hapticEngine.perform(HapticEmotion.MOMENT_SENT)
        filterState.update { it.copy(feedbackMessage = message) }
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
            val pairing = authRepository.authState.value.pairingId
            val pending = localJournalRepository.getPendingSync().filter { it.pendingFor(pairing) }
            if (pending.isEmpty()) {
                filterState.update {
                    it.copy(isBatchSyncing = false, feedbackMessage = "当前小屋没有待同步的手记")
                }
                return@launch
            }
            var successCount = 0
            var failCount = 0
            for (entry in pending) {
                if (authRepository.authState.value.pairingId != pairing) break
                val result = momentRepository.retryDiary(entry.id)
                if (result is GatewayResult.Success && result.data.confirmedChat) successCount++ else failCount++
            }
            hapticEngine.perform(
                if (successCount > 0) HapticEmotion.MOMENT_SENT else HapticEmotion.GENTLE_ALERT,
            )
            val msg = when {
                successCount > 0 && failCount == 0 -> "已将 $successCount 篇待发送手记分享给${uiState.value.roleName}"
                successCount > 0 -> "已发送 $successCount 篇，$failCount 篇尚未确认送达"
                else -> "手记已保存在本机，请逐篇核对分享状态"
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
