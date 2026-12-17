package com.companion.space.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.DirectionsTransit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import com.companion.space.core.model.GatewayResult
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.model.TripPlan
import com.companion.space.core.travel.TravelMode
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompactCircleIconButton
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.shape.CircleShape

/**
 * Pure formatting helpers for travel & flight companion badges and status copy.
 */
object TravelCardCopy {

    fun formatCompactEntryPill(travel: TravelLiveSnapshot): String {
        val plan = travel.activePlan?.takeIf { it.status.lowercase() !in setOf("completed", "cancelled") }
        return when {
            travel.phase == "in_flight" -> {
                val flight = plan?.flightNo?.takeIf { it.isNotBlank() }
                if (flight != null) "$flight 飞行中" else "飞行护航中"
            }
            travel.phase == "airport" -> "机场候机中"
            plan != null && plan.flightNo.isNotBlank() -> {
                if (plan.destCity.isNotBlank()) "${plan.flightNo} · ${plan.destCity}" else plan.flightNo
            }
            plan != null && plan.destCity.isNotBlank() -> "${TravelMode.fromWire(plan.mode).label} · ${plan.destCity}"
            travel.phase in setOf("departed", "commuting") -> "${TravelMode.fromWire(travel.mode).label}途中"
            else -> "出行计划"
        }
    }

    fun formatPhaseHeadline(travel: TravelLiveSnapshot): String = when (travel.phase) {
        "in_flight" -> "航班飞行护航中"
        "airport" -> "已抵达机场区域"
        "commuting", "departed" -> "${TravelMode.fromWire(travel.mode).label}行程中"
        "arrived" -> "刚刚抵达目的地"
        else -> {
            val plan = travel.activePlan?.takeIf { it.status.lowercase() !in setOf("completed", "cancelled") }
            if (plan != null) {
                plan.title.ifBlank { "${TravelMode.fromWire(plan.mode).label}计划已就绪" }
            } else {
                "当前处于常态待机"
            }
        }
    }

    fun formatPhaseSubtitle(travel: TravelLiveSnapshot): String {
        val parts = buildList {
            if (travel.distanceKm >= 0.3) {
                add(String.format(Locale.US, "本次 %.1f km", travel.distanceKm))
            }
            if (travel.durationMin > 0) {
                add("${travel.durationMin} 分钟")
            }
            if (travel.airplaneModeOn) {
                add("飞行模式已开启")
            }
            if (travel.barometerAvailable && travel.baroHpa != null) {
                add(String.format(Locale.US, "气压 %.1f hPa", travel.baroHpa))
            }
            if (travel.pendingQueueCount > 0) {
                add("离线队列 ${travel.pendingQueueCount} 条待同步")
            }
        }
        return if (parts.isNotEmpty()) {
            parts.joinToString(" · ")
        } else {
            "旅途节奏：${travel.reactionMode.title}"
        }
    }

    fun formatPlanStatusLabel(status: String): String = when (status.lowercase()) {
        "boarding" -> "候机登机"
        "in_transit" -> "行程中"
        "landed" -> "已落地"
        "completed" -> "已完成"
        "cancelled" -> "已取消"
        else -> "计划中"
    }

    fun iconForMode(modeWire: String): ImageVector = when (TravelMode.fromWire(modeWire)) {
        TravelMode.WALK -> Icons.AutoMirrored.Rounded.DirectionsWalk
        TravelMode.BIKE -> Icons.AutoMirrored.Rounded.DirectionsBike
        TravelMode.TRANSIT -> Icons.Rounded.DirectionsTransit
        TravelMode.CAR -> Icons.Rounded.DirectionsCar
        TravelMode.RAIL -> Icons.Rounded.Train
        TravelMode.FLIGHT -> Icons.Rounded.FlightTakeoff
        TravelMode.UNKNOWN -> Icons.Rounded.FlightTakeoff
    }

    fun availableModeWires(): List<String> = TRAVEL_MODE_CHOICES.map { it.wire }
}

private data class TravelModeChoice(
    val wire: String,
    val label: String,
    val icon: ImageVector,
    val defaultDurationMin: Int,
)

private val TRAVEL_MODE_CHOICES = listOf(
    TravelModeChoice("walk", "步行", Icons.AutoMirrored.Rounded.DirectionsWalk, 30),
    TravelModeChoice("bike", "骑行", Icons.AutoMirrored.Rounded.DirectionsBike, 25),
    TravelModeChoice("transit", "公交地铁", Icons.Rounded.DirectionsTransit, 45),
    TravelModeChoice("car", "驾车打车", Icons.Rounded.DirectionsCar, 40),
    TravelModeChoice("rail", "高铁火车", Icons.Rounded.Train, 120),
    TravelModeChoice("flight", "航班", Icons.Rounded.FlightTakeoff, 150),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TravelPlanSheet(
    roleName: String,
    travelState: TravelLiveSnapshot,
    defaultOriginCity: String,
    onEditPlan: suspend (TripPlan?, String) -> GatewayResult<Boolean>,
    onResolveConflict: suspend (String, Boolean) -> GatewayResult<Boolean>,
    onSelectReactionMode: (TravelReactionMode) -> Unit,
    onReplayPendingQueue: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val scope = rememberCoroutineScope()
    val version = rememberSaveable { travelState.planVersion }
    val existingPlan = remember { travelState.activePlan }?.takeIf {
        it.status.lowercase() !in setOf("completed", "cancelled")
    }

    var selectedMode by rememberSaveable {
        mutableStateOf(existingPlan?.mode?.takeIf { it.isNotBlank() } ?: "flight")
    }
    var destCity by rememberSaveable {
        mutableStateOf(existingPlan?.destCity.orEmpty())
    }
    var originCity by rememberSaveable {
        mutableStateOf(existingPlan?.originCity?.ifBlank { defaultOriginCity } ?: defaultOriginCity)
    }
    var flightNo by rememberSaveable {
        mutableStateOf(existingPlan?.flightNo.orEmpty())
    }
    var departureOffsetMin by rememberSaveable { mutableIntStateOf(if (existingPlan != null) -1 else 0) }
    var changedDuration by rememberSaveable { mutableStateOf(false) }
    var durationMin by rememberSaveable {
        val defaultMin = TRAVEL_MODE_CHOICES.firstOrNull { it.wire == selectedMode }?.defaultDurationMin ?: 120
        val existingDur = if (existingPlan?.departureAt != null && existingPlan.etaAt != null && existingPlan.etaAt > existingPlan.departureAt) {
            ((existingPlan.etaAt - existingPlan.departureAt) / 60.0).toInt().coerceIn(15, 720)
        } else {
            defaultMin
        }
        mutableIntStateOf(existingDur)
    }
    var validationError by remember { mutableStateOf<String?>(null) }
    // Collapse the manual form by default; show auto-detected read-only card first.
    var manualEditorExpanded by rememberSaveable { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    fun submit(action: suspend () -> GatewayResult<Boolean>) {
        if (writing) return
        writing = true
        scope.launch {
            try {
                when (val result = action()) {
                    is GatewayResult.Success -> onDismiss()
                    is GatewayResult.Error -> validationError = result.message
                }
            } catch (_: java.io.IOException) {
                validationError = "暂时无法保存，输入内容已保留。"
            } finally {
                writing = false
            }
        }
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
            // Header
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
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.accentSoft)
                            .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = TravelCardCopy.iconForMode(selectedMode),
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "出行与旅途陪伴",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "让${roleName}自然感知通勤与航程，断网暂存、落地报平安",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                CompactCircleIconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Live travel telemetry summary strip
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
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = if (travelState.airplaneModeOn) {
                                Icons.Rounded.AirplanemodeActive
                            } else {
                                Icons.Rounded.Speed
                            },
                            contentDescription = null,
                            tint = if (travelState.isActivelyTraveling) colors.accentPrimary else colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = TravelCardCopy.formatPhaseHeadline(travelState),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (travelState.pendingQueueCount > 0) {
                        CompactActionPill(
                            text = "同步 ${travelState.pendingQueueCount} 条",
                            leadingIcon = Icons.Rounded.Sync,
                            onClick = onReplayPendingQueue,
                        )
                    }
                }
                Text(
                    text = TravelCardCopy.formatPhaseSubtitle(travelState),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            // Active Trip Plan summary card (if set)
            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.coralAlert,
                )
            }
            if (travelState.planSyncMessage.isNotBlank()) {
                Text(travelState.planSyncMessage, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
            travelState.planConflict?.let { conflict ->
                val remote = conflict.plan
                val summary = remote?.title?.ifBlank { remote.destCity } ?: "已清空"
                Text("小屋行程 · $summary", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactActionPill(
                        text = "采用小屋计划",
                        onClick = { submit { onResolveConflict(travelState.planVersion, false) } },
                    )
                    if (travelState.activePlan != null) {
                        CompactActionPill(
                            text = "用本机计划替换",
                            onClick = { submit { onResolveConflict(travelState.planVersion, true) } },
                        )
                    }
                }
            }
            if (existingPlan != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.accentSoft)
                        .border(1.dp, colors.accentBorder, MaterialTheme.shapes.medium)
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
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = TravelCardCopy.iconForMode(existingPlan.mode),
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = existingPlan.title.ifBlank {
                                    "${TravelMode.fromWire(existingPlan.mode).label} · ${existingPlan.destCity}"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        CompactActionPill(
                            text = "清除计划",
                            leadingIcon = Icons.Rounded.DeleteOutline,
                            onClick = { submit { onEditPlan(null, version) } },
                            containerColor = colors.frostedCard,
                            borderColor = colors.coralAlertBorder,
                            contentColor = colors.coralAlert,
                        )
                    }
                    val routeLine = listOfNotNull(
                        existingPlan.originCity.takeIf { it.isNotBlank() },
                        existingPlan.destCity.takeIf { it.isNotBlank() },
                    ).joinToString(" → ")
                    val timeLine = if (existingPlan.departureAt != null && existingPlan.etaAt != null) {
                        val depStr = timeFormatter.format(Date((existingPlan.departureAt * 1000.0).toLong()))
                        val etaStr = timeFormatter.format(Date((existingPlan.etaAt * 1000.0).toLong()))
                        "$depStr 出发 · 预计 $etaStr 抵达"
                    } else {
                        TravelCardCopy.formatPlanStatusLabel(existingPlan.status)
                    }
                    val extraAutoDetails = listOfNotNull(
                        existingPlan.gatePlatform.takeIf { it.isNotBlank() }?.let { "检票/登机：$it" },
                        existingPlan.carriageSeat.takeIf { it.isNotBlank() }?.let { "座位：$it" },
                        existingPlan.delayMinutes?.takeIf { it > 0 }?.let { "预计晚点 ${it} 分钟" },
                    )
                    val meta = listOfNotNull(
                        existingPlan.flightNo.takeIf { it.isNotBlank() },
                        routeLine.takeIf { it.isNotBlank() },
                        timeLine,
                    ).joinToString(" · ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    if (extraAutoDetails.isNotEmpty() || existingPlan.source.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (existingPlan.source.isNotBlank() && existingPlan.source != "manual") {
                                Surface(
                                    shape = CircleShape,
                                    color = colors.frostedCard,
                                    border = BorderStroke(1.dp, colors.accentBorder),
                                ) {
                                    Text(
                                        text = "自动识别",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.accentPrimary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            if (extraAutoDetails.isNotEmpty()) {
                                Text(
                                    text = extraAutoDetails.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            } else {
                // Calm read-only hint explaining zero-form auto detection
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "当前暂无进行中的行程",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "开启票务通知后，12306、航旅纵横与航班提醒会自动识别成只读行程卡，平时无需手动填表。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            // Section 1 (Collapsible): Manual Supplement / Fine-Tune Form
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.extraSmall)
                        .clickable { manualEditorExpanded = !manualEditorExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EditNote,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = if (existingPlan != null) "手动补充 / 微调当前行程" else "手动补充 / 微调行程",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                    }
                    Icon(
                        imageVector = if (manualEditorExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (manualEditorExpanded) "收起表单" else "展开手动补充表单",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                AnimatedVisibility(visible = manualEditorExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TRAVEL_MODE_CHOICES.forEach { choice ->
                        val isSelected = selectedMode == choice.wire
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isSelected) colors.accentPrimary else colors.surfaceElevated)
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) colors.accentPrimary else colors.hairlineRim,
                                    shape = CircleShape,
                                )
                                .clickable {
                                    if (selectedMode != choice.wire) {
                                        selectedMode = choice.wire
                                        flightNo = ""
                                        if (existingPlan == null && !changedDuration) durationMin = choice.defaultDurationMin
                                    }
                                    validationError = null
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = choice.icon,
                                contentDescription = null,
                                tint = if (isSelected) colors.accentOnPrimary else colors.textSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = choice.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (isSelected) colors.accentOnPrimary else colors.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = destCity,
                    onValueChange = {
                        destCity = it
                        validationError = null
                    },
                    label = { Text("目的地 / 城市（如：海港城 / 国际机场 / 工作室）") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = originCity,
                        onValueChange = { originCity = it },
                        label = { Text("出发地（可选）") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedMode == "flight" || selectedMode == "rail") {
                        OutlinedTextField(
                            value = flightNo,
                            onValueChange = {
                                flightNo = it
                                validationError = null
                            },
                            label = { Text(if (selectedMode == "flight") "航班号（如 CA1234）" else "车次（如 G102）") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // 1-tap Departure & Duration presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (departureOffsetMin < 0) "保留原出发时间 · 可重新选择" else "出发时间与预计耗时",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(0 to "立即出发", 30 to "30分后", 60 to "1小时后", 120 to "2小时后").forEach { (offset, label) ->
                            val active = departureOffsetMin == offset
                            CompactActionPill(
                                text = label,
                                onClick = { departureOffsetMin = offset },
                                containerColor = if (active) colors.accentSoft else colors.surfaceElevated,
                                borderColor = if (active) colors.accentPrimary else colors.hairlineRim,
                                contentColor = if (active) colors.accentPrimary else colors.textSecondary,
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(30 to "约30分", 60 to "约1小时", 120 to "约2小时", 180 to "约3小时").forEach { (mins, label) ->
                            val active = durationMin == mins
                            CompactActionPill(
                                text = label,
                                onClick = {
                                    durationMin = mins
                                    changedDuration = true
                                },
                                containerColor = if (active) colors.warmLampSoft else colors.surfaceElevated,
                                borderColor = if (active) colors.warmLampBorder else colors.hairlineRim,
                                contentColor = if (active) colors.warmLamp else colors.textSecondary,
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        val cleanDest = destCity.trim()
                        val cleanFlight = if (selectedMode == "flight" || selectedMode == "rail") {
                            flightNo.trim().uppercase()
                        } else ""
                        if (cleanDest.isBlank() && cleanFlight.isBlank()) {
                            validationError = "请填写目的地或航班号 / 车次"
                            return@Button
                        }
                        val draft = buildTripPlanDraft(
                            existingPlan, selectedMode, cleanFlight, originCity.trim(), cleanDest,
                            departureOffsetMin, durationMin, changedDuration, System.currentTimeMillis() / 1000.0,
                        )
                        if (changedDuration && draft.departureAt == null) {
                            validationError = "请先选择出发时间"
                            return@Button
                        }
                        submit { onEditPlan(draft, version) }
                    },
                    enabled = !writing && travelState.planConflict == null,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (existingPlan != null) "更新出行计划" else "保存出行计划",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                    }
                }
            }

            HorizontalDivider(color = colors.hairlineRim)

            // Section 2: Travel Reaction Rhythm (3-mode)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "旅途反应节奏",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                }
                CompanionSegmentedBar(
                    items = TravelReactionMode.entries.map { mode ->
                        SegmentedTabItem(mode, mode.shortTitle)
                    },
                    selectedValue = travelState.reactionMode,
                    onSelect = onSelectReactionMode,
                )
                Text(
                    text = travelState.reactionMode.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            Text(
                text = "无需新增系统权限：复用定位、气压计与飞行模式信号；飞行途中自动静默护航，落地联网后自动补传队列。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

internal fun buildTripPlanDraft(
    previous: TripPlan?,
    mode: String,
    number: String,
    origin: String,
    destination: String,
    departureOffsetMin: Int,
    durationMin: Int,
    changedDuration: Boolean,
    nowSeconds: Double,
): TripPlan {
    val keepDeparture = previous != null && departureOffsetMin < 0
    val departure = if (keepDeparture) previous?.departureAt else nowSeconds + departureOffsetMin * 60.0
    val eta = if (keepDeparture && !changedDuration) previous?.etaAt else departure?.plus(durationMin * 60.0)
    val service = number.takeIf { mode == "flight" || mode == "rail" }.orEmpty()
    val sameService = previous != null && mode == previous.mode && previous.flightNo == service
    val sameRoute = sameService && previous?.originCity == origin && previous?.destCity == destination
    return TripPlan(
        planId = previous?.planId.orEmpty(),
        title = previous?.title.takeIf { sameRoute }.orEmpty(),
        mode = mode,
        flightNo = service,
        originCity = origin,
        destCity = destination,
        originLat = previous?.originLat.takeIf { previous?.originCity == origin },
        originLng = previous?.originLng.takeIf { previous?.originCity == origin },
        destLat = previous?.destLat.takeIf { previous?.destCity == destination },
        destLng = previous?.destLng.takeIf { previous?.destCity == destination },
        departureAt = departure,
        etaAt = eta,
        status = when {
            keepDeparture && sameService -> previous?.status ?: "planned"
            departure != null && departure <= nowSeconds -> "in_transit"
            else -> "planned"
        },
        carriageSeat = previous?.carriageSeat.takeIf { sameService }.orEmpty(),
        gatePlatform = previous?.gatePlatform.takeIf { sameService }.orEmpty(),
        delayMinutes = previous?.delayMinutes.takeIf { sameService && keepDeparture },
        source = "manual",
    )
}
