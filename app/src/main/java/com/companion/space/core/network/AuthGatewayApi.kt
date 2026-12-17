package com.companion.space.core.network

import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.GatewayHealthData
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.PairRequest
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.QrRedeemRequest
import com.companion.space.core.model.RefreshTokenRequest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Domain API for gateway health probing, device pairing, QR redemption,
 * token refresh, and paired-device session management.
 */
class AuthGatewayApi internal constructor(
    private val executor: GatewayHttpExecutor,
) {

    suspend fun fetchHealth(
        baseUrl: String,
        fastProbe: Boolean = false,
        updateCache: Boolean = true,
    ): GatewayResult<GatewayHealthData> = with(executor) {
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
        decoded
    }

    suspend fun pair(
        baseUrl: String,
        pairingToken: String,
        request: PairRequest,
        preferAuthAlias: Boolean = false,
    ): GatewayResult<AuthSessionData> = with(executor) {
        val body = json.encodeToString(request)
        if (preferAuthAlias) {
            val v2Attempt = executeJson(
                baseUrl = baseUrl,
                path = "/auth/pair",
                method = "POST",
                authToken = pairingToken,
                bodyJson = body,
            )
            if (v2Attempt is GatewayHttpExecutor.RawResponse.Http && v2Attempt.code !in setOf(404, 405)) {
                return@with v2Attempt.decodeSession()
            }
            if (v2Attempt is GatewayHttpExecutor.RawResponse.Failure) {
                return@with v2Attempt.toError()
            }
        }
        val primary = executeJson(
            baseUrl = baseUrl,
            path = "/pair",
            method = "POST",
            authToken = pairingToken,
            bodyJson = body,
        )
        primary.decodeSession()
    }

    suspend fun redeemQr(
        baseUrl: String,
        request: QrRedeemRequest,
    ): GatewayResult<AuthSessionData> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/qr-redeem",
            method = "POST",
            authToken = null,
            bodyJson = json.encodeToString(request),
        )
        if (raw is GatewayHttpExecutor.RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markQrPairingUnsupported(baseUrl)
        }
        val decoded = raw.decodeSession()
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markQrPairingSupported(baseUrl)
        }
        decoded
    }

    suspend fun refreshSession(
        baseUrl: String,
        request: RefreshTokenRequest,
    ): GatewayResult<AuthSessionData> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/refresh",
            method = "POST",
            authToken = null,
            bodyJson = json.encodeToString(request),
        )
        raw.decodeSession()
    }

    suspend fun listPairedDevices(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<List<PairedDeviceInfo>> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/devices",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    return@with GatewayResult.Error("当前小屋不支持查看配对设备", httpCode = raw.code, errorCode = "unsupported")
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return@with raw.toHttpError("设备列表响应格式异常")
                if (!raw.isEnvelopeOk(root)) {
                    return@with raw.toEnvelopeError(root)
                }
                val dataElem = root["data"]
                val listElem: JsonArray? = when (dataElem) {
                    is JsonArray -> dataElem
                    is JsonObject -> dataElem["devices"] as? JsonArray
                    else -> root["devices"] as? JsonArray
                }
                if (listElem == null) return@with raw.toHttpError("小屋未返回设备列表")
                val devices = listElem.map { elem ->
                    runCatching { json.decodeFromJsonElement(PairedDeviceInfo.serializer(), elem) }
                        .getOrNull()?.takeIf { it.deviceId.isNotBlank() }
                        ?: return@with raw.toHttpError("设备列表不完整，请重新查询")
                }
                GatewayResult.Success(devices)
            }
        }
    }

    suspend fun revokeDevice(
        baseUrl: String,
        sessionToken: String,
        deviceId: String,
    ): GatewayResult<Boolean> = with(executor) {
        val payload = buildJsonObject { put("device_id", deviceId) }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/auth/revoke",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        raw.decodeConfirmation { it.booleanField("revoked") == true }
    }

    suspend fun closeSession(
        baseUrl: String,
        sessionToken: String,
        revokeRefresh: Boolean = true,
    ): GatewayResult<Boolean> = with(executor) {
        val payload = buildJsonObject { put("revoke_refresh", revokeRefresh) }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/session/close",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        raw.decodeConfirmation {
            it.booleanField("closed") == true && (!revokeRefresh || it.booleanField("refresh_revoked") == true)
        }
    }

    private fun GatewayHttpExecutor.RawResponse.decodeSession(): GatewayResult<AuthSessionData> = with(executor) {
        val decoded = decodeEnvelopeData(AuthSessionData.serializer())
        if (decoded is GatewayResult.Success && decoded.data.sessionToken.isBlank()) {
            return@with GatewayResult.Error("小屋未返回有效会话，请重新确认连接", errorCode = "missing_session")
        }
        decoded
    }
}
