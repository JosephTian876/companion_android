package com.companion.space.data.repository.impl

import android.content.Context
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.sync.OfflineOutboxSyncWorker
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalJournalRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val diaryEntryDao: DiaryEntryDao,
    private val anniversaryDao: AnniversaryDao,
) : LocalJournalRepository {

    override val diaryEntries: Flow<List<DiaryEntry>> =
        diaryEntryDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun addDiaryEntry(entry: DiaryEntry) {
        diaryEntryDao.upsert(DiaryEntryEntity.fromDomain(entry))
    }

    override suspend fun getById(id: Long): DiaryEntry? =
        diaryEntryDao.getById(id)?.toDomain()

    private val writes = Mutex()

    override suspend fun saveDraftOnce(entry: DiaryEntry): Long = writes.withLock {
        diaryEntryDao.findId(entry.stableId) ?: diaryEntryDao.insert(DiaryEntryEntity.fromDomain(entry))
    }

    override suspend fun upsert(entry: DiaryEntry): Long = writes.withLock {
        val entity = DiaryEntryEntity.fromDomain(entry)
        if (entry.id == 0L) return@withLock diaryEntryDao.insert(entity)
        val previous = checkNotNull(diaryEntryDao.getById(entry.id))
        check(previous.stableId == entry.stableId && diaryEntryDao.updateExisting(entity) == 1)
        releaseUnusedMedia(previous)
        entry.id
    }

    private suspend fun releaseUnusedMedia(previous: DiaryEntryEntity) = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "notes_media").canonicalFile
        for (path in setOf(previous.imageUri, previous.audioUri)) {
            if (path.isBlank()) continue
            val file = runCatching { File(path.removePrefix("file://")).canonicalFile }.getOrNull() ?: continue
            if (file.parentFile != root || !file.isFile) continue
            val referenced = runCatching {
                diaryEntryDao.attachmentInUse(file.path) || diaryEntryDao.attachmentInUse("file://" + file.path)
            }.getOrDefault(true)
            if (!referenced) file.delete()
        }
    }

    override fun search(query: String): Flow<List<DiaryEntry>> {
        val clean = query.trim()
        val literal = clean.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        val source = if (clean.isEmpty()) diaryEntryDao.observeAll() else diaryEntryDao.search(literal)
        return source.map { list -> list.map { it.toDomain() } }
    }

    override suspend fun togglePin(id: Long, pinned: Boolean) {
        diaryEntryDao.togglePin(id = id, pinned = pinned, updatedAtMs = System.currentTimeMillis())
    }

    override suspend fun markSynced(id: Long, momentId: String, syncedAtMs: Long) {
        diaryEntryDao.markSynced(
            id = id,
            momentId = momentId.ifBlank { "mom_$syncedAtMs" },
            syncedAtMs = syncedAtMs,
        )
    }

    override suspend fun markPendingSync(id: Long, updatedAtMs: Long) {
        diaryEntryDao.markPendingSync(id = id, updatedAtMs = updatedAtMs)
        OfflineOutboxSyncWorker.enqueue(context)
    }

    override fun observePendingSync(): Flow<List<DiaryEntry>> =
        diaryEntryDao.observePendingSync().map { list -> list.map { it.toDomain() } }

    override suspend fun getPendingSync(): List<DiaryEntry> =
        diaryEntryDao.getPendingSync().map { it.toDomain() }

    override suspend fun deleteById(id: Long) = writes.withLock {
        val previous = diaryEntryDao.getById(id) ?: return@withLock
        diaryEntryDao.deleteById(id)
        releaseUnusedMedia(previous)
    }

    override suspend fun seedInitialAnniversariesIfEmpty() {
        if (anniversaryDao.count() > 0) {
            anniversaryDao.getAll().firstOrNull()?.let { first ->
                WidgetStateStore.updateNextAnniversary(context, first.title, first.targetDateIso)
            }
            return
        }
        val todayIso = LocalDate.now().toString()
        val initial = AnniversaryEntity(
            title = "相遇在陪伴空间",
            targetDateIso = todayIso,
            emoji = "🌿",
            note = "从今天开始，记录每一次温暖同行。",
        )
        anniversaryDao.upsert(initial)
        WidgetStateStore.updateNextAnniversary(context, initial.title, initial.targetDateIso)
    }
}
