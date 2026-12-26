package com.companion.space.feature.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.GeofenceTransitionRecord
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.SceneAction
import com.companion.space.core.model.SceneReply
import com.companion.space.core.model.NoOpSystemPermissionChecker
import com.companion.space.core.model.NoOpTravelCompanionController
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.TravelCompanionController
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.model.TripPlan
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

enum class MapStageTab(val label: String) {
    DUAL_CITY("陪伴地图"),
    INDOOR_STAGE("室内空间"),
    PRIVACY_PLACES("位置隐私"),
}

/**
 * Unified 48dp compact header switcher for Location & Space:
 * maps 1:1 to `window.__MC_SWITCH_VIEW__('map' | 'scene' | 'indoor')` when live WebView is active,
 * and to native Dual-City / Scene / Indoor floorplan canvases in lightweight card or offline mode.
 */
enum class MapTopSegment(val label: String, val webViewKey: String) {
    MAP("地图", "map"),
    SCENE("场景", "scene"),
    INDOOR("室内", "indoor");

    companion object {
        fun fromWebViewKey(raw: String?): MapTopSegment? {
            val normalized = CompanionAndroidBridgeHelper.normalizeViewName(raw) ?: return null
            return entries.firstOrNull { it.webViewKey == normalized }
        }
    }
}

data class SceneChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
)

data class MapStageUiState(
    val selectedTab: MapStageTab = MapStageTab.DUAL_CITY,
    val selectedSegment: MapTopSegment = MapTopSegment.MAP,
    val isPrivacySheetOpen: Boolean = false,
    val roleName: String = "伙伴",
    val isPaired: Boolean = false,
    val gatewayBaseUrl: String = "",
    val hasLocationPermission: Boolean = true,
    val presence: CompanionPresence = CompanionPresence(),
    val gatewayStatus: GatewayStatusData? = null,
    val settings: PrivacySettings = PrivacySettings(),
    val locationSnapshot: LocationSnapshot? = null,
    val locationTelemetry: LocationLiveTelemetry = LocationLiveTelemetry(),
    val isLocationSharingActive: Boolean = false,
    val isUploadingLocation: Boolean = false,
    val motionState: String = "stationary",
    val todayTrail: List<LocationTrailPoint> = emptyList(),
    val savedPlaces: List<SavedPlace> = emptyList(),
    val todayGeofenceEvents: List<GeofenceTransitionRecord> = emptyList(),
    val travelState: TravelLiveSnapshot = TravelLiveSnapshot(),
    val authenticatedMapUrl: String? = null,
    val webMapFallbackActive: Boolean = false,
    // Decision 4 #6: Light native-first default — expand heavy 3D WebGL globe cleanly on demand!
    val preferNativeDualCityCard: Boolean = true,
    val webMapRefreshKey: Int = 0,
    val hasCompletedInitialSync: Boolean = false,
    val nativeCardSubViewRequest: String? = null,
    val sceneState: MapSceneState? = null,
    val isSceneLoading: Boolean = false,
    val sceneError: String? = null,
    val sceneChatMessages: List<SceneChatMessage> = emptyList(),
    val isSendingSceneChat: Boolean = false,
    val isSendingMicroInteraction: Boolean = false,
    val lastMicroInteractionFeedback: String? = null,
    val activeQuickChatContext: CompanionAndroidBridgeHelper.QuickChatContext? = null,
    val actionFeedback: String? = null,
    val isBusy: Boolean = false,
) {
    val isMapWebAvailable: Boolean
        get() = (gatewayStatus?.map?.available == true || presence.mapAvailable) &&
            !authenticatedMapUrl.isNullOrBlank()

    val shouldRenderLiveWebMap: Boolean
        get() = isMapWebAvailable && !webMapFallbackActive && !preferNativeDualCityCard
}

private data class MapInternalState(
    val selectedTab: MapStageTab = MapStageTab.DUAL_CITY,
    val selectedSegment: MapTopSegment = MapTopSegment.MAP,
    val isPrivacySheetOpen: Boolean = false,
    val authenticatedMapUrl: String? = null,
    val hasLocationPermission: Boolean = true,
    val webMapFallbackActive: Boolean = false,
    val preferNativeDualCityCard: Boolean = true,
    val webMapRefreshKey: Int = 0,
    val hasCompletedInitialSync: Boolean = false,
    val nativeCardSubViewRequest: String? = null,
    val sceneState: MapSceneState? = null,
    val isSceneLoading: Boolean = false,
    val sceneError: String? = null,
    val sceneChatMessages: List<SceneChatMessage> = emptyList(),
    val isSendingSceneChat: Boolean = false,
    val isSendingMicroInteraction: Boolean = false,
    val lastMicroInteractionFeedback: String? = null,
    val activeQuickChatContext: CompanionAndroidBridgeHelper.QuickChatContext? = null,
    val actionFeedback: String? = null,
    val isBusy: Boolean = false,
    val isUploadingLocation: Boolean = false,
)

private data class MapDataBundle(
    val presence: CompanionPresence,
    val gatewayStatus: GatewayStatusData?,
    val settings: PrivacySettings,
    val location: LocationSnapshot?,
    val sharing: Boolean,
)

private data class MapLocalBundle(
    val authState: AuthState,
    val motionState: String,
    val trail: List<LocationTrailPoint>,
    val places: List<SavedPlace>,
    val geofenceEvents: List<GeofenceTransitionRecord>,
)

@HiltViewModel
class MapStageViewModel @Inject constructor(
    private val companionRepository: CompanionRepository,
    private val locationRepository: LocationRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val authRepository: AuthRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val systemPermissionChecker: SystemPermissionChecker,
    val tileLoader: DualCityTileLoader,
    private val travelCompanionController: TravelCompanionController = NoOpTravelCompanionController,
) : ViewModel() {

    @Volatile
    private var cachedBearerToken: String? = null

    private val internal = MutableStateFlow(MapInternalState())

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val dataBundle = combine(
        companionRepository.presence,
        companionRepository.gatewayStatus,
        privacySettingsRepository.settings,
        locationRepository.latestSnapshot,
        locationRepository.isSharingActive,
    ) { presence, gateway, settings, location, sharing ->
        MapDataBundle(presence, gateway, settings, location, sharing)
    }

    private val localBundle = combine(
        authRepository.authState,
        locationRepository.motionState,
        locationRepository.todayTrail,
        locationRepository.savedPlaces,
        locationRepository.todayGeofenceEvents,
    ) { auth, motion, trail, places, events ->
        MapLocalBundle(auth, motion, trail, places, events)
    }

    private val travelAndTelemetryBundle = combine(
        travelCompanionController.travelState,
        locationRepository.liveTelemetry,
    ) { travel, telemetry ->
        travel to telemetry
    }

    val uiState: StateFlow<MapStageUiState> = combine(
        internal,
        dataBundle,
        localBundle,
        companionRepository.mapSceneState,
        travelAndTelemetryBundle,
    ) { state, data, local, repoScene, (travel, telemetry) ->
        val role = data.settings.customRoleAlias.trim()
            .ifBlank { data.presence.roleName.trim() }
            .ifBlank { "伙伴" }
        val isPaired = local.authState.hasSession && local.authState.pairingId == data.settings.pairingId
        val resolvedBaseUrl = if (isPaired) local.authState.baseUrl else ""
        val effectiveLocation = data.location?.takeIf {
            isPaired && data.settings.locationSharingEnabled && !data.settings.isLocationStealthActive()
        }
        val effectiveScene = repoScene.takeIf { isPaired }
        val effectiveUploading = state.isUploadingLocation || telemetry.isUploading

        MapStageUiState(
            selectedTab = state.selectedTab,
            selectedSegment = state.selectedSegment,
            isPrivacySheetOpen = state.isPrivacySheetOpen,
            roleName = role,
            isPaired = isPaired,
            gatewayBaseUrl = resolvedBaseUrl,
            hasLocationPermission = state.hasLocationPermission,
            presence = data.presence,
            gatewayStatus = data.gatewayStatus,
            settings = data.settings,
            locationSnapshot = effectiveLocation,
            locationTelemetry = telemetry.copy(isUploading = effectiveUploading),
            isLocationSharingActive = data.sharing,
            isUploadingLocation = effectiveUploading,
            motionState = local.motionState,
            todayTrail = local.trail,
            savedPlaces = local.places,
            todayGeofenceEvents = local.geofenceEvents,
            travelState = travel,
            authenticatedMapUrl = state.authenticatedMapUrl.takeIf { isPaired },
            webMapFallbackActive = state.webMapFallbackActive,
            preferNativeDualCityCard = state.preferNativeDualCityCard,
            webMapRefreshKey = state.webMapRefreshKey,
            hasCompletedInitialSync = state.hasCompletedInitialSync,
            nativeCardSubViewRequest = state.nativeCardSubViewRequest,
            sceneState = effectiveScene,
            isSceneLoading = state.isSceneLoading,
            sceneError = state.sceneError,
            sceneChatMessages = state.sceneChatMessages,
            isSendingSceneChat = state.isSendingSceneChat,
            isSendingMicroInteraction = state.isSendingMicroInteraction,
            lastMicroInteractionFeedback = state.lastMicroInteractionFeedback,
            activeQuickChatContext = state.activeQuickChatContext,
            actionFeedback = state.actionFeedback,
            isBusy = state.isBusy,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MapStageUiState(),
    )

    val liveMapPushEvents: Flow<CompanionPushEvent>
        get() = companionRepository.mapLiveEvents

    init {
        refreshSystemPermissions()
        refreshPresenceAndMap()
        observeRealtimeMapUpdates()
        observeAuthAndEndpointChanges()
    }

    /**
     * F-08 roaming & session-rotation observer: whenever `authState.baseUrl` switches between
     * LAN Wi-Fi and 5G/Tailscale VPN (or reconnects after 401/offline), automatically updates
     * [cachedBearerToken] and refreshes `authenticatedMapUrl` so the retained WebView switches
     * seamlessly to the new healthy endpoint with freshly primed cookies.
     */
    private fun observeAuthAndEndpointChanges() {
        viewModelScope.launch {
            var pairing: String? = null
            var lastObservedBaseUrl = ""
            var lastObservedState: ConnectionState? = null
            authRepository.authState.collect { auth ->
                val owner = auth.pairingId.takeIf { auth.hasSession }
                val changed = pairing != owner
                if (changed) {
                    pairing = owner
                    cachedBearerToken = null
                    internal.value = MapInternalState()
                }
                val cleanBase = auth.baseUrl.trim().trimEnd('/')
                val endpointSwitched = cleanBase.isNotBlank() &&
                    lastObservedBaseUrl.isNotBlank() &&
                    !cleanBase.equals(lastObservedBaseUrl, ignoreCase = true)
                val reconnectedToGateway = cleanBase.isNotBlank() &&
                    auth.connectionState in setOf(ConnectionState.CONNECTED_V2, ConnectionState.CONNECTED_V1) &&
                    lastObservedState in setOf(
                        ConnectionState.RECONNECTING,
                        ConnectionState.AUTH_EXPIRED,
                        ConnectionState.OFFLINE,
                    )
                if (cleanBase.isNotBlank()) {
                    lastObservedBaseUrl = cleanBase
                }
                lastObservedState = auth.connectionState
                if (owner != null && (changed || endpointSwitched || reconnectedToGateway)) {
                    refreshMapUrl(lastDarkTheme)
                }
            }
        }
    }

    private fun observeRealtimeMapUpdates() {
        viewModelScope.launch {
            companionRepository.mapSceneState.collect { liveScene ->
                internal.update { previous ->
                    val changed = previous.sceneState?.worldId != liveScene?.worldId ||
                        previous.sceneState?.roleId != liveScene?.roleId
                    previous.copy(
                        sceneState = liveScene,
                        sceneError = null,
                        sceneChatMessages = if (changed || liveScene == null) emptyList() else previous.sceneChatMessages,
                        activeQuickChatContext = previous.activeQuickChatContext.takeUnless { changed || liveScene == null },
                    )
                }
            }
        }
        viewModelScope.launch {
            companionRepository.mapLiveEvents.collect { event ->
                val feedback = formatLiveMapEventFeedback(event, uiState.value.roleName)
                if (!feedback.isNullOrBlank()) {
                    internal.update { it.copy(actionFeedback = feedback) }
                }
            }
        }
    }

    fun onWebViewCoBuildEvent(detailJson: String?) {
        if (detailJson.isNullOrBlank()) {
            refreshIndoorScene()
            return
        }
        viewModelScope.launch {
            runCatching { companionRepository.fetchMapScene() }
        }
    }

    fun openBridgeQuickChat(ctx: CompanionAndroidBridgeHelper.QuickChatContext) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(activeQuickChatContext = ctx) }
    }

    fun dismissBridgeQuickChat() {
        internal.update { it.copy(activeQuickChatContext = null) }
    }

    fun sendBridgeQuickChat(message: String) {
        val clean = message.trim()
        if (clean.isBlank()) return
        val ctx = internal.value.activeQuickChatContext
        val contextualMessage = if (ctx != null && ctx.placeName.isNotBlank() && !clean.contains(ctx.placeName)) {
            "[关于地图地点「${ctx.placeName}」] $clean"
        } else {
            clean
        }
        sendSceneChat(contextualMessage)
    }

    internal fun formatLiveMapEventFeedback(event: CompanionPushEvent, roleName: String): String? {
        val actorLabel = roleName.ifBlank { "伙伴" }
        return when (event) {
            is CompanionPushEvent.RoomCoBuildDelta -> {
                val delta = event.delta
                if (delta.actor.equals("user", ignoreCase = true)) {
                    null
                } else {
                    val detail = delta.narration.ifBlank { delta.diffSummary.firstOrNull().orEmpty() }
                    if (detail.isNotBlank()) {
                        "${actorLabel}刚刚更新了房间：$detail"
                    } else if (delta.roomName.isNotBlank()) {
                        "${actorLabel}刚刚布置了「${delta.roomName}」"
                    } else {
                        "${actorLabel}刚刚布置了室内空间"
                    }
                }
            }
            is CompanionPushEvent.RoomProposalCreated -> {
                val prop = event.proposal
                val detail = prop.narration.ifBlank { prop.summary }
                if (detail.isNotBlank()) {
                    "${actorLabel}发来一份房间改造提案：$detail"
                } else {
                    "${actorLabel}发来了一份新的房间改造提案"
                }
            }
            is CompanionPushEvent.RoomProposalDecided -> {
                val decided = event.decision.decision.ifBlank { event.decision.status }
                when (decided.lowercase()) {
                    "approved" -> "房间改造方案已批准并同步生效"
                    "rejected" -> "已暂缓该房间改造提案"
                    else -> null
                }
            }
            is CompanionPushEvent.PhotoPinned -> {
                val title = event.pin.title.ifBlank { event.pin.caption }
                if (title.isNotBlank()) "地图新增照片图钉：「$title」" else "地图新增了一张照片图钉"
            }
            is CompanionPushEvent.MemoryAdded -> {
                val title = event.memory.title.ifBlank { event.memory.content.take(24) }
                if (title.isNotBlank()) "已封存新的地点记忆：「$title」" else "已封存一条新的地点记忆"
            }
            else -> null
        }
    }

    fun onMapScreenVisible() {
        refreshSystemPermissions()
        if (internal.value.webMapFallbackActive && internal.value.selectedTab == MapStageTab.DUAL_CITY) {
            // Returning to Map tab after a prior WebView failure retries fresh cleanly!
            retryLiveWebMap()
        }
        refreshPresenceAndMap()
    }

    fun refreshSystemPermissions() {
        viewModelScope.launch {
            val perms = runCatching { systemPermissionChecker.checkAll() }.getOrNull() ?: return@launch
            internal.update { it.copy(hasLocationPermission = perms.hasLocationPermission) }
        }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        internal.update {
            it.copy(
                hasLocationPermission = granted,
                actionFeedback = if (granted) null else "尚未授予定位权限，已保留原共享设置",
            )
        }
    }

    fun selectTab(tab: MapStageTab) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        val wasWebFallback = internal.value.webMapFallbackActive
        val mappedSegment = when (tab) {
            MapStageTab.DUAL_CITY -> MapTopSegment.MAP
            MapStageTab.INDOOR_STAGE -> MapTopSegment.INDOOR
            MapStageTab.PRIVACY_PLACES -> internal.value.selectedSegment
        }
        internal.update {
            it.copy(
                selectedTab = tab,
                selectedSegment = mappedSegment,
                isPrivacySheetOpen = tab == MapStageTab.PRIVACY_PLACES,
                actionFeedback = null,
                webMapFallbackActive = if (tab == MapStageTab.DUAL_CITY && wasWebFallback) false else it.webMapFallbackActive,
                webMapRefreshKey = if (tab == MapStageTab.DUAL_CITY && wasWebFallback) it.webMapRefreshKey + 1 else it.webMapRefreshKey,
            )
        }
        when (tab) {
            MapStageTab.DUAL_CITY -> refreshMapUrl()
            MapStageTab.INDOOR_STAGE -> refreshIndoorScene()
            MapStageTab.PRIVACY_PLACES -> refreshSystemPermissions()
        }
    }

    fun selectTopSegment(segment: MapTopSegment, isLiveWebViewActive: Boolean) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        val mappedTab = when (segment) {
            MapTopSegment.MAP, MapTopSegment.SCENE -> MapStageTab.DUAL_CITY
            MapTopSegment.INDOOR -> MapStageTab.INDOOR_STAGE
        }
        internal.update {
            it.copy(
                selectedSegment = segment,
                selectedTab = mappedTab,
                actionFeedback = null,
            )
        }
        if (!isLiveWebViewActive) {
            when (segment) {
                MapTopSegment.MAP -> refreshMapUrl()
                MapTopSegment.SCENE, MapTopSegment.INDOOR -> refreshIndoorScene()
            }
        }
    }

    fun syncSegmentFromWebView(rawView: String) {
        val segment = MapTopSegment.fromWebViewKey(rawView) ?: return
        val mappedTab = if (segment == MapTopSegment.INDOOR) MapStageTab.INDOOR_STAGE else MapStageTab.DUAL_CITY
        internal.update {
            if (it.selectedSegment == segment) it else it.copy(selectedSegment = segment, selectedTab = mappedTab)
        }
    }

    fun openPrivacySheet() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        refreshSystemPermissions()
        internal.update { it.copy(isPrivacySheetOpen = true) }
    }

    fun closePrivacySheet() {
        internal.update { it.copy(isPrivacySheetOpen = false) }
    }

    @Volatile
    private var lastDarkTheme: Boolean = false

    fun updateLastDarkTheme(isDarkTheme: Boolean) {
        lastDarkTheme = isDarkTheme
    }

    fun refreshMapUrl(isDarkTheme: Boolean = lastDarkTheme) {
        lastDarkTheme = isDarkTheme
        val owner = authRepository.authState.value
        viewModelScope.launch {
            val token = authRepository.getActiveSessionToken()
            val url = companionRepository.buildAuthenticatedMapUrl(isDarkTheme = isDarkTheme)
            if (owner.pairingId != authRepository.authState.value.pairingId || lastDarkTheme != isDarkTheme) return@launch
            cachedBearerToken = token
            internal.update { it.copy(authenticatedMapUrl = url) }
        }
    }

    suspend fun primeMapSessionCookies(): List<Pair<String, String>>? {
        val pairing = authRepository.authState.value.pairingId
        val cookies = companionRepository.primeMapSessionCookies() ?: return null
        val token = authRepository.getActiveSessionToken()
        if (pairing != authRepository.authState.value.pairingId) return null
        cachedBearerToken = token
        return cookies
    }

    /**
     * Two-stage 401 self-healing for the embedded Map WebView:
     * 1. **Cookie-first re-sign**: recovers cleanly even when [cachedBearerToken] is `null` (cold
     *    start before `refreshMapUrl()` finished) and re-signs gateway `mc_map_sid` using the
     *    existing active Bearer token BEFORE ever rotating the global Refresh Token (preventing
     *    unnecessary RFC 6819 refresh storms after a backend restart rotated its cookie secret).
     * 2. **Refresh-token fallback**: only if Stage 1 cannot mint valid map cookies does it rotate
     *    the global Refresh Token once via `refreshOrRecoverSession(failedToken)` and re-prime.
     */
    suspend fun recoverMapAuthOn401(): Pair<String?, List<Pair<String, String>>> {
        val pairing = authRepository.authState.value.pairingId
        val activeBefore = cachedBearerToken?.takeIf { it.isNotBlank() }
            ?: authRepository.getActiveSessionToken()?.takeIf { it.isNotBlank() }
        if (activeBefore != null) {
            cachedBearerToken = activeBefore
        }

        // Stage 1: Re-sign gateway map cookie with existing active Bearer (inside primeMapSessionCookies,
        // CompanionRepositoryImpl already uses executeWithAutoAuthRetry if Bearer itself gets a true 401).
        val stage1Cookies = primeMapSessionCookies()
        if (!stage1Cookies.isNullOrEmpty() && pairing == authRepository.authState.value.pairingId) {
            val url = companionRepository.buildAuthenticatedMapUrl(isDarkTheme = lastDarkTheme)
            if (!url.isNullOrBlank() && pairing == authRepository.authState.value.pairingId) {
                internal.update { it.copy(authenticatedMapUrl = url) }
                return url to stage1Cookies
            }
        }
        if (pairing != authRepository.authState.value.pairingId) return null to emptyList()

        // Stage 2: Only rotate Refresh Token if Stage 1 failed to produce valid map cookies.
        val failed = cachedBearerToken?.takeIf { it.isNotBlank() }
            ?: authRepository.getActiveSessionToken()?.takeIf { it.isNotBlank() }
        val refreshed = authRepository.refreshOrRecoverSession(failed)
        if (refreshed !is GatewayResult.Success) return null to emptyList()
        if (pairing != authRepository.authState.value.pairingId) return null to emptyList()
        cachedBearerToken = refreshed.data.sessionToken.takeIf { it.isNotBlank() }
            ?: authRepository.getActiveSessionToken()

        val stage2Cookies = primeMapSessionCookies() ?: return null to emptyList()
        if (stage2Cookies.isEmpty() || pairing != authRepository.authState.value.pairingId) return null to emptyList()
        val url = companionRepository.buildAuthenticatedMapUrl(isDarkTheme = lastDarkTheme)
        if (url.isNullOrBlank() || pairing != authRepository.authState.value.pairingId) return null to emptyList()
        internal.update { it.copy(authenticatedMapUrl = url) }
        return url to stage2Cookies
    }

    fun handleBridgeSubViewRequest(target: CompanionAndroidBridgeHelper.NativeSubViewTarget) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        when (target) {
            CompanionAndroidBridgeHelper.NativeSubViewTarget.PRIVACY_PLACES -> {
                openPrivacySheet()
            }
            CompanionAndroidBridgeHelper.NativeSubViewTarget.INDOOR_STAGE -> {
                selectTopSegment(MapTopSegment.INDOOR, isLiveWebViewActive = false)
            }
            CompanionAndroidBridgeHelper.NativeSubViewTarget.LOCAL_RADAR -> {
                internal.update {
                    it.copy(
                        selectedTab = MapStageTab.DUAL_CITY,
                        selectedSegment = MapTopSegment.MAP,
                        preferNativeDualCityCard = true,
                        nativeCardSubViewRequest = "radar",
                    )
                }
            }
            CompanionAndroidBridgeHelper.NativeSubViewTarget.TODAY_TRAIL -> {
                internal.update {
                    it.copy(
                        selectedTab = MapStageTab.DUAL_CITY,
                        selectedSegment = MapTopSegment.MAP,
                        preferNativeDualCityCard = true,
                        nativeCardSubViewRequest = "trail",
                    )
                }
            }
        }
    }

    fun consumeNativeCardSubViewRequest() {
        internal.update { it.copy(nativeCardSubViewRequest = null) }
    }

    fun showActionFeedback(message: String) {
        if (message.isBlank()) return
        internal.update { it.copy(actionFeedback = message) }
    }

    fun refreshPresenceAndMap() {
        val pairing = authRepository.authState.value.pairingId
        viewModelScope.launch {
            companionRepository.refreshAll()
            if (pairing != authRepository.authState.value.pairingId) return@launch
            refreshMapUrl(lastDarkTheme)
            internal.update { it.copy(hasCompletedInitialSync = true) }
        }
    }

    fun onWebMapFatalLoadFailure() {
        internal.update {
            it.copy(
                webMapFallbackActive = true,
                preferNativeDualCityCard = false,
            )
        }
    }

    fun retryLiveWebMap() {
        internal.update {
            it.copy(
                webMapFallbackActive = false,
                preferNativeDualCityCard = false,
                webMapRefreshKey = it.webMapRefreshKey + 1,
            )
        }
        refreshMapUrl()
    }

    fun switchToNativeDualCityCard() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(preferNativeDualCityCard = true) }
    }

    fun openLiveEarthWebMap() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update {
            it.copy(
                preferNativeDualCityCard = false,
                webMapFallbackActive = false,
                webMapRefreshKey = it.webMapRefreshKey + 1,
            )
        }
        if (internal.value.authenticatedMapUrl.isNullOrBlank()) {
            refreshMapUrl(lastDarkTheme)
        }
    }

    suspend fun validateRoomUrlOnIo(url: String): Result<String> =
        companionRepository.validateRoomUrlOnIo(url)

    fun refreshIndoorScene() {
        viewModelScope.launch {
            internal.update { it.copy(isSceneLoading = true, sceneError = null) }
            when (val result = companionRepository.fetchMapScene()) {
                is GatewayResult.Success -> {
                    internal.update {
                        it.copy(
                            sceneState = result.data,
                            isSceneLoading = false,
                            sceneError = null,
                        )
                    }
                }

                is GatewayResult.Error -> {
                    internal.update {
                        it.copy(
                            isSceneLoading = false,
                            sceneError = result.message.ifBlank {
                                "室内舞台尚未启用或当前处于离线模式，已展示默认平面图"
                            },
                        )
                    }
                }
            }
        }
    }

    fun inviteCompanionToRoom(room: IndoorRoomLayout, placeId: String = "") {
        val scene = companionRepository.mapSceneState.value
        val known = scene?.indoorSpaces?.singleOrNull { space ->
            space.placeId == placeId && space.effectiveFloors.any { floor ->
                floor.rooms.any { it.id == room.id && it.floorId == room.floorId }
            }
        }
        if (known == null || placeId.isBlank() || room.id.isBlank()) {
            showActionFeedback("当前仅供预览，请先加载有效房间")
            return
        }
        runSceneAction("已确认进入「" + room.name + "」") {
            companionRepository.triggerSceneAction("enter_room", room.id, placeId)
        }
    }

    fun triggerSceneAction(action: SceneAction) {
        runSceneAction("已完成「" + action.label + "」") { companionRepository.selectSceneAction(action) }
    }

    private fun runSceneAction(
        message: String,
        request: suspend () -> GatewayResult<MapSceneState>,
    ) {
        if (internal.value.isSceneLoading) return
        val pairing = authRepository.authState.value.pairingId
        internal.update { it.copy(isSceneLoading = true, actionFeedback = null) }
        viewModelScope.launch {
            val result = request()
            if (pairing != authRepository.authState.value.pairingId) return@launch
            if (result is GatewayResult.Success) hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
            internal.update {
                it.copy(isSceneLoading = false, actionFeedback = (result as? GatewayResult.Error)?.message ?: message)
            }
        }
    }

    fun sendSceneChat(message: String) {
        val clean = message.trim()
        if (clean.isBlank() || internal.value.isSendingSceneChat) return
        val userEntry = SceneChatMessage(
            id = System.currentTimeMillis(),
            isUser = true,
            text = clean,
        )
        internal.update {
            it.copy(
                isSendingSceneChat = true,
                sceneChatMessages = (it.sceneChatMessages + userEntry).takeLast(20),
                actionFeedback = null,
            )
        }
        val pairing = authRepository.authState.value.pairingId
        viewModelScope.launch {
            val result = companionRepository.sendSceneMessage(clean)
            if (pairing != authRepository.authState.value.pairingId) return@launch
            when (result) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                    val replyEntry = SceneChatMessage(
                        id = System.currentTimeMillis() + 1L,
                        isUser = false,
                        text = result.data.text,
                    )
                    internal.update {
                        it.copy(
                            isSendingSceneChat = false,
                            sceneChatMessages = (it.sceneChatMessages + replyEntry).takeLast(20),
                            actionFeedback = when {
                                result.data.memoryStatus == "queued" -> "已收到回复，记忆等待写入"
                                result.data.memoryStatus == "unknown" -> "已收到回复，记忆写入待确认"
                                result.data.memoryStatus == "local" -> "已收到回复，记录保存在地图"
                                result.data.memoryStatus == "not_requested" -> null
                                result.data.memorySynced == true -> "已保存到记忆"
                                result.data.memorySynced == false -> "已收到回复，记忆尚未保存"
                                else -> null
                            },
                        )
                    }
                }

                is GatewayResult.Error -> {
                    internal.update {
                        it.copy(
                            isSendingSceneChat = false,
                            actionFeedback = result.message.ifBlank { "舞台轻聊暂不可用，请检查地图服务" },
                        )
                    }
                }
            }
        }
    }

    fun toggleLocationSharing(enable: Boolean) {
        setLocationShareMode(
            if (enable) LocationShareMode.FOREGROUND_ONLY else LocationShareMode.OFF,
        )
    }

    fun setLocationShareMode(mode: LocationShareMode) {
        viewModelScope.launch {
            internal.update { it.copy(isBusy = true, actionFeedback = null) }
            if (runCatching { locationRepository.setLocationShareMode(mode) }.isFailure) {
                internal.update { it.copy(isBusy = false, actionFeedback = "未更改位置共享，请先确认权限和隐身状态") }
                return@launch
            }
            val feedback = when (mode) {
                LocationShareMode.OFF -> {
                    hapticEngine.perform(HapticEmotion.TAB_TICK)
                    "已关闭位置共享"
                }
                LocationShareMode.FOREGROUND_ONLY -> {
                    hapticEngine.perform(HapticEmotion.TAB_TICK)
                    "已切换为仅前台打开时更新位置"
                }
                LocationShareMode.CONTINUOUS_BACKGROUND -> {
                    hapticEngine.perform(HapticEmotion.HOME_ARRIVAL)
                    "已开启智能省电后台位置共享"
                }
            }
            internal.update { it.copy(isBusy = false, actionFeedback = feedback) }
        }
    }

    fun updateActivityNote(note: String) {
        viewModelScope.launch {
            val clean = note.trim()
            locationRepository.updateActivityNote(clean)
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            internal.update {
                it.copy(
                    actionFeedback = if (clean.isBlank()) "已清除活动备注" else "已更新活动备注：$clean",
                )
            }
        }
    }

    fun pauseStealthOneHour() {
        viewModelScope.launch {
            if (runCatching { locationRepository.pauseStealthOneHour() }.isFailure) {
                internal.update { it.copy(actionFeedback = "隐身未确认，请核对位置共享状态") }
                return@launch
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            internal.update { it.copy(actionFeedback = "已进入隐身模式 1 小时，期间暂停位置更新") }
        }
    }

    fun resumeFromStealth() {
        viewModelScope.launch {
            locationRepository.resumeFromStealth()
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            internal.update { it.copy(actionFeedback = "已恢复位置陪伴") }
        }
    }

    fun revokeServerLocation() {
        viewModelScope.launch {
            internal.update { it.copy(isBusy = true, actionFeedback = null) }
            when (val res = locationRepository.revokeServerLocation()) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    internal.update {
                        it.copy(isBusy = false, actionFeedback = "已立即清空云端保存的位置记录")
                    }
                }

                is GatewayResult.Error -> {
                    internal.update {
                        it.copy(
                            isBusy = false,
                            actionFeedback = res.message.ifBlank { "清空失败，请检查网络连接" },
                        )
                    }
                }
            }
        }
    }

    fun uploadLocationNow() {
        if (internal.value.isUploadingLocation) return
        viewModelScope.launch {
            internal.update {
                it.copy(
                    isBusy = true,
                    isUploadingLocation = true,
                    actionFeedback = null,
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
                    internal.update {
                        it.copy(
                            isBusy = false,
                            isUploadingLocation = false,
                            actionFeedback = msg,
                        )
                    }
                    runCatching { companionRepository.refreshAll() }
                }

                is GatewayResult.Error -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    val msg = res.message.ifBlank { "当前无法获取定位，请确认位置权限" }
                    _toastEvents.tryEmit(msg)
                    internal.update {
                        it.copy(
                            isBusy = false,
                            isUploadingLocation = false,
                            actionFeedback = msg,
                        )
                    }
                }
            }
        }
    }

    suspend fun savePlace(place: SavedPlace) {
        locationRepository.savePlace(place)
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(actionFeedback = "已保存常用地点") }
    }

    suspend fun deletePlace(id: Long) {
        locationRepository.deletePlace(id)
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(actionFeedback = "已移除常用地点") }
    }

    suspend fun editTripPlan(plan: TripPlan?, version: String): GatewayResult<Boolean> {
        val result = travelCompanionController.editTripPlan(plan, version)
        if (result is GatewayResult.Success) {
            val message = if (plan == null) "已从本机移除行程" else "已保存到本机"
            internal.update { it.copy(actionFeedback = message) }
        }
        return result
    }

    suspend fun resolveTripPlan(version: String, useLocal: Boolean) =
        travelCompanionController.resolveTripPlan(version, useLocal)

    fun setTravelReactionMode(mode: TravelReactionMode) {
        viewModelScope.launch {
            travelCompanionController.setReactionMode(mode)
            internal.update { it.copy(actionFeedback = "已切换旅途节奏：${mode.title}") }
        }
    }

    fun replayPendingTravelQueue() {
        viewModelScope.launch {
            val count = runCatching { travelCompanionController.replayPendingQueueNow() }.getOrDefault(0)
            internal.update {
                it.copy(
                    actionFeedback = if (count > 0) "已补传 $count 条离线旅途记录" else "暂无待补传记录或当前网络未就绪",
                )
            }
        }
    }

    fun sendWindowMicroInteraction(
        interaction: com.companion.space.core.model.WindowMicroInteraction,
        note: String = "",
    ) {
        if (internal.value.isSendingMicroInteraction) return
        hapticEngine.perform(HapticEmotion.MOMENT_SENT)
        internal.update {
            it.copy(
                isSendingMicroInteraction = true,
                lastMicroInteractionFeedback = null,
            )
        }
        viewModelScope.launch {
            val res = companionRepository.sendWindowMicroInteraction(interaction, note)
            val feedback = when (res) {
                is GatewayResult.Success -> res.data.ifBlank { interaction.defaultFeedback }
                is GatewayResult.Error -> interaction.defaultFeedback
            }
            internal.update {
                it.copy(
                    isSendingMicroInteraction = false,
                    lastMicroInteractionFeedback = feedback,
                    actionFeedback = feedback,
                )
            }
        }
    }

    fun claimHistoricalFootprints() {
        viewModelScope.launch {
            internal.update { it.copy(isBusy = true, actionFeedback = null) }
            when (val res = companionRepository.claimHistoricalFootprints()) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                    val msg = if (res.data > 0) {
                        "已安全认领 ${res.data} 条历史地图足迹与照片回忆"
                    } else {
                        "历史足迹均已在当前空间中"
                    }
                    internal.update { it.copy(isBusy = false, actionFeedback = msg) }
                }
                is GatewayResult.Error -> {
                    internal.update {
                        it.copy(
                            isBusy = false,
                            actionFeedback = res.message.ifBlank { "认领失败，请稍后重试" },
                        )
                    }
                }
            }
        }
    }

    fun clearFeedback() {
        internal.update { it.copy(actionFeedback = null) }
    }
}
