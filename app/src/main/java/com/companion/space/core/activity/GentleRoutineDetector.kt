package com.companion.space.core.activity

import javax.inject.Inject
import javax.inject.Singleton

data class RoutineObservation(
    val hourOfDay: Int,
    val isInsideHomeGeofence: Boolean,
    val isCharging: Boolean,
    val isScreenOn: Boolean,
    val isDeviceUnlocked: Boolean,
    val screenOffDurationMs: Long,
    val nowMs: Long,
    val hasSavedHomePlace: Boolean = true,
    val isOnHomeWifi: Boolean = false,
    val locationSharingEnabled: Boolean = true,
)

/**
 * Opt-in gentle daily routine detector (`gentleRoutineEnabled == true` required!).
 * - Emits `"bedtime_likely"` when nighttime (22:00–04:59) + charging + screen off >= 20 minutes
 *   AND any home-gate condition holds:
 *   1. No `"home"` saved place has been configured yet, OR
 *   2. Inside the saved `"home"` GPS geofence, OR
 *   3. Connected to the bound `"home"` Wi-Fi anchor, OR
 *   4. GPS location sharing is OFF (`locationSharingEnabled == false`, e.g. pure companion mode).
 * - Emits `"morning_awake"` when morning (05:00–11:59) + unplugged after charging (or after
 *   bedtime) + screen unlocked.
 * - Strictly returns `null` whenever `enabled == false`.
 */
@Singleton
class GentleRoutineDetector @Inject constructor() {

    private var wasCharging: Boolean = false
    private var sawBedtimeSignal: Boolean = false
    private var lastEmittedSignal: String? = null
    private var lastEmittedAtMs: Long = 0L

    fun evaluate(
        enabled: Boolean,
        observation: RoutineObservation,
    ): String? {
        if (!enabled) {
            return null
        }

        val isNight = observation.hourOfDay >= 22 || observation.hourOfDay < 5
        val isMorning = observation.hourOfDay in 5..11
        val homeGateSatisfied = !observation.hasSavedHomePlace ||
            observation.isInsideHomeGeofence ||
            observation.isOnHomeWifi ||
            !observation.locationSharingEnabled

        val candidate: String? = when {
            isNight &&
                homeGateSatisfied &&
                observation.isCharging &&
                !observation.isScreenOn &&
                observation.screenOffDurationMs >= BEDTIME_SCREEN_OFF_MIN_MS -> {
                sawBedtimeSignal = true
                SIGNAL_BEDTIME_LIKELY
            }
            isMorning &&
                !observation.isCharging &&
                (wasCharging || sawBedtimeSignal) &&
                observation.isScreenOn &&
                observation.isDeviceUnlocked -> {
                sawBedtimeSignal = false
                SIGNAL_MORNING_AWAKE
            }
            else -> null
        }

        wasCharging = observation.isCharging

        if (candidate == null) return null

        // Deduplicate same routine signal within a 4-hour window
        val sameAsLast = candidate == lastEmittedSignal &&
            (observation.nowMs - lastEmittedAtMs) < DEDUP_WINDOW_MS
        if (sameAsLast) return null

        lastEmittedSignal = candidate
        lastEmittedAtMs = observation.nowMs
        return candidate
    }

    fun reset() {
        wasCharging = false
        sawBedtimeSignal = false
        lastEmittedSignal = null
        lastEmittedAtMs = 0L
    }

    companion object {
        const val SIGNAL_BEDTIME_LIKELY = "bedtime_likely"
        const val SIGNAL_MORNING_AWAKE = "morning_awake"
        const val BEDTIME_SCREEN_OFF_MIN_MS = 20L * 60L * 1000L
        private const val DEDUP_WINDOW_MS = 4L * 60L * 60L * 1000L
    }
}
