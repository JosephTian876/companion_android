package com.companion.space.core.icon

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.util.Base64
import androidx.annotation.DrawableRes
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.companion.space.MainActivity
import com.companion.space.R
import com.companion.space.core.network.CompanionAvatarSyncer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * 9 curated adaptive launcher icon presets backed by manifest `<activity-alias>` entries.
 */
enum class AppIconPreset(
    val id: String,
    val aliasSuffix: String,
    val title: String,
    val subtitle: String,
    val bgColorHex: Long,
    val haloColorHex: Long,
    val leafColorHex: Long,
    val starColorHex: Long,
    @DrawableRes val previewDrawableRes: Int? = null,
    @DrawableRes val smallNotificationIconRes: Int = R.drawable.ic_notification_companion,
    val notificationAccentHex: Long = 0xFF2D6A4F,
) {
    DEFAULT(
        id = "default",
        aliasSuffix = ".LauncherDefault",
        title = "苔原绿叶",
        subtitle = "默认",
        bgColorHex = 0xFF0F241E,
        haloColorHex = 0xFF1A3A30,
        leafColorHex = 0xFF88C9A1,
        starColorHex = 0xFFD9B675,
        smallNotificationIconRes = R.drawable.ic_notification_companion,
        notificationAccentHex = 0xFF2D6A4F,
    ),
    WARM_PAPER(
        id = "warm_paper",
        aliasSuffix = ".LauncherWarmPaper",
        title = "晨光暖纸",
        subtitle = "暖纸金",
        bgColorHex = 0xFFF6F2E9,
        haloColorHex = 0xFFEBE3D3,
        leafColorHex = 0xFF2D6A4F,
        starColorHex = 0xFFC98B3E,
        smallNotificationIconRes = R.drawable.ic_notification_companion,
        notificationAccentHex = 0xFFC98B3E,
    ),
    STARLIGHT(
        id = "starlight",
        aliasSuffix = ".LauncherStarlight",
        title = "星夜蓝图",
        subtitle = "静谧夜",
        bgColorHex = 0xFF101B2E,
        haloColorHex = 0xFF1B2E4B,
        leafColorHex = 0xFF8AB8F0,
        starColorHex = 0xFFF0CF7E,
        smallNotificationIconRes = R.drawable.ic_notif_star_moon,
        notificationAccentHex = 0xFF4A78B8,
    ),
    BLOSSOM(
        id = "blossom",
        aliasSuffix = ".LauncherBlossom",
        title = "樱雾柔粉",
        subtitle = "柔和粉",
        bgColorHex = 0xFFFDF0F2,
        haloColorHex = 0xFFF7DCE1,
        leafColorHex = 0xFFC85F78,
        starColorHex = 0xFFD6985C,
        smallNotificationIconRes = R.drawable.ic_notif_blossom_petal,
        notificationAccentHex = 0xFFC85F78,
    ),
    TERRACOTTA(
        id = "terracotta",
        aliasSuffix = ".LauncherTerracotta",
        title = "琥珀手账",
        subtitle = "暖陶棕",
        bgColorHex = 0xFF38231B,
        haloColorHex = 0xFF4E3125,
        leafColorHex = 0xFFE5AF76,
        starColorHex = 0xFFF7DFBA,
        smallNotificationIconRes = R.drawable.ic_notification_companion,
        notificationAccentHex = 0xFFC47A4B,
    ),
    MINIMAL(
        id = "minimal",
        aliasSuffix = ".LauncherMinimal",
        title = "极简纯白",
        subtitle = "简约风",
        bgColorHex = 0xFFFFFFFF,
        haloColorHex = 0xFFEEF2EF,
        leafColorHex = 0xFF1E2A24,
        starColorHex = 0xFF2D6A4F,
        smallNotificationIconRes = R.drawable.ic_notification_companion,
        notificationAccentHex = 0xFF2D6A4F,
    ),
    STARLIGHT_GLOW(
        id = "starlight_glow",
        aliasSuffix = ".StarlightAlias",
        title = "星韵微光",
        subtitle = "暖夜星辉",
        bgColorHex = 0xFF1E2044,
        haloColorHex = 0xFF6E4266,
        leafColorHex = 0xFF96DFB9,
        starColorHex = 0xFFF7D387,
        smallNotificationIconRes = R.drawable.ic_notif_star_moon,
        notificationAccentHex = 0xFF6E4266,
    ),
    CLASSIC_COMPANION(
        id = "classic_companion",
        aliasSuffix = ".ClassicCompanionIconAlias",
        title = "经典星缘",
        subtitle = "经典图标",
        bgColorHex = 0xFF0B1316,
        haloColorHex = 0xFF1F3B30,
        leafColorHex = 0xFF88C9A1,
        starColorHex = 0xFFE8C87A,
        previewDrawableRes = R.drawable.ic_launcher_classic_companion,
        smallNotificationIconRes = R.drawable.ic_notif_star_moon,
        notificationAccentHex = 0xFF2D6A4F,
    ),
    KAZUSA_COMPANION(
        id = "kazusa_companion",
        aliasSuffix = ".KazusaCompanionIconAlias",
        title = "冬马和纱",
        subtitle = "伙伴头像",
        bgColorHex = 0xFF142544,
        haloColorHex = 0xFF2E3C66,
        leafColorHex = 0xFFE5A9B8,
        starColorHex = 0xFFF7E0B5,
        previewDrawableRes = R.drawable.ic_launcher_kazusa,
        smallNotificationIconRes = R.drawable.ic_notif_music_note,
        notificationAccentHex = 0xFF3E5682,
    );

    fun componentName(packageName: String): ComponentName =
        ComponentName(packageName, "$packageName$aliasSuffix")

    fun accentColorInt(): Int = notificationAccentHex.toInt()

    companion object {
        fun fromId(id: String?): AppIconPreset =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

sealed interface PinIconResult {
    data class Requested(val label: String, val savedPath: String?) : PinIconResult
    data class Unsupported(val message: String) : PinIconResult
    data class Failed(val message: String) : PinIconResult
}

interface LauncherAliasBridge {
    fun setEnabled(component: ComponentName, enabled: Boolean)
    fun isExplicitlyEnabled(component: ComponentName): Boolean
}

interface PinnedShortcutBridge {
    fun isPinSupported(): Boolean
    fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean
}

/**
 * Safe Android launcher icon manager supporting:
 * 1. Official 9-preset adaptive launcher icon switching via `<activity-alias>`
 *    (STRICTLY enables target alias FIRST, then disables all other aliases using `DONT_KILL_APP`;
 *    NEVER disables `MainActivity`!).
 * 2. Custom photo / 1-click live companion avatar desktop icon creation via
 *    `ShortcutManagerCompat.requestPinShortcut` with 256x256 adaptive squircle & botanical rim polish.
 */
@Singleton
class AppIconManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val aliasBridge: LauncherAliasBridge,
    private val shortcutBridge: PinnedShortcutBridge,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
    ) : this(
        context = context,
        okHttpClient = okHttpClient,
        aliasBridge = AndroidLauncherAliasBridge(context),
        shortcutBridge = AndroidPinnedShortcutBridge(context),
    )

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getCurrentPreset(): AppIconPreset {
        val pkg = context.packageName
        val enabledFromPm = AppIconPreset.entries.firstOrNull { preset ->
            runCatching { aliasBridge.isExplicitlyEnabled(preset.componentName(pkg)) }.getOrDefault(false)
        }
        if (enabledFromPm != null) {
            return enabledFromPm
        }
        return AppIconPreset.fromId(prefs.getString(KEY_ACTIVE_PRESET, AppIconPreset.DEFAULT.id))
    }

    /**
     * Switches the official launcher icon safely:
     * ALWAYS enables [target] FIRST before disabling other aliases so the launcher icon can NEVER disappear.
     */
    fun switchPreset(target: AppIconPreset): Result<AppIconPreset> = runCatching {
        val pkg = context.packageName
        // Step 1: Enable target alias FIRST!
        aliasBridge.setEnabled(target.componentName(pkg), enabled = true)
        // Step 2: Disable every other alias (never touches MainActivity!)
        AppIconPreset.entries
            .filter { it != target }
            .forEach { other ->
                aliasBridge.setEnabled(other.componentName(pkg), enabled = false)
            }
        prefs.edit()
            .putString(KEY_ACTIVE_PRESET, target.id)
            .putBoolean(KEY_USE_CUSTOM_NOTIF_ICON, false)
            .apply()
        target
    }

    fun activePresetAccentColor(): Int = getCurrentPreset().accentColorInt()

    @DrawableRes
    fun activeSmallNotificationIconRes(): Int = getCurrentPreset().smallNotificationIconRes

    /**
     * Loads a crisp square `sizePx x sizePx` notification shade large-icon bitmap matching
     * the currently active icon choice:
     * 1. Custom pinned companion avatar / brand icon (`custom_brand_icon.png`) when pinned last.
     * 2. Active preset's bundled portrait/bitmap drawable (`ic_launcher_kazusa`, `ic_launcher_classic_companion`).
     * 3. Programmatically rendered adaptive botanical artwork for vector presets (guaranteed non-null across all ROMs).
     */
    fun loadActiveNotificationBitmap(sizePx: Int = DEFAULT_NOTIFICATION_ICON_SIZE_PX): Bitmap? {
        val safeSize = sizePx.coerceIn(64, 256)
        if (prefs.getBoolean(KEY_USE_CUSTOM_NOTIF_ICON, false)) {
            val customFile = getCustomBrandIconFile()
            if (customFile != null) {
                val decoded = decodeLocalFileBounded(customFile)
                if (decoded != null) {
                    val scaled = createAdaptiveIconBitmap(decoded, safeSize)
                    if (scaled !== decoded) decoded.recycle()
                    return scaled
                }
            }
        }
        val preset = getCurrentPreset()
        preset.previewDrawableRes?.let { drawableRes ->
            val decoded = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(context.resources, drawableRes, bounds)
                var sample = 1
                val longest = max(bounds.outWidth, bounds.outHeight)
                while (longest > 0 && longest / sample > safeSize * 2) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(context.resources, drawableRes, opts)
            }.getOrNull()
            if (decoded != null) {
                val cropped = createAdaptiveIconBitmap(decoded, safeSize)
                if (cropped !== decoded) decoded.recycle()
                return cropped
            }
        }
        return renderPresetNotificationBitmap(preset, safeSize)
    }

    fun isPinShortcutSupported(): Boolean =
        runCatching { shortcutBridge.isPinSupported() }.getOrDefault(false)

    fun getCustomBrandIconFile(): File? {
        val file = File(context.filesDir, CUSTOM_BRAND_ICON_FILENAME)
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    fun saveCustomBrandIcon(source: Bitmap): String? = runCatching {
        val adaptive = createAdaptiveIconBitmap(source, TARGET_ICON_SIZE_PX)
        val saved = savePreparedBrandIcon(adaptive)
        if (adaptive !== source) adaptive.recycle()
        saved
    }.getOrNull()

    private fun savePreparedBrandIcon(prepared: Bitmap): String? = runCatching {
        val outFile = File(context.filesDir, CUSTOM_BRAND_ICON_FILENAME)
        FileOutputStream(outFile).use { fos ->
            prepared.compress(Bitmap.CompressFormat.PNG, 95, fos)
        }
        prefs.edit()
            .putString(KEY_CUSTOM_ICON_PATH, outFile.absolutePath)
            .putBoolean(KEY_USE_CUSTOM_NOTIF_ICON, true)
            .apply()
        outFile.absolutePath
    }.getOrNull()

    fun pinCustomDesktopIcon(
        label: String,
        sourceBitmap: Bitmap,
    ): PinIconResult {
        val cleanLabel = label.trim().ifBlank { DEFAULT_APP_LABEL }.take(18)
        val savedPath = saveCustomBrandIcon(sourceBitmap)
        if (!isPinShortcutSupported()) {
            return PinIconResult.Unsupported(MSG_PIN_UNSUPPORTED)
        }
        val adaptive = createAdaptiveIconBitmap(sourceBitmap, TARGET_ICON_SIZE_PX)
        val requested = runCatching {
            shortcutBridge.requestPin(cleanLabel, adaptive)
        }.getOrDefault(false)

        return if (requested) {
            PinIconResult.Requested(label = cleanLabel, savedPath = savedPath)
        } else {
            PinIconResult.Failed(MSG_PIN_FAILED)
        }
    }

    /**
     * 1-Click Companion Avatar desktop shortcut:
     * Crops the live companion avatar into a crisp 256x256 adaptive squircle icon with subtle
     * botanical rim polish, caches the preview, and pins a home-screen shortcut labeled cleanly
     * with the companion's display name (or `"陪伴空间"` when blank/generic).
     */
    fun pinCompanionAvatarDesktopIcon(
        companionDisplayName: String,
        sourceBitmap: Bitmap,
    ): PinIconResult {
        val cleanLabel = resolveCompanionShortcutLabel(companionDisplayName)
        val polishedAdaptive = createCompanionAvatarAdaptiveBitmap(sourceBitmap, TARGET_ICON_SIZE_PX)
        val savedPath = savePreparedBrandIcon(polishedAdaptive)
        if (!isPinShortcutSupported()) {
            if (polishedAdaptive !== sourceBitmap) polishedAdaptive.recycle()
            return PinIconResult.Unsupported(MSG_PIN_UNSUPPORTED)
        }
        val requested = runCatching {
            shortcutBridge.requestPin(cleanLabel, polishedAdaptive)
        }.getOrDefault(false)

        return if (requested) {
            PinIconResult.Requested(label = cleanLabel, savedPath = savedPath)
        } else {
            PinIconResult.Failed(MSG_PIN_FAILED)
        }
    }

    suspend fun loadSyncedCompanionAvatarBitmap(
        preferredSources: List<String> = emptyList(),
    ): Bitmap? = withContext(Dispatchers.IO) {
        val candidates = linkedSetOf<String>()
        preferredSources
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { candidates += it }

        val syncedCacheFile = File(context.filesDir, CompanionAvatarSyncer.SYNCED_AVATAR_FILENAME)
        if (syncedCacheFile.exists() && syncedCacheFile.length() > 0L) {
            candidates += syncedCacheFile.absolutePath
        }

        for (candidate in candidates) {
            val decoded = loadBitmapFromAvatarUrl(candidate)
            if (decoded != null) return@withContext decoded
        }
        null
    }

    suspend fun loadBitmapFromUri(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sample > MAX_DECODE_EDGE_PX) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
    }

    suspend fun loadBitmapFromAvatarUrl(avatarUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        val trimmed = avatarUrl.trim()
        if (trimmed.isBlank()) return@withContext null
        if (trimmed.startsWith("data:image", ignoreCase = true)) {
            val comma = trimmed.indexOf(',')
            if (comma <= 0 || comma >= trimmed.lastIndex) return@withContext null
            return@withContext runCatching {
                val bytes = Base64.decode(trimmed.substring(comma + 1).trim(), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
        if (trimmed.startsWith("file://", ignoreCase = true) || trimmed.startsWith("/")) {
            val localPath = trimmed.removePrefix("file://")
            val file = File(localPath)
            if (!file.exists() || file.length() <= 0L) return@withContext null
            return@withContext decodeLocalFileBounded(file)
        }
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext runCatching {
                val req = Request.Builder().url(trimmed).get().build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body?.bytes() ?: return@use null
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }.getOrNull()
        }
        // Fallback: also allow plain relative/Windows local paths if file exists
        val fallbackFile = File(trimmed)
        if (fallbackFile.exists() && fallbackFile.length() > 0L) {
            return@withContext decodeLocalFileBounded(fallbackFile)
        }
        null
    }

    private fun decodeLocalFileBounded(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return@runCatching BitmapFactory.decodeFile(file.absolutePath)
        }
        var sample = 1
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / sample > MAX_DECODE_EDGE_PX) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "companion_app_icon_prefs"
        private const val KEY_ACTIVE_PRESET = "active_preset_id"
        private const val KEY_CUSTOM_ICON_PATH = "custom_brand_icon_path"
        private const val KEY_USE_CUSTOM_NOTIF_ICON = "use_custom_notification_icon"
        private const val CUSTOM_BRAND_ICON_FILENAME = "custom_brand_icon.png"
        private const val MAX_DECODE_EDGE_PX = 1024
        const val DEFAULT_NOTIFICATION_ICON_SIZE_PX = 128
        const val TARGET_ICON_SIZE_PX = 256

        /**
         * Renders any [AppIconPreset]'s adaptive botanical emblem cleanly into a `sizePx x sizePx`
         * `ARGB_8888` bitmap for notification shade `setLargeIcon` consistency.
         */
        fun renderPresetNotificationBitmap(
            preset: AppIconPreset,
            sizePx: Int = DEFAULT_NOTIFICATION_ICON_SIZE_PX,
        ): Bitmap {
            val safeSize = sizePx.coerceIn(64, 256)
            val s = safeSize.toFloat()
            val bmp = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    s,
                    s,
                    intArrayOf(preset.bgColorHex.toInt(), preset.haloColorHex.toInt()),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, s, s, bgPaint)

            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = preset.haloColorHex.toInt()
                alpha = 180
            }
            canvas.drawCircle(s * 0.5f, s * 0.5f, s * 0.34f, haloPaint)

            val leafPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = preset.leafColorHex.toInt()
                style = Paint.Style.FILL
            }
            val leftLeaf = Path().apply {
                moveTo(s * 0.5f, s * 0.22f)
                cubicTo(s * 0.26f, s * 0.34f, s * 0.24f, s * 0.62f, s * 0.5f, s * 0.72f)
                cubicTo(s * 0.44f, s * 0.54f, s * 0.44f, s * 0.38f, s * 0.5f, s * 0.22f)
                close()
            }
            val rightLeaf = Path().apply {
                moveTo(s * 0.5f, s * 0.22f)
                cubicTo(s * 0.74f, s * 0.34f, s * 0.76f, s * 0.62f, s * 0.5f, s * 0.72f)
                cubicTo(s * 0.56f, s * 0.54f, s * 0.56f, s * 0.38f, s * 0.5f, s * 0.22f)
                close()
            }
            canvas.drawPath(leftLeaf, leafPaint)
            canvas.drawPath(rightLeaf, leafPaint)

            val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = preset.starColorHex.toInt()
                style = Paint.Style.FILL
            }
            val sx = s * 0.5f
            val sy = s * 0.76f
            val sr = s * 0.11f
            val star = Path().apply {
                moveTo(sx, sy - sr)
                quadTo(sx + sr * 0.24f, sy - sr * 0.24f, sx + sr, sy)
                quadTo(sx + sr * 0.24f, sy + sr * 0.24f, sx, sy + sr)
                quadTo(sx - sr * 0.24f, sy + sr * 0.24f, sx - sr, sy)
                quadTo(sx - sr * 0.24f, sy - sr * 0.24f, sx, sy - sr)
                close()
            }
            canvas.drawPath(star, starPaint)
            return bmp
        }
        const val DEFAULT_APP_LABEL = "陪伴空间"
        const val MSG_PIN_UNSUPPORTED =
            "当前手机桌面暂不支持添加自定义图标，请在系统设置中开启本应用的「桌面快捷方式」权限后重试"
        const val MSG_PIN_FAILED =
            "桌面未能完成图标添加，请确认已允许本应用创建桌面快捷方式"
        const val MSG_COMPANION_AVATAR_NOT_READY =
            "配对并同步伙伴头像后，即可一键将伙伴头像设为桌面图标，也可点上方从相册自选"

        /**
         * Resolves the launcher shortcut label for a pinned companion avatar icon:
         * uses the companion's display name when present and non-generic, else `"陪伴空间"`.
         */
        fun resolveCompanionShortcutLabel(displayName: String?): String {
            val clean = displayName.orEmpty().trim()
            if (clean.isEmpty() || clean == "伙伴" || clean == "你的伙伴") {
                return DEFAULT_APP_LABEL
            }
            return clean.take(18)
        }

        /**
         * Formats the prominent 1-click button label shown in Settings & the App Icon sheet.
         */
        fun formatCompanionAvatarShortcutButtonLabel(displayName: String?): String {
            val clean = displayName.orEmpty().trim().ifBlank { "伙伴" }.take(12)
            return "✨ 用「$clean」头像设为桌面图标"
        }

        /**
         * Center-crops any portrait/landscape source [Bitmap] to a full-bleed square adaptive icon
         * bitmap at [targetSizePx] x [targetSizePx] so launchers mask it cleanly with zero white borders.
         */
        fun createAdaptiveIconBitmap(
            source: Bitmap,
            targetSizePx: Int = TARGET_ICON_SIZE_PX,
        ): Bitmap {
            val safeSize = targetSizePx.coerceIn(72, 512)
            val srcW = source.width.coerceAtLeast(1)
            val srcH = source.height.coerceAtLeast(1)
            val cropEdge = min(srcW, srcH)
            val cropLeft = (srcW - cropEdge) / 2
            val cropTop = (srcH - cropEdge) / 2

            val output = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val srcRect = Rect(cropLeft, cropTop, cropLeft + cropEdge, cropTop + cropEdge)
            val dstRect = Rect(0, 0, safeSize, safeSize)
            canvas.drawBitmap(source, srcRect, dstRect, paint)
            return output
        }

        /**
         * Crops the live companion avatar bitmap into a crisp adaptive squircle icon with subtle
         * botanical emerald-and-warm-gold rim polish sized cleanly for Android adaptive icon masks
         * (108dp full bleed with 72dp visible mask zone).
         */
        fun createCompanionAvatarAdaptiveBitmap(
            source: Bitmap,
            targetSizePx: Int = TARGET_ICON_SIZE_PX,
        ): Bitmap {
            val safeSize = targetSizePx.coerceIn(72, 512)
            val sizeF = safeSize.toFloat()
            val srcW = source.width.coerceAtLeast(1)
            val srcH = source.height.coerceAtLeast(1)
            val cropEdge = min(srcW, srcH)
            val cropLeft = (srcW - cropEdge) / 2
            val cropTop = (srcH - cropEdge) / 2

            val output = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
            output.eraseColor(Color.rgb(18, 43, 35))
            val canvas = Canvas(output)

            // 1. Deep botanical backdrop filling full 108dp bleed canvas (zero white borders on parallax/alpha)
            val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    sizeF,
                    sizeF,
                    intArrayOf(
                        Color.rgb(16, 39, 32),
                        Color.rgb(27, 58, 47),
                        Color.rgb(34, 68, 53),
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, sizeF, sizeF, backdropPaint)

            // 2. Center-cropped avatar framed inside a generous adaptive squircle (extends past 72dp mask edge
            //    at 13.5% inset so circular/squircle/rounded-square launcher masks get 100% photo fill while
            //    preserving head/portrait framing instead of zooming 1.5x).
            val photoInset = sizeF * 0.135f
            val photoRect = RectF(photoInset, photoInset, sizeF - photoInset, sizeF - photoInset)
            val photoCorner = sizeF * 0.21f
            val photoClipPath = Path().apply {
                addRoundRect(photoRect, photoCorner, photoCorner, Path.Direction.CW)
            }
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.save()
            canvas.clipPath(photoClipPath)
            canvas.drawBitmap(
                source,
                Rect(cropLeft, cropTop, cropLeft + cropEdge, cropTop + cropEdge),
                photoRect,
                bitmapPaint,
            )
            canvas.restore()

            // 3. Subtle botanical emerald-to-warm-gold rim polish right inside the 72dp safe squircle boundary
            val rimInset = sizeF * 0.178f
            val rimRect = RectF(rimInset, rimInset, sizeF - rimInset, sizeF - rimInset)
            val rimCorner = sizeF * 0.195f

            val shadowRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(3f, sizeF * 0.022f)
                color = Color.argb(48, 10, 26, 20)
            }
            canvas.drawRoundRect(rimRect, rimCorner, rimCorner, shadowRimPaint)

            val botanicalRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2.2f, sizeF * 0.014f)
                shader = LinearGradient(
                    rimRect.left,
                    rimRect.top,
                    rimRect.right,
                    rimRect.bottom,
                    intArrayOf(
                        Color.argb(215, 136, 201, 161), // botanical sage-mint
                        Color.argb(230, 232, 202, 138), // warm starlight gold
                        Color.argb(210, 82, 183, 136),  // lush emerald
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(rimRect, rimCorner, rimCorner, botanicalRimPaint)

            // 4. Delicate warm sparkle accent tucked unobtrusively near bottom-right corner of rim
            val sx = sizeF * 0.748f
            val sy = sizeF * 0.748f
            val sr = sizeF * 0.028f
            val sparklePath = Path().apply {
                moveTo(sx, sy - sr)
                quadTo(sx + sr * 0.22f, sy - sr * 0.22f, sx + sr, sy)
                quadTo(sx + sr * 0.22f, sy + sr * 0.22f, sx, sy + sr)
                quadTo(sx - sr * 0.22f, sy + sr * 0.22f, sx - sr, sy)
                quadTo(sx - sr * 0.22f, sy - sr * 0.22f, sx, sy - sr)
                close()
            }
            val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(228, 255, 245, 214)
            }
            canvas.drawPath(sparklePath, sparklePaint)

            return output
        }
    }
}

private class AndroidLauncherAliasBridge(
    private val context: Context,
) : LauncherAliasBridge {
    override fun setEnabled(component: ComponentName, enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        context.packageManager.setComponentEnabledSetting(
            component,
            state,
            PackageManager.DONT_KILL_APP,
        )
    }

    override fun isExplicitlyEnabled(component: ComponentName): Boolean =
        context.packageManager.getComponentEnabledSetting(component) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
}

private class AndroidPinnedShortcutBridge(
    private val context: Context,
) : PinnedShortcutBridge {
    override fun isPinSupported(): Boolean =
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val shortcut = ShortcutInfoCompat.Builder(
            context,
            "companion_custom_icon_${System.currentTimeMillis()}",
        )
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(IconCompat.createWithAdaptiveBitmap(adaptiveBitmap))
            .setIntent(launchIntent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }
}
