package com.companion.space.core.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.health.connect.client.HealthConnectClient

/**
 * Universal Android 9–17 Health Connect permission & settings intent helper.
 *
 * Launching `REQUEST_HEALTH_PERMISSIONS` can fail or no-op on some Android 14–17 / OEM ROMs
 * when Health Connect is embedded in system settings or temporarily unavailable. This helper
 * cleanly cascades:
 * 1. ActivityResultLauncher (`PermissionController.createRequestPermissionResultContract()`)
 * 2. `android.health.connect.action.HEALTH_HOME_SETTINGS` (Android 14+ OS Health Connect hub)
 * 3. `HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS` (AndroidX Health Connect settings)
 * 4. `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` (universal app permissions fallback)
 */
object HealthPermissionIntentHelper {

    const val ACTION_ANDROID_14_HEALTH_HOME_SETTINGS = "android.health.connect.action.HEALTH_HOME_SETTINGS"

    fun launchPermissionsOrFallback(
        context: Context,
        permissions: Set<String>,
        launcher: ActivityResultLauncher<Set<String>>?,
        onFallbackFeedback: ((String) -> Unit)? = null,
    ): Boolean {
        if (permissions.isNotEmpty() && launcher != null) {
            val launched = runCatching {
                launcher.launch(permissions)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return openHealthConnectSettingsFallback(context, onFallbackFeedback)
    }

    fun openHealthConnectSettingsFallback(
        context: Context,
        onFeedback: ((String) -> Unit)? = null,
    ): Boolean {
        val candidates = listOf(
            Intent(ACTION_ANDROID_14_HEALTH_HOME_SETTINGS) to "已打开系统健康连接设置，请为「陪伴空间」开启读取权限",
            Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS) to "已打开健康连接设置，请为「陪伴空间」开启读取权限",
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ) to "当前系统未提供独立健康连接入口，已打开应用详情页供管理权限",
        )
        for ((intent, hint) in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) {
                onFeedback?.invoke(hint)
                return true
            }
        }
        onFeedback?.invoke("无法打开系统健康权限页，请手动前往系统设置中的健康连接或应用权限")
        return false
    }
}
