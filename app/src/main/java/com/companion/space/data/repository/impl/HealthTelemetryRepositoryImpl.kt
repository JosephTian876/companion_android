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
import com.companion.space.core.health.healthAccess
import com.companion.space.core.health.visibleFor
import com.companion.space.data.repository.executeWithAutoAuthRetry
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
        scope.launch {
            var first = true
            privacySettingsStore.settings
                .distinctUntilChanged { old, new -> old.healthAccess() == new.healthAccess() }
                .collect { settings ->
                    val today = HealthStateStore.currentLocalDateIso()
                    val existing = if (first) healthStateStore.readTodaySummary(today) else _healthSummary.value
                    first = false
                    val visible = (existing ?: HealthSummarySnapshot(dateIso = today)).visibleFor(settings)
                    _healthSummary.value = visible
                    if (settings.healthConnectEnabled) {
                        healthStateStore.saveTodaySummary(visible)
                    } else healthStateStore.clearSummary()
                    if (settings.allowsHardwareStepTracking && settings.healthBackgroundEnabled && hardwareStepCounterEngine.canTrackHardwareSteps()) {
                        hardwareStepCounterEngine.scheduleNextMidnightRollover()
                    } else {
                        hardwareStepCounterEngine.stopContinuousBatchTracking()
                        hardwareStepCounterEngine.cancelMidnightRollover()
                        if (!settings.allowsHardwareStepTracking) {
                            hardwareStepCounterEngine.forgetStepSession()
                            runCatching { WidgetStateStore.clearHealth(context) }
                        }
                    }
                    if (settings.healthConnectEnabled && settings.healthBackgroundEnabled) {
                        HealthTelemetryWorker.schedulePeriodicSync(context)
                    } else HealthTelemetryWorker.cancelPeriodicSync(context)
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

        if (isBackground && !settings.healthBackgroundEnabled) {
            return@withLock GatewayResult.Error("未开启后台健康读取", errorCode = "background_disabled")
        }
        val grant = settings.healthAccess()
        suspend fun authorized(): Boolean =
            privacySettingsStore.currentSettings().healthAccess() == grant &&
                HealthStateStore.currentLocalDateIso() == todayIso
        val changed = GatewayResult.Error("健康授权或日期已变化，已停止同步", errorCode = "grant_changed")
        val hasStepSensor = hardwareStepCounterEngine.hasStepCounterSensor()
        val hasActivityPerm = hardwareStepCounterEngine.hasActivityRecognitionPermission()
        val canTrackHwSteps = hasStepSensor && hasActivityPerm

        val previousToday = (_healthSummary.value.takeIf { it.dateIso == todayIso }
            ?: healthStateStore.readTodaySummary(todayIso))?.visibleFor(settings)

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
        if (!authorized()) return@withLock changed
        val shouldReadHwSteps = canTrackHwSteps && settings.allowsHardwareStepTracking
        if (shouldReadHwSteps && settings.healthBackgroundEnabled) {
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
        if (!authorized()) return@withLock changed
        val hw = hwResult as? HardwareStepReadResult.Ready
        val hwSteps = hw?.todaySteps?.takeIf { hw.updatedAtMs > 0L }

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

        val freshSteps = if (settings.allowsHardwareStepTracking) HealthFusionEngine.maxOfNotNull(
            hcRead.todaySteps, hwSteps?.takeIf { hw?.fresh == true && !hw.estimated },
        ) else null
        val fresh = fused.copy(
            pairingId = settings.pairingId,
            todaySteps = freshSteps,
            lastNightSleepHours = hcRead.sleepHours,
            restingHeartRateBpm = hcRead.restingHeartRateBpm,
        ).visibleFor(settings)
        val current = fused.copy(pairingId = settings.pairingId).visibleFor(settings)
        val estimated = hw?.estimated == true && current.todaySteps == hwSteps
        val hasFresh = fresh.todaySteps != null || hcRead.measurements.isNotEmpty() || hcRead.workouts.isNotEmpty()
        val local = current.copy(
            syncedAtMs = if (hasFresh) System.currentTimeMillis() else previousToday?.syncedAtMs ?: 0L,
            statusDetail = if (estimated) "跨日计步为本机估算，未作为精确步数上传" else if (hasFresh) "已读取本机摘要，小屋尚未确认" else
                if (current.syncState == HealthSyncState.READY) "暂无新数据，显示本机上次摘要" else current.statusDetail,
        )
        _healthSummary.value = local
        healthStateStore.saveTodaySummary(local)
        if (settings.allowsHardwareStepTracking) WidgetStateStore.updateHealthSteps(context, local.todaySteps, todayIso)
        if (!hasFresh) return@withLock GatewayResult.Success(local)

        val nowEpochSec = Instant.now().epochSecond.toDouble()
        val deviceName = settings.deviceName.trim().ifBlank {
            listOf(Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty())
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
                .ifBlank { "Android" }
        }
        authRepository.getGatewayBaseUrl()
        var owner = authRepository.authState.value
        if (!owner.hasSession || owner.pairingId != settings.pairingId) return@withLock GatewayResult.Success(local)
        if (!owner.healthSnapshotPatch && !owner.hasVerifiedOwner) {
            val statusRes = authRepository.executeWithAutoAuthRetry { url, token ->
                apiClient.fetchStatus(url, token)
            }
            if (statusRes is GatewayResult.Success) {
                authRepository.confirmStatus(owner.pairingId, statusRes.data)
                owner = authRepository.authState.value
            }
        }
        val permissionsUsed = hcRead.grantedPermissions.intersect(grant.permissions)
        suspend fun canSend(): Boolean = authorized() && owner.pairingId == authRepository.authState.value.pairingId &&
            (permissionsUsed.isEmpty() || healthConnectBridge.stillGranted(permissionsUsed)) &&
            (hwSteps == null || hardwareStepCounterEngine.canTrackHardwareSteps())
        if (!canSend()) return@withLock changed
        val verifiedOwner = owner.hasVerifiedOwner && owner.pairingId == settings.pairingId
        val snapshot = buildHealthSnapshotRequest(
            todayIso, fresh, hcRead.copy(
                sleepMinutes = hcRead.sleepMinutes.takeIf { settings.healthSleepEnabled },
                workouts = hcRead.workouts.takeIf { grant.workoutDetails }.orEmpty(),
            ), nowEpochSec, ZoneId.systemDefault().id, deviceName,
            patchSupported = owner.healthSnapshotPatch,
            expectedGatewayId = if (verifiedOwner) owner.gatewayId.ifBlank { null } else null,
            expectedUserId = if (verifiedOwner) owner.userId.ifBlank { null } else null,
            expectedPersonaId = if (verifiedOwner) owner.personaId.ifBlank { null } else null,
        )
        var persisted = false
        var legacy = snapshot == null
        if (snapshot != null) {
            val result = authRepository.executeWithAutoAuthRetry { url, token ->
                if (canSend()) apiClient.uploadHealthSnapshot(url, token, snapshot) else changed
            }
            if (result is GatewayResult.Success) {
                legacy = result.data.serverUnsupported
                persisted = !legacy && result.data.accepted && result.data.daysWritten > 0
            }
        }
        val measurements = buildList {
            if (legacy && freshSteps != null) {
                add(TelemetryMeasurement("steps", freshSteps.toDouble(), "count", "今日步数", nowEpochSec, todayIso))
            }
            for (m in hcRead.measurements) {
                val included = when (m.type) {
                    "blood_pressure_systolic", "blood_pressure_diastolic" -> settings.healthBloodPressureEnabled
                    "heart_rate" -> settings.healthAverageRateEnabled
                    "exercise_minutes" -> settings.healthExerciseEnabled && (legacy || !settings.healthWorkoutDetailsEnabled)
                    "sleep_duration" -> legacy && settings.healthSleepEnabled
                    "resting_heart_rate" -> legacy && settings.healthHeartRateEnabled
                    else -> false
                }
                if (included && nowEpochSec - m.capturedAt in 0.0..600.0) add(m)
            }
        }
        var temporary = false
        if (measurements.isNotEmpty()) {
            val telemetry = TelemetryUploadRequest(
                source = if (fresh.stepsSource == StepsSource.HARDWARE_SENSOR) "hardware_sensor" else "health_connect",
                capturedAt = nowEpochSec,
                measurements = measurements,
            )
            val result = authRepository.executeWithAutoAuthRetry { url, token ->
                if (canSend()) apiClient.uploadTelemetry(url, token, telemetry) else changed
            }
            temporary = result is GatewayResult.Success && result.data
        }
        if (!authorized()) return@withLock changed
        val detail = when {
            persisted && (measurements.isEmpty() || temporary) -> "小屋已保存今日摘要"
            persisted -> "小屋已保存今日摘要，临时指标未确认"
            temporary && !legacy -> "小屋仅确认临时指标，今日摘要未确认"
            temporary -> "小屋已收到临时指标，未写入每日摘要"
            else -> "仅本机已更新，小屋尚未确认"
        }
        val confirmed = local.copy(
            confirmedAtMs = if (persisted || temporary) System.currentTimeMillis() else 0L,
            statusDetail = if (estimated) "$detail · 步数为本机估算" else detail,
        )
        _healthSummary.value = confirmed
        healthStateStore.saveTodaySummary(confirmed)
        GatewayResult.Success(confirmed)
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
            patchSupported: Boolean = false,
            expectedGatewayId: String? = null,
            expectedUserId: String? = null,
            expectedPersonaId: String? = null,
        ): HealthSnapshotUploadRequest? {
            val asleepMin = hcRead.sleepMinutes
                ?: fused.lastNightSleepHours?.let { (it * 60.0).roundToInt().coerceIn(0, 1440) }
            val sleepPayload = if (asleepMin != null && asleepMin > 0) {
                HealthSnapshotSleepPayload(asleepMin = asleepMin)
            } else {
                null
            }
            val restingHr = fused.restingHeartRateBpm?.takeIf { it in 20..250 }
            val steps = fused.todaySteps?.takeIf { it in 0..200_000 }
            val workouts = hcRead.workouts
                .filter { it.start > 0.0 && it.durationSec in 1..86_400 }
                .take(20)

            val fields = buildList {
                if (steps != null) add("steps")
                if (sleepPayload != null) add("sleep")
                if (restingHr != null) add("resting_hr")
                if (workouts.isNotEmpty()) add("workouts")
            }
            if (fields.isEmpty() || (!patchSupported && fields.size != 4)) return null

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
                requestId = java.util.UUID.randomUUID().toString(),
                expectedGatewayId = expectedGatewayId?.trim()?.takeIf { it.isNotEmpty() },
                expectedUserId = expectedUserId?.trim()?.takeIf { it.isNotEmpty() },
                expectedPersonaId = expectedPersonaId?.trim()?.takeIf { it.isNotEmpty() },
                source = source,
                timezone = timezone.ifBlank { "UTC" },
                capturedAt = nowEpochSec,
                device = HealthSnapshotDevicePayload(
                    platform = "android",
                    name = deviceName.trim().take(64).ifBlank { "Android" },
                ),
                days = listOf(
                    HealthSnapshotDayPayload(
                        updateFields = fields.takeIf { patchSupported },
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
