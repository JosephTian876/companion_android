package com.companion.space.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import okio.buffer
import okio.source
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/** Use one bounded snapshot for both dimension checks and decoding, including mutable content URIs. */
internal object AppearanceImage {
    const val MAX_AVATAR_BYTES = 5 * 1024 * 1024
    private const val MAX_PHOTO_BYTES = 24 * 1024 * 1024
    private const val MAX_SOURCE_PIXELS = 144_000_000L

    fun read(file: File, maxEdge: Int): Bitmap? = runCatching {
        if (file.length() !in 1..MAX_PHOTO_BYTES.toLong()) return null
        read(file.inputStream(), maxEdge)
    }.getOrNull()

    fun read(input: InputStream, maxEdge: Int, limit: Int = MAX_PHOTO_BYTES): Bitmap? =
        input.source().buffer().use { source ->
            if (source.request(limit + 1L)) null else decode(source.readByteArray(), maxEdge)
        }

    fun decode(bytes: ByteArray, maxEdge: Int): Bitmap? {
        if (bytes.size !in 1..MAX_PHOTO_BYTES || maxEdge < 1) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val edge = maxOf(opts.outWidth, opts.outHeight)
        if (opts.outWidth <= 0 || opts.outHeight <= 0 || opts.outWidth.toLong() * opts.outHeight > MAX_SOURCE_PIXELS) {
            return null
        }
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        while (edge / opts.inSampleSize > maxEdge) opts.inSampleSize *= 2
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val orientation = resolveExifOrientation(bytes)
        return applyExifOrientation(raw, orientation)
    }

    /**
     * Reads JPEG/WebP/HEIF EXIF orientation safely from raw bytes, returning
     * [ExifInterface.ORIENTATION_NORMAL] when absent or unsupported.
     */
    internal fun resolveExifOrientation(bytes: ByteArray): Int = runCatching {
        ByteArrayInputStream(bytes).use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    /**
     * Builds the pixel-space transform matrix for any standard EXIF orientation tag,
     * or returns `null` when no rotation/mirroring is required.
     */
    internal fun exifTransformMatrix(orientation: Int): Matrix? = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { postRotate(90f) }
        ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { postRotate(180f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { postRotate(270f) }
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { postScale(1f, -1f) }
        ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply {
            postRotate(90f)
            postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply {
            postRotate(270f)
            postScale(-1f, 1f)
        }
        else -> null
    }

    /**
     * Applies EXIF rotation/mirroring and recycles the intermediate [bitmap] if a new
     * oriented bitmap instance is allocated.
     */
    internal fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = exifTransformMatrix(orientation) ?: return bitmap
        val oriented = runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrNull() ?: return bitmap
        if (oriented !== bitmap) {
            bitmap.recycle()
        }
        return oriented
    }

    /** The caller publishes this path only after the new file has closed and decoded successfully. */
    fun writeVerified(directory: File, fileName: String, image: Bitmap): File {
        check(directory.isDirectory || directory.mkdirs())
        val output = File.createTempFile(fileName.substringBeforeLast('.') + "_", "." + fileName.substringAfterLast('.'), directory)
        var complete = false
        try {
            val format = if (output.extension == "jpg") Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
            FileOutputStream(output).use {
                check(image.compress(format, 88, it))
                it.fd.sync()
            }
            val verified = checkNotNull(read(output, maxOf(image.width, image.height)))
            complete = verified.width == image.width && verified.height == image.height
            verified.recycle()
            check(complete)
            return output
        } finally {
            if (!complete) output.delete()
        }
    }
}
