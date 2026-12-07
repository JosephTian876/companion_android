package com.companion.space.core

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.feature.map.CompanionAndroidBridge
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.isLikelyImageDownload
import com.companion.space.ui.components.teardownSafeWebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.util.Base64

/**
 * Robolectric Android-runtime tests verifying:
 * 1. P0-2 SafeWebView Rematch x 5 teardown lifecycle (100% destroy rate, exactly 1 live WebView!)
 * 2. Map M-1 CompanionAndroidBridge.downloadImage (same-origin enforcement, data:image + relative path,
 *    20 MiB cap, non-image rejection, silent gallery persistence without share chooser)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Wave2ARobolectricWebViewAndDownloadTest {

    private class TrackedWebView(context: Context) : WebView(context) {
        var destroyedCount = 0
        var stopLoadingCount = 0
        val removedJsInterfaces = mutableListOf<String>()

        override fun removeJavascriptInterface(name: String) {
            removedJsInterfaces += name
            super.removeJavascriptInterface(name)
        }

        override fun stopLoading() {
            stopLoadingCount++
            super.stopLoading()
        }

        override fun destroy() {
            destroyedCount++
            super.destroy()
        }
    }

    @Test
    fun p0_safeWebView_fiveConsecutiveRematches_destroysAllOldInstancesAndLeavesExactlyOneLive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val allCreated = mutableListOf<TrackedWebView>()
        var activeWebView: TrackedWebView? = null

        // Simulate initial room + 5 consecutive Rematches where AndroidView's onRelease triggers teardownSafeWebView
        repeat(6) { round ->
            activeWebView?.let { previous ->
                teardownSafeWebView(previous, "CompanionBridge")
                // Verify idempotency: second teardown (e.g. from DisposableEffect) MUST NOT double-destroy!
                teardownSafeWebView(previous, "CompanionBridge")
            }
            val next = TrackedWebView(context)
            next.loadUrl("http://192.168.1.10:6322/native/room_$round")
            allCreated += next
            activeWebView = next
        }

        val liveInstances = allCreated.filter { it.destroyedCount == 0 }
        val destroyedInstances = allCreated.filter { it.destroyedCount == 1 }

        assertEquals("After 5 rematches, surviving live WebView count MUST be strictly 1!", 1, liveInstances.size)
        assertEquals("All 5 superseded WebViews MUST be destroyed exactly once (100% rate)", 5, destroyedInstances.size)
        assertTrue(
            "Every destroyed WebView must remove CompanionBridge & call stopLoading()",
            destroyedInstances.all { "CompanionBridge" in it.removedJsInterfaces && it.stopLoadingCount >= 1 },
        )

        // Final exit destroys the last surviving WebView cleanly
        teardownSafeWebView(activeWebView!!, "CompanionBridge")
        assertEquals(0, allCreated.count { it.destroyedCount == 0 })
    }

    @Test
    fun mapM1_downloadImage_enforcesSameOrigin_supportsDataAndRelativeUrl_enforces20MiBCap_andSavesToGallery() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val trustedOrigin = SafeWebViewOriginGuard.extractOrigin(baseUrl)
            val feedback = mutableListOf<String>()
            val bridge = CompanionAndroidBridge(
                context = context,
                scope = scope,
                hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) {} },
                viewRefProvider = { null },
                onMapReadyCallback = {},
                onOpenNativeSubViewCallback = {},
                onRequestLocationSyncCallback = {},
                onPostcardFeedbackCallback = { feedback += it },
                okHttpClient = OkHttpClient(),
                trustedOriginProvider = { trustedOrigin },
                sessionTokenProvider = { "sess_map_tok_123" },
            )

            // Valid minimal 1x1 PNG bytes
            val validPngBytes = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
                0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
                0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(), 0x89.toByte(),
            )

            // 1. Cross-origin URL MUST be strictly rejected with 0 HTTP requests!
            val crossOriginOutcome = bridge.downloadImageInternal(
                urlOrDataUrl = "https://evil.example.com/steal-token.png",
                filename = "evil.png",
            )
            assertEquals(CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedCrossOrigin, crossOriginOutcome)
            assertEquals("Cross-origin download MUST NOT hit network", 0, server.requestCount)

            // 2. data:image/png;base64,... saves silently to MediaStore without share chooser!
            val dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(validPngBytes)
            val dataOutcome = bridge.downloadImageInternal(dataUrl, "sunset_gallery.png")
            assertTrue("Expected Saved outcome for data:image URL, got $dataOutcome", dataOutcome is CompanionAndroidBridgeHelper.ImageDownloadOutcome.Saved)
            assertTrue((dataOutcome as CompanionAndroidBridgeHelper.ImageDownloadOutcome.Saved).fileName.endsWith(".png"))

            // 3. Relative path `/map/api/scene/art.png` resolves against trustedOrigin, attaches Bearer token, saves!
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(validPngBytes)),
            )
            val relativeOutcome = bridge.downloadImageInternal("/map/api/scene/art.png", "scene_art.png")
            assertTrue("Expected Saved outcome for relative same-origin image, got $relativeOutcome", relativeOutcome is CompanionAndroidBridgeHelper.ImageDownloadOutcome.Saved)
            val recordedReq = server.takeRequest(3, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals("/map/api/scene/art.png", recordedReq?.path)
            assertEquals("Bearer sess_map_tok_123", recordedReq?.getHeader("Authorization"))
            assertEquals("sess_map_tok_123", recordedReq?.getHeader("X-Companion-Mobile-Token"))

            // 4. Content-Length > 20 MiB rejected immediately! (Set Content-Length AFTER setBody so MockResponse preserves it)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody("tiny")
                    .setHeader("Content-Length", (CompanionAndroidBridgeHelper.MAX_IMAGE_DOWNLOAD_BYTES + 1024L).toString()),
            )
            val tooBigOutcome = bridge.downloadImageInternal("/map/api/scene/huge.png", "huge.png")
            assertEquals(CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedTooLarge, tooBigOutcome)

            // 5. Stream reader enforces hard byte bound even without Content-Length!
            val overBound = CompanionAndroidBridgeHelper.readBoundedStream(
                ByteArrayInputStream(ByteArray(1025)),
                maxBytes = 1024L,
            )
            assertEquals(null, overBound)

            // 6. Non-image HTML error payload rejected cleanly
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><body>not an image</body></html>"),
            )
            val htmlOutcome = bridge.downloadImageInternal("/map/api/scene/bad.png", "bad.png")
            assertEquals(CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedNotImage, htmlOutcome)

            // 7. DownloadListener image classifier helper check
            assertTrue(isLikelyImageDownload("/map/api/scene/photo.webp?v=1", null))
            assertTrue(isLikelyImageDownload("http://192.168.1.5:6322/export", "image/jpeg"))
            assertFalse(isLikelyImageDownload("http://192.168.1.5:6322/app.apk", "application/vnd.android.package-archive"))
        } finally {
            scope.cancel()
            server.shutdown()
        }
    }
}
