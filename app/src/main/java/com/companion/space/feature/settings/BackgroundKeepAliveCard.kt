package com.companion.space.feature.settings

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.settingAnchor
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Universal Android background keep-alive & permission checklist strings
 * designed neutrally for all Android devices (AOSP/Pixel, Samsung, Xiaomi, OPPO, vivo, etc.).
 */
object BackgroundKeepAliveCopy {
    const val CARD_TITLE = "后台常驻与系统权限体检"
    const val CARD_SUBTITLE = "完成以下 3 项检查，锁屏或切后台时也能稳定保持连接与提醒"
    const val PURE_COMPANION_SUBTITLE = "纯净陪伴模式无需后台定位与精确闹钟，只需完成以下 2 项轻量检查"
    const val ADAPTED_CHIP = "已自动适配当前系统"
    const val PURE_COMPANION_CHIP = "纯净陪伴 · 免定位省电"

    const val STEP_BATTERY_TITLE = "1. 电池优化与后台运行权限"
    const val STEP_BATTERY_OK = "已允许不受限制地在后台运行"
    const val STEP_BATTERY_HINT = "建议在电池设置中设为「不受限制 / 允许后台运行」"

    const val STEP_NOTIFY_TITLE = "2. 通知与锁屏实时状态权限"
    const val STEP_NOTIFY_OK = "通知权限已就绪"
    const val STEP_NOTIFY_HINT = "开启通知后可在锁屏与状态栏接收实时陪伴提醒"

    const val STEP_LOCATION_ALARM_TITLE = "3. 后台定位与定时保活权限"
    const val STEP_LOCATION_ALARM_OK = "后台定位与定时保活均已就绪"
    const val STEP_LOCATION_HINT = "仅在开启位置共享时需要，防止锁屏后中断同步"
    const val STEP_ALARM_HINT = "仅在开启位置共享时需要，建议允许「闹钟和提醒」防止锁屏后中断同步"
}

/**
 * Universal Android background keep-alive & system permission readiness card.
 * In pure companion mode ([showLocationAndAlarmStep] = `false`), high-risk background location
 * and exact-alarm prompts are hidden cleanly.
 */
@Composable
fun BackgroundKeepAliveCard(
    modifier: Modifier = Modifier,
    showLocationAndAlarmStep: Boolean = false,
    focusCoordinator: SettingsFocusCoordinator? = null,
    expandDeviceGuideSignal: Int = 0,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = BotanicalTheme.colors
    var refreshTick by remember { mutableIntStateOf(0) }
    var showDeviceGuide by remember { mutableStateOf(false) }

    LaunchedEffect(expandDeviceGuideSignal) {
        if (expandDeviceGuideSignal > 0) {
            showDeviceGuide = true
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val batteryExempt = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    val notificationsReady = remember(refreshTick) {
        val enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        enabled && granted
    }

    val backgroundLocationReady = remember(refreshTick, showLocationAndAlarmStep) {
        if (!showLocationAndAlarmStep) {
            true
        } else {
            val fine = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            val bg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                fine
            }
            fine && bg
        }
    }

    val exactAlarmReady = remember(refreshTick, showLocationAndAlarmStep) {
        if (!showLocationAndAlarmStep) {
            true
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.canScheduleExactAlarms() == true
        } else {
            true
        }
    }

    GlassCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.BatteryChargingFull,
                contentDescription = null,
                tint = colors.warmLamp,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = BackgroundKeepAliveCopy.CARD_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.accentSoft,
                    border = BorderStroke(1.dp, colors.accentBorder),
                ) {
                    Text(
                        text = if (showLocationAndAlarmStep) {
                            BackgroundKeepAliveCopy.ADAPTED_CHIP
                        } else {
                            BackgroundKeepAliveCopy.PURE_COMPANION_CHIP
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentPrimary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (showLocationAndAlarmStep) {
                BackgroundKeepAliveCopy.CARD_SUBTITLE
            } else {
                BackgroundKeepAliveCopy.PURE_COMPANION_SUBTITLE
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )

        Spacer(modifier = Modifier.height(12.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KeepAliveCheckRow(
                stepLabel = BackgroundKeepAliveCopy.STEP_BATTERY_TITLE,
                detail = if (batteryExempt) {
                    BackgroundKeepAliveCopy.STEP_BATTERY_OK
                } else {
                    BackgroundKeepAliveCopy.STEP_BATTERY_HINT
                },
                passed = batteryExempt,
                actionText = "去设置",
                onAction = {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        openAppDetailsSettings(context)
                    }
                },
                modifier = Modifier.settingAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_BATTERY, focusCoordinator),
            )

            KeepAliveCheckRow(
                stepLabel = BackgroundKeepAliveCopy.STEP_NOTIFY_TITLE,
                detail = if (notificationsReady) {
                    BackgroundKeepAliveCopy.STEP_NOTIFY_OK
                } else {
                    BackgroundKeepAliveCopy.STEP_NOTIFY_HINT
                },
                passed = notificationsReady,
                actionText = "去开启",
                onAction = {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        openAppDetailsSettings(context)
                    }
                },
                modifier = Modifier.settingAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_NOTIF, focusCoordinator),
            )

            if (showLocationAndAlarmStep) {
                KeepAliveCheckRow(
                    stepLabel = BackgroundKeepAliveCopy.STEP_LOCATION_ALARM_TITLE,
                    detail = when {
                        backgroundLocationReady && exactAlarmReady -> BackgroundKeepAliveCopy.STEP_LOCATION_ALARM_OK
                        !backgroundLocationReady -> BackgroundKeepAliveCopy.STEP_LOCATION_HINT
                        else -> BackgroundKeepAliveCopy.STEP_ALARM_HINT
                    },
                    passed = backgroundLocationReady && exactAlarmReady,
                    actionText = if (!exactAlarmReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "定时权限" else "去设置",
                    onAction = {
                        if (!exactAlarmReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            runCatching { context.startActivity(intent) }.onFailure {
                                openAppDetailsSettings(context)
                            }
                        } else {
                            openAppDetailsSettings(context)
                        }
                    },
                    modifier = Modifier.settingAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_LOC_ALARM, focusCoordinator),
                )
            }

            // Friendly collapsible per-brand keep-alive tips
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_OEM_GUIDE, focusCoordinator)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairlineRim, RoundedCornerShape(14.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showDeviceGuide = !showDeviceGuide }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhoneAndroid,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = UniversalDeviceKeepAliveTips.SECTION_TITLE,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "小米 / 华为 / OPPO / vivo / 三星等贴心设置指引",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Icon(
                        imageVector = if (showDeviceGuide) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showDeviceGuide) "收起" else "展开",
                        tint = colors.textSecondary,
                    )
                }

                AnimatedVisibility(visible = showDeviceGuide) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        UniversalDeviceKeepAliveTips.entries.forEach { tip ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.frostedCard)
                                    .border(1.dp, colors.hairlineRim, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = tip.brands,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentPrimary,
                                )
                                Text(
                                    text = tip.steps,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeepAliveCheckRow(
    stepLabel: String,
    detail: String,
    passed: Boolean,
    actionText: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (passed) Icons.Rounded.CheckCircle else Icons.Rounded.Schedule,
            contentDescription = if (passed) "已就绪" else "待设置",
            tint = if (passed) colors.success else colors.warmLamp,
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stepLabel,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        if (!passed) {
            OutlinedButton(
                onClick = onAction,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.accentBorder),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) {
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = colors.accentPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private fun openAppDetailsSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
    }
    runCatching { context.startActivity(intent) }
}
