package com.companion.space.core.preferences

import com.companion.space.core.datastore.PrivacySettingsStore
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
 * Unified reactive feature gate for the optional Companion Map module & server capabilities.
 *
 * Exposes directly subscribable [StateFlow]s for UI, Navigation, Widgets, Diagnostics, and
 * Repositories:
 * - [mapFeatureMode]: persisted user choice (`AUTO` / `PURE_COMPANION` / `FULL_MAP`, default `AUTO`)
 * - [serverMapAvailable]: live `/status` `map.available || capabilities.map`, default `false`
 * - [effectiveMapEnabled]: `PURE_COMPANION -> false`, `FULL_MAP -> true`, `AUTO -> serverMapAvailable`
 * - [serverCapabilities]: per-server capability snapshot (`lifeSignalsSupported`, `momentSupported`,
 *   `qrPairingSupported`, `mapAvailable`, etc.)
 */
@Singleton
class MapFeatureGate private constructor(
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

    val mapFeatureMode: StateFlow<MapFeatureMode> = privacySettingsStore.settings
        .map { it.mapFeatureMode }
        .distinctUntilChanged()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = MapFeatureMode.AUTO,
        )

    val serverCapabilities: StateFlow<ServerCapabilities> = capabilityCache.activeCapabilities

    val serverMapAvailable: StateFlow<Boolean> = capabilityCache.serverMapAvailable

    val effectiveMapEnabled: StateFlow<Boolean> = combine(
        mapFeatureMode,
        serverMapAvailable,
    ) { mode, available ->
        computeEffectiveMapEnabled(mode, available)
    }.distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = false,
    )

    suspend fun currentEffectiveMapEnabled(serverUrlOverride: String? = null): Boolean {
        val settings = privacySettingsStore.currentSettings()
        val targetUrl = serverUrlOverride?.takeIf { it.isNotBlank() } ?: settings.gatewayBaseUrl
        val serverAvail = if (targetUrl.isNotBlank()) {
            capabilityCache.get(targetUrl).mapAvailable
        } else {
            serverMapAvailable.value
        }
        return computeEffectiveMapEnabled(settings.mapFeatureMode, serverAvail)
    }

    suspend fun setMapFeatureMode(mode: MapFeatureMode) {
        privacySettingsStore.update { it.copy(mapFeatureMode = mode) }
    }

    companion object {
        fun computeEffectiveMapEnabled(
            mode: MapFeatureMode,
            serverMapAvailable: Boolean,
        ): Boolean = mode.resolveEffectiveEnabled(serverMapAvailable)

        internal fun createForTest(
            privacySettingsStore: PrivacySettingsStore,
            capabilityCache: ServerCapabilityCache,
            scope: CoroutineScope,
        ): MapFeatureGate = MapFeatureGate(privacySettingsStore, capabilityCache, scope)
    }
}
