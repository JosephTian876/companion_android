package com.companion.space.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GeofenceTransitionRecord
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.WatchResumeRecord

@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "kind") val kind: String = "custom",
    @ColumnInfo(name = "latitude") val latitude: Double,
    @ColumnInfo(name = "longitude") val longitude: Double,
    @ColumnInfo(name = "radius_meters") val radiusMeters: Float = 150f,
    @ColumnInfo(name = "aliases_csv") val aliasesCsv: String = "",
    @ColumnInfo(name = "parent_name", defaultValue = "") val parentName: String = "",
    @ColumnInfo(name = "coord_system", defaultValue = "wgs84") val coordSystem: String = "wgs84",
) {
    fun toDomain(): SavedPlace = SavedPlace(
        id = id,
        name = name,
        kind = kind,
        latitude = latitude,
        longitude = longitude,
        radiusMeters = radiusMeters,
        aliases = aliasesCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(8),
        parentName = parentName,
        coordSystem = coordSystem.ifBlank { "wgs84" },
    )

    companion object {
        fun fromDomain(model: SavedPlace): SavedPlaceEntity = SavedPlaceEntity(
            id = model.id,
            name = model.name,
            kind = model.kind,
            latitude = model.latitude,
            longitude = model.longitude,
            radiusMeters = model.radiusMeters,
            aliasesCsv = model.aliases.take(8).joinToString(","),
            parentName = model.parentName.trim(),
            coordSystem = model.coordSystem.ifBlank { "wgs84" },
        )
    }
}

@Entity(
    tableName = "geofence_events",
    indices = [Index(value = ["occurred_at_ms"])],
)
data class GeofenceEventEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "place_name") val placeName: String,
    @ColumnInfo(name = "place_kind") val placeKind: String = "custom",
    @ColumnInfo(name = "event_type") val eventType: String,
    @ColumnInfo(name = "latitude") val latitude: Double,
    @ColumnInfo(name = "longitude") val longitude: Double,
    @ColumnInfo(name = "occurred_at_ms") val occurredAtMs: Long,
) {
    fun toDomain(): GeofenceTransitionRecord = GeofenceTransitionRecord(
        id = id,
        placeName = placeName,
        placeKind = placeKind,
        eventType = eventType,
        latitude = latitude,
        longitude = longitude,
        occurredAtMs = occurredAtMs,
    )

    companion object {
        fun fromDomain(model: GeofenceTransitionRecord): GeofenceEventEntity = GeofenceEventEntity(
            id = model.id,
            placeName = model.placeName,
            placeKind = model.placeKind,
            eventType = model.eventType,
            latitude = model.latitude,
            longitude = model.longitude,
            occurredAtMs = model.occurredAtMs,
        )
    }
}

@Entity(
    tableName = "location_trail",
    indices = [Index(value = ["recorded_at_ms"])],
)
data class LocationTrailEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "latitude") val latitude: Double,
    @ColumnInfo(name = "longitude") val longitude: Double,
    @ColumnInfo(name = "coord_system") val coordSystem: String,
    @ColumnInfo(name = "provider") val provider: String,
    @ColumnInfo(name = "accuracy_meters") val accuracyMeters: Float,
    @ColumnInfo(name = "address_label") val addressLabel: String,
    @ColumnInfo(name = "motion_state") val motionState: String,
    @ColumnInfo(name = "recorded_at_ms") val recordedAtMs: Long,
    @ColumnInfo(name = "first_recorded_at_ms", defaultValue = "0") val firstRecordedAtMs: Long = recordedAtMs,
) {
    fun toDomain(): LocationTrailPoint = LocationTrailPoint(
        id = id,
        latitude = latitude,
        longitude = longitude,
        coordSystem = coordSystem,
        provider = provider,
        accuracyMeters = accuracyMeters,
        addressLabel = addressLabel,
        motionState = motionState,
        recordedAtMs = recordedAtMs,
        firstRecordedAtMs = if (firstRecordedAtMs > 0L) firstRecordedAtMs else recordedAtMs,
    )

    companion object {
        fun fromDomain(model: LocationTrailPoint): LocationTrailEntity = LocationTrailEntity(
            id = model.id,
            latitude = model.latitude,
            longitude = model.longitude,
            coordSystem = model.coordSystem,
            provider = model.provider,
            accuracyMeters = model.accuracyMeters,
            addressLabel = model.addressLabel,
            motionState = model.motionState,
            recordedAtMs = model.recordedAtMs,
            firstRecordedAtMs = if (model.firstRecordedAtMs > 0L) model.firstRecordedAtMs else model.recordedAtMs,
        )
    }
}

@Entity(
    tableName = "diary_entries",
    indices = [
        Index(value = ["created_at_ms"]),
        Index(value = ["updated_at_ms"]),
        Index(value = ["stable_id"], unique = true),
    ],
)
data class DiaryEntryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "content") val content: String,
    @ColumnInfo(name = "mood_emoji") val moodEmoji: String = "🌿",
    @ColumnInfo(name = "author_role") val authorRole: String = "",
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long,
    @ColumnInfo(name = "updated_at_ms", defaultValue = "0") val updatedAtMs: Long = createdAtMs,
    @ColumnInfo(name = "tags_csv", defaultValue = "") val tagsCsv: String = "",
    @ColumnInfo(name = "weather_label", defaultValue = "") val weatherLabel: String = "",
    @ColumnInfo(name = "location_label", defaultValue = "") val locationLabel: String = "",
    @ColumnInfo(name = "image_uri", defaultValue = "") val imageUri: String = "",
    @ColumnInfo(name = "audio_uri", defaultValue = "") val audioUri: String = "",
    @ColumnInfo(name = "is_pinned", defaultValue = "0") val isPinned: Boolean = false,
    @ColumnInfo(name = "is_draft", defaultValue = "0") val isDraft: Boolean = false,
    @ColumnInfo(name = "synced_at_ms", defaultValue = "0") val syncedAtMs: Long = 0L,
    @ColumnInfo(name = "sync_moment_id", defaultValue = "") val syncMomentId: String = "",
    @ColumnInfo(name = "stable_id", defaultValue = "") val stableId: String = java.util.UUID.randomUUID().toString(),
    @ColumnInfo(name = "share_id", defaultValue = "") val shareId: String = "",
    @ColumnInfo(name = "share_pairing", defaultValue = "") val sharePairing: String = "",
    @ColumnInfo(name = "share_payload", defaultValue = "") val sharePayload: String = "",
    @ColumnInfo(name = "delivery", defaultValue = "") val delivery: String = "",
) {
    fun toDomain(): DiaryEntry = DiaryEntry(
        id = id,
        title = title,
        content = content,
        moodEmoji = moodEmoji,
        authorRole = authorRole,
        createdAtMs = createdAtMs,
        updatedAtMs = if (updatedAtMs > 0L) updatedAtMs else createdAtMs,
        tagsCsv = tagsCsv,
        weatherLabel = weatherLabel,
        locationLabel = locationLabel,
        imageUri = imageUri,
        audioUri = audioUri,
        isPinned = isPinned,
        isDraft = isDraft,
        syncedAtMs = syncedAtMs,
        syncMomentId = syncMomentId,
        stableId = stableId,
        delivery = delivery,
        sharePairing = sharePairing,
    )

    companion object {
        fun fromDomain(model: DiaryEntry): DiaryEntryEntity = DiaryEntryEntity(
            id = model.id,
            title = model.title,
            content = model.content,
            moodEmoji = model.moodEmoji,
            authorRole = model.authorRole,
            createdAtMs = model.createdAtMs,
            updatedAtMs = model.effectiveUpdatedAtMs,
            tagsCsv = model.tagsCsv.trim(),
            weatherLabel = model.weatherLabel.trim(),
            locationLabel = model.locationLabel.trim(),
            imageUri = model.imageUri.trim(),
            audioUri = model.audioUri.trim(),
            isPinned = model.isPinned,
            isDraft = model.isDraft,
            syncedAtMs = model.syncedAtMs,
            syncMomentId = model.syncMomentId.trim(),
            stableId = model.stableId,
            delivery = model.delivery,
        )
    }
}

@Entity(tableName = "anniversaries")
data class AnniversaryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "target_date_iso") val targetDateIso: String,
    @ColumnInfo(name = "emoji") val emoji: String = "✨",
    @ColumnInfo(name = "note") val note: String = "",
) {
    fun toDomain(): AnniversaryItem = AnniversaryItem(
        id = id,
        title = title,
        targetDateIso = targetDateIso,
        emoji = emoji,
        note = note,
    )

    companion object {
        fun fromDomain(model: AnniversaryItem): AnniversaryEntity = AnniversaryEntity(
            id = model.id,
            title = model.title,
            targetDateIso = model.targetDateIso,
            emoji = model.emoji,
            note = model.note,
        )
    }
}

@Entity(
    tableName = "game_rounds",
    indices = [Index(value = ["room_id"])],
)
data class GameRoundEntity(
    @PrimaryKey val identity: String,
    val outcome: String,
    @ColumnInfo(name = "round_number", defaultValue = "1") val roundNumber: Int = 1,
    @ColumnInfo(name = "room_id", defaultValue = "") val roomId: String = "",
    @ColumnInfo(name = "recorded_at_ms", defaultValue = "0") val recordedAtMs: Long = 0L,
)

@Entity(tableName = "game_stats")
data class GameStatsEntity(
    @PrimaryKey
    @ColumnInfo(name = "game_type") val gameType: String,
    @ColumnInfo(name = "game_title") val gameTitle: String,
    @ColumnInfo(name = "user_wins") val userWins: Int = 0,
    @ColumnInfo(name = "companion_wins") val companionWins: Int = 0,
    @ColumnInfo(name = "draws") val draws: Int = 0,
    @ColumnInfo(name = "last_played_at_ms") val lastPlayedAtMs: Long = 0L,
) {
    fun toDomain(): GameStatsRecord = GameStatsRecord(
        gameType = gameType,
        gameTitle = gameTitle,
        userWins = userWins,
        companionWins = companionWins,
        draws = draws,
        lastPlayedAtMs = lastPlayedAtMs,
    )

    companion object {
        fun fromDomain(model: GameStatsRecord): GameStatsEntity = GameStatsEntity(
            gameType = model.gameType,
            gameTitle = model.gameTitle,
            userWins = model.userWins,
            companionWins = model.companionWins,
            draws = model.draws,
            lastPlayedAtMs = model.lastPlayedAtMs,
        )
    }
}

@Entity(tableName = "watch_resume")
data class WatchResumeEntity(
    @PrimaryKey
    @ColumnInfo(name = "media_url") val mediaUrl: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "position_ms") val positionMs: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
) {
    fun toDomain(): WatchResumeRecord = WatchResumeRecord(
        mediaUrl = mediaUrl,
        title = title,
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAtMs = updatedAtMs,
    )

    companion object {
        fun fromDomain(model: WatchResumeRecord): WatchResumeEntity = WatchResumeEntity(
            mediaUrl = model.mediaUrl,
            title = model.title,
            positionMs = model.positionMs,
            durationMs = model.durationMs,
            updatedAtMs = model.updatedAtMs,
        )
    }
}

@Entity(
    tableName = "local_books",
    indices = [Index(value = ["updated_at_ms"])],
)
data class LocalBookEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "chapter_title") val chapterTitle: String = "",
    @ColumnInfo(name = "paragraph_index") val paragraphIndex: Int = 0,
    @ColumnInfo(name = "total_paragraphs") val totalParagraphs: Int = 0,
    @ColumnInfo(name = "local_path") val localPath: String = "",
    @ColumnInfo(name = "synced_to_server") val syncedToServer: Boolean = false,
    @ColumnInfo(name = "sync_pairing", defaultValue = "''") val syncPairing: String = "",
    @ColumnInfo(name = "server_book_id", defaultValue = "''") val serverBookId: String = "",
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun toDomain(): LocalBookRecord = LocalBookRecord(
        id = id,
        title = title,
        fileName = fileName,
        mimeType = mimeType,
        chapterTitle = chapterTitle,
        paragraphIndex = paragraphIndex,
        totalParagraphs = totalParagraphs,
        localPath = localPath,
        syncedToServer = syncedToServer,
        syncPairing = syncPairing,
        serverBookId = serverBookId,
        updatedAtMs = updatedAtMs,
    )

    companion object {
        fun fromDomain(model: LocalBookRecord): LocalBookEntity = LocalBookEntity(
            id = model.id,
            title = model.title,
            fileName = model.fileName,
            mimeType = model.mimeType,
            chapterTitle = model.chapterTitle,
            paragraphIndex = model.paragraphIndex,
            totalParagraphs = model.totalParagraphs,
            localPath = model.localPath,
            syncedToServer = model.syncedToServer,
            syncPairing = model.syncPairing,
            serverBookId = model.serverBookId,
            updatedAtMs = model.updatedAtMs,
        )
    }
}

@Entity(
    tableName = "moment_history",
    indices = [Index(value = ["created_at_ms"])],
)
data class MomentHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "moment_id") val momentId: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "caption") val caption: String,
    @ColumnInfo(name = "location_label") val locationLabel: String,
    @ColumnInfo(name = "pinned_to_map") val pinnedToMap: Boolean,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long,
) {
    fun toDomain(): MomentHistoryRecord = MomentHistoryRecord(
        id = id,
        momentId = momentId,
        kind = kind,
        caption = caption,
        locationLabel = locationLabel,
        pinnedToMap = pinnedToMap,
        createdAtMs = createdAtMs,
    )

    companion object {
        fun fromDomain(model: MomentHistoryRecord): MomentHistoryEntity = MomentHistoryEntity(
            id = model.id,
            momentId = model.momentId,
            kind = model.kind,
            caption = model.caption,
            locationLabel = model.locationLabel,
            pinnedToMap = model.pinnedToMap,
            createdAtMs = model.createdAtMs,
        )
    }
}

@Entity(
    tableName = "pending_travel_events",
    indices = [
        Index(value = ["event_id"], unique = true),
        Index(value = ["created_at_ms"]),
    ],
)
data class PendingTravelEventEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "event_id") val eventId: String,
    @ColumnInfo(name = "event_kind") val eventKind: String, // "travel_event" | "location_fix"
    @ColumnInfo(name = "event_type") val eventType: String, // departed | flight_offline | landed_flight | location
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "occurred_at_ms") val occurredAtMs: Long,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long,
    @ColumnInfo(name = "retry_count", defaultValue = "0") val retryCount: Int = 0,
    @ColumnInfo(name = "last_attempt_at_ms", defaultValue = "0") val lastAttemptAtMs: Long = 0L,
    @ColumnInfo(name = "pairing_id", defaultValue = "") val pairingId: String = "",
    @ColumnInfo(name = "grant_id", defaultValue = "") val grantId: String = "",
) {
    companion object {
        const val KIND_TRAVEL_EVENT = "travel_event"
        const val KIND_LOCATION_FIX = "location_fix"
    }
}
