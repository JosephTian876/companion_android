package com.companion.space.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedPlaceDao {
    @Query("SELECT * FROM saved_places ORDER BY id ASC")
    fun observeAll(): Flow<List<SavedPlaceEntity>>

    @Query("SELECT * FROM saved_places ORDER BY id ASC")
    suspend fun getAll(): List<SavedPlaceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SavedPlaceEntity): Long

    @Query("DELETE FROM saved_places WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface LocationTrailDao {
    @Query("SELECT * FROM location_trail WHERE recorded_at_ms >= :sinceMs ORDER BY recorded_at_ms DESC LIMIT :limit")
    fun observeSince(sinceMs: Long, limit: Int = 200): Flow<List<LocationTrailEntity>>

    @Query("SELECT * FROM location_trail WHERE recorded_at_ms >= :sinceMs ORDER BY recorded_at_ms DESC LIMIT :limit")
    suspend fun getRecent(sinceMs: Long, limit: Int = 50): List<LocationTrailEntity>

    @Query("SELECT * FROM location_trail ORDER BY recorded_at_ms DESC LIMIT 1")
    suspend fun getLatest(): LocationTrailEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: LocationTrailEntity): Long

    @Query(
        "UPDATE location_trail SET latitude = :latitude, longitude = :longitude, " +
            "accuracy_meters = :accuracyMeters, address_label = :addressLabel, " +
            "motion_state = :motionState, recorded_at_ms = :recordedAtMs WHERE id = :id"
    )
    suspend fun updatePoint(
        id: Long,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        addressLabel: String,
        motionState: String,
        recordedAtMs: Long,
    )

    @Query(
        "UPDATE location_trail SET address_label = :label WHERE id = :id " +
            "AND recorded_at_ms = :captured AND address_label = :previous"
    )
    suspend fun updateAddressLabel(id: Long, captured: Long, previous: String, label: String): Int

    @Query("DELETE FROM location_trail WHERE recorded_at_ms < :beforeMs")
    suspend fun pruneOlderThan(beforeMs: Long)

    @Query("DELETE FROM location_trail")
    suspend fun clearAll()
}

@Dao
interface DiaryEntryDao {
    @Query("SELECT id FROM diary_entries WHERE stable_id = :stableId LIMIT 1")
    suspend fun findId(stableId: String): Long?


    @Query("SELECT * FROM diary_entries ORDER BY is_pinned DESC, updated_at_ms DESC, created_at_ms DESC")
    fun observeAll(): Flow<List<DiaryEntryEntity>>

    @Query("SELECT * FROM diary_entries ORDER BY created_at_ms ASC")
    suspend fun getAll(): List<DiaryEntryEntity>

    @Query("SELECT * FROM diary_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DiaryEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DiaryEntryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DiaryEntryEntity): Long

    @Query(
        "SELECT * FROM diary_entries " +
            "WHERE title LIKE '%' || :query || '%' ESCAPE '!' " +
            "OR content LIKE '%' || :query || '%' ESCAPE '!' " +
            "OR tags_csv LIKE '%' || :query || '%' ESCAPE '!' " +
            "OR location_label LIKE '%' || :query || '%' ESCAPE '!' " +
            "OR weather_label LIKE '%' || :query || '%' ESCAPE '!' " +
            "ORDER BY is_pinned DESC, updated_at_ms DESC, created_at_ms DESC"
    )
    fun search(query: String): Flow<List<DiaryEntryEntity>>

    @Query("UPDATE diary_entries SET is_pinned = :pinned, updated_at_ms = :updatedAtMs WHERE id = :id")
    suspend fun togglePin(id: Long, pinned: Boolean, updatedAtMs: Long)

    @Query(
        "UPDATE diary_entries SET synced_at_ms = :syncedAtMs, sync_moment_id = :momentId, " +
            "is_draft = 0, updated_at_ms = :syncedAtMs WHERE id = :id"
    )
    suspend fun markSynced(id: Long, momentId: String, syncedAtMs: Long)

    @Query(
        "UPDATE diary_entries SET sync_moment_id = 'pending', synced_at_ms = 0, " +
            "is_draft = 0, updated_at_ms = :updatedAtMs WHERE id = :id"
    )
    suspend fun markPendingSync(id: Long, updatedAtMs: Long)

    @Query(
        "UPDATE diary_entries SET sync_moment_id = '', synced_at_ms = 0, " +
            "updated_at_ms = :updatedAtMs WHERE id = :id"
    )
    suspend fun clearPendingSync(id: Long, updatedAtMs: Long)

    @Query(
        "SELECT * FROM diary_entries WHERE sync_moment_id = 'pending' AND synced_at_ms = 0 " +
            "ORDER BY updated_at_ms DESC"
    )
    fun observePendingSync(): Flow<List<DiaryEntryEntity>>

    @Query(
        "SELECT * FROM diary_entries WHERE sync_moment_id = 'pending' AND synced_at_ms = 0 " +
            "ORDER BY updated_at_ms ASC"
    )
    suspend fun getPendingSync(): List<DiaryEntryEntity>

    @Query(
        "SELECT EXISTS(SELECT 1 FROM diary_entries WHERE image_uri = :path OR audio_uri = :path) " +
            "OR EXISTS(SELECT 1 FROM local_books WHERE local_path = :path)"
    )
    suspend fun attachmentInUse(path: String): Boolean

    @Query(
        "SELECT id FROM diary_entries WHERE share_pairing = :pairing AND sync_moment_id = 'pending' " +
            "AND share_id != '' AND id > :after ORDER BY id LIMIT :limit"
    )
    suspend fun pendingIds(pairing: String, after: Long, limit: Int): List<Long>

    @Query(
        "UPDATE diary_entries SET share_pairing = :pairing, share_id = :key, share_payload = :payload, " +
            "delivery = 'queued', sync_moment_id = 'pending', synced_at_ms = 0, is_draft = 0 " +
            "WHERE id = :id AND stable_id = :stableId AND updated_at_ms = :version AND share_id = ''"
    )
    suspend fun queueShare(id: Long, stableId: String, version: Long, pairing: String, key: String, payload: String): Int

    @Query(
        "UPDATE diary_entries SET delivery = :state WHERE id = :id AND share_id = :key " +
            "AND sync_moment_id = 'pending'"
    )
    suspend fun setDelivery(id: Long, key: String, state: String): Int

    @Query(
        "UPDATE diary_entries SET delivery = :state, sync_moment_id = :momentId, synced_at_ms = :syncedAt, " +
            "share_id = '', share_payload = '', share_pairing = '' WHERE id = :id AND share_id = :key"
    )
    suspend fun finishShare(id: Long, key: String, state: String, momentId: String, syncedAt: Long): Int

    @Query(
        "UPDATE diary_entries SET delivery = 'paused', sync_moment_id = '', share_id = '', " +
            "share_payload = '', share_pairing = '' WHERE id = :id AND share_id = :key AND delivery IN ('queued', 'checking')"
    )
    suspend fun cancelShare(id: Long, key: String): Int

    @androidx.room.Update
    suspend fun updateExisting(entity: DiaryEntryEntity): Int

    @Query("DELETE FROM diary_entries WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface AnniversaryDao {
    @Query("SELECT * FROM anniversaries ORDER BY target_date_iso ASC, id ASC")
    fun observeAll(): Flow<List<AnniversaryEntity>>

    @Query("SELECT * FROM anniversaries ORDER BY target_date_iso ASC, id ASC")
    suspend fun getAll(): List<AnniversaryEntity>

    @Query("SELECT COUNT(*) FROM anniversaries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<AnniversaryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AnniversaryEntity): Long

    @Query("SELECT * FROM anniversaries WHERE id = :id")
    suspend fun getById(id: Long): AnniversaryEntity?

    @Transaction
    suspend fun saveIfUnchanged(original: AnniversaryEntity, edited: AnniversaryEntity): Boolean {
        require(original.id == edited.id)
        if (original.id != 0L && getById(original.id) != original) return false
        return upsert(edited) > 0
    }

    @Transaction
    suspend fun seedIfEmpty(initial: AnniversaryEntity): Boolean {
        if (count() != 0) return false
        upsert(initial)
        return true
    }
}

@Dao
interface GameStatsDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun claimRound(round: GameRoundEntity): Long

    @Query("SELECT outcome FROM game_rounds WHERE identity = :identity")
    suspend fun roundOutcome(identity: String): String?

    @Transaction
    suspend fun recordRound(
        identity: String,
        type: String,
        title: String,
        outcome: String,
        roundNumber: Int = 1,
        roomId: String = "",
    ): String {
        require(identity.isNotBlank() && outcome in setOf("win", "loss", "draw"))
        val nowMs = System.currentTimeMillis()
        if (claimRound(
                GameRoundEntity(
                    identity = identity,
                    outcome = outcome,
                    roundNumber = roundNumber.coerceAtLeast(1),
                    roomId = roomId.trim(),
                    recordedAtMs = nowMs,
                ),
            ) < 0
        ) {
            return checkNotNull(roundOutcome(identity))
        }
        val previous = getByType(type)
        upsert(
            GameStatsEntity(
                gameType = type,
                gameTitle = title.ifBlank { previous?.gameTitle ?: type },
                userWins = (previous?.userWins ?: 0) + if (outcome == "win") 1 else 0,
                companionWins = (previous?.companionWins ?: 0) + if (outcome == "loss") 1 else 0,
                draws = (previous?.draws ?: 0) + if (outcome == "draw") 1 else 0,
                lastPlayedAtMs = nowMs,
            ),
        )
        return outcome
    }


    @Query("SELECT * FROM game_stats ORDER BY last_played_at_ms DESC")
    fun observeAll(): Flow<List<GameStatsEntity>>

    @Query("SELECT * FROM game_stats ORDER BY last_played_at_ms DESC")
    suspend fun getAll(): List<GameStatsEntity>

    @Query("SELECT * FROM game_stats WHERE game_type = :gameType LIMIT 1")
    suspend fun getByType(gameType: String): GameStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GameStatsEntity)
}

@Dao
interface WatchResumeDao {
    @Query("SELECT * FROM watch_resume ORDER BY updated_at_ms DESC LIMIT 1")
    fun observeLatest(): Flow<WatchResumeEntity?>

    @Query("SELECT * FROM watch_resume WHERE media_url = :mediaUrl LIMIT 1")
    suspend fun getByUrl(mediaUrl: String): WatchResumeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchResumeEntity)
}

@Dao
interface LocalBookDao {
    @Query("SELECT * FROM local_books ORDER BY updated_at_ms DESC")
    fun observeAll(): Flow<List<LocalBookEntity>>

    @Query("SELECT * FROM local_books ORDER BY updated_at_ms DESC")
    suspend fun getAll(): List<LocalBookEntity>

    @Query("SELECT * FROM local_books WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): LocalBookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LocalBookEntity): Long

    @Query(
        "UPDATE local_books SET chapter_title = :chapterTitle, paragraph_index = :paragraphIndex, " +
            "updated_at_ms = :updatedAtMs WHERE id = :bookId"
    )
    suspend fun updateProgress(
        bookId: Long,
        chapterTitle: String,
        paragraphIndex: Int,
        updatedAtMs: Long,
    )

    @Query(
        "UPDATE local_books SET synced_to_server = 1, sync_pairing = :pairing, server_book_id = :remoteId " +
            "WHERE id = :bookId AND local_path = :path",
    )
    suspend fun markSynced(bookId: Long, path: String, pairing: String, remoteId: String): Int
}

@Dao
interface MomentHistoryDao {
    @Query("SELECT * FROM moment_history ORDER BY created_at_ms DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<MomentHistoryEntity>>

    @Query("SELECT * FROM moment_history ORDER BY created_at_ms ASC")
    suspend fun getAll(): List<MomentHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MomentHistoryEntity): Long
}

@Dao
interface GeofenceEventDao {
    @Query("SELECT * FROM geofence_events WHERE occurred_at_ms >= :sinceMs ORDER BY occurred_at_ms DESC LIMIT :limit")
    fun observeSince(sinceMs: Long, limit: Int = 100): Flow<List<GeofenceEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: GeofenceEventEntity): Long

    @Query("DELETE FROM geofence_events WHERE occurred_at_ms < :beforeMs")
    suspend fun pruneOlderThan(beforeMs: Long)

    @Query("DELETE FROM geofence_events")
    suspend fun clearAll()
}

@Dao
interface PendingTravelEventDao {
    @Query("SELECT * FROM pending_travel_events WHERE id > :after ORDER BY id LIMIT 40")
    suspend fun afterId(after: Long): List<PendingTravelEventEntity>

    @Query("SELECT * FROM saved_places WHERE id = :id")
    suspend fun currentPlace(id: Long): SavedPlaceEntity?

    @Query("SELECT * FROM pending_travel_events WHERE pairing_id = :pairing ORDER BY occurred_at_ms, id LIMIT :limit")
    suspend fun pendingForPairing(pairing: String, limit: Int): List<PendingTravelEventEntity>

    @Query("SELECT COUNT(*) FROM pending_travel_events WHERE pairing_id = :pairing")
    suspend fun countForPairing(pairing: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM pending_travel_events WHERE id = :id)")
    suspend fun contains(id: Long): Boolean


    @Query("SELECT COUNT(*) FROM pending_travel_events")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_travel_events")
    suspend fun count(): Int

    @Query("SELECT * FROM pending_travel_events ORDER BY occurred_at_ms ASC, id ASC LIMIT :limit")
    suspend fun getPending(limit: Int = 50): List<PendingTravelEventEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(entity: PendingTravelEventEntity): Long

    @Query(
        "UPDATE pending_travel_events SET retry_count = :retryCount, last_attempt_at_ms = :attemptAtMs WHERE id = :id"
    )
    suspend fun markAttemptFailed(id: Long, retryCount: Int, attemptAtMs: Long)

    @Query("DELETE FROM pending_travel_events WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_travel_events WHERE event_id = :eventId")
    suspend fun deleteByEventId(eventId: String)

    @Query("DELETE FROM pending_travel_events WHERE occurred_at_ms < :beforeMs OR retry_count >= :maxRetries")
    suspend fun pruneExpired(beforeMs: Long, maxRetries: Int = 12)

    @Query("DELETE FROM pending_travel_events")
    suspend fun clearAll()
}
