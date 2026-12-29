package com.companion.space.core.network

import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DeviceActivityRequest
import com.companion.space.core.model.DeviceActivitySnapshot
import com.companion.space.core.model.DeviceStatusRequest
import com.companion.space.core.model.DeviceStatusSnapshot
import com.companion.space.core.model.ExtensionsCatalogData
import com.companion.space.core.model.GameRoomCreateRequest
import com.companion.space.core.model.GatewayHealthData
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HealthSnapshotUploadReceipt
import com.companion.space.core.model.HealthSnapshotUploadRequest
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalPushResponse
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.MapSceneState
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
import com.companion.space.core.model.SceneReply
import com.companion.space.core.model.ScreenHeartbeatRequest
import com.companion.space.core.model.TelemetryUploadRequest
import com.companion.space.core.model.TravelEventResponse
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TripPlan
import com.companion.space.core.model.TripPlanRecord
import com.companion.space.core.preferences.ServerCapabilityCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class PersonaInfo(
    val roleName: String = "伙伴",
    val source: String = "",
    val avatarUrl: String = "",
    val avatarVersion: String = "",
)

/**
 * Slim singleton facade over the four domain-partitioned Reality Mobile Gateway APIs:
 * - [auth]: health probe, pairing, QR redemption, token refresh, paired device management
 * - [companion]: status, persona, presence, location, device/health/life signals, travel, moments
 * - [together]: screen heartbeats, voice/watch/game rooms, invites/joins/teardown, novel import
 * - [map]: map health, ETag mobile-bundle & legacy fallback, scene chat, presence actions
 *
 * Preserves 100% source & binary compatibility for all existing callers while keeping each
 * domain API cohesive and independently maintainable.
 */
@Singleton
class GatewayApiClient(
    okHttpClient: OkHttpClient,
    json: Json,
    ioDispatcher: CoroutineDispatcher,
    capabilityCache: ServerCapabilityCache? = null,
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

    private val executor = GatewayHttpExecutor(
        okHttpClient = okHttpClient,
        json = json,
        ioDispatcher = ioDispatcher,
        capabilityCache = capabilityCache,
    )

    val auth: AuthGatewayApi = AuthGatewayApi(executor)
    val companion: CompanionGatewayApi = CompanionGatewayApi(executor)
    val together: TogetherGatewayApi = TogetherGatewayApi(executor)
    val map: MapGatewayApi = MapGatewayApi(executor)

    internal val longRequestClient: OkHttpClient
        get() = executor.longRequestClient

    /** Backwards-compatible alias for [longRequestClient]. */
    internal val roomCreationClient: OkHttpClient
        get() = executor.longRequestClient

    internal val fastProbeClient: OkHttpClient
        get() = executor.fastProbeClient

    // region Health & Auth

    suspend fun fetchHealth(
        baseUrl: String,
        fastProbe: Boolean = false,
        updateCache: Boolean = true,
    ): GatewayResult<GatewayHealthData> = auth.fetchHealth(baseUrl, fastProbe, updateCache)

    suspend fun pair(
        baseUrl: String,
        pairingToken: String,
        request: PairRequest,
        preferAuthAlias: Boolean = false,
    ): GatewayResult<AuthSessionData> = auth.pair(baseUrl, pairingToken, request, preferAuthAlias)

    suspend fun redeemQr(
        baseUrl: String,
        request: QrRedeemRequest,
    ): GatewayResult<AuthSessionData> = auth.redeemQr(baseUrl, request)

    suspend fun refreshSession(
        baseUrl: String,
        request: RefreshTokenRequest,
    ): GatewayResult<AuthSessionData> = auth.refreshSession(baseUrl, request)

    suspend fun listPairedDevices(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<List<PairedDeviceInfo>> = auth.listPairedDevices(baseUrl, sessionToken)

    suspend fun revokeDevice(
        baseUrl: String,
        sessionToken: String,
        deviceId: String,
    ): GatewayResult<Boolean> = auth.revokeDevice(baseUrl, sessionToken, deviceId)

    suspend fun closeSession(
        baseUrl: String,
        sessionToken: String,
        revokeRefresh: Boolean = true,
    ): GatewayResult<Boolean> = auth.closeSession(baseUrl, sessionToken, revokeRefresh)

    // endregion

    // region Companion Status, Signals, Travel & Moments

    suspend fun fetchStatus(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<GatewayStatusData> = companion.fetchStatus(baseUrl, sessionToken)

    suspend fun fetchExtensions(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<ExtensionsCatalogData?> = companion.fetchExtensions(baseUrl, sessionToken)

    suspend fun fetchPersona(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<PersonaInfo> = companion.fetchPersona(baseUrl, sessionToken)

    suspend fun updatePersona(
        baseUrl: String,
        sessionToken: String,
        alias: String,
    ): GatewayResult<String> = companion.updatePersona(baseUrl, sessionToken, alias)

    suspend fun fetchCompanionPresence(
        baseUrl: String,
        sessionToken: String,
        cachedStatus: GatewayStatusData? = null,
    ): GatewayResult<CompanionPresence> = companion.fetchCompanionPresence(baseUrl, sessionToken, cachedStatus)

    suspend fun uploadLocation(
        baseUrl: String,
        sessionToken: String,
        request: LocationUploadRequest,
    ): GatewayResult<LocationSnapshot> = companion.uploadLocation(baseUrl, sessionToken, request)

    suspend fun sendLocationHeartbeat(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<LocationSnapshot> = companion.sendLocationHeartbeat(baseUrl, sessionToken)

    suspend fun revokeLocation(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<Boolean> = companion.revokeLocation(baseUrl, sessionToken)

    suspend fun uploadDeviceStatus(
        baseUrl: String,
        sessionToken: String,
        request: DeviceStatusRequest,
    ): GatewayResult<DeviceStatusSnapshot> = companion.uploadDeviceStatus(baseUrl, sessionToken, request)

    suspend fun uploadDeviceActivity(
        baseUrl: String,
        sessionToken: String,
        request: DeviceActivityRequest,
    ): GatewayResult<DeviceActivitySnapshot> = companion.uploadDeviceActivity(baseUrl, sessionToken, request)

    suspend fun uploadTelemetry(
        baseUrl: String,
        sessionToken: String,
        request: TelemetryUploadRequest,
    ): GatewayResult<Boolean> = companion.uploadTelemetry(baseUrl, sessionToken, request)

    suspend fun uploadHealthSnapshot(
        baseUrl: String,
        sessionToken: String,
        request: HealthSnapshotUploadRequest,
    ): GatewayResult<HealthSnapshotUploadReceipt> = companion.uploadHealthSnapshot(baseUrl, sessionToken, request)

    suspend fun fetchMemorySummary(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<CompanionMemorySummary?> = companion.fetchMemorySummary(baseUrl, sessionToken)

    suspend fun uploadLifeSignals(
        baseUrl: String,
        sessionToken: String,
        request: LifeSignalBatchRequest,
    ): GatewayResult<LifeSignalPushResponse> = companion.uploadLifeSignals(baseUrl, sessionToken, request)

    suspend fun clearDrivingQuiet(
        baseUrl: String,
        sessionToken: String,
        capturedAt: Double,
    ): GatewayResult<LifeSignalPushResponse> = companion.clearDrivingQuiet(baseUrl, sessionToken, capturedAt)

    suspend fun uploadTravelEvent(
        baseUrl: String,
        sessionToken: String,
        request: TravelEventUploadRequest,
    ): GatewayResult<TravelEventResponse> = companion.uploadTravelEvent(baseUrl, sessionToken, request)

    suspend fun fetchTravelPlan(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<TripPlan?> = companion.fetchTravelPlan(baseUrl, sessionToken)

    suspend fun readTravelPlan(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<TripPlanRecord> = companion.readTravelPlan(baseUrl, sessionToken)

    suspend fun changeTravelPlan(
        baseUrl: String,
        sessionToken: String,
        plan: TripPlan?,
        planId: String,
        revision: Long,
        requestId: String,
    ): GatewayResult<TripPlanRecord> = companion.changeTravelPlan(baseUrl, sessionToken, plan, planId, revision, requestId)

    suspend fun saveTravelPlan(
        baseUrl: String,
        sessionToken: String,
        plan: TripPlan,
    ): GatewayResult<TripPlan> = companion.saveTravelPlan(baseUrl, sessionToken, plan)

    suspend fun deleteTravelPlan(
        baseUrl: String,
        sessionToken: String,
        planId: String? = null,
    ): GatewayResult<Boolean> = companion.deleteTravelPlan(baseUrl, sessionToken, planId)

    suspend fun uploadMoment(
        baseUrl: String,
        sessionToken: String,
        request: MomentUploadRequest,
    ): GatewayResult<MomentUploadResult> = companion.uploadMoment(baseUrl, sessionToken, request)

    suspend fun fetchMomentReceipt(
        baseUrl: String,
        sessionToken: String,
        key: String,
    ): GatewayResult<MomentUploadResult> = companion.fetchMomentReceipt(baseUrl, sessionToken, key)

    suspend fun invokeExtensionAction(
        baseUrl: String,
        sessionToken: String,
        namespace: String,
        action: String,
        payload: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.buildJsonObject {},
    ): GatewayResult<kotlinx.serialization.json.JsonObject> =
        companion.invokeExtensionAction(baseUrl, sessionToken, namespace, action, payload)

    // endregion

    // region Together Rooms & Novel Import

    suspend fun sendScreenHeartbeat(
        baseUrl: String,
        sessionToken: String,
        request: ScreenHeartbeatRequest,
    ): GatewayResult<Boolean> = together.sendScreenHeartbeat(baseUrl, sessionToken, request)

    suspend fun prepareRooms(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<RoomPrepareResult> = together.prepareRooms(baseUrl, sessionToken)

    suspend fun createRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomCreateRequest,
    ): GatewayResult<RoomCreateResult> = together.createRoom(baseUrl, sessionToken, request)

    suspend fun createGameRoom(
        baseUrl: String,
        sessionToken: String,
        request: GameRoomCreateRequest,
    ): GatewayResult<RoomCreateResult> = together.createGameRoom(baseUrl, sessionToken, request)

    suspend fun rematchGameRoom(
        baseUrl: String,
        sessionToken: String,
        roomId: String,
        requestId: String,
        gameType: String = "",
        side: String? = null,
        difficulty: String? = null,
        force: Boolean = false,
    ): GatewayResult<RoomCreateResult> =
        together.rematchGameRoom(baseUrl, sessionToken, roomId, requestId, gameType, side, difficulty, force)

    suspend fun closeNativeGameRoom(
        roomUrl: String,
        sessionToken: String? = null,
        visitorToken: String? = null,
    ): GatewayResult<Boolean> = together.closeNativeGameRoom(roomUrl, sessionToken, visitorToken)

    suspend fun leaveGameRoom(
        baseUrl: String,
        sessionToken: String,
        roomId: String,
        visitorToken: String? = null,
        reason: String = "mobile_exit",
    ): GatewayResult<Boolean> = together.leaveGameRoom(baseUrl, sessionToken, roomId, visitorToken, reason)

    suspend fun inviteRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomInviteRequest,
    ): GatewayResult<RoomInviteResult> = together.inviteRoom(baseUrl, sessionToken, request)

    suspend fun joinRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomJoinRequest,
    ): GatewayResult<RoomCreateResult> = together.joinRoom(baseUrl, sessionToken, request)

    suspend fun importNovelToTogether(
        baseUrl: String,
        sessionToken: String,
        roomId: String,
        resumeToken: String,
        fileName: String,
        bytes: ByteArray,
    ): GatewayResult<String> = together.importNovelToTogether(baseUrl, sessionToken, roomId, resumeToken, fileName, bytes)

    // endregion

    // region Companion Map

    fun clearMapBundleCache(baseUrl: String? = null) = map.clearMapBundleCache(baseUrl)

    fun invalidateMapTopologyCache(baseUrl: String? = null) = map.invalidateMapTopologyCache(baseUrl)

    suspend fun fetchMapHealth(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<Boolean> = map.fetchMapHealth(baseUrl, sessionToken)

    suspend fun fetchMapScene(
        baseUrl: String,
        sessionToken: String,
        lite: Boolean = false,
    ): GatewayResult<MapSceneState> = map.fetchMapScene(baseUrl, sessionToken, lite)

    suspend fun sendMapSceneChat(
        baseUrl: String,
        sessionToken: String,
        message: String,
        scene: MapSceneState? = null,
        requestId: String = UUID.randomUUID().toString(),
    ): GatewayResult<SceneReply> = map.sendMapSceneChat(baseUrl, sessionToken, message, scene, requestId)

    suspend fun triggerMapPresenceAction(
        baseUrl: String,
        sessionToken: String,
        action: String,
        roomId: String? = null,
        placeId: String? = null,
        mood: String? = null,
        scene: MapSceneState? = null,
    ): GatewayResult<MapSceneState> = map.triggerMapPresenceAction(baseUrl, sessionToken, action, roomId, placeId, mood, scene)

    suspend fun sendWindowMicroInteraction(
        baseUrl: String,
        sessionToken: String,
        interaction: com.companion.space.core.model.WindowMicroInteraction,
        note: String = "",
        scene: MapSceneState? = null,
    ): GatewayResult<String> = map.sendWindowMicroInteraction(baseUrl, sessionToken, interaction, note, scene)

    suspend fun fetchMapPostcards(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<List<com.companion.space.core.model.PostcardMemoryItem>> = map.fetchMapPostcards(baseUrl, sessionToken)

    suspend fun fetchMapPostcardsWidget(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<com.companion.space.core.model.MapPostcardWidgetPayload> = map.fetchMapPostcardsWidget(baseUrl, sessionToken)

    suspend fun fetchMapWindowNow(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<com.companion.space.core.model.MapWindowNowSnapshot> = map.fetchMapWindowNow(baseUrl, sessionToken)

    suspend fun fetchMapStepsFogProgress(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<com.companion.space.core.model.TourFogProgressSummary?> = map.fetchMapStepsFogProgress(baseUrl, sessionToken)

    suspend fun syncMapSteps(
        baseUrl: String,
        sessionToken: String,
        dailySteps: Int,
        dateKey: String = "",
    ): GatewayResult<com.companion.space.core.model.TourFogProgressSummary?> = map.syncMapSteps(baseUrl, sessionToken, dailySteps, dateKey)

    suspend fun fetchDualCityResonance(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<com.companion.space.core.model.DualCityResonanceBadge?> = map.fetchDualCityResonance(baseUrl, sessionToken)

    suspend fun fetchMapStoryArc(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<com.companion.space.core.model.MapStoryArc?> = map.fetchMapStoryArc(baseUrl, sessionToken)

    suspend fun claimHistoricalFootprints(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<Int> = map.claimHistoricalFootprints(baseUrl, sessionToken)

    internal fun hasInlineBootstrapGeometry(rawBody: String): Boolean =
        map.decoder.hasInlineBootstrapGeometry(rawBody)

    internal fun extractBundleTopologyVersion(
        rawBody: String,
        decodedScene: MapSceneState? = null,
    ): String = map.decoder.extractBundleTopologyVersion(rawBody, decodedScene)

    internal fun shouldRefreshBootstrapTopology(
        cachedTopology: String,
        incomingTopology: String,
        cachedEtag: String,
        incomingEtag: String,
    ): Boolean = map.decoder.shouldRefreshBootstrapTopology(cachedTopology, incomingTopology, cachedEtag, incomingEtag)

    // endregion

    companion object {
        const val LONG_REQUEST_READ_TIMEOUT_SEC = GatewayHttpExecutor.LONG_REQUEST_READ_TIMEOUT_SEC
        const val ROOM_CREATE_READ_TIMEOUT_SEC = LONG_REQUEST_READ_TIMEOUT_SEC
        const val LEGACY_MOBILE_PREFIX = GatewayHttpExecutor.LEGACY_MOBILE_PREFIX
    }
}
