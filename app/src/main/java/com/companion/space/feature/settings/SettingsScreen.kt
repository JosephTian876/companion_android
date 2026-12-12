package com.companion.space.feature.settings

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
    var showBackgroundLocationDialog by remember { mutableStateOf(false) }
    val iconViewModel: AppIconViewModel = hiltViewModel()
    val iconState by iconViewModel.uiState.collectAsStateWithLifecycle()

    // Stage 1 + Stage 2 precision scroll & botanical breathing highlight coordinator
    val pendingFocus = focusCoordinator?.pendingRequest
    LaunchedEffect(pendingFocus?.requestId) {
        val req = pendingFocus ?: return@LaunchedEffect
        val anchor = req.anchor
        focusCoordinator.consumePendingRequest(req.requestId)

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

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grantMap ->
        val granted = grantMap[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grantMap[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val mode = pendingLocationMode
        pendingLocationMode = null
        viewModel.onLocationPermissionResult(granted = granted, pendingMode = mode)
        // Android 10–16 strictly requires requesting ACCESS_BACKGROUND_LOCATION in a second step
        // AFTER foreground location is granted!
        if (granted &&
            mode == LocationShareMode.CONTINUOUS_BACKGROUND &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            showBackgroundLocationDialog = true
        }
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
        } else if (targetMode == LocationShareMode.CONTINUOUS_BACKGROUND &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !state.permissions.hasBackgroundLocationPermission
        ) {
            showBackgroundLocationDialog = true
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
                onSelectCropTarget = { activeCropTarget = it },
                onOpenAppIconSheet = { showAppIconSheet = true },
                onPinCompanionAvatar = { displayName, preferredAvatarUrl ->
                    iconViewModel.pinCompanionAvatarDirectly(
                        displayNameOverride = displayName,
                        preferredAvatarOverride = preferredAvatarUrl,
                    )
                },
                onClearIconFeedback = iconViewModel::clearFeedback,
                onSetAtmosphereParticlesEnabled = viewModel::setAtmosphereParticlesEnabled,
                onSetHapticIntensity = viewModel::setHapticIntensity,
                onSetLiveUpdatesEnabled = viewModel::setLiveUpdatesEnabled,
                resetAvatarAction = {
                    CompactActionPill(
                        text = "恢复自动同步电脑端头像",
                        onClick = { viewModel.setCustomAvatarPath("") },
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
                onToggleHealthMaster = { enable ->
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
                onSetForegroundActivityEnabled = viewModel::setForegroundActivityEnabled,
                onSetActivityPrivacyMode = viewModel::setActivityPrivacyMode,
                onSetScreenHeartbeatEnabled = viewModel::setScreenHeartbeatEnabled,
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
                onOpenCapsuleExport = { showCapsuleExportDialog = true },
                onLaunchCapsuleImport = { importCapsuleLauncher.launch(arrayOf("*/*")) },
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
                    Text("选择保存位置", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
                    Text("解密并恢复", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportCapsuleUri = null }) {
                    Text("取消", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
                    Text("确认清理", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
