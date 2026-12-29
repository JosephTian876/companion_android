package com.companion.space.core

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.LauncherAliasBridge
import com.companion.space.core.icon.PinnedShortcutBridge
import com.companion.space.core.location.LocationShareService
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.map.CompanionAndroidBridge
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.feature.settings.AppIconViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V125RobolectricMigrationAndBridgeTest {

    // -------------------------------------------------------------------------
    // 1. Room v2 -> v3 Non-Destructive MIGRATION_2_3 + Full DiaryEntryDao CRUD
    // -------------------------------------------------------------------------

    @Test
    fun migration2To3_preservesExistingV2DiaryEntriesAndSupportsFullNotebookDao() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_v2_to_v3_${System.currentTimeMillis()}.db"
        context.deleteDatabase(dbName)
        context.getDatabasePath(dbName).parentFile?.mkdirs()

        // Seed a real SQLite v2 database matching CompanionDatabase v2 schema
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `saved_places` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `name` TEXT NOT NULL, `kind` TEXT NOT NULL,
                            `latitude` REAL NOT NULL, `longitude` REAL NOT NULL,
                            `radius_meters` REAL NOT NULL, `aliases_csv` TEXT NOT NULL,
                            `parent_name` TEXT NOT NULL DEFAULT ''
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `geofence_events` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `place_name` TEXT NOT NULL, `place_kind` TEXT NOT NULL,
                            `event_type` TEXT NOT NULL, `latitude` REAL NOT NULL,
                            `longitude` REAL NOT NULL, `occurred_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_geofence_events_occurred_at_ms` ON `geofence_events` (`occurred_at_ms`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `location_trail` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `latitude` REAL NOT NULL, `longitude` REAL NOT NULL,
                            `coord_system` TEXT NOT NULL, `provider` TEXT NOT NULL,
                            `accuracy_meters` REAL NOT NULL, `address_label` TEXT NOT NULL,
                            `motion_state` TEXT NOT NULL, `recorded_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_location_trail_recorded_at_ms` ON `location_trail` (`recorded_at_ms`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `diary_entries` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `title` TEXT NOT NULL, `content` TEXT NOT NULL,
                            `mood_emoji` TEXT NOT NULL, `author_role` TEXT NOT NULL,
                            `created_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_created_at_ms` ON `diary_entries` (`created_at_ms`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `anniversaries` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `title` TEXT NOT NULL, `target_date_iso` TEXT NOT NULL,
                            `emoji` TEXT NOT NULL, `note` TEXT NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `game_stats` (
                            `game_type` TEXT NOT NULL PRIMARY KEY,
                            `game_title` TEXT NOT NULL, `user_wins` INTEGER NOT NULL,
                            `companion_wins` INTEGER NOT NULL, `draws` INTEGER NOT NULL,
                            `last_played_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `watch_resume` (
                            `media_url` TEXT NOT NULL PRIMARY KEY,
                            `title` TEXT NOT NULL, `position_ms` INTEGER NOT NULL,
                            `duration_ms` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `local_books` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `title` TEXT NOT NULL, `file_name` TEXT NOT NULL,
                            `mime_type` TEXT NOT NULL, `chapter_title` TEXT NOT NULL,
                            `paragraph_index` INTEGER NOT NULL, `total_paragraphs` INTEGER NOT NULL,
                            `local_path` TEXT NOT NULL, `synced_to_server` INTEGER NOT NULL,
                            `updated_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_books_updated_at_ms` ON `local_books` (`updated_at_ms`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `moment_history` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `moment_id` TEXT NOT NULL, `kind` TEXT NOT NULL,
                            `caption` TEXT NOT NULL, `location_label` TEXT NOT NULL,
                            `pinned_to_map` INTEGER NOT NULL, `created_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_moment_history_created_at_ms` ON `moment_history` (`created_at_ms`)")
                    db.execSQL(
                        "INSERT INTO diary_entries (id, title, content, mood_emoji, author_role, created_at_ms) " +
                            "VALUES (10, '雨夜手记', '窗外淅淅沥沥，桌上有杯热茶。', '🌧️', '林晚', 1733000000000)",
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val v2Helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        v2Helper.writableDatabase.close()
        v2Helper.close()

        // Re-open with Room latest version + non-destructive migrations (NO destructive fallback!)
        val migratedDb = Room.databaseBuilder(context, CompanionDatabase::class.java, dbName)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE)
            .addMigrations(
                CompanionDatabase.MIGRATION_1_2,
                CompanionDatabase.MIGRATION_2_3,
                CompanionDatabase.MIGRATION_3_4,
                CompanionDatabase.MIGRATION_4_5,
                CompanionDatabase.MIGRATION_5_6,
                CompanionDatabase.MIGRATION_6_7,
                CompanionDatabase.MIGRATION_7_8,
                CompanionDatabase.MIGRATION_8_9,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val dao = migratedDb.diaryEntryDao()
            val preserved = dao.getById(10L)
            assertNotNull("v2 diary entry MUST be preserved across MIGRATION_2_3!", preserved)
            assertEquals("雨夜手记", preserved!!.title)
            assertEquals("窗外淅淅沥沥，桌上有杯热茶。", preserved.content)
            assertEquals("🌧️", preserved.moodEmoji)
            assertEquals(1733000000000L, preserved.updatedAtMs)
            assertEquals(NoteSyncStatus.LOCAL_ONLY, preserved.toDomain().syncStatus)

            // Test expanded DAO operations: upsert, search, togglePin, markPendingSync, markSynced, deleteById
            val newId = dao.upsert(
                DiaryEntryEntity(
                    title = "海边落日",
                    content = "晚霞染红了整片海岸线",
                    moodEmoji = "☀️",
                    authorRole = "林晚",
                    createdAtMs = 1733005000000L,
                    updatedAtMs = 1733005000000L,
                    tagsCsv = "旅行,落日",
                    weatherLabel = "晴 22°C",
                    locationLabel = "海滨步道",
                ),
            )
            dao.togglePin(10L, true, 1733006000000L)
            val allAfterPin = dao.observeAll().first()
            assertEquals(2, allAfterPin.size)
            assertEquals("Pinned entry must sort first", 10L, allAfterPin.first().id)

            val searchHits = dao.search("落日").first()
            assertEquals(1, searchHits.size)
            assertEquals(newId, searchHits.first().id)

            dao.markPendingSync(newId, 1733007000000L)
            assertEquals(1, dao.observePendingSync().first().size)
            assertEquals(NoteSyncStatus.PENDING_SYNC, dao.getById(newId)!!.toDomain().syncStatus)

            dao.markSynced(newId, "mom_99", 1733008000000L)
            assertEquals(0, dao.observePendingSync().first().size)
            assertEquals(NoteSyncStatus.SYNCED, dao.getById(newId)!!.toDomain().syncStatus)
            assertEquals("mom_99", dao.getById(newId)!!.syncMomentId)

            dao.deleteById(newId)
            assertEquals(1, dao.observeAll().first().size)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    // -------------------------------------------------------------------------
    // 2. Item #1-Android: All 4 Overloaded CompanionAndroidBridge JS Contracts
    // -------------------------------------------------------------------------

    @Test
    fun companionAndroidBridge_supportsAll4OverloadedContracts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var readyCount = 0
        val subViews = mutableListOf<CompanionAndroidBridgeHelper.NativeSubViewTarget>()
        val viewsChanged = mutableListOf<String>()
        val feedbacks = mutableListOf<String>()

        val bridge = CompanionAndroidBridge(
            context = context,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            hapticEngine = object : HapticFeedbackEngine {
                override fun perform(emotion: HapticEmotion) = Unit
            },
            viewRefProvider = { null },
            onMapReadyCallback = { readyCount++ },
            onOpenNativeSubViewCallback = { subViews += it },
            onRequestLocationSyncCallback = {},
            onPostcardFeedbackCallback = { feedbacks += it },
            onViewChangedCallback = { viewsChanged += it },
        )

        // 1. Both 0-arg onMapReady() and 1-arg onMapReady(detailJson) fire immediately
        bridge.onMapReady()
        bridge.onMapReady("""{"ready":true,"engine":"maplibre"}""")

        // 2. openNativePrivacy() and openNativeRadar() aliases dispatch to PRIVACY_PLACES and LOCAL_RADAR
        bridge.openNativePrivacy()
        bridge.openNativeRadar()

        // 3. onViewChanged(view) syncs 1:1 with native header
        bridge.onViewChanged("indoor")
        bridge.onViewChanged("scene")
        bridge.onViewChanged("map")

        // 4. savePostcardPng alias routes cleanly through saveOrSharePostcard (invalid payload surfaces feedback)
        bridge.savePostcardPng("invalid", "postcard.png")

        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(2, readyCount)
        assertEquals(
            listOf(
                CompanionAndroidBridgeHelper.NativeSubViewTarget.PRIVACY_PLACES,
                CompanionAndroidBridgeHelper.NativeSubViewTarget.LOCAL_RADAR,
            ),
            subViews,
        )
        assertEquals(listOf("indoor", "scene", "map"), viewsChanged)
        assertTrue(feedbacks.any { it.contains("明信片") })

        // Verify valid base64 PNG decode works cleanly
        val tinyPng = Base64.getEncoder().encodeToString(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        val decoded = CompanionAndroidBridgeHelper.decodePostcardDataUrl("data:image/png;base64,$tinyPng")
        assertNotNull(decoded)
        assertEquals("png", decoded!!.extension)
    }

    // -------------------------------------------------------------------------
    // 3. Item #22: Dynamic Notification Bitmap, SmallIcon & Refresh Dispatch
    // -------------------------------------------------------------------------

    @Test
    fun notificationIconSync_generatesBitmapsUpdatesNotificationsAndDispatchesRefreshOnPresetSwitch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val enabled = mutableMapOf<ComponentName, Boolean>()
        val iconManager = AppIconManager(
            context = context,
            aliasBridge = object : LauncherAliasBridge {
                override fun setEnabled(component: ComponentName, enabledFlag: Boolean) {
                    enabled[component] = enabledFlag
                }
                override fun isExplicitlyEnabled(component: ComponentName): Boolean = enabled[component] == true
            },
            shortcutBridge = object : PinnedShortcutBridge {
                override fun isPinSupported(): Boolean = true
                override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
            },
        )

        // All 9 presets produce non-null 128x128 ARGB_8888 notification bitmaps & opaque accent colors
        AppIconPreset.entries.forEach { preset ->
            iconManager.switchPreset(preset)
            val bmp = iconManager.loadActiveNotificationBitmap(128)
            assertNotNull("Notification bitmap must be non-null for ${preset.id}", bmp)
            assertEquals(128, bmp!!.width)
            assertEquals(128, bmp.height)
            assertEquals(255, Color.alpha(iconManager.activePresetAccentColor()))
            assertTrue(iconManager.activeSmallNotificationIconRes() != 0)
            bmp.recycle()
        }

        // LiveUpdateNotificationManager builds notification with active preset smallIcon, color, and largeIcon
        iconManager.switchPreset(AppIconPreset.BLOSSOM)
        val notifMgr = LiveUpdateNotificationManager(context, iconManager)
        val built = notifMgr.buildLiveUpdateNotification(
            LiveUpdateNotificationManager.ActiveLiveUpdatePayload(
                id = 9001,
                title = "陪伴通话中",
                subtitle = "语音连接稳定",
                progressPercent = null,
                categoryTag = "call",
            ),
        )
        assertEquals(AppIconPreset.BLOSSOM.accentColorInt(), built.color)
        assertEquals(AppIconPreset.BLOSSOM.smallNotificationIconRes, built.smallIcon.resId)
        assertNotNull("Large icon must be attached to live update notification", built.getLargeIcon())

        // AppIconViewModel.selectPreset dispatches liveUpdatesController.refreshActiveNotifications()
        var refreshCount = 0
        val recordingLiveUpdates = object : LiveUpdatesController {
            override fun ensureChannels() = Unit
            override fun showActiveLiveUpdate(id: Int, title: String, subtitle: String, progressPercent: Int?, categoryTag: String) = Unit
            override fun cancelLiveUpdate(id: Int) = Unit
            override fun refreshActiveNotifications() {
                refreshCount++
            }
            override fun isPromotedNotificationSupported(): Boolean = false
        }
        val vm = AppIconViewModel(
            appIconManager = iconManager,
            companionRepository = object : CompanionRepository {
                override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence())
                override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
                override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
                override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
                override suspend fun refreshAll() = GatewayResult.Success(CompanionPresence())
                override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
                override fun startRealtimePush() = Unit
                override fun stopRealtimePush() = Unit
                override fun dismissHandoff() = Unit
                override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
                override suspend fun sendSceneChat(message: String): GatewayResult<String> = GatewayResult.Error("unused")
                override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
                override suspend fun buildAuthenticatedMapUrl(): String? = null
                override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
            },
            privacySettingsRepository = object : PrivacySettingsRepository {
                private val s = MutableStateFlow(PrivacySettings())
                override val settings: Flow<PrivacySettings> = s
                override suspend fun currentSettings(): PrivacySettings = s.value
                override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
                    s.value = transform(s.value)
                }
            },
            avatarSyncer = CompanionAvatarSyncer(
                context,
                OkHttpClient(),
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true },
            ),
            hapticEngine = object : HapticFeedbackEngine {
                override fun perform(emotion: HapticEmotion) = Unit
            },
            liveUpdatesController = recordingLiveUpdates,
        )

        runBlocking { vm.selectPreset(AppIconPreset.STARLIGHT)?.join() }
        assertEquals(1, refreshCount)
        assertEquals(AppIconPreset.STARLIGHT, iconManager.getCurrentPreset())

        // LocationShareService.refreshNotificationIconSafely returns false safely when service is NOT running
        LocationShareService.isServiceRunning = false
        assertFalse(LocationShareService.refreshNotificationIconSafely(context))
    }
}
