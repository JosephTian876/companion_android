package com.companion.space.feature.games

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.search.botanicalPulseHighlight
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal fun computeGamesListHeaderOffset(
    embeddedInTogether: Boolean,
    hasPendingLaunch: Boolean,
    hasSearchPill: Boolean,
    hasRecentlyPlayed: Boolean,
    isLaunching: Boolean,
    hasError: Boolean,
): Int =
    (if (!embeddedInTogether) 1 else 0) +
        (if (hasPendingLaunch) 1 else 0) +
        1 + // games_total_scoreboard
        (if (hasSearchPill) 1 else 0) +
        (if (hasRecentlyPlayed) 1 else 0) +
        1 + // games_category_filters
        (if (isLaunching) 1 else 0) +
        (if (hasError) 1 else 0)

@Composable
fun GamesScreen(
    onOpenGameRoom: (gameType: String, title: String, roomUrl: String, roomId: String) -> Unit,
    onOpenGameRoomWithRound: ((gameType: String, title: String, roomUrl: String, roomId: String, roundNumber: Int) -> Unit)? = null,
    embeddedInTogether: Boolean = false,
    focusGameIdSignal: Pair<Int, String>? = null,
    onConsumeFocusGameId: () -> Unit = {},
    viewModel: GamesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()
    var highlightedGameId by remember { mutableStateOf<String?>(null) }
    var showSlotRollerSheet by remember { mutableStateOf(false) }
    var optionsSheetGame by remember { mutableStateOf<GameCatalogItem?>(null) }

    // Strictly at-most-once Channel delivery so popping back from GameRoomScreen can NEVER bounce back!
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        var visit = viewModel.enterLobby()
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> viewModel.leaveLobby(visit)
                androidx.lifecycle.Lifecycle.Event.ON_START -> visit = viewModel.enterLobby()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            viewModel.leaveLobby(visit)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.launchEvents.collect { launch ->
            if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED &&
                viewModel.claimPendingLaunch(launch, automatic = true)
            ) {
                if (onOpenGameRoomWithRound != null) {
                    onOpenGameRoomWithRound(launch.gameType, launch.title, launch.roomUrl, launch.roomId, launch.roundNumber)
                } else {
                    onOpenGameRoom(launch.gameType, launch.title, launch.roomUrl, launch.roomId)
                }
            }
        }
    }

    LaunchedEffect(highlightedGameId) {
        if (highlightedGameId != null) {
            delay(1_260L)
            highlightedGameId = null
        }
    }

    var pendingFocusGameId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusGameIdSignal) {
        val targetGameId = focusGameIdSignal?.second ?: return@LaunchedEffect
        pendingFocusGameId = targetGameId
        if (state.selectedCategory != GameCategory.ALL) {
            viewModel.selectCategory(GameCategory.ALL)
        }
        if (state.searchQuery.isNotBlank()) {
            viewModel.clearSearchQuery()
        }
        onConsumeFocusGameId()
    }
    LaunchedEffect(pendingFocusGameId) {
        if (pendingFocusGameId != null) {
            delay(4_000L)
            pendingFocusGameId = null
        }
    }
    LaunchedEffect(
        pendingFocusGameId,
        state.selectedCategory,
        state.searchQuery,
        state.filteredGames.size,
        state.filteredDailyChatGames.size,
        state.isGamesServiceReady,
        state.isOnline,
    ) {
        val targetGameId = pendingFocusGameId ?: return@LaunchedEffect
        if (state.selectedCategory != GameCategory.ALL || state.searchQuery.isNotBlank()) return@LaunchedEffect
        if (state.filteredGames.isEmpty() && state.filteredDailyChatGames.isEmpty()) return@LaunchedEffect
        val idxInFiltered = state.filteredGames.indexOfFirst {
            it.canonicalKind.equals(targetGameId, ignoreCase = true) ||
                it.gameType.equals(targetGameId, ignoreCase = true)
        }
        val idxInDaily = if (idxInFiltered < 0) {
            state.filteredDailyChatGames.indexOfFirst {
                it.spec.id.equals(targetGameId, ignoreCase = true) ||
                    "daily_${it.spec.id}".equals(targetGameId, ignoreCase = true)
            }
        } else {
            -1
        }
        if (idxInFiltered < 0 && idxInDaily < 0) {
            val waitingForWebUiCatalog = state.filteredGames.isEmpty() &&
                state.isOnline &&
                (!state.isGamesServiceReady || state.games.isEmpty())
            if (!waitingForWebUiCatalog) {
                pendingFocusGameId = null
            }
            return@LaunchedEffect
        }
        val headerOffset = computeGamesListHeaderOffset(
            embeddedInTogether = embeddedInTogether,
            hasPendingLaunch = state.pendingLaunch != null,
            hasSearchPill = state.totalCatalogCount > 12,
            hasRecentlyPlayed = state.recentlyPlayedGames.isNotEmpty(),
            isLaunching = state.launchingGameType != null,
            hasError = state.errorMessage != null,
        )
        val scrollTargetIndex = if (idxInFiltered >= 0) {
            headerOffset + idxInFiltered
        } else {
            val dailyHeaderCount = 1 + (if (state.extensionsProbed && !state.isDailyChatCepSupported) 1 else 0)
            headerOffset + state.filteredGames.size + dailyHeaderCount + idxInDaily
        }
        val highlightKey = if (idxInFiltered >= 0) {
            state.filteredGames[idxInFiltered].gameType
        } else {
            "daily_${state.filteredDailyChatGames[idxInDaily].spec.id}"
        }
        try {
            listState.animateScrollToItem(scrollTargetIndex.coerceAtLeast(0))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // Ignore non-cancellation scroll bounds errors
        }
        highlightedGameId = highlightKey
        pendingFocusGameId = null
    }

    val listModifier = if (embeddedInTogether) {
        Modifier.fillMaxSize()
    } else {
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            )
            .statusBarsPadding()
            .displayCutoutPadding()
    }

    LazyColumn(
        state = listState,
        modifier = listModifier,
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = if (embeddedInTogether) 4.dp else 14.dp,
            bottom = 116.dp + navBarBottom,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Crisp Header (omitted when embedded under TogetherHubScreen's CompanionSegmentedBar)
        if (!embeddedInTogether) {
            item(key = "games_header") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "和${state.roleName}玩一局",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (!state.isOnline) {
                            "当前离线，正在显示上次同步的目录"
                        } else if (state.isGamesServiceReady && state.isDailyChatCepSupported) {
                            "已同步 ${state.games.size} 款房间游戏 + ${state.dailyChatGames.size} 款日常互动，随时开局"
                        } else if (state.isGamesServiceReady && state.extensionsProbed) {
                            "已同步 ${state.games.size} 款房间游戏 · 13 款日常互动可在聊天中直接发起"
                        } else if (state.isGamesServiceReady) {
                            "已同步 ${state.games.size} 款房间游戏，随时开局"
                        } else {
                            "连接陪伴小屋后，随时开启百款实时默契对局"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 2. Flagship Total Scoreboard Overview Banner
        state.pendingLaunch?.let { launch ->
            item(key = "prepared_room") {
                GlassCard {
                    Text("${launch.title} 已准备好", color = colors.textPrimary)
                    Row {
                        TextButton(onClick = {
                            if (viewModel.claimPendingLaunch(launch)) {
                                if (onOpenGameRoomWithRound != null) {
                                    onOpenGameRoomWithRound(launch.gameType, launch.title, launch.roomUrl, launch.roomId, launch.roundNumber)
                                } else {
                                    onOpenGameRoom(launch.gameType, launch.title, launch.roomUrl, launch.roomId)
                                }
                            }
                        }) { Text("进入") }
                        TextButton(onClick = viewModel::consumePendingLaunch) { Text("取消") }
                    }
                }
            }
        }
        item(key = "games_total_scoreboard") {
            TotalScoreboardCard(
                roleName = state.roleName,
                avatarUrl = state.avatarUrl,
                isServiceReady = state.isOnline && state.isGamesServiceReady,
                userWins = state.totalUserWins,
                draws = state.totalDraws,
                companionWins = state.totalCompanionWins,
                totalMatches = state.totalMatches,
                canRollRandom = state.games.isNotEmpty(),
                onOpenSlotRoller = { showSlotRollerSheet = true },
            )
        }

        // 2b. Compact Pinyin Instant Search Capsule (covers all 107 games: 94 WebUI + 13 Daily Chat)
        if (state.totalCatalogCount > 12 || state.searchQuery.isNotBlank()) {
            item(key = "games_search_pill") {
                Surface(
                    shape = CircleShape,
                    color = colors.frostedCard,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (state.searchQuery.isBlank()) {
                                Text(
                                    text = "搜 ${state.totalCatalogCount} 款游戏（拼音首字母如 lrs / wzq / klmg）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = state.searchQuery,
                                onValueChange = viewModel::onSearchQueryChanged,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                                cursorBrush = SolidColor(colors.accentPrimary),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.searchQuery.isNotBlank()) {
                            IconButton(
                                onClick = viewModel::clearSearchQuery,
                                modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "清除搜索",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2c. Recently Played Quick-Launch Strip (backed by Room GameStatsDao.lastPlayedAtMs)
        if (state.recentlyPlayedGames.isNotEmpty() && state.searchQuery.isBlank()) {
            item(key = "games_recently_played") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "最近常玩",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.recentlyPlayedGames, key = { "recent_${it.gameType}" }) { recent ->
                            Surface(
                                onClick = { viewModel.launchGame(recent) },
                                shape = MaterialTheme.shapes.small,
                                color = colors.frostedCard,
                                border = BorderStroke(1.dp, colors.accentBorder),
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(text = recent.safeDisplayEmoji, fontSize = 15.sp)
                                    Text(
                                        text = recent.title,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Silky Scrollable 7-Category Botanical Pills (全部 · 棋类 · 策略桌游 · 扑克派对 · 街机竞技 · 推理合作 · 日常互动)
        item(key = "games_category_filters") {
            GameCategoryFilterRow(
                selected = state.selectedCategory,
                games = state.games,
                dailyChatCount = state.dailyChatGames.size,
                onSelect = viewModel::selectCategory,
            )
        }

        // 4. Airy Cancellable Room-Creation Progress Banner
        if (state.launchingGameType != null) {
            item(key = "games_launching_banner") {
                GlassCard(
                    containerColor = colors.accentSoft,
                    borderColor = colors.accentBorder,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                text = "正在为「${state.launchingGameTitle ?: "游戏"}」准备房间…",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Surface(
                                shape = CircleShape,
                                color = colors.frostedCard,
                                border = BorderStroke(1.dp, colors.accentBorder),
                            ) {
                                Text(
                                    text = "${state.launchingElapsedSeconds}s",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = colors.accentPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                )
                            }
                        }
                        state.busyHintMessage?.let { hint ->
                            Text(
                                text = hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            OutlinedButton(
                                onClick = viewModel::cancelGameLaunch,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, colors.accentBorder),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Text(
                                    text = "取消准备",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Airy Refined Error Banner (icon + warm plain Chinese on top, cleanly spaced action pills below)
        state.errorMessage?.let { err ->
            item(key = "games_error") {
                GlassCard(
                    containerColor = colors.coralAlertSoft,
                    borderColor = colors.coralAlertBorder,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colors.coralAlert,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(20.dp),
                            )
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = viewModel::clearError,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, colors.coralAlertBorder),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Text(
                                    text = "知道了",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (state.canRetryLastFailed) {
                                Button(
                                    onClick = viewModel::retryLastFailedGame,
                                    shape = MaterialTheme.shapes.small,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.accentPrimary,
                                        contentColor = colors.accentOnPrimary,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "重试",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Refined Game Cards with Bespoke + Procedural Botanical Badges + 13 Native Daily Chat Flip-Cards
        val hasAnyFilteredResult = state.filteredGames.isNotEmpty() || state.filteredDailyChatGames.isNotEmpty()
        if (!hasAnyFilteredResult) {
            item(key = "games_empty_state") {
                GlassCard(
                    containerColor = colors.frostedCard,
                    borderColor = colors.hairlineRim,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 20.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (state.searchQuery.isNotBlank()) {
                                "没有找到匹配「${state.searchQuery}」的小游戏"
                            } else if (state.games.isEmpty()) {
                                "电脑端暂未开启小游戏服务"
                            } else {
                                "当前分类下暂无可用游戏"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = if (state.searchQuery.isNotBlank()) {
                                "试试换个关键词或拼音首字母，或点右侧清除搜索"
                            } else {
                                "在电脑端安装并启用星光游戏伴侣后，这里会自动同步全部可玩游戏"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }

        if (state.selectedCategory == GameCategory.DAILY_CHAT && state.filteredDailyChatGames.isNotEmpty()) {
            item(key = "daily_chat_section_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (state.isDailyChatCepSupported) {
                            "日常轻互动翻牌（${state.filteredDailyChatGames.size} 款 · 实时同步）"
                        } else {
                            "日常轻互动（${state.filteredDailyChatGames.size} 款）"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                    )
                }
            }
            if (state.extensionsProbed && !state.isDailyChatCepSupported) {
                item(key = "daily_chat_cep_notice") {
                    DailyChatCepUnavailableNoticeCard(roleName = state.roleName)
                }
            }
            items(state.filteredDailyChatGames, key = { "daily_${it.spec.id}" }) { cardState ->
                DailyChatFlipCard(
                    cardState = cardState,
                    roleName = state.roleName,
                    isCepSupported = state.isDailyChatCepSupported,
                    extensionsProbed = state.extensionsProbed,
                    onTriggerPlay = { input -> viewModel.triggerDailyChatGame(cardState.spec, userInput = input) },
                    onTriggerAction = { action, input, params ->
                        viewModel.triggerDailyChatGame(
                            spec = cardState.spec,
                            userInput = input,
                            actionOverride = action,
                            extraParams = params,
                        )
                    },
                    onHaptic = viewModel::performHaptic,
                )
            }
        }

        items(state.filteredGames, key = { it.gameType }) { game ->
            val isLaunching = state.launchingGameType == game.gameType
            val userWins = game.stats?.userWins ?: 0
            val companionWins = game.stats?.companionWins ?: 0
            val draws = game.stats?.draws ?: 0

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .botanicalPulseHighlight(
                        active = highlightedGameId == game.gameType,
                        cornerRadius = BotanicalRadius.GlassCard,
                    ),
            ) {
                GameCatalogCard(
                    game = game,
                    roleName = state.roleName,
                    userWins = userWins,
                    companionWins = companionWins,
                    draws = draws,
                    isLaunching = isLaunching,
                    onClick = { viewModel.launchGame(game) },
                    onOpenOptions = { optionsSheetGame = game },
                )
            }
        }

        if (state.selectedCategory == GameCategory.ALL && state.filteredDailyChatGames.isNotEmpty()) {
            item(key = "daily_chat_all_header") {
                Text(
                    text = if (state.isDailyChatCepSupported) {
                        "日常轻互动（${state.filteredDailyChatGames.size} 款 · 实时同步翻牌）"
                    } else {
                        "日常轻互动（${state.filteredDailyChatGames.size} 款 · 聊天互动）"
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.warmLamp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (state.extensionsProbed && !state.isDailyChatCepSupported) {
                item(key = "daily_chat_all_cep_notice") {
                    DailyChatCepUnavailableNoticeCard(roleName = state.roleName)
                }
            }
            items(state.filteredDailyChatGames, key = { "daily_all_${it.spec.id}" }) { cardState ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .botanicalPulseHighlight(
                            active = highlightedGameId == "daily_${cardState.spec.id}",
                            cornerRadius = BotanicalRadius.GlassCard,
                        ),
                ) {
                    DailyChatFlipCard(
                        cardState = cardState,
                        roleName = state.roleName,
                        isCepSupported = state.isDailyChatCepSupported,
                        extensionsProbed = state.extensionsProbed,
                        onTriggerPlay = { input -> viewModel.triggerDailyChatGame(cardState.spec, userInput = input) },
                        onTriggerAction = { action, input, params ->
                            viewModel.triggerDailyChatGame(
                                spec = cardState.spec,
                                userInput = input,
                                actionOverride = action,
                                extraParams = params,
                            )
                        },
                        onHaptic = viewModel::performHaptic,
                    )
                }
            }
        }
    }

    if (showSlotRollerSheet) {
        StarlightSlotRollerSheet(
            games = state.games,
            roleName = state.roleName,
            onHaptic = viewModel::performHaptic,
            onLaunchGame = { picked -> viewModel.launchGame(picked) },
            onDismiss = { showSlotRollerSheet = false },
        )
    }

    optionsSheetGame?.let { target ->
        GameLaunchOptionsSheet(
            game = target,
            roleName = state.roleName,
            onConfirmLaunch = { side, difficulty, aiFill ->
                viewModel.launchGame(target, side = side, difficulty = difficulty, aiFill = aiFill)
            },
            onDismiss = { optionsSheetGame = null },
        )
    }
}

@Composable
private fun TotalScoreboardCard(
    roleName: String,
    avatarUrl: String,
    isServiceReady: Boolean,
    userWins: Int,
    draws: Int,
    companionWins: Int,
    totalMatches: Int,
    canRollRandom: Boolean = false,
    onOpenSlotRoller: () -> Unit = {},
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        containerColor = colors.frostedCardStrong,
        borderColor = colors.accentBorder,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompanionAvatar(
                    avatarUrl = avatarUrl,
                    roleName = roleName,
                    isPaired = isServiceReady,
                    fallbackIconSize = 18.dp,
                    initialStyle = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.size(38.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "默契总战绩",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = if (totalMatches > 0) "本机已记录 $totalMatches 场对局" else "胜负战绩自动保存在本机",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = if (isServiceReady) colors.accentSoft else colors.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (isServiceReady) colors.accentBorder else colors.hairlineRim,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isServiceReady) colors.success else colors.textTertiary),
                        )
                        Text(
                            text = if (isServiceReady) "在线" else "待连接",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = if (isServiceReady) colors.accentPrimary else colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ScoreboardStatCell(
                    label = "我赢了",
                    value = userWins,
                    valueColor = colors.accentPrimary,
                    modifier = Modifier.weight(1f),
                )
                ScoreboardStatCell(
                    label = "平局",
                    value = draws,
                    valueColor = colors.warmLamp,
                    modifier = Modifier.weight(1f),
                )
                ScoreboardStatCell(
                    label = "${roleName}赢",
                    value = companionWins,
                    valueColor = colors.coralAlert,
                    modifier = Modifier.weight(1f),
                )
            }

            if (canRollRandom) {
                Surface(
                    onClick = onOpenSlotRoller,
                    shape = MaterialTheme.shapes.small,
                    color = colors.warmLampSoft,
                    border = BorderStroke(1.dp, colors.warmLampBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = colors.warmLamp,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "✦ 星穹随机摇一局",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.warmLamp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreboardStatCell(
    label: String,
    value: Int,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
            ),
            color = valueColor,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GameCategoryFilterRow(
    selected: GameCategory,
    games: List<GameCatalogItem>,
    dailyChatCount: Int,
    onSelect: (GameCategory) -> Unit,
) {
    val colors = BotanicalTheme.colors
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(GameCategory.entries, key = { it.name }) { cat ->
            val isSelected = cat == selected
            val count = when (cat) {
                GameCategory.ALL -> games.size + dailyChatCount
                GameCategory.DAILY_CHAT -> dailyChatCount
                else -> games.count { it.category == cat }
            }
            val labelText = if (count > 0 && cat != GameCategory.ALL) "${cat.label} $count" else cat.label
            Surface(
                onClick = { onSelect(cat) },
                shape = CircleShape,
                color = if (isSelected) colors.accentPrimary else colors.frostedCard,
                border = BorderStroke(
                    1.dp,
                    if (isSelected) colors.accentPrimary else colors.hairlineRim,
                ),
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (isSelected) colors.accentOnPrimary else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun GameCatalogCard(
    game: GameCatalogItem,
    roleName: String,
    userWins: Int,
    companionWins: Int,
    draws: Int,
    isLaunching: Boolean,
    onClick: () -> Unit,
    onOpenOptions: (() -> Unit)? = null,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            GameEmblemBadge(
                gameKind = game.canonicalKind,
                category = game.category,
                emoji = game.safeDisplayEmoji,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = game.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = colors.accentSoft,
                        border = BorderStroke(0.75.dp, colors.accentBorder),
                    ) {
                        Text(
                            text = game.categoryTag,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
                        )
                    }
                }

                Text(
                    text = game.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(1.dp))

                // Never-truncated compact score pill + optional multiplayer/AI-fill micro badge
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NeverTruncatedScorePill(
                        userWins = userWins,
                        partnerName = roleName,
                        companionWins = companionWins,
                        draws = draws,
                    )
                    val modeBadge = when {
                        game.aiFill && game.maxPlayers > 2 -> "${game.minPlayers}-${game.maxPlayers}人·AI补位"
                        game.supportsCoop -> "协作"
                        else -> ""
                    }
                    if (modeBadge.isNotBlank()) {
                        Text(
                            text = modeBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (onOpenOptions != null && !isLaunching) {
                Surface(
                    onClick = onOpenOptions,
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                ) {
                    Box(
                        modifier = Modifier.padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "开局选项",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Tactile Emerald Start CTA Pill
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colors.accentPrimary,
                contentColor = colors.accentOnPrimary,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (isLaunching) {
                        CircularProgressIndicator(
                            color = colors.accentOnPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "开始${game.title}",
                            tint = colors.accentOnPrimary,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = "开局",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = colors.accentOnPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Displays both win counts inside a crisp pill so BOTH score numbers are mathematically
 * guaranteed NEVER to be clipped by `…` regardless of partner name length.
 */
@Composable
private fun NeverTruncatedScorePill(
    userWins: Int,
    partnerName: String,
    companionWins: Int,
    draws: Int,
) {
    val colors = BotanicalTheme.colors
    val cleanName = partnerName.trim().ifBlank { "伙伴" }
    Surface(
        shape = CircleShape,
        color = colors.surfaceElevated,
        border = BorderStroke(0.75.dp, colors.hairlineRim),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (cleanName.length <= 3) {
                Text(
                    text = GameRoomBridge.formatCompactScorePill(
                        userWins = userWins,
                        partnerName = cleanName,
                        companionWins = companionWins,
                        draws = draws,
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = colors.accentPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
            } else {
                // Front-load both score digits so they are NEVER truncated even for long names!
                Text(
                    text = "我 $userWins : $companionWins",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = colors.accentPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = cleanName,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (draws > 0) {
                    Text(
                        text = "· 平$draws",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.textTertiary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
