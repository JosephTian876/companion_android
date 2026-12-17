package com.companion.space.core

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.GameStatsEntity
import com.companion.space.core.database.GeofenceEventEntity
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.database.LocationTrailEntity
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.database.SavedPlaceEntity
import com.companion.space.core.database.WatchResumeEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompanionDatabaseTest {

    private lateinit var db: CompanionDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CompanionDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun resultIsCommittedOnceForTheSameBoardRound() = runBlocking {
        val rounds = db.gameStatsDao()
        assertEquals("win", rounds.recordRound("sample-1", "board:gomoku", "五子棋", "win"))
        assertEquals("win", rounds.recordRound("sample-1", "board:gomoku", "五子棋", "draw"))
        assertEquals("draw", rounds.recordRound("sample-2", "board:gomoku", "五子棋", "draw"))
        val totals = requireNotNull(rounds.getByType("board:gomoku"))
        assertEquals(1, totals.userWins)
        assertEquals(1, totals.draws)
    }

    @Test
    fun persistsSavedPlacesTrailDiaryAnniversariesGamesWatchBooksAndMoments() = runBlocking {
        // 1. Saved Places (with parent_name)
        val placeId = db.savedPlaceDao().upsert(
            SavedPlaceEntity(
                name = "温馨小窝",
                kind = "home",
                latitude = 39.934512,
                longitude = 116.455123,
                radiusMeters = 150f,
                aliasesCsv = "家,宿舍",
                parentName = "滨河社区",
            )
        )
        val places = db.savedPlaceDao().observeAll().first()
        assertEquals(1, places.size)
        assertEquals(placeId, places[0].id)
        assertEquals(listOf("家", "宿舍"), places[0].toDomain().aliases)
        assertEquals("滨河社区", places[0].toDomain().parentName)

        // 2. Location Trail (6-decimal precision preserved)
        val now = System.currentTimeMillis()
        db.locationTrailDao().insert(
            LocationTrailEntity(
                latitude = 39.934512,
                longitude = 116.455123,
                coordSystem = "wgs84",
                provider = "gps",
                accuracyMeters = 4.2f,
                addressLabel = "北京市朝阳区 · 三里屯路附近",
                motionState = "walking",
                recordedAtMs = now,
            )
        )
        val trail = db.locationTrailDao().observeSince(now - 60_000L).first()
        assertEquals(1, trail.size)
        assertEquals(39.934512, trail[0].latitude, 1e-9)
        assertEquals("北京市朝阳区 · 三里屯路附近", trail[0].addressLabel)

        // 3. Diary Entries
        db.diaryEntryDao().insert(
            DiaryEntryEntity(
                title = "晚霞与热红茶",
                content = "今天下班路上看到了橘子海般的晚霞。",
                moodEmoji = "🌅",
                authorRole = "小星",
                createdAtMs = now,
            )
        )
        val diaries = db.diaryEntryDao().observeAll().first()
        assertEquals(1, diaries.size)
        assertEquals("晚霞与热红茶", diaries[0].title)

        // 4. Anniversaries
        db.anniversaryDao().upsert(
            AnniversaryEntity(
                title = "初遇纪念日",
                targetDateIso = "2026-12-01",
                emoji = "❄️",
                note = "雪夜琴声",
            )
        )
        assertEquals(1, db.anniversaryDao().count())

        // 5. Game Stats
        db.gameStatsDao().upsert(
            GameStatsEntity(
                gameType = "gomoku",
                gameTitle = "五子棋",
                userWins = 3,
                companionWins = 2,
                draws = 1,
                lastPlayedAtMs = now,
            )
        )
        val gomoku = db.gameStatsDao().getByType("gomoku")
        assertNotNull(gomoku)
        assertEquals(3, gomoku?.userWins)
        assertEquals(2, gomoku?.companionWins)

        // 6. Watch Resume
        db.watchResumeDao().upsert(
            WatchResumeEntity(
                mediaUrl = "http://192.168.1.5:6322/media/movie.mp4",
                title = "冬日奏鸣曲",
                positionMs = 125_400L,
                durationMs = 5_400_000L,
                updatedAtMs = now,
            )
        )
        val latestWatch = db.watchResumeDao().observeLatest().first()
        assertEquals(125_400L, latestWatch?.positionMs)

        // 7. Local Books & Progress Update
        val bookId = db.localBookDao().upsert(
            LocalBookEntity(
                title = "本地导入书目",
                fileName = "local_story.epub",
                mimeType = "application/epub+zip",
                chapterTitle = "第一章",
                paragraphIndex = 0,
                totalParagraphs = 120,
                localPath = "/files/books/local_story.epub",
                syncedToServer = false,
                updatedAtMs = now,
            )
        )
        db.localBookDao().updateProgress(bookId, "第三章", 42, now + 1000L)
        val savedBook = db.localBookDao().getById(bookId)
        assertEquals("第三章", savedBook?.chapterTitle)
        assertEquals(42, savedBook?.paragraphIndex)

        // 8. Moment History
        db.momentHistoryDao().insert(
            MomentHistoryEntity(
                momentId = "mom_001",
                kind = "photo",
                caption = "窗外初雪",
                locationLabel = "朝阳区",
                pinnedToMap = true,
                createdAtMs = now,
            )
        )
        val moments = db.momentHistoryDao().observeRecent().first()
        assertEquals(1, moments.size)
        assertTrue(moments[0].pinnedToMap)

        // 9. Geofence Arrival/Departure Event Timeline
        db.geofenceEventDao().insert(
            GeofenceEventEntity(
                placeName = "温馨小窝",
                placeKind = "home",
                eventType = "enter",
                latitude = 39.934512,
                longitude = 116.455123,
                occurredAtMs = now,
            )
        )
        val events = db.geofenceEventDao().observeSince(now - 60_000L).first()
        assertEquals(1, events.size)
        assertEquals("enter", events[0].eventType)
        assertEquals("温馨小窝", events[0].placeName)
    }
}
