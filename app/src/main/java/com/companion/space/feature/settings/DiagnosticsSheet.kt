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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.core.security.CrashReportStore
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Single row in the Server Capability Radar matrix displayed inside [DiagnosticsSheet].
 */
data class ServerCapabilityRadarItem(
    val id: String,
    val label: String,
    val isReady: Boolean,
    val detail: String,
    val blockerHint: String? = null,
)

/**
 * Pure JVM-testable capability matrix builder translating `/status` and [ServerCapabilities]
 * into 5 plain-Chinese status rows (merging obsolete built-in game probes into a single clean
 *「互动游戏扩展」row displaying active provider names and game counts).
 */
fun buildServerCapabilityRadar(
    gatewayStatus: GatewayStatusData?,
    serverCapabilities: ServerCapabilities,
    isPaired: Boolean,
): List<ServerCapabilityRadarItem> {
    val enabledGames: List<GameDescriptor> = (
        gatewayStatus?.games?.games.orEmpty()
            .ifEmpty { serverCapabilities.availableGames }
        ).filter { it.enabled && it.resolvedId.isNotBlank() }

    val rawProviders = buildSet {
        gatewayStatus?.games?.providers.orEmpty().forEach { p ->
            val clean = p.trim()
            if (clean.isNotEmpty()) add(clean)
        }
        serverCapabilities.gameProviders.forEach { p ->
            val clean = p.trim()
            if (clean.isNotEmpty()) add(clean)
        }
    }
    val providerDisplayNames = rawProviders.mapNotNull { raw ->
        val low = raw.lowercase()
        when {
            low.contains("game_companion") || low == "game:astrbot" || low == "astrbot" || low == "external_plugin" -> "星光游戏伴侣"
            low == "native_v2" || low == "builtin" -> "内置游戏引擎"
            else -> raw
        }
    }.distinct()

    val coreReady = isPaired && (gatewayStatus != null || serverCapabilities.statusProbed)
    val apiVer = gatewayStatus?.apiVersion?.trim().orEmpty()
    val coreDetail = when {
        coreReady && apiVer.isNotBlank() -> "协议 v$apiVer 已连接"
        coreReady -> "核心通道已连接"
        isPaired -> "已配对，等待电脑端响应"
        else -> "尚未配对电脑端"
    }
    val coreBlocker = if (!isPaired) "请先在「小屋连接」扫码或输入令牌完成配对" else null

    val wsReady = coreReady && (serverCapabilities.presenceSupported || gatewayStatus?.capabilities?.presence == true)
    val wsDetail = if (wsReady) "实时状态与通知通道已就绪" else "未启用实时推送，自动使用轻量轮询"

    val roomReady = gatewayStatus?.together?.ready == true || gatewayStatus?.capabilities?.room == true
    val roomDetail = if (roomReady) "一起看 / 语音 / 自习室通道就绪" else "电脑端暂未开启统一房间服务"
    val roomBlocker = if (!roomReady) {
        gatewayStatus?.together?.blockers?.firstOrNull { it.isNotBlank() }
            ?: gatewayStatus?.together?.reason?.takeIf { it.isNotBlank() }
    } else {
        null
    }

    val gamesReady = enabledGames.isNotEmpty() ||
        gatewayStatus?.games?.ready == true ||
        serverCapabilities.gamesAvailable
    val gamesDetail = when {
        enabledGames.isNotEmpty() && providerDisplayNames.isNotEmpty() -> {
            val providerLabel = providerDisplayNames.joinToString(" / ")
            "$providerLabel · 已就绪 ${enabledGames.size} 款房间游戏"
        }
        enabledGames.isNotEmpty() -> "已就绪 ${enabledGames.size} 款互动游戏"
        gamesReady -> "互动游戏扩展已就绪"
        else -> "未安装或未启用互动游戏扩展（可选）"
    }
    val gamesBlocker = if (!gamesReady) {
        gatewayStatus?.games?.blockers?.firstOrNull { it.isNotBlank() }
    } else {
        null
    }

    val mapReady = serverCapabilities.mapAvailable ||
        gatewayStatus?.map?.available == true ||
        gatewayStatus?.capabilities?.map == true
    val mapDetail = if (mapReady) "双城地图与室内空间已就绪" else "未启用地图扩展（当前纯净陪伴模式）"
    val mapBlocker = if (!mapReady) {
        gatewayStatus?.map?.reason?.takeIf { it.isNotBlank() }
    } else {
        null
    }

    return listOf(
        ServerCapabilityRadarItem(
            id = "core_v2",
            label = "核心陪伴 V2",
            isReady = coreReady,
            detail = coreDetail,
            blockerHint = coreBlocker,
        ),
        ServerCapabilityRadarItem(
            id = "realtime_ws",
            label = "实时推送通道",
            isReady = wsReady,
            detail = wsDetail,
        ),
        ServerCapabilityRadarItem(
            id = "room_proxy",
            label = "统一房间反代",
            isReady = roomReady,
            detail = roomDetail,
            blockerHint = roomBlocker,
        ),
        ServerCapabilityRadarItem(
            id = "interactive_games",
            label = "互动游戏扩展",
            isReady = gamesReady,
            detail = gamesDetail,
            blockerHint = gamesBlocker,
        ),
        ServerCapabilityRadarItem(
            id = "map_extension",
            label = "陪伴地图扩展",
            isReady = mapReady,
            detail = mapDetail,
            blockerHint = mapBlocker,
        ),
    )
}

@Composable
fun DiagnosticsSheet(
    items: List<DiagnosticCheckItem>,
    isRunning: Boolean,
    onRunAgain: () -> Unit,
    onBuildSanitizedReport: () -> String,
    onRepairAction: (DiagnosticActionType) -> Unit = {},
    onOpenNotificationLab: (() -> Unit)? = null,
    isPureCompanionMode: Boolean = true,
    gatewayStatus: GatewayStatusData? = null,
    serverCapabilities: ServerCapabilities = ServerCapabilities(),
    isPaired: Boolean = false,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<String?>(null) }
    var copyPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var lastCrashReport by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(context) {
        lastCrashReport = withContext(Dispatchers.IO) { CrashReportStore.readLastCrashReport(context) }
    }
    copyPreview?.let { (title, content) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { copyPreview = null },
            title = { Text("复制" + title) },
            text = { Text(content, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    val copied = runCatching {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(title, content))
                    }.isSuccess
                    feedback = if (copied) "已复制$title" else "复制失败，请重试"
                    copyPreview = null
                }) { Text("确认复制") }
            },
            dismissButton = { TextButton(onClick = { copyPreview = null }) { Text("取消") } },
        )
    }
    val radarItems = remember(gatewayStatus, serverCapabilities, isPaired) {
        buildServerCapabilityRadar(
            gatewayStatus = gatewayStatus,
            serverCapabilities = serverCapabilities,
            isPaired = isPaired,
        )
    }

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

            ServerCapabilityRadarCard(items = radarItems)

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

            feedback?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.success,
                )
            }

            // Local sanitized crash log card (only shown when a previous uncaught crash was recorded)
            lastCrashReport?.let { crashText ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.coralAlertSoft)
                        .border(1.dp, colors.coralAlertBorder, MaterialTheme.shapes.medium)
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
                                scope.launch {
                                    val removed = withContext(Dispatchers.IO) {
                                        CrashReportStore.clearLastCrashReport(context, crashText)
                                    }
                                    if (removed) lastCrashReport = null
                                    feedback = if (removed) "已清除本机异常摘要" else "异常记录未清除，请重新打开后重试"
                                }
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
                            copyPreview = "异常摘要" to crashText
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("预览并复制异常摘要", maxLines = 1, softWrap = false)
                    }
                }
            }

            if (onOpenNotificationLab != null) {
                OutlinedButton(
                    onClick = onOpenNotificationLab,
                    shape = MaterialTheme.shapes.small,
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
                    shape = MaterialTheme.shapes.small,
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
                        copyPreview = "诊断报告" to onBuildSanitizedReport()
                    },
                    enabled = items.isNotEmpty() && !isRunning,
                    shape = MaterialTheme.shapes.small,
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
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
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
                    shape = CircleShape,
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
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(colors.frostedCard)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.extraSmall)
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
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, colors.accentBorder),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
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

@Composable
private fun ServerCapabilityRadarCard(
    items: List<ServerCapabilityRadarItem>,
) {
    val colors = BotanicalTheme.colors
    val readyCount = items.count { it.isReady }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.accentBorder, MaterialTheme.shapes.medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "服务端能力雷达",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Surface(
                shape = CircleShape,
                color = colors.accentSoft,
                border = BorderStroke(1.dp, colors.accentBorder),
            ) {
                Text(
                    text = "$readyCount / ${items.size} 已就绪",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }

        items.forEach { radarItem ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.frostedCard)
                    .border(
                        width = 1.dp,
                        color = if (radarItem.isReady) colors.accentBorder else colors.hairlineRim,
                        shape = MaterialTheme.shapes.small,
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (radarItem.isReady) colors.success else colors.textTertiary),
                    )
                    Text(
                        text = radarItem.label,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (radarItem.isReady) "已就绪" else "未启用",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (radarItem.isReady) colors.success else colors.textTertiary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Text(
                    text = radarItem.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                radarItem.blockerHint?.takeIf { it.isNotBlank() }?.let { blocker ->
                    Text(
                        text = "提示：$blocker",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.warmLamp,
                    )
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
