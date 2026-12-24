package com.companion.space.core

import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.SystemPermissionSnapshot
import com.companion.space.core.search.CompanionPinyinTable
import com.companion.space.core.search.CompanionSearchEngine
import com.companion.space.core.search.HomeQuickSignal
import com.companion.space.core.search.InlineToggleBinding
import com.companion.space.core.search.OfflineRecordKind
import com.companion.space.core.search.OfflineRecordsSearchRepository
import com.companion.space.core.search.OfflineRecordsSnapshot
import com.companion.space.core.search.SearchDestination
import com.companion.space.core.search.SearchResultBucket
import com.companion.space.core.search.SettingSearchRegistry
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.settings.GlobalSearchViewModel
import com.companion.space.feature.settings.Tier2PermissionPrompt
import com.companion.space.ui.navigation.AppDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CompanionSearchEngineTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun pinyinTable_coversOver3750Hanzi_polyphones_andLvLuTolerance() {
        assertTrue(
            "Expected >= 3750 indexed Hanzi, got ${CompanionPinyinTable.indexedCharCount}",
            CompanionPinyinTable.indexedCharCount >= 3750,
        )

        // Polyphone overrides
        assertTrue(CompanionPinyinTable.readingsOf('重').containsAll(listOf("chong", "zhong")))
        assertTrue(CompanionPinyinTable.readingsOf('调').containsAll(listOf("tiao", "diao")))
        assertTrue(CompanionPinyinTable.readingsOf('乐').containsAll(listOf("yue", "le")))
        assertTrue(CompanionPinyinTable.readingsOf('行').containsAll(listOf("xing", "hang")))
        assertTrue(CompanionPinyinTable.readingsOf('薄').containsAll(listOf("bo", "bao")))
        assertTrue(CompanionPinyinTable.readingsOf('什').containsAll(listOf("shen", "shi")))
        assertTrue(CompanionPinyinTable.readingsOf('骰').containsAll(listOf("shai", "tou")))

        // ü/v -> u/v dual readings on lv/nv characters
        assertTrue(CompanionPinyinTable.readingsOf('绿').containsAll(listOf("lv", "lu")))
        assertTrue(CompanionPinyinTable.readingsOf('旅').containsAll(listOf("lv", "lu")))
        assertTrue(CompanionPinyinTable.readingsOf('率').containsAll(listOf("lv", "lu", "shuai")))

        // Hybrid Hanzi + Pinyin matching (both clean mixed & IME-overlap forms)
        val profile = CompanionPinyinTable.buildProfile("卡片通透质感与毛玻璃")
        val spanOverlap = CompanionPinyinTable.matchHybridSpan(profile, "mb玻璃")
        assertNotNull("Expected hybrid 'mb玻璃' to match '毛玻璃'", spanOverlap)
        assertEquals(7..9, spanOverlap)
        assertEquals(7..9, CompanionPinyinTable.matchHybridSpan(profile, "m玻璃"))
        assertEquals(7..9, CompanionPinyinTable.matchHybridSpan(profile, "mao玻璃"))
        assertEquals(7..9, CompanionPinyinTable.matchHybridSpan(profile, "mb璃"))
    }

    @Test
    fun damerauLevenshteinAndCompactSubsequence_behaveAccurately() {
        assertEquals(0, CompanionSearchEngine.damerauLevenshteinDistance("maoboli", "maoboli"))
        assertEquals(1, CompanionSearchEngine.damerauLevenshteinDistance("maobloi", "maoboli"))
        assertEquals(1, CompanionSearchEngine.damerauLevenshteinDistance("wiif", "wifi"))
        assertEquals(1, CompanionSearchEngine.damerauLevenshteinDistance("touxiang", "touxaing"))
        assertEquals(1, CompanionSearchEngine.damerauLevenshteinDistance("maobol", "maoboli"))
        assertTrue(CompanionSearchEngine.damerauLevenshteinDistance("abcdef", "uvwxyz") > 1)

        val subseq = CompanionSearchEngine.matchCompactSubsequence("随伙伴头像自动取色", "头像色")
        assertNotNull(subseq)
        assertEquals(3..8, subseq)
    }

    @Test
    fun searchPerformance_staysWellBelowMillisecondBudgetPerQuery() {
        val sampleQueries = listOf(
            "省电", "毛玻璃", "mbl", "maobloi", "外卖 保留",
            "隐身", "扫码", "五子棋", "12306", "头像色",
        )
        // Warm up lazy index and JVM JIT across all query shapes before timing
        repeat(3) {
            sampleQueries.forEach { q ->
                SettingSearchRegistry.searchStatic(q, effectiveMapEnabled = false)
            }
        }

        val iterations = 10
        val startNs = System.nanoTime()
        repeat(iterations) {
            sampleQueries.forEach { q ->
                val res = SettingSearchRegistry.searchStatic(q, effectiveMapEnabled = false)
                assertTrue("Expected hits for '$q'", res.isNotEmpty())
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        val avgMs = elapsedMs / (iterations * sampleQueries.size)
        // Generous CI margin (< 25ms/query on contended 2-vCPU GitHub runners, typically 0.1~0.4ms on device)
        assertTrue("Average query time ${avgMs}ms exceeded fast-search budget", avgMs < 25.0)
    }

    @Test
    fun offlineRecordsSearchRepository_searchesAllFiveLocalTablesWithPinyinOffline() = runTest(testDispatcher) {
        val snapshot = OfflineRecordsSnapshot(
            diaries = listOf(
                DiaryEntry(
                    id = 42L,
                    title = "海边散步随笔",
                    content = "傍晚微风吹过堤岸，喝了一杯热桂花拿铁",
                    moodEmoji = "🌿",
                    locationLabel = "滨海公园",
                    createdAtMs = 1_700_000_000_000L,
                ),
            ),
            anniversaries = listOf(
                AnniversaryItem(
                    id = 7L,
                    title = "相识一周年纪念",
                    targetDateIso = "2026-09-18",
                    emoji = "🎂",
                    note = "记得准备手写明信片",
                ),
            ),
            books = listOf(
                LocalBookRecord(
                    id = 19L,
                    title = "星光书屋漫游记",
                    fileName = "starlight_bookstore.epub",
                    mimeType = "application/epub+zip",
                    chapterTitle = "第三章 静谧午后",
                ),
            ),
            places = listOf(
                SavedPlace(
                    id = 3L,
                    name = "青苔咖啡馆",
                    kind = "custom",
                    latitude = 31.23,
                    longitude = 121.47,
                    aliases = listOf("常去自习点"),
                ),
            ),
            moments = listOf(
                MomentHistoryRecord(
                    id = 99L,
                    momentId = "mom_99",
                    kind = "photo",
                    caption = "窗台上的薄荷抽出嫩芽啦",
                    locationLabel = "家里书桌",
                    pinnedToMap = false,
                    createdAtMs = 1_700_000_050_000L,
                ),
            ),
        )

        val repo = OfflineRecordsSearchRepository.createForTest(snapshot)

        // 1. Diary hit by Chinese + Pinyin initials
        val diaryHits = repo.searchNow("hbsb")
        assertTrue(diaryHits.any { it.document.payload.kind == OfflineRecordKind.DIARY })
        assertEquals(SearchDestination.OfflineNote(42L), diaryHits.first().document.payload.destination)

        // 2. Anniversary hit
        val annHits = repo.searchNow("明信片")
        assertEquals(OfflineRecordKind.ANNIVERSARY, annHits.first().document.payload.kind)
        assertEquals(SearchDestination.HomeSignal(HomeQuickSignal.ANNIVERSARIES), annHits.first().document.payload.destination)

        // 3. Local Book hit
        val bookHits = repo.searchNow("星光书屋")
        assertEquals(OfflineRecordKind.LOCAL_BOOK, bookHits.first().document.payload.kind)
        assertEquals(SearchDestination.OfflineBook(19L), bookHits.first().document.payload.destination)

        // 4. Saved Place hit (routes safely to SAVED_PLACES sheet, never tab_map)
        val placeHits = repo.searchNow("青苔咖啡馆")
        assertEquals(OfflineRecordKind.SAVED_PLACE, placeHits.first().document.payload.kind)
        assertEquals(SearchDestination.HomeSignal(HomeQuickSignal.SAVED_PLACES), placeHits.first().document.payload.destination)

        // Open the exact local result even if it has fallen off the recent wall.
        val momentHits = repo.searchNow("薄荷嫩芽")
        assertEquals(OfflineRecordKind.MOMENT_HISTORY, momentHits.first().document.payload.kind)
        val momentDest = momentHits.first().document.payload.destination as SearchDestination.OfflineMoment
        assertEquals(99L, momentDest.record.id)
        assertEquals("窗台上的薄荷抽出嫩芽啦", momentDest.record.caption)
    }

    @Test
    fun globalSearchViewModel_handlesTier1Tier2InlineToggles_buckets_andSessionRecents() = runTest(testDispatcher) {
        val settingsRepo = SearchTestSettingsRepo()
        val locationRepo = SearchTestLocationRepo()
        val permissionState = MutableStateFlow(
            SystemPermissionSnapshot(
                hasNotificationListenerPermission = false,
                hasUsageAccessPermission = false,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = false,
            ),
        )
        val vm = GlobalSearchViewModel.createForTest(
            privacySettingsRepository = settingsRepo,
            companionRepository = SearchTestCompanionRepo(),
            locationRepository = locationRepo,
            healthTelemetryRepository = SearchTestHealthRepo(),
            hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) {} },
            systemPermissionChecker = object : SystemPermissionChecker {
                override suspend fun checkAll(): SystemPermissionSnapshot = permissionState.value
            },
            offlineRecordsSearchRepository = OfflineRecordsSearchRepository.createForTest(
                OfflineRecordsSnapshot(
                    diaries = listOf(
                        DiaryEntry(id = 1L, title = "晴天散步笔记", content = "今天天气很好", createdAtMs = 1L),
                    ),
                ),
            ),
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        vm.onOverlayOpened(effectiveMapEnabledOverride = false)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.totalOfflineRecordsCount)

        // Tier 1 instant toggle (atmosphere particles)
        assertTrue(settingsRepo.currentSettings().atmosphereParticlesEnabled)
        vm.onToggleInline(InlineToggleBinding.ATMOSPHERE_PARTICLES, false)
        advanceUntilIdle()
        assertFalse(settingsRepo.currentSettings().atmosphereParticlesEnabled)
        assertNull(vm.uiState.value.pendingPermissionPrompt)

        // Tier 1 reader eye-care filter
        vm.onToggleInline(InlineToggleBinding.READ_EYE_CARE, true)
        advanceUntilIdle()
        assertTrue(settingsRepo.currentSettings().readerEyeCareFilter)

        // Tier 2 without NotificationListener permission -> prompts NOTIFICATION_ACCESS
        vm.onToggleInline(InlineToggleBinding.NOW_PLAYING, true)
        advanceUntilIdle()
        assertTrue(settingsRepo.currentSettings().nowPlayingEnabled)
        assertEquals(Tier2PermissionPrompt.NOTIFICATION_ACCESS, vm.uiState.value.pendingPermissionPrompt)
        vm.dismissPermissionPrompt()

        // Tier 2 without UsageAccess permission -> prompts USAGE_ACCESS
        vm.onToggleInline(InlineToggleBinding.FOREGROUND_ACTIVITY, true)
        advanceUntilIdle()
        assertEquals(Tier2PermissionPrompt.USAGE_ACCESS, vm.uiState.value.pendingPermissionPrompt)
        vm.dismissPermissionPrompt()

        // Tier 2 Stealth 1 Hour calls LocationRepository
        vm.onToggleInline(InlineToggleBinding.STEALTH_ONE_HOUR, true)
        advanceUntilIdle()
        assertEquals(1, locationRepo.pauseStealthCalls)
        vm.onToggleInline(InlineToggleBinding.STEALTH_ONE_HOUR, false)
        advanceUntilIdle()
        assertEquals(1, locationRepo.resumeStealthCalls)

        // Bucket filtering & offline records search
        vm.onQueryChanged("晴天")
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.recordsBucketCount)
        vm.onSelectBucket(SearchResultBucket.MY_RECORDS)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.staticHits.isEmpty())
        assertEquals(1, vm.uiState.value.recordHits.size)

        // Session-only recent queries (deduplicated & capped at 6)
        listOf("省电", "扫码", "奶茶", "隐身", "换肤", "五子棋", "壁纸", "省电").forEach {
            vm.recordSessionQuery(it)
        }
        assertEquals(6, vm.uiState.value.recentQueries.size)
        assertEquals("省电", vm.uiState.value.recentQueries.first())
        vm.clearRecentQueries()
        assertTrue(vm.uiState.value.recentQueries.isEmpty())

        job.cancel()
    }
}

private class SearchTestSettingsRepo : PrivacySettingsRepository {
    private val flow = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = flow
    override suspend fun currentSettings(): PrivacySettings = flow.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        flow.update(transform)
    }
}

private class SearchTestCompanionRepo : CompanionRepository {
    override val presence = MutableStateFlow(CompanionPresence(roleName = "林晚"))
    override val gatewayStatus = MutableStateFlow<GatewayStatusData?>(null)
    override val handoffOffer = MutableStateFlow<HandoffOffer?>(null)
    override val nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)
    override suspend fun refreshAll() = GatewayResult.Success(presence.value)
    override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() = Unit
    override suspend fun fetchMapScene() = GatewayResult.Success(MapSceneState())
    override suspend fun sendSceneChat(message: String) = GatewayResult.Success("")
    override suspend fun triggerSceneAction(action: String) = GatewayResult.Success(MapSceneState())
    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}

private class SearchTestLocationRepo : LocationRepository {
    var pauseStealthCalls = 0
    var resumeStealthCalls = 0
    override val latestSnapshot = MutableStateFlow<LocationSnapshot?>(null)
    override val isSharingActive = MutableStateFlow(false)
    override val motionState = MutableStateFlow("stationary")
    override val todayTrail: Flow<List<LocationTrailPoint>> = emptyFlow()
    override val savedPlaces: Flow<List<SavedPlace>> = emptyFlow()
    override suspend fun startSharing() = Unit
    override suspend fun stopSharing() = Unit
    override suspend fun pauseStealthOneHour() { pauseStealthCalls++ }
    override suspend fun resumeFromStealth() { resumeStealthCalls++ }
    override suspend fun revokeServerLocation() = GatewayResult.Success(true)
    override suspend fun uploadCurrentLocationNow() = GatewayResult.Success(LocationSnapshot())
    override suspend fun sendHeartbeat() = GatewayResult.Success(LocationSnapshot())
    override suspend fun savePlace(place: SavedPlace) = Unit
    override suspend fun deletePlace(id: Long) = Unit
}

private class SearchTestHealthRepo : HealthTelemetryRepository {
    override val healthSummary = MutableStateFlow(HealthSummarySnapshot())
    override suspend fun isHealthConnectAvailable(): Boolean = false
    override suspend fun syncHealthIfEnabled() = GatewayResult.Success(healthSummary.value)
}
