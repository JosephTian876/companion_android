package com.companion.space.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.StepsSource
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.model.TourFogProgressCalculator
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.feature.home.HealthSummaryStatusCard
import com.companion.space.feature.home.LocationStatusCard
import com.companion.space.feature.home.NowPlayingStatusCard
import com.companion.space.feature.map.DualCityTileMapCanvas
import com.companion.space.feature.map.LatLngPoint
import com.companion.space.feature.map.MapTopGpsHudBar
import com.companion.space.feature.map.MapTopSegment
import com.companion.space.feature.map.UnifiedLocationHeaderBar
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionSpaceTheme

/**
 * Debug-only visual verification previews rendering REAL production composables for:
 * - Equal-height 2-col Home Bento row (Bilibili background audio + 39-step Health card)
 * - Harmonized LocationStatusCard CTA pills (42.dp matching height) & feedback toast gutter
 * - Clean DualCityTileMapCanvas (zero black bottom-left bar) & MapTopGpsHudBar (zero gray fade box)
 */
@Preview(name = "V9HomeBentoLight", widthDp = 390, heightDp = 640, showBackground = true)
@Composable
fun PreviewV9HomeBentoLight() {
    V9HomeBentoPreviewContent(isDark = false)
}

@Preview(name = "V9HomeBentoDark", widthDp = 390, heightDp = 640, showBackground = true)
@Composable
fun PreviewV9HomeBentoDark() {
    V9HomeBentoPreviewContent(isDark = true)
}

@Preview(name = "V9MapCanvasAndHudLight", widthDp = 390, heightDp = 460, showBackground = true)
@Composable
fun PreviewV9MapCanvasAndHudLight() {
    V9MapCanvasAndHudPreviewContent(isDark = false)
}

@Preview(name = "V9MapCanvasAndHudDark", widthDp = 390, heightDp = 460, showBackground = true)
@Composable
fun PreviewV9MapCanvasAndHudDark() {
    V9MapCanvasAndHudPreviewContent(isDark = true)
}

@Composable
private fun V9HomeBentoPreviewContent(isDark: Boolean) {
    CompanionSpaceTheme(themeMode = if (isDark) ThemeMode.DARK else ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        val nowMs = System.currentTimeMillis()
        val snapshot = LocationSnapshot(
            available = true,
            latitude = 31.2304,
            longitude = 121.4737,
            addressPrecision = "district",
            accuracyM = 50.0,
            effectivePromptPreview = "示例省·示范市·长宁区",
            capturedAt = (nowMs - 15_000L) / 1000.0,
        )
        val telemetry = LocationLiveTelemetry(
            accuracyMeters = 50f,
            satellitesUsed = 57,
            lastSyncedAtMs = nowMs - 15_000L,
            isVpnConnected = true,
            isOnline = true,
        )
        val nowPlaying = NowPlayingInfo(
            title = "官方“外挂”！自瞄辅助黑科技解析",
            artist = "兵器工业集团·后台听视频",
            app = "B站",
            isPlaying = !isDark,
        )
        val healthSummary = HealthSummarySnapshot(
            todaySteps = 39,
            stepsSource = StepsSource.MERGED,
            syncState = HealthSyncState.READY,
        )
        val fogProgress = TourFogProgressCalculator.compute(
            steps = 39,
            serverMilestones = TourFogProgressCalculator.DEFAULT_MILESTONES,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background)))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LocationStatusCard(
                roleName = "冬马和纱",
                snapshot = snapshot,
                telemetry = telemetry,
                settings = PrivacySettings(locationSharingEnabled = true),
                isSharingActive = true,
                isUploadingLocation = false,
                hasLocationPermission = true,
                travelState = TravelLiveSnapshot(),
                onUploadLocationNow = {},
                onOpenTravelSheet = {},
                onOpenMapScene = {},
                onClick = {},
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NowPlayingStatusCard(
                    enabled = true,
                    hasNotificationListenerPermission = true,
                    nowPlaying = nowPlaying,
                    onClick = {},
                    equalizeHeight = true,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                HealthSummaryStatusCard(
                    enabled = true,
                    summary = healthSummary,
                    tourFogProgress = fogProgress,
                    onClick = {},
                    equalizeHeight = true,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }

            GlassCard(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                containerColor = colors.coralAlertSoft,
                borderColor = colors.coralAlertBorder,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "已上报定位：已共享当前位置 · 31.23°N, 121.47°E (±5m)",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionPill(
                        text = "知道了",
                        onClick = {},
                        containerColor = colors.frostedCard,
                        borderColor = colors.coralAlertBorder,
                        contentColor = colors.accentPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun V9MapCanvasAndHudPreviewContent(isDark: Boolean) {
    CompanionSpaceTheme(themeMode = if (isDark) ThemeMode.DARK else ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        val nowMs = System.currentTimeMillis()
        val snapshot = LocationSnapshot(
            available = true,
            latitude = 31.2304,
            longitude = 121.4737,
            addressPrecision = "district",
            accuracyM = 50.0,
            capturedAt = (nowMs - 65_000L) / 1000.0,
        )
        val telemetry = LocationLiveTelemetry(
            accuracyMeters = 50f,
            satellitesUsed = 51,
            lastSyncedAtMs = nowMs - 65_000L,
            isVpnConnected = true,
            isOnline = true,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background))),
        ) {
            UnifiedLocationHeaderBar(
                selectedSegment = MapTopSegment.MAP,
                onSelectSegment = {},
                precision = "district",
                isSharingActive = true,
                isStealthActive = false,
                onOpenPrivacySheet = {},
                isLiveEarthActive = false,
                canUseLiveEarth = true,
                onToggleEarthCard = {},
                showEarthMenu = false,
                onOpenEarthMenu = {},
                onDismissEarthMenu = {},
                onForceRefreshEarth = {},
                onOpenTravelPlanSheet = {},
                showCompactGpsPill = false,
                isGpsHudExpanded = false,
                gpsTelemetry = telemetry,
                gpsSnapshot = snapshot,
                isUploadingLocation = false,
                onToggleGpsHud = {},
            )
            MapTopGpsHudBar(
                telemetry = telemetry,
                snapshot = snapshot,
                isUploading = false,
                isStealthActive = false,
                onUploadLocationNow = {},
                onOpenPrivacySheet = {},
            )
            HorizontalDivider(color = colors.hairlineRim.copy(alpha = 0.7f), thickness = 0.75.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                GlassCard(contentPadding = PaddingValues(16.dp)) {
                    DualCityTileMapCanvas(
                        roleName = "冬马和纱",
                        companionAvatarUrl = "",
                        customAvatarPath = "",
                        userPoint = LatLngPoint(31.2304, 121.4737),
                        companionPoint = LatLngPoint(48.2082, 16.3738),
                        gatewayBaseUrl = null,
                        pairingId = "demo",
                        allowExternalTiles = false,
                        tileLoader = null,
                        showOpenEarthPill = true,
                        onOpenLiveEarth = {},
                    )
                }
            }
        }
    }
}
