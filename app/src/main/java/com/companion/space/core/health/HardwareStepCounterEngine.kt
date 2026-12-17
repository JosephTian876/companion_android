package com.companion.space.core.health

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.floor

sealed interface HardwareStepReadResult {
    data class Ready(val todaySteps: Int, val updatedAtMs: Long, val estimated: Boolean = false, val fresh: Boolean = true) : HardwareStepReadResult
    data object NeedsPermission : HardwareStepReadResult
    data object UnsupportedHardware : HardwareStepReadResult
}

/**
 * Pure deterministic reducer for Android `Sensor.TYPE_STEP_COUNTER` (cumulative since boot).
 * Handles:
 * 1. First initialization on a fresh device (honoring post-midnight boot steps when available)
 * 2. Normal monotonic increments within the same calendar day
 * 3. Local-midnight rollover (`prev.dateIso != todayDateIso`) preserving morning steps taken
 *    before the first sync AND steps taken after a post-midnight reboot (`bootTimeMs >= startOfTodayMs`)
 * 4. Same-day device reboot counter resets (`rawCounter < prev.lastRawCounter` OR `bootCount` change)
 * 5. Explicit 00:00 midnight baseline snapshots using cached hardware FIFO values
 */
object StepCounterReducer {

    fun reduce(
        previous: StepCounterLedgerState,
        rawCounterValue: Float,
        todayDateIso: String,
        currentBootCount: Int = -1,
        nowMs: Long = System.currentTimeMillis(),
        bootTimeMs: Long = -1L,
        startOfTodayMs: Long = -1L,
    ): StepCounterLedgerState {
        if (!rawCounterValue.isFinite() || rawCounterValue < 0f) {
            return previous
        }

        val bootedToday = bootTimeMs >= 0L && startOfTodayMs > 0L && bootTimeMs >= startOfTodayMs
        val bootCountChanged = previous.lastBootCount >= 0 &&
            currentBootCount >= 0 &&
            currentBootCount != previous.lastBootCount
        val counterDropped = previous.lastRawCounter >= 0f && rawCounterValue < previous.lastRawCounter

        // A cumulative sensor includes activity before opt-in. Start at the first authorized sample.
        if (previous.dateIso.isBlank() || previous.baselineRawCounter < 0f) {
            return StepCounterLedgerState(
                dateIso = todayDateIso, baselineRawCounter = rawCounterValue, lastRawCounter = rawCounterValue,
                lastBootCount = currentBootCount, updatedAtMs = nowMs,
            )
        }
        if (nowMs < previous.updatedAtMs) return previous

        // 2. Rollover to a new local calendar day (previous.dateIso != todayDateIso)
        if (previous.dateIso != todayDateIso) {
            // Post-midnight reboot: all steps in hardware counter occurred today after boot!
            if (bootedToday) {
                val postBootSteps = floor(rawCounterValue.toDouble()).toInt().coerceAtLeast(0)
                return StepCounterLedgerState(
                    dateIso = todayDateIso,
                    baselineRawCounter = 0f,
                    lastRawCounter = rawCounterValue,
                    accumulatedBeforeReboot = 0,
                    lastBootCount = currentBootCount,
                    todaySteps = postBootSteps,
                    updatedAtMs = nowMs,
                )
            }

            // Continuous uptime across midnight: anchor today's baseline to yesterday's last reading
            // so morning steps taken between 00:00 and the first sync are NEVER zeroed out!
            if (!bootCountChanged && !counterDropped && previous.lastRawCounter >= 0f &&
                rawCounterValue >= previous.lastRawCounter && startOfTodayMs - previous.updatedAtMs in 0L..600_000L
            ) {
                val morningSteps = floor((rawCounterValue - previous.lastRawCounter).toDouble())
                    .toInt()
                    .coerceAtLeast(0)
                return StepCounterLedgerState(
                    dateIso = todayDateIso,
                    baselineRawCounter = previous.lastRawCounter,
                    lastRawCounter = rawCounterValue,
                    accumulatedBeforeReboot = 0,
                    lastBootCount = if (currentBootCount >= 0) currentBootCount else previous.lastBootCount,
                    todaySteps = morningSteps,
                    estimated = previous.updatedAtMs != startOfTodayMs,
                    updatedAtMs = nowMs,
                )
            }

            return StepCounterLedgerState(
                dateIso = todayDateIso,
                baselineRawCounter = rawCounterValue,
                estimated = true,
                lastRawCounter = rawCounterValue,
                accumulatedBeforeReboot = 0,
                lastBootCount = currentBootCount,
                todaySteps = 0,
                updatedAtMs = nowMs,
            )
        }

        // 3. Same-day device reboot: preserve steps walked earlier today + add post-boot counter
        if (bootCountChanged || counterDropped) {
            val lockedBeforeReboot = previous.todaySteps.coerceAtLeast(0)
            val postBootSteps = floor(rawCounterValue.toDouble()).toInt().coerceAtLeast(0)
            return StepCounterLedgerState(
                dateIso = todayDateIso,
                baselineRawCounter = 0f,
                lastRawCounter = rawCounterValue,
                accumulatedBeforeReboot = lockedBeforeReboot,
                lastBootCount = currentBootCount,
                todaySteps = lockedBeforeReboot + postBootSteps,
                updatedAtMs = nowMs,
            )
        }

        // 4. Normal same-day monotonic increment
        val deltaSinceBaseline = floor((rawCounterValue - previous.baselineRawCounter).toDouble())
            .toInt()
            .coerceAtLeast(0)
        val totalToday = (previous.accumulatedBeforeReboot.coerceAtLeast(0) + deltaSinceBaseline)
            .coerceAtLeast(previous.todaySteps)

        return previous.copy(
            lastRawCounter = rawCounterValue,
            lastBootCount = if (currentBootCount >= 0) currentBootCount else previous.lastBootCount,
            todaySteps = totalToday,
            updatedAtMs = nowMs,
        )
    }

    /**
     * Captures a clean 00:00 local-midnight baseline snapshot using the best known hardware counter
     * (live/cached FIFO value, falling back to `previous.lastRawCounter` when stationary).
     */
    fun snapshotMidnightBaseline(
        previous: StepCounterLedgerState,
        cachedRawCounter: Float?,
        todayDateIso: String,
        currentBootCount: Int = -1,
        nowMs: Long = System.currentTimeMillis(),
    ): StepCounterLedgerState {
        if (previous.dateIso == todayDateIso && previous.baselineRawCounter >= 0f) {
            return previous
        }
        val baseline = when {
            cachedRawCounter != null && cachedRawCounter.isFinite() && cachedRawCounter >= 0f -> cachedRawCounter
            previous.lastRawCounter.isFinite() && previous.lastRawCounter >= 0f -> previous.lastRawCounter
            else -> return previous
        }
        return StepCounterLedgerState(
            dateIso = todayDateIso,
            baselineRawCounter = baseline,
            lastRawCounter = baseline,
            accumulatedBeforeReboot = 0,
            lastBootCount = if (currentBootCount >= 0) currentBootCount else previous.lastBootCount,
            todaySteps = 0,
            updatedAtMs = nowMs,
        )
    }
}

/**
 * Universal Android hardware pedometer engine powered by standard `Sensor.TYPE_STEP_COUNTER`.
 * - Maintains a continuous low-power hardware FIFO-batched listener (`maxReportLatencyUs = 60s`)
 *   while active so steps are cached seamlessly even on OEMs that delay one-shot listeners.
 * - Schedules an `AlarmManager` local-midnight rollover snapshot targeting non-exported
 *   [StepMidnightRolloverReceiver] so morning steps are always measured from 00:00.
 * - Runs independently of `healthConnectEnabled` whenever `ACTIVITY_RECOGNITION` is granted.
 */
@Singleton
class HardwareStepCounterEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val healthStateStore: HealthStateStore,
    private val privacy: com.companion.space.core.datastore.PrivacySettingsStore? = null,
) {
    private val sensorManager: SensorManager?
        get() = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ledgerMutex = Mutex()
    private val continuousActive = AtomicBoolean(false)

    @Volatile
    private var lastCachedRawCounter: Float = -1f

    @Volatile
    private var lastCachedAtMs: Long = 0L

    @Volatile
    private var lastPersistedRawCounter: Float = -1f

    @Volatile
    private var lastPersistedAtMs: Long = 0L

    @Volatile
    private var lastPersistedDateIso: String = ""

    private suspend fun activeGrant(): String? {
        val settings = privacy?.currentSettings() ?: return ""
        return settings.stepGrantId.takeIf { settings.allowsHardwareStepTracking }
    }

    suspend fun forgetStepSession() {
        stopContinuousBatchTracking()
        ledgerMutex.withLock {
            lastCachedAtMs = 0
            lastCachedRawCounter = -1f
            lastPersistedAtMs = 0
            lastPersistedRawCounter = -1f
            lastPersistedDateIso = ""
            healthStateStore.saveStepLedger(StepCounterLedgerState())
        }
    }

    private val continuousStepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (!continuousActive.get()) return
            val value = event?.values?.firstOrNull() ?: return
            if (!value.isFinite() || value < 0f) return
            val delayMs = ((SystemClock.elapsedRealtimeNanos() - event.timestamp) / 1_000_000L).coerceAtLeast(0)
            val nowMs = System.currentTimeMillis() - delayMs
            if (nowMs < lastCachedAtMs) return
            lastCachedRawCounter = value
            lastCachedAtMs = nowMs
            val todayIso = java.time.Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
            if (shouldPersistContinuousSample(
                    rawValue = value,
                    todayDateIso = todayIso,
                    nowMs = nowMs,
                    lastPersistedRaw = lastPersistedRawCounter,
                    lastPersistedDateIso = lastPersistedDateIso,
                    lastPersistedAtMs = lastPersistedAtMs,
                )
            ) {
                lastPersistedRawCounter = value
                lastPersistedAtMs = nowMs
                lastPersistedDateIso = todayIso
                scope.launch {
                    val grant = activeGrant() ?: return@launch
                    if (continuousActive.get()) recordRawSampleLocked(value, todayIso, nowMs, grant)
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun hasStepCounterSensor(): Boolean = runCatching {
        sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
    }.getOrDefault(false)

    fun hasActivityRecognitionPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACTIVITY_RECOGNITION,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun canTrackHardwareSteps(): Boolean = hasStepCounterSensor() && hasActivityRecognitionPermission()

    /**
     * Registers a persistent low-power hardware FIFO-batched `TYPE_STEP_COUNTER` listener
     * (`maxReportLatencyUs = 60_000_000`) and schedules the next 00:00 local-midnight rollover alarm.
     */
    fun startContinuousBatchTracking() {
        if (!canTrackHardwareSteps()) return
        scheduleNextMidnightRollover()
        val sm = sensorManager ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
        if (!continuousActive.compareAndSet(false, true)) return
        val ok = runCatching {
            sm.registerListener(
                continuousStepListener,
                sensor,
                SensorManager.SENSOR_DELAY_NORMAL,
                FIFO_BATCH_LATENCY_US,
            )
        }.getOrDefault(false)
        if (!ok) {
            continuousActive.set(false)
        }
    }

    fun stopContinuousBatchTracking() {
        if (!continuousActive.compareAndSet(true, false)) return
        runCatching { sensorManager?.unregisterListener(continuousStepListener) }
    }

    fun scheduleNextMidnightRollover(nowMs: Long = System.currentTimeMillis()) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val zone = ZoneId.systemDefault()
        val nextMidnightMs = LocalDate.now(zone)
            .plusDays(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli() + 1_000L
        val triggerWallMs = maxOf(nextMidnightMs, nowMs + 60_000L)
        val pendingIntent = buildMidnightPendingIntent()
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerWallMs,
                pendingIntent,
            )
        }
    }

    fun cancelMidnightRollover() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { alarmManager.cancel(buildMidnightPendingIntent()) }
    }

    /**
     * Executes the 00:00 local-midnight rollover snapshot using the latest FIFO hardware value
     * (or yesterday's persisted counter if stationary) so morning steps start cleanly at 00:00.
     */
    suspend fun performMidnightRollover(
        todayDateIso: String = HealthStateStore.currentLocalDateIso(),
        nowMs: Long = System.currentTimeMillis(),
    ): StepCounterLedgerState = withContext(Dispatchers.IO) {
        val grant = activeGrant() ?: return@withContext StepCounterLedgerState()
        if (continuousActive.get()) {
            runCatching { sensorManager?.flush(continuousStepListener) }
        }
        val sampled = if (canTrackHardwareSteps()) {
            freshCachedRawCounter(nowMs) ?: sampleHardwareCounterOnce(timeoutMs = 1_500L)
        } else {
            null
        }
        val bootCount = readDeviceBootCount()
        ledgerMutex.withLock {
            val previous = healthStateStore.readStepLedger().takeIf { it.grantId == grant } ?: StepCounterLedgerState()
            if (grant != activeGrant()) return@withLock previous
            if (nowMs - startOfDateEpochMs(todayDateIso) > 600_000L) return@withLock previous
            val updated = StepCounterReducer.snapshotMidnightBaseline(
                previous = previous,
                cachedRawCounter = sampled,
                todayDateIso = todayDateIso,
                currentBootCount = bootCount,
                nowMs = nowMs,
            )
            if (updated != previous) {
                healthStateStore.saveStepLedger(updated.copy(grantId = grant))
            }
            updated
        }
    }

    /**
     * Reads today's step count from continuous FIFO cache or short one-shot listener,
     * persisting the midnight- and reboot-safe ledger into DataStore.
     */
    suspend fun readTodaySteps(
        todayDateIso: String = HealthStateStore.currentLocalDateIso(),
        timeoutMs: Long = 1_500L,
    ): HardwareStepReadResult = withContext(Dispatchers.IO) {
        if (!hasStepCounterSensor()) {
            return@withContext HardwareStepReadResult.UnsupportedHardware
        }
        if (!hasActivityRecognitionPermission()) {
            return@withContext HardwareStepReadResult.NeedsPermission
        }

        if (continuousActive.get()) {
            runCatching { sensorManager?.flush(continuousStepListener) }
        }

        val grant = activeGrant() ?: return@withContext HardwareStepReadResult.NeedsPermission
        val rawSample = freshCachedRawCounter(System.currentTimeMillis()) ?: sampleHardwareCounterOnce(timeoutMs)
        val nowMs = System.currentTimeMillis()
        if (grant != activeGrant()) return@withContext HardwareStepReadResult.NeedsPermission

        if (rawSample != null) {
            val updated = recordRawSampleLocked(rawSample, todayDateIso, nowMs, grant)
            return@withContext HardwareStepReadResult.Ready(
                todaySteps = updated.todaySteps,
                updatedAtMs = updated.updatedAtMs,
                estimated = updated.estimated,
            )
        }

        // Stationary OEM 1500ms timeout fallback: preserve today's persisted ledger without resetting!
        val previous = healthStateStore.readStepLedger().takeIf { it.grantId == grant } ?: StepCounterLedgerState()
        if (previous.dateIso == todayDateIso && previous.baselineRawCounter >= 0f) {
            return@withContext HardwareStepReadResult.Ready(
                todaySteps = previous.todaySteps,
                updatedAtMs = previous.updatedAtMs,
                estimated = previous.estimated,
                fresh = false,
            )
        }

        HardwareStepReadResult.Ready(todaySteps = 0, updatedAtMs = 0L, estimated = true, fresh = false)
    }

    private suspend fun recordRawSampleLocked(
        rawSample: Float,
        todayDateIso: String,
        nowMs: Long,
        grant: String,
    ): StepCounterLedgerState = ledgerMutex.withLock {
        if (grant != activeGrant()) return@withLock StepCounterLedgerState()
        val previous = healthStateStore.readStepLedger().takeIf { it.grantId == grant } ?: StepCounterLedgerState()
        val bootCount = readDeviceBootCount()
        val bootTimeMs = computeDeviceBootTimeMs(nowMs)
        val startOfTodayMs = startOfDateEpochMs(todayDateIso)
        val updated = StepCounterReducer.reduce(
            previous = previous,
            rawCounterValue = rawSample,
            todayDateIso = todayDateIso,
            currentBootCount = bootCount,
            nowMs = nowMs,
            bootTimeMs = bootTimeMs,
            startOfTodayMs = startOfTodayMs,
        )
        healthStateStore.saveStepLedger(updated.copy(grantId = grant))
        lastPersistedRawCounter = rawSample
        lastPersistedAtMs = nowMs
        lastPersistedDateIso = todayDateIso
        updated
    }

    private fun freshCachedRawCounter(nowMs: Long): Float? {
        val cached = lastCachedRawCounter
        if (cached < 0f || !cached.isFinite()) return null
        return if ((nowMs - lastCachedAtMs) in 0L..CACHED_FIFO_MAX_AGE_MS) cached else null
    }

    private suspend fun sampleHardwareCounterOnce(timeoutMs: Long): Float? {
        val sm = sensorManager ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Float?> { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent?) {
                        val value = event?.values?.firstOrNull()
                        runCatching { sm.unregisterListener(this) }
                        if (value != null && value.isFinite() && value >= 0f) {
                            lastCachedRawCounter = value
                            lastCachedAtMs = System.currentTimeMillis()
                        }
                        if (cont.isActive) {
                            cont.resume(value)
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                cont.invokeOnCancellation {
                    runCatching { sm.unregisterListener(listener) }
                }
                val registered = runCatching {
                    sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
                }.getOrDefault(false)
                if (!registered && cont.isActive) {
                    cont.resume(null)
                }
            }
        }
    }

    private fun buildMidnightPendingIntent(): PendingIntent {
        val intent = Intent(context, StepMidnightRolloverReceiver::class.java).apply {
            action = ACTION_STEP_MIDNIGHT_ROLLOVER
        }
        return PendingIntent.getBroadcast(
            context,
            MIDNIGHT_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun readDeviceBootCount(): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    private fun computeDeviceBootTimeMs(nowMs: Long): Long {
        val uptimeMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        return if (uptimeMs > 0L && nowMs >= uptimeMs) nowMs - uptimeMs else -1L
    }

    private fun startOfDateEpochMs(dateIso: String): Long = runCatching {
        val zone = ZoneId.systemDefault()
        LocalDate.parse(dateIso).atStartOfDay(zone).toInstant().toEpochMilli()
    }.getOrDefault(-1L)

    companion object {
        const val ACTION_STEP_MIDNIGHT_ROLLOVER = "com.companion.space.ACTION_STEP_MIDNIGHT_ROLLOVER"
        const val FIFO_BATCH_LATENCY_US = 60_000_000
        const val PERSIST_MIN_INTERVAL_MS = 30_000L
        const val PERSIST_MIN_STEP_DELTA = 20f
        private const val CACHED_FIFO_MAX_AGE_MS = 65_000L
        private const val MIDNIGHT_ALARM_REQUEST_CODE = 4202

        internal fun shouldPersistContinuousSample(
            rawValue: Float,
            todayDateIso: String,
            nowMs: Long,
            lastPersistedRaw: Float,
            lastPersistedDateIso: String,
            lastPersistedAtMs: Long,
        ): Boolean {
            if (lastPersistedRaw < 0f || lastPersistedDateIso != todayDateIso) return true
            if (rawValue < lastPersistedRaw) return true
            if ((rawValue - lastPersistedRaw) >= PERSIST_MIN_STEP_DELTA) return true
            if ((nowMs - lastPersistedAtMs) >= PERSIST_MIN_INTERVAL_MS) return true
            return false
        }
    }
}
