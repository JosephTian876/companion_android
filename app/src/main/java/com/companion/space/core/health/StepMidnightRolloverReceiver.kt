package com.companion.space.core.health

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.companion.space.core.datastore.PrivacySettingsStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Private (`android:exported="false"`) AlarmManager receiver firing at 00:00 local midnight
 * to lock today's hardware step counter baseline cleanly without zeroing morning walks.
 */
@AndroidEntryPoint
class StepMidnightRolloverReceiver : BroadcastReceiver() {

    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var hardwareStepCounterEngine: HardwareStepCounterEngine

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != HardwareStepCounterEngine.ACTION_STEP_MIDNIGHT_ROLLOVER) return

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            return
        }

        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val settings = privacySettingsStore.currentSettings()
                if (!settings.allowsHardwareStepTracking || !settings.healthBackgroundEnabled) {
                    hardwareStepCounterEngine.stopContinuousBatchTracking()
                    hardwareStepCounterEngine.cancelMidnightRollover()
                    return@launch
                }
                hardwareStepCounterEngine.performMidnightRollover()
                if (hardwareStepCounterEngine.canTrackHardwareSteps()) {
                    hardwareStepCounterEngine.scheduleNextMidnightRollover()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
