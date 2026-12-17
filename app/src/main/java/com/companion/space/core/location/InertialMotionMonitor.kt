package com.companion.space.core.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/** Convert measurement time rather than delivery time, including batched sensor events. */
internal fun sensorSampleTimeMs(
    eventNanos: Long,
    elapsedNanos: Long = android.os.SystemClock.elapsedRealtimeNanos(),
    wallMs: Long = System.currentTimeMillis(),
): Long? {
    val age = elapsedNanos - eventNanos
    if (eventNanos <= 0L || age !in 0L..15_000_000_000L) return null
    return wallMs - age / 1_000_000L
}

/**
 * Snapshot of recent inertial sensor evidence used for Zero-Velocity Update (ZVU) stationary
 * locking and anti-false-cycling motion gating.
 */
data class InertialMotionSnapshot(
    val accelVariance: Double? = null,
    val stepsInLast15s: Int = 0,
    val hasAccelData: Boolean = false,
    val hasStepData: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    val isInertialStationary: Boolean
        get() = hasAccelData &&
            accelVariance != null &&
            accelVariance < InertialZvuAnalyzer.ZVU_ACCEL_VAR_THRESHOLD &&
            stepsInLast15s <= InertialZvuAnalyzer.ZVU_STEPS_15S_THRESHOLD

    val hasCyclingCadenceOrVibration: Boolean
        get() = (hasAccelData && accelVariance != null && accelVariance > InertialZvuAnalyzer.CYCLING_MIN_IMU_VARIANCE) ||
            (hasStepData && stepsInLast15s > 0)

    val hasWalkingCadence: Boolean
        get() = (hasStepData && stepsInLast15s >= InertialZvuAnalyzer.WALK_MIN_STEPS_15S) ||
            (hasAccelData && accelVariance != null && accelVariance >= InertialZvuAnalyzer.WALK_MIN_ACCEL_VAR)
}

/**
 * Pure JVM-testable inertial motion analyzer combining:
 * 1. Rolling 1.5s linear acceleration magnitude variance ($\sigma^2$ in $\mathrm{m}^2/\mathrm{s}^4$)
 * 2. Rolling 15s hardware step count (`TYPE_STEP_DETECTOR`) with a hysteresis peak-valley
 *    step fallback ($T_{\text{dwell}} \ge 330\text{ ms}$) when `TYPE_STEP_DETECTOR` is unavailable.
 */
class InertialZvuAnalyzer {

    private data class AccelSample(
        val magnitude: Double,
        val timestampMs: Long,
    )

    private val lock = Any()
    private val accelSamples = ArrayDeque<AccelSample>()
    private val hwStepTimestamps = ArrayDeque<Long>()
    private val fallbackStepTimestamps = ArrayDeque<Long>()

    // Hysteresis peak-valley fallback state
    private var armedForPeak: Boolean = true
    private var lastFallbackStepAtMs: Long = 0L
    private var lastAccelAtMs: Long = 0L
    private var receivedHwStep: Boolean = false

    fun recordLinearAcceleration(ax: Float, ay: Float, az: Float, timestampMs: Long) {
        if (!ax.isFinite() || !ay.isFinite() || !az.isFinite()) return
        val mag = sqrt((ax * ax + ay * ay + az * az).toDouble())
        synchronized(lock) {
            accelSamples.addLast(AccelSample(mag, timestampMs))
            lastAccelAtMs = timestampMs
            pruneLocked(timestampMs)

            // Fallback peak-valley step estimator with >= 330ms dwell hysteresis
            if (armedForPeak && mag >= FALLBACK_STEP_PEAK_MPS2) {
                if (lastFallbackStepAtMs == 0L || (timestampMs - lastFallbackStepAtMs) >= FALLBACK_STEP_DWELL_MS) {
                    fallbackStepTimestamps.addLast(timestampMs)
                    lastFallbackStepAtMs = timestampMs
                }
                armedForPeak = false
            } else if (!armedForPeak && mag <= FALLBACK_STEP_VALLEY_MPS2) {
                armedForPeak = true
            }
        }
    }

    fun recordHardwareStep(timestampMs: Long) {
        synchronized(lock) {
            receivedHwStep = true
            hwStepTimestamps.addLast(timestampMs)
            pruneLocked(timestampMs)
        }
    }

    fun currentSnapshot(nowMs: Long = System.currentTimeMillis()): InertialMotionSnapshot {
        synchronized(lock) {
            pruneLocked(nowMs)
            val accelFresh = lastAccelAtMs > 0L && (nowMs - lastAccelAtMs) <= ACCEL_STALE_MS
            val variance = if (accelFresh && accelSamples.size >= MIN_VARIANCE_SAMPLES) {
                computeVarianceLocked()
            } else {
                null
            }
            val steps15s = if (receivedHwStep) {
                hwStepTimestamps.size
            } else {
                fallbackStepTimestamps.size
            }
            return InertialMotionSnapshot(
                accelVariance = variance,
                stepsInLast15s = steps15s,
                hasAccelData = variance != null,
                hasStepData = receivedHwStep || accelFresh,
                updatedAtMs = maxOf(lastAccelAtMs, hwStepTimestamps.lastOrNull() ?: 0L),
            )
        }
    }

    fun reset() {
        synchronized(lock) {
            accelSamples.clear()
            hwStepTimestamps.clear()
            fallbackStepTimestamps.clear()
            armedForPeak = true
            lastFallbackStepAtMs = 0L
            lastAccelAtMs = 0L
            receivedHwStep = false
        }
    }

    private fun computeVarianceLocked(): Double {
        val n = accelSamples.size
        if (n < 2) return 0.0
        var sum = 0.0
        for (sample in accelSamples) {
            sum += sample.magnitude
        }
        val mean = sum / n
        var sqDiffSum = 0.0
        for (sample in accelSamples) {
            val d = sample.magnitude - mean
            sqDiffSum += d * d
        }
        return sqDiffSum / n
    }

    private fun pruneLocked(nowMs: Long) {
        val accelCutoff = nowMs - ACCEL_WINDOW_MS
        while (accelSamples.isNotEmpty() && accelSamples.first().timestampMs < accelCutoff) {
            accelSamples.removeFirst()
        }
        while (accelSamples.size > MAX_ACCEL_SAMPLES) {
            accelSamples.removeFirst()
        }
        val stepCutoff = nowMs - STEP_WINDOW_MS
        while (hwStepTimestamps.isNotEmpty() && hwStepTimestamps.first() < stepCutoff) {
            hwStepTimestamps.removeFirst()
        }
        while (fallbackStepTimestamps.isNotEmpty() && fallbackStepTimestamps.first() < stepCutoff) {
            fallbackStepTimestamps.removeFirst()
        }
    }

    companion object {
        const val ACCEL_WINDOW_MS = 1_500L
        const val STEP_WINDOW_MS = 15_000L
        const val ACCEL_STALE_MS = 10_000L
        const val MIN_VARIANCE_SAMPLES = 3
        const val MAX_ACCEL_SAMPLES = 96

        const val ZVU_ACCEL_VAR_THRESHOLD = 0.04
        const val ZVU_STEPS_15S_THRESHOLD = 0
        const val WALK_MIN_STEPS_15S = 6
        const val WALK_MIN_ACCEL_VAR = 0.15
        const val CYCLING_MIN_IMU_VARIANCE = 0.06

        const val FALLBACK_STEP_PEAK_MPS2 = 1.35
        const val FALLBACK_STEP_VALLEY_MPS2 = 0.45
        const val FALLBACK_STEP_DWELL_MS = 330L
    }
}

/**
 * Low-power hardware FIFO-batched inertial monitor providing live ZVU stationary lock and
 * cadence evidence to the location pipeline without GMS dependencies.
 */
@Singleton
class InertialMotionMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val analyzer = InertialZvuAnalyzer()
    private val started = AtomicBoolean(false)

    // Gravity low-pass filter fallback when TYPE_LINEAR_ACCELERATION is absent
    private val gravity = FloatArray(3)
    private var gravityInitialized = false
    private var usingLinearAccel = false
    private var stepListenerRegistered = false

    private val accelListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val values = event?.values ?: return
            if (values.size < 3) return
            val nowMs = sensorSampleTimeMs(event.timestamp) ?: return
            if (usingLinearAccel) {
                analyzer.recordLinearAcceleration(values[0], values[1], values[2], nowMs)
            } else {
                if (!gravityInitialized) {
                    gravity[0] = values[0]
                    gravity[1] = values[1]
                    gravity[2] = values[2]
                    gravityInitialized = true
                    return
                }
                val alpha = 0.8f
                gravity[0] = alpha * gravity[0] + (1f - alpha) * values[0]
                gravity[1] = alpha * gravity[1] + (1f - alpha) * values[1]
                gravity[2] = alpha * gravity[2] + (1f - alpha) * values[2]
                analyzer.recordLinearAcceleration(
                    values[0] - gravity[0],
                    values[1] - gravity[1],
                    values[2] - gravity[2],
                    nowMs,
                )
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val measuredAt = sensorSampleTimeMs(event?.timestamp ?: return) ?: return
            analyzer.recordHardwareStep(measuredAt)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun start() {
        val sm = sensorManager ?: return
        if (!started.compareAndSet(false, true)) return

        val linearAccel = runCatching { sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) }.getOrNull()
        val accelSensor = if (linearAccel != null) {
            usingLinearAccel = true
            linearAccel
        } else {
            usingLinearAccel = false
            gravityInitialized = false
            runCatching { sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }.getOrNull()
        }
        if (accelSensor != null) {
            runCatching {
                sm.registerListener(
                    accelListener,
                    accelSensor,
                    SensorManager.SENSOR_DELAY_NORMAL,
                    ACCEL_BATCH_LATENCY_US,
                )
            }
        }

        if (hasActivityRecognitionPermission()) {
            val stepDetector = runCatching { sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) }.getOrNull()
            if (stepDetector != null) {
                stepListenerRegistered = runCatching {
                    sm.registerListener(
                        stepListener,
                        stepDetector,
                        SensorManager.SENSOR_DELAY_NORMAL,
                        STEP_BATCH_LATENCY_US,
                    )
                }.getOrDefault(false)
            }
        }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        val sm = sensorManager ?: return
        runCatching { sm.unregisterListener(accelListener) }
        if (stepListenerRegistered) {
            runCatching { sm.unregisterListener(stepListener) }
            stepListenerRegistered = false
        }
        analyzer.reset()
        gravityInitialized = false
    }

    fun currentSnapshot(nowMs: Long = System.currentTimeMillis()): InertialMotionSnapshot =
        analyzer.currentSnapshot(nowMs)

    private fun hasActivityRecognitionPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    companion object {
        private const val ACCEL_BATCH_LATENCY_US = 1_500_000
        private const val STEP_BATCH_LATENCY_US = 5_000_000
    }
}
