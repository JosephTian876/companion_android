package com.companion.space.feature

import android.content.Intent
import android.net.Uri
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayCapabilities
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LifeSignalCardPayload
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapServiceStatus
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TripPlan
import com.companion.space.core.signals.BatteryContextSnapshot
import com.companion.space.core.signals.DeviceRouteSnapshot
import com.companion.space.core.signals.DndSignalSnapshot
import com.companion.space.core.signals.NextAlarmSnapshot
import com.companion.space.core.signals.SystemContextSnapshot
import com.companion.space.core.signals.WifiAnchorSnapshot
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.home.AnniversaryCountdownMath
import com.companion.space.feature.home.AnniversaryEditor
import kotlinx.coroutines.CompletableDeferred
import com.companion.space.core.health.selectedHealthPermissions
import androidx.health.connect.client.records.RestingHeartRateRecord
import com.companion.space.feature.home.HomeViewModel
import com.companion.space.feature.home.RhythmItemKind
import com.companion.space.feature.home.TodayRhythmPlanner
import com.companion.space.feature.moment.MomentFallbackPolicy
import com.companion.space.feature.moment.MomentViewModel
import com.companion.space.feature.notebook.NotebookViewModel
import com.companion.space.feature.together.TogetherHubSegment
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.navigation.AppDestination
import com.companion.space.ui.navigation.CompanionNavTab
import com.companion.space.ui.navigation.IncomingAppAction
import com.companion.space.ui.navigation.MapExperienceGate
import com.companion.space.ui.navigation.parseIntentToAppAction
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V180Golden4TabHomeAndNotebookTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // 1. Golden 4-Tab Dynamic Information Architecture & Map Gate
    // -------------------------------------------------------------------------

    @Test
    fun golden4Tab_switchesCleanlyBetweenPureCompanionAndFullMap_withSafeGuards() {
        // Pure Companion + Games Mode -> Golden 4-Tab: 陪伴 · 一起 · 游戏 · 设置
        val pureTabs = CompanionNavTab.visibleTabs(effectiveMapEnabled = false, effectiveGamesEnabled = true)
        assertEquals(4, pureTabs.size)
        assertEquals(listOf("陪伴", "一起", "游戏", "设置"), pureTabs.map { it.label })
        assertFalse(pureTabs.contains(CompanionNavTab.MAP))
        assertTrue(pureTabs.contains(CompanionNavTab.GAMES))
        assertFalse(pureTabs.contains(CompanionNavTab.MOMENTS))

        // Full Map + Games Mode -> Balanced 5-Tab: 陪伴 · 一起 · 游戏 · 位置 · 设置
        val fullTabs = CompanionNavTab.visibleTabs(effectiveMapEnabled = true, effectiveGamesEnabled = true)
        assertEquals(5, fullTabs.size)
        assertEquals(listOf("陪伴", "一起", "游戏", "位置", "设置"), fullTabs.map { it.label })

        // Map Only (no Games) -> 4-Tab: 陪伴 · 一起 · 位置 · 设置
        val mapOnlyTabs = CompanionNavTab.visibleTabs(effectiveMapEnabled = true, effectiveGamesEnabled = false)
        assertEquals(4, mapOnlyTabs.size)
        assertEquals(listOf("陪伴", "一起", "位置", "设置"), mapOnlyTabs.map { it.label })

        // Minimal (no Map, no Games) -> 3-Tab: 陪伴 · 一起 · 设置
        val minimalTabs = CompanionNavTab.visibleTabs(effectiveMapEnabled = false, effectiveGamesEnabled = false)
        assertEquals(3, minimalTabs.size)
        assertEquals(listOf("陪伴", "一起", "设置"), minimalTabs.map { it.label })

        // MOMENTS_TAB is retired from bottom nav (hot-upgrade redirect -> HOME -> NOTEBOOK); NOTEBOOK is pushed full-screen
        assertFalse(AppDestination.isMainTabRoute(AppDestination.MOMENTS_TAB))
        assertFalse(AppDestination.isMainTabRoute(AppDestination.NOTEBOOK))
        assertTrue(AppDestination.isMainTabRoute(MainTab.GAMES.route))

        // GAMES tab resolves to GAMES when enabled, and falls back safely to TOGETHER when hidden
        assertEquals(
            CompanionNavTab.GAMES,
            CompanionNavTab.resolveSelectedTab(MainTab.GAMES.route, effectiveMapEnabled = false, effectiveGamesEnabled = true),
        )
        assertEquals(
            CompanionNavTab.GAMES,
            CompanionNavTab.resolveSelectedTab(MainTab.GAMES.route, effectiveMapEnabled = true, effectiveGamesEnabled = true),
        )
        assertEquals(
            CompanionNavTab.TOGETHER,
            CompanionNavTab.resolveSelectedTab(MainTab.GAMES.route, effectiveMapEnabled = false, effectiveGamesEnabled = false),
        )
        assertEquals(
            listOf("影音伴读", "一起玩"),
            TogetherHubSegment.entries.map { it.label },
        )

        // Guard redirects off MAP when map switches OFF, off GAMES when games off, and redirects legacy MOMENTS_TAB to HOME
        assertEquals(
            MainTab.HOME.route,
            CompanionNavTab.resolveGuardRedirectRoute(MainTab.MAP.route, effectiveMapEnabled = false),
        )
        assertNull(
            CompanionNavTab.resolveGuardRedirectRoute(MainTab.HOME.route, effectiveMapEnabled = false),
        )
        assertEquals(
            MainTab.HOME.route,
            CompanionNavTab.resolveGuardRedirectRoute(AppDestination.MOMENTS_TAB, effectiveMapEnabled = true),
        )

        // MapExperienceGate defaults false on pure upstream (S1) and honors override
        assertFalse(MapExperienceGate.resolveEffectiveMapEnabled(null, null))
        assertFalse(
            MapExperienceGate.resolveEffectiveMapEnabled(
                gatewayStatus = GatewayStatusData(map = MapServiceStatus(available = false)),
                presence = CompanionPresence(mapAvailable = false),
            ),
        )
        assertTrue(
            MapExperienceGate.resolveEffectiveMapEnabled(
                gatewayStatus = GatewayStatusData(capabilities = GatewayCapabilities(map = true)),
                presence = CompanionPresence(mapAvailable = false),
            ),
        )
        assertFalse(
            MapExperienceGate.resolveEffectiveMapEnabled(
                gatewayStatus = GatewayStatusData(map = MapServiceStatus(available = true)),
                presence = CompanionPresence(mapAvailable = true),
                overrideEnabled = false,
            ),
        )
        assertTrue(
            MapExperienceGate.resolveEffectiveMapEnabled(
                gatewayStatus = null,
                presence = null,
                overrideEnabled = true,
            ),
        )
    }

    @Test
    fun parseIntentToAppAction_parsesNotebookMomentsAndMapDeepLinks() {
        val notebookUri = Intent(Intent.ACTION_VIEW, Uri.parse("companion://notebook"))
        assertEquals(IncomingAppAction.OpenNotebook, parseIntentToAppAction(notebookUri))

        val momentsUri = Intent(Intent.ACTION_VIEW, Uri.parse("companion://moments"))
        assertEquals(IncomingAppAction.OpenNotebook, parseIntentToAppAction(momentsUri))

        val widgetOpenNotebook = Intent().putExtra("companion_quick_action", "open_notebook")
        assertEquals(IncomingAppAction.OpenNotebook, parseIntentToAppAction(widgetOpenNotebook))

        val mapUri = Intent(Intent.ACTION_VIEW, Uri.parse("companion://map"))
        assertEquals(IncomingAppAction.OpenMapTab, parseIntentToAppAction(mapUri))
    }

    // -------------------------------------------------------------------------
    // 2. Blueprint 2: PresencePulsePill + AnniversaryDao + TodayRhythmCard + P0 #4
    // -------------------------------------------------------------------------

    @Test
    fun anniversaryEditor_keepsUncommittedInputAndProtectsTheOriginal() = runTest(testDispatcher) {
        val storage = V180InMemoryAnniversaryDao()
        val writing = CompletableDeferred<Unit>()
        var attempts = 0
        val slow = object : AnniversaryDao by storage {
            override suspend fun saveIfUnchanged(original: AnniversaryEntity, edited: AnniversaryEntity): Boolean {
                attempts++
                writing.await()
                if (attempts == 1) throw java.io.IOException()
                return storage.saveIfUnchanged(original, edited)
            }
        }
        val notices = mutableListOf<String>()
        val editor = AnniversaryEditor(this, slow, { error("widget unavailable") }) { notices += it }
        val input = AnniversaryItem(title = "未提交", targetDateIso = "2028-02-29", note = "保留寄语")
        editor.open()
        editor.update(input)
        editor.updateToday(LocalDate.of(2026, 2, 1))
        assertFalse(editor.mayHide())
        assertNotNull(editor.draft.value?.pending)
        editor.resolveChange(discard = false)
        editor.open(input.copy(id = 3L))
        editor.resolveChange(discard = false)
        assertEquals(input, editor.draft.value?.item)

        editor.save()
        editor.save()
        editor.close()
        assertTrue(editor.draft.value!!.saving)
        writing.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, attempts)
        assertNotNull(editor.draft.value?.error)
        assertEquals(input, editor.draft.value?.item)
        assertTrue(notices.isEmpty())
        editor.save()
        advanceUntilIdle()
        assertNull(editor.draft.value)
        assertTrue(notices.single().contains("桌面小组件暂未刷新"))

        val stored = storage.getAll().single()
        editor.open(stored.toDomain())
        editor.update(stored.toDomain().copy(note = "本地修改"))
        editor.open()
        editor.resolveChange(discard = false)
        storage.upsert(stored.copy(note = "来自恢复的修改"))
        editor.save()
        advanceUntilIdle()
        assertTrue(editor.draft.value!!.conflict)
        assertEquals("来自恢复的修改", storage.getAll().single().note)
        editor.keepAsNew()
        assertEquals("本地修改", editor.draft.value?.item?.note)
        editor.close()
        editor.resolveChange(discard = true)
        assertNull(editor.draft.value)
    }

    @Test
    fun anniversaryCountdownMath_computesAccurateDaysLeapYearSafe_andZeroMapCopy() {
        val today = LocalDate.of(2026, 6, 1)

        assertEquals(365L, AnniversaryCountdownMath.computeDaysUntil("2027-06-01", today))
        assertEquals(365L, AnniversaryCountdownMath.computeDaysUntil("2024-02-29", LocalDate.of(2027, 3, 1)))
        assertEquals(0L, AnniversaryCountdownMath.computeDaysUntil("2024-02-29", LocalDate.of(2027, 2, 28)))
        assertEquals(0L, AnniversaryCountdownMath.computeDaysUntil("2024-06-01", today))
        assertEquals(12L, AnniversaryCountdownMath.computeDaysUntil("2025-06-13", today))
        // Already passed in 2026 -> rolls over to 2027
        assertEquals(335L, AnniversaryCountdownMath.computeDaysUntil("2023-05-02", today))
        // Feb 29 leap year anniversary handles non-leap year 2027 safely without crash
        assertNotNull(AnniversaryCountdownMath.computeDaysUntil("2024-02-29", today))

        val nearest = AnniversaryCountdownMath.resolveNearest(
            items = listOf(
                AnniversaryItem(id = 1, title = "冬日约定", targetDateIso = "2024-12-20", emoji = "❄️"),
                AnniversaryItem(id = 2, title = "相识纪念日", targetDateIso = "2024-06-13", emoji = "✨"),
            ),
            today = today,
        )
        assertNotNull(nearest)
        assertEquals("相识纪念日", nearest!!.item.title)
        assertEquals(12L, nearest.daysUntil)
        assertEquals("✨ 距离「相识纪念日」还有 12 天", nearest.formattedPillText)

        // Pure companion PresencePulsePill copy has ZERO map / distance residue
        val pillWithAnn = AnniversaryCountdownMath.formatPresencePillLabel(
            isPaired = true,
            isOnline = true,
            roleName = "林晚",
            nearestAnniversary = nearest,
        )
        assertTrue(pillWithAnn.contains("相识纪念日"))
        assertFalse(pillWithAnn.contains("地图"))
        assertFalse(pillWithAnn.contains("km", ignoreCase = true))

        val pillFallback = AnniversaryCountdownMath.formatPresencePillLabel(
            isPaired = true,
            isOnline = true,
            roleName = "林晚",
            nearestAnniversary = null,
            nowPlaying = NowPlayingInfo(title = "稻香", artist = "周杰伦"),
        )
        assertTrue(pillFallback.contains("稻香"))
        assertFalse(pillFallback.contains("双城"))
    }

    @Test
    fun todayRhythmPlanner_surfacesLifeCardsAndSystemSignals_hidesExpiredAndIdleTravel() {
        val nowMs = 1_780_000_000_000L
        val settings = PrivacySettings(
            lifeSignalsEnabled = true,
            systemContextSignalsEnabled = true,
        )
        val freshDrinkCard = LifeSignalCardPayload(
            cardKey = "luckin_a042",
            kind = "drink_pickup",
            category = "drink_pickup",
            stage = "ready",
            appLabel = "瑞幸咖啡",
            storeOrBrand = "瑞幸",
            pickupCode = "A042",
            ttlSeconds = 3600,
            capturedAt = (nowMs / 1000.0) - 120.0,
        )
        val expiredParcelCard = LifeSignalCardPayload(
            cardKey = "parcel_old",
            kind = "parcel_delivery",
            category = "parcel_delivery",
            stage = "ready",
            appLabel = "菜鸟",
            parcelCode = "1-2-3456",
            ttlSeconds = 1800,
            capturedAt = (nowMs / 1000.0) - 7200.0,
        )
        val sysCtx = SystemContextSnapshot(
            wifi = WifiAnchorSnapshot(matchedAnchor = "home"),
            route = DeviceRouteSnapshot(audioRoute = "headphones", deviceName = "AirPods"),
            dnd = DndSignalSnapshot(dndActive = false),
            nextAlarm = NextAlarmSnapshot(hourBucket = "06:00-06:59", isEarlyRise = true),
            battery = BatteryContextSnapshot(batteryPercent = 82.0, charging = false),
        )

        val items = TodayRhythmPlanner.buildItems(
            roleName = "林晚",
            lifeCards = listOf(freshDrinkCard, expiredParcelCard),
            systemContext = sysCtx,
            travelState = TravelLiveSnapshot(), // idle -> MUST NOT appear!
            settings = settings,
            nowMs = nowMs,
        )

        assertTrue(items.any { it.title.contains("瑞幸") && it.title.contains("A042") })
        assertFalse("Expired transient card must auto-collapse", items.any { it.key == "life:parcel_old" })
        assertTrue(items.any { it.kind == RhythmItemKind.WIFI_ANCHOR && it.title.contains("家") })
        assertFalse("Idle travel state must be hidden per M-3 #5", items.any { it.kind == RhythmItemKind.ACTIVE_TRAVEL })

        // Active flight travel DOES appear
        val activeTravelItems = TodayRhythmPlanner.buildItems(
            roleName = "林晚",
            lifeCards = emptyList(),
            systemContext = SystemContextSnapshot(),
            travelState = TravelLiveSnapshot(
                phase = "in_flight",
                mode = "flight",
                activePlan = TripPlan(planId = "p1", mode = "flight", flightNo = "CA1820", destCity = "海港城", status = "in_transit"),
            ),
            settings = PrivacySettings(),
            nowMs = nowMs,
        )
        assertEquals(1, activeTravelItems.size)
        assertEquals(RhythmItemKind.ACTIVE_TRAVEL, activeTravelItems.first().kind)

        // Quiet state collapses to empty list (minimal single line)
        val emptyItems = TodayRhythmPlanner.buildItems(
            roleName = "林晚",
            lifeCards = emptyList(),
            systemContext = SystemContextSnapshot(),
            travelState = TravelLiveSnapshot(),
            settings = PrivacySettings(),
            nowMs = nowMs,
        )
        assertTrue(emptyItems.isEmpty())
    }

    @Test
    fun homeViewModel_persistsAnniversaries_dismissesRhythmCards_andExposesP0PrivacyControls() = runTest(testDispatcher) {
        val anniversaryDao = V180InMemoryAnniversaryDao()
        val lifeCardsFlow = MutableStateFlow(
            listOf(
                LifeSignalCardPayload(
                    cardKey = "drink_1",
                    kind = "drink_pickup",
                    category = "drink_pickup",
                    stage = "ready",
                    storeOrBrand = "喜茶",
                    pickupCode = "B018",
                    ttlSeconds = 3600,
                    capturedAt = System.currentTimeMillis() / 1000.0,
                ),
            ),
        )
        val locationRepo = V180FakeLocationRepository()
        val vm = HomeViewModel.createForTest(
            companionRepository = V180FakeCompanionRepository(),
            locationRepository = locationRepo,
            privacySettingsRepository = V180FakePrivacySettingsRepository(),
            healthTelemetryRepository = V180FakeHealthRepository(),
            localJournalRepository = V180FakeJournalRepository(),
            authRepository = V180FakeAuthRepository(),
            hapticEngine = V180NoOpHaptics(),
            anniversaryDao = anniversaryDao,
            activeLifeCardsFlow = lifeCardsFlow,
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }
        advanceUntilIdle()

        // 1. Save anniversary -> persisted in DAO & reflected in nearestAnniversary
        val targetDate = LocalDate.now().plusDays(7).toString()
        vm.anniversaryEditor.open()
        vm.anniversaryEditor.update(
            AnniversaryItem(
                title = "一百天纪念",
                targetDateIso = targetDate,
                emoji = "🎉",
                note = "一起去吃蛋糕",
            ),
        )
        vm.anniversaryEditor.save()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.anniversaries.size)
        assertEquals("一百天纪念", vm.uiState.value.nearestAnniversary?.item?.title)
        assertEquals(7L, vm.uiState.value.nearestAnniversary?.daysUntil)

        // 2. Dismiss active rhythm card
        assertTrue(vm.uiState.value.todayRhythmItems.any { it.key == "life:drink_1" })
        vm.dismissRhythmCard("life:drink_1")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.todayRhythmItems.any { it.key == "life:drink_1" })

        // 3. P0 #4 liberated privacy & places actions work directly from HomeViewModel
        vm.pauseLocationStealthOneHour()
        vm.resumeLocationFromStealth()
        vm.revokeServerLocation()
        vm.setLocationShareMode(LocationShareMode.FOREGROUND_ONLY)
        vm.updateLocationActivityNote("在图书馆自习")
        vm.savePlace(SavedPlace(name = "温馨小家", kind = "home", latitude = 31.2, longitude = 121.4))
        vm.deletePlace(1L)
        advanceUntilIdle()

        assertEquals(1, locationRepo.stealthPauseCount)
        assertEquals(1, locationRepo.stealthResumeCount)
        assertEquals(1, locationRepo.revokeCount)
        assertEquals(LocationShareMode.FOREGROUND_ONLY, locationRepo.lastMode)
        assertEquals("在图书馆自习", locationRepo.lastNote)
        assertEquals(1, locationRepo.savedPlacesList.size)
        assertEquals(1, locationRepo.deletedPlaceIds.size)

        job.cancel()
    }

    // -------------------------------------------------------------------------
    // 3. Blueprint 3: MomentViewModel Pure-Companion Pin Guard + Local Fallback
    // -------------------------------------------------------------------------

    @Test
    fun momentViewModel_hidesAndForcesPinToMapFalseInPureMode_andFallsBackLocallyOn404() = runTest(testDispatcher) {
        val journalRepo = V180FakeJournalRepository()
        val sentRequests = mutableListOf<MomentUploadRequest>()
        var nextResult: GatewayResult<MomentUploadResult> = GatewayResult.Error(
            message = "当前网关版本不支持 /moment，请升级 v2",
            httpCode = 404,
        )
        val momentRepo = object : MomentRepository {
            override val recentMoments: Flow<List<MomentHistoryRecord>> = MutableStateFlow(emptyList())
            override suspend fun sendMoment(request: MomentUploadRequest): GatewayResult<MomentUploadResult> {
                sentRequests += request
                return nextResult
            }
            override suspend fun sendDiary(entry: DiaryEntry, request: MomentUploadRequest): GatewayResult<MomentUploadResult> {
                val result = sendMoment(request)
                if (result is GatewayResult.Success && result.data.confirmedChat) {
                    journalRepo.upsert(entry.copy(syncMomentId = result.data.momentId, syncedAtMs = 1L))
                }
                return result
            }
        }
        val vm = MomentViewModel.createForTest(
            momentRepository = momentRepo,
            localJournalRepository = journalRepo,
            companionRepository = V180FakeCompanionRepository(),
            locationRepository = V180FakeLocationRepository(),
            privacySettingsRepository = V180FakePrivacySettingsRepository(),
            hapticEngine = V180NoOpHaptics(),
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }
        advanceUntilIdle()

        // Even if caller flips pinToMap = true, pure companion mode MUST force pinToMap = false!
        vm.setPinToMap(true)
        assertFalse(vm.uiState.value.pinToMap)
        assertTrue(vm.uiState.value.saveToNotebook)

        // Send caption when server returns 404 (pure upstream S1) -> graceful local fallback!
        vm.updateCaption("窗外飘来桂花香，想记给你看")
        vm.sendMoment(effectiveMapEnabledOverride = false)
        advanceUntilIdle()

        assertEquals(1, sentRequests.size)
        assertFalse("Pure companion mode MUST enforce pinToMap = false", sentRequests.first().pinToMap)
        assertTrue("404 fallback must resolve as gentle success", vm.uiState.value.sentSuccess)
        assertTrue(vm.uiState.value.savedLocalFallback)
        assertTrue(vm.uiState.value.statusMessage.orEmpty().contains("时光"))
        assertEquals(1, journalRepo.savedEntries.size)
        assertEquals(NoteSyncStatus.LOCAL_ONLY, journalRepo.savedEntries.first().syncStatus)

        // When server succeeds with saveToNotebook = true -> persists SYNCED DiaryEntry too!
        vm.resetSentFlag()
        nextResult = GatewayResult.Success(MomentUploadResult(momentId = "mom_v180_ok", kind = "text", deliveredToChat = true))
        vm.updateCaption("今晚月亮很亮")
        vm.sendMoment(effectiveMapEnabledOverride = false)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.sentSuccess)
        assertFalse(vm.uiState.value.savedLocalFallback)
        assertEquals(2, journalRepo.savedEntries.size)
        assertEquals(NoteSyncStatus.SYNCED, journalRepo.savedEntries.last().syncStatus)

        assertTrue(sentRequests.all { it.location == null && it.weatherHint.isBlank() })
        vm.resetSentFlag()
        nextResult = GatewayResult.Success(MomentUploadResult(momentId = "received", deliveredToChat = false))
        vm.updateCaption("未入对话")
        vm.sendMoment()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.sentSuccess)
        assertTrue(vm.uiState.value.statusMessage.orEmpty().contains("待确认"))
        assertFalse(vm.uiState.value.attachLocation)
        assertTrue(MomentFallbackPolicy.isServerMomentUnsupported(GatewayResult.Error("Not Found", httpCode = 404)))
        assertFalse(MomentFallbackPolicy.isServerMomentUnsupported(GatewayResult.Error("网络连接超时", httpCode = 503)))

        job.cancel()
    }

    @Test
    fun notebookViewModel_exposesAnniversariesAndMomentsWall_forPrimaryMomentsTab() = runTest(testDispatcher) {
        val anniversaryDao = V180InMemoryAnniversaryDao()
        val recentMoments = MutableStateFlow(
            listOf(
                MomentHistoryRecord(
                    id = 1L,
                    momentId = "mom_1",
                    kind = "photo",
                    caption = "夕阳下的咖啡馆",
                    locationLabel = "海港城",
                    pinnedToMap = false,
                    createdAtMs = 1_780_000_000_000L,
                ),
            ),
        )
        val momentRepo = object : MomentRepository {
            override val recentMoments: Flow<List<MomentHistoryRecord>> = recentMoments
            override suspend fun sendMoment(request: MomentUploadRequest): GatewayResult<MomentUploadResult> =
                GatewayResult.Success(MomentUploadResult(momentId = "mom_2"))
        }
        val vm = NotebookViewModel.createForTest(
            localJournalRepository = V180FakeJournalRepository(),
            momentRepository = momentRepo,
            authRepository = V180FakeAuthRepository(),
            companionRepository = V180FakeCompanionRepository(),
            locationRepository = V180FakeLocationRepository(),
            privacySettingsRepository = V180FakePrivacySettingsRepository(),
            hapticEngine = V180NoOpHaptics(),
            anniversaryDao = anniversaryDao,
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.anniversaryEditor.open()
        vm.anniversaryEditor.update(
            AnniversaryItem(
                title = "第一次一起看电影",
                targetDateIso = LocalDate.now().plusDays(15).toString(),
                emoji = "🎬",
            ),
        )
        vm.anniversaryEditor.save()
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.anniversaries.size)
        assertEquals(1, vm.uiState.value.recentMoments.size)
        assertEquals("第一次一起看电影", vm.uiState.value.nearestAnniversary?.item?.title)

        job.cancel()
    }

    // -------------------------------------------------------------------------
    // 4. P1 #11 (Async Coil) + P1 #12 (IME/Cutout/FAB) + P2 #14 (Health & Copy)
    // -------------------------------------------------------------------------

    @Test
    fun healthQuickSheet_includesReadExercisePermission_andAllFiveCoreMetrics() {
        assertTrue(PrivacySettings().selectedHealthPermissions().isEmpty())
        val resting = PrivacySettings(healthConnectEnabled = true, healthHeartRateEnabled = true)
        assertEquals(setOf(HealthPermission.getReadPermission(RestingHeartRateRecord::class)), resting.selectedHealthPermissions())
        val perms = resting.copy(
            healthStepsEnabled = true, healthSleepEnabled = true, healthAverageRateEnabled = true,
            healthBloodPressureEnabled = true, healthExerciseEnabled = true,
        ).selectedHealthPermissions()
        assertFalse(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in perms)
        assertTrue(perms.contains(HealthPermission.getReadPermission(StepsRecord::class)))
        assertTrue(perms.contains(HealthPermission.getReadPermission(SleepSessionRecord::class)))
        assertTrue(perms.contains(HealthPermission.getReadPermission(HeartRateRecord::class)))
        assertTrue(perms.contains(HealthPermission.getReadPermission(BloodPressureRecord::class)))
        assertTrue(
            "P2 #14: HealthQuickSheet must request READ_EXERCISE permission",
            perms.contains(HealthPermission.getReadPermission(ExerciseSessionRecord::class)),
        )
    }

    @Test
    fun staticUiHygiene_zeroMainThreadBitmapDecode_zeroDualFabInset_andCompleteImeAndCutoutPadding() {
        val mainJavaDir = listOf(File("src/main/java"), File("app/src/main/java"))
            .first { it.exists() && it.isDirectory }

        val homeSrc = File(mainJavaDir, "com/companion/space/feature/home/HomeScreen.kt").readText()
        val notebookSrc = File(mainJavaDir, "com/companion/space/feature/notebook/NotebookScreen.kt").readText()
        val noteEditorSrc = File(mainJavaDir, "com/companion/space/feature/notebook/NoteEditorScreen.kt").readText()
        val momentSrc = File(mainJavaDir, "com/companion/space/feature/moment/MomentSnapSheet.kt").readText()
        val watchSrc = File(mainJavaDir, "com/companion/space/feature/together/WatchTogetherScreen.kt").readText()
        val readSrc = File(mainJavaDir, "com/companion/space/feature/together/ReadTogetherScreen.kt").readText()
        val callSrc = File(mainJavaDir, "com/companion/space/feature/together/CallScreen.kt").readText()
        val rhythmSrc = File(mainJavaDir, "com/companion/space/feature/home/TodayRhythmCard.kt").readText()
        val sheetSrc = File(mainJavaDir, "com/companion/space/ui/components/CompanionBottomSheet.kt").readText()

        // P1 #11: ZERO main-thread BitmapFactory.decodeFile in HomeScreen / NotebookScreen / NoteEditorScreen
        assertFalse("HomeScreen must use Coil AsyncImage, not BitmapFactory.decodeFile", homeSrc.contains("BitmapFactory.decodeFile"))
        assertFalse("NotebookScreen must use Coil AsyncImage, not BitmapFactory.decodeFile", notebookSrc.contains("BitmapFactory.decodeFile"))
        assertFalse("NoteEditorScreen must use Coil AsyncImage, not BitmapFactory.decodeFile", noteEditorSrc.contains("BitmapFactory.decodeFile"))
        assertTrue(homeSrc.contains("AsyncImage"))
        assertTrue(notebookSrc.contains("AsyncImage"))
        assertTrue(noteEditorSrc.contains("AsyncImage"))

        // P1 #12: NotebookScreen FAB has no redundant navigationBarsPadding()
        assertFalse("NotebookScreen must not duplicate navigationBarsPadding on Scaffold FAB", notebookSrc.contains("navigationBarsPadding()"))
        assertTrue(sheetSrc.contains("imePadding()"))
        assertTrue(sheetSrc.contains("displayCutout"))
        assertTrue(momentSrc.contains("CompanionBottomSheet"))
        assertTrue(watchSrc.contains("imePadding()") && watchSrc.contains("displayCutoutPadding()"))
        assertTrue(readSrc.contains("imePadding()") && readSrc.contains("displayCutoutPadding()"))
        assertTrue(callSrc.contains("imePadding()") && callSrc.contains("displayCutoutPadding()"))
        assertTrue(noteEditorSrc.contains("imePadding()") && noteEditorSrc.contains("displayCutoutPadding()"))

        // P2 #14: HomeScreen NowPlayingStatusCard does NOT repeat "需要媒体读取权限" twice
        val mediaPermOccurrences = Regex("需要媒体读取权限").findAll(homeSrc).count()
        assertEquals("HomeScreen should mention 需要媒体读取权限 only once", 1, mediaPermOccurrences)

        // Blueprint 2: TodayRhythmCard has ZERO 15s idle polling loops
        assertFalse(rhythmSrc.contains("delay(15_000L)"))
        assertFalse(rhythmSrc.contains("while (true)"))
    }
}

private class V180InMemoryAnniversaryDao : AnniversaryDao {
    private val items = MutableStateFlow<List<AnniversaryEntity>>(emptyList())
    private var nextId = 1L

    override fun observeAll(): Flow<List<AnniversaryEntity>> = items
    override suspend fun getAll(): List<AnniversaryEntity> = items.value
    override suspend fun getById(id: Long) = getAll().firstOrNull { it.id == id }
    override suspend fun count(): Int = items.value.size
    override suspend fun insertAll(entities: List<AnniversaryEntity>) {
        entities.forEach { upsert(it) }
    }

    override suspend fun upsert(entity: AnniversaryEntity): Long {
        val assignedId = if (entity.id > 0L) entity.id else nextId++
        val stored = entity.copy(id = assignedId)
        items.update { list ->
            (list.filterNot { it.id == assignedId } + stored).sortedBy { it.targetDateIso }
        }
        return assignedId
    }
}

private class V180NoOpHaptics : HapticFeedbackEngine {
    override fun perform(emotion: HapticEmotion) = Unit
}

private class V180FakePrivacySettingsRepository(
    initial: PrivacySettings = PrivacySettings(),
) : PrivacySettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.update(transform)
    }
}

private class V180FakeCompanionRepository(
    initialPresence: CompanionPresence = CompanionPresence(roleName = "林晚"),
) : CompanionRepository {
    override val presence = MutableStateFlow(initialPresence)
    override val gatewayStatus = MutableStateFlow<GatewayStatusData?>(null)
    override val handoffOffer = MutableStateFlow<HandoffOffer?>(null)
    override val nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)
    override suspend fun refreshAll(): GatewayResult<CompanionPresence> = GatewayResult.Success(presence.value)
    override suspend fun updateRoleAlias(alias: String): GatewayResult<String> = GatewayResult.Success(alias)
    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() { handoffOffer.value = null }
    override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Success(MapSceneState())
    override suspend fun sendSceneChat(message: String): GatewayResult<String> = GatewayResult.Success("ok")
    override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Success(MapSceneState())
    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}

private class V180FakeLocationRepository : LocationRepository {
    override val latestSnapshot = MutableStateFlow<LocationSnapshot?>(null)
    override val isSharingActive = MutableStateFlow(false)
    override val motionState = MutableStateFlow("stationary")
    override val todayTrail: Flow<List<LocationTrailPoint>> = MutableStateFlow(emptyList())
    private val placesFlow = MutableStateFlow<List<SavedPlace>>(emptyList())
    override val savedPlaces: Flow<List<SavedPlace>> = placesFlow

    var stealthPauseCount = 0
    var stealthResumeCount = 0
    var revokeCount = 0
    var lastMode: LocationShareMode? = null
    var lastNote: String? = null
    val savedPlacesList = mutableListOf<SavedPlace>()
    val deletedPlaceIds = mutableListOf<Long>()

    override suspend fun startSharing() { isSharingActive.value = true }
    override suspend fun stopSharing() { isSharingActive.value = false }
    override suspend fun setLocationShareMode(mode: LocationShareMode) { lastMode = mode }
    override suspend fun updateActivityNote(note: String) { lastNote = note }
    override suspend fun pauseStealthOneHour() { stealthPauseCount++ }
    override suspend fun resumeFromStealth() { stealthResumeCount++ }
    override suspend fun revokeServerLocation(): GatewayResult<Boolean> {
        revokeCount++
        return GatewayResult.Success(true)
    }
    override suspend fun uploadCurrentLocationNow(): GatewayResult<LocationSnapshot> =
        GatewayResult.Success(LocationSnapshot(available = true))
    override suspend fun sendHeartbeat(): GatewayResult<LocationSnapshot> =
        GatewayResult.Success(LocationSnapshot(available = true))
    override suspend fun savePlace(place: SavedPlace) {
        savedPlacesList += place
        placesFlow.value = savedPlacesList.toList()
    }
    override suspend fun deletePlace(id: Long) {
        deletedPlaceIds += id
    }
}

private class V180FakeJournalRepository : LocalJournalRepository {
    private val entriesFlow = MutableStateFlow<List<DiaryEntry>>(emptyList())
    val savedEntries = mutableListOf<DiaryEntry>()
    private var nextId = 1L

    override val diaryEntries: Flow<List<DiaryEntry>> = entriesFlow
    override suspend fun addDiaryEntry(entry: DiaryEntry) { upsert(entry) }
    override suspend fun upsert(entry: DiaryEntry): Long {
        val assigned = if (entry.id > 0L) entry.id else nextId++
        val stored = entry.copy(id = assigned)
        savedEntries.removeAll { it.id == assigned }
        savedEntries += stored
        entriesFlow.value = savedEntries.toList()
        return assigned
    }
    override fun search(query: String): Flow<List<DiaryEntry>> = entriesFlow.map { list ->
        if (query.isBlank()) list else list.filter { it.title.contains(query) || it.content.contains(query) }
    }
    override suspend fun seedInitialAnniversariesIfEmpty() = Unit
}

private class V180FakeHealthRepository : HealthTelemetryRepository {
    override val healthSummary = MutableStateFlow(HealthSummarySnapshot())
    override suspend fun isHealthConnectAvailable(): Boolean = true
    override suspend fun syncHealthIfEnabled(): GatewayResult<HealthSummarySnapshot> =
        GatewayResult.Success(healthSummary.value)
}

private class V180FakeAuthRepository : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(
        AuthState(connectionState = ConnectionState.CONNECTED_V2, baseUrl = "https://companion.local"),
    )
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String): GatewayResult<AuthSessionData> =
        GatewayResult.Success(AuthSessionData())
    override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> =
        GatewayResult.Success(AuthSessionData())
    override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> =
        GatewayResult.Success(AuthSessionData())
    override suspend fun getActiveSessionToken(): String = "tok"
    override suspend fun getGatewayBaseUrl(): String = "https://companion.local"
    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> =
        GatewayResult.Success(emptyList())
    override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> = GatewayResult.Success(true)
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
}
