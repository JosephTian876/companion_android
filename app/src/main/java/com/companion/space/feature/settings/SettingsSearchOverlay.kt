package com.companion.space.feature.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.search.OfflineRecordSearchItem
import com.companion.space.core.search.SearchCatalogEntry
import com.companion.space.core.search.SearchDestination
import com.companion.space.core.search.SearchHit
import com.companion.space.core.search.SearchResultBucket
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingSearchRegistry
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionSwitch
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.botanicalFrostedGlassBackdrop
import com.companion.space.ui.theme.botanicalGlassSheen
import com.companion.space.ui.theme.botanicalSpecularTopRim
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay

/**
 * Permanent 48dp soft botanical capsule search bar placed at the top of SettingsScreen.
 */
@Composable
fun SettingsSearchPillBar(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHaptic: ((HapticEmotion) -> Unit)? = null,
    placeholder: String = "搜设置、省电、换头像、生活卡片或小游戏…",
) {
    val colors = BotanicalTheme.colors
    val frostedDepth = BotanicalTheme.frostedDepth

    Surface(
        onClick = {
            onHaptic?.invoke(HapticEmotion.TAB_TICK)
            onClick()
        },
        shape = CircleShape,
        color = colors.frostedCard,
        border = BorderStroke(1.dp, colors.hairlineRim),
        shadowElevation = if (colors.isDark) 2.dp else 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .botanicalSpecularTopRim(
                cornerRadius = BotanicalRadius.Stage,
                rimColor = colors.specularRimTop,
                isDark = colors.isDark,
                frostedDepth = frostedDepth,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .botanicalGlassSheen(
                    cornerRadius = BotanicalRadius.Stage,
                    frostedDepth = maxOf(frostedDepth, 0.2f),
                    isDark = colors.isDark,
                    specularTint = colors.specularRimTop,
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "搜索设置与功能",
                tint = colors.accentPrimary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Refined 38dp circular search button placed at the top-right corner of the Home hero card.
 */
@Composable
fun HomeSearchIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.hairlineRim),
        modifier = modifier.size(38.dp),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "全局搜索",
                tint = colors.accentPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Full-screen Botanical Warm Paper + Android 12+ hardware GPU frosted-glass immersive search overlay
 * shared seamlessly by both HomeScreen and SettingsScreen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsSearchOverlay(
    visible: Boolean,
    effectiveMapEnabled: Boolean,
    onDismiss: () -> Unit,
    onNavigateDestination: (SearchDestination) -> Unit,
    modifier: Modifier = Modifier,
    effectiveGamesEnabled: Boolean = false,
    viewModel: GlobalSearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val frostedDepth = BotanicalTheme.frostedDepth
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    val predictiveBackState = rememberPredictiveBackState()
    val predictiveBackTransform = rememberPredictiveBackTransform(predictiveBackState)

    fun dismissCleanly() {
        keyboardController?.hide()
        viewModel.clearFeedback()
        viewModel.dismissPermissionPrompt()
        onDismiss()
    }

    CompanionPredictiveBackHandler(
        enabled = visible,
        state = predictiveBackState,
        onBack = ::dismissCleanly,
    )

    val catalog by viewModel.availableGames.collectAsStateWithLifecycle()
    LaunchedEffect(visible) {
        if (visible) {
            viewModel.onOverlayOpened(effectiveMapEnabled, effectiveGamesEnabled)
            androidx.compose.runtime.withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            viewModel.onOverlayClosed()
        }
    }
    LaunchedEffect(visible, effectiveMapEnabled, effectiveGamesEnabled, catalog) {
        if (visible) viewModel.updateAvailability(effectiveMapEnabled, effectiveGamesEnabled)
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(BotanicalMotion.effectsDefault()) +
            scaleIn(initialScale = 0.975f, animationSpec = BotanicalMotion.spatialFast()),
        exit = fadeOut(BotanicalMotion.effectsDefault()) +
            scaleOut(targetScale = 0.975f, animationSpec = BotanicalMotion.spatialFast()),
        modifier = modifier.fillMaxSize(),
    ) {
        val overlayScrimColor = colors.background.copy(
            alpha = if (colors.isDark) 0.92f else 0.94f,
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .predictiveBackGraphics(predictiveBackTransform)
                .botanicalFrostedGlassBackdrop(
                    cornerRadius = 0.dp,
                    frostedDepth = maxOf(frostedDepth, 0.72f),
                    isDark = colors.isDark,
                    specularTint = colors.specularRimTop,
                    isFloatingIsland = true,
                    enabled = true,
                )
                .background(overlayScrimColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. Top Search Input Capsule + Cancel Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.frostedCardStrong,
                        border = BorderStroke(1.2.dp, colors.accentBorder),
                        shadowElevation = if (colors.isDark) 3.dp else 1.5.dp,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .botanicalSpecularTopRim(
                                cornerRadius = BotanicalRadius.Stage,
                                rimColor = colors.specularRimTop,
                                isDark = colors.isDark,
                                frostedDepth = frostedDepth,
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (state.query.isEmpty()) {
                                    Text(
                                        text = "搜设置、拼音首字母、小游戏或手记…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = state.query,
                                    onValueChange = viewModel::onQueryChanged,
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = colors.textPrimary,
                                    ),
                                    cursorBrush = SolidColor(colors.accentPrimary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(
                                        onSearch = {
                                            viewModel.recordSessionQuery(state.query)
                                            keyboardController?.hide()
                                        },
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester),
                                )
                            }
                            if (state.query.isNotEmpty()) {
                                IconButton(
                                    onClick = viewModel::clearQuery,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "清空搜索词",
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    TextButton(
                        onClick = ::dismissCleanly,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "取消",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                // 2. Inline Toggle Feedback Banner (when user flips a Tier 1/2 switch right in search)
                AnimatedVisibility(visible = !state.inlineFeedback.isNullOrBlank()) {
                    state.inlineFeedback?.let { msg ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            modifier = Modifier.fillMaxWidth(),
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
                                CompactActionPill(
                                    text = "好的",
                                    onClick = viewModel::clearFeedback,
                                    containerColor = colors.frostedCard,
                                    borderColor = colors.accentBorder,
                                    contentColor = colors.accentPrimary,
                                )
                            }
                        }
                    }
                }

                // 3. Body: Empty Discovery State vs Live Results State
                if (state.query.isBlank()) {
                    SearchEmptyDiscoveryContent(
                        recentQueries = state.recentQueries,
                        totalOfflineRecordsCount = state.totalOfflineRecordsCount,
                        onPickScenarioChip = viewModel::onPickScenarioChip,
                        onPickRecent = viewModel::onPickRecentQuery,
                        onClearRecents = viewModel::clearRecentQueries,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                } else {
                    // Bucket filter pills: 全部 / 设置 / 功能与游戏 / 我的记录
                    SearchBucketFilterRow(
                        selected = state.selectedBucket,
                        settingsCount = state.settingsBucketCount,
                        featuresCount = state.featuresBucketCount,
                        recordsCount = state.recordsBucketCount,
                        onSelect = viewModel::onSelectBucket,
                    )

                    if (state.isEmptyResult) {
                        SearchNoResultState(
                            query = state.query,
                            onTryQuery = { suggested -> viewModel.onQueryChanged(suggested) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (state.staticHits.isNotEmpty()) {
                                items(
                                    items = state.staticHits,
                                    key = { "static_${it.document.id}" },
                                ) { hit ->
                                    val entry = hit.document.payload
                                    val toggleBinding = entry.inlineToggle
                                    val isChecked = toggleBinding?.let {
                                        viewModel.isInlineToggleChecked(it, state.settings)
                                    }
                                    StaticSearchHitRow(
                                        hit = hit,
                                        inlineToggleChecked = isChecked,
                                        onInlineToggleChanged = toggleBinding?.let { binding ->
                                            { checked -> viewModel.onToggleInline(binding, checked) }
                                        },
                                        onClick = {
                                            viewModel.recordSessionQuery(state.query)
                                            dismissCleanly()
                                            onNavigateDestination(entry.destination)
                                        },
                                    )
                                }
                            }

                            if (state.recordHits.isNotEmpty()) {
                                item(key = "section_offline_records") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = null,
                                            tint = colors.accentPrimary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = "本机离线记录（${state.recordHits.size} 条）",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.textSecondary,
                                        )
                                    }
                                }

                                items(
                                    items = state.recordHits,
                                    key = { "record_${it.document.id}" },
                                ) { hit ->
                                    OfflineRecordHitRow(
                                        hit = hit,
                                        onClick = {
                                            viewModel.recordSessionQuery(state.query)
                                            dismissCleanly()
                                            onNavigateDestination(hit.document.payload.destination)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Tier 2 Permission Prompts inside the overlay so inline toggles always stay genuinely effective
    when (state.pendingPermissionPrompt.takeIf { visible }) {
        Tier2PermissionPrompt.NOTIFICATION_ACCESS -> {
            NotificationAccessOnboardingSheet(
                enabled = state.settings.lifeSignalsEnabled || state.settings.nowPlayingEnabled,
                onPermissionVerified = {
                    viewModel.refreshPermissions()
                    viewModel.dismissPermissionPrompt()
                },
                onDismiss = viewModel::dismissPermissionPrompt,
            )
        }

        Tier2PermissionPrompt.USAGE_ACCESS -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissPermissionPrompt,
                title = { Text("开启应用使用情况权限") },
                text = {
                    Text("授予系统应用使用情况权限后，才能轻声告知伙伴你在听歌、看剧或办公；私密应用会自动隐藏。")
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.dismissPermissionPrompt()
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                            }
                        },
                    ) {
                        Text("去系统开启", maxLines = 1, softWrap = false)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissPermissionPrompt) {
                        Text("稍后再说", maxLines = 1, softWrap = false)
                    }
                },
            )
        }

        Tier2PermissionPrompt.HEALTH_PERMISSION -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissPermissionPrompt,
                title = { Text("还差一步完成健康授权") },
                text = {
                    Text("健康作息守护总开关已开启，前往健康权限区点击一次授权即可开始同步今日步数与睡眠摘要。")
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.dismissPermissionPrompt()
                            dismissCleanly()
                            onNavigateDestination(
                                SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_PERMISSIONS_SYNC),
                            )
                        },
                    ) {
                        Text("前往授权", maxLines = 1, softWrap = false)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissPermissionPrompt) {
                        Text("稍后再说", maxLines = 1, softWrap = false)
                    }
                },
            )
        }

        null -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchEmptyDiscoveryContent(
    recentQueries: List<String>,
    totalOfflineRecordsCount: Int,
    onPickScenarioChip: (com.companion.space.core.search.QuickScenarioChip) -> Unit,
    onPickRecent: (String) -> Unit,
    onClearRecents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "quick_scenario_chips") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "常用场景快捷直达",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SettingSearchRegistry.QUICK_SCENARIO_CHIPS.forEach { chip ->
                        Surface(
                            onClick = { onPickScenarioChip(chip) },
                            shape = CircleShape,
                            color = colors.frostedCard,
                            border = BorderStroke(1.dp, colors.hairlineRim),
                        ) {
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }

        if (recentQueries.isNotEmpty()) {
            item(key = "session_recent_queries") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "本次会话最近搜索",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onClearRecents)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "清空",
                                tint = colors.textTertiary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "清空",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textTertiary,
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        recentQueries.forEach { recent ->
                            Surface(
                                onClick = { onPickRecent(recent) },
                                shape = CircleShape,
                                color = colors.surfaceElevated,
                                border = BorderStroke(1.dp, colors.hairlineRim),
                            ) {
                                Text(
                                    text = recent,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "offline_privacy_promise") {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colors.frostedCard,
                border = BorderStroke(1.dp, colors.hairlineRim),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "100% 本地离线秒搜 · 支持拼音首字母、全拼与大白话",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = if (totalOfflineRecordsCount > 0) {
                                "已同步检索 117 项入口与本机 $totalOfflineRecordsCount 条个人手记、纪念日、书架与地点，全程不联网"
                            } else {
                                "涵盖全空间 117 项设置、功能与小游戏，以及本机离线手记、书架与纪念日"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBucketFilterRow(
    selected: SearchResultBucket,
    settingsCount: Int,
    featuresCount: Int,
    recordsCount: Int,
    onSelect: (SearchResultBucket) -> Unit,
) {
    val colors = BotanicalTheme.colors
    val totalCount = settingsCount + featuresCount + recordsCount

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(SearchResultBucket.entries) { bucket ->
            val count = when (bucket) {
                SearchResultBucket.ALL -> totalCount
                SearchResultBucket.SETTINGS -> settingsCount
                SearchResultBucket.FEATURES_AND_GAMES -> featuresCount
                SearchResultBucket.MY_RECORDS -> recordsCount
            }
            val isSelected = selected == bucket
            Surface(
                onClick = { onSelect(bucket) },
                shape = CircleShape,
                color = if (isSelected) colors.accentPrimary else colors.frostedCard,
                border = BorderStroke(
                    1.dp,
                    if (isSelected) colors.accentPrimary else colors.hairlineRim,
                ),
            ) {
                Text(
                    text = if (count > 0) "${bucket.label} $count" else bucket.label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (isSelected) colors.accentOnPrimary else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun StaticSearchHitRow(
    hit: SearchHit<SearchCatalogEntry>,
    inlineToggleChecked: Boolean?,
    onInlineToggleChanged: ((Boolean) -> Unit)?,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val entry = hit.document.payload
    val highlightedTitle = remember(entry.title, hit.titleHighlightRanges, colors.accentPrimary, colors.accentSoft) {
        buildHighlightedTitle(
            title = entry.title,
            ranges = hit.titleHighlightRanges,
            accentColor = colors.accentPrimary,
            highlightBg = colors.accentSoft,
        )
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.frostedCard,
        border = BorderStroke(1.dp, colors.hairlineRim),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.accentSoft)
                    .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                if (!entry.emoji.isNullOrBlank()) {
                    Text(
                        text = entry.emoji,
                        style = MaterialTheme.typography.titleMedium,
                    )
                } else {
                    val icon = when (entry.bucket) {
                        SearchResultBucket.SETTINGS -> Icons.Rounded.Settings
                        SearchResultBucket.FEATURES_AND_GAMES -> {
                            if (entry.groupLabel == "小游戏") Icons.Rounded.SportsEsports else Icons.Rounded.Spa
                        }
                        else -> Icons.Rounded.Spa
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = highlightedTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SearchMiniBadge(
                        text = entry.groupLabel,
                        containerColor = colors.surfaceElevated,
                        borderColor = colors.hairlineRim,
                        textColor = colors.textSecondary,
                    )
                    hit.matchReason?.takeIf { it.isNotBlank() }?.let { reason ->
                        SearchMiniBadge(
                            text = reason,
                            containerColor = colors.accentSoft,
                            borderColor = colors.accentBorder,
                            textColor = colors.accentPrimary,
                        )
                    }
                }
            }

            if (inlineToggleChecked != null && onInlineToggleChanged != null) {
                CompanionSwitch(
                    checked = inlineToggleChecked,
                    onCheckedChange = onInlineToggleChanged,
                    modifier = Modifier.scale(0.88f),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "前往",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun OfflineRecordHitRow(
    hit: SearchHit<OfflineRecordSearchItem>,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val item = hit.document.payload
    val highlightedTitle = remember(item.title, hit.titleHighlightRanges, colors.accentPrimary, colors.accentSoft) {
        buildHighlightedTitle(
            title = item.title,
            ranges = hit.titleHighlightRanges,
            accentColor = colors.accentPrimary,
            highlightBg = colors.accentSoft,
        )
    }

    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = colors.frostedCard,
        border = BorderStroke(1.dp, colors.hairlineRim),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.warmLampSoft)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.emoji,
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = highlightedTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SearchMiniBadge(
                        text = item.kind.badge,
                        containerColor = colors.warmLampSoft,
                        borderColor = colors.hairlineRim,
                        textColor = colors.textPrimary,
                    )
                    hit.matchReason?.takeIf { it.isNotBlank() }?.let { reason ->
                        SearchMiniBadge(
                            text = reason,
                            containerColor = colors.accentSoft,
                            borderColor = colors.accentBorder,
                            textColor = colors.accentPrimary,
                        )
                    }
                }
            }

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "打开记录",
                tint = colors.textTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SearchMiniBadge(
    text: String,
    containerColor: Color,
    borderColor: Color,
    textColor: Color,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchNoResultState(
    query: String,
    onTryQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val suggestions = remember { listOf("省电", "换头像", "扫码", "隐身", "五子棋") }

    Column(
        modifier = modifier.padding(top = 36.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(colors.accentSoft)
                .border(1.dp, colors.accentBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = "暂时没找到「$query」相关入口",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        Text(
            text = "试试换个大白话或拼音首字母，或者点下面快捷重试",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            suggestions.forEach { term ->
                Surface(
                    onClick = { onTryQuery(term) },
                    shape = CircleShape,
                    color = colors.frostedCard,
                    border = BorderStroke(1.dp, colors.accentBorder),
                ) {
                    Text(
                        text = "试试搜 $term",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = colors.accentPrimary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

private fun buildHighlightedTitle(
    title: String,
    ranges: List<IntRange>,
    accentColor: Color,
    highlightBg: Color,
): AnnotatedString {
    if (ranges.isEmpty() || title.isEmpty()) return AnnotatedString(title)
    return buildAnnotatedString {
        append(title)
        ranges.forEach { range ->
            val start = range.first.coerceIn(0, title.length)
            val endExclusive = (range.last + 1).coerceIn(start, title.length)
            if (start < endExclusive) {
                addStyle(
                    style = SpanStyle(
                        color = accentColor,
                        background = highlightBg,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    start = start,
                    end = endExclusive,
                )
            }
        }
    }
}
