package com.companion.space.feature.settings

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.media.AppearanceImage
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class CropDialogMode {
    CIRCULAR_AVATAR,
    PORTRAIT_WALLPAPER,
    ADAPTIVE_APP_ICON,
}

private const val DOUBLE_TAP_MAX_DURATION_MS = 240L
private const val DOUBLE_TAP_WINDOW_MS = 320L
private const val GRID_FADE_OUT_DELAY_MS = 420L
internal const val CROP_SCRIM_ALPHA = 0.68f
internal val DARK_STAGE_BG = Color(0xFF0A0D0C)
private val DARK_DOCK_BG = Color(0xFF131917)

/**
 * Coordinates safe lifecycle recycling of internally decoded [Bitmap] instances so
 * `DisposableEffect.onDispose` or image reloads NEVER recycle a bitmap while an async
 * `Dispatchers.IO` export (`Canvas.drawBitmap`) is still reading its pixels.
 */
internal class SafeBitmapRecycleGuard {
    private val lock = Any()
    private var currentOwned: Bitmap? = null
    private val activeReaders = IdentityHashMap<Bitmap, Int>()
    private val deferredRecycle = Collections.newSetFromMap(IdentityHashMap<Bitmap, Boolean>())

    fun replaceOwned(next: Bitmap?) {
        val recycleNow: Bitmap? = synchronized(lock) {
            val previous = currentOwned
            currentOwned = next
            if (previous != null && previous !== next) {
                if ((activeReaders[previous] ?: 0) > 0) {
                    deferredRecycle.add(previous)
                    null
                } else {
                    previous
                }
            } else {
                null
            }
        }
        recycleNow?.let { if (!it.isRecycled) it.recycle() }
    }

    fun acquireForRead(bitmap: Bitmap): Boolean = synchronized(lock) {
        if (bitmap.isRecycled) return false
        activeReaders[bitmap] = (activeReaders[bitmap] ?: 0) + 1
        true
    }

    fun releaseAfterRead(bitmap: Bitmap) {
        val shouldRecycle = synchronized(lock) {
            val remaining = (activeReaders[bitmap] ?: 1) - 1
            if (remaining <= 0) {
                activeReaders.remove(bitmap)
                deferredRecycle.remove(bitmap)
            } else {
                activeReaders[bitmap] = remaining
                false
            }
        }
        if (shouldRecycle && !bitmap.isRecycled) {
            bitmap.recycle()
        }
    }

    fun disposeOwned() {
        replaceOwned(null)
    }
}

/**
 * Zero-dependency, full-screen immersive dark-scrim Compose [Dialog] image cropper.
 *
 * Completely detached from `ModalBottomSheet` and `verticalScroll` so single-finger drags,
 * two-finger centroid-anchored pinch zoom (`1.0x..5.0x`), double-tap zoom toggle, and spring
 * overscroll bounce-back work cleanly without any parent gesture interception.
 */
@Composable
internal fun FullScreenImageCropDialog(
    title: String,
    subtitle: String,
    mode: CropDialogMode,
    initialUri: Uri? = null,
    initialFilePath: String = "",
    initialBitmap: Bitmap? = null,
    allowReset: Boolean = false,
    confirmLabel: String = "保存裁剪效果",
    onConfirmFrame: suspend (CropFrame) -> String?,
    onConfirmSourceUri: ((Uri?) -> Unit)? = null,
    onReset: (suspend () -> String?)? = null,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedUri by remember(initialUri, initialFilePath) { mutableStateOf(initialUri) }
    val bitmapGuard = remember { SafeBitmapRecycleGuard() }
    var activeBitmap by remember(initialBitmap) { mutableStateOf(initialBitmap) }
    var loading by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var rotationTurns by remember { mutableIntStateOf(0) }
    val zoomAnim = remember { Animatable(CropTransformMath.MIN_ZOOM) }
    val offsetAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var isInteracting by remember { mutableStateOf(false) }
    var showGrid by remember { mutableStateOf(false) }

    val bitmapPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
    }
    val drawMatrix = remember { Matrix() }

    DisposableEffect(Unit) {
        onDispose {
            bitmapGuard.disposeOwned()
        }
    }

    LaunchedEffect(isInteracting) {
        if (isInteracting) {
            showGrid = true
        } else if (showGrid) {
            delay(GRID_FADE_OUT_DELAY_MS)
            showGrid = false
        }
    }

    LaunchedEffect(selectedUri, initialFilePath, initialBitmap) {
        val uri = selectedUri
        if (uri == null && initialBitmap != null && !initialBitmap.isRecycled) {
            activeBitmap = initialBitmap
            loading = false
            error = null
            return@LaunchedEffect
        }
        if (uri == null && initialFilePath.isBlank()) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        val decoded = withContext(Dispatchers.IO) {
            if (uri != null) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        AppearanceImage.read(stream, 2048)
                    }
                }.getOrNull()
            } else {
                AppearanceImage.read(File(initialFilePath.removePrefix("file://")), 2048)
            }
        }
        bitmapGuard.replaceOwned(decoded)
        activeBitmap = decoded
        settleJob?.cancel()
        settleJob = null
        rotationTurns = 0
        zoomAnim.snapTo(CropTransformMath.MIN_ZOOM)
        offsetAnim.snapTo(Offset.Zero)
        loading = false
        error = if (decoded == null) "图片无法读取，请重新选择" else null
    }

    val cropRect = remember(canvasSize, mode) {
        computeCropApertureRect(canvasSize, mode)
    }
    val cropViewport = remember(cropRect) {
        IntSize(
            width = cropRect.width.roundToInt().coerceAtLeast(1),
            height = cropRect.height.roundToInt().coerceAtLeast(1),
        )
    }

    LaunchedEffect(cropViewport, activeBitmap) {
        val src = activeBitmap ?: return@LaunchedEffect
        if (src.isRecycled || cropViewport.width <= 0 || cropViewport.height <= 0) return@LaunchedEffect
        val clamped = CropFrame(
            image = src,
            zoom = zoomAnim.value,
            offset = offsetAnim.value,
            preview = cropViewport,
            rotationQuarterTurns = rotationTurns,
        ).boundedOffset()
        if (clamped != offsetAnim.value) {
            offsetAnim.snapTo(clamped)
        }
    }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        AppIconManager.endExternalActivityFlow()
        if (uri != null && !isSaving) {
            selectedUri = uri
            error = null
        }
    }

    val gridAlpha by animateFloatAsState(
        targetValue = if (showGrid) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "cropGridAlpha",
    )

    fun resetTransformAnimated() {
        settleJob?.cancel()
        rotationTurns = 0
        settleJob = scope.launch {
            launch {
                zoomAnim.animateTo(
                    CropTransformMath.MIN_ZOOM,
                    spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
                )
            }
            launch {
                offsetAnim.animateTo(
                    Offset.Zero,
                    spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
                )
            }
        }
    }

    fun settleBoundsAnimated(
        source: Bitmap,
        targetZoom: Float,
        currentOffset: Offset,
    ) {
        settleJob?.cancel()
        val clampedZoom = targetZoom.coerceIn(CropTransformMath.MIN_ZOOM, CropTransformMath.MAX_ZOOM)
        val bounded = CropFrame(
            image = source,
            zoom = clampedZoom,
            offset = currentOffset,
            preview = cropViewport,
            rotationQuarterTurns = rotationTurns,
        ).boundedOffset()
        settleJob = scope.launch {
            if (clampedZoom != zoomAnim.value) {
                launch {
                    zoomAnim.animateTo(
                        clampedZoom,
                        spring(dampingRatio = 0.82f, stiffness = 420f),
                    )
                }
            }
            launch {
                offsetAnim.animateTo(
                    bounded,
                    spring(dampingRatio = 0.82f, stiffness = 420f),
                )
            }
        }
    }

    val close = { if (!isSaving) onDismiss() }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(DARK_STAGE_BG),
        ) {
            // Top immersive control bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DARK_DOCK_BG.copy(alpha = 0.94f))
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = close, enabled = !isSaving) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭裁切器",
                        tint = Color.White,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val hasImage = activeBitmap != null && !loading && !isSaving
                IconButton(
                    onClick = {
                        val src = activeBitmap ?: return@IconButton
                        settleJob?.cancel()
                        settleJob = null
                        rotationTurns = (rotationTurns + 1) % 4
                        val rebounded = CropFrame(
                            image = src,
                            zoom = zoomAnim.value,
                            offset = offsetAnim.value,
                            preview = cropViewport,
                            rotationQuarterTurns = rotationTurns,
                        ).boundedOffset()
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            zoomAnim.stop()
                            offsetAnim.snapTo(rebounded)
                        }
                    },
                    enabled = hasImage,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.RotateRight,
                        contentDescription = "顺时针旋转90度",
                        tint = if (hasImage) Color.White else Color.White.copy(alpha = 0.32f),
                    )
                }
                IconButton(
                    onClick = { resetTransformAnimated() },
                    enabled = hasImage,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "重置居中",
                        tint = if (hasImage) Color.White else Color.White.copy(alpha = 0.32f),
                    )
                }
            }

            // Full-bleed gesture viewport — ZERO parent scroll or sheet interception
            val source = activeBitmap
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(source, cropRect, cropViewport, isSaving, rotationTurns) {
                        if (source == null || isSaving || cropRect.isEmpty) return@pointerInput
                        var lastTapTimeMs = 0L
                        var lastTapPosition = Offset.Zero
                        val touchSlop = viewConfiguration.touchSlop
                        try {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                settleJob?.cancel()
                                settleJob = null
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    zoomAnim.stop()
                                    offsetAnim.stop()
                                }
                                val downTimeMs = System.currentTimeMillis()
                                val downPos = down.position
                                var maxPointerCount = 1
                                var movedBeyondSlop = false
                                var workingZoom = zoomAnim.value
                                var workingRawOffset = offsetAnim.value
                                var latestDampedOffset = workingRawOffset
                                var interacted = false

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressedChanges = event.changes.filter { it.pressed }
                                    if (pressedChanges.isEmpty()) break

                                    maxPointerCount = maxOf(maxPointerCount, pressedChanges.size)
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val currentCentroid = event.calculateCentroid(useCurrent = true)
                                    // Previous-frame centroid ensures zero anchor drift when zooming & panning simultaneously
                                    val anchorCentroid = event.calculateCentroid(useCurrent = false)
                                        .takeUnless { !it.isSpecified }
                                        ?: currentCentroid

                                    if (!currentCentroid.isSpecified ||
                                        !anchorCentroid.isSpecified ||
                                        !CropTransformMath.isFiniteOffset(currentCentroid) ||
                                        !CropTransformMath.isFiniteOffset(anchorCentroid) ||
                                        !CropTransformMath.isFiniteOffset(panChange) ||
                                        !zoomChange.isFinite() ||
                                        zoomChange <= 0f
                                    ) {
                                        continue
                                    }

                                    if (!movedBeyondSlop) {
                                        val dist = hypot(
                                            (currentCentroid.x - downPos.x).toDouble(),
                                            (currentCentroid.y - downPos.y).toDouble(),
                                        ).toFloat()
                                        if (dist > touchSlop || pressedChanges.size > 1 || kotlin.math.abs(zoomChange - 1f) > 0.015f) {
                                            movedBeyondSlop = true
                                        }
                                    }

                                    if (movedBeyondSlop) {
                                        if (!interacted) {
                                            interacted = true
                                            isInteracting = true
                                        }
                                        val transformed = CropTransformMath.applyPinchAndPan(
                                            currentZoom = workingZoom,
                                            currentOffset = workingRawOffset,
                                            zoomChange = zoomChange,
                                            panChange = panChange,
                                            centroid = anchorCentroid,
                                            cropCenter = cropRect.center,
                                        )
                                        workingZoom = transformed.zoom
                                        workingRawOffset = transformed.offset

                                        val frame = CropFrame(
                                            image = source,
                                            zoom = workingZoom,
                                            offset = workingRawOffset,
                                            preview = cropViewport,
                                            rotationQuarterTurns = rotationTurns,
                                        )
                                        latestDampedOffset = frame.dampedOffset(workingRawOffset)
                                        val snapZoom = workingZoom
                                        val snapOffset = latestDampedOffset
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            zoomAnim.snapTo(snapZoom)
                                            offsetAnim.snapTo(snapOffset)
                                        }
                                        event.changes.forEach { change ->
                                            if (change.positionChanged()) change.consume()
                                        }
                                    }
                                }

                                val upTimeMs = System.currentTimeMillis()
                                if (interacted) {
                                    isInteracting = false
                                    settleBoundsAnimated(
                                        source = source,
                                        targetZoom = workingZoom,
                                        currentOffset = latestDampedOffset,
                                    )
                                } else if (
                                    maxPointerCount == 1 &&
                                    !movedBeyondSlop &&
                                    (upTimeMs - downTimeMs) <= DOUBLE_TAP_MAX_DURATION_MS
                                ) {
                                    val withinWindow = (upTimeMs - lastTapTimeMs) <= DOUBLE_TAP_WINDOW_MS &&
                                        hypot(
                                            (downPos.x - lastTapPosition.x).toDouble(),
                                            (downPos.y - lastTapPosition.y).toDouble(),
                                        ) <= touchSlop * 4f
                                    if (withinWindow) {
                                        lastTapTimeMs = 0L
                                        val targetZoom = if (zoomAnim.value > 1.35f) {
                                            CropTransformMath.MIN_ZOOM
                                        } else {
                                            CropTransformMath.DOUBLE_TAP_ZOOM
                                        }
                                        val targetOffset = if (targetZoom <= 1.01f) {
                                            Offset.Zero
                                        } else {
                                            val anchored = CropTransformMath.applyPinchAndPan(
                                                currentZoom = zoomAnim.value,
                                                currentOffset = offsetAnim.value,
                                                zoomChange = targetZoom / zoomAnim.value,
                                                panChange = Offset.Zero,
                                                centroid = downPos,
                                                cropCenter = cropRect.center,
                                            ).offset
                                            CropFrame(
                                                image = source,
                                                zoom = targetZoom,
                                                offset = anchored,
                                                preview = cropViewport,
                                                rotationQuarterTurns = rotationTurns,
                                            ).boundedOffset()
                                        }
                                        settleJob?.cancel()
                                        settleJob = scope.launch {
                                            launch {
                                                zoomAnim.animateTo(
                                                    targetZoom,
                                                    spring(dampingRatio = 0.82f, stiffness = 400f),
                                                )
                                            }
                                            launch {
                                                offsetAnim.animateTo(
                                                    targetOffset,
                                                    spring(dampingRatio = 0.82f, stiffness = 400f),
                                                )
                                            }
                                        }
                                    } else {
                                        lastTapTimeMs = upTimeMs
                                        lastTapPosition = downPos
                                    }
                                }
                            }
                        } finally {
                            isInteracting = false
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (source != null && !source.isRecycled && !cropRect.isEmpty) {
                    val currentZoom = zoomAnim.value
                    val currentOffset = offsetAnim.value
                    val aperturePath = remember(cropRect, mode) {
                        buildCropAperturePath(cropRect, mode)
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .semantics { contentDescription = "全屏裁切画布，支持单指拖动与双指缩放" },
                    ) {
                        drawCropStage(
                            source = source,
                            cropRect = cropRect,
                            cropViewport = cropViewport,
                            mode = mode,
                            zoom = currentZoom,
                            offset = currentOffset,
                            rotationQuarterTurns = rotationTurns,
                            aperturePath = aperturePath,
                            gridAlpha = gridAlpha,
                            drawMatrix = drawMatrix,
                            bitmapPaint = bitmapPaint,
                        )
                    }

                    if (mode == CropDialogMode.ADAPTIVE_APP_ICON) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.62f),
                            border = BorderStroke(1.dp, Color(0xFF9BE7B8).copy(alpha = 0.55f)),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp),
                        ) {
                            Text(
                                text = "绿色虚线内为桌面显示区 · 铺满外框导出 432×432 满幅图标",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                } else if (loading) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = colors.accentPrimary, strokeWidth = 2.5.dp)
                        Text(
                            text = "正在读取高清原图…",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = "点下方「从相册选择」载入图片",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.78f),
                        )
                    }
                }
            }

            // Bottom dock with fine zoom slider + actions
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DARK_DOCK_BG)
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (source != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "缩放 ${String.format(Locale.US, "%.1f×", zoomAnim.value)} · 单指拖动 / 双指缩放 / 双击放大",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.76f),
                        )
                    }
                    Slider(
                        value = zoomAnim.value,
                        onValueChange = { nextZoom ->
                            settleJob?.cancel()
                            settleJob = null
                            val prevZoom = zoomAnim.value.coerceAtLeast(CropTransformMath.MIN_ZOOM)
                            val scaledOffset = offsetAnim.value * (nextZoom / prevZoom)
                            val rebounded = CropFrame(
                                image = source,
                                zoom = nextZoom,
                                offset = scaledOffset,
                                preview = cropViewport,
                                rotationQuarterTurns = rotationTurns,
                            ).boundedOffset()
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                zoomAnim.snapTo(nextZoom)
                                offsetAnim.snapTo(rebounded)
                            }
                        },
                        enabled = !isSaving,
                        valueRange = CropTransformMath.MIN_ZOOM..CropTransformMath.MAX_ZOOM,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF9BE7B8),
                            activeTrackColor = Color(0xFF52B788),
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                        ),
                    )
                }

                error?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFF8A80),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            AppIconManager.beginExternalActivityFlow()
                            runCatching {
                                pickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            }.onFailure {
                                AppIconManager.endExternalActivityFlow()
                                error = "相册暂不可用，请稍后重试"
                            }
                        },
                        enabled = !isSaving,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (source != null) "换一张" else "从相册选择", maxLines = 1)
                    }

                    if (allowReset && onReset != null) {
                        OutlinedButton(
                            onClick = {
                                if (isSaving || loading) return@OutlinedButton
                                isSaving = true
                                error = null
                                scope.launch {
                                    try {
                                        val err = onReset()
                                        error = err
                                        if (err == null) onDismiss()
                                    } finally {
                                        isSaving = false
                                    }
                                }
                            },
                            enabled = !isSaving && !loading,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.coralAlertBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFFA49C)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("恢复默认", maxLines = 1)
                        }
                    }

                    Button(
                        onClick = {
                            val bmp = source ?: return@Button
                            if (isSaving || loading || cropViewport.width <= 0 || cropViewport.height <= 0) return@Button
                            if (!bitmapGuard.acquireForRead(bmp)) return@Button
                            isSaving = true
                            error = null
                            val frame = CropFrame(
                                image = bmp,
                                zoom = zoomAnim.value.coerceIn(CropTransformMath.MIN_ZOOM, CropTransformMath.MAX_ZOOM),
                                offset = offsetAnim.value,
                                preview = cropViewport,
                                rotationQuarterTurns = rotationTurns,
                            )
                            val committedUri = selectedUri
                            scope.launch {
                                try {
                                    val err = onConfirmFrame(frame)
                                    error = err
                                    if (err == null) {
                                        onConfirmSourceUri?.invoke(committedUri)
                                        onDismiss()
                                    }
                                } finally {
                                    bitmapGuard.releaseAfterRead(bmp)
                                    isSaving = false
                                }
                            }
                        },
                        enabled = source != null && !source.isRecycled && !isSaving && !loading,
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accentPrimary,
                            contentColor = colors.accentOnPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1.2f)
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isSaving) "正在保存…" else confirmLabel, maxLines = 1)
                    }
                }
            }
        }
    }
}

internal fun computeCropApertureRect(canvasSize: IntSize, mode: CropDialogMode): Rect {
    if (canvasSize.width <= 0 || canvasSize.height <= 0) return Rect.Zero
    val w = canvasSize.width.toFloat()
    val h = canvasSize.height.toFloat()
    val rectW: Float
    val rectH: Float
    when (mode) {
        CropDialogMode.CIRCULAR_AVATAR,
        CropDialogMode.ADAPTIVE_APP_ICON,
        -> {
            val edge = min(w * 0.84f, h * 0.78f).coerceAtLeast(1f)
            rectW = edge
            rectH = edge
        }
        CropDialogMode.PORTRAIT_WALLPAPER -> {
            val maxW = w * 0.80f
            val maxH = h * 0.84f
            val targetAspect = 9f / 16f
            if (maxW / maxH > targetAspect) {
                rectH = maxH
                rectW = maxH * targetAspect
            } else {
                rectW = maxW
                rectH = maxW / targetAspect
            }
        }
    }
    val left = (w - rectW) / 2f
    val top = (h - rectH) / 2f
    return Rect(left, top, left + rectW, top + rectH)
}

internal fun buildCropAperturePath(cropRect: Rect, mode: CropDialogMode): Path = Path().apply {
    when (mode) {
        CropDialogMode.CIRCULAR_AVATAR -> addOval(cropRect)
        CropDialogMode.ADAPTIVE_APP_ICON -> addRoundRect(
            RoundRect(cropRect, CornerRadius(10f, 10f)),
        )
        CropDialogMode.PORTRAIT_WALLPAPER -> addRoundRect(
            RoundRect(cropRect, CornerRadius(24f, 24f)),
        )
    }
}

/**
 * Renders the crop stage without destructive `BlendMode.Clear`:
 * 1. Draws the transformed source bitmap across the clipped stage;
 * 2. Draws the dark scrim STRICTLY outside [aperturePath] via `ClipOp.Difference`, preserving
 *    100% unobstructed source pixels inside the crop window;
 * 3. Overlays optional 3x3 rule-of-thirds grid, crisp aperture border, and 72/108 adaptive safe guide.
 */
internal fun DrawScope.drawCropStage(
    source: Bitmap,
    cropRect: Rect,
    cropViewport: IntSize,
    mode: CropDialogMode,
    zoom: Float,
    offset: Offset,
    rotationQuarterTurns: Int,
    aperturePath: Path,
    gridAlpha: Float,
    drawMatrix: Matrix,
    bitmapPaint: AndroidPaint,
) {
    val frame = CropFrame(
        image = source,
        zoom = zoom,
        offset = offset,
        preview = cropViewport,
        rotationQuarterTurns = rotationQuarterTurns,
    )
    val localMatrix = frame.buildMatrix(
        outputWidth = cropViewport.width,
        outputHeight = cropViewport.height,
        useRawOffset = true,
    )
    drawMatrix.set(localMatrix)
    drawMatrix.postTranslate(cropRect.left, cropRect.top)
    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawBitmap(source, drawMatrix, bitmapPaint)
    }

    // Dark scrim strictly OUTSIDE the crop aperture (never erases photo pixels inside the window!)
    clipPath(path = aperturePath, clipOp = ClipOp.Difference) {
        drawRect(color = Color.Black.copy(alpha = CROP_SCRIM_ALPHA))
    }

    if (gridAlpha > 0.01f) {
        val gridColor = Color.White.copy(alpha = 0.36f * gridAlpha)
        val thirdW = cropRect.width / 3f
        val thirdH = cropRect.height / 3f
        clipPath(path = aperturePath, clipOp = ClipOp.Intersect) {
            for (i in 1..2) {
                val x = cropRect.left + thirdW * i
                drawLine(
                    color = gridColor,
                    start = Offset(x, cropRect.top),
                    end = Offset(x, cropRect.bottom),
                    strokeWidth = 1.dp.toPx(),
                )
                val y = cropRect.top + thirdH * i
                drawLine(
                    color = gridColor,
                    start = Offset(cropRect.left, y),
                    end = Offset(cropRect.right, y),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }
    }

    when (mode) {
        CropDialogMode.CIRCULAR_AVATAR -> {
            drawCircle(
                color = Color.White.copy(alpha = 0.90f),
                radius = min(cropRect.width, cropRect.height) / 2f,
                center = cropRect.center,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
        CropDialogMode.ADAPTIVE_APP_ICON -> {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.88f),
                topLeft = cropRect.topLeft,
                size = cropRect.size,
                cornerRadius = CornerRadius(10f, 10f),
                style = Stroke(width = 1.75.dp.toPx()),
            )
            val safeEdge = cropRect.width * CropTransformMath.ADAPTIVE_ICON_SAFE_ZONE_RATIO
            val safeInset = (cropRect.width - safeEdge) / 2f
            val safeTopLeft = Offset(cropRect.left + safeInset, cropRect.top + safeInset)
            drawRoundRect(
                color = Color(0xFF9BE7B8).copy(alpha = 0.92f),
                topLeft = safeTopLeft,
                size = Size(safeEdge, safeEdge),
                cornerRadius = CornerRadius(safeEdge * 0.24f, safeEdge * 0.24f),
                style = Stroke(
                    width = 1.75.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f),
                ),
            )
        }
        CropDialogMode.PORTRAIT_WALLPAPER -> {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.88f),
                topLeft = cropRect.topLeft,
                size = cropRect.size,
                cornerRadius = CornerRadius(24f, 24f),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}
