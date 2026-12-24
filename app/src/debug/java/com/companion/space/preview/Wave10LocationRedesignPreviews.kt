package com.companion.space.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.CompanionWeather
import com.companion.space.core.model.GeoPoint
import com.companion.space.core.model.IndoorDoorwaySpec
import com.companion.space.core.model.IndoorFloorLayout
import com.companion.space.core.model.IndoorFurnitureItem
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.IndoorSpaceLayout
import com.companion.space.core.model.IndoorWindowSpec
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapStoryArc
import com.companion.space.core.model.MapStoryChapter
import com.companion.space.core.model.ThemeMode
import com.companion.space.feature.map.DualCityFallbackCanvas
import com.companion.space.feature.map.IndoorFloorplanCanvas
import com.companion.space.feature.map.MapStoryArcStrip
import com.companion.space.feature.map.MapTopSegment
import com.companion.space.feature.map.UnifiedLocationHeaderBar
import com.companion.space.feature.map.WindowPeerAtmosphereCard
import com.companion.space.ui.components.CardHeaderRhythmSpec
import com.companion.space.ui.components.CompactCircleIconButton
import com.companion.space.ui.components.FloatingNavIsland
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionSpaceTheme

/**
 * High-resolution 390x844 Light & Dark Jetpack Compose visual verification previews for Wave 10
 * Location Tab Redesign (图 1 Indoor, 图 2 Scene, 图 3 Map) rendering REAL production composables.
 */
@Preview(name = "Wave10IndoorLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewWave10IndoorLight() {
    Wave10IndoorPreviewContent(isDark = false)
}

@Preview(name = "Wave10IndoorDark", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewWave10IndoorDark() {
    Wave10IndoorPreviewContent(isDark = true)
}

@Preview(name = "Wave10SceneLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewWave10SceneLight() {
    Wave10ScenePreviewContent(isDark = false)
}

@Preview(name = "Wave10SceneDark", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewWave10SceneDark() {
    Wave10ScenePreviewContent(isDark = true)
}

@Preview(name = "Wave10MapLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewWave10MapLight() {
    Wave10MapPreviewContent(isDark = false)
}

@Preview(name = "Wave10MapDark", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewWave10MapDark() {
    Wave10MapPreviewContent(isDark = true)
}

private fun sampleTelemetry(): Pair<LocationLiveTelemetry, LocationSnapshot> {
    val nowMs = System.currentTimeMillis()
    val snap = LocationSnapshot(
        available = true,
        latitude = 31.2304,
        longitude = 121.4737,
        addressPrecision = "district",
        accuracyM = 6.0,
        effectivePromptPreview = "上海市·长宁区",
        capturedAt = (nowMs - 10_000L) / 1000.0,
    )
    val telemetry = LocationLiveTelemetry(
        accuracyMeters = 6f,
        satellitesUsed = 12,
        lastSyncedAtMs = nowMs - 10_000L,
        isVpnConnected = true,
        isOnline = true,
    )
    return telemetry to snap
}

private fun samplePresence(): CompanionPresence = CompanionPresence(
    roleName = "冬马和纱",
    worldName = "双城纪",
    localCity = "维也纳",
    userCity = "上海",
    placeName = "维也纳公寓",
    room = "卧室",
    localTimeDisplay = "06:17",
    moodLabel = "平静",
    distanceKm = 8493.0,
    companionCoords = GeoPoint(latitude = 48.2082, longitude = 16.3738),
    weather = CompanionWeather(
        label = "晴",
        condition = "clear",
        weatherCode = 0,
        temperatureC = 6.0,
        isNight = false,
    ),
    shortQuote = "冬马和纱正在卧室里安静睡眠中，被子微微拢着肩头，窗外维也纳清晨的风轻轻拂过林荫道。",
)

private fun sampleRealStoryArc(): MapStoryArc = MapStoryArc(
    arcId = "arc_vienna_tokyo_piano",
    title = "维也纳至东京的琴音之旅",
    subtitle = "第 1/4 幕 · 礼堂的告别",
    currentIndex = 0,
    chapters = listOf(
        MapStoryChapter(
            index = 0,
            title = "礼堂的告别",
            placeName = "金色大厅",
            vignette = "清晨微光穿过纱帘，曲谱静静合在床头柜旁，只等醒来再弹最后一遍安可。",
            completed = false,
            current = true,
        ),
        MapStoryChapter(
            index = 1,
            title = "咖啡馆小憩",
            placeName = "中央咖啡馆",
            vignette = "在靠窗的木桌前写下东京演出的曲目顺序。",
        ),
        MapStoryChapter(
            index = 2,
            title = "越洋航班",
            placeName = "维也纳机场",
            vignette = "把琴谱收进随身手提袋，舷窗外云层渐亮。",
        ),
        MapStoryChapter(
            index = 3,
            title = "东京重逢",
            placeName = "东京帝国酒店",
            vignette = "推开高层窗帘，远方灯海与琴声一起亮起。",
        ),
    ),
)

private fun sampleViennaIndoorSpaces(): List<IndoorSpaceLayout> {
    val viennaRooms = listOf(
        IndoorRoomLayout(
            id = "music_room",
            name = "琴房",
            x = 0.04f,
            y = 0.05f,
            width = 0.50f,
            height = 0.50f,
            kind = "music",
            flooring = "herringbone",
            description = "三角钢琴、乐谱架与落地高窗",
            furniture = listOf("三角钢琴", "琴凳", "乐谱架", "落地灯"),
            furnitureItems = listOf(
                IndoorFurnitureItem(type = "piano", label = "三角钢琴", x = 0.12f, y = 0.16f, width = 0.24f, height = 0.22f),
                IndoorFurnitureItem(type = "lamp", label = "落地灯", x = 0.44f, y = 0.12f, width = 0.05f, height = 0.07f),
            ),
            windows = listOf(IndoorWindowSpec(x = 0.14f, y = 0.05f, lengthNorm = 0.28f, side = "top")),
            doorways = listOf(IndoorDoorwaySpec(x = 0.54f, y = 0.36f, orientation = "right", radiusNorm = 0.06f)),
        ),
        IndoorRoomLayout(
            id = "bedroom",
            name = "卧室",
            x = 0.56f,
            y = 0.05f,
            width = 0.40f,
            height = 0.48f,
            kind = "bedroom",
            flooring = "oak_plank",
            description = "松软羽绒被、暖黄床头灯与浅色纱帘",
            furniture = listOf("双人床", "床头柜", "床头灯", "衣柜"),
            furnitureItems = listOf(
                IndoorFurnitureItem(type = "bed", label = "双人床", x = 0.64f, y = 0.16f, width = 0.24f, height = 0.22f),
                IndoorFurnitureItem(type = "lamp", label = "床头灯", x = 0.89f, y = 0.16f, width = 0.04f, height = 0.06f),
            ),
            windows = listOf(IndoorWindowSpec(x = 0.64f, y = 0.05f, lengthNorm = 0.22f, side = "top")),
        ),
        IndoorRoomLayout(
            id = "balcony",
            name = "阳台",
            x = 0.04f,
            y = 0.57f,
            width = 0.32f,
            height = 0.38f,
            kind = "balcony",
            flooring = "slate_tile",
            description = "铸铁栏杆、常春藤花架与维也纳晨风",
            furniture = listOf("藤椅", "绿植"),
        ),
        IndoorRoomLayout(
            id = "kitchen",
            name = "餐厨",
            x = 0.38f,
            y = 0.57f,
            width = 0.58f,
            height = 0.38f,
            kind = "kitchen",
            flooring = "terrazzo",
            description = "实木餐桌、手冲咖啡壶与暖光吊灯",
            furniture = listOf("餐桌", "手冲壶", "橱柜"),
        ),
    )
    return listOf(
        IndoorSpaceLayout(
            id = "vienna_apt_3f",
            name = "维也纳公寓·3F",
            placeId = "place_vienna_apt",
            subtitle = "内城区老式石砌公寓，推窗可见梧桐林荫道",
            exteriorLabel = "窗外林荫道",
            backdropMode = "vector",
            viewboxAspectRatio = 1.28f,
            rooms = viennaRooms,
            floors = listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = viennaRooms)),
        ),
        IndoorSpaceLayout(
            id = "tokyo_imperial",
            name = "东京帝国酒店",
            placeId = "place_tokyo_hotel",
            exteriorLabel = "日比谷公园夜景",
            backdropMode = "vector",
            viewboxAspectRatio = 1.32f,
            rooms = viennaRooms.take(2),
            floors = listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = viennaRooms.take(2))),
        ),
        IndoorSpaceLayout(
            id = "cafe_central",
            name = "中央咖啡馆",
            placeId = "place_cafe_central",
            exteriorLabel = "拱廊石板街",
            backdropMode = "vector",
            viewboxAspectRatio = 1.35f,
            rooms = viennaRooms.take(2),
            floors = listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = viennaRooms.take(2))),
        ),
    )
}

private fun sampleSceneState(): MapSceneState = MapSceneState(
    worldId = "w_vienna",
    roleId = "kazusa",
    worldName = "双城纪",
    city = "维也纳",
    placeId = "place_vienna_apt",
    placeName = "维也纳公寓",
    roomId = "bedroom",
    roomName = "卧室",
    floorId = "F1",
    activeSpaceId = "vienna_apt_3f",
    characterMood = "平静",
    weatherLabel = "晴",
    weatherTempC = 6.0,
    weatherCode = 0,
    timeLabel = "06:17",
    narrative = "冬马和纱正在卧室里安静睡眠中，被子微微拢着肩头，窗外维也纳清晨的风轻轻拂过林荫道。",
    companionCoords = GeoPoint(latitude = 48.2082, longitude = 16.3738),
    distanceKm = 8493.0,
    indoorSpaces = sampleViennaIndoorSpaces(),
    storyArc = sampleRealStoryArc(),
)

@Composable
private fun Wave10PreviewChrome(
    isDark: Boolean,
    selectedSegment: MapTopSegment,
    content: @Composable () -> Unit,
) {
    CompanionSpaceTheme(themeMode = if (isDark) ThemeMode.DARK else ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        val (telemetry, snapshot) = sampleTelemetry()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background))),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                UnifiedLocationHeaderBar(
                    selectedSegment = selectedSegment,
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
                    showCompactGpsPill = true,
                    isGpsHudExpanded = false,
                    gpsTelemetry = telemetry,
                    gpsSnapshot = snapshot,
                    isUploadingLocation = false,
                    onToggleGpsHud = {},
                )
                HorizontalDivider(color = colors.hairlineRim.copy(alpha = 0.7f), thickness = 0.75.dp)
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }

            FloatingNavIsland(
                selectedTab = MainTab.MAP,
                onSelectTab = {},
                onHaptic = {},
                tabs = MainTab.FULL_MAP_TABS,
                enableBackdropBlur = false,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun Wave10IndoorPreviewContent(isDark: Boolean) {
    val scene = sampleSceneState()
    Wave10PreviewChrome(isDark = isDark, selectedSegment = MapTopSegment.INDOOR) {
        val colors = BotanicalTheme.colors
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            GlassCard(
                containerColor = colors.frostedCardStrong,
                cornerRadius = BotanicalRadius.Stage,
                contentPadding = PaddingValues(14.dp),
            ) {
                IndoorFloorplanCanvas(
                    roleName = "冬马和纱",
                    companionAvatarUrl = "",
                    customAvatarPath = "",
                    currentRoomName = scene.roomName,
                    currentRoomId = scene.roomId,
                    currentFloorId = scene.floorId,
                    activeSpaceId = scene.activeSpaceId,
                    liveSceneCaption = scene.narrative,
                    spaces = scene.indoorSpaces,
                    fallbackBackdropUrl = "",
                    isBusy = false,
                    onInviteToRoom = { _, _ -> },
                    timeLabel = scene.timeLabel,
                    weatherLabel = scene.weatherLabel,
                    weatherTempC = scene.weatherTempC,
                    headerTrailingAction = {
                        CompactCircleIconButton(onClick = {}) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新空间",
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(CardHeaderRhythmSpec.CircleIconGlyphSize),
                            )
                        }
                    },
                    onOpenQuickChat = {},
                )
            }
        }
    }
}

@Composable
private fun Wave10ScenePreviewContent(isDark: Boolean) {
    val presence = samplePresence()
    val scene = sampleSceneState()
    Wave10PreviewChrome(isDark = isDark, selectedSegment = MapTopSegment.SCENE) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WindowPeerAtmosphereCard(
                roleName = "冬马和纱",
                presence = presence,
                customAvatarPath = "",
                scene = scene,
                isSceneLoading = false,
                isSendingMicroInteraction = false,
                lastMicroInteractionFeedback = null,
                onRefreshScene = {},
                onSendMicroInteraction = {},
                onOpenIndoor = {},
                onOpenQuickChat = {},
            )
            scene.storyArc?.let { realArc ->
                MapStoryArcStrip(arc = realArc)
            }
        }
    }
}

@Composable
private fun Wave10MapPreviewContent(isDark: Boolean) {
    val presence = samplePresence()
    val scene = sampleSceneState()
    val (_, snapshot) = sampleTelemetry()
    Wave10PreviewChrome(isDark = isDark, selectedSegment = MapTopSegment.MAP) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DualCityFallbackCanvas(
                roleName = "冬马和纱",
                presence = presence,
                locationSnapshot = snapshot,
                todayTrail = emptyList(),
                sceneState = scene,
                isPaired = true,
                hasCompletedInitialSync = true,
                locationSharingEnabled = true,
                isStealthActive = false,
                hasLocationPermission = true,
                showOpenEarthPill = true,
                showRefreshLiveMapChip = false,
            )
        }
    }
}
