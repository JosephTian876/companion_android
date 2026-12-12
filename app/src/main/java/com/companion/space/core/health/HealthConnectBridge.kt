package com.companion.space.core.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.companion.space.core.model.HealthSnapshotWorkoutPayload
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TelemetryEvent
import com.companion.space.core.model.TelemetryMeasurement
import com.companion.space.core.model.TelemetryUploadRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.round

data class HealthReadBundle(
    val summary: HealthSummarySnapshot,
    val telemetryRequest: TelemetryUploadRequest?,
)

data class HealthConnectRawRead(
    val available: Boolean,
    val grantedPermissions: Set<String> = emptySet(),
    val todaySteps: Int? = null,
    val sleepHours: Double? = null,
    val sleepMinutes: Int? = null,
    val sleepBedtimeSec: Double? = null,
    val sleepWaketimeSec: Double? = null,
    val restingHeartRateBpm: Int? = null,
    val avgHeartRateBpm: Int? = null,
    val systolicMmHg: Int? = null,
    val diastolicMmHg: Int? = null,
    val latestExerciseType: String? = null,
    val latestExerciseMinutes: Int? = null,
    val latestExerciseTitle: String? = null,
    val workouts: List<HealthSnapshotWorkoutPayload> = emptyList(),
    val measurements: List<TelemetryMeasurement> = emptyList(),
    val events: List<TelemetryEvent> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Strictly opt-in AndroidX Health Connect bridge.
 *
 * PRIVACY INVARIANT:
 * - Reads ZERO health data unless `settings.healthConnectEnabled == true` AND the specific
 *   per-metric flag (`healthStepsEnabled`, `healthSleepEnabled`, `healthHeartRateEnabled`,
 *   `healthBloodPressureEnabled`) is explicitly enabled AND OS permission is granted.
 */
@Singleton
class HealthConnectBridge @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun isAvailable(): Boolean = runCatching {
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }.getOrDefault(false)

    fun requiredPermissionsFor(
        settings: PrivacySettings,
        includeBackground: Boolean = true,
    ): Set<String> {
        if (!settings.healthConnectEnabled) return emptySet()
        return buildSet {
            if (settings.healthStepsEnabled) {
                add(HealthPermission.getReadPermission(StepsRecord::class))
            }
            if (settings.healthSleepEnabled) {
                add(HealthPermission.getReadPermission(SleepSessionRecord::class))
            }
            if (settings.healthHeartRateEnabled) {
                add(HealthPermission.getReadPermission(HeartRateRecord::class))
                add(HealthPermission.getReadPermission(RestingHeartRateRecord::class))
            }
            if (settings.healthBloodPressureEnabled) {
                add(HealthPermission.getReadPermission(BloodPressureRecord::class))
            }
            if (settings.healthExerciseEnabled) {
                add(HealthPermission.getReadPermission(ExerciseSessionRecord::class))
            }
            if (includeBackground && isNotEmpty()) {
                add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
            }
        }
    }

    suspend fun readRawMetrics(settings: PrivacySettings): HealthConnectRawRead =
        readRawMetricsInternal(settings, isBackgroundCall = false)

    suspend fun readRawMetrics(
        settings: PrivacySettings,
        isBackgroundCall: Boolean,
    ): HealthConnectRawRead = if (!isBackgroundCall) {
        readRawMetrics(settings)
    } else {
        readRawMetricsInternal(settings, isBackgroundCall = true)
    }

    private suspend fun readRawMetricsInternal(
        settings: PrivacySettings,
        isBackgroundCall: Boolean,
    ): HealthConnectRawRead =
        withContext(Dispatchers.IO) {
            if (!settings.healthConnectEnabled) {
                return@withContext HealthConnectRawRead(available = isAvailable())
            }
            if (!isAvailable()) {
                return@withContext HealthConnectRawRead(available = false)
            }

            runCatching {
                val client = HealthConnectClient.getOrCreate(context)
                val granted = client.permissionController.getGrantedPermissions()
                if (isBackgroundCall && !canReadInBackground(granted)) {
                    // Android 14+ / Health Connect enforces READ_HEALTH_DATA_IN_BACKGROUND strictly in
                    // WorkManager & FGS contexts; return cleanly without triggering SecurityException.
                    return@withContext HealthConnectRawRead(
                        available = true,
                        grantedPermissions = granted,
                    )
                }

                val nowInstant = Instant.now()
                val nowEpochSec = nowInstant.epochSecond.toDouble()
                val zone = ZoneId.systemDefault()
                val startOfToday = LocalDate.now(zone).atStartOfDay(zone).toInstant()
                val last24Hours = nowInstant.minus(Duration.ofHours(24))
                val last48Hours = nowInstant.minus(Duration.ofHours(48))

                val measurements = mutableListOf<TelemetryMeasurement>()
                val events = mutableListOf<TelemetryEvent>()
                val workouts = mutableListOf<HealthSnapshotWorkoutPayload>()

                var todaySteps: Int? = null
                var sleepHours: Double? = null
                var sleepMinutes: Int? = null
                var sleepBedtimeSec: Double? = null
                var sleepWaketimeSec: Double? = null
                var restingHr: Int? = null
                var avgHr: Int? = null
                var systolic: Int? = null
                var diastolic: Int? = null
                var latestExerciseType: String? = null
                var latestExerciseMinutes: Int? = null
                var latestExerciseTitle: String? = null

                // 1. Steps (Today) — deduplicated via AggregateRequest(COUNT_TOTAL) so smartwatch + phone
                //    NEVER double-count, and 0 writers cleanly yields null instead of a fake 0!
                val stepsPerm = HealthPermission.getReadPermission(StepsRecord::class)
                if (settings.healthStepsEnabled && stepsPerm in granted) {
                    val aggResult = client.aggregate(
                        AggregateRequest(
                            metrics = setOf(StepsRecord.COUNT_TOTAL),
                            timeRangeFilter = TimeRangeFilter.between(startOfToday, nowInstant),
                        ),
                    )
                    val aggregatedCount = aggResult[StepsRecord.COUNT_TOTAL]?.toInt()
                    if (aggregatedCount != null) {
                        todaySteps = aggregatedCount
                    }
                }

                // 2. Sleep (Last 24 hours) — deduplicated via OS SLEEP_DURATION_TOTAL aggregate with
                //    sweep-line interval merge fallback so overlapping phone + watch sessions NEVER double-count.
                val sleepPerm = HealthPermission.getReadPermission(SleepSessionRecord::class)
                if (settings.healthSleepEnabled && sleepPerm in granted) {
                    val sleepRange = TimeRangeFilter.between(last24Hours, nowInstant)
                    val aggSleepMinutes = runCatching {
                        client.aggregate(
                            AggregateRequest(
                                metrics = setOf(SleepSessionRecord.SLEEP_DURATION_TOTAL),
                                timeRangeFilter = sleepRange,
                            ),
                        )[SleepSessionRecord.SLEEP_DURATION_TOTAL]?.toMinutes()?.coerceAtLeast(0L)
                    }.getOrNull()
                    val response = client.readRecords(
                        ReadRecordsRequest(
                            recordType = SleepSessionRecord::class,
                            timeRangeFilter = sleepRange,
                        ),
                    )
                    if (response.records.isNotEmpty() || (aggSleepMinutes != null && aggSleepMinutes > 0L)) {
                        val mergedRecordMinutes = mergeOverlappingSleepMinutes(
                            response.records.map { it.startTime.toEpochMilli() to it.endTime.toEpochMilli() },
                        )
                        val totalMinutes = aggSleepMinutes?.takeIf { it > 0L } ?: mergedRecordMinutes
                        val hoursRounded = round((totalMinutes / 60.0) * 10.0) / 10.0
                        sleepHours = hoursRounded
                        sleepMinutes = totalMinutes.toInt().coerceIn(0, 1440)
                        measurements += TelemetryMeasurement(
                            type = "sleep_duration",
                            value = hoursRounded,
                            unit = "hours",
                            label = "昨晚睡眠时长",
                            capturedAt = nowEpochSec,
                        )
                        val latestSleep = response.records.maxByOrNull { it.endTime }
                        if (latestSleep != null) {
                            sleepBedtimeSec = latestSleep.startTime.epochSecond.toDouble()
                            sleepWaketimeSec = latestSleep.endTime.epochSecond.toDouble()
                            events += TelemetryEvent(
                                eventId = "sleep_${latestSleep.endTime.epochSecond}",
                                type = "sleep_session",
                                label = "睡眠记录",
                                category = "health",
                                occurredAt = latestSleep.endTime.epochSecond.toDouble(),
                                startedAt = latestSleep.startTime.epochSecond.toDouble(),
                                endedAt = latestSleep.endTime.epochSecond.toDouble(),
                                durationMinutes = totalMinutes.toDouble(),
                            )
                        }
                    }
                }

                // 3a. True Resting Heart Rate (RestingHeartRateRecord, latest within 48h)
                val restingHrPerm = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
                if (settings.healthHeartRateEnabled && restingHrPerm in granted) {
                    val restingResp = client.readRecords(
                        ReadRecordsRequest(
                            recordType = RestingHeartRateRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(last48Hours, nowInstant),
                        ),
                    )
                    val latestResting = restingResp.records.maxByOrNull { it.time }
                    if (latestResting != null && latestResting.beatsPerMinute > 0L) {
                        val bpm = latestResting.beatsPerMinute.toInt()
                        restingHr = bpm
                        // Use sync timestamp (`nowEpochSec`) so legacy `/telemetry` 600s window never
                        // silently drops a valid resting heart rate measured up to 48 hours ago!
                        measurements += TelemetryMeasurement(
                            type = "resting_heart_rate",
                            value = bpm.toDouble(),
                            unit = "bpm",
                            label = "静息心率",
                            capturedAt = nowEpochSec,
                        )
                    }
                }

                // 3b. 24-Hour Average Heart Rate (HeartRateRecord) — kept strictly separate from resting HR!
                val hrPerm = HealthPermission.getReadPermission(HeartRateRecord::class)
                if (settings.healthHeartRateEnabled && hrPerm in granted) {
                    val response = client.readRecords(
                        ReadRecordsRequest(
                            recordType = HeartRateRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(last24Hours, nowInstant),
                        ),
                    )
                    val samples = response.records.flatMap { it.samples }
                    if (samples.isNotEmpty()) {
                        val computedAvgBpm = samples.map { it.beatsPerMinute }.average().toInt()
                        avgHr = computedAvgBpm
                        measurements += TelemetryMeasurement(
                            type = "heart_rate",
                            value = computedAvgBpm.toDouble(),
                            unit = "bpm",
                            label = "24小时平均心率",
                            capturedAt = nowEpochSec,
                        )
                    }
                }

                // 4. Blood Pressure (Latest within 7 days)
                val bpPerm = HealthPermission.getReadPermission(BloodPressureRecord::class)
                if (settings.healthBloodPressureEnabled && bpPerm in granted) {
                    val response = client.readRecords(
                        ReadRecordsRequest(
                            recordType = BloodPressureRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(
                                nowInstant.minus(Duration.ofDays(7)),
                                nowInstant,
                            ),
                        ),
                    )
                    val latestBp = response.records.maxByOrNull { it.time }
                    if (latestBp != null) {
                        val sys = latestBp.systolic.inMillimetersOfMercury.toInt()
                        val dia = latestBp.diastolic.inMillimetersOfMercury.toInt()
                        systolic = sys
                        diastolic = dia
                        measurements += TelemetryMeasurement(
                            type = "blood_pressure_systolic",
                            value = sys.toDouble(),
                            unit = "mmHg",
                            label = "收缩压",
                            capturedAt = nowEpochSec,
                        )
                        measurements += TelemetryMeasurement(
                            type = "blood_pressure_diastolic",
                            value = dia.toDouble(),
                            unit = "mmHg",
                            label = "舒张压",
                            capturedAt = nowEpochSec,
                        )
                        events += TelemetryEvent(
                            eventId = "bp_${latestBp.time.epochSecond}",
                            type = "blood_pressure",
                            label = "血压测量 ${sys}/${dia} mmHg",
                            category = "health",
                            occurredAt = latestBp.time.epochSecond.toDouble(),
                        )
                    }
                }

                // 5. Exercise Sessions (Last 24 hours — opt-in via healthExerciseEnabled + READ_EXERCISE)
                val exercisePerm = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
                if (settings.healthExerciseEnabled && exercisePerm in granted) {
                    val response = client.readRecords(
                        ReadRecordsRequest(
                            recordType = ExerciseSessionRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(last24Hours, nowInstant),
                        ),
                    )
                    val latestExercise = response.records.maxByOrNull { it.endTime }
                    response.records
                        .sortedByDescending { it.endTime }
                        .take(20)
                        .forEach { record ->
                            val durSec = Duration.between(record.startTime, record.endTime)
                                .seconds
                                .coerceIn(1L, 86_400L)
                                .toInt()
                            workouts += HealthSnapshotWorkoutPayload(
                                type = mapExerciseTypeToUnifiedWorkout(record.exerciseType),
                                start = record.startTime.epochSecond.toDouble(),
                                durationSec = durSec,
                            )
                        }
                    if (latestExercise != null) {
                        val durMin = Duration.between(latestExercise.startTime, latestExercise.endTime)
                            .toMinutes()
                            .coerceAtLeast(1L)
                            .toInt()
                        val (wireType, labelZh) = mapExerciseType(latestExercise.exerciseType)
                        latestExerciseType = wireType
                        latestExerciseMinutes = durMin
                        latestExerciseTitle = latestExercise.title?.trim()?.take(48)?.takeIf { it.isNotBlank() } ?: labelZh
                        measurements += TelemetryMeasurement(
                            type = "exercise_minutes",
                            value = durMin.toDouble(),
                            unit = "minutes",
                            label = "${labelZh}时长",
                            capturedAt = nowEpochSec,
                        )
                        events += TelemetryEvent(
                            eventId = "exercise_${latestExercise.endTime.epochSecond}",
                            type = "exercise_session",
                            label = "${labelZh} ${durMin} 分钟",
                            category = wireType,
                            occurredAt = latestExercise.endTime.epochSecond.toDouble(),
                            startedAt = latestExercise.startTime.epochSecond.toDouble(),
                            endedAt = latestExercise.endTime.epochSecond.toDouble(),
                            durationMinutes = durMin.toDouble(),
                        )
                    }
                }

                HealthConnectRawRead(
                    available = true,
                    grantedPermissions = granted,
                    todaySteps = todaySteps,
                    sleepHours = sleepHours,
                    sleepMinutes = sleepMinutes,
                    sleepBedtimeSec = sleepBedtimeSec,
                    sleepWaketimeSec = sleepWaketimeSec,
                    restingHeartRateBpm = restingHr,
                    avgHeartRateBpm = avgHr,
                    systolicMmHg = systolic,
                    diastolicMmHg = diastolic,
                    latestExerciseType = latestExerciseType,
                    latestExerciseMinutes = latestExerciseMinutes,
                    latestExerciseTitle = latestExerciseTitle,
                    workouts = workouts,
                    measurements = measurements,
                    events = events,
                )
            }.getOrElse { err ->
                HealthConnectRawRead(
                    available = true,
                    errorMessage = err.message ?: "读取健康连接数据时发生异常",
                )
            }
        }

    suspend fun readEnabledMetrics(settings: PrivacySettings): Result<HealthReadBundle> =
        withContext(Dispatchers.IO) {
            if (!settings.healthConnectEnabled) {
                return@withContext Result.success(
                    HealthReadBundle(
                        summary = HealthSummarySnapshot(),
                        telemetryRequest = null,
                    ),
                )
            }
            val raw = readRawMetrics(settings)
            if (!raw.available) {
                return@withContext Result.failure(
                    IllegalStateException("当前设备尚未安装或启用 Health Connect 服务"),
                )
            }
            if (!raw.errorMessage.isNullOrBlank()) {
                return@withContext Result.failure(IllegalStateException(raw.errorMessage))
            }

            val nowEpochSec = Instant.now().epochSecond.toDouble()
            val allMeasurements = buildList {
                raw.todaySteps?.let { steps ->
                    add(
                        TelemetryMeasurement(
                            type = "steps",
                            value = steps.toDouble(),
                            unit = "count",
                            label = "今日步数",
                            capturedAt = nowEpochSec,
                        ),
                    )
                }
                addAll(raw.measurements)
            }

            val summary = HealthSummarySnapshot(
                todaySteps = raw.todaySteps,
                lastNightSleepHours = raw.sleepHours,
                restingHeartRateBpm = raw.restingHeartRateBpm,
                avgHeartRateBpm = raw.avgHeartRateBpm,
                systolicMmHg = raw.systolicMmHg,
                diastolicMmHg = raw.diastolicMmHg,
                latestExerciseType = raw.latestExerciseType,
                latestExerciseMinutes = raw.latestExerciseMinutes,
                latestExerciseTitle = raw.latestExerciseTitle,
                syncedAtMs = System.currentTimeMillis(),
                dateIso = HealthStateStore.currentLocalDateIso(),
            )
            val telemetryRequest = if (allMeasurements.isNotEmpty() || raw.events.isNotEmpty()) {
                TelemetryUploadRequest(
                    source = "health_connect",
                    capturedAt = nowEpochSec,
                    measurements = allMeasurements,
                    events = raw.events,
                )
            } else {
                null
            }
            Result.success(HealthReadBundle(summary = summary, telemetryRequest = telemetryRequest))
        }

    companion object {
        fun canReadInBackground(grantedPermissions: Set<String>): Boolean =
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in grantedPermissions

        /**
         * Pure sweep-line interval union deduplicating overlapping sleep sessions written by
         * multiple sources (e.g., smartwatch + phone sleep tracker).
         * Returns deduplicated total duration in whole minutes.
         */
        fun mergeOverlappingSleepMinutes(intervalsMs: List<Pair<Long, Long>>): Long {
            val valid = intervalsMs
                .mapNotNull { (start, end) -> if (end > start) start to end else null }
                .sortedBy { it.first }
            if (valid.isEmpty()) return 0L
            var totalMs = 0L
            var curStart = valid[0].first
            var curEnd = valid[0].second
            for (i in 1 until valid.size) {
                val (s, e) = valid[i]
                if (s <= curEnd) {
                    if (e > curEnd) curEnd = e
                } else {
                    totalMs += (curEnd - curStart)
                    curStart = s
                    curEnd = e
                }
            }
            totalMs += (curEnd - curStart)
            return (totalMs / 60_000L).coerceAtLeast(0L)
        }

        fun mapExerciseTypeToUnifiedWorkout(exerciseType: Int): String = when (exerciseType) {
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            -> "running"
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
            -> "walking"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
            -> "cycling"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
            -> "swimming"
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS,
            -> "strength"
            else -> "other"
        }

        fun mapExerciseType(exerciseType: Int): Pair<String, String> = when (exerciseType) {
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            -> "run" to "跑步"
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "walk" to "步行"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
            -> "cycle" to "骑行"
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA,
            ExerciseSessionRecord.EXERCISE_TYPE_PILATES,
            -> "yoga" to "瑜伽/普拉提"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
            -> "swim" to "游泳"
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "hiking" to "徒步"
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS,
            -> "strength" to "力量训练"
            ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "badminton" to "羽毛球"
            ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL -> "basketball" to "篮球"
            else -> "workout" to "运动锻炼"
        }
    }
}
