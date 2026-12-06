package com.companion.space.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.LifeSignalCardPayload
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.signals.SystemContextSnapshot
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalTheme

enum class RhythmItemKind {
    LIFE_CARD,
    WIFI_ANCHOR,
    AUDIO_ROUTE,
    DND,
    NEXT_ALARM,
    BATTERY,
    ACTIVE_TRAVEL,
}

data class TodayRhythmItem(
    val key: String,
    val kind: RhythmItemKind,
    val emoji: String,
    val title: String,
    val subtitle: String,
    val isWarmAccent: Boolean = false,
    val isDismissible: Boolean = true,
)

/**
 * Pure JVM-testable planner turning life-signal cards, 6 zero-dependency system native
 * signals, and active travel snapshots into calm, human-friendly Home rhythm capsules.
 *
 * Guarantees:
 * - Zero map / GPS / distance / coordinate strings.
 * - Expired transient cards auto-collapse cleanly.
 * - Idle travel state stays completely hidden.
 */
object TodayRhythmPlanner {

    fun buildItems(
        roleName: String,
        lifeCards: List<LifeSignalCardPayload>,
        systemContext: SystemContextSnapshot,
        travelState: TravelLiveSnapshot,
        settings: PrivacySettings,
        dismissedKeys: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
    ): List<TodayRhythmItem> {
        val cleanRole = roleName.trim().ifBlank { "伙伴" }
        val result = mutableListOf<TodayRhythmItem>()

        // 1. Active non-expired life cards (takeout / drink pickup / 12306 / parcel / weather alert)
        lifeCards.forEach { card ->
            val key = "life:${card.cardKey}"
            if (key in dismissedKeys) return@forEach
            if (!card.persist && card.capturedAt > 0.0 && card.ttlSeconds > 0) {
                val ageSec = (nowMs / 1000.0) - card.capturedAt
                if (ageSec > card.ttlSeconds.toDouble()) return@forEach
            }
            result += formatLifeCard(card, cleanRole)
        }

        // 2. Active travel snapshot ONLY when actively traveling (idle state stays hidden)
        if (travelState.isActivelyTraveling) {
            val key = "travel:${travelState.phase}:${travelState.activePlan?.planId.orEmpty()}"
            if (key !in dismissedKeys) {
                result += TodayRhythmItem(
                    key = key,
                    kind = RhythmItemKind.ACTIVE_TRAVEL,
                    emoji = if (travelState.phase == "in_flight") "✈️" else "🚄",
                    title = TravelCardCopy.formatPhaseHeadline(travelState),
                    subtitle = TravelCardCopy.formatPhaseSubtitle(travelState),
                    isWarmAccent = travelState.phase == "in_flight" || travelState.phase == "airport",
                    isDismissible = false,
                )
            }
        }

        // 3. Zero-dependency system native signals (Wi-Fi anchor / car / headphones / DND / alarm / battery)
        if (settings.systemContextSignalsEnabled) {
            when (systemContext.wifi.matchedAnchor) {
                "home" -> {
                    val key = "sys:wifi_home"
                    if (key !in dismissedKeys) {
                        result += TodayRhythmItem(
                            key = key,
                            kind = RhythmItemKind.WIFI_ANCHOR,
                            emoji = "🏠",
                            title = "已连上家里的 Wi-Fi",
                            subtitle = "晚安与居家守护已就绪，$cleanRole 知道你平安在家",
                            isDismissible = true,
                        )
                    }
                }
                "work" -> {
                    val key = "sys:wifi_work"
                    if (key !in dismissedKeys) {
                        result += TodayRhythmItem(
                            key = key,
                            kind = RhythmItemKind.WIFI_ANCHOR,
                            emoji = "💼",
                            title = "已在公司 / 学习空间",
                            subtitle = "专注时光不打扰，忙完随时来聊聊",
                            isDismissible = true,
                        )
                    }
                }
            }

            if (systemContext.route.drivingQuietShield || systemContext.route.audioRoute == "car_audio") {
                val key = "sys:car_quiet"
                if (key !in dismissedKeys) {
                    result += TodayRhythmItem(
                        key = key,
                        kind = RhythmItemKind.AUDIO_ROUTE,
                        emoji = "🚗",
                        title = "行车静音护航中",
                        subtitle = "驾驶期间自动放轻打扰，一路平安",
                        isWarmAccent = true,
                        isDismissible = true,
                    )
                }
            } else if (systemContext.route.audioRoute == "headphones") {
                val key = "sys:headphones"
                if (key !in dismissedKeys) {
                    val deviceHint = systemContext.route.deviceName?.takeIf { it.isNotBlank() }
                        ?: "蓝牙耳机"
                    result += TodayRhythmItem(
                        key = key,
                        kind = RhythmItemKind.AUDIO_ROUTE,
                        emoji = "🎧",
                        title = "已连接 $deviceHint",
                        subtitle = "戴上耳机的时候，$cleanRole 陪你慢慢听",
                        isDismissible = true,
                    )
                }
            }

            if (systemContext.dnd.dndActive) {
                val key = "sys:dnd"
                if (key !in dismissedKeys) {
                    result += TodayRhythmItem(
                        key = key,
                        kind = RhythmItemKind.DND,
                        emoji = "🌙",
                        title = "手机勿扰安静中",
                        subtitle = "$cleanRole 会轻声守候，等你忙完",
                        isDismissible = true,
                    )
                }
            }

            if (systemContext.nextAlarm.isEarlyRise && !systemContext.nextAlarm.hourBucket.isNullOrBlank()) {
                val key = "sys:early_alarm"
                if (key !in dismissedKeys) {
                    result += TodayRhythmItem(
                        key = key,
                        kind = RhythmItemKind.NEXT_ALARM,
                        emoji = "⏰",
                        title = "明天设了早起闹钟（${systemContext.nextAlarm.hourBucket}）",
                        subtitle = "今晚记得早点休息，养足精神",
                        isWarmAccent = true,
                        isDismissible = true,
                    )
                }
            }

            if (systemContext.battery.lowBatteryAlert) {
                val key = "sys:low_battery"
                if (key !in dismissedKeys) {
                    val pctText = systemContext.battery.batteryPercent?.let { "${it.toInt()}%" } ?: "偏低"
                    result += TodayRhythmItem(
                        key = key,
                        kind = RhythmItemKind.BATTERY,
                        emoji = "🔋",
                        title = "手机电量 $pctText",
                        subtitle = "记得给手机充会儿电，别突然失联啦",
                        isWarmAccent = true,
                        isDismissible = true,
                    )
                }
            }
        }

        return result.take(4)
    }

    private fun formatLifeCard(
        card: LifeSignalCardPayload,
        roleName: String,
    ): TodayRhythmItem {
        val brand = card.storeOrBrand?.takeIf { it.isNotBlank() }
            ?: card.appLabel.takeIf { it.isNotBlank() }
            ?: "生活提醒"
        val etaPart = card.etaMinutes?.takeIf { it > 0 }?.let { "预计 ${it} 分钟" }

        return when (card.category.lowercase()) {
            "drink_pickup" -> {
                val code = card.pickupCode?.takeIf { it.isNotBlank() }
                val title = if (code != null) "$brand 取餐码 $code" else "$brand 饮品制作中"
                val subtitle = listOfNotNull(etaPart, "$roleName 知道你在买饮品").joinToString(" · ")
                TodayRhythmItem(
                    key = "life:${card.cardKey}",
                    kind = RhythmItemKind.LIFE_CARD,
                    emoji = "☕",
                    title = title,
                    subtitle = subtitle,
                    isWarmAccent = true,
                )
            }
            "food_delivery" -> {
                val title = "$brand 外卖配送中"
                val subtitle = listOfNotNull(
                    etaPart,
                    card.summary?.takeIf { it.isNotBlank() } ?: "$roleName 知道你点好吃的啦",
                ).joinToString(" · ")
                TodayRhythmItem(
                    key = "life:${card.cardKey}",
                    kind = RhythmItemKind.LIFE_CARD,
                    emoji = "🍱",
                    title = title,
                    subtitle = subtitle,
                    isWarmAccent = true,
                )
            }
            "parcel_delivery" -> {
                val code = card.parcelCode?.takeIf { it.isNotBlank() }
                val title = if (code != null) "$brand 取件码 $code" else "$brand 快递动态"
                val subtitle = card.summary?.takeIf { it.isNotBlank() } ?: "记得顺路把小包裹带回家"
                TodayRhythmItem(
                    key = "life:${card.cardKey}",
                    kind = RhythmItemKind.LIFE_CARD,
                    emoji = "📦",
                    title = title,
                    subtitle = subtitle,
                )
            }
            "travel_tickets" -> {
                val no = card.trainOrFlightNo?.takeIf { it.isNotBlank() } ?: brand
                val detail = listOfNotNull(
                    card.destination?.takeIf { it.isNotBlank() }?.let { "前往 $it" },
                    card.gatePlatform?.takeIf { it.isNotBlank() },
                    card.carriageSeat?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                TodayRhythmItem(
                    key = "life:${card.cardKey}",
                    kind = RhythmItemKind.LIFE_CARD,
                    emoji = "🚄",
                    title = "行程 $no",
                    subtitle = detail.ifBlank { card.summary?.takeIf { it.isNotBlank() } ?: "自动识别的行程已同步" },
                )
            }
            "weather_alert" -> {
                val alert = card.weatherAlertType?.takeIf { it.isNotBlank() } ?: "极端天气预警"
                val severity = card.weatherSeverity?.takeIf { it.isNotBlank() }
                val title = listOfNotNull(severity, alert).joinToString(" ")
                TodayRhythmItem(
                    key = "life:${card.cardKey}",
                    kind = RhythmItemKind.LIFE_CARD,
                    emoji = "⛈️",
                    title = title,
                    subtitle = card.summary?.takeIf { it.isNotBlank() } ?: "出门记得带伞添衣，注意安全",
                    isWarmAccent = true,
                )
            }
            "ride_hailing" -> {
                val plate = card.plateTail?.takeIf { it.isNotBlank() }?.let { "尾号 $it" }
                val title = listOfNotNull("$brand 行程", plate).joinToString(" · ")
                val subtitle = listOfNotNull(etaPart, card.destination?.takeIf { it.isNotBlank() }?.let { "前往 $it" })
                    .joinToString(" · ")
                    .ifBlank { "一路平安，到站报个平安" }
                TodayRhythmItem(
                    key = "life:${card.cardKey}",
                    kind = RhythmItemKind.LIFE_CARD,
                    emoji = "🚕",
                    title = title,
                    subtitle = subtitle,
                )
            }
            "focus_timer" -> TodayRhythmItem(
                key = "life:${card.cardKey}",
                kind = RhythmItemKind.LIFE_CARD,
                emoji = "⏳",
                title = "$brand 专注进行中",
                subtitle = etaPart?.let { "还剩 $it · 安静陪你加油" } ?: "专注时不打扰，结束后再聊",
            )
            else -> TodayRhythmItem(
                key = "life:${card.cardKey}",
                kind = RhythmItemKind.LIFE_CARD,
                emoji = "✨",
                title = card.summary?.takeIf { it.isNotBlank() } ?: "$brand 新动态",
                subtitle = listOfNotNull(etaPart, card.rawTitle?.takeIf { it.isNotBlank() }, "$roleName 已温柔知晓")
                    .firstOrNull().orEmpty(),
            )
        }
    }
}

/**
 * Center-waist rhythm card replacing `LocationStatusCard` in Pure Companion Mode.
 * - Expands with a crisp `< 300ms` Botanical spring when life cards or system signals arrive.
 * - Auto-collapses into a minimal, calm single line when quiet (zero empty void, zero 15s polling).
 * - Keeps direct 1-tap access to standalone [PrivacyPreviewBottomSheet].
 */
@Composable
fun TodayRhythmCard(
    roleName: String,
    items: List<TodayRhythmItem>,
    settings: PrivacySettings,
    isLocationSharingActive: Boolean,
    onDismissItem: (String) -> Unit,
    onOpenPrivacySheet: () -> Unit,
    onOpenTravelSheet: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val stealthActive = settings.isLocationStealthActive()
    val hasActiveItems = items.isNotEmpty()
    val signalsConfigured = settings.lifeSignalsEnabled || settings.systemContextSignalsEnabled

    AnimatedContent(
        targetState = hasActiveItems,
        transitionSpec = {
            fadeIn(BotanicalMotion.spatialFast()) togetherWith fadeOut(BotanicalMotion.effectsDefault())
        },
        label = "today_rhythm_expand_collapse",
        modifier = modifier.fillMaxWidth(),
    ) { expanded ->
        if (!expanded) {
            // Minimal single-line calm bar when nothing needs attention
            GlassCard(
                onClick = if (signalsConfigured) onOpenPrivacySheet else onOpenSettings,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (stealthActive) Icons.Rounded.VisibilityOff else Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (stealthActive) colors.warmLamp else colors.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = when {
                            stealthActive -> "隐身守护中 · 已暂停位置同步"
                            signalsConfigured -> "今日默契 · 轻声守护中"
                            else -> "今日默契 · 可按需开启外卖/取餐码与家 Wi-Fi 感知"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionPill(
                        text = if (isLocationSharingActive || stealthActive) "位置隐私" else "隐私守护",
                        leadingIcon = Icons.Rounded.Shield,
                        onClick = onOpenPrivacySheet,
                        containerColor = colors.surfaceElevated,
                        borderColor = colors.hairlineRim,
                        contentColor = colors.accentPrimary,
                    )
                }
            }
        } else {
            val visibleItems = remember(items) { items.take(2) }
            GlassCard(
                containerColor = colors.frostedCardStrong,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = "今日生活默契",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Text(
                                text = "${items.size} 条动态",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }

                    CompactActionPill(
                        text = if (stealthActive) "隐身中" else "隐私守护",
                        leadingIcon = if (stealthActive) Icons.Rounded.VisibilityOff else Icons.Rounded.Shield,
                        onClick = onOpenPrivacySheet,
                        containerColor = if (stealthActive) colors.warmLampSoft else colors.surfaceElevated,
                        borderColor = if (stealthActive) colors.warmLampBorder else colors.hairlineRim,
                        contentColor = if (stealthActive) colors.warmLamp else colors.accentPrimary,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    visibleItems.forEach { item ->
                        val capsuleBg = if (item.isWarmAccent) colors.warmLampSoft else colors.surfaceElevated
                        val capsuleBorder = if (item.isWarmAccent) colors.warmLampBorder else colors.hairlineRim
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(15.dp))
                                .background(capsuleBg)
                                .border(1.dp, capsuleBorder, RoundedCornerShape(15.dp))
                                .then(
                                    if (item.kind == RhythmItemKind.ACTIVE_TRAVEL) {
                                        Modifier.clickable(onClick = onOpenTravelSheet)
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = item.emoji,
                                style = MaterialTheme.typography.titleMedium,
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
                                if (item.subtitle.isNotBlank()) {
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (item.kind == RhythmItemKind.ACTIVE_TRAVEL) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = "查看行程详情",
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else if (item.isDismissible) {
                                IconButton(
                                    onClick = { onDismissItem(item.key) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "收起此条默契",
                                        tint = colors.textTertiary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
