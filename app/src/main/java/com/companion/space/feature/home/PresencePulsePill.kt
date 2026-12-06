package com.companion.space.feature.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompactCircleIconButton
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

/**
 * Computed countdown descriptor for an [AnniversaryItem].
 */
data class AnniversaryCountdown(
    val item: AnniversaryItem,
    val daysUntil: Long,
    val isToday: Boolean,
    val formattedPillText: String,
    val formattedBadgeText: String,
)

/**
 * Pure JVM-testable anniversary countdown math & PresencePulsePill label formatter.
 * Zero map/distance strings in pure companion mode.
 */
object AnniversaryCountdownMath {

    val EMOJI_CHOICES: List<String> = listOf("✨", "🌿", "🎂", "💐", "🌙", "🎵", "☕", "🎉")

    fun computeDaysUntil(
        targetDateIso: String,
        today: LocalDate = LocalDate.now(),
    ): Long? = runCatching {
        val parsed = LocalDate.parse(targetDateIso.trim())
        val md = MonthDay.of(parsed.month, parsed.dayOfMonth)
        var nextOccurrence = safeDateForYear(md, today.year)
        if (nextOccurrence.isBefore(today)) {
            nextOccurrence = safeDateForYear(md, today.year + 1)
        }
        ChronoUnit.DAYS.between(today, nextOccurrence).coerceAtLeast(0L)
    }.getOrNull()

    private fun safeDateForYear(monthDay: MonthDay, year: Int): LocalDate =
        if (monthDay.monthValue == 2 && monthDay.dayOfMonth == 29 && !LocalDate.of(year, 1, 1).isLeapYear) {
            LocalDate.of(year, 2, 28)
        } else {
            monthDay.atYear(year)
        }

    fun toCountdown(
        item: AnniversaryItem,
        today: LocalDate = LocalDate.now(),
    ): AnniversaryCountdown? {
        val days = computeDaysUntil(item.targetDateIso, today) ?: return null
        val cleanTitle = item.title.trim().ifBlank { "重要纪念日" }
        val emoji = item.emoji.trim().ifBlank { "✨" }
        val isToday = days == 0L
        val pill = if (isToday) {
            "$emoji 今天是「$cleanTitle」"
        } else {
            "$emoji 距离「$cleanTitle」还有 $days 天"
        }
        val badge = if (isToday) "就是今天" else "还有 $days 天"
        return AnniversaryCountdown(
            item = item,
            daysUntil = days,
            isToday = isToday,
            formattedPillText = pill,
            formattedBadgeText = badge,
        )
    }

    fun resolveNearest(
        items: List<AnniversaryItem>,
        today: LocalDate = LocalDate.now(),
    ): AnniversaryCountdown? = items
        .mapNotNull { toCountdown(it, today) }
        .minByOrNull { it.daysUntil }

    fun formatPresencePillLabel(
        isPaired: Boolean,
        isOnline: Boolean,
        roleName: String,
        nearestAnniversary: AnniversaryCountdown?,
        nowPlaying: NowPlayingInfo? = null,
        rhythmHighlight: String? = null,
    ): String {
        if (nearestAnniversary != null) {
            return nearestAnniversary.formattedPillText
        }
        if (!isPaired) {
            return "🌿 连上电脑端陪伴小屋，开启同频时光"
        }
        val trackTitle = nowPlaying?.title?.trim().orEmpty()
        if (trackTitle.isNotBlank()) {
            return "🎧 此刻同频 · 正在听《$trackTitle》"
        }
        if (!rhythmHighlight.isNullOrBlank()) {
            return rhythmHighlight
        }
        return if (isOnline) {
            "✨ 此刻同频在线 · 点此记下纪念日"
        } else {
            "🌿 和${roleName.ifBlank { "伙伴" }}的安静时光 · 记下纪念日"
        }
    }

    fun isValidIsoDate(raw: String): Boolean =
        runCatching { LocalDate.parse(raw.trim()) }.isSuccess
}

/**
 * Pure-companion Hero bottom pill replacing `DistancePill` when map mode is off.
 * Prioritizes the nearest upcoming anniversary from `AnniversaryDao` or gentle live presence,
 * with ZERO "双城地图 / xx km" strings and zero idle animation when offline.
 */
@Composable
fun PresencePulsePill(
    isPaired: Boolean,
    isOnline: Boolean,
    roleName: String,
    nearestAnniversary: AnniversaryCountdown?,
    nowPlaying: NowPlayingInfo?,
    rhythmHighlight: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val shape = RoundedCornerShape(999.dp)
    val label = remember(isPaired, isOnline, roleName, nearestAnniversary, nowPlaying, rhythmHighlight) {
        AnniversaryCountdownMath.formatPresencePillLabel(
            isPaired = isPaired,
            isOnline = isOnline,
            roleName = roleName,
            nearestAnniversary = nearestAnniversary,
            nowPlaying = nowPlaying,
            rhythmHighlight = rhythmHighlight,
        )
    }

    val isTodayAnniversary = nearestAnniversary?.isToday == true
    val bgColor = if (isTodayAnniversary) colors.warmLampSoft else colors.surfaceElevated
    val borderColor = if (isTodayAnniversary) colors.warmLampBorder else colors.hairlineRim
    val dotColor = when {
        isTodayAnniversary -> colors.warmLamp
        isPaired && isOnline -> colors.accentPrimary
        isPaired -> colors.accentPrimary.copy(alpha = 0.65f)
        else -> colors.textTertiary
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(BorderStroke(1.dp, borderColor), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isPaired && isOnline) {
                val transition = rememberInfiniteTransition(label = "presence_pill_breath")
                val haloScale by transition.animateFloat(
                    initialValue = 1.0f,
                    targetValue = 1.6f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "presence_halo_scale",
                )
                val haloAlpha by transition.animateFloat(
                    initialValue = 0.40f,
                    targetValue = 0.08f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "presence_halo_alpha",
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .scale(haloScale)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = haloAlpha)),
                )
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }

        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )

        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "查看与管理纪念日",
            tint = if (isTodayAnniversary) colors.warmLamp else colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Interactive Anniversary manager & editor bottom sheet backed directly by Room `AnniversaryDao`
 * and synced to desktop Glance widgets via `WidgetStateStore`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnniversaryManagerSheet(
    roleName: String,
    anniversaries: List<AnniversaryItem>,
    initialEditing: AnniversaryItem? = null,
    onSaveAnniversary: (AnniversaryItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val today = remember { LocalDate.now() }

    var editingId by remember(initialEditing?.id) { mutableStateOf(initialEditing?.id ?: 0L) }
    var title by remember(initialEditing?.id) { mutableStateOf(initialEditing?.title.orEmpty()) }
    var dateIso by remember(initialEditing?.id) {
        mutableStateOf(initialEditing?.targetDateIso?.ifBlank { today.toString() } ?: today.toString())
    }
    var emoji by remember(initialEditing?.id) { mutableStateOf(initialEditing?.emoji?.ifBlank { "✨" } ?: "✨") }
    var note by remember(initialEditing?.id) { mutableStateOf(initialEditing?.note.orEmpty()) }
    var validationError by remember { mutableStateOf<String?>(null) }

    fun resetToNew() {
        editingId = 0L
        title = ""
        dateIso = today.toString()
        emoji = "✨"
        note = ""
        validationError = null
    }

    CompanionBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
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
                            .background(colors.warmLampSoft)
                            .border(1.dp, colors.warmLampBorder, RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cake,
                            contentDescription = null,
                            tint = colors.warmLamp,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "纪念日与重要时刻",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "把和${roleName}的特别日子收好，首页与桌面卡片同步倒数",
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

            if (anniversaries.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    anniversaries.forEach { item ->
                        val countdown = AnniversaryCountdownMath.toCountdown(item, today)
                        val isEditing = editingId == item.id && editingId > 0L
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isEditing) colors.accentSoft else colors.surfaceElevated)
                                .border(
                                    width = if (isEditing) 1.5.dp else 1.dp,
                                    color = if (isEditing) colors.accentPrimary else colors.hairlineRim,
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .clickable {
                                    editingId = item.id
                                    title = item.title
                                    dateIso = item.targetDateIso
                                    emoji = item.emoji.ifBlank { "✨" }
                                    note = item.note
                                    validationError = null
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = item.emoji.ifBlank { "✨" },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = listOf(item.targetDateIso, item.note)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            countdown?.let { cd ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (cd.isToday) colors.warmLampSoft else colors.accentSoft,
                                    border = BorderStroke(
                                        1.dp,
                                        if (cd.isToday) colors.warmLampBorder else colors.accentBorder,
                                    ),
                                ) {
                                    Text(
                                        text = cd.formattedBadgeText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (cd.isToday) colors.warmLamp else colors.accentPrimary,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    editingId = item.id
                                    title = item.title
                                    dateIso = item.targetDateIso
                                    emoji = item.emoji.ifBlank { "✨" }
                                    note = item.note
                                    validationError = null
                                },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "编辑纪念日",
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.hairlineRim)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (editingId > 0L) "编辑纪念日" else "添加新纪念日",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                if (editingId > 0L) {
                    OutlinedButton(
                        onClick = ::resetToNew,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("改为新建", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnniversaryCountdownMath.EMOJI_CHOICES.forEach { candidate ->
                    val selected = emoji == candidate
                    Surface(
                        onClick = { emoji = candidate },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.accentSoft else colors.surfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.accentPrimary else colors.hairlineRim,
                        ),
                    ) {
                        Text(
                            text = candidate,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = {
                    title = it.take(32)
                    validationError = null
                },
                label = { Text("纪念日名称（如：相识纪念日 / 生日）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = dateIso,
                onValueChange = {
                    dateIso = it.take(10)
                    validationError = null
                },
                label = { Text("日期（YYYY-MM-DD，每年自动循环倒数）") },
                placeholder = { Text(today.toString()) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    today.toString() to "今天",
                    today.plusDays(30).toString() to "30天后",
                    today.plusDays(100).toString() to "100天后",
                    today.plusYears(1).toString() to "明年今日",
                ).forEach { (iso, label) ->
                    val active = dateIso.trim() == iso
                    CompactActionPill(
                        text = label,
                        onClick = {
                            dateIso = iso
                            validationError = null
                        },
                        containerColor = if (active) colors.accentSoft else colors.surfaceElevated,
                        borderColor = if (active) colors.accentPrimary else colors.hairlineRim,
                        contentColor = if (active) colors.accentPrimary else colors.textSecondary,
                    )
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(60) },
                label = { Text("温柔寄语（可选）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.coralAlert,
                )
            }

            Button(
                onClick = {
                    val cleanTitle = title.trim()
                    val cleanDate = dateIso.trim()
                    if (cleanTitle.isBlank()) {
                        validationError = "请填写纪念日名称"
                        return@Button
                    }
                    if (!AnniversaryCountdownMath.isValidIsoDate(cleanDate)) {
                        validationError = "日期格式需为 YYYY-MM-DD（例如 ${today}）"
                        return@Button
                    }
                    onSaveAnniversary(
                        AnniversaryItem(
                            id = editingId,
                            title = cleanTitle,
                            targetDateIso = cleanDate,
                            emoji = emoji.ifBlank { "✨" },
                            note = note.trim(),
                        ),
                    )
                    resetToNew()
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
                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (editingId > 0L) "保存纪念日修改" else "保存纪念日",
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
