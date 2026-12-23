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
import com.companion.space.core.location.BootRecoveryReceiver
import com.companion.space.core.location.LocationRecovery
import com.companion.space.core.location.locationRecovery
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
import dagger.Lazy
import com.companion.space.core.model.AmapGeoInfo
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GeofenceTransitionRecord
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.location.forStorage
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import kotlinx.coroutines.flow.collectLatest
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
    private val travelCompanionCoordinator: Lazy<TravelCompanionCoordinator>,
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
        travelCompanionCoordinator: Lazy<TravelCompanionCoordinator>,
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
        travelCompanionCoordinator = Lazy { travelCompanionCoordinator },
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
    private val recoveryMutex = Mutex()
    private val commitFix = Mutex()
    @Volatile private var placeRevision = 0L
    private var labelJob: Job? = null
    override val latestSnapshot: StateFlow<LocationSnapshot?> = _latestSnapshot.asStateFlow()

    private val foreground = MutableStateFlow(false)
    private val appVisible get() = foreground.value
    private val _isSharingActive = MutableStateFlow(false)
    override val isSharingActive: StateFlow<Boolean> = _isSharingActive.asStateFlow()

    private val _motionState = MutableStateFlow("stationary")
    override val motionState: StateFlow<String> = _motionState.asStateFlow()

    private val _lastSuccessfulUploadAtMs = MutableStateFlow(0L)
    override val lastSuccessfulUploadAtMs: StateFlow<Long> = _lastSuccessfulUploadAtMs.asStateFlow()

    private val _isUploadingNow = MutableStateFlow(false)
    private val activeUploads = java.util.concurrent.atomic.AtomicInteger()
    private val sampleMutex = Mutex()
    @Volatile private var latestSample: RawLocationFix? = null
    private var latestSampleGrant = ""

    private data class UploadKey(
        val pairingId: String,
        val grantId: String,
        val manual: Boolean,
        val burst: Boolean,
        val recoveryAfterMs: Long,
    )

    override val liveTelemetry: StateFlow<LocationLiveTelemetry> = combine(
        adaptiveLocationEngine.gnssQuality,
        networkReconnectMonitor.isVpnConnected,
        networkReconnectMonitor.isOnline,
        _latestSnapshot,
        combine(_lastSuccessfulUploadAtMs, _isUploadingNow) { syncedAt, uploading -> syncedAt to uploading },
    ) { gnss, vpnUp, online, snap, (syncedAt, uploading) ->
        val snapSyncedAt = snap?.takeIf { it.available }?.let { (it.capturedAt * 1000).toLong() } ?: 0L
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

    private val reconnectCallbackRegistered = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun travelCoordinator(): TravelCompanionCoordinator {
        val coordinator = travelCompanionCoordinator.get()
        if (reconnectCallbackRegistered.compareAndSet(false, true)) {
            coordinator.registerReconnectFixCallback {
                runCatching {
                    val anchored = adaptiveLocationEngine.isAnchoredAtHomeOrWorkWifi()
                    uploadCurrentLocationNowInternal(
                        bypassCoalesceWindow = true,
                        useHighPrecisionBurst = !anchored,
                        resetKalmanFilter = !anchored,
                    )
                }
            }
        }
        return coordinator
    }

    init {
        scope.launch {
            combine(privacySettingsStore.settings, LocationShareService.serviceRunning, foreground) { settings, running, visible ->
                val eligible = when (settings.effectiveLocationShareMode) {
                    LocationShareMode.CONTINUOUS_BACKGROUND -> running
                    LocationShareMode.FOREGROUND_ONLY -> visible
                    LocationShareMode.OFF -> false
                }
                eligible to settings.locationPausedUntilEpochMs
            }.collectLatest { (eligible, until) ->
                if (eligible) {
                    travelCoordinator()
                }
                val remaining = until - System.currentTimeMillis()
                if (eligible && remaining > 0L) {
                    _isSharingActive.value = false
                    delay(remaining)
                }
                _isSharingActive.value = eligible && until <= System.currentTimeMillis() &&
                    adaptiveLocationEngine.hasLocationPermission()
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

    override fun setAppVisible(visible: Boolean) {
        foreground.value = visible
    }

    override suspend fun startSharing() = setLocationShareMode(LocationShareMode.FOREGROUND_ONLY)

    override suspend fun stopSharing() = setLocationShareMode(LocationShareMode.OFF)

    override suspend fun setLocationShareMode(mode: LocationShareMode) {
        val current = privacySettingsStore.currentSettings()
        if (mode != LocationShareMode.OFF && current.isLocationStealthActive()) {
            throw IllegalStateException("请先结束隐身，再选择共享方式")
        }
        privacySettingsStore.update {
            it.copy(
                locationSharingEnabled = mode != LocationShareMode.OFF,
                locationShareMode = mode,
            )
        }
        dozeHeartbeatScheduler.cancelResumption()
        if (mode == LocationShareMode.CONTINUOUS_BACKGROUND) {
            recoverSharing()
        } else {
            LocationShareService.stopServiceSafely(context)
            dozeHeartbeatScheduler.cancelAll()
        }
        if (mode == LocationShareMode.OFF) {
            runCatching { revokeServerLocation() }.onFailure { clearLocalLocation() }
        } else scope.launch { runCatching { uploadCurrentLocationNow() } }
    }

    private suspend fun clearLocalLocation() {
        labelJob?.cancel()
        reverseGeocoder.clearCache()
        _latestSnapshot.value = null
        _lastSuccessfulUploadAtMs.value = 0L
        uploadCoalescer.invalidateCache()
        latestSample = null
        latestSampleGrant = ""
        motionEngine.reset()
        kalmanFilter.reset()
        lastConfirmedPlaceName = ""
        lastConfirmedPlaceKind = "custom"
        lastPersistedGeofenceState = null
        runCatching { geofenceStateStore?.clear() }
        travelCoordinator().onLocationRevoked()
    }

    override suspend fun requestImmediateLocationSync(): GatewayResult<LocationSnapshot> {
        return uploadCurrentLocationNowInternal(
            bypassCoalesceWindow = true,
            useHighPrecisionBurst = true,
            resetKalmanFilter = true,
            isManualUserAction = true,
        )
    }

    override suspend fun reacquireExpiredLocation(): GatewayResult<LocationSnapshot> {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.allowsBackgroundLocationWork()) return GatewayResult.Error("位置共享已暂停")
        val expiredAt = System.currentTimeMillis()
        var result = uploadCurrentLocationNowInternal(
            bypassCoalesceWindow = true,
            resetKalmanFilter = false,
            recoveryAfterMs = expiredAt,
        )
        if (result is GatewayResult.Error && result.errorCode == "waiting_for_fix") {
            val current = privacySettingsStore.currentSettings()
            if (current.pairingId == settings.pairingId && current.locationGrantId == settings.locationGrantId &&
                current.allowsBackgroundLocationWork()
            ) {
                result = uploadCurrentLocationNowInternal(
                    bypassCoalesceWindow = true,
                    resetKalmanFilter = false,
                    recoveryAfterMs = expiredAt,
                )
            }
        }
        return result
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
        dozeHeartbeatScheduler.cancelAll()
        revokeServerLocation()
    }

    override suspend fun resumeFromStealth() {
        dozeHeartbeatScheduler.cancelResumption()
        privacySettingsStore.update {
            it.copy(locationPausedUntilEpochMs = 0L)
        }
        val settings = privacySettingsStore.currentSettings()
        when (settings.effectiveLocationShareMode) {
            LocationShareMode.CONTINUOUS_BACKGROUND -> recoverSharing()
            LocationShareMode.FOREGROUND_ONLY -> {
                scope.launch { runCatching { uploadCurrentLocationNow() } }
            }
            LocationShareMode.OFF -> Unit
        }
    }

    override suspend fun recoverSharing(expectedGrant: String?): Boolean = recoveryMutex.withLock {
        val settings = privacySettingsStore.currentSettings()
        val granted = if (appVisible || LocationShareService.isServiceRunning) {
            adaptiveLocationEngine.hasLocationPermission()
        } else BootRecoveryReceiver.hasBackgroundLocationFgsPermissions(context)
        when (settings.locationRecovery(System.currentTimeMillis(), granted, LocationShareService.isServiceRunning, expectedGrant)) {
            LocationRecovery.STOP -> false
            LocationRecovery.WAIT -> {
                dozeHeartbeatScheduler.scheduleResumption(settings.locationGrantId, settings.locationPausedUntilEpochMs)
                false
            }
            LocationRecovery.NEEDS_FOREGROUND -> {
                _isSharingActive.value = false
                dozeHeartbeatScheduler.cancelAll()
                if (!settings.isLocationStealthActive()) BootRecoveryReceiver.postGracefulResumeNotification(context)
                false
            }
            LocationRecovery.RUNNING -> true
            LocationRecovery.START -> {
                if (authRepository.getGatewayBaseUrl().isBlank()) return@withLock false
                val latest = privacySettingsStore.currentSettings()
                if (latest.locationGrantId != settings.locationGrantId || !latest.allowsBackgroundLocationWork() ||
                    !authRepository.authState.value.hasSession || authRepository.authState.value.pairingId != latest.pairingId
                ) return@withLock false
                val started = LocationShareService.startServiceSafely(context, fromBackground = !appVisible)
                if (!started) BootRecoveryReceiver.postGracefulResumeNotification(context)
                started
            }
        }
    }

    override suspend fun revokeServerLocation(): GatewayResult<Boolean> {
        val pairing = authRepository.authState.value.pairingId
        privacySettingsStore.update { it.copy(locationGrantId = java.util.UUID.randomUUID().toString()) }
        val current = privacySettingsStore.currentSettings()
        if (current.effectiveLocationShareMode == LocationShareMode.CONTINUOUS_BACKGROUND &&
            current.isLocationStealthActive() && BootRecoveryReceiver.hasBackgroundLocationFgsPermissions(context)
        ) dozeHeartbeatScheduler.scheduleResumption(current.locationGrantId, current.locationPausedUntilEpochMs)
        clearLocalLocation()
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        return withAutoAuthRetry(baseUrl) { activeBase, token ->
            if (authRepository.authState.value.pairingId != pairing) GatewayResult.Error("配对已变更")
            else apiClient.revokeLocation(activeBase, token)
        }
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
        nowMs = fix.timestampMs,
    )

    internal suspend fun uploadCurrentLocationNowInternal(
        bypassCoalesceWindow: Boolean,
        useHighPrecisionBurst: Boolean = bypassCoalesceWindow,
        resetKalmanFilter: Boolean = bypassCoalesceWindow,
        isManualUserAction: Boolean = false,
        recoveryAfterMs: Long = 0L,
    ): GatewayResult<LocationSnapshot> {
        val settings = privacySettingsStore.currentSettings()
        val key = UploadKey(
            settings.pairingId, settings.locationGrantId, isManualUserAction, useHighPrecisionBurst, recoveryAfterMs,
        )
        return uploadCoalescer.execute(bypassCoalesceWindow, key) {
            activeUploads.incrementAndGet()
            _isUploadingNow.value = true
            try {
                val outcome = evaluatePipelineForFix(
                    providedFix = null,
                    forceUpload = true,
                    useHighPrecisionBurst = useHighPrecisionBurst,
                    resetKalmanFilter = resetKalmanFilter,
                    inertialOverride = null,
                    isManualUserAction = isManualUserAction,
                    key = key,
                )
                outcome.uploadResult ?: GatewayResult.Error("暂未取得新定位，请稍后重试", errorCode = "waiting_for_fix")
            } finally {
                _isUploadingNow.value = activeUploads.decrementAndGet() > 0
            }
        }
    }

    private suspend fun evaluatePipelineForFix(
        providedFix: RawLocationFix?,
        forceUpload: Boolean,
        useHighPrecisionBurst: Boolean,
        resetKalmanFilter: Boolean,
        inertialOverride: InertialMotionSnapshot?,
        isManualUserAction: Boolean = false,
        key: UploadKey? = null,
        nowMs: Long? = null,
    ): BackgroundLocationResult {
        refreshDayBoundary()
        val settings = privacySettingsStore.currentSettings()
        if ((key != null && (settings.pairingId != key.pairingId || settings.locationGrantId != key.grantId)) ||
            !settings.allowsLocationUpdate(appVisible, isManualUserAction)
        ) {
            return BackgroundLocationResult(
                uploadResult = GatewayResult.Error("当前共享方式不允许这次位置上报"),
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

        val ageMs = (nowMs ?: System.currentTimeMillis()) - rawFix.timestampMs
        if (ageMs !in -5_000L..60_000L || rawFix.timestampMs < (key?.recoveryAfterMs ?: 0L)) {
            return BackgroundLocationResult(uploadResult = GatewayResult.Error("正在等待新定位", errorCode = "waiting_for_fix"))
        }
        val latestSettings = privacySettingsStore.currentSettings()
        if (!latestSettings.allowsLocationUpdate(appVisible, isManualUserAction) ||
            latestSettings.locationGrantId != settings.locationGrantId || settings.pairingId != latestSettings.pairingId
        ) return BackgroundLocationResult(uploadResult = GatewayResult.Error("位置授权已变更"))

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
        val kalmanOut = sampleMutex.withLock {
            val previous = latestSample?.takeIf { latestSampleGrant == settings.locationGrantId }
            if (previous != null && (rawFix.timestampMs < previous.timestampMs ||
                    (rawFix.timestampMs == previous.timestampMs && rawFix.latitude == previous.latitude &&
                        rawFix.longitude == previous.longitude)
                )
            ) return BackgroundLocationResult(uploadResult = GatewayResult.Error("正在等待新定位", errorCode = "waiting_for_fix"))
            latestSample = rawFix
            latestSampleGrant = settings.locationGrantId
            kalmanFilter.process(
                latitude = canonicalWgsLat,
                longitude = canonicalWgsLon,
                accuracyMeters = rawFix.accuracyMeters,
                timestampMs = rawFix.timestampMs,
                reportedSpeedMps = gatedSpeedMps,
                forceReset = resetKalmanFilter,
                indoorWeak = indoorWeak,
                inertialStationary = inertialStationary,
            )
        }
        if (kalmanOut.rejectedAsOutlier && !resetKalmanFilter) {
            return BackgroundLocationResult(
                rejectedAsOutlier = true,
                uploadResult = GatewayResult.Error("定位偏差较大，正在等待确认", errorCode = "waiting_for_fix"),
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
        val revision = placeRevision
        val places = savedPlaces.first()
        val lat6 = CoordinateSystemDetector.roundSixDecimals(fix.latitude)
        val lon6 = CoordinateSystemDetector.roundSixDecimals(fix.longitude)
        val decision = commitFix.withLock {
            if (revision != placeRevision || rawFix.timestampMs < (latestSample?.timestampMs ?: 0L)) {
                return BackgroundLocationResult()
            }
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
            if (decision.confirmMotion) adaptiveLocationEngine.confirmMotionIfNeeded()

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
            decision
        }
        if (revision != placeRevision) return BackgroundLocationResult()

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
        val travelEnrichment = travelCoordinator().onLocationFixEvaluated(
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

        val owner = authRepository.authState.value
        val verified = owner.hasVerifiedOwner && owner.locationReceipts && settings.pairingId == owner.pairingId
        val request = LocationUploadRequest(
            requestId = if (verified) java.util.UUID.randomUUID().toString() else "",
            expectedGatewayId = if (verified) owner.gatewayId.ifBlank { null } else null,
            expectedUserId = if (verified) owner.userId.ifBlank { null } else null,
            expectedPersonaId = if (verified) owner.personaId.ifBlank { null } else null,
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

        val uploadResult = executeLocationUpload(
            original = settings,
            manual = isManualUserAction,
            baseUrl = baseUrl,
            request = request,
            revision = revision,
            fix = fix,
            lat6 = lat6,
            lon6 = lon6,
            coordSystem = canonicalCoordSystem,
            places = places,
            decision = decision,
        )
        return BackgroundLocationResult(
            decision = decision,
            uploaded = uploadResult is GatewayResult.Success,
            uploadResult = uploadResult,
        )
    }

    private suspend fun executeLocationUpload(
        original: com.companion.space.core.model.PrivacySettings,
        manual: Boolean,
        baseUrl: String,
        request: LocationUploadRequest,
        revision: Long,
        fix: RawLocationFix,
        lat6: Double,
        lon6: Double,
        coordSystem: String,
        places: List<SavedPlace>,
        decision: MotionGeofenceDecision,
    ): GatewayResult<LocationSnapshot> {
        val result = withAutoAuthRetry(baseUrl) { activeBase, token ->
            val latest = privacySettingsStore.currentSettings()
            if (revision != placeRevision || original.pairingId != latest.pairingId || original.locationGrantId != latest.locationGrantId ||
                !latest.allowsLocationUpdate(appVisible, manual)
            ) GatewayResult.Error("位置授权已变更", httpCode = 403)
            else apiClient.uploadLocation(activeBase, token, request)
        }
        val active = privacySettingsStore.currentSettings()
        if (revision != placeRevision || active.locationGrantId != original.locationGrantId || active.pairingId != original.pairingId ||
            !active.allowsLocationUpdate(appVisible, manual)
        ) return GatewayResult.Error("位置授权已变更")
        if (!manual && result is GatewayResult.Error && (result.httpCode == 0 || result.httpCode >= 500)) {
            travelCoordinator().enqueueFailedLocationUpload(request, original)
        }
        if (result is GatewayResult.Success) return commitFix.withLock {
            val serverSnap = result.data
            val snapshot = serverSnap.copy(
                available = true,
                capturedAt = fix.timestampMs / 1000.0,
                latitude = if (serverSnap.latitude != 0.0) serverSnap.latitude else lat6,
                longitude = if (serverSnap.longitude != 0.0) serverSnap.longitude else lon6,
                exactLatitude = serverSnap.exactLatitude ?: lat6,
                exactLongitude = serverSnap.exactLongitude ?: lon6,
                coordSystem = serverSnap.coordSystem.ifBlank { coordSystem },
                provider = serverSnap.provider.ifBlank { fix.provider },
                accuracyM = if (serverSnap.accuracyM > 0.0) serverSnap.accuracyM else fix.accuracyMeters.toDouble(),
            )

            val current = privacySettingsStore.currentSettings()
            if (revision != placeRevision || current.pairingId != original.pairingId || current.locationGrantId != original.locationGrantId ||
                !current.allowsLocationUpdate(appVisible, manual)
            ) return@withLock GatewayResult.Error("位置授权已变更")
            val previous = _latestSnapshot.value
            if (previous != null && (previous.capturedAt > snapshot.capturedAt ||
                    (previous.capturedAt == snapshot.capturedAt && previous.receivedAt >= snapshot.receivedAt))
            ) {
                return@withLock GatewayResult.Error("已有更新的定位", errorCode = "stale_location")
            }
            val finalLabel = ThreeTierReverseGeocoder.sanitizeDisplayLabel(
                rawLabel = snapshot.resolvedPreview,
                latitude = lat6,
                longitude = lon6,
                savedPlaces = places,
            )

            _latestSnapshot.value = snapshot
            _lastSuccessfulUploadAtMs.value = fix.timestampMs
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
            // Publish the acknowledged fix before optional name resolution. Superseded
            // responses cannot overwrite the next sample or revive a revoked grant.
            labelJob?.cancel()
            labelJob = scope.launch {
                val latest = privacySettingsStore.currentSettings()
                if (latest.locationGrantId != original.locationGrantId || latest.pairingId != original.pairingId) return@launch
                val unresolved = ThreeTierReverseGeocoder.isUnresolvedPlaceholder(snapshot.resolvedPreview)
                if (unresolved && latest.allowsLocationUpdate(appVisible, manual)) {
                    val geo = reverseGeocoder.resolve(
                        latitude = lat6,
                        longitude = lon6,
                        gatewayBaseUrl = baseUrl,
                        savedPlaces = places,
                        allowExternal = latest.externalAddressLookup,
                        pairingId = latest.pairingId,
                    )
                    val settings = privacySettingsStore.currentSettings()
                    if (!isActive || revision != placeRevision || settings.pairingId != original.pairingId ||
                        settings.locationGrantId != original.locationGrantId || settings.isLocationStealthActive() ||
                        (geo.tier > 1 && !settings.externalAddressLookup)
                    ) return@launch
                    if (geo.displayLabel.isNotBlank()) {
                        _latestSnapshot.compareAndSet(
                            snapshot, snapshot.copy(effectivePromptPreview = geo.displayLabel, amap = snapshot.amap ?:
                                AmapGeoInfo(city = geo.city, district = geo.district, street = geo.street,
                                    poi = geo.poi, formattedAddress = geo.displayLabel)),
                        )
                    }
                }
                try {
                    backfillUnresolvedTrailLabels(places, baseUrl)
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Best-effort background backfill: never crash if DB closes during teardown
                }
            }
            // Keep local trail rolling over 7 days
            locationTrailDao.pruneOlderThan(System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L)
            GatewayResult.Success(snapshot)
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
        val owner = privacySettingsStore.currentSettings()
        var updatedCount = 0
        for (row in unresolved) {
            val geo = reverseGeocoder.resolve(
                latitude = row.latitude,
                longitude = row.longitude,
                gatewayBaseUrl = gatewayBaseUrl,
                pairingId = owner.pairingId,
                savedPlaces = places,
            )
            if (geo.displayLabel.isNotBlank() && geo.displayLabel != row.addressLabel) {
                val current = privacySettingsStore.currentSettings()
                if (current.locationGrantId != owner.locationGrantId || current.pairingId != owner.pairingId) break
                updatedCount += locationTrailDao.updateAddressLabel(
                    row.id, row.recordedAtMs, row.addressLabel, geo.displayLabel,
                )
            }
        }
        return updatedCount
    }

    override suspend fun sendHeartbeat(): GatewayResult<LocationSnapshot> {
        val current = privacySettingsStore.currentSettings()
        if (!current.allowsBackgroundLocationWork() || !LocationShareService.isServiceRunning) {
            return GatewayResult.Error("位置共享已暂停")
        }
        return authRepository.executeWithAutoAuthRetry { url, token ->
            val latest = privacySettingsStore.currentSettings()
            if (!LocationShareService.isServiceRunning || !adaptiveLocationEngine.hasLocationPermission() ||
                !latest.allowsBackgroundLocationWork() || latest.locationGrantId != current.locationGrantId
            ) {
                GatewayResult.Error("位置共享已暂停")
            } else apiClient.sendLocationHeartbeat(url, token)
        }
    }

    override suspend fun savePlace(place: SavedPlace) = commitFix.withLock {
        val previous = if (place.id > 0L) {
            savedPlaceDao.getAll().firstOrNull { it.id == place.id }?.toDomain()
        } else null
        val next = place.forStorage(previous)
        if (next == previous) return@withLock
        savedPlaceDao.upsert(SavedPlaceEntity.fromDomain(next))
        onPlaceChanged(previous, next)
    }

    override suspend fun deletePlace(id: Long) = commitFix.withLock {
        val previous = savedPlaceDao.getAll().firstOrNull { it.id == id }?.toDomain() ?: return@withLock
        savedPlaceDao.deleteById(id)
        onPlaceChanged(previous)
    }

    private suspend fun onPlaceChanged(previous: SavedPlace?, next: SavedPlace? = null) {
        placeRevision++
        labelJob?.cancel()
        reverseGeocoder.clearCache()
        uploadCoalescer.invalidateCache()
        if (previous == null) return
        motionEngine.invalidatePlace(previous.id, next)
        val active = motionEngine.exportPersistedState()
        lastConfirmedPlaceName = active.lastConfirmedPlaceName
        lastConfirmedPlaceKind = active.lastConfirmedPlaceKind
        val latest = _latestSnapshot.value
        if (latest?.place?.id == previous.id.toString() || latest?.label == previous.name ||
            latest?.place?.name == previous.name || latest?.resolvedPreview == previous.name
        ) {
            _latestSnapshot.value = null
        }
        persistGeofenceStateIfChanged()
        travelCoordinator().onPlaceRetired(previous)
    }

    private suspend fun hydrateGeofenceStateIfNeeded(places: List<SavedPlace>) {
        if (geofenceStateHydrated) return
        val store = geofenceStateStore ?: return
        val persisted = try {
            store.read()
        } catch (_: java.io.IOException) {
            return
        }
        motionEngine.restorePersistedState(persisted, places)
        val active = motionEngine.exportPersistedState()
        lastConfirmedPlaceName = active.lastConfirmedPlaceName
        lastConfirmedPlaceKind = active.lastConfirmedPlaceKind
        lastPersistedGeofenceState = persisted
        geofenceStateHydrated = true
    }

    private suspend fun persistGeofenceStateIfChanged() {
        if (!geofenceStateHydrated) return
        val store = geofenceStateStore ?: return
        val exported = motionEngine.exportPersistedState()
        if (exported == lastPersistedGeofenceState) return
        try {
            store.save(exported)
            lastPersistedGeofenceState = exported
        } catch (_: java.io.IOException) {
            // The next fix retries this state, which has not been marked durable.
        }
    }

    private fun startOfTodayEpochMs(): Long {
        val zone = ZoneId.systemDefault()
        return LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private suspend fun <T> withAutoAuthRetry(
        initialBaseUrl: String,
        call: suspend (activeBaseUrl: String, token: String) -> GatewayResult<T>,
    ): GatewayResult<T> = authRepository.executeWithAutoAuthRetry(initialBaseUrl, call = call)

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
