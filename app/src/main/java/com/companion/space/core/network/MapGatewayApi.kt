package com.companion.space.core.network

import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.SceneAction
import com.companion.space.core.model.SceneReply
import com.companion.space.core.security.PrivateNetworkPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

    private val mapGeneration = AtomicLong()
    private val loadingScenes = ConcurrentHashMap<Triple<Long, String, Boolean>, CompletableDeferred<GatewayResult<MapSceneState>>>()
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

    private companion object {
        const val LEGACY_BOOTSTRAP_CACHE_TTL_MS = 10L * 60_000L
    }
}
