package com.companion.space.feature.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.IndoorLayoutUpdatedEvent
import com.companion.space.core.model.MapMemoryAddedEvent
import com.companion.space.core.model.MapPhotoPinnedEvent
import com.companion.space.core.model.RoomCoBuildDeltaEvent
import com.companion.space.core.model.RoomProposalEvent
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.WebOrigin
import com.companion.space.ui.components.isLikelyImageDownload
import okhttp3.OkHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
    val sessionEpoch: Long = 0L,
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
        val formattedHost = if (origin.host.contains(':') && !origin.host.startsWith("[")) {
            "[${origin.host}]"
        } else {
            origin.host
        }
        return if (isDefaultPort) {
            "${origin.scheme}://$formattedHost"
        } else {
            "${origin.scheme}://$formattedHost:${origin.port}"
        }
    }
}

/**
 * Pure JVM-testable sliding-window circuit breaker for Activity-retained WebView 401 self-healing.
 *
 * Guarantees two complementary invariants:
 * 1. **Zero permanent lockout across multi-day WebView lifetimes**:
 *    - `reset()` clears attempt history whenever the map reaches ready state (`markMapReadyFromJs`),
 *      on explicit `forceReload = true`, or after a clean silent session refresh succeeds.
 *    - Attempts automatically age out after [windowMs] (default 60s), so 10+ consecutive natural
 *      cookie rotations or server restarts self-heal 100%.
 * 2. **Burst-loop protection**:
 *    - Within a single [windowMs] burst without recovery, at most [maxAttemptsPerWindow] (2)
 *      attempts are permitted, gated by [cooldownMs] and single-flight `inFlight` deduplication.
 */
class Auth401RecoveryTracker(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxAttemptsPerWindow: Int = DEFAULT_MAX_ATTEMPTS_PER_WINDOW,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val recentAttemptTimestamps = ArrayDeque<Long>()
    private var lastAttemptAtMs: Long = 0L
    private var inFlight: Boolean = false

    @Synchronized
    fun tryAcquire(nowMs: Long = clockMs()): Boolean {
        if (inFlight) return false
        pruneExpiredLocked(nowMs)
        if (recentAttemptTimestamps.size >= maxAttemptsPerWindow) return false
        if (lastAttemptAtMs > 0L && (nowMs - lastAttemptAtMs) in 0L until cooldownMs) return false
        inFlight = true
        lastAttemptAtMs = nowMs
        recentAttemptTimestamps.addLast(nowMs)
        return true
    }

    @Synchronized
    fun onCompleted(resetCounterOnSuccess: Boolean = false) {
        inFlight = false
        if (resetCounterOnSuccess) {
            recentAttemptTimestamps.clear()
            lastAttemptAtMs = 0L
        }
    }

    @Synchronized
    fun reset() {
        recentAttemptTimestamps.clear()
        lastAttemptAtMs = 0L
    }

    @Synchronized
    fun recentAttemptCount(nowMs: Long = clockMs()): Int {
        pruneExpiredLocked(nowMs)
        return recentAttemptTimestamps.size
    }

    @Synchronized
    fun isInFlight(): Boolean = inFlight

    private fun pruneExpiredLocked(nowMs: Long) {
        while (recentAttemptTimestamps.isNotEmpty() &&
            (nowMs - recentAttemptTimestamps.first()) >= windowMs
        ) {
            recentAttemptTimestamps.removeFirst()
        }
    }

    companion object {
        const val DEFAULT_WINDOW_MS: Long = 60_000L
        const val DEFAULT_MAX_ATTEMPTS_PER_WINDOW: Int = 2
        const val DEFAULT_COOLDOWN_MS: Long = 15_000L
    }
}

/**
 * Pure JVM-testable single-shot guarded recovery tracker for stale-bundle `/dist/chunks/` or
 * `/dist/boot.js` HTTP >= 400 errors. Allows at most ONE cache-clearing reload per 5-minute window
 * so stale Chromium caches self-heal automatically without ever looping infinitely.
 */
class ChunkCacheRecoveryTracker(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var lastRecoveryAtMs: Long = Long.MIN_VALUE
    private var inFlight: Boolean = false

    @Synchronized
    fun tryAcquire(nowMs: Long = clockMs()): Boolean {
        if (inFlight) return false
        if (lastRecoveryAtMs != Long.MIN_VALUE && (nowMs - lastRecoveryAtMs) in 0L until windowMs) {
            return false
        }
        inFlight = true
        lastRecoveryAtMs = nowMs
        return true
    }

    @Synchronized
    fun onCompleted() {
        inFlight = false
    }

    @Synchronized
    fun reset() {
        inFlight = false
        lastRecoveryAtMs = Long.MIN_VALUE
    }

    @Synchronized
    fun isInFlight(): Boolean = inFlight

    companion object {
        const val DEFAULT_WINDOW_MS: Long = 5 * 60_000L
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
            "if(typeof window.__MC_SWITCH_VIEW__==='function'){return window.__MC_SWITCH_VIEW__(v)===true;}" +
            "var b=document.querySelector('.mc-triad-btn[data-view=\"'+v+'\"]');" +
            "if(b){b.click();return;}" +
            "}catch(e){}})('$normalized');"
    }

    /**
     * Switches indoor studio render mode strictly to supported canonical `"2d"` floorplan mode
     * (`map_companion` v1.1.1 / web v2.8 retired legacy `3d`/`voxel` indoor modes).
     */
    fun buildSwitchRenderModeScript(rawMode: String): String {
        val normalized = CompanionAndroidBridgeHelper.normalizeRenderMode(rawMode) ?: "2d"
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
        is CompanionPushEvent.PresenceUpdate ->
            "presence_update" to bridgeJson.encodeToString(CompanionPresence.serializer(), event.presence)
        is CompanionPushEvent.SceneUpdate ->
            "scene_update" to event.rawPayloadJson
        is CompanionPushEvent.UiPrefsUpdated ->
            "ui_prefs_updated" to event.rawPayloadJson
        is CompanionPushEvent.MapChanged ->
            "map_changed" to buildJsonObject {
                put("event_id", event.eventId)
                event.revision?.let { put("revision", it) }
                put("scope", event.scope)
                put("role_id", event.roleId)
                put("world_id", event.worldId)
                put("kind", event.kind)
            }.toString()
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
        if (criticalHttpStatus == 403) {
            return "实景地球资源返回 HTTP 403，请确认电脑端「陪伴地图」插件已更新至最新版本并放行 /dist/ 代理路径"
        }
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

    private val SAFE_HEX_COLOR_REGEX = Regex("^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$")

    /** Re-prime gateway map session cookie every 45 min (safely ahead of 1h TTL). */
    const val COOKIE_REPRIME_INTERVAL_MS: Long = 45 * 60 * 1_000L

    fun shouldReprimeCookiesOnRevisit(lastPrimedAtMs: Long, nowMs: Long): Boolean {
        if (lastPrimedAtMs <= 0L) return true
        return (nowMs - lastPrimedAtMs) >= COOKIE_REPRIME_INTERVAL_MS
    }

    val CANONICAL_MAP_THEMES: Set<String> = setOf(
        "dawn",
        "courtyard",
        "dusk",
        "night",
        "walnut",
        "contrast",
    )

    val EXTENDED_BOTANICAL_MAP_THEMES: Set<String> = setOf(
        "botanical",
        "botanical_dark",
    )

    private val DARK_CANONICAL_THEMES: Set<String> = setOf("night", "walnut", "botanical_dark")

    /**
     * Resolves an Android light/dark mode or explicit theme hint onto one of the 6 canonical
     * Cottage/Map WebUI theme IDs (`dawn`, `courtyard`, `dusk`, `night`, `walnut`, `contrast`)
     * or the extended botanical theme IDs (`botanical`, `botanical_dark`).
     *
     * Maps Android light mode cleanly to `courtyard` (botanical sage) instead of legacy `"light"`
     * (which the map CSS mapped to warm brown `dawn`), and dark mode to `night`.
     */
    fun resolveCanonicalMapTheme(
        isDark: Boolean,
        requestedTheme: String? = null,
    ): String {
        val clean = requestedTheme?.trim()?.lowercase().orEmpty()
        if (clean in CANONICAL_MAP_THEMES || clean in EXTENDED_BOTANICAL_MAP_THEMES) return clean
        return when (clean) {
            "light", "courtyard_sage", "moss_courtyard", "grove" -> "courtyard"
            "dark", "starlight_blueprint", "midnight_ink" -> "night"
            "botanical_light", "botanical-light" -> "botanical"
            "botanical-dark" -> "botanical_dark"
            "muji_paper", "warm_cream", "mist", "classical_copper" -> "dawn"
            "dusk_amber", "amber_dusk", "coral" -> "dusk"
            "walnut_study" -> "walnut"
            "high_contrast", "hc" -> "contrast"
            else -> if (isDark) "night" else "courtyard"
        }
    }

    fun isDarkCanonicalTheme(themeId: String): Boolean =
        themeId.trim().lowercase() in DARK_CANONICAL_THEMES

    /**
     * Zero-reload theme & OKLCH accent palette sync script for the live Map WebView:
     * invokes `window.__MC_SET_THEME__(theme, palette)` with one of the 6 canonical theme IDs
     * (`courtyard` / `night` / `dawn` / `dusk` / `walnut` / `contrast`), updates canonical
     * `--mc-canvas` / `--mc-text-soft` / `--mc-text-faint` / `--mc-accent*` CSS variables,
     * respects map-side `mcOverlayActive` (zero 500ms flash back to `dawn`), and dispatches
     * both `companion:theme-changed` and `companion:theme-change` CustomEvents without tearing
     * down the MapLibre WebGL2 context.
     */
    val NATIVE_INLINE_THEME_TOKENS: List<String> = listOf(
        "--mc-accent",
        "--mc-accent-solid",
        "--mc-accent-soft",
        "--mc-accent-quiet",
        "--mc-surface",
        "--mc-canvas",
        "--mc-text",
        "--mc-text-soft",
        "--mc-text-faint",
    )

    fun buildSetThemeScript(
        isDark: Boolean,
        accentHex: String? = null,
        accentSoftHex: String? = null,
        surfaceHex: String? = null,
        backgroundHex: String? = null,
        textPrimaryHex: String? = null,
        textSecondaryHex: String? = null,
        embedTheme: String? = null,
        textFaintHex: String? = null,
        surfaceAltHex: String? = null,
        borderHex: String? = null,
        borderStrongHex: String? = null,
    ): String {
        val canonicalTheme = resolveCanonicalMapTheme(
            isDark = isDark,
            requestedTheme = embedTheme,
        )
        val scheme = if (isDarkCanonicalTheme(canonicalTheme)) "dark" else "light"
        val safeAccent = accentHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeSoft = accentSoftHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeSurface = surfaceHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeSurfaceAlt = surfaceAltHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeBorder = borderHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeBorderStrong = borderStrongHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeBackground = backgroundHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeTextPrimary = textPrimaryHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeTextSecondary = textSecondaryHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val safeTextFaint = textFaintHex?.trim()?.takeIf { SAFE_HEX_COLOR_REGEX.matches(it) }
        val paletteParts = buildList {
            safeAccent?.let { add("accent:'$it'") }
            safeSoft?.let { add("accentSoft:'$it'") }
            safeSurface?.let { add("surface:'$it'") }
            safeSurfaceAlt?.let { add("surfaceAlt:'$it'") }
            safeBorder?.let { add("border:'$it'") }
            safeBorderStrong?.let { add("borderStrong:'$it'") }
            safeBackground?.let { add("background:'$it'") }
            safeTextPrimary?.let { add("textPrimary:'$it'") }
            safeTextSecondary?.let { add("textSecondary:'$it'") }
            safeTextFaint?.let { add("textFaint:'$it'") }
            add("theme:'$canonicalTheme'")
            add("mapTheme:'$canonicalTheme'")
            add("scheme:'$scheme'")
            add("embedTheme:'$canonicalTheme'")
        }
        val paletteObj = "{${paletteParts.joinToString(",")}}"
        return "(function(m,p){try{" +
            "var r=document.documentElement;" +
            "var ov=Boolean(r&&r.dataset&&r.dataset.mcOverlayActive==='true');" +
            "window.__MC_ANDROID_LOCKED_THEME__=m;" +
            "if(ov){" +
            "r.dataset.mcPreOverlayTheme=m;" +
            "r.dataset.embedTheme=p.scheme;" +
            "}else{" +
            "if(r){['--mc-accent','--mc-accent-solid','--mc-accent-soft','--mc-accent-quiet','--mc-surface','--mc-surface-alt','--mc-border','--mc-border-strong','--mc-canvas','--mc-text','--mc-text-soft','--mc-text-faint'].forEach(function(k){r.style.removeProperty(k);});}" +
            "if(typeof window.__MC_SET_THEME__==='function'){window.__MC_SET_THEME__(m,p);}" +
            "if(r){r.dataset.theme=m;r.dataset.mapTheme=m;r.dataset.embedTheme=p.scheme;" +
            "if('mcPreOverlayTheme' in r.dataset){delete r.dataset.mcPreOverlayTheme;}" +
            "if(p.accent){r.style.setProperty('--mc-accent',p.accent);r.style.setProperty('--mc-accent-solid',p.accent);}" +
            "if(p.accentSoft){r.style.setProperty('--mc-accent-soft',p.accentSoft);r.style.setProperty('--mc-accent-quiet',p.accentSoft);}" +
            "if(p.surface)r.style.setProperty('--mc-surface',p.surface);" +
            "if(p.surfaceAlt)r.style.setProperty('--mc-surface-alt',p.surfaceAlt);" +
            "if(p.border)r.style.setProperty('--mc-border',p.border);" +
            "if(p.borderStrong)r.style.setProperty('--mc-border-strong',p.borderStrong);" +
            "if(p.background)r.style.setProperty('--mc-canvas',p.background);" +
            "if(p.textPrimary)r.style.setProperty('--mc-text',p.textPrimary);" +
            "if(p.textSecondary)r.style.setProperty('--mc-text-soft',p.textSecondary);" +
            "if(p.textFaint)r.style.setProperty('--mc-text-faint',p.textFaint);}}" +
            "var d={theme:m,mapTheme:m,dark:(p.scheme==='dark'),scheme:p.scheme,embedTheme:m,palette:p};" +
            "window.dispatchEvent(new CustomEvent('companion:theme-changed',{detail:d}));" +
            "window.dispatchEvent(new CustomEvent('companion:theme-change',{detail:d}));" +
            "}catch(e){}})('$canonicalTheme',$paletteObj);"
    }

    /**
     * Queries the live Map WebView back-stack hook (`window.__MC_HANDLE_BACK__()`), closing any
     * open lightbox, #7 postcard dialog, tool drawer, search popover, or map pin popover before
     * leaving the screen. Returns `'1'` when consumed, `'0'` otherwise.
     */
    const val HANDLE_BACK_JS: String =
        "(function(){try{" +
            "if(typeof window.__MC_HANDLE_BACK__==='function'&&window.__MC_HANDLE_BACK__()){return '1';}" +
            "var pop=document.querySelector('#map-place-popover.is-open');" +
            "if(pop){var pc=pop.querySelector('#btn-close-popover,[data-close],.close-btn,button');if(pc){pc.click();return '1';}}" +
            "var lb=document.querySelector('#scene-art-lightbox.is-open,.mc-scene-lightbox.is-open,.mc-postcard-backdrop.is-open');" +
            "if(lb){var c=lb.querySelector('[data-close],.mc-scene-lb-close,.close-btn,button');if(c){c.click();return '1';}}" +
            "return '0';}catch(e){return '0';}})();"

    /** Notifies map JS after silent 401 cookie / Bearer refresh so WS/SSE reconnect immediately. */
    const val AUTH_REFRESHED_JS: String =
        "(function(){try{" +
            "if(typeof window.__MC_ON_AUTH_REFRESHED__==='function'){window.__MC_ON_AUTH_REFRESHED__();}" +
            "else{window.dispatchEvent(new CustomEvent('companion:auth-refreshed'));}" +
            "}catch(e){}})();"

    /**
     * Non-destructive notification dispatched to map JS when silent 401 refresh fails or returns
     * no valid session cookies, allowing frontend resilience to back off instead of replaying a
     * whole-screen 401 tile storm.
     */
    const val AUTH_REFRESH_FAILED_JS: String =
        "(function(){try{" +
            "if(typeof window.__MC_ON_AUTH_REFRESH_FAILED__==='function'){window.__MC_ON_AUTH_REFRESH_FAILED__();}" +
            "else{window.dispatchEvent(new CustomEvent('companion:auth-refresh-failed'));}" +
            "}catch(e){}})();"

    fun filterValidCookies(cookies: List<Pair<String, String>>): List<Pair<String, String>> =
        cookies.filter { (url, cookie) -> url.isNotBlank() && cookie.isNotBlank() }

    /**
     * Strictly guards [AUTH_REFRESHED_JS] injection: returns `true` ONLY when silent auth refresh
     * succeeded AND produced at least one non-blank session cookie entry.
     */
    fun shouldNotifyWebViewAuthRefreshed(
        refreshSucceeded: Boolean,
        freshCookies: List<Pair<String, String>>,
    ): Boolean = refreshSucceeded && filterValidCookies(freshCookies).isNotEmpty()

    /** Notifies live map JS after Wi-Fi <-> 5G gateway endpoint switch so SSE/WS rebind without reloading WebGL2. */
    fun buildEndpointRoamedScript(newBaseUrl: String): String {
        val escaped = bridgeJson.encodeToString(String.serializer(), newBaseUrl.trim().trimEnd('/'))
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        return "(function(u){try{" +
            "if(typeof window.__MC_ON_ENDPOINT_ROAMED__==='function'){window.__MC_ON_ENDPOINT_ROAMED__(u);}" +
            "window.dispatchEvent(new CustomEvent('companion:endpoint-roamed',{detail:{baseUrl:u}}));" +
            "}catch(e){}})($escaped);"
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
    private val okHttpClient: OkHttpClient? = null,
    private val sessionTokenProvider: (suspend () -> String?)? = null,
    private val sessionOwner: (() -> Pair<String?, String>)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(RetainedMapWebState())
    val state: StateFlow<RetainedMapWebState> = _state.asStateFlow()

    @Volatile
    private var webView: WebView? = null
    @Volatile
    private var pairingId: String? = null
    private var reprimeJob: Job? = null
    private val cookieSites = mutableSetOf<String>()

    private fun ownsUrl(url: String): Boolean {
        val (id, base) = sessionOwner?.invoke() ?: return true
        return id != null && id == pairingId &&
            SafeWebViewOriginGuard.isSameOrigin(SafeWebViewOriginGuard.extractOrigin(base), url)
    }

    fun bindPairing(id: String?) {
        if (id == pairingId) return
        releaseWebView()
        pairingId = id
    }

    private var bridge: CompanionAndroidBridge? = null
    @Volatile
    private var trustedOrigin: WebOrigin? = null
    private val preApprovedLogicalUrls = Collections.synchronizedSet(mutableSetOf<String>())
    private var fallbackReadyJob: Job? = null
    private var activeLoadJob: Job? = null
    private var autoRecoveryJob: Job? = null
    private var validateUrlProvider: (suspend (String) -> Result<String>)? = null
    private var primeCookiesProvider: (suspend () -> List<Pair<String, String>>?)? = null
    private var lastRequestedUrl: String? = null
    @Volatile
    private var lastKnownTopLevelUrl: String? = null
    private var activeContainer: ViewGroup? = null
    private var webMessageOriginRule: String? = null
    private var documentStartScriptHandler: ScriptHandler? = null
    private var legacyJsInterfaceAttached: Boolean = false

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

    @Volatile
    private var webResourceInterceptor: SafeWebViewResourceInterceptor? = null

    @Volatile
    private var onRecoverAuthProvider: (suspend () -> Pair<String?, List<Pair<String, String>>>)? = null

    @Volatile
    private var lastCookiePrimedAtMs: Long = 0L

    internal val auth401Tracker: Auth401RecoveryTracker = Auth401RecoveryTracker(
        windowMs = AUTH_401_RECOVERY_WINDOW_MS,
        maxAttemptsPerWindow = MAX_401_RECOVERIES_PER_WINDOW,
        cooldownMs = AUTH_401_RECOVERY_COOLDOWN_MS,
    )

    internal val chunkCacheRecoveryTracker: ChunkCacheRecoveryTracker = ChunkCacheRecoveryTracker()

    internal var webViewFactoryForTest: ((Context) -> WebView)? = null

    internal var cookieFlushObserverForTest: (() -> Unit)? = null

    @Volatile
    private var onOpenSubView: (CompanionAndroidBridgeHelper.NativeSubViewTarget) -> Unit = {}

    @Volatile
    private var onRequestLocationSync: () -> Unit = {}

    @Volatile
    private var onBridgeFeedback: (String) -> Unit = {}

    @Volatile
    private var onViewChanged: (String) -> Unit = {}

    private val navigation = MapPageNavigation()

    private fun reportViewChanged(view: String) {
        val segment = MapTopSegment.fromWebViewKey(view) ?: return
        navigation.report(segment)
        onViewChanged(segment.webViewKey)
    }

    @Volatile
    private var onCoBuildEvent: (String?) -> Unit = {}

    @Volatile
    private var onOpenQuickChat: (CompanionAndroidBridgeHelper.QuickChatContext) -> Unit = {}

    @Volatile
    private var onNavigateToCottage: () -> Unit = {}

    @Volatile
    private var onCloseMapView: () -> Unit = {}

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
        webResourceInterceptor: SafeWebViewResourceInterceptor? = this.webResourceInterceptor,
        onRecoverAuthOnIo: (suspend () -> Pair<String?, List<Pair<String, String>>>)? = this.onRecoverAuthProvider,
        onNavigateToCottage: () -> Unit = {},
        onCloseMapView: () -> Unit = {},
    ) {
        this.onOpenSubView = onOpenNativeSubView
        this.onRequestLocationSync = onRequestLocationSync
        this.onBridgeFeedback = onFeedback
        this.onViewChanged = onViewChanged
        this.onCoBuildEvent = onCoBuildEvent
        this.onOpenQuickChat = onOpenQuickChat
        this.onShowFileChooserHandler = onShowFileChooser
        this.webResourceInterceptor = webResourceInterceptor
        this.onRecoverAuthProvider = onRecoverAuthOnIo
        this.onNavigateToCottage = onNavigateToCottage
        this.onCloseMapView = onCloseMapView
        bridge?.updateCallbacks(
            onMapReady = ::markMapReadyFromJs,
            onOpenNativeSubView = onOpenNativeSubView,
            onRequestLocationSync = onRequestLocationSync,
            onPostcardFeedback = onFeedback,
            onViewChanged = ::reportViewChanged,
            onCoBuildEvent = onCoBuildEvent,
            onOpenQuickChat = onOpenQuickChat,
            onRequestSessionRefresh = ::recoverAuthAndPrimeCookiesSyncOnIo,
            onAuthExpired = { triggerAuthRecoveryOn401(isMainFrame = false, allowResetOnSilentSuccess = true) },
            onNavigateToCottage = onNavigateToCottage,
            onCloseMapView = onCloseMapView,
        )
    }

    /**
     * Releases all screen-scoped Compose & ViewModel callbacks on `MapStageScreen.onDispose`
     * so Activity-retained WebView host NEVER leaks destroyed ViewModels or permission launchers.
     */
    fun unbindScreenCallbacks() {
        onOpenSubView = {}
        onRequestLocationSync = {}
        onBridgeFeedback = {}
        onViewChanged = {}
        onCoBuildEvent = {}
        onOpenQuickChat = {}
        onNavigateToCottage = {}
        onCloseMapView = {}
        onShowFileChooserHandler = null
        webResourceInterceptor = null
        onRecoverAuthProvider = null
        bridge?.clearScreenCallbacks()
    }

    /**
     * Updates light/dark mode and Botanical/OKLCH accent palette in-place inside the live Map WebView
     * without reloading or destroying WebGL2.
     */
    fun applyThemeLive(
        isDark: Boolean,
        accentHex: String? = null,
        accentSoftHex: String? = null,
        surfaceHex: String? = null,
        backgroundHex: String? = null,
        textPrimaryHex: String? = null,
        textSecondaryHex: String? = null,
        embedTheme: String? = null,
        textFaintHex: String? = null,
        surfaceAltHex: String? = null,
        borderHex: String? = null,
        borderStrongHex: String? = null,
    ) {
        val wv = webView ?: return
        val script = RetainedMapWebViewHelper.buildSetThemeScript(
            isDark = isDark,
            accentHex = accentHex,
            accentSoftHex = accentSoftHex,
            surfaceHex = surfaceHex,
            backgroundHex = backgroundHex,
            textPrimaryHex = textPrimaryHex,
            textSecondaryHex = textSecondaryHex,
            embedTheme = embedTheme,
            textFaintHex = textFaintHex,
            surfaceAltHex = surfaceAltHex,
            borderHex = borderHex,
            borderStrongHex = borderStrongHex,
        )
        runCatching { wv.evaluateJavascript(script, null) }
    }

    /**
     * Gives the live Map WebView first chance to consume system Back (closing lightbox, #7 postcard,
     * tool drawer, or search dropdown). A later action or page change cancels the result.
     */
    fun tryHandleWebBack(onResult: (consumed: Boolean) -> Unit) {
        val wv = webView
        if (wv == null || !_state.value.isMapReady) {
            onResult(false)
            return
        }
        val request = navigation.beginBack()
        fun applyResult(consumed: Boolean) {
            if (wv === webView && isScreenVisible && navigation.isCurrent(request)) onResult(consumed)
        }
        runCatching {
            wv.evaluateJavascript(RetainedMapWebViewHelper.HANDLE_BACK_JS) { raw ->
                val clean = raw?.trim()?.trim('"')
                applyResult(clean == "1" || clean.equals("true", ignoreCase = true))
            }
        }.onFailure { applyResult(false) }
    }

    private suspend fun recoverAuthAndPrimeCookiesSyncOnIo(): Boolean {
        val owner = webView ?: return false
        val recoverFn = onRecoverAuthProvider
        val cookiePrimer = primeCookiesProvider
        var refreshSucceeded = false
        val (_, freshCookies) = if (recoverFn != null) {
            runCatching { withContext(Dispatchers.IO) { recoverFn() } }
                .onSuccess { refreshSucceeded = true }
                .getOrDefault(null to emptyList())
        } else if (cookiePrimer != null) {
            null to runCatching { withContext(Dispatchers.IO) { cookiePrimer() } }
                .onSuccess { refreshSucceeded = true }
                .getOrNull().orEmpty()
        } else {
            return false
        }
        val validFreshCookies = RetainedMapWebViewHelper.filterValidCookies(freshCookies)
        if (!RetainedMapWebViewHelper.shouldNotifyWebViewAuthRefreshed(refreshSucceeded, validFreshCookies)) {
            runCatching {
                Log.w(
                    LOG_TAG,
                    "Sync map auth refresh yielded no valid cookies (succeeded=$refreshSucceeded); skipping AUTH_REFRESHED_JS",
                )
            }
            return false
        }
        return withContext(Dispatchers.Main.immediate) {
            if (webView !== owner || !applyCookies(validFreshCookies) || webView !== owner) return@withContext false
            lastCookiePrimedAtMs = System.currentTimeMillis()
            auth401Tracker.reset()
            webView?.let { wv ->
                runCatching { wv.evaluateJavascript(RetainedMapWebViewHelper.AUTH_REFRESHED_JS, null) }
            }
            true
        }
    }

    internal fun triggerAuthRecoveryOn401(
        isMainFrame: Boolean,
        allowResetOnSilentSuccess: Boolean = false,
    ): Boolean {
        val owner = webView ?: return false
        val recoverFn = onRecoverAuthProvider
        val cookiePrimer = primeCookiesProvider
        if (recoverFn == null && cookiePrimer == null) return false
        if (!auth401Tracker.tryAcquire()) return false

        scope.launch {
            var resetAfterSilentRefresh = false
            try {
                var refreshSucceeded = false
                val (freshUrl, freshCookies) = if (recoverFn != null) {
                    runCatching { withContext(Dispatchers.IO) { recoverFn() } }
                        .onSuccess { refreshSucceeded = true }
                        .getOrDefault(null to emptyList())
                } else {
                    null to runCatching { withContext(Dispatchers.IO) { cookiePrimer!!.invoke() } }
                        .onSuccess { refreshSucceeded = true }
                        .getOrNull().orEmpty()
                }
                val validFreshCookies = RetainedMapWebViewHelper.filterValidCookies(freshCookies)
                if (!isActive || webView !== owner || isAppBackgrounded) return@launch
                val hasValidRefreshedAuth = RetainedMapWebViewHelper.shouldNotifyWebViewAuthRefreshed(
                    refreshSucceeded = refreshSucceeded,
                    freshCookies = validFreshCookies,
                ) && applyCookies(validFreshCookies)
                if (!isActive || webView !== owner) return@launch
                if (hasValidRefreshedAuth) {
                    lastCookiePrimedAtMs = System.currentTimeMillis()
                }
                val wasReady = _state.value.isMapReady
                if (wasReady && !isMainFrame) {
                    if (hasValidRefreshedAuth) {
                        // Silent 1h-cookie refresh without destroying live WebGL2 globe!
                        if (allowResetOnSilentSuccess) {
                            resetAfterSilentRefresh = true
                        }
                        webView?.let { wv ->
                            runCatching { wv.evaluateJavascript(RetainedMapWebViewHelper.AUTH_REFRESHED_JS, null) }
                        }
                    } else {
                        // NEVER inject AUTH_REFRESHED_JS when refresh failed or produced empty cookies:
                        // keep sliding-window cooldown active and emit redacted log + safe failure signal.
                        runCatching {
                            Log.w(
                                LOG_TAG,
                                "Silent map 401 refresh produced no valid cookies " +
                                    "(succeeded=$refreshSucceeded, recentAttempts=${auth401Tracker.recentAttemptCount()}); " +
                                    "skipping AUTH_REFRESHED_JS and keeping cooldown active",
                            )
                        }
                        webView?.let { wv ->
                            runCatching { wv.evaluateJavascript(RetainedMapWebViewHelper.AUTH_REFRESH_FAILED_JS, null) }
                        }
                    }
                } else {
                    val targetUrl = freshUrl?.takeIf { it.isNotBlank() } ?: lastRequestedUrl
                    val validator = validateUrlProvider
                    val primer = primeCookiesProvider
                    val hasFreshUrl = !freshUrl.isNullOrBlank() && freshUrl != lastRequestedUrl
                    if ((hasValidRefreshedAuth || hasFreshUrl) &&
                        !targetUrl.isNullOrBlank() &&
                        validator != null &&
                        primer != null
                    ) {
                        ensureLoadedInternal(
                            rawUrl = targetUrl,
                            validateUrlOnIo = validator,
                            primeCookiesOnIo = primer,
                            forceReload = true,
                            resetAuth401Counter = false,
                        )
                    } else if (!hasValidRefreshedAuth) {
                        runCatching {
                            Log.w(
                                LOG_TAG,
                                "Map 401 recovery yielded no valid cookies or rotated URL " +
                                    "(isMainFrame=$isMainFrame, succeeded=$refreshSucceeded, " +
                                    "recentAttempts=${auth401Tracker.recentAttemptCount()}); keeping cooldown active",
                            )
                        }
                    }
                }
            } finally {
                if (webView === owner) auth401Tracker.onCompleted(resetCounterOnSuccess = resetAfterSilentRefresh)
            }
        }
        return true
    }

    /**
     * Notifies the live map page when Wi-Fi <-> 5G gateway failover switched endpoints cleanly.
     */
    fun notifyEndpointRoamed(newBaseUrl: String) {
        val wv = webView ?: return
        if (!_state.value.isMapReady || newBaseUrl.isBlank()) return
        val script = RetainedMapWebViewHelper.buildEndpointRoamedScript(newBaseUrl)
        runCatching { wv.evaluateJavascript(script, null) }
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
        val segment = MapTopSegment.fromWebViewKey(view) ?: return
        val request = navigation.beginSwitch(segment) ?: return
        val script = RetainedMapWebViewHelper.buildSwitchViewScript(segment.webViewKey)
        runCatching {
            wv.evaluateJavascript(script) { result ->
                if (wv === webView && result == "true") navigation.confirm(request, segment)
            }
        }
    }

    /**
     * Switches indoor studio render mode to supported `"2d"` mode inside the live WebView.
     */
    fun switchIndoorRenderMode(renderMode: String = "2d") {
        val wv = webView ?: return
        val script = RetainedMapWebViewHelper.buildSwitchRenderModeScript(renderMode)
        runCatching { wv.evaluateJavascript(script, null) }
    }

    /**
     * Focuses a specific postcard/photo pin inside the live Map WebView when launched from
     * a desktop postcard widget deep link (`companion://postcard?pin_id=...`).
     */
    fun focusPin(pinId: String) {
        val wv = webView ?: return
        val safePinId = pinId.trim()
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "")
            .replace("\r", "")
        if (safePinId.isEmpty()) return
        val script = "(function(id){try{" +
            "if(typeof window.__MC_FOCUS_PIN__==='function'){window.__MC_FOCUS_PIN__(id);return;}" +
            "if(typeof window.__MC_OPEN_POSTCARD__==='function'){window.__MC_OPEN_POSTCARD__(id);return;}" +
            "window.dispatchEvent(new CustomEvent('mc:focus-pin',{detail:{pin_id:id,pinId:id}}));" +
            "}catch(_){}})('$safePinId');"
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
        if (!visible) navigation.invalidate()
        isScreenVisible = visible
        if (visible) {
            if (_state.value.isRendererLost) {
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
            webView?.let(::pauseWebViewInternal)
        }
    }

    /**
     * Suspends WebGL rendering, pauses WebView timers, and lowers renderer priority when the app
     * moves to the background (`MainActivity.onStop`) while keeping the WebView retained in memory.
     */
    fun pauseForBackground() {
        isAppBackgrounded = true
        autoRecoveryJob?.cancel()
        reprimeJob?.cancel()
        if (activeLoadJob?.isActive == true) {
            activeLoadJob?.cancel()
            _state.update { it.copy(isWarming = false) }
        }
        val wv = webView ?: return
        pauseWebViewInternal(wv)
    }

    /**
     * Restores WebView renderer priority and resumes WebGL rendering when returning to the
     * foreground (`MainActivity.onStart`), strictly when attached and visible.
     */
    fun resumeFromBackground() {
        isAppBackgrounded = false
        if (_state.value.isRendererLost) scheduleAutoRecoveryIfEligible()
        else if (isScreenVisible && !_state.value.isMapReady && !_state.value.isWarming &&
            _state.value.health != MapWebViewHealth.ERROR
        ) {
            val url = lastRequestedUrl
            val validator = validateUrlProvider
            val primer = primeCookiesProvider
            if (url != null && validator != null && primer != null) ensureLoaded(url, validator, primer)
        }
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
     * Explicit user-triggered "重新加载 3D 地图" recovery that clears WebView HTTP disk cache,
     * resets recovery guards, and forces a clean reload so stale cached entrypoints always heal.
     */
    fun manualRecoverRenderer(
        rawUrl: String? = null,
        validateUrlOnIo: (suspend (String) -> Result<String>)? = null,
        primeCookiesOnIo: (suspend () -> List<Pair<String, String>>?)? = null,
    ) {
        autoRecoveryJob?.cancel()
        autoRecoveryJob = null
        chunkCacheRecoveryTracker.reset()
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
            ensureLoadedInternal(
                rawUrl = targetUrl,
                validateUrlOnIo = validator,
                primeCookiesOnIo = cookiePrimer,
                forceReload = true,
                resetAuth401Counter = true,
                clearCacheBeforeLoad = true,
            )
        } else {
            runCatching { webView?.clearCache(true) }
        }
    }

    /**
     * Guarded single-shot cache-busting recovery when a lazy `/dist/chunks/` asset or `/dist/boot.js`
     * returns HTTP >= 400 (even after `isMapReady == true`), healing immutable-cache split-brain
     * at most once per 5-minute window so it never loops infinitely.
     */
    internal fun triggerChunkCacheRecovery(status: Int, failedUrl: String): Boolean {
        if (webView == null) return false
        val targetUrl = lastRequestedUrl?.takeIf { it.isNotBlank() } ?: return false
        val validator = validateUrlProvider ?: return false
        val cookiePrimer = primeCookiesProvider ?: return false
        if (!chunkCacheRecoveryTracker.tryAcquire()) return false
        return try {
            runCatching {
                Log.w(
                    LOG_TAG,
                    "Detected HTTP $status on bundle asset ($failedUrl); clearing WebView cache and reloading once",
                )
            }
            ensureLoadedInternal(
                rawUrl = targetUrl,
                validateUrlOnIo = validator,
                primeCookiesOnIo = cookiePrimer,
                forceReload = true,
                resetAuth401Counter = false,
                clearCacheBeforeLoad = true,
            )
            true
        } finally {
            chunkCacheRecoveryTracker.onCompleted()
        }
    }

    /**
     * Ensures the retained WebView exists and starts warming [rawUrl] if it hasn't already loaded
     * the same logical URL (ignoring `#fragment` changes). Safe to call on every recomposition or tab visit.
     */
    fun ensureLoaded(
        rawUrl: String,
        validateUrlOnIo: suspend (String) -> Result<String>,
        primeCookiesOnIo: suspend () -> List<Pair<String, String>>?,
        forceReload: Boolean = false,
    ) {
        ensureLoadedInternal(
            rawUrl = rawUrl,
            validateUrlOnIo = validateUrlOnIo,
            primeCookiesOnIo = primeCookiesOnIo,
            forceReload = forceReload,
            resetAuth401Counter = true,
            clearCacheBeforeLoad = false,
        )
    }

    private fun ensureLoadedInternal(
        rawUrl: String,
        validateUrlOnIo: suspend (String) -> Result<String>,
        primeCookiesOnIo: suspend () -> List<Pair<String, String>>?,
        forceReload: Boolean,
        resetAuth401Counter: Boolean,
        clearCacheBeforeLoad: Boolean = false,
    ) {
        val normalized = SafeWebViewProxyHelper.stripTokenQueryParam(
            SafeWebViewProxyHelper.normalizeMapProxyUrl(rawUrl),
        )
        if (normalized.isBlank() || isAppBackgrounded || !ownsUrl(normalized)) return
        val sameTarget = SafeWebViewProxyHelper.stripUrlFragment(normalized) ==
            lastRequestedUrl?.let(SafeWebViewProxyHelper::stripUrlFragment)
        if (sameTarget && _state.value.isWarming && !forceReload) return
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
            _state.value.isMapReady &&
            _state.value.inlineError == null &&
            !_state.value.isRendererLost &&
            !SafeWebViewProxyHelper.shouldReloadWebView(
                lastLoadedUrl = lastLogical,
                currentWebViewUrl = currentView.url,
                targetUrl = normalized,
            )
        ) {
            if (reprimeJob?.isActive != true && RetainedMapWebViewHelper.shouldReprimeCookiesOnRevisit(
                    lastCookiePrimedAtMs, System.currentTimeMillis(),
                )
            ) {
                reprimeJob = scope.launch {
                    val fresh = runCatching { withContext(Dispatchers.IO) { primeCookiesOnIo() } }.getOrNull()
                    if (!isActive || webView !== currentView || fresh.isNullOrEmpty()) return@launch
                    if (applyCookies(fresh) && webView === currentView && !isAppBackgrounded) {
                        lastCookiePrimedAtMs = System.currentTimeMillis()
                        currentView.evaluateJavascript(RetainedMapWebViewHelper.AUTH_REFRESHED_JS, null)
                    }
                }
            }
            return
        }

        autoRecoveryJob?.cancel()
        autoRecoveryJob = null
        activeLoadJob?.cancel()
        fallbackReadyJob?.cancel()
        reprimeJob?.cancel()
        activeLoadJob = scope.launch {
            _state.update {
                it.copy(
                    isWarming = true,
                    inlineError = null,
                    isMapReady = false,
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
            val finalUrl = SafeWebViewProxyHelper.stripTokenQueryParam(
                SafeWebViewProxyHelper.normalizeMapProxyUrl(safeUrl),
            )
            val origin = SafeWebViewOriginGuard.extractOrigin(finalUrl) ?: return@launch

            // Prime gateway HttpOnly / session cookies cleanly on IO before Chromium fetches /map/...
            val cookiePairs = runCatching {
                withContext(Dispatchers.IO) { primeCookiesOnIo() }
            }.getOrNull()
            if (!isActive || lastRequestedUrl != normalized) return@launch
            if (cookiePairs == null) {
                _state.update {
                    it.copy(
                        isWarming = false, isMapReady = false, health = MapWebViewHealth.ERROR,
                        inlineError = "暂时无法连接实景地图，请稍后重试。轻简卡片仍可使用。",
                    )
                }
                return@launch
            }
            val activeSessionToken = runCatching {
                sessionTokenProvider?.let { provider -> withContext(Dispatchers.IO) { provider() } }
            }.getOrNull()

            if (!isActive || isAppBackgrounded || lastRequestedUrl != normalized || !ownsUrl(finalUrl)) return@launch
            trustedOrigin = origin
            preApprovedLogicalUrls.clear()
            preApprovedLogicalUrls.add(SafeWebViewProxyHelper.stripUrlFragment(finalUrl))
            val primed = applyCookies(cookiePairs)
            if (!isActive || isAppBackgrounded || lastRequestedUrl != normalized || !ownsUrl(finalUrl)) return@launch
            if (primed) lastCookiePrimedAtMs = System.currentTimeMillis()
            if (!primed && (cookiePairs.isNotEmpty() || activeSessionToken.isNullOrBlank())) {
                _state.update {
                    it.copy(isWarming = false, health = MapWebViewHealth.ERROR, inlineError = "小屋未确认地图登录，请稍后重试")
                }
                return@launch
            }
            val wv = getOrCreateWebView()
            if (clearCacheBeforeLoad) {
                runCatching { wv.clearCache(true) }
            }
            if (resetAuth401Counter) {
                auth401Tracker.reset()
            }

            installOriginScopedWebMessageChannel(wv, origin)
            activeContainer?.let { container ->
                attachWebViewInstance(wv, container)
            }
            val logical = SafeWebViewProxyHelper.stripUrlFragment(finalUrl)
            _state.update { it.copy(loadedLogicalUrl = logical) }
            wv.tag = finalUrl
            val loadHeaders = SafeWebViewProxyHelper.buildMainDocumentLoadHeaders(
                url = finalUrl,
                sessionToken = activeSessionToken,
            )
            if (loadHeaders.isEmpty()) {
                wv.loadUrl(finalUrl)
            } else {
                wv.loadUrl(finalUrl, loadHeaders)
            }
        }
    }

    /**
     * Attaches the retained WebView to [container] cleanly (detaching from any previous container
     * without ever destroying WebGL2 state!).
     */
    fun attachTo(container: ViewGroup) {
        activeContainer = container
        if ((_state.value.isRendererLost || isAppBackgrounded) && webView == null) {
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
        _state.update { it.copy(inlineError = null) }
    }

    /**
     * Releases the WebView instance and cancels active child jobs WITHOUT cancelling the
     * Activity-scoped [scope]. Safe to invoke when `effectiveMapEnabled` starts `false` or flips
     * `true -> false -> true` so the 3D map initializes 100% reliably once `/status` enables it!
     */
    fun releaseWebView() {
        navigation.invalidate(clearView = true)
        isScreenVisible = false
        unbindScreenCallbacks()
        reprimeJob?.cancel()
        reprimeJob = null
        trustedOrigin = null
        preApprovedLogicalUrls.clear()
        lastRequestedUrl = null
        primeCookiesProvider = null
        validateUrlProvider = null
        lastCookiePrimedAtMs = 0L
        auth401Tracker.reset()
        chunkCacheRecoveryTracker.reset()
        cookieSites.forEach { site ->
            runCatching { CookieManager.getInstance().setCookie(site, "mc_map_sid=; Path=/map; Max-Age=0; HttpOnly") }
        }
        cookieSites.clear()
        isGpuPaused = false
        webglCapabilityProbed = false
        cachedWebGlCapability = null
        criticalAssetFailed = false
        lastCriticalHttpErrorStatus = null
        lastKnownTopLevelUrl = null
        activeContainer = null
        activeLoadJob?.cancel()
        activeLoadJob = null
        fallbackReadyJob?.cancel()
        fallbackReadyJob = null
        autoRecoveryJob?.cancel()
        autoRecoveryJob = null
        scope.coroutineContext.cancelChildren()
        if (webView != null) {
            tearDownWebViewInstance(webView)
            webView = null
            bridge = null
            webMessageOriginRule = null
            documentStartScriptHandler = null
            legacyJsInterfaceAttached = false
        }
        _state.value = RetainedMapWebState(sessionEpoch = _state.value.sessionEpoch + 1)
    }

    /**
     * Permanent Activity teardown (`MainActivity.onDestroy()` ONLY): releases WebView resources
     * and cancels the Activity-scoped [scope].
     */
    fun destroy() {
        isAppBackgrounded = false
        onShowFileChooserHandler = null
        releaseWebView()
        scope.cancel()
    }

    /**
     * Handles Chromium / Android LMKD renderer process termination gracefully so the host
     * application NEVER crashes. Always returns `true` after detaching & destroying the dead view.
     */
    internal fun handleRenderProcessGone(deadView: WebView?, didCrash: Boolean): Boolean {
        if (deadView !== webView) return true
        activeLoadJob?.cancel()
        activeLoadJob = null
        fallbackReadyJob?.cancel()
        fallbackReadyJob = null
        autoRecoveryJob?.cancel()
        autoRecoveryJob = null

        tearDownWebViewInstance(deadView)
        activeContainer?.removeAllViews()
        webView = null
        bridge = null
        webMessageOriginRule = null
        documentStartScriptHandler = null
        legacyJsInterfaceAttached = false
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
        if (isAppBackgrounded || autoRecoveryJob?.isActive == true) return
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
            if (isScreenVisible && !isAppBackgrounded && _state.value.isRendererLost) {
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
            (wv.parent as? ViewGroup)?.removeView(wv)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                runCatching { documentStartScriptHandler?.remove() }
            }
            documentStartScriptHandler = null
            if (legacyJsInterfaceAttached) {
                wv.removeJavascriptInterface(CompanionAndroidBridge.INTERFACE_NAME)
                legacyJsInterfaceAttached = false
            }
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
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                // Legacy pre-Chromium-83 WebView fallback: attach JS interface only when
                // origin-scoped WebMessageListener is unavailable on the OS WebView.
                if (!legacyJsInterfaceAttached) {
                    bridge?.let { jsBridge ->
                        wv.addJavascriptInterface(jsBridge, CompanionAndroidBridge.INTERFACE_NAME)
                        legacyJsInterfaceAttached = true
                    }
                }
                return@runCatching
            }
            if (legacyJsInterfaceAttached) {
                wv.removeJavascriptInterface(CompanionAndroidBridge.INTERFACE_NAME)
                legacyJsInterfaceAttached = false
            }
            if (webMessageOriginRule != null) {
                WebViewCompat.removeWebMessageListener(wv, WEB_MESSAGE_CHANNEL_NAME)
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                runCatching { documentStartScriptHandler?.remove() }
            }
            documentStartScriptHandler = null

            WebViewCompat.addWebMessageListener(
                wv,
                WEB_MESSAGE_CHANNEL_NAME,
                setOf(originRule),
            ) { source, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || source !== webView) return@addWebMessageListener
                if (!SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, sourceOrigin.toString())) {
                    return@addWebMessageListener
                }
                dispatchOriginScopedWebMessage(message.data)
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                documentStartScriptHandler = runCatching {
                    WebViewCompat.addDocumentStartJavaScript(
                        wv,
                        TOP_FRAME_BRIDGE_SHIM_JS,
                        setOf(originRule),
                    )
                }.getOrNull()
            }
            webMessageOriginRule = originRule
        }
    }

    internal fun dispatchOriginScopedWebMessage(rawJson: String?): Boolean {
        val raw = rawJson?.trim().orEmpty()
        if (raw.isBlank()) return false
        val root = runCatching { webMessageJson.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return false
        val rawAction = (root["action"] ?: root["type"])?.jsonPrimitive?.contentOrNull?.trim()
            ?: return false
        // Normalize both snake_case ("navigate_to_cottage") and camelCase ("navigateToCottage")
        val action = rawAction
            .replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
            .lowercase()
        return when (action) {
            "map_ready", "on_map_ready" -> {
                markMapReadyFromJs()
                true
            }
            "view_changed", "on_view_changed" -> {
                val view = CompanionAndroidBridgeHelper.normalizeViewName(
                    root["view"]?.jsonPrimitive?.contentOrNull,
                ) ?: return false
                reportViewChanged(view)
                true
            }
            "open_sub_view", "open_native_sub_view" -> {
                val target = CompanionAndroidBridgeHelper.resolveSubViewTarget(
                    root["target"]?.jsonPrimitive?.contentOrNull,
                ) ?: return false
                onOpenSubView(target)
                true
            }
            "open_native_privacy" -> {
                onOpenSubView(CompanionAndroidBridgeHelper.NativeSubViewTarget.PRIVACY_PLACES)
                true
            }
            "open_native_radar" -> {
                onOpenSubView(CompanionAndroidBridgeHelper.NativeSubViewTarget.LOCAL_RADAR)
                true
            }
            "request_location_sync" -> {
                onRequestLocationSync()
                true
            }
            "cobuild_event", "on_co_build_event", "on_cobuild_event", "room_updated", "on_room_updated" -> {
                onCoBuildEvent(root["detail"]?.jsonPrimitive?.contentOrNull ?: root["detail"]?.toString())
                true
            }
            "haptic", "perform_haptic", "trigger_haptic" -> {
                val style = root["style"]?.jsonPrimitive?.contentOrNull
                bridge?.performHaptic(style)
                true
            }
            "auth_expired", "on_auth_expired" -> {
                triggerAuthRecoveryOn401(isMainFrame = false, allowResetOnSilentSuccess = true)
                true
            }
            "request_session_refresh" -> {
                bridge?.requestSessionRefresh()
                true
            }
            "download_image" -> {
                val url = root["url"]?.jsonPrimitive?.contentOrNull
                    ?: root["urlOrDataUrl"]?.jsonPrimitive?.contentOrNull
                val filename = root["filename"]?.jsonPrimitive?.contentOrNull
                bridge?.downloadImage(url, filename)
                true
            }
            "save_or_share_postcard", "save_postcard_png" -> {
                val dataUrl = root["dataUrl"]?.jsonPrimitive?.contentOrNull
                    ?: root["data_url"]?.jsonPrimitive?.contentOrNull
                val title = root["title"]?.jsonPrimitive?.contentOrNull
                    ?: root["filename"]?.jsonPrimitive?.contentOrNull
                bridge?.saveOrSharePostcard(dataUrl, title)
                true
            }
            "open_quick_chat" -> {
                val ctx = root["contextJson"]?.jsonPrimitive?.contentOrNull
                    ?: root["context_json"]?.jsonPrimitive?.contentOrNull
                    ?: root["context"]?.toString()
                bridge?.openQuickChat(ctx)
                true
            }
            "open_external_navigation" -> {
                val lat = root["lat"]?.jsonPrimitive?.doubleOrNull ?: return false
                val lng = root["lng"]?.jsonPrimitive?.doubleOrNull ?: return false
                val label = root["label"]?.jsonPrimitive?.contentOrNull
                bridge?.openExternalNavigation(lat, lng, label)
                true
            }
            "navigate_to_cottage" -> {
                onNavigateToCottage()
                true
            }
            "close_map_view" -> {
                onCloseMapView()
                true
            }
            else -> false
        }
    }

    internal fun isScopeActiveForTest(): Boolean = scope.isActive

    internal fun isLegacyJsInterfaceAttachedForTest(): Boolean = legacyJsInterfaceAttached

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
                            if (webView !== view || criticalAssetFailed) return@evaluateJavascript
                            if (readyFlag?.trim()?.trim('"') == "1") {
                                markMapReadyFromJs()
                            } else {
                                fallbackReadyJob?.cancel()
                                fallbackReadyJob = scope.launch {
                                    delay(MAP_READY_FALLBACK_DELAY_MS)
                                    if (view === webView && !criticalAssetFailed && !_state.value.isMapReady &&
                                        _state.value.inlineError == null &&
                                        !_state.value.isWebGlUnsupported &&
                                        !_state.value.isRendererLost
                                    ) {
                                        auth401Tracker.reset()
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

    internal fun markMapReadyFromJs() {
        fallbackReadyJob?.cancel()
        if (_state.value.isWebGlUnsupported || criticalAssetFailed || webView == null) return
        auth401Tracker.reset()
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

    private suspend fun applyCookies(cookiePairs: List<Pair<String, String>>): Boolean {
        val (url, cookie) = cookiePairs.firstOrNull { (site, value) ->
            ownsUrl(site) && SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, site) && value.startsWith("mc_map_sid=")
        } ?: return false
        val expected = cookie.substringBefore(';')
        if (expected.substringAfter('=').isBlank()) return false
        val manager = CookieManager.getInstance()
        manager.setAcceptCookie(true)
        cookieSites.add(url)
        // Queue the write before any suspension so a later unpair always clears it last.
        return runCatching {
            manager.setCookie(url, cookie)
            val confirmed = withContext(Dispatchers.IO) {
                manager.flush()
                val scopeUrl = Uri.parse(url).buildUpon().path("/map/").clearQuery().fragment(null).build().toString()
                manager.getCookie(scopeUrl).orEmpty().split(';').any { it.trim() == expected }
            }
            cookieFlushObserverForTest?.invoke()
            confirmed
        }.getOrDefault(false)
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
            // Consume child WebView WindowInsets so domestic ROM WebViews (120+) never double-pad
            // env(safe-area-inset-top/bottom) on top of Compose's statusBarsPadding & nav-bar clearance.
            ViewCompat.setOnApplyWindowInsetsListener(this) { _, _ ->
                WindowInsetsCompat.CONSUMED
            }

            runCatching {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, false)
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (view !== webView) return
                    _state.update { it.copy(loadProgress = newProgress) }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    if (webView !== this@RetainedMapWebViewHost.webView) return false
                    val handler = onShowFileChooserHandler ?: return false
                    return runCatching { handler(filePathCallback, fileChooserParams) }.getOrDefault(false)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    if (view !== webView) return null
                    val interceptor = webResourceInterceptor ?: return null
                    val reqUrl = request?.url?.toString().orEmpty()
                    val method = request?.method.orEmpty()
                    if (reqUrl.isBlank() || !method.equals("GET", ignoreCase = true)) return null
                    val isMainFrame = request?.isForMainFrame == true
                    val headers = request?.requestHeaders ?: emptyMap()
                    val intercepted = interceptor.fetchSameOriginGet(
                        trustedOrigin = trustedOrigin,
                        requestUrl = reqUrl,
                        method = method,
                        requestHeaders = headers,
                        isForMainFrame = isMainFrame,
                        bypassCache = false,
                    ) ?: return null
                    if (intercepted.statusCode == 401) {
                        triggerAuthRecoveryOn401(isMainFrame = isMainFrame)
                    }
                    return interceptor.toWebResourceResponse(intercepted)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (view !== webView || url == null || !ownsUrl(url)) return
                    navigation.invalidate(clearView = true)
                    bridge?.onDocumentChanged()
                    lastKnownTopLevelUrl = url.trim().takeIf { it.isNotEmpty() }
                    criticalAssetFailed = false
                    lastCriticalHttpErrorStatus = null
                    if (view != null &&
                        SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, url) &&
                        documentStartScriptHandler == null &&
                        webMessageOriginRule != null
                    ) {
                        runCatching { view.evaluateJavascript(TOP_FRAME_BRIDGE_SHIM_JS, null) }
                    }
                    _state.update {
                        it.copy(
                            isWarming = true,
                            isMapReady = false,
                            inlineError = null,
                            health = if (it.isRendererLost) MapWebViewHealth.RECOVERING else MapWebViewHealth.WARMING,
                        )
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (view != null && webView === view) {
                        val trimmed = url?.trim()
                        if (!trimmed.isNullOrBlank()) {
                            lastKnownTopLevelUrl = trimmed
                        }
                    }
                }

                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    if (view == null || finishedUrl.isNullOrBlank() || finishedUrl == "about:blank") return
                    if (webView !== view || !ownsUrl(finishedUrl) || criticalAssetFailed || !SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, finishedUrl)) return
                    lastKnownTopLevelUrl = finishedUrl.trim()
                    // 0. Ensure top-frame-only bridge facade is installed on trusted main-frame origin
                    if (SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, finishedUrl) &&
                        webMessageOriginRule != null
                    ) {
                        runCatching { view.evaluateJavascript(TOP_FRAME_BRIDGE_SHIM_JS, null) }
                    }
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
                    if (view !== webView) return true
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
                                val navHeaders = SafeWebViewProxyHelper.buildMainDocumentLoadHeaders(norm)
                                if (navHeaders.isEmpty()) {
                                    view?.loadUrl(norm)
                                } else {
                                    view?.loadUrl(norm, navHeaders)
                                }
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
                    if (view !== webView) return
                    val status = errorResponse?.statusCode ?: 0
                    val reqUrl = request?.url?.toString().orEmpty()
                    val isMainFrame = request?.isForMainFrame == true
                    val isSameOrigin = SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, reqUrl)
                    if (status == 401 && isSameOrigin) {
                        triggerAuthRecoveryOn401(isMainFrame = isMainFrame)
                    }
                    if (!isMainFrame &&
                        status >= 400 &&
                        isSameOrigin &&
                        SafeWebViewProxyHelper.isBundleChunkOrBootUrl(reqUrl)
                    ) {
                        if (triggerChunkCacheRecovery(status = status, failedUrl = reqUrl)) {
                            return
                        }
                    }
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
                    if (view !== webView) return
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
            viewRefProvider = { webView?.takeIf { it === created } },
            onMapReadyCallback = ::markMapReadyFromJs,
            onOpenNativeSubViewCallback = { target -> onOpenSubView(target) },
            onRequestLocationSyncCallback = { onRequestLocationSync() },
            onPostcardFeedbackCallback = { msg -> onBridgeFeedback(msg) },
            onViewChangedCallback = ::reportViewChanged,
            onCoBuildEventCallback = { detailJson -> onCoBuildEvent(detailJson) },
            onOpenQuickChatCallback = { quickChatCtx -> onOpenQuickChat(quickChatCtx) },
            okHttpClient = okHttpClient,
            trustedOriginProvider = {
                trustedOrigin.takeIf { webView === created && lastKnownTopLevelUrl?.let(::ownsUrl) == true }
            },
            sessionTokenProvider = {
                val url = lastKnownTopLevelUrl
                if (webView !== created || url == null || !ownsUrl(url)) null
                else sessionTokenProvider?.invoke()?.takeIf { webView === created && ownsUrl(url) }
            },
            // Thread-safe cached top-level URL updated strictly on main thread in WebViewClient;
            // NEVER calls `webView?.url` from the JavaBridge thread!
            currentPageUrlProvider = { lastKnownTopLevelUrl.takeIf { webView === created } },
            enforceOriginCheck = true,
            onRequestSessionRefreshCallback = ::recoverAuthAndPrimeCookiesSyncOnIo,
            onAuthExpiredCallback = { triggerAuthRecoveryOn401(isMainFrame = false, allowResetOnSilentSuccess = true) },
            onNavigateToCottageCallback = { onNavigateToCottage() },
            onCloseMapViewCallback = { onCloseMapView() },
        )
        created.setDownloadListener { downloadUrl, _, contentDisposition, mimetype, _ ->
            val rawDl = downloadUrl?.trim().orEmpty()
            if (rawDl.isBlank() || !isLikelyImageDownload(rawDl, mimetype)) {
                return@setDownloadListener
            }
            val guessedName = runCatching {
                android.webkit.URLUtil.guessFileName(rawDl, contentDisposition, mimetype)
            }.getOrNull()
            jsBridge.downloadImage(rawDl, guessedName)
        }
        // SECURITY INVARIANT: Do NOT globally attach `addJavascriptInterface` (which exposes Java
        // methods to every cross-origin iframe!). On Chromium 83+ (`WEB_MESSAGE_LISTENER`), all
        // bridge calls flow through origin- & main-frame-scoped `CompanionAndroidChannel` +
        // top-frame-only `TOP_FRAME_BRIDGE_SHIM_JS`. Only legacy WebViews without
        // `WEB_MESSAGE_LISTENER` fall back to `addJavascriptInterface` inside
        // `installOriginScopedWebMessageChannel`.
        legacyJsInterfaceAttached = false
        bridge = jsBridge
        webView = created
        return created
    }

    companion object {
        private const val LOG_TAG = "RetainedMapWebViewHost"
        private const val MAP_READY_FALLBACK_DELAY_MS = 1_100L
        private const val AUTH_401_RECOVERY_WINDOW_MS = Auth401RecoveryTracker.DEFAULT_WINDOW_MS
        private const val AUTH_401_RECOVERY_COOLDOWN_MS = Auth401RecoveryTracker.DEFAULT_COOLDOWN_MS
        private const val MAX_401_RECOVERIES_PER_WINDOW = Auth401RecoveryTracker.DEFAULT_MAX_ATTEMPTS_PER_WINDOW
        const val WEB_MESSAGE_CHANNEL_NAME = "CompanionAndroidChannel"
        private val webMessageJson = Json { ignoreUnknownKeys = true }

        /**
         * Top-frame-only JS facade bridging legacy `window.CompanionAndroidBridge.*` calls onto
         * Chromium's origin-scoped & main-frame-only `WebMessageListener` (`CompanionAndroidChannel`).
         * Refuses execution in any `<iframe>` (`window !== window.top`), eliminating iframe bridge abuse.
         */
        internal const val TOP_FRAME_BRIDGE_SHIM_JS =
            "(function(){try{" +
                "if(window!==window.top)return;" +
                "var ch=window.$WEB_MESSAGE_CHANNEL_NAME;" +
                "if(!ch||typeof ch.postMessage!=='function')return;" +
                "if(window.CompanionAndroidBridge&&window.CompanionAndroidBridge.__mcOriginScoped)return;" +
                "function send(payload){try{ch.postMessage(JSON.stringify(payload));}catch(_){}}" +
                "window.CompanionAndroidBridge=Object.freeze({" +
                "__mcOriginScoped:true," +
                "onMapReady:function(d){send({action:'map_ready',detail:d||''});}," +
                "onViewChanged:function(v){send({action:'view_changed',view:v||''});}," +
                "onCoBuildEvent:function(d){send({action:'cobuild_event',detail:d||''});}," +
                "onRoomUpdated:function(d){send({action:'room_updated',detail:d||''});}," +
                "performHaptic:function(s){send({action:'perform_haptic',style:s||'tick'});}," +
                "triggerHaptic:function(s){send({action:'trigger_haptic',style:s||'tick'});}," +
                "saveOrSharePostcard:function(u,t){send({action:'save_or_share_postcard',dataUrl:u||'',title:t||''});}," +
                "savePostcardPng:function(u,f){send({action:'save_postcard_png',dataUrl:u||'',filename:f||''});}," +
                "downloadImage:function(u,f){send({action:'download_image',url:u||'',filename:f||''});}," +
                "openNativePrivacy:function(){send({action:'open_sub_view',target:'privacy'});}," +
                "openNativeRadar:function(){send({action:'open_sub_view',target:'radar'});}," +
                "openNativeSubView:function(t){send({action:'open_sub_view',target:t||''});}," +
                "requestLocationSync:function(){send({action:'request_location_sync'});}," +
                "openQuickChat:function(c){send({action:'open_quick_chat',contextJson:typeof c==='string'?c:JSON.stringify(c||{})});}," +
                "openExternalNavigation:function(lat,lng,label){send({action:'open_external_navigation',lat:Number(lat),lng:Number(lng),label:label||''});}," +
                "requestSessionRefresh:function(){send({action:'request_session_refresh'});}," +
                "onAuthExpired:function(r){send({action:'auth_expired',reason:r||''});}," +
                "navigateToCottage:function(){send({action:'navigate_to_cottage'});}," +
                "closeMapView:function(){send({action:'close_map_view'});}" +
                "});" +
                "}catch(_){}})();"
    }
}

val LocalRetainedMapWebViewHost = staticCompositionLocalOf<RetainedMapWebViewHost?> { null }
