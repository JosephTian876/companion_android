package com.companion.space.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import com.companion.space.core.model.CompanionWeather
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

private data class AtmosphereParticle(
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

/**
 * Pure JVM-testable weather classifier supporting complete Chinese weather vocabulary
 * (`小雨/大雨/暴雨/阵雨/雷阵雨/雪/小雪/阴/多云/晴/雾/霾` and common variants) as well as English
 * condition codes. Inspects [CompanionWeather.condition] first, then falls back to
 * [CompanionWeather.label] if [CompanionWeather.condition] is blank or generic `"clear"`.
 */
fun classifyAtmosphereWeather(weather: CompanionWeather): AtmosphereWeatherKind =
    classifyAtmosphereWeatherCondition(
        condition = weather.condition,
        label = weather.label,
    )

/**
 * Pure JVM-testable weather classifier for raw [condition] and optional localized [label] strings.
 */
fun classifyAtmosphereWeatherCondition(
    condition: String,
    label: String = "",
): AtmosphereWeatherKind {
    val fromCondition = classifySpecificToken(condition)
    if (fromCondition != null) return fromCondition

    val fromLabel = classifySpecificToken(label)
    if (fromLabel != null) return fromLabel

    return AtmosphereWeatherKind.CLEAR_SUNNY
}

private fun classifySpecificToken(raw: String): AtmosphereWeatherKind? {
    val text = raw.trim().lowercase()
    if (text.isBlank()) return null

    // 1. Snow & sleet (check before rain so "雨夹雪" renders snow crystals)
    if (text.contains("雪") ||
        text.contains("snow") ||
        text.contains("sleet") ||
        text.contains("blizzard") ||
        text.contains("flurries")
    ) {
        return AtmosphereWeatherKind.SNOW
    }

    // 2. Heavy rain / rainstorm / thunderstorm
    if (text.contains("暴雨") ||
        text.contains("大雨") ||
        text.contains("雷阵雨") ||
        text.contains("雷雨") ||
        text.contains("强阵雨") ||
        text.contains("thunder") ||
        text.contains("storm") ||
        text.contains("heavy rain") ||
        text.contains("downpour")
    ) {
        return AtmosphereWeatherKind.HEAVY_RAIN_STORM
    }

    // 3. Light/moderate rain, drizzle, shower
    if (text.contains("小雨") ||
        text.contains("中雨") ||
        text.contains("阵雨") ||
        text.contains("毛毛雨") ||
        text.contains("细雨") ||
        text.contains("冻雨") ||
        text.contains("雨") ||
        text.contains("rain") ||
        text.contains("drizzle") ||
        text.contains("shower")
    ) {
        return AtmosphereWeatherKind.RAIN
    }

    // 4. Fog, mist, haze, smog, dust
    if (text.contains("雾") ||
        text.contains("霾") ||
        text.contains("沙尘") ||
        text.contains("浮尘") ||
        text.contains("扬沙") ||
        text.contains("fog") ||
        text.contains("mist") ||
        text.contains("haze") ||
        text.contains("smog") ||
        text.contains("dust") ||
        text.contains("smoke")
    ) {
        return AtmosphereWeatherKind.FOG_HAZE
    }

    // 5. Overcast & cloudy (check before clear so "晴间多云" shows soft clouds)
    if (text.contains("阴") ||
        text.contains("多云") ||
        text.contains("少云") ||
        text.contains("overcast") ||
        text.contains("cloud") ||
        text.contains("partly")
    ) {
        return AtmosphereWeatherKind.CLOUDY_OVERCAST
    }

    // 6. Explicit sunny / clear — returns null only when blank/generic "clear" so localized label can refine it
    if (text.contains("晴")) {
        return AtmosphereWeatherKind.CLEAR_SUNNY
    }
    return null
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
 * Zero-Shader-allocation-per-frame subtle ambient weather canvas adapting to companion weather
 * (full Chinese & English vocabulary) and day/night state.
 *
 * Performance architecture:
 * - All radial gradient shaders are pre-cached once inside [Modifier.drawWithCache] whenever
 *   canvas size, palette, or weather category changes (**0 Shader allocations per draw frame**).
 * - Animation phase is read exclusively inside `onDrawBehind` (**0 recompositions per frame**).
 * - Automatically pauses animation when offline (`!isOnline`) or when system reduced-motion is
 *   enabled, rendering a calm zero-cost static wash to preserve battery.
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
    val animate = shouldAnimateAtmosphere(
        enabled = true,
        isOnline = isOnline,
        reducedMotion = reducedMotion,
    )

    val colors = BotanicalTheme.colors
    val weatherKind = remember(weather.condition, weather.label) {
        classifyAtmosphereWeather(weather)
    }
    val isNight = weather.isNight

    val particles = remember(weatherKind, isNight) {
        val count = when (weatherKind) {
            AtmosphereWeatherKind.HEAVY_RAIN_STORM -> 34
            AtmosphereWeatherKind.RAIN -> 24
            AtmosphereWeatherKind.SNOW -> 24
            AtmosphereWeatherKind.FOG_HAZE -> 10
            AtmosphereWeatherKind.CLOUDY_OVERCAST -> 12
            AtmosphereWeatherKind.CLEAR_SUNNY -> 18
        }
        List(count) { idx ->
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
                phase = (idx * 0.91f) % (2f * PI.toFloat()),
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

    val progressState: State<Float> = if (animate) {
        val transition = rememberInfiniteTransition(label = "botanical_atmosphere")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 12000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "atmosphere_phase",
        )
    } else {
        // Static serene wash when offline or reduced-motion: 0 animation frames & 0 wakeups.
        remember { mutableFloatStateOf(0.25f) }
    }

    val glowColor = when (weatherKind) {
        AtmosphereWeatherKind.RAIN,
        AtmosphereWeatherKind.HEAVY_RAIN_STORM,
        -> colors.accentPrimary

        AtmosphereWeatherKind.FOG_HAZE,
        AtmosphereWeatherKind.CLOUDY_OVERCAST,
        -> if (colors.isDark) colors.textSecondary else colors.accentPrimary

        AtmosphereWeatherKind.SNOW -> if (colors.isDark) colors.textPrimary else colors.accentPrimary

        AtmosphereWeatherKind.CLEAR_SUNNY -> colors.warmLamp
    }

    val particleGlowColor = when (weatherKind) {
        AtmosphereWeatherKind.FOG_HAZE -> if (colors.isDark) colors.textSecondary else colors.hairlineRim
        AtmosphereWeatherKind.CLOUDY_OVERCAST -> if (colors.isDark) colors.textTertiary else colors.accentBorder
        AtmosphereWeatherKind.CLEAR_SUNNY -> if (isNight) colors.warmLamp else colors.accentPrimary
        else -> colors.accentPrimary
    }

    val washAlpha = when (weatherKind) {
        AtmosphereWeatherKind.FOG_HAZE -> if (colors.isDark) 0.13f else 0.14f
        AtmosphereWeatherKind.CLOUDY_OVERCAST -> if (colors.isDark) 0.10f else 0.09f
        else -> if (colors.isDark) 0.14f else 0.11f
    }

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
            val twoPi = (2.0 * PI).toFloat()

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

                val progress = progressState.value

                for (idx in particles.indices) {
                    val p = particles[idx]
                    when (weatherKind) {
                        AtmosphereWeatherKind.RAIN,
                        AtmosphereWeatherKind.HEAVY_RAIN_STORM,
                        -> {
                            val fallMult = if (weatherKind == AtmosphereWeatherKind.HEAVY_RAIN_STORM) 4.4f else 3.2f
                            val slantMult = if (weatherKind == AtmosphereWeatherKind.HEAVY_RAIN_STORM) 0.75f else 0.55f
                            val yFrac = (p.seedY + progress * fallMult * p.speedFactor) % 1.15f - 0.08f
                            val xFrac = (p.seedX - progress * slantMult * p.speedFactor + 2f) % 1.1f - 0.05f
                            val start = Offset(xFrac * w, yFrac * h)
                            val len = (14f + p.radiusDp * 6.5f) * density
                            val end = Offset(start.x - len * 0.24f, start.y + len)
                            drawLine(
                                color = rainColor.copy(alpha = p.alpha),
                                start = start,
                                end = end,
                                strokeWidth = p.radiusDp * density * 0.8f,
                                cap = StrokeCap.Round,
                            )
                        }

                        AtmosphereWeatherKind.SNOW -> {
                            val yFrac = (p.seedY + progress * p.speedFactor) % 1.08f - 0.04f
                            val sway = sin(progress * twoPi + p.phase) * p.driftAmplitude * density
                            val x = ((p.seedX * w) + sway + w) % w
                            val y = yFrac * h
                            val r = p.radiusDp * density
                            drawCircle(
                                color = snowColor.copy(
                                    alpha = (if (colors.isDark) p.alpha else p.alpha * 1.35f).coerceIn(0f, 1f),
                                ),
                                radius = r,
                                center = Offset(x, y),
                            )
                        }

                        AtmosphereWeatherKind.FOG_HAZE,
                        AtmosphereWeatherKind.CLOUDY_OVERCAST,
                        -> {
                            val drift = progress * p.speedFactor
                            val x = ((p.seedX + drift) % 1.24f - 0.12f) * w
                            val y = (p.seedY * 0.72f + 0.08f) * h +
                                sin(progress * twoPi + p.phase) * p.driftAmplitude * 0.35f * density
                            val bucket = p.radiusBucketIndex
                            val r = bucketRadiusPx[bucket]
                            val effectiveAlpha = (p.alpha * 1.45f).coerceIn(0f, 0.32f)
                            translate(left = x, top = y) {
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
                            if (isNight) {
                                // Warm window-lamp firefly bokeh (pre-cached Brush + GPU translate)
                                val angle = progress * twoPi * p.speedFactor + p.phase
                                val x = (p.seedX * w) + cos(angle) * p.driftAmplitude * density
                                val y = (p.seedY * h) + sin(angle * 0.8f) * p.driftAmplitude * 0.7f * density
                                val pulse = 0.55f + 0.45f * sin(angle * 2f)
                                val effectiveAlpha = (p.alpha * pulse * 1.3f).coerceIn(0f, 1f)
                                translate(left = x, top = y) {
                                    drawCircle(
                                        brush = cachedGlowBrushes[bucket],
                                        radius = r,
                                        center = Offset.Zero,
                                        alpha = effectiveAlpha,
                                    )
                                }
                            } else {
                                // Soft botanical sunlight motes floating upward gently
                                val yFrac = (p.seedY - progress * 0.45f * p.speedFactor + 2f) % 1.05f
                                val sway = sin(progress * twoPi + p.phase) * p.driftAmplitude * density
                                val x = ((p.seedX * w) + sway + w) % w
                                val y = yFrac * h
                                val effectiveAlpha = (p.alpha * 1.2f).coerceIn(0f, 1f)
                                translate(left = x, top = y) {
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
