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

/**
 * Flagship 4x2 Jetpack Glance Dual-City Sky Widget ("双城天色"):
 * - Left & right storybook atmospheric sky tiles showing BOTH cities' local time, weather glyph,
 *   condition/temperature, temperature-gap / distance arc badge, and live partner status.
 * - One-tap direct launch into the live Companion Map when map extension is active (or Home in
 *   Pure Companion mode), plus silent 1-tap refresh (`RefreshCompanionWidgetAction`) and Moment Snap.
 * - Preserves exact [CompanionDualCityWidgetReceiver] class name & `>= 12sp` WCAG typography.
 */
class CompanionDualCityWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetResponsiveLayout.DUAL_CITY_SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideWidget(context) { snapshot, avatarBitmap ->
            val primarySpec = WidgetActionRouting.resolveDualCityPrimaryAction(snapshot.mapEnabled)
            val primaryIntent = WidgetActionRouting.buildMainActivityIntent(
                context = context,
                quickAction = primarySpec.quickAction.ifBlank { null },
                targetRoute = primarySpec.targetRoute,
            )
            val openMomentIntent = WidgetActionRouting.buildMainActivityIntent(
                context = context,
                quickAction = WidgetActionRouting.ACTION_OPEN_MOMENT,
                targetRoute = WidgetActionRouting.ROUTE_MOMENT,
            )

            BotanicalGlanceTheme(snapshot = snapshot) { palette ->
                DualCityContent(
                    snapshot = snapshot,
                    avatarBitmap = avatarBitmap,
                    palette = palette,
                    primaryIntent = primaryIntent,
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
        primaryIntent: Intent,
        openMomentIntent: Intent,
    ) {
        val tier = WidgetResponsiveLayout.resolveDualCityTier(LocalSize.current)
        val isWide = tier == WidgetLayoutTier.EXPANDED
        val themeMode = palette.themeMode
        val userTime = snapshot.formattedUserTime()
        val companionTime = snapshot.companionLocalTime
        val hasUserWeather = snapshot.userWeatherLabel.isNotBlank() || snapshot.userWeatherCode != null
        val hasCompanionWeather = snapshot.companionWeatherLabel.isNotBlank() || snapshot.companionWeatherCode != null

        val userSky = DualCitySkyResolver.resolveSkyMood(
            condition = snapshot.userWeatherCondition,
            label = snapshot.userWeatherLabel,
            isNight = snapshot.userIsNight,
            localTimeHhMm = userTime,
            weatherCode = snapshot.userWeatherCode,
        )
        val companionSky = DualCitySkyResolver.resolveSkyMood(
            condition = snapshot.companionWeatherCondition,
            label = snapshot.companionWeatherLabel,
            isNight = snapshot.companionIsNight == true,
            localTimeHhMm = companionTime,
            weatherCode = snapshot.companionWeatherCode,
        )

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(palette.bgColor)
                .cornerRadius(BotanicalRadius.Stage)
                .clickable(actionStartActivity(primaryIntent))
                .padding(12.dp),
        ) {
            // Row 1: Partner Avatar + Name/Badge + Silent Refresh + Primary Action
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WidgetAvatarBadge(
                    avatarBitmap = avatarBitmap,
                    moodEmoji = snapshot.moodEmoji,
                    roleName = snapshot.roleName,
                    palette = palette,
                    sizeDp = 34.dp,
                )

                Spacer(modifier = GlanceModifier.width(8.dp))

                Column(modifier = GlanceModifier.defaultWeight()) {
                    val resonance = snapshot.formattedWeatherResonanceBadge()
                    val badgeSummary = listOfNotNull(
                        resonance,
                        if (snapshot.mapEnabled) snapshot.formattedDistanceBadge() else snapshot.formattedAnniversaryBadge(),
                        if (resonance == null) snapshot.formattedTempDeltaBadge() else null,
                    ).joinToString(" · ").ifBlank { snapshot.moodLabel }
                    Text(
                        text = "${snapshot.moodEmoji} ${snapshot.roleName}",
                        style = TextStyle(
                            color = palette.primaryInk,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = badgeSummary,
                        style = TextStyle(
                            color = palette.accentInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(6.dp))

                Column(
                    modifier = GlanceModifier
                        .background(palette.pillBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionRunCallback<RefreshCompanionWidgetAction>())
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "↻",
                        style = TextStyle(
                            color = palette.accentInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(6.dp))

                val ctaLabel = if (snapshot.mapEnabled) "地图" else "此刻"
                val ctaIntent = if (snapshot.mapEnabled) primaryIntent else openMomentIntent
                Column(
                    modifier = GlanceModifier
                        .background(palette.accentBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionStartActivity(ctaIntent))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = ctaLabel,
                        style = TextStyle(
                            color = palette.accentOnBg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            // Row 2: Dual-City Atmospheric Sky Split Tiles (User Sky | Companion Sky)
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left Tile: User's Sky & Local Clock
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(userSky.toSurfaceProvider(themeMode))
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionStartActivity(primaryIntent))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    val userCityLabel = snapshot.userCity.ifBlank { "你这边" }
                    Text(
                        text = "${if (hasUserWeather) userSky.glyph else "◷"} 你 · $userCityLabel",
                        style = TextStyle(
                            color = userSky.toInkProvider(themeMode),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    val userMeta = listOf(
                        userTime,
                        if (hasUserWeather) snapshot.userWeatherLabel.ifBlank { userSky.label } else "",
                        snapshot.formattedUserTemp(),
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(
                        text = userMeta,
                        style = TextStyle(
                            color = userSky.toInkProvider(themeMode),
                            fontSize = 12.sp,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                // Right Tile: Companion's Sky & Weather
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(companionSky.toSurfaceProvider(themeMode))
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionStartActivity(primaryIntent))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    val compCityLabel = snapshot.companionCity.ifBlank { snapshot.roleName }
                    Text(
                        text = "${if (hasCompanionWeather) companionSky.glyph else "◷"} $compCityLabel",
                        style = TextStyle(
                            color = companionSky.toInkProvider(themeMode),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    val compMeta = listOf(
                        companionTime,
                        if (hasCompanionWeather) snapshot.companionWeatherLabel.ifBlank { companionSky.label } else "",
                        snapshot.formattedCompanionTemp(),
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(
                        text = compMeta.ifBlank { "等待同步" },
                        style = TextStyle(
                            color = companionSky.toInkProvider(themeMode),
                            fontSize = 12.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }

            if (isWide) {
                Spacer(modifier = GlanceModifier.height(6.dp))
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val statusLine = snapshot.todayLifeMoment
                        .ifBlank { snapshot.roomAndActivity }
                        .ifBlank { snapshot.shortQuote }
                    Text(
                        text = statusLine,
                        style = TextStyle(color = palette.secondaryInk, fontSize = 12.sp),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    if (snapshot.mapEnabled) {
                        Spacer(modifier = GlanceModifier.width(6.dp))
                        Text(
                            text = "分享此刻",
                            style = TextStyle(
                                color = palette.accentInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.clickable(actionStartActivity(openMomentIntent)),
                        )
                    }
                }
            }
        }
    }
}

class CompanionDualCityWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CompanionDualCityWidget()
}
