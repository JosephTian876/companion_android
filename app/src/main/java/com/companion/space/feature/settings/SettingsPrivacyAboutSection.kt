package com.companion.space.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.BuildConfig
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.settingAnchor
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme

@Composable
internal fun SettingsPrivacyAboutSectionCard(
    state: SettingsUiState,
    expanded: Boolean,
    showAdvancedDebug: Boolean,
    expandKeepAliveGuideSignal: Int,
    onToggleExpanded: () -> Unit,
    onToggleAdvancedDebug: () -> Unit,
    onOpenPrivacyDisclosure: () -> Unit,
    onOpenNotificationLab: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenCapsuleExport: () -> Unit,
    onLaunchCapsuleImport: () -> Unit,
    onOpenSafeReset: () -> Unit,
    onOpenAbout: () -> Unit,
    focusCoordinator: SettingsFocusCoordinator?,
) {
    val colors = BotanicalTheme.colors

    GentleSettingsCategoryCard(
        icon = Icons.Rounded.Security,
        iconTint = colors.accentPrimary,
        title = SettingsHubCategory.PRIVACY_ABOUT.title,
        summary = "隐私透明说明 · 后台常驻引导 · 版本 v${BuildConfig.VERSION_NAME}",
        badgeText = "v${BuildConfig.VERSION_NAME}",
        expanded = expanded,
        onToggle = onToggleExpanded,
    ) {
        // Privacy Disclosure entry
        Surface(
            onClick = onOpenPrivacyDisclosure,
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.PRIV_DISCLOSURE, focusCoordinator),
            shape = MaterialTheme.shapes.small,
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.hairlineRim),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PrivacyTip,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "隐私与数据透明说明",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "逐项查看哪些数据仅存本机、哪些需手动开启才同步",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textTertiary)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Background Keep-Alive Card (automatically hides high-risk location/alarm step in pure mode!)
        BackgroundKeepAliveCard(
            showLocationAndAlarmStep = state.effectiveMapEnabled,
            focusCoordinator = focusCoordinator,
            expandDeviceGuideSignal = expandKeepAliveGuideSignal,
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Collapsible Advanced Debugging area
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleAdvancedDebug)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "高级调试",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "本地通知实验室与连接状态诊断",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Icon(
                    imageVector = if (showAdvancedDebug) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (showAdvancedDebug) "收起" else "展开",
                    tint = colors.textSecondary,
                )
            }

            AnimatedVisibility(visible = showAdvancedDebug) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenNotificationLab,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .settingAnchor(SettingAnchorKey.PRIV_NOTIF_LAB, focusCoordinator, cornerRadius = BotanicalRadius.SubCard),
                    ) {
                        Icon(
                            Icons.Rounded.Science,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "打开本地通知实验室",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenDiagnostics,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, colors.hairlineRim),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .settingAnchor(SettingAnchorKey.PRIV_FULL_DIAGNOSTICS, focusCoordinator, cornerRadius = BotanicalRadius.SubCard),
                    ) {
                        Icon(
                            Icons.Rounded.HealthAndSafety,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "运行全链路连接诊断",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Local-only AES-256-GCM encrypted Time Capsule Backup & Restore (.cspace)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.accentBorder, MaterialTheme.shapes.medium)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.accentSoft)
                        .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "加密时光胶囊（离线备份）",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "本地口令加密打包手记、纪念日、战绩与附件为 .cspace 文件，换机无忧且不含配对密钥",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenCapsuleExport,
                    enabled = !state.isCapsuleBusy,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, colors.accentBorder),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (state.isCapsuleBusy) "处理中…" else "导出备份",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onLaunchCapsuleImport,
                    enabled = !state.isCapsuleBusy,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Restore,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "恢复备份",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Safe appearance & cache reset
        OutlinedButton(
            onClick = onOpenSafeReset,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, colors.hairlineRim),
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .settingAnchor(SettingAnchorKey.PRIV_SAFE_RESET, focusCoordinator),
        ) {
            Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "清理临时缓存并恢复默认外观（不会断开配对）",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // About Companion Space Entry
        Surface(
            onClick = onOpenAbout,
            modifier = Modifier
                .fillMaxWidth()
                .settingAnchor(SettingAnchorKey.PRIV_ABOUT_SPACE, focusCoordinator),
            shape = MaterialTheme.shapes.small,
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.hairlineRim),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.accentSoft)
                        .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = AboutCopy.SCREEN_TITLE,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = AboutCopy.formatSettingsVersionSubtitle(BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = AboutCopy.SCREEN_TITLE,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
