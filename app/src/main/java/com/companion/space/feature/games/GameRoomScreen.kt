package com.companion.space.feature.games

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.webkit.JavascriptInterface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.ui.components.SafeWebView
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import androidx.compose.foundation.shape.CircleShape

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun GameRoomScreen(
    gameType: String,
    gameTitle: String,
    roomUrl: String,
    onExitRoom: () -> Unit,
    onOpenNoteEditor: ((Long) -> Unit)? = null,
    roomId: String = "",
    viewModel: GamesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val currentMatch by viewModel.matchState.collectAsStateWithLifecycle()
    val activeRoomUrl = currentMatch.roomUrl.ifBlank { roomUrl }
    var webRefreshKey by remember { mutableIntStateOf(0) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var hasExited by remember { mutableStateOf(false) }
    val activeRoomId = remember(currentMatch.roomId, roomId, activeRoomUrl) {
        currentMatch.roomId.ifBlank { roomId }.ifBlank { GameRoomBridge.extractRoomId(activeRoomUrl) }
    }
    val finishedResult = currentMatch.result?.takeIf { it.roomId == activeRoomId }
    val savedJournalNoteId = currentMatch.noteId
    var roamingNotice by remember { mutableStateOf<String?>(null) }
    val teardownGuard = remember { GameRoomTeardownGuard() }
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

    val latestActiveRoomUrl by rememberUpdatedState(activeRoomUrl)
    val latestActiveRoomId by rememberUpdatedState(activeRoomId)
    val latestGameType by rememberUpdatedState(gameType)

    // Idempotent AtomicBoolean-guarded teardown safety net: guarantees ANY exit path
    // (system Back, topbar Back, onOpenNoteEditor "存进时光", return to lobby, or nav replacement)
    // fires `/leave` strictly ONCE while skipping teardown on configuration changes (rotation/theme).
    DisposableEffect(Unit) {
        onDispose {
            val isConfigChange = context.findActivity()?.isChangingConfigurations == true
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

    val themedUrl = remember(activeRoomUrl, colors.isDark, state.roleName, liteUiMode) {
        GameRoomBridge.buildThemedGameRoomUrl(
            rawUrl = activeRoomUrl,
            isDark = colors.isDark,
            partnerName = state.roleName,
            liteUiMode = liteUiMode,
        )
    }
    val polishScript = remember(colors.isDark, state.roleName, liteUiMode) {
        GameRoomBridge.buildGameRoomPolishScript(
            isDark = colors.isDark,
            partnerName = state.roleName,
            liteUiMode = liteUiMode,
        )
    }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val activeDocument = remember(activeRoomUrl, webRefreshKey, themedUrl) { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(activeDocument) {
        onDispose { activeDocument.set(false) }
    }
    val jsBridge = remember(activeDocument) {
        object {
            @JavascriptInterface
            fun onGameFinished(winner: String): Boolean = onGameFinished(winner, "")

            @JavascriptInterface
            fun onGameFinished(winner: String, summary: String): Boolean {
                if (!activeDocument.get() || teardownGuard.isNotified || GameRoomBridge.normalizeOutcome(winner) == null) {
                    return false
                }
                return mainHandler.post {
                    if (activeDocument.get() && !hasExited && !teardownGuard.isNotified) {
                        viewModel.recordAutomaticMatchResult(latestActiveRoomId, gameType, gameTitle, winner, summary)
                    }
                }
            }
        }
    }

    val isCanvasDragGame = remember(gameType) { GameRoomBridge.isCanvasDragGame(gameType) }

    fun performUnconditionalExit() {
        val claimed = teardownGuard.triggerExplicitExit {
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
            hasExited = true
            showExitConfirm = false
            onExitRoom()
        }
    }

    fun startRematch() {
        viewModel.createRematchRoom(
            gameType = gameType,
            gameTitle = gameTitle,
            roomId = activeRoomId,
            onRoomReadyWithId = { newUrl, newRoomId ->
                viewModel.changeActiveRoom(newUrl, sameRound = false, roomId = newRoomId)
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
        if (finishedResult != null) {
            performUnconditionalExit()
        } else {
            showExitConfirm = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(colors.background)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top header bar (single source of truth for room title, partner status, rematch & exit)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = {
                    if (finishedResult != null) performUnconditionalExit() else showExitConfirm = true
                },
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
                    text = gameTitle.ifBlank { "互动对局" },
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
                    else -> "与${state.roleName}对弈中"
                }
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        liteUiMode = !liteUiMode
                        webRefreshKey++
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (liteUiMode) "省电" else "特效",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (liteUiMode) colors.accentPrimary else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                IconButton(
                    onClick = ::startRematch,
                    enabled = !state.isCreatingRematch,
                ) {
                    if (state.isCreatingRematch) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.accentPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "重开一局",
                            tint = colors.accentPrimary,
                        )
                    }
                }
                TextButton(
                    onClick = {
                        if (finishedResult != null) performUnconditionalExit() else showExitConfirm = true
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text("结束", color = colors.coralAlert, maxLines = 1, softWrap = false)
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

        // Seamless Botanical-themed Game Room WebView with automatic match-result bridge.
        // On canvas/drag/arcade games (draw_guess, air_hockey, neon_snake, etc.), exclude the central
        // vertical gameplay band from edge Predictive Back gestures so strokes never trigger exit!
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
                jsBridge = GameRoomBridge.JS_BRIDGE_NAME to jsBridge,
                onPageFinishedScript = polishScript,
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
                                            gameType = gameType,
                                            gameTitle = gameTitle,
                                            outcome = result.outcome,
                                            summary = result.summary,
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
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
                                    TextButton(onClick = { viewModel.recordCurrentRound(gameType, gameTitle) }) {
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
                                onClick = ::startRematch,
                                enabled = !state.isCreatingRematch,
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                                modifier = Modifier.weight(1f),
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
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("返回大厅")
                            }
                        }
                    }
                }
            }
        }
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
