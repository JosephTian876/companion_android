package com.companion.space.core.backup

import android.content.Context
import com.companion.space.BuildConfig
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryDao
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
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
 * Wire layout:
 * - 8 bytes ASCII magic: `"CSPACE01"`
 * - 1 byte format version: `1`
 * - 4 bytes big-endian PBKDF2 iteration count (default `120_000`)
 * - 1 byte salt length + salt bytes (`16` bytes)
 * - 1 byte GCM IV length + IV bytes (`12` bytes)
 * - Remainder: AES-256-GCM ciphertext + 128-bit auth tag (header authenticated as AAD)
 *
 * Plaintext inside AES-256-GCM is GZIP-compressed UTF-8 JSON.
 * Zero third-party libraries, zero cloud dependencies.
 */
object TimeCapsuleCrypto {
    private val MAGIC = "CSPACE01".toByteArray(StandardCharsets.US_ASCII)
    const val FORMAT_VERSION: Int = 1
    const val DEFAULT_PBKDF2_ITERATIONS: Int = 120_000
    const val MIN_PASSPHRASE_LENGTH: Int = 4
    private const val SALT_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val AES_KEY_BITS = 256
    private const val MAX_ARCHIVE_BYTES = 48 * 1024 * 1024
    private const val MAX_DECOMPRESSED_BYTES = 64 * 1024 * 1024

    private val secureRandom = SecureRandom()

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
        val header = buildHeaderBytes(iterations = iterations, salt = salt, iv = iv)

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
        if (archiveBytes.size > MAX_ARCHIVE_BYTES) {
            throw TimeCapsuleFormatException("备份文件过大，已取消读取")
        }
        if (archiveBytes.size < MAGIC.size + 1 + 4 + 1 + 1 + 16) {
            throw TimeCapsuleFormatException("不是有效的 .cspace 时光胶囊备份文件")
        }
        val din = DataInputStream(ByteArrayInputStream(archiveBytes))
        val magic = ByteArray(MAGIC.size)
        din.readFully(magic)
        if (!magic.contentEquals(MAGIC)) {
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
        val headerLen = MAGIC.size + 1 + 4 + 1 + saltLen + 1 + ivLen
        if (archiveBytes.size <= headerLen + 16) {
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
        return gzipDecompressBounded(compressed, MAX_DECOMPRESSED_BYTES)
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

    private fun buildHeaderBytes(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { dout ->
            dout.write(MAGIC)
            dout.writeByte(FORMAT_VERSION)
            dout.writeInt(iterations)
            dout.writeByte(salt.size)
            dout.write(salt)
            dout.writeByte(iv.size)
            dout.write(iv)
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
) {
    val totalRecords: Int
        get() = diaryCount + anniversaryCount + gameStatsCount + localBookCount + savedPlaceCount + momentCount

    fun toExportSuccessMessage(): String {
        val kb = (archiveBytes / 1024).coerceAtLeast(1)
        return "加密时光胶囊已导出（手记 $diaryCount · 纪念日 $anniversaryCount · 战绩 $gameStatsCount · 地点 $savedPlaceCount · 附件 $mediaFileCount，约 ${kb}KB）"
    }

    fun toRestoreSuccessMessage(): String {
        return "已安全恢复时光胶囊（新增/合并 手记 $diaryCount · 纪念日 $anniversaryCount · 战绩 $gameStatsCount · 地点 $savedPlaceCount · 附件 $mediaFileCount）"
    }
}

/**
 * Local-only encrypted backup & restore manager for `.cspace` Time Capsule archives.
 *
 * - Exports Room core tables (diaries, anniversaries, game stats, local books, saved places,
 *   moment history) + referenced local media files into an AES-256-GCM + PBKDF2-HMAC-SHA256
 *   encrypted `.cspace` archive via Android SAF (`CreateDocument` / `OpenDocument`).
 * - Strictly excludes Keystore pairing/session/refresh credentials so backups can safely move
 *   across devices or future release keystore migrations without leaking access tokens.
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
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        database: CompanionDatabase,
    ) : this(
        diaryEntryDao = database.diaryEntryDao(),
        anniversaryDao = database.anniversaryDao(),
        gameStatsDao = database.gameStatsDao(),
        localBookDao = database.localBookDao(),
        savedPlaceDao = database.savedPlaceDao(),
        momentHistoryDao = database.momentHistoryDao(),
        mediaRootDir = context.filesDir,
        appVersion = BuildConfig.VERSION_NAME,
        clockMs = System::currentTimeMillis,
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
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportToStream(
        output: OutputStream,
        passphrase: String,
        iterations: Int = TimeCapsuleCrypto.DEFAULT_PBKDF2_ITERATIONS,
    ): Result<TimeCapsuleSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedPass = passphrase.trim()
            if (trimmedPass.length < TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH) {
                throw IllegalArgumentException("口令长度至少需要 ${TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH} 位")
            }

            val diaries = diaryEntryDao.getAll()
            val anniversaries = anniversaryDao.getAll()
            val gameStats = gameStatsDao.getAll()
            val localBooks = localBookDao.getAll()
            val savedPlaces = savedPlaceDao.getAll()
            val moments = momentHistoryDao.getAll()

            val mediaList = mutableListOf<TimeCapsuleMediaAttachment>()
            val pathToMediaKey = linkedMapOf<String, String>()
            var mediaBytesTotal = 0L

            fun registerMediaPath(rawPath: String): String {
                val clean = rawPath.trim()
                if (clean.isBlank()) return ""
                pathToMediaKey[clean]?.let { return it }
                val file = resolveSafeLocalFile(clean) ?: return clean
                if (!file.isFile || !file.canRead()) return clean
                val len = file.length()
                if (len <= 0L || len > MAX_SINGLE_MEDIA_BYTES || mediaBytesTotal + len > MAX_TOTAL_MEDIA_BYTES) {
                    return clean
                }
                val bytes = runCatching { file.readBytes() }.getOrNull() ?: return clean
                mediaBytesTotal += bytes.size
                val key = "media_${mediaList.size + 1}"
                mediaList += TimeCapsuleMediaAttachment(
                    key = key,
                    fileName = sanitizeSafeFileName(file.name, fallback = "$key.bin"),
                    base64Content = Base64.getEncoder().encodeToString(bytes),
                )
                val ref = "$MEDIA_REF_PREFIX$key"
                pathToMediaKey[clean] = ref
                return ref
            }

            val payload = TimeCapsulePayload(
                schemaVersion = 1,
                exportedAtMs = clockMs(),
                appVersion = appVersion,
                diaries = diaries.map { d ->
                    TimeCapsuleDiaryRecord(
                        title = d.title,
                        content = d.content,
                        moodEmoji = d.moodEmoji,
                        authorRole = d.authorRole,
                        createdAtMs = d.createdAtMs,
                        updatedAtMs = d.updatedAtMs,
                        tagsCsv = d.tagsCsv,
                        weatherLabel = d.weatherLabel,
                        locationLabel = d.locationLabel,
                        imageRef = registerMediaPath(d.imageUri),
                        audioRef = registerMediaPath(d.audioUri),
                        isPinned = d.isPinned,
                        isDraft = d.isDraft,
                        syncedAtMs = d.syncedAtMs,
                        syncMomentId = d.syncMomentId,
                    )
                },
                anniversaries = anniversaries.map { a ->
                    TimeCapsuleAnniversaryRecord(
                        title = a.title,
                        targetDateIso = a.targetDateIso,
                        emoji = a.emoji,
                        note = a.note,
                    )
                },
                gameStats = gameStats.map { g ->
                    TimeCapsuleGameStatsRecord(
                        gameType = g.gameType,
                        gameTitle = g.gameTitle,
                        userWins = g.userWins,
                        companionWins = g.companionWins,
                        draws = g.draws,
                        lastPlayedAtMs = g.lastPlayedAtMs,
                    )
                },
                localBooks = localBooks.map { b ->
                    TimeCapsuleLocalBookRecord(
                        title = b.title,
                        fileName = b.fileName,
                        mimeType = b.mimeType,
                        chapterTitle = b.chapterTitle,
                        paragraphIndex = b.paragraphIndex,
                        totalParagraphs = b.totalParagraphs,
                        localFileRef = registerMediaPath(b.localPath),
                        syncedToServer = b.syncedToServer,
                        updatedAtMs = b.updatedAtMs,
                    )
                },
                savedPlaces = savedPlaces.map { p ->
                    TimeCapsuleSavedPlaceRecord(
                        name = p.name,
                        kind = p.kind,
                        latitude = p.latitude,
                        longitude = p.longitude,
                        radiusMeters = p.radiusMeters,
                        aliasesCsv = p.aliasesCsv,
                        parentName = p.parentName,
                        coordSystem = p.coordSystem,
                    )
                },
                momentHistory = moments.map { m ->
                    TimeCapsuleMomentRecord(
                        momentId = m.momentId,
                        kind = m.kind,
                        caption = m.caption,
                        locationLabel = m.locationLabel,
                        pinnedToMap = m.pinnedToMap,
                        createdAtMs = m.createdAtMs,
                    )
                },
                mediaFiles = mediaList,
            )

            val plainJsonBytes = json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
            val encrypted = TimeCapsuleCrypto.encrypt(
                plainJsonBytes = plainJsonBytes,
                passphrase = trimmedPass,
                iterations = iterations,
            )
            output.write(encrypted)
            output.flush()

            TimeCapsuleSummary(
                diaryCount = diaries.size,
                anniversaryCount = anniversaries.size,
                gameStatsCount = gameStats.size,
                localBookCount = localBooks.size,
                savedPlaceCount = savedPlaces.size,
                momentCount = moments.size,
                mediaFileCount = mediaList.size,
                archiveBytes = encrypted.size,
            )
        }
    }

    suspend fun importFromStream(
        input: InputStream,
        passphrase: String,
    ): Result<TimeCapsuleSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedPass = passphrase.trim()
            if (trimmedPass.length < TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH) {
                throw IllegalArgumentException("请输入至少 ${TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH} 位口令")
            }

            // 1. Atomic read + decrypt + JSON decode BEFORE mutating Room or disk
            val archiveBytes = readBoundedArchive(input, MAX_ARCHIVE_READ_BYTES)
            val plainJsonBytes = TimeCapsuleCrypto.decrypt(archiveBytes, trimmedPass)
            val payload = json.decodeFromString<TimeCapsulePayload>(
                String(plainJsonBytes, StandardCharsets.UTF_8),
            )
            if (payload.schemaVersion > 1) {
                throw TimeCapsuleFormatException("该备份由更新版本创建（schema v${payload.schemaVersion}），请升级应用后恢复")
            }

            // 2. Restore media attachments safely into filesDir/restored_media/ (zero path traversal)
            val restoredDir = File(mediaRootDir, "restored_media").apply { mkdirs() }
            val restoredDirCanonical = restoredDir.canonicalPath
            val keyToRestoredPath = mutableMapOf<String, String>()
            var restoredMediaCount = 0
            payload.mediaFiles.forEach { attachment ->
                val safeName = sanitizeSafeFileName(attachment.fileName, fallback = "${attachment.key}.bin")
                val targetFile = File(restoredDir, "${attachment.key}_$safeName")
                if (!targetFile.canonicalPath.startsWith(restoredDirCanonical + File.separator)) {
                    return@forEach
                }
                val decoded = runCatching { Base64.getDecoder().decode(attachment.base64Content) }.getOrNull()
                    ?: return@forEach
                if (decoded.isEmpty() || decoded.size > MAX_SINGLE_MEDIA_BYTES) return@forEach
                targetFile.writeBytes(decoded)
                keyToRestoredPath["$MEDIA_REF_PREFIX${attachment.key}"] = targetFile.absolutePath
                restoredMediaCount++
            }

            fun resolveRestoredRef(ref: String): String {
                if (ref.startsWith(MEDIA_REF_PREFIX)) {
                    return keyToRestoredPath[ref].orEmpty()
                }
                return ref
            }

            // 3. Idempotent merge/upsert across Room tables
            val existingDiaries = diaryEntryDao.getAll()
                .associateBy { "${it.createdAtMs}|${it.title}" }
            var mergedDiaries = 0
            payload.diaries.forEach { d ->
                val key = "${d.createdAtMs}|${d.title}"
                val existing = existingDiaries[key]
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
                    imageUri = resolveRestoredRef(d.imageRef),
                    audioUri = resolveRestoredRef(d.audioRef),
                    isPinned = d.isPinned,
                    isDraft = d.isDraft,
                    syncedAtMs = d.syncedAtMs,
                    syncMomentId = d.syncMomentId,
                )
                if (existing == null || d.updatedAtMs > existing.updatedAtMs) {
                    diaryEntryDao.upsert(entity)
                    mergedDiaries++
                }
            }

            val existingAnniversaries = anniversaryDao.getAll()
                .map { "${it.title}|${it.targetDateIso}" }
                .toHashSet()
            var mergedAnniversaries = 0
            payload.anniversaries.forEach { a ->
                if (existingAnniversaries.add("${a.title}|${a.targetDateIso}")) {
                    anniversaryDao.upsert(
                        AnniversaryEntity(
                            id = 0L,
                            title = a.title,
                            targetDateIso = a.targetDateIso,
                            emoji = a.emoji,
                            note = a.note,
                        ),
                    )
                    mergedAnniversaries++
                }
            }

            var mergedGameStats = 0
            payload.gameStats.forEach { g ->
                if (g.gameType.isBlank()) return@forEach
                val existing = gameStatsDao.getByType(g.gameType)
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
                        gameTitle = g.gameTitle.ifBlank { existing.gameTitle },
                        userWins = maxOf(existing.userWins, g.userWins),
                        companionWins = maxOf(existing.companionWins, g.companionWins),
                        draws = maxOf(existing.draws, g.draws),
                        lastPlayedAtMs = maxOf(existing.lastPlayedAtMs, g.lastPlayedAtMs),
                    )
                }
                gameStatsDao.upsert(merged)
                mergedGameStats++
            }

            val existingBooks = localBookDao.getAll()
                .associateBy { "${it.title}|${it.fileName}" }
            var mergedBooks = 0
            payload.localBooks.forEach { b ->
                val existing = existingBooks["${b.title}|${b.fileName}"]
                if (existing == null || b.updatedAtMs > existing.updatedAtMs) {
                    localBookDao.upsert(
                        LocalBookEntity(
                            id = existing?.id ?: 0L,
                            title = b.title,
                            fileName = b.fileName,
                            mimeType = b.mimeType,
                            chapterTitle = b.chapterTitle,
                            paragraphIndex = b.paragraphIndex,
                            totalParagraphs = b.totalParagraphs,
                            localPath = resolveRestoredRef(b.localFileRef),
                            syncedToServer = b.syncedToServer,
                            updatedAtMs = b.updatedAtMs,
                        ),
                    )
                    mergedBooks++
                }
            }

            val existingPlaces = savedPlaceDao.getAll()
                .map { "${it.name}|${it.kind}" }
                .toHashSet()
            var mergedPlaces = 0
            payload.savedPlaces.forEach { p ->
                if (existingPlaces.add("${p.name}|${p.kind}")) {
                    savedPlaceDao.upsert(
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
                    mergedPlaces++
                }
            }

            val existingMoments = momentHistoryDao.getAll()
                .map { it.momentId.ifBlank { "${it.createdAtMs}|${it.caption}" } }
                .toHashSet()
            var mergedMoments = 0
            payload.momentHistory.forEach { m ->
                val key = m.momentId.ifBlank { "${m.createdAtMs}|${m.caption}" }
                if (existingMoments.add(key)) {
                    momentHistoryDao.insert(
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
                    mergedMoments++
                }
            }

            TimeCapsuleSummary(
                diaryCount = mergedDiaries,
                anniversaryCount = mergedAnniversaries,
                gameStatsCount = mergedGameStats,
                localBookCount = mergedBooks,
                savedPlaceCount = mergedPlaces,
                momentCount = mergedMoments,
                mediaFileCount = restoredMediaCount,
                archiveBytes = archiveBytes.size,
            )
        }
    }

    private fun resolveSafeLocalFile(rawPath: String): File? {
        val cleaned = rawPath.removePrefix("file://").trim()
        if (cleaned.isBlank() || cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true) || cleaned.startsWith("content://", true)) {
            return null
        }
        val candidate = File(cleaned)
        val rootCanonical = runCatching { mediaRootDir.canonicalPath }.getOrNull() ?: return null
        val candCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        return if (candCanonical.startsWith(rootCanonical + File.separator)) candidate else null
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
        private const val MAX_SINGLE_MEDIA_BYTES = 6 * 1024 * 1024L
        private const val MAX_TOTAL_MEDIA_BYTES = 24 * 1024 * 1024L
        private const val MAX_ARCHIVE_READ_BYTES = 48 * 1024 * 1024

        fun sanitizeSafeFileName(raw: String, fallback: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = base.replace(Regex("[^A-Za-z0-9._\\-\\u4E00-\\u9FA5]"), "_")
                .trimStart('.')
                .take(80)
            return cleaned.ifBlank { fallback }
        }
    }
}
