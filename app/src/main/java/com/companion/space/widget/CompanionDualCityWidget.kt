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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 4x2 Botanical Moments ("此刻时光") desktop widget with partner portrait avatar,
 * dynamic [BotanicalGlanceTheme], anniversary countdown, readable `>= 12sp` typography,
 * silent 1-tap refresh, and one-tap Moment Snap shortcut.
 *
 * Receiver class name [CompanionDualCityWidgetReceiver] is strictly preserved for seamless
 * in-place upgrades with zero broken launcher widgets.
 */
class CompanionDualCityWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetResponsiveLayout.DUAL_CITY_SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetStateStore.readSnapshot(context)
        val avatarBitmap = withContext(Dispatchers.IO) {
            WidgetStateStore.loadWidgetAvatarBitmap(snapshot.cachedAvatarLocalPath)
        }
        val openHomeIntent = WidgetActionRouting.buildMainActivityIntent(
            context = context,
            targetRoute = WidgetActionRouting.ROUTE_HOME,
        )
        val openMomentIntent = WidgetActionRouting.buildMainActivityIntent(
            context = context,
            quickAction = WidgetActionRouting.ACTION_OPEN_MOMENT,
            targetRoute = WidgetActionRouting.ROUTE_MOMENT,
        )

        provideContent {
            BotanicalGlanceTheme(snapshot = snapshot) { palette ->
                DualCityContent(
                    snapshot = snapshot,
                    avatarBitmap = avatarBitmap,
                    palette = palette,
                    openHomeIntent = openHomeIntent,
                    openMomentIntent = openMomentIntent,
                )
            }
        }
    }

    @Composable
    private fun DualCityContent(
        snapshot: WidgetDisplaySnapshot,
        avatarBitmap: Bitmap?,
        palette: BotanicalGlancePalette,
        openHomeIntent: Intent,
        openMomentIntent: Intent,
    ) {
        val tier = WidgetResponsiveLayout.resolveDualCityTier(LocalSize.current)
        val isWide = tier == WidgetLayoutTier.EXPANDED

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(palette.bgColor)
                .cornerRadius(24.dp)
                .clickable(actionStartActivity(openHomeIntent))
                .padding(14.dp),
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
                    sizeDp = 38.dp,
                )

                Spacer(modifier = GlanceModifier.width(10.dp))

                Column(modifier = GlanceModifier.defaultWeight()) {
                    val headerText = listOf(
                        "${snapshot.moodEmoji} ${snapshot.roleName}",
                        snapshot.companionCity,
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(
                        text = headerText,
                        style = TextStyle(
                            color = palette.primaryInk,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    val companionInfo = listOf(
                        snapshot.companionLocalTime,
                        snapshot.companionWeatherLabel,
                        snapshot.formattedCompanionTemp(),
                    ).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "此刻轻声陪伴中" }
                    Text(
                        text = companionInfo,
                        style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(6.dp))

                Column(
                    modifier = GlanceModifier
                        .background(palette.pillBg)
                        .cornerRadius(12.dp)
                        .clickable(actionRunCallback<RefreshCompanionWidgetAction>())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (isWide) "↻ 刷新" else "↻",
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
                        .background(palette.accentBg)
                        .cornerRadius(14.dp)
                        .clickable(actionStartActivity(openMomentIntent))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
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
            }

            Spacer(modifier = GlanceModifier.height(10.dp))

            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(palette.cardColor)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    val primaryLine = if (snapshot.mapEnabled && snapshot.userCity.isNotBlank()) {
                        "你 · ${snapshot.userCity} ${snapshot.formattedUserTime()}"
                    } else {
                        "此刻时光 · ${snapshot.formattedUserTime()}"
                    }
                    Text(
                        text = primaryLine,
                        style = TextStyle(
                            color = palette.primaryInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = snapshot.todayLifeMoment.ifBlank { snapshot.roomAndActivity },
                        style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                val rightBadge = when {
                    !snapshot.mapEnabled -> snapshot.formattedAnniversaryBadge() ?: snapshot.moodLabel
                    snapshot.formattedDistanceKm() != null -> "相距 ${snapshot.formattedDistanceKm()}"
                    else -> snapshot.formattedAnniversaryBadge() ?: snapshot.moodLabel
                }
                Text(
                    text = rightBadge,
                    style = TextStyle(
                        color = palette.accentInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }

            if (isWide && snapshot.shortQuote.isNotBlank()) {
                Spacer(modifier = GlanceModifier.height(6.dp))
                Text(
                    text = "“${snapshot.shortQuote}”",
                    style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                    maxLines = 1,
                )
            }
        }
    }
}

class CompanionDualCityWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CompanionDualCityWidget()
}
