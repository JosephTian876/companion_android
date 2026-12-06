package com.companion.space.core.location

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Battery-friendly Doze-respecting heartbeat scheduler:
 * - Relies solely on WorkManager periodic work (network-connected constraint, Doze-coalesced).
 * - Explicitly removes the redundant 18-minute Doze-breaking `AlarmManager.setAndAllowWhileIdle`
 *   wakeup and cancels any lingering legacy alarm left over from prior versions.
 */
@Singleton
class DozeHeartbeatScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun scheduleAll() {
        schedulePeriodicWork()
        cancelLegacyDozeAlarm()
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
     * Retained as a safe compatibility method: Doze-breaking 18-minute alarms are disabled
     * to protect idle battery life; calling this ensures any legacy alarm is cancelled.
     */
    @Suppress("UNUSED_PARAMETER")
    fun scheduleNextDozeAlarm(delayMs: Long = DEFAULT_ALARM_INTERVAL_MS) {
        cancelLegacyDozeAlarm()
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
        const val PERIODIC_WORK_NAME = "companion_location_heartbeat_periodic"
        const val IMMEDIATE_WORK_NAME = "companion_location_heartbeat_immediate"
        const val PERIODIC_INTERVAL_MINUTES = 15L
        const val DOZE_BREAKING_ALARM_ENABLED = false
        private const val DOZE_ALARM_REQUEST_CODE = 4201
        private const val DEFAULT_ALARM_INTERVAL_MS = 18L * 60L * 1000L
    }
}
