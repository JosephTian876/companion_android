package com.companion.space.core

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayCapabilities
import com.companion.space.core.model.GatewayFeaturesV2
import com.companion.space.core.model.GatewayHealthData
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.GeofenceTransitionRecord
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapServiceStatus
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.model.NoOpSystemPermissionChecker
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.core.preferences.GameFeatureGate
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.impl.CompanionRepositoryImpl
import com.companion.space.feature.map.CompanionAndroidBridge
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.feature.map.DualCityTileLoader
import com.companion.space.feature.map.MapStageViewModel
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.isLikelyImageDownload
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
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
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class Wave2CMapSynergyHardeningTest {

    private val testDispatcher = StandardTestDispatcher()
    private val json = Json {
        ignoreUnknownKeys = true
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
    // 1. F-01 & F-08: SafeWebViewResourceInterceptor Bearer+Cookie+Set-Cookie+401
    // -------------------------------------------------------------------------

    @Test
    fun resourceInterceptor_attachesBearerMobileTokenAndCookie_syncsSetCookie_flags401_andSkipsStreaming() {
        val capturedSetCookies = mutableListOf<Pair<String, String>>()
        val unauthorizedMainFlags = mutableListOf<Boolean>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/map/" -> {
                        if (request.getHeader("Authorization") == "Bearer tok_fresh" &&
                            request.getHeader("X-Companion-Mobile-Token") == "tok_fresh" &&
                            request.getHeader("Cookie") == "mc_map_sid=existing_sid"
                        ) {
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("Content-Type", "text/html; charset=utf-8")
                                .addHeader("Set-Cookie", "mc_map_sid=minted_sid_v2; Path=/map; HttpOnly")
                                .setBody("<html><body>map ok</body></html>")
                        } else {
                            MockResponse().setResponseCode(401).setBody("unauthorized")
                        }
                    }
                    "/map/api/state" -> MockResponse().setResponseCode(401).setBody("""{"ok":false}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val origin = SafeWebViewOriginGuard.extractOrigin("$baseUrl/map/")
            val interceptor = SafeWebViewResourceInterceptor(
                okHttpClient = OkHttpClient(),
                bearerTokenProvider = { "tok_fresh" },
                cookieHeaderProvider = { "mc_map_sid=existing_sid" },
                onSetCookieHeader = { url, sc -> capturedSetCookies += url to sc },
                onUnauthorized = { isMain -> unauthorizedMainFlags += isMain },
            )

            // Main document GET attaches Bearer + X-Companion-Mobile-Token + Cookie and captures Set-Cookie
            val mainRes = interceptor.fetchSameOriginGet(
                trustedOrigin = origin,
                requestUrl = "$baseUrl/map/",
                method = "GET",
                isForMainFrame = true,
            )
            assertNotNull(mainRes)
            assertEquals(200, mainRes!!.statusCode)
            assertEquals(1, capturedSetCookies.size)
            assertTrue(capturedSetCookies.first().second.contains("mc_map_sid=minted_sid_v2"))

            // Subresource 401 notifies onUnauthorized(false)
            val sub401 = interceptor.fetchSameOriginGet(
                trustedOrigin = origin,
                requestUrl = "$baseUrl/map/api/state",
                method = "GET",
                isForMainFrame = false,
            )
            assertNotNull(sub401)
            assertEquals(401, sub401!!.statusCode)
            assertEquals(listOf(false), unauthorizedMainFlags)

            // Streaming paths (/ws, /events) and Range requests pass straight through to Chromium (return null)
            assertNull(interceptor.fetchSameOriginGet(origin, "$baseUrl/map/ws", "GET"))
            assertNull(interceptor.fetchSameOriginGet(origin, "$baseUrl/map/events", "GET"))
            assertNull(
                interceptor.fetchSameOriginGet(
                    trustedOrigin = origin,
                    requestUrl = "$baseUrl/map/tiles.pmtiles",
                    method = "GET",
                    requestHeaders = mapOf("Range" to "bytes=0-1023"),
                ),
            )
        } finally {
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 2. F-08: primeMapSessionCookies 401 Self-Heal + 45m Revisit Cookie Re-prime
    //          + FULL_MAP on Map-less Server Never Forges mapAvailable=true
    // -------------------------------------------------------------------------

    @Test
    fun companionRepo_primeCookiesRepairsOn401_andFullMapOnMaplessServerNeverForgesMapAvailable() = runBlocking {
        val tempDir = Files.createTempDirectory("w2c_companion_repo_").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val requestedPaths = CopyOnWriteArrayList<String>()
        val mapProbeCount = AtomicInteger(0)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requestedPaths += path
                return when {
                    path.startsWith("/map/") -> {
                        val n = mapProbeCount.incrementAndGet()
                        if (n == 1 && request.getHeader("Authorization") == "Bearer expired_tok") {
                            MockResponse().setResponseCode(401)
                        } else if (request.getHeader("Authorization") == "Bearer repaired_tok") {
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("Set-Cookie", "mc_map_sid=repaired_cookie_xyz; Path=/map; HttpOnly")
                        } else {
                            MockResponse().setResponseCode(403)
                        }
                    }
                    path.startsWith("/status") -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"api_version":"1.0","paired":true,"map":{"available":false,"installed":false},"capabilities":{"map":false}}}""",
                    )
                    path.startsWith("/companion/presence") || path.startsWith("/persona") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"ok":true,"data":{"role_name":"星澜","map_available":false}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = PrivacySettingsStore(
                PreferenceDataStoreFactory.create(scope = dsScope) { File(tempDir, "w2c_privacy.preferences_pb") },
            )
            store.update { it.copy(mapFeatureMode = MapFeatureMode.FULL_MAP) }

            val capCache = ServerCapabilityCache()
            capCache.setActiveServer(baseUrl)
            val mapGate = MapFeatureGate.createForTest(store, capCache, dsScope)
            val gameGate = GameFeatureGate.createForTest(store, capCache, dsScope)
            val authRepo = MutableAuthRepoForWave2C(baseUrl = baseUrl, token = "expired_tok", repairedToken = "repaired_tok")
            val okHttp = OkHttpClient()
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO, capCache)
            val mockCtx = mockk<Context>(relaxed = true)
            every { mockCtx.filesDir } returns tempDir
            every { mockCtx.applicationContext } returns mockCtx

            val repo = CompanionRepositoryImpl(
                context = mockCtx,
                authRepository = authRepo,
                privacySettingsStore = store,
                apiClient = apiClient,
                eventsSocket = CompanionEventsSocket(okHttp, json, IoHostValidator()),
                hostValidator = IoHostValidator(),
                networkReconnectMonitor = mockk<NetworkReconnectMonitor>(relaxed = true),
                hapticFeedbackEngine = object : HapticFeedbackEngine {
                    override fun perform(emotion: HapticEmotion) = Unit
                },
                avatarSyncer = mockk<CompanionAvatarSyncer>(relaxed = true),
                okHttpClient = okHttp,
                serverCapabilityCache = capCache,
                mapFeatureGate = mapGate,
                gameFeatureGate = gameGate,
            )

            // 1) primeMapSessionCookies hits 401 -> calls refreshOrRecoverSession() -> retries -> gets mc_map_sid!
            val cookies = requireNotNull(repo.primeMapSessionCookies())
            assertEquals(1, authRepo.repairCalls.get())
            assertTrue("Expected mc_map_sid after 401 self-heal, got $cookies", cookies.any { it.second.contains("mc_map_sid=repaired_cookie_xyz") })

            // 2) refreshAll() under FULL_MAP when server reports map.available=false MUST NOT forge presence.mapAvailable=true or hit /map/api/scene!
            requestedPaths.clear()
            val refreshRes = repo.refreshAll()
            assertTrue(refreshRes is GatewayResult.Success)
            assertFalse(
                "FULL_MAP MUST NOT forge presence.mapAvailable=true when server status proved map=false",
                (refreshRes as GatewayResult.Success).data.mapAvailable,
            )
            assertFalse(
                "Zero /map/api/scene 404 requests when server status proved map=false",
                requestedPaths.any { it.contains("/map/api/scene") },
            )

            // 3) 45-min cookie revisit re-prime helper check
            val t0 = 1_780_000_000_000L
            assertFalse(RetainedMapWebViewHelper.shouldReprimeCookiesOnRevisit(t0, t0 + 10 * 60_000L))
            assertTrue(
                RetainedMapWebViewHelper.shouldReprimeCookiesOnRevisit(
                    t0,
                    t0 + RetainedMapWebViewHelper.COOKIE_REPRIME_INTERVAL_MS,
                ),
            )
        } finally {
            dsScope.cancel()
            server.shutdown()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun mapStageViewModel_observesAuthBaseUrlRoam_andRebuildsAuthenticatedMapUrl() = runTest {
        val authRepo = MutableAuthRepoForWave2C(
            baseUrl = "http://192.168.1.15:6322",
            token = "tok_lan",
            repairedToken = "tok_ts",
        )
        val companionRepo = DynamicUrlCompanionRepoForWave2C(authRepo)
        val vm = MapStageViewModel(
            companionRepository = companionRepo,
            locationRepository = StubLocationRepoForWave2C(),
            privacySettingsRepository = StubPrivacyRepoForWave2C(),
            authRepository = authRepo,
            hapticEngine = object : HapticFeedbackEngine {
                override fun perform(emotion: HapticEmotion) = Unit
            },
            systemPermissionChecker = NoOpSystemPermissionChecker,
            okHttpClient = OkHttpClient(),
            tileLoader = mockk<DualCityTileLoader>(relaxed = true),
        )
        val collectJob = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(
            "http://192.168.1.15:6322/map/?token=tok_lan&embed=android&theme=light",
            vm.uiState.value.authenticatedMapUrl,
        )

        // Simulate LAN Wi-Fi -> 5G+Tailscale endpoint switch in AuthRepository.authState
        authRepo.switchEndpoint(newBaseUrl = "http://100.64.0.88:6322", newToken = "tok_ts")
        advanceUntilIdle()

        assertEquals(
            "http://100.64.0.88:6322/map/?token=tok_ts&embed=android&theme=light",
            vm.uiState.value.authenticatedMapUrl,
        )

        // updateLastDarkTheme updates internal dark flag WITHOUT altering authenticatedMapUrl (0 reload!)
        val urlBeforeTheme = vm.uiState.value.authenticatedMapUrl
        vm.updateLastDarkTheme(true)
        advanceUntilIdle()
        assertEquals(urlBeforeTheme, vm.uiState.value.authenticatedMapUrl)
        collectJob.cancel()
    }

    // -------------------------------------------------------------------------
    // 3. F-07: Relative `./api/scene/art/...` Resolution, 401 Retry & Extensionless Classifier
    // -------------------------------------------------------------------------

    @Test
    fun mapDownloadImage_resolvesDotRelativePath_retriesOn401_andDetectsExtensionlessArtUrls() = runBlocking {
        val origin = SafeWebViewOriginGuard.extractOrigin("http://192.168.1.5:6322/map/")!!
        val resolved = CompanionAndroidBridgeHelper.resolveSameOriginHttpUrl(
            rawUrl = "./api/scene/art/abc123?v=9",
            trustedOrigin = origin,
            currentPageUrl = "http://192.168.1.5:6322/map/?embed=android",
        )
        assertEquals("http://192.168.1.5:6322/map/api/scene/art/abc123?v=9", resolved)
        assertNull(CompanionAndroidBridgeHelper.resolveSameOriginHttpUrl("javascript:alert(1)", origin))
        assertNull(CompanionAndroidBridgeHelper.resolveSameOriginHttpUrl("https://evil.example/a.png", origin))

        // Extensionless scene art & postcard URLs are recognized even with application/octet-stream
        assertTrue(isLikelyImageDownload("http://192.168.1.5:6322/map/api/scene/art/hash99", "application/octet-stream"))
        assertTrue(isLikelyImageDownload("./api/scene/art/hash99?v=2", null))
        assertFalse(isLikelyImageDownload("http://192.168.1.5:6322/map/api/export.zip", "application/zip"))

        // 401 self-heal on downloadImageInternal
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01)
        val server = MockWebServer()
        val calls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = calls.incrementAndGet()
                return if (n == 1 && request.getHeader("Authorization") == "Bearer stale_tok") {
                    MockResponse().setResponseCode(401)
                } else if (request.getHeader("Authorization") == "Bearer fresh_tok") {
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(pngBytes))
                } else {
                    MockResponse().setResponseCode(403)
                }
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val srvOrigin = SafeWebViewOriginGuard.extractOrigin("$baseUrl/map/")
            var currentTok = "stale_tok"
            val refreshCount = AtomicInteger(0)
            val mockCtx = mockk<Context>(relaxed = true)
            val bridge = CompanionAndroidBridge(
                context = mockCtx,
                scope = scope,
                hapticEngine = object : HapticFeedbackEngine {
                    override fun perform(emotion: HapticEmotion) = Unit
                },
                viewRefProvider = { null },
                onMapReadyCallback = {},
                onOpenNativeSubViewCallback = {},
                onRequestLocationSyncCallback = {},
                onPostcardFeedbackCallback = {},
                okHttpClient = OkHttpClient(),
                trustedOriginProvider = { srvOrigin },
                sessionTokenProvider = { currentTok },
                currentPageUrlProvider = { "$baseUrl/map/?embed=android" },
                onRequestSessionRefreshCallback = {
                    refreshCount.incrementAndGet()
                    currentTok = "fresh_tok"
                    true
                },
            )
            // Triggers HTTP 401 -> calls onRequestSessionRefreshCallback -> retries with Bearer fresh_tok (2 HTTP hits)
            bridge.downloadImageInternal("./api/scene/art/sunset_key?v=1", "sunset.png")
            assertEquals("Expected 1 session refresh on 401", 1, refreshCount.get())
            assertEquals("Expected initial 401 + 1 authenticated retry", 2, calls.get())
        } finally {
            scope.cancel()
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 4. F-02 / F-05 / F-06: CEP v1 api_version="1.0" Capabilities & MomentUploadResult Aliases
    // -------------------------------------------------------------------------

    @Test
    fun serverCapabilities_doesNotShortCircuitMomentOrLifeSignalsOnApiVersion10_andMomentDecodesBothKeySchemas() {
        val cache = ServerCapabilityCache()
        val url = "http://192.168.1.99:6322"

        val healthCaps = cache.updateFromHealth(
            url,
            GatewayHealthData(apiVersion = "1.0", service = "companion_gateway"),
        )
        assertTrue("api_version=1.0 MUST NOT prematurely disable moment", healthCaps.momentSupported)
        assertTrue("api_version=1.0 MUST NOT prematurely disable life_signals", healthCaps.lifeSignalsSupported)
        assertTrue("api_version=1.0 MUST NOT prematurely disable travel", healthCaps.travelPlanSupported)

        val statusCaps = cache.updateFromStatus(
            url,
            GatewayStatusData(
                apiVersion = "1.0",
                paired = true,
                map = MapServiceStatus(available = true, installed = true, running = true),
                capabilities = GatewayCapabilities(map = true, moment = false),
                features = GatewayFeaturesV2(mapProxy = true),
            ),
        )
        assertTrue(statusCaps.mapAvailable)
        assertTrue("status api_version=1.0 MUST NOT disable moment before runtime 404", statusCaps.momentSupported)
        assertTrue("status api_version=1.0 MUST NOT disable life_signals before runtime 404", statusCaps.lifeSignalsSupported)

        // F-06: MomentUploadResult decodes BOTH legacy (`pinned`/`pin_id`) AND V2 (`pinned_to_map`/`map_pin_id`)!
        val pcLegacyMoment = json.decodeFromString(
            MomentUploadResult.serializer(),
            """{"moment_id":"mom_1","kind":"photo","delivered_to_chat":true,"pinned":true,"pin_id":"pin_legacy_42"}""",
        )
        assertTrue(pcLegacyMoment.pinnedToMap)
        assertEquals("pin_legacy_42", pcLegacyMoment.mapPinId)

        val v2Moment = json.decodeFromString(
            MomentUploadResult.serializer(),
            """{"moment_id":"mom_2","kind":"photo","delivered_to_chat":true,"pinned_to_map":true,"map_pin_id":"pin_v2_88"}""",
        )
        assertTrue(v2Moment.pinnedToMap)
        assertEquals("pin_v2_88", v2Moment.mapPinId)
    }

    // -------------------------------------------------------------------------
    // 5. P1: Zero-Reload Live Theme Script + Back-Stack Hook + Auth Refreshed Hook
    // -------------------------------------------------------------------------

    @Test
    fun retainedMapWebViewHelper_buildsSafeZeroReloadThemeAndBackScripts() {
        val darkScript = RetainedMapWebViewHelper.buildSetThemeScript(
            isDark = true,
            accentHex = "#4D8B6F",
            accentSoftHex = "#1E3A2F",
            surfaceHex = "javascript:evil()", // rejected by hex regex!
        )
        assertTrue(darkScript.contains("window.__MC_SET_THEME__"))
        assertTrue(darkScript.contains("companion:theme-changed"))
        assertTrue(darkScript.contains("companion:theme-change"))
        assertTrue(darkScript.contains("accent:'#4D8B6F'"))
        assertTrue(darkScript.contains("accentSoft:'#1E3A2F'"))
        assertFalse("Unsafe non-hex color must be stripped", darkScript.contains("javascript:"))

        assertTrue(RetainedMapWebViewHelper.HANDLE_BACK_JS.contains("__MC_HANDLE_BACK__"))
        assertTrue(RetainedMapWebViewHelper.AUTH_REFRESHED_JS.contains("__MC_ON_AUTH_REFRESHED__"))
    }

    // -------------------------------------------------------------------------
    // Test Fakes
    // -------------------------------------------------------------------------

    private class MutableAuthRepoForWave2C(
        baseUrl: String,
        private var token: String,
        private val repairedToken: String,
    ) : AuthRepository {
        val repairCalls = AtomicInteger(0)
        private val _authState = MutableStateFlow(
            AuthState(connectionState = ConnectionState.CONNECTED_V2, baseUrl = baseUrl),
        )
        override val authState: StateFlow<AuthState> = _authState

        fun switchEndpoint(newBaseUrl: String, newToken: String) {
            token = newToken
            _authState.value = _authState.value.copy(baseUrl = newBaseUrl, connectionState = ConnectionState.CONNECTED_V2)
        }

        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("stub")
        override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("stub")
        override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> {
            repairCalls.incrementAndGet()
            token = repairedToken
            return GatewayResult.Success(AuthSessionData(sessionToken = repairedToken, apiVersion = "2.0"))
        }
        override suspend fun getActiveSessionToken(): String = token
        override suspend fun getGatewayBaseUrl(): String = _authState.value.baseUrl
        override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
        override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
        override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
        override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
    }

    private class DynamicUrlCompanionRepoForWave2C(
        private val authRepo: AuthRepository,
    ) : CompanionRepository {
        override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence(mapAvailable = true))
        override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(
            GatewayStatusData(paired = true, map = MapServiceStatus(available = true)),
        )
        override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
        override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
        override suspend fun refreshAll() = GatewayResult.Success(presence.value)
        override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
        override fun startRealtimePush() = Unit
        override fun stopRealtimePush() = Unit
        override fun dismissHandoff() = Unit
        override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Error("stub")
        override suspend fun sendSceneChat(message: String): GatewayResult<String> = GatewayResult.Error("stub")
        override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Error("stub")
        override suspend fun buildAuthenticatedMapUrl(): String = buildAuthenticatedMapUrl(false)
        override suspend fun buildAuthenticatedMapUrl(isDarkTheme: Boolean): String {
            val base = authRepo.getGatewayBaseUrl().trimEnd('/')
            val tok = authRepo.getActiveSessionToken().orEmpty()
            val theme = if (isDarkTheme) "dark" else "light"
            return "$base/map/?token=$tok&embed=android&theme=$theme"
        }
        override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
    }

    private class StubLocationRepoForWave2C : LocationRepository {
        override val latestSnapshot: StateFlow<LocationSnapshot?> = MutableStateFlow(null)
        override val isSharingActive: StateFlow<Boolean> = MutableStateFlow(false)
        override val motionState: StateFlow<String> = MutableStateFlow("stationary")
        override val todayTrail: Flow<List<LocationTrailPoint>> = MutableStateFlow(emptyList())
        override val savedPlaces: Flow<List<SavedPlace>> = MutableStateFlow(emptyList())
        override val todayGeofenceEvents: Flow<List<GeofenceTransitionRecord>> = MutableStateFlow(emptyList())
        override suspend fun startSharing() = Unit
        override suspend fun stopSharing() = Unit
        override suspend fun pauseStealthOneHour() = Unit
        override suspend fun resumeFromStealth() = Unit
        override suspend fun revokeServerLocation() = GatewayResult.Success(true)
        override suspend fun uploadCurrentLocationNow() = GatewayResult.Error("stub")
        override suspend fun sendHeartbeat() = GatewayResult.Error("stub")
        override suspend fun savePlace(place: SavedPlace) = Unit
        override suspend fun deletePlace(id: Long) = Unit
    }

    private class StubPrivacyRepoForWave2C : PrivacySettingsRepository {
        private val flow = MutableStateFlow(PrivacySettings())
        override val settings: Flow<PrivacySettings> = flow
        override suspend fun currentSettings(): PrivacySettings = flow.value
        override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
            flow.value = transform(flow.value)
        }
    }
}
