package com.companion.space.core.network

import com.companion.space.core.model.GatewayResult
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.CrossOriginAuthHeaderStripInterceptor
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.TrustedAuthOriginTag
import com.companion.space.ui.components.SafeWebViewOriginGuard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.round

/**
 * Shared low-level OkHttp + Kotlinx Serialization executor backing [AuthGatewayApi],
 * [CompanionGatewayApi], [TogetherGatewayApi], and [MapGatewayApi].
 *
 * Centralizes cross-origin auth-header stripping, timeout-specialized derived OkHttp clients,
 * legacy AstrBot reverse-proxy 404 prefix fallback, and flexible JSON envelope decoding so
 * each domain API stays concise, isolated, and independently testable.
 */
internal class GatewayHttpExecutor(
    okHttpClient: OkHttpClient,
    val json: Json,
    val ioDispatcher: CoroutineDispatcher,
    val capabilityCache: ServerCapabilityCache? = null,
) {

    val safeHttpClient: OkHttpClient =
        CrossOriginAuthHeaderStripInterceptor.ensureInstalled(okHttpClient)

    /**
     * Dedicated 90-second read-timeout OkHttp client sharing connection pool & dispatcher
     * with the singleton client for long-running cold-start, upload, & LLM endpoints
     * (`/room/create`, `/game/room/create`, `/room/invite`, `/room/join`, `/map/api/scene/chat`,
     * `/api/novels/import`).
     */
    val longRequestClient: OkHttpClient by lazy {
        safeHttpClient.newBuilder()
            .readTimeout(LONG_REQUEST_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    val fastProbeClient: OkHttpClient by lazy {
        safeHttpClient.newBuilder()
            .connectTimeout(2500L, TimeUnit.MILLISECONDS)
            .readTimeout(3000L, TimeUnit.MILLISECONDS)
            .build()
    }

    sealed interface RawResponse {
        data class Http(
            val code: Int,
            val body: String,
            val etag: String? = null,
        ) : RawResponse

        data class Failure(val cause: Throwable, val targetUrl: String = "") : RawResponse
    }

    suspend fun executeJson(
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

    suspend fun executeSingleJsonCall(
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

    fun RawResponse.Failure.toError(): GatewayResult.Error =
        GatewayResult.Error(
            message = NetworkErrorFormatter.toUserMessage(cause, targetUrl),
            httpCode = 0,
            errorCode = cause.javaClass.simpleName,
        )

    fun RawResponse.Http.parseJsonObjectOrError(): JsonObject? {
        if (body.isBlank()) return null
        return runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    }

    fun RawResponse.Http.isEnvelopeOk(root: JsonObject): Boolean {
        val okField = root.booleanField("ok")
        if (okField != null) return okField && code in 200..299
        return code in 200..299
    }

    fun RawResponse.Http.toEnvelopeError(root: JsonObject): GatewayResult.Error {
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

    fun RawResponse.Http.toHttpError(fallback: String): GatewayResult.Error =
        GatewayResult.Error(
            message = NetworkErrorFormatter.formatHttpError(
                httpCode = code,
                serverMessage = null,
                contextHint = fallback,
            ),
            httpCode = code,
            errorCode = "http_$code",
        )

    fun <T> RawResponse.decodeEnvelopeData(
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

    fun RawResponse.decodeOkBoolean(): GatewayResult<Boolean> = when (this) {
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

    fun RawResponse.decodeConfirmation(confirmed: (JsonObject) -> Boolean): GatewayResult<Boolean> {
        if (this is RawResponse.Failure) return toError()
        this as RawResponse.Http
        val root = parseJsonObjectOrError() ?: return toHttpError("小屋未确认，请核对设备状态")
        if (!isEnvelopeOk(root)) return toEnvelopeError(root)
        return if (confirmed(root["data"] as? JsonObject ?: root)) GatewayResult.Success(true)
        else GatewayResult.Error("小屋未确认，请核对设备状态", errorCode = "unconfirmed", uncertain = true)
    }

    companion object {
        const val LONG_REQUEST_READ_TIMEOUT_SEC = 90L
        const val LEGACY_MOBILE_PREFIX = "/astrbot_plugin_reality_companion/mobile"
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
            "/extensions",
        )
    }
}

internal fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonObject.booleanField(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.doubleField(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.floatField(key: String): Float? =
    (this[key] as? JsonPrimitive)?.floatOrNull

internal fun JsonObject.intField(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

internal fun firstNonBlank(vararg values: String?): String? =
    values.firstOrNull { !it.isNullOrBlank() }

internal fun roundToSixDecimals(value: Double): Double =
    round(value * 1_000_000.0) / 1_000_000.0
