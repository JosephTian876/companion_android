package com.companion.space.core.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.room.withTransaction
import com.companion.space.BuildConfig
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.database.CapsulePagesDao
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.GameStatsEntity
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.database.SavedPlaceDao
import com.companion.space.core.database.SavedPlaceEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure Kotlin + `javax.crypto` AEAD envelope codec for encrypted `.cspace` Time Capsule backups.
 *
 * Supports BOTH:
 * 1. **`.cspace v2` Streaming Chunked AEAD** (`"CSPACE2\0"` magic):
 *    - 8 bytes ASCII magic: `"CSPACE2\u0000"`
 *    - 1 byte format version: `2`
 *    - 4 bytes big-endian PBKDF2 iteration count (default `120_000`)
 *    - 4 bytes big-endian plaintext chunk size (default `65_536` = 64 KiB)
 *    - 1 byte salt length (`16`) + salt bytes
 *    - 1 byte nonce prefix length (`8`) + nonce prefix bytes
 *    - Sequence of authenticated 64 KiB AES-256-GCM chunks:
 *      `[4B ciphertextLen][1B flags (0=chunk, 1=final)][ciphertext + 16B GCM tag]`
 *      with unique 12B IV = `noncePrefix || uint32(chunkIndex)` and per-chunk AAD =
 *      `headerBytes || int64(chunkIndex) || flags` (prevents tampering, reordering, and truncation!).
 *    - Constant ~128 KiB streaming memory footprint even for 100+ MiB media backups.
 * 2. **`.cspace v1` Legacy Envelope** (`"CSPACE01"` magic):
 *    - 100% preserved for backwards-compatible decryption of existing v1 backups.
 */
object TimeCapsuleCrypto {
    internal val MAGIC_V1 = "CSPACE01".toByteArray(StandardCharsets.US_ASCII)
    internal val MAGIC_V2 = byteArrayOf(
        'C'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte(), 'A'.code.toByte(),
        'C'.code.toByte(), 'E'.code.toByte(), '2'.code.toByte(), 0,
    )
    const val FORMAT_VERSION: Int = 1
    const val FORMAT_VERSION_V2: Int = 2
    const val DEFAULT_PBKDF2_ITERATIONS: Int = 120_000
    const val DEFAULT_CHUNK_SIZE_BYTES: Int = 64 * 1024
    const val MIN_PASSPHRASE_LENGTH: Int = 4
    private const val SALT_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private const val V2_NONCE_PREFIX_BYTES = 8
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = 16
    private const val AES_KEY_BITS = 256
    private const val FLAG_INTERMEDIATE: Byte = 0
    private const val FLAG_FINAL: Byte = 1
    private const val MAX_V1_ARCHIVE_BYTES = 48 * 1024 * 1024
    private const val MAX_V1_DECOMPRESSED_BYTES = 64 * 1024 * 1024
    private const val MIN_CHUNK_SIZE_BYTES = 4 * 1024
    private const val MAX_CHUNK_SIZE_BYTES = 1024 * 1024

    private val secureRandom = SecureRandom()

    // -------------------------------------------------------------------------
    // v1 Legacy One-Shot Codec (preserved 100% for backwards compatibility)
    // -------------------------------------------------------------------------

    fun encrypt(
        plainJsonBytes: ByteArray,
        passphrase: String,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
    ): ByteArray {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }
        require(iterations in 10_000..1_000_000) {
            "PBKDF2 iterations out of safe bounds"
        }
        val compressed = gzipCompress(plainJsonBytes)
        val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
        val iv = ByteArray(GCM_IV_BYTES).also(secureRandom::nextBytes)
        val keyBytes = deriveAesKey(passphrase, salt, iterations)
        val header = buildV1HeaderBytes(iterations = iterations, salt = salt, iv = iv)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(header)
        val ciphertext = cipher.doFinal(compressed)
        keyBytes.fill(0)

        return ByteArray(header.size + ciphertext.size).apply {
            System.arraycopy(header, 0, this, 0, header.size)
            System.arraycopy(ciphertext, 0, this, header.size, ciphertext.size)
        }
    }

    fun decrypt(
        archiveBytes: ByteArray,
        passphrase: String,
    ): ByteArray {
        if (archiveBytes.size > MAX_V1_ARCHIVE_BYTES) {
            throw TimeCapsuleFormatException("备份文件过大，已取消读取")
        }
        if (archiveBytes.size < MAGIC_V1.size + 1 + 4 + 1 + 1 + GCM_TAG_BYTES) {
            throw TimeCapsuleFormatException("不是有效的 .cspace 时光胶囊备份文件")
        }
        val din = DataInputStream(ByteArrayInputStream(archiveBytes))
        val magic = ByteArray(MAGIC_V1.size)
        din.readFully(magic)
        if (!magic.contentEquals(MAGIC_V1)) {
            throw TimeCapsuleFormatException("文件格式不匹配，请选择有效的 .cspace 备份文件")
        }
        val version = din.readUnsignedByte()
        if (version != FORMAT_VERSION) {
            throw TimeCapsuleFormatException("暂不支持的备份版本（v$version）")
        }
        val iterations = din.readInt()
        if (iterations !in 10_000..1_000_000) {
            throw TimeCapsuleFormatException("备份文件头部参数异常")
        }
        val saltLen = din.readUnsignedByte()
        if (saltLen !in 8..64) {
            throw TimeCapsuleFormatException("备份文件盐值异常")
        }
        val salt = ByteArray(saltLen).also(din::readFully)
        val ivLen = din.readUnsignedByte()
        if (ivLen !in 12..16) {
            throw TimeCapsuleFormatException("备份文件加密向量异常")
        }
        val iv = ByteArray(ivLen).also(din::readFully)
        val headerLen = MAGIC_V1.size + 1 + 4 + 1 + saltLen + 1 + ivLen
        if (archiveBytes.size <= headerLen + GCM_TAG_BYTES) {
            throw TimeCapsuleFormatException("备份文件数据不完整")
        }
        val header = archiveBytes.copyOfRange(0, headerLen)
        val ciphertext = archiveBytes.copyOfRange(headerLen, archiveBytes.size)
        val keyBytes = deriveAesKey(passphrase, salt, iterations)

        val compressed = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (e: GeneralSecurityException) {
            throw TimeCapsulePassphraseException("口令错误或备份文件已被篡改，请核对口令后重试", e)
        } finally {
            keyBytes.fill(0)
        }
        return gzipDecompressBounded(compressed, MAX_V1_DECOMPRESSED_BYTES)
    }

    // -------------------------------------------------------------------------
    // v2 Streaming Chunked AES-256-GCM Codec (64 KiB chunks, constant RAM)
    // -------------------------------------------------------------------------

    fun openV2EncryptingStream(
        downstream: OutputStream,
        passphrase: String,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
    ): ChunkedAesGcmOutputStream {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }
        require(iterations in 10_000..1_000_000) {
            "PBKDF2 iterations out of safe bounds"
        }
        require(chunkSizeBytes in MIN_CHUNK_SIZE_BYTES..MAX_CHUNK_SIZE_BYTES) {
            "Chunk size out of bounds"
        }
        val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
        val noncePrefix = ByteArray(V2_NONCE_PREFIX_BYTES).also(secureRandom::nextBytes)
        val keyBytes = deriveAesKey(passphrase, salt, iterations)
        val header = buildV2HeaderBytes(
            iterations = iterations,
            chunkSizeBytes = chunkSizeBytes,
            salt = salt,
            noncePrefix = noncePrefix,
        )
        downstream.write(header)
        return ChunkedAesGcmOutputStream(
            downstream = downstream,
            headerBytes = header,
            keyBytes = keyBytes,
            noncePrefix = noncePrefix,
            chunkSizeBytes = chunkSizeBytes,
        )
    }

    fun openV2DecryptingStream(
        upstream: InputStream,
        passphrase: String,
    ): ChunkedAesGcmInputStream {
        val din = DataInputStream(upstream)
        val magic = ByteArray(MAGIC_V2.size)
        try {
            din.readFully(magic)
        } catch (e: EOFException) {
            throw TimeCapsuleFormatException("不是有效的 .cspace 时光胶囊备份文件", e)
        }
        if (!magic.contentEquals(MAGIC_V2)) {
            throw TimeCapsuleFormatException("文件格式不匹配，请选择有效的 .cspace 备份文件")
        }
        val version = try {
            din.readUnsignedByte()
        } catch (e: EOFException) {
            throw TimeCapsuleFormatException("备份文件头部不完整", e)
        }
        if (version != FORMAT_VERSION_V2) {
            throw TimeCapsuleFormatException("暂不支持的备份版本（v$version）")
        }
        val iterations = din.readInt()
        if (iterations !in 10_000..1_000_000) {
            throw TimeCapsuleFormatException("备份文件头部参数异常")
        }
        val chunkSizeBytes = din.readInt()
        if (chunkSizeBytes !in MIN_CHUNK_SIZE_BYTES..MAX_CHUNK_SIZE_BYTES) {
            throw TimeCapsuleFormatException("备份文件分块大小异常")
        }
        val saltLen = din.readUnsignedByte()
        if (saltLen !in 8..64) {
            throw TimeCapsuleFormatException("备份文件盐值异常")
        }
        val salt = ByteArray(saltLen).also(din::readFully)
        val noncePrefixLen = din.readUnsignedByte()
        if (noncePrefixLen != V2_NONCE_PREFIX_BYTES) {
            throw TimeCapsuleFormatException("备份文件加密向量前缀异常")
        }
        val noncePrefix = ByteArray(noncePrefixLen).also(din::readFully)
        val header = buildV2HeaderBytes(
            iterations = iterations,
            chunkSizeBytes = chunkSizeBytes,
            salt = salt,
            noncePrefix = noncePrefix,
        )
        val keyBytes = deriveAesKey(passphrase, salt, iterations)
        return ChunkedAesGcmInputStream(
            upstream = din,
            headerBytes = header,
            keyBytes = keyBytes,
            noncePrefix = noncePrefix,
            chunkSizeBytes = chunkSizeBytes,
        )
    }

    class ChunkedAesGcmOutputStream internal constructor(
        private val downstream: OutputStream,
        private val headerBytes: ByteArray,
        private val keyBytes: ByteArray,
        private val noncePrefix: ByteArray,
        private val chunkSizeBytes: Int,
    ) : OutputStream() {
        private val keySpec = SecretKeySpec(keyBytes, "AES")
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private val plainBuf = ByteArray(chunkSizeBytes)
        private var bufPos = 0
        private var chunkIndex = 0L
        private var finished = false
        var totalWireBytesWritten: Long = headerBytes.size.toLong()
            private set

        override fun write(b: Int) {
            ensureOpen()
            plainBuf[bufPos++] = b.toByte()
            if (bufPos >= chunkSizeBytes) {
                flushChunk(isFinal = false)
            }
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            ensureOpen()
            var offset = off
            var remaining = len
            while (remaining > 0) {
                val space = chunkSizeBytes - bufPos
                val toCopy = minOf(space, remaining)
                System.arraycopy(b, offset, plainBuf, bufPos, toCopy)
                bufPos += toCopy
                offset += toCopy
                remaining -= toCopy
                if (bufPos >= chunkSizeBytes) {
                    flushChunk(isFinal = false)
                }
            }
        }

        fun finish() {
            if (finished) return
            finished = true
            try {
                flushChunk(isFinal = true)
                downstream.flush()
            } finally {
                plainBuf.fill(0)
                keyBytes.fill(0)
            }
        }

        override fun close() {
            finish()
        }

        private fun ensureOpen() {
            if (finished) throw IOException("Stream already finished")
        }

        private fun flushChunk(isFinal: Boolean) {
            val flag = if (isFinal) FLAG_FINAL else FLAG_INTERMEDIATE
            val iv = buildChunkIv(noncePrefix, chunkIndex)
            val aad = buildChunkAad(headerBytes, chunkIndex, flag)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val ciphertext = cipher.doFinal(plainBuf, 0, bufPos)

            val frameHeader = ByteBuffer.allocate(5)
                .putInt(ciphertext.size)
                .put(flag)
                .array()
            downstream.write(frameHeader)
            downstream.write(ciphertext)
            totalWireBytesWritten += 5L + ciphertext.size.toLong()
            bufPos = 0
            chunkIndex++
        }
    }

    class ChunkedAesGcmInputStream internal constructor(
        private val upstream: DataInputStream,
        private val headerBytes: ByteArray,
        private val keyBytes: ByteArray,
        private val noncePrefix: ByteArray,
        private val chunkSizeBytes: Int,
    ) : InputStream() {
        private val keySpec = SecretKeySpec(keyBytes, "AES")
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private var currentPlain: ByteArray = ByteArray(0)
        private var currentPos: Int = 0
        private var chunkIndex: Long = 0L
        private var seenFinalChunk: Boolean = false
        private var closed: Boolean = false
        var totalWireBytesRead: Long = headerBytes.size.toLong()
            private set

        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n <= 0) -1 else single[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            while (currentPos >= currentPlain.size) {
                if (seenFinalChunk) return -1
                readNextChunk()
            }
            val avail = currentPlain.size - currentPos
            val toCopy = minOf(avail, len)
            System.arraycopy(currentPlain, currentPos, b, off, toCopy)
            currentPos += toCopy
            return toCopy
        }

        /**
         * Consumes any remaining encrypted chunks through the authenticated `FLAG_FINAL` chunk so
         * truncation or trailing-chunk tampering is ALWAYS detected before committing Room rows.
         */
        fun verifyAuthenticatedEnd() {
            while (!seenFinalChunk) {
                readNextChunk()
            }
            val extra = upstream.read()
            if (extra != -1) {
                throw TimeCapsulePassphraseException("备份文件末尾存在异常数据，可能已被篡改")
            }
        }

        override fun close() {
            if (!closed) {
                closed = true
                currentPlain.fill(0)
                keyBytes.fill(0)
            }
        }

        private fun readNextChunk() {
            val lenBytes = ByteArray(4)
            var readSoFar = 0
            while (readSoFar < 4) {
                val n = upstream.read(lenBytes, readSoFar, 4 - readSoFar)
                if (n == -1) {
                    throw TimeCapsulePassphraseException("备份文件不完整或已被截断，请检查文件完整性")
                }
                readSoFar += n
            }
            val cipherLen = ByteBuffer.wrap(lenBytes).int
            val maxCipherLen = chunkSizeBytes + GCM_TAG_BYTES
            if (cipherLen < GCM_TAG_BYTES || cipherLen > maxCipherLen) {
                throw TimeCapsulePassphraseException("备份文件分块长度异常，可能已损坏或被篡改")
            }
            val flagInt = upstream.read()
            if (flagInt == -1) {
                throw TimeCapsulePassphraseException("备份文件不完整或已被截断")
            }
            val flag = flagInt.toByte()
            if (flag != FLAG_INTERMEDIATE && flag != FLAG_FINAL) {
                throw TimeCapsulePassphraseException("备份文件分块标志位异常")
            }
            val ciphertext = ByteArray(cipherLen)
            try {
                upstream.readFully(ciphertext)
            } catch (e: EOFException) {
                throw TimeCapsulePassphraseException("备份文件分块数据被截断", e)
            }
            totalWireBytesRead += 5L + cipherLen.toLong()

            val iv = buildChunkIv(noncePrefix, chunkIndex)
            val aad = buildChunkAad(headerBytes, chunkIndex, flag)
            currentPlain = try {
                cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(aad)
                cipher.doFinal(ciphertext)
            } catch (e: GeneralSecurityException) {
                throw TimeCapsulePassphraseException("口令错误或备份文件已被篡改，请核对口令后重试", e)
            }
            currentPos = 0
            chunkIndex++
            if (flag == FLAG_FINAL) {
                seenFinalChunk = true
            }
        }
    }

    private fun buildChunkIv(noncePrefix: ByteArray, chunkIndex: Long): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES)
        System.arraycopy(noncePrefix, 0, iv, 0, V2_NONCE_PREFIX_BYTES)
        iv[8] = ((chunkIndex ushr 24) and 0xFF).toByte()
        iv[9] = ((chunkIndex ushr 16) and 0xFF).toByte()
        iv[10] = ((chunkIndex ushr 8) and 0xFF).toByte()
        iv[11] = (chunkIndex and 0xFF).toByte()
        return iv
    }

    private fun buildChunkAad(headerBytes: ByteArray, chunkIndex: Long, flag: Byte): ByteArray {
        return ByteBuffer.allocate(headerBytes.size + 8 + 1)
            .put(headerBytes)
            .putLong(chunkIndex)
            .put(flag)
            .array()
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, AES_KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun buildV1HeaderBytes(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { dout ->
            dout.write(MAGIC_V1)
            dout.writeByte(FORMAT_VERSION)
            dout.writeInt(iterations)
            dout.writeByte(salt.size)
            dout.write(salt)
            dout.writeByte(iv.size)
            dout.write(iv)
        }
        return baos.toByteArray()
    }

    private fun buildV2HeaderBytes(
        iterations: Int,
        chunkSizeBytes: Int,
        salt: ByteArray,
        noncePrefix: ByteArray,
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { dout ->
            dout.write(MAGIC_V2)
            dout.writeByte(FORMAT_VERSION_V2)
            dout.writeInt(iterations)
            dout.writeInt(chunkSizeBytes)
            dout.writeByte(salt.size)
            dout.write(salt)
            dout.writeByte(noncePrefix.size)
            dout.write(noncePrefix)
        }
        return baos.toByteArray()
    }

    private fun gzipCompress(input: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz -> gz.write(input) }
        return baos.toByteArray()
    }

    private fun gzipDecompressBounded(compressed: ByteArray, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
            while (true) {
                val read = gz.read(buf)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw TimeCapsuleFormatException("备份解压体积超出安全上限")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray()
    }
}

class TimeCapsuleFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)
class TimeCapsulePassphraseException(message: String, cause: Throwable? = null) : Exception(message, cause)

@Serializable
data class TimeCapsuleManifestV2(
    val schemaVersion: Int = 2,
    val format: String = "cspace-v2",
    val exportedAtMs: Long = 0L,
    val appVersion: String = "",
    val diaryCount: Int = 0,
    val anniversaryCount: Int = 0,
    val gameStatsCount: Int = 0,
    val localBookCount: Int = 0,
    val savedPlaceCount: Int = 0,
    val momentCount: Int = 0,
    val mediaFileCount: Int = 0,
)

@Serializable
internal data class TimeCapsuleNdjsonLine(
    val kind: String,
    val diary: TimeCapsuleDiaryRecord? = null,
    val anniversary: TimeCapsuleAnniversaryRecord? = null,
    val gameStats: TimeCapsuleGameStatsRecord? = null,
    val localBook: TimeCapsuleLocalBookRecord? = null,
    val savedPlace: TimeCapsuleSavedPlaceRecord? = null,
    val moment: TimeCapsuleMomentRecord? = null,
)

@Serializable
data class TimeCapsulePayload(
    val schemaVersion: Int = 1,
    val exportedAtMs: Long = 0L,
    val appVersion: String = "",
    val diaries: List<TimeCapsuleDiaryRecord> = emptyList(),
    val anniversaries: List<TimeCapsuleAnniversaryRecord> = emptyList(),
    val gameStats: List<TimeCapsuleGameStatsRecord> = emptyList(),
    val localBooks: List<TimeCapsuleLocalBookRecord> = emptyList(),
    val savedPlaces: List<TimeCapsuleSavedPlaceRecord> = emptyList(),
    val momentHistory: List<TimeCapsuleMomentRecord> = emptyList(),
    val mediaFiles: List<TimeCapsuleMediaAttachment> = emptyList(),
)

@Serializable
data class TimeCapsuleDiaryRecord(
    val title: String,
    val content: String,
    val moodEmoji: String = "🌿",
    val authorRole: String = "",
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val tagsCsv: String = "",
    val weatherLabel: String = "",
    val locationLabel: String = "",
    val imageRef: String = "",
    val audioRef: String = "",
    val isPinned: Boolean = false,
    val isDraft: Boolean = false,
    val syncedAtMs: Long = 0L,
    val syncMomentId: String = "",
    val stableId: String = "",
    val paused: Boolean = false,
)

@Serializable
data class TimeCapsuleAnniversaryRecord(
    val title: String,
    val targetDateIso: String,
    val emoji: String = "✨",
    val note: String = "",
)

@Serializable
data class TimeCapsuleGameStatsRecord(
    val gameType: String,
    val gameTitle: String,
    val userWins: Int = 0,
    val companionWins: Int = 0,
    val draws: Int = 0,
    val lastPlayedAtMs: Long = 0L,
)

@Serializable
data class TimeCapsuleLocalBookRecord(
    val title: String,
    val fileName: String,
    val mimeType: String,
    val chapterTitle: String = "",
    val paragraphIndex: Int = 0,
    val totalParagraphs: Int = 0,
    val localFileRef: String = "",
    val syncedToServer: Boolean = false,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class TimeCapsuleSavedPlaceRecord(
    val name: String,
    val kind: String = "custom",
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float = 150f,
    val aliasesCsv: String = "",
    val parentName: String = "",
    val coordSystem: String = "wgs84",
)

@Serializable
data class TimeCapsuleMomentRecord(
    val momentId: String,
    val kind: String,
    val caption: String,
    val locationLabel: String,
    val pinnedToMap: Boolean,
    val createdAtMs: Long,
)

@Serializable
data class TimeCapsuleMediaAttachment(
    val key: String,
    val fileName: String,
    val base64Content: String,
)

data class TimeCapsuleSummary(
    val diaryCount: Int = 0,
    val anniversaryCount: Int = 0,
    val gameStatsCount: Int = 0,
    val localBookCount: Int = 0,
    val savedPlaceCount: Int = 0,
    val momentCount: Int = 0,
    val mediaFileCount: Int = 0,
    val archiveBytes: Int = 0,
    val archiveBytesLong: Long = archiveBytes.toLong(),
    val formatVersion: Int = TimeCapsuleCrypto.FORMAT_VERSION_V2,
    val pausedCount: Int = 0,
) {
    val totalRecords: Int
        get() = diaryCount + anniversaryCount + gameStatsCount + localBookCount + savedPlaceCount + momentCount

    fun toExportSuccessMessage(): String {
        val kb = (archiveBytesLong / 1024L).coerceAtLeast(1L)
        return "加密时光胶囊已导出（手记 $diaryCount · 纪念日 $anniversaryCount · 战绩 $gameStatsCount · 地点 $savedPlaceCount · 附件 $mediaFileCount，约 ${kb}KB）"
    }

    fun toRestoreSuccessMessage(): String {
        val paused = if (pausedCount > 0) "。$pausedCount 篇待发手记仅保存在本机，确认后再分享" else ""
        return "已恢复手记 $diaryCount · 纪念日 $anniversaryCount · 战绩 $gameStatsCount · 书籍 $localBookCount · 地点 $savedPlaceCount · 此刻 $momentCount · 附件 $mediaFileCount$paused"
    }
}

/**
 * Streaming Local-Only Encrypted Backup & Restore Manager (`.cspace v2` + 100% v1 compat).
 *
 * Key architectural guarantees:
 * 1. **Streaming ZIP + 64 KiB Chunked AES-256-GCM** (`CSPACE2\0`): zero Base64 bloat, zero
 *    whole-archive `ByteArray` buffering; 100 MB media exports/imports stay `<= 25 MB` peak heap.
 * 2. **Atomic Room `withTransaction` restore**: all 6 Room DAO groups commit atomically; any
 *    failure rolls back the database AND cleans up newly extracted media without touching old files.
 * 3. **Content-Addressed SHA-256 Media Deduplication**: restored files are stored as
 *    `restored_media/<sha256>.<ext>` so importing multiple backups NEVER overwrites old photos.
 * 4. Handwritten entries retain their local id across edits, sharing and restore.
 * 5. **Full `content://` URI Export**: streams Android gallery URIs via `ContentResolver`.
 * 6. **100% Backwards-Compatible v1 Reader**: seamlessly reads legacy `CSPACE01` archives.
 */
@Singleton
class TimeCapsuleBackupManager private constructor(
    private val diaryEntryDao: DiaryEntryDao,
    private val anniversaryDao: AnniversaryDao,
    private val gameStatsDao: GameStatsDao,
    private val localBookDao: LocalBookDao,
    private val savedPlaceDao: SavedPlaceDao,
    private val momentHistoryDao: MomentHistoryDao,
    private val mediaRootDir: File,
    private val appVersion: String,
    private val clockMs: () -> Long,
    private val transactionRunner: suspend (suspend () -> Unit) -> Unit,
    private val contentResolverProvider: () -> ContentResolver?,
    private val pages: CapsulePagesDao? = null,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        database: CompanionDatabase,
    ) : this(
        pages = database.capsulePagesDao(),
        diaryEntryDao = database.diaryEntryDao(),
        anniversaryDao = database.anniversaryDao(),
        gameStatsDao = database.gameStatsDao(),
        localBookDao = database.localBookDao(),
        savedPlaceDao = database.savedPlaceDao(),
        momentHistoryDao = database.momentHistoryDao(),
        mediaRootDir = context.filesDir,
        appVersion = BuildConfig.VERSION_NAME,
        clockMs = System::currentTimeMillis,
        transactionRunner = { block -> database.withTransaction { block() } },
        contentResolverProvider = { context.contentResolver },
    )

    /** Pure JVM test constructor accepting fake/in-memory DAOs and a temp media directory. */
    constructor(
        diaryEntryDao: DiaryEntryDao,
        anniversaryDao: AnniversaryDao,
        gameStatsDao: GameStatsDao,
        localBookDao: LocalBookDao,
        savedPlaceDao: SavedPlaceDao,
        momentHistoryDao: MomentHistoryDao,
        mediaRootDir: File,
        appVersion: String = "test",
        transactionRunner: suspend (suspend () -> Unit) -> Unit = { block -> block() },
        contentResolverProvider: () -> ContentResolver? = { null },
    ) : this(
        diaryEntryDao = diaryEntryDao,
        anniversaryDao = anniversaryDao,
        gameStatsDao = gameStatsDao,
        localBookDao = localBookDao,
        savedPlaceDao = savedPlaceDao,
        momentHistoryDao = momentHistoryDao,
        mediaRootDir = mediaRootDir,
        appVersion = appVersion,
        clockMs = System::currentTimeMillis,
        transactionRunner = transactionRunner,
        contentResolverProvider = contentResolverProvider,
    )

    /** Room in-memory database test constructor with REAL `database.withTransaction` atomicity. */
    constructor(
        database: CompanionDatabase,
        mediaRootDir: File,
        appVersion: String = "test",
        contentResolverProvider: () -> ContentResolver? = { null },
    ) : this(
        pages = database.capsulePagesDao(),
        diaryEntryDao = database.diaryEntryDao(),
        anniversaryDao = database.anniversaryDao(),
        gameStatsDao = database.gameStatsDao(),
        localBookDao = database.localBookDao(),
        savedPlaceDao = database.savedPlaceDao(),
        momentHistoryDao = database.momentHistoryDao(),
        mediaRootDir = mediaRootDir,
        appVersion = appVersion,
        clockMs = System::currentTimeMillis,
        transactionRunner = { block -> database.withTransaction { block() } },
        contentResolverProvider = contentResolverProvider,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private data class StagedExportMedia(
        val sha256: String,
        val extension: String,
        val entryName: String,
        val sourceFile: File,
        val deleteAfterExport: Boolean,
        val byteLength: Long,
    )

    private class RecordBudget {
        private var remaining = MAX_TOTAL_RECORD_CHARS
        private var count = 0

        fun consume(length: Int) {
            if (length > MAX_RECORD_CHARS || ++count > MAX_RECORD_COUNT || length > remaining) {
                throw TimeCapsuleFormatException("记录超过当前版本的安全容量，未改动本机资料")
            }
            remaining -= length
        }
    }

    private suspend fun <T, K> forEachPage(
        first: K,
        nextKey: (T) -> K,
        all: suspend () -> List<T>,
        page: suspend CapsulePagesDao.(K, Int) -> List<T>,
        accept: (T) -> Unit,
    ) {
        val dao = pages
        if (dao == null) {
            all().forEach(accept)
            return
        }
        var after = first
        while (true) {
            currentCoroutineContext().ensureActive()
            val rows = dao.page(after, EXPORT_PAGE_SIZE)
            rows.forEach(accept)
            if (rows.size < EXPORT_PAGE_SIZE) break
            after = nextKey(rows.last())
        }
    }

    private suspend fun scanExport(
        registerMediaRef: (String) -> String,
        writer: BufferedWriter? = null,
    ): ExportScan {
        val budget = RecordBudget()
        val digest = MessageDigest.getInstance("SHA-256")
        val counts = mutableMapOf<String, Int>()
        fun accept(record: TimeCapsuleNdjsonLine) {
            val line = json.encodeToString(record)
            budget.consume(line.length)
            digest.update(line.toByteArray(StandardCharsets.UTF_8))
            digest.update(10.toByte())
            counts[record.kind] = (counts[record.kind] ?: 0) + 1
            writer?.write(line)
            writer?.newLine()
        }
        forEachPage(Long.MIN_VALUE, { it.id }, diaryEntryDao::getAll, CapsulePagesDao::diaries) { d ->
            val row = TimeCapsuleDiaryRecord(
                title = d.title,
                content = d.content,
                moodEmoji = d.moodEmoji,
                authorRole = d.authorRole,
                createdAtMs = d.createdAtMs,
                updatedAtMs = d.updatedAtMs,
                tagsCsv = d.tagsCsv,
                weatherLabel = d.weatherLabel,
                locationLabel = d.locationLabel,
                imageRef = registerMediaRef(d.imageUri),
                audioRef = registerMediaRef(d.audioUri),
                isPinned = d.isPinned,
                isDraft = d.isDraft,
                syncedAtMs = d.syncedAtMs,
                syncMomentId = d.syncMomentId.takeIf { d.syncedAtMs > 0L && it != "pending" }.orEmpty(),
                stableId = "id:" + d.stableId,
                paused = d.syncMomentId == "pending" || d.delivery == "paused",
            )
            accept(TimeCapsuleNdjsonLine(kind = KIND_DIARY, diary = row))
        }
        forEachPage(Long.MIN_VALUE, { it.id }, anniversaryDao::getAll, CapsulePagesDao::anniversaries) { a ->
            val row = TimeCapsuleAnniversaryRecord(
                title = a.title,
                targetDateIso = a.targetDateIso,
                emoji = a.emoji,
                note = a.note,
            )
            accept(TimeCapsuleNdjsonLine(kind = KIND_ANNIVERSARY, anniversary = row))
        }
        forEachPage<GameStatsEntity, String?>(null, { it.gameType }, gameStatsDao::getAll, CapsulePagesDao::stats) { g ->
            val row = TimeCapsuleGameStatsRecord(
                gameType = g.gameType,
                gameTitle = g.gameTitle,
                userWins = g.userWins,
                companionWins = g.companionWins,
                draws = g.draws,
                lastPlayedAtMs = g.lastPlayedAtMs,
            )
            accept(TimeCapsuleNdjsonLine(kind = KIND_GAME_STATS, gameStats = row))
        }
        forEachPage(Long.MIN_VALUE, { it.id }, localBookDao::getAll, CapsulePagesDao::books) { b ->
            val row = TimeCapsuleLocalBookRecord(
                title = b.title,
                fileName = b.fileName,
                mimeType = b.mimeType,
                chapterTitle = b.chapterTitle,
                paragraphIndex = b.paragraphIndex,
                totalParagraphs = b.totalParagraphs,
                localFileRef = registerMediaRef(b.localPath),
                syncedToServer = b.syncedToServer,
                updatedAtMs = b.updatedAtMs,
            )
            accept(TimeCapsuleNdjsonLine(kind = KIND_LOCAL_BOOK, localBook = row))
        }
        forEachPage(Long.MIN_VALUE, { it.id }, savedPlaceDao::getAll, CapsulePagesDao::places) { p ->
            val row = TimeCapsuleSavedPlaceRecord(
                name = p.name,
                kind = p.kind,
                latitude = p.latitude,
                longitude = p.longitude,
                radiusMeters = p.radiusMeters,
                aliasesCsv = p.aliasesCsv,
                parentName = p.parentName,
                coordSystem = p.coordSystem,
            )
            accept(TimeCapsuleNdjsonLine(kind = KIND_SAVED_PLACE, savedPlace = row))
        }
        forEachPage(Long.MIN_VALUE, { it.id }, momentHistoryDao::getAll, CapsulePagesDao::moments) { m ->
            val row = TimeCapsuleMomentRecord(
                momentId = m.momentId,
                kind = m.kind,
                caption = m.caption,
                locationLabel = m.locationLabel,
                pinnedToMap = m.pinnedToMap,
                createdAtMs = m.createdAtMs,
            )
            accept(TimeCapsuleNdjsonLine(kind = KIND_MOMENT, moment = row))
        }
        return ExportScan(bytesToHex(digest.digest()), counts)
    }

    private data class ExportScan(val digest: String, val counts: Map<String, Int>) {
        operator fun get(kind: String): Int = counts[kind] ?: 0
    }

    suspend fun exportToStream(
        output: OutputStream,
        passphrase: String,
        iterations: Int = TimeCapsuleCrypto.DEFAULT_PBKDF2_ITERATIONS,
    ): Result<TimeCapsuleSummary> = withContext(Dispatchers.IO) {
        val tempExportFiles = mutableListOf<File>()
        try {
            val trimmedPass = passphrase.trim()
            if (trimmedPass.length < TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH) {
                throw IllegalArgumentException("口令长度至少需要 ${TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH} 位")
            }

            val rawRefToMediaRef = linkedMapOf<String, String>()
            val mediaBySha256 = linkedMapOf<String, StagedExportMedia>()
            var mediaBytesTotal = 0L

            fun registerMediaRef(rawPath: String): String {
                val clean = rawPath.trim()
                if (clean.isBlank()) return ""
                rawRefToMediaRef[clean]?.let { return it }

                val staged = stageExportMedia(
                    rawPath = clean,
                    tempExportFiles = tempExportFiles,
                ) ?: throw TimeCapsuleFormatException("存在无法读取或过大的附件，备份未完成。请检查附件后重试。")

                val existingByHash = mediaBySha256[staged.sha256]
                val effectiveEntryName = if (existingByHash != null) {
                    if (staged.deleteAfterExport) runCatching { staged.sourceFile.delete() }
                    existingByHash.entryName
                } else {
                    if (mediaBytesTotal + staged.byteLength > MAX_TOTAL_MEDIA_BYTES) {
                        throw TimeCapsuleFormatException("附件总量超过上限，备份未完成")
                    }
                    mediaBytesTotal += staged.byteLength
                    mediaBySha256[staged.sha256] = staged
                    staged.entryName
                }
                val ref = "$MEDIA_REF_PREFIX$effectiveEntryName"
                rawRefToMediaRef[clean] = ref
                return ref
            }

            val first = scanExport(::registerMediaRef)
            val manifest = TimeCapsuleManifestV2(
                schemaVersion = 2,
                format = "cspace-v2",
                exportedAtMs = clockMs(),
                appVersion = appVersion,
                diaryCount = first[KIND_DIARY],
                anniversaryCount = first[KIND_ANNIVERSARY],
                gameStatsCount = first[KIND_GAME_STATS],
                localBookCount = first[KIND_LOCAL_BOOK],
                savedPlaceCount = first[KIND_SAVED_PLACE],
                momentCount = first[KIND_MOMENT],
                mediaFileCount = mediaBySha256.size,
            )

            val encOut = TimeCapsuleCrypto.openV2EncryptingStream(
                downstream = output,
                passphrase = trimmedPass,
                iterations = iterations,
            )
            // Keep underlying caller OutputStream open while finishing ZipOutputStream & encOut
            val nonClosingEncOut = object : FilterOutputStream(encOut) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() {
                    out.flush()
                }
            }
            ZipOutputStream(nonClosingEncOut).use { zos ->
                // 1. manifest.json (compressed)
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                zos.putNextEntry(ZipEntry(ZIP_ENTRY_MANIFEST))
                zos.write(json.encodeToString(manifest).toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()

                // 2. records.ndjson (streamed line-by-line, zero giant JSON allocation)
                zos.putNextEntry(ZipEntry(ZIP_ENTRY_RECORDS))
                val writer = BufferedWriter(OutputStreamWriter(zos, StandardCharsets.UTF_8))
                val written = scanExport(::registerMediaRef, writer)
                if (written != first) {
                    throw TimeCapsuleFormatException("导出期间资料有变动，请重新备份")
                }
                writer.flush()
                zos.closeEntry()

                // 3. media/<sha256>.<ext> (streamed directly in 64 KiB buffers, zero Base64, level 0)
                zos.setLevel(Deflater.NO_COMPRESSION)
                val ioBuf = ByteArray(STREAM_BUFFER_BYTES)
                for (staged in mediaBySha256.values) {
                    zos.putNextEntry(ZipEntry("$ZIP_MEDIA_DIR_PREFIX${staged.entryName}"))
                    currentCoroutineContext().ensureActive()
                    val digest = MessageDigest.getInstance("SHA-256")
                    FileInputStream(staged.sourceFile).use { fis ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = fis.read(ioBuf)
                            if (read == -1) break
                            digest.update(ioBuf, 0, read)
                            zos.write(ioBuf, 0, read)
                        }
                    }
                    if (bytesToHex(digest.digest()) != staged.sha256) {
                        throw TimeCapsuleFormatException("导出时附件发生变化，请重新备份")
                    }
                    zos.closeEntry()
                }
                zos.finish()
            }
            encOut.finish()
            output.flush()

            val totalBytes = encOut.totalWireBytesWritten
            Result.success(
                TimeCapsuleSummary(
                    diaryCount = first[KIND_DIARY],
                    anniversaryCount = first[KIND_ANNIVERSARY],
                    gameStatsCount = first[KIND_GAME_STATS],
                    localBookCount = first[KIND_LOCAL_BOOK],
                    savedPlaceCount = first[KIND_SAVED_PLACE],
                    momentCount = first[KIND_MOMENT],
                    mediaFileCount = mediaBySha256.size,
                    archiveBytes = totalBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    archiveBytesLong = totalBytes,
                    formatVersion = TimeCapsuleCrypto.FORMAT_VERSION_V2,
                ),
            )
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            tempExportFiles.forEach { runCatching { it.delete() } }
        }
    }

    suspend fun importFromStream(
        input: InputStream,
        passphrase: String,
    ): Result<TimeCapsuleSummary> = withContext(Dispatchers.IO) {
        val pending = prepareRestore(input, passphrase).getOrElse { return@withContext Result.failure(it) }
        pending.use { it.confirm() }
    }

    private val restoreWrites = Mutex()

    suspend fun prepareRestore(input: InputStream, passphrase: String): Result<TimeCapsuleRestore> =
        withContext(Dispatchers.IO) {
            val stage = File(mediaRootDir, ".cspace_restore_" + UUID.randomUUID())
            try {
                if (!stage.mkdirs()) throw TimeCapsuleFormatException("无法建立本机临时目录，请检查可用空间")
                val trimmedPass = passphrase.trim()
                if (trimmedPass.length < TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH) {
                    throw IllegalArgumentException("请输入至少 ${TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH} 位口令")
                }

                val pushback = PushbackInputStream(input, MAGIC_PEEK_BYTES)
                val magic = ByteArray(MAGIC_PEEK_BYTES)
                var magicRead = 0
                while (magicRead < MAGIC_PEEK_BYTES) {
                    val n = pushback.read(magic, magicRead, MAGIC_PEEK_BYTES - magicRead)
                    if (n == -1) break
                    magicRead += n
                }
                if (magicRead < MAGIC_PEEK_BYTES) {
                    throw TimeCapsuleFormatException("不是有效的 .cspace 时光胶囊备份文件")
                }
                pushback.unread(magic, 0, magicRead)

                val summary = when {
                    magic.contentEquals(TimeCapsuleCrypto.MAGIC_V2) -> importV2Streaming(
                        input = pushback,
                        passphrase = trimmedPass,
                        restoredDir = stage,
                    )
                    magic.contentEquals(TimeCapsuleCrypto.MAGIC_V1) -> importV1Legacy(
                        input = pushback,
                        passphrase = trimmedPass,
                        restoredDir = stage,
                    )
                    else -> throw TimeCapsuleFormatException("文件格式不匹配，请选择有效的 .cspace 备份文件")
                }
                Result.success(summary)
            } catch (t: Throwable) {
                stage.clearRestoreFiles()
                if (t is CancellationException) throw t
                Result.failure(t)
            }
        }

    private suspend fun importV2Streaming(
        input: InputStream,
        passphrase: String,
        restoredDir: File,
    ): TimeCapsuleRestore {

        val diaries = mutableListOf<TimeCapsuleDiaryRecord>()
        val anniversaries = mutableListOf<TimeCapsuleAnniversaryRecord>()
        val gameStats = mutableListOf<TimeCapsuleGameStatsRecord>()
        val localBooks = mutableListOf<TimeCapsuleLocalBookRecord>()
        val savedPlaces = mutableListOf<TimeCapsuleSavedPlaceRecord>()
        val moments = mutableListOf<TimeCapsuleMomentRecord>()
        val entryNameToRestoredPath = mutableMapOf<String, String>()
        var restoredMediaCount = 0
        var inventory: TimeCapsuleManifestV2? = null
        val archiveEntries = mutableSetOf<String>()
        val budget = RecordBudget()
        var totalMediaBytesRestored = 0L

        val decIn = TimeCapsuleCrypto.openV2DecryptingStream(input, passphrase)
        val totalWireBytes: Long
        decIn.use { stream ->
            ZipInputStream(stream).use { zis ->
                val ioBuf = ByteArray(STREAM_BUFFER_BYTES)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory || !archiveEntries.add(name)) {
                        throw TimeCapsuleFormatException("备份包含重复或无效的文件")
                    }
                    when {
                        name == ZIP_ENTRY_MANIFEST -> {
                            val manifestBytes = readBoundedEntryBytes(zis, MAX_MANIFEST_BYTES)
                            val manifest = json.decodeFromString<TimeCapsuleManifestV2>(
                                String(manifestBytes, StandardCharsets.UTF_8),
                            )
                            if (manifest.schemaVersion > TimeCapsuleCrypto.FORMAT_VERSION_V2) {
                                throw TimeCapsuleFormatException("该备份由更新版本创建（schema v${manifest.schemaVersion}），请升级应用后恢复")
                            }
                            if (manifest.schemaVersion != TimeCapsuleCrypto.FORMAT_VERSION_V2 || manifest.format != "cspace-v2") {
                                throw TimeCapsuleFormatException("备份清单版本不匹配")
                            }
                            inventory = manifest
                        }

                        name == ZIP_ENTRY_RECORDS -> {
                            val reader = BufferedReader(InputStreamReader(zis, StandardCharsets.UTF_8))
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val line = readRecordLine(reader) ?: break
                                budget.consume(line.length)
                                val trimmed = line.trim()
                                if (trimmed.isEmpty()) continue
                                val record = json.decodeFromString<TimeCapsuleNdjsonLine>(trimmed)
                                if (listOfNotNull(record.diary, record.anniversary, record.gameStats,
                                        record.localBook, record.savedPlace, record.moment).size != 1
                                ) throw TimeCapsuleFormatException("备份记录内容不完整")
                                when (record.kind) {
                                    KIND_DIARY -> diaries += requireNotNull(record.diary)
                                    KIND_ANNIVERSARY -> anniversaries += requireNotNull(record.anniversary)
                                    KIND_GAME_STATS -> gameStats += requireNotNull(record.gameStats)
                                    KIND_LOCAL_BOOK -> localBooks += requireNotNull(record.localBook)
                                    KIND_SAVED_PLACE -> savedPlaces += requireNotNull(record.savedPlace)
                                    KIND_MOMENT -> moments += requireNotNull(record.moment)
                                    else -> throw TimeCapsuleFormatException("备份包含未知类型的记录，请检查应用版本")
                                }
                            }
                        }

                        name.startsWith(ZIP_MEDIA_DIR_PREFIX) -> {
                            val rawEntryFileName = name.removePrefix(ZIP_MEDIA_DIR_PREFIX)
                            if (rawEntryFileName.isBlank() || rawEntryFileName.contains('/')) {
                                throw TimeCapsuleFormatException("备份附件名称无效")
                            }
                            val ext = extractSafeExtension(rawEntryFileName)
                            val tmpFile = File(restoredDir, ".tmp_${UUID.randomUUID()}.part")
                            var fileBytes = 0L
                            val digest = MessageDigest.getInstance("SHA-256")
                            try {
                                FileOutputStream(tmpFile).use { fos ->
                                    while (true) {
                                        val read = zis.read(ioBuf)
                                        if (read == -1) break
                                        fileBytes += read
                                        if (fileBytes > MAX_SINGLE_MEDIA_BYTES ||
                                            totalMediaBytesRestored + fileBytes > MAX_TOTAL_MEDIA_BYTES
                                        ) {
                                            throw TimeCapsuleFormatException("备份媒体附件超过安全上限")
                                        }
                                        digest.update(ioBuf, 0, read)
                                        fos.write(ioBuf, 0, read)
                                    }
                                }
                                val sha256Hex = bytesToHex(digest.digest())
                                if (fileBytes <= 0L || rawEntryFileName != "$sha256Hex.$ext") {
                                    throw TimeCapsuleFormatException("备份附件校验失败")
                                }
                                val targetFile = installRestoredFile(
                                    restoredDir, tmpFile, sha256Hex, ext,
                                )
                                totalMediaBytesRestored += fileBytes
                                entryNameToRestoredPath["$MEDIA_REF_PREFIX$rawEntryFileName"] = targetFile.absolutePath
                                restoredMediaCount++
                            } catch (e: Throwable) {
                                runCatching { tmpFile.delete() }
                                throw e
                            }
                        }
                        else -> throw TimeCapsuleFormatException("备份包含未知文件")
                    }
                    zis.closeEntry()
                }
                // Verify stream reached authenticated FINAL chunk before closing ZipInputStream.
                stream.verifyAuthenticatedEnd()
                totalWireBytes = stream.totalWireBytesRead
            }
        }

        val manifest = inventory ?: throw TimeCapsuleFormatException("备份缺少清单")
        if (ZIP_ENTRY_RECORDS !in archiveEntries ||
            manifest.diaryCount != diaries.size || manifest.anniversaryCount != anniversaries.size ||
            manifest.gameStatsCount != gameStats.size || manifest.localBookCount != localBooks.size ||
            manifest.savedPlaceCount != savedPlaces.size || manifest.momentCount != moments.size ||
            manifest.mediaFileCount != restoredMediaCount
        ) throw TimeCapsuleFormatException("备份内容和清单不一致，已取消恢复")

        return prepareChanges(
            stage = restoredDir,
            diaries = diaries,
            anniversaries = anniversaries,
            gameStats = gameStats,
            localBooks = localBooks,
            savedPlaces = savedPlaces,
            moments = moments,
            refToRestoredPath = entryNameToRestoredPath,
            archiveBytesLong = totalWireBytes,
            formatVersion = TimeCapsuleCrypto.FORMAT_VERSION_V2,
        )
    }

    private suspend fun importV1Legacy(
        input: InputStream,
        passphrase: String,
        restoredDir: File,
    ): TimeCapsuleRestore {
        val archiveBytes = readBoundedArchive(input, MAX_V1_ARCHIVE_READ_BYTES)
        val plainJsonBytes = TimeCapsuleCrypto.decrypt(archiveBytes, passphrase)
        val payload = json.decodeFromString<TimeCapsulePayload>(
            String(plainJsonBytes, StandardCharsets.UTF_8),
        )
        if (payload.schemaVersion != 1) {
            throw TimeCapsuleFormatException("该备份由更新版本创建（schema v${payload.schemaVersion}），请升级应用后恢复")
        }

        val keyToRestoredPath = mutableMapOf<String, String>()
        payload.mediaFiles.forEach { attachment ->
            val ref = MEDIA_REF_PREFIX + attachment.key
            if (attachment.key.isBlank() || ref in keyToRestoredPath) {
                throw TimeCapsuleFormatException("旧版备份的附件编号无效")
            }
            val decoded = Base64.getDecoder().decode(attachment.base64Content)
            if (decoded.isEmpty() || decoded.size.toLong() > MAX_SINGLE_MEDIA_BYTES) {
                throw TimeCapsuleFormatException("旧版备份的附件大小无效")
            }
            val tmpFile = File.createTempFile("restore-", ".part", restoredDir)
            try {
                tmpFile.writeBytes(decoded)
                val file = installRestoredFile(
                    restoredDir, tmpFile, sha256HexOfBytes(decoded),
                    extractSafeExtension(attachment.fileName),
                )
                keyToRestoredPath[ref] = file.absolutePath
            } finally {
                tmpFile.delete()
            }
        }

        return prepareChanges(
            stage = restoredDir,
            diaries = payload.diaries,
            anniversaries = payload.anniversaries,
            gameStats = payload.gameStats,
            localBooks = payload.localBooks,
            savedPlaces = payload.savedPlaces,
            moments = payload.momentHistory,
            refToRestoredPath = keyToRestoredPath,
            archiveBytesLong = archiveBytes.size.toLong(),
            formatVersion = TimeCapsuleCrypto.FORMAT_VERSION,
        )
    }

    private data class JournalVersion(
        val id: Long,
        val updated: Long,
        val pending: Boolean,
        val digest: String,
    )

    private data class Destination(
        val diaries: Map<String, JournalVersion>,
        val anniversaries: Set<TimeCapsuleAnniversaryRecord>,
        val games: Map<String, GameStatsEntity>,
        val books: List<LocalBookEntity>,
        val places: Set<TimeCapsuleSavedPlaceRecord>,
        val moments: Set<TimeCapsuleMomentRecord>,
    )

    private fun DiaryEntryEntity.version() = JournalVersion(
        id, updatedAtMs, syncMomentId == "pending" || shareId.isNotBlank() && delivery != "delivered",
        sha256HexOfBytes(toString().encodeToByteArray()),
    )

    private suspend fun destination(): Destination {
        val diaries = mutableMapOf<String, JournalVersion>()
        forEachPage(Long.MIN_VALUE, { it.id }, diaryEntryDao::getAll, CapsulePagesDao::diaries) {
            diaries[it.stableId] = it.version()
        }
        return Destination(
            diaries = diaries,
            anniversaries = anniversaryDao.getAll().mapTo(mutableSetOf()) {
                TimeCapsuleAnniversaryRecord(it.title, it.targetDateIso, it.emoji, it.note)
            },
            games = gameStatsDao.getAll().associateBy { it.gameType },
            books = localBookDao.getAll().sortedBy { it.id },
            places = savedPlaceDao.getAll().mapTo(mutableSetOf()) {
                TimeCapsuleSavedPlaceRecord(it.name, it.kind, it.latitude, it.longitude,
                    it.radiusMeters, it.aliasesCsv, it.parentName, it.coordSystem)
            },
            moments = momentHistoryDao.getAll().mapTo(mutableSetOf()) {
                TimeCapsuleMomentRecord(it.momentId, it.kind, it.caption, it.locationLabel, it.pinnedToMap, it.createdAtMs)
            },
        )
    }

    private suspend fun prepareChanges(
        stage: File,
        diaries: List<TimeCapsuleDiaryRecord>,
        anniversaries: List<TimeCapsuleAnniversaryRecord>,
        gameStats: List<TimeCapsuleGameStatsRecord>,
        localBooks: List<TimeCapsuleLocalBookRecord>,
        savedPlaces: List<TimeCapsuleSavedPlaceRecord>,
        moments: List<TimeCapsuleMomentRecord>,
        refToRestoredPath: Map<String, String>,
        archiveBytesLong: Long,
        formatVersion: Int,
    ): TimeCapsuleRestore {
        val directory = File(mediaRootDir, "restored_media")
        val files = refToRestoredPath.mapValues { File(it.value) }
        val targets = files.values.associate { File(directory, it.name).absolutePath to it }
        for ((path, file) in targets) {
            verifyExisting(File(path), file, file.name.substringBefore('.'))
        }
        fun resolveRestoredRef(ref: String): String {
            if (ref.isBlank()) return ""
            return files[ref]?.let { File(directory, it.name).absolutePath }
                ?: throw TimeCapsuleFormatException("备份中有附件缺失，已保留现有资料")
        }
        // Validate even records that would be skipped in favor of a newer local edit.
        val references = buildSet {
            diaries.forEach { add(it.imageRef); add(it.audioRef) }
            localBooks.forEach { add(it.localFileRef) }
            remove("")
        }
        if (references != refToRestoredPath.keys) {
            throw TimeCapsuleFormatException("备份中的附件与记录不一致，已取消恢复")
        }

        val before = destination()
        val diaryEdits = mutableListOf<DiaryEntryEntity>()
        val anniversaryEdits = mutableListOf<AnniversaryEntity>()
        val gameEdits = mutableListOf<GameStatsEntity>()
        val bookEdits = mutableListOf<LocalBookEntity>()
        val placeEdits = mutableListOf<SavedPlaceEntity>()
        val momentEdits = mutableListOf<MomentHistoryEntity>()
        var replacements = 0
        var conflicts = 0

        val legacyOccurrences = mutableMapOf<String, Int>()
        val seenIds = mutableSetOf<String>()
        diaries.forEach { d ->
            val stableId = if (d.stableId.startsWith("id:")) {
                d.stableId.removePrefix("id:").also {
                    if (it.isBlank() || it.length > 128 || !seenIds.add(it)) {
                        throw TimeCapsuleFormatException("手记编号缺失或重复，已取消恢复")
                    }
                }
            } else {
                val digest = sha256HexOfBytes(json.encodeToString(d).encodeToByteArray())
                val index = legacyOccurrences.getOrDefault(digest, 0)
                legacyOccurrences[digest] = index + 1
                "legacy-$digest-$index"
            }
            val existing = before.diaries[stableId]
            val paused = d.paused || d.syncMomentId == "pending"
            val resolvedImage = resolveRestoredRef(d.imageRef)
            val resolvedAudio = resolveRestoredRef(d.audioRef)
            val entity = DiaryEntryEntity(
                id = existing?.id ?: 0L,
                title = d.title,
                content = d.content,
                moodEmoji = d.moodEmoji,
                authorRole = d.authorRole,
                createdAtMs = d.createdAtMs,
                updatedAtMs = d.updatedAtMs,
                tagsCsv = d.tagsCsv,
                weatherLabel = d.weatherLabel,
                locationLabel = d.locationLabel,
                imageUri = resolvedImage,
                audioUri = resolvedAudio,
                isPinned = d.isPinned,
                isDraft = d.isDraft,
                stableId = stableId,
                syncedAtMs = if (paused) 0L else d.syncedAtMs,
                syncMomentId = if (paused) "" else d.syncMomentId,
                delivery = if (paused) "paused" else "",
            )
            when {
                existing == null -> diaryEdits += entity
                existing.pending -> conflicts++
                d.updatedAtMs > existing.updated -> {
                    replacements++
                    diaryEdits += entity
                }
                d.updatedAtMs == existing.updated && existing != entity.version() -> conflicts++
            }
        }

        val existingAnniversaries = before.anniversaries.toMutableSet()
        anniversaries.forEach { a ->
            if (existingAnniversaries.add(a)) {
                anniversaryEdits.add(
                    AnniversaryEntity(
                        id = 0L,
                        title = a.title,
                        targetDateIso = a.targetDateIso,
                        emoji = a.emoji,
                        note = a.note,
                    ),
                )
            }
        }

        // 3. Game Stats (monotonic max merge)
        val seenGames = mutableSetOf<String>()
        gameStats.forEach { g ->
            if (g.gameType.isBlank()) throw TimeCapsuleFormatException("备份中的游戏记录缺少类型")
            if (!seenGames.add(g.gameType)) throw TimeCapsuleFormatException("备份中的统计编号重复")
            val existing = before.games[g.gameType]
            val merged = if (existing == null) {
                GameStatsEntity(
                    gameType = g.gameType,
                    gameTitle = g.gameTitle,
                    userWins = g.userWins.coerceAtLeast(0),
                    companionWins = g.companionWins.coerceAtLeast(0),
                    draws = g.draws.coerceAtLeast(0),
                    lastPlayedAtMs = g.lastPlayedAtMs.coerceAtLeast(0L),
                )
            } else {
                existing.copy(
                    gameTitle = if (g.lastPlayedAtMs >= existing.lastPlayedAtMs) {
                        g.gameTitle.ifBlank { existing.gameTitle }
                    } else existing.gameTitle,
                    userWins = maxOf(existing.userWins, g.userWins),
                    companionWins = maxOf(existing.companionWins, g.companionWins),
                    draws = maxOf(existing.draws, g.draws),
                    lastPlayedAtMs = maxOf(existing.lastPlayedAtMs, g.lastPlayedAtMs),
                )
            }
            if (existing != merged) {
                if (existing != null) replacements++
                gameEdits += merged
            }
        }

        // Compare file contents as well as display names. Never attach a different
        // file to a newer bookmark just because its title and filename happen to match.
        fun bookKey(title: String, name: String, path: String): Triple<String, String, String> {
            val file = resolveSafeLocalFile(path)
            val hash = targets[path]?.name?.substringBefore('.')
                    ?: if (file?.isFile == true) sha256HexOfFile(file) else path
            return Triple(title, name, hash)
        }
        val existingBooks = before.books.groupBy {
            bookKey(it.title, it.fileName, it.localPath)
        }.mapValues { (_, editions) -> editions.maxBy { it.updatedAtMs } }
        val incomingBooks = localBooks.groupBy {
            bookKey(it.title, it.fileName, resolveRestoredRef(it.localFileRef))
        }
        incomingBooks.forEach { (key, editions) ->
            val b = editions.maxBy { it.updatedAtMs }
            val existing = existingBooks[key]
            if (existing == null || b.updatedAtMs > existing.updatedAtMs) {
                if (existing != null) replacements++
                bookEdits.add(
                    LocalBookEntity(
                        id = existing?.id ?: 0L,
                        title = b.title,
                        fileName = b.fileName,
                        mimeType = b.mimeType,
                        chapterTitle = b.chapterTitle,
                        paragraphIndex = b.paragraphIndex,
                        totalParagraphs = b.totalParagraphs,
                        localPath = resolveRestoredRef(b.localFileRef),
                        syncedToServer = existing?.syncedToServer == true,
                        syncPairing = existing?.syncPairing.orEmpty(),
                        serverBookId = existing?.serverBookId.orEmpty(),
                        updatedAtMs = b.updatedAtMs,
                    ),
                )
            }
        }

        // 5. Saved Places
        val existingPlaces = before.places.toMutableSet()
        savedPlaces.forEach { place ->
            val (latitude, longitude) = CoordinateSystemDetector.toCanonicalWgs84(
                place.latitude, place.longitude, place.coordSystem,
            )
            require(latitude in -90.0..90.0 && longitude in -180.0..180.0 && place.radiusMeters > 0f)
            val p = place.copy(latitude = latitude, longitude = longitude, coordSystem = "wgs84")
            if (existingPlaces.add(p)) {
                placeEdits.add(
                    SavedPlaceEntity(
                        id = 0L,
                        name = p.name,
                        kind = p.kind,
                        latitude = p.latitude,
                        longitude = p.longitude,
                        radiusMeters = p.radiusMeters,
                        aliasesCsv = p.aliasesCsv,
                        parentName = p.parentName,
                        coordSystem = p.coordSystem,
                    ),
                )
            }
        }

        // 6. Moment History
        val existingMoments = before.moments.toMutableSet()
        moments.forEach { m ->
            if (existingMoments.add(m)) {
                momentEdits.add(
                    MomentHistoryEntity(
                        id = 0L,
                        momentId = m.momentId,
                        kind = m.kind,
                        caption = m.caption,
                        locationLabel = m.locationLabel,
                        pinnedToMap = m.pinnedToMap,
                        createdAtMs = m.createdAtMs,
                    ),
                )
            }
        }

        val usedPaths = buildSet {
            diaryEdits.forEach { add(it.imageUri); add(it.audioUri) }
            bookEdits.forEach { add(it.localPath) }
            remove("")
        }
        val changes = TimeCapsuleSummary(
            diaryCount = diaryEdits.size,
            pausedCount = diaryEdits.count { it.delivery == "paused" },
            anniversaryCount = anniversaryEdits.size,
            gameStatsCount = gameEdits.size,
            localBookCount = bookEdits.size,
            savedPlaceCount = placeEdits.size,
            momentCount = momentEdits.size,
            mediaFileCount = usedPaths.size,
            archiveBytes = archiveBytesLong.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            archiveBytesLong = archiveBytesLong,
            formatVersion = formatVersion,
        )
        val total = diaries.size + anniversaries.size + gameStats.size + localBooks.size + savedPlaces.size + moments.size
        val preview = TimeCapsulePreview(
            changes = changes,
            replacements = replacements,
            conflicts = conflicts,
            skipped = total - changes.totalRecords,
            unusedMedia = targets.size - usedPaths.size,
        )
        suspend fun requireUnchangedDestination() {
            if (destination() != before) {
                throw TimeCapsuleFormatException("本机资料有变动，请重新预览后再恢复")
            }
        }
        return TimeCapsuleRestore(preview, stage) {
            restoreWrites.withLock {
                val installed = mutableListOf<File>()
                try {
                    // Avoid publishing media for an already expired preview. Recheck inside the
                    // transaction in case a concurrent edit arrives while attachments are installed.
                    if (usedPaths.isNotEmpty()) {
                        requireUnchangedDestination()
                        check(directory.isDirectory || directory.mkdirs())
                    }
                    for (path in usedPaths) {
                        currentCoroutineContext().ensureActive()
                        val file = targets.getValue(path)
                        val hash = file.name.substringBefore('.')
                        if (sha256HexOfFile(file) != hash) throw TimeCapsuleFormatException("暂存附件已变更")
                        installRestoredFile(directory, file, hash, file.extension, installed)
                    }
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) {
                        transactionRunner {
                            requireUnchangedDestination()
                            diaryEdits.forEach { diaryEntryDao.upsert(it) }
                            anniversaryEdits.forEach { anniversaryDao.upsert(it) }
                            gameEdits.forEach { gameStatsDao.upsert(it) }
                            bookEdits.forEach { localBookDao.upsert(it) }
                            placeEdits.forEach { savedPlaceDao.upsert(it) }
                            momentEdits.forEach { momentHistoryDao.insert(it) }
                        }
                        installed.clear()
                    }
                } finally {
                    installed.forEach { it.removeRestoreFile() }
                }
            }
        }
    }

    private fun verifyExisting(target: File, staged: File, digest: String) {
        if (target.exists() && (!target.isFile || target.length() != staged.length() || sha256HexOfFile(target) != digest)) {
            throw TimeCapsuleFormatException("本机有同名但内容不同的附件，已保留原件并取消恢复")
        }
    }

    private fun installRestoredFile(
        directory: File,
        staged: File,
        digest: String,
        extension: String,
        created: MutableList<File>? = null,
    ): File {
        val target = File(directory, "$digest.$extension")
        if (target.canonicalFile.parentFile != directory.canonicalFile) {
            throw TimeCapsuleFormatException("备份附件路径无效")
        }
        if (target.exists()) {
            verifyExisting(target, staged, digest)
            staged.delete()
        } else {
            java.nio.file.Files.move(staged.toPath(), target.toPath())
            created?.add(target)
        }
        return target
    }

    private fun readRecordLine(reader: BufferedReader): String? {
        val line = StringBuilder()
        while (true) {
            when (val ch = reader.read()) {
                -1 -> return if (line.isEmpty()) null else line.toString()
                10 -> return line.toString()
                else -> {
                    if (line.length >= MAX_RECORD_CHARS) throw TimeCapsuleFormatException("备份中单条记录过大")
                    line.append(ch.toChar())
                }
            }
        }
    }

    private fun stageExportMedia(
        rawPath: String,
        tempExportFiles: MutableList<File>,
    ): StagedExportMedia? {
        // 1. Android gallery / SAF content:// URI streaming export
        if (rawPath.startsWith("content://", ignoreCase = true)) {
            val resolver = contentResolverProvider() ?: return null
            val uri = runCatching { Uri.parse(rawPath) }.getOrNull() ?: return null
            val tmpDir = File(mediaRootDir, ".cspace_export_tmp").apply { mkdirs() }
            val tmpFile = File(tmpDir, "uri_${UUID.randomUUID()}.bin")
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(STREAM_BUFFER_BYTES)
            var total = 0L
            val copied = runCatching {
                resolver.openInputStream(uri)?.use { ins ->
                    FileOutputStream(tmpFile).use { fos ->
                        while (true) {
                            val read = ins.read(buf)
                            if (read == -1) break
                            total += read
                            if (total > MAX_SINGLE_MEDIA_BYTES) {
                                return@runCatching false
                            }
                            digest.update(buf, 0, read)
                            fos.write(buf, 0, read)
                        }
                    }
                    total > 0L
                } ?: false
            }.getOrDefault(false)
            if (!copied) {
                runCatching { tmpFile.delete() }
                return null
            }
            tempExportFiles += tmpFile
            val ext = resolveExtensionForContentUri(resolver, uri, rawPath)
            val sha256 = bytesToHex(digest.digest())
            return StagedExportMedia(
                sha256 = sha256,
                extension = ext,
                entryName = "$sha256.$ext",
                sourceFile = tmpFile,
                deleteAfterExport = true,
                byteLength = total,
            )
        }

        // 2. Local app-scoped File streaming export (zero readBytes() heap spike!)
        val file = resolveSafeLocalFile(rawPath) ?: return null
        if (!file.isFile || !file.canRead()) return null
        val len = file.length()
        if (len <= 0L || len > MAX_SINGLE_MEDIA_BYTES) {
            return null
        }
        val sha256 = runCatching { sha256HexOfFile(file) }.getOrNull() ?: return null
        val ext = extractSafeExtension(file.name)
        return StagedExportMedia(
            sha256 = sha256,
            extension = ext,
            entryName = "$sha256.$ext",
            sourceFile = file,
            deleteAfterExport = false,
            byteLength = len,
        )
    }

    private fun resolveExtensionForContentUri(
        resolver: ContentResolver,
        uri: Uri,
        rawPath: String,
    ): String {
        val mime = runCatching { resolver.getType(uri) }.getOrNull()?.trim()?.lowercase()
        if (!mime.isNullOrBlank()) {
            val mapped = when (mime) {
                "image/jpeg", "image/jpg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "audio/mp4", "audio/m4a", "audio/aac" -> "m4a"
                "audio/mpeg" -> "mp3"
                "audio/wav", "audio/x-wav" -> "wav"
                "text/plain" -> "txt"
                "application/epub+zip" -> "epub"
                else -> runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) }.getOrNull()
            }
            if (!mapped.isNullOrBlank()) return sanitizeExtension(mapped)
        }
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return extractSafeExtension(displayName ?: rawPath)
    }

    private fun resolveSafeLocalFile(rawPath: String): File? {
        val cleaned = rawPath.removePrefix("file://").trim()
        if (cleaned.isBlank() || cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)) {
            return null
        }
        val candidate = File(cleaned)
        val rootCanonical = runCatching { mediaRootDir.canonicalPath }.getOrNull() ?: return null
        val candCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        return if (candCanonical.startsWith(rootCanonical + File.separator)) candidate else null
    }

    private fun sha256HexOfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        return bytesToHex(digest.digest())
    }

    private fun sha256HexOfBytes(bytes: ByteArray): String =
        bytesToHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun readBoundedEntryBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8_192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw TimeCapsuleFormatException("备份清单体积超出安全上限")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun readBoundedArchive(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw TimeCapsuleFormatException("备份文件超过安全大小上限，无法导入")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val MEDIA_REF_PREFIX = "cspace-media://"
        private const val MAGIC_PEEK_BYTES = 8
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val MAX_SINGLE_MEDIA_BYTES = 128L * 1024L * 1024L
        private const val MAX_TOTAL_MEDIA_BYTES = 256L * 1024L * 1024L
        private const val MAX_V1_ARCHIVE_READ_BYTES = 48 * 1024 * 1024
        private const val EXPORT_PAGE_SIZE = 64
        private const val MAX_RECORD_COUNT = 100_000
        private const val MAX_TOTAL_RECORD_CHARS = 32 * 1024 * 1024
        private const val MAX_RECORD_CHARS = 2 * 1024 * 1024
        private const val MAX_MANIFEST_BYTES = 256 * 1024

        private const val ZIP_ENTRY_MANIFEST = "manifest.json"
        private const val ZIP_ENTRY_RECORDS = "records.ndjson"
        private const val ZIP_MEDIA_DIR_PREFIX = "media/"

        private const val KIND_DIARY = "diary"
        private const val KIND_ANNIVERSARY = "anniversary"
        private const val KIND_GAME_STATS = "game_stats"
        private const val KIND_LOCAL_BOOK = "local_book"
        private const val KIND_SAVED_PLACE = "saved_place"
        private const val KIND_MOMENT = "moment"

        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        internal fun bytesToHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(out)
        }

        internal fun extractSafeExtension(rawNameOrUri: String): String {
            val tail = rawNameOrUri
                .substringBefore('?')
                .substringBefore('#')
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .trim()
            val dotIdx = tail.lastIndexOf('.')
            if (dotIdx <= 0 || dotIdx >= tail.lastIndex) return "bin"
            return sanitizeExtension(tail.substring(dotIdx + 1))
        }

        private fun sanitizeExtension(rawExt: String): String {
            val clean = rawExt.trim().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(8)
            return clean.ifBlank { "bin" }
        }

        fun sanitizeSafeFileName(raw: String, fallback: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = base.replace(Regex("[^A-Za-z0-9._\\-\\u4E00-\\u9FA5]"), "_")
                .trimStart('.')
                .take(80)
            return cleaned.ifBlank { fallback }
        }
    }
}
