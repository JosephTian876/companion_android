package com.companion.space.core.location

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
 * Private (`android:exported="false"`) AlarmManager receiver for [DozeHeartbeatScheduler.ACTION_DOZE_HEARTBEAT].
 * Isolated from exported [BootRecoveryReceiver] so external local apps cannot forge or spam Doze wakeups.
 */
@AndroidEntryPoint
class DozeHeartbeatReceiver : BroadcastReceiver() {

    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var dozeHeartbeatScheduler: DozeHeartbeatScheduler

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != DozeHeartbeatScheduler.ACTION_DOZE_HEARTBEAT) return

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            return
        }

        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val settings = privacySettingsStore.currentSettings()
                dozeHeartbeatScheduler.cancelLegacyDozeAlarm()
                if (!settings.locationSharingEnabled || settings.isLocationStealthActive()) {
                    return@launch
                }
                dozeHeartbeatScheduler.enqueueImmediateHeartbeat()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
