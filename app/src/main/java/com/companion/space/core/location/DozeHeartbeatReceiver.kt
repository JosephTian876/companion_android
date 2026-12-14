package com.companion.space.core.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GatewayResult
import com.companion.space.data.repository.LocationRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Private (`android:exported="false"`) AlarmManager receiver for [DozeHeartbeatScheduler.ACTION_DOZE_HEARTBEAT].
 * Isolated from exported [BootRecoveryReceiver] so external local apps cannot forge or spam Doze wakeups.
 *
 * Performs a bounded, strictly zero-GPS pure-network `/location/heartbeat` inside `goAsync()`
 * (penetrating Deep Doze / OEM background freezes without ever waking GPS hardware), then
 * reschedules the next permissionless `setAndAllowWhileIdle` pulse.
 */
@AndroidEntryPoint
class DozeHeartbeatReceiver : BroadcastReceiver() {

    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var dozeHeartbeatScheduler: DozeHeartbeatScheduler
    @Inject lateinit var locationRepository: LocationRepository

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
                if (!settings.allowsBackgroundLocationWork() || !locationRepository.recoverSharing(settings.locationGrantId)) {
                    dozeHeartbeatScheduler.cancelLegacyDozeAlarm()
                    return@launch
                }

                // Always arm the next permissionless Doze pulse before network I/O so transient drops
                // never break the chain.
                dozeHeartbeatScheduler.scheduleNextDozeAlarm()

                val heartbeat = withTimeoutOrNull(DIRECT_HEARTBEAT_TIMEOUT_MS) {
                    runCatching { locationRepository.sendHeartbeat() }.getOrNull()
                }
                when {
                    heartbeat is GatewayResult.Success -> Unit
                    heartbeat is GatewayResult.Error && heartbeat.reacquireLocation -> {
                        // Delegate reacquire (zero-GPS when Wi-Fi anchored) to WorkManager so BroadcastReceiver
                        // finishes swiftly well within Android's 10-second ANR budget.
                        dozeHeartbeatScheduler.enqueueImmediateHeartbeat()
                    }
                    heartbeat is GatewayResult.Error &&
                        heartbeat.httpCode in 400..499 &&
                        heartbeat.httpCode != 429 -> Unit
                    else -> {
                        dozeHeartbeatScheduler.enqueueImmediateHeartbeat()
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        internal const val DIRECT_HEARTBEAT_TIMEOUT_MS = 6_000L
    }
}
