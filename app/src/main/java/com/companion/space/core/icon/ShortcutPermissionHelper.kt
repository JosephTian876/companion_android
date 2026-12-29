package com.companion.space.core.icon

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import java.util.Locale

enum class ShortcutPermissionState {
    ALLOWED,
    DENIED,
    ASK,
    UNKNOWN,
}

enum class OemRomFamily {
    XIAOMI_MIUI_HYPEROS,
    OPPO_COLOROS,
    VIVO_ORIGINOS,
    HUAWEI_HARMONY,
    HONOR_MAGIC,
    OTHER,
}

data class ShortcutPermissionGuide(
    val title: String,
    val message: String,
    val steps: String,
    val buttonLabel: String,
    val romFamily: OemRomFamily,
)

/**
 * OEM-aware desktop shortcut permission prober and settings navigation helper.
 *
 * Specifically handles Xiaomi MIUI / HyperOS private `OP_INSTALL_SHORTCUT` (`10017`)
 * where `ShortcutManagerCompat.requestPinShortcut` returns `true` yet silently drops the
 * system confirmation dialog when denied, plus graceful navigation fallbacks for OPPO,
 * vivo, Huawei, Honor, and standard Android devices.
 */
object ShortcutPermissionHelper {
    const val MIUI_OP_INSTALL_SHORTCUT = 10017
    const val MIUI_MODE_ASK = 5
    const val PIN_CONFIRMATION_TIMEOUT_MS = 2_500L
    const val PIN_RECEIVER_GRACE_MS = 15_000L

    const val ACTION_SHORTCUT_PINNED = "com.companion.space.action.SHORTCUT_PINNED_RESULT"
    const val EXTRA_PIN_REQUEST_ID = "extra_pin_request_id"

    fun detectOemRomFamily(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
        systemPropertyReader: (String) -> String = ::readSystemProperty,
    ): OemRomFamily {
        val id = "${manufacturer.trim()} ${brand.trim()}".lowercase(Locale.ROOT)
        if (id.contains("xiaomi") || id.contains("redmi") || id.contains("poco") ||
            systemPropertyReader("ro.miui.ui.version.name").isNotBlank() ||
            systemPropertyReader("ro.mi.os.version.name").isNotBlank()
        ) {
            return OemRomFamily.XIAOMI_MIUI_HYPEROS
        }
        if (id.contains("oppo") || id.contains("oneplus") || id.contains("realme") ||
            systemPropertyReader("ro.build.version.oplusrom").isNotBlank() ||
            systemPropertyReader("ro.build.version.opporom").isNotBlank()
        ) {
            return OemRomFamily.OPPO_COLOROS
        }
        if (id.contains("vivo") || id.contains("iqoo") ||
            systemPropertyReader("ro.vivo.os.version").isNotBlank()
        ) {
            return OemRomFamily.VIVO_ORIGINOS
        }
        if (id.contains("honor") || systemPropertyReader("ro.build.version.magic").isNotBlank()) {
            return OemRomFamily.HONOR_MAGIC
        }
        if (id.contains("huawei") || systemPropertyReader("ro.build.version.emui").isNotBlank()) {
            return OemRomFamily.HUAWEI_HARMONY
        }
        return OemRomFamily.OTHER
    }

    /**
     * Checks whether creating desktop shortcuts is allowed by the OEM permission layer.
     * Uses safe reflection for Xiaomi's private `OP_INSTALL_SHORTCUT (10017)` op code and
     * degrades to [ShortcutPermissionState.UNKNOWN] on any non-Xiaomi ROM or reflection restriction.
     */
    fun checkShortcutPermission(
        context: Context,
        romFamily: OemRomFamily = detectOemRomFamily(),
        miuiOpChecker: (Context) -> Int? = ::readMiuiInstallShortcutOp,
    ): ShortcutPermissionState {
        if (romFamily != OemRomFamily.XIAOMI_MIUI_HYPEROS) {
            return ShortcutPermissionState.UNKNOWN
        }
        return mapMiuiAppOpMode(miuiOpChecker(context))
    }

    internal fun mapMiuiAppOpMode(mode: Int?): ShortcutPermissionState = when (mode) {
        AppOpsManager.MODE_ALLOWED -> ShortcutPermissionState.ALLOWED
        AppOpsManager.MODE_IGNORED,
        AppOpsManager.MODE_ERRORED,
        -> ShortcutPermissionState.DENIED
        MIUI_MODE_ASK -> ShortcutPermissionState.ASK
        AppOpsManager.MODE_DEFAULT -> ShortcutPermissionState.UNKNOWN
        else -> ShortcutPermissionState.UNKNOWN
    }

    private fun readMiuiInstallShortcutOp(context: Context): Int? = runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return@runCatching null
        val method = AppOpsManager::class.java.getMethod(
            "checkOpNoThrow",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
        )
        method.invoke(
            appOps,
            MIUI_OP_INSTALL_SHORTCUT,
            Process.myUid(),
            context.packageName,
        ) as? Int
    }.getOrNull()

    /**
     * Builds an ordered list of candidate intents to open the OEM shortcut permission editor,
     * always terminating with the universal Android App Details settings screen.
     */
    fun buildPermissionSettingsIntents(
        packageName: String,
        romFamily: OemRomFamily = detectOemRomFamily(),
    ): List<Intent> {
        val candidates = mutableListOf<Intent>()
        when (romFamily) {
            OemRomFamily.XIAOMI_MIUI_HYPEROS -> {
                candidates += Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    component = ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity",
                    )
                    putExtra("extra_pkgname", packageName)
                }
                candidates += Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    component = ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.AppPermissionsEditorActivity",
                    )
                    putExtra("extra_pkgname", packageName)
                }
                candidates += Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    putExtra("extra_pkgname", packageName)
                }
            }

            OemRomFamily.OPPO_COLOROS -> {
                candidates += Intent().apply {
                    component = ComponentName(
                        "com.oplus.safecenter",
                        "com.oplus.safecenter.permission.PermissionAppAllPermissionActivity",
                    )
                    putExtra("packageName", packageName)
                }
                candidates += Intent().apply {
                    component = ComponentName(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.permission.PermissionAppAllPermissionActivity",
                    )
                    putExtra("packageName", packageName)
                }
            }

            OemRomFamily.VIVO_ORIGINOS -> {
                candidates += Intent("permission.intent.action.softPermissionDetail").apply {
                    putExtra("packagename", packageName)
                }
                candidates += Intent().apply {
                    component = ComponentName(
                        "com.vivo.permissionmanager",
                        "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity",
                    )
                    putExtra("packagename", packageName)
                }
            }

            OemRomFamily.HUAWEI_HARMONY -> {
                candidates += Intent().apply {
                    component = ComponentName(
                        "com.huawei.systemmanager",
                        "com.huawei.permissionmanager.ui.MainActivity",
                    )
                    putExtra("packageName", packageName)
                }
            }

            OemRomFamily.HONOR_MAGIC -> {
                candidates += Intent().apply {
                    component = ComponentName(
                        "com.hihonor.systemmanager",
                        "com.hihonor.permissionmanager.ui.MainActivity",
                    )
                    putExtra("packageName", packageName)
                }
            }

            OemRomFamily.OTHER -> Unit
        }
        candidates += Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        return candidates
    }

    fun openShortcutPermissionSettings(
        context: Context,
        romFamily: OemRomFamily = detectOemRomFamily(),
    ): Boolean {
        val pm = context.packageManager
        val needsNewTask = context !is Activity
        val candidates = buildPermissionSettingsIntents(context.packageName, romFamily)
        for (intent in candidates) {
            if (needsNewTask) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resolvable = runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
            if (resolvable && runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return true
            }
        }
        // Final attempt on universal App Info intent even if package visibility returned null
        val fallback = candidates.last()
        return runCatching {
            context.startActivity(fallback)
            true
        }.getOrDefault(false)
    }

    fun buildGuide(
        romFamily: OemRomFamily = detectOemRomFamily(),
        timedOutAfterRequest: Boolean = false,
    ): ShortcutPermissionGuide {
        val lead = if (timedOutAfterRequest) {
            "桌面未弹出确认窗口，可能是系统默认拦截了「桌面快捷方式」权限。"
        } else {
            "系统当前关闭了「桌面快捷方式」权限，开启后即可一键把图标添加到桌面。"
        }
        val steps = when (romFamily) {
            OemRomFamily.XIAOMI_MIUI_HYPEROS ->
                "打开路径：权限管理 → 桌面快捷方式 → 选择「始终允许」，返回本页后重新点击添加即可。"
            OemRomFamily.OPPO_COLOROS ->
                "打开路径：权限管理 → 桌面快捷方式 → 设为「允许」，返回后重新点击添加即可。"
            OemRomFamily.VIVO_ORIGINOS ->
                "打开路径：权限管理 → 桌面快捷方式 → 开启允许，返回后重新点击添加即可。"
            OemRomFamily.HUAWEI_HARMONY, OemRomFamily.HONOR_MAGIC ->
                "打开路径：应用信息 → 权限 → 创建桌面快捷方式 → 允许，返回后重新点击添加即可。"
            OemRomFamily.OTHER ->
                "请在系统应用权限中开启「桌面快捷方式」或「创建快捷方式」，返回后重新点击添加即可。"
        }
        return ShortcutPermissionGuide(
            title = "需要开启「桌面快捷方式」权限",
            message = lead,
            steps = steps,
            buttonLabel = "一键前往开启权限",
            romFamily = romFamily,
        )
    }

    @SuppressLint("PrivateApi")
    private fun readSystemProperty(key: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val get = clazz.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, key, "") as? String).orEmpty().trim()
    }.getOrDefault("")
}
