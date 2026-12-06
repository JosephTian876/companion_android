package com.companion.space.feature

import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.DiagnosticsRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.home.HomeViewModel
import com.companion.space.feature.moment.MomentViewModel
import com.companion.space.feature.settings.MapDisplayPreference
import com.companion.space.feature.settings.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V180FlagshipIntegrationTest {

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
    fun settingsMapFeatureModeAndDynamicAvatarTheme_propagateAcrossGateHomeAndPreferences() = runTest(testDispatcher) {
        val settingsRepo = IntegrationFakeSettingsRepo()
        val companionRepo = IntegrationFakeCompanionRepo(
            serverMapAvailableFlow = MutableStateFlow(true),
            capabilitiesFlow = MutableStateFlow(ServerCapabilities(mapAvailable = true, statusProbed = true)),
            effectiveMapFlow = MutableStateFlow(true),
        )
        val settingsVm = SettingsViewModel(
            privacySettingsRepository = settingsRepo,
            authRepository = IntegrationFakeAuthRepo(),
            companionRepository = companionRepo,
            locationRepository = IntegrationFakeLocationRepo(),
            healthTelemetryRepository = IntegrationFakeHealthRepo(),
            diagnosticsRepository = IntegrationFakeDiagnosticsRepo(),
            hapticEngine = IntegrationNoOpHaptics(),
            liveUpdatesController = IntegrationNoOpLiveUpdates(),
        )
        val homeVm = HomeViewModel.createForTest(
            companionRepository = companionRepo,
            locationRepository = IntegrationFakeLocationRepo(),
            privacySettingsRepository = settingsRepo,
            healthTelemetryRepository = IntegrationFakeHealthRepo(),
            localJournalRepository = IntegrationFakeJournalRepo(),
            authRepository = IntegrationFakeAuthRepo(),
            hapticEngine = IntegrationNoOpHaptics(),
        )
        val settingsJob = backgroundScope.launch(testDispatcher) { settingsVm.uiState.collect {} }
        val homeJob = backgroundScope.launch(testDispatcher) { homeVm.uiState.collect {} }
        advanceUntilIdle()

        // Default AUTO + server map available -> enabled across Settings & Home
        assertEquals(MapFeatureMode.AUTO, settingsRepo.currentSettings().mapFeatureMode)
        assertTrue(settingsVm.uiState.value.effectiveMapEnabled)
        assertTrue(homeVm.uiState.value.effectiveMapEnabled)

        // Switching Settings to PURE_COMPANION persists canonical MapFeatureMode & disables Home map immediately
        settingsVm.setMapDisplayPreference(MapDisplayPreference.PURE_COMPANION)
        advanceUntilIdle()
        assertEquals(MapFeatureMode.PURE_COMPANION, settingsRepo.currentSettings().mapFeatureMode)
        assertFalse(settingsVm.uiState.value.effectiveMapEnabled)
        assertFalse(homeVm.uiState.value.effectiveMapEnabled)

        // Switching Settings to FULL_MAP enables map even when server reports mapAvailable=false
        companionRepo.serverMapAvailable.value = false
        companionRepo.effectiveMapEnabled.value = false
        settingsVm.setMapDisplayPreference(MapDisplayPreference.FULL_MAP)
        advanceUntilIdle()
        assertEquals(MapFeatureMode.FULL_MAP, settingsRepo.currentSettings().mapFeatureMode)
        assertTrue(settingsVm.uiState.value.effectiveMapEnabled)
        assertTrue(homeVm.uiState.value.effectiveMapEnabled)

        // Dynamic OKLCH avatar theme toggle & preset reset
        assertFalse(settingsVm.uiState.value.settings.dynamicAvatarThemeEnabled)
        settingsVm.setDynamicAvatarThemeEnabled(true)
        advanceUntilIdle()
        assertTrue(settingsVm.uiState.value.settings.dynamicAvatarThemeEnabled)

        settingsVm.setAccentPalette(AccentPalettePreset.DUSK_ROSE)
        advanceUntilIdle()
        assertFalse(settingsVm.uiState.value.settings.dynamicAvatarThemeEnabled)
        assertEquals(AccentPalettePreset.DUSK_ROSE, settingsVm.uiState.value.settings.accentPalette)

        settingsJob.cancel()
        homeJob.cancel()
    }

    @Test
    fun momentViewModel_gracefullySavesLocalOnlyMomentResultIntoNotebook() = runTest(testDispatcher) {
        val journalRepo = IntegrationFakeJournalRepo()
        val momentRepo = object : MomentRepository {
            override val recentMoments: Flow<List<MomentHistoryRecord>> = MutableStateFlow(emptyList())
            override suspend fun sendMoment(request: MomentUploadRequest): GatewayResult<MomentUploadResult> =
                GatewayResult.Success(
                    MomentUploadResult.savedLocalOnly(kind = request.kind, localMomentId = "local_mom_test"),
                )
        }
        val vm = MomentViewModel.createForTest(
            momentRepository = momentRepo,
            localJournalRepository = journalRepo,
            companionRepository = IntegrationFakeCompanionRepo(),
            locationRepository = IntegrationFakeLocationRepo(),
            privacySettingsRepository = IntegrationFakeSettingsRepo(),
            hapticEngine = IntegrationNoOpHaptics(),
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.updateCaption("雨后路边的小花开得很温柔")
        vm.sendMoment(effectiveMapEnabledOverride = false)
        advanceUntilIdle()

        assertTrue("savedLocalOnly must succeed gently", vm.uiState.value.sentSuccess)
        assertTrue("savedLocalOnly must set savedLocalFallback", vm.uiState.value.savedLocalFallback)
        assertTrue(vm.uiState.value.statusMessage.orEmpty().contains("时光"))
        assertEquals(1, journalRepo.savedEntries.size)
        assertEquals(NoteSyncStatus.LOCAL_ONLY, journalRepo.savedEntries.first().syncStatus)

        job.cancel()
    }

    @Test
    fun crossTrackIntegrationGuards_verifyUnifiedBottomSheet_hazeBackdrop_andGateWiring() {
        val mainJavaDir = listOf(File("src/main/java"), File("app/src/main/java"))
            .first { it.exists() && it.isDirectory }

        // 1. ZERO raw ModalBottomSheet( outside CompanionBottomSheet.kt & ZERO PureCompanionBottomSheet
        val rawSheetViolations = mutableListOf<String>()
        mainJavaDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            if (file.name != "CompanionBottomSheet.kt" && text.contains("ModalBottomSheet(")) {
                rawSheetViolations += "${file.name} still calls raw ModalBottomSheet("
            }
            if (text.contains("PureCompanionBottomSheet")) {
                rawSheetViolations += "${file.name} still references PureCompanionBottomSheet"
            }
        }
        assertTrue("BottomSheet unification violations: $rawSheetViolations", rawSheetViolations.isEmpty())

        // 2. MainActivity wires MapFeatureGate, OKLCH rememberAvatarSeedColor & WidgetStateStore sync
        val mainActivitySrc = File(mainJavaDir, "com/companion/space/MainActivity.kt").readText()
        assertTrue(mainActivitySrc.contains("companionRepository.effectiveMapEnabled"))
        assertTrue(mainActivitySrc.contains("rememberAvatarSeedColor"))
        assertTrue(mainActivitySrc.contains("dynamicAvatarSeedColor = dynamicAvatarSeedColor"))
        assertTrue(mainActivitySrc.contains("WidgetStateStore.updateThemeAndAppearance"))
        assertTrue(mainActivitySrc.contains("LocationTileComponentController.syncLocationTilesVisibility"))

        // 3. CompanionNavHost wires hardware GPU frosted glass source & unified effectiveMapEnabled
        val navHostSrc = File(mainJavaDir, "com/companion/space/ui/navigation/CompanionNavHost.kt").readText()
        assertTrue(navHostSrc.contains("botanicalGlassSource"))
        assertTrue(navHostSrc.contains("companionRepository.effectiveMapEnabled"))

        // 4. HomeScreen wires BotanicalAtmosphereCanvas online gate & rememberBreathingPulseScale
        val homeSrc = File(mainJavaDir, "com/companion/space/feature/home/HomeScreen.kt").readText()
        assertTrue(homeSrc.contains("isOnline = isOnline"))
        assertTrue(homeSrc.contains("rememberBreathingPulseScale"))
    }
}

private class IntegrationNoOpHaptics : HapticFeedbackEngine {
    override fun perform(emotion: HapticEmotion) = Unit
}

private class IntegrationNoOpLiveUpdates : LiveUpdatesController {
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

private class IntegrationFakeSettingsRepo : PrivacySettingsRepository {
    private val state = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.update(transform)
    }
}

private class IntegrationFakeCompanionRepo(
    serverMapAvailableFlow: MutableStateFlow<Boolean> = MutableStateFlow(false),
    capabilitiesFlow: MutableStateFlow<ServerCapabilities> = MutableStateFlow(ServerCapabilities()),
    effectiveMapFlow: MutableStateFlow<Boolean> = MutableStateFlow(false),
) : CompanionRepository {
    override val presence = MutableStateFlow(CompanionPresence(roleName = "林晚"))
    override val gatewayStatus = MutableStateFlow<GatewayStatusData?>(null)
    override val serverCapabilities = capabilitiesFlow
    override val serverMapAvailable = serverMapAvailableFlow
    override val effectiveMapEnabled = effectiveMapFlow
    override val handoffOffer = MutableStateFlow<HandoffOffer?>(null)
    override val nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)
    override suspend fun refreshAll() = GatewayResult.Success(presence.value)
    override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() = Unit
    override suspend fun fetchMapScene() = GatewayResult.Success(MapSceneState())
    override suspend fun sendSceneChat(message: String) = GatewayResult.Success("ok")
    override suspend fun triggerSceneAction(action: String) = GatewayResult.Success(MapSceneState())
    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}

private class IntegrationFakeLocationRepo : LocationRepository {
    override val latestSnapshot = MutableStateFlow<LocationSnapshot?>(null)
    override val isSharingActive = MutableStateFlow(false)
    override val motionState = MutableStateFlow("stationary")
    override val todayTrail: Flow<List<LocationTrailPoint>> = MutableStateFlow(emptyList())
    override val savedPlaces: Flow<List<SavedPlace>> = MutableStateFlow(emptyList())
    override suspend fun startSharing() = Unit
    override suspend fun stopSharing() = Unit
    override suspend fun pauseStealthOneHour() = Unit
    override suspend fun resumeFromStealth() = Unit
    override suspend fun revokeServerLocation() = GatewayResult.Success(true)
    override suspend fun uploadCurrentLocationNow() = GatewayResult.Success(LocationSnapshot())
    override suspend fun sendHeartbeat() = GatewayResult.Success(LocationSnapshot())
    override suspend fun savePlace(place: SavedPlace) = Unit
    override suspend fun deletePlace(id: Long) = Unit
}

private class IntegrationFakeHealthRepo : HealthTelemetryRepository {
    override val healthSummary = MutableStateFlow(HealthSummarySnapshot())
    override suspend fun isHealthConnectAvailable(): Boolean = false
    override suspend fun syncHealthIfEnabled() = GatewayResult.Success(healthSummary.value)
}

private class IntegrationFakeJournalRepo : LocalJournalRepository {
    private val entriesFlow = MutableStateFlow<List<DiaryEntry>>(emptyList())
    val savedEntries = mutableListOf<DiaryEntry>()
    private var nextId = 1L
    override val diaryEntries: Flow<List<DiaryEntry>> = entriesFlow
    override suspend fun addDiaryEntry(entry: DiaryEntry) { upsert(entry) }
    override suspend fun upsert(entry: DiaryEntry): Long {
        val id = if (entry.id > 0L) entry.id else nextId++
        val stored = entry.copy(id = id)
        savedEntries += stored
        entriesFlow.value = savedEntries.toList()
        return id
    }
    override fun search(query: String): Flow<List<DiaryEntry>> = entriesFlow.map { it }
    override suspend fun seedInitialAnniversariesIfEmpty() = Unit
}

private class IntegrationFakeAuthRepo : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(
        AuthState(connectionState = ConnectionState.CONNECTED_V2),
    )
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) =
        GatewayResult.Success(AuthSessionData())
    override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Success(AuthSessionData())
    override suspend fun refreshOrRecoverSession() = GatewayResult.Success(AuthSessionData())
    override suspend fun getActiveSessionToken(): String = "tok"
    override suspend fun getGatewayBaseUrl(): String = "https://companion.local"
    override suspend fun listPairedDevices() = GatewayResult.Success(emptyList<PairedDeviceInfo>())
    override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
}

private class IntegrationFakeDiagnosticsRepo : DiagnosticsRepository {
    override suspend fun runFullChainHealthCheck(): List<DiagnosticCheckItem> = emptyList()
    override fun formatSanitizedReport(items: List<DiagnosticCheckItem>): String = ""
}
