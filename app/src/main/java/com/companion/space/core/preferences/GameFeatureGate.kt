package com.companion.space.core.preferences

import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GameDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified adaptive feature gate for optional Companion Games (`native_v2:*` built-in games
 * and external game plugin extensions such as 62+ game catalogs).
 *
 * Mirrors [MapFeatureGate] cleanly:
 * - [gameFeatureMode]: persisted user choice (`AUTO` / `HIDDEN` / `ENABLED`, default `AUTO`)
 * - [serverGamesAvailable]: live `:6322 GET /status` discovery (`(ready || available) && games.any { it.enabled }`)
 * - [availableGameCatalog]: dynamic server-advertised catalog (0 hardcoded games when unavailable)
 * - [gameProviders]: active providers (e.g. `{"native_v2"}` / `{"native_v2", "external_plugin"}`)
 * - [effectiveGamesEnabled]: `HIDDEN -> false`, `ENABLED -> true`, `AUTO -> serverGamesAvailable`
 */
@Singleton
class GameFeatureGate private constructor(
    private val privacySettingsStore: PrivacySettingsStore,
    private val capabilityCache: ServerCapabilityCache,
    scope: CoroutineScope,
) {
    @Inject
    constructor(
        privacySettingsStore: PrivacySettingsStore,
        capabilityCache: ServerCapabilityCache,
    ) : this(
        privacySettingsStore = privacySettingsStore,
        capabilityCache = capabilityCache,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    val gameFeatureMode: StateFlow<GameFeatureMode> = privacySettingsStore.settings
        .map { it.gameFeatureMode }
        .distinctUntilChanged()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = GameFeatureMode.AUTO,
        )

    val serverGamesAvailable: StateFlow<Boolean> = capabilityCache.serverGamesAvailable

    val availableGameCatalog: StateFlow<List<GameDescriptor>> = capabilityCache.availableGameCatalog

    val gameProviders: StateFlow<Set<String>> = capabilityCache.gameProviders

    val gameCompanionCepActions: StateFlow<Set<String>> = capabilityCache.gameCompanionCepActions

    val dailyChatGamesSupported: StateFlow<Boolean> = capabilityCache.dailyChatGamesSupported

    val extensionsProbed: StateFlow<Boolean> = capabilityCache.extensionsProbed

    val effectiveGamesEnabled: StateFlow<Boolean> = combine(
        gameFeatureMode,
        serverGamesAvailable,
    ) { mode, available ->
        computeEffectiveGamesEnabled(mode, available)
    }.distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = false,
    )

    suspend fun currentEffectiveGamesEnabled(serverUrlOverride: String? = null): Boolean {
        val settings = privacySettingsStore.currentSettings()
        val targetUrl = serverUrlOverride?.takeIf { it.isNotBlank() } ?: settings.gatewayBaseUrl
        val serverAvail = if (targetUrl.isNotBlank()) {
            capabilityCache.get(targetUrl).gamesAvailable
        } else {
            serverGamesAvailable.value
        }
        return computeEffectiveGamesEnabled(settings.gameFeatureMode, serverAvail)
    }

    suspend fun setGameFeatureMode(mode: GameFeatureMode) {
        privacySettingsStore.update { it.copy(gameFeatureMode = mode) }
    }

    companion object {
        fun computeEffectiveGamesEnabled(
            mode: GameFeatureMode,
            serverGamesAvailable: Boolean,
        ): Boolean = mode.resolveEffectiveEnabled(serverGamesAvailable)

        internal fun createForTest(
            privacySettingsStore: PrivacySettingsStore,
            capabilityCache: ServerCapabilityCache,
            scope: CoroutineScope,
        ): GameFeatureGate = GameFeatureGate(privacySettingsStore, capabilityCache, scope)
    }
}
