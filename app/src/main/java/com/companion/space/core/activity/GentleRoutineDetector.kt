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

    private data class Candidate(
        val signal: String,
        val sinceMs: Long,
        val attemptedAtMs: Long,
        val attempts: Int,
    )

    private var wasCharging = false
    private var restedAtMs = 0L
    private var unpluggedAtMs = 0L
    private var lastConfirmed: Candidate? = null
    private var pending: Candidate? = null

    @Synchronized
    fun evaluate(enabled: Boolean, observation: RoutineObservation): String? {
        if (!enabled) {
            reset()
            return null
        }
        val now = observation.nowMs
        val night = observation.hourOfDay >= 22 || observation.hourOfDay < 5
        val morning = observation.hourOfDay in 5..11
        if (morning && wasCharging && !observation.isCharging) unpluggedAtMs = now
        wasCharging = observation.isCharging
        val home = !observation.hasSavedHomePlace || observation.isInsideHomeGeofence ||
            observation.isOnHomeWifi || !observation.locationSharingEnabled
        val bedtime = night && home && observation.isCharging && !observation.isScreenOn &&
            observation.screenOffDurationMs >= BEDTIME_SCREEN_OFF_MIN_MS
        if (bedtime) restedAtMs = now
        val awakening = morning && !observation.isCharging && observation.isScreenOn && observation.isDeviceUnlocked &&
            (unpluggedAtMs > 0L && now - unpluggedAtMs in 0L..RETRY_WINDOW_MS ||
                restedAtMs > 0L && now - restedAtMs in 0L..REST_WINDOW_MS)
        val prior = pending?.takeIf {
            if (it.signal == SIGNAL_MORNING_AWAKE) morning else night
        }
        pending = prior
        val signal = when {
            bedtime -> SIGNAL_BEDTIME_LIKELY
            awakening -> SIGNAL_MORNING_AWAKE
            else -> return null
        }
        if (lastConfirmed?.let {
                it.signal == signal && now - it.attemptedAtMs in 0L until DEDUP_WINDOW_MS
            } == true
        ) return null

        if (prior == null) {
            pending = Candidate(signal, now, now, 1)
        } else {
            if (now - prior.sinceMs !in 0L..RETRY_WINDOW_MS || prior.attempts >= MAX_ATTEMPTS ||
                now - prior.attemptedAtMs < RETRY_INTERVAL_MS
            ) return null
            pending = prior.copy(attemptedAtMs = now, attempts = prior.attempts + 1)
        }
        return signal
    }

    /** Only the matching, accepted activity receipt consumes the wake-up observation. */
    @Synchronized
    fun confirm(signal: String, attemptedAtMs: Long) {
        val candidate = pending ?: return
        if (candidate.signal != signal || candidate.attemptedAtMs != attemptedAtMs) return
        lastConfirmed = candidate
        pending = null
        if (signal == SIGNAL_MORNING_AWAKE) {
            restedAtMs = 0L
            unpluggedAtMs = 0L
        }
    }

    @Synchronized
    fun canRetry(nowMs: Long): Boolean = pending?.let {
        it.attempts < MAX_ATTEMPTS && nowMs - it.sinceMs in 0L..RETRY_WINDOW_MS
    } ?: false

    @Synchronized
    fun stopRetrying(attemptedAtMs: Long) {
        pending?.takeIf { it.attemptedAtMs == attemptedAtMs }?.let {
            pending = it.copy(attempts = MAX_ATTEMPTS)
        }
    }

    @Synchronized
    fun reset() {
        wasCharging = false
        restedAtMs = 0L
        unpluggedAtMs = 0L
        lastConfirmed = null
        pending = null
    }

    companion object {
        const val SIGNAL_BEDTIME_LIKELY = "bedtime_likely"
        const val SIGNAL_MORNING_AWAKE = "morning_awake"
        const val BEDTIME_SCREEN_OFF_MIN_MS = 20L * 60L * 1000L
        const val RETRY_INTERVAL_MS = 60_000L
        private const val RETRY_WINDOW_MS = 10L * 60_000L
        private const val REST_WINDOW_MS = 14L * 60L * 60_000L
        private const val MAX_ATTEMPTS = 3
        private const val DEDUP_WINDOW_MS = 4L * 60L * 60L * 1000L
    }
}
