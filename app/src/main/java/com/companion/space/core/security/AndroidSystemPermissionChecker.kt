package com.companion.space.core.security

import android.Manifest
import androidx.core.app.NotificationManagerCompat
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.selectedHealthPermissions
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.SystemPermissionSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Live Android OS permission checker queried on `ON_RESUME` across Settings & Map screens
 * so every permission CTA immediately reflects real granted status when the user returns
 * from Android System Settings or runtime permission dialogs.
 */
@Singleton
class AndroidSystemPermissionChecker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val healthConnectBridge: HealthConnectBridge,
    private val settings: PrivacySettingsStore,
) : SystemPermissionChecker {

    override suspend fun checkAll(): SystemPermissionSnapshot = withContext(Dispatchers.IO) {
        val hasLocation = checkLocationPermission()
        val grantedHealthPerms = readGrantedHealthPermissions()
        val requested = settings.currentSettings().selectedHealthPermissions()
        SystemPermissionSnapshot(
            hasUsageAccessPermission = checkUsageAccessPermission(),
            hasNotificationListenerPermission = checkNotificationListenerPermission(),
            hasHealthConnectPermission = requested.isNotEmpty() && grantedHealthPerms.containsAll(requested),
            hasLocationPermission = hasLocation,
            hasBackgroundLocationPermission = checkBackgroundLocationPermission(hasLocation),
            isIgnoringBatteryOptimizations = checkIgnoringBatteryOptimizations(),
            hasNotificationPermission = checkNotificationPermission(),
            hasActivityRecognitionPermission = checkActivityRecognitionPermission(),
            hasStepCounterSensor = checkStepCounterSensorAvailable(),
            hasHealthStepsPermission = STEPS_READ_PERMISSION in grantedHealthPerms,
        )
    }

    private fun checkUsageAccessPermission(): Boolean = runCatching {
        com.companion.space.core.activity.DeviceContextSyncManager.hasUsageStatsPermission(context)
    }.getOrDefault(false)

    private fun checkNotificationListenerPermission(): Boolean = runCatching {
        com.companion.space.core.activity.NowPlayingListenerService.isNotificationAccessGranted(context)
    }.getOrDefault(false)

    private suspend fun readGrantedHealthPermissions(): Set<String> {
        if (!healthConnectBridge.isAvailable()) return emptySet()
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            client.permissionController.getGrantedPermissions()
        }.getOrDefault(emptySet())
    }

    private fun checkActivityRecognitionPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACTIVITY_RECOGNITION,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun checkStepCounterSensorAvailable(): Boolean = runCatching {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sm?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
    }.getOrDefault(false)

    private fun checkLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun checkBackgroundLocationPermission(hasForegroundLocation: Boolean): Boolean {
        if (!hasForegroundLocation) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun checkIgnoringBatteryOptimizations(): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }.getOrDefault(false)

    private fun checkNotificationPermission(): Boolean = runCatching {
        val enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        enabled && runtimeGranted
    }.getOrDefault(false)

    companion object {
        private val STEPS_READ_PERMISSION = HealthPermission.getReadPermission(StepsRecord::class)
    }
}
