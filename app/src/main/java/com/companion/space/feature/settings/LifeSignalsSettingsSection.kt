package com.companion.space.feature.settings

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.icon.InstalledAppIcon
import com.companion.space.core.icon.InstalledAppIconCache
import com.companion.space.core.icon.rememberInstalledAppLabel
import com.companion.space.core.model.LifeSignalCategory
import com.companion.space.core.model.LifeSignalCategoryGroup
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ProactiveTravelMode
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.settingAnchor
import com.companion.space.core.signals.SystemContextSnapshot
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.CompanionSwitch
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Modular Jetpack Compose UI for:
 * 1. Proactive Outing Greeting Style (`minimal_quiet` default vs `warm_check_in`)
 * 2. Declarative Life Signals (4 Detail Levels, TTL/Persistence, Core Pack, Expansion Pack,
 *    User-Sovereign Sensitive Opt-In Categories, Custom Installed App Picker, Notification Lab)
 * 3. 6 Zero-Dependency System Native Signals (Wi-Fi Home/Work 1-tap bind, BT/Audio route, DND,
 *    Next Alarm, Battery/Charging status)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LifeSignalsSettingsSection(
    settings: PrivacySettings,
    displayRoleName: String,
    hasNotificationListenerPermission: Boolean,
    systemContext: SystemContextSnapshot,
    onSetProactiveTravelMode: (ProactiveTravelMode) -> Unit,
    onSetLifeSignalsEnabled: (Boolean) -> Unit,
    onSetDetailLevel: (LifeSignalDetailLevel) -> Unit,
    onSetTransientTtlHours: (Int) -> Unit,
    onSetPersistTransient: (Boolean) -> Unit,
    onToggleCategory: (LifeSignalCategory, Boolean) -> Unit,
    onAddCustomPackage: (String) -> Unit,
    onRemoveCustomPackage: (String) -> Unit,
    onSetSystemContextSignalsEnabled: (Boolean) -> Unit,
    onBindWifiHome: () -> Unit,
    onBindWifiWork: () -> Unit,
    onClearWifiAnchor: (String) -> Unit,
    onOpenNotificationOnboarding: () -> Unit,
    onOpenNotificationLab: () -> Unit,
    showOutingGreetingControl: Boolean = false,
    showInlineLabButton: Boolean = false,
    focusCoordinator: SettingsFocusCoordinator? = null,
    expandPack3BSignal: Int = 0,
    expandSensitivePackSignal: Int = 0,
    openCustomAppPickerSignal: Int = 0,
) {
    val colors = BotanicalTheme.colors
    var expandPack3B by remember { mutableStateOf(false) }
    var expandSensitivePack by remember { mutableStateOf(false) }
    var showCustomAppPicker by remember { mutableStateOf(false) }

    LaunchedEffect(expandPack3BSignal) {
        if (expandPack3BSignal > 0) expandPack3B = true
    }
    LaunchedEffect(expandSensitivePackSignal) {
        if (expandSensitivePackSignal > 0) expandSensitivePack = true
    }
    LaunchedEffect(openCustomAppPickerSignal) {
        if (openCustomAppPickerSignal > 0) showCustomAppPicker = true
    }

    // 1. Optional legacy outing greeting control (unified into single cadence selector in SettingsScreen)
    if (showOutingGreetingControl) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "日常出行打招呼风格",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Text(
                text = "控制日常通勤、导航快到、外卖就绪或连家 Wi-Fi 到家时${displayRoleName}主动关心的频率",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        CompanionSegmentedBar(
            items = ProactiveTravelMode.entries.map { mode ->
                SegmentedTabItem(mode, mode.shortTitle)
            },
            selectedValue = settings.proactiveTravelMode,
            onSelect = onSetProactiveTravelMode,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = settings.proactiveTravelMode.subtitle,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textTertiary,
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = colors.hairlineRim,
        )
    }

    // 2. Life Signals Master Switch (plain, warm partner language!)
    SectionToggleRow(
        title = "生活小动态感知（自动读懂外卖、快递与天气提醒）",
        subtitle = "无需手动填表，自动读懂导航、12306/航班、打车、外卖饮品、快递取件与天气预警，所有类目由你自由开关",
        checked = settings.lifeSignalsEnabled,
        onCheckedChange = onSetLifeSignalsEnabled,
        modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_SIGNALS_MASTER, focusCoordinator),
    )

    AnimatedVisibility(visible = settings.lifeSignalsEnabled) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.hairlineRim, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Permission + Local Notification Lab Action Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingAnchor(SettingAnchorKey.LIFE_SIGNALS_NOTIF_ACCESS, focusCoordinator),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasNotificationListenerPermission) {
                    OutlinedButton(
                        onClick = onOpenNotificationOnboarding,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.accentBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = colors.success,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "通知权已就绪",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.success,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    Button(
                        onClick = onOpenNotificationOnboarding,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accentPrimary,
                            contentColor = colors.accentOnPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "三步开启通知权",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                if (showInlineLabButton) {
                    OutlinedButton(
                        onClick = onOpenNotificationLab,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.accentBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Rounded.Science,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "本地通知实验室",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // 4 Data Share Detail Levels (2x2 clean grid — zero crowding on 360dp!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingAnchor(SettingAnchorKey.LIFE_SIGNALS_DETAIL_LEVEL, focusCoordinator),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "数据共享精细度（4 档自由切换）",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                val topRow = listOf(LifeSignalDetailLevel.FULL_RAW, LifeSignalDetailLevel.RICH_COMPANION)
                val bottomRow = listOf(LifeSignalDetailLevel.BALANCED, LifeSignalDetailLevel.MINIMAL)
                listOf(topRow, bottomRow).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowItems.forEach { level ->
                            val selected = settings.lifeSignalDetailLevel == level
                            Surface(
                                onClick = { onSetDetailLevel(level) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) colors.accentPrimary else colors.frostedCard,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) colors.accentPrimary else colors.hairlineRim,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = level.shortTitle,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (selected) colors.accentOnPrimary else colors.textPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = settings.lifeSignalDetailLevel.subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
            }

            // Retention Duration Configuration (warm plain Chinese)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingAnchor(SettingAnchorKey.LIFE_SIGNALS_TRANSIENT_TTL, focusCoordinator),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "取餐码 / 取件码保留时长（过期自动淡出，不打扰后续聊天）",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(2, 4, 6).forEach { hours ->
                        val selected = !settings.lifeSignalPersistTransient && settings.lifeSignalTransientTtlHours == hours
                        Surface(
                            onClick = {
                                onSetPersistTransient(false)
                                onSetTransientTtlHours(hours)
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) colors.accentSoft else colors.frostedCard,
                            border = BorderStroke(
                                1.dp,
                                if (selected) colors.accentBorder else colors.hairlineRim,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "${hours} 小时",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) colors.accentPrimary else colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                SectionToggleRow(
                    title = "过期后继续保留取餐码等动态",
                    subtitle = "默认关闭（超时或划掉通知即自动淡出，让日常聊天更轻盈）",
                    checked = settings.lifeSignalPersistTransient,
                    onCheckedChange = onSetPersistTransient,
                )
            }

            HorizontalDivider(color = colors.hairlineRim)

            // Core Life Pack
            Text(
                text = LifeSignalCategoryGroup.GOLD_PACK.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            LifeSignalCategory.entries
                .filter { it.group == LifeSignalCategoryGroup.GOLD_PACK }
                .forEach { cat ->
                    SectionToggleRow(
                        title = cat.title,
                        subtitle = cat.subtitle,
                        checked = cat.wireKey in settings.lifeSignalEnabledCategories,
                        onCheckedChange = { checked -> onToggleCategory(cat, checked) },
                        modifier = Modifier.settingAnchor(cat.toSettingAnchorKey(), focusCoordinator),
                    )
                }

            HorizontalDivider(color = colors.hairlineRim)

            // Optional Expansion Pack — Collapsible
            val expansionCategories = remember {
                LifeSignalCategory.entries.filter { it.group == LifeSignalCategoryGroup.EXPANSION_PACK }
            }
            val expansionEnabledCount = expansionCategories.count { it.wireKey in settings.lifeSignalEnabledCategories }
            CollapsibleGroupHeader(
                title = "${LifeSignalCategoryGroup.EXPANSION_PACK.title}（已开 $expansionEnabledCount/${expansionCategories.size}）",
                subtitle = LifeSignalCategoryGroup.EXPANSION_PACK.subtitle,
                expanded = expandPack3B,
                onToggle = { expandPack3B = !expandPack3B },
            )
            AnimatedVisibility(visible = expandPack3B) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    expansionCategories.forEach { cat ->
                        SectionToggleRow(
                            title = cat.title,
                            subtitle = cat.subtitle,
                            checked = cat.wireKey in settings.lifeSignalEnabledCategories,
                            onCheckedChange = { checked -> onToggleCategory(cat, checked) },
                            modifier = Modifier.settingAnchor(cat.toSettingAnchorKey(), focusCoordinator),
                        )
                    }
                }
            }

            HorizontalDivider(color = colors.hairlineRim)

            // User-Sovereign Sensitive Opt-In Pack — Default OFF, ZERO hard-blocks!
            val sensitiveCategories = remember {
                LifeSignalCategory.entries.filter { it.group == LifeSignalCategoryGroup.SENSITIVE_OPT_IN }
            }
            val sensitiveEnabledCount = sensitiveCategories.count { it.wireKey in settings.lifeSignalEnabledCategories }
            CollapsibleGroupHeader(
                title = "${LifeSignalCategoryGroup.SENSITIVE_OPT_IN.title}（已开 $sensitiveEnabledCount/${sensitiveCategories.size}）",
                subtitle = LifeSignalCategoryGroup.SENSITIVE_OPT_IN.subtitle,
                expanded = expandSensitivePack,
                onToggle = { expandSensitivePack = !expandSensitivePack },
            )
            AnimatedVisibility(visible = expandSensitivePack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.warmLampSoft,
                        border = BorderStroke(1.dp, colors.hairlineRim),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "这些提醒较私密，默认不勾选；如果你愿意开启，内容也只会直送到你自己的电脑。",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    sensitiveCategories.forEach { cat ->
                        SectionToggleRow(
                            title = cat.title,
                            subtitle = cat.subtitle,
                            checked = cat.wireKey in settings.lifeSignalEnabledCategories,
                            onCheckedChange = { checked -> onToggleCategory(cat, checked) },
                            modifier = Modifier.settingAnchor(cat.toSettingAnchorKey(), focusCoordinator),
                        )
                    }
                }
            }

            HorizontalDivider(color = colors.hairlineRim)

            // Custom Installed App Allowlist
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingAnchor(SettingAnchorKey.LIFE_CUSTOM_APP_WHITELIST, focusCoordinator),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "自定义任意应用（已选 ${settings.lifeSignalCustomPackages.size} 个）",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = "自由选择手机上任意已安装应用，不受内置分类限制",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                if (settings.lifeSignalCustomPackages.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        settings.lifeSignalCustomPackages.forEach { pkg ->
                            key(pkg) {
                                SelectedCustomAppPill(
                                    packageName = pkg,
                                    onRemove = { onRemoveCustomPackage(pkg) },
                                )
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = { showCustomAppPicker = true },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.accentBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Apps, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "选择手机上任意已安装应用",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                    )
                }
            }
        }
    }

    HorizontalDivider(
        modifier = Modifier.padding(vertical = 12.dp),
        color = colors.hairlineRim,
    )

    // 3. 6 Zero-Dependency System Native Signals (Wi-Fi Anchor / BT Route / DND / Next Alarm / Battery)
    SectionToggleRow(
        title = "系统原生情景感知（零耗电锚点）",
        subtitle = "感知家/公司 Wi-Fi 瞬时到家、车载/耳机蓝牙（行车自动静音）、勿扰模式、下个早起闹钟与低电量",
        checked = settings.systemContextSignalsEnabled,
        onCheckedChange = onSetSystemContextSignalsEnabled,
        modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_SYSTEM_CONTEXT_MASTER, focusCoordinator),
    )

    AnimatedVisibility(visible = settings.systemContextSignalsEnabled) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.hairlineRim, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Live Status Chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val wifiTag = when (systemContext.wifi.matchedAnchor) {
                    "home" -> "Wi-Fi · 在家"
                    "work" -> "Wi-Fi · 公司"
                    "other" -> "Wi-Fi · 已连接"
                    else -> "Wi-Fi · 移动网络"
                }
                val routeTag = when (systemContext.route.audioRoute) {
                    "car_audio" -> "车载蓝牙 · 行车静音"
                    "headphones" -> "耳机通勤中"
                    else -> "扬声器"
                }
                val dndTag = if (systemContext.dnd.dndActive) "勿扰开启" else "正常提醒"
                val alarmTag = systemContext.nextAlarm.hourBucket?.let { bucket ->
                    if (systemContext.nextAlarm.isEarlyRise) "早起闹钟 $bucket" else "下个闹钟 $bucket"
                } ?: "暂无闹钟"

                SignalStatusPill(text = wifiTag, highlight = systemContext.wifi.matchedAnchor == "home")
                SignalStatusPill(text = routeTag, highlight = systemContext.route.drivingQuietShield)
                SignalStatusPill(text = dndTag, highlight = systemContext.dnd.dndActive)
                SignalStatusPill(text = alarmTag, highlight = systemContext.nextAlarm.isEarlyRise)
            }

            // Wi-Fi Home / Work 1-Tap Anchor Bindings
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .settingAnchor(SettingAnchorKey.LIFE_WIFI_ANCHORS, focusCoordinator)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.frostedCard)
                    .border(1.dp, colors.hairlineRim, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(18.dp))
                    Text(
                        text = if (systemContext.wifi.currentSsid.isNotBlank()) {
                            "当前 Wi-Fi：${systemContext.wifi.currentSsid}"
                        } else {
                            "Wi-Fi 家 / 公司快捷锚点"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                }
                Text(
                    text = "默认仅使用本机加盐哈希比对，只上报「到家/公司」标签；切换至「全量原始」档时可共享真实 Wi-Fi 名称。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onBindWifiHome,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.accentBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Home, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (settings.homeWifiAnchorHash.isNotBlank()) "更新家 Wi-Fi" else "设为家 Wi-Fi",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    OutlinedButton(
                        onClick = onBindWifiWork,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.accentBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Work, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (settings.workWifiAnchorHash.isNotBlank()) "更新公司 Wi-Fi" else "设为公司 Wi-Fi",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                if (settings.homeWifiAnchorLabel.isNotBlank() || settings.workWifiAnchorLabel.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (settings.homeWifiAnchorLabel.isNotBlank()) {
                            BoundWifiChip(
                                label = "家: ${settings.homeWifiAnchorLabel}",
                                onClear = { onClearWifiAnchor("home") },
                            )
                        }
                        if (settings.workWifiAnchorLabel.isNotBlank()) {
                            BoundWifiChip(
                                label = "公司: ${settings.workWifiAnchorLabel}",
                                onClear = { onClearWifiAnchor("work") },
                            )
                        }
                    }
                }
            }

            if (systemContext.route.drivingQuietShield) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accentSoft)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(18.dp))
                    Text(
                        text = "检测到车载蓝牙：已自动开启行车静音护航，抵达后再温柔推送消息",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textPrimary,
                    )
                }
            }
        }
    }

    if (showCustomAppPicker) {
        CustomInstalledAppPickerSheet(
            selectedPackages = settings.lifeSignalCustomPackages,
            onAddPackage = onAddCustomPackage,
            onRemovePackage = onRemoveCustomPackage,
            onDismiss = { showCustomAppPicker = false },
        )
    }
}

private fun LifeSignalCategory.toSettingAnchorKey(): SettingAnchorKey = when (this) {
    LifeSignalCategory.NAVIGATION -> SettingAnchorKey.LIFE_CAT_NAVIGATION
    LifeSignalCategory.TRAVEL_TICKETS -> SettingAnchorKey.LIFE_CAT_TRAVEL_TICKETS
    LifeSignalCategory.RIDE_HAILING -> SettingAnchorKey.LIFE_CAT_RIDE_HAILING
    LifeSignalCategory.FOOD_DELIVERY -> SettingAnchorKey.LIFE_CAT_FOOD_DELIVERY
    LifeSignalCategory.DRINK_PICKUP -> SettingAnchorKey.LIFE_CAT_DRINK_PICKUP
    LifeSignalCategory.PARCEL_DELIVERY -> SettingAnchorKey.LIFE_CAT_PARCEL_DELIVERY
    LifeSignalCategory.WEATHER_ALERT -> SettingAnchorKey.LIFE_CAT_WEATHER_ALERT
    LifeSignalCategory.ENTERTAINMENT_EVENTS -> SettingAnchorKey.LIFE_CAT_ENTERTAINMENT_EVENTS
    LifeSignalCategory.FOCUS_TIMER -> SettingAnchorKey.LIFE_CAT_FOCUS_TIMER
    LifeSignalCategory.BIKE_SHARING -> SettingAnchorKey.LIFE_CAT_BIKE_SHARING
    LifeSignalCategory.DINING_QUEUE -> SettingAnchorKey.LIFE_CAT_DINING_QUEUE
    LifeSignalCategory.GROCERY_HOTEL -> SettingAnchorKey.LIFE_CAT_GROCERY_HOTEL
    LifeSignalCategory.SENSITIVE_IM -> SettingAnchorKey.LIFE_CAT_SENSITIVE_IM
    LifeSignalCategory.SENSITIVE_SMS_OTP -> SettingAnchorKey.LIFE_CAT_SENSITIVE_SMS_OTP
    LifeSignalCategory.SENSITIVE_FINANCE -> SettingAnchorKey.LIFE_CAT_SENSITIVE_FINANCE
    LifeSignalCategory.SENSITIVE_EMAIL -> SettingAnchorKey.LIFE_CAT_SENSITIVE_EMAIL
    LifeSignalCategory.SENSITIVE_SECURITY -> SettingAnchorKey.LIFE_CAT_SENSITIVE_SECURITY
}

@Composable
private fun SectionToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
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
        CompanionSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun CollapsibleGroupHeader(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "收起" else "展开",
            tint = colors.textSecondary,
        )
    }
}

@Composable
private fun SignalStatusPill(
    text: String,
    highlight: Boolean,
) {
    val colors = BotanicalTheme.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (highlight) colors.accentSoft else colors.frostedCard,
        border = BorderStroke(1.dp, if (highlight) colors.accentBorder else colors.hairlineRim),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (highlight) colors.accentPrimary else colors.textSecondary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun BoundWifiChip(
    label: String,
    onClear: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.hairlineRim),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onClear, modifier = Modifier.size(20.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "清除", tint = colors.textTertiary, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun SelectedCustomAppPill(
    packageName: String,
    onRemove: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val resolvedLabel by rememberInstalledAppLabel(packageName = packageName)
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = colors.frostedCard,
        border = BorderStroke(1.dp, colors.accentBorder),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            InstalledAppIcon(
                packageName = packageName,
                label = resolvedLabel,
                size = 18.dp,
                cornerRadius = 5.dp,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = resolvedLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(2.dp))
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(20.dp),
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "移除",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun CustomInstalledAppPickerSheet(
    selectedPackages: List<String>,
    onAddPackage: (String) -> Unit,
    onRemovePackage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    var manualPkg by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    var pinSelectedFirst by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        installedApps = loadLaunchableInstalledApps(context)
        isLoadingApps = false
    }

    val selectedPackageKeys = remember(selectedPackages) {
        selectedPackages.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }.toSet()
    }

    val filtered = remember(installedApps, selectedPackages, searchQuery, pinSelectedFirst) {
        WhitelistAppSearch.buildDisplayList(
            installedApps = installedApps,
            selectedPackages = selectedPackages,
            query = searchQuery,
            pinSelectedFirst = pinSelectedFirst,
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
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "自定义应用白名单",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "自由勾选手机上任意应用或输入包名，内容只会发往你自己的电脑",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("搜应用名、拼音首字母 (如 wx / zfb / bl) 或包名") },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "清空搜索",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = manualPkg,
                    onValueChange = { manualPkg = it },
                    label = { Text("手动添加包名 (如 com.example.app)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val clean = manualPkg.trim()
                        if (clean.contains('.') && clean.length >= 4) {
                            onAddPackage(clean)
                            manualPkg = ""
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "添加", modifier = Modifier.size(18.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val summaryText = when {
                    isLoadingApps -> "正在读取已安装应用…"
                    searchQuery.isNotBlank() -> "匹配 ${filtered.size} 款 · 已选 ${selectedPackageKeys.size} 个"
                    else -> "已选 ${selectedPackageKeys.size} 个 · 共 ${filtered.size} 款应用"
                }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = { pinSelectedFirst = !pinSelectedFirst },
                    shape = RoundedCornerShape(999.dp),
                    color = if (pinSelectedFirst) colors.accentSoft else colors.frostedCard,
                    border = BorderStroke(
                        1.dp,
                        if (pinSelectedFirst) colors.accentBorder else colors.hairlineRim,
                    ),
                ) {
                    Text(
                        text = if (pinSelectedFirst) "已选置顶" else "按名称排序",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (pinSelectedFirst) colors.accentPrimary else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!isLoadingApps && filtered.isEmpty()) {
                    item(key = "__empty_state__") {
                        Text(
                            text = "未找到匹配应用，可尝试输入中文、拼音首字母或手动添加包名",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 18.dp),
                        )
                    }
                }
                items(filtered, key = { it.packageName.lowercase() }) { app ->
                    val isSelected = app.packageName.lowercase() in selectedPackageKeys
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceElevated)
                            .border(
                                1.dp,
                                if (isSelected) colors.accentBorder else colors.hairlineRim,
                                RoundedCornerShape(12.dp),
                            )
                            .clickable {
                                if (isSelected) onRemovePackage(app.packageName) else onAddPackage(app.packageName)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        InstalledAppIcon(
                            packageName = app.packageName,
                            label = app.label,
                            size = 40.dp,
                            cornerRadius = 10.dp,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        CompanionSwitch(
                            checked = isSelected,
                            onCheckedChange = { checked ->
                                if (checked) onAddPackage(app.packageName) else onRemovePackage(app.packageName)
                            },
                        )
                    }
                }
            }
        }
    }
}

private suspend fun loadLaunchableInstalledApps(context: Context): List<InstalledAppEntry> =
    withContext(Dispatchers.IO) {
        runCatching {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(intent, 0)
            val apps = resolved.mapNotNull { info ->
                val pkg = info.activityInfo?.packageName?.trim().orEmpty()
                if (pkg.isBlank() || pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                InstalledAppEntry(packageName = pkg, label = label)
            }
                .distinctBy { it.packageName.lowercase() }
                .sortedBy { it.label.lowercase() }
            InstalledAppIconCache.default.seedInstalledLabels(apps.map { it.packageName to it.label })
            apps
        }.getOrDefault(emptyList())
    }
