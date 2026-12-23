package com.companion.space.feature.notebook

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.PostcardMemoryItem
import com.companion.space.feature.home.AnniversaryCountdownMath
import com.companion.space.feature.home.AnniversaryManagerSheet
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.shape.CircleShape

internal fun noteCardSharedKey(noteId: Long): String = "note_card_$noteId"
internal fun notePhotoSharedKey(noteId: Long): String = "note_photo_$noteId"

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun NotebookScreen(
    onNavigateBack: () -> Unit,
    onOpenNoteEditor: (noteId: Long) -> Unit,
    isPrimaryTab: Boolean = false,
    onOpenMomentSnap: () -> Unit = {},
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    viewModel: NotebookViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    var pendingDeleteEntry by remember { mutableStateOf<DiaryEntry?>(null) }

    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        enabled = !isPrimaryTab,
        state = backVisualState,
        onBack = onNavigateBack,
    )

    // Full-screen pushed「时光手记」frees +72dp viewport over bottom-nav placement.
    val fabModifier = if (isPrimaryTab) {
        Modifier.padding(bottom = 82.dp)
    } else {
        Modifier
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .then(if (!isPrimaryTab) Modifier.predictiveBackGraphics(backTransform) else Modifier)
            .imePadding(),
        containerColor = Color.Transparent,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onOpenNoteEditor(-1L) },
                containerColor = colors.accentPrimary,
                contentColor = colors.accentOnPrimary,
                shape = MaterialTheme.shapes.medium,
                modifier = fabModifier,
                icon = { Icon(Icons.Rounded.EditNote, contentDescription = null) },
                text = {
                    Text(
                        text = "写手记",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(colors.backgroundAccent, colors.background),
                    ),
                )
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(bottom = innerPadding.calculateBottomPadding()),
        ) {
            // Top Bar (adapts gracefully between primary「时光」Tab and standalone pushed route)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (isPrimaryTab) 16.dp else 8.dp,
                        end = 12.dp,
                        top = if (isPrimaryTab) 12.dp else 6.dp,
                        bottom = 6.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isPrimaryTab) {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = colors.textPrimary,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "时光手记",
                        style = if (isPrimaryTab) {
                            MaterialTheme.typography.headlineMedium
                        } else {
                            MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
                        },
                        color = colors.textPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = "共 ${state.allEntries.size} 篇手记 · ${state.anniversaries.size} 个纪念日 · 私密保存在本机",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                CompactActionPill(
                    text = "此刻",
                    leadingIcon = Icons.Rounded.CameraAlt,
                    onClick = onOpenMomentSnap,
                    containerColor = colors.warmLampSoft,
                    borderColor = colors.warmLampBorder,
                    contentColor = colors.warmLamp,
                )
                if (state.pendingSyncCount > 0) {
                    Surface(
                        onClick = viewModel::syncAllPending,
                        enabled = !state.isBatchSyncing,
                        shape = CircleShape,
                        color = if (state.isOnline) colors.accentPrimary else colors.warmLampSoft,
                        border = BorderStroke(
                            1.dp,
                            if (state.isOnline) colors.accentPrimary else colors.warmLampBorder,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (state.isBatchSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = if (state.isOnline) colors.accentOnPrimary else colors.warmLamp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.CloudUpload,
                                    contentDescription = "批量同步",
                                    tint = if (state.isOnline) colors.accentOnPrimary else colors.warmLamp,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Text(
                                text = "同步 ${state.pendingSyncCount}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (state.isOnline) colors.accentOnPrimary else colors.warmLamp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            // Live Search Bar
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::onSearchQueryChanged,
                placeholder = { Text("搜索标题、正文、标签或地点…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除搜索", modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )

            // Mood & Tag Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val hasAnyFilter = state.selectedMoodFilter != null ||
                    state.selectedTagFilter != null ||
                    state.showPendingOnly
                NotebookFilterPill(
                    label = "全部",
                    selected = !hasAnyFilter,
                    onClick = viewModel::clearFilters,
                )
                if (state.pendingSyncCount > 0 || state.showPendingOnly) {
                    NotebookFilterPill(
                        label = if (state.pendingSyncCount > 0) "待同步 (${state.pendingSyncCount})" else "已处理完 · 显示全部",
                        selected = state.showPendingOnly,
                        onClick = viewModel::togglePendingOnlyFilter,
                    )
                }
                DiaryEntry.MOOD_EMOJIS.forEach { mood ->
                    NotebookFilterPill(
                        label = mood,
                        selected = state.selectedMoodFilter == mood,
                        onClick = { viewModel.toggleMoodFilter(mood) },
                    )
                }
                state.availableTags.forEach { tag ->
                    NotebookFilterPill(
                        label = "#$tag",
                        selected = state.selectedTagFilter == tag,
                        onClick = { viewModel.toggleTagFilter(tag) },
                    )
                }
            }

            state.feedbackMessage?.let { msg ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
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

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 6.dp,
                    bottom = if (isPrimaryTab) 168.dp else 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Full「时光手记」experience always includes Anniversaries + Postcard/Moments Wall + Memory Summary
                item(key = "moments_anniversary_strip") {
                    AnniversaryStripSection(
                        anniversaries = state.anniversaries,
                        today = state.today,
                        onAddAnniversary = { viewModel.anniversaryEditor.open() },
                        onEditAnniversary = viewModel.anniversaryEditor::open,
                    )
                }

                if (state.recentMoments.isNotEmpty() || state.mapPostcards.isNotEmpty()) {
                    item(key = "moments_replay_wall") {
                        MomentReplayWallSection(
                            roleName = state.roleName,
                            moments = state.recentMoments,
                            postcards = state.mapPostcards,
                            onOpenMomentSnap = onOpenMomentSnap,
                        )
                    }
                }

                state.memorySummary?.takeIf { it.hasVisibleContent }?.let { memSummary ->
                    item(key = "companion_memory_summary") {
                        CompanionMemorySummaryCard(
                            roleName = state.roleName,
                            summary = memSummary,
                        )
                    }
                }

                if (state.visibleCount == 0) {
                    item(key = "empty_notebook_card") {
                        GlassCard(
                            containerColor = colors.frostedCardStrong,
                            modifier = Modifier.padding(top = 12.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoStories,
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(36.dp),
                                )
                                Text(
                                    text = if (state.allEntries.isEmpty()) "这本时光手记还是崭新的" else "没有找到匹配的手记",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = if (state.allEntries.isEmpty()) {
                                        "无论在线还是离线，都可以随时写下此刻的心情、拍张照片或留段语音，等你想分享时再一键发给${state.roleName}。"
                                    } else {
                                        "试试换个关键词，或清除上方的心情与标签筛选。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                } else {
                    if (state.pinnedEntries.isNotEmpty()) {
                        item(key = "section_pinned") {
                            NotebookSectionHeader(label = "置顶手记", count = state.pinnedEntries.size)
                        }
                        items(state.pinnedEntries, key = { "pin_${it.id}" }) { entry ->
                            NotebookEntryCard(
                                entry = entry,
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                                onClick = { onOpenNoteEditor(entry.id) },
                                onTogglePin = { viewModel.togglePin(entry) },
                                onRequestDelete = { pendingDeleteEntry = entry },
                            )
                        }
                    }

                    state.dateGroupedEntries.forEach { (dateLabel, entries) ->
                        item(key = "date_$dateLabel") {
                            NotebookSectionHeader(label = dateLabel, count = entries.size)
                        }
                        items(entries, key = { "note_${it.id}" }) { entry ->
                            NotebookEntryCard(
                                entry = entry,
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                                onClick = { onOpenNoteEditor(entry.id) },
                                onTogglePin = { viewModel.togglePin(entry) },
                                onRequestDelete = { pendingDeleteEntry = entry },
                            )
                        }
                    }
                }
            }
        }
    }

    AnniversaryManagerSheet(
        roleName = state.roleName,
        anniversaries = state.anniversaries,
        editor = viewModel.anniversaryEditor,
    )

    pendingDeleteEntry?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteEntry = null },
            title = { Text("删除这篇手记？") },
            text = { Text("删除后本机副本及附带媒体将被移除，无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteEntry(target)
                        pendingDeleteEntry = null
                    },
                ) {
                    Text("确认删除", color = colors.coralAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteEntry = null }) {
                    Text("保留")
                }
            },
        )
    }
}

@Composable
private fun AnniversaryStripSection(
    anniversaries: List<AnniversaryItem>,
    today: LocalDate,
    onAddAnniversary: () -> Unit,
    onEditAnniversary: (AnniversaryItem) -> Unit,
) {
    val colors = BotanicalTheme.colors
    val countdowns = remember(anniversaries, today) {
        anniversaries
            .mapNotNull { AnniversaryCountdownMath.toCountdown(it, today) }
            .sortedBy { it.daysUntil }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cake,
                    contentDescription = null,
                    tint = colors.warmLamp,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "纪念日倒数",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }
            CompactActionPill(
                text = "添加纪念日",
                leadingIcon = Icons.Rounded.Add,
                onClick = onAddAnniversary,
            )
        }

        if (countdowns.isEmpty()) {
            Surface(
                onClick = onAddAnniversary,
                shape = MaterialTheme.shapes.medium,
                color = colors.frostedCard,
                border = BorderStroke(1.dp, colors.hairlineRim),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("✨", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "记下相识纪念日或重要生日，首页与桌面卡片会温柔为你倒数",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(countdowns, key = { "ann_${it.item.id}_${it.item.title}" }) { cd ->
                    Surface(
                        onClick = { onEditAnniversary(cd.item) },
                        shape = MaterialTheme.shapes.medium,
                        color = if (cd.isToday) colors.warmLampSoft else colors.frostedCard,
                        border = BorderStroke(
                            1.dp,
                            if (cd.isToday) colors.warmLampBorder else colors.hairlineRim,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = cd.item.emoji.ifBlank { "✨" },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = cd.item.title,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${cd.formattedBadgeText} · ${cd.item.targetDateIso}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (cd.isToday) colors.warmLamp else colors.accentPrimary,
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
}

internal fun formatMemoryCategoryBreakdown(counts: Map<String, Int>): List<Pair<String, Int>> {
    if (counts.isEmpty()) return emptyList()
    val ordered = listOf(
        "profile" to "人物档案",
        "preference" to "喜好偏好",
        "relationship" to "彼此关系",
        "private_conversation" to "日常点滴",
        "other" to "其他记忆",
    )
    val result = mutableListOf<Pair<String, Int>>()
    val handledKeys = hashSetOf("total")
    for ((key, label) in ordered) {
        handledKeys.add(key)
        val count = counts[key] ?: 0
        if (count > 0) result += label to count
    }
    counts.entries
        .filter { (key, count) -> key !in handledKeys && count > 0 }
        .sortedByDescending { it.value }
        .forEach { (key, count) ->
            result += key to count
        }
    return result
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompanionMemorySummaryCard(
    roleName: String,
    summary: CompanionMemorySummary,
) {
    val colors = BotanicalTheme.colors
    val categoryBreakdown = remember(summary.counts) { formatMemoryCategoryBreakdown(summary.counts) }
    val visibleHighlights = remember(summary.highlights) {
        summary.highlights.filter { it.displayText.isNotBlank() }.take(3)
    }

    GlassCard(
        containerColor = colors.frostedCard,
        contentPadding = PaddingValues(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = null,
                        tint = colors.warmLamp,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "${roleName}记得的小事",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                }
                if (summary.totalMemories != null) {
                    Text(
                        text = "共 ${summary.totalMemories} 条记忆",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                }
            }

            if (summary.summary.isNotBlank()) {
                Text(
                    text = summary.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (categoryBreakdown.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    categoryBreakdown.forEach { (label, count) ->
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.hairlineRim),
                        ) {
                            Text(
                                text = "$label $count",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            visibleHighlights.forEach { item ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (item.title.isNotBlank() && item.content.isNotBlank()) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = item.displayText,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.dateLabel.isNotBlank()) {
                            Text(
                                text = item.dateLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textTertiary,
                            )
                        }
                    }
                }
            }

            if (summary.summary.isBlank() && visibleHighlights.isEmpty()) {
                Text(
                    text = "记忆正文仅保存在电脑端「牢记」记忆库中，手机端仅展示隐私脱敏后的分类统计。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

/**
 * Decision 4 #4: Botanical Warm Paper Audio Postcard 3D Flip-Wall inside「时光手记」
 * uniting local Moment snaps (photo/voice/note) and claimed Map Postcards into tactile Polaroid cards.
 */
@Composable
private fun MomentReplayWallSection(
    roleName: String,
    moments: List<MomentHistoryRecord>,
    postcards: List<PostcardMemoryItem> = emptyList(),
    onOpenMomentSnap: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val formatter = remember { SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()) }
    val unifiedCards = remember(moments, postcards) {
        val fromPostcards = postcards.map { pc ->
            pc.copy(
                id = pc.id.ifBlank { "pc_${pc.pinId}_${pc.createdAtMs}" },
            )
        }
        val fromMoments = moments.map { rec ->
            PostcardMemoryItem(
                id = "mom_${rec.id}_${rec.momentId}",
                pinId = rec.momentId,
                title = when (rec.kind.lowercase()) {
                    "voice", "audio" -> "语音瞬间"
                    "photo", "image" -> "此刻留影"
                    else -> "轻语片段"
                },
                caption = rec.caption,
                city = rec.locationLabel.substringBefore('·').trim(),
                locationLabel = rec.locationLabel,
                weatherLabel = "",
                imageUrl = "",
                audioUrl = "",
                createdAtMs = rec.createdAtMs,
                kind = rec.kind,
                pinnedToMap = rec.pinnedToMap,
            )
        }
        (fromPostcards + fromMoments).sortedByDescending { it.createdAtMs }.take(16)
    }

    var playingCardId by remember { mutableStateOf<String?>(null) }
    var activePlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { activePlayer?.stop() }
            runCatching { activePlayer?.release() }
            activePlayer = null
        }
    }

    fun toggleAudio(card: PostcardMemoryItem) {
        val url = card.audioUrl.trim()
        if (url.isBlank()) return
        if (playingCardId == card.id) {
            runCatching { activePlayer?.stop() }
            runCatching { activePlayer?.release() }
            activePlayer = null
            playingCardId = null
            return
        }
        runCatching { activePlayer?.stop() }
        runCatching { activePlayer?.release() }
        activePlayer = null
        runCatching {
            val mp = android.media.MediaPlayer().apply {
                setDataSource(url)
                setOnPreparedListener { it.start() }
                setOnCompletionListener {
                    playingCardId = null
                    runCatching { it.release() }
                    activePlayer = null
                }
                setOnErrorListener { player, _, _ ->
                    playingCardId = null
                    runCatching { player.release() }
                    activePlayer = null
                    true
                }
                prepareAsync()
            }
            activePlayer = mp
            playingCardId = card.id
        }.onFailure {
            playingCardId = null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoCamera,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "有声明信片与此刻墙",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = "· ${unifiedCards.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textTertiary,
                )
            }
            CompactActionPill(
                text = "再记此刻",
                leadingIcon = Icons.Rounded.CameraAlt,
                onClick = onOpenMomentSnap,
                containerColor = colors.surfaceElevated,
                borderColor = colors.hairlineRim,
                contentColor = colors.accentPrimary,
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(unifiedCards, key = { it.id }) { card ->
                AudioPostcardFlipCard(
                    card = card,
                    roleName = roleName,
                    formattedDate = if (card.createdAtMs > 0L) formatter.format(Date(card.createdAtMs)) else "近期留影",
                    isPlayingAudio = playingCardId == card.id,
                    onToggleAudio = { toggleAudio(card) },
                )
            }
        }
    }
}

@Composable
private fun AudioPostcardFlipCard(
    card: PostcardMemoryItem,
    roleName: String,
    formattedDate: String,
    isPlayingAudio: Boolean,
    onToggleAudio: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current.density
    var flipped by remember(card.id) { mutableStateOf(false) }
    val rotation by animateFloatAsState(
        targetValue = if (flipped) 180f else 0f,
        animationSpec = BotanicalMotion.spatialDefault(),
        label = "postcard_flip_${card.id}",
    )
    val showBack = rotation > 90f
    val kindIcon = when (card.kind.lowercase()) {
        "voice", "audio" -> Icons.Rounded.Mic
        "photo", "image", "postcard" -> Icons.Rounded.CameraAlt
        else -> Icons.Rounded.AutoStories
    }
    val stampLabel = card.city.ifBlank { card.locationLabel }.ifBlank { "陪伴时光" }

    Box(
        modifier = Modifier
            .width(224.dp)
            .graphicsLayer {
                rotationY = rotation
                cameraDistance = 12f * density
            },
    ) {
        if (!showBack) {
            // Polaroid Front Face
            Surface(
                onClick = { flipped = true },
                shape = MaterialTheme.shapes.medium,
                color = colors.frostedCardStrong,
                border = BorderStroke(1.dp, colors.hairlineRim),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (card.imageUrl.isNotBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(card.imageUrl)
                                .crossfade(true)
                                .build(),
                            contentDescription = card.title.ifBlank { "时光明信片" },
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(98.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(colors.surfaceElevated),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(colors.warmLampSoft)
                                .border(0.75.dp, colors.warmLampBorder, MaterialTheme.shapes.small)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = kindIcon,
                                    contentDescription = null,
                                    tint = colors.warmLamp,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column {
                                    Text(
                                        text = card.title.ifBlank { "时光明信片" },
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = stampLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.warmLamp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = listOf(stampLabel, card.weatherLabel).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.FlipCameraAndroid,
                            contentDescription = "翻看明信片背面",
                            tint = colors.textTertiary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = card.caption.ifBlank { "分享给${roleName}的一段温柔瞬间" },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$formattedDate · 轻点翻面",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                        maxLines = 1,
                    )
                }
            }
        } else {
            // Polaroid Back Face (Handwritten note + cached audio voice playback)
            Surface(
                onClick = { flipped = false },
                shape = MaterialTheme.shapes.medium,
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.accentBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { rotationY = 180f },
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "📮 邮戳 · $stampLabel",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = formattedDate,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        text = card.caption.ifBlank { "那一刻的光线与微风，都被悄悄夹进了这页暖纸明信片里。" },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (card.audioUrl.isNotBlank()) {
                        Surface(
                            onClick = onToggleAudio,
                            shape = CircleShape,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (isPlayingAudio) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlayingAudio) "暂停语音便签" else "播放语音便签",
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = if (isPlayingAudio) "正在轻声播放…" else "听听她的语音便签",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    if (card.pinnedToMap) {
                        Text(
                            text = "已归档至陪伴地图足迹 · 轻点翻回正面",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotebookFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) colors.accentPrimary else colors.frostedCard,
        border = BorderStroke(1.dp, if (selected) colors.accentPrimary else colors.hairlineRim),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) colors.accentOnPrimary else colors.textSecondary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun NotebookSectionHeader(label: String, count: Int) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.accentPrimary,
        )
        Text(
            text = "· $count",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textTertiary,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun NotebookEntryCard(
    entry: DiaryEntry,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    // Resolve file path cleanly without touching BitmapFactory on the UI thread
    val imageFile = remember(entry.imageUri) {
        val path = entry.imageUri.trim().removePrefix("file://")
        path.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
    }

    val cardModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null && entry.id > 0L) {
        with(sharedTransitionScope) {
            Modifier.sharedBounds(
                sharedContentState = rememberSharedContentState(noteCardSharedKey(entry.id)),
                animatedVisibilityScope = animatedVisibilityScope,
            )
        }
    } else {
        Modifier
    }

    GlassCard(
        modifier = cardModifier,
        onClick = onClick,
        containerColor = if (entry.isPinned) colors.frostedCardStrong else colors.frostedCard,
        borderColor = if (entry.isPinned) colors.accentBorder else colors.hairlineRim,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${entry.moodEmoji.ifBlank { "🌿" }} ${entry.title.ifBlank { "随手一记" }}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = timeFormatter.format(Date(entry.effectiveUpdatedAtMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                if (entry.content.isNotBlank()) {
                    Text(
                        text = entry.content.trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SyncStatusBadge(status = entry.syncStatus, isDraft = entry.isDraft, detail = entry.deliveryLabel)
                    if (entry.audioUri.isNotBlank()) {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceElevated,
                            border = BorderStroke(0.75.dp, colors.hairlineRim),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(Icons.Rounded.Mic, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(12.dp))
                                Text("语音", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            }
                        }
                    }
                    val meta = listOf(entry.weatherLabel, entry.locationLabel)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    entry.tags.take(3).forEach { tag ->
                        Surface(
                            shape = CircleShape,
                            color = colors.accentSoft,
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accentPrimary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            if (imageFile != null) {
                val thumbRequest = remember(imageFile.absolutePath) {
                    ImageRequest.Builder(context)
                        .data(imageFile)
                        .size(192)
                        .crossfade(true)
                        .build()
                }
                val thumbModifier = Modifier
                    .size(64.dp)
                    .then(
                        if (sharedTransitionScope != null && animatedVisibilityScope != null && entry.id > 0L) {
                            with(sharedTransitionScope) {
                                Modifier.sharedElement(
                                    state = rememberSharedContentState(notePhotoSharedKey(entry.id)),
                                    animatedVisibilityScope = animatedVisibilityScope,
                                )
                            }
                        } else {
                            Modifier
                        },
                    )
                    .clip(MaterialTheme.shapes.small)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)

                AsyncImage(
                    model = thumbRequest,
                    contentDescription = "手记配图",
                    contentScale = ContentScale.Crop,
                    modifier = thumbModifier,
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${entry.wordCount} 字",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onTogglePin,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = if (entry.isPinned) "取消置顶" else "置顶手记",
                    tint = if (entry.isPinned) colors.accentPrimary else colors.textTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(modifier = Modifier.width(2.dp))
            IconButton(
                onClick = onRequestDelete,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除手记",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
fun SyncStatusBadge(
    status: NoteSyncStatus,
    isDraft: Boolean = false,
    detail: String = status.label,
) {
    val colors = BotanicalTheme.colors
    val (bg, tint, icon, label) = when {
        status == NoteSyncStatus.SYNCED ->
            Quad(colors.accentSoft, colors.accentPrimary, Icons.Rounded.CloudDone, detail)
        status == NoteSyncStatus.PENDING_SYNC ->
            Quad(colors.warmLampSoft, colors.warmLamp, Icons.Rounded.CloudQueue, detail)
        isDraft ->
            Quad(colors.surfaceElevated, colors.textSecondary, Icons.Rounded.Smartphone, "本机草稿")
        else ->
            Quad(colors.surfaceElevated, colors.textSecondary, Icons.Rounded.Smartphone, detail)
    }
    Surface(
        shape = CircleShape,
        color = bg,
        border = BorderStroke(0.75.dp, tint.copy(alpha = 0.3f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
