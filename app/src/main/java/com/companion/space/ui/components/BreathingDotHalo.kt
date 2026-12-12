package com.companion.space.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.isSystemReducedMotionEnabled

/**
 * Isolated zero-recomposition breathing halo dot for 60/120Hz displays.
 *
 * Keeps [State] references out of composition scope and reads `scaleState.value` /
 * `alphaState.value` EXCLUSIVELY inside [Modifier.graphicsLayer] (render-node draw phase),
 * guaranteeing **0 recompositions per frame** for enclosing cards, pills, and text rows.
 * Halts animation cleanly when system reduced-motion accessibility is enabled.
 */
@Composable
fun BreathingDotHalo(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 10.dp,
    minScale: Float = 1.0f,
    maxScale: Float = 1.6f,
    maxAlpha: Float = 0.40f,
    minAlpha: Float = 0.08f,
    durationMillis: Int = 2200,
    label: String = "breathing_dot_halo",
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) { isSystemReducedMotionEnabled(context) }
    if (reducedMotion) {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(color.copy(alpha = maxAlpha)),
        )
        return
    }
    val transition = rememberInfiniteTransition(label = label)
    val scaleState = transition.animateFloat(
        initialValue = minScale,
        targetValue = maxScale,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "${label}_scale",
    )
    val alphaState = transition.animateFloat(
        initialValue = maxAlpha,
        targetValue = minAlpha,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "${label}_alpha",
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                alpha = alphaState.value
            }
            .clip(CircleShape)
            .background(color),
    )
}
