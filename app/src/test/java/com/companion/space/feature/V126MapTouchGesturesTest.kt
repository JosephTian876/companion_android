package com.companion.space.feature

import android.view.MotionEvent
import com.companion.space.core.model.VirtualWorldNode
import com.companion.space.feature.map.DualCityTileMapMath
import com.companion.space.feature.map.LatLngPoint
import com.companion.space.feature.map.MapTouchGesturePolicy
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.feature.map.TileMapCamera
import com.companion.space.feature.map.VirtualWorldMapMath
import com.companion.space.feature.map.VirtualWorldTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class V126MapTouchGesturesTest {

    @Test
    fun mapTouchGesturePolicy_normalizesAnglesGatesRotationAndComputesResponsivePanSlop() {
        assertEquals(0f, MapTouchGesturePolicy.normalizeRotationDegrees(0f), 1e-4f)
        assertEquals(0f, MapTouchGesturePolicy.normalizeRotationDegrees(360f), 1e-4f)
        assertEquals(180f, MapTouchGesturePolicy.normalizeRotationDegrees(180f), 1e-4f)
        assertEquals(180f, MapTouchGesturePolicy.normalizeRotationDegrees(-180f), 1e-4f)
        assertEquals(-90f, MapTouchGesturePolicy.normalizeRotationDegrees(270f), 1e-4f)
        assertEquals(90f, MapTouchGesturePolicy.normalizeRotationDegrees(-270f), 1e-4f)
        assertEquals(0f, MapTouchGesturePolicy.normalizeRotationDegrees(Float.NaN), 1e-4f)

        assertFalse(MapTouchGesturePolicy.shouldShowCompassReset(0f))
        assertFalse(MapTouchGesturePolicy.shouldShowCompassReset(0.8f))
        assertFalse(MapTouchGesturePolicy.shouldShowCompassReset(360f))
        assertTrue(MapTouchGesturePolicy.shouldShowCompassReset(1.0f))
        assertTrue(MapTouchGesturePolicy.shouldShowCompassReset(-22.5f))

        // Map pan slop must stay strictly below system scroll slop so LazyColumn never steals drags
        val slop24 = MapTouchGesturePolicy.computeMapPanSlopPx(24f)
        assertTrue("Map pan slop ($slop24) must be strictly < system slop (24f)", slop24 < 24f && slop24 >= 3f)
        val slop48 = MapTouchGesturePolicy.computeMapPanSlopPx(48f)
        assertEquals(12f, slop48, 1e-4f)

        // Straight pinch micro-twist stays level at North-up until threshold (4°) is crossed
        val locked1 = MapTouchGesturePolicy.resolveAppliedRotationDelta(
            isAlreadyRotated = false,
            isRotationLocked = true,
            accumulatedRotationDeg = 0f,
            deltaRotationDeg = 2.2f,
        )
        assertEquals(0f, locked1.appliedRotationDeg, 1e-4f)
        assertTrue(locked1.nextRotationLocked)
        assertEquals(2.2f, locked1.nextAccumulatedDeg, 1e-4f)

        val unlocked = MapTouchGesturePolicy.resolveAppliedRotationDelta(
            isAlreadyRotated = false,
            isRotationLocked = true,
            accumulatedRotationDeg = locked1.nextAccumulatedDeg,
            deltaRotationDeg = 2.3f,
        )
        assertEquals(0f, unlocked.appliedRotationDeg, 1e-4f)
        assertFalse(unlocked.nextRotationLocked)

        val activeSpin = MapTouchGesturePolicy.resolveAppliedRotationDelta(
            isAlreadyRotated = false,
            isRotationLocked = false,
            accumulatedRotationDeg = 0f,
            deltaRotationDeg = 7.5f,
        )
        assertEquals(7.5f, activeSpin.appliedRotationDeg, 1e-4f)
        assertFalse(activeSpin.nextRotationLocked)

        // When map is already rotated, rotation applies 1:1 immediately with zero deadzone
        val alreadyRotated = MapTouchGesturePolicy.resolveAppliedRotationDelta(
            isAlreadyRotated = true,
            isRotationLocked = true,
            accumulatedRotationDeg = 0f,
            deltaRotationDeg = -1.5f,
        )
        assertEquals(-1.5f, alreadyRotated.appliedRotationDeg, 1e-4f)
        assertFalse(alreadyRotated.nextRotationLocked)
    }

    @Test
    fun dualCityTileMapMath_supportsFocalPointZoomRotationAndRotatedScreenPanning() {
        val width = 800f
        val height = 460f
        val initial = TileMapCamera(centerLat = 31.2304, centerLng = 121.4737, zoom = 6.0, rotationDeg = 0f)

        // 1. Focal-point 2-finger pinch zoom around an off-center point keeps that geo point pinned!
        val focalGeo = LatLngPoint(33.4, 118.2)
        val (fx0, fy0) = DualCityTileMapMath.projectToScreen(focalGeo, initial, width, height)
        val zoomed = DualCityTileMapMath.applyTransformGesture(
            camera = initial,
            viewportWidthPx = width,
            viewportHeightPx = height,
            previousCentroidX = fx0,
            previousCentroidY = fy0,
            currentCentroidX = fx0,
            currentCentroidY = fy0,
            zoomFactor = 2.0f,
            rotationDeltaDeg = 0f,
        )
        assertEquals(7.0, zoomed.zoom, 1e-4)
        val (fx1, fy1) = DualCityTileMapMath.projectToScreen(focalGeo, zoomed, width, height)
        assertEquals(fx0, fx1, 0.5f)
        assertEquals(fy0, fy1, 0.5f)

        // 2. 2-finger twist rotation around off-center focal point updates rotationDeg AND stays pinned!
        val rotated = DualCityTileMapMath.applyTransformGesture(
            camera = zoomed,
            viewportWidthPx = width,
            viewportHeightPx = height,
            previousCentroidX = fx1,
            previousCentroidY = fy1,
            currentCentroidX = fx1,
            currentCentroidY = fy1,
            zoomFactor = 1f,
            rotationDeltaDeg = 35f,
        )
        assertEquals(35f, rotated.rotationDeg, 1e-3f)
        val (fx2, fy2) = DualCityTileMapMath.projectToScreen(focalGeo, rotated, width, height)
        assertEquals(fx1, fx2, 0.5f)
        assertEquals(fy1, fy2, 0.5f)

        // 3. Simultaneous 2-finger pan + pinch + twist moves focalGeo accurately from prev -> curr centroid!
        val targetX = fx2 + 48f
        val targetY = fy2 - 32f
        val combined = DualCityTileMapMath.applyTransformGesture(
            camera = rotated,
            viewportWidthPx = width,
            viewportHeightPx = height,
            previousCentroidX = fx2,
            previousCentroidY = fy2,
            currentCentroidX = targetX,
            currentCentroidY = targetY,
            zoomFactor = 1.5f,
            rotationDeltaDeg = -20f,
        )
        assertEquals(15f, combined.rotationDeg, 1e-3f)
        val (fx3, fy3) = DualCityTileMapMath.projectToScreen(focalGeo, combined, width, height)
        assertEquals(targetX, fx3, 0.5f)
        assertEquals(targetY, fy3, 0.5f)

        // 4. 1-finger pan on a 90°-rotated map moves landmarks in exact screen delta direction!
        val cam90 = TileMapCamera(centerLat = 31.2304, centerLng = 121.4737, zoom = 6.0, rotationDeg = 90f)
        val pin = LatLngPoint(31.2304, 121.4737)
        val (pxBefore, pyBefore) = DualCityTileMapMath.projectToScreen(pin, cam90, width, height)
        val panned90 = DualCityTileMapMath.panCamera(cam90, deltaX = 60f, deltaY = -40f)
        val (pxAfter, pyAfter) = DualCityTileMapMath.projectToScreen(pin, panned90, width, height)
        assertEquals(pxBefore + 60f, pxAfter, 0.5f)
        assertEquals(pyBefore - 40f, pyAfter, 0.5f)

        // 5. Rotated visible tile bounds cover corners without gaps
        val unrotatedTiles = DualCityTileMapMath.computeVisibleTiles(
            TileMapCamera(centerLat = 30.0, centerLng = 120.0, zoom = 5.0, rotationDeg = 0f),
            viewportWidthPx = 600f,
            viewportHeightPx = 300f,
        )
        val rotatedTiles = DualCityTileMapMath.computeVisibleTiles(
            TileMapCamera(centerLat = 30.0, centerLng = 120.0, zoom = 5.0, rotationDeg = 45f),
            viewportWidthPx = 600f,
            viewportHeightPx = 300f,
        )
        assertTrue(
            "Rotated tile set (${rotatedTiles.size}) should expand to cover rotated viewport corners (>= ${unrotatedTiles.size})",
            rotatedTiles.size >= unrotatedTiles.size,
        )

        // 6. Malformed NaN / non-positive zoom inputs do not corrupt camera state
        val safe = DualCityTileMapMath.applyTransformGesture(
            camera = combined,
            viewportWidthPx = width,
            viewportHeightPx = height,
            previousCentroidX = Float.NaN,
            previousCentroidY = 100f,
            currentCentroidX = 100f,
            currentCentroidY = 100f,
            zoomFactor = -1f,
            rotationDeltaDeg = Float.NaN,
        )
        assertEquals(combined, safe)
    }

    @Test
    fun virtualWorldMapMath_allowsUnrestricted1xPanningFocalZoomRotationAndRotatedHitTesting() {
        val width = 1000f
        val height = 500f

        // 1. Scale == 1f pan lockout is completely removed!
        val (maxPanX1x, maxPanY1x) = VirtualWorldMapMath.computePanLimits(width, height, scale = 1f)
        assertTrue("1x maxPanX ($maxPanX1x) must be > 0", maxPanX1x >= 400f)
        assertTrue("1x maxPanY ($maxPanY1x) must be > 0", maxPanY1x >= 200f)

        val pannedAt1x = VirtualWorldMapMath.applyTransformGesture(
            current = VirtualWorldTransform(scale = 1f, panX = 0f, panY = 0f, rotationDeg = 0f),
            widthPx = width,
            heightPx = height,
            previousCentroidX = 500f,
            previousCentroidY = 250f,
            currentCentroidX = 620f,
            currentCentroidY = 170f,
            zoomFactor = 1f,
            rotationDeltaDeg = 0f,
        )
        assertEquals(1f, pannedAt1x.scale, 1e-4f)
        assertEquals(120f, pannedAt1x.panX, 1e-3f)
        assertEquals(-80f, pannedAt1x.panY, 1e-3f)

        // 2. Focal-point 2-finger pinch zoom keeps target node pinned under fingers
        val bridgeNode = VirtualWorldNode(
            placeId = "ark:bridge",
            name = "主舰桥",
            kind = "home",
            xPct = 0.30f,
            yPct = 0.25f,
            discovered = true,
        )
        val outpostNode = VirtualWorldNode(
            placeId = "ark:outpost",
            name = "北境哨站",
            kind = "landmark",
            xPct = 0.78f,
            yPct = 0.72f,
            discovered = true,
        )
        val nodes = listOf(bridgeNode, outpostNode)

        val baseTransform = VirtualWorldTransform()
        val (bx0, by0) = VirtualWorldMapMath.screenOffsetForNode(
            bridgeNode.xPct,
            bridgeNode.yPct,
            width,
            height,
            baseTransform.scale,
            baseTransform.panX,
            baseTransform.panY,
            baseTransform.rotationDeg,
        )
        val zoomed = VirtualWorldMapMath.applyTransformGesture(
            current = baseTransform,
            widthPx = width,
            heightPx = height,
            previousCentroidX = bx0,
            previousCentroidY = by0,
            currentCentroidX = bx0,
            currentCentroidY = by0,
            zoomFactor = 2.0f,
            rotationDeltaDeg = 0f,
        )
        assertEquals(2.0f, zoomed.scale, 1e-4f)
        val (bx1, by1) = VirtualWorldMapMath.screenOffsetForNode(
            bridgeNode.xPct,
            bridgeNode.yPct,
            width,
            height,
            zoomed.scale,
            zoomed.panX,
            zoomed.panY,
            zoomed.rotationDeg,
        )
        assertEquals(bx0, bx1, 0.5f)
        assertEquals(by0, by1, 0.5f)

        // 3. 2-finger twist rotation updates rotationDeg, keeps focal point pinned, and hitTestNode matches!
        val rotated = VirtualWorldMapMath.applyTransformGesture(
            current = zoomed,
            widthPx = width,
            heightPx = height,
            previousCentroidX = bx1,
            previousCentroidY = by1,
            currentCentroidX = bx1 + 20f,
            currentCentroidY = by1 + 15f,
            zoomFactor = 1.2f,
            rotationDeltaDeg = 42f,
        )
        assertEquals(42f, rotated.rotationDeg, 1e-3f)
        val (bx2, by2) = VirtualWorldMapMath.screenOffsetForNode(
            bridgeNode.xPct,
            bridgeNode.yPct,
            width,
            height,
            rotated.scale,
            rotated.panX,
            rotated.panY,
            rotated.rotationDeg,
        )
        assertEquals(bx1 + 20f, bx2, 0.5f)
        assertEquals(by1 + 15f, by2, 0.5f)

        val (ox2, oy2) = VirtualWorldMapMath.screenOffsetForNode(
            outpostNode.xPct,
            outpostNode.yPct,
            width,
            height,
            rotated.scale,
            rotated.panX,
            rotated.panY,
            rotated.rotationDeg,
        )
        val hitRotatedOutpost = VirtualWorldMapMath.hitTestNode(
            nodes = nodes,
            tapX = ox2 + 4f,
            tapY = oy2 - 4f,
            widthPx = width,
            heightPx = height,
            scale = rotated.scale,
            panX = rotated.panX,
            panY = rotated.panY,
            hitRadiusPx = 40f,
            rotationDeg = rotated.rotationDeg,
        )
        assertNotNull(hitRotatedOutpost)
        assertEquals("ark:outpost", hitRotatedOutpost?.placeId)

        // Unrotated coordinate for outpost should NOT falsely hit when rotated 42°
        val (oxUnrot, oyUnrot) = VirtualWorldMapMath.screenOffsetForNode(
            outpostNode.xPct,
            outpostNode.yPct,
            width,
            height,
            rotated.scale,
            rotated.panX,
            rotated.panY,
            rotationDeg = 0f,
        )
        assertTrue(hypot((ox2 - oxUnrot).toDouble(), (oy2 - oyUnrot).toDouble()) > 60.0)
    }

    @Test
    fun retainedMapWebViewHelper_resolvesParentDisallowInterceptForMultiTouchLifecycle() {
        assertEquals(true, RetainedMapWebViewHelper.resolveParentDisallowIntercept(MotionEvent.ACTION_DOWN))
        assertEquals(true, RetainedMapWebViewHelper.resolveParentDisallowIntercept(MotionEvent.ACTION_POINTER_DOWN))
        assertEquals(true, RetainedMapWebViewHelper.resolveParentDisallowIntercept(MotionEvent.ACTION_MOVE))
        assertNull(
            "ACTION_POINTER_UP must NOT release parent lock while remaining finger is still panning",
            RetainedMapWebViewHelper.resolveParentDisallowIntercept(MotionEvent.ACTION_POINTER_UP),
        )
        assertEquals(false, RetainedMapWebViewHelper.resolveParentDisallowIntercept(MotionEvent.ACTION_UP))
        assertEquals(false, RetainedMapWebViewHelper.resolveParentDisallowIntercept(MotionEvent.ACTION_CANCEL))
    }
}
