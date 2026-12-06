package com.companion.space.core.location

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GatewayResult
import com.companion.space.data.repository.LocationRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Doze-proof periodic worker that pulses `/location/heartbeat` and automatically
 * reacquires a fresh high-precision coordinate fix if the gateway returns HTTP 409
 * (`reacquire_location: true`).
 */
@HiltWorker
class LocationHeartbeatWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val privacySettingsStore: PrivacySettingsStore,
    private val locationRepository: LocationRepository,
    private val dozeHeartbeatScheduler: DozeHeartbeatScheduler,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val settings = privacySettingsStore.currentSettings()
        if (!settings.locationSharingEnabled || settings.isLocationStealthActive()) {
            return Result.success()
        }

        val heartbeat = locationRepository.sendHeartbeat()
        return when (heartbeat) {
            is GatewayResult.Success -> {
                dozeHeartbeatScheduler.scheduleNextDozeAlarm()
                Result.success()
            }
            is GatewayResult.Error -> {
                if (heartbeat.reacquireLocation) {
                    val upload = locationRepository.uploadCurrentLocationNow()
                    dozeHeartbeatScheduler.scheduleNextDozeAlarm()
                    if (upload is GatewayResult.Success) Result.success() else Result.retry()
                } else if (heartbeat.httpCode in 400..499 && heartbeat.httpCode != 429) {
                    Result.success()
                } else {
                    Result.retry()
                }
            }
        }
    }
}
