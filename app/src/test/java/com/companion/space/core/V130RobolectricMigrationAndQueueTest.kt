package com.companion.space.core

import com.companion.space.core.model.LocationShareMode
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.PendingTravelEventEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TravelPlaceRef
import com.companion.space.core.model.TripPlan
import com.companion.space.core.travel.progressAt
import com.companion.space.core.travel.TripPlanJournal
import com.companion.space.feature.home.buildTripPlanDraft
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.travel.AirplaneModeMonitor
import com.companion.space.core.travel.BarometerSensorMonitor
import com.companion.space.core.travel.TravelAppCategorySignal
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.data.repository.AuthRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V130RobolectricMigrationAndQueueTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun bookContentAndPairingAreIndependentOfTheReadersLatestProgress() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val importer = com.companion.space.core.audio.LocalBookImporter(context)
        for (bytes in listOf(" ".toByteArray(), byteArrayOf(0, 1, 2), "%PDF-1.7".toByteArray(), byteArrayOf(80, 75, 0, 1))) {
            assertTrue(runCatching { importer.parseBookBytes("sample", "application/octet-stream", bytes) }.isFailure)
        }
        val text = "昨日微雨。\n窗台的花开了。"
        val valid = importer.parseBookBytes("示例.txt", "", text.toByteArray(java.nio.charset.Charset.forName("GB18030")))
        assertEquals(text.lines(), valid.chapters.single().paragraphs)
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val books = db.localBookDao()
            val id = books.upsert(com.companion.space.core.database.LocalBookEntity(
                title = "示例", fileName = "sample.txt", mimeType = "text/plain", localPath = "book-a",
            ))
            books.updateProgress(id, "第二章", 17, 900L)
            assertEquals(0, books.markSynced(id, "wrong-book", "pair-a", "remote-a"))
            assertEquals(1, books.markSynced(id, "book-a", "pair-a", "remote-a"))
            val current = requireNotNull(books.getById(id))
            assertEquals("remote-a", current.serverBookId)
            assertEquals("pair-a", current.syncPairing)
            assertEquals("第二章", current.chapterTitle)
            assertEquals(17, current.paragraphIndex)
            assertEquals(900L, current.updatedAtMs)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration3To4_preservesAllExistingV3TablesAndCreatesPendingTravelEventsQueue() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Keep filename compact so Robolectric temp paths stay below Windows MAX_PATH with `.debug` suffix.
        val dbName = "m34.db"
        context.deleteDatabase(dbName)
        context.getDatabasePath(dbName).parentFile?.mkdirs()

        // Seed a real SQLite v3 database matching CompanionDatabase v3 schema
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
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
                            `created_at_ms` INTEGER NOT NULL,
                            `updated_at_ms` INTEGER NOT NULL DEFAULT 0,
                            `tags_csv` TEXT NOT NULL DEFAULT '',
                            `weather_label` TEXT NOT NULL DEFAULT '',
                            `location_label` TEXT NOT NULL DEFAULT '',
                            `image_uri` TEXT NOT NULL DEFAULT '',
                            `audio_uri` TEXT NOT NULL DEFAULT '',
                            `is_pinned` INTEGER NOT NULL DEFAULT 0,
                            `is_draft` INTEGER NOT NULL DEFAULT 0,
                            `synced_at_ms` INTEGER NOT NULL DEFAULT 0,
                            `sync_moment_id` TEXT NOT NULL DEFAULT ''
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_created_at_ms` ON `diary_entries` (`created_at_ms`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_updated_at_ms` ON `diary_entries` (`updated_at_ms`)")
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

                    // Insert representative v3 user data across tables
                    db.execSQL(
                        "INSERT INTO saved_places (id, name, kind, latitude, longitude, radius_meters, aliases_csv, parent_name) " +
                            "VALUES (1, '林间小屋', 'home', 31.2304, 121.4737, 150.0, '家', '滨河片区')",
                    )
                    db.execSQL(
                        "INSERT INTO diary_entries (id, title, content, mood_emoji, author_role, created_at_ms, updated_at_ms, tags_csv) " +
                            "VALUES (42, '登机前小记', '窗外跑道亮起暖黄的灯。', '✈️', '林晚', 1764700000000, 1764700000000, '旅行')",
                    )
                    db.execSQL(
                        "INSERT INTO location_trail (id, latitude, longitude, coord_system, provider, accuracy_meters, address_label, motion_state, recorded_at_ms) " +
                            "VALUES (7, 31.2304, 121.4737, 'wgs84', 'gps', 8.5, '晴川滨河区', 'stationary', 1764700000000)",
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val v3Helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        v3Helper.writableDatabase.close()
        v3Helper.close()

        // Re-open with Room v4 + MIGRATION_3_4 (NO destructive fallback!)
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
            // Existing v3 rows 100% preserved
            val places = migratedDb.savedPlaceDao().getAll()
            assertEquals(1, places.size)
            assertEquals("林间小屋", places[0].name)

            val diary = migratedDb.diaryEntryDao().getById(42L)
            assertNotNull(diary)
            assertEquals("登机前小记", diary!!.title)
            assertEquals("旅行", diary.tagsCsv)

            val trail = migratedDb.locationTrailDao().getLatest()
            assertNotNull(trail)
            assertEquals("晴川滨河区", trail!!.addressLabel)

            // New pending_travel_events queue works with unique event_id idempotency
            val queueDao = migratedDb.pendingTravelEventDao()
            assertEquals(0, queueDao.count())
            val firstRow = queueDao.enqueue(
                PendingTravelEventEntity(
                    eventId = "utrv_mig_1",
                    eventKind = PendingTravelEventEntity.KIND_TRAVEL_EVENT,
                    eventType = "flight_offline",
                    payloadJson = """{"event_id":"utrv_mig_1"}""",
                    occurredAtMs = 1764750000000L,
                    createdAtMs = 1764750000000L,
                ),
            )
            assertTrue(firstRow > 0L)
            // Duplicate event_id must be ignored cleanly
            val dupRow = queueDao.enqueue(
                PendingTravelEventEntity(
                    eventId = "utrv_mig_1",
                    eventKind = PendingTravelEventEntity.KIND_TRAVEL_EVENT,
                    eventType = "flight_offline",
                    payloadJson = """{"event_id":"utrv_mig_1"}""",
                    occurredAtMs = 1764750000000L,
                    createdAtMs = 1764750000000L,
                ),
            )
            assertEquals(-1L, dupRow)
            assertEquals(1, queueDao.observePendingCount().first())
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun travelCompanionCoordinator_queuesOfflineEventsReplaysOnReconnectAndDrivesLiveUpdates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            produceFile = { File(tempFolder.root, "travel_coord.preferences_pb") },
        )
        val settingsStore = PrivacySettingsStore(dataStore)
        settingsStore.update {
            it.copy(pairingId = "pair-a", locationSharingEnabled = true,
                locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND)
        }
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val apiClient = GatewayApiClient(OkHttpClient(), json)
        val barometer = BarometerSensorMonitor(context)
        val airplaneMonitor = AirplaneModeMonitor(context)
        val networkMonitor = NetworkReconnectMonitor(context)
        val liveUpdates = RecordingLiveUpdatesController()
        val haptics = object : HapticFeedbackEngine {
            override fun perform(emotion: HapticEmotion) = Unit
        }

        val server = MockWebServer()
        server.start()
        val mutableBaseUrl = MutableStateFlow("") // Start offline / unreachable!
        val authRepo = StaticAuthRepo(mutableBaseUrl)

        val coordinator = TravelCompanionCoordinator(
            privacySettingsStore = settingsStore,
            authRepository = authRepo,
            apiClient = apiClient,
            pendingTravelEventDao = db.pendingTravelEventDao(),
            barometerSensorMonitor = barometer,
            airplaneModeMonitor = airplaneMonitor,
            networkReconnectMonitor = networkMonitor,
            liveUpdatesController = liveUpdates,
            hapticFeedbackEngine = haptics,
            travelAppCategorySignal = TravelAppCategorySignal(),
            json = json,
        )

        try {
            // Barometer graceful no-op check under Robolectric (no hardware barometer sensor)
            assertFalse(barometer.isAvailable)
            assertFalse(barometer.currentAnalysis().cabinClimbDetected)

            // 1. Offline flight_offline + landed_flight enqueue durably into Room
            val ev1 = TravelEventUploadRequest(
                eventId = "utrv_queue_1",
                eventType = "flight_offline",
                occurredAt = (System.currentTimeMillis() - 90L * 60_000L) / 1000.0,
                mode = "flight",
                fromPlace = TravelPlaceRef("星港机场", "airport", "晴川"),
            )
            val ev2 = TravelEventUploadRequest(
                eventId = "utrv_queue_2",
                eventType = "landed_flight",
                occurredAt = (System.currentTimeMillis() - 60_000L) / 1000.0,
                mode = "flight",
                toPlace = TravelPlaceRef("海港机场", "airport", "海港城"),
                distanceKm = 980.0,
                offlineGapMin = 89,
            )
            assertFalse(coordinator.dispatchOrQueueTravelEvent(ev1))
            assertFalse(coordinator.dispatchOrQueueTravelEvent(ev2))
            assertEquals(2, db.pendingTravelEventDao().count())

            // 2. Network reconnects -> replayPendingQueueNow sends both events in chronological order & drains Room!
            mutableBaseUrl.value = server.url("/").toString().trimEnd('/')
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"accepted":true}}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"accepted":true}}"""))

            val replayedCount = coordinator.replayPendingQueueNow()
            assertEquals(2, replayedCount)
            assertEquals(0, db.pendingTravelEventDao().count())

            val req1Body = server.takeRequest().body.readUtf8()
            val req2Body = server.takeRequest().body.readUtf8()
            assertTrue("First replayed event must be flight_offline", req1Body.contains("\"utrv_queue_1\""))
            assertTrue("Second replayed event must be landed_flight", req2Body.contains("\"utrv_queue_2\""))

            val original = TripPlan(
                planId = "leg-a", mode = "rail", flightNo = "D13",
                originCity = "东港", destCity = "泉城", departureAt = 1_000.0, etaAt = 97_000.0,
                carriageSeat = "02", gatePlatform = "西", delayMinutes = 8,
            )
            val draft = buildTripPlanDraft(original, "car", "", "东港", "泉城", -1, 720, false, 2_000.0)
            assertEquals(original.departureAt, draft.departureAt)
            assertEquals(original.etaAt, draft.etaAt)
            assertEquals("", draft.flightNo)
            assertEquals("", draft.carriageSeat)
            assertEquals("", draft.gatePlatform)
            assertNull(draft.delayMinutes)

            val plans = TripPlanJournal(settingsStore, authRepo, apiClient, json)
            suspend fun stored() = requireNotNull(plans.decode(settingsStore.currentSettings().activeTripPlanJson))
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"revision":5,"plan":{"plan_id":"leg-a","title":"A"}}}"""))
            assertTrue(plans.refresh() is GatewayResult.Success)
            assertEquals("GET", server.takeRequest().method)
            val base = stored()
            assertEquals(5L, base.revision)
            assertTrue(plans.edit(draft, base.editVersion("pair-a")) is GatewayResult.Success)
            assertTrue(plans.edit(null, base.editVersion("pair-a")) is GatewayResult.Error)
            val queued = stored()
            assertEquals(draft, queued.plan)
            assertTrue(queued.pending)

            val resumed = TripPlanJournal(settingsStore, authRepo, apiClient, json)
            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"ok":false,"code":"revision_conflict"}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"revision":6,"plan":{"plan_id":"leg-b","title":"B"}}}"""))
            resumed.refresh()
            val staleRequest = server.takeRequest()
            assertEquals("POST", staleRequest.method)
            assertTrue(staleRequest.body.readUtf8().contains(queued.requestId))
            assertEquals("GET", server.takeRequest().method)
            val conflict = stored()
            assertEquals(draft, conflict.plan)
            assertEquals("leg-b", conflict.conflict?.plan?.planId)
            assertTrue(resumed.resolve(conflict.editVersion("pair-a"), false) is GatewayResult.Success)
            val adopted = stored()
            assertEquals("leg-b", adopted.plan?.planId)
            assertTrue(resumed.edit(null, adopted.editVersion("pair-a")) is GatewayResult.Success)
            val request = stored().requestId
            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"ok":false}"""))
            assertTrue(resumed.refresh() is GatewayResult.Error)
            assertEquals(request, stored().requestId)
            val deletion = server.takeRequest()
            assertEquals("DELETE", deletion.method)
            assertTrue(deletion.path.orEmpty().contains("plan_id=leg-b&expected_revision=6"))
            server.enqueue(MockResponse().setBody(
                """{"ok":true,"data":{"accepted":true,"deleted":true,"revision":7,"request_id":"$request","plan":null}}""",
            ))
            assertTrue(plans.refresh() is GatewayResult.Success)
            assertEquals(deletion.path, server.takeRequest().path)
            assertNull(stored().plan)
            assertFalse(stored().pending)

            // 3. Promoted Live Updates pill lifecycle for active flight & clean cancel on idle
            val activeFlightSnap = TravelLiveSnapshot(
                phase = "in_flight",
                mode = "flight",
                activePlan = TripPlan(
                    planId = "tplan_lu",
                    title = "CA1820 前往海港城",
                    mode = "flight",
                    flightNo = "CA1820",
                    destCity = "海港城",
                    status = "in_transit",
                ),
            )
            val timetable = TripPlan(departureAt = 100.0, etaAt = 200.0)
            val waiting = TravelLiveSnapshot(activePlan = timetable)
            assertEquals("planned", waiting.progressAt(80.0)?.stage)
            assertNull(waiting.progressAt(80.0)?.percent)
            val moving = waiting.copy(phase = "commuting", mode = "car")
            assertEquals(50, moving.progressAt(150.0)?.percent)
            assertNull(moving.progressAt(300.0)?.percent)
            assertEquals(100, moving.copy(phase = "arrived").progressAt(140.0)?.percent)
            assertNull(moving.copy(activePlan = timetable.copy(status = "cancelled")).progressAt(150.0))
            coordinator.refreshLiveUpdateNotification(activeFlightSnap, liveUpdatesEnabled = true)
            assertEquals(TravelCompanionCoordinator.LIVE_UPDATE_ID_TRAVEL, liveUpdates.lastShownId)
            assertTrue(liveUpdates.lastShownTitle.contains("CA1820"))
            assertEquals("travel", liveUpdates.lastCategoryTag)

            coordinator.refreshLiveUpdateNotification(TravelLiveSnapshot(phase = "idle"), liveUpdatesEnabled = true)
            assertEquals(TravelCompanionCoordinator.LIVE_UPDATE_ID_TRAVEL, liveUpdates.lastCancelledId)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    private class RecordingLiveUpdatesController : LiveUpdatesController {
        var lastShownId: Int = -1
        var lastShownTitle: String = ""
        var lastCategoryTag: String = ""
        var lastCancelledId: Int = -1

        override fun ensureChannels() = Unit
        override fun showActiveLiveUpdate(
            id: Int,
            title: String,
            subtitle: String,
            progressPercent: Int?,
            categoryTag: String,
        ) {
            lastShownId = id
            lastShownTitle = title
            lastCategoryTag = categoryTag
        }

        override fun cancelLiveUpdate(id: Int) {
            lastCancelledId = id
        }

        override fun isPromotedNotificationSupported(): Boolean = true
    }

    private class StaticAuthRepo(
        private val urlFlow: MutableStateFlow<String>,
    ) : AuthRepository {
        override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(connectionState = ConnectionState.CONNECTED_V2, pairingId = "pair-a", gatewayId = "home-a", userId = "user-a", personaId = "role-a", momentReceipts = true, travelPlanRevision = true))
        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String): GatewayResult<AuthSessionData> =
            GatewayResult.Error("stub")
        override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> = GatewayResult.Error("stub")
        override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> = GatewayResult.Error("stub")
        override suspend fun getActiveSessionToken(): String = "tok_test"
        override suspend fun getGatewayBaseUrl(): String = urlFlow.value
        override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
        override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> = GatewayResult.Success(true)
        override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> = GatewayResult.Success(true)
        override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
    }
}
