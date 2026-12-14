package com.companion.space.core

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.LanMdnsDiscovery
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.preferences.GameFeatureGate
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultCryptoBackend
import com.companion.space.core.security.VaultStorageBackend
import com.companion.space.core.security.VaultTokens
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.impl.AuthRepositoryImpl
import com.companion.space.data.repository.impl.CompanionRepositoryImpl
import com.companion.space.data.repository.impl.MomentRepositoryImpl
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * `v1.0.0-beta.4` Mobile Gateway V2 contract verification suite:
 * - Single-use UUID `retry_nonce` + non-blank `device_id` reused across weak-network failover
 * - Precise Mainland China + Hainan polygon excluding HK, Macau, Taiwan, Seoul, Kyushu, Hanoi
 * - Real `/companion/presence` (`lat`/`lng` coords + `map_available=false`),
 *   `/health` `capabilities` parsing, `/events/ws` push parsing, `POST /moment` idempotent receipt,
 *   and `mc_map_sid` fallback cookie alignment.
 */
class Beta4GatewayContractTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    // -------------------------------------------------------------------------
    // 1. Weak-network refresh retry_nonce alignment (15s single-use grace window)
    // -------------------------------------------------------------------------

    @Test
    fun refreshOrRecoverSession_sendsRetryNonceAndReusesSameNonceAcrossFailover() = runBlocking {
        val capturedBodies = CopyOnWriteArrayList<String>()
        val fallbackRefreshCount = AtomicInteger(0)

        val primaryServer = MockWebServer()
        primaryServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/refresh" -> {
                        capturedBodies += request.body.readUtf8()
                        // Simulate Wi-Fi -> 5G drop after server received refresh request
                        MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    }
                    else -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                }
            }
        }

        val fallbackServer = MockWebServer()
        fallbackServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/health" -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"api_version":"2.0","gateway_id":"home1","capabilities":{"refresh_retry_nonce":true,"refresh_token":true,"presence":true}}}""",
                    )
                    "/auth/refresh" -> {
                        capturedBodies += request.body.readUtf8()
                        val n = fallbackRefreshCount.incrementAndGet()
                        val grace = if (n == 1) "true" else "false"
                        MockResponse().setResponseCode(200).setBody(
                            """{"ok":true,"data":{"api_version":"2.0","gateway_id":"home1","user_id":"u_owner","device_id":"dev_beta4_01","session_token":"sess_rot_$n","session_expires_at":9999999999.0,"refresh_token":"ref_rot_$n","refresh_expires_at":9999999999.0,"grace_retry":$grace}}""",
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        primaryServer.start()
        fallbackServer.start()

        val tempDir = Files.createTempDirectory("beta4_retry_nonce_").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        try {
            val primaryUrl = primaryServer.url("").toString().trimEnd('/')
            val fallbackUrl = fallbackServer.url("").toString().trimEnd('/')
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) {
                    File(tempDir, "beta4_auth.preferences_pb")
                },
            )
            store.update {
                it.copy(
                    gatewayBaseUrl = primaryUrl,
                    gatewayFallbackUrls = listOf(fallbackUrl),
                )
            }
            val vault = ResilientTokenVault(
                cryptoBackend = PassthroughCrypto(),
                storageBackend = com.companion.space.core.security.InMemoryVaultStorage(),
                ioDispatcher = Dispatchers.IO,
                retryDelaysMs = listOf(0L),
            )
            vault.saveTokens(
                VaultTokens(
                    sessionToken = "sess_old",
                    sessionExpiresAt = 1.0,
                    refreshToken = "ref_initial_secret",
                    refreshExpiresAt = 9999999999.0,
                    deviceId = "dev_beta4_01",
                    gatewayId = "home1",
                    refreshRetryNonce = true,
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
                failoverConfig = AuthRepositoryImpl.FailoverConfig(
                    lanHeadStartDelayMs = 10L,
                    failoverCoalesceWindowMs = 0L,
                ),
            )

            // 1. Recovery hits transport failure on primaryUrl -> switches to fallbackUrl with SAME retry_nonce
            val res1 = authRepo.refreshOrRecoverSession()
            assertTrue("Expected recovery success on fallback, got $res1", res1 is GatewayResult.Success)
            val session1 = (res1 as GatewayResult.Success).data
            assertEquals("sess_rot_1", session1.sessionToken)
            assertTrue("Server grace_retry flag should decode cleanly", session1.graceRetry)
            assertEquals(2, capturedBodies.size)

            val firstPayload = json.parseToJsonElement(capturedBodies[0]).jsonObject
            val retryPayload = json.parseToJsonElement(capturedBodies[1]).jsonObject
            val nonce1 = firstPayload["retry_nonce"]?.jsonPrimitive?.content.orEmpty()
            val nonce2 = retryPayload["retry_nonce"]?.jsonPrimitive?.content.orEmpty()
            assertTrue("retry_nonce must be >= 8 chars UUID, got '$nonce1'", nonce1.length >= 32)
            assertEquals("Failover retry MUST reuse exact same retry_nonce", nonce1, nonce2)
            assertEquals("dev_beta4_01", firstPayload["device_id"]?.jsonPrimitive?.content)
            assertEquals("dev_beta4_01", retryPayload["device_id"]?.jsonPrimitive?.content)
            assertEquals("ref_initial_secret", retryPayload["refresh_token"]?.jsonPrimitive?.content)

            // 2. Subsequent fresh refresh generates a brand new retry_nonce
            val res2 = authRepo.refreshOrRecoverSession()
            assertTrue(res2 is GatewayResult.Success)
            assertEquals(3, capturedBodies.size)
            val thirdPayload = json.parseToJsonElement(capturedBodies[2]).jsonObject
            val nonce3 = thirdPayload["retry_nonce"]?.jsonPrimitive?.content.orEmpty()
            assertTrue(nonce3.length >= 32)
            assertNotEquals("Each independent refresh flow must mint a fresh retry_nonce", nonce1, nonce3)
        } finally {
            primaryServer.shutdown()
            fallbackServer.shutdown()
            dsScope.cancel()
            tempDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 2. Precise Mainland China polygon (no cross-border ~500m shift)
    // -------------------------------------------------------------------------

    @Test
    fun preciseMainlandChinaPolygon_excludesNeighborsAndPreservesMainland() {
        val mainlandCities = listOf(
            "Beijing" to (39.9042 to 116.4074),
            "Shanghai" to (31.2304 to 121.4737),
            "Shenzhen" to (22.5431 to 114.0579),
            "Guangzhou" to (23.1291 to 113.2644),
            "Chengdu" to (30.5728 to 104.0668),
            "Harbin" to (45.8038 to 126.5350),
            "Urumqi" to (43.8256 to 87.6168),
            "Haikou" to (20.0440 to 110.1999),
            "Sanya" to (18.2528 to 109.5119),
        )
        for ((city, coords) in mainlandCities) {
            assertTrue(
                "Mainland city $city $coords must be INSIDE polygon",
                CoordinateSystemDetector.isInChinaMainland(coords.first, coords.second),
            )
        }

        val excludedRegions = listOf(
            "Hong Kong Central" to (22.2819 to 114.1588),
            "Macau" to (22.1987 to 113.5439),
            "Taipei" to (25.0330 to 121.5654),
            "Seoul" to (37.5665 to 126.9780),
            "Fukuoka / Kyushu" to (33.5904 to 130.4017),
            "Osaka" to (34.6937 to 135.5023),
            "Hanoi" to (21.0285 to 105.8542),
        )
        for ((region, coords) in excludedRegions) {
            assertFalse(
                "Cross-border region $region $coords must be EXCLUDED from Mainland GCJ-02 polygon",
                CoordinateSystemDetector.isInChinaMainland(coords.first, coords.second),
            )
            // Must NOT shift coordinates (identity transform)
            val (invLat, invLon) = CoordinateSystemDetector.gcj02ToWgs84(coords.first, coords.second)
            assertEquals("$region lat must not shift", coords.first, invLat, 1e-6)
            assertEquals("$region lon must not shift", coords.second, invLon, 1e-6)
            assertEquals(
                "$region network provider under AUTO must resolve to wgs84",
                "wgs84",
                CoordinateSystemDetector.detectCoordSystem(
                    coords.first,
                    coords.second,
                    "network",
                    CoordSystemMode.AUTO,
                    vendorChinaNlp = true,
                ),
            )
        }
    }

    // -------------------------------------------------------------------------
    // 3. Presence lat/lng, /health capabilities, WS push, Moment idempotency_key,
    //    and mc_map_sid fallback cookie
    // -------------------------------------------------------------------------

    @Test
    fun gatewayV2PresenceHealthWsMomentAndMapCookieContracts() = runBlocking {
        val momentBodies = CopyOnWriteArrayList<String>()
        val momentAttempts = AtomicInteger(0)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/health" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "ok": true,
                          "data": {
                            "service": "reality_mobile_gateway",
                            "api_version": "2.0",
                            "capabilities": {
                              "presence": true,
                              "refresh_token": true,
                              "qr_pairing": true,
                              "qr_redeem": true,
                              "events_ws": true,
                              "moment": true,
                              "map_proxy": false
                            }
                          }
                        }
                        """.trimIndent(),
                    )
                    "/companion/presence" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "ok": true,
                          "data": {
                            "role_name": "小星",
                            "avatar_url": "/avatar",
                            "mood": "warm_bright",
                            "mood_label": "心情明媚",
                            "mood_emoji": "☀️",
                            "local_city": "上海",
                            "timezone": "Asia/Shanghai",
                            "local_time_display": "14:25",
                            "weather": {
                              "condition": "rain",
                              "label": "小雨",
                              "icon": "rain",
                              "temperature_c": 18.5,
                              "is_night": false,
                              "weather_code": 61,
                              "adverse_level": 1
                            },
                            "room": "",
                            "activity": "在窗边听雨写随笔",
                            "short_quote": "下雨天适合喝杯热可可。",
                            "companion_coords": {"lat": 31.2304, "lng": 121.4737},
                            "user_city": "北京",
                            "distance_km": 1068.4,
                            "map_available": false,
                            "room_available": true,
                            "source": "v2_state"
                          }
                        }
                        """.trimIndent(),
                    )
                    "/moment" -> {
                        momentBodies += request.body.readUtf8()
                        val n = momentAttempts.incrementAndGet()
                        if (n == 1) {
                            MockResponse().setResponseCode(401).setBody("""{"ok":false,"message":"expired"}""")
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """{"ok":true,"data":{"moment_id":"mom_20261209_xyz","kind":"text","delivered_to_chat":true,"pinned_to_map":false,"received_at":1796800123.5}}""",
                            )
                        }
                    }
                    "/map/" -> MockResponse().setResponseCode(200).setBody("<html>ok</html>")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        val tempDir = Files.createTempDirectory("beta4_contracts_").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val okHttp = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val capCache = ServerCapabilityCache()
            capCache.setActiveServer(baseUrl)
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO, capCache)

            // (a) /health capabilities parsing
            val healthRes = apiClient.fetchHealth(baseUrl)
            assertTrue(healthRes is GatewayResult.Success)
            val health = (healthRes as GatewayResult.Success).data
            assertTrue(health.isV2)
            assertTrue(health.capabilities.presence)
            assertTrue(health.capabilities.eventsWs)
            assertTrue(health.capabilities.moment)
            assertFalse(health.capabilities.mapProxy)
            val cachedCaps = capCache.get(baseUrl)
            assertTrue(cachedCaps.presenceSupported)
            assertTrue(cachedCaps.momentSupported)
            assertFalse(cachedCaps.mapAvailable)

            // (b) Real /companion/presence with {"lat", "lng"} coords & map_available=false
            val presRes = apiClient.fetchCompanionPresence(baseUrl, "sess_tok")
            assertTrue("Expected presence success, got $presRes", presRes is GatewayResult.Success)
            val presence = (presRes as GatewayResult.Success).data
            assertEquals("小星", presence.roleName)
            assertEquals("上海", presence.localCity)
            assertEquals("rain", presence.weather.condition)
            assertEquals(61, presence.weather.weatherCode)
            assertFalse(presence.mapAvailable)
            assertTrue(presence.roomAvailable)
            assertNotNull("GeoPoint must decode {lat, lng} wire schema", presence.companionCoords)
            assertEquals(31.2304, presence.companionCoords!!.latitude, 1e-6)
            assertEquals(121.4737, presence.companionCoords!!.longitude, 1e-6)

            // (c) /events/ws throttled presence_update & location_enriched parsing
            val socket = CompanionEventsSocket(okHttp, json, IoHostValidator())
            val wsPres = socket.parsePushEvent(
                """{"type":"presence_update","data":{"role_name":"小星","mood_label":"安静阅读","local_city":"上海","companion_coords":{"lat":31.23,"lng":121.47},"map_available":false},"ts":1796800100.0}""",
            )
            assertTrue(wsPres is CompanionPushEvent.PresenceUpdate)
            val wsPresenceData = (wsPres as CompanionPushEvent.PresenceUpdate).presence
            assertEquals(31.23, wsPresenceData.companionCoords!!.latitude, 1e-6)
            assertFalse(wsPresenceData.mapAvailable)

            val wsLoc = socket.parsePushEvent(
                """{"type":"location_enriched","data":{"available":true,"latitude":31.2304,"longitude":121.4737,"coord_system":"wgs84","amap":{"city":"上海市","district":"静安区"}},"ts":1796800101.0}""",
            )
            assertTrue(wsLoc is CompanionPushEvent.LocationEnriched)
            assertEquals("上海市", (wsLoc as CompanionPushEvent.LocationEnriched).snapshot.amap?.city)

            // (d) MomentRepositoryImpl auto-mints idempotency_key and preserves it across 401 retry
            val insertedMoments = CopyOnWriteArrayList<MomentHistoryEntity>()
            val fakeDao = object : MomentHistoryDao {
                override fun observeRecent(limit: Int): Flow<List<MomentHistoryEntity>> = flowOf(insertedMoments)
                override suspend fun getAll(): List<MomentHistoryEntity> = insertedMoments.toList()
                override suspend fun insert(entity: MomentHistoryEntity): Long {
                    insertedMoments += entity
                    return insertedMoments.size.toLong()
                }
            }
            val fakeAuth = SimpleStubAuthRepo(baseUrl = baseUrl)
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) {
                    File(tempDir, "beta4_moment.preferences_pb")
                },
            )
            store.update { it.copy(mapFeatureMode = MapFeatureMode.AUTO) }
            val mapGate = MapFeatureGate.createForTest(store, capCache, dsScope)
            val momentRepo = MomentRepositoryImpl(
                authRepository = fakeAuth,
                apiClient = apiClient,
                momentHistoryDao = fakeDao,
                hapticFeedbackEngine = object : HapticFeedbackEngine {
                    override fun perform(emotion: HapticEmotion) = Unit
                },
                mapFeatureGate = mapGate,
            )
            val momRes = momentRepo.sendMoment(
                MomentUploadRequest(
                    kind = "text",
                    caption = "刚下完雨空气很清新",
                    capturedAt = 1796800120.0,
                    pinToMap = true,
                ),
            )
            assertTrue("Expected moment success after 401 refresh, got $momRes", momRes is GatewayResult.Success)
            val momData = (momRes as GatewayResult.Success).data
            assertEquals("mom_20261209_xyz", momData.momentId)
            assertTrue(momData.deliveredToChat)
            assertFalse("pinToMap must degrade to false when map_available=false", momData.pinnedToMap)
            assertEquals(1796800123.5, momData.receivedAt, 1e-4)
            assertEquals(2, momentBodies.size)
            val req1 = json.parseToJsonElement(momentBodies[0]).jsonObject
            val req2 = json.parseToJsonElement(momentBodies[1]).jsonObject
            val idem1 = req1["idempotency_key"]?.jsonPrimitive?.content.orEmpty()
            val idem2 = req2["idempotency_key"]?.jsonPrimitive?.content.orEmpty()
            assertTrue("Auto-generated idempotency_key must be non-blank UUID", idem1.length >= 32)
            assertEquals("401 retry MUST send identical idempotency_key", idem1, idem2)
            assertEquals("false", req1["pin_to_map"]?.jsonPrimitive?.content)

            // (e) Fallback WebView map cookie uses canonical `mc_map_sid` when map extension is available
            capCache.markMapAvailability(baseUrl, true)
            val mockCtx = mockk<Context>(relaxed = true)
            every { mockCtx.filesDir } returns tempDir
            every { mockCtx.applicationContext } returns mockCtx
            val companionRepo = CompanionRepositoryImpl(
                context = mockCtx,
                authRepository = fakeAuth,
                privacySettingsStore = store,
                apiClient = apiClient,
                eventsSocket = socket,
                hostValidator = IoHostValidator(),
                networkReconnectMonitor = mockk<NetworkReconnectMonitor>(relaxed = true),
                hapticFeedbackEngine = object : HapticFeedbackEngine {
                    override fun perform(emotion: HapticEmotion) = Unit
                },
                avatarSyncer = mockk<CompanionAvatarSyncer>(relaxed = true),
                okHttpClient = okHttp,
                serverCapabilityCache = capCache,
                mapFeatureGate = mapGate,
                gameFeatureGate = GameFeatureGate.createForTest(store, capCache, dsScope),
            )
            val cookies = companionRepo.primeMapSessionCookies()
            assertEquals(1, cookies.size)
            assertTrue(
                "Fallback cookie must use canonical mc_map_sid, got ${cookies.first().second}",
                cookies.first().second.startsWith("mc_map_sid="),
            )
        } finally {
            server.shutdown()
            dsScope.cancel()
            tempDir.deleteRecursively()
        }
    }

    private class PassthroughCrypto : VaultCryptoBackend {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.copyOf()
        override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.copyOf()
    }

    private class SimpleStubAuthRepo(private val baseUrl: String) : AuthRepository {
        private var currentToken = "sess_stale"
        override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState())
        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) =
            throw UnsupportedOperationException()
        override suspend fun pairWithQr(uri: ParsedQrPairingUri) = throw UnsupportedOperationException()
        override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> {
            currentToken = "sess_fresh"
            return GatewayResult.Success(AuthSessionData(sessionToken = currentToken, apiVersion = "2.0"))
        }
        override suspend fun getActiveSessionToken(): String = currentToken
        override suspend fun getGatewayBaseUrl(): String = baseUrl
        override suspend fun probeAndSwitchHealthyEndpoint(): String? = null
        override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
        override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> = GatewayResult.Success(true)
        override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> = GatewayResult.Success(true)
        override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
    }
}
