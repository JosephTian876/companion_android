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
 * 2x2 Botanical status widget with partner portrait avatar, dynamic [BotanicalGlanceTheme],
 * [SizeMode.Responsive] breakpoints, readable `>= 12sp` typography, and silent 1-tap refresh.
 */
class CompanionMiniWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetResponsiveLayout.MINI_SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetStateStore.readSnapshot(context)
        val avatarBitmap = withContext(Dispatchers.IO) {
            WidgetStateStore.loadWidgetAvatarBitmap(snapshot.cachedAvatarLocalPath)
        }
        val openHomeIntent = WidgetActionRouting.buildMainActivityIntent(
            context = context,
            targetRoute = WidgetActionRouting.ROUTE_HOME,
        )

        provideContent {
            BotanicalGlanceTheme(snapshot = snapshot) { palette ->
                MiniWidgetContent(
                    snapshot = snapshot,
                    avatarBitmap = avatarBitmap,
                    palette = palette,
                    openHomeIntent = openHomeIntent,
                )
            }
        }
    }

    @Composable
    private fun MiniWidgetContent(
        snapshot: WidgetDisplaySnapshot,
        avatarBitmap: Bitmap?,
        palette: BotanicalGlancePalette,
        openHomeIntent: Intent,
    ) {
        val tier = WidgetResponsiveLayout.resolveMiniTier(LocalSize.current)
        val isExpanded = tier == WidgetLayoutTier.EXPANDED

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(palette.bgColor)
                .cornerRadius(BotanicalRadius.Stage)
                .clickable(actionStartActivity(openHomeIntent))
                .padding(if (isExpanded) 14.dp else 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalAlignment = Alignment.Start,
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WidgetAvatarBadge(
                    avatarBitmap = avatarBitmap,
                    moodEmoji = snapshot.moodEmoji,
                    roleName = snapshot.roleName,
                    palette = palette,
                    sizeDp = if (isExpanded) 34.dp else 30.dp,
                )
                Spacer(modifier = GlanceModifier.width(8.dp))
                Text(
                    text = snapshot.roleName,
                    style = TextStyle(
                        color = palette.primaryInk,
                        fontSize = if (isExpanded) 15.sp else 14.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight(),
                )
                Spacer(modifier = GlanceModifier.width(4.dp))
                Row(
                    modifier = GlanceModifier
                        .background(palette.pillBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionRunCallback<RefreshCompanionWidgetAction>())
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isExpanded) "↻ 刷新" else "↻",
                        style = TextStyle(
                            color = palette.accentInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(6.dp))

            Row(
                modifier = GlanceModifier
                    .background(palette.pillBg)
                    .cornerRadius(BotanicalRadius.SubCard)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${snapshot.moodEmoji} ${snapshot.moodLabel}",
                    style = TextStyle(
                        color = palette.accentInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }

            Spacer(modifier = GlanceModifier.height(if (isExpanded) 8.dp else 6.dp))

            val weatherLine = listOf(
                snapshot.companionCity,
                snapshot.companionWeatherLabel,
                snapshot.formattedCompanionTemp(),
            ).filter { it.isNotBlank() }.joinToString(" · ").ifBlank {
                snapshot.formattedAnniversaryBadge() ?: "轻声陪伴中"
            }

            Text(
                text = weatherLine,
                style = TextStyle(
                    color = palette.secondaryInk,
                    fontSize = 12.sp,
                ),
                maxLines = 1,
            )

            Spacer(modifier = GlanceModifier.height(5.dp))

            Text(
                text = snapshot.shortQuote,
                style = TextStyle(
                    color = palette.primaryInk,
                    fontSize = 12.sp,
                ),
                maxLines = if (isExpanded) 3 else 2,
            )

            if (isExpanded && snapshot.formattedUpdatedTime().isNotBlank()) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                Text(
                    text = "${snapshot.formattedUpdatedTime()} 已同步",
                    style = TextStyle(
                        color = palette.secondaryInk,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

class CompanionMiniWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CompanionMiniWidget()
}
