package com.companion.space.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okio.buffer
import okio.source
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
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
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
