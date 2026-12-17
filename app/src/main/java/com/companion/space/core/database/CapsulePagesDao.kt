package com.companion.space.core.database

import androidx.room.Dao
import androidx.room.Query

/** Keyset pages avoid keeping entire journal and activity histories in memory for export. */
@Dao
interface CapsulePagesDao {
    @Query("SELECT * FROM diary_entries WHERE id > :after ORDER BY id LIMIT :count")
    suspend fun diaries(after: Long, count: Int): List<DiaryEntryEntity>

    @Query("SELECT * FROM anniversaries WHERE id > :after ORDER BY id LIMIT :count")
    suspend fun anniversaries(after: Long, count: Int): List<AnniversaryEntity>

    @Query("SELECT * FROM game_stats WHERE (:after IS NULL OR game_type > :after) ORDER BY game_type LIMIT :count")
    suspend fun stats(after: String?, count: Int): List<GameStatsEntity>

    @Query("SELECT * FROM local_books WHERE id > :after ORDER BY id LIMIT :count")
    suspend fun books(after: Long, count: Int): List<LocalBookEntity>

    @Query("SELECT * FROM saved_places WHERE id > :after ORDER BY id LIMIT :count")
    suspend fun places(after: Long, count: Int): List<SavedPlaceEntity>

    @Query("SELECT * FROM moment_history WHERE id > :after ORDER BY id LIMIT :count")
    suspend fun moments(after: Long, count: Int): List<MomentHistoryEntity>
}
