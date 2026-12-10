package com.companion.space.feature.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.BuildConfig
import com.companion.space.core.backup.TimeCapsuleCrypto
import com.companion.space.core.health.HealthPermissionIntentHelper
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.DiagnosticActionType
import com.companion.space.core.model.HapticIntensity
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.StepsSource
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.search.LocalSettingsFocusCoordinator
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsDirectSheet
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.SettingsSubExpand
import com.companion.space.core.search.settingAnchor
import com.companion.space.feature.home.HealthCardCopy
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.CompanionSwitch
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import java.io.File

internal fun mapCalibrationHelperCaption(mode: CoordSystemMode): String = when (mode) {
    CoordSystemMode.AUTO -> "推荐：自动识别所在地区，防止地图上的小蓝点偏移几百米"
    CoordSystemMode.WGS84 -> "适合海外地区或搭配谷歌等国际底图时使用"
    CoordSystemMode.GCJ02 -> "适合中国大陆搭配高德、腾讯等国内底图时手动纠偏"
}

object SettingsPermissionCopy {
    fun usageAccessLabel(granted: Boolean): String =
        if (granted) "✓ 已开启应用状态权限" else "开启应用状态权限"

    fun notificationListenerLabel(granted: Boolean): String =
        if (granted) "✓ 已开启媒体读取权限" else "开启媒体读取权限"

    fun healthConnectLabel(granted: Boolean): String =
        if (granted) "✓ 已授权健康连接" else "授权连接"

    fun activityRecognitionLabel(granted: Boolean): String =
        if (granted) "✓ 已授权本机计步" else "授权本机计步"

    fun locationLabel(granted: Boolean): String =
        if (granted) "✓ 已开启定位权限" else "需要定位权限（点此授权）"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onOpenPairing: () -> Unit,
    onOpenAbout: () -> Unit = {},
    onOpenGlobalSearch: () -> Unit = {},
    focusCoordinator: SettingsFocusCoordinator? = LocalSettingsFocusCoordinator.current,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()

    var expandedCategory by remember { mutableStateOf<SettingsHubCategory?>(null) }
    var aliasInput by remember(state.settings.customRoleAlias) {
        mutableStateOf(state.settings.customRoleAlias)
    }
    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var showDevicesSection by remember { mutableStateOf(false) }
    var showAppIconSheet by remember { mutableStateOf(false) }
    var showPrivacyDisclosureSheet by remember { mutableStateOf(false) }
    var showNotificationOnboardingSheet by remember { mutableStateOf(false) }
    var showNotificationLabSheet by remember { mutableStateOf(false) }
    var showAdvancedDebug by remember { mutableStateOf(false) }
    var activeCropTarget by remember { mutableStateOf<LocalMediaCropTarget?>(null) }
    var showSafeResetDialog by remember { mutableStateOf(false) }
    var showCapsuleExportDialog by remember { mutableStateOf(false) }
    var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }
    var pendingImportCapsuleUri by remember { mutableStateOf<Uri?>(null) }
    var showWidgetGuideDialog by remember { mutableStateOf(false) }
    var showQsTilesGuideDialog by remember { mutableStateOf(false) }

    val exportCapsuleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val passphrase = pendingExportPassphrase
        pendingExportPassphrase = null
        if (uri != null && !passphrase.isNullOrBlank()) {
            viewModel.exportTimeCapsule(uri, passphrase)
        }
    }

    val importCapsuleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pendingImportCapsuleUri = uri
        }
    }
    var expandPack3BSignal by remember { mutableIntStateOf(0) }
    var expandSensitivePackSignal by remember { mutableIntStateOf(0) }
    var openCustomAppPickerSignal by remember { mutableIntStateOf(0) }
    var expandKeepAliveGuideSignal by remember { mutableIntStateOf(0) }
    var pendingLocationMode by remember { mutableStateOf<LocationShareMode?>(null) }
    val iconViewModel: AppIconViewModel = hiltViewModel()
    val iconState by iconViewModel.uiState.collectAsStateWithLifecycle()

    // Stage 1 + Stage 2 precision scroll & botanical breathing highlight coordinator
    val pendingFocus = focusCoordinator?.pendingRequest
    LaunchedEffect(pendingFocus?.requestId) {
        val req = pendingFocus ?: return@LaunchedEffect
        val anchor = req.anchor
        focusCoordinator.consumePendingRequest(req.requestId)

        // Stage 1: expand target category card & nested sub-sections
        val targetCategory = anchor.category
        if (targetCategory != null) {
            expandedCategory = targetCategory
        }
        when (anchor.requiresSubExpand) {
            SettingsSubExpand.NONE -> Unit
            SettingsSubExpand.PAIRED_DEVICES -> showDevicesSection = true
            SettingsSubExpand.LIFE_PACK_3B -> expandPack3BSignal++
            SettingsSubExpand.LIFE_PACK_SENSITIVE -> expandSensitivePackSignal++
            SettingsSubExpand.OEM_KEEP_ALIVE_GUIDE -> expandKeepAliveGuideSignal++
            SettingsSubExpand.ADVANCED_DEBUG -> showAdvancedDebug = true
        }

        if (targetCategory != null) {
            val baseCardIndex = 2 + if (state.statusMessage != null) 1 else 0
            val cardOffset = when (targetCategory) {
                SettingsHubCategory.CONNECTION -> 0
                SettingsHubCategory.APPEARANCE -> 1
                SettingsHubCategory.LIFE_HEALTH -> 2
                SettingsHubCategory.PRIVACY_ABOUT -> 3
            }
            runCatching { listState.animateScrollToItem(baseCardIndex + cardOffset) }
        }

        // Stage 2: bring exact control into view with 120dp bottom clearance above floating nav island + 1.2s pulse
        val topClearancePx = with(density) { 24.dp.toPx() }
        val bottomClearancePx = with(density) { 120.dp.toPx() }
        focusCoordinator.executeStage2BringIntoViewAndPulse(
            anchor = anchor,
            topClearancePx = topClearancePx,
            bottomClearancePx = bottomClearancePx,
            onFallbackToParentMaster = {
                viewModel.showStatusHint("请先开启高亮的上方总开关，展开后即可调整该细项设置")
            },
        )
    }

    // Direct sheet launch requests triggered from global search
    val pendingSheet = focusCoordinator?.pendingDirectSheet
    LaunchedEffect(pendingSheet?.requestId) {
        val req = pendingSheet ?: return@LaunchedEffect
        focusCoordinator.consumePendingDirectSheet(req.requestId)
        when (req.sheet) {
            SettingsDirectSheet.DIAGNOSTICS -> {
                if (req.fallbackAnchor == SettingAnchorKey.PRIV_FULL_DIAGNOSTICS) {
                    expandedCategory = SettingsHubCategory.PRIVACY_ABOUT
                    showAdvancedDebug = true
                }
                showDiagnosticsSheet = true
                viewModel.runDiagnostics()
            }
            SettingsDirectSheet.APP_ICON -> {
                showAppIconSheet = true
            }
            SettingsDirectSheet.NOTIFICATION_ONBOARDING -> {
                showNotificationOnboardingSheet = true
            }
            SettingsDirectSheet.NOTIFICATION_LAB -> {
                expandedCategory = SettingsHubCategory.PRIVACY_ABOUT
                showAdvancedDebug = true
                showNotificationLabSheet = true
            }
            SettingsDirectSheet.PRIVACY_DISCLOSURE -> {
                showPrivacyDisclosureSheet = true
            }
            SettingsDirectSheet.CUSTOM_APP_PICKER -> {
                expandedCategory = SettingsHubCategory.LIFE_HEALTH
                if (state.settings.lifeSignalsEnabled) {
                    openCustomAppPickerSignal++
                } else {
                    focusCoordinator.requestFocus(SettingAnchorKey.LIFE_SIGNALS_MASTER)
                    viewModel.showStatusHint("开启「生活小动态感知」总开关后，即可挑选任意已安装应用白名单")
                }
            }
            SettingsDirectSheet.WIDGET_GUIDE -> {
                expandedCategory = SettingsHubCategory.APPEARANCE
                showWidgetGuideDialog = true
            }
            SettingsDirectSheet.QS_TILES_GUIDE -> {
                showQsTilesGuideDialog = true
            }
        }
    }

    // Re-check all real Android OS permissions every time user returns from System Settings!
    DisposableEffect(lifecycleOwner, showDiagnosticsSheet) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemPermissions()
                if (showDiagnosticsSheet) {
                    viewModel.runDiagnostics()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val healthPermissions = remember {
        setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(BloodPressureRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND,
        )
    }
    val healthPermissionLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        viewModel.onHealthConnectPermissionResult(granted)
    }
    val activityRecognitionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onActivityRecognitionPermissionResult(granted)
        if (showDiagnosticsSheet) {
            viewModel.runDiagnostics()
        }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshSystemPermissions()
        if (showDiagnosticsSheet) {
            viewModel.runDiagnostics()
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grantMap ->
        val granted = grantMap[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grantMap[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val mode = pendingLocationMode
        pendingLocationMode = null
        viewModel.onLocationPermissionResult(granted = granted, pendingMode = mode)
    }

    fun requestLocationModeWithPermissionCheck(targetMode: LocationShareMode) {
        viewModel.setLocationShareMode(targetMode)
        if (targetMode != LocationShareMode.OFF && !state.permissions.hasLocationPermission) {
            pendingLocationMode = targetMode
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    LaunchedEffect(showDevicesSection) {
        if (showDevicesSection) {
            viewModel.loadPairedDevices()
        }
    }

    val connLabel = when (state.authState.connectionState) {
        ConnectionState.CONNECTED_V2 -> "已连接 · 实时同步"
        ConnectionState.CONNECTED_V1 -> "已连接 · 兼容模式"
        ConnectionState.CONNECTING -> "正在连接…"
        ConnectionState.RECONNECTING -> "网络切换重连中…"
        ConnectionState.AUTH_EXPIRED -> "登录已过期，请重新配对"
        ConnectionState.KEYSTORE_RETRY -> "安全凭证恢复中，请稍候"
        ConnectionState.OFFLINE -> "离线缓存模式"
        ConnectionState.UNPAIRED -> "尚未连接电脑端小屋"
    }

    val themeModeTitle = when (state.settings.themeMode) {
        ThemeMode.SYSTEM -> "跟随系统"
        ThemeMode.LIGHT -> "温润浅纸"
        ThemeMode.DARK -> "深翠暗夜"
        ThemeMode.ATMOSPHERE_AUTO -> "随伙伴昼夜"
    }

    val enabledPerceptionsCount = listOf(
        state.settings.healthConnectEnabled,
        state.settings.nowPlayingEnabled,
        state.settings.gentleRoutineEnabled,
        state.settings.lifeSignalsEnabled,
        state.settings.systemContextSignalsEnabled,
        state.settings.foregroundActivityEnabled,
        state.settings.screenHeartbeatEnabled,
        state.settings.locationSharingEnabled,
    ).count { it }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            )
            .statusBarsPadding()
            .displayCutoutPadding()
            .imePadding(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 14.dp,
            bottom = 116.dp + navBarBottom,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Gentle header
        item(key = "settings_header") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "空间设置",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "只分享你愿意让 ${state.displayRoleName} 知道的生活片段，随时可暂停",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        // Permanent 48dp soft botanical capsule search bar
        item(key = "settings_search_bar") {
            SettingsSearchPillBar(
                onClick = onOpenGlobalSearch,
            )
        }

        state.statusMessage?.let { msg ->
            item(key = "settings_feedback") {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = colors.accentSoft,
                    border = BorderStroke(1.dp, colors.accentBorder),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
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
                            text = "知道了",
                            onClick = viewModel::clearStatusMessage,
                            containerColor = colors.frostedCard,
                            borderColor = colors.accentBorder,
                            contentColor = colors.accentPrimary,
                        )
                    }
                }
            }
        }

        // =====================================================================
        // Card 1: 小屋连接 (Connection, Partner Alias, Diagnostics, Map Display)
        // =====================================================================
        item(key = "card_connection") {
            val isExpanded = expandedCategory == SettingsHubCategory.CONNECTION
            val mapChip = if (state.effectiveMapEnabled) "完整地图" else "纯净陪伴"
            GentleSettingsCategoryCard(
                icon = Icons.Rounded.Home,
                iconTint = colors.accentPrimary,
                title = SettingsHubCategory.CONNECTION.title,
                summary = "$connLabel · 伙伴：${state.displayRoleName}",
                badgeText = mapChip,
                expanded = isExpanded,
                onToggle = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.CONNECTION
                },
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
                            softWrap = false,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            showDiagnosticsSheet = true
                            viewModel.runDiagnostics()
                        },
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
                            softWrap = false,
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
                        onSelect = viewModel::setMapDisplayPreference,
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
                        onSelect = viewModel::setGameFeatureMode,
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
                            onValueChange = { aliasInput = it },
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
                            onClick = { viewModel.saveRoleAlias(aliasInput) },
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.height(50.dp),
                        ) {
                            Text(
                                text = "保存",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                softWrap = false,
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
                        onClick = { showDevicesSection = !showDevicesSection },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.settingAnchor(SettingAnchorKey.CONN_PAIRED_DEVICES, focusCoordinator),
                    ) {
                        Icon(Icons.Rounded.Devices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (showDevicesSection) "收起已配对设备" else "管理已配对设备",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    TextButton(
                        onClick = viewModel::signOut,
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
                        Text("退出配对", color = colors.coralAlert, maxLines = 1, softWrap = false)
                    }
                }

                if (showDevicesSection) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.pairedDevices.isEmpty()) {
                            Text(
                                text = "暂无可列出的其他已配对设备。",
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
                                            onClick = { viewModel.revokeDevice(dev.deviceId) },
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

        // =====================================================================
        // Card 2: 视觉与感官 (Themes, Palettes, Avatar/Wallpaper, Icons, Haptics)
        // =====================================================================
        item(key = "card_appearance") {
            val isExpanded = expandedCategory == SettingsHubCategory.APPEARANCE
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
                expanded = isExpanded,
                onToggle = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.APPEARANCE
                },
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
                                        onClick = { viewModel.setThemeMode(mode) },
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
                                                softWrap = false,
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
                    onClick = { viewModel.setDynamicAvatarThemeEnabled(!dynamicSelected) },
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
                            onCheckedChange = viewModel::setDynamicAvatarThemeEnabled,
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
                            onClick = { viewModel.setAccentPalette(preset) },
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
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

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
                            text = if (state.settings.frostedDepth <= 0.01f) {
                                "默认纯白纸感"
                            } else {
                                "${(state.settings.frostedDepth * 100).toInt()}%"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.accentPrimary,
                        )
                    }
                    Slider(
                        value = state.settings.frostedDepth,
                        onValueChange = viewModel::setFrostedDepth,
                        valueRange = 0f..1f,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LocalMediaEntryRow(
                        icon = Icons.Rounded.AccountCircle,
                        title = "本地伙伴头像裁剪",
                        subtitle = if (state.settings.customAvatarPath.isNotBlank()) "已使用本机自选圆形头像" else "已自动同步电脑端伙伴头像",
                        onClick = { activeCropTarget = LocalMediaCropTarget.AVATAR },
                        modifier = Modifier.settingAnchor(SettingAnchorKey.APP_CUSTOM_AVATAR, focusCoordinator),
                    )
                    if (state.settings.customAvatarPath.isNotBlank()) {
                        CompactActionPill(
                            text = "恢复自动同步电脑端头像",
                            onClick = { viewModel.setCustomAvatarPath("") },
                        )
                    }
                    LocalMediaEntryRow(
                        icon = Icons.Rounded.WbSunny,
                        title = "浅色日间背景壁纸",
                        subtitle = if (state.settings.dayWallpaperPath.isNotBlank()) "已设置日间自定义壁纸" else "默认温润浅纸渐变背景",
                        onClick = { activeCropTarget = LocalMediaCropTarget.DAY_WALLPAPER },
                        modifier = Modifier.settingAnchor(SettingAnchorKey.APP_DAY_WALLPAPER, focusCoordinator),
                    )
                    LocalMediaEntryRow(
                        icon = Icons.Rounded.NightsStay,
                        title = "深色夜间背景壁纸",
                        subtitle = if (state.settings.nightWallpaperPath.isNotBlank()) "已设置夜间自定义壁纸" else "默认深翠暗夜渐变背景",
                        onClick = { activeCropTarget = LocalMediaCropTarget.NIGHT_WALLPAPER },
                        modifier = Modifier.settingAnchor(SettingAnchorKey.APP_NIGHT_WALLPAPER, focusCoordinator),
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                val effectiveAvatarUrl = state.settings.customAvatarPath.trim()
                    .ifBlank { iconState.companionAvatarUrl }
                    .ifBlank { state.presence.avatarUrl }
                val hasCompanionAvatar = effectiveAvatarUrl.isNotBlank() || iconState.hasSyncedCompanionAvatar
                val isPairedSession = state.authState.connectionState != ConnectionState.UNPAIRED

                Surface(
                    onClick = { showAppIconSheet = true },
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
                                text = "当前：${iconState.activePreset.title} · ${AppIconPreset.entries.size} 款系统图标+自选照片",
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
                    onClick = {
                        iconViewModel.pinCompanionAvatarDirectly(
                            displayNameOverride = state.displayRoleName,
                            preferredAvatarOverride = effectiveAvatarUrl,
                        )
                    },
                    enabled = !iconState.isPinningCompanionAvatar,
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
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (hasCompanionAvatar) {
                                    "自动裁切当前同步头像并润色边框，一键添加到手机桌面"
                                } else {
                                    "配对并同步伙伴头像后即可一键启用，点击查看提示"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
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
                                    contentDescription = "用伙伴头像设为桌面图标",
                                    tint = colors.accentOnPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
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
                                onClick = iconViewModel::clearFeedback,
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
                    onCheckedChange = viewModel::setAtmosphereParticlesEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.APP_ATMOSPHERE_PARTICLES, focusCoordinator),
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
                        CompactActionPill(
                            text = "试震",
                            leadingIcon = Icons.Rounded.AutoAwesome,
                            onClick = viewModel::testHapticFeedback,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    CompanionSegmentedBar(
                        items = listOf(
                            SegmentedTabItem(HapticIntensity.OFF, "关闭"),
                            SegmentedTabItem(HapticIntensity.SUBTLE, "轻柔"),
                            SegmentedTabItem(HapticIntensity.STANDARD, "标准"),
                        ),
                        selectedValue = state.settings.hapticIntensity,
                        onSelect = viewModel::setHapticIntensity,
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
                    onCheckedChange = viewModel::setLiveUpdatesEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.APP_LIVE_UPDATES, focusCoordinator),
                )
            }
        }

        // =====================================================================
        // Card 3: 生活与健康感知 (Health, Music, Routine, Unified Outing, Life Cards, Location)
        // =====================================================================
        item(key = "card_life_health") {
            val isExpanded = expandedCategory == SettingsHubCategory.LIFE_HEALTH
            val activeBadge = if (enabledPerceptionsCount > 0) "已开 $enabledPerceptionsCount 项" else "默认全关"
            GentleSettingsCategoryCard(
                icon = Icons.Rounded.Spa,
                iconTint = colors.success,
                title = SettingsHubCategory.LIFE_HEALTH.title,
                summary = SettingsHubCategory.LIFE_HEALTH.defaultSubtitle,
                badgeText = activeBadge,
                expanded = isExpanded,
                onToggle = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.LIFE_HEALTH
                },
            ) {
                // 3a. Health & Rest Guardian
                PrivacyToggleRow(
                    title = "健康作息守护",
                    subtitle = "融合本机硬件计步与系统健康记录，同步步数、睡眠与心率摘要给${state.displayRoleName}",
                    checked = state.settings.healthConnectEnabled,
                    onCheckedChange = { enable ->
                        viewModel.setHealthConnectEnabled(enable)
                        if (enable) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                state.permissions.hasStepCounterSensor &&
                                !state.permissions.hasActivityRecognitionPermission
                            ) {
                                runCatching {
                                    activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                                }
                            } else if (state.isHealthConnectAvailable && !state.permissions.hasHealthConnectPermission) {
                                HealthPermissionIntentHelper.launchPermissionsOrFallback(
                                    context = context,
                                    permissions = healthPermissions,
                                    launcher = healthPermissionLauncher,
                                    onFallbackFeedback = viewModel::showStatusHint,
                                )
                            }
                        }
                    },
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
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }

                        SimpleToggleRow(
                            title = "今日步数",
                            subtitle = "自动融合本机计步传感器与系统健康总步数",
                            checked = state.settings.healthStepsEnabled,
                            onCheckedChange = viewModel::setHealthStepsEnabled,
                            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_STEPS, focusCoordinator),
                        )
                        SimpleToggleRow(
                            title = "昨晚睡眠时长",
                            subtitle = "仅读取睡眠时长摘要",
                            checked = state.settings.healthSleepEnabled,
                            onCheckedChange = viewModel::setHealthSleepEnabled,
                            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_SLEEP, focusCoordinator),
                        )
                        SimpleToggleRow(
                            title = "静息心率",
                            subtitle = "读取最近一次静息心率",
                            checked = state.settings.healthHeartRateEnabled,
                            onCheckedChange = viewModel::setHealthHeartRateEnabled,
                            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_HEART_RATE, focusCoordinator),
                        )
                        SimpleToggleRow(
                            title = "血压记录",
                            subtitle = "读取收缩压与舒张压摘要",
                            checked = state.settings.healthBloodPressureEnabled,
                            onCheckedChange = viewModel::setHealthBloodPressureEnabled,
                            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_BLOOD_PRESSURE, focusCoordinator),
                        )
                        SimpleToggleRow(
                            title = "运动记录（跑步/健身）",
                            subtitle = "同步最近的跑步、骑行或健身记录，运动后收一句贴心提醒",
                            checked = state.settings.healthExerciseEnabled,
                            onCheckedChange = viewModel::setHealthExerciseEnabled,
                            modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_HEALTH_EXERCISE, focusCoordinator),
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
                                    onClick = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                            runCatching {
                                                activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                                            }.onFailure {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(
                                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                            Uri.fromParts("package", context.packageName, null),
                                                        ),
                                                    )
                                                }
                                            }
                                        } else {
                                            viewModel.onActivityRecognitionPermissionResult(true)
                                        }
                                    },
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
                                    onClick = {
                                        HealthPermissionIntentHelper.launchPermissionsOrFallback(
                                            context = context,
                                            permissions = healthPermissions,
                                            launcher = healthPermissionLauncher,
                                            onFallbackFeedback = viewModel::showStatusHint,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp),
                                )
                                Button(
                                    onClick = viewModel::syncHealthNow,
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
                                        softWrap = false,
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
                    onCheckedChange = viewModel::setNowPlayingEnabled,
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
                                showNotificationOnboardingSheet = true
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
                    onCheckedChange = viewModel::setGentleRoutineEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_GENTLE_ROUTINE, focusCoordinator),
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = colors.hairlineRim,
                )

                // 3d. Unified single Outing & Greeting Cadence (merged from dual legacy controls!)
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
                        onSelect = viewModel::setUnifiedOutingGreetingMode,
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

                // 3e. Declarative Life Dynamics & 6 System Native Signals (unified single 3-tier travel pacing switch above)
                LifeSignalsSettingsSection(
                    settings = state.settings,
                    displayRoleName = state.displayRoleName,
                    hasNotificationListenerPermission = state.permissions.hasNotificationListenerPermission,
                    systemContext = state.systemContext,
                    onSetLifeSignalsEnabled = viewModel::setLifeSignalsEnabled,
                    onSetDetailLevel = viewModel::setLifeSignalDetailLevel,
                    onSetTransientTtlHours = viewModel::setLifeSignalTransientTtlHours,
                    onSetPersistTransient = viewModel::setLifeSignalPersistTransient,
                    onToggleCategory = viewModel::toggleLifeSignalCategory,
                    onAddCustomPackage = viewModel::addCustomLifeSignalPackage,
                    onRemoveCustomPackage = viewModel::removeCustomLifeSignalPackage,
                    onSetSystemContextSignalsEnabled = viewModel::setSystemContextSignalsEnabled,
                    onBindWifiHome = { viewModel.bindCurrentWifiAs("home") },
                    onBindWifiWork = { viewModel.bindCurrentWifiAs("work") },
                    onClearWifiAnchor = viewModel::clearWifiAnchor,
                    onOpenNotificationOnboarding = { showNotificationOnboardingSheet = true },
                    onOpenNotificationLab = { showNotificationLabSheet = true },
                    showInlineLabButton = false,
                    focusCoordinator = focusCoordinator,
                    expandPack3BSignal = expandPack3BSignal,
                    expandSensitivePackSignal = expandSensitivePackSignal,
                    openCustomAppPickerSignal = openCustomAppPickerSignal,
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
                    onCheckedChange = viewModel::setForegroundActivityEnabled,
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
                            onCheckedChange = viewModel::setActivityPrivacyMode,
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

                // 3g. Online Status Sync (de-jargoned!)
                PrivacyToggleRow(
                    title = "在线状态同步",
                    subtitle = "打开 App 时让 ${state.displayRoleName} 知道你来了，绝不录屏或截屏",
                    checked = state.settings.screenHeartbeatEnabled,
                    onCheckedChange = viewModel::setScreenHeartbeatEnabled,
                    modifier = Modifier.settingAnchor(SettingAnchorKey.LIFE_SCREEN_HEARTBEAT, focusCoordinator),
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = colors.hairlineRim,
                )

                // 3h. Optional Smart Power-Saving Location Sharing (default OFF; calibration hidden in pure mode!)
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
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                val nextMode = state.settings.locationShareMode.takeIf { it != LocationShareMode.OFF }
                                    ?: LocationShareMode.FOREGROUND_ONLY
                                requestLocationModeWithPermissionCheck(nextMode)
                            } else {
                                viewModel.setLocationSharingEnabled(false)
                            }
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    CompanionSegmentedBar(
                        items = listOf(
                            SegmentedTabItem(LocationShareMode.OFF, "关闭"),
                            SegmentedTabItem(LocationShareMode.FOREGROUND_ONLY, "仅前台"),
                            SegmentedTabItem(LocationShareMode.CONTINUOUS_BACKGROUND, "持续后台"),
                        ),
                        selectedValue = state.settings.effectiveLocationShareMode,
                        onSelect = ::requestLocationModeWithPermissionCheck,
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
                                pendingLocationMode = state.settings.effectiveLocationShareMode
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    ),
                                )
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
                            onSelect = viewModel::setCoordSystemMode,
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

        // =====================================================================
        // Card 4: 隐私与关于 (Privacy Disclosure, Keep-Alive, Advanced Debug, Safe Reset, About)
        // =====================================================================
        item(key = "card_privacy_about") {
            val isExpanded = expandedCategory == SettingsHubCategory.PRIVACY_ABOUT
            GentleSettingsCategoryCard(
                icon = Icons.Rounded.Security,
                iconTint = colors.accentPrimary,
                title = SettingsHubCategory.PRIVACY_ABOUT.title,
                summary = "隐私透明说明 · 后台常驻引导 · 版本 v${BuildConfig.VERSION_NAME}",
                badgeText = "v${BuildConfig.VERSION_NAME}",
                expanded = isExpanded,
                onToggle = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.PRIVACY_ABOUT
                },
            ) {
                // Privacy Disclosure entry
                Surface(
                    onClick = { showPrivacyDisclosureSheet = true },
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

                // Collapsible Advanced Debugging area (tucks Local Notification Lab cleanly away!)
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
                            .clickable { showAdvancedDebug = !showAdvancedDebug }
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
                                onClick = { showNotificationLabSheet = true },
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
                                    softWrap = false,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    showDiagnosticsSheet = true
                                    viewModel.runDiagnostics()
                                },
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
                                    softWrap = false,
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
                            onClick = { showCapsuleExportDialog = true },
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
                                softWrap = false,
                            )
                        }
                        OutlinedButton(
                            onClick = { importCapsuleLauncher.launch(arrayOf("*/*")) },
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
                                softWrap = false,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Safe appearance & cache reset (warm plain language!)
                OutlinedButton(
                    onClick = { showSafeResetDialog = true },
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
                        softWrap = false,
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
    }

    if (showDiagnosticsSheet) {
        DiagnosticsSheet(
            items = state.diagnosticItems,
            isRunning = state.isRunningDiagnostics,
            onRunAgain = viewModel::runDiagnostics,
            onBuildSanitizedReport = viewModel::formatSanitizedDiagnosticsReport,
            onRepairAction = { action ->
                when (action) {
                    DiagnosticActionType.REQUEST_LOCATION -> {
                        locationPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            ),
                        )
                    }
                    DiagnosticActionType.REQUEST_BATTERY_EXEMPTION -> {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }.onFailure {
                            runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                        }
                    }
                    DiagnosticActionType.REQUEST_NOTIFICATION -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            runCatching { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        } else {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(
                                        Settings.EXTRA_APP_PACKAGE,
                                        context.packageName,
                                    ),
                                )
                            }
                        }
                    }
                    DiagnosticActionType.REQUEST_HEALTH_CONNECT -> {
                        HealthPermissionIntentHelper.launchPermissionsOrFallback(
                            context = context,
                            permissions = healthPermissions,
                            launcher = healthPermissionLauncher,
                            onFallbackFeedback = viewModel::showStatusHint,
                        )
                    }
                    DiagnosticActionType.REQUEST_ACTIVITY_RECOGNITION -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            runCatching {
                                activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                            }
                        } else {
                            viewModel.onActivityRecognitionPermissionResult(true)
                        }
                    }
                    DiagnosticActionType.OPEN_NOTIFICATION_LISTENER -> {
                        showDiagnosticsSheet = false
                        showNotificationOnboardingSheet = true
                    }
                    DiagnosticActionType.OPEN_USAGE_ACCESS -> {
                        runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                    }
                }
            },
            onOpenNotificationLab = {
                showDiagnosticsSheet = false
                showNotificationLabSheet = true
            },
            isPureCompanionMode = !state.effectiveMapEnabled,
            gatewayStatus = state.gatewayStatus,
            serverCapabilities = state.serverCapabilities,
            isPaired = state.authState.connectionState != ConnectionState.UNPAIRED,
            onDismiss = { showDiagnosticsSheet = false },
        )
    }

    if (showNotificationOnboardingSheet) {
        NotificationAccessOnboardingSheet(
            onPermissionVerified = {
                viewModel.refreshSystemPermissions()
                viewModel.showStatusHint("通知使用权已就绪并完成绑定")
            },
            onDismiss = { showNotificationOnboardingSheet = false },
        )
    }

    if (showNotificationLabSheet) {
        LocalNotificationLabSheet(
            detailLevel = state.settings.lifeSignalDetailLevel,
            onSelectDetailLevel = viewModel::setLifeSignalDetailLevel,
            onRunSimulation = viewModel::runNotificationLabSimulation,
            onDismiss = { showNotificationLabSheet = false },
        )
    }

    if (showAppIconSheet) {
        AppIconCustomizerSheet(
            onDismiss = { showAppIconSheet = false },
            viewModel = iconViewModel,
        )
    }

    if (showPrivacyDisclosureSheet) {
        PrivacyDisclosureSheet(
            onDismiss = { showPrivacyDisclosureSheet = false },
        )
    }

    activeCropTarget?.let { cropTarget ->
        val currentPath = when (cropTarget) {
            LocalMediaCropTarget.AVATAR -> state.settings.customAvatarPath
            LocalMediaCropTarget.DAY_WALLPAPER -> state.settings.dayWallpaperPath
            LocalMediaCropTarget.NIGHT_WALLPAPER -> state.settings.nightWallpaperPath
        }
        ImageCropSheet(
            target = cropTarget,
            currentPath = currentPath,
            onSaved = { saved ->
                when (cropTarget) {
                    LocalMediaCropTarget.AVATAR -> viewModel.setCustomAvatarPath(saved)
                    LocalMediaCropTarget.DAY_WALLPAPER -> viewModel.setDayWallpaperPath(saved)
                    LocalMediaCropTarget.NIGHT_WALLPAPER -> viewModel.setNightWallpaperPath(saved)
                }
                activeCropTarget = null
            },
            onCleared = {
                when (cropTarget) {
                    LocalMediaCropTarget.AVATAR -> viewModel.setCustomAvatarPath("")
                    LocalMediaCropTarget.DAY_WALLPAPER -> viewModel.setDayWallpaperPath("")
                    LocalMediaCropTarget.NIGHT_WALLPAPER -> viewModel.setNightWallpaperPath("")
                }
                activeCropTarget = null
            },
            onDismiss = { activeCropTarget = null },
        )
    }

    if (showCapsuleExportDialog) {
        var pass1 by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        var errText by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showCapsuleExportDialog = false },
            title = { Text("设置加密时光胶囊口令") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "所有本地手记、纪念日、游戏战绩、常用地点与附件会使用你的口令离线加密为 .cspace 文件；不会导出电脑端配对密钥。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = pass1,
                        onValueChange = {
                            pass1 = it
                            errText = null
                        },
                        label = { Text("设置口令（至少 ${TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH} 位）") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pass2,
                        onValueChange = {
                            pass2 = it
                            errText = null
                        },
                        label = { Text("再次确认口令") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    errText?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.coralAlert,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = pass1.trim()
                        when {
                            trimmed.length < TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH ->
                                errText = "口令至少需要 ${TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH} 位字符"
                            trimmed != pass2.trim() ->
                                errText = "两次输入的口令不一致，请重新核对"
                            else -> {
                                showCapsuleExportDialog = false
                                pendingExportPassphrase = trimmed
                                val dateTag = java.time.LocalDate.now()
                                    .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                                exportCapsuleLauncher.launch("companion-capsule-$dateTag.cspace")
                            }
                        }
                    },
                ) {
                    Text("选择保存位置", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCapsuleExportDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    pendingImportCapsuleUri?.let { importUri ->
        var importPass by remember(importUri) { mutableStateOf("") }
        var importErr by remember(importUri) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { pendingImportCapsuleUri = null },
            title = { Text("输入时光胶囊口令以恢复") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "验证通过后会安全合并恢复本地手记、纪念日、战绩、常用地点与附件，不会影响当前电脑端配对状态。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = importPass,
                        onValueChange = {
                            importPass = it
                            importErr = null
                        },
                        label = { Text("备份加密口令") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    importErr?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.coralAlert,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = importPass.trim()
                        if (trimmed.length < TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH) {
                            importErr = "请输入至少 ${TimeCapsuleCrypto.MIN_PASSPHRASE_LENGTH} 位备份口令"
                        } else {
                            pendingImportCapsuleUri = null
                            viewModel.importTimeCapsule(importUri, trimmed)
                        }
                    },
                ) {
                    Text("解密并恢复", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportCapsuleUri = null }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showSafeResetDialog) {
        AlertDialog(
            onDismissRequest = { showSafeResetDialog = false },
            title = { Text("清理临时缓存并恢复默认外观？") },
            text = {
                Text(
                    "将恢复默认主题色板、壁纸、排版设置并清理临时缓存文件。\n\n你的电脑端小屋连接和加密登录信息会被完整保留，无需重新配对。",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSafeResetDialog = false
                        runCatching {
                            File(context.filesDir, "custom_media").deleteRecursively()
                            context.cacheDir.listFiles()?.forEach { f ->
                                if (f.isFile) f.delete()
                            }
                        }
                        viewModel.safeResetUiPreservingTokens()
                    },
                ) {
                    Text("确认清理", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSafeResetDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showWidgetGuideDialog) {
        AlertDialog(
            onDismissRequest = { showWidgetGuideDialog = false },
            title = { Text("添加桌面小组件") },
            text = {
                Text(
                    "长按手机桌面空白处 → 点击「微件 / 小组件」→ 找到「陪伴空间」，即可添加 2×2 轻巧卡片、4×2 双城卡片或 4×4 陪伴仪表面板。\n\n你的主题色板与随头像取色会自动同步刷新全部 3 款桌面小组件。",
                )
            },
            confirmButton = {
                Button(onClick = { showWidgetGuideDialog = false }) {
                    Text("知道了", maxLines = 1, softWrap = false)
                }
            },
        )
    }

    if (showQsTilesGuideDialog) {
        AlertDialog(
            onDismissRequest = { showQsTilesGuideDialog = false },
            title = { Text("添加下拉快捷磁贴") },
            text = {
                Text(
                    if (state.effectiveMapEnabled) {
                        "从屏幕顶部下拉打开系统控制中心 → 点击右上角编辑铅笔 → 将「分享此刻」「位置隐身」等陪伴空间磁贴拖入快捷面板即可一键触发。"
                    } else {
                        "从屏幕顶部下拉打开系统控制中心 → 点击右上角编辑铅笔 → 将「分享此刻」磁贴拖入快捷面板即可随手记录。\n\n纯净陪伴模式已自动隐藏多余定位磁贴，更清爽省电。"
                    },
                )
            },
            confirmButton = {
                Button(onClick = { showQsTilesGuideDialog = false }) {
                    Text("知道了", maxLines = 1, softWrap = false)
                }
            },
        )
    }
}

@Composable
private fun GentleSettingsCategoryCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    summary: String,
    badgeText: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "settings_card_chevron",
    )

    GlassCard(
        containerColor = if (expanded) colors.frostedCardStrong else colors.frostedCard,
        contentPadding = PaddingValues(0.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 16.dp),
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
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (badgeText.isNotBlank()) {
                            Surface(
                                shape = CircleShape,
                                color = colors.accentSoft,
                                border = BorderStroke(1.dp, colors.accentBorder),
                            ) {
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.accentPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = colors.textSecondary,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(arrowRotation),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                ) {
                    HorizontalDivider(
                        modifier = Modifier.padding(bottom = 14.dp),
                        color = colors.hairlineRim,
                    )
                    content()
                }
            }
        }
    }
}

@Composable
private fun LocalMediaEntryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.hairlineRim),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textTertiary)
        }
    }
}

@Composable
private fun PrivacyToggleRow(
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
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Surface(
                    shape = CircleShape,
                    color = if (checked) colors.accentSoft else colors.surface,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (checked) colors.accentBorder else colors.hairlineRim,
                    ),
                ) {
                    Text(
                        text = if (checked) "已开启" else "默认关闭",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (checked) colors.accentPrimary else colors.textTertiary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
        CompanionSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun SimpleToggleRow(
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
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
        CompanionSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun DynamicPermissionActionButton(
    granted: Boolean,
    label: String,
    ungrantedIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val grantedContainer = if (colors.isDark) Color(0xFF1B3A2E) else Color(0xFFEAF2EC)
    val grantedContent = if (colors.isDark) Color(0xFF7FD19E) else Color(0xFF2D6A4F)
    val grantedBorder = if (colors.isDark) Color(0xFF2D5947) else Color(0xFFB9D8C6)

    if (granted) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = grantedContainer,
            border = BorderStroke(1.dp, grantedBorder),
            modifier = modifier,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "已授权",
                    tint = grantedContent,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = grantedContent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.accentSoft,
                contentColor = colors.accentPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = modifier,
        ) {
            Icon(
                imageVector = ungrantedIcon,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
