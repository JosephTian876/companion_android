package com.companion.space.feature.together

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.companion.space.core.audio.TogetherMediaSessionBridge
import com.companion.space.core.audio.WatchMediaSourceHelper
import com.companion.space.ui.components.CompanionSwitch
import com.companion.space.core.model.WatchMediaOffer
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay
import androidx.compose.foundation.shape.CircleShape

@OptIn(UnstableApi::class)
@Composable
fun WatchTogetherScreen(
    roomUrl: String? = null,
    initialMediaUrl: String? = null,
    onEnterPip: () -> Unit,
    onNavigateBack: () -> Unit,
    viewModel: WatchTogetherViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var commentsExpanded by remember { mutableStateOf(true) }
    var commentInput by remember { mutableStateOf("") }
    var showUrlDialog by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var hasExited by remember { mutableStateOf(false) }

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }
    var boundMedia by remember(exoPlayer) { mutableStateOf("") }
    var visible by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    fun savePlayerPosition(playing: Boolean = exoPlayer.playWhenReady) {
        if (boundMedia.isBlank()) return
        viewModel.reportPlaybackState(
            isPlaying = playing,
            positionMs = exoPlayer.currentPosition,
            durationMs = exoPlayer.duration.coerceAtLeast(0L),
            playbackRate = exoPlayer.playbackParameters.speed,
            mediaUrl = boundMedia,
            localOnly = true,
        )
    }

    fun performExit() {
        if (hasExited) return
        hasExited = true
        savePlayerPosition(playing = false)
        viewModel.leaveWatch()
        onNavigateBack()
    }

    // Predictive back exits fullscreen first, otherwise leaves Watch Together with smooth peel animation
    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        enabled = !hasExited,
        state = backVisualState,
    ) {
        if (isFullscreen) {
            isFullscreen = false
        } else {
            performExit()
        }
    }

    // Apply landscape orientation & immersive bars when fullscreen toggled, always restoring on dispose
    DisposableEffect(isFullscreen, activity) {
        if (activity != null) {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            if (isFullscreen) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (activity != null) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                runCatching {
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    LaunchedEffect(roomUrl, initialMediaUrl) {
        viewModel.initialize(roomUrl = roomUrl, initialMediaUrl = initialMediaUrl)
    }

    // Bind media URL (with Bilibili DASH MergingMediaSource when audioUrl is present!)
    LaunchedEffect(state.mediaUrl, state.audioUrl) {
        if (state.mediaUrl.isNotBlank()) {
            val mediaSource = WatchMediaSourceHelper.buildMediaSource(
                context = context,
                videoUrl = state.mediaUrl,
                audioUrl = state.audioUrl.takeIf { it.isNotBlank() },
                source = state.mediaSource,
            )
            boundMedia = ""
            exoPlayer.setMediaSource(mediaSource)
            exoPlayer.prepare()
            if (state.initialSeekPositionMs > 0L) {
                exoPlayer.seekTo(state.initialSeekPositionMs)
            }
            boundMedia = state.mediaUrl
            exoPlayer.playWhenReady = visible && state.playOnOpen
            viewModel.reportPlaybackState(
                isPlaying = exoPlayer.isPlaying,
                mediaUrl = boundMedia,
                positionMs = state.initialSeekPositionMs,
                durationMs = exoPlayer.duration.coerceAtLeast(0L),
                playbackRate = exoPlayer.playbackParameters.speed,
                event = "loaded",
            )
        }
    }

    // Strictly honor watchTogetherAutoDuckAudio (default OFF -> keep full 1.0f volume!)
    LaunchedEffect(state.autoDuckAudioEnabled, state.currentDuckVolume) {
        exoPlayer.volume = if (state.autoDuckAudioEnabled) {
            state.currentDuckVolume.coerceIn(0.05f, 1.0f)
        } else {
            1.0f
        }
    }

    // Apply incoming remote sync events
    LaunchedEffect(state.isResolvingMedia) {
        if (state.isResolvingMedia) {
            savePlayerPosition()
            exoPlayer.pause()
        }
    }

    LaunchedEffect(state.latestSyncEvent) {
        val ev = state.latestSyncEvent ?: return@LaunchedEffect
        val allowSync = visible || state.isBackgroundListeningActive
        if (!allowSync || boundMedia.isBlank() || state.isResolvingMedia ||
            (ev.mediaUrl != null && ev.mediaUrl != boundMedia)
        ) return@LaunchedEffect
        ev.positionMs?.let { remotePos ->
            val diff = kotlin.math.abs(exoPlayer.currentPosition - remotePos)
            if (diff > 2500L) {
                exoPlayer.seekTo(remotePos)
            }
        }
        ev.isPlaying?.let { playing ->
            if (exoPlayer.playWhenReady != playing) {
                exoPlayer.playWhenReady = playing
            }
        }
    }

    // Periodic progress persistence & 15s room sync while playing
    LaunchedEffect(state.mediaUrl) {
        while (state.mediaUrl.isNotBlank()) {
            delay(15_000L)
            if (exoPlayer.isPlaying) {
                viewModel.reportPlaybackState(
                    isPlaying = true,
                    positionMs = exoPlayer.currentPosition,
                    durationMs = exoPlayer.duration.coerceAtLeast(0L),
                    playbackRate = exoPlayer.playbackParameters.speed,
                    event = null,
                    mediaUrl = boundMedia,
                )
            }
        }
    }

    val latestBackgroundKeepAliveEnabled by rememberUpdatedState(state.backgroundKeepAliveEnabled)
    val latestBackgroundListeningActive by rememberUpdatedState(state.isBackgroundListeningActive)
    val latestMediaTitle by rememberUpdatedState(state.mediaTitle)
    val latestBoundMedia by rememberUpdatedState(boundMedia)

    LaunchedEffect(state.backgroundKeepAliveEnabled, state.mediaTitle, boundMedia, visible) {
        if (!visible) return@LaunchedEffect
        viewModel.syncBackgroundAudioService(
            isPlaying = exoPlayer.isPlaying || exoPlayer.playWhenReady,
            mediaTitle = state.mediaTitle,
            hasMedia = boundMedia.isNotBlank(),
            isAppInForeground = true,
        )
    }

    DisposableEffect(exoPlayer, viewModel) {
        var pausedByFocusLoss = false
        val callbacks = TogetherMediaSessionBridge.WatchAudioCallbacks(
            onTogglePause = {
                pausedByFocusLoss = false
                if (exoPlayer.isPlaying) {
                    exoPlayer.pause()
                } else if (latestBoundMedia.isNotBlank()) {
                    exoPlayer.play()
                }
            },
            onStopListening = {
                pausedByFocusLoss = false
                exoPlayer.pause()
                viewModel.stopBackgroundAudioService()
            },
            onAudioFocusChanged = { paused ->
                if (paused) {
                    if (exoPlayer.isPlaying) {
                        pausedByFocusLoss = true
                        exoPlayer.pause()
                    }
                } else if (pausedByFocusLoss) {
                    pausedByFocusLoss = false
                    if (latestBoundMedia.isNotBlank()) {
                        exoPlayer.play()
                    }
                }
            },
            onPauseForNoisy = {
                pausedByFocusLoss = false
                if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
                    exoPlayer.pause()
                }
            },
        )
        TogetherMediaSessionBridge.registerWatchAudio(callbacks)
        onDispose {
            TogetherMediaSessionBridge.unregisterWatchAudio(callbacks)
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    visible = true
                    viewModel.setVisible(true)
                    if (latestBoundMedia.isNotBlank() && (exoPlayer.isPlaying || exoPlayer.playWhenReady)) {
                        viewModel.syncBackgroundAudioService(
                            isPlaying = true,
                            mediaTitle = latestMediaTitle,
                            hasMedia = true,
                            isAppInForeground = true,
                        )
                    }
                }
                Lifecycle.Event.ON_STOP -> if (activity?.isInPictureInPictureMode != true) {
                    val hasMedia = latestBoundMedia.isNotBlank()
                    val wantsBackgroundPlay = latestBackgroundKeepAliveEnabled &&
                        hasMedia &&
                        exoPlayer.playWhenReady &&
                        (latestBackgroundListeningActive || viewModel.syncBackgroundAudioService(
                            isPlaying = true,
                            mediaTitle = latestMediaTitle,
                            hasMedia = true,
                            isAppInForeground = false,
                        ))
                    visible = false
                    viewModel.setVisible(false)
                    if (activity?.isChangingConfigurations != true) {
                        if (wantsBackgroundPlay) {
                            savePlayerPosition(playing = true)
                        } else {
                            savePlayerPosition(playing = false)
                            exoPlayer.pause()
                            viewModel.stopBackgroundAudioService()
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (visible && playWhenReady && latestBoundMedia.isNotBlank()) {
                    viewModel.syncBackgroundAudioService(
                        isPlaying = true,
                        mediaTitle = latestMediaTitle,
                        hasMedia = true,
                        isAppInForeground = true,
                    )
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                viewModel.syncBackgroundAudioService(
                    isPlaying = isPlaying,
                    mediaTitle = latestMediaTitle,
                    hasMedia = latestBoundMedia.isNotBlank(),
                    isAppInForeground = visible,
                )
                viewModel.reportPlaybackState(
                    isPlaying = isPlaying,
                    positionMs = exoPlayer.currentPosition,
                    durationMs = exoPlayer.duration.coerceAtLeast(0L),
                    playbackRate = exoPlayer.playbackParameters.speed,
                    mediaUrl = boundMedia,
                    event = if (isPlaying) "play" else "pause",
                )
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    viewModel.reportPlaybackState(
                        isPlaying = exoPlayer.isPlaying,
                        positionMs = newPosition.positionMs,
                        durationMs = exoPlayer.duration.coerceAtLeast(0L),
                        playbackRate = exoPlayer.playbackParameters.speed,
                        mediaUrl = boundMedia,
                        event = "seeked",
                    )
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            if (!hasExited) savePlayerPosition()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val title = uri.lastPathSegment?.substringAfterLast('/') ?: "本地影片"
            viewModel.selectMedia(uri.toString(), title)
        }
    }

    if (isFullscreen) {
        // Immersive full-bleed landscape video container
        Box(
            modifier = Modifier
                .predictiveBackGraphics(backTransform)
                .fillMaxSize()
                .background(Color.Black),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                    }
                },
                update = { playerView ->
                    if (playerView.player !== exoPlayer) {
                        playerView.player = exoPlayer
                    }
                },
            )
            Surface(
                onClick = { isFullscreen = false },
                shape = CircleShape,
                color = Color(0x99000000),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .displayCutoutPadding()
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FullscreenExit,
                        contentDescription = "退出全屏",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "退出全屏",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            )
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = ::performExit) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = state.mediaTitle.ifBlank { "和${state.roleName}一起看" },
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = when {
                            state.reconnectingInSeconds != null -> "重连中（${state.reconnectingInSeconds}s）"
                            state.isConnectedToRoom -> "房间已同步"
                            else -> "本地播放模式"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (state.reconnectingInSeconds != null) colors.coralAlert else colors.textSecondary,
                    )
                    if (state.qualityLabel.isNotBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Text(
                                text = state.qualityLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accentPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.mediaUrl.isNotBlank()) {
                    IconButton(onClick = { isFullscreen = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Fullscreen,
                            contentDescription = "全屏横屏播放",
                            tint = colors.textPrimary,
                        )
                    }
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

        // Reconnect banner if WS dropped
        AnimatedVisibility(visible = state.reconnectingInSeconds != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                shape = MaterialTheme.shapes.small,
                color = colors.coralAlertSoft,
                border = BorderStroke(1.dp, colors.coralAlertBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "同步连接中断 · ${state.reconnectingInSeconds ?: 0} 秒后自动恢复",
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

        // Video player container
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .aspectRatio(16f / 9f)
                .clip(MaterialTheme.shapes.large)
                .background(colors.surface)
                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.large),
            contentAlignment = Alignment.Center,
        ) {
            if (state.mediaUrl.isNotBlank() && !state.isResolvingMedia) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = true
                        }
                    },
                    update = { playerView ->
                        if (playerView.player !== exoPlayer) {
                            playerView.player = exoPlayer
                        }
                    },
                )
            } else if (state.isResolvingMedia) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(20.dp),
                ) {
                    CircularProgressIndicator(
                        color = colors.accentPrimary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        text = state.resolvingMessage ?: "正在解析视频流…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(20.dp),
                ) {
                    Text(
                        text = "选择本地影片，或贴入 B站 / 直链视频地址",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { videoPickerLauncher.launch(arrayOf("video/*")) }) {
                            Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("本地影片", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = { showUrlDialog = true }) {
                            Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("B站 / 链接", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        // Subtle Audio Ducking Banner ONLY when optional auto-ducking is explicitly enabled & active
        AnimatedVisibility(
            visible = state.autoDuckAudioEnabled && (state.isCompanionSpeaking || state.currentDuckVolume < 0.95f),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = MaterialTheme.shapes.medium,
                color = colors.warmLampSoft,
                border = BorderStroke(1.dp, colors.warmLamp.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeDown,
                        contentDescription = null,
                        tint = colors.warmLamp,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "${state.roleName}正在轻声点评 · 影片已柔和压低音量 (${(state.currentDuckVolume * 100).toInt()}%)",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                    )
                }
            }
        }

        // Optional audio ducking preference toggle (default OFF — full video volume preserved unless opted in)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            shape = MaterialTheme.shapes.small,
            color = colors.frostedCardStrong,
            border = BorderStroke(1.dp, colors.hairlineRim),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeDown,
                        contentDescription = null,
                        tint = if (state.autoDuckAudioEnabled) colors.accentPrimary else colors.textTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "点评时自动降低影片音量",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (state.autoDuckAudioEnabled) {
                                "${state.roleName}开口点评时影片柔和降音，说完恢复"
                            } else {
                                "默认关闭 · 保持影片原始音量"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                CompanionSwitch(
                    checked = state.autoDuckAudioEnabled,
                    onCheckedChange = viewModel::setAutoDuckAudioEnabled,
                )
            }
        }

        // Media source switcher row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { videoPickerLauncher.launch(arrayOf("video/*")) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("本地影片", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { showUrlDialog = true },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("B站 / 链接", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
            }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = { commentsExpanded = !commentsExpanded }) {
                Icon(
                    imageVector = if (commentsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(2.dp))
                Text(if (commentsExpanded) "收起" else "点评", maxLines = 1, softWrap = false)
            }
        }

        state.statusNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
            )
        }

        // Collapsible commentary bubbles
        AnimatedVisibility(
            visible = commentsExpanded,
            modifier = Modifier.weight(1f),
        ) {
            GlassCard(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                contentPadding = PaddingValues(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChatBubbleOutline,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "同屏点评",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (state.comments.isEmpty()) {
                    Text(
                        text = "随时在下方聊聊剧情，${state.roleName}会和你同步讨论当前画面。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                } else {
                    val commentListState = rememberLazyListState()
                    val latestBubble = state.comments.lastOrNull()
                    LaunchedEffect(latestBubble?.id) {
                        val lastIndex = state.comments.lastIndex
                        if (lastIndex >= 0) {
                            val lastVisible = commentListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: lastIndex
                            val nearBottom = lastIndex - lastVisible <= 3 || latestBubble?.fromCompanion == false
                            if (nearBottom) {
                                runCatching { commentListState.animateScrollToItem(lastIndex) }
                            }
                        }
                    }
                    LazyColumn(
                        state = commentListState,
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.comments, key = { it.id }) { bubble ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (bubble.fromCompanion) Arrangement.Start else Arrangement.End,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.small)
                                        .background(
                                            if (bubble.fromCompanion) colors.surfaceElevated else colors.accentSoft,
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = if (bubble.fromCompanion) "${state.roleName}：${bubble.text}" else bubble.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!commentsExpanded) {
            Spacer(modifier = Modifier.weight(1f))
        }

        // Bottom comment composer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = commentInput,
                onValueChange = { commentInput = it },
                placeholder = { Text("和${state.roleName}吐槽这一幕…") },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    val clean = commentInput.trim()
                    if (clean.isNotBlank()) {
                        viewModel.sendComment(clean) { if (commentInput.trim() == clean) commentInput = "" }
                    }
                },
                enabled = state.isConnectedToRoom && commentInput.isNotBlank(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Send,
                    contentDescription = "发送点评",
                    tint = colors.accentPrimary,
                )
            }
        }
    }

    if (showUrlDialog) {
        val offer by produceState<WatchMediaOffer?>(null, visible, state.isConnectedToRoom) {
            value = null
            if (!visible || !state.isConnectedToRoom) return@produceState
            val access = viewModel.requestMediaAccess() ?: return@produceState
            value = access
            delay(access.expiresInSeconds * 1_000L)
            value = null
        }
        WatchUrlInputDialog(
            offer = offer,
            onDismiss = { showUrlDialog = false },
            onConfirm = { url, title, selectedOffer ->
                showUrlDialog = false
                viewModel.selectMedia(url, title, selectedOffer)
            },
        )
    }
}

@Composable
private fun WatchUrlInputDialog(
    offer: WatchMediaOffer?,
    onDismiss: () -> Unit,
    onConfirm: (String, String, WatchMediaOffer?) -> Unit,
) {
    var urlInput by remember { mutableStateOf("") }
    var titleInput by remember { mutableStateOf("") }
    val link = remember(urlInput) { WatchMediaSourceHelper.networkLink(urlInput) }
    val isSiteLink = remember(link) { link != null && WatchMediaSourceHelper.isBilibiliUrl(link) }
    var useAccount by remember(offer, link) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加视频链接") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("视频链接") },
                    placeholder = { Text("B 站或视频直链") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isSiteLink) {
                    if (offer != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .toggleable(useAccount, role = Role.Switch) { useAccount = it },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("使用已授权账号", modifier = Modifier.weight(1f))
                            CompanionSwitch(checked = useAccount, onCheckedChange = null)
                        }
                    }
                    Text(
                        if (useAccount) "仅本次由小屋使用已授权账号解析，授权失效后改为访客。"
                        else "小屋将以访客身份解析这个链接。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        label = { Text("影片标题（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text("房间成员会看到影片标题和播放进度。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                onClick = { link?.let { onConfirm(it, titleInput.trim(), offer.takeIf { useAccount && isSiteLink }) } },
                enabled = link != null,
            ) { Text("开始播放") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
