package com.companion.space.core.preferences

import com.companion.space.core.model.ExtensionsCatalogData
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GatewayHealthData
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.security.PrivateNetworkPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Per-server capability snapshot discovered from `/health`, `/status`, and runtime HTTP 404/405
 * graceful-degradation probes.
 *
 * Strictly scoped by normalized [serverUrl]: switching to another server URL automatically
 * isolates and re-probes capabilities so users moving between S1 pure upstream and S3 enhanced
 * gateways never inherit stale degradation flags.
 */
data class ServerCapabilities(
    val serverUrl: String = "",
    val mapAvailable: Boolean = false,
    val gamesAvailable: Boolean = false,
    val availableGames: List<GameDescriptor> = emptyList(),
    val gameProviders: Set<String> = emptySet(),
    val extensionActions: Map<String, Set<String>> = emptyMap(),
    val gameCompanionCepActions: Set<String> = emptySet(),
    val extensionsProbed: Boolean = false,
    val lifeSignalsSupported: Boolean = true,
    val travelEventsSupported: Boolean = true,
    val travelPlanSupported: Boolean = true,
    val momentSupported: Boolean = true,
    val qrPairingSupported: Boolean = true,
    val presenceSupported: Boolean = true,
    val healthSnapshotSupported: Boolean = true,
    val memorySummarySupported: Boolean = true,
    val retryMemoryAfterNanos: Long = 0L,
    val statusProbed: Boolean = false,
) {
    val dailyChatGamesSupported: Boolean
        get() = gameCompanionCepActions.isNotEmpty()

    fun supportsGameCompanionAction(action: String): Boolean {
        val clean = action.trim()
        if (clean.isEmpty()) return false
        return gameCompanionCepActions.any { it.equals(clean, ignoreCase = true) }
    }

    fun isMapEffective(mode: MapFeatureMode): Boolean =
        mode.resolveEffectiveEnabled(mapAvailable)

    fun isGamesEffective(mode: GameFeatureMode): Boolean =
        mode.resolveEffectiveEnabled(gamesAvailable)
}

/**
 * Thread-safe, server-URL-keyed capability cache shared by [com.companion.space.core.network.GatewayApiClient],
 * repositories, and [MapFeatureGate].
 */
@Singleton
class ServerCapabilityCache @Inject constructor() {

    private val cacheByServer = ConcurrentHashMap<String, ServerCapabilities>()

    @Volatile
    private var activeServerKey: String = ""

    private val _activeCapabilities = MutableStateFlow(ServerCapabilities())
    val activeCapabilities: StateFlow<ServerCapabilities> = _activeCapabilities.asStateFlow()

    private val _serverMapAvailable = MutableStateFlow(false)
    val serverMapAvailable: StateFlow<Boolean> = _serverMapAvailable.asStateFlow()

    private val _serverGamesAvailable = MutableStateFlow(false)
    val serverGamesAvailable: StateFlow<Boolean> = _serverGamesAvailable.asStateFlow()

    private val _availableGameCatalog = MutableStateFlow<List<GameDescriptor>>(emptyList())
    val availableGameCatalog: StateFlow<List<GameDescriptor>> = _availableGameCatalog.asStateFlow()

    private val _gameProviders = MutableStateFlow<Set<String>>(emptySet())
    val gameProviders: StateFlow<Set<String>> = _gameProviders.asStateFlow()

    private val _gameCompanionCepActions = MutableStateFlow<Set<String>>(emptySet())
    val gameCompanionCepActions: StateFlow<Set<String>> = _gameCompanionCepActions.asStateFlow()

    private val _dailyChatGamesSupported = MutableStateFlow(false)
    val dailyChatGamesSupported: StateFlow<Boolean> = _dailyChatGamesSupported.asStateFlow()

    private val _extensionsProbed = MutableStateFlow(false)
    val extensionsProbed: StateFlow<Boolean> = _extensionsProbed.asStateFlow()

    fun normalizeServerKey(serverUrl: String): String =
        PrivateNetworkPolicy.normalizeBaseUrl(serverUrl).lowercase()

    fun get(serverUrl: String): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return ServerCapabilities()
        val value = cacheByServer[key] ?: return ServerCapabilities(serverUrl = key)
        if (!value.memorySummarySupported && value.retryMemoryAfterNanos != 0L &&
            System.nanoTime() - value.retryMemoryAfterNanos >= 0L
        ) {
            return value.copy(memorySummarySupported = true)
        }
        return value
    }

    /**
     * Switches the active server key. When [serverUrl] points to a different server than
     * [activeServerKey], clears any stale active state and publishes the target server's cached
     * (or fresh default) [ServerCapabilities] so probes run cleanly against the new server.
     */
    fun setActiveServer(serverUrl: String): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        val changed = key != activeServerKey
        activeServerKey = key
        val caps = if (key.isBlank()) {
            ServerCapabilities()
        } else {
            cacheByServer.computeIfAbsent(key) { ServerCapabilities(serverUrl = key) }
        }
        if (changed || _activeCapabilities.value != caps) {
            publishActiveCapabilities(caps)
        }
        return caps
    }

    /**
     * Resets cached capabilities for [serverUrl] (or clears all servers when null/blank),
     * forcing fresh re-probing on the next request.
     */
    fun resetForServer(serverUrl: String? = null) {
        if (serverUrl.isNullOrBlank()) {
            cacheByServer.clear()
            activeServerKey = ""
            publishActiveCapabilities(ServerCapabilities())
            return
        }
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return
        cacheByServer.remove(key)
        if (activeServerKey == key) {
            publishActiveCapabilities(ServerCapabilities(serverUrl = key))
        }
    }

    fun updateFromHealth(serverUrl: String, health: GatewayHealthData): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return ServerCapabilities()
        val f = health.features
        val c = health.capabilities
        // Parse BOTH `features` and `capabilities` exposed by `/health`
        // without blanket-disabling routes purely on `api_version` prefix.
        return updateServer(key) { cur ->
            cur.copy(
                mapAvailable = if (f.mapProxy || c.map || c.mapProxy) true else cur.mapAvailable,
                lifeSignalsSupported = if (f.lifeSignals || c.lifeSignals == true) true else cur.lifeSignalsSupported,
                travelEventsSupported = if (f.travel || f.lifeSignals || c.travel == true || c.lifeSignals == true) true else cur.travelEventsSupported,
                travelPlanSupported = if (f.travel || f.lifeSignals || c.travel == true || c.lifeSignals == true) true else cur.travelPlanSupported,
                momentSupported = if (f.moment || c.moment) true else cur.momentSupported,
                qrPairingSupported = if (f.qrPairing || f.qrRedeem || c.qrPairing == true || c.qrRedeem == true) true else cur.qrPairingSupported,
                presenceSupported = if (f.presence || c.presence) true else cur.presenceSupported,
            )
        }
    }

    fun updateFromStatus(serverUrl: String, status: GatewayStatusData): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return ServerCapabilities()
        val caps = status.capabilities
        val feats = status.features
        val mapAvail = status.map.available || caps.map || caps.mapProxy || feats.mapProxy
        val enabledGames = status.games.games.filter { it.enabled && it.resolvedId.isNotBlank() }
        val gamesAvail = (status.games.ready || status.games.available) && enabledGames.isNotEmpty()
        val inferredProviders = buildSet {
            status.games.providers.forEach { p ->
                val clean = p.trim()
                if (clean.isNotEmpty()) add(clean)
            }
            enabledGames.forEach { g ->
                when {
                    g.engine.isNotBlank() -> add(g.engine.trim())
                    g.resolvedId.startsWith("native_v2:", ignoreCase = true) -> add("native_v2")
                    else -> add("external_plugin")
                }
            }
        }
        val qrDeclared = caps.qrPairing ?: caps.qrRedeem
        val inlineExtensions = status.extensions
        val inlineExtActions = inlineExtensions?.extractAllActionsByNamespace()
        val inlineGameCepActions = inlineExtensions?.extractActionsForNamespace(
            "game_companion",
            "astrbot_plugin_game_companion",
        )
        // Respect explicit capabilities/features flags; NEVER blanket-disable
        // `/moment`, `/device/life-signals`, or `/travel/*` merely because `api_version == "1.0"`.
        // Legacy servers without those routes automatically degrade on their first HTTP 404/405.
        return updateServer(key) { cur ->
            val mergedCepActions = inlineGameCepActions ?: cur.gameCompanionCepActions
            cur.copy(
                mapAvailable = mapAvail,
                gamesAvailable = gamesAvail || mergedCepActions.isNotEmpty(),
                availableGames = enabledGames,
                gameProviders = inferredProviders,
                extensionActions = inlineExtActions ?: cur.extensionActions,
                gameCompanionCepActions = mergedCepActions,
                extensionsProbed = cur.extensionsProbed || inlineExtensions != null,
                lifeSignalsSupported = when {
                    caps.lifeSignals != null -> caps.lifeSignals
                    feats.lifeSignals -> true
                    else -> cur.lifeSignalsSupported
                },
                travelEventsSupported = when {
                    caps.travel != null -> caps.travel
                    caps.lifeSignals == true || feats.travel || feats.lifeSignals -> true
                    else -> cur.travelEventsSupported
                },
                travelPlanSupported = when {
                    caps.travel != null -> caps.travel
                    caps.lifeSignals == true || feats.travel || feats.lifeSignals -> true
                    else -> cur.travelPlanSupported
                },
                momentSupported = when {
                    caps.moment || feats.moment -> true
                    else -> cur.momentSupported
                },
                qrPairingSupported = when {
                    qrDeclared != null -> qrDeclared
                    caps.refreshToken || feats.qrPairing || feats.qrRedeem -> true
                    else -> cur.qrPairingSupported
                },
                presenceSupported = when {
                    caps.presence || feats.presence -> true
                    else -> cur.presenceSupported
                },
                memorySummarySupported = caps.memorySummary ?: cur.memorySummarySupported,
                retryMemoryAfterNanos = if (caps.memorySummary != null) 0L else cur.retryMemoryAfterNanos,
                statusProbed = true,
            )
        }
    }

    fun updateFromExtensions(
        serverUrl: String,
        catalog: ExtensionsCatalogData?,
    ): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return ServerCapabilities()
        val allActions = catalog?.extractAllActionsByNamespace().orEmpty()
        val gameActions = catalog?.extractActionsForNamespace(
            "game_companion",
            "astrbot_plugin_game_companion",
        ).orEmpty()
        return updateServer(key) { cur ->
            cur.copy(
                gamesAvailable = cur.gamesAvailable || gameActions.isNotEmpty(),
                extensionActions = allActions,
                gameCompanionCepActions = gameActions,
                extensionsProbed = true,
            )
        }
    }

    fun markLifeSignalsUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(lifeSignalsSupported = false) }
    }

    fun markLifeSignalsSupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(lifeSignalsSupported = true) }
    }

    fun markTravelEventsUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(travelEventsSupported = false) }
    }

    fun markTravelEventsSupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(travelEventsSupported = true) }
    }

    fun markTravelPlanUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(travelPlanSupported = false) }
    }

    fun markTravelPlanSupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(travelPlanSupported = true) }
    }

    fun markMomentUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(momentSupported = false) }
    }

    fun markMomentSupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(momentSupported = true) }
    }

    fun markQrPairingUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(qrPairingSupported = false) }
    }

    fun markQrPairingSupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(qrPairingSupported = true) }
    }

    fun markPresenceUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(presenceSupported = false) }
    }

    fun markPresenceSupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(presenceSupported = true) }
    }

    fun markHealthSnapshotUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(healthSnapshotSupported = false) }
    }

    fun markHealthSnapshotSupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(healthSnapshotSupported = true) }
    }

    fun markMemorySummaryUnsupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) {
            it.copy(memorySummarySupported = false, retryMemoryAfterNanos = System.nanoTime() + 60_000_000_000L)
        }
    }

    fun markMemorySummarySupported(serverUrl: String) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(memorySummarySupported = true, retryMemoryAfterNanos = 0L) }
    }

    fun markMapAvailability(serverUrl: String, available: Boolean) {
        updateServer(normalizeServerKey(serverUrl)) { it.copy(mapAvailable = available) }
    }

    private fun updateServer(
        key: String,
        transform: (ServerCapabilities) -> ServerCapabilities,
    ): ServerCapabilities {
        if (key.isBlank()) return ServerCapabilities()
        val updated = cacheByServer.compute(key) { _, existing ->
            transform(existing ?: ServerCapabilities(serverUrl = key))
        }!!
        if (activeServerKey.isBlank() || activeServerKey == key) {
            activeServerKey = key
            publishActiveCapabilities(updated)
        }
        return updated
    }

    private fun publishActiveCapabilities(caps: ServerCapabilities) {
        _activeCapabilities.value = caps
        _serverMapAvailable.value = caps.mapAvailable
        _serverGamesAvailable.value = caps.gamesAvailable
        _availableGameCatalog.value = caps.availableGames
        _gameProviders.value = caps.gameProviders
        _gameCompanionCepActions.value = caps.gameCompanionCepActions
        _dailyChatGamesSupported.value = caps.dailyChatGamesSupported
        _extensionsProbed.value = caps.extensionsProbed
    }
}
