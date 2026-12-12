package com.companion.space.feature.map

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import androidx.core.content.FileProvider
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.security.CrossOriginAuthHeaderStripInterceptor
import com.companion.space.core.security.TrustedAuthOriginTag
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.WebOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.util.Locale

/**
 * Pure helper for decoding `data:image/...;base64,...` postcard payloads and normalizing native
 * sub-view targets requested by the embedded map page.
 */
object CompanionAndroidBridgeHelper {

    const val MAX_IMAGE_DOWNLOAD_BYTES: Long = 20L * 1024L * 1024L
    internal const val MAX_DATA_URL_BASE64_CHARS: Int = 28_000_000

    data class DecodedPostcard(
        val mimeType: String,
        val extension: String,
        val bytes: ByteArray,
    )

    sealed interface ImageDownloadOutcome {
        data class Saved(val uri: Uri, val fileName: String, val byteCount: Int) : ImageDownloadOutcome
        data object RejectedCrossOrigin : ImageDownloadOutcome
        data object RejectedInvalidUrl : ImageDownloadOutcome
        data object RejectedTooLarge : ImageDownloadOutcome
        data object RejectedNotImage : ImageDownloadOutcome
        data class NetworkOrSaveError(val reason: String) : ImageDownloadOutcome
    }

    enum class NativeSubViewTarget {
        PRIVACY_PLACES,
        INDOOR_STAGE,
        LOCAL_RADAR,
        TODAY_TRAIL,
    }

    fun decodePostcardDataUrl(dataUrl: String?): DecodedPostcard? {
        val raw = dataUrl?.trim().orEmpty()
        if (!raw.startsWith("data:image/", ignoreCase = true)) return null
        val commaIdx = raw.indexOf(',')
        if (commaIdx <= 0 || commaIdx >= raw.lastIndex) return null
        val header = raw.substring(5, commaIdx).lowercase()
        if (!header.contains(";base64")) return null
        val mimeType = header.substringBefore(';').trim().ifBlank { "image/png" }
        val ext = when (mimeType) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
        val payload = raw.substring(commaIdx + 1).trim()
        if (payload.isEmpty() || payload.length > MAX_DATA_URL_BASE64_CHARS) return null
        val bytes = runCatching {
            java.util.Base64.getMimeDecoder().decode(payload)
        }.getOrElse {
            runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
        } ?: return null
        if (bytes.isEmpty() || bytes.size.toLong() > MAX_IMAGE_DOWNLOAD_BYTES) return null
        return DecodedPostcard(mimeType = mimeType, extension = ext, bytes = bytes)
    }

    /**
     * Resolves a relative (`/map/...`, `./api/...`, `api/...`) or absolute `http(s)://` URL strictly
     * within [trustedOrigin]. Returns `null` for cross-origin hosts or unsafe schemes (`javascript:`,
     * `file:`, `content:`, `blob:`) so malicious pages can never exfiltrate session tokens or trigger SSRF.
     */
    fun resolveSameOriginHttpUrl(
        rawUrl: String?,
        trustedOrigin: WebOrigin?,
        currentPageUrl: String? = null,
    ): String? {
        val clean = rawUrl?.trim().orEmpty()
        if (clean.isBlank() || trustedOrigin == null) return null
        val isDefaultPort = (trustedOrigin.scheme == "http" && trustedOrigin.port == 80) ||
            (trustedOrigin.scheme == "https" && trustedOrigin.port == 443)
        val portSuffix = if (isDefaultPort) "" else ":${trustedOrigin.port}"
        val originBase = "${trustedOrigin.scheme}://${trustedOrigin.host}$portSuffix"
        val lower = clean.lowercase()
        val candidate = when {
            clean.startsWith("//") -> "${trustedOrigin.scheme}:$clean"
            clean.startsWith("/") -> "$originBase$clean"
            lower.startsWith("http://") || lower.startsWith("https://") -> clean
            lower.startsWith("javascript:") ||
                lower.startsWith("file:") ||
                lower.startsWith("content:") ||
                lower.startsWith("blob:") ||
                lower.startsWith("data:") ||
                clean.contains("://") -> return null
            else -> {
                val baseForRelative = currentPageUrl
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, it) }
                    ?: "$originBase/map/"
                runCatching { java.net.URI(baseForRelative).resolve(clean).toString() }.getOrNull()
                    ?: return null
            }
        }
        return if (SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, candidate)) candidate else null
    }

    /**
     * Reads at most [maxBytes] from [input]; immediately aborts and returns `null` if the stream
     * exceeds the cap (OOM protection even when servers omit `Content-Length`).
     */
    fun readBoundedStream(
        input: InputStream,
        maxBytes: Long = MAX_IMAGE_DOWNLOAD_BYTES,
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        val bytes = out.toByteArray()
        return if (bytes.isEmpty()) null else bytes
    }

    /**
     * Validates image bytes via magic numbers and/or HTTP `Content-Type: image/<subtype>`.
     * Returns `(mimeType, extension)` or `null` if payload is not a supported image.
     */
    fun detectImageMimeAndExtension(
        contentType: String?,
        bytes: ByteArray,
        fallbackNameOrUrl: String? = null,
    ): Pair<String, String>? {
        // 1. Magic byte sniffing (strongest guarantee against HTML error pages)
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return "image/png" to "png"
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg" to "jpg"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        ) {
            return "image/webp" to "webp"
        }
        if (bytes.size >= 6 &&
            bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x38.toByte()
        ) {
            return "image/gif" to "gif"
        }

        // 2. Fallback to explicit image/* Content-Type when non-empty
        val cleanMime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (cleanMime.startsWith("image/")) {
            val ext = when (cleanMime) {
                "image/jpeg", "image/jpg" -> "jpg"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "png"
            }
            return cleanMime to ext
        }
        // Reject text/html, application/json, etc.
        if (cleanMime.isNotBlank()) return null

        val lowerHint = fallbackNameOrUrl.orEmpty().substringBefore('?').substringBefore('#').lowercase()
        return when {
            lowerHint.endsWith(".jpg") || lowerHint.endsWith(".jpeg") -> "image/jpeg" to "jpg"
            lowerHint.endsWith(".webp") -> "image/webp" to "webp"
            lowerHint.endsWith(".gif") -> "image/gif" to "gif"
            lowerHint.endsWith(".png") -> "image/png" to "png"
            else -> null
        }
    }

    fun buildSafeGalleryFileName(rawFilename: String?, extension: String): String {
        val baseWithoutExt = rawFilename.orEmpty()
            .trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""\.(png|jpe?g|webp|gif)$""", RegexOption.IGNORE_CASE), "")
        val safeStem = sanitizeFileTitle(baseWithoutExt.ifBlank { "companion_scene" })
        return "${safeStem}_${System.currentTimeMillis()}.$extension"
    }

    fun resolveSubViewTarget(rawTarget: String?): NativeSubViewTarget? {
        return when (rawTarget?.trim()?.lowercase().orEmpty()) {
            "privacy", "places", "location_privacy", "privacy_places" -> NativeSubViewTarget.PRIVACY_PLACES
            "indoor", "indoor_stage", "indoor_3d", "room", "floorplan", "3d", "voxel", "cobuild" -> NativeSubViewTarget.INDOOR_STAGE
            "radar", "nearby", "nearby_radar", "local_radar" -> NativeSubViewTarget.LOCAL_RADAR
            "trail", "footprint", "today_trail", "timeline" -> NativeSubViewTarget.TODAY_TRAIL
            else -> null
        }
    }

    /**
     * Normalizes web map view identifiers emitted by `onViewChanged(view)` into canonical
     * `"map" | "scene" | "indoor"` keys for 1:1 native header synchronization.
     */
    fun normalizeViewName(rawView: String?): String? {
        return when (rawView?.trim()?.lowercase().orEmpty()) {
            "map", "globe", "earth", "dual_city", "world" -> "map"
            "scene", "vn", "stage", "moment_scene" -> "scene"
            "indoor", "room", "floorplan", "indoor_stage", "indoor_3d", "3d", "voxel", "cobuild", "diorama" -> "indoor"
            else -> null
        }
    }

    /**
     * Normalizes indoor studio render mode strictly against the v2.8.0 allowlist (`"2d" | "3d" | "voxel"`).
     */
    fun normalizeRenderMode(rawMode: String?): String? {
        return when (rawMode?.trim()?.lowercase().orEmpty()) {
            "2d", "svg", "floorplan" -> "2d"
            "3d", "dollhouse", "indoor_3d" -> "3d"
            "voxel", "block", "vox" -> "voxel"
            else -> null
        }
    }

    data class QuickChatContext(
        val placeName: String = "",
        val landmarkId: String = "",
        val kind: String = "landmark",
        val promptHint: String = "",
        val syncToQq: Boolean = false,
        val rawJson: String = "",
    )

    private val bridgeJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parseQuickChatContext(contextJson: String?): QuickChatContext {
        val raw = contextJson?.trim().orEmpty()
        if (raw.isBlank()) return QuickChatContext()
        val obj = runCatching { bridgeJson.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return QuickChatContext(promptHint = raw.take(160), rawJson = raw)

        fun str(vararg keys: String): String = keys.firstNotNullOfOrNull { k ->
            runCatching { obj[k]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } }.getOrNull()
        }.orEmpty()

        val syncFlag = listOf("sync_to_qq", "push_to_qq", "syncToQq").firstNotNullOfOrNull { k ->
            runCatching { obj[k]?.jsonPrimitive?.booleanOrNull }.getOrNull()
        } ?: false

        return QuickChatContext(
            placeName = str("place_name", "landmark_name", "name", "title").take(64),
            landmarkId = str("landmark_id", "place_id", "id").take(64),
            kind = str("kind", "source", "type").ifBlank { "landmark" }.take(32),
            promptHint = str("prompt", "message", "text", "hint", "summary").take(200),
            syncToQq = syncFlag,
            rawJson = raw.take(1024),
        )
    }

    fun isValidNavigationCoordinate(lat: Double, lng: Double): Boolean {
        if (!lat.isFinite() || !lng.isFinite()) return false
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return false
        if (lat == 0.0 && lng == 0.0) return false
        return true
    }

    /**
     * Builds a strictly safe `geo:` URI intent string after validating coordinates and sanitizing label.
     * Prevents any javascript:/file:/intent: URI scheme injection from web content.
     */
    fun buildSafeExternalNavigationUri(
        lat: Double,
        lng: Double,
        label: String?,
    ): String? {
        if (!isValidNavigationCoordinate(lat, lng)) return null
        val coordStr = String.format(Locale.US, "%.6f,%.6f", lat, lng)
        val cleanLabel = label.orEmpty()
            .replace(Regex("""[\r\n\t<>'"()]+"""), " ")
            .trim()
            .take(60)
        return if (cleanLabel.isBlank()) {
            "geo:$coordStr?q=$coordStr"
        } else {
            val encoded = runCatching {
                URLEncoder.encode(cleanLabel, "UTF-8").replace("+", "%20")
            }.getOrDefault("")
            if (encoded.isBlank()) {
                "geo:$coordStr?q=$coordStr"
            } else {
                "geo:$coordStr?q=$coordStr($encoded)"
            }
        }
    }

    data class HapticDispatchSpec(
        val style: String,
        val feedbackConstant: Int,
        val fallbackEmotion: HapticEmotion,
    )

    /**
     * Pure JVM-testable linear-motor haptic mapping for the Map WebView JS bridge
     * (`performHaptic("tick" | "soft" | "arrive")` and legacy `triggerHaptic`).
     */
    fun resolveHapticSpec(
        style: String?,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): HapticDispatchSpec {
        val normalized = style?.trim()?.lowercase().orEmpty()
        return when (normalized) {
            "arrive", "arrival" -> HapticDispatchSpec(
                style = "arrive",
                feedbackConstant = if (sdkInt >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.VIRTUAL_KEY
                },
                fallbackEmotion = HapticEmotion.HOME_ARRIVAL,
            )
            "confirm", "success", "landmark", "cobuild" -> HapticDispatchSpec(
                style = normalized,
                feedbackConstant = if (sdkInt >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.VIRTUAL_KEY
                },
                fallbackEmotion = HapticEmotion.COMPANION_REPLY,
            )
            "soft", "gentle", "lamp", "vinyl" -> HapticDispatchSpec(
                style = "soft",
                feedbackConstant = if (sdkInt >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.GESTURE_START
                } else {
                    HapticFeedbackConstants.KEYBOARD_TAP
                },
                fallbackEmotion = HapticEmotion.TAB_TICK,
            )
            "heavy", "room", "impact" -> HapticDispatchSpec(
                style = normalized,
                feedbackConstant = HapticFeedbackConstants.LONG_PRESS,
                fallbackEmotion = HapticEmotion.HOME_ARRIVAL,
            )
            "medium", "click", "tap", "place" -> HapticDispatchSpec(
                style = normalized,
                feedbackConstant = HapticFeedbackConstants.CONTEXT_CLICK,
                fallbackEmotion = HapticEmotion.COMPANION_REPLY,
            )
            else -> HapticDispatchSpec(
                style = if (normalized.isBlank()) "tick" else normalized,
                feedbackConstant = HapticFeedbackConstants.CLOCK_TICK,
                fallbackEmotion = HapticEmotion.TAB_TICK,
            )
        }
    }

    fun sanitizeFileTitle(rawTitle: String?): String {
        val cleaned = rawTitle.orEmpty()
            .trim()
            .replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_")
            .take(40)
            .trim('_', ' ')
        return cleaned.ifBlank { "companion_postcard" }
    }
}

/**
 * Lightweight native `@JavascriptInterface` registered as `window.CompanionAndroidBridge`
 * ONLY on trusted same-origin `/map/` pages.
 */
class CompanionAndroidBridge(
    private val context: Context,
    private val scope: CoroutineScope,
    private val hapticEngine: HapticFeedbackEngine,
    viewRefProvider: () -> View?,
    onMapReadyCallback: () -> Unit,
    onOpenNativeSubViewCallback: (CompanionAndroidBridgeHelper.NativeSubViewTarget) -> Unit,
    onRequestLocationSyncCallback: () -> Unit,
    onPostcardFeedbackCallback: (String) -> Unit,
    onViewChangedCallback: (String) -> Unit = {},
    onCoBuildEventCallback: (String?) -> Unit = {},
    onOpenQuickChatCallback: (CompanionAndroidBridgeHelper.QuickChatContext) -> Unit = {},
    private val okHttpClient: OkHttpClient? = null,
    private val trustedOriginProvider: () -> WebOrigin? = { null },
    private val sessionTokenProvider: (suspend () -> String?)? = null,
    private val currentPageUrlProvider: (() -> String?)? = null,
    private val enforceOriginCheck: Boolean = false,
    private val onRequestSessionRefreshCallback: (suspend () -> Boolean)? = null,
    private val onAuthExpiredCallback: ((String?) -> Unit)? = null,
    onNavigateToCottageCallback: () -> Unit = {},
    onCloseMapViewCallback: () -> Unit = {},
) {
    private val safeDownloadClient: OkHttpClient? = okHttpClient?.let {
        CrossOriginAuthHeaderStripInterceptor.ensureInstalled(it)
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val viewProvider = viewRefProvider

    internal var externalNavLauncherForTest: ((Intent) -> Boolean)? = null

    /**
     * Defense-in-depth fail-closed top-level origin check for legacy `@JavascriptInterface` invocations:
     * - Reads ONLY thread-safe cached URL from [currentPageUrlProvider] (never calling `WebView.getUrl()`
     *   from the `JavaBridge` thread, which threw `RuntimeException` and previously degraded to open!).
     * - Fails CLOSED (`false`) whenever a trusted origin is configured (or [enforceOriginCheck] is true)
     *   and the cached top-level page URL is missing, blank, or cross-origin.
     */
    internal fun isTrustedTopLevelCaller(): Boolean {
        val origin = trustedOriginProvider() ?: return !enforceOriginCheck
        val currentUrl = runCatching { currentPageUrlProvider?.invoke() }.getOrNull()?.trim()
        if (currentUrl.isNullOrBlank()) return false
        return SafeWebViewOriginGuard.isSameOrigin(origin, currentUrl)
    }

    @Volatile
    private var onMapReadyListener: () -> Unit = onMapReadyCallback

    @Volatile
    private var onOpenSubViewListener: (CompanionAndroidBridgeHelper.NativeSubViewTarget) -> Unit = onOpenNativeSubViewCallback

    @Volatile
    private var onLocationSyncListener: () -> Unit = onRequestLocationSyncCallback

    @Volatile
    private var onPostcardFeedbackListener: (String) -> Unit = onPostcardFeedbackCallback

    @Volatile
    private var onViewChangedListener: (String) -> Unit = onViewChangedCallback

    @Volatile
    private var onCoBuildEventListener: (String?) -> Unit = onCoBuildEventCallback

    @Volatile
    private var onOpenQuickChatListener: (CompanionAndroidBridgeHelper.QuickChatContext) -> Unit = onOpenQuickChatCallback

    @Volatile
    private var onRequestSessionRefreshListener: (suspend () -> Boolean)? = onRequestSessionRefreshCallback

    @Volatile
    private var onAuthExpiredListener: ((String?) -> Unit)? = onAuthExpiredCallback

    @Volatile
    private var onNavigateToCottageListener: () -> Unit = onNavigateToCottageCallback

    @Volatile
    private var onCloseMapViewListener: () -> Unit = onCloseMapViewCallback

    fun updateCallbacks(
        onMapReady: () -> Unit,
        onOpenNativeSubView: (CompanionAndroidBridgeHelper.NativeSubViewTarget) -> Unit,
        onRequestLocationSync: () -> Unit,
        onPostcardFeedback: (String) -> Unit,
        onViewChanged: (String) -> Unit = onViewChangedListener,
        onCoBuildEvent: (String?) -> Unit = onCoBuildEventListener,
        onOpenQuickChat: (CompanionAndroidBridgeHelper.QuickChatContext) -> Unit = onOpenQuickChatListener,
        onRequestSessionRefresh: (suspend () -> Boolean)? = onRequestSessionRefreshListener,
        onAuthExpired: ((String?) -> Unit)? = onAuthExpiredListener,
        onNavigateToCottage: () -> Unit = onNavigateToCottageListener,
        onCloseMapView: () -> Unit = onCloseMapViewListener,
    ) {
        onMapReadyListener = onMapReady
        onOpenSubViewListener = onOpenNativeSubView
        onLocationSyncListener = onRequestLocationSync
        onPostcardFeedbackListener = onPostcardFeedback
        onViewChangedListener = onViewChanged
        onCoBuildEventListener = onCoBuildEvent
        onOpenQuickChatListener = onOpenQuickChat
        onRequestSessionRefreshListener = onRequestSessionRefresh
        onAuthExpiredListener = onAuthExpired
        onNavigateToCottageListener = onNavigateToCottage
        onCloseMapViewListener = onCloseMapView
    }

    /**
     * Releases all screen-scoped Compose / ViewModel callback references when `MapStageScreen`
     * leaves composition while the Activity-retained WebView stays alive in memory.
     */
    fun clearScreenCallbacks() {
        onOpenSubViewListener = {}
        onLocationSyncListener = {}
        onPostcardFeedbackListener = {}
        onViewChangedListener = {}
        onCoBuildEventListener = {}
        onOpenQuickChatListener = {}
        onNavigateToCottageListener = {}
        onCloseMapViewListener = {}
    }

    @JavascriptInterface
    fun navigateToCottage() {
        if (!isTrustedTopLevelCaller()) return
        mainHandler.post { onNavigateToCottageListener() }
    }

    @JavascriptInterface
    fun closeMapView() {
        if (!isTrustedTopLevelCaller()) return
        mainHandler.post { onCloseMapViewListener() }
    }

    @JavascriptInterface
    fun requestSessionRefresh() {
        if (!isTrustedTopLevelCaller()) return
        val expiredHandler = onAuthExpiredListener
        if (expiredHandler != null) {
            mainHandler.post { expiredHandler("js_request_session_refresh") }
            return
        }
        val refresher = onRequestSessionRefreshListener ?: return
        scope.launch(Dispatchers.IO) {
            runCatching { refresher() }
        }
    }

    /**
     * JS bridge hook invoked by the map frontend when WS closes with code `1006`
     * and `/api/auth/ping` (or HTTP probe) confirms `401 Unauthorized`. Triggers automatic silent
     * session renewal & cookie re-priming without tearing down the live WebGL2 canvas.
     */
    @JavascriptInterface
    fun onAuthExpired() {
        onAuthExpired("ws_1006_probe")
    }

    @JavascriptInterface
    fun onAuthExpired(reason: String?) {
        if (!isTrustedTopLevelCaller()) return
        val handler = onAuthExpiredListener
        if (handler != null) {
            mainHandler.post { handler(reason) }
            return
        }
        val refresher = onRequestSessionRefreshListener ?: return
        scope.launch(Dispatchers.IO) {
            runCatching { refresher() }
        }
    }

    @JavascriptInterface
    fun onMapReady() {
        mainHandler.post { onMapReadyListener() }
    }

    @JavascriptInterface
    fun onMapReady(detailJson: String?) {
        // Accepts JSON detail payload emitted by map_companion's MobileUxController.notifyReady()
        // so live Earth crossfades in 0ms without waiting for the 1100ms fallback timer.
        mainHandler.post { onMapReadyListener() }
    }

    @JavascriptInterface
    fun onViewChanged(view: String?) {
        val normalized = CompanionAndroidBridgeHelper.normalizeViewName(view) ?: return
        mainHandler.post { onViewChangedListener(normalized) }
    }

    @JavascriptInterface
    fun onCoBuildEvent(detailJson: String?) {
        mainHandler.post { onCoBuildEventListener(detailJson) }
    }

    @JavascriptInterface
    fun onRoomUpdated(detailJson: String?) {
        mainHandler.post { onCoBuildEventListener(detailJson) }
    }

    /**
     * Linear-motor haptic bridge (`window.CompanionAndroidBridge.performHaptic("tick" | "soft" | "arrive")`)
     * for furniture taps, floor switches, and companion arrival moments.
     */
    @JavascriptInterface
    fun performHaptic() {
        triggerHaptic("tick")
    }

    @JavascriptInterface
    fun performHaptic(style: String?) {
        triggerHaptic(style)
    }

    @JavascriptInterface
    fun triggerHaptic(style: String?) {
        val spec = CompanionAndroidBridgeHelper.resolveHapticSpec(style)
        mainHandler.post {
            val view = viewProvider()
            val performed = if (view != null) {
                runCatching { view.performHapticFeedback(spec.feedbackConstant) }.getOrDefault(false)
            } else {
                false
            }
            if (!performed) {
                hapticEngine.perform(spec.fallbackEmotion)
            }
        }
    }

    @JavascriptInterface
    fun saveOrSharePostcard(dataUrl: String?, title: String?) {
        if (!isTrustedTopLevelCaller()) return
        val decoded = CompanionAndroidBridgeHelper.decodePostcardDataUrl(dataUrl)
        if (decoded == null) {
            mainHandler.post { onPostcardFeedbackListener("明信片图片格式暂不支持保存") }
            return
        }
        val safeTitle = CompanionAndroidBridgeHelper.sanitizeFileTitle(title)
        val fileName = "${safeTitle}_${System.currentTimeMillis()}.${decoded.extension}"
        scope.launch(Dispatchers.IO) {
            val savedMediaUri = saveToMediaStore(decoded, fileName)
            val shareUri = savedMediaUri ?: writeCacheShareUri(decoded, fileName)
            withContext(Dispatchers.Main) {
                if (savedMediaUri != null) {
                    onPostcardFeedbackListener("明信片已保存到相册「CompanionSpace」")
                }
                if (shareUri != null) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = decoded.mimeType
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        putExtra(Intent.EXTRA_TITLE, safeTitle)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(shareIntent, "分享陪伴明信片").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(chooser) }
                } else if (savedMediaUri == null) {
                    onPostcardFeedbackListener("保存明信片失败，请检查存储空间")
                }
            }
        }
    }

    @JavascriptInterface
    fun savePostcardPng(dataUrl: String?, filename: String?) {
        saveOrSharePostcard(dataUrl, filename)
    }

    /**
     * M-1 Native Original Image Gallery Download (`window.CompanionAndroidBridge.downloadImage(urlOrDataUrl, filename)`):
     * - Accepts `data:image/<subtype>` base64 URLs, relative paths (`/map/api/...`), and strictly same-origin `http(s)://` URLs.
     * - Rejects cross-origin hosts (prevents token leakage / SSRF) and payloads exceeding 20 MiB.
     * - Saves silently to system Gallery (`Pictures/CompanionSpace`) via MediaStore (API 29+, zero extra storage permissions)
     *   or app external Pictures + MediaScanner (API 26-28) WITHOUT popping the system share chooser!
     */
    @JavascriptInterface
    fun downloadImage(urlOrDataUrl: String?, filename: String?) {
        if (!isTrustedTopLevelCaller()) return
        scope.launch(Dispatchers.IO) {
            val outcome = downloadImageInternal(urlOrDataUrl, filename)
            val (ok, feedbackText) = when (outcome) {
                is CompanionAndroidBridgeHelper.ImageDownloadOutcome.Saved -> {
                    true to "原图已保存至相册「CompanionSpace」"
                }
                CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedCrossOrigin -> {
                    false to "已拦截非同源图片下载请求"
                }
                CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedTooLarge -> {
                    false to "图片超过 20 MB 上限，无法保存"
                }
                CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedNotImage,
                CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedInvalidUrl -> {
                    false to "该图片格式暂不支持保存到相册"
                }
                is CompanionAndroidBridgeHelper.ImageDownloadOutcome.NetworkOrSaveError -> {
                    false to outcome.reason
                }
            }
            withContext(Dispatchers.Main) {
                if (ok) {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                }
                val wv = viewProvider() as? android.webkit.WebView
                if (wv != null) {
                    val escapedMsg = org.json.JSONObject.quote(feedbackText)
                    val notifyScript =
                        "(function(){try{if(typeof window.__MC_ON_DOWNLOAD_RESULT__==='function'){" +
                            "window.__MC_ON_DOWNLOAD_RESULT__($ok,$escapedMsg);return '1';}}catch(e){}return '0';})();"
                    runCatching {
                        wv.evaluateJavascript(notifyScript) { res ->
                            // Single-toast invariant: only emit native toast if web frontend did not handle it.
                            if (res?.trim()?.trim('"') != "1") {
                                onPostcardFeedbackListener(feedbackText)
                            }
                        }
                    }.onFailure {
                        onPostcardFeedbackListener(feedbackText)
                    }
                } else {
                    onPostcardFeedbackListener(feedbackText)
                }
            }
        }
    }

    internal suspend fun downloadImageInternal(
        urlOrDataUrl: String?,
        filename: String?,
    ): CompanionAndroidBridgeHelper.ImageDownloadOutcome = withContext(Dispatchers.IO) {
        val raw = urlOrDataUrl?.trim().orEmpty()
        if (raw.isBlank()) {
            return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedInvalidUrl
        }

        val decoded: CompanionAndroidBridgeHelper.DecodedPostcard = if (raw.startsWith("data:image/", ignoreCase = true)) {
            val commaIdx = raw.indexOf(',')
            val base64Len = if (commaIdx > 0) raw.length - commaIdx - 1 else 0
            val parsed = CompanionAndroidBridgeHelper.decodePostcardDataUrl(raw)
                ?: return@withContext if (base64Len > CompanionAndroidBridgeHelper.MAX_DATA_URL_BASE64_CHARS) {
                    CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedTooLarge
                } else {
                    CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedNotImage
                }
            parsed
        } else {
            val origin = trustedOriginProvider()
            val pageUrl = runCatching { currentPageUrlProvider?.invoke() }.getOrNull()
            val resolvedUrl = CompanionAndroidBridgeHelper.resolveSameOriginHttpUrl(raw, origin, pageUrl)
                ?: return@withContext if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
                    CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedCrossOrigin
                } else {
                    CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedInvalidUrl
                }
            val client = safeDownloadClient
                ?: return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.NetworkOrSaveError("网络下载通道未就绪")

            suspend fun buildAuthRequest(): Request {
                val token = runCatching { sessionTokenProvider?.invoke() }.getOrNull()?.takeIf { it.isNotBlank() }
                val mapFallbackOriginUrl = origin?.let { o ->
                    val defaultPort = (o.scheme == "http" && o.port == 80) || (o.scheme == "https" && o.port == 443)
                    val ps = if (defaultPort) "" else ":${o.port}"
                    "${o.scheme}://${o.host}$ps/map/"
                }
                val cookieHeader = runCatching {
                    val cm = CookieManager.getInstance()
                    cm.getCookie(resolvedUrl)?.takeIf { it.isNotBlank() }
                        ?: mapFallbackOriginUrl?.let { cm.getCookie(it) }?.takeIf { it.isNotBlank() }
                }.getOrNull()
                val reqBuilder = Request.Builder().url(resolvedUrl).get()
                if (origin != null) {
                    reqBuilder.tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(origin))
                }
                if (token != null) {
                    reqBuilder.header("Authorization", "Bearer $token")
                    reqBuilder.header("X-Companion-Mobile-Token", token)
                }
                if (cookieHeader != null) {
                    reqBuilder.header("Cookie", cookieHeader)
                }
                return reqBuilder.build()
            }

            var response = runCatching { client.newCall(buildAuthRequest()).execute() }.getOrElse {
                return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.NetworkOrSaveError("下载原图失败，请检查网络连接")
            }
            // F-07 401 self-heal: repair session & re-prime map cookies ONCE if download hits 401!
            if (response.code == 401 && onRequestSessionRefreshListener != null) {
                response.close()
                val refreshed = runCatching { onRequestSessionRefreshListener?.invoke() == true }.getOrDefault(false)
                if (refreshed) {
                    response = runCatching { client.newCall(buildAuthRequest()).execute() }.getOrElse {
                        return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.NetworkOrSaveError("下载原图失败，请检查网络连接")
                    }
                } else {
                    return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.NetworkOrSaveError("下载原图失败（HTTP 401）")
                }
            }
            response.use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.NetworkOrSaveError(
                        "下载原图失败（HTTP ${resp.code}）",
                    )
                }
                val body = resp.body
                    ?: return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedNotImage
                val contentLength = body.contentLength()
                if (contentLength > CompanionAndroidBridgeHelper.MAX_IMAGE_DOWNLOAD_BYTES) {
                    return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedTooLarge
                }
                val contentType = resp.header("Content-Type")
                val bytes = body.byteStream().use { stream ->
                    CompanionAndroidBridgeHelper.readBoundedStream(
                        stream,
                        CompanionAndroidBridgeHelper.MAX_IMAGE_DOWNLOAD_BYTES,
                    )
                } ?: return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedTooLarge
                val (mime, ext) = CompanionAndroidBridgeHelper.detectImageMimeAndExtension(
                    contentType = contentType,
                    bytes = bytes,
                    fallbackNameOrUrl = filename ?: resolvedUrl,
                ) ?: return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.RejectedNotImage
                CompanionAndroidBridgeHelper.DecodedPostcard(mimeType = mime, extension = ext, bytes = bytes)
            }
        }

        val finalName = CompanionAndroidBridgeHelper.buildSafeGalleryFileName(filename, decoded.extension)
        val savedUri = saveImageToGallery(decoded, finalName)
            ?: return@withContext CompanionAndroidBridgeHelper.ImageDownloadOutcome.NetworkOrSaveError("保存原图失败，请检查存储空间")
        CompanionAndroidBridgeHelper.ImageDownloadOutcome.Saved(
            uri = savedUri,
            fileName = finalName,
            byteCount = decoded.bytes.size,
        )
    }

    private fun saveImageToGallery(
        decoded: CompanionAndroidBridgeHelper.DecodedPostcard,
        fileName: String,
    ): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return saveToMediaStore(decoded, fileName)
        }
        // API 26-28 fallback: app-scoped external Pictures directory + MediaScanner (zero WRITE_EXTERNAL_STORAGE!)
        return runCatching {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
            val outDir = File(baseDir, "CompanionSpace").apply { mkdirs() }
            val outFile = File(outDir, fileName)
            outFile.writeBytes(decoded.bytes)
            runCatching {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(outFile.absolutePath),
                    arrayOf(decoded.mimeType),
                    null,
                )
            }
            Uri.fromFile(outFile)
        }.getOrNull()
    }

    @JavascriptInterface
    fun openNativePrivacy() {
        openNativeSubView("privacy")
    }

    @JavascriptInterface
    fun openNativeRadar() {
        openNativeSubView("radar")
    }

    @JavascriptInterface
    fun openNativeSubView(target: String?) {
        val resolved = CompanionAndroidBridgeHelper.resolveSubViewTarget(target) ?: return
        mainHandler.post { onOpenSubViewListener(resolved) }
    }

    @JavascriptInterface
    fun requestLocationSync() {
        mainHandler.post { onLocationSyncListener() }
    }

    /**
     * Bridges map landmark / 360° streetview / memory capsule clicks cleanly into native quick chat.
     */
    @JavascriptInterface
    fun openQuickChat(contextJson: String?) {
        if (!isTrustedTopLevelCaller()) return
        val parsed = CompanionAndroidBridgeHelper.parseQuickChatContext(contextJson)
        mainHandler.post { onOpenQuickChatListener(parsed) }
    }

    /**
     * Opens an external map/navigation app using a strictly validated `geo:` URI intent.
     */
    @JavascriptInterface
    fun openExternalNavigation(lat: Double, lng: Double, label: String?) {
        if (!isTrustedTopLevelCaller()) return
        val geoUri = CompanionAndroidBridgeHelper.buildSafeExternalNavigationUri(lat, lng, label)
        if (geoUri == null) {
            mainHandler.post { onPostcardFeedbackListener("目标坐标无效，无法发起外部导航") }
            return
        }
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse(geoUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        mainHandler.post {
            val testLauncher = externalNavLauncherForTest
            if (testLauncher != null) {
                if (!testLauncher(navIntent)) {
                    onPostcardFeedbackListener("未检测到可用的地图导航应用")
                }
                return@post
            }
            val launched = runCatching {
                context.startActivity(navIntent)
                true
            }.getOrDefault(false)
            if (!launched) {
                val chooser = Intent.createChooser(navIntent, "选择地图应用导航").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooserOk = runCatching {
                    context.startActivity(chooser)
                    true
                }.getOrDefault(false)
                if (!chooserOk) {
                    onPostcardFeedbackListener("未检测到可用的地图导航应用")
                }
            }
        }
    }

    private fun saveToMediaStore(
        decoded: CompanionAndroidBridgeHelper.DecodedPostcard,
        fileName: String,
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return null
        }
        return runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, decoded.mimeType)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/CompanionSpace",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching null
            resolver.openOutputStream(uri)?.use { out ->
                out.write(decoded.bytes)
                out.flush()
            } ?: return@runCatching null
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }

    private fun writeCacheShareUri(
        decoded: CompanionAndroidBridgeHelper.DecodedPostcard,
        fileName: String,
    ): Uri? = runCatching {
        val dir = File(context.cacheDir, "postcards").apply { mkdirs() }
        // Clean up older temp postcards (> 4 files) to keep cache footprint tiny
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach {
            runCatching { it.delete() }
        }
        val outFile = File(dir, fileName)
        outFile.writeBytes(decoded.bytes)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    }.getOrNull()

    companion object {
        const val INTERFACE_NAME = "CompanionAndroidBridge"
    }
}
