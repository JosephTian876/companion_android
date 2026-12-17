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

internal fun LocalMediaCropTarget.path(settings: PrivacySettings) = when (this) {
    LocalMediaCropTarget.AVATAR -> settings.customAvatarPath
    LocalMediaCropTarget.DAY_WALLPAPER -> settings.dayWallpaperPath
    LocalMediaCropTarget.NIGHT_WALLPAPER -> settings.nightWallpaperPath
}

internal data class CropFrame(
    val image: Bitmap,
    val zoom: Float,
    val offset: Offset,
    val preview: IntSize,
) {
    fun boundedOffset(): Offset {
        val scale = maxOf(preview.width.toFloat() / image.width, preview.height.toFloat() / image.height) * zoom
        val x = ((image.width * scale - preview.width) / 2).coerceAtLeast(0f)
        val y = ((image.height * scale - preview.height) / 2).coerceAtLeast(0f)
        return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
    }

    fun save(directory: File, target: LocalMediaCropTarget): File {
        require(preview.width > 0 && preview.height > 0 && zoom in 1f..3.5f)
        val width = target.outputWidth
        val height = target.outputHeight
        val scale = maxOf(width.toFloat() / image.width, height.toFloat() / image.height) * zoom
        val pan = boundedOffset()
        val matrix = Matrix().apply {
            postTranslate(-image.width / 2f, -image.height / 2f)
            postScale(scale, scale)
            postTranslate(width / 2f + pan.x * width / preview.width, height / 2f + pan.y * height / preview.height)
        }
        val rendered = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            Canvas(rendered).drawBitmap(image, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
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
