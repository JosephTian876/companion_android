package com.companion.space.core.network

import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DeviceActivityRequest
import com.companion.space.core.model.DeviceActivitySnapshot
import com.companion.space.core.model.DeviceStatusRequest
import com.companion.space.core.model.DeviceStatusSnapshot
import com.companion.space.core.model.GameRoomCreateRequest
import com.companion.space.core.model.GatewayHealthData
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.GeoPoint
import com.companion.space.core.model.HealthSnapshotUploadReceipt
import com.companion.space.core.model.HealthSnapshotUploadRequest
import com.companion.space.core.model.IndoorDoorwaySpec
import com.companion.space.core.model.IndoorFloorLayout
import com.companion.space.core.model.IndoorFurnitureItem
import com.companion.space.core.model.IndoorLightingSpec
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.IndoorSpaceLayout
import com.companion.space.core.model.IndoorVoxelLayer
import com.companion.space.core.model.IndoorWindowSpec
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalPushResponse
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.SceneAction
import com.companion.space.core.model.SceneReply
import com.companion.space.core.model.VirtualWorldNode
import com.companion.space.core.model.VirtualWorldRoute
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.model.PairRequest
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.QrRedeemRequest
import com.companion.space.core.model.RefreshTokenRequest
import com.companion.space.core.model.RoomCreateRequest
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.RoomInviteRequest
import com.companion.space.core.model.RoomInviteResult
import com.companion.space.core.model.RoomJoinRequest
import com.companion.space.core.model.RoomPrepareResult
import com.companion.space.core.model.ScreenHeartbeatRequest
import com.companion.space.core.model.TelemetryUploadRequest
import com.companion.space.core.model.TravelEventResponse
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TripPlan
import com.companion.space.core.model.TripPlanRecord
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.CrossOriginAuthHeaderStripInterceptor
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.TrustedAuthOriginTag
import com.companion.space.ui.components.SafeWebViewOriginGuard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.round

@Serializable
data class PersonaInfo(
    val roleName: String = "伙伴",
    val source: String = "",
)

/**
 * Singleton OkHttp3 + Kotlinx Serialization client implementing ALL v1 + v2 Reality Mobile Gateway
 * routes with deterministic v1 graceful fallbacks.
 */
@Singleton
class GatewayApiClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val ioDispatcher: CoroutineDispatcher,
    private val capabilityCache: ServerCapabilityCache? = null,
) {

    @Inject
    constructor(
        okHttpClient: OkHttpClient,
        json: Json,
        capabilityCache: ServerCapabilityCache,
    ) : this(okHttpClient, json, Dispatchers.IO, capabilityCache)

    constructor(
        okHttpClient: OkHttpClient,
        json: Json,
    ) : this(okHttpClient, json, Dispatchers.IO, null)

    private val safeHttpClient: OkHttpClient =
        CrossOriginAuthHeaderStripInterceptor.ensureInstalled(okHttpClient)

    /**
     * Dedicated 90-second read-timeout OkHttp client sharing connection pool & dispatcher
     * with the singleton client for long-running cold-start, upload, & LLM endpoints
     * (`/room/create`, `/game/room/create`, `/room/invite`, `/room/join`, `/map/api/scene/chat`,
     * `/api/novels/import`).
     */
    internal val longRequestClient: OkHttpClient by lazy {
        safeHttpClient.newBuilder()
            .readTimeout(LONG_REQUEST_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    /** Backwards-compatible alias for [longRequestClient]. */
    internal val roomCreationClient: OkHttpClient
        get() = longRequestClient

    internal val fastProbeClient: OkHttpClient by lazy {
        safeHttpClient.newBuilder()
            .connectTimeout(2500L, TimeUnit.MILLISECONDS)
            .readTimeout(3000L, TimeUnit.MILLISECONDS)
            .build()
    }

    private data class CachedMobileBundle(
        val etag: String,
        val topologyVersion: String,
        val scene: MapSceneState,
        val cachedAtMs: Long,
        val hasBootstrap: Boolean,
    )

    private val mapGeneration = java.util.concurrent.atomic.AtomicLong()
    private val loadingScenes = ConcurrentHashMap<Triple<Long, String, Boolean>, kotlinx.coroutines.CompletableDeferred<GatewayResult<MapSceneState>>>()
    private val mobileBundleCache = ConcurrentHashMap<String, CachedMobileBundle>()
    private val legacyBootstrapCache = ConcurrentHashMap<String, Pair<Long, MapSceneState>>()
    private val mobileBundleUnsupportedHosts = ConcurrentHashMap.newKeySet<String>()

    fun clearMapBundleCache(baseUrl: String? = null) {
        mapGeneration.incrementAndGet()
        if (baseUrl.isNullOrBlank()) {
            mobileBundleCache.clear()
            legacyBootstrapCache.clear()
            mobileBundleUnsupportedHosts.clear()
        } else {
            val clean = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
            mobileBundleCache.remove(clean)
            mobileBundleCache.remove("$clean#lite")
            legacyBootstrapCache.remove(clean)
            mobileBundleUnsupportedHosts.remove(clean)
        }
    }

    /**
     * Marks cached world/room topology stale without dropping the last-known [MapSceneState],
     * forcing the next `/map/api/mobile-bundle` request to fetch `?include_bootstrap=1`.
     */
    fun invalidateMapTopologyCache(baseUrl: String? = null) {
        mapGeneration.incrementAndGet()
        if (baseUrl.isNullOrBlank()) {
            mobileBundleCache.keys.toList().forEach { key ->
                mobileBundleCache.computeIfPresent(key) { _, cur ->
                    cur.copy(etag = "", hasBootstrap = false)
                }
            }
            legacyBootstrapCache.clear()
        } else {
            val clean = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
            listOf(clean, "$clean#lite").forEach { key ->
                mobileBundleCache.computeIfPresent(key) { _, cur ->
                    cur.copy(etag = "", hasBootstrap = false)
                }
            }
            legacyBootstrapCache.remove(clean)
        }
    }

    // region Health & Auth

    suspend fun fetchHealth(
        baseUrl: String,
        fastProbe: Boolean = false,
        updateCache: Boolean = true,
    ): GatewayResult<GatewayHealthData> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/health",
            method = "GET",
            authToken = null,
            bodyJson = null,
            clientOverride = if (fastProbe) fastProbeClient else safeHttpClient,
        )
        val decoded = raw.decodeEnvelopeData(GatewayHealthData.serializer())
        if (updateCache && decoded is GatewayResult.Success) {
            capabilityCache?.updateFromHealth(baseUrl, decoded.data)
        }
        return decoded
    }

    suspend fun pair(
        baseUrl: String,
        pairingToken: String,
        request: PairRequest,
        preferAuthAlias: Boolean = false,
    ): GatewayResult<AuthSessionData> {
        val body = json.encodeToString(request)
        if (preferAuthAlias) {
            val v2Attempt = executeJson(
                baseUrl = baseUrl,
                path = "/auth/pair",
                method = "POST",
                authToken = pairingToken,
                bodyJson = body,
            )
            if (v2Attempt is RawResponse.Http && v2Attempt.code !in setOf(404, 405)) {
                return v2Attempt.decodeSession()
            }
            if (v2Attempt is RawResponse.Failure) {
                return v2Attempt.toError()
            }
        }
        val primary = executeJson(
            baseUrl = baseUrl,
            path = "/pair",
            method = "POST",
            authToken = pairingToken,
            bodyJson = body,
        )
        return primary.decodeSession()
    }

    suspend fun redeemQr(
        baseUrl: String,
        request: QrRedeemRequest,
    ): GatewayResult<AuthSessionData> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/qr-redeem",
            method = "POST",
            authToken = null,
            bodyJson = json.encodeToString(request),
        )
        if (raw is RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markQrPairingUnsupported(baseUrl)
        }
        val decoded = raw.decodeSession()
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markQrPairingSupported(baseUrl)
        }
        return decoded
    }

    suspend fun refreshSession(
        baseUrl: String,
        request: RefreshTokenRequest,
    ): GatewayResult<AuthSessionData> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/refresh",
            method = "POST",
            authToken = null,
            bodyJson = json.encodeToString(request),
        )
        return raw.decodeSession()
    }

    private fun RawResponse.decodeSession(): GatewayResult<AuthSessionData> {
        val decoded = decodeEnvelopeData(AuthSessionData.serializer())
        if (decoded is GatewayResult.Success && decoded.data.sessionToken.isBlank()) {
            return GatewayResult.Error("小屋未返回有效会话，请重新确认连接", errorCode = "missing_session")
        }
        return decoded
    }

    suspend fun listPairedDevices(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<List<PairedDeviceInfo>> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/devices",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    return GatewayResult.Error("当前小屋不支持查看配对设备", httpCode = raw.code, errorCode = "unsupported")
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return raw.toHttpError("设备列表响应格式异常")
                if (!raw.isEnvelopeOk(root)) {
                    return raw.toEnvelopeError(root)
                }
                val dataElem = root["data"]
                val listElem: JsonArray? = when (dataElem) {
                    is JsonArray -> dataElem
                    is JsonObject -> dataElem["devices"] as? JsonArray
                    else -> root["devices"] as? JsonArray
                }
                if (listElem == null) return raw.toHttpError("小屋未返回设备列表")
                val devices = listElem.map { elem ->
                    runCatching { json.decodeFromJsonElement(PairedDeviceInfo.serializer(), elem) }
                        .getOrNull()?.takeIf { it.deviceId.isNotBlank() }
                        ?: return raw.toHttpError("设备列表不完整，请重新查询")
                }
                GatewayResult.Success(devices)
            }
        }
    }

    suspend fun revokeDevice(
        baseUrl: String,
        sessionToken: String,
        deviceId: String,
    ): GatewayResult<Boolean> {
        val payload = buildJsonObject { put("device_id", deviceId) }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/revoke",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        return raw.decodeConfirmation { it.booleanField("revoked") == true }
    }

    suspend fun closeSession(
        baseUrl: String,
        sessionToken: String,
        revokeRefresh: Boolean = true,
    ): GatewayResult<Boolean> {
        val payload = buildJsonObject { put("revoke_refresh", revokeRefresh) }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/session/close",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        return raw.decodeConfirmation {
            it.booleanField("closed") == true && (!revokeRefresh || it.booleanField("refresh_revoked") == true)
        }
    }

    private fun RawResponse.decodeConfirmation(confirmed: (JsonObject) -> Boolean): GatewayResult<Boolean> {
        if (this is RawResponse.Failure) return toError()
        this as RawResponse.Http
        val root = parseJsonObjectOrError() ?: return toHttpError("小屋未确认，请核对设备状态")
        if (!isEnvelopeOk(root)) return toEnvelopeError(root)
        return if (confirmed(root["data"] as? JsonObject ?: root)) GatewayResult.Success(true)
        else GatewayResult.Error("小屋未确认，请核对设备状态", errorCode = "unconfirmed", uncertain = true)
    }

    // endregion

    // region Status, Persona & Presence

    suspend fun fetchStatus(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<GatewayStatusData> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/status",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        return raw.decodeEnvelopeData(GatewayStatusData.serializer())
    }

    suspend fun fetchPersona(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<PersonaInfo> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/persona",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                val root = raw.parseJsonObjectOrError()
                    ?: return raw.toHttpError("角色资料响应格式异常")
                if (!raw.isEnvelopeOk(root)) {
                    return raw.toEnvelopeError(root)
                }
                val dataObj = root["data"] as? JsonObject
                val name = firstNonBlank(
                    root.stringField("bot_name"),
                    root.stringField("role_name"),
                    dataObj?.stringField("bot_name"),
                    dataObj?.stringField("role_name"),
                ) ?: "伙伴"
                val source = firstNonBlank(
                    root.stringField("source"),
                    dataObj?.stringField("source"),
                ).orEmpty()
                GatewayResult.Success(PersonaInfo(roleName = name, source = source))
            }
        }
    }

    suspend fun updatePersona(
        baseUrl: String,
        sessionToken: String,
        alias: String,
    ): GatewayResult<String> {
        val cleanAlias = alias.trim()
        val payload = buildJsonObject {
            put("bot_name", cleanAlias)
            if (cleanAlias.isEmpty()) put("reset_alias", true)
        }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/persona",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                val root = raw.parseJsonObjectOrError()
                    ?: return raw.toHttpError("更新称呼响应格式异常")
                if (!raw.isEnvelopeOk(root)) {
                    return raw.toEnvelopeError(root)
                }
                val dataObj = root["data"] as? JsonObject
                val saved = firstNonBlank(
                    root.stringField("bot_name"),
                    root.stringField("role_name"),
                    dataObj?.stringField("bot_name"),
                    dataObj?.stringField("role_name"),
                    cleanAlias,
                ) ?: cleanAlias
                GatewayResult.Success(saved)
            }
        }
    }

    /**
     * Fetches rich v2 `GET /companion/presence`.
     * Automatically synthesizes a graceful fallback from v1 `GET /persona` + `GET /status`
     * when the gateway responds with HTTP 404/405 (and caches per server URL to prevent repeat 404s).
     */
    suspend fun fetchCompanionPresence(
        baseUrl: String,
        sessionToken: String,
        cachedStatus: GatewayStatusData? = null,
    ): GatewayResult<CompanionPresence> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).presenceSupported) {
            return synthesizeV1Presence(baseUrl, sessionToken, cachedStatus)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/companion/presence",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        if (raw is RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markPresenceUnsupported(baseUrl)
            return synthesizeV1Presence(baseUrl, sessionToken, cachedStatus)
        }
        val decoded = raw.decodeEnvelopeData(CompanionPresence.serializer())
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markPresenceSupported(baseUrl)
        }
        return decoded
    }

    private suspend fun synthesizeV1Presence(
        baseUrl: String,
        sessionToken: String,
        cachedStatus: GatewayStatusData? = null,
    ): GatewayResult<CompanionPresence> {
        val personaRes = fetchPersona(baseUrl, sessionToken)
        val statusRes = if (cachedStatus != null) {
            GatewayResult.Success(cachedStatus)
        } else {
            fetchStatus(baseUrl, sessionToken)
        }
        if (personaRes is GatewayResult.Error && statusRes is GatewayResult.Error) {
            return statusRes
        }
        val roleName = (personaRes as? GatewayResult.Success)?.data?.roleName?.takeIf { it.isNotBlank() }
            ?: "伙伴"
        val status = (statusRes as? GatewayResult.Success)?.data
        val userCity = status?.location?.resolvedAmap?.city
            ?.takeIf { it.isNotBlank() }
            ?: status?.location?.resolvedAmap?.district.orEmpty()
        return GatewayResult.Success(
            CompanionPresence(
                roleName = roleName,
                avatarUrl = "",
                mood = "calm_warm",
                moodLabel = "安静陪伴中",
                moodEmoji = "🌿",
                localCity = "",
                timezone = "",
                localTimeDisplay = "",
                room = "",
                activity = "在线等待你的消息",
                shortQuote = "今天也要好好照顾自己。",
                userCity = userCity,
                mapAvailable = status?.map?.available == true || status?.capabilities?.map == true,
                updatedAt = System.currentTimeMillis() / 1000.0,
                source = "v1_synthesized",
            )
        )
    }

    // endregion

    // region Location, Device Status, Activity & Telemetry

    suspend fun uploadLocation(
        baseUrl: String,
        sessionToken: String,
        request: LocationUploadRequest,
    ): GatewayResult<LocationSnapshot> {
        // Strictly preserve 6-decimal precision (1e-6 deg ~= 0.11m), NEVER truncate to 3 decimals!
        val normalizedRequest = request.copy(
            latitude = roundToSixDecimals(request.latitude),
            longitude = roundToSixDecimals(request.longitude),
        )
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/location",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(normalizedRequest),
        )
        val result = raw.decodeEnvelopeData(LocationSnapshot.serializer())
        if (result !is GatewayResult.Success) return result
        val receipt = result.data
        if (receipt.accepted == false || !receipt.available) {
            return GatewayResult.Error("小屋未采纳本次定位", httpCode = 409, errorCode = "location_not_accepted")
        }
        if (request.requestId.isNotEmpty() && (
                receipt.requestId != request.requestId || receipt.accepted != true ||
                    kotlin.math.abs(receipt.capturedAt - request.capturedAt) >= 0.0005 || receipt.receivedAt <= 0
            )
        ) {
            return GatewayResult.Error("本次定位尚未确认", errorCode = "location_uncertain", uncertain = true)
        }
        return result
    }

    suspend fun sendLocationHeartbeat(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<LocationSnapshot> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/location/heartbeat",
            method = "POST",
            authToken = sessionToken,
            bodyJson = "{}",
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                val root = raw.parseJsonObjectOrError()
                val codeField = root?.stringField("code").orEmpty()
                val dataObj = root?.get("data") as? JsonObject
                val reacquireFlag = root?.booleanField("reacquire_location") == true ||
                    dataObj?.booleanField("reacquire_location") == true ||
                    codeField == "mobile_location_reacquire_required"
                if (reacquireFlag && raw.code !in setOf(401, 403)) {
                    return GatewayResult.Error(
                        message = root?.stringField("message").orEmpty().ifBlank { "位置心跳已过期，需要重新定位" },
                        httpCode = raw.code,
                        errorCode = codeField.ifBlank { "mobile_location_reacquire_required" },
                        reacquireLocation = true,
                    )
                }
                raw.decodeEnvelopeData(LocationSnapshot.serializer())
            }
        }
    }

    suspend fun revokeLocation(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<Boolean> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/location/revoke",
            method = "POST",
            authToken = sessionToken,
            bodyJson = "{}",
        )
        return raw.decodeOkBoolean()
    }

    suspend fun uploadDeviceStatus(
        baseUrl: String,
        sessionToken: String,
        request: DeviceStatusRequest,
    ): GatewayResult<DeviceStatusSnapshot> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/device/status",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        return raw.decodeEnvelopeData(DeviceStatusSnapshot.serializer())
    }

    suspend fun uploadDeviceActivity(
        baseUrl: String,
        sessionToken: String,
        request: DeviceActivityRequest,
    ): GatewayResult<DeviceActivitySnapshot> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/device/activity",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        return raw.decodeEnvelopeData(DeviceActivitySnapshot.serializer())
    }

    suspend fun uploadTelemetry(
        baseUrl: String,
        sessionToken: String,
        request: TelemetryUploadRequest,
    ): GatewayResult<Boolean> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/telemetry",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        return raw.decodeConfirmation { data ->
            val received = data["measurements"] as? JsonObject
            data.booleanField("accepted") ?: (request.measurements.isNotEmpty() && request.measurements.all { sample ->
                val item = received?.get(sample.type) as? JsonObject
                item?.doubleField("value") == sample.value && item.doubleField("captured_at") == sample.capturedAt
            })
        }
    }

    /**
     * Persisted daily health snapshot upload (`POST /health/snapshot`, v1 schema).
     * Persists steps, sleep, resting heart rate (even measured up to 48h earlier), and workouts
     * in gateway SQLite without being dropped by `/telemetry`'s 600s ephemeral window.
     * Degrades cleanly with `serverUnsupported = true` on legacy gateways returning 404/405/501.
     */
    suspend fun uploadHealthSnapshot(
        baseUrl: String,
        sessionToken: String,
        request: HealthSnapshotUploadRequest,
    ): GatewayResult<HealthSnapshotUploadReceipt> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).healthSnapshotSupported) {
            return GatewayResult.Success(
                HealthSnapshotUploadReceipt(
                    accepted = false,
                    daysWritten = 0,
                    serverUnsupported = true,
                ),
            )
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/health/snapshot",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    capabilityCache?.markHealthSnapshotUnsupported(baseUrl)
                    return GatewayResult.Success(
                        HealthSnapshotUploadReceipt(
                            accepted = false,
                            daysWritten = 0,
                            serverUnsupported = true,
                        ),
                    )
                }
                val decoded = raw.decodeEnvelopeData(HealthSnapshotUploadReceipt.serializer())
                if (decoded is GatewayResult.Success) {
                    capabilityCache?.markHealthSnapshotSupported(baseUrl)
                }
                decoded
            }
        }
    }

    /**
     * Optional read-only `memory_companion` summary fetched strictly via the paired gateway's
     * authenticated CEP route `GET /ext/memory/summary` (NEVER direct port 18765!).
     * Returns `Success(null)` cleanly when the extension is not installed or unavailable.
     */
    suspend fun fetchMemorySummary(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<CompanionMemorySummary?> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).memorySummarySupported) {
            return GatewayResult.Success(null)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/ext/memory/summary",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    capabilityCache?.markMemorySummaryUnsupported(baseUrl)
                    return GatewayResult.Success(null)
                }
                val decoded = raw.decodeEnvelopeData(CompanionMemorySummary.serializer())
                if (decoded is GatewayResult.Success) {
                    capabilityCache?.markMemorySummarySupported(baseUrl)
                    GatewayResult.Success(decoded.data.takeIf { it.hasVisibleContent })
                } else {
                    decoded
                }
            }
        }
    }

    /**
     * Uploads throttled structured life-signal cards and/or system native context (`POST /device/life-signals`).
     * Gracefully degrades with `serverUnsupported = true` when connected to older gateways returning 404/405!
     */
    suspend fun uploadLifeSignals(
        baseUrl: String,
        sessionToken: String,
        request: LifeSignalBatchRequest,
    ): GatewayResult<LifeSignalPushResponse> =
        postLifeSignals(baseUrl, sessionToken, json.encodeToString(request))

    suspend fun clearDrivingQuiet(
        baseUrl: String,
        sessionToken: String,
        capturedAt: Double,
    ): GatewayResult<LifeSignalPushResponse> {
        val body = buildJsonObject {
            put("captured_at", capturedAt)
            put("system_context", buildJsonObject {
                put("captured_at", capturedAt)
                put("ttl_seconds", 7_200)
                put("car_bluetooth_connected", false)
                put("driving_quiet_shield", false)
            })
        }
        return postLifeSignals(baseUrl, sessionToken, body.toString())
    }

    private suspend fun postLifeSignals(
        baseUrl: String,
        sessionToken: String,
        body: String,
    ): GatewayResult<LifeSignalPushResponse> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).lifeSignalsSupported) {
            return GatewayResult.Success(
                LifeSignalPushResponse(
                    accepted = false,
                    count = 0,
                    serverUnsupported = true,
                ),
            )
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/device/life-signals",
            method = "POST",
            authToken = sessionToken,
            bodyJson = body,
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    capabilityCache?.markLifeSignalsUnsupported(baseUrl)
                    return GatewayResult.Success(
                        LifeSignalPushResponse(
                            accepted = false,
                            count = 0,
                            serverUnsupported = true,
                        ),
                    )
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return raw.toHttpError("小屋未确认生活动态")
                if (!raw.isEnvelopeOk(root)) {
                    return raw.toEnvelopeError(root)
                }
                capabilityCache?.markLifeSignalsSupported(baseUrl)
                val dataObj = root["data"] as? JsonObject
                GatewayResult.Success(
                    LifeSignalPushResponse(
                        accepted = dataObj?.booleanField("accepted") == true,
                        drivingQuietShield = dataObj?.booleanField("driving_quiet_shield"),
                        count = dataObj?.intField("count") ?: 0,
                        serverUnsupported = false,
                    ),
                )
            }
        }
    }

    /**
     * Uploads a structured user travel milestone (`POST /travel/event`), idempotent on `event_id`.
     * Gracefully degrades and caches per-server unsupported state on 404/405.
     */
    suspend fun uploadTravelEvent(
        baseUrl: String,
        sessionToken: String,
        request: TravelEventUploadRequest,
    ): GatewayResult<TravelEventResponse> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).travelEventsSupported) {
            return GatewayResult.Success(
                TravelEventResponse(
                    accepted = false,
                    eventId = request.eventId,
                    serverUnsupported = true,
                ),
            )
        }
        val normalized = request.copy(
            lat = request.lat?.let { roundToSixDecimals(it) },
            lng = request.lng?.let { roundToSixDecimals(it) },
        )
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/travel/event",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(normalized),
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    capabilityCache?.markTravelEventsUnsupported(baseUrl)
                    return GatewayResult.Success(
                        TravelEventResponse(
                            accepted = false,
                            eventId = normalized.eventId,
                            serverUnsupported = true,
                        ),
                    )
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return raw.toHttpError("小屋未返回行程回执")
                if (!raw.isEnvelopeOk(root)) {
                    return raw.toEnvelopeError(root)
                }
                capabilityCache?.markTravelEventsSupported(baseUrl)
                val dataObj = root["data"] as? JsonObject
                GatewayResult.Success(
                    TravelEventResponse(
                        accepted = dataObj?.booleanField("accepted") == true,
                        deduplicated = dataObj?.booleanField("deduplicated") == true,
                        eventId = firstNonBlank(
                            dataObj?.stringField("event_id"),
                            root.stringField("event_id"),
                            normalized.eventId,
                        ).orEmpty(),
                        phase = firstNonBlank(
                            dataObj?.stringField("phase"),
                            dataObj?.stringField("travel_phase"),
                            root.stringField("phase"),
                        ).orEmpty(),
                        serverUnsupported = false,
                    ),
                )
            }
        }
    }

    /**
     * Fetches the active user trip plan (`GET /travel/plan`).
     * Gracefully returns `null` when no active plan exists or server returns 404/405.
     */
    suspend fun fetchTravelPlan(baseUrl: String, sessionToken: String): GatewayResult<TripPlan?> =
        when (val result = readTravelPlan(baseUrl, sessionToken)) {
            is GatewayResult.Success -> GatewayResult.Success(result.data.plan)
            is GatewayResult.Error -> if (result.errorCode == "unsupported") GatewayResult.Success(null) else result
        }

    suspend fun readTravelPlan(baseUrl: String, sessionToken: String): GatewayResult<TripPlanRecord> {
        val raw = executeJson(baseUrl, "/travel/plan", "GET", authToken = sessionToken, bodyJson = null)
        return decodeTravelPlan(baseUrl, raw)
    }

    suspend fun changeTravelPlan(
        baseUrl: String,
        sessionToken: String,
        plan: TripPlan?,
        planId: String,
        revision: Long,
        requestId: String,
    ): GatewayResult<TripPlanRecord> {
        require(planId.isNotBlank() && revision >= 0 && requestId.isNotBlank())
        val raw = if (plan != null) {
            require(plan.planId == planId)
            val body = buildJsonObject {
                json.encodeToJsonElement(TripPlan.serializer(), plan).jsonObject.forEach { (key, value) -> put(key, value) }
                put("expected_revision", revision)
                put("request_id", requestId)
            }
            executeJson(baseUrl, "/travel/plan", "POST", authToken = sessionToken, bodyJson = body.toString())
        } else {
            val id = java.net.URLEncoder.encode(planId, "UTF-8")
            val request = java.net.URLEncoder.encode(requestId, "UTF-8")
            val path = "/travel/plan?plan_id=$id&expected_revision=$revision&request_id=$request"
            executeJson(baseUrl, path, "DELETE", authToken = sessionToken, bodyJson = null)
        }
        return decodeTravelPlan(baseUrl, raw, requestId, revision, plan?.planId)
    }

    private fun decodeTravelPlan(
        baseUrl: String,
        raw: RawResponse,
        requestId: String? = null,
        expectedRevision: Long? = null,
        expectedPlanId: String? = null,
    ): GatewayResult<TripPlanRecord> {
        if (raw is RawResponse.Failure) return raw.toError()
        raw as RawResponse.Http
        if (raw.code in setOf(404, 405)) {
            capabilityCache?.markTravelPlanUnsupported(baseUrl)
            return GatewayResult.Error("小屋暂不支持行程计划", raw.code, "unsupported")
        }
        val root = raw.parseJsonObjectOrError() ?: return raw.toHttpError("行程回执不完整")
        if (!raw.isEnvelopeOk(root)) return raw.toEnvelopeError(root)
        val data = root["data"] as? JsonObject ?: root
        val revision = data.stringField("revision")?.toLongOrNull()?.takeIf { it >= 0L }
        val element = data["plan"] ?: data["trip_plan"] ?: data.takeIf { it.containsKey("plan_id") }
        val plan = when (element) {
            kotlinx.serialization.json.JsonNull -> null
            is JsonObject -> runCatching { json.decodeFromJsonElement(TripPlan.serializer(), element) }.getOrNull()
                ?.takeIf { it.planId.isNotBlank() || it.destCity.isNotBlank() || it.title.isNotBlank() || it.flightNo.isNotBlank() }
                ?: return GatewayResult.Error("未能读取小屋行程")
            else -> return GatewayResult.Error("小屋未返回行程状态")
        }
        if (requestId != null && (
                revision == null || expectedRevision == null || revision <= expectedRevision ||
                    data.booleanField("accepted") != true || data.stringField("request_id") != requestId ||
                    plan?.planId != expectedPlanId || (expectedPlanId == null && data.booleanField("deleted") != true)
            )
        ) return GatewayResult.Error("小屋尚未确认本次修改", uncertain = true)
        capabilityCache?.markTravelPlanSupported(baseUrl)
        return GatewayResult.Success(TripPlanRecord(plan, revision))
    }

    /**
     * Creates or updates the active trip plan (`POST /travel/plan`).
     * Gracefully succeeds with the local plan when connected to an older gateway (404/405).
     */
    suspend fun saveTravelPlan(
        baseUrl: String,
        sessionToken: String,
        plan: TripPlan,
    ): GatewayResult<TripPlan> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).travelPlanSupported) {
            return GatewayResult.Success(plan)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/travel/plan",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(plan),
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    capabilityCache?.markTravelPlanUnsupported(baseUrl)
                    return GatewayResult.Success(plan)
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return if (raw.code in 200..299) {
                        capabilityCache?.markTravelPlanSupported(baseUrl)
                        GatewayResult.Success(plan)
                    } else {
                        raw.toHttpError("保存出行计划失败 (HTTP ${raw.code})")
                    }
                if (!raw.isEnvelopeOk(root)) {
                    return raw.toEnvelopeError(root)
                }
                capabilityCache?.markTravelPlanSupported(baseUrl)
                val dataObj = root["data"] as? JsonObject
                val planObj = (dataObj?.get("plan") as? JsonObject)
                    ?: (dataObj?.get("trip_plan") as? JsonObject)
                    ?: dataObj?.takeIf { it.containsKey("dest_city") || it.containsKey("plan_id") || it.containsKey("mode") }
                val decoded = planObj?.let {
                    runCatching { json.decodeFromJsonElement(TripPlan.serializer(), it) }.getOrNull()
                }
                GatewayResult.Success(decoded ?: plan)
            }
        }
    }

    /**
     * Clears or cancels the active trip plan (`DELETE /travel/plan`).
     * Gracefully returns success on HTTP 404/405.
     */
    suspend fun deleteTravelPlan(
        baseUrl: String,
        sessionToken: String,
        planId: String? = null,
    ): GatewayResult<Boolean> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).travelPlanSupported) {
            return GatewayResult.Success(true)
        }
        val cleanId = planId?.trim().orEmpty()
        val path = if (cleanId.isNotEmpty()) {
            "/travel/plan?plan_id=${java.net.URLEncoder.encode(cleanId, "UTF-8")}"
        } else {
            "/travel/plan"
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = path,
            method = "DELETE",
            authToken = sessionToken,
            bodyJson = null,
        )
        if (raw is RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markTravelPlanUnsupported(baseUrl)
            return GatewayResult.Success(true)
        }
        val decoded = raw.decodeOkBoolean()
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markTravelPlanSupported(baseUrl)
        }
        return decoded
    }

    // endregion

    // region Moment, Rooms, Map Proxy & Novel Import

    suspend fun uploadMoment(
        baseUrl: String,
        sessionToken: String,
        request: MomentUploadRequest,
    ): GatewayResult<MomentUploadResult> {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).momentSupported) {
            return GatewayResult.Success(MomentUploadResult.savedLocalOnly(kind = request.kind))
        }
        val resolvedDurationSec = request.durationSeconds
            ?: request.audioDurationSec
            ?: if (request.durationMs > 0L) {
                kotlin.math.round((request.durationMs / 1000.0) * 10.0) / 10.0
            } else {
                null
            }
        val sanitizedRequest = request.copy(
            durationSeconds = resolvedDurationSec,
            audioDurationSec = request.audioDurationSec ?: resolvedDurationSec,
            location = request.location?.copy(
                latitude = roundToSixDecimals(request.location.latitude),
                longitude = roundToSixDecimals(request.location.longitude),
            )
        )
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/moment",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(sanitizedRequest),
        )
        if (raw is RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markMomentUnsupported(baseUrl)
            return GatewayResult.Success(MomentUploadResult.savedLocalOnly(kind = request.kind))
        }
        val decoded = raw.decodeEnvelopeData(MomentUploadResult.serializer())
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markMomentSupported(baseUrl)
        }
        return decoded
    }

    suspend fun fetchMomentReceipt(
        baseUrl: String,
        sessionToken: String,
        key: String,
    ): GatewayResult<MomentUploadResult> {
        val encoded = java.net.URLEncoder.encode(key, Charsets.UTF_8.name())
        return executeJson(
            baseUrl = baseUrl,
            path = "/moment/receipt?idempotency_key=$encoded",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        ).decodeEnvelopeData(MomentUploadResult.serializer())
    }

    suspend fun sendScreenHeartbeat(
        baseUrl: String,
        sessionToken: String,
        request: ScreenHeartbeatRequest,
    ): GatewayResult<Boolean> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/screen/heartbeat",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        return raw.decodeOkBoolean()
    }

    suspend fun prepareRooms(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<RoomPrepareResult> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/prepare",
            method = "POST",
            authToken = sessionToken,
            bodyJson = "{}",
        )
        return raw.decodeEnvelopeData(RoomPrepareResult.serializer())
    }

    suspend fun createRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomCreateRequest,
    ): GatewayResult<RoomCreateResult> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/create",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        return raw.decodeEnvelopeData(RoomCreateResult.serializer())
    }

    suspend fun createGameRoom(
        baseUrl: String,
        sessionToken: String,
        request: GameRoomCreateRequest,
    ): GatewayResult<RoomCreateResult> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/game/room/create",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        return raw.decodeEnvelopeData(RoomCreateResult.serializer())
    }

    /**
     * Calls V2 7.x native rematch endpoint `POST /game/room/{room_id}/rematch` for zero-block rematches.
     * Callers gracefully fall back to [createGameRoom] when older gateways return HTTP 404/405.
     */
    suspend fun rematchGameRoom(
        baseUrl: String,
        sessionToken: String,
        roomId: String,
        requestId: String,
        gameType: String = "",
    ): GatewayResult<RoomCreateResult> {
        val cleanRoomId = roomId.trim()
        if (cleanRoomId.isBlank()) {
            return GatewayResult.Error("房间编号无效", httpCode = 404)
        }
        val bodyObj = buildJsonObject {
            if (requestId.isNotBlank()) put("request_id", requestId)
            if (gameType.isNotBlank()) put("game_type", gameType)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/game/room/$cleanRoomId/rematch",
            method = "POST",
            authToken = sessionToken,
            bodyJson = bodyObj.toString(),
            clientOverride = longRequestClient,
        )
        return raw.decodeEnvelopeData(RoomCreateResult.serializer())
    }

    /**
     * Best-effort non-blocking close/leave notification for both V2 native game rooms
     * (`/native/<token>` -> `POST /api/native/<token>/action`) and upstream v0.5.1 rooms
     * (`/room/<token>` -> `POST /api/room/<token>/leave`), freeing `max_private_rooms: 1` immediately.
     * Never throws; uses [fastProbeClient] (5s timeout) so room teardown stays lightweight.
     */
    suspend fun closeNativeGameRoom(
        roomUrl: String,
        sessionToken: String? = null,
    ): GatewayResult<Boolean> = withContext(ioDispatcher) {
        val trimmed = roomUrl.trim()
        if (trimmed.isBlank()) return@withContext GatewayResult.Success(true)
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
            ?: return@withContext GatewayResult.Success(true)
        val scheme = uri.scheme?.lowercase() ?: return@withContext GatewayResult.Success(true)
        val authority = uri.rawAuthority?.takeIf { it.isNotBlank() }
            ?: return@withContext GatewayResult.Success(true)
        val origin = "$scheme://$authority"
        val endpoints = com.companion.space.feature.games.GameRoomBridge.resolveRoomTeardownEndpoints(trimmed)
        if (endpoints.isEmpty()) return@withContext GatewayResult.Success(true)

        var lastResult: GatewayResult<Boolean> = GatewayResult.Success(true)
        for ((endpointUrl, payload) in endpoints) {
            val raw = executeSingleJsonCall(
                client = fastProbeClient,
                url = endpointUrl,
                method = "POST",
                authToken = sessionToken,
                bodyJson = payload,
                extraHeaders = mapOf("Origin" to origin),
            )
            val parsed = raw.decodeOkBoolean()
            lastResult = parsed
            if (parsed is GatewayResult.Success) {
                return@withContext parsed
            }
            // Only fall through to secondary `/api/room/<token>/leave` when primary returned 404/405
            if (raw !is RawResponse.Http || (raw.code != 404 && raw.code != 405)) {
                return@withContext parsed
            }
        }
        lastResult
    }

    suspend fun inviteRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomInviteRequest,
    ): GatewayResult<RoomInviteResult> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/invite",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        return raw.decodeEnvelopeData(RoomInviteResult.serializer())
    }

    suspend fun joinRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomJoinRequest,
    ): GatewayResult<RoomCreateResult> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/join",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        return raw.decodeEnvelopeData(RoomCreateResult.serializer())
    }

    suspend fun fetchMapHealth(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<Boolean> {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/health",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        return when (raw) {
            is RawResponse.Failure -> raw.toError()
            is RawResponse.Http -> {
                if (raw.code in 200..299) {
                    val root = raw.parseJsonObjectOrError()
                    val ok = root?.booleanField("ok") ?: true
                    GatewayResult.Success(ok)
                } else {
                    raw.toHttpError("陪伴地图插件未安装或未启动")
                }
            }
        }
    }

    /**
     * Unified Map bundle fetcher (`GET /map/api/mobile-bundle`) with `If-None-Match`
     * ETag caching (`304 Not Modified` -> zero-parse cache hit, single RTT replacing 3 serial calls).
     * Automatically falls back to concurrent `/scene` + `/state` + cached `/bootstrap` on legacy
     * backends that return `404`/`405`/`501`.
     */
    suspend fun fetchMapScene(
        baseUrl: String,
        sessionToken: String,
        lite: Boolean = false,
    ): GatewayResult<MapSceneState> {
        val cleanBase = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
        if (cleanBase.isBlank()) {
            return GatewayResult.Error("请先配置电脑端连接地址")
        }

        val generation = mapGeneration.get()
        val key = Triple(generation, cleanBase, lite)
        val job = kotlinx.coroutines.CompletableDeferred<GatewayResult<MapSceneState>>()
        val existing = loadingScenes.putIfAbsent(key, job)
        if (existing != null) return existing.await()
        return try {
            val result = loadMapScene(cleanBase, sessionToken, lite, generation)
            job.complete(result)
            result
        } catch (failure: Throwable) {
            job.completeExceptionally(failure)
            throw failure
        } finally {
            loadingScenes.remove(key, job)
        }
    }

    private suspend fun loadMapScene(
        cleanBase: String, sessionToken: String, lite: Boolean, generation: Long,
    ): GatewayResult<MapSceneState> {
        // 1. Single-RTT ETag mobile-bundle fast path
        if (!mobileBundleUnsupportedHosts.contains(cleanBase)) {
            val cacheKey = if (lite) "$cleanBase#lite" else cleanBase
            val cached = mobileBundleCache[cacheKey] ?: mobileBundleCache[cleanBase]
            val needBootstrap = !lite && (cached == null || !cached.hasBootstrap)
            val bundlePath = when {
                lite -> "/map/api/mobile-bundle?lite=1"
                needBootstrap -> "/map/api/mobile-bundle?include_bootstrap=1"
                else -> "/map/api/mobile-bundle?include_bootstrap=0"
            }
            val headers = buildMap {
                cached?.etag?.takeIf { !needBootstrap && it.isNotBlank() }?.let { put("If-None-Match", it) }
            }
            val bundleRaw = executeJson(
                baseUrl = cleanBase,
                path = bundlePath,
                method = "GET",
                authToken = sessionToken,
                bodyJson = null,
                extraHeaders = headers,
            )
            if (generation != mapGeneration.get()) return GatewayResult.Error("地图归属已更改")
            when (bundleRaw) {
                is RawResponse.Http -> when {
                    bundleRaw.code == 304 && cached != null -> {
                        return GatewayResult.Success(cached.scene)
                    }
                    bundleRaw.code in 200..299 -> {
                        val decoded = bundleRaw.decodeMobileBundle(
                            baseUrl = cleanBase,
                            previousCached = cached?.scene?.takeUnless { needBootstrap || hasInlineBootstrapGeometry(bundleRaw.body) },
                        )
                        if (decoded is GatewayResult.Success) {
                            val resolvedEtag = bundleRaw.etag?.takeIf { it.isNotBlank() }
                                ?: extractBundleRevisionEtag(bundleRaw.body)
                                ?: cached?.etag.orEmpty()
                            val incomingTopology = extractBundleTopologyVersion(bundleRaw.body, decoded.data)
                            val hasInlineBootstrap = hasInlineBootstrapGeometry(bundleRaw.body)

                            // Even after hasBootstrap=true, automatically re-fetch ?include_bootstrap=1
                            // whenever the server signals a world/room topology change (e.g. topology_version,
                            // bootstrap_revision, layout_rev, space_id, room_count, or world_mode change).
                            val topologyChanged = !lite &&
                                !needBootstrap &&
                                !hasInlineBootstrap &&
                                cached != null &&
                                cached.hasBootstrap &&
                                shouldRefreshBootstrapTopology(
                                    cachedTopology = cached.topologyVersion,
                                    incomingTopology = incomingTopology,
                                    cachedEtag = cached.etag,
                                    incomingEtag = resolvedEtag,
                                )

                            if (topologyChanged) {
                                val bootRaw = executeJson(
                                    baseUrl = cleanBase,
                                    path = "/map/api/mobile-bundle?include_bootstrap=1",
                                    method = "GET",
                                    authToken = sessionToken,
                                    bodyJson = null,
                                )
                                if (generation != mapGeneration.get()) return GatewayResult.Error("地图归属已更改")
                                if (bootRaw is RawResponse.Http && bootRaw.code in 200..299 &&
                                    hasInlineBootstrapGeometry(bootRaw.body)
                                ) {
                                    val bootDecoded = bootRaw.decodeMobileBundle(
                                        baseUrl = cleanBase,
                                        previousCached = null,
                                    )
                                    if (bootDecoded is GatewayResult.Success) {
                                        val bootEtag = bootRaw.etag?.takeIf { it.isNotBlank() }
                                            ?: extractBundleRevisionEtag(bootRaw.body)
                                            ?: resolvedEtag
                                        val bootTopology = extractBundleTopologyVersion(bootRaw.body, bootDecoded.data)
                                            .ifBlank { incomingTopology }
                                        val refreshedEntry = CachedMobileBundle(
                                            etag = bootEtag,
                                            topologyVersion = bootTopology,
                                            scene = bootDecoded.data,
                                            cachedAtMs = System.currentTimeMillis(),
                                            hasBootstrap = true,
                                        )
                                        mobileBundleCache[cacheKey] = refreshedEntry
                                        mobileBundleCache[cleanBase] = refreshedEntry
                                        return bootDecoded
                                    }
                                }
                                // Never promote old geometry to a newer revision after a failed bootstrap.
                                invalidateMapTopologyCache(cleanBase)
                                return when (bootRaw) {
                                    is RawResponse.Failure -> bootRaw.toError()
                                    is RawResponse.Http -> bootRaw.toHttpError("地图布局未更新，请稍后重试")
                                }
                            }

                            val entry = CachedMobileBundle(
                                etag = resolvedEtag,
                                topologyVersion = incomingTopology.ifBlank { cached?.topologyVersion.orEmpty() },
                                scene = decoded.data,
                                cachedAtMs = System.currentTimeMillis(),
                                hasBootstrap = cached?.hasBootstrap == true ||
                                    hasInlineBootstrap ||
                                    decoded.data.indoorSpaces.isNotEmpty() ||
                                    decoded.data.virtualNodes.isNotEmpty(),
                            )
                            mobileBundleCache[cacheKey] = entry
                            if (!lite) {
                                mobileBundleCache[cleanBase] = entry
                            }
                            return decoded
                        } else if (decoded is GatewayResult.Error && decoded.errorCode == "mobile_bundle_unsupported") {
                            mobileBundleUnsupportedHosts.add(cleanBase)
                        }
                    }
                    bundleRaw.code == 401 -> {
                        return bundleRaw.toHttpError("陪伴地图登录态已过期，正在自动续签")
                    }
                    bundleRaw.code in setOf(404, 405, 501) -> {
                        mobileBundleUnsupportedHosts.add(cleanBase)
                    }
                }
                is RawResponse.Failure -> {
                    return bundleRaw.toError()
                }
            }
        }

        // 2. Backwards-compatible concurrent fallback for legacy map_companion backends
        return fetchMapSceneLegacyConcurrent(cleanBase, sessionToken, lite, generation)
    }

    private suspend fun fetchMapSceneLegacyConcurrent(
        cleanBase: String,
        sessionToken: String,
        lite: Boolean,
        generation: Long,
    ): GatewayResult<MapSceneState> = coroutineScope {
        val nowMs = System.currentTimeMillis()
        val cachedBootstrap = legacyBootstrapCache[cleanBase]
            ?.takeIf { (nowMs - it.first) < LEGACY_BOOTSTRAP_CACHE_TTL_MS }
            ?.second

        val sceneDeferred = async {
            executeJson(
                baseUrl = cleanBase,
                path = "/map/api/scene",
                method = "GET",
                authToken = sessionToken,
                bodyJson = null,
            )
        }
        val stateDeferred = async {
            runCatching {
                executeJson(
                    baseUrl = cleanBase,
                    path = "/map/api/state",
                    method = "GET",
                    authToken = sessionToken,
                    bodyJson = null,
                )
            }.getOrNull()
        }
        val bootstrapDeferred = if (!lite && cachedBootstrap == null) {
            async {
                runCatching {
                    executeJson(
                        baseUrl = cleanBase,
                        path = "/map/api/bootstrap",
                        method = "GET",
                        authToken = sessionToken,
                        bodyJson = null,
                    )
                }.getOrNull()
            }
        } else {
            null
        }

        val raw = sceneDeferred.await()
        val sceneRes = raw.decodeMapScene(cleanBase)
        val stateRaw = stateDeferred.await()
        val bootstrapRaw = bootstrapDeferred?.await()
        if (generation != mapGeneration.get()) return@coroutineScope GatewayResult.Error("地图归属已更改")
        val refused = listOfNotNull(raw, stateRaw, bootstrapRaw).filterIsInstance<RawResponse.Http>()
            .firstOrNull { it.code == 401 || it.code == 403 }
        if (refused != null) return@coroutineScope refused.toHttpError("地图会话不可用")

        val freshBootstrap = (bootstrapRaw as? RawResponse.Http)
            ?.takeIf { it.code in 200..299 }
            ?.decodeMapScene(cleanBase) as? GatewayResult.Success
        if (freshBootstrap != null) {
            legacyBootstrapCache[cleanBase] = nowMs to freshBootstrap.data
        }
        val effectiveBootstrap = freshBootstrap?.data ?: cachedBootstrap

        val liveState = (stateRaw as? RawResponse.Http)
            ?.takeIf { it.code in 200..299 }
            ?.decodeMapScene(cleanBase) as? GatewayResult.Success

        if (sceneRes !is GatewayResult.Success && liveState == null && freshBootstrap == null) {
            return@coroutineScope sceneRes
        }
        val merged = mergeMapSceneStates(
            scene = (sceneRes as? GatewayResult.Success)?.data,
            state = liveState?.data,
            bootstrap = effectiveBootstrap,
        )
        if (merged != null) {
            GatewayResult.Success(merged)
        } else {
            sceneRes
        }
    }

    suspend fun sendMapSceneChat(
        baseUrl: String,
        sessionToken: String,
        message: String,
        scene: MapSceneState? = null,
        requestId: String = java.util.UUID.randomUUID().toString(),
    ): GatewayResult<SceneReply> {
        val payload = buildJsonObject {
            put("request_id", requestId)
            put("text", message)
            put("message", message)
            put("sync_to_qq", false)
            scene?.roleId?.takeIf { it.isNotBlank() }?.let { put("role_id", it) }
            scene?.worldId?.takeIf { it.isNotBlank() }?.let { put("world_id", it) }
        }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/scene/chat",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
            clientOverride = longRequestClient,
        )
        if (raw is RawResponse.Failure) return raw.toError()
        raw as RawResponse.Http
        val root = raw.parseJsonObjectOrError() ?: return raw.toHttpError("场景对话响应异常")
        if (!raw.isEnvelopeOk(root)) return raw.toEnvelopeError(root)
        val data = root["data"] as? JsonObject ?: root
        val receiptId = data.stringField("request_id")
        if ((!receiptId.isNullOrBlank() && receiptId != requestId) ||
            data.stringField("status") == "unknown"
        ) {
            return GatewayResult.Error("小屋尚未确认，请先核对本次对话", errorCode = "chat_uncertain", uncertain = true)
        }
        if (data.booleanField("ok") == false || data.stringField("status") in setOf("error", "unavailable")) {
            return GatewayResult.Error("地图轻聊暂不可用，请检查小屋的角色连接", errorCode = "chat_unavailable")
        }
        if (data.booleanField("active_scene") == false) {
            return GatewayResult.Error("地图场景已切换，已保留原场景的对话")
        }
        val messageObject = data["reply_message"] as? JsonObject
        val reply = firstNonBlank(messageObject?.stringField("text"), data.stringField("reply"))
            ?: return GatewayResult.Error("小屋尚未返回对话内容", errorCode = "missing_reply", uncertain = true)
        return GatewayResult.Success(
            SceneReply(
                reply, data.booleanField("history_recorded"), data.booleanField("memory_synced"),
                data.booleanField("delivered") ?: data.booleanField("synced_to_qq"),
                memoryStatus = data.stringField("memory_status"),
                deliveryStatus = data.stringField("delivery_status"),
                deduplicated = data.booleanField("deduplicated"),
            ),
        )
    }

    suspend fun triggerMapPresenceAction(
        baseUrl: String,
        sessionToken: String,
        action: String,
        roomId: String? = null,
        placeId: String? = null,
        mood: String? = null,
        scene: MapSceneState? = null,
    ): GatewayResult<MapSceneState> {
        val allowed = if (action == "enter_room") !roomId.isNullOrBlank() && !placeId.isNullOrBlank()
            else SceneAction(action, action, mood).supported
        if (!allowed) return GatewayResult.Error("当前场景没有这个操作", errorCode = "unsupported_action")
        val payload = buildJsonObject {
            put("action", action)
            if (action == "set_mood") put("mood", mood)
            if (action == "enter_room") put("room_id", roomId)
            if (!placeId.isNullOrBlank()) put("place_id", placeId)
            scene?.roleId?.takeIf { it.isNotBlank() }?.let { put("role_id", it) }
            scene?.worldId?.takeIf { it.isNotBlank() }?.let { put("world_id", it) }
        }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/presence/action",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        val result = raw.decodeMapScene(baseUrl)
        if (result is GatewayResult.Success) {
            val data = result.data
            val wrongTarget = action == "enter_room" && (data.roomId != roomId ||
                (data.placeId.isNotBlank() && data.placeId != placeId))
            if (wrongTarget || (scene?.worldId?.isNotBlank() == true &&
                    data.worldId.isNotBlank() && data.worldId != scene.worldId)
            ) return GatewayResult.Error("小屋未确认目标房间，请刷新场景", uncertain = true)
        }
        return result
    }

    suspend fun importNovelToTogether(
        baseUrl: String,
        sessionToken: String,
        roomId: String,
        resumeToken: String,
        fileName: String,
        bytes: ByteArray,
    ): GatewayResult<String> = withContext(ioDispatcher) {
        try {
            val cleanBase = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
            val url = "$cleanBase/api/novels/import"
            val mediaType = if (fileName.endsWith(".epub", ignoreCase = true)) {
                "application/epub+zip".toMediaType()
            } else {
                "text/plain; charset=utf-8".toMediaType()
            }
            val multipartBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", fileName, bytes.toRequestBody(mediaType))
                .build()

            val requestBuilder = Request.Builder()
                .url(url)
                .post(multipartBody)
                .header("Accept", "application/json")
                .header("X-Companion-Mobile-Token", sessionToken)
                .header("Authorization", "Bearer $sessionToken")
            if (roomId.isNotBlank()) {
                requestBuilder.header("X-Together-Room", roomId)
            }
            if (resumeToken.isNotBlank()) {
                requestBuilder.header("X-Together-Resume", resumeToken)
            }
            SafeWebViewOriginGuard.extractOrigin(url)?.let { origin ->
                requestBuilder.tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(origin))
            }

            val raw = suspendCancellableCoroutine<RawResponse> { cont ->
                val call = longRequestClient.newBuilder().followRedirects(false).build().newCall(requestBuilder.build())
                cont.invokeOnCancellation {
                    runCatching { call.cancel() }
                }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) {
                                cont.resume(RawResponse.Failure(e, targetUrl = url))
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            val result = try {
                                response.use { resp ->
                                    RawResponse.Http(resp.code, resp.body?.string().orEmpty())
                                }
                            } catch (t: Throwable) {
                                RawResponse.Failure(t, targetUrl = url)
                            }
                            if (cont.isActive) {
                                cont.resume(result)
                            }
                        }
                    },
                )
            }
            if (raw is RawResponse.Failure) return@withContext raw.toError()
            raw as RawResponse.Http
            val root = raw.parseJsonObjectOrError() ?: return@withContext raw.toHttpError("书架未返回有效回执")
            if (!raw.isEnvelopeOk(root)) return@withContext raw.toEnvelopeError(root)
            val data = root["data"] as? JsonObject ?: root
            val book = data["book"] as? JsonObject ?: data
            val id = book.stringField("id") ?: book.stringField("book_id")
            if (id == null) GatewayResult.Error("小屋未确认书号，请先核对书架", uncertain = true)
            else GatewayResult.Success(id)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Exception) {
            GatewayResult.Error(message = NetworkErrorFormatter.toUserMessage(t, baseUrl))
        }
    }

    // endregion

    // region Low-level Execution & Flexible Decoding

    private sealed interface RawResponse {
        data class Http(
            val code: Int,
            val body: String,
            val etag: String? = null,
        ) : RawResponse
        data class Failure(val cause: Throwable, val targetUrl: String = "") : RawResponse
    }

    private suspend fun executeJson(
        baseUrl: String,
        path: String,
        method: String,
        authToken: String?,
        bodyJson: String?,
        clientOverride: OkHttpClient = safeHttpClient,
        extraHeaders: Map<String, String> = emptyMap(),
    ): RawResponse = withContext(ioDispatcher) {
        val cleanBase = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
        if (cleanBase.isBlank()) {
            return@withContext RawResponse.Failure(IllegalArgumentException("请先配置电脑端连接地址"))
        }
        val cleanPath = if (path.startsWith("/")) path else "/$path"

        val primary = executeSingleJsonCall(
            client = clientOverride,
            url = "$cleanBase$cleanPath",
            method = method,
            authToken = authToken,
            bodyJson = bodyJson,
            extraHeaders = extraHeaders,
        )

        // HTTP 404 legacy AstrBot dashboard reverse-proxy prefix fallback
        // Excludes v2-only probes where 404 intentionally signals a v1 gateway.
        if (primary is RawResponse.Http &&
            primary.code == 404 &&
            shouldRetryWithLegacyPrefix(cleanPath)
        ) {
            val legacyUrl = "$cleanBase$LEGACY_MOBILE_PREFIX$cleanPath"
            val fallback = executeSingleJsonCall(
                client = clientOverride,
                url = legacyUrl,
                method = method,
                authToken = authToken,
                bodyJson = bodyJson,
                extraHeaders = extraHeaders,
            )
            if (fallback is RawResponse.Http && fallback.code != 404) {
                return@withContext fallback
            }
        }
        primary
    }

    private suspend fun executeSingleJsonCall(
        client: OkHttpClient,
        url: String,
        method: String,
        authToken: String?,
        bodyJson: String?,
        extraHeaders: Map<String, String> = emptyMap(),
    ): RawResponse {
        val request = try {
            val requestBody: RequestBody? = when (method) {
                "POST", "PUT", "PATCH" -> (bodyJson ?: "{}").toRequestBody(JSON_MEDIA_TYPE)
                else -> null
            }

            val builder = Request.Builder()
                .url(url)
                .method(method, requestBody)
                .header("Accept", "application/json")

            if (!authToken.isNullOrBlank()) {
                builder.header("X-Companion-Mobile-Token", authToken)
                builder.header("Authorization", "Bearer $authToken")
                SafeWebViewOriginGuard.extractOrigin(url)?.let { origin ->
                    builder.tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(origin))
                }
            }
            extraHeaders.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) {
                    builder.header(k, v)
                }
            }
            builder.build()
        } catch (t: Throwable) {
            return RawResponse.Failure(t, targetUrl = url)
        }

        return suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) {
                            cont.resume(RawResponse.Failure(e, targetUrl = url))
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use { resp ->
                                RawResponse.Http(
                                    code = resp.code,
                                    body = resp.body?.string().orEmpty(),
                                    etag = resp.header("ETag"),
                                )
                            }
                        } catch (t: Throwable) {
                            RawResponse.Failure(t, targetUrl = url)
                        }
                        if (cont.isActive) {
                            cont.resume(result)
                        }
                    }
                },
            )
        }
    }

    private fun shouldRetryWithLegacyPrefix(cleanPath: String): Boolean {
        val pathOnly = cleanPath.substringBefore('?').substringBefore('#')
        if (pathOnly.startsWith(LEGACY_MOBILE_PREFIX)) return false
        if (pathOnly in V2_ONLY_404_PATHS) return false
        if (pathOnly.startsWith("/map/")) return false
        return true
    }

    private fun RawResponse.Failure.toError(): GatewayResult.Error =
        GatewayResult.Error(
            message = NetworkErrorFormatter.toUserMessage(cause, targetUrl),
            httpCode = 0,
            errorCode = cause.javaClass.simpleName,
        )

    private fun RawResponse.Http.parseJsonObjectOrError(): JsonObject? {
        if (body.isBlank()) return null
        return runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    }

    private fun RawResponse.Http.isEnvelopeOk(root: JsonObject): Boolean {
        val okField = root.booleanField("ok")
        if (okField != null) return okField && code in 200..299
        return code in 200..299
    }

    private fun RawResponse.Http.toEnvelopeError(root: JsonObject): GatewayResult.Error {
        val rawMsg = firstNonBlank(
            root.stringField("message"),
            root.stringField("error"),
            root.stringField("detail"),
        )
        val errCode = root.stringField("code").orEmpty()
        val dataObj = root["data"] as? JsonObject
        val uncertainFlag = root.booleanField("uncertain") == true ||
            dataObj?.booleanField("uncertain") == true
        val formattedMsg = NetworkErrorFormatter.formatHttpError(
            httpCode = code,
            serverMessage = rawMsg,
            errorCode = errCode,
            uncertain = uncertainFlag,
        )
        return GatewayResult.Error(
            message = formattedMsg,
            httpCode = code,
            errorCode = errCode,
            reacquireLocation = errCode == "mobile_location_reacquire_required",
            uncertain = uncertainFlag,
        )
    }

    private fun RawResponse.Http.toHttpError(fallback: String): GatewayResult.Error =
        GatewayResult.Error(
            message = NetworkErrorFormatter.formatHttpError(
                httpCode = code,
                serverMessage = null,
                contextHint = fallback,
            ),
            httpCode = code,
            errorCode = "http_$code",
        )

    private fun <T> RawResponse.decodeEnvelopeData(
        deserializer: DeserializationStrategy<T>,
    ): GatewayResult<T> {
        return when (this) {
            is RawResponse.Failure -> toError()
            is RawResponse.Http -> {
                val root = parseJsonObjectOrError()
                    ?: return toHttpError("网关返回非 JSON 响应 (HTTP $code)")
                if (!isEnvelopeOk(root)) {
                    return toEnvelopeError(root)
                }
                val payloadElement: JsonElement = root["data"] ?: root
                runCatching {
                    json.decodeFromJsonElement(deserializer, payloadElement)
                }.fold(
                    onSuccess = { GatewayResult.Success(it) },
                    onFailure = {
                        GatewayResult.Error(
                            message = "小屋回复格式有误，请检查版本后重试",
                            httpCode = code,
                            errorCode = "json_decode_error",
                        )
                    },
                )
            }
        }
    }

    private fun RawResponse.decodeOkBoolean(): GatewayResult<Boolean> = when (this) {
        is RawResponse.Failure -> toError()
        is RawResponse.Http -> {
            if (body.isBlank()) {
                if (code in 200..299) GatewayResult.Success(true)
                else toHttpError("请求失败 (HTTP $code)")
            } else {
                val root = parseJsonObjectOrError()
                if (root == null) {
                    if (code in 200..299) GatewayResult.Success(true)
                    else toHttpError("请求失败 (HTTP $code)")
                } else if (isEnvelopeOk(root)) {
                    GatewayResult.Success(true)
                } else {
                    toEnvelopeError(root)
                }
            }
        }
    }

    /**
     * Decodes `GET /api/mobile-bundle` responses (`{snapshot, weather, indoor_summary,
     * recent_memories_pins, revision}` and/or nested `{scene, state, bootstrap}`) into a single
     * unified [MapSceneState], preserving previously cached static `bootstrap` geometry when
     * `include_bootstrap=0`.
     */
    private fun RawResponse.Http.decodeMobileBundle(
        baseUrl: String,
        previousCached: MapSceneState?,
    ): GatewayResult<MapSceneState> {
        val root = parseJsonObjectOrError()
            ?: return toHttpError("地图聚合包响应格式异常")
        if (code !in 200..299 || root.booleanField("ok") == false || root.stringField("status") == "error") {
            return toEnvelopeError(root)
        }
        val dataObj = (root["data"] as? JsonObject) ?: root
        val hasBundleSignal = MOBILE_BUNDLE_SENTINEL_KEYS.any { key ->
            val el = dataObj[key]
            el != null && el !is kotlinx.serialization.json.JsonNull
        }
        if (!hasBundleSignal) {
            return GatewayResult.Error(
                message = "服务端暂未提供聚合接口，自动回退兼容路径",
                httpCode = 404,
                errorCode = "mobile_bundle_unsupported",
            )
        }

        fun decodeSubObject(obj: JsonObject?): MapSceneState? {
            if (obj == null) return null
            val subRaw = RawResponse.Http(code = 200, body = obj.toString())
            return (subRaw.decodeMapScene(baseUrl) as? GatewayResult.Success)?.data
        }

        val topLevelDecoded = (RawResponse.Http(code = 200, body = dataObj.toString()).decodeMapScene(baseUrl) as? GatewayResult.Success)?.data
        val sceneDecoded = decodeSubObject(dataObj["scene"] as? JsonObject)
        val snapshotDecoded = decodeSubObject(dataObj["snapshot"] as? JsonObject)
        val stateDecoded = decodeSubObject(dataObj["state"] as? JsonObject)
        val bootstrapDecoded = decodeSubObject(dataObj["bootstrap"] as? JsonObject)
        val indoorSummaryObj = dataObj["indoor_summary"] as? JsonObject
        val weatherObj = dataObj["weather"] as? JsonObject

        val primaryScene = mergeMapSceneStates(
            scene = sceneDecoded ?: snapshotDecoded ?: topLevelDecoded,
            state = stateDecoded ?: topLevelDecoded,
            bootstrap = bootstrapDecoded ?: previousCached,
        ) ?: return GatewayResult.Error("地图聚合包数据为空", httpCode = code)

        val enriched = primaryScene.copy(
            roomId = primaryScene.roomId.ifBlank { indoorSummaryObj?.stringField("room_id").orEmpty() },
            roomName = primaryScene.roomName.ifBlank { indoorSummaryObj?.stringField("room_name").orEmpty() },
            floorId = primaryScene.floorId.ifBlank { indoorSummaryObj?.stringField("floor_id").orEmpty() },
            floorLabel = primaryScene.floorLabel.ifBlank { indoorSummaryObj?.stringField("floor_label").orEmpty() },
            activeSpaceId = primaryScene.activeSpaceId.ifBlank {
                indoorSummaryObj?.stringField("space_id")
                    ?: indoorSummaryObj?.stringField("indoor_space_id")
                    ?: ""
            },
            weatherLabel = primaryScene.weatherLabel.ifBlank {
                firstNonBlank(
                    weatherObj?.stringField("label"),
                    weatherObj?.stringField("condition"),
                ).orEmpty()
            },
            weatherTempC = primaryScene.weatherTempC ?: weatherObj?.doubleField("temperature_c"),
            weatherCode = primaryScene.weatherCode
                ?: weatherObj?.intField("weather_code")
                ?: weatherObj?.intField("wmo_code"),
            weatherAdverseLevel = primaryScene.weatherAdverseLevel
                ?: weatherObj?.intField("adverse_level"),
        )
        return GatewayResult.Success(enriched)
    }

    private fun extractBundleRevisionEtag(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return null
        val dataObj = (root["data"] as? JsonObject) ?: root
        val rev = firstNonBlank(
            dataObj.stringField("etag"),
            dataObj.stringField("revision"),
            root.stringField("revision"),
        ) ?: return null
        return if (rev.startsWith("\"") || rev.startsWith("W/\"")) rev else "\"$rev\""
    }

    internal fun hasInlineBootstrapGeometry(rawBody: String): Boolean {
        if (rawBody.isBlank()) return false
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return false
        val dataObj = (root["data"] as? JsonObject) ?: root
        val boot = dataObj["bootstrap"] as? JsonObject
        if (boot != null && boot.isNotEmpty()) return true
        return dataObj["indoor_spaces"] is JsonArray
    }

    internal fun extractBundleTopologyVersion(
        rawBody: String,
        decodedScene: MapSceneState? = null,
    ): String {
        if (rawBody.isBlank()) return ""
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return ""
        val dataObj = (root["data"] as? JsonObject) ?: root
        val indoorSummary = dataObj["indoor_summary"] as? JsonObject
        val snapshotObj = dataObj["snapshot"] as? JsonObject
        val bootstrapObj = dataObj["bootstrap"] as? JsonObject

        val explicitVersion = firstNonBlank(
            dataObj.stringField("topology_version"),
            root.stringField("topology_version"),
            dataObj.stringField("bootstrap_revision"),
            dataObj.stringField("bootstrap_etag"),
            bootstrapObj?.stringField("topology_version"),
            indoorSummary?.stringField("topology_version"),
            indoorSummary?.stringField("layout_rev"),
            indoorSummary?.intField("layout_rev")?.toString(),
        )

        val spaceId = firstNonBlank(
            indoorSummary?.stringField("space_id"),
            indoorSummary?.stringField("indoor_space_id"),
            snapshotObj?.stringField("indoor_space_id"),
            decodedScene?.activeSpaceId,
        ).orEmpty()
        val roomCount = indoorSummary?.intField("room_count")
            ?: (indoorSummary?.get("rooms") as? JsonArray)?.size
        val roomIds = (indoorSummary?.get("rooms") as? JsonArray)
            ?.mapNotNull { el ->
                when (el) {
                    is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    is JsonObject -> firstNonBlank(el.stringField("room_id"), el.stringField("id"), el.stringField("name"))
                    else -> null
                }
            }
            ?.sorted()
            ?.joinToString(",")
            .orEmpty()
        val worldMode = firstNonBlank(
            dataObj.stringField("world_mode"),
            snapshotObj?.stringField("world_mode"),
            (dataObj["world"] as? JsonObject)?.stringField("world_mode"),
            decodedScene?.worldMode,
        ).orEmpty()
        val worldName = firstNonBlank(
            dataObj.stringField("world_name"),
            snapshotObj?.stringField("world_name"),
            (dataObj["world"] as? JsonObject)?.stringField("name"),
            decodedScene?.worldName,
        ).orEmpty()

        return buildList {
            if (!explicitVersion.isNullOrBlank()) add("tv=$explicitVersion")
            if (worldMode.isNotBlank()) add("wm=$worldMode")
            if (worldName.isNotBlank()) add("wn=$worldName")
            if (spaceId.isNotBlank()) add("sp=$spaceId")
            if (roomCount != null) add("rc=$roomCount")
            if (roomIds.isNotBlank()) add("rm=$roomIds")
        }.joinToString("|")
    }

    internal fun shouldRefreshBootstrapTopology(
        cachedTopology: String,
        incomingTopology: String,
        cachedEtag: String,
        incomingEtag: String,
    ): Boolean {
        val cleanCached = cachedTopology.trim()
        val cleanIncoming = incomingTopology.trim()
        if (cleanIncoming.isNotEmpty() && cleanCached.isNotEmpty() && cleanIncoming != cleanCached) {
            return true
        }
        if (cleanCached.isEmpty() && cleanIncoming.contains("tv=")) {
            return true
        }
        val cleanInEtag = incomingEtag.trim()
        if (cleanInEtag.isNotEmpty() && cleanInEtag != cachedEtag.trim() && cleanInEtag.contains("topo", ignoreCase = true)) {
            return true
        }
        return false
    }

    private fun mergeMapSceneStates(
        scene: MapSceneState?,
        state: MapSceneState?,
        bootstrap: MapSceneState?,
    ): MapSceneState? {
        val primary = scene ?: state ?: bootstrap
        val sources = listOfNotNull(scene, state, bootstrap).filter { source ->
            (source.worldId.isBlank() || primary?.worldId.isNullOrBlank() || source.worldId == primary?.worldId) &&
                (source.roleId.isBlank() || primary?.roleId.isNullOrBlank() || source.roleId == primary?.roleId)
        }
        if (sources.isEmpty()) return null

        fun pickStr(selector: (MapSceneState) -> String): String =
            sources.firstNotNullOfOrNull { selector(it).trim().takeIf { s -> s.isNotEmpty() } }.orEmpty()

        val spaces = sources.firstOrNull { it.indoorSpaces.isNotEmpty() }?.indoorSpaces.orEmpty()

        val nodes = state?.virtualNodes?.takeIf { it.isNotEmpty() }
            ?: bootstrap?.virtualNodes?.takeIf { it.isNotEmpty() }
            ?: scene?.virtualNodes.orEmpty()

        val routes = state?.virtualRoutes?.takeIf { it.isNotEmpty() }
            ?: bootstrap?.virtualRoutes?.takeIf { it.isNotEmpty() }
            ?: scene?.virtualRoutes.orEmpty()

        val worldMode = sources.map { it.worldMode.trim() }
            .firstOrNull { it.isNotEmpty() && !it.equals("real_earth", ignoreCase = true) && !it.equals("real", ignoreCase = true) }
            ?: pickStr { it.worldMode }.ifBlank { "real_earth" }

        val activeSpaceId = pickStr { it.activeSpaceId }
        val activeSpace = spaces.firstOrNull { it.id == activeSpaceId }
        val backdrop = activeSpace?.backdropImageUrl?.takeIf { it.isNotBlank() }
            ?: pickStr { it.backdropImageUrl }

        return MapSceneState(
            worldId = pickStr { it.worldId },
            roleId = pickStr { it.roleId },
            worldName = pickStr { it.worldName },
            placeName = pickStr { it.placeName },
            roomName = pickStr { it.roomName },
            characterMood = pickStr { it.characterMood },
            weatherLabel = pickStr { it.weatherLabel },
            timeLabel = pickStr { it.timeLabel },
            narrative = pickStr { it.narrative },
            actions = sources.firstOrNull { it.actions.isNotEmpty() }?.actions.orEmpty(),
            activeSpaceId = activeSpaceId,
            backdropImageUrl = backdrop,
            indoorSpaces = spaces,
            worldMode = worldMode,
            city = pickStr { it.city },
            weatherTempC = sources.firstNotNullOfOrNull { it.weatherTempC },
            weatherCode = sources.firstNotNullOfOrNull { it.weatherCode },
            weatherAdverseLevel = sources.firstNotNullOfOrNull { it.weatherAdverseLevel },
            companionCoords = sources.firstNotNullOfOrNull { it.companionCoords },
            distanceKm = sources.firstNotNullOfOrNull { it.distanceKm },
            placeId = pickStr { it.placeId },
            roomId = pickStr { it.roomId },
            floorId = pickStr { it.floorId },
            floorLabel = pickStr { it.floorLabel },
            worldMapImageUrl = pickStr { it.worldMapImageUrl },
            terrainStyle = pickStr { it.terrainStyle }.ifBlank { "coastal" },
            virtualNodes = nodes,
            virtualRoutes = routes,
        )
    }

    private fun RawResponse.decodeMapScene(baseUrl: String = ""): GatewayResult<MapSceneState> {
        return when (this) {
            is RawResponse.Failure -> toError()
            is RawResponse.Http -> {
                if (code == 503 || code in setOf(404, 405)) {
                    val root = parseJsonObjectOrError()
                    val msg = root?.stringField("message").orEmpty().ifBlank { "陪伴地图插件未安装或未启动" }
                    return GatewayResult.Error(
                        message = msg,
                        httpCode = code,
                        errorCode = root?.stringField("code").orEmpty().ifBlank { "map_companion_unavailable" },
                    )
                }
                val root = parseJsonObjectOrError()
                    ?: return toHttpError("地图场景响应格式异常")
                if (code !in 200..299 || root.booleanField("ok") == false || root.stringField("status") == "error") {
                    return toEnvelopeError(root)
                }
                val dataObj = (root["data"] as? JsonObject) ?: root
                val snapObj = (dataObj["scene_snapshot"] as? JsonObject)
                val sceneObj = snapObj ?: (dataObj["scene"] as? JsonObject) ?: dataObj
                val presenceObj = dataObj["presence"] as? JsonObject
                val worldObj = dataObj["world"] as? JsonObject
                val vectorMapObj = worldObj?.get("vector_map") as? JsonObject
                val placeObj = dataObj["place"] as? JsonObject
                val weatherObj = (sceneObj["weather"] as? JsonObject)
                    ?: (dataObj["weather"] as? JsonObject)
                val distArcObj = (sceneObj["distance_arc"] as? JsonObject)
                    ?: (dataObj["distance_arc"] as? JsonObject)

                val actionsList = extractActions(sceneObj["actions"] ?: dataObj["actions"])
                val spaces = extractIndoorSpaces(dataObj, baseUrl).ifEmpty {
                    extractIndoorSpaces(sceneObj, baseUrl)
                }
                val activeSpaceId = firstNonBlank(
                    sceneObj.stringField("indoor_space_id"),
                    sceneObj.stringField("space_id"),
                    dataObj.stringField("active_space_id"),
                    (dataObj["indoor_floors"] as? JsonObject)?.stringField("space_id"),
                ).orEmpty()

                val activeSpace = spaces.firstOrNull { it.id == activeSpaceId }
                val backdropRaw = firstNonBlank(
                    activeSpace?.backdropImageUrl,
                    sceneObj.stringField("backdrop_image_url"),
                    sceneObj.stringField("backdropImageUrl"),
                    sceneObj.stringField("background_image_url"),
                    dataObj.stringField("backdrop_image_url"),
                ).orEmpty()

                val lat = sceneObj.doubleField("latitude")
                    ?: presenceObj?.doubleField("current_lat")
                    ?: dataObj.doubleField("latitude")
                val lng = sceneObj.doubleField("longitude")
                    ?: presenceObj?.doubleField("current_lng")
                    ?: dataObj.doubleField("longitude")
                val coords = if (lat != null && lng != null && (lat != 0.0 || lng != 0.0)) {
                    GeoPoint(latitude = lat, longitude = lng)
                } else {
                    null
                }

                val worldModeRaw = firstNonBlank(
                    dataObj.stringField("world_mode"),
                    sceneObj.stringField("world_mode"),
                    worldObj?.stringField("world_mode"),
                    worldObj?.stringField("mode"),
                ).orEmpty().ifBlank { "real_earth" }

                val vectorBackdropMode = vectorMapObj?.stringField("backdrop_mode")?.lowercase().orEmpty()
                val worldMapRaw = firstNonBlank(
                    dataObj.stringField("world_map_image_url"),
                    when (vectorBackdropMode) {
                        "custom_image" -> firstNonBlank(
                            vectorMapObj?.stringField("custom_backdrop_url"),
                            vectorMapObj?.stringField("backdrop_image_url"),
                        )
                        "ai_art" -> firstNonBlank(
                            vectorMapObj?.stringField("ai_backdrop_url"),
                            vectorMapObj?.stringField("backdrop_image_url"),
                        )
                        "vector" -> null
                        else -> vectorMapObj?.stringField("backdrop_image_url")
                    },
                ).orEmpty()

                val currentPlaceId = firstNonBlank(
                    sceneObj.stringField("place_id"),
                    presenceObj?.stringField("current_place_id"),
                    placeObj?.stringField("place_id"),
                    placeObj?.stringField("id"),
                ).orEmpty()

                val virtualNodes = extractVirtualNodes(dataObj, worldObj, currentPlaceId)
                val virtualRoutes = extractVirtualRoutes(dataObj, vectorMapObj)

                GatewayResult.Success(
                    MapSceneState(
                        worldName = firstNonBlank(
                            dataObj.stringField("world_name"),
                            worldObj?.stringField("name"),
                            sceneObj.stringField("worldName"),
                            sceneObj.stringField("world_name"),
                        ).orEmpty(),
                        placeName = firstNonBlank(
                            sceneObj.stringField("placeName"),
                            sceneObj.stringField("place_name"),
                            dataObj.stringField("place_name"),
                            placeObj?.stringField("name"),
                        ).orEmpty(),
                        roomName = firstNonBlank(
                            sceneObj.stringField("roomName"),
                            sceneObj.stringField("room_name"),
                            dataObj.stringField("room_name"),
                            dataObj.stringField("room"),
                        ).orEmpty(),
                        characterMood = firstNonBlank(
                            sceneObj.stringField("mood_label"),
                            presenceObj?.stringField("mood_label"),
                            sceneObj.stringField("characterMood"),
                            sceneObj.stringField("character_mood"),
                            sceneObj.stringField("mood"),
                            dataObj.stringField("mood"),
                        ).orEmpty(),
                        weatherLabel = firstNonBlank(
                            sceneObj.stringField("weatherLabel"),
                            sceneObj.stringField("weather_label"),
                            weatherObj?.stringField("label"),
                            weatherObj?.stringField("condition"),
                        ).orEmpty(),
                        timeLabel = firstNonBlank(
                            sceneObj.stringField("local_time_label"),
                            sceneObj.stringField("timeLabel"),
                            sceneObj.stringField("time_label"),
                            dataObj.stringField("local_time_display"),
                        ).orEmpty(),
                        narrative = firstNonBlank(
                            sceneObj.stringField("status_line"),
                            presenceObj?.stringField("status_line"),
                            sceneObj.stringField("narrative"),
                            sceneObj.stringField("description"),
                            sceneObj.stringField("summary"),
                            dataObj.stringField("narrative"),
                        ).orEmpty(),
                        roleId = sceneObj.stringField("role_id") ?: dataObj.stringField("role_id").orEmpty(),
                        worldId = sceneObj.stringField("world_id") ?: dataObj.stringField("world_id").orEmpty(),
                        actions = actionsList,
                        activeSpaceId = activeSpaceId,
                        backdropImageUrl = resolveRelativeAssetUrl(baseUrl, backdropRaw),
                        indoorSpaces = spaces,
                        worldMode = worldModeRaw,
                        city = firstNonBlank(
                            sceneObj.stringField("city"),
                            dataObj.stringField("city"),
                        ).orEmpty(),
                        weatherTempC = weatherObj?.doubleField("temperature_c"),
                        weatherCode = weatherObj?.intField("weather_code")
                            ?: weatherObj?.intField("wmo_code"),
                        weatherAdverseLevel = weatherObj?.intField("adverse_level"),
                        companionCoords = coords,
                        distanceKm = distArcObj?.doubleField("distance_km")
                            ?: dataObj.doubleField("distance_km"),
                        placeId = currentPlaceId,
                        roomId = firstNonBlank(
                            sceneObj.stringField("room_id"),
                            presenceObj?.stringField("room_id"),
                        ).orEmpty(),
                        floorId = firstNonBlank(
                            sceneObj.stringField("floor_id"),
                            dataObj.stringField("floor_id"),
                        ).orEmpty(),
                        floorLabel = firstNonBlank(
                            sceneObj.stringField("floor_label"),
                            dataObj.stringField("floor_label"),
                        ).orEmpty(),
                        worldMapImageUrl = resolveRelativeAssetUrl(baseUrl, worldMapRaw),
                        terrainStyle = firstNonBlank(
                            vectorMapObj?.stringField("terrain_style"),
                            dataObj.stringField("terrain_style"),
                        ).orEmpty().ifBlank { "coastal" },
                        virtualNodes = virtualNodes,
                        virtualRoutes = virtualRoutes,
                    ),
                )
            }
        }
    }

    private fun extractIndoorSpaces(container: JsonObject, baseUrl: String): List<IndoorSpaceLayout> {
        val rawSpaces = (container["indoor_spaces"] as? JsonArray)
            ?: (container["spaces"] as? JsonArray)
            ?: (container["indoor"] as? JsonObject)?.get("spaces") as? JsonArray
            ?: (container["world"] as? JsonObject)?.get("indoor_spaces") as? JsonArray

        if (rawSpaces != null) {
            val parsed = rawSpaces.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                parseSingleIndoorSpace(obj, idx, baseUrl)
            }
            if (parsed.isNotEmpty()) return parsed
        }

        // Support v2.3.0 compact `indoor_floors` object in `/api/state`
        val indoorFloorsObj = container["indoor_floors"] as? JsonObject
        if (indoorFloorsObj != null) {
            parseSingleIndoorSpace(indoorFloorsObj, 0, baseUrl)?.let { return listOf(it) }
        }

        val directRooms = extractRoomsArray(container["rooms"] as? JsonArray, vbW = null, vbH = null, floorId = "F1")
        if (directRooms.isNotEmpty()) {
            val backdrop = resolveRelativeAssetUrl(
                baseUrl,
                firstNonBlank(
                    container.stringField("backdrop_image_url"),
                    container.stringField("background_image_url"),
                ).orEmpty(),
            )
            return listOf(
                IndoorSpaceLayout(
                    id = "space_main",
                    name = firstNonBlank(container.stringField("place_name"), container.stringField("world_name")) ?: "室内空间",
                    backdropImageUrl = backdrop,
                    rooms = directRooms,
                    floors = listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = directRooms)),
                ),
            )
        }
        return emptyList()
    }

    private fun parseSingleIndoorSpace(
        obj: JsonObject,
        idx: Int,
        baseUrl: String,
    ): IndoorSpaceLayout? {
        val name = firstNonBlank(obj.stringField("name"), obj.stringField("title")) ?: "室内空间 ${idx + 1}"
        val id = firstNonBlank(obj.stringField("space_id"), obj.stringField("id")) ?: "space_$idx"
        val placeId = obj.stringField("place_id").orEmpty()
        val subtitle = obj.stringField("subtitle").orEmpty()
        val exteriorLabel = obj.stringField("exterior_label").orEmpty()
        val (vbW, vbH) = parseViewBox(obj["viewbox"])
        val aspectRatio = (vbW / vbH).coerceIn(1.0f, 1.85f)
        val backdropMode = obj.stringField("backdrop_mode")?.lowercase().orEmpty().ifBlank { "vector" }

        // Respect backdrop_mode strictly: vector mode renders crisp vector floorplan!
        val rawBackdrop = when (backdropMode) {
            "ai_art" -> firstNonBlank(
                obj.stringField("ai_backdrop_url"),
                obj.stringField("backdrop_image_url"),
            ).orEmpty()
            "custom_image" -> firstNonBlank(
                obj.stringField("custom_backdrop_url"),
                obj.stringField("backdrop_image_url"),
            ).orEmpty()
            "vector" -> ""
            else -> firstNonBlank(
                obj.stringField("backdrop_image_url"),
                obj.stringField("background_image_url"),
                obj.stringField("image_url"),
            ).orEmpty()
        }
        val backdrop = resolveRelativeAssetUrl(baseUrl, rawBackdrop)

        val floorsArr = obj["floors"] as? JsonArray
        val parsedFloors: List<IndoorFloorLayout> = if (floorsArr != null && floorsArr.isNotEmpty()) {
            floorsArr.mapIndexedNotNull { fIdx, fElem ->
                val fObj = fElem as? JsonObject ?: return@mapIndexedNotNull null
                val fid = firstNonBlank(fObj.stringField("floor_id"), fObj.stringField("id")) ?: "F${fIdx + 1}"
                val flabel = firstNonBlank(fObj.stringField("label"), fObj.stringField("name")) ?: "${fIdx + 1}层"
                val level = fObj.intField("level") ?: (fIdx + 1)
                val fRooms = extractRoomsArray(fObj["rooms"] as? JsonArray, vbW = vbW, vbH = vbH, floorId = fid)
                if (fRooms.isEmpty()) null else IndoorFloorLayout(
                    floorId = fid,
                    label = flabel,
                    level = level,
                    rooms = fRooms,
                )
            }
        } else {
            val flatRooms = extractRoomsArray(obj["rooms"] as? JsonArray, vbW = vbW, vbH = vbH, floorId = "F1")
            if (flatRooms.isEmpty()) emptyList()
            else listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = flatRooms))
        }

        val allRooms = parsedFloors.flatMap { it.rooms }
        if (allRooms.isEmpty() && backdrop.isBlank()) return null

        return IndoorSpaceLayout(
            id = id,
            name = name,
            backdropImageUrl = backdrop,
            rooms = parsedFloors.firstOrNull()?.rooms ?: allRooms,
            placeId = placeId,
            subtitle = subtitle,
            exteriorLabel = exteriorLabel,
            backdropMode = backdropMode,
            viewboxAspectRatio = aspectRatio,
            isMobileBase = obj.booleanField("is_mobile_base") == true,
            mobileBaseKind = obj.stringField("mobile_base_kind").orEmpty(),
            mobileBaseLabel = obj.stringField("mobile_base_label").orEmpty(),
            floors = parsedFloors,
            renderMode = firstNonBlank(obj.stringField("render_mode"), obj.stringField("renderMode")),
            layoutRev = obj.intField("layout_rev") ?: obj.intField("layoutRev"),
            houseStyle = firstNonBlank(obj.stringField("house_style"), obj.stringField("houseStyle")),
            palette = parseStringMap(obj["palette"]),
            lighting = parseLightingSpec(obj["lighting"]),
            voxels = parseVoxelLayer(obj["voxels"]),
        )
    }

    private fun parseStringMap(elem: JsonElement?): Map<String, String>? {
        val obj = elem as? JsonObject ?: return null
        val out = linkedMapOf<String, String>()
        for ((k, v) in obj) {
            val s = (v as? JsonPrimitive)?.contentOrNull?.trim()
            if (!s.isNullOrEmpty()) {
                out[k] = s
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun parseLightingSpec(elem: JsonElement?): IndoorLightingSpec? {
        val obj = elem as? JsonObject ?: return null
        return runCatching {
            json.decodeFromJsonElement(IndoorLightingSpec.serializer(), obj)
        }.getOrNull()
    }

    private fun parseVoxelLayer(elem: JsonElement?): IndoorVoxelLayer? {
        val obj = elem as? JsonObject ?: return null
        return runCatching {
            json.decodeFromJsonElement(IndoorVoxelLayer.serializer(), obj)
        }.getOrNull()
    }

    private fun parseViewBox(elem: JsonElement?): Pair<Float, Float> {
        val defaultPair = 640f to 440f
        if (elem == null) return defaultPair
        return when (elem) {
            is JsonArray -> {
                val w = (elem.getOrNull(2) as? JsonPrimitive)?.floatOrNull ?: 640f
                val h = (elem.getOrNull(3) as? JsonPrimitive)?.floatOrNull ?: 440f
                (if (w > 0f) w else 640f) to (if (h > 0f) h else 440f)
            }
            is JsonPrimitive -> {
                val parts = elem.content.trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
                if (parts.size >= 4 && parts[2] > 0f && parts[3] > 0f) {
                    parts[2] to parts[3]
                } else {
                    defaultPair
                }
            }
            else -> defaultPair
        }
    }

    private fun extractRoomsArray(
        arr: JsonArray?,
        vbW: Float?,
        vbH: Float?,
        floorId: String,
    ): List<IndoorRoomLayout> {
        if (arr == null) return emptyList()
        val raw = arr.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val name = firstNonBlank(obj.stringField("name"), obj.stringField("label")) ?: return@mapIndexedNotNull null
            val id = firstNonBlank(obj.stringField("room_id"), obj.stringField("id")) ?: "room_$idx"
            val kind = firstNonBlank(obj.stringField("kind"), obj.stringField("type")).orEmpty().ifBlank { "room" }
            val flooring = obj.stringField("flooring").orEmpty().ifBlank { defaultFlooringForKind(kind) }
            val desc = firstNonBlank(obj.stringField("description"), obj.stringField("subtitle"), obj.stringField("atmosphere")).orEmpty()
            val bounds = obj["bounds"] as? JsonArray
            val xVal = obj.floatField("x") ?: (bounds?.getOrNull(0) as? JsonPrimitive)?.floatOrNull
            val yVal = obj.floatField("y") ?: (bounds?.getOrNull(1) as? JsonPrimitive)?.floatOrNull
            val wVal = obj.floatField("w") ?: obj.floatField("width") ?: (bounds?.getOrNull(2) as? JsonPrimitive)?.floatOrNull
            val hVal = obj.floatField("h") ?: obj.floatField("height") ?: (bounds?.getOrNull(3) as? JsonPrimitive)?.floatOrNull

            val furnNames = mutableListOf<String>()
            val furnItems = mutableListOf<IndoorFurnitureItem>()
            (obj["furniture"] as? JsonArray)?.forEach { item ->
                when (item) {
                    is JsonPrimitive -> item.content.trim().takeIf { it.isNotEmpty() }?.let { furnNames.add(it) }
                    is JsonObject -> {
                        val fType = firstNonBlank(item.stringField("type"), item.stringField("kind")).orEmpty()
                        val fLabel = firstNonBlank(item.stringField("label"), item.stringField("name"), fType).orEmpty()
                        if (fLabel.isNotBlank()) furnNames.add(fLabel)
                        val fx = item.floatField("x")
                        val fy = item.floatField("y")
                        val fw = item.floatField("w") ?: item.floatField("width")
                        val fh = item.floatField("h") ?: item.floatField("height")
                        if (fx != null && fy != null && fw != null && fh != null && fw > 0f && fh > 0f) {
                            furnItems.add(
                                IndoorFurnitureItem(
                                    type = fType.lowercase(),
                                    label = fLabel,
                                    x = fx,
                                    y = fy,
                                    width = fw,
                                    height = fh,
                                    rotation = item.intField("rotation") ?: 0,
                                    itemId = firstNonBlank(
                                        item.stringField("item_id"),
                                        item.stringField("itemId"),
                                        item.stringField("id"),
                                    ),
                                    z = item.floatField("z"),
                                    elevation = item.floatField("elevation"),
                                    style = item.stringField("style"),
                                    surface = item.stringField("surface"),
                                    placedBy = firstNonBlank(
                                        item.stringField("placed_by"),
                                        item.stringField("placedBy"),
                                    ),
                                    updatedAt = firstNonBlank(
                                        item.stringField("updated_at"),
                                        item.stringField("updatedAt"),
                                    ),
                                    photoRef = firstNonBlank(
                                        item.stringField("photo_ref"),
                                        item.stringField("photoRef"),
                                    ),
                                    glbUrl = firstNonBlank(
                                        item.stringField("glb_url"),
                                        item.stringField("glbUrl"),
                                    ),
                                    lampOn = item.booleanField("lamp_on") ?: item.booleanField("lampOn"),
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }

            val doorways = buildList {
                (obj["doorways"] as? JsonArray)?.forEach { d ->
                    (d as? JsonObject)?.let { dObj ->
                        val dx = dObj.floatField("x")
                        val dy = dObj.floatField("y")
                        if (dx != null && dy != null) {
                            add(
                                IndoorDoorwaySpec(
                                    x = dx,
                                    y = dy,
                                    orientation = dObj.stringField("orientation").orEmpty().ifBlank { "right" },
                                    radiusNorm = dObj.floatField("radius") ?: 24f,
                                ),
                            )
                        }
                    }
                }
                if (isEmpty()) {
                    (obj["door"] as? JsonObject)?.let { dObj ->
                        val dx = dObj.floatField("x")
                        val dy = dObj.floatField("y")
                        if (dx != null && dy != null) {
                            add(
                                IndoorDoorwaySpec(
                                    x = dx,
                                    y = dy,
                                    orientation = dObj.stringField("orientation").orEmpty().ifBlank { "right" },
                                    radiusNorm = dObj.floatField("radius") ?: 24f,
                                ),
                            )
                        }
                    }
                }
            }

            val windows = (obj["windows"] as? JsonArray)?.mapNotNull { wElem ->
                val wObj = wElem as? JsonObject ?: return@mapNotNull null
                val wx = wObj.floatField("x") ?: return@mapNotNull null
                val wy = wObj.floatField("y") ?: return@mapNotNull null
                IndoorWindowSpec(
                    x = wx,
                    y = wy,
                    lengthNorm = wObj.floatField("w") ?: wObj.floatField("length") ?: 80f,
                    side = wObj.stringField("side").orEmpty().ifBlank { "top" },
                )
            }.orEmpty()

            IndoorRoomLayout(
                id = id,
                name = name,
                x = xVal ?: -1f,
                y = yVal ?: -1f,
                width = wVal ?: -1f,
                height = hVal ?: -1f,
                kind = kind,
                description = desc,
                furniture = furnNames,
                floorId = obj.stringField("floor_id").orEmpty().ifBlank { floorId },
                flooring = flooring,
                furnitureItems = furnItems,
                doorways = doorways,
                windows = windows,
                renderMode = firstNonBlank(obj.stringField("render_mode"), obj.stringField("renderMode")),
                layoutRev = obj.intField("layout_rev") ?: obj.intField("layoutRev"),
                houseStyle = firstNonBlank(obj.stringField("house_style"), obj.stringField("houseStyle")),
                wallMaterial = firstNonBlank(obj.stringField("wall_material"), obj.stringField("wallMaterial")),
                palette = parseStringMap(obj["palette"]),
                lighting = parseLightingSpec(obj["lighting"]),
                voxels = parseVoxelLayer(obj["voxels"]),
            )
        }
        if (raw.isEmpty()) return emptyList()

        val maxX = raw.maxOf { it.x + it.width }
        val maxY = raw.maxOf { it.y + it.height }
        val maxCoord = maxOf(maxX, maxY)
        val needsGridLayout = raw.any { it.x < 0f || it.y < 0f || it.width <= 0f || it.height <= 0f }

        return if (needsGridLayout) {
            val cols = if (raw.size <= 4) 2 else 3
            val rows = (raw.size + cols - 1) / cols
            val cellW = 0.92f / cols
            val cellH = 0.90f / rows
            raw.mapIndexed { i, room ->
                val col = i % cols
                val row = i / cols
                room.copy(
                    x = 0.04f + col * cellW,
                    y = 0.05f + row * cellH,
                    width = (cellW - 0.02f).coerceAtLeast(0.18f),
                    height = (cellH - 0.03f).coerceAtLeast(0.20f),
                    furnitureItems = emptyList(),
                    doorways = emptyList(),
                    windows = emptyList(),
                )
            }
        } else if (maxCoord > 1.05f) {
            // Normalize cleanly by viewBox (e.g. 640 x 440) when coordinates exceed [0, 1]
            val scaleX = when {
                vbW != null && vbW > 10f && maxX <= vbW * 1.15f -> vbW
                maxCoord <= 100f -> 100f
                else -> maxX.coerceAtLeast(1f)
            }
            val scaleY = when {
                vbH != null && vbH > 10f && maxY <= vbH * 1.15f -> vbH
                maxCoord <= 100f -> 100f
                else -> maxY.coerceAtLeast(1f)
            }
            raw.map { r ->
                r.copy(
                    x = (r.x / scaleX).coerceIn(0f, 0.95f),
                    y = (r.y / scaleY).coerceIn(0f, 0.95f),
                    width = (r.width / scaleX).coerceIn(0.08f, 1f),
                    height = (r.height / scaleY).coerceIn(0.08f, 1f),
                    furnitureItems = r.furnitureItems.map { f ->
                        f.copy(
                            x = (f.x / scaleX).coerceIn(0f, 1f),
                            y = (f.y / scaleY).coerceIn(0f, 1f),
                            width = (f.width / scaleX).coerceIn(0.01f, 1f),
                            height = (f.height / scaleY).coerceIn(0.01f, 1f),
                        )
                    },
                    doorways = r.doorways.map { d ->
                        val refScale = minOf(scaleX, scaleY)
                        d.copy(
                            x = (d.x / scaleX).coerceIn(0f, 1f),
                            y = (d.y / scaleY).coerceIn(0f, 1f),
                            radiusNorm = (d.radiusNorm / refScale).coerceIn(0.02f, 0.14f),
                        )
                    },
                    windows = r.windows.map { w ->
                        val axisScale = if (w.side == "left" || w.side == "right") scaleY else scaleX
                        w.copy(
                            x = (w.x / scaleX).coerceIn(0f, 1f),
                            y = (w.y / scaleY).coerceIn(0f, 1f),
                            lengthNorm = (w.lengthNorm / axisScale).coerceIn(0.03f, 0.5f),
                        )
                    },
                )
            }
        } else {
            raw
        }
    }

    private fun extractVirtualNodes(
        dataObj: JsonObject,
        worldObj: JsonObject?,
        currentPlaceId: String,
    ): List<VirtualWorldNode> {
        // 1. Prefer v2.3.0 explicit `nodes` array in `/api/state` or `/api/bootstrap`
        val rawNodes = (dataObj["nodes"] as? JsonArray)
        if (rawNodes != null && rawNodes.isNotEmpty()) {
            return rawNodes.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                val pid = firstNonBlank(obj.stringField("place_id"), obj.stringField("id")) ?: "node_$idx"
                val name = firstNonBlank(obj.stringField("name"), obj.stringField("label")) ?: return@mapIndexedNotNull null
                val x = (obj.floatField("x_pct") ?: obj.floatField("canvas_x") ?: 0.5f).coerceIn(0.04f, 0.96f)
                val y = (obj.floatField("y_pct") ?: obj.floatField("canvas_y") ?: 0.5f).coerceIn(0.06f, 0.94f)
                val fog = obj.stringField("fog_state").orEmpty().ifBlank {
                    if (obj.booleanField("discovered") == false) "unknown" else "discovered"
                }
                VirtualWorldNode(
                    placeId = pid,
                    name = name,
                    city = obj.stringField("city").orEmpty(),
                    kind = obj.stringField("kind").orEmpty().ifBlank { "landmark" },
                    xPct = x,
                    yPct = y,
                    fogState = fog,
                    discovered = obj.booleanField("discovered") ?: (fog != "unknown"),
                    isHome = obj.booleanField("is_home") == true,
                    isCurrent = obj.booleanField("is_current") == true || (currentPlaceId.isNotBlank() && pid == currentPlaceId),
                    indoorSpaceId = obj.stringField("indoor_space_id").orEmpty(),
                    summary = firstNonBlank(obj.stringField("summary"), obj.stringField("description")).orEmpty(),
                )
            }
        }

        // 2. Fallback to `places` array + `world.vector_map.anchors` + `world.discovered_place_ids`
        val places = dataObj["places"] as? JsonArray ?: return emptyList()
        val anchors = (worldObj?.get("vector_map") as? JsonObject)?.get("anchors") as? JsonObject
        val discoveredSet = (worldObj?.get("discovered_place_ids") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.toSet()
            .orEmpty()
        val familiarity = worldObj?.stringField("world_familiarity").orEmpty()
        return places.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val pid = firstNonBlank(obj.stringField("place_id"), obj.stringField("id")) ?: "place_$idx"
            val name = firstNonBlank(obj.stringField("name"), obj.stringField("label")) ?: return@mapIndexedNotNull null
            val anchorArr = anchors?.get(pid) as? JsonArray
            val x = ((anchorArr?.getOrNull(0) as? JsonPrimitive)?.floatOrNull
                ?: obj.floatField("canvas_x")
                ?: obj.floatField("x_pct")
                ?: (0.2f + (idx % 4) * 0.2f)).coerceIn(0.05f, 0.95f)
            val y = ((anchorArr?.getOrNull(1) as? JsonPrimitive)?.floatOrNull
                ?: obj.floatField("canvas_y")
                ?: obj.floatField("y_pct")
                ?: (0.25f + (idx / 4) * 0.25f)).coerceIn(0.08f, 0.92f)
            val isDisc = familiarity != "fog_explore" || pid == currentPlaceId || pid in discoveredSet
            VirtualWorldNode(
                placeId = pid,
                name = name,
                city = obj.stringField("city").orEmpty(),
                kind = obj.stringField("kind").orEmpty().ifBlank { "landmark" },
                xPct = x,
                yPct = y,
                fogState = if (isDisc) "discovered" else "unknown",
                discovered = isDisc,
                isHome = obj.stringField("kind").equals("home", ignoreCase = true),
                isCurrent = currentPlaceId.isNotBlank() && pid == currentPlaceId,
                indoorSpaceId = obj.stringField("indoor_space_id").orEmpty(),
                summary = firstNonBlank(obj.stringField("summary"), obj.stringField("description")).orEmpty(),
            )
        }
    }

    private fun extractVirtualRoutes(
        dataObj: JsonObject,
        vectorMapObj: JsonObject?,
    ): List<VirtualWorldRoute> {
        val rawRoutes = (dataObj["routes"] as? JsonArray)
            ?: (dataObj["edges"] as? JsonArray)
            ?: (vectorMapObj?.get("routes") as? JsonArray)
            ?: return emptyList()
        return rawRoutes.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val fromId = firstNonBlank(obj.stringField("from_place_id"), obj.stringField("from")).orEmpty()
            val toId = firstNonBlank(obj.stringField("to_place_id"), obj.stringField("to")).orEmpty()
            if (fromId.isBlank() || toId.isBlank()) return@mapIndexedNotNull null
            VirtualWorldRoute(
                edgeId = firstNonBlank(obj.stringField("edge_id"), obj.stringField("id")) ?: "edge_$idx",
                fromPlaceId = fromId,
                toPlaceId = toId,
                mode = obj.stringField("mode").orEmpty().ifBlank { "walk" },
                durationMinutes = obj.intField("duration_minutes") ?: 0,
                label = obj.stringField("label").orEmpty(),
            )
        }
    }

    private fun defaultFlooringForKind(kind: String): String = when (kind.lowercase()) {
        "music", "study" -> "herringbone"
        "balcony", "courtyard", "alchemy", "observatory" -> "slate_tile"
        "kitchen", "hallway" -> "terrazzo"
        "tea" -> "tatami"
        else -> "oak_plank"
    }

    private fun resolveRelativeAssetUrl(baseUrl: String, raw: String): String {
        var clean = raw.trim()
        if (clean.isEmpty()) return ""
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return clean
        }
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) return ""
        while (clean.startsWith("./")) {
            clean = clean.removePrefix("./")
        }
        return when {
            clean.startsWith("/map/") -> "$cleanBase$clean"
            clean.startsWith("/") -> "$cleanBase/map$clean"
            else -> "$cleanBase/map/$clean"
        }
    }

    private fun extractActions(elem: JsonElement?): List<SceneAction> {
        val array = elem as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject
            val command = obj?.stringField("action") ?: (item as? JsonPrimitive)?.contentOrNull
                ?: return@mapNotNull null
            val label = firstNonBlank(obj?.stringField("label"), obj?.stringField("title"), obj?.stringField("name"))
                ?: when (command) {
                    "join" -> "加入陪伴"
                    "observe" -> "切换旁观"
                    "leave" -> "离开陪伴"
                    "set_mood" -> "设置心情"
                    else -> return@mapNotNull null
                }
            SceneAction(command, label, obj?.stringField("mood")).takeIf { it.supported }
        }.distinct()
    }

    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.booleanField(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.doubleField(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.floatField(key: String): Float? =
        (this[key] as? JsonPrimitive)?.floatOrNull

    private fun JsonObject.intField(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }

    private fun roundToSixDecimals(value: Double): Double =
        round(value * 1_000_000.0) / 1_000_000.0

    // endregion

    companion object {
        const val LONG_REQUEST_READ_TIMEOUT_SEC = 90L
        const val ROOM_CREATE_READ_TIMEOUT_SEC = LONG_REQUEST_READ_TIMEOUT_SEC
        const val LEGACY_MOBILE_PREFIX = "/astrbot_plugin_reality_companion/mobile"
        private const val LEGACY_BOOTSTRAP_CACHE_TTL_MS = 10L * 60_000L
        private val MOBILE_BUNDLE_SENTINEL_KEYS = setOf(
            "revision",
            "etag",
            "snapshot",
            "scene_snapshot",
            "scene",
            "state",
            "bootstrap",
            "indoor_summary",
            "weather",
            "recent_memories_pins",
            "indoor_spaces",
            "nodes",
            "world",
            "world_name",
            "place_name",
            "city",
        )
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val V2_ONLY_404_PATHS = setOf(
            "/companion/presence",
            "/auth/pair",
            "/auth/refresh",
            "/auth/qr-redeem",
            "/auth/devices",
            "/auth/revoke",
            "/moment",
            "/room/invite",
            "/room/join",
            "/travel/event",
            "/travel/plan",
            "/device/life-signals",
        )
    }
}
