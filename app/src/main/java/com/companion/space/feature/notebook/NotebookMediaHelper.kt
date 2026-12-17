package com.companion.space.feature.notebook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.MomentLocationPayload
import com.companion.space.core.model.MomentUploadRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

/**
 * Pure JVM-testable formatting, date-grouping, and Moment payload helpers for Botanical Notebook.
 */
object NotebookFormatter {

    private val fullDateFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.SIMPLIFIED_CHINESE)

    fun formatDateGroupLabel(
        timestampMs: Long,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val date = Instant.ofEpochMilli(timestampMs.coerceAtLeast(0L))
            .atZone(zoneId)
            .toLocalDate()
        return when (date) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            else -> date.format(fullDateFmt)
        }
    }

    fun groupEntriesByDate(
        entries: List<DiaryEntry>,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<Pair<String, List<DiaryEntry>>> {
        val grouped = linkedMapOf<String, MutableList<DiaryEntry>>()
        entries.forEach { entry ->
            val label = formatDateGroupLabel(entry.effectiveUpdatedAtMs, today, zoneId)
            grouped.getOrPut(label) { mutableListOf() }.add(entry)
        }
        return grouped.entries.map { it.key to it.value.toList() }
    }

    fun buildMomentCaption(entry: DiaryEntry): String {
        val header = listOf(entry.moodEmoji.trim(), entry.title.trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val body = entry.content.trim()
        val tagLine = entry.tags.takeIf { it.isNotEmpty() }
            ?.joinToString(" ") { "#$it" }
            .orEmpty()
        return listOf(header, body, tagLine)
            .filter { it.isNotBlank() }
            .joinToString("\n")
    }

    fun buildMomentRequest(
        entry: DiaryEntry,
        mediaBase64: String? = null,
        mimeType: String? = null,
        locationSnapshot: LocationSnapshot? = null,
        nowMs: Long = System.currentTimeMillis(),
        idempotencyKey: String? = null,
        durationMs: Long = 0L,
    ): MomentUploadRequest {
        val isAudio = !mediaBase64.isNullOrBlank() && mimeType?.startsWith("audio/") == true
        val isImage = !mediaBase64.isNullOrBlank() && mimeType?.startsWith("image/") == true
        val resolvedKind = when {
            isImage -> "image"
            isAudio -> "audio"
            else -> "text"
        }
        val locationPayload = locationSnapshot?.takeIf {
            entry.locationLabel.isNotBlank() && it.available && (it.latitude != 0.0 || it.longitude != 0.0)
        }?.let {
            MomentLocationPayload(
                latitude = it.latitude,
                longitude = it.longitude,
                coordSystem = it.coordSystem.ifBlank { "wgs84" },
                label = entry.locationLabel.ifBlank { it.resolvedPreview },
            )
        }
        val audioDurationSec = if (isAudio && durationMs > 0L) {
            kotlin.math.round((durationMs / 1000.0) * 10.0) / 10.0
        } else {
            null
        }
        return MomentUploadRequest(
            kind = resolvedKind,
            caption = buildMomentCaption(entry),
            mediaBase64 = mediaBase64,
            mimeType = mimeType,
            durationMs = if (isAudio) durationMs.coerceAtLeast(0L) else 0L,
            durationSeconds = audioDurationSec,
            capturedAt = (entry.effectiveUpdatedAtMs.takeIf { it > 0L } ?: nowMs) / 1000.0,
            location = locationPayload,
            weatherHint = entry.weatherLabel.trim().takeIf { locationPayload != null }.orEmpty(),
            pinToMap = false,
            deliverToChat = true,
            idempotencyKey = idempotencyKey?.takeIf { it.isNotBlank() },
            mediaType = when {
                isImage -> "image"
                isAudio -> "audio"
                else -> null
            },
            audioBase64 = if (isAudio) mediaBase64 else null,
            audioDurationSec = audioDurationSec,
            transcript = null,
        )
    }
}

/**
 * Local storage & media manager for Botanical Notebook (`filesDir/notes_media/`).
 * Keeps decoded bitmaps & uploaded payloads strictly bounded so memory remains lean on all devices.
 */
object NotebookMediaStorage {

    private const val MEDIA_DIR_NAME = "notes_media"
    private const val MAX_PHOTO_EDGE_PX = 1440
    private const val MAX_UPLOAD_BYTES = 3 * 1024 * 1024 // 3 MB ceiling

    fun mediaDir(context: Context): File =
        File(context.filesDir, MEDIA_DIR_NAME).apply { mkdirs() }

    suspend fun copyPickedPhotoToLocal(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sample > MAX_PHOTO_EDGE_PX) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return@runCatching null
            val outFile = File.createTempFile("note_img_", ".jpg", mediaDir(context))
            try {
                FileOutputStream(outFile).use { fos ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 86, fos))
                }
                check(outFile.length() > 0)
                outFile.absolutePath
            } catch (failure: Exception) {
                outFile.delete()
                throw failure
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

    fun newVoiceMemoFile(context: Context): File =
        File(mediaDir(context), "note_voice_" + java.util.UUID.randomUUID() + ".m4a")

    suspend fun encodeAttachmentForMoment(
        imagePath: String,
        audioPath: String,
    ): Pair<String, String>? {
        if (imagePath.isBlank() && audioPath.isBlank()) return null
        return withContext(Dispatchers.IO) {
            val imgFile = imagePath.trim().removePrefix("file://").takeIf { it.isNotBlank() }?.let(::File)
            if (imgFile != null && imgFile.exists() && imgFile.length() in 1L..MAX_UPLOAD_BYTES.toLong()) {
                val encoded = runCatching {
                    Base64.encodeToString(imgFile.readBytes(), Base64.NO_WRAP)
                }.getOrNull()
                if (!encoded.isNullOrBlank()) return@withContext encoded to "image/jpeg"
            }
            val audioFile = audioPath.trim().removePrefix("file://").takeIf { it.isNotBlank() }?.let(::File)
            if (audioFile != null && audioFile.exists() && audioFile.length() in 1L..MAX_UPLOAD_BYTES.toLong()) {
                val encoded = runCatching {
                    Base64.encodeToString(audioFile.readBytes(), Base64.NO_WRAP)
                }.getOrNull()
                if (!encoded.isNullOrBlank()) return@withContext encoded to "audio/mp4"
            }
            null
        }
    }

    fun deleteLocalFileSafely(path: String) {
        val clean = path.trim().removePrefix("file://")
        if (clean.isBlank()) return
        runCatching {
            val f = File(clean)
            if (f.exists() && f.parentFile?.name == MEDIA_DIR_NAME) {
                f.delete()
            }
        }
    }
}

/**
 * Safe, lifecycle-friendly `.m4a` AAC voice memo recorder & player for [NoteEditorScreen].
 */
class NoteVoiceMemoController(
    private val context: Context,
) {
    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null
    private var recordingFile: File? = null

    fun startRecording(): File? {
        stopPlayback()
        stopRecording(deletePartial = true)
        val outFile = NotebookMediaStorage.newVoiceMemoFile(context)
        return runCatching {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(64_000)
            mr.setAudioSamplingRate(24_000)
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            recordingFile = outFile
            outFile
        }.getOrElse {
            runCatching { outFile.delete() }
            null
        }
    }

    fun stopRecording(deletePartial: Boolean = false): String? {
        val file = recordingFile
        recordingFile = null
        val mr = recorder
        recorder = null
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.reset() }
            runCatching { mr.release() }
        }
        if (deletePartial || file == null || !file.exists() || file.length() <= 0L) {
            runCatching { file?.delete() }
            return null
        }
        return file.absolutePath
    }

    fun startPlayback(path: String, onCompletion: () -> Unit): Boolean {
        stopPlayback()
        val file = File(path.removePrefix("file://"))
        if (!file.exists() || file.length() <= 0L) return false
        return runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                    onCompletion()
                }
                prepare()
                start()
            }
            player = mp
            true
        }.getOrDefault(false)
    }

    fun stopPlayback() {
        val mp = player
        player = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
    }

    fun release() {
        stopRecording(deletePartial = false)
        stopPlayback()
    }
}
