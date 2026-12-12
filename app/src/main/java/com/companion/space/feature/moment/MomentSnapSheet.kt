package com.companion.space.feature.moment

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.CompanionSwitch
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun MomentSnapSheet(
    onDismiss: () -> Unit,
    effectiveMapEnabledOverride: Boolean? = null,
    viewModel: MomentViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val effectiveMapEnabled = effectiveMapEnabledOverride ?: state.effectiveMapEnabled
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var activeVoiceFile by remember { mutableStateOf<File?>(null) }
    var recordStartMs by remember { mutableLongStateOf(0L) }
    var permissionHint by remember { mutableStateOf<String?>(null) }
    val recordedVoicePathRef = androidx.compose.runtime.rememberUpdatedState(state.recordedVoicePath)
    val sentSuccessRef = androidx.compose.runtime.rememberUpdatedState(state.sentSuccess)

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.setPhotoUri(uri)
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            viewModel.setPhotoUri(uri)
        }
    }

    fun launchCameraCapture() {
        val cacheDir = File(context.cacheDir, "moments_cache").apply { mkdirs() }
        val file = File(cacheDir, "moment-${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        pendingCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            permissionHint = null
            launchCameraCapture()
        } else {
            permissionHint = "需要相机权限才能直接拍摄，你也可以从相册选择照片"
        }
    }

    fun startVoiceRecording() {
        if (state.isRecordingVoice) return
        scope.launch {
            val started = withContext(Dispatchers.IO) {
                runCatching {
                    val outFile = File(context.cacheDir, "voice-moment-${System.currentTimeMillis()}.m4a")
                    val mr = createMediaRecorder(context).apply {
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioEncodingBitRate(96_000)
                        setAudioSamplingRate(44_100)
                        setOutputFile(outFile.absolutePath)
                        prepare()
                        start()
                    }
                    Pair(mr, outFile)
                }.getOrNull()
            }
            if (started != null) {
                recorder = started.first
                activeVoiceFile = started.second
                recordStartMs = System.currentTimeMillis()
                viewModel.setVoiceRecordingState(isRecording = true, durationMs = 0L)
            } else {
                permissionHint = "无法启动录音，请确认麦克风未被占用"
            }
        }
    }

    fun stopVoiceRecording() {
        val mr = recorder ?: return
        val file = activeVoiceFile
        val elapsed = (System.currentTimeMillis() - recordStartMs).coerceAtLeast(300L)
        recorder = null
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { mr.stop() }
                runCatching { mr.release() }
            }
            if (file != null && file.exists() && file.length() > 0L) {
                viewModel.setRecordedVoice(file.absolutePath, elapsed)
            } else {
                viewModel.setVoiceRecordingState(isRecording = false, durationMs = 0L)
            }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            permissionHint = null
            startVoiceRecording()
        } else {
            permissionHint = "需要麦克风权限才能录制此刻语音"
        }
    }

    // Live timer while recording voice
    LaunchedEffect(state.isRecordingVoice) {
        while (state.isRecordingVoice) {
            val elapsed = System.currentTimeMillis() - recordStartMs
            viewModel.setVoiceRecordingState(isRecording = true, durationMs = elapsed)
            delay(150L)
        }
    }

    LaunchedEffect(state.sentSuccess) {
        if (state.sentSuccess) {
            delay(if (state.savedLocalFallback) 1300L else 850L)
            viewModel.resetSentFlag()
            onDismiss()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val pendingRecorder = recorder
            val pendingFile = activeVoiceFile
            val keepFilePath = if (sentSuccessRef.value) null else recordedVoicePathRef.value
            recorder = null
            activeVoiceFile = null
            if (pendingRecorder != null || pendingFile != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    if (pendingRecorder != null) {
                        runCatching { pendingRecorder.stop() }
                        runCatching { pendingRecorder.release() }
                    }
                    // Immediately remove cancelled/abandoned voice-moment-*.m4a temp recordings off UI thread
                    if (pendingFile != null &&
                        pendingFile.name.startsWith("voice-moment-") &&
                        pendingFile.absolutePath != keepFilePath
                    ) {
                        runCatching { pendingFile.delete() }
                    }
                }
            }
        }
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "分享此刻",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "让${state.roleName}感受你眼前的画面或声音",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = colors.textSecondary,
                    )
                }
            }

            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem(MomentCaptureMode.PHOTO, "照片瞬间", Icons.Rounded.CameraAlt),
                    SegmentedTabItem(MomentCaptureMode.VOICE, "语音留言", Icons.Rounded.Mic),
                ),
                selectedValue = state.mode,
                onSelect = viewModel::setMode,
            )

            if (state.mode == MomentCaptureMode.PHOTO) {
                if (state.selectedPhotoUri != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(MaterialTheme.shapes.large)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.large),
                    ) {
                        AsyncImage(
                            model = state.selectedPhotoUri,
                            contentDescription = "已选照片预览",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(210.dp),
                        )
                        IconButton(
                            onClick = { viewModel.setPhotoUri(null) },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .clip(CircleShape)
                                .background(colors.background.copy(alpha = 0.72f)),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "清除照片",
                                tint = colors.textPrimary,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                launchCameraCapture()
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("拍一张", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("选相册", maxLines = 1, softWrap = false)
                    }
                }
            } else {
                // Hold-to-record or tap-to-record voice card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.large)
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val secs = state.voiceDurationMs / 1000.0
                    Text(
                        text = when {
                            state.isRecordingVoice -> String.format(Locale.US, "正在录音 %.1fs · 松开或点击结束", secs)
                            !state.recordedVoicePath.isNullOrBlank() -> String.format(Locale.US, "已录制语音 %.1f 秒", secs)
                            else -> "按住下方麦克风说话，或轻触开始/停止录音"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.isRecordingVoice) colors.coralAlert else colors.textPrimary,
                    )

                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(
                                if (state.isRecordingVoice) colors.coralAlert else colors.accentPrimary,
                            )
                            .pointerInput(state.isRecordingVoice) {
                                detectTapGestures(
                                    onPress = {
                                        val hasAudio = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO,
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!hasAudio) {
                                            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        } else if (state.isRecordingVoice) {
                                            stopVoiceRecording()
                                        } else {
                                            val pressStartedAt = System.currentTimeMillis()
                                            startVoiceRecording()
                                            val released = tryAwaitRelease()
                                            if (released && (System.currentTimeMillis() - pressStartedAt) > 450L) {
                                                stopVoiceRecording()
                                            }
                                        }
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.isRecordingVoice) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (state.isRecordingVoice) "停止录音" else "按住录音",
                            tint = colors.accentOnPrimary,
                            modifier = Modifier.size(30.dp),
                        )
                    }

                    if (!state.recordedVoicePath.isNullOrBlank() && !state.isRecordingVoice) {
                        OutlinedButton(
                            onClick = {
                                val discardedPath = state.recordedVoicePath
                                viewModel.setRecordedVoice(null, 0L)
                                activeVoiceFile = null
                                if (!discardedPath.isNullOrBlank()) {
                                    scope.launch(Dispatchers.IO) {
                                        val f = File(discardedPath)
                                        if (f.name.startsWith("voice-moment-")) {
                                            runCatching { f.delete() }
                                        }
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("重录")
                        }
                    }
                }
            }

            OutlinedTextField(
                value = state.caption,
                onValueChange = viewModel::updateCaption,
                label = { Text("附上一句话（给${state.roleName}）") },
                placeholder = { Text("今天的风很舒服，想分享给你…") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            // Gentle Notebook preservation + optional location/weather tag + map pin ONLY when map enabled
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceElevated)
                    .border(BorderStroke(1.dp, colors.hairlineRim), MaterialTheme.shapes.medium)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoStories,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Column {
                            Text(
                                text = "同步留存到陪伴手记",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "把此刻的照片、语音与文字温柔收进「时光」",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    CompanionSwitch(
                        checked = state.saveToNotebook,
                        onCheckedChange = viewModel::setSaveToNotebook,
                    )
                }

                if (effectiveMapEnabled || state.locationPreview.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocationOn,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column {
                                Text(
                                    text = "附带当前位置与天气标签",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = listOf(
                                        state.locationPreview.ifBlank { "暂未定位" },
                                        state.weatherTag,
                                    ).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        CompanionSwitch(
                            checked = state.attachLocation,
                            onCheckedChange = viewModel::setAttachLocation,
                        )
                    }
                }

                if (effectiveMapEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = null,
                                tint = colors.warmLamp,
                                modifier = Modifier.size(18.dp),
                            )
                            Column {
                                Text(
                                    text = "留存在陪伴地图照片墙",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "在地图照片墙留下此刻足迹卡片",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        CompanionSwitch(
                            checked = state.pinToMap,
                            onCheckedChange = viewModel::setPinToMap,
                        )
                    }
                }
            }

            (permissionHint ?: state.statusMessage)?.let { msg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.sentSuccess) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = colors.success,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.sentSuccess) colors.success else colors.warmLamp,
                    )
                }
            }

            Button(
                onClick = { viewModel.sendMoment(effectiveMapEnabledOverride = effectiveMapEnabled) },
                enabled = !state.isSending && !state.isRecordingVoice,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
            ) {
                if (state.isSending) {
                    CircularProgressIndicator(
                        color = colors.accentOnPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("正在送达…")
                } else {
                    Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("发送给${state.roleName}", style = MaterialTheme.typography.titleSmall)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

private fun createMediaRecorder(context: Context): MediaRecorder =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        MediaRecorder(context)
    } else {
        @Suppress("DEPRECATION")
        MediaRecorder()
    }
