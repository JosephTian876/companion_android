package com.companion.space.core.travel

import com.companion.space.core.database.PendingTravelEventDao
import com.companion.space.core.database.PendingTravelEventEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.discovery.NetworkTransitionEvent
import com.companion.space.core.location.MotionGeofenceDecision
import com.companion.space.core.location.RawLocationFix
import com.companion.space.core.sync.OfflineOutboxDrainer
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.TravelCompanionController
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.model.TripPlan
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Leaf singleton storing the latest opt-in `navigation` / `travel` foreground category hint
 * (strictly package-category only, zero private content) to prevent Hilt DI cycles between
 * [com.companion.space.core.activity.DeviceContextSyncManager] and [TravelCompanionCoordinator].
 */
@Singleton
class TravelAppCategorySignal @Inject constructor() {
    @Volatile
    private var latestCategory: String? = null

    @Volatile
    private var updatedAtMs: Long = 0L

    fun record(category: String?, nowMs: Long = System.currentTimeMillis()) {
        if (category == "navigation" || category == "travel") {
            latestCategory = category
            updatedAtMs = nowMs
        } else if (category == null) {
            latestCategory = null
            updatedAtMs = 0L
        }
    }

    fun currentHint(nowMs: Long = System.currentTimeMillis()): String? {
        val cat = latestCategory ?: return null
        if ((nowMs - updatedAtMs) > HINT_TTL_MS) return null
        return cat
    }

    companion object {
        private const val HINT_TTL_MS = 15L * 60L * 1000L
    }
}

data class LocationTravelEnrichment(
    val travelPhase: String?,
    val travelMode: String?,
    val baroHpa: Double?,
    val airplaneMode: Boolean,
)

/**
 * Orchestrates real-world co-travel & flight companionship:
 * - Drives [TravelStateMachine] with GPS, optional barometer (`Sensor.TYPE_PRESSURE`),
 *   airplane mode (`Settings.Global.AIRPLANE_MODE_ON`), active [TripPlan], and opt-in
 *   navigation/travel package-category hints.
 * - Persists offline-failed travel events & location updates in Room (`pending_travel_events`)
 *   and replays them chronologically whenever [NetworkReconnectMonitor] reconnects.
 * - Updates Android 16/17 promoted Live Updates pill (`CHANNEL_LIVE_UPDATES`) cleanly during
 *   active commute/airport/flight phases.
 */
@Singleton
class TravelCompanionCoordinator private constructor(
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val pendingTravelEventDao: PendingTravelEventDao,
    private val barometerSensorMonitor: BarometerSensorMonitor,
    private val airplaneModeMonitor: AirplaneModeMonitor,
    private val networkReconnectMonitor: NetworkReconnectMonitor,
    private val liveUpdatesController: LiveUpdatesController,
    private val hapticFeedbackEngine: HapticFeedbackEngine,
    private val travelAppCategorySignal: TravelAppCategorySignal,
    private val json: Json,
    private val offlineOutboxDrainer: OfflineOutboxDrainer?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : TravelCompanionController {

    @Inject
    constructor(
        privacySettingsStore: PrivacySettingsStore,
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        pendingTravelEventDao: PendingTravelEventDao,
        barometerSensorMonitor: BarometerSensorMonitor,
        airplaneModeMonitor: AirplaneModeMonitor,
        networkReconnectMonitor: NetworkReconnectMonitor,
        liveUpdatesController: LiveUpdatesController,
        hapticFeedbackEngine: HapticFeedbackEngine,
        travelAppCategorySignal: TravelAppCategorySignal,
        json: Json,
        offlineOutboxDrainer: OfflineOutboxDrainer,
    ) : this(
        privacySettingsStore = privacySettingsStore,
        authRepository = authRepository,
        apiClient = apiClient,
        pendingTravelEventDao = pendingTravelEventDao,
        barometerSensorMonitor = barometerSensorMonitor,
        airplaneModeMonitor = airplaneModeMonitor,
        networkReconnectMonitor = networkReconnectMonitor,
        liveUpdatesController = liveUpdatesController,
        hapticFeedbackEngine = hapticFeedbackEngine,
        travelAppCategorySignal = travelAppCategorySignal,
        json = json,
        offlineOutboxDrainer = offlineOutboxDrainer,
        marker = Unit,
    )

    constructor(
        privacySettingsStore: PrivacySettingsStore,
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        pendingTravelEventDao: PendingTravelEventDao,
        barometerSensorMonitor: BarometerSensorMonitor,
        airplaneModeMonitor: AirplaneModeMonitor,
        networkReconnectMonitor: NetworkReconnectMonitor,
        liveUpdatesController: LiveUpdatesController,
        hapticFeedbackEngine: HapticFeedbackEngine,
        travelAppCategorySignal: TravelAppCategorySignal,
        json: Json,
    ) : this(
        privacySettingsStore = privacySettingsStore,
        authRepository = authRepository,
        apiClient = apiClient,
        pendingTravelEventDao = pendingTravelEventDao,
        barometerSensorMonitor = barometerSensorMonitor,
        airplaneModeMonitor = airplaneModeMonitor,
        networkReconnectMonitor = networkReconnectMonitor,
        liveUpdatesController = liveUpdatesController,
        hapticFeedbackEngine = hapticFeedbackEngine,
        travelAppCategorySignal = travelAppCategorySignal,
        json = json,
        offlineOutboxDrainer = null,
        marker = Unit,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMachine = TravelStateMachine()
    private val replayMutex = Mutex()
    private val started = AtomicBoolean(false)

    private val _travelState = MutableStateFlow(
        TravelLiveSnapshot(barometerAvailable = barometerSensorMonitor.isAvailable),
    )
    override val travelState: StateFlow<TravelLiveSnapshot> = _travelState.asStateFlow()

    @Volatile
    private var activeTripPlanCache: TripPlan? = null

    @Volatile
    private var lastOfflineAtMs: Long = 0L

    @Volatile
    private var reconnectFixCallback: (suspend () -> Unit)? = null

    @Volatile
    private var outboxEnqueuedCallback: (() -> Unit)? = null

    fun registerReconnectFixCallback(callback: suspend () -> Unit) {
        reconnectFixCallback = callback
    }

    fun registerOutboxEnqueuedCallback(callback: () -> Unit) {
        outboxEnqueuedCallback = callback
    }

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return
        airplaneModeMonitor.startMonitoring()
        networkReconnectMonitor.acquireMonitoring(NetworkReconnectMonitor.OWNER_TRAVEL_COORDINATOR)

        // Hydrate persisted TripPlan + reaction mode
        scope.launch {
            privacySettingsStore.settings.collect { settings ->
                val persistedPlan = decodeTripPlan(settings.activeTripPlanJson)
                activeTripPlanCache = persistedPlan
                _travelState.update { cur ->
                    cur.copy(
                        activePlan = persistedPlan,
                        reactionMode = settings.travelReactionMode,
                        barometerAvailable = barometerSensorMonitor.isAvailable,
                    )
                }
                refreshLiveUpdateNotification(_travelState.value, settings.liveUpdatesEnabled)
            }
        }

        // Observe Room pending queue count reactively for UI badge
        scope.launch {
            pendingTravelEventDao.observePendingCount()
                .catch { /* Safely absorb transient SQLite close errors during shutdown */ }
                .collect { count ->
                    _travelState.update { it.copy(pendingQueueCount = count) }
                }
        }

        // Observe Airplane Mode switches for instant `flight_offline` queueing before radio drops
        scope.launch {
            airplaneModeMonitor.isAirplaneModeOn.collect { isOn ->
                val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()
                val reactionMode = settings?.travelReactionMode ?: TravelReactionMode.MILESTONES
                val baro = barometerSensorMonitor.currentAnalysis()
                val nowMs = System.currentTimeMillis()
                if (isOn && lastOfflineAtMs == 0L) {
                    lastOfflineAtMs = nowMs
                }
                val step = stateMachine.onAirplaneModeChanged(
                    airplaneModeOn = isOn,
                    timestampMs = nowMs,
                    activeTripPlan = activeTripPlanCache,
                    reactionMode = reactionMode,
                    baroHpa = baro.latestHpa,
                    cabinClimbDetected = baro.cabinClimbDetected,
                    barometerAvailable = barometerSensorMonitor.isAvailable,
                )
                publishSnapshot(step.snapshot, settings?.liveUpdatesEnabled ?: true)
                if (settings?.allowsBackgroundLocationWork() == true) {
                    step.emittedEvents.forEach { event ->
                        dispatchOrQueueTravelEvent(event)
                    }
                }
            }
        }

        // Observe Network & Tailscale/VPN transitions: drain unified outbox & trigger zero-delay fix!
        scope.launch {
            networkReconnectMonitor.transitions.collect { transition ->
                handleNetworkTransition(transition)
            }
        }
    }

    internal suspend fun handleNetworkTransition(transition: NetworkTransitionEvent) {
        val nowMs = transition.timestampMs
        stateMachine.onNetworkConnectivityChanged(transition.isOnline, nowMs)
        if (!transition.isOnline && !transition.vpnAttached) {
            if (lastOfflineAtMs == 0L) lastOfflineAtMs = nowMs
            return
        }

        val offlineDurationMs = if (lastOfflineAtMs > 0L) (nowMs - lastOfflineAtMs).coerceAtLeast(0L) else 0L
        lastOfflineAtMs = 0L

        // Immediately drain unified OfflineOutboxDrainer (travel + location + offline diary)
        val drainer = offlineOutboxDrainer
        if (drainer != null) {
            runCatching { drainer.drainAll(nowMs) }
        } else {
            runCatching { replayPendingQueueNow() }
        }

        // Zero-delay VPN attach OR recovery from offline >= 10s (or in_flight) -> immediate high-accuracy fix!
        if (shouldTriggerReconnectFix(
                isOnline = transition.isOnline,
                vpnAttached = transition.vpnAttached,
                offlineDurationMs = offlineDurationMs,
                currentPhase = stateMachine.currentPhase(),
            )
        ) {
            val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()
            if (settings?.allowsBackgroundLocationWork() == true) {
                runCatching { reconnectFixCallback?.invoke() }
            }
        }
    }

    fun startTrackingSensors() {
        barometerSensorMonitor.start()
        airplaneModeMonitor.startMonitoring()
    }

    fun stopTrackingSensors() {
        barometerSensorMonitor.stop()
    }

    /**
     * Suspends hardware barometer polling while stationary at Home/Work UNLESS the user has an
     * active flight trip plan or is currently in an airport/in-flight phase.
     */
    fun suspendBarometerIfNotFlying(): Boolean {
        val phase = stateMachine.currentPhase()
        val activeFlightPlan = activeTripPlanCache?.let { plan ->
            plan.mode.equals("flight", ignoreCase = true) &&
                plan.status.lowercase() !in setOf("completed", "cancelled", "landed")
        } == true
        if (activeFlightPlan || phase == TravelPhase.AIRPORT || phase == TravelPhase.IN_FLIGHT) {
            return false
        }
        barometerSensorMonitor.stop()
        return true
    }

    fun resumeBarometerIfTracking() {
        barometerSensorMonitor.start()
    }

    /**
     * Routes Wi-Fi Home Anchor arrivals through [TravelStateMachine.onWifiHomeArrived] so Wi-Fi
     * and GPS geofences share the exact same 30-minute `arrived_home` cooldown and deduplication.
     */
    suspend fun onWifiHomeArrived(
        modeHint: String? = null,
        homePlaceName: String = "家",
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.systemContextSignalsEnabled || settings.isLocationStealthActive(nowMs)) {
            return false
        }
        val baro = barometerSensorMonitor.currentAnalysis(nowMs)
        val step = stateMachine.onWifiHomeArrived(
            timestampMs = nowMs,
            modeHint = TravelMode.fromWire(modeHint),
            homePlaceName = homePlaceName,
            activeTripPlan = activeTripPlanCache,
            reactionMode = settings.travelReactionMode,
            proactiveTravelModeWire = settings.proactiveTravelMode.wireValue,
            baroHpa = baro.latestHpa,
            cabinClimbDetected = baro.cabinClimbDetected,
            airplaneModeOn = airplaneModeMonitor.readCurrentState(),
            barometerAvailable = barometerSensorMonitor.isAvailable,
        )
        publishSnapshot(step.snapshot, settings.liveUpdatesEnabled)
        if (step.emittedEvents.isEmpty()) {
            return false
        }
        hapticFeedbackEngine.perform(HapticEmotion.HOME_ARRIVAL)
        var anyDelivered = false
        step.emittedEvents.forEach { event ->
            if (dispatchOrQueueTravelEvent(event)) {
                anyDelivered = true
            }
        }
        return anyDelivered
    }

    /**
     * Reads current travel metadata to attach additively to `POST /location`.
     */
    fun currentLocationEnrichment(): LocationTravelEnrichment {
        val baro = barometerSensorMonitor.currentAnalysis()
        val phase = stateMachine.currentPhase()
        val mode = stateMachine.currentMode()
        return LocationTravelEnrichment(
            travelPhase = phase.wireValue,
            travelMode = if (phase == TravelPhase.IDLE) TravelMode.UNKNOWN.wireValue else mode.wireValue,
            baroHpa = baro.latestHpa,
            airplaneMode = airplaneModeMonitor.readCurrentState(),
        )
    }

    /**
     * Evaluates a fresh location fix through [TravelStateMachine], dispatches or queues
     * emitted milestones, and refreshes the Android 16/17 Live Update pill cleanly.
     */
    suspend fun onLocationFixEvaluated(
        fix: RawLocationFix,
        decision: MotionGeofenceDecision,
        savedPlaces: List<SavedPlace>,
        coordSystem: String,
        resolvedCity: String,
        resolvedPlaceLabel: String,
    ): LocationTravelEnrichment {
        val settings = privacySettingsStore.currentSettings()
        val baro = barometerSensorMonitor.currentAnalysis(fix.timestampMs)
        val airplaneOn = airplaneModeMonitor.readCurrentState()
        val online = networkReconnectMonitor.isOnline.value
        val appHint = if (settings.foregroundActivityEnabled) {
            travelAppCategorySignal.currentHint(fix.timestampMs)
        } else {
            null
        }

        val step = stateMachine.evaluate(
            obs = TravelObservation(
                latitude = fix.latitude,
                longitude = fix.longitude,
                coordSystem = coordSystem,
                altitudeMeters = fix.altitudeMeters,
                speedMps = fix.speedMps.toDouble(),
                accuracyMeters = fix.accuracyMeters,
                timestampMs = fix.timestampMs,
                motionState = decision.motionState,
                geofenceEvent = decision.geofenceEvent,
                matchedPlace = decision.matchedPlace,
                savedPlaces = savedPlaces,
                resolvedCity = resolvedCity,
                resolvedPlaceLabel = resolvedPlaceLabel,
                baroHpa = baro.latestHpa,
                cabinPressureDropHpa = baro.pressureDropHpa,
                cabinClimbDetected = baro.cabinClimbDetected,
                airplaneModeOn = airplaneOn,
                isNetworkOnline = online,
                foregroundAppCategory = appHint,
                activeTripPlan = activeTripPlanCache,
                reactionMode = settings.travelReactionMode,
            ),
            barometerAvailable = barometerSensorMonitor.isAvailable,
        )

        publishSnapshot(step.snapshot, settings.liveUpdatesEnabled)

        // Update active trip plan status locally if flight landed
        if (step.emittedEvents.any { it.eventType == TravelEventType.LANDED_FLIGHT.wireValue }) {
            hapticFeedbackEngine.perform(HapticEmotion.HOME_ARRIVAL)
            activeTripPlanCache?.takeIf { it.mode.equals("flight", ignoreCase = true) }?.let { plan ->
                val landedPlan = plan.copy(status = "landed")
                persistTripPlanLocally(landedPlan)
                scope.launch { runCatching { syncTripPlanToGateway(landedPlan) } }
            }
        }

        if (settings.locationSharingEnabled && !settings.isLocationStealthActive()) {
            step.emittedEvents.forEach { event ->
                dispatchOrQueueTravelEvent(
                    event.copy(proactiveTravelMode = settings.proactiveTravelMode.wireValue),
                )
            }
        }

        return LocationTravelEnrichment(
            travelPhase = step.phase.wireValue,
            travelMode = if (step.phase == TravelPhase.IDLE) TravelMode.UNKNOWN.wireValue else step.mode.wireValue,
            baroHpa = baro.latestHpa,
            airplaneMode = airplaneOn,
        )
    }

    /**
     * Queues a failed `POST /location` request into Room `pending_travel_events` so offline fixes
     * (tunnel / airplane mode) replay automatically upon reconnect.
     */
    suspend fun enqueueFailedLocationUpload(request: LocationUploadRequest) {
        val nowMs = System.currentTimeMillis()
        val occurredAtMs = (request.capturedAt * 1000.0).toLong().takeIf { it > 0L } ?: nowMs
        val entity = PendingTravelEventEntity(
            eventId = "uloc_${occurredAtMs}_${UUID.randomUUID().toString().take(8)}",
            eventKind = PendingTravelEventEntity.KIND_LOCATION_FIX,
            eventType = request.travelPhase ?: "location",
            payloadJson = json.encodeToString(request),
            occurredAtMs = occurredAtMs,
            createdAtMs = nowMs,
        )
        runCatching {
            pendingTravelEventDao.enqueue(entity)
            pendingTravelEventDao.pruneExpired(nowMs - MAX_QUEUE_AGE_MS)
            outboxEnqueuedCallback?.invoke()
        }
    }

    /**
     * Dispatches a travel event immediately when online, or persists it durably into Room
     * `pending_travel_events` when offline / unreachable.
     */
    suspend fun dispatchOrQueueTravelEvent(event: TravelEventUploadRequest): Boolean {
        val nowMs = System.currentTimeMillis()
        val baseUrl = authRepository.getGatewayBaseUrl()
        val shouldTryNow = baseUrl.isNotBlank() && networkReconnectMonitor.isOnline.value

        if (shouldTryNow) {
            val result = withAutoAuthRetry(baseUrl) { activeBase, token ->
                apiClient.uploadTravelEvent(activeBase, token, event)
            }
            if (result is GatewayResult.Success) {
                return true
            }
            // Permanent client error (4xx except 401/408/429): do not loop forever
            if (result is GatewayResult.Error && result.httpCode in 400..499 &&
                result.httpCode !in setOf(401, 408, 429)
            ) {
                return false
            }
        }

        val entity = PendingTravelEventEntity(
            eventId = event.eventId,
            eventKind = PendingTravelEventEntity.KIND_TRAVEL_EVENT,
            eventType = event.eventType,
            payloadJson = json.encodeToString(event),
            occurredAtMs = (event.occurredAt * 1000.0).toLong().takeIf { it > 0L } ?: nowMs,
            createdAtMs = nowMs,
        )
        runCatching {
            pendingTravelEventDao.enqueue(entity)
            pendingTravelEventDao.pruneExpired(nowMs - MAX_QUEUE_AGE_MS)
            outboxEnqueuedCallback?.invoke()
        }
        return false
    }

    override suspend fun replayPendingQueueNow(): Int = replayMutex.withLock {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return@withLock 0
        val nowMs = System.currentTimeMillis()
        pendingTravelEventDao.pruneExpired(nowMs - MAX_QUEUE_AGE_MS)
        val pending = pendingTravelEventDao.getPending(limit = 40)
        if (pending.isEmpty()) return@withLock 0

        var replayed = 0
        for (item in pending) {
            when (item.eventKind) {
                PendingTravelEventEntity.KIND_TRAVEL_EVENT -> {
                    val req = runCatching {
                        json.decodeFromString(TravelEventUploadRequest.serializer(), item.payloadJson)
                    }.getOrNull()
                    if (req == null) {
                        pendingTravelEventDao.deleteById(item.id)
                        continue
                    }
                    val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
                        apiClient.uploadTravelEvent(activeBase, token, req)
                    }
                    when {
                        res is GatewayResult.Success -> {
                            pendingTravelEventDao.deleteById(item.id)
                            replayed++
                        }
                        res is GatewayResult.Error && res.httpCode in 400..499 &&
                            res.httpCode !in setOf(401, 408, 429) -> {
                            pendingTravelEventDao.deleteById(item.id)
                        }
                        else -> {
                            pendingTravelEventDao.markAttemptFailed(item.id, item.retryCount + 1, nowMs)
                            // Stop replay batch early on network drop to preserve chronological order
                            if (res is GatewayResult.Error && res.httpCode == 0) break
                        }
                    }
                }

                PendingTravelEventEntity.KIND_LOCATION_FIX -> {
                    val req = runCatching {
                        json.decodeFromString(LocationUploadRequest.serializer(), item.payloadJson)
                    }.getOrNull()
                    if (req == null) {
                        pendingTravelEventDao.deleteById(item.id)
                        continue
                    }
                    val ageMs = nowMs - item.occurredAtMs
                    if (ageMs > MAX_LOCATION_REPLAY_AGE_MS) {
                        // Stale raw location point (>9 min) would be rejected by /location; drop cleanly
                        pendingTravelEventDao.deleteById(item.id)
                        continue
                    }
                    val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
                        apiClient.uploadLocation(activeBase, token, req)
                    }
                    when {
                        res is GatewayResult.Success -> {
                            pendingTravelEventDao.deleteById(item.id)
                            replayed++
                        }
                        res is GatewayResult.Error && res.httpCode in 400..499 &&
                            res.httpCode !in setOf(401, 408, 429) -> {
                            pendingTravelEventDao.deleteById(item.id)
                        }
                        else -> {
                            pendingTravelEventDao.markAttemptFailed(item.id, item.retryCount + 1, nowMs)
                            if (res is GatewayResult.Error && res.httpCode == 0) break
                        }
                    }
                }

                else -> pendingTravelEventDao.deleteById(item.id)
            }
        }
        replayed
    }

    override suspend fun refreshTripPlan(): GatewayResult<TripPlan?> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Success(activeTripPlanCache)
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.fetchTravelPlan(activeBase, token)
        }
        if (res is GatewayResult.Success) {
            val remote = res.data
            if (remote != null) {
                persistTripPlanLocally(remote)
            }
        }
        return res
    }

    override suspend fun saveTripPlan(plan: TripPlan): GatewayResult<TripPlan> {
        val normalized = plan.copy(
            planId = plan.planId.trim().ifBlank { "tplan_${UUID.randomUUID().toString().replace("-", "").take(12)}" },
            title = plan.title.trim().ifBlank { buildDefaultPlanTitle(plan) },
            flightNo = plan.flightNo.trim().uppercase(),
            originCity = plan.originCity.trim(),
            destCity = plan.destCity.trim(),
            mode = TravelMode.fromWire(plan.mode).wireValue.takeIf { it != "unknown" } ?: "car",
            status = plan.status.trim().ifBlank { "planned" },
        )
        persistTripPlanLocally(normalized)
        hapticFeedbackEngine.perform(HapticEmotion.MOMENT_SENT)
        return syncTripPlanToGateway(normalized)
    }

    override suspend fun clearTripPlan(): GatewayResult<Boolean> {
        val prevId = activeTripPlanCache?.planId
        persistTripPlanLocally(null)
        hapticFeedbackEngine.perform(HapticEmotion.TAB_TICK)
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Success(true)
        return withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.deleteTravelPlan(activeBase, token, prevId)
        }
    }

    override suspend fun setReactionMode(mode: TravelReactionMode) {
        privacySettingsStore.update { it.withUnifiedTravelMode(mode) }
        hapticFeedbackEngine.perform(HapticEmotion.TAB_TICK)
        _travelState.update { it.copy(reactionMode = mode) }
        val settings = privacySettingsStore.currentSettings()
        refreshLiveUpdateNotification(_travelState.value, settings.liveUpdatesEnabled)
    }

    suspend fun onLocationRevoked() {
        stateMachine.reset()
        barometerSensorMonitor.reset()
        runCatching { pendingTravelEventDao.clearAll() }
        liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_ID_TRAVEL)
        val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()
        _travelState.value = TravelLiveSnapshot(
            barometerAvailable = barometerSensorMonitor.isAvailable,
            activePlan = activeTripPlanCache,
            reactionMode = settings?.travelReactionMode ?: TravelReactionMode.MILESTONES,
        )
    }

    private suspend fun syncTripPlanToGateway(plan: TripPlan): GatewayResult<TripPlan> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Success(plan)
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.saveTravelPlan(activeBase, token, plan)
        }
        if (res is GatewayResult.Success) {
            persistTripPlanLocally(res.data)
        }
        return res
    }

    private suspend fun persistTripPlanLocally(plan: TripPlan?) {
        activeTripPlanCache = plan
        val encoded = plan?.let { runCatching { json.encodeToString(it) }.getOrDefault("") }.orEmpty()
        privacySettingsStore.update { it.copy(activeTripPlanJson = encoded) }
        _travelState.update { it.copy(activePlan = plan) }
        val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()
        refreshLiveUpdateNotification(_travelState.value, settings?.liveUpdatesEnabled ?: true)
    }

    private fun decodeTripPlan(raw: String): TripPlan? {
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString(TripPlan.serializer(), raw) }.getOrNull()
    }

    private fun publishSnapshot(snapshot: TravelLiveSnapshot, liveUpdatesEnabled: Boolean) {
        val merged = snapshot.copy(pendingQueueCount = _travelState.value.pendingQueueCount)
        _travelState.value = merged
        refreshLiveUpdateNotification(merged, liveUpdatesEnabled)
    }

    internal fun refreshLiveUpdateNotification(
        snapshot: TravelLiveSnapshot,
        liveUpdatesEnabled: Boolean,
    ) {
        if (!liveUpdatesEnabled) {
            liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_ID_TRAVEL)
            return
        }
        val activePlan = snapshot.activePlan?.takeIf {
            it.status.lowercase() !in setOf("completed", "cancelled")
        }
        val isActivePhase = snapshot.phase in setOf("departed", "commuting", "airport", "in_flight")
        if (!isActivePhase && activePlan == null) {
            liveUpdatesController.cancelLiveUpdate(LIVE_UPDATE_ID_TRAVEL)
            return
        }

        val modeObj = TravelMode.fromWire(
            snapshot.mode.takeIf { it != "unknown" } ?: activePlan?.mode,
        )
        val destLabel = activePlan?.destCity?.takeIf { it.isNotBlank() }
            ?: snapshot.toPlace?.name?.takeIf { it.isNotBlank() }
            ?: snapshot.toPlace?.city?.takeIf { it.isNotBlank() }
            ?: ""

        val title = when {
            activePlan?.flightNo?.isNotBlank() == true -> {
                val destPart = if (destLabel.isNotBlank()) " · $destLabel" else ""
                "${modeObj.label} ${activePlan.flightNo}$destPart"
            }
            snapshot.phase == "in_flight" -> if (destLabel.isNotBlank()) "飞行中 · 前往$destLabel" else "航班飞行护航中"
            snapshot.phase == "airport" -> "机场候机 · 旅途陪伴中"
            destLabel.isNotBlank() -> "${modeObj.label}前往$destLabel"
            else -> "${modeObj.label}旅途陪伴中"
        }

        val subtitle = buildString {
            when (snapshot.phase) {
                "in_flight" -> append("静默护航中，落地联网后自动报平安")
                "airport" -> append("已抵达机场区域")
                "commuting", "departed" -> {
                    if (snapshot.distanceKm >= 0.5) {
                        append(String.format(java.util.Locale.US, "已行进 %.1f km", snapshot.distanceKm))
                        if (snapshot.durationMin > 0) append(" · ${snapshot.durationMin} 分钟")
                    } else {
                        append("行程已出发，实时同步轨迹")
                    }
                }
                else -> {
                    append(activePlan?.title?.ifBlank { "行程计划已就绪" } ?: "旅途状态同步中")
                }
            }
            if (snapshot.pendingQueueCount > 0) {
                append(" · 待同步 ${snapshot.pendingQueueCount} 条")
            }
        }

        val progress = computeLiveUpdateProgress(snapshot, activePlan)
        val shortCritical = when (snapshot.phase) {
            "in_flight" -> if (progress != null) "飞行中 ${progress}%" else "飞行中"
            "airport" -> "机场候机"
            "arrived" -> "已抵达"
            else -> if (progress != null) "${modeObj.label} ${progress}%" else "${modeObj.label}出发"
        }
        liveUpdatesController.showSegmentedLiveUpdate(
            id = LIVE_UPDATE_ID_TRAVEL,
            title = title,
            subtitle = subtitle,
            progressPercent = progress,
            categoryTag = "travel",
            stageHint = snapshot.phase,
            shortCriticalText = shortCritical,
        )
    }

    private fun computeLiveUpdateProgress(
        snapshot: TravelLiveSnapshot,
        plan: TripPlan?,
        nowSec: Double = System.currentTimeMillis() / 1000.0,
    ): Int? {
        val dep = plan?.departureAt
        val eta = plan?.etaAt
        if (dep != null && eta != null && eta > dep) {
            val pct = (((nowSec - dep) / (eta - dep)) * 100.0).toInt().coerceIn(5, 98)
            return pct
        }
        return when (snapshot.phase) {
            "departed" -> 12
            "airport" -> 28
            "commuting" -> (20 + (snapshot.durationMin * 2)).coerceIn(20, 88)
            "in_flight" -> 58
            "arrived" -> 100
            else -> null
        }
    }

    private fun buildDefaultPlanTitle(plan: TripPlan): String {
        val modeLabel = TravelMode.fromWire(plan.mode).label
        val flight = plan.flightNo.trim().uppercase()
        val dest = plan.destCity.trim()
        return when {
            flight.isNotBlank() && dest.isNotBlank() -> "$flight 前往$dest"
            dest.isNotBlank() -> "${modeLabel}前往$dest"
            flight.isNotBlank() -> "$modeLabel $flight"
            else -> "${modeLabel}行程计划"
        }
    }

    private suspend fun <T> withAutoAuthRetry(
        initialBaseUrl: String,
        call: suspend (activeBaseUrl: String, token: String) -> GatewayResult<T>,
    ): GatewayResult<T> {
        val currentBase = authRepository.getGatewayBaseUrl().ifBlank { initialBaseUrl }
        val token = authRepository.getActiveSessionToken()
            ?: return GatewayResult.Error("尚未登录陪伴小屋", httpCode = 401)
        val first = call(currentBase, token)
        if (first is GatewayResult.Error && first.httpCode == 401) {
            val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = token)
            if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                val latestBase = authRepository.getGatewayBaseUrl().ifBlank { currentBase }
                return call(latestBase, refreshed.data.sessionToken)
            }
        }
        return first
    }

    companion object {
        const val LIVE_UPDATE_ID_TRAVEL = 3107
        const val RECONNECT_MIN_OFFLINE_MS = 10_000L
        private const val MAX_QUEUE_AGE_MS = 12L * 60L * 60L * 1000L
        private const val MAX_LOCATION_REPLAY_AGE_MS = 9L * 60L * 1000L

        /**
         * Determines whether a network/VPN recovery event should immediately trigger a fresh
         * high-accuracy GNSS burst & upload (zero-minute gate on VPN attach, 10s gate on offline recovery).
         */
        fun shouldTriggerReconnectFix(
            isOnline: Boolean,
            vpnAttached: Boolean,
            offlineDurationMs: Long,
            currentPhase: TravelPhase = TravelPhase.IDLE,
        ): Boolean {
            if (!isOnline && !vpnAttached) return false
            return vpnAttached ||
                offlineDurationMs >= RECONNECT_MIN_OFFLINE_MS ||
                currentPhase == TravelPhase.IN_FLIGHT
        }
    }
}
