package com.companion.space.ui.theme

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure JVM-testable capability and parameter policy for Botanical GPU frosted glass.
 */
object BotanicalGlassPolicy {
    const val MIN_REAL_BLUR_API = Build.VERSION_CODES.S // Android 12 (API 31)
    const val MIN_BLUR_RADIUS_DP = 6f
    const val MAX_BLUR_RADIUS_DP = 18f
    const val FLOATING_ISLAND_DEFAULT_BLUR_DP = 10f
    const val SPECULAR_RIM_STROKE_DP = 0.85f

    /**
     * Returns true on Android 12+ (API 31+) where native hardware [RenderEffect] blur is supported.
     * Lower APIs gracefully fall back to warm translucent paper + specular rim without crashing.
     */
    fun supportsHardwareBackdropBlur(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= MIN_REAL_BLUR_API

    /**
     * Computes a GPU-budget-safe blur radius (capped at [MAX_BLUR_RADIUS_DP] to keep frame times
     * comfortably under 16.6ms P95 during fast scrolling).
     */
    fun computeBlurRadiusDp(
        frostedDepth: Float,
        isFloatingIsland: Boolean = false,
    ): Float {
        val clamped = frostedDepth.coerceIn(0f, 1f)
        if (clamped <= 0.01f) {
            return if (isFloatingIsland) FLOATING_ISLAND_DEFAULT_BLUR_DP else 0f
        }
        val scaled = MIN_BLUR_RADIUS_DP + clamped * (MAX_BLUR_RADIUS_DP - MIN_BLUR_RADIUS_DP)
        return if (isFloatingIsland) {
            (scaled + 2f).coerceAtMost(MAX_BLUR_RADIUS_DP)
        } else {
            scaled.coerceAtMost(MAX_BLUR_RADIUS_DP)
        }
    }

    /**
     * Whether subtle translucent glass sheen should be rendered over the card/island surface.
     */
    fun shouldRenderGlassSheen(
        frostedDepth: Float,
        isFloatingIsland: Boolean = false,
    ): Boolean = frostedDepth > 0.01f || isFloatingIsland
}

/**
 * Holds a shared Compose [GraphicsLayer] recorded from a background sibling (e.g., wallpaper or
 * scrollable screen content) so overlaid glass surfaces ([FloatingNavIsland], [GlassCard]) can
 * sample and GPU-blur only their exact bounded slice on Android 12+ without blurring foreground text.
 */
@Stable
class BotanicalGlassBackdropState internal constructor(
    internal val sourceLayer: GraphicsLayer?,
) {
    // Plain non-Snapshot fields: NEVER mutate Compose MutableState inside drawWithContent(),
    // eliminating draw-phase recomposition feedback loops completely.
    @Volatile
    internal var sourcePositionInRoot: Offset = Offset.Zero

    @Volatile
    internal var hasRecordedContent: Boolean = false

    @Volatile
    internal var isRecording: Boolean = false

    // Only enter/leave effects write this. A newly attached card invalidates the source draw.
    private var activeConsumerCount by mutableIntStateOf(0)

    internal val hasActiveConsumers: Boolean
        get() = activeConsumerCount > 0

    internal fun attachConsumer(): Int = ++activeConsumerCount

    internal fun detachConsumer(): Int {
        if (activeConsumerCount > 0) activeConsumerCount--
        if (activeConsumerCount == 0) hasRecordedContent = false
        return activeConsumerCount
    }

    internal fun shouldRecordOffscreenLayer(): Boolean =
        sourceLayer != null && hasActiveConsumers && !isRecording

    /** Clears recorded content flag so glass surfaces never sample stale frames when source is disabled. */
    fun invalidateRecordedContent() {
        hasRecordedContent = false
    }

    companion object {
        internal fun createForTest(): BotanicalGlassBackdropState =
            BotanicalGlassBackdropState(sourceLayer = null)
    }
}

private class PositionHolder(
    @Volatile var value: Offset = Offset.Zero,
)

val LocalBotanicalGlassBackdrop = compositionLocalOf<BotanicalGlassBackdropState?> { null }
internal val LocalWallpaperBackdrop = compositionLocalOf<BotanicalGlassBackdropState?> { null }

@Composable
fun rememberBotanicalGlassBackdropState(): BotanicalGlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { BotanicalGlassBackdropState(layer) }
}

/**
 * Marks a background composable (such as a wallpaper or [NavHost] sibling behind [FloatingNavIsland])
 * as a live GPU backdrop source on Android 12+ (API 31+). No-op on API < 31, when [enabled] is false,
 * or when zero frosted glass consumers are currently mounted (zero wasted full-screen GPU copies!).
 */
fun Modifier.botanicalGlassSource(
    state: BotanicalGlassBackdropState,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || !BotanicalGlassPolicy.supportsHardwareBackdropBlur()) return this
    return this
        .onGloballyPositioned { coords ->
            state.sourcePositionInRoot = coords.positionInRoot()
        }
        .drawWithContent {
            val layer = state.sourceLayer
            if (layer == null || !state.hasActiveConsumers) {
                state.hasRecordedContent = false
                drawContent()
                return@drawWithContent
            }
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) {
                drawContent()
                return@drawWithContent
            }
            if (state.isRecording) {
                drawContent()
                return@drawWithContent
            }
            state.isRecording = true
            try {
                layer.record(size = IntSize(w, h)) {
                    this@drawWithContent.drawContent()
                }
                state.hasRecordedContent = true
            } finally {
                state.isRecording = false
            }
            drawLayer(layer)
        }
}

/**
 * Draws a cached, GPU-friendly curved top specular light-catching rim (`0.85.dp`) using
 * [BotanicalColors.specularRimTop]. All [Path] and [Brush] objects are memoized inside
 * [drawWithCache] so draw frames incur zero allocations.
 */
fun Modifier.botanicalSpecularTopRim(
    cornerRadius: Dp,
    rimColor: Color,
    enabled: Boolean = true,
    isDark: Boolean = false,
    frostedDepth: Float = 0f,
    strokeWidth: Dp = BotanicalGlassPolicy.SPECULAR_RIM_STROKE_DP.dp,
): Modifier {
    if (!enabled) return this
    return this.drawWithCache {
        val strokePx = strokeWidth.toPx().coerceAtLeast(1f)
        val inset = strokePx * 0.5f + 0.5.dp.toPx()
        val maxRadius = min(size.width * 0.5f, size.height * 0.5f)
        val radiusPx = cornerRadius.toPx().coerceIn(0f, maxRadius)
        val diameter = radiusPx * 2f

        val peakAlpha = when {
            isDark && frostedDepth > 0.01f -> (0.76f + frostedDepth * 0.18f).coerceAtMost(0.95f)
            isDark -> 0.68f
            frostedDepth > 0.01f -> 0.92f
            else -> 0.80f
        }

        val brush = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.14f to rimColor.copy(alpha = peakAlpha * 0.65f),
            0.35f to rimColor.copy(alpha = peakAlpha),
            0.65f to rimColor.copy(alpha = peakAlpha),
            0.86f to rimColor.copy(alpha = peakAlpha * 0.65f),
            1.00f to Color.Transparent,
            startX = 0f,
            endX = size.width.coerceAtLeast(1f),
        )

        val topRimPath = Path().apply {
            if (radiusPx > 1f) {
                val leftArcRect = Rect(
                    left = inset,
                    top = inset,
                    right = inset + diameter,
                    bottom = inset + diameter,
                )
                val rightArcRect = Rect(
                    left = (size.width - inset - diameter).coerceAtLeast(inset),
                    top = inset,
                    right = (size.width - inset).coerceAtLeast(inset + 1f),
                    bottom = inset + diameter,
                )
                arcTo(
                    rect = leftArcRect,
                    startAngleDegrees = 205f,
                    sweepAngleDegrees = 65f,
                    forceMoveTo = true,
                )
                lineTo((size.width - inset - radiusPx).coerceAtLeast(inset + radiusPx), inset)
                arcTo(
                    rect = rightArcRect,
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 65f,
                    forceMoveTo = false,
                )
            } else {
                moveTo(inset, inset)
                lineTo((size.width - inset).coerceAtLeast(inset), inset)
            }
        }

        val strokeStyle = Stroke(width = strokePx, cap = StrokeCap.Round)

        onDrawWithContent {
            drawContent()
            drawPath(
                path = topRimPath,
                brush = brush,
                style = strokeStyle,
            )
        }
    }
}

/**
 * Renders a delicate top-down glass luminosity sheen strictly BEHIND foreground children so
 * text and icon contrast ratios are 100% preserved while giving frosted cards and floating
 * islands realistic porcelain/glass depth on all Android versions (including API 26–30 fallback).
 */
fun Modifier.botanicalGlassSheen(
    cornerRadius: Dp,
    frostedDepth: Float,
    isDark: Boolean,
    specularTint: Color,
    isFloatingIsland: Boolean = false,
    enabled: Boolean = true,
): Modifier {
    val shouldRender = enabled && BotanicalGlassPolicy.shouldRenderGlassSheen(
        frostedDepth = frostedDepth,
        isFloatingIsland = isFloatingIsland,
    )
    if (!shouldRender) return this

    return this.drawWithCache {
        val maxRadius = min(size.width * 0.5f, size.height * 0.5f)
        val radiusPx = cornerRadius.toPx().coerceIn(0f, maxRadius)
        val clipRoundedPath = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 0f,
                    top = 0f,
                    right = size.width,
                    bottom = size.height,
                    radiusX = radiusPx,
                    radiusY = radiusPx,
                ),
            )
        }
        val depth = frostedDepth.coerceIn(0f, 1f)
        val topSheenAlpha = when {
            isDark && isFloatingIsland -> 0.14f + depth * 0.10f
            isDark -> 0.10f + depth * 0.08f
            isFloatingIsland -> 0.30f + depth * 0.14f
            else -> 0.20f + depth * 0.12f
        }
        val sheenBrush = Brush.verticalGradient(
            0.0f to specularTint.copy(alpha = topSheenAlpha),
            0.44f to specularTint.copy(alpha = topSheenAlpha * 0.22f),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = size.height.coerceAtLeast(1f),
        )

        onDrawBehind {
            clipPath(clipRoundedPath) {
                drawRect(brush = sheenBrush)
            }
        }
    }
}

/**
 * Renders true hardware-accelerated Android 12+ (`RenderEffect`) frosted glass backdrop blur
 * behind foreground content (never blurring text/icons!) when a [BotanicalGlassBackdropState]
 * is available via [LocalBotanicalGlassBackdrop]. Gracefully no-ops on Android 8–11 so callers
 * seamlessly fall back to warm paper texture + [botanicalGlassSheen] + [botanicalSpecularTopRim].
 */
fun Modifier.botanicalFrostedGlassBackdrop(
    cornerRadius: Dp,
    frostedDepth: Float,
    isDark: Boolean,
    specularTint: Color,
    isFloatingIsland: Boolean = false,
    enabled: Boolean = true,
): Modifier {
    val blurRadiusDp = if (enabled) {
        BotanicalGlassPolicy.computeBlurRadiusDp(
            frostedDepth = frostedDepth,
            isFloatingIsland = isFloatingIsland,
        )
    } else {
        0f
    }
    if (blurRadiusDp <= 0.5f || !BotanicalGlassPolicy.supportsHardwareBackdropBlur()) return this

    return composed {
        val backdrop = (if (isFloatingIsland) LocalBotanicalGlassBackdrop.current else LocalWallpaperBackdrop.current)
            ?: return@composed this
        val sliceLayer = rememberGraphicsLayer()
        val myPositionHolder = remember { PositionHolder() }

        DisposableEffect(backdrop) {
            backdrop.attachConsumer()
            onDispose { backdrop.detachConsumer() }
        }

        this
            .onGloballyPositioned { coords ->
                myPositionHolder.value = coords.positionInRoot()
            }
            .drawWithCache {
                val maxRadius = min(size.width * 0.5f, size.height * 0.5f)
                val radiusPx = cornerRadius.toPx().coerceIn(0f, maxRadius)
                val clipRoundedPath = Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            left = 0f,
                            top = 0f,
                            right = size.width,
                            bottom = size.height,
                            radiusX = radiusPx,
                            radiusY = radiusPx,
                        ),
                    )
                }

                val composeBlurEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    createClampBlurEffect(blurRadiusDp.dp.toPx().coerceAtLeast(1f))
                } else {
                    null
                }

                onDrawWithContent {
                    val srcLayer = backdrop.sourceLayer
                    if (srcLayer != null &&
                        composeBlurEffect != null &&
                        backdrop.hasRecordedContent &&
                        !backdrop.isRecording
                    ) {
                        val w = size.width.roundToInt()
                        val h = size.height.roundToInt()
                        if (w > 0 && h > 0) {
                            val myPos = myPositionHolder.value
                            val dx = backdrop.sourcePositionInRoot.x - myPos.x
                            val dy = backdrop.sourcePositionInRoot.y - myPos.y
                            runCatching {
                                sliceLayer.record(size = IntSize(w, h)) {
                                    translate(left = dx, top = dy) {
                                        drawLayer(srcLayer)
                                    }
                                }
                                sliceLayer.renderEffect = composeBlurEffect
                                clipPath(clipRoundedPath) {
                                    drawLayer(sliceLayer)
                                }
                            }
                        }
                    }

                    // Draw surface fill & foreground children sharply above the blurred backdrop slice.
                    drawContent()
                }
            }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun createClampBlurEffect(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect =
    RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
