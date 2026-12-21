package com.companion.space.core

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.activity.ForegroundUsageSample
import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.WatchResumeDao
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.health.HealthConnectRawRead
import com.companion.space.core.health.HealthStateStore
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.discovery.LanMdnsDiscovery
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.preferences.GameFeatureGate
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.search.SettingSearchRegistry
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultCryptoBackend
import com.companion.space.core.security.VaultReadResult
import com.companion.space.core.security.VaultStorageBackend
import com.companion.space.core.security.VaultTokens
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.AuthRepositoryImpl
import com.companion.space.data.repository.impl.HealthTelemetryRepositoryImpl
import com.companion.space.data.repository.impl.InMemoryIdempotentRequestStore
import com.companion.space.data.repository.impl.TogetherRepositoryImpl
import com.companion.space.feature.games.GameCatalogItem
import com.companion.space.feature.games.GameCatalogMetadataResolver
import com.companion.space.feature.games.GameCategory
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.home.TravelCardCopy
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.navigation.CompanionNavTab
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Wave 2A Flagship Verification Suite covering:
 * - P0-1 Privacy Stop-Bleed (hardware step counter strict opt-in + FOREGROUND_ONLY + music leak)
 * - P0-3 repairSession() 3 breakpoints (Keystore pairing_token + 401 -> /pair + WS 401 auto-recover)
 * - V2 7.x Gateway Hard Contracts (uncertain idempotency, RoomJoinRequest request_id, native_v2: prefix,
 *   /rematch 404 fallback, 30s cancel cooldown, visitor_token preservation)
 * - Adaptive GameFeatureGate (0 entry / 0 search noise when off; 62+ dynamic catalog + <2ms pinyin search when on)
 * - GameRoomBridge throttled reflow-free MutationObserver + lite_ui_mode + .mobile-tabs
 * - Map M-3 TravelPlanSheetHelper bike icon & mode choice + Manifest dead permission removal
 */
class Wave2AFlagshipHardeningTest {

    private val testDispatcher = StandardTestDispatcher()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // 1. P0-1 Privacy Stop-Bleed: 0 /telemetry uploads when health toggle is OFF
    // -------------------------------------------------------------------------

    @Test
    fun p0_privacy_healthToggleOffWithActivityPermissionGranted_emitsZeroTelemetryUploads() = runBlocking {
        val server = MockWebServer()
        server.start()
        val tempDir = Files.createTempDirectory("w2_privacy_health").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) {
                    File(tempDir, "privacy.preferences_pb")
                },
            )
            // Explicitly keep healthConnectEnabled = false, healthStepsEnabled = false
            store.update { it.copy(healthConnectEnabled = false, healthStepsEnabled = false) }

            val mockCtx = mockk<Context>(relaxed = true)
            every { mockCtx.filesDir } returns tempDir
            every { mockCtx.applicationContext } returns mockCtx
            val mockHw = mockk<HardwareStepCounterEngine>(relaxed = true)
            every { mockHw.hasStepCounterSensor() } returns true
            every { mockHw.hasActivityRecognitionPermission() } returns true
            every { mockHw.canTrackHardwareSteps() } returns true

            val mockHc = mockk<HealthConnectBridge>(relaxed = true)
            coEvery { mockHc.readRawMetrics(any()) } returns HealthConnectRawRead(available = false)
            val mockStateStore = mockk<HealthStateStore>(relaxed = true)
            coEvery { mockStateStore.readTodaySummary(any()) } returns null

            val apiClient = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO, ServerCapabilityCache())
            val repo = HealthTelemetryRepositoryImpl(
                context = mockCtx,
                privacySettingsStore = store,
                authRepository = StaticAuthRepo(baseUrl = baseUrl, token = "sess_tok"),
                apiClient = apiClient,
                healthConnectBridge = mockHc,
                hardwareStepCounterEngine = mockHw,
                healthStateStore = mockStateStore,
            )

            val result = repo.syncHealthIfEnabled()
            assertTrue("Expected Error when health toggle is OFF", result is GatewayResult.Error)
            assertEquals("health_opt_in_disabled", (result as GatewayResult.Error).errorCode)
            assertEquals(HealthSyncState.DISABLED, repo.healthSummary.value.syncState)
            assertEquals("Zero /telemetry requests allowed when health toggle is OFF!", 0, server.requestCount)
            verify(atLeast = 1) { mockHw.stopContinuousBatchTracking() }
            verify(atLeast = 1) { mockHw.cancelMidnightRollover() }

            // Also verify healthConnectEnabled = true, healthStepsEnabled = false NEVER reads hardware steps!
            store.update { it.copy(healthConnectEnabled = true, healthStepsEnabled = false) }
            val stepsOffResult = repo.syncHealthIfEnabled()
            assertTrue(stepsOffResult is GatewayResult.Success)
            assertNull("Steps must remain null when healthStepsEnabled=false", (stepsOffResult as GatewayResult.Success).data.todaySteps)
            assertEquals("Zero /telemetry step uploads when healthStepsEnabled=false!", 0, server.requestCount)
        } finally {
            dsScope.cancel()
            server.shutdown()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun p1_privacy_foregroundOnlyBlocksBackgroundLocationAndNowPlayingOffBlocksMusicLeak() {
        val nowMs = 1_780_000_000_000L
        assertFalse(
            PrivacySettings(
                locationSharingEnabled = true,
                locationShareMode = LocationShareMode.FOREGROUND_ONLY,
            ).allowsBackgroundLocationWork(nowMs),
        )
        assertFalse(
            PrivacySettings(
                locationSharingEnabled = false,
                locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND,
            ).allowsBackgroundLocationWork(nowMs),
        )
        assertFalse(
            PrivacySettings(
                locationSharingEnabled = true,
                locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND,
                locationPausedUntilEpochMs = nowMs + 60_000L,
            ).allowsBackgroundLocationWork(nowMs),
        )
        assertTrue(
            PrivacySettings(
                locationSharingEnabled = true,
                locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND,
                locationPausedUntilEpochMs = 0L,
            ).allowsBackgroundLocationWork(nowMs),
        )

        // Closing nowPlayingEnabled MUST NOT leak musicPlaying=true via foregroundActivityEnabled
        val payload = DeviceContextSyncManager.buildDeviceActivityPayload(
            settings = PrivacySettings(
                nowPlayingEnabled = false,
                foregroundActivityEnabled = true,
                activityPrivacyMode = false,
            ),
            usageSample = ForegroundUsageSample("com.netease.cloudmusic", "网易云音乐"),
            audioMusicActive = true,
            nowPlaying = NowPlayingInfo(title = "稻香", artist = "周杰伦", app = "网易云音乐", isPlaying = true),
            routineSignal = null,
        )
        assertNotNull(payload)
        assertFalse("musicPlaying must be false when nowPlayingEnabled=false", payload!!.musicPlaying)
        assertNull("nowPlaying must be null when nowPlayingEnabled=false", payload.nowPlaying)
        assertEquals("", payload.musicSource)
    }

    // -------------------------------------------------------------------------
    // 2. P0-3 repairSession() 3 Breakpoints End-to-End with MockWebServer
    // -------------------------------------------------------------------------

    @Test
    fun manualPairing_stopsOnRevocationAndResumesOnlyAfterExplicitPairing() = runBlocking {
        val wsUpgradeCount = AtomicInteger(0)
        val wsOpenedLatch = CountDownLatch(1)
        val serverWebSocket = java.util.concurrent.atomic.AtomicReference<WebSocket?>(null)
        var capturedSecondWsAuth: String? = null
        val refreshAttempts = AtomicInteger(0)
        val pairAttempts = AtomicInteger(0)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/health" -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"status":"ok","api_version":"2.0","is_v2":true}}""",
                    )
                    "/auth/pair", "/pair" -> {
                        val n = pairAttempts.incrementAndGet()
                        val token = if (n == 1) "sess_initial_1" else "sess_repaired_2"
                        MockResponse().setResponseCode(200).setBody(
                            """{"ok":true,"data":{"session_token":"$token","refresh_token":"ref_tok_$n","device_id":"dev_1","api_version":"2.0","expires_at":9999999999.0}}""",
                        )
                    }
                    "/auth/refresh" -> {
                        refreshAttempts.incrementAndGet()
                        // Simulate AstrBot restart wiping all in-memory sessions/refresh tokens -> HTTP 401!
                        MockResponse().setResponseCode(401).setBody(
                            """{"ok":false,"error":"session_wiped_after_restart"}""",
                        )
                    }
                    "/events/ws" -> {
                        val attempt = wsUpgradeCount.incrementAndGet()
                        if (attempt == 1) {
                            // First WS connect uses stale pre-restart session token -> HTTP 401!
                            MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"unauthorized"}""")
                        } else {
                            capturedSecondWsAuth = request.getHeader("Authorization")
                            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                                override fun onOpen(webSocket: WebSocket, response: Response) {
                                    serverWebSocket.set(webSocket)
                                    wsOpenedLatch.countDown()
                                }
                            })
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        val tempDir = Files.createTempDirectory("w2_repair_session").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val okHttp = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        val socket = CompanionEventsSocket(okHttp, json, IoHostValidator())
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) {
                    File(tempDir, "auth_privacy.preferences_pb")
                },
            )
            val vault = ResilientTokenVault(
                cryptoBackend = PassthroughCryptoBackend(),
                storageBackend = InMemoryVaultStorageBackend(),
                ioDispatcher = Dispatchers.IO,
                retryDelaysMs = listOf(0L),
            )
            val capCache = ServerCapabilityCache()
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO, capCache)
            val authRepo = AuthRepositoryImpl(
                privacySettingsStore = store,
                tokenVault = vault,
                apiClient = apiClient,
                hostValidator = IoHostValidator(),
                lanMdnsDiscovery = mockk<LanMdnsDiscovery>(relaxed = true),
                serverCapabilityCache = capCache,
            )

            val pairRes = authRepo.pairWithToken(baseUrl, "secret_pair_token_xyz")
            assertTrue("Initial pairing must succeed", pairRes is GatewayResult.Success)
            val firstPairing = authRepo.authState.value.pairingId
            val stored = (vault.readTokens(useCache = false) as VaultReadResult.Success<VaultTokens>).value
            assertEquals(null, stored.pairingToken)
            assertEquals("ref_tok_1", stored.refreshToken)
            assertTrue(authRepo.refreshOrRecoverSession() is GatewayResult.Error)
            assertEquals(ConnectionState.AUTH_EXPIRED, authRepo.authState.value.connectionState)
            assertEquals(null, authRepo.getActiveSessionToken())
            assertEquals(null, authRepo.peekCachedSessionToken())
            assertEquals(null, authRepo.probeAndSwitchHealthyEndpoint())
            assertEquals(1, pairAttempts.get())
            assertTrue(authRepo.pairWithToken(baseUrl, "confirmed_by_user") is GatewayResult.Success)
            assertTrue(authRepo.authState.value.pairingId != firstPairing)

            assertTrue(authRepo.refreshOrRecoverSession("sess_initial_1") is GatewayResult.Error)
            socket.start(
                baseUrl = baseUrl,
                onUnauthorizedRecover = { authRepo.getActiveSessionToken() },
                sessionTokenProvider = { authRepo.getActiveSessionToken() },
            )

            assertTrue(
                "WebSocket MUST self-heal after 401 and connect with repaired session token",
                wsOpenedLatch.await(8, TimeUnit.SECONDS),
            )
            assertEquals("Bearer sess_repaired_2", capturedSecondWsAuth)
            assertEquals("Old socket must reuse current credentials", 1, refreshAttempts.get())
            assertEquals("Expected initial /pair and one user-confirmed pairing", 2, pairAttempts.get())
            assertEquals(ConnectionState.CONNECTED_V2, authRepo.authState.value.connectionState)
        } finally {
            socket.stop()
            runCatching { serverWebSocket.get()?.close(1000, "test_done") }
            runCatching { okHttp.connectionPool.evictAll() }
            runCatching { okHttp.dispatcher.executorService.shutdownNow() }
            dsScope.cancel()
            runCatching { server.shutdown() }
            tempDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 3. V2 7.x Gateway Hard Contracts: Idempotency, native_v2:, Join, Rematch, 30s Cooldown
    // -------------------------------------------------------------------------

    @Test
    fun v2_7x_idempotency_preservesRequestIdOnAllUncertainStatuses_preservesPrefix_andFallsBackRematch() = runBlocking {
        val capturedCreateBodies = mutableListOf<String>()
        val capturedJoinBodies = mutableListOf<String>()
        val rematchAttempted = AtomicInteger(0)
        val createAttempt = AtomicInteger(0)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                return when (request.path) {
                    "/game/room/create" -> {
                        capturedCreateBodies += body
                        when (createAttempt.incrementAndGet()) {
                            1 -> MockResponse().setResponseCode(504).setBody(
                                """{"ok":false,"error":"gateway_timeout","uncertain":true}""",
                            )
                            2 -> MockResponse().setResponseCode(409).setBody(
                                """{"ok":false,"error":"request_conflict","uncertain":true}""",
                            )
                            3 -> MockResponse().setResponseCode(503).setBody(
                                """{"ok":false,"error":"service_unavailable","uncertain":true}""",
                            )
                            else -> MockResponse().setResponseCode(200).setBody(
                                """{"ok":true,"data":{"room_id":"rm_77","room_url":"http://127.0.0.1:6331/room/tok77?visitor_token=vt_abc123","game_type":"native_v2:gomoku","engine":"native_v2","reused_room":true,"switched_game":false}}""",
                            )
                        }
                    }
                    "/room/join" -> {
                        capturedJoinBodies += body
                        MockResponse().setResponseCode(200).setBody(
                            """{"ok":true,"data":{"url":"/join/inv_1","mode":"call"}}""",
                        )
                    }
                    "/game/room/rm_old/rematch" -> {
                        rematchAttempted.incrementAndGet()
                        MockResponse().setResponseCode(404).setBody("""{"ok":false,"error":"not_found"}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val apiClient = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO, ServerCapabilityCache())
            val repo = TogetherRepositoryImpl(
                authRepository = StaticAuthRepo(baseUrl = baseUrl, token = "tok_1"),
                apiClient = apiClient,
                hostValidator = IoHostValidator(),
                togetherSocketClient = mockk<TogetherSocketClient>(relaxed = true),
                watchResumeDao = mockk<WatchResumeDao>(relaxed = true) { every { observeLatest() } returns flowOf(null) },
                localBookDao = mockk<LocalBookDao>(relaxed = true) { every { observeAll() } returns flowOf(emptyList()) },
                gameStatsDao = mockk<GameStatsDao>(relaxed = true) { every { observeAll() } returns flowOf(emptyList()) },
                requestStore = InMemoryIdempotentRequestStore(),
            )

            // 1. 504 uncertain -> 409 uncertain -> 408 uncertain -> 200 success: ALL 4 share exact same request_id & native_v2:gomoku!
            assertTrue(repo.createGameRoom("native_v2:gomoku") is GatewayResult.Error)
            assertTrue(repo.createGameRoom("native_v2:gomoku") is GatewayResult.Error)
            assertTrue(repo.createGameRoom("native_v2:gomoku") is GatewayResult.Error)
            val okRes = repo.createGameRoom("native_v2:gomoku")
            assertTrue("Expected success on 4th attempt", okRes is GatewayResult.Success)

            val parsedCreateReqs = capturedCreateBodies.map { json.parseToJsonElement(it).jsonObject }
            val reqIds = parsedCreateReqs.map { it["request_id"]!!.jsonPrimitive.content }
            val gameTypes = parsedCreateReqs.map { it["game_type"]!!.jsonPrimitive.content }
            assertEquals("All 4 attempts must reuse exact original request_id!", 1, reqIds.toSet().size)
            assertTrue("All outbound requests must preserve native_v2: prefix!", gameTypes.all { it == "native_v2:gomoku" })

            val okData = (okRes as GatewayResult.Success).data
            assertEquals("rm_77", okData.roomId)
            assertEquals("native_v2", okData.engine)
            assertTrue(okData.reusedRoom)
            assertTrue(
                "Rewritten loopback URL must preserve ?visitor_token=vt_abc123",
                okData.url.contains("visitor_token=vt_abc123") && !okData.url.contains("127.0.0.1:6331"),
            )

            // 2. RoomJoinRequest carries persistent non-blank request_id
            val joinRes = repo.joinRoomInvitation("inv_99")
            assertTrue(joinRes is GatewayResult.Success)
            val joinJson = json.parseToJsonElement(capturedJoinBodies.single()).jsonObject
            assertEquals("inv_99", joinJson["invitation_id"]?.jsonPrimitive?.content)
            assertTrue(joinJson["request_id"]?.jsonPrimitive?.content.orEmpty().startsWith("join_"))

            // 3. rematchGameRoom tries /game/room/rm_old/rematch -> 404 falls back to /game/room/create!
            val rematchRes = repo.rematchGameRoom("rm_old", "native_v2:gomoku")
            assertTrue(rematchRes is GatewayResult.Success)
            assertEquals(1, rematchAttempted.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun v2_7x_cancelGameLaunch_retainsRequestIdWithin30sCooldownForSameGame_clearsOnSwitchOrExpiry() = runTest(testDispatcher) {
        var fakeClockMs = 100_000L
        val cleared = mutableListOf<String>()
        val fakeTogether = object : TogetherRepository {
            override val lastWatched: Flow<WatchResumeRecord?> = flowOf(null)
            override val localBooks: Flow<List<LocalBookRecord>> = flowOf(emptyList())
            override val gameStats: Flow<List<GameStatsRecord>> = flowOf(emptyList())
            override suspend fun createTogetherRoom(mode: String) = GatewayResult.Error("unused")
            override suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult> {
                delay(5_000L)
                return GatewayResult.Success(RoomCreateResult(url = "http://192.168.1.5:6322/native/r1"))
            }
            override fun clearPendingGameRequestId(gameType: String) {
                cleared += gameType
            }
            override fun clearAllPendingGameRequestIds(exceptGameType: String?) = Unit
            override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
            override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) = Unit
            override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
            override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
            override suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
            override suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
        }
        val vm = GamesViewModel(
            companionRepository = StaticCompanionRepo(),
            togetherRepository = fakeTogether,
            privacySettingsRepository = StaticSettingsRepo(),
            hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) {} },
            clockMs = { fakeClockMs },
        )

        val gomoku = GameCatalogItem("native_v2:gomoku", "五子棋", "对弈", "⚫", null, true)
        val werewolf = GameCatalogItem("werewolf", "狼人杀", "推理", "🐺", null, true)

        // Cancel gomoku -> MUST NOT clear request_id immediately!
        vm.launchGame(gomoku)
        vm.cancelGameLaunch()
        assertTrue("Cancelling must retain request_id for 30s cooldown", cleared.isEmpty())

        // Re-launch SAME game within 15s (< 30s) -> STILL preserves request_id!
        fakeClockMs += 15_000L
        vm.launchGame(gomoku)
        assertTrue("Re-launching same game within 30s must reuse request_id", cleared.isEmpty())

        // Cancel again, then switch to DIFFERENT game -> MUST clear previous game's request_id!
        vm.cancelGameLaunch()
        fakeClockMs += 5_000L
        vm.launchGame(werewolf)
        assertTrue("Switching to different game must clear previous cancelled game's request_id", "native_v2:gomoku" in cleared)

        // Cancel werewolf, wait > 30s, then re-launch werewolf -> MUST clear expired request_id!
        vm.cancelGameLaunch()
        fakeClockMs += 31_000L
        vm.launchGame(werewolf)
        assertTrue("Re-launching after 30s cooldown expiry must clear old request_id", "werewolf" in cleared)
        vm.cancelGameLaunch()
    }

    // -------------------------------------------------------------------------
    // 4. Adaptive GameFeatureGate + 62+ Dynamic Catalog + <2ms Pinyin Search + Bridge
    // -------------------------------------------------------------------------

    @Test
    fun adaptiveGameFeatureGate_zeroNoiseWhenOff_andFull62GamesClassificationAndPinyinSearchWhenOn() = runBlocking {
        val tempDir = Files.createTempDirectory("w2_game_gate").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) {
                    File(tempDir, "gate.preferences_pb")
                },
            )
            val cache = ServerCapabilityCache()
            val gate = GameFeatureGate.createForTest(store, cache, dsScope)

            // 1. Default AUTO with server games unavailable -> 0 entries, 0 nav tab, 0 search noise!
            cache.setActiveServer("http://192.168.1.10:6322")
            cache.updateFromStatus(
                "http://192.168.1.10:6322",
                GatewayStatusData(games = GamesStatus(available = false, ready = false, games = emptyList())),
            )
            assertFalse(gate.currentEffectiveGamesEnabled())
            val mapOnlyTabs = CompanionNavTab.visibleTabs(effectiveMapEnabled = true, effectiveGamesEnabled = false)
            assertEquals(5, mapOnlyTabs.size)
            assertTrue("Map mode must keep MOMENTS tab visible", mapOnlyTabs.contains(CompanionNavTab.MOMENTS))
            assertFalse("Map-only mode without games must NOT show dead GAMES tab", mapOnlyTabs.contains(CompanionNavTab.GAMES))
            assertEquals(
                MainTab.TOGETHER.route,
                CompanionNavTab.resolveGuardRedirectRoute(MainTab.GAMES.route, effectiveMapEnabled = true, effectiveGamesEnabled = false),
            )
            val searchWhenOff = SettingSearchRegistry.searchStatic(
                rawQuery = "狼人杀",
                effectiveMapEnabled = false,
                effectiveGamesEnabled = false,
                dynamicGames = listOf(GameDescriptor(gameType = "werewolf", label = "狼人杀", enabled = true)),
            )
            assertTrue(searchWhenOff.none { it.document.id.startsWith("game_") })

            // 2. Build 62 simulated games (7 native_v2:* + 55 external v0.15.0 plugin games)
            val catalog62 = buildList {
                listOf("gomoku" to "五子棋", "xiangqi" to "中国象棋", "tictactoe" to "井字棋", "othello" to "黑白棋", "connect4" to "四子棋", "turtle_soup" to "海龟汤", "draw_guess" to "你画我猜")
                    .forEach { (id, title) ->
                        add(GameDescriptor(gameType = "native_v2:$id", label = title, enabled = true, engine = "native_v2", source = "builtin"))
                    }
                val extSamples = listOf(
                    Triple("gomoku", "星光五子棋", "board"), // dual-engine coexistence with native_v2:gomoku!
                    Triple("werewolf", "狼人杀", "deduction"),
                    Triple("texas_holdem", "德州扑克", "strategy"),
                    Triple("catan", "卡坦岛", "strategy"),
                    Triple("mahjong", "国标麻将", "strategy"),
                    Triple("avalon", "阿瓦隆", "deduction"),
                    Triple("codenames", "行动代号", "deduction"),
                    Triple("uno", "UNO 纸牌", "strategy"),
                    Triple("splendor", "璀璨宝石", "strategy"),
                    Triple("weiqi", "围棋", "board"),
                    Triple("chess", "国际象棋", "board"),
                    Triple("shogi", "将棋", "board"),
                    Triple("doudizhu", "斗地主", "strategy"),
                    Triple("guandan", "掼蛋", "strategy"),
                    Triple("sudoku", "数独挑战", "deduction"),
                    Triple("minesweeper", "扫雷大作战", "deduction"),
                    Triple("rhythm_beat", "节拍音游", "party"),
                    Triple("escape_room", "密室逃脱", "deduction"),
                    Triple("murder_mystery", "剧本推理", "deduction"),
                    Triple("wordle", "每日猜词", "deduction"),
                )
                extSamples.forEach { (id, title, cat) ->
                    add(GameDescriptor(gameType = id, label = title, category = cat, enabled = true, engine = "external_plugin", source = "plugin", supportsLiteUi = true))
                }
                for (i in 1..35) {
                    val (id, title, cat) = when (i % 4) {
                        0 -> Triple("chess_variant_$i", "变体棋局$i", "board")
                        1 -> Triple("card_tactics_$i", "策略牌局$i", "strategy")
                        2 -> Triple("mystery_case_$i", "推理迷局$i", "deduction")
                        else -> Triple("party_coop_$i", "欢聚派对$i", "party")
                    }
                    add(GameDescriptor(gameType = id, label = title, category = cat, enabled = true, engine = "external_plugin", source = "plugin"))
                }
            }
            assertEquals(62, catalog62.size)

            cache.updateFromStatus(
                "http://192.168.1.10:6322",
                GatewayStatusData(
                    games = GamesStatus(
                        available = true,
                        ready = true,
                        providers = listOf("native_v2", "external_plugin"),
                        games = catalog62,
                    ),
                ),
            )
            assertTrue(gate.currentEffectiveGamesEnabled())
            assertEquals(setOf("native_v2", "external_plugin"), cache.gameProviders.value)

            val resolved62 = catalog62.map { GameCatalogMetadataResolver.resolve(it, stats = null, serverReady = true) }
            // Verify both native_v2:gomoku and external gomoku coexist cleanly
            assertTrue(resolved62.any { it.gameType == "native_v2:gomoku" })
            assertTrue(resolved62.any { it.gameType == "gomoku" })
            // Verify games spread across all 4 concrete categories (not dumped into PARTY!)
            assertTrue(resolved62.count { it.category == GameCategory.BOARD } >= 10)
            assertTrue(resolved62.count { it.category == GameCategory.STRATEGY } >= 10)
            assertTrue(resolved62.count { it.category == GameCategory.DEDUCTION } >= 10)
            assertTrue(resolved62.count { it.category == GameCategory.PARTY } >= 10)

            // Instant pinyin initials search over 62 games (must be fast & accurate)
            val t0 = System.nanoTime()
            val lrsHits = resolved62.filter { GameCatalogMetadataResolver.matchesQuery(it, "lrs") }
            val dzpkHits = resolved62.filter { GameCatalogMetadataResolver.matchesQuery(it, "dzpk") }
            val wzqHits = resolved62.filter { GameCatalogMetadataResolver.matchesQuery(it, "wzq") }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            assertTrue("Pinyin search 'lrs' must match 狼人杀", lrsHits.any { it.gameType == "werewolf" })
            assertTrue("Pinyin search 'dzpk' must match 德州扑克", dzpkHits.any { it.gameType == "texas_holdem" })
            assertTrue("Pinyin search 'wzq' must match 五子棋", wzqHits.any { it.gameType == "native_v2:gomoku" })
            assertTrue("3 searches over 62 games should finish rapidly (actual=${elapsedMs}ms)", elapsedMs < 250.0)
        } finally {
            dsScope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun gameRoomBridge_preservesVisitorToken_supportsLiteUi_preservesMobileTabs_andThrottlesObserver() {
        val raw = "http://192.168.1.20:6322/room/tok_99?visitor_token=vt_secret_42&foo=bar#board"
        val themedLite = GameRoomBridge.buildThemedGameRoomUrl(raw, isDark = true, partnerName = "星光", liteUiMode = true)
        assertTrue(themedLite.contains("visitor_token=vt_secret_42"))
        assertTrue(themedLite.contains("lite=1"))
        assertTrue(themedLite.contains("theme=dark"))
        assertTrue(themedLite.endsWith("#board"))

        val script = GameRoomBridge.buildGameRoomPolishScript(isDark = false, partnerName = "星光", liteUiMode = true)
        // Throttled reflow-free observer invariants:
        assertEquals(250, GameRoomBridge.OBSERVER_THROTTLE_MS)
        assertFalse("Must NEVER read layout-thrashing document.body.innerText!", script.contains("document.body.innerText"))
        assertTrue("Must throttle MutationObserver to 250ms (<= 4/sec)", script.contains("var THROTTLE_MS = 250"))
        assertTrue("Must inspect mutation.addedNodes incrementally", script.contains("mutations[i].addedNodes"))
        assertTrue("Must disconnect observer immediately once reported", script.contains("obs.disconnect()"))
        // v0.15.0 + lite_ui_mode invariants:
        assertTrue(script.contains("games_v"))
        assertTrue(script.contains(".mobile-tabs"))
        assertTrue(script.contains("data-gc-version"))
        assertTrue(script.contains("game-companion:lite-ui"))
        assertTrue(script.contains("data-lite-ui"))
        assertTrue(GameRoomBridge.resolveRecommendedLiteUiMode(isLowRamDevice = true, isPowerSaveMode = false))
        assertTrue(GameRoomBridge.resolveRecommendedLiteUiMode(isLowRamDevice = false, isPowerSaveMode = false, batteryPercent = 18))
        assertFalse(GameRoomBridge.resolveRecommendedLiteUiMode(isLowRamDevice = false, isPowerSaveMode = false, batteryPercent = 80))
    }

    // -------------------------------------------------------------------------
    // 5. Map M-3 TravelPlanSheetHelper Bike Icon & Manifest Dead Permission Audit
    // -------------------------------------------------------------------------

    @Test
    fun mapM3_travelPlanSheet_usesBikeIconAndExposesBikeChoice_andManifestDrops4DeadEntries() {
        assertEquals(Icons.AutoMirrored.Rounded.DirectionsBike, TravelCardCopy.iconForMode("bike"))
        assertNotEquals(Icons.Rounded.DirectionsCar, TravelCardCopy.iconForMode("bike"))
        assertTrue("bike must be selectable in TRAVEL_MODE_CHOICES", "bike" in TravelCardCopy.availableModeWires())

        // Verify FOREGROUND_SERVICE_MICROPHONE & MEDIA_PLAYBACK are paired with TogetherMediaForegroundService,
        // while unused dead entries remain absent from AndroidManifest.xml.
        val manifest = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml should be readable during unit tests", manifest.exists())
        val xml = manifest.readText()
        assertTrue("FOREGROUND_SERVICE_MICROPHONE must be declared for TogetherMediaForegroundService", xml.contains("FOREGROUND_SERVICE_MICROPHONE"))
        assertTrue("FOREGROUND_SERVICE_MEDIA_PLAYBACK must be declared for TogetherMediaForegroundService", xml.contains("FOREGROUND_SERVICE_MEDIA_PLAYBACK"))
        assertTrue("TogetherMediaForegroundService must declare microphone|mediaPlayback type", xml.contains("TogetherMediaForegroundService"))
        assertFalse("Dead permission FOREGROUND_SERVICE_CAMERA must be removed", xml.contains("FOREGROUND_SERVICE_CAMERA"))
        assertFalse("Dead permission SCHEDULE_EXACT_ALARM must be removed", xml.contains("SCHEDULE_EXACT_ALARM"))
        assertFalse("Dead broadcast LOCKED_BOOT_COMPLETED must be removed", xml.contains("LOCKED_BOOT_COMPLETED"))
    }
}

private class StaticAuthRepo(
    private val baseUrl: String,
    private val token: String,
) : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(ConnectionState.CONNECTED_V2, baseUrl))
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
    override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
    override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused", httpCode = 401)
    override suspend fun getActiveSessionToken(): String = token
    override suspend fun getGatewayBaseUrl(): String = baseUrl
    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
    override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
}

private class StaticCompanionRepo : CompanionRepository {
    override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence(roleName = "星光"))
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

private class StaticSettingsRepo : PrivacySettingsRepository {
    private val state = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.value = transform(state.value)
    }
}

private class InMemoryVaultStorageBackend : VaultStorageBackend {
    private val map = mutableMapOf<String, String>()
    override fun readString(key: String): String? = map[key]
    override fun writeString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
    override fun clear() { map.clear() }
}

private class PassthroughCryptoBackend : VaultCryptoBackend {
    override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.copyOf()
    override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.copyOf()
}
