package com.companion.space.feature.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.companion.space.core.model.VirtualWorldNode
import com.companion.space.core.model.VirtualWorldRoute
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.theme.BotanicalTheme
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

data class VirtualWorldTransform(
    val scale: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val rotationDeg: Float = 0f,
)

/**
 * Pure JVM-testable helper for [VirtualWorldMapCanvas] node hit-testing, focal-point zoom/rotation,
 * and unrestricted 1x+ pan transforms.
 */
object VirtualWorldMapMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 4.5f
    private const val BASE_PAN_ALLOWANCE_RATIO = 0.45f

    /**
     * Computes symmetric pan bounds `(maxPanX, maxPanY)` for any zoom level, allowing smooth
     * 1-finger panning even at `scale == 1f` while preventing the map from getting lost off-screen.
     */
    fun computePanLimits(
        widthPx: Float,
        heightPx: Float,
        scale: Float,
    ): Pair<Float, Float> {
        if (widthPx <= 0f || heightPx <= 0f) return 0f to 0f
        val safeScale = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val extraZoomMargin = max(widthPx, heightPx) * (safeScale - 1f) * 0.5f
        val maxPanX = widthPx * BASE_PAN_ALLOWANCE_RATIO + extraZoomMargin
        val maxPanY = heightPx * BASE_PAN_ALLOWANCE_RATIO + extraZoomMargin
        return maxPanX to maxPanY
    }

    /**
     * Applies simultaneous focal-point pinch zoom, two-finger twist rotation, and 1/2-finger pan
     * so the point under `(previousCentroidX, previousCentroidY)` stays pinned under
     * `(currentCentroidX, currentCentroidY)`.
     */
    fun applyTransformGesture(
        current: VirtualWorldTransform,
        widthPx: Float,
        heightPx: Float,
        previousCentroidX: Float,
        previousCentroidY: Float,
        currentCentroidX: Float,
        currentCentroidY: Float,
        zoomFactor: Float,
        rotationDeltaDeg: Float,
    ): VirtualWorldTransform {
        if (widthPx <= 0f || heightPx <= 0f) return current
        if (!previousCentroidX.isFinite() || !previousCentroidY.isFinite() ||
            !currentCentroidX.isFinite() || !currentCentroidY.isFinite()
        ) {
            return current
        }

        val safeScale0 = current.scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val safeZoom = if (zoomFactor.isFinite() && zoomFactor > 0f) zoomFactor else 1f
        val safeRotDelta = if (rotationDeltaDeg.isFinite()) rotationDeltaDeg else 0f

        val nextScale = (safeScale0 * safeZoom).coerceIn(MIN_SCALE, MAX_SCALE)
        val scaleRatio = nextScale / safeScale0
        val nextRotation = MapTouchGesturePolicy.normalizeRotationDegrees(current.rotationDeg + safeRotDelta)

        val cx = widthPx * 0.5f
        val cy = heightPx * 0.5f

        val relPrevX = previousCentroidX - cx - current.panX
        val relPrevY = previousCentroidY - cy - current.panY

        val deltaRad = Math.toRadians(safeRotDelta.toDouble())
        val cosD = cos(deltaRad).toFloat()
        val sinD = sin(deltaRad).toFloat()
        val rotPrevX = (relPrevX * cosD - relPrevY * sinD) * scaleRatio
        val rotPrevY = (relPrevX * sinD + relPrevY * cosD) * scaleRatio

        val rawPanX = (currentCentroidX - cx) - rotPrevX
        val rawPanY = (currentCentroidY - cy) - rotPrevY

        val (maxPanX, maxPanY) = computePanLimits(widthPx, heightPx, nextScale)
        return VirtualWorldTransform(
            scale = nextScale,
            panX = rawPanX.coerceIn(-maxPanX, maxPanX),
            panY = rawPanY.coerceIn(-maxPanY, maxPanY),
            rotationDeg = nextRotation,
        )
    }

    fun screenOffsetForNode(
        xPct: Float,
        yPct: Float,
        widthPx: Float,
        heightPx: Float,
        scale: Float,
        panX: Float,
        panY: Float,
        rotationDeg: Float = 0f,
    ): Pair<Float, Float> {
        val baseX = xPct.coerceIn(0.03f, 0.97f) * widthPx
        val baseY = yPct.coerceIn(0.05f, 0.95f) * heightPx
        val cx = widthPx * 0.5f
        val cy = heightPx * 0.5f
        val dx = baseX - cx
        val dy = baseY - cy
        val normRot = MapTouchGesturePolicy.normalizeRotationDegrees(rotationDeg)
        val (rx, ry) = if (normRot == 0f) {
            dx to dy
        } else {
            val rad = Math.toRadians(normRot.toDouble())
            val cosR = cos(rad).toFloat()
            val sinR = sin(rad).toFloat()
            (dx * cosR - dy * sinR) to (dx * sinR + dy * cosR)
        }
        val sx = rx * scale + cx + panX
        val sy = ry * scale + cy + panY
        return sx to sy
    }

    fun hitTestNode(
        nodes: List<VirtualWorldNode>,
        tapX: Float,
        tapY: Float,
        widthPx: Float,
        heightPx: Float,
        scale: Float,
        panX: Float,
        panY: Float,
        hitRadiusPx: Float = 56f,
        rotationDeg: Float = 0f,
    ): VirtualWorldNode? {
        if (widthPx <= 0f || heightPx <= 0f) return null
        return nodes
            .map { node ->
                val (sx, sy) = screenOffsetForNode(
                    xPct = node.xPct,
                    yPct = node.yPct,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    scale = scale,
                    panX = panX,
                    panY = panY,
                    rotationDeg = rotationDeg,
                )
                node to hypot((tapX - sx).toDouble(), (tapY - sy).toDouble()).toFloat()
            }
            .filter { it.second <= hitRadiusPx }
            .minByOrNull { it.second }
            ?.first
    }
}

/**
 * Native 60fps interactive Virtual / Custom World Map Canvas for `异界同游`:
 * - When `worldMapImageUrl` is provided by PC `map_companion` (custom uploaded / AI artwork),
 *   renders the authenticated raster image cleanly with smooth pinch-to-zoom (`1x..4.5x`) and drag pan.
 * - Otherwise renders a Botanical Warm Paper stylized parchment vector terrain (`coastal` / `courtyard`
 *   / `urban` / `campus` / `fantasy` / `atelier`) with curved routes, landmarks, 3-level fog of war,
 *   and the companion's circular avatar at their current location.
 * - Tapping any landmark inspects it and offers a 1-tap jump into `室内空间` when an indoor floorplan exists.
 */
@Composable
fun VirtualWorldMapCanvas(
    worldName: String,
    roleName: String,
    companionAvatarUrl: String,
    customAvatarPath: String,
    worldMapImageUrl: String,
    terrainStyle: String,
    nodes: List<VirtualWorldNode>,
    routes: List<VirtualWorldRoute>,
    currentPlaceId: String,
    showOpenLiveMapPill: Boolean,
    onOpenLiveMap: () -> Unit,
    onOpenIndoorStage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val density = LocalDensity.current
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var transform by remember(worldMapImageUrl) { mutableStateOf(VirtualWorldTransform()) }
    var selectedNodeId by remember(nodes) { mutableStateOf<String?>(null) }

    val selectedNode = nodes.firstOrNull { it.placeId == selectedNodeId }
    val currentNode = nodes.firstOrNull { it.isCurrent }
        ?: nodes.firstOrNull { currentPlaceId.isNotBlank() && it.placeId == currentPlaceId }
        ?: nodes.firstOrNull()

    // Keep State<Float> references and read `.value` EXCLUSIVELY inside Canvas DrawScope -> 0 recompositions/frame!
    val transition = rememberInfiniteTransition(label = "virtual_world_pulse")
    val routeFlowState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "virtual_route_flow",
    )
    val avatarHaloState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "virtual_avatar_halo",
    )

    val (bgTop, bgBottom, accentInk) = remember(terrainStyle, colors.isDark) {
        if (colors.isDark) {
            when (terrainStyle.lowercase()) {
                "fantasy" -> Triple(Color(0xFF1A1C2B), Color(0xFF131A22), Color(0xFFC5A8E8))
                "coastal" -> Triple(Color(0xFF10222A), Color(0xFF0E1B20), Color(0xFF7FD1C2))
                else -> Triple(Color(0xFF17221D), Color(0xFF111A16), Color(0xFF8CD1A6))
            }
        } else {
            when (terrainStyle.lowercase()) {
                "fantasy" -> Triple(Color(0xFFF3EFEA), Color(0xFFE7E2EE), Color(0xFF6B538F))
                "coastal" -> Triple(Color(0xFFE4F0F2), Color(0xFFEDF2E8), Color(0xFF287368))
                "atelier" -> Triple(Color(0xFFF6EFE6), Color(0xFFECE2D4), Color(0xFF8D603B))
                else -> Triple(Color(0xFFF3F0E6), Color(0xFFE7EDE4), Color(0xFF267A56))
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(238.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                .onSizeChanged { viewportSize = it },
        ) {
            val scale = transform.scale
            val panX = transform.panX
            val panY = transform.panY
            val rotationDeg = transform.rotationDeg

            // Dedicated interactive map surface layer below HUD controls so 1-finger pan (even at
            // 1x zoom), 2-finger focal pinch-zoom, and 2-finger twist-rotate never fight LazyColumn.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .mapTouchGestures(
                        isRotated = MapTouchGesturePolicy.shouldShowCompassReset(rotationDeg),
                        onTransform = { prevCentroid, currCentroid, _, zoom, rotationDelta ->
                            transform = VirtualWorldMapMath.applyTransformGesture(
                                current = transform,
                                widthPx = viewportSize.width.toFloat(),
                                heightPx = viewportSize.height.toFloat(),
                                previousCentroidX = prevCentroid.x,
                                previousCentroidY = prevCentroid.y,
                                currentCentroidX = currCentroid.x,
                                currentCentroidY = currCentroid.y,
                                zoomFactor = zoom,
                                rotationDeltaDeg = rotationDelta,
                            )
                        },
                        onTap = { tap ->
                            val hit = VirtualWorldMapMath.hitTestNode(
                                nodes = nodes,
                                tapX = tap.x,
                                tapY = tap.y,
                                widthPx = viewportSize.width.toFloat(),
                                heightPx = viewportSize.height.toFloat(),
                                scale = transform.scale,
                                panX = transform.panX,
                                panY = transform.panY,
                                hitRadiusPx = with(density) { 28.dp.toPx() },
                                rotationDeg = transform.rotationDeg,
                            )
                            selectedNodeId = if (hit?.placeId == selectedNodeId) null else hit?.placeId
                        },
                    ),
            ) {
                if (worldMapImageUrl.isNotBlank()) {
                    AsyncImage(
                        model = worldMapImageUrl,
                        contentDescription = worldName.ifBlank { "自定义世界地图" },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                rotationZ = rotationDeg
                                translationX = panX
                                translationY = panY
                            },
                    )
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val routeFlow = routeFlowState.value
                    val avatarHalo = avatarHaloState.value
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@Canvas

                    if (worldMapImageUrl.isBlank()) {
                        // Subtle parchment topographic contour rings & rotating compass reticle
                        val gridColor = accentInk.copy(alpha = if (colors.isDark) 0.14f else 0.12f)
                        val gridCenter = Offset(w * 0.5f + panX * 0.45f, h * 0.52f + panY * 0.45f)
                        rotate(degrees = rotationDeg, pivot = gridCenter) {
                            for (i in 1..3) {
                                val r = minOf(w, h) * (0.22f * i) * scale.coerceAtMost(2.2f)
                                drawCircle(
                                    color = gridColor,
                                    radius = r,
                                    center = gridCenter,
                                    style = Stroke(
                                        width = 1.dp.toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
                                    ),
                                )
                            }
                            val axisLen = minOf(w, h) * 0.68f * scale.coerceAtMost(2.2f)
                            drawLine(
                                color = gridColor.copy(alpha = gridColor.alpha * 0.85f),
                                start = Offset(gridCenter.x - axisLen, gridCenter.y),
                                end = Offset(gridCenter.x + axisLen, gridCenter.y),
                                strokeWidth = 0.8.dp.toPx(),
                            )
                            drawLine(
                                color = gridColor.copy(alpha = gridColor.alpha * 0.85f),
                                start = Offset(gridCenter.x, gridCenter.y - axisLen),
                                end = Offset(gridCenter.x, gridCenter.y + axisLen),
                                strokeWidth = 0.8.dp.toPx(),
                            )
                        }
                        // Subtle frame inset
                        drawRoundRect(
                            color = accentInk.copy(alpha = 0.20f),
                            topLeft = Offset(8.dp.toPx(), 8.dp.toPx()),
                            size = androidx.compose.ui.geometry.Size(w - 16.dp.toPx(), h - 16.dp.toPx()),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }

                    val nodeMap = nodes.associateBy { it.placeId }

                    // Curved transit routes connecting virtual world nodes
                    routes.forEach { route ->
                        val from = nodeMap[route.fromPlaceId] ?: return@forEach
                        val to = nodeMap[route.toPlaceId] ?: return@forEach
                        val (fx, fy) = VirtualWorldMapMath.screenOffsetForNode(from.xPct, from.yPct, w, h, scale, panX, panY, rotationDeg)
                        val (tx, ty) = VirtualWorldMapMath.screenOffsetForNode(to.xPct, to.yPct, w, h, scale, panX, panY, rotationDeg)
                        val mx = (fx + tx) * 0.5f
                        val my = (fy + ty) * 0.5f - hypot((tx - fx).toDouble(), (ty - fy).toDouble()).toFloat() * 0.14f
                        val path = Path().apply {
                            moveTo(fx, fy)
                            quadraticTo(mx, my, tx, ty)
                        }
                        drawPath(
                            path = path,
                            color = Color.White.copy(alpha = if (colors.isDark) 0.22f else 0.65f),
                            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                        )
                        drawPath(
                            path = path,
                            color = accentInk.copy(alpha = 0.85f),
                            style = Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), phase = -routeFlow * 34f),
                            ),
                        )
                    }

                    // Landmark nodes + fog mist on undiscovered places
                    nodes.forEach { node ->
                        val (nx, ny) = VirtualWorldMapMath.screenOffsetForNode(node.xPct, node.yPct, w, h, scale, panX, panY, rotationDeg)
                        val isUndiscovered = !node.discovered || node.fogState.equals("unknown", ignoreCase = true)
                        val isSelected = node.placeId == selectedNode?.placeId
                        val isCur = node.placeId == currentNode?.placeId

                        if (isUndiscovered) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        colors.surface.copy(alpha = 0.72f),
                                        colors.surface.copy(alpha = 0.0f),
                                    ),
                                    center = Offset(nx, ny),
                                    radius = 26.dp.toPx(),
                                ),
                                radius = 26.dp.toPx(),
                                center = Offset(nx, ny),
                            )
                        }

                        if (isCur) {
                            drawCircle(
                                color = colors.warmLamp.copy(alpha = (1f - avatarHalo) * 0.40f),
                                radius = (14f + avatarHalo * 16f).dp.toPx(),
                                center = Offset(nx, ny),
                            )
                        } else {
                            val pinColor = when {
                                isSelected -> colors.accentPrimary
                                node.isHome -> colors.warmLamp
                                isUndiscovered -> colors.textTertiary
                                else -> accentInk
                            }
                            drawCircle(color = Color.White, radius = (if (isSelected) 7.5f else 6f).dp.toPx(), center = Offset(nx, ny))
                            drawCircle(color = pinColor, radius = (if (isSelected) 5.2f else 4f).dp.toPx(), center = Offset(nx, ny))
                        }
                    }
                }

                // Crisp upright node labels & companion avatar marker
                if (viewportSize.width > 0 && viewportSize.height > 0) {
                    val w = viewportSize.width.toFloat()
                    val h = viewportSize.height.toFloat()

                    nodes.forEach { node ->
                        val (nx, ny) = VirtualWorldMapMath.screenOffsetForNode(node.xPct, node.yPct, w, h, scale, panX, panY, rotationDeg)
                        if (nx !in -40f..(w + 40f) || ny !in -20f..(h + 20f)) return@forEach
                        val isCur = node.placeId == currentNode?.placeId
                        val isUndiscovered = !node.discovered || node.fogState.equals("unknown", ignoreCase = true)
                        val labelYOffset = if (isCur) 20.dp else 10.dp
                        val lx = (nx - with(density) { 28.dp.toPx() }).roundToInt().coerceIn(4, (viewportSize.width - 72).coerceAtLeast(4))
                        val ly = (ny + with(density) { labelYOffset.toPx() }).roundToInt().coerceIn(4, (viewportSize.height - 26).coerceAtLeast(4))

                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = if (isCur) colors.warmLampSoft.copy(alpha = 0.94f) else colors.frostedCardStrong.copy(alpha = 0.88f),
                            border = BorderStroke(0.8.dp, if (isCur) colors.warmLampBorder else colors.hairlineRim),
                            modifier = Modifier.offset { IntOffset(lx, ly) },
                        ) {
                            Text(
                                text = if (isUndiscovered) "？${node.name}" else node.name,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (isCur) FontWeight.SemiBold else FontWeight.Medium),
                                color = if (isUndiscovered) colors.textTertiary else colors.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }

                    // Companion avatar marker on current node
                    currentNode?.let { cur ->
                        val (cx, cy) = VirtualWorldMapMath.screenOffsetForNode(cur.xPct, cur.yPct, w, h, scale, panX, panY, rotationDeg)
                        val sizeDp = 34.dp
                        val halfPx = with(density) { (sizeDp / 2).toPx() }
                        if (cx in -halfPx..(w + halfPx) && cy in -halfPx..(h + halfPx)) {
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset((cx - halfPx).roundToInt(), (cy - halfPx).roundToInt()) }
                                    .size(sizeDp)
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
                                    modifier = Modifier.size(30.dp),
                                    borderWidth = 0.dp,
                                    fallbackIconSize = 16.dp,
                                    initialStyle = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }

            // Top-left subtle compass reset button when rotated away from North
            MapCompassResetButton(
                rotationDeg = rotationDeg,
                onResetNorth = { transform = transform.copy(rotationDeg = 0f) },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            )

            // Top-right reset view + live map controls
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (scale > 1.02f || abs(panX) > 1f || abs(panY) > 1f || MapTouchGesturePolicy.shouldShowCompassReset(rotationDeg)) {
                    Surface(
                        onClick = {
                            transform = VirtualWorldTransform()
                        },
                        shape = CircleShape,
                        color = Color(0xC9101C18),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MyLocation,
                            contentDescription = "重置世界视野",
                            tint = Color.White,
                            modifier = Modifier
                                .padding(7.dp)
                                .size(16.dp),
                        )
                    }
                }
                if (showOpenLiveMapPill) {
                    Surface(
                        onClick = onOpenLiveMap,
                        shape = CircleShape,
                        color = Color(0xD410221C),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Fullscreen,
                                contentDescription = null,
                                tint = Color(0xFF7FD1A5),
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "全屏世界",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        // Selected landmark detail strip with 1-tap indoor link
        AnimatedVisibility(visible = selectedNode != null) {
            selectedNode?.let { node ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.accentBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (node.isCurrent) "${node.name} · ${roleName}正在这里" else node.name,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (node.summary.isNotBlank()) {
                                Text(
                                    text = node.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (node.indoorSpaceId.isNotBlank()) {
                            Button(
                                onClick = onOpenIndoorStage,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("室内空间", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = colors.warmLamp,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
