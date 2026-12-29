package com.companion.space.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.IndoorLayoutUpdatedEvent
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.MapMemoryAddedEvent
import com.companion.space.core.model.MapPhotoPinnedEvent
import com.companion.space.core.model.RoomCoBuildDeltaEvent
import com.companion.space.core.model.RoomProposalEvent
import com.companion.space.core.security.PrivateNetworkPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.round
import kotlin.random.Random

sealed interface CompanionPushEvent {
    data class Hello(val apiVersion: String, val serverTime: Double) : CompanionPushEvent
    data class PresenceUpdate(val presence: CompanionPresence) : CompanionPushEvent
    data class LocationEnriched(val snapshot: LocationSnapshot) : CompanionPushEvent
    data class HandoffOfferReceived(val offer: HandoffOffer) : CompanionPushEvent
    data class RoomCoBuildDelta(val delta: RoomCoBuildDeltaEvent) : CompanionPushEvent
    data class RoomProposalCreated(val proposal: RoomProposalEvent) : CompanionPushEvent
    data class RoomProposalDecided(val decision: RoomProposalEvent) : CompanionPushEvent
    data class IndoorLayoutUpdated(val update: IndoorLayoutUpdatedEvent) : CompanionPushEvent
    data class PhotoPinned(val pin: MapPhotoPinnedEvent) : CompanionPushEvent
    data class MemoryAdded(val memory: MapMemoryAddedEvent) : CompanionPushEvent
    data class MapChanged(
        val eventId: String, val revision: Long?, val scope: String, val roleId: String, val worldId: String, val kind: String,
    ) : CompanionPushEvent
    data class SceneUpdate(val rawPayloadJson: String) : CompanionPushEvent
    data class UiPrefsUpdated(val rawPayloadJson: String) : CompanionPushEvent
    data class GameCompanionEvent(
        val eventType: String,
        val gameId: String,
        val rawPayloadJson: String,
    ) : CompanionPushEvent
}

/**
 * Authenticated `/events/ws` realtime push client.
 * - Pushes `presence_update`, `location_enriched`, `handoff_offer`, plus canonical map/room
 *   v2.8.0 co-building events (`room_cobuild_delta`, `room_proposal_created`,
 *   `room_proposal_decided`, `indoor_layout_updated`, `photo_pinned`, `memory_added`).
 * - Exponential backoff with ±25% random jitter to eliminate synchronized reconnect storms.
 * - Instant wake via [ConnectivityManager.NetworkCallback] when Wi-Fi/5G/VPN returns,
 *   immediately cancelling any active backoff timer and resetting retry count.
 * - Silently disables itself with ZERO retry storms when a v1 gateway responds with HTTP 404/405.
 */
@Singleton
class CompanionEventsSocket private constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val hostValidator: IoHostValidator,
    private val appContext: Context?,
    private val randomSource: () -> Double,
) {

    @Inject
    constructor(
        okHttpClient: OkHttpClient,
        json: Json,
        hostValidator: IoHostValidator,
        @ApplicationContext appContext: Context,
    ) : this(
        okHttpClient = okHttpClient,
        json = json,
        hostValidator = hostValidator,
        appContext = appContext,
        randomSource = { Random.nextDouble() },
    )

    constructor(
        okHttpClient: OkHttpClient,
        json: Json,
        hostValidator: IoHostValidator,
        randomSource: () -> Double = { Random.nextDouble() },
    ) : this(
        okHttpClient = okHttpClient,
        json = json,
        hostValidator = hostValidator,
        appContext = null,
        randomSource = randomSource,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val connectivityManager: ConnectivityManager? =
        appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _events = MutableSharedFlow<CompanionPushEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<CompanionPushEvent> = _events.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val running = AtomicBoolean(false)
    private val disabledForV1 = AtomicBoolean(false)
    @Volatile private var backoffJob: Job? = null
    private val networkCallbackRegistered = AtomicBoolean(false)
    private val retryCount = AtomicInteger(0)
    private val networkWakeCount = AtomicInteger(0)
    private val consecutiveAuthFailures = AtomicInteger(0)

    @Volatile
    private var lastScheduledDelayMs: Long = 0L

    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var reconnectJob: Job? = null
    @Volatile
    private var currentBaseUrl: String = ""
    @Volatile
    private var tokenProvider: (suspend () -> String?)? = null
    @Volatile
    private var unauthorizedRecoverProvider: (suspend (String) -> String?)? = null
    @Volatile
    private var sessionPairedProvider: (() -> Boolean)? = null
    @Volatile
    private var lastNetworkFingerprint: String? = null

    @Volatile
    private var lastServerClockSkewSeconds: Long? = null

    fun latestClockSkewSeconds(): Long? = lastServerClockSkewSeconds

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val caps = runCatching { connectivityManager?.getNetworkCapabilities(network) }.getOrNull()
            val fp = buildNetworkFingerprint(network.toString(), caps)
            if (lastNetworkFingerprint != fp) {
                lastNetworkFingerprint = fp
                onNetworkRestored()
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasRoute = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            if (!hasRoute) return
            // Ignore Wi-Fi RSSI / link-speed jitter on the SAME network handle & transport set!
            // Only wake & reset backoff when the underlying network handle or route transport changes.
            val fp = buildNetworkFingerprint(network.toString(), networkCapabilities)
            if (fp != lastNetworkFingerprint) {
                lastNetworkFingerprint = fp
                onNetworkRestored()
            }
        }

        override fun onLost(network: Network) {
            val lostId = network.toString()
            if (lastNetworkFingerprint?.startsWith("$lostId|") == true) {
                lastNetworkFingerprint = null
            }
        }
    }

    private fun buildNetworkFingerprint(networkId: String, caps: NetworkCapabilities?): String {
        if (caps == null) return "$networkId|unknown"
        var mask = 0
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) mask = mask or 1
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) mask = mask or 2
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) mask = mask or 4
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) mask = mask or 8
        val internet = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) 1 else 0
        val validated = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 1 else 0
        return "$networkId|$mask|$internet|$validated"
    }

    internal fun onCapabilitiesChangedForTest(
        networkId: String,
        hasRoute: Boolean,
        transportMask: Int,
        validated: Boolean = true,
    ): Boolean {
        if (!hasRoute) return false
        val fp = "$networkId|$transportMask|1|${if (validated) 1 else 0}"
        if (fp == lastNetworkFingerprint) return false
        lastNetworkFingerprint = fp
        return onNetworkRestored()
    }

    internal fun onNetworkLostForTest(networkId: String) {
        if (lastNetworkFingerprint?.startsWith("$networkId|") == true) {
            lastNetworkFingerprint = null
        }
    }

    fun currentBaseUrlSnapshot(): String = currentBaseUrl

    @Synchronized
    fun start(
        baseUrl: String,
        onUnauthorizedRecover: (suspend (String) -> String?)? = null,
        observeNetwork: Boolean = true,
        isSessionPaired: (() -> Boolean)? = null,
        sessionTokenProvider: suspend () -> String?,
    ) {
        val cleanBase = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
        if (cleanBase.isBlank()) return

        val baseUrlChanged = cleanBase != currentBaseUrl
        if (baseUrlChanged) {
            disabledForV1.set(false)
        }
        if (disabledForV1.get()) return

        currentBaseUrl = cleanBase
        tokenProvider = sessionTokenProvider
        unauthorizedRecoverProvider = onUnauthorizedRecover
        sessionPairedProvider = isSessionPaired
        consecutiveAuthFailures.set(0)
        if (observeNetwork) registerNetworkCallback() else unregisterNetworkCallback()

        if (running.compareAndSet(false, true)) {
            retryCount.set(0)
            connectAsync()
        } else if (baseUrlChanged) {
            // Gateway roamed to a different endpoint (e.g. LAN <-> Tailscale) -> drop stale socket immediately!
            triggerReconnectNow()
        } else if (activeSocket == null && reconnectJob?.isActive != true) {
            connectAsync()
        }
    }

    fun resetV1DisableFlag() {
        disabledForV1.set(false)
    }

    @Synchronized
    fun stop() {
        running.set(false)
        unregisterNetworkCallback()
        reconnectJob?.cancel()
        reconnectJob = null
        backoffJob = null
        tokenProvider = null
        unauthorizedRecoverProvider = null
        sessionPairedProvider = null
        currentBaseUrl = ""
        activeSocket?.close(1000, "client_stop")
        activeSocket = null
        _isConnected.value = false
    }

    @Synchronized
    fun triggerReconnectNow() {
        if (!running.get() || disabledForV1.get()) return
        reconnectJob?.cancel()
        activeSocket?.close(1001, "network_changed")
        activeSocket = null
        _isConnected.value = false
        retryCount.set(0)
        consecutiveAuthFailures.set(0)
        connectAsync()
    }

    /**
     * Invoked immediately by [ConnectivityManager.NetworkCallback] when Wi-Fi / 5G / VPN returns:
     * cancels any sleeping backoff timer immediately, resets retry attempt counter, and wakes
     * the WebSocket connection without waiting for the remainder of the backoff interval.
     */
    @Synchronized
    internal fun onNetworkRestored(): Boolean {
        if (!running.get() || disabledForV1.get()) return false
        if (_isConnected.value && !isWaitingForBackoff()) return false
        reconnectJob?.cancel()
        reconnectJob = null
        retryCount.set(0)
        consecutiveAuthFailures.set(0)
        networkWakeCount.incrementAndGet()
        connectAsync()
        return true
    }

    private fun registerNetworkCallback() {
        val cm = connectivityManager ?: return
        if (!networkCallbackRegistered.compareAndSet(false, true)) return
        runCatching { cm.registerDefaultNetworkCallback(networkCallback) }
            .onFailure { networkCallbackRegistered.set(false) }
    }

    private fun unregisterNetworkCallback() {
        val cm = connectivityManager ?: return
        if (!networkCallbackRegistered.compareAndSet(true, false)) return
        runCatching { cm.unregisterNetworkCallback(networkCallback) }
    }

    internal fun isWaitingForBackoff(): Boolean =
        backoffJob?.let { it === reconnectJob && it.isActive } == true
    internal fun isRunningForTest(): Boolean = running.get()
    internal fun currentRetryCount(): Int = retryCount.get()
    internal fun lastBackoffDelayMs(): Long = lastScheduledDelayMs
    internal fun wakeCount(): Int = networkWakeCount.get()
    internal fun isNetworkCallbackRegistered(): Boolean = networkCallbackRegistered.get()

    internal fun scheduleReconnectForTest() {
        scheduleReconnect()
    }

    @Synchronized
    private fun connectAsync(explicitTokenOverride: String? = null) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            if (!running.get() || disabledForV1.get()) return@launch
            val token = explicitTokenOverride?.takeIf { it.isNotBlank() }
                ?: runCatching { tokenProvider?.invoke() }.getOrNull()
            if (!isActive || !running.get()) return@launch
            if (token.isNullOrBlank()) {
                val stillPaired = runCatching { sessionPairedProvider?.invoke() == true }.getOrDefault(false)
                if (stillPaired && running.get() && !disabledForV1.get()) {
                    // Session token expired while offline/roaming: keep the socket loop alive with
                    // exponential backoff so network recovery can refresh the token and reconnect.
                    scheduleReconnect()
                } else {
                    stop()
                }
                return@launch
            }
            val wsUrl = toEventsWsUrl(currentBaseUrl)
            if (hostValidator.validateUrl(wsUrl).isFailure) {
                running.set(false)
                return@launch
            }

            val request = Request.Builder()
                .url(wsUrl)
                .header("Authorization", "Bearer $token")
                .header("X-Companion-Mobile-Token", token)
                .build()

            synchronized(this@CompanionEventsSocket) {
                if (coroutineContext[Job] !== reconnectJob || !isActive || !running.get()) return@launch
                activeSocket?.cancel()
                activeSocket = okHttpClient.newWebSocket(request, socketListener)
            }
        }
    }

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (activeSocket !== webSocket) return
            retryCount.set(0)
            consecutiveAuthFailures.set(0)
            _isConnected.value = true
            // Immediately request fresh live presence from gateway upon WS open so UI never stalls
            runCatching { webSocket.send("""{"type":"request_presence"}""") }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (activeSocket !== webSocket) return
            // OkHttp delivers messages serially for a connection. Preserve that order.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                if (activeSocket === webSocket) dispatchRawMessage(text)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            if (activeSocket !== webSocket) return
            _isConnected.value = false
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (activeSocket !== webSocket) return
            _isConnected.value = false
            activeSocket = null
            if (running.get() && !disabledForV1.get()) {
                scheduleReconnect()
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            // Stale socket guard: cancelling an obsolete socket during roaming/reconnect MUST NEVER
            // tear down _isConnected or overwrite the newly-created socket's reconnectJob!
            if (activeSocket !== webSocket) return
            _isConnected.value = false
            activeSocket = null

            val code = response?.code ?: 0
            // Silent disable on v1 servers returning 404/405/501 — zero retry storms.
            if (code in setOf(404, 405, 501)) {
                disabledForV1.set(true)
                running.set(false)
                return
            }
            // On HTTP 401/403 (e.g. AstrBot restarted and cleared in-memory sessions),
            // attempt one automatic silent repairSession() recovery before stopping!
            if (code == 401 || code == 403) {
                val recover = unauthorizedRecoverProvider
                if (recover != null && running.get() && consecutiveAuthFailures.incrementAndGet() <= 1) {
                    synchronized(this@CompanionEventsSocket) {
                        if (!running.get() || disabledForV1.get()) return
                        reconnectJob?.cancel()
                        reconnectJob = scope.launch {
                            val failedToken = webSocket.request().header("X-Companion-Mobile-Token").orEmpty()
                            val repairedToken = runCatching { recover(failedToken) }.getOrNull()
                            if (!isActive) return@launch
                            if (!repairedToken.isNullOrBlank() && running.get() && !disabledForV1.get()) {
                                connectAsync(explicitTokenOverride = repairedToken)
                            } else if (runCatching { sessionPairedProvider?.invoke() == true }.getOrDefault(false) &&
                                running.get() && !disabledForV1.get()
                            ) {
                                consecutiveAuthFailures.set(0)
                                scheduleReconnect()
                            } else {
                                running.set(false)
                            }
                        }
                    }
                    return
                }
                if (runCatching { sessionPairedProvider?.invoke() == true }.getOrDefault(false) &&
                    running.get() && !disabledForV1.get()
                ) {
                    scheduleReconnect()
                } else {
                    running.set(false)
                }
                return
            }

            if (running.get() && !disabledForV1.get()) {
                scheduleReconnect()
            }
        }
    }

    @Synchronized
    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        val attempt = retryCount.getAndIncrement().coerceAtMost(MAX_BACKOFF_EXPONENT)
        val delayMs = computeJitteredBackoffMs(attempt, randomSource())
        lastScheduledDelayMs = delayMs
        // A cancelled timer must never clear or wake the next timer.
        val timer = scope.launch(start = CoroutineStart.LAZY) {
            delay(delayMs)
            synchronized(this@CompanionEventsSocket) {
                if (coroutineContext[Job] === reconnectJob && isActive && running.get() && !disabledForV1.get()) {
                    consecutiveAuthFailures.set(0)
                    connectAsync()
                }
            }
        }
        backoffJob = timer
        reconnectJob = timer
        timer.start()
    }

    internal suspend fun dispatchRawMessage(rawText: String): CompanionPushEvent? {
        val event = parsePushEvent(rawText) ?: return null
        _events.emit(event)
        return event
    }

    internal fun parsePushEvent(rawText: String): CompanionPushEvent? {
        val root = runCatching { json.parseToJsonElement(rawText).jsonObject }.getOrNull() ?: return null
        val type = root["type"]?.jsonPrimitive?.contentOrNull
            ?: root["event"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val dataObj = (root["data"] as? JsonObject) ?: (root["payload"] as? JsonObject)

        val normalizedType = normalizeEventType(type)
        if (normalizedType.startsWith("ext.game_companion.")) {
            val payload = dataObj ?: root
            val gameId = (payload["game_id"] as? JsonPrimitive)?.contentOrNull
                ?: (payload["gameId"] as? JsonPrimitive)?.contentOrNull
                ?: (root["game_id"] as? JsonPrimitive)?.contentOrNull
                ?: ""
            return CompanionPushEvent.GameCompanionEvent(
                eventType = normalizedType,
                gameId = gameId.trim(),
                rawPayloadJson = payload.toString(),
            )
        }

        return when (normalizedType) {
            "map_changed" -> {
                val data = dataObj?.get("payload") as? JsonObject ?: dataObj ?: return null
                fun field(name: String) = (data[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val id = field("event_id").ifBlank { return null }
                CompanionPushEvent.MapChanged(
                    id, field("revision").toLongOrNull(), field("scope"),
                    field("role_id"), field("world_id"), field("kind"),
                )
            }
            "hello" -> {
                val apiVer = root["api_version"]?.jsonPrimitive?.contentOrNull ?: "2.0"
                val serverTime = root["server_time"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                if (serverTime > 1_500_000_000.0) {
                    val localSec = System.currentTimeMillis() / 1000L
                    lastServerClockSkewSeconds = localSec - serverTime.toLong()
                }
                CompanionPushEvent.Hello(apiVer, serverTime)
            }
            "scene_update" -> {
                val payload = dataObj ?: root
                CompanionPushEvent.SceneUpdate(payload.toString())
            }
            "ui_prefs_updated" -> {
                val payload = dataObj ?: root
                CompanionPushEvent.UiPrefsUpdated(payload.toString())
            }
            "presence_update" -> {
                val payload = dataObj ?: return null
                runCatching {
                    json.decodeFromJsonElement(CompanionPresence.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.PresenceUpdate(it) }
            }
            "location_enriched" -> {
                val payload = dataObj ?: return null
                runCatching {
                    json.decodeFromJsonElement(LocationSnapshot.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.LocationEnriched(it) }
            }
            "handoff_offer" -> {
                val payload = dataObj ?: return null
                runCatching {
                    json.decodeFromJsonElement(HandoffOffer.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.HandoffOfferReceived(it) }
            }
            "room_cobuild_delta" -> {
                val payload = canonicalizePayloadKeys(
                    dataObj ?: root,
                    mapOf(
                        "space_id" to listOf("spaceId"),
                        "place_id" to listOf("placeId"),
                        "room_id" to listOf("roomId"),
                        "room_name" to listOf("roomName"),
                        "layout_rev" to listOf("layoutRev"),
                        "diff_summary" to listOf("diffSummary"),
                        "highlight_item_ids" to listOf("highlightItemIds"),
                        "indoor_space" to listOf("indoorSpace"),
                    ),
                )
                runCatching {
                    json.decodeFromJsonElement(RoomCoBuildDeltaEvent.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.RoomCoBuildDelta(it) }
            }
            "room_proposal_created" -> {
                val merged = mergeWrappedObject(dataObj ?: root, "proposal")
                val payload = canonicalizePayloadKeys(
                    merged,
                    mapOf(
                        "proposal_id" to listOf("proposalId", "id"),
                        "space_id" to listOf("spaceId"),
                        "room_id" to listOf("roomId"),
                        "base_rev" to listOf("baseRev"),
                        "layout_rev" to listOf("layoutRev"),
                        "diff_summary" to listOf("diffSummary"),
                    ),
                )
                runCatching {
                    json.decodeFromJsonElement(RoomProposalEvent.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.RoomProposalCreated(it) }
            }
            "room_proposal_decided" -> {
                val merged = mergeWrappedObject(dataObj ?: root, "proposal")
                val payload = canonicalizePayloadKeys(
                    merged,
                    mapOf(
                        "proposal_id" to listOf("proposalId", "id"),
                        "space_id" to listOf("spaceId"),
                        "room_id" to listOf("roomId"),
                        "base_rev" to listOf("baseRev"),
                        "layout_rev" to listOf("layoutRev"),
                        "diff_summary" to listOf("diffSummary"),
                    ),
                )
                runCatching {
                    json.decodeFromJsonElement(RoomProposalEvent.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.RoomProposalDecided(it) }
            }
            "indoor_layout_updated" -> {
                val payload = canonicalizePayloadKeys(
                    dataObj ?: root,
                    mapOf(
                        "space_id" to listOf("spaceId"),
                        "layout_rev" to listOf("layoutRev"),
                        "restored_from_rev" to listOf("restoredFromRev"),
                        "indoor_space" to listOf("indoorSpace"),
                    ),
                )
                runCatching {
                    json.decodeFromJsonElement(IndoorLayoutUpdatedEvent.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.IndoorLayoutUpdated(it) }
            }
            "photo_pinned" -> {
                val merged = mergeWrappedObject(dataObj ?: root, "pin")
                val payload = canonicalizePayloadKeys(
                    merged,
                    mapOf(
                        "pin_id" to listOf("pinId", "id"),
                        "place_id" to listOf("placeId"),
                        "room_id" to listOf("roomId"),
                        "image_url" to listOf("imageUrl"),
                    ),
                )
                runCatching {
                    json.decodeFromJsonElement(MapPhotoPinnedEvent.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.PhotoPinned(it) }
            }
            "memory_added" -> {
                val merged = mergeWrappedObject(dataObj ?: root, "memory")
                val payload = canonicalizePayloadKeys(
                    merged,
                    mapOf(
                        "memory_id" to listOf("memoryId", "id"),
                        "place_id" to listOf("placeId"),
                        "room_id" to listOf("roomId"),
                    ),
                )
                runCatching {
                    json.decodeFromJsonElement(MapMemoryAddedEvent.serializer(), payload)
                }.getOrNull()?.let { CompanionPushEvent.MemoryAdded(it) }
            }
            else -> null
        }
    }

    private fun mergeWrappedObject(container: JsonObject, wrapperKey: String): JsonObject {
        val inner = container[wrapperKey] as? JsonObject ?: return container
        val merged = LinkedHashMap<String, JsonElement>(inner.size + container.size)
        for ((k, v) in inner) {
            merged[k] = v
        }
        for ((k, v) in container) {
            if (k == wrapperKey) continue
            val isBlankPrim = v is JsonNull || (v is JsonPrimitive && v.isString && v.content.isBlank())
            if (!isBlankPrim || !merged.containsKey(k)) {
                merged[k] = v
            }
        }
        return JsonObject(merged)
    }

    private fun canonicalizePayloadKeys(
        source: JsonObject,
        aliasMap: Map<String, List<String>>,
    ): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(source.size)
        for ((k, v) in source) {
            out[k] = v
        }
        for ((canonical, aliases) in aliasMap) {
            val existing = out[canonical]
            val missing = existing == null || existing is JsonNull ||
                (existing is JsonPrimitive && existing.isString && existing.content.isBlank())
            if (missing) {
                for (alias in aliases) {
                    val candidate = out[alias]
                    if (candidate != null && candidate !is JsonNull) {
                        out[canonical] = candidate
                        break
                    }
                }
            }
            for (alias in aliases) {
                if (alias != canonical) out.remove(alias)
            }
        }
        return JsonObject(out)
    }

    private fun toEventsWsUrl(baseUrl: String): String {
        val wsBase = when {
            baseUrl.startsWith("https://", ignoreCase = true) -> "wss://" + baseUrl.substring(8)
            baseUrl.startsWith("http://", ignoreCase = true) -> "ws://" + baseUrl.substring(7)
            else -> baseUrl
        }.trimEnd('/')
        return "$wsBase/events/ws"
    }

    companion object {
        const val BASE_RECONNECT_DELAY_MS = 2_000L
        const val MAX_RECONNECT_DELAY_MS = 30_000L
        const val MAX_BACKOFF_EXPONENT = 5
        const val JITTER_RATIO = 0.25

        /**
         * Computes capped exponential reconnect delay with ±25% random jitter:
         * `base = (2000ms << attempt).coerceAtMost(30000ms)`
         * `result ∈ [base * 0.75, base * 1.25]`
         */
        fun computeJitteredBackoffMs(
            attempt: Int,
            randomUnit: Double = Random.nextDouble(),
        ): Long {
            val clampedAttempt = attempt.coerceIn(0, MAX_BACKOFF_EXPONENT)
            val baseMs = (BASE_RECONNECT_DELAY_MS shl clampedAttempt).coerceAtMost(MAX_RECONNECT_DELAY_MS)
            val unit = randomUnit.coerceIn(0.0, 1.0)
            val jitterFactor = 1.0 + (unit * 2.0 - 1.0) * JITTER_RATIO
            return round(baseMs * jitterFactor).toLong().coerceAtLeast(500L)
        }

        /**
         * Strips CEP extension namespace prefixes (such as `ext.map.`) so both direct and
         * CEP-routed `map_companion` WebSocket events normalize to canonical event names.
         */
        fun normalizeEventType(rawType: String): String {
            val clean = rawType.trim().lowercase()
            return if (clean.startsWith("ext.map.")) {
                clean.removePrefix("ext.map.")
            } else {
                clean
            }
        }

        val CANONICAL_MAP_EVENT_TYPES: Set<String> = setOf(
            "map_changed",
            "presence_update",
            "scene_update",
            "ui_prefs_updated",
            "room_cobuild_delta",
            "room_proposal_created",
            "room_proposal_decided",
            "indoor_layout_updated",
            "photo_pinned",
            "memory_added",
        )
    }
}
