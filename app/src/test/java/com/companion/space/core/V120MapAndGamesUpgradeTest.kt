package com.companion.space.core

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.CompanionWeather
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DualCityResonanceBadge
import com.companion.space.core.model.ExtensionsCatalogData
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.GeoPoint
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HomeResonanceSelector
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NoOpSystemPermissionChecker
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.GatewayHttpExecutor
import com.companion.space.core.network.MapSceneBundleDecoder
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.core.preferences.GameFeatureGate
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.CompanionRepositoryImpl
import com.companion.space.di.NetworkModule
import com.companion.space.feature.games.GameAudioMuteState
import com.companion.space.feature.games.GameOrientationMode
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GameWebMessage
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.games.StarlightGamesCatalog
import com.companion.space.feature.map.DualCityTileLoader
import com.companion.space.feature.map.MapStageViewModel
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.widget.WidgetStateStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V120MapAndGamesUpgradeTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val noOpHaptics = object : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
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
    // Task 1: Map 4 Linkages (Postcard Widget, Cumulative step_fog, Dual-City Resonance, Travel Coherency)
    // -------------------------------------------------------------------------

    @Test
    fun mapBundleDecoder_decodesCumulativeStepFogWithoutMidnightReset_dualCityResonance_andStoryArc() {
        val executor = GatewayHttpExecutor(OkHttpClient(), json, Dispatchers.IO)
        val decoder = MapSceneBundleDecoder(executor)
        val bundleBody = """
            {
              "status": "ok",
              "data": {
                "snapshot": {
                  "world_id": "vienna_2026",
                  "role_id": "role_piano",
                  "city": "维也纳",
                  "place_name": "金色大厅",
                  "weather": { "label": "小雪", "temperature_c": -2.0, "weather_code": 71 }
                },
                "step_fog": {
                  "cumulative_steps": 16500,
                  "today_steps": 0,
                  "milestones": [
                    { "id": "m1", "title": "中央咖啡馆", "threshold_steps": 3000, "unlocked": true },
                    { "id": "m2", "title": "萨尔茨堡节日大厅", "threshold_steps": 15000, "unlocked": true },
                    { "id": "m3", "title": "巴黎爱乐大厅", "threshold_steps": 25000, "unlocked": false }
                  ]
                },
                "dual_city_resonance": {
                  "active": true,
                  "porch_light_on": true,
                  "primary": { "kind": "co_snow", "icon": "❄️", "badge": "两城共雪 · 隔空赏雪" },
                  "user_city": "上海",
                  "user_weather": { "temperature_c": 16.0, "weather_code": 73, "label": "小雪" }
                },
                "story_arc": {
                  "arc_id": "arc_winter",
                  "title": "冬夜室内乐巡演",
                  "current_chapter_index": 0,
                  "chapters": [
                    { "day_index": 1, "title": "排练厅的雪声", "place_name": "金色大厅", "beat_summary": "慢板调音", "completed": false }
                  ]
                }
              }
            }
        """.trimIndent()

        val result = decoder.decodeMobileBundle(
            raw = GatewayHttpExecutor.RawResponse.Http(code = 200, body = bundleBody),
            baseUrl = "http://192.168.1.10:6322",
            previousCached = null,
        )
        assertTrue("Expected bundle decode success, got $result", result is GatewayResult.Success)
        val scene = (result as GatewayResult.Success).data

        // Cumulative steps survive midnight even when today_steps == 0
        val fog = scene.stepFogProgress
        assertNotNull(fog)
        assertEquals(16_500, fog!!.currentSteps)
        assertTrue(fog.isCumulative)
        assertEquals(0, fog.todaySteps)
        assertEquals(2, fog.unlockedCount)
        assertEquals("巴黎爱乐大厅", fog.nextMilestone?.name)

        // HomeResonanceSelector prefers authoritative cumulative server fog over 0 local steps
        val homeFog = HomeResonanceSelector.resolveTourFogProgress(
            effectiveMapEnabled = true,
            healthConnectEnabled = false,
            mapSceneState = scene,
            localTodaySteps = 0,
        )
        assertEquals(16_500, homeFog?.currentSteps)
        assertTrue(homeFog?.isCumulative == true)

        // Real dual_city_resonance + porch_light_on + story_arc
        assertEquals("co_snow", scene.dualCityResonance?.kind)
        assertTrue(scene.porchLightOn)
        assertEquals("上海", scene.userCity)
        assertEquals(16.0, scene.userWeatherTempC ?: 0.0, 0.01)
        assertEquals("冬夜室内乐巡演", scene.storyArc?.title)

        val weatherBadge = HomeResonanceSelector.resolveWeatherResonance(
            mapSceneState = scene,
            companionWeather = CompanionWeather(weatherCode = 71, temperatureC = -2.0),
        )
        assertEquals("co_snow", weatherBadge?.kind)

        val porchBadge = HomeResonanceSelector.resolveHomecomingBadge(
            mapSceneState = scene,
            localHour = 14,
        )
        assertEquals("homecoming_light", porchBadge?.kind)

        // Structured temp_gap resonance works without keyword guessing when server badge absent
        val tempGapScene = MapSceneState(
            userWeatherTempC = 25.0,
            userWeatherCode = 0,
            userWeatherLabel = "晴",
        )
        val tempGap = HomeResonanceSelector.resolveWeatherResonance(
            mapSceneState = tempGapScene,
            companionWeather = CompanionWeather(weatherCode = 0, temperatureC = 3.0),
        )
        assertEquals("temp_gap", tempGap?.kind)
        assertTrue(tempGap!!.compactText.contains("温差 22°C"))
    }

    @Test
    fun mergePresenceWithMapScene_eliminatesCrossCitySplitBrainDuringTravel() {
        val staleHometownPresence = CompanionPresence(
            roleName = "和纱",
            localCity = "维也纳",
            companionCoords = GeoPoint(48.2082, 16.3738),
            distanceKm = 8100.0,
            weather = CompanionWeather(label = "多云", temperatureC = 6.0, weatherCode = 3),
            room = "维也纳琴房",
            placeName = "金色大厅",
            localTimeDisplay = "09:15",
        )
        val travelingScene = MapSceneState(
            city = "萨尔茨堡",
            companionCoords = GeoPoint(47.8095, 13.0550),
            distanceKm = 8350.0,
            weatherLabel = "小雪",
            weatherTempC = -1.0,
            weatherCode = 71,
            placeName = "萨尔茨堡车站",
            roomName = "",
            timeLabel = "11:40",
            presenceStatus = "commuting",
        )

        val coherent = CompanionRepositoryImpl.mergePresenceWithMapScene(
            raw = staleHometownPresence,
            scene = travelingScene,
        )
        assertEquals("萨尔茨堡", coherent.localCity)
        assertEquals(47.8095, coherent.companionCoords!!.latitude, 1e-4)
        assertEquals(8350.0, coherent.distanceKm!!, 0.1)
        assertEquals("小雪", coherent.weather.label)
        assertEquals(-1.0, coherent.weather.temperatureC!!, 0.01)
        assertEquals("萨尔茨堡车站", coherent.placeName)
        assertEquals("11:40", coherent.localTimeDisplay)
        assertEquals("Stale hometown room must never leak during commute", "", coherent.room)

        // City switch with blank landmark/room must NOT retain old hometown landmark or room
        val arrivedBlankScene = MapSceneState(
            city = "巴黎",
            companionCoords = GeoPoint(48.8566, 2.3522),
            weatherLabel = "微雨",
            weatherTempC = 9.0,
            placeName = "",
            roomName = "",
        )
        val coherentParis = CompanionRepositoryImpl.mergePresenceWithMapScene(staleHometownPresence, arrivedBlankScene)
        assertEquals("巴黎", coherentParis.localCity)
        assertEquals("", coherentParis.placeName)
        assertEquals("", coherentParis.room)
        assertNull("Old hometown distance must clear when city changes without new distance", coherentParis.distanceKm)
    }

    @Test
    fun postcardWidget_fetchesWithEtag304_andPersistsPhotoCityWeatherCaption() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = GatewayApiClient(OkHttpClient(), json)

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"pc-v120\"")
                    .setBody(
                        """
                        {
                          "status": "ok",
                          "data": {
                            "role_name": "和纱",
                            "city": "维也纳",
                            "place_name": "中央咖啡馆",
                            "weather_label": "微雪 -1°C",
                            "porch_light_on": true,
                            "featured": {
                              "postcard_id": "pin_77",
                              "city": "维也纳",
                              "place_name": "中央咖啡馆",
                              "weather_label": "微雪 -1°C",
                              "caption": "窗外飘着细雪，留了半块核桃派给你",
                              "image_url": "/map/api/scene/art/postcard77.jpg"
                            }
                          }
                        }
                        """.trimIndent(),
                    ),
            )
            val first = client.fetchMapPostcardsWidget(baseUrl, "tok_1")
            assertTrue(first is GatewayResult.Success)
            val payload = (first as GatewayResult.Success).data
            assertEquals("\"pc-v120\"", payload.etag)
            assertEquals("中央咖啡馆", payload.placeName)
            assertTrue(payload.porchLightOn)
            assertEquals("pin_77", payload.featuredCard?.pinId)
            val req1 = server.takeRequest()
            assertEquals("/map/api/postcards/widget", req1.path)

            // Subsequent ETag 304 returns cached payload cleanly while sending If-None-Match
            server.enqueue(MockResponse().setResponseCode(304))
            val second = client.fetchMapPostcardsWidget(baseUrl, "tok_1")
            assertTrue(second is GatewayResult.Success)
            assertEquals(payload, (second as GatewayResult.Success).data)
            val req2 = server.takeRequest()
            assertEquals("\"pc-v120\"", req2.getHeader("If-None-Match"))

            val ctx = ApplicationProvider.getApplicationContext<Context>()
            WidgetStateStore.updateLatestPostcard(
                context = ctx,
                caption = payload.featuredCard!!.caption,
                city = payload.city,
                pinId = payload.featuredCard!!.pinId,
                weatherLabel = payload.weatherLabel,
                placeName = payload.placeName,
                porchLightOn = payload.porchLightOn,
                cachedImageLocalPath = "/tmp/widget_postcard_thumb.jpg",
                imageUrl = payload.featuredCard!!.imageUrl,
            )
            val snap = WidgetStateStore.readSnapshot(ctx)
            assertEquals("中央咖啡馆", snap.latestPostcardPlace)
            assertEquals("维也纳", snap.latestPostcardCity)
            assertEquals("微雪 -1°C", snap.latestPostcardWeather)
            assertTrue(snap.latestPostcardPorchLightOn)
            assertEquals("/tmp/widget_postcard_thumb.jpg", snap.latestPostcardImageLocalPath)
        } finally {
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // Task 2: 401 Cookie-First Recovery, 48MiB Offline Disk Cache, data-map-theme Sync
    // -------------------------------------------------------------------------

    @Test
    fun mapStageViewModel_recoverMapAuthOn401_handlesNullCachedBearer_andReSignsCookieBeforeRefresh() = runTest {
        val authState = MutableStateFlow(
            AuthState(
                baseUrl = "http://192.168.1.10:6322",
                pairingId = "pair_1",
                connectionState = ConnectionState.CONNECTED_V2,
            ),
        )
        val authRepo = mockk<AuthRepository>(relaxed = true)
        every { authRepo.authState } returns authState
        coEvery { authRepo.getActiveSessionToken() } returns "bearer_active_v1"

        val companionRepo = mockk<CompanionRepository>(relaxed = true)
        every { companionRepo.presence } returns MutableStateFlow(CompanionPresence())
        every { companionRepo.gatewayStatus } returns MutableStateFlow(null)
        every { companionRepo.mapSceneState } returns MutableStateFlow(null)
        every { companionRepo.mapLiveEvents } returns emptyFlow()
        coEvery { companionRepo.primeMapSessionCookies() } returns listOf(
            "http://192.168.1.10:6322/map/" to "mc_map_sid=fresh_cookie; Path=/map; HttpOnly",
        )
        coEvery { companionRepo.buildAuthenticatedMapUrl(any()) } returns "http://192.168.1.10:6322/map/?embed=android&theme=courtyard"

        val locationRepo = mockk<LocationRepository>(relaxed = true)
        every { locationRepo.latestSnapshot } returns MutableStateFlow(null)
        every { locationRepo.isSharingActive } returns MutableStateFlow(false)
        every { locationRepo.motionState } returns MutableStateFlow("stationary")
        every { locationRepo.todayTrail } returns MutableStateFlow(emptyList())
        every { locationRepo.savedPlaces } returns MutableStateFlow(emptyList())
        every { locationRepo.todayGeofenceEvents } returns MutableStateFlow(emptyList())
        every { locationRepo.liveTelemetry } returns MutableStateFlow(com.companion.space.core.location.LocationLiveTelemetry())

        val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
        every { privacyRepo.settings } returns MutableStateFlow(PrivacySettings(pairingId = "pair_1"))

        val vm = MapStageViewModel(
            companionRepository = companionRepo,
            locationRepository = locationRepo,
            privacySettingsRepository = privacyRepo,
            authRepository = authRepo,
            hapticEngine = noOpHaptics,
            systemPermissionChecker = NoOpSystemPermissionChecker,
            tileLoader = mockk<DualCityTileLoader>(relaxed = true),
        )

        // Stage 1: cachedBearerToken is still null on cold start -> MUST read active token and re-sign cookie WITHOUT rotating refresh token!
        val (url1, cookies1) = vm.recoverMapAuthOn401()
        assertNotNull(url1)
        assertEquals(1, cookies1.size)
        coVerify(exactly = 0) { authRepo.refreshOrRecoverSession(any()) }

        // Stage 2: When cookie re-sign fails first, rotates Refresh Token ONCE then succeeds
        var primeAttempt = 0
        coEvery { companionRepo.primeMapSessionCookies() } answers {
            primeAttempt++
            if (primeAttempt == 1) null else listOf("http://192.168.1.10:6322/map/" to "mc_map_sid=stage2_cookie; Path=/map; HttpOnly")
        }
        coEvery { authRepo.refreshOrRecoverSession(any()) } returns GatewayResult.Success(
            AuthSessionData(sessionToken = "bearer_rotated_v2", refreshToken = "rt_v2"),
        )
        val (url2, cookies2) = vm.recoverMapAuthOn401()
        assertNotNull(url2)
        assertTrue(cookies2.single().second.contains("stage2_cookie"))
        coVerify(exactly = 1) { authRepo.refreshOrRecoverSession("bearer_active_v1") }
    }

    @Test
    fun okHttpDiskCacheAndInterceptor_serveOfflineStaticAssetsAndTiles_andNeverCachePrivateApis() {
        val tempCacheRoot = Files.createTempDirectory("v120_webview_cache").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val origin = SafeWebViewOriginGuard.extractOrigin("$baseUrl/map/")!!
            val cachedClient = NetworkModule.createWebViewCachedOkHttpClient(tempCacheRoot, OkHttpClient())
            assertEquals(NetworkModule.WEBVIEW_HTTP_CACHE_MAX_BYTES, cachedClient.cache?.maxSize())

            val cssBytes = "body { background: #FAF7F2; }".toByteArray()
            val tileBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x01, 0x02, 0x03)
            val gameJsBytes = "window.GameCompanionMobileBridge={setLite:function(){}};".toByteArray()
            val privateApiBytes = """{"secret":"live_state"}""".toByteArray()

            server.enqueue(MockResponse().setResponseCode(200).addHeader("Cache-Control", "public, max-age=3600").addHeader("Content-Type", "text/css").setBody(String(cssBytes)))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("Cache-Control", "public, max-age=3600").addHeader("Content-Type", "image/png").setBody(okio.Buffer().write(tileBytes)))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("Cache-Control", "public, max-age=3600").addHeader("Content-Type", "application/javascript").setBody(String(gameJsBytes)))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("Cache-Control", "public, max-age=3600").addHeader("Content-Type", "application/json").setBody(String(privateApiBytes)))

            val mapInterceptor = SafeWebViewResourceInterceptor(
                okHttpClient = cachedClient,
                bearerTokenProvider = { null },
            )
            val gameAssetsInterceptor = SafeWebViewResourceInterceptor(
                okHttpClient = cachedClient,
                bearerTokenProvider = { null },
                staticAssetsOnly = true,
            )

            // Online warm-up populates the 48 MiB bounded disk cache for static assets/tiles ONLY
            assertEquals(200, mapInterceptor.fetchSameOriginGet(origin, "$baseUrl/map/styles/app.css", "GET")!!.statusCode)
            assertEquals(200, mapInterceptor.fetchSameOriginGet(origin, "$baseUrl/map/tiles/10/512/340.png", "GET")!!.statusCode)
            assertEquals(200, gameAssetsInterceptor.fetchSameOriginGet(origin, "$baseUrl/game-assets/app.js", "GET")!!.statusCode)
            assertEquals(200, mapInterceptor.fetchSameOriginGet(origin, "$baseUrl/map/api/state", "GET")!!.statusCode)

            // Game staticAssetsOnly MUST pass through live room polling (return null)
            assertNull(gameAssetsInterceptor.fetchSameOriginGet(origin, "$baseUrl/api/room/rm1/state", "GET"))
            assertNull(gameAssetsInterceptor.fetchSameOriginGet(origin, "$baseUrl/room/rm1?embed=1", "GET", isForMainFrame = true))

            // Shut down server completely to simulate full offline mode!
            server.shutdown()

            val offlineCss = mapInterceptor.fetchSameOriginGet(origin, "$baseUrl/map/styles/app.css", "GET")!!
            assertEquals("Offline CSS should serve HTTP 200 from disk cache", 200, offlineCss.statusCode)
            assertArrayEquals(cssBytes, offlineCss.bodyBytes)

            val offlineTile = mapInterceptor.fetchSameOriginGet(origin, "$baseUrl/map/tiles/10/512/340.png", "GET")!!
            assertEquals("Offline tile should serve HTTP 200 from disk cache", 200, offlineTile.statusCode)
            assertArrayEquals(tileBytes, offlineTile.bodyBytes)

            val offlineGameJs = gameAssetsInterceptor.fetchSameOriginGet(origin, "$baseUrl/game-assets/app.js", "GET")!!
            assertEquals("Offline /game-assets/ should serve HTTP 200 from disk cache", 200, offlineGameJs.statusCode)
            assertArrayEquals(gameJsBytes, offlineGameJs.bodyBytes)

            val offlinePrivateApi = mapInterceptor.fetchSameOriginGet(origin, "$baseUrl/map/api/state", "GET")!!
            assertEquals("Private dynamic API MUST NEVER be cached offline", 503, offlinePrivateApi.statusCode)
        } finally {
            runCatching { server.shutdown() }
            tempCacheRoot.deleteRecursively()
        }
    }

    @Test
    fun retainedMapWebViewHelper_propagatesDataMapThemeAndExtendedBotanicalThemes() {
        assertEquals("botanical", RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = false, requestedTheme = "botanical"))
        assertEquals("botanical_dark", RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = true, requestedTheme = "botanical_dark"))
        assertTrue(RetainedMapWebViewHelper.isDarkCanonicalTheme("botanical_dark"))
        assertFalse(RetainedMapWebViewHelper.isDarkCanonicalTheme("botanical"))

        val script = RetainedMapWebViewHelper.buildSetThemeScript(
            isDark = false,
            embedTheme = "botanical",
            surfaceAltHex = "#F4EFE6",
            borderHex = "#DDD4C6",
            borderStrongHex = "#C8BCA8",
        )
        assertTrue("Script must propagate data-map-theme", script.contains("r.dataset.mapTheme=m"))
        assertTrue("Script must carry mapTheme in palette payload", script.contains("mapTheme:'botanical'"))
        assertTrue("Script must sync --mc-surface-alt", script.contains("--mc-surface-alt"))
        assertTrue("Script must sync --mc-border", script.contains("--mc-border"))
        assertTrue("Script must sync --mc-border-strong", script.contains("--mc-border-strong"))
        val botanicalUrl = SafeWebViewProxyHelper.withEmbedTheme("http://192.168.1.10:6322/map/?embed=android", "botanical")
        val botanicalDarkUrl = SafeWebViewProxyHelper.withEmbedTheme("http://192.168.1.10:6322/map/?embed=android", "botanical_dark")
        assertTrue("Expected theme=botanical in $botanicalUrl", SafeWebViewProxyHelper.hasExpectedEmbedTheme(botanicalUrl, "botanical"))
        assertTrue("Expected theme=botanical_dark in $botanicalDarkUrl", SafeWebViewProxyHelper.hasExpectedEmbedTheme(botanicalDarkUrl, "botanical_dark"))
    }

    // -------------------------------------------------------------------------
    // Task 3: BotanicalPalette LightWarmAmber WCAG AA Contrast (>= 4.5:1)
    // -------------------------------------------------------------------------

    @Test
    fun lightWarmAmber_meetsStrictWcagAaContrastOnAllLightSurfaces() {
        val light = BotanicalPalette.LightColors
        val onCard = BotanicalPalette.contrastRatio(light.warmLamp, light.frostedCard)
        val onSoft = BotanicalPalette.contrastRatio(light.warmLamp, light.warmLampSoft)
        val onBg = BotanicalPalette.contrastRatio(light.warmLamp, light.background)
        val onSurface = BotanicalPalette.contrastRatio(light.warmLamp, light.surface)

        assertTrue("LightWarmAmber on LightFrostedCard ($onCard) must be >= 4.5", onCard >= 4.5)
        assertTrue("LightWarmAmber on LightWarmAmberSoft ($onSoft) must be >= 4.5", onSoft >= 4.5)
        assertTrue("LightWarmAmber on LightBackground ($onBg) must be >= 4.5", onBg >= 4.5)
        assertTrue("LightWarmAmber on LightSurface ($onSurface) must be >= 4.5", onSurface >= 4.5)
    }

    // -------------------------------------------------------------------------
    // Task 4: Seamless 107-Game Discovery, Fullscreen/Orientation, Hot Lite, AudioFocus, WebMessageCompat
    // -------------------------------------------------------------------------

    @Test
    fun dualProbeDiscovery_detects94RoomPlus13CepGames_andHidesCleanlyWhenUninstalled() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = GatewayApiClient(OkHttpClient(), json)
            val cache = ServerCapabilityCache()
            cache.setActiveServer(baseUrl)

            // 1. Neither games nor CEP extensions installed -> 100% hidden under AUTO
            val emptyStatus = GatewayStatusData(
                paired = true,
                games = GamesStatus(available = false, ready = false, games = emptyList()),
            )
            cache.updateFromStatus(baseUrl, emptyStatus)
            assertFalse(cache.serverGamesAvailable.value)
            assertFalse(cache.dailyChatGamesSupported.value)
            assertFalse(GameFeatureGate.computeEffectiveGamesEnabled(GameFeatureMode.AUTO, cache.serverGamesAvailable.value))

            // 2. Dual-probe GET /extensions discovers all 13 game_companion CEP actions (mobile_gateway.py native format)
            val actionsJson = StarlightGamesCatalog.dailyChatGames.joinToString(",") { "\"${it.cepAction}\"" }
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"ok":true,"data":{"cep_version":"1","actions":{"game_companion":[$actionsJson]}}}""",
                ),
            )
            val extRes = client.fetchExtensions(baseUrl, "tok_ext")
            assertTrue("Expected Success from /extensions, got $extRes", extRes is GatewayResult.Success)
            val catalog = (extRes as GatewayResult.Success).data
            assertNotNull(catalog)
            cache.updateFromExtensions(baseUrl, catalog)
            assertTrue(cache.extensionsProbed.value)
            assertTrue(cache.dailyChatGamesSupported.value)
            assertEquals(13, cache.gameCompanionCepActions.value.size)
            assertTrue("Games gate activates cleanly when CEP games discovered", cache.serverGamesAvailable.value)

            // 3. Inline extensions object & array formats in /status are also decoded cleanly
            val statusWithInlineExt = json.decodeFromString(
                GatewayStatusData.serializer(),
                """
                {
                  "paired": true,
                  "games": { "available": true, "ready": true, "games": [{ "game_type": "gomoku", "label": "五子棋", "enabled": true }] },
                  "extensions": { "actions": { "game_companion": ["daily_fortune.draw", "fate_dice.roll"] } }
                }
                """.trimIndent(),
            )
            val inlineActions = statusWithInlineExt.extensions!!.extractActionsForNamespace("game_companion")
            assertEquals(setOf("daily_fortune.draw", "fate_dice.roll"), inlineActions)

            val listCatalog = json.decodeFromString(
                ExtensionsCatalogData.serializer(),
                """{"extensions":[{"namespace":"game_companion","actions":["daily_fortune.draw","taboo_trap.status"]}]}""",
            )
            assertEquals(setOf("daily_fortune.draw", "taboo_trap.status"), listCatalog.extractActionsForNamespace("game_companion"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun gamesViewModel_hidesDailyCardsWhenUninstalled_andNeverFabricatesFallbackOn404() = runTest {
        val companionRepo = mockk<CompanionRepository>(relaxed = true)
        val gatewayFlow = MutableStateFlow<GatewayStatusData?>(
            GatewayStatusData(
                paired = true,
                games = GamesStatus(available = false, ready = false, games = emptyList()),
            ),
        )
        val cepFlow = MutableStateFlow<Set<String>>(emptySet())
        val extProbedFlow = MutableStateFlow(true)
        every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "和纱"))
        every { companionRepo.gatewayStatus } returns gatewayFlow
        every { companionRepo.availableGameCatalog } returns MutableStateFlow(emptyList())
        every { companionRepo.serverGamesAvailable } returns MutableStateFlow(false)
        every { companionRepo.gameCompanionCepActions } returns cepFlow
        every { companionRepo.extensionsProbed } returns extProbedFlow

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
        val job = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Uninstalled game_companion -> ZERO room games, ZERO daily chat cards
        assertFalse(vm.uiState.value.isGamesServiceReady)
        assertTrue(vm.uiState.value.games.isEmpty())
        assertTrue(vm.uiState.value.dailyChatGames.isEmpty())

        // Now backend has game_companion rooms installed (without CEP actions) -> 404 yields honest notice, NEVER fake local fallback!
        gatewayFlow.value = GatewayStatusData(
            paired = true,
            games = GamesStatus(
                available = true,
                ready = true,
                games = listOf(GameDescriptor(gameType = "gomoku", label = "五子棋", enabled = true)),
            ),
        )
        coEvery {
            companionRepo.invokeExtensionAction("game_companion", any(), any())
        } returns GatewayResult.Error(message = "Not Found", httpCode = 404, errorCode = "extension_action_unsupported")

        advanceUntilIdle()
        assertEquals(13, vm.uiState.value.dailyChatGames.size)

        val fortuneSpec = StarlightGamesCatalog.dailyChatGames.first { it.id == "daily_fortune" }
        vm.triggerDailyChatGame(fortuneSpec)
        advanceUntilIdle()

        val card = vm.uiState.value.dailyChatGames.first { it.spec.id == "daily_fortune" }
        assertFalse(card.isLiveServerResult)
        assertTrue("404 must surface honest unavailable notice instead of fake fortune", card.isServerUnavailableNotice)
        assertEquals("聊天可玩", card.resultBadge)
        assertTrue(
            "Honest unavailable notice must guide user to chat play on 404",
            card.resultBody.contains("聊天") && card.resultBody.contains(fortuneSpec.title),
        )
        job.cancel()
    }

    @Test
    fun gameRoomBridge_orientationAudioFocusHotLiteVisibilityWebMessageAndStaticAssetsWork() {
        // 1. Orientation cycle & wide-board recommendations
        assertEquals(GameOrientationMode.LANDSCAPE, GameOrientationMode.AUTO.next())
        assertEquals(GameOrientationMode.PORTRAIT, GameOrientationMode.LANDSCAPE.next())
        assertEquals(GameOrientationMode.AUTO, GameOrientationMode.PORTRAIT.next())
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, GameOrientationMode.LANDSCAPE.activityOrientation)
        assertTrue(GameRoomBridge.isWideBoardRecommended("chess"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("go"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("mahjong"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("tetris_vs"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("air_hockey"))
        assertTrue(GameRoomBridge.isWideBoardRecommended("carcassonne"))
        assertFalse(GameRoomBridge.isWideBoardRecommended("dice"))

        // 2. AudioFocus + mute reducer
        assertFalse(GameAudioMuteState.resolveEffectiveMuted(userMuted = false, focusSuppressed = false, isBackgrounded = false))
        assertTrue(GameAudioMuteState.resolveEffectiveMuted(userMuted = true, focusSuppressed = false, isBackgrounded = false))
        assertTrue(GameAudioMuteState.resolveEffectiveMuted(userMuted = false, focusSuppressed = true, isBackgrounded = false))
        assertTrue(GameAudioMuteState.resolveEffectiveMuted(userMuted = false, focusSuppressed = false, isBackgrounded = true))

        // 3. Hot lite switch, WebAudio mute bridge, lifecycle visibility pause scripts
        val hotLiteOn = GameRoomBridge.buildHotSetLiteScript(true)
        assertTrue(hotLiteOn.contains("GameCompanionMobileBridge.setLite"))
        assertTrue(hotLiteOn.contains("gc:lite-ui"))

        val muteOn = GameRoomBridge.buildSetAudioMutedScript(true)
        assertTrue(muteOn.contains("GameCompanionMobileBridge.setMuted"))
        assertTrue(muteOn.contains("gc:audio-mute"))
        assertTrue(muteOn.contains("__gcTrackedAudioContexts"))

        val pauseJs = GameRoomBridge.buildVisibilityScript(visible = false)
        assertTrue(pauseJs.contains("gc:visibility"))
        assertTrue(pauseJs.contains("setVisibility"))
        assertTrue(pauseJs.contains("visibilitychange"))

        // 4. WebMessageCompat parser (`gc:finished`, `gc:haptic`, `gc:chat-preview`) & shim
        assertEquals("CompanionWebMessage", GameRoomBridge.WEB_MESSAGE_CHANNEL_NAME)
        assertTrue(GameRoomBridge.TOP_FRAME_WEB_MESSAGE_SHIM_JS.contains("window!==window.top"))
        assertTrue(GameRoomBridge.TOP_FRAME_WEB_MESSAGE_SHIM_JS.contains("CompanionWebMessage"))
        assertTrue(GameRoomBridge.TOP_FRAME_WEB_MESSAGE_SHIM_JS.contains("__gcTrackedAudioContexts"))

        val finished = GameRoomBridge.parseGameWebMessage("""{"type":"gc:finished","outcome":"win","summary":"险胜一子"}""")
        assertEquals(GameWebMessage.Finished("win", "险胜一子"), finished)

        val hapticScore = GameRoomBridge.parseGameWebMessage("""{"type":"gc:haptic","style":"score"}""")
        assertEquals(GameWebMessage.Haptic(HapticEmotion.MOMENT_SENT), hapticScore)

        val hapticCelebration = GameRoomBridge.parseGameWebMessage("""{"type":"gc:haptic","style":"celebration"}""")
        assertEquals(GameWebMessage.Haptic(HapticEmotion.MOMENT_SENT), hapticCelebration)

        val hapticLight = GameRoomBridge.parseGameWebMessage("""{"type":"gc:haptic","style":"light"}""")
        assertEquals(GameWebMessage.Haptic(HapticEmotion.TAB_TICK), hapticLight)

        val hapticMedium = GameRoomBridge.parseGameWebMessage("""{"type":"gc:haptic","style":"medium"}""")
        assertEquals(GameWebMessage.Haptic(HapticEmotion.COMPANION_REPLY), hapticMedium)

        val hapticAlert = GameRoomBridge.parseGameWebMessage("""{"type":"gc:haptic","style":"bomb"}""")
        assertEquals(GameWebMessage.Haptic(HapticEmotion.GENTLE_ALERT), hapticAlert)

        val chatPreview = GameRoomBridge.parseGameWebMessage("""{"type":"gc:chat-preview","sender":"和纱","text":"这步下得漂亮！"}""")
        assertEquals(GameWebMessage.ChatPreview("和纱", "这步下得漂亮！"), chatPreview)

        assertNull(GameRoomBridge.parseGameWebMessage("""{"type":"unknown"}"""))

        // 5. Static /game-assets/ classification
        assertTrue(SafeWebViewProxyHelper.isStaticGameAssetUrl("http://192.168.1.10:6322/game-assets/v5.css?v=2"))
        assertTrue(SafeWebViewProxyHelper.isStaticGameAssetUrl("http://192.168.1.10:6322/game-proxy/assets/app.js"))
        assertFalse(SafeWebViewProxyHelper.isStaticGameAssetUrl("http://192.168.1.10:6322/api/room/r1/state"))
        assertFalse(SafeWebViewProxyHelper.isStaticGameAssetUrl("http://192.168.1.10:6322/room/r1?embed=1"))
    }
}
