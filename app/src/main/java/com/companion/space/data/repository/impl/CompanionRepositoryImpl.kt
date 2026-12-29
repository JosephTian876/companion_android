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
import com.companion.space.core.model.SceneAction
import com.companion.space.core.model.SceneReply
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.network.AvatarSyncState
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
import com.companion.space.data.repository.executeWithAutoAuthRetry
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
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
import okhttp3.Cookie
import okhttp3.OkHttpClient
import okhttp3.Request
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

    private val _presence = MutableStateFlow(CompanionPresence())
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

    override val gameCompanionCepActions: StateFlow<Set<String>> =
        gameFeatureGate.gameCompanionCepActions

    override val dailyChatGamesSupported: StateFlow<Boolean> =
        gameFeatureGate.dailyChatGamesSupported

    override val extensionsProbed: StateFlow<Boolean> =
        gameFeatureGate.extensionsProbed

    private val _mapSceneState = MutableStateFlow<MapSceneState?>(null)
    override val mapSceneState: StateFlow<MapSceneState?> = _mapSceneState.asStateFlow()

    private val _mapLiveEvents = MutableSharedFlow<CompanionPushEvent>(extraBufferCapacity = 32)
    override val mapLiveEvents: Flow<CompanionPushEvent> = _mapLiveEvents.asSharedFlow()

    private val _gameCompanionLiveEvents = MutableSharedFlow<CompanionPushEvent.GameCompanionEvent>(extraBufferCapacity = 32)
    override val gameCompanionLiveEvents: Flow<CompanionPushEvent.GameCompanionEvent> = _gameCompanionLiveEvents.asSharedFlow()

    private val _handoffOffer = MutableStateFlow<HandoffOffer?>(null)
    override val handoffOffer: StateFlow<HandoffOffer?> = _handoffOffer.asStateFlow()

    private val _memorySummary = MutableStateFlow<CompanionMemorySummary?>(null)
    override val memorySummary: StateFlow<CompanionMemorySummary?> = _memorySummary.asStateFlow()

    private val _serverClockSkewSeconds = MutableStateFlow<Long?>(null)
    override val serverClockSkewSeconds: StateFlow<Long?> = _serverClockSkewSeconds.asStateFlow()

    override val nowPlaying: StateFlow<NowPlayingInfo?> = NowPlayingListenerService.nowPlaying

    override val avatarSyncState: StateFlow<AvatarSyncState> = avatarSyncer.syncState

    private val foreground = MutableStateFlow(false)
    private var mapRefreshJob: Job? = null

    init {
        scope.launch {
            var activePairing: String? = null
            combine(authRepository.authState, foreground) { auth, visible ->
                (if (auth.hasSession) auth.pairingId else null) to visible
            }.distinctUntilChanged().collectLatest { (pairing, visible) ->
                if (pairing != activePairing) {
                    activePairing = pairing
                    avatarSyncer.bindPairing(pairing)
                    _presence.value = CompanionPresence(avatarUrl = avatarSyncer.getExistingCachedAvatarPath(pairing))
                    _gatewayStatus.value = null
                    _memorySummary.value = null
                    _serverClockSkewSeconds.value = null
                    _handoffOffer.value = null
                    _mapSceneState.value = null
                    WidgetStateStore.bindPairing(context, pairing)
                }
                if (pairing != null && visible) {
                    try {
                        runRealtimePush(pairing)
                    } finally {
                        eventsSocket.stop()
                        mapRefreshJob?.cancel()
                        networkReconnectMonitor.releaseMonitoring(NetworkReconnectMonitor.OWNER_REALTIME_PUSH_UI)
                    }
                }
            }
        }
    }

    private fun pairingChanged(pairing: String) = authRepository.authState.value.pairingId != pairing
    private fun stalePairing() = GatewayResult.Error("配对已变更，请重新确认", errorCode = "pairing_changed")

    override suspend fun refreshAll(): GatewayResult<CompanionPresence> {
        var baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) {
            return GatewayResult.Error("尚未配置电脑端连接地址")
        }
        val pairing = authRepository.authState.value.pairingId
        val statusRes = authRepository.executeWithAutoAuthRetry(allowEndpointFailover = true) { url, token ->
            apiClient.fetchStatus(url, token)
        }
        baseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (pairingChanged(pairing)) return stalePairing()
        if (statusRes is GatewayResult.Success) {
            if (!authRepository.confirmStatus(pairing, statusRes.data)) return stalePairing()
            serverCapabilityCache.updateFromStatus(baseUrl, statusRes.data)
            _gatewayStatus.value = statusRes.data
            // Dual-probe discovery: if `/status` did not inline `extensions`, probe `GET /extensions`
            // so App accurately discovers all 13 chat-interactive CEP actions without fake 404 fallbacks.
            if (statusRes.data.extensions == null) {
                val extRes = runCatchingNonCancellation {
                    withAutoAuthRetry(baseUrl) { activeBase, token ->
                        apiClient.fetchExtensions(activeBase, token)
                    }
                }.getOrNull()
                if (!pairingChanged(pairing) && extRes is GatewayResult.Success) {
                    serverCapabilityCache.updateFromExtensions(
                        authRepository.getGatewayBaseUrl().ifBlank { baseUrl },
                        extRes.data,
                    )
                }
            }
        }

        val presenceRes = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchCompanionPresence(
                baseUrl = activeBase,
                sessionToken = token,
                cachedStatus = (statusRes as? GatewayResult.Success)?.data,
            )
        }
        baseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (pairingChanged(pairing)) return stalePairing()
        if (statusRes !is GatewayResult.Success && presenceRes is GatewayResult.Success &&
            !serverCapabilityCache.get(baseUrl).statusProbed
        ) {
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
            runCatchingNonCancellation {
                withAutoAuthRetry(baseUrl) { activeBase, token ->
                    apiClient.fetchMapScene(activeBase, token)
                }
            }.getOrNull()
        } else {
            _mapSceneState.value = null
            null
        }
        if (pairingChanged(pairing)) return stalePairing()
        val fetchedScene = (sceneRes as? GatewayResult.Success)?.data
        if (fetchedScene != null) {
            _mapSceneState.value = mergePreservingLivingSignals(_mapSceneState.value, fetchedScene)
        }
        if (canQueryMapBackend) {
            if (fetchedScene == null || fetchedScene.stepFogProgress == null || fetchedScene.dualCityResonance == null) {
                scope.launch { runCatchingNonCancellation { refreshMapWindowSnapshot() } }
            }
            scope.launch { runCatchingNonCancellation { refreshPostcardWidgetSnapshot() } }
        }

        if (presenceRes is GatewayResult.Success) {
            val enriched = enrichPresenceWithMapScene(presenceRes.data, fetchedScene ?: _mapSceneState.value)
            val resolved = normalizePresence(baseUrl, enriched).copy(mapAvailable = canQueryMapBackend)
            if (pairingChanged(pairing)) return stalePairing()
            _presence.value = resolved
            WidgetStateStore.updateFromPresence(context, resolved)
            scope.launch { runCatchingNonCancellation { refreshMemorySummary() } }
            return GatewayResult.Success(resolved)
        }
        if (fetchedScene != null) {
            val fallbackPresence = enrichPresenceWithMapScene(_presence.value, fetchedScene)
            val resolved = normalizePresence(baseUrl, fallbackPresence).copy(mapAvailable = canQueryMapBackend)
            if (pairingChanged(pairing)) return stalePairing()
            _presence.value = resolved
            WidgetStateStore.updateFromPresence(context, resolved)
            return GatewayResult.Success(resolved)
        }
        return presenceRes
    }

    override suspend fun updateRoleAlias(alias: String): GatewayResult<String> {
        val clean = alias.trim()
        if (clean.codePointCount(0, clean.length) > 12 || clean.any { it.isISOControl() }) {
            return GatewayResult.Error("称呼最多 12 个字符，请勿换行")
        }
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接网关")

        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.updatePersona(activeBase, token, clean)
        }
        if (res is GatewayResult.Success) {
            val updated = _presence.value.copy(roleName = res.data.ifBlank { "伙伴" })
            _presence.value = updated
            WidgetStateStore.updateFromPresence(context, updated)
        }
        return res
    }

    override fun startRealtimePush() {
        foreground.value = true
    }

    override fun stopRealtimePush() {
        foreground.value = false
    }

    private suspend fun runRealtimePush(pairing: String): Unit = coroutineScope {
        networkReconnectMonitor.acquireMonitoring(NetworkReconnectMonitor.OWNER_REALTIME_PUSH_UI)
        launch {
            val seenChanges = linkedSetOf<String>()
            var revision: Long? = null
            var connectedOnce = false
            eventsSocket.events.collect { event ->
                val baseUrl = authRepository.getGatewayBaseUrl()
                if (pairingChanged(pairing)) return@collect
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
                        val resolved = normalizePresence(baseUrl, enrichPresenceWithMapScene(event.presence, _mapSceneState.value))
                            .copy(mapAvailable = effectiveMapAvailable)
                        if (pairingChanged(pairing)) return@collect
                        _presence.value = resolved
                        _mapLiveEvents.tryEmit(CompanionPushEvent.PresenceUpdate(resolved))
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
                    is CompanionPushEvent.MapChanged -> {
                        val scene = _mapSceneState.value
                        if (event.scope == "group" || (!scene?.roleId.isNullOrBlank() && event.roleId != scene?.roleId)) return@collect
                        if (!seenChanges.add(event.eventId)) return@collect
                        if (seenChanges.size > 64) seenChanges.remove(seenChanges.first())
                        _mapLiveEvents.tryEmit(event)
                        val gap = revision?.let { event.revision != it + 1 } ?: true
                        revision = event.revision
                        if (gap || event.kind in setOf("world", "layout") || scene?.worldId != event.worldId) {
                            apiClient.invalidateMapTopologyCache(baseUrl)
                        }
                        scheduleMapSceneRefresh()
                    }
                    is CompanionPushEvent.SceneUpdate -> {
                        _mapLiveEvents.tryEmit(event)
                        scheduleMapSceneRefresh()
                    }
                    is CompanionPushEvent.UiPrefsUpdated -> {
                        _mapLiveEvents.tryEmit(event)
                    }
                    is CompanionPushEvent.GameCompanionEvent -> {
                        _gameCompanionLiveEvents.tryEmit(event)
                    }
                    is CompanionPushEvent.Hello -> {
                        if (event.serverTime > 1_500_000_000.0) {
                            _serverClockSkewSeconds.value = (System.currentTimeMillis() / 1000L) - event.serverTime.toLong()
                        }
                        if (connectedOnce) scheduleMapSceneRefresh()
                        connectedOnce = true
                    }
                }
            }
        }
        launch {
            networkReconnectMonitor.transitions.collectLatest { transition ->
                if (transition.isOnline && !pairingChanged(pairing)) {
                    val healthy = authRepository.probeAndSwitchHealthyEndpoint()
                    if (pairingChanged(pairing)) return@collectLatest
                    if (healthy != null && healthy != eventsSocket.currentBaseUrlSnapshot()) {
                        startSocket(healthy, pairing)
                    } else {
                        eventsSocket.triggerReconnectNow()
                    }
                    refreshAll()
                }
            }
        }
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isNotBlank() && !pairingChanged(pairing)) {
            startSocket(baseUrl, pairing)
            refreshAll()
        }
        awaitCancellation()
    }

    private fun startSocket(url: String, pairing: String) {
        eventsSocket.start(
            baseUrl = url,
            observeNetwork = false,
            isSessionPaired = {
                authRepository.authState.value.hasSession && !pairingChanged(pairing)
            },
            onUnauthorizedRecover = { failedToken ->
                val repaired = authRepository.refreshOrRecoverSession(failedToken)
                val currentUrl = authRepository.getGatewayBaseUrl()
                if (!pairingChanged(pairing) && currentUrl != url) {
                    startSocket(currentUrl, pairing)
                    null
                } else {
                    (repaired as? GatewayResult.Success)?.data?.sessionToken?.takeUnless { pairingChanged(pairing) }
                }
            },
            sessionTokenProvider = {
                authRepository.getActiveSessionToken()?.takeUnless { pairingChanged(pairing) }
            },
        )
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
                runCatching { refreshMapWindowSnapshot() }
                runCatching { refreshPostcardWidgetSnapshot() }
            }
        }
    }

    companion object {
        private const val MAP_EVENT_REFRESH_DEBOUNCE_MS = 180L

        /**
         * Pure single-source-of-truth merger aligning companion presence (city, coordinates,
         * weather, distance, landmark, room, local time) with real-time [MapSceneState] so
         * cross-city travel & commuting never mix hometown weather/coords/room with destination city.
         */
        internal fun mergePresenceWithMapScene(
            raw: CompanionPresence,
            scene: MapSceneState?,
        ): CompanionPresence {
            if (scene == null) return raw
            val sceneHasLocation = scene.isCommuting ||
                scene.city.isNotBlank() ||
                scene.companionCoords != null
            val cityChanged = scene.city.isNotBlank() &&
                raw.localCity.isNotBlank() &&
                !scene.city.trim().equals(raw.localCity.trim(), ignoreCase = true)
            val sceneHasWeather = scene.weatherLabel.isNotBlank() ||
                scene.weatherTempC != null ||
                scene.weatherCode != null
            val resolvedWeather = if (sceneHasLocation && (sceneHasWeather || cityChanged || scene.isCommuting)) {
                raw.weather.copy(
                    label = scene.weatherLabel.ifBlank { if (cityChanged || scene.isCommuting) "" else raw.weather.label },
                    temperatureC = scene.weatherTempC ?: if (cityChanged || scene.isCommuting) null else raw.weather.temperatureC,
                    weatherCode = scene.weatherCode ?: if (cityChanged || scene.isCommuting) null else raw.weather.weatherCode,
                    adverseLevel = scene.weatherAdverseLevel ?: if (cityChanged || scene.isCommuting) null else raw.weather.adverseLevel,
                )
            } else {
                raw.weather.copy(
                    label = raw.weather.label.ifBlank { scene.weatherLabel },
                    temperatureC = raw.weather.temperatureC ?: scene.weatherTempC,
                    weatherCode = raw.weather.weatherCode ?: scene.weatherCode,
                    adverseLevel = raw.weather.adverseLevel ?: scene.weatherAdverseLevel,
                )
            }
            val resolvedCity = if (sceneHasLocation) scene.city.ifBlank { raw.localCity } else raw.localCity.ifBlank { scene.city }
            val resolvedCoords = if (sceneHasLocation) {
                scene.companionCoords ?: if (cityChanged) null else raw.companionCoords
            } else {
                raw.companionCoords ?: scene.companionCoords
            }
            val resolvedDistance = if (sceneHasLocation) {
                scene.distanceKm ?: if (cityChanged) null else raw.distanceKm
            } else {
                raw.distanceKm ?: scene.distanceKm
            }
            val resolvedRoom = if ((scene.isCommuting || cityChanged) && scene.roomName.isBlank()) {
                ""
            } else {
                scene.roomName.ifBlank { raw.room }
            }
            val resolvedPlace = if ((scene.isCommuting || cityChanged) && scene.placeName.isBlank()) {
                ""
            } else {
                scene.placeName.ifBlank { raw.placeName }
            }
            val resolvedLocalTime = if (sceneHasLocation && scene.timeLabel.isNotBlank()) {
                scene.timeLabel
            } else {
                raw.localTimeDisplay.ifBlank { scene.timeLabel }
            }
            val resolvedWorldMode = scene.worldMode.ifBlank { raw.worldMode }
            return raw.copy(
                localCity = resolvedCity,
                companionCoords = resolvedCoords,
                distanceKm = resolvedDistance,
                weather = resolvedWeather,
                room = resolvedRoom,
                placeName = resolvedPlace,
                worldMode = resolvedWorldMode,
                worldName = scene.worldName.ifBlank { raw.worldName },
                shortQuote = raw.shortQuote.ifBlank { scene.narrative },
                localTimeDisplay = resolvedLocalTime,
                moodLabel = raw.moodLabel.ifBlank { scene.characterMood },
                userCity = raw.userCity.ifBlank { scene.userCity },
                mapAvailable = true,
            )
        }
    }

    override suspend fun refreshMemorySummary(): GatewayResult<CompanionMemorySummary?> {
        val pairing = authRepository.authState.value.pairingId
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank() || pairingChanged(pairing) || !serverCapabilityCache.get(baseUrl).memorySummarySupported) {
            _memorySummary.value = null
            return GatewayResult.Success(null)
        }
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchMemorySummary(activeBase, token)
        }
        if (pairingChanged(pairing)) return stalePairing()
        _memorySummary.value = (res as? GatewayResult.Success)?.data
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
            val mergedScene = mergePreservingLivingSignals(_mapSceneState.value, res.data)
            _mapSceneState.value = mergedScene
            val enriched = enrichPresenceWithMapScene(_presence.value, mergedScene)
            if (enriched != _presence.value) {
                _presence.value = enriched
                WidgetStateStore.updateFromPresence(context, enriched)
            }
            if (mergedScene.stepFogProgress == null || mergedScene.dualCityResonance == null) {
                scope.launch { runCatching { refreshMapWindowSnapshot() } }
            }
        }
        return res
    }

    override suspend fun refreshMapWindowSnapshot(): Boolean {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return false
        if (!canQueryMapBackendNow(baseUrl)) return false
        val pairing = authRepository.authState.value.pairingId
        val winRes = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchMapWindowNow(activeBase, token)
        }
        if (pairingChanged(pairing)) return false
        val win = (winRes as? GatewayResult.Success)?.data ?: return false
        var effectiveStepFog = win.stepFogProgress
        if (effectiveStepFog == null || effectiveStepFog.milestones.size <= com.companion.space.core.model.TourFogProgressCalculator.DEFAULT_MILESTONES.size) {
            val fogRes = runCatching {
                withAutoAuthRetry(baseUrl) { activeBase, token ->
                    apiClient.fetchMapStepsFogProgress(activeBase, token)
                }
            }.getOrNull()
            val fullFog = (fogRes as? GatewayResult.Success)?.data
            if (fullFog != null) {
                effectiveStepFog = fullFog
            }
        }
        if (pairingChanged(pairing)) return false
        val baseScene = _mapSceneState.value ?: win.scene ?: MapSceneState()
        val updatedScene = baseScene.copy(
            storyArc = win.storyArc ?: baseScene.storyArc,
            stepFogProgress = effectiveStepFog ?: baseScene.stepFogProgress,
            tourFogMilestones = effectiveStepFog?.milestones?.takeIf { it.isNotEmpty() } ?: baseScene.tourFogMilestones,
            dualCityResonance = win.resonanceBadge ?: baseScene.dualCityResonance,
            porchLightOn = win.porchLightOn || baseScene.porchLightOn,
            recentPostcards = win.recentPostcards.ifEmpty { baseScene.recentPostcards },
            unclaimedFootprintCount = if (win.unclaimedLegacyCount > 0) win.unclaimedLegacyCount else baseScene.unclaimedFootprintCount,
            userCity = win.userCity.ifBlank { baseScene.userCity },
            userWeatherTempC = win.userWeatherTempC ?: baseScene.userWeatherTempC,
            userWeatherCode = win.userWeatherCode ?: baseScene.userWeatherCode,
            userWeatherLabel = win.userWeatherLabel.ifBlank { baseScene.userWeatherLabel },
        )
        _mapSceneState.value = updatedScene
        return true
    }

    override suspend fun refreshPostcardWidgetSnapshot(): Boolean {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return false
        if (!canQueryMapBackendNow(baseUrl)) return false
        val pairing = authRepository.authState.value.pairingId
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchMapPostcardsWidget(activeBase, token)
        }
        if (pairingChanged(pairing)) return false
        val payload = (res as? GatewayResult.Success)?.data ?: return false
        val featured = payload.featuredCard
        val caption = featured?.caption?.takeIf { it.isNotBlank() } ?: payload.headline
        val city = payload.city.ifBlank { featured?.city.orEmpty() }
        val weather = payload.weatherLabel.ifBlank { featured?.weatherLabel.orEmpty() }
        val place = payload.placeName.ifBlank { featured?.locationLabel.orEmpty() }
        val pinId = featured?.pinId?.takeIf { it.isNotBlank() } ?: featured?.id.orEmpty()
        val imageUrl = featured?.imageUrl.orEmpty().trim()
        val hasContent = caption.isNotBlank() || city.isNotBlank() || weather.isNotBlank() ||
            place.isNotBlank() || pinId.isNotBlank() || imageUrl.isNotBlank() || payload.porchLightOn
        if (!hasContent) return false

        val cachedThumbPath = resolveOrCachePostcardThumb(
            activeBaseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl },
            imageUrl = imageUrl,
        )
        if (pairingChanged(pairing)) return false
        WidgetStateStore.updateLatestPostcard(
            context = context,
            caption = caption,
            city = city,
            pinId = pinId,
            weatherLabel = weather,
            placeName = place,
            porchLightOn = payload.porchLightOn,
            cachedImageLocalPath = cachedThumbPath,
            imageUrl = imageUrl.takeIf { it.isNotBlank() },
        )
        return true
    }

    private suspend fun resolveOrCachePostcardThumb(
        activeBaseUrl: String,
        imageUrl: String,
    ): String? {
        if (imageUrl.isBlank()) return null
        val existing = WidgetStateStore.readSnapshot(context)
        if (existing.latestPostcardImageUrl == imageUrl &&
            existing.latestPostcardImageLocalPath.isNotBlank() &&
            java.io.File(existing.latestPostcardImageLocalPath).let { it.exists() && it.length() > 64L }
        ) {
            return existing.latestPostcardImageLocalPath
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                val trustedOrigin = com.companion.space.ui.components.SafeWebViewOriginGuard.extractOrigin(activeBaseUrl)
                val sameOrigin = com.companion.space.ui.components.SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, imageUrl)
                if (!sameOrigin && hostValidator.validateUrl(imageUrl).isFailure) return@runCatching null
                val reqBuilder = Request.Builder().url(imageUrl).get()
                if (sameOrigin) {
                    val token = authRepository.getActiveSessionToken()?.trim().orEmpty()
                    if (token.isNotEmpty()) {
                        reqBuilder.header("Authorization", "Bearer $token")
                        reqBuilder.header("X-Companion-Mobile-Token", token)
                    }
                    if (trustedOrigin != null) {
                        reqBuilder.tag(
                            com.companion.space.core.security.TrustedAuthOriginTag::class.java,
                            com.companion.space.core.security.TrustedAuthOriginTag(trustedOrigin),
                        )
                    }
                }
                okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body ?: return@runCatching null
                    val contentLength = body.contentLength()
                    if (contentLength > 4L * 1024L * 1024L) return@runCatching null
                    val bytes = body.bytes()
                    if (bytes.size > 4 * 1024 * 1024) return@runCatching null
                    WidgetStateStore.prepareWidgetPostcardImageCache(context, bytes).takeIf { it.isNotBlank() }
                }
            }.getOrNull()
        }
    }

    private suspend fun canQueryMapBackendNow(baseUrl: String): Boolean {
        if (!mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) return false
        val serverCaps = serverCapabilityCache.get(baseUrl)
        return if (serverCaps.statusProbed) serverCaps.mapAvailable else true
    }

    private fun mergePreservingLivingSignals(
        previous: MapSceneState?,
        incoming: MapSceneState,
    ): MapSceneState {
        if (previous == null) return incoming
        val sameScope = (previous.worldId.isBlank() || incoming.worldId.isBlank() || previous.worldId == incoming.worldId) &&
            (previous.roleId.isBlank() || incoming.roleId.isBlank() || previous.roleId == incoming.roleId)
        if (!sameScope) return incoming
        return incoming.copy(
            stepFogProgress = incoming.stepFogProgress ?: previous.stepFogProgress,
            tourFogMilestones = incoming.tourFogMilestones.ifEmpty { previous.tourFogMilestones },
            dualCityResonance = incoming.dualCityResonance ?: previous.dualCityResonance,
            porchLightOn = incoming.porchLightOn || previous.porchLightOn,
            recentPostcards = incoming.recentPostcards.ifEmpty { previous.recentPostcards },
            userCity = incoming.userCity.ifBlank { previous.userCity },
            userWeatherTempC = incoming.userWeatherTempC ?: previous.userWeatherTempC,
            userWeatherCode = incoming.userWeatherCode ?: previous.userWeatherCode,
            userWeatherLabel = incoming.userWeatherLabel.ifBlank { previous.userWeatherLabel },
        )
    }

    override suspend fun refreshWidgetDualCitySnapshot(): Boolean {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return false
        if (!canQueryMapBackendNow(baseUrl)) return false
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchMapScene(activeBase, token, lite = true)
        }
        val postcardUpdated = runCatching { refreshPostcardWidgetSnapshot() }.getOrDefault(false)
        if (res is GatewayResult.Success) {
            val enriched = enrichPresenceWithMapScene(_presence.value, res.data)
            _presence.value = enriched
            WidgetStateStore.updateFromPresence(context, enriched)
            return true
        }
        return postcardUpdated
    }

    override suspend fun sendSceneChat(message: String): GatewayResult<String> =
        when (val result = sendSceneMessage(message)) {
            is GatewayResult.Success -> GatewayResult.Success(result.data.text)
            is GatewayResult.Error -> result
        }

    override suspend fun sendSceneMessage(message: String): GatewayResult<SceneReply> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank() || !mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) {
            return GatewayResult.Error("地图轻聊尚未连接")
        }
        val scene = _mapSceneState.value
        val requestId = java.util.UUID.randomUUID().toString()
        val result = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.sendMapSceneChat(activeBase, token, message, scene, requestId)
        }
        if (scene?.worldId != _mapSceneState.value?.worldId || scene?.roleId != _mapSceneState.value?.roleId) {
            return GatewayResult.Error("场景已切换，请返回原场景查看回复")
        }
        return result
    }

    override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> =
        triggerSceneAction(action, roomId = null, placeId = null)

    override suspend fun selectSceneAction(action: SceneAction): GatewayResult<MapSceneState> {
        if (!action.supported || _mapSceneState.value?.actions?.contains(action) != true) {
            return GatewayResult.Error("可用操作已变化，请刷新场景")
        }
        return applySceneAction(action.command, null, _mapSceneState.value?.placeId, action.mood)
    }

    override suspend fun triggerSceneAction(
        action: String, roomId: String?, placeId: String?,
    ): GatewayResult<MapSceneState> = applySceneAction(action, roomId, placeId, null)

    private suspend fun applySceneAction(
        action: String, roomId: String?, placeId: String?, mood: String?,
    ): GatewayResult<MapSceneState> {
        val previous = _mapSceneState.value
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank() || !mapFeatureGate.currentEffectiveMapEnabled(baseUrl)) {
            return GatewayResult.Error("当前地图尚未连接")
        }
        val result = withAutoAuthRetry(baseUrl) { url, token ->
            apiClient.triggerMapPresenceAction(url, token, action, roomId, placeId, mood, previous)
        }
        if (result is GatewayResult.Error) return result
        val scene = (result as GatewayResult.Success).data
        if (_mapSceneState.value !== previous) return GatewayResult.Error("场景已更新，请核对当前位置", uncertain = true)
        val merged = if (previous != null && (scene.worldId.isBlank() || previous.worldId == scene.worldId)) scene.copy(
            worldId = scene.worldId.ifBlank { previous.worldId },
            roleId = scene.roleId.ifBlank { previous.roleId },
            indoorSpaces = scene.indoorSpaces.ifEmpty { previous.indoorSpaces },
            virtualNodes = scene.virtualNodes.ifEmpty { previous.virtualNodes },
            virtualRoutes = scene.virtualRoutes.ifEmpty { previous.virtualRoutes },
        ) else scene
        _mapSceneState.value = merged
        val resolved = enrichPresenceWithMapScene(_presence.value, merged)
        _presence.value = resolved
        WidgetStateStore.updateFromPresence(context, resolved)
        return GatewayResult.Success(merged)
    }

    internal fun enrichPresenceWithMapScene(
        raw: CompanionPresence,
        scene: MapSceneState?,
    ): CompanionPresence = mergePresenceWithMapScene(raw, scene)

    override suspend fun buildAuthenticatedMapUrl(): String? =
        buildAuthenticatedMapUrl(isDarkTheme = false)

    override suspend fun buildAuthenticatedMapUrl(isDarkTheme: Boolean): String? {
        val pairing = authRepository.authState.value.pairingId
        authRepository.getActiveSessionToken()?.takeIf { it.isNotBlank() } ?: return null
        val baseUrl = authRepository.getGatewayBaseUrl().trimEnd('/')
        if (baseUrl.isBlank() || pairingChanged(pairing)) return null
        val candidate = SafeWebViewProxyHelper.buildEmbeddedMapUrl(baseUrl, isDarkTheme = isDarkTheme)
        val approved = hostValidator.validateUrl(candidate).getOrNull()
        return approved?.takeIf { !pairingChanged(pairing) }
    }

    private val mapProbeClient by lazy { okHttpClient.newBuilder().followRedirects(false).build() }

    override suspend fun primeMapSessionCookies(): List<Pair<String, String>>? = withContext(Dispatchers.IO) {
        val pairing = authRepository.authState.value.pairingId
        val result = authRepository.executeWithAutoAuthRetry { endpoint, token ->
            val base = endpoint.trimEnd('/')
            val url = SafeWebViewProxyHelper.normalizeMapProxyUrl("$base/map/")
            if (!mapFeatureGate.currentEffectiveMapEnabled(base) || hostValidator.validateUrl(url).isFailure ||
                pairingChanged(pairing)
            ) {
                return@executeWithAutoAuthRetry GatewayResult.Error("地图服务不可用")
            }
            val request = Request.Builder().url(url)
                .header("Authorization", "Bearer $token")
                .header("X-Companion-Mobile-Token", token)
                .head().build()
            try {
                val first = mapProbeClient.newCall(request).execute()
                val response = if (first.code == 405) {
                    first.close()
                    if (pairingChanged(pairing)) return@executeWithAutoAuthRetry stalePairing()
                    mapProbeClient.newCall(request.newBuilder().url("$base/map/health").get().build()).execute()
                } else first
                response.use {
                    if (!it.isSuccessful) return@executeWithAutoAuthRetry GatewayResult.Error("地图登录失败", httpCode = it.code)
                    val cookie = Cookie.parseAll(request.url, it.headers).firstOrNull { item ->
                        item.name == "mc_map_sid" && item.matches(request.url) && item.value.isNotEmpty() &&
                            item.expiresAt > System.currentTimeMillis()
                    }
                    // Legacy gateways may still authenticate a first document via headers.
                    // Only a server-issued map cookie can confirm a renewed web session.
                    val hasMapCookie = it.headers("Set-Cookie").any { header ->
                        header.substringBefore('=').trim() == "mc_map_sid"
                    }
                    if (!hasMapCookie) return@executeWithAutoAuthRetry GatewayResult.Success(emptyList<Pair<String, String>>())
                    if (cookie == null || !cookie.hostOnly || cookie.path !in setOf("/map", "/map/")) {
                        val secureOverHttp = !request.url.isHttps && it.headers("Set-Cookie").any { header ->
                            header.substringBefore('=').trim() == "mc_map_sid" &&
                                Regex("(?i);\\s*secure\\b").containsMatchIn(header)
                        }
                        val errMsg = if (secureOverHttp) {
                            "反代在 HTTP 连接上签发了 Secure 地图 Cookie，请检查 X-Forwarded-Proto 配置或改用 HTTPS"
                        } else {
                            "小屋未确认地图登录"
                        }
                        return@executeWithAutoAuthRetry GatewayResult.Error(errMsg)
                    }
                    GatewayResult.Success(listOf(url to cookie.toString()))
                }
            } catch (_: java.io.IOException) {
                GatewayResult.Error("无法连接地图服务")
            }
        }
        (result as? GatewayResult.Success)?.data?.takeUnless { pairingChanged(pairing) }
    }

    override suspend fun validateRoomUrlOnIo(url: String): Result<String> =
        hostValidator.validateUrl(url)

    override suspend fun invokeExtensionAction(
        namespace: String,
        action: String,
        payload: kotlinx.serialization.json.JsonObject,
    ): GatewayResult<kotlinx.serialization.json.JsonObject> {
        val pairing = authRepository.authState.value.pairingId
        val result = authRepository.executeWithAutoAuthRetry(allowEndpointFailover = true) { activeBase, token ->
            apiClient.invokeExtensionAction(
                baseUrl = activeBase,
                sessionToken = token,
                namespace = namespace,
                action = action,
                payload = payload,
            )
        }
        return if (pairingChanged(pairing)) stalePairing() else result
    }

    override suspend fun sendWindowMicroInteraction(
        interaction: com.companion.space.core.model.WindowMicroInteraction,
        note: String,
    ): GatewayResult<String> {
        val pairing = authRepository.authState.value.pairingId
        val scene = _mapSceneState.value
        val result = authRepository.executeWithAutoAuthRetry(allowEndpointFailover = true) { activeBase, token ->
            apiClient.sendWindowMicroInteraction(
                baseUrl = activeBase,
                sessionToken = token,
                interaction = interaction,
                note = note,
                scene = scene,
            )
        }
        return if (pairingChanged(pairing)) stalePairing() else result
    }

    override suspend fun fetchMapPostcards(): GatewayResult<List<com.companion.space.core.model.PostcardMemoryItem>> {
        val pairing = authRepository.authState.value.pairingId
        val result = authRepository.executeWithAutoAuthRetry(allowEndpointFailover = true) { activeBase, token ->
            apiClient.fetchMapPostcards(activeBase, token)
        }
        return if (pairingChanged(pairing)) stalePairing() else result
    }

    override suspend fun claimHistoricalFootprints(): GatewayResult<Int> {
        val pairing = authRepository.authState.value.pairingId
        val result = authRepository.executeWithAutoAuthRetry(allowEndpointFailover = true) { activeBase, token ->
            apiClient.claimHistoricalFootprints(activeBase, token)
        }
        if (result is GatewayResult.Success && !pairingChanged(pairing)) {
            _mapSceneState.value = _mapSceneState.value?.copy(unclaimedFootprintCount = 0)
        }
        return if (pairingChanged(pairing)) stalePairing() else result
    }

    override suspend fun forceSyncCompanionAvatar(): AvatarSyncState {
        val pairing = authRepository.authState.value.pairingId
        val baseUrl = authRepository.getGatewayBaseUrl()
        val token = authRepository.getActiveSessionToken()
        if (pairing.isBlank() || baseUrl.isBlank() || token.isNullOrBlank()) {
            return AvatarSyncState.Failed("尚未配对电脑端")
        }
        avatarSyncer.resetAvatarProbeCache()
        val presenceRes = authRepository.executeWithAutoAuthRetry(allowEndpointFailover = true) { activeBase, activeToken ->
            apiClient.fetchCompanionPresence(activeBase, activeToken, _gatewayStatus.value)
        }
        if (pairingChanged(pairing)) return avatarSyncer.syncState.value
        val activeBase = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        val activeToken = authRepository.getActiveSessionToken() ?: token
        val rawPresence = (presenceRes as? GatewayResult.Success)?.data
        val rawUrl = rawPresence?.let {
            CompanionAvatarSyncer.appendVersionHint(it.avatarUrl, it.avatarVersion)
        }.orEmpty()
        val syncedPath = runCatchingNonCancellation {
            avatarSyncer.syncAndCacheAvatar(
                baseUrl = activeBase,
                bearerToken = activeToken,
                rawAvatarUrl = rawUrl,
                expectedOwner = pairing,
                forceRefresh = true,
            )
        }.getOrElse {
            avatarSyncer.getExistingCachedAvatarPath(pairing)
        }
        if (!pairingChanged(pairing)) {
            if (rawPresence != null && !serverCapabilityCache.get(activeBase).statusProbed) {
                serverCapabilityCache.markMapAvailability(activeBase, rawPresence.mapAvailable)
            }
            val mapEnabledNow = mapFeatureGate.currentEffectiveMapEnabled(activeBase)
            val serverCaps = serverCapabilityCache.get(activeBase)
            val serverHasMap = if (serverCaps.statusProbed) {
                serverCaps.mapAvailable
            } else {
                rawPresence?.mapAvailable ?: _presence.value.mapAvailable
            }
            val effectiveMapAvailable = mapEnabledNow && serverHasMap
            val fused = enrichPresenceWithMapScene(
                rawPresence ?: _presence.value,
                if (effectiveMapAvailable) _mapSceneState.value else null,
            )
            val settings = privacySettingsStore.currentSettings()
            val resolvedRole = fused.roleName.ifBlank { settings.customRoleAlias.ifBlank { "伙伴" } }
            val updated = fused.copy(
                roleName = resolvedRole,
                avatarUrl = syncedPath,
                mapAvailable = effectiveMapAvailable,
            )
            _presence.value = updated
            runCatchingNonCancellation { WidgetStateStore.updateFromPresence(context, updated) }
        }
        return avatarSyncer.syncState.value
    }

    private suspend fun normalizePresence(baseUrl: String, raw: CompanionPresence): CompanionPresence {
        val pairing = authRepository.authState.value.pairingId
        val settings = privacySettingsStore.currentSettings()
        val token = authRepository.getActiveSessionToken()
        if (pairingChanged(pairing) || token == null) return CompanionPresence()
        val versionedRawUrl = CompanionAvatarSyncer.appendVersionHint(raw.avatarUrl, raw.avatarVersion)
        val syncedAvatar = runCatchingNonCancellation {
            avatarSyncer.syncAndCacheAvatar(
                baseUrl = baseUrl,
                bearerToken = token,
                rawAvatarUrl = versionedRawUrl,
                expectedOwner = pairing,
            )
        }.getOrElse {
            avatarSyncer.getExistingCachedAvatarPath(pairing)
        }
        val resolvedRole = raw.roleName.ifBlank {
            settings.customRoleAlias.ifBlank { "伙伴" }
        }
        return raw.copy(
            roleName = resolvedRole,
            avatarUrl = syncedAvatar,
        )
    }

    private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        Result.failure(failure)
    }

    private suspend fun <T> withAutoAuthRetry(
        baseUrl: String,
        call: suspend (activeBaseUrl: String, token: String) -> GatewayResult<T>,
    ): GatewayResult<T> = authRepository.executeWithAutoAuthRetry(baseUrl, call = call)
}
