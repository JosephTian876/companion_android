package com.companion.space.core.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

enum class NetworkTransportKind {
    NONE,
    WIFI,
    CELLULAR,
    VPN_TAILSCALE,
    ETHERNET,
    OTHER,
}

data class NetworkTransitionEvent(
    val isOnline: Boolean,
    val transport: NetworkTransportKind,
    val hasVpn: Boolean,
    val timestampMs: Long = System.currentTimeMillis(),
    val vpnAttached: Boolean = false,
    val vpnDetached: Boolean = false,
)

/**
 * Monitors Wi-Fi <-> 5G <-> Tailscale VPN transitions via both:
 * 1. Default network callback ([ConnectivityManager.registerDefaultNetworkCallback]), and
 * 2. Dedicated VPN [NetworkRequest] callback (`TRANSPORT_VPN` without `NET_CAPABILITY_NOT_VPN`)
 *    so split-tunnel Tailscale attaches/detaches emit immediate zero-delay `vpnAttached` /
 *    `vpnDetached` transitions even when the underlying Wi-Fi/5G default route doesn't change!
 */
@Singleton
class NetworkReconnectMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _currentTransport = MutableStateFlow(NetworkTransportKind.OTHER)
    val currentTransport: StateFlow<NetworkTransportKind> = _currentTransport.asStateFlow()

    private val _isVpnConnected = MutableStateFlow(false)
    val isVpnConnected: StateFlow<Boolean> = _isVpnConnected.asStateFlow()

    private val _transitions = MutableSharedFlow<NetworkTransitionEvent>(extraBufferCapacity = 24)
    val transitions: SharedFlow<NetworkTransitionEvent> = _transitions.asSharedFlow()

    private val registered = AtomicBoolean(false)
    private val vpnRegistered = AtomicBoolean(false)
    private val activeVpnNetworks = ConcurrentHashMap.newKeySet<Network>()
    private val monitorOwners = ConcurrentHashMap.newKeySet<String>()
    private val lifecycleLock = Any()

    private data class Route(
        val network: Network?,
        val transport: NetworkTransportKind,
        val online: Boolean,
        val vpn: Boolean,
    )

    private var published: Route? = null
    private var defaultNetwork: Network? = null
    private var defaultCapabilities: NetworkCapabilities? = null

    internal val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(lifecycleLock) {
                if (!registered.get()) return
                if (network != defaultNetwork) {
                    defaultNetwork = network
                    defaultCapabilities = null
                }
                // Android 8+ follows availability with this network's capabilities.
            }
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            synchronized(lifecycleLock) {
                if (!registered.get() || network != defaultNetwork) return
                defaultCapabilities = capabilities
                publishRoute()
            }
        }

        override fun onLost(network: Network) {
            synchronized(lifecycleLock) {
                if (!registered.get() || network != defaultNetwork) return
                defaultNetwork = null
                defaultCapabilities = null
                publishRoute()
            }
        }
    }

    internal val vpnNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(lifecycleLock) {
                if (vpnRegistered.get() && activeVpnNetworks.add(network)) publishRoute()
            }
        }

        override fun onLost(network: Network) {
            synchronized(lifecycleLock) {
                if (vpnRegistered.get() && activeVpnNetworks.remove(network)) publishRoute()
            }
        }
    }

    /**
     * Reference-counted owner subscription so UI teardown (`MainActivity.onStop` /
     * `CompanionRepositoryImpl.stopRealtimePush`) NEVER unregisters the shared OS default/VPN
     * network callbacks while background services (`TravelCompanionCoordinator`,
     * `LocationShareService`) still depend on them!
     */
    fun acquireMonitoring(owner: String) {
        val cleanOwner = owner.trim().ifBlank { DEFAULT_OWNER }
        synchronized(lifecycleLock) {
            monitorOwners.add(cleanOwner)
            registerCallbacksLocked()
        }
    }

    fun releaseMonitoring(owner: String) {
        val cleanOwner = owner.trim().ifBlank { DEFAULT_OWNER }
        synchronized(lifecycleLock) {
            monitorOwners.remove(cleanOwner)
            if (monitorOwners.isEmpty()) {
                unregisterCallbacksLocked()
            }
        }
    }

    fun startMonitoring() {
        acquireMonitoring(DEFAULT_OWNER)
    }

    fun stopMonitoring() {
        releaseMonitoring(DEFAULT_OWNER)
    }

    internal fun activeMonitorOwnerCount(): Int = synchronized(lifecycleLock) { monitorOwners.size }

    internal fun isDefaultCallbackRegistered(): Boolean = registered.get()

    private fun registerCallbacksLocked() {
        val cm = connectivityManager ?: return
        if (registered.compareAndSet(false, true)) {
            inspectInitialVpnState(cm)
            updateFromCurrentNetwork()
            runCatching { cm.registerDefaultNetworkCallback(networkCallback) }
                .onFailure { registered.set(false) }
        }
        if (vpnRegistered.compareAndSet(false, true)) {
            val vpnRequest = buildVpnNetworkRequest()
            runCatching { cm.registerNetworkCallback(vpnRequest, vpnNetworkCallback) }
                .onFailure { vpnRegistered.set(false) }
        }
    }

    private fun unregisterCallbacksLocked() {
        val cm = connectivityManager ?: return
        if (registered.compareAndSet(true, false)) {
            runCatching { cm.unregisterNetworkCallback(networkCallback) }
        }
        if (vpnRegistered.compareAndSet(true, false)) {
            runCatching { cm.unregisterNetworkCallback(vpnNetworkCallback) }
        }
        activeVpnNetworks.clear()
        defaultNetwork = null
        defaultCapabilities = null
        published = null
    }

    fun currentTransportLabel(): String = when {
        _isVpnConnected.value || _currentTransport.value == NetworkTransportKind.VPN_TAILSCALE -> "Tailscale / VPN 私网"
        _currentTransport.value == NetworkTransportKind.WIFI -> "Wi-Fi 局域网"
        _currentTransport.value == NetworkTransportKind.CELLULAR -> "移动网络 (5G/4G)"
        _currentTransport.value == NetworkTransportKind.ETHERNET -> "有线网络"
        _currentTransport.value == NetworkTransportKind.NONE -> "无网络连接"
        else -> "已联网"
    }

    internal fun isVpnCallbackRegistered(): Boolean = vpnRegistered.get()

    internal fun handleVpnTransition(attached: Boolean, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lifecycleLock) { publishRoute(attached, nowMs) }
    }

    internal fun emitTransitionForTest(event: NetworkTransitionEvent) {
        _isOnline.value = event.isOnline
        _currentTransport.value = event.transport
        _isVpnConnected.value = event.hasVpn
        _transitions.tryEmit(event)
    }

    @Suppress("DEPRECATION")
    private fun inspectInitialVpnState(cm: ConnectivityManager) {
        runCatching {
            val active = cm.activeNetwork
            val activeHasVpn = active?.let { cm.getNetworkCapabilities(it) }
                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            val allNetworks = cm.allNetworks.orEmpty()
            var anyVpn = activeHasVpn
            allNetworks.forEach { net ->
                val caps = cm.getNetworkCapabilities(net)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
                    activeVpnNetworks.add(net)
                    anyVpn = true
                }
            }
            _isVpnConnected.value = anyVpn
        }
    }

    private fun updateFromCurrentNetwork() {
        val cm = connectivityManager ?: return
        defaultNetwork = runCatching { cm.activeNetwork }.getOrNull()
        defaultCapabilities = runCatching { cm.getNetworkCapabilities(defaultNetwork) }.getOrNull()
        publishRoute()
    }

    /** Both callbacks converge on the effective route, not signal or validation changes. */
    private fun publishRoute(
        vpnOverride: Boolean? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val defaultVpn = defaultCapabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val vpn = vpnOverride ?: (defaultVpn || activeVpnNetworks.isNotEmpty())
        val routeNetwork = if (vpn && !defaultVpn) activeVpnNetworks.firstOrNull() else defaultNetwork
        val (online, transport) = classifyCapabilities(defaultCapabilities, forceVpn = vpn)
        val route = Route(routeNetwork, transport, online, vpn)
        if (published == route) return
        published = route
        val previousVpn = _isVpnConnected.value
        _isOnline.value = online
        _currentTransport.value = transport
        _isVpnConnected.value = vpn
        _transitions.tryEmit(
            NetworkTransitionEvent(
                isOnline = online,
                transport = transport,
                hasVpn = vpn,
                timestampMs = nowMs,
                vpnAttached = vpn && !previousVpn,
                vpnDetached = !vpn && previousVpn,
            ),
        )
    }

    private fun classifyCapabilities(
        capabilities: NetworkCapabilities?,
        forceVpn: Boolean,
    ): Pair<Boolean, NetworkTransportKind> {
        if (capabilities == null) {
            return if (forceVpn) {
                true to NetworkTransportKind.VPN_TAILSCALE
            } else {
                false to NetworkTransportKind.NONE
            }
        }
        val hasVpn = forceVpn || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) || hasVpn
        val transport = when {
            hasVpn -> NetworkTransportKind.VPN_TAILSCALE
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransportKind.WIFI
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransportKind.CELLULAR
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransportKind.ETHERNET
            hasInternet -> NetworkTransportKind.OTHER
            else -> NetworkTransportKind.NONE
        }
        val localLink = transport == NetworkTransportKind.WIFI || transport == NetworkTransportKind.ETHERNET
        return (hasInternet || localLink) to transport
    }

    companion object {
        const val DEFAULT_OWNER = "default"
        const val OWNER_TRAVEL_COORDINATOR = "travel_coordinator"
        const val OWNER_LOCATION_SERVICE = "location_share_service"
        const val OWNER_REALTIME_PUSH_UI = "companion_realtime_ui"

        fun buildVpnNetworkRequest(): NetworkRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
    }
}
