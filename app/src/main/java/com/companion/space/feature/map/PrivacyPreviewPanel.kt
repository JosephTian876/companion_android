package com.companion.space.feature.map

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.feature.home.TravelCardCopy
import com.companion.space.ui.components.CardHeaderRhythmSpec
import com.companion.space.ui.components.CompactCircleIconButton
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.LiveGpsStatusChip
import com.companion.space.ui.components.PrivacyBadge
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivacyPreviewPanel(
    roleName: String,
    snapshot: LocationSnapshot?,
    settings: PrivacySettings,
    isSharingActive: Boolean,
    savedPlaces: List<SavedPlace>,
    isBusy: Boolean,
    onToggleSharing: (Boolean) -> Unit,
    onSelectLocationMode: (LocationShareMode) -> Unit = { mode -> onToggleSharing(mode != LocationShareMode.OFF) },
    onUpdateActivityNote: (String) -> Unit = {},
    onPauseStealthOneHour: () -> Unit,
    onResumeFromStealth: () -> Unit,
    onRevokeServerLocation: () -> Unit,
    onUploadNow: () -> Unit,
    onOpenPlacesSheet: () -> Unit,
    travelState: TravelLiveSnapshot = TravelLiveSnapshot(),
    onOpenTravelPlanSheet: () -> Unit = {},
    latestTrailPoint: LocationTrailPoint? = null,
    hasLocationPermission: Boolean = true,
    onRequestLocationPermission: () -> Unit = {},
    telemetry: LocationLiveTelemetry = LocationLiveTelemetry(),
    isUploadingLocation: Boolean = false,
    showMapCalibration: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val stealthActive = settings.isLocationStealthActive()
    val amap = snapshot?.resolvedAmap
    var showPreciseDetails by remember { mutableStateOf(false) }
    var noteInput by remember(settings.locationActivityNote) {
        mutableStateOf(settings.locationActivityNote)
    }
    var liveNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val effectiveSharingOn = settings.locationSharingEnabled && !stealthActive
    LaunchedEffect(snapshot?.capturedAt, telemetry.lastSyncedAtMs, effectiveSharingOn) {
        liveNowMs = System.currentTimeMillis()
        if (!effectiveSharingOn && snapshot == null) return@LaunchedEffect
        while (true) {
            delay(15_000L)
            liveNowMs = System.currentTimeMillis()
        }
    }
    val liveDisplay = remember(
        effectiveSharingOn,
        stealthActive,
        hasLocationPermission,
        snapshot,
        latestTrailPoint,
        savedPlaces,
    ) {
        resolveUserLocationDisplayState(
            locationSharingEnabled = effectiveSharingOn,
            isStealthActive = stealthActive,
            hasLocationPermission = hasLocationPermission,
            snapshot = snapshot?.takeIf { effectiveSharingOn },
            latestTrailPoint = latestTrailPoint?.takeIf { effectiveSharingOn },
            savedPlaces = savedPlaces,
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Transparent Privacy Preview Card
        GlassCard(containerColor = colors.frostedCardStrong) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "隐私透明预览",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CompactCircleIconButton(
                        onClick = { liveNowMs = System.currentTimeMillis() },
                        enabled = !isBusy,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新本机预览时间",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(CardHeaderRhythmSpec.CircleIconGlyphSize),
                        )
                    }
                    PrivacyBadge(
                        precision = snapshot?.addressPrecision ?: "district",
                        isSharingActive = effectiveSharingOn,
                        isStealthActive = stealthActive,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                    .padding(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "此刻展示给${roleName}的位置描述",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    val headline = if (!effectiveSharingOn) {
                        "当前未共享位置（默认关闭）"
                    } else if (effectiveSharingOn && hasLocationPermission && snapshot == null && latestTrailPoint == null) {
                        "正在获取精准定位…"
                    } else {
                        liveDisplay.text
                    }
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium.copy(
                            textDecoration = if (liveDisplay.needsPermissionAction) {
                                TextDecoration.Underline
                            } else {
                                TextDecoration.None
                            },
                        ),
                        color = if (liveDisplay.needsPermissionAction) colors.accentPrimary else colors.textPrimary,
                        modifier = if (liveDisplay.needsPermissionAction) {
                            Modifier.clickable(onClick = onRequestLocationPermission)
                        } else {
                            Modifier
                        },
                    )
                    if (liveDisplay.subtitle.isNotBlank()) {
                        Text(
                            text = liveDisplay.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            LiveGpsStatusChip(
                telemetry = telemetry.copy(isUploading = telemetry.isUploading || isUploadingLocation),
                snapshot = snapshot,
                nowMs = liveNowMs,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(12.dp))

            val hasCoordinateFix = (snapshot != null && (snapshot.available || snapshot.latitude != 0.0 || snapshot.longitude != 0.0)) ||
                (latestTrailPoint != null && (latestTrailPoint.latitude != 0.0 || latestTrailPoint.longitude != 0.0))
            val isActivelyResolving = isBusy && effectiveSharingOn && hasLocationPermission
            val fallbackArea = when {
                isActivelyResolving -> "正在解析…"
                !effectiveSharingOn && !hasCoordinateFix -> "尚未开启"
                !hasLocationPermission && !hasCoordinateFix -> "需要定位权限"
                hasCoordinateFix -> "暂未解析到行政区（离线或未配置地理编码）"
                else -> "暂无位置记录"
            }
            val fallbackStreet = when {
                isActivelyResolving -> "正在解析…"
                !effectiveSharingOn && !hasCoordinateFix -> "尚未开启"
                hasCoordinateFix -> "暂无街道商圈信息"
                else -> "尚未获取"
            }
            val fallbackLandmark = when {
                isActivelyResolving -> "正在解析…"
                !effectiveSharingOn && !hasCoordinateFix -> "尚未开启"
                hasCoordinateFix -> "附近暂无已匹配地标"
                else -> "尚未获取"
            }
            val fallbackCoords = if (isActivelyResolving) "正在定位…" else "尚未获取"

            val districtDesc = amap?.areaLabel?.ifBlank {
                listOf(amap.city, amap.district).filter { it.isNotBlank() }.joinToString(" ")
            }.orEmpty().ifBlank {
                if (liveDisplay.text.contains(" · ") && !liveDisplay.text.startsWith("已共享当前位置")) {
                    liveDisplay.text.substringBefore(" · ")
                } else {
                    fallbackArea
                }
            }
            val streetDesc = amap?.streetLabel?.ifBlank {
                listOf(amap.street, amap.businessArea).filter { it.isNotBlank() }.joinToString(" · ")
            }.orEmpty().ifBlank {
                if (liveDisplay.text.contains(" · ") && !liveDisplay.text.startsWith("已共享当前位置")) {
                    liveDisplay.text.substringAfter(" · ")
                } else {
                    fallbackStreet
                }
            }
            val landmarkDesc = amap?.poi?.ifBlank { amap.preciseLabel }.orEmpty().ifBlank {
                snapshot?.place?.takeIf { it.matched }?.name.orEmpty().ifBlank { fallbackLandmark }
            }

            val calibrationLabel = formatMapCalibrationLabel(
                snapshot?.coordSystem ?: latestTrailPoint?.coordSystem,
                settings.coordSystemMode,
            )
            val exactLat = snapshot?.exactLatitude ?: snapshot?.latitude?.takeIf { it != 0.0 }
                ?: latestTrailPoint?.latitude?.takeIf { it != 0.0 }
            val exactLon = snapshot?.exactLongitude ?: snapshot?.longitude?.takeIf { it != 0.0 }
                ?: latestTrailPoint?.longitude?.takeIf { it != 0.0 }
            val accuracyM = snapshot?.accuracyM?.takeIf { it > 0.0 }
                ?: latestTrailPoint?.accuracyMeters?.toDouble()?.takeIf { it > 0.0 }
            val coordSixDecimal = if (exactLat != null && exactLon != null) {
                if (accuracyM != null) {
                    String.format(Locale.US, "%.6f, %.6f (±%.0fm)", exactLat, exactLon, accuracyM)
                } else {
                    String.format(Locale.US, "%.6f, %.6f", exactLat, exactLon)
                }
            } else {
                fallbackCoords
            }

            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                MetadataLine("所在区域", districtDesc)
                MetadataLine("街道商圈", streetDesc)
                MetadataLine("附近地标", landmarkDesc)
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = colors.hairlineRim)

            // Calm collapsible technical footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable { showPreciseDetails = !showPreciseDetails }
                    .padding(top = 10.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (showPreciseDetails) "收起精准定位信息" else "查看精准定位信息",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textTertiary,
                )
                Icon(
                    imageVector = if (showPreciseDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(visible = showPreciseDetails) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.surfaceElevated)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showMapCalibration) {
                        MetadataLine("地图纠偏", calibrationLabel)
                    }
                    MetadataLine("精准经纬度", coordSixDecimal)
                }
            }
        }

        // 2. Location Mode Split (Off / Foreground-Only / Continuous Background) + Activity Note
        GlassCard {
            Text(
                text = "位置共享模式",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = when (settings.effectiveLocationShareMode) {
                    LocationShareMode.OFF -> "当前已关闭，不会上传任何位置信息"
                    LocationShareMode.FOREGROUND_ONLY -> "仅在打开应用时更新一次，后台零耗电"
                    LocationShareMode.CONTINUOUS_BACKGROUND -> "在常用地点静止自动省电，出门移动实时更新"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(modifier = Modifier.height(10.dp))
            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem(LocationShareMode.OFF, "关闭"),
                    SegmentedTabItem(LocationShareMode.FOREGROUND_ONLY, "仅前台"),
                    SegmentedTabItem(LocationShareMode.CONTINUOUS_BACKGROUND, "持续后台"),
                ),
                selectedValue = settings.effectiveLocationShareMode,
                onSelect = { mode -> if (!stealthActive || mode == LocationShareMode.OFF) onSelectLocationMode(mode) },
            )

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = colors.hairlineRim)
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.EditNote,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "此刻活动备注（同步给${roleName}）",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it.take(60) },
                    placeholder = {
                        Text(
                            text = "例如：在咖啡馆看书、下班路上…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = {
                        if (noteInput.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    noteInput = ""
                                    onUpdateActivityNote("")
                                },
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除备注", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { onUpdateActivityNote(noteInput.trim()) },
                    enabled = !isBusy,
                ) {
                    Icon(Icons.Rounded.Send, contentDescription = "更新活动备注", tint = colors.accentPrimary)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("喝咖啡休息", "在通勤路上", "安静学习中", "外出散步", "忙完准备回家").forEach { preset ->
                    AssistChip(
                        onClick = {
                            noteInput = preset
                            onUpdateActivityNote(preset)
                        },
                        shape = MaterialTheme.shapes.small,
                        label = { Text(preset, maxLines = 1, softWrap = false) },
                    )
                }
            }
        }

        // 3. Uniform 2×2 Bento Quick-Action Tile Grid (Zero uneven heights, zero orphan wraps!)
        GlassCard {
            Text(
                text = "一键隐私控制",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoPrivacyActionTile(
                    icon = if (isSharingActive) Icons.Rounded.PauseCircleOutline else Icons.Rounded.PlayCircleOutline,
                    label = if (isSharingActive) "停止共享" else "仅前台共享",
                    containerColor = if (isSharingActive) colors.surfaceElevated else colors.accentSoft,
                    borderColor = if (isSharingActive) colors.hairlineRim else colors.accentBorder,
                    contentColor = if (isSharingActive) colors.textPrimary else colors.accentPrimary,
                    enabled = !isBusy && !stealthActive,
                    onClick = { onToggleSharing(!isSharingActive) },
                    modifier = Modifier.weight(1f),
                )

                BentoPrivacyActionTile(
                    icon = Icons.Rounded.VisibilityOff,
                    label = if (stealthActive) "结束隐身" else "隐身 1 小时",
                    containerColor = if (stealthActive) colors.warmLampSoft else colors.surfaceElevated,
                    borderColor = if (stealthActive) colors.warmLampBorder else colors.hairlineRim,
                    contentColor = if (stealthActive) colors.warmLamp else colors.textPrimary,
                    enabled = !isBusy,
                    onClick = if (stealthActive) onResumeFromStealth else onPauseStealthOneHour,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoPrivacyActionTile(
                    icon = Icons.Rounded.MyLocation,
                    label = if (isUploadingLocation) "精准上报中…" else "立即上报定位",
                    containerColor = colors.accentSoft,
                    borderColor = colors.accentBorder,
                    contentColor = colors.accentPrimary,
                    enabled = !isBusy && !isUploadingLocation && !stealthActive,
                    isLoading = isUploadingLocation,
                    onClick = onUploadNow,
                    modifier = Modifier.weight(1f),
                )

                BentoPrivacyActionTile(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "清空云端位置",
                    containerColor = colors.coralAlertSoft,
                    borderColor = colors.coralAlertBorder,
                    contentColor = colors.coralAlert,
                    enabled = !isBusy,
                    onClick = onRevokeServerLocation,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 3. Travel & Flight Companion Quick Card
        GlassCard(
            onClick = onOpenTravelPlanSheet,
            contentPadding = PaddingValues(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.accentSoft)
                        .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FlightTakeoff,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "出行与旅途陪伴",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (travelState.isActivelyTraveling) {
                            "${TravelCardCopy.formatPhaseHeadline(travelState)} · ${TravelCardCopy.formatPhaseSubtitle(travelState)}"
                        } else {
                            "设置出行计划 / 航班号，或调整「${travelState.reactionMode.shortTitle}」旅途陪伴节奏"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "管理出行与旅途陪伴",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // 4. Saved Places Management Card
        GlassCard(
            onClick = onOpenPlacesSheet,
            contentPadding = PaddingValues(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.warmLampSoft)
                        .border(1.dp, colors.warmLampBorder, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Place,
                        contentDescription = null,
                        tint = colors.warmLamp,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "常用地点管理",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (savedPlaces.isEmpty()) {
                            "添加「家」「公司」等常去地点，静止时自动省电，伙伴也能看到更温馨的地点称呼"
                        } else {
                            "已添加 ${savedPlaces.size} 个常用地点 · 点击管理"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "管理常用地点",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun BentoPrivacyActionTile(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    borderColor: Color,
    contentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    isLoading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(74.dp),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = contentColor,
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (enabled) contentColor else contentColor.copy(alpha = 0.45f),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = if (enabled) contentColor else contentColor.copy(alpha = 0.45f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun formatMapCalibrationLabel(
    snapshotCoordSystem: String?,
    configuredMode: CoordSystemMode,
): String = when (configuredMode) {
    CoordSystemMode.AUTO -> "自动适配"
    CoordSystemMode.WGS84 -> "国际地图"
    CoordSystemMode.GCJ02 -> "国内地图"
}.let { fallback ->
    when (snapshotCoordSystem?.lowercase()) {
        "gcj02", "gcj-02" -> if (configuredMode == CoordSystemMode.AUTO) "自动适配（国内）" else "国内地图"
        "wgs84", "wgs-84" -> if (configuredMode == CoordSystemMode.AUTO) "自动适配（国际）" else "国际地图"
        else -> fallback
    }
}

@Composable
private fun MetadataLine(label: String, value: String) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Standalone reusable modal bottom sheet exposing [PrivacyPreviewPanel] directly from Home
 * or Settings when the map tab is hidden (preserves 1-hour stealth, cloud location
 * revocation, activity note, and Saved Places management 100% intact).
 */
@Composable
fun PrivacyPreviewBottomSheet(
    roleName: String,
    snapshot: LocationSnapshot?,
    settings: PrivacySettings,
    isSharingActive: Boolean,
    savedPlaces: List<SavedPlace>,
    isBusy: Boolean,
    onToggleSharing: (Boolean) -> Unit,
    onSelectLocationMode: (LocationShareMode) -> Unit,
    onUpdateActivityNote: (String) -> Unit,
    onPauseStealthOneHour: () -> Unit,
    onResumeFromStealth: () -> Unit,
    onRevokeServerLocation: () -> Unit,
    onUploadNow: () -> Unit,
    onOpenPlacesSheet: () -> Unit,
    travelState: TravelLiveSnapshot = TravelLiveSnapshot(),
    onOpenTravelPlanSheet: () -> Unit = {},
    latestTrailPoint: LocationTrailPoint? = null,
    hasLocationPermission: Boolean = true,
    onRequestLocationPermission: () -> Unit = {},
    telemetry: LocationLiveTelemetry = LocationLiveTelemetry(),
    isUploadingLocation: Boolean = false,
    showMapCalibration: Boolean = false,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    CompanionBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.accentSoft)
                            .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "位置与隐私守护",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "随时隐身、撤回云端位置或管理家与公司称呼",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                CompactCircleIconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            PrivacyPreviewPanel(
                roleName = roleName,
                snapshot = snapshot,
                settings = settings,
                isSharingActive = isSharingActive,
                savedPlaces = savedPlaces,
                isBusy = isBusy,
                onToggleSharing = onToggleSharing,
                onSelectLocationMode = onSelectLocationMode,
                onUpdateActivityNote = onUpdateActivityNote,
                onPauseStealthOneHour = onPauseStealthOneHour,
                onResumeFromStealth = onResumeFromStealth,
                onRevokeServerLocation = onRevokeServerLocation,
                onUploadNow = onUploadNow,
                onOpenPlacesSheet = onOpenPlacesSheet,
                travelState = travelState,
                onOpenTravelPlanSheet = onOpenTravelPlanSheet,
                latestTrailPoint = latestTrailPoint,
                hasLocationPermission = hasLocationPermission,
                onRequestLocationPermission = onRequestLocationPermission,
                telemetry = telemetry,
                isUploadingLocation = isUploadingLocation,
                showMapCalibration = showMapCalibration,
            )

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
