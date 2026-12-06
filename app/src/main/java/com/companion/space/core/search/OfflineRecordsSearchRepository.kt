package com.companion.space.core.search

import androidx.compose.runtime.Immutable
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.SavedPlaceDao
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.SavedPlace
import com.companion.space.ui.navigation.AppDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

enum class OfflineRecordKind(val badge: String, val emoji: String) {
    DIARY("陪伴手记", "📝"),
    ANNIVERSARY("纪念日", "🎂"),
    LOCAL_BOOK("本地书架", "📖"),
    SAVED_PLACE("常用地点", "📍"),
    MOMENT_HISTORY("分享此刻", "📷"),
}

@Immutable
data class OfflineRecordSearchItem(
    val id: String,
    val kind: OfflineRecordKind,
    val title: String,
    val subtitle: String,
    val emoji: String,
    val destination: SearchDestination,
)

data class OfflineRecordsSnapshot(
    val diaries: List<DiaryEntry> = emptyList(),
    val anniversaries: List<AnniversaryItem> = emptyList(),
    val books: List<LocalBookRecord> = emptyList(),
    val places: List<SavedPlace> = emptyList(),
    val moments: List<MomentHistoryRecord> = emptyList(),
) {
    val totalCount: Int
        get() = diaries.size + anniversaries.size + books.size + places.size + moments.size
}

/**
 * 100% local offline search across 5 existing Room v5 personal tables
 * (diary entries, anniversaries, local books, saved places, moment history)
 * with ZERO Room schema changes and ZERO network requests.
 */
@Singleton
class OfflineRecordsSearchRepository private constructor(
    private val snapshotLoader: suspend () -> OfflineRecordsSnapshot,
) {
    @Inject
    constructor(
        diaryEntryDao: DiaryEntryDao,
        anniversaryDao: AnniversaryDao,
        localBookDao: LocalBookDao,
        savedPlaceDao: SavedPlaceDao,
        momentHistoryDao: MomentHistoryDao,
    ) : this(
        snapshotLoader = {
            withContext(Dispatchers.IO) {
                val diaries = runCatching { diaryEntryDao.observeAll().first().map { it.toDomain() } }
                    .getOrDefault(emptyList())
                val anniversaries = runCatching { anniversaryDao.getAll().map { it.toDomain() } }
                    .getOrDefault(emptyList())
                val books = runCatching { localBookDao.observeAll().first().map { it.toDomain() } }
                    .getOrDefault(emptyList())
                val places = runCatching { savedPlaceDao.getAll().map { it.toDomain() } }
                    .getOrDefault(emptyList())
                val moments = runCatching { momentHistoryDao.observeRecent(limit = 50).first().map { it.toDomain() } }
                    .getOrDefault(emptyList())
                OfflineRecordsSnapshot(
                    diaries = diaries,
                    anniversaries = anniversaries,
                    books = books,
                    places = places,
                    moments = moments,
                )
            }
        },
    )

    suspend fun loadSnapshot(): OfflineRecordsSnapshot = snapshotLoader()

    suspend fun searchNow(
        rawQuery: String,
        limit: Int = 15,
    ): List<SearchHit<OfflineRecordSearchItem>> {
        val snapshot = loadSnapshot()
        return withContext(Dispatchers.Default) {
            buildEngine(snapshot).search(rawQuery = rawQuery, limit = limit)
        }
    }

    fun buildEngine(snapshot: OfflineRecordsSnapshot): CompanionSearchEngine<OfflineRecordSearchItem> {
        val docs = ArrayList<SearchDocument<OfflineRecordSearchItem>>(snapshot.totalCount)

        snapshot.diaries.forEach { entry ->
            val title = entry.title.trim().ifBlank {
                entry.content.trim().lineSequence().firstOrNull()?.take(18)?.ifBlank { "陪伴手记" } ?: "陪伴手记"
            }
            val snippet = entry.content.trim().replace('\n', ' ').take(48)
            val subtitle = listOf(snippet, entry.locationLabel.trim(), entry.weatherLabel.trim())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "本机离线手记" }
            val synonyms = buildList {
                add("手记")
                add("日记")
                if (entry.moodEmoji.isNotBlank()) add(entry.moodEmoji)
                entry.tagsCsv.split(',', '，', ' ').map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
                if (entry.locationLabel.isNotBlank()) add(entry.locationLabel.trim())
                if (entry.weatherLabel.isNotBlank()) add(entry.weatherLabel.trim())
            }
            val item = OfflineRecordSearchItem(
                id = "rec_diary_${entry.id}",
                kind = OfflineRecordKind.DIARY,
                title = title,
                subtitle = subtitle,
                emoji = entry.moodEmoji.ifBlank { OfflineRecordKind.DIARY.emoji },
                destination = SearchDestination.OfflineNote(entry.id),
            )
            docs += SearchDocument(
                id = item.id,
                payload = item,
                title = title,
                subtitle = subtitle,
                groupLabel = OfflineRecordKind.DIARY.badge,
                groupOrder = 0,
                synonyms = synonyms,
                priorityBoost = if (entry.isPinned) 25 else 0,
            )
        }

        snapshot.anniversaries.forEach { ann ->
            val title = ann.title.trim().ifBlank { "纪念日" }
            val subtitle = listOf(ann.targetDateIso.trim(), ann.note.trim())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "纪念日提醒" }
            val item = OfflineRecordSearchItem(
                id = "rec_ann_${ann.id}",
                kind = OfflineRecordKind.ANNIVERSARY,
                title = title,
                subtitle = subtitle,
                emoji = ann.emoji.ifBlank { OfflineRecordKind.ANNIVERSARY.emoji },
                destination = SearchDestination.HomeSignal(HomeQuickSignal.ANNIVERSARIES),
            )
            docs += SearchDocument(
                id = item.id,
                payload = item,
                title = title,
                subtitle = subtitle,
                groupLabel = OfflineRecordKind.ANNIVERSARY.badge,
                groupOrder = 1,
                synonyms = listOf("纪念日", "倒数日", ann.targetDateIso.trim(), ann.note.trim()).filter { it.isNotBlank() },
            )
        }

        snapshot.books.forEach { book ->
            val title = book.title.trim().ifBlank { book.fileName.trim().ifBlank { "本地书籍" } }
            val subtitle = listOf(book.chapterTitle.trim(), book.fileName.trim())
                .filter { it.isNotBlank() && it != title }
                .joinToString(" · ")
                .ifBlank { "一起读本地书架" }
            val item = OfflineRecordSearchItem(
                id = "rec_book_${book.id}",
                kind = OfflineRecordKind.LOCAL_BOOK,
                title = title,
                subtitle = subtitle,
                emoji = OfflineRecordKind.LOCAL_BOOK.emoji,
                destination = SearchDestination.OfflineBook(book.id),
            )
            docs += SearchDocument(
                id = item.id,
                payload = item,
                title = title,
                subtitle = subtitle,
                groupLabel = OfflineRecordKind.LOCAL_BOOK.badge,
                groupOrder = 2,
                synonyms = listOf("电子书", "书架", "一起读", book.fileName.trim(), book.chapterTitle.trim())
                    .filter { it.isNotBlank() },
            )
        }

        snapshot.places.forEach { place ->
            val title = place.name.trim().ifBlank { "常用地点" }
            val subtitle = listOf(place.parentName.trim(), place.aliases.joinToString(" / "))
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "常用地点与省电围栏" }
            val item = OfflineRecordSearchItem(
                id = "rec_place_${place.id}",
                kind = OfflineRecordKind.SAVED_PLACE,
                title = title,
                subtitle = subtitle,
                emoji = OfflineRecordKind.SAVED_PLACE.emoji,
                destination = SearchDestination.HomeSignal(HomeQuickSignal.SAVED_PLACES),
            )
            docs += SearchDocument(
                id = item.id,
                payload = item,
                title = title,
                subtitle = subtitle,
                groupLabel = OfflineRecordKind.SAVED_PLACE.badge,
                groupOrder = 3,
                synonyms = buildList {
                    add("常用地点")
                    add("地点")
                    addAll(place.aliases)
                    if (place.parentName.isNotBlank()) add(place.parentName.trim())
                    if (place.kind.isNotBlank()) add(place.kind.trim())
                },
            )
        }

        snapshot.moments.forEach { moment ->
            val caption = moment.caption.trim()
            if (caption.isBlank() && moment.locationLabel.isBlank()) return@forEach
            val title = caption.ifBlank { "分享此刻" }.take(28)
            val subtitle = listOf(moment.locationLabel.trim(), moment.kind.trim())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "此刻回忆" }
            val item = OfflineRecordSearchItem(
                id = "rec_moment_${moment.id}",
                kind = OfflineRecordKind.MOMENT_HISTORY,
                title = title,
                subtitle = subtitle,
                emoji = OfflineRecordKind.MOMENT_HISTORY.emoji,
                destination = SearchDestination.AppRoute({ mapOn ->
                    if (!mapOn) AppDestination.MOMENTS_TAB else AppDestination.NOTEBOOK
                }),
            )
            docs += SearchDocument(
                id = item.id,
                payload = item,
                title = title,
                subtitle = subtitle,
                groupLabel = OfflineRecordKind.MOMENT_HISTORY.badge,
                groupOrder = 4,
                synonyms = listOf("此刻", "分享此刻", moment.locationLabel.trim()).filter { it.isNotBlank() },
            )
        }

        return CompanionSearchEngine(docs)
    }

    companion object {
        fun createForTest(snapshot: OfflineRecordsSnapshot): OfflineRecordsSearchRepository =
            OfflineRecordsSearchRepository(snapshotLoader = { snapshot })
    }
}
