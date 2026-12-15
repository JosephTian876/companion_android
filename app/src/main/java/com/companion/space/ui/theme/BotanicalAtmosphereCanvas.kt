package com.companion.space.ui.theme

import android.content.Context
import android.os.PowerManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import com.companion.space.core.model.CompanionWeather
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Normalized atmospheric weather categories mapped from both Chinese and English weather tokens.
 */
enum class AtmosphereWeatherKind {
    CLEAR_SUNNY,
    CLOUDY_OVERCAST,
    RAIN,
    HEAVY_RAIN_STORM,
    SNOW,
    FOG_HAZE,
}

internal data class AtmosphereParticle(
    val seedX: Float,
    val seedY: Float,
    val radiusDp: Float,
    val radiusBucketIndex: Int,
    val speedFactor: Float,
    val driftAmplitude: Float,
    val phase: Float,
    val alpha: Float,
)

private const val GLOW_RADIUS_BUCKETS = 5
private const val BASE_CYCLE_SECONDS = 12f
private const val TWO_PI_F = (2.0 * PI).toFloat()
// Exact common period of cos(a), sin(0.8*a), and sin(2*a) is 10*PI -> C-infinity continuous wrap!
private const val NIGHT_BOKEH_PERIOD_RAD = (10.0 * PI).toFloat()

internal fun positiveMod(value: Float, modulus: Float): Float {
    val rem = value % modulus
    return if (rem < 0f) rem + modulus else rem
}

/**
 * Smooth storybook alpha ramp near screen wrap boundaries so particles gently emerge & dissolve.
 */
internal fun edgeFadeAlpha(normalizedPos: Float, margin: Float = 0.08f): Float {
    if (margin <= 0f) return 1f
    val fadeIn = (normalizedPos / margin).coerceIn(0f, 1f)
    val fadeOut = ((1f - normalizedPos) / margin).coerceIn(0f, 1f)
    return minOf(fadeIn, fadeOut)
}

/**
 * Pure JVM-testable continuous phase accumulator driving [BotanicalAtmosphereCanvas] at 60fps+:
 * - Zero `RepeatMode.Restart` 12-second jumps: every particle advances by monotonic clamped `dt`
 *   using primitive `FloatArray` accumulators (0 object allocations per frame, 0 precision drift).
 * - Guaranteed zero collective teleportation across 60s+ continuous playback for ALL 6 weather kinds.
 */
internal class AtmospherePhaseField(
    val weatherKind: AtmosphereWeatherKind,
    val isNight: Boolean,
    val particles: List<AtmosphereParticle>,
) {
    val count: Int = particles.size
    val posXFrac: FloatArray = FloatArray(count) { idx ->
        val p = particles[idx]
        when (weatherKind) {
            AtmosphereWeatherKind.RAIN, AtmosphereWeatherKind.HEAVY_RAIN_STORM -> positiveMod(p.seedX, RAIN_SPAN_X)
            AtmosphereWeatherKind.FOG_HAZE, AtmosphereWeatherKind.CLOUDY_OVERCAST -> positiveMod(p.seedX, CLOUD_SPAN_X)
            else -> p.seedX
        }
    }
    val posYFrac: FloatArray = FloatArray(count) { idx ->
        val p = particles[idx]
        when (weatherKind) {
            AtmosphereWeatherKind.RAIN, AtmosphereWeatherKind.HEAVY_RAIN_STORM -> positiveMod(p.seedY, RAIN_SPAN_Y)
            AtmosphereWeatherKind.SNOW -> positiveMod(p.seedY, SNOW_SPAN_Y)
            AtmosphereWeatherKind.CLEAR_SUNNY -> positiveMod(p.seedY, SUN_SPAN_Y)
            else -> p.seedY
        }
    }
    val oscAngle: FloatArray = FloatArray(count) { idx -> particles[idx].phase }

    fun step(rawDtSeconds: Float) {
        val dt = rawDtSeconds.coerceIn(0f, MAX_STEP_DT_SECONDS)
        if (dt <= 0f) return
        val cycleFrac = dt / BASE_CYCLE_SECONDS
        val baseOmega = TWO_PI_F * cycleFrac

        for (i in 0 until count) {
            val p = particles[i]
            when (weatherKind) {
                AtmosphereWeatherKind.RAIN,
                AtmosphereWeatherKind.HEAVY_RAIN_STORM,
                -> {
                    val fallMult = if (weatherKind == AtmosphereWeatherKind.HEAVY_RAIN_STORM) 4.4f else 3.2f
                    val slantMult = if (weatherKind == AtmosphereWeatherKind.HEAVY_RAIN_STORM) 0.75f else 0.55f
                    posYFrac[i] = positiveMod(posYFrac[i] + cycleFrac * fallMult * p.speedFactor, RAIN_SPAN_Y)
                    posXFrac[i] = positiveMod(posXFrac[i] - cycleFrac * slantMult * p.speedFactor, RAIN_SPAN_X)
                }

                AtmosphereWeatherKind.SNOW -> {
                    posYFrac[i] = positiveMod(posYFrac[i] + cycleFrac * p.speedFactor, SNOW_SPAN_Y)
                    oscAngle[i] = positiveMod(oscAngle[i] + baseOmega, TWO_PI_F)
                }

                AtmosphereWeatherKind.FOG_HAZE,
                AtmosphereWeatherKind.CLOUDY_OVERCAST,
                -> {
                    posXFrac[i] = positiveMod(posXFrac[i] + cycleFrac * p.speedFactor, CLOUD_SPAN_X)
                    oscAngle[i] = positiveMod(oscAngle[i] + baseOmega, TWO_PI_F)
                }

                AtmosphereWeatherKind.CLEAR_SUNNY -> {
                    if (isNight) {
                        oscAngle[i] = positiveMod(oscAngle[i] + baseOmega * p.speedFactor, NIGHT_BOKEH_PERIOD_RAD)
                    } else {
                        posYFrac[i] = positiveMod(posYFrac[i] - cycleFrac * 0.45f * p.speedFactor, SUN_SPAN_Y)
                        oscAngle[i] = positiveMod(oscAngle[i] + baseOmega, TWO_PI_F)
                    }
                }
            }
        }
    }

    /**
     * Pure pixel center position for particle [index], used both by `onDrawBehind` and 60s continuity tests.
     */
    fun computeNormalizedPosition(index: Int, widthPx: Float, heightPx: Float, density: Float): Offset {
        val p = particles[index]
        return when (weatherKind) {
            AtmosphereWeatherKind.RAIN,
            AtmosphereWeatherKind.HEAVY_RAIN_STORM,
            -> Offset((posXFrac[index] - 0.05f) * widthPx, (posYFrac[index] - 0.08f) * heightPx)

            AtmosphereWeatherKind.SNOW -> {
                val sway = sin(oscAngle[index]) * p.driftAmplitude * density
                val x = positiveMod(p.seedX * widthPx + sway, widthPx)
                val y = (posYFrac[index] - 0.04f) * heightPx
                Offset(x, y)
            }

            AtmosphereWeatherKind.FOG_HAZE,
            AtmosphereWeatherKind.CLOUDY_OVERCAST,
            -> {
                val x = (posXFrac[index] - 0.12f) * widthPx
                val y = (p.seedY * 0.72f + 0.08f) * heightPx +
                    sin(oscAngle[index]) * p.driftAmplitude * 0.35f * density
                Offset(x, y)
            }

            AtmosphereWeatherKind.CLEAR_SUNNY -> {
                if (isNight) {
                    val angle = oscAngle[index]
                    val x = (p.seedX * widthPx) + cos(angle) * p.driftAmplitude * density
                    val y = (p.seedY * heightPx) + sin(angle * 0.8f) * p.driftAmplitude * 0.7f * density
                    Offset(x, y)
                } else {
                    val sway = sin(oscAngle[index]) * p.driftAmplitude * density
                    val x = positiveMod(p.seedX * widthPx + sway, widthPx)
                    val y = posYFrac[index] * heightPx
                    Offset(x, y)
                }
            }
        }
    }

    companion object {
        const val MAX_STEP_DT_SECONDS = 0.05f
        const val RAIN_SPAN_Y = 1.15f
        const val RAIN_SPAN_X = 1.10f
        const val SNOW_SPAN_Y = 1.08f
        const val CLOUD_SPAN_X = 1.24f
        const val SUN_SPAN_Y = 1.05f

        fun createParticles(
            weatherKind: AtmosphereWeatherKind,
            isNight: Boolean,
            powerSaveMode: Boolean = false,
        ): List<AtmosphereParticle> {
            val baseCount = when (weatherKind) {
                AtmosphereWeatherKind.HEAVY_RAIN_STORM -> 34
                AtmosphereWeatherKind.RAIN -> 24
                AtmosphereWeatherKind.SNOW -> 24
                AtmosphereWeatherKind.FOG_HAZE -> 10
                AtmosphereWeatherKind.CLOUDY_OVERCAST -> 12
                AtmosphereWeatherKind.CLEAR_SUNNY -> 18
            }
            val count = if (powerSaveMode) (baseCount * 3 / 5).coerceAtLeast(6) else baseCount
            return List(count) { idx ->
                val f = idx.toFloat()
                val bucket = idx % GLOW_RADIUS_BUCKETS
                AtmosphereParticle(
                    seedX = ((f * 0.618034f) % 1f),
                    seedY = ((f * 0.381966f + 0.13f) % 1f),
                    radiusDp = when (weatherKind) {
                        AtmosphereWeatherKind.HEAVY_RAIN_STORM -> 1.25f + (idx % 3) * 0.35f
                        AtmosphereWeatherKind.RAIN -> 1.05f + (idx % 3) * 0.30f
                        AtmosphereWeatherKind.SNOW -> 2.0f + (idx % 4) * 1.05f
                        AtmosphereWeatherKind.FOG_HAZE -> 18f + bucket * 7f
                        AtmosphereWeatherKind.CLOUDY_OVERCAST -> 13f + bucket * 5.5f
                        AtmosphereWeatherKind.CLEAR_SUNNY -> if (isNight) {
                            3.0f + bucket * 1.45f
                        } else {
                            2.4f + bucket * 1.20f
                        }
                    },
                    radiusBucketIndex = bucket,
                    speedFactor = when (weatherKind) {
                        AtmosphereWeatherKind.HEAVY_RAIN_STORM -> 1.15f + (idx % 5) * 0.18f
                        AtmosphereWeatherKind.FOG_HAZE -> 0.24f + (idx % 4) * 0.08f
                        AtmosphereWeatherKind.CLOUDY_OVERCAST -> 0.30f + (idx % 4) * 0.09f
                        else -> 0.65f + (idx % 5) * 0.16f
                    },
                    driftAmplitude = when (weatherKind) {
                        AtmosphereWeatherKind.FOG_HAZE -> 20f + (idx % 4) * 10f
                        AtmosphereWeatherKind.CLOUDY_OVERCAST -> 14f + (idx % 4) * 8f
                        else -> 8f + (idx % 4) * 6f
                    },
                    phase = (idx * 0.91f) % TWO_PI_F,
                    alpha = when (weatherKind) {
                        AtmosphereWeatherKind.HEAVY_RAIN_STORM -> 0.17f + (idx % 3) * 0.06f
                        AtmosphereWeatherKind.RAIN -> 0.13f + (idx % 3) * 0.05f
                        AtmosphereWeatherKind.SNOW -> 0.18f + (idx % 4) * 0.06f
                        AtmosphereWeatherKind.FOG_HAZE -> 0.12f + (idx % 3) * 0.04f
                        AtmosphereWeatherKind.CLOUDY_OVERCAST -> 0.10f + (idx % 3) * 0.04f
                        AtmosphereWeatherKind.CLEAR_SUNNY -> if (isNight) {
                            0.12f + (idx % 4) * 0.05f
                        } else {
                            0.11f + (idx % 4) * 0.04f
                        }
                    },
                )
            }
        }
    }
}

/**
 * Authoritative WMO Weather Code (0–99) classifier.
 * Eliminates fragile localized weather string matching completely when the server provides `weather_code`.
 */
fun classifyAtmosphereWeatherCode(wmoCode: Int): AtmosphereWeatherKind = when (wmoCode) {
    0, 1 -> AtmosphereWeatherKind.CLEAR_SUNNY
    2, 3 -> AtmosphereWeatherKind.CLOUDY_OVERCAST
    45, 48 -> AtmosphereWeatherKind.FOG_HAZE
    51, 53, 55, 56, 57, 61, 63, 80, 81 -> AtmosphereWeatherKind.RAIN
    65, 66, 67, 82, 95, 96, 99 -> AtmosphereWeatherKind.HEAVY_RAIN_STORM
    71, 73, 75, 77, 85, 86 -> AtmosphereWeatherKind.SNOW
    else -> AtmosphereWeatherKind.CLEAR_SUNNY
}

/**
 * Pure JVM-testable weather classifier prioritizing authoritative WMO [CompanionWeather.weatherCode].
 * Falls back ONLY to canonical machine ASCII [CompanionWeather.condition] / [CompanionWeather.icon]
 * tokens for legacy backends that do not yet transmit `weather_code`. Never reverse-parses localized
 * prose labels.
 */
fun classifyAtmosphereWeather(weather: CompanionWeather): AtmosphereWeatherKind {
    weather.weatherCode?.let { return classifyAtmosphereWeatherCode(it) }
    return classifyAtmosphereWeatherCondition(
        condition = weather.condition,
        icon = weather.icon,
    )
}

/**
 * Legacy-compatible canonical ASCII condition/icon enum mapper (zero localized Chinese substring tables).
 */
fun classifyAtmosphereWeatherCondition(
    condition: String,
    icon: String = "",
): AtmosphereWeatherKind {
    classifyCanonicalAsciiCondition(condition)?.let { return it }
    classifyCanonicalAsciiCondition(icon)?.let { return it }
    return AtmosphereWeatherKind.CLEAR_SUNNY
}

private fun classifyCanonicalAsciiCondition(raw: String): AtmosphereWeatherKind? {
    val token = raw.trim().lowercase().replace('-', '_').replace(' ', '_')
    if (token.isBlank()) return null

    return when {
        token in setOf("snow", "sleet", "blizzard", "flurries", "light_snow", "heavy_snow", "snow_showers") ||
            token.contains("snow") || token.contains("sleet") -> AtmosphereWeatherKind.SNOW

        token in setOf("storm", "thunderstorm", "heavy_rain", "downpour", "rainstorm", "squall") ||
            token.contains("thunder") || token.contains("storm") || token.contains("heavy_rain") ->
            AtmosphereWeatherKind.HEAVY_RAIN_STORM

        token in setOf("rain", "drizzle", "light_drizzle", "light_rain", "moderate_rain", "shower", "showers", "freezing_rain") ||
            token.contains("rain") || token.contains("drizzle") || token.contains("shower") ->
            AtmosphereWeatherKind.RAIN

        token in setOf("fog", "mist", "haze", "smog", "dust", "smoke", "sand") ||
            token.contains("fog") || token.contains("haze") || token.contains("mist") ->
            AtmosphereWeatherKind.FOG_HAZE

        token in setOf("cloudy", "overcast", "partly_cloudy", "mostly_cloudy", "clouds") ||
            token.contains("cloud") || token.contains("overcast") ->
            AtmosphereWeatherKind.CLOUDY_OVERCAST

        token in setOf("clear", "sunny", "fair", "mostly_clear") -> null
        else -> null
    }
}

/**
 * Pure JVM-testable animation gate ensuring zero GPU/CPU wakeups when atmosphere is disabled,
 * companion is offline, or system accessibility reduced-motion is enabled.
 */
fun shouldAnimateAtmosphere(
    enabled: Boolean,
    isOnline: Boolean,
    reducedMotion: Boolean,
): Boolean = enabled && isOnline && !reducedMotion

/**
 * Zero-Shader-allocation, zero-teleport 60fps ambient storybook weather canvas adapting to
 * companion weather (WMO `weather_code` & canonical ASCII fallback) and day/night state.
 *
 * Performance & fluidity architecture:
 * - All radial gradient shaders are pre-cached once inside [Modifier.drawWithCache] whenever
 *   canvas size, palette, or weather category changes (**0 Shader allocations per draw frame**).
 * - Continuous monotonic `withFrameNanos` phase accumulation via [AtmospherePhaseField] (**0
 *   12-second particle teleports**, **0 recompositions per frame**, **0 allocations per frame**).
 * - Smooth animated wash color/alpha transitions when weather or day/night changes.
 * - Automatically adapts particle density on battery saver and pauses cleanly when offline or
 *   when system reduced-motion is enabled.
 */
@Composable
fun BotanicalAtmosphereCanvas(
    weather: CompanionWeather,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    isOnline: Boolean = true,
    respectReducedMotion: Boolean = true,
) {
    if (!enabled) return

    val context = LocalContext.current
    val reducedMotion = remember(context, respectReducedMotion) {
        respectReducedMotion && isSystemReducedMotionEnabled(context)
    }
    val powerSaveMode = remember(context) {
        runCatching {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
        }.getOrDefault(false)
    }
    val animate = shouldAnimateAtmosphere(
        enabled = true,
        isOnline = isOnline,
        reducedMotion = reducedMotion,
    )

    val colors = BotanicalTheme.colors
    val weatherKind = remember(weather.weatherCode, weather.condition, weather.icon, weather.label) {
        classifyAtmosphereWeather(weather)
    }
    val isNight = weather.isNight ?: colors.isDark

    val phaseField = remember(weatherKind, isNight, powerSaveMode) {
        AtmospherePhaseField(
            weatherKind = weatherKind,
            isNight = isNight,
            particles = AtmospherePhaseField.createParticles(
                weatherKind = weatherKind,
                isNight = isNight,
                powerSaveMode = powerSaveMode,
            ),
        )
    }

    val frameTickState = remember { mutableLongStateOf(0L) }
    LaunchedEffect(animate, phaseField) {
        if (!animate) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (isActive) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val dtSec = (frameNanos - lastFrameNanos) / 1_000_000_000f
                    phaseField.step(dtSec)
                    frameTickState.longValue++
                }
                lastFrameNanos = frameNanos
            }
        }
    }

    val targetGlowColor = when (weatherKind) {
        AtmosphereWeatherKind.RAIN,
        AtmosphereWeatherKind.HEAVY_RAIN_STORM,
        -> colors.accentPrimary

        AtmosphereWeatherKind.FOG_HAZE,
        AtmosphereWeatherKind.CLOUDY_OVERCAST,
        -> if (colors.isDark) colors.textSecondary else colors.accentPrimary

        AtmosphereWeatherKind.SNOW -> if (colors.isDark) colors.textPrimary else colors.accentPrimary

        AtmosphereWeatherKind.CLEAR_SUNNY -> colors.warmLamp
    }
    val glowColor by animateColorAsState(
        targetValue = targetGlowColor,
        animationSpec = BotanicalMotion.effectsDefault(),
        label = "atmosphere_wash_color",
    )

    val particleGlowColor = when (weatherKind) {
        AtmosphereWeatherKind.FOG_HAZE -> if (colors.isDark) colors.textSecondary else colors.hairlineRim
        AtmosphereWeatherKind.CLOUDY_OVERCAST -> if (colors.isDark) colors.textTertiary else colors.accentBorder
        AtmosphereWeatherKind.CLEAR_SUNNY -> if (isNight) colors.warmLamp else colors.accentPrimary
        else -> colors.accentPrimary
    }

    val targetWashAlpha = when (weatherKind) {
        AtmosphereWeatherKind.FOG_HAZE -> if (colors.isDark) 0.13f else 0.14f
        AtmosphereWeatherKind.CLOUDY_OVERCAST -> if (colors.isDark) 0.10f else 0.09f
        else -> if (colors.isDark) 0.14f else 0.11f
    }
    val washAlpha by animateFloatAsState(
        targetValue = targetWashAlpha,
        animationSpec = BotanicalMotion.effectsDefault(),
        label = "atmosphere_wash_alpha",
    )

    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val washRadius = (w * 0.65f).coerceAtLeast(1f)
            val washCenter = Offset(w * 0.84f, h * 0.18f)

            // Pre-cached top-right atmospheric wash Shader (0 allocations per animation frame).
            val cachedWashBrush = Brush.radialGradient(
                colors = listOf(
                    glowColor.copy(alpha = washAlpha),
                    Color.Transparent,
                ),
                center = washCenter,
                radius = washRadius,
            )

            // Pre-cached origin-centered radial glow Shaders per bucket (0 allocations per frame!).
            val bucketRadiusPx = FloatArray(GLOW_RADIUS_BUCKETS) { bucket ->
                val radiusDp = when (weatherKind) {
                    AtmosphereWeatherKind.FOG_HAZE -> (18f + bucket * 7f) * 2.4f
                    AtmosphereWeatherKind.CLOUDY_OVERCAST -> (13f + bucket * 5.5f) * 2.2f
                    AtmosphereWeatherKind.CLEAR_SUNNY -> if (isNight) {
                        (3.0f + bucket * 1.45f) * 2.6f
                    } else {
                        (2.4f + bucket * 1.20f) * 2.2f
                    }
                    else -> 8f
                }
                (radiusDp * density).coerceAtLeast(1f)
            }
            val cachedGlowBrushes = Array(GLOW_RADIUS_BUCKETS) { bucket ->
                Brush.radialGradient(
                    colors = listOf(particleGlowColor, Color.Transparent),
                    center = Offset.Zero,
                    radius = bucketRadiusPx[bucket],
                )
            }

            val rainColor = colors.accentPrimary
            val snowColor = if (colors.isDark) Color.White else colors.accentPrimary.copy(alpha = 0.72f)
            val particles = phaseField.particles

            onDrawBehind {
                if (w <= 0f || h <= 0f) return@onDrawBehind

                // 1. Static or animated ambient top-right atmospheric wash (pre-cached Brush).
                drawCircle(
                    brush = cachedWashBrush,
                    radius = washRadius,
                    center = washCenter,
                )

                // If offline or reduced-motion, keep only the tranquil ambient wash (0 particle motion).
                if (!animate) return@onDrawBehind

                // Read monotonic frame tick strictly inside draw phase (0 recompositions per frame!)
                @Suppress("UNUSED_VARIABLE")
                val tick = frameTickState.longValue

                for (idx in particles.indices) {
                    val p = particles[idx]
                    when (weatherKind) {
                        AtmosphereWeatherKind.RAIN,
                        AtmosphereWeatherKind.HEAVY_RAIN_STORM,
                        -> {
                            val start = phaseField.computeNormalizedPosition(idx, w, h, density)
                            val yNorm = phaseField.posYFrac[idx] / AtmospherePhaseField.RAIN_SPAN_Y
                            val len = (14f + p.radiusDp * 6.5f) * density
                            val end = Offset(start.x - len * 0.24f, start.y + len)
                            drawLine(
                                color = rainColor.copy(alpha = (p.alpha * edgeFadeAlpha(yNorm, 0.06f)).coerceIn(0f, 1f)),
                                start = start,
                                end = end,
                                strokeWidth = p.radiusDp * density * 0.8f,
                                cap = StrokeCap.Round,
                            )
                        }

                        AtmosphereWeatherKind.SNOW -> {
                            val pos = phaseField.computeNormalizedPosition(idx, w, h, density)
                            val yNorm = phaseField.posYFrac[idx] / AtmospherePhaseField.SNOW_SPAN_Y
                            val r = p.radiusDp * density
                            val baseAlpha = if (colors.isDark) p.alpha else p.alpha * 1.35f
                            drawCircle(
                                color = snowColor.copy(
                                    alpha = (baseAlpha * edgeFadeAlpha(yNorm, 0.07f)).coerceIn(0f, 1f),
                                ),
                                radius = r,
                                center = pos,
                            )
                        }

                        AtmosphereWeatherKind.FOG_HAZE,
                        AtmosphereWeatherKind.CLOUDY_OVERCAST,
                        -> {
                            val pos = phaseField.computeNormalizedPosition(idx, w, h, density)
                            val xNorm = phaseField.posXFrac[idx] / AtmospherePhaseField.CLOUD_SPAN_X
                            val bucket = p.radiusBucketIndex
                            val r = bucketRadiusPx[bucket]
                            val effectiveAlpha = (p.alpha * 1.45f * edgeFadeAlpha(xNorm, 0.10f)).coerceIn(0f, 0.32f)
                            translate(left = pos.x, top = pos.y) {
                                drawCircle(
                                    brush = cachedGlowBrushes[bucket],
                                    radius = r,
                                    center = Offset.Zero,
                                    alpha = effectiveAlpha,
                                )
                            }
                        }

                        AtmosphereWeatherKind.CLEAR_SUNNY -> {
                            val bucket = p.radiusBucketIndex
                            val r = bucketRadiusPx[bucket]
                            val pos = phaseField.computeNormalizedPosition(idx, w, h, density)
                            if (isNight) {
                                val angle = phaseField.oscAngle[idx]
                                val pulse = 0.55f + 0.45f * sin(angle * 2f)
                                val effectiveAlpha = (p.alpha * pulse * 1.3f).coerceIn(0f, 1f)
                                translate(left = pos.x, top = pos.y) {
                                    drawCircle(
                                        brush = cachedGlowBrushes[bucket],
                                        radius = r,
                                        center = Offset.Zero,
                                        alpha = effectiveAlpha,
                                    )
                                }
                            } else {
                                val yNorm = phaseField.posYFrac[idx] / AtmospherePhaseField.SUN_SPAN_Y
                                val effectiveAlpha = (p.alpha * 1.2f * edgeFadeAlpha(yNorm, 0.08f)).coerceIn(0f, 1f)
                                translate(left = pos.x, top = pos.y) {
                                    drawCircle(
                                        brush = cachedGlowBrushes[bucket],
                                        radius = r,
                                        center = Offset.Zero,
                                        alpha = effectiveAlpha,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
