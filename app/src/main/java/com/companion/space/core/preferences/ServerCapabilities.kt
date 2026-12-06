package com.companion.space.core.preferences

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
    val lifeSignalsSupported: Boolean = true,
    val travelEventsSupported: Boolean = true,
    val travelPlanSupported: Boolean = true,
    val momentSupported: Boolean = true,
    val qrPairingSupported: Boolean = true,
    val presenceSupported: Boolean = true,
    val statusProbed: Boolean = false,
) {
    fun isMapEffective(mode: MapFeatureMode): Boolean =
        mode.resolveEffectiveEnabled(mapAvailable)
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

    fun normalizeServerKey(serverUrl: String): String =
        PrivateNetworkPolicy.normalizeBaseUrl(serverUrl).lowercase()

    fun get(serverUrl: String): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return ServerCapabilities()
        return cacheByServer[key] ?: ServerCapabilities(serverUrl = key)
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
            _activeCapabilities.value = caps
            _serverMapAvailable.value = caps.mapAvailable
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
            _activeCapabilities.value = ServerCapabilities()
            _serverMapAvailable.value = false
            return
        }
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return
        cacheByServer.remove(key)
        if (activeServerKey == key) {
            val fresh = ServerCapabilities(serverUrl = key)
            _activeCapabilities.value = fresh
            _serverMapAvailable.value = false
        }
    }

    fun updateFromHealth(serverUrl: String, health: GatewayHealthData): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return ServerCapabilities()
        val f = health.features
        val explicitV1Pure = !health.isV2 &&
            health.apiVersion.startsWith("1.") &&
            !f.lifeSignals &&
            !f.moment &&
            !f.qrPairing &&
            !f.qrRedeem
        return updateServer(key) { cur ->
            cur.copy(
                mapAvailable = if (f.mapProxy) true else cur.mapAvailable,
                lifeSignalsSupported = when {
                    f.lifeSignals -> true
                    explicitV1Pure -> false
                    else -> cur.lifeSignalsSupported
                },
                travelEventsSupported = when {
                    f.travel || f.lifeSignals -> true
                    explicitV1Pure -> false
                    else -> cur.travelEventsSupported
                },
                travelPlanSupported = when {
                    f.travel || f.lifeSignals -> true
                    explicitV1Pure -> false
                    else -> cur.travelPlanSupported
                },
                momentSupported = when {
                    f.moment -> true
                    explicitV1Pure -> false
                    else -> cur.momentSupported
                },
                qrPairingSupported = when {
                    f.qrPairing || f.qrRedeem -> true
                    explicitV1Pure -> false
                    else -> cur.qrPairingSupported
                },
                presenceSupported = when {
                    f.presence -> true
                    explicitV1Pure -> false
                    else -> cur.presenceSupported
                },
            )
        }
    }

    fun updateFromStatus(serverUrl: String, status: GatewayStatusData): ServerCapabilities {
        val key = normalizeServerKey(serverUrl)
        if (key.isBlank()) return ServerCapabilities()
        val caps = status.capabilities
        val mapAvail = status.map.available || caps.map
        val qrDeclared = caps.qrPairing ?: caps.qrRedeem
        val isV1Pure = status.apiVersion.startsWith("1.") &&
            !caps.presence &&
            !caps.moment &&
            caps.lifeSignals != true &&
            qrDeclared != true &&
            caps.travel != true
        return updateServer(key) { cur ->
            cur.copy(
                mapAvailable = mapAvail,
                lifeSignalsSupported = when {
                    caps.lifeSignals != null -> caps.lifeSignals
                    isV1Pure -> false
                    else -> cur.lifeSignalsSupported
                },
                travelEventsSupported = when {
                    caps.travel != null -> caps.travel
                    caps.lifeSignals == true -> true
                    isV1Pure -> false
                    else -> cur.travelEventsSupported
                },
                travelPlanSupported = when {
                    caps.travel != null -> caps.travel
                    caps.lifeSignals == true -> true
                    isV1Pure -> false
                    else -> cur.travelPlanSupported
                },
                momentSupported = when {
                    caps.moment -> true
                    isV1Pure -> false
                    else -> cur.momentSupported
                },
                qrPairingSupported = when {
                    qrDeclared != null -> qrDeclared
                    caps.refreshToken -> true
                    isV1Pure -> false
                    else -> cur.qrPairingSupported
                },
                presenceSupported = when {
                    caps.presence -> true
                    isV1Pure -> false
                    else -> cur.presenceSupported
                },
                statusProbed = true,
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
            _activeCapabilities.value = updated
            _serverMapAvailable.value = updated.mapAvailable
        }
        return updated
    }
}
