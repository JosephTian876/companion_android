package com.companion.space.core.network

import com.companion.space.core.model.GameRoomCreateRequest
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.RoomCreateRequest
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.RoomInviteRequest
import com.companion.space.core.model.RoomInviteResult
import com.companion.space.core.model.RoomJoinRequest
import com.companion.space.core.model.RoomPrepareResult
import com.companion.space.core.model.ScreenHeartbeatRequest
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.TrustedAuthOriginTag
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.ui.components.SafeWebViewOriginGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.coroutines.resume

/**
 * Domain API for Together rooms (voice call, watch-together, novel reader, board games),
 * screen heartbeats, room invites/joins/teardown, and multipart novel uploads.
 */
class TogetherGatewayApi internal constructor(
    private val executor: GatewayHttpExecutor,
) {

    suspend fun sendScreenHeartbeat(
        baseUrl: String,
        sessionToken: String,
        request: ScreenHeartbeatRequest,
    ): GatewayResult<Boolean> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/screen/heartbeat",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        raw.decodeOkBoolean()
    }

    suspend fun prepareRooms(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<RoomPrepareResult> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/prepare",
            method = "POST",
            authToken = sessionToken,
            bodyJson = "{}",
        )
        raw.decodeEnvelopeData(RoomPrepareResult.serializer())
    }

    suspend fun createRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomCreateRequest,
    ): GatewayResult<RoomCreateResult> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/create",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        raw.decodeEnvelopeData(RoomCreateResult.serializer())
    }

    suspend fun createGameRoom(
        baseUrl: String,
        sessionToken: String,
        request: GameRoomCreateRequest,
    ): GatewayResult<RoomCreateResult> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/game/room/create",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        raw.decodeEnvelopeData(RoomCreateResult.serializer())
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
        side: String? = null,
        difficulty: String? = null,
        force: Boolean = false,
    ): GatewayResult<RoomCreateResult> = with(executor) {
        val cleanRoomId = roomId.trim()
        if (cleanRoomId.isBlank()) {
            return@with GatewayResult.Error("房间编号无效", httpCode = 404)
        }
        val bodyObj = buildJsonObject {
            if (requestId.isNotBlank()) put("request_id", requestId)
            if (gameType.isNotBlank()) put("game_type", gameType)
            if (!side.isNullOrBlank()) put("side", side.trim())
            if (!difficulty.isNullOrBlank()) put("difficulty", difficulty.trim())
            put("force", force)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/game/room/$cleanRoomId/rematch",
            method = "POST",
            authToken = sessionToken,
            bodyJson = bodyObj.toString(),
            clientOverride = longRequestClient,
        )
        raw.decodeEnvelopeData(RoomCreateResult.serializer())
    }

    /**
     * Best-effort non-blocking close/leave notification for both V2 native game rooms
     * (`/native/<token>` -> `POST /api/native/<token>/action`) and upstream v0.5.1+ / v0.20.0 rooms
     * (`/room/<token>` -> `POST /api/room/<token>/leave` with `"release": true`), freeing
     * `max_private_rooms: 1` immediately. Never throws; uses `fastProbeClient`.
     */
    suspend fun closeNativeGameRoom(
        roomUrl: String,
        sessionToken: String? = null,
        visitorToken: String? = null,
    ): GatewayResult<Boolean> = withContext(executor.ioDispatcher) {
        with(executor) {
            val trimmed = roomUrl.trim()
            if (trimmed.isBlank()) return@withContext GatewayResult.Success(true)
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: return@withContext GatewayResult.Success(true)
            val scheme = uri.scheme?.lowercase() ?: return@withContext GatewayResult.Success(true)
            val authority = uri.rawAuthority?.takeIf { it.isNotBlank() }
                ?: return@withContext GatewayResult.Success(true)
            val origin = "$scheme://$authority"
            val endpoints = GameRoomBridge.resolveRoomTeardownEndpoints(trimmed, visitorToken)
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
                if (raw !is GatewayHttpExecutor.RawResponse.Http || (raw.code != 404 && raw.code != 405)) {
                    return@withContext parsed
                }
            }
            lastResult
        }
    }

    /**
     * Belt-and-suspenders authenticated gateway room teardown (`POST /game/room/{room_id}/leave`).
     * Notifies the companion gateway directly so `activity.interaction` (`phase="end"`) is emitted
     * immediately even if the direct room proxy `/api/room/{token}/leave` fails or routes externally.
     * Uses `fastProbeClient` and never throws.
     */
    suspend fun leaveGameRoom(
        baseUrl: String,
        sessionToken: String,
        roomId: String,
        visitorToken: String? = null,
        reason: String = "mobile_exit",
    ): GatewayResult<Boolean> = with(executor) {
        val cleanBase = baseUrl.trim()
        val cleanToken = sessionToken.trim()
        val cleanRoomId = roomId.trim()
        if (cleanBase.isBlank() || cleanToken.isBlank() || cleanRoomId.isBlank()) {
            return@with GatewayResult.Success(true)
        }
        val encodedRoomId = URLEncoder.encode(cleanRoomId, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        val bodyObj = buildJsonObject {
            put("room_id", cleanRoomId)
            put("release", true)
            if (reason.isNotBlank()) put("reason", reason.trim())
            visitorToken?.trim()?.takeIf { it.isNotEmpty() }?.let { put("visitor_token", it) }
        }
        val raw = executeJson(
            baseUrl = cleanBase,
            path = "/game/room/$encodedRoomId/leave",
            method = "POST",
            authToken = cleanToken,
            bodyJson = bodyObj.toString(),
            clientOverride = fastProbeClient,
        )
        raw.decodeOkBoolean()
    }

    suspend fun inviteRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomInviteRequest,
    ): GatewayResult<RoomInviteResult> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/invite",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        raw.decodeEnvelopeData(RoomInviteResult.serializer())
    }

    suspend fun joinRoom(
        baseUrl: String,
        sessionToken: String,
        request: RoomJoinRequest,
    ): GatewayResult<RoomCreateResult> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/room/join",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
            clientOverride = longRequestClient,
        )
        raw.decodeEnvelopeData(RoomCreateResult.serializer())
    }

    suspend fun importNovelToTogether(
        baseUrl: String,
        sessionToken: String,
        roomId: String,
        resumeToken: String,
        fileName: String,
        bytes: ByteArray,
    ): GatewayResult<String> = withContext(executor.ioDispatcher) {
        with(executor) {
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

                val raw = suspendCancellableCoroutine<GatewayHttpExecutor.RawResponse> { cont ->
                    val call = longRequestClient.newBuilder().followRedirects(false).build().newCall(requestBuilder.build())
                    cont.invokeOnCancellation {
                        runCatching { call.cancel() }
                    }
                    call.enqueue(
                        object : Callback {
                            override fun onFailure(call: Call, e: IOException) {
                                if (cont.isActive) {
                                    cont.resume(GatewayHttpExecutor.RawResponse.Failure(e, targetUrl = url))
                                }
                            }

                            override fun onResponse(call: Call, response: Response) {
                                val result = try {
                                    response.use { resp ->
                                        GatewayHttpExecutor.RawResponse.Http(resp.code, resp.body?.string().orEmpty())
                                    }
                                } catch (t: Throwable) {
                                    GatewayHttpExecutor.RawResponse.Failure(t, targetUrl = url)
                                }
                                if (cont.isActive) {
                                    cont.resume(result)
                                }
                            }
                        },
                    )
                }
                if (raw is GatewayHttpExecutor.RawResponse.Failure) return@withContext raw.toError()
                raw as GatewayHttpExecutor.RawResponse.Http
                val root = raw.parseJsonObjectOrError() ?: return@withContext raw.toHttpError("书架未返回有效回执")
                if (!raw.isEnvelopeOk(root)) return@withContext raw.toEnvelopeError(root)
                val data = root["data"] as? JsonObject ?: root
                val book = data["book"] as? JsonObject ?: data
                val id = book.stringField("id") ?: book.stringField("book_id")
                if (id == null) GatewayResult.Error("小屋未确认书号，请先核对书架", uncertain = true)
                else GatewayResult.Success(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                GatewayResult.Error(message = NetworkErrorFormatter.toUserMessage(t, baseUrl))
            }
        }
    }
}
