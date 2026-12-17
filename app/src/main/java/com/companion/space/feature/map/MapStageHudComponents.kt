package com.companion.space.feature.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import com.companion.space.ui.theme.rememberDecorativeFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.LocationHudFormatter
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.ui.components.LiveGpsStatusChip
import com.companion.space.ui.components.PrivacyBadge
import com.companion.space.ui.components.QuickLocationUploadButton
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.delay

/**
 * Isolated 15-second relative-time clock strictly scoped to GPS HUD leaves so top-level
 * [MapStageScreen] NEVER recomposes on periodic timestamp ticks.
 */
@Composable
internal fun rememberGpsHudClockMs(
    snapshotCapturedAt: Double?,
    lastSyncedAtMs: Long,
): Long {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(snapshotCapturedAt, lastSyncedAtMs) {
        nowMs = System.currentTimeMillis()
        while (true) {
            delay(15_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    return nowMs
}

/** Keep all three stage labels intact when text or live location status needs more space. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UnifiedLocationHeaderBar(
    selectedSegment: MapTopSegment,
    onSelectSegment: (MapTopSegment) -> Unit,
    precision: String,
    isSharingActive: Boolean,
    isStealthActive: Boolean,
    onOpenPrivacySheet: () -> Unit,
    isLiveEarthActive: Boolean,
    canUseLiveEarth: Boolean,
    onToggleEarthCard: () -> Unit,
    showEarthMenu: Boolean,
    onOpenEarthMenu: () -> Unit,
    onDismissEarthMenu: () -> Unit,
    onForceRefreshEarth: () -> Unit,
    onOpenTravelPlanSheet: () -> Unit,
    showCompactGpsPill: Boolean,
    isGpsHudExpanded: Boolean,
    gpsTelemetry: LocationLiveTelemetry,
    gpsSnapshot: LocationSnapshot?,
    isUploadingLocation: Boolean,
    onToggleGpsHud: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(colors.frostedCardStrong),
        contentAlignment = Alignment.Center,
    ) {
        val useIconOnlyPrivacy = MapGpsHudPolicy.shouldUseIconOnlyPrivacyBadge(
            availableWidthDp = maxWidth.value,
            fontScale = fontScale,
            showCompactGpsPill = showCompactGpsPill,
        )
        MapHeaderLayout(selectedSegment, onSelectSegment) {
            // Compact live GPS status pill (expands full telemetry & upload bar in live 3D Earth mode)
            AnimatedVisibility(
                visible = showCompactGpsPill,
                enter = fadeIn(animationSpec = BotanicalMotion.effectsDefault()) +
                    expandHorizontally(animationSpec = BotanicalMotion.spatialFast()),
                exit = fadeOut(animationSpec = BotanicalMotion.effectsDefault()) +
                    shrinkHorizontally(animationSpec = BotanicalMotion.spatialFast()),
                label = "header_compact_gps_pill",
            ) {
                MapTopGpsCompactPill(
                    telemetry = gpsTelemetry,
                    snapshot = gpsSnapshot,
                    isUploading = isUploadingLocation,
                    isStealthActive = isStealthActive,
                    isExpanded = isGpsHudExpanded,
                    onClick = onToggleGpsHud,
                )
            }

            // Trailing compact PrivacyBadge pill -> opens 位置隐私 sheet
            PrivacyBadge(
                precision = precision,
                isSharingActive = isSharingActive,
                isStealthActive = isStealthActive,
                compact = true,
                iconOnly = useIconOnlyPrivacy,
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onOpenPrivacySheet)
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .wrapContentSize(),
            )

            // Trailing compact Earth/Card toggle icon (tap toggles, long-press opens Refresh menu)
            Box {
                val toggleBg = if (isLiveEarthActive) colors.accentSoft else colors.surfaceElevated
                val toggleBorder = if (isLiveEarthActive) colors.accentBorder else colors.hairlineRim
                val toggleTint = if (isLiveEarthActive) colors.accentPrimary else colors.textSecondary
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .combinedClickable(
                            role = Role.Button,
                            onClick = if (canUseLiveEarth) onToggleEarthCard else onOpenEarthMenu,
                            onLongClickLabel = "打开地图菜单",
                            onLongClick = onOpenEarthMenu,
                        )
                        .padding(7.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(toggleBg)
                        .border(1.dp, toggleBorder, MaterialTheme.shapes.extraSmall),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isLiveEarthActive) Icons.Rounded.Map else Icons.Rounded.Public,
                        contentDescription = when {
                            !canUseLiveEarth -> "打开地图菜单"
                            isLiveEarthActive -> "切换为轻简卡片"
                            else -> "切换为实景地球"
                        },
                        tint = toggleTint,
                        modifier = Modifier.size(18.dp),
                    )
                }

                DropdownMenu(
                    expanded = showEarthMenu,
                    onDismissRequest = onDismissEarthMenu,
                ) {
                    if (canUseLiveEarth) {
                        DropdownMenuItem(
                            text = { Text(if (isLiveEarthActive) "切到轻简卡片" else "切到实景地球") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isLiveEarthActive) Icons.Rounded.Map else Icons.Rounded.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                onDismissEarthMenu()
                                onToggleEarthCard()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("出行与旅途陪伴") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.FlightTakeoff,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = onOpenTravelPlanSheet,
                    )
                    DropdownMenuItem(
                        text = { Text("刷新实景地球") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = onForceRefreshEarth,
                    )
                }
            }
        }
    }
}

@Composable
private fun MapHeaderLayout(
    selectedSegment: MapTopSegment,
    onSelectSegment: (MapTopSegment) -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        content = {
            MapStageSelector(selectedSegment, onSelectSegment)
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        },
    ) { (selector, controls), constraints ->
        val width = constraints.maxWidth
        val trailing = controls.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val inlineWidth = width - trailing.width - 6.dp.roundToPx()
        val stacked = inlineWidth < selector.maxIntrinsicWidth(Constraints.Infinity)
        val tabWidth = if (stacked) width else inlineWidth
        val tabs = selector.measure(constraints.copy(minWidth = tabWidth, maxWidth = tabWidth, minHeight = 0))
        val height = if (stacked) tabs.height + trailing.height else maxOf(tabs.height, trailing.height)
        layout(width, constraints.constrainHeight(height)) {
            tabs.placeRelative(0, if (stacked) 0 else (height - tabs.height) / 2)
            trailing.placeRelative(
                if (stacked) (width - trailing.width) / 2 else width - trailing.width,
                if (stacked) tabs.height else (height - trailing.height) / 2,
            )
        }
    }
}

@Composable
private fun MapStageSelector(
    selectedSegment: MapTopSegment,
    onSelectSegment: (MapTopSegment) -> Unit,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = Modifier
            .selectableGroup()
            .height(IntrinsicSize.Min)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MapTopSegment.entries.forEach { segment ->
            val isSelected = segment == selectedSegment
            val bgColor by animateColorAsState(
                targetValue = if (isSelected) colors.accentPrimary else colors.surfaceElevated,
                animationSpec = tween(160),
                label = "map_seg_bg",
            )
            val txtColor by animateColorAsState(
                targetValue = if (isSelected) colors.accentOnPrimary else colors.textSecondary,
                animationSpec = tween(160),
                label = "map_seg_txt",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .selectable(selected = isSelected, role = Role.Tab) { onSelectSegment(segment) }
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(bgColor)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = segment.label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = txtColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Compact header status pill for live 3D Earth mode: preserves the breathing GNSS/Tailscale dot
 * plus concise precision/connection state and toggles the full [MapTopGpsHudBar] overlay on tap.
 */
@Composable
internal fun MapTopGpsCompactPill(
    telemetry: LocationLiveTelemetry,
    snapshot: LocationSnapshot?,
    isUploading: Boolean,
    isStealthActive: Boolean,
    isExpanded: Boolean,
    onClick: () -> Unit,
) {
    val nowMs = rememberGpsHudClockMs(snapshot?.capturedAt, telemetry.lastSyncedAtMs)
    val colors = BotanicalTheme.colors
    val effectiveTelemetry = telemetry.copy(isUploading = isUploading)
    val syncAtMs = LocationHudFormatter.resolveEffectiveSyncAtMs(effectiveTelemetry, snapshot)
    val isFresh = syncAtMs > 0L && (nowMs - syncAtMs) in 0L..120_000L
    val compactLabel = MapGpsHudPolicy.formatCompactPillLabel(
        telemetry = effectiveTelemetry,
        snapshot = snapshot,
        isUploading = isUploading,
        isStealthActive = isStealthActive,
    )
    val pillContentDescription = MapGpsHudPolicy.buildCompactPillContentDescription(
        telemetry = effectiveTelemetry,
        snapshot = snapshot,
        nowMs = nowMs,
        isUploading = isUploading,
        isStealthActive = isStealthActive,
        isExpanded = isExpanded,
    )

    val dotColor by animateColorAsState(
        targetValue = when {
            isUploading -> colors.warmLamp
            isStealthActive -> colors.warmLamp
            !effectiveTelemetry.isOnline -> colors.coralAlert
            effectiveTelemetry.isVpnConnected -> colors.success
            isFresh -> colors.accentPrimary
            else -> colors.textTertiary
        },
        animationSpec = tween(220),
        label = "gps_compact_dot_color",
    )
    val dotPulsing = !isStealthActive && effectiveTelemetry.isOnline && isFresh

    val containerColor by animateColorAsState(
        targetValue = when {
            isExpanded -> colors.accentSoft
            isUploading -> colors.warmLampSoft
            !effectiveTelemetry.isOnline -> colors.coralAlertSoft
            else -> colors.surfaceElevated
        },
        animationSpec = tween(180),
        label = "gps_compact_pill_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isExpanded -> colors.accentBorder
            isUploading -> colors.warmLampBorder
            !effectiveTelemetry.isOnline -> colors.coralAlertBorder
            else -> colors.hairlineRim
        },
        animationSpec = tween(180),
        label = "gps_compact_pill_border",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            isExpanded -> colors.accentPrimary
            isUploading -> colors.textPrimary
            !effectiveTelemetry.isOnline -> colors.coralAlert
            else -> colors.textSecondary
        },
        animationSpec = tween(180),
        label = "gps_compact_pill_fg",
    )
    val chevronRotationState = animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = BotanicalMotion.spatialFast(),
        label = "gps_compact_chevron_rot",
    )

    Row(
        modifier = Modifier
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .wrapContentSize()
            .heightIn(min = 34.dp)
            .clip(CircleShape)
            .background(containerColor)
            .border(BorderStroke(1.dp, borderColor), CircleShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                stateDescription = if (isExpanded) "已展开" else "已收起"
                contentDescription = pillContentDescription
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (isUploading) {
            CircularProgressIndicator(
                modifier = Modifier.size(11.dp),
                strokeWidth = 1.6.dp,
                color = colors.warmLamp,
            )
        } else {
            Box(
                modifier = Modifier.size(9.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (dotPulsing) {
                    GpsCompactPulsingHalo(color = dotColor)
                }
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
        Text(
            text = compactLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = textColor.copy(alpha = 0.85f),
            modifier = Modifier
                .size(15.dp)
                .graphicsLayer { rotationZ = chevronRotationState.value },
        )
    }
}

@Composable
private fun GpsCompactPulsingHalo(color: Color) {
    // Read pulseScaleState.value strictly inside graphicsLayer draw phase -> 0 recompositions/frame!
    val pulseScaleState = rememberDecorativeFloat(
        initialValue = 0.9f,
        targetValue = 1.38f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "gps_compact_pulse_scale",
    )
    Box(
        modifier = Modifier
            .size(8.dp)
            .graphicsLayer {
                val s = pulseScaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(color.copy(alpha = 0.28f)),
    )
}

@Composable
internal fun LiveGlobeExpandedGpsOverlay(
    visible: Boolean,
    telemetry: LocationLiveTelemetry,
    snapshot: LocationSnapshot?,
    isUploading: Boolean,
    isStealthActive: Boolean,
    onUploadLocationNow: () -> Unit,
    onOpenPrivacySheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(
            animationSpec = BotanicalMotion.spatialDefault(),
            expandFrom = Alignment.Top,
        ) + fadeIn(animationSpec = BotanicalMotion.effectsDefault()),
        exit = shrinkVertically(
            animationSpec = BotanicalMotion.spatialDefault(),
            shrinkTowards = Alignment.Top,
        ) + fadeOut(animationSpec = BotanicalMotion.effectsDefault()),
        label = "live_globe_gps_hud_overlay",
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.frostedCardStrong,
            shadowElevation = if (colors.isDark) 6.dp else 4.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                MapTopGpsHudBar(
                    telemetry = telemetry,
                    snapshot = snapshot,
                    isUploading = isUploading,
                    isStealthActive = isStealthActive,
                    onUploadLocationNow = onUploadLocationNow,
                    onOpenPrivacySheet = onOpenPrivacySheet,
                )
                HorizontalDivider(
                    color = colors.hairlineRim.copy(alpha = 0.75f),
                    thickness = 0.75.dp,
                )
            }
        }
    }
}

@Composable
internal fun MapTopGpsHudBar(
    telemetry: LocationLiveTelemetry,
    snapshot: LocationSnapshot?,
    isUploading: Boolean,
    isStealthActive: Boolean,
    onUploadLocationNow: () -> Unit,
    onOpenPrivacySheet: () -> Unit,
) {
    val nowMs = rememberGpsHudClockMs(snapshot?.capturedAt, telemetry.lastSyncedAtMs)
    val colors = BotanicalTheme.colors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.frostedCardStrong)
            .padding(start = 12.dp, end = 12.dp, top = 5.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LiveGpsStatusChip(
            telemetry = telemetry.copy(isUploading = isUploading),
            snapshot = snapshot,
            nowMs = nowMs,
            onClick = onOpenPrivacySheet,
            modifier = Modifier.weight(1f),
        )
        QuickLocationUploadButton(
            isUploading = isUploading,
            enabled = !isStealthActive,
            onClick = onUploadLocationNow,
        )
    }
}
