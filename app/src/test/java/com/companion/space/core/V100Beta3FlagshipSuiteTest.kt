package com.companion.space.core

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.backup.TimeCapsuleBackupManager
import com.companion.space.core.backup.removeRestoreFile
import com.companion.space.core.backup.TimeCapsuleCrypto
import com.companion.space.core.backup.TimeCapsuleDiaryRecord
import com.companion.space.core.backup.TimeCapsuleLocalBookRecord
import com.companion.space.core.backup.TimeCapsuleMediaAttachment
import com.companion.space.core.backup.TimeCapsulePassphraseException
import com.companion.space.core.backup.TimeCapsulePayload
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.GameStatsEntity
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.LanMdnsDiscovery
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultCryptoBackend
import com.companion.space.core.security.VaultStorageBackend
import com.companion.space.core.security.VaultTokens
import com.companion.space.data.repository.impl.AuthRepositoryImpl
import com.companion.space.feature.settings.CapsuleAction
import com.companion.space.feature.settings.TimeCapsuleTasks
import com.companion.space.feature.games.GameCatalogMetadataResolver
import com.companion.space.feature.games.GameCategory
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.map.Auth401RecoveryTracker
import com.companion.space.feature.map.CompanionAndroidBridge
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.feature.map.RetainedMapWebViewHost
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.navigation.AppDestination
import com.companion.space.ui.navigation.CompanionNavTab
import com.companion.space.ui.theme.AtmospherePhaseField
import com.companion.space.ui.theme.AtmosphereWeatherKind
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.widget.DualCitySkyMood
import com.companion.space.widget.DualCitySkyResolver
import com.companion.space.widget.WidgetActionRouting
import com.companion.space.widget.WidgetDisplaySnapshot
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertArrayEquals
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V100Beta3FlagshipSuiteTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    // -------------------------------------------------------------------------
    // 1. RetainedMapWebViewHost 401 Sliding-Window Self-Heal (10/10)
    //    & JS Bridge onAuthExpired() + Burst Circuit-Breaker
    // -------------------------------------------------------------------------

    @Test
    fun auth401RecoveryTracker_selfHeals10ConsecutiveRotationsAndTripsOnRapidBurstLoop() {
        var nowMs = 1_000_000L
        val tracker = Auth401RecoveryTracker(
            windowMs = 60_000L,
            maxAttemptsPerWindow = 2,
            cooldownMs = 15_000L,
            clockMs = { nowMs },
        )

        // Scenario A: 10 consecutive session rotations (>60s apart OR reset by map-ready) -> 10/10 heal!
        for (rotation in 1..10) {
            assertTrue("Rotation #$rotation must acquire recovery slot", tracker.tryAcquire(nowMs))
            assertFalse("In-flight deduplication must reject concurrent trigger", tracker.tryAcquire(nowMs))
            tracker.onCompleted(resetCounterOnSuccess = false)
            if (rotation % 2 == 0) {
                // Simulate page reaching markMapReadyFromJs() or forceReload=true
                tracker.reset()
                nowMs += 5_000L
            } else {
                // Simulate natural 1h cookie expiration (>60s sliding window)
                nowMs += 65_000L
            }
        }
        assertEquals(0, tracker.recentAttemptCount(nowMs))

        // Scenario B: Malicious infinite 401 loop within 10s (without ready/reset) MUST trip at 2nd attempt!
        val burstTracker = Auth401RecoveryTracker(
            windowMs = 60_000L,
            maxAttemptsPerWindow = 2,
            cooldownMs = 1_000L,
            clockMs = { nowMs },
        )
        assertTrue(burstTracker.tryAcquire(nowMs))
        burstTracker.onCompleted(resetCounterOnSuccess = false)
        nowMs += 2_000L
        assertTrue(burstTracker.tryAcquire(nowMs))
        burstTracker.onCompleted(resetCounterOnSuccess = false)
        nowMs += 2_000L
        assertFalse("3rd rapid 401 within 60s window MUST circuit-break!", burstTracker.tryAcquire(nowMs))

        // After manual forceReload/reset, recovery immediately unblocks
        burstTracker.reset()
        assertTrue(burstTracker.tryAcquire(nowMs))
        burstTracker.onCompleted(resetCounterOnSuccess = true)
        assertEquals(0, burstTracker.recentAttemptCount(nowMs))
    }

    @Test
    fun companionAndroidBridge_onAuthExpiredAndPerformHaptic_wireCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val expiredReasons = mutableListOf<String?>()
        val emotions = mutableListOf<HapticEmotion>()
        try {
            val bridge = CompanionAndroidBridge(
                context = context,
                scope = scope,
                hapticEngine = object : HapticFeedbackEngine {
                    override fun perform(emotion: HapticEmotion) {
                        emotions += emotion
                    }
                },
                viewRefProvider = { null },
                onMapReadyCallback = {},
                onOpenNativeSubViewCallback = {},
                onRequestLocationSyncCallback = {},
                onPostcardFeedbackCallback = {},
                onAuthExpiredCallback = { reason -> expiredReasons += reason },
            )

            bridge.onAuthExpired()
            bridge.onAuthExpired("ws_1006")
            bridge.performHaptic("tick")
            bridge.performHaptic("soft")
            bridge.performHaptic("arrive")
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertEquals(listOf("ws_1006_probe", "ws_1006"), expiredReasons)
            assertEquals(
                listOf(HapticEmotion.TAB_TICK, HapticEmotion.TAB_TICK, HapticEmotion.HOME_ARRIVAL),
                emotions,
            )

            // Verify pure JVM haptic mapping for Android R+ linear motor constants
            assertEquals(
                HapticFeedbackConstants.CLOCK_TICK,
                CompanionAndroidBridgeHelper.resolveHapticSpec("tick", Build.VERSION_CODES.R).feedbackConstant,
            )
            assertEquals(
                HapticFeedbackConstants.GESTURE_START,
                CompanionAndroidBridgeHelper.resolveHapticSpec("soft", Build.VERSION_CODES.R).feedbackConstant,
            )
            assertEquals(
                HapticFeedbackConstants.CONFIRM,
                CompanionAndroidBridgeHelper.resolveHapticSpec("arrive", Build.VERSION_CODES.R).feedbackConstant,
            )
        } finally {
            scope.cancel()
        }
    }

    // -------------------------------------------------------------------------
    // 2. RetainedMapWebViewHost.unbindScreenCallbacks() Zero Leak
    //    & MapStageScreen Stale Closure Guard
    // -------------------------------------------------------------------------

    private fun bindHeavyCallbackAndReturnWeakRef(host: RetainedMapWebViewHost): WeakReference<ByteArray> {
        val heavyHolder = ByteArray(16_384)
        val weakRef = WeakReference(heavyHolder)
        host.bindScreenCallbacks(
            onOpenNativeSubView = { heavyHolder.size },
            onRequestLocationSync = { heavyHolder.size },
            onFeedback = { heavyHolder.size },
            onViewChanged = { heavyHolder.size },
        )
        return weakRef
    }

    @Test
    fun mapStageUnbindCallbacks_releasesCapturedObjectsAndUsesUpdatedState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(
            activityContext = context,
            hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) = Unit },
        )
        try {
            val weakRef = bindHeavyCallbackAndReturnWeakRef(host)
            host.unbindScreenCallbacks()
            // Trigger GC cycles so unbound closure is reclaimed cleanly
            repeat(6) {
                System.gc()
                System.runFinalization()
            }
            assertNull("Unbound screen callback closure must be GC-reclaimable", weakRef.get())

            // Static verification that MapStageScreen uses rememberUpdatedState & unbindScreenCallbacks
            val mapScreenFile = listOf(
                File("src/main/java/com/companion/space/feature/map/MapStageScreen.kt"),
                File("app/src/main/java/com/companion/space/feature/map/MapStageScreen.kt"),
            ).first { it.exists() }.readText()
            assertTrue(mapScreenFile.contains("rememberUpdatedState(state.hasLocationPermission)"))
            assertTrue(mapScreenFile.contains("retainedWebHost?.unbindScreenCallbacks()"))
        } finally {
            host.destroy()
        }
    }

    // -------------------------------------------------------------------------
    // 3. Server-Authoritative Game Category (Zero Keyword Table!)
    // -------------------------------------------------------------------------

    @Test
    fun gameCatalogResolver_usesServerCategoryAsSoleAuthorityAndNeverMisclassifiesGoSubstrings() {
        // Zero client keyword table regression guard
        val resolverSource = listOf(
            File("src/main/java/com/companion/space/feature/games/GameCatalogMetadataResolver.kt"),
            File("app/src/main/java/com/companion/space/feature/games/GameCatalogMetadataResolver.kt"),
        ).first { it.exists() }.readText()
        assertFalse("Client MUST NOT keep bloated boardKeywords list!", resolverSource.contains("boardKeywords"))
        assertFalse("Client MUST NOT keep bloated partyKeywords list!", resolverSource.contains("partyKeywords"))

        // Previously misclassified "go"-substring titles MUST NEVER land in BOARD!
        val trapGames = listOf(
            GameDescriptor(gameType = "bingo", label = "宾果派对", category = "party", enabled = true),
            GameDescriptor(gameType = "bingo", label = "Bingo", category = "", enabled = true),
            GameDescriptor(gameType = "sushi_go", label = "寿司狗", category = "strategy", enabled = true),
            GameDescriptor(gameType = "monopoly_go", label = "大富翁 GO", category = "strategy", enabled = true),
            GameDescriptor(gameType = "dragon_slayer", label = "屠龙勇士", category = "", enabled = true),
            GameDescriptor(gameType = "gold_miner", label = "黄金矿工", category = "", enabled = true),
            GameDescriptor(gameType = "golem_arena", label = "魔像竞技场", category = "party", enabled = true),
            GameDescriptor(gameType = "gossip_club", label = "茶话会", category = "", enabled = true),
            GameDescriptor(gameType = "polygon_puzzle", label = "多边形谜题", category = "deduction", enabled = true),
        )
        for (desc in trapGames) {
            val resolved = GameCatalogMetadataResolver.resolve(desc, stats = null)
            assertNotEquals(
                "Game '${desc.gameType}' (${desc.label}) MUST NEVER be misclassified as BOARD!",
                GameCategory.BOARD,
                resolved.category,
            )
        }

        // Server `category` is authoritative for Go / Weiqi AND can override even built-in games!
        assertEquals(
            GameCategory.BOARD,
            GameCatalogMetadataResolver.resolve(
                GameDescriptor(gameType = "go", label = "围棋", category = "board", enabled = true),
                stats = null,
            ).category,
        )
        assertEquals(
            GameCategory.CARD_PARTY,
            GameCatalogMetadataResolver.resolve(
                GameDescriptor(gameType = "bingo", label = "宾果", category = "party", enabled = true),
                stats = null,
            ).category,
        )
        assertEquals(
            GameCategory.STRATEGY,
            GameCatalogMetadataResolver.resolve(
                GameDescriptor(gameType = "native_v2:gomoku", label = "策略五子棋", category = "strategy", enabled = true),
                stats = null,
            ).category,
        )
    }

    // -------------------------------------------------------------------------
    // 4. GamesViewModel.onCleared() & GoldenNavIsland SSOT Guard
    // -------------------------------------------------------------------------

    @Test
    fun gamesViewModelCancelsCleanupScope_andGoldenNavGuardMatchesVisibleTabs() {
        val vm = GamesViewModel(
            companionRepository = mockk(relaxed = true),
            togetherRepository = mockk(relaxed = true),
            privacySettingsRepository = mockk(relaxed = true),
            hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) = Unit },
        )
        assertTrue(vm.isCleanupScopeActiveForTest())
        val onClearedMethod = GamesViewModel::class.java.getDeclaredMethod("onCleared")
        onClearedMethod.isAccessible = true
        onClearedMethod.invoke(vm)
        assertFalse("GamesViewModel.onCleared() must cancel cleanupScope", vm.isCleanupScopeActiveForTest())

        // GoldenNavIsland SSOT guard: independent GAMES tab visible whenever effectiveGamesEnabled=true,
        // and legacy MOMENTS_TAB safely redirects to HOME!
        val visibleMapOffGamesOn = CompanionNavTab.visibleTabs(effectiveMapEnabled = false, effectiveGamesEnabled = true)
        assertTrue(CompanionNavTab.GAMES in visibleMapOffGamesOn)
        assertFalse(CompanionNavTab.MOMENTS in visibleMapOffGamesOn)
        assertNull(
            CompanionNavTab.resolveGuardRedirectRoute(
                currentRoute = MainTab.GAMES.route,
                effectiveMapEnabled = false,
                effectiveGamesEnabled = true,
            ),
        )
        assertNull(
            CompanionNavTab.resolveGuardRedirectRoute(
                currentRoute = MainTab.GAMES.route,
                effectiveMapEnabled = true,
                effectiveGamesEnabled = true,
            ),
        )
        assertEquals(
            MainTab.TOGETHER.route,
            CompanionNavTab.resolveGuardRedirectRoute(
                currentRoute = MainTab.GAMES.route,
                effectiveMapEnabled = true,
                effectiveGamesEnabled = false,
            ),
        )
        assertEquals(
            MainTab.HOME.route,
            CompanionNavTab.resolveGuardRedirectRoute(
                currentRoute = AppDestination.MOMENTS_TAB,
                effectiveMapEnabled = true,
                effectiveGamesEnabled = true,
            ),
        )
    }

    // -------------------------------------------------------------------------
    // 5. /api/mobile-bundle ETag 304 + Legacy Fallback
    // -------------------------------------------------------------------------

    @Test
    fun mobileBundle_usesSingleRttWithEtag304_andFallsBackConcurrentlyOnLegacy404() = runBlocking {
        // Part A: Modern server supporting /map/api/mobile-bundle + ETag 304
        val bundleHits = AtomicInteger(0)
        val legacyHits = AtomicInteger(0)
        val serverV2 = MockWebServer()
        serverV2.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/map/api/mobile-bundle") -> {
                        bundleHits.incrementAndGet()
                        if (request.getHeader("If-None-Match") == "\"rev-42\"") {
                            MockResponse().setResponseCode(304)
                        } else {
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("ETag", "\"rev-42\"")
                                .setBody(
                                    """
                                    {
                                      "ok": true,
                                      "data": {
                                        "revision": "rev-42",
                                        "snapshot": {
                                          "place_name": "维也纳公寓",
                                          "city": "维也纳",
                                          "local_time_label": "19:30",
                                          "status_line": "窗外正飘着细雨"
                                        },
                                        "weather": {"label": "小雨", "temperature_c": 9.0},
                                        "indoor_summary": {"room_id": "study", "room_name": "书房"},
                                        "recent_memories_pins": [{"id": "pin_1"}]
                                      }
                                    }
                                    """.trimIndent(),
                                )
                        }
                    }
                    else -> {
                        legacyHits.incrementAndGet()
                        MockResponse().setResponseCode(404)
                    }
                }
            }
        }
        serverV2.start()

        // Part B: Legacy server returning 404 for /map/api/mobile-bundle -> concurrent fallback + cached bootstrap
        val legacyBootstrapHits = AtomicInteger(0)
        val serverLegacy = MockWebServer()
        serverLegacy.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/map/api/mobile-bundle?include_bootstrap=1",
                    "/map/api/mobile-bundle?include_bootstrap=0",
                    -> MockResponse().setResponseCode(404)
                    "/map/api/scene" -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"place_name":"旧版咖啡馆","room_name":"窗边"}}""",
                    )
                    "/map/api/state" -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"world_mode":"real_earth","city":"东京"}}""",
                    )
                    "/map/api/bootstrap" -> {
                        legacyBootstrapHits.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(
                            """{"ok":true,"data":{"world_name":"现实世界"}}""",
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        serverLegacy.start()

        try {
            val apiClient = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO, ServerCapabilityCache())
            val v2Base = serverV2.url("").toString().trimEnd('/')

            // First fetch: 1 single HTTP request -> 200 OK
            val first = apiClient.fetchMapScene(v2Base, "tok_1")
            assertTrue(first is GatewayResult.Success)
            val data1 = (first as GatewayResult.Success).data
            assertEquals("维也纳公寓", data1.placeName)
            assertEquals("书房", data1.roomName)
            assertEquals("小雨", data1.weatherLabel)
            assertEquals(9.0, data1.weatherTempC!!, 0.01)
            assertEquals(1, bundleHits.get())
            assertEquals("Zero legacy requests on v2 bundle server", 0, legacyHits.get())

            // Second fetch: sends If-None-Match: "rev-42" -> gets 304 -> returns cached scene cleanly!
            val second = apiClient.fetchMapScene(v2Base, "tok_1")
            assertTrue(second is GatewayResult.Success)
            assertEquals("维也纳公寓", (second as GatewayResult.Success).data.placeName)
            assertEquals(2, bundleHits.get())

            // Legacy server fallback: first fetch fetches bootstrap once; second fetch reuses cached bootstrap!
            val legacyBase = serverLegacy.url("").toString().trimEnd('/')
            val leg1 = apiClient.fetchMapScene(legacyBase, "tok_1")
            assertTrue(leg1 is GatewayResult.Success)
            assertEquals("旧版咖啡馆", (leg1 as GatewayResult.Success).data.placeName)
            assertEquals("现实世界", (leg1 as GatewayResult.Success).data.worldName)
            assertEquals(1, legacyBootstrapHits.get())

            val leg2 = apiClient.fetchMapScene(legacyBase, "tok_1")
            assertTrue(leg2 is GatewayResult.Success)
            assertEquals("Cached legacy bootstrap must not be re-fetched", 1, legacyBootstrapHits.get())
        } finally {
            serverV2.shutdown()
            serverLegacy.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 6. 150ms LAN-Head-Start Hedged Parallel Race + Mutex + Refresh Failover
    // -------------------------------------------------------------------------

    @Test
    fun hedgedFailoverRace_beatsBlackholedLanWithin1200ms_coalescesMutex_andRecoversSession() = runBlocking {
        val blackholeLanServer = MockWebServer()
        val healthyWanServer = MockWebServer()
        val wanHealthHits = AtomicInteger(0)
        val wanRefreshHits = AtomicInteger(0)

        blackholeLanServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // Simulate blackholed LAN IP hanging 3 seconds before response
                return MockResponse()
                    .setHeadersDelay(3_000L, TimeUnit.MILLISECONDS)
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"status":"ok","api_version":"2.0","gateway_id":"home1","capabilities":{"refresh_retry_nonce":true}}}""")
            }
        }
        healthyWanServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/health" -> {
                        wanHealthHits.incrementAndGet()
                        MockResponse()
                            .setResponseCode(200)
                            .setBody("""{"ok":true,"data":{"status":"ok","api_version":"2.0","gateway_id":"home1","capabilities":{"refresh_retry_nonce":true}}}""")
                    }
                    "/auth/refresh" -> {
                        wanRefreshHits.incrementAndGet()
                        MockResponse()
                            .setResponseCode(200)
                            .setBody("""{"ok":true,"data":{"gateway_id":"home1","session_token":"sess_wan_ok","refresh_token":"ref_wan_ok","device_id":"dev_1","api_version":"2.0","expires_at":9999999999.0}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        blackholeLanServer.start()
        healthyWanServer.start()

        val tempDir = Files.createTempDirectory("beta3_failover_").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val okHttp = OkHttpClient.Builder().readTimeout(4, TimeUnit.SECONDS).build()
        try {
            val lanUrl = blackholeLanServer.url("").toString().trimEnd('/')
            val wanUrl = healthyWanServer.url("").toString().trimEnd('/')

            // Verify PrivateNetworkPolicy LAN vs Tailscale/WAN classification
            assertTrue(PrivateNetworkPolicy.isLanDirectUrl("http://192.168.1.10:6322"))
            assertTrue(PrivateNetworkPolicy.isLanDirectUrl("http://10.0.0.5:6322"))
            assertFalse(PrivateNetworkPolicy.isLanDirectUrl("http://100.64.0.12:6322"))
            assertFalse(PrivateNetworkPolicy.isLanDirectUrl("https://mybox.tailnet.ts.net"))
            assertFalse(PrivateNetworkPolicy.isLanDirectUrl("https://companion.example.com"))

            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) { File(tempDir, "failover.preferences_pb") },
            )
            store.update {
                it.copy(
                    gatewayBaseUrl = lanUrl,
                    gatewayFallbackUrls = listOf(wanUrl),
                )
            }

            val vault = ResilientTokenVault(
                cryptoBackend = object : VaultCryptoBackend {
                    override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.copyOf()
                    override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.copyOf()
                },
                storageBackend = object : VaultStorageBackend {
                    private val m = mutableMapOf<String, String>()
                    override fun readString(key: String): String? = m[key]
                    override fun writeString(key: String, value: String) { m[key] = value }
                    override fun remove(key: String) { m.remove(key) }
                    override fun clear() { m.clear() }
                },
                ioDispatcher = Dispatchers.IO,
                retryDelaysMs = listOf(0L),
            )
            vault.saveTokens(VaultTokens(
                sessionToken = "old_sess", refreshToken = "ref_1", deviceId = "dev_1",
                gatewayId = "home1", refreshRetryNonce = true,
            ))
            val capCache = ServerCapabilityCache()
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO, capCache)
            val authRepo = AuthRepositoryImpl(
                privacySettingsStore = store,
                tokenVault = vault,
                apiClient = apiClient,
                hostValidator = IoHostValidator(),
                lanMdnsDiscovery = mockk<LanMdnsDiscovery>(relaxed = true),
                serverCapabilityCache = capCache,
                failoverConfig = AuthRepositoryImpl.FailoverConfig(
                    lanHeadStartDelayMs = AuthRepositoryImpl.LAN_HEAD_START_DELAY_MS,
                    failoverCoalesceWindowMs = 2_000L,
                    isLanEndpoint = { url -> url == lanUrl },
                ),
            )

            // 1. Concurrent 5 observers firing probeAndSwitchHealthyEndpoint -> WAN wins in <= 1.2s with 1 probe!
            val startNs = System.nanoTime()
            val results = (1..5).map {
                async { authRepo.probeAndSwitchHealthyEndpoint() }
            }.awaitAll()
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            assertTrue("All 5 coalesced callers must receive winning WAN endpoint", results.all { it == wanUrl })
            assertTrue("Hedged failover MUST finish <= 1200ms (actual=${elapsedMs}ms)", elapsedMs <= 1_200L)
            assertEquals("Mutex coalescing MUST prevent redundant WAN health storms", 1, wanHealthHits.get())
            assertEquals(wanUrl, store.currentSettings().gatewayBaseUrl)

            // 2. Linked refreshOrRecoverSession failover: point primary to a dead port -> auto-switches to WAN & refreshes!
            val deadPortServer = MockWebServer().apply { start() }
            val deadUrl = deadPortServer.url("").toString().trimEnd('/')
            deadPortServer.shutdown()
            store.update {
                it.copy(
                    gatewayBaseUrl = deadUrl,
                    gatewayFallbackUrls = listOf(wanUrl),
                )
            }
            vault.saveTokens(
                VaultTokens(
                    sessionToken = "old_sess",
                    refreshToken = "ref_1",
                    pairingToken = null,
                    deviceId = "dev_1", gatewayId = "home1", refreshRetryNonce = true,
                ),
            )
            val restarted = AuthRepositoryImpl(store, vault, apiClient, IoHostValidator(), mockk(relaxed = true), capCache)
            val refreshRes = restarted.refreshOrRecoverSession()
            assertTrue("refreshOrRecoverSession MUST auto-switch to healthy WAN endpoint", refreshRes is GatewayResult.Success)
            assertEquals("sess_wan_ok", (refreshRes as GatewayResult.Success).data.sessionToken)
            assertEquals(wanUrl, store.currentSettings().gatewayBaseUrl)
            assertEquals(1, wanRefreshHits.get())
        } finally {
            okHttp.dispatcher.cancelAll()
            okHttp.connectionPool.evictAll()
            okHttp.dispatcher.executorService.shutdownNow()
            dsScope.cancel()
            runCatching { blackholeLanServer.shutdown() }
            runCatching { healthyWanServer.shutdown() }
            tempDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 7. Glance Dual-City Sky Widget Palette, WCAG Contrast & 1-Tap Map
    // -------------------------------------------------------------------------

    @Test
    fun dualCitySkyWidget_wcagContrastSkyMoodsTempDeltaAndOneTapMapRouting() {
        // Every DualCitySkyMood MUST satisfy WCAG AA >= 4.5:1 in BOTH day and night!
        for (mood in DualCitySkyMood.entries) {
            val dayContrast = BotanicalPalette.contrastRatio(mood.dayInk, mood.daySurface)
            val nightContrast = BotanicalPalette.contrastRatio(mood.nightInk, mood.nightSurface)
            assertTrue("${mood.name} day contrast $dayContrast < 4.5", dayContrast >= 4.5)
            assertTrue("${mood.name} night contrast $nightContrast < 4.5", nightContrast >= 4.5)
        }

        assertEquals(DualCitySkyMood.RAIN, DualCitySkyResolver.resolveSkyMood("rain", "小雨", false, "14:00"))
        assertEquals(DualCitySkyMood.SNOW, DualCitySkyResolver.resolveSkyMood("snow", "小雪", true, "21:00"))
        assertEquals(DualCitySkyMood.DUSK, DualCitySkyResolver.resolveSkyMood("clear", "晴", false, "18:30"))
        assertEquals(DualCitySkyMood.DAWN, DualCitySkyResolver.resolveSkyMood("clear", "晴", false, "06:15"))
        assertEquals(DualCitySkyMood.NIGHT_STAR, DualCitySkyResolver.resolveSkyMood("clear", "晴", true, "23:10"))

        val snap = WidgetDisplaySnapshot(
            companionCity = "维也纳",
            companionTempC = 9.0,
            userCity = "上海",
            userTempC = 23.0,
            distanceKm = 8450.0,
            mapEnabled = true,
        )
        assertEquals("温差 14°C", snap.formattedTempDeltaBadge())
        assertEquals("相距 8450 km", snap.formattedDistanceBadge())
        assertEquals("同城共处", snap.copy(distanceKm = 12.0).formattedDistanceBadge())

        val mapAction = WidgetActionRouting.resolveDualCityPrimaryAction(mapEnabled = true)
        assertEquals(WidgetActionRouting.ACTION_OPEN_MAP, mapAction.quickAction)
        assertEquals(WidgetActionRouting.ROUTE_MAP, mapAction.targetRoute)

        val pureAction = WidgetActionRouting.resolveDualCityPrimaryAction(mapEnabled = false)
        assertEquals(WidgetActionRouting.ROUTE_HOME, pureAction.targetRoute)
    }

    // -------------------------------------------------------------------------
    // 8. BotanicalAtmosphereCanvas 60s @ 60fps = 3,600 Frames Zero Teleport
    // -------------------------------------------------------------------------

    @Test
    fun botanicalAtmospherePhaseField_zeroCollectiveTeleportsAcross60SecondsAllWeathers() {
        val dt = 1f / 60f
        val width = 1080f
        val height = 2400f
        val density = 3f
        val modes = listOf(
            AtmosphereWeatherKind.CLEAR_SUNNY to false,
            AtmosphereWeatherKind.CLEAR_SUNNY to true,
            AtmosphereWeatherKind.CLOUDY_OVERCAST to false,
            AtmosphereWeatherKind.RAIN to false,
            AtmosphereWeatherKind.HEAVY_RAIN_STORM to true,
            AtmosphereWeatherKind.SNOW to false,
            AtmosphereWeatherKind.FOG_HAZE to false,
        )

        for ((kind, isNight) in modes) {
            val field = AtmospherePhaseField(
                weatherKind = kind,
                isNight = isNight,
                particles = AtmospherePhaseField.createParticles(kind, isNight),
            )
            var prevPositions = Array(field.count) { i -> field.computeNormalizedPosition(i, width, height, density) }

            // Step 3,600 frames = 60 full seconds (crossing old 12s, 24s, 36s, 48s, 60s boundaries!)
            for (frame in 1..3_600) {
                field.step(dt)
                var illegalMidScreenJumps = 0
                val currPositions = Array(field.count) { i -> field.computeNormalizedPosition(i, width, height, density) }

                for (i in 0 until field.count) {
                    val prev = prevPositions[i]
                    val curr = currPositions[i]
                    val dist = hypot(curr.x - prev.x, curr.y - prev.y)
                    if (kind == AtmosphereWeatherKind.CLEAR_SUNNY && isNight) {
                        // Night fireflies NEVER wrap at all -> strict single-frame step bound!
                        assertTrue(
                            "Night bokeh #$i jumped $dist px at frame $frame",
                            dist < 25f,
                        )
                    } else if (dist > 150f) {
                        // Every large displacement MUST be an exact boundary wrap (exit edge -> opposite entry edge),
                        // NEVER a mid-screen collective teleport!
                        val isNaturalEdgeWrap = when (kind) {
                            AtmosphereWeatherKind.RAIN, AtmosphereWeatherKind.HEAVY_RAIN_STORM ->
                                (prev.y > height * 0.85f && curr.y < height * 0.15f) ||
                                    (prev.x < width * 0.15f && curr.x > width * 0.85f)
                            AtmosphereWeatherKind.SNOW ->
                                (prev.y > height * 0.85f && curr.y < height * 0.15f) ||
                                    (prev.x < width * 0.15f && curr.x > width * 0.85f) ||
                                    (prev.x > width * 0.85f && curr.x < width * 0.15f)
                            AtmosphereWeatherKind.FOG_HAZE, AtmosphereWeatherKind.CLOUDY_OVERCAST ->
                                (prev.x > width * 0.85f && curr.x < width * 0.15f)
                            AtmosphereWeatherKind.CLEAR_SUNNY ->
                                (prev.y < height * 0.15f && curr.y > height * 0.85f) ||
                                    (prev.x < width * 0.15f && curr.x > width * 0.85f) ||
                                    (prev.x > width * 0.85f && curr.x < width * 0.15f)
                        }
                        if (!isNaturalEdgeWrap) {
                            illegalMidScreenJumps++
                        }
                    }
                }
                assertEquals(
                    "Mid-screen teleport detected for $kind (night=$isNight) at frame $frame!",
                    0,
                    illegalMidScreenJumps,
                )
                prevPositions = currPositions
            }
        }
    }

    @Test
    fun restoreCleanupRetriesTransientBusyFileOnlyWhilePresent() {
        val original = Files.createTempFile("cspace_busy_", ".tmp").toFile()
        val busy = object : File(original.path) {
            var attempts = 0
            override fun delete(): Boolean = ++attempts > 1 && super.delete()
        }
        try {
            busy.removeRestoreFile()
            assertEquals(2, busy.attempts)
            assertFalse(original.exists())
            busy.removeRestoreFile()
            assertEquals(3, busy.attempts)
        } finally {
            original.delete()
        }
    }

    // -------------------------------------------------------------------------
    // 9. Streaming .cspace v2 + v1 Compat + SHA-256 Dedup + Stable Diary ID
    //    + content:// URI + Real Room withTransaction Rollback
    // -------------------------------------------------------------------------

    @Test
    fun cspaceV2_streamingDeduplication_stableDiaryRename_v1Compat_contentUri_andRoomTransactionRollback() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val srcDir = Files.createTempDirectory("cspace_v2_src_").toFile()
        val dstDir = Files.createTempDirectory("cspace_v2_dst_").toFile()
        val srcDb = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dstDb = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            // Prepare 2 different backups both having a file literally named "photo.jpg" (different bytes!)
            val photoA = File(File(srcDir, "photos").apply { mkdirs() }, "photo.jpg")
            val bytesA = ByteArray(128 * 1024) { (it * 31 + 7).toByte() }
            photoA.writeBytes(bytesA)

            // Also test content:// URI media export via mocked ContentResolver
            val contentPhotoBytes = ByteArray(64 * 1024) { (it * 17 + 3).toByte() }
            val contentUriStr = "content://com.companion.test.media/images/sunset_99"
            val mockResolver = mockk<ContentResolver>(relaxed = true)
            every { mockResolver.getType(Uri.parse(contentUriStr)) } returns "image/jpeg"
            every { mockResolver.openInputStream(Uri.parse(contentUriStr)) } answers {
                ByteArrayInputStream(contentPhotoBytes)
            }

            srcDb.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "原标题：维也纳初雪",
                    content = "和她散步喝热可可",
                    moodEmoji = "❄️",
                    authorRole = "林晚",
                    createdAtMs = 1_750_000_000_000L,
                    updatedAtMs = 1_750_000_010_000L,
                    imageUri = photoA.absolutePath,
                ),
            )
            srcDb.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "相册 content URI 日记",
                    content = "直接从系统相册导入",
                    moodEmoji = "📷",
                    authorRole = "林晚",
                    createdAtMs = 1_750_000_100_000L,
                    updatedAtMs = 1_750_000_110_000L,
                    imageUri = contentUriStr,
                ),
            )
            srcDb.gameStatsDao().upsert(GameStatsEntity("native_v2:gomoku", "五子棋", 5, 3, 1, 1234L))

            val srcManager = TimeCapsuleBackupManager(
                database = srcDb,
                mediaRootDir = srcDir,
                appVersion = "1.0.0-beta.3",
                contentResolverProvider = { mockResolver },
            )
            val archiveAFile = File(srcDir, "backup_a.cspace")
            val exportA = FileOutputStream(archiveAFile).use { fos ->
                srcManager.exportToStream(fos, passphrase = "capsule-v2-pass", iterations = 10_000)
            }
            assertTrue("v2 export must succeed: $exportA", exportA.isSuccess)
            val summaryA = exportA.getOrThrow()
            assertEquals(2, summaryA.formatVersion)
            assertEquals(2, summaryA.mediaFileCount)

            // Verify CSPACE2\0 magic header
            val magicBytes = ByteArray(8)
            FileInputStream(archiveAFile).use { it.read(magicBytes) }
            assertArrayEquals(TimeCapsuleCrypto.MAGIC_V2, magicBytes)

            // Verify truncation detection throws TimeCapsulePassphraseException
            val truncated = archiveAFile.readBytes().copyOf(archiveAFile.length().toInt() - 10)
            val dstManager = TimeCapsuleBackupManager(
                database = dstDb,
                mediaRootDir = dstDir,
                appVersion = "1.0.0-beta.3",
            )
            val truncRes = dstManager.importFromStream(ByteArrayInputStream(truncated), "capsule-v2-pass")
            assertTrue("Truncated v2 archive MUST be rejected", truncRes.isFailure)
            assertTrue(truncRes.exceptionOrNull() is TimeCapsulePassphraseException)
            assertEquals(0, dstDb.diaryEntryDao().getAll().size)

            // Authenticated bytes are insufficient if the manifest and actual records disagree.
            val invalid = ByteArrayOutputStream()
            val encrypted = TimeCapsuleCrypto.openV2EncryptingStream(invalid, "capsule-v2-pass", 10_000)
            java.util.zip.ZipOutputStream(encrypted).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
                zip.write("""{"schemaVersion":2,"format":"cspace-v2","diaryCount":1}""".encodeToByteArray())
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("records.ndjson"))
                zip.closeEntry()
            }
            assertTrue(dstManager.importFromStream(ByteArrayInputStream(invalid.toByteArray()), "capsule-v2-pass").isFailure)
            assertTrue(dstDb.diaryEntryDao().getAll().isEmpty())

            fun stagingExists() = dstDir.listFiles().orEmpty().any { it.name.startsWith(".cspace_restore_") }
            suspend fun preview() = FileInputStream(archiveAFile).use {
                dstManager.prepareRestore(it, "capsule-v2-pass").getOrThrow()
            }
            preview().use { candidate ->
                assertEquals(3, candidate.preview.added)
                assertEquals(0, candidate.preview.replacements)
                assertEquals(2, candidate.preview.changes.mediaFileCount)
                assertTrue(dstDb.diaryEntryDao().getAll().isEmpty())
                assertFalse(File(dstDir, "restored_media").exists())
            }
            assertFalse(stagingExists())
            val expired = preview()
            val placeholder = DiaryEntryEntity(
                title = "预览后录入", content = "应当保留", createdAtMs = 40L,
            )
            val placeholderId = dstDb.diaryEntryDao().upsert(placeholder)
            assertTrue(expired.confirm().isFailure)
            assertTrue(expired.confirm().isFailure)
            assertEquals("应当保留", dstDb.diaryEntryDao().getAll().single().content)
            assertFalse("Expired preview must not install media", File(dstDir, "restored_media").exists())
            assertTrue(File(dstDir, "restored_media").listFiles().isNullOrEmpty())
            assertFalse(stagingExists())
            dstDb.diaryEntryDao().deleteById(placeholderId)

            // Import valid backup A into dstDb
            val importA = FileInputStream(archiveAFile).use { fis ->
                dstManager.importFromStream(fis, "capsule-v2-pass")
            }
            assertTrue("v2 import A must succeed: $importA", importA.isSuccess)
            val restoredAfterA = dstDb.diaryEntryDao().getAll().sortedBy { it.createdAtMs }
            assertEquals(2, restoredAfterA.size)
            val restoredPhotoAFile = File(restoredAfterA[0].imageUri)
            val restoredContentPhotoFile = File(restoredAfterA[1].imageUri)
            assertTrue(restoredPhotoAFile.isFile)
            assertTrue(restoredContentPhotoFile.isFile)
            assertArrayEquals(bytesA, restoredPhotoAFile.readBytes())
            assertArrayEquals(contentPhotoBytes, restoredContentPhotoFile.readBytes())

            val damaged = bytesA.copyOf().also { it[0] = (it[0] + 1).toByte() }
            restoredPhotoAFile.writeBytes(damaged)
            FileInputStream(archiveAFile).use {
                assertTrue(dstManager.importFromStream(it, "capsule-v2-pass").isFailure)
            }
            assertArrayEquals(damaged, restoredPhotoAFile.readBytes())
            restoredPhotoAFile.writeBytes(bytesA)

            // Rename diary title locally -> re-import backup A -> MUST NOT duplicate diary!
            val renamed = restoredAfterA[0].copy(
                title = "改名后：维也纳热可可记忆",
                updatedAtMs = 1_750_000_099_000L,
            )
            dstDb.diaryEntryDao().upsert(renamed)
            preview().use {
                assertEquals(0, it.preview.added)
                assertEquals(3, it.preview.skipped)
                assertEquals(2, it.preview.unusedMedia)
            }
            val reimportA = FileInputStream(archiveAFile).use { fis ->
                dstManager.importFromStream(fis, "capsule-v2-pass")
            }
            assertTrue(reimportA.isSuccess)
            val afterRenameReimport = dstDb.diaryEntryDao().getAll().sortedBy { it.createdAtMs }
            assertEquals("Renaming diary title MUST NOT create duplicate on restore!", 2, afterRenameReimport.size)
            assertEquals("改名后：维也纳热可可记忆", afterRenameReimport[0].title)

            // Import a SECOND backup B with a DIFFERENT file also named "photo.jpg" (legacy v1 format!)
            // Verifies BOTH 100% v1 backwards compatibility AND zero overwrite of photo A!
            val bytesB = ByteArray(16 * 1024) { (it * 7 + 99).toByte() }
            val v1Payload = TimeCapsulePayload(
                schemaVersion = 1,
                exportedAtMs = 1_750_001_000_000L,
                appVersion = "1.0.0-beta.2",
                diaries = listOf(
                    TimeCapsuleDiaryRecord(
                        title = "旧版 v1 胶囊日记",
                        content = "来自 beta.2 的备份",
                        createdAtMs = 1_750_001_000_000L,
                        updatedAtMs = 1_750_001_000_000L,
                        imageRef = "${TimeCapsuleBackupManager.MEDIA_REF_PREFIX}media_1",
                    ),
                ),
                mediaFiles = listOf(
                    TimeCapsuleMediaAttachment(
                        key = "media_1",
                        fileName = "photo.jpg",
                        base64Content = Base64.getEncoder().encodeToString(bytesB),
                    ),
                ),
            )
            val v1Bytes = TimeCapsuleCrypto.encrypt(
                plainJsonBytes = json.encodeToString(v1Payload).toByteArray(StandardCharsets.UTF_8),
                passphrase = "legacy-v1-pass",
                iterations = 10_000,
            )
            val importV1 = dstManager.importFromStream(ByteArrayInputStream(v1Bytes), "legacy-v1-pass")
            assertTrue("Legacy v1 .cspace MUST remain 100% readable: $importV1", importV1.isSuccess)
            assertEquals(1, importV1.getOrThrow().formatVersion)
            assertEquals(3, dstDb.diaryEntryDao().getAll().size)
            // Photo A MUST remain completely untouched (0 overwrites!)
            assertArrayEquals("Old photo A bytes MUST NOT be overwritten by backup B's photo.jpg!", bytesA, restoredPhotoAFile.readBytes())
            val v1Diary = dstDb.diaryEntryDao().getAll().first { it.title == "旧版 v1 胶囊日记" }
            assertArrayEquals(bytesB, File(v1Diary.imageUri).readBytes())

            // Same title, timestamp, author and pending marker must not cause a collision.
            val twins = listOf("甲", "乙").map { body ->
                DiaryEntryEntity(
                    title = "同名", content = body, createdAtMs = 77L, updatedAtMs = 77L,
                    syncMomentId = "pending", imageUri = photoA.absolutePath,
                )
            }
            twins.forEach { srcDb.diaryEntryDao().insert(it) }
            suspend fun roundTrip() {
                val output = ByteArrayOutputStream()
                srcManager.exportToStream(output, "capsule-v2-pass", 10_000).getOrThrow()
                repeat(2) {
                    dstManager.importFromStream(ByteArrayInputStream(output.toByteArray()), "capsule-v2-pass").getOrThrow()
                }
            }
            roundTrip()
            val restoredTwins = dstDb.diaryEntryDao().getAll().filter { it.title == "同名" }
            assertEquals(2, restoredTwins.size)
            assertEquals(setOf("甲", "乙"), restoredTwins.map { it.content }.toSet())
            assertEquals(2, restoredTwins.map { it.stableId }.distinct().size)
            assertTrue(restoredTwins.all { it.delivery == "paused" && it.syncMomentId.isBlank() })
            assertTrue(dstDb.diaryEntryDao().getPendingSync().isEmpty())
            val edited = srcDb.diaryEntryDao().getAll().first { it.content == "甲" }
            srcDb.diaryEntryDao().upsert(edited.copy(updatedAtMs = 78L, imageUri = ""))
            roundTrip()
            assertTrue(dstDb.diaryEntryDao().getAll().first { it.content == "甲" }.imageUri.isBlank())
            assertTrue(File(dstDb.diaryEntryDao().getAll().first { it.content == "乙" }.imageUri).isFile)
            val legacyTwins = TimeCapsulePayload(
                diaries = twins.map {
                    TimeCapsuleDiaryRecord(
                        title = "旧版同名", content = it.content, createdAtMs = 77L, updatedAtMs = 77L,
                        syncMomentId = "pending", stableId = "moment:pending",
                    )
                },
            )
            val legacyArchive = TimeCapsuleCrypto.encrypt(
                json.encodeToString(legacyTwins).encodeToByteArray(), "legacy-v1-pass", 10_000,
            )
            repeat(2) {
                dstManager.importFromStream(ByteArrayInputStream(legacyArchive), "legacy-v1-pass").getOrThrow()
            }
            val restoredLegacy = dstDb.diaryEntryDao().getAll().filter { it.title == "旧版同名" }
            assertEquals(2, restoredLegacy.size)
            assertTrue(restoredLegacy.all { it.delivery == "paused" })
            assertTrue(dstDb.diaryEntryDao().getPendingSync().isEmpty())

            // Atomic Room withTransaction rollback test: throw exception on DAO group 4 (localBooks)!
            val preDiaryCount = dstDb.diaryEntryDao().getAll().size
            val preGameWins = dstDb.gameStatsDao().getByType("native_v2:gomoku")!!.userWins
            var reachedBookWrite = false
            val failingBookDao = object : LocalBookDao {
                override fun observeAll(): Flow<List<LocalBookEntity>> = emptyFlow()
                override suspend fun getAll(): List<LocalBookEntity> = emptyList()
                override suspend fun getById(id: Long): LocalBookEntity? = null
                override suspend fun upsert(entity: LocalBookEntity): Long {
                    reachedBookWrite = dstDb.diaryEntryDao().getAll().size == preDiaryCount + 1
                    throw IllegalStateException("Injected disk full on DAO #4")
                }
                override suspend fun updateProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int, updatedAtMs: Long) = Unit
                override suspend fun markSynced(bookId: Long, path: String, pairing: String, remoteId: String) = 1
            }
            val rollbackManager = TimeCapsuleBackupManager(
                diaryEntryDao = dstDb.diaryEntryDao(),
                anniversaryDao = dstDb.anniversaryDao(),
                gameStatsDao = dstDb.gameStatsDao(),
                localBookDao = failingBookDao,
                savedPlaceDao = dstDb.savedPlaceDao(),
                momentHistoryDao = dstDb.momentHistoryDao(),
                mediaRootDir = dstDir,
                transactionRunner = { block -> dstDb.withTransaction { block() } },
            )
            val poisonPayload = TimeCapsulePayload(
                schemaVersion = 1,
                localBooks = listOf(TimeCapsuleLocalBookRecord("失败测试", "synthetic.txt", "text/plain")),
                diaries = listOf(
                    TimeCapsuleDiaryRecord(
                        title = "应当被事务回滚的脏日记",
                        content = "不应落库",
                        createdAtMs = 1_760_000_000_000L,
                        updatedAtMs = 1_760_000_000_000L,
                    ),
                ),
            )
            val poisonArchive = TimeCapsuleCrypto.encrypt(
                plainJsonBytes = json.encodeToString(poisonPayload).toByteArray(StandardCharsets.UTF_8),
                passphrase = "rollback-test",
                iterations = 10_000,
            )
            val rollbackRes = rollbackManager.importFromStream(ByteArrayInputStream(poisonArchive), "rollback-test")
            assertTrue("Injected failure must return Result.failure", rollbackRes.isFailure)
            assertTrue("Journal write must precede the injected book write failure", reachedBookWrite)
            assertEquals("Room transaction MUST roll back diary table completely!", preDiaryCount, dstDb.diaryEntryDao().getAll().size)
            assertEquals("Room transaction MUST preserve game stats!", preGameWins, dstDb.gameStatsDao().getByType("native_v2:gomoku")!!.userWins)
        } finally {
            srcDb.close()
            dstDb.close()
            srcDir.deleteRecursively()
            dstDir.deleteRecursively()
        }
    }

    @Test
    fun capsulePickerConsumesOneSecretAndReportsTheOperationThatIsActuallyRunning() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, CompanionDatabase::class.java).allowMainThreadQueries().build()
        val root = Files.createTempDirectory("capsule-flow-").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val waitAtOpen = java.util.concurrent.CountDownLatch(1)
        try {
            val service = TimeCapsuleBackupManager(db, root)
            val pass = "synthetic-local"
            val uri = android.net.Uri.parse("content://synthetic/backup")
            val opens = java.util.concurrent.atomic.AtomicInteger()
            val encoded = ByteArrayOutputStream()
            service.exportToStream(encoded, pass, 10_000).getOrThrow()
            fun tasks() = TimeCapsuleTasks(
                scope = scope,
                manager = service,
                openTarget = {
                    opens.incrementAndGet()
                    check(waitAtOpen.await(6, java.util.concurrent.TimeUnit.SECONDS))
                    object : ByteArrayOutputStream() {
                        override fun close() = throw java.io.IOException("synthetic close failure")
                    }
                },
                openSource = { ByteArrayInputStream(encoded.toByteArray()) },
                feedback = {},
            )
            val fresh = tasks()
            fresh.targetPicked(uri)
            assertTrue(fresh.state.value.message.orEmpty().contains("未写入"))
            assertEquals(0, opens.get())
            val owner = tasks()
            assertTrue(owner.chooseTarget(pass))
            owner.targetPicked(null)
            assertTrue(owner.state.value.message.orEmpty().contains("取消"))
            assertTrue(owner.chooseTarget(pass))
            owner.targetPicked(null, unavailable = true)
            assertTrue(owner.state.value.message.orEmpty().contains("无法打开"))
            assertTrue(owner.chooseTarget(pass))
            owner.targetPicked(uri)
            owner.targetPicked(uri)
            owner.checkArchive(uri, pass)
            assertEquals(CapsuleAction.EXPORT, owner.state.value.action)
            assertFalse(owner.chooseTarget(pass))
            waitAtOpen.countDown()
            val failed = withTimeout(20_000) { owner.state.first { !it.busy } }
            assertTrue(failed.message.orEmpty().contains("中断"))
            assertFalse(failed.message.orEmpty().contains(pass))
            assertEquals(1, opens.get())
            owner.checkArchive(uri, pass)
            withTimeout(10_000) { owner.state.first { it.action == CapsuleAction.REVIEW } }
            assertNotNull(owner.state.value.preview)
            owner.cancelRestore()
            assertEquals(CapsuleAction.IDLE, owner.state.value.action)
            owner.checkArchive(uri, pass)
            withTimeout(10_000) { owner.state.first { it.action == CapsuleAction.REVIEW } }
            owner.confirmRestore()
            owner.confirmRestore()
            val finished = withTimeout(10_000) { owner.state.first { !it.busy } }
            assertTrue(finished.message.orEmpty().contains("已恢复"))
        } finally {
            waitAtOpen.countDown()
            scope.cancel()
            db.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun capsuleExportWalksMultiplePagesAndRejectsChangesDuringTheWrite() = runBlocking {
        val root = Files.createTempDirectory("capsule-pages-").toFile()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, CompanionDatabase::class.java).allowMainThreadQueries().build()
        try {
            val diary = db.diaryEntryDao()
            val manager = TimeCapsuleBackupManager(db, root)
            val pass = "synthetic-test"
            assertEquals(0, manager.exportToStream(ByteArrayOutputStream(), pass, 10_000).getOrThrow().totalRecords)
            val count = 129
            repeat(count) { i ->
                diary.upsert(
                    DiaryEntryEntity(
                        title = "合成记录",
                        content = i.toString(),
                        createdAtMs = 25L,
                        updatedAtMs = 50L,
                    ),
                )
            }
            val archive = ByteArrayOutputStream()
            assertEquals(count, manager.exportToStream(archive, pass, 10_000).getOrThrow().diaryCount)
            val prior = diary.getAll().first()
            val changed = object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    if (size() == 0) runBlocking { diary.upsert(prior.copy(content = "已修改")) }
                    super.write(bytes, offset, length)
                }
            }
            val result = manager.exportToStream(changed, pass, 10_000)
            assertTrue(result.isFailure)
            assertEquals("已修改", diary.getById(prior.id)?.content)
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun cspaceV2_streamingLargeMediaMemoryEnvelopeStaysWellUnder25MB() = runBlocking {
        // Stream a 24 MiB binary media file through v2 chunked AEAD export + import and verify
        // peak retained heap delta remains well below the 25 MB streaming ceiling.
        val tempDir = Files.createTempDirectory("cspace_v2_stream_").toFile()
        val dstDir = Files.createTempDirectory("cspace_v2_stream_dst_").toFile()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val srcDb = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java).allowMainThreadQueries().build()
        val dstDb = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java).allowMainThreadQueries().build()
        try {
            val mediaFile = File(File(tempDir, "big_media").apply { mkdirs() }, "trip_clip.bin")
            val chunk = ByteArray(64 * 1024) { (it * 13 + 5).toByte() }
            FileOutputStream(mediaFile).use { fos ->
                repeat(384) { fos.write(chunk) } // 24 MiB streaming write
            }
            srcDb.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "大体积旅拍流式测试",
                    content = "验证流式分块加密低内存",
                    createdAtMs = 1_770_000_000_000L,
                    updatedAtMs = 1_770_000_000_000L,
                    imageUri = mediaFile.absolutePath,
                ),
            )
            val srcMgr = TimeCapsuleBackupManager(database = srcDb, mediaRootDir = tempDir)
            val dstMgr = TimeCapsuleBackupManager(database = dstDb, mediaRootDir = dstDir)
            val archiveFile = File(tempDir, "big_24m.cspace")

            System.gc()
            val runtime = Runtime.getRuntime()
            val heapBefore = runtime.totalMemory() - runtime.freeMemory()

            val exp = FileOutputStream(archiveFile).use { fos ->
                srcMgr.exportToStream(fos, passphrase = "stream-mem-pass", iterations = 10_000)
            }
            assertTrue("24 MiB v2 streaming export must succeed", exp.isSuccess)
            val imp = FileInputStream(archiveFile).use { fis ->
                dstMgr.importFromStream(fis, passphrase = "stream-mem-pass")
            }
            assertTrue("24 MiB v2 streaming import must succeed", imp.isSuccess)

            System.gc()
            val heapAfter = runtime.totalMemory() - runtime.freeMemory()
            val deltaMb = ((heapAfter - heapBefore).coerceAtLeast(0L)) / (1024.0 * 1024.0)
            assertTrue(
                "Streaming v2 retained heap delta must stay <= 25 MB (actual=${"%.2f".format(deltaMb)} MB)",
                deltaMb <= 25.0,
            )
            val restoredFile = File(dstDb.diaryEntryDao().getAll().single().imageUri)
            assertEquals(mediaFile.length(), restoredFile.length())
        } finally {
            srcDb.close()
            dstDb.close()
            tempDir.deleteRecursively()
            dstDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 10. Authoritative Server & OS-Native Metadata First
    // -------------------------------------------------------------------------

    @Test
    fun authoritativeServerAndOsMetadata_replacesFragileLexiconHeuristics() {
        // 1. WMO weather_code takes precedence over adversarial Chinese text ("今日无雪" with WMO 0 -> CLEAR_SUNNY)
        assertEquals(
            com.companion.space.ui.theme.AtmosphereWeatherKind.CLEAR_SUNNY,
            com.companion.space.ui.theme.classifyAtmosphereWeather(
                com.companion.space.core.model.CompanionWeather(
                    condition = "clear",
                    label = "今日无雪",
                    weatherCode = 0,
                ),
            ),
        )
        assertEquals(
            DualCitySkyMood.RAIN,
            DualCitySkyResolver.resolveSkyMood(
                condition = "clear",
                label = "晴朗",
                isNight = false,
                localTimeHhMm = "14:00",
                weatherCode = 61,
            ),
        )

        // 2. GameRoomBridge: structured server outcomes only (no Chinese prose scraping)
        assertEquals("win", com.companion.space.feature.games.GameRoomBridge.normalizeOutcome("win"))
        assertEquals("loss", com.companion.space.feature.games.GameRoomBridge.normalizeOutcome("companion"))
        assertEquals("draw", com.companion.space.feature.games.GameRoomBridge.normalizeOutcome("draw"))
        assertNull(com.companion.space.feature.games.GameRoomBridge.normalizeOutcome("庄家爆牌"))
        val polishJs = com.companion.space.feature.games.GameRoomBridge.buildGameRoomPolishScript(
            isDark = true,
            partnerName = "林晚",
        )
        assertTrue(polishJs.contains("data-game-outcome"))
        assertFalse(polishJs.contains("鬼牌留在你手里"))

        // 3. Machine-readable error_code & requiresExtensions
        assertTrue(
            com.companion.space.feature.moment.MomentFallbackPolicy.isServerMomentUnsupported(
                GatewayResult.Error(message = "legacy", httpCode = 400, errorCode = "moment_unsupported"),
            ),
        )
        assertFalse(
            com.companion.space.feature.moment.MomentFallbackPolicy.isServerMomentUnsupported(
                GatewayResult.Error(message = "上传 v2 照片失败请重试", httpCode = 500, errorCode = "storage_busy"),
            ),
        )
        val diagNormalized = com.companion.space.feature.settings.DiagnosticsPureCompanionFilter.normalize(
            items = listOf(
                com.companion.space.core.model.DiagnosticCheckItem(
                    id = "custom_world_probe",
                    title = "World Probe",
                    status = com.companion.space.core.model.DiagnosticStatus.PASS,
                    detail = "ok",
                    requiresExtensions = setOf("world_map"),
                ),
            ),
            effectiveMapEnabled = false,
        )
        assertEquals(com.companion.space.core.model.DiagnosticStatus.SKIPPED, diagNormalized.single().status)

        // 4. OS-native Android 8+ ApplicationInfo.category + segment-bounded "qq" privacy guard
        val arbitraryGame = com.companion.space.core.activity.AppActivityClassifier.classify(
            packageName = "com.indie.newstardew",
            rawAppLabel = "星露谷物语",
            privacyMode = true,
            applicationCategory = android.content.pm.ApplicationInfo.CATEGORY_GAME,
        )
        assertEquals("game", arbitraryGame.category)
        assertFalse(arbitraryGame.isPrivateRedacted)

        val nonQqApp = com.companion.space.core.activity.AppActivityClassifier.classify(
            packageName = "com.example.qqbar.reader",
            rawAppLabel = "QQBar Reader",
            privacyMode = true,
            applicationCategory = android.content.pm.ApplicationInfo.CATEGORY_NEWS,
        )
        assertFalse("Bare 'qq' inside unrelated word must NOT be falsely redacted!", nonQqApp.isPrivateRedacted)
        assertEquals("reading", nonQqApp.category)

        val realQqSegment = com.companion.space.core.activity.AppActivityClassifier.classify(
            packageName = "com.tencent.qq.hd",
            rawAppLabel = "QQ HD",
            privacyMode = true,
        )
        assertTrue(realQqSegment.isPrivateRedacted)

        // 5. Android Notification standard metadata (EXTRA_TEMPLATE MessagingStyle / CATEGORY_NAVIGATION)
        val imFromTemplate = com.companion.space.core.signals.LifeCardRuleRegistry.classifyFromAndroidNotificationMetadata(
            com.companion.space.core.signals.RawNotificationInput(
                notificationKey = "k1",
                packageName = "com.unknown.chatapp",
                templateName = "android.app.Notification\$MessagingStyle",
                isMessagingStyle = true,
            ),
        )
        assertEquals(com.companion.space.core.model.LifeSignalCategory.SENSITIVE_IM, imFromTemplate)

        val navFromCategory = com.companion.space.core.signals.LifeCardRuleRegistry.classifyFromAndroidNotificationMetadata(
            com.companion.space.core.signals.RawNotificationInput(
                notificationKey = "k2",
                packageName = "com.unknown.navigator",
                category = android.app.Notification.CATEGORY_NAVIGATION,
            ),
        )
        assertEquals(com.companion.space.core.model.LifeSignalCategory.NAVIGATION, navFromCategory)
    }

    // -------------------------------------------------------------------------
    // 11. Auth Recovery State Machine: 403 / 404 / 405 / 503 Never Hang in RECONNECTING
    // -------------------------------------------------------------------------

    @Test
    fun refreshOrRecoverSession_exitsReconnectingToAuthExpiredOn403_404_405_andOfflineOn503() = runBlocking {
        // Pure state-machine transition contract
        for (code in listOf(401, 403, 404, 405, 410)) {
            val (nextState, message) = AuthRepositoryImpl.resolveAuthErrorTransition(
                currentState = com.companion.space.core.model.ConnectionState.RECONNECTING,
                error = GatewayResult.Error("http $code", httpCode = code),
                isSessionRecovery = true,
            )
            assertEquals("HTTP $code during recovery MUST exit RECONNECTING -> AUTH_EXPIRED", com.companion.space.core.model.ConnectionState.AUTH_EXPIRED, nextState)
            assertTrue("HTTP $code recovery message must guide user to re-pair", message.contains("重新扫码配对"))
        }
        val (offlineState, _) = AuthRepositoryImpl.resolveAuthErrorTransition(
            currentState = com.companion.space.core.model.ConnectionState.RECONNECTING,
            error = GatewayResult.Error("service restarting", httpCode = 503),
            isSessionRecovery = true,
        )
        assertEquals(com.companion.space.core.model.ConnectionState.OFFLINE, offlineState)

        // End-to-end MockWebServer verification for QR-paired client (refreshToken present, pairingToken = null)
        // encountering 403, 404 (V1 downgrade missing /auth/refresh), 405, and 503.
        val statusCodes = listOf(403, 404, 405, 503)
        var currentCode = 404
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(currentCode)
                    .setBody("""{"ok":false,"message":"http $currentCode"}""")
            }
        }
        server.start()
        val tempDir = Files.createTempDirectory("beta3_auth_fsm_").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val okHttp = OkHttpClient.Builder().readTimeout(3, TimeUnit.SECONDS).build()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) { File(tempDir, "fsm.preferences_pb") },
            )
            store.update { it.copy(gatewayBaseUrl = baseUrl, gatewayFallbackUrls = emptyList()) }

            val vault = ResilientTokenVault(
                cryptoBackend = object : VaultCryptoBackend {
                    override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.copyOf()
                    override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.copyOf()
                },
                storageBackend = object : VaultStorageBackend {
                    private val map = mutableMapOf<String, String>()
                    override fun readString(key: String): String? = map[key]
                    override fun writeString(key: String, value: String) { map[key] = value }
                    override fun remove(key: String) { map.remove(key) }
                    override fun clear() { map.clear() }
                },
                ioDispatcher = Dispatchers.IO,
                retryDelaysMs = listOf(0L),
            )
            for (code in statusCodes) {
                store.update { it.copy(pairingId = "") }
                vault.saveTokens(
                    VaultTokens(
                        sessionToken = "stale_qr_session",
                        refreshToken = "qr_refresh_token_only",
                        pairingToken = null,
                        deviceId = "dev_qr_1",
                    ),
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

                currentCode = code
                val res = authRepo.refreshOrRecoverSession()
                assertTrue("Expected GatewayResult.Error for HTTP $code", res is GatewayResult.Error)
                val stateAfter = authRepo.authState.value
                assertNotEquals(
                    "Auth state MUST NEVER remain stuck in RECONNECTING after HTTP $code!",
                    com.companion.space.core.model.ConnectionState.RECONNECTING,
                    stateAfter.connectionState,
                )
                if (code in setOf(403, 404, 405)) {
                    assertEquals(
                        "HTTP $code without pairingToken MUST transition to AUTH_EXPIRED",
                        com.companion.space.core.model.ConnectionState.AUTH_EXPIRED,
                        stateAfter.connectionState,
                    )
                    assertTrue(
                        "Expected clear re-pair hint for HTTP $code (actual='${stateAfter.statusMessage}')",
                        stateAfter.statusMessage.contains("重新扫码配对"),
                    )
                } else {
                    assertEquals(
                        "HTTP 503 MUST transition cleanly to OFFLINE",
                        com.companion.space.core.model.ConnectionState.OFFLINE,
                        stateAfter.connectionState,
                    )
                }
            }
        } finally {
            okHttp.dispatcher.executorService.shutdownNow()
            dsScope.cancel()
            server.shutdown()
            tempDir.deleteRecursively()
        }
    }
}
