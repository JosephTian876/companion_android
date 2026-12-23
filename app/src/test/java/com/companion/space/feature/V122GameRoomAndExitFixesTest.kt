package com.companion.space.feature

import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.GameStatsEntity
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.database.WatchResumeDao
import com.companion.space.core.database.WatchResumeEntity
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CallAudioState
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.NetworkErrorFormatter
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.InMemoryIdempotentRequestStore
import com.companion.space.data.repository.impl.TogetherRepositoryImpl
import com.companion.space.feature.games.GameCatalogItem
import com.companion.space.feature.games.GameCategory
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.together.CallViewModel
import com.companion.space.feature.together.TogetherHubViewModel
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class V122GameRoomAndExitFixesTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 1. Unconditional Exit Flow: exitActiveRoom() clears pendingLaunch immediately & never blocks on slow/failing endGameRoom()
    @Test
    fun gamesViewModel_exitActiveRoom_clearsStateImmediatelyAndNeverBlocksOnFailingOrHangingEndRoom() = runTest(testDispatcher) {
        val hangingEndGate = CompletableDeferred<GatewayResult<Boolean>>()
        val repo = V122FakeTogetherRepo(
            createHandler = { gameType ->
                GatewayResult.Success(RoomCreateResult("http://192.168.1.10:6322/native/draw_room_1", gameType))
            },
            endRoomHandler = {
                hangingEndGate.await()
            },
        )
        val vm = GamesViewModel(
            companionRepository = V122FakeCompanionRepo(),
            togetherRepository = repo,
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        val collector = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        val drawGuess = GameCatalogItem("native_v2:draw_guess", "你画我猜", "灵魂画手，默契考验", "🎨", null, true)
        vm.launchGame(drawGuess)
        val emittedEvent = vm.launchEvents.first()
        assertEquals("http://192.168.1.10:6322/native/draw_room_1", emittedEvent.roomUrl)

        // Even while endGameRoom() is permanently hanging, exitActiveRoom() MUST invoke onExited synchronously!
        var exitedCount = 0
        vm.exitActiveRoom(
            gameType = "native_v2:draw_guess",
            roomUrl = emittedEvent.roomUrl,
            onExited = { exitedCount++ },
        )

        assertEquals("Exit callback must run synchronously and unconditionally!", 1, exitedCount)
        assertNull("pendingLaunch must be cleared synchronously so GamesScreen never bounces back", vm.uiState.value.pendingLaunch)
        assertTrue("Pending request_id for exited game must be cleared", repo.clearedRequestIds.contains("native_v2:draw_guess"))

        // Also verify throwing endGameRoom() never breaks exit
        val throwingRepo = V122FakeTogetherRepo(
            createHandler = { GatewayResult.Error("unused") },
            endRoomHandler = { throw IllegalStateException("Simulated server failure") },
        )
        val vm2 = GamesViewModel(
            companionRepository = V122FakeCompanionRepo(),
            togetherRepository = throwingRepo,
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        var exitedOnThrow = 0
        vm2.exitActiveRoom("gomoku", "http://192.168.1.10:6322/native/r2") { exitedOnThrow++ }
        assertEquals(1, exitedOnThrow)

        hangingEndGate.complete(GatewayResult.Success(true))
        collector.cancel()
    }

    // 2. CallViewModel.hangUp() exits unconditionally & synchronously even if disconnect() hangs!
    @Test
    fun callViewModel_hangUp_invokesExitSynchronouslyWithoutBlockingOnDisconnect() = runTest(testDispatcher) {
        val hangDisconnect = CompletableDeferred<Unit>()
        val controller = object : CallSessionController {
            override val state: StateFlow<CallAudioState> = MutableStateFlow(CallAudioState(isConnected = true))
            override suspend fun connect(roomUrl: String, roleName: String) = Unit
            override suspend fun disconnect() {
                hangDisconnect.await()
            }
            override fun setMuted(muted: Boolean) = Unit
            override fun setSpeaker(speakerOn: Boolean) = Unit
            override fun setTalkMode(mode: CallTalkMode) = Unit
            override fun setPttPressed(pressed: Boolean) = Unit
            override suspend fun setCompanionTtsEnabled(enabled: Boolean) = Unit
            override fun interruptCompanionAudio() = Unit
            override suspend fun reconnectNow() = Unit
            override suspend fun setCameraActive(enabled: Boolean) = Unit
            override fun updateLatestCameraFrame(jpegBytes: ByteArray?) = Unit
            override suspend fun sendVideoFrame(jpegBytes: ByteArray) = Unit
            override suspend fun sendTextPrompt(text: String) = Unit
        }
        val vm = CallViewModel(
            callSessionController = controller,
            togetherRepository = V122FakeTogetherRepo({ GatewayResult.Error("unused") }),
            companionRepository = V122FakeCompanionRepo(),
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
            liveUpdatesController = V122NoOpLiveUpdates(),
        )

        var exitCalls = 0
        vm.hangUp { exitCalls++ }
        // Duplicate tap must be guarded
        vm.hangUp { exitCalls++ }

        assertEquals("Call hangUp must exit immediately and only once!", 1, exitCalls)
        hangDisconnect.complete(Unit)
    }

    // 3. Per-gameId scoped request_id + ZERO raw request_id text in UI error strings!
    @Test
    fun togetherRepositoryAndFormatter_scopeRequestIdPerGameClearOnSwitchAndNeverExposeRawRequestId() = runTest(testDispatcher) {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            val apiClient = GatewayApiClient(OkHttpClient(), json, testDispatcher)
            val requestStore = InMemoryIdempotentRequestStore()
            val repo = TogetherRepositoryImpl(
                authRepository = V122FakeAuthRepo(baseUrl = baseUrl, token = "tok_123"),
                apiClient = apiClient,
                hostValidator = IoHostValidator(testDispatcher),
                togetherSocketClient = mockk<TogetherSocketClient>(relaxed = true),
                watchResumeDao = V122FakeWatchDao(),
                localBookDao = V122FakeBookDao(),
                gameStatsDao = V122FakeGameStatsDao(),
                requestStore = requestStore,
            )

            // 1) Create gomoku room succeeds -> clears gomoku request_id immediately
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"url":"$baseUrl/native/gomoku_1","mode":"gomoku"}}"""),
            )
            val gomokuRes = repo.createGameRoom("native_v2:gomoku")
            assertTrue(gomokuRes is GatewayResult.Success)
            val gomokuReqBody = server.takeRequest().body.readUtf8()
            val gomokuReqId = Regex(""""request_id":"([^"]+)"""").find(gomokuReqBody)!!.groupValues[1]

            // 2) Create xiangqi returns 409 uncertain=true with raw technical request_id message
            server.enqueue(
                MockResponse()
                    .setResponseCode(409)
                    .setBody("""{"ok":false,"message":"游戏结果暂不可确认，请保留原 request_id","uncertain":true}"""),
            )
            val xiangqiErr1 = repo.createGameRoom("native_v2:xiangqi")
            assertTrue(xiangqiErr1 is GatewayResult.Error)
            val err1 = xiangqiErr1 as GatewayResult.Error
            assertTrue(err1.uncertain)
            assertFalse("Raw request_id MUST NEVER appear in UI message!", err1.message.contains("request_id", ignoreCase = true))
            assertEquals(NetworkErrorFormatter.ROOM_SYNC_UNCERTAIN_MESSAGE, err1.message)

            val xiangqiReqBody1 = server.takeRequest().body.readUtf8()
            val xiangqiReqId1 = Regex(""""request_id":"([^"]+)"""").find(xiangqiReqBody1)!!.groupValues[1]
            assertNotEquals("Switching from gomoku to xiangqi MUST use a fresh request_id!", gomokuReqId, xiangqiReqId1)

            // 3) Retrying the SAME xiangqi after uncertain=true preserves the SAME request_id
            server.enqueue(
                MockResponse()
                    .setResponseCode(409)
                    .setBody("""{"ok":false,"message":"游戏结果暂不可确认，请保留原 request_id","uncertain":false}"""),
            )
            val xiangqiErr2 = repo.createGameRoom("native_v2:xiangqi") as GatewayResult.Error
            assertFalse("uncertain=false still must NEVER expose raw request_id!", xiangqiErr2.message.contains("request_id", ignoreCase = true))
            assertEquals(NetworkErrorFormatter.ROOM_SYNC_UNCERTAIN_MESSAGE, xiangqiErr2.message)
            val xiangqiReqBody2 = server.takeRequest().body.readUtf8()
            val xiangqiReqId2 = Regex(""""request_id":"([^"]+)"""").find(xiangqiReqBody2)!!.groupValues[1]
            assertEquals("Retry after uncertain=true must keep same request_id", xiangqiReqId1, xiangqiReqId2)

            // 4) Because previous response had uncertain=false, next xiangqi attempt gets a BRAND NEW request_id
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"url":"$baseUrl/native/xiangqi_ok","mode":"xiangqi"}}"""),
            )
            val xiangqiOk = repo.createGameRoom("native_v2:xiangqi")
            assertTrue(xiangqiOk is GatewayResult.Success)
            val xiangqiReqBody3 = server.takeRequest().body.readUtf8()
            val xiangqiReqId3 = Regex(""""request_id":"([^"]+)"""").find(xiangqiReqBody3)!!.groupValues[1]
            assertNotEquals("After non-uncertain 409, next request must rotate to a fresh request_id!", xiangqiReqId1, xiangqiReqId3)
        } finally {
            server.shutdown()
        }
    }

    // 4. Compact Never-Truncated Score Pill for 2-to-6 char partner names + Curated Catalog & Filtering
    @Test
    fun compactScorePillAndCatalog_neverTruncateScoresAndFilterAllCategories() = runTest(testDispatcher) {
        // 2-3 char partner names -> "我 X 胜 · <name> Y 胜"
        val twoChar = GameRoomBridge.formatCompactScorePill(3, "林晚", 2)
        assertEquals("我 3 胜 · 林晚 2 胜", twoChar)
        val threeChar = GameRoomBridge.formatCompactScorePill(1, "苏清浅", 4, draws = 1)
        assertEquals("我 1 胜 · 苏清浅 4 胜 · 平 1", threeChar)

        // 4-6 char partner names -> front-loaded compact "我 X : Y <name>" so digits can NEVER be truncated!
        val fourChar = GameRoomBridge.formatCompactScorePill(5, "南宫清浅", 7)
        assertEquals("我 5 : 7 南宫清浅", fourChar)
        assertTrue(fourChar.startsWith("我 5 : 7"))

        val sixChar = GameRoomBridge.formatCompactScorePill(12, "星海森林小助手", 9, draws = 2)
        assertEquals("我 12 : 9 星海森林小助手 · 平 2", sixChar)
        assertTrue(sixChar.startsWith("我 12 : 9"))

        // 1) Server advertises only 2 games -> dynamic discovery strictly respects server list (NO blind 19-game append)
        val companionRepo = V122FakeCompanionRepo(
            gateway = GatewayStatusData(
                games = GamesStatus(
                    available = true,
                    ready = true,
                    games = listOf(
                        GameDescriptor(gameType = "native_v2:gomoku", label = "五子棋", description = "陪伴游戏房间", enabled = true),
                        GameDescriptor(gameType = "native_v2:xiangqi", label = "中国象棋", description = "陪伴游戏房间", enabled = true),
                    ),
                ),
            ),
        )
        val vm = GamesViewModel(
            companionRepository = companionRepo,
            togetherRepository = V122FakeTogetherRepo(
                createHandler = { GatewayResult.Error("unused") },
                initialStats = listOf(
                    GameStatsRecord("native_v2:gomoku", "五子棋", userWins = 3, companionWins = 2, draws = 1, lastPlayedAtMs = 1L),
                    GameStatsRecord("draw_guess", "你画我猜", userWins = 1, companionWins = 4, draws = 0, lastPlayedAtMs = 2L),
                ),
            ),
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        assertEquals(2, vm.uiState.value.games.size)
        assertEquals(4, vm.uiState.value.totalUserWins)
        assertEquals(6, vm.uiState.value.totalCompanionWins)
        assertEquals(1, vm.uiState.value.totalDraws)
        val gomoku = vm.uiState.value.games.first { it.canonicalKind == "gomoku" }
        assertEquals("native_v2:gomoku", gomoku.gameType)
        assertEquals("木纹棋盘，默契对弈", gomoku.subtitle)
        job.cancel()

        // 2) When server advertises all 19 curated games, all 4 categories filter accurately
        val full19Repo = V122FakeCompanionRepo(
            gateway = GatewayStatusData(
                games = GamesStatus(
                    available = true,
                    ready = true,
                    games = com.companion.space.feature.games.BuiltInGamesCatalog.all.map { entry ->
                        GameDescriptor(gameType = entry.type, label = entry.title, description = "陪伴游戏房间", enabled = true)
                    },
                ),
            ),
        )
        val fullVm = GamesViewModel(
            companionRepository = full19Repo,
            togetherRepository = V122FakeTogetherRepo(createHandler = { GatewayResult.Error("unused") }),
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        val fullJob = backgroundScope.launch(testDispatcher) { fullVm.uiState.collect {} }
        assertEquals(19, fullVm.uiState.value.games.size)
        fullVm.selectCategory(GameCategory.BOARD)
        assertEquals(6, fullVm.uiState.value.filteredGames.size)
        fullVm.selectCategory(GameCategory.STRATEGY)
        assertEquals(3, fullVm.uiState.value.filteredGames.size)
        fullVm.selectCategory(GameCategory.DEDUCTION_COOP)
        assertEquals(4, fullVm.uiState.value.filteredGames.size)
        fullVm.selectCategory(GameCategory.CARD_PARTY)
        assertEquals(6, fullVm.uiState.value.filteredGames.size)
        fullVm.selectCategory(GameCategory.ALL)
        assertEquals(19, fullVm.uiState.value.filteredGames.size)
        fullJob.cancel()
    }

    // 5. Complete Flagship Botanical Light & Dark WebView Injection + Native Theme Handshake
    @Test
    fun gameRoomThemeCssAndScript_harmonizeLightDarkHideDuplicateHeadersAndRespectServerNativeFlag() {
        val lightCss = GameRoomBridge.buildGameRoomThemeCss(isDark = false)
        assertTrue(lightCss.contains("#F6F8F5"))
        assertTrue(lightCss.contains("#FFFFFF"))
        assertTrue(lightCss.contains("#2D6A4F"))
        assertTrue(lightCss.contains(".board-cell"))
        assertTrue(lightCss.contains("#EEF3EE"))
        assertTrue(lightCss.contains("#C25E44"))
        assertTrue(lightCss.contains(".draw-prompt-card"))
        assertTrue(lightCss.contains(".draw-toolbar"))
        assertTrue(lightCss.contains(".piece-tray"))
        assertTrue(lightCss.contains(".control-button.primary"))
        assertTrue(lightCss.contains(".control-button.warm"))
        assertTrue(lightCss.contains(".game-topbar"))
        assertTrue(lightCss.contains(".playfield-heading h1"))
        assertTrue("Gomoku wood color must be preserved!", lightCss.contains("#DFCDA1"))
        assertFalse("Light CSS must NEVER contain neon lime #A3E635", lightCss.contains("#A3E635", ignoreCase = true))
        assertFalse("Light CSS must NEVER contain neon lime #B9F274", lightCss.contains("#B9F274", ignoreCase = true))

        val darkCss = GameRoomBridge.buildGameRoomThemeCss(isDark = true)
        assertTrue(darkCss.contains("#0F1A15"))
        assertTrue(darkCss.contains("#17261F"))
        assertTrue(darkCss.contains("#23382E"))
        assertTrue(darkCss.contains("#74C69D"))
        assertTrue(darkCss.contains(".game-topbar"))
        assertTrue(darkCss.contains(".playfield-heading h1"))
        assertFalse("Dark CSS must replace harsh neon lime #B9F274", darkCss.contains("#B9F274", ignoreCase = true))

        val js = GameRoomBridge.buildGameRoomPolishScript(isDark = false, partnerName = "林晚")
        assertTrue("Script must respect server companionThemeNative === '1'", js.contains("companionThemeNative === '1'"))
        assertTrue("Script must set embed=1 attribute", js.contains("data-embed"))
        assertTrue("Script must replace partner labels", js.contains("林晚"))
    }

    // 6. Security & Functional Gate: endGameRoom sends Origin + preserves subpath prefix,
    //    attaches Bearer ONLY on same-origin gateway, and NEVER leaks Bearer cross-origin!
    @Test
    fun endGameRoom_sendsOriginPreservesSubpathAndNeverLeaksBearerCrossOrigin() = kotlinx.coroutines.runBlocking {
        val gatewayServer = MockWebServer()
        val externalGameServer = MockWebServer()
        gatewayServer.start()
        externalGameServer.start()
        try {
            val gwBase = gatewayServer.url("/").toString().trimEnd('/')
            val extOrigin = externalGameServer.url("/").toString().trimEnd('/')
            val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            val apiClient = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO)
            val repo = TogetherRepositoryImpl(
                authRepository = V122FakeAuthRepo(baseUrl = gwBase, token = "gw_secret_token"),
                apiClient = apiClient,
                hostValidator = IoHostValidator(Dispatchers.IO),
                togetherSocketClient = mockk<TogetherSocketClient>(relaxed = true),
                watchResumeDao = V122FakeWatchDao(),
                localBookDao = V122FakeBookDao(),
                gameStatsDao = V122FakeGameStatsDao(),
                requestStore = InMemoryIdempotentRequestStore(),
            )

            // (a) Same-origin roomUrl with subpath prefix -> preserves prefix, sends Origin AND Bearer
            gatewayServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            val sameOriginRes = repo.endGameRoom("$gwBase/prefix/sub/native/room_tok_1?theme=light&embed=1")
            assertTrue(sameOriginRes is GatewayResult.Success)
            val gwReq = gatewayServer.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)!!
            assertEquals("POST", gwReq.method)
            assertEquals("/prefix/sub/api/native/room_tok_1/action", gwReq.path)
            assertEquals("""{"action":"close"}""", gwReq.body.readUtf8())
            assertEquals(gwBase, gwReq.getHeader("Origin"))
            assertEquals("Bearer gw_secret_token", gwReq.getHeader("Authorization"))
            assertEquals("gw_secret_token", gwReq.getHeader("X-Companion-Mobile-Token"))

            // (b) Cross-origin roomUrl (different port/origin) -> sends Origin, ZERO Authorization/token leakage!
            externalGameServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            val crossOriginRes = repo.endGameRoom("$extOrigin/native/ext_tok_2?theme=dark")
            assertTrue(crossOriginRes is GatewayResult.Success)
            val extReq = externalGameServer.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)!!
            assertEquals("POST", extReq.method)
            assertEquals("/api/native/ext_tok_2/action", extReq.path)
            assertEquals("""{"action":"close"}""", extReq.body.readUtf8())
            assertEquals(extOrigin, extReq.getHeader("Origin"))
            assertNull("Bearer token MUST NEVER leak to cross-origin game room!", extReq.getHeader("Authorization"))
            assertNull("Mobile token header MUST NEVER leak cross-origin!", extReq.getHeader("X-Companion-Mobile-Token"))
        } finally {
            gatewayServer.shutdown()
            externalGameServer.shutdown()
        }
    }

    // 7. Room-creation UX timeouts align at 90_000L (matching GatewayApiClient.LONG_REQUEST_READ_TIMEOUT_SEC = 90L)
    //    so valid 60s backend tunnel cold-starts never abort prematurely, while hangs > 90s still time out cleanly.
    @Test
    fun roomCreationUxTimeouts_alignWith90sLongRequestAndSurvive60sColdStart() = runTest(testDispatcher) {
        val expectedTimeoutMs = GatewayApiClient.LONG_REQUEST_READ_TIMEOUT_SEC * 1_000L
        assertEquals(90_000L, expectedTimeoutMs)
        assertEquals(90_000L, GamesViewModel.ROOM_CREATE_UX_TIMEOUT_MS)
        assertEquals(90_000L, TogetherHubViewModel.WORK_ROOM_CREATE_TIMEOUT_MS)
        assertEquals(expectedTimeoutMs, GamesViewModel.ROOM_CREATE_UX_TIMEOUT_MS)
        assertEquals(expectedTimeoutMs, TogetherHubViewModel.WORK_ROOM_CREATE_TIMEOUT_MS)

        // (a) GamesViewModel launchGame + createRematchRoom survive a 60s cold-start (> legacy 45s cap)
        val slowRepo = V122FakeTogetherRepo(
            createHandler = { gameType ->
                delay(60_000L)
                GatewayResult.Success(RoomCreateResult("http://192.168.1.10:6322/native/cold_start_$gameType", gameType))
            },
            createTogetherHandler = { mode ->
                delay(60_000L)
                GatewayResult.Success(RoomCreateResult("http://192.168.1.10:6322/join/cold_start_$mode", mode))
            },
        )
        val gamesVm = GamesViewModel(
            companionRepository = V122FakeCompanionRepo(),
            togetherRepository = slowRepo,
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        val gamesCollector = backgroundScope.launch(testDispatcher) { gamesVm.uiState.collect {} }

        val gomoku = GameCatalogItem("native_v2:gomoku", "五子棋", "木纹棋盘，默契对弈", "⚫", null, true)
        gamesVm.launchGame(gomoku)
        advanceTimeBy(50_000L)
        runCurrent()
        assertEquals("Should still be launching at 50s (no premature 45s timeout)", "native_v2:gomoku", gamesVm.uiState.value.launchingGameType)
        assertNull("Should have no timeout error at 50s", gamesVm.uiState.value.errorMessage)

        advanceTimeBy(10_000L)
        runCurrent()
        val launchEvent = gamesVm.launchEvents.first()
        assertEquals("http://192.168.1.10:6322/native/cold_start_native_v2:gomoku", launchEvent.roomUrl)
        assertNull(gamesVm.uiState.value.errorMessage)
        assertNull(gamesVm.uiState.value.launchingGameType)

        var rematchUrl: String? = null
        gamesVm.createRematchRoom("native_v2:gomoku", "五子棋") { rematchUrl = it }
        advanceTimeBy(50_000L)
        runCurrent()
        assertTrue("Rematch should still be pending at 50s", gamesVm.uiState.value.isCreatingRematch)
        assertNull(gamesVm.uiState.value.rematchError)
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals("http://192.168.1.10:6322/native/cold_start_native_v2:gomoku", rematchUrl)
        assertFalse(gamesVm.uiState.value.isCreatingRematch)

        // (b) TogetherHubViewModel launchWorkTogether survives a 60s cold-start (> legacy 45s cap)
        val hubVm = TogetherHubViewModel(
            companionRepository = V122FakeCompanionRepo(),
            togetherRepository = slowRepo,
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        val hubCollector = backgroundScope.launch(testDispatcher) { hubVm.uiState.collect {} }

        hubVm.launchWorkTogether()
        advanceTimeBy(50_000L)
        runCurrent()
        assertTrue("Work room should still be creating at 50s", hubVm.uiState.value.isCreatingRoom)
        assertNull("Should have no timeout error at 50s", hubVm.uiState.value.errorMessage)

        advanceTimeBy(10_000L)
        runCurrent()
        val workUrl = hubVm.workRoomNavigationEvents.first()
        assertEquals("http://192.168.1.10:6322/join/cold_start_work", workUrl)
        assertFalse(hubVm.uiState.value.isCreatingRoom)
        assertNull(hubVm.uiState.value.errorMessage)

        // (c) Truly hung requests (> 90s) still time out cleanly at 90_000L
        val hangingGate = CompletableDeferred<GatewayResult<RoomCreateResult>>()
        val hangingRepo = V122FakeTogetherRepo(
            createHandler = { hangingGate.await() },
            createTogetherHandler = { hangingGate.await() },
        )
        val hangingGamesVm = GamesViewModel(
            companionRepository = V122FakeCompanionRepo(),
            togetherRepository = hangingRepo,
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        val hangingHubVm = TogetherHubViewModel(
            companionRepository = V122FakeCompanionRepo(),
            togetherRepository = hangingRepo,
            privacySettingsRepository = V122FakeSettingsRepo(),
            hapticEngine = V122NoOpHaptics(),
        )
        val hGamesCollector = backgroundScope.launch(testDispatcher) { hangingGamesVm.uiState.collect {} }
        val hHubCollector = backgroundScope.launch(testDispatcher) { hangingHubVm.uiState.collect {} }

        hangingGamesVm.launchGame(gomoku)
        hangingHubVm.launchWorkTogether()
        advanceTimeBy(89_000L)
        runCurrent()
        assertEquals("native_v2:gomoku", hangingGamesVm.uiState.value.launchingGameType)
        assertTrue(hangingHubVm.uiState.value.isCreatingRoom)

        advanceTimeBy(1_000L)
        runCurrent()
        assertNull(hangingGamesVm.uiState.value.launchingGameType)
        assertTrue(hangingGamesVm.uiState.value.errorMessage.orEmpty().contains("超时"))
        assertFalse(hangingHubVm.uiState.value.isCreatingRoom)
        assertTrue(hangingHubVm.uiState.value.errorMessage.orEmpty().contains("超时"))

        gamesCollector.cancel()
        hubCollector.cancel()
        hGamesCollector.cancel()
        hHubCollector.cancel()
    }
}

private class V122FakeTogetherRepo(
    private val createHandler: suspend (String) -> GatewayResult<RoomCreateResult>,
    private val endRoomHandler: suspend (String) -> GatewayResult<Boolean> = { GatewayResult.Success(true) },
    private val createTogetherHandler: suspend (String) -> GatewayResult<RoomCreateResult> = { GatewayResult.Error("unused") },
    initialStats: List<GameStatsRecord> = emptyList(),
) : TogetherRepository {
    val clearedRequestIds = mutableListOf<String>()
    override val lastWatched: Flow<WatchResumeRecord?> = flowOf(null)
    override val localBooks: Flow<List<LocalBookRecord>> = flowOf(emptyList())
    override val gameStats: Flow<List<GameStatsRecord>> = MutableStateFlow(initialStats)
    override suspend fun createTogetherRoom(mode: String): GatewayResult<RoomCreateResult> = createTogetherHandler(mode)
    override suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult> = createHandler(gameType)
    override fun clearPendingGameRequestId(gameType: String) {
        clearedRequestIds += gameType
    }
    override suspend fun endGameRoom(roomUrl: String): GatewayResult<Boolean> = endRoomHandler(roomUrl)
    override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
    override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) = Unit
    override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
    override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
    override suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
    override suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
}

private class V122FakeCompanionRepo(
    gateway: GatewayStatusData? = null,
) : CompanionRepository {
    override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence(roleName = "林晚"))
    override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(gateway)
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

private class V122FakeSettingsRepo : PrivacySettingsRepository {
    private val state = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.value = transform(state.value)
    }
}

private class V122FakeAuthRepo(
    private val baseUrl: String,
    private val token: String,
) : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState())
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
    override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
    override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
    override suspend fun getActiveSessionToken(): String = token
    override suspend fun getGatewayBaseUrl(): String = baseUrl
    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
    override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = flowOf(emptyList())
}

private class V122FakeWatchDao : WatchResumeDao {
    override fun observeLatest(): Flow<WatchResumeEntity?> = flowOf(null)
    override suspend fun getByUrl(mediaUrl: String): WatchResumeEntity? = null
    override suspend fun upsert(entity: WatchResumeEntity) = Unit
}

private class V122FakeBookDao : LocalBookDao {
    override fun observeAll(): Flow<List<LocalBookEntity>> = flowOf(emptyList())
    override suspend fun getAll(): List<LocalBookEntity> = emptyList()
    override suspend fun getById(id: Long): LocalBookEntity? = null
    override suspend fun upsert(entity: LocalBookEntity): Long = 1L
    override suspend fun updateProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int, updatedAtMs: Long) = Unit
    override suspend fun markSynced(bookId: Long, path: String, pairing: String, remoteId: String) = 1
}

private class V122FakeGameStatsDao : GameStatsDao {
    override suspend fun claimRound(round: com.companion.space.core.database.GameRoundEntity) = 1L
    override suspend fun roundOutcome(identity: String): String? = null
    override fun observeAll(): Flow<List<GameStatsEntity>> = flowOf(emptyList())
    override suspend fun getAll(): List<GameStatsEntity> = emptyList()
    override suspend fun getByType(gameType: String): GameStatsEntity? = null
    override suspend fun upsert(entity: GameStatsEntity) = Unit
}

private class V122NoOpHaptics : HapticFeedbackEngine {
    override fun perform(emotion: HapticEmotion) = Unit
}

private class V122NoOpLiveUpdates : LiveUpdatesController {
    override fun ensureChannels() = Unit
    override fun showActiveLiveUpdate(id: Int, title: String, subtitle: String, progressPercent: Int?, categoryTag: String) = Unit
    override fun cancelLiveUpdate(id: Int) = Unit
    override fun isPromotedNotificationSupported(): Boolean = false
}
