package com.companion.space.ui.theme

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.pow

/**
 * Material 3 Expressive-aligned motion physics and shape tokens for «陪伴空间».
 *
 * Uses critically/lightly damped spatial springs for tactile motion and critically damped
 * effect springs for color/opacity fades, plus GPU-only predictive back transform specs.
 */
object BotanicalMotion {

    const val PREDICTIVE_BACK_MAX_SCALE_DELTA = 0.08f
    const val PREDICTIVE_BACK_MAX_TRANSLATION_FRACTION = 0.055f
    const val PREDICTIVE_BACK_MAX_CORNER_DP = 28f
    const val PREDICTIVE_BACK_MAX_ALPHA_DROP = 0.10f

    /** Fast tactile spatial spring for gesture tracking, switches, and compact pills. */
    fun <T> spatialFast(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.82f,
        stiffness = 1_400f,
    )

    /** Balanced Material 3 Expressive default spatial spring for cards, sheets, and tab transitions. */
    fun <T> spatialDefault(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.78f,
        stiffness = 700f,
    )

    /** Expressive gentle-bounce spatial spring for cancel snap-back and hero entrances. */
    fun <T> spatialExpressive(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.68f,
        stiffness = 480f,
    )

    /** Critically damped spring (zero overshoot) for opacity & color crossfades. */
    fun <T> effectsDefault(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1_500f,
    )

    /**
     * Pure JVM-testable Material 3 Predictive Back gesture transform calculation.
     * Applies an ease-out decelerate curve so initial finger drag feels responsive while
     * resisting over-scaling near commit (`progress -> 1f`).
     */
    fun computePredictiveBackTransform(
        progress: Float,
        swipeEdge: Int,
        maxScaleDelta: Float = PREDICTIVE_BACK_MAX_SCALE_DELTA,
    ): PredictiveBackTransform {
        val clamped = progress.coerceIn(0f, 1f)
        if (clamped <= 0f) return PredictiveBackTransform.Identity
        val eased = 1f - (1f - clamped).pow(1.6f)
        val scale = (1f - maxScaleDelta.coerceIn(0.01f, 0.20f) * eased).coerceIn(0.80f, 1f)
        val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
        val translationXFraction = direction * PREDICTIVE_BACK_MAX_TRANSLATION_FRACTION * eased
        val cornerRadiusDp = PREDICTIVE_BACK_MAX_CORNER_DP * eased
        val alpha = (1f - PREDICTIVE_BACK_MAX_ALPHA_DROP * eased).coerceIn(0.82f, 1f)
        return PredictiveBackTransform(
            progress = clamped,
            scale = scale,
            translationXFraction = translationXFraction,
            cornerRadiusDp = cornerRadiusDp,
            alpha = alpha,
        )
    }
}

/** Expressive Botanical rounded corner scale wired into [CompanionSpaceTheme]. */
val BotanicalShapes = Shapes(
    extraSmall = BotanicalRadius.ControlShape,
    small = BotanicalRadius.SubCardShape,
    medium = BotanicalRadius.PanelShape,
    large = BotanicalRadius.GlassCardShape,
    extraLarge = BotanicalRadius.StageShape,
)

@Immutable
data class PredictiveBackTransform(
    val progress: Float,
    val scale: Float,
    val translationXFraction: Float,
    val cornerRadiusDp: Float,
    val alpha: Float,
) {
    companion object {
        val Identity = PredictiveBackTransform(
            progress = 0f,
            scale = 1f,
            translationXFraction = 0f,
            cornerRadiusDp = 0f,
            alpha = 1f,
        )
    }
}

@Stable
class PredictiveBackVisualState {
    var progress: Float by mutableFloatStateOf(0f)
        private set
    var swipeEdge: Int by mutableIntStateOf(BackEventCompat.EDGE_LEFT)
        private set
    var isActive: Boolean by mutableStateOf(false)
        private set

    fun update(progress: Float, swipeEdge: Int) {
        this.progress = progress.coerceIn(0f, 1f)
        this.swipeEdge = swipeEdge
        this.isActive = true
    }

    fun reset() {
        progress = 0f
        isActive = false
    }
}

@Composable
fun rememberPredictiveBackState(): PredictiveBackVisualState =
    remember { PredictiveBackVisualState() }

/**
 * Smooth Android 14–17 [PredictiveBackHandler] wrapper that tracks real-time edge swipe
 * progress in [state], snaps back with an expressive spring on gesture cancellation,
 * and invokes [onBack] cleanly on gesture commit.
 */
@Composable
fun CompanionPredictiveBackHandler(
    enabled: Boolean = true,
    state: PredictiveBackVisualState,
    onBack: () -> Unit,
) {
    val latestOnBack by rememberUpdatedState(onBack)
    PredictiveBackHandler(enabled = enabled) { progressFlow ->
        try {
            progressFlow.collect { backEvent ->
                state.update(
                    progress = backEvent.progress,
                    swipeEdge = backEvent.swipeEdge,
                )
            }
            state.reset()
            latestOnBack()
        } catch (cancelled: CancellationException) {
            state.reset()
            throw cancelled
        }
    }
}

@Composable
fun rememberPredictiveBackTransform(
    state: PredictiveBackVisualState,
    maxScaleDelta: Float = BotanicalMotion.PREDICTIVE_BACK_MAX_SCALE_DELTA,
): State<PredictiveBackTransform> {
    if (LocalReducedMotion.current) return remember { mutableStateOf(PredictiveBackTransform.Identity) }
    val animated = remember(state) { Animatable(0f) }
    LaunchedEffect(state) {
        snapshotFlow { state.isActive to state.progress }.collectLatest { (active, progress) ->
            if (active) animated.snapTo(progress)
            else animated.animateTo(0f, BotanicalMotion.spatialExpressive())
        }
    }
    return remember(animated, maxScaleDelta) {
        derivedStateOf {
            BotanicalMotion.computePredictiveBackTransform(animated.value, state.swipeEdge, maxScaleDelta)
        }
    }
}

@Composable
internal fun rememberDecorativeFloat(
    initialValue: Float,
    targetValue: Float,
    animationSpec: InfiniteRepeatableSpec<Float>,
    label: String,
): State<Float> {
    if (LocalReducedMotion.current) return remember(initialValue) { mutableFloatStateOf(initialValue) }
    return rememberInfiniteTransition(label = label).animateFloat(initialValue, targetValue, animationSpec, label)
}

/**
 * Power-saving breathing scale state for online/presence dots.
 * Halts animation completely (zero infinite transition frames) when offline or when system
 * reduced-motion accessibility is enabled.
 */
@Composable
fun rememberBreathingPulseScale(
    active: Boolean,
    minScale: Float = 1.0f,
    maxScale: Float = 1.55f,
    durationMillis: Int = 1800,
    respectReducedMotion: Boolean = true,
): State<Float> {
    val reducedMotion = respectReducedMotion && LocalReducedMotion.current
    if (!active || reducedMotion) {
        return remember(minScale) { mutableFloatStateOf(minScale) }
    }
    val transition = rememberInfiniteTransition(label = "botanical_breathing_pulse")
    return transition.animateFloat(
        initialValue = minScale,
        targetValue = maxScale,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "botanical_breathing_scale",
    )
}

/**
 * GPU-only `graphicsLayer` modifier rendering smooth predictive back scale, horizontal peel,
 * and dynamic rounded corners with zero layout invalidations.
 */
fun Modifier.predictiveBackGraphics(state: State<PredictiveBackTransform>): Modifier {
    return graphicsLayer {
        val transform = state.value
        scaleX = transform.scale
        scaleY = transform.scale
        translationX = size.width * transform.translationXFraction
        alpha = transform.alpha
        if (transform.cornerRadiusDp > 0.5f) {
            shape = RoundedCornerShape(transform.cornerRadiusDp.dp)
            clip = true
        } else {
            clip = false
        }
    }
}
