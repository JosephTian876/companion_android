package com.companion.space.feature.settings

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.settingAnchor
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme

@Composable
internal fun SettingsConnectionSectionCard(
    state: SettingsUiState,
    connLabel: String,
    expanded: Boolean,
    aliasInput: String,
    onAliasInputChange: (String) -> Unit,
    showDevicesSection: Boolean,
    onToggleDevicesSection: () -> Unit,
    onToggleExpanded: () -> Unit,
    onOpenPairing: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onSetMapDisplayPreference: (MapDisplayPreference) -> Unit,
    onSetGameFeatureMode: (GameFeatureMode) -> Unit,
    onSaveRoleAlias: (String) -> Unit,
    onSignOut: () -> Unit,
    onRevokeDevice: (String) -> Unit,
    onRevokeTrustedHost: (String) -> Unit,
    focusCoordinator: SettingsFocusCoordinator?,
) {
    val colors = BotanicalTheme.colors
    val mapChip = if (state.effectiveMapEnabled) "完整地图" else "纯净陪伴"

    GentleSettingsCategoryCard(
        icon = Icons.Rounded.Home,
        iconTint = colors.accentPrimary,
        title = SettingsHubCategory.CONNECTION.title,
        summary = "$connLabel · 伙伴：${state.displayRoleName}",
        badgeText = mapChip,
        expanded = expanded,
        onToggle = onToggleExpanded,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.CONN_STATUS, focusCoordinator),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = connLabel,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (state.authState.connectionState == ConnectionState.AUTH_EXPIRED) {
                    colors.coralAlert
                } else {
                    colors.accentPrimary
                },
            )
            if (state.authState.baseUrl.isNotBlank()) {
                Text(
                    text = state.authState.baseUrl,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val detailMessage = state.authState.statusMessage.trim()
            val showAuthDetail = detailMessage.isNotBlank() &&
                detailMessage != connLabel &&
                state.authState.connectionState in setOf(
                    ConnectionState.AUTH_EXPIRED,
                    ConnectionState.KEYSTORE_RETRY,
                    ConnectionState.OFFLINE,
                )
            if (showAuthDetail) {
                Text(
                    text = detailMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.authState.connectionState == ConnectionState.AUTH_EXPIRED) {
                        colors.coralAlert
                    } else {
                        colors.textSecondary
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onOpenPairing,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .settingAnchor(SettingAnchorKey.CONN_PAIRING, focusCoordinator),
            ) {
                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "重新配对",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onOpenDiagnostics,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, colors.accentBorder),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .settingAnchor(SettingAnchorKey.CONN_DIAGNOSTICS, focusCoordinator),
            ) {
                Icon(Icons.Rounded.HealthAndSafety, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "连接诊断",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 14.dp),
            color = colors.hairlineRim,
        )

        // Three-tier Map Feature Display switch
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.CONN_MAP_FEATURE_MODE, focusCoordinator),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "地图功能显示",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = state.mapDisplayPreference.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            CompanionSegmentedBar(
                items = MapDisplayPreference.entries.map { mode ->
                    SegmentedTabItem(mode, mode.shortTitle)
                },
                selectedValue = state.mapDisplayPreference,
                onSelect = onSetMapDisplayPreference,
            )
            Spacer(modifier = Modifier.height(6.dp))
            val serverCapSuffix = when {
                state.serverMapAvailable -> " · 电脑端已检测到地图插件"
                state.serverCapabilities.statusProbed -> " · 电脑端未开启地图插件"
                else -> ""
            }
            Text(
                text = when {
                    state.effectiveMapEnabled && state.serverCapabilities.statusProbed && !state.serverMapAvailable ->
                        "当前处于完整地图布局，但电脑端暂未安装陪伴地图扩展（仅展示本地双城卡片，不会发起无效请求）"
                    state.effectiveMapEnabled ->
                        "当前生效：完整地图模式（可显示地图标签页与坐标纠偏$serverCapSuffix）"
                    else ->
                        "当前生效：纯净陪伴模式（已隐藏地图与多余定位磁贴，更省电清爽$serverCapSuffix）"
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.textTertiary,
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 14.dp),
            color = colors.hairlineRim,
        )

        // Three-tier Adaptive Game Feature Gate switch
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.CONN_GAME_FEATURE_MODE, focusCoordinator),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "游戏功能显示",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = state.gameFeatureMode.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem(GameFeatureMode.AUTO, "自动检测"),
                    SegmentedTabItem(GameFeatureMode.HIDDEN, "隐藏游戏"),
                    SegmentedTabItem(GameFeatureMode.ENABLED, "始终显示"),
                ),
                selectedValue = state.gameFeatureMode,
                onSelect = onSetGameFeatureMode,
            )
            Spacer(modifier = Modifier.height(6.dp))
            val gamesCount = state.serverCapabilities.availableGames.size
            val gamesCapSuffix = when {
                state.serverGamesAvailable && gamesCount > 0 -> " · 已发现 $gamesCount 款可玩游戏"
                state.serverGamesAvailable -> " · 电脑端已开启小游戏服务"
                state.serverCapabilities.statusProbed -> " · 电脑端未开启小游戏扩展"
                else -> ""
            }
            Text(
                text = if (state.effectiveGamesEnabled) {
                    "当前生效：已展开互动游戏入口与拼音秒搜$gamesCapSuffix"
                } else {
                    "当前生效：极简零干扰模式（隐藏游戏入口与搜索项$gamesCapSuffix）"
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.textTertiary,
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 14.dp),
            color = colors.hairlineRim,
        )

        // Partner Role Alias Editor
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.CONN_ROLE_ALIAS, focusCoordinator),
        ) {
            Text(
                text = "伙伴称呼自定义（当前：${state.displayRoleName}）",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = onAliasInputChange,
                    placeholder = {
                        Text(
                            text = "留空将自动同步伙伴昵称",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { onSaveRoleAlias(aliasInput) },
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, colors.accentBorder),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                    modifier = Modifier.height(50.dp),
                ) {
                    Text(
                        text = "保存",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onToggleDevicesSection,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.settingAnchor(SettingAnchorKey.CONN_PAIRED_DEVICES, focusCoordinator),
            ) {
                Icon(Icons.Rounded.Devices, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = if (showDevicesSection) "收起已配对设备" else "管理已配对设备",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onSignOut,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.settingAnchor(SettingAnchorKey.CONN_SIGN_OUT, focusCoordinator),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Logout,
                    contentDescription = null,
                    tint = colors.coralAlert,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "退出配对",
                    color = colors.coralAlert,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        state.settings.trustedCleartextHosts.forEach { host ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("允许 HTTP · $host", Modifier.weight(1f), color = colors.textSecondary)
                androidx.compose.material3.TextButton(onClick = { onRevokeTrustedHost(host) }) {
                    Text("撤销")
                }
            }
        }
        if (showDevicesSection) {
            Spacer(modifier = Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.pairedDevices.isEmpty()) {
                    Text(
                        text = state.deviceListMessage ?: "暂无可列出的其他已配对设备。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                } else {
                    state.pairedDevices.forEach { dev ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dev.deviceName + if (dev.current) "（本机）" else "",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = dev.deviceId,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!dev.current) {
                                CompactActionPill(
                                    text = "移除",
                                    onClick = { onRevokeDevice(dev.deviceId) },
                                    containerColor = colors.coralAlertSoft,
                                    borderColor = colors.coralAlertBorder,
                                    contentColor = colors.coralAlert,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
