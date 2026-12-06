package com.companion.space.core.health

import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.StepsSource

data class HealthFusionInput(
    val settings: PrivacySettings,
    val todayDateIso: String,
    val isHealthConnectAvailable: Boolean,
    val hasAnyHealthConnectPermission: Boolean,
    val hasHealthStepsPermission: Boolean,
    val hcSteps: Int? = null,
    val hcSleepHours: Double? = null,
    val hcHeartRateBpm: Int? = null,
    val hcSystolicMmHg: Int? = null,
    val hcDiastolicMmHg: Int? = null,
    val hcExerciseType: String? = null,
    val hcExerciseMinutes: Int? = null,
    val hcExerciseTitle: String? = null,
    val hasStepCounterSensor: Boolean,
    val hasActivityRecognitionPermission: Boolean,
    val hardwareSteps: Int? = null,
    val previousTodaySnapshot: HealthSummarySnapshot? = null,
    val nowMs: Long = System.currentTimeMillis(),
    val errorMessage: String? = null,
)

/**
 * Pure JVM-testable Dual-Source Health Fusion & explicit 7-state resolver.
 *
 * Guarantees:
 * - Zero double counting: `todaySteps = maxOfNotNull(hcSteps, hardwareSteps)`.
 * - Works on ALL Android phones: even when Health Connect has 0 writers (`hcSteps == null`) or is
 *   unavailable, seamlessly falls back to `Sensor.TYPE_STEP_COUNTER` (`StepsSource.HARDWARE_SENSOR`).
 * - Never regresses valid today data to `null` on transient empty reads.
 * - Produces explicit, actionable [HealthSyncState] eliminating dead `"步数待同步"` states forever!
 */
object HealthFusionEngine {

    fun fuse(input: HealthFusionInput): HealthSummarySnapshot {
        val settings = input.settings
        val validPrev = input.previousTodaySnapshot?.takeIf {
            it.dateIso == input.todayDateIso
        }

        // Hardware pedometer runs independently of healthConnectEnabled whenever ACTIVITY_RECOGNITION is granted
        if (!settings.healthConnectEnabled) {
            val hwPermitted = input.hasStepCounterSensor && input.hasActivityRecognitionPermission
            val freshHw = if (hwPermitted) input.hardwareSteps?.takeIf { it >= 0 } else null
            val resolvedHw = freshHw ?: if (hwPermitted) validPrev?.todaySteps else null
            if (hwPermitted && resolvedHw != null) {
                return HealthSummarySnapshot(
                    todaySteps = resolvedHw,
                    syncedAtMs = input.nowMs,
                    dateIso = input.todayDateIso,
                    stepsSource = StepsSource.HARDWARE_SENSOR,
                    syncState = HealthSyncState.READY,
                    statusDetail = "数据来自本机硬件计步器",
                )
            }
            return HealthSummarySnapshot(
                dateIso = input.todayDateIso,
                stepsSource = StepsSource.NONE,
                syncState = HealthSyncState.DISABLED,
                statusDetail = "健康作息守护默认关闭，开启后可同步步数与作息摘要",
            )
        }

        val anyMetricSelected = settings.healthStepsEnabled ||
            settings.healthSleepEnabled ||
            settings.healthHeartRateEnabled ||
            settings.healthBloodPressureEnabled ||
            settings.healthExerciseEnabled
        if (!anyMetricSelected) {
            return HealthSummarySnapshot(
                dateIso = input.todayDateIso,
                stepsSource = StepsSource.NONE,
                syncState = HealthSyncState.NO_METRICS_SELECTED,
                statusDetail = "请至少开启一项健康指标（如「今日步数」）",
            )
        }

        // 1. Fuse steps from OS-deduplicated Health Connect AggregateRequest(COUNT_TOTAL) + hardware pedometer
        val freshHcSteps = if (settings.healthStepsEnabled) input.hcSteps?.takeIf { it >= 0 } else null
        val freshHwSteps = if (settings.healthStepsEnabled) input.hardwareSteps?.takeIf { it >= 0 } else null

        var resolvedSteps = maxOfNotNull(freshHcSteps, freshHwSteps)
        var stepsSource = when {
            freshHcSteps != null && freshHwSteps != null -> StepsSource.MERGED
            freshHcSteps != null -> StepsSource.HEALTH_CONNECT
            freshHwSteps != null -> StepsSource.HARDWARE_SENSOR
            else -> StepsSource.NONE
        }

        // Preserve valid same-day steps ONLY on transient empty reads (or when HC was previously authoritative
        // and HC temporarily returned null). When a fresh OS-deduplicated Health Connect AggregateRequest
        // returns an updated count (or after day rollover where validPrev == null), allow downward correction!
        if (settings.healthStepsEnabled && validPrev?.todaySteps != null) {
            val transientEmptyRead = resolvedSteps == null
            val hcTemporarilyMissing = freshHcSteps == null &&
                validPrev.stepsSource in setOf(StepsSource.HEALTH_CONNECT, StepsSource.MERGED) &&
                resolvedSteps != null &&
                validPrev.todaySteps > resolvedSteps
            if (transientEmptyRead || hcTemporarilyMissing) {
                resolvedSteps = validPrev.todaySteps
                if (stepsSource == StepsSource.NONE) {
                    stepsSource = validPrev.stepsSource
                }
            }
        }

        // 2. Preserve valid sleep / HR / BP if today already synced them
        val resolvedSleep = if (settings.healthSleepEnabled) {
            input.hcSleepHours ?: validPrev?.lastNightSleepHours
        } else {
            null
        }
        val resolvedHr = if (settings.healthHeartRateEnabled) {
            input.hcHeartRateBpm ?: validPrev?.restingHeartRateBpm
        } else {
            null
        }
        val resolvedSys = if (settings.healthBloodPressureEnabled) {
            input.hcSystolicMmHg ?: validPrev?.systolicMmHg
        } else {
            null
        }
        val resolvedDia = if (settings.healthBloodPressureEnabled) {
            input.hcDiastolicMmHg ?: validPrev?.diastolicMmHg
        } else {
            null
        }
        val resolvedExerciseType = if (settings.healthExerciseEnabled) {
            input.hcExerciseType ?: validPrev?.latestExerciseType
        } else {
            null
        }
        val resolvedExerciseMinutes = if (settings.healthExerciseEnabled) {
            input.hcExerciseMinutes ?: validPrev?.latestExerciseMinutes
        } else {
            null
        }
        val resolvedExerciseTitle = if (settings.healthExerciseEnabled) {
            input.hcExerciseTitle ?: validPrev?.latestExerciseTitle
        } else {
            null
        }

        val hasAnyData = resolvedSteps != null ||
            resolvedSleep != null ||
            resolvedHr != null ||
            (resolvedSys != null && resolvedDia != null) ||
            resolvedExerciseMinutes != null

        val stepsOnly = settings.healthStepsEnabled &&
            !settings.healthSleepEnabled &&
            !settings.healthHeartRateEnabled &&
            !settings.healthBloodPressureEnabled &&
            !settings.healthExerciseEnabled

        val hasAnyStepsPermission = (input.hasStepCounterSensor && input.hasActivityRecognitionPermission) ||
            (input.isHealthConnectAvailable && input.hasHealthStepsPermission)
        val hasAnyOtherHcPermission = input.isHealthConnectAvailable && input.hasAnyHealthConnectPermission

        val (syncState, detail) = when {
            hasAnyData -> {
                val sourceHint = when (stepsSource) {
                    StepsSource.MERGED -> "已融合健康连接与本机计步"
                    StepsSource.HEALTH_CONNECT -> "数据来自系统健康连接"
                    StepsSource.HARDWARE_SENSOR -> "数据来自本机硬件计步器"
                    StepsSource.NONE -> "已同步健康摘要"
                }
                HealthSyncState.READY to sourceHint
            }

            !input.errorMessage.isNullOrBlank() -> {
                HealthSyncState.ERROR to input.errorMessage
            }

            stepsOnly && !input.hasStepCounterSensor && !input.isHealthConnectAvailable -> {
                HealthSyncState.UNSUPPORTED_HARDWARE to "当前设备无内置计步传感器且未启用健康连接服务"
            }

            !input.hasStepCounterSensor && !input.isHealthConnectAvailable -> {
                HealthSyncState.UNSUPPORTED_HARDWARE to "当前设备暂未检测到健康连接服务与计步传感器"
            }

            (settings.healthStepsEnabled && !hasAnyStepsPermission) ||
                (!settings.healthStepsEnabled && !hasAnyOtherHcPermission) -> {
                val permDetail = when {
                    settings.healthStepsEnabled && input.hasStepCounterSensor && !input.hasActivityRecognitionPermission &&
                        input.isHealthConnectAvailable && !input.hasHealthStepsPermission ->
                        "授权本机计步权限或系统健康连接即可自动同步步数"
                    settings.healthStepsEnabled && input.hasStepCounterSensor && !input.hasActivityRecognitionPermission ->
                        "请授权「运动与健身」权限以启用本机硬件计步"
                    else ->
                        "请在系统健康连接中授予读取权限"
                }
                HealthSyncState.NEEDS_PERMISSION to permDetail
            }

            else -> {
                HealthSyncState.NO_WRITER_DATA to "已获权限，但系统健康连接今日尚无写入记录（可开启本机计步或等待运动应用写入）"
            }
        }

        return HealthSummarySnapshot(
            todaySteps = resolvedSteps,
            lastNightSleepHours = resolvedSleep,
            restingHeartRateBpm = resolvedHr,
            systolicMmHg = resolvedSys,
            diastolicMmHg = resolvedDia,
            latestExerciseType = resolvedExerciseType,
            latestExerciseMinutes = resolvedExerciseMinutes,
            latestExerciseTitle = resolvedExerciseTitle,
            syncedAtMs = if (hasAnyData) input.nowMs else (validPrev?.syncedAtMs ?: input.nowMs),
            dateIso = input.todayDateIso,
            stepsSource = stepsSource,
            syncState = syncState,
            statusDetail = detail,
        )
    }

    fun maxOfNotNull(a: Int?, b: Int?): Int? = when {
        a != null && b != null -> maxOf(a, b)
        a != null -> a
        else -> b
    }
}
