package com.companion.space.feature.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.companion.space.core.model.IndoorDoorwaySpec
import com.companion.space.core.model.IndoorFloorLayout
import com.companion.space.core.model.IndoorFurnitureItem
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.IndoorSpaceLayout
import com.companion.space.core.model.IndoorWindowSpec
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.theme.BotanicalTheme
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure universal cozy modern apartment fallback layout (ZERO hardcoded personal cities/lore)
 * used ONLY when the PC `map_companion` plugin is genuinely offline or not installed.
 */
object IndoorFloorplanModels {
    fun defaultCozyApartment(): IndoorSpaceLayout {
        val rooms = listOf(
            IndoorRoomLayout(
                id = "living",
                name = "客厅",
                x = 0.04f,
                y = 0.06f,
                width = 0.50f,
                height = 0.50f,
                kind = "living",
                flooring = "oak_plank",
                description = "柔软沙发、原木茶几与窗边落地灯",
                furniture = listOf("沙发", "茶几", "落地灯", "绿植"),
            ),
            IndoorRoomLayout(
                id = "study",
                name = "书房",
                x = 0.56f,
                y = 0.06f,
                width = 0.40f,
                height = 0.44f,
                kind = "study",
                flooring = "herringbone",
                description = "静谧木质书桌、满墙书架与暖光台灯",
                furniture = listOf("书桌", "书架", "台灯"),
            ),
            IndoorRoomLayout(
                id = "balcony",
                name = "观景阳台",
                x = 0.04f,
                y = 0.58f,
                width = 0.30f,
                height = 0.36f,
                kind = "balcony",
                flooring = "slate_tile",
                description = "藤椅、小花架与柔和的自然天光",
                furniture = listOf("藤椅", "花架"),
            ),
            IndoorRoomLayout(
                id = "kitchen",
                name = "餐厨与玄关",
                x = 0.36f,
                y = 0.58f,
                width = 0.24f,
                height = 0.36f,
                kind = "kitchen",
                flooring = "terrazzo",
                description = "温热餐桌、手冲茶台与入户玄关",
                furniture = listOf("餐桌", "茶台"),
            ),
            IndoorRoomLayout(
                id = "bedroom",
                name = "卧室",
                x = 0.62f,
                y = 0.52f,
                width = 0.34f,
                height = 0.42f,
                kind = "bedroom",
                flooring = "oak_plank",
                description = "松软被褥、暖黄床头灯与浅色纱帘",
                furniture = listOf("双人床", "床头灯", "衣柜"),
            ),
        )
        return IndoorSpaceLayout(
            id = "cozy_apartment",
            name = "温馨公寓",
            backdropImageUrl = "",
            rooms = rooms,
            floors = listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = rooms)),
        )
    }

    fun resolveCompanionRoom(
        rooms: List<IndoorRoomLayout>,
        currentRoomName: String,
        currentRoomId: String = "",
    ): IndoorRoomLayout? {
        if (currentRoomId.isNotBlank()) return rooms.singleOrNull { it.id == currentRoomId }
        return rooms.singleOrNull { it.name.isNotBlank() && it.name == currentRoomName.trim() }
    }

    fun resolveActiveSpace(
        spaces: List<IndoorSpaceLayout>,
        activeSpaceId: String,
        currentRoomId: String,
        currentRoomName: String,
    ): IndoorSpaceLayout? {
        if (spaces.isEmpty()) return null
        if (activeSpaceId.isNotBlank()) {
            spaces.firstOrNull { it.id.equals(activeSpaceId, ignoreCase = true) }?.let { return it }
        }
        if (currentRoomId.isNotBlank()) {
            spaces.firstOrNull { sp ->
                sp.effectiveFloors.any { f -> f.rooms.any { it.id.equals(currentRoomId, ignoreCase = true) } }
            }?.let { return it }
        }
        if (currentRoomName.isNotBlank()) {
            spaces.firstOrNull { sp ->
                sp.effectiveFloors.any { f -> f.rooms.any { it.name.equals(currentRoomName, ignoreCase = true) } }
            }?.let { return it }
        }
        return spaces.first()
    }

    fun resolveActiveFloor(
        space: IndoorSpaceLayout,
        currentFloorId: String,
        currentRoomId: String,
        currentRoomName: String,
    ): IndoorFloorLayout {
        val floors = space.effectiveFloors
        if (floors.isEmpty()) {
            return IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = defaultCozyApartment().rooms)
        }
        if (currentFloorId.isNotBlank()) {
            floors.firstOrNull { it.floorId.equals(currentFloorId, ignoreCase = true) }?.let { return it }
        }
        if (currentRoomId.isNotBlank()) {
            floors.firstOrNull { f -> f.rooms.any { it.id.equals(currentRoomId, ignoreCase = true) } }?.let { return it }
        }
        if (currentRoomName.isNotBlank()) {
            floors.firstOrNull { f -> f.rooms.any { it.name.equals(currentRoomName, ignoreCase = true) } }?.let { return it }
        }
        return floors.first()
    }

    fun hitTestRoom(
        rooms: List<IndoorRoomLayout>,
        normX: Float,
        normY: Float,
    ): IndoorRoomLayout? = rooms.firstOrNull { r ->
        normX in r.x..(r.x + r.width) && normY in r.y..(r.y + r.height)
    }

    /**
     * Builds the calm 1-line architectural header subtitle directly beneath the space switcher row,
     * e.g. `维也纳公寓 · 卧室 · 06:17 晴 6°C · 窗外林荫道`.
     */
    fun buildCompactHeaderSubtitle(
        space: IndoorSpaceLayout,
        activeRoomName: String,
        isCompanionOnThisSpace: Boolean,
        timeLabel: String = "",
        weatherLabel: String = "",
        weatherTempC: Double? = null,
        fallbackMessage: String = "",
    ): String {
        val basePlace = space.name.substringBefore("·").trim().ifBlank { space.name.trim() }
        val roomPart = activeRoomName.trim().takeIf { isCompanionOnThisSpace && it.isNotBlank() && it != basePlace }
        val weatherCluster = listOfNotNull(
            timeLabel.trim().takeIf { it.isNotEmpty() },
            weatherLabel.trim().takeIf { it.isNotEmpty() },
            weatherTempC?.let { "${it.toInt()}°C" },
        ).joinToString(" ").takeIf { it.isNotEmpty() }
        val ambiancePart = space.exteriorLabel.trim().takeIf { it.isNotEmpty() }
            ?: space.mobileBaseLabel.trim().takeIf { space.isMobileBase && it.isNotEmpty() }
            ?: space.subtitle.trim().takeIf { it.isNotEmpty() && weatherCluster == null }

        val joined = listOfNotNull(
            basePlace.takeIf { it.isNotEmpty() },
            roomPart,
            weatherCluster,
            ambiancePart,
        ).distinct().joinToString(" · ")
        return joined.ifBlank { fallbackMessage.trim() }
    }
}

/**
 * Interactive 1:1 synced architectural Indoor Floorplan Canvas for `室内空间`:
 * - Canvas-first 2-line compact header: single-row `LazyRow` space switcher + refresh slot on Row 1,
 *   single calm muted subtitle on Row 2 (hiding single-floor `1层 · 在此` badges to match WebUI!).
 * - Renders the exact live multi-space & multi-floor floorplan from PC `map_companion`
 *   (real room positions/sizes from `viewbox`, flooring patterns, all 16+ modular furniture
 *   items at real coordinates/rotations, doorways, sunlit windows, and mobile base badges).
 * - Respects `backdropMode` (`vector` vs `ai_art` / `custom_image` loaded via Coil).
 * - Animates the companion's circular avatar smoothly across rooms.
 * - Tapping a room inspects it (showing real furniture & caption) and offers `邀她来这间房`.
 */
@Composable
fun IndoorFloorplanCanvas(
    roleName: String,
    companionAvatarUrl: String,
    customAvatarPath: String,
    currentRoomName: String,
    currentRoomId: String = "",
    currentFloorId: String = "",
    activeSpaceId: String = "",
    liveSceneCaption: String = "",
    spaces: List<IndoorSpaceLayout>,
    fallbackBackdropUrl: String,
    isBusy: Boolean,
    onInviteToRoom: (room: IndoorRoomLayout, placeId: String) -> Unit,
    modifier: Modifier = Modifier,
    timeLabel: String = "",
    weatherLabel: String = "",
    weatherTempC: Double? = null,
    fallbackStatusMessage: String = "",
    headerTrailingAction: (@Composable () -> Unit)? = null,
    onOpenQuickChat: (() -> Unit)? = null,
) {
    val colors = BotanicalTheme.colors
    val density = LocalDensity.current

    val isUsingLiveSpaces = spaces.isNotEmpty() && spaces.any { it.effectiveFloors.any { f -> f.rooms.isNotEmpty() } }
    val effectiveSpaces = remember(spaces, isUsingLiveSpaces) {
        if (isUsingLiveSpaces) spaces else listOf(IndoorFloorplanModels.defaultCozyApartment())
    }

    val autoSpace = remember(effectiveSpaces, activeSpaceId, currentRoomId, currentRoomName) {
        IndoorFloorplanModels.resolveActiveSpace(effectiveSpaces, activeSpaceId, currentRoomId, currentRoomName)
            ?: effectiveSpaces.first()
    }
    var selectedSpaceId by remember(effectiveSpaces) { mutableStateOf(autoSpace.id) }
    LaunchedEffect(autoSpace.id) {
        selectedSpaceId = autoSpace.id
    }

    val activeSpace = effectiveSpaces.firstOrNull { it.id == selectedSpaceId } ?: autoSpace
    val floors = activeSpace.effectiveFloors
    val autoFloor = remember(activeSpace, currentFloorId, currentRoomId, currentRoomName) {
        IndoorFloorplanModels.resolveActiveFloor(activeSpace, currentFloorId, currentRoomId, currentRoomName)
    }
    var selectedFloorId by remember(activeSpace.id) { mutableStateOf(autoFloor.floorId) }
    LaunchedEffect(activeSpace.id, autoFloor.floorId) {
        selectedFloorId = autoFloor.floorId
    }
    val activeFloor = floors.firstOrNull { it.floorId == selectedFloorId } ?: autoFloor
    val rooms = activeFloor.rooms.ifEmpty { IndoorFloorplanModels.defaultCozyApartment().rooms }

    val backdropUrl = remember(activeSpace, fallbackBackdropUrl) {
        when (activeSpace.backdropMode.lowercase()) {
            "vector" -> ""
            else -> activeSpace.backdropImageUrl.ifBlank { fallbackBackdropUrl }
        }
    }

    val isCompanionOnThisSpace = isUsingLiveSpaces && when {
        activeSpaceId.isNotBlank() -> activeSpace.id == activeSpaceId
        else -> effectiveSpaces.size == 1
    }
    val confirmedFloor = floors.singleOrNull { floor ->
        isCompanionOnThisSpace && (currentFloorId.isBlank() || floor.floorId == currentFloorId) &&
            IndoorFloorplanModels.resolveCompanionRoom(floor.rooms, currentRoomName, currentRoomId) != null
    }
    val companionRoom = if (activeFloor == confirmedFloor) {
        IndoorFloorplanModels.resolveCompanionRoom(activeFloor.rooms, currentRoomName, currentRoomId)
    } else null

    var inspectedRoomId by remember(activeSpace.id, activeFloor.floorId) { mutableStateOf<String?>(null) }
    val inspectedRoom = rooms.firstOrNull { it.id == inspectedRoomId }
    val displayRoom = inspectedRoom ?: companionRoom ?: rooms.firstOrNull()

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val targetNormCenter = remember(companionRoom, rooms) {
        val r = companionRoom ?: rooms.first()
        Offset(r.x + r.width * 0.5f, r.y + r.height * 0.56f)
    }
    val animatedAvatarNorm by animateOffsetAsState(
        targetValue = targetNormCenter,
        animationSpec = tween(durationMillis = 720, easing = FastOutSlowInEasing),
        label = "companion_room_walk",
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Museum-grade 2-line compact header:
        // Row 1: single-row horizontal scrollable LazyRow of space pills + compact refresh icon
        // Row 2: single calm muted 1-line subtitle (place · room · time/weather · exterior)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (effectiveSpaces.size > 1) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(effectiveSpaces, key = { it.id }) { sp ->
                            val selected = sp.id == activeSpace.id
                            val spHasCompanion = isUsingLiveSpaces && activeSpaceId.isNotBlank() && sp.id == activeSpaceId
                            Surface(
                                onClick = {
                                    selectedSpaceId = sp.id
                                    inspectedRoomId = null
                                },
                                shape = CircleShape,
                                color = if (selected) colors.accentSoft else colors.surfaceElevated,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (selected) colors.accentPrimary else colors.hairlineRim,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (spHasCompanion) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(if (selected) colors.accentPrimary else colors.warmLamp),
                                        )
                                    }
                                    Text(
                                        text = sp.name,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        color = if (selected) colors.accentPrimary else colors.textSecondary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (isCompanionOnThisSpace) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentPrimary),
                            )
                        }
                        Text(
                            text = activeSpace.name,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                headerTrailingAction?.invoke()
            }

            val compactSubtitle = remember(
                activeSpace,
                companionRoom?.name,
                currentRoomName,
                isCompanionOnThisSpace,
                timeLabel,
                weatherLabel,
                weatherTempC,
                fallbackStatusMessage,
            ) {
                IndoorFloorplanModels.buildCompactHeaderSubtitle(
                    space = activeSpace,
                    activeRoomName = companionRoom?.name ?: currentRoomName,
                    isCompanionOnThisSpace = isCompanionOnThisSpace,
                    timeLabel = timeLabel,
                    weatherLabel = weatherLabel,
                    weatherTempC = weatherTempC,
                    fallbackMessage = fallbackStatusMessage,
                )
            }
            if (compactSubtitle.isNotBlank()) {
                Text(
                    text = compactSubtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Floor selector strip — strictly hidden when floors.size <= 1 (matches WebUI indoor-studio-controller!)
        if (floors.size > 1) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "floor_layers_icon") {
                    Icon(
                        imageVector = Icons.Rounded.Layers,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }
                items(floors, key = { it.floorId }) { floor ->
                    val selected = floor.floorId == activeFloor.floorId
                    val hasCompanion = floor == confirmedFloor
                    Surface(
                        onClick = {
                            selectedFloorId = floor.floorId
                            inspectedRoomId = null
                        },
                        shape = CircleShape,
                        color = if (selected) colors.warmLampSoft else colors.surfaceElevated,
                        border = BorderStroke(1.dp, if (selected) colors.warmLampBorder else colors.hairlineRim),
                    ) {
                        Text(
                            text = if (hasCompanion) "${floor.label} · 在此" else floor.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        // Center-Stage Architectural Floorplan / AI-or-Custom Backdrop Canvas
        val canvasOuterBg = if (colors.isDark) Color(0xFF151F1B) else Color(0xFFDADCD5)
        val wallColor = if (colors.isDark) Color(0xFF567367) else Color(0xFF4A4239)
        val furnWood = if (colors.isDark) Color(0xFF6B533C) else Color(0xFFA9825A)
        val furnFabric = if (colors.isDark) Color(0xFF3E524A) else Color(0xFFE3DACB)
        val furnStroke = if (colors.isDark) Color(0xFF8AA196) else Color(0xFF6D5E4E)
        val plantColor = if (colors.isDark) Color(0xFF5EA67F) else Color(0xFF588A66)
        val sunlightColor = if (colors.isDark) Color(0x2AE5BD79) else Color(0x38F4D49C)
        val aspect = activeSpace.viewboxAspectRatio.coerceIn(1.05f, 1.48f)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(MaterialTheme.shapes.medium)
                .background(canvasOuterBg)
                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                .onSizeChanged { canvasSize = it }
                .pointerInput(rooms, canvasSize) {
                    detectTapGestures { offset ->
                        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@detectTapGestures
                        val nx = offset.x / canvasSize.width.toFloat()
                        val ny = offset.y / canvasSize.height.toFloat()
                        val hit = IndoorFloorplanModels.hitTestRoom(rooms, nx, ny)
                        inspectedRoomId = if (hit?.id == inspectedRoomId) null else hit?.id
                    }
                },
        ) {
            if (backdropUrl.isNotBlank()) {
                AsyncImage(
                    model = backdropUrl,
                    contentDescription = activeSpace.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas
                val hasBackdrop = backdropUrl.isNotBlank()

                rooms.forEach { room ->
                    val rx = room.x * w
                    val ry = room.y * h
                    val rw = room.width * w
                    val rh = room.height * h
                    val isCompanionHere = room.id == companionRoom?.id
                    val isInspected = room.id == inspectedRoom?.id

                    val roomFill = when {
                        hasBackdrop && isInspected -> colors.accentPrimary.copy(alpha = 0.24f)
                        hasBackdrop && isCompanionHere -> colors.warmLamp.copy(alpha = 0.18f)
                        hasBackdrop -> Color.Black.copy(alpha = 0.12f)
                        else -> resolveFlooringColor(room.flooring, room.kind, colors.isDark)
                    }

                    drawRoundRect(
                        color = roomFill,
                        topLeft = Offset(rx, ry),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )

                    if (!hasBackdrop) {
                        // 1. Authentic architectural flooring texture
                        drawFlooringPattern(
                            flooring = room.flooring,
                            rx = rx,
                            ry = ry,
                            rw = rw,
                            rh = rh,
                            lineColor = wallColor.copy(alpha = if (colors.isDark) 0.14f else 0.09f),
                        )

                        // 2. Real windows (or default sunlight beam if legacy room has none)
                        if (room.windows.isNotEmpty()) {
                            room.windows.forEach { win ->
                                drawWindowSpec(
                                    win = win,
                                    canvasW = w,
                                    canvasH = h,
                                    sunlightColor = sunlightColor,
                                    sillColor = colors.warmLamp,
                                    wallColor = wallColor,
                                )
                            }
                        } else if (room.kind.lowercase() in setOf("living", "balcony", "study", "bedroom", "music")) {
                            val sunPath = Path().apply {
                                moveTo(rx + rw * 0.18f, ry)
                                lineTo(rx + rw * 0.62f, ry)
                                lineTo(rx + rw * 0.74f, ry + rh * 0.36f)
                                lineTo(rx + rw * 0.10f, ry + rh * 0.36f)
                                close()
                            }
                            drawPath(
                                path = sunPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(sunlightColor, Color.Transparent),
                                    startY = ry,
                                    endY = ry + rh * 0.40f,
                                ),
                                style = Fill,
                            )
                            drawLine(
                                color = colors.warmLamp.copy(alpha = 0.75f),
                                start = Offset(rx + rw * 0.22f, ry + 1.5.dp.toPx()),
                                end = Offset(rx + rw * 0.58f, ry + 1.5.dp.toPx()),
                                strokeWidth = 3.dp.toPx(),
                            )
                        }

                        // 3. Real parsed furniture items at exact coordinates OR fallback silhouettes
                        if (room.furnitureItems.isNotEmpty()) {
                            room.furnitureItems.forEach { item ->
                                drawFurnitureSpec(
                                    item = item,
                                    canvasW = w,
                                    canvasH = h,
                                    wood = furnWood,
                                    fabric = furnFabric,
                                    stroke = furnStroke,
                                    plant = plantColor,
                                    lampGlow = colors.warmLamp,
                                    isDark = colors.isDark,
                                )
                            }
                        } else {
                            drawFallbackRoomFurniture(
                                kind = room.kind,
                                rx = rx,
                                ry = ry,
                                rw = rw,
                                rh = rh,
                                wood = furnWood,
                                fabric = furnFabric,
                                stroke = furnStroke,
                                plant = plantColor,
                                isDark = colors.isDark,
                            )
                        }

                        // 4. Real architectural doorway swing arcs
                        room.doorways.forEach { door ->
                            drawDoorwaySpec(
                                door = door,
                                canvasW = w,
                                canvasH = h,
                                wallColor = wallColor,
                                arcColor = furnStroke.copy(alpha = 0.55f),
                                floorClearColor = roomFill,
                            )
                        }
                    }

                    // 5. Crisp architectural walls & highlight border
                    val strokeColor = when {
                        isInspected -> colors.accentPrimary
                        isCompanionHere -> colors.warmLamp
                        hasBackdrop -> Color.White.copy(alpha = 0.45f)
                        else -> wallColor.copy(alpha = 0.85f)
                    }
                    val strokeWidth = if (isInspected || isCompanionHere) 2.4.dp.toPx() else 1.8.dp.toPx()
                    drawRoundRect(
                        color = strokeColor,
                        topLeft = Offset(rx, ry),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        style = Stroke(width = strokeWidth),
                    )
                }
            }

            // Room labels cleanly anchored in top-left of each room
            if (canvasSize.width > 0 && canvasSize.height > 0) {
                rooms.forEach { room ->
                    val isInspected = room.id == inspectedRoom?.id
                    val isCompanionHere = room.id == companionRoom?.id
                    val labelX = (room.x * canvasSize.width + with(density) { 6.dp.toPx() }).roundToInt()
                    val labelY = (room.y * canvasSize.height + with(density) { 5.dp.toPx() }).roundToInt()
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = when {
                            isInspected -> colors.accentPrimary
                            isCompanionHere -> colors.warmLampSoft.copy(alpha = 0.96f)
                            else -> colors.frostedCardStrong.copy(alpha = 0.92f)
                        },
                        border = BorderStroke(
                            width = 0.8.dp,
                            color = when {
                                isInspected -> colors.accentPrimary
                                isCompanionHere -> colors.warmLampBorder
                                else -> colors.hairlineRim
                            },
                        ),
                        modifier = Modifier.offset { IntOffset(labelX, labelY) },
                    ) {
                        Text(
                            text = room.name,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isInspected) colors.accentOnPrimary else colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                // Smoothly animated companion avatar + name badge walking across rooms
                if (companionRoom != null) {
                    val avatarSizeDp = 38.dp
                    val halfAvatarPx = with(density) { (avatarSizeDp / 2).toPx() }
                    val avX = (animatedAvatarNorm.x * canvasSize.width - halfAvatarPx).roundToInt()
                    val avY = (animatedAvatarNorm.y * canvasSize.height - halfAvatarPx).roundToInt()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.offset { IntOffset(avX, avY) },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(avatarSizeDp)
                                .clip(CircleShape)
                                .background(colors.warmLamp)
                                .border(2.dp, Color.White, CircleShape)
                                .padding(1.5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CompanionAvatar(
                                avatarUrl = customAvatarPath.trim().ifBlank { companionAvatarUrl },
                                roleName = roleName,
                                isPaired = true,
                                modifier = Modifier.size(34.dp),
                                borderWidth = 0.dp,
                                fallbackIconSize = 18.dp,
                                initialStyle = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }

        // Live current/inspected room info & invite bar (mirrors PC `陪伴地图` bottom footer!)
        AnimatedVisibility(visible = displayRoom != null) {
            displayRoom?.let { target ->
                val alreadyHere = target.id == companionRoom?.id
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, if (inspectedRoom != null) colors.accentBorder else colors.hairlineRim),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = target.name,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (alreadyHere) {
                                    Surface(
                                        shape = CircleShape,
                                        color = colors.accentSoft,
                                        border = BorderStroke(0.8.dp, colors.accentBorder),
                                    ) {
                                        Text(
                                            text = "${roleName}正在这里",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.accentPrimary,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            val furnSummary = target.furniture.take(6).joinToString("、")
                            val captionText = buildString {
                                val base = if (alreadyHere && liveSceneCaption.isNotBlank()) {
                                    liveSceneCaption
                                } else {
                                    target.description
                                }
                                if (base.isNotBlank()) append(base)
                                if (furnSummary.isNotBlank()) {
                                    if (isNotEmpty()) append(" ")
                                    append("（内有：$furnSummary）")
                                }
                                if (isEmpty()) {
                                    if (!isUsingLiveSpaces) append("示例公寓 · 仅供查看陈设")
                                    else append("轻点其他房间可查看陈设或邀请${roleName}过来陪伴")
                                }
                            }
                            Text(
                                text = captionText,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!alreadyHere && isUsingLiveSpaces && activeSpace.placeId.isNotBlank() && target in activeFloor.rooms) {
                            Button(
                                onClick = {
                                    onInviteToRoom(target, activeSpace.placeId)
                                    inspectedRoomId = null
                                },
                                enabled = !isBusy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "邀她来这间房",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        } else if (alreadyHere && onOpenQuickChat != null) {
                            Surface(
                                onClick = onOpenQuickChat,
                                shape = CircleShape,
                                color = colors.frostedCard,
                                border = BorderStroke(1.dp, colors.hairlineRim),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ChatBubbleOutline,
                                        contentDescription = "轻聊",
                                        tint = colors.accentPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = "轻聊",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        softWrap = false,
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

private fun resolveFlooringColor(flooring: String, kind: String, isDark: Boolean): Color {
    val f = flooring.lowercase()
    val k = kind.lowercase()
    return if (isDark) {
        when {
            f == "herringbone" || k == "music" -> Color(0xFF3A2C20)
            f == "slate_tile" || k == "balcony" -> Color(0xFF212D28)
            f == "terrazzo" || k == "kitchen" -> Color(0xFF262A26)
            f == "tatami" || k == "tea" -> Color(0xFF2B3124)
            else -> Color(0xFF28241E)
        }
    } else {
        when {
            f == "herringbone" || k == "music" -> Color(0xFF9C7248) // Warm walnut/oak music room like PC 图5
            f == "slate_tile" || k == "balcony" -> Color(0xFFF3EFE4)
            f == "terrazzo" || k == "kitchen" -> Color(0xFFF6F3EB)
            f == "tatami" || k == "tea" -> Color(0xFFEDEBD9)
            else -> Color(0xFFF5ECE0) // Warm pale oak planks
        }
    }
}

private fun DrawScope.drawFlooringPattern(
    flooring: String,
    rx: Float,
    ry: Float,
    rw: Float,
    rh: Float,
    lineColor: Color,
) {
    when (flooring.lowercase()) {
        "slate_tile" -> {
            val step = 18.dp.toPx()
            var x = rx + step
            while (x < rx + rw - 4f) {
                drawLine(lineColor, Offset(x, ry), Offset(x, ry + rh), strokeWidth = 1f)
                x += step
            }
            var y = ry + step
            while (y < ry + rh - 4f) {
                drawLine(lineColor, Offset(rx, y), Offset(rx + rw, y), strokeWidth = 1f)
                y += step
            }
        }
        "terrazzo" -> {
            val step = 16.dp.toPx()
            var y = ry + 10.dp.toPx()
            var rowIdx = 0
            while (y < ry + rh - 6f) {
                var x = rx + (if (rowIdx % 2 == 0) 8.dp.toPx() else 16.dp.toPx())
                while (x < rx + rw - 6f) {
                    drawCircle(lineColor.copy(alpha = lineColor.alpha * 1.6f), radius = 1.6.dp.toPx(), center = Offset(x, y))
                    x += step
                }
                y += step
                rowIdx++
            }
        }
        else -> {
            // Oak planks / herringbone subtle wood grain lines
            val stepY = 12.dp.toPx()
            var y = ry + stepY
            while (y < ry + rh - 4f) {
                drawLine(lineColor, Offset(rx + 2f, y), Offset(rx + rw - 2f, y), strokeWidth = 1f)
                y += stepY
            }
        }
    }
}

private fun DrawScope.drawWindowSpec(
    win: IndoorWindowSpec,
    canvasW: Float,
    canvasH: Float,
    sunlightColor: Color,
    sillColor: Color,
    wallColor: Color,
) {
    val wx = win.x * canvasW
    val wy = win.y * canvasH
    val side = win.side.lowercase()
    if (side == "left" || side == "right") {
        val len = win.lengthNorm * canvasH
        val dir = if (side == "right") -1f else 1f
        val beam = Path().apply {
            moveTo(wx, wy)
            lineTo(wx + dir * 28.dp.toPx(), wy + 8.dp.toPx())
            lineTo(wx + dir * 28.dp.toPx(), wy + len - 8.dp.toPx())
            lineTo(wx, wy + len)
            close()
        }
        drawPath(beam, color = sunlightColor, style = Fill)
        drawRect(
            color = sillColor.copy(alpha = 0.85f),
            topLeft = Offset(wx - 2.dp.toPx(), wy),
            size = Size(4.dp.toPx(), len),
        )
        drawRect(
            color = wallColor.copy(alpha = 0.7f),
            topLeft = Offset(wx - 2.dp.toPx(), wy),
            size = Size(4.dp.toPx(), len),
            style = Stroke(width = 0.8.dp.toPx()),
        )
    } else {
        val len = win.lengthNorm * canvasW
        val dir = if (side == "bottom") -1f else 1f
        val beam = Path().apply {
            moveTo(wx, wy)
            lineTo(wx - 8.dp.toPx(), wy + dir * 26.dp.toPx())
            lineTo(wx + len + 8.dp.toPx(), wy + dir * 26.dp.toPx())
            lineTo(wx + len, wy)
            close()
        }
        drawPath(beam, color = sunlightColor, style = Fill)
        drawRect(
            color = sillColor.copy(alpha = 0.85f),
            topLeft = Offset(wx, wy - 2.dp.toPx()),
            size = Size(len, 4.dp.toPx()),
        )
        drawRect(
            color = wallColor.copy(alpha = 0.7f),
            topLeft = Offset(wx, wy - 2.dp.toPx()),
            size = Size(len, 4.dp.toPx()),
            style = Stroke(width = 0.8.dp.toPx()),
        )
    }
}

private fun DrawScope.drawDoorwaySpec(
    door: IndoorDoorwaySpec,
    canvasW: Float,
    canvasH: Float,
    wallColor: Color,
    arcColor: Color,
    floorClearColor: Color,
) {
    val dx = door.x * canvasW
    val dy = door.y * canvasH
    val r = (door.radiusNorm * min(canvasW, canvasH)).coerceIn(8.dp.toPx(), 24.dp.toPx())
    val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
    when (door.orientation.lowercase()) {
        "right" -> {
            drawLine(floorClearColor, Offset(dx, dy), Offset(dx, dy + r), strokeWidth = 4.dp.toPx())
            drawLine(wallColor, Offset(dx, dy), Offset(dx - r, dy), strokeWidth = 1.4.dp.toPx())
            drawArc(
                color = arcColor,
                startAngle = 90f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(dx - r, dy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
            )
        }
        "left" -> {
            drawLine(floorClearColor, Offset(dx, dy), Offset(dx, dy + r), strokeWidth = 4.dp.toPx())
            drawLine(wallColor, Offset(dx, dy), Offset(dx + r, dy), strokeWidth = 1.4.dp.toPx())
            drawArc(
                color = arcColor,
                startAngle = 0f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(dx - r, dy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
            )
        }
        "top" -> {
            drawLine(floorClearColor, Offset(dx, dy), Offset(dx + r, dy), strokeWidth = 4.dp.toPx())
            drawLine(wallColor, Offset(dx, dy), Offset(dx, dy + r), strokeWidth = 1.4.dp.toPx())
            drawArc(
                color = arcColor,
                startAngle = 0f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(dx - r, dy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
            )
        }
        else -> {
            drawLine(floorClearColor, Offset(dx, dy), Offset(dx + r, dy), strokeWidth = 4.dp.toPx())
            drawLine(wallColor, Offset(dx, dy), Offset(dx, dy - r), strokeWidth = 1.4.dp.toPx())
            drawArc(
                color = arcColor,
                startAngle = 270f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(dx - r, dy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
            )
        }
    }
}

private fun DrawScope.drawFurnitureSpec(
    item: IndoorFurnitureItem,
    canvasW: Float,
    canvasH: Float,
    wood: Color,
    fabric: Color,
    stroke: Color,
    plant: Color,
    lampGlow: Color,
    isDark: Boolean,
) {
    val fx = item.x * canvasW
    val fy = item.y * canvasH
    val fw = (item.width * canvasW).coerceAtLeast(6.dp.toPx())
    val fh = (item.height * canvasH).coerceAtLeast(6.dp.toPx())
    val cx = fx + fw * 0.5f
    val cy = fy + fh * 0.5f
    val rot = ((item.rotation % 360) + 360) % 360

    rotate(degrees = rot.toFloat(), pivot = Offset(cx, cy)) {
        when (item.type.lowercase()) {
            "grand_piano", "piano" -> {
                val pianoColor = if (isDark) Color(0xFF141618) else Color(0xFF262628)
                drawRoundRect(
                    color = pianoColor,
                    topLeft = Offset(fx, fy),
                    size = Size(fw, fh),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
                // Crisp white keyboard strip along bottom edge (iconic grand piano silhouette!)
                drawRoundRect(
                    color = Color(0xFFFDFBF6),
                    topLeft = Offset(fx + fw * 0.08f, fy + fh * 0.80f),
                    size = Size(fw * 0.84f, (fh * 0.14f).coerceAtLeast(3.dp.toPx())),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
            }
            "piano_bench" -> {
                drawRoundRect(
                    color = if (isDark) Color(0xFF2C2A28) else Color(0xFF3E3834),
                    topLeft = Offset(fx, fy),
                    size = Size(fw, fh),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            "sofa" -> {
                drawRoundRect(color = fabric, topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(5.dp.toPx()))
                drawRoundRect(
                    color = stroke.copy(alpha = 0.8f),
                    topLeft = Offset(fx, fy),
                    size = Size(fw, fh),
                    cornerRadius = CornerRadius(5.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawRoundRect(
                    color = wood.copy(alpha = 0.25f),
                    topLeft = Offset(fx + 3.dp.toPx(), fy + 2.dp.toPx()),
                    size = Size((fw - 6.dp.toPx()).coerceAtLeast(4f), (fh * 0.34f).coerceAtLeast(3f)),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
            }
            "rug" -> {
                drawRoundRect(
                    color = fabric.copy(alpha = 0.72f),
                    topLeft = Offset(fx, fy),
                    size = Size(fw, fh),
                    cornerRadius = CornerRadius(6.dp.toPx()),
                )
                drawRoundRect(
                    color = stroke.copy(alpha = 0.45f),
                    topLeft = Offset(fx + 2.dp.toPx(), fy + 2.dp.toPx()),
                    size = Size((fw - 4.dp.toPx()).coerceAtLeast(4f), (fh - 4.dp.toPx()).coerceAtLeast(4f)),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(width = 0.9.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))),
                )
            }
            "bed" -> {
                drawRoundRect(color = fabric, topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(4.dp.toPx()))
                drawRoundRect(
                    color = wood,
                    topLeft = Offset(fx, fy),
                    size = Size(min(10.dp.toPx(), fw * 0.16f), fh),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
                val pw = min(12.dp.toPx(), fw * 0.22f)
                val ph = (fh * 0.34f).coerceAtLeast(4.dp.toPx())
                val px = fx + min(13.dp.toPx(), fw * 0.21f)
                drawRoundRect(color = Color.White.copy(alpha = 0.85f), topLeft = Offset(px, fy + fh * 0.10f), size = Size(pw, ph), cornerRadius = CornerRadius(2.dp.toPx()))
                drawRoundRect(color = Color.White.copy(alpha = 0.85f), topLeft = Offset(px, fy + fh * 0.56f), size = Size(pw, ph), cornerRadius = CornerRadius(2.dp.toPx()))
                drawRoundRect(color = stroke.copy(alpha = 0.75f), topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(4.dp.toPx()), style = Stroke(width = 1.dp.toPx()))
            }
            "kitchen_counter", "counter" -> {
                drawRoundRect(color = fabric, topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(3.dp.toPx()))
                drawRoundRect(color = stroke.copy(alpha = 0.75f), topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(width = 1.dp.toPx()))
                // Sink & twin burners
                drawCircle(color = stroke.copy(alpha = 0.75f), radius = min(4.dp.toPx(), fh * 0.25f), center = Offset(fx + fw * 0.76f, cy), style = Stroke(width = 1.dp.toPx()))
                drawCircle(color = stroke.copy(alpha = 0.75f), radius = min(3.4.dp.toPx(), fh * 0.22f), center = Offset(fx + fw * 0.88f, cy), style = Stroke(width = 1.dp.toPx()))
            }
            "dining_table", "tea_table", "kotatsu", "desk", "alchemy_desk" -> {
                drawRoundRect(color = wood.copy(alpha = 0.85f), topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(4.dp.toPx()))
                drawRoundRect(color = stroke.copy(alpha = 0.7f), topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(4.dp.toPx()), style = Stroke(width = 1.dp.toPx()))
            }
            "plant" -> {
                val r = min(fw, fh) * 0.45f
                drawCircle(color = plant.copy(alpha = 0.35f), radius = r * 1.25f, center = Offset(cx, cy))
                drawCircle(color = plant.copy(alpha = 0.82f), radius = r, center = Offset(cx, cy))
            }
            "lamp" -> {
                val r = min(fw, fh) * 0.55f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(lampGlow.copy(alpha = 0.52f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = r * 2.4f,
                    ),
                    radius = r * 2.4f,
                    center = Offset(cx, cy),
                )
                drawCircle(color = lampGlow, radius = (r * 0.65f).coerceAtLeast(3.dp.toPx()), center = Offset(cx, cy))
            }
            "armchair", "chair" -> {
                drawRoundRect(color = fabric, topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(5.dp.toPx()))
                drawRoundRect(color = stroke.copy(alpha = 0.75f), topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(5.dp.toPx()), style = Stroke(width = 1.dp.toPx()))
            }
            else -> {
                drawRoundRect(color = wood.copy(alpha = 0.72f), topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(3.dp.toPx()))
                drawRoundRect(color = stroke.copy(alpha = 0.65f), topLeft = Offset(fx, fy), size = Size(fw, fh), cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(width = 0.9.dp.toPx()))
            }
        }
    }
}

private fun DrawScope.drawFallbackRoomFurniture(
    kind: String,
    rx: Float,
    ry: Float,
    rw: Float,
    rh: Float,
    wood: Color,
    fabric: Color,
    stroke: Color,
    plant: Color,
    isDark: Boolean,
) {
    when (kind.lowercase()) {
        "music" -> {
            val pianoColor = if (isDark) Color(0xFF141618) else Color(0xFF262628)
            drawRoundRect(color = pianoColor, topLeft = Offset(rx + rw * 0.18f, ry + rh * 0.24f), size = Size(rw * 0.52f, rh * 0.42f), cornerRadius = CornerRadius(6.dp.toPx()))
            drawRoundRect(color = Color.White, topLeft = Offset(rx + rw * 0.22f, ry + rh * 0.58f), size = Size(rw * 0.44f, rh * 0.06f), cornerRadius = CornerRadius(1.5.dp.toPx()))
        }
        "living" -> {
            drawRoundRect(color = fabric, topLeft = Offset(rx + rw * 0.14f, ry + rh * 0.24f), size = Size(rw * 0.46f, rh * 0.20f), cornerRadius = CornerRadius(5.dp.toPx()))
            drawRoundRect(color = wood.copy(alpha = 0.65f), topLeft = Offset(rx + rw * 0.22f, ry + rh * 0.52f), size = Size(rw * 0.30f, rh * 0.16f), cornerRadius = CornerRadius(4.dp.toPx()))
            drawCircle(color = plant.copy(alpha = 0.55f), radius = 6.dp.toPx(), center = Offset(rx + rw * 0.82f, ry + rh * 0.24f))
        }
        "study" -> {
            drawRoundRect(color = wood.copy(alpha = 0.78f), topLeft = Offset(rx + rw * 0.16f, ry + rh * 0.24f), size = Size(rw * 0.58f, rh * 0.18f), cornerRadius = CornerRadius(4.dp.toPx()))
            drawCircle(color = fabric, radius = 6.dp.toPx(), center = Offset(rx + rw * 0.45f, ry + rh * 0.54f))
        }
        "bedroom" -> {
            drawRoundRect(color = fabric, topLeft = Offset(rx + rw * 0.20f, ry + rh * 0.22f), size = Size(rw * 0.56f, rh * 0.46f), cornerRadius = CornerRadius(6.dp.toPx()))
            drawRoundRect(color = Color.White.copy(alpha = if (isDark) 0.24f else 0.82f), topLeft = Offset(rx + rw * 0.26f, ry + rh * 0.26f), size = Size(rw * 0.20f, rh * 0.12f), cornerRadius = CornerRadius(3.dp.toPx()))
            drawRoundRect(color = Color.White.copy(alpha = if (isDark) 0.24f else 0.82f), topLeft = Offset(rx + rw * 0.50f, ry + rh * 0.26f), size = Size(rw * 0.20f, rh * 0.12f), cornerRadius = CornerRadius(3.dp.toPx()))
            drawRoundRect(color = stroke.copy(alpha = 0.55f), topLeft = Offset(rx + rw * 0.20f, ry + rh * 0.22f), size = Size(rw * 0.56f, rh * 0.46f), cornerRadius = CornerRadius(6.dp.toPx()), style = Stroke(width = 1.dp.toPx()))
        }
        "balcony" -> {
            drawCircle(color = fabric, radius = 7.dp.toPx(), center = Offset(rx + rw * 0.38f, ry + rh * 0.54f))
            drawCircle(color = plant.copy(alpha = 0.55f), radius = 5.5.dp.toPx(), center = Offset(rx + rw * 0.74f, ry + rh * 0.30f))
        }
        "kitchen" -> {
            drawRoundRect(color = wood.copy(alpha = 0.75f), topLeft = Offset(rx + rw * 0.22f, ry + rh * 0.30f), size = Size(rw * 0.56f, rh * 0.28f), cornerRadius = CornerRadius(5.dp.toPx()))
        }
    }
}
