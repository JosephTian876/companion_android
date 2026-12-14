package com.companion.space.core.icon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * UI render state for an installed application's icon.
 */
@Immutable
sealed interface AppIconLoadState {
    data object Loading : AppIconLoadState
    data class Loaded(val bitmap: ImageBitmap) : AppIconLoadState
    data object Fallback : AppIconLoadState
}

/**
 * Pixel bounds computed to center a drawable inside a square canvas without aspect distortion.
 */
data class IconDrawBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Soft low-saturation botanical swatch used for deterministic fallback monogram badges.
 */
@Immutable
data class BotanicalMonogramSwatch(
    val lightBackground: Color,
    val lightInk: Color,
    val darkBackground: Color,
    val darkInk: Color,
)

/**
 * Bounded, asynchronous cache for installed Android app icons and display labels.
 *
 * Design highlights:
 * - Standard `android.util.LruCache<String, ImageBitmap>` capped at **4 MiB** by ARGB_8888 byte size.
 * - Target decode size derived from `40.dp` and hard-capped at `112px x 112px` (~49 KB per icon).
 * - Missing icons and labels have a bounded retry cache.
 * - `Dispatchers.IO` decoding bounded by `Semaphore(4)` cancels
 *   automatically when a `LazyColumn` item leaves the viewport.
 */
class InstalledAppIconCache(
    maxCacheBytes: Int = MAX_CACHE_BYTES,
    maxConcurrentDecodes: Int = MAX_CONCURRENT_DECODES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val safeMaxBytes = maxCacheBytes.coerceAtLeast(MIN_CACHE_BYTES)
    private val decodeSemaphore = Semaphore(permits = maxConcurrentDecodes.coerceAtLeast(1))

    private val bitmapCache = object : LruCache<String, ImageBitmap>(safeMaxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            estimateBitmapByteSize(value.width, value.height)
    }

    private data class PackageVersion(val updatedAt: Long, val locale: String)
    private val versions = LruCache<String, PackageVersion>(MAX_VISIBLE_APPS)
    private val labelCache = LruCache<String, String>(MAX_VISIBLE_APPS)
    private val negativeCache = LruCache<String, Long>(MAX_MISSES)
    private val missingLabelCache = LruCache<String, Long>(MAX_MISSES)

    private fun LruCache<String, Long>.notDue(key: String) = (get(key) ?: 0L) > nowMs()

    private suspend fun checkPackage(context: Context, packageName: String) = withContext(ioDispatcher) {
        val locale = context.resources.configuration.locales.toLanguageTags()
        val time = runCatching { context.packageManager.getPackageInfo(packageName, 0).lastUpdateTime }.getOrNull()
        recordVersion(packageName, time ?: -1L, locale)
    }

    @Synchronized
    internal fun recordVersion(packageName: String, updatedAt: Long, locale: String) {
        val key = normalizePackageKey(packageName)
        val version = PackageVersion(updatedAt, locale)
        val previous = versions.put(key, version)
        if (previous != null && previous != version) {
            negativeCache.remove(key)
            missingLabelCache.remove(key)
            labelCache.remove(key)
            bitmapCache.remove(key)
        }
    }

    /**
     * Synchronous O(1) cache lookup for first-frame rendering without placeholder flicker.
     * Returns `null` only on a true cache miss requiring async IO decoding.
     */
    fun peekState(packageName: String): AppIconLoadState? {
        val key = normalizePackageKey(packageName)
        if (key.isEmpty()) return AppIconLoadState.Fallback
        bitmapCache.get(key)?.let { return AppIconLoadState.Loaded(it) }
        if (negativeCache.notDue(key)) return AppIconLoadState.Fallback
        return null
    }

    /**
     * Loads and caches an installed app icon on [ioDispatcher] with bounded concurrency.
     */
    suspend fun loadIcon(
        context: Context,
        packageName: String,
        targetPx: Int = MAX_ICON_PX,
    ): AppIconLoadState {
        checkPackage(context, packageName)
        return loadIconWithLoader(packageName, targetPx) { pkg, px -> decodePackageIcon(context, pkg, px) }
    }

    /**
     * Core decode path parameterized by [loader] for deterministic unit testing.
     */
    internal suspend fun loadIconWithLoader(
        packageName: String,
        targetPx: Int = MAX_ICON_PX,
        loader: (packageName: String, safeTargetPx: Int) -> ImageBitmap?,
    ): AppIconLoadState {
        val trimmed = packageName.trim()
        val key = normalizePackageKey(trimmed)
        if (key.isEmpty()) return AppIconLoadState.Fallback

        peekState(key)?.let { return it }

        return withContext(ioDispatcher) {
            decodeSemaphore.withPermit {
                peekState(key)?.let { return@withPermit it }
                val safePx = clampIconTargetPx(targetPx)
                val version = versions.get(key)
                val decoded = try {
                    loader(trimmed, safePx)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                synchronized(this@InstalledAppIconCache) {
                    if (version != versions.get(key)) return@withPermit AppIconLoadState.Fallback
                    if (decoded != null) {
                        negativeCache.remove(key)
                        bitmapCache.put(key, decoded)
                        AppIconLoadState.Loaded(decoded)
                    } else {
                        negativeCache.put(key, nowMs() + RETRY_AFTER_MS)
                        AppIconLoadState.Fallback
                    }
                }
            }
        }
    }

    /**
     * Synchronous O(1) lookup for a previously resolved app display name.
     * Returns `null` when not yet resolved.
     */
    fun peekLabel(packageName: String): String? {
        val trimmed = packageName.trim()
        val key = normalizePackageKey(trimmed)
        if (key.isEmpty()) return trimmed
        labelCache[key]?.let { return it }
        if (missingLabelCache.notDue(key)) return trimmed
        return null
    }

    /**
     * Resolves an installed package's localized display label on [ioDispatcher], falling back to
     * the original package name and caching misses to prevent redundant IPC.
     */
    suspend fun resolveLabel(context: Context, packageName: String): String {
        checkPackage(context, packageName)
        return resolveLabelWithLoader(packageName) { pkg ->
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(appInfo)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    internal suspend fun resolveLabelWithLoader(
        packageName: String,
        loader: (String) -> String?,
    ): String {
        val trimmed = packageName.trim()
        val key = normalizePackageKey(trimmed)
        if (key.isEmpty()) return trimmed

        labelCache[key]?.let { return it }
        if (missingLabelCache.notDue(key)) return trimmed

        return withContext(ioDispatcher) {
            labelCache[key]?.let { return@withContext it }
            if (missingLabelCache.notDue(key)) return@withContext trimmed

            val version = versions.get(key)
            val resolved = try {
                loader(trimmed)?.trim()?.takeIf { it.isNotEmpty() }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            synchronized(this@InstalledAppIconCache) {
                if (version != versions.get(key)) return@withContext trimmed
                if (resolved != null) {
                    missingLabelCache.remove(key)
                    labelCache.put(key, resolved)
                    resolved
                } else {
                    missingLabelCache.put(key, nowMs() + RETRY_AFTER_MS)
                    trimmed
                }
            }
        }
    }

    /**
     * Pre-warms known installed app labels discovered by launcher scanning and clears stale
     * negative cache entries for newly installed packages.
     */
    fun seedInstalledLabels(entries: Collection<Pair<String, String>>) {
        entries.forEach { (pkg, label) ->
            val key = normalizePackageKey(pkg)
            val cleanLabel = label.trim()
            if (key.isNotEmpty() && cleanLabel.isNotEmpty()) {
                labelCache.put(key, cleanLabel)
                missingLabelCache.remove(key)
                negativeCache.remove(key)
            }
        }
    }

    fun isCached(packageName: String): Boolean {
        val key = normalizePackageKey(packageName)
        return key.isNotEmpty() && bitmapCache.get(key) != null
    }

    fun isNegativeCached(packageName: String): Boolean {
        val key = normalizePackageKey(packageName)
        return key.isNotEmpty() && negativeCache.notDue(key)
    }

    fun cachedByteSize(): Int = bitmapCache.size()

    fun maxCacheByteSize(): Int = bitmapCache.maxSize()

    fun clear() {
        bitmapCache.evictAll()
        negativeCache.evictAll()
        versions.evictAll()
        labelCache.evictAll()
        missingLabelCache.evictAll()
    }

    companion object {
        private const val MAX_VISIBLE_APPS = 1024
        private const val MAX_MISSES = 256
        private const val RETRY_AFTER_MS = 60_000L
        const val MAX_CACHE_BYTES: Int = 4 * 1024 * 1024
        const val MIN_CACHE_BYTES: Int = 64 * 1024
        const val DEFAULT_ICON_DP: Int = 40
        const val MIN_ICON_PX: Int = 36
        const val MAX_ICON_PX: Int = 112
        const val MAX_CONCURRENT_DECODES: Int = 4

        val default: InstalledAppIconCache by lazy { InstalledAppIconCache() }

        /**
         * Six muted botanical swatches designed for harmonious Light and Dark fallback badges.
         */
        val BOTANICAL_MONOGRAM_SWATCHES: List<BotanicalMonogramSwatch> = listOf(
            // 1. Sage Green
            BotanicalMonogramSwatch(
                lightBackground = Color(0xFFE4EFE8),
                lightInk = Color(0xFF285943),
                darkBackground = Color(0xFF1C352B),
                darkInk = Color(0xFF93D8B2),
            ),
            // 2. Warm Terracotta Apricot
            BotanicalMonogramSwatch(
                lightBackground = Color(0xFFF6EBE3),
                lightInk = Color(0xFF8C4C2E),
                darkBackground = Color(0xFF36251D),
                darkInk = Color(0xFFEBB698),
            ),
            // 3. Mist Blue
            BotanicalMonogramSwatch(
                lightBackground = Color(0xFFE6EFF6),
                lightInk = Color(0xFF2A567C),
                darkBackground = Color(0xFF1A2D3E),
                darkInk = Color(0xFF9BC6EB),
            ),
            // 4. Soft Blossom
            BotanicalMonogramSwatch(
                lightBackground = Color(0xFFF7E9EE),
                lightInk = Color(0xFF8C3B56),
                darkBackground = Color(0xFF351F28),
                darkInk = Color(0xFFECA8BE),
            ),
            // 5. Amber Oat
            BotanicalMonogramSwatch(
                lightBackground = Color(0xFFF5EFE0),
                lightInk = Color(0xFF7D5922),
                darkBackground = Color(0xFF332B1B),
                darkInk = Color(0xFFE8CC94),
            ),
            // 6. Wisteria Mist
            BotanicalMonogramSwatch(
                lightBackground = Color(0xFFEEEAF7),
                lightInk = Color(0xFF56428A),
                darkBackground = Color(0xFF28223C),
                darkInk = Color(0xFFC5B4F0),
            ),
        )

        fun normalizePackageKey(packageName: String): String = packageName.trim().lowercase()

        fun clampIconTargetPx(targetPx: Int): Int = targetPx.coerceIn(MIN_ICON_PX, MAX_ICON_PX)

        fun resolveIconTargetPx(density: Float, targetDp: Float = DEFAULT_ICON_DP.toFloat()): Int {
            val safeDensity = if (density.isFinite() && density > 0f) density else 1f
            val safeDp = if (targetDp.isFinite() && targetDp > 0f) targetDp else DEFAULT_ICON_DP.toFloat()
            return clampIconTargetPx((safeDp * safeDensity).roundToInt())
        }

        fun estimateBitmapByteSize(width: Int, height: Int): Int {
            val safeW = width.coerceAtLeast(1).toLong()
            val safeH = height.coerceAtLeast(1).toLong()
            return (safeW * safeH * 4L).coerceIn(4L, Int.MAX_VALUE.toLong()).toInt()
        }

        /**
         * Computes aspect-ratio-preserving centered bounds inside a square `targetSizePx x targetSizePx`
         * canvas so legacy non-square icons never stretch or distort.
         */
        fun computeCenteredAspectFitBounds(
            intrinsicWidth: Int,
            intrinsicHeight: Int,
            targetSizePx: Int,
        ): IconDrawBounds {
            val safeTarget = targetSizePx.coerceAtLeast(1)
            if (intrinsicWidth <= 0 || intrinsicHeight <= 0 || intrinsicWidth == intrinsicHeight) {
                return IconDrawBounds(0, 0, safeTarget, safeTarget)
            }
            val scale = min(
                safeTarget.toFloat() / intrinsicWidth.toFloat(),
                safeTarget.toFloat() / intrinsicHeight.toFloat(),
            )
            val drawWidth = (intrinsicWidth * scale).roundToInt().coerceIn(1, safeTarget)
            val drawHeight = (intrinsicHeight * scale).roundToInt().coerceIn(1, safeTarget)
            val left = (safeTarget - drawWidth) / 2
            val top = (safeTarget - drawHeight) / 2
            return IconDrawBounds(
                left = left,
                top = top,
                right = left + drawWidth,
                bottom = top + drawHeight,
            )
        }

        /**
         * Deterministically maps a package name to one of the 6 soft botanical monogram swatches.
         */
        fun monogramSwatchIndex(packageName: String): Int {
            val hash = normalizePackageKey(packageName).hashCode()
            return (hash and 0x7fffffff) % BOTANICAL_MONOGRAM_SWATCHES.size
        }

        fun monogramSwatchFor(packageName: String): BotanicalMonogramSwatch =
            BOTANICAL_MONOGRAM_SWATCHES[monogramSwatchIndex(packageName)]

        /**
         * Resolves a single crisp fallback glyph for an app badge:
         * - Uses the first meaningful character of [label] when a distinct app label is known.
         * - Otherwise uses the uppercased leading character of the last package segment
         *   (e.g. `com.foo.bar` -> `B`).
         */
        fun resolveAppMonogramChar(label: String?, packageName: String): String {
            val cleanPkg = packageName.trim()
            val cleanLabel = label?.trim().orEmpty()
            if (cleanLabel.isNotEmpty() && !cleanLabel.equals(cleanPkg, ignoreCase = true)) {
                val chosen = cleanLabel.firstOrNull { it.isLetterOrDigit() }
                    ?: cleanLabel.firstOrNull { !it.isWhitespace() }
                if (chosen != null) {
                    return chosen.uppercaseChar().toString()
                }
            }
            val lastSegment = cleanPkg
                .split('.')
                .lastOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
            val pkgChar = lastSegment.firstOrNull { it.isLetterOrDigit() }
                ?: cleanPkg.firstOrNull { it.isLetterOrDigit() }
            return pkgChar?.uppercaseChar()?.toString() ?: "?"
        }

        internal fun renderDrawableToSquareBitmap(drawable: Drawable, targetPx: Int): Bitmap {
            val safeSize = clampIconTargetPx(targetPx)
            val bitmap = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val renderDrawable = drawable.constantState?.newDrawable()?.mutate() ?: drawable
            val previousBounds = Rect(renderDrawable.bounds)
            try {
                if (renderDrawable is AdaptiveIconDrawable) {
                    renderDrawable.setBounds(0, 0, safeSize, safeSize)
                } else {
                    val bounds = computeCenteredAspectFitBounds(
                        intrinsicWidth = renderDrawable.intrinsicWidth,
                        intrinsicHeight = renderDrawable.intrinsicHeight,
                        targetSizePx = safeSize,
                    )
                    renderDrawable.setBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
                }
                renderDrawable.draw(canvas)
            } finally {
                renderDrawable.bounds = previousBounds
            }
            return bitmap
        }

        private fun decodePackageIcon(
            context: Context,
            packageName: String,
            safeTargetPx: Int,
        ): ImageBitmap? {
            val pm = context.packageManager
            val appInfo = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull()
            val drawable: Drawable = runCatching {
                if (appInfo != null) {
                    if (appInfo.icon != 0) {
                        pm.getApplicationIcon(appInfo)
                    } else {
                        val launcherIcon = pm.getLaunchIntentForPackage(packageName)
                            ?.component
                            ?.let { cmp -> runCatching { pm.getActivityIcon(cmp) }.getOrNull() }
                        launcherIcon ?: pm.getApplicationIcon(packageName)
                    }
                } else {
                    pm.getApplicationIcon(packageName)
                }
            }.getOrNull() ?: return null

            // Avoid showing the generic Android robot icon when an installed package declares no custom icon.
            if (appInfo != null && appInfo.icon == 0) {
                val defaultState = runCatching { pm.defaultActivityIcon.constantState }.getOrNull()
                val drawableState = drawable.constantState
                if (defaultState != null && drawableState != null && drawableState == defaultState) {
                    return null
                }
            }

            return renderDrawableToSquareBitmap(drawable, safeTargetPx).asImageBitmap()
        }
    }
}

/**
 * Observes an installed app's icon with synchronous first-frame hits on cache match and automatic
 * coroutine cancellation when scrolling out of a `LazyColumn` viewport.
 */
@Composable
fun rememberInstalledAppIconState(
    packageName: String,
    cache: InstalledAppIconCache = InstalledAppIconCache.default,
): State<AppIconLoadState> {
    val context = LocalContext.current.applicationContext
    val density = LocalDensity.current.density
    val targetPx = remember(density) { InstalledAppIconCache.resolveIconTargetPx(density) }

    return key(packageName, cache, LocalConfiguration.current.locales.toLanguageTags()) {
        val initial = remember(packageName, cache) {
            cache.peekState(packageName) ?: AppIconLoadState.Loading
        }
        produceState(
            initialValue = initial,
            key1 = packageName,
            key2 = cache,
            key3 = targetPx,
        ) {
            value = cache.loadIcon(
                context = context,
                packageName = packageName,
                targetPx = targetPx,
            )
        }
    }
}

/**
 * Resolves and caches an installed app's display label asynchronously, falling back to [packageName].
 */
@Composable
fun rememberInstalledAppLabel(
    packageName: String,
    cache: InstalledAppIconCache = InstalledAppIconCache.default,
): State<String> {
    val context = LocalContext.current.applicationContext
    return key(packageName, cache, LocalConfiguration.current.locales.toLanguageTags()) {
        val initial = remember(packageName, cache) {
            cache.peekLabel(packageName) ?: packageName.trim()
        }
        produceState(
            initialValue = initial,
            key1 = packageName,
            key2 = cache,
        ) {
            value = cache.resolveLabel(context = context, packageName = packageName)
        }
    }
}

/**
 * Soft botanical monogram fallback badge rendered when a package is uninstalled or has no icon.
 */
@Composable
fun AppIconMonogramBadge(
    packageName: String,
    label: String? = null,
    size: Dp = 40.dp,
    cornerRadius: Dp = 10.dp,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val density = LocalDensity.current
    val swatch = remember(packageName) { InstalledAppIconCache.monogramSwatchFor(packageName) }
    val monogram = remember(label, packageName) {
        InstalledAppIconCache.resolveAppMonogramChar(label = label, packageName = packageName)
    }
    val shape = RoundedCornerShape(cornerRadius)
    val bgColor = if (colors.isDark) swatch.darkBackground else swatch.lightBackground
    val inkColor = if (colors.isDark) swatch.darkInk else swatch.lightInk
    val glyphFontSizeSp = remember(size, density.fontScale) {
        val ratio = if (size <= 22.dp) 0.54f else 0.44f
        val safeScale = density.fontScale.coerceAtLeast(1f)
        ((size.value * ratio) / safeScale).coerceIn(8.5f, 20f).sp
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, colors.hairlineRim, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = monogram,
            color = inkColor,
            fontSize = glyphFontSizeSp,
            lineHeight = glyphFontSizeSp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.SansSerif,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Displays a cached real Android application icon with calm loading placeholder and botanical
 * monogram fallback.
 */
@Composable
fun InstalledAppIcon(
    packageName: String,
    label: String? = null,
    size: Dp = 40.dp,
    cornerRadius: Dp = 10.dp,
    modifier: Modifier = Modifier,
    cache: InstalledAppIconCache = InstalledAppIconCache.default,
) {
    val colors = BotanicalTheme.colors
    val iconState by rememberInstalledAppIconState(packageName = packageName, cache = cache)
    val shape = RoundedCornerShape(cornerRadius)

    when (val state = iconState) {
        is AppIconLoadState.Loaded -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(colors.frostedCard)
                    .border(1.dp, colors.hairlineRim, shape),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = state.bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        AppIconLoadState.Loading -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairlineRim, shape),
            )
        }
        AppIconLoadState.Fallback -> {
            AppIconMonogramBadge(
                packageName = packageName,
                label = label,
                size = size,
                cornerRadius = cornerRadius,
                modifier = modifier,
            )
        }
    }
}
