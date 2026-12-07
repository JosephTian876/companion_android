package com.companion.space.feature.games

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.NetworkErrorFormatter
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

enum class GameCategory(val label: String) {
    ALL("全部"),
    BOARD("棋类"),
    STRATEGY("策略"),
    DEDUCTION("推理"),
    PARTY("派对"),
}

data class GameCatalogItem(
    val gameType: String,
    val title: String,
    val subtitle: String,
    val emoji: String,
    val stats: GameStatsRecord?,
    val isServerAvailable: Boolean,
    val category: GameCategory = GameCategory.BOARD,
    val categoryTag: String = "棋类",
    val engine: String = "",
    val source: String = "",
    val tags: List<String> = emptyList(),
    val supportsLiteUi: Boolean = false,
    val minPlayers: Int = 1,
    val maxPlayers: Int = 2,
) {
    val canonicalKind: String
        get() = gameType.substringAfter(':').ifBlank { gameType }.lowercase()
}

data class PendingGameLaunch(
    val gameType: String,
    val title: String,
    val roomUrl: String,
    val launchId: Long = 0L,
)

data class GamesUiState(
    val roleName: String = "伙伴",
    val avatarUrl: String = "",
    val isGamesServiceReady: Boolean = false,
    val isOnline: Boolean = true,
    val selectedCategory: GameCategory = GameCategory.ALL,
    val searchQuery: String = "",
    val games: List<GameCatalogItem> = emptyList(),
    val recentlyPlayedGames: List<GameCatalogItem> = emptyList(),
    val totalUserWins: Int = 0,
    val totalCompanionWins: Int = 0,
    val totalDraws: Int = 0,
    val launchingGameType: String? = null,
    val launchingGameTitle: String? = null,
    val launchingElapsedSeconds: Int = 0,
    val busyHintMessage: String? = null,
    val pendingLaunch: PendingGameLaunch? = null,
    val errorMessage: String? = null,
    val canRetryLastFailed: Boolean = false,
    val isCreatingRematch: Boolean = false,
    val rematchError: String? = null,
) {
    val filteredGames: List<GameCatalogItem>
        get() = games.filter { item ->
            val categoryMatch = selectedCategory == GameCategory.ALL || item.category == selectedCategory
            val queryMatch = searchQuery.isBlank() || GameCatalogMetadataResolver.matchesQuery(item, searchQuery)
            categoryMatch && queryMatch
        }

    val totalMatches: Int
        get() = totalUserWins + totalCompanionWins + totalDraws
}

private data class GamesInternalState(
    val selectedCategory: GameCategory = GameCategory.ALL,
    val searchQuery: String = "",
    val launchingGameType: String? = null,
    val launchingGameTitle: String? = null,
    val launchingElapsedSeconds: Int = 0,
    val busyHintMessage: String? = null,
    val pendingLaunch: PendingGameLaunch? = null,
    val errorMessage: String? = null,
    val lastFailedGame: GameCatalogItem? = null,
    val isCreatingRematch: Boolean = false,
    val rematchError: String? = null,
)

@HiltViewModel
class GamesViewModel private constructor(
    private val companionRepository: CompanionRepository,
    private val togetherRepository: TogetherRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val networkReconnectMonitor: NetworkReconnectMonitor?,
    private val authRepository: AuthRepository?,
    private val localJournalRepository: LocalJournalRepository?,
    private val clockMs: () -> Long,
) : ViewModel() {

    @Inject
    constructor(
        companionRepository: CompanionRepository,
        togetherRepository: TogetherRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        hapticEngine: HapticFeedbackEngine,
        networkReconnectMonitor: NetworkReconnectMonitor,
        authRepository: AuthRepository,
        localJournalRepository: LocalJournalRepository,
    ) : this(
        companionRepository = companionRepository,
        togetherRepository = togetherRepository,
        privacySettingsRepository = privacySettingsRepository,
        hapticEngine = hapticEngine,
        networkReconnectMonitor = networkReconnectMonitor,
        authRepository = authRepository,
        localJournalRepository = localJournalRepository,
        clockMs = System::currentTimeMillis,
    )

    /** Backwards-compatible constructor for pure JVM unit tests. */
    constructor(
        companionRepository: CompanionRepository,
        togetherRepository: TogetherRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        hapticEngine: HapticFeedbackEngine,
        clockMs: () -> Long = System::currentTimeMillis,
        authRepository: AuthRepository? = null,
        localJournalRepository: LocalJournalRepository? = null,
    ) : this(
        companionRepository = companionRepository,
        togetherRepository = togetherRepository,
        privacySettingsRepository = privacySettingsRepository,
        hapticEngine = hapticEngine,
        networkReconnectMonitor = null,
        authRepository = authRepository,
        localJournalRepository = localJournalRepository,
        clockMs = clockMs,
    )

    private val internal = MutableStateFlow(GamesInternalState())
    private val launchIdSeq = AtomicLong(1L)
    private val _launchEvents = Channel<PendingGameLaunch>(Channel.BUFFERED)
    val launchEvents: Flow<PendingGameLaunch> = _launchEvents.receiveAsFlow()

    /**
     * Emits the newly probed healthy gateway base URL whenever Wi-Fi <-> 5G <-> Tailscale roaming
     * completes so [GameRoomScreen] can seamlessly rewrite the active room origin without losing state.
     */
    private val _roamedGatewayBaseUrl = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val roamedGatewayBaseUrl: SharedFlow<String> = _roamedGatewayBaseUrl.asSharedFlow()

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var createRoomJob: Job? = null
    private var elapsedTickerJob: Job? = null
    private var rematchJob: Job? = null
    private var lastCancelledGameType: String? = null
    private var lastCancelledAtMs: Long = 0L
    private val matchDeduplicator = GameMatchResultDeduplicator()

    private val onlineFlow: StateFlow<Boolean> = networkReconnectMonitor?.isOnline ?: MutableStateFlow(true)

    init {
        if (networkReconnectMonitor != null && authRepository != null) {
            viewModelScope.launch {
                networkReconnectMonitor.transitions.collect { transition ->
                    if (transition.isOnline) {
                        probeEndpointForRoomRoaming()
                    }
                }
            }
        }
    }

    val uiState: StateFlow<GamesUiState> = combine(
        companionRepository.presence,
        companionRepository.gatewayStatus,
        privacySettingsRepository.settings,
        togetherRepository.gameStats,
        combine(internal, onlineFlow) { local, online -> local to online },
    ) { presence: CompanionPresence, gateway: GatewayStatusData?, settings: PrivacySettings, stats: List<GameStatsRecord>, localOnline: Pair<GamesInternalState, Boolean> ->
        val (local, isOnline) = localOnline
        val role = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
        val resolvedAvatar = settings.customAvatarPath.trim().ifBlank { presence.avatarUrl }
        val statsMap = buildMap {
            stats.forEach { rec ->
                val rawKey = rec.gameType.lowercase()
                put(rawKey, rec)
                val canonicalKey = rawKey.substringAfter(':')
                if (canonicalKey.isNotBlank() && !containsKey(canonicalKey)) {
                    put(canonicalKey, rec)
                }
            }
        }
        val serverGames: List<GameDescriptor> = gateway?.games?.games.orEmpty()
            .ifEmpty { companionRepository.availableGameCatalog.value }
        val serverReady = gateway?.games?.ready == true ||
            gateway?.games?.available == true ||
            companionRepository.serverGamesAvailable.value

        val dynamicGames = buildGameList(
            serverGames = serverGames,
            statsMap = statsMap,
            serverReady = serverReady,
        )
        val recentlyPlayed = dynamicGames
            .filter { (it.stats?.lastPlayedAtMs ?: 0L) > 0L }
            .sortedByDescending { it.stats?.lastPlayedAtMs ?: 0L }
            .take(6)

        val totalUserWins = stats.sumOf { it.userWins }
        val totalCompanionWins = stats.sumOf { it.companionWins }
        val totalDraws = stats.sumOf { it.draws }

        GamesUiState(
            roleName = role,
            avatarUrl = resolvedAvatar,
            isGamesServiceReady = serverReady && dynamicGames.isNotEmpty(),
            isOnline = isOnline,
            selectedCategory = local.selectedCategory,
            searchQuery = local.searchQuery,
            games = dynamicGames,
            recentlyPlayedGames = recentlyPlayed,
            totalUserWins = totalUserWins,
            totalCompanionWins = totalCompanionWins,
            totalDraws = totalDraws,
            launchingGameType = local.launchingGameType,
            launchingGameTitle = local.launchingGameTitle,
            launchingElapsedSeconds = local.launchingElapsedSeconds,
            busyHintMessage = local.busyHintMessage,
            pendingLaunch = local.pendingLaunch,
            errorMessage = local.errorMessage,
            canRetryLastFailed = local.lastFailedGame != null,
            isCreatingRematch = local.isCreatingRematch,
            rematchError = local.rematchError,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GamesUiState(),
    )

    /**
     * 100% server-driven dynamic game catalog builder (ZERO hardcoded 19-game blind fallback).
     * Deduplicates by full normalized `rawGameType` (e.g. `native_v2:gomoku` vs `ext:gomoku`)
     * so built-in V2 games and external 62+ plugin games coexist cleanly while preserving exact
     * server `game_type` prefixes on outbound requests.
     */
    internal fun buildGameList(
        serverGames: List<GameDescriptor>,
        statsMap: Map<String, GameStatsRecord>,
        serverReady: Boolean,
    ): List<GameCatalogItem> {
        val seenRawIds = linkedSetOf<String>()
        val result = mutableListOf<GameCatalogItem>()

        serverGames.forEach { desc ->
            if (!desc.enabled) return@forEach
            val rawType = desc.resolvedId.trim()
            if (rawType.isBlank() || !seenRawIds.add(rawType.lowercase())) return@forEach
            val canonical = desc.canonicalKind
            val matchedStats = statsMap[rawType.lowercase()] ?: statsMap[canonical]
            result += GameCatalogMetadataResolver.resolve(
                descriptor = desc,
                stats = matchedStats,
                serverReady = serverReady,
            )
        }
        return result
    }

    fun onSearchQueryChanged(query: String) {
        internal.update { it.copy(searchQuery = query) }
    }

    fun clearSearchQuery() {
        internal.update { it.copy(searchQuery = "") }
    }

    fun selectCategory(category: GameCategory) {
        if (internal.value.selectedCategory == category) return
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(selectedCategory = category) }
    }

    fun launchGame(game: GameCatalogItem) {
        val currentLaunching = internal.value.launchingGameType
        if (currentLaunching != null) {
            if (currentLaunching != game.gameType) {
                hapticEngine.perform(HapticEmotion.TAB_TICK)
                val activeTitle = internal.value.launchingGameTitle ?: "当前游戏"
                internal.update {
                    it.copy(
                        busyHintMessage = "正在准备「$activeTitle」，点上方「取消」即可切换其他游戏",
                    )
                }
            }
            return
        }

        // Enforce 30-second cancel cooldown for the SAME gameType so re-tapping after cancel
        // reuses the original stable request_id instead of triggering HTTP 409 on max_private_rooms: 1!
        val nowMs = clockMs()
        val prevCancelled = lastCancelledGameType
        if (!prevCancelled.isNullOrBlank()) {
            val sameGame = prevCancelled.equals(game.gameType, ignoreCase = true)
            val withinCooldown = (nowMs - lastCancelledAtMs) in 0L until CANCEL_REQUEST_ID_COOLDOWN_MS
            if (!sameGame || !withinCooldown) {
                togetherRepository.clearPendingGameRequestId(prevCancelled)
            }
            lastCancelledGameType = null
            lastCancelledAtMs = 0L
        }

        // Switching to a different game clears any abandoned failed game's pending request_id!
        val prevFailed = internal.value.lastFailedGame
        if (prevFailed != null && !prevFailed.gameType.equals(game.gameType, ignoreCase = true)) {
            togetherRepository.clearPendingGameRequestId(prevFailed.gameType)
        }
        togetherRepository.clearAllPendingGameRequestIds(exceptGameType = game.gameType)
        startCreateJobForGame(game)
    }

    /**
     * Cancels any in-flight game room creation while preserving the pending `request_id` for a
     * 30-second cooldown window in case the user quickly re-launches the same game while the
     * gateway is still warming up the room/tunnel (prevents HTTP 409 duplicate-room collision).
     */
    fun cancelGameLaunch() {
        val cancelledType = internal.value.launchingGameType
        createRoomJob?.cancel()
        createRoomJob = null
        elapsedTickerJob?.cancel()
        elapsedTickerJob = null
        if (!cancelledType.isNullOrBlank()) {
            lastCancelledGameType = cancelledType
            lastCancelledAtMs = clockMs()
        }
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update {
            it.copy(
                launchingGameType = null,
                launchingGameTitle = null,
                launchingElapsedSeconds = 0,
                busyHintMessage = null,
            )
        }
    }

    fun retryLastFailedGame() {
        val target = internal.value.lastFailedGame ?: return
        if (internal.value.launchingGameType != null) return
        // Preserves target game's idempotent request_id when server returned uncertain=true
        startCreateJobForGame(target)
    }

    private fun startCreateJobForGame(game: GameCatalogItem) {
        elapsedTickerJob?.cancel()
        createRoomJob?.cancel()

        internal.update {
            it.copy(
                launchingGameType = game.gameType,
                launchingGameTitle = game.title,
                launchingElapsedSeconds = 0,
                busyHintMessage = null,
                errorMessage = null,
                lastFailedGame = null,
            )
        }

        elapsedTickerJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                internal.update { cur ->
                    if (cur.launchingGameType == game.gameType) {
                        cur.copy(launchingElapsedSeconds = cur.launchingElapsedSeconds + 1)
                    } else {
                        cur
                    }
                }
            }
        }

        createRoomJob = viewModelScope.launch {
            try {
                val res = withTimeoutOrNull(ROOM_CREATE_UX_TIMEOUT_MS) {
                    togetherRepository.createGameRoom(game.gameType)
                }
                elapsedTickerJob?.cancel()
                elapsedTickerJob = null

                when (res) {
                    is GatewayResult.Success -> {
                        togetherRepository.clearPendingGameRequestId(game.gameType)
                        hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                        val launch = PendingGameLaunch(
                            gameType = game.gameType,
                            title = game.title,
                            roomUrl = res.data.url,
                            launchId = launchIdSeq.getAndIncrement(),
                        )
                        internal.update {
                            it.copy(
                                launchingGameType = null,
                                launchingGameTitle = null,
                                launchingElapsedSeconds = 0,
                                busyHintMessage = null,
                                lastFailedGame = null,
                                pendingLaunch = launch,
                            )
                        }
                        _launchEvents.trySend(launch)
                    }

                    is GatewayResult.Error -> {
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                        val friendlyMessage = formatUserFriendlyGameError(
                            rawMessage = res.message,
                            uncertain = res.uncertain,
                            gameTitle = game.title,
                        )
                        internal.update {
                            it.copy(
                                launchingGameType = null,
                                launchingGameTitle = null,
                                launchingElapsedSeconds = 0,
                                busyHintMessage = null,
                                lastFailedGame = game,
                                errorMessage = friendlyMessage,
                            )
                        }
                    }

                    null -> {
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                        internal.update {
                            it.copy(
                                launchingGameType = null,
                                launchingGameTitle = null,
                                launchingElapsedSeconds = 0,
                                busyHintMessage = null,
                                lastFailedGame = game,
                                errorMessage = "创建「${game.title}」房间超时，请检查电脑端陪伴插件状态后点「重试」",
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                elapsedTickerJob?.cancel()
                elapsedTickerJob = null
                throw ce
            }
        }
    }

    /**
     * Creates a fresh room in-place for `再来一局` inside [GameRoomScreen].
     * Prefers V2 7.x `POST /game/room/{room_id}/rematch` when [roomId] is present,
     * falling back transparently to `POST /game/room/create` on 404.
     */
    fun createRematchRoom(
        gameType: String,
        gameTitle: String,
        roomId: String = "",
        onRoomReady: (newRoomUrl: String) -> Unit,
    ) {
        if (internal.value.isCreatingRematch) return
        rematchJob?.cancel()
        togetherRepository.clearPendingGameRequestId(gameType)
        rematchJob = viewModelScope.launch {
            internal.update { it.copy(isCreatingRematch = true, rematchError = null) }
            val res = withTimeoutOrNull(ROOM_CREATE_UX_TIMEOUT_MS) {
                if (roomId.isNotBlank()) {
                    togetherRepository.rematchGameRoom(roomId, gameType)
                } else {
                    togetherRepository.createGameRoom(gameType)
                }
            }
            when (res) {
                is GatewayResult.Success -> {
                    togetherRepository.clearPendingGameRequestId(gameType)
                    hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                    internal.update { it.copy(isCreatingRematch = false, rematchError = null) }
                    onRoomReady(res.data.resolvedUrl)
                }
                is GatewayResult.Error -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    val friendly = formatUserFriendlyGameError(
                        rawMessage = res.message,
                        uncertain = res.uncertain,
                        gameTitle = gameTitle,
                    )
                    internal.update {
                        it.copy(
                            isCreatingRematch = false,
                            rematchError = friendly,
                        )
                    }
                }
                null -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    internal.update {
                        it.copy(
                            isCreatingRematch = false,
                            rematchError = "创建「$gameTitle」新对局超时，请检查电脑端插件状态后重试",
                        )
                    }
                }
            }
        }
    }

    /**
     * Ironclad unconditional exit from an active game room:
     * 1. Synchronously cancels rematch & clears `pendingLaunch` + `request_id` for `gameType`
     *    so `GamesScreen` can NEVER bounce the user back into `GameRoomScreen`.
     * 2. Fire-and-forgets `togetherRepository.endGameRoom(roomUrl)` on an independent
     *    `NonCancellable` coroutine bounded to 5s, swallowing all errors cleanly.
     * 3. Invokes [onExited] synchronously & unconditionally so exit NEVER blocks or traps the user!
     */
    fun exitActiveRoom(
        gameType: String,
        roomUrl: String,
        onExited: () -> Unit,
    ) {
        rematchJob?.cancel()
        rematchJob = null
        internal.update {
            it.copy(
                pendingLaunch = null,
                isCreatingRematch = false,
                rematchError = null,
            )
        }
        if (gameType.isNotBlank()) {
            togetherRepository.clearPendingGameRequestId(gameType)
        }
        if (roomUrl.isNotBlank()) {
            cleanupScope.launch {
                withContext(NonCancellable) {
                    withTimeoutOrNull(EXIT_ROOM_NOTIFY_TIMEOUT_MS) {
                        runCatching { togetherRepository.endGameRoom(roomUrl) }
                    }
                }
            }
        }
        onExited()
    }

    /**
     * Automatically records a match outcome strictly ONCE per `roomId` (deduplicated).
     * Returns the canonical outcome (`"win"` | `"loss"` | `"draw"`) if newly recorded, else `null`.
     */
    fun recordAutomaticMatchResult(
        roomId: String,
        gameType: String,
        gameTitle: String,
        rawWinner: String,
    ): String? {
        val outcome = GameRoomBridge.normalizeOutcome(rawWinner, uiState.value.roleName) ?: return null
        if (!matchDeduplicator.tryClaim(roomId)) return null
        recordOutcome(gameType, gameTitle, outcome)
        return outcome
    }

    fun consumePendingLaunch() {
        internal.update { it.copy(pendingLaunch = null) }
    }

    fun recordOutcome(gameType: String, gameTitle: String, outcome: String) {
        viewModelScope.launch {
            togetherRepository.recordGameOutcome(gameType, gameTitle, outcome)
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
        }
    }

    suspend fun validateRoomUrlOnIo(url: String): Result<String> =
        companionRepository.validateRoomUrlOnIo(url)

    /**
     * Probes healthy gateway endpoints (LAN <-> Tailscale/5G) and emits the winning base URL
     * to [roamedGatewayBaseUrl] so active game rooms hot-swap their origin cleanly.
     */
    suspend fun probeEndpointForRoomRoaming(): String? {
        val repo = authRepository ?: return null
        val healthy = runCatching { repo.probeAndSwitchHealthyEndpoint() }.getOrNull()?.trim()
        if (!healthy.isNullOrBlank()) {
            _roamedGatewayBaseUrl.tryEmit(healthy)
            return healthy
        }
        return null
    }

    /**
     * Persists a completed game match locally into 「时光手记」 (Room `diary_entries`) as a warm draft
     * with ZERO network calls. Invokes [onSaved] with the inserted local note ID on success.
     */
    fun saveMatchResultToJournal(
        gameType: String,
        gameTitle: String,
        outcome: String,
        summary: String = "",
        onSaved: (Long) -> Unit = {},
    ) {
        val journal = localJournalRepository ?: return
        val partner = uiState.value.roleName
        val draft = GameRoomBridge.buildMatchMemoryDraft(
            gameType = gameType,
            gameTitle = gameTitle,
            outcome = outcome,
            partnerName = partner,
            summary = summary,
            nowMs = clockMs(),
        )
        viewModelScope.launch {
            val savedId = runCatching { journal.upsert(draft) }.getOrNull() ?: return@launch
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
            onSaved(savedId)
        }
    }

    fun clearError() {
        val prevFailed = internal.value.lastFailedGame
        if (prevFailed != null) {
            togetherRepository.clearPendingGameRequestId(prevFailed.gameType)
        }
        internal.update {
            it.copy(
                errorMessage = null,
                rematchError = null,
                busyHintMessage = null,
                lastFailedGame = null,
            )
        }
    }

    internal fun formatUserFriendlyGameError(
        rawMessage: String,
        uncertain: Boolean,
        gameTitle: String,
    ): String {
        if (uncertain) {
            return NetworkErrorFormatter.ROOM_SYNC_UNCERTAIN_MESSAGE
        }
        val sanitized = NetworkErrorFormatter.sanitizeRawMessage(rawMessage)
        return sanitized.ifBlank {
            "电脑端尚未启用小游戏服务，或创建「$gameTitle」房间失败，请检查电脑端陪伴插件状态后重试"
        }
    }

    override fun onCleared() {
        createRoomJob?.cancel()
        elapsedTickerJob?.cancel()
        rematchJob?.cancel()
        cleanupScope.cancel()
        super.onCleared()
    }

    internal fun isCleanupScopeActiveForTest(): Boolean = cleanupScope.isActive

    companion object {
        /** Aligned with GatewayApiClient.LONG_REQUEST_READ_TIMEOUT_SEC (90s) and 60s tunnel cold-start. */
        const val ROOM_CREATE_UX_TIMEOUT_MS = 90_000L
        const val EXIT_ROOM_NOTIFY_TIMEOUT_MS = 5_000L
        /** Preserves pending request_id for 30s after cancel to prevent 409 duplicate rooms on fast retry. */
        const val CANCEL_REQUEST_ID_COOLDOWN_MS = 30_000L
    }
}
