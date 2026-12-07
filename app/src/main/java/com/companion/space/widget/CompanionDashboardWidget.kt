package com.companion.space.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.companion.space.ui.theme.BotanicalRadius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 4x4 Botanical Companion Dashboard widget with partner portrait avatar, dynamic
 * [BotanicalGlanceTheme], [SizeMode.Responsive] breakpoints, readable `>= 12sp` typography,
 * silent 1-tap refresh, anniversary countdown, today steps, and zero-dead-button quick actions
 * (automatically routing the 3rd button to "写手记" in pure companion mode).
 *
 * Receiver class name [CompanionDashboardWidgetReceiver] is strictly preserved for seamless
 * in-place upgrades with zero broken launcher widgets.
 */
class CompanionDashboardWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetResponsiveLayout.DASHBOARD_SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetStateStore.readSnapshot(context)
        val avatarBitmap = withContext(Dispatchers.IO) {
            WidgetStateStore.loadWidgetAvatarBitmap(snapshot.cachedAvatarLocalPath)
        }
        val thirdAction = WidgetActionRouting.resolveDashboardThirdAction(snapshot.mapEnabled)

        val openHomeIntent = WidgetActionRouting.buildMainActivityIntent(
            context = context,
            targetRoute = WidgetActionRouting.ROUTE_HOME,
        )
        val openMomentIntent = WidgetActionRouting.buildMainActivityIntent(
            context = context,
            quickAction = WidgetActionRouting.ACTION_OPEN_MOMENT,
            targetRoute = WidgetActionRouting.ROUTE_MOMENT,
        )
        val openCallIntent = WidgetActionRouting.buildMainActivityIntent(
            context = context,
            quickAction = WidgetActionRouting.ACTION_OPEN_CALL,
            targetRoute = WidgetActionRouting.ROUTE_CALL,
        )
        val openThirdIntent = WidgetActionRouting.buildMainActivityIntent(
            context = context,
            quickAction = thirdAction.quickAction,
            targetRoute = thirdAction.targetRoute,
        )

        provideContent {
            BotanicalGlanceTheme(snapshot = snapshot) { palette ->
                DashboardContent(
                    snapshot = snapshot,
                    avatarBitmap = avatarBitmap,
                    palette = palette,
                    thirdActionLabel = thirdAction.label,
                    openHomeIntent = openHomeIntent,
                    openMomentIntent = openMomentIntent,
                    openCallIntent = openCallIntent,
                    openThirdIntent = openThirdIntent,
                )
            }
        }
    }

    @Composable
    private fun DashboardContent(
        snapshot: WidgetDisplaySnapshot,
        avatarBitmap: Bitmap?,
        palette: BotanicalGlancePalette,
        thirdActionLabel: String,
        openHomeIntent: Intent,
        openMomentIntent: Intent,
        openCallIntent: Intent,
        openThirdIntent: Intent,
    ) {
        val tier = WidgetResponsiveLayout.resolveDashboardTier(LocalSize.current)
        val isCompact = tier == WidgetLayoutTier.COMPACT
        val isExpanded = tier == WidgetLayoutTier.EXPANDED

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(palette.bgColor)
                .cornerRadius(BotanicalRadius.Stage)
                .clickable(actionStartActivity(openHomeIntent))
                .padding(if (isCompact) 12.dp else 16.dp),
        ) {
            // Header: companion avatar + identity + 1-tap silent refresh + mood pill
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WidgetAvatarBadge(
                    avatarBitmap = avatarBitmap,
                    moodEmoji = snapshot.moodEmoji,
                    roleName = snapshot.roleName,
                    palette = palette,
                    sizeDp = if (isCompact) 36.dp else 42.dp,
                )

                Spacer(modifier = GlanceModifier.width(10.dp))

                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = "${snapshot.moodEmoji} ${snapshot.roleName}",
                        style = TextStyle(
                            color = palette.primaryInk,
                            fontSize = if (isCompact) 15.sp else 16.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = snapshot.todayLifeMoment.ifBlank { snapshot.roomAndActivity },
                        style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(4.dp))

                Column(
                    modifier = GlanceModifier
                        .background(palette.pillBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionRunCallback<RefreshCompanionWidgetAction>())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = if (isExpanded) "↻ 同步" else "↻",
                        style = TextStyle(
                            color = palette.accentInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(6.dp))

                Column(
                    modifier = GlanceModifier
                        .background(palette.pillBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = snapshot.moodLabel,
                        style = TextStyle(
                            color = palette.accentInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(if (isCompact) 8.dp else 10.dp))

            // Quote card
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(palette.cardColor)
                    .cornerRadius(BotanicalRadius.Panel)
                    .padding(if (isCompact) 10.dp else 12.dp),
            ) {
                Text(
                    text = "“${snapshot.shortQuote}”",
                    style = TextStyle(color = palette.primaryInk, fontSize = 13.sp),
                    maxLines = if (isCompact) 1 else if (isExpanded) 3 else 2,
                )
                Spacer(modifier = GlanceModifier.height(5.dp))
                val syncTime = snapshot.formattedUpdatedTime()
                val weatherSummary = listOf(
                    snapshot.companionCity,
                    snapshot.companionLocalTime,
                    snapshot.companionWeatherLabel,
                    snapshot.formattedCompanionTemp(),
                    if (isExpanded && syncTime.isNotBlank()) "同步 $syncTime" else "",
                ).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "此刻安静陪伴中" }
                Text(
                    text = weatherSummary,
                    style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                    maxLines = 1,
                )
            }

            if (!isCompact) {
                Spacer(modifier = GlanceModifier.height(10.dp))

                // Two info tiles: Anniversary / Companion Moment & Optional Steps
                Row(modifier = GlanceModifier.fillMaxWidth()) {
                    Column(
                        modifier = GlanceModifier
                            .defaultWeight()
                            .background(palette.cardColor)
                            .cornerRadius(BotanicalRadius.Panel)
                            .padding(10.dp),
                    ) {
                        val leftTitle = when {
                            snapshot.nextAnniversaryTitle.isNotBlank() -> "✨ ${snapshot.nextAnniversaryTitle}"
                            snapshot.mapEnabled -> "🌿 双城距离"
                            else -> "✨ 时光陪伴"
                        }
                        Text(
                            text = leftTitle,
                            style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                            maxLines = 1,
                        )
                        Spacer(modifier = GlanceModifier.height(4.dp))
                        val formattedDist = snapshot.formattedDistanceKm()
                        val mainMetric = when {
                            snapshot.nextAnniversaryDays == 0L -> "就在今天"
                            snapshot.nextAnniversaryDays != null -> "还有 ${snapshot.nextAnniversaryDays} 天"
                            snapshot.mapEnabled && formattedDist != null -> formattedDist
                            else -> snapshot.moodLabel.ifBlank { "心意相连" }
                        }
                        Text(
                            text = mainMetric,
                            style = TextStyle(
                                color = palette.accentInk,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }

                    Spacer(modifier = GlanceModifier.width(10.dp))

                    Column(
                        modifier = GlanceModifier
                            .defaultWeight()
                            .background(palette.cardColor)
                            .cornerRadius(BotanicalRadius.Panel)
                            .padding(10.dp),
                    ) {
                        Text(
                            text = "🐾 今日守护",
                            style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                            maxLines = 1,
                        )
                        Spacer(modifier = GlanceModifier.height(4.dp))
                        val rightMetric = snapshot.effectiveTodaySteps()?.let { "$it 步" }
                            ?: if (snapshot.mapEnabled && snapshot.userCity.isNotBlank()) {
                                snapshot.userCity
                            } else {
                                "${snapshot.formattedUserTime()} 同频"
                            }
                        Text(
                            text = rightMetric,
                            style = TextStyle(
                                color = palette.primaryInk,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = GlanceModifier.height(if (isCompact) 8.dp else 12.dp))

            // Quick interactive action row (0 dead buttons!)
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(palette.accentBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionStartActivity(openMomentIntent))
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "分享此刻",
                        style = TextStyle(
                            color = palette.accentOnBg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(palette.pillBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionStartActivity(openCallIntent))
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "语音连线",
                        style = TextStyle(
                            color = palette.primaryInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(palette.pillBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionStartActivity(openThirdIntent))
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = thirdActionLabel,
                        style = TextStyle(
                            color = palette.primaryInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

class CompanionDashboardWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CompanionDashboardWidget()
}
