package com.companion.space.core

import android.content.Context
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.companion.space.BuildConfig
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.feature.map.GpsOverlayCollapseTrigger
import com.companion.space.feature.map.MapGpsHudPolicy
import com.companion.space.ui.components.FloatingNavIslandMetrics
import com.companion.space.feature.map.MapTopSegment
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.feature.map.RetainedMapWebViewHost
import com.companion.space.ui.components.SafeWebViewOriginGuard
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Targeted contract & Robolectric regression suite for v1.0.0-beta.5 map hardening:
 * 1. Explicit `CookieManager.flush()` before `WebView.loadUrl` so MapLibre blob Web Workers
 *    carry valid `mc_map_sid` cookies on their very first tile batch.
 * 2. Strict `/map/` main-document cache revalidation (`Cache-Control: no-cache`) without
 *    breaking versioned JS/CSS (`?v=4.2.0`) or vector/raster tile caching.
 * 3. Collapsible live-globe GPS HUD policy, 360dp/large-font responsive privacy badge rule,
 *    compact pill labels, and complete accessibility descriptions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Beta5MapHardeningTest {

    private val noOpHaptics = object : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
    }

    @Test
    fun versionBump_matchesCurrentReleaseBuild() {
        assertEquals(10102, BuildConfig.VERSION_CODE)
        assertTrue(
            "Expected versionName starting with 1.1.2, got ${BuildConfig.VERSION_NAME}",
            BuildConfig.VERSION_NAME.startsWith("1.1.2"),
        )
    }

    @Test
    fun mapMainDocumentMatcher_onlyMatchesMainFrameMapHtmlAndPreservesSubResources() {
        // Positive cases: main-frame /map entry & HTML documents
        assertTrue(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/map/?token=abc&embed=android&theme=light",
                isForMainFrame = true,
            ),
        )
        assertTrue(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/map?token=abc",
                isForMainFrame = true,
            ),
        )
        assertTrue(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/map/index.html?v=4.2.0",
                isForMainFrame = true,
            ),
        )
        assertTrue(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/MAP/index.htm#lat=31.2&lng=121.4",
                isForMainFrame = true,
            ),
        )

        // Negative cases: sub-resources, versioned JS/CSS, tiles, API JSON, non-map main frames
        assertFalse(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/map/?token=abc",
                isForMainFrame = false,
            ),
        )
        assertFalse(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/map/js/mobile-ux-controller.js?v=4.2.0",
                isForMainFrame = false,
            ),
        )
        assertFalse(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/map/css/mobile-responsive.css?v=4.2.0",
                isForMainFrame = false,
            ),
        )
        assertFalse(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/map/api/tiles/vector/12/3422/1677.pbf",
                isForMainFrame = false,
            ),
        )
        assertFalse(
            SafeWebViewProxyHelper.isMapMainDocumentRequest(
                url = "http://192.168.1.10:6322/native/game/room_42",
                isForMainFrame = true,
            ),
        )

        assertEquals(
            mapOf("Cache-Control" to "no-cache"),
            SafeWebViewProxyHelper.buildMainDocumentLoadHeaders(
                "http://192.168.1.10:6322/map/?token=abc&embed=android&theme=dark",
            ),
        )
        assertTrue(
            SafeWebViewProxyHelper.buildMainDocumentLoadHeaders(
                "http://192.168.1.10:6322/native/game/room_42",
            ).isEmpty(),
        )
    }

    @Test
    fun resourceInterceptor_revalidatesMapMainHtmlOnlyAndPreservesVersionedAssetAndTileCaches() {
        val server = MockWebServer()
        server.start()
        try {
            val mapEntryUrl = server.url("/map/?token=tok_b5&embed=android&theme=dark").toString()
            val trustedOrigin = SafeWebViewOriginGuard.extractOrigin(mapEntryUrl)
            val interceptor = SafeWebViewResourceInterceptor(
                okHttpClient = OkHttpClient(),
                bearerTokenProvider = { "bearer_tok_b5" },
            )

            // 1. Main /map/ HTML document: sends Cache-Control: no-cache and enforces no-cache response
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/html; charset=utf-8")
                    .addHeader("Cache-Control", "public, max-age=3600")
                    .setBody("<!doctype html><html><body>v4.2.0</body></html>"),
            )
            val htmlRes = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = mapEntryUrl,
                method = "GET",
                isForMainFrame = true,
            )
            assertNotNull(htmlRes)
            assertEquals(200, htmlRes!!.statusCode)
            assertEquals("text/html", htmlRes.mimeType)
            assertEquals("no-cache, must-revalidate", htmlRes.headers["Cache-Control"])
            assertEquals("no-cache", htmlRes.headers["Pragma"])
            val recordedHtmlReq = server.takeRequest()
            assertEquals("no-cache", recordedHtmlReq.getHeader("Cache-Control"))
            assertEquals("Bearer bearer_tok_b5", recordedHtmlReq.getHeader("Authorization"))

            // 2. Versioned JS asset (?v=4.2.0): NO no-cache forced, upstream cache header preserved!
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/javascript; charset=utf-8")
                    .addHeader("Cache-Control", "public, max-age=31536000, immutable")
                    .setBody("console.log('map v4.2.0');"),
            )
            val jsUrl = server.url("/map/js/mobile-ux-controller.js?v=4.2.0").toString()
            val jsRes = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = jsUrl,
                method = "GET",
                isForMainFrame = false,
            )
            assertNotNull(jsRes)
            assertEquals("public, max-age=31536000, immutable", jsRes!!.headers["Cache-Control"])
            val recordedJsReq = server.takeRequest()
            assertNull(
                "Versioned JS must NOT attach Cache-Control: no-cache",
                recordedJsReq.getHeader("Cache-Control"),
            )

            // 3. Vector tile (.pbf): NO no-cache forced, upstream tile cache preserved!
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/x-protobuf")
                    .addHeader("Cache-Control", "public, max-age=86400")
                    .setBody("pbf-bytes"),
            )
            val tileUrl = server.url("/map/api/tiles/vector/12/3422/1677.pbf").toString()
            val tileRes = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = tileUrl,
                method = "GET",
                isForMainFrame = false,
            )
            assertNotNull(tileRes)
            assertEquals("public, max-age=86400", tileRes!!.headers["Cache-Control"])
            val recordedTileReq = server.takeRequest()
            assertNull(
                "Vector tiles must NOT attach Cache-Control: no-cache",
                recordedTileReq.getHeader("Cache-Control"),
            )

            // 4. HTTP 401 on /map/ main HTML still returns strict no-store so broken auth never caches
            server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
            val errRes = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = mapEntryUrl,
                method = "GET",
                isForMainFrame = true,
            )
            assertNotNull(errRes)
            assertTrue(errRes!!.isError)
            assertTrue(errRes.headers["Cache-Control"].orEmpty().contains("no-store"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun retainedMapWebViewHost_flushesPrimedCookiesStrictlyBeforeLoadUrlAndSendsNoCacheHeader() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        val events = Collections.synchronizedList(mutableListOf<String>())
        val loadCompleted = AtomicBoolean(false)
        var recordedLoadUrl: String? = null
        var recordedLoadHeaders: Map<String, String>? = null

        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)

        host.cookieFlushObserverForTest = {
            events += "cookie:flush"
        }
        host.webViewFactoryForTest = { ctx ->
            object : WebView(ctx) {
                override fun loadUrl(url: String) {
                    events += "webview:loadUrl"
                    recordedLoadUrl = url
                    recordedLoadHeaders = emptyMap()
                    loadCompleted.set(true)
                }

                override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) {
                    events += "webview:loadUrl"
                    recordedLoadUrl = url
                    recordedLoadHeaders = additionalHttpHeaders.toMap()
                    loadCompleted.set(true)
                }
            }
        }

        try {
            val baseUrl = "http://127.0.0.1:6322"
            val mapUrl = "$baseUrl/map/?token=sess_b5&embed=android&theme=light"
            val expectedSanitizedUrl = "$baseUrl/map/?embed=android&theme=light"
            host.ensureLoaded(
                rawUrl = mapUrl,
                validateUrlOnIo = { Result.success(it) },
                primeCookiesOnIo = {
                    listOf(baseUrl to "mc_map_sid=sid_beta5_worker_ok; Path=/map; HttpOnly; SameSite=Lax")
                },
                forceReload = true,
            )

            val deadlineMs = System.currentTimeMillis() + 5_000L
            while (!loadCompleted.get() && System.currentTimeMillis() < deadlineMs) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Expected WebView.loadUrl() to be invoked on main looper, events=$events", loadCompleted.get())

            val flushIdx = events.indexOf("cookie:flush")
            val loadIdx = events.indexOf("webview:loadUrl")
            assertTrue("Expected CookieManager.flush() to execute, events=$events", flushIdx >= 0)
            assertTrue("Expected WebView.loadUrl() to execute, events=$events", loadIdx >= 0)
            assertTrue(
                "CookieManager.flush() MUST execute strictly before WebView.loadUrl(), events=$events",
                flushIdx < loadIdx,
            )
            assertEquals(expectedSanitizedUrl, recordedLoadUrl)
            assertFalse(
                "Session token MUST NEVER be leaked in /map/ URL query string",
                recordedLoadUrl.orEmpty().contains("token="),
            )
            assertEquals("no-cache", recordedLoadHeaders?.get("Cache-Control"))

            val persistedCookie = listOf(
                cookieManager.getCookie("$baseUrl/map/").orEmpty(),
                cookieManager.getCookie(baseUrl).orEmpty(),
            ).joinToString("; ")
            assertTrue(
                "Expected primed mc_map_sid cookie to be persisted, got '$persistedCookie'",
                persistedCookie.contains("mc_map_sid=sid_beta5_worker_ok"),
            )
        } finally {
            host.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun mapGpsHudPolicy_usesUnifiedSingleRowHeaderAcrossAllModesAndAdaptsTo360dpAndLargeFonts() {
        // Unified 1-row 48dp header across BOTH live 3D Earth AND native fallback cards (inline 2-row bar retired!)
        assertFalse(MapGpsHudPolicy.shouldShowInlineFullBar(showLiveGlobeLayer = true))
        assertTrue(MapGpsHudPolicy.shouldShowCompactHeaderPill(showLiveGlobeLayer = true))
        assertFalse(
            MapGpsHudPolicy.shouldShowExpandedOverlay(
                showLiveGlobeLayer = true,
                isExpandedInLiveGlobe = false,
            ),
        )
        assertTrue(
            MapGpsHudPolicy.shouldShowExpandedOverlay(
                showLiveGlobeLayer = true,
                isExpandedInLiveGlobe = true,
            ),
        )

        // Native card mode ALSO uses the unified single-row compact pill + on-demand spring overlay (~84dp reclaimed!)
        assertFalse(MapGpsHudPolicy.shouldShowInlineFullBar(showLiveGlobeLayer = false))
        assertTrue(MapGpsHudPolicy.shouldShowCompactHeaderPill(showLiveGlobeLayer = false))
        assertFalse(
            MapGpsHudPolicy.shouldShowExpandedOverlay(
                showLiveGlobeLayer = false,
                isExpandedInLiveGlobe = false,
            ),
        )
        assertTrue(
            MapGpsHudPolicy.shouldShowExpandedOverlay(
                showLiveGlobeLayer = false,
                isExpandedInLiveGlobe = true,
            ),
        )

        assertTrue(FloatingNavIslandMetrics.useMapRail(widthDp = 680, heightDp = 320))
        assertTrue(FloatingNavIslandMetrics.useMapRail(widthDp = 480, heightDp = 279))
        assertFalse(FloatingNavIslandMetrics.useMapRail(widthDp = 320, heightDp = 680))
        assertFalse(FloatingNavIslandMetrics.useMapRail(widthDp = 960, heightDp = 600))
        assertFalse(FloatingNavIslandMetrics.useMapRail(widthDp = 0, heightDp = 0))
        assertEquals(72f, FloatingNavIslandMetrics.railWidth.value, 0f)
        assertEquals(84f, FloatingNavIslandMetrics.bottomClearance(1f).value, 0f)
        assertEquals(96f, FloatingNavIslandMetrics.bottomClearance(2f).value, 0f)

        // 360dp narrow screen & large-font responsive privacy chip guard
        assertTrue(
            MapGpsHudPolicy.shouldUseIconOnlyPrivacyBadge(
                availableWidthDp = 360f,
                fontScale = 1.0f,
                showCompactGpsPill = true,
            ),
        )
        assertTrue(
            MapGpsHudPolicy.shouldUseIconOnlyPrivacyBadge(
                availableWidthDp = 412f,
                fontScale = 1.25f,
                showCompactGpsPill = true,
            ),
        )
        assertFalse(
            MapGpsHudPolicy.shouldUseIconOnlyPrivacyBadge(
                availableWidthDp = 390f,
                fontScale = 1.0f,
                showCompactGpsPill = true,
            ),
        )
        assertFalse(
            MapGpsHudPolicy.shouldUseIconOnlyPrivacyBadge(
                availableWidthDp = 360f,
                fontScale = 1.35f,
                showCompactGpsPill = false,
            ),
        )

        // Compact pill labels cover every telemetry & connectivity state cleanly
        val nowMs = 1_775_000_060_000L
        val healthyTelemetry = LocationLiveTelemetry(
            accuracyMeters = 30.4f,
            satellitesUsed = 51,
            lastSyncedAtMs = nowMs - 10_000L,
            isVpnConnected = true,
            isOnline = true,
        )
        assertEquals(
            "±30m",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = healthyTelemetry,
                snapshot = null,
                isUploading = false,
                isStealthActive = false,
            ),
        )
        assertEquals(
            "上报中",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = healthyTelemetry,
                snapshot = null,
                isUploading = true,
                isStealthActive = false,
            ),
        )
        assertEquals(
            "隐身",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = healthyTelemetry,
                snapshot = null,
                isUploading = false,
                isStealthActive = true,
            ),
        )
        assertEquals(
            "离线",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = healthyTelemetry.copy(isOnline = false),
                snapshot = null,
                isUploading = false,
                isStealthActive = false,
            ),
        )
        assertEquals(
            "±1.5km",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = healthyTelemetry.copy(accuracyMeters = 1520f),
                snapshot = null,
                isUploading = false,
                isStealthActive = false,
            ),
        )
        assertEquals(
            "±12m",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = LocationLiveTelemetry(isVpnConnected = true, isOnline = true),
                snapshot = LocationSnapshot(available = true, accuracyM = 12.2),
                isUploading = false,
                isStealthActive = false,
            ),
        )
        assertEquals(
            "已连",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = LocationLiveTelemetry(isVpnConnected = true, isOnline = true),
                snapshot = null,
                isUploading = false,
                isStealthActive = false,
            ),
        )
        assertEquals(
            "定位",
            MapGpsHudPolicy.formatCompactPillLabel(
                telemetry = LocationLiveTelemetry(isVpnConnected = false, isOnline = true),
                snapshot = null,
                isUploading = false,
                isStealthActive = false,
            ),
        )

        // Complete TalkBack accessibility description reflects live status + toggle state
        val collapsedA11y = MapGpsHudPolicy.buildCompactPillContentDescription(
            telemetry = healthyTelemetry,
            snapshot = null,
            nowMs = nowMs,
            isUploading = false,
            isStealthActive = false,
            isExpanded = false,
        )
        assertTrue(collapsedA11y.contains("±30m"))
        assertTrue(collapsedA11y.contains("51颗卫星"))
        assertTrue(collapsedA11y.contains("Tailscale 已连"))
        assertTrue(collapsedA11y.contains("点击展开"))

        val expandedStealthA11y = MapGpsHudPolicy.buildCompactPillContentDescription(
            telemetry = healthyTelemetry,
            snapshot = null,
            nowMs = nowMs,
            isUploading = false,
            isStealthActive = true,
            isExpanded = true,
        )
        assertTrue(expandedStealthA11y.contains("隐身守护中"))
        assertTrue(expandedStealthA11y.contains("点击收起"))
    }

    @Test
    fun gpsOverlayStateMachine_collapsesAcrossScrimBackTabSwitchLightCardAndLeavePaths() {
        // 1. Toggle in native fallback card ALSO expands on-demand overlay with scrim + predictive back intercept
        val lightCardToggle = MapGpsHudPolicy.reduceOverlayToggle(
            current = MapGpsHudPolicy.GpsOverlayState(),
            showLiveGlobeLayer = false,
        )
        assertTrue(lightCardToggle.isExpanded)
        assertTrue(
            MapGpsHudPolicy.shouldActivateDismissScrimAndBackIntercept(
                showLiveGlobeLayer = false,
                isExpandedInLiveGlobe = lightCardToggle.isExpanded,
                isAnyModalSheetOpen = false,
            ),
        )
        assertFalse(
            MapGpsHudPolicy.shouldActivateDismissScrimAndBackIntercept(
                showLiveGlobeLayer = false,
                isExpandedInLiveGlobe = lightCardToggle.isExpanded,
                isAnyModalSheetOpen = true,
            ),
        )

        // 2. Toggle in live 3D Earth expands overlay and activates transparent scrim + predictive back intercept
        val expanded = MapGpsHudPolicy.reduceOverlayToggle(
            current = MapGpsHudPolicy.GpsOverlayState(),
            showLiveGlobeLayer = true,
        )
        assertTrue(expanded.isExpanded)
        assertTrue(
            MapGpsHudPolicy.shouldActivateDismissScrimAndBackIntercept(
                showLiveGlobeLayer = true,
                isExpandedInLiveGlobe = expanded.isExpanded,
                isAnyModalSheetOpen = false,
            ),
        )
        // Modal sheet takes Back priority whenever open
        assertFalse(
            MapGpsHudPolicy.shouldActivateDismissScrimAndBackIntercept(
                showLiveGlobeLayer = true,
                isExpandedInLiveGlobe = expanded.isExpanded,
                isAnyModalSheetOpen = true,
            ),
        )

        // 3. Every collapse trigger (scrim tap, system Back, tab switch, light card, leave screen, etc.)
        //    cleanly clears isExpanded + pending upload flags.
        val expandedWithUpload = expanded.copy(
            pendingCollapseAfterUpload = true,
            sawUploadInProgress = true,
        )
        for (trigger in GpsOverlayCollapseTrigger.entries) {
            val collapsed = MapGpsHudPolicy.reduceOverlayCollapse(expandedWithUpload, trigger)
            assertFalse("Trigger $trigger must collapse overlay", collapsed.isExpanded)
            assertFalse("Trigger $trigger must clear pendingCollapseAfterUpload", collapsed.pendingCollapseAfterUpload)
            assertFalse("Trigger $trigger must clear sawUploadInProgress", collapsed.sawUploadInProgress)
        }

        // 4. Switching top tabs (地图 <-> 场景 <-> 室内) collapses; re-selecting same tab is a no-op
        val afterMapToScene = MapGpsHudPolicy.reduceSegmentChange(
            current = expandedWithUpload,
            previousSegment = MapTopSegment.MAP,
            nextSegment = MapTopSegment.SCENE,
        )
        assertFalse(afterMapToScene.isExpanded)
        val afterSceneToIndoor = MapGpsHudPolicy.reduceSegmentChange(
            current = expanded,
            previousSegment = MapTopSegment.SCENE,
            nextSegment = MapTopSegment.INDOOR,
        )
        assertFalse(afterSceneToIndoor.isExpanded)
        val afterSameSegment = MapGpsHudPolicy.reduceSegmentChange(
            current = expanded,
            previousSegment = MapTopSegment.MAP,
            nextSegment = MapTopSegment.MAP,
        )
        assertTrue("Re-selecting same segment should not collapse via segment diff", afterSameSegment.isExpanded)

        // 5. Switching live globe visibility (true -> false light card, or false -> true live globe) resets
        assertFalse(
            MapGpsHudPolicy.reduceLiveGlobeVisibilityChange(expandedWithUpload, showLiveGlobeLayer = false).isExpanded,
        )
        assertFalse(
            MapGpsHudPolicy.reduceLiveGlobeVisibilityChange(expandedWithUpload, showLiveGlobeLayer = true).isExpanded,
        )

        // 6. Source contract verification: MapStageScreen wires BackHandler, zIndex(3f) scrim, and lifecycle resets
        val mapScreenFile = listOf(
            File("src/main/java/com/companion/space/feature/map/MapStageScreen.kt"),
            File("app/src/main/java/com/companion/space/feature/map/MapStageScreen.kt"),
        ).firstOrNull { it.isFile }
        assertNotNull("Expected MapStageScreen.kt to exist", mapScreenFile)
        val source = mapScreenFile!!.readText()
        assertTrue(
            "Expected dedicated CompanionPredictiveBackHandler for expanded GPS overlay",
            source.contains("enabled = gpsOverlayBackEnabled") && source.contains("GpsOverlayCollapseTrigger.SYSTEM_BACK"),
        )
        assertTrue("Expected transparent tap-outside scrim at zIndex(3f)", source.contains(".zIndex(3f)") && source.contains("GpsOverlayCollapseTrigger.SCRIM_TAP"))
        assertTrue("Expected top-tab auto-collapse via LaunchedEffect(state.selectedSegment)", source.contains("LaunchedEffect(state.selectedSegment)"))
        assertTrue("Expected leave-screen ON_STOP / onDispose collapse", source.contains("Lifecycle.Event.ON_STOP") && source.contains("GpsOverlayCollapseTrigger.LEAVE_SCREEN"))
    }

    @Test
    fun silent401Recovery_skipsAuthRefreshedJsWhenCookiesEmptyOrFailed_andInjectsOnlyWhenValidCookiesReturned() {
        // Pure helper contract checks
        assertFalse(
            RetainedMapWebViewHelper.shouldNotifyWebViewAuthRefreshed(
                refreshSucceeded = true,
                freshCookies = emptyList(),
            ),
        )
        assertFalse(
            RetainedMapWebViewHelper.shouldNotifyWebViewAuthRefreshed(
                refreshSucceeded = true,
                freshCookies = listOf("http://127.0.0.1:6322" to "   ", "" to "mc_map_sid=abc"),
            ),
        )
        assertFalse(
            RetainedMapWebViewHelper.shouldNotifyWebViewAuthRefreshed(
                refreshSucceeded = false,
                freshCookies = listOf("http://127.0.0.1:6322" to "mc_map_sid=abc; Path=/map"),
            ),
        )
        assertTrue(
            RetainedMapWebViewHelper.shouldNotifyWebViewAuthRefreshed(
                refreshSucceeded = true,
                freshCookies = listOf("http://127.0.0.1:6322" to "mc_map_sid=abc; Path=/map"),
            ),
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        val evaluatedScripts = Collections.synchronizedList(mutableListOf<String>())
        val loadCompleted = AtomicBoolean(false)

        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)

        host.webViewFactoryForTest = { ctx ->
            object : WebView(ctx) {
                override fun loadUrl(url: String) {
                    loadCompleted.set(true)
                }

                override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) {
                    loadCompleted.set(true)
                }

                override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
                    evaluatedScripts += script
                    resultCallback?.onReceiveValue(null)
                }
            }
        }

        try {
            val baseUrl = "http://127.0.0.1:6322"
            val mapUrl = "$baseUrl/map/?token=sess_init&embed=android&theme=dark"
            host.ensureLoaded(
                rawUrl = mapUrl,
                validateUrlOnIo = { Result.success(it) },
                primeCookiesOnIo = {
                    listOf(baseUrl to "mc_map_sid=initial_sid; Path=/map; HttpOnly")
                },
                forceReload = true,
            )
            val loadDeadline = System.currentTimeMillis() + 5_000L
            while (!loadCompleted.get() && System.currentTimeMillis() < loadDeadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Expected initial map load to complete", loadCompleted.get())

            // Bring host into ready state (sub-resource 401 path)
            host.markMapReadyFromJs()
            assertTrue(host.state.value.isMapReady)
            evaluatedScripts.clear()

            // Case A: Silent 401 refresh returns empty cookies -> MUST NOT inject AUTH_REFRESHED_JS!
            val emptyRecoveryDone = AtomicBoolean(false)
            host.bindScreenCallbacks(
                onOpenNativeSubView = {},
                onRequestLocationSync = {},
                onFeedback = {},
                onRecoverAuthOnIo = {
                    emptyRecoveryDone.set(true)
                    null to emptyList()
                },
            )
            assertTrue(
                "First 401 recovery attempt must acquire slot",
                host.triggerAuthRecoveryOn401(isMainFrame = false, allowResetOnSilentSuccess = true),
            )
            val emptyDeadline = System.currentTimeMillis() + 5_000L
            while ((host.auth401Tracker.isInFlight() || !emptyRecoveryDone.get()) &&
                System.currentTimeMillis() < emptyDeadline
            ) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(emptyRecoveryDone.get())
            assertFalse(
                "AUTH_REFRESHED_JS MUST NOT be injected when silent 401 refresh returns empty cookies! scripts=$evaluatedScripts",
                evaluatedScripts.any { it.contains("__MC_ON_AUTH_REFRESHED__") },
            )
            assertTrue(
                "Expected safe failure notification (AUTH_REFRESH_FAILED_JS) on empty refresh",
                evaluatedScripts.any { it.contains("__MC_ON_AUTH_REFRESH_FAILED__") },
            )
            assertEquals(
                "Failed empty refresh must keep attempt counted (no reset) for cooldown/backoff",
                1,
                host.auth401Tracker.recentAttemptCount(),
            )
            assertFalse(
                "Immediate retry during cooldown after failed refresh must be blocked",
                host.triggerAuthRecoveryOn401(isMainFrame = false, allowResetOnSilentSuccess = true),
            )

            // Case B: Silent 401 refresh throws exception -> MUST NOT inject AUTH_REFRESHED_JS!
            host.auth401Tracker.reset()
            evaluatedScripts.clear()
            val errorRecoveryDone = AtomicBoolean(false)
            host.bindScreenCallbacks(
                onOpenNativeSubView = {},
                onRequestLocationSync = {},
                onFeedback = {},
                onRecoverAuthOnIo = {
                    errorRecoveryDone.set(true)
                    throw IllegalStateException("revoked session token")
                },
            )
            assertTrue(host.triggerAuthRecoveryOn401(isMainFrame = false, allowResetOnSilentSuccess = true))
            val errDeadline = System.currentTimeMillis() + 5_000L
            while ((host.auth401Tracker.isInFlight() || !errorRecoveryDone.get()) &&
                System.currentTimeMillis() < errDeadline
            ) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertFalse(
                "AUTH_REFRESHED_JS MUST NOT be injected when refresh throws! scripts=$evaluatedScripts",
                evaluatedScripts.any { it.contains("__MC_ON_AUTH_REFRESHED__") },
            )
            assertTrue(
                "Expected AUTH_REFRESH_FAILED_JS when refresh throws",
                evaluatedScripts.any { it.contains("__MC_ON_AUTH_REFRESH_FAILED__") },
            )

            // Case C: Silent 401 refresh returns valid fresh cookie -> applies cookie & injects AUTH_REFRESHED_JS!
            host.auth401Tracker.reset()
            evaluatedScripts.clear()
            val validRecoveryDone = AtomicBoolean(false)
            host.bindScreenCallbacks(
                onOpenNativeSubView = {},
                onRequestLocationSync = {},
                onFeedback = {},
                onRecoverAuthOnIo = {
                    validRecoveryDone.set(true)
                    mapUrl to listOf(baseUrl to "mc_map_sid=refreshed_sid_b5; Path=/map; HttpOnly")
                },
            )
            assertTrue(host.triggerAuthRecoveryOn401(isMainFrame = false, allowResetOnSilentSuccess = true))
            val okDeadline = System.currentTimeMillis() + 5_000L
            while ((host.auth401Tracker.isInFlight() || !validRecoveryDone.get()) &&
                System.currentTimeMillis() < okDeadline
            ) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(
                "Expected AUTH_REFRESHED_JS when valid fresh cookies are returned, scripts=$evaluatedScripts",
                evaluatedScripts.any { it.contains("__MC_ON_AUTH_REFRESHED__") },
            )
            assertFalse(
                "AUTH_REFRESH_FAILED_JS must NOT fire on successful cookie refresh",
                evaluatedScripts.any { it.contains("__MC_ON_AUTH_REFRESH_FAILED__") },
            )
            assertEquals(
                "Successful silent refresh with allowResetOnSilentSuccess must reset tracker",
                0,
                host.auth401Tracker.recentAttemptCount(),
            )
            val refreshedCookie = listOf(
                cookieManager.getCookie("$baseUrl/map/").orEmpty(),
                cookieManager.getCookie(baseUrl).orEmpty(),
            ).joinToString("; ")
            assertTrue(
                "Expected refreshed cookie to be applied, got '$refreshedCookie'",
                refreshedCookie.contains("mc_map_sid=refreshed_sid_b5"),
            )
        } finally {
            host.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun resourceInterceptor_forwardsEtagAndConditionalHeadersForNonImmutableAndMainDocOnly() {
        // Pure helper unit assertions
        assertTrue(SafeWebViewProxyHelper.isImmutableCacheControl("public, max-age=31536000, immutable"))
        assertTrue(SafeWebViewProxyHelper.isImmutableCacheControl("IMMUTABLE"))
        assertFalse(SafeWebViewProxyHelper.isImmutableCacheControl("no-cache, must-revalidate"))
        assertFalse(SafeWebViewProxyHelper.isImmutableCacheControl("public, max-age=86400"))
        assertFalse(SafeWebViewProxyHelper.isImmutableCacheControl(null))

        val server = MockWebServer()
        server.start()
        try {
            val mapEntryUrl = server.url("/map/?token=tok_etag&embed=android&theme=dark").toString()
            val trustedOrigin = SafeWebViewOriginGuard.extractOrigin(mapEntryUrl)
            val interceptor = SafeWebViewResourceInterceptor(
                okHttpClient = OkHttpClient(),
                bearerTokenProvider = { "bearer_etag" },
            )

            // 1. /map/ main document: pairs Cache-Control: no-cache, must-revalidate with ETag/Last-Modified/Vary,
            //    and intentionally does NOT forward raw If-None-Match to avoid bodyless 304 in WebView.
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/html; charset=utf-8")
                    .addHeader("Cache-Control", "no-cache")
                    .addHeader("ETag", "W/\"map-html-v420\"")
                    .addHeader("Last-Modified", "Wed, 09 Dec 2026 12:00:00 GMT")
                    .addHeader("Vary", "Accept-Encoding")
                    .setBody("<!doctype html><html><body>v4.2.0</body></html>"),
            )
            val mainDoc = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = mapEntryUrl,
                method = "GET",
                requestHeaders = mapOf("If-None-Match" to "W/\"map-html-v420\""),
                isForMainFrame = true,
            )
            assertNotNull(mainDoc)
            assertEquals("no-cache, must-revalidate", mainDoc!!.headers["Cache-Control"])
            assertEquals("no-cache", mainDoc.headers["Pragma"])
            assertEquals("W/\"map-html-v420\"", mainDoc.headers["ETag"])
            assertEquals("Wed, 09 Dec 2026 12:00:00 GMT", mainDoc.headers["Last-Modified"])
            assertEquals("Accept-Encoding", mainDoc.headers["Vary"])
            val recordedMainReq = server.takeRequest()
            assertEquals("no-cache", recordedMainReq.getHeader("Cache-Control"))
            assertNull(
                "Outbound request must not forward raw If-None-Match to avoid empty-body 304 in WebView",
                recordedMainReq.getHeader("If-None-Match"),
            )

            // 2. Non-immutable static JS asset: forwards ETag, Last-Modified, Vary and preserves Cache-Control
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/javascript; charset=utf-8")
                    .addHeader("Cache-Control", "no-cache")
                    .addHeader("ETag", "\"js-unversioned-42\"")
                    .addHeader("Last-Modified", "Wed, 09 Dec 2026 11:30:00 GMT")
                    .addHeader("Vary", "Origin")
                    .setBody("export const ok = true;"),
            )
            val nonImmutableJs = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = server.url("/map/js/unversioned-helper.js").toString(),
                method = "GET",
                isForMainFrame = false,
            )
            assertNotNull(nonImmutableJs)
            assertEquals("no-cache", nonImmutableJs!!.headers["Cache-Control"])
            assertEquals("\"js-unversioned-42\"", nonImmutableJs.headers["ETag"])
            assertEquals("Wed, 09 Dec 2026 11:30:00 GMT", nonImmutableJs.headers["Last-Modified"])
            assertEquals("Origin", nonImmutableJs.headers["Vary"])
            server.takeRequest()

            // 3. Immutable version-pinned JS (?v=4.2.0): preserves immutable Cache-Control and omits ETag/Last-Modified
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/javascript; charset=utf-8")
                    .addHeader("Cache-Control", "public, max-age=31536000, immutable")
                    .addHeader("ETag", "\"js-immutable-420\"")
                    .addHeader("Last-Modified", "Wed, 09 Dec 2026 10:00:00 GMT")
                    .setBody("console.log('immutable');"),
            )
            val immutableJs = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = server.url("/map/js/mobile-ux-controller.js?v=4.2.0").toString(),
                method = "GET",
                isForMainFrame = false,
            )
            assertNotNull(immutableJs)
            assertEquals("public, max-age=31536000, immutable", immutableJs!!.headers["Cache-Control"])
            assertNull("Immutable asset does not need ETag revalidation header", immutableJs.headers["ETag"])
            assertNull("Immutable asset does not need Last-Modified header", immutableJs.headers["Last-Modified"])
            server.takeRequest()

            // 4. Error response (401) and bypassCache never forward ETag/Last-Modified/Vary
            server.enqueue(
                MockResponse()
                    .setResponseCode(401)
                    .addHeader("ETag", "\"err-etag\"")
                    .addHeader("Last-Modified", "Wed, 09 Dec 2026 12:00:00 GMT")
                    .addHeader("Vary", "Authorization")
                    .setBody("unauthorized"),
            )
            val errRes = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = server.url("/map/js/unversioned-helper.js").toString(),
                method = "GET",
                isForMainFrame = false,
            )
            assertNotNull(errRes)
            assertTrue(errRes!!.isError)
            assertNull("Error responses must never forward ETag", errRes.headers["ETag"])
            assertNull("Error responses must never forward Last-Modified", errRes.headers["Last-Modified"])
            assertNull("Error responses must never forward Vary", errRes.headers["Vary"])
            server.takeRequest()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun retainedMapWebViewHelper_setThemeScriptSyncsSolidAndQuietAccentTokens() {
        val script = RetainedMapWebViewHelper.buildSetThemeScript(
            isDark = false,
            accentHex = "#2D6A4F",
            accentSoftHex = "#E3F0E8",
            surfaceHex = "#EEF3EE",
        )
        assertTrue(script.contains("'--mc-accent',p.accent"))
        assertTrue(script.contains("'--mc-accent-solid',p.accent"))
        assertTrue(script.contains("'--mc-accent-soft',p.accentSoft"))
        assertTrue(script.contains("'--mc-accent-quiet',p.accentSoft"))
        assertTrue(script.contains("accent:'#2D6A4F'"))
        assertTrue(script.contains("accentSoft:'#E3F0E8'"))
    }

    @Test
    fun retainedMapWebViewHelper_handleBackJsDismissesOpenMapPlacePopoverFallback() {
        val js = RetainedMapWebViewHelper.HANDLE_BACK_JS
        assertTrue(js.contains("window.__MC_HANDLE_BACK__==='function'&&window.__MC_HANDLE_BACK__()"))
        assertTrue(js.contains("#map-place-popover.is-open"))
        assertTrue(js.contains("#btn-close-popover"))
    }
}
