package com.companion.space.feature.pairing

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Size as AndroidSize
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

private val ScannerEmerald = Color(0xFF6FE3B5)
private val ScannerEmeraldDeep = Color(0xFF2D6A4F)
private val ScannerGlassDark = Color(0x99101A16)
private val ScannerGlassBorder = Color(0x3DFFFFFF)

/**
 * Flagship edge-to-edge full-screen QR scanner inspired by WeChat / Google Lens:
 * - Full-screen CameraX preview with crisp autofocus & 1280x720 target resolution
 * - Dark cinema cutout overlay with glowing botanical-emerald L-brackets & laser sweep
 * - Pinch-to-zoom + quick 1x/2x zoom pill for distant PC monitors + tap-to-focus ring
 * - Bottom frosted dock: Torch toggle, Gallery QR picker (PickVisualMedia), Manual Connect
 * - Top floating bar: Back, Title, and `?` 3-step QR location guide bottom sheet
 */
@Composable
fun FullScreenQrScannerOverlay(
    isSubmitting: Boolean,
    isPairedSuccess: Boolean,
    errorMessage: String?,
    infoMessage: String?,
    untrustedCleartextHost: String? = null,
    onTrustCleartextHost: (() -> Unit)? = null,
    onQrScanned: (raw: String, fromGallery: Boolean) -> Unit,
    onGalleryDecodeFailed: () -> Unit,
    onDismissError: () -> Unit,
    onRetryScan: () -> Unit = onDismissError,
    onSwitchToManual: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val scanGate = remember { QrScanDebounceGate() }
    val latestSubmitting by rememberUpdatedState(isSubmitting)
    val latestPaired by rememberUpdatedState(isPairedSuccess)
    val latestErrorMessage by rememberUpdatedState(errorMessage)
    val latestOnQrScanned by rememberUpdatedState(onQrScanned)

    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        state = backVisualState,
        onBack = onClose,
    )

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasRequestedPermissionOnce by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !hasRequestedPermissionOnce) {
            hasRequestedPermissionOnce = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var isDecodingGallery by remember { mutableStateOf(false) }
    val latestDecodingGallery by rememberUpdatedState(isDecodingGallery)
    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isDecodingGallery = true
                val decoded = QrImageDecoder.decodeFromUri(context, uri)
                isDecodingGallery = false
                if (!decoded.isNullOrBlank()) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    latestOnQrScanned(decoded, true)
                } else {
                    onGalleryDecodeFailed()
                }
            }
        }
    }

    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundPreview by remember { mutableStateOf<Preview?>(null) }
    var boundAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }
    var isCameraDisposed by remember { mutableStateOf(false) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var torchEnabled by remember { mutableStateOf(false) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var minZoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoomRatio by remember { mutableFloatStateOf(4f) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var showGuideSheet by remember { mutableStateOf(false) }

    // Auto-fade tap-to-focus reticle
    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            delay(950L)
            focusTapOffset = null
        }
    }

    // Pause re-scanning the SAME QR payload immediately whenever an error surfaces,
    // preventing 30fps CameraX frames from re-firing error banners or haptic vibrations.
    LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrBlank()) {
            scanGate.pauseForError(nowMs = SystemClock.elapsedRealtime())
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val qrReader = remember { QrImageDecoder.createQrReader() }

    DisposableEffect(Unit) {
        onDispose {
            isCameraDisposed = true
            runCatching { cameraRef?.cameraControl?.enableTorch(false) }
            boundAnalysis?.clearAnalyzer()
            val cases = listOfNotNull(boundPreview, boundAnalysis).toTypedArray()
            if (cases.isNotEmpty()) runCatching { cameraProviderRef?.unbind(*cases) }
            boundPreview = null
            boundAnalysis = null
            cameraProviderRef = null
            cameraRef = null
            analysisExecutor.shutdown()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(Color.Black),
    ) {
        if (hasCameraPermission) {
            // 1. Edge-to-Edge Live CameraX Preview with Pinch-to-Zoom & Tap-to-Focus
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(cameraRef) {
                        detectTransformGestures { _, _, zoomChange, _ ->
                            val cam = cameraRef ?: return@detectTransformGestures
                            val nextZoom = (zoomRatio * zoomChange).coerceIn(minZoomRatio, maxZoomRatio)
                            zoomRatio = nextZoom
                            cam.cameraControl.setZoomRatio(nextZoom)
                        }
                    }
                    .pointerInput(cameraRef, previewViewRef) {
                        detectTapGestures { tapOffset ->
                            val cam = cameraRef ?: return@detectTapGestures
                            val pv = previewViewRef ?: return@detectTapGestures
                            focusTapOffset = tapOffset
                            val point = pv.meteringPointFactory.createPoint(tapOffset.x, tapOffset.y)
                            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            runCatching { cam.cameraControl.startFocusAndMetering(action) }
                        }
                    },
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    }
                    previewViewRef = previewView

                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener(
                        {
                            runCatching {
                                val cameraProvider = providerFuture.get()
                                if (isCameraDisposed) return@runCatching
                                cameraProviderRef = cameraProvider
                                val resolutionSelector = ResolutionSelector.Builder()
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            AndroidSize(1280, 720),
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                        ),
                                    )
                                    .build()

                                val preview = Preview.Builder()
                                    .setResolutionSelector(resolutionSelector)
                                    .build()
                                    .also { it.setSurfaceProvider(previewView.surfaceProvider) }

                                val analysis = ImageAnalysis.Builder()
                                    .setResolutionSelector(resolutionSelector)
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()

                                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                    try {
                                        val isBusy = isCameraDisposed || showGuideSheet || latestSubmitting || latestPaired || latestDecodingGallery
                                        if (!isBusy) {
                                            val decoded = QrImageDecoder.decodeFromImageProxy(qrReader, imageProxy)
                                            val accepted = scanGate.shouldAcceptFrame(
                                                decodedRaw = decoded,
                                                isBusy = false,
                                                hasActiveError = !latestErrorMessage.isNullOrBlank(),
                                                nowMs = SystemClock.elapsedRealtime(),
                                            )
                                            if (accepted && !decoded.isNullOrBlank()) {
                                                val payload = decoded.trim()
                                                ContextCompat.getMainExecutor(ctx).execute {
                                                    if (isCameraDisposed || showGuideSheet || latestSubmitting || latestPaired ||
                                                        latestDecodingGallery || !lifecycleOwner.lifecycle.currentState.isAtLeast(
                                                            androidx.lifecycle.Lifecycle.State.RESUMED,
                                                        )
                                                    ) return@execute
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    latestOnQrScanned(payload, false)
                                                }
                                            }
                                        }
                                    } finally {
                                        imageProxy.close()
                                    }
                                }

                                boundPreview = preview
                                boundAnalysis = analysis
                                val boundCamera = cameraProvider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    analysis,
                                )
                                cameraRef = boundCamera
                                boundCamera.cameraInfo.zoomState.value?.let { z ->
                                    minZoomRatio = z.minZoomRatio
                                    maxZoomRatio = z.maxZoomRatio.coerceAtMost(6f)
                                    zoomRatio = z.zoomRatio
                                }
                            }
                        },
                        ContextCompat.getMainExecutor(ctx),
                    )
                    previewView
                },
            )

            // 2. Cinema Dark Scrim with Transparent Rounded Cutout + Glowing L-Brackets + Laser Sweep
            ScannerCinemaOverlay(
                isActive = !isSubmitting && !isPairedSuccess && !isDecodingGallery && errorMessage.isNullOrBlank(),
                modifier = Modifier.fillMaxSize(),
            )

            // 3. Tap-to-Focus animated reticle
            focusTapOffset?.let { tap ->
                val ringScale by animateFloatAsState(
                    targetValue = 1f,
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    label = "focus_ring_scale",
                )
                val ringSizePx = with(LocalDensity.current) { 64.dp.toPx() }
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (tap.x - ringSizePx / 2f).roundToInt(),
                                y = (tap.y - ringSizePx / 2f).roundToInt(),
                            )
                        }
                        .size((64 * ringScale).dp)
                        .border(1.8.dp, ScannerEmerald, CircleShape),
                )
            }

            // 4. Guidance Copy + Quick 1x/2x Zoom Pill anchored comfortably under the scan frame
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = 292.dp, start = 24.dp, end = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "对准「陪伴小屋 → 手机端连接」中的配对二维码",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = Color.White.copy(alpha = 0.94f),
                    textAlign = TextAlign.Center,
                )

                if (maxZoomRatio >= 1.9f) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ScannerGlassDark)
                            .border(1.dp, ScannerGlassBorder, CircleShape)
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val is2x = zoomRatio >= 1.65f
                        ZoomPillOption(
                            label = "1x",
                            selected = !is2x,
                            onClick = {
                                val target = 1f.coerceIn(minZoomRatio, maxZoomRatio)
                                zoomRatio = target
                                cameraRef?.cameraControl?.setZoomRatio(target)
                            },
                        )
                        ZoomPillOption(
                            label = "2x",
                            selected = is2x,
                            onClick = {
                                val target = 2f.coerceIn(minZoomRatio, maxZoomRatio)
                                zoomRatio = target
                                cameraRef?.cameraControl?.setZoomRatio(target)
                            },
                        )
                    }
                }
            }
        } else {
            // Graceful Full-Screen Dark Permission Rationale
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0B1411))
                    .padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(MaterialTheme.shapes.large)
                        .background(ScannerEmeraldDeep.copy(alpha = 0.35f))
                        .border(1.dp, ScannerEmerald.copy(alpha = 0.45f), MaterialTheme.shapes.large),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        tint = ScannerEmerald,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "需要相机权限进行扫码配对",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "允许使用相机即可对准电脑屏幕秒连，或直接从相册选择配对二维码截图",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.76f),
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ScannerEmerald,
                        contentColor = Color(0xFF0A2016),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Text(
                        text = "允许使用相机",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        galleryPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("改从相册选二维码", maxLines = 1, softWrap = false)
                }
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onSwitchToManual) {
                    Text(
                        text = "手动填写地址",
                        color = ScannerEmerald,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // 5. Top Translucent Floating Bar (Status-Bar Aware)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ScannerCircleIconButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                onClick = onClose,
            )

            Text(
                text = "扫一扫配对",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
            )

            ScannerCircleIconButton(
                icon = Icons.AutoMirrored.Rounded.HelpOutline,
                contentDescription = "配对二维码在哪里",
                onClick = { showGuideSheet = true },
            )
        }

        // 6. Floating Friendly Error Toast Banner (paused until dismissed, retried, moved away, or new QR)
        AnimatedVisibility(
            visible = !errorMessage.isNullOrBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 68.dp, start = 20.dp, end = 20.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = Color(0xF23B1917),
                border = BorderStroke(1.dp, Color(0x99F08B80)),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = Color(0xFFFFB4AB),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                scanGate.onRetryRequested()
                                onRetryScan()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = "重试",
                                color = ScannerEmerald,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        IconButton(
                            onClick = {
                                scanGate.onErrorDismissed()
                                onDismissError()
                            },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭提示",
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    if (!untrustedCleartextHost.isNullOrBlank() && onTrustCleartextHost != null) {
                        Button(
                            onClick = {
                                scanGate.onRetryRequested()
                                onTrustCleartextHost()
                            },
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ScannerEmerald,
                                contentColor = Color(0xFF0A2016),
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "这是我信任的自建服务，仍用 HTTP 连接",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }

        // 7. Bottom Floating Frosted-Glass Control Dock (Nav-Bar Inset Aware)
        if (hasCameraPermission) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(ScannerGlassDark)
                    .border(1.dp, ScannerGlassBorder, MaterialTheme.shapes.extraLarge)
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScannerDockAction(
                    icon = if (torchEnabled) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                    label = if (torchEnabled) "关闭照明" else "轻触照亮",
                    active = torchEnabled,
                    onClick = {
                        val next = !torchEnabled
                        torchEnabled = next
                        runCatching { cameraRef?.cameraControl?.enableTorch(next) }
                    },
                    modifier = Modifier.weight(1f),
                )
                ScannerDockAction(
                    icon = Icons.Rounded.PhotoLibrary,
                    label = "相册二维码",
                    active = isDecodingGallery,
                    onClick = {
                        galleryPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
                ScannerDockAction(
                    icon = Icons.Rounded.Keyboard,
                    label = "手动连接",
                    active = false,
                    onClick = onSwitchToManual,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 8. Submitting / Gallery Decoding / Paired Success Overlay
        AnimatedVisibility(
            visible = isSubmitting || isPairedSuccess || isDecodingGallery,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.56f)),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = Color(0xF012241E),
                    border = BorderStroke(1.dp, ScannerEmerald.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (isPairedSuccess) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "配对成功",
                                tint = ScannerEmerald,
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = infoMessage ?: "配对成功，欢迎回家",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                        } else {
                            CircularProgressIndicator(
                                color = ScannerEmerald,
                                strokeWidth = 2.8.dp,
                                modifier = Modifier.size(34.dp),
                            )
                            Text(
                                text = if (isDecodingGallery) "正在识别图片中的二维码…" else (infoMessage ?: "正在完成配对…"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }

    // 9. Quick 3-Step QR Location Guide Bottom Sheet
    if (showGuideSheet) {
        val colors = BotanicalTheme.colors
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        CompanionBottomSheet(
            onDismissRequest = { showGuideSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "在哪里找配对二维码？",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                    IconButton(onClick = { showGuideSheet = false }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                    }
                }
                PairingThreeStepGuideContent()
                Button(
                    onClick = { showGuideSheet = false },
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("我知道了，继续扫码", maxLines = 1, softWrap = false)
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun ScannerCinemaOverlay(
    isActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "qr_laser_beam")
    val laserProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "qr_laser_y",
    )

    Canvas(modifier = modifier) {
        val boxSide = minOf(260.dp.toPx(), size.width * 0.72f, size.height * 0.48f)
        val left = (size.width - boxSide) / 2f
        val top = (size.height - boxSide) / 2f - 36.dp.toPx()
        val cornerPx = 24.dp.toPx()

        // 1. Even-odd dark cinema scrim leaving cutout completely transparent
        val scrimPath = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(
                RoundRect(
                    left = left,
                    top = top,
                    right = left + boxSide,
                    bottom = top + boxSide,
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                ),
            )
        }
        drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.56f))

        // Subtle inner cutout border
        drawRoundRect(
            color = Color.White.copy(alpha = 0.22f),
            topLeft = Offset(left, top),
            size = Size(boxSide, boxSide),
            cornerRadius = CornerRadius(cornerPx, cornerPx),
            style = Stroke(width = 1.dp.toPx()),
        )

        // 2. Four glowing emerald L-shaped corner brackets
        val strokePx = 4.dp.toPx()
        val arm = 26.dp.toPx()
        val r = cornerPx

        fun drawCornerBracket(pathBuilder: Path.() -> Unit) {
            val p = Path().apply(pathBuilder)
            drawPath(
                path = p,
                color = ScannerEmerald.copy(alpha = 0.32f),
                style = Stroke(width = strokePx + 5.dp.toPx(), cap = StrokeCap.Round),
            )
            drawPath(
                path = p,
                color = ScannerEmerald,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }

        // Top-Left
        drawCornerBracket {
            moveTo(left, top + arm + r * 0.4f)
            lineTo(left, top + r)
            quadraticTo(left, top, left + r, top)
            lineTo(left + arm + r * 0.4f, top)
        }
        // Top-Right
        drawCornerBracket {
            moveTo(left + boxSide - arm - r * 0.4f, top)
            lineTo(left + boxSide - r, top)
            quadraticTo(left + boxSide, top, left + boxSide, top + r)
            lineTo(left + boxSide, top + arm + r * 0.4f)
        }
        // Bottom-Left
        drawCornerBracket {
            moveTo(left, top + boxSide - arm - r * 0.4f)
            lineTo(left, top + boxSide - r)
            quadraticTo(left, top + boxSide, left + r, top + boxSide)
            lineTo(left + arm + r * 0.4f, top + boxSide)
        }
        // Bottom-Right
        drawCornerBracket {
            moveTo(left + boxSide - arm - r * 0.4f, top + boxSide)
            lineTo(left + boxSide - r, top + boxSide)
            quadraticTo(left + boxSide, top + boxSide, left + boxSide, top + boxSide - r)
            lineTo(left + boxSide, top + boxSide - arm - r * 0.4f)
        }

        // 3. Smooth vertical scanning laser beam
        if (isActive) {
            val padX = 16.dp.toPx()
            val travelTop = top + 18.dp.toPx()
            val travelBottom = top + boxSide - 18.dp.toPx()
            val beamY = travelTop + (travelBottom - travelTop) * laserProgress
            val edgeFade = when {
                laserProgress < 0.1f -> laserProgress / 0.1f
                laserProgress > 0.9f -> (1f - laserProgress) / 0.1f
                else -> 1f
            }

            // Soft trailing glow behind beam
            val trailHeight = 28.dp.toPx()
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        ScannerEmerald.copy(alpha = 0.24f * edgeFade),
                    ),
                    startY = (beamY - trailHeight).coerceAtLeast(top + 8.dp.toPx()),
                    endY = beamY,
                ),
                topLeft = Offset(left + padX, (beamY - trailHeight).coerceAtLeast(top + 8.dp.toPx())),
                size = Size(boxSide - padX * 2f, (beamY - (beamY - trailHeight).coerceAtLeast(top + 8.dp.toPx())).coerceAtLeast(1f)),
            )

            // Crisp emerald center line
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        ScannerEmerald.copy(alpha = 0.95f * edgeFade),
                        Color.White.copy(alpha = 0.9f * edgeFade),
                        ScannerEmerald.copy(alpha = 0.95f * edgeFade),
                        Color.Transparent,
                    ),
                    startX = left + padX,
                    endX = left + boxSide - padX,
                ),
                start = Offset(left + padX, beamY),
                end = Offset(left + boxSide - padX, beamY),
                strokeWidth = 2.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun ScannerCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(ScannerGlassDark)
            .border(1.dp, ScannerGlassBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun ZoomPillOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) ScannerEmerald else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) Color(0xFF0A2016) else Color.White.copy(alpha = 0.85f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ScannerDockAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(
                    if (active) ScannerEmerald else Color.White.copy(alpha = 0.14f),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) Color(0xFF0A2016) else Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = if (active) ScannerEmerald else Color.White.copy(alpha = 0.92f),
            maxLines = 1,
            softWrap = false,
        )
    }
}
