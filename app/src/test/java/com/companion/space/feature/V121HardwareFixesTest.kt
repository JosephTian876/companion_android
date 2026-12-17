package com.companion.space.feature

import com.companion.space.core.location.ReverseGeocodeResult
import com.companion.space.core.location.ThreeTierReverseGeocoder
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.SystemPermissionSnapshot
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.network.GatewayImageAuthInterceptor
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.DiagnosticsRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.feature.games.GameCatalogItem
import com.companion.space.feature.games.GameMatchResultDeduplicator
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.map.DualCityTileMapMath
import com.companion.space.feature.map.IndoorFloorplanModels
import com.companion.space.feature.map.LatLngPoint
import com.companion.space.feature.map.resolveDualCityHeaderState
import com.companion.space.feature.map.resolveUserLocationDisplayState
import com.companion.space.feature.settings.SettingsPermissionCopy
import com.companion.space.feature.settings.SettingsViewModel
import com.companion.space.ui.components.SafeWebViewOriginGuard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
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
import java.util.Base64

class V121HardwareFixesTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 1. Paired-vs-Unpaired Header + Single Source of Truth on Location Sharing (ZERO contradictions!)
    @Test
    fun dualCityHeaderAndLocationStatus_neverShowContradictoryUnpairedOrOffCopy() {
        // Unpaired -> 配对后开启
        val unpaired = resolveDualCityHeaderState(
            isPaired = false,
            roleName = "林晚",
            userCity = "",
            companionCity = "",
            distanceKm = null,
            companionWeatherLabel = "",
            companionTempC = null,
            companionCoords = null,
        )
        assertEquals("陪伴地图 · 配对后开启", unpaired.title)
        assertEquals("未配对", unpaired.badgeText)

        // Paired but syncing -> NEVER "配对后开启" or "等待连接" or "配对后自动同步"!
        val pairedSyncing = resolveDualCityHeaderState(
            isPaired = true,
            roleName = "林晚",
            userCity = "",
            companionCity = "",
            distanceKm = null,
            companionWeatherLabel = "",
            companionTempC = null,
            companionCoords = null,
        )
        assertEquals("陪伴地图 · 同步中", pairedSyncing.title)
        assertEquals("已连接", pairedSyncing.badgeText)
        assertTrue(pairedSyncing.showRefreshAction)
        assertFalse(pairedSyncing.title.contains("配对后开启"))
        assertFalse(pairedSyncing.badgeText.contains("等待连接"))
        assertFalse(pairedSyncing.companionStatusText.contains("配对后"))

        // Paired with coordinates in different real cities -> "双城相伴" + "<userCity> ↔ <companionCity>" + distance pill
        val pairedLive = resolveDualCityHeaderState(
            isPaired = true,
            roleName = "林晚",
            userCity = "上海",
            companionCity = "苏黎世",
            distanceKm = 9012.4,
            companionWeatherLabel = "多云",
            companionTempC = 14.0,
            companionCoords = LatLngPoint(47.3769, 8.5417),
        )
        assertEquals("双城相伴", pairedLive.title)
        assertEquals("上海 ↔ 苏黎世 · 9,012 km", pairedLive.subtitle)
        assertEquals("9,012 km", pairedLive.badgeText)
        assertEquals("多云 14°C", pairedLive.companionStatusText)

        // Location sharing ON + missing permission -> clickable permission CTA
        val needPerm = resolveUserLocationDisplayState(
            locationSharingEnabled = true,
            isStealthActive = false,
            hasLocationPermission = false,
            snapshot = null,
        )
        assertEquals("需要定位权限（点此授权）", needPerm.text)
        assertTrue(needPerm.needsPermissionAction)

        // Location sharing ON + granted + awaiting first fix -> NEVER "未开启位置共享"!
        val awaiting = resolveUserLocationDisplayState(
            locationSharingEnabled = true,
            isStealthActive = false,
            hasLocationPermission = true,
            snapshot = null,
        )
        assertEquals("正在获取当前位置…", awaiting.text)
        assertFalse(awaiting.text.contains("未开启位置共享"))

        // Existing trail point with legacy "等待地理解析" -> sanitized to clean coordinate fallback!
        val legacyTrailPt = LocationTrailPoint(
            id = 1L,
            latitude = 31.2304,
            longitude = 121.4737,
            coordSystem = "gcj02",
            provider = "gps",
            accuracyMeters = 12f,
            addressLabel = "已共享位置（等待地理解析）",
            motionState = "stationary",
            recordedAtMs = 1_700_000_000_000L,
        )
        val oldTrailWhileOff = resolveUserLocationDisplayState(false, false, true, null, legacyTrailPt)
        assertEquals("未开启位置共享", oldTrailWhileOff.text)
        val oldTrailAfterRevoke = resolveUserLocationDisplayState(true, false, false, null, legacyTrailPt)
        assertTrue(oldTrailAfterRevoke.needsPermissionAction)
        val hiddenCity = resolveDualCityHeaderState(true, "林晚", "", "湖畔", null, "", null, null)
        assertEquals("距离未知", hiddenCity.badgeText)
        assertEquals("伙伴位置", hiddenCity.title)
        val fromTrail = resolveUserLocationDisplayState(
            locationSharingEnabled = true,
            isStealthActive = false,
            hasLocationPermission = true,
            snapshot = null,
            latestTrailPoint = legacyTrailPt,
        )
        assertFalse(fromTrail.text.contains("等待地理解析"))
        assertFalse(fromTrail.text.contains("未开启位置共享"))
        assertTrue(fromTrail.text.contains("31.23°N, 121.47°E"))
        assertEquals(ThreeTierReverseGeocoder.UNRESOLVED_FALLBACK_SUBTITLE, fromTrail.subtitle)
    }

    // 2. Dynamic Granted State on ON_RESUME for ALL Permission Buttons + Immediate Sync
    @Test
    fun settingsViewModel_refreshesOsPermissionsOnResumeAndTriggersImmediateLocationSync() = runTest(testDispatcher) {
        val permChecker = MutableFakePermissionChecker(SystemPermissionSnapshot())
        val settingsRepo = InMemorySettingsRepository()
        val locationRepo = TrackingLocationRepository(settingsRepo)

        val vm = SettingsViewModel(
            privacySettingsRepository = settingsRepo,
            authRepository = DummyAuthRepo(),
            companionRepository = DummyCompanionRepo(),
            locationRepository = locationRepo,
            healthTelemetryRepository = DummyHealthRepo(),
            diagnosticsRepository = DummyDiagnosticsRepo(),
            hapticEngine = NoOpHaptics(),
            liveUpdatesController = NoOpLiveUpdates(),
            systemPermissionChecker = permChecker,
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        // Initial: all ungranted
        assertEquals("开启应用状态权限", SettingsPermissionCopy.usageAccessLabel(vm.uiState.value.permissions.hasUsageAccessPermission))
        assertEquals("开启媒体读取权限", SettingsPermissionCopy.notificationListenerLabel(vm.uiState.value.permissions.hasNotificationListenerPermission))
        assertEquals("授权连接", SettingsPermissionCopy.healthConnectLabel(vm.uiState.value.permissions.hasHealthConnectPermission))
        assertEquals("需要定位权限（点此授权）", SettingsPermissionCopy.locationLabel(vm.uiState.value.permissions.hasLocationPermission))

        // Simulate user granting permissions in Android System Settings and returning (ON_RESUME)
        permChecker.current = SystemPermissionSnapshot(
            hasUsageAccessPermission = true,
            hasNotificationListenerPermission = true,
            hasHealthConnectPermission = true,
            hasLocationPermission = true,
            hasBackgroundLocationPermission = true,
            isIgnoringBatteryOptimizations = true,
            hasNotificationPermission = true,
        )
        vm.refreshSystemPermissions()

        assertEquals("✓ 已开启应用状态权限", SettingsPermissionCopy.usageAccessLabel(vm.uiState.value.permissions.hasUsageAccessPermission))
        assertEquals("✓ 已开启媒体读取权限", SettingsPermissionCopy.notificationListenerLabel(vm.uiState.value.permissions.hasNotificationListenerPermission))
        assertEquals("✓ 已授权健康连接", SettingsPermissionCopy.healthConnectLabel(vm.uiState.value.permissions.hasHealthConnectPermission))
        assertEquals("✓ 已开启定位权限", SettingsPermissionCopy.locationLabel(vm.uiState.value.permissions.hasLocationPermission))

        // Switching to CONTINUOUS_BACKGROUND with permission immediately triggers location sync!
        vm.setLocationShareMode(LocationShareMode.CONTINUOUS_BACKGROUND)
        assertTrue(vm.uiState.value.settings.locationSharingEnabled)
        assertEquals(LocationShareMode.CONTINUOUS_BACKGROUND, vm.uiState.value.settings.locationShareMode)
        assertEquals(1, locationRepo.immediateSyncCount)
        settingsRepo.update { it.copy(locationPausedUntilEpochMs = Long.MAX_VALUE) }
        vm.onLocationPermissionResult(granted = true, pendingMode = null)
        vm.onLocationPermissionResult(granted = false, pendingMode = LocationShareMode.FOREGROUND_ONLY)
        assertEquals(1, locationRepo.immediateSyncCount)
        assertEquals(Long.MAX_VALUE, settingsRepo.currentSettings().locationPausedUntilEpochMs)
        val ambiguous = PrivacySettings(locationSharingEnabled = true)
        assertFalse(ambiguous.allowsBackgroundLocationWork())
        assertFalse(ambiguous.allowsLocationUpdate(visible = true, manual = false))
        assertTrue(ambiguous.allowsLocationUpdate(visible = true, manual = true))
        assertFalse(settingsRepo.currentSettings().allowsLocationUpdate(visible = true, manual = true))

        job.cancel()
    }

    // 3. SafeWebView /map/ Normalization, Authenticated Same-Origin Interceptor & Stylesheet Sanity
    @Test
    fun safeWebViewProxyHelperAndInterceptor_normalizeSlashInjectSameOriginBearerAndDetectUnstyledHtml() {
        assertEquals(
            "http://192.168.1.10:6322/map/?token=abc",
            SafeWebViewProxyHelper.normalizeMapProxyUrl("http://192.168.1.10:6322/map?token=abc"),
        )
        assertEquals(
            "http://192.168.1.10:6322/map/",
            SafeWebViewProxyHelper.normalizeMapProxyUrl("http://192.168.1.10:6322/map"),
        )
        assertEquals("text/css", SafeWebViewProxyHelper.resolveMimeAndEncoding("http://x/map/styles/app.css", "text/css; charset=utf-8").mimeType)
        assertEquals("utf-8", SafeWebViewProxyHelper.resolveMimeAndEncoding("http://x/map/styles/app.css", "text/css; charset=utf-8").encoding)
        assertEquals("application/javascript", SafeWebViewProxyHelper.resolveMimeAndEncoding("http://x/map/js/main.js", "text/plain").mimeType)

        // Unstyled HTML sanity check (2 <link rel=stylesheet> declared, 0 loaded -> broken!)
        assertTrue(SafeWebViewProxyHelper.isPageUnstyledOrBroken("\"2,0,340\"", criticalAssetFailed = false))
        assertTrue(SafeWebViewProxyHelper.isPageUnstyledOrBroken("\"2,2,340\"", criticalAssetFailed = true))
        assertFalse(SafeWebViewProxyHelper.isPageUnstyledOrBroken("\"2,2,340\"", criticalAssetFailed = false))

        // Live MockWebServer verification of same-origin Bearer auth + non-cacheable 401 handling
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/map/").toString()
            val trustedOrigin = SafeWebViewOriginGuard.extractOrigin(baseUrl)
            val interceptor = SafeWebViewResourceInterceptor(
                okHttpClient = OkHttpClient(),
                bearerTokenProvider = { "secret_bearer_tok" },
            )

            // Same-origin CSS receives Bearer token
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/css; charset=utf-8")
                    .setBody("body { background: #F6F8F5; }"),
            )
            val cssUrl = server.url("/map/styles/main.css").toString()
            val cssRes = interceptor.fetchSameOriginGet(trustedOrigin, cssUrl, "GET")
            assertNotNull(cssRes)
            assertEquals(200, cssRes!!.statusCode)
            assertEquals("text/css", cssRes.mimeType)
            assertFalse(cssRes.isError)
            assertEquals("Bearer secret_bearer_tok", server.takeRequest().getHeader("Authorization"))

            // Cross-origin request is NOT intercepted (zero token leakage!)
            assertNull(interceptor.fetchSameOriginGet(trustedOrigin, "https://third-party.example/a.css", "GET"))

            // 401 on critical stylesheet marks error + sets Cache-Control: no-store
            server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
            val failRes = interceptor.fetchSameOriginGet(trustedOrigin, cssUrl, "GET")
            assertNotNull(failRes)
            assertTrue(failRes!!.isCriticalAsset)
            assertTrue(failRes.isError)
            assertTrue(failRes.headers["Cache-Control"].orEmpty().contains("no-store"))
        } finally {
            server.shutdown()
        }
    }

    // 4. 3-Tier Reverse Geocoder + ~100m Grid Cache + Zero "等待地理解析"
    @Test
    fun threeTierReverseGeocoder_cascadesTiersCachesBy100mGridAndNeverEmitsJargon() = runTest(testDispatcher) {
        var t1Calls = 0
        var t2Calls = 0
        var t3Calls = 0
        val geocoder = ThreeTierReverseGeocoder(
            tier1GatewayLookup = { _, _, _, _ ->
                t1Calls++
                null
            },
            tier2AndroidLookup = { _, _ ->
                t2Calls++
                null
            },
            tier3NominatimLookup = { _, _ ->
                t3Calls++
                ReverseGeocodeResult(displayLabel = "上海市 · 徐汇区衡山路", city = "上海市", district = "徐汇区", street = "衡山路", tier = 3)
            },
            ioDispatcher = testDispatcher,
        )

        val local = geocoder.resolve(31.2010, 121.4450)
        assertEquals(0, local.tier)
        assertEquals(0, t2Calls)
        assertEquals(0, t3Calls)
        val first = geocoder.resolve(31.2010, 121.4450, gatewayBaseUrl = "http://192.168.1.10:6322", allowExternal = true)
        assertEquals("上海市 · 徐汇区衡山路", first.displayLabel)
        assertEquals(3, first.tier)
        assertEquals(1, t1Calls)
        assertEquals(1, t2Calls)
        assertEquals(1, t3Calls)

        // Nearby point within same ~100m grid cell hits memory cache (ZERO extra lookups!)
        val cached = geocoder.resolve(31.2011, 121.4451, gatewayBaseUrl = "http://192.168.1.10:6322", allowExternal = true)
        assertEquals(first.displayLabel, cached.displayLabel)
        assertEquals(1, t3Calls)

        // Offline fallback with saved place -> "在<place>附近", without saved place -> clean coordinates (ZERO "等待地理解析"!)
        val offlineGeocoder = ThreeTierReverseGeocoder(
            tier1GatewayLookup = { _, _, _, _ -> null },
            tier2AndroidLookup = { _, _ -> null },
            tier3NominatimLookup = { _, _ -> null },
            ioDispatcher = testDispatcher,
        )
        val cafe = SavedPlace(1L, "街角咖啡馆", "custom", 30.2500, 120.1500, 150f)
        val nearPlace = offlineGeocoder.resolve(30.2501, 120.1501, savedPlaces = listOf(cafe))
        assertEquals("在街角咖啡馆附近", nearPlace.displayLabel)

        val farOffline = offlineGeocoder.resolve(31.2304, 121.4737)
        assertEquals("已共享当前位置 · 31.23°N, 121.47°E", farOffline.displayLabel)
        assertFalse(farOffline.displayLabel.contains("等待地理解析"))

        val snap = LocationSnapshot(available = true, latitude = 31.2304, longitude = 121.4737)
        assertFalse(snap.resolvedPreview.contains("等待地理解析"))
    }

    // 5. Web Mercator Tile Math & Geodesic Arc + Universal Indoor Floorplan
    @Test
    fun dualCityTileMapMathAndIndoorFloorplan_projectAccuratelyAndFrameBothCities() {
        val shanghai = LatLngPoint(31.2304, 121.4737)
        val zurich = LatLngPoint(47.3769, 8.5417)

        // Mercator pixel round-trip accuracy
        val (px, py) = DualCityTileMapMath.latLngToWorldPixel(shanghai.latitude, shanghai.longitude, 10.0)
        val roundTrip = DualCityTileMapMath.worldPixelToLatLng(px, py, 10.0)
        assertEquals(shanghai.latitude, roundTrip.latitude, 1e-4)
        assertEquals(shanghai.longitude, roundTrip.longitude, 1e-4)

        // Framing camera keeps both pins inside viewport
        val cam = DualCityTileMapMath.computeFramingCamera(shanghai, zurich, 900f, 540f)
        assertTrue("Expected dual-city zoom in [1.0, 12.5], got ${cam.zoom}", cam.zoom in 1.0..12.5)
        val (ux, uy) = DualCityTileMapMath.projectToScreen(shanghai, cam, 900f, 540f)
        val (cx, cy) = DualCityTileMapMath.projectToScreen(zurich, cam, 900f, 540f)
        assertTrue("User pin x ($ux) must fit inside viewport", ux in 0f..900f)
        assertTrue("User pin y ($uy) must fit inside viewport", uy in 0f..540f)
        assertTrue("Companion pin x ($cx) must fit inside viewport", cx in 0f..900f)
        assertTrue("Companion pin y ($cy) must fit inside viewport", cy in 0f..540f)

        // Visible tiles non-empty and valid indices
        val tiles = DualCityTileMapMath.computeVisibleTiles(cam, 900f, 540f)
        assertTrue(tiles.isNotEmpty())
        tiles.forEach { t ->
            val maxIdx = 1 shl t.z
            assertTrue(t.x in 0 until maxIdx)
            assertTrue(t.y in 0 until maxIdx)
        }

        // Geodesic arc endpoints match
        val arc = DualCityTileMapMath.sampleGeodesicArc(shanghai, zurich, steps = 20)
        assertEquals(21, arc.size)
        assertEquals(shanghai.latitude, arc.first().latitude, 1e-3)
        assertEquals(zurich.latitude, arc.last().latitude, 1e-3)

        // Zero-API-key, non-Carto proxy-first tile candidate list when paired
        val urls = DualCityTileMapMath.buildCandidateTileUrls(3, 4, 2, "http://192.168.1.10:6322", isDarkTheme = false, allowExternal = true)
        assertEquals("http://192.168.1.10:6322/map/api/tiles/osm/3/4/2", urls.first())
        assertTrue(urls.any { it.contains("server.arcgisonline.com") })
        assertTrue(urls.none { it.contains("carto", ignoreCase = true) })

        // Universal indoor apartment floorplan hit-test & companion room match
        val apt = IndoorFloorplanModels.defaultCozyApartment()
        assertEquals(5, apt.rooms.size)
        assertEquals("书房", IndoorFloorplanModels.resolveCompanionRoom(apt.rooms, "书房")?.name)
        assertNull(IndoorFloorplanModels.resolveCompanionRoom(apt.rooms, "书房", "missing-room"))
        assertNull(IndoorFloorplanModels.resolveCompanionRoom(apt.rooms, ""))
        assertEquals("客厅", IndoorFloorplanModels.hitTestRoom(apt.rooms, 0.25f, 0.25f)?.name)
    }

    // 6. Real Companion Avatar Auto-Sync & Gateway-Scoped Coil Auth
    @Test
    fun companionAvatarSyncerAndImageAuthInterceptor_resolveRelativeDecodeDataUrlAndScopeToken() {
        assertEquals(
            "http://192.168.1.10:6322/avatar",
            CompanionAvatarSyncer.resolveAvatarUrl("http://192.168.1.10:6322/", "/avatar"),
        )
        assertEquals(
            "http://192.168.1.10:6322/map/api/avatar/image",
            CompanionAvatarSyncer.resolveAvatarUrl("http://192.168.1.10:6322", "map/api/avatar/image"),
        )
        val rawBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val b64 = Base64.getEncoder().encodeToString(rawBytes)
        val decoded = CompanionAvatarSyncer.decodeDataUrlBytes("data:image/png;base64,$b64")
        assertArrayEquals(rawBytes, decoded)

        val personaAvatar = CompanionAvatarSyncer.extractPersonaAvatarField(
            Json { ignoreUnknownKeys = true },
            """{"ok":true,"data":{"bot_name":"林晚","avatar_url":"/persona/avatar"}}""",
        )
        assertEquals("/persona/avatar", personaAvatar)

        // GatewayImageAuthInterceptor attaches token ONLY to matching gateway origin!
        val gatewayServer = MockWebServer()
        val thirdPartyServer = MockWebServer()
        gatewayServer.start()
        thirdPartyServer.start()
        try {
            val gwBase = gatewayServer.url("/").toString().trimEnd('/')
            val client = OkHttpClient.Builder()
                .addInterceptor(
                    GatewayImageAuthInterceptor(
                        gatewayBaseUrlProvider = { gwBase },
                        bearerTokenProvider = { "gw_tok_999" },
                    ),
                )
                .build()

            gatewayServer.enqueue(MockResponse().setResponseCode(200).setBody("img"))
            client.newCall(Request.Builder().url(gatewayServer.url("/avatar")).build()).execute().close()
            assertEquals("Bearer gw_tok_999", gatewayServer.takeRequest().getHeader("Authorization"))

            thirdPartyServer.enqueue(MockResponse().setResponseCode(200).setBody("ext"))
            client.newCall(Request.Builder().url(thirdPartyServer.url("/tile.png")).build()).execute().close()
            assertNull("Bearer token MUST NEVER leak to third-party host!", thirdPartyServer.takeRequest().getHeader("Authorization"))
        } finally {
            gatewayServer.shutdown()
            thirdPartyServer.shutdown()
        }
    }

    // 7. Cancellable Game Room Creation + Theme URL + Auto Match-Result Dedup & Rematch
    @Test
    fun gamesViewModelAndBridge_supportCancellationThemeParamsAutoScoreDedupAndRematch() = runTest(testDispatcher) {
        val hangGate = CompletableDeferred<GatewayResult<RoomCreateResult>>()
        val togetherRepo = ControllableGamesTogetherRepo(hangGate)
        val vm = GamesViewModel(
            companionRepository = DummyCompanionRepo(),
            togetherRepository = togetherRepo,
            privacySettingsRepository = InMemorySettingsRepository(),
            hapticEngine = NoOpHaptics(),
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        val turtleSoup = GameCatalogItem("turtle_soup", "海龟汤", "情境推理，还原真相", "🥣", null, true)
        val gomoku = GameCatalogItem("gomoku", "五子棋", "木纹棋盘，默契对弈", "⚫", null, true)

        // 1. Launch slow game -> tapping another game surfaces helpful busy hint (NOT silent lockout!)
        vm.launchGame(turtleSoup)
        assertEquals("turtle_soup", vm.uiState.value.launchingGameType)
        vm.launchGame(gomoku)
        assertTrue(vm.uiState.value.busyHintMessage.orEmpty().contains("取消"))

        // 2. Cancelling immediately unblocks UI and allows launching another game!
        vm.cancelGameLaunch()
        assertNull(vm.uiState.value.launchingGameType)
        assertNull(vm.uiState.value.busyHintMessage)

        togetherRepo.nextImmediateResult = GatewayResult.Success(RoomCreateResult("http://192.168.1.10:6322/native/room_abc", "gomoku"))
        vm.launchGame(gomoku)
        assertEquals("http://192.168.1.10:6322/native/room_abc", vm.uiState.value.pendingLaunch?.roomUrl)

        // 3. Error surfaces clear Chinese diagnostic + enables retry
        togetherRepo.nextImmediateResult = GatewayResult.Error("V2 游戏模块未启用")
        vm.consumePendingLaunch()
        vm.launchGame(turtleSoup)
        assertEquals("V2 游戏模块未启用", vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.canRetryLastFailed)

        // 4. Compact score pill has no orphan "局" character and never truncates score digits
        assertEquals("我 2 胜 · 林晚 1 胜", GameRoomBridge.formatCompactScorePill(2, "林晚", 1))

        // 5. Themed Game Room URL preserves params and appends theme/embed/partner
        val themedLight = GameRoomBridge.buildThemedGameRoomUrl("http://192.168.1.10:6322/native/r1?foo=1", isDark = false, partnerName = "林晚")
        assertTrue(themedLight.contains("theme=light"))
        assertTrue(themedLight.contains("embed=1"))
        assertTrue(themedLight.contains("foo=1"))
        assertTrue(themedLight.contains("partner="))
        assertEquals("r1", GameRoomBridge.extractRoomId(themedLight))

        // 6. Automatic match result deduplicates strictly per roomId (ZERO double-counting!)
        assertEquals("win", vm.recordAutomaticMatchResult("room_abc", "gomoku", "五子棋", "user"))
        assertNull("Duplicate event for same roomId MUST be ignored", vm.recordAutomaticMatchResult("room_abc", "gomoku", "五子棋", "你赢了"))
        assertNull(vm.recordAutomaticMatchResult("room_abc", "gomoku", "五子棋", "user"))
        assertEquals(1, togetherRepo.recordedOutcomes.size)

        // 7. Rematch produces new roomId and allows fresh recording
        var rematchedUrl = ""
        togetherRepo.nextImmediateResult = GatewayResult.Success(RoomCreateResult("http://192.168.1.10:6322/native/room_def", "gomoku"))
        vm.createRematchRoom("gomoku", "五子棋") { rematchedUrl = it }
        assertEquals("http://192.168.1.10:6322/native/room_def", rematchedUrl)
        assertEquals("loss", vm.recordAutomaticMatchResult(GameRoomBridge.extractRoomId(rematchedUrl), "gomoku", "五子棋", "companion"))
        assertEquals(2, togetherRepo.recordedOutcomes.size)

        // Standalone deduplicator check
        val dedup = GameMatchResultDeduplicator()
        assertTrue(dedup.tryClaim("r_1"))
        assertFalse(dedup.tryClaim("r_1"))
        assertTrue(dedup.tryClaim("r_2"))

        job.cancel()
    }
}

private class MutableFakePermissionChecker(
    var current: SystemPermissionSnapshot,
) : SystemPermissionChecker {
    override suspend fun checkAll(): SystemPermissionSnapshot = current
}

private class InMemorySettingsRepository : PrivacySettingsRepository {
    private val state = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.value = transform(state.value)
    }
}

private class TrackingLocationRepository(private val settings: PrivacySettingsRepository) : LocationRepository {
    override suspend fun setLocationShareMode(mode: LocationShareMode) {
        settings.update { it.copy(locationSharingEnabled = mode != LocationShareMode.OFF, locationShareMode = mode) }
        if (mode != LocationShareMode.OFF) requestImmediateLocationSync()
    }

    var immediateSyncCount = 0
    override val latestSnapshot: StateFlow<LocationSnapshot?> = MutableStateFlow(null)
    override val isSharingActive: StateFlow<Boolean> = MutableStateFlow(false)
    override val motionState: StateFlow<String> = MutableStateFlow("stationary")
    override val todayTrail: Flow<List<LocationTrailPoint>> = flowOf(emptyList())
    override val savedPlaces: Flow<List<SavedPlace>> = flowOf(emptyList())
    override suspend fun startSharing() = Unit
    override suspend fun stopSharing() = Unit
    override suspend fun pauseStealthOneHour() = Unit
    override suspend fun resumeFromStealth() = Unit
    override suspend fun revokeServerLocation() = GatewayResult.Success(true)
    override suspend fun uploadCurrentLocationNow(): GatewayResult<LocationSnapshot> {
        immediateSyncCount++
        return GatewayResult.Success(LocationSnapshot(available = true, latitude = 31.23, longitude = 121.47))
    }
    override suspend fun requestImmediateLocationSync(): GatewayResult<LocationSnapshot> = uploadCurrentLocationNow()
    override suspend fun sendHeartbeat() = GatewayResult.Error("unused")
    override suspend fun savePlace(place: SavedPlace) = Unit
    override suspend fun deletePlace(id: Long) = Unit
}

private class ControllableGamesTogetherRepo(
    private val firstCallGate: CompletableDeferred<GatewayResult<RoomCreateResult>>,
) : TogetherRepository {
    var nextImmediateResult: GatewayResult<RoomCreateResult>? = null
    val recordedOutcomes = mutableListOf<Triple<String, String, String>>()
    override val lastWatched: Flow<WatchResumeRecord?> = flowOf(null)
    override val localBooks: Flow<List<LocalBookRecord>> = flowOf(emptyList())
    override val gameStats: Flow<List<GameStatsRecord>> = flowOf(emptyList())
    override suspend fun createTogetherRoom(mode: String) = GatewayResult.Error("unused")
    override suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult> =
        nextImmediateResult ?: firstCallGate.await()
    override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
    override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) {
        recordedOutcomes += Triple(gameType, gameTitle, outcome)
    }
    override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
    override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
    override suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
    override suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
}

private class DummyAuthRepo : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState())
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
    override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
    override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
    override suspend fun getActiveSessionToken(): String? = null
    override suspend fun getGatewayBaseUrl(): String = ""
    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
    override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = flowOf(emptyList())
}

private class DummyCompanionRepo : CompanionRepository {
    override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence(roleName = "林晚"))
    override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
    override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
    override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
    override suspend fun refreshAll() = GatewayResult.Success(presence.value)
    override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() = Unit
    override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
    override suspend fun sendSceneChat(message: String) = GatewayResult.Error("unused")
    override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}

private class DummyHealthRepo : HealthTelemetryRepository {
    override val healthSummary: StateFlow<HealthSummarySnapshot> = MutableStateFlow(HealthSummarySnapshot())
    override suspend fun isHealthConnectAvailable(): Boolean = true
    override suspend fun syncHealthIfEnabled() = GatewayResult.Success(HealthSummarySnapshot())
}

private class DummyDiagnosticsRepo : DiagnosticsRepository {
    override suspend fun runFullChainHealthCheck(): List<DiagnosticCheckItem> = emptyList()
    override fun formatSanitizedReport(items: List<DiagnosticCheckItem>): String = ""
}

private class NoOpHaptics : HapticFeedbackEngine {
    override fun perform(emotion: HapticEmotion) = Unit
}

private class NoOpLiveUpdates : LiveUpdatesController {
    override fun ensureChannels() = Unit
    override fun showActiveLiveUpdate(id: Int, title: String, subtitle: String, progressPercent: Int?, categoryTag: String) = Unit
    override fun cancelLiveUpdate(id: Int) = Unit
    override fun isPromotedNotificationSupported(): Boolean = false
}
