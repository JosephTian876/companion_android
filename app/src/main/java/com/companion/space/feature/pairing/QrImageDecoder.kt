package com.companion.space.feature.pairing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.net.Uri
import androidx.camera.core.ImageProxy
import com.companion.space.core.model.ParsedQrPairingUri
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Classification result for QR payloads scanned from camera or gallery.
 */
sealed interface QrScanClassification {
    data object EmptyImage : QrScanClassification
    data class UnsupportedQr(val rawText: String, val userMessage: String) : QrScanClassification
    data class ValidPairingQr(val parsed: ParsedQrPairingUri) : QrScanClassification
}

/**
 * Pure-Kotlin / ZXing multi-pass QR decoder supporting both live CameraX YUV frames
 * and gallery screenshots/photos (including dark-mode inverted QRs and tall phone screenshots).
 */
object QrImageDecoder {

    const val MSG_NO_QR_IN_IMAGE = "未在这张图片中识别到二维码，请换一张清晰的配对截图重试"
    const val MSG_NOT_COMPANION_QR = "这不是陪伴空间的配对二维码，请扫描电脑端「手机端连接」页面生成的二维码"

    private const val MAX_BITMAP_EDGE_PX = 1600

    fun createQrReader(): MultiFormatReader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.ALSO_INVERTED to true,
                DecodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
    }

    fun classifyScanPayload(
        rawText: String?,
        parser: (String) -> ParsedQrPairingUri?,
    ): QrScanClassification {
        val clean = rawText?.trim().orEmpty()
        if (clean.isEmpty()) return QrScanClassification.EmptyImage
        val parsed = parser(clean)
        return if (parsed != null) {
            QrScanClassification.ValidPairingQr(parsed)
        } else {
            QrScanClassification.UnsupportedQr(
                rawText = clean,
                userMessage = MSG_NOT_COMPANION_QR,
            )
        }
    }

    /**
     * Decodes a QR code from a live CameraX [ImageProxy] YUV frame using multi-pass binarizers.
     */
    fun decodeFromImageProxy(
        reader: MultiFormatReader,
        image: ImageProxy,
    ): String? {
        if (image.format != ImageFormat.YUV_420_888 &&
            image.format != ImageFormat.YUV_422_888 &&
            image.format != ImageFormat.YUV_444_888
        ) {
            return null
        }
        return runCatching {
            val yPlane = image.planes[0]
            val buffer = yPlane.buffer
            val rowStride = yPlane.rowStride
            val width = image.width
            val height = image.height
            val yBytes = ByteArray(width * height)
            if (rowStride == width) {
                buffer.get(yBytes, 0, yBytes.size.coerceAtMost(buffer.remaining()))
            } else {
                val rowBuf = ByteArray(rowStride)
                for (row in 0 until height) {
                    val toRead = if (row == height - 1) {
                        minOf(rowStride, buffer.remaining())
                    } else {
                        rowStride
                    }
                    if (toRead <= 0) break
                    buffer.get(rowBuf, 0, toRead)
                    System.arraycopy(rowBuf, 0, yBytes, row * width, minOf(width, toRead))
                }
            }
            val source = PlanarYUVLuminanceSource(
                yBytes,
                width,
                height,
                0,
                0,
                width,
                height,
                false,
            )
            decodeLuminanceSource(reader, source)
        }.getOrNull()
    }

    /**
     * Decodes a QR code from an image [Uri] selected from the system photo picker on [Dispatchers.IO].
     * Downsamples oversized images cleanly and retries centered/subregion crops for full phone screenshots.
     */
    suspend fun decodeFromUri(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        val bitmap = runCatching { decodeDownsampledBitmap(context, uri) }.getOrNull() ?: return@withContext null
        try {
            decodeFromBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun decodeFromBitmap(bitmap: Bitmap): String? {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        decodeFromPixels(pixels, w, h)?.let { return it }

        // Retry centered / upper / lower crops for dense desktop/mobile screenshots
        val cropSize = minOf(w, h)
        if (maxOf(w, h) > (cropSize * 1.15f).toInt() && cropSize >= 120) {
            val regions = if (h > w) {
                listOf(
                    Triple(0, (h - cropSize) / 2, cropSize),
                    Triple(0, (h * 0.12f).toInt().coerceAtMost(h - cropSize), cropSize),
                    Triple(0, (h - cropSize - (h * 0.12f).toInt()).coerceAtLeast(0), cropSize),
                )
            } else {
                listOf(
                    Triple((w - cropSize) / 2, 0, cropSize),
                    Triple(0, 0, cropSize),
                    Triple(w - cropSize, 0, cropSize),
                )
            }
            for ((left, top, size) in regions) {
                val subPixels = IntArray(size * size)
                bitmap.getPixels(subPixels, 0, size, left, top, size, size)
                decodeFromPixels(subPixels, size, size)?.let { return it }
            }
        }
        return null
    }

    /**
     * Pure JVM-testable pixel array QR decoder trying hybrid, global histogram, and inverted passes.
     */
    fun decodeFromPixels(pixels: IntArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val reader = createQrReader()
        val source = RGBLuminanceSource(width, height, pixels)
        return decodeLuminanceSource(reader, source)
    }

    private fun decodeLuminanceSource(
        reader: MultiFormatReader,
        source: LuminanceSource,
    ): String? {
        val candidates = listOf(
            BinaryBitmap(HybridBinarizer(source)),
            BinaryBitmap(GlobalHistogramBinarizer(source)),
            BinaryBitmap(HybridBinarizer(source.invert())),
            BinaryBitmap(GlobalHistogramBinarizer(source.invert())),
        )
        for (bitmap in candidates) {
            val decoded = runCatching { reader.decodeWithState(bitmap).text }
                .getOrNull()
                ?.trim()
            reader.reset()
            if (!decoded.isNullOrBlank()) {
                return decoded
            }
        }
        return null
    }

    private fun decodeDownsampledBitmap(context: Context, uri: Uri): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val firstPass = context.contentResolver.openInputStream(uri) ?: return null
        firstPass.use { BitmapFactory.decodeStream(it, null, boundsOpts) }

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        var longest = max(rawW, rawH)
        while (longest / sampleSize > MAX_BITMAP_EDGE_PX) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }
}
