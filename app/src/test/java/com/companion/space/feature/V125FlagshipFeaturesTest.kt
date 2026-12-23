package com.companion.space.feature

import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.CompanionWeather
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.feature.games.GameCategory
import com.companion.space.feature.games.GameEmblemCatalog
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.feature.map.MapPageNavigation
import com.companion.space.feature.map.MapTopSegment
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.feature.notebook.NoteEditorViewModel
import com.companion.space.feature.notebook.NotebookFormatter
import com.companion.space.feature.notebook.NotebookViewModel
import com.companion.space.ui.navigation.AppDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class V125FlagshipFeaturesTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // 1. Item #1-Android: Unified 48dp Map Header & View Switch JS Helpers
    // -------------------------------------------------------------------------

    @Test
    fun mapTopSegmentAndViewSwitchHelper_alignOneToOneWithWebView() {
        assertEquals(listOf("地图", "场景", "室内"), MapTopSegment.entries.map { it.label })
        assertEquals(listOf("map", "scene", "indoor"), MapTopSegment.entries.map { it.webViewKey })

        assertEquals(MapTopSegment.MAP, MapTopSegment.fromWebViewKey("map"))
        assertEquals(MapTopSegment.SCENE, MapTopSegment.fromWebViewKey("scene"))
        assertEquals(MapTopSegment.INDOOR, MapTopSegment.fromWebViewKey("indoor"))
        assertEquals(MapTopSegment.INDOOR, MapTopSegment.fromWebViewKey("floorplan"))
        assertNull(MapTopSegment.fromWebViewKey("unknown_view"))

        val page = MapPageNavigation()
        for (old in MapTopSegment.entries) {
            for (next in MapTopSegment.entries) {
                page.report(old)
                page.invalidate()
                val request = page.beginSwitch(next)
                assertEquals(old == next, request == null)
                if (request != null) page.confirm(request, next)
                assertNull(page.beginSwitch(next))
            }
        }
        page.report(MapTopSegment.MAP)
        val pending = requireNotNull(page.beginSwitch(MapTopSegment.SCENE))
        val backToMap = requireNotNull(page.beginSwitch(MapTopSegment.MAP))
        page.confirm(backToMap, MapTopSegment.MAP)
        page.confirm(pending, MapTopSegment.SCENE)
        assertNull(page.beginSwitch(MapTopSegment.MAP))
        val back = page.beginBack()
        page.report(MapTopSegment.INDOOR)
        assertFalse(page.isCurrent(back))
        val oldPage = page.beginBack()
        page.invalidate(clearView = true)
        assertFalse(page.isCurrent(oldPage))
        assertNotNull(page.beginSwitch(MapTopSegment.INDOOR))

        val switchIndoorJs = RetainedMapWebViewHelper.buildSwitchViewScript("indoor")
        assertTrue(switchIndoorJs.contains("window.__MC_SWITCH_VIEW__"))
        assertTrue(switchIndoorJs.contains("'indoor'"))
        assertTrue(switchIndoorJs.contains(".mc-triad-btn"))

        assertEquals("map", CompanionAndroidBridgeHelper.normalizeViewName("globe"))
        assertEquals("scene", CompanionAndroidBridgeHelper.normalizeViewName("vn"))
        assertEquals("indoor", CompanionAndroidBridgeHelper.normalizeViewName("room"))
    }

    // -------------------------------------------------------------------------
    // 2. Item #2: Botanical Notebook Auto-Draft, 1-Tap Share, Offline Queue & Batch Sync
    // -------------------------------------------------------------------------

    @Test
    fun noteEditor_autoDraftDebounces800msWithoutDuplicating_andSharesOnlineOrQueuesOffline() = runTest(testDispatcher) {
        val journalRepo = V125InMemoryJournalRepo()
        var shouldFailMoment = false
        val sentRequests = mutableListOf<MomentUploadRequest>()
        val momentRepo = object : MomentRepository {
            override val recentMoments: Flow<List<MomentHistoryRecord>> = emptyFlow()
            override suspend fun sendMoment(request: MomentUploadRequest): GatewayResult<MomentUploadResult> {
                sentRequests += request
                return if (shouldFailMoment) {
                    GatewayResult.Error("离线不可达")
                } else {
                    GatewayResult.Success(MomentUploadResult(momentId = "mom_v125_1", kind = request.kind, deliveredToChat = true))
                }
            }
            override suspend fun sendDiary(entry: DiaryEntry, request: MomentUploadRequest): GatewayResult<MomentUploadResult> {
                val result = sendMoment(request)
                if (result is GatewayResult.Error) journalRepo.markPendingSync(entry.id)
                return result
            }
            override suspend fun retryDiary(id: Long): GatewayResult<MomentUploadResult> {
                val result = sendMoment(sentRequests.first())
                if (result is GatewayResult.Success && result.data.confirmedChat) {
                    journalRepo.markSynced(id, result.data.momentId)
                }
                return result
            }
        }
        val editorVm = NoteEditorViewModel(
            localJournalRepository = journalRepo,
            momentRepository = momentRepo,
            companionRepository = V125FakeCompanionRepo(),
            locationRepository = V125FakeLocationRepo(),
            privacySettingsRepository = V125FakeSettingsRepo(),
            hapticEngine = V125NoOpHaptics(),
        )

        editorVm.loadNote(-1L)
        advanceUntilIdle()
        assertEquals("多云 18°C", editorVm.uiState.value.weatherLabel)
        assertEquals("滨海区", editorVm.uiState.value.locationLabel)

        // Rapid edits within <800ms must debounce into ONE single upsert!
        editorVm.updateTitle("秋日散步")
        editorVm.updateContent("银杏叶落满长椅。")
        advanceTimeBy(400L)
        assertEquals(0, journalRepo.entries.value.size)

        editorVm.updateContent("银杏叶落满长椅，风里带点桂花香。")
        advanceTimeBy(850L)
        advanceUntilIdle()
        assertEquals(1, journalRepo.entries.value.size)
        val savedId = editorVm.uiState.value.noteId
        assertTrue(savedId > 0L)

        // Subsequent edit updates the SAME row ID instead of creating duplicates
        editorVm.addTag("散步")
        editorVm.selectMood("🍵")
        advanceTimeBy(850L)
        advanceUntilIdle()
        assertEquals(1, journalRepo.entries.value.size)
        assertEquals(savedId, journalRepo.entries.value.first().id)
        assertEquals("🍵", journalRepo.entries.value.first().moodEmoji)
        assertEquals(listOf("散步"), journalRepo.entries.value.first().tags)

        val beforeViewing = journalRepo.entries.value.single()
        editorVm.loadNote(savedId)
        advanceUntilIdle()
        editorVm.flushDraftNow()
        advanceUntilIdle()
        assertEquals(beforeViewing, journalRepo.entries.value.single())

        // Offline share queues note into PENDING_SYNC
        shouldFailMoment = true
        editorVm.shareToCompanion()
        advanceUntilIdle()
        assertEquals(NoteSyncStatus.PENDING_SYNC, editorVm.uiState.value.syncStatus)
        assertEquals(1, journalRepo.getPendingSync().size)
        assertFalse(journalRepo.getPendingSync().single().pendingFor("other-pair"))

        // Online batch sync via NotebookViewModel flushes pending queue and marks SYNCED!
        shouldFailMoment = false
        val notebookVm = NotebookViewModel(
            localJournalRepository = journalRepo,
            momentRepository = momentRepo,
            authRepository = V125FakeAuthRepo(ConnectionState.CONNECTED_V2),
            companionRepository = V125FakeCompanionRepo(),
            locationRepository = V125FakeLocationRepo(),
            privacySettingsRepository = V125FakeSettingsRepo(),
            hapticEngine = V125NoOpHaptics(),
        )
        val collector = backgroundScope.launch(testDispatcher) { notebookVm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(1, notebookVm.uiState.value.pendingSyncCount)

        notebookVm.syncAllPending()
        advanceUntilIdle()
        assertEquals(0, notebookVm.uiState.value.pendingSyncCount)
        assertEquals(NoteSyncStatus.SYNCED, journalRepo.getById(savedId)?.syncStatus)
        assertEquals("mom_v125_1", journalRepo.getById(savedId)?.syncMomentId)
        assertEquals(2, sentRequests.size)
        assertTrue(sentRequests.last().caption.contains("#散步"))
        assertTrue(sentRequests.all { it.location == null })
        editorVm.flushDraftNow()
        advanceUntilIdle()
        assertEquals(NoteSyncStatus.SYNCED, journalRepo.getById(savedId)?.syncStatus)

        // Navigation route hides FloatingNavIsland
        assertFalse(AppDestination.isMainTabRoute(AppDestination.NOTEBOOK))
        assertFalse(AppDestination.isMainTabRoute(AppDestination.NOTE_EDITOR_PATTERN))
        assertEquals("note_editor?noteId=42", AppDestination.noteEditor(42L))

        collector.cancel()
    }

    @Test
    fun notebookFormatter_groupsDatesAndCountsWordsAccurately() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 2)
        val todayMs = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val yesterdayMs = today.minusDays(1).atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
        val olderMs = today.minusDays(5).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

        assertEquals("今天", NotebookFormatter.formatDateGroupLabel(todayMs, today, zone))
        assertEquals("昨天", NotebookFormatter.formatDateGroupLabel(yesterdayMs, today, zone))
        assertEquals("2026年11月27日", NotebookFormatter.formatDateGroupLabel(olderMs, today, zone))
        assertEquals(7, DiaryEntry.countNoteWords("晚风", "今日份开心"))
    }

    // -------------------------------------------------------------------------
    // 3. Item #21-Android: All 19 Games + 19 Bespoke Emblems + v0.5.1 Theme & Teardown
    // -------------------------------------------------------------------------

    @Test
    fun gamesRegistry_exposesAll19UpstreamGamesAcross5CategoriesWithBespokeEmblems() = runTest(testDispatcher) {
        val expected19 = setOf(
            "gomoku", "xiangqi", "tictactoe", "othello", "connect4",
            "liars_dice", "battleship", "mastermind", "twenty_questions", "fate_roulette",
            "ludo", "liars_bar", "old_maid", "custom_board", "truth_or_dare",
            "turtle_soup", "pig_dice", "draw_guess", "blackjack",
        )
        // Adaptive GameFeatureGate: when server advertises 0 games, lobby stays empty (0 dead hardcoded cards)
        val emptyVm = GamesViewModel(
            companionRepository = V125FakeCompanionRepo(advertisedGames = emptyList()),
            togetherRepository = V125FakeTogetherRepo(),
            privacySettingsRepository = V125FakeSettingsRepo(),
            hapticEngine = V125NoOpHaptics(),
        )
        val emptyCollector = backgroundScope.launch(testDispatcher) { emptyVm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(0, emptyVm.uiState.value.games.size)
        emptyCollector.cancel()

        // When server advertises all 19 games, every one gets bespoke enrichment metadata & 5 categories
        val serverDescriptors = expected19.map { GameDescriptor(gameType = it, enabled = true) }
        val vm = GamesViewModel(
            companionRepository = V125FakeCompanionRepo(advertisedGames = serverDescriptors),
            togetherRepository = V125FakeTogetherRepo(),
            privacySettingsRepository = V125FakeSettingsRepo(),
            hapticEngine = V125NoOpHaptics(),
        )
        val collector = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }
        advanceUntilIdle()

        val actualGames = vm.uiState.value.games
        assertEquals(19, actualGames.size)
        assertEquals(expected19, actualGames.map { it.canonicalKind }.toSet())
        assertEquals(expected19, GameEmblemCatalog.BESPOKE_EMBLEM_KINDS)
        assertEquals(
            listOf("全部", "棋类", "策略桌游", "扑克派对", "街机竞技", "推理合作", "日常互动"),
            GameCategory.entries.map { it.label },
        )

        actualGames.forEach { item ->
            assertTrue("Missing title for ${item.gameType}", item.title.isNotBlank())
            assertTrue("Missing subtitle for ${item.gameType}", item.subtitle.isNotBlank())
            assertFalse("Subtitle should not be generic", item.subtitle == "陪伴游戏房间")
        }

        // Category sums must equal 19 with zero orphans
        val catSum = listOf(
            GameCategory.BOARD,
            GameCategory.STRATEGY,
            GameCategory.CARD_PARTY,
            GameCategory.ARCADE,
            GameCategory.DEDUCTION_COOP,
        ).sumOf { cat ->
            vm.selectCategory(cat)
            advanceUntilIdle()
            vm.uiState.value.filteredGames.size
        }
        assertEquals(19, catSum)
        collector.cancel()
    }

    @Test
    fun gameRoomBridge_v051ThemeProtectionOutcomeParsingAndRoomLeaveEndpoints() = kotlinx.coroutines.runBlocking {
        val lightJs = GameRoomBridge.buildGameRoomPolishScript(isDark = false, partnerName = "林晚")
        val darkJs = GameRoomBridge.buildGameRoomPolishScript(isDark = true, partnerName = "林晚")

        // Detects upstream v0.5.1 via --gc-bg / v5.css / v4.css & syncs native dataset.theme + localStorage!
        assertTrue(lightJs.contains("--gc-bg"))
        assertTrue(lightJs.contains("v5.css"))
        assertTrue(lightJs.contains("v4.css"))
        assertTrue(lightJs.contains("document.documentElement.dataset.theme = isDark ? '' : 'light'"))
        assertTrue(lightJs.contains("game-companion:theme"))
        assertTrue(lightJs.contains("companion-v051-embed-trim"))
        assertTrue(darkJs.contains("var isDark = true"))

        // Authoritative server outcome normalization (structured machine enums only, zero Chinese prose scraping)
        assertEquals("win", GameRoomBridge.normalizeOutcome("win"))
        assertEquals("win", GameRoomBridge.normalizeOutcome("user"))
        assertEquals("win", GameRoomBridge.normalizeOutcome("victory"))
        assertEquals("loss", GameRoomBridge.normalizeOutcome("loss"))
        assertEquals("loss", GameRoomBridge.normalizeOutcome("companion"))
        assertEquals("loss", GameRoomBridge.normalizeOutcome("defeat"))
        assertEquals("draw", GameRoomBridge.normalizeOutcome("draw"))
        assertEquals("draw", GameRoomBridge.normalizeOutcome("push"))
        assertEquals(null, GameRoomBridge.normalizeOutcome("任意中文文案不再硬猜"))

        // Teardown endpoint resolver: v0.5.1+ `/room/{token}` fires `POST /api/room/{token}/leave` with release=true
        val v051Endpoints = GameRoomBridge.resolveRoomTeardownEndpoints("http://192.168.1.20:6322/games/room/tok_abc?theme=light")
        assertEquals(1, v051Endpoints.size)
        assertEquals("http://192.168.1.20:6322/games/api/room/tok_abc/leave", v051Endpoints[0].first)
        assertEquals("""{"release":true}""", v051Endpoints[0].second)

        // End-to-end MockWebServer verification of POST /api/room/{token}/leave
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            val apiClient = GatewayApiClient(
                OkHttpClient(),
                Json { ignoreUnknownKeys = true; encodeDefaults = true },
                Dispatchers.IO,
            )
            val res = apiClient.closeNativeGameRoom("$base/room/private_room_99?embed=1", "tok_session")
            assertTrue(res is GatewayResult.Success)
            val req = server.takeRequest(5, TimeUnit.SECONDS)
            assertNotNull(req)
            assertEquals("POST", req!!.method)
            assertEquals("/api/room/private_room_99/leave", req.path)
            assertEquals("""{"release":true}""", req.body.readUtf8())
            assertEquals(base, req.getHeader("Origin"))
        } finally {
            server.shutdown()
        }
    }
}

private class V125InMemoryJournalRepo : LocalJournalRepository {
    private val seq = AtomicLong(1L)
    val entries = MutableStateFlow<List<DiaryEntry>>(emptyList())
    override val diaryEntries: Flow<List<DiaryEntry>> = entries

    override suspend fun addDiaryEntry(entry: DiaryEntry) {
        upsert(entry)
    }

    override suspend fun getById(id: Long): DiaryEntry? = entries.value.firstOrNull { it.id == id }

    override suspend fun upsert(entry: DiaryEntry): Long {
        val assignedId = if (entry.id > 0L) entry.id else seq.getAndIncrement()
        val stored = entry.copy(id = assignedId)
        entries.value = (entries.value.filterNot { it.id == assignedId } + stored)
            .sortedWith(compareByDescending<DiaryEntry> { it.isPinned }.thenByDescending { it.effectiveUpdatedAtMs })
        return assignedId
    }

    override fun search(query: String): Flow<List<DiaryEntry>> {
        val q = query.trim()
        return entries.map { list ->
            if (q.isEmpty()) list else list.filter {
                it.title.contains(q, true) || it.content.contains(q, true) || it.tagsCsv.contains(q, true)
            }
        }
    }

    override suspend fun togglePin(id: Long, pinned: Boolean) {
        entries.value = entries.value.map { if (it.id == id) it.copy(isPinned = pinned) else it }
    }

    override suspend fun markSynced(id: Long, momentId: String, syncedAtMs: Long) {
        entries.value = entries.value.map {
            if (it.id == id) it.copy(syncedAtMs = syncedAtMs, syncMomentId = momentId, isDraft = false) else it
        }
    }

    override suspend fun markPendingSync(id: Long, updatedAtMs: Long) {
        entries.value = entries.value.map {
            if (it.id == id) it.copy(syncedAtMs = 0L, syncMomentId = DiaryEntry.PENDING_SYNC_MARKER, sharePairing = "test-pair", isDraft = false, updatedAtMs = updatedAtMs) else it
        }
    }

    override fun observePendingSync(): Flow<List<DiaryEntry>> =
        entries.map { list -> list.filter { it.syncStatus == NoteSyncStatus.PENDING_SYNC } }

    override suspend fun getPendingSync(): List<DiaryEntry> =
        entries.value.filter { it.syncStatus == NoteSyncStatus.PENDING_SYNC }

    override suspend fun deleteById(id: Long) {
        entries.value = entries.value.filterNot { it.id == id }
    }

    override suspend fun seedInitialAnniversariesIfEmpty() = Unit
}

private class V125FakeCompanionRepo(
    advertisedGames: List<GameDescriptor> = emptyList(),
) : CompanionRepository {
    override val presence: StateFlow<CompanionPresence> = MutableStateFlow(
        CompanionPresence(
            roleName = "林晚",
            weather = CompanionWeather(condition = "cloudy", label = "多云", temperatureC = 18.0),
            userCity = "滨海区",
        ),
    )
    override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(
        if (advertisedGames.isEmpty()) {
            null
        } else {
            GatewayStatusData(
                games = GamesStatus(
                    available = true,
                    ready = true,
                    games = advertisedGames,
                ),
            )
        },
    )
    override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
    override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
    override suspend fun refreshAll() = GatewayResult.Success(presence.value)
    override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() = Unit
    override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
    override suspend fun sendSceneChat(message: String): GatewayResult<String> = GatewayResult.Error("unused")
    override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}

private class V125FakeLocationRepo : LocationRepository {
    override val latestSnapshot: StateFlow<LocationSnapshot?> = MutableStateFlow(
        LocationSnapshot(available = true, latitude = 31.23, longitude = 121.47, effectivePromptPreview = "滨海区"),
    )
    override val isSharingActive: StateFlow<Boolean> = MutableStateFlow(false)
    override val motionState: StateFlow<String> = MutableStateFlow("stationary")
    override val todayTrail: Flow<List<LocationTrailPoint>> = emptyFlow()
    override val savedPlaces: Flow<List<SavedPlace>> = emptyFlow()
    override suspend fun startSharing() = Unit
    override suspend fun stopSharing() = Unit
    override suspend fun pauseStealthOneHour() = Unit
    override suspend fun resumeFromStealth() = Unit
    override suspend fun revokeServerLocation() = GatewayResult.Success(true)
    override suspend fun uploadCurrentLocationNow() = GatewayResult.Error("unused")
    override suspend fun sendHeartbeat() = GatewayResult.Error("unused")
    override suspend fun savePlace(place: SavedPlace) = Unit
    override suspend fun deletePlace(id: Long) = Unit
}

private class V125FakeSettingsRepo : PrivacySettingsRepository {
    private val state = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.value = transform(state.value)
    }
}

private class V125FakeAuthRepo(connectionState: ConnectionState) : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(connectionState = connectionState, pairingId = "test-pair"))
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
    override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
    override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
    override suspend fun getActiveSessionToken(): String = "tok_1"
    override suspend fun getGatewayBaseUrl(): String = "http://192.168.1.2:6322"
    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
    override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> = GatewayResult.Success(true)
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = flowOf(emptyList())
}

private class V125FakeTogetherRepo : TogetherRepository {
    override val lastWatched: Flow<WatchResumeRecord?> = flowOf(null)
    override val localBooks: Flow<List<LocalBookRecord>> = flowOf(emptyList())
    override val gameStats: Flow<List<GameStatsRecord>> = MutableStateFlow(emptyList())
    override suspend fun createTogetherRoom(mode: String) = GatewayResult.Error("unused")
    override suspend fun createGameRoom(gameType: String) = GatewayResult.Error("unused")
    override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
    override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) = Unit
    override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
    override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
    override suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
    override suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
}

private class V125NoOpHaptics : HapticFeedbackEngine {
    override fun perform(emotion: HapticEmotion) = Unit
}
