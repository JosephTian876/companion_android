package com.companion.space.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.NoOpSystemPermissionChecker
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.SystemPermissionSnapshot
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.search.CompanionSearchEngine
import com.companion.space.core.search.InlineToggleBinding
import com.companion.space.core.search.OfflineRecordSearchItem
import com.companion.space.core.search.OfflineRecordsSearchRepository
import com.companion.space.core.search.OfflineRecordsSnapshot
import com.companion.space.core.search.QuickScenarioChip
import com.companion.space.core.search.SearchCatalogEntry
import com.companion.space.core.search.SearchHit
import com.companion.space.core.search.SearchResultBucket
import com.companion.space.core.search.SettingSearchRegistry
import com.companion.space.core.signals.LifeSignalPipeline
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.ui.theme.AvatarDynamicThemeEngine
import com.companion.space.widget.WidgetStateStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class Tier2PermissionPrompt {
    NOTIFICATION_ACCESS,
    USAGE_ACCESS,
    HEALTH_PERMISSION,
}

data class GlobalSearchUiState(
    val query: String = "",
    val selectedBucket: SearchResultBucket = SearchResultBucket.ALL,
    val recentQueries: List<String> = emptyList(),
    val settings: PrivacySettings = PrivacySettings(),
    val permissions: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val effectiveMapEnabled: Boolean = false,
    val effectiveGamesEnabled: Boolean = false,
    val isLoadingRecords: Boolean = false,
    val totalOfflineRecordsCount: Int = 0,
    val staticHits: List<SearchHit<SearchCatalogEntry>> = emptyList(),
    val recordHits: List<SearchHit<OfflineRecordSearchItem>> = emptyList(),
    val settingsBucketCount: Int = 0,
    val featuresBucketCount: Int = 0,
    val recordsBucketCount: Int = 0,
    val inlineFeedback: String? = null,
    val pendingPermissionPrompt: Tier2PermissionPrompt? = null,
) {
    val totalResultCount: Int
        get() = when (selectedBucket) {
            SearchResultBucket.ALL -> staticHits.size + recordHits.size
            SearchResultBucket.SETTINGS -> staticHits.size
            SearchResultBucket.FEATURES_AND_GAMES -> staticHits.size
            SearchResultBucket.MY_RECORDS -> recordHits.size
        }

    val isEmptyResult: Boolean
        get() = query.isNotBlank() && totalResultCount == 0 && !isLoadingRecords
}

private data class GlobalSearchLocalState(
    val query: String = "",
    val selectedBucket: SearchResultBucket = SearchResultBucket.ALL,
    val recentQueries: List<String> = emptyList(),
    val permissions: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val effectiveMapEnabledOverride: Boolean? = null,
    val effectiveGamesEnabledOverride: Boolean? = null,
    val isLoadingRecords: Boolean = false,
    val totalOfflineRecordsCount: Int = 0,
    val staticHits: List<SearchHit<SearchCatalogEntry>> = emptyList(),
    val recordHits: List<SearchHit<OfflineRecordSearchItem>> = emptyList(),
    val settingsBucketCount: Int = 0,
    val featuresBucketCount: Int = 0,
    val recordsBucketCount: Int = 0,
    val inlineFeedback: String? = null,
    val pendingPermissionPrompt: Tier2PermissionPrompt? = null,
)

@HiltViewModel
class GlobalSearchViewModel private constructor(
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val companionRepository: CompanionRepository,
    private val locationRepository: LocationRepository,
    private val healthTelemetryRepository: HealthTelemetryRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val systemPermissionChecker: SystemPermissionChecker,
    private val offlineRecordsSearchRepository: OfflineRecordsSearchRepository,
    private val lifeSignalPipeline: LifeSignalPipeline?,
    private val systemContextSignalManager: SystemContextSignalManager?,
    private val appContext: Context?,
    private val computeDispatcher: CoroutineDispatcher,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext appContext: Context,
        privacySettingsRepository: PrivacySettingsRepository,
        companionRepository: CompanionRepository,
        locationRepository: LocationRepository,
        healthTelemetryRepository: HealthTelemetryRepository,
        hapticEngine: HapticFeedbackEngine,
        systemPermissionChecker: SystemPermissionChecker,
        offlineRecordsSearchRepository: OfflineRecordsSearchRepository,
        lifeSignalPipeline: LifeSignalPipeline,
        systemContextSignalManager: SystemContextSignalManager,
    ) : this(
        privacySettingsRepository = privacySettingsRepository,
        companionRepository = companionRepository,
        locationRepository = locationRepository,
        healthTelemetryRepository = healthTelemetryRepository,
        hapticEngine = hapticEngine,
        systemPermissionChecker = systemPermissionChecker,
        offlineRecordsSearchRepository = offlineRecordsSearchRepository,
        lifeSignalPipeline = lifeSignalPipeline,
        systemContextSignalManager = systemContextSignalManager,
        appContext = appContext,
        computeDispatcher = Dispatchers.Default,
        marker = Unit,
    )

    private val local = MutableStateFlow(GlobalSearchLocalState())
    @Volatile private var cachedRecordsEngine: CompanionSearchEngine<OfflineRecordSearchItem>? = null
    private var recordsJob: kotlinx.coroutines.Job? = null
    private var queryJob: kotlinx.coroutines.Job? = null
    private var overlayId = 0L
    val availableGames = companionRepository.availableGameCatalog

    fun onOverlayClosed() {
        overlayId++
        queryJob?.cancel()
        recordsJob?.cancel()
        cachedRecordsEngine = null
        local.update { GlobalSearchLocalState(recentQueries = it.recentQueries) }
    }

    fun updateAvailability(map: Boolean, games: Boolean) {
        local.update { it.copy(effectiveMapEnabledOverride = map, effectiveGamesEnabledOverride = games) }
        recomputeResults()
    }

    val uiState: StateFlow<GlobalSearchUiState> = combine(
        privacySettingsRepository.settings,
        companionRepository.effectiveMapEnabled,
        companionRepository.effectiveGamesEnabled,
        local,
    ) { settings, gateMapEnabled, gateGamesEnabled, extra ->
        val effectiveMap = extra.effectiveMapEnabledOverride ?: gateMapEnabled
        val effectiveGames = extra.effectiveGamesEnabledOverride ?: gateGamesEnabled
        GlobalSearchUiState(
            query = extra.query,
            selectedBucket = extra.selectedBucket,
            recentQueries = extra.recentQueries,
            settings = settings,
            permissions = extra.permissions,
            effectiveMapEnabled = effectiveMap,
            effectiveGamesEnabled = effectiveGames,
            isLoadingRecords = extra.isLoadingRecords,
            totalOfflineRecordsCount = extra.totalOfflineRecordsCount,
            staticHits = extra.staticHits,
            recordHits = extra.recordHits,
            settingsBucketCount = extra.settingsBucketCount,
            featuresBucketCount = extra.featuresBucketCount,
            recordsBucketCount = extra.recordsBucketCount,
            inlineFeedback = extra.inlineFeedback,
            pendingPermissionPrompt = extra.pendingPermissionPrompt,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GlobalSearchUiState(),
    )

    fun onOverlayOpened(
        effectiveMapEnabledOverride: Boolean? = null,
        effectiveGamesEnabledOverride: Boolean? = null,
    ) {
        local.update {
            it.copy(
                effectiveMapEnabledOverride = effectiveMapEnabledOverride,
                effectiveGamesEnabledOverride = effectiveGamesEnabledOverride,
                inlineFeedback = null,
                pendingPermissionPrompt = null,
                isLoadingRecords = true,
            )
        }
        refreshPermissions()
        recordsJob?.cancel()
        val owner = ++overlayId
        cachedRecordsEngine = null
        recordsJob = viewModelScope.launch {
            val snapshot = runCatching { offlineRecordsSearchRepository.loadSnapshot() }
                .getOrDefault(OfflineRecordsSnapshot())
            val engine = withContext(computeDispatcher) {
                offlineRecordsSearchRepository.buildEngine(snapshot)
            }
            if (owner != overlayId) return@launch
            cachedRecordsEngine = engine
            local.update {
                it.copy(
                    isLoadingRecords = false,
                    totalOfflineRecordsCount = snapshot.totalCount,
                )
            }
            recomputeResults()
        }
    }

    fun refreshPermissions() {
        viewModelScope.launch {
            val perms = runCatching { systemPermissionChecker.checkAll() }
                .getOrDefault(SystemPermissionSnapshot())
            local.update { it.copy(permissions = perms) }
        }
    }

    fun onQueryChanged(newQuery: String) {
        local.update {
            it.copy(
                query = newQuery,
                inlineFeedback = null,
            )
        }
        recomputeResults()
    }

    fun onSelectBucket(bucket: SearchResultBucket) {
        if (local.value.selectedBucket == bucket) return
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        local.update { it.copy(selectedBucket = bucket) }
        recomputeResults()
    }

    fun onPickScenarioChip(chip: QuickScenarioChip) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        recordSessionQuery(chip.query)
        local.update {
            it.copy(
                query = chip.query,
                selectedBucket = SearchResultBucket.ALL,
                inlineFeedback = null,
            )
        }
        recomputeResults()
    }

    fun onPickRecentQuery(recent: String) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        local.update {
            it.copy(
                query = recent,
                selectedBucket = SearchResultBucket.ALL,
                inlineFeedback = null,
            )
        }
        recomputeResults()
    }

    fun recordSessionQuery(rawQuery: String) {
        val clean = rawQuery.trim()
        if (clean.isEmpty()) return
        local.update { cur ->
            val updated = (listOf(clean) + cur.recentQueries.filterNot { it.equals(clean, ignoreCase = true) })
                .take(MAX_RECENT_QUERIES)
            cur.copy(recentQueries = updated)
        }
    }

    fun clearRecentQueries() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        local.update { it.copy(recentQueries = emptyList()) }
    }

    fun clearQuery() {
        queryJob?.cancel()
        local.update {
            it.copy(
                query = "",
                selectedBucket = SearchResultBucket.ALL,
                staticHits = emptyList(),
                recordHits = emptyList(),
                settingsBucketCount = 0,
                featuresBucketCount = 0,
                recordsBucketCount = 0,
                inlineFeedback = null,
            )
        }
    }

    fun clearFeedback() {
        local.update { it.copy(inlineFeedback = null) }
    }

    fun dismissPermissionPrompt() {
        local.update { it.copy(pendingPermissionPrompt = null) }
    }

    fun isInlineToggleChecked(binding: InlineToggleBinding, settings: PrivacySettings): Boolean = when (binding) {
        InlineToggleBinding.DYNAMIC_AVATAR_THEME -> settings.dynamicAvatarThemeEnabled
        InlineToggleBinding.ATMOSPHERE_PARTICLES -> settings.atmosphereParticlesEnabled
        InlineToggleBinding.HOME_COTTAGE_SCHEDULE_CAPSULE -> settings.showCottageScheduleCapsule
        InlineToggleBinding.LIVE_UPDATES -> settings.liveUpdatesEnabled
        InlineToggleBinding.GENTLE_ROUTINE -> settings.gentleRoutineEnabled
        InlineToggleBinding.ACTIVITY_PRIVACY -> settings.activityPrivacyMode
        InlineToggleBinding.SCREEN_HEARTBEAT -> settings.screenHeartbeatEnabled
        InlineToggleBinding.DEVICE_STATUS -> settings.deviceStatusSharingEnabled
        InlineToggleBinding.BACKGROUND_VOICE_FGS -> settings.backgroundVoiceFgsEnabled
        InlineToggleBinding.WATCH_AUTO_DUCK -> settings.watchTogetherAutoDuckAudio
        InlineToggleBinding.READ_EYE_CARE -> settings.readerEyeCareFilter
        InlineToggleBinding.READ_AUTO_SCROLL -> settings.readerAutoScroll
        InlineToggleBinding.READ_VOLUME_PAGE_TURN -> settings.readerVolumeKeyPageTurn
        InlineToggleBinding.HEALTH_MASTER -> settings.healthConnectEnabled
        InlineToggleBinding.NOW_PLAYING -> settings.nowPlayingEnabled
        InlineToggleBinding.LIFE_SIGNALS_MASTER -> settings.lifeSignalsEnabled
        InlineToggleBinding.SYSTEM_CONTEXT_MASTER -> settings.systemContextSignalsEnabled
        InlineToggleBinding.FOREGROUND_ACTIVITY -> settings.foregroundActivityEnabled
        InlineToggleBinding.STEALTH_ONE_HOUR -> settings.isLocationStealthActive()
    }

    /**
     * Safety-tiered inline switch toggle directly inside search results:
     * - Tier 1 (10 switches): instant pure-local preference toggle with light haptic tick
     * - Tier 2 (6 switches): permission/action-aware toggle that automatically prompts for
     *   required OS permission when turning ON without granted permission
     */
    fun onToggleInline(binding: InlineToggleBinding, enabled: Boolean) {
        val owner = overlayId
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            val perms = runCatching { systemPermissionChecker.checkAll() }
                .getOrDefault(local.value.permissions)
            if (owner != overlayId) return@launch
            local.update { it.copy(permissions = perms) }

            when (binding) {
                // ---- Tier 1: 10 Pure Local Switches ----
                InlineToggleBinding.DYNAMIC_AVATAR_THEME -> {
                    val cur = privacySettingsRepository.currentSettings()
                    privacySettingsRepository.update { it.copy(dynamicAvatarThemeEnabled = enabled) }
                    syncAvatarDynamicThemeToWidgets(cur, enabled)
                    showInlineFeedback(if (enabled) "已开启随伙伴头像自动取色" else "已切回固定护眼色板")
                }

                InlineToggleBinding.ATMOSPHERE_PARTICLES -> {
                    privacySettingsRepository.update { it.copy(atmosphereParticlesEnabled = enabled) }
                    showInlineFeedback(if (enabled) "已开启天气与窗灯氛围粒子" else "已关闭氛围粒子，更轻盈省电")
                }

                InlineToggleBinding.HOME_COTTAGE_SCHEDULE_CAPSULE -> {
                    privacySettingsRepository.update { it.copy(showCottageScheduleCapsule = enabled) }
                    appContext?.let { ctx ->
                        runCatching { WidgetStateStore.updateShowCottageScheduleCapsule(ctx, enabled) }
                    }
                    showInlineFeedback(
                        if (enabled) {
                            "已在首页与桌面小组件显示陪伴小屋进行中日程"
                        } else {
                            "已隐藏首页与桌面小组件的小屋日程胶囊"
                        },
                    )
                }

                InlineToggleBinding.LIVE_UPDATES -> {
                    privacySettingsRepository.update { it.copy(liveUpdatesEnabled = enabled) }
                    showInlineFeedback(if (enabled) "已开启状态栏实时胶囊提醒" else "已关闭状态栏实时胶囊提醒")
                }

                InlineToggleBinding.GENTLE_ROUTINE -> {
                    privacySettingsRepository.update { it.copy(gentleRoutineEnabled = enabled) }
                    showInlineFeedback(if (enabled) "已开启早安与晚安作息感知" else "已关闭早安与晚安作息感知")
                }

                InlineToggleBinding.ACTIVITY_PRIVACY -> {
                    privacySettingsRepository.update { it.copy(activityPrivacyMode = enabled) }
                    showInlineFeedback(if (enabled) "已开启活动隐私保护模式" else "已关闭活动隐私保护模式")
                }

                InlineToggleBinding.DEVICE_STATUS -> {
                    privacySettingsRepository.update { it.copy(deviceStatusSharingEnabled = enabled) }
                    showInlineFeedback(if (enabled) "已开启设备状态共享" else "已关闭设备状态共享")
                }

                InlineToggleBinding.SCREEN_HEARTBEAT -> {
                    privacySettingsRepository.update { it.copy(screenHeartbeatEnabled = enabled) }
                    showInlineFeedback(if (enabled) "已开启在线状态同步" else "已关闭在线状态同步")
                }

                InlineToggleBinding.BACKGROUND_VOICE_FGS -> {
                    privacySettingsRepository.update { it.copy(backgroundVoiceFgsEnabled = enabled) }
                    showInlineFeedback(
                        if (enabled) {
                            "已开启息屏语音通话保活服务，锁屏切应用不断线"
                        } else {
                            "已关闭息屏语音通话保活，切后台将自动暂停语音"
                        },
                    )
                }

                InlineToggleBinding.WATCH_AUTO_DUCK -> {
                    privacySettingsRepository.update { it.copy(watchTogetherAutoDuckAudio = enabled) }
                    showInlineFeedback(if (enabled) "已开启一起看点评自动降音" else "已关闭一起看点评自动降音")
                }

                InlineToggleBinding.READ_EYE_CARE -> {
                    privacySettingsRepository.update { it.copy(readerEyeCareFilter = enabled) }
                    showInlineFeedback(if (enabled) "已开启一起读护眼暖光滤镜" else "已关闭一起读护眼暖光滤镜")
                }

                InlineToggleBinding.READ_AUTO_SCROLL -> {
                    privacySettingsRepository.update { it.copy(readerAutoScroll = enabled) }
                    showInlineFeedback(if (enabled) "已开启一起读自动滚屏" else "已关闭一起读自动滚屏")
                }

                InlineToggleBinding.READ_VOLUME_PAGE_TURN -> {
                    privacySettingsRepository.update { it.copy(readerVolumeKeyPageTurn = enabled) }
                    showInlineFeedback(if (enabled) "已开启一起读音量键翻页" else "已关闭一起读音量键翻页")
                }

                // ---- Tier 2: 6 Permission / Action-Aware Switches ----
                InlineToggleBinding.HEALTH_MASTER -> {
                    privacySettingsRepository.update { it.withHealthEnabled(enabled) }
                    showInlineFeedback(if (enabled) "已开启健康守护，请选择希望共享的项目" else "已关闭健康作息守护")
                }

                InlineToggleBinding.NOW_PLAYING -> {
                    privacySettingsRepository.update { it.copy(nowPlayingEnabled = enabled) }
                    if (enabled && !perms.hasNotificationListenerPermission) {
                        local.update {
                            it.copy(
                                pendingPermissionPrompt = Tier2PermissionPrompt.NOTIFICATION_ACCESS.takeIf { owner == overlayId },
                                inlineFeedback = "已开启听歌感知，按三步开启通知使用权即可生效",
                            )
                        }
                    } else {
                        showInlineFeedback(if (enabled) "已开启正在听的歌与播客" else "已关闭正在听的歌与播客")
                    }
                }

                InlineToggleBinding.LIFE_SIGNALS_MASTER -> {
                    privacySettingsRepository.update { it.copy(lifeSignalsEnabled = enabled) }
                    if (!enabled) {
                        showInlineFeedback("已关闭生活小动态感知")
                    } else if (!perms.hasNotificationListenerPermission) {
                        local.update {
                            it.copy(
                                pendingPermissionPrompt = Tier2PermissionPrompt.NOTIFICATION_ACCESS.takeIf { owner == overlayId },
                                inlineFeedback = "已开启生活小动态，请先完成通知使用权引导",
                            )
                        }
                    } else {
                        showInlineFeedback("已开启生活小动态感知")
                    }
                }

                InlineToggleBinding.SYSTEM_CONTEXT_MASTER -> {
                    privacySettingsRepository.update { it.copy(systemContextSignalsEnabled = enabled) }
                    if (enabled) {
                        systemContextSignalManager?.refreshAndPushIfChanged(forcePush = true)
                        showInlineFeedback("已开启系统原生情景感知（零耗电锚点）")
                    } else {
                        showInlineFeedback("已关闭系统原生情景感知")
                    }
                }

                InlineToggleBinding.FOREGROUND_ACTIVITY -> {
                    privacySettingsRepository.update { it.copy(foregroundActivityEnabled = enabled) }
                    if (enabled && !perms.hasUsageAccessPermission) {
                        local.update {
                            it.copy(
                                pendingPermissionPrompt = Tier2PermissionPrompt.USAGE_ACCESS.takeIf { owner == overlayId },
                                inlineFeedback = "已开启「当前在忙什么」，需要授予应用使用情况权限",
                            )
                        }
                    } else {
                        showInlineFeedback(if (enabled) "已开启当前在忙什么" else "已关闭当前在忙什么")
                    }
                }

                InlineToggleBinding.STEALTH_ONE_HOUR -> {
                    if (enabled) {
                        locationRepository.pauseStealthOneHour()
                        showInlineFeedback("已开启 1 小时隐身，期间暂停位置更新")
                    } else {
                        locationRepository.resumeFromStealth()
                        showInlineFeedback("已结束隐身，恢复原有位置设置")
                    }
                }
            }
        }
    }

    private fun showInlineFeedback(message: String) {
        local.update { it.copy(inlineFeedback = message) }
    }

    private suspend fun syncAvatarDynamicThemeToWidgets(currentSettings: PrivacySettings, enabled: Boolean) {
        val ctx = appContext ?: return
        if (enabled) {
            val custom = currentSettings.customAvatarPath.trim()
            val fromPresence = companionRepository.presence.value.avatarUrl.trim()
            val source = custom.ifBlank { fromPresence }.ifBlank {
                CompanionAvatarSyncer.localPath(ctx, currentSettings.pairingId)
            }
            val seedArgb = if (source.isNotBlank()) {
                runCatching { AvatarDynamicThemeEngine.extractSeedFromAvatarSource(source)?.seedColor }
                    .getOrNull()
                    ?.let { AvatarDynamicThemeEngine.toOpaqueArgb(it).toLong() and 0xFFFFFFFFL }
            } else {
                null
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

    private fun recomputeResults() {
        queryJob?.cancel()
        val cur = local.value
        queryJob = viewModelScope.launch(computeDispatcher) { search(cur) }
    }

    private suspend fun search(cur: GlobalSearchLocalState) {
        val q = cur.query
        if (q.isBlank()) {
            local.update {
                it.copy(
                    staticHits = emptyList(),
                    recordHits = emptyList(),
                    settingsBucketCount = 0,
                    featuresBucketCount = 0,
                    recordsBucketCount = 0,
                )
            }
            return
        }

        val effectiveMap = cur.effectiveMapEnabledOverride ?: companionRepository.effectiveMapEnabled.value
        val effectiveGames = cur.effectiveGamesEnabledOverride ?: companionRepository.effectiveGamesEnabled.value
        val liveCatalog = companionRepository.availableGameCatalog.value.ifEmpty {
            companionRepository.gatewayStatus.value?.games?.games.orEmpty()
        }
        val allStatic = SettingSearchRegistry.searchStatic(
            rawQuery = q,
            effectiveMapEnabled = effectiveMap,
            bucket = SearchResultBucket.ALL,
            limit = Int.MAX_VALUE,
            effectiveGamesEnabled = effectiveGames,
            dynamicGames = liveCatalog,
        )
        val settingsCount = allStatic.count { it.document.payload.bucket == SearchResultBucket.SETTINGS }
        val featuresCount = allStatic.count { it.document.payload.bucket == SearchResultBucket.FEATURES_AND_GAMES }

        val filteredStatic = when (cur.selectedBucket) {
            SearchResultBucket.ALL -> allStatic
            SearchResultBucket.SETTINGS -> allStatic.filter { it.document.payload.bucket == SearchResultBucket.SETTINGS }
            SearchResultBucket.FEATURES_AND_GAMES -> allStatic.filter {
                it.document.payload.bucket == SearchResultBucket.FEATURES_AND_GAMES
            }
            SearchResultBucket.MY_RECORDS -> emptyList()
        }

        val allRecords = cachedRecordsEngine?.search(rawQuery = q, limit = Int.MAX_VALUE).orEmpty()
        val filteredRecords = when (cur.selectedBucket) {
            SearchResultBucket.ALL, SearchResultBucket.MY_RECORDS -> allRecords
            SearchResultBucket.SETTINGS, SearchResultBucket.FEATURES_AND_GAMES -> emptyList()
        }

        if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive != true) return
        local.update {
            if (it.query != q || it.selectedBucket != cur.selectedBucket) return@update it
            it.copy(
                staticHits = filteredStatic,
                recordHits = filteredRecords,
                settingsBucketCount = settingsCount,
                featuresBucketCount = featuresCount,
                recordsBucketCount = allRecords.size,
            )
        }
    }

    companion object {
        private const val MAX_RECENT_QUERIES = 6

        fun createForTest(
            privacySettingsRepository: PrivacySettingsRepository,
            companionRepository: CompanionRepository,
            locationRepository: LocationRepository,
            healthTelemetryRepository: HealthTelemetryRepository,
            hapticEngine: HapticFeedbackEngine,
            systemPermissionChecker: SystemPermissionChecker = NoOpSystemPermissionChecker,
            offlineRecordsSearchRepository: OfflineRecordsSearchRepository,
        ): GlobalSearchViewModel = GlobalSearchViewModel(
            privacySettingsRepository = privacySettingsRepository,
            companionRepository = companionRepository,
            locationRepository = locationRepository,
            healthTelemetryRepository = healthTelemetryRepository,
            hapticEngine = hapticEngine,
            systemPermissionChecker = systemPermissionChecker,
            offlineRecordsSearchRepository = offlineRecordsSearchRepository,
            lifeSignalPipeline = null,
            systemContextSignalManager = null,
            appContext = null,
            computeDispatcher = Dispatchers.Unconfined,
            marker = Unit,
        )
    }
}
