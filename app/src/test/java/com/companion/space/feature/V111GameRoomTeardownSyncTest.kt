package com.companion.space.feature

import com.companion.space.core.database.GameRoundEntity
import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.GameStatsEntity
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.database.WatchResumeDao
import com.companion.space.core.database.WatchResumeEntity
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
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
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.InMemoryIdempotentRequestStore
import com.companion.space.data.repository.impl.TogetherRepositoryImpl
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GameRoomTeardownGuard
import com.companion.space.feature.games.GamesViewModel
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * v1.1.1 regression suite proving:
 * 1. Exit teardown completes BOTH `/api/room/{token}/leave` (with `"release":true`) and gateway
 *    `POST /game/room/{roomId}/leave` even when `GamesViewModel.onCleared()` runs synchronously
 *    inside `onExited()` (eliminating the `NavBackStackEntry` pop cancellation race!).
 * 2. `"release": true` is always emitted in `/leave` JSON payloads, and belt-and-suspenders
 *    teardown succeeds even if one of the two endpoints fails or returns 404 on older gateways.
 * 3. Double-exit (`onExited` + `DisposableEffect`, or `onOpenNoteEditor` + `DisposableEffect`)
 *    fires `/leave` strictly ONCE (idempotent!), while configuration changes skip teardown.
 * 4. `gc:finished` JS bridge callback and `normalizeOutcome` notify `GamesViewModel` cleanly
 *    without blocking the UI and strictly deduplicate per round.
 */
class V111GameRoomTeardownSyncTest {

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
    fun exitActiveRoom_completesDirectAndGatewayLeave_evenWhenOnClearedRunsSynchronously() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // Intentional 60ms delay ensures both requests stay in-flight AFTER onCleared() returns!
                return MockResponse()
                    .setResponseCode(200)
                    .setBodyDelay(60, TimeUnit.MILLISECONDS)
                    .setBody("""{"ok":true,"left":true,"released":true}""")
            }
        }
        server.start()
        val singletonAppScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val gwBase = server.url("/").toString().trimEnd('/')
            val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            val apiClient = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO)
            val repo = TogetherRepositoryImpl(
                authRepository = V111FakeAuthRepo(baseUrl = gwBase, token = "tok_v111_secret"),
                apiClient = apiClient,
                hostValidator = IoHostValidator(Dispatchers.IO),
                togetherSocketClient = mockk<TogetherSocketClient>(relaxed = true),
                watchResumeDao = V111FakeWatchDao(),
                localBookDao = V111FakeBookDao(),
                gameStatsDao = V111FakeGameStatsDao(),
                requestStore = InMemoryIdempotentRequestStore(),
                teardownScope = singletonAppScope,
            )
            val vm = GamesViewModel(
                companionRepository = V111FakeCompanionRepo(),
                togetherRepository = repo,
                privacySettingsRepository = V111FakeSettingsRepo(),
                hapticEngine = V111NoOpHaptics(),
            )
            val onClearedMethod = GamesViewModel::class.java.getDeclaredMethod("onCleared")
            onClearedMethod.isAccessible = true

            var exitedSynchronously = false
            val startedAtMs = System.currentTimeMillis()
            vm.exitActiveRoom(
                gameType = "neon_snake",
                roomUrl = "$gwBase/room/tok_snake_1?visitor_token=vt_snake_99&embed=1",
                roomId = "00ed2995",
                onExited = {
                    exitedSynchronously = true
                    // Simulate NavController.popBackStack() synchronously destroying ViewModel!
                    onClearedMethod.invoke(vm)
                },
            )
            val syncElapsedMs = System.currentTimeMillis() - startedAtMs
            assertTrue("onExited must invoke synchronously", exitedSynchronously)
            assertTrue("exitActiveRoom must never block UI waiting on HTTP (elapsed=${syncElapsedMs}ms)", syncElapsedMs < 500L)

            val teardownJob = vm.lastTeardownJobForTest
            assertNotNull("Expected singleton teardown job to be launched", teardownJob)
            withTimeout(5_000L) {
                teardownJob!!.join()
            }

            // Capture both parallel teardown calls: direct room /leave AND gateway /game/room/{roomId}/leave
            val req1 = server.takeRequest(5, TimeUnit.SECONDS)
            val req2 = server.takeRequest(5, TimeUnit.SECONDS)
            assertNotNull("Expected first teardown HTTP call", req1)
            assertNotNull("Expected second belt-and-suspenders gateway HTTP call", req2)

            val byPath = listOf(req1!!, req2!!).associateBy { it.path.orEmpty() }

            val directReq = byPath["/api/room/tok_snake_1/leave?visitor_token=vt_snake_99"]
            assertNotNull("Missing direct /api/room/{token}/leave call; got=${byPath.keys}", directReq)
            assertEquals("POST", directReq!!.method)
            assertEquals("""{"visitor_token":"vt_snake_99","release":true}""", directReq.body.readUtf8())
            assertEquals(gwBase, directReq.getHeader("Origin"))
            assertEquals("Bearer tok_v111_secret", directReq.getHeader("Authorization"))

            val gatewayReq = byPath["/game/room/00ed2995/leave"]
            assertNotNull("Missing gateway /game/room/{roomId}/leave call; got=${byPath.keys}", gatewayReq)
            assertEquals("POST", gatewayReq!!.method)
            val gatewayBody = gatewayReq.body.readUtf8()
            assertTrue("Gateway leave must include room_id: $gatewayBody", gatewayBody.contains(""""room_id":"00ed2995""""))
            assertTrue("Gateway leave must include release=true: $gatewayBody", gatewayBody.contains(""""release":true"""))
            assertTrue("Gateway leave must include visitor_token: $gatewayBody", gatewayBody.contains(""""visitor_token":"vt_snake_99""""))
            assertEquals("Bearer tok_v111_secret", gatewayReq.getHeader("Authorization"))
        } finally {
            singletonAppScope.cancel()
            server.shutdown()
        }
    }

    @Test
    fun leavePayload_alwaysIncludesReleaseTrue_andBeltAndSuspendersToleratesPartialFailure() = runBlocking {
        // 1. Pure endpoint builder checks (with token in URL, without token, and with explicit override)
        val withUrlToken = GameRoomBridge.resolveRoomTeardownEndpoints(
            "http://192.168.1.10:6322/room/tok_1?visitor_token=vt_abc&embed=1",
        )
        assertEquals(1, withUrlToken.size)
        assertEquals("http://192.168.1.10:6322/api/room/tok_1/leave?visitor_token=vt_abc", withUrlToken[0].first)
        assertEquals("""{"visitor_token":"vt_abc","release":true}""", withUrlToken[0].second)

        val withoutToken = GameRoomBridge.resolveRoomTeardownEndpoints(
            "http://192.168.1.10:6322/room/tok_2?embed=1",
        )
        assertEquals(1, withoutToken.size)
        assertEquals("http://192.168.1.10:6322/api/room/tok_2/leave", withoutToken[0].first)
        assertEquals("""{"release":true}""", withoutToken[0].second)

        val withOverride = GameRoomBridge.resolveRoomTeardownEndpoints(
            rawUrl = "http://192.168.1.10:6322/room/tok_3",
            visitorTokenOverride = "vt_override",
        )
        assertEquals("http://192.168.1.10:6322/api/room/tok_3/leave?visitor_token=vt_override", withOverride[0].first)
        assertEquals("""{"visitor_token":"vt_override","release":true}""", withOverride[0].second)

        // 2. Partial failure tolerance: direct /api/room/{token}/leave fails 502, gateway /game/room/{id}/leave succeeds 200
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path.orEmpty().startsWith("/api/room/tok_fail/leave") ->
                    MockResponse().setResponseCode(502).setBody("""{"ok":false}""")
                request.path == "/game/room/rm_saved/leave" ->
                    MockResponse().setResponseCode(200).setBody("""{"ok":true}""")
                request.path.orEmpty().startsWith("/api/room/tok_ok/leave") ->
                    MockResponse().setResponseCode(200).setBody("""{"ok":true}""")
                request.path == "/game/room/rm_legacy/leave" ->
                    MockResponse().setResponseCode(404).setBody("""{"ok":false}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val gwBase = server.url("/").toString().trimEnd('/')
            val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            val repo = TogetherRepositoryImpl(
                authRepository = V111FakeAuthRepo(baseUrl = gwBase, token = "tok_sec"),
                apiClient = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO),
                hostValidator = IoHostValidator(Dispatchers.IO),
                togetherSocketClient = mockk<TogetherSocketClient>(relaxed = true),
                watchResumeDao = V111FakeWatchDao(),
                localBookDao = V111FakeBookDao(),
                gameStatsDao = V111FakeGameStatsDao(),
                requestStore = InMemoryIdempotentRequestStore(),
            )

            // Gateway fallback saves the day when direct proxy fails 502
            val res1 = repo.endGameRoom(
                roomUrl = "$gwBase/room/tok_fail?visitor_token=vt_1",
                roomId = "rm_saved",
            )
            assertTrue("Gateway fallback must yield Success when direct /leave returns 502", res1 is GatewayResult.Success)

            // Older gateway returning 404 on /game/room/{id}/leave still succeeds via direct /leave
            val res2 = repo.endGameRoom(
                roomUrl = "$gwBase/room/tok_ok?visitor_token=vt_2",
                roomId = "rm_legacy",
            )
            assertTrue("Direct /leave success must tolerate 404 on older gateways", res2 is GatewayResult.Success)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun doubleExitGuard_onExitedPlusDisposableEffect_firesStrictlyOnceAndSkipsConfigChange() = runBlocking {
        // 1. GameRoomTeardownGuard: explicit exit + DisposableEffect onDispose -> strictly 1 call
        val guard1 = GameRoomTeardownGuard()
        val guard1Calls = AtomicInteger(0)
        assertTrue(guard1.triggerExplicitExit { guard1Calls.incrementAndGet() })
        assertFalse("DisposableEffect after explicit exit MUST be a no-op", guard1.triggerOnDispose(false) { guard1Calls.incrementAndGet() })
        assertFalse("Repeated explicit exit MUST be a no-op", guard1.triggerExplicitExit { guard1Calls.incrementAndGet() })
        assertEquals(1, guard1Calls.get())

        // 2. GameRoomTeardownGuard: configuration change (rotation/theme) skips teardown, real exit fires strictly once
        val guard2 = GameRoomTeardownGuard()
        val guard2Calls = AtomicInteger(0)
        assertFalse("Config change must NOT tear down room", guard2.triggerOnDispose(true) { guard2Calls.incrementAndGet() })
        assertFalse(guard2.isNotified)
        assertEquals(0, guard2Calls.get())
        assertTrue("Real exit disposal after config change MUST fire teardown", guard2.triggerOnDispose(false) { guard2Calls.incrementAndGet() })
        assertFalse("Duplicate dispose MUST be a no-op", guard2.triggerOnDispose(false) { guard2Calls.incrementAndGet() })
        assertEquals(1, guard2Calls.get())

        // 3. GamesViewModel defense-in-depth: exitActiveRoom + notifyRoomDisposed + duplicate exit -> strictly 1 endGameRoom!
        val teardownCalls = CopyOnWriteArrayList<Triple<String, String, String?>>()
        val fakeRepo = V111RecordingTogetherRepo(teardownCalls)
        val vm = GamesViewModel(
            companionRepository = V111FakeCompanionRepo(),
            togetherRepository = fakeRepo,
            privacySettingsRepository = V111FakeSettingsRepo(),
            hapticEngine = V111NoOpHaptics(),
        )

        var exitCallbacks = 0
        val url1 = "http://192.168.1.10:6322/room/tok_double?visitor_token=vt_d1"
        vm.exitActiveRoom(gameType = "neon_snake", roomUrl = url1, roomId = "rm_double") { exitCallbacks++ }
        assertFalse("notifyRoomDisposed after exitActiveRoom must deduplicate", vm.notifyRoomDisposed("neon_snake", url1, "rm_double"))
        vm.exitActiveRoom(gameType = "neon_snake", roomUrl = url1, roomId = "rm_double") { exitCallbacks++ }

        withTimeout(3_000L) { vm.lastTeardownJobForTest?.join() }
        assertEquals(2, exitCallbacks)
        assertEquals("Double-exit (onExited + DisposableEffect) MUST fire /leave strictly once!", 1, teardownCalls.size)
        assertEquals(Triple(url1, "rm_double", "vt_d1"), teardownCalls.first())

        // 4. Non-exit navigation path (e.g. tapping onOpenNoteEditor -> DisposableEffect without exitActiveRoom) fires strictly once
        val vm2 = GamesViewModel(
            companionRepository = V111FakeCompanionRepo(),
            togetherRepository = fakeRepo,
            privacySettingsRepository = V111FakeSettingsRepo(),
            hapticEngine = V111NoOpHaptics(),
        )
        val url2 = "http://192.168.1.10:6322/room/tok_note?visitor_token=vt_note"
        assertTrue(vm2.notifyRoomDisposed("neon_snake", url2, "rm_note"))
        assertFalse(vm2.notifyRoomDisposed("neon_snake", url2, "rm_note"))
        withTimeout(3_000L) { vm2.lastTeardownJobForTest?.join() }
        assertEquals(2, teardownCalls.size)
        assertEquals(Triple(url2, "rm_note", "vt_note"), teardownCalls[1])

        // 5. Rematch starts a fresh room -> exiting the new room fires teardown cleanly
        val url3 = "http://192.168.1.10:6322/room/tok_rematch?visitor_token=vt_r2"
        vm2.changeActiveRoom(url3, sameRound = false, roomId = "rm_rematch")
        assertTrue(vm2.notifyRoomDisposed("neon_snake", url3, "rm_rematch"))
        withTimeout(3_000L) { vm2.lastTeardownJobForTest?.join() }
        assertEquals(3, teardownCalls.size)
        assertEquals(Triple(url3, "rm_rematch", "vt_r2"), teardownCalls[2])
    }

    @Test
    fun gcFinishedBridgeAndNormalizeOutcome_notifyViewModelWithoutBlockingAndDeduplicate() = runTest(testDispatcher) {
        // 1. JS bridge polish script wires `gc:finished` cleanly and disconnects observer once accepted
        val js = GameRoomBridge.buildGameRoomPolishScript(isDark = false, partnerName = "和纱")
        assertTrue(js.contains("d.type === 'gc:finished'"))
        assertTrue(js.contains("window.${GameRoomBridge.JS_BRIDGE_NAME}.onGameFinished"))
        assertTrue(js.contains("stopObserver()"))

        // 2. Authoritative outcome normalization covers all v0.20.0 / companion enums
        assertEquals("win", GameRoomBridge.normalizeOutcome("human_win"))
        assertEquals("win", GameRoomBridge.normalizeOutcome("team"))
        assertEquals("loss", GameRoomBridge.normalizeOutcome("bot_win"))
        assertEquals("loss", GameRoomBridge.normalizeOutcome("role"))
        assertEquals("loss", GameRoomBridge.normalizeOutcome("role_win"))
        assertEquals("draw", GameRoomBridge.normalizeOutcome("draw"))
        assertNull(GameRoomBridge.normalizeOutcome("随意中文文案"))

        // 3. ViewModel records automatic finish non-blockingly and deduplicates duplicate gc:finished callbacks
        val recordedRounds = CopyOnWriteArrayList<String>()
        val slowRoundRepo = V111RecordingTogetherRepo(
            teardownCalls = CopyOnWriteArrayList(),
            onRecordRound = { identity, _, _, outcome ->
                delay(100L)
                recordedRounds += "$identity:$outcome"
                outcome
            },
        )
        val vm = GamesViewModel(
            companionRepository = V111FakeCompanionRepo(),
            togetherRepository = slowRoundRepo,
            privacySettingsRepository = V111FakeSettingsRepo(),
            hapticEngine = V111NoOpHaptics(),
        )
        assertEquals("win", vm.recordAutomaticMatchResult("00ed2995", "neon_snake", "光轮贪吃蛇", "human_win", "得分 120"))
        assertNull(
            "Duplicate gc:finished for same room MUST be deduplicated",
            vm.recordAutomaticMatchResult("00ed2995", "neon_snake", "光轮贪吃蛇", "win", "得分 120"),
        )
        assertEquals("00ed2995", vm.matchState.value.result?.roomId)
        assertEquals("win", vm.matchState.value.result?.outcome)
    }
}

private class V111RecordingTogetherRepo(
    private val teardownCalls: CopyOnWriteArrayList<Triple<String, String, String?>>,
    private val onRecordRound: (suspend (String, String, String, String) -> String)? = null,
) : TogetherRepository {
    override val lastWatched: Flow<WatchResumeRecord?> = flowOf(null)
    override val localBooks: Flow<List<LocalBookRecord>> = flowOf(emptyList())
    override val gameStats: Flow<List<GameStatsRecord>> = flowOf(emptyList())
    override suspend fun createTogetherRoom(mode: String): GatewayResult<RoomCreateResult> = GatewayResult.Error("unused")
    override suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult> = GatewayResult.Error("unused")
    override suspend fun endGameRoom(
        roomUrl: String,
        roomId: String,
        visitorToken: String?,
    ): GatewayResult<Boolean> {
        teardownCalls += Triple(roomUrl, roomId, visitorToken)
        return GatewayResult.Success(true)
    }
    override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
    override suspend fun recordRound(identity: String, gameType: String, title: String, outcome: String): String =
        onRecordRound?.invoke(identity, gameType, title, outcome) ?: outcome
    override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) = Unit
    override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
    override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
    override suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray) =
        GatewayResult.Success("book_1")
    override suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray) =
        GatewayResult.Success("book_1")
}

private class V111FakeCompanionRepo : CompanionRepository {
    override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence(roleName = "和纱"))
    override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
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

private class V111FakeSettingsRepo : PrivacySettingsRepository {
    private val state = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.value = transform(state.value)
    }
}

private class V111FakeAuthRepo(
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

private class V111FakeWatchDao : WatchResumeDao {
    override fun observeLatest(): Flow<WatchResumeEntity?> = flowOf(null)
    override suspend fun getByUrl(mediaUrl: String): WatchResumeEntity? = null
    override suspend fun upsert(entity: WatchResumeEntity) = Unit
}

private class V111FakeBookDao : LocalBookDao {
    override fun observeAll(): Flow<List<LocalBookEntity>> = flowOf(emptyList())
    override suspend fun getAll(): List<LocalBookEntity> = emptyList()
    override suspend fun getById(id: Long): LocalBookEntity? = null
    override suspend fun upsert(entity: LocalBookEntity): Long = 1L
    override suspend fun updateProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int, updatedAtMs: Long) = Unit
    override suspend fun markSynced(bookId: Long, path: String, pairing: String, remoteId: String) = 1
}

private class V111FakeGameStatsDao : GameStatsDao {
    override suspend fun claimRound(round: GameRoundEntity) = 1L
    override suspend fun roundOutcome(identity: String): String? = null
    override fun observeAll(): Flow<List<GameStatsEntity>> = flowOf(emptyList())
    override suspend fun getAll(): List<GameStatsEntity> = emptyList()
    override suspend fun getByType(gameType: String): GameStatsEntity? = null
    override suspend fun upsert(entity: GameStatsEntity) = Unit
}

private class V111NoOpHaptics : HapticFeedbackEngine {
    override fun perform(emotion: HapticEmotion) = Unit
}
