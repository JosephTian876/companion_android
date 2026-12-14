package com.companion.space.core.location

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Zero-GPS, permissionless Doze-resilient heartbeat scheduler:
 * 1. Schedules 15-minute network-constrained [LocationHeartbeatWorker] via WorkManager.
 * 2. Arms an inexact, permissionless [AlarmManager.setAndAllowWhileIdle] pulse
 *    (`ELAPSED_REALTIME_WAKEUP`, ZERO `SCHEDULE_EXACT_ALARM` required!):
 *    - Daytime (07:00–23:59): every 28 minutes (stays comfortably inside the server's 30m fresh TTL).
 *    - Nighttime (00:00–06:59): every 45 minutes (stays well inside the 4h heartbeat grace window
 *      while minimizing overnight wakeups).
 *    - Strictly sends a lightweight ~100-byte network `/location/heartbeat` with ZERO GPS activation.
 */
@Singleton
class DozeHeartbeatScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun scheduleResumption(grant: String, untilMs: Long, nowMs: Long = System.currentTimeMillis()) {
        if (grant.isBlank() || untilMs <= nowMs) return
        val work = OneTimeWorkRequestBuilder<LocationRecoveryWorker>()
            .setInitialDelay(untilMs - nowMs, TimeUnit.MILLISECONDS)
            .setInputData(androidx.work.workDataOf(
                LocationRecoveryWorker.GRANT to grant,
                LocationRecoveryWorker.UNTIL to untilMs,
            ))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(RESUME_WORK_NAME, ExistingWorkPolicy.REPLACE, work)
    }

    fun cancelResumption() {
        WorkManager.getInstance(context).cancelUniqueWork(RESUME_WORK_NAME)
    }

    fun scheduleAll() {
        schedulePeriodicWork()
        scheduleNextDozeAlarm()
    }

    fun schedulePeriodicWork() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<LocationHeartbeatWorker>(PERIODIC_INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun enqueueImmediateHeartbeat() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<LocationHeartbeatWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /**
     * Schedules the next permissionless [AlarmManager.setAndAllowWhileIdle] zero-GPS network pulse.
     * Never requires `SCHEDULE_EXACT_ALARM` on Android 12–16 (`targetSdk = 36`).
     */
    fun scheduleNextDozeAlarm(
        delayMs: Long = resolveDozePulseIntervalMs(),
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val clampedDelayMs = delayMs.coerceIn(MIN_ALARM_INTERVAL_MS, MAX_ALARM_INTERVAL_MS)
        val triggerAtElapsedMs = SystemClock.elapsedRealtime() + clampedDelayMs
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAtElapsedMs,
                buildHeartbeatPendingIntent(),
            )
        }
    }

    fun cancelLegacyDozeAlarm() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarmManager.cancel(buildHeartbeatPendingIntent())
        }
    }

    fun cancelAll() {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(IMMEDIATE_WORK_NAME)
        }
        cancelLegacyDozeAlarm()
    }

    fun isDozeBreakingAlarmEnabled(): Boolean = DOZE_BREAKING_ALARM_ENABLED

    private fun buildHeartbeatPendingIntent(): PendingIntent {
        val intent = Intent(context, DozeHeartbeatReceiver::class.java).apply {
            action = ACTION_DOZE_HEARTBEAT
        }
        return PendingIntent.getBroadcast(
            context,
            DOZE_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_DOZE_HEARTBEAT = "com.companion.space.ACTION_DOZE_HEARTBEAT"
        const val RESUME_WORK_NAME = "companion_location_resume"
        const val PERIODIC_WORK_NAME = "companion_location_heartbeat_periodic"
        const val IMMEDIATE_WORK_NAME = "companion_location_heartbeat_immediate"
        const val PERIODIC_INTERVAL_MINUTES = 15L
        const val DOZE_BREAKING_ALARM_ENABLED = true
        const val DAYTIME_DOZE_PULSE_INTERVAL_MS = 28L * 60L * 1000L
        const val NIGHT_DOZE_PULSE_INTERVAL_MS = 45L * 60L * 1000L
        private const val MIN_ALARM_INTERVAL_MS = 15L * 60L * 1000L
        private const val MAX_ALARM_INTERVAL_MS = 60L * 60L * 1000L
        private const val DOZE_ALARM_REQUEST_CODE = 4201

        /**
         * Pure JVM-testable adaptive Doze pulse interval:
         * - Night (00:00–06:59): 45 minutes (well inside 4h grace window, ultra-low idle drain).
         * - Daytime (07:00–23:59): 28 minutes (stays inside 30m fresh TTL window).
         */
        fun resolveDozePulseIntervalMs(
            localHour: Int = runCatching { LocalTime.now().hour }.getOrDefault(12),
        ): Long = if (localHour in 0..6) {
            NIGHT_DOZE_PULSE_INTERVAL_MS
        } else {
            DAYTIME_DOZE_PULSE_INTERVAL_MS
        }
    }
}
