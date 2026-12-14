package com.companion.space.core.location

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.companion.space.R
import com.companion.space.core.activity.GentleRoutineWorker
import com.companion.space.core.activity.NowPlayingListenerService
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HealthTelemetryWorker
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Restores adaptive location sharing and Doze-resistant heartbeats strictly on system
 * `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` broadcasts without crashing under Android 14–16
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
                val hwStepsAllowed = settings.allowsHardwareStepTracking && settings.healthBackgroundEnabled &&
                    hardwareStepCounterEngine.canTrackHardwareSteps()
                if (hwStepsAllowed) {
                    hardwareStepCounterEngine.scheduleNextMidnightRollover()
                } else {
                    hardwareStepCounterEngine.stopContinuousBatchTracking()
                    hardwareStepCounterEngine.cancelMidnightRollover()
                }
                if (settings.healthConnectEnabled && settings.healthBackgroundEnabled) {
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

                // Android 14–16 FGS gate: NEVER call startForegroundService(location) from
                // BOOT_COMPLETED without ACCESS_BACKGROUND_LOCATION, preventing uncatchable
                // ForegroundServiceDidNotStartInTimeException crashes!
                val started = if (hasBackgroundLocationFgsPermissions(context)) {
                    LocationShareService.startServiceSafely(context, fromBackground = true)
                } else {
                    false
                }
                if (!started) {
                    postGracefulResumeNotification(context)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val BOOT_RECOVERY_NOTIFICATION_ID = 2009

        fun shouldRequestNotificationRebind(settings: PrivacySettings): Boolean =
            settings.nowPlayingEnabled || settings.lifeSignalsEnabled

        /**
         * Pure JVM-testable permission policy for starting `FOREGROUND_SERVICE_TYPE_LOCATION`
         * from background (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`).
         */
        fun canStartLocationFgsFromBackground(
            hasForegroundLocation: Boolean,
            hasBackgroundLocation: Boolean,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): Boolean {
            if (!hasForegroundLocation) return false
            if (sdkInt >= Build.VERSION_CODES.Q) {
                return hasBackgroundLocation
            }
            return true
        }

        fun hasBackgroundLocationFgsPermissions(context: Context): Boolean {
            val hasFg = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            val hasBg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            return canStartLocationFgsFromBackground(
                hasForegroundLocation = hasFg,
                hasBackgroundLocation = hasBg,
            )
        }

        fun postGracefulResumeNotification(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val canNotify = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!canNotify) return false
            }
            return runCatching {
                val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                    component = ComponentName(context.packageName, "com.companion.space.MainActivity")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                val pi = PendingIntent.getActivity(
                    context,
                    BOOT_RECOVERY_NOTIFICATION_ID,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val notification = NotificationCompat.Builder(
                    context,
                    LiveUpdateNotificationManager.CHANNEL_LOCATION,
                )
                    .setSmallIcon(R.drawable.ic_notification_companion)
                    .setContentTitle("轻点恢复位置陪伴")
                    .setContentText("设备重启后需要前台打开或授予「始终允许」后台定位权限以恢复持续共享")
                    .setAutoCancel(true)
                    .setSilent(true)
                    .setContentIntent(pi)
                    .build()
                NotificationManagerCompat.from(context).notify(BOOT_RECOVERY_NOTIFICATION_ID, notification)
                true
            }.getOrDefault(false)
        }
    }
}
