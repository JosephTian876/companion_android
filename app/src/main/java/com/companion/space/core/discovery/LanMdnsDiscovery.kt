package com.companion.space.core.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.RequiresApi
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.security.PrivateNetworkPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Discovers LAN Companion gateways via Android `NsdManager` (`_companion._tcp.` & `_http._tcp.`).
 * Filters discovered hosts through [PrivateNetworkPolicy] so only private LAN addresses appear.
 */
@Singleton
class LanMdnsDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun discoverGateways(): Flow<List<DiscoveredGateway>> = callbackFlow {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }

        val executor = Executors.newSingleThreadExecutor()
        val discovered = ConcurrentHashMap<String, DiscoveredGateway>()
        val activeDiscoveryListeners = CopyOnWriteArrayList<NsdManager.DiscoveryListener>()
        val activeInfoCallbacks = ConcurrentHashMap<String, Any>()
        val currentServices = ConcurrentHashMap<String, NsdServiceInfo>()
        fun keyOf(info: NsdServiceInfo): String {
            val network = if (Build.VERSION.SDK_INT >= 33) info.network else null
            return listOf(info.serviceType, info.serviceName, network).joinToString("|")
        }
        fun forget(info: NsdServiceInfo) {
            val key = keyOf(info)
            if (!currentServices.remove(key, info)) return
            if (Build.VERSION.SDK_INT >= 34) activeInfoCallbacks.remove(key)?.let {
                Api34NsdHelper.unregisterCallback(nsdManager, it)
            }
            discovered.remove(key)
        }
        val legacyResolveQueue = ArrayDeque<NsdServiceInfo>()
        val legacyResolveLock = Any()
        val legacyResolving = AtomicBoolean(false)
        val closed = AtomicBoolean(false)

        // Acquire Wi-Fi MulticastLock while actively discovering mDNS gateways (many domestic ROMs
        // drop mDNS multicast packets in idle power states unless held). Always released in awaitClose!
        val multicastLock = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.createMulticastLock("companion_space_mdns_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        fun emitSnapshot() {
            val sorted = discovered.values.sortedWith(
                compareByDescending<DiscoveredGateway> {
                    it.serviceName.contains("companion", ignoreCase = true) ||
                        it.serviceName.contains("astrbot", ignoreCase = true) ||
                        it.port == 6322
                }.thenBy { it.serviceName }
            )
            trySend(sorted)
        }

        fun recordResolved(info: NsdServiceInfo, hostAddress: String?, port: Int) {
            val key = keyOf(info)
            if (closed.get() || currentServices[key] !== info) return
            val host = hostAddress?.trim()?.removePrefix("/").orEmpty()
            if (host.isBlank() || port !in 1..65535 || !PrivateNetworkPolicy.isPrivateCleartextHost(host)) {
                discovered.remove(key)
            } else {
                discovered[key] = DiscoveredGateway(
                    serviceName = info.serviceName.orEmpty().ifBlank { "局域网网关" },
                    host = host,
                    port = port,
                )
            }
            emitSnapshot()
        }

        fun drainNextLegacyResolve() {
            if (closed.get()) return
            val nextInfo = synchronized(legacyResolveLock) {
                if (!legacyResolving.compareAndSet(false, true)) return
                val head = legacyResolveQueue.removeFirstOrNull()
                if (head == null) {
                    legacyResolving.set(false)
                    return
                }
                head
            }
            @Suppress("DEPRECATION")
            val started = runCatching {
                nsdManager.resolveService(
                    nextInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            legacyResolving.set(false)
                            drainNextLegacyResolve()
                        }

                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            val hostAddr = serviceInfo.host?.hostAddress
                            recordResolved(nextInfo, hostAddr, serviceInfo.port)
                            legacyResolving.set(false)
                            drainNextLegacyResolve()
                        }
                    },
                )
                true
            }.getOrDefault(false)
            if (!started) {
                legacyResolving.set(false)
                drainNextLegacyResolve()
            }
        }

        fun resolveService(info: NsdServiceInfo) {
            if (closed.get()) return
            val key = keyOf(info)
            currentServices[key]?.let { forget(it) }
            currentServices[key] = info
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val cb = Api34NsdHelper.registerCallback(nsdManager, info, executor) { _, host, port ->
                    recordResolved(info, host, port)
                }
                if (cb != null) {
                    if (closed.get() || currentServices[key] !== info) Api34NsdHelper.unregisterCallback(nsdManager, cb)
                    else activeInfoCallbacks[key] = cb
                }
            } else {
                // On Android < 14, concurrent resolveService() fails with FAILURE_ALREADY_ACTIVE.
                // Serialize resolutions cleanly through a bounded FIFO queue.
                synchronized(legacyResolveLock) {
                    if (legacyResolveQueue.size < 32) {
                        legacyResolveQueue.addLast(info)
                    }
                }
                drainNextLegacyResolve()
            }
        }

        fun startDiscoveryFor(serviceType: String) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                    runCatching { nsdManager.stopServiceDiscovery(this) }
                }

                override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
                override fun onDiscoveryStarted(regType: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val name = serviceInfo.serviceName.orEmpty()
                    val isCompanionType = serviceType == SERVICE_TYPE_COMPANION
                    val looksRelevant = isCompanionType ||
                        name.contains("companion", ignoreCase = true) ||
                        name.contains("astrbot", ignoreCase = true) ||
                        name.contains("reality", ignoreCase = true)
                    if (looksRelevant) {
                        resolveService(serviceInfo)
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    currentServices[keyOf(serviceInfo)]?.let { forget(it) }
                    emitSnapshot()
                }
            }
            activeDiscoveryListeners.add(listener)
            runCatching {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            }
        }

        trySend(emptyList())
        startDiscoveryFor(SERVICE_TYPE_COMPANION)
        startDiscoveryFor(SERVICE_TYPE_HTTP)

        awaitClose {
            closed.set(true)
            synchronized(legacyResolveLock) { legacyResolveQueue.clear() }
            activeDiscoveryListeners.forEach { listener ->
                runCatching { nsdManager.stopServiceDiscovery(listener) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                activeInfoCallbacks.values.forEach { cb ->
                    Api34NsdHelper.unregisterCallback(nsdManager, cb)
                }
            }
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            }
            executor.shutdownNow()
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private object Api34NsdHelper {
        fun registerCallback(
            nsdManager: NsdManager,
            info: NsdServiceInfo,
            executor: java.util.concurrent.Executor,
            onResolved: (serviceName: String, host: String?, port: Int) -> Unit,
        ): Any? {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit

                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                    val addresses = serviceInfo.hostAddresses
                    val best = addresses.firstOrNull { it is Inet4Address && PrivateNetworkPolicy.isPrivateIpAddress(it) }
                        ?: addresses.firstOrNull { PrivateNetworkPolicy.isPrivateIpAddress(it) }
                    onResolved(serviceInfo.serviceName, best?.hostAddress, serviceInfo.port)
                }

                override fun onServiceLost() = onResolved(info.serviceName, null, 0)
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            return runCatching {
                nsdManager.registerServiceInfoCallback(info, executor, cb)
                cb
            }.getOrNull()
        }

        fun unregisterCallback(nsdManager: NsdManager, callback: Any) {
            val typed = callback as? NsdManager.ServiceInfoCallback ?: return
            runCatching { nsdManager.unregisterServiceInfoCallback(typed) }
        }
    }

    companion object {
        const val SERVICE_TYPE_COMPANION = "_companion._tcp."
        const val SERVICE_TYPE_HTTP = "_http._tcp."
    }
}
