package com.companion.space.core.health

import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.StepsSource

internal data class HealthAccess(
    val pairing: String,
    val enabled: Boolean,
    val stepGrant: String,
    val permissions: Set<String>,
    val workoutDetails: Boolean,
)

internal fun PrivacySettings.healthAccess() = HealthAccess(
    pairingId, healthConnectEnabled, stepGrantId, selectedHealthPermissions(), healthExerciseEnabled && healthWorkoutDetailsEnabled,
)

/** Project the same local display at cold start and immediately after an opt-out. */
internal fun HealthSummarySnapshot.visibleFor(settings: PrivacySettings): HealthSummarySnapshot {
    if (!settings.healthConnectEnabled || pairingId != settings.pairingId) {
        return HealthSummarySnapshot(dateIso = dateIso, pairingId = settings.pairingId, syncState = HealthSyncState.DISABLED)
    }
    return copy(
        todaySteps = todaySteps.takeIf { settings.healthStepsEnabled },
        stepsSource = if (settings.healthStepsEnabled) stepsSource else StepsSource.NONE,
        lastNightSleepHours = lastNightSleepHours.takeIf { settings.healthSleepEnabled },
        restingHeartRateBpm = restingHeartRateBpm.takeIf { settings.healthHeartRateEnabled },
        avgHeartRateBpm = avgHeartRateBpm.takeIf { settings.healthAverageRateEnabled },
        systolicMmHg = systolicMmHg.takeIf { settings.healthBloodPressureEnabled },
        diastolicMmHg = diastolicMmHg.takeIf { settings.healthBloodPressureEnabled },
        latestExerciseType = latestExerciseType.takeIf { settings.healthExerciseEnabled },
        latestExerciseMinutes = latestExerciseMinutes.takeIf { settings.healthExerciseEnabled },
        latestExerciseTitle = latestExerciseTitle.takeIf { settings.healthExerciseEnabled },
    )
}
