package com.companion.space.feature.map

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.theme.BotanicalTheme
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Real interactive native Jetpack Compose tile-backed world map for the Map card:
 * - Renders crisp zero-API-key raster tiles via [DualCityTileLoader]
 *   (paired PC `/map/api/tiles/{source}/{z}/{x}/{y}`, Esri World Street / Dark Gray, and OSM
 *   with memory/disk LruCache + offline world coastline vector layer underneath).
 * - Projects the exact spherical geodesic great-circle arc between user & companion coordinates.
 * - Draws a pulsing emerald pin for the user and a real circular avatar marker for the companion.
 * - Supports smooth pinch-to-zoom & drag-to-pan plus a top-right `实景地球` pill to open
 *   the full interactive `/map/` 3D Earth WebView.
 */
@Composable
fun DualCityTileMapCanvas(
    roleName: String,
    companionAvatarUrl: String,
    customAvatarPath: String,
    userPoint: LatLngPoint?,
    companionPoint: LatLngPoint?,
    gatewayBaseUrl: String?,
    pairingId: String,
    allowExternalTiles: Boolean,
    tileLoader: DualCityTileLoader?,
    showOpenEarthPill: Boolean,
    onOpenLiveEarth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val density = LocalDensity.current
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var userInteracted by remember { mutableStateOf(false) }
    var recenterTick by remember { mutableIntStateOf(0) }

    val autoCamera = remember(userPoint, companionPoint, viewportSize, recenterTick) {
        DualCityTileMapMath.computeFramingCamera(
            userPoint = userPoint,
            companionPoint = companionPoint,
            viewportWidthPx = viewportSize.width.toFloat(),
            viewportHeightPx = viewportSize.height.toFloat(),
        )
    }

    var camera by remember { mutableStateOf(autoCamera) }
    LaunchedEffect(autoCamera, userInteracted) {
        if (!userInteracted) {
            camera = autoCamera
        }
    }

    val visibleTiles = remember(camera, viewportSize) {
        DualCityTileMapMath.computeVisibleTiles(
            camera = camera,
            viewportWidthPx = viewportSize.width.toFloat(),
            viewportHeightPx = viewportSize.height.toFloat(),
        )
    }

    val loaded = remember(gatewayBaseUrl, pairingId, allowExternalTiles, colors.isDark) {
        mutableStateMapOf<Triple<Int, Int, Int>, RasterTile>()
    }
    val visibleIds = remember(visibleTiles) { visibleTiles.map { Triple(it.z, it.x, it.y) }.distinct() }
    for (tile in visibleIds) {
        key(tile, gatewayBaseUrl, pairingId, allowExternalTiles, colors.isDark) {
            DisposableEffect(loaded, tileLoader) {
                onDispose { loaded.remove(tile) }
            }
            LaunchedEffect(loaded, tileLoader) {
                val loader = tileLoader ?: return@LaunchedEffect
                val result = loader.loadTile(
                    tile.first, tile.second, tile.third, gatewayBaseUrl, colors.isDark,
                    pairingId, allowExternalTiles,
                )
                if (result != null) loaded[tile] = result
            }
        }
    }
    val arc = remember(userPoint, companionPoint) {
        if (userPoint != null && companionPoint != null) {
            DualCityTileMapMath.sampleGeodesicArc(userPoint, companionPoint, steps = 44)
        } else emptyList()
    }

    // Keep State<Float> references and read `.value` EXCLUSIVELY inside Canvas DrawScope -> 0 recompositions/frame!
    val transition = rememberInfiniteTransition(label = "dual_city_tile_arc")
    val pulseTState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "arc_traveler",
    )
    val pinPulseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "user_pin_pulse",
    )

    val oceanColor = if (colors.isDark) Color(0xFF0E1D26) else Color(0xFFDCEBF2)
    val landColor = if (colors.isDark) Color(0xFF1A312C) else Color(0xFFEDF2E8)
    val landBorderColor = if (colors.isDark) Color(0xFF2B4D44) else Color(0xFFC9DAC6)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(228.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(oceanColor)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
            .onSizeChanged { viewportSize = it },
    ) {
        // Dedicated interactive map surface layer below HUD controls so 1-finger pan and 2-finger
        // focal pinch-zoom / twist-rotate never fight the enclosing LazyColumn or HUD buttons.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .mapTouchGestures(
                    isRotated = MapTouchGesturePolicy.shouldShowCompassReset(camera.rotationDeg),
                    onTransform = { prevCentroid, currCentroid, _, zoom, rotationDelta ->
                        userInteracted = true
                        camera = DualCityTileMapMath.applyTransformGesture(
                            camera = camera,
                            viewportWidthPx = viewportSize.width.toFloat(),
                            viewportHeightPx = viewportSize.height.toFloat(),
                            previousCentroidX = prevCentroid.x,
                            previousCentroidY = prevCentroid.y,
                            currentCentroidX = currCentroid.x,
                            currentCentroidY = currCentroid.y,
                            zoomFactor = zoom,
                            rotationDeltaDeg = rotationDelta,
                        )
                    },
                ),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val pulseT = pulseTState.value
                val pinPulse = pinPulseState.value
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas
                val unrotatedCamera = camera.copy(rotationDeg = 0f)

                rotate(degrees = camera.rotationDeg, pivot = Offset(w / 2f, h / 2f)) {
                    // 1. Instant offline world landmass coastline silhouette beneath tiles
                    for (poly in DualCityTileMapMath.OFFLINE_WORLD_POLYGONS) {
                        if (poly.size < 3) continue
                        val path = Path()
                        var prevX: Float? = null
                        poly.forEachIndexed { idx, pt ->
                            val (sx, sy) = DualCityTileMapMath.projectToScreen(pt, unrotatedCamera, w, h)
                            if (idx == 0 || (prevX != null && kotlin.math.abs(sx - prevX!!) > w * 0.6f)) {
                                path.moveTo(sx, sy)
                            } else {
                                path.lineTo(sx, sy)
                            }
                            prevX = sx
                        }
                        path.close()
                        drawPath(path = path, color = landColor, style = Fill)
                        drawPath(path = path, color = landBorderColor, style = Stroke(width = 1.dp.toPx()))
                    }

                    // 2. Real crisp raster map tiles drawn edge-to-edge
                    for (tile in visibleTiles) {
                        val bmp = loaded[Triple(tile.z, tile.x, tile.y)]?.bitmap ?: continue
                        val left = floor(tile.drawLeftPx).toInt()
                        val top = floor(tile.drawTopPx).toInt()
                        val tileDim = ceil(tile.drawSizePx).toInt() + 1
                        drawImage(
                            image = bmp.asImageBitmap(),
                            dstOffset = IntOffset(left, top),
                            dstSize = IntSize(tileDim, tileDim),
                        )
                    }

                    // 3. Exact spherical geodesic great-circle arc connecting user <-> companion
                    if (userPoint != null && companionPoint != null) {
                        val arcPoints = arc.map { pt ->
                            val (sx, sy) = DualCityTileMapMath.projectToScreen(pt, unrotatedCamera, w, h)
                            Offset(sx, sy)
                        }
                        if (arcPoints.size >= 2) {
                            val arcPath = Path().apply {
                                moveTo(arcPoints.first().x, arcPoints.first().y)
                                for (i in 1 until arcPoints.size) {
                                    lineTo(arcPoints[i].x, arcPoints[i].y)
                                }
                            }
                            // Soft glow shadow under geodesic arc
                            drawPath(
                                path = arcPath,
                                color = colors.accentPrimary.copy(alpha = 0.28f),
                                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                            )
                            // Primary dashed botanical gradient geodesic arc
                            drawPath(
                                path = arcPath,
                                brush = Brush.linearGradient(
                                    colors = listOf(colors.accentPrimary, colors.warmLamp),
                                    start = arcPoints.first(),
                                    end = arcPoints.last(),
                                ),
                                style = Stroke(
                                    width = 2.6.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f), phase = -pulseT * 64f),
                                ),
                            )
                            // Animated traveling light dot along the exact great-circle curve
                            val exactIdx = (pulseT * (arcPoints.size - 1)).coerceIn(0f, (arcPoints.size - 1).toFloat())
                            val i0 = floor(exactIdx).toInt()
                            val i1 = (i0 + 1).coerceAtMost(arcPoints.size - 1)
                            val frac = exactIdx - i0
                            val traveler = Offset(
                                x = arcPoints[i0].x + (arcPoints[i1].x - arcPoints[i0].x) * frac,
                                y = arcPoints[i0].y + (arcPoints[i1].y - arcPoints[i0].y) * frac,
                            )
                            drawCircle(
                                color = colors.warmLamp.copy(alpha = 0.34f),
                                radius = 9.dp.toPx(),
                                center = traveler,
                            )
                            drawCircle(
                                color = Color.White,
                                radius = 3.5.dp.toPx(),
                                center = traveler,
                            )
                        }
                    }
                }

                // Subtle dark/warm atmospheric edge vignette for clean HUD readability
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = if (colors.isDark) 0.14f else 0.04f),
                            Color.Transparent,
                            Color.Black.copy(alpha = if (colors.isDark) 0.18f else 0.06f),
                        ),
                    ),
                )

                // 4. User pulsing emerald pin at exact rotated screen projection
                if (userPoint != null) {
                    val (ux, uy) = DualCityTileMapMath.projectToScreen(userPoint, camera, w, h)
                    val center = Offset(ux, uy)
                    drawCircle(
                        color = colors.accentPrimary.copy(alpha = (1f - pinPulse) * 0.38f),
                        radius = (8f + pinPulse * 14f).dp.toPx(),
                        center = center,
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 7.5.dp.toPx(),
                        center = center,
                    )
                    drawCircle(
                        color = colors.accentPrimary,
                        radius = 5.2.dp.toPx(),
                        center = center,
                    )
                }
            }

            // 5. Companion upright circular avatar marker overlaid at exact projected screen coord
            if (companionPoint != null && viewportSize.width > 0 && viewportSize.height > 0) {
                val (cx, cy) = DualCityTileMapMath.projectToScreen(
                    companionPoint,
                    camera,
                    viewportSize.width.toFloat(),
                    viewportSize.height.toFloat(),
                )
                val markerSizeDp = 34.dp
                val halfPx = with(density) { (markerSizeDp / 2).toPx() }
                if (cx in -halfPx..(viewportSize.width + halfPx) && cy in -halfPx..(viewportSize.height + halfPx)) {
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = (cx - halfPx).roundToInt(),
                                    y = (cy - halfPx).roundToInt(),
                                )
                            }
                            .size(markerSizeDp)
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

        val sources = loaded.values.map { it.attribution }.distinct()
        Text(
            text = sources.joinToString(" · ").ifBlank { "本地示意图" },
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart)
                .background(Color.Black.copy(alpha = 0.75f))
                .padding(horizontal = 6.dp, vertical = 3.dp),
        )

        // Top-left subtle compass reset button when rotated away from North
        MapCompassResetButton(
            rotationDeg = camera.rotationDeg,
            onResetNorth = { camera = camera.copy(rotationDeg = 0f) },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp),
        )

        // 6. Top-right crisp translucent controls: optional re-center + `⛶ 实景地球` pill
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (userInteracted) {
                Surface(
                    onClick = {
                        userInteracted = false
                        recenterTick++
                    },
                    shape = CircleShape,
                    color = Color(0xC9101C18),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "重置地图视角",
                        tint = Color.White,
                        modifier = Modifier
                            .padding(7.dp)
                            .size(16.dp),
                    )
                }
            }

            if (showOpenEarthPill) {
                Surface(
                    onClick = onOpenLiveEarth,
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
                            text = "实景地球",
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
}
