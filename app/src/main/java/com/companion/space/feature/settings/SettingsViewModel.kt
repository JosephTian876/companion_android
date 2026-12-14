package com.companion.space.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.backup.TimeCapsuleBackupManager
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HapticIntensity
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LifeSignalCategory
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.NoOpSystemPermissionChecker
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ProactiveTravelMode
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.SystemPermissionSnapshot
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.core.signals.LifeSignalPipeline
import com.companion.space.core.signals.LocalNotificationLabBuffer
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.core.signals.SystemContextSnapshot
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.DiagnosticsRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.ui.theme.AvatarDynamicThemeEngine
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class SettingsUiState(
    val settings: PrivacySettings = PrivacySettings(),
    val authState: AuthState = AuthState(),
    val presence: CompanionPresence = CompanionPresence(),
    val healthSummary: HealthSummarySnapshot = HealthSummarySnapshot(),
    val isHealthConnectAvailable: Boolean = false,
    val isPromotedLiveUpdatesSupported: Boolean = false,
    val permissions: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val pairedDevices: List<PairedDeviceInfo> = emptyList(),
    val deviceListMessage: String? = "展开后查询已配对设备",
    val diagnosticItems: List<DiagnosticCheckItem> = emptyList(),
    val isRunningDiagnostics: Boolean = false,
    val isSyncingHealth: Boolean = false,
    val systemContext: SystemContextSnapshot = SystemContextSnapshot(),
    val gatewayStatus: GatewayStatusData? = null,
    val serverCapabilities: ServerCapabilities = ServerCapabilities(),
    val mapDisplayPreference: MapDisplayPreference = MapDisplayPreference.AUTO,
    val serverMapAvailable: Boolean = false,
    val gameFeatureMode: GameFeatureMode = GameFeatureMode.AUTO,
    val serverGamesAvailable: Boolean = false,
    val isCapsuleBusy: Boolean = false,
    val statusMessage: String? = null,
) {
    val displayRoleName: String
        get() = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }

    val effectiveMapEnabled: Boolean
        get() = mapDisplayPreference.resolveEffectiveMapEnabled(serverMapAvailable)

    val effectiveGamesEnabled: Boolean
        get() = gameFeatureMode.resolveEffectiveEnabled(serverGamesAvailable)

    val unifiedOutingGreetingMode: UnifiedOutingGreetingMode
        get() = UnifiedOutingGreetingMode.resolveFrom(
            travelReaction = settings.travelReactionMode,
            proactive = settings.proactiveTravelMode,
        )
}

private data class SettingsLocalState(
    val deviceListPairing: String = "",
    val isHealthConnectAvailable: Boolean = false,
    val isPromotedLiveUpdatesSupported: Boolean = false,
    val permissions: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val pairedDevices: List<PairedDeviceInfo> = emptyList(),
    val deviceListMessage: String? = "展开后查询已配对设备",
    val diagnosticItems: List<DiagnosticCheckItem> = emptyList(),
    val isRunningDiagnostics: Boolean = false,
    val isSyncingHealth: Boolean = false,
    val systemContext: SystemContextSnapshot = SystemContextSnapshot(),
    val gatewayStatus: GatewayStatusData? = null,
    val serverCapabilities: ServerCapabilities = ServerCapabilities(),
    val serverMapAvailable: Boolean = false,
    val serverGamesAvailable: Boolean = false,
    val isCapsuleBusy: Boolean = false,
    val statusMessage: String? = null,
)

@HiltViewModel
class SettingsViewModel private constructor(
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val authRepository: AuthRepository,
    private val companionRepository: CompanionRepository,
    private val locationRepository: LocationRepository,
    private val healthTelemetryRepository: HealthTelemetryRepository,
    private val diagnosticsRepository: DiagnosticsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val liveUpdatesController: LiveUpdatesController,
    private val systemPermissionChecker: SystemPermissionChecker,
    private val lifeSignalPipeline: LifeSignalPipeline?,
    private val systemContextSignalManager: SystemContextSignalManager?,
    private val timeCapsuleBackupManager: TimeCapsuleBackupManager?,
    private val appContext: Context?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext appContext: Context,
        privacySettingsRepository: PrivacySettingsRepository,
        authRepository: AuthRepository,
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        healthTelemetryRepository: HealthTelemetryRepository,
        diagnosticsRepository: DiagnosticsRepository,
        hapticEngine: HapticFeedbackEngine,
        liveUpdatesController: LiveUpdatesController,
        systemPermissionChecker: SystemPermissionChecker,
        lifeSignalPipeline: LifeSignalPipeline,
        systemContextSignalManager: SystemContextSignalManager,
        timeCapsuleBackupManager: TimeCapsuleBackupManager,
    ) : this(
        privacySettingsRepository = privacySettingsRepository,
        authRepository = authRepository,
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        healthTelemetryRepository = healthTelemetryRepository,
        diagnosticsRepository = diagnosticsRepository,
        hapticEngine = hapticEngine,
        liveUpdatesController = liveUpdatesController,
        systemPermissionChecker = systemPermissionChecker,
        lifeSignalPipeline = lifeSignalPipeline,
        systemContextSignalManager = systemContextSignalManager,
        timeCapsuleBackupManager = timeCapsuleBackupManager,
        appContext = appContext,
        marker = Unit,
    )

    constructor(
        privacySettingsRepository: PrivacySettingsRepository,
        authRepository: AuthRepository,
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        healthTelemetryRepository: HealthTelemetryRepository,
        diagnosticsRepository: DiagnosticsRepository,
        hapticEngine: HapticFeedbackEngine,
        liveUpdatesController: LiveUpdatesController,
        systemPermissionChecker: SystemPermissionChecker,
    ) : this(
        privacySettingsRepository = privacySettingsRepository,
        authRepository = authRepository,
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        healthTelemetryRepository = healthTelemetryRepository,
        diagnosticsRepository = diagnosticsRepository,
        hapticEngine = hapticEngine,
        liveUpdatesController = liveUpdatesController,
        systemPermissionChecker = systemPermissionChecker,
        lifeSignalPipeline = null,
        systemContextSignalManager = null,
        timeCapsuleBackupManager = null,
        appContext = null,
        marker = Unit,
    )

    constructor(
        privacySettingsRepository: PrivacySettingsRepository,
        authRepository: AuthRepository,
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        healthTelemetryRepository: HealthTelemetryRepository,
        diagnosticsRepository: DiagnosticsRepository,
        hapticEngine: HapticFeedbackEngine,
        liveUpdatesController: LiveUpdatesController,
    ) : this(
        privacySettingsRepository = privacySettingsRepository,
        authRepository = authRepository,
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        healthTelemetryRepository = healthTelemetryRepository,
        diagnosticsRepository = diagnosticsRepository,
        hapticEngine = hapticEngine,
        liveUpdatesController = liveUpdatesController,
        systemPermissionChecker = NoOpSystemPermissionChecker,
        lifeSignalPipeline = null,
        systemContextSignalManager = null,
        timeCapsuleBackupManager = null,
        appContext = null,
        marker = Unit,
    )

    private val local = MutableStateFlow(
        SettingsLocalState(
            isPromotedLiveUpdatesSupported = runCatching {
                liveUpdatesController.isPromotedNotificationSupported()
            }.getOrDefault(false),
            gatewayStatus = companionRepository.gatewayStatus.value,
            serverCapabilities = companionRepository.serverCapabilities.value,
            serverMapAvailable = companionRepository.serverMapAvailable.value ||
                (companionRepository.gatewayStatus.value?.let { it.map.available || it.capabilities.map } ?: false),
            serverGamesAvailable = companionRepository.serverGamesAvailable.value ||
                (companionRepository.gatewayStatus.value?.games?.let { (it.ready || it.available) && it.games.any { g -> g.enabled } } ?: false),
        ),
    )

    val uiState: StateFlow<SettingsUiState> = combine(
        privacySettingsRepository.settings,
        authRepository.authState,
        companionRepository.presence,
        healthTelemetryRepository.healthSummary,
        local,
    ) { settings, auth, presence, health, extra ->
        SettingsUiState(
            settings = settings,
            authState = auth,
            presence = presence,
            healthSummary = health,
            isHealthConnectAvailable = extra.isHealthConnectAvailable,
            isPromotedLiveUpdatesSupported = extra.isPromotedLiveUpdatesSupported,
            permissions = extra.permissions,
            pairedDevices = extra.pairedDevices.takeIf { extra.deviceListPairing == auth.pairingId }.orEmpty(),
            deviceListMessage = if (extra.deviceListPairing == auth.pairingId) extra.deviceListMessage else "请重新查询设备",
            diagnosticItems = extra.diagnosticItems,
            isRunningDiagnostics = extra.isRunningDiagnostics,
            isSyncingHealth = extra.isSyncingHealth,
            systemContext = extra.systemContext,
            gatewayStatus = extra.gatewayStatus,
            serverCapabilities = extra.serverCapabilities,
            mapDisplayPreference = MapDisplayPreference.fromCoreMapFeatureMode(settings.mapFeatureMode),
            serverMapAvailable = extra.serverMapAvailable,
            gameFeatureMode = settings.gameFeatureMode,
            serverGamesAvailable = extra.serverGamesAvailable,
            isCapsuleBusy = extra.isCapsuleBusy,
            statusMessage = extra.statusMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    init {
        refreshSystemPermissions()
        viewModelScope.launch {
            combine(
                companionRepository.serverCapabilities,
                companionRepository.serverMapAvailable,
                companionRepository.serverGamesAvailable,
                companionRepository.gatewayStatus,
                privacySettingsRepository.settings,
            ) { caps, gateServerAvail, gateGamesAvail, status, settings ->
                val resolvedServerAvail = if (caps.statusProbed) {
                    gateServerAvail
                } else {
                    gateServerAvail || (status?.let { it.map.available || it.capabilities.map } ?: false)
                }
                val resolvedGamesAvail = if (caps.statusProbed) {
                    gateGamesAvail
                } else {
                    gateGamesAvail || (status?.games?.let { (it.ready || it.available) && it.games.any { g -> g.enabled } } ?: false)
                }
                Triple(caps to status, resolvedServerAvail to resolvedGamesAvail, settings.mapFeatureMode)
            }.collect { (capsAndStatus, availPair, mode) ->
                val (caps, status) = capsAndStatus
                val (serverHasMap, serverHasGames) = availPair
                local.update {
                    it.copy(
                        gatewayStatus = status,
                        serverCapabilities = caps,
                        serverMapAvailable = serverHasMap,
                        serverGamesAvailable = serverHasGames,
                    )
                }
                val effectiveMap = mode.resolveEffectiveEnabled(serverHasMap)
                syncMapModeToWidgetsAndTiles(effectiveMap)
            }
        }
        systemContextSignalManager?.let { mgr ->
            viewModelScope.launch {
                mgr.snapshot.collect { snap ->
                    local.update { it.copy(systemContext = snap) }
                }
            }
        }
    }

    private fun syncMapModeToWidgetsAndTiles(effectiveMapEnabled: Boolean) {
        val ctx = appContext ?: return
        LocationTileComponentController.syncLocationTilesVisibility(ctx, effectiveMapEnabled)
        viewModelScope.launch {
            runCatching { WidgetStateStore.updateMapEnabled(ctx, effectiveMapEnabled) }
        }
    }

    fun refreshSystemPermissions() {
        viewModelScope.launch {
            val hcAvail = runCatching { healthTelemetryRepository.isHealthConnectAvailable() }
                .getOrDefault(false)
            val perms = runCatching { systemPermissionChecker.checkAll() }
                .getOrDefault(SystemPermissionSnapshot())
            val sysCtx = runCatching { systemContextSignalManager?.refreshSnapshot() }.getOrNull()
            local.update {
                it.copy(
                    isHealthConnectAvailable = hcAvail,
                    permissions = perms,
                    systemContext = sysCtx ?: it.systemContext,
                )
            }
        }
    }

    fun onHealthConnectPermissionResult(grantedPermissions: Set<String>) {
        refreshSystemPermissions()
        if (grantedPermissions.isNotEmpty()) {
            syncHealthNow()
        }
    }

    fun onActivityRecognitionPermissionResult(granted: Boolean) {
        refreshSystemPermissions()
        if (granted) {
            local.update { it.copy(statusMessage = "已授权本机计步权限，正在同步今日步数…") }
            syncHealthNow()
        } else {
            local.update { it.copy(statusMessage = "未授予运动与健身权限，可在系统设置中随时开启本机计步") }
        }
    }

    fun showStatusHint(message: String) {
        if (message.isNotBlank()) {
            local.update { it.copy(statusMessage = message) }
        }
    }

    fun onLocationPermissionResult(
        granted: Boolean,
        pendingMode: LocationShareMode? = null,
    ) {
        viewModelScope.launch {
            val perms = runCatching { systemPermissionChecker.checkAll() }
                .getOrDefault(SystemPermissionSnapshot(hasLocationPermission = granted))
            val effectiveGranted = granted || perms.hasLocationPermission
            local.update { it.copy(permissions = perms.copy(hasLocationPermission = effectiveGranted)) }

            if (effectiveGranted) {
                val targetMode = pendingMode ?: privacySettingsRepository.currentSettings().effectiveLocationShareMode
                    .takeIf { it != LocationShareMode.OFF }
                if (targetMode != null) {
                    locationRepository.setLocationShareMode(targetMode)
                    privacySettingsRepository.update {
                        it.copy(
                            locationSharingEnabled = true,
                            locationShareMode = targetMode,
                        )
                    }
                    locationRepository.requestImmediateLocationSync()
                }
                local.update { it.copy(statusMessage = "已获得定位权限，正在同步当前位置…") }
            } else {
                local.update { it.copy(statusMessage = "尚未授予定位权限，允许定位后即可同步当前位置") }
            }
        }
    }

    fun saveRoleAlias(alias: String) {
        val clean = alias.trim()
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(customRoleAlias = clean) }
            when (val res = companionRepository.updateRoleAlias(clean)) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                    local.update { it.copy(statusMessage = "已更新伙伴称呼为「${res.data.ifBlank { clean.ifBlank { "默认称呼" } }}」") }
                }

                is GatewayResult.Error -> {
                    local.update {
                        it.copy(statusMessage = "已保存在本机（电脑端小屋同步稍后重试：${res.message}）")
                    }
                }
            }
        }
    }

    private var deviceQuery = 0L

    fun loadPairedDevices() {
        val query = ++deviceQuery
        val pairing = authRepository.authState.value.pairingId
        local.update { it.copy(pairedDevices = emptyList(), deviceListPairing = pairing, deviceListMessage = "正在查询设备…") }
        viewModelScope.launch {
            val result = authRepository.listPairedDevices()
            if (deviceQuery != query || authRepository.authState.value.pairingId != pairing) return@launch
            local.update {
                when (result) {
                    is GatewayResult.Success -> it.copy(pairedDevices = result.data, deviceListMessage = null)
                    is GatewayResult.Error -> it.copy(deviceListMessage = result.message.ifBlank { "获取已配对设备失败" })
                }
            }
        }
    }

    fun revokeDevice(deviceId: String) {
        val pairing = authRepository.authState.value.pairingId
        viewModelScope.launch {
            val result = authRepository.revokeDevice(deviceId)
            if (authRepository.authState.value.pairingId != pairing) return@launch
            when (result) {
                is GatewayResult.Success -> {
                    deviceQuery++
                    hapticEngine.perform(HapticEmotion.TAB_TICK)
                    local.update { cur ->
                        cur.copy(
                            pairedDevices = cur.pairedDevices.filterNot { it.deviceId == deviceId },
                            deviceListMessage = null,
                            statusMessage = "已撤销该设备授权",
                        )
                    }
                }
                is GatewayResult.Error -> local.update { it.copy(statusMessage = result.message.ifBlank { "撤销设备失败" }) }
            }
        }
    }

    fun signOut() {
        deviceQuery++
        local.update { it.copy(pairedDevices = emptyList(), deviceListMessage = "正在断开连接…") }
        viewModelScope.launch {
            companionRepository.stopRealtimePush()
            val locationStopped = runCatching { locationRepository.stopSharing() }.isSuccess
            val result = authRepository.signOut(revokeRefresh = true)
            if (authRepository.authState.value.hasSession) return@launch
            val message = when {
                !locationStopped -> "本机已断开，请检查定位服务是否已停止"
                result is GatewayResult.Success && result.data -> "本机已断开，电脑端已确认退出"
                result is GatewayResult.Error && result.errorCode == "local_cleanup_failed" -> result.message
                else -> "本机已断开，电脑端状态尚未确认"
            }
            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
            local.update { it.copy(deviceListMessage = "请先配对", statusMessage = message) }
        }
    }

    fun setMapDisplayPreference(mode: MapDisplayPreference) {
        MapDisplayPreferenceStore.write(appContext, mode)
        val effectiveMap = mode.resolveEffectiveMapEnabled(local.value.serverMapAvailable)
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            privacySettingsRepository.setMapFeatureMode(mode.toCoreMapFeatureMode())
            local.update {
                it.copy(
                    statusMessage = "已切换地图显示为「${mode.title}」",
                )
            }
            syncMapModeToWidgetsAndTiles(effectiveMap)
        }
    }

    fun setGameFeatureMode(mode: GameFeatureMode) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            privacySettingsRepository.setGameFeatureMode(mode)
            local.update {
                it.copy(
                    statusMessage = "已切换游戏显示为「${mode.title}」",
                )
            }
        }
    }

    fun setUnifiedOutingGreetingMode(mode: UnifiedOutingGreetingMode) {
        viewModelScope.launch {
            privacySettingsRepository.update {
                it.copy(
                    travelReactionMode = mode.travelReactionMode,
                    proactiveTravelMode = mode.proactiveTravelMode,
                )
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            systemContextSignalManager?.refreshAndPushIfChanged(forcePush = true)
            local.update { it.copy(statusMessage = "已切换出行与日常打招呼节奏：${mode.title}") }
        }
    }

    fun runDiagnostics() {
        if (local.value.isRunningDiagnostics) return
        viewModelScope.launch {
            local.update { it.copy(isRunningDiagnostics = true) }
            val rawItems = runCatching { diagnosticsRepository.runFullChainHealthCheck() }
                .getOrElse { emptyList() }
            val currentMode = privacySettingsRepository.currentSettings().mapFeatureMode
            val effectiveMap = currentMode.resolveEffectiveEnabled(local.value.serverMapAvailable)
            val normalized = DiagnosticsPureCompanionFilter.normalize(rawItems, effectiveMap)
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            local.update {
                it.copy(
                    isRunningDiagnostics = false,
                    diagnosticItems = normalized,
                )
            }
        }
    }

    fun formatSanitizedDiagnosticsReport(): String =
        diagnosticsRepository.formatSanitizedReport(local.value.diagnosticItems)

    // Explicit Privacy Opt-In Setters (ALL default OFF)
    fun setHealthConnectEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { cur ->
                val allSubOff = !cur.healthStepsEnabled &&
                    !cur.healthSleepEnabled &&
                    !cur.healthHeartRateEnabled &&
                    !cur.healthBloodPressureEnabled &&
                    !cur.healthExerciseEnabled
                cur.copy(
                    healthConnectEnabled = enabled,
                    healthStepsEnabled = when {
                        !enabled -> false
                        allSubOff -> true
                        else -> cur.healthStepsEnabled
                    },
                    healthSleepEnabled = if (!enabled) false else cur.healthSleepEnabled,
                    healthHeartRateEnabled = if (!enabled) false else cur.healthHeartRateEnabled,
                    healthBloodPressureEnabled = if (!enabled) false else cur.healthBloodPressureEnabled,
                    healthExerciseEnabled = if (!enabled) false else cur.healthExerciseEnabled,
                )
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            if (enabled) {
                syncHealthNow()
            }
        }
    }

    fun setHealthStepsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(healthStepsEnabled = enabled) }
            if (enabled) syncHealthNow()
        }
    }

    fun setHealthSleepEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(healthSleepEnabled = enabled) }
            if (enabled) syncHealthNow()
        }
    }

    fun setHealthHeartRateEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(healthHeartRateEnabled = enabled) }
            if (enabled) syncHealthNow()
        }
    }

    fun setHealthBloodPressureEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(healthBloodPressureEnabled = enabled) }
            if (enabled) syncHealthNow()
        }
    }

    fun setHealthExerciseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(healthExerciseEnabled = enabled) }
            if (enabled) syncHealthNow()
        }
    }

    // Life Signals, 4 Detail Levels, TTL, Custom Packages & System Native Context
    fun setLifeSignalsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(lifeSignalsEnabled = enabled) }
            if (!enabled) {
                lifeSignalPipeline?.clearAllState()
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun toggleLifeSignalCategory(category: LifeSignalCategory, enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { cur ->
                val updated = if (enabled) {
                    cur.lifeSignalEnabledCategories + category.wireKey
                } else {
                    cur.lifeSignalEnabledCategories - category.wireKey
                }
                cur.copy(lifeSignalEnabledCategories = updated)
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setLifeSignalDetailLevel(level: LifeSignalDetailLevel) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(lifeSignalDetailLevel = level) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            local.update { it.copy(statusMessage = "已切换数据共享精细度：${level.title}") }
        }
    }

    fun setLifeSignalTransientTtlHours(hours: Int) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(lifeSignalTransientTtlHours = hours.coerceIn(2, 6)) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setLifeSignalPersistTransient(persist: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(lifeSignalPersistTransient = persist) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun addCustomLifeSignalPackage(packageName: String) {
        val clean = packageName.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            privacySettingsRepository.update { cur ->
                val exists = cur.lifeSignalCustomPackages.any { it.equals(clean, ignoreCase = true) }
                if (exists) cur else cur.copy(lifeSignalCustomPackages = cur.lifeSignalCustomPackages + clean)
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            local.update { it.copy(statusMessage = "已添加到自定义感知列表：$clean") }
        }
    }

    fun removeCustomLifeSignalPackage(packageName: String) {
        viewModelScope.launch {
            privacySettingsRepository.update { cur ->
                cur.copy(
                    lifeSignalCustomPackages = cur.lifeSignalCustomPackages.filterNot {
                        it.equals(packageName.trim(), ignoreCase = true)
                    },
                )
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setSystemContextSignalsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(systemContextSignalsEnabled = enabled) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            if (enabled) {
                systemContextSignalManager?.refreshAndPushIfChanged(forcePush = true)
            }
        }
    }

    fun setProactiveTravelMode(mode: ProactiveTravelMode) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(proactiveTravelMode = mode) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            systemContextSignalManager?.refreshAndPushIfChanged(forcePush = true)
            local.update { it.copy(statusMessage = "已切换出行打招呼风格：${mode.title}") }
        }
    }

    fun bindCurrentWifiAs(kind: String) {
        viewModelScope.launch {
            val mgr = systemContextSignalManager ?: return@launch
            val labelZh = if (kind.equals("home", ignoreCase = true)) "家" else "公司"
            mgr.bindCurrentWifiAs(kind)
                .onSuccess { ssid ->
                    hapticEngine.perform(HapticEmotion.HOME_ARRIVAL)
                    local.update { it.copy(statusMessage = "已绑定「$ssid」为${labelZh} Wi-Fi 锚点") }
                }
                .onFailure { err ->
                    local.update { it.copy(statusMessage = err.message ?: "绑定 Wi-Fi 锚点失败") }
                }
        }
    }

    fun clearWifiAnchor(kind: String) {
        viewModelScope.launch {
            systemContextSignalManager?.clearWifiAnchor(kind)
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            val labelZh = if (kind.equals("home", ignoreCase = true)) "家" else "公司"
            local.update { it.copy(statusMessage = "已清除${labelZh} Wi-Fi 锚点") }
        }
    }

    fun runNotificationLabSimulation(sample: LocalNotificationLabBuffer.SimulatorSample) {
        val current = uiState.value.settings
        val pipeline = lifeSignalPipeline
        if (pipeline != null) {
            pipeline.runOfflineSimulation(sample, current)
        } else {
            val input = sample.inputFactory(System.currentTimeMillis())
            val extracted = com.companion.space.core.signals.TieredPayloadExtractor.extract(input)
            val cat = com.companion.space.core.signals.LifeCardRuleRegistry.classifyPackageCategory(input.packageName)
            val previewSettings = current.copy(
                lifeSignalsEnabled = true,
                lifeSignalEnabledCategories = if (cat != null) current.lifeSignalEnabledCategories + cat.wireKey else current.lifeSignalEnabledCategories,
            )
            val sig = com.companion.space.core.signals.LifeCardRuleRegistry.extract(extracted, previewSettings)
            val proj = sig?.let { com.companion.space.core.signals.LifeSignalDetailProjector.project(it, previewSettings) }
            LocalNotificationLabBuffer.record(
                extracted = extracted,
                signal = sig,
                projected = proj,
                detailLevelWire = current.lifeSignalDetailLevel.wireValue,
                throttleOutcome = com.companion.space.core.signals.ThrottleOutcome(
                    com.companion.space.core.signals.ThrottleDecision.EMIT_NEW,
                    "离线模拟预览（仅本机演示，未联网发送）",
                ),
                isSimulated = true,
            )
        }
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }

    fun syncHealthNow() {
        if (local.value.isSyncingHealth) return
        viewModelScope.launch {
            local.update { it.copy(isSyncingHealth = true, statusMessage = null) }
            when (val res = healthTelemetryRepository.syncHealthIfEnabled()) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                    val snap = res.data
                    val msg = if (snap.todaySteps != null) {
                        val sourceTag = snap.stepsSource.displayLabel
                        "身心数据已同步（今日 ${snap.todaySteps} 步 · $sourceTag）"
                    } else if (snap.statusDetail.isNotBlank()) {
                        snap.statusDetail
                    } else {
                        "身心数据同步完成"
                    }
                    local.update {
                        it.copy(
                            isSyncingHealth = false,
                            statusMessage = msg,
                        )
                    }
                }

                is GatewayResult.Error -> {
                    local.update {
                        it.copy(
                            isSyncingHealth = false,
                            statusMessage = res.message.ifBlank { "同步未完成，请确认已授权本机计步或健康连接" },
                        )
                    }
                }
            }
        }
    }

    fun setNowPlayingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(nowPlayingEnabled = enabled) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setGentleRoutineEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(gentleRoutineEnabled = enabled) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setLocationSharingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val currentMode = privacySettingsRepository.currentSettings().locationShareMode
                val targetMode = if (currentMode == LocationShareMode.OFF) {
                    LocationShareMode.CONTINUOUS_BACKGROUND
                } else {
                    currentMode
                }
                locationRepository.setLocationShareMode(targetMode)
                privacySettingsRepository.update {
                    it.copy(
                        locationSharingEnabled = true,
                        locationShareMode = targetMode,
                    )
                }
                val perms = runCatching { systemPermissionChecker.checkAll() }
                    .getOrDefault(local.value.permissions)
                local.update { it.copy(permissions = perms) }
                if (perms.hasLocationPermission) {
                    locationRepository.requestImmediateLocationSync()
                }
            } else {
                locationRepository.stopSharing()
                privacySettingsRepository.update {
                    it.copy(
                        locationSharingEnabled = false,
                        locationShareMode = LocationShareMode.OFF,
                    )
                }
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setLocationShareMode(mode: LocationShareMode) {
        viewModelScope.launch {
            locationRepository.setLocationShareMode(mode)
            privacySettingsRepository.update {
                it.copy(
                    locationSharingEnabled = mode != LocationShareMode.OFF,
                    locationShareMode = mode,
                )
            }
            val perms = runCatching { systemPermissionChecker.checkAll() }
                .getOrDefault(local.value.permissions)
            local.update { it.copy(permissions = perms) }
            if (mode != LocationShareMode.OFF && perms.hasLocationPermission) {
                locationRepository.requestImmediateLocationSync()
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setScreenHeartbeatEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(screenHeartbeatEnabled = enabled) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setCoordSystemMode(mode: CoordSystemMode) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(coordSystemMode = mode) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setTravelReactionMode(mode: TravelReactionMode) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(travelReactionMode = mode) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            local.update { it.copy(statusMessage = "已切换旅途节奏：${mode.title}") }
        }
    }

    fun setForegroundActivityEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(foregroundActivityEnabled = enabled) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setActivityPrivacyMode(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(activityPrivacyMode = enabled) }
        }
    }

    // Visual & Sensory Preferences
    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(themeMode = mode) }
            appContext?.let { ctx ->
                runCatching { WidgetStateStore.updateThemeAndAppearance(ctx, themeMode = mode) }
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setAccentPalette(preset: AccentPalettePreset) {
        viewModelScope.launch {
            privacySettingsRepository.update {
                it.copy(
                    accentPalette = preset,
                    dynamicAvatarThemeEnabled = false,
                )
            }
            appContext?.let { ctx ->
                runCatching {
                    WidgetStateStore.updateThemeAndAppearance(
                        context = ctx,
                        accentPalette = preset,
                        clearDynamicSeed = true,
                    )
                }
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun setDynamicAvatarThemeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val currentSettings = privacySettingsRepository.currentSettings()
            privacySettingsRepository.update { it.copy(dynamicAvatarThemeEnabled = enabled) }
            val ctx = appContext
            if (ctx != null) {
                if (enabled) {
                    val avatarSource = resolveActiveAvatarSource(
                        customPath = currentSettings.customAvatarPath,
                        presenceUrl = companionRepository.presence.value.avatarUrl,
                        context = ctx,
                    )
                    val extracted = if (avatarSource.isNotBlank()) {
                        runCatching {
                            AvatarDynamicThemeEngine.extractSeedFromAvatarSource(avatarSource)
                        }.getOrNull()
                    } else {
                        null
                    }
                    val seedArgb = extracted?.seedColor?.let {
                        AvatarDynamicThemeEngine.toOpaqueArgb(it).toLong() and 0xFFFFFFFFL
                    }
                    runCatching {
                        WidgetStateStore.updateThemeAndAppearance(
                            context = ctx,
                            dynamicSeedArgb = seedArgb,
                            clearDynamicSeed = seedArgb == null,
                        )
                    }
                } else {
                    runCatching {
                        WidgetStateStore.updateThemeAndAppearance(
                            context = ctx,
                            accentPalette = currentSettings.accentPalette,
                            clearDynamicSeed = true,
                        )
                    }
                }
            }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            local.update {
                it.copy(
                    statusMessage = if (enabled) {
                        "已开启随头像取色，主题与桌面小组件已自动柔和染色"
                    } else {
                        "已恢复使用固定护眼色板"
                    },
                )
            }
        }
    }

    fun setFrostedDepth(depth: Float) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(frostedDepth = depth.coerceIn(0f, 1f)) }
        }
    }

    fun setCustomAvatarPath(path: String) {
        val cleanPath = path.trim()
        viewModelScope.launch {
            val currentSettings = privacySettingsRepository.currentSettings()
            privacySettingsRepository.update { it.copy(customAvatarPath = cleanPath) }
            appContext?.let { ctx ->
                val seedArgb = if (currentSettings.dynamicAvatarThemeEnabled) {
                    val avatarSource = resolveActiveAvatarSource(
                        customPath = cleanPath,
                        presenceUrl = companionRepository.presence.value.avatarUrl,
                        context = ctx,
                    )
                    runCatching {
                        AvatarDynamicThemeEngine.extractSeedFromAvatarSource(avatarSource)?.seedColor
                    }.getOrNull()?.let {
                        AvatarDynamicThemeEngine.toOpaqueArgb(it).toLong() and 0xFFFFFFFFL
                    }
                } else {
                    null
                }
                runCatching {
                    WidgetStateStore.updateThemeAndAppearance(
                        context = ctx,
                        customAvatarPath = cleanPath,
                        dynamicSeedArgb = seedArgb,
                        clearDynamicSeed = currentSettings.dynamicAvatarThemeEnabled && seedArgb == null,
                    )
                }
            }
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
            local.update {
                it.copy(
                    statusMessage = if (cleanPath.isBlank()) "已恢复同步默认头像" else "已更新本地伙伴头像并同步至桌面小组件",
                )
            }
        }
    }

    private fun resolveActiveAvatarSource(
        customPath: String,
        presenceUrl: String,
        context: Context,
    ): String {
        val custom = customPath.trim()
        if (custom.isNotBlank()) return custom
        val fromPresence = presenceUrl.trim()
        if (fromPresence.isNotBlank()) return fromPresence
        val synced = File(context.filesDir, CompanionAvatarSyncer.SYNCED_AVATAR_FILENAME)
        return if (synced.exists() && synced.length() > 100L) synced.absolutePath else ""
    }

    fun setDayWallpaperPath(path: String) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(dayWallpaperPath = path.trim()) }
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
            local.update {
                it.copy(
                    statusMessage = if (path.isBlank()) "已恢复默认浅色背景" else "已设置浅色日间壁纸",
                )
            }
        }
    }

    fun setNightWallpaperPath(path: String) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(nightWallpaperPath = path.trim()) }
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
            local.update {
                it.copy(
                    statusMessage = if (path.isBlank()) "已恢复默认暗夜背景" else "已设置深色夜间壁纸",
                )
            }
        }
    }

    /**
     * Safe UI & cache reset strictly preserving Keystore pairing tokens and gateway endpoints.
     */
    fun safeResetUiPreservingTokens() {
        viewModelScope.launch {
            privacySettingsRepository.resetUiPreferencesPreservingConnection()
            appContext?.let { ctx ->
                runCatching {
                    WidgetStateStore.updateThemeAndAppearance(
                        context = ctx,
                        accentPalette = AccentPalettePreset.BOTANICAL_JADE,
                        themeMode = ThemeMode.SYSTEM,
                        customAvatarPath = "",
                        clearDynamicSeed = true,
                    )
                }
            }
            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
            local.update {
                it.copy(statusMessage = "已清理临时缓存并恢复默认外观，电脑端连接已完整保留")
            }
        }
    }

    fun setAtmosphereParticlesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(atmosphereParticlesEnabled = enabled) }
        }
    }

    fun setHapticIntensity(intensity: HapticIntensity) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(hapticIntensity = intensity) }
            if (intensity != HapticIntensity.OFF) {
                hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
            }
        }
    }

    fun testHapticFeedback() {
        hapticEngine.perform(HapticEmotion.HOME_ARRIVAL)
    }

    fun setLiveUpdatesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(liveUpdatesEnabled = enabled) }
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun exportTimeCapsule(targetUri: Uri, passphrase: String) {
        val manager = timeCapsuleBackupManager
        val ctx = appContext
        if (manager == null || ctx == null) {
            local.update { it.copy(statusMessage = "备份模块尚未就绪，请稍后再试") }
            return
        }
        viewModelScope.launch {
            local.update { it.copy(isCapsuleBusy = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = ctx.contentResolver.openOutputStream(targetUri)
                        ?: throw IllegalStateException("无法打开目标文件，请重新选择保存位置")
                    out.use { stream ->
                        manager.exportToStream(stream, passphrase).getOrThrow()
                    }
                }
            }
            result.onSuccess { summary ->
                hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                local.update {
                    it.copy(
                        isCapsuleBusy = false,
                        statusMessage = summary.toExportSuccessMessage(),
                    )
                }
            }.onFailure { err ->
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                local.update {
                    it.copy(
                        isCapsuleBusy = false,
                        statusMessage = err.message?.takeIf { m -> m.isNotBlank() } ?: "导出加密备份失败，请重试",
                    )
                }
            }
        }
    }

    fun importTimeCapsule(sourceUri: Uri, passphrase: String) {
        val manager = timeCapsuleBackupManager
        val ctx = appContext
        if (manager == null || ctx == null) {
            local.update { it.copy(statusMessage = "恢复模块尚未就绪，请稍后再试") }
            return
        }
        viewModelScope.launch {
            local.update { it.copy(isCapsuleBusy = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = ctx.contentResolver.openInputStream(sourceUri)
                        ?: throw IllegalStateException("无法读取该备份文件，请重新选择")
                    input.use { stream ->
                        manager.importFromStream(stream, passphrase).getOrThrow()
                    }
                }
            }
            result.onSuccess { summary ->
                hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                local.update {
                    it.copy(
                        isCapsuleBusy = false,
                        statusMessage = summary.toRestoreSuccessMessage(),
                    )
                }
            }.onFailure { err ->
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                local.update {
                    it.copy(
                        isCapsuleBusy = false,
                        statusMessage = err.message?.takeIf { m -> m.isNotBlank() } ?: "恢复备份失败，请核对口令后重试",
                    )
                }
            }
        }
    }

    fun clearStatusMessage() {
        local.update { it.copy(statusMessage = null) }
    }
}
