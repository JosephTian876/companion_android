package com.companion.space.feature.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.IndoorLayoutUpdatedEvent
import com.companion.space.core.model.MapMemoryAddedEvent
import com.companion.space.core.model.MapPhotoPinnedEvent
import com.companion.space.core.model.RoomCoBuildDeltaEvent
import com.companion.space.core.model.RoomProposalEvent
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.WebOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Collections

/**
 * Reactive health state of the Activity-retained WebGL2 map WebView.
 */
enum class MapWebViewHealth {
    HEALTHY,
    WARMING,
    RENDERER_LOST,
    RECOVERING,
    UNSUPPORTED_WEBGL,
    ERROR,
}

data class RetainedMapWebState(
    val isWarming: Boolean = false,
    val isMapReady: Boolean = false,
    val loadProgress: Int = 0,
    val inlineError: String? = null,
    val webGlCapability: String? = null, // "webgl2" | "webgl1" | "none" | null
    val loadedLogicalUrl: String? = null,
    val health: MapWebViewHealth = MapWebViewHealth.HEALTHY,
    val rendererLossCount: Int = 0,
    val rendererCrashDetected: Boolean = false,
    val autoRecoveryExhausted: Boolean = false,
) {
    val isWebGlUnsupported: Boolean
        get() = webGlCapability == "none"

    val isRendererLost: Boolean
        get() = health == MapWebViewHealth.RENDERER_LOST || health == MapWebViewHealth.RECOVERING
}

/**
 * Pure JVM-testable exponential recovery cap for WebView renderer OOM / crash events.
 * Prevents background respawn thrashing while auto-healing transient LMKD kills when visible.
 */
object WebViewRendererRecoveryPolicy {
    const val MAX_AUTO_RECOVERY_ATTEMPTS = 3
    private val BACKOFF_DELAYS_MS = longArrayOf(1_500L, 4_000L, 10_000L)

    /**
     * Returns the exponential delay before automatic WebView recreation for the N-th loss
     * (`1..MAX_AUTO_RECOVERY_ATTEMPTS`), or `null` once the automatic recovery cap is reached
     * (requiring explicit user tap on "重新加载 3D 地图").
     */
    fun computeAutoRecoveryDelayMs(lossCount: Int): Long? {
        if (lossCount <= 0) return BACKOFF_DELAYS_MS[0]
        if (lossCount > MAX_AUTO_RECOVERY_ATTEMPTS) return null
        return BACKOFF_DELAYS_MS[(lossCount - 1).coerceIn(0, BACKOFF_DELAYS_MS.lastIndex)]
    }

    fun shouldAutoRecover(
        lossCount: Int,
        isScreenVisible: Boolean,
        hasTargetUrl: Boolean,
    ): Boolean = isScreenVisible && hasTargetUrl && computeAutoRecoveryDelayMs(lossCount) != null

    fun formatOriginRule(origin: WebOrigin): String {
        val isDefaultPort = (origin.scheme == "https" && origin.port == 443) ||
            (origin.scheme == "http" && origin.port == 80)
        return if (isDefaultPort) {
            "${origin.scheme}://${origin.host}"
        } else {
            "${origin.scheme}://${origin.host}:${origin.port}"
        }
    }
}

/**
 * Pure JVM-testable JS builders for 0ms native-to-WebView view switching and fallback view-sync hook.
 */
object RetainedMapWebViewHelper {
    private val SAFE_EVENT_TYPE_REGEX = Regex("^[a-z0-9_]{1,48}$")
    private val bridgeJson = Json {
        encodeDefaults = false
        explicitNulls = false
    }

    fun buildSwitchViewScript(rawView: String): String {
        val normalized = CompanionAndroidBridgeHelper.normalizeViewName(rawView) ?: "map"
        return "(function(v){try{" +
            "if(typeof window.__MC_SWITCH_VIEW__==='function'){window.__MC_SWITCH_VIEW__(v);return;}" +
            "var b=document.querySelector('.mc-triad-btn[data-view=\"'+v+'\"]');" +
            "if(b){b.click();return;}" +
            "}catch(e){}})('$normalized');"
    }

    /**
     * Switches indoor studio render mode (`"2d" | "3d" | "voxel"`) cleanly via allowlist.
     */
    fun buildSwitchRenderModeScript(rawMode: String): String {
        val normalized = CompanionAndroidBridgeHelper.normalizeRenderMode(rawMode) ?: "3d"
        return "(function(m){try{" +
            "if(typeof window.__MC_SWITCH_RENDER_MODE__==='function'){window.__MC_SWITCH_RENDER_MODE__(m);return;}" +
            "var b=document.querySelector('[data-render-mode=\"'+m+'\"]');" +
            "if(b){b.click();return;}" +
            "}catch(e){}})('$normalized');"
    }

    /**
     * Safely forwards a realtime native push event into the embedded WebGL2 map/3D room page
     * via `window.__MC_ON_NATIVE_EVENT__` and `mc:native-push` CustomEvent.
     */
    fun buildDispatchNativePushScript(eventType: String, payloadJson: String): String? {
        val cleanType = eventType.trim().lowercase()
        if (!SAFE_EVENT_TYPE_REGEX.matches(cleanType)) return null
        val escapedPayload = bridgeJson.encodeToString(String.serializer(), payloadJson)
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        return "(function(t,raw){try{" +
            "var d=JSON.parse(raw);" +
            "if(typeof window.__MC_ON_NATIVE_EVENT__==='function'){window.__MC_ON_NATIVE_EVENT__(t,d);}" +
            "window.dispatchEvent(new CustomEvent('mc:native-push',{detail:{type:t,data:d}}));" +
            "}catch(e){}})('$cleanType',$escapedPayload);"
    }

    fun encodePushEventForWebView(event: CompanionPushEvent): Pair<String, String>? = when (event) {
        is CompanionPushEvent.RoomCoBuildDelta ->
            "room_cobuild_delta" to bridgeJson.encodeToString(RoomCoBuildDeltaEvent.serializer(), event.delta)
        is CompanionPushEvent.RoomProposalCreated ->
            "room_proposal_created" to bridgeJson.encodeToString(RoomProposalEvent.serializer(), event.proposal)
        is CompanionPushEvent.RoomProposalDecided ->
            "room_proposal_decided" to bridgeJson.encodeToString(RoomProposalEvent.serializer(), event.decision)
        is CompanionPushEvent.IndoorLayoutUpdated ->
            "indoor_layout_updated" to bridgeJson.encodeToString(IndoorLayoutUpdatedEvent.serializer(), event.update)
        is CompanionPushEvent.PhotoPinned ->
            "photo_pinned" to bridgeJson.encodeToString(MapPhotoPinnedEvent.serializer(), event.pin)
        is CompanionPushEvent.MemoryAdded ->
            "memory_added" to bridgeJson.encodeToString(MapMemoryAddedEvent.serializer(), event.memory)
        else -> null
    }

    /**
     * Lightweight non-destructive observer for older map pages that do not invoke
     * `CompanionAndroidBridge.onViewChanged()` directly when internal buttons (e.g. `进屋`) switch views.
     */
    const val VIEW_SYNC_FALLBACK_JS = "(function(){try{" +
        "if(window.__MC_NATIVE_VIEW_HOOK__)return;window.__MC_NATIVE_VIEW_HOOK__=true;" +
        "var last='';" +
        "function report(v){if(!v||v===last)return;last=v;" +
        "if(window.CompanionAndroidBridge&&typeof window.CompanionAndroidBridge.onViewChanged==='function'){" +
        "window.CompanionAndroidBridge.onViewChanged(v);}}" +
        "document.addEventListener('click',function(ev){" +
        "var el=ev&&ev.target&&ev.target.closest?ev.target.closest('[data-view]'):null;" +
        "if(el){report(el.getAttribute('data-view'));}" +
        "},true);" +
        "}catch(e){}})();"

    const val PAUSE_WEBGL_JS =
        "(function(){try{if(typeof window.__MC_PAUSE_WEBGL__==='function'){window.__MC_PAUSE_WEBGL__();}}catch(e){}})();"

    const val RESUME_WEBGL_JS =
        "(function(){try{if(typeof window.__MC_RESUME_WEBGL__==='function'){window.__MC_RESUME_WEBGL__();}}catch(e){}})();"

    const val TRIM_GPU_CACHE_JS =
        "(function(){try{if(typeof window.__MC_TRIM_GPU_CACHE__==='function'){window.__MC_TRIM_GPU_CACHE__();}}catch(e){}})();"

    const val GENERIC_BROKEN_PAGE_ERROR = "实景地球资源未能完整加载，已保留轻简地图卡片"

    /**
     * Preserves any specific error already recorded (e.g. `HTTP 401` / `HTTP 502` from
     * `onReceivedHttpError` or connectivity failure from `onReceivedError`) instead of
     * overwriting it with [GENERIC_BROKEN_PAGE_ERROR] during `onPageFinished`.
     */
    fun resolveBrokenPageError(
        existingInlineError: String?,
        criticalHttpStatus: Int? = null,
    ): String {
        val existing = existingInlineError?.trim().orEmpty()
        if (existing.isNotEmpty()) return existing
        if (criticalHttpStatus != null && criticalHttpStatus >= 400) {
            return "实景地球资源响应异常（HTTP $criticalHttpStatus），可点击重试"
        }
        return GENERIC_BROKEN_PAGE_ERROR
    }

    /**
     * Resolves whether the map WebView should call `parent.requestDisallowInterceptTouchEvent(...)`
     * for [actionMasked]:
     * - `true` on `ACTION_DOWN`, `ACTION_POINTER_DOWN`, `ACTION_MOVE` so Compose parents, pagers,
     *   or sheets never steal 1-finger pan or 2-finger pinch/rotate/tilt from MapLibre WebGL.
     * - `false` on `ACTION_UP`, `ACTION_CANCEL` to cleanly release parent interception.
     * - `null` on intermediate actions such as `ACTION_POINTER_UP` so a remaining finger keeps
     *   panning smoothly without interruption.
     */
    fun resolveParentDisallowIntercept(actionMasked: Int): Boolean? = when (actionMasked) {
        MotionEvent.ACTION_DOWN,
        MotionEvent.ACTION_POINTER_DOWN,
        MotionEvent.ACTION_MOVE,
        -> true
        MotionEvent.ACTION_UP,
        MotionEvent.ACTION_CANCEL,
        -> false
        else -> null
    }

    /**
     * Stateless, leak-free touch listener attached to the retained map [WebView].
     * Always returns `false` so Chromium / MapLibre WebGL receives every touch event normally.
     */
    @SuppressLint("ClickableViewAccessibility")
    val MAP_WEBVIEW_TOUCH_LISTENER: View.OnTouchListener = View.OnTouchListener { view, event ->
        if (event != null) {
            resolveParentDisallowIntercept(event.actionMasked)?.let { disallow ->
                view.parent?.requestDisallowInterceptTouchEvent(disallow)
            }
        }
        false
    }

    /**
     * Configures [webView] for native-grade MapLibre WebGL touch gestures:
     * - Disables WebView page-level zoom & built-in zoom controls so Chromium never steals 2-finger pinch.
     * - Disables overscroll glow/stretch and nested scrolling.
     * - Installs [MAP_WEBVIEW_TOUCH_LISTENER] to prevent ancestor interception during active gestures.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun configureMapWebViewForGestures(webView: WebView) {
        webView.settings.apply {
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        webView.isNestedScrollingEnabled = false
        webView.setOnTouchListener(MAP_WEBVIEW_TOUCH_LISTENER)
    }
}

/**
 * Lightweight non-scrolling container for the retained map [WebView].
 * When [touchInteractive] is `false` (hidden/warming beneath native fallback cards), it skips
 * dispatching touches to the underlying WebView while keeping `View.VISIBLE` for WebGL warm-up.
 */
internal class MapWebViewHostFrameLayout(context: Context) : FrameLayout(context) {
    var touchInteractive: Boolean = true

    init {
        overScrollMode = View.OVER_SCROLL_NEVER
        isNestedScrollingEnabled = false
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (!touchInteractive) return false
        return super.dispatchTouchEvent(ev)
    }
}

/**
 * Activity-retained persistent WebView host for the Companion 3D Map / Globe.
 *
 * Key guarantees:
 * 1. Single Activity-scoped WebView instance survives tab switches (`陪伴 / 一起 / 游戏 / 位置 / 设置`)
 *    without ever destroying the WebGL2 context or reloading the 3D globe!
 * 2. Hash-invariant URL guard: never reloads when MapLibre updates `#lat=...&lng=...` fragments.
 * 3. Native Chromium networking (`LOAD_DEFAULT` disk cache + `CookieManager` auth cookies):
 *    supports HTTP/2 multiplexing, ~30ms cached `maplibre-gl.js`, native streaming SSE, and native
 *    `Range: bytes=` (PMTiles 206) without blocking OkHttp buffering or blind `clearCache(true)` loops.
 * 4. Strict [SafeWebViewOriginGuard] same-origin containment + WebGL2 capability fallback detection.
 */
class RetainedMapWebViewHost(
    private val activityContext: Context,
    private val hapticEngine: HapticFeedbackEngine,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(RetainedMapWebState())
    val state: StateFlow<RetainedMapWebState> = _state.asStateFlow()

    private var webView: WebView? = null
    private var bridge: CompanionAndroidBridge? = null
    private var trustedOrigin: WebOrigin? = null
    private val preApprovedLogicalUrls = Collections.synchronizedSet(mutableSetOf<String>())
    private var fallbackReadyJob: Job? = null
    private var activeLoadJob: Job? = null
    private var autoRecoveryJob: Job? = null
    private var validateUrlProvider: (suspend (String) -> Result<String>)? = null
    private var primeCookiesProvider: (suspend () -> List<Pair<String, String>>)? = null
    private var lastRequestedUrl: String? = null
    private var activeContainer: ViewGroup? = null
    private var webMessageOriginRule: String? = null

    @Volatile
    private var isScreenVisible: Boolean = false

    @Volatile
    private var criticalAssetFailed: Boolean = false

    @Volatile
    private var lastCriticalHttpErrorStatus: Int? = null

    @Volatile
    private var webglCapabilityProbed: Boolean = false

    @Volatile
    private var cachedWebGlCapability: String? = null

    @Volatile
    private var isGpuPaused: Boolean = false

    @Volatile
    private var isAppBackgrounded: Boolean = false

    internal var webViewFactoryForTest: ((Context) -> WebView)? = null

    @Volatile
    private var onOpenSubView: (CompanionAndroidBridgeHelper.NativeSubViewTarget) -> Unit = {}

    @Volatile
    private var onRequestLocationSync: () -> Unit = {}

    @Volatile
    private var onBridgeFeedback: (String) -> Unit = {}

    @Volatile
    private var onViewChanged: (String) -> Unit = {}

    @Volatile
    private var onCoBuildEvent: (String?) -> Unit = {}

    @Volatile
    private var onOpenQuickChat: (CompanionAndroidBridgeHelper.QuickChatContext) -> Unit = {}

    @Volatile
    private var onShowFileChooserHandler: ((ValueCallback<Array<Uri>>?, WebChromeClient.FileChooserParams?) -> Boolean)? = null

    fun bindScreenCallbacks(
        onOpenNativeSubView: (CompanionAndroidBridgeHelper.NativeSubViewTarget) -> Unit,
        onRequestLocationSync: () -> Unit,
        onFeedback: (String) -> Unit,
        onViewChanged: (String) -> Unit = {},
        onCoBuildEvent: (String?) -> Unit = {},
        onOpenQuickChat: (CompanionAndroidBridgeHelper.QuickChatContext) -> Unit = {},
        onShowFileChooser: ((ValueCallback<Array<Uri>>?, WebChromeClient.FileChooserParams?) -> Boolean)? = null,
    ) {
        this.onOpenSubView = onOpenNativeSubView
        this.onRequestLocationSync = onRequestLocationSync
        this.onBridgeFeedback = onFeedback
        this.onViewChanged = onViewChanged
        this.onCoBuildEvent = onCoBuildEvent
        this.onOpenQuickChat = onOpenQuickChat
        this.onShowFileChooserHandler = onShowFileChooser
        bridge?.updateCallbacks(
            onMapReady = ::markMapReadyFromJs,
            onOpenNativeSubView = onOpenNativeSubView,
            onRequestLocationSync = onRequestLocationSync,
            onPostcardFeedback = onFeedback,
            onViewChanged = onViewChanged,
            onCoBuildEvent = onCoBuildEvent,
            onOpenQuickChat = onOpenQuickChat,
        )
    }

    fun clearFileChooserHandler() {
        onShowFileChooserHandler = null
    }

    /**
     * Switches the active web map view (`"map" | "scene" | "indoor"`) in 0ms via
     * `window.__MC_SWITCH_VIEW__` without ever reloading or destroying WebGL2!
     */
    fun switchWebViewMode(view: String) {
        val wv = webView ?: return
        val script = RetainedMapWebViewHelper.buildSwitchViewScript(view)
        runCatching { wv.evaluateJavascript(script, null) }
    }

    /**
     * Switches indoor studio render mode (`"2d" | "3d" | "voxel"`) inside the live WebView.
     */
    fun switchIndoorRenderMode(renderMode: String) {
        val wv = webView ?: return
        val script = RetainedMapWebViewHelper.buildSwitchRenderModeScript(renderMode)
        runCatching { wv.evaluateJavascript(script, null) }
    }

    /**
     * Forwards canonical map/room push events from native WebSocket into the active WebGL2 WebView.
     */
    fun dispatchNativePushEvent(event: CompanionPushEvent) {
        val wv = webView ?: return
        if (!_state.value.isMapReady) return
        val (eventType, payloadJson) = RetainedMapWebViewHelper.encodePushEventForWebView(event) ?: return
        val script = RetainedMapWebViewHelper.buildDispatchNativePushScript(eventType, payloadJson) ?: return
        runCatching { wv.evaluateJavascript(script, null) }
    }

    /**
     * Notifies the host whether `MapStageScreen` is currently visible.
     * Background LMKD renderer kills stay lightweight in [MapWebViewHealth.RENDERER_LOST]
     * until the user returns to the Map tab, where capped auto-recovery heals transparently.
     */
    fun setScreenVisible(visible: Boolean) {
        isScreenVisible = visible
        if (visible) {
            if (_state.value.health == MapWebViewHealth.RENDERER_LOST) {
                scheduleAutoRecoveryIfEligible()
            }
            val wv = webView
            val container = activeContainer
            if (!isAppBackgrounded && isGpuPaused && wv != null && container != null && wv.parent === container) {
                resumeWebViewInternal(wv)
            }
        } else {
            autoRecoveryJob?.cancel()
            autoRecoveryJob = null
        }
    }

    /**
     * Suspends WebGL rendering, pauses WebView timers, and lowers renderer priority when the app
     * moves to the background (`MainActivity.onStop`) while keeping the WebView retained in memory.
     */
    fun pauseForBackground() {
        isAppBackgrounded = true
        val wv = webView ?: return
        pauseWebViewInternal(wv)
    }

    /**
     * Restores WebView renderer priority and resumes WebGL rendering when returning to the
     * foreground (`MainActivity.onStart`), strictly when attached and visible.
     */
    fun resumeFromBackground() {
        isAppBackgrounded = false
        val wv = webView ?: return
        val container = activeContainer ?: return
        if (!isScreenVisible || wv.parent !== container) return
        if (isGpuPaused) {
            resumeWebViewInternal(wv)
        }
    }

    /**
     * Hints the embedded WebGL Earth page to prune non-visible GPU tile and texture caches under
     * Android memory pressure (`MainActivity.onTrimMemory`).
     */
    fun trimGpuMemory() {
        val wv = webView ?: return
        if (_state.value.isRendererLost) return
        runCatching { wv.evaluateJavascript(RetainedMapWebViewHelper.TRIM_GPU_CACHE_JS, null) }
    }

    /**
     * Explicit user-triggered "重新加载 3D 地图" recovery that resets the exponential retry cap
     * and recreates a fresh WebView cleanly.
     */
    fun manualRecoverRenderer(
        rawUrl: String? = null,
        validateUrlOnIo: (suspend (String) -> Result<String>)? = null,
        primeCookiesOnIo: (suspend () -> List<Pair<String, String>>)? = null,
    ) {
        autoRecoveryJob?.cancel()
        autoRecoveryJob = null
        val targetUrl = rawUrl?.takeIf { it.isNotBlank() } ?: lastRequestedUrl
        val validator = validateUrlOnIo ?: validateUrlProvider
        val cookiePrimer = primeCookiesOnIo ?: primeCookiesProvider
        _state.update {
            it.copy(
                rendererLossCount = 0,
                rendererCrashDetected = false,
                autoRecoveryExhausted = false,
                inlineError = null,
                health = MapWebViewHealth.RECOVERING,
            )
        }
        if (targetUrl != null && validator != null && cookiePrimer != null) {
            ensureLoaded(
                rawUrl = targetUrl,
                validateUrlOnIo = validator,
                primeCookiesOnIo = cookiePrimer,
                forceReload = true,
            )
        }
    }

    /**
     * Ensures the retained WebView exists and starts warming [rawUrl] if it hasn't already loaded
     * the same logical URL (ignoring `#fragment` changes). Safe to call on every recomposition or tab visit.
     */
    fun ensureLoaded(
        rawUrl: String,
        validateUrlOnIo: suspend (String) -> Result<String>,
        primeCookiesOnIo: suspend () -> List<Pair<String, String>>,
        forceReload: Boolean = false,
    ) {
        val normalized = SafeWebViewProxyHelper.normalizeMapProxyUrl(rawUrl)
        if (normalized.isBlank()) return
        lastRequestedUrl = normalized
        validateUrlProvider = validateUrlOnIo
        primeCookiesProvider = primeCookiesOnIo

        // When renderer was killed and automatic recovery exhausted, wait for explicit user tap
        // rather than respawning in an infinite OOM loop on recomposition.
        if (!forceReload &&
            _state.value.health == MapWebViewHealth.RENDERER_LOST &&
            _state.value.autoRecoveryExhausted
        ) {
            return
        }

        val currentView = webView
        val lastLogical = _state.value.loadedLogicalUrl
        if (!forceReload &&
            currentView != null &&
            _state.value.inlineError == null &&
            !_state.value.isRendererLost &&
            !SafeWebViewProxyHelper.shouldReloadWebView(
                lastLoadedUrl = lastLogical,
                currentWebViewUrl = currentView.url,
                targetUrl = normalized,
            )
        ) {
            return
        }

        autoRecoveryJob?.cancel()
        autoRecoveryJob = null
        activeLoadJob?.cancel()
        fallbackReadyJob?.cancel()
        activeLoadJob = scope.launch {
            _state.update {
                it.copy(
                    isWarming = true,
                    inlineError = null,
                    isMapReady = if (forceReload) false else it.isMapReady,
                    health = if (it.isRendererLost) MapWebViewHealth.RECOVERING else MapWebViewHealth.WARMING,
                )
            }
            criticalAssetFailed = false
            lastCriticalHttpErrorStatus = null

            val validation = withContext(Dispatchers.IO) {
                validateUrlOnIo(normalized)
            }
            val safeUrl = validation.getOrElse { err ->
                _state.update {
                    it.copy(
                        isWarming = false,
                        isMapReady = false,
                        health = MapWebViewHealth.ERROR,
                        inlineError = err.message?.ifBlank { null } ?: "地图连接地址未通过安全校验",
                    )
                }
                return@launch
            }
            val finalUrl = SafeWebViewProxyHelper.normalizeMapProxyUrl(safeUrl)
            val origin = SafeWebViewOriginGuard.extractOrigin(finalUrl)
            trustedOrigin = origin
            preApprovedLogicalUrls.add(SafeWebViewProxyHelper.stripUrlFragment(finalUrl))

            // Prime gateway HttpOnly / session cookies cleanly on IO before Chromium fetches /map/*
            val cookiePairs = runCatching {
                withContext(Dispatchers.IO) { primeCookiesOnIo() }
            }.getOrDefault(emptyList())

            applyCookies(cookiePairs)

            val wv = getOrCreateWebView()
            if (origin != null) {
                installOriginScopedWebMessageChannel(wv, origin)
            }
            activeContainer?.let { container ->
                attachWebViewInstance(wv, container)
            }
            val logical = SafeWebViewProxyHelper.stripUrlFragment(finalUrl)
            _state.update { it.copy(loadedLogicalUrl = logical) }
            wv.tag = finalUrl
            wv.loadUrl(finalUrl)
        }
    }

    /**
     * Attaches the retained WebView to [container] cleanly (detaching from any previous container
     * without ever destroying WebGL2 state!).
     */
    fun attachTo(container: ViewGroup) {
        activeContainer = container
        if (_state.value.health == MapWebViewHealth.RENDERER_LOST && webView == null) {
            container.removeAllViews()
            return
        }
        val wv = getOrCreateWebView()
        attachWebViewInstance(wv, container)
    }

    private fun attachWebViewInstance(wv: WebView, container: ViewGroup) {
        val prevParent = wv.parent as? ViewGroup
        val alreadyAttached = prevParent === container
        if (!alreadyAttached) {
            prevParent?.removeView(wv)
            container.removeAllViews()
            container.addView(
                wv,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        if (!isAppBackgrounded && (!alreadyAttached || isGpuPaused)) {
            resumeWebViewInternal(wv)
        }
    }

    /**
     * Detaches the WebView when `MapStageScreen` leaves composition (tab switch),
     * pausing WebGL/timers & lowering renderer priority while keeping the WebView alive in memory
     * for instant `<16ms` return!
     */
    fun detachFrom(container: ViewGroup) {
        val wasActiveContainer = activeContainer === container
        if (wasActiveContainer) {
            activeContainer = null
        }
        val wv = webView ?: return
        if (wv.parent === container) {
            container.removeView(wv)
        }
        if (wasActiveContainer || activeContainer == null) {
            pauseWebViewInternal(wv)
        }
    }

    private fun pauseWebViewInternal(wv: WebView) {
        if (isGpuPaused) return
        isGpuPaused = true
        runCatching { wv.evaluateJavascript(RetainedMapWebViewHelper.PAUSE_WEBGL_JS, null) }
        runCatching { wv.onPause() }
        runCatching { wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true) }
    }

    private fun resumeWebViewInternal(wv: WebView) {
        isGpuPaused = false
        runCatching { wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true) }
        runCatching { wv.onResume() }
        runCatching { wv.evaluateJavascript(RetainedMapWebViewHelper.RESUME_WEBGL_JS, null) }
    }

    fun dismissError() {
        _state.update {
            it.copy(
                inlineError = null,
                health = if (it.health == MapWebViewHealth.ERROR) MapWebViewHealth.HEALTHY else it.health,
            )
        }
    }

    fun destroy() {
        isScreenVisible = false
        isAppBackgrounded = false
        isGpuPaused = false
        webglCapabilityProbed = false
        cachedWebGlCapability = null
        criticalAssetFailed = false
        lastCriticalHttpErrorStatus = null
        activeContainer = null
        onShowFileChooserHandler = null
        activeLoadJob?.cancel()
        fallbackReadyJob?.cancel()
        autoRecoveryJob?.cancel()
        scope.cancel()
        tearDownWebViewInstance(webView)
        webView = null
        bridge = null
        webMessageOriginRule = null
    }

    /**
     * Handles Chromium / Android LMKD renderer process termination gracefully so the host
     * application NEVER crashes. Always returns `true` after detaching & destroying the dead view.
     */
    internal fun handleRenderProcessGone(deadView: WebView?, didCrash: Boolean): Boolean {
        activeLoadJob?.cancel()
        activeLoadJob = null
        fallbackReadyJob?.cancel()
        fallbackReadyJob = null
        autoRecoveryJob?.cancel()
        autoRecoveryJob = null

        val current = webView
        if (deadView != null) {
            tearDownWebViewInstance(deadView)
        }
        if (current != null && current !== deadView) {
            tearDownWebViewInstance(current)
        }
        activeContainer?.removeAllViews()
        webView = null
        bridge = null
        webMessageOriginRule = null
        isGpuPaused = false
        webglCapabilityProbed = false
        cachedWebGlCapability = null
        criticalAssetFailed = false
        lastCriticalHttpErrorStatus = null

        val nextLossCount = _state.value.rendererLossCount + 1
        val nextDelay = WebViewRendererRecoveryPolicy.computeAutoRecoveryDelayMs(nextLossCount)
        _state.update {
            it.copy(
                isWarming = false,
                isMapReady = false,
                loadProgress = 0,
                inlineError = null,
                health = MapWebViewHealth.RENDERER_LOST,
                rendererLossCount = nextLossCount,
                rendererCrashDetected = didCrash,
                autoRecoveryExhausted = nextDelay == null,
            )
        }
        scheduleAutoRecoveryIfEligible()
        return true
    }

    private fun scheduleAutoRecoveryIfEligible() {
        val snapshot = _state.value
        val targetUrl = lastRequestedUrl
        val validator = validateUrlProvider
        val cookiePrimer = primeCookiesProvider
        if (targetUrl.isNullOrBlank() || validator == null || cookiePrimer == null) return
        if (!WebViewRendererRecoveryPolicy.shouldAutoRecover(
                lossCount = snapshot.rendererLossCount,
                isScreenVisible = isScreenVisible,
                hasTargetUrl = true,
            )
        ) {
            return
        }
        val delayMs = WebViewRendererRecoveryPolicy.computeAutoRecoveryDelayMs(snapshot.rendererLossCount)
            ?: return
        autoRecoveryJob?.cancel()
        autoRecoveryJob = scope.launch {
            _state.update { it.copy(health = MapWebViewHealth.RECOVERING) }
            delay(delayMs)
            if (isScreenVisible && _state.value.isRendererLost) {
                ensureLoaded(
                    rawUrl = targetUrl,
                    validateUrlOnIo = validator,
                    primeCookiesOnIo = cookiePrimer,
                    forceReload = true,
                )
            }
        }
    }

    private fun tearDownWebViewInstance(target: WebView?) {
        val wv = target ?: return
        runCatching {
            wv.setOnTouchListener(null)
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.removeJavascriptInterface(CompanionAndroidBridge.INTERFACE_NAME)
            if (webMessageOriginRule != null &&
                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
            ) {
                WebViewCompat.removeWebMessageListener(wv, WEB_MESSAGE_CHANNEL_NAME)
            }
            wv.stopLoading()
            wv.removeAllViews()
            wv.destroy()
        }
    }

    private fun installOriginScopedWebMessageChannel(wv: WebView, origin: WebOrigin) {
        val originRule = WebViewRendererRecoveryPolicy.formatOriginRule(origin)
        if (webMessageOriginRule == originRule) return
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return@runCatching
            if (webMessageOriginRule != null) {
                WebViewCompat.removeWebMessageListener(wv, WEB_MESSAGE_CHANNEL_NAME)
            }
            WebViewCompat.addWebMessageListener(
                wv,
                WEB_MESSAGE_CHANNEL_NAME,
                setOf(originRule),
            ) { _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame) return@addWebMessageListener
                if (!SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, sourceOrigin.toString())) {
                    return@addWebMessageListener
                }
                dispatchOriginScopedWebMessage(message.data)
            }
            webMessageOriginRule = originRule
        }
    }

    internal fun dispatchOriginScopedWebMessage(rawJson: String?): Boolean {
        val raw = rawJson?.trim().orEmpty()
        if (raw.isBlank()) return false
        val root = runCatching { webMessageJson.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return false
        val action = root["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
            ?: return false
        return when (action) {
            "map_ready" -> {
                markMapReadyFromJs()
                true
            }
            "view_changed" -> {
                val view = CompanionAndroidBridgeHelper.normalizeViewName(
                    root["view"]?.jsonPrimitive?.contentOrNull,
                ) ?: return false
                onViewChanged(view)
                true
            }
            "open_sub_view" -> {
                val target = CompanionAndroidBridgeHelper.resolveSubViewTarget(
                    root["target"]?.jsonPrimitive?.contentOrNull,
                ) ?: return false
                onOpenSubView(target)
                true
            }
            "request_location_sync" -> {
                onRequestLocationSync()
                true
            }
            "cobuild_event" -> {
                onCoBuildEvent(root["detail"]?.toString())
                true
            }
            "haptic" -> {
                val style = root["style"]?.jsonPrimitive?.contentOrNull
                bridge?.triggerHaptic(style)
                true
            }
            else -> false
        }
    }

    internal fun hasActiveWebViewForTest(): Boolean = webView != null

    internal fun getWebViewForTest(): WebView? = webView

    internal fun isWebGlCapabilityProbedForTest(): Boolean = webglCapabilityProbed

    internal fun isGpuPausedForTest(): Boolean = isGpuPaused

    internal fun triggerRenderProcessGoneForTest(didCrash: Boolean): Boolean =
        handleRenderProcessGone(webView, didCrash)

    private fun handleWebGlUnsupported() {
        fallbackReadyJob?.cancel()
        _state.update {
            it.copy(
                isWarming = false,
                isMapReady = false,
                webGlCapability = "none",
                health = MapWebViewHealth.UNSUPPORTED_WEBGL,
                inlineError = it.inlineError,
            )
        }
    }

    private fun runPostLoadSanityAndReadyCheck(view: WebView) {
        // Verify DOM & stylesheets loaded cleanly (never blind clearCache!)
        runCatching {
            view.evaluateJavascript(SafeWebViewProxyHelper.STYLESHEET_SANITY_PROBE_JS) { probe ->
                if (webView !== view) return@evaluateJavascript
                val broken = SafeWebViewProxyHelper.isPageUnstyledOrBroken(
                    jsProbeResult = probe,
                    criticalAssetFailed = criticalAssetFailed,
                )
                if (broken) {
                    // Never kick an already-ready live Earth out to the fallback card on a transient
                    // in-page WebGL recovery DOM/canvas rebuild blip when no critical failure occurred.
                    if (_state.value.isMapReady && !criticalAssetFailed) {
                        return@evaluateJavascript
                    }
                    fallbackReadyJob?.cancel()
                    _state.update {
                        it.copy(
                            isWarming = false,
                            isMapReady = false,
                            health = MapWebViewHealth.ERROR,
                            inlineError = RetainedMapWebViewHelper.resolveBrokenPageError(
                                existingInlineError = it.inlineError,
                                criticalHttpStatus = lastCriticalHttpErrorStatus,
                            ),
                        )
                    }
                } else if (_state.value.isMapReady) {
                    _state.update {
                        it.copy(
                            isWarming = false,
                            health = MapWebViewHealth.HEALTHY,
                        )
                    }
                } else {
                    // Check if page already signaled window.__MC_READY__ before onPageFinished;
                    // otherwise wait briefly for CompanionAndroidBridge.onMapReady() then crossfade!
                    runCatching {
                        view.evaluateJavascript("(function(){return window.__MC_READY__===true?'1':'0';})();") { readyFlag ->
                            if (webView !== view) return@evaluateJavascript
                            if (readyFlag?.trim()?.trim('"') == "1") {
                                markMapReadyFromJs()
                            } else {
                                fallbackReadyJob?.cancel()
                                fallbackReadyJob = scope.launch {
                                    delay(MAP_READY_FALLBACK_DELAY_MS)
                                    if (!_state.value.isMapReady &&
                                        _state.value.inlineError == null &&
                                        !_state.value.isWebGlUnsupported &&
                                        !_state.value.isRendererLost
                                    ) {
                                        _state.update {
                                            it.copy(
                                                isWarming = false,
                                                isMapReady = true,
                                                health = MapWebViewHealth.HEALTHY,
                                                rendererLossCount = 0,
                                                rendererCrashDetected = false,
                                                autoRecoveryExhausted = false,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun markMapReadyFromJs() {
        fallbackReadyJob?.cancel()
        if (_state.value.isWebGlUnsupported) return
        _state.update {
            it.copy(
                isWarming = false,
                isMapReady = true,
                inlineError = null,
                health = MapWebViewHealth.HEALTHY,
                rendererLossCount = 0,
                rendererCrashDetected = false,
                autoRecoveryExhausted = false,
            )
        }
    }

    private fun applyCookies(cookiePairs: List<Pair<String, String>>) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cookiePairs.forEach { (url, cookie) ->
                if (url.isNotBlank() && cookie.isNotBlank()) {
                    cm.setCookie(url, cookie)
                }
            }
            cm.flush()
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface", "ClickableViewAccessibility")
    private fun getOrCreateWebView(): WebView {
        webView?.let { return it }
        val created = (webViewFactoryForTest?.invoke(activityContext) ?: WebView(activityContext)).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            RetainedMapWebViewHelper.configureMapWebViewForGestures(this)

            runCatching {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, false)
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    _state.update { it.copy(loadProgress = newProgress) }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    val handler = onShowFileChooserHandler ?: return false
                    return runCatching { handler(filePathCallback, fileChooserParams) }.getOrDefault(false)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    criticalAssetFailed = false
                    lastCriticalHttpErrorStatus = null
                    _state.update {
                        it.copy(
                            isWarming = true,
                            inlineError = null,
                            health = if (it.isRendererLost) MapWebViewHealth.RECOVERING else MapWebViewHealth.WARMING,
                        )
                    }
                }

                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    if (view == null || finishedUrl.isNullOrBlank() || finishedUrl == "about:blank") return
                    if (webView !== view) return
                    // 1. Install lightweight view-sync fallback hook
                    runCatching { view.evaluateJavascript(RetainedMapWebViewHelper.VIEW_SYNC_FALLBACK_JS, null) }
                    // 2. Probe WebGL2/WebGL capability AT MOST ONCE per WebView session to avoid leaking contexts
                    if (webglCapabilityProbed) {
                        val cached = cachedWebGlCapability ?: _state.value.webGlCapability
                        if (cached == "none" && !_state.value.isMapReady) {
                            handleWebGlUnsupported()
                        } else {
                            runPostLoadSanityAndReadyCheck(view)
                        }
                        return
                    }
                    webglCapabilityProbed = true
                    runCatching {
                        view.evaluateJavascript(SafeWebViewProxyHelper.WEBGL_CAPABILITY_PROBE_JS) { rawGl ->
                            if (webView !== view) return@evaluateJavascript
                            val capability = rawGl?.trim()?.trim('"')?.lowercase().orEmpty()
                            if (capability == "none") {
                                // Never misclassify or kick out an already-ready live Earth during transient recovery.
                                if (_state.value.isMapReady) {
                                    cachedWebGlCapability = _state.value.webGlCapability
                                        ?.takeIf { it != "none" }
                                        ?: "webgl2"
                                    runPostLoadSanityAndReadyCheck(view)
                                    return@evaluateJavascript
                                }
                                cachedWebGlCapability = "none"
                                handleWebGlUnsupported()
                                return@evaluateJavascript
                            }
                            val resolved = capability.ifBlank { "webgl2" }
                            cachedWebGlCapability = resolved
                            _state.update { it.copy(webGlCapability = resolved) }
                            runPostLoadSanityAndReadyCheck(view)
                        }
                    }.onFailure {
                        webglCapabilityProbed = false
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    if (target.isBlank()) return true
                    val scheme = Uri.parse(target).scheme?.lowercase().orEmpty()
                    if (scheme != "http" && scheme != "https") return true
                    if (!SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, target)) {
                        return true
                    }
                    val logical = SafeWebViewProxyHelper.stripUrlFragment(target)
                    if (preApprovedLogicalUrls.contains(logical)) {
                        return false
                    }
                    val validator = validateUrlProvider ?: return true
                    scope.launch {
                        val check = withContext(Dispatchers.IO) { validator(target) }
                        check.fold(
                            onSuccess = { approved ->
                                val norm = SafeWebViewProxyHelper.normalizeMapProxyUrl(approved)
                                preApprovedLogicalUrls.add(SafeWebViewProxyHelper.stripUrlFragment(norm))
                                view?.loadUrl(norm)
                            },
                            onFailure = { err ->
                                _state.update {
                                    it.copy(inlineError = err.message ?: "已拦截不安全的跳转地址")
                                }
                            },
                        )
                    }
                    return true
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    val status = errorResponse?.statusCode ?: 0
                    val reqUrl = request?.url?.toString().orEmpty()
                    val isMainFrame = request?.isForMainFrame == true
                    if (status >= 400 && SafeWebViewProxyHelper.isCriticalAssetUrl(
                            url = reqUrl,
                            isForMainFrame = isMainFrame,
                        )
                    ) {
                        if (isMainFrame) {
                            criticalAssetFailed = true
                            lastCriticalHttpErrorStatus = status
                            fallbackReadyJob?.cancel()
                            _state.update {
                                it.copy(
                                    isWarming = false,
                                    isMapReady = false,
                                    health = MapWebViewHealth.ERROR,
                                    inlineError = "实景地球服务响应异常（HTTP $status），可点击重试",
                                )
                            }
                        } else if (!_state.value.isMapReady) {
                            criticalAssetFailed = true
                            if (lastCriticalHttpErrorStatus == null) {
                                lastCriticalHttpErrorStatus = status
                            }
                        }
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true) {
                        criticalAssetFailed = true
                        fallbackReadyJob?.cancel()
                        _state.update {
                            it.copy(
                                isWarming = false,
                                isMapReady = false,
                                health = MapWebViewHealth.ERROR,
                                inlineError = "实景地球暂时无法连接，轻简地图卡片仍可正常使用",
                            )
                        }
                    } else if (!_state.value.isMapReady) {
                        val reqUrl = request?.url?.toString().orEmpty()
                        if (SafeWebViewProxyHelper.isCriticalAssetUrl(reqUrl, false)) {
                            criticalAssetFailed = true
                        }
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?,
                ): Boolean {
                    return handleRenderProcessGone(
                        deadView = view,
                        didCrash = detail?.didCrash() == true,
                    )
                }
            }
        }

        val jsBridge = CompanionAndroidBridge(
            context = activityContext.applicationContext,
            scope = scope,
            hapticEngine = hapticEngine,
            viewRefProvider = { webView },
            onMapReadyCallback = ::markMapReadyFromJs,
            onOpenNativeSubViewCallback = { target -> onOpenSubView(target) },
            onRequestLocationSyncCallback = { onRequestLocationSync() },
            onPostcardFeedbackCallback = { msg -> onBridgeFeedback(msg) },
            onViewChangedCallback = { viewName -> onViewChanged(viewName) },
            onCoBuildEventCallback = { detailJson -> onCoBuildEvent(detailJson) },
            onOpenQuickChatCallback = { quickChatCtx -> onOpenQuickChat(quickChatCtx) },
        )
        created.addJavascriptInterface(jsBridge, CompanionAndroidBridge.INTERFACE_NAME)
        bridge = jsBridge
        webView = created
        return created
    }

    companion object {
        private const val MAP_READY_FALLBACK_DELAY_MS = 1_100L
        const val WEB_MESSAGE_CHANNEL_NAME = "CompanionAndroidChannel"
        private val webMessageJson = Json { ignoreUnknownKeys = true }
    }
}

val LocalRetainedMapWebViewHost = staticCompositionLocalOf<RetainedMapWebViewHost?> { null }
