package com.companion.space.feature.together

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.ReaderFontChoice
import com.companion.space.core.model.ReaderLineSpacing
import com.companion.space.core.model.ReaderPaperTheme
import com.companion.space.core.network.ServerNovelBook
import com.companion.space.core.network.ServerNovelTocItem
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.CompanionSwitch
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.CircleShape
import com.companion.space.ui.theme.BotanicalRadius

private data class ReaderPaperColors(
    val background: Color,
    val surface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val border: Color,
)

private fun readerPaperColors(theme: ReaderPaperTheme): ReaderPaperColors = when (theme) {
    ReaderPaperTheme.XUAN_PAPER -> ReaderPaperColors(
        background = Color(0xFFF8F4EA),
        surface = Color(0xFFFDFBF5),
        textPrimary = Color(0xFF24211C),
        textSecondary = Color(0xFF5D564B),
        border = Color(0xFFE5DEC9),
    )
    ReaderPaperTheme.WARM_APRICOT -> ReaderPaperColors(
        background = Color(0xFFF5E9D3),
        surface = Color(0xFFFAF2E3),
        textPrimary = Color(0xFF2E2419),
        textSecondary = Color(0xFF675442),
        border = Color(0xFFE1CFAF),
    )
    ReaderPaperTheme.PINE_GREEN -> ReaderPaperColors(
        background = Color(0xFFE7F0E6),
        surface = Color(0xFFF2F7F1),
        textPrimary = Color(0xFF1C2B22),
        textSecondary = Color(0xFF476052),
        border = Color(0xFFC8DEC9),
    )
    ReaderPaperTheme.NIGHT_INK -> ReaderPaperColors(
        background = Color(0xFF121715),
        surface = Color(0xFF19221E),
        textPrimary = Color(0xFFDFE7E2),
        textSecondary = Color(0xFF9EB0A6),
        border = Color(0xFF283730),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReadTogetherScreen(
    initialBookId: Long? = null,
    initialRoomUrl: String? = null,
    onNavigateBack: () -> Unit,
    viewModel: ReadTogetherViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val appColors = BotanicalTheme.colors
    val paper = readerPaperColors(state.paperTheme)
    val scope = rememberCoroutineScope()

    var showChatDrawer by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showReaderSettingsSheet by remember { mutableStateOf(false) }
    var hasExited by remember { mutableStateOf(false) }

    fun performExit() {
        if (hasExited) return
        hasExited = true
        onNavigateBack()
    }

    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        enabled = !hasExited,
        state = backVisualState,
    ) {
        when {
            showChatDrawer -> showChatDrawer = false
            showTocSheet -> showTocSheet = false
            showReaderSettingsSheet -> showReaderSettingsSheet = false
            state.isReaderOpen -> viewModel.closeReaderToShelf()
            else -> performExit()
        }
    }

    val readerListState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalBook(uri)
        }
    }

    LaunchedEffect(initialRoomUrl, initialBookId) {
        if (!initialRoomUrl.isNullOrBlank() || initialBookId == null) {
            viewModel.startNovelSessionIfNeeded(initialRoomUrl)
        }
    }

    LaunchedEffect(initialBookId) {
        if (initialBookId != null && initialBookId > 0L) {
            viewModel.openBookById(initialBookId)
        }
    }

    val readingTarget = state.activeLocalBook?.id?.let { "local:$it" }
        ?: state.activeServerBook?.id?.let { "room:$it" }
    LaunchedEffect(readingTarget, state.chapterIndex, state.jumpToParagraphTarget) {
        if (!state.isReaderOpen) return@LaunchedEffect
        val paragraphs = state.activeParagraphs
        val target = state.jumpToParagraphTarget
        if (target != null) {
            readerListState.scrollToItem(if (target == 0) 0 else target + 1)
            viewModel.consumeJumpTarget()
            return@LaunchedEffect
        }
        snapshotFlow { readerListState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { index ->
                val paragraph = index - 1
                if (paragraph in paragraphs.indices) viewModel.onVisibleParagraphChanged(paragraph)
            }
    }

    LaunchedEffect(state.isReaderOpen, state.autoScrollEnabled, showChatDrawer, showReaderSettingsSheet, showTocSheet) {
        if (state.isReaderOpen && state.autoScrollEnabled && !showChatDrawer && !showReaderSettingsSheet && !showTocSheet) {
            while (true) {
                delay(45L)
                readerListState.scrollBy(2.2f)
            }
        }
    }

    // Acquire focus for volume-key page turn when enabled
    LaunchedEffect(state.isReaderOpen, state.volumeKeyPageTurn) {
        if (state.isReaderOpen && state.volumeKeyPageTurn) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val rootBg = if (state.isReaderOpen) paper.background else appColors.background
    val rootInk = if (state.isReaderOpen) paper.textPrimary else appColors.textPrimary
    val rootSubInk = if (state.isReaderOpen) paper.textSecondary else appColors.textSecondary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(rootBg)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (state.isReaderOpen && state.volumeKeyPageTurn && keyEvent.type == KeyEventType.KeyDown) {
                    when (keyEvent.key) {
                        Key.VolumeDown -> {
                            scope.launch { readerListState.scrollBy(480f) }
                            true
                        }
                        Key.VolumeUp -> {
                            scope.launch { readerListState.scrollBy(-480f) }
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = {
                        if (state.isReaderOpen) {
                            viewModel.closeReaderToShelf()
                        } else {
                            performExit()
                        }
                    },
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = rootInk)
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = state.activeBookTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = rootInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            state.reconnectingInSeconds != null -> "共读连接中断 · ${state.reconnectingInSeconds} 秒后恢复"
                            state.isReaderOpen && state.isWsConnected -> "无剧透伴读已同步 · 点击段落可引用讨论"
                            state.isReaderOpen -> "离线阅读模式 · 点段落可随时记下问题"
                            state.isConnectingRoom -> "正在连接云端共读书架…"
                            state.isWsConnected -> "云端共读已连接 · 随时一起翻阅"
                            else -> "支持云端书架同步与本机 .txt / .epub 导入"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.reconnectingInSeconds != null) appColors.coralAlert else rootSubInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (state.isReaderOpen) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showTocSheet = true }) {
                            Icon(Icons.Rounded.List, contentDescription = "章节目录", tint = rootInk)
                        }
                        IconButton(onClick = { showReaderSettingsSheet = true }) {
                            Icon(Icons.Rounded.Tune, contentDescription = "排版与主题", tint = rootInk)
                        }
                        IconButton(onClick = { showChatDrawer = true }) {
                            Icon(Icons.Rounded.Forum, contentDescription = "一起聊抽屉", tint = appColors.accentPrimary)
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = viewModel::refreshNovelRoomAndLibrary) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新书架", tint = rootInk)
                        }
                        IconButton(
                            onClick = {
                                documentPickerLauncher.launch(
                                    arrayOf("text/plain", "application/epub+zip", "application/octet-stream"),
                                )
                            },
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "导入电子书", tint = appColors.accentPrimary)
                        }
                    }
                }
            }

            // Reconnect countdown bar
            AnimatedVisibility(visible = state.reconnectingInSeconds != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = MaterialTheme.shapes.small,
                    color = appColors.coralAlertSoft,
                    border = BorderStroke(1.dp, appColors.coralAlertBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "连接中断 · ${state.reconnectingInSeconds ?: 0} 秒后自动恢复",
                            style = MaterialTheme.typography.labelLarge,
                            color = appColors.coralAlert,
                        )
                        TextButton(
                            onClick = viewModel::reconnectNow,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("立即重连", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            state.statusMessage?.let { msg ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = MaterialTheme.shapes.small,
                    color = appColors.accentSoft,
                    border = BorderStroke(1.dp, appColors.accentBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = appColors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = viewModel::clearStatusMessage,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("知道了", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (!state.isReaderOpen) {
                UnifiedBookshelfView(
                    state = state,
                    onSelectTab = viewModel::selectShelfTab,
                    onSearchChange = viewModel::updateSearchQuery,
                    onOpenServerBook = viewModel::openServerBook,
                    onOpenLocalBook = viewModel::openLocalBook,
                    onImportClick = {
                        documentPickerLauncher.launch(
                            arrayOf("text/plain", "application/epub+zip", "application/octet-stream"),
                        )
                    },
                    onRefreshCloud = viewModel::refreshNovelRoomAndLibrary,
                )
            } else {
                // Active Reader Body (swipe-left opens "一起聊" side chat drawer!)
                val textFontFamily = when (state.fontChoice) {
                    ReaderFontChoice.SERIF -> FontFamily.Serif
                    ReaderFontChoice.SANS -> FontFamily.SansSerif
                    ReaderFontChoice.SYSTEM -> FontFamily.Default
                }
                val paragraphs = state.activeParagraphs
                val toc = state.activeToc

                LazyColumn(
                    state = readerListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            var dragAccum = 0f
                            detectHorizontalDragGestures(
                                onDragEnd = { dragAccum = 0f },
                                onHorizontalDrag = { _, dragAmount ->
                                    dragAccum += dragAmount
                                    if (dragAccum < -90f) {
                                        showChatDrawer = true
                                        dragAccum = 0f
                                    }
                                },
                            )
                        },
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item(key = "chapter_header") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = state.activeChapterTitle.ifBlank { "第 ${state.chapterIndex + 1} 章" },
                                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = textFontFamily),
                                color = paper.textPrimary,
                            )
                            if (state.activeLocalBook != null && !state.activeLocalBook!!.syncedToServer) {
                                OutlinedButton(
                                    onClick = viewModel::syncActiveLocalBookToCloud,
                                    enabled = !state.isSyncingBook,
                                    shape = MaterialTheme.shapes.small,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    if (state.isSyncingBook) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("上传整本到小屋书架")
                                }
                            }
                        }
                    }

                    itemsIndexed(paragraphs, key = { idx, _ -> "p_${state.chapterIndex}_$idx" }) { idx, paragraph ->
                        val isQuoted = state.quotedParagraphIndex == idx
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(
                                    if (isQuoted) appColors.accentSoft.copy(alpha = 0.45f) else Color.Transparent,
                                )
                                .combinedClickable(
                                    onClick = {
                                        viewModel.selectParagraphToQuote(paragraph, idx)
                                        showChatDrawer = true
                                    },
                                    onLongClick = {
                                        viewModel.selectParagraphToQuote(paragraph, idx)
                                        showChatDrawer = true
                                    },
                                )
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = paragraph,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontFamily = textFontFamily,
                                    fontSize = state.fontSizeSp.sp,
                                    lineHeight = (state.fontSizeSp * state.lineSpacing.multiplier).sp,
                                ),
                                color = paper.textPrimary,
                            )
                        }
                    }

                    item(key = "chapter_footer") {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.selectChapter(state.chapterIndex - 1) },
                                enabled = state.chapterIndex > 0,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp),
                            ) {
                                Icon(Icons.Rounded.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("上一章", maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = { viewModel.selectChapter(state.chapterIndex + 1) },
                                enabled = toc.isEmpty() || state.chapterIndex < toc.lastIndex,
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = appColors.accentPrimary,
                                    contentColor = appColors.accentOnPrimary,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp),
                            ) {
                                Text("下一章", maxLines = 1, softWrap = false)
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                    }
                }

                // Bottom reader quick status bar
                Surface(
                    color = paper.surface,
                    border = BorderStroke(1.dp, paper.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "第 ${state.chapterIndex + 1} / ${toc.size.coerceAtLeast(1)} 章 · 第 ${state.paragraphIndex + 1}/${paragraphs.size.coerceAtLeast(1)} 段",
                            style = MaterialTheme.typography.labelMedium,
                            color = paper.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { showChatDrawer = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Rounded.Forum, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("一起聊", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        // Optional Warm Eye-Care Filter Overlay (non-blocking visual tint)
        if (state.isReaderOpen && state.eyeCareFilter) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x22FFAC41)),
            )
        }

        // Swipe-left / Toggleable "一起聊" Spoiler-Free Side Chat Drawer
        AnimatedVisibility(
            visible = showChatDrawer && state.isReaderOpen,
            enter = slideInHorizontally(initialOffsetX = { it }),
            exit = slideOutHorizontally(targetOffsetX = { it }),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66000000))
                        .clickable { showChatDrawer = false },
                )
                ReaderSideChatDrawer(
                    state = state,
                    onSendChat = viewModel::sendReaderChat,
                    onClearQuote = viewModel::clearQuote,
                    onJumpToParagraph = { idx ->
                        viewModel.requestJumpToParagraph(idx)
                        showChatDrawer = false
                    },
                    onClose = { showChatDrawer = false },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxWidth(0.86f)
                        .fillMaxHeight(),
                )
            }
        }
    }

    if (showTocSheet && state.isReaderOpen) {
        ReaderTocSheet(
            chapters = state.activeToc,
            currentChapterIndex = state.chapterIndex,
            onSelectChapter = { idx ->
                showTocSheet = false
                viewModel.selectChapter(idx)
            },
            onDismiss = { showTocSheet = false },
        )
    }

    if (showReaderSettingsSheet && state.isReaderOpen) {
        ReaderTypographySettingsSheet(
            state = state,
            onAdjustFontSize = viewModel::adjustFontSize,
            onSelectLineSpacing = viewModel::setLineSpacing,
            onSelectFontChoice = viewModel::setFontChoice,
            onSelectPaperTheme = viewModel::setPaperTheme,
            onToggleEyeCare = viewModel::setEyeCareFilter,
            onToggleAutoScroll = viewModel::setAutoScroll,
            onToggleVolumeKey = viewModel::setVolumeKeyPageTurn,
            onDismiss = { showReaderSettingsSheet = false },
        )
    }
}

@Composable
private fun UnifiedBookshelfView(
    state: ReadTogetherUiState,
    onSelectTab: (BookshelfTab) -> Unit,
    onSearchChange: (String) -> Unit,
    onOpenServerBook: (ServerNovelBook) -> Unit,
    onOpenLocalBook: (LocalBookRecord) -> Unit,
    onImportClick: () -> Unit,
    onRefreshCloud: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "shelf_tabs") {
            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem(BookshelfTab.CLOUD, BookshelfTab.CLOUD.label, Icons.Rounded.CloudDone),
                    SegmentedTabItem(BookshelfTab.LOCAL, BookshelfTab.LOCAL.label, Icons.Rounded.FolderOpen),
                ),
                selectedValue = state.shelfTab,
                onSelect = onSelectTab,
            )
        }

        if (state.shelfTab == BookshelfTab.CLOUD) {
            item(key = "cloud_search") {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("搜索云端书架书名或作者…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (state.isConnectingRoom) {
                item(key = "cloud_loading") {
                    GlassCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("正在连接云端共读书库…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            } else if (state.filteredServerBooks.isEmpty()) {
                item(key = "cloud_empty") {
                    GlassCard(containerColor = colors.frostedCardStrong) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = if (state.isWsConnected) "云端书架还没有书籍" else "尚未连接到云端书架",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "可在「本机导入」上传 .txt 或 .epub 电子书至云端，和${state.roleName}同步无剧透共读。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(onClick = onRefreshCloud, shape = MaterialTheme.shapes.small) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("刷新云端", maxLines = 1, softWrap = false)
                                }
                                Button(onClick = onImportClick, shape = MaterialTheme.shapes.small) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("导入电子书", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            } else {
                items(state.filteredServerBooks, key = { "srv_${it.id}" }) { book ->
                    GlassCard(onClick = { onOpenServerBook(book) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(colors.accentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.AutoStories, contentDescription = null, tint = colors.accentPrimary)
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = book.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        if (book.author.isNotBlank()) append("${book.author} · ")
                                        if (book.chapterCount > 0) append("共 ${book.chapterCount} 章") else append("云端共读书目")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textTertiary)
                        }
                    }
                }
            }
        } else {
            item(key = "local_import_btn") {
                Button(
                    onClick = onImportClick,
                    enabled = !state.isImporting,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    if (state.isImporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.accentOnPrimary,
                        )
                    } else {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("导入本机电子书 (.txt / .epub)", maxLines = 1, softWrap = false)
                }
            }

            if (state.localBooks.isEmpty()) {
                item(key = "local_empty") {
                    GlassCard {
                        Text(
                            text = "暂无本机导入的电子书。选择手机中的 .txt 或 .epub 文件即可开始离线阅读，也可一键同步到云端书架。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else {
                items(state.localBooks, key = { "loc_${it.id}" }) { book ->
                    GlassCard(onClick = { onOpenLocalBook(book) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(colors.warmLampSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.AutoStories, contentDescription = null, tint = colors.warmLamp)
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = book.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (book.syncedToServer) "已同步云端 · ${book.chapterTitle.ifBlank { "准备阅读" }}"
                                    else "仅在本机 · ${book.chapterTitle.ifBlank { "准备阅读" }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textTertiary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderSideChatDrawer(
    state: ReadTogetherUiState,
    onSendChat: (String, () -> Unit) -> Unit,
    onClearQuote: () -> Unit,
    onJumpToParagraph: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    var input by remember { mutableStateOf("") }
    val chatListState = rememberLazyListState()

    LaunchedEffect(state.chatMessages.size, state.streamingReply) {
        if (state.chatMessages.isNotEmpty()) {
            runCatching { chatListState.animateScrollToItem(state.chatMessages.lastIndex) }
        }
    }

    Surface(
        modifier = modifier,
        color = colors.frostedCard,
        contentColor = colors.textPrimary,
        shadowElevation = 8.dp,
        shape = BotanicalRadius.SideSheetStartShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "和${state.roleName}一起聊",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                    Surface(
                        shape = CircleShape,
                        color = colors.accentSoft,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "无剧透护栏 · 仅讨论已读进度",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭伴读抽屉", tint = colors.textSecondary)
                }
            }

            HorizontalDivider(color = colors.hairlineRim)

            // Quoted paragraph preview + quick chips ("展开说说", "跳到这段")
            state.quotedParagraph?.let { quote ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.accentBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FormatQuote,
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "已引用段落",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.accentPrimary,
                                )
                            }
                            IconButton(onClick = onClearQuote, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "取消引用", modifier = Modifier.size(15.dp))
                            }
                        }
                        Text(
                            text = quote,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AssistChip(
                                enabled = state.isWsConnected && !state.isSendingChat,
                            onClick = { onSendChat("展开说说这一段吧") {} },
                                label = { Text("展开说说", maxLines = 1, softWrap = false) },
                            )
                            state.quotedParagraphIndex?.let { idx ->
                                AssistChip(
                                    onClick = { onJumpToParagraph(idx) },
                                    label = { Text("跳到这段", maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                    }
                }
            }

            // Chat messages list
            LazyColumn(
                state = chatListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.chatMessages.isEmpty() && state.streamingReply.isBlank()) {
                    item(key = "empty_chat") {
                        Text(
                            text = "点选书页中的任意段落，或直接在下方聊聊当前剧情。${state.roleName}会严格遵守无剧透护栏，只围绕你已读到的位置陪你讨论。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                items(state.chatMessages, key = { it.id }) { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.fromCompanion) Arrangement.Start else Arrangement.End,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .clip(MaterialTheme.shapes.small)
                                .background(if (msg.fromCompanion) colors.surfaceElevated else colors.accentSoft)
                                .border(
                                    1.dp,
                                    if (msg.fromCompanion) colors.hairlineRim else colors.accentBorder,
                                    MaterialTheme.shapes.small,
                                )
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (!msg.quotedParagraph.isNullOrBlank()) {
                                Text(
                                    text = "「${msg.quotedParagraph.take(48)}…」",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textTertiary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = if (msg.fromCompanion) "${state.roleName}：${msg.text}" else msg.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                            )
                        }
                    }
                }
                if (state.streamingReply.isNotBlank()) {
                    item(key = "streaming_bubble") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .clip(MaterialTheme.shapes.small)
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small)
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "${state.roleName}：${state.streamingReply}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                            )
                        }
                    }
                }
            }

            // Input bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("聊聊看到这里的感受…") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        val clean = input.trim()
                        if (clean.isNotBlank() || !state.quotedParagraph.isNullOrBlank()) {
                            onSendChat(clean) { if (input.trim() == clean) input = "" }
                        }
                    },
                    enabled = state.isWsConnected && !state.isSendingChat && (input.isNotBlank() || !state.quotedParagraph.isNullOrBlank()),
                ) {
                    if (state.isSendingChat) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Send, contentDescription = "发送", tint = colors.accentPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderTocSheet(
    chapters: List<ServerNovelTocItem>,
    currentChapterIndex: Int,
    onSelectChapter: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("章节目录（共 ${chapters.size} 章）", style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(chapters, key = { it.index }) { ch ->
                    val active = ch.index == currentChapterIndex
                    Surface(
                        onClick = { onSelectChapter(ch.index) },
                        shape = MaterialTheme.shapes.small,
                        color = if (active) colors.accentSoft else colors.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) colors.accentBorder else colors.hairlineRim),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = ch.title,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (active) colors.accentPrimary else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ReaderTypographySettingsSheet(
    state: ReadTogetherUiState,
    onAdjustFontSize: (Float) -> Unit,
    onSelectLineSpacing: (ReaderLineSpacing) -> Unit,
    onSelectFontChoice: (ReaderFontChoice) -> Unit,
    onSelectPaperTheme: (ReaderPaperTheme) -> Unit,
    onToggleEyeCare: (Boolean) -> Unit,
    onToggleAutoScroll: (Boolean) -> Unit,
    onToggleVolumeKey: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("阅读排版与护眼设置", style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }

            // Font size
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("字号大小（${state.fontSizeSp.toInt()}sp）", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onAdjustFontSize(-1.5f) }, shape = MaterialTheme.shapes.small) {
                        Text("A-", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = { onAdjustFontSize(1.5f) }, shape = MaterialTheme.shapes.small) {
                        Text("A+", maxLines = 1, softWrap = false)
                    }
                }
            }

            // Line spacing
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("行距", style = MaterialTheme.typography.titleSmall)
                CompanionSegmentedBar(
                    items = ReaderLineSpacing.entries.map { SegmentedTabItem(it, it.label) },
                    selectedValue = state.lineSpacing,
                    onSelect = onSelectLineSpacing,
                )
            }

            // Font choice
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("字体样式", style = MaterialTheme.typography.titleSmall)
                CompanionSegmentedBar(
                    items = ReaderFontChoice.entries.map { SegmentedTabItem(it, it.label) },
                    selectedValue = state.fontChoice,
                    onSelect = onSelectFontChoice,
                )
            }

            // 4 Paper themes
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("护眼纸纹主题", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReaderPaperTheme.entries.forEach { theme ->
                        val p = readerPaperColors(theme)
                        val selected = state.paperTheme == theme
                        Surface(
                            onClick = { onSelectPaperTheme(theme) },
                            shape = MaterialTheme.shapes.small,
                            color = p.background,
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) colors.accentPrimary else p.border,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = theme.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = p.textPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.hairlineRim)

            // Eye-care tint, Auto-scroll, Volume-key page turn
            ReaderSettingSwitchRow(
                title = "护眼暖光滤镜",
                subtitle = "叠加柔和暖色滤镜，减轻夜间长阅读疲惫",
                checked = state.eyeCareFilter,
                onCheckedChange = onToggleEyeCare,
            )
            ReaderSettingSwitchRow(
                title = "自动滚屏",
                subtitle = "开启后书页将以舒缓速度自动向下滚动",
                checked = state.autoScrollEnabled,
                onCheckedChange = onToggleAutoScroll,
            )
            ReaderSettingSwitchRow(
                title = "音量键翻页",
                subtitle = "阅读时按音量上下键即可单手翻页",
                checked = state.volumeKeyPageTurn,
                onCheckedChange = onToggleVolumeKey,
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ReaderSettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        CompanionSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
