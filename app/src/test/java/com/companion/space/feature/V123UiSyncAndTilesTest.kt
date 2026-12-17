package com.companion.space.feature

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.VirtualWorldNode
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.model.WatchAccountMode
import com.companion.space.core.model.WatchMediaOffer
import com.companion.space.core.model.WatchSyncEvent
import kotlinx.coroutines.test.runCurrent
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.feature.map.CompanionLocationModeKind
import com.companion.space.feature.map.DualCityTileMapMath
import com.companion.space.feature.map.IndoorFloorplanModels
import com.companion.space.feature.map.LatLngPoint
import com.companion.space.feature.map.LocationStatsAndRadarMath
import com.companion.space.feature.map.MapStageTab
import com.companion.space.feature.map.VirtualWorldMapMath
import com.companion.space.feature.map.resolveDualCityHeaderState
import com.companion.space.feature.together.WatchTogetherViewModel
import com.companion.space.feature.together.WorkRoomWebEnhancer
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class V123UiSyncAndTilesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var server: MockWebServer
    private lateinit var apiClient: GatewayApiClient
    private lateinit var okHttpClient: OkHttpClient

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        server = MockWebServer()
        server.start()
        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            encodeDefaults = true
            coerceInputValues = true
        }
        okHttpClient = OkHttpClient.Builder()
            .addInterceptor(PrivateCleartextGuardInterceptor())
            .build()
        apiClient = GatewayApiClient(okHttpClient, json, Dispatchers.IO)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        okHttpClient.dispatcher.cancelAll()
        okHttpClient.connectionPool.evictAll()
        okHttpClient.dispatcher.executorService.shutdownNow()
        runCatching { server.shutdown() }
    }

    // Live multi-floor indoor floorplan sync 1:1 with PC map_companion (/api/scene + /api/bootstrap)
    @Test
    fun gatewayApiClient_syncsLiveMultiFloorIndoorSpacesFurnitureAndSceneSnapshot() = runTest(testDispatcher) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path?.startsWith("/map/api/scene/chat") == true -> {
                        val body = request.body.readUtf8()
                        assertTrue("Must send text field for map_companion", body.contains("\"text\""))
                        MockResponse().setResponseCode(200).setBody(
                            """{"status":"ok","data":{"reply_message":{"text":"窗外起风了，进来喝杯热茶吧。"}}}""",
                        )
                    }
                    request.path?.startsWith("/map/api/presence/action") == true -> {
                        val body = request.body.readUtf8()
                        assertTrue("Must send enter_room action", body.contains("\"enter_room\""))
                        assertTrue("Must send room_id", body.contains("\"music_room\""))
                        MockResponse().setResponseCode(200).setBody(
                            """{"status":"ok","data":{"scene_snapshot":{"room_id":"music_room","room_name":"音乐房","floor_id":"F2","floor_label":"2层","status_line":"轻轻推开了音乐房的门。"}}}""",
                        )
                    }
                    request.path?.startsWith("/map/api/scene") == true -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "status": "ok",
                          "data": {
                            "scene_snapshot": {
                              "role_name": "林晚",
                              "world_mode": "real",
                              "place_id": "harbor:apt",
                              "place_name": "海港公寓",
                              "city": "苏黎世",
                              "indoor_space_id": "indoor:harbor_apt",
                              "floor_id": "F1",
                              "floor_label": "1层",
                              "room_id": "piano_room",
                              "room_name": "琴房",
                              "latitude": 47.3769,
                              "longitude": 8.5417,
                              "local_time_label": "14:20 CST",
                              "mood_label": "专注",
                              "status_line": "窗帘拉了一半，琴键上落着淡淡的午后光影。",
                              "weather": {"condition": "多云", "temperature_c": 11.4},
                              "distance_arc": {"distance_km": 9012.5}
                            }
                          }
                        }
                        """.trimIndent(),
                    )
                    request.path?.startsWith("/map/api/bootstrap") == true -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "status": "ok",
                          "data": {
                            "world": {"name": "湖畔漫游", "mode": "real"},
                            "indoor_spaces": [
                              {
                                "id": "indoor:harbor_apt",
                                "place_id": "harbor:apt",
                                "name": "海港公寓 · 3F",
                                "subtitle": "老式石砌公寓 · 橡木地板与三角钢琴",
                                "exterior_label": "窗外 · 湖畔林荫道",
                                "viewbox": "0 0 640 440",
                                "backdrop_mode": "vector",
                                "ai_backdrop_url": "./api/world/art/fp_demo.png",
                                "floors": [
                                  {
                                    "floor_id": "F1",
                                    "label": "1层",
                                    "level": 1,
                                    "rooms": [
                                      {
                                        "id": "piano_room",
                                        "name": "琴房",
                                        "kind": "music",
                                        "flooring": "herringbone",
                                        "x": 36.0, "y": 46.0, "w": 250.0, "h": 210.0,
                                        "door": {"x": 286, "y": 136, "orientation": "right", "radius": 30},
                                        "windows": [{"x": 76, "y": 46, "w": 110, "side": "top"}],
                                        "furniture": [
                                          {"type": "grand_piano", "label": "三角钢琴", "x": 96, "y": 100, "w": 120, "h": 88}
                                        ]
                                      },
                                      {
                                        "id": "warm_living",
                                        "name": "客厅 / 暖桌角",
                                        "kind": "living",
                                        "flooring": "oak_plank",
                                        "x": 296.0, "y": 46.0, "w": 200.0, "h": 210.0,
                                        "furniture": [
                                          {"type": "sofa", "label": "柔软沙发", "x": 330, "y": 90, "w": 120, "h": 48}
                                        ]
                                      }
                                    ]
                                  },
                                  {
                                    "floor_id": "F2",
                                    "label": "2层",
                                    "level": 2,
                                    "rooms": [
                                      {
                                        "id": "music_room",
                                        "name": "音乐房",
                                        "kind": "music",
                                        "flooring": "herringbone",
                                        "x": 40.0, "y": 40.0, "w": 260.0, "h": 220.0
                                      }
                                    ]
                                  }
                                ]
                              }
                            ]
                          }
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(200).setBody("""{"status":"ok","data":{}}""")
                }
            }
        }

        val baseUrl = server.url("/").toString().trimEnd('/')
        val sceneRes = apiClient.fetchMapScene(baseUrl, "tok-123")
        assertTrue(sceneRes is GatewayResult.Success)
        val scene = (sceneRes as GatewayResult.Success).data

        assertEquals("湖畔漫游", scene.worldName)
        assertEquals("海港公寓", scene.placeName)
        assertEquals("苏黎世", scene.city)
        assertEquals("琴房", scene.roomName)
        assertEquals("piano_room", scene.roomId)
        assertEquals("F1", scene.floorId)
        assertEquals("多云", scene.weatherLabel)
        assertEquals(11.4, scene.weatherTempC!!, 1e-3)
        assertEquals(47.3769, scene.companionCoords!!.latitude, 1e-4)
        assertEquals(9012.5, scene.distanceKm!!, 1e-2)
        assertTrue(scene.narrative.contains("琴键上落着淡淡的午后光影"))

        // Indoor spaces 1:1 synced with multi-floor + normalized viewbox coords + furniture + vector mode
        assertEquals(1, scene.indoorSpaces.size)
        val space = scene.indoorSpaces.first()
        assertEquals("indoor:harbor_apt", space.id)
        assertEquals("海港公寓 · 3F", space.name)
        assertEquals("vector", space.backdropMode)
        assertEquals("", space.backdropImageUrl) // vector mode MUST NOT force ai_backdrop_url!
        assertEquals(2, space.floors.size)
        val f1 = space.floors[0]
        assertEquals("1层", f1.label)
        assertEquals(listOf("琴房", "客厅 / 暖桌角"), f1.rooms.map { it.name })

        val pianoRoom = f1.rooms.first()
        assertEquals("herringbone", pianoRoom.flooring)
        assertEquals(36f / 640f, pianoRoom.x, 1e-3f)
        assertEquals(46f / 440f, pianoRoom.y, 1e-3f)
        assertEquals(250f / 640f, pianoRoom.width, 1e-3f)
        assertEquals(210f / 440f, pianoRoom.height, 1e-3f)
        assertEquals(1, pianoRoom.furnitureItems.size)
        assertEquals("grand_piano", pianoRoom.furnitureItems.first().type)
        assertEquals(1, pianoRoom.doorways.size)
        assertEquals(1, pianoRoom.windows.size)

        // Companion room matched by roomId accurately
        assertEquals("piano_room", IndoorFloorplanModels.resolveCompanionRoom(f1.rooms, "琴房", "piano_room")?.id)
        assertEquals("F2", IndoorFloorplanModels.resolveActiveFloor(space, "F2", "music_room", "音乐房").floorId)

        val before = server.requestCount
        assertTrue(apiClient.triggerMapPresenceAction(baseUrl, "tok-123", "泡杯热茶") is GatewayResult.Error)
        assertTrue(apiClient.triggerMapPresenceAction(baseUrl, "tok-123", "enter_room") is GatewayResult.Error)
        assertEquals(before, server.requestCount)

        // Scene chat & enter_room action sync cleanly
        val chatRes = apiClient.sendMapSceneChat(baseUrl, "tok-123", "在忙什么？")
        assertTrue(chatRes is GatewayResult.Success)
        assertEquals("窗外起风了，进来喝杯热茶吧。", (chatRes as GatewayResult.Success).data.text)

        val actionRes = apiClient.triggerMapPresenceAction(baseUrl, "tok-123", "enter_room", roomId = "music_room", placeId = "harbor:apt")
        assertTrue(actionRes is GatewayResult.Success)
        assertEquals("音乐房", (actionRes as GatewayResult.Success).data.roomName)
    }

    // Radar sweep phosphor intensity wraps cleanly across 0°/360°
    @Test
    fun nearbyRadar_computeSweepTrailIntensity_highlightsJustPassedBlipsAndDecaysSmoothly() {
        // Beam directly on blip -> max brightness (1.0f)
        assertEquals(1.0f, LocationStatsAndRadarMath.computeSweepTrailIntensity(90.0, 90f), 1e-3f)
        // Beam 10° past blip -> strong trailing glow
        val justPassed = LocationStatsAndRadarMath.computeSweepTrailIntensity(355.0, 5f)
        assertTrue("Wrap-around trail across 360° should glow strongly ($justPassed)", justPassed > 0.7f)
        // Beam 120° past blip -> completely decayed (0f)
        assertEquals(0f, LocationStatsAndRadarMath.computeSweepTrailIntensity(0.0, 120f), 1e-4f)
        // Beam just before reaching blip -> not yet triggered (0f)
        assertEquals(0f, LocationStatsAndRadarMath.computeSweepTrailIntensity(95.0, 90f), 1e-4f)
    }

    // ZERO Carto CDN URLs anywhere in tile candidates (light/dark, paired/unpaired)
    @Test
    fun tileCandidateUrls_completelyEliminateCartoAndUseZeroKeyTileSources() {
        for (dark in listOf(false, true)) {
            assertTrue(DualCityTileMapMath.buildCandidateTileUrls(4, 12, 6, null, dark).isEmpty())
            val local = DualCityTileMapMath.buildCandidateTileUrls(4, 12, 6, "https://home.invalid", dark)
            assertTrue(local.isNotEmpty())
            assertTrue(local.all { it.startsWith("https://home.invalid/map/api/tiles/") })
        }
        val cases = listOf(
            DualCityTileMapMath.buildCandidateTileUrls(4, 12, 6, "http://192.168.1.8:6322", isDarkTheme = false, allowExternal = true),
            DualCityTileMapMath.buildCandidateTileUrls(4, 12, 6, "http://192.168.1.8:6322", isDarkTheme = true, allowExternal = true),
            DualCityTileMapMath.buildCandidateTileUrls(4, 12, 6, null, isDarkTheme = false, allowExternal = true),
            DualCityTileMapMath.buildCandidateTileUrls(4, 12, 6, null, isDarkTheme = true, allowExternal = true),
        )
        cases.forEach { urls ->
            assertTrue("Must always provide at least 2 tile candidates", urls.size >= 2)
            assertTrue("MUST NEVER contain carto.com / cartocdn.com: $urls", urls.none { it.contains("carto", ignoreCase = true) })
            assertTrue("Must include reliable Esri or OSM fallback", urls.any { it.contains("arcgisonline.com") || it.contains("openstreetmap.org") })
        }
        // Verify Esri z/y/x order (z=4, y=6, x=12)
        val lightUnpaired = cases[2]
        assertTrue(lightUnpaired.first().endsWith("/4/6/12"))
        // Verify paired light uses /map/api/tiles/osm/z/x/y
        assertEquals("http://192.168.1.8:6322/map/api/tiles/osm/4/12/6", cases[0].first())
    }

    // Watch Together auto-duck audio strictly defaults to OFF and honors toggle
    @Test
    fun watchTogetherAutoDuck_defaultsOffInModelStoreAndViewModel() = runTest(testDispatcher) {
        assertFalse("PrivacySettings.watchTogetherAutoDuckAudio MUST default to false", PrivacySettings().watchTogetherAutoDuckAudio)

        val dsScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "watch_duck_pref.preferences_pb") },
        )
        val store = PrivacySettingsStore(dataStore)
        assertFalse("Fresh DataStore must default watchTogetherAutoDuckAudio to false", store.currentSettings().watchTogetherAutoDuckAudio)
        store.update { it.copy(watchTogetherAutoDuckAudio = true) }
        assertTrue(store.currentSettings().watchTogetherAutoDuckAudio)
        dsScope.cancel()

        val settingsRepo = FakeWatchSettingsRepo()
        val duckController = FakeWatchDuckController()
        val vm = WatchTogetherViewModel(
            duckingController = duckController,
            togetherRepository = FakeWatchTogetherRepo(),
            companionRepository = FakeWatchCompanionRepo(),
            privacySettingsRepository = settingsRepo,
            hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) {} },
            liveUpdatesController = object : LiveUpdatesController {
                override fun ensureChannels() {}
                override fun showActiveLiveUpdate(id: Int, title: String, subtitle: String, progressPercent: Int?, categoryTag: String) {}
                override fun cancelLiveUpdate(id: Int) {}
                override fun isPromotedNotificationSupported(): Boolean = false
            },
        )
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()

        // Default OFF: even when controller emits speaking event, ViewModel keeps full volume 1.0f & never ducks
        assertFalse(vm.uiState.value.autoDuckAudioEnabled)
        duckController.emitEvent(WatchSyncEvent(companionAudioSpeaking = true))
        advanceUntilIdle()
        assertEquals(0, duckController.duckTrueCount)
        assertEquals(1.0f, vm.uiState.value.currentDuckVolume, 1e-3f)

        // Explicitly toggle ON: persists preference and honors ducking volume
        vm.setAutoDuckAudioEnabled(true)
        advanceUntilIdle()
        assertTrue(
            "Expected autoDuckAudioEnabled=true in repo; updateCalls=${settingsRepo.updateCalls}, current=${settingsRepo.currentSettings().watchTogetherAutoDuckAudio}, uiState=${vm.uiState.value.autoDuckAudioEnabled}",
            settingsRepo.currentSettings().watchTogetherAutoDuckAudio,
        )
        duckController.emitEvent(WatchSyncEvent(companionAudioSpeaking = true))
        advanceUntilIdle()
        assertEquals(0, duckController.duckTrueCount)
        duckController.currentDuckVolume.value = 0.35f
        advanceUntilIdle()
        assertEquals(0.35f, vm.uiState.value.currentDuckVolume, 1e-3f)

        // Toggle back OFF: immediately unducks
        vm.setAutoDuckAudioEnabled(false)
        advanceUntilIdle()
        assertFalse(settingsRepo.currentSettings().watchTogetherAutoDuckAudio)
        assertEquals(0, duckController.duckFalseCount)
        assertEquals(1f, vm.uiState.value.currentDuckVolume, 1e-3f)

        vm.initialize(roomUrl = null, initialMediaUrl = null)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.mediaUrl.isBlank())
        vm.selectMedia("file:///picked.mp4", "合成样片")
        advanceUntilIdle()
        val selected = vm.uiState.value.mediaUrl
        assertEquals("file:///picked.mp4", selected)
        duckController.emitEvent(WatchSyncEvent(mediaUrl = "file:///older.mp4", requestId = "stale", qualityLabel = "old"))
        advanceUntilIdle()
        assertEquals(selected, vm.uiState.value.mediaUrl)
        duckController.emitEvent(WatchSyncEvent(mediaUrl = selected, qualityLabel = "720p"))
        duckController.emitEvent(WatchSyncEvent(mediaUrl = selected, positionMs = 90L))
        advanceUntilIdle()
        assertEquals("720p", vm.uiState.value.qualityLabel)
        vm.reportPlaybackState(false, 0L, 999L, localOnly = true)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.playOnOpen)
        assertEquals(0L, vm.uiState.value.initialSeekPositionMs)

        duckController.emitEvent(WatchSyncEvent(isConnected = true))
        runCurrent()
        assertEquals(null, vm.requestMediaAccess())
        duckController.canControlRoom = true
        val permission = checkNotNull(vm.requestMediaAccess())
        vm.selectMedia("https://b23.tv/synthetic-one", "", permission)
        runCurrent()
        val olderRequest = duckController.request
        assertEquals("synthetic", duckController.selectedOffer)
        assertEquals(null, permission.take())
        vm.selectMedia("https://b23.tv/synthetic-two", "")
        runCurrent()
        assertEquals(null, duckController.selectedOffer)
        duckController.emitEvent(WatchSyncEvent(requestId = olderRequest, errorMessage = "stale"))
        runCurrent()
        assertTrue(vm.uiState.value.isResolvingMedia)
        val target = "https://example.invalid/media/placeholder"
        duckController.emitEvent(WatchSyncEvent(
            requestId = duckController.request, accountMode = WatchAccountMode.ANONYMOUS, mediaUrl = target,
        ))
        runCurrent()
        assertEquals(target, vm.uiState.value.mediaUrl)
        assertEquals("本次以访客身份观看", vm.uiState.value.statusNote)
        vm.selectMedia("https://b23.tv/synthetic-three", "", vm.requestMediaAccess())
        runCurrent()
        duckController.emitEvent(WatchSyncEvent(
            requestId = duckController.request, accountMode = WatchAccountMode.AUTHORIZATION_CHANGED, mediaUrl = target,
        ))
        runCurrent()
        assertFalse(vm.uiState.value.isResolvingMedia)
        assertEquals("授权已变化，当前为访客", vm.uiState.value.statusNote)
        vm.leaveWatch()
    }

    // Work Collab WebView polish script fixes wrapped tabs, overflow pill, and raw persona slug
    @Test
    fun workRoomWebEnhancer_fixesTabsOverflowContextRowsAndReplacesRawSlug() {
        assertTrue(WorkRoomWebEnhancer.looksLikeRawPersonaSlug("linwan_01"))
        assertFalse(WorkRoomWebEnhancer.looksLikeRawPersonaSlug("林晚"))
        assertFalse(WorkRoomWebEnhancer.looksLikeRawPersonaSlug(""))

        val script = WorkRoomWebEnhancer.buildPolishScript(roleName = "林晚", isDark = false)
        assertTrue(script.contains(WorkRoomWebEnhancer.STYLE_ELEMENT_ID))
        assertTrue(script.contains("white-space: nowrap"))
        assertTrue(script.contains("border-radius: 999px"))
        assertTrue(script.contains("work-context-list"))
        assertTrue(script.contains("林晚"))
        assertTrue(script.contains("MutationObserver"))
    }

    // Smart context-aware Location wording (dual-city / same-city / virtual world) & virtual map parsing
    @Test
    fun locationHeaderAndVirtualWorldSync_adaptToDualCitySameCityAndVirtualWorld() = runTest(testDispatcher) {
        assertEquals("陪伴地图", MapStageTab.DUAL_CITY.label)

        // 1. Different real cities -> 双城相伴
        val dualCity = resolveDualCityHeaderState(
            isPaired = true,
            roleName = "林晚",
            userCity = "上海",
            companionCity = "苏黎世",
            distanceKm = 9012.0,
            companionWeatherLabel = "晴朗",
            companionTempC = 18.0,
            companionCoords = LatLngPoint(47.37, 8.54),
            worldMode = "real_earth",
        )
        assertEquals(CompanionLocationModeKind.DUAL_CITY, dualCity.modeKind)
        assertEquals("双城相伴", dualCity.title)
        assertEquals("上海 ↔ 苏黎世 · 9,012 km", dualCity.subtitle)

        // 2. Same real city by name (even with 市 suffix) -> 同城相伴
        val sameCityName = resolveDualCityHeaderState(
            isPaired = true,
            roleName = "林晚",
            userCity = "上海市",
            companionCity = "上海",
            distanceKm = 12.4,
            companionWeatherLabel = "微风",
            companionTempC = 22.0,
            companionCoords = LatLngPoint(31.23, 121.47),
            worldMode = "real_earth",
        )
        assertEquals(CompanionLocationModeKind.SAME_CITY, sameCityName.modeKind)
        assertEquals("同城相伴", sameCityName.title)
        assertEquals("上海 · 同在一座城", sameCityName.subtitle)

        // 3. Same real city by proximity (< 50 km) -> 同城相伴
        val sameCityProximity = resolveDualCityHeaderState(
            isPaired = true,
            roleName = "林晚",
            userCity = "浦东",
            companionCity = "静安",
            distanceKm = 14.0,
            companionWeatherLabel = "多云",
            companionTempC = 20.0,
            companionCoords = LatLngPoint(31.22, 121.45),
        )
        assertEquals(CompanionLocationModeKind.SAME_CITY, sameCityProximity.modeKind)
        assertEquals("同城相伴", sameCityProximity.title)

        // 4. Virtual / Custom world (world_mode != real_earth) -> 异界同游 · <世界名>
        val virtualHeader = resolveDualCityHeaderState(
            isPaired = true,
            roleName = "林晚",
            userCity = "上海",
            companionCity = "",
            distanceKm = null,
            companionWeatherLabel = "星雾",
            companionTempC = 16.0,
            companionCoords = null,
            worldMode = "virtual",
            worldName = "星港方舟",
            companionPlaceName = "主舰桥",
        )
        assertEquals(CompanionLocationModeKind.VIRTUAL_WORLD, virtualHeader.modeKind)
        assertEquals("异界同游 · 星港方舟", virtualHeader.title)
        assertTrue(virtualHeader.subtitle.contains("现世 ↔ 异界"))
        assertEquals("异界同游", virtualHeader.badgeText)

        // 5. Parse v2.3.0 virtual world `/map/api/state` contract + hit-testing
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path?.startsWith("/map/api/state") == true -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "status": "ok",
                          "data": {
                            "world_mode": "virtual",
                            "world_name": "星港方舟",
                            "world_map_image_url": "/api/world/map-image?world_id=ark_01&v=abc",
                            "nodes": [
                              {"place_id": "ark:bridge", "name": "主舰桥", "kind": "home", "x_pct": 0.4, "y_pct": 0.5, "fog_state": "discovered", "discovered": true, "is_home": true, "is_current": true, "indoor_space_id": "indoor:ark"},
                              {"place_id": "ark:outpost", "name": "北境哨站", "kind": "landmark", "x_pct": 0.8, "y_pct": 0.25, "fog_state": "unknown", "discovered": false}
                            ],
                            "routes": [
                              {"edge_id": "e1", "from_place_id": "ark:bridge", "to_place_id": "ark:outpost", "mode": "airship", "duration_minutes": 45}
                            ]
                          }
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(200).setBody("""{"status":"ok","data":{}}""")
                }
            }
        }
        val baseUrl = server.url("/").toString().trimEnd('/')
        val vRes = apiClient.fetchMapScene(baseUrl, "tok-v")
        assertTrue(vRes is GatewayResult.Success)
        val vScene = (vRes as GatewayResult.Success).data
        assertTrue(vScene.isVirtualWorld)
        assertEquals("星港方舟", vScene.worldName)
        assertEquals("$baseUrl/map/api/world/map-image?world_id=ark_01&v=abc", vScene.worldMapImageUrl)
        assertEquals(2, vScene.virtualNodes.size)
        assertEquals(1, vScene.virtualRoutes.size)
        assertFalse(vScene.virtualNodes[1].discovered)

        val hit = VirtualWorldMapMath.hitTestNode(
            nodes = vScene.virtualNodes,
            tapX = 400f,
            tapY = 250f,
            widthPx = 1000f,
            heightPx = 500f,
            scale = 1f,
            panX = 0f,
            panY = 0f,
        )
        assertNotNull(hit)
        assertEquals("ark:bridge", hit?.placeId)
    }

    private class FakeWatchSettingsRepo : PrivacySettingsRepository {
        private val flow = MutableStateFlow(PrivacySettings())
        var updateCalls = 0
        override val settings: Flow<PrivacySettings> = flow
        override suspend fun currentSettings(): PrivacySettings = flow.value
        override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
            updateCalls++
            flow.value = transform(flow.value)
        }
    }

    private class FakeWatchDuckController : WatchDuckingSessionController {
        private val _events = MutableSharedFlow<WatchSyncEvent>(extraBufferCapacity = 8)
        override val events: Flow<WatchSyncEvent> = _events
        override val isCompanionSpeaking: StateFlow<Boolean> = MutableStateFlow(false)
        override val currentDuckVolume = MutableStateFlow(1.0f)
        override var canControlRoom = false
        var request: String? = null
        var selectedOffer: String? = null
        override suspend fun requestMediaAccess() = WatchMediaOffer("synthetic", 120) { canControlRoom }
        override suspend fun resolveMedia(url: String, requestId: String, offer: WatchMediaOffer?) {
            request = requestId
            selectedOffer = offer?.take()
        }
        var duckTrueCount = 0
        var duckFalseCount = 0

        suspend fun emitEvent(event: WatchSyncEvent) {
            _events.emit(event)
        }

        override suspend fun connect(roomUrl: String) {}
        override suspend fun disconnect() {}
        override suspend fun sendPlaybackState(isPlaying: Boolean, positionMs: Long, title: String, durationMs: Long, source: String, playbackRate: Float, event: String?) {}
        override suspend fun sendComment(text: String, isPlaying: Boolean, positionMs: Long, durationMs: Long, title: String, source: String, playbackRate: Float) {}
        override fun applyDucking(speaking: Boolean) {
            if (speaking) duckTrueCount++ else duckFalseCount++
        }
    }

    private class FakeWatchTogetherRepo : TogetherRepository {
        override val lastWatched: Flow<WatchResumeRecord?> = flowOf(
            WatchResumeRecord(mediaUrl = "file:///previous.mp4", title = "先前样片", positionMs = 900L, durationMs = 1_000L, updatedAtMs = 500L),
        )
        override val localBooks: Flow<List<LocalBookRecord>> = flowOf(emptyList())
        override val gameStats: Flow<List<com.companion.space.core.model.GameStatsRecord>> = flowOf(emptyList())
        override suspend fun createTogetherRoom(mode: String) = GatewayResult.Error("offline")
        override suspend fun createGameRoom(gameType: String) = GatewayResult.Error("offline")
        override suspend fun saveWatchProgress(record: WatchResumeRecord) {}
        override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) {}
        override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
        override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) {}
        override suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
        override suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray) = GatewayResult.Success("test-book")
    }

    private class FakeWatchCompanionRepo : CompanionRepository {
        override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence(roleName = "林晚"))
        override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
        override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
        override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
        override suspend fun refreshAll() = GatewayResult.Success(presence.value)
        override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
        override fun startRealtimePush() {}
        override fun stopRealtimePush() {}
        override fun dismissHandoff() {}
        override suspend fun fetchMapScene() = GatewayResult.Success(MapSceneState())
        override suspend fun sendSceneChat(message: String) = GatewayResult.Success("")
        override suspend fun triggerSceneAction(action: String) = GatewayResult.Success(MapSceneState())
        override suspend fun buildAuthenticatedMapUrl(): String? = null
        override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
    }
}
