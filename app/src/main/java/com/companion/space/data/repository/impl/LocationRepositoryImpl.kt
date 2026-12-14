package com.companion.space.data.repository.impl

import android.content.Context
import com.companion.space.core.database.GeofenceEventDao
import com.companion.space.core.database.GeofenceEventEntity
import com.companion.space.core.database.LocationTrailDao
import com.companion.space.core.database.LocationTrailEntity
import com.companion.space.core.database.SavedPlaceDao
import com.companion.space.core.database.SavedPlaceEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.location.AdaptiveLocationEngine
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.location.DozeHeartbeatScheduler
import com.companion.space.core.location.GeofenceEventType
import com.companion.space.core.location.GeofenceStateStore
import com.companion.space.core.location.InertialMotionMonitor
import com.companion.space.core.location.InertialMotionSnapshot
import com.companion.space.core.location.LocationKalmanFilter
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.location.LocationShareService
import com.companion.space.core.location.LocationTrailDeduplicator
import com.companion.space.core.location.MotionGeofenceDecision
import com.companion.space.core.location.MotionGeofenceEngine
import com.companion.space.core.location.PersistedGeofenceState
import com.companion.space.core.location.RawLocationFix
import com.companion.space.core.location.SingleFlightCoalescer
import com.companion.space.core.location.ThreeTierReverseGeocoder
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.core.model.AmapGeoInfo
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GeofenceTransitionRecord
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.BackgroundLocationResult
import com.companion.space.data.repository.LocationRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocationRepositoryImpl private constructor(
    private val context: Context,
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val adaptiveLocationEngine: AdaptiveLocationEngine,
    private val dozeHeartbeatScheduler: DozeHeartbeatScheduler,
    private val locationTrailDao: LocationTrailDao,
    private val savedPlaceDao: SavedPlaceDao,
    private val geofenceEventDao: GeofenceEventDao,
    private val reverseGeocoder: ThreeTierReverseGeocoder,
    private val motionEngine: MotionGeofenceEngine,
    private val travelCompanionCoordinator: TravelCompanionCoordinator,
    private val kalmanFilter: LocationKalmanFilter,
    private val networkReconnectMonitor: NetworkReconnectMonitor,
    private val inertialMotionMonitor: InertialMotionMonitor?,
    private val geofenceStateStore: GeofenceStateStore?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : LocationRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        privacySettingsStore: PrivacySettingsStore,
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        adaptiveLocationEngine: AdaptiveLocationEngine,
        dozeHeartbeatScheduler: DozeHeartbeatScheduler,
        locationTrailDao: LocationTrailDao,
        savedPlaceDao: SavedPlaceDao,
        geofenceEventDao: GeofenceEventDao,
        reverseGeocoder: ThreeTierReverseGeocoder,
        motionEngine: MotionGeofenceEngine,
        travelCompanionCoordinator: TravelCompanionCoordinator,
        kalmanFilter: LocationKalmanFilter,
        networkReconnectMonitor: NetworkReconnectMonitor,
        inertialMotionMonitor: InertialMotionMonitor,
        geofenceStateStore: GeofenceStateStore,
    ) : this(
        context = context,
        privacySettingsStore = privacySettingsStore,
        authRepository = authRepository,
        apiClient = apiClient,
        adaptiveLocationEngine = adaptiveLocationEngine,
        dozeHeartbeatScheduler = dozeHeartbeatScheduler,
        locationTrailDao = locationTrailDao,
        savedPlaceDao = savedPlaceDao,
        geofenceEventDao = geofenceEventDao,
        reverseGeocoder = reverseGeocoder,
        motionEngine = motionEngine,
        travelCompanionCoordinator = travelCompanionCoordinator,
        kalmanFilter = kalmanFilter,
        networkReconnectMonitor = networkReconnectMonitor,
        inertialMotionMonitor = inertialMotionMonitor,
        geofenceStateStore = geofenceStateStore,
        marker = Unit,
    )

    constructor(
        context: Context,
        privacySettingsStore: PrivacySettingsStore,
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        adaptiveLocationEngine: AdaptiveLocationEngine,
        dozeHeartbeatScheduler: DozeHeartbeatScheduler,
        locationTrailDao: LocationTrailDao,
        savedPlaceDao: SavedPlaceDao,
        geofenceEventDao: GeofenceEventDao,
        reverseGeocoder: ThreeTierReverseGeocoder,
        motionEngine: MotionGeofenceEngine,
        travelCompanionCoordinator: TravelCompanionCoordinator,
        kalmanFilter: LocationKalmanFilter,
        networkReconnectMonitor: NetworkReconnectMonitor,
        geofenceStateStore: GeofenceStateStore? = null,
    ) : this(
        context = context,
        privacySettingsStore = privacySettingsStore,
        authRepository = authRepository,
        apiClient = apiClient,
        adaptiveLocationEngine = adaptiveLocationEngine,
        dozeHeartbeatScheduler = dozeHeartbeatScheduler,
        locationTrailDao = locationTrailDao,
        savedPlaceDao = savedPlaceDao,
        geofenceEventDao = geofenceEventDao,
        reverseGeocoder = reverseGeocoder,
        motionEngine = motionEngine,
        travelCompanionCoordinator = travelCompanionCoordinator,
        kalmanFilter = kalmanFilter,
        networkReconnectMonitor = networkReconnectMonitor,
        inertialMotionMonitor = null,
        geofenceStateStore = geofenceStateStore,
        marker = Unit,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uploadCoalescer = SingleFlightCoalescer<GatewayResult<LocationSnapshot>>(
        coalesceWindowMs = 4_000L,
        isCacheableResult = { it is GatewayResult.Success },
    )
    private val dayBoundaryStartMs = MutableStateFlow(startOfTodayEpochMs())

    private val _latestSnapshot = MutableStateFlow<LocationSnapshot?>(null)
    override val latestSnapshot: StateFlow<LocationSnapshot?> = _latestSnapshot.asStateFlow()

    private val _isSharingActive = MutableStateFlow(false)
    override val isSharingActive: StateFlow<Boolean> = _isSharingActive.asStateFlow()

    private val _motionState = MutableStateFlow("stationary")
    override val motionState: StateFlow<String> = _motionState.asStateFlow()

    private val _lastSuccessfulUploadAtMs = MutableStateFlow(0L)
    override val lastSuccessfulUploadAtMs: StateFlow<Long> = _lastSuccessfulUploadAtMs.asStateFlow()

    private val _isUploadingNow = MutableStateFlow(false)

    override val liveTelemetry: StateFlow<LocationLiveTelemetry> = combine(
        adaptiveLocationEngine.gnssQuality,
        networkReconnectMonitor.isVpnConnected,
        networkReconnectMonitor.isOnline,
        _latestSnapshot,
        combine(_lastSuccessfulUploadAtMs, _isUploadingNow) { syncedAt, uploading -> syncedAt to uploading },
    ) { gnss, vpnUp, online, snap, (syncedAt, uploading) ->
        val snapSyncedAt = snap?.takeIf { it.available }?.effectiveSyncedAtMs ?: 0L
        val fallbackSyncedAt = maxOf(syncedAt, snapSyncedAt)
        LocationLiveTelemetry(
            accuracyMeters = snap?.accuracyM?.toFloat()?.takeIf { it > 0f },
            satellitesUsed = gnss.satellitesUsed,
            satellitesInView = gnss.satellitesInView,
            avgCn0DbHz = gnss.avgCn0DbHz,
            dualFreqL5Locked = gnss.dualFreqL5Locked,
            lastSyncedAtMs = fallbackSyncedAt,
            isVpnConnected = vpnUp,
            isOnline = online,
            isUploading = uploading,
            lastProvider = snap?.provider.orEmpty(),
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = LocationLiveTelemetry(),
    )

    // Midnight-reactive flows: automatically roll over at 00:00 local time without app restart!
    override val todayTrail: Flow<List<LocationTrailPoint>> =
        dayBoundaryStartMs
            .flatMapLatest { sinceMs ->
                locationTrailDao.observeSince(sinceMs)
                    .map { entities -> entities.map { it.toDomain() } }
            }

    override val savedPlaces: Flow<List<SavedPlace>> =
        savedPlaceDao.observeAll()
            .map { entities -> entities.map { it.toDomain() } }

    override val todayGeofenceEvents: Flow<List<GeofenceTransitionRecord>> =
        dayBoundaryStartMs
            .flatMapLatest { sinceMs ->
                geofenceEventDao.observeSince(sinceMs)
                    .map { entities -> entities.map { it.toDomain() } }
            }

    @Volatile
    private var lastConfirmedPlaceName: String = ""

    @Volatile
    private var lastConfirmedPlaceKind: String = "custom"

    @Volatile
    private var geofenceStateHydrated: Boolean = false

    @Volatile
    private var lastPersistedGeofenceState: PersistedGeofenceState? = null

    init {
        travelCompanionCoordinator.registerReconnectFixCallback {
            runCatching {
                val anchored = adaptiveLocationEngine.isAnchoredAtHomeOrWorkWifi()
                uploadCurrentLocationNowInternal(
                    bypassCoalesceWindow = true,
                    useHighPrecisionBurst = !anchored,
                    resetKalmanFilter = !anchored,
                )
            }
        }
        scope.launch {
            privacySettingsStore.settings.collect { settings ->
                _isSharingActive.value = settings.locationSharingEnabled && !settings.isLocationStealthActive()
            }
        }
        // Schedule lightweight wakeups strictly at local midnight 00:00:01 so todayTrail /
        // todayGeofenceEvents NEVER stay frozen on yesterday's date!
        scope.launch {
            while (isActive) {
                refreshDayBoundary()
                val zone = ZoneId.systemDefault()
                val nextMidnightMs = LocalDate.now(zone).plusDays(1)
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
                val waitMs = (nextMidnightMs - System.currentTimeMillis() + 1_000L)
                    .coerceIn(30_000L, 24L * 60L * 60L * 1000L)
                delay(waitMs)
            }
        }
    }

    internal fun refreshDayBoundary(nowMs: Long = System.currentTimeMillis()) {
        val zone = ZoneId.systemDefault()
        val startMs = java.time.Instant.ofEpochMilli(nowMs)
            .atZone(zone)
            .toLocalDate()
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        if (dayBoundaryStartMs.value != startMs) {
            dayBoundaryStartMs.value = startMs
        }
    }

    override suspend fun startSharing() {
        setLocationShareMode(LocationShareMode.CONTINUOUS_BACKGROUND)
    }

    override suspend fun stopSharing() {
        setLocationShareMode(LocationShareMode.OFF)
    }

    override suspend fun setLocationShareMode(mode: LocationShareMode) {
        when (mode) {
            LocationShareMode.OFF -> {
                privacySettingsStore.update {
                    it.copy(
                        locationSharingEnabled = false,
                        locationShareMode = LocationShareMode.OFF,
                        locationPausedUntilEpochMs = 0L,
                    )
                }
                _isSharingActive.value = false
                LocationShareService.stopServiceSafely(context)
                dozeHeartbeatScheduler.cancelAll()
                motionEngine.reset()
                lastConfirmedPlaceName = ""
                lastConfirmedPlaceKind = "custom"
                lastPersistedGeofenceState = null
                runCatching { geofenceStateStore?.clear() }
            }

            LocationShareMode.FOREGROUND_ONLY -> {
                privacySettingsStore.update {
                    it.copy(
                        locationSharingEnabled = true,
                        locationShareMode = LocationShareMode.FOREGROUND_ONLY,
                        locationPausedUntilEpochMs = 0L,
                    )
                }
                _isSharingActive.value = true
                LocationShareService.stopServiceSafely(context)
                dozeHeartbeatScheduler.cancelAll()
                scope.launch { runCatching { uploadCurrentLocationNow() } }
            }

            LocationShareMode.CONTINUOUS_BACKGROUND -> {
                privacySettingsStore.update {
                    it.copy(
                        locationSharingEnabled = true,
                        locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND,
                        locationPausedUntilEpochMs = 0L,
                    )
                }
                _isSharingActive.value = true
                dozeHeartbeatScheduler.scheduleAll()
                LocationShareService.startServiceSafely(context)
                // Immediately trigger a first fix + upload so DualCity / Trail reflects live location right away
                scope.launch { runCatching { uploadCurrentLocationNow() } }
            }
        }
    }

    override suspend fun requestImmediateLocationSync(): GatewayResult<LocationSnapshot> {
        val settings = privacySettingsStore.currentSettings()
        if (settings.effectiveLocationShareMode == LocationShareMode.CONTINUOUS_BACKGROUND &&
            !settings.isLocationStealthActive()
        ) {
            dozeHeartbeatScheduler.scheduleAll()
            LocationShareService.startServiceSafely(context)
        }
        return uploadCurrentLocationNowInternal(
            bypassCoalesceWindow = true,
            useHighPrecisionBurst = true,
            resetKalmanFilter = true,
            isManualUserAction = true,
        )
    }

    override suspend fun updateActivityNote(note: String) {
        val clean = note.trim().take(60)
        privacySettingsStore.update { it.copy(locationActivityNote = clean) }
        uploadCoalescer.invalidateCache()
        val settings = privacySettingsStore.currentSettings()
        if (settings.locationSharingEnabled && !settings.isLocationStealthActive()) {
            runCatching {
                uploadCurrentLocationNowInternal(
                    bypassCoalesceWindow = true,
                    useHighPrecisionBurst = false,
                    resetKalmanFilter = false,
                )
            }
        }
    }

    override suspend fun pauseStealthOneHour() {
        val untilMs = System.currentTimeMillis() + 60L * 60L * 1000L
        privacySettingsStore.update {
            it.copy(locationPausedUntilEpochMs = untilMs)
        }
        _isSharingActive.value = false
        LocationShareService.stopServiceSafely(context)
        dozeHeartbeatScheduler.cancelLegacyDozeAlarm()
        revokeServerLocation()
    }

    override suspend fun resumeFromStealth() {
        privacySettingsStore.update {
            it.copy(locationPausedUntilEpochMs = 0L)
        }
        val settings = privacySettingsStore.currentSettings()
        when (settings.effectiveLocationShareMode) {
            LocationShareMode.CONTINUOUS_BACKGROUND -> {
                _isSharingActive.value = true
                dozeHeartbeatScheduler.scheduleAll()
                LocationShareService.startServiceSafely(context)
            }
            LocationShareMode.FOREGROUND_ONLY -> {
                _isSharingActive.value = true
                scope.launch { runCatching { uploadCurrentLocationNow() } }
            }
            LocationShareMode.OFF -> Unit
        }
    }

    override suspend fun revokeServerLocation(): GatewayResult<Boolean> {
        travelCompanionCoordinator.onLocationRevoked()
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        val result = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.revokeLocation(activeBase, token)
        }
        if (result is GatewayResult.Success) {
            _latestSnapshot.value = null
            kalmanFilter.reset()
            motionEngine.reset()
            lastConfirmedPlaceName = ""
            lastConfirmedPlaceKind = "custom"
            lastPersistedGeofenceState = null
            runCatching { geofenceStateStore?.clear() }
        }
        return result
    }

    override suspend fun uploadCurrentLocationNow(): GatewayResult<LocationSnapshot> =
        uploadCurrentLocationNowInternal(
            bypassCoalesceWindow = false,
            useHighPrecisionBurst = false,
            resetKalmanFilter = false,
        )

    /**
     * Unified 5-stage background location pipeline:
     * RawFix -> 1. Provider Arbitration & GNSS C/N0 Gate -> 2. Canonical WGS-84 ->
     * 3. Inertial ZVU + Accuracy-Circle Overlap + Adaptive 2D Kalman ->
     * 4. Multi-Sample Hysteresis Motion FSM & Geofence -> 5. TravelStateMachine & Upload.
     */
    override suspend fun processBackgroundLocationFix(fix: RawLocationFix): BackgroundLocationResult {
        return evaluatePipelineForFix(
            providedFix = fix,
            forceUpload = false,
            useHighPrecisionBurst = false,
            resetKalmanFilter = false,
            inertialOverride = null,
        )
    }

    internal suspend fun processBackgroundLocationFixForTest(
        fix: RawLocationFix,
        inertialOverride: InertialMotionSnapshot? = null,
        forceUpload: Boolean = false,
    ): BackgroundLocationResult = evaluatePipelineForFix(
        providedFix = fix,
        forceUpload = forceUpload,
        useHighPrecisionBurst = false,
        resetKalmanFilter = false,
        inertialOverride = inertialOverride,
    )

    internal suspend fun uploadCurrentLocationNowInternal(
        bypassCoalesceWindow: Boolean,
        useHighPrecisionBurst: Boolean = bypassCoalesceWindow,
        resetKalmanFilter: Boolean = bypassCoalesceWindow,
        isManualUserAction: Boolean = false,
    ): GatewayResult<LocationSnapshot> = uploadCoalescer.execute(
        bypassCoalesceWindow = bypassCoalesceWindow,
    ) {
        _isUploadingNow.value = true
        try {
            val outcome = evaluatePipelineForFix(
                providedFix = null,
                forceUpload = true,
                useHighPrecisionBurst = useHighPrecisionBurst,
                resetKalmanFilter = resetKalmanFilter,
                inertialOverride = null,
                isManualUserAction = isManualUserAction,
            )
            outcome.uploadResult
                ?: _latestSnapshot.value?.let { GatewayResult.Success(it) }
                ?: GatewayResult.Error("未能获取当前定位，请确认已授予定位权限并开启定位服务")
        } finally {
            _isUploadingNow.value = false
        }
    }

    private suspend fun evaluatePipelineForFix(
        providedFix: RawLocationFix?,
        forceUpload: Boolean,
        useHighPrecisionBurst: Boolean,
        resetKalmanFilter: Boolean,
        inertialOverride: InertialMotionSnapshot?,
        isManualUserAction: Boolean = false,
    ): BackgroundLocationResult {
        refreshDayBoundary()
        val settings = privacySettingsStore.currentSettings()
        if (settings.isLocationStealthActive()) {
            return BackgroundLocationResult(
                uploadResult = GatewayResult.Error("当前处于隐身暂停时段，已跳过位置上报"),
            )
        }

        val isWifiAnchored = adaptiveLocationEngine.isAnchoredAtHomeOrWorkWifi()
        val rawFix = providedFix ?: if (useHighPrecisionBurst) {
            if (isManualUserAction) {
                adaptiveLocationEngine.requestHighPrecisionBurstFix()
            } else {
                adaptiveLocationEngine.requestBackgroundHighPrecisionBurstFix()
                    ?: adaptiveLocationEngine.requestSingleFix(
                        timeoutMs = AdaptiveLocationEngine.WIFI_ANCHOR_NETWORK_TIMEOUT_MS,
                        allowHardwareGps = false,
                    )
            }
        } else {
            val allowGps = isManualUserAction || !isWifiAnchored
            val timeoutMs = if (allowGps) 10_000L else AdaptiveLocationEngine.WIFI_ANCHOR_NETWORK_TIMEOUT_MS
            adaptiveLocationEngine.requestSingleFix(
                timeoutMs = timeoutMs,
                allowHardwareGps = allowGps,
            )
        } ?: return BackgroundLocationResult(
            uploadResult = GatewayResult.Error("未能获取当前定位，请确认已授予定位权限并开启定位服务"),
        )

        // Stage 1: Provider arbitration & GNSS C/N0 + Speed accuracy gate
        val recentGpsRef = adaptiveLocationEngine.lastHardwareGpsFix.value
        if (!forceUpload && AdaptiveLocationEngine.shouldDropSecondaryProviderFix(rawFix, recentGpsRef)) {
            return BackgroundLocationResult(droppedAsSecondaryProvider = true)
        }

        val liveGnss = adaptiveLocationEngine.gnssQuality.value
        val liveGnssFresh = liveGnss.updatedAtMs > 0L &&
            (System.currentTimeMillis() - liveGnss.updatedAtMs) <= AdaptiveLocationEngine.GNSS_SNAPSHOT_MAX_AGE_MS
        val effectiveSatellitesUsedForDatum = rawFix.satellitesUsed ?: if (liveGnssFresh) liveGnss.satellitesUsed else null
        val effectiveStrongSats = rawFix.strongSatellitesUsed
            ?: if (liveGnssFresh) liveGnss.strongSatellitesUsed else null
        val effectiveSatellitesUsed = effectiveSatellitesUsedForDatum?.takeIf { it > 0 }
        val effectiveAvgCn0 = rawFix.avgCn0DbHz ?: if (liveGnssFresh) liveGnss.avgCn0DbHz.takeIf { it > 0f } else null
        val effectiveDualFreqL5 = rawFix.dualFreqL5Locked || (liveGnssFresh && liveGnss.dualFreqL5Locked)

        val indoorWeak = AdaptiveLocationEngine.isIndoorWeakFix(
            provider = rawFix.provider,
            accuracyMeters = rawFix.accuracyMeters,
            strongSatellitesUsed = effectiveStrongSats,
            satellitesUsed = effectiveSatellitesUsedForDatum,
            avgCn0DbHz = effectiveAvgCn0,
            extrasHint = rawFix.extrasHint,
        )
        val gatedSpeedMps = AdaptiveLocationEngine.resolveGatedSpeedMps(
            rawSpeedMps = rawFix.speedMps,
            hasSpeedAccuracy = rawFix.hasSpeedAccuracy,
            speedAccuracyMps = rawFix.speedAccuracyMps,
            indoorWeak = indoorWeak,
        )

        // Stage 2: Canonical WGS-84 normalization immediately upon fix ingestion
        val rawLat6 = CoordinateSystemDetector.roundSixDecimals(rawFix.latitude)
        val rawLon6 = CoordinateSystemDetector.roundSixDecimals(rawFix.longitude)
        val detectedRawCoordSystem = CoordinateSystemDetector.detectCoordSystem(
            latitude = rawLat6,
            longitude = rawLon6,
            provider = rawFix.provider,
            mode = settings.coordSystemMode,
            extrasHint = rawFix.extrasHint,
            recentHardwareGpsFix = recentGpsRef,
            fixTimestampMs = rawFix.timestampMs,
            accuracyMeters = rawFix.accuracyMeters,
            satellitesUsed = effectiveSatellitesUsedForDatum,
        )
        val (canonicalWgsLat, canonicalWgsLon) = CoordinateSystemDetector.toCanonicalWgs84(
            latitude = rawLat6,
            longitude = rawLon6,
            coordSystem = detectedRawCoordSystem,
        )
        val canonicalCoordSystem = CANONICAL_COORD_SYSTEM

        // Stage 3: Inertial ZVU Lock + Accuracy-Circle Overlap Stationary Anchor + Adaptive 2D Kalman
        val inertialSnapshot = inertialOverride ?: inertialMotionMonitor?.currentSnapshot(rawFix.timestampMs)
        val inertialStationary = inertialSnapshot?.isInertialStationary == true
        val kalmanOut = kalmanFilter.process(
            latitude = canonicalWgsLat,
            longitude = canonicalWgsLon,
            accuracyMeters = rawFix.accuracyMeters,
            timestampMs = rawFix.timestampMs,
            reportedSpeedMps = gatedSpeedMps,
            forceReset = resetKalmanFilter,
            indoorWeak = indoorWeak,
            inertialStationary = inertialStationary,
        )
        if (kalmanOut.rejectedAsOutlier && !resetKalmanFilter) {
            val cached = _latestSnapshot.value
            return BackgroundLocationResult(
                rejectedAsOutlier = true,
                uploadResult = cached?.let { GatewayResult.Success(it) },
            )
        }
        val fix = rawFix.copy(
            latitude = kalmanOut.latitude,
            longitude = kalmanOut.longitude,
            accuracyMeters = kalmanOut.accuracyMeters,
            speedMps = kalmanOut.speedMps,
            satellitesUsed = effectiveSatellitesUsedForDatum,
            strongSatellitesUsed = effectiveStrongSats,
            avgCn0DbHz = effectiveAvgCn0,
            dualFreqL5Locked = effectiveDualFreqL5,
        )

        // Stage 4: Multi-Sample Hysteresis Motion FSM + Persistent Schmitt-Trigger Geofence
        val places = savedPlaces.first()
        hydrateGeofenceStateIfNeeded(places)
        val decision = motionEngine.evaluate(
            latitude = fix.latitude,
            longitude = fix.longitude,
            speedMps = fix.speedMps,
            accuracyMeters = fix.accuracyMeters,
            timestampMs = fix.timestampMs,
            savedPlaces = places,
            indoorWeak = indoorWeak,
            strongSatellitesUsed = effectiveStrongSats,
            inertialSnapshot = inertialSnapshot,
            bearingDegrees = fix.bearing,
            effectiveDisplacementMeters = kalmanOut.effectiveDisplacementMeters,
            stationaryAnchorLocked = kalmanOut.stationaryAnchorLocked,
        )
        _motionState.value = decision.motionState.wireValue
        adaptiveLocationEngine.applyPowerMode(decision.powerMode)

        val lat6 = CoordinateSystemDetector.roundSixDecimals(fix.latitude)
        val lon6 = CoordinateSystemDetector.roundSixDecimals(fix.longitude)

        // Persist Arrival / Departure geofence transition timeline locally
        when (decision.geofenceEvent) {
            GeofenceEventType.ENTER -> {
                lastConfirmedPlaceName = decision.matchedPlace.name
                lastConfirmedPlaceKind = decision.matchedPlace.kind
                if (lastConfirmedPlaceName.isNotBlank()) {
                    geofenceEventDao.insert(
                        GeofenceEventEntity(
                            placeName = lastConfirmedPlaceName,
                            placeKind = lastConfirmedPlaceKind,
                            eventType = "enter",
                            latitude = lat6,
                            longitude = lon6,
                            occurredAtMs = fix.timestampMs,
                        ),
                    )
                    geofenceEventDao.pruneOlderThan(System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L)
                }
            }
            GeofenceEventType.EXIT -> {
                if (lastConfirmedPlaceName.isNotBlank()) {
                    geofenceEventDao.insert(
                        GeofenceEventEntity(
                            placeName = lastConfirmedPlaceName,
                            placeKind = lastConfirmedPlaceKind,
                            eventType = "exit",
                            latitude = lat6,
                            longitude = lon6,
                            occurredAtMs = fix.timestampMs,
                        ),
                    )
                    lastConfirmedPlaceName = ""
                    lastConfirmedPlaceKind = "custom"
                }
            }
            else -> Unit
        }
        persistGeofenceStateIfChanged()

        // Stage 5: TravelStateMachine + Upload (gated by decision.shouldUpload unless forced)
        val prevSnap = _latestSnapshot.value
        val prevGeoCity = if (prevSnap != null &&
            (prevSnap.latitude != 0.0 || prevSnap.longitude != 0.0) &&
            CoordinateSystemDetector.distanceMeters(prevSnap.latitude, prevSnap.longitude, lat6, lon6) < 50_000.0
        ) {
            prevSnap.resolvedAmap?.city.orEmpty()
        } else {
            ""
        }
        val travelEnrichment = travelCompanionCoordinator.onLocationFixEvaluated(
            fix = fix,
            decision = decision,
            savedPlaces = places,
            coordSystem = canonicalCoordSystem,
            resolvedCity = prevGeoCity,
            resolvedPlaceLabel = if (decision.matchedPlace.matched) decision.matchedPlace.name else "",
        )

        if (!forceUpload && !decision.shouldUpload) {
            return BackgroundLocationResult(
                decision = decision,
                uploaded = false,
            )
        }

        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) {
            return BackgroundLocationResult(
                decision = decision,
                uploaded = false,
                uploadResult = GatewayResult.Error("尚未连接陪伴小屋"),
            )
        }

        val label = formatLocationLabel(
            activityNote = settings.locationActivityNote,
            matchedPlaceName = if (decision.matchedPlace.matched) decision.matchedPlace.name else "",
        )

        val request = LocationUploadRequest(
            latitude = lat6,
            longitude = lon6,
            provider = fix.provider,
            coordSystem = canonicalCoordSystem,
            accuracyM = fix.accuracyMeters.toDouble(),
            altitudeM = fix.altitudeMeters,
            speedMps = fix.speedMps.toDouble(),
            bearing = fix.bearing?.toDouble(),
            capturedAt = fix.timestampMs / 1000.0,
            label = label,
            motionState = decision.motionState.wireValue,
            geofenceEvent = decision.geofenceEvent?.wireValue,
            place = decision.matchedPlace,
            travelPhase = travelEnrichment.travelPhase,
            travelMode = travelEnrichment.travelMode,
            baroHpa = travelEnrichment.baroHpa,
            airplaneMode = travelEnrichment.airplaneMode,
            satellitesUsed = effectiveSatellitesUsed,
            avgCn0DbHz = effectiveAvgCn0?.toDouble(),
            dualFreqL5 = if (effectiveDualFreqL5) true else null,
        )

        val uploadResult = if (forceUpload) {
            executeLocationUpload(
                original = settings,
                baseUrl = baseUrl,
                request = request,
                fix = fix,
                lat6 = lat6,
                lon6 = lon6,
                coordSystem = canonicalCoordSystem,
                places = places,
                decision = decision,
            )
        } else {
            uploadCoalescer.execute(bypassCoalesceWindow = decision.geofenceEvent != null) {
                executeLocationUpload(
                    original = settings,
                    baseUrl = baseUrl,
                    request = request,
                    fix = fix,
                    lat6 = lat6,
                    lon6 = lon6,
                    coordSystem = canonicalCoordSystem,
                    places = places,
                    decision = decision,
                )
            }
        }
        return BackgroundLocationResult(
            decision = decision,
            uploaded = uploadResult is GatewayResult.Success,
            uploadResult = uploadResult,
        )
    }

    private suspend fun executeLocationUpload(
        original: com.companion.space.core.model.PrivacySettings,
        baseUrl: String,
        request: LocationUploadRequest,
        fix: RawLocationFix,
        lat6: Double,
        lon6: Double,
        coordSystem: String,
        places: List<SavedPlace>,
        decision: MotionGeofenceDecision,
    ): GatewayResult<LocationSnapshot> {
        val result = withAutoAuthRetry(baseUrl) { activeBase, token ->
            val latest = privacySettingsStore.currentSettings()
            if (original.pairingId != latest.pairingId || original.locationGrantId != latest.locationGrantId ||
                latest.isLocationStealthActive()
            ) GatewayResult.Error("位置授权已变更", httpCode = 403)
            else apiClient.uploadLocation(activeBase, token, request)
        }
        if (result is GatewayResult.Error && (result.httpCode == 0 || result.httpCode >= 500)) {
            travelCompanionCoordinator.enqueueFailedLocationUpload(request, original)
        }
        if (result is GatewayResult.Success) {
            val serverSnap = result.data
            var snapshot = serverSnap.copy(
                available = true,
                latitude = if (serverSnap.latitude != 0.0) serverSnap.latitude else lat6,
                longitude = if (serverSnap.longitude != 0.0) serverSnap.longitude else lon6,
                exactLatitude = serverSnap.exactLatitude ?: lat6,
                exactLongitude = serverSnap.exactLongitude ?: lon6,
                coordSystem = serverSnap.coordSystem.ifBlank { coordSystem },
                provider = serverSnap.provider.ifBlank { fix.provider },
                accuracyM = if (serverSnap.accuracyM > 0.0) serverSnap.accuracyM else fix.accuracyMeters.toDouble(),
            )

            // If server response didn't carry a resolved human address, resolve via 3-tier geocoder!
            val serverPreview = snapshot.resolvedPreview
            if (ThreeTierReverseGeocoder.isUnresolvedPlaceholder(serverPreview)) {
                val activeToken = authRepository.getActiveSessionToken()
                val geo = reverseGeocoder.resolve(
                    latitude = lat6,
                    longitude = lon6,
                    gatewayBaseUrl = baseUrl,
                    bearerToken = activeToken,
                    savedPlaces = places,
                )
                snapshot = snapshot.copy(
                    effectivePromptPreview = geo.displayLabel,
                    amap = snapshot.amap ?: if (geo.city.isNotBlank() || geo.district.isNotBlank()) {
                        AmapGeoInfo(
                            city = geo.city,
                            district = geo.district,
                            street = geo.street,
                            poi = geo.poi,
                            areaLabel = listOf(geo.city, geo.district).filter { it.isNotBlank() }.joinToString(" "),
                            streetLabel = listOf(geo.district, geo.street).filter { it.isNotBlank() }.joinToString(" "),
                            preciseLabel = geo.displayLabel,
                            formattedAddress = geo.displayLabel,
                        )
                    } else {
                        null
                    },
                )
            }

            val finalLabel = ThreeTierReverseGeocoder.sanitizeDisplayLabel(
                rawLabel = snapshot.resolvedPreview,
                latitude = lat6,
                longitude = lon6,
                savedPlaces = places,
            )

            _latestSnapshot.value = snapshot
            _lastSuccessfulUploadAtMs.value = System.currentTimeMillis()
            val latestTrail = locationTrailDao.getLatest()?.toDomain()
            if (latestTrail != null && LocationTrailDeduplicator.shouldMergeIntoLatest(
                    latest = latestTrail,
                    newLat = lat6,
                    newLon = lon6,
                    newLabel = finalLabel,
                    newTimestampMs = fix.timestampMs,
                )
            ) {
                locationTrailDao.updatePoint(
                    id = latestTrail.id,
                    latitude = lat6,
                    longitude = lon6,
                    accuracyMeters = fix.accuracyMeters,
                    addressLabel = finalLabel,
                    motionState = decision.motionState.wireValue,
                    recordedAtMs = maxOf(latestTrail.recordedAtMs, fix.timestampMs),
                )
            } else {
                locationTrailDao.insert(
                    LocationTrailEntity(
                        latitude = lat6,
                        longitude = lon6,
                        coordSystem = coordSystem,
                        provider = fix.provider,
                        accuracyMeters = fix.accuracyMeters,
                        addressLabel = finalLabel,
                        motionState = decision.motionState.wireValue,
                        recordedAtMs = fix.timestampMs,
                        firstRecordedAtMs = fix.timestampMs,
                    ),
                )
            }
            // Backfill any unresolved recent Room trail points (e.g. from offline fixes or legacy rows)
            scope.launch {
                runCatching { backfillUnresolvedTrailLabels(places, baseUrl) }
            }
            // Keep local trail rolling over 7 days
            locationTrailDao.pruneOlderThan(System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L)
            return GatewayResult.Success(snapshot)
        }
        return result
    }

    internal suspend fun backfillUnresolvedTrailLabels(
        places: List<SavedPlace>,
        gatewayBaseUrl: String,
    ): Int {
        val recent = locationTrailDao.getRecent(startOfTodayEpochMs(), limit = 40)
        val unresolved = recent.filter { ThreeTierReverseGeocoder.isUnresolvedPlaceholder(it.addressLabel) }
        if (unresolved.isEmpty()) return 0
        val token = authRepository.getActiveSessionToken()
        var updatedCount = 0
        for (row in unresolved) {
            val geo = reverseGeocoder.resolve(
                latitude = row.latitude,
                longitude = row.longitude,
                gatewayBaseUrl = gatewayBaseUrl,
                bearerToken = token,
                savedPlaces = places,
            )
            if (geo.displayLabel.isNotBlank() && geo.displayLabel != row.addressLabel) {
                locationTrailDao.updateAddressLabel(row.id, geo.displayLabel)
                updatedCount++
            }
        }
        return updatedCount
    }

    override suspend fun sendHeartbeat(): GatewayResult<LocationSnapshot> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        val result = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.sendLocationHeartbeat(activeBase, token)
        }
        if (result is GatewayResult.Success) {
            _latestSnapshot.value = result.data
            _lastSuccessfulUploadAtMs.value = System.currentTimeMillis()
        }
        return result
    }

    override suspend fun savePlace(place: SavedPlace) {
        val (wgsLat, wgsLon) = CoordinateSystemDetector.toCanonicalWgs84(
            latitude = place.latitude,
            longitude = place.longitude,
            coordSystem = place.coordSystem,
        )
        savedPlaceDao.upsert(
            SavedPlaceEntity.fromDomain(
                place.copy(
                    latitude = wgsLat,
                    longitude = wgsLon,
                    coordSystem = CANONICAL_COORD_SYSTEM,
                ),
            ),
        )
    }

    override suspend fun deletePlace(id: Long) {
        savedPlaceDao.deleteById(id)
    }

    private suspend fun hydrateGeofenceStateIfNeeded(places: List<SavedPlace>) {
        if (geofenceStateHydrated) return
        geofenceStateHydrated = true
        val store = geofenceStateStore ?: return
        val persisted = runCatching { store.read() }.getOrNull() ?: return
        lastPersistedGeofenceState = persisted
        if (persisted.activePlaceId != null) {
            motionEngine.restorePersistedState(persisted, places)
        }
        if (persisted.lastConfirmedPlaceName.isNotBlank()) {
            lastConfirmedPlaceName = persisted.lastConfirmedPlaceName
            lastConfirmedPlaceKind = persisted.lastConfirmedPlaceKind
        }
    }

    private suspend fun persistGeofenceStateIfChanged() {
        val store = geofenceStateStore ?: return
        val exported = motionEngine.exportPersistedState().copy(
            lastConfirmedPlaceName = lastConfirmedPlaceName,
            lastConfirmedPlaceKind = lastConfirmedPlaceKind,
        )
        if (exported != lastPersistedGeofenceState) {
            lastPersistedGeofenceState = exported
            runCatching { store.save(exported) }
        }
    }

    private fun startOfTodayEpochMs(): Long {
        val zone = ZoneId.systemDefault()
        return LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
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
        const val CANONICAL_COORD_SYSTEM = "wgs84"
        const val ACTIVITY_NOTE_PREFIX = "活动备注："

        /**
         * Formats `POST /location.label`: when the user sets an Activity Note, strictly emits
         * `"活动备注：<note>"` so gateway `sanitize_activity_note(label, require_prefix=True)`
         * recognizes and injects it into companion context cleanly.
         */
        fun formatLocationLabel(activityNote: String, matchedPlaceName: String): String {
            val cleanNote = activityNote.trim()
            if (cleanNote.isNotEmpty()) {
                return if (cleanNote.startsWith(ACTIVITY_NOTE_PREFIX)) cleanNote else "$ACTIVITY_NOTE_PREFIX$cleanNote"
            }
            return matchedPlaceName.trim()
        }
    }
}
