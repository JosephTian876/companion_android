package com.companion.space.data.repository.impl

import android.content.Context
import com.companion.space.core.activity.NowPlayingListenerService
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.preferences.GameFeatureGate
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CompanionRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val privacySettingsStore: PrivacySettingsStore,
    private val apiClient: GatewayApiClient,
    private val eventsSocket: CompanionEventsSocket,
    private val hostValidator: IoHostValidator,
    private val networkReconnectMonitor: NetworkReconnectMonitor,
    private val hapticFeedbackEngine: HapticFeedbackEngine,
    private val avatarSyncer: CompanionAvatarSyncer,
    private val okHttpClient: OkHttpClient,
    private val serverCapabilityCache: ServerCapabilityCache,
    private val mapFeatureGate: MapFeatureGate,
    private val gameFeatureGate: GameFeatureGate,
) : CompanionRepository {

    /** Backwards-compatible constructor for unit tests without explicit [GameFeatureGate]. */
    constructor(
        context: Context,
        authRepository: AuthRepository,
        privacySettingsStore: PrivacySettingsStore,
        apiClient: GatewayApiClient,
        eventsSocket: CompanionEventsSocket,
        hostValidator: IoHostValidator,
        networkReconnectMonitor: NetworkReconnectMonitor,
        hapticFeedbackEngine: HapticFeedbackEngine,
        avatarSyncer: CompanionAvatarSyncer,
        okHttpClient: OkHttpClient,
        serverCapabilityCache: ServerCapabilityCache,
        mapFeatureGate: MapFeatureGate,
    ) : this(
        context = context,
        authRepository = authRepository,
        privacySettingsStore = privacySettingsStore,
        apiClient = apiClient,
        eventsSocket = eventsSocket,
        hostValidator = hostValidator,
        networkReconnectMonitor = networkReconnectMonitor,
        hapticFeedbackEngine = hapticFeedbackEngine,
        avatarSyncer = avatarSyncer,
        okHttpClient = okHttpClient,
        serverCapabilityCache = serverCapabilityCache,
        mapFeatureGate = mapFeatureGate,
        gameFeatureGate = GameFeatureGate(privacySettingsStore, serverCapabilityCache),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _presence = MutableStateFlow(
        CompanionPresence(avatarUrl = avatarSyncer.getExistingCachedAvatarPath()),
    )
    override val presence: StateFlow<CompanionPresence> = _presence.asStateFlow()

    private val _gatewayStatus = MutableStateFlow<GatewayStatusData?>(null)
    override val gatewayStatus: StateFlow<GatewayStatusData?> = _gatewayStatus.asStateFlow()

    override val serverCapabilities: StateFlow<ServerCapabilities> =
        serverCapabilityCache.activeCapabilities

    override val serverMapAvailable: StateFlow<Boolean> =
        mapFeatureGate.serverMapAvailable

    override val mapFeatureMode: StateFlow<MapFeatureMode> =
        mapFeatureGate.mapFeatureMode

    override val effectiveMapEnabled: StateFlow<Boolean> =
        mapFeatureGate.effectiveMapEnabled

    override val isMapExperienceEnabled: StateFlow<Boolean>
        get() = effectiveMapEnabled

    override val serverGamesAvailable: StateFlow<Boolean> =
        gameFeatureGate.serverGamesAvailable

    override val gameFeatureMode: StateFlow<GameFeatureMode> =
        gameFeatureGate.gameFeatureMode

    override val effectiveGamesEnabled: StateFlow<Boolean> =
        gameFeatureGate.effectiveGamesEnabled

    override val availableGameCatalog: StateFlow<List<GameDescriptor>> =
        gameFeatureGate.availableGameCatalog

    override val gameProviders: StateFlow<Set<String>> =
        gameFeatureGate.gameProviders

    private val _mapSceneState = MutableStateFlow<MapSceneState?>(null)
    override val mapSceneState: StateFlow<MapSceneState?> = _mapSceneState.asStateFlow()

    private val _mapLiveEvents = MutableSharedFlow<CompanionPushEvent>(extraBufferCapacity = 32)
    override val mapLiveEvents: Flow<CompanionPushEvent> = _mapLiveEvents.asSharedFlow()

    private val _handoffOffer = MutableStateFlow<HandoffOffer?>(null)
    override val handoffOffer: StateFlow<HandoffOffer?> = _handoffOffer.asStateFlow()

    private val _memorySummary = MutableStateFlow<CompanionMemorySummary?>(null)
    override val memorySummary: StateFlow<CompanionMemorySummary?> = _memorySummary.asStateFlow()

    override val nowPlaying: StateFlow<NowPlayingInfo?> = NowPlayingListenerService.nowPlaying

    private var eventCollectorJob: Job? = null
    private var networkCollectorJob: Job? = null
    private var mapRefreshJob: Job? = null

    override suspend fun refreshAll(): GatewayResult<CompanionPresence> {
        var baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) {
            return GatewayResult.Error("尚未配置电脑端连接地址")
        }
        serverCapabilityCache.setActiveServer(baseUrl)

        var statusRes = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchStatus(activeBase, token)
        }
        baseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (statusRes is GatewayResult.Error && statusRes.httpCode == 0) {
            val switched = authRepository.probeAndSwitchHealthyEndpoint()
            if (!switched.isNullOrBlank() && switched != baseUrl) {
                baseUrl = switched
                serverCapabilityCache.setActiveServer(baseUrl)
                eventsSocket.start(
                    baseUrl = baseUrl,
                    onUnauthorizedRecover = ::recoverSessionTokenForSocket,
                    sessionTokenProvider = { authRepository.getActiveSessionToken() },
                )
                statusRes = withAutoAuthRetry(baseUrl) { activeBase, token ->
                    apiClient.fetchStatus(activeBase, token)
                }
            }
        }
        if (statusRes is GatewayResult.Success) {
            _gatewayStatus.value = statusRes.data
            serverCapabilityCache.updateFromStatus(baseUrl, statusRes.data)
        }

        val presenceRes = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchCompanionPresence(
                baseUrl = activeBase,
                sessionToken = token,
                cachedStatus = (statusRes as? GatewayResult.Success)?.data,
            )
        }
        baseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (statusRes !is GatewayResult.Success && presenceRes is GatewayResult.Success) {
            serverCapabilityCache.markMapAvailability(baseUrl, presenceRes.data.mapAvailable)
        }

        // Strict map gate: when `!effectiveMapEnabled` (PURE_COMPANION, or AUTO with serverMapAvailable=false),
        // OR when the server has been probed and explicitly lacks the map extension (even under FULL_MAP),
        // emit ZERO `/map/api/{scene,bootstrap,state}` 404 calls and never forge `presence.mapAvailable=true`!
        val mapEnabledNow = mapFeatureGate.currentEffectiveMapEnabled(baseUrl)
        val serverCaps = serverCapabilityCache.get(baseUrl)
        val serverActuallyHasMap = if (serverCaps.statusProbed) {
            serverCaps.mapAvailable
        } else {
            (presenceRes as? GatewayResult.Success)?.data?.mapAvailable ?: mapEnabledNow
        }
        val canQueryMapBackend = mapEnabledNow && serverActuallyHasMap
        val sceneRes = if (canQueryMapBackend) {
            runCatching {
                withAutoAuthRetry(baseUrl) { activeBase, token ->
                    apiClient.fetchMapScene(activeBase, token)
                }
            }.getOrNull()
        } else {
            _mapSceneState.value = null
            null
        }
        val fetchedScene = (sceneRes as? GatewayResult.Success)?.data
        if (fetchedScene != null) {
            _mapSceneState.value = fetchedScene
        }

        if (presenceRes is GatewayResult.Success) {
            val enriched = enrichPresenceWithMapScene(presenceRes.data, fetchedScene)
            val resolved = normalizePresence(baseUrl, enriched).copy(mapAvailable = canQueryMapBackend)
            _presence.value = resolved
            WidgetStateStore.updateFromPresence(context, resolved)
            scope.launch { runCatching { refreshMemorySummary() } }
            return GatewayResult.Success(resolved)
        }
        if (fetchedScene != null) {
            val fallbackPresence = enrichPresenceWithMapScene(_presence.value, fetchedScene)
            val resolved = normalizePresence(baseUrl, fallbackPresence).copy(mapAvailable = canQueryMapBackend)
            _presence.value = resolved
            WidgetStateStore.updateFromPresence(context, resolved)
            return GatewayResult.Success(resolved)
        }
        return presenceRes
    }

    override suspend fun updateRoleAlias(alias: String): GatewayResult<String> {
        val clean = alias.trim()
        if (clean.isEmpty()) return GatewayResult.Error("称呼不能为空")
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接网关")

        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.updatePersona(activeBase, token, clean)
        }
        if (res is GatewayResult.Success) {
            privacySettingsStore.update { it.copy(customRoleAlias = res.data) }
            val updated = _presence.value.copy(roleName = res.data)
            _presence.value = updated
            WidgetStateStore.updateFromPresence(context, updated)
        }
        return res
    }

    override fun startRealtimePush() {
        networkReconnectMonitor.acquireMonitoring(NetworkReconnectMonitor.OWNER_REALTIME_PUSH_UI)

        if (eventCollectorJob?.isActive != true) {
            eventCollectorJob = scope.launch {
                eventsSocket.events.collect { event ->
                    val baseUrl = authRepository.getGatewayBaseUrl()
                    when (event) {
                        is CompanionPushEvent.PresenceUpdate -> {
                            if (baseUrl.isNotBlank() && !serverCapabilityCache.get(baseUrl).statusProbed) {
                                serverCapabilityCache.markMapAvailability(baseUrl, event.presence.mapAvailable)
                            }
                            val mapEnabledNow = baseUrl.isNotBlank() && mapFeatureGate.currentEffectiveMapEnabled(baseUrl)
                            val serverCaps = if (baseUrl.isNotBlank()) serverCapabilityCache.get(baseUrl) else null
                            val serverHasMap = when {
                                serverCaps != null && serverCaps.statusProbed -> serverCaps.mapAvailable
                                else -> event.presence.mapAvailable
                            }
                            val effectiveMapAvailable = mapEnabledNow && serverHasMap
                            val resolved = normalizePresence(baseUrl, event.presence)
                                .copy(mapAvailable = effectiveMapAvailable)
                            _presence.value = resolved
                            WidgetStateStore.updateFromPresence(context, resolved)
                            WidgetStateStore.updateMapEnabled(context, effectiveMapAvailable)
                        }
                        is CompanionPushEvent.HandoffOfferReceived -> {
                            _handoffOffer.value = event.offer
                            hapticFeedbackEngine.perform(HapticEmotion.GENTLE_ALERT)
                        }
                        is CompanionPushEvent.LocationEnriched -> {
                            _gatewayStatus.value = _gatewayStatus.value?.copy(location = event.snapshot)
                        }
                        is CompanionPushEvent.RoomCoBuildDelta -> {
                            _mapLiveEvents.tryEmit(event)
                            val delta = event.delta
                            if (!delta.actor.equals("user", ignoreCase = true)) {
                                hapticFeedbackEngine.perform(HapticEmotion.COMPANION_REPLY)
                            }
                            val summaryQuote = delta.narration.ifBlank {
                                delta.diffSummary.firstOrNull().orEmpty()
                            }
                            WidgetStateStore.updateFromMapActivity(
                                context = context,
                                roomName = delta.roomName,
                                activityHint = if (summaryQuote.isNotBlank()) "布置房间" else "",
                                shortQuote = summaryQuote,
                            )
                            apiClient.invalidateMapTopologyCache(authRepository.getGatewayBaseUrl())
                            scheduleMapSceneRefresh()
                        }
                        is CompanionPushEvent.RoomProposalCreated -> {
                            _mapLiveEvents.tryEmit(event)
                            val prop = event.proposal
                            if (!prop.actor.equals("user", ignoreCase = true)) {
                                hapticFeedbackEngine.perform(HapticEmotion.GENTLE_ALERT)
                            }
                            val quote = prop.narration.ifBlank { prop.summary }
                            if (quote.isNotBlank()) {
                                WidgetStateStore.updateFromMapActivity(
                                    context = context,
                                    activityHint = "发来房间改造提案",
                                    shortQuote = quote,
                                )
                            }
                            scheduleMapSceneRefresh()
                        }
                        is CompanionPushEvent.RoomProposalDecided -> {
                            _mapLiveEvents.tryEmit(event)
                            if (event.decision.decision.equals("approved", ignoreCase = true) ||
                                event.decision.status.equals("approved", ignoreCase = true)
                            ) {
                                apiClient.invalidateMapTopologyCache(authRepository.getGatewayBaseUrl())
                                scheduleMapSceneRefresh()
                            }
                        }
                        is CompanionPushEvent.IndoorLayoutUpdated -> {
                            _mapLiveEvents.tryEmit(event)
                            apiClient.invalidateMapTopologyCache(authRepository.getGatewayBaseUrl())
                            scheduleMapSceneRefresh()
                        }
                        is CompanionPushEvent.PhotoPinned -> {
                            _mapLiveEvents.tryEmit(event)
                            hapticFeedbackEngine.perform(HapticEmotion.COMPANION_REPLY)
                            val pin = event.pin
                            val quote = pin.caption.ifBlank { pin.title }
                            WidgetStateStore.updateFromMapActivity(
                                context = context,
                                activityHint = "贴了一张新照片",
                                shortQuote = quote,
                            )
                            scheduleMapSceneRefresh()
                        }
                        is CompanionPushEvent.MemoryAdded -> {
                            _mapLiveEvents.tryEmit(event)
                            val mem = event.memory
                            val quote = mem.title.ifBlank { mem.content }
                            WidgetStateStore.updateFromMapActivity(
                                context = context,
                                activityHint = "封存了新记忆胶囊",
                                shortQuote = quote,
                            )
                            scheduleMapSceneRefresh()
                        }
                        is CompanionPushEvent.Hello -> Unit
                    }
                }
            }
        }

        if (networkCollectorJob?.isActive != true) {
            networkCollectorJob = scope.launch {
                networkReconnectMonitor.transitions.collect { transition ->
                    if (transition.isOnline) {
                        val healthy = authRepository.probeAndSwitchHealthyEndpoint()
                        val previousWsUrl = eventsSocket.currentBaseUrlSnapshot()
                        if (!healthy.isNullOrBlank() && !healthy.equals(previousWsUrl, ignoreCase = true)) {
                            eventsSocket.start(
                                baseUrl = healthy,
                                onUnauthorizedRecover = ::recoverSessionTokenForSocket,
                                sessionTokenProvider = { authRepository.getActiveSessionToken() },
                            )
                        } else {
                            // Even when URL didn't change across Wi-Fi <-> 5G / VPN switch, force
                            // an immediate reconnect so stale half-open TCP sockets never hang 25s!
                            eventsSocket.triggerReconnectNow()
                        }
                        refreshAll()
                    }
                }
            }
        }

        scope.launch {
            val baseUrl = authRepository.getGatewayBaseUrl()
            if (baseUrl.isNotBlank()) {
                eventsSocket.start(
                    baseUrl = baseUrl,
                    onUnauthorizedRecover = ::recoverSessionTokenForSocket,
                    sessionTokenProvider = { authRepository.getActiveSessionToken() },
                )
                // Immediately hydrate live status, presence & map scene on foreground start!
                runCatching { refreshAll() }
            }
        }
    }

    private suspend fun recoverSessionTokenForSocket(): String? {
        val repaired = authRepository.refreshOrRecoverSession()
        return (repaired as? GatewayResult.Success)?.data?.sessionToken?.takeIf { it.isNotBlank() }
    }

    override fun stopRealtimePush() {
        eventsSocket.stop()
        // Release ONLY the foreground UI subscription so TravelCompanionCoordinator and
        // LocationShareService keep Tailscale VPN / Wi-Fi <-> 5G transition callbacks live!
        networkReconnectMonitor.releaseMonitoring(NetworkReconnectMonitor.OWNER_REALTIME_PUSH_UI)
        eventCollectorJob?.cancel()
        eventCollectorJob = null
        networkCollectorJob?.cancel()
        networkCollectorJob = null
        mapRefreshJob?.cancel()
        mapRefreshJob = null
    }

    /**
     * Coalesces back-to-back map/co-build socket pushes (e.g. `room_cobuild_delta` +
     * `indoor_layout_updated`) into one clean `/map/api/scene` + `/bootstrap` + `/state` sync
     * and Glance widget refresh.
     */
    private fun scheduleMapSceneRefresh() {
        if (!effectiveMapEnabled.value) return
        mapRefreshJob?.cancel()
        mapRefreshJob = scope.launch {
            delay(MAP_EVENT_REFRESH_DEBOUNCE_MS)
            if (mapFeatureGate.currentEffectiveMapEnabled()) {
                runCatching { fetchMapScene() }
            }
        }
    }

    companion object {
        private const val MAP_EVENT_REFRESH_DEBOUNCE_MS = 180L
    }

    override suspend fun refreshMemorySummary(): GatewayResult<CompanionMemorySummary?> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Success(null)
        if (!serverCapabilityCache.get(baseUrl).memorySummarySupported) {
            _memorySummary.value = null
            return GatewayResult.Success(null)
        }
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchMemorySummary(activeBase, token)
        }
        if (res is GatewayResult.Success) {
            _memorySummary.value = res.data
        }
        return res
    }

    override fun dismissHandoff() {
        _handoffOffer.value = null
    }

    override suspend fun fetchMapScene(): GatewayResult<MapSceneState> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接网关")
        if (!mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) {
            _mapSceneState.value = null
            return GatewayResult.Error("当前为纯陪伴模式，已跳过地图同步", errorCode = "map_disabled")
        }
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchMapScene(activeBase, token)
        }
        if (res is GatewayResult.Success) {
            _mapSceneState.value = res.data
            val enriched = enrichPresenceWithMapScene(_presence.value, res.data)
            if (enriched != _presence.value) {
                _presence.value = enriched
                WidgetStateStore.updateFromPresence(context, enriched)
            }
        }
        return res
    }

    override suspend fun refreshWidgetDualCitySnapshot(): Boolean {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return false
        if (!mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) return false
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchMapScene(activeBase, token, lite = true)
        }
        if (res is GatewayResult.Success) {
            val enriched = enrichPresenceWithMapScene(_presence.value, res.data)
            _presence.value = enriched
            WidgetStateStore.updateFromPresence(context, enriched)
            return true
        }
        return false
    }

    override suspend fun sendSceneChat(message: String): GatewayResult<String> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接网关")
        if (!mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) {
            return GatewayResult.Error("当前为纯陪伴模式，场景对话未开启", errorCode = "map_disabled")
        }
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.sendMapSceneChat(activeBase, token, message)
        }
        if (res is GatewayResult.Success) {
            hapticFeedbackEngine.perform(HapticEmotion.COMPANION_REPLY)
        }
        return res
    }

    override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> =
        triggerSceneAction(action, roomId = null, placeId = null)

    override suspend fun triggerSceneAction(
        action: String,
        roomId: String?,
        placeId: String?,
    ): GatewayResult<MapSceneState> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接网关")
        if (!mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) {
            return GatewayResult.Error("当前为纯陪伴模式，地图互动未开启", errorCode = "map_disabled")
        }
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.triggerMapPresenceAction(activeBase, token, action, roomId = roomId, placeId = placeId)
        }
        if (res is GatewayResult.Success) {
            val prev = _mapSceneState.value
            val merged = if (prev != null) {
                res.data.copy(
                    indoorSpaces = res.data.indoorSpaces.ifEmpty { prev.indoorSpaces },
                    backdropImageUrl = res.data.backdropImageUrl.ifBlank { prev.backdropImageUrl },
                    worldMapImageUrl = res.data.worldMapImageUrl.ifBlank { prev.worldMapImageUrl },
                    virtualNodes = res.data.virtualNodes.ifEmpty { prev.virtualNodes },
                    virtualRoutes = res.data.virtualRoutes.ifEmpty { prev.virtualRoutes },
                )
            } else {
                res.data
            }
            _mapSceneState.value = merged
            val resolved = enrichPresenceWithMapScene(_presence.value, merged)
            if (resolved != _presence.value) {
                _presence.value = resolved
                WidgetStateStore.updateFromPresence(context, resolved)
            }
            return GatewayResult.Success(merged)
        }
        return res
    }

    private fun enrichPresenceWithMapScene(
        raw: CompanionPresence,
        scene: MapSceneState?,
    ): CompanionPresence {
        if (scene == null) return raw
        val resolvedWeather = raw.weather.copy(
            label = raw.weather.label.ifBlank { scene.weatherLabel },
            temperatureC = raw.weather.temperatureC ?: scene.weatherTempC,
            weatherCode = raw.weather.weatherCode ?: scene.weatherCode,
            adverseLevel = raw.weather.adverseLevel ?: scene.weatherAdverseLevel,
        )
        val resolvedWorldMode = raw.worldMode.ifBlank { scene.worldMode }
        return raw.copy(
            localCity = raw.localCity.ifBlank { scene.city },
            companionCoords = raw.companionCoords ?: scene.companionCoords,
            distanceKm = raw.distanceKm ?: scene.distanceKm,
            weather = resolvedWeather,
            room = scene.roomName.ifBlank { raw.room },
            placeName = scene.placeName.ifBlank { raw.placeName },
            worldMode = resolvedWorldMode,
            worldName = raw.worldName.ifBlank { scene.worldName },
            shortQuote = raw.shortQuote.ifBlank { scene.narrative },
            localTimeDisplay = raw.localTimeDisplay.ifBlank { scene.timeLabel },
            moodLabel = raw.moodLabel.ifBlank { scene.characterMood },
            mapAvailable = true,
        )
    }

    override suspend fun buildAuthenticatedMapUrl(): String? =
        buildAuthenticatedMapUrl(isDarkTheme = false)

    override suspend fun buildAuthenticatedMapUrl(isDarkTheme: Boolean): String? {
        val baseUrl = authRepository.getGatewayBaseUrl().trimEnd('/')
        if (baseUrl.isBlank()) return null
        // Confirm an active session exists, but NEVER embed the raw session token in URL query strings!
        authRepository.getActiveSessionToken()?.takeIf { it.isNotBlank() } ?: return null
        val candidate = SafeWebViewProxyHelper.buildEmbeddedMapUrl(
            baseUrl = baseUrl,
            isDarkTheme = isDarkTheme,
        )
        return hostValidator.validateUrl(candidate).getOrNull()
    }

    override suspend fun primeMapSessionCookies(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val baseUrl = authRepository.getGatewayBaseUrl().trimEnd('/')
        if (baseUrl.isBlank()) return@withContext emptyList()
        if (!mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) return@withContext emptyList()
        var token = authRepository.getActiveSessionToken()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return@withContext emptyList()

        suspend fun executeCookieProbe(activeToken: String): Pair<Int, List<String>> {
            val probeUrl = SafeWebViewProxyHelper.normalizeMapProxyUrl("$baseUrl/map/")
            if (hostValidator.validateUrl(probeUrl).isFailure) return 0 to emptyList()
            val headReq = Request.Builder()
                .url(probeUrl)
                .header("Authorization", "Bearer $activeToken")
                .header("X-Companion-Mobile-Token", activeToken)
                .head()
                .build()
            return runCatching {
                okHttpClient.newCall(headReq).execute().use { resp ->
                    if (resp.code == 405) {
                        val fallbackReq = Request.Builder()
                            .url("$baseUrl/map/health")
                            .header("Authorization", "Bearer $activeToken")
                            .header("X-Companion-Mobile-Token", activeToken)
                            .get()
                            .build()
                        okHttpClient.newCall(fallbackReq).execute().use { fb ->
                            fb.code to fb.headers("Set-Cookie")
                        }
                    } else {
                        resp.code to resp.headers("Set-Cookie")
                    }
                }
            }.getOrDefault(0 to emptyList())
        }

        var (httpCode, receivedCookies) = executeCookieProbe(token)
        // F-08 self-heal: on HTTP 401 (e.g. server restarted / session rotated), repair session ONCE and retry!
        if (httpCode == 401) {
            val repaired = runCatching { authRepository.refreshOrRecoverSession(failedSessionToken = token) }.getOrNull()
            val refreshedToken = (repaired as? GatewayResult.Success)?.data?.sessionToken?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: runCatching { authRepository.getActiveSessionToken() }.getOrNull()?.trim()
            val latestBaseUrl = authRepository.getGatewayBaseUrl().trimEnd('/').ifBlank { baseUrl }
            if (!refreshedToken.isNullOrBlank()) {
                token = refreshedToken
                val retry = if (latestBaseUrl != baseUrl) {
                    val retryProbeUrl = SafeWebViewProxyHelper.normalizeMapProxyUrl("$latestBaseUrl/map/")
                    if (hostValidator.validateUrl(retryProbeUrl).isFailure) {
                        0 to emptyList()
                    } else {
                        val retryReq = Request.Builder()
                            .url(retryProbeUrl)
                            .header("Authorization", "Bearer $token")
                            .header("X-Companion-Mobile-Token", token)
                            .head()
                            .build()
                        runCatching {
                            okHttpClient.newCall(retryReq).execute().use { it.code to it.headers("Set-Cookie") }
                        }.getOrDefault(0 to emptyList())
                    }
                } else {
                    executeCookieProbe(token)
                }
                httpCode = retry.first
                receivedCookies = retry.second
            }
        }

        val result = mutableListOf<Pair<String, String>>()
        receivedCookies.forEach { cookieHeader ->
            if (cookieHeader.isNotBlank()) {
                result += baseUrl to cookieHeader
            }
        }
        if (result.isEmpty() && httpCode != 401) {
            val encodedTok = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
            val secureFlag = if (baseUrl.startsWith("https://", ignoreCase = true)) "; Secure" else ""
            result += "$baseUrl/map/" to "mc_map_sid=$encodedTok; Path=/map; SameSite=Lax$secureFlag"
        }
        result
    }

    override suspend fun validateRoomUrlOnIo(url: String): Result<String> =
        hostValidator.validateUrl(url)

    private suspend fun normalizePresence(baseUrl: String, raw: CompanionPresence): CompanionPresence {
        val settings = privacySettingsStore.currentSettings()
        val token = runCatching { authRepository.getActiveSessionToken() }.getOrNull()
        val syncedAvatar = runCatching {
            avatarSyncer.syncAndCacheAvatar(
                baseUrl = baseUrl,
                bearerToken = token,
                rawAvatarUrl = raw.avatarUrl,
            )
        }.getOrElse {
            CompanionAvatarSyncer.resolveAvatarUrl(baseUrl, raw.avatarUrl)
                .ifBlank { avatarSyncer.getExistingCachedAvatarPath() }
        }
        val resolvedRole = raw.roleName.ifBlank {
            settings.customRoleAlias.ifBlank { "伙伴" }
        }
        return raw.copy(
            roleName = resolvedRole,
            avatarUrl = syncedAvatar,
        )
    }

    private suspend fun <T> withAutoAuthRetry(
        baseUrl: String,
        call: suspend (activeBaseUrl: String, token: String) -> GatewayResult<T>,
    ): GatewayResult<T> {
        val token = authRepository.getActiveSessionToken()
            ?: return GatewayResult.Error("尚未登录网关，请先配对", httpCode = 401)
        val first = call(baseUrl, token)
        if (first is GatewayResult.Error && first.httpCode == 401) {
            val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = token)
            if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                val latestBaseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
                return call(latestBaseUrl, refreshed.data.sessionToken)
            }
        }
        return first
    }
}
