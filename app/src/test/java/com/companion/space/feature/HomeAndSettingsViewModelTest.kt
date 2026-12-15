package com.companion.space.feature

import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.CompanionWeather
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiagnosticStatus
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HapticIntensity
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.DiagnosticsRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.feature.games.GamesViewModel
import com.companion.space.feature.home.HomeViewModel
import com.companion.space.feature.settings.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HomeAndSettingsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun homeViewModel_bindsDynamicPresence_refreshes_andDismissesHandoff() = runTest(testDispatcher) {
        val companionRepo = FakeCompanionRepository(
            initialPresence = CompanionPresence(
                roleName = "林晚",
                moodLabel = "窗边小憩",
                moodEmoji = "🌙",
                localCity = "苏黎世",
                userCity = "北京",
                distanceKm = 7985.0,
                weather = CompanionWeather(condition = "snow", label = "小雪", temperatureC = -1.0, isNight = true),
                shortQuote = "窗外在下雪，记得添件外套。",
            ),
            initialHandoff = HandoffOffer(
                kind = "watch",
                title = "正在电脑端一起看《侧耳倾听》",
                url = "https://companion.local/watch",
            ),
        )
        val locationRepo = FakeLocationRepository()
        val settingsRepo = FakePrivacySettingsRepository()
        val healthRepo = FakeHealthTelemetryRepository()
        val journalRepo = FakeLocalJournalRepository()
        val authRepo = FakeAuthRepository()
        val haptics = RecordingHapticEngine()

        val viewModel = HomeViewModel(
            companionRepository = companionRepo,
            locationRepository = locationRepo,
            privacySettingsRepository = settingsRepo,
            healthTelemetryRepository = healthRepo,
            localJournalRepository = journalRepo,
            authRepository = authRepo,
            hapticEngine = haptics,
        )

        val collectorJob = backgroundScope.launch(testDispatcher) {
            viewModel.uiState.collect {}
        }

        val initial = viewModel.uiState.value
        assertEquals("林晚", initial.displayRoleName)
        assertFalse(initial.displayRoleName.contains("Bot", ignoreCase = true))
        assertEquals(7985.0, initial.presence.distanceKm!!, 1e-6)
        assertEquals("正在电脑端一起看《侧耳倾听》", initial.handoffOffer?.title)

        // Pull-to-refresh updates presence
        viewModel.refresh()
        assertEquals(1, companionRepo.refreshCallCount)
        assertFalse(viewModel.uiState.value.isRefreshing)

        // Dismiss handoff banner clears offer
        viewModel.dismissHandoff()
        assertNull(viewModel.uiState.value.handoffOffer)

        // Custom role alias overrides presence roleName cleanly
        settingsRepo.update { it.copy(customRoleAlias = "阿晚") }
        assertEquals("阿晚", viewModel.uiState.value.displayRoleName)

        collectorJob.cancel()
    }

    @Test
    fun settingsViewModel_privacyOptInsDefaultOff_andUpdateCleanly() = runTest(testDispatcher) {
        val settingsRepo = FakePrivacySettingsRepository()
        val authRepo = FakeAuthRepository()
        val companionRepo = FakeCompanionRepository()
        val locationRepo = FakeLocationRepository(settingsRepo)
        val healthRepo = FakeHealthTelemetryRepository()
        val diagnosticsRepo = FakeDiagnosticsRepository()
        val haptics = RecordingHapticEngine()
        val liveUpdates = FakeLiveUpdatesController()

        val viewModel = SettingsViewModel(
            privacySettingsRepository = settingsRepo,
            authRepository = authRepo,
            companionRepository = companionRepo,
            locationRepository = locationRepo,
            healthTelemetryRepository = healthRepo,
            diagnosticsRepository = diagnosticsRepo,
            hapticEngine = haptics,
            liveUpdatesController = liveUpdates,
        )

        val collectorJob = backgroundScope.launch(testDispatcher) {
            viewModel.uiState.collect {}
        }

        // Verify ALL privacy-sensitive toggles start OFF by default
        val defaults = viewModel.uiState.value.settings
        assertFalse(defaults.healthConnectEnabled)
        assertFalse(defaults.healthStepsEnabled)
        assertFalse(defaults.healthSleepEnabled)
        assertFalse(defaults.healthHeartRateEnabled)
        assertFalse(defaults.healthBloodPressureEnabled)
        assertFalse(defaults.nowPlayingEnabled)
        assertFalse(defaults.gentleRoutineEnabled)
        assertFalse(defaults.locationSharingEnabled)
        assertFalse(defaults.foregroundActivityEnabled)

        // Toggle opt-in switches cleanly
        viewModel.setHealthConnectEnabled(true)
        viewModel.setHealthStepsEnabled(true)
        viewModel.setNowPlayingEnabled(true)
        viewModel.setGentleRoutineEnabled(true)
        viewModel.setLocationSharingEnabled(true)
        viewModel.setCoordSystemMode(CoordSystemMode.GCJ02)
        viewModel.setThemeMode(ThemeMode.ATMOSPHERE_AUTO)
        viewModel.setHapticIntensity(HapticIntensity.SUBTLE)

        val updated = viewModel.uiState.value.settings
        assertTrue(updated.healthConnectEnabled)
        assertTrue(updated.healthStepsEnabled)
        assertTrue(updated.nowPlayingEnabled)
        assertTrue(updated.gentleRoutineEnabled)
        assertTrue(updated.locationSharingEnabled)
        assertEquals(LocationShareMode.FOREGROUND_ONLY, updated.effectiveLocationShareMode)
        assertEquals(CoordSystemMode.GCJ02, updated.coordSystemMode)
        assertEquals(ThemeMode.ATMOSPHERE_AUTO, updated.themeMode)
        assertEquals(HapticIntensity.SUBTLE, updated.hapticIntensity)
        assertEquals(listOf(HapticIntensity.SUBTLE), haptics.previews)
        viewModel.setHapticIntensity(HapticIntensity.STANDARD)
        viewModel.setHapticIntensity(HapticIntensity.OFF)
        assertEquals(listOf(HapticIntensity.SUBTLE, HapticIntensity.STANDARD), haptics.previews)
        assertEquals(HapticIntensity.OFF, viewModel.uiState.value.settings.hapticIntensity)
        assertTrue(locationRepo.isSharingActive.value)

        // Turning off Health Connect master switch cascades OFF to sub-metrics
        viewModel.setHealthConnectEnabled(false)
        assertFalse(viewModel.uiState.value.settings.healthConnectEnabled)
        assertFalse(viewModel.uiState.value.settings.healthStepsEnabled)

        // Diagnostics runs and produces items
        viewModel.runDiagnostics()
        assertEquals(1, viewModel.uiState.value.diagnosticItems.size)
        assertTrue(viewModel.formatSanitizedDiagnosticsReport().contains("OK"))

        collectorJob.cancel()
    }

    @Test
    fun gamesViewModel_mergesLiveNativeV2GamesAndDeduplicatesCanonicalKinds() = runTest(testDispatcher) {
        val companionRepo = FakeCompanionRepository()
        val togetherRepo = FakeTogetherRepository(
            initialStats = listOf(
                GameStatsRecord(gameType = "gomoku", gameTitle = "五子棋", userWins = 4, companionWins = 2, draws = 1)
            )
        )
        val settingsRepo = FakePrivacySettingsRepository()
        val haptics = RecordingHapticEngine()

        companionRepo.gatewayStatus.value = GatewayStatusData(
            apiVersion = "2.0",
            paired = true,
            games = GamesStatus(
                available = true,
                enabled = true,
                running = true,
                ready = true,
                games = listOf(
                    GameDescriptor(
                        gameType = "native_v2:gomoku",
                        label = "五子棋",
                        description = "陪伴游戏房间",
                        enabled = true,
                        mode = "native_v2",
                    ),
                    GameDescriptor(
                        gameType = "native_v2:tictactoe",
                        label = "井字棋",
                        description = "陪伴游戏房间",
                        enabled = true,
                        mode = "native_v2",
                    ),
                    GameDescriptor(
                        gameType = "native_v2:pig_dice",
                        label = "掷骰竞分",
                        description = "陪伴游戏房间",
                        enabled = true,
                        mode = "native_v2",
                    ),
                ),
            ),
        )

        val viewModel = GamesViewModel(
            companionRepository = companionRepo,
            togetherRepository = togetherRepo,
            privacySettingsRepository = settingsRepo,
            hapticEngine = haptics,
        )

        val collectorJob = backgroundScope.launch(testDispatcher) {
            viewModel.uiState.collect {}
        }

        val items = viewModel.uiState.value.games
        val gomokuItems = items.filter { it.gameType.substringAfter(':') == "gomoku" }
        assertEquals("Server native_v2:gomoku must deduplicate built-in gomoku", 1, gomokuItems.size)
        assertEquals("native_v2:gomoku", gomokuItems[0].gameType)
        assertEquals("五子棋", gomokuItems[0].title)
        assertEquals(4, gomokuItems[0].stats?.userWins)

        assertTrue(items.any { it.gameType == "native_v2:tictactoe" && it.title == "井字棋" })
        assertTrue(items.any { it.gameType == "native_v2:pig_dice" && it.title == "掷骰竞分" })

        collectorJob.cancel()
    }
}

private class FakeTogetherRepository(
    initialStats: List<GameStatsRecord> = emptyList(),
) : TogetherRepository {
    override val lastWatched: Flow<WatchResumeRecord?> = MutableStateFlow(null)
    override val localBooks: Flow<List<LocalBookRecord>> = MutableStateFlow(emptyList())
    override val gameStats: Flow<List<GameStatsRecord>> = MutableStateFlow(initialStats)

    override suspend fun createTogetherRoom(mode: String): GatewayResult<RoomCreateResult> =
        GatewayResult.Success(RoomCreateResult(url = "http://127.0.0.1:6322/join/tkt_1", mode = mode))

    override suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult> =
        GatewayResult.Success(RoomCreateResult(url = "http://127.0.0.1:6322/native/tok_1", mode = gameType))

    override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
    override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) = Unit
    override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
    override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
    override suspend fun uploadBookToTogether(
        roomId: String,
        resumeToken: String,
        fileName: String,
        bytes: ByteArray,
    ): GatewayResult<String> = GatewayResult.Success("test-book")

    override suspend fun importBookToTogetherRoom(
        roomUrl: String,
        fileName: String,
        bytes: ByteArray,
    ): GatewayResult<String> = GatewayResult.Success("test-book")
}

private class RecordingHapticEngine : HapticFeedbackEngine {
    val performed = mutableListOf<HapticEmotion>()
    val previews = mutableListOf<HapticIntensity>()
    override fun preview(intensity: HapticIntensity) {
        previews += intensity
        super.preview(intensity)
    }
    override fun perform(emotion: HapticEmotion) {
        performed += emotion
    }
}

private class FakeLiveUpdatesController : LiveUpdatesController {
    override fun ensureChannels() = Unit
    override fun showActiveLiveUpdate(
        id: Int,
        title: String,
        subtitle: String,
        progressPercent: Int?,
        categoryTag: String,
    ) = Unit

    override fun cancelLiveUpdate(id: Int) = Unit
    override fun isPromotedNotificationSupported(): Boolean = true
}

private class FakePrivacySettingsRepository(
    initial: PrivacySettings = PrivacySettings(),
) : PrivacySettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.update(transform)
    }
}

private class FakeCompanionRepository(
    initialPresence: CompanionPresence = CompanionPresence(),
    initialHandoff: HandoffOffer? = null,
) : CompanionRepository {
    override val presence = MutableStateFlow(initialPresence)
    override val gatewayStatus = MutableStateFlow<GatewayStatusData?>(null)
    override val handoffOffer = MutableStateFlow(initialHandoff)
    override val nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)
    var refreshCallCount = 0

    override suspend fun refreshAll(): GatewayResult<CompanionPresence> {
        refreshCallCount++
        return GatewayResult.Success(presence.value)
    }

    override suspend fun updateRoleAlias(alias: String): GatewayResult<String> {
        presence.update { it.copy(roleName = alias.ifBlank { "伙伴" }) }
        return GatewayResult.Success(alias)
    }

    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() {
        handoffOffer.value = null
    }

    override suspend fun fetchMapScene(): GatewayResult<MapSceneState> =
        GatewayResult.Success(MapSceneState())

    override suspend fun sendSceneChat(message: String): GatewayResult<String> =
        GatewayResult.Success("收到啦")

    override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> =
        GatewayResult.Success(MapSceneState())

    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}

private class FakeLocationRepository(private val preferences: PrivacySettingsRepository? = null) : LocationRepository {
    override suspend fun setLocationShareMode(mode: LocationShareMode) {
        isSharingActive.value = mode != LocationShareMode.OFF
        preferences?.update { it.copy(locationSharingEnabled = isSharingActive.value, locationShareMode = mode) }
    }

    override val latestSnapshot = MutableStateFlow<LocationSnapshot?>(null)
    override val isSharingActive = MutableStateFlow(false)
    override val motionState = MutableStateFlow("stationary")
    override val todayTrail: Flow<List<LocationTrailPoint>> = MutableStateFlow(emptyList())
    override val savedPlaces: Flow<List<SavedPlace>> = MutableStateFlow(emptyList())

    override suspend fun startSharing() {
        isSharingActive.value = true
    }

    override suspend fun stopSharing() {
        isSharingActive.value = false
    }

    override suspend fun pauseStealthOneHour() = Unit
    override suspend fun resumeFromStealth() = Unit
    override suspend fun revokeServerLocation(): GatewayResult<Boolean> = GatewayResult.Success(true)
    override suspend fun uploadCurrentLocationNow(): GatewayResult<LocationSnapshot> =
        GatewayResult.Success(LocationSnapshot(available = true))

    override suspend fun sendHeartbeat(): GatewayResult<LocationSnapshot> =
        GatewayResult.Success(LocationSnapshot(available = true))

    override suspend fun savePlace(place: SavedPlace) = Unit
    override suspend fun deletePlace(id: Long) = Unit
}

private class FakeLocalJournalRepository : LocalJournalRepository {
    private val entries = MutableStateFlow<List<DiaryEntry>>(emptyList())
    override val diaryEntries: Flow<List<DiaryEntry>> = entries
    override suspend fun addDiaryEntry(entry: DiaryEntry) {
        entries.update { listOf(entry) + it }
    }

    override suspend fun seedInitialAnniversariesIfEmpty() = Unit
}

private class FakeHealthTelemetryRepository : HealthTelemetryRepository {
    override val healthSummary = MutableStateFlow(HealthSummarySnapshot(todaySteps = 6420))
    override suspend fun isHealthConnectAvailable(): Boolean = true
    override suspend fun syncHealthIfEnabled(): GatewayResult<HealthSummarySnapshot> =
        GatewayResult.Success(healthSummary.value)
}

private class FakeAuthRepository : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(
        AuthState(
            connectionState = ConnectionState.CONNECTED_V2,
            baseUrl = "https://companion.local",
        ),
    )

    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(
        baseUrl: String,
        pairingToken: String,
        userId: String,
    ): GatewayResult<AuthSessionData> = GatewayResult.Success(AuthSessionData())

    override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> =
        GatewayResult.Success(AuthSessionData())

    override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> =
        GatewayResult.Success(AuthSessionData())

    override suspend fun getActiveSessionToken(): String = "session"
    override suspend fun getGatewayBaseUrl(): String = "https://companion.local"
    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> =
        GatewayResult.Success(emptyList())

    override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> =
        GatewayResult.Success(true)

    override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> =
        GatewayResult.Success(true)

    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
}

private class FakeDiagnosticsRepository : DiagnosticsRepository {
    override suspend fun runFullChainHealthCheck(): List<DiagnosticCheckItem> = listOf(
        DiagnosticCheckItem(
            id = "gateway_health",
            title = "网关连通性",
            status = DiagnosticStatus.PASS,
            detail = "OK",
            latencyMs = 24L,
        ),
    )

    override fun formatSanitizedReport(items: List<DiagnosticCheckItem>): String =
        items.joinToString("\n") { "${it.title}: ${it.detail}" }
}
