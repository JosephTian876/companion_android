package com.companion.space.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.ShortcutPermissionHelper
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.HapticIntensity
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.network.AvatarSyncState
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.settingAnchor
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.CompanionSwitch
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsAppearanceSectionCard(
    state: SettingsUiState,
    iconState: AppIconUiState,
    themeModeTitle: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDynamicAvatarThemeEnabled: (Boolean) -> Unit,
    onSetAccentPalette: (AccentPalettePreset) -> Unit,
    onSetFrostedDepth: (Float) -> Unit,
    interactionPreferences: @Composable () -> Unit,
    onSelectCropTarget: (LocalMediaCropTarget) -> Unit,
    onResyncCompanionAvatar: () -> Unit = {},
    onOpenAppIconSheet: () -> Unit,
    onPinCompanionAvatar: (displayName: String, preferredAvatarUrl: String) -> Unit,
    onDismissShortcutPermissionGuide: () -> Unit = {},
    onClearIconFeedback: () -> Unit,
    onSetAtmosphereParticlesEnabled: (Boolean) -> Unit,
    onSetShowCottageScheduleCapsule: (Boolean) -> Unit,
    onSetHapticIntensity: (HapticIntensity) -> Unit,
    onSetLiveUpdatesEnabled: (Boolean) -> Unit,
    resetAvatarAction: @Composable () -> Unit,
    hapticTestAction: @Composable () -> Unit,
    focusCoordinator: SettingsFocusCoordinator?,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val activePaletteLabel = if (state.settings.dynamicAvatarThemeEnabled) {
        "随头像取色"
    } else {
        state.settings.accentPalette.title
    }

    GentleSettingsCategoryCard(
        icon = Icons.Rounded.Palette,
        iconTint = colors.warmLamp,
        title = SettingsHubCategory.APPEARANCE.title,
        summary = "$themeModeTitle · $activePaletteLabel · ${iconState.activePreset.title}",
        badgeText = "同步小组件",
        expanded = expanded,
        onToggle = onToggleExpanded,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.APP_THEME_MODE, focusCoordinator),
        ) {
            Text(
                text = "主题外观",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(8.dp))

            val themeRows = listOf(
                listOf(ThemeMode.SYSTEM to "跟随系统", ThemeMode.LIGHT to "温润浅纸"),
                listOf(ThemeMode.DARK to "深翠暗夜", ThemeMode.ATMOSPHERE_AUTO to "随伙伴昼夜"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                themeRows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowItems.forEach { (mode, label) ->
                            val selected = state.settings.themeMode == mode
                            Surface(
                                onClick = { onSetThemeMode(mode) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp),
                                shape = MaterialTheme.shapes.small,
                                color = if (selected) colors.accentSoft else colors.surfaceElevated,
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) colors.accentPrimary else colors.hairlineRim,
                                ),
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        color = if (selected) colors.accentPrimary else colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "主题色板（随头像取色 + 7 套护眼配色，同步刷新桌面小组件）",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        val dynamicSelected = state.settings.dynamicAvatarThemeEnabled
        val dynamicPreviewColor = BotanicalTheme.dynamicAvatarSeedColor ?: colors.accentPrimary
        Surface(
            onClick = { onSetDynamicAvatarThemeEnabled(!dynamicSelected) },
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.APP_DYNAMIC_AVATAR_THEME, focusCoordinator),
            shape = MaterialTheme.shapes.small,
            color = if (dynamicSelected) colors.accentSoft else colors.surfaceElevated,
            border = BorderStroke(
                width = if (dynamicSelected) 1.5.dp else 1.dp,
                color = if (dynamicSelected) colors.accentPrimary else colors.hairlineRim,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(dynamicPreviewColor.copy(alpha = 0.18f))
                        .border(1.5.dp, dynamicPreviewColor, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = dynamicPreviewColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "随伙伴头像自动取色",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (dynamicSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (dynamicSelected) colors.accentPrimary else colors.textPrimary,
                    )
                    Text(
                        text = if (dynamicSelected) {
                            "已按当前伙伴头像柔和染色，并同步刷新 3 款桌面小组件"
                        } else {
                            "一键提取伙伴头像主色，自动校准护眼对比度"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                CompanionSwitch(
                    checked = dynamicSelected,
                    onCheckedChange = onSetDynamicAvatarThemeEnabled,
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.APP_ACCENT_PALETTE, focusCoordinator),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AccentPalettePreset.entries.forEach { preset ->
                val swatch = BotanicalPalette.swatchFor(preset)
                val dotColor = if (colors.isDark) swatch.darkPrimary else swatch.lightPrimary
                val selected = !dynamicSelected && state.settings.accentPalette == preset
                Surface(
                    onClick = { onSetAccentPalette(preset) },
                    shape = MaterialTheme.shapes.small,
                    color = if (selected) colors.accentSoft else colors.surfaceElevated,
                    border = BorderStroke(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) dotColor else colors.hairlineRim,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = preset.title,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) dotColor else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        var depth by remember(state.settings.frostedDepth) { mutableFloatStateOf(state.settings.frostedDepth) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.APP_FROSTED_DEPTH, focusCoordinator),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "卡片通透质感",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = if (depth <= 0.01f) {
                        "默认纯白纸感"
                    } else {
                        "${(depth * 100).toInt()}%"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentPrimary,
                )
            }
            Slider(
                value = depth,
                onValueChange = { depth = it },
                onValueChangeFinished = { onSetFrostedDepth(depth) },
                valueRange = 0f..1f,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        val isPairedSession = state.authState.connectionState != ConnectionState.UNPAIRED

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LocalMediaEntryRow(
                icon = Icons.Rounded.AccountCircle,
                title = "本地伙伴头像裁剪",
                subtitle = resolveCompanionAvatarSubtitle(
                    customAvatarPath = state.settings.customAvatarPath,
                    isPaired = isPairedSession,
                    presenceAvatarUrl = state.presence.avatarUrl,
                    syncState = state.avatarSyncState,
                ),
                onClick = { onSelectCropTarget(LocalMediaCropTarget.AVATAR) },
                modifier = Modifier.settingAnchor(SettingAnchorKey.APP_CUSTOM_AVATAR, focusCoordinator),
            )
            if (state.settings.customAvatarPath.isNotBlank()) {
                resetAvatarAction()
            } else if (isPairedSession) {
                val syncing = state.avatarSyncState is AvatarSyncState.Syncing
                CompactActionPill(
                    text = if (syncing) "正在同步电脑端头像…" else "重新同步电脑端头像",
                    leadingIcon = Icons.Rounded.Refresh,
                    onClick = { if (!syncing) onResyncCompanionAvatar() },
                )
            }
            LocalMediaEntryRow(
                icon = Icons.Rounded.WbSunny,
                title = "浅色日间背景壁纸",
                subtitle = if (state.settings.dayWallpaperPath.isNotBlank()) "已设置日间自定义壁纸" else "默认温润浅纸渐变背景",
                onClick = { onSelectCropTarget(LocalMediaCropTarget.DAY_WALLPAPER) },
                modifier = Modifier.settingAnchor(SettingAnchorKey.APP_DAY_WALLPAPER, focusCoordinator),
            )
            LocalMediaEntryRow(
                icon = Icons.Rounded.NightsStay,
                title = "深色夜间背景壁纸",
                subtitle = if (state.settings.nightWallpaperPath.isNotBlank()) "已设置夜间自定义壁纸" else "默认深翠暗夜渐变背景",
                onClick = { onSelectCropTarget(LocalMediaCropTarget.NIGHT_WALLPAPER) },
                modifier = Modifier.settingAnchor(SettingAnchorKey.APP_NIGHT_WALLPAPER, focusCoordinator),
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        val effectiveAvatarUrl = state.settings.customAvatarPath.trim()
            .ifBlank { iconState.companionAvatarUrl }
            .ifBlank { state.presence.avatarUrl }
        val hasCompanionAvatar = effectiveAvatarUrl.isNotBlank() || iconState.hasSyncedCompanionAvatar

        Surface(
            onClick = onOpenAppIconSheet,
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.APP_ICON_CUSTOMIZER, focusCoordinator, cornerRadius = BotanicalRadius.Panel),
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.hairlineRim),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIconPresetArtwork(
                    preset = iconState.activePreset,
                    size = 44.dp,
                    cornerRadius = BotanicalRadius.SubCard,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "更换应用图标",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (iconState.pendingPreset != null) {
                            "当前：${iconState.activePreset.title}（切回桌面后生效）"
                        } else {
                            "当前：${iconState.activePreset.title} · ${AppIconPreset.entries.size} 款系统图标+自选照片"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "更换应用图标",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            onClick = { onPinCompanionAvatar(state.displayRoleName, effectiveAvatarUrl) },
            enabled = iconState.isPinSupported && hasCompanionAvatar && !iconState.isPinningCompanionAvatar,
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.APP_ICON_PIN_AVATAR, focusCoordinator, cornerRadius = BotanicalRadius.Panel),
            shape = MaterialTheme.shapes.medium,
            color = colors.accentSoft,
            border = BorderStroke(1.dp, colors.accentBorder),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CompanionAvatar(
                    avatarUrl = effectiveAvatarUrl,
                    roleName = state.displayRoleName,
                    isPaired = isPairedSession || hasCompanionAvatar,
                    shape = MaterialTheme.shapes.small,
                    borderWidth = 1.5.dp,
                    fallbackIconSize = 22.dp,
                    initialStyle = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.size(44.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = AppIconManager.formatCompanionAvatarShortcutButtonLabel(state.displayRoleName),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (!iconState.isPinSupported) {
                            "当前桌面暂不支持添加快捷方式"
                        } else if (hasCompanionAvatar) {
                            "满幅适配系统图标尺寸，一键添加到手机桌面"
                        } else {
                            "配对并同步伙伴头像后即可使用"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(colors.accentPrimary),
                    contentAlignment = Alignment.Center,
                ) {
                    if (iconState.isPinningCompanionAvatar) {
                        CircularProgressIndicator(
                            color = colors.accentOnPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.AddToHomeScreen,
                            contentDescription = null,
                            tint = colors.accentOnPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        iconState.shortcutPermissionGuide?.let { guide ->
            Spacer(modifier = Modifier.height(8.dp))
            ShortcutPermissionGuideCard(
                guide = guide,
                onOpenSettings = {
                    AppIconManager.beginExternalActivityFlow()
                    if (!ShortcutPermissionHelper.openShortcutPermissionSettings(context, guide.romFamily)) {
                        AppIconManager.endExternalActivityFlow()
                    }
                },
                onDismiss = onDismissShortcutPermissionGuide,
            )
        }

        iconState.feedbackMessage?.let { iconFeedback ->
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (iconState.isFeedbackError) colors.coralAlertSoft else colors.accentSoft,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (iconState.isFeedbackError) colors.coralAlertBorder else colors.accentBorder,
                ),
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
                        text = iconFeedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionPill(
                        text = "知道了",
                        onClick = onClearIconFeedback,
                        containerColor = colors.frostedCard,
                        borderColor = if (iconState.isFeedbackError) colors.coralAlertBorder else colors.accentBorder,
                        contentColor = colors.accentPrimary,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        SimpleToggleRow(
            title = "天气与窗灯氛围粒子",
            subtitle = "在首页卡片中柔和呈现微光、细雨或飘雪氛围",
            checked = state.settings.atmosphereParticlesEnabled,
            onCheckedChange = onSetAtmosphereParticlesEnabled,
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_ATMOSPHERE_PARTICLES, focusCoordinator),
        )

        Spacer(modifier = Modifier.height(10.dp))

        SimpleToggleRow(
            title = "首页与小组件显示小屋日程",
            subtitle = "在首页卡片与桌面大号小组件展示陪伴小屋今日进行中日程胶囊",
            checked = state.settings.showCottageScheduleCapsule,
            onCheckedChange = onSetShowCottageScheduleCapsule,
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_HOME_COTTAGE_SCHEDULE_CAPSULE, focusCoordinator),
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.APP_HAPTIC_INTENSITY, focusCoordinator),
        ) {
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
                        imageVector = Icons.Rounded.Vibration,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "触觉反馈强度",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                }
                hapticTestAction()
            }
            Spacer(modifier = Modifier.height(6.dp))
            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem(HapticIntensity.OFF, "关闭"),
                    SegmentedTabItem(HapticIntensity.SUBTLE, "轻柔"),
                    SegmentedTabItem(HapticIntensity.STANDARD, "标准"),
                ),
                selectedValue = state.settings.hapticIntensity,
                onSelect = onSetHapticIntensity,
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        SimpleToggleRow(
            title = "状态栏实时胶囊提醒",
            subtitle = if (state.isPromotedLiveUpdatesSupported) {
                "通话、一起看与出行旅途时在状态栏胶囊展示实时陪伴进度"
            } else {
                "通话、一起看与出行旅途时以常驻提醒优雅呈现陪伴状态"
            },
            checked = state.settings.liveUpdatesEnabled,
            onCheckedChange = onSetLiveUpdatesEnabled,
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_LIVE_UPDATES, focusCoordinator),
        )
        interactionPreferences()
    }
}

internal fun resolveCompanionAvatarSubtitle(
    customAvatarPath: String,
    isPaired: Boolean,
    presenceAvatarUrl: String,
    syncState: AvatarSyncState,
): String {
    if (customAvatarPath.isNotBlank()) return "已使用本机自选圆形头像"
    if (!isPaired) return "配对电脑端后自动同步，也可点此从相册自选"
    return when (syncState) {
        AvatarSyncState.Syncing -> "正在同步电脑端伙伴头像…"
        is AvatarSyncState.Synced -> "已同步电脑端伙伴头像"
        AvatarSyncState.NoRemoteAvatar -> "电脑端暂未设置伙伴头像（可在电脑端设置或点此自选）"
        is AvatarSyncState.Failed -> "电脑端头像同步失败：${syncState.reason}"
        AvatarSyncState.Idle -> if (presenceAvatarUrl.isNotBlank()) {
            "已同步电脑端伙伴头像"
        } else {
            "尚未同步电脑端头像，可点下方重新同步或从相册自选"
        }
    }
}
