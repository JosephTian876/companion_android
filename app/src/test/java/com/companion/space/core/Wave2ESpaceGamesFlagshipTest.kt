package com.companion.space.core

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.companion.space.MainActivity
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.LanMdnsDiscovery
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.preferences.GameFeatureGate
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.InMemoryVaultStorage
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultCryptoBackend
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.AuthRepositoryImpl
import com.companion.space.data.repository.impl.CompanionRepositoryImpl
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GameWebMessage
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.games.StarlightGamesCatalog
import com.companion.space.feature.games.computeGamesListHeaderOffset
import com.companion.space.feature.games.resolveInitialDailyFlipAction
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.navigation.IncomingAppAction
import com.companion.space.ui.navigation.resolveHandoffGameType
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Wave2ESpaceGamesFlagshipTest {

    private val testJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val noOpHaptics = object : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
    }

    // -------------------------------------------------------------------------
    // 1. P0 Security: Static Game Asset Interceptor strips Bearer & matches /game-proxy/s/assets/
    // -------------------------------------------------------------------------

    @Test
    fun gameAssetInterceptor_matchesGameProxyStaticAssetsAndNeverLeaksBearerToken() {
        assertTrue(
            SafeWebViewProxyHelper.isStaticGameAssetUrl("http://127.0.0.1:6322/game-proxy/s/assets/app.js?v=1234567890"),
        )
        assertTrue(
            SafeWebViewProxyHelper.isStaticGameAssetUrl("http://127.0.0.1:6322/game-assets/v5.css"),
        )
        assertFalse(
            SafeWebViewProxyHelper.isStaticGameAssetUrl("http://127.0.0.1:6322/game-proxy/api/room/abc/state"),
        )

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/javascript")
                .setBody("console.log('ok');"),
        )
        server.start()
        try {
            val authRepo = mockk<AuthRepository>(relaxed = true)
            every { authRepo.peekCachedSessionToken() } returns "secret_mobile_bearer_token"
            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.gameCompanionLiveEvents } returns emptyFlow()
            val netMonitor = mockk<NetworkReconnectMonitor>(relaxed = true)
            every { netMonitor.transitions } returns MutableSharedFlow()
            every { netMonitor.isOnline } returns MutableStateFlow(true)

            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = mockk(relaxed = true),
                privacySettingsRepository = mockk(relaxed = true),
                hapticEngine = noOpHaptics,
                networkReconnectMonitor = netMonitor,
                authRepository = authRepo,
                localJournalRepository = mockk(relaxed = true),
                webViewCacheClient = OkHttpClient(),
            )
            val interceptor = requireNotNull(vm.createGameAssetCacheInterceptor())
            val assetUrl = server.url("/game-proxy/s/assets/app.js?v=abcdef1234").toString()
            val origin = SafeWebViewOriginGuard.extractOrigin(assetUrl)

            val response = interceptor.fetchSameOriginGet(
                trustedOrigin = origin,
                requestUrl = assetUrl,
                method = "GET",
            )
            assertNotNull("Expected static game asset to be intercepted and served", response)
            assertEquals(200, response!!.statusCode)
            val recorded = server.takeRequest(3, TimeUnit.SECONDS)
            assertNotNull(recorded)
            assertNull("Bearer Authorization MUST NOT leak on static game assets", recorded!!.getHeader("Authorization"))
            assertNull("Mobile token header MUST NOT leak on static game assets", recorded.getHeader("X-Companion-Mobile-Token"))
        } finally {
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 2. P0 Same-Room Rematch Round 2/3 Scoring + Room MIGRATION_8_9
    // -------------------------------------------------------------------------

    @Test
    fun roomMigration8To9_andSameRoomRematchRoundsRecordDistinctly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_w2e_migration_8_9_${System.currentTimeMillis()}.db"
        context.deleteDatabase(dbName)

        // Verify MIGRATION_8_9 preserves legacy game_rounds rows and adds round_number/room_id/recorded_at_ms
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `game_rounds` (`identity` TEXT NOT NULL, `outcome` TEXT NOT NULL, PRIMARY KEY(`identity`))")
                    db.execSQL("INSERT INTO `game_rounds` (`identity`, `outcome`) VALUES ('legacy_round_1', 'win')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        try {
            val sqlDb = helper.writableDatabase
            CompanionDatabase.MIGRATION_8_9.migrate(sqlDb)
            sqlDb.query("SELECT identity, outcome, round_number, room_id, recorded_at_ms FROM game_rounds WHERE identity='legacy_round_1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("legacy_round_1", cursor.getString(0))
                assertEquals("win", cursor.getString(1))
                assertEquals(1, cursor.getInt(2))
                assertEquals("", cursor.getString(3))
                assertEquals(0L, cursor.getLong(4))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }

        // Verify Room v9 DAO stores multiple distinct rounds for the same room_id
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.gameStatsDao()
            val r1 = dao.recordRound("roomA#1", "gomoku", "五子棋", "win", roundNumber = 1, roomId = "roomA")
            val r2 = dao.recordRound("roomA#2", "gomoku", "五子棋", "loss", roundNumber = 2, roomId = "roomA")
            assertEquals("win", r1)
            assertEquals("loss", r2)
            val stats = dao.getByType("gomoku")!!
            assertEquals(1, stats.userWins)
            assertEquals(1, stats.companionWins)
        } finally {
            db.close()
        }
    }

    @Test
    fun gamesViewModel_sameRoomRematchRecordsRound2AndRound3WithoutDroppingSettlement() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val recordedRounds = mutableListOf<Triple<String, Int, String>>()
            val togetherRepo = mockk<TogetherRepository>(relaxed = true)
            every { togetherRepo.gameStats } returns MutableStateFlow(emptyList())
            coEvery {
                togetherRepo.recordRound(any(), any(), any(), any(), any(), any())
            } answers {
                val id = firstArg<String>()
                val outcome = arg<String>(3)
                val roundNum = arg<Int>(4)
                recordedRounds += Triple(id, roundNum, outcome)
                outcome
            }
            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.presence } returns MutableStateFlow(CompanionPresence())
            every { companionRepo.gatewayStatus } returns MutableStateFlow(null)
            every { companionRepo.gameCompanionLiveEvents } returns emptyFlow()
            val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
            every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings())

            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
            )

            vm.changeActiveRoom("http://127.0.0.1:6322/game-proxy/room/same_room", sameRound = false, roomId = "same_room")
            assertEquals("win", vm.recordAutomaticMatchResult("same_room", "xiangqi", "中国象棋", "win", roundNumber = 1))
            // Duplicate round 1 event MUST be deduplicated
            assertNull(vm.recordAutomaticMatchResult("same_room", "xiangqi", "中国象棋", "win", roundNumber = 1))
            advanceUntilIdle()
            assertEquals(1, recordedRounds.size)
            assertEquals(1, recordedRounds[0].second)

            // In-page rematch triggers gc:round-started (same room_id, round 2)
            vm.onRoundStarted(roomId = "same_room", roundNumber = 2)
            assertNull("Settlement must clear when round 2 starts", vm.matchState.value.result)
            assertEquals(2, vm.matchState.value.roundEpoch)

            assertEquals("loss", vm.recordAutomaticMatchResult("same_room", "xiangqi", "中国象棋", "loss", roundNumber = 2))
            advanceUntilIdle()
            assertEquals(2, recordedRounds.size)
            assertEquals(2, recordedRounds[1].second)
            assertNotEquals(recordedRounds[0].first, recordedRounds[1].first)

            // App bar rematch returning same room_id -> round 3
            vm.changeActiveRoom("http://127.0.0.1:6322/game-proxy/room/same_room", sameRound = false, roomId = "same_room", roundNumber = 3)
            assertEquals("draw", vm.recordAutomaticMatchResult("same_room", "xiangqi", "中国象棋", "draw"))
            advanceUntilIdle()
            assertEquals(3, recordedRounds.size)
            assertEquals(3, recordedRounds[2].second)

            // Reused / handoff room (fresh ViewModel entry) initializes roundEpoch=2 and blocks duplicate finish events!
            val reusedVm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
            )
            reusedVm.initializeActiveRoomIfNeeded("http://127.0.0.1:6322/game-proxy/room/reused_rm", "reused_rm", roundNumber = 2)
            assertEquals(2, reusedVm.matchState.value.roundEpoch)
            assertEquals("win", reusedVm.recordAutomaticMatchResult("reused_rm", "gomoku", "五子棋", "win", roundNumber = 0))
            assertNull(
                "Duplicate finish event before rematch MUST be ignored even with higher roundNumber",
                reusedVm.recordAutomaticMatchResult("reused_rm", "gomoku", "五子棋", "win", roundNumber = 2),
            )
            advanceUntilIdle()
            assertEquals(4, recordedRounds.size)
            assertEquals(2, recordedRounds[3].second)

            // After force-rematching to new room-2, a config-change re-invocation with stale initial room-1 MUST NOT roll back room-2!
            reusedVm.changeActiveRoom("http://127.0.0.1:6322/game-proxy/room/room_2", sameRound = false, roomId = "room_2", roundNumber = 1)
            reusedVm.initializeActiveRoomIfNeeded("http://127.0.0.1:6322/game-proxy/room/reused_rm", "reused_rm", roundNumber = 2)
            assertEquals("room_2", reusedVm.matchState.value.roomId)
            assertEquals("http://127.0.0.1:6322/game-proxy/room/room_2", reusedVm.matchState.value.roomUrl)
            assertEquals(1, reusedVm.matchState.value.roundEpoch)
        } finally {
            Dispatchers.resetMain()
        }
    }

    // -------------------------------------------------------------------------
    // 3. GatewayApiClient / TogetherGatewayApi rematchGameRoom(force = true / false)
    // -------------------------------------------------------------------------

    @Test
    fun rematchGameRoom_serializesForceFlagExplicitly() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"url":"/game-proxy/room/r1","room_id":"r1","round_number":2}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"url":"/game-proxy/room/r1","room_id":"r1","round_number":3}}"""))
        server.start()
        try {
            val api = GatewayApiClient(OkHttpClient(), testJson)
            val baseUrl = server.url("/").toString().trimEnd('/')

            val rForce = api.rematchGameRoom(baseUrl, "tok", "r1", "xiangqi", force = true)
            assertTrue("Expected rematch success, got $rForce", rForce is GatewayResult.Success)
            assertEquals(2, (rForce as GatewayResult.Success).data.roundNumber)
            val req1 = server.takeRequest(3, TimeUnit.SECONDS)!!
            val body1 = testJson.parseToJsonElement(req1.body.readUtf8()).jsonObject
            assertEquals("true", body1["force"]?.jsonPrimitive?.content)

            val rSoft = api.rematchGameRoom(baseUrl, "tok", "r1", "xiangqi", force = false)
            assertTrue("Expected rematch success, got $rSoft", rSoft is GatewayResult.Success)
            val req2 = server.takeRequest(3, TimeUnit.SECONDS)!!
            val body2 = testJson.parseToJsonElement(req2.body.readUtf8()).jsonObject
            assertEquals("false", body2["force"]?.jsonPrimitive?.content)
        } finally {
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 4. GameRoomBridge: no .mobile-tabs !important override, round/game events, click script
    // -------------------------------------------------------------------------

    @Test
    fun gameRoomBridge_fixesMobileTabsConflictAndParsesRoundAndGameSwitchMessages() {
        val trimCss = GameRoomBridge.buildV051EmbedTrimCss()
        assertFalse("Must NOT force .mobile-tabs display:flex !important", trimCss.contains("display: flex !important"))
        assertTrue(trimCss.contains("header.topbar"))

        val finished = GameRoomBridge.parseGameWebMessage("""{"type":"gc:finished","outcome":"win","summary":"绝杀","round_number":2}""")
        assertEquals(GameWebMessage.Finished("win", "绝杀", roundNumber = 2), finished)

        val roundStarted = GameRoomBridge.parseGameWebMessage("""{"type":"gc:round-started","room_id":"rm1","game_type":"xiangqi","round_number":3}""")
        assertEquals(GameWebMessage.RoundStarted("rm1", "xiangqi", 3), roundStarted)

        val gameChanged = GameRoomBridge.parseGameWebMessage("""{"type":"gc:game-changed","room_id":"rm1","game_type":"doudizhu","game_title":"斗地主","round_number":1}""")
        assertEquals(GameWebMessage.GameChanged("rm1", "doudizhu", "斗地主", roundNumber = 1), gameChanged)

        val clickGuide = GameRoomBridge.buildClickElementScript("guideButton")
        assertTrue(clickGuide.contains("getElementById('guideButton')"))
        val polishScript = GameRoomBridge.buildGameRoomPolishScript(isDark = false, partnerName = "和纱")
        assertTrue(polishScript.contains("gc:round-started"))
        assertTrue(polishScript.contains("gc:game-changed"))
        assertTrue(polishScript.contains("obs.disconnect()"))
        assertTrue(polishScript.contains("data-game-outcome-restored"))
        assertTrue(polishScript.contains("window.__gcResetOutcomeObserver"))
        assertTrue(GameRoomBridge.buildResetOutcomeObserverScript().contains("__gcResetOutcomeObserver"))

        assertTrue(GameRoomBridge.isWideBoardRecommended("doudizhu"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("paodekuai"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("chinese_checkers"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("starlight_duel"))
    }

    // -------------------------------------------------------------------------
    // 5. 13 Daily Cards: Provider Gating + Dynamic quick_actions + telepathy/surprise contracts + WS live update
    // -------------------------------------------------------------------------

    @Test
    fun dailyChatCards_gateOnGameCompanionProvider_wireContracts_andApplyLiveWsEvents() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val gatewayFlow = MutableStateFlow<GatewayStatusData?>(null)
            val providersFlow = MutableStateFlow<Set<String>>(emptySet())
            val cepActionsFlow = MutableStateFlow<Set<String>>(emptySet())
            val liveEventsFlow = MutableSharedFlow<CompanionPushEvent.GameCompanionEvent>(extraBufferCapacity = 8)

            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "和纱"))
            every { companionRepo.gatewayStatus } returns gatewayFlow
            every { companionRepo.gameProviders } returns providersFlow
            every { companionRepo.gameCompanionCepActions } returns cepActionsFlow
            every { companionRepo.extensionsProbed } returns MutableStateFlow(true)
            every { companionRepo.gameCompanionLiveEvents } returns liveEventsFlow
            every { companionRepo.availableGameCatalog } returns MutableStateFlow(emptyList())
            every { companionRepo.serverGamesAvailable } returns MutableStateFlow(true)

            val togetherRepo = mockk<TogetherRepository>(relaxed = true)
            every { togetherRepo.gameStats } returns MutableStateFlow(emptyList())
            val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
            every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings())

            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect {} }

            // Built-in native_v2 ONLY -> MUST hide the 13 game_companion daily cards!
            providersFlow.value = setOf("native_v2")
            gatewayFlow.value = GatewayStatusData(
                paired = true,
                games = GamesStatus(
                    available = true,
                    ready = true,
                    providers = listOf("native_v2"),
                    games = listOf(GameDescriptor(gameType = "native_v2:gomoku", label = "五子棋", source = "native_v2", enabled = true)),
                ),
            )
            advanceUntilIdle()
            assertTrue("Built-in native_v2 only must NOT display 13 game_companion cards", vm.uiState.value.dailyChatGames.isEmpty())

            // Exact allowlist of actions registered by game-comp/mobile_chat_bridge.py!
            val realBackendActions = setOf(
                "chat_games.list", "chat_games.state", "chat_games.play",
                "daily_fortune.draw", "daily_fortune.status",
                "coupon_pouch.list", "coupon_pouch.draw", "coupon_pouch.redeem",
                "surprise_box.open", "surprise_box.prepare",
                "would_you_rather.next", "would_you_rather.choose",
                "daily_quest.status", "daily_quest.draw", "daily_quest.complete", "daily_quest.redeem",
                "fate_dice.roll",
                "secret_capsule.list", "secret_capsule.seal",
                "telepathy_sync.start",
                "taboo_trap.status",
                "number_bomb.play",
                "idiom_relay.play",
                "story_relay.play",
                "emoji_charades.play",
            )
            // Verify EVERY SINGLE ONE of the 13 games' initial flip action + bare quick actions maps to a REAL registered action (ZERO 404s!)
            for (spec in StarlightGamesCatalog.dailyChatGames) {
                val initAction = resolveInitialDailyFlipAction(spec)
                val (routedInit, _) = GamesViewModel.resolveDailyChatCepRoute(spec, initAction, "", "")
                assertTrue("Initial flip route '$routedInit' for ${spec.id} MUST be registered on backend", routedInit in realBackendActions)
                for (bareVerb in listOf("start", "status", "draw", "lock_user", "guess", "answer", "submit", "add", "redeem", "complete", "prepare", "quick_open", "seal")) {
                    val (routedBare, innerVerb) = GamesViewModel.resolveDailyChatCepRoute(spec, bareVerb, "", "")
                    assertTrue("Bare verb '$bareVerb' -> '$routedBare' MUST be registered on backend", routedBare in realBackendActions)
                    if (routedBare == "chat_games.play") {
                        assertEquals(bareVerb, innerVerb)
                    }
                }
            }

            // game_companion detected -> all 13 cards appear
            providersFlow.value = setOf("game_companion")
            cepActionsFlow.value = realBackendActions
            advanceUntilIdle()
            assertEquals(13, vm.uiState.value.dailyChatGames.size)

            // Verify telepathy_sync routes to REAL registered `chat_games.play` with action="answer",
            // and parses `interactive.choices` + `bot_turn.reply_text`!
            val capturedPayload = slot<JsonObject>()
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", "chat_games.play", capture(capturedPayload))
            } returns GatewayResult.Success(
                buildJsonObject {
                    put("ok", JsonPrimitive(true))
                    put(
                        "bot_turn",
                        buildJsonObject {
                            put("reply_text", JsonPrimitive("伙伴也写了看星星，心有灵犀！"))
                        },
                    )
                    put(
                        "card",
                        buildJsonObject {
                            put("title", JsonPrimitive("默契同频 · 揭晓"))
                            put("badge", JsonPrimitive("同频 100%"))
                            put("body", JsonPrimitive("你们都写了去海边看星星"))
                            put(
                                "quick_actions",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("action", JsonPrimitive("start"))
                                            put("label", JsonPrimitive("再来一题"))
                                            put("style", JsonPrimitive("primary"))
                                        },
                                    )
                                },
                            )
                            put(
                                "interactive",
                                buildJsonObject {
                                    put("kind", JsonPrimitive("choice_list"))
                                    put(
                                        "choices",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("label", JsonPrimitive("A · 看星星"))
                                                    put("action", JsonPrimitive("answer"))
                                                    put("params", buildJsonObject { put("answer", JsonPrimitive("看星星")) })
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )

            val telepathySpec = StarlightGamesCatalog.dailyChatById.getValue("telepathy_sync")
            vm.triggerDailyChatGame(telepathySpec, userInput = "看星星")
            advanceUntilIdle()

            assertEquals("telepathy_sync", capturedPayload.captured["game_id"]?.jsonPrimitive?.content)
            assertEquals("answer", capturedPayload.captured["action"]?.jsonPrimitive?.content)
            assertEquals("看星星", capturedPayload.captured["answer"]?.jsonPrimitive?.content)
            val cardAfter = vm.uiState.value.dailyChatGames.first { it.spec.id == "telepathy_sync" }
            assertEquals(1, cardAfter.quickActions.size)
            assertEquals("再来一题", cardAfter.quickActions[0].label)
            assertEquals(1, cardAfter.choices.size)
            assertEquals("A · 看星星", cardAfter.choices[0].label)
            assertEquals("伙伴也写了看星星，心有灵犀！", cardAfter.botReply)

            // Verify surprise_box sends note parameter to registered surprise_box.prepare
            val boxPayload = slot<JsonObject>()
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", "surprise_box.prepare", capture(boxPayload))
            } returns GatewayResult.Success(buildJsonObject { put("ok", JsonPrimitive(true)) })
            vm.triggerDailyChatGame(StarlightGamesCatalog.dailyChatById.getValue("surprise_box"), userInput = "晚安纸条")
            advanceUntilIdle()
            assertEquals("晚安纸条", boxPayload.captured["note"]?.jsonPrimitive?.content)

            // Verify real-time /events/ws ext.game_companion.card_updated with REAL backend kind="dilemma_split" & bot_turn.reply_text!
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.card_updated",
                    gameId = "would_you_rather",
                    rawPayloadJson = """{"game_id":"would_you_rather","bot_turn":{"reply_text":"伙伴锁定了 B：极光灯塔！"},"card":{"title":"灵魂二选一","badge":"伙伴已选","body":"A还是B","interactive":{"kind":"dilemma_split","option_a":"雨夜阁楼","option_b":"极光灯塔"}}}""",
                ),
            )
            advanceUntilIdle()
            val wyrCard = vm.uiState.value.dailyChatGames.first { it.spec.id == "would_you_rather" }
            assertEquals("dilemma_split", wyrCard.interactiveKind)
            assertEquals("雨夜阁楼", wyrCard.optionA)
            assertEquals("极光灯塔", wyrCard.optionB)
            assertEquals("伙伴锁定了 B：极光灯塔！", wyrCard.botReply)

            // Non-card_updated or cardless extension pushes MUST NOT overwrite daily chat card with raw JSON!
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.heartbeat",
                    gameId = "would_you_rather",
                    rawPayloadJson = """{"game_id":"would_you_rather","status":"ping"}""",
                ),
            )
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.card_updated",
                    gameId = "would_you_rather",
                    rawPayloadJson = """{"game_id":"would_you_rather","raw":"no_card_object"}""",
                ),
            )
            advanceUntilIdle()
            val wyrAfterNoise = vm.uiState.value.dailyChatGames.first { it.spec.id == "would_you_rather" }
            assertEquals("dilemma_split", wyrAfterNoise.interactiveKind)
            assertEquals("雨夜阁楼", wyrAfterNoise.optionA)
            assertEquals("极光灯塔", wyrAfterNoise.optionB)

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    // -------------------------------------------------------------------------
    // 6. CompanionEventsSocket: Offline Expired Token Backoff + ext.game_companion.* parsing
    // -------------------------------------------------------------------------

    @Test
    fun companionEventsSocket_keepsReconnectingWhenPairedOfflineAndParsesGameCompanionEvent() = runBlocking {
        val socket = CompanionEventsSocket(OkHttpClient(), testJson, IoHostValidator())
        val parsed = socket.parsePushEvent(
            """{"type":"ext.game_companion.card_updated","data":{"game_id":"number_bomb","card":{"title":"数字炸弹"}}}""",
        )
        assertTrue(parsed is CompanionPushEvent.GameCompanionEvent)
        val gcEv = parsed as CompanionPushEvent.GameCompanionEvent
        assertEquals("ext.game_companion.card_updated", gcEv.eventType)
        assertEquals("number_bomb", gcEv.gameId)

        // Paired session with expired token while offline -> MUST NOT stop(), MUST enter backoff!
        socket.start(
            baseUrl = "http://127.0.0.1:6322",
            observeNetwork = false,
            isSessionPaired = { true },
            sessionTokenProvider = { null },
        )
        kotlinx.coroutines.delay(150L)
        assertTrue("Paired socket MUST remain running during offline token expiry", socket.isRunningForTest())
        assertTrue("Paired socket MUST schedule exponential reconnect backoff", socket.isWaitingForBackoff())
        socket.stop()

        // Unpaired session with null token -> MUST stop cleanly
        socket.start(
            baseUrl = "http://127.0.0.1:6322",
            observeNetwork = false,
            isSessionPaired = { false },
            sessionTokenProvider = { null },
        )
        kotlinx.coroutines.delay(150L)
        assertFalse("Unpaired socket MUST stop when token is null", socket.isRunningForTest())
    }

    // -------------------------------------------------------------------------
    // 7. Cold-Start Deep Link Deferral + Handoff gameType + Games Offset + /map/ Cookie
    // -------------------------------------------------------------------------

    @Test
    fun deepLinkDeferral_handoffResolution_headerOffset_andMapCookieTrailingSlash() = runBlocking {
        // Cold start: hold capability-gated deep links until probed/ready/timedOut
        assertTrue(MainActivity.shouldDeferIncomingActionUntilProbed(IncomingAppAction.OpenMapTab, capabilitiesProbed = false, capabilityReadyNow = false, timedOut = false))
        assertTrue(MainActivity.shouldDeferIncomingActionUntilProbed(IncomingAppAction.OpenPostcard("pin_1"), capabilitiesProbed = false, capabilityReadyNow = false, timedOut = false))
        assertTrue(MainActivity.shouldDeferIncomingActionUntilProbed(IncomingAppAction.OpenGamesTab, capabilitiesProbed = false, capabilityReadyNow = false, timedOut = false))
        assertFalse(MainActivity.shouldDeferIncomingActionUntilProbed(IncomingAppAction.OpenMapTab, capabilitiesProbed = true, capabilityReadyNow = false, timedOut = false))
        assertFalse(MainActivity.shouldDeferIncomingActionUntilProbed(IncomingAppAction.OpenMapTab, capabilitiesProbed = false, capabilityReadyNow = true, timedOut = false))
        assertFalse(MainActivity.shouldDeferIncomingActionUntilProbed(IncomingAppAction.OpenMapTab, capabilitiesProbed = false, capabilityReadyNow = false, timedOut = true))
        assertFalse(MainActivity.shouldDeferIncomingActionUntilProbed(IncomingAppAction.OpenSettingsTab, capabilitiesProbed = false, capabilityReadyNow = false, timedOut = false))

        // Handoff gameType resolution (never blindly "handoff" when metadata/title identifies the game)
        val catalog = listOf(GameDescriptor(gameType = "ext:xiangqi", label = "中国象棋", enabled = true))
        assertEquals("ext:gomoku", resolveHandoffGameType("ext:gomoku", "", "五子棋", catalog))
        assertEquals("ext:xiangqi", resolveHandoffGameType("", "xiangqi", "象棋", catalog))
        assertEquals("ext:xiangqi", resolveHandoffGameType("", "", "和纱的中国象棋房间", catalog))
        assertEquals("doudizhu", resolveHandoffGameType("", "", "斗地主", emptyList()))

        // GamesScreen global search headerOffset accuracy
        assertEquals(
            6,
            computeGamesListHeaderOffset(
                embeddedInTogether = false,
                hasPendingLaunch = true,
                hasSearchPill = true,
                hasRecentlyPlayed = true,
                isLaunching = false,
                hasError = false,
            ),
        )
        assertEquals(
            4,
            computeGamesListHeaderOffset(
                embeddedInTogether = true,
                hasPendingLaunch = false,
                hasSearchPill = true,
                hasRecentlyPlayed = false,
                isLaunching = true,
                hasError = false,
            ),
        )

        // CompanionRepositoryImpl.primeMapSessionCookies accepts Path=/map/ as well as Path=/map
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Set-Cookie", "mc_map_sid=sid_trailing_slash; Path=/map/; Max-Age=3600; HttpOnly"),
        )
        server.start()
        val tempDir = Files.createTempDirectory("w2e_cookie_test").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) {
                    File(tempDir, "prefs.preferences_pb")
                },
            )
            val capCache = ServerCapabilityCache()
            capCache.markMapAvailability(baseUrl, true)
            val mapGate = MapFeatureGate.createForTest(store, capCache, dsScope)
            val okHttp = OkHttpClient()
            val fakeAuth = object : AuthRepository {
                override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(connectionState = ConnectionState.CONNECTED_V2, baseUrl = baseUrl, pairingId = "p1"))
                override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
                override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
                override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
                override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
                override suspend fun getActiveSessionToken(): String = "tok_123"
                override suspend fun getGatewayBaseUrl(): String = baseUrl
                override suspend fun listPairedDevices() = GatewayResult.Success(emptyList<com.companion.space.core.model.PairedDeviceInfo>())
                override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
                override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
                override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
            }
            val mockCtx = mockk<Context>(relaxed = true)
            every { mockCtx.filesDir } returns tempDir
            every { mockCtx.applicationContext } returns mockCtx
            val repo = CompanionRepositoryImpl(
                context = mockCtx,
                authRepository = fakeAuth,
                privacySettingsStore = store,
                apiClient = GatewayApiClient(okHttp, testJson),
                eventsSocket = CompanionEventsSocket(okHttp, testJson, IoHostValidator()),
                hostValidator = IoHostValidator(),
                networkReconnectMonitor = mockk<NetworkReconnectMonitor>(relaxed = true),
                hapticFeedbackEngine = noOpHaptics,
                avatarSyncer = mockk<CompanionAvatarSyncer>(relaxed = true),
                okHttpClient = okHttp,
                serverCapabilityCache = capCache,
                mapFeatureGate = mapGate,
                gameFeatureGate = GameFeatureGate.createForTest(store, capCache, dsScope),
            )
            val cookies = requireNotNull(repo.primeMapSessionCookies())
            assertEquals("Expected Path=/map/ cookie to be accepted", 1, cookies.size)
            assertTrue(cookies[0].second.contains("mc_map_sid=sid_trailing_slash"))
        } finally {
            server.shutdown()
            dsScope.cancel()
            tempDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 8. QR Pairing 150ms LAN-First Parallel Race
    // -------------------------------------------------------------------------

    @Test
    fun pairWithQr_racesHealthLanFirstAndRedeemsSingleUseCodeOnceOnFastWinner() = runBlocking {
        val slowWanServer = MockWebServer()
        val fastLanServer = MockWebServer()
        var wanRedeems = 0
        var lanRedeems = 0
        slowWanServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.contains("/auth/qr-redeem") == true) wanRedeems++
                return MockResponse()
                    .setResponseCode(200)
                    .setHeadersDelay(600, TimeUnit.MILLISECONDS)
                    .setBody("""{"ok":true,"data":{"api_version":"2.0","gateway_id":"gw-1"}}""")
            }
        }
        fastLanServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path?.contains("/health") == true ->
                        MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"api_version":"2.0","gateway_id":"gw-1"}}""")
                    request.path?.contains("/auth/qr-redeem") == true -> {
                        lanRedeems++
                        MockResponse().setResponseCode(200).setBody(
                            """{"ok":true,"data":{"session_token":"sess_lan","refresh_token":"ref_lan","session_expires_at":9999999999.0,"refresh_expires_at":9999999999.0,"gateway_id":"gw-1","user_id":"u1","persona_id":"p1","device_id":"d1","api_version":"2.0"}}""",
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        slowWanServer.start()
        fastLanServer.start()
        val tempDir = Files.createTempDirectory("w2e_qr_race").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val wanUrl = slowWanServer.url("/").toString().trimEnd('/')
            val lanUrl = fastLanServer.url("/").toString().trimEnd('/')
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) {
                    File(tempDir, "prefs.preferences_pb")
                },
            )
            val vault = ResilientTokenVault(
                cryptoBackend = object : VaultCryptoBackend {
                    override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.copyOf()
                    override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.copyOf()
                },
                storageBackend = InMemoryVaultStorage(),
                ioDispatcher = Dispatchers.IO,
                retryDelaysMs = listOf(0L),
            )
            val capCache = ServerCapabilityCache()
            val authRepo = AuthRepositoryImpl(
                privacySettingsStore = store,
                tokenVault = vault,
                apiClient = GatewayApiClient(OkHttpClient(), testJson, Dispatchers.IO, capCache),
                hostValidator = IoHostValidator(),
                lanMdnsDiscovery = mockk<LanMdnsDiscovery>(relaxed = true),
                serverCapabilityCache = capCache,
                failoverConfig = AuthRepositoryImpl.FailoverConfig(
                    lanHeadStartDelayMs = 150L,
                    isLanEndpoint = { url -> url == lanUrl },
                ),
            )
            val res = authRepo.pairWithQr(
                ParsedQrPairingUri(
                    baseUrl = wanUrl,
                    ephemeralCode = "qr_once_123",
                    protocolVersion = 2,
                    fallbackUrls = listOf(lanUrl),
                ),
            )
            assertTrue("Expected QR pairing success via LAN race winner, got $res", res is GatewayResult.Success)
            assertEquals("Single-use QR code MUST be redeemed exactly once on fast LAN winner", 1, lanRedeems)
            assertEquals("Slow WAN server MUST NOT receive QR redeem", 0, wanRedeems)
            assertEquals(lanUrl, authRepo.getGatewayBaseUrl())
        } finally {
            slowWanServer.shutdown()
            fastLanServer.shutdown()
            dsScope.cancel()
            tempDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 9. Round 2 Remediation: Non-Submit Quick Actions + 401 Recovery Re-arm
    // -------------------------------------------------------------------------

    @Test
    fun dailyChatNonSubmitQuickActions_neverClobberActionOrExplicitParams() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val captured = mutableListOf<Pair<String, JsonObject>>()
            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "和纱"))
            every { companionRepo.gatewayStatus } returns MutableStateFlow(null)
            every { companionRepo.gameProviders } returns MutableStateFlow(setOf("game_companion"))
            every { companionRepo.gameCompanionCepActions } returns MutableStateFlow(setOf("chat_games.play"))
            every { companionRepo.extensionsProbed } returns MutableStateFlow(true)
            every { companionRepo.gameCompanionLiveEvents } returns emptyFlow()
            every { companionRepo.availableGameCatalog } returns MutableStateFlow(emptyList())
            every { companionRepo.serverGamesAvailable } returns MutableStateFlow(true)
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", any(), any())
            } answers {
                captured += arg<String>(1) to arg<JsonObject>(2)
                GatewayResult.Success(buildJsonObject { put("ok", JsonPrimitive(true)) })
            }
            val togetherRepo = mockk<TogetherRepository>(relaxed = true)
            every { togetherRepo.gameStats } returns MutableStateFlow(emptyList())
            val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
            every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings())

            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
            )

            // 1. Explicit action="start" on telepathy_sync MUST NOT be overwritten to "answer" even if draft text was present!
            vm.triggerDailyChatGame(
                spec = StarlightGamesCatalog.dailyChatById.getValue("telepathy_sync"),
                actionOverride = "start",
                userInput = "未发送的草稿",
            )
            advanceUntilIdle()
            assertEquals("start", captured.last().second["action"]?.jsonPrimitive?.content)

            // 2. Explicit extraParams guess=50 on number_bomb MUST NOT be overwritten by stale input!
            vm.triggerDailyChatGame(
                spec = StarlightGamesCatalog.dailyChatById.getValue("number_bomb"),
                actionOverride = "guess",
                userInput = "99",
                extraParams = buildJsonObject {
                    put("guess", JsonPrimitive(50))
                    put("number", JsonPrimitive(50))
                },
            )
            advanceUntilIdle()
            assertEquals("50", captured.last().second["guess"]?.jsonPrimitive?.content)
            assertEquals("50", captured.last().second["number"]?.jsonPrimitive?.content)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun companionEventsSocket_rearmsUnauthorizedRecoveryAfterBackoffOnRepeated401() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"unauthorized"}""")
            }
        }
        server.start()
        val recoverCount = java.util.concurrent.atomic.AtomicInteger(0)
        val socket = CompanionEventsSocket(
            okHttpClient = OkHttpClient(),
            json = testJson,
            hostValidator = IoHostValidator(),
            randomSource = { 0.0 },
        )
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            socket.start(
                baseUrl = baseUrl,
                observeNetwork = false,
                isSessionPaired = { true },
                sessionTokenProvider = { "stale_token" },
                onUnauthorizedRecover = { _ ->
                    val count = recoverCount.incrementAndGet()
                    "repaired_token_$count"
                },
            )
            // First 401 -> recoverCount=1 -> immediate retry gets 2nd 401 -> backoff ~1500ms ->
            // timer resets consecutiveAuthFailures -> next 401 MUST invoke recoverCount=2!
            val deadline = System.currentTimeMillis() + 5_000L
            while (recoverCount.get() < 2 && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(100L)
            }
            assertTrue(
                "Expected onUnauthorizedRecover to re-arm after backoff on repeated 401 (got ${recoverCount.get()})",
                recoverCount.get() >= 2,
            )
        } finally {
            socket.stop()
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 10. Round 3 Remediation: Error Interactive Reset / 400 Preserve, Network Wake 401, GameChanged Round
    // -------------------------------------------------------------------------

    @Test
    fun dailyChatErrorHandling_preservesControlsOnHttp400_andClearsInteractiveOnUnavailable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "和纱"))
            every { companionRepo.gatewayStatus } returns MutableStateFlow(null)
            every { companionRepo.gameProviders } returns MutableStateFlow(setOf("game_companion"))
            every { companionRepo.gameCompanionCepActions } returns MutableStateFlow(setOf("chat_games.play"))
            every { companionRepo.extensionsProbed } returns MutableStateFlow(true)
            every { companionRepo.gameCompanionLiveEvents } returns emptyFlow()
            every { companionRepo.availableGameCatalog } returns MutableStateFlow(emptyList())
            every { companionRepo.serverGamesAvailable } returns MutableStateFlow(true)

            val togetherRepo = mockk<TogetherRepository>(relaxed = true)
            every { togetherRepo.gameStats } returns MutableStateFlow(emptyList())
            val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
            every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings())

            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect {} }
            val nbSpec = StarlightGamesCatalog.dailyChatById.getValue("number_bomb")

            // 1. Seed a live number_bomb card with interactive number_range + quickActions + needsInput
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", any(), any())
            } returns GatewayResult.Success(
                buildJsonObject {
                    put("ok", JsonPrimitive(true))
                    put(
                        "card",
                        buildJsonObject {
                            put("title", JsonPrimitive("数字炸弹"))
                            put("badge", JsonPrimitive("安全区间 1 ~ 100"))
                            put("body", JsonPrimitive("当前安全区间 1 ~ 100"))
                            put(
                                "quick_actions",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("action", JsonPrimitive("guess"))
                                            put("label", JsonPrimitive("猜 50"))
                                            put("params", buildJsonObject { put("guess", JsonPrimitive(50)) })
                                        },
                                    )
                                },
                            )
                            put(
                                "interactive",
                                buildJsonObject {
                                    put("kind", JsonPrimitive("number_range"))
                                    put("range_low", JsonPrimitive(1))
                                    put("range_high", JsonPrimitive(100))
                                    put("needs_input", JsonPrimitive(true))
                                    put("submit_action", JsonPrimitive("guess"))
                                },
                            )
                        },
                    )
                },
            )
            vm.triggerDailyChatGame(nbSpec, actionOverride = "start")
            advanceUntilIdle()
            val liveCard = vm.uiState.value.dailyChatGames.first { it.spec.id == "number_bomb" }
            assertEquals("number_range", liveCard.interactiveKind)
            assertEquals(1, liveCard.rangeLow)
            assertEquals(100, liveCard.rangeHigh)
            assertEquals(1, liveCard.quickActions.size)

            // 2. HTTP 400 validation error MUST preserve live controls and interactive fields!
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", any(), any())
            } returns GatewayResult.Error(message = "请输入 1 到 100 之间的数字", httpCode = 400, errorCode = "invalid_argument")
            vm.triggerDailyChatGame(nbSpec, actionOverride = "guess", userInput = "999")
            advanceUntilIdle()
            val card400 = vm.uiState.value.dailyChatGames.first { it.spec.id == "number_bomb" }
            assertFalse("HTTP 400 on live card must NOT mark unavailable", card400.isServerUnavailableNotice)
            assertTrue("HTTP 400 on live card must keep isLiveServerResult", card400.isLiveServerResult)
            assertEquals(1, card400.quickActions.size)
            assertEquals("number_range", card400.interactiveKind)
            assertEquals(true, card400.needsInput)
            assertTrue(card400.resultBody.contains("1 到 100"))

            // 3. HTTP 503 unavailable error MUST wipe ALL interactive fields so no phantom number_bomb buttons spawn!
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", any(), any())
            } returns GatewayResult.Error(message = "服务暂不可用", httpCode = 503, errorCode = "unavailable")
            vm.triggerDailyChatGame(nbSpec, actionOverride = "status")
            advanceUntilIdle()
            val card503 = vm.uiState.value.dailyChatGames.first { it.spec.id == "number_bomb" }
            assertTrue(card503.isServerUnavailableNotice)
            assertTrue(card503.quickActions.isEmpty())
            assertEquals("", card503.interactiveKind)
            assertNull(card503.rangeLow)
            assertNull(card503.rangeHigh)
            assertEquals(false, card503.needsInput)
            assertEquals("", card503.submitAction)
            assertEquals("", card503.optionA)
            assertEquals("", card503.optionB)

            // 4. onGameChanged preserves explicit roundNumber (resetting from round 3 gomoku -> round 1 doudizhu!)
            vm.changeActiveRoom("http://127.0.0.1:6322/game-proxy/room/rm1", sameRound = false, roomId = "rm1", roundNumber = 3)
            assertEquals(3, vm.matchState.value.roundEpoch)
            vm.onGameChanged(roomId = "rm1", newGameType = "doudizhu", roundNumber = 1)
            assertEquals(1, vm.matchState.value.roundEpoch)
            vm.onGameChanged(roomId = "rm1", newGameType = "gomoku", roundNumber = 4)
            assertEquals(4, vm.matchState.value.roundEpoch)

            // 5. Round 4: changeActiveRoom(!sameRound) with empty roomId extracts new roomId from URL (never stale old roomId!)
            vm.changeActiveRoom("http://127.0.0.1:6322/game-proxy/room/new_room_tok", sameRound = false, roomId = "")
            assertEquals("new_room_tok", vm.matchState.value.roomId)

            // 6. Round 4: gc:game-changed namespace prefix preservation & generic placeholder title guard + custom_board side choice off
            assertEquals(
                "ext:gomoku",
                GameRoomBridge.resolveSwitchedGameType("ext:xiangqi", "gomoku", listOf("native_v2:gomoku", "ext:gomoku")),
            )
            assertEquals(
                "斗地主",
                GameRoomBridge.resolveSwitchedGameTitle("棋类游戏", "ext:doudizhu", "旧标题"),
            )
            assertFalse(
                "custom_board must not advertise unsupported side choice",
                StarlightGamesCatalog.webUiById.getValue("custom_board").supportsSideChoice,
            )
            assertTrue(
                "wavelength fallback metadata must enable aiFill for 2-6 player private launches",
                StarlightGamesCatalog.webUiById.getValue("wavelength").aiFill,
            )
            // Cold-start deep links MUST stay deferred when /status landed on Main before IO FeatureGate StateFlow settles!
            for (action in listOf(
                IncomingAppAction.OpenGamesTab,
                IncomingAppAction.OpenMapTab,
                IncomingAppAction.OpenMapScene,
                IncomingAppAction.OpenPostcard("pin-1"),
            )) {
                assertTrue(
                    "Deep link $action MUST remain deferred while gatesSettled=false even after capabilitiesProbed=true",
                    MainActivity.shouldDeferIncomingActionUntilProbed(
                        action = action,
                        capabilitiesProbed = true,
                        capabilityReadyNow = false,
                        timedOut = false,
                        gatesSettled = false,
                    ),
                )
                assertFalse(
                    "Deep link $action MUST release once capabilitiesProbed=true and gatesSettled=true",
                    MainActivity.shouldDeferIncomingActionUntilProbed(
                        action = action,
                        capabilitiesProbed = true,
                        capabilityReadyNow = true,
                        timedOut = false,
                        gatesSettled = true,
                    ),
                )
            }
            // All 13 daily chat cards MUST use strictly read-only chat_games.state on initial flip and retry!
            assertEquals(13, StarlightGamesCatalog.dailyChatGames.size)
            for (spec in StarlightGamesCatalog.dailyChatGames) {
                assertEquals(
                    "Initial flip/retry for ${spec.id} MUST be pure read-only chat_games.state",
                    "chat_games.state",
                    resolveInitialDailyFlipAction(spec),
                )
            }

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun companionEventsSocket_networkRestoreResetsAuthFailureCounterDuringBackoff() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"unauthorized"}""")
            }
        }
        server.start()
        val recoverCount = java.util.concurrent.atomic.AtomicInteger(0)
        val socket = CompanionEventsSocket(
            okHttpClient = OkHttpClient(),
            json = testJson,
            hostValidator = IoHostValidator(),
            randomSource = { 1.0 }, // ~2500ms backoff so only network restore can wake quickly!
        )
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            socket.start(
                baseUrl = baseUrl,
                observeNetwork = false,
                isSessionPaired = { true },
                sessionTokenProvider = { "stale_token" },
                onUnauthorizedRecover = { _ ->
                    val count = recoverCount.incrementAndGet()
                    "repaired_token_$count"
                },
            )
            // Wait until first recovery runs and 2nd 401 puts socket into ~2500ms backoff
            val waitBackoff = System.currentTimeMillis() + 3_000L
            while ((!socket.isWaitingForBackoff() || recoverCount.get() < 1) && System.currentTimeMillis() < waitBackoff) {
                kotlinx.coroutines.delay(50L)
            }
            assertTrue("Expected socket to enter backoff after 2nd 401", socket.isWaitingForBackoff())
            assertEquals(1, recoverCount.get())

            // Simulate Wi-Fi/5G switch waking socket mid-backoff -> MUST reset consecutiveAuthFailures and trigger recover #2!
            assertTrue(socket.onNetworkRestored())
            val waitSecond = System.currentTimeMillis() + 1_200L
            while (recoverCount.get() < 2 && System.currentTimeMillis() < waitSecond) {
                kotlinx.coroutines.delay(50L)
            }
            assertTrue(
                "Network restore mid-backoff MUST reset consecutiveAuthFailures and invoke onUnauthorizedRecover (got ${recoverCount.get()})",
                recoverCount.get() >= 2,
            )
        } finally {
            socket.stop()
            server.shutdown()
        }
    }

    @Test
    fun dailyChatCards_staleHttpResponseCannotOverwriteNewerWsUpdateOrLaterAction() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val liveEventsFlow = MutableSharedFlow<CompanionPushEvent.GameCompanionEvent>(extraBufferCapacity = 8)
            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "和纱"))
            every { companionRepo.gatewayStatus } returns MutableStateFlow(
                GatewayStatusData(
                    paired = true,
                    games = GamesStatus(available = true, ready = true, providers = listOf("game_companion")),
                ),
            )
            every { companionRepo.gameProviders } returns MutableStateFlow(setOf("game_companion"))
            every { companionRepo.gameCompanionCepActions } returns MutableStateFlow(setOf("chat_games.play"))
            every { companionRepo.extensionsProbed } returns MutableStateFlow(true)
            every { companionRepo.gameCompanionLiveEvents } returns liveEventsFlow
            every { companionRepo.availableGameCatalog } returns MutableStateFlow(emptyList())
            every { companionRepo.serverGamesAvailable } returns MutableStateFlow(true)
            every { companionRepo.serverClockSkewSeconds } returns MutableStateFlow(null)

            val slowGate = kotlinx.coroutines.CompletableDeferred<GatewayResult<kotlinx.serialization.json.JsonObject>>()
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", any(), any())
            } coAnswers {
                slowGate.await()
            }

            val togetherRepo = mockk<TogetherRepository>(relaxed = true)
            every { togetherRepo.gameStats } returns MutableStateFlow(emptyList())
            val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
            every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings())

            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            val spec = StarlightGamesCatalog.dailyChatById.getValue("daily_fortune")
            vm.triggerDailyChatGame(spec, actionOverride = "draw")
            advanceUntilIdle()

            // A fresher WS card_updated arrives while the slow HTTP call is still in flight
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.card_updated",
                    gameId = "daily_fortune",
                    rawPayloadJson = """{"game_id":"daily_fortune","card":{"title":"最新运势","badge":"大吉","body":"来自WS的最新结果"}}""",
                ),
            )
            advanceUntilIdle()
            assertEquals("来自WS的最新结果", vm.uiState.value.dailyChatGames.first { it.spec.id == "daily_fortune" }.resultBody)

            // Now the slow stale HTTP call completes with an error -> MUST be ignored and NEVER overwrite the fresher WS card!
            slowGate.complete(GatewayResult.Error("stale timeout", httpCode = 504))
            advanceUntilIdle()
            val afterStale = vm.uiState.value.dailyChatGames.first { it.spec.id == "daily_fortune" }
            assertEquals("来自WS的最新结果", afterStale.resultBody)
            assertFalse("Stale HTTP error must not overwrite fresher WS card", afterStale.isServerUnavailableNotice)

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun dailyChatCards_delayedWsEchoNeverSwallowsInFlightReadOnlyOrHttp400Response() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val liveEventsFlow = MutableSharedFlow<CompanionPushEvent.GameCompanionEvent>(extraBufferCapacity = 8)
            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "和纱"))
            every { companionRepo.gatewayStatus } returns MutableStateFlow(
                GatewayStatusData(
                    paired = true,
                    games = GamesStatus(available = true, ready = true, providers = listOf("game_companion")),
                ),
            )
            every { companionRepo.gameProviders } returns MutableStateFlow(setOf("game_companion"))
            every { companionRepo.gameCompanionCepActions } returns MutableStateFlow(setOf("chat_games.play"))
            every { companionRepo.extensionsProbed } returns MutableStateFlow(true)
            every { companionRepo.gameCompanionLiveEvents } returns liveEventsFlow
            every { companionRepo.availableGameCatalog } returns MutableStateFlow(emptyList())
            every { companionRepo.serverGamesAvailable } returns MutableStateFlow(true)
            every { companionRepo.serverClockSkewSeconds } returns MutableStateFlow(null)

            val rewardsGate = kotlinx.coroutines.CompletableDeferred<GatewayResult<kotlinx.serialization.json.JsonObject>>()
            val badInputGate = kotlinx.coroutines.CompletableDeferred<GatewayResult<kotlinx.serialization.json.JsonObject>>()
            var callIdx = 0
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", any(), any())
            } coAnswers {
                when (callIdx++) {
                    0 -> rewardsGate.await()
                    else -> badInputGate.await()
                }
            }

            val togetherRepo = mockk<TogetherRepository>(relaxed = true)
            every { togetherRepo.gameStats } returns MutableStateFlow(emptyList())
            val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
            every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings())

            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            val questSpec = StarlightGamesCatalog.dailyChatById.getValue("daily_quest")

            // 1. User taps read-only "rewards" (星星商店) -> delayed WS echo from earlier "draw" arrives mid-flight
            vm.triggerDailyChatGame(questSpec, actionOverride = "rewards")
            advanceUntilIdle()
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.card_updated",
                    gameId = "daily_quest",
                    rawPayloadJson = """{"game_id":"daily_quest","action":"draw","card":{"title":"延迟旧回声","badge":"今日悬赏","body":"旧写操作回声"}}""",
                ),
            )
            advanceUntilIdle()

            val rewardsJson = testJson.parseToJsonElement(
                """{"ok":true,"card":{"title":"星星商店","badge":"商店","body":"可兑换特权一览"}}""",
            ) as kotlinx.serialization.json.JsonObject
            rewardsGate.complete(GatewayResult.Success(rewardsJson))
            advanceUntilIdle()
            val afterRewards = vm.uiState.value.dailyChatGames.first { it.spec.id == "daily_quest" }
            assertEquals("可兑换特权一览", afterRewards.resultBody)
            assertEquals("商店", afterRewards.resultBadge)

            // 2. User submits invalid input -> delayed WS echo arrives -> HTTP 400 validation error MUST NOT be swallowed!
            vm.triggerDailyChatGame(questSpec, userInput = "bad", actionOverride = "redeem")
            advanceUntilIdle()
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.card_updated",
                    gameId = "daily_quest",
                    rawPayloadJson = """{"game_id":"daily_quest","action":"draw","card":{"title":"延迟旧回声2","badge":"今日悬赏","body":"旧写操作回声2"}}""",
                ),
            )
            advanceUntilIdle()
            badInputGate.complete(GatewayResult.Error("星光不足，无法兑换该奖励", httpCode = 400))
            advanceUntilIdle()
            val after400 = vm.uiState.value.dailyChatGames.first { it.spec.id == "daily_quest" }
            assertEquals("需调整", after400.resultBadge)
            assertTrue(after400.resultBody.contains("星光不足"))

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun catalogMetadata_explicitDisabledDeepLink_andDualEngineHandoffNamespace() {
        // 1. Align static catalog fallback flags with game_companion mobile_catalog.py
        for (noAiGame in listOf("blackjack", "liars_bar", "ludo", "azul", "tsuro", "turtle_soup")) {
            assertFalse(
                "$noAiGame must not advertise unsupported aiFill",
                StarlightGamesCatalog.webUiById.getValue(noAiGame).aiFill,
            )
        }
        assertEquals(2, StarlightGamesCatalog.webUiById.getValue("ludo").maxPlayers)
        assertEquals(2, StarlightGamesCatalog.webUiById.getValue("liars_bar").maxPlayers)
        assertEquals(2, StarlightGamesCatalog.webUiById.getValue("azul").maxPlayers)
        assertEquals(2, StarlightGamesCatalog.webUiById.getValue("tsuro").maxPlayers)
        assertTrue(StarlightGamesCatalog.webUiById.getValue("mirror_escape").aiFill)
        val trpgMeta = StarlightGamesCatalog.webUiById.getValue("mini_trpg")
        assertTrue(trpgMeta.supportsSolo)
        assertTrue(trpgMeta.aiFill)
        assertEquals(1, trpgMeta.minPlayers)

        // 2. Authoritative server descriptor (constellationIndex > 0) MUST NOT be overridden by static || fallback
        val authoritativeFalse = com.companion.space.feature.games.GameCatalogMetadataResolver.resolve(
            descriptor = GameDescriptor(
                gameType = "ext:uno",
                label = "霓虹UNO",
                category = "card_party",
                aiFill = false,
                constellationIndex = 34,
                minPlayers = 2,
                maxPlayers = 6,
            ),
            stats = null,
            serverReady = true,
        )
        assertFalse("Authoritative server ai_fill=false must not be overridden by static catalog", authoritativeFalse.aiFill)

        // Legacy descriptor (constellationIndex == 0) still inherits fallback metadata cleanly
        val legacyMirror = com.companion.space.feature.games.GameCatalogMetadataResolver.resolve(
            descriptor = GameDescriptor(gameType = "ext:mirror_escape", label = "星穹镜像密室"),
            stats = null,
            serverReady = true,
        )
        assertTrue(legacyMirror.aiFill)

        // 3. Explicitly disabled feature mode skips 3s cold-start deep-link probe wait immediately
        assertFalse(
            MainActivity.shouldDeferIncomingActionUntilProbed(
                action = IncomingAppAction.OpenGamesTab,
                capabilitiesProbed = false,
                capabilityReadyNow = false,
                timedOut = false,
                gatesSettled = true,
                explicitlyDisabled = true,
            ),
        )
        assertFalse(
            MainActivity.shouldDeferIncomingActionUntilProbed(
                action = IncomingAppAction.OpenPostcard("pin-9"),
                capabilitiesProbed = false,
                capabilityReadyNow = false,
                timedOut = false,
                gatesSettled = true,
                explicitlyDisabled = true,
            ),
        )

        // 4. Bare handoff gameType resolves to external namespaced ID when dual engines exist
        val dualCatalog = listOf(
            GameDescriptor(gameType = "native_v2:gomoku", label = "五子棋", engine = "native_v2"),
            GameDescriptor(gameType = "ext:gomoku", label = "五子棋", engine = "game_companion"),
        )
        assertEquals(
            "ext:gomoku",
            resolveHandoffGameType(
                roomGameType = "gomoku",
                offerGameType = "",
                offerTitle = "五子棋",
                catalog = dualCatalog,
            ),
        )

        // 5. All 13 fallback categories align with mobile_catalog.py (via parseExplicitCategory)
        for (boardGame in listOf("ludo", "laser_chess", "tsuro", "blokus")) {
            assertEquals(
                com.companion.space.feature.games.GameCategory.BOARD,
                StarlightGamesCatalog.webUiById.getValue(boardGame).category,
            )
        }
        for (stratGame in listOf("custom_board", "chain_reaction")) {
            assertEquals(
                com.companion.space.feature.games.GameCategory.STRATEGY,
                StarlightGamesCatalog.webUiById.getValue(stratGame).category,
            )
        }
        for (cardGame in listOf("liars_dice", "mahjong", "love_letter", "wavelength", "fake_artist")) {
            assertEquals(
                com.companion.space.feature.games.GameCategory.CARD_PARTY,
                StarlightGamesCatalog.webUiById.getValue(cardGame).category,
            )
        }
        for (dedGame in listOf("da_vinci_code", "word_connections")) {
            assertEquals(
                com.companion.space.feature.games.GameCategory.DEDUCTION_COOP,
                StarlightGamesCatalog.webUiById.getValue(dedGame).category,
            )
        }

        // 6. DataStore first-frame gate holds deep links until settingsLoaded=true
        assertTrue(
            MainActivity.shouldDeferIncomingActionUntilProbed(
                action = IncomingAppAction.OpenGamesTab,
                capabilitiesProbed = true,
                capabilityReadyNow = true,
                timedOut = false,
                gatesSettled = true,
                explicitlyDisabled = false,
                settingsLoaded = false,
            ),
        )
        assertFalse(
            "surprise_box peek mutates boxes and must NOT be classified as read-only",
            GamesViewModel.isReadOnlyDailyChatAction("chat_games.play", "peek"),
        )
    }

    @Test
    fun dailyChatCards_clientReqIdCorrelationIsImmuneToClockSkewAndRematchKeepsIdempotentKey() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val liveEventsFlow = MutableSharedFlow<CompanionPushEvent.GameCompanionEvent>(extraBufferCapacity = 8)
            val companionRepo = mockk<CompanionRepository>(relaxed = true)
            every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "和纱"))
            every { companionRepo.gatewayStatus } returns MutableStateFlow(
                GatewayStatusData(
                    paired = true,
                    games = GamesStatus(available = true, ready = true, providers = listOf("game_companion")),
                ),
            )
            every { companionRepo.gameProviders } returns MutableStateFlow(setOf("game_companion"))
            every { companionRepo.gameCompanionCepActions } returns MutableStateFlow(setOf("chat_games.play"))
            every { companionRepo.extensionsProbed } returns MutableStateFlow(true)
            every { companionRepo.gameCompanionLiveEvents } returns liveEventsFlow
            every { companionRepo.availableGameCatalog } returns MutableStateFlow(emptyList())
            every { companionRepo.serverGamesAvailable } returns MutableStateFlow(true)
            every { companionRepo.serverClockSkewSeconds } returns MutableStateFlow(null)

            val capturedReqIds = mutableListOf<String>()
            val gate1 = kotlinx.coroutines.CompletableDeferred<GatewayResult<kotlinx.serialization.json.JsonObject>>()
            val gate2 = kotlinx.coroutines.CompletableDeferred<GatewayResult<kotlinx.serialization.json.JsonObject>>()
            var invokeCount = 0
            coEvery {
                companionRepo.invokeExtensionAction("game_companion", any(), any())
            } coAnswers {
                val payload = arg<kotlinx.serialization.json.JsonObject>(2)
                capturedReqIds += (payload["client_req_id"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                when (invokeCount++) {
                    0 -> gate1.await()
                    else -> gate2.await()
                }
            }

            // Use a real TogetherRepositoryImpl with in-memory IdempotentRequestStore to verify rematch retry preserves request_id!
            val inMemoryStore = object : com.companion.space.data.repository.impl.IdempotentRequestStore {
                val map = linkedMapOf<String, String>()
                override fun getOrCreate(key: String, prefix: String): String =
                    map.getOrPut(key) { "${prefix}_${map.size + 1}" }
                override fun clear(key: String) {
                    map.remove(key)
                }
                override fun clearAllWithPrefix(prefix: String, exceptKey: String?) {
                    map.keys.filter { it.startsWith(prefix) && it != exceptKey }.toList().forEach { map.remove(it) }
                }
            }
            val authRepo = mockk<AuthRepository>(relaxed = true)
            every { authRepo.authState } returns MutableStateFlow(
                AuthState(pairingId = "pair-1", baseUrl = "http://127.0.0.1:6322"),
            )
            coEvery { authRepo.getGatewayBaseUrl() } returns "http://127.0.0.1:6322"
            coEvery { authRepo.getActiveSessionToken() } returns "tok"
            val capturedRematchReqIds = mutableListOf<String>()
            val apiClient = mockk<GatewayApiClient>(relaxed = true)
            var rematchCall = 0
            coEvery {
                apiClient.rematchGameRoom(
                    baseUrl = any(),
                    sessionToken = any(),
                    roomId = any(),
                    requestId = any(),
                    gameType = any(),
                    side = any(),
                    difficulty = any(),
                    force = any(),
                )
            } coAnswers {
                capturedRematchReqIds += arg<String>(3)
                if (rematchCall++ == 0) {
                    GatewayResult.Error("timeout", httpCode = 504, uncertain = true)
                } else {
                    GatewayResult.Success(
                        com.companion.space.core.model.RoomCreateResult(
                            url = "http://127.0.0.1:6322/game-proxy/room/r1",
                            roomId = "r1",
                            roundNumber = 2,
                        ),
                    )
                }
            }
            val gameStatsDao = mockk<com.companion.space.core.database.GameStatsDao>(relaxed = true)
            every { gameStatsDao.observeAll() } returns MutableStateFlow(emptyList())
            val togetherRepo = com.companion.space.data.repository.impl.TogetherRepositoryImpl(
                authRepository = authRepo,
                apiClient = apiClient,
                hostValidator = IoHostValidator(),
                togetherSocketClient = mockk(relaxed = true),
                watchResumeDao = mockk(relaxed = true),
                localBookDao = mockk(relaxed = true),
                gameStatsDao = gameStatsDao,
                requestStore = inMemoryStore,
            )
            val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
            every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings())

            val fakeNowMs = 1_700_000_010_000L
            val vm = GamesViewModel(
                companionRepository = companionRepo,
                togetherRepository = togetherRepo,
                privacySettingsRepository = privacyRepo,
                hapticEngine = noOpHaptics,
                clockMs = { fakeNowMs },
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            val spec = StarlightGamesCatalog.dailyChatById.getValue("daily_fortune")

            // 1. PC clock is 5 seconds BEHIND phone clock, but client_req_id matches -> MUST apply WS & preserve on 504!
            vm.triggerDailyChatGame(spec, actionOverride = "draw")
            advanceUntilIdle()
            assertEquals(1, capturedReqIds.size)
            val reqId1 = capturedReqIds[0]
            assertTrue(reqId1.isNotBlank())
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.card_updated",
                    gameId = "daily_fortune",
                    rawPayloadJson = """{"game_id":"daily_fortune","client_req_id":"$reqId1","updated_at_ms":${fakeNowMs - 5_000L},"card":{"title":"慢钟运势","badge":"大吉","body":"慢钟PC匹配成功"}}""",
                ),
            )
            advanceUntilIdle()
            gate1.complete(GatewayResult.Error("timeout", httpCode = 504))
            advanceUntilIdle()
            val afterSlowClock = vm.uiState.value.dailyChatGames.first { it.spec.id == "daily_fortune" }
            assertEquals("慢钟PC匹配成功", afterSlowClock.resultBody)
            assertFalse(afterSlowClock.isServerUnavailableNotice)

            // 2. PC clock is 5 seconds AHEAD of phone clock, delayed old client_req_id arrives -> MUST NOT swallow 503!
            vm.triggerDailyChatGame(spec, actionOverride = "reroll")
            advanceUntilIdle()
            liveEventsFlow.emit(
                CompanionPushEvent.GameCompanionEvent(
                    eventType = "ext.game_companion.card_updated",
                    gameId = "daily_fortune",
                    rawPayloadJson = """{"game_id":"daily_fortune","client_req_id":"dc_stale_999","updated_at_ms":${fakeNowMs + 5_000L},"card":{"title":"快钟旧回声","badge":"中吉","body":"旧回声不应覆盖"}}""",
                ),
            )
            advanceUntilIdle()
            gate2.complete(GatewayResult.Error("service unavailable", httpCode = 503))
            advanceUntilIdle()
            val afterFastClock = vm.uiState.value.dailyChatGames.first { it.spec.id == "daily_fortune" }
            assertTrue("Mismatched stale WS echo must NOT swallow real HTTP 503 error", afterFastClock.isServerUnavailableNotice)
            assertNotEquals("旧回声不应覆盖", afterFastClock.resultBody)

            // 3. Rematch retry after uncertain=true MUST preserve identical rematch_* request_id!
            vm.createRematchRoom(gameType = "ext:gomoku", gameTitle = "五子棋", roomId = "r1", force = true)
            advanceUntilIdle()
            vm.createRematchRoom(gameType = "ext:gomoku", gameTitle = "五子棋", roomId = "r1", force = true)
            advanceUntilIdle()
            assertEquals(2, capturedRematchReqIds.size)
            assertEquals(
                "Retry after uncertain=true MUST reuse identical rematch request_id",
                capturedRematchReqIds[0],
                capturedRematchReqIds[1],
            )
            assertTrue("Idempotency key should be cleared after success", inMemoryStore.map.isEmpty())

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
