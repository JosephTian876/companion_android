package com.companion.space.data.repository.impl

import android.content.Context
import android.os.Build
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HardwareStepReadResult
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.health.HealthConnectRawRead
import com.companion.space.core.health.HealthFusionEngine
import com.companion.space.core.health.HealthFusionInput
import com.companion.space.core.health.HealthStateStore
import com.companion.space.core.health.HealthTelemetryWorker
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HealthSnapshotDayPayload
import com.companion.space.core.model.HealthSnapshotDevicePayload
import com.companion.space.core.model.HealthSnapshotSleepPayload
import com.companion.space.core.model.HealthSnapshotUploadRequest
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
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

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
        val deviceName = settings.deviceName.trim().ifBlank {
            listOf(Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty())
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
                .ifBlank { "Android" }
        }
        val snapshotReq = buildHealthSnapshotRequest(
            todayIso = todayIso,
            fused = fused,
            hcRead = hcRead,
            nowEpochSec = nowEpochSec,
            timezone = ZoneId.systemDefault().id,
            deviceName = deviceName,
        )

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
            // Ensure every telemetry measurement carries a fresh sync timestamp so legacy /telemetry
            // (600s max_age) never drops resting_heart_rate measured up to 48h earlier.
            hcRead.measurements.forEach { m ->
                add(m.copy(capturedAt = nowEpochSec))
            }
        }

        if (snapshotReq == null && measurements.isEmpty() && hcRead.events.isEmpty()) {
            return@withLock GatewayResult.Success(fused)
        }

        val baseUrl = authRepository.getGatewayBaseUrl()
        val token = authRepository.getActiveSessionToken()
        if (baseUrl.isBlank() || token.isNullOrBlank()) {
            return@withLock GatewayResult.Success(fused)
        }

        var snapshotAccepted = false
        var snapshotUnsupported = false
        var activeBaseUrl = baseUrl
        var activeToken = token

        // 1. Primary persisted upload: POST /health/snapshot (SQLite-backed, preserves 48h resting HR)
        if (snapshotReq != null) {
            var snapRes = apiClient.uploadHealthSnapshot(activeBaseUrl, activeToken, snapshotReq)
            if (snapRes is GatewayResult.Error && snapRes.httpCode == 401) {
                val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = activeToken)
                if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                    activeToken = refreshed.data.sessionToken
                    activeBaseUrl = authRepository.getGatewayBaseUrl().ifBlank { activeBaseUrl }
                    snapRes = apiClient.uploadHealthSnapshot(activeBaseUrl, activeToken, snapshotReq)
                }
            }
            if (snapRes is GatewayResult.Success) {
                snapshotUnsupported = snapRes.data.serverUnsupported
                snapshotAccepted = snapRes.data.accepted && !snapRes.data.serverUnsupported
            }
        } else {
            snapshotUnsupported = true
        }

        // 2. Fallback / supplementary upload to POST /telemetry ONLY when:
        //    - gateway does not support /health/snapshot yet, OR
        //    - blood pressure / 24h avg HR telemetry measurements are present alongside snapshot.
        val hasTelemetryOnlyMetrics = fused.systolicMmHg != null ||
            fused.diastolicMmHg != null ||
            fused.avgHeartRateBpm != null
        val shouldCallTelemetry = (measurements.isNotEmpty() || hcRead.events.isNotEmpty()) &&
            (snapshotUnsupported || !snapshotAccepted || hasTelemetryOnlyMetrics)

        if (shouldCallTelemetry) {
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
            var uploadRes = apiClient.uploadTelemetry(activeBaseUrl, activeToken, telemetryReq)
            if (uploadRes is GatewayResult.Error && uploadRes.httpCode == 401) {
                val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = activeToken)
                if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                    activeToken = refreshed.data.sessionToken
                    activeBaseUrl = authRepository.getGatewayBaseUrl().ifBlank { activeBaseUrl }
                    uploadRes = apiClient.uploadTelemetry(activeBaseUrl, activeToken, telemetryReq)
                }
            }
        }

        // Local fused summary is already valid & saved.
        GatewayResult.Success(fused)
    }

    companion object {
        /**
         * Pure JVM-testable builder constructing a schema-valid v1 `POST /health/snapshot` request
         * matching gateway `validate_health_snapshot_request` (`unified_health.py`).
         * Returns `null` when no v1 daily metrics are available.
         */
        fun buildHealthSnapshotRequest(
            todayIso: String,
            fused: HealthSummarySnapshot,
            hcRead: HealthConnectRawRead,
            nowEpochSec: Double,
            timezone: String,
            deviceName: String = "Android",
        ): HealthSnapshotUploadRequest? {
            val asleepMin = hcRead.sleepMinutes
                ?: fused.lastNightSleepHours?.let { (it * 60.0).roundToInt().coerceIn(0, 1440) }
            val sleepPayload = if (asleepMin != null && asleepMin > 0) {
                HealthSnapshotSleepPayload(
                    asleepMin = asleepMin,
                    bedtime = hcRead.sleepBedtimeSec?.takeIf { it > 0.0 },
                    waketime = hcRead.sleepWaketimeSec?.takeIf { it > 0.0 },
                )
            } else {
                null
            }
            val restingHr = fused.restingHeartRateBpm?.takeIf { it in 20..250 }
            val steps = fused.todaySteps?.takeIf { it in 0..200_000 }
            val workouts = hcRead.workouts
                .filter { it.start > 0.0 && it.durationSec in 1..86_400 }
                .take(20)

            if (sleepPayload == null && restingHr == null && steps == null && workouts.isEmpty()) {
                return null
            }

            val source = when (fused.stepsSource) {
                StepsSource.HARDWARE_SENSOR -> if (sleepPayload != null || restingHr != null || workouts.isNotEmpty()) {
                    "health_connect"
                } else {
                    "custom"
                }
                else -> "health_connect"
            }

            return HealthSnapshotUploadRequest(
                schemaVersion = 1,
                requestId = "hc_${todayIso}_${nowEpochSec.toLong()}",
                source = source,
                timezone = timezone.ifBlank { "UTC" },
                capturedAt = nowEpochSec,
                device = HealthSnapshotDevicePayload(
                    platform = "android",
                    name = deviceName.trim().take(64).ifBlank { "Android" },
                ),
                days = listOf(
                    HealthSnapshotDayPayload(
                        date = todayIso,
                        sleep = sleepPayload,
                        restingHr = restingHr,
                        steps = steps,
                        workouts = workouts,
                    ),
                ),
            )
        }
    }
}
