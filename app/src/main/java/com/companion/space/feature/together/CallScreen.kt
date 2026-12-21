package com.companion.space.feature.together

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import com.companion.space.ui.theme.rememberDecorativeFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WbIncandescent
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CallTranscriptEntry
import com.companion.space.core.model.CallTtsLanguage
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CallScreen(
    roomUrl: String? = null,
    onEnterPip: () -> Unit,
    onNavigateBack: () -> Unit,
    viewModel: CallViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    var whisperInput by remember { mutableStateOf("") }
    var showTranscriptDrawer by remember { mutableStateOf(false) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var micDeniedOnce by remember { mutableStateOf(false) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            micDeniedOnce = false
            viewModel.onMicPermissionGranted(roomUrl)
        } else {
            micDeniedOnce = true
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.setCameraEnabled(true)
        }
    }

    var hasBluetoothConnectPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT,
                ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val bluetoothConnectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasBluetoothConnectPermission = granted
        if (granted) {
            viewModel.refreshAudioRouting()
        }
    }

    fun hasConnectedBluetoothAudioDevice(): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        }.getOrDefault(false)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    hasMicPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    viewModel.onVisibilityChanged(true, hasMicPermission)
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
                        PackageManager.PERMISSION_GRANTED && state.isCameraEnabled
                    ) viewModel.setCameraEnabled(false)
                }
                Lifecycle.Event.ON_STOP -> {
                    val pip = (context as? android.app.Activity)?.isInPictureInPictureMode == true
                    if (!pip) {
                        viewModel.cancelPtt()
                        viewModel.onVisibilityChanged(false, hasMicPermission)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.cancelPtt()
        }
    }

    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(state = backVisualState) {
        when {
            showLanguageSheet -> showLanguageSheet = false
            showTranscriptDrawer -> showTranscriptDrawer = false
            else -> viewModel.hangUp(onNavigateBack)
        }
    }

    var hasNavigatedBack by remember { mutableStateOf(false) }
    fun navigateBackOnce() {
        if (!hasNavigatedBack) {
            hasNavigatedBack = true
            onNavigateBack()
        }
    }

    // Graceful server-requested hangup after playback finishes (`after_playback_action == "hangup"`)
    // CallViewModel already terminates mic/FGS immediately in viewModelScope (including when locked);
    // once visible, pause briefly on remote farewell so the goodbye feels calm and natural.
    LaunchedEffect(state.audioState.remoteHangupRequested, state.serviceHangupRequested) {
        if (state.audioState.remoteHangupRequested) {
            kotlinx.coroutines.delay(650L)
            if (state.serviceHangupRequested) {
                navigateBackOnce()
            } else {
                viewModel.hangUp(::navigateBackOnce)
            }
        } else if (state.serviceHangupRequested) {
            navigateBackOnce()
        }
    }

    if (!state.entered && !state.isConnecting) {
        Column(
            modifier = Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background)))
                .statusBarsPadding().displayCutoutPadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text("与${state.roleName}通话", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
            Text(
                when {
                    micDeniedOnce -> "未开启麦克风。你仍可选择仅收听和发文字。"
                    else -> state.statusNote ?: "选择如何加入。你可以随时静音、发文字，或在通话中打开摄像头。"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Button(
                onClick = {
                    if (hasMicPermission) viewModel.startCallIfNeeded(roomUrl)
                    else audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("开始语音通话") }
            OutlinedButton(
                onClick = {
                    micDeniedOnce = false
                    viewModel.startListenOnlyCallIfNeeded(roomUrl)
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("仅收听和发文字") }
            TextButton(
                onClick = { viewModel.hangUp(onNavigateBack) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("返回") }
        }
        return
    }

    val compact = LocalConfiguration.current.screenHeightDp / LocalDensity.current.fontScale < 680
    // Keep as State<Float> and read ONLY inside Canvas draw phase -> zero 60/120fps recomposition!
    val breathState = rememberDecorativeFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo_breath",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            ),
    ) {
        // Optional front-camera soft warm screen-flash fill ring
        if (state.isCameraEnabled && state.useFrontCamera && state.isFrontScreenFlashOn) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x66FFF7E6))
                    .border(16.dp, Color(0xEEFFF9EE)),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .imePadding()
                .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar with Back + Transcript History + PiP + DSP & Reconnect banner
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { viewModel.hangUp(onNavigateBack) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = colors.textPrimary,
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.roleName,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                state.audioState.reconnectingInSeconds != null ->
                                    "连接中断 · ${state.audioState.reconnectingInSeconds} 秒后自动恢复"
                                state.isConnecting -> "正在连线…"
                                state.audioState.isConnected -> formatDurationMs(state.elapsedSeconds * 1000L)
                                else -> "待接通"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.audioState.reconnectingInSeconds != null) colors.coralAlert else colors.accentPrimary,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showTranscriptDrawer = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Forum,
                                contentDescription = "聊天记录",
                                tint = colors.accentPrimary,
                            )
                        }
                        IconButton(onClick = onEnterPip) {
                            Icon(
                                imageVector = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = "画中画",
                                tint = colors.textPrimary,
                            )
                        }
                    }
                }

                // Auto-reconnect countdown banner
                AnimatedVisibility(visible = state.audioState.reconnectingInSeconds != null) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colors.coralAlertSoft,
                        border = BorderStroke(1.dp, colors.coralAlertBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "连接中断 · ${state.audioState.reconnectingInSeconds ?: 0} 秒后自动恢复",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.coralAlert,
                            )
                            TextButton(
                                onClick = viewModel::reconnectNow,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("立即重连", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                // Graceful listen-only / text-whisper banner when microphone permission is denied
                AnimatedVisibility(visible = !hasMicPermission) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colors.warmLampSoft,
                        border = BorderStroke(1.dp, colors.warmLampBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "当前为文字收听模式，授麦克风权限即可开口说话",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(
                                onClick = {
                                    if (!micDeniedOnce) {
                                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    } else {
                                        runCatching {
                                            context.startActivity(
                                                Intent(
                                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                    Uri.fromParts("package", context.packageName, null),
                                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text("去开启", maxLines = 1, softWrap = false, color = colors.accentPrimary)
                            }
                        }
                    }
                }

                // Voice/STT error notice banner (never swallow stt_unavailable / mic errors silently)
                AnimatedVisibility(
                    visible = !state.audioState.lastErrorMessage.isNullOrBlank() &&
                        !(state.audioState.lastErrorCode == "mic_permission_denied" && !hasMicPermission),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colors.coralAlertSoft,
                        border = BorderStroke(1.dp, colors.coralAlertBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colors.coralAlert,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = state.audioState.lastErrorMessage.orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.coralAlert,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(
                                onClick = viewModel::dismissErrorNotice,
                                modifier = Modifier.size(24.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭提示",
                                    tint = colors.coralAlert,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }

                // Live AEC, NS, Companion TTS mute & TTS language status chips
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CallDspChip(
                        label = "回声消除",
                        active = state.audioState.isAecActive,
                    )
                    CallDspChip(
                        label = "智能降噪",
                        active = state.audioState.isNoiseSuppressorActive,
                    )
                    Surface(
                        onClick = viewModel::toggleBackgroundVoiceKeepAlive,
                        shape = CircleShape,
                        color = if (state.backgroundVoiceFgsEnabled) colors.accentSoft else colors.surfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (state.backgroundVoiceFgsEnabled) colors.accentBorder else colors.hairlineRim,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                tint = if (state.backgroundVoiceFgsEnabled) colors.accentPrimary else colors.textTertiary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (state.backgroundVoiceFgsEnabled) "息屏保活" else "仅前台通话",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.backgroundVoiceFgsEnabled) colors.accentPrimary else colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Surface(
                        onClick = viewModel::toggleCompanionTts,
                        shape = CircleShape,
                        color = if (state.audioState.isCompanionTtsEnabled) colors.accentSoft else colors.warmLampSoft,
                        border = BorderStroke(
                            1.dp,
                            if (state.audioState.isCompanionTtsEnabled) colors.accentBorder else colors.warmLampBorder,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (state.audioState.isCompanionTtsEnabled) {
                                    Icons.Rounded.RecordVoiceOver
                                } else {
                                    Icons.Rounded.VolumeOff
                                },
                                contentDescription = null,
                                tint = if (state.audioState.isCompanionTtsEnabled) colors.accentPrimary else colors.warmLamp,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (state.audioState.isCompanionTtsEnabled) "伙伴发声" else "仅看字幕",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.audioState.isCompanionTtsEnabled) colors.accentPrimary else colors.warmLamp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (state.audioState.isRoomOwner) Surface(
                        onClick = { showLanguageSheet = true },
                        shape = CircleShape,
                        color = colors.accentSoft,
                        border = BorderStroke(1.dp, colors.accentBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Translate,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = state.audioState.callTtsLanguage.chipLabel(
                                    effectiveLanguage = state.audioState.effectiveTtsLanguage,
                                    pluginLanguage = state.audioState.pluginTtsLanguage,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            // Center portrait + breathing halo + live captions + barge-in interrupt
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier.size(192.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CallVoiceHaloCanvas(
                        audioLevelsFlow = viewModel.audioLevels,
                        breathState = breathState,
                        companionSpeaking = state.audioState.isCompanionSpeaking,
                        userSpeaking = state.audioState.isUserSpeaking,
                        warmLampColor = colors.warmLamp,
                        accentPrimaryColor = colors.accentPrimary,
                        modifier = Modifier.fillMaxSize(),
                    )

                    CompanionAvatar(
                        avatarUrl = state.avatarUrl,
                        roleName = state.roleName,
                        isPaired = true,
                        fallbackIconSize = 38.dp,
                        initialStyle = MaterialTheme.typography.displaySmall,
                        modifier = Modifier.size(114.dp),
                    )
                }

                // Live captions card (tap to open full transcript drawer)
                val lastLine = state.audioState.transcriptHistory.lastOrNull()
                val captionText = when {
                    !state.statusNote.isNullOrBlank() -> state.statusNote!!
                    lastLine != null && !lastLine.fromCompanion -> "${lastLine.speakerLabel.ifBlank { "房间成员" }}：${lastLine.text}"
                    state.audioState.lastCompanionReply.isNotBlank() -> "${state.roleName}：${state.audioState.lastCompanionReply}"
                    state.audioState.lastTranscript.isNotBlank() -> "你：${state.audioState.lastTranscript}"
                    state.audioState.statusText.isNotBlank() -> state.audioState.statusText
                    state.audioState.isCompanionSpeaking -> "${state.roleName}正在温柔回应…"
                    state.audioState.isUserSpeaking -> "正在聆听你的声音…"
                    state.audioState.talkMode == CallTalkMode.PUSH_TO_TALK -> "按住下方「按住说话」按钮即可开口"
                    else -> "随时开口说话，或在下方轻声发一句文字"
                }
                GlassCard(
                    onClick = { showTranscriptDrawer = true },
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = BotanicalRadius.GlassCard,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = captionText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val liveStatusHint = state.audioState.statusText.trim()
                    if (
                        liveStatusHint.isNotBlank() &&
                        liveStatusHint != captionText &&
                        state.audioState.lastErrorMessage.isNullOrBlank()
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = liveStatusHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentPrimary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (state.audioState.isCompanionSpeaking) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            TextButton(
                                onClick = viewModel::interruptCompanionVoice,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    text = "轻点打断插话",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.warmLamp,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            // Bottom controls: PTT/VAD switcher, Hold-to-Talk pad (when PTT), whisper input, circular controls
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompanionSegmentedBar(
                    items = listOf(
                        SegmentedTabItem(CallTalkMode.CONTINUOUS_VAD, "持续聆听", Icons.Rounded.Hearing),
                        SegmentedTabItem(CallTalkMode.PUSH_TO_TALK, "按住说话", Icons.Rounded.TouchApp),
                    ),
                    selectedValue = state.audioState.talkMode,
                    onSelect = viewModel::setTalkMode,
                )

                if (state.audioState.talkMode == CallTalkMode.PUSH_TO_TALK && hasMicPermission &&
                    state.audioState.isConnected && !state.audioState.isMuted
                ) {
                    val pressed = state.audioState.isPttPressed
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (pressed) colors.accentPrimary else colors.accentSoft,
                        border = BorderStroke(1.5.dp, colors.accentPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .semantics {
                                role = Role.Button
                                onClick(if (pressed) "发送语音" else "开始录音") {
                                    viewModel.setPttPressed(!pressed)
                                    true
                                }
                                if (pressed) {
                                    customActions = listOf(CustomAccessibilityAction("取消语音") {
                                        viewModel.cancelPtt()
                                        true
                                    })
                                }
                            }
                            .onPreviewKeyEvent { event ->
                                when (event.key) {
                                    Key.Spacebar, Key.Enter -> {
                                        viewModel.setPttPressed(event.type == KeyEventType.KeyDown)
                                        true
                                    }
                                    Key.Escape -> {
                                        viewModel.cancelPtt()
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable()
                            .pointerInput(viewModel) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    viewModel.setPttPressed(true)
                                    var released = false
                                    try {
                                        released = waitForUpOrCancellation() != null
                                    } finally {
                                        if (released) viewModel.setPttPressed(false) else viewModel.cancelPtt()
                                    }
                                }
                            },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = when {
                                    state.audioState.isPttFull -> "已到上限 · 松开发送或滑出取消"
                                    pressed -> "松开发送 · 滑出取消"
                                    else -> "按住说话"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (pressed) colors.accentOnPrimary else colors.accentPrimary,
                            )
                            if (pressed) {
                                Spacer(modifier = Modifier.height(4.dp))
                                val levels = viewModel.audioLevels.collectAsStateWithLifecycle()
                                LinearProgressIndicator(
                                    progress = { levels.value.inputLevel.coerceIn(0.08f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth(0.6f)
                                        .height(4.dp)
                                        .clip(CircleShape),
                                    color = colors.accentOnPrimary,
                                    trackColor = colors.accentOnPrimary.copy(alpha = 0.25f),
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = whisperInput,
                        onValueChange = { whisperInput = it },
                        placeholder = { Text("轻声文字提示（给${state.roleName}）…") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val text = whisperInput.trim()
                            if (text.isNotBlank()) {
                                viewModel.sendWhisper(text) {
                                    if (whisperInput.trim() == text) whisperInput = ""
                                }
                            }
                        },
                        enabled = whisperInput.isNotBlank() && state.audioState.isConnected,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Send,
                            contentDescription = "发送轻声提示",
                            tint = colors.accentPrimary,
                        )
                    }

                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CallCircleControl(
                        icon = if (state.audioState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        label = if (state.audioState.isMuted) "已静音" else "麦克风",
                        active = !state.audioState.isMuted,
                        onClick = viewModel::toggleMute,
                    )
                    CallCircleControl(
                        icon = Icons.Rounded.VolumeUp,
                        label = if (state.audioState.isSpeakerOn) "扬声器" else "听筒",
                        active = state.audioState.isSpeakerOn,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                !hasBluetoothConnectPermission &&
                                state.audioState.isSpeakerOn &&
                                hasConnectedBluetoothAudioDevice()
                            ) {
                                bluetoothConnectLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                            }
                            viewModel.toggleSpeaker()
                        },
                    )
                    CallCircleControl(
                        icon = if (state.isCameraEnabled) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                        label = if (state.isCameraEnabled) "画面开" else "摄像头",
                        active = state.isCameraEnabled,
                        onClick = {
                            if (state.isCameraEnabled) {
                                viewModel.setCameraEnabled(false)
                            } else {
                                val hasCam = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasCam) {
                                    viewModel.setCameraEnabled(true)
                                } else {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                        },
                    )
                    if (state.isCameraEnabled) {
                        CallCircleControl(
                            icon = Icons.Rounded.Cameraswitch,
                            label = if (state.useFrontCamera) "切后置" else "切前置",
                            active = true,
                            onClick = viewModel::flipCamera,
                        )
                    }
                    CallCircleControl(
                        icon = Icons.Rounded.CallEnd,
                        label = "挂断",
                        active = true,
                        containerColor = colors.coralAlert,
                        contentColor = colors.accentOnPrimary,
                        onClick = { viewModel.hangUp(onNavigateBack) },
                    )
                }
            }
        }

        // Floating CameraX self-preview with Camera Pro Controls (Pinch Zoom, Torch / Screen-Flash, Exposure)
        if (state.isCameraEnabled) {
            CallCameraSelfPreviewCard(
                useFrontCamera = state.useFrontCamera,
                rearTorchOn = state.isRearTorchOn,
                frontScreenFlashOn = state.isFrontScreenFlashOn,
                zoomRatio = state.zoomRatio,
                onZoomRatioChanged = viewModel::updateZoomRatio,
                onToggleTorch = viewModel::toggleRearTorch,
                onToggleScreenFlash = viewModel::toggleFrontScreenFlash,
                onFrame = viewModel::onCameraFrame,
                onFailure = viewModel::onCameraFailed,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(top = 104.dp, end = 14.dp),
            )
        }
    }

    if (showTranscriptDrawer) {
        CallTranscriptHistorySheet(
            roleName = state.roleName,
            entries = state.audioState.transcriptHistory,
            onSendWhisper = viewModel::sendWhisper,
            onDismiss = { showTranscriptDrawer = false },
        )
    }

    if (showLanguageSheet) {
        CallTtsLanguageSheet(
            selected = state.audioState.callTtsLanguage,
            pluginLanguageCode = state.audioState.pluginTtsLanguage,
            effectiveLanguageCode = state.audioState.effectiveTtsLanguage,
            onSelect = { language ->
                viewModel.setCallTtsLanguage(language)
                showLanguageSheet = false
            },
            onDismiss = { showLanguageSheet = false },
        )
    }
}

@Composable
private fun CallTtsLanguageSheet(
    selected: CallTtsLanguage,
    pluginLanguageCode: String,
    effectiveLanguageCode: String,
    onSelect: (CallTtsLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pluginDisplay = CallTtsLanguage.displayNameForCode(
        pluginLanguageCode.ifBlank { effectiveLanguageCode },
    )

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "通话播报语种",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (pluginDisplay.isNotBlank()) {
                            "默认跟随陪伴插件 TTS 语种（当前：$pluginDisplay），切换后即时生效"
                        } else {
                            "默认跟随桌面端陪伴插件 TTS 语种，切换后即时生效"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            CallTtsLanguage.entries.forEach { option ->
                val isSelected = option == selected
                val subtitle = if (option == CallTtsLanguage.FOLLOW_PLUGIN && pluginDisplay.isNotBlank()) {
                    "当前与陪伴插件同步：$pluginDisplay"
                } else {
                    option.subtitle
                }
                Surface(
                    onClick = { onSelect(option) },
                    shape = MaterialTheme.shapes.medium,
                    color = if (isSelected) colors.accentSoft else colors.surfaceElevated,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) colors.accentPrimary else colors.hairlineRim,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                                )
                                if (option == CallTtsLanguage.FOLLOW_PLUGIN) {
                                    Surface(
                                        shape = CircleShape,
                                        color = colors.warmLampSoft,
                                        border = BorderStroke(1.dp, colors.warmLampBorder),
                                    ) {
                                        Text(
                                            text = "默认",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.warmLamp,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选中",
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun CallTranscriptHistorySheet(
    roleName: String,
    entries: List<CallTranscriptEntry>,
    onSendWhisper: (String, () -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            listState.animateScrollToItem(entries.lastIndex)
        }
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "本次通话聊天记录",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "实时记录与${roleName}的每一句对话，可随时补发文字",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "返回通话", tint = colors.textSecondary)
                }
            }

            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂时还没有通话记录，开口说句话试试吧。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (entry.fromCompanion) Arrangement.Start else Arrangement.End,
                        ) {
                            Column(
                                horizontalAlignment = if (entry.fromCompanion) Alignment.Start else Alignment.End,
                                modifier = Modifier.fillMaxWidth(0.84f),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(if (entry.fromCompanion) colors.surfaceElevated else colors.accentSoft)
                                        .border(
                                            1.dp,
                                            if (entry.fromCompanion) colors.hairlineRim else colors.accentBorder,
                                            MaterialTheme.shapes.medium,
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = if (entry.fromCompanion) "$roleName：${entry.text}" else "${entry.speakerLabel.ifBlank { "房间成员" }}：${entry.text}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textPrimary,
                                    )
                                }
                                Text(
                                    text = timeFmt.format(Date(entry.timestampMs)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textTertiary,
                                    modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("发一条文字给${roleName}…") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        val clean = input.trim()
                        if (clean.isNotBlank()) {
                            onSendWhisper(clean) { if (input.trim() == clean) input = "" }
                        }
                    },
                    enabled = input.isNotBlank(),
                ) {
                    Icon(Icons.Rounded.Send, contentDescription = "发送", tint = colors.accentPrimary)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun CallVoiceHaloCanvas(
    audioLevelsFlow: StateFlow<CallAudioLevels>,
    breathState: androidx.compose.runtime.State<Float>,
    companionSpeaking: Boolean,
    userSpeaking: Boolean,
    warmLampColor: Color,
    accentPrimaryColor: Color,
    modifier: Modifier = Modifier,
) {
    // Collect high-frequency 25 Hz audio levels inside an isolated leaf composable and read
    // `.value` strictly inside Canvas draw phase -> zero recompositions of CallScreen!
    val levelsState = audioLevelsFlow.collectAsStateWithLifecycle()
    val compHaloColor = warmLampColor.copy(alpha = if (companionSpeaking) 0.42f else 0.16f)
    val userHaloColor = accentPrimaryColor.copy(alpha = if (userSpeaking) 0.48f else 0.2f)
    Canvas(modifier = modifier) {
        val levels = levelsState.value
        val inputLevel = levels.inputLevel.coerceIn(0f, 1f)
        val outputLevel = levels.outputLevel.coerceIn(0f, 1f)
        val breath = breathState.value
        val userRing = (inputLevel * 26f) + breath * 9f
        val compRing = (outputLevel * 32f) + (1f - breath) * 11f
        val center = this.center
        val baseR = 58.dp.toPx()
        drawCircle(
            color = compHaloColor,
            radius = baseR + compRing.dp.toPx() * 0.65f,
            center = center,
            style = Stroke(width = 3.dp.toPx()),
        )
        drawCircle(
            color = userHaloColor,
            radius = baseR + userRing.dp.toPx() * 0.45f,
            center = center,
            style = Stroke(width = 2.5.dp.toPx()),
        )
    }
}

@Composable
private fun CallDspChip(
    label: String,
    active: Boolean,
) {
    val colors = BotanicalTheme.colors
    Surface(
        shape = CircleShape,
        color = if (active) colors.accentSoft else colors.surfaceElevated,
        border = BorderStroke(
            1.dp,
            if (active) colors.accentPrimary.copy(alpha = 0.4f) else colors.hairlineRim,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = if (active) colors.accentPrimary else colors.textTertiary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) colors.accentPrimary else colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun CallCircleControl(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    containerColor: Color? = null,
    contentColor: Color? = null,
) {
    val colors = BotanicalTheme.colors
    val bg = containerColor ?: if (active) colors.surfaceElevated else colors.surface
    val fg = contentColor ?: if (active) colors.accentPrimary else colors.textSecondary

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = bg,
            border = BorderStroke(1.dp, colors.hairlineRim),
            modifier = Modifier.size(54.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = fg,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = colors.textSecondary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun CallCameraSelfPreviewCard(
    useFrontCamera: Boolean,
    rearTorchOn: Boolean,
    frontScreenFlashOn: Boolean,
    zoomRatio: Float,
    onZoomRatioChanged: (Float) -> Unit,
    onToggleTorch: () -> Unit,
    onToggleScreenFlash: () -> Unit,
    onFrame: (ByteArray, Boolean) -> Unit,
    onFailure: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val executor = remember { Executors.newSingleThreadExecutor() }

    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var showExposureSlider by remember { mutableStateOf(false) }
    var exposureRangeMin by remember { mutableIntStateOf(0) }
    var exposureRangeMax by remember { mutableIntStateOf(0) }
    var exposureValue by remember { mutableFloatStateOf(0f) }

    // Apply rear torch state cleanly whenever toggled
    LaunchedEffect(boundCamera, rearTorchOn, useFrontCamera) {
        val cam = boundCamera ?: return@LaunchedEffect
        if (!useFrontCamera && cam.cameraInfo.hasFlashUnit()) {
            runCatching { cam.cameraControl.enableTorch(rearTorchOn) }
        } else {
            runCatching { cam.cameraControl.enableTorch(false) }
        }
    }

    // Apply zoom ratio cleanly
    LaunchedEffect(boundCamera, zoomRatio) {
        val cam = boundCamera ?: return@LaunchedEffect
        val zoomState = cam.cameraInfo.zoomState.value
        val minZoom = zoomState?.minZoomRatio ?: 1.0f
        val maxZoom = zoomState?.maxZoomRatio ?: 4.0f
        runCatching { cam.cameraControl.setZoomRatio(zoomRatio.coerceIn(minZoom, maxZoom)) }
    }

    DisposableEffect(lifecycleOwner, useFrontCamera) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        var cameraProviderRef: ProcessCameraProvider? = null
        var ownedPreview: Preview? = null
        var ownedAnalysis: ImageAnalysis? = null
        var isDisposed = false
        var lastPeriodicSentMs = 0L
        var lastCachedAtMs = 0L

        val runnable = Runnable {
            runCatching {
                val provider = cameraProviderFuture.get()
                if (isDisposed) return@runCatching
                cameraProviderRef = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                ownedPreview = preview
                ownedAnalysis = analysis
                analysis.setAnalyzer(executor) { image ->
                    try {
                        val now = android.os.SystemClock.elapsedRealtime()
                        val periodic = now - lastPeriodicSentMs >= CALL_FRAME_INTERVAL_MS
                        if (periodic || now - lastCachedAtMs >= FRAME_CACHE_INTERVAL_MS) {
                            val jpeg = encodeRotatedJpegMax720(image) ?: return@setAnalyzer
                            lastCachedAtMs = now
                            if (periodic) lastPeriodicSentMs = now
                            mainExecutor.execute {
                                if (!isDisposed && boundCamera != null) onFrame(jpeg, periodic)
                            }
                        }
                    } finally {
                        image.close()
                    }
                }

                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                boundCamera = camera
                hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                val expState = camera.cameraInfo.exposureState
                if (expState.isExposureCompensationSupported) {
                    exposureRangeMin = expState.exposureCompensationRange.lower
                    exposureRangeMax = expState.exposureCompensationRange.upper
                    exposureValue = expState.exposureCompensationIndex.toFloat()
                } else {
                    exposureRangeMin = 0
                    exposureRangeMax = 0
                    exposureValue = 0f
                }
            }.onFailure {
                if (!isDisposed) onFailure()
            }
        }
        cameraProviderFuture.addListener(runnable, mainExecutor)

        onDispose {
            isDisposed = true
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            boundCamera = null
            ownedAnalysis?.clearAnalyzer()
            runCatching {
                cameraProviderRef?.unbind(*listOfNotNull(ownedPreview, ownedAnalysis).toTypedArray())
            }
            cameraProviderRef = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            executor.shutdown()
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 122.dp, height = 172.dp)
                .clip(MaterialTheme.shapes.medium)
                .border(1.5.dp, colors.accentPrimary, MaterialTheme.shapes.medium)
                .pointerInput(boundCamera, zoomRatio) {
                    detectTransformGestures { _, _, zoomChange, _ ->
                        if (zoomChange != 1f) {
                            val maxZ = boundCamera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 5.0f
                            val next = (zoomRatio * zoomChange).coerceIn(1.0f, maxZ)
                            onZoomRatioChanged(next)
                        }
                    }
                },
        ) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize(),
            )

            // Zoom ratio badge (1.0x)
            Surface(
                shape = CircleShape,
                color = Color(0x99000000),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "%.1f×", zoomRatio),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            // Camera Pro Controls bar (Flash / Screen-Flash + Exposure)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0x88000000))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!useFrontCamera && hasFlashUnit) {
                    IconButton(
                        onClick = onToggleTorch,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = if (rearTorchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                            contentDescription = "后置补光灯",
                            tint = if (rearTorchOn) Color(0xFFFFD54F) else Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else if (useFrontCamera) {
                    IconButton(
                        onClick = onToggleScreenFlash,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WbIncandescent,
                            contentDescription = "前置柔光补光",
                            tint = if (frontScreenFlashOn) Color(0xFFFFE082) else Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                if (exposureRangeMax > exposureRangeMin) {
                    IconButton(
                        onClick = { showExposureSlider = !showExposureSlider },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Exposure,
                            contentDescription = "曝光调节",
                            tint = if (showExposureSlider) colors.accentPrimary else Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = showExposureSlider && exposureRangeMax > exposureRangeMin) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colors.frostedCardStrong,
                border = BorderStroke(1.dp, colors.hairlineRim),
                modifier = Modifier.width(156.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "画面亮度 (${exposureValue.roundToInt()})",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    Slider(
                        value = exposureValue,
                        onValueChange = { nextVal ->
                            exposureValue = nextVal
                            runCatching {
                                boundCamera?.cameraControl?.setExposureCompensationIndex(nextVal.roundToInt())
                            }
                        },
                        valueRange = exposureRangeMin.toFloat()..exposureRangeMax.toFloat(),
                    )
                }
            }
        }
    }
}

/**
 * Converts CameraX YUV_420_888 [ImageProxy] to a properly oriented, max-720px long-edge
 * JPEG (quality 72) suitable for `call_frame` and `audio_utterance.frame`.
 */
private fun encodeRotatedJpegMax720(image: ImageProxy): ByteArray? = runCatching {
    val yBuffer = image.planes[0].buffer
    val uBuffer = image.planes[1].buffer
    val vBuffer = image.planes[2].buffer
    val ySize = yBuffer.remaining()
    val uSize = uBuffer.remaining()
    val vSize = vBuffer.remaining()
    val nv21 = ByteArray(ySize + uSize + vSize)
    yBuffer.get(nv21, 0, ySize)
    vBuffer.get(nv21, ySize, vSize)
    uBuffer.get(nv21, ySize + vSize, uSize)

    val rawStream = ByteArrayOutputStream()
    YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        .compressToJpeg(Rect(0, 0, image.width, image.height), 85, rawStream)
    val rawBytes = rawStream.toByteArray()
    val rawBmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@runCatching null

    val rotation = image.imageInfo.rotationDegrees
    val maxDim = max(rawBmp.width, rawBmp.height)
    val scale = if (maxDim > MAX_CALL_FRAME_EDGE_PX) {
        MAX_CALL_FRAME_EDGE_PX.toFloat() / maxDim.toFloat()
    } else {
        1f
    }

    val finalBmp = if (rotation != 0 || scale < 1f) {
        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        val transformed = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true)
        if (transformed !== rawBmp) rawBmp.recycle()
        transformed
    } else {
        rawBmp
    }

    val out = ByteArrayOutputStream()
    finalBmp.compress(Bitmap.CompressFormat.JPEG, CALL_FRAME_JPEG_QUALITY, out)
    finalBmp.recycle()
    out.toByteArray()
}.getOrNull()

private const val CALL_FRAME_INTERVAL_MS = 5_000L
private const val FRAME_CACHE_INTERVAL_MS = 2_000L
private const val MAX_CALL_FRAME_EDGE_PX = 720
private const val CALL_FRAME_JPEG_QUALITY = 72
