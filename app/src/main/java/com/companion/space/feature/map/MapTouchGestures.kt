package com.companion.space.feature.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Result of gating a two-finger rotation delta so straight pinch-zooms stay upright while
 * intentional twists engage quickly and track 1:1.
 */
data class RotationGateResult(
    val appliedRotationDeg: Float,
    val nextRotationLocked: Boolean,
    val nextAccumulatedDeg: Float,
)

/**
 * Pure JVM-testable touch gesture thresholds and angle helpers shared across native map canvases.
 */
object MapTouchGesturePolicy {
    /** Small twist angle before unlocking rotation from North-up (keeps straight pinches level). */
    const val ROTATION_ENGAGE_THRESHOLD_DEG = 4.0f

    /** Minimum absolute rotation angle at which the compass reset button becomes visible. */
    const val COMPASS_VISIBLE_THRESHOLD_DEG = 1.0f

    /**
     * Normalizes any angle in degrees into `(-180f, 180f]`.
     */
    fun normalizeRotationDegrees(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        var d = degrees % 360f
        if (d > 180f) d -= 360f
        if (d <= -180f) d += 360f
        return if (d == -0f) 0f else d
    }

    /**
     * Returns `true` when the map is rotated enough to offer a 1-tap compass reset to North.
     */
    fun shouldShowCompassReset(rotationDeg: Float): Boolean =
        abs(normalizeRotationDegrees(rotationDeg)) >= COMPASS_VISIBLE_THRESHOLD_DEG

    /**
     * Computes a responsive pan engagement threshold strictly smaller than the system scroll slop
     * so embedded map canvases claim 1-finger drags cleanly before an enclosing `LazyColumn` does.
     */
    fun computeMapPanSlopPx(systemTouchSlopPx: Float): Float {
        if (!systemTouchSlopPx.isFinite() || systemTouchSlopPx <= 0f) return 6f
        return minOf(systemTouchSlopPx * 0.45f, 12f).coerceAtLeast(3f)
    }

    /**
     * Gates two-finger twist deltas:
     * - If the map is already rotated (or rotation already unlocked in this gesture), applies 1:1.
     * - If starting at North-up (`0°`), unlocks rotation once cumulative twist crosses
     *   [ROTATION_ENGAGE_THRESHOLD_DEG] without snapping abruptly.
     */
    fun resolveAppliedRotationDelta(
        isAlreadyRotated: Boolean,
        isRotationLocked: Boolean,
        accumulatedRotationDeg: Float,
        deltaRotationDeg: Float,
    ): RotationGateResult {
        val safeDelta = if (deltaRotationDeg.isFinite()) deltaRotationDeg else 0f
        if (isAlreadyRotated || !isRotationLocked) {
            return RotationGateResult(
                appliedRotationDeg = safeDelta,
                nextRotationLocked = false,
                nextAccumulatedDeg = 0f,
            )
        }
        val nextAccum = accumulatedRotationDeg + safeDelta
        return if (abs(nextAccum) >= ROTATION_ENGAGE_THRESHOLD_DEG) {
            RotationGateResult(
                appliedRotationDeg = 0f,
                nextRotationLocked = false,
                nextAccumulatedDeg = 0f,
            )
        } else {
            RotationGateResult(
                appliedRotationDeg = 0f,
                nextRotationLocked = true,
                nextAccumulatedDeg = nextAccum,
            )
        }
    }
}

/**
 * Dedicated `awaitEachGesture` touch handler for embedded native map canvases:
 * - 1-finger drag pans smoothly at any zoom level and consumes active events before an enclosing
 *   `LazyColumn` can steal vertical movement.
 * - 2-finger pinch zooms smoothly around the exact focal centroid.
 * - 2-finger twist rotates cleanly around the focal centroid and seamlessly resumes 1-finger pan
 *   when either finger lifts.
 * - Quick single-finger taps invoke [onTap] immediately with zero delay.
 */
@Composable
fun Modifier.mapTouchGestures(
    isRotated: Boolean,
    onTransform: (
        previousCentroid: Offset,
        currentCentroid: Offset,
        pan: Offset,
        zoom: Float,
        rotationDeltaDeg: Float,
    ) -> Unit,
    onTap: ((Offset) -> Unit)? = null,
): Modifier {
    val latestIsRotated by rememberUpdatedState(isRotated)
    val latestOnTransform by rememberUpdatedState(onTransform)
    val latestOnTap by rememberUpdatedState(onTap)

    return this.pointerInput(Unit) {
        awaitEachGesture {
            val firstDown = awaitFirstDown(requireUnconsumed = true)
            val downPosition = firstDown.position
            var lastPosition = downPosition
            val panSlop = MapTouchGesturePolicy.computeMapPanSlopPx(viewConfiguration.touchSlop)
            var gestureActive = false
            var everMultiTouch = false
            var wasCanceled = false
            var panAccum = Offset.Zero
            var zoomAccum = 1f
            var rotationAccum = 0f
            var rotationLocked = !latestIsRotated

            do {
                val event = awaitPointerEvent()
                val consumedByOther = event.changes.any { it.isConsumed }
                if (consumedByOther) {
                    wasCanceled = true
                    break
                }

                event.changes.firstOrNull { it.id == firstDown.id }?.let { tracked ->
                    lastPosition = tracked.position
                }

                val pressedCount = event.changes.count { it.pressed }
                val isMultiTouch = pressedCount >= 2
                if (isMultiTouch) {
                    everMultiTouch = true
                    gestureActive = true
                }

                val rawZoom = event.calculateZoom()
                val zoomChange = if (rawZoom.isFinite() && rawZoom > 0f) rawZoom else 1f
                val rawRot = event.calculateRotation()
                val rotationChange = if (rawRot.isFinite()) rawRot else 0f
                val panChange = event.calculatePan()
                val currentCentroid = event.calculateCentroid(useCurrent = true)
                val previousCentroid = event.calculateCentroid(useCurrent = false)

                if (!gestureActive) {
                    panAccum += panChange
                    zoomAccum *= zoomChange
                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                    val zoomMotion = abs(1f - zoomAccum) * centroidSize
                    val panMotion = panAccum.getDistance()
                    if (panMotion > panSlop || zoomMotion > panSlop) {
                        gestureActive = true
                        if (currentCentroid != Offset.Unspecified) {
                            latestOnTransform(
                                currentCentroid - panAccum,
                                currentCentroid,
                                panAccum,
                                zoomAccum,
                                0f,
                            )
                        }
                        panAccum = Offset.Zero
                        zoomAccum = 1f
                        rotationAccum = 0f
                    }
                } else if (pressedCount >= 1) {
                    var appliedRotation = 0f
                    if (isMultiTouch) {
                        val gate = MapTouchGesturePolicy.resolveAppliedRotationDelta(
                            isAlreadyRotated = latestIsRotated,
                            isRotationLocked = rotationLocked,
                            accumulatedRotationDeg = rotationAccum,
                            deltaRotationDeg = rotationChange,
                        )
                        appliedRotation = gate.appliedRotationDeg
                        rotationLocked = gate.nextRotationLocked
                        rotationAccum = gate.nextAccumulatedDeg
                    }

                    val hasMeaningfulChange =
                        zoomChange != 1f ||
                            appliedRotation != 0f ||
                            panChange != Offset.Zero

                    if (hasMeaningfulChange &&
                        currentCentroid != Offset.Unspecified &&
                        previousCentroid != Offset.Unspecified
                    ) {
                        latestOnTransform(
                            previousCentroid,
                            currentCentroid,
                            panChange,
                            zoomChange,
                            appliedRotation,
                        )
                    }
                }

                if (gestureActive) {
                    event.changes.forEach { change ->
                        if (change.positionChanged() || isMultiTouch) {
                            change.consume()
                        }
                    }
                }
            } while (event.changes.any { it.pressed })

            if (!wasCanceled &&
                !gestureActive &&
                !everMultiTouch &&
                (lastPosition - downPosition).getDistance() <= viewConfiguration.touchSlop
            ) {
                latestOnTap?.invoke(downPosition)
            }
        }
    }
}

/**
 * Subtle frosted circular compass indicator that appears whenever the map is rotated away from North.
 * Rotates dynamically with [rotationDeg] and resets bearing cleanly to `0°` on tap.
 */
@Composable
fun MapCompassResetButton(
    rotationDeg: Float,
    onResetNorth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = MapTouchGesturePolicy.shouldShowCompassReset(rotationDeg),
        enter = fadeIn() + scaleIn(initialScale = 0.82f),
        exit = fadeOut() + scaleOut(targetScale = 0.82f),
        modifier = modifier,
    ) {
        Surface(
            onClick = onResetNorth,
            shape = CircleShape,
            color = Color(0xC9101C18),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
            modifier = Modifier.semantics {
                contentDescription = "指北复位"
                role = Role.Button
            },
        ) {
            Canvas(
                modifier = Modifier
                    .padding(7.dp)
                    .size(18.dp),
            ) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val halfLen = size.minDimension * 0.44f
                val halfWidth = size.minDimension * 0.16f

                rotate(degrees = rotationDeg, pivot = Offset(cx, cy)) {
                    // Coral-red North tip
                    val northPath = Path().apply {
                        moveTo(cx, cy - halfLen)
                        lineTo(cx + halfWidth, cy)
                        lineTo(cx - halfWidth, cy)
                        close()
                    }
                    drawPath(path = northPath, color = Color(0xFFE86A58), style = Fill)

                    // Soft white South tip
                    val southPath = Path().apply {
                        moveTo(cx, cy + halfLen)
                        lineTo(cx + halfWidth, cy)
                        lineTo(cx - halfWidth, cy)
                        close()
                    }
                    drawPath(path = southPath, color = Color.White.copy(alpha = 0.82f), style = Fill)

                    // Crisp center pin
                    drawCircle(
                        color = Color(0xFF101C18),
                        radius = size.minDimension * 0.08f,
                        center = Offset(cx, cy),
                    )
                }
            }
        }
    }
}
