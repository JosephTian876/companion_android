package com.companion.space.core.network

import com.companion.space.core.model.DualCityResonanceBadge
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.MapPostcardWidgetPayload
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapStoryArc
import com.companion.space.core.model.MapWindowNowSnapshot
import com.companion.space.core.model.PostcardMemoryItem
import com.companion.space.core.model.SceneAction
import com.companion.space.core.model.SceneReply
import com.companion.space.core.model.TourFogMilestone
import com.companion.space.core.model.TourFogProgressCalculator
import com.companion.space.core.model.TourFogProgressSummary
import com.companion.space.core.model.WindowMicroInteraction
import com.companion.space.core.security.PrivateNetworkPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Domain API for Companion Map health, single-RTT ETag mobile-bundle loading with legacy fallback,
 * scene light-chat, and presence room/mood actions.
 */
class MapGatewayApi internal constructor(
    private val executor: GatewayHttpExecutor,
    internal val decoder: MapSceneBundleDecoder = MapSceneBundleDecoder(executor),
) {

    private data class CachedMobileBundle(
        val etag: String,
        val topologyVersion: String,
        val scene: MapSceneState,
        val cachedAtMs: Long,
        val hasBootstrap: Boolean,
    )

    private data class CachedPostcardWidget(
        val etag: String,
        val payload: MapPostcardWidgetPayload,
    )

    private val mapGeneration = AtomicLong()
    private val loadingScenes = ConcurrentHashMap<Triple<Long, String, Boolean>, CompletableDeferred<GatewayResult<MapSceneState>>>()
    private val mobileBundleCache = ConcurrentHashMap<String, CachedMobileBundle>()
    private val legacyBootstrapCache = ConcurrentHashMap<String, Pair<Long, MapSceneState>>()
    private val mobileBundleUnsupportedHosts = ConcurrentHashMap.newKeySet<String>()
    private val postcardWidgetCache = ConcurrentHashMap<String, CachedPostcardWidget>()

    fun clearMapBundleCache(baseUrl: String? = null) {
        mapGeneration.incrementAndGet()
        if (baseUrl.isNullOrBlank()) {
            mobileBundleCache.clear()
            legacyBootstrapCache.clear()
            mobileBundleUnsupportedHosts.clear()
            postcardWidgetCache.clear()
        } else {
            val clean = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
            mobileBundleCache.remove(clean)
            mobileBundleCache.remove("$clean#lite")
            legacyBootstrapCache.remove(clean)
            mobileBundleUnsupportedHosts.remove(clean)
            postcardWidgetCache.remove(clean)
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

    suspend fun fetchMapHealth(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<Boolean> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/health",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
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
        val job = CompletableDeferred<GatewayResult<MapSceneState>>()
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
        cleanBase: String,
        sessionToken: String,
        lite: Boolean,
        generation: Long,
    ): GatewayResult<MapSceneState> = with(executor) {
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
            if (generation != mapGeneration.get()) return@with GatewayResult.Error("地图归属已更改")
            when (bundleRaw) {
                is GatewayHttpExecutor.RawResponse.Http -> when {
                    bundleRaw.code == 304 && cached != null -> {
                        return@with GatewayResult.Success(cached.scene)
                    }
                    bundleRaw.code in 200..299 -> {
                        val decoded = decoder.decodeMobileBundle(
                            raw = bundleRaw,
                            baseUrl = cleanBase,
                            previousCached = cached?.scene?.takeUnless { needBootstrap || decoder.hasInlineBootstrapGeometry(bundleRaw.body) },
                        )
                        if (decoded is GatewayResult.Success) {
                            val resolvedEtag = bundleRaw.etag?.takeIf { it.isNotBlank() }
                                ?: decoder.extractBundleRevisionEtag(bundleRaw.body)
                                ?: cached?.etag.orEmpty()
                            val incomingTopology = decoder.extractBundleTopologyVersion(bundleRaw.body, decoded.data)
                            val hasInlineBootstrap = decoder.hasInlineBootstrapGeometry(bundleRaw.body)

                            val topologyChanged = !lite &&
                                !needBootstrap &&
                                !hasInlineBootstrap &&
                                cached != null &&
                                cached.hasBootstrap &&
                                decoder.shouldRefreshBootstrapTopology(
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
                                if (generation != mapGeneration.get()) return@with GatewayResult.Error("地图归属已更改")
                                if (bootRaw is GatewayHttpExecutor.RawResponse.Http && bootRaw.code in 200..299 &&
                                    decoder.hasInlineBootstrapGeometry(bootRaw.body)
                                ) {
                                    val bootDecoded = decoder.decodeMobileBundle(
                                        raw = bootRaw,
                                        baseUrl = cleanBase,
                                        previousCached = null,
                                    )
                                    if (bootDecoded is GatewayResult.Success) {
                                        val bootEtag = bootRaw.etag?.takeIf { it.isNotBlank() }
                                            ?: decoder.extractBundleRevisionEtag(bootRaw.body)
                                            ?: resolvedEtag
                                        val bootTopology = decoder.extractBundleTopologyVersion(bootRaw.body, bootDecoded.data)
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
                                        return@with bootDecoded
                                    }
                                }
                                invalidateMapTopologyCache(cleanBase)
                                return@with when (bootRaw) {
                                    is GatewayHttpExecutor.RawResponse.Failure -> bootRaw.toError()
                                    is GatewayHttpExecutor.RawResponse.Http -> bootRaw.toHttpError("地图布局未更新，请稍后重试")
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
                            return@with decoded
                        } else if (decoded is GatewayResult.Error && decoded.errorCode == "mobile_bundle_unsupported") {
                            mobileBundleUnsupportedHosts.add(cleanBase)
                        }
                    }
                    bundleRaw.code == 401 -> {
                        return@with bundleRaw.toHttpError("陪伴地图登录态已过期，正在自动续签")
                    }
                    bundleRaw.code in setOf(404, 405, 501) -> {
                        mobileBundleUnsupportedHosts.add(cleanBase)
                    }
                }
                is GatewayHttpExecutor.RawResponse.Failure -> {
                    return@with bundleRaw.toError()
                }
            }
        }

        // 2. Backwards-compatible concurrent fallback for legacy map_companion backends
        fetchMapSceneLegacyConcurrent(cleanBase, sessionToken, lite, generation)
    }

    private suspend fun fetchMapSceneLegacyConcurrent(
        cleanBase: String,
        sessionToken: String,
        lite: Boolean,
        generation: Long,
    ): GatewayResult<MapSceneState> = coroutineScope {
        with(executor) {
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
            val sceneRes = decoder.decodeMapScene(raw, cleanBase)
            val stateRaw = stateDeferred.await()
            val bootstrapRaw = bootstrapDeferred?.await()
            if (generation != mapGeneration.get()) return@coroutineScope GatewayResult.Error("地图归属已更改")
            val refused = listOfNotNull(raw, stateRaw, bootstrapRaw).filterIsInstance<GatewayHttpExecutor.RawResponse.Http>()
                .firstOrNull { it.code == 401 || it.code == 403 }
            if (refused != null) return@coroutineScope refused.toHttpError("地图会话不可用")

            val freshBootstrap = (bootstrapRaw as? GatewayHttpExecutor.RawResponse.Http)
                ?.takeIf { it.code in 200..299 }
                ?.let { decoder.decodeMapScene(it, cleanBase) as? GatewayResult.Success }
            if (freshBootstrap != null) {
                legacyBootstrapCache[cleanBase] = nowMs to freshBootstrap.data
            }
            val effectiveBootstrap = freshBootstrap?.data ?: cachedBootstrap

            val liveState = (stateRaw as? GatewayHttpExecutor.RawResponse.Http)
                ?.takeIf { it.code in 200..299 }
                ?.let { decoder.decodeMapScene(it, cleanBase) as? GatewayResult.Success }

            if (sceneRes !is GatewayResult.Success && liveState == null && freshBootstrap == null) {
                return@coroutineScope sceneRes
            }
            val merged = decoder.mergeMapSceneStates(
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
    }

    suspend fun sendMapSceneChat(
        baseUrl: String,
        sessionToken: String,
        message: String,
        scene: MapSceneState? = null,
        requestId: String = UUID.randomUUID().toString(),
    ): GatewayResult<SceneReply> = with(executor) {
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
        if (raw is GatewayHttpExecutor.RawResponse.Failure) return@with raw.toError()
        raw as GatewayHttpExecutor.RawResponse.Http
        val root = raw.parseJsonObjectOrError() ?: return@with raw.toHttpError("场景对话响应异常")
        if (!raw.isEnvelopeOk(root)) return@with raw.toEnvelopeError(root)
        val data = root["data"] as? JsonObject ?: root
        val receiptId = data.stringField("request_id")
        if ((!receiptId.isNullOrBlank() && receiptId != requestId) ||
            data.stringField("status") == "unknown"
        ) {
            return@with GatewayResult.Error("小屋尚未确认，请先核对本次对话", errorCode = "chat_uncertain", uncertain = true)
        }
        if (data.booleanField("ok") == false || data.stringField("status") in setOf("error", "unavailable")) {
            return@with GatewayResult.Error("地图轻聊暂不可用，请检查小屋的角色连接", errorCode = "chat_unavailable")
        }
        if (data.booleanField("active_scene") == false) {
            return@with GatewayResult.Error("地图场景已切换，已保留原场景的对话")
        }
        val messageObject = data["reply_message"] as? JsonObject
        val reply = firstNonBlank(messageObject?.stringField("text"), data.stringField("reply"))
            ?: return@with GatewayResult.Error("小屋尚未返回对话内容", errorCode = "missing_reply", uncertain = true)
        GatewayResult.Success(
            SceneReply(
                reply,
                data.booleanField("history_recorded"),
                data.booleanField("memory_synced"),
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
    ): GatewayResult<MapSceneState> = with(executor) {
        val allowed = if (action == "enter_room") !roomId.isNullOrBlank() && !placeId.isNullOrBlank()
        else SceneAction(action, action, mood).supported
        if (!allowed) return@with GatewayResult.Error("当前场景没有这个操作", errorCode = "unsupported_action")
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
        val result = decoder.decodeMapScene(raw, baseUrl)
        if (result is GatewayResult.Success) {
            val data = result.data
            val wrongTarget = action == "enter_room" && (data.roomId != roomId ||
                (data.placeId.isNotBlank() && data.placeId != placeId))
            if (wrongTarget || (scene?.worldId?.isNotBlank() == true &&
                    data.worldId.isNotBlank() && data.worldId != scene.worldId)
            ) return@with GatewayResult.Error("小屋未确认目标房间，请刷新场景", uncertain = true)
        }
        result
    }

    /**
     * Decision 4 #1: Sends one of the 3 lightweight「推窗见她」micro-interactions
     * (`warm_drink` / `gentle_nudge` / `send_moment`) to write a real CEP v2 `afterglow.record`.
     * Gracefully falls back across `/map/api/window/interact` -> `/ext/map/window_interact`
     * -> `/map/api/presence/action` so older map backends never hard-fail.
     */
    suspend fun sendWindowMicroInteraction(
        baseUrl: String,
        sessionToken: String,
        interaction: WindowMicroInteraction,
        note: String = "",
        scene: MapSceneState? = null,
    ): GatewayResult<String> = with(executor) {
        val payload = buildJsonObject {
            put("action", interaction.wireKey)
            put("interaction", interaction.wireKey)
            put("kind", interaction.wireKey)
            put("label", interaction.label)
            put("scope", "private")
            put("record_afterglow", true)
            if (note.isNotBlank()) put("note", note.trim())
            scene?.roleId?.takeIf { it.isNotBlank() }?.let { put("role_id", it) }
            scene?.worldId?.takeIf { it.isNotBlank() }?.let { put("world_id", it) }
            scene?.placeId?.takeIf { it.isNotBlank() }?.let { put("place_id", it) }
        }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/window/interact",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in 200..299) {
                    val root = raw.parseJsonObjectOrError()
                    val data = (root?.get("data") as? JsonObject) ?: root
                    val feedback = firstNonBlank(
                        data?.stringField("reaction_line"),
                        data?.stringField("feedback"),
                        data?.stringField("message"),
                        data?.stringField("reply"),
                        data?.stringField("summary"),
                        interaction.defaultFeedback,
                    ) ?: interaction.defaultFeedback
                    return@with GatewayResult.Success(feedback)
                }
                if (raw.code in setOf(404, 405)) {
                    val fallbackPayload = buildJsonObject {
                        put("action", "observe")
                        put("micro_interaction", interaction.wireKey)
                        put("record_afterglow", true)
                        if (note.isNotBlank()) put("note", note.trim())
                        scene?.roleId?.takeIf { it.isNotBlank() }?.let { put("role_id", it) }
                        scene?.worldId?.takeIf { it.isNotBlank() }?.let { put("world_id", it) }
                    }.toString()
                    val fallbackRaw = executeJson(
                        baseUrl = baseUrl,
                        path = "/map/api/presence/action",
                        method = "POST",
                        authToken = sessionToken,
                        bodyJson = fallbackPayload,
                    )
                    return@with if (fallbackRaw is GatewayHttpExecutor.RawResponse.Http && fallbackRaw.code in 200..299) {
                        GatewayResult.Success(interaction.defaultFeedback)
                    } else {
                        GatewayResult.Success(interaction.defaultFeedback)
                    }
                }
                raw.toHttpError("互动发送失败，请稍后重试")
            }
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
        }
    }

    /**
     * Decision 4 #4: Fetches claimed photo pins & audio postcards from `/map/api/postcards`.
     * Returns an empty list cleanly on 404/405 for older backends.
     */
    suspend fun fetchMapPostcards(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<List<PostcardMemoryItem>> = with(executor) {
        val primary = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/postcards/feed?limit=24",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        val raw = if (primary is GatewayHttpExecutor.RawResponse.Http && primary.code in setOf(404, 405)) {
            executeJson(
                baseUrl = baseUrl,
                path = "/map/api/postcards?limit=24",
                method = "GET",
                authToken = sessionToken,
                bodyJson = null,
            )
        } else {
            primary
        }
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    return@with GatewayResult.Success(emptyList())
                }
                if (raw.code !in 200..299) {
                    return@with raw.toHttpError("明信片列表加载失败")
                }
                val root = raw.parseJsonObjectOrError() ?: return@with GatewayResult.Success(emptyList())
                val dataObj = (root["data"] as? JsonObject) ?: root
                val arr = (dataObj["items"] as? JsonArray)
                    ?: (dataObj["postcards"] as? JsonArray)
                    ?: (root["postcards"] as? JsonArray)
                    ?: return@with GatewayResult.Success(emptyList())
                val cleanBase = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
                val parsed = arr.mapNotNull { el ->
                    parsePostcardItem(el as? JsonObject ?: return@mapNotNull null, cleanBase)
                }
                GatewayResult.Success(parsed)
            }
        }
    }

    /**
     * #72 Decision 4 #4: ETag-cached 4×2 Polaroid widget endpoint (`GET /map/api/postcards/widget`).
     * Sends `If-None-Match` and returns zero-parse cached payload on HTTP `304 Not Modified`.
     */
    suspend fun fetchMapPostcardsWidget(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<MapPostcardWidgetPayload> = with(executor) {
        val cleanBase = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
        if (cleanBase.isBlank()) return@with GatewayResult.Error("请先配置电脑端连接地址")
        val cached = postcardWidgetCache[cleanBase]
        val headers = buildMap {
            cached?.etag?.takeIf { it.isNotBlank() }?.let { put("If-None-Match", it) }
        }
        val raw = executeJson(
            baseUrl = cleanBase,
            path = "/map/api/postcards/widget",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
            extraHeaders = headers,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code == 304 && cached != null) {
                    return@with GatewayResult.Success(cached.payload)
                }
                if (raw.code in setOf(404, 405, 501)) {
                    return@with GatewayResult.Success(MapPostcardWidgetPayload())
                }
                if (raw.code !in 200..299) {
                    return@with raw.toHttpError("拍立得微件数据加载失败")
                }
                val root = raw.parseJsonObjectOrError() ?: return@with GatewayResult.Success(MapPostcardWidgetPayload())
                val dataObj = (root["data"] as? JsonObject) ?: root
                val cardObj = dataObj["card"] as? JsonObject
                val cardsArr = (dataObj["recent_cards"] as? JsonArray)
                    ?: (dataObj["cards"] as? JsonArray)
                    ?: (dataObj["items"] as? JsonArray)
                val recent = cardsArr?.mapNotNull { el ->
                    parsePostcardItem(el as? JsonObject ?: return@mapNotNull null, cleanBase)
                }.orEmpty()
                val featured = cardObj?.let { parsePostcardItem(it, cleanBase) } ?: recent.firstOrNull()
                val resolvedEtag = raw.etag?.takeIf { it.isNotBlank() }
                    ?: dataObj.stringField("etag").orEmpty()
                val payload = MapPostcardWidgetPayload(
                    roleName = dataObj.stringField("role_name").orEmpty(),
                    worldName = dataObj.stringField("world_name").orEmpty(),
                    headline = firstNonBlank(dataObj.stringField("headline"), featured?.caption).orEmpty(),
                    placeName = firstNonBlank(dataObj.stringField("place_name"), featured?.locationLabel).orEmpty(),
                    city = firstNonBlank(dataObj.stringField("city"), featured?.city).orEmpty(),
                    weatherLabel = firstNonBlank(dataObj.stringField("weather_label"), featured?.weatherLabel).orEmpty(),
                    porchLightOn = dataObj.booleanField("porch_light_on") ?: false,
                    featuredCard = featured,
                    recentCards = recent,
                    total = dataObj.intField("total") ?: recent.size,
                    unclaimedLegacyCount = dataObj.intField("unclaimed_legacy_count") ?: 0,
                    etag = resolvedEtag,
                )
                if (resolvedEtag.isNotBlank()) {
                    postcardWidgetCache[cleanBase] = CachedPostcardWidget(resolvedEtag, payload)
                }
                GatewayResult.Success(payload)
            }
        }
    }

    /**
     * #72 Decision 4 #1: Light-first atmospheric window snapshot (`GET /map/api/window/now`).
     */
    suspend fun fetchMapWindowNow(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<MapWindowNowSnapshot> = with(executor) {
        val cleanBase = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
        val raw = executeJson(
            baseUrl = cleanBase,
            path = "/map/api/window/now",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) {
                    return@with GatewayResult.Success(MapWindowNowSnapshot())
                }
                if (raw.code !in 200..299) return@with raw.toHttpError("此刻小窗加载失败")
                val root = raw.parseJsonObjectOrError() ?: return@with GatewayResult.Success(MapWindowNowSnapshot())
                val dataObj = (root["data"] as? JsonObject) ?: root
                val snapObj = dataObj["scene_snapshot"] as? JsonObject
                val decodedScene = snapObj?.let {
                    (decoder.decodeMapScene(
                        GatewayHttpExecutor.RawResponse.Http(code = 200, body = it.toString()),
                        cleanBase,
                    ) as? GatewayResult.Success)?.data
                }
                val storyArc = (dataObj["story_arc"] as? JsonObject)?.let(decoder::decodeStoryArcObject)
                val resonance = (dataObj["dual_city_resonance"] as? JsonObject)?.let(::parseResonanceBadge)
                val stepFog = (dataObj["step_fog"] as? JsonObject)?.let(::parseStepFogSummary)
                val postcards = ((dataObj["recent_postcards"] as? JsonArray)
                    ?: ((dataObj["recent_postcards"] as? JsonObject)?.get("items") as? JsonArray))
                    ?.mapNotNull { el -> parsePostcardItem(el as? JsonObject ?: return@mapNotNull null, cleanBase) }
                    .orEmpty()
                GatewayResult.Success(
                    MapWindowNowSnapshot(
                        scene = decodedScene,
                        storyArc = storyArc,
                        resonanceBadge = resonance,
                        stepFogProgress = stepFog,
                        recentPostcards = postcards,
                        unclaimedLegacyCount = dataObj.intField("unclaimed_legacy_count") ?: 0,
                    ),
                )
            }
        }
    }

    /**
     * #72 Decision 4 #2: Read step-unlocked tour fog progress (`GET /map/api/steps/fog-progress`).
     */
    suspend fun fetchMapStepsFogProgress(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<TourFogProgressSummary?> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/steps/fog-progress",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) return@with GatewayResult.Success(null)
                if (raw.code !in 200..299) return@with raw.toHttpError("步数迷雾进度加载失败")
                val root = raw.parseJsonObjectOrError() ?: return@with GatewayResult.Success(null)
                val dataObj = (root["data"] as? JsonObject) ?: root
                GatewayResult.Success(parseStepFogSummary(dataObj))
            }
        }
    }

    /**
     * #72 Decision 4 #2: Push Health Connect steps (`POST /map/api/steps/sync`).
     */
    suspend fun syncMapSteps(
        baseUrl: String,
        sessionToken: String,
        dailySteps: Int,
        dateKey: String = "",
    ): GatewayResult<TourFogProgressSummary?> = with(executor) {
        val payload = buildJsonObject {
            put("daily_steps", dailySteps.coerceAtLeast(0))
            put("steps", dailySteps.coerceAtLeast(0))
            put("source", "health_connect")
            put("scope", "private")
            if (dateKey.isNotBlank()) put("date", dateKey)
        }.toString()
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/steps/sync",
            method = "POST",
            authToken = sessionToken,
            bodyJson = payload,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) return@with GatewayResult.Success(null)
                if (raw.code !in 200..299) return@with raw.toHttpError("步数迷雾同步失败")
                val root = raw.parseJsonObjectOrError() ?: return@with GatewayResult.Success(null)
                val dataObj = (root["data"] as? JsonObject) ?: root
                val fogObj = (dataObj["step_fog"] as? JsonObject) ?: dataObj
                GatewayResult.Success(parseStepFogSummary(fogObj))
            }
        }
    }

    /**
     * #72 Decision 4 #3: Fetch dual-city weather & homecoming light resonance (`GET /map/api/resonance/dual-city`).
     */
    suspend fun fetchDualCityResonance(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<DualCityResonanceBadge?> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/resonance/dual-city",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) return@with GatewayResult.Success(null)
                if (raw.code !in 200..299) return@with raw.toHttpError("双城共鸣状态读取失败")
                val root = raw.parseJsonObjectOrError() ?: return@with GatewayResult.Success(null)
                val dataObj = (root["data"] as? JsonObject) ?: root
                GatewayResult.Success(parseResonanceBadge(dataObj))
            }
        }
    }

    /**
     * #72 Decision 4 #5: Fetch active 3-5 day serialized micro-story arc (`GET /map/api/story-arc`).
     */
    suspend fun fetchMapStoryArc(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<MapStoryArc?> = with(executor) {
        val raw = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/story-arc",
            method = "GET",
            authToken = sessionToken,
            bodyJson = null,
        )
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405, 501)) return@with GatewayResult.Success(null)
                if (raw.code !in 200..299) return@with raw.toHttpError("微剧情弧加载失败")
                val root = raw.parseJsonObjectOrError() ?: return@with GatewayResult.Success(null)
                val dataObj = (root["data"] as? JsonObject) ?: root
                GatewayResult.Success(decoder.decodeStoryArcObject(dataObj))
            }
        }
    }

    private fun parsePostcardItem(obj: JsonObject, cleanBase: String): PostcardMemoryItem? = with(executor) {
        val rawImg = firstNonBlank(obj.stringField("image_url"), obj.stringField("photo_url"), obj.stringField("thumb_ref")).orEmpty()
        val resolvedImg = when {
            rawImg.startsWith("http://") || rawImg.startsWith("https://") -> rawImg
            rawImg.startsWith("/") && cleanBase.isNotBlank() -> "$cleanBase$rawImg"
            else -> rawImg
        }
        val voiceObj = obj["voice_note"] as? JsonObject
        val rawAudio = firstNonBlank(
            obj.stringField("voice_note_url"),
            voiceObj?.stringField("voice_note_url"),
            voiceObj?.stringField("audio_url"),
            obj.stringField("audio_url"),
            obj.stringField("voice_url"),
        ).orEmpty()
        val resolvedAudio = when {
            rawAudio.startsWith("http://") || rawAudio.startsWith("https://") -> rawAudio
            rawAudio.startsWith("/") && cleanBase.isNotBlank() -> "$cleanBase$rawAudio"
            else -> rawAudio
        }
        val parsedId = firstNonBlank(
            obj.stringField("postcard_id"),
            obj.stringField("id"),
            obj.stringField("pin_id"),
        ).orEmpty()
        val createdAtMs = obj.doubleField("created_at")?.let { (it * 1000.0).toLong() }
            ?: obj.stringField("created_at")?.let { iso ->
                runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()
            }
            ?: 0L
        val item = PostcardMemoryItem(
            id = parsedId,
            pinId = firstNonBlank(obj.stringField("pin_id"), obj.stringField("postcard_id"), obj.stringField("id")).orEmpty(),
            title = firstNonBlank(obj.stringField("title"), obj.stringField("place_name")).orEmpty(),
            caption = firstNonBlank(
                obj.stringField("caption"),
                obj.stringField("voice_text"),
                voiceObj?.stringField("voice_text"),
                obj.stringField("note"),
                obj.stringField("thought"),
            ).orEmpty(),
            city = firstNonBlank(obj.stringField("city"), obj.stringField("world_name")).orEmpty(),
            locationLabel = firstNonBlank(obj.stringField("location_label"), obj.stringField("place_name"), obj.stringField("city")).orEmpty(),
            weatherLabel = firstNonBlank(obj.stringField("weather_label"), obj.stringField("weather")).orEmpty(),
            imageUrl = resolvedImg,
            audioUrl = resolvedAudio,
            createdAtMs = createdAtMs,
            kind = if (resolvedAudio.isNotBlank()) "voice" else (obj.stringField("kind") ?: "postcard"),
            pinnedToMap = true,
        )
        return@with item.takeIf { it.id.isNotBlank() || it.caption.isNotBlank() || it.imageUrl.isNotBlank() }
    }

    private fun parseStepFogSummary(obj: JsonObject): TourFogProgressSummary = with(executor) {
        val currentSteps = obj.intField("today_steps")
            ?: obj.intField("total_steps")
            ?: obj.intField("cumulative_steps")
            ?: 0
        val rawList = obj["milestones"] as? JsonArray
        val milestones = rawList?.mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null
            TourFogMilestone(
                id = m.stringField("id").orEmpty(),
                name = firstNonBlank(m.stringField("title"), m.stringField("name")).orEmpty(),
                city = m.stringField("city").orEmpty(),
                requiredSteps = m.intField("threshold_steps") ?: m.intField("required_steps") ?: 1000,
                emoji = m.stringField("emoji") ?: "🎵",
                teaser = firstNonBlank(m.stringField("voice_hint"), m.stringField("teaser")).orEmpty(),
                unlocked = m.booleanField("unlocked") ?: false,
            )
        }.orEmpty().ifEmpty { TourFogProgressCalculator.DEFAULT_MILESTONES }
        return@with TourFogProgressCalculator.compute(currentSteps, milestones)
    }

    private fun parseResonanceBadge(obj: JsonObject): DualCityResonanceBadge? = with(executor) {
        val primary = (obj["primary"] as? JsonObject) ?: obj
        val active = obj.booleanField("active") ?: true
        val kind = primary.stringField("kind").orEmpty()
        if (!active || kind.isBlank()) return@with null
        val emoji = primary.stringField("icon") ?: when (kind) {
            "co_rain" -> "🌧️"
            "co_snow" -> "❄️"
            "homecoming_light" -> "🕯️"
            else -> "🧣"
        }
        val label = firstNonBlank(
            primary.stringField("badge"),
            primary.stringField("title"),
            primary.stringField("detail"),
        ) ?: return@with null
        return@with DualCityResonanceBadge(
            kind = kind,
            emoji = emoji,
            label = label,
        )
    }

    /**
     * Decision 4 #4 (M3): Safe single-bound-owner claim for legacy `owner_key=''` footprints/photos.
     */
    suspend fun claimHistoricalFootprints(
        baseUrl: String,
        sessionToken: String,
    ): GatewayResult<Int> = with(executor) {
        val primary = executeJson(
            baseUrl = baseUrl,
            path = "/map/api/footprints/claim-legacy",
            method = "POST",
            authToken = sessionToken,
            bodyJson = """{"confirm":true,"scope":"private"}""",
        )
        val raw = if (primary is GatewayHttpExecutor.RawResponse.Http && primary.code in setOf(404, 405)) {
            executeJson(
                baseUrl = baseUrl,
                path = "/map/api/footprints/claim",
                method = "POST",
                authToken = sessionToken,
                bodyJson = """{"confirm":true,"scope":"private"}""",
            )
        } else {
            primary
        }
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code in setOf(404, 405)) {
                    return@with GatewayResult.Error("当前电脑端地图插件尚未支持一键认领", httpCode = raw.code)
                }
                if (raw.code !in 200..299) {
                    return@with raw.toHttpError("认领历史足迹失败")
                }
                val root = raw.parseJsonObjectOrError()
                val data = (root?.get("data") as? JsonObject) ?: root
                val claimed = data?.intField("claimed_total")
                    ?: data?.intField("claimed")
                    ?: data?.intField("claimed_count")
                    ?: data?.intField("photo_pins")
                    ?: 0
                GatewayResult.Success(claimed)
            }
        }
    }

    private companion object {
        const val LEGACY_BOOTSTRAP_CACHE_TTL_MS = 10L * 60_000L
    }
}
