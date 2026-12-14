package com.companion.space.core

import android.content.Context
import android.os.Looper
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.network.GatewayImageAuthInterceptor
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.security.AuthOriginCaptureInterceptor
import com.companion.space.core.security.CrossOriginAuthHeaderStripInterceptor
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.di.NetworkModule
import com.companion.space.feature.map.CompanionAndroidBridge
import com.companion.space.feature.map.RetainedMapWebViewHost
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.WebOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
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
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class P2HardeningAndColdStartTest {

    private val noOpHaptics = object : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
    }

    @Test
    fun retainedMapWebViewHost_releaseWebViewKeepsScopeAliveAcrossColdStartFalseToTrue() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(
            activityContext = context,
            hapticEngine = noOpHaptics,
            sessionTokenProvider = { "tok_header_only_123" },
        )
        val loadCount = AtomicInteger(0)
        var lastLoadedUrl: String? = null
        var lastLoadedHeaders: Map<String, String> = emptyMap()

        host.webViewFactoryForTest = { ctx ->
            object : WebView(ctx) {
                override fun loadUrl(url: String) {
                    lastLoadedUrl = url
                    lastLoadedHeaders = emptyMap()
                    loadCount.incrementAndGet()
                }

                override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) {
                    lastLoadedUrl = url
                    lastLoadedHeaders = additionalHttpHeaders.toMap()
                    loadCount.incrementAndGet()
                }
            }
        }

        try {
            // Simulate cold-start initial effectiveMapEnabled = false before /status returns!
            host.releaseWebView()
            host.bindPairing("home-a")
            assertTrue("releaseWebView() MUST NOT cancel Activity-scoped coroutine scope!", host.isScopeActiveForTest())

            // Now /status returns map.available = true -> ensureLoaded MUST succeed!
            val baseUrl = "http://127.0.0.1:6322"
            host.ensureLoaded(
                rawUrl = "$baseUrl/map/?embed=android&theme=dark",
                validateUrlOnIo = { Result.success(it) },
                primeCookiesOnIo = { listOf(baseUrl to "mc_map_sid=sid_coldstart; Path=/map; HttpOnly") },
            )
            awaitCondition(3_000L) { loadCount.get() == 1 }
            assertEquals(1, loadCount.get())
            assertEquals("$baseUrl/map/?embed=android&theme=dark", lastLoadedUrl)
            assertEquals("tok_header_only_123", lastLoadedHeaders["X-Companion-Mobile-Token"])
            assertEquals("Bearer tok_header_only_123", lastLoadedHeaders["Authorization"])
            assertFalse(lastLoadedUrl.orEmpty().contains("token="))

            // A replacement at the same address must release the previous web session.
            val stale = requireNotNull(host.getWebViewForTest())
            host.markMapReadyFromJs()
            val epoch = host.state.value.sessionEpoch
            host.bindPairing("home-a")
            assertTrue(host.state.value.isMapReady)
            host.bindPairing("home-b")
            assertTrue(host.state.value.sessionEpoch > epoch)
            assertFalse(host.state.value.isMapReady)
            host.releaseWebView()
            assertTrue("Scope must remain active after toggling map OFF", host.isScopeActiveForTest())
            assertFalse(host.hasActiveWebViewForTest())

            host.ensureLoaded(
                rawUrl = "$baseUrl/map/?embed=android&theme=light",
                validateUrlOnIo = { Result.success(it) },
                primeCookiesOnIo = { listOf(baseUrl to "mc_map_sid=sid_coldstart_2; Path=/map; HttpOnly") },
            )
            awaitCondition(3_000L) { loadCount.get() == 2 }
            assertEquals(2, loadCount.get())
            assertEquals("$baseUrl/map/?embed=android&theme=light", lastLoadedUrl)
            val current = requireNotNull(host.getWebViewForTest())
            assertTrue(host.handleRenderProcessGone(stale, didCrash = true))
            assertTrue(host.getWebViewForTest() === current)
            assertEquals(0, host.state.value.rendererLossCount)
            host.ensureLoaded(
                rawUrl = "$baseUrl/map/?embed=android&theme=light",
                validateUrlOnIo = { Result.failure(IllegalArgumentException("test failure")) },
                primeCookiesOnIo = { emptyList() },
                forceReload = true,
            )
            awaitCondition(3_000L) { host.state.value.inlineError != null }
            host.dismissError()
            assertEquals(com.companion.space.feature.map.MapWebViewHealth.ERROR, host.state.value.health)
            host.ensureLoaded(
                rawUrl = "$baseUrl/map/?embed=android&theme=light",
                validateUrlOnIo = { Result.success(it) },
                primeCookiesOnIo = { listOf(baseUrl to "mc_map_sid=retry_cookie; Path=/map; HttpOnly") },
            )
            awaitCondition(3_000L) { loadCount.get() == 3 }
            assertEquals(3, loadCount.get())
            host.ensureLoaded(
                rawUrl = "$baseUrl/map/?embed=android&theme=light",
                validateUrlOnIo = { Result.success(it) },
                primeCookiesOnIo = { null },
                forceReload = true,
            )
            awaitCondition(3_000L) { host.state.value.inlineError != null }
            assertFalse(host.state.value.isMapReady)
            assertEquals("A failed probe must not open a 404 document with a bearer", 3, loadCount.get())
        } finally {
            host.destroy()
            assertFalse("destroy() on Activity finish MUST cancel scope", host.isScopeActiveForTest())
        }
    }

    @Test
    fun networkInterceptors_blockCleartextRedirectAndStripTokenOnCrossOriginRedirect() {
        val originServer = MockWebServer()
        val thirdPartyServer = MockWebServer()
        originServer.start()
        thirdPartyServer.start()
        try {
            // 1. Cross-origin 302 redirect (different port on 127.0.0.1 = different origin)
            val thirdPartyUrl = thirdPartyServer.url("/steal").toString()
            originServer.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", thirdPartyUrl),
            )
            thirdPartyServer.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

            val client = NetworkModule.provideOkHttpClient(
                authOriginCaptureInterceptor = AuthOriginCaptureInterceptor(),
                crossOriginAuthHeaderStripInterceptor = CrossOriginAuthHeaderStripInterceptor(),
                privateCleartextGuardInterceptor = PrivateCleartextGuardInterceptor(),
            )
            val req = Request.Builder()
                .url(originServer.url("/map/avatar").toString())
                .header("Authorization", "Bearer super_secret_token")
                .header("X-Companion-Mobile-Token", "super_secret_token")
                .header("Cookie", "mc_map_sid=secret_cookie")
                .build()
            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val originReq = originServer.takeRequest()
            assertEquals("super_secret_token", originReq.getHeader("X-Companion-Mobile-Token"))

            val redirectedReq = thirdPartyServer.takeRequest()
            assertNull(
                "X-Companion-Mobile-Token MUST be stripped on cross-origin 302 redirect!",
                redirectedReq.getHeader("X-Companion-Mobile-Token"),
            )
            assertNull(
                "Authorization MUST be stripped on cross-origin 302 redirect!",
                redirectedReq.getHeader("Authorization"),
            )
            assertNull(
                "Cookie MUST be stripped on cross-origin 302 redirect!",
                redirectedReq.getHeader("Cookie"),
            )

            // 2. PrivateCleartextGuardInterceptor is registered as networkInterceptor -> catches 302 to untrusted public HTTP!
            assertTrue(
                "PrivateCleartextGuardInterceptor MUST be installed as a networkInterceptor",
                client.networkInterceptors.any { it is PrivateCleartextGuardInterceptor },
            )
            originServer.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "http://untrusted-public.example.com/downgrade"),
            )
            var blocked = false
            try {
                client.newCall(Request.Builder().url(originServer.url("/redir").toString()).build()).execute().close()
            } catch (_: IOException) {
                blocked = true
            }
            assertTrue("Redirect to untrusted public cleartext host MUST be blocked by networkInterceptor", blocked)
        } finally {
            originServer.shutdown()
            thirdPartyServer.shutdown()
        }
    }

    @Test
    fun gatewayImageAuthInterceptor_asNetworkInterceptorStripsTokenOnCrossOriginRedirect() {
        val gatewayServer = MockWebServer()
        val cdnServer = MockWebServer()
        gatewayServer.start()
        cdnServer.start()
        try {
            val cdnUrl = cdnServer.url("/img.png").toString()
            gatewayServer.enqueue(MockResponse().setResponseCode(302).addHeader("Location", cdnUrl))
            cdnServer.enqueue(MockResponse().setResponseCode(200).setBody("png"))

            val client = OkHttpClient.Builder()
                .addNetworkInterceptor(
                    GatewayImageAuthInterceptor(
                        gatewayBaseUrlProvider = { gatewayServer.url("/").toString().trimEnd('/') },
                        bearerTokenProvider = { "img_secret_tok" },
                    ),
                )
                .build()
            client.newCall(Request.Builder().url(gatewayServer.url("/avatar").toString()).build()).execute().use {
                assertEquals(200, it.code)
            }
            val gwReq = gatewayServer.takeRequest()
            assertEquals("img_secret_tok", gwReq.getHeader("X-Companion-Mobile-Token"))
            val cdnReq = cdnServer.takeRequest()
            assertNull(cdnReq.getHeader("X-Companion-Mobile-Token"))
            assertNull(cdnReq.getHeader("Authorization"))
        } finally {
            gatewayServer.shutdown()
            cdnServer.shutdown()
        }
    }

    @Test
    fun privateNetworkPolicy_rejectsHexOctalDecimalPublicIpsAndSupportsUnderscoreLanHostnames() {
        // Hex, octal, decimal uint32, and dotted hex/octal IPv4 encodings MUST be rejected!
        val spoofedPublicIps = listOf(
            "0x08080808",
            "0X08080808",
            "01002004010",
            "134744072",
            "0x08.0x08.0x08.0x08",
            "010.8.8.8",
            "8.8.0x0808",
        )
        for (host in spoofedPublicIps) {
            assertTrue("Expected malformed/ambiguous IP rejection for $host", PrivateNetworkPolicy.isMalformedIpv4Literal(host))
            assertFalse("Expected single-label hostname rejection for $host", PrivateNetworkPolicy.isSingleLabelHostname(host))
            assertFalse("Expected cleartext rejection for http://$host/", PrivateNetworkPolicy.isUrlAllowed("http://$host/"))
        }

        // Legitimate underscore LAN hostnames MUST be supported end-to-end!
        assertTrue(PrivateNetworkPolicy.isSingleLabelHostname("my_pc"))
        assertTrue(PrivateNetworkPolicy.isUrlAllowed("http://my_pc:6322/map/"))
        val origin = SafeWebViewOriginGuard.extractOrigin("http://my_pc:6322/map/?embed=android")
        assertEquals(WebOrigin("http", "my_pc", 6322), origin)
        assertTrue(SafeWebViewOriginGuard.isSameOrigin(origin, "http://my_pc:6322/avatar"))

        val socketClient = TogetherSocketClient(
            okHttpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true },
            hostValidator = IoHostValidator(),
        )
        val wsUrl = socketClient.deriveTogetherWebSocketUrl("http://my_pc:6322/companion/join/ticket123")
        assertEquals("ws://my_pc:6322/companion/ws?ticket=ticket123", wsUrl)
    }

    @Test
    fun bridgeOriginScoping_supportsNavigateToCottageCloseMapViewAndBlocksCrossOriginCaller() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        val cottageCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        try {
            host.bindScreenCallbacks(
                onOpenNativeSubView = {},
                onRequestLocationSync = {},
                onFeedback = {},
                onNavigateToCottage = { cottageCount.incrementAndGet() },
                onCloseMapView = { closeCount.incrementAndGet() },
            )
            assertTrue(host.dispatchOriginScopedWebMessage("""{"action":"navigate_to_cottage"}"""))
            assertTrue(host.dispatchOriginScopedWebMessage("""{"action":"close_map_view"}"""))
            assertEquals(1, cottageCount.get())
            assertEquals(1, closeCount.get())
            assertTrue(
                "TOP_FRAME_BRIDGE_SHIM_JS must guard against iframe execution",
                RetainedMapWebViewHost.TOP_FRAME_BRIDGE_SHIM_JS.contains("if(window!==window.top)return;"),
            )

            // Legacy bridge defense-in-depth rejects mismatched top-level origin
            val blockedCalled = AtomicBoolean(false)
            val bridge = CompanionAndroidBridge(
                context = context,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                hapticEngine = noOpHaptics,
                viewRefProvider = { null },
                onMapReadyCallback = {},
                onOpenNativeSubViewCallback = {},
                onRequestLocationSyncCallback = {},
                onPostcardFeedbackCallback = {},
                trustedOriginProvider = { WebOrigin("https", "trusted.example", 443) },
                currentPageUrlProvider = { "https://evil.example/iframe.html" },
                onNavigateToCottageCallback = { blockedCalled.set(true) },
                onCloseMapViewCallback = { blockedCalled.set(true) },
            )
            bridge.navigateToCottage()
            bridge.closeMapView()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Cross-origin caller MUST NOT trigger navigateToCottage/closeMapView", blockedCalled.get())
        } finally {
            host.destroy()
        }
    }

    private fun awaitCondition(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }
}
