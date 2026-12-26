package com.companion.space.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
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
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.companion.space.ui.theme.BotanicalRadius

/**
 * Decision 4 #4: Independent 4th Jetpack Glance 4x2 Polaroid Postcard Desktop Widget
 * ("时光明信片"), coexisting cleanly alongside the 3 untouched legacy widget receivers.
 * All typography strictly honors WCAG >= 12sp readability and dynamic Botanical theming.
 */
class CompanionPostcardWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetResponsiveLayout.DUAL_CITY_SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        providePostcardWidget(context) { snapshot, avatarBitmap, postcardBitmap ->
            val primarySpec = WidgetActionRouting.resolvePostcardPrimaryAction(snapshot.mapEnabled)
            val primaryIntent = WidgetActionRouting.buildMainActivityIntent(
                context = context,
                quickAction = primarySpec.quickAction,
                targetRoute = primarySpec.targetRoute,
            ).apply {
                if (snapshot.latestPostcardPinId.isNotBlank()) {
                    putExtra("postcard_pin_id", snapshot.latestPostcardPinId)
                }
            }
            val openMomentIntent = WidgetActionRouting.buildMainActivityIntent(
                context = context,
                quickAction = WidgetActionRouting.ACTION_OPEN_MOMENT,
                targetRoute = WidgetActionRouting.ROUTE_MOMENT,
            )

            BotanicalGlanceTheme(snapshot = snapshot) { palette ->
                PolaroidPostcardContent(
                    snapshot = snapshot,
                    avatarBitmap = avatarBitmap,
                    postcardBitmap = postcardBitmap,
                    palette = palette,
                    primaryIntent = primaryIntent,
                    openMomentIntent = openMomentIntent,
                )
            }
        }
    }

    @Composable
    private fun PolaroidPostcardContent(
        snapshot: WidgetDisplaySnapshot,
        avatarBitmap: Bitmap?,
        postcardBitmap: Bitmap?,
        palette: BotanicalGlancePalette,
        primaryIntent: Intent,
        openMomentIntent: Intent,
    ) {
        val postmarkCity = snapshot.latestPostcardCity
            .ifBlank { snapshot.companionCity }
            .ifBlank { snapshot.roleName }
        val postmarkPlace = snapshot.latestPostcardPlace
            .takeIf { it.isNotBlank() && !it.equals(postmarkCity, ignoreCase = true) }
            .orEmpty()
        val weatherPart = snapshot.latestPostcardWeather
            .ifBlank { snapshot.companionWeatherLabel }
        val porchPrefix = if (snapshot.latestPostcardPorchLightOn) "🕯️ " else "📮 "
        val postmarkLine = listOf("$porchPrefix$postmarkCity", postmarkPlace, weatherPart, snapshot.formattedCompanionTemp())
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val captionLine = snapshot.latestPostcardCaption
            .ifBlank { snapshot.shortQuote }
            .ifBlank { "把今天的光影寄进桌面拍立得。" }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(palette.bgColor)
                .cornerRadius(BotanicalRadius.Stage)
                .clickable(actionStartActivity(primaryIntent))
                .padding(12.dp),
        ) {
            // Polaroid inner cream card frame
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
                    .background(palette.cardColor)
                    .cornerRadius(BotanicalRadius.SubCard)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (postcardBitmap != null) {
                        Image(
                            provider = ImageProvider(postcardBitmap),
                            contentDescription = "${snapshot.roleName}的明信片照片",
                            contentScale = ContentScale.Crop,
                            modifier = GlanceModifier
                                .size(width = 52.dp, height = 40.dp)
                                .cornerRadius(8.dp),
                        )
                    } else {
                        WidgetAvatarBadge(
                            avatarBitmap = avatarBitmap,
                            moodEmoji = snapshot.moodEmoji,
                            roleName = snapshot.roleName,
                            palette = palette,
                            sizeDp = 36.dp,
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(10.dp))
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = postmarkLine,
                            style = TextStyle(
                                color = palette.accentInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        Text(
                            text = "${snapshot.roleName}的时光明信片",
                            style = TextStyle(
                                color = palette.primaryInk,
                                fontSize = 14.sp,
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
                            .clickable(actionRunCallback<RefreshCompanionWidgetAction>())
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "↻",
                            style = TextStyle(
                                color = palette.accentInk,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }
                }

                Spacer(modifier = GlanceModifier.height(8.dp))

                Text(
                    text = "「$captionLine」",
                    style = TextStyle(
                        color = palette.primaryInk,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 2,
                )
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = snapshot.syncLabel().ifBlank { "轻点翻看完整时光手记" },
                    style = TextStyle(
                        color = palette.secondaryInk,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight(),
                )
                Spacer(modifier = GlanceModifier.width(8.dp))
                Column(
                    modifier = GlanceModifier
                        .background(palette.accentBg)
                        .cornerRadius(BotanicalRadius.SubCard)
                        .clickable(actionStartActivity(openMomentIntent))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "寄此刻",
                        style = TextStyle(
                            color = palette.accentOnBg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

class CompanionPostcardWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CompanionPostcardWidget()
}
