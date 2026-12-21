package com.companion.space.feature.notebook

import android.Manifest
import com.companion.space.core.model.NoteSyncStatus
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.companion.space.core.model.DiaryEntry
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun NoteEditorScreen(
    noteId: Long,
    onNavigateBack: () -> Unit,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    viewModel: NoteEditorViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val compactActions = config.screenWidthDp / density.fontScale < 390
    val shortViewport = config.screenHeightDp / density.fontScale < 460
    val focusWriting = shortViewport && WindowInsets.ime.getBottom(density) > 0
    val wordCount = remember(state.title, state.content) { state.wordCount }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val voiceController = remember(context) { NoteVoiceMemoController(context.applicationContext) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var isPlayingAudio by remember { mutableStateOf(false) }
    var showAddTagDialog by remember { mutableStateOf(false) }
    var newTagInput by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val savedPath = NotebookMediaStorage.copyPickedPhotoToLocal(context, uri)
                if (!savedPath.isNullOrBlank()) {
                    viewModel.attachImage(savedPath)
                }
            }
        }
    }

    fun startVoiceRecording() {
        val file = voiceController.startRecording()
        if (file != null) {
            isRecording = true
            recordingSeconds = 0
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startVoiceRecording()
        }
    }

    LaunchedEffect(noteId) {
        viewModel.loadNote(noteId)
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            while (isRecording) {
                delay(1_000L)
                recordingSeconds++
            }
        }
    }

    // Immediate draft flush on ON_PAUSE + release voice resources cleanly on dispose
    DisposableEffect(lifecycleOwner, voiceController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                if (isRecording) {
                    val savedAudio = voiceController.stopRecording(deletePartial = false)
                    isRecording = false
                    if (!savedAudio.isNullOrBlank()) viewModel.attachAudio(savedAudio)
                }
                viewModel.flushDraftNow(markAsFinal = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            voiceController.release()
        }
    }

    fun handleBack() {
        if (isRecording) {
            val savedAudio = voiceController.stopRecording(deletePartial = false)
            isRecording = false
            if (!savedAudio.isNullOrBlank()) viewModel.attachAudio(savedAudio)
        }
        voiceController.stopPlayback()
        isPlayingAudio = false
        if (state.noteId > 0L && !state.hasMeaningfulContent) {
            showDeleteConfirm = true
        } else {
            viewModel.saveAndLeave(onNavigateBack)
        }
    }

    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        state = backVisualState,
        onBack = ::handleBack,
    )

    // Resolve photo file strictly on Dispatchers.IO so composition never performs main-thread disk I/O
    val photoFile by produceState<File?>(initialValue = null, key1 = state.imageUri) {
        val path = state.imageUri.trim().removePrefix("file://")
        value = if (path.isBlank()) {
            null
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                File(path).takeIf { it.exists() && it.length() > 0L }
            }
        }
    }
    val dateFmt = remember { SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.SIMPLIFIED_CHINESE) }

    val sharedRootModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null && noteId > 0L) {
        with(sharedTransitionScope) {
            Modifier.sharedBounds(
                sharedContentState = rememberSharedContentState(noteCardSharedKey(noteId)),
                animatedVisibilityScope = animatedVisibilityScope,
            )
        }
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(sharedRootModifier)
            .predictiveBackGraphics(backTransform)
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.background, colors.backgroundAccent),
                ),
            )
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // While the IME covers a short landscape window, let the text field use the full height.
        if (!focusWriting || !state.isLoaded) Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = ::handleBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "保存并返回",
                    tint = colors.textPrimary,
                )
            }
            if (compactActions) {
                Spacer(Modifier.weight(1f))
            } else {
                Text(
                    modifier = Modifier.weight(1f),
                    text = state.saveStatusText,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = viewModel::togglePin) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = if (state.isPinned) "取消置顶" else "置顶",
                    tint = if (state.isPinned) colors.accentPrimary else colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (state.noteId > 0L) {
                IconButton(onClick = { showDeleteConfirm = true }) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "删除手记",
                        tint = colors.textTertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Button(
                onClick = viewModel::shareToCompanion,
                enabled = !isRecording && !state.isSharing && state.hasMeaningfulContent,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                if (state.isSharing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = colors.accentOnPrimary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = when {
                            state.syncStatus == NoteSyncStatus.PENDING_SYNC && compactActions -> "核对"
                            state.syncStatus == NoteSyncStatus.PENDING_SYNC -> "核对送达"
                            compactActions -> "分享"
                            else -> "分享给伙伴"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // Scrollable Warm-Paper Writing Canvas
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) canvas@{
            if (compactActions) {
                Text(
                    text = state.saveStatusText,
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (state.syncStatus == NoteSyncStatus.PENDING_SYNC) {
                TextButton(onClick = viewModel::stopRetrying, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("停止重试，保留本机手记")
                }
            }
            state.feedbackMessage?.let { msg ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    shape = MaterialTheme.shapes.small,
                    color = colors.accentSoft,
                    border = BorderStroke(1.dp, colors.accentBorder),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = viewModel::clearFeedback,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("知道了", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (!state.isLoaded) {
                if (state.feedbackMessage == null) {
                    Text("正在打开手记…", modifier = Modifier.padding(20.dp), color = colors.textSecondary)
                } else {
                    TextButton(onClick = { viewModel.loadNote(noteId) }) { Text("重新读取") }
                }
                return@canvas
            }

            // Date + Weather + City + Tags Meta Row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${state.moodEmoji} ${dateFmt.format(Date(state.createdAtMs))}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(top = 3.dp),
                )
                if (state.weatherLabel.isNotBlank()) {
                    RemovableMetaChip(
                        icon = Icons.Rounded.WbSunny,
                        label = state.weatherLabel,
                        onRemove = viewModel::clearWeatherLabel,
                    )
                }
                if (state.locationLabel.isNotBlank()) {
                    RemovableMetaChip(
                        icon = Icons.Rounded.LocationOn,
                        label = state.locationLabel,
                        onRemove = viewModel::clearLocationLabel,
                    )
                }
                state.tags.forEach { tag ->
                    RemovableMetaChip(
                        icon = Icons.Rounded.Tag,
                        label = tag,
                        onRemove = { viewModel.removeTag(tag) },
                    )
                }
            }

            if (state.locationLabel.isNotBlank() && state.preview != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "本次分享附带当前位置 · " + state.preview?.label.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    com.companion.space.ui.components.CompanionSwitch(
                        checked = state.shareLocation,
                        onCheckedChange = viewModel::selectLocation,
                    )
                }
            }

            // Borderless Editorial Title
            Box(modifier = Modifier.fillMaxWidth()) {
                if (state.title.isEmpty()) {
                    Text(
                        text = "给这篇手记起个标题…",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textTertiary,
                    )
                }
                BasicTextField(
                    value = state.title,
                    onValueChange = viewModel::updateTitle,
                    textStyle = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    ),
                    cursorBrush = SolidColor(colors.accentPrimary),
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            HorizontalDivider(color = colors.hairlineRim.copy(alpha = 0.6f), thickness = 0.75.dp)

            // Unlimited Multi-Paragraph Body
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 200.dp),
            ) {
                if (state.content.isEmpty()) {
                    Text(
                        text = "写下此刻的心情、路过的光影，或想和${state.roleName}分享的小事…",
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                        color = colors.textTertiary,
                    )
                }
                BasicTextField(
                    value = state.content,
                    onValueChange = viewModel::updateContent,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        lineHeight = 26.sp,
                        color = colors.textPrimary,
                    ),
                    cursorBrush = SolidColor(colors.accentPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 200.dp),
                )
            }

            // Attached Local Photo Preview (Coil async decoding + optional sharedElement transition)
            val resolvedPhotoFile = photoFile
            if (resolvedPhotoFile != null) {
                val photoRequest = remember(resolvedPhotoFile.absolutePath) {
                    ImageRequest.Builder(context)
                        .data(resolvedPhotoFile)
                        .crossfade(true)
                        .build()
                }
                val photoModifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (sharedTransitionScope != null && animatedVisibilityScope != null && noteId > 0L) {
                            with(sharedTransitionScope) {
                                Modifier.sharedElement(
                                    state = rememberSharedContentState(notePhotoSharedKey(noteId)),
                                    animatedVisibilityScope = animatedVisibilityScope,
                                )
                            }
                        } else {
                            Modifier
                        },
                    )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium),
                ) {
                    AsyncImage(
                        model = photoRequest,
                        contentDescription = "附带照片",
                        contentScale = ContentScale.Crop,
                        modifier = photoModifier,
                    )
                    Surface(
                        onClick = viewModel::removeImage,
                        shape = CircleShape,
                        color = colors.background.copy(alpha = 0.85f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(30.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "移除照片",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // Voice Memo Recording / Playback Bar
            if (isRecording || state.audioUri.isNotBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (isRecording) colors.coralAlertSoft else colors.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (isRecording) colors.coralAlertBorder else colors.hairlineRim,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (isRecording) {
                            Icon(Icons.Rounded.Mic, contentDescription = null, tint = colors.coralAlert)
                            Text(
                                text = "正在录制语音备忘 · ${recordingSeconds}s",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    val saved = voiceController.stopRecording(deletePartial = false)
                                    isRecording = false
                                    if (!saved.isNullOrBlank()) viewModel.attachAudio(saved)
                                },
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, tint = colors.coralAlert)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("完成", color = colors.coralAlert)
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    if (isPlayingAudio) {
                                        voiceController.stopPlayback()
                                        isPlayingAudio = false
                                    } else {
                                        isPlayingAudio = voiceController.startPlayback(state.audioUri) {
                                            isPlayingAudio = false
                                        }
                                    }
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    imageVector = if (isPlayingAudio) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlayingAudio) "暂停语音" else "播放语音",
                                    tint = colors.accentPrimary,
                                )
                            }
                            Text(
                                text = if (isPlayingAudio) "正在播放语音备忘…" else "已附带语音备忘 (.m4a)",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    voiceController.stopPlayback()
                                    isPlayingAudio = false
                                    viewModel.removeAudio()
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "移除语音",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        if (!state.isLoaded || (focusWriting && !isRecording)) return@Column
        HorizontalDivider(color = colors.hairlineRim, thickness = 0.75.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.frostedCardStrong)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!focusWriting) Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DiaryEntry.MOOD_EMOJIS.forEach { emoji ->
                    val selected = state.moodEmoji == emoji
                    Surface(
                        onClick = { viewModel.selectMood(emoji) },
                        shape = MaterialTheme.shapes.extraSmall,
                        color = if (selected) colors.accentSoft else colors.surfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.accentPrimary else colors.hairlineRim,
                        ),
                    ) {
                        Text(
                            text = emoji,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = "插入照片",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            if (isRecording) {
                                val saved = voiceController.stopRecording(deletePartial = false)
                                isRecording = false
                                if (!saved.isNullOrBlank()) viewModel.attachAudio(saved)
                            } else {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    startVoiceRecording()
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (isRecording) "停止录音" else "录制语音备忘",
                            tint = if (isRecording) colors.coralAlert else colors.accentPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            newTagInput = ""
                            showAddTagDialog = true
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tag,
                            contentDescription = "添加标签",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Text(
                    text = "$wordCount 字",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
            }
        }
    }

    if (showAddTagDialog) {
        AlertDialog(
            onDismissRequest = { showAddTagDialog = false },
            title = { Text("添加手记标签") },
            text = {
                OutlinedTextField(
                    value = newTagInput,
                    onValueChange = { newTagInput = it.take(16) },
                    placeholder = { Text("例如：日常、散步、心情") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.addTag(newTagInput)
                        showAddTagDialog = false
                    },
                ) {
                    Text("添加")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTagDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除这篇手记？") },
            text = { Text("删除后本机副本及附带媒体将被移除，无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.deleteCurrentNote(onDeleted = onNavigateBack)
                    },
                ) {
                    Text("确认删除", color = colors.coralAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("保留")
                }
            },
        )
    }
}

@Composable
private fun RemovableMetaChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onRemove: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Surface(
        shape = CircleShape,
        color = colors.surfaceElevated,
        border = BorderStroke(0.75.dp, colors.hairlineRim),
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(13.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "移除",
                tint = colors.textTertiary,
                modifier = Modifier
                    .size(13.dp)
                    .clickable(onClick = onRemove),
            )
        }
    }
}
