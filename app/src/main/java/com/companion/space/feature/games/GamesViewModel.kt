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
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.di.WebViewCacheClient
import dagger.hilt.android.lifecycle.HiltViewModel
import okhttp3.OkHttpClient
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

enum class GameCategory(val label: String) {
    ALL("全部"),
    BOARD("棋类"),
    STRATEGY("策略桌游"),
    CARD_PARTY("扑克派对"),
    ARCADE("街机竞技"),
    DEDUCTION_COOP("推理合作"),
    DAILY_CHAT("日常互动"),
}

data class DailyChatCardState(
    val spec: DailyChatGameSpec,
    val isLoading: Boolean = false,
    val resultHeadline: String = "",
    val resultBadge: String = "",
    val resultBody: String = "",
    val resultChips: List<String> = emptyList(),
    val isLiveServerResult: Boolean = false,
    val isServerUnavailableNotice: Boolean = false,
    val updatedAtMs: Long = 0L,
)

data class GameCatalogItem(
    val gameType: String,
    val title: String,
    val subtitle: String,
    val emoji: String,
    val stats: GameStatsRecord?,
    val isServerAvailable: Boolean,
    val category: GameCategory = GameCategory.BOARD,
    val categoryTag: String = "棋类",
    val lucideIcon: String = "",
    val engine: String = "",
    val source: String = "",
    val tags: List<String> = emptyList(),
    val supportsLiteUi: Boolean = false,
    val supportsSolo: Boolean = false,
    val supportsCoop: Boolean = false,
    val aiFill: Boolean = false,
    val supportsSideChoice: Boolean = false,
    val minPlayers: Int = 1,
    val maxPlayers: Int = 2,
) {
    val canonicalKind: String
        get() = gameType.substringAfter(':').ifBlank { gameType }.lowercase()

    val safeDisplayEmoji: String
        get() = GameCatalogMetadataResolver.sanitizeEmojiIcon(
            iconEmoji = emoji,
            rawIcon = "",
            fallbackEmoji = StarlightGamesCatalog.webUiById[canonicalKind]?.emoji ?: "🎲",
        )
}

data class PendingGameLaunch(
    val gameType: String,
    val title: String,
    val roomUrl: String,
    val launchId: Long = 0L,
    val lobbyVisit: Long = 0L,
    val pairing: String = "",
    val expiresAt: Double? = null,
    val roomId: String = "",
)

data class GamesUiState(
    val roleName: String = "伙伴",
    val avatarUrl: String = "",
    val isGamesServiceReady: Boolean = false,
    val isOnline: Boolean = true,
    val isDailyChatCepSupported: Boolean = false,
    val supportedDailyChatActions: Set<String> = emptySet(),
    val extensionsProbed: Boolean = false,
    val selectedCategory: GameCategory = GameCategory.ALL,
    val searchQuery: String = "",
    val games: List<GameCatalogItem> = emptyList(),
    val dailyChatGames: List<DailyChatCardState> = emptyList(),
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
        get() = if (selectedCategory == GameCategory.DAILY_CHAT) {
            emptyList()
        } else {
            games.filter { item ->
                val categoryMatch = selectedCategory == GameCategory.ALL || item.category == selectedCategory
                val queryMatch = searchQuery.isBlank() || GameCatalogMetadataResolver.matchesQuery(item, searchQuery)
                categoryMatch && queryMatch
            }
        }

    val filteredDailyChatGames: List<DailyChatCardState>
        get() = if (selectedCategory != GameCategory.ALL && selectedCategory != GameCategory.DAILY_CHAT) {
            emptyList()
        } else if (searchQuery.isBlank()) {
            dailyChatGames
        } else {
            dailyChatGames.filter { card ->
                val fake = GameCatalogItem(
                    gameType = card.spec.id,
                    title = card.spec.title,
                    subtitle = card.spec.subtitle,
                    emoji = card.spec.emoji,
                    stats = null,
                    isServerAvailable = true,
                    category = GameCategory.DAILY_CHAT,
                    categoryTag = GameCategory.DAILY_CHAT.label,
                    tags = card.spec.tags,
                )
                GameCatalogMetadataResolver.matchesQuery(fake, searchQuery)
            }
        }

    val totalCatalogCount: Int
        get() = games.size + dailyChatGames.size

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
    val lastFailedSide: String? = null,
    val lastFailedDifficulty: String? = null,
    val isCreatingRematch: Boolean = false,
    val rematchError: String? = null,
    val dailyChatStates: Map<String, DailyChatCardState> = emptyMap(),
)

internal data class MatchRecordState(
    val roomUrl: String = "",
    val roomId: String = "",
    val identity: String = "",
    val result: AutoGameMatchResult? = null,
    val writing: Boolean = false,
    val recorded: Boolean = false,
    val savingNote: Boolean = false,
    val noteId: Long? = null,
    val error: String? = null,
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
    private val webViewCacheClient: OkHttpClient?,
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
        @WebViewCacheClient webViewCacheClient: OkHttpClient,
    ) : this(
        companionRepository = companionRepository,
        togetherRepository = togetherRepository,
        privacySettingsRepository = privacySettingsRepository,
        hapticEngine = hapticEngine,
        networkReconnectMonitor = networkReconnectMonitor,
        authRepository = authRepository,
        localJournalRepository = localJournalRepository,
        webViewCacheClient = webViewCacheClient,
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
        webViewCacheClient = null,
        clockMs = clockMs,
    )

    /**
     * Builds a bounded-disk-cache interceptor strictly scoped to static `/game-assets/` and
     * `/assets/` bundles so repeat game-room launches avoid re-downloading ~1.5 MB JS/CSS while
     * leaving live `/api/room/...` polling untouched.
     */
    fun createGameAssetCacheInterceptor(): SafeWebViewResourceInterceptor? {
        val cachedClient = webViewCacheClient ?: return null
        return SafeWebViewResourceInterceptor(
            okHttpClient = cachedClient,
            bearerTokenProvider = { authRepository?.peekCachedSessionToken() },
            staticAssetsOnly = true,
        )
    }

    private val internal = MutableStateFlow(GamesInternalState())
    private val launchIdSeq = AtomicLong(1L)
    private var lobbyVisit = 0L
    private var activeLaunchId = 0L

    fun enterLobby(): Long = ++lobbyVisit

    fun leaveLobby(visit: Long) {
        if (visit == lobbyVisit) lobbyVisit++
    }
    private val _launchEvents = Channel<PendingGameLaunch>(Channel.BUFFERED)
    val launchEvents: Flow<PendingGameLaunch> = _launchEvents.receiveAsFlow()

    /**
     * Emits the newly probed healthy gateway base URL whenever Wi-Fi <-> 5G <-> Tailscale roaming
     * completes so [GameRoomScreen] can seamlessly rewrite the active room origin without losing state.
     */
    private val _roamedGatewayBaseUrl = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val roamedGatewayBaseUrl: SharedFlow<String> = _roamedGatewayBaseUrl.asSharedFlow()

    private var createRoomJob: Job? = null
    private var elapsedTickerJob: Job? = null
    private var rematchJob: Job? = null
    private var lastCancelledGameType: String? = null
    private var lastCancelledAtMs: Long = 0L
    private val matchDeduplicator = GameMatchResultDeduplicator()
    private val tornDownRoomKeys = Collections.synchronizedSet(mutableSetOf<String>())
    private val match = MutableStateFlow(MatchRecordState())
    internal val matchState: StateFlow<MatchRecordState> = match

    @Volatile
    internal var lastTeardownJobForTest: Job? = null
        private set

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

    private val extensionsProbeFlow = combine(
        companionRepository.gameCompanionCepActions,
        companionRepository.extensionsProbed,
    ) { actions, probed ->
        actions to probed
    }

    val uiState: StateFlow<GamesUiState> = combine(
        companionRepository.presence,
        companionRepository.gatewayStatus,
        privacySettingsRepository.settings,
        togetherRepository.gameStats,
        combine(internal, onlineFlow, extensionsProbeFlow) { local, online, ext -> Triple(local, online, ext) },
    ) { presence: CompanionPresence, gateway: GatewayStatusData?, settings: PrivacySettings, stats: List<GameStatsRecord>, localBundle: Triple<GamesInternalState, Boolean, Pair<Set<String>, Boolean>> ->
        val (local, isOnline, extInfo) = localBundle
        val (cepActions, extProbed) = extInfo
        val inlineStatusActions = gateway?.extensions?.extractActionsForNamespace(
            "game_companion",
            "astrbot_plugin_game_companion",
        ).orEmpty()
        val effectiveCepActions = if (cepActions.isNotEmpty()) cepActions else inlineStatusActions
        val effectiveExtProbed = extProbed || gateway?.extensions != null
        val role = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
        val resolvedAvatar = settings.customAvatarPath.trim().ifBlank { presence.avatarUrl }
        val statsMap = stats.associateBy { it.gameType.lowercase() }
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

        val hasGameCompanionInstalled = serverReady || dynamicGames.isNotEmpty() || effectiveCepActions.isNotEmpty()
        val dailyCards = if (hasGameCompanionInstalled) {
            StarlightGamesCatalog.dailyChatGames.map { spec ->
                local.dailyChatStates[spec.id] ?: DailyChatCardState(spec = spec)
            }
        } else {
            emptyList()
        }

        GamesUiState(
            roleName = role,
            avatarUrl = resolvedAvatar,
            isGamesServiceReady = hasGameCompanionInstalled,
            isOnline = isOnline,
            isDailyChatCepSupported = effectiveCepActions.isNotEmpty(),
            supportedDailyChatActions = effectiveCepActions,
            extensionsProbed = effectiveExtProbed,
            selectedCategory = local.selectedCategory,
            searchQuery = local.searchQuery,
            games = dynamicGames,
            dailyChatGames = dailyCards,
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
        val byKind = serverGames.filter { it.enabled }.groupBy { it.canonicalKind }
        val seenRawIds = linkedSetOf<String>()
        val result = mutableListOf<GameCatalogItem>()

        serverGames.forEach { desc ->
            if (!desc.enabled) return@forEach
            val rawType = desc.resolvedId.trim()
            if (rawType.isBlank() || !seenRawIds.add(rawType.lowercase())) return@forEach
            val canonical = desc.canonicalKind
            val matchedStats = statsMap[rawType.lowercase()]
                ?: statsMap[canonical]?.takeIf { byKind[canonical]?.size == 1 }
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

    fun performHaptic(emotion: HapticEmotion) {
        hapticEngine.perform(emotion)
    }

    /**
     * Triggers one of the 13 native Botanical Warm Paper daily chat interactive games via
     * CEP `POST /ext/game_companion/<action>`, falling back gracefully to a warm local prompt
     * when offline or when connected to an older plugin version without CEP chat actions.
     */
    fun triggerDailyChatGame(
        spec: DailyChatGameSpec,
        userInput: String = "",
        actionOverride: String? = null,
    ) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        val current = internal.value.dailyChatStates[spec.id] ?: DailyChatCardState(spec = spec)
        internal.update { st ->
            st.copy(
                dailyChatStates = st.dailyChatStates + (spec.id to current.copy(isLoading = true)),
            )
        }
        viewModelScope.launch {
            val trimmedInput = userInput.trim()
            val actionName = actionOverride?.takeIf { it.isNotBlank() }
                ?: when {
                    spec.id == "secret_capsule" && trimmedInput.isNotBlank() -> "secret_capsule.seal"
                    spec.id == "surprise_box" && trimmedInput.isNotBlank() -> "surprise_box.prepare"
                    else -> spec.cepAction
                }
            val payload = kotlinx.serialization.json.buildJsonObject {
                put("game_id", kotlinx.serialization.json.JsonPrimitive(spec.id))
                if (trimmedInput.isNotBlank()) {
                    put("input", kotlinx.serialization.json.JsonPrimitive(trimmedInput))
                    put("text", kotlinx.serialization.json.JsonPrimitive(trimmedInput))
                    put("content", kotlinx.serialization.json.JsonPrimitive(trimmedInput))
                    if (spec.id == "number_bomb" || spec.id == "emoji_charades") {
                        put("guess", kotlinx.serialization.json.JsonPrimitive(trimmedInput))
                    }
                    if (spec.id == "surprise_box") {
                        put("note", kotlinx.serialization.json.JsonPrimitive(trimmedInput))
                    }
                }
            }
            val res = companionRepository.invokeExtensionAction(
                namespace = "game_companion",
                action = actionName,
                payload = payload,
            )
            val nowMs = clockMs()
            val updated = when (res) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                    val obj = res.data
                    val cardObj = (obj["card"] as? kotlinx.serialization.json.JsonObject) ?: obj
                    val headline = listOf("title", "headline", "fortune", "rank", "status_label", "label")
                        .firstNotNullOfOrNull { k ->
                            (cardObj[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
                                ?: (obj[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
                        } ?: "${spec.title} · 已同步小屋"
                    val badge = (cardObj["badge"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                    val body = listOf("body", "reply", "message", "text", "content", "summary", "prompt", "description")
                        .firstNotNullOfOrNull { k ->
                            (cardObj[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
                                ?: (obj[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
                        } ?: obj.toString().take(180)
                    val chips = (cardObj["chips"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { c -> c.isNotEmpty() } }
                        .orEmpty()
                    current.copy(
                        isLoading = false,
                        resultHeadline = headline,
                        resultBadge = badge,
                        resultBody = body,
                        resultChips = chips,
                        isLiveServerResult = true,
                        isServerUnavailableNotice = false,
                        updatedAtMs = nowMs,
                    )
                }
                is GatewayResult.Error -> {
                    val isUnsupported = res.httpCode in setOf(404, 405, 501) ||
                        res.errorCode == "extension_action_unsupported"
                    val noticeHeadline = if (isUnsupported) {
                        "${spec.title} · 暂未接入 App 实时同步"
                    } else {
                        "${spec.title} · 暂时无法同步"
                    }
                    val noticeBadge = if (isUnsupported) "聊天可玩" else "待重试"
                    val noticeBody = if (isUnsupported) {
                        "当前电脑端星光游戏伴侣尚未注册 App 原生日常互动动作；你可以直接在聊天中发起「${spec.title}」，或在升级扩展版本后解锁 App 一键翻牌同步。"
                    } else {
                        val sanitized = NetworkErrorFormatter.sanitizeRawMessage(res.message)
                        sanitized.ifBlank { "暂时无法连接电脑端小屋，恢复网络后点击下方按钮即可重试。" }
                    }
                    current.copy(
                        isLoading = false,
                        resultHeadline = noticeHeadline,
                        resultBadge = noticeBadge,
                        resultBody = noticeBody,
                        resultChips = emptyList(),
                        isLiveServerResult = false,
                        isServerUnavailableNotice = true,
                        updatedAtMs = nowMs,
                    )
                }
            }
            internal.update { st ->
                st.copy(dailyChatStates = st.dailyChatStates + (spec.id to updated))
            }
        }
    }

    fun launchGame(
        game: GameCatalogItem,
        side: String? = null,
        difficulty: String? = null,
    ) {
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
        startCreateJobForGame(game, side = side, difficulty = difficulty)
    }

    /**
     * Cancels any in-flight game room creation while preserving the pending `request_id` for a
     * 30-second cooldown window in case the user quickly re-launches the same game while the
     * gateway is still warming up the room/tunnel (prevents HTTP 409 duplicate-room collision).
     */
    fun cancelGameLaunch() {
        activeLaunchId = 0L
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
        startCreateJobForGame(
            game = target,
            side = internal.value.lastFailedSide,
            difficulty = internal.value.lastFailedDifficulty,
        )
    }

    private fun startCreateJobForGame(
        game: GameCatalogItem,
        side: String? = null,
        difficulty: String? = null,
    ) {
        val sequence = launchIdSeq.getAndIncrement()
        activeLaunchId = sequence
        val visit = lobbyVisit
        val pairing = authRepository?.authState?.value?.pairingId.orEmpty()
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
                lastFailedSide = side,
                lastFailedDifficulty = difficulty,
            )
        }

        elapsedTickerJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                internal.update { cur ->
                    if (activeLaunchId == sequence && cur.launchingGameType == game.gameType) {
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
                    if (side.isNullOrBlank() && difficulty.isNullOrBlank()) {
                        togetherRepository.createGameRoom(game.gameType)
                    } else {
                        togetherRepository.createGameRoom(game.gameType, side = side, difficulty = difficulty)
                    }
                }
                if (!isActive || activeLaunchId != sequence) return@launch
                elapsedTickerJob?.cancel()
                elapsedTickerJob = null
                if (pairing != authRepository?.authState?.value?.pairingId.orEmpty()) {
                    internal.update {
                        it.copy(launchingGameType = null, launchingGameTitle = null, errorMessage = "已切换小屋，请重新选择")
                    }
                    return@launch
                }

                when (res) {
                    is GatewayResult.Success -> {
                        togetherRepository.clearPendingGameRequestId(game.gameType)
                        hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                        val launch = PendingGameLaunch(
                            gameType = game.gameType,
                            title = game.title,
                            roomUrl = res.data.resolvedUrl,
                            launchId = sequence,
                            lobbyVisit = visit,
                            pairing = pairing,
                            expiresAt = res.data.expiresAt,
                            roomId = res.data.roomId,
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
            } finally {
                if (activeLaunchId == sequence) {
                    elapsedTickerJob?.cancel()
                    elapsedTickerJob = null
                }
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
        side: String? = null,
        onRoomReadyWithId: ((newRoomUrl: String, newRoomId: String) -> Unit)? = null,
        onRoomReady: (newRoomUrl: String) -> Unit = {},
    ) {
        if (internal.value.isCreatingRematch) return
        rematchJob?.cancel()
        togetherRepository.clearPendingGameRequestId(gameType)
        rematchJob = viewModelScope.launch {
            internal.update { it.copy(isCreatingRematch = true, rematchError = null) }
            val res = withTimeoutOrNull(ROOM_CREATE_UX_TIMEOUT_MS) {
                if (roomId.isNotBlank()) {
                    if (side.isNullOrBlank()) {
                        togetherRepository.rematchGameRoom(roomId, gameType)
                    } else {
                        togetherRepository.rematchGameRoom(roomId, gameType, side = side, difficulty = null)
                    }
                } else {
                    if (side.isNullOrBlank()) {
                        togetherRepository.createGameRoom(gameType)
                    } else {
                        togetherRepository.createGameRoom(gameType, side = side, difficulty = null)
                    }
                }
            }
            when (res) {
                is GatewayResult.Success -> {
                    togetherRepository.clearPendingGameRequestId(gameType)
                    hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                    internal.update { it.copy(isCreatingRematch = false, rematchError = null) }
                    onRoomReadyWithId?.invoke(res.data.resolvedUrl, res.data.roomId)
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
     * 2. Fire-and-forgets `togetherRepository.fireAndForgetEndGameRoom(...)` on the `@Singleton`
     *    application/repository IO scope (`CoroutineStart.ATOMIC` + `NonCancellable`), decoupled
     *    from `GamesViewModel.onCleared()` so popping `NavBackStackEntry` can NEVER cancel `/leave`.
     *    Deduplicated strictly once per room so double-exit (`onExited` + `DisposableEffect`)
     *    cannot fire duplicate `/leave` requests.
     * 3. Invokes [onExited] synchronously & unconditionally so exit NEVER blocks or traps the user!
     */
    fun exitActiveRoom(
        gameType: String,
        roomUrl: String,
        roomId: String = "",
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
        val resolvedRoomId = roomId.trim().ifBlank { match.value.roomId.trim() }
        dispatchRoomTeardownOnce(roomUrl = roomUrl, roomId = resolvedRoomId)
        onExited()
    }

    /**
     * Idempotent teardown hook invoked when `GameRoomScreen` leaves composition via any non-exit
     * navigation path (such as tapping `已存时光 · 查看` -> `onOpenNoteEditor`, tab replacement,
     * or external `popBackStack`). Strictly deduplicated against [exitActiveRoom].
     */
    fun notifyRoomDisposed(
        gameType: String,
        roomUrl: String,
        roomId: String = "",
    ): Boolean {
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
        val resolvedRoomId = roomId.trim().ifBlank { match.value.roomId.trim() }
        return dispatchRoomTeardownOnce(roomUrl = roomUrl, roomId = resolvedRoomId)
    }

    private fun dispatchRoomTeardownOnce(
        roomUrl: String,
        roomId: String,
        visitorToken: String? = null,
    ): Boolean {
        val cleanUrl = roomUrl.trim()
        val cleanRoomId = roomId.trim()
        if (cleanUrl.isBlank() && cleanRoomId.isBlank()) return false
        val dedupKey = cleanRoomId.ifBlank { cleanUrl }
        if (!tornDownRoomKeys.add(dedupKey)) return false
        val resolvedVisitor = visitorToken?.trim()?.takeIf { it.isNotEmpty() }
            ?: GameRoomBridge.extractVisitorToken(cleanUrl)
        lastTeardownJobForTest = togetherRepository.fireAndForgetEndGameRoom(
            roomUrl = cleanUrl,
            roomId = cleanRoomId,
            visitorToken = resolvedVisitor,
        )
        return true
    }

    /**
     * Automatically records a match outcome strictly ONCE per `roomId` (deduplicated).
     * Returns the canonical outcome (`"win"` | `"loss"` | `"draw"`) if newly recorded, else `null`.
     */
    fun changeActiveRoom(url: String, sameRound: Boolean, roomId: String = "") {
        match.update { prev ->
            val resolvedId = roomId.trim().ifBlank { if (sameRound) prev.roomId else "" }
            if (sameRound) {
                prev.copy(roomUrl = url, roomId = resolvedId)
            } else {
                if (resolvedId.isNotBlank()) tornDownRoomKeys.remove(resolvedId)
                val cleanUrl = url.trim()
                if (cleanUrl.isNotBlank()) tornDownRoomKeys.remove(cleanUrl)
                MatchRecordState(roomUrl = url, roomId = resolvedId)
            }
        }
    }

    private fun roundIdentity(roomId: String, gameType: String): String {
        val auth = authRepository?.authState?.value
        val scope = listOf(auth?.pairingId, auth?.personaId, gameType, roomId).joinToString("\u0000")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(scope.toByteArray())
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun recordAutomaticMatchResult(
        roomId: String,
        gameType: String,
        gameTitle: String,
        rawWinner: String,
        summary: String = "",
    ): String? {
        val outcome = GameRoomBridge.normalizeOutcome(rawWinner) ?: return null
        if (roomId.isBlank()) return null
        val identity = roundIdentity(roomId, gameType)
        if (!matchDeduplicator.tryClaim(identity)) return null
        match.value = MatchRecordState(
            roomUrl = match.value.roomUrl,
            identity = identity,
            result = AutoGameMatchResult(roomId, outcome, summary.trim().take(1024)),
        )
        recordCurrentRound(gameType, gameTitle)
        return outcome
    }

    fun recordCurrentRound(gameType: String, gameTitle: String) {
        val pending = match.value
        val result = pending.result ?: return
        if (pending.writing || pending.recorded || pending.identity != roundIdentity(result.roomId, gameType)) return
        match.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            val saved = runCatching {
                togetherRepository.recordRound(pending.identity, gameType, gameTitle, result.outcome)
            }.getOrNull()
            if (pending.identity != match.value.identity) return@launch
            match.update {
                it.copy(
                    writing = false, recorded = saved != null,
                    result = result.copy(outcome = saved ?: result.outcome),
                    error = if (saved == null) "本局结果尚未记录" else null,
                )
            }
            if (saved != null) hapticEngine.perform(HapticEmotion.MOMENT_SENT)
        }
    }

    fun consumePendingLaunch() {
        internal.update { it.copy(pendingLaunch = null) }
    }

    fun claimPendingLaunch(launch: PendingGameLaunch, automatic: Boolean = false): Boolean {
        if (automatic && launch.lobbyVisit != lobbyVisit) return false
        val previous = internal.value
        if (previous.pendingLaunch?.launchId != launch.launchId) return false
        if (launch.pairing != authRepository?.authState?.value?.pairingId.orEmpty() ||
            (launch.expiresAt != null && launch.expiresAt > 0.0 && launch.expiresAt * 1000 <= clockMs())
        ) {
            internal.update { it.copy(pendingLaunch = null, errorMessage = "这次准备已过期，请重新选择") }
            return false
        }
        return launch.roomUrl.isNotBlank() &&
            internal.compareAndSet(previous, previous.copy(pendingLaunch = null))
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
        val current = match.value
        if (current.savingNote) return
        current.noteId?.let { onSaved(it); return }
        if (current.result != null && current.identity != roundIdentity(current.result.roomId, gameType)) return
        match.update { it.copy(savingNote = true, error = null) }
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
            val note = if (current.identity.isBlank()) draft else draft.copy(
                stableId = java.util.UUID.nameUUIDFromBytes(("match/" + current.identity).toByteArray()).toString(),
            )
            val savedId = runCatching { journal.saveDraftOnce(note) }.getOrNull()?.takeIf { it > 0 }
            if (current.identity != match.value.identity) return@launch
            match.update {
                it.copy(
                    savingNote = false, noteId = savedId,
                    error = if (savedId == null) "手记未能保存，请重试" else null,
                )
            }
            if (savedId != null) {
                hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                onSaved(savedId)
            }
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
        super.onCleared()
    }

    internal fun hasActiveViewModelJobsForTest(): Boolean =
        createRoomJob?.isActive == true ||
            elapsedTickerJob?.isActive == true ||
            rematchJob?.isActive == true

    companion object {
        /** Aligned with GatewayApiClient.LONG_REQUEST_READ_TIMEOUT_SEC (90s) and 60s tunnel cold-start. */
        const val ROOM_CREATE_UX_TIMEOUT_MS = 90_000L
        const val EXIT_ROOM_NOTIFY_TIMEOUT_MS = 5_000L
        /** Preserves pending request_id for 30s after cancel to prevent 409 duplicate rooms on fast retry. */
        const val CANCEL_REQUEST_ID_COOLDOWN_MS = 30_000L
    }
}
