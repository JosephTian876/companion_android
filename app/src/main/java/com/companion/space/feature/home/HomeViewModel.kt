package com.companion.space.feature.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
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
import com.companion.space.core.model.NoOpSystemPermissionChecker
import com.companion.space.core.model.NoOpTravelCompanionController
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.SystemPermissionSnapshot
import com.companion.space.core.model.TravelCompanionController
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.model.TripPlan
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.core.signals.LifeSignalPipeline
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.core.signals.SystemContextSnapshot
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.ui.navigation.MapExperienceGate
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

data class HomeUiState(
    val presence: CompanionPresence = CompanionPresence(),
    val authState: AuthState = AuthState(),
    val settings: PrivacySettings = PrivacySettings(),
    val locationSnapshot: LocationSnapshot? = null,
    val latestTrailPoint: LocationTrailPoint? = null,
    val savedPlaces: List<SavedPlace> = emptyList(),
    val locationTelemetry: LocationLiveTelemetry = LocationLiveTelemetry(),
    val isLocationSharingActive: Boolean = false,
    val isUploadingLocation: Boolean = false,
    val isPrivacyBusy: Boolean = false,
    val handoffOffer: HandoffOffer? = null,
    val nowPlaying: NowPlayingInfo? = null,
    val healthSummary: HealthSummarySnapshot = HealthSummarySnapshot(),
    val diaryEntries: List<DiaryEntry> = emptyList(),
    val anniversaries: List<AnniversaryItem> = emptyList(),
    val nearestAnniversary: AnniversaryCountdown? = null,
    val activeLifeCards: List<LifeSignalCardPayload> = emptyList(),
    val systemContext: SystemContextSnapshot = SystemContextSnapshot(),
    val todayRhythmItems: List<TodayRhythmItem> = emptyList(),
    val effectiveMapEnabled: Boolean = false,
    val travelState: TravelLiveSnapshot = TravelLiveSnapshot(),
    val permissions: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val isHealthConnectAvailable: Boolean = false,
    val isSyncingHealth: Boolean = false,
    val isRefreshing: Boolean = false,
    val feedbackMessage: String? = null,
) {
    val displayRoleName: String
        get() = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
}

private data class HomeCoreBundle(
    val presence: CompanionPresence,
    val authState: AuthState,
    val settings: PrivacySettings,
    val location: LocationSnapshot?,
    val isLocationSharing: Boolean,
)

private data class HomeLiveBundle(
    val handoff: HandoffOffer?,
    val nowPlaying: NowPlayingInfo?,
    val health: HealthSummarySnapshot,
    val diaries: List<DiaryEntry>,
    val fallbackLocation: LocationSnapshot?,
)

private data class HomeCompanionAuxBundle(
    val anniversaries: List<AnniversaryItem> = emptyList(),
    val activeLifeCards: List<LifeSignalCardPayload> = emptyList(),
    val systemContext: SystemContextSnapshot = SystemContextSnapshot(),
    val savedPlaces: List<SavedPlace> = emptyList(),
    val latestTrailPoint: LocationTrailPoint? = null,
)

private data class HomeStatusBundle(
    val permissions: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val isHealthConnectAvailable: Boolean = false,
    val isSyncingHealth: Boolean = false,
    val isUploadingLocation: Boolean = false,
    val isPrivacyBusy: Boolean = false,
    val isRefreshing: Boolean = false,
    val feedbackMessage: String? = null,
    val dismissedRhythmKeys: Set<String> = emptySet(),
)

private data class HomeTelemetryMapBundle(
    val travel: TravelLiveSnapshot,
    val telemetry: LocationLiveTelemetry,
    val gateMapEnabled: Boolean,
    val serverCapabilities: ServerCapabilities,
    val gatewayStatus: GatewayStatusData?,
)

@HiltViewModel
class HomeViewModel private constructor(
    private val companionRepository: CompanionRepository,
    private val locationRepository: LocationRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val healthTelemetryRepository: HealthTelemetryRepository,
    private val localJournalRepository: LocalJournalRepository,
    private val authRepository: AuthRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val systemPermissionChecker: SystemPermissionChecker,
    private val travelCompanionController: TravelCompanionController,
    private val anniversaryDao: AnniversaryDao?,
    private val anniversariesFlow: Flow<List<AnniversaryItem>>,
    private val systemContextFlow: StateFlow<SystemContextSnapshot>,
    private val activeLifeCardsFlow: StateFlow<List<LifeSignalCardPayload>>,
    private val appContext: Context?,
) : ViewModel() {

    @Inject
    constructor(
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        healthTelemetryRepository: HealthTelemetryRepository,
        localJournalRepository: LocalJournalRepository,
        authRepository: AuthRepository,
        hapticEngine: HapticFeedbackEngine,
        systemPermissionChecker: SystemPermissionChecker,
        travelCompanionController: TravelCompanionController,
        anniversaryDao: AnniversaryDao,
        systemContextSignalManager: SystemContextSignalManager,
        lifeSignalPipeline: LifeSignalPipeline,
        @ApplicationContext appContext: Context,
    ) : this(
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        privacySettingsRepository = privacySettingsRepository,
        healthTelemetryRepository = healthTelemetryRepository,
        localJournalRepository = localJournalRepository,
        authRepository = authRepository,
        hapticEngine = hapticEngine,
        systemPermissionChecker = systemPermissionChecker,
        travelCompanionController = travelCompanionController,
        anniversaryDao = anniversaryDao,
        anniversariesFlow = anniversaryDao.observeAll().map { list -> list.map { it.toDomain() } },
        systemContextFlow = systemContextSignalManager.snapshot,
        activeLifeCardsFlow = lifeSignalPipeline.activeCards,
        appContext = appContext,
    )

    constructor(
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        healthTelemetryRepository: HealthTelemetryRepository,
        localJournalRepository: LocalJournalRepository,
        authRepository: AuthRepository,
        hapticEngine: HapticFeedbackEngine,
    ) : this(
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        privacySettingsRepository = privacySettingsRepository,
        healthTelemetryRepository = healthTelemetryRepository,
        localJournalRepository = localJournalRepository,
        authRepository = authRepository,
        hapticEngine = hapticEngine,
        systemPermissionChecker = NoOpSystemPermissionChecker,
        travelCompanionController = NoOpTravelCompanionController,
        anniversaryDao = null,
        anniversariesFlow = flowOf(emptyList()),
        systemContextFlow = MutableStateFlow(SystemContextSnapshot()),
        activeLifeCardsFlow = MutableStateFlow(emptyList()),
        appContext = null,
    )

    private val statusBundle = MutableStateFlow(HomeStatusBundle())

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val coreBundle = combine(
        companionRepository.presence,
        authRepository.authState,
        privacySettingsRepository.settings,
        locationRepository.latestSnapshot,
        locationRepository.isSharingActive,
    ) { presence, auth, settings, location, sharing ->
        HomeCoreBundle(
            presence = presence,
            authState = auth,
            settings = settings,
            location = location,
            isLocationSharing = sharing,
        )
    }

    private val fallbackLocationFlow = combine(
        companionRepository.gatewayStatus,
        locationRepository.todayTrail,
    ) { gatewayStatus: GatewayStatusData?, trail: List<LocationTrailPoint> ->
        val gwLoc = gatewayStatus?.location?.takeIf {
            it.available || it.latitude != 0.0 || it.longitude != 0.0
        }
        gwLoc ?: trail.firstOrNull()?.toFallbackSnapshot()
    }

    private val liveBundle = combine(
        companionRepository.handoffOffer,
        companionRepository.nowPlaying,
        healthTelemetryRepository.healthSummary,
        localJournalRepository.diaryEntries,
        fallbackLocationFlow,
    ) { handoff, nowPlaying, health, diaries, fallbackLoc ->
        HomeLiveBundle(
            handoff = handoff,
            nowPlaying = nowPlaying,
            health = health,
            diaries = diaries,
            fallbackLocation = fallbackLoc,
        )
    }

    private val auxBundle = combine(
        anniversariesFlow.onStart { emit(emptyList()) },
        activeLifeCardsFlow,
        systemContextFlow,
        locationRepository.savedPlaces.onStart { emit(emptyList()) },
        locationRepository.todayTrail.onStart { emit(emptyList()) }.map { it.firstOrNull() },
    ) { anniversaries, lifeCards, sysCtx, places, latestTrail ->
        HomeCompanionAuxBundle(
            anniversaries = anniversaries,
            activeLifeCards = lifeCards,
            systemContext = sysCtx,
            savedPlaces = places,
            latestTrailPoint = latestTrail,
        )
    }

    private val telemetryAndMapBundle = combine(
        travelCompanionController.travelState,
        locationRepository.liveTelemetry,
        companionRepository.effectiveMapEnabled,
        companionRepository.serverCapabilities,
        companionRepository.gatewayStatus,
    ) { travel, telemetry, gateMapEnabled, serverCaps, gwStatus ->
        HomeTelemetryMapBundle(
            travel = travel,
            telemetry = telemetry,
            gateMapEnabled = gateMapEnabled,
            serverCapabilities = serverCaps,
            gatewayStatus = gwStatus,
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(
        coreBundle,
        liveBundle,
        auxBundle,
        statusBundle,
        telemetryAndMapBundle,
    ) { core, live, aux, status, tm ->
        val hydratedLocation = core.location ?: live.fallbackLocation
        val effectiveUploading = status.isUploadingLocation || tm.telemetry.isUploading
        val roleName = core.settings.customRoleAlias.trim()
            .ifBlank { core.presence.roleName.trim() }
            .ifBlank { "伙伴" }
        val effectiveMap = when {
            core.settings.mapFeatureMode == MapFeatureMode.PURE_COMPANION -> false
            core.settings.mapFeatureMode == MapFeatureMode.FULL_MAP -> true
            tm.serverCapabilities.statusProbed -> tm.gateMapEnabled
            else -> tm.gateMapEnabled || MapExperienceGate.resolveServerMapAvailable(
                gatewayStatus = tm.gatewayStatus,
                presence = core.presence,
            )
        }
        val nearestAnniversary = AnniversaryCountdownMath.resolveNearest(aux.anniversaries)
        val rhythmItems = TodayRhythmPlanner.buildItems(
            roleName = roleName,
            lifeCards = aux.activeLifeCards,
            systemContext = aux.systemContext,
            travelState = tm.travel,
            settings = core.settings,
            dismissedKeys = status.dismissedRhythmKeys,
        )

        HomeUiState(
            presence = core.presence,
            authState = core.authState,
            settings = core.settings,
            locationSnapshot = hydratedLocation,
            latestTrailPoint = aux.latestTrailPoint,
            savedPlaces = aux.savedPlaces,
            locationTelemetry = tm.telemetry.copy(isUploading = effectiveUploading),
            isLocationSharingActive = core.isLocationSharing || core.settings.locationSharingEnabled,
            isUploadingLocation = effectiveUploading,
            isPrivacyBusy = status.isPrivacyBusy,
            handoffOffer = live.handoff,
            nowPlaying = live.nowPlaying,
            healthSummary = live.health,
            diaryEntries = live.diaries,
            anniversaries = aux.anniversaries,
            nearestAnniversary = nearestAnniversary,
            activeLifeCards = aux.activeLifeCards,
            systemContext = aux.systemContext,
            todayRhythmItems = rhythmItems,
            effectiveMapEnabled = effectiveMap,
            travelState = tm.travel,
            permissions = status.permissions,
            isHealthConnectAvailable = status.isHealthConnectAvailable,
            isSyncingHealth = status.isSyncingHealth,
            isRefreshing = status.isRefreshing,
            feedbackMessage = status.feedbackMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    init {
        viewModelScope.launch {
            localJournalRepository.seedInitialAnniversariesIfEmpty()
        }
        refreshSystemPermissions()
        viewModelScope.launch {
            val settings = privacySettingsRepository.currentSettings()
            if (settings.healthConnectEnabled) {
                runCatching { healthTelemetryRepository.syncHealthIfEnabled() }
            }
        }
    }

    fun refreshSystemPermissions() {
        viewModelScope.launch {
            val perms = runCatching { systemPermissionChecker.checkAll() }
                .getOrDefault(SystemPermissionSnapshot())
            val hcAvail = runCatching { healthTelemetryRepository.isHealthConnectAvailable() }
                .getOrDefault(false)
            statusBundle.update {
                it.copy(
                    permissions = perms,
                    isHealthConnectAvailable = hcAvail,
                )
            }
        }
    }

    fun refresh() {
        if (statusBundle.value.isRefreshing) return
        viewModelScope.launch {
            statusBundle.update { it.copy(isRefreshing = true, feedbackMessage = null) }
            when (val result = companionRepository.refreshAll()) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.TAB_TICK)
                }

                is GatewayResult.Error -> {
                    statusBundle.update {
                        it.copy(feedbackMessage = result.message.ifBlank { "刷新失败，已保留离线缓存" })
                    }
                }
            }
            refreshSystemPermissions()
            if (privacySettingsRepository.currentSettings().healthConnectEnabled) {
                runCatching { healthTelemetryRepository.syncHealthIfEnabled() }
            }
            runCatching { travelCompanionController.refreshTripPlan() }
            statusBundle.update { it.copy(isRefreshing = false) }
        }
    }

    /**
     * Explicit 1-tap recovery for `KEYSTORE_RETRY` and `OFFLINE` banner states:
     * attempts Keystore/session recovery, races healthy LAN/Tailscale endpoints, restarts
     * realtime push, and refreshes companion presence without forcing re-pairing.
     */
    fun retryConnection() {
        if (statusBundle.value.isRefreshing) return
        viewModelScope.launch {
            statusBundle.update { it.copy(isRefreshing = true, feedbackMessage = null) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            val currentConn = authRepository.authState.value.connectionState
            val recoveryErr = if (currentConn == ConnectionState.KEYSTORE_RETRY || currentConn == ConnectionState.OFFLINE) {
                runCatching { authRepository.probeAndSwitchHealthyEndpoint() }
                when (val recovered = runCatching { authRepository.refreshOrRecoverSession() }.getOrNull()) {
                    is GatewayResult.Error -> recovered.message
                    else -> null
                }
            } else {
                null
            }
            companionRepository.startRealtimePush()
            when (val result = companionRepository.refreshAll()) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                    _toastEvents.tryEmit("已重新连上电脑端小屋")
                }
                is GatewayResult.Error -> {
                    val msg = result.message.ifBlank { recoveryErr.orEmpty() }
                        .ifBlank { "暂未连上电脑端，请检查 Wi-Fi 或 Tailscale 后再试" }
                    statusBundle.update { it.copy(feedbackMessage = msg) }
                }
            }
            refreshSystemPermissions()
            statusBundle.update { it.copy(isRefreshing = false) }
        }
    }

    fun saveAnniversary(item: AnniversaryItem) {
        val cleanTitle = item.title.trim()
        val cleanDate = item.targetDateIso.trim()
        if (cleanTitle.isBlank() || !AnniversaryCountdownMath.isValidIsoDate(cleanDate)) return
        viewModelScope.launch {
            val dao = anniversaryDao
            if (dao != null) {
                dao.upsert(
                    AnniversaryEntity.fromDomain(
                        item.copy(
                            title = cleanTitle,
                            targetDateIso = cleanDate,
                            emoji = item.emoji.trim().ifBlank { "✨" },
                            note = item.note.trim(),
                        ),
                    ),
                )
                val all = dao.getAll().map { it.toDomain() }
                val nearest = AnniversaryCountdownMath.resolveNearest(all)
                appContext?.let { ctx ->
                    nearest?.item?.let { target ->
                        runCatching {
                            WidgetStateStore.updateNextAnniversary(ctx, target.title, target.targetDateIso)
                        }
                    }
                }
            }
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
            val msg = "已保存纪念日「$cleanTitle」"
            _toastEvents.tryEmit(msg)
            statusBundle.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun dismissRhythmCard(key: String) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        statusBundle.update { it.copy(dismissedRhythmKeys = it.dismissedRhythmKeys + key) }
    }

    // --- Standalone PrivacyPreviewBottomSheet & PlacesSheet Actions ---

    fun toggleLocationSharing(enabled: Boolean) {
        viewModelScope.launch {
            statusBundle.update { it.copy(isPrivacyBusy = true) }
            runCatching {
                if (enabled) locationRepository.startSharing() else locationRepository.stopSharing()
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            statusBundle.update {
                it.copy(
                    isPrivacyBusy = false,
                    feedbackMessage = if (enabled) "已开启位置共享" else "已暂停位置共享",
                )
            }
        }
    }

    fun setLocationShareMode(mode: LocationShareMode) {
        viewModelScope.launch {
            statusBundle.update { it.copy(isPrivacyBusy = true) }
            val saved = runCatching { locationRepository.setLocationShareMode(mode) }
            if (saved.isSuccess) hapticEngine.perform(HapticEmotion.TAB_TICK)
            statusBundle.update {
                it.copy(
                    isPrivacyBusy = false,
                    feedbackMessage = if (saved.isFailure) "未更改位置共享，请先确认权限和隐身状态" else null,
                )
            }
        }
    }

    fun updateLocationActivityNote(note: String) {
        viewModelScope.launch {
            statusBundle.update { it.copy(isPrivacyBusy = true) }
            runCatching { locationRepository.updateActivityNote(note.trim()) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            statusBundle.update {
                it.copy(
                    isPrivacyBusy = false,
                    feedbackMessage = if (note.isBlank()) "已清除活动备注" else "已更新活动备注：$note",
                )
            }
        }
    }

    fun pauseLocationStealthOneHour() {
        viewModelScope.launch {
            statusBundle.update { it.copy(isPrivacyBusy = true) }
            if (runCatching { locationRepository.pauseStealthOneHour() }.isFailure) {
                statusBundle.update { it.copy(isPrivacyBusy = false, feedbackMessage = "隐身未确认，请核对位置共享状态") }
                return@launch
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            val msg = "已开启 1 小时隐身模式，期间暂停位置更新"
            _toastEvents.tryEmit(msg)
            statusBundle.update { it.copy(isPrivacyBusy = false, feedbackMessage = msg) }
        }
    }

    fun resumeLocationFromStealth() {
        viewModelScope.launch {
            statusBundle.update { it.copy(isPrivacyBusy = true) }
            runCatching { locationRepository.resumeFromStealth() }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            val msg = "已结束隐身模式"
            _toastEvents.tryEmit(msg)
            statusBundle.update { it.copy(isPrivacyBusy = false, feedbackMessage = msg) }
        }
    }

    fun revokeServerLocation() {
        viewModelScope.launch {
            statusBundle.update { it.copy(isPrivacyBusy = true) }
            val res = runCatching { locationRepository.revokeServerLocation() }
                .getOrElse { GatewayResult.Error("撤回云端位置失败") }
            val msg = when (res) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.TAB_TICK)
                    "已清空云端位置记录"
                }
                is GatewayResult.Error -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    res.message.ifBlank { "清空云端位置失败，请稍后重试" }
                }
            }
            _toastEvents.tryEmit(msg)
            statusBundle.update { it.copy(isPrivacyBusy = false, feedbackMessage = msg) }
        }
    }

    fun savePlace(place: SavedPlace) {
        viewModelScope.launch {
            runCatching { locationRepository.savePlace(place) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            val msg = "已保存常用地点「${place.name}」"
            _toastEvents.tryEmit(msg)
            statusBundle.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun deletePlace(id: Long) {
        viewModelScope.launch {
            runCatching { locationRepository.deletePlace(id) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            statusBundle.update { it.copy(feedbackMessage = "已删除该常用地点") }
        }
    }

    fun saveTripPlan(plan: TripPlan) {
        viewModelScope.launch {
            when (val res = travelCompanionController.saveTripPlan(plan)) {
                is GatewayResult.Success -> {
                    statusBundle.update {
                        it.copy(
                            feedbackMessage = "已保存出行计划：${res.data.title.ifBlank { res.data.destCity }}",
                        )
                    }
                }
                is GatewayResult.Error -> {
                    statusBundle.update {
                        it.copy(
                            feedbackMessage = "已保存在本机（联网后自动同步：${res.message}）",
                        )
                    }
                }
            }
        }
    }

    fun clearTripPlan() {
        viewModelScope.launch {
            travelCompanionController.clearTripPlan()
            statusBundle.update { it.copy(feedbackMessage = "已清除当前出行计划") }
        }
    }

    fun setTravelReactionMode(mode: TravelReactionMode) {
        viewModelScope.launch {
            travelCompanionController.setReactionMode(mode)
        }
    }

    fun replayPendingTravelQueue() {
        viewModelScope.launch {
            val count = runCatching { travelCompanionController.replayPendingQueueNow() }.getOrDefault(0)
            statusBundle.update {
                it.copy(
                    feedbackMessage = if (count > 0) "已补传 $count 条离线旅途记录" else "暂无待补传记录或当前网络未就绪",
                )
            }
        }
    }

    fun enableHealthQuick() {
        viewModelScope.launch {
            privacySettingsRepository.update { cur ->
                val allSubOff = !cur.healthStepsEnabled &&
                    !cur.healthSleepEnabled &&
                    !cur.healthHeartRateEnabled &&
                    !cur.healthBloodPressureEnabled
                cur.copy(
                    healthConnectEnabled = true,
                    healthStepsEnabled = if (allSubOff) true else cur.healthStepsEnabled,
                )
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            syncHealthNow()
        }
    }

    fun syncHealthNow() {
        if (statusBundle.value.isSyncingHealth) return
        viewModelScope.launch {
            statusBundle.update { it.copy(isSyncingHealth = true) }
            runCatching { healthTelemetryRepository.syncHealthIfEnabled() }
            refreshSystemPermissions()
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            statusBundle.update { it.copy(isSyncingHealth = false) }
        }
    }

    fun onActivityRecognitionPermissionResult(granted: Boolean) {
        refreshSystemPermissions()
        if (granted) {
            syncHealthNow()
        } else {
            showFeedbackMessage("未授予运动与健身权限，可在系统设置中随时开启本机计步")
        }
    }

    fun onHealthConnectPermissionResult(granted: Set<String>) {
        refreshSystemPermissions()
        if (granted.isNotEmpty()) {
            syncHealthNow()
        }
    }

    fun showFeedbackMessage(message: String) {
        if (message.isNotBlank()) {
            statusBundle.update { it.copy(feedbackMessage = message) }
        }
    }

    fun dismissHandoff() {
        companionRepository.dismissHandoff()
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun addQuickDiary(title: String, content: String, moodEmoji: String = "🌿") {
        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        if (cleanTitle.isBlank() && cleanContent.isBlank()) return
        viewModelScope.launch {
            localJournalRepository.addDiaryEntry(
                DiaryEntry(
                    title = cleanTitle.ifBlank { "今日手记" },
                    content = cleanContent.ifBlank { cleanTitle },
                    moodEmoji = moodEmoji,
                    authorRole = uiState.value.displayRoleName,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
        }
    }

    fun uploadLocationNow() {
        if (statusBundle.value.isUploadingLocation) return
        viewModelScope.launch {
            statusBundle.update {
                it.copy(
                    isUploadingLocation = true,
                    feedbackMessage = null,
                )
            }
            when (val res = locationRepository.requestImmediateLocationSync()) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                    val accPart = res.data.accuracyM.takeIf { it > 0.0 }
                        ?.let { " (±${it.roundToInt().coerceAtLeast(1)}m)" }
                        .orEmpty()
                    val preview = res.data.resolvedPreview.ifBlank { "当前位置" }
                    val msg = "已上报定位：$preview$accPart"
                    _toastEvents.tryEmit(msg)
                    statusBundle.update {
                        it.copy(
                            isUploadingLocation = false,
                            feedbackMessage = msg,
                        )
                    }
                    runCatching { companionRepository.refreshAll() }
                }

                is GatewayResult.Error -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    val msg = res.message.ifBlank { "定位上报失败，请确认已开启定位权限与网络" }
                    _toastEvents.tryEmit(msg)
                    statusBundle.update {
                        it.copy(
                            isUploadingLocation = false,
                            feedbackMessage = msg,
                        )
                    }
                }
            }
        }
    }

    fun onLocationPermissionForUploadResult(granted: Boolean) {
        refreshSystemPermissions()
        if (granted) {
            uploadLocationNow()
        } else {
            val msg = "未授予定位权限，请在系统设置中开启定位后重试"
            _toastEvents.tryEmit(msg)
            showFeedbackMessage(msg)
        }
    }

    fun clearFeedback() {
        statusBundle.update { it.copy(feedbackMessage = null) }
    }

    companion object {
        internal fun createForTest(
            companionRepository: CompanionRepository,
            locationRepository: LocationRepository,
            privacySettingsRepository: PrivacySettingsRepository,
            healthTelemetryRepository: HealthTelemetryRepository,
            localJournalRepository: LocalJournalRepository,
            authRepository: AuthRepository,
            hapticEngine: HapticFeedbackEngine,
            systemPermissionChecker: SystemPermissionChecker = NoOpSystemPermissionChecker,
            travelCompanionController: TravelCompanionController = NoOpTravelCompanionController,
            anniversaryDao: AnniversaryDao? = null,
            anniversariesFlow: Flow<List<AnniversaryItem>> = anniversaryDao?.observeAll()
                ?.map { list -> list.map { it.toDomain() } } ?: flowOf(emptyList()),
            systemContextFlow: StateFlow<SystemContextSnapshot> = MutableStateFlow(SystemContextSnapshot()),
            activeLifeCardsFlow: StateFlow<List<LifeSignalCardPayload>> = MutableStateFlow(emptyList()),
            appContext: Context? = null,
        ): HomeViewModel = HomeViewModel(
            companionRepository = companionRepository,
            locationRepository = locationRepository,
            privacySettingsRepository = privacySettingsRepository,
            healthTelemetryRepository = healthTelemetryRepository,
            localJournalRepository = localJournalRepository,
            authRepository = authRepository,
            hapticEngine = hapticEngine,
            systemPermissionChecker = systemPermissionChecker,
            travelCompanionController = travelCompanionController,
            anniversaryDao = anniversaryDao,
            anniversariesFlow = anniversariesFlow,
            systemContextFlow = systemContextFlow,
            activeLifeCardsFlow = activeLifeCardsFlow,
            appContext = appContext,
        )
    }
}

private fun LocationTrailPoint.toFallbackSnapshot(): LocationSnapshot = LocationSnapshot(
    available = true,
    latitude = latitude,
    longitude = longitude,
    exactLatitude = latitude,
    exactLongitude = longitude,
    coordSystem = coordSystem,
    provider = provider,
    accuracyM = accuracyMeters.toDouble(),
    effectivePromptPreview = addressLabel,
    capturedAt = recordedAtMs / 1000.0,
)
