package com.companion.space.feature

import android.content.Context
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.IndoorFloorLayout
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.IndoorSpaceLayout
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapStoryArc
import com.companion.space.core.model.MapStoryArcResolver
import com.companion.space.core.model.MapStoryChapter
import com.companion.space.core.network.GatewayHttpExecutor
import com.companion.space.core.network.MapSceneBundleDecoder
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.feature.map.ChunkCacheRecoveryTracker
import com.companion.space.feature.map.IndoorFloorplanModels
import com.companion.space.feature.map.MapGpsHudPolicy
import com.companion.space.feature.map.MapWebViewHealth
import com.companion.space.feature.map.RetainedMapWebViewHost
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Wave10LocationRedesignAndCacheRecoveryTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val decoder = MapSceneBundleDecoder(
        GatewayHttpExecutor(OkHttpClient(), json, kotlinx.coroutines.Dispatchers.IO),
    )
    private val noOpHaptics = object : com.companion.space.core.model.HapticFeedbackEngine {
        override fun perform(emotion: com.companion.space.core.model.HapticEmotion) = Unit
    }

    private fun resolveMainJavaDir(): File = listOf(
        File("src/main/java/com/companion/space"),
        File("app/src/main/java/com/companion/space"),
    ).first { it.isDirectory }

    // -------------------------------------------------------------------------
    // 1. Real story_arc resolver: zero fake 日常漫游记 fallback
    // -------------------------------------------------------------------------

    @Test
    fun storyArcResolver_returnsNullWithoutRealServerArcAndNeverFabricatesDailyWander() {
        assertNull(MapStoryArcResolver.resolve(null))
        assertNull(MapStoryArcResolver.resolve(MapStoryArc(arcId = "empty", title = "空", chapters = emptyList())))
        assertNull(
            MapStoryArcResolver.resolveOrFallback(
                serverArc = null,
                scene = MapSceneState(city = "维也纳", placeName = "维也纳公寓", narrative = "安静睡眠中"),
                presence = CompanionPresence(localCity = "维也纳", shortQuote = "晚安"),
            ),
        )

        val realArc = MapStoryArc(
            arcId = "arc_concert_tour",
            title = "维也纳至东京的琴音之旅",
            subtitle = "第 1/4 幕 · 礼堂的告别",
            currentIndex = 0,
            chapters = listOf(
                MapStoryChapter(index = 0, title = "礼堂的告别", placeName = "金色大厅", vignette = "月光落在琴键上", current = true),
                MapStoryChapter(index = 1, title = "跨洋行囊", placeName = "维也纳公寓", vignette = "把乐谱折进大衣口袋"),
            ),
        )
        assertEquals(realArc, MapStoryArcResolver.resolve(realArc))
        assertEquals(realArc, MapStoryArcResolver.resolveOrFallback(realArc, null, null))
    }

    // -------------------------------------------------------------------------
    // 2. MapSceneBundleDecoder: story_arc + display_beat + nested bootstrap/snapshot + merge
    // -------------------------------------------------------------------------

    @Test
    fun bundleDecoder_decodesTopLevelAndNestedStoryArcWithDisplayBeatAndPreservesOnMerge() {
        // A. Direct decodeMapScene with nested bootstrap story_arc + top-level display_beat (late-night whisper)
        val bootstrapBody = """
            {
              "status": "ok",
              "data": {
                "world_id": "w_vienna",
                "role_id": "kazusa",
                "world_name": "双城纪",
                "city": "维也纳",
                "place_name": "维也纳公寓",
                "room_name": "卧室",
                "unclaimed_legacy_count": 3,
                "story_arc": {
                  "active": true,
                  "arc_id": "arc_vienna_tokyo",
                  "title": "维也纳至东京的琴音之旅",
                  "badge_label": "第 1/4 幕 · 礼堂的告别",
                  "current_chapter_index": 0,
                  "display_beat": "夜深了，琴谱合在床头柜旁，窗外林荫道只剩淡黄色路灯。",
                  "is_night_whisper": true,
                  "chapters": [
                    {
                      "day_index": 1,
                      "title": "礼堂的告别",
                      "place_name": "金色大厅",
                      "beat_summary": "白日彩排的余音",
                      "night_whisper": "夜深了，琴谱合在床头柜旁，窗外林荫道只剩淡黄色路灯。"
                    },
                    {
                      "day_index": 2,
                      "title": "雨中启程",
                      "place_name": "维也纳机场",
                      "beat_summary": "把琴盒托付给登机口微风"
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val decodedScene = (decoder.decodeMapScene(GatewayHttpExecutor.RawResponse.Http(200, bootstrapBody)) as GatewayResult.Success).data
        assertNotNull("decodeMapScene must decode story_arc", decodedScene.storyArc)
        assertEquals("维也纳至东京的琴音之旅", decodedScene.storyArc?.title)
        assertEquals(0, decodedScene.storyArc?.currentIndex)
        assertEquals(2, decodedScene.storyArc?.chapters?.size)
        assertEquals(
            "Current chapter vignette must prioritize backend display_beat / night_whisper",
            "夜深了，琴谱合在床头柜旁，窗外林荫道只剩淡黄色路灯。",
            decodedScene.storyArc?.chapters?.first()?.vignette,
        )
        assertEquals(
            "Non-current chapter vignette must retain its own beat_summary",
            "把琴盒托付给登机口微风",
            decodedScene.storyArc?.chapters?.get(1)?.vignette,
        )
        assertEquals(3, decodedScene.unclaimedFootprintCount)

        // B. mergeMapSceneStates MUST preserve storyArc and unclaimedFootprintCount from bootstrap/state
        val snapshotOnly = MapSceneState(
            worldId = "w_vienna",
            roleId = "kazusa",
            placeName = "维也纳公寓",
            roomName = "卧室",
            narrative = "正在卧室安静睡眠中",
        )
        val merged = decoder.mergeMapSceneStates(
            scene = snapshotOnly,
            state = null,
            bootstrap = decodedScene,
        )
        assertNotNull(merged)
        assertEquals("维也纳至东京的琴音之旅", merged?.storyArc?.title)
        assertEquals(3, merged?.unclaimedFootprintCount)

        // C. decodeMobileBundle reads story_arc from nested bootstrap when top-level key is absent
        val bundleNestedBody = """
            {
              "status": "ok",
              "data": {
                "revision": "rev-1",
                "snapshot": {
                  "world_id": "w_vienna",
                  "role_id": "kazusa",
                  "place_name": "维也纳公寓",
                  "room_name": "卧室"
                },
                "bootstrap": {
                  "world_id": "w_vienna",
                  "role_id": "kazusa",
                  "story_arc": {
                    "active": true,
                    "arc_id": "arc_nested",
                    "title": "维也纳至东京的琴音之旅",
                    "current_chapter_index": 0,
                    "chapters": [
                      {"day_index": 1, "title": "礼堂的告别", "place_name": "金色大厅", "display_beat": "星光落在落地窗边"}
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val bundleNested = (decoder.decodeMobileBundle(
            GatewayHttpExecutor.RawResponse.Http(200, bundleNestedBody),
            baseUrl = "http://127.0.0.1:6322",
            previousCached = null,
        ) as GatewayResult.Success).data
        assertEquals("维也纳至东京的琴音之旅", bundleNested.storyArc?.title)
        assertEquals("星光落在落地窗边", bundleNested.storyArc?.chapters?.first()?.vignette)

        // D. Explicit inactive story_arc (active=false) clears cached storyArc cleanly
        val inactiveBundleBody = """
            {
              "status": "ok",
              "data": {
                "revision": "rev-2",
                "snapshot": {"world_id": "w_vienna", "role_id": "kazusa", "place_name": "维也纳公寓"},
                "story_arc": {"active": false, "chapters": []}
              }
            }
        """.trimIndent()
        val bundleInactive = (decoder.decodeMobileBundle(
            GatewayHttpExecutor.RawResponse.Http(200, inactiveBundleBody),
            baseUrl = "http://127.0.0.1:6322",
            previousCached = bundleNested,
        ) as GatewayResult.Success).data
        assertNull("Explicit inactive server story_arc must clear cached storyArc", bundleInactive.storyArc)
    }

    // -------------------------------------------------------------------------
    // 3. Unified 1-Row Top Bar & Indoor Compact Header + Source Redesign Contracts
    // -------------------------------------------------------------------------

    @Test
    fun unifiedTopBarAndLocationRedesignContracts_holdAcrossMapSceneAndIndoor() {
        // Unified single-row top bar policy across ALL modes
        assertFalse(MapGpsHudPolicy.shouldShowInlineFullBar(showLiveGlobeLayer = false))
        assertFalse(MapGpsHudPolicy.shouldShowInlineFullBar(showLiveGlobeLayer = true))
        assertTrue(MapGpsHudPolicy.shouldShowCompactHeaderPill(showLiveGlobeLayer = false))
        assertTrue(MapGpsHudPolicy.shouldShowCompactHeaderPill(showLiveGlobeLayer = true))
        val expandedNative = MapGpsHudPolicy.reduceOverlayToggle(
            current = MapGpsHudPolicy.GpsOverlayState(),
            showLiveGlobeLayer = false,
        )
        assertTrue(expandedNative.isExpanded)
        assertTrue(MapGpsHudPolicy.shouldShowExpandedOverlay(showLiveGlobeLayer = false, isExpandedInLiveGlobe = true))

        // Indoor 1-line compact subtitle formatting
        val viennaApt = IndoorSpaceLayout(
            id = "vienna_apt_3f",
            name = "维也纳公寓·3F",
            exteriorLabel = "窗外林荫道",
            floors = listOf(IndoorFloorLayout("F1", "1层", 1, listOf(IndoorRoomLayout("bedroom", "卧室", 0f, 0f, 0.5f, 0.5f)))),
        )
        val subtitle = IndoorFloorplanModels.buildCompactHeaderSubtitle(
            space = viennaApt,
            activeRoomName = "卧室",
            isCompanionOnThisSpace = true,
            timeLabel = "06:17",
            weatherLabel = "晴",
            weatherTempC = 6.2,
        )
        assertEquals("维也纳公寓 · 卧室 · 06:17 晴 6°C · 窗外林荫道", subtitle)

        // Source contracts for Wave 10 redesign
        val mainDir = resolveMainJavaDir()
        val creativeModelsSrc = File(mainDir, "core/model/MapCreativeModels.kt").readText()
        assertFalse("Fake 日常漫游记 generator must be deleted", creativeModelsSrc.contains("日常漫游记"))
        assertFalse("Fake 晨光起笔 chapter must be deleted", creativeModelsSrc.contains("晨光起笔"))

        val creativeCompSrc = File(mainDir, "feature/map/MapCreativeComponents.kt").readText()
        assertFalse("Fake ambientSoundOn button must be deleted", creativeCompSrc.contains("ambientSoundOn"))
        assertFalse("Fake VolumeOff icon must be deleted", creativeCompSrc.contains("VolumeOff"))
        assertFalse("Engineering copy must be removed", creativeCompSrc.contains("直连对话余韵记忆"))
        assertTrue("推窗见 title must use Modifier.weight(1f, fill = false)", creativeCompSrc.contains("Modifier.weight(1f, fill = false)"))
        assertTrue("MapStoryArcStrip must default to collapsed (mutableStateOf(false))", creativeCompSrc.contains("mutableStateOf(false)"))

        val mapStageSrc = File(mainDir, "feature/map/MapStageScreen.kt").readText()
        assertFalse("MAP tab must NOT mount story_arc_strip_map", mapStageSrc.contains("story_arc_strip_map"))
        val sceneStageBlock = mapStageSrc.substringAfter("private fun NativeSceneStageContent(")
            .substringBefore("private fun IndoorStageContent(")
        val indoorStageBlock = mapStageSrc.substringAfter("private fun IndoorStageContent(")
            .substringBefore("private fun SceneChatHistoryCard(")
        assertFalse("NativeSceneStageContent must NOT pin bottom SceneLightChatBar", sceneStageBlock.contains("SceneLightChatBar("))
        assertFalse("IndoorStageContent must NOT pin bottom SceneLightChatBar", indoorStageBlock.contains("SceneLightChatBar("))
        assertFalse("IndoorStageContent must NOT render bloated title block above floorplan", indoorStageBlock.contains("的室内空间"))

        val indoorCanvasSrc = File(mainDir, "feature/map/IndoorFloorplanCanvas.kt").readText()
        assertTrue("IndoorFloorplanCanvas must use single-row LazyRow for space chips", indoorCanvasSrc.contains("LazyRow("))
        assertFalse("IndoorFloorplanCanvas must NOT use multi-row FlowRow for space chips", indoorCanvasSrc.contains("FlowRow("))
        assertTrue("IndoorFloorplanCanvas must hide floor strip when floors.size <= 1", indoorCanvasSrc.contains("if (floors.size > 1)"))
    }

    // -------------------------------------------------------------------------
    // 4. WebView Cache-Busting (manualRecoverRenderer) & Post-Ready Chunk-404 Auto-Recovery
    // -------------------------------------------------------------------------

    @Test
    fun bundleChunkUrlMatcherAndTracker_enforceExactPathsAndFiveMinuteGuard() {
        assertTrue(SafeWebViewProxyHelper.isBundleChunkOrBootUrl("http://127.0.0.1:6322/map/dist/chunks/mc-virtual_lazy-indoor-NDG53CWA.js"))
        assertTrue(SafeWebViewProxyHelper.isBundleChunkOrBootUrl("http://127.0.0.1:6322/map/dist/chunks/mc-virtual_lazy-scene-O6K4QFYX.js?v=1.3.0"))
        assertTrue(SafeWebViewProxyHelper.isBundleChunkOrBootUrl("http://127.0.0.1:6322/map/dist/boot.js?v=1.3.0"))
        assertFalse(SafeWebViewProxyHelper.isBundleChunkOrBootUrl("http://127.0.0.1:6322/map/js/optional-chunk.js"))
        assertFalse(SafeWebViewProxyHelper.isBundleChunkOrBootUrl("http://127.0.0.1:6322/map/styles/theme-extra.css"))

        var now = 1_000_000L
        val tracker = ChunkCacheRecoveryTracker(
            windowMs = ChunkCacheRecoveryTracker.DEFAULT_WINDOW_MS,
            clockMs = { now },
        )
        assertTrue(tracker.tryAcquire())
        assertFalse("Must block concurrent in-flight recovery", tracker.tryAcquire())
        tracker.onCompleted()
        now += 60_000L
        assertFalse("Must block repeat recovery within 5-minute window", tracker.tryAcquire())
        now += ChunkCacheRecoveryTracker.DEFAULT_WINDOW_MS
        assertTrue("Must permit recovery again after 5-minute window elapses", tracker.tryAcquire())
        tracker.onCompleted()
        tracker.reset()
        assertTrue("Manual reset must immediately re-arm recovery", tracker.tryAcquire())
    }

    @Test
    fun retainedMapWebViewHost_clearsCacheOnManualRecoverAndAutoRecoversOnceOnPostReadyChunk404() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        lateinit var recordingView: CacheRecordingWebView
        host.webViewFactoryForTest = { ctx ->
            CacheRecordingWebView(ctx).also { recordingView = it }
        }
        try {
            host.attachTo(FrameLayout(context))
            val client = recordingView.webViewClient
            val mapUrl = "http://127.0.0.1:6322/map/?embed=android&theme=courtyard"

            var loadCount = 0
            host.ensureLoaded(
                rawUrl = mapUrl,
                validateUrlOnIo = {
                    loadCount++
                    Result.success(it)
                },
                primeCookiesOnIo = { listOf(mapUrl to "mc_map_sid=fresh_sid; Path=/map; HttpOnly") },
            )
            drainMainUntil { host.state.value.loadedLogicalUrl != null }
            client.onPageStarted(recordingView, mapUrl, null)
            client.onPageFinished(recordingView, mapUrl)
            assertTrue("Initial globe must reach ready state", host.state.value.isMapReady)
            assertEquals(0, recordingView.clearCacheCalls.size)
            assertEquals(1, loadCount)

            // 1. Post-ready HTTP 404 on stale lazy indoor chunk MUST trigger clearCache(true) + guarded reload ONCE
            client.onReceivedHttpError(
                recordingView,
                mockRequest("http://127.0.0.1:6322/map/dist/chunks/mc-virtual_lazy-indoor-NDG53CWA.js", isMainFrame = false),
                WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))),
            )
            drainMainUntil { loadCount >= 2 && recordingView.clearCacheCalls.size >= 1 }
            assertEquals(listOf(true), recordingView.clearCacheCalls)
            assertEquals(2, loadCount)

            // Bring page back to ready after reload
            client.onPageStarted(recordingView, mapUrl, null)
            client.onPageFinished(recordingView, mapUrl)
            assertTrue(host.state.value.isMapReady)

            // 2. A second chunk 404 within the 5-minute guard window MUST NOT trigger an infinite reload loop
            client.onReceivedHttpError(
                recordingView,
                mockRequest("http://127.0.0.1:6322/map/dist/chunks/mc-virtual_lazy-scene-O6K4QFYX.js", isMainFrame = false),
                WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))),
            )
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Must NOT loop-reload within 5-minute window", 2, loadCount)
            assertEquals("Must NOT clear cache a second time within 5-minute window", 1, recordingView.clearCacheCalls.size)

            // 3. Explicit manualRecoverRenderer() MUST call clearCache(true) and reload cleanly
            host.manualRecoverRenderer()
            drainMainUntil { loadCount >= 3 && recordingView.clearCacheCalls.size >= 2 }
            assertEquals(listOf(true, true), recordingView.clearCacheCalls)
            assertEquals(3, loadCount)
            assertEquals(MapWebViewHealth.RECOVERING, host.state.value.health)
            assertTrue(host.state.value.isWarming)
        } finally {
            host.destroy()
        }
    }

    private fun drainMainUntil(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000L
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
    }

    private fun mockRequest(url: String, isMainFrame: Boolean): WebResourceRequest {
        val req = mockk<WebResourceRequest>(relaxed = true)
        every { req.url } returns Uri.parse(url)
        every { req.isForMainFrame } returns isMainFrame
        return req
    }

    private class CacheRecordingWebView(context: Context) : WebView(context) {
        val clearCacheCalls = mutableListOf<Boolean>()

        override fun clearCache(includeDiskFiles: Boolean) {
            clearCacheCalls += includeDiskFiles
            super.clearCache(includeDiskFiles)
        }

        override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
            when {
                script == SafeWebViewProxyHelper.WEBGL_CAPABILITY_PROBE_JS ->
                    resultCallback?.onReceiveValue("\"webgl2\"")
                script == SafeWebViewProxyHelper.STYLESHEET_SANITY_PROBE_JS ->
                    resultCallback?.onReceiveValue("\"3,3,240\"")
                script.contains("__MC_READY__") ->
                    resultCallback?.onReceiveValue("\"1\"")
                else ->
                    resultCallback?.onReceiveValue("null")
            }
        }
    }
}
