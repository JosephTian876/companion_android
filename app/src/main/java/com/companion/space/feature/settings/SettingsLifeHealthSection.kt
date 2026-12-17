package com.companion.space.feature.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.LifeSignalCategory
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.StepsSource
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.settingAnchor
import com.companion.space.feature.home.HealthCardCopy
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme

@Composable
internal fun SettingsLifeHealthSectionCard(
    state: SettingsUiState,
    enabledPerceptionsCount: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleHealthMaster: (Boolean) -> Unit,
    onSetAverageRate: (Boolean) -> Unit,
    onSetWorkoutDetails: (Boolean) -> Unit,
    onSetHealthBackground: (Boolean) -> Unit,
    onSetHealthStepsEnabled: (Boolean) -> Unit,
    onSetHealthSleepEnabled: (Boolean) -> Unit,
    onSetHealthHeartRateEnabled: (Boolean) -> Unit,
    onSetHealthBloodPressureEnabled: (Boolean) -> Unit,
    onSetHealthExerciseEnabled: (Boolean) -> Unit,
    onRequestActivityRecognitionPermission: () -> Unit,
    onRequestHealthConnectPermission: () -> Unit,
    onSyncHealthNow: () -> Unit,
    onSetNowPlayingEnabled: (Boolean) -> Unit,
    onOpenNotificationOnboarding: () -> Unit,
    onSetGentleRoutineEnabled: (Boolean) -> Unit,
    onSetUnifiedOutingGreetingMode: (UnifiedOutingGreetingMode) -> Unit,
    onSetLifeSignalsEnabled: (Boolean) -> Unit,
    onSetLifeSignalDetailLevel: (LifeSignalDetailLevel) -> Unit,
    onSetLifeSignalTransientTtlHours: (Int) -> Unit,
    onSetLifeSignalPersistTransient: (Boolean) -> Unit,
    onToggleLifeSignalCategory: (LifeSignalCategory, Boolean) -> Unit,
    onAddCustomLifeSignalPackage: (String) -> Unit,
    onRemoveCustomLifeSignalPackage: (String) -> Unit,
    onSetSystemContextSignalsEnabled: (Boolean) -> Unit,
    onBindWifiHome: () -> Unit,
    onBindWifiWork: () -> Unit,
    onClearWifiAnchor: (String) -> Unit,
    onOpenNotificationLab: () -> Unit,
    expandPack3BSignal: Int,
    expandSensitivePackSignal: Int,
    openCustomAppPickerSignal: Int,
    onConsumeAppPicker: () -> Unit,
    onSetForegroundActivityEnabled: (Boolean) -> Unit,
    onSetActivityPrivacyMode: (Boolean) -> Unit,
    onSetScreenHeartbeatEnabled: (Boolean) -> Unit,
    onSetDeviceStatus: (Boolean) -> Unit,
    onSetExternalAddress: (Boolean) -> Unit,
    onSetExternalTiles: (Boolean) -> Unit,
    onToggleLocationSharing: (Boolean) -> Unit,
    onSelectLocationMode: (LocationShareMode) -> Unit,
    onRequestLocationPermission: () -> Unit,
    onSetCoordSystemMode: (CoordSystemMode) -> Unit,
    focusCoordinator: SettingsFocusCoordinator?,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val activeBadge = if (enabledPerceptionsCount > 0) "已开 $enabledPerceptionsCount 项" else "默认全关"

    GentleSettingsCategoryCard(
        icon = Icons.Rounded.Spa,
        iconTint = colors.success,
        title = SettingsHubCategory.LIFE_HEALTH.title,
        summary = SettingsHubCategory.LIFE_HEALTH.defaultSubtitle,
        badgeText = activeBadge,
        expanded = expanded,
        onToggle = onToggleExpanded,
    ) {
        // 3a. Health & Rest Guardian
        PrivacyToggleRow(
            title = "健康作息守护",
            subtitle = "融合本机硬件计步与系统健康记录，同步步数、睡眠与心率摘要给${state.displayRoleName}",
            checked = state.settings.healthConnectEnabled,
            onCheckedChange = onToggleHealthMaster,
            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_MASTER, focusCoordinator),
        )

        if (state.settings.healthConnectEnabled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.frostedCard)
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = HealthCardCopy.formatPrimaryLine(true, state.healthSummary),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = state.healthSummary.statusDetail.ifBlank {
                                HealthCardCopy.formatSecondaryLine(true, state.healthSummary)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.healthSummary.stepsSource != StepsSource.NONE) {
                        Surface(
                            shape = CircleShape,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Text(
                                text = state.healthSummary.stepsSource.displayLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                SimpleToggleRow(
                    title = "今日步数",
                    subtitle = "本机计步从本次授权开始统计。另授予健康连接权限后，可读取系统全天总步数",
                    checked = state.settings.healthStepsEnabled,
                    onCheckedChange = onSetHealthStepsEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_STEPS, focusCoordinator),
                )
                SimpleToggleRow(
                    title = "昨晚睡眠时长",
                    subtitle = "仅读取睡眠时长摘要",
                    checked = state.settings.healthSleepEnabled,
                    onCheckedChange = onSetHealthSleepEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_SLEEP, focusCoordinator),
                )
                SimpleToggleRow(
                    title = "静息心率",
                    subtitle = "读取最近一次静息心率",
                    checked = state.settings.healthHeartRateEnabled,
                    onCheckedChange = onSetHealthHeartRateEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_HEART_RATE, focusCoordinator),
                )
                SimpleToggleRow(
                    title = "24 小时平均心率",
                    subtitle = "单独读取常规心率，仅同步平均值",
                    checked = state.settings.healthAverageRateEnabled,
                    onCheckedChange = onSetAverageRate,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_AVERAGE_RATE, focusCoordinator),
                )
                SimpleToggleRow(
                    title = "血压记录",
                    subtitle = "读取收缩压与舒张压摘要",
                    checked = state.settings.healthBloodPressureEnabled,
                    onCheckedChange = onSetHealthBloodPressureEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_BLOOD_PRESSURE, focusCoordinator),
                )
                SimpleToggleRow(
                    title = "运动记录（跑步/健身）",
                    subtitle = "同步今天最近一次运动的类型与时长",
                    checked = state.settings.healthExerciseEnabled,
                    onCheckedChange = onSetHealthExerciseEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_EXERCISE, focusCoordinator),
                )
                if (state.settings.healthExerciseEnabled) {
                    SimpleToggleRow(
                        title = "同步当天运动明细",
                        subtitle = "包含最近 20 次运动的类型、开始时间和时长",
                        checked = state.settings.healthWorkoutDetailsEnabled,
                        onCheckedChange = onSetWorkoutDetails,
                        modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_WORKOUT_DETAILS, focusCoordinator),
                    )
                }
                SimpleToggleRow(
                    title = "后台读取健康摘要",
                    subtitle = "允许退出页面后读取上面勾选的项目，仍需系统授权",
                    checked = state.settings.healthBackgroundEnabled,
                    onCheckedChange = onSetHealthBackground,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_BACKGROUND, focusCoordinator),
                )

                Spacer(modifier = Modifier.height(2.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .settingAnchor(SettingAnchorKey.LIFE_HEALTH_PERMISSIONS_SYNC, focusCoordinator),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.permissions.hasStepCounterSensor) {
                        DynamicPermissionActionButton(
                            granted = state.permissions.hasActivityRecognitionPermission,
                            label = SettingsPermissionCopy.activityRecognitionLabel(
                                state.permissions.hasActivityRecognitionPermission,
                            ),
                            ungrantedIcon = Icons.AutoMirrored.Rounded.DirectionsWalk,
                            onClick = onRequestActivityRecognitionPermission,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DynamicPermissionActionButton(
                            granted = state.permissions.hasHealthConnectPermission,
                            label = SettingsPermissionCopy.healthConnectLabel(state.permissions.hasHealthConnectPermission),
                            ungrantedIcon = Icons.Rounded.Favorite,
                            onClick = onRequestHealthConnectPermission,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        )
                        Button(
                            onClick = onSyncHealthNow,
                            enabled = !state.isSyncingHealth,
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentPrimary,
                                contentColor = colors.accentOnPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        ) {
                            if (state.isSyncingHealth) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accentOnPrimary,
                                )
                            } else {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "立即同步",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        // 3b. Now Playing Music & Podcast
        PrivacyToggleRow(
            title = "正在听的歌与播客",
            subtitle = "同步音乐播放器与小宇宙播客的播放信息，遵循你的隐私保护设置",
            checked = state.settings.nowPlayingEnabled,
            onCheckedChange = onSetNowPlayingEnabled,
            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_NOW_PLAYING, focusCoordinator),
        )
        if (state.settings.nowPlayingEnabled) {
            Spacer(modifier = Modifier.height(10.dp))
            DynamicPermissionActionButton(
                granted = state.permissions.hasNotificationListenerPermission,
                label = SettingsPermissionCopy.notificationListenerLabel(
                    state.permissions.hasNotificationListenerPermission,
                ),
                ungrantedIcon = Icons.Rounded.MusicNote,
                onClick = {
                    if (state.permissions.hasNotificationListenerPermission) {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    } else {
                        onOpenNotificationOnboarding()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        // 3c. Gentle Routine Signal
        PrivacyToggleRow(
            title = "早安 / 晚安作息感知",
            subtitle = "仅在清晨首次亮屏或深夜充电熄屏时轻声同步作息状态，绝不读取屏幕内容",
            checked = state.settings.gentleRoutineEnabled,
            onCheckedChange = onSetGentleRoutineEnabled,
            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_GENTLE_ROUTINE, focusCoordinator),
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        // 3d. Unified single Outing & Greeting Cadence
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.LIFE_OUTING_GREETING, focusCoordinator),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "出行与日常打招呼节奏",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = "统一控制通勤、外卖就绪、航班落地与到家时 ${state.displayRoleName} 主动关心的频率",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            CompanionSegmentedBar(
                items = UnifiedOutingGreetingMode.entries.map { mode ->
                    SegmentedTabItem(mode, mode.shortTitle)
                },
                selectedValue = state.unifiedOutingGreetingMode,
                onSelect = onSetUnifiedOutingGreetingMode,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = state.unifiedOutingGreetingMode.subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textTertiary,
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        // 3e. Declarative Life Dynamics & 6 System Native Signals
        LifeSignalsSettingsSection(
            settings = state.settings,
            displayRoleName = state.displayRoleName,
            hasNotificationListenerPermission = state.permissions.hasNotificationListenerPermission,
            systemContext = state.systemContext,
            onSetLifeSignalsEnabled = onSetLifeSignalsEnabled,
            onSetDetailLevel = onSetLifeSignalDetailLevel,
            onSetTransientTtlHours = onSetLifeSignalTransientTtlHours,
            onSetPersistTransient = onSetLifeSignalPersistTransient,
            onToggleCategory = onToggleLifeSignalCategory,
            onAddCustomPackage = onAddCustomLifeSignalPackage,
            onRemoveCustomPackage = onRemoveCustomLifeSignalPackage,
            onSetSystemContextSignalsEnabled = onSetSystemContextSignalsEnabled,
            onBindWifiHome = onBindWifiHome,
            onBindWifiWork = onBindWifiWork,
            onClearWifiAnchor = onClearWifiAnchor,
            onOpenNotificationOnboarding = onOpenNotificationOnboarding,
            onOpenNotificationLab = onOpenNotificationLab,
            showInlineLabButton = false,
            focusCoordinator = focusCoordinator,
            expandPack3BSignal = expandPack3BSignal,
            expandSensitivePackSignal = expandSensitivePackSignal,
            openCustomAppPickerSignal = openCustomAppPickerSignal,
            onConsumeAppPicker = onConsumeAppPicker,
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        // 3f. Foreground App Activity
        PrivacyToggleRow(
            title = "当前在忙什么",
            subtitle = "仅告知${state.displayRoleName}你在听歌、看视频或办公，自动隐藏聊天与金融应用",
            checked = state.settings.foregroundActivityEnabled,
            onCheckedChange = onSetForegroundActivityEnabled,
            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_FOREGROUND_ACTIVITY, focusCoordinator),
        )
        if (state.settings.foregroundActivityEnabled) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SimpleToggleRow(
                    title = "隐私保护模式",
                    subtitle = "隐藏具体私密应用，只分享听歌、看剧等日常氛围",
                    checked = state.settings.activityPrivacyMode,
                    onCheckedChange = onSetActivityPrivacyMode,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_ACTIVITY_PRIVACY, focusCoordinator),
                )
                DynamicPermissionActionButton(
                    granted = state.permissions.hasUsageAccessPermission,
                    label = SettingsPermissionCopy.usageAccessLabel(
                        state.permissions.hasUsageAccessPermission,
                    ),
                    ungrantedIcon = Icons.Rounded.Security,
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        // 3g. Online Status Sync
        PrivacyToggleRow(
            title = "打开应用时通知伙伴",
            subtitle = "打开 App 时让 ${state.displayRoleName} 知道你来了，绝不录屏或截屏",
            checked = state.settings.screenHeartbeatEnabled,
            onCheckedChange = onSetScreenHeartbeatEnabled,
            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_SCREEN_HEARTBEAT, focusCoordinator),
        )
        PrivacyToggleRow(
            title = "共享设备状态",
            subtitle = "向小屋同步电量、充电和亮屏状态",
            checked = state.settings.deviceStatusSharingEnabled,
            onCheckedChange = onSetDeviceStatus,
            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_DEVICE_STATUS, focusCoordinator),
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )

        // 3h. Optional Smart Power-Saving Location Sharing
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.LIFE_LOCATION_SHARING, focusCoordinator),
        ) {
            PrivacyToggleRow(
                title = "智能省电位置共享（可选）",
                subtitle = if (state.effectiveMapEnabled) {
                    "可选仅前台更新或持续后台省电共享，随时可隐身或清空"
                } else {
                    "纯净陪伴模式默认关闭；按需开启后可让 ${state.displayRoleName} 知道你所在城市，随时可隐身"
                },
                checked = state.settings.locationSharingEnabled,
                onCheckedChange = onToggleLocationSharing,
            )
            Spacer(modifier = Modifier.height(8.dp))
            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem(LocationShareMode.OFF, "关闭"),
                    SegmentedTabItem(LocationShareMode.FOREGROUND_ONLY, "仅前台"),
                    SegmentedTabItem(LocationShareMode.CONTINUOUS_BACKGROUND, "持续后台"),
                ),
                selectedValue = state.settings.effectiveLocationShareMode,
                onSelect = onSelectLocationMode,
            )
        }
        PrivacyToggleRow(
            title = "允许外部地名查询",
            subtitle = "小屋没有返回地名时，向系统地理服务或 OpenStreetMap Nominatim 发送这次共享的坐标",
            checked = state.settings.externalAddressLookup,
            onCheckedChange = onSetExternalAddress,
            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_EXTERNAL_ADDRESS, focusCoordinator),
        )
        if (state.effectiveMapEnabled) {
            PrivacyToggleRow(
                title = "允许外部底图",
                subtitle = "小屋底图不可用时，可向 Esri 或 OpenStreetMap 请求当前可见区域。对方能看到浏览范围和网络地址",
                checked = state.settings.externalMapTiles,
                onCheckedChange = onSetExternalTiles,
                modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_EXTERNAL_TILES, focusCoordinator),
            )
        }
        if (state.settings.locationSharingEnabled) {
            Spacer(modifier = Modifier.height(8.dp))
            DynamicPermissionActionButton(
                granted = state.permissions.hasLocationPermission,
                label = SettingsPermissionCopy.locationLabel(state.permissions.hasLocationPermission),
                ungrantedIcon = Icons.Rounded.MyLocation,
                onClick = {
                    if (!state.permissions.hasLocationPermission) {
                        onRequestLocationPermission()
                    } else {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            )
        }

        // Pure companion mode automatically hides map coordinate calibration!
        if (state.effectiveMapEnabled) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingAnchor(SettingAnchorKey.LIFE_MAP_COORD_CALIBRATION, focusCoordinator),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "地图位置纠偏",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "不同地图的定位标准略有差异，默认「自动适配」即可避免定位点偏移",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                CompanionSegmentedBar(
                    items = listOf(
                        SegmentedTabItem(CoordSystemMode.AUTO, "自动适配"),
                        SegmentedTabItem(CoordSystemMode.WGS84, "国际地图"),
                        SegmentedTabItem(CoordSystemMode.GCJ02, "国内地图"),
                    ),
                    selectedValue = state.settings.coordSystemMode,
                    onSelect = onSetCoordSystemMode,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = mapCalibrationHelperCaption(state.settings.coordSystemMode),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textTertiary,
                )
            }
        }
    }
}
