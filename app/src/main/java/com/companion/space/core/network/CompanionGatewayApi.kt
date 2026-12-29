package com.companion.space.core.network

import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DeviceActivityRequest
import com.companion.space.core.model.DeviceActivitySnapshot
import com.companion.space.core.model.DeviceStatusRequest
import com.companion.space.core.model.DeviceStatusSnapshot
import com.companion.space.core.model.ExtensionsCatalogData
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HealthSnapshotUploadReceipt
import com.companion.space.core.model.HealthSnapshotUploadRequest
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalPushResponse
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.model.TelemetryUploadRequest
import com.companion.space.core.model.TravelEventResponse
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TripPlan
import com.companion.space.core.model.TripPlanRecord
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.round

/**
 * Domain API for companion status/persona/presence, location & telemetry sync,
 * health snapshots, memory summary, life signals, travel milestones/plans, and moments.
 */
class CompanionGatewayApi internal constructor(
    private val executor: GatewayHttpExecutor,
) {

    // region Status, Persona & Presence

    suspend fun fetchStatus(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<GatewayStatusData> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/status",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        raw.decodeEnvelopeData(GatewayStatusData.serializer())
    }

    /**
     * Dual-probe CEP extension catalog (`GET /extensions`) discovering registered mobile actions
     * (including `game_companion`'s 13 chat-interactive CEP actions) with silent graceful fallback
     * returning `Success(null)` on legacy gateways that respond 404/405/501.
     */
    suspend fun fetchExtensions(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<ExtensionsCatalogData?> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/extensions",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    return@with GatewayResult.Success(null)
                }
                when (val decoded = raw.decodeEnvelopeData(ExtensionsCatalogData.serializer())) {
                    is GatewayResult.Success -> GatewayResult.Success(decoded.data)
                    is GatewayResult.Error -> decoded
                }
            }
        }
    }

    suspend fun fetchPersona(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<PersonaInfo> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/persona",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                val root = raw.parseJsonObjectOrError()
                    ?: return@with raw.toHttpError("角色资料响应格式异常")
                if (!raw.isEnvelopeOk(root)) {
                    return@with raw.toEnvelopeError(root)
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
                val avatarUrl = firstNonBlank(
                    root.stringField("avatar_url"),
                    root.stringField("avatarUrl"),
                    root.stringField("avatar_data_url"),
                    dataObj?.stringField("avatar_url"),
                    dataObj?.stringField("avatarUrl"),
                    dataObj?.stringField("avatar_data_url"),
                ).orEmpty()
                val avatarVersion = firstNonBlank(
                    root.stringField("avatar_version"),
                    root.stringField("avatarVersion"),
                    dataObj?.stringField("avatar_version"),
                    dataObj?.stringField("avatarVersion"),
                ).orEmpty()
                GatewayResult.Success(
                    PersonaInfo(
                        roleName = name,
                        source = source,
                        avatarUrl = avatarUrl,
                        avatarVersion = avatarVersion,
                    ),
                )
            }
        }
    }

    suspend fun updatePersona(
        baseUrl: String,
        sessionToken: String,
        alias: String,
    ): GatewayResult<String> = with(executor) {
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
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                val root = raw.parseJsonObjectOrError()
                    ?: return@with raw.toHttpError("更新称呼响应格式异常")
                if (!raw.isEnvelopeOk(root)) {
                    return@with raw.toEnvelopeError(root)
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
    ): GatewayResult<CompanionPresence> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).presenceSupported) {
            return@with synthesizeV1Presence(baseUrl, sessionToken, cachedStatus)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/companion/presence",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        if (raw is GatewayHttpExecutor.RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markPresenceUnsupported(baseUrl)
            return@with synthesizeV1Presence(baseUrl, sessionToken, cachedStatus)
        }
        val decoded = raw.decodeEnvelopeData(CompanionPresence.serializer())
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markPresenceSupported(baseUrl)
        }
        decoded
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
        val personaData = (personaRes as? GatewayResult.Success)?.data
        val roleName = personaData?.roleName?.takeIf { it.isNotBlank() }
            ?: "伙伴"
        val status = (statusRes as? GatewayResult.Success)?.data
        val userCity = status?.location?.resolvedAmap?.city
            ?.takeIf { it.isNotBlank() }
            ?: status?.location?.resolvedAmap?.district.orEmpty()
        return GatewayResult.Success(
            CompanionPresence(
                roleName = roleName,
                avatarUrl = personaData?.avatarUrl.orEmpty(),
                avatarVersion = personaData?.avatarVersion.orEmpty(),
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
            ),
        )
    }

    // endregion

    // region Location, Device Status, Activity, Health, Memory & Signals

    suspend fun uploadLocation(
        baseUrl: String,
        sessionToken: String,
        request: LocationUploadRequest,
    ): GatewayResult<LocationSnapshot> = with(executor) {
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
        if (result !is GatewayResult.Success) return@with result
        val receipt = result.data
        if (receipt.accepted == false || !receipt.available) {
            return@with GatewayResult.Error("小屋未采纳本次定位", httpCode = 409, errorCode = "location_not_accepted")
        }
        if (request.requestId.isNotEmpty() && (
                receipt.requestId != request.requestId || receipt.accepted != true ||
                    abs(receipt.capturedAt - request.capturedAt) >= 0.0005 || receipt.receivedAt <= 0
            )
        ) {
            return@with GatewayResult.Error("本次定位尚未确认", errorCode = "location_uncertain", uncertain = true)
        }
        result
    }

    suspend fun sendLocationHeartbeat(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<LocationSnapshot> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/location/heartbeat",
            method = "POST",
            authToken = sessionToken,
            bodyJson = "{}",
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                val root = raw.parseJsonObjectOrError()
                val codeField = root?.stringField("code").orEmpty()
                val dataObj = root?.get("data") as? JsonObject
                val reacquireFlag = root?.booleanField("reacquire_location") == true ||
                    dataObj?.booleanField("reacquire_location") == true ||
                    codeField == "mobile_location_reacquire_required"
                if (reacquireFlag && raw.code !in setOf(401, 403)) {
                    return@with GatewayResult.Error(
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
    ): GatewayResult<Boolean> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/location/revoke",
            method = "POST",
            authToken = sessionToken,
            bodyJson = "{}",
        )
        raw.decodeOkBoolean()
    }

    suspend fun uploadDeviceStatus(
        baseUrl: String,
        sessionToken: String,
        request: DeviceStatusRequest,
    ): GatewayResult<DeviceStatusSnapshot> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/device/status",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        raw.decodeEnvelopeData(DeviceStatusSnapshot.serializer())
    }

    suspend fun uploadDeviceActivity(
        baseUrl: String,
        sessionToken: String,
        request: DeviceActivityRequest,
    ): GatewayResult<DeviceActivitySnapshot> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/device/activity",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        raw.decodeEnvelopeData(DeviceActivitySnapshot.serializer())
    }

    suspend fun uploadTelemetry(
        baseUrl: String,
        sessionToken: String,
        request: TelemetryUploadRequest,
    ): GatewayResult<Boolean> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/telemetry",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(request),
        )
        raw.decodeConfirmation { data ->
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
    ): GatewayResult<HealthSnapshotUploadReceipt> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).healthSnapshotSupported) {
            return@with GatewayResult.Success(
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
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    capabilityCache?.markHealthSnapshotUnsupported(baseUrl)
                    return@with GatewayResult.Success(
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
    ): GatewayResult<CompanionMemorySummary?> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).memorySummarySupported) {
            return@with GatewayResult.Success(null)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/ext/memory/summary",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    capabilityCache?.markMemorySummaryUnsupported(baseUrl)
                    return@with GatewayResult.Success(null)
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
        postLifeSignals(baseUrl, sessionToken, executor.json.encodeToString(request))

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
    ): GatewayResult<LifeSignalPushResponse> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).lifeSignalsSupported) {
            return@with GatewayResult.Success(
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
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    capabilityCache?.markLifeSignalsUnsupported(baseUrl)
                    return@with GatewayResult.Success(
                        LifeSignalPushResponse(
                            accepted = false,
                            count = 0,
                            serverUnsupported = true,
                        ),
                    )
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return@with raw.toHttpError("小屋未确认生活动态")
                if (!raw.isEnvelopeOk(root)) {
                    return@with raw.toEnvelopeError(root)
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

    // endregion

    // region Travel Events, Trip Plans & Moments

    /**
     * Uploads a structured user travel milestone (`POST /travel/event`), idempotent on `event_id`.
     * Gracefully degrades and caches per-server unsupported state on 404/405.
     */
    suspend fun uploadTravelEvent(
        baseUrl: String,
        sessionToken: String,
        request: TravelEventUploadRequest,
    ): GatewayResult<TravelEventResponse> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).travelEventsSupported) {
            return@with GatewayResult.Success(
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
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    capabilityCache?.markTravelEventsUnsupported(baseUrl)
                    return@with GatewayResult.Success(
                        TravelEventResponse(
                            accepted = false,
                            eventId = normalized.eventId,
                            serverUnsupported = true,
                        ),
                    )
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return@with raw.toHttpError("小屋未返回行程回执")
                if (!raw.isEnvelopeOk(root)) {
                    return@with raw.toEnvelopeError(root)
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

    suspend fun readTravelPlan(baseUrl: String, sessionToken: String): GatewayResult<TripPlanRecord> = with(executor) {
        val raw = executeJson(baseUrl, "/travel/plan", "GET", authToken = sessionToken, bodyJson = null)
        decodeTravelPlan(baseUrl, raw)
    }

    suspend fun changeTravelPlan(
        baseUrl: String,
        sessionToken: String,
        plan: TripPlan?,
        planId: String,
        revision: Long,
        requestId: String,
    ): GatewayResult<TripPlanRecord> = with(executor) {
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
            val id = URLEncoder.encode(planId, "UTF-8")
            val request = URLEncoder.encode(requestId, "UTF-8")
            val path = "/travel/plan?plan_id=$id&expected_revision=$revision&request_id=$request"
            executeJson(baseUrl, path, "DELETE", authToken = sessionToken, bodyJson = null)
        }
        decodeTravelPlan(baseUrl, raw, requestId, revision, plan?.planId)
    }

    private fun decodeTravelPlan(
        baseUrl: String,
        raw: GatewayHttpExecutor.RawResponse,
        requestId: String? = null,
        expectedRevision: Long? = null,
        expectedPlanId: String? = null,
    ): GatewayResult<TripPlanRecord> = with(executor) {
        if (raw is GatewayHttpExecutor.RawResponse.Failure) return@with raw.toError()
        raw as GatewayHttpExecutor.RawResponse.Http
        if (raw.code in setOf(404, 405)) {
            capabilityCache?.markTravelPlanUnsupported(baseUrl)
            return@with GatewayResult.Error("小屋暂不支持行程计划", raw.code, "unsupported")
        }
        val root = raw.parseJsonObjectOrError() ?: return@with raw.toHttpError("行程回执不完整")
        if (!raw.isEnvelopeOk(root)) return@with raw.toEnvelopeError(root)
        val data = root["data"] as? JsonObject ?: root
        val revision = data.stringField("revision")?.toLongOrNull()?.takeIf { it >= 0L }
        val element = data["plan"] ?: data["trip_plan"] ?: data.takeIf { it.containsKey("plan_id") }
        val plan = when (element) {
            JsonNull -> null
            is JsonObject -> runCatching { json.decodeFromJsonElement(TripPlan.serializer(), element) }.getOrNull()
                ?.takeIf { it.planId.isNotBlank() || it.destCity.isNotBlank() || it.title.isNotBlank() || it.flightNo.isNotBlank() }
                ?: return@with GatewayResult.Error("未能读取小屋行程")
            else -> return@with GatewayResult.Error("小屋未返回行程状态")
        }
        if (requestId != null && (
                revision == null || expectedRevision == null || revision <= expectedRevision ||
                    data.booleanField("accepted") != true || data.stringField("request_id") != requestId ||
                    plan?.planId != expectedPlanId || (expectedPlanId == null && data.booleanField("deleted") != true)
            )
        ) return@with GatewayResult.Error("小屋尚未确认本次修改", uncertain = true)
        capabilityCache?.markTravelPlanSupported(baseUrl)
        GatewayResult.Success(TripPlanRecord(plan, revision))
    }

    /**
     * Creates or updates the active trip plan (`POST /travel/plan`).
     * Gracefully succeeds with the local plan when connected to an older gateway (404/405).
     */
    suspend fun saveTravelPlan(
        baseUrl: String,
        sessionToken: String,
        plan: TripPlan,
    ): GatewayResult<TripPlan> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).travelPlanSupported) {
            return@with GatewayResult.Success(plan)
        }
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/travel/plan",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(plan),
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    capabilityCache?.markTravelPlanUnsupported(baseUrl)
                    return@with GatewayResult.Success(plan)
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return@with if (raw.code in 200..299) {
                        capabilityCache?.markTravelPlanSupported(baseUrl)
                        GatewayResult.Success(plan)
                    } else {
                        raw.toHttpError("保存出行计划失败 (HTTP ${raw.code})")
                    }
                if (!raw.isEnvelopeOk(root)) {
                    return@with raw.toEnvelopeError(root)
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
    ): GatewayResult<Boolean> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).travelPlanSupported) {
            return@with GatewayResult.Success(true)
        }
        val cleanId = planId?.trim().orEmpty()
        val path = if (cleanId.isNotEmpty()) {
            "/travel/plan?plan_id=${URLEncoder.encode(cleanId, "UTF-8")}"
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
        if (raw is GatewayHttpExecutor.RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markTravelPlanUnsupported(baseUrl)
            return@with GatewayResult.Success(true)
        }
        val decoded = raw.decodeOkBoolean()
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markTravelPlanSupported(baseUrl)
        }
        decoded
    }

    suspend fun uploadMoment(
        baseUrl: String,
        sessionToken: String,
        request: MomentUploadRequest,
    ): GatewayResult<MomentUploadResult> = with(executor) {
        if (capabilityCache != null && !capabilityCache.get(baseUrl).momentSupported) {
            return@with GatewayResult.Success(MomentUploadResult.savedLocalOnly(kind = request.kind))
        }
        val resolvedDurationSec = request.durationSeconds
            ?: request.audioDurationSec
            ?: if (request.durationMs > 0L) {
                round((request.durationMs / 1000.0) * 10.0) / 10.0
            } else {
                null
            }
        val sanitizedRequest = request.copy(
            durationSeconds = resolvedDurationSec,
            audioDurationSec = request.audioDurationSec ?: resolvedDurationSec,
            location = request.location?.copy(
                latitude = roundToSixDecimals(request.location.latitude),
                longitude = roundToSixDecimals(request.location.longitude),
            ),
        )
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/moment",
            method = "POST",
            authToken = sessionToken,
            bodyJson = json.encodeToString(sanitizedRequest),
            clientOverride = longRequestClient,
        )
        if (raw is GatewayHttpExecutor.RawResponse.Http && raw.code in setOf(404, 405)) {
            capabilityCache?.markMomentUnsupported(baseUrl)
            return@with GatewayResult.Success(MomentUploadResult.savedLocalOnly(kind = request.kind))
        }
        val decoded = raw.decodeEnvelopeData(MomentUploadResult.serializer())
        if (decoded is GatewayResult.Success) {
            capabilityCache?.markMomentSupported(baseUrl)
        }
        decoded
    }

    suspend fun fetchMomentReceipt(
        baseUrl: String,
        sessionToken: String,
        key: String,
    ): GatewayResult<MomentUploadResult> = with(executor) {
        val encoded = URLEncoder.encode(key, Charsets.UTF_8.name())
        executeJson(
            baseUrl = baseUrl,
            path = "/moment/receipt?idempotency_key=$encoded",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        ).decodeEnvelopeData(MomentUploadResult.serializer())
    }

    /**
     * Invokes a registered CEP v1 mobile extension action (`POST /ext/<namespace>/<action>`),
     * returning the decoded `data.result` (or `data`) [JsonObject] cleanly.
     */
    suspend fun invokeExtensionAction(
        baseUrl: String,
        sessionToken: String,
        namespace: String,
        action: String,
        payload: JsonObject = buildJsonObject {},
    ): GatewayResult<JsonObject> = with(executor) {
        val ns = URLEncoder.encode(namespace.trim(), Charsets.UTF_8.name())
        val act = URLEncoder.encode(action.trim(), Charsets.UTF_8.name())
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/ext/$ns/$act",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload.toString(),
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    return@with GatewayResult.Error(
                        message = "当前电脑端尚未注册该互动动作",
                        httpCode = raw.code,
                        errorCode = "extension_action_unsupported",
                    )
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return@with raw.toHttpError("扩展动作响应格式异常")
                if (!raw.isEnvelopeOk(root)) {
                    return@with raw.toEnvelopeError(root)
                }
                val dataObj = (root["data"] as? JsonObject) ?: root
                val resultObj = (dataObj["result"] as? JsonObject) ?: dataObj
                GatewayResult.Success(resultObj)
            }
        }
    }

    // endregion
}
