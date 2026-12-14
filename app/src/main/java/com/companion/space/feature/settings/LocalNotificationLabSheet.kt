package com.companion.space.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.signals.LocalNotificationLabBuffer
import com.companion.space.core.signals.NotificationLabEntry
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.shape.CircleShape

/**
 * 「本地通知实验室 (Local Notification Lab)」:
 * - Pure in-memory 20-item RingBuffer (zero disk writes, clears immediately on close!).
 * - Displays matched Tier (T1 A16 / T2 HyperOS JSON / T2 vivo SuperX / T3 Extras), detected
 *   `extras` keys, exact outbound JSON preview under user's selected [LifeSignalDetailLevel],
 *   throttle decision, 1-tap offline simulator cards, and 1-tap copy of schema-only report!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalNotificationLabSheet(
    detailLevel: LifeSignalDetailLevel,
    onRunSimulation: (LocalNotificationLabBuffer.SimulatorSample, LifeSignalDetailLevel) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val entries by LocalNotificationLabBuffer.entries.collectAsStateWithLifecycle()
    var copiedReportNotice by remember { mutableStateOf(false) }
    var copyFailed by remember { mutableStateOf(false) }

    var preview by remember { mutableStateOf(detailLevel) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> LocalNotificationLabBuffer.setLabActive(true)
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> LocalNotificationLabBuffer.setLabActive(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            LocalNotificationLabBuffer.setLabActive(false)
        }
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Science,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                    Column {
                        Text(
                            text = "本地通知实验室",
                            style = MaterialTheme.typography.headlineSmall,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "仅本机内存缓存 ${entries.size}/${LocalNotificationLabBuffer.MAX_CAPACITY} 条 · 关闭即清空零落盘",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            // Live 4-Level Detail Switcher
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "仅用于模拟预览，不改变真实通知的共享档位",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LifeSignalDetailLevel.entries.forEach { level ->
                        val selected = level == preview
                        Surface(
                            onClick = { preview = level },
                            shape = CircleShape,
                            color = if (selected) colors.accentPrimary else colors.frostedCard,
                            border = BorderStroke(
                                1.dp,
                                if (selected) colors.accentPrimary else colors.hairlineRim,
                            ),
                        ) {
                            Text(
                                text = level.shortTitle,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) colors.accentOnPrimary else colors.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Text(
                    text = preview.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            // 1-Tap Offline Simulator Bar
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "一键离线模拟卡片（纯本机测试，不联网发送）",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LocalNotificationLabBuffer.OFFLINE_SIMULATOR_SAMPLES.forEach { sample ->
                        OutlinedButton(
                            onClick = {
                                copiedReportNotice = false
                                onRunSimulation(sample, preview)
                            },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = sample.chipLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            if (copyFailed) Text("复制失败，请重试", color = colors.coralAlert)
            if (copiedReportNotice) {
                Text(
                    text = "已复制结构报告，包含识别规则、字段数和文本长度",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.success,
                )
            }

            // Entries List
            if (entries.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "等待真实通知或点击上方模拟卡片",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "保持本窗口打开时，所有已勾选应用的新通知都会在此实时展示识别层级、字段键名、同步内容预览与节流结果。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            } else {
                entries.forEach { entry ->
                    LabEntryCard(entry = entry)
                }
            }

            // Footer Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        val report = LocalNotificationLabBuffer.buildSchemaOnlyDiagnosticReport(entries)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        copiedReportNotice = runCatching {
                            checkNotNull(cm).setPrimaryClip(ClipData.newPlainText("companion_notif_lab_schema", report))
                        }.isSuccess
                        copyFailed = !copiedReportNotice
                    },
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "复制脱敏结构报告",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                OutlinedButton(
                    onClick = {
                        LocalNotificationLabBuffer.clear()
                        copiedReportNotice = false
                    },
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("清空", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabEntryCard(entry: NotificationLabEntry) {
    val colors = BotanicalTheme.colors
    val timeText = remember(entry.capturedAtMs) {
        runCatching {
            Instant.ofEpochMilli(entry.capturedAtMs)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        }.getOrDefault("--:--:--")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Row 1: App + Tier + Timestamp
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (entry.isSimulated) "${entry.appLabel}（离线模拟）" else entry.appLabel,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = "${entry.packageName} · $timeText",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }
            Surface(
                shape = CircleShape,
                color = colors.accentSoft,
                border = BorderStroke(1.dp, colors.accentBorder),
            ) {
                Text(
                    text = entry.tier.badgeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        if (entry.hasCustomRemoteViewsFallback) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(colors.warmLampSoft)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = colors.warmLamp,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "该实时进度条使用了自定义视图，已安全走里程碑通知兜底（零反射）",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
        }

        // Detected Extras Keys
        if (entry.detectedExtrasKeys.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                entry.detectedExtrasKeys.take(10).forEach { key ->
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = colors.frostedCard,
                        border = BorderStroke(1.dp, colors.hairlineRim),
                    ) {
                        Text(
                            text = key,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        // Outbound JSON Preview under selected Detail Level
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .background(colors.frostedCard)
                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "当前档位（${entry.detailLevelWire}）拟发送内容预览",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textSecondary,
            )
            Text(
                text = entry.projectedJsonPreview,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.textPrimary,
            )
        }

        // Throttle Decision Pill
        val emitted = entry.throttleOutcome.shouldEmit
        Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = if (emitted) colors.accentSoft else colors.warmLampSoft,
            border = BorderStroke(1.dp, if (emitted) colors.accentBorder else colors.warmLampBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = entry.throttleOutcome.reasonZh,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (emitted) colors.success else colors.textSecondary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
