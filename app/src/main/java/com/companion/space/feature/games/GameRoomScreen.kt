package com.companion.space.feature.games

import android.app.ActivityManager
import android.content.Context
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@Composable
fun GameRoomScreen(
    gameType: String,
    gameTitle: String,
    roomUrl: String,
    onExitRoom: () -> Unit,
    onOpenNoteEditor: ((Long) -> Unit)? = null,
    viewModel: GamesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    var activeRoomUrl by remember(roomUrl) { mutableStateOf(roomUrl) }
    var webRefreshKey by remember { mutableIntStateOf(0) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var hasExited by remember { mutableStateOf(false) }
    val activeRoomId = remember(activeRoomUrl) { GameRoomBridge.extractRoomId(activeRoomUrl) }
    var finishedResult by remember(activeRoomId) { mutableStateOf<AutoGameMatchResult?>(null) }
    var savedJournalNoteId by remember(activeRoomId) { mutableStateOf<Long?>(null) }
    var roamingNotice by remember { mutableStateOf<String?>(null) }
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
    LaunchedEffect(viewModel) {
        viewModel.roamedGatewayBaseUrl.collect { healthyBaseUrl ->
            val rewritten = GameRoomBridge.rewriteRoomUrlForNewOrigin(
                activeRoomUrl = latestActiveRoomUrl,
                newGatewayBaseUrl = healthyBaseUrl,
            )
            if (rewritten != null) {
                activeRoomUrl = rewritten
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

    val latestRoomId by rememberUpdatedState(activeRoomId)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    DisposableEffect(mainHandler) {
        onDispose {
            mainHandler.removeCallbacksAndMessages(null)
        }
    }
    val jsBridge = remember(gameType, gameTitle) {
        object {
            @JavascriptInterface
            fun onGameFinished(winner: String, summary: String) {
                mainHandler.post {
                    val roomId = latestRoomId
                    val recorded = viewModel.recordAutomaticMatchResult(
                        roomId = roomId,
                        gameType = gameType,
                        gameTitle = gameTitle,
                        rawWinner = winner,
                    )
                    if (recorded != null) {
                        finishedResult = AutoGameMatchResult(
                            roomId = roomId,
                            outcome = recorded,
                            summary = summary.trim(),
                        )
                    }
                }
            }
        }
    }

    /**
     * Unconditional 1-tap exit: synchronously closes dialog, clears active room / request_id,
     * fires non-blocking room close notification in background, and immediately pops back!
     */
    fun performUnconditionalExit() {
        if (hasExited) return
        hasExited = true
        showExitConfirm = false
        viewModel.exitActiveRoom(
            gameType = gameType,
            roomUrl = activeRoomUrl,
            onExited = onExitRoom,
        )
    }

    fun startRematch() {
        viewModel.createRematchRoom(
            gameType = gameType,
            gameTitle = gameTitle,
            roomId = activeRoomId,
            onRoomReady = { newUrl ->
                finishedResult = null
                activeRoomUrl = newUrl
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
                    finishedResult != null -> "战绩已自动记录"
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
                    shape = RoundedCornerShape(14.dp),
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
                shape = RoundedCornerShape(14.dp),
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
                shape = RoundedCornerShape(14.dp),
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

        // Seamless Botanical-themed Game Room WebView with automatic match-result bridge
        SafeWebView(
            url = themedUrl,
            validateUrlOnIo = viewModel::validateRoomUrlOnIo,
            refreshKey = webRefreshKey,
            jsBridge = GameRoomBridge.JS_BRIDGE_NAME to jsBridge,
            onPageFinishedScript = polishScript,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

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
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.accentSoft,
                                border = BorderStroke(1.dp, colors.accentBorder),
                            ) {
                                Text(
                                    text = GameRoomBridge.formatResultPillText(result.outcome, state.roleName),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                            val savedNoteId = savedJournalNoteId
                            TextButton(
                                onClick = {
                                    if (savedNoteId != null) {
                                        onOpenNoteEditor?.invoke(savedNoteId)
                                    } else {
                                        viewModel.saveMatchResultToJournal(
                                            gameType = gameType,
                                            gameTitle = gameTitle,
                                            outcome = result.outcome,
                                            summary = result.summary,
                                            onSaved = { noteId ->
                                                savedJournalNoteId = noteId
                                            },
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
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = ::startRematch,
                                enabled = !state.isCreatingRematch,
                                shape = RoundedCornerShape(14.dp),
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
                                Text("再来一局", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = ::performUnconditionalExit,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, colors.hairlineRim),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("返回游戏厅", maxLines = 1, softWrap = false)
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
            shape = RoundedCornerShape(24.dp),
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
                    shape = RoundedCornerShape(14.dp),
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
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("继续对局", color = colors.textSecondary, maxLines = 1, softWrap = false)
                }
            },
        )
    }
}
