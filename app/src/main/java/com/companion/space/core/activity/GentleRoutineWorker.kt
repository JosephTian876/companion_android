package com.companion.space.core.activity

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GatewayResult
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Independent opt-in periodic WorkManager check for Gentle Routine (`bedtime_likely` / `morning_awake`)
 * so morning/night routine sensing works cleanly even when continuous background location sharing is OFF!
 */
@HiltWorker
class GentleRoutineWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val privacySettingsStore: PrivacySettingsStore,
    private val deviceContextSyncManager: DeviceContextSyncManager,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.gentleRoutineEnabled) {
            cancelPeriodicCheck(applicationContext)
            return Result.success()
        }
        val result = deviceContextSyncManager.syncDeviceActivity(force = false)
        return if (result is GatewayResult.Error && runAttemptCount < 2 && deviceContextSyncManager.mayRetryRoutine()) {
            Result.retry()
        } else Result.success()
    }

    companion object {
        const val PERIODIC_WORK_NAME = "companion_gentle_routine_periodic"

        fun schedulePeriodicCheck(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<GentleRoutineWorker>(30L, TimeUnit.MINUTES)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    )
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1L, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            }
        }

        fun cancelPeriodicCheck(context: Context) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
            }
        }
    }
}
