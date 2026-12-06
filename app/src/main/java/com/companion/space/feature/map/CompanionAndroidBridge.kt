package com.companion.space.feature.map

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.view.View
import android.webkit.JavascriptInterface
import androidx.core.content.FileProvider
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.Locale

/**
 * Pure helper for decoding `data:image/...;base64,...` postcard payloads and normalizing native
 * sub-view targets requested by the embedded map page.
 */
object CompanionAndroidBridgeHelper {

    data class DecodedPostcard(
        val mimeType: String,
        val extension: String,
        val bytes: ByteArray,
    )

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
            else -> "png"
        }
        val payload = raw.substring(commaIdx + 1).trim()
        // Cap at ~12 MB base64 payload (~9 MB image) to protect RAM on low-end devices
        if (payload.isEmpty() || payload.length > 12_000_000) return null
        val bytes = runCatching {
            java.util.Base64.getMimeDecoder().decode(payload)
        }.getOrElse {
            runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
        } ?: return null
        if (bytes.isEmpty()) return null
        return DecodedPostcard(mimeType = mimeType, extension = ext, bytes = bytes)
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
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val viewProvider = viewRefProvider

    internal var externalNavLauncherForTest: ((Intent) -> Boolean)? = null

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

    fun updateCallbacks(
        onMapReady: () -> Unit,
        onOpenNativeSubView: (CompanionAndroidBridgeHelper.NativeSubViewTarget) -> Unit,
        onRequestLocationSync: () -> Unit,
        onPostcardFeedback: (String) -> Unit,
        onViewChanged: (String) -> Unit = onViewChangedListener,
        onCoBuildEvent: (String?) -> Unit = onCoBuildEventListener,
        onOpenQuickChat: (CompanionAndroidBridgeHelper.QuickChatContext) -> Unit = onOpenQuickChatListener,
    ) {
        onMapReadyListener = onMapReady
        onOpenSubViewListener = onOpenNativeSubView
        onLocationSyncListener = onRequestLocationSync
        onPostcardFeedbackListener = onPostcardFeedback
        onViewChangedListener = onViewChanged
        onCoBuildEventListener = onCoBuildEvent
        onOpenQuickChatListener = onOpenQuickChat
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

    @JavascriptInterface
    fun triggerHaptic(style: String?) {
        val normalized = style?.trim()?.lowercase().orEmpty()
        mainHandler.post {
            val view = viewProvider()
            val performed = if (view != null) {
                val constant = when (normalized) {
                    "confirm", "success", "landmark", "cobuild" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.CONFIRM
                    } else {
                        HapticFeedbackConstants.VIRTUAL_KEY
                    }
                    "heavy", "room", "impact" -> HapticFeedbackConstants.LONG_PRESS
                    "medium", "click", "tap", "place" -> HapticFeedbackConstants.CONTEXT_CLICK
                    else -> HapticFeedbackConstants.CLOCK_TICK
                }
                runCatching { view.performHapticFeedback(constant) }.getOrDefault(false)
            } else {
                false
            }
            if (!performed) {
                val emotion = when (normalized) {
                    "confirm", "success", "landmark", "room", "cobuild", "place" -> HapticEmotion.COMPANION_REPLY
                    "heavy" -> HapticEmotion.HOME_ARRIVAL
                    else -> HapticEmotion.TAB_TICK
                }
                hapticEngine.perform(emotion)
            }
        }
    }

    @JavascriptInterface
    fun saveOrSharePostcard(dataUrl: String?, title: String?) {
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
        val parsed = CompanionAndroidBridgeHelper.parseQuickChatContext(contextJson)
        mainHandler.post { onOpenQuickChatListener(parsed) }
    }

    /**
     * Opens an external map/navigation app using a strictly validated `geo:` URI intent.
     */
    @JavascriptInterface
    fun openExternalNavigation(lat: Double, lng: Double, label: String?) {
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
