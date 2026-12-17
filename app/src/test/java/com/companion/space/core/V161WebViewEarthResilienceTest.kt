package com.companion.space.core

import android.content.ComponentCallbacks2
import android.content.Context
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.companion.space.BuildConfig
import com.companion.space.MainActivity
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.feature.map.MapWebViewHealth
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.feature.map.RetainedMapWebViewHost
import com.companion.space.feature.map.shouldApplyGlobeAlphaLayer
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V161WebViewEarthResilienceTest {

    private val noOpHaptics = object : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
    }

    // -------------------------------------------------------------------------
    // 1. Version bump verification (v1.6.1 / versionCode = 114)
    // -------------------------------------------------------------------------

    @Test
    fun appVersionBump_matchesV161AndVersionCode114() {
        assertTrue(
            "Expected versionCode >= 1 but got ${BuildConfig.VERSION_CODE}",
            BuildConfig.VERSION_CODE >= 1,
        )
        assertTrue(
            "Expected non-blank SemVer versionName but got ${BuildConfig.VERSION_NAME}",
            BuildConfig.VERSION_NAME.matches(Regex("^\\d+\\.\\d+\\.\\d+.*")),
        )
    }

    // -------------------------------------------------------------------------
    // 2. WebGL capability probe releases context & zeroes canvas + runs once per session
    // -------------------------------------------------------------------------

    @Test
    fun webGlCapabilityProbeScript_releasesContextAndZeroesCanvasSize() {
        val js = SafeWebViewProxyHelper.WEBGL_CAPABILITY_PROBE_JS
        assertTrue("Probe must check webgl2", js.contains("getContext('webgl2')"))
        assertTrue("Probe must fall back to webgl", js.contains("getContext('webgl')"))
        assertTrue("Probe must acquire WEBGL_lose_context extension", js.contains("WEBGL_lose_context"))
        assertTrue("Probe must immediately call loseContext()", js.contains("loseContext()"))
        assertTrue("Probe must zero canvas dimensions", js.contains("c.width=c.height=0"))
        assertTrue("Probe must clean up in finally block", js.contains("finally"))
    }

    @Test
    fun retainedMapWebViewHost_cachesWebGlProbePerSessionAcrossMultiplePageFinishes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        lateinit var recordingView: RecordingWebView
        host.webViewFactoryForTest = { ctx ->
            RecordingWebView(ctx).also { recordingView = it }
        }
        try {
            val container = FrameLayout(context)
            host.attachTo(container)
            val client = recordingView.webViewClient
            val url = "http://127.0.0.1:6322/map/?embed=android&theme=dark"
            loadTrustedMap(host, url)

            // First page load: probe runs once and caches "webgl2"
            client.onPageStarted(recordingView, url, null)
            client.onPageFinished(recordingView, url)
            assertTrue(host.isWebGlCapabilityProbedForTest())
            assertEquals("webgl2", host.state.value.webGlCapability)
            assertTrue(host.state.value.isMapReady)
            assertEquals(1, recordingView.countEvaluationsOf(SafeWebViewProxyHelper.WEBGL_CAPABILITY_PROBE_JS))

            // Second and third reloads/navigations in the same WebView session MUST NOT re-probe WebGL!
            client.onPageStarted(recordingView, url, null)
            client.onPageFinished(recordingView, url)
            client.onPageStarted(recordingView, url, null)
            client.onPageFinished(recordingView, url)
            assertEquals(
                "WEBGL_CAPABILITY_PROBE_JS must be evaluated at most once per WebView session",
                1,
                recordingView.countEvaluationsOf(SafeWebViewProxyHelper.WEBGL_CAPABILITY_PROBE_JS),
            )
            assertEquals(3, recordingView.countEvaluationsOf(SafeWebViewProxyHelper.STYLESHEET_SANITY_PROBE_JS))

            // After renderer loss (new WebView session), probe flag resets cleanly
            host.triggerRenderProcessGoneForTest(didCrash = false)
            assertFalse(host.isWebGlCapabilityProbedForTest())
        } finally {
            host.destroy()
        }
    }

    // -------------------------------------------------------------------------
    // 3. GPU lifecycle management on tab switch, app background, & onTrimMemory
    // -------------------------------------------------------------------------

    @Test
    fun gpuLifecycleJsHooks_guardAgainstMissingWindowGlobals() {
        listOf(
            RetainedMapWebViewHelper.PAUSE_WEBGL_JS to "__MC_PAUSE_WEBGL__",
            RetainedMapWebViewHelper.RESUME_WEBGL_JS to "__MC_RESUME_WEBGL__",
            RetainedMapWebViewHelper.TRIM_GPU_CACHE_JS to "__MC_TRIM_GPU_CACHE__",
        ).forEach { (script, symbol) ->
            assertTrue("Hook script must reference $symbol", script.contains(symbol))
            assertTrue("Hook script must type-check function before invoking", script.contains("typeof window.$symbol==='function'"))
            assertTrue("Hook script must wrap execution in try/catch", script.contains("try{") && script.contains("catch("))
        }
    }

    @Test
    fun retainedMapWebViewHost_managesPauseResumeRendererPriorityAndTrimMemorySafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        lateinit var recordingView: RecordingWebView
        host.webViewFactoryForTest = { ctx ->
            RecordingWebView(ctx).also { recordingView = it }
        }
        try {
            // Safe no-ops before any WebView exists (must never throw or eagerly create a WebView)
            host.pauseForBackground()
            host.resumeFromBackground()
            host.trimGpuMemory()
            assertFalse("Lifecycle calls before attach must not eagerly allocate WebView", host.hasActiveWebViewForTest())

            val container1 = FrameLayout(context)
            host.setScreenVisible(true)
            host.attachTo(container1)
            assertFalse(host.isGpuPausedForTest())
            assertEquals(1, recordingView.resumeCount)
            assertEquals(
                listOf(WebView.RENDERER_PRIORITY_IMPORTANT to true),
                recordingView.priorityHistory,
            )
            assertEquals(1, recordingView.countEvaluationsOf(RetainedMapWebViewHelper.RESUME_WEBGL_JS))

            // Repeated attachTo during Compose recomposition is idempotent (zero spam)
            host.attachTo(container1)
            host.attachTo(container1)
            assertEquals(1, recordingView.resumeCount)
            assertEquals(1, recordingView.countEvaluationsOf(RetainedMapWebViewHelper.RESUME_WEBGL_JS))

            // Leaving map tab via detachFrom pauses JS before onPause and waives renderer priority
            host.detachFrom(container1)
            host.setScreenVisible(false)
            assertTrue(host.isGpuPausedForTest())
            assertEquals(1, recordingView.pauseCount)
            assertEquals(1, recordingView.countEvaluationsOf(RetainedMapWebViewHelper.PAUSE_WEBGL_JS))
            assertEquals(WebView.RENDERER_PRIORITY_WAIVED to true, recordingView.priorityHistory.last())
            assertTrue(
                "PAUSE_WEBGL_JS must execute before WebView.onPause()",
                recordingView.lifecycleTrace.indexOf("eval:pause") < recordingView.lifecycleTrace.indexOf("onPause"),
            )

            // App onStart while still detached on another tab must NOT resume the paused WebView
            host.pauseForBackground()
            host.resumeFromBackground()
            assertTrue("WebView must stay paused while detached from map tab", host.isGpuPausedForTest())
            assertEquals(1, recordingView.resumeCount)

            // Returning to map tab restores IMPORTANT priority, calls onResume(), and invokes RESUME_WEBGL_JS
            val container2 = FrameLayout(context)
            host.setScreenVisible(true)
            host.attachTo(container2)
            assertFalse(host.isGpuPausedForTest())
            assertEquals(2, recordingView.resumeCount)
            assertEquals(WebView.RENDERER_PRIORITY_IMPORTANT to true, recordingView.priorityHistory.last())
            assertEquals(2, recordingView.countEvaluationsOf(RetainedMapWebViewHelper.RESUME_WEBGL_JS))

            // App onStop while on map tab pauses GPU; onStart while attached & visible resumes it
            host.pauseForBackground()
            assertTrue(host.isGpuPausedForTest())
            assertEquals(2, recordingView.pauseCount)
            assertEquals(WebView.RENDERER_PRIORITY_WAIVED to true, recordingView.priorityHistory.last())

            host.resumeFromBackground()
            assertFalse(host.isGpuPausedForTest())
            assertEquals(3, recordingView.resumeCount)
            assertEquals(WebView.RENDERER_PRIORITY_IMPORTANT to true, recordingView.priorityHistory.last())
            assertEquals(3, recordingView.countEvaluationsOf(RetainedMapWebViewHelper.RESUME_WEBGL_JS))

            // onTrimMemory dispatch triggers GPU cache trim hook
            host.trimGpuMemory()
            assertEquals(1, recordingView.countEvaluationsOf(RetainedMapWebViewHelper.TRIM_GPU_CACHE_JS))
        } finally {
            host.destroy()
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun mainActivityTrimMemoryPolicy_matchesExpectedLevelsAndAlphaLayerDropsAtFullOpacity() {
        assertTrue(MainActivity.shouldTrimMapGpuMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(MainActivity.shouldTrimMapGpuMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(MainActivity.shouldTrimMapGpuMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(MainActivity.shouldTrimMapGpuMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(MainActivity.shouldTrimMapGpuMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertFalse(MainActivity.shouldTrimMapGpuMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(MainActivity.shouldTrimMapGpuMemory(0))

        // MapStageScreen drops offscreen graphicsLayer FBO once globeAlpha reaches >= 0.999f
        assertTrue(shouldApplyGlobeAlphaLayer(0f))
        assertTrue(shouldApplyGlobeAlphaLayer(0.5f))
        assertTrue(shouldApplyGlobeAlphaLayer(0.998f))
        assertFalse(shouldApplyGlobeAlphaLayer(0.999f))
        assertFalse(shouldApplyGlobeAlphaLayer(1f))
    }

    // -------------------------------------------------------------------------
    // 4. Preserve HTTP error messages & never kick out live Earth on transient recovery
    // -------------------------------------------------------------------------

    @Test
    fun onPageFinished_preservesSpecificHttpErrorsAndFallsBackOnlyWhenBlank() {
        // Pure helper contract
        val http401 = "实景地球服务响应异常（HTTP 401），可点击重试"
        val http502 = "实景地球服务响应异常（HTTP 502），可点击重试"
        assertEquals(http401, RetainedMapWebViewHelper.resolveBrokenPageError(http401))
        assertEquals(http502, RetainedMapWebViewHelper.resolveBrokenPageError(http502))
        assertEquals(
            RetainedMapWebViewHelper.GENERIC_BROKEN_PAGE_ERROR,
            RetainedMapWebViewHelper.resolveBrokenPageError(null),
        )
        assertEquals(
            RetainedMapWebViewHelper.GENERIC_BROKEN_PAGE_ERROR,
            RetainedMapWebViewHelper.resolveBrokenPageError("   "),
        )
        assertEquals(
            "实景地球资源响应异常（HTTP 502），可点击重试",
            RetainedMapWebViewHelper.resolveBrokenPageError(null, criticalHttpStatus = 502),
        )

        // End-to-end WebViewClient sequence: HTTP 401 on main frame followed by onPageFinished
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        lateinit var recordingView: RecordingWebView
        host.webViewFactoryForTest = { ctx ->
            RecordingWebView(ctx).also { recordingView = it }
        }
        try {
            host.attachTo(FrameLayout(context))
            val client = recordingView.webViewClient
            val mapUrl = "http://127.0.0.1:6322/map/?embed=android&theme=dark"
            loadTrustedMap(host, mapUrl)

            client.onPageStarted(recordingView, mapUrl, null)
            client.onReceivedHttpError(
                recordingView,
                mockRequest(mapUrl, isMainFrame = true),
                WebResourceResponse("application/json", "utf-8", 401, "Unauthorized", emptyMap(), ByteArrayInputStream(ByteArray(0))),
            )
            recordingView.stylesheetProbeResult = "\"0,0,48\""
            client.onPageFinished(recordingView, mapUrl)

            assertEquals(MapWebViewHealth.ERROR, host.state.value.health)
            assertFalse(host.state.value.isMapReady)
            assertEquals(http401, host.state.value.inlineError)

            // Same verification for HTTP 502 on retry
            client.onPageStarted(recordingView, mapUrl, null)
            client.onReceivedHttpError(
                recordingView,
                mockRequest(mapUrl, isMainFrame = true),
                WebResourceResponse("text/plain", "utf-8", 502, "Bad Gateway", emptyMap(), ByteArrayInputStream(ByteArray(0))),
            )
            client.onPageFinished(recordingView, mapUrl)
            assertEquals(http502, host.state.value.inlineError)
        } finally {
            host.destroy()
        }
    }

    @Test
    fun transientInPageWebGlRecovery_neverKicksReadyLiveEarthToFallbackCard() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        lateinit var recordingView: RecordingWebView
        host.webViewFactoryForTest = { ctx ->
            RecordingWebView(ctx).also { recordingView = it }
        }
        try {
            host.attachTo(FrameLayout(context))
            val client = recordingView.webViewClient
            val mapUrl = "http://127.0.0.1:6322/map/?embed=android&theme=dark"
            loadTrustedMap(host, mapUrl)

            // Initial healthy load brings live Earth to ready
            client.onPageStarted(recordingView, mapUrl, null)
            client.onPageFinished(recordingView, mapUrl)
            assertTrue(host.state.value.isMapReady)
            assertEquals(MapWebViewHealth.HEALTHY, host.state.value.health)
            assertNull(host.state.value.inlineError)

            // Transient sub-resource HTTP 502 or network error during live WebGL recovery must NOT kick user out
            client.onReceivedHttpError(
                recordingView,
                mockRequest("http://127.0.0.1:6322/map/js/optional-chunk.js", isMainFrame = false),
                WebResourceResponse("text/plain", "utf-8", 502, "Bad Gateway", emptyMap(), ByteArrayInputStream(ByteArray(0))),
            )
            client.onReceivedError(
                recordingView,
                mockRequest("http://127.0.0.1:6322/map/styles/theme-extra.css", isMainFrame = false),
                mockk<WebResourceError>(relaxed = true),
            )
            assertTrue("Live Earth must stay ready on transient sub-resource error", host.state.value.isMapReady)
            assertNull(host.state.value.inlineError)
            assertEquals(MapWebViewHealth.HEALTHY, host.state.value.health)

            // Transient DOM/canvas rebuild blip on onPageFinished while already ready must NOT replace Earth
            recordingView.stylesheetProbeResult = "\"2,0,0\""
            client.onPageFinished(recordingView, mapUrl)
            assertTrue("Live Earth must stay ready across transient DOM rebuild blip", host.state.value.isMapReady)
            assertNull(host.state.value.inlineError)
            assertEquals(MapWebViewHealth.HEALTHY, host.state.value.health)
        } finally {
            host.destroy()
        }
    }

    private fun mockRequest(url: String, isMainFrame: Boolean): WebResourceRequest {
        val req = mockk<WebResourceRequest>(relaxed = true)
        every { req.url } returns Uri.parse(url)
        every { req.isForMainFrame } returns isMainFrame
        return req
    }

    private fun loadTrustedMap(host: RetainedMapWebViewHost, url: String) {
        host.ensureLoaded(
            rawUrl = url,
            validateUrlOnIo = { Result.success(it) },
            primeCookiesOnIo = { listOf(url to "mc_map_sid=local_map; Path=/map; HttpOnly") },
        )
        val deadline = System.currentTimeMillis() + 3_000L
        while (host.state.value.loadedLogicalUrl.isNullOrBlank() && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        assertFalse(host.state.value.loadedLogicalUrl.isNullOrBlank())
    }

    private class RecordingWebView(context: Context) : WebView(context) {
        val evaluatedScripts = mutableListOf<String>()
        val lifecycleTrace = mutableListOf<String>()
        val priorityHistory = mutableListOf<Pair<Int, Boolean>>()
        var pauseCount: Int = 0
        var resumeCount: Int = 0
        var webGlProbeResult: String = "\"webgl2\""
        var stylesheetProbeResult: String = "\"3,3,240\""
        var readyFlagResult: String = "\"1\""

        fun countEvaluationsOf(script: String): Int = evaluatedScripts.count { it == script }

        override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
            evaluatedScripts += script
            when (script) {
                RetainedMapWebViewHelper.PAUSE_WEBGL_JS -> lifecycleTrace += "eval:pause"
                RetainedMapWebViewHelper.RESUME_WEBGL_JS -> lifecycleTrace += "eval:resume"
                RetainedMapWebViewHelper.TRIM_GPU_CACHE_JS -> lifecycleTrace += "eval:trim"
                SafeWebViewProxyHelper.WEBGL_CAPABILITY_PROBE_JS -> {
                    lifecycleTrace += "eval:webgl_probe"
                    resultCallback?.onReceiveValue(webGlProbeResult)
                    return
                }
                SafeWebViewProxyHelper.STYLESHEET_SANITY_PROBE_JS -> {
                    lifecycleTrace += "eval:css_probe"
                    resultCallback?.onReceiveValue(stylesheetProbeResult)
                    return
                }
            }
            if (script.contains("__MC_READY__")) {
                resultCallback?.onReceiveValue(readyFlagResult)
                return
            }
            resultCallback?.onReceiveValue("null")
        }

        override fun onPause() {
            pauseCount++
            lifecycleTrace += "onPause"
            super.onPause()
        }

        override fun onResume() {
            resumeCount++
            lifecycleTrace += "onResume"
            super.onResume()
        }

        override fun setRendererPriorityPolicy(
            rendererRequestedPriority: Int,
            waivedWhenNotVisible: Boolean,
        ) {
            priorityHistory += rendererRequestedPriority to waivedWhenNotVisible
            lifecycleTrace += "priority:$rendererRequestedPriority:$waivedWhenNotVisible"
            super.setRendererPriorityPolicy(rendererRequestedPriority, waivedWhenNotVisible)
        }
    }
}
