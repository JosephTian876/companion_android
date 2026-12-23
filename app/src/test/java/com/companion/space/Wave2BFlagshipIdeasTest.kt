package com.companion.space

import com.companion.space.core.backup.TimeCapsuleBackupManager
import com.companion.space.core.backup.TimeCapsuleCrypto
import com.companion.space.core.backup.TimeCapsuleFormatException
import com.companion.space.core.backup.TimeCapsulePassphraseException
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.GameStatsEntity
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.database.SavedPlaceDao
import com.companion.space.core.database.SavedPlaceEntity
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.GatewayCapabilities
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapServiceStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.TogetherStatus
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.settings.buildServerCapabilityRadar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class Wave2BFlagshipIdeasTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // Wave 2B #4A: Diagnostics Server Capability Radar
    // -------------------------------------------------------------------------

    @Test
    fun capabilityRadar_fullV2Server_reportsAll6ReadyWithAccurateGameCounts() {
        val externalGames = (1..62).map { idx ->
            GameDescriptor(
                gameType = "ext_game_$idx",
                label = "扩展游戏 $idx",
                enabled = true,
                engine = "plugin_v015",
                source = "game_companion",
            )
        }
        val builtinGames = listOf(
            GameDescriptor(gameType = "native_v2:gomoku", label = "五子棋", enabled = true, engine = "native_v2"),
            GameDescriptor(gameType = "native_v2:xiangqi", label = "中国象棋", enabled = true, engine = "native_v2"),
        )
        val status = GatewayStatusData(
            apiVersion = "2.7",
            paired = true,
            together = TogetherStatus(available = true, ready = true),
            games = GamesStatus(
                available = true,
                ready = true,
                providers = listOf("native_v2", "game_companion"),
                games = builtinGames + externalGames,
            ),
            map = MapServiceStatus(available = true, installed = true, running = true),
            capabilities = GatewayCapabilities(room = true, games = true, map = true, presence = true),
        )
        val caps = ServerCapabilities(
            mapAvailable = true,
            gamesAvailable = true,
            availableGames = builtinGames + externalGames,
            presenceSupported = true,
            statusProbed = true,
        )

        val radar = buildServerCapabilityRadar(
            gatewayStatus = status,
            serverCapabilities = caps,
            isPaired = true,
        )

        assertEquals(5, radar.size)
        assertTrue(radar.all { it.isReady })
        assertTrue(radar.first { it.id == "core_v2" }.detail.contains("v2.7"))
        val gamesRow = radar.first { it.id == "interactive_games" }
        assertTrue(gamesRow.detail.contains("64 款"))
        assertTrue(gamesRow.detail.contains("星光游戏伴侣"))
        assertTrue(radar.none { it.id == "builtin_games" })
        assertTrue(radar.first { it.id == "map_extension" }.isReady)
    }

    @Test
    fun capabilityRadar_unreadyServer_surfacesPlainChineseBlockers() {
        val status = GatewayStatusData(
            apiVersion = "2.7",
            paired = true,
            together = TogetherStatus(available = false, ready = false, blockers = listOf("电脑端统一房间端口未开启")),
            games = GamesStatus(available = false, ready = false, blockers = listOf("内置小游戏开关已关闭")),
            map = MapServiceStatus(available = false, reason = "未安装地图插件"),
            capabilities = GatewayCapabilities(room = false, games = false, map = false, presence = false),
        )
        val caps = ServerCapabilities(
            mapAvailable = false,
            gamesAvailable = false,
            presenceSupported = false,
            statusProbed = true,
        )

        val radar = buildServerCapabilityRadar(
            gatewayStatus = status,
            serverCapabilities = caps,
            isPaired = true,
        )

        assertTrue(radar.first { it.id == "core_v2" }.isReady)
        assertFalse(radar.first { it.id == "room_proxy" }.isReady)
        assertEquals("电脑端统一房间端口未开启", radar.first { it.id == "room_proxy" }.blockerHint)
        assertFalse(radar.first { it.id == "interactive_games" }.isReady)
        assertEquals("内置小游戏开关已关闭", radar.first { it.id == "interactive_games" }.blockerHint)
        assertFalse(radar.first { it.id == "map_extension" }.isReady)
        assertEquals("未安装地图插件", radar.first { it.id == "map_extension" }.blockerHint)
    }

    // -------------------------------------------------------------------------
    // Wave 2B #4B: Zero-Drop Game Room Network Roaming (LAN <-> Tailscale/5G)
    // -------------------------------------------------------------------------

    @Test
    fun rewriteRoomUrlForNewOrigin_preservesRoomPathVisitorTokenAndFragment() {
        val activeLanUrl =
            "http://192.168.1.25:6322/room/tok_xyz789?visitor_token=vt_secret_99&theme=dark&embed=1#board"
        val tailscaleGateway = "http://100.64.0.12:6322"

        val rewritten = GameRoomBridge.rewriteRoomUrlForNewOrigin(activeLanUrl, tailscaleGateway)
        assertEquals(
            "http://100.64.0.12:6322/room/tok_xyz789?visitor_token=vt_secret_99&theme=dark&embed=1#board",
            rewritten,
        )

        // Switching to HTTPS reverse-proxy keeps path & visitor_token intact
        val httpsRewritten = GameRoomBridge.rewriteRoomUrlForNewOrigin(
            activeRoomUrl = rewritten!!,
            newGatewayBaseUrl = "https://home.tailnet.ts.net",
        )
        assertEquals(
            "https://home.tailnet.ts.net/room/tok_xyz789?visitor_token=vt_secret_99&theme=dark&embed=1#board",
            httpsRewritten,
        )

        // Identical origin returns null so WebView does not needlessly reload
        assertNull(
            GameRoomBridge.rewriteRoomUrlForNewOrigin(
                activeRoomUrl = activeLanUrl,
                newGatewayBaseUrl = "http://192.168.1.25:6322/",
            ),
        )
    }

    @Test
    fun gamesViewModel_probeEndpointForRoomRoaming_emitsSwitchedHealthyBaseUrl() = runTest {
        val authRepo = FakeAuthRepoForWave2B(healthyEndpoint = "http://100.64.0.99:6322")
        val vm = GamesViewModel(
            companionRepository = FakeCompanionRepoForWave2B(),
            togetherRepository = FakeTogetherRepoForWave2B(),
            privacySettingsRepository = FakePrivacyRepoForWave2B(),
            hapticEngine = NoOpHaptic(),
            authRepository = authRepo,
            localJournalRepository = FakeLocalJournalRepoForWave2B(),
        )

        var emitted: String? = null
        val collectJob = launch {
            emitted = vm.roamedGatewayBaseUrl.first()
        }
        advanceUntilIdle()

        val probed = vm.probeEndpointForRoomRoaming()
        advanceUntilIdle()
        collectJob.join()

        assertEquals("http://100.64.0.99:6322", probed)
        assertEquals("http://100.64.0.99:6322", emitted)
    }

    // -------------------------------------------------------------------------
    // Wave 2B #5: Encrypted Time Capsule Backup / Restore (.cspace)
    // -------------------------------------------------------------------------

    @Test
    fun timeCapsuleCrypto_roundTripAndRejectsWrongPassphraseAndTampering() {
        val secretJson = """{"diaries":[{"title":"冬夜围炉","content":"和星澜一起下五子棋"}]}"""
        val plainBytes = secretJson.toByteArray(StandardCharsets.UTF_8)

        val archive = TimeCapsuleCrypto.encrypt(
            plainJsonBytes = plainBytes,
            passphrase = "starlight-2026",
            iterations = 20_000,
        )

        assertEquals("CSPACE01", String(archive.copyOfRange(0, 8), StandardCharsets.US_ASCII))
        assertFalse(String(archive, StandardCharsets.ISO_8859_1).contains("冬夜围炉"))

        val decrypted = TimeCapsuleCrypto.decrypt(archive, "starlight-2026")
        assertArrayEquals(plainBytes, decrypted)

        // Wrong passphrase must fail with TimeCapsulePassphraseException
        var passphraseFailed = false
        try {
            TimeCapsuleCrypto.decrypt(archive, "wrong-pass")
        } catch (_: TimeCapsulePassphraseException) {
            passphraseFailed = true
        }
        assertTrue("Wrong passphrase must be rejected", passphraseFailed)

        // Tampering ciphertext last byte must fail AEAD tag check
        val tamperedCipher = archive.copyOf()
        tamperedCipher[tamperedCipher.lastIndex] = (tamperedCipher.last().toInt() xor 0xFF).toByte()
        var tamperFailed = false
        try {
            TimeCapsuleCrypto.decrypt(tamperedCipher, "starlight-2026")
        } catch (_: TimeCapsulePassphraseException) {
            tamperFailed = true
        }
        assertTrue("Tampered ciphertext must be rejected", tamperFailed)

        // Invalid magic must fail with TimeCapsuleFormatException
        val badHeader = archive.copyOf()
        badHeader[0] = 'X'.code.toByte()
        var formatFailed = false
        try {
            TimeCapsuleCrypto.decrypt(badHeader, "starlight-2026")
        } catch (_: TimeCapsuleFormatException) {
            formatFailed = true
        }
        assertTrue("Invalid magic must be rejected", formatFailed)
    }

    @Test
    fun timeCapsuleBackupManager_exportImportRoundTripRestoresEntitiesAndMediaIdempotently() = runTest {
        val srcRoot = Files.createTempDirectory("cspace_src_").toFile()
        val dstRoot = Files.createTempDirectory("cspace_dst_").toFile()
        try {
            val photoDir = File(srcRoot, "journal_media").apply { mkdirs() }
            val photoFile = File(photoDir, "coffee_sunset.png")
            val photoBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6)
            photoFile.writeBytes(photoBytes)

            val srcDiaryDao = InMemoryDiaryDao(
                mutableListOf(
                    DiaryEntryEntity(
                        id = 1L,
                        title = "晚风与拿铁",
                        content = "一起散步喝咖啡",
                        moodEmoji = "☕",
                        authorRole = "星澜",
                        createdAtMs = 1_700_000_000_000L,
                        updatedAtMs = 1_700_000_050_000L,
                        tagsCsv = "日常,咖啡",
                        imageUri = photoFile.absolutePath,
                        isPinned = true,
                    ),
                ),
            )
            val srcAnnivDao = InMemoryAnniversaryDao(
                mutableListOf(
                    AnniversaryEntity(id = 1L, title = "初遇纪念日", targetDateIso = "2026-05-20", emoji = "🌿"),
                ),
            )
            val srcGameDao = InMemoryGameStatsDao(
                mutableListOf(
                    GameStatsEntity("native_v2:gomoku", "五子棋", userWins = 7, companionWins = 5, draws = 2, lastPlayedAtMs = 999L),
                ),
            )
            val srcBookDao = InMemoryLocalBookDao(
                mutableListOf(
                    LocalBookEntity(id = 1L, title = "小王子", fileName = "prince.txt", mimeType = "text/plain", chapterTitle = "第三章", paragraphIndex = 12, updatedAtMs = 500L),
                ),
            )
            val srcPlaceDao = InMemorySavedPlaceDao(
                mutableListOf(
                    SavedPlaceEntity(id = 1L, name = "温暖小屋", kind = "home", latitude = 31.2304, longitude = 121.4737),
                ),
            )
            val srcMomentDao = InMemoryMomentDao(
                mutableListOf(
                    MomentHistoryEntity(id = 1L, momentId = "mom_001", kind = "photo", caption = "下雪了", locationLabel = "上海", pinnedToMap = true, createdAtMs = 888L),
                ),
            )

            val srcManager = TimeCapsuleBackupManager(
                diaryEntryDao = srcDiaryDao,
                anniversaryDao = srcAnnivDao,
                gameStatsDao = srcGameDao,
                localBookDao = srcBookDao,
                savedPlaceDao = srcPlaceDao,
                momentHistoryDao = srcMomentDao,
                mediaRootDir = srcRoot,
                appVersion = "1.0.0-beta.2",
            )

            val baos = ByteArrayOutputStream()
            val exportRes = srcManager.exportToStream(baos, passphrase = "my-secret-capsule", iterations = 20_000)
            assertTrue(exportRes.isSuccess)
            val exportSummary = exportRes.getOrThrow()
            assertEquals(1, exportSummary.diaryCount)
            assertEquals(1, exportSummary.mediaFileCount)

            val dstDiaryDao = InMemoryDiaryDao()
            val dstAnnivDao = InMemoryAnniversaryDao()
            val dstGameDao = InMemoryGameStatsDao()
            val dstBookDao = InMemoryLocalBookDao()
            val dstPlaceDao = InMemorySavedPlaceDao()
            val dstMomentDao = InMemoryMomentDao()

            val dstManager = TimeCapsuleBackupManager(
                diaryEntryDao = dstDiaryDao,
                anniversaryDao = dstAnnivDao,
                gameStatsDao = dstGameDao,
                localBookDao = dstBookDao,
                savedPlaceDao = dstPlaceDao,
                momentHistoryDao = dstMomentDao,
                mediaRootDir = dstRoot,
                appVersion = "1.0.0-beta.2",
            )

            // Wrong passphrase leaves target DB 100% untouched
            val wrongRes = dstManager.importFromStream(ByteArrayInputStream(baos.toByteArray()), "wrong-pass")
            assertTrue(wrongRes.isFailure)
            assertEquals(0, dstDiaryDao.getAll().size)

            // Valid import restores all 6 tables + extracts binary media cleanly
            val importRes = dstManager.importFromStream(ByteArrayInputStream(baos.toByteArray()), "my-secret-capsule")
            assertTrue(importRes.isSuccess)
            val restoredDiaries = dstDiaryDao.getAll()
            assertEquals(1, restoredDiaries.size)
            assertEquals("晚风与拿铁", restoredDiaries.first().title)
            val restoredMediaFile = File(restoredDiaries.first().imageUri)
            assertTrue("Restored media file must exist", restoredMediaFile.isFile)
            assertArrayEquals(photoBytes, restoredMediaFile.readBytes())
            assertEquals(1, dstAnnivDao.getAll().size)
            assertEquals(7, dstGameDao.getByType("native_v2:gomoku")?.userWins)
            assertEquals(1, dstBookDao.getAll().size)
            assertEquals(1, dstPlaceDao.getAll().size)
            assertEquals(1, dstMomentDao.getAll().size)

            // Re-importing the exact same backup is idempotent (zero duplicate rows!)
            val secondImport = dstManager.importFromStream(ByteArrayInputStream(baos.toByteArray()), "my-secret-capsule")
            assertTrue(secondImport.isSuccess)
            assertEquals(1, dstDiaryDao.getAll().size)
            assertEquals(1, dstAnnivDao.getAll().size)
            assertEquals(1, dstPlaceDao.getAll().size)
            assertEquals(1, dstMomentDao.getAll().size)
        } finally {
            srcRoot.deleteRecursively()
            dstRoot.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // Wave 2B #9: Post-Match Result Capsule -> One-Tap Save to Local Journal
    // -------------------------------------------------------------------------

    @Test
    fun saveMatchResultToJournal_writesLocalDiaryDraftWithZeroNetworkCalls() = runTest {
        val journalRepo = FakeLocalJournalRepoForWave2B()
        val vm = GamesViewModel(
            companionRepository = FakeCompanionRepoForWave2B(roleName = "星澜"),
            togetherRepository = FakeTogetherRepoForWave2B(),
            privacySettingsRepository = FakePrivacyRepoForWave2B(),
            hapticEngine = NoOpHaptic(),
            clockMs = { 1_750_000_000_000L },
            localJournalRepository = journalRepo,
        )
        // Activate uiState collection so roleName resolves to "星澜"
        val stateJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        var savedNoteId: Long? = null
        vm.saveMatchResultToJournal(
            gameType = "native_v2:gomoku",
            gameTitle = "五子棋",
            outcome = "win",
            summary = "32 手连五绝杀",
            onSaved = { savedNoteId = it },
        )
        vm.saveMatchResultToJournal(
            gameType = "native_v2:gomoku",
            gameTitle = "五子棋",
            outcome = "win",
            summary = "32 手连五绝杀",
            onSaved = { savedNoteId = it },
        )
        advanceUntilIdle()
        stateJob.cancel()

        assertNotNull(savedNoteId)
        assertEquals(1, journalRepo.savedEntries.size)
        val entry = journalRepo.savedEntries.first()
        assertEquals("和星澜玩了「五子棋」", entry.title)
        assertEquals("🏆", entry.moodEmoji)
        assertTrue(entry.content.contains("我赢了这一局"))
        assertTrue(entry.content.contains("32 手连五绝杀"))
        assertTrue(entry.tagsCsv.contains("游戏回忆"))
        assertTrue(entry.isDraft)
    }

    // -------------------------------------------------------------------------
    // Minimal In-Memory Test Fakes
    // -------------------------------------------------------------------------

    private class NoOpHaptic : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
    }

    private class FakePrivacyRepoForWave2B : PrivacySettingsRepository {
        private val flow = MutableStateFlow(PrivacySettings())
        override val settings: Flow<PrivacySettings> = flow
        override suspend fun currentSettings(): PrivacySettings = flow.value
        override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
            flow.value = transform(flow.value)
        }
    }

    private class FakeAuthRepoForWave2B(
        private val healthyEndpoint: String?,
    ) : AuthRepository {
        override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(connectionState = ConnectionState.CONNECTED_V2))
        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String): GatewayResult<AuthSessionData> =
            GatewayResult.Error("stub")
        override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> = GatewayResult.Error("stub")
        override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> = GatewayResult.Error("stub")
        override suspend fun getActiveSessionToken(): String = "tok"
        override suspend fun getGatewayBaseUrl(): String = healthyEndpoint ?: "http://192.168.1.25:6322"
        override suspend fun probeAndSwitchHealthyEndpoint(): String? = healthyEndpoint
        override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
        override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> = GatewayResult.Success(true)
        override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> = GatewayResult.Success(true)
        override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
    }

    private class FakeCompanionRepoForWave2B(roleName: String = "伙伴") : CompanionRepository {
        override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence(roleName = roleName))
        override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
        override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
        override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
        override suspend fun refreshAll(): GatewayResult<CompanionPresence> = GatewayResult.Success(presence.value)
        override suspend fun updateRoleAlias(alias: String): GatewayResult<String> = GatewayResult.Success(alias)
        override fun startRealtimePush() = Unit
        override fun stopRealtimePush() = Unit
        override fun dismissHandoff() = Unit
        override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Error("stub")
        override suspend fun sendSceneChat(message: String): GatewayResult<String> = GatewayResult.Error("stub")
        override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Error("stub")
        override suspend fun buildAuthenticatedMapUrl(): String? = null
        override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
    }

    private class FakeTogetherRepoForWave2B : TogetherRepository {
        override val lastWatched: Flow<WatchResumeRecord?> = MutableStateFlow(null)
        override val localBooks: Flow<List<LocalBookRecord>> = MutableStateFlow(emptyList())
        override val gameStats: Flow<List<GameStatsRecord>> = MutableStateFlow(emptyList())
        override suspend fun createTogetherRoom(mode: String): GatewayResult<RoomCreateResult> = GatewayResult.Error("stub")
        override suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult> = GatewayResult.Error("stub")
        override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
        override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) = Unit
        override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
        override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
        override suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray): GatewayResult<String> =
            GatewayResult.Success("test-book")
        override suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray): GatewayResult<String> =
            GatewayResult.Success("test-book")
    }

    private class FakeLocalJournalRepoForWave2B : LocalJournalRepository {
        val savedEntries = mutableListOf<DiaryEntry>()
        private var nextId = 100L
        override val diaryEntries: Flow<List<DiaryEntry>> = MutableStateFlow(emptyList())
        override suspend fun addDiaryEntry(entry: DiaryEntry) {
            upsert(entry)
        }
        override suspend fun upsert(entry: DiaryEntry): Long {
            val id = if (entry.id > 0L) entry.id else nextId++
            savedEntries.add(entry.copy(id = id))
            return id
        }
        override suspend fun seedInitialAnniversariesIfEmpty() = Unit
    }

    private class InMemoryDiaryDao(
        private val items: MutableList<DiaryEntryEntity> = mutableListOf(),
    ) : DiaryEntryDao {
        override suspend fun findId(stableId: String): Long? = null
        private var nextId = (items.maxOfOrNull { it.id } ?: 0L) + 1L
        override fun observeAll(): Flow<List<DiaryEntryEntity>> = MutableStateFlow(items.toList())
        override suspend fun getAll(): List<DiaryEntryEntity> = items.toList()
        override suspend fun getById(id: Long): DiaryEntryEntity? = items.firstOrNull { it.id == id }
        override suspend fun insert(entity: DiaryEntryEntity): Long = upsert(entity)
        override suspend fun cancelShare(id: Long, key: String) = error("unused")
        override suspend fun pendingIds(pairing: String, after: Long, limit: Int) = emptyList<Long>()
        override suspend fun queueShare(id: Long, stableId: String, version: Long, pairing: String, key: String, payload: String) = error("unused")
        override suspend fun setDelivery(id: Long, key: String, state: String) = error("unused")
        override suspend fun finishShare(id: Long, key: String, state: String, momentId: String, syncedAt: Long) = error("unused")
        override suspend fun attachmentInUse(path: String) = items.any { it.imageUri == path || it.audioUri == path }
        override suspend fun updateExisting(entity: DiaryEntryEntity): Int {
            if (getById(entity.id) == null) return 0
            upsert(entity)
            return 1
        }
        override suspend fun upsert(entity: DiaryEntryEntity): Long {
            val id = if (entity.id > 0L) entity.id else nextId++
            items.removeAll { it.id == id }
            items.add(entity.copy(id = id))
            return id
        }
        override fun search(query: String): Flow<List<DiaryEntryEntity>> = MutableStateFlow(emptyList())
        override suspend fun togglePin(id: Long, pinned: Boolean, updatedAtMs: Long) = Unit
        override suspend fun markSynced(id: Long, momentId: String, syncedAtMs: Long) = Unit
        override suspend fun markPendingSync(id: Long, updatedAtMs: Long) = Unit
        override suspend fun clearPendingSync(id: Long, updatedAtMs: Long) = Unit
        override fun observePendingSync(): Flow<List<DiaryEntryEntity>> = MutableStateFlow(emptyList())
        override suspend fun getPendingSync(): List<DiaryEntryEntity> = emptyList()
        override suspend fun deleteById(id: Long) {
            items.removeAll { it.id == id }
        }
    }

    private class InMemoryAnniversaryDao(
        private val items: MutableList<AnniversaryEntity> = mutableListOf(),
    ) : AnniversaryDao {
        private var nextId = (items.maxOfOrNull { it.id } ?: 0L) + 1L
        override fun observeAll(): Flow<List<AnniversaryEntity>> = MutableStateFlow(items.toList())
        override suspend fun getAll(): List<AnniversaryEntity> = items.toList()
        override suspend fun getById(id: Long) = getAll().firstOrNull { it.id == id }
        override suspend fun count(): Int = items.size
        override suspend fun insertAll(entities: List<AnniversaryEntity>) {
            entities.forEach { upsert(it) }
        }
        override suspend fun upsert(entity: AnniversaryEntity): Long {
            val id = if (entity.id > 0L) entity.id else nextId++
            items.removeAll { it.id == id }
            items.add(entity.copy(id = id))
            return id
        }
    }

    private class InMemoryGameStatsDao(
        private val items: MutableList<GameStatsEntity> = mutableListOf(),
    ) : GameStatsDao {
        override suspend fun claimRound(round: com.companion.space.core.database.GameRoundEntity) = 1L
        override suspend fun roundOutcome(identity: String): String? = null
        override fun observeAll(): Flow<List<GameStatsEntity>> = MutableStateFlow(items.toList())
        override suspend fun getAll(): List<GameStatsEntity> = items.toList()
        override suspend fun getByType(gameType: String): GameStatsEntity? = items.firstOrNull { it.gameType == gameType }
        override suspend fun upsert(entity: GameStatsEntity) {
            items.removeAll { it.gameType == entity.gameType }
            items.add(entity)
        }
    }

    private class InMemoryLocalBookDao(
        private val items: MutableList<LocalBookEntity> = mutableListOf(),
    ) : LocalBookDao {
        private var nextId = (items.maxOfOrNull { it.id } ?: 0L) + 1L
        override fun observeAll(): Flow<List<LocalBookEntity>> = MutableStateFlow(items.toList())
        override suspend fun getAll(): List<LocalBookEntity> = items.toList()
        override suspend fun getById(id: Long): LocalBookEntity? = items.firstOrNull { it.id == id }
        override suspend fun upsert(entity: LocalBookEntity): Long {
            val id = if (entity.id > 0L) entity.id else nextId++
            items.removeAll { it.id == id }
            items.add(entity.copy(id = id))
            return id
        }
        override suspend fun updateProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int, updatedAtMs: Long) = Unit
        override suspend fun markSynced(bookId: Long, path: String, pairing: String, remoteId: String) = 1
    }

    private class InMemorySavedPlaceDao(
        private val items: MutableList<SavedPlaceEntity> = mutableListOf(),
    ) : SavedPlaceDao {
        private var nextId = (items.maxOfOrNull { it.id } ?: 0L) + 1L
        override fun observeAll(): Flow<List<SavedPlaceEntity>> = MutableStateFlow(items.toList())
        override suspend fun getAll(): List<SavedPlaceEntity> = items.toList()
        override suspend fun upsert(entity: SavedPlaceEntity): Long {
            val id = if (entity.id > 0L) entity.id else nextId++
            items.removeAll { it.id == id }
            items.add(entity.copy(id = id))
            return id
        }
        override suspend fun deleteById(id: Long) {
            items.removeAll { it.id == id }
        }
    }

    private class InMemoryMomentDao(
        private val items: MutableList<MomentHistoryEntity> = mutableListOf(),
    ) : MomentHistoryDao {
        private var nextId = (items.maxOfOrNull { it.id } ?: 0L) + 1L
        override fun observeRecent(limit: Int): Flow<List<MomentHistoryEntity>> = MutableStateFlow(items.take(limit))
        override suspend fun getAll(): List<MomentHistoryEntity> = items.toList()
        override suspend fun insert(entity: MomentHistoryEntity): Long {
            val id = if (entity.id > 0L) entity.id else nextId++
            items.add(entity.copy(id = id))
            return id
        }
    }
}
