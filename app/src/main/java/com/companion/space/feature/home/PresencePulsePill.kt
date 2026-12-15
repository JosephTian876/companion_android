package com.companion.space.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.AnniversaryCalendar
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.ui.components.BreathingDotHalo
import com.companion.space.ui.theme.BotanicalTheme
import java.time.LocalDate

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
    ): Long? = AnniversaryCalendar.daysUntil(targetDateIso, today)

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
    ): AnniversaryCountdown? = AnniversaryCalendar.nearest(items, today)?.let { toCountdown(it, today) }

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
    val shape = MaterialTheme.shapes.extraLarge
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
            .heightIn(min = 48.dp)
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
                BreathingDotHalo(
                    color = dotColor,
                    size = 10.dp,
                    minScale = 1.0f,
                    maxScale = 1.6f,
                    maxAlpha = 0.40f,
                    minAlpha = 0.08f,
                    durationMillis = 2200,
                    label = "presence_pill_breath",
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
            modifier = Modifier.weight(1f, fill = false),
        )

        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = if (isPaired || nearestAnniversary != null) "查看与管理纪念日" else "前往配对",
            tint = if (isTodayAnniversary) colors.warmLamp else colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}
