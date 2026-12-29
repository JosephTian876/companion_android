package com.companion.space.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.companion.space.core.location.CoordinateSystemDetector

/**
 * Local Room database for 「陪伴空间」.
 * Strictly excluded from Android Cloud Backup and D2D transfer via backup_rules.xml
 * and data_extraction_rules.xml.
 */
@Database(
    entities = [
        SavedPlaceEntity::class,
        LocationTrailEntity::class,
        DiaryEntryEntity::class,
        AnniversaryEntity::class,
        GameStatsEntity::class,
        GameRoundEntity::class,
        WatchResumeEntity::class,
        LocalBookEntity::class,
        MomentHistoryEntity::class,
        GeofenceEventEntity::class,
        PendingTravelEventEntity::class,
    ],
    version = 9,
    exportSchema = true,
)
abstract class CompanionDatabase : RoomDatabase() {
    abstract fun capsulePagesDao(): CapsulePagesDao
    abstract fun savedPlaceDao(): SavedPlaceDao
    abstract fun locationTrailDao(): LocationTrailDao
    abstract fun diaryEntryDao(): DiaryEntryDao
    abstract fun anniversaryDao(): AnniversaryDao
    abstract fun gameStatsDao(): GameStatsDao
    abstract fun watchResumeDao(): WatchResumeDao
    abstract fun localBookDao(): LocalBookDao
    abstract fun momentHistoryDao(): MomentHistoryDao
    abstract fun geofenceEventDao(): GeofenceEventDao
    abstract fun pendingTravelEventDao(): PendingTravelEventDao

    companion object {
        const val DATABASE_NAME = "companion_space_local.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE saved_places ADD COLUMN parent_name TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `geofence_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `place_name` TEXT NOT NULL,
                        `place_kind` TEXT NOT NULL,
                        `event_type` TEXT NOT NULL,
                        `latitude` REAL NOT NULL,
                        `longitude` REAL NOT NULL,
                        `occurred_at_ms` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_geofence_events_occurred_at_ms` ON `geofence_events` (`occurred_at_ms`)"
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN updated_at_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN tags_csv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN weather_label TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN location_label TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN image_uri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN audio_uri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN is_draft INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN synced_at_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN sync_moment_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE diary_entries SET updated_at_ms = created_at_ms WHERE updated_at_ms = 0")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_diary_entries_updated_at_ms` ON `diary_entries` (`updated_at_ms`)"
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_travel_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `event_id` TEXT NOT NULL,
                        `event_kind` TEXT NOT NULL,
                        `event_type` TEXT NOT NULL,
                        `payload_json` TEXT NOT NULL,
                        `occurred_at_ms` INTEGER NOT NULL,
                        `created_at_ms` INTEGER NOT NULL,
                        `retry_count` INTEGER NOT NULL DEFAULT 0,
                        `last_attempt_at_ms` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_pending_travel_events_event_id` ON `pending_travel_events` (`event_id`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_travel_events_created_at_ms` ON `pending_travel_events` (`created_at_ms`)",
                )
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE saved_places ADD COLUMN coord_system TEXT NOT NULL DEFAULT 'wgs84'",
                )
                db.execSQL(
                    "ALTER TABLE location_trail ADD COLUMN first_recorded_at_ms INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "UPDATE location_trail SET first_recorded_at_ms = recorded_at_ms WHERE first_recorded_at_ms = 0",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_books_updated_at_ms` ON `local_books` (`updated_at_ms`)",
                )
                // Normalize legacy GCJ-02 / BD-09 location_trail rows into canonical WGS-84
                val cursor = db.query(
                    "SELECT id, latitude, longitude, coord_system FROM location_trail WHERE LOWER(coord_system) IN ('gcj02', 'gcj-02', 'bd09', 'bd-09', 'bd09ll')",
                )
                cursor.use { c ->
                    val updates = mutableListOf<Triple<Long, Double, Double>>()
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val lat = c.getDouble(1)
                        val lon = c.getDouble(2)
                        val csys = c.getString(3)
                        val (wgsLat, wgsLon) = CoordinateSystemDetector.toCanonicalWgs84(lat, lon, csys)
                        updates += Triple(id, wgsLat, wgsLon)
                    }
                    for ((id, wgsLat, wgsLon) in updates) {
                        db.execSQL(
                            "UPDATE location_trail SET latitude = ?, longitude = ?, coord_system = 'wgs84' WHERE id = ?",
                            arrayOf<Any>(wgsLat, wgsLon, id),
                        )
                    }
                }
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN stable_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE diary_entries SET stable_id = lower(hex(randomblob(16)))")
                db.execSQL("CREATE UNIQUE INDEX index_diary_entries_stable_id ON diary_entries(stable_id)")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN share_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN share_pairing TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN share_payload TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN delivery TEXT NOT NULL DEFAULT ''")
                // A legacy pending marker carries no proof of recipient or permission.
                db.execSQL("UPDATE diary_entries SET sync_moment_id = '', delivery = 'paused' WHERE sync_moment_id = 'pending'")
                db.execSQL("ALTER TABLE pending_travel_events ADD COLUMN pairing_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pending_travel_events ADD COLUMN grant_id TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE local_books ADD COLUMN sync_pairing TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE local_books ADD COLUMN server_book_id TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE game_rounds (identity TEXT NOT NULL, outcome TEXT NOT NULL, PRIMARY KEY(identity))")
            }
        }

        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_rounds ADD COLUMN round_number INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE game_rounds ADD COLUMN room_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE game_rounds ADD COLUMN recorded_at_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_game_rounds_room_id` ON `game_rounds` (`room_id`)")
            }
        }
    }
}
