package com.companion.space.data.repository.impl

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HardwareStepReadResult
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.health.HealthFusionEngine
import com.companion.space.core.health.HealthFusionInput
import com.companion.space.core.health.HealthStateStore
import com.companion.space.core.health.HealthTelemetryWorker
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.StepsSource
import com.companion.space.core.model.TelemetryMeasurement
import com.companion.space.core.model.TelemetryUploadRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HealthTelemetryRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val healthConnectBridge: HealthConnectBridge,
    private val hardwareStepCounterEngine: HardwareStepCounterEngine,
    private val healthStateStore: HealthStateStore,
) : HealthTelemetryRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    private val _healthSummary = MutableStateFlow(HealthSummarySnapshot())
    override val healthSummary: StateFlow<HealthSummarySnapshot> = _healthSummary.asStateFlow()

    init {
        // Hydrate persisted today snapshot ONLY when the user explicitly opted into health sharing.
        scope.launch {
            val settings = privacySettingsStore.currentSettings()
            val todayIso = HealthStateStore.currentLocalDateIso()
            val persisted = healthStateStore.readTodaySummary(todayIso)
            val hwAllowed = settings.allowsHardwareStepTracking && hardwareStepCounterEngine.canTrackHardwareSteps()
            if (settings.healthConnectEnabled && persisted != null) {
                _healthSummary.value = persisted
            } else if (!settings.healthConnectEnabled) {
                hardwareStepCounterEngine.stopContinuousBatchTracking()
                hardwareStepCounterEngine.cancelMidnightRollover()
                HealthTelemetryWorker.cancelPeriodicSync(context)
                _healthSummary.value = HealthSummarySnapshot(
                    dateIso = todayIso,
                    stepsSource = StepsSource.NONE,
                    syncState = HealthSyncState.DISABLED,
                )
            }
            if (hwAllowed) {
                hardwareStepCounterEngine.scheduleNextMidnightRollover()
            } else {
                hardwareStepCounterEngine.stopContinuousBatchTracking()
                hardwareStepCounterEngine.cancelMidnightRollover()
            }
        }
        // Strictly opt-in periodic WorkManager & hardware step tracking gated by user switches.
        scope.launch {
            privacySettingsStore.settings
                .map { it.healthConnectEnabled to it.healthStepsEnabled }
                .distinctUntilChanged()
                .collect { (healthEnabled, stepsEnabled) ->
                    val allowHw = healthEnabled && stepsEnabled && hardwareStepCounterEngine.canTrackHardwareSteps()
                    if (allowHw) {
                        hardwareStepCounterEngine.scheduleNextMidnightRollover()
                    } else {
                        hardwareStepCounterEngine.stopContinuousBatchTracking()
                        hardwareStepCounterEngine.cancelMidnightRollover()
                    }
                    if (healthEnabled) {
                        HealthTelemetryWorker.schedulePeriodicSync(context)
                    } else {
                        HealthTelemetryWorker.cancelPeriodicSync(context)
                        _healthSummary.value = HealthSummarySnapshot(
                            dateIso = HealthStateStore.currentLocalDateIso(),
                            stepsSource = StepsSource.NONE,
                            syncState = HealthSyncState.DISABLED,
                            statusDetail = "健康作息守护已关闭",
                        )
                    }
                }
        }
    }

    override suspend fun isHealthConnectAvailable(): Boolean = healthConnectBridge.isAvailable()

    override suspend fun syncHealthIfEnabled(): GatewayResult<HealthSummarySnapshot> =
        syncHealthIfEnabled(isBackground = false)

    override suspend fun syncHealthIfEnabled(isBackground: Boolean): GatewayResult<HealthSummarySnapshot> = syncMutex.withLock {
        val settings = privacySettingsStore.currentSettings()
        val todayIso = HealthStateStore.currentLocalDateIso()

        if (!settings.healthConnectEnabled) {
            hardwareStepCounterEngine.stopContinuousBatchTracking()
            hardwareStepCounterEngine.cancelMidnightRollover()
            HealthTelemetryWorker.cancelPeriodicSync(context)
            val disabledSnap = HealthSummarySnapshot(
                dateIso = todayIso,
                stepsSource = StepsSource.NONE,
                syncState = HealthSyncState.DISABLED,
                statusDetail = "健康作息守护默认关闭，请在隐私设置中手动开启后再同步。",
            )
            _healthSummary.value = disabledSnap
            return@withLock GatewayResult.Error(
                message = disabledSnap.statusDetail,
                errorCode = "health_opt_in_disabled",
            )
        }

        val hasStepSensor = hardwareStepCounterEngine.hasStepCounterSensor()
        val hasActivityPerm = hardwareStepCounterEngine.hasActivityRecognitionPermission()
        val canTrackHwSteps = hasStepSensor && hasActivityPerm

        val previousToday = _healthSummary.value.takeIf { it.dateIso == todayIso }
            ?: healthStateStore.readTodaySummary(todayIso)

        // Emit transient SYNCING while preserving any visible today data
        _healthSummary.value = (previousToday ?: HealthSummarySnapshot(dateIso = todayIso)).copy(
            dateIso = todayIso,
            syncState = HealthSyncState.SYNCING,
            statusDetail = "正在融合同步本机计步与健康连接…",
        )

        val hcRead = if (isBackground) {
            healthConnectBridge.readRawMetrics(settings, isBackgroundCall = true)
        } else {
            healthConnectBridge.readRawMetrics(settings)
        }
        val shouldReadHwSteps = canTrackHwSteps && settings.allowsHardwareStepTracking
        if (shouldReadHwSteps) {
            hardwareStepCounterEngine.scheduleNextMidnightRollover()
        } else {
            hardwareStepCounterEngine.stopContinuousBatchTracking()
            hardwareStepCounterEngine.cancelMidnightRollover()
        }
        val hwResult = if (shouldReadHwSteps) {
            hardwareStepCounterEngine.readTodaySteps(todayDateIso = todayIso)
        } else {
            null
        }
        val hwSteps = (hwResult as? HardwareStepReadResult.Ready)?.todaySteps

        val stepsPerm = HealthPermission.getReadPermission(StepsRecord::class)
        val fused = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = settings,
                todayDateIso = todayIso,
                isHealthConnectAvailable = hcRead.available,
                hasAnyHealthConnectPermission = hcRead.grantedPermissions.isNotEmpty(),
                hasHealthStepsPermission = stepsPerm in hcRead.grantedPermissions,
                hcSteps = hcRead.todaySteps,
                hcSleepHours = hcRead.sleepHours,
                hcHeartRateBpm = hcRead.restingHeartRateBpm,
                hcAvgHeartRateBpm = hcRead.avgHeartRateBpm,
                hcSystolicMmHg = hcRead.systolicMmHg,
                hcDiastolicMmHg = hcRead.diastolicMmHg,
                hcExerciseType = hcRead.latestExerciseType,
                hcExerciseMinutes = hcRead.latestExerciseMinutes,
                hcExerciseTitle = hcRead.latestExerciseTitle,
                hasStepCounterSensor = hasStepSensor,
                hasActivityRecognitionPermission = hasActivityPerm,
                hardwareSteps = hwSteps,
                previousTodaySnapshot = previousToday,
                nowMs = System.currentTimeMillis(),
                errorMessage = hcRead.errorMessage,
            ),
        )

        _healthSummary.value = fused
        healthStateStore.saveTodaySummary(fused)
        WidgetStateStore.updateHealthSteps(context, fused.todaySteps, todayIso)

        val nowEpochSec = Instant.now().epochSecond.toDouble()
        val measurements = buildList {
            fused.todaySteps?.let { steps ->
                add(
                    TelemetryMeasurement(
                        type = "steps",
                        value = steps.toDouble(),
                        unit = "count",
                        label = "今日步数",
                        capturedAt = nowEpochSec,
                        dateIso = todayIso,
                    ),
                )
            }
            addAll(hcRead.measurements)
        }

        if (measurements.isEmpty() && hcRead.events.isEmpty()) {
            return@withLock GatewayResult.Success(fused)
        }

        val sourceTag = when (fused.stepsSource) {
            StepsSource.HARDWARE_SENSOR -> "hardware_sensor"
            StepsSource.MERGED -> "health_connect"
            StepsSource.HEALTH_CONNECT -> "health_connect"
            StepsSource.NONE -> "health_connect"
        }
        val telemetryReq = TelemetryUploadRequest(
            source = sourceTag,
            capturedAt = nowEpochSec,
            measurements = measurements,
            events = hcRead.events,
        )

        val baseUrl = authRepository.getGatewayBaseUrl()
        val token = authRepository.getActiveSessionToken()
        if (baseUrl.isBlank() || token.isNullOrBlank()) {
            return@withLock GatewayResult.Success(fused)
        }

        var uploadRes = apiClient.uploadTelemetry(baseUrl, token, telemetryReq)
        if (uploadRes is GatewayResult.Error && uploadRes.httpCode == 401) {
            val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = token)
            if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                val latestBaseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
                uploadRes = apiClient.uploadTelemetry(latestBaseUrl, refreshed.data.sessionToken, telemetryReq)
            }
        }

        // Local fused summary is already valid & saved; return Success when uploaded, or surface upload error
        when (uploadRes) {
            is GatewayResult.Success -> GatewayResult.Success(fused)
            is GatewayResult.Error -> GatewayResult.Success(fused)
        }
    }
}
