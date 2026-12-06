package com.companion.space.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.DiagnosticActionType
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiagnosticStatus
import com.companion.space.core.security.CrashReportStore
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme

@Composable
fun DiagnosticsSheet(
    items: List<DiagnosticCheckItem>,
    isRunning: Boolean,
    onRunAgain: () -> Unit,
    onBuildSanitizedReport: () -> String,
    onRepairAction: (DiagnosticActionType) -> Unit = {},
    onOpenNotificationLab: (() -> Unit)? = null,
    isPureCompanionMode: Boolean = true,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var copiedNotice by remember { mutableStateOf(false) }
    var lastCrashReport by remember { mutableStateOf(CrashReportStore.readLastCrashReport(context)) }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "连接诊断",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (isPureCompanionMode) {
                            "检测网络安全、电脑端小屋连接与实时状态同步（纯陪伴模式）"
                        } else {
                            "检测网络安全、电脑端小屋连接、位置同步与实时推送状态"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            if (isRunning && items.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = colors.accentPrimary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("正在逐项检查…", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                items.forEach { item ->
                    DiagnosticItemRow(
                        item = item,
                        onRepairAction = onRepairAction,
                    )
                }
            }

            if (copiedNotice) {
                Text(
                    text = "已复制诊断报告到剪贴板（所有密钥与精确坐标已自动隐藏）",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.success,
                )
            }

            // Local sanitized crash log card (only shown when a previous uncaught crash was recorded)
            lastCrashReport?.let { crashText ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.coralAlertSoft)
                        .border(1.dp, colors.coralAlertBorder, RoundedCornerShape(16.dp))
                        .padding(14.dp),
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
                                imageVector = Icons.Rounded.BugReport,
                                contentDescription = null,
                                tint = colors.coralAlert,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "最近一次本地异常记录（已脱敏）",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                        }
                        IconButton(
                            onClick = {
                                CrashReportStore.clearLastCrashReport(context)
                                lastCrashReport = null
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "清除异常记录",
                                tint = colors.coralAlert,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        text = crashText.lines().take(6).joinToString("\n"),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("陪伴空间异常记录", crashText))
                            copiedNotice = true
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制完整异常记录", maxLines = 1, softWrap = false)
                    }
                }
            }

            if (onOpenNotificationLab != null) {
                OutlinedButton(
                    onClick = onOpenNotificationLab,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.accentBorder),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Science, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "打开本地通知实验室（实测通知提取与同步预览）",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onRunAgain,
                    enabled = !isRunning,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.accentBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isRunning) "检查中…" else "重新检测",
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                Button(
                    onClick = {
                        val report = onBuildSanitizedReport()
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("陪伴空间诊断报告", report))
                        copiedNotice = true
                    },
                    enabled = items.isNotEmpty() && !isRunning,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("复制报告", maxLines = 1, softWrap = false)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun DiagnosticItemRow(
    item: DiagnosticCheckItem,
    onRepairAction: (DiagnosticActionType) -> Unit = {},
) {
    val colors = BotanicalTheme.colors
    val (tint, bg, icon, pillLabel) = when (item.status) {
        DiagnosticStatus.PASS -> Quad(colors.success, colors.accentSoft, Icons.Rounded.CheckCircle, "正常")
        DiagnosticStatus.WARN -> Quad(colors.warmLamp, colors.warmLampSoft, Icons.Rounded.WarningAmber, "注意")
        DiagnosticStatus.FAIL -> Quad(colors.coralAlert, colors.coralAlertSoft, Icons.Rounded.ErrorOutline, "异常")
        DiagnosticStatus.SKIPPED -> Quad(colors.textTertiary, colors.surface, Icons.Rounded.RemoveCircleOutline, "已跳过")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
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
                    imageVector = icon,
                    contentDescription = pillLabel,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item.latencyMs?.let { ms ->
                    Text(
                        text = "${ms}ms",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = bg,
                    border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = pillLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = tint,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }

        Text(
            text = item.detail,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )

        if (item.actionHint.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.frostedCard)
                    .border(1.dp, colors.hairlineRim, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "建议：${item.actionHint}",
                    style = MaterialTheme.typography.labelMedium,
                    color = tint,
                )
            }
        }

        val repairType = item.actionType
        if (repairType != null && item.status != DiagnosticStatus.PASS) {
            OutlinedButton(
                onClick = { onRepairAction(repairType) },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.accentBorder),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp),
            ) {
                Text(
                    text = item.actionLabel.ifBlank { "一键修复" },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
