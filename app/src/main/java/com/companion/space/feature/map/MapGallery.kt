package com.companion.space.feature.map

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.companion.space.core.media.AppearanceImage
import com.companion.space.feature.map.CompanionAndroidBridgeHelper.DecodedPostcard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/** Validate a bounded thumbnail, but publish the original bytes unchanged. */
internal object MapGallery {
    private val pngHeader = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private val pngEnd = byteArrayOf(0, 0, 0, 0, 73, 69, 78, 68, -82, 66, 96, -126)

    fun verify(bytes: ByteArray): DecodedPostcard? {
        if (bytes.size !in 12..CompanionAndroidBridgeHelper.MAX_IMAGE_DOWNLOAD_BYTES.toInt()) return null
        // Some Android decoders accept partial streams. Require a complete container too.
        val (mime, extension) = when {
            pngHeader.indices.all { bytes[it] == pngHeader[it] } &&
                pngEnd.indices.all { bytes[bytes.size - pngEnd.size + it] == pngEnd[it] } -> "image/png" to "png"
            bytes[0] == (-1).toByte() && bytes[1] == (-40).toByte() &&
                bytes[bytes.lastIndex - 1] == (-1).toByte() && bytes.last() == (-39).toByte() -> "image/jpeg" to "jpg"
            bytes.decodeToString(0, 6) in setOf("GIF87a", "GIF89a") && bytes.last() == 59.toByte() -> "image/gif" to "gif"
            bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP" &&
                (0..3).sumOf { (bytes[4 + it].toInt() and 255) shl (it * 8) } == bytes.size - 8 -> "image/webp" to "webp"
            else -> return null
        }
        val thumbnail = AppearanceImage.decode(bytes, maxEdge = 256) ?: return null
        thumbnail.recycle()
        return DecodedPostcard(mime, extension, bytes)
    }

    suspend fun publish(context: Context, image: DecodedPostcard, name: String, current: () -> Boolean): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !current()) return null
        return storage {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, image.mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CompanionSpace")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            currentCoroutineContext().ensureActive()
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@storage null
            var published = false
            try {
                val stream = resolver.openOutputStream(uri) ?: return@storage null
                stream.use { it.write(image.bytes) }
                currentCoroutineContext().ensureActive()
                if (!current()) return@storage null
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                published = resolver.update(uri, values, null, null) == 1
                uri.takeIf { published }
            } finally {
                if (!published) runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    suspend fun save(context: Context, image: DecodedPostcard, name: String, current: () -> Boolean): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return publish(context, image, name, current)
        if (!current()) return null
        return storage {
            val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "CompanionSpace")
            if (!directory.isDirectory && !directory.mkdirs()) return@storage null
            val file = File(directory, name)
            if (!file.createNewFile()) return@storage null
            var written = false
            try {
                file.outputStream().use { it.write(image.bytes) }
                currentCoroutineContext().ensureActive()
                if (!current()) return@storage null
                written = true
            } finally {
                if (!written) file.delete()
            }
            // App-scoped directories can be excluded by the scanner. Only claim a gallery
            // entry if scanning actually returned one, while preserving the local copy.
            val scanned = storage {
                withTimeoutOrNull(5_000) {
                    suspendCancellableCoroutine<Uri?> { result ->
                        MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(image.mimeType)) { _, uri ->
                            if (result.isActive) result.resume(uri)
                        }
                    }
                }
            }
            scanned ?: Uri.fromFile(file)
        }
    }

    private inline fun storage(operation: () -> Uri?): Uri? = try {
        operation()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // ContentResolver also reports provider failure as e.g. IllegalStateException.
        null
    }
}
