package com.companion.space.feature.games

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.HapticEmotion
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.random.Random

/**
 * Vibe presets for「✦ 星穹随机摇一局」slot roller filtering.
 */
enum class SlotRollerVibe(val label: String) {
    ANY("全库随机"),
    BOARD_STRATEGY("棋类桌游"),
    PARTY_FUN("热闹派对"),
    ARCADE_FAST("街机爽局"),
    DEDUCTION("推理合作"),
}

internal fun filterGamesForSlotVibe(
    games: List<GameCatalogItem>,
    vibe: SlotRollerVibe,
): List<GameCatalogItem> = when (vibe) {
    SlotRollerVibe.ANY -> games
    SlotRollerVibe.BOARD_STRATEGY -> games.filter {
        it.category == GameCategory.BOARD || it.category == GameCategory.STRATEGY
    }
    SlotRollerVibe.PARTY_FUN -> games.filter { it.category == GameCategory.CARD_PARTY }
    SlotRollerVibe.ARCADE_FAST -> games.filter { it.category == GameCategory.ARCADE }
    SlotRollerVibe.DEDUCTION -> games.filter { it.category == GameCategory.DEDUCTION_COOP }
}.ifEmpty { games }

/**
 * 「✦ 星穹随机摇一局」 tactile Botanical Warm Paper haptic slot roller sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StarlightSlotRollerSheet(
    games: List<GameCatalogItem>,
    roleName: String,
    onHaptic: (HapticEmotion) -> Unit,
    onLaunchGame: (GameCatalogItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedVibe by remember { mutableStateOf(SlotRollerVibe.ANY) }
    var spinTrigger by remember { mutableIntStateOf(1) }
    var isSpinning by remember { mutableStateOf(false) }
    val pool = remember(games, selectedVibe) { filterGamesForSlotVibe(games, selectedVibe) }
    var currentCandidate by remember(pool) { mutableStateOf(pool.firstOrNull()) }

    LaunchedEffect(spinTrigger, pool) {
        if (pool.isEmpty()) {
            currentCandidate = null
            isSpinning = false
            return@LaunchedEffect
        }
        if (pool.size == 1) {
            currentCandidate = pool.first()
            isSpinning = false
            return@LaunchedEffect
        }
        isSpinning = true
        val steps = 11
        var lastIdx = -1
        for (step in 0 until steps) {
            var nextIdx = Random.nextInt(pool.size)
            if (nextIdx == lastIdx) nextIdx = (nextIdx + 1) % pool.size
            lastIdx = nextIdx
            currentCandidate = pool[nextIdx]
            onHaptic(HapticEmotion.TAB_TICK)
            val delayMs = 45L + (step * step * 1.4f).toLong()
            delay(delayMs)
        }
        isSpinning = false
        onHaptic(HapticEmotion.MOMENT_SENT)
    }

    val reelScale by animateFloatAsState(
        targetValue = if (isSpinning) 0.97f else 1f,
        animationSpec = BotanicalMotion.spatialFast(),
        label = "slot_reel_scale",
    )

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = colors.warmLamp,
                        modifier = Modifier.size(22.dp),
                    )
                    Column {
                        Text(
                            text = "星穹随机摇一局",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "治好选择困难症，帮和${roleName}的今晚挑一款好局",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SlotRollerVibe.entries.forEach { vibe ->
                    val active = vibe == selectedVibe
                    Surface(
                        onClick = {
                            if (!active) {
                                selectedVibe = vibe
                                spinTrigger++
                            }
                        },
                        shape = CircleShape,
                        color = if (active) colors.accentPrimary else colors.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) colors.accentPrimary else colors.hairlineRim),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = vibe.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (active) colors.accentOnPrimary else colors.textSecondary,
                            )
                        }
                    }
                }
            }

            val picked = currentCandidate
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = reelScale
                        scaleY = reelScale
                    },
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceElevated,
                border = BorderStroke(1.25.dp, if (isSpinning) colors.warmLampBorder else colors.accentBorder),
            ) {
                if (picked == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "连接电脑端后即可随机抽取全部游戏",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        GameEmblemBadge(
                            gameKind = picked.canonicalKind,
                            category = picked.category,
                            emoji = picked.safeDisplayEmoji,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = picked.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Surface(
                                    shape = MaterialTheme.shapes.extraSmall,
                                    color = colors.accentSoft,
                                ) {
                                    Text(
                                        text = picked.categoryTag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.accentPrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = picked.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { spinTrigger++ },
                    enabled = !isSpinning && pool.size > 1,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, colors.accentBorder),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Casino, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("再摇一次", maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = {
                        val target = currentCandidate ?: return@Button
                        onDismiss()
                        onLaunchGame(target)
                    },
                    enabled = !isSpinning && picked != null,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("立刻开局", maxLines = 1, softWrap = false)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

/**
 * Quick Side, Difficulty & AI-Fill Botanical Bottom Sheet for ALL 94 WebUI games.
 * - Conditionally displays semantic first-move order (`human_first` / `random` / `bot_first`) when
 *   [GameCatalogItem.supportsSideChoice] is true (fixing Xiangqi Red-first vs Go/Gomoku Black-first).
 * - Always displays difficulty cadence (`easy` / `normal` / `hard`).
 * - Conditionally displays AI seat auto-fill toggle when [GameCatalogItem.aiFill] or `maxPlayers > 2`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GameLaunchOptionsSheet(
    game: GameCatalogItem,
    roleName: String,
    onConfirmLaunch: (side: String?, difficulty: String, aiFill: Boolean?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val showSideSection = game.supportsSideChoice
    val showAiFillSection = game.aiFill || game.maxPlayers > 2
    val aiFillRequiredInSoloRoom = game.aiFill && !game.supportsSolo && game.minPlayers >= 2
    var selectedSide by remember(game.gameType) { mutableStateOf("human_first") }
    var selectedDifficulty by remember(game.gameType) { mutableStateOf("normal") }
    var aiFillEnabled by remember(game.gameType) { mutableStateOf(aiFillRequiredInSoloRoom || game.aiFill || game.maxPlayers > 2) }

    val sideChoices = remember(roleName) {
        listOf(
            "human_first" to "我先手",
            "random" to "随机先后",
            "bot_first" to "${roleName}先手",
        )
    }
    val difficultyChoices = remember {
        listOf(
            "easy" to "轻松",
            "normal" to "标准",
            "hard" to "认真",
        )
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GameEmblemBadge(
                    gameKind = game.canonicalKind,
                    category = game.category,
                    emoji = game.safeDisplayEmoji,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${game.title} · 开局选项",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = game.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            if (showSideSection) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "先后手顺序",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        sideChoices.forEach { (wire, label) ->
                            val active = wire == selectedSide
                            Surface(
                                onClick = { selectedSide = wire },
                                shape = MaterialTheme.shapes.small,
                                color = if (active) colors.accentPrimary else colors.surfaceElevated,
                                border = BorderStroke(1.dp, if (active) colors.accentPrimary else colors.hairlineRim),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (active) colors.accentOnPrimary else colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (showSideSection) "棋力节奏" else "难度节奏",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    difficultyChoices.forEach { (wire, label) ->
                        val active = wire == selectedDifficulty
                        Surface(
                            onClick = { selectedDifficulty = wire },
                            shape = MaterialTheme.shapes.small,
                            color = if (active) colors.accentSoft else colors.surfaceElevated,
                            border = BorderStroke(1.dp, if (active) colors.accentPrimary else colors.hairlineRim),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp),
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (active) colors.accentPrimary else colors.textPrimary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            if (showAiFillSection) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "AI 自动补位",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                            Text(
                                text = if (aiFillRequiredInSoloRoom) {
                                    "单人私聊局需开启 AI 补位方可开局（${game.minPlayers}-${game.maxPlayers}人局）"
                                } else {
                                    "空余座位由星光 AI 角色自动补齐（${game.minPlayers}-${game.maxPlayers}人局）"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Switch(
                            checked = if (aiFillRequiredInSoloRoom) true else aiFillEnabled,
                            onCheckedChange = if (aiFillRequiredInSoloRoom) null else { { aiFillEnabled = it } },
                            enabled = !aiFillRequiredInSoloRoom,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.accentOnPrimary,
                                checkedTrackColor = colors.accentPrimary,
                            ),
                        )
                    }
                }
            }

            Button(
                onClick = {
                    onDismiss()
                    onConfirmLaunch(
                        if (showSideSection) selectedSide else null,
                        selectedDifficulty,
                        if (showAiFillSection) (aiFillRequiredInSoloRoom || aiFillEnabled) else null,
                    )
                },
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("开始对局", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

/**
 * Honest Botanical Warm Paper notice card shown when `GET /status` + `GET /extensions` confirms
 * the connected `game_companion` plugin has not registered the 13 App-native CEP daily actions.
 */
@Composable
fun DailyChatCepUnavailableNoticeCard(
    roleName: String,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        modifier = modifier,
        containerColor = colors.warmLampSoft,
        borderColor = colors.warmLampBorder,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "日常轻互动 · 聊天直玩模式",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.warmLamp,
            )
            Text(
                text = "当前电脑端星光游戏伴侣版本暂未开启 App 原生日常卡片同步；你可以直接和${roleName}在聊天里玩这 13 款日常互动，升级扩展后此处将自动支持一键实时翻牌。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
        }
    }
}

internal fun resolveInitialDailyFlipAction(spec: DailyChatGameSpec): String = when (spec.id) {
    "surprise_box",
    "telepathy_sync",
    "number_bomb",
    "idiom_relay",
    "story_relay",
    "emoji_charades",
    -> "chat_games.state"
    else -> spec.cepAction
}

/**
 * Native Compose Botanical Warm Paper 3D Flip-Card for the 13 daily chat interactive games
 * (0 WebView overhead, smooth spring flip animation, wired to CEP `POST /ext/game_companion/<action>`
 * with full dynamic server `quick_actions`, A/B split choices, range helpers, and companion replies).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailyChatFlipCard(
    cardState: DailyChatCardState,
    roleName: String,
    onTriggerPlay: (userInput: String) -> Unit,
    onHaptic: (HapticEmotion) -> Unit,
    modifier: Modifier = Modifier,
    isCepSupported: Boolean = true,
    extensionsProbed: Boolean = false,
    onTriggerAction: ((action: String?, userInput: String, params: JsonObject) -> Unit)? = null,
) {
    val colors = BotanicalTheme.colors
    val density = LocalDensity.current.density
    val spec = cardState.spec
    var isFlipped by remember(spec.id) { mutableStateOf(false) }
    var draftInput by remember(spec.id) { mutableStateOf("") }
    val showLiveSyncBadge = isCepSupported
    val cepKnownUnavailable = extensionsProbed && !isCepSupported

    fun dispatchAction(action: String?, input: String = "", params: JsonObject = buildJsonObject {}) {
        if (onTriggerAction != null) {
            onTriggerAction(action, input, params)
        } else {
            onTriggerPlay(input)
        }
    }

    fun openFlipCard() {
        onHaptic(HapticEmotion.TAB_TICK)
        isFlipped = true
        if (!cepKnownUnavailable && cardState.resultBody.isBlank() && !cardState.isLoading) {
            dispatchAction(resolveInitialDailyFlipAction(spec))
        }
    }

    val rotationYAnim by animateFloatAsState(
        targetValue = if (isFlipped) 180f else 0f,
        animationSpec = BotanicalMotion.spatialDefault(),
        label = "daily_chat_flip_${spec.id}",
    )
    val showBack = rotationYAnim > 90f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                rotationY = rotationYAnim
                cameraDistance = 12f * density
            },
    ) {
        if (!showBack) {
            // Front Face: Botanical Warm Paper Invitation Card
            GlassCard(
                onClick = ::openFlipCard,
                containerColor = colors.frostedCardStrong,
                borderColor = if (showLiveSyncBadge) colors.accentBorder else colors.warmLampBorder.copy(alpha = 0.7f),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(13.dp),
                ) {
                    GameEmblemBadge(
                        gameKind = spec.id,
                        category = GameCategory.DAILY_CHAT,
                        emoji = spec.emoji,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = spec.title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Surface(
                                shape = MaterialTheme.shapes.extraSmall,
                                color = if (showLiveSyncBadge) colors.accentSoft else colors.warmLampSoft,
                                border = BorderStroke(
                                    0.75.dp,
                                    if (showLiveSyncBadge) colors.accentBorder else colors.warmLampBorder,
                                ),
                            ) {
                                Text(
                                    text = when {
                                        showLiveSyncBadge -> "实时同步"
                                        cepKnownUnavailable -> "聊天可玩"
                                        else -> "日常互动"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (showLiveSyncBadge) colors.accentPrimary else colors.warmLamp,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
                                )
                            }
                        }
                        Text(
                            text = spec.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    CompactActionPill(
                        text = if (cepKnownUnavailable) "详情" else "翻牌",
                        leadingIcon = Icons.Rounded.FlipCameraAndroid,
                        onClick = ::openFlipCard,
                        containerColor = if (showLiveSyncBadge) colors.accentSoft else colors.warmLampSoft,
                        borderColor = if (showLiveSyncBadge) colors.accentBorder else colors.warmLampBorder,
                        contentColor = if (showLiveSyncBadge) colors.accentPrimary else colors.warmLamp,
                    )
                }
            }
        } else {
            // Back Face: Mirrored 180deg so text reads cleanly left-to-right!
            GlassCard(
                modifier = Modifier.graphicsLayer { rotationY = 180f },
                containerColor = colors.frostedCardStrong,
                borderColor = colors.accentBorder,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = spec.emoji, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = cardState.resultHeadline.ifBlank { "${spec.title} · 和${roleName}互动" },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            onClick = {
                                onHaptic(HapticEmotion.TAB_TICK)
                                isFlipped = false
                            },
                            shape = CircleShape,
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.hairlineRim),
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "翻回",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                            .padding(12.dp),
                    ) {
                        if (cardState.isLoading) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accentPrimary,
                                )
                                Text(
                                    text = "正在同步小屋互动状态…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (cardState.resultBadge.isNotBlank()) {
                                    Surface(
                                        shape = CircleShape,
                                        color = colors.warmLampSoft,
                                        border = BorderStroke(0.75.dp, colors.warmLampBorder),
                                    ) {
                                        Text(
                                            text = cardState.resultBadge,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.warmLamp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = cardState.resultBody.ifBlank {
                                        if (cepKnownUnavailable) {
                                            "可在聊天中直接向${roleName}发起「${spec.title}」；升级电脑端星光游戏伴侣扩展后可在此一键实时同步。"
                                        } else {
                                            spec.subtitle
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textPrimary,
                                )
                                if (cardState.resultChips.isNotEmpty()) {
                                    Text(
                                        text = cardState.resultChips.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.accentPrimary,
                                    )
                                }
                            }
                        }
                    }

                    // Partner synchronous auto-turn reply callout
                    if (cardState.botReply.isNotBlank() && !cardState.isLoading) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "${roleName}：${cardState.botReply}",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            )
                        }
                    }

                    // Interactive binary A/B cards (e.g., 灵魂二选一: backend sends dilemma_split / binary_choice)
                    val cardUnavailable = cepKnownUnavailable || cardState.isServerUnavailableNotice
                    val isBinaryChoiceKind = cardState.interactiveKind in setOf("dilemma_split", "binary_choice")
                    if (!cardUnavailable &&
                        !cardState.isLoading &&
                        isBinaryChoiceKind &&
                        (cardState.optionA.isNotBlank() || cardState.optionB.isNotBlank())
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val actionA = cardState.quickActions.firstOrNull {
                                (it.params["choice"] as? JsonPrimitive)?.content.equals("A", ignoreCase = true) ||
                                    it.label.contains("A")
                            }
                            val actionB = cardState.quickActions.firstOrNull {
                                (it.params["choice"] as? JsonPrimitive)?.content.equals("B", ignoreCase = true) ||
                                    it.label.contains("B")
                            }
                            if (cardState.optionA.isNotBlank()) {
                                Surface(
                                    onClick = {
                                        dispatchAction(
                                            action = actionA?.action ?: "lock_user",
                                            params = actionA?.params ?: buildJsonObject { put("choice", JsonPrimitive("A")) },
                                        )
                                    },
                                    shape = MaterialTheme.shapes.small,
                                    color = colors.accentSoft,
                                    border = BorderStroke(1.dp, colors.accentBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp),
                                ) {
                                    Text(
                                        text = "A · ${cardState.optionA}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.accentPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    )
                                }
                            }
                            if (cardState.optionB.isNotBlank()) {
                                Surface(
                                    onClick = {
                                        dispatchAction(
                                            action = actionB?.action ?: "lock_user",
                                            params = actionB?.params ?: buildJsonObject { put("choice", JsonPrimitive("B")) },
                                        )
                                    },
                                    shape = MaterialTheme.shapes.small,
                                    color = colors.warmLampSoft,
                                    border = BorderStroke(1.dp, colors.warmLampBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp),
                                ) {
                                    Text(
                                        text = "B · ${cardState.optionB}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.warmLamp,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Dynamic choice_list cards (coupon_pouch redeem, telepathy_sync options, idiom_relay hints, daily_quest check-ins)
                    if (!cardUnavailable &&
                        !cardState.isLoading &&
                        cardState.choices.isNotEmpty()
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            cardState.choices.forEach { choice ->
                                Surface(
                                    onClick = {
                                        dispatchAction(
                                            action = choice.action,
                                            params = choice.params,
                                        )
                                    },
                                    shape = MaterialTheme.shapes.small,
                                    color = colors.accentSoft,
                                    border = BorderStroke(1.dp, colors.accentBorder),
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = choice.label,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.accentPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Safe closed-interval range quick-pick fallback for 数字炸弹 (skipped if server quick_actions already include guess pills!)
                    val serverHasGuessQuickActions = cardState.quickActions.any {
                        it.action.equals("guess", ignoreCase = true)
                    }
                    if (!cardUnavailable &&
                        !cardState.isLoading &&
                        !serverHasGuessQuickActions &&
                        cardState.interactiveKind == "number_range" &&
                        cardState.rangeLow != null &&
                        cardState.rangeHigh != null &&
                        cardState.rangeHigh >= cardState.rangeLow
                    ) {
                        val low = cardState.rangeLow
                        val high = cardState.rangeHigh
                        val quickNums = listOf(
                            low + ((high - low) / 4),
                            (low + high) / 2,
                            high - ((high - low) / 4),
                        ).filter { it in low..high }.distinct()
                        if (quickNums.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                quickNums.forEach { num ->
                                    Surface(
                                        onClick = {
                                            dispatchAction(
                                                action = cardState.submitAction.ifBlank { "guess" },
                                                input = num.toString(),
                                                params = buildJsonObject {
                                                    put("guess", JsonPrimitive(num))
                                                    put("number", JsonPrimitive(num))
                                                },
                                            )
                                        },
                                        shape = CircleShape,
                                        color = colors.accentSoft,
                                        border = BorderStroke(1.dp, colors.accentBorder),
                                        modifier = Modifier.heightIn(min = 44.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "猜 $num",
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.accentPrimary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Dynamic text input when needed by server card OR spec fallback
                    val showInputBox = !cardUnavailable && (
                        cardState.needsInput == true ||
                            (cardState.needsInput == null && spec.promptPlaceholder.isNotBlank())
                        )
                    if (showInputBox) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = draftInput,
                                onValueChange = { draftInput = it },
                                placeholder = {
                                    Text(
                                        text = cardState.inputPlaceholder.ifBlank { spec.promptPlaceholder.ifBlank { "输入回应…" } },
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = {
                                    val toSend = draftInput.trim()
                                    if (toSend.isNotBlank()) {
                                        draftInput = ""
                                        dispatchAction(
                                            action = cardState.submitAction.ifBlank { null },
                                            input = toSend,
                                        )
                                    }
                                },
                                enabled = !cardState.isLoading && draftInput.isNotBlank(),
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "发送",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    // Dynamic server quick_actions OR fallback primary CTA (every button >= 44dp!)
                    if (cardUnavailable) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            OutlinedButton(
                                onClick = { dispatchAction(resolveInitialDailyFlipAction(spec)) },
                                enabled = !cardState.isLoading,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, colors.warmLampBorder),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = colors.warmLamp,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "重新检测同步",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.warmLamp,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    } else if (cardState.quickActions.isNotEmpty()) {
                        // Exclude already-rendered binary A/B quick actions when binary cards are shown
                        val renderedBinaryCards = isBinaryChoiceKind &&
                            (cardState.optionA.isNotBlank() || cardState.optionB.isNotBlank())
                        val remainingActions = if (renderedBinaryCards) {
                            cardState.quickActions.filterNot { qa ->
                                val actLower = qa.action.lowercase()
                                val isChoiceAction = actLower == "lock_user" ||
                                    actLower == "choose" ||
                                    actLower.endsWith(".choose")
                                val choiceVal = (qa.params["choice"] as? JsonPrimitive)?.content
                                isChoiceAction && (
                                    choiceVal.equals("A", ignoreCase = true) ||
                                        choiceVal.equals("B", ignoreCase = true)
                                    )
                            }
                        } else {
                            cardState.quickActions
                        }
                        if (remainingActions.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                remainingActions.forEach { qa ->
                                    val consumesDraft = qa.action.equals(cardState.submitAction, ignoreCase = true) &&
                                        qa.params.isEmpty()
                                    val triggerQuickAction: () -> Unit = {
                                        val toSend = if (consumesDraft) draftInput.trim() else ""
                                        if (consumesDraft && toSend.isNotBlank()) draftInput = ""
                                        dispatchAction(qa.action, toSend, qa.params)
                                    }
                                    when (qa.style.lowercase()) {
                                        "primary" -> Button(
                                            onClick = triggerQuickAction,
                                            enabled = !cardState.isLoading,
                                            shape = MaterialTheme.shapes.small,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = colors.accentPrimary,
                                                contentColor = colors.accentOnPrimary,
                                            ),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp),
                                        ) {
                                            Text(
                                                text = qa.label,
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                        "danger" -> OutlinedButton(
                                            onClick = triggerQuickAction,
                                            enabled = !cardState.isLoading,
                                            shape = MaterialTheme.shapes.small,
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = colors.coralAlertSoft,
                                                contentColor = colors.coralAlert,
                                            ),
                                            border = BorderStroke(1.dp, colors.coralAlertBorder),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp),
                                        ) {
                                            Text(
                                                text = qa.label,
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.coralAlert,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                        "ghost" -> Surface(
                                            onClick = triggerQuickAction,
                                            enabled = !cardState.isLoading,
                                            shape = MaterialTheme.shapes.small,
                                            color = colors.surfaceElevated,
                                            border = BorderStroke(1.dp, colors.hairlineRim),
                                            modifier = Modifier.heightIn(min = 44.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = qa.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colors.textSecondary,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                            }
                                        }
                                        else -> OutlinedButton(
                                            onClick = triggerQuickAction,
                                            enabled = !cardState.isLoading,
                                            shape = MaterialTheme.shapes.small,
                                            border = BorderStroke(1.dp, colors.accentBorder),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp),
                                        ) {
                                            Text(
                                                text = qa.label,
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
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = {
                                    val toSend = draftInput.trim()
                                    draftInput = ""
                                    dispatchAction(null, toSend)
                                },
                                enabled = !cardState.isLoading,
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = spec.primaryActionLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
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
