package com.companion.space.data.repository.impl

import android.content.Context
import android.content.SharedPreferences
import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.database.WatchResumeDao
import com.companion.space.core.database.WatchResumeEntity
import com.companion.space.core.model.GameRoomCreateRequest
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.RoomCreateRequest
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.RoomInviteRequest
import com.companion.space.core.model.RoomInviteResult
import com.companion.space.core.model.RoomJoinRequest
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.di.ApplicationIoScope
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.ui.components.SafeWebViewOriginGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Simple persistent key-value store for idempotent room creation `request_id`s,
 * strictly scoped per `gameId` / `mode` key.
 */
interface IdempotentRequestStore {
    fun getOrCreate(key: String, prefix: String): String
    fun clear(key: String)
    fun clearAllWithPrefix(prefix: String, exceptKey: String? = null) {}
}

class PrefsIdempotentRequestStore(
    private val prefs: SharedPreferences,
) : IdempotentRequestStore {
    @Synchronized
    override fun getOrCreate(key: String, prefix: String): String {
        val existing = prefs.getString(key, null)?.trim()
        if (!existing.isNullOrEmpty()) return existing
        val created = "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        prefs.edit().putString(key, created).apply()
        return created
    }

    @Synchronized
    override fun clear(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun clearAllWithPrefix(prefix: String, exceptKey: String?) {
        val editor = prefs.edit()
        var changed = false
        prefs.all.keys.forEach { k ->
            if (k.startsWith(prefix) && k != exceptKey) {
                editor.remove(k)
                changed = true
            }
        }
        if (changed) editor.apply()
    }
}

class InMemoryIdempotentRequestStore : IdempotentRequestStore {
    private val map = ConcurrentHashMap<String, String>()
    override fun getOrCreate(key: String, prefix: String): String =
        map.computeIfAbsent(key) { "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(16)}" }

    override fun clear(key: String) {
        map.remove(key)
    }

    override fun clearAllWithPrefix(prefix: String, exceptKey: String?) {
        map.keys.toList().forEach { k ->
            if (k.startsWith(prefix) && k != exceptKey) {
                map.remove(k)
            }
        }
    }
}

@Singleton
class TogetherRepositoryImpl(
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val hostValidator: IoHostValidator,
    private val togetherSocketClient: TogetherSocketClient,
    private val watchResumeDao: WatchResumeDao,
    private val localBookDao: LocalBookDao,
    private val gameStatsDao: GameStatsDao,
    private val requestStore: IdempotentRequestStore,
    private val teardownScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : TogetherRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        hostValidator: IoHostValidator,
        togetherSocketClient: TogetherSocketClient,
        watchResumeDao: WatchResumeDao,
        localBookDao: LocalBookDao,
        gameStatsDao: GameStatsDao,
        @ApplicationIoScope teardownScope: CoroutineScope,
    ) : this(
        authRepository = authRepository,
        apiClient = apiClient,
        hostValidator = hostValidator,
        togetherSocketClient = togetherSocketClient,
        watchResumeDao = watchResumeDao,
        localBookDao = localBookDao,
        gameStatsDao = gameStatsDao,
        requestStore = PrefsIdempotentRequestStore(
            context.getSharedPreferences(PREFS_ROOM_REQUESTS, Context.MODE_PRIVATE),
        ),
        teardownScope = teardownScope,
    )

    override val lastWatched: Flow<WatchResumeRecord?> =
        watchResumeDao.observeLatest().map { it?.toDomain() }

    override val localBooks: Flow<List<LocalBookRecord>> =
        kotlinx.coroutines.flow.combine(localBookDao.observeAll(), authRepository.authState) { list, auth ->
            list.map { entity ->
                val confirmed = auth.hasSession && entity.serverBookId.isNotBlank() && auth.pairingId == entity.syncPairing
                entity.toDomain().copy(syncedToServer = confirmed)
            }
        }

    override val gameStats: Flow<List<GameStatsRecord>> =
        gameStatsDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun createTogetherRoom(mode: String): GatewayResult<RoomCreateResult> {
        val pairing = authRepository.authState.value.pairingId
        val reqKey = "$pairing/together/${mode.trim().lowercase()}"
        val requestId = requestStore.getOrCreate(reqKey, "req")
        val request = RoomCreateRequest(mode = mode, requestId = requestId, client = "android_native")
        val result = authRepository.executeWithAutoAuthRetry(allowEndpointFailover = true) { activeBase, token ->
            apiClient.createRoom(activeBase, token, request)
        }
        val checked = validateRoomResultUrl(authRepository.getGatewayBaseUrl(), result)
        if (pairing != authRepository.authState.value.pairingId) return GatewayResult.Error("配对已变更")
        if (checked is GatewayResult.Success && checked.data.mode.isNotBlank() && checked.data.mode != mode) {
            return GatewayResult.Error("小屋返回了其他类型的房间", uncertain = true)
        }
        handleRequestIdLifecycle(reqKey, checked)
        return checked
    }

    override suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult> =
        createGameRoom(gameType = gameType, side = null, difficulty = null, aiFill = null)

    override suspend fun createGameRoom(
        gameType: String,
        side: String?,
        difficulty: String?,
    ): GatewayResult<RoomCreateResult> =
        createGameRoom(gameType = gameType, side = side, difficulty = difficulty, aiFill = null)

    override suspend fun createGameRoom(
        gameType: String,
        side: String?,
        difficulty: String?,
        aiFill: Boolean?,
    ): GatewayResult<RoomCreateResult> {
        var baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")

        val reqKey = normalizeGameRequestKey(gameType)
        // Always discard stale pending request_ids from OTHER games so switching games never conflicts!
        requestStore.clearAllWithPrefix(GAME_REQUEST_KEY_PREFIX, exceptKey = reqKey)
        val requestId = requestStore.getOrCreate(reqKey, "game")
        val request = GameRoomCreateRequest(
            gameType = gameType,
            requestId = requestId,
            side = side?.trim()?.takeIf { it.isNotEmpty() },
            difficulty = difficulty?.trim()?.takeIf { it.isNotEmpty() },
            aiFill = aiFill,
        )
        var result = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.createGameRoom(activeBase, token, request)
        }
        baseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (result is GatewayResult.Error && result.httpCode == 0) {
            val switched = authRepository.probeAndSwitchHealthyEndpoint()
            if (!switched.isNullOrBlank() && switched != baseUrl) {
                baseUrl = switched
                result = withAutoAuthRetry(baseUrl) { activeBase, token ->
                    apiClient.createGameRoom(activeBase, token, request)
                }
            }
        }
        handleRequestIdLifecycle(reqKey, result)
        return validateRoomResultUrl(baseUrl, result)
    }

    override suspend fun rematchGameRoom(roomId: String, gameType: String): GatewayResult<RoomCreateResult> =
        rematchGameRoom(roomId = roomId, gameType = gameType, side = null, difficulty = null, force = false)

    override suspend fun rematchGameRoom(
        roomId: String,
        gameType: String,
        side: String?,
        difficulty: String?,
    ): GatewayResult<RoomCreateResult> =
        rematchGameRoom(roomId = roomId, gameType = gameType, side = side, difficulty = difficulty, force = false)

    override suspend fun rematchGameRoom(
        roomId: String,
        gameType: String,
        side: String?,
        difficulty: String?,
        force: Boolean,
    ): GatewayResult<RoomCreateResult> {
        var baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        val cleanRoomId = roomId.trim()
        if (cleanRoomId.isBlank()) {
            return createGameRoom(gameType, side = side, difficulty = difficulty)
        }
        val reqKey = "rematch_${normalizeGameRequestKey(gameType)}_${cleanRoomId}_${if (force) "f" else "n"}"
        requestStore.clearAllWithPrefix("rematch_", exceptKey = reqKey)
        val requestId = requestStore.getOrCreate(reqKey, "rematch")
        var result = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.rematchGameRoom(
                baseUrl = activeBase,
                sessionToken = token,
                roomId = cleanRoomId,
                requestId = requestId,
                gameType = gameType,
                side = side,
                difficulty = difficulty,
                force = force,
            )
        }
        baseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (result is GatewayResult.Error && result.httpCode == 0) {
            val switched = authRepository.probeAndSwitchHealthyEndpoint()
            if (!switched.isNullOrBlank() && switched != baseUrl) {
                baseUrl = switched
                result = withAutoAuthRetry(baseUrl) { activeBase, token ->
                    apiClient.rematchGameRoom(
                        baseUrl = activeBase,
                        sessionToken = token,
                        roomId = cleanRoomId,
                        requestId = requestId,
                        gameType = gameType,
                        side = side,
                        difficulty = difficulty,
                        force = force,
                    )
                }
            }
        }
        val effectiveBase = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (result is GatewayResult.Error && result.httpCode in setOf(404, 405, 501)) {
            requestStore.clear(reqKey)
            return createGameRoom(gameType, side = side, difficulty = difficulty)
        }
        handleRequestIdLifecycle(reqKey, result)
        return validateRoomResultUrl(effectiveBase, result)
    }

    override fun clearPendingGameRequestId(gameType: String) {
        if (gameType.isBlank()) return
        val normalizedKey = normalizeGameRequestKey(gameType)
        requestStore.clear(normalizedKey)
        requestStore.clearAllWithPrefix("rematch_${normalizedKey}_")
    }

    override fun clearAllPendingGameRequestIds(exceptGameType: String?) {
        val keepKey = exceptGameType?.takeIf { it.isNotBlank() }?.let(::normalizeGameRequestKey)
        requestStore.clearAllWithPrefix(GAME_REQUEST_KEY_PREFIX, exceptKey = keepKey)
        requestStore.clearAllWithPrefix("rematch_")
    }

    override suspend fun endGameRoom(roomUrl: String): GatewayResult<Boolean> =
        endGameRoom(roomUrl = roomUrl, roomId = "", visitorToken = null)

    override suspend fun endGameRoom(
        roomUrl: String,
        roomId: String,
        visitorToken: String?,
    ): GatewayResult<Boolean> {
        val cleanUrl = roomUrl.trim()
        val cleanRoomId = roomId.trim()
        if (cleanUrl.isBlank() && cleanRoomId.isBlank()) return GatewayResult.Success(true)

        val effectiveVisitorToken = visitorToken?.trim()?.takeIf { it.isNotEmpty() }
            ?: GameRoomBridge.extractVisitorToken(cleanUrl)
        val baseUrl = runCatching { authRepository.getGatewayBaseUrl() }.getOrDefault("")
        val rawToken = runCatching { authRepository.getActiveSessionToken() }.getOrNull()

        return withTimeoutOrNull(END_GAME_ROOM_TIMEOUT_MS) {
            coroutineScope {
                val directDeferred = if (cleanUrl.isNotBlank()) {
                    async {
                        val baseHost = runCatching { URI(baseUrl.trim()).host?.lowercase().orEmpty() }.getOrDefault("")
                        val resolvedUrl = when {
                            cleanUrl.startsWith("/") -> rewriteLoopbackRoomUrl(baseUrl, cleanUrl)
                            baseHost.isNotBlank() && baseHost !in LOOPBACK_HOSTS -> rewriteLoopbackRoomUrl(baseUrl, cleanUrl)
                            else -> cleanUrl
                        }
                        val scopedToken = if (
                            SafeWebViewOriginGuard.isSameOrigin(
                                SafeWebViewOriginGuard.extractOrigin(baseUrl),
                                resolvedUrl,
                            )
                        ) {
                            rawToken
                        } else {
                            null
                        }
                        runCatching { apiClient.closeNativeGameRoom(resolvedUrl, scopedToken, effectiveVisitorToken) }
                            .getOrElse { GatewayResult.Error(it.message ?: "room teardown failed") }
                    }
                } else {
                    null
                }

                val gatewayDeferred = if (cleanRoomId.isNotBlank() && baseUrl.isNotBlank() && !rawToken.isNullOrBlank()) {
                    async {
                        runCatching {
                            apiClient.leaveGameRoom(
                                baseUrl = baseUrl,
                                sessionToken = rawToken,
                                roomId = cleanRoomId,
                                visitorToken = effectiveVisitorToken,
                            )
                        }.getOrElse { GatewayResult.Error(it.message ?: "gateway leave failed") }
                    }
                } else {
                    null
                }

                val directRes = directDeferred?.await()
                val gatewayRes = gatewayDeferred?.await()
                when {
                    directRes is GatewayResult.Success || gatewayRes is GatewayResult.Success ->
                        GatewayResult.Success(true)
                    directRes != null -> directRes
                    gatewayRes != null -> gatewayRes
                    else -> GatewayResult.Success(true)
                }
            }
        } ?: GatewayResult.Success(true)
    }

    override fun fireAndForgetEndGameRoom(
        roomUrl: String,
        roomId: String,
        visitorToken: String?,
    ): Job {
        val cleanUrl = roomUrl.trim()
        val cleanRoomId = roomId.trim()
        if (cleanUrl.isBlank() && cleanRoomId.isBlank()) {
            return CompletableDeferred(Unit)
        }
        return teardownScope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) {
                withTimeoutOrNull(END_GAME_ROOM_TIMEOUT_MS) {
                    runCatching { endGameRoom(cleanUrl, cleanRoomId, visitorToken) }
                }
            }
        }
    }

    override suspend fun inviteRoom(
        mode: String,
        title: String,
        roomUrl: String,
    ): GatewayResult<RoomInviteResult> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        val req = RoomInviteRequest(
            mode = mode,
            title = title,
            roomUrl = roomUrl,
            requestId = "inv_${UUID.randomUUID().toString().replace("-", "").take(12)}",
        )
        val res = withAutoAuthRetry(baseUrl) { activeBase, token -> apiClient.inviteRoom(activeBase, token, req) }
        val effectiveBase = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        if (res is GatewayResult.Success && res.data.url.isNotBlank()) {
            val rewritten = rewriteLoopbackRoomUrl(effectiveBase, res.data.url)
            val safeUrl = hostValidator.validateUrl(rewritten).getOrElse { return GatewayResult.Error(it.message ?: "房间地址未通过安全校验") }
            return GatewayResult.Success(res.data.copy(url = safeUrl))
        }
        return res
    }

    override suspend fun joinRoomInvitation(invitationId: String): GatewayResult<RoomCreateResult> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        val cleanId = invitationId.trim()
        if (cleanId.isBlank()) return GatewayResult.Error("房间邀请编号无效")
        val reqKey = authRepository.authState.value.pairingId + "/join/" + cleanId
        val requestId = requestStore.getOrCreate(reqKey, "join")
        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
            apiClient.joinRoom(
                baseUrl = activeBase,
                sessionToken = token,
                request = RoomJoinRequest(invitationId = cleanId, requestId = requestId),
            )
        }
        val effectiveBase = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
        val validated = validateRoomResultUrl(effectiveBase, res)
        handleRequestIdLifecycle(reqKey, validated)
        return validated
    }

    override suspend fun saveWatchProgress(record: WatchResumeRecord) {
        watchResumeDao.upsert(WatchResumeEntity.fromDomain(record))
    }

    override suspend fun recordRound(identity: String, gameType: String, title: String, outcome: String): String =
        recordRound(identity, gameType, title, outcome, roundNumber = 1, roomId = "")

    override suspend fun recordRound(
        identity: String,
        gameType: String,
        title: String,
        outcome: String,
        roundNumber: Int,
        roomId: String,
    ): String = gameStatsDao.recordRound(identity, gameType, title, outcome, roundNumber, roomId)

    override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) {
        recordRound(UUID.randomUUID().toString(), gameType, gameTitle, outcome)
    }

    override suspend fun saveImportedBook(book: LocalBookRecord): Long =
        localBookDao.upsert(LocalBookEntity.fromDomain(book))

    override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) {
        localBookDao.updateProgress(
            bookId = bookId,
            chapterTitle = chapterTitle,
            paragraphIndex = paragraphIndex,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    override suspend fun uploadBookToTogether(
        roomId: String,
        resumeToken: String,
        fileName: String,
        bytes: ByteArray,
    ): GatewayResult<String> {
        val owner = authRepository.authState.value
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
        return withAutoAuthRetry(baseUrl) { activeBase, token ->
            if (authRepository.authState.value.pairingId != owner.pairingId) return@withAutoAuthRetry GatewayResult.Error("已更换小屋")
            apiClient.importNovelToTogether(
                baseUrl = activeBase,
                sessionToken = token,
                roomId = roomId,
                resumeToken = resumeToken,
                fileName = fileName,
                bytes = bytes,
            )
        }
    }

    override suspend fun importBookToTogetherRoom(
        roomUrl: String,
        fileName: String,
        bytes: ByteArray,
    ): GatewayResult<String> {
        val owner = authRepository.authState.value.pairingId
        val handshake = togetherSocketClient.openAndAwaitReady(
            roomUrl = roomUrl,
            expectedMode = "novel",
            timeoutMs = 10_000L,
        )
        val ready = handshake.getOrElse { err ->
            return GatewayResult.Error(err.message ?: "共读房间握手失败，无法获取上传凭证")
        }
        return try {
            if (owner != authRepository.authState.value.pairingId || ready.memberRole != "owner" || !togetherSocketClient.onPairedGateway) {
                return GatewayResult.Error("请在自己的共读房间里选择上传")
            }
            uploadBookToTogether(
                roomId = ready.roomId,
                resumeToken = ready.resumeToken,
                fileName = fileName,
                bytes = bytes,
            )
        } finally {
            togetherSocketClient.disconnect()
        }
    }

    override suspend fun markBookSynced(book: LocalBookRecord, pairing: String, remoteId: String): Boolean {
        if (pairing.isBlank() || remoteId.isBlank() || authRepository.authState.value.pairingId != pairing) return false
        return localBookDao.markSynced(book.id, book.localPath, pairing, remoteId) == 1
    }

    private fun handleRequestIdLifecycle(
        reqKey: String,
        result: GatewayResult<RoomCreateResult>,
    ) {
        when (result) {
            is GatewayResult.Success -> requestStore.clear(reqKey)
            is GatewayResult.Error -> {
                // V2 7.x hard idempotency contract: ALWAYS preserve original request_id whenever
                // `uncertain == true` (regardless of HTTP status: 409/504/408/200/network drop)!
                val isConflict = result.errorCode.contains("request_conflict", ignoreCase = true)
                val shouldKeepForIdempotentRetry =
                    result.uncertain || (!isConflict && (result.httpCode == 0 || result.httpCode in 500..599))
                if (!shouldKeepForIdempotentRetry) {
                    requestStore.clear(reqKey)
                }
            }
        }
    }

    internal suspend fun validateRoomResultUrl(
        baseUrl: String,
        result: GatewayResult<RoomCreateResult>,
    ): GatewayResult<RoomCreateResult> {
        if (result !is GatewayResult.Success) return result
        val rawUrl = result.data.resolvedUrl.trim()
        if (rawUrl.isBlank()) return GatewayResult.Error("小屋未确认房间地址，请稍后重试", uncertain = true)

        val rewritten = rewriteLoopbackRoomUrl(baseUrl, rawUrl)
        val validated = hostValidator.validateUrl(rewritten)
        return validated.fold(
            onSuccess = { safeUrl -> GatewayResult.Success(result.data.copy(url = safeUrl)) },
            onFailure = { GatewayResult.Error("房间地址未通过安全校验", uncertain = true) },
        )
    }

    private suspend fun <T> withAutoAuthRetry(
        initialBaseUrl: String,
        call: suspend (activeBaseUrl: String, token: String) -> GatewayResult<T>,
    ): GatewayResult<T> = authRepository.executeWithAutoAuthRetry(initialBaseUrl, call = call)

    companion object {
        private const val PREFS_ROOM_REQUESTS = "companion_requests"
        private const val GAME_REQUEST_KEY_PREFIX = "game_"
        private const val END_GAME_ROOM_TIMEOUT_MS = 5_000L
        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "[::1]", "0.0.0.0")

        internal fun normalizeGameRequestKey(gameType: String): String {
            // Preserve engine prefix (e.g. `native_v2:gomoku` vs `ext:gomoku`) so dual-engine rooms never collide.
            val clean = gameType.trim().lowercase()
            return "$GAME_REQUEST_KEY_PREFIX$clean"
        }

        /**
         * Resolves relative room URLs and rewrites loopback hosts (`127.0.0.1`, `localhost`, `::1`, `0.0.0.0`)
         * emitted by upstream/local servers to the active [gatewayBaseUrl]'s scheme, host, and port while
         * strictly preserving the raw path and query string.
         */
        fun rewriteLoopbackRoomUrl(gatewayBaseUrl: String, rawRoomUrl: String): String {
            val trimmedRoom = rawRoomUrl.trim()
            if (trimmedRoom.isBlank()) return ""
            val cleanBase = gatewayBaseUrl.trim().trimEnd('/')
            if (trimmedRoom.startsWith("/")) {
                return if (cleanBase.isNotBlank()) "$cleanBase$trimmedRoom" else trimmedRoom
            }

            val roomUri = runCatching { URI(trimmedRoom) }.getOrNull() ?: return trimmedRoom
            val host = roomUri.host?.lowercase()?.trim().orEmpty()
            if (host !in LOOPBACK_HOSTS || cleanBase.isBlank()) {
                return trimmedRoom
            }
            val baseUri = runCatching { URI(cleanBase) }.getOrNull() ?: return trimmedRoom
            val baseScheme = baseUri.scheme ?: return trimmedRoom
            val baseHost = baseUri.host ?: return trimmedRoom
            val portPart = if (baseUri.port != -1) ":${baseUri.port}" else ""
            val pathPart = roomUri.rawPath.orEmpty()
            val queryPart = roomUri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            val fragmentPart = roomUri.rawFragment?.takeIf { it.isNotBlank() }?.let { "#$it" }.orEmpty()
            return "$baseScheme://$baseHost$portPart$pathPart$queryPart$fragmentPart"
        }
    }
}
