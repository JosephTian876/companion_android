package com.companion.space.core.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.companion.space.core.activity.GentleRoutineWorker
import com.companion.space.core.activity.NowPlayingListenerService
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HealthTelemetryWorker
import com.companion.space.core.model.PrivacySettings
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Restores adaptive location sharing and Doze-resistant heartbeats strictly on system
 * `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` broadcasts without crashing under Android 14–17
 * Foreground Service restrictions. Internal Doze alarms are handled separately by the
 * non-exported [DozeHeartbeatReceiver].
 */
@AndroidEntryPoint
class BootRecoveryReceiver : BroadcastReceiver() {

    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var dozeHeartbeatScheduler: DozeHeartbeatScheduler
    @Inject lateinit var hardwareStepCounterEngine: HardwareStepCounterEngine

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            return
        }

        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val settings = privacySettingsStore.currentSettings()
                val hwStepsAllowed = settings.allowsHardwareStepTracking &&
                    hardwareStepCounterEngine.canTrackHardwareSteps()
                if (hwStepsAllowed) {
                    hardwareStepCounterEngine.scheduleNextMidnightRollover()
                } else {
                    hardwareStepCounterEngine.stopContinuousBatchTracking()
                    hardwareStepCounterEngine.cancelMidnightRollover()
                }
                if (settings.healthConnectEnabled) {
                    HealthTelemetryWorker.schedulePeriodicSync(context)
                } else {
                    HealthTelemetryWorker.cancelPeriodicSync(context)
                }
                if (settings.gentleRoutineEnabled) {
                    GentleRoutineWorker.schedulePeriodicCheck(context)
                }
                if (shouldRequestNotificationRebind(settings)) {
                    NowPlayingListenerService.requestRebindSafely(context)
                }
                if (!settings.allowsBackgroundLocationWork()) {
                    return@launch
                }

                // Always restore WorkManager + Doze alarm first (100% safe on API 34–36).
                dozeHeartbeatScheduler.scheduleAll()
                dozeHeartbeatScheduler.enqueueImmediateHeartbeat()
                // Best-effort FGS restart; catches ForegroundServiceStartNotAllowedException
                // cleanly on Android 14–17 when background start is restricted.
                LocationShareService.startServiceSafely(context)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        fun shouldRequestNotificationRebind(settings: PrivacySettings): Boolean =
            settings.nowPlayingEnabled || settings.lifeSignalsEnabled
    }
}
