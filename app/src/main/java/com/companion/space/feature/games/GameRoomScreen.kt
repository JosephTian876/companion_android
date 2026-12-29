package com.companion.space.feature.games

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.model.HapticEmotion
import com.companion.space.ui.components.SafeWebView
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun GameRoomScreen(
    gameType: String,
    gameTitle: String,
    roomUrl: String,
    onExitRoom: () -> Unit,
    onOpenNoteEditor: ((Long) -> Unit)? = null,
    roomId: String = "",
    initialRoundNumber: Int = 1,
    viewModel: GamesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentMatch by viewModel.matchState.collectAsStateWithLifecycle()
    val activeRoomUrl = currentMatch.roomUrl.ifBlank { roomUrl }
    var activeGameType by rememberSaveable(gameType) { mutableStateOf(gameType) }
    var activeGameTitle by rememberSaveable(gameTitle) { mutableStateOf(gameTitle) }
    var webRefreshKey by remember { mutableIntStateOf(0) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var showForceRematchConfirm by remember { mutableStateOf(false) }
    var hasExited by remember { mutableStateOf(false) }
    val hasExitedAtomic = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var initialRoomBound by rememberSaveable(roomUrl, roomId, initialRoundNumber) { mutableStateOf(false) }
    val activeRoomId = remember(currentMatch.roomId, roomId, activeRoomUrl) {
        currentMatch.roomId.ifBlank { roomId }.ifBlank { GameRoomBridge.extractRoomId(activeRoomUrl) }
    }
    LaunchedEffect(roomUrl, roomId, initialRoundNumber, initialRoomBound) {
        if (initialRoomBound) return@LaunchedEffect
        val resolvedInitRoomId = roomId.ifBlank { GameRoomBridge.extractRoomId(roomUrl) }
        viewModel.initializeActiveRoomIfNeeded(
            url = roomUrl,
            roomId = resolvedInitRoomId,
            roundNumber = initialRoundNumber,
        )
        initialRoomBound = true
    }
    val finishedResult = currentMatch.result?.takeIf { it.roomId == activeRoomId }
    val savedJournalNoteId = currentMatch.noteId
    var roamingNotice by remember { mutableStateOf<String?>(null) }
    var chatPreviewBanner by remember { mutableStateOf<GameWebMessage.ChatPreview?>(null) }
    val teardownGuard = remember { GameRoomTeardownGuard() }
    var gameWebViewRef by remember { mutableStateOf<WebView?>(null) }

    // Immersive Fullscreen + Orientation Lock (Portrait / Landscape / Auto)
    var isImmersiveFullscreen by rememberSaveable { mutableStateOf(false) }
    var orientationMode by rememberSaveable { mutableStateOf(GameOrientationMode.AUTO) }
    val isWideBoardGame = remember(activeGameType) { GameRoomBridge.isWideBoardRecommended(activeGameType) }

    // AudioFocus + Manual Mute + Lifecycle Pause coordination
    var userMuted by rememberSaveable { mutableStateOf(false) }
    var audioFocusSuppressed by remember { mutableStateOf(false) }
    var isLifecyclePaused by remember { mutableStateOf(false) }
    val effectiveAudioMuted = GameAudioMuteState.resolveEffectiveMuted(
        userMuted = userMuted,
        focusSuppressed = audioFocusSuppressed,
        isBackgrounded = isLifecyclePaused,
    )

    var liteUiMode by remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryPct = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
            .getOrNull()?.takeIf { it in 1..100 }
        mutableStateOf(
            GameRoomBridge.resolveRecommendedLiteUiMode(
                isLowRamDevice = runCatching { am?.isLowRamDevice == true }.getOrDefault(false),
                isPowerSaveMode = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false),
                batteryPercent = batteryPct,
            ),
        )
    }

    // Lock initial lite flag per room document so hot-switching lite/effects NEVER reloads WebView!
    val initialLiteUiMode = remember(activeRoomUrl, webRefreshKey) { liteUiMode }

    val gameAssetInterceptor = remember(viewModel) { viewModel.createGameAssetCacheInterceptor() }

    val latestActiveRoomUrl by rememberUpdatedState(activeRoomUrl)
    val latestActiveRoomId by rememberUpdatedState(activeRoomId)
    val latestGameType by rememberUpdatedState(activeGameType)
    val latestGameTitle by rememberUpdatedState(activeGameTitle)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val audioFocusCoordinator = remember(context) {
        GameAudioFocusCoordinator(context) { suppressed ->
            mainHandler.post { audioFocusSuppressed = suppressed }
        }
    }

    // Apply orientation lock & immersive system bars cleanly; restore unconditionally on exit!
    LaunchedEffect(orientationMode, isImmersiveFullscreen) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        runCatching {
            activity.requestedOrientation = orientationMode.activityOrientation
        }
        runCatching {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            if (isImmersiveFullscreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Coordinate AudioFocus & visibility lifecycle cleanly across ON_RESUME / ON_PAUSE
    DisposableEffect(lifecycleOwner, audioFocusCoordinator) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isLifecyclePaused = false
                    if (!userMuted) {
                        audioFocusCoordinator.requestGameAudioFocus()
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isLifecyclePaused = true
                    audioFocusCoordinator.abandonGameAudioFocus()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (!userMuted) {
            audioFocusCoordinator.requestGameAudioFocus()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            audioFocusCoordinator.abandonGameAudioFocus()
        }
    }

    LaunchedEffect(userMuted, isLifecyclePaused) {
        if (!isLifecyclePaused) {
            if (userMuted) {
                audioFocusCoordinator.abandonGameAudioFocus()
            } else {
                audioFocusCoordinator.requestGameAudioFocus()
            }
        }
    }

    // Push WebAudio mute state live to all 4 AudioContext pools + GameCompanionMobileBridge.setMuted()
    LaunchedEffect(gameWebViewRef, effectiveAudioMuted) {
        val wv = gameWebViewRef ?: return@LaunchedEffect
        runCatching {
            wv.evaluateJavascript(GameRoomBridge.buildSetAudioMutedScript(effectiveAudioMuted), null)
        }
    }

    // Idempotent AtomicBoolean-guarded teardown safety net + guaranteed orientation/system-bar restore.
    DisposableEffect(Unit) {
        onDispose {
            val activity = context.findActivity()
            val isConfigChange = activity?.isChangingConfigurations == true
            if (!isConfigChange && activity != null) {
                runCatching { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
                runCatching {
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
            teardownGuard.triggerOnDispose(isChangingConfigurations = isConfigChange) {
                viewModel.notifyRoomDisposed(
                    gameType = latestGameType,
                    roomUrl = latestActiveRoomUrl,
                    roomId = latestActiveRoomId,
                )
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.roamedGatewayBaseUrl.collect { healthyBaseUrl ->
            val rewritten = GameRoomBridge.rewriteRoomUrlForNewOrigin(
                activeRoomUrl = latestActiveRoomUrl,
                newGatewayBaseUrl = healthyBaseUrl,
            )
            if (rewritten != null) {
                viewModel.changeActiveRoom(rewritten, sameRound = true)
                webRefreshKey++
                roamingNotice = "已自动切换至畅通网络通道，正在续连当前对局…"
            }
        }
    }

    LaunchedEffect(roamingNotice) {
        if (roamingNotice != null) {
            delay(3_500L)
            roamingNotice = null
        }
    }

    LaunchedEffect(chatPreviewBanner) {
        if (chatPreviewBanner != null) {
            delay(3_200L)
            chatPreviewBanner = null
        }
    }

    val themedUrl = remember(activeRoomUrl, colors.isDark, state.roleName, initialLiteUiMode) {
        GameRoomBridge.buildThemedGameRoomUrl(
            rawUrl = activeRoomUrl,
            isDark = colors.isDark,
            partnerName = state.roleName,
            liteUiMode = initialLiteUiMode,
        )
    }
    val polishScript = remember(colors.isDark, state.roleName, initialLiteUiMode) {
        GameRoomBridge.buildGameRoomPolishScript(
            isDark = colors.isDark,
            partnerName = state.roleName,
            liteUiMode = initialLiteUiMode,
        )
    }
    val pauseVisibilityScript = remember {
        GameRoomBridge.buildVisibilityScript(visible = false) +
            GameRoomBridge.buildSetAudioMutedScript(muted = true)
    }
    val resumeVisibilityScript = remember { GameRoomBridge.buildVisibilityScript(visible = true) }
    val liveRoomSyncScript = remember(liteUiMode, effectiveAudioMuted) {
        GameRoomBridge.buildHotSetLiteScript(liteUiMode) +
            GameRoomBridge.buildSetAudioMutedScript(effectiveAudioMuted)
    }

    val activeDocument = remember(activeRoomUrl, webRefreshKey, themedUrl) { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(activeDocument) {
        onDispose { activeDocument.set(false) }
    }

    val messageDedup = remember {
        object {
            @Volatile var lastHapticMs: Long = 0L
            @Volatile var lastHaptic: HapticEmotion? = null
            @Volatile var lastChatMs: Long = 0L
            @Volatile var lastChatKey: String = ""
        }
    }

    fun handleIncomingGameMessage(rawJson: String) {
        if (!activeDocument.get() || hasExitedAtomic.get() || teardownGuard.isNotified) return
        val nowMs = android.os.SystemClock.elapsedRealtime()
        when (val msg = GameRoomBridge.parseGameWebMessage(rawJson)) {
            is GameWebMessage.Finished -> {
                mainHandler.post {
                    if (activeDocument.get() && !hasExitedAtomic.get() && !teardownGuard.isNotified) {
                        viewModel.recordAutomaticMatchResult(
                            roomId = latestActiveRoomId,
                            gameType = latestGameType,
                            gameTitle = latestGameTitle,
                            rawWinner = msg.outcome,
                            summary = msg.summary,
                            roundNumber = msg.roundNumber,
                        )
                    }
                }
            }
            is GameWebMessage.RoundStarted -> {
                mainHandler.post {
                    if (activeDocument.get() && !hasExited && !teardownGuard.isNotified) {
                        gameWebViewRef?.let { wv ->
                            runCatching { wv.evaluateJavascript(GameRoomBridge.buildResetOutcomeObserverScript(), null) }
                        }
                        viewModel.onRoundStarted(
                            roomId = msg.roomId.ifBlank { latestActiveRoomId },
                            roundNumber = msg.roundNumber,
                        )
                    }
                }
            }
            is GameWebMessage.GameChanged -> {
                mainHandler.post {
                    if (activeDocument.get() && !hasExited && !teardownGuard.isNotified) {
                        gameWebViewRef?.let { wv ->
                            runCatching { wv.evaluateJavascript(GameRoomBridge.buildResetOutcomeObserverScript(), null) }
                        }
                        val resolvedType = GameRoomBridge.resolveSwitchedGameType(
                            previousGameType = latestGameType,
                            incomingGameType = msg.gameType,
                            catalogGameTypes = state.games.map { it.gameType },
                        )
                        activeGameType = resolvedType
                        activeGameTitle = GameRoomBridge.resolveSwitchedGameTitle(
                            incomingTitle = msg.gameTitle,
                            resolvedGameType = resolvedType,
                            fallbackTitle = latestGameTitle,
                        )
                        viewModel.onGameChanged(
                            roomId = msg.roomId.ifBlank { latestActiveRoomId },
                            newGameType = resolvedType,
                            roundNumber = msg.roundNumber,
                        )
                    }
                }
            }
            is GameWebMessage.Haptic -> {
                if (msg.emotion == messageDedup.lastHaptic && (nowMs - messageDedup.lastHapticMs) in 0L..45L) {
                    return
                }
                messageDedup.lastHaptic = msg.emotion
                messageDedup.lastHapticMs = nowMs
                mainHandler.post {
                    if (activeDocument.get() && !hasExited) {
                        viewModel.performHaptic(msg.emotion)
                    }
                }
            }
            is GameWebMessage.ChatPreview -> {
                val key = "${msg.sender}\u0000${msg.text}"
                if (key == messageDedup.lastChatKey && (nowMs - messageDedup.lastChatMs) in 0L..250L) {
                    return
                }
                messageDedup.lastChatKey = key
                messageDedup.lastChatMs = nowMs
                mainHandler.post {
                    if (activeDocument.get() && !hasExited) {
                        chatPreviewBanner = msg
                    }
                }
            }
            null -> Unit
        }
    }

    // Legacy @JavascriptInterface fallback strictly for pre-Chromium-83 OS WebViews without WebMessageCompat
    val jsBridge = remember(activeDocument) {
        object {
            @JavascriptInterface
            fun onGameFinished(winner: String): Boolean = onGameFinished(winner, "")

            @JavascriptInterface
            fun onGameFinished(winner: String, summary: String): Boolean {
                if (!activeDocument.get() || hasExitedAtomic.get() || teardownGuard.isNotified || GameRoomBridge.normalizeOutcome(winner) == null) {
                    return false
                }
                return mainHandler.post {
                    if (activeDocument.get() && !hasExitedAtomic.get() && !teardownGuard.isNotified) {
                        viewModel.recordAutomaticMatchResult(
                            roomId = latestActiveRoomId,
                            gameType = latestGameType,
                            gameTitle = latestGameTitle,
                            rawWinner = winner,
                            summary = summary,
                        )
                    }
                }
            }

            @JavascriptInterface
            fun performHaptic(style: String?): Boolean {
                if (!activeDocument.get() || hasExitedAtomic.get()) return false
                val emotion = GameRoomBridge.mapHapticStyleToEmotion(style)
                val nowMs = android.os.SystemClock.elapsedRealtime()
                if (emotion == messageDedup.lastHaptic && (nowMs - messageDedup.lastHapticMs) in 0L..45L) {
                    return true
                }
                messageDedup.lastHaptic = emotion
                messageDedup.lastHapticMs = nowMs
                return mainHandler.post {
                    if (activeDocument.get() && !hasExitedAtomic.get()) {
                        viewModel.performHaptic(emotion)
                    }
                }
            }

            @JavascriptInterface
            fun postMessage(rawJson: String?): Boolean {
                if (rawJson.isNullOrBlank()) return false
                handleIncomingGameMessage(rawJson)
                return true
            }
        }
    }

    val isCanvasDragGame = remember(activeGameType) { GameRoomBridge.isCanvasDragGame(activeGameType) }

    fun toggleLiteModeHot() {
        val next = !liteUiMode
        liteUiMode = next
        viewModel.performHaptic(HapticEmotion.TAB_TICK)
        gameWebViewRef?.let { wv ->
            runCatching { wv.evaluateJavascript(GameRoomBridge.buildHotSetLiteScript(next), null) }
        }
    }

    fun cycleOrientationMode() {
        orientationMode = orientationMode.next()
        viewModel.performHaptic(HapticEmotion.TAB_TICK)
    }

    fun toggleFullscreen() {
        isImmersiveFullscreen = !isImmersiveFullscreen
        viewModel.performHaptic(HapticEmotion.TAB_TICK)
    }

    fun toggleAudioMute() {
        userMuted = !userMuted
        viewModel.performHaptic(HapticEmotion.TAB_TICK)
    }

    fun performUnconditionalExit() {
        val claimed = teardownGuard.triggerExplicitExit {
            hasExitedAtomic.set(true)
            hasExited = true
            showExitConfirm = false
            viewModel.exitActiveRoom(
                gameType = latestGameType,
                roomUrl = latestActiveRoomUrl,
                roomId = latestActiveRoomId,
                onExited = onExitRoom,
            )
        }
        if (!claimed && !hasExited) {
            hasExitedAtomic.set(true)
            hasExited = true
            showExitConfirm = false
            onExitRoom()
        }
    }

    fun triggerWebElementClick(elementId: String) {
        viewModel.performHaptic(HapticEmotion.TAB_TICK)
        val script = GameRoomBridge.buildClickElementScript(elementId)
        if (script.isNotBlank()) {
            gameWebViewRef?.let { wv ->
                runCatching { wv.evaluateJavascript(script, null) }
            }
        }
    }

    fun startRematch(force: Boolean = false) {
        viewModel.createRematchRoom(
            gameType = latestGameType,
            gameTitle = latestGameTitle,
            roomId = activeRoomId,
            force = force,
            onRoomReadyDetailed = { newUrl, newRoomId, roundNumber ->
                viewModel.changeActiveRoom(
                    url = newUrl,
                    sameRound = false,
                    roomId = newRoomId,
                    roundNumber = roundNumber,
                )
                webRefreshKey++
            },
        )
    }

    // Predictive back prevents accidental mid-game exit while delivering buttery Android 14–17 gesture peel
    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        enabled = !hasExited,
        state = backVisualState,
    ) {
        when {
            isImmersiveFullscreen -> isImmersiveFullscreen = false
            finishedResult != null -> performUnconditionalExit()
            else -> showExitConfirm = true
        }
    }

    val rootPaddingModifier = if (isImmersiveFullscreen) {
        Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(colors.background)
            .imePadding()
    } else {
        Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(colors.background)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding()
    }

    Box(modifier = rootPaddingModifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Smooth collapsible chrome (hidden cleanly in Immersive Fullscreen mode!)
            AnimatedVisibility(
                visible = !isImmersiveFullscreen,
                enter = fadeIn(BotanicalMotion.effectsDefault()) + expandVertically(BotanicalMotion.spatialDefault()),
                exit = fadeOut(BotanicalMotion.effectsDefault()) + shrinkVertically(BotanicalMotion.spatialDefault()),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface),
                ) {
                    // Row 1: Crisp editorial header with generous title room & >=48dp touch targets
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(
                            onClick = {
                                if (finishedResult != null) performUnconditionalExit() else showExitConfirm = true
                            },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "退出对局",
                                tint = colors.textPrimary,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = activeGameTitle.ifBlank { "互动对局" },
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subtitleText = when {
                                state.isCreatingRematch -> "正在准备新一局…"
                                currentMatch.writing -> "正在记录结果…"
                                currentMatch.recorded -> "本局已记录"
                                finishedResult != null -> "本局结果待确认"
                                audioFocusSuppressed -> "语音播报中 · 已自动避让音效"
                                else -> "与${state.roleName}对弈中"
                            }
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (audioFocusSuppressed) colors.warmLamp else colors.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = ::toggleFullscreen,
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Fullscreen,
                                    contentDescription = "沉浸全屏",
                                    tint = colors.accentPrimary,
                                )
                            }
                            TextButton(
                                onClick = {
                                    if (finishedResult != null) performUnconditionalExit() else showExitConfirm = true
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Text("结束", color = colors.coralAlert, maxLines = 1, softWrap = false)
                            }
                        }
                    }

                    // Row 2: Tactile 44dp Quick-Control Pill Rail (Orientation, Mute, Hot Lite/FX, Rematch)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val orientIcon = when (orientationMode) {
                            GameOrientationMode.AUTO -> Icons.Rounded.ScreenRotation
                            GameOrientationMode.LANDSCAPE -> Icons.Rounded.StayCurrentLandscape
                            GameOrientationMode.PORTRAIT -> Icons.Rounded.StayCurrentPortrait
                        }
                        val orientText = when {
                            orientationMode == GameOrientationMode.AUTO && isWideBoardGame -> "方向：自动 · 建议横屏"
                            orientationMode == GameOrientationMode.AUTO -> "方向：自动"
                            orientationMode == GameOrientationMode.LANDSCAPE -> "锁定横屏"
                            else -> "锁定竖屏"
                        }
                        RoomControlPill(
                            icon = orientIcon,
                            label = orientText,
                            active = orientationMode != GameOrientationMode.AUTO,
                            warmHighlight = isWideBoardGame && orientationMode == GameOrientationMode.AUTO,
                            onClick = ::cycleOrientationMode,
                        )
                        RoomControlPill(
                            icon = if (effectiveAudioMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            label = when {
                                userMuted -> "已静音"
                                audioFocusSuppressed -> "自动静音"
                                else -> "音效开"
                            },
                            active = effectiveAudioMuted,
                            onClick = ::toggleAudioMute,
                        )
                        RoomControlPill(
                            icon = if (liteUiMode) Icons.Rounded.Bolt else Icons.Rounded.AutoAwesome,
                            label = if (liteUiMode) "省电模式" else "星光特效",
                            active = liteUiMode,
                            onClick = ::toggleLiteModeHot,
                        )
                        val isNativeBuiltInRoom = remember(activeGameType) {
                            activeGameType.trim().startsWith("native_v2:", ignoreCase = true)
                        }
                        if (!isNativeBuiltInRoom) {
                            RoomControlPill(
                                icon = Icons.AutoMirrored.Rounded.MenuBook,
                                label = "玩法",
                                active = false,
                                onClick = { triggerWebElementClick("guideButton") },
                            )
                            RoomControlPill(
                                icon = Icons.Rounded.EmojiEvents,
                                label = "成就",
                                active = false,
                                onClick = { triggerWebElementClick("profileButton") },
                            )
                        }
                        RoomControlPill(
                            icon = Icons.Rounded.Refresh,
                            label = if (state.isCreatingRematch) "重开中…" else "重开一局",
                            active = false,
                            enabled = !state.isCreatingRematch,
                            onClick = {
                                if (finishedResult == null) {
                                    showForceRematchConfirm = true
                                } else {
                                    startRematch(force = false)
                                }
                            },
                        )
                    }
                }
            }

            AnimatedVisibility(visible = roamingNotice != null && state.isOnline) {
                roamingNotice?.let { notice ->
                    Surface(
                        color = colors.accentSoft,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.accentPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(visible = !state.isOnline) {
                Surface(
                    color = colors.warmLampSoft,
                    border = BorderStroke(1.dp, colors.warmLampBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        text = "网络已断开，恢复后自动续连对局（无需重开）",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            state.rematchError?.let { err ->
                Surface(
                    color = colors.coralAlertSoft,
                    border = BorderStroke(1.dp, colors.coralAlertBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = viewModel::clearError) {
                            Text("知道了", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // Seamless Botanical-themed Game Room WebView with:
            // - Origin-scoped WebMessageCompat (CompanionWebMessage) + gc:haptic + gc:finished
            // - Static /game-assets/ disk cache interception
            // - Lifecycle onPause/onResume gc:visibility polling pause
            // - Edge gesture exclusion for canvas/drag/board games
            val webViewModifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(
                    if (isCanvasDragGame) {
                        Modifier.systemGestureExclusion { coords ->
                            val w = coords.size.width.toFloat()
                            val h = coords.size.height.toFloat()
                            val top = h * 0.22f
                            val bottom = h * 0.82f
                            Rect(left = 0f, top = top, right = w, bottom = bottom)
                        }
                    } else {
                        Modifier
                    },
                )
            androidx.compose.runtime.key(activeDocument) {
                SafeWebView(
                    url = themedUrl,
                    validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                    refreshKey = webRefreshKey,
                    resourceInterceptor = gameAssetInterceptor,
                    jsBridge = GameRoomBridge.JS_BRIDGE_NAME to jsBridge,
                    webMessageChannelName = GameRoomBridge.WEB_MESSAGE_CHANNEL_NAME,
                    onWebMessage = ::handleIncomingGameMessage,
                    documentStartScript = GameRoomBridge.TOP_FRAME_WEB_MESSAGE_SHIM_JS,
                    onLifecyclePauseScript = pauseVisibilityScript,
                    onLifecycleResumeScript = resumeVisibilityScript,
                    onPageFinishedScript = polishScript,
                    visibleDocumentScript = liveRoomSyncScript,
                    onWebViewReady = { wv ->
                        gameWebViewRef = wv
                        if (effectiveAudioMuted) {
                            runCatching {
                                wv.evaluateJavascript(GameRoomBridge.buildSetAudioMutedScript(true), null)
                            }
                        }
                    },
                    onWebViewReleased = { wv ->
                        if (gameWebViewRef === wv) {
                            gameWebViewRef = null
                        }
                    },
                    modifier = webViewModifier,
                )
            }

            // Sleek Animated Botanical Result Action Bar (appears automatically when match finishes!)
            AnimatedVisibility(
                visible = finishedResult != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut(),
            ) {
                finishedResult?.let { result ->
                    Surface(
                        color = colors.frostedCardStrong,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            androidx.compose.foundation.layout.FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = colors.accentSoft,
                                    border = BorderStroke(1.dp, colors.accentBorder),
                                ) {
                                    Text(
                                        text = GameRoomBridge.formatResultPillText(result.outcome, state.roleName),
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.accentPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    )
                                }
                                val savedNoteId = savedJournalNoteId
                                TextButton(
                                    enabled = !currentMatch.savingNote && !currentMatch.writing,
                                    onClick = {
                                        if (savedNoteId != null) {
                                            teardownGuard.triggerExplicitExit {
                                                viewModel.notifyRoomDisposed(
                                                    gameType = latestGameType,
                                                    roomUrl = latestActiveRoomUrl,
                                                    roomId = latestActiveRoomId,
                                                )
                                            }
                                            onOpenNoteEditor?.invoke(savedNoteId)
                                        } else {
                                            viewModel.saveMatchResultToJournal(
                                                gameType = latestGameType,
                                                gameTitle = latestGameTitle,
                                                outcome = result.outcome,
                                                summary = result.summary,
                                            )
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    Icon(
                                        imageVector = if (savedNoteId != null) Icons.Rounded.Check else Icons.Rounded.BookmarkAdd,
                                        contentDescription = null,
                                        tint = if (savedNoteId != null) colors.success else colors.accentPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (savedNoteId != null) {
                                            if (onOpenNoteEditor != null) "已存时光 · 查看" else "已存进时光"
                                        } else {
                                            "🌿 存进时光"
                                        },
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (savedNoteId != null) colors.success else colors.accentPrimary,
                                    )
                                }
                            }
                            currentMatch.error?.let { message ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(message, color = colors.coralAlert, modifier = Modifier.weight(1f))
                                    if (!currentMatch.recorded) {
                                        TextButton(onClick = { viewModel.recordCurrentRound(latestGameType, latestGameTitle) }) {
                                            Text("重试记录")
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Button(
                                    onClick = { startRematch(force = false) },
                                    enabled = !state.isCreatingRematch,
                                    shape = MaterialTheme.shapes.small,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.accentPrimary,
                                        contentColor = colors.accentOnPrimary,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                ) {
                                    if (state.isCreatingRematch) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.accentOnPrimary,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("再来一局")
                                }
                                OutlinedButton(
                                    onClick = ::performUnconditionalExit,
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(1.dp, colors.hairlineRim),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                ) {
                                    Text("返回大厅")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Translucent companion remark floating pill (gc:chat-preview) — non-blocking top overlay
        AnimatedVisibility(
            visible = chatPreviewBanner != null,
            enter = fadeIn(BotanicalMotion.effectsDefault()) + slideInVertically { -it / 2 },
            exit = fadeOut(BotanicalMotion.effectsDefault()),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = if (isImmersiveFullscreen) 12.dp else 108.dp, start = 16.dp, end = 16.dp),
        ) {
            chatPreviewBanner?.let { preview ->
                Surface(
                    shape = CircleShape,
                    color = colors.frostedCardStrong.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, colors.accentBorder),
                    shadowElevation = 4.dp,
                ) {
                    Text(
                        text = "${preview.sender.ifBlank { state.roleName }}：${preview.text}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // Floating Immersive Fullscreen corner control capsule (1-tap rotate / mute / exit fullscreen)
        AnimatedVisibility(
            visible = isImmersiveFullscreen,
            enter = fadeIn(BotanicalMotion.effectsDefault()),
            exit = fadeOut(BotanicalMotion.effectsDefault()),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .displayCutoutPadding()
                .padding(top = 10.dp, end = 10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = colors.frostedCardStrong.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, colors.accentBorder),
                shadowElevation = 4.dp,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    IconButton(
                        onClick = ::cycleOrientationMode,
                        modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                    ) {
                        Icon(
                            imageVector = when (orientationMode) {
                                GameOrientationMode.LANDSCAPE -> Icons.Rounded.StayCurrentLandscape
                                GameOrientationMode.PORTRAIT -> Icons.Rounded.StayCurrentPortrait
                                GameOrientationMode.AUTO -> Icons.Rounded.ScreenRotation
                            },
                            contentDescription = "切换屏幕方向",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = ::toggleAudioMute,
                        modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                    ) {
                        Icon(
                            imageVector = if (effectiveAudioMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = if (effectiveAudioMuted) "取消静音" else "静音",
                            tint = if (effectiveAudioMuted) colors.warmLamp else colors.textPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = ::toggleFullscreen,
                        modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FullscreenExit,
                            contentDescription = "退出全屏",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    if (showForceRematchConfirm && !hasExited) {
        AlertDialog(
            onDismissRequest = { showForceRematchConfirm = false },
            containerColor = colors.frostedCardStrong,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            shape = MaterialTheme.shapes.extraLarge,
            title = {
                Text(
                    text = "确定重开这一局吗？",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            },
            text = {
                Text(
                    text = "将立即为你开启新一局；如果当前棋局仍在进行中，未完成的进度将被清空。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showForceRematchConfirm = false
                        startRematch(force = true)
                    },
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                ) {
                    Text("确认重开", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showForceRematchConfirm = false },
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("继续本局", color = colors.textSecondary, maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showExitConfirm && !hasExited) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            containerColor = colors.frostedCardStrong,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            shape = MaterialTheme.shapes.extraLarge,
            title = {
                Text(
                    text = "确定退出当前对局吗？",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            },
            text = {
                Text(
                    text = "退出后会立即返回游戏大厅，已记录的胜负战绩会保留在本地。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = ::performUnconditionalExit,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                ) {
                    Text("确认退出", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showExitConfirm = false },
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("继续对局", color = colors.textSecondary, maxLines = 1, softWrap = false)
                }
            },
        )
    }
}

@Composable
private fun RoomControlPill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    warmHighlight: Boolean = false,
) {
    val colors = BotanicalTheme.colors
    val containerColor = when {
        active -> colors.accentSoft
        warmHighlight -> colors.warmLampSoft
        else -> colors.surfaceElevated
    }
    val borderColor = when {
        active -> colors.accentBorder
        warmHighlight -> colors.warmLampBorder
        else -> colors.hairlineRim
    }
    val contentColor = when {
        active -> colors.accentPrimary
        warmHighlight -> colors.warmLamp
        else -> colors.textSecondary
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.heightIn(min = 44.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (active || warmHighlight) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
