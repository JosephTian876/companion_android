package com.companion.space.core.location

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.PrivacySettings
import com.companion.space.data.repository.LocationRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

internal enum class LocationRecovery { STOP, WAIT, NEEDS_FOREGROUND, START, RUNNING }

internal fun PrivacySettings.locationRecovery(
    nowMs: Long,
    granted: Boolean,
    running: Boolean,
    expectedGrant: String? = null,
): LocationRecovery = when {
    effectiveLocationShareMode != LocationShareMode.CONTINUOUS_BACKGROUND -> LocationRecovery.STOP
    expectedGrant != null && (expectedGrant.isBlank() || expectedGrant != locationGrantId) -> LocationRecovery.STOP
    !granted -> LocationRecovery.NEEDS_FOREGROUND
    isLocationStealthActive(nowMs) -> LocationRecovery.WAIT
    running -> LocationRecovery.RUNNING
    else -> LocationRecovery.START
}

@HiltWorker
class LocationRecoveryWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settingsStore: PrivacySettingsStore,
    private val repository: LocationRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val grant = inputData.getString(GRANT) ?: return Result.success()
        val settings = settingsStore.currentSettings()
        if (settings.locationGrantId != grant || settings.locationPausedUntilEpochMs != inputData.getLong(UNTIL, 0L)) {
            return Result.success()
        }
        if (settings.isLocationStealthActive()) return Result.retry()
        repository.recoverSharing(grant)
        return Result.success()
    }

    companion object {
        internal const val GRANT = "location_grant"
        internal const val UNTIL = "resume_at"
    }
}
