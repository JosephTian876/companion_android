package com.companion.space.feature.settings

import com.companion.space.ui.components.LocationAction
import com.companion.space.ui.components.rememberLocationRequest
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.companion.space.core.health.selectedHealthPermissions
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.backup.TimeCapsuleCrypto
import com.companion.space.core.health.HealthPermissionIntentHelper
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.DiagnosticActionType
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.search.LocalSettingsFocusCoordinator
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsDirectSheet
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.SettingsSubExpand
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.theme.BotanicalTheme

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
    var aliasInput by remember(state.settings.pairingId) {
        mutableStateOf(state.settings.customRoleAlias)
    }
    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var showDevicesSection by remember { mutableStateOf(false) }
    var showAppIconSheet by rememberSaveable { mutableStateOf(false) }
    var showPrivacyDisclosureSheet by remember { mutableStateOf(false) }
    var showNotificationOnboardingSheet by remember { mutableStateOf(false) }
    var showNotificationLabSheet by remember { mutableStateOf(false) }
    var showAdvancedDebug by remember { mutableStateOf(false) }
    var activeCropTarget by rememberSaveable { mutableStateOf<LocalMediaCropTarget?>(null) }
    var showSafeResetDialog by remember { mutableStateOf(false) }
    val capsules = viewModel.capsules
    val capsule by capsules.state.collectAsStateWithLifecycle()
    var showCapsuleExportDialog by rememberSaveable { mutableStateOf(false) }
    var waitingForTarget by rememberSaveable { mutableStateOf(false) }
    var pendingImportCapsuleUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var showWidgetGuideDialog by remember { mutableStateOf(false) }
    var showQsTilesGuideDialog by remember { mutableStateOf(false) }

    val exportCapsuleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (waitingForTarget) {
            waitingForTarget = false
            capsules.targetPicked(uri)
        }
    }

    val importCapsuleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) capsules.report("已取消选择备份")
        else pendingImportCapsuleUri = uri
    }
    var expandPack3BSignal by remember { mutableIntStateOf(0) }
    var expandSensitivePackSignal by remember { mutableIntStateOf(0) }
    var openCustomAppPickerSignal by remember { mutableIntStateOf(0) }
    var expandKeepAliveGuideSignal by remember { mutableIntStateOf(0) }
    var showBackgroundLocationDialog by remember { mutableStateOf(false) }
    val iconViewModel: AppIconViewModel = hiltViewModel()
    val iconState by iconViewModel.uiState.collectAsStateWithLifecycle()

    // Stage 1 + Stage 2 precision scroll & botanical breathing highlight coordinator
    val pendingFocus = focusCoordinator?.pendingRequest
    LaunchedEffect(pendingFocus?.requestId) {
        val req = pendingFocus ?: return@LaunchedEffect
        val anchor = req.anchor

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
        focusCoordinator.consumePendingRequest(req.requestId)
    }

    // Direct sheet launch requests triggered from global search
    val pendingSheet = focusCoordinator?.pendingDirectSheet
    LaunchedEffect(pendingSheet?.requestId) {
        val req = pendingSheet ?: return@LaunchedEffect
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
        focusCoordinator.consumePendingDirectSheet(req.requestId)
    }

    // Re-check all real Android OS permissions every time user returns from System Settings!
    DisposableEffect(lifecycleOwner, showDiagnosticsSheet) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> iconViewModel.onHostPaused()
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.refreshSystemPermissions()
                    iconViewModel.onHostResumed()
                    if (showDiagnosticsSheet) {
                        viewModel.runDiagnostics()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val healthPermissions = remember(state.settings) { state.settings.selectedHealthPermissions() }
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

    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshSystemPermissions()
        if (granted) {
            viewModel.showStatusHint("已开启「始终允许」后台定位，锁屏与重启后均可低功耗稳定守护")
        } else {
            viewModel.showStatusHint("可随时在系统权限 → 位置信息中设为「始终允许」以防止锁屏中断")
        }
    }

    val requestLocation = rememberLocationRequest(state.settings.pairingId) { action, granted ->
        val mode = (action as? LocationAction.Select)?.mode
        viewModel.onLocationPermissionResult(granted = granted, pendingMode = mode)
        if (granted && mode == LocationShareMode.CONTINUOUS_BACKGROUND &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !state.permissions.hasBackgroundLocationPermission
        ) showBackgroundLocationDialog = true
    }

    fun requestLocationModeWithPermissionCheck(mode: LocationShareMode) = requestLocation(LocationAction.Select(mode))

    LaunchedEffect(showDevicesSection) {
        if (showDevicesSection) {
            viewModel.loadPairedDevices()
        }
    }

    val connLabel = when (state.authState.connectionState) {
        ConnectionState.CONNECTED_V2 -> "已配对"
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

        item(key = "card_connection") {
            val isExpanded = expandedCategory == SettingsHubCategory.CONNECTION
            SettingsConnectionSectionCard(
                state = state,
                connLabel = connLabel,
                expanded = isExpanded,
                aliasInput = aliasInput,
                onAliasInputChange = { aliasInput = it },
                showDevicesSection = showDevicesSection,
                onToggleDevicesSection = { showDevicesSection = !showDevicesSection },
                onToggleExpanded = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.CONNECTION
                },
                onOpenPairing = onOpenPairing,
                onOpenDiagnostics = {
                    showDiagnosticsSheet = true
                    viewModel.runDiagnostics()
                },
                onSetMapDisplayPreference = viewModel::setMapDisplayPreference,
                onSetGameFeatureMode = viewModel::setGameFeatureMode,
                onSaveRoleAlias = viewModel::saveRoleAlias,
                onSignOut = viewModel::signOut,
                onRevokeDevice = viewModel::revokeDevice,
                onRevokeTrustedHost = viewModel::revokeTrustedHost,
                focusCoordinator = focusCoordinator,
            )
        }

        item(key = "card_appearance") {
            val isExpanded = expandedCategory == SettingsHubCategory.APPEARANCE
            SettingsAppearanceSectionCard(
                state = state,
                iconState = iconState,
                themeModeTitle = themeModeTitle,
                expanded = isExpanded,
                onToggleExpanded = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.APPEARANCE
                },
                onSetThemeMode = viewModel::setThemeMode,
                onSetDynamicAvatarThemeEnabled = viewModel::setDynamicAvatarThemeEnabled,
                onSetAccentPalette = viewModel::setAccentPalette,
                onSetFrostedDepth = viewModel::setFrostedDepth,
                interactionPreferences = {
                    InteractionPreferences(state.settings, focusCoordinator, viewModel::updateInteractionPreference)
                },
                onSelectCropTarget = { activeCropTarget = it },
                onResyncCompanionAvatar = viewModel::resyncCompanionAvatar,
                onOpenAppIconSheet = { showAppIconSheet = true },
                onPinCompanionAvatar = { displayName, preferredAvatarUrl ->
                    iconViewModel.pinCompanionAvatarDirectly(
                        displayNameOverride = displayName,
                        preferredAvatarOverride = preferredAvatarUrl,
                    )
                },
                onDismissShortcutPermissionGuide = iconViewModel::dismissPermissionGuide,
                onClearIconFeedback = iconViewModel::clearFeedback,
                onSetAtmosphereParticlesEnabled = viewModel::setAtmosphereParticlesEnabled,
                onSetShowCottageScheduleCapsule = viewModel::setShowCottageScheduleCapsule,
                onSetHapticIntensity = viewModel::setHapticIntensity,
                onSetLiveUpdatesEnabled = viewModel::setLiveUpdatesEnabled,
                resetAvatarAction = {
                    CompactActionPill(
                        text = "恢复自动同步电脑端头像",
                        onClick = { viewModel.clearCustomAvatar(state.settings.customAvatarPath) },
                    )
                },
                hapticTestAction = {
                    CompactActionPill(
                        text = "试震",
                        leadingIcon = Icons.Rounded.AutoAwesome,
                        onClick = viewModel::testHapticFeedback,
                    )
                },
                focusCoordinator = focusCoordinator,
            )
        }

        item(key = "card_life_health") {
            val isExpanded = expandedCategory == SettingsHubCategory.LIFE_HEALTH
            SettingsLifeHealthSectionCard(
                state = state,
                enabledPerceptionsCount = enabledPerceptionsCount,
                expanded = isExpanded,
                onToggleExpanded = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.LIFE_HEALTH
                },
                onToggleHealthMaster = viewModel::setHealthConnectEnabled,
                onSetAverageRate = viewModel::setHealthAverageRateEnabled,
                onSetWorkoutDetails = viewModel::setHealthWorkoutDetailsEnabled,
                onSetHealthBackground = viewModel::setHealthBackgroundEnabled,
                onSetHealthStepsEnabled = viewModel::setHealthStepsEnabled,
                onSetHealthSleepEnabled = viewModel::setHealthSleepEnabled,
                onSetHealthHeartRateEnabled = viewModel::setHealthHeartRateEnabled,
                onSetHealthBloodPressureEnabled = viewModel::setHealthBloodPressureEnabled,
                onSetHealthExerciseEnabled = viewModel::setHealthExerciseEnabled,
                onRequestActivityRecognitionPermission = {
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
                onRequestHealthConnectPermission = {
                    HealthPermissionIntentHelper.launchPermissionsOrFallback(
                        context = context,
                        permissions = healthPermissions,
                        launcher = healthPermissionLauncher,
                        onFallbackFeedback = viewModel::showStatusHint,
                    )
                },
                onSyncHealthNow = viewModel::syncHealthNow,
                onSetNowPlayingEnabled = viewModel::setNowPlayingEnabled,
                onOpenNotificationOnboarding = { showNotificationOnboardingSheet = true },
                onSetGentleRoutineEnabled = viewModel::setGentleRoutineEnabled,
                onSetUnifiedOutingGreetingMode = viewModel::setUnifiedOutingGreetingMode,
                onSetLifeSignalsEnabled = viewModel::setLifeSignalsEnabled,
                onSetLifeSignalDetailLevel = viewModel::setLifeSignalDetailLevel,
                onSetLifeSignalTransientTtlHours = viewModel::setLifeSignalTransientTtlHours,
                onSetLifeSignalPersistTransient = viewModel::setLifeSignalPersistTransient,
                onToggleLifeSignalCategory = viewModel::toggleLifeSignalCategory,
                onAddCustomLifeSignalPackage = viewModel::addCustomLifeSignalPackage,
                onRemoveCustomLifeSignalPackage = viewModel::removeCustomLifeSignalPackage,
                onSetSystemContextSignalsEnabled = viewModel::setSystemContextSignalsEnabled,
                onBindWifiHome = { viewModel.bindCurrentWifiAs("home") },
                onBindWifiWork = { viewModel.bindCurrentWifiAs("work") },
                onClearWifiAnchor = viewModel::clearWifiAnchor,
                onOpenNotificationLab = { showNotificationLabSheet = true },
                expandPack3BSignal = expandPack3BSignal,
                expandSensitivePackSignal = expandSensitivePackSignal,
                openCustomAppPickerSignal = openCustomAppPickerSignal,
                onConsumeAppPicker = { openCustomAppPickerSignal = 0 },
                onSetForegroundActivityEnabled = viewModel::setForegroundActivityEnabled,
                onSetActivityPrivacyMode = viewModel::setActivityPrivacyMode,
                onSetScreenHeartbeatEnabled = viewModel::setScreenHeartbeatEnabled,
                onSetDeviceStatus = viewModel::setDeviceStatusSharing,
                onSetExternalAddress = viewModel::setExternalAddressLookup,
                onSetExternalTiles = viewModel::setExternalMapTiles,
                onToggleLocationSharing = { enabled ->
                    if (enabled) {
                        val nextMode = state.settings.locationShareMode.takeIf { it != LocationShareMode.OFF }
                            ?: LocationShareMode.FOREGROUND_ONLY
                        requestLocationModeWithPermissionCheck(nextMode)
                    } else {
                        viewModel.setLocationSharingEnabled(false)
                    }
                },
                onSelectLocationMode = ::requestLocationModeWithPermissionCheck,
                onRequestLocationPermission = {
                    if (!state.permissions.hasLocationPermission) {
                        requestLocation(LocationAction.Check)
                    } else {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }
                    }
                },
                onSetCoordSystemMode = viewModel::setCoordSystemMode,
                focusCoordinator = focusCoordinator,
            )
        }

        item(key = "card_privacy_about") {
            val isExpanded = expandedCategory == SettingsHubCategory.PRIVACY_ABOUT
            SettingsPrivacyAboutSectionCard(
                state = state,
                expanded = isExpanded,
                showAdvancedDebug = showAdvancedDebug,
                expandKeepAliveGuideSignal = expandKeepAliveGuideSignal,
                onToggleExpanded = {
                    expandedCategory = if (isExpanded) null else SettingsHubCategory.PRIVACY_ABOUT
                },
                onToggleAdvancedDebug = { showAdvancedDebug = !showAdvancedDebug },
                onOpenPrivacyDisclosure = { showPrivacyDisclosureSheet = true },
                onOpenNotificationLab = { showNotificationLabSheet = true },
                onOpenDiagnostics = {
                    showDiagnosticsSheet = true
                    viewModel.runDiagnostics()
                },
                capsule = capsule,
                onOpenCapsuleExport = { showCapsuleExportDialog = true },
                onLaunchCapsuleImport = {
                    runCatching { importCapsuleLauncher.launch(arrayOf("*/*")) }
                        .onFailure { capsules.report("文件选择器不可用，尚未开始恢复") }
                },
                onOpenSafeReset = { showSafeResetDialog = true },
                onOpenAbout = onOpenAbout,
                focusCoordinator = focusCoordinator,
            )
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
                    DiagnosticActionType.REQUEST_LOCATION -> requestLocation(LocationAction.Check)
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
            enabled = state.settings.lifeSignalsEnabled || state.settings.nowPlayingEnabled,
            onPermissionVerified = {
                viewModel.refreshSystemPermissions()
                viewModel.showStatusHint("已获得通知使用权")
            },
            onDismiss = { showNotificationOnboardingSheet = false },
        )
    }

    if (showNotificationLabSheet) {
        LocalNotificationLabSheet(
            detailLevel = state.settings.lifeSignalDetailLevel,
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
        ImageCropSheet(
            target = cropTarget,
            currentPath = cropTarget.path(state.settings),
            onCommit = { expected, frame -> viewModel.saveAppearance(cropTarget, expected, frame) },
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
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                if (!capsules.chooseTarget(trimmed)) return@Button
                                waitingForTarget = true
                                val dateTag = java.time.LocalDate.now()
                                    .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                                runCatching {
                                    exportCapsuleLauncher.launch("companion-capsule-$dateTag.cspace")
                                }.onFailure {
                                    waitingForTarget = false
                                    capsules.targetPicked(null, unavailable = true)
                                }
                            }
                        }
                    },
                ) {
                    Text("选择保存位置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCapsuleExportDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            },
        )
    }

    pendingImportCapsuleUri?.let { importUri ->
        var importPass by remember(importUri) { mutableStateOf("") }
        var importErr by remember(importUri) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { pendingImportCapsuleUri = null },
            title = { Text("查看时光胶囊") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "先检查备份和本机资料并显示预览。确认恢复前不会更改现有资料或配对。",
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
                            capsules.checkArchive(importUri, trimmed)
                        }
                    },
                ) {
                    Text("检查并预览")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportCapsuleUri = null }) {
                    Text("取消", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            },
        )
    }

    capsule.preview?.let { preview ->
        AlertDialog(
            onDismissRequest = capsules::cancelRestore,
            title = { Text("确认恢复时光胶囊？") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val counts = preview.changes
                    Text("新增 ${preview.added} 条，更新 ${preview.replacements} 条，跳过 ${preview.skipped} 条。")
                    Text("手记 ${counts.diaryCount} · 纪念日 ${counts.anniversaryCount} · 书籍 ${counts.localBookCount} · 地点 ${counts.savedPlaceCount} · 此刻 ${counts.momentCount} · 战绩 ${counts.gameStatsCount}")
                    Text("使用 ${counts.mediaFileCount} 个附件，未使用 ${preview.unusedMedia} 个。")
                    if (preview.conflicts > 0) {
                        Text("跳过的记录中有 ${preview.conflicts} 条存在冲突，保留本机内容。")
                    }
                    if (counts.pausedCount > 0) {
                        Text("${counts.pausedCount} 篇待发手记仅保存在本机，不会自动分享。")
                    }
                }
            },
            confirmButton = {
                if (preview.changes.totalRecords > 0) {
                    Button(onClick = capsules::confirmRestore) { Text("确认恢复") }
                } else {
                    TextButton(onClick = capsules::cancelRestore) { Text("没有可恢复的更改") }
                }
            },
            dismissButton = {
                if (preview.changes.totalRecords > 0) {
                    TextButton(onClick = capsules::cancelRestore) { Text("取消") }
                }
            },
        )
    }

    if (showSafeResetDialog) {
        val expected = remember { state.settings }
        AlertDialog(
            onDismissRequest = { showSafeResetDialog = false },
            title = { Text("恢复默认外观？") },
            text = {
                Text(
                    "将恢复主题和阅读排版，清除本机自选的伙伴头像、日间和夜间壁纸。\n\n配对、隐身、共享权限和通话方式均保留。",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSafeResetDialog = false
                        viewModel.safeResetUiPreservingTokens(expected)
                    },
                ) {
                    Text("确认恢复", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSafeResetDialog = false }) {
                    Text("取消", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
                    Text("知道了", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            },
        )
    }

    if (showBackgroundLocationDialog) {
        AlertDialog(
            onDismissRequest = { showBackgroundLocationDialog = false },
            title = { Text("再完成一步：允许后台持续位置守护") },
            text = {
                Text(
                    "已获得前台定位权限。为了让你锁屏、切到后台或重启手机后依然能安静同步位置（在家连 Wi-Fi 时不会唤醒 GPS 耗电），建议在接下来的系统权限页将位置信息设为「始终允许」。",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBackgroundLocationDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            runCatching {
                                backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                            }.onFailure {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                runCatching { context.startActivity(intent) }
                            }
                        }
                    },
                ) {
                    Text("前往设为始终允许", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBackgroundLocationDialog = false }) {
                    Text("稍后再说", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
                    Text("知道了", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            },
        )
    }
}
