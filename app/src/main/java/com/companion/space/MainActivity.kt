package com.companion.space

import android.app.PictureInPictureParams
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.activity.NowPlayingListenerService
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.preferences.GameFeatureGate
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.di.WebViewCacheClient
import com.companion.space.feature.map.LocalRetainedMapWebViewHost
import com.companion.space.feature.map.RetainedMapWebViewHost
import com.companion.space.feature.settings.LocationTileComponentController
import com.companion.space.ui.navigation.CompanionNavHost
import com.companion.space.ui.navigation.IncomingAppAction
import com.companion.space.ui.LocalDay
import com.companion.space.ui.navigation.parseIntentToAppAction
import com.companion.space.ui.theme.AvatarDynamicThemeEngine
import com.companion.space.ui.theme.CompanionSpaceTheme
import com.companion.space.ui.theme.LocalBotanicalGlassBackdrop
import com.companion.space.ui.theme.rememberAvatarSeedColor
import com.companion.space.ui.theme.rememberBotanicalGlassBackdropState
import com.companion.space.ui.theme.resolveSystemBarAppearance
import com.companion.space.widget.WidgetStateStore
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import javax.inject.Inject

/**
 * Thin Edge-to-Edge host Activity for Companion Space.
 * Dynamically synchronizes system status/navigation bar contrast with [CompanionSpaceTheme],
 * guards `companion://map` deep links safely in map-free Pure Companion mode, and delegates
 * all feature logic to ViewModels and [CompanionNavHost].
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var privacySettingsRepository: PrivacySettingsRepository
    @Inject lateinit var companionRepository: CompanionRepository
    @Inject lateinit var togetherRepository: TogetherRepository
    @Inject lateinit var locationRepository: Lazy<LocationRepository>
    @Inject lateinit var healthTelemetryRepository: Lazy<HealthTelemetryRepository>
    @Inject lateinit var deviceContextSyncManager: Lazy<DeviceContextSyncManager>
    @Inject lateinit var hapticEngine: HapticFeedbackEngine
    @Inject @WebViewCacheClient lateinit var webViewCacheClient: OkHttpClient
    @Inject lateinit var authRepository: AuthRepository

    private var pendingAction by mutableStateOf<IncomingAppAction?>(null)
    private lateinit var retainedMapWebViewHost: RetainedMapWebViewHost

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        LocalDay.observe(this)
        retainedMapWebViewHost = RetainedMapWebViewHost(
            activityContext = this,
            hapticEngine = hapticEngine,
            okHttpClient = webViewCacheClient,
            sessionTokenProvider = { authRepository.getActiveSessionToken() },
            sessionOwner = {
                val auth = authRepository.authState.value
                auth.pairingId.takeIf { auth.hasSession } to auth.baseUrl
            },
        )
        lifecycleScope.launch {
            authRepository.authState.collect { auth ->
                retainedMapWebViewHost.bindPairing(auth.pairingId.takeIf { auth.hasSession })
            }
        }
        pendingAction = parseIntentToAppAction(intent).takeIf { savedInstanceState == null }
        if (pendingAction is IncomingAppAction.OpenPairingQr) intent.data = null

        setContent {
            val settingsOrNull by privacySettingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = null,
            )
            val settingsLoaded = settingsOrNull != null
            val settings = settingsOrNull ?: PrivacySettings()
            val presence by companionRepository.presence.collectAsStateWithLifecycle()
            val auth by authRepository.authState.collectAsStateWithLifecycle()
            val gatewayStatus by companionRepository.gatewayStatus.collectAsStateWithLifecycle()
            val serverCapabilities by companionRepository.serverCapabilities.collectAsStateWithLifecycle()
            val effectiveMapEnabled by companionRepository.effectiveMapEnabled.collectAsStateWithLifecycle()
            val effectiveGamesEnabled by companionRepository.effectiveGamesEnabled.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val systemBarAppearance = resolveSystemBarAppearance(
                themeMode = settings.themeMode,
                systemDark = systemDark,
                companionIsNight = presence.weather.isNight,
            )
            val useDark = systemBarAppearance.isDarkTheme

            // Dynamically sync system status bar & navigation bar icon contrast across all 4
            // system/app dark-light combinations (including ATMOSPHERE_AUTO day/night transitions).
            DisposableEffect(useDark) {
                enableEdgeToEdge(
                    statusBarStyle = createStatusBarStyle(useDark = useDark),
                    navigationBarStyle = createNavigationBarStyle(useDark = useDark),
                )
                onDispose {}
            }

            // Unified adaptive map feature gate: sync tiles, widgets, residual WebView & deep links
            LaunchedEffect(effectiveMapEnabled) {
                LocationTileComponentController.syncLocationTilesVisibility(
                    context = this@MainActivity,
                    enabled = effectiveMapEnabled,
                )
                runCatching {
                    WidgetStateStore.updateMapEnabled(this@MainActivity, effectiveMapEnabled)
                }
                if (!effectiveMapEnabled && ::retainedMapWebViewHost.isInitialized) {
                    runCatching { retainedMapWebViewHost.releaseWebView() }
                }
            }

            val rawServerGamesAvailable = serverCapabilities.gamesAvailable ||
                (
                    gatewayStatus != null &&
                        (gatewayStatus?.games?.ready == true || gatewayStatus?.games?.available == true) &&
                        gatewayStatus?.games?.games.orEmpty().any { it.enabled && it.resolvedId.isNotBlank() }
                )
            val rawServerMapAvailable = serverCapabilities.mapAvailable ||
                gatewayStatus?.map?.available == true ||
                gatewayStatus?.capabilities?.map == true ||
                gatewayStatus?.capabilities?.mapProxy == true ||
                gatewayStatus?.features?.mapProxy == true
            val resolvedGamesEnabled = GameFeatureGate.computeEffectiveGamesEnabled(
                mode = settings.gameFeatureMode,
                serverGamesAvailable = rawServerGamesAvailable,
            )
            val resolvedMapEnabled = MapFeatureGate.computeEffectiveMapEnabled(
                mode = settings.mapFeatureMode,
                serverMapAvailable = rawServerMapAvailable,
            )
            val mapDeepLinkAllowed = resolveMapDeepLinkAllowed(
                presenceMapAvailable = presence.mapAvailable,
                gatewayMapAvailable = rawServerMapAvailable,
                explicitMapFeatureEnabled = resolvedMapEnabled,
            )
            val capabilitiesProbed = serverCapabilities.statusProbed || gatewayStatus != null
            val explicitlyDisabled = when (pendingAction) {
                is IncomingAppAction.OpenGamesTab -> settings.gameFeatureMode == GameFeatureMode.HIDDEN
                is IncomingAppAction.OpenMapTab,
                is IncomingAppAction.OpenMapScene,
                is IncomingAppAction.OpenPostcard,
                -> settings.mapFeatureMode == MapFeatureMode.PURE_COMPANION
                else -> false
            }
            val gatesSettled = when (pendingAction) {
                is IncomingAppAction.OpenGamesTab -> effectiveGamesEnabled == resolvedGamesEnabled
                is IncomingAppAction.OpenMapTab,
                is IncomingAppAction.OpenMapScene,
                is IncomingAppAction.OpenPostcard,
                -> effectiveMapEnabled == resolvedMapEnabled
                else -> true
            }
            var deepLinkProbeTimedOut by remember(pendingAction) { mutableStateOf(false) }
            LaunchedEffect(pendingAction, capabilitiesProbed, gatesSettled, explicitlyDisabled, settingsLoaded) {
                if (isCapabilityGatedAction(pendingAction) && !explicitlyDisabled && (!settingsLoaded || !capabilitiesProbed || !gatesSettled)) {
                    delay(COLD_START_DEEP_LINK_PROBE_TIMEOUT_MS)
                    deepLinkProbeTimedOut = true
                }
            }
            val capabilityReadyNow = when (pendingAction) {
                is IncomingAppAction.OpenGamesTab -> resolvedGamesEnabled && effectiveGamesEnabled
                is IncomingAppAction.OpenMapTab,
                is IncomingAppAction.OpenMapScene,
                is IncomingAppAction.OpenPostcard,
                -> mapDeepLinkAllowed && effectiveMapEnabled
                else -> true
            }
            val deferDeepLink = shouldDeferIncomingActionUntilProbed(
                action = pendingAction,
                capabilitiesProbed = capabilitiesProbed,
                capabilityReadyNow = capabilityReadyNow,
                timedOut = deepLinkProbeTimedOut,
                gatesSettled = gatesSettled,
                explicitlyDisabled = explicitlyDisabled,
                settingsLoaded = settingsLoaded,
            )
            val guardedIncomingAction = if (deferDeepLink) {
                null
            } else {
                sanitizeIncomingActionForMapAvailability(
                    action = pendingAction,
                    mapFeatureEnabled = mapDeepLinkAllowed,
                )
            }
            LaunchedEffect(pendingAction, mapDeepLinkAllowed, deferDeepLink) {
                if (!deferDeepLink && pendingAction is IncomingAppAction.OpenMapTab && !mapDeepLinkAllowed) {
                    pendingAction = null
                }
            }

            // OKLCH avatar dynamic seed extraction & live synchronization to desktop Glance widgets
            // Disk probe strictly off main thread (StrictMode-clean!)
            val effectiveAvatarSource = settings.customAvatarPath.trim().ifBlank { presence.avatarUrl.trim() }
            val dynamicAvatarSeedColor = rememberAvatarSeedColor(
                avatarSource = effectiveAvatarSource,
                enabled = settings.dynamicAvatarThemeEnabled,
            )

            LaunchedEffect(
                settings.dynamicAvatarThemeEnabled,
                settings.pairingId,
                effectiveAvatarSource,
                dynamicAvatarSeedColor,
                settings.accentPalette,
                settings.themeMode,
                settings.showCottageScheduleCapsule,
            ) {
                val nextSeedArgb = if (settings.dynamicAvatarThemeEnabled && dynamicAvatarSeedColor != null) {
                    AvatarDynamicThemeEngine.toOpaqueArgb(dynamicAvatarSeedColor).toLong() and 0xFFFFFFFFL
                } else {
                    null
                }
                val needsSync = withContext(Dispatchers.IO) {
                    val current = WidgetStateStore.readSnapshot(this@MainActivity)
                    current.customAvatar != settings.customAvatarPath.isNotBlank() ||
                        current.accentPaletteName != settings.accentPalette.name ||
                        current.themeModeName != settings.themeMode.name ||
                        current.dynamicSeedArgb != nextSeedArgb ||
                        current.showCottageScheduleCapsule != settings.showCottageScheduleCapsule
                }
                if (needsSync) {
                    runCatching {
                        WidgetStateStore.updateThemeAndAppearance(
                            context = this@MainActivity,
                            accentPalette = settings.accentPalette,
                            themeMode = settings.themeMode,
                            dynamicSeedArgb = nextSeedArgb,
                            clearDynamicSeed = nextSeedArgb == null,
                            customAvatarPath = settings.customAvatarPath,
                            showCottageScheduleCapsule = settings.showCottageScheduleCapsule,
                        )
                    }
                }
            }

            val glassBackdropState = rememberBotanicalGlassBackdropState()

            CompanionSpaceTheme(
                themeMode = settings.themeMode,
                accentPalette = settings.accentPalette,
                frostedDepth = settings.frostedDepth,
                companionIsNight = presence.weather.isNight,
                dynamicAvatarSeedColor = dynamicAvatarSeedColor,
            ) {
                val resolvedDisplayName = settings.customRoleAlias.trim()
                    .ifBlank { presence.roleName.trim() }
                    .ifBlank { "伙伴" }
                CompositionLocalProvider(
                    LocalRetainedMapWebViewHost provides retainedMapWebViewHost,
                    LocalBotanicalGlassBackdrop provides glassBackdropState,
                ) {
                    CompanionNavHost(
                        incomingAction = guardedIncomingAction,
                        pairingId = auth.pairingId.takeIf { auth.hasSession }.orEmpty(),
                        onConsumeIncomingAction = { pendingAction = null },
                        onEnterPip = ::enterCompanionPipMode,
                        hapticEngine = hapticEngine,
                        companionRepository = companionRepository,
                        togetherRepository = togetherRepository,
                        companionDisplayName = resolvedDisplayName,
                        customRoleAliasSet = settings.customRoleAlias.isNotBlank(),
                        effectiveMapEnabledOverride = resolvedMapEnabled,
                        effectiveGamesEnabledOverride = resolvedGamesEnabled,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::retainedMapWebViewHost.isInitialized) {
            retainedMapWebViewHost.resumeFromBackground()
        }
        companionRepository.startRealtimePush()
        lifecycleScope.launch(Dispatchers.IO) {
            locationRepository.get().setAppVisible(true)
            deviceContextSyncManager.get().onAppForegrounded()
        }
        lifecycleScope.launch {
            val settings = privacySettingsRepository.currentSettings()
            val locRepo = withContext(Dispatchers.IO) { locationRepository.get() }
            locRepo.recoverSharing(settings.locationGrantId)
            if (shouldTriggerForegroundLocationSync(
                    mode = settings.effectiveLocationShareMode,
                    isStealthActive = settings.isLocationStealthActive(),
                    lastSuccessfulUploadAtMs = locRepo.lastSuccessfulUploadAtMs.value,
                )
            ) {
                runCatching { locRepo.uploadCurrentLocationNow() }
            }
            if (settings.healthConnectEnabled) {
                runCatching {
                    withContext(Dispatchers.IO) { healthTelemetryRepository.get() }.syncHealthIfEnabled()
                }
            }
            if (settings.nowPlayingEnabled || settings.lifeSignalsEnabled) {
                NowPlayingListenerService.requestRebindSafely(this@MainActivity)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        lifecycleScope.launch(Dispatchers.IO) {
            locationRepository.get().setAppVisible(false)
        }
        if (!isInPictureInPictureMode) {
            if (::retainedMapWebViewHost.isInitialized) {
                retainedMapWebViewHost.pauseForBackground()
            }
            companionRepository.stopRealtimePush()
            lifecycleScope.launch(Dispatchers.IO) {
                deviceContextSyncManager.get().onAppBackgrounded()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::retainedMapWebViewHost.isInitialized && shouldTrimMapGpuMemory(level)) {
            retainedMapWebViewHost.trimGpuMemory()
        }
    }

    override fun onDestroy() {
        if (::retainedMapWebViewHost.isInitialized) {
            retainedMapWebViewHost.destroy()
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseIntentToAppAction(intent)?.let { action ->
            pendingAction = action
            if (action is IncomingAppAction.OpenPairingQr) intent.data = null
        }
    }

    private fun enterCompanionPipMode() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        runCatching { enterPictureInPictureMode(params) }
    }

    companion object {
        const val FOREGROUND_RESUME_STALE_THRESHOLD_MS = 60_000L
        const val COLD_START_DEEP_LINK_PROBE_TIMEOUT_MS = 3_000L

        internal fun isCapabilityGatedAction(action: IncomingAppAction?): Boolean = when (action) {
            is IncomingAppAction.OpenMapTab,
            is IncomingAppAction.OpenMapScene,
            is IncomingAppAction.OpenPostcard,
            is IncomingAppAction.OpenGamesTab,
            -> true
            else -> false
        }

        /**
         * Holds widget/postcard/game cold-start deep links until `/status` capability probing
         * completes (or [COLD_START_DEEP_LINK_PROBE_TIMEOUT_MS] elapses) so frame-1 default
         * `effectiveMapEnabled=false` / `effectiveGamesEnabled=false` NEVER erases the user's deep link.
         */
        internal fun shouldDeferIncomingActionUntilProbed(
            action: IncomingAppAction?,
            capabilitiesProbed: Boolean,
            capabilityReadyNow: Boolean,
            timedOut: Boolean,
            gatesSettled: Boolean = true,
            explicitlyDisabled: Boolean = false,
            settingsLoaded: Boolean = true,
        ): Boolean {
            if (!isCapabilityGatedAction(action)) return false
            if (timedOut) return false
            if (!settingsLoaded) return true
            if (explicitlyDisabled) return false
            if (!gatesSettled) return true
            if (capabilityReadyNow || capabilitiesProbed) return false
            return true
        }

        // Standard Material / Now in Android translucent scrims for legacy 3-button nav contrast.
        private val LIGHT_SYSTEM_BAR_DARK_SCRIM = AndroidColor.argb(0x80, 0x1B, 0x1B, 0x1B)

        /**
         * Builds the edge-to-edge status bar style for the resolved theme polarity:
         * - `useDark = true` -> dark bar with light (white) status icons/clock
         * - `useDark = false` -> light bar with dark status icons/clock
         */
        fun createStatusBarStyle(useDark: Boolean): SystemBarStyle = if (useDark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                scrim = AndroidColor.TRANSPARENT,
                darkScrim = LIGHT_SYSTEM_BAR_DARK_SCRIM,
            )
        }

        /**
         * Builds the edge-to-edge navigation bar style matching [useDark].
         */
        fun createNavigationBarStyle(useDark: Boolean): SystemBarStyle = if (useDark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                scrim = AndroidColor.TRANSPARENT,
                darkScrim = LIGHT_SYSTEM_BAR_DARK_SCRIM,
            )
        }

        /**
         * Resolves whether `companion://map` / `OpenMapTab` deep links are allowed to navigate to
         * the map screen. Accepts an optional [explicitMapFeatureEnabled] override so
         * `MapFeatureMode` / `effectiveMapEnabled` state plugs in cleanly with a single argument.
         */
        fun resolveMapDeepLinkAllowed(
            presenceMapAvailable: Boolean,
            gatewayMapAvailable: Boolean,
            explicitMapFeatureEnabled: Boolean? = null,
        ): Boolean = explicitMapFeatureEnabled ?: (presenceMapAvailable || gatewayMapAvailable)

        /**
         * Safe deep-link fallback guard for map-free Pure Companion mode.
         * When [mapFeatureEnabled] is `false`, `companion://map` (`IncomingAppAction.OpenMapTab`)
         * is safely intercepted and converted to [fallbackAction] (default `null`, keeping the user
         * safely on Home without blank screens or dead routes). All non-map actions pass through.
         */
        fun sanitizeIncomingActionForMapAvailability(
            action: IncomingAppAction?,
            mapFeatureEnabled: Boolean,
            fallbackAction: IncomingAppAction? = null,
        ): IncomingAppAction? {
            if (action is IncomingAppAction.OpenMapTab && !mapFeatureEnabled) {
                return fallbackAction
            }
            return action
        }

        /**
         * Determines whether foreground resume (`MainActivity.onStart`) should trigger an immediate
         * silent location sync:
         * - `FOREGROUND_ONLY`: always sync on resume unless stealth active.
         * - `CONTINUOUS_BACKGROUND`: sync immediately whenever last successful upload age > 60s.
         */
        fun shouldTriggerForegroundLocationSync(
            mode: LocationShareMode,
            isStealthActive: Boolean,
            lastSuccessfulUploadAtMs: Long,
            nowMs: Long = System.currentTimeMillis(),
        ): Boolean {
            if (isStealthActive) return false
            return when (mode) {
                LocationShareMode.FOREGROUND_ONLY -> true
                LocationShareMode.CONTINUOUS_BACKGROUND -> {
                    lastSuccessfulUploadAtMs <= 0L ||
                        (nowMs - lastSuccessfulUploadAtMs) > FOREGROUND_RESUME_STALE_THRESHOLD_MS
                }
                LocationShareMode.OFF -> false
            }
        }

        /**
         * Determines whether Android's [ComponentCallbacks2.onTrimMemory] level warrants trimming
         * non-visible WebGL tile/texture caches inside [RetainedMapWebViewHost].
         */
        @Suppress("DEPRECATION")
        fun shouldTrimMapGpuMemory(level: Int): Boolean = when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            -> true
            else -> false
        }
    }
}
