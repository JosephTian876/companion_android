package com.companion.space.feature.map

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.LocationTrailDeduplicator
import com.companion.space.core.location.ThreeTierReverseGeocoder
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GeofenceTransitionRecord
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.SavedPlace
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class MapVisualSubView(val label: String) {
    MAP_OVERVIEW("地图视野"),
    LOCAL_RADAR("附近雷达"),
}

enum class CompanionLocationModeKind {
    UNPAIRED,
    SYNCING,
    DUAL_CITY,
    SAME_CITY,
    VIRTUAL_WORLD,
}

data class DualCityHeaderState(
    val title: String,
    val subtitle: String,
    val badgeText: String,
    val companionStatusText: String,
    val showRefreshAction: Boolean,
    val modeKind: CompanionLocationModeKind = CompanionLocationModeKind.SYNCING,
)

data class UserLocationDisplayState(
    val text: String,
    val subtitle: String = "",
    val needsPermissionAction: Boolean = false,
)

private fun normalizeCityForComparison(raw: String): String =
    raw.trim()
        .removeSuffix("市")
        .removeSuffix("地区")
        .removeSuffix("自治州")
        .trim()
        .lowercase()

/**
 * Pure Single-Source-of-Truth resolver for the Location Map card header & companion status.
 * Dynamically adapts copy to real context (ZERO hardcoded "双城陪伴" assumptions!):
 * - Unpaired → `陪伴地图 · 配对后开启`
 * - Virtual / custom world (`worldMode` not `"real"` / `"real_earth"`) → `异界同游 · <世界名>`
 * - Syncing → `陪伴地图 · 同步中`
 * - Same real city (matching city name OR distance < 50 km) → `同城相伴` (`<城市> · 同在一座城`)
 * - Different real cities → `双城相伴` (`<你的城市> ↔ <伙伴城市> · <距离>`)
 */
fun resolveDualCityHeaderState(
    isPaired: Boolean,
    roleName: String,
    userCity: String,
    companionCity: String,
    distanceKm: Double?,
    companionWeatherLabel: String,
    companionTempC: Double?,
    companionCoords: LatLngPoint?,
    worldMode: String = "",
    worldName: String = "",
    companionPlaceName: String = "",
    hasCompletedInitialSync: Boolean = false,
): DualCityHeaderState {
    val cleanUserCity = userCity.trim()
    val cleanCompCity = companionCity.trim()
    val cleanWorldMode = worldMode.trim().lowercase()
    val isVirtualWorld = cleanWorldMode.isNotEmpty() &&
        cleanWorldMode != "real" &&
        cleanWorldMode != "real_earth"
    val hasCompanionLocation = companionCoords != null || cleanCompCity.isNotBlank() || companionPlaceName.isNotBlank()

    if (!isPaired) {
        return DualCityHeaderState(
            title = "陪伴地图 · 配对后开启",
            subtitle = "配对陪伴小屋后自动同步伙伴所在世界与天气",
            badgeText = "未配对",
            companionStatusText = "配对后自动同步",
            showRefreshAction = false,
            modeKind = CompanionLocationModeKind.UNPAIRED,
        )
    }

    val companionStatus = when {
        companionWeatherLabel.isNotBlank() -> {
            val temp = companionTempC?.let { " ${it.toInt()}°C" }.orEmpty()
            "$companionWeatherLabel$temp"
        }
        isVirtualWorld && companionPlaceName.isNotBlank() -> companionPlaceName
        companionCoords != null -> String.format(
            Locale.US,
            "%.2f°%s, %.2f°%s",
            kotlin.math.abs(companionCoords.latitude),
            if (companionCoords.latitude >= 0.0) "N" else "S",
            kotlin.math.abs(companionCoords.longitude),
            if (companionCoords.longitude >= 0.0) "E" else "W",
        )
        cleanCompCity.isNotBlank() -> "小屋最近一次近况"
        hasCompletedInitialSync -> "伙伴暂未上报位置"
        else -> "正在同步状态…"
    }

    if (isVirtualWorld) {
        val worldTitle = worldName.trim().ifBlank { "专属世界" }
        val placeHint = companionPlaceName.trim().ifBlank { cleanCompCity }
        val leftLabel = cleanUserCity.ifBlank { "现世" }
        val rightLabel = placeHint.ifBlank { worldTitle }
        return DualCityHeaderState(
            title = "异界同游 · $worldTitle",
            subtitle = "现世 ↔ 异界 · $leftLabel ↔ $rightLabel",
            badgeText = "异界同游",
            companionStatusText = companionStatus,
            showRefreshAction = true,
            modeKind = CompanionLocationModeKind.VIRTUAL_WORLD,
        )
    }

    if (!hasCompanionLocation) {
        if (hasCompletedInitialSync) {
            return DualCityHeaderState(
                title = "陪伴地图 · 待同步位置",
                subtitle = "已连接陪伴小屋，等待${roleName}上报所在城市与天气（点右上角可刷新）",
                badgeText = "已连接",
                companionStatusText = companionStatus,
                showRefreshAction = true,
                modeKind = CompanionLocationModeKind.SYNCING,
            )
        }
        return DualCityHeaderState(
            title = "陪伴地图 · 同步中",
            subtitle = "已连接陪伴小屋，正在同步${roleName}的所在城市与天气",
            badgeText = "已连接",
            companionStatusText = companionStatus,
            showRefreshAction = true,
            modeKind = CompanionLocationModeKind.SYNCING,
        )
    }

    if (cleanUserCity.isBlank() && distanceKm == null) {
        return DualCityHeaderState(
            title = "伙伴位置",
            subtitle = cleanCompCity.ifBlank { companionPlaceName.ifBlank { roleName } },
            badgeText = "距离未知",
            companionStatusText = companionStatus,
            showRefreshAction = true,
            modeKind = CompanionLocationModeKind.DUAL_CITY,
        )
    }
    val normUser = normalizeCityForComparison(cleanUserCity)
    val normComp = normalizeCityForComparison(cleanCompCity)
    val sameCityByName = normUser.isNotEmpty() && normComp.isNotEmpty() &&
        (normUser == normComp || normUser.contains(normComp) || normComp.contains(normUser))
    val sameCityByDistance = distanceKm != null && distanceKm >= 0.0 && distanceKm < 50.0
    val isSameCity = sameCityByName || sameCityByDistance

    val formattedDistance = distanceKm?.takeIf { it.isFinite() && it >= 0.0 }?.let { km ->
        if (km >= 100.0 || kotlin.math.abs(km - kotlin.math.round(km)) < 0.05) {
            "${NumberFormat.getIntegerInstance(Locale.US).format(kotlin.math.round(km).toLong())} km"
        } else {
            String.format(Locale.US, "%.1f km", km)
        }
    }

    if (isSameCity) {
        val sharedCity = cleanCompCity.ifBlank { cleanUserCity }.ifBlank { "同一座城" }
        return DualCityHeaderState(
            title = "同城相伴",
            subtitle = "$sharedCity · 同在一座城",
            badgeText = formattedDistance ?: "同城",
            companionStatusText = companionStatus,
            showRefreshAction = true,
            modeKind = CompanionLocationModeKind.SAME_CITY,
        )
    }

    val leftCity = cleanUserCity.ifBlank { "你的城市" }
    val rightCity = cleanCompCity.ifBlank { "${roleName}所在城市" }
    val distanceBadge = formattedDistance ?: "距离未知"

    return DualCityHeaderState(
        title = "双城相伴",
        subtitle = "$leftCity ↔ $rightCity · $distanceBadge",
        badgeText = distanceBadge,
        companionStatusText = companionStatus,
        showRefreshAction = true,
        modeKind = CompanionLocationModeKind.DUAL_CITY,
    )
}

/**
 * Pure Single-Source-of-Truth resolver for the user's own location copy across BOTH
 * `DualCityFallbackCanvas` and `PrivacyPreviewPanel`:
 * - NEVER shows `"未开启位置共享"` when [locationSharingEnabled] is true OR [latestTrailPoint] exists.
 * - NEVER exposes developer jargon (`"等待地理解析"`).
 */
fun resolveUserLocationDisplayState(
    locationSharingEnabled: Boolean,
    isStealthActive: Boolean,
    hasLocationPermission: Boolean,
    snapshot: LocationSnapshot?,
    latestTrailPoint: LocationTrailPoint? = null,
    savedPlaces: List<SavedPlace> = emptyList(),
): UserLocationDisplayState {
    if (isStealthActive) {
        return UserLocationDisplayState(
            text = "隐身模式中（暂停共享）",
            needsPermissionAction = false,
        )
    }

    val validSnap = snapshot?.takeIf {
        it.available || it.latitude != 0.0 || it.longitude != 0.0 ||
            !ThreeTierReverseGeocoder.isUnresolvedPlaceholder(it.resolvedPreview)
    }

    if (!locationSharingEnabled) {
        return UserLocationDisplayState(
            text = "未开启位置共享",
            needsPermissionAction = false,
        )
    }

    if (!hasLocationPermission) {
        return UserLocationDisplayState(
            text = "需要定位权限（点此授权）",
            needsPermissionAction = true,
        )
    }

    if (validSnap != null) {
        val lat = validSnap.latitude
        val lon = validSnap.longitude
        val sanitized = ThreeTierReverseGeocoder.sanitizeDisplayLabel(
            rawLabel = validSnap.resolvedPreview,
            latitude = lat,
            longitude = lon,
            savedPlaces = savedPlaces,
        )
        val isCoordFallback = sanitized.startsWith("已共享当前位置")
        return UserLocationDisplayState(
            text = sanitized,
            subtitle = if (isCoordFallback) ThreeTierReverseGeocoder.UNRESOLVED_FALLBACK_SUBTITLE else "",
            needsPermissionAction = false,
        )
    }

    if (latestTrailPoint != null) {
        val sanitized = ThreeTierReverseGeocoder.sanitizeDisplayLabel(
            rawLabel = latestTrailPoint.addressLabel,
            latitude = latestTrailPoint.latitude,
            longitude = latestTrailPoint.longitude,
            savedPlaces = savedPlaces,
        )
        val isCoordFallback = sanitized.startsWith("已共享当前位置")
        return UserLocationDisplayState(
            text = "上次记录 · $sanitized",
            subtitle = if (isCoordFallback) ThreeTierReverseGeocoder.UNRESOLVED_FALLBACK_SUBTITLE else "",
            needsPermissionAction = false,
        )
    }

    return UserLocationDisplayState(
        text = "正在获取当前位置…",
        needsPermissionAction = false,
    )
}

/**
 * Native botanical Dual-City interactive tile-backed world map card, Local Companion Radar view,
 * daily distance / point / stay stats summary, and Arrival/Departure Event Timeline.
 */
@Composable
fun DualCityFallbackCanvas(
    roleName: String,
    presence: CompanionPresence,
    locationSnapshot: LocationSnapshot?,
    todayTrail: List<LocationTrailPoint>,
    sceneState: MapSceneState? = null,
    savedPlaces: List<SavedPlace> = emptyList(),
    geofenceEvents: List<GeofenceTransitionRecord> = emptyList(),
    isPaired: Boolean = false,
    hasCompletedInitialSync: Boolean = false,
    locationSharingEnabled: Boolean = false,
    isStealthActive: Boolean = false,
    hasLocationPermission: Boolean = true,
    customAvatarPath: String = "",
    gatewayBaseUrl: String? = null,
    pairingId: String = "",
    allowExternalTiles: Boolean = false,
    tileLoader: DualCityTileLoader? = null,
    showOpenEarthPill: Boolean = false,
    showRefreshLiveMapChip: Boolean = false,
    requestedSubView: String? = null,
    onConsumeRequestedSubView: () -> Unit = {},
    onOpenLiveEarth: () -> Unit = {},
    onOpenIndoorStage: () -> Unit = {},
    onRefreshLiveMap: () -> Unit = {},
    onRefreshPresence: () -> Unit = {},
    onRequestLocationPermission: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    var subView by remember { mutableStateOf(MapVisualSubView.MAP_OVERVIEW) }
    var highlightedEventId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(requestedSubView) {
        when (requestedSubView) {
            "radar" -> {
                subView = MapVisualSubView.LOCAL_RADAR
                onConsumeRequestedSubView()
            }
            "trail" -> {
                subView = MapVisualSubView.MAP_OVERVIEW
                onConsumeRequestedSubView()
            }
        }
    }

    val latestTrailPoint = todayTrail.firstOrNull()
    val userPoint = remember(locationSnapshot, locationSharingEnabled, isStealthActive, hasLocationPermission) {
        val snap = locationSnapshot?.takeIf {
            locationSharingEnabled && !isStealthActive && hasLocationPermission && it.available
        }
        if (snap != null && (snap.latitude != 0.0 || snap.longitude != 0.0)) {
            LatLngPoint(snap.latitude, snap.longitude)
        } else null
    }
    val companionPoint = remember(presence.companionCoords, sceneState?.companionCoords) {
        (presence.companionCoords ?: sceneState?.companionCoords)?.let { LatLngPoint(it.latitude, it.longitude) }
    }

    val userCity = if (userPoint == null) "" else presence.userCity.ifBlank {
        locationSnapshot?.resolvedAmap?.city?.ifBlank { null } ?: ""
    }
    val companionCity = presence.localCity.trim().ifBlank { sceneState?.city?.trim().orEmpty() }
    val resolvedWorldMode = sceneState?.worldMode?.takeIf { it.isNotBlank() && it != "real_earth" }
        ?: presence.worldMode.ifBlank { sceneState?.worldMode.orEmpty() }
    val resolvedWorldName = sceneState?.worldName?.ifBlank { presence.worldName } ?: presence.worldName
    val resolvedPlaceName = sceneState?.placeName?.ifBlank { presence.placeName } ?: presence.placeName
    val resolvedWeatherLabel = presence.weather.label.ifBlank { sceneState?.weatherLabel.orEmpty() }
    val resolvedWeatherTemp = presence.weather.temperatureC ?: sceneState?.weatherTempC
    val resolvedDistanceKm = (presence.distanceKm ?: sceneState?.distanceKm)
        ?.takeIf { userPoint != null && it.isFinite() && it >= 0.0 }

    val headerState = remember(
        isPaired,
        roleName,
        userCity,
        companionCity,
        resolvedDistanceKm,
        resolvedWeatherLabel,
        resolvedWeatherTemp,
        companionPoint,
        resolvedWorldMode,
        resolvedWorldName,
        resolvedPlaceName,
        hasCompletedInitialSync,
    ) {
        resolveDualCityHeaderState(
            isPaired = isPaired,
            roleName = roleName,
            userCity = userCity,
            companionCity = companionCity,
            distanceKm = resolvedDistanceKm,
            companionWeatherLabel = resolvedWeatherLabel,
            companionTempC = resolvedWeatherTemp,
            companionCoords = companionPoint,
            worldMode = resolvedWorldMode,
            worldName = resolvedWorldName,
            companionPlaceName = resolvedPlaceName,
            hasCompletedInitialSync = hasCompletedInitialSync,
        )
    }

    val userLocationDisplay = remember(
        locationSharingEnabled,
        isStealthActive,
        hasLocationPermission,
        locationSnapshot,
        latestTrailPoint,
        savedPlaces,
    ) {
        resolveUserLocationDisplayState(
            locationSharingEnabled = locationSharingEnabled,
            isStealthActive = isStealthActive,
            hasLocationPermission = hasLocationPermission,
            snapshot = locationSnapshot,
            latestTrailPoint = latestTrailPoint,
            savedPlaces = savedPlaces,
        )
    }

    val totalDistanceMeters = remember(todayTrail) {
        LocationStatsAndRadarMath.computeDailyTrailDistanceMeters(todayTrail)
    }
    var liveNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            liveNowMs = System.currentTimeMillis()
        }
    }
    val liveStaySeconds = LocationStatsAndRadarMath.computeLiveStaySeconds(
        snapshot = locationSnapshot,
        latestTrail = latestTrailPoint,
        nowMs = liveNowMs,
    )
    val latestHomeArrival = remember(geofenceEvents) {
        geofenceEvents.firstOrNull()?.takeIf {
            it.eventType == "enter" && it.placeKind.equals("home", ignoreCase = true)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Dual-City Arc vs Local Radar Sub-switcher + optional subtle "刷新实景地图" chip
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem(MapVisualSubView.MAP_OVERVIEW, MapVisualSubView.MAP_OVERVIEW.label, Icons.Rounded.Public),
                    SegmentedTabItem(MapVisualSubView.LOCAL_RADAR, MapVisualSubView.LOCAL_RADAR.label, Icons.Rounded.Radar),
                ),
                selectedValue = subView,
                onSelect = { subView = it },
                modifier = Modifier.weight(1f),
            )
            if (showRefreshLiveMapChip) {
                Surface(
                    onClick = onRefreshLiveMap,
                    shape = CircleShape,
                    color = colors.accentSoft,
                    border = BorderStroke(1.dp, colors.accentBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "重试实景地球",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "重试地球",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            } else if (showOpenEarthPill) {
                Surface(
                    onClick = onOpenLiveEarth,
                    shape = CircleShape,
                    color = colors.accentSoft,
                    border = BorderStroke(1.dp, colors.accentBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = "切换实景地球",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "实景地球",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        if (latestHomeArrival != null) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colors.warmLampSoft,
                border = BorderStroke(1.dp, colors.warmLampBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = null,
                        tint = colors.warmLamp,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "到家了 · 欢迎回到「${latestHomeArrival.placeName}」，已自动切换省电模式",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                    )
                }
            }
        }

        if (subView == MapVisualSubView.LOCAL_RADAR) {
            LocalCompanionRadarCard(
                currentSnapshot = locationSnapshot,
                savedPlaces = savedPlaces,
            )
        } else {
            GlassCard(
                cornerRadius = BotanicalRadius.Stage,
                contentPadding = PaddingValues(18.dp),
                containerColor = colors.frostedCardStrong,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = headerState.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = headerState.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (headerState.showRefreshAction) {
                            IconButton(
                                onClick = onRefreshPresence,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "刷新地图状态",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.accentSoft)
                                .border(1.dp, colors.accentBorder, CircleShape)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = headerState.badgeText,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (headerState.modeKind == CompanionLocationModeKind.VIRTUAL_WORLD) {
                    // Virtual / Custom World Map Canvas (uploaded raster map or stylized vector nodes — NEVER a fake real-earth flight arc!)
                    VirtualWorldMapCanvas(
                        worldName = resolvedWorldName,
                        roleName = roleName,
                        companionAvatarUrl = presence.avatarUrl,
                        customAvatarPath = customAvatarPath,
                        worldMapImageUrl = sceneState?.worldMapImageUrl.orEmpty(),
                        terrainStyle = sceneState?.terrainStyle.orEmpty().ifBlank { "coastal" },
                        nodes = sceneState?.virtualNodes.orEmpty(),
                        routes = sceneState?.virtualRoutes.orEmpty(),
                        currentPlaceId = sceneState?.placeId.orEmpty(),
                        showOpenLiveMapPill = showOpenEarthPill,
                        onOpenLiveMap = onOpenLiveEarth,
                        onOpenIndoorStage = onOpenIndoorStage,
                    )
                } else {
                    // REAL Interactive Zero-Key Tile-Backed World Map Canvas
                    DualCityTileMapCanvas(
                        roleName = roleName,
                        companionAvatarUrl = presence.avatarUrl,
                        customAvatarPath = customAvatarPath,
                        userPoint = userPoint,
                        companionPoint = companionPoint,
                        gatewayBaseUrl = gatewayBaseUrl,
                        pairingId = pairingId,
                        allowExternalTiles = allowExternalTiles,
                        tileLoader = tileLoader,
                        showOpenEarthPill = showOpenEarthPill,
                        onOpenLiveEarth = onOpenLiveEarth,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "你的位置",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = userLocationDisplay.text,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.Medium,
                                textDecoration = if (userLocationDisplay.needsPermissionAction) {
                                    TextDecoration.Underline
                                } else {
                                    TextDecoration.None
                                },
                            ),
                            color = if (userLocationDisplay.needsPermissionAction) {
                                colors.accentPrimary
                            } else {
                                colors.textPrimary
                            },
                            modifier = if (userLocationDisplay.needsPermissionAction) {
                                Modifier.clickable(onClick = onRequestLocationPermission)
                            } else {
                                Modifier
                            },
                        )
                        if (userLocationDisplay.subtitle.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = userLocationDisplay.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textTertiary,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        val companionLocHeader = when {
                            headerState.modeKind == CompanionLocationModeKind.VIRTUAL_WORLD -> {
                                val placeLabel = resolvedPlaceName.ifBlank { companionCity }.ifBlank { resolvedWorldName }
                                if (placeLabel.isNotBlank()) "${roleName}在$placeLabel" else "${roleName}所在世界"
                            }
                            companionCity.isNotBlank() -> "${roleName}在$companionCity"
                            else -> "${roleName}所在位置"
                        }
                        Text(
                            text = companionLocHeader,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = headerState.companionStatusText,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                        )
                    }
                }
            }
        }

        // Daily Stats + Arrival/Departure Event Timeline + Today Trail Card
        GlassCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Timeline,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "今日足迹与进出记录",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 3-column Daily Stats strip (移动距离 / 记录点 / 最近停留)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DailyStatTile(
                    label = "移动距离",
                    value = LocationStatsAndRadarMath.formatDistanceCompact(totalDistanceMeters),
                    modifier = Modifier.weight(1f),
                )
                DailyStatTile(
                    label = "记录点",
                    value = "${todayTrail.size} 个",
                    modifier = Modifier.weight(1f),
                )
                DailyStatTile(
                    label = "最近停留",
                    value = LocationStatsAndRadarMath.formatStayDuration(liveStaySeconds),
                    modifier = Modifier.weight(1f),
                )
            }

            val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

            if (geofenceEvents.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "常用地点到达 / 离开时间线",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    geofenceEvents.take(8).forEach { ev ->
                        val isEnter = ev.eventType.equals("enter", ignoreCase = true)
                        val selected = highlightedEventId == ev.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(if (selected) colors.accentSoft else colors.surfaceElevated)
                                .border(
                                    1.dp,
                                    if (selected) colors.accentPrimary else colors.hairlineRim,
                                    MaterialTheme.shapes.small,
                                )
                                .clickable { highlightedEventId = if (selected) null else ev.id }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (isEnter) Icons.Rounded.Login else Icons.Rounded.Logout,
                                contentDescription = null,
                                tint = if (isEnter) colors.success else colors.warmLamp,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = timeFmt.format(Date(ev.occurredAtMs)),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                            )
                            Text(
                                text = "${if (isEnter) "进入" else "离开"}「${ev.placeName}」",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            if (todayTrail.isEmpty()) {
                Text(
                    text = when {
                        locationSharingEnabled && !hasLocationPermission ->
                            "请先授予定位权限，授权后将自动开始记录今日足迹（仅保存在本机空间）。"
                        locationSharingEnabled ->
                            "已开启位置共享，正在获取今日首条足迹（轨迹仅保存在本机空间）。"
                        else ->
                            "今日暂无足迹记录。开启位置共享后，轨迹仅保存在本机空间。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                val collapsedTrail = remember(todayTrail, savedPlaces) {
                    LocationTrailDeduplicator.collapseConsecutiveTrailPoints(
                        pointsNewestFirst = todayTrail,
                        savedPlaces = savedPlaces,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    collapsedTrail.take(6).forEach { span ->
                        val startStr = timeFmt.format(Date(span.startAtMs))
                        val endStr = timeFmt.format(Date(span.endAtMs))
                        val timeLabel = if (span.pointCount > 1 && startStr != endStr) {
                            "$startStr–$endStr"
                        } else {
                            endStr
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentPrimary),
                            )
                            Text(
                                text = timeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Text(
                                text = span.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.accentPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            softWrap = false,
        )
    }
}
