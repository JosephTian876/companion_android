package com.companion.space.feature.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapStoryArc
import com.companion.space.core.model.WindowMicroInteraction
import com.companion.space.ui.components.CardHeaderRhythmSpec
import com.companion.space.ui.components.CompactCircleIconButton
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalAtmosphereCanvas
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Decision 4 #1:「推窗见她」Botanical Warm Paper Atmospheric Window with 3 afterglow micro-interactions
 * (`递热饮` / `轻轻碰她` / `寄此刻`) and on-demand quick-chat trigger, zero heavy WebGL cold start!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WindowPeerAtmosphereCard(
    roleName: String,
    presence: CompanionPresence,
    customAvatarPath: String,
    scene: MapSceneState?,
    isSceneLoading: Boolean,
    isSendingMicroInteraction: Boolean,
    lastMicroInteractionFeedback: String?,
    onRefreshScene: () -> Unit,
    onSendMicroInteraction: (WindowMicroInteraction) -> Unit,
    onOpenIndoor: () -> Unit,
    onOpenQuickChat: () -> Unit = {},
) {
    val colors = BotanicalTheme.colors
    val avatarUrl = customAvatarPath.trim().ifBlank { presence.avatarUrl }

    GlassCard(
        containerColor = colors.frostedCardStrong,
        cornerRadius = BotanicalRadius.Stage,
        contentPadding = PaddingValues(0.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Soft corner ambient wash only (showParticles = false avoids stray dots over warm paper typography)
            BotanicalAtmosphereCanvas(
                weather = presence.weather,
                enabled = true,
                isOnline = true,
                showParticles = false,
                modifier = Modifier.matchParentSize(),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompanionAvatar(
                        avatarUrl = avatarUrl,
                        roleName = roleName,
                        isPaired = true,
                        modifier = Modifier.size(44.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Text(
                                text = "推窗见${roleName}",
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Surface(
                                shape = CircleShape,
                                color = colors.warmLampSoft,
                                border = BorderStroke(0.75.dp, colors.warmLampBorder),
                            ) {
                                Text(
                                    text = "此刻小窗",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = colors.warmLamp,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        val locPath = listOf(
                            scene?.city.orEmpty().ifBlank { presence.localCity },
                            scene?.placeName.orEmpty().ifBlank { presence.placeName },
                            scene?.roomName.orEmpty().ifBlank { presence.room },
                        ).filter { it.isNotBlank() }.distinct().joinToString(" · ").ifBlank { "窗边陪伴空间" }
                        Text(
                            text = locPath,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    CompactCircleIconButton(onClick = onRefreshScene) {
                        if (isSceneLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.accentPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新此刻小窗",
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(CardHeaderRhythmSpec.CircleIconGlyphSize),
                            )
                        }
                    }
                }

                val atmosphereLine = listOf(
                    scene?.timeLabel.orEmpty().ifBlank { presence.localTimeDisplay },
                    scene?.weatherLabel.orEmpty().ifBlank { presence.weather.label },
                    scene?.weatherTempC?.let { "${it.toInt()}°C" } ?: presence.weather.temperatureC?.let { "${it.toInt()}°C" }.orEmpty(),
                    scene?.characterMood.orEmpty().ifBlank { presence.moodLabel },
                ).filter { it.isNotBlank() }.joinToString(" · ")
                if (atmosphereLine.isNotBlank()) {
                    Text(
                        text = atmosphereLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.surfaceElevated.copy(alpha = 0.94f))
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = scene?.narrative?.ifBlank { null }
                            ?: presence.shortQuote.ifBlank { "暖灯落在书桌一角，${roleName}正在安静地等你推窗看看。" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                    )
                }

                // 3 Tactile Afterglow Micro-Interaction Pills (afterglow.record -> natural chat recall!)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "轻触即达 · 记入此刻余韵",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WindowMicroInteraction.entries.forEach { action ->
                            Surface(
                                onClick = { if (!isSendingMicroInteraction) onSendMicroInteraction(action) },
                                enabled = !isSendingMicroInteraction,
                                shape = MaterialTheme.shapes.small,
                                color = colors.warmLampSoft,
                                border = BorderStroke(1.dp, colors.warmLampBorder),
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Text(text = action.emoji, style = MaterialTheme.typography.labelLarge)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = action.label,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.warmLamp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    AnimatedVisibility(visible = !lastMicroInteractionFeedback.isNullOrBlank()) {
                        lastMicroInteractionFeedback?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accentPrimary,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onOpenQuickChat,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.hairlineRim),
                        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChatBubbleOutline,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "轻聊",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenIndoor,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "走进室内平面图",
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
}

/**
 * Decision 4 #5: Collapsible 1-line Micro-Story Arc strip shown ONLY when the server provides
 * an active serialized story arc (never fabricated locally). Starts collapsed by default.
 */
@Composable
internal fun MapStoryArcStrip(
    arc: MapStoryArc,
    modifier: Modifier = Modifier,
) {
    if (arc.chapters.isEmpty()) return
    val colors = BotanicalTheme.colors
    var selectedChapterIdx by remember(arc.arcId, arc.currentIndex) {
        mutableIntStateOf(arc.currentIndex.coerceIn(0, arc.chapters.lastIndex))
    }
    var expanded by rememberSaveable(arc.arcId) { mutableStateOf(false) }
    val activeChapter = arc.chapters.getOrNull(selectedChapterIdx)
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = BotanicalMotion.spatialFast(),
        label = "story_arc_chevron_rot",
    )

    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        containerColor = colors.frostedCard,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = arc.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "· 第 ${selectedChapterIdx + 1}/${arc.chapters.size} 幕",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起剧情篇章" else "展开剧情篇章",
                    tint = colors.accentPrimary,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevronRotation },
                )
            }

            if (expanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    arc.chapters.forEachIndexed { idx, chapter ->
                        val isSelected = idx == selectedChapterIdx
                        Surface(
                            onClick = { selectedChapterIdx = idx },
                            shape = CircleShape,
                            color = when {
                                isSelected -> colors.accentPrimary
                                chapter.completed -> colors.accentSoft
                                else -> colors.surfaceElevated
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isSelected -> colors.accentPrimary
                                    chapter.completed -> colors.accentBorder
                                    else -> colors.hairlineRim
                                },
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (chapter.completed && !isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = colors.accentPrimary,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                                Text(
                                    text = "${idx + 1}. ${chapter.title}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (isSelected) colors.accentOnPrimary else colors.textPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                activeChapter?.let { ch ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (ch.placeName.isNotBlank()) {
                            Text(
                                text = ch.placeName,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                            )
                        }
                        if (ch.vignette.isNotBlank()) {
                            Text(
                                text = ch.vignette,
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

/**
 * Decision 4 #6: Sleek `···` Map Tools Drawer Sheet tucking 80% of GIS/power-user controls out of
 * the primary canvas while preserving instant 1-tap access to 3D Globe, Privacy, Places, Travel,
 * and Historical Footprint Claim.
 */
@Composable
internal fun MapToolsDrawerSheet(
    isLiveEarthActive: Boolean,
    canUseLiveEarth: Boolean,
    unclaimedFootprintCount: Int,
    onToggleEarthCard: () -> Unit,
    onOpenPrivacySheet: () -> Unit,
    onOpenPlacesSheet: () -> Unit,
    onOpenTravelPlanSheet: () -> Unit,
    onClaimHistoricalFootprints: () -> Unit,
    onForceRefreshEarth: () -> Unit,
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
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "地图与空间工具箱",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "日常保持轻简暖纸视野，需要时按需展开 3D 地球与进阶工具",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            if (canUseLiveEarth) {
                MapDrawerActionRow(
                    icon = if (isLiveEarthActive) Icons.Rounded.Map else Icons.Rounded.Public,
                    title = if (isLiveEarthActive) "切回轻简暖纸视图" else "展开 3D 实景地球",
                    subtitle = if (isLiveEarthActive) "更省电、零延迟切换此刻小窗与轨迹" else "按需开启 WebGL 3D 地球与街景飞掠",
                    highlighted = !isLiveEarthActive,
                    onClick = {
                        onDismiss()
                        onToggleEarthCard()
                    },
                )
            }

            MapDrawerActionRow(
                icon = Icons.Rounded.Security,
                title = "位置隐私与精准度守护",
                subtitle = "随时切换仅前台 / 隐身 1 小时或撤回云端坐标",
                onClick = {
                    onDismiss()
                    onOpenPrivacySheet()
                },
            )

            MapDrawerActionRow(
                icon = Icons.Rounded.Place,
                title = "常用地点与电子围栏",
                subtitle = "管理家、公司等常用地点，触发归途亮灯仪式",
                onClick = {
                    onDismiss()
                    onOpenPlacesSheet()
                },
            )

            MapDrawerActionRow(
                icon = Icons.Rounded.FlightTakeoff,
                title = "出行与旅途陪伴计划",
                subtitle = "记录航班或高铁行程，享受旅途节奏关怀",
                onClick = {
                    onDismiss()
                    onOpenTravelPlanSheet()
                },
            )

            if (unclaimedFootprintCount > 0) {
                MapDrawerActionRow(
                    icon = Icons.Rounded.History,
                    title = "认领历史足迹与旧照片（${unclaimedFootprintCount} 条）",
                    subtitle = "将升级前留存的历史照片钉与相册安全归属回当前空间",
                    highlighted = true,
                    onClick = {
                        onDismiss()
                        onClaimHistoricalFootprints()
                    },
                )
            }

            if (canUseLiveEarth) {
                MapDrawerActionRow(
                    icon = Icons.Rounded.Refresh,
                    title = "刷新 3D 地图渲染会话",
                    subtitle = "画面异常或切换网络后一键重建渲染器",
                    onClick = {
                        onDismiss()
                        onForceRefreshEarth()
                    },
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun MapDrawerActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (highlighted) colors.accentSoft else colors.surfaceElevated,
        border = BorderStroke(1.dp, if (highlighted) colors.accentBorder else colors.hairlineRim),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) colors.accentPrimary else colors.textSecondary,
                modifier = Modifier.size(21.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
