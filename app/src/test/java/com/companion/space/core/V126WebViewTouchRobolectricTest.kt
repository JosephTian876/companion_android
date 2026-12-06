package com.companion.space.core

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.companion.space.feature.map.MapWebViewHostFrameLayout
import com.companion.space.feature.map.RetainedMapWebViewHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V126WebViewTouchRobolectricTest {

    @Test
    fun configureMapWebViewForGestures_disablesPageZoomOverscrollNestedScrollAndIsolatesMultiTouch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val disallowHistory = mutableListOf<Boolean>()
        val recordingParent = object : FrameLayout(context) {
            override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                disallowHistory += disallowIntercept
                super.requestDisallowInterceptTouchEvent(disallowIntercept)
            }
        }
        val webView = WebView(context)
        recordingParent.addView(webView)

        RetainedMapWebViewHelper.configureMapWebViewForGestures(webView)

        assertFalse("WebView page zoom must be disabled for MapLibre WebGL", webView.settings.supportZoom())
        assertFalse("Built-in zoom controls must be disabled", webView.settings.builtInZoomControls)
        assertFalse("Display zoom controls must be disabled", webView.settings.displayZoomControls)
        assertEquals(View.OVER_SCROLL_NEVER, webView.overScrollMode)
        assertFalse("Nested scrolling must be disabled on map WebView", webView.isNestedScrollingEnabled)

        val listener = RetainedMapWebViewHelper.MAP_WEBVIEW_TOUCH_LISTENER

        fun dispatchAction(action: Int): Boolean {
            val ev = MotionEvent.obtain(100L, 100L, action, 120f, 240f, 0)
            return try {
                listener.onTouch(webView, ev)
            } finally {
                ev.recycle()
            }
        }

        // Listener MUST return false on every event so Chromium / MapLibre receives raw touches
        assertFalse(dispatchAction(MotionEvent.ACTION_DOWN))
        val secondPointerDownAction = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertFalse(dispatchAction(secondPointerDownAction))
        assertFalse(dispatchAction(MotionEvent.ACTION_MOVE))
        val secondPointerUpAction = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertFalse(dispatchAction(secondPointerUpAction))
        assertFalse(dispatchAction(MotionEvent.ACTION_MOVE))
        assertFalse(dispatchAction(MotionEvent.ACTION_UP))
        assertFalse(dispatchAction(MotionEvent.ACTION_DOWN))
        assertFalse(dispatchAction(MotionEvent.ACTION_CANCEL))

        // Verify exact parent disallow-intercept sequence:
        // DOWN(true), POINTER_DOWN(true), MOVE(true), [POINTER_UP skipped], MOVE(true), UP(false), DOWN(true), CANCEL(false)
        assertEquals(
            listOf(true, true, true, true, false, true, false),
            disallowHistory,
        )
    }

    @Test
    fun mapWebViewHostFrameLayout_respectsTouchInteractiveFlagAndDisablesOverscroll() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = MapWebViewHostFrameLayout(context)
        assertEquals(View.OVER_SCROLL_NEVER, container.overScrollMode)
        assertFalse(container.isNestedScrollingEnabled)

        var childTouchedCount = 0
        val child = object : View(context) {
            override fun onTouchEvent(event: MotionEvent?): Boolean {
                childTouchedCount++
                return true
            }
        }
        container.addView(child, FrameLayout.LayoutParams(400, 400))
        container.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        container.layout(0, 0, 400, 400)

        val hiddenEvent = MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        try {
            container.touchInteractive = false
            assertFalse(
                "Hidden warming WebView container must not steal touches from native cards",
                container.dispatchTouchEvent(hiddenEvent),
            )
            assertEquals(0, childTouchedCount)

            container.touchInteractive = true
            assertTrue(
                "Active WebView container must dispatch touches normally",
                container.dispatchTouchEvent(hiddenEvent),
            )
            assertEquals(1, childTouchedCount)
        } finally {
            hiddenEvent.recycle()
        }
    }
}
