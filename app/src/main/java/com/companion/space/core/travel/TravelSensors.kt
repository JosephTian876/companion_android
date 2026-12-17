package com.companion.space.core.travel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.round

data class BarometerSample(
    val pressureHpa: Double,
    val timestampMs: Long,
)

data class BarometerCabinAnalysis(
    val latestHpa: Double?,
    val baselineHpa: Double?,
    val pressureDropHpa: Double,
    val cabinClimbDetected: Boolean,
    val cabinDescentDetected: Boolean,
)

/**
 * Pure deterministic barometer cabin-pressurization analyzer.
 * Commercial aircraft cabins typically depressurize from sea-level/ground (~980-1025 hPa)
 * to 1,800-2,400m equivalent altitude (~750-850 hPa) during climb — a crisp >= 45 hPa drop
 * (or >= 25 hPa drop entering the 680-865 hPa cabin plateau) over 5-45 minutes.
 */
object BarometerCabinAnalyzer {

    const val MIN_VALID_HPA = 500.0
    const val MAX_VALID_HPA = 1100.0
    const val CABIN_CLIMB_DROP_HPA = 45.0
    const val CABIN_PLATEAU_MIN_DROP_HPA = 25.0
    const val CABIN_PLATEAU_LOW_HPA = 680.0
    const val CABIN_PLATEAU_HIGH_HPA = 865.0
    const val CABIN_DESCENT_RISE_HPA = 35.0
    const val WINDOW_MS = 45L * 60L * 1000L

    fun analyze(
        samples: List<BarometerSample>,
        nowMs: Long = samples.lastOrNull()?.timestampMs ?: System.currentTimeMillis(),
    ): BarometerCabinAnalysis {
        val valid = samples
            .filter {
                it.pressureHpa in MIN_VALID_HPA..MAX_VALID_HPA &&
                    (nowMs - it.timestampMs) in 0L..WINDOW_MS
            }
            .sortedBy { it.timestampMs }

        if (valid.isEmpty()) {
            return BarometerCabinAnalysis(
                latestHpa = null,
                baselineHpa = null,
                pressureDropHpa = 0.0,
                cabinClimbDetected = false,
                cabinDescentDetected = false,
            )
        }

        val latest = valid.last().pressureHpa
        val maxPressure = valid.maxOf { it.pressureHpa }
        val minPressure = valid.minOf { it.pressureHpa }
        val drop = (maxPressure - latest).coerceAtLeast(0.0)
        val rise = (latest - minPressure).coerceAtLeast(0.0)

        // Two abrupt readings can reflect pressure sensor startup, not a sustained change.
        val sustained = valid.size >= 3 && valid.last().timestampMs - valid.first().timestampMs >= 120_000L &&
            valid.subList(1, valid.lastIndex).any { sample ->
                sample.pressureHpa > minPressure + 5.0 && sample.pressureHpa < maxPressure - 5.0 &&
                    sample.timestampMs - valid.first().timestampMs >= 30_000L &&
                    valid.last().timestampMs - sample.timestampMs >= 30_000L
            }
        val climbDetected = sustained && (
            drop >= CABIN_CLIMB_DROP_HPA ||
                (latest in CABIN_PLATEAU_LOW_HPA..CABIN_PLATEAU_HIGH_HPA && drop >= CABIN_PLATEAU_MIN_DROP_HPA)
            )
        val descentDetected = sustained &&
            minPressure in CABIN_PLATEAU_LOW_HPA..CABIN_PLATEAU_HIGH_HPA &&
            rise >= CABIN_DESCENT_RISE_HPA

        return BarometerCabinAnalysis(
            latestHpa = roundOneDecimal(latest),
            baselineHpa = roundOneDecimal(maxPressure),
            pressureDropHpa = roundOneDecimal(drop),
            cabinClimbDetected = climbDetected,
            cabinDescentDetected = descentDetected,
        )
    }

    private fun roundOneDecimal(v: Double): Double = round(v * 10.0) / 10.0
}

/**
 * Optional hardware barometer monitor (`Sensor.TYPE_PRESSURE`).
 * Requires ZERO runtime permissions and gracefully no-ops on devices without a barometer sensor.
 */
@Singleton
class BarometerSensorMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val sensorManager: SensorManager? by lazy {
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }
    private val pressureSensor: Sensor? by lazy {
        runCatching { sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE) }.getOrNull()
    }

    val isAvailable: Boolean
        get() = pressureSensor != null

    private val lock = Any()
    private val samples = ArrayDeque<BarometerSample>()
    private val listening = AtomicBoolean(false)

    private val _latestHpa = MutableStateFlow<Double?>(null)
    val latestHpa: StateFlow<Double?> = _latestHpa.asStateFlow()

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val raw = event?.values?.firstOrNull()?.toDouble() ?: return
            if (raw !in BarometerCabinAnalyzer.MIN_VALID_HPA..BarometerCabinAnalyzer.MAX_VALID_HPA) return
            recordSample(raw, System.currentTimeMillis())
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun start() {
        val manager = sensorManager ?: return
        val sensor = pressureSensor ?: return
        if (!listening.compareAndSet(false, true)) return
        runCatching {
            manager.registerListener(
                sensorListener,
                sensor,
                SensorManager.SENSOR_DELAY_NORMAL,
                5_000_000, // 5s batching for ultra-low battery footprint
            )
        }.onFailure {
            listening.set(false)
        }
    }

    fun stop() {
        if (!listening.compareAndSet(true, false)) return
        runCatching { sensorManager?.unregisterListener(sensorListener) }
    }

    internal fun recordSample(pressureHpa: Double, timestampMs: Long) {
        synchronized(lock) {
            val last = samples.lastOrNull()
            if (last != null && (timestampMs - last.timestampMs) < SAMPLE_MIN_INTERVAL_MS &&
                kotlin.math.abs(pressureHpa - last.pressureHpa) < 1.5
            ) {
                return
            }
            samples.addLast(BarometerSample(pressureHpa, timestampMs))
            while (samples.size > MAX_SAMPLES ||
                (samples.isNotEmpty() && (timestampMs - samples.first().timestampMs) > BarometerCabinAnalyzer.WINDOW_MS)
            ) {
                samples.removeFirst()
            }
        }
        _latestHpa.value = round(pressureHpa * 10.0) / 10.0
    }

    fun currentAnalysis(nowMs: Long = System.currentTimeMillis()): BarometerCabinAnalysis {
        if (!isAvailable) {
            return BarometerCabinAnalysis(
                latestHpa = null,
                baselineHpa = null,
                pressureDropHpa = 0.0,
                cabinClimbDetected = false,
                cabinDescentDetected = false,
            )
        }
        val snapshot = synchronized(lock) { samples.toList() }
        return BarometerCabinAnalyzer.analyze(snapshot, nowMs)
    }

    fun reset() {
        synchronized(lock) { samples.clear() }
        _latestHpa.value = null
    }

    companion object {
        private const val MAX_SAMPLES = 96
        private const val SAMPLE_MIN_INTERVAL_MS = 30_000L
    }
}

/**
 * Observes `Settings.Global.AIRPLANE_MODE_ON` & `Intent.ACTION_AIRPLANE_MODE_CHANGED`.
 * Requires ZERO runtime permissions.
 */
@Singleton
class AirplaneModeMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val started = AtomicBoolean(false)
    private val _isAirplaneModeOn = MutableStateFlow(false)
    val isAirplaneModeOn: StateFlow<Boolean> = _isAirplaneModeOn.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_AIRPLANE_MODE_CHANGED) return
            val state = intent.getBooleanExtra("state", readCurrentState())
            _isAirplaneModeOn.value = state
        }
    }

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return
        _isAirplaneModeOn.value = readCurrentState()
        val filter = IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure {
            started.set(false)
        }
    }

    fun stopMonitoring() {
        if (!started.compareAndSet(true, false)) return
        runCatching { context.unregisterReceiver(receiver) }
    }

    fun readCurrentState(): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    }.getOrDefault(false)
}
