package com.companion.space.core.health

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
import com.companion.space.data.repository.HealthTelemetryRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Strictly opt-in periodic WorkManager worker (every 30 minutes) that syncs fused hardware
 * pedometer + Health Connect summary and uploads telemetry when `healthConnectEnabled == true`.
 */
@HiltWorker
class HealthTelemetryWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val privacySettingsStore: PrivacySettingsStore,
    private val hardwareStepCounterEngine: HardwareStepCounterEngine,
    private val healthTelemetryRepository: HealthTelemetryRepository,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.healthConnectEnabled || !settings.healthBackgroundEnabled) {
            hardwareStepCounterEngine.stopContinuousBatchTracking()
            hardwareStepCounterEngine.cancelMidnightRollover()
            cancelPeriodicSync(applicationContext)
            return Result.success()
        }
        runCatching { healthTelemetryRepository.syncHealthIfEnabled(isBackground = true) }
        return Result.success()
    }

    companion object {
        const val PERIODIC_WORK_NAME = "companion_health_telemetry_periodic"

        fun schedulePeriodicSync(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<HealthTelemetryWorker>(30L, TimeUnit.MINUTES)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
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

        fun cancelPeriodicSync(context: Context) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
            }
        }
    }
}
