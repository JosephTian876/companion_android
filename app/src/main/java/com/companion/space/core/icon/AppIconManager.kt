package com.companion.space.core.icon

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.icu.text.BreakIterator
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.companion.space.MainActivity
import com.companion.space.R
import com.companion.space.core.media.AppearanceImage
import com.companion.space.core.media.decodeAvatarThumbnail
import com.companion.space.core.network.CompanionAvatarSyncer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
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
        ComponentName(packageName, "$MANIFEST_NAMESPACE$aliasSuffix")

    fun accentColorInt(): Int = notificationAccentHex.toInt()

    companion object {
        const val MANIFEST_NAMESPACE = "com.companion.space"

        fun fromId(id: String?): AppIconPreset =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class AliasComponentState {
    ENABLED,
    DISABLED,
    DEFAULT,
}

data class AliasStateChange(
    val component: ComponentName,
    val enabled: Boolean,
)

sealed interface PendingIconApplyResult {
    data object NoPending : PendingIconApplyResult
    data class AlreadyInProgress(val target: AppIconPreset?) : PendingIconApplyResult
    data class DeferredMediaActive(val target: AppIconPreset) : PendingIconApplyResult
    data class AlreadyApplied(val target: AppIconPreset) : PendingIconApplyResult
    data class Applied(val target: AppIconPreset, val changedComponentsCount: Int) : PendingIconApplyResult
    data class Failed(val target: AppIconPreset, val error: Throwable) : PendingIconApplyResult
}

sealed interface PinIconResult {
    data class Requested(
        val label: String,
        val savedPath: String?,
        val requestId: String = "",
    ) : PinIconResult
    data class PermissionDenied(val guide: ShortcutPermissionGuide) : PinIconResult
    data class Unsupported(val message: String) : PinIconResult
    data class Failed(val message: String) : PinIconResult
}

interface LauncherAliasBridge {
    fun setEnabled(component: ComponentName, enabled: Boolean)
    fun isExplicitlyEnabled(component: ComponentName): Boolean
    fun getState(component: ComponentName): AliasComponentState =
        if (isExplicitlyEnabled(component)) AliasComponentState.ENABLED else AliasComponentState.DISABLED

    fun applyChangesAtomically(changes: List<AliasStateChange>) {
        changes.forEach { setEnabled(it.component, it.enabled) }
    }
}

interface PinnedShortcutBridge {
    fun isPinSupported(): Boolean
    fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean
    fun checkPermissionState(): ShortcutPermissionState = ShortcutPermissionState.UNKNOWN
    fun requestPinWithCallback(
        label: String,
        adaptiveBitmap: Bitmap,
        requestId: String,
    ): Boolean = requestPin(label, adaptiveBitmap)

    fun registerPinResultReceiver(
        requestId: String,
        onConfirmed: () -> Unit,
    ): () -> Unit = {}
}

/**
 * Safe Android launcher icon manager supporting:
 * 1. Official 9-preset adaptive launcher icon switching via `<activity-alias>` using a
 *    zero-crash deferred strategy: foreground selection persists `pending_icon_preset` and
 *    updates in-app preview + notifications immediately, while actual `PackageManager` alias
 *    switching runs silently in the background (`ProcessLifecycleOwner.ON_STOP`) with minimal
 *    diff and API 33+ atomic `setComponentEnabledSettings`. NEVER disables `MainActivity`.
 * 2. Custom photo / 1-click live companion avatar desktop icon creation via
 *    `ShortcutManagerCompat.requestPinShortcut` with true `432x432` (`108dp @ 4x`) full-bleed
 *    adaptive bitmaps, MIUI/OEM `OP_INSTALL_SHORTCUT` detection, and real `PendingIntent` callbacks.
 */
@Singleton
class AppIconManager(
    private val context: Context,
    private val aliasBridge: LauncherAliasBridge,
    private val shortcutBridge: PinnedShortcutBridge,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        context = context,
        aliasBridge = AndroidLauncherAliasBridge(context),
        shortcutBridge = AndroidPinnedShortcutBridge(context),
    )

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val applyInProgress = AtomicBoolean(false)

    @Volatile private var selectedPreset: AppIconPreset? = null

    fun getCurrentPreset(): AppIconPreset =
        selectedPreset ?: getPendingPreset() ?: readActualLauncherPreset().also { selectedPreset = it }

    fun getPendingPreset(): AppIconPreset? {
        val raw = prefs.getString(KEY_PENDING_PRESET, null)?.takeIf { it.isNotBlank() } ?: return null
        return AppIconPreset.entries.firstOrNull { it.id == raw }
    }

    fun hasPendingPresetSwitch(): Boolean {
        val pending = getPendingPreset() ?: return false
        return pending != readActualLauncherPreset()
    }

    internal fun readActualLauncherPreset(): AppIconPreset {
        val pkg = context.packageName
        AppIconPreset.entries.firstOrNull {
            runCatching { aliasBridge.getState(it.componentName(pkg)) == AliasComponentState.ENABLED }
                .getOrDefault(false)
        }?.let { return it }

        val defaultState = runCatching {
            aliasBridge.getState(AppIconPreset.DEFAULT.componentName(pkg))
        }.getOrDefault(AliasComponentState.DISABLED)
        if (defaultState == AliasComponentState.DEFAULT) {
            return AppIconPreset.DEFAULT
        }
        return AppIconPreset.fromId(prefs.getString(KEY_ACTIVE_PRESET, AppIconPreset.DEFAULT.id))
    }

    /**
     * Computes the minimal list of `<activity-alias>` changes to transition to [target].
     * Always enables [target] FIRST (when not already enabled), then disables ONLY aliases that
     * are currently active (explicitly enabled, or `DEFAULT` manifest-enabled). Never touches
     * `MainActivity`.
     */
    internal fun computeMinimalAliasDiff(target: AppIconPreset): List<AliasStateChange> {
        val pkg = context.packageName
        val changes = mutableListOf<AliasStateChange>()
        val targetComponent = target.componentName(pkg)
        val targetState = runCatching { aliasBridge.getState(targetComponent) }
            .getOrDefault(AliasComponentState.DISABLED)
        if (targetState != AliasComponentState.ENABLED) {
            changes += AliasStateChange(targetComponent, enabled = true)
        }
        AppIconPreset.entries.forEach { preset ->
            if (preset == target) return@forEach
            val comp = preset.componentName(pkg)
            val state = runCatching { aliasBridge.getState(comp) }
                .getOrDefault(AliasComponentState.DISABLED)
            val isCurrentlyActive = state == AliasComponentState.ENABLED ||
                (preset == AppIconPreset.DEFAULT && state == AliasComponentState.DEFAULT)
            if (isCurrentlyActive) {
                changes += AliasStateChange(comp, enabled = false)
            }
        }
        return changes
    }

    /**
     * Foreground-safe preset selection: persists `pending_icon_preset` & active notification preset
     * without calling `PackageManager.setComponentEnabledSetting` in the foreground, preventing
     * MIUI / HyperOS and Android 10+ immediate foreground task/process kills.
     */
    @Synchronized
    fun schedulePresetSwitch(target: AppIconPreset): Result<AppIconPreset> = runCatching {
        val actual = readActualLauncherPreset()
        val needsAliasApply = target != actual
        val editor = prefs.edit()
            .putString(KEY_ACTIVE_PRESET, target.id)
            .putBoolean(KEY_USE_CUSTOM_NOTIF_ICON, false)
        if (needsAliasApply) {
            editor.putString(KEY_PENDING_PRESET, target.id)
        } else {
            editor.remove(KEY_PENDING_PRESET)
        }
        check(editor.commit())
        selectedPreset = target
        target
    }

    /**
     * Schedules the launcher icon switch to take effect seamlessly once the app enters background.
     * Kept under the legacy entry name so no foreground caller can trigger a synchronous crash.
     */
    @Synchronized
    fun switchPreset(target: AppIconPreset): Result<AppIconPreset> = schedulePresetSwitch(target)

    /**
     * Commits any pending `<activity-alias>` change when the app is safely in the background.
     * Idempotent, reentrancy-protected, and skips execution if [canApplyNow] returns `false`
     * (e.g. during an active voice call or media playback foreground service).
     */
    fun applyPendingPresetIfNeeded(
        canApplyNow: () -> Boolean = { true },
    ): PendingIconApplyResult {
        if (!applyInProgress.compareAndSet(false, true)) {
            return PendingIconApplyResult.AlreadyInProgress(getPendingPreset())
        }
        try {
            return applyPendingLocked(canApplyNow)
        } finally {
            applyInProgress.set(false)
        }
    }

    @Synchronized
    private fun applyPendingLocked(canApplyNow: () -> Boolean): PendingIconApplyResult {
        val target = getPendingPreset() ?: return PendingIconApplyResult.NoPending
        if (!canApplyNow()) {
            return PendingIconApplyResult.DeferredMediaActive(target)
        }
        val previous = readActualLauncherPreset()
        val diff = computeMinimalAliasDiff(target)
        if (diff.isEmpty()) {
            prefs.edit()
                .putString(KEY_ACTIVE_PRESET, target.id)
                .remove(KEY_PENDING_PRESET)
                .apply()
            selectedPreset = target
            return PendingIconApplyResult.AlreadyApplied(target)
        }
        return try {
            aliasBridge.applyChangesAtomically(diff)
            prefs.edit()
                .putString(KEY_ACTIVE_PRESET, target.id)
                .remove(KEY_PENDING_PRESET)
                .commit()
            selectedPreset = target
            PendingIconApplyResult.Applied(target, diff.size)
        } catch (failure: Exception) {
            runCatching {
                val rollbackDiff = computeMinimalAliasDiff(previous)
                if (rollbackDiff.isNotEmpty()) {
                    aliasBridge.applyChangesAtomically(rollbackDiff)
                }
            }
            PendingIconApplyResult.Failed(target, failure)
        }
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
    private data class Thumbnail(val key: String, val size: Int, val bitmap: Bitmap)
    private var thumbnail: Thumbnail? = null

    @Synchronized
    fun loadActiveNotificationBitmap(sizePx: Int = DEFAULT_NOTIFICATION_ICON_SIZE_PX): Bitmap {
        val size = sizePx.coerceIn(72, 256)
        val file = if (usingCustomNotification()) getCustomBrandIconFile() else null
        val preset = getCurrentPreset()
        val key = file?.absolutePath ?: preset.id
        val cached = thumbnail?.takeIf { it.key == key && it.size == size }
        val original = cached?.bitmap ?: run {
            val custom = file?.let { AppearanceImage.read(it, TARGET_ICON_SIZE_PX) }
            val rendered = if (custom == null) {
                renderPreset(preset, size)
            } else {
                createAdaptiveIconBitmap(custom, size).also { custom.recycle() }
            }
            thumbnail?.bitmap?.recycle()
            thumbnail = Thumbnail(key, size, rendered)
            rendered
        }
        // Notifications own their copies and may recycle them after publication.
        return original.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun renderPreset(preset: AppIconPreset, safeSize: Int): Bitmap {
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

    fun checkShortcutPermission(): ShortcutPermissionState =
        runCatching { shortcutBridge.checkPermissionState() }.getOrDefault(ShortcutPermissionState.UNKNOWN)

    fun registerPinResultListener(
        requestId: String,
        onConfirmed: () -> Unit,
    ): () -> Unit = runCatching {
        shortcutBridge.registerPinResultReceiver(requestId, onConfirmed)
    }.getOrDefault({})

    fun usingCustomNotification(): Boolean = prefs.getBoolean(KEY_USE_CUSTOM_NOTIF_ICON, false)

    fun getCustomBrandIconFile(): File? {
        val path = prefs.getString(KEY_CUSTOM_ICON_PATH, null)
        val file = if (path == null) File(context.filesDir, CUSTOM_BRAND_ICON_FILENAME) else File(path)
        if (file.parentFile != context.filesDir) return null
        if (file.name != CUSTOM_BRAND_ICON_FILENAME && !file.name.startsWith("custom_brand_icon_")) return null
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun saveCustomBrandIcon(source: Bitmap): String? = runCatching {
        val adaptive = createAdaptiveIconBitmap(source, TARGET_ICON_SIZE_PX)
        val output = try {
            AppearanceImage.writeVerified(context.filesDir, CUSTOM_BRAND_ICON_FILENAME, adaptive)
        } finally {
            adaptive.recycle()
        }
        var published = false
        try {
            val old = synchronized(this) {
                val previous = getCustomBrandIconFile()
                val wasCustom = usingCustomNotification()
                published = prefs.edit()
                    .putString(KEY_CUSTOM_ICON_PATH, output.absolutePath)
                    .putBoolean(KEY_USE_CUSTOM_NOTIF_ICON, true)
                    .commit()
                if (!published) {
                    prefs.edit()
                        .putString(KEY_CUSTOM_ICON_PATH, previous?.absolutePath)
                        .putBoolean(KEY_USE_CUSTOM_NOTIF_ICON, wasCustom)
                        .apply()
                    return@runCatching null
                }
                previous
            }
            old?.delete()
            output.absolutePath
        } finally {
            if (!published) output.delete()
        }
    }.getOrNull()

    fun pinCustomDesktopIcon(
        label: String,
        sourceBitmap: Bitmap,
        requestId: String = UUID.randomUUID().toString(),
    ): PinIconResult = requestShortcut(shortcutLabel(label), requestId) {
        createAdaptiveIconBitmap(sourceBitmap, TARGET_ICON_SIZE_PX)
    }

    fun pinCompanionAvatarDesktopIcon(
        companionDisplayName: String,
        sourceBitmap: Bitmap,
        requestId: String = UUID.randomUUID().toString(),
    ): PinIconResult = requestShortcut(resolveCompanionShortcutLabel(companionDisplayName), requestId) {
        createCompanionAvatarAdaptiveBitmap(sourceBitmap, TARGET_ICON_SIZE_PX)
    }

    private fun requestShortcut(
        label: String,
        requestId: String,
        artwork: () -> Bitmap,
    ): PinIconResult {
        if (!isPinShortcutSupported()) return PinIconResult.Unsupported(MSG_PIN_UNSUPPORTED)
        if (checkShortcutPermission() == ShortcutPermissionState.DENIED) {
            return PinIconResult.PermissionDenied(
                ShortcutPermissionHelper.buildGuide(timedOutAfterRequest = false),
            )
        }
        val bitmap = artwork()
        val requested = runCatching {
            shortcutBridge.requestPinWithCallback(label, bitmap, requestId)
        }.getOrDefault(false)
        return if (requested) PinIconResult.Requested(label, savedPath = null, requestId = requestId)
        else PinIconResult.Failed(MSG_PIN_FAILED)
    }

    suspend fun loadSyncedCompanionAvatarBitmap(
        preferredSources: List<String> = emptyList(),
        owner: String? = null,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val candidates = linkedSetOf<String>()
        preferredSources
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { candidates += it }

        val synced = CompanionAvatarSyncer.localPath(context, owner)
        if (synced.isNotBlank()) candidates += synced

        for (candidate in candidates) {
            val decoded = loadBitmapFromAvatarUrl(candidate)
            if (decoded != null) return@withContext decoded
        }
        null
    }

    suspend fun loadBitmapFromUri(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.let { AppearanceImage.read(it, MAX_DECODE_EDGE_PX) }
        }.getOrNull()
    }

    suspend fun loadBitmapFromAvatarUrl(avatarUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        decodeAvatarThumbnail(avatarUrl, MAX_DECODE_EDGE_PX)
    }

    companion object {
        private const val PREFS_NAME = "companion_app_icon_prefs"
        private const val KEY_ACTIVE_PRESET = "active_preset_id"
        private const val KEY_PENDING_PRESET = "pending_icon_preset"
        private const val KEY_CUSTOM_ICON_PATH = "custom_brand_icon_path"
        private const val KEY_USE_CUSTOM_NOTIF_ICON = "use_custom_notification_icon"
        private const val CUSTOM_BRAND_ICON_FILENAME = "custom_brand_icon.png"
        private const val MAX_DECODE_EDGE_PX = 1024
        const val DEFAULT_NOTIFICATION_ICON_SIZE_PX = 128

        /** Standard Android Adaptive Icon full-bleed canvas (`108dp @ 4x xxxhdpi`). */
        const val TARGET_ICON_SIZE_PX = 432
        private const val FALLBACK_TRANSPARENT_BACKDROP = 0xFFF2EEE6.toInt()
        private val activeExternalFlowDepth = java.util.concurrent.atomic.AtomicInteger(0)

        /** Temporarily suppresses background alias switches while an in-app picker or settings intent is open. */
        fun beginExternalActivityFlow() {
            activeExternalFlowDepth.incrementAndGet()
        }

        fun endExternalActivityFlow() {
            activeExternalFlowDepth.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        }

        fun resetExternalActivityFlow() {
            activeExternalFlowDepth.set(0)
        }

        fun isExternalActivityFlowActive(): Boolean = activeExternalFlowDepth.get() > 0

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
        fun limitLabel(input: String): String {
            val boundaries = BreakIterator.getCharacterInstance()
            boundaries.setText(input)
            val end = boundaries.next(18)
            return if (end == BreakIterator.DONE) input else input.substring(0, end)
        }

        fun shortcutLabel(input: String): String = limitLabel(input.trim()).ifBlank { DEFAULT_APP_LABEL }

        fun resolveCompanionShortcutLabel(displayName: String?): String {
            val clean = displayName.orEmpty().trim()
            if (clean.isEmpty() || clean == "伙伴" || clean == "你的伙伴") {
                return DEFAULT_APP_LABEL
            }
            return shortcutLabel(clean)
        }

        /**
         * Formats the prominent 1-click button label shown in Settings & the App Icon sheet.
         */
        fun formatCompanionAvatarShortcutButtonLabel(displayName: String?): String {
            val clean = limitLabel(displayName.orEmpty().trim().ifBlank { "伙伴" })
            return "✨ 用「$clean」头像设为桌面图标"
        }

        /**
         * Center-crops any portrait/landscape source [Bitmap] to a full-bleed opaque square
         * adaptive icon bitmap at [targetSizePx] x [targetSizePx] (default `432x432` = `108dp @ 4x`)
         * so MIUI/HyperOS, Pixel, and OneUI launchers mask it cleanly at 100% native icon size
         * with zero inner frames, white borders, or black margins.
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
            output.eraseColor(sampleOpaqueBackdropColor(source, cropLeft, cropTop, cropEdge))
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val srcRect = Rect(cropLeft, cropTop, cropLeft + cropEdge, cropTop + cropEdge)
            val dstRect = Rect(0, 0, safeSize, safeSize)
            canvas.drawBitmap(source, srcRect, dstRect, paint)
            return output
        }

        /**
         * Renders the live companion avatar into a standard `432x432` (`108dp @ 4x`) full-bleed
         * adaptive icon bitmap with ZERO artificial inset, ZERO pre-rounded corner clipping, and
         * ZERO outer rim frame. The launcher applies its native `72/108` squircle/circle mask
         * directly over the full-bleed artwork so the pinned desktop icon matches native system
         * app icon dimensions pixel-for-pixel.
         */
        fun createCompanionAvatarAdaptiveBitmap(
            source: Bitmap,
            targetSizePx: Int = TARGET_ICON_SIZE_PX,
        ): Bitmap = createAdaptiveIconBitmap(source, targetSizePx)

        private fun sampleOpaqueBackdropColor(
            source: Bitmap,
            cropLeft: Int,
            cropTop: Int,
            cropEdge: Int,
        ): Int {
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            val step = max(1, cropEdge / 8)
            val maxX = (cropLeft + cropEdge - 1).coerceAtMost(source.width - 1)
            val maxY = (cropTop + cropEdge - 1).coerceAtMost(source.height - 1)
            var y = cropTop
            while (y <= maxY) {
                var x = cropLeft
                while (x <= maxX) {
                    val px = source.getPixel(x, y)
                    if (Color.alpha(px) >= 200) {
                        rSum += Color.red(px)
                        gSum += Color.green(px)
                        bSum += Color.blue(px)
                        count++
                    }
                    x += step
                }
                y += step
            }
            if (count == 0L) return FALLBACK_TRANSPARENT_BACKDROP
            return Color.rgb(
                (rSum / count).toInt().coerceIn(0, 255),
                (gSum / count).toInt().coerceIn(0, 255),
                (bSum / count).toInt().coerceIn(0, 255),
            )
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

    override fun getState(component: ComponentName): AliasComponentState =
        when (context.packageManager.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> AliasComponentState.ENABLED
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
            -> AliasComponentState.DISABLED
            else -> AliasComponentState.DEFAULT
        }

    override fun applyChangesAtomically(changes: List<AliasStateChange>) {
        if (changes.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val settings = changes.map { change ->
                val state = if (change.enabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                PackageManager.ComponentEnabledSetting(
                    change.component,
                    state,
                    PackageManager.DONT_KILL_APP,
                )
            }
            val committedAtomically = runCatching {
                context.packageManager.setComponentEnabledSettings(settings)
                true
            }.getOrDefault(false)
            if (committedAtomically) return
        }
        changes.forEach { setEnabled(it.component, it.enabled) }
    }
}

private class AndroidPinnedShortcutBridge(
    private val context: Context,
) : PinnedShortcutBridge {

    override fun isPinSupported(): Boolean =
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    override fun checkPermissionState(): ShortcutPermissionState =
        ShortcutPermissionHelper.checkShortcutPermission(context)

    override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean =
        requestPinWithCallback(label, adaptiveBitmap, UUID.randomUUID().toString())

    override fun requestPinWithCallback(
        label: String,
        adaptiveBitmap: Bitmap,
        requestId: String,
    ): Boolean {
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

        val callbackIntent = Intent(ShortcutPermissionHelper.ACTION_SHORTCUT_PINNED).apply {
            setPackage(context.packageName)
            putExtra(ShortcutPermissionHelper.EXTRA_PIN_REQUEST_ID, requestId)
        }
        val callbackPendingIntent = PendingIntent.getBroadcast(
            context,
            requestId.hashCode(),
            callbackIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return ShortcutManagerCompat.requestPinShortcut(
            context,
            shortcut,
            callbackPendingIntent.intentSender,
        )
    }

    override fun registerPinResultReceiver(
        requestId: String,
        onConfirmed: () -> Unit,
    ): () -> Unit {
        val appContext = context.applicationContext
        val unregistered = AtomicBoolean(false)
        lateinit var receiver: BroadcastReceiver
        val cleanup: () -> Unit = {
            if (unregistered.compareAndSet(false, true)) {
                runCatching { appContext.unregisterReceiver(receiver) }
            }
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != ShortcutPermissionHelper.ACTION_SHORTCUT_PINNED) return
                val incomingId = intent.getStringExtra(ShortcutPermissionHelper.EXTRA_PIN_REQUEST_ID)
                if (incomingId == requestId) {
                    cleanup()
                    onConfirmed()
                }
            }
        }
        val filter = IntentFilter(ShortcutPermissionHelper.ACTION_SHORTCUT_PINNED)
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return cleanup
    }
}
