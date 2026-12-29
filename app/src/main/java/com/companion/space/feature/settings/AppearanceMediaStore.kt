package com.companion.space.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.companion.space.core.media.AppearanceImage
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.withDefaultAppearance
import com.companion.space.data.repository.PrivacySettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

internal fun LocalMediaCropTarget.path(settings: PrivacySettings) = when (this) {
    LocalMediaCropTarget.AVATAR -> settings.customAvatarPath
    LocalMediaCropTarget.DAY_WALLPAPER -> settings.dayWallpaperPath
    LocalMediaCropTarget.NIGHT_WALLPAPER -> settings.nightWallpaperPath
}

internal data class CropGestureResult(
    val zoom: Float,
    val offset: Offset,
)

/**
 * Pure math engine for full-screen crop gestures:
 * - Centroid-anchored pinch zoom (`1.0x..5.0x`) keeping the pixel under the two-finger midpoint locked.
 * - Asymptotic rubber-band overscroll during active drags so 1:1 images at `1.0x` still feel responsive.
 * - Adaptive icon visible safe-zone ratio (`72dp / 108dp = 2/3`).
 */
internal object CropTransformMath {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 5f
    const val DOUBLE_TAP_ZOOM = 2.5f
    const val OVERSCROLL_RATIO = 0.20f
    const val OVERSCROLL_DAMPING = 0.32f
    const val ADAPTIVE_ICON_SAFE_ZONE_RATIO = 72f / 108f

    fun isFiniteOffset(offset: Offset): Boolean =
        offset != Offset.Unspecified && offset.x.isFinite() && offset.y.isFinite()

    fun sanitizeOffset(offset: Offset, fallback: Offset = Offset.Zero): Offset =
        if (isFiniteOffset(offset)) offset else fallback

    fun applyPinchAndPan(
        currentZoom: Float,
        currentOffset: Offset,
        zoomChange: Float,
        panChange: Offset,
        centroid: Offset,
        cropCenter: Offset,
        minZoom: Float = MIN_ZOOM,
        maxZoom: Float = MAX_ZOOM,
    ): CropGestureResult {
        val safeCurrentZoom = if (currentZoom.isFinite()) currentZoom.coerceIn(minZoom, maxZoom) else minZoom
        val safeCurrentOffset = sanitizeOffset(currentOffset)
        val safeZoomChange = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
        val safePan = sanitizeOffset(panChange)
        val nextZoom = (safeCurrentZoom * safeZoomChange).coerceIn(minZoom, maxZoom)
        val scaleFactor = nextZoom / safeCurrentZoom
        val pivot = if (isFiniteOffset(centroid) && isFiniteOffset(cropCenter)) {
            centroid - cropCenter
        } else {
            Offset.Zero
        }
        val rawNext = (safeCurrentOffset - pivot) * scaleFactor + pivot + safePan
        return CropGestureResult(
            zoom = nextZoom,
            offset = sanitizeOffset(rawNext, fallback = safeCurrentOffset),
        )
    }

    fun applyRubberBand(
        rawOffset: Offset,
        maxOffset: Offset,
        maxOverscroll: Float,
    ): Offset = Offset(
        x = rubberBandAxis(rawOffset.x, maxOffset.x, maxOverscroll),
        y = rubberBandAxis(rawOffset.y, maxOffset.y, maxOverscroll),
    )

    private fun rubberBandAxis(value: Float, limit: Float, maxOverscroll: Float): Float {
        if (!value.isFinite()) return 0f
        val safeLimit = if (limit.isFinite()) limit.coerceAtLeast(0f) else 0f
        if (value in -safeLimit..safeLimit) return value
        val sign = if (value >= 0f) 1f else -1f
        val safeOverscroll = if (maxOverscroll.isFinite()) maxOverscroll else 0f
        if (safeOverscroll <= 0f) return sign * safeLimit
        val excess = abs(value) - safeLimit
        val damped = safeOverscroll * (1f - 1f / (1f + (excess * OVERSCROLL_DAMPING) / safeOverscroll))
        return sign * (safeLimit + damped)
    }
}

internal data class CropFrame(
    val image: Bitmap,
    val zoom: Float,
    val offset: Offset,
    val preview: IntSize,
    val rotationQuarterTurns: Int = 0,
) {
    fun normalizedQuarterTurns(): Int = ((rotationQuarterTurns % 4) + 4) % 4

    fun effectiveWidth(): Float =
        if (normalizedQuarterTurns() % 2 == 1) image.height.toFloat() else image.width.toFloat()

    fun effectiveHeight(): Float =
        if (normalizedQuarterTurns() % 2 == 1) image.width.toFloat() else image.height.toFloat()

    fun maxPanOffset(): Offset {
        if (preview.width <= 0 || preview.height <= 0) return Offset.Zero
        val clampedZoom = zoom.coerceIn(CropTransformMath.MIN_ZOOM, CropTransformMath.MAX_ZOOM)
        val effW = effectiveWidth().coerceAtLeast(1f)
        val effH = effectiveHeight().coerceAtLeast(1f)
        val scale = maxOf(preview.width.toFloat() / effW, preview.height.toFloat() / effH) * clampedZoom
        val x = ((effW * scale - preview.width) / 2f).coerceAtLeast(0f)
        val y = ((effH * scale - preview.height) / 2f).coerceAtLeast(0f)
        return Offset(x, y)
    }

    fun boundedOffset(): Offset {
        val max = maxPanOffset()
        val safeX = if (offset.x.isFinite()) offset.x.coerceIn(-max.x, max.x) else 0f
        val safeY = if (offset.y.isFinite()) offset.y.coerceIn(-max.y, max.y) else 0f
        return Offset(safeX, safeY)
    }

    fun dampedOffset(rawOffset: Offset): Offset {
        val max = maxPanOffset()
        val maxOverscroll = minOf(preview.width, preview.height) * CropTransformMath.OVERSCROLL_RATIO
        return CropTransformMath.applyRubberBand(CropTransformMath.sanitizeOffset(rawOffset), max, maxOverscroll)
    }

    /**
     * Builds the exact bitmap-to-output [Matrix] shared by both the live Compose canvas preview
     * and final high-resolution bitmap export, guaranteeing pixel-exact WYSIWYG parity.
     */
    fun buildMatrix(
        outputWidth: Int,
        outputHeight: Int,
        useRawOffset: Boolean = false,
    ): Matrix {
        val clampedZoom = if (zoom.isFinite()) {
            zoom.coerceIn(CropTransformMath.MIN_ZOOM, CropTransformMath.MAX_ZOOM)
        } else {
            CropTransformMath.MIN_ZOOM
        }
        val turns = normalizedQuarterTurns()
        val effW = effectiveWidth().coerceAtLeast(1f)
        val effH = effectiveHeight().coerceAtLeast(1f)
        val outScale = maxOf(outputWidth.toFloat() / effW, outputHeight.toFloat() / effH) * clampedZoom
        val pan = if (useRawOffset) CropTransformMath.sanitizeOffset(offset) else boundedOffset()
        val panScaleX = if (preview.width > 0) outputWidth.toFloat() / preview.width else 1f
        val panScaleY = if (preview.height > 0) outputHeight.toFloat() / preview.height else 1f
        return Matrix().apply {
            postTranslate(-image.width / 2f, -image.height / 2f)
            if (turns != 0) postRotate(turns * 90f)
            postScale(outScale, outScale)
            postTranslate(
                outputWidth / 2f + pan.x * panScaleX,
                outputHeight / 2f + pan.y * panScaleY,
            )
        }
    }

    fun renderBitmap(outputWidth: Int, outputHeight: Int): Bitmap {
        require(
            preview.width > 0 &&
                preview.height > 0 &&
                outputWidth > 0 &&
                outputHeight > 0 &&
                zoom in CropTransformMath.MIN_ZOOM..CropTransformMath.MAX_ZOOM,
        )
        val rendered = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        val matrix = buildMatrix(outputWidth, outputHeight, useRawOffset = false)
        Canvas(rendered).drawBitmap(
            image,
            matrix,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        return rendered
    }

    fun save(directory: File, target: LocalMediaCropTarget): File {
        val rendered = renderBitmap(target.outputWidth, target.outputHeight)
        return try {
            AppearanceImage.writeVerified(directory, target.fileName, rendered)
        } finally {
            rendered.recycle()
        }
    }
}

internal data class AppearanceChange(val cleanupPending: Boolean, val widgetPending: Boolean)

internal class AppearanceConflict : IllegalStateException()

internal class AppearanceMediaStore(
    private val directory: File,
    private val settings: PrivacySettingsRepository,
    private val refreshWidget: suspend (PrivacySettings) -> Boolean,
) {
    suspend fun replace(target: LocalMediaCropTarget, expected: String, crop: CropFrame?) = edit(
        prepare = { crop?.save(directory, target) },
        refreshAvatar = target == LocalMediaCropTarget.AVATAR,
    ) { current, path ->
        if (target.path(current) != expected) throw AppearanceConflict()
        when (target) {
            LocalMediaCropTarget.AVATAR -> current.copy(customAvatarPath = path)
            LocalMediaCropTarget.DAY_WALLPAPER -> current.copy(dayWallpaperPath = path)
            LocalMediaCropTarget.NIGHT_WALLPAPER -> current.copy(nightWallpaperPath = path)
        }
    }

    suspend fun reset(expected: PrivacySettings) = edit(prepare = { null }, refreshAvatar = true) { current, _ ->
        if (LocalMediaCropTarget.entries.any { it.path(current) != it.path(expected) }) throw AppearanceConflict()
        current.withDefaultAppearance()
    }

    private suspend fun edit(
        prepare: () -> File?,
        refreshAvatar: Boolean,
        transform: (PrivacySettings, String) -> PrivacySettings,
    ): AppearanceChange = withContext(Dispatchers.IO) {
        if (!writer.tryLock()) throw AppearanceConflict()
        var pending: File? = null
        try {
            pending = prepare()
            currentCoroutineContext().ensureActive()
            // A cancellation between the durable write and the cleanup must never remove the new image.
            withContext(NonCancellable) {
                lateinit var before: PrivacySettings
                lateinit var after: PrivacySettings
                settings.update { current ->
                    before = current
                    transform(current, pending?.absolutePath.orEmpty()).also { after = it }
                }
                pending = null
                val refreshed = !refreshAvatar || runCatching { refreshWidget(after) }.getOrDefault(false)
                val unused = LocalMediaCropTarget.entries.map { it.path(before) }.toSet() -
                    LocalMediaCropTarget.entries.map { it.path(after) }.toSet()
                val removed = unused.map { release(it) }.all { it }
                AppearanceChange(cleanupPending = !removed, widgetPending = !refreshed)
            }
        } finally {
            pending?.delete()
            writer.unlock()
        }
    }

    private fun release(path: String): Boolean = runCatching {
        if (path.isBlank()) return true
        val file = File(path.removePrefix("file://")).canonicalFile
        if (file.parentFile != directory.canonicalFile || !file.exists()) return true
        val owned = LocalMediaCropTarget.entries.any {
            file.name == it.fileName || (
                file.name.startsWith(it.fileName.substringBeforeLast('.') + "_") &&
                    file.extension == it.fileName.substringAfterLast('.')
                )
        }
        !owned || (file.isFile && file.delete())
    }.getOrDefault(false)

    private companion object {
        val writer = Mutex()
    }
}
