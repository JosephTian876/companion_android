package com.companion.space.feature.together

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.feature.games.GamesScreen
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalTheme
import java.util.Locale
import androidx.compose.foundation.shape.CircleShape

enum class TogetherHubSegment(val label: String) {
    MEDIA_STUDY("影音伴读"),
    PLAY_GAMES("一起玩"),
}

@Composable
fun TogetherHubScreen(
    onOpenCall: () -> Unit,
    onOpenWatch: (String?) -> Unit,
    onOpenRead: (Long?) -> Unit,
    onOpenWorkRoom: (String) -> Unit,
    showMergedGamesSegment: Boolean = false,
    onOpenGameRoom: (gameType: String, title: String, roomUrl: String, roomId: String) -> Unit = { _, _, _, _ -> },
    onOpenGameRoomWithRound: ((gameType: String, title: String, roomUrl: String, roomId: String, roundNumber: Int) -> Unit)? = null,
    initialSegment: TogetherHubSegment = TogetherHubSegment.MEDIA_STUDY,
    selectSegmentSignal: Pair<Int, TogetherHubSegment>? = null,
    onConsumeSelectSegment: () -> Unit = {},
    focusGameIdSignal: Pair<Int, String>? = null,
    onConsumeFocusGameId: () -> Unit = {},
    viewModel: TogetherHubViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var selectedSegment by rememberSaveable(showMergedGamesSegment, initialSegment) {
        mutableStateOf(if (showMergedGamesSegment) initialSegment else TogetherHubSegment.MEDIA_STUDY)
    }

    LaunchedEffect(selectSegmentSignal, showMergedGamesSegment) {
        val target = selectSegmentSignal?.second ?: return@LaunchedEffect
        if (showMergedGamesSegment) {
            selectedSegment = target
        }
        onConsumeSelectSegment()
    }

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle, selectedSegment) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) viewModel.abandonWorkRequest()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            viewModel.abandonWorkRequest()
        }
    }
    LaunchedEffect(viewModel, selectedSegment) {
        if (selectedSegment != TogetherHubSegment.MEDIA_STUDY) return@LaunchedEffect
        viewModel.workRoomNavigationEvents.collect { url ->
            if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED && viewModel.claimWorkRoom(url)) {
                onOpenWorkRoom(url)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            )
            .statusBarsPadding()
            .displayCutoutPadding(),
    ) {
        if (showMergedGamesSegment) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "和${state.roleName}在一起",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (selectedSegment == TogetherHubSegment.PLAY_GAMES) {
                            "选一款喜欢的小游戏，随时默契开局"
                        } else if (state.isTogetherReady) {
                            "已连接陪伴小屋，可选择一起通话、看影片、阅读或专注。"
                        } else {
                            "本机书架和影片可用。实时互动需要小屋服务就绪。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                CompanionSegmentedBar(
                    items = listOf(
                        SegmentedTabItem(TogetherHubSegment.MEDIA_STUDY, TogetherHubSegment.MEDIA_STUDY.label, Icons.Rounded.Headphones),
                        SegmentedTabItem(TogetherHubSegment.PLAY_GAMES, TogetherHubSegment.PLAY_GAMES.label, Icons.Rounded.SportsEsports),
                    ),
                    selectedValue = selectedSegment,
                    onSelect = { segment ->
                        viewModel.performTapHaptic()
                        selectedSegment = segment
                    },
                )
            }
        }

        AnimatedContent(
            targetState = if (showMergedGamesSegment) selectedSegment else TogetherHubSegment.MEDIA_STUDY,
            transitionSpec = {
                fadeIn(BotanicalMotion.effectsDefault()) togetherWith fadeOut(BotanicalMotion.effectsDefault())
            },
            label = "together_hub_segment_content",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) { segment ->
            if (segment == TogetherHubSegment.PLAY_GAMES) {
                GamesScreen(
                    onOpenGameRoom = onOpenGameRoom,
                    onOpenGameRoomWithRound = onOpenGameRoomWithRound,
                    embeddedInTogether = true,
                    focusGameIdSignal = focusGameIdSignal,
                    onConsumeFocusGameId = onConsumeFocusGameId,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = if (showMergedGamesSegment) 4.dp else 14.dp,
                        bottom = 116.dp + navBarBottom,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (!showMergedGamesSegment) {
                        item(key = "together_header") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "和${state.roleName}在一起",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = if (state.isTogetherReady) {
                                        "小屋已连接。可以选择通话、阅读、看影片或一起专注。"
                                    } else {
                                        "本机书架和影片可用。实时互动需要小屋服务就绪。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }

        state.lastWatched?.let { watched ->
            item(key = "resume_watch") {
                ResumeWatchCard(
                    roleName = state.roleName,
                    record = watched,
                    onClick = {
                        viewModel.performTapHaptic()
                        onOpenWatch(watched.mediaUrl)
                    },
                )
            }
        }

        state.localBooks.firstOrNull()?.let { book ->
            item(key = "resume_read") {
                ResumeReadCard(
                    roleName = state.roleName,
                    book = book,
                    onClick = {
                        viewModel.performTapHaptic()
                        onOpenRead(book.id)
                    },
                )
            }
        }

        item(key = "mode_call") {
            TogetherModeCard(
                icon = Icons.Rounded.Call,
                iconTint = colors.accentPrimary,
                iconBg = colors.accentSoft,
                title = "语音 / 视频通话",
                subtitle = "清晰回声消除与智能降噪，支持双波形光环、实时画面与小窗悬浮",
                badge = "实时通话",
                onClick = {
                    viewModel.performTapHaptic()
                    onOpenCall()
                },
            )
        }

        item(key = "mode_watch") {
            TogetherModeCard(
                icon = Icons.Rounded.LiveTv,
                iconTint = colors.warmLamp,
                iconBg = colors.warmLampSoft,
                title = "一起看",
                subtitle = "和${state.roleName}边看边聊，支持画中画与可选点评降音",
                badge = "同步观影",
                onClick = {
                    viewModel.performTapHaptic()
                    onOpenWatch(null)
                },
            )
        }

        item(key = "mode_read") {
            TogetherModeCard(
                icon = Icons.Rounded.AutoStories,
                iconTint = colors.accentPrimary,
                iconBg = colors.accentSoft,
                title = "一起读",
                subtitle = "导入手机里的 .txt / .epub 电子书，划选段落随时问问${state.roleName}的想法",
                badge = if (state.localBooks.isEmpty()) "本地书架" else "${state.localBooks.size} 本书",
                onClick = {
                    viewModel.performTapHaptic()
                    onOpenRead(null)
                },
            )
        }

        item(key = "mode_work") {
            TogetherModeCard(
                icon = Icons.Rounded.LaptopMac,
                iconTint = colors.warmLamp,
                iconBg = colors.warmLampSoft,
                title = "工作协同",
                subtitle = "开启安静的专注陪伴空间，与${state.roleName}同步节奏、整理灵感与任务",
                badge = if (state.isCreatingRoom) "连接中…" else "专注陪伴",
                isLoading = state.isCreatingRoom,
                onClick = {
                    viewModel.performTapHaptic()
                    viewModel.launchWorkTogether()
                },
            )
        }

        // Cancellable Work-Together room creation progress banner
        if (state.isCreatingRoom) {
            item(key = "together_creating_banner") {
                GlassCard(
                    containerColor = colors.accentSoft,
                    borderColor = colors.accentBorder,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            color = colors.accentPrimary,
                            strokeWidth = 2.2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "正在为「工作协同」准备房间…（已等待 ${state.creatingElapsedSeconds}s）",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = viewModel::cancelWorkRoomCreation,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text(
                                text = "取消",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        state.errorMessage?.let { err ->
            item(key = "together_error") {
                GlassCard(
                    containerColor = colors.coralAlertSoft,
                    borderColor = colors.coralAlertBorder,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        CompactActionPill(
                            text = "重试",
                            onClick = viewModel::launchWorkTogether,
                            containerColor = colors.frostedCard,
                            borderColor = colors.accentBorder,
                            contentColor = colors.accentPrimary,
                        )
                        CompactActionPill(
                            text = "知道了",
                            onClick = viewModel::clearError,
                            containerColor = colors.frostedCard,
                            borderColor = colors.coralAlertBorder,
                            contentColor = colors.textSecondary,
                        )
                    }
                }
            }
        }
                }
            }
        }
    }
}

@Composable
private fun ResumeWatchCard(
    roleName: String,
    record: WatchResumeRecord,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val progress = if (record.durationMs > 0L) {
        (record.positionMs.toFloat() / record.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    GlassCard(
        onClick = onClick,
        containerColor = colors.warmLampSoft,
        borderColor = colors.warmLampBorder,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "继续和${roleName}一起看",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.warmLamp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = record.title.ifBlank { "上次观影" },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "已看到 ${formatDurationMs(record.positionMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.warmLamp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "继续观看",
                    tint = colors.accentOnPrimary,
                )
            }
        }
        if (progress > 0f) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = colors.warmLamp,
                trackColor = colors.surface,
            )
        }
    }
}

@Composable
private fun ResumeReadCard(
    roleName: String,
    book: LocalBookRecord,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val progress = if (book.totalParagraphs > 0) {
        ((book.paragraphIndex + 1).toFloat() / book.totalParagraphs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    GlassCard(
        onClick = onClick,
        containerColor = colors.accentSoft,
        borderColor = colors.accentBorder,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "继续和${roleName}一起读",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = book.chapterTitle.ifBlank { "第 ${book.paragraphIndex + 1} 段" },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "继续阅读",
                tint = colors.accentPrimary,
            )
        }
        if (progress > 0f) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = colors.accentPrimary,
                trackColor = colors.surface,
            )
        }
    }
}

@Composable
private fun TogetherModeCard(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    subtitle: String,
    badge: String,
    isLoading: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    GlassCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = iconTint,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp),
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = iconTint,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surfaceElevated)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textTertiary,
            )
        }
    }
}

internal fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
