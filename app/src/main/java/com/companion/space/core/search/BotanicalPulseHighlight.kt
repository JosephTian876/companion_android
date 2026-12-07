package com.companion.space.core.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.isSystemReducedMotionEnabled
import kotlinx.coroutines.delay

/**
 * 1.2s gentle botanical-green breathing highlight outline drawn around a newly focused setting item.
 * Strictly respects Android's system reduced-motion accessibility setting: when reduced motion is
 * enabled, renders a calm static highlight for 1.05s followed by a smooth 150ms fade-out.
 */
fun Modifier.botanicalPulseHighlight(
    active: Boolean,
    cornerRadius: Dp = BotanicalRadius.SubCard,
): Modifier = composed {
    if (!active) return@composed this

    val context = LocalContext.current
    val reducedMotion = remember(context) { isSystemReducedMotionEnabled(context) }
    val accent = BotanicalTheme.colors.accentPrimary
    val accentSoft = BotanicalTheme.colors.accentSoft

    val pulse = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (reducedMotion) {
            pulse.snapTo(0.85f)
            delay(1_050L)
            pulse.animateTo(0f, tween(durationMillis = 150))
        } else {
            // 1.2s two soft botanical breathing waves (0 -> 1 -> 0.45 -> 0.95 -> 0)
            pulse.animateTo(1f, tween(durationMillis = 280, easing = FastOutSlowInEasing))
            pulse.animateTo(0.45f, tween(durationMillis = 260, easing = FastOutSlowInEasing))
            pulse.animateTo(0.95f, tween(durationMillis = 280, easing = FastOutSlowInEasing))
            pulse.animateTo(0f, tween(durationMillis = 380, easing = FastOutSlowInEasing))
        }
    }

    drawWithContent {
        val v = pulse.value
        if (v > 0.01f) {
            val radiusPx = cornerRadius.toPx()
            drawRoundRect(
                color = accentSoft.copy(alpha = 0.55f * v),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            )
        }
        drawContent()
        if (v > 0.01f) {
            val radiusPx = cornerRadius.toPx()
            drawRoundRect(
                color = accent.copy(alpha = 0.85f * v),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                style = Stroke(width = 1.8.dp.toPx()),
            )
        }
    }
}

/**
 * Lightweight declarative anchor modifier wiring a setting composable to [SettingsFocusCoordinator]:
 * registers a [BringIntoViewRequester] for Stage-2 precision scrolling (with 120dp bottom clearance
 * above the floating nav island) and triggers [botanicalPulseHighlight] when targeted.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.settingAnchor(
    anchor: SettingAnchorKey,
    coordinator: SettingsFocusCoordinator?,
    cornerRadius: Dp = BotanicalRadius.SubCard,
): Modifier {
    if (coordinator == null) return this
    return composed {
        val requester = remember(anchor) { BringIntoViewRequester() }
        var layoutSize by remember(anchor) { mutableStateOf(IntSize.Zero) }
        val handle = remember(anchor, requester) {
            AnchorHandle(
                bringIntoView = { topClearancePx, bottomClearancePx ->
                    val w = layoutSize.width.toFloat().coerceAtLeast(1f)
                    val h = layoutSize.height.toFloat().coerceAtLeast(1f)
                    val paddedRect = Rect(
                        left = 0f,
                        top = -topClearancePx,
                        right = w,
                        bottom = h + bottomClearancePx,
                    )
                    runCatching { requester.bringIntoView(paddedRect) }
                },
            )
        }

        DisposableEffect(coordinator, anchor, handle) {
            coordinator.registerAnchor(anchor, handle)
            onDispose {
                coordinator.unregisterAnchor(anchor, handle)
            }
        }

        this
            .onSizeChanged { layoutSize = it }
            .bringIntoViewRequester(requester)
            .botanicalPulseHighlight(
                active = coordinator.highlightedAnchor == anchor,
                cornerRadius = cornerRadius,
            )
    }
}
