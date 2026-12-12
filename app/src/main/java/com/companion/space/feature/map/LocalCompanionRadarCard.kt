package com.companion.space.feature.map

import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radar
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.SavedPlace
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class RadarRangeOption(val label: String, val maxMeters: Double?) {
    UNLIMITED("不限", null),
    ONE_KM("1 km", 1_000.0),
    TEN_KM("10 km", 10_000.0),
    FIFTY_KM("50 km", 50_000.0),
}

data class RadarPlaceBlip(
    val place: SavedPlace,
    val distanceMeters: Double,
    val bearingDegrees: Double,
    val isInside: Boolean,
)

/**
 * Pure geometry & daily-stats helpers for Local Companion Radar & Daily Track summary.
 */
object LocationStatsAndRadarMath {

    fun computeBearingDegrees(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(lon2 - lon1)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        val deg = Math.toDegrees(atan2(y, x))
        return (deg + 360.0) % 360.0
    }

    fun formatDirectionCompass(bearingDeg: Double): String {
        val dirs = listOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")
        val idx = (((bearingDeg + 22.5) % 360.0) / 45.0).toInt().coerceIn(0, 7)
        return dirs[idx]
    }

    fun formatDistanceCompact(meters: Double): String = when {
        meters < 1000.0 -> "${meters.toInt()} m"
        meters < 10_000.0 -> String.format(Locale.US, "%.2f km", meters / 1000.0)
        else -> String.format(Locale.US, "%.1f km", meters / 1000.0)
    }

    fun computeDailyTrailDistanceMeters(trail: List<LocationTrailPoint>): Double {
        if (trail.size < 2) return 0.0
        val chronological = trail.sortedBy { it.recordedAtMs }
        var total = 0.0
        for (i in 1 until chronological.size) {
            val prev = chronological[i - 1]
            val cur = chronological[i]
            if (prev.motionState.equals("stationary", ignoreCase = true) ||
                cur.motionState.equals("stationary", ignoreCase = true)
            ) {
                continue
            }
            if (prev.accuracyMeters <= 0f || cur.accuracyMeters <= 0f ||
                prev.accuracyMeters > 35f || cur.accuracyMeters > 35f
            ) {
                continue
            }
            val (prevLat, prevLon) = CoordinateSystemDetector.toCanonicalWgs84(
                prev.latitude,
                prev.longitude,
                prev.coordSystem,
            )
            val (curLat, curLon) = CoordinateSystemDetector.toCanonicalWgs84(
                cur.latitude,
                cur.longitude,
                cur.coordSystem,
            )
            val step = CoordinateSystemDetector.distanceMeters(prevLat, prevLon, curLat, curLon)
            val minStepM = maxOf(20.0, (prev.accuracyMeters + cur.accuracyMeters).toDouble())
            // Ignore overlapping accuracy noise and obvious teleport glitches > 50km in a single step
            if (step >= minStepM && step <= 50_000.0) {
                total += step
            }
        }
        return total
    }

    fun computeLiveStaySeconds(
        snapshot: LocationSnapshot?,
        latestTrail: LocationTrailPoint? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        if (snapshot != null && snapshot.arrivedAt > 0.0) {
            val fromArrived = ((nowMs / 1000.0) - snapshot.arrivedAt).toInt().coerceAtLeast(0)
            return maxOf(fromArrived, snapshot.staySeconds.coerceAtLeast(0))
        }
        if (snapshot != null && snapshot.staySeconds > 0) {
            val extra = if (snapshot.capturedAt > 0.0) {
                ((nowMs / 1000.0) - snapshot.capturedAt).toInt().coerceAtLeast(0)
            } else {
                0
            }
            return snapshot.staySeconds + extra
        }
        val firstMs = latestTrail?.firstRecordedAtMs?.takeIf { it > 0L } ?: 0L
        if (firstMs > 0L && nowMs > firstMs) {
            return ((nowMs - firstMs) / 1000L).toInt().coerceAtLeast(0)
        }
        return 0
    }

    fun formatStayDuration(seconds: Int): String {
        if (seconds <= 0) return "刚抵达"
        val mins = seconds / 60
        val hours = mins / 60
        val remMins = mins % 60
        return when {
            hours > 0 && remMins > 0 -> "${hours}小时${remMins}分"
            hours > 0 -> "${hours}小时"
            mins > 0 -> "${mins}分钟"
            else -> "不足1分钟"
        }
    }

    /**
     * Computes trailing phosphor glow intensity `[0f..1f]` for a radar blip at [blipBearingDeg]
     * as the clockwise sweep beam passes [sweepAngleDeg] (0° = North, clockwise).
     */
    fun computeSweepTrailIntensity(
        blipBearingDeg: Double,
        sweepAngleDeg: Float,
        trailArcDeg: Float = 74f,
    ): Float {
        if (trailArcDeg <= 0f) return 0f
        val normSweep = ((sweepAngleDeg % 360f) + 360f) % 360f
        val normBlip = (((blipBearingDeg % 360.0) + 360.0) % 360.0).toFloat()
        val delta = ((normSweep - normBlip) % 360f + 360f) % 360f
        if (delta > trailArcDeg) return 0f
        val linear = 1f - (delta / trailArcDeg)
        return (linear * linear).coerceIn(0f, 1f)
    }
}

/**
 * Local Companion Radar Card displaying relative distance & compass direction to saved places
 * around the user's current coordinates with a customizable range filter (`不限` / `1km` / `10km` / `50km`).
 */
@Composable
fun LocalCompanionRadarCard(
    currentSnapshot: LocationSnapshot?,
    savedPlaces: List<SavedPlace>,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    var rangeOption by remember { mutableStateOf(RadarRangeOption.TEN_KM) }

    val curWgs = currentSnapshot?.takeIf { it.available }?.let { snap ->
        val rawLat = snap.exactLatitude ?: snap.latitude
        val rawLon = snap.exactLongitude ?: snap.longitude
        CoordinateSystemDetector.toCanonicalWgs84(rawLat, rawLon, snap.coordSystem)
    }
    val curLat = curWgs?.first
    val curLon = curWgs?.second

    val blips = remember(curLat, curLon, savedPlaces, rangeOption) {
        if (curLat == null || curLon == null) {
            emptyList()
        } else {
            savedPlaces.map { place ->
                val (placeLat, placeLon) = CoordinateSystemDetector.toCanonicalWgs84(
                    place.latitude,
                    place.longitude,
                    place.coordSystem,
                )
                val dist = CoordinateSystemDetector.distanceMeters(curLat, curLon, placeLat, placeLon)
                val bearing = LocationStatsAndRadarMath.computeBearingDegrees(curLat, curLon, placeLat, placeLon)
                RadarPlaceBlip(
                    place = place,
                    distanceMeters = dist,
                    bearingDegrees = bearing,
                    isInside = dist <= place.radiusMeters.toDouble(),
                )
            }
                .filter { blip -> rangeOption.maxMeters == null || blip.distanceMeters <= rangeOption.maxMeters!! }
                .sortedBy { it.distanceMeters }
        }
    }

    val radarScaleMeters = rangeOption.maxMeters
        ?: (blips.maxOfOrNull { it.distanceMeters }?.coerceAtLeast(500.0) ?: 1_000.0)

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = colors.frostedCardStrong,
        contentPadding = PaddingValues(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Radar,
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "附近地点雷达",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "以你当前位置为中心，查看常用地点的方位与直线距离",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        CompanionSegmentedBar(
            items = RadarRangeOption.entries.map { SegmentedTabItem(it, it.label) },
            selectedValue = rangeOption,
            onSelect = { rangeOption = it },
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Silky 60/120fps sweeping radar beam + concentric sonar pulse animation.
        // Keep State<Float> references and read `.value` EXCLUSIVELY inside Canvas DrawScope
        // -> 0 recompositions/frame for the enclosing radar card and segmented controls!
        val radarTransition = rememberInfiniteTransition(label = "nearby_radar_sweep")
        val sweepAngleState = radarTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "radar_sweep_angle",
        )
        val sonarPulseState = radarTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "radar_sonar_pulse",
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(228.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val sweepAngleDeg = sweepAngleState.value
                val sonarPulse = sonarPulseState.value
                val cx = size.width / 2f
                val cy = size.height / 2f
                val maxR = min(cx, cy) * 0.76f
                val center = Offset(cx, cy)

                // Soft botanical radial dial glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            colors.accentPrimary.copy(alpha = if (colors.isDark) 0.14f else 0.08f),
                            colors.accentPrimary.copy(alpha = if (colors.isDark) 0.04f else 0.02f),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = maxR,
                    ),
                    radius = maxR,
                    center = center,
                )

                // Concentric radar range rings + outer degree ticks
                listOf(0.33f, 0.66f, 1.0f).forEachIndexed { idx, frac ->
                    drawCircle(
                        color = colors.hairlineRim.copy(alpha = if (idx == 2) 0.9f else 0.65f),
                        radius = maxR * frac,
                        center = center,
                        style = Stroke(width = (if (idx == 2) 1.4f else 1.0f) * density),
                    )
                }
                for (deg in 0 until 360 step 30) {
                    val rad = Math.toRadians(deg - 90.0)
                    val isCardinal = deg % 90 == 0
                    val innerFrac = if (isCardinal) 0.91f else 0.95f
                    drawLine(
                        color = colors.hairlineRim.copy(alpha = if (isCardinal) 0.95f else 0.55f),
                        start = Offset(cx + (maxR * innerFrac * cos(rad)).toFloat(), cy + (maxR * innerFrac * sin(rad)).toFloat()),
                        end = Offset(cx + (maxR * cos(rad)).toFloat(), cy + (maxR * sin(rad)).toFloat()),
                        strokeWidth = (if (isCardinal) 1.4f else 0.9f) * density,
                    )
                }

                // Crosshair axes (N-S, E-W)
                drawLine(colors.hairlineRim.copy(alpha = 0.5f), Offset(cx, cy - maxR), Offset(cx, cy + maxR), strokeWidth = 1f)
                drawLine(colors.hairlineRim.copy(alpha = 0.5f), Offset(cx - maxR, cy), Offset(cx + maxR, cy), strokeWidth = 1f)

                // Expanding concentric sonar pulse wave from center
                drawCircle(
                    color = colors.accentPrimary.copy(alpha = (1f - sonarPulse) * 0.42f),
                    radius = (maxR * (0.10f + sonarPulse * 0.90f)),
                    center = center,
                    style = Stroke(width = 1.8f * density),
                )

                // Translucent conic radar sweep sector trailing 78° behind the leading beam
                // Sweep gradient runs 0..1 clockwise from 3 o'clock (0°); rotate so 1.0 lands on sweepAngleDeg (North = -90°)
                rotate(degrees = sweepAngleDeg - 90f, pivot = center) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colorStops = arrayOf(
                                0.00f to Color.Transparent,
                                0.78f to Color.Transparent,
                                0.89f to colors.accentPrimary.copy(alpha = if (colors.isDark) 0.12f else 0.09f),
                                0.96f to colors.accentPrimary.copy(alpha = if (colors.isDark) 0.28f else 0.20f),
                                1.00f to colors.accentPrimary.copy(alpha = if (colors.isDark) 0.46f else 0.34f),
                            ),
                            center = center,
                        ),
                        radius = maxR,
                        center = center,
                    )
                }

                // Crisp luminous leading phosphor edge beam
                val beamRad = Math.toRadians(sweepAngleDeg - 90.0)
                val beamEnd = Offset(
                    cx + (maxR * cos(beamRad)).toFloat(),
                    cy + (maxR * sin(beamRad)).toFloat(),
                )
                drawLine(
                    color = colors.accentPrimary.copy(alpha = 0.30f),
                    start = center,
                    end = beamEnd,
                    strokeWidth = 4.2f * density,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = colors.accentPrimary.copy(alpha = 0.92f),
                    start = center,
                    end = beamEnd,
                    strokeWidth = 1.6f * density,
                    cap = StrokeCap.Round,
                )

                // User center pin with soft halo
                drawCircle(color = colors.accentPrimary.copy(alpha = 0.24f), radius = 12f * density, center = center)
                drawCircle(color = Color.White, radius = 6.5f * density, center = center)
                drawCircle(color = colors.accentPrimary, radius = 4.6f * density, center = center)

                // Saved place blips with dynamic phosphor bloom when sweep passes over them
                blips.forEach { blip ->
                    val norm = (blip.distanceMeters / radarScaleMeters).coerceIn(0.10, 0.94).toFloat()
                    val rad = Math.toRadians(blip.bearingDegrees - 90.0)
                    val bx = cx + (maxR * norm * cos(rad)).toFloat()
                    val by = cy + (maxR * norm * sin(rad)).toFloat()
                    val blipCenter = Offset(bx, by)
                    val dotColor = if (blip.isInside) colors.success else colors.warmLamp
                    val sweepGlow = LocationStatsAndRadarMath.computeSweepTrailIntensity(
                        blipBearingDeg = blip.bearingDegrees,
                        sweepAngleDeg = sweepAngleDeg,
                    )
                    if (sweepGlow > 0.02f) {
                        drawCircle(
                            color = dotColor.copy(alpha = 0.45f * sweepGlow),
                            radius = (10f + 9f * sweepGlow) * density,
                            center = blipCenter,
                        )
                    }
                    drawCircle(color = dotColor.copy(alpha = 0.28f), radius = 9.5f * density, center = blipCenter)
                    drawCircle(color = dotColor, radius = (4.8f + 1.4f * sweepGlow) * density, center = blipCenter)
                }
            }

            // Crisp cardinal compass markings (N / E / S / W) + active range pill
            Text(
                text = "N",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.accentPrimary,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp),
            )
            Text(
                text = "S",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textTertiary,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp),
            )
            Text(
                text = "W",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textTertiary,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 14.dp),
            )
            Text(
                text = "E",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textTertiary,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 14.dp),
            )
            Surface(
                shape = CircleShape,
                color = colors.surface.copy(alpha = 0.85f),
                border = BorderStroke(0.8.dp, colors.hairlineRim),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
            ) {
                Text(
                    text = rangeOption.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (curLat == null || curLon == null) {
            Text(
                text = "开启定位并获取一次位置后，即可在雷达中显示周边地点方位。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        } else if (blips.isEmpty()) {
            Text(
                text = "当前筛选范围内没有常用地点，可切换更大范围或在「位置隐私」中添加地点。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                blips.take(6).forEach { blip ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (blip.isInside) colors.success else colors.warmLamp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = blip.place.name + if (blip.place.parentName.isNotBlank()) " · ${blip.place.parentName}" else "",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${LocationStatsAndRadarMath.formatDirectionCompass(blip.bearingDegrees)}方向 · ${LocationStatsAndRadarMath.formatDistanceCompact(blip.distanceMeters)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = if (blip.isInside) colors.accentSoft else colors.surface,
                            border = BorderStroke(1.dp, if (blip.isInside) colors.accentBorder else colors.hairlineRim),
                        ) {
                            Text(
                                text = if (blip.isInside) "范围内" else "范围外",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (blip.isInside) colors.accentPrimary else colors.textTertiary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
