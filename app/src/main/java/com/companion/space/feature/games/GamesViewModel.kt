package com.companion.space.feature.games

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.NetworkErrorFormatter
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
    val selectedCategory: GameCategory = GameCategory.ALL,
    val games: List<GameCatalogItem> = emptyList(),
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
        get() = if (selectedCategory == GameCategory.ALL) {
            games
        } else {
            games.filter { it.category == selectedCategory }
        }

    val totalMatches: Int
        get() = totalUserWins + totalCompanionWins + totalDraws
}

private data class GamesInternalState(
    val selectedCategory: GameCategory = GameCategory.ALL,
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
class GamesViewModel @Inject constructor(
    private val companionRepository: CompanionRepository,
    private val togetherRepository: TogetherRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val hapticEngine: HapticFeedbackEngine,
) : ViewModel() {

    private val internal = MutableStateFlow(GamesInternalState())
    private val launchIdSeq = AtomicLong(1L)
    private val _launchEvents = Channel<PendingGameLaunch>(Channel.BUFFERED)
    val launchEvents: Flow<PendingGameLaunch> = _launchEvents.receiveAsFlow()

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var createRoomJob: Job? = null
    private var elapsedTickerJob: Job? = null
    private var rematchJob: Job? = null
    private val matchDeduplicator = GameMatchResultDeduplicator()

    private val builtInDefaults: List<BuiltInGameMeta> = BuiltInGamesCatalog.all

    val uiState: StateFlow<GamesUiState> = combine(
        companionRepository.presence,
        companionRepository.gatewayStatus,
        privacySettingsRepository.settings,
        togetherRepository.gameStats,
        internal,
    ) { presence: CompanionPresence, gateway: GatewayStatusData?, settings: PrivacySettings, stats: List<GameStatsRecord>, local: GamesInternalState ->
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
        val serverReady = gateway?.games?.ready == true || gateway?.games?.available == true

        val mergedGames = buildGameList(
            serverGames = serverGames,
            statsMap = statsMap,
            serverReady = serverReady,
        )

        val totalUserWins = stats.sumOf { it.userWins }
        val totalCompanionWins = stats.sumOf { it.companionWins }
        val totalDraws = stats.sumOf { it.draws }

        GamesUiState(
            roleName = role,
            avatarUrl = resolvedAvatar,
            isGamesServiceReady = serverReady,
            selectedCategory = local.selectedCategory,
            games = mergedGames,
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

    internal fun buildGameList(
        serverGames: List<GameDescriptor>,
        statsMap: Map<String, GameStatsRecord>,
        serverReady: Boolean,
    ): List<GameCatalogItem> {
        val defaultByType = builtInDefaults.associateBy { it.type }
        val seenCanonical = linkedSetOf<String>()
        val result = mutableListOf<GameCatalogItem>()

        serverGames.forEach { desc ->
            if (!desc.enabled) return@forEach
            val rawType = desc.resolvedId.trim()
            val canonical = desc.canonicalKind
            if (rawType.isBlank() || canonical.isBlank() || !seenCanonical.add(canonical)) return@forEach
            val meta = defaultByType[canonical]
            val serverDesc = desc.description.trim()
            val resolvedSubtitle = when {
                serverDesc.isNotBlank() && serverDesc != GENERIC_SERVER_GAME_DESC -> serverDesc
                meta != null -> meta.subtitle
                else -> "一起开一局轻松互动游戏"
            }
            result += GameCatalogItem(
                gameType = rawType,
                title = desc.resolvedTitle.ifBlank { meta?.title ?: canonical },
                subtitle = resolvedSubtitle,
                emoji = desc.icon.ifBlank { meta?.emoji ?: "🎲" },
                stats = statsMap[rawType.lowercase()] ?: statsMap[canonical],
                isServerAvailable = true,
                category = meta?.category ?: GameCategory.PARTY,
                categoryTag = meta?.categoryTag ?: "派对",
            )
        }

        builtInDefaults.forEach { meta ->
            if (seenCanonical.add(meta.type)) {
                result += GameCatalogItem(
                    gameType = meta.type,
                    title = meta.title,
                    subtitle = meta.subtitle,
                    emoji = meta.emoji,
                    stats = statsMap[meta.type],
                    isServerAvailable = serverReady,
                    category = meta.category,
                    categoryTag = meta.categoryTag,
                )
            }
        }
        return result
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

        // Switching to a different game clears any abandoned failed game's pending request_id!
        val prevFailed = internal.value.lastFailedGame
        if (prevFailed != null && prevFailed.canonicalKind != game.canonicalKind) {
            togetherRepository.clearPendingGameRequestId(prevFailed.gameType)
        }
        togetherRepository.clearAllPendingGameRequestIds(exceptGameType = game.gameType)
        startCreateJobForGame(game)
    }

    /**
     * Immediately cancels any in-flight game room creation (and aborts the underlying OkHttp call),
     * clearing stale request_ids and resetting UI state so the user can select another game cleanly.
     */
    fun cancelGameLaunch() {
        val cancelledType = internal.value.launchingGameType
        createRoomJob?.cancel()
        createRoomJob = null
        elapsedTickerJob?.cancel()
        elapsedTickerJob = null
        if (!cancelledType.isNullOrBlank()) {
            togetherRepository.clearPendingGameRequestId(cancelledType)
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
     */
    fun createRematchRoom(
        gameType: String,
        gameTitle: String,
        onRoomReady: (newRoomUrl: String) -> Unit,
    ) {
        if (internal.value.isCreatingRematch) return
        rematchJob?.cancel()
        togetherRepository.clearPendingGameRequestId(gameType)
        rematchJob = viewModelScope.launch {
            internal.update { it.copy(isCreatingRematch = true, rematchError = null) }
            val res = withTimeoutOrNull(ROOM_CREATE_UX_TIMEOUT_MS) {
                togetherRepository.createGameRoom(gameType)
            }
            when (res) {
                is GatewayResult.Success -> {
                    togetherRepository.clearPendingGameRequestId(gameType)
                    hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                    internal.update { it.copy(isCreatingRematch = false, rematchError = null) }
                    onRoomReady(res.data.url)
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

    companion object {
        /** Aligned with GatewayApiClient.LONG_REQUEST_READ_TIMEOUT_SEC (90s) and 60s tunnel cold-start. */
        const val ROOM_CREATE_UX_TIMEOUT_MS = 90_000L
        const val EXIT_ROOM_NOTIFY_TIMEOUT_MS = 5_000L
        private const val GENERIC_SERVER_GAME_DESC = "陪伴游戏房间"
    }
}
