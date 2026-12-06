package com.companion.space.feature.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import com.companion.space.core.health.HealthPermissionIntentHelper
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.StepsSource
import com.companion.space.core.model.SystemPermissionSnapshot
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure helper formatting crisp user-facing primary/secondary copy for the Home Health card
 * across all 7 [HealthSyncState] values — guaranteeing ZERO dead `"步数待同步"` states!
 */
object HealthCardCopy {

    fun formatPrimaryLine(
        enabled: Boolean,
        summary: HealthSummarySnapshot,
    ): String {
        if (!enabled) return "默认关闭"
        if (summary.todaySteps != null) {
            val formatted = NumberFormat.getIntegerInstance(Locale.US).format(summary.todaySteps)
            return "$formatted 步"
        }
        return when (summary.syncState) {
            HealthSyncState.SYNCING -> "正在同步步数…"
            HealthSyncState.NEEDS_PERMISSION -> "需要计步或健康权限"
            HealthSyncState.NO_METRICS_SELECTED -> "请勾选同步指标"
            HealthSyncState.NO_WRITER_DATA -> "今日暂无写入记录"
            HealthSyncState.UNSUPPORTED_HARDWARE -> "无内置计步传感器"
            HealthSyncState.ERROR -> "同步受阻 · 点此重试"
            HealthSyncState.READY -> {
                summary.lastNightSleepHours?.let { String.format(Locale.US, "昨晚睡 %.1f 小时", it) }
                    ?: summary.restingHeartRateBpm?.let { "心率 $it 次/分" }
                    ?: "健康摘要已同步"
            }
            HealthSyncState.DISABLED -> "点此查看与同步"
        }
    }

    fun formatSecondaryLine(
        enabled: Boolean,
        summary: HealthSummarySnapshot,
    ): String {
        if (!enabled) return "点此了解并按需开启"
        val extras = buildList {
            if (summary.stepsSource != StepsSource.NONE && summary.todaySteps != null) {
                add(summary.stepsSource.displayLabel)
            }
            summary.lastNightSleepHours?.let { add(String.format(Locale.US, "睡 %.1fh", it)) }
            summary.restingHeartRateBpm?.let { add("$it 次/分") }
        }
        if (extras.isNotEmpty()) {
            return extras.joinToString(" · ")
        }
        return when (summary.syncState) {
            HealthSyncState.NEEDS_PERMISSION -> "点此一键授权"
            HealthSyncState.NO_WRITER_DATA -> "点此开启本机计步或重试"
            HealthSyncState.NO_METRICS_SELECTED -> "点此启用今日步数"
            HealthSyncState.UNSUPPORTED_HARDWARE -> "点此查看兼容说明"
            HealthSyncState.SYNCING -> "正在读取传感器与健康连接"
            HealthSyncState.ERROR -> "点此查看详情与重试"
            else -> "点此打开健康作息面板"
        }
    }
}

/**
 * Complete Health Connect read permissions requested by [HealthQuickSheet],
 * including `READ_EXERCISE` (`ExerciseSessionRecord`) fixed in P2 #14.
 */
object HealthQuickSheetPermissions {
    val REQUIRED_PERMISSIONS: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(BloodPressureRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
    )
}

@Composable
fun HealthQuickSheet(
    settings: PrivacySettings,
    summary: HealthSummarySnapshot,
    permissions: SystemPermissionSnapshot,
    isHealthConnectAvailable: Boolean,
    isSyncing: Boolean,
    onEnableHealthQuick: () -> Unit,
    onSyncNow: () -> Unit,
    onActivityRecognitionResult: (Boolean) -> Unit,
    onHealthConnectResult: (Set<String>) -> Unit,
    onPermissionHint: (String) -> Unit,
    onOpenFullSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val healthPermissions = remember { HealthQuickSheetPermissions.REQUIRED_PERMISSIONS }
    val healthPermissionLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        onHealthConnectResult(granted)
    }
    val activityRecognitionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onActivityRecognitionResult(granted)
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(colors.coralAlertSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = colors.coralAlert,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "健康作息摘要",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "融合本机硬件计步与系统健康连接，透明可控",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            // Primary Steps + Source Badge Hero Tile
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairlineRim, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.DirectionsWalk,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "今日步数",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textSecondary,
                        )
                    }
                    if (settings.healthConnectEnabled && summary.stepsSource != StepsSource.NONE) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Text(
                                text = summary.stepsSource.displayLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                Text(
                    text = HealthCardCopy.formatPrimaryLine(settings.healthConnectEnabled, summary),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                )

                val detailCopy = summary.statusDetail.ifBlank {
                    HealthCardCopy.formatSecondaryLine(settings.healthConnectEnabled, summary)
                }
                val syncTimeSuffix = if (summary.syncedAtMs > 0L && settings.healthConnectEnabled) {
                    " · ${timeFmt.format(Date(summary.syncedAtMs))} 更新"
                } else {
                    ""
                }
                Text(
                    text = "$detailCopy$syncTimeSuffix",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            // Secondary 3-column metrics strip (Sleep / Heart Rate / Blood Pressure)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HealthMetricPill(
                    icon = Icons.Rounded.Bedtime,
                    label = "昨晚睡眠",
                    value = summary.lastNightSleepHours?.let { String.format(Locale.US, "%.1f h", it) } ?: "--",
                    modifier = Modifier.weight(1f),
                )
                HealthMetricPill(
                    icon = Icons.Rounded.MonitorHeart,
                    label = "静息心率",
                    value = summary.restingHeartRateBpm?.let { "$it bpm" } ?: "--",
                    modifier = Modifier.weight(1f),
                )
                HealthMetricPill(
                    icon = Icons.Rounded.Favorite,
                    label = "最近血压",
                    value = if (summary.systolicMmHg != null && summary.diastolicMmHg != null) {
                        "${summary.systolicMmHg}/${summary.diastolicMmHg}"
                    } else {
                        "--"
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // Recent Exercise strip when available (aligned with P2 #14 READ_EXERCISE)
            if (!summary.latestExerciseType.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.accentSoft)
                        .border(1.dp, colors.accentBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FitnessCenter,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    val exerciseTitle = summary.latestExerciseTitle?.takeIf { it.isNotBlank() }
                        ?: summary.latestExerciseType
                    val durationPart = summary.latestExerciseMinutes?.takeIf { it > 0 }?.let { " · ${it} 分钟" }.orEmpty()
                    Text(
                        text = "最近运动：$exerciseTitle$durationPart",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Actionable 1-tap CTAs
            if (!settings.healthConnectEnabled) {
                Button(
                    onClick = {
                        onEnableHealthQuick()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            permissions.hasStepCounterSensor &&
                            !permissions.hasActivityRecognitionPermission
                        ) {
                            runCatching {
                                activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(
                        text = "开启健康作息守护（默认同步今日步数）",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                val needActivityPerm = permissions.hasStepCounterSensor && !permissions.hasActivityRecognitionPermission
                val needHealthConnectPerm = isHealthConnectAvailable && !permissions.hasHealthConnectPermission

                if (needActivityPerm || needHealthConnectPerm) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (needActivityPerm) {
                            OutlinedButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        runCatching {
                                            activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                                        }
                                    } else {
                                        onActivityRecognitionResult(true)
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, colors.accentBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.DirectionsWalk, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("授权本机计步", maxLines = 1, softWrap = false)
                            }
                        }
                        if (needHealthConnectPerm) {
                            OutlinedButton(
                                onClick = {
                                    HealthPermissionIntentHelper.launchPermissionsOrFallback(
                                        context = context,
                                        permissions = healthPermissions,
                                        launcher = healthPermissionLauncher,
                                        onFallbackFeedback = onPermissionHint,
                                    )
                                },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, colors.accentBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp),
                            ) {
                                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("授权健康连接", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                Button(
                    onClick = onSyncNow,
                    enabled = !isSyncing,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            color = colors.accentOnPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isSyncing) "正在同步…" else "立即同步健康数据",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            HorizontalDivider(color = colors.hairlineRim)

            TextButton(
                onClick = {
                    onDismiss()
                    onOpenFullSettings()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "前往完整健康与隐私设置",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accentPrimary,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun HealthMetricPill(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accentPrimary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            softWrap = false,
        )
    }
}
