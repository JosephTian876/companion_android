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
import com.companion.space.core.network.SafeWebViewResourceInterceptor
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
import okhttp3.OkHttpClient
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
    val preferNativeDualCityCard: Boolean = false,
    val webMapRefreshKey: Int = 0,
    val hasCompletedInitialSync: Boolean = false,
    val nativeCardSubViewRequest: String? = null,
    val sceneState: MapSceneState? = null,
    val isSceneLoading: Boolean = false,
    val sceneError: String? = null,
    val sceneChatMessages: List<SceneChatMessage> = emptyList(),
    val isSendingSceneChat: Boolean = false,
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
    val preferNativeDualCityCard: Boolean = false,
    val webMapRefreshKey: Int = 0,
    val hasCompletedInitialSync: Boolean = false,
    val nativeCardSubViewRequest: String? = null,
    val sceneState: MapSceneState? = null,
    val isSceneLoading: Boolean = false,
    val sceneError: String? = null,
    val sceneChatMessages: List<SceneChatMessage> = emptyList(),
    val isSendingSceneChat: Boolean = false,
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
    okHttpClient: OkHttpClient,
    val tileLoader: DualCityTileLoader,
    private val travelCompanionController: TravelCompanionController = NoOpTravelCompanionController,
) : ViewModel() {

    @Volatile
    private var cachedBearerToken: String? = null

    val webResourceInterceptor: SafeWebViewResourceInterceptor = SafeWebViewResourceInterceptor(
        okHttpClient = okHttpClient,
        bearerTokenProvider = { cachedBearerToken },
        cookieHeaderProvider = { url ->
            runCatching { android.webkit.CookieManager.getInstance().getCookie(url) }.getOrNull()
        },
        onSetCookieHeader = { url, setCookie ->
            runCatching {
                val cm = android.webkit.CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setCookie(url, setCookie)
                cm.flush()
            }
        },
    )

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
        val isPaired = local.authState.connectionState in setOf(
            ConnectionState.CONNECTED_V2,
            ConnectionState.CONNECTED_V1,
            ConnectionState.RECONNECTING,
            ConnectionState.CONNECTING,
            ConnectionState.OFFLINE,
        ) || data.gatewayStatus?.paired == true ||
            (local.authState.connectionState != ConnectionState.UNPAIRED && local.authState.baseUrl.isNotBlank())
        val resolvedBaseUrl = local.authState.baseUrl.ifBlank { data.settings.gatewayBaseUrl }.trim()
        val effectiveLocation = data.location ?: data.gatewayStatus?.location?.takeIf {
            it.available || it.latitude != 0.0 || it.longitude != 0.0
        }
        val effectiveScene = state.sceneState ?: repoScene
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
            isLocationSharingActive = data.sharing || data.settings.locationSharingEnabled,
            isUploadingLocation = effectiveUploading,
            motionState = local.motionState,
            todayTrail = local.trail,
            savedPlaces = local.places,
            todayGeofenceEvents = local.geofenceEvents,
            travelState = travel,
            authenticatedMapUrl = state.authenticatedMapUrl,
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
            var lastObservedBaseUrl = ""
            var lastObservedState: ConnectionState? = null
            authRepository.authState.collect { auth ->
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
                if (endpointSwitched || reconnectedToGateway) {
                    refreshMapUrl(lastDarkTheme)
                }
            }
        }
    }

    private fun observeRealtimeMapUpdates() {
        viewModelScope.launch {
            companionRepository.mapSceneState
                .filterNotNull()
                .collect { liveScene ->
                    internal.update {
                        it.copy(
                            sceneState = liveScene,
                            sceneError = null,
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
            val perms = runCatching { systemPermissionChecker.checkAll() }.getOrNull()
            if (perms != null) {
                internal.update { it.copy(hasLocationPermission = perms.hasLocationPermission) }
                val settings = privacySettingsRepository.currentSettings()
                if (perms.hasLocationPermission &&
                    settings.locationSharingEnabled &&
                    !settings.isLocationStealthActive() &&
                    locationRepository.latestSnapshot.value == null
                ) {
                    runCatching { locationRepository.requestImmediateLocationSync() }
                }
            }
        }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        viewModelScope.launch {
            internal.update { it.copy(hasLocationPermission = granted) }
            if (granted) {
                val settings = privacySettingsRepository.currentSettings()
                if (!settings.locationSharingEnabled) {
                    locationRepository.setLocationShareMode(LocationShareMode.CONTINUOUS_BACKGROUND)
                } else {
                    locationRepository.requestImmediateLocationSync()
                }
                internal.update { it.copy(actionFeedback = "已授予定位权限，正在获取当前位置…") }
            } else {
                internal.update { it.copy(actionFeedback = "尚未授予定位权限，请在系统设置中允许定位") }
            }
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
        viewModelScope.launch {
            cachedBearerToken = runCatching { authRepository.getActiveSessionToken() }.getOrNull()
            val url = companionRepository.buildAuthenticatedMapUrl(isDarkTheme = isDarkTheme)
            internal.update { it.copy(authenticatedMapUrl = url) }
        }
    }

    suspend fun primeMapSessionCookies(): List<Pair<String, String>> {
        val cookies = companionRepository.primeMapSessionCookies()
        cachedBearerToken = runCatching { authRepository.getActiveSessionToken() }.getOrNull()
        return cookies
    }

    /**
     * F-08 / 1h Cookie expiry & 401 self-heal invoked by [RetainedMapWebViewHost] and JS bridge:
     * repairs the gateway session if needed, updates [cachedBearerToken], re-primes `mc_map_sid`
     * cookies, and returns `(freshMapUrl, freshCookies)`.
     */
    suspend fun recoverMapAuthOn401(): Pair<String?, List<Pair<String, String>>> {
        runCatching { authRepository.refreshOrRecoverSession() }
        val freshToken = runCatching { authRepository.getActiveSessionToken() }.getOrNull()
        if (!freshToken.isNullOrBlank()) {
            cachedBearerToken = freshToken
        }
        val freshCookies = runCatching { companionRepository.primeMapSessionCookies() }
            .getOrDefault(emptyList())
        val freshUrl = runCatching {
            companionRepository.buildAuthenticatedMapUrl(isDarkTheme = lastDarkTheme)
        }.getOrNull()
        if (!freshUrl.isNullOrBlank()) {
            internal.update { it.copy(authenticatedMapUrl = freshUrl) }
        }
        return freshUrl to freshCookies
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
        viewModelScope.launch {
            runCatching { companionRepository.refreshAll() }
            refreshMapUrl(lastDarkTheme)
            when (val res = runCatching { companionRepository.fetchMapScene() }.getOrNull()) {
                is GatewayResult.Success -> {
                    internal.update {
                        it.copy(
                            sceneState = res.data,
                            sceneError = null,
                            hasCompletedInitialSync = true,
                        )
                    }
                }
                else -> {
                    internal.update { it.copy(hasCompletedInitialSync = true) }
                }
            }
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
        viewModelScope.launch {
            val currentScene = internal.value.sceneState ?: companionRepository.mapSceneState.value
            val resolvedPlaceId = placeId.ifBlank { currentScene?.placeId.orEmpty() }
            internal.update {
                it.copy(
                    isSceneLoading = true,
                    actionFeedback = null,
                    sceneState = (currentScene ?: MapSceneState()).copy(
                        roomName = room.name,
                        roomId = room.id,
                        floorId = room.floorId.ifBlank { currentScene?.floorId.orEmpty() },
                    ),
                )
            }
            val result = companionRepository.triggerSceneAction(
                action = "enter_room",
                roomId = room.id,
                placeId = resolvedPlaceId.takeIf { it.isNotBlank() },
            )
            when (result) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                    internal.update {
                        val prev = it.sceneState ?: currentScene
                        it.copy(
                            sceneState = result.data.copy(
                                roomName = result.data.roomName.ifBlank { room.name },
                                roomId = result.data.roomId.ifBlank { room.id },
                                indoorSpaces = result.data.indoorSpaces.ifEmpty { prev?.indoorSpaces.orEmpty() },
                                backdropImageUrl = result.data.backdropImageUrl.ifBlank { prev?.backdropImageUrl.orEmpty() },
                                worldMapImageUrl = result.data.worldMapImageUrl.ifBlank { prev?.worldMapImageUrl.orEmpty() },
                                virtualNodes = result.data.virtualNodes.ifEmpty { prev?.virtualNodes.orEmpty() },
                                virtualRoutes = result.data.virtualRoutes.ifEmpty { prev?.virtualRoutes.orEmpty() },
                            ),
                            isSceneLoading = false,
                            actionFeedback = "已轻声邀请${uiState.value.roleName}来到「${room.name}」",
                        )
                    }
                }

                is GatewayResult.Error -> {
                    hapticEngine.perform(HapticEmotion.TAB_TICK)
                    internal.update {
                        it.copy(
                            isSceneLoading = false,
                            actionFeedback = "已将视角切换至「${room.name}」（${result.message.ifBlank { "地图插件同步稍后重试" }}）",
                        )
                    }
                }
            }
        }
    }

    fun triggerSceneAction(action: String) {
        viewModelScope.launch {
            internal.update { it.copy(isSceneLoading = true, actionFeedback = null) }
            when (val result = companionRepository.triggerSceneAction(action)) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                    internal.update {
                        it.copy(
                            sceneState = result.data.copy(
                                indoorSpaces = result.data.indoorSpaces.ifEmpty { it.sceneState?.indoorSpaces.orEmpty() },
                                backdropImageUrl = result.data.backdropImageUrl.ifBlank { it.sceneState?.backdropImageUrl.orEmpty() },
                            ),
                            isSceneLoading = false,
                            actionFeedback = "已触发动作「$action」",
                        )
                    }
                }

                is GatewayResult.Error -> {
                    internal.update {
                        it.copy(
                            isSceneLoading = false,
                            actionFeedback = result.message.ifBlank { "触发动作失败，请确认地图插件已运行" },
                        )
                    }
                }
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
        viewModelScope.launch {
            when (val result = companionRepository.sendSceneChat(clean)) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                    val replyEntry = SceneChatMessage(
                        id = System.currentTimeMillis() + 1L,
                        isUser = false,
                        text = result.data.ifBlank { "（${uiState.value.roleName}轻轻点了点头）" },
                    )
                    internal.update {
                        it.copy(
                            isSendingSceneChat = false,
                            sceneChatMessages = (it.sceneChatMessages + replyEntry).takeLast(20),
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
            if (enable) LocationShareMode.CONTINUOUS_BACKGROUND else LocationShareMode.OFF,
        )
    }

    fun setLocationShareMode(mode: LocationShareMode) {
        viewModelScope.launch {
            internal.update { it.copy(isBusy = true, actionFeedback = null) }
            locationRepository.setLocationShareMode(mode)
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
            locationRepository.pauseStealthOneHour()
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

    fun savePlace(place: SavedPlace) {
        viewModelScope.launch {
            locationRepository.savePlace(place)
            hapticEngine.perform(HapticEmotion.HOME_ARRIVAL)
            internal.update { it.copy(actionFeedback = "已保存常用地点「${place.name}」") }
        }
    }

    fun deletePlace(id: Long) {
        viewModelScope.launch {
            locationRepository.deletePlace(id)
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            internal.update { it.copy(actionFeedback = "已移除常用地点") }
        }
    }

    fun saveTripPlan(plan: TripPlan) {
        viewModelScope.launch {
            when (val res = travelCompanionController.saveTripPlan(plan)) {
                is GatewayResult.Success -> {
                    internal.update {
                        it.copy(actionFeedback = "已保存出行计划：${res.data.title.ifBlank { res.data.destCity }}")
                    }
                }
                is GatewayResult.Error -> {
                    internal.update {
                        it.copy(actionFeedback = "出行计划已保存在本机（联网后自动同步）")
                    }
                }
            }
        }
    }

    fun clearTripPlan() {
        viewModelScope.launch {
            travelCompanionController.clearTripPlan()
            internal.update { it.copy(actionFeedback = "已清除当前出行计划") }
        }
    }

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

    fun clearFeedback() {
        internal.update { it.copy(actionFeedback = null) }
    }
}
