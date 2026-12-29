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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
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

data class DailyChatQuickAction(
    val action: String,
    val label: String,
    val params: JsonObject = buildJsonObject {},
    val style: String = "secondary",
)

data class DailyChatChoiceItem(
    val label: String,
    val action: String,
    val params: JsonObject = buildJsonObject {},
)

data class DailyChatCardState(
    val spec: DailyChatGameSpec,
    val isLoading: Boolean = false,
    val resultHeadline: String = "",
    val resultBadge: String = "",
    val resultBody: String = "",
    val resultChips: List<String> = emptyList(),
    val quickActions: List<DailyChatQuickAction> = emptyList(),
    val choices: List<DailyChatChoiceItem> = emptyList(),
    val interactiveKind: String = "",
    val optionA: String = "",
    val optionB: String = "",
    val rangeLow: Int? = null,
    val rangeHigh: Int? = null,
    val needsInput: Boolean? = null,
    val inputPlaceholder: String = "",
    val submitAction: String = "",
    val botReply: String = "",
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
    val roundNumber: Int = 1,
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
    val lastFailedAiFill: Boolean? = null,
    val isCreatingRematch: Boolean = false,
    val rematchError: String? = null,
    val dailyChatStates: Map<String, DailyChatCardState> = emptyMap(),
)

internal data class MatchRecordState(
    val roomUrl: String = "",
    val roomId: String = "",
    val roundEpoch: Int = 1,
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
     * Builds a bounded-disk-cache interceptor strictly scoped to static `/game-assets/`,
     * `/game-proxy/s/assets/`, and `/assets/` bundles. Deliberately passes `{ null }` for Bearer
     * token so mobile session credentials NEVER leak into external game static requests.
     */
    fun createGameAssetCacheInterceptor(): SafeWebViewResourceInterceptor? {
        val cachedClient = webViewCacheClient ?: return null
        return SafeWebViewResourceInterceptor(
            okHttpClient = cachedClient,
            bearerTokenProvider = { null },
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

    private data class InFlightDailyRequest(
        val seq: Long,
        val isReadOnly: Boolean,
        val clientReqId: String,
        val startedAtMs: Long,
    )

    private val eventJson = Json { ignoreUnknownKeys = true }
    private val dailyChatRequestSeq = ConcurrentHashMap<String, AtomicLong>()
    private val dailyChatInFlight = ConcurrentHashMap<String, InFlightDailyRequest>()
    private val dailyChatWsDeliveredSeq = ConcurrentHashMap<String, Long>()
    private val dailyChatLastServerUpdatedAtMs = ConcurrentHashMap<String, Long>()

    private fun nextDailyChatSeq(gameId: String): Long =
        dailyChatRequestSeq.computeIfAbsent(gameId) { AtomicLong(0L) }.incrementAndGet()

    private fun currentDailyChatSeq(gameId: String): Long =
        dailyChatRequestSeq[gameId]?.get() ?: 0L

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
        viewModelScope.launch {
            companionRepository.gameCompanionLiveEvents.collect { liveEvent ->
                if (liveEvent.eventType != "ext.game_companion.card_updated") return@collect
                val payload = runCatching {
                    eventJson.parseToJsonElement(liveEvent.rawPayloadJson).jsonObject
                }.getOrNull() ?: return@collect
                if (payload["card"] !is JsonObject) return@collect
                val resolvedGameId = liveEvent.gameId.ifBlank {
                    (payload["game_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                }.trim()
                val spec = StarlightGamesCatalog.dailyChatById[resolvedGameId] ?: return@collect
                val wsClientReqId = (payload["client_req_id"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                val wsUpdatedAtMs = (payload["updated_at_ms"] as? JsonPrimitive)
                    ?.contentOrNull
                    ?.toLongOrNull()
                    ?: 0L
                val lastServerTs = dailyChatLastServerUpdatedAtMs[spec.id] ?: 0L
                val activeReq = dailyChatInFlight[spec.id]
                if (activeReq != null) {
                    // Delayed WS echo from an earlier write must NEVER swallow an in-flight read-only query.
                    if (activeReq.isReadOnly) return@collect
                    if (wsClientReqId.isNotEmpty()) {
                        // Exact client_req_id correlation (100% immune to PC-vs-phone wall-clock skew!).
                        if (wsClientReqId != activeReq.clientReqId) return@collect
                        dailyChatWsDeliveredSeq[spec.id] = activeReq.seq
                    } else {
                        // Legacy server without client_req_id: compare monotonic server timestamps only
                        // (and optionally skew-calibrated timestamp when serverClockSkewSeconds is known).
                        if (wsUpdatedAtMs > 0L && lastServerTs > 0L && wsUpdatedAtMs <= lastServerTs) {
                            return@collect
                        }
                        val skewSec: Long? = runCatching { companionRepository.serverClockSkewSeconds.value }.getOrNull()
                        if (wsUpdatedAtMs > 0L && skewSec != null) {
                            val calibratedLocalMs = wsUpdatedAtMs + skewSec * 1_000L
                            if (calibratedLocalMs < activeReq.startedAtMs - 2_000L) return@collect
                        }
                        dailyChatWsDeliveredSeq[spec.id] = activeReq.seq
                    }
                } else if (wsUpdatedAtMs > 0L && lastServerTs > 0L && wsUpdatedAtMs < lastServerTs) {
                    return@collect
                }
                if (wsUpdatedAtMs > 0L) {
                    dailyChatLastServerUpdatedAtMs.merge(spec.id, wsUpdatedAtMs, ::maxOf)
                }
                val current = internal.value.dailyChatStates[spec.id] ?: DailyChatCardState(spec = spec)
                val updated = parseDailyChatCardPayload(current, payload, clockMs())
                internal.update { st ->
                    st.copy(dailyChatStates = st.dailyChatStates + (spec.id to updated))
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

        val repoProviders = runCatching { companionRepository.gameProviders.value }.getOrNull().orEmpty()
        val knownProviders = (
            gateway?.games?.providers.orEmpty() + repoProviders
            ).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val explicitGameCompanionProvider = knownProviders.any { it.contains("game_companion") }
        val hasOnlyBuiltinProviders = knownProviders.isNotEmpty() && !explicitGameCompanionProvider
        val hasExternalCatalogGames = dynamicGames.any {
            !it.gameType.startsWith("native_v2:", ignoreCase = true) &&
                !it.source.equals("native_v2", ignoreCase = true)
        }
        val hasGameCompanionInstalled = serverReady || dynamicGames.isNotEmpty() || effectiveCepActions.isNotEmpty()
        val showDailyChatCards = when {
            effectiveCepActions.isNotEmpty() -> true
            explicitGameCompanionProvider -> true
            hasOnlyBuiltinProviders -> false
            hasExternalCatalogGames -> true
            else -> false
        }
        val dailyCards = if (showDailyChatCards) {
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
     * CEP `POST /ext/game_companion/<action>`, normalizing bare action verbs (`draw`, `lock_user`,
     * `guess`, `answer`, `submit`, `add`, `prepare`, etc.) onto `chat_games.play` and initial
     * read-only state queries onto `chat_games.state` so every card action hits a real registered
     * backend handler with ZERO 404s.
     */
    fun triggerDailyChatGame(
        spec: DailyChatGameSpec,
        userInput: String = "",
        actionOverride: String? = null,
        extraParams: JsonObject = buildJsonObject {},
    ) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        val reqSeq = nextDailyChatSeq(spec.id)
        val current = internal.value.dailyChatStates[spec.id] ?: DailyChatCardState(spec = spec)
        val trimmedInput = userInput.trim()
        val (cepAction, innerAction) = resolveDailyChatCepRoute(
            spec = spec,
            actionOverride = actionOverride,
            currentSubmitAction = current.submitAction,
            trimmedInput = trimmedInput,
        )
        val clientReqId = "dc_${reqSeq}_${java.util.UUID.randomUUID().toString().replace("-", "").take(8)}"
        val inFlightToken = InFlightDailyRequest(
            seq = reqSeq,
            isReadOnly = isReadOnlyDailyChatAction(cepAction, innerAction),
            clientReqId = clientReqId,
            startedAtMs = clockMs(),
        )
        dailyChatInFlight[spec.id] = inFlightToken
        dailyChatWsDeliveredSeq.remove(spec.id)
        internal.update { st ->
            st.copy(
                dailyChatStates = st.dailyChatStates + (spec.id to current.copy(isLoading = true)),
            )
        }
        viewModelScope.launch {
            try {
                val payload = buildJsonObject {
                    put("game_id", JsonPrimitive(spec.id))
                    put("client_req_id", JsonPrimitive(clientReqId))
                    extraParams.forEach { (k, v) -> put(k, v) }
                    if (!innerAction.isNullOrBlank()) {
                        put("action", JsonPrimitive(innerAction))
                    }
                    if (trimmedInput.isNotBlank()) {
                        put("input", JsonPrimitive(trimmedInput))
                        put("text", JsonPrimitive(trimmedInput))
                        put("content", JsonPrimitive(trimmedInput))
                        if ((spec.id == "telepathy_sync" && innerAction.isNullOrBlank()) || innerAction == "answer") {
                            put("action", JsonPrimitive("answer"))
                            if ("answer" !in extraParams) {
                                put("answer", JsonPrimitive(trimmedInput))
                            }
                        }
                        if (spec.id == "number_bomb" && "guess" !in extraParams && "number" !in extraParams) {
                            val parsedInt = trimmedInput.toIntOrNull()
                            if (parsedInt != null) {
                                put("guess", JsonPrimitive(parsedInt))
                                put("number", JsonPrimitive(parsedInt))
                            } else {
                                put("guess", JsonPrimitive(trimmedInput))
                            }
                        } else if (spec.id == "emoji_charades" && "guess" !in extraParams) {
                            put("guess", JsonPrimitive(trimmedInput))
                        }
                        if (spec.id == "idiom_relay" && "idiom" !in extraParams) {
                            put("idiom", JsonPrimitive(trimmedInput))
                        }
                        if (spec.id == "surprise_box" && "note" !in extraParams) {
                            put("note", JsonPrimitive(trimmedInput))
                        }
                    }
                }
                val res = companionRepository.invokeExtensionAction(
                    namespace = "game_companion",
                    action = cepAction,
                    payload = payload,
                )
                if (currentDailyChatSeq(spec.id) != reqSeq) {
                    return@launch
                }
                val nowMs = clockMs()
                val latest = internal.value.dailyChatStates[spec.id] ?: current
                val updated = when (res) {
                    is GatewayResult.Success -> {
                        val respServerTs = (res.data["updated_at_ms"] as? JsonPrimitive)
                            ?.contentOrNull
                            ?.toLongOrNull()
                            ?: 0L
                        if (respServerTs > 0L) {
                            dailyChatLastServerUpdatedAtMs.merge(spec.id, respServerTs, ::maxOf)
                        }
                        hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                        parseDailyChatCardPayload(latest, res.data, nowMs)
                    }
                    is GatewayResult.Error -> {
                        val isUnsupported = res.httpCode in setOf(404, 405, 501) ||
                            res.errorCode == "extension_action_unsupported"
                        val isValidationError = res.httpCode == 400 ||
                            res.errorCode == "invalid_argument"
                        // If a live WS push already delivered this write's card state while HTTP timed out
                        // or failed with 5xx, keep the fresher WS card instead of clobbering it with an error;
                        // explicit HTTP 400 validation errors are ALWAYS surfaced.
                        if (!isValidationError && dailyChatWsDeliveredSeq[spec.id] == reqSeq) {
                            return@launch
                        }
                        val sanitized = NetworkErrorFormatter.sanitizeRawMessage(res.message)
                        if (isValidationError && latest.isLiveServerResult) {
                            // Business/input validation error (HTTP 400): preserve active controls & interactive state
                            latest.copy(
                                isLoading = false,
                                resultBadge = "需调整",
                                resultBody = sanitized.ifBlank { "请调整输入后再试一次。" },
                                botReply = "",
                                isLiveServerResult = true,
                                isServerUnavailableNotice = false,
                                updatedAtMs = nowMs,
                            )
                        } else {
                            val noticeHeadline = if (isUnsupported) {
                                "${spec.title} · 暂未接入 App 实时同步"
                            } else {
                                "${spec.title} · 暂时无法同步"
                            }
                            val noticeBadge = if (isUnsupported) "聊天可玩" else "待重试"
                            val noticeBody = if (isUnsupported) {
                                "当前电脑端星光游戏伴侣尚未注册 App 原生日常互动动作；你可以直接在聊天中发起「${spec.title}」，或在升级扩展版本后解锁 App 一键翻牌同步。"
                            } else {
                                sanitized.ifBlank { "暂时无法连接电脑端小屋，恢复网络后点击下方按钮即可重试。" }
                            }
                            latest.copy(
                                isLoading = false,
                                resultHeadline = noticeHeadline,
                                resultBadge = noticeBadge,
                                resultBody = noticeBody,
                                resultChips = emptyList(),
                                quickActions = emptyList(),
                                choices = emptyList(),
                                interactiveKind = "",
                                optionA = "",
                                optionB = "",
                                rangeLow = null,
                                rangeHigh = null,
                                needsInput = false,
                                inputPlaceholder = "",
                                submitAction = "",
                                botReply = "",
                                isLiveServerResult = false,
                                isServerUnavailableNotice = true,
                                updatedAtMs = nowMs,
                            )
                        }
                    }
                }
                if (currentDailyChatSeq(spec.id) != reqSeq) {
                    return@launch
                }
                internal.update { st ->
                    st.copy(dailyChatStates = st.dailyChatStates + (spec.id to updated))
                }
            } finally {
                dailyChatInFlight.remove(spec.id, inFlightToken)
            }
        }
    }

    internal fun parseDailyChatCardPayload(
        current: DailyChatCardState,
        obj: JsonObject,
        nowMs: Long,
    ): DailyChatCardState {
        val spec = current.spec
        val cardObj = (obj["card"] as? JsonObject) ?: obj
        val interactiveObj = cardObj["interactive"] as? JsonObject
        val botTurnObj = obj["bot_turn"] as? JsonObject
        val headline = listOf("title", "headline", "fortune", "rank", "status_label", "label")
            .firstNotNullOfOrNull { k ->
                (cardObj[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (obj[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            } ?: "${spec.title} · 已同步小屋"
        val badge = (cardObj["badge"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val body = listOf("body", "reply", "message", "text", "content", "summary", "prompt", "description")
            .firstNotNullOfOrNull { k ->
                (cardObj[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (obj[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            } ?: obj.toString().take(180)
        val chips = (cardObj["chips"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { c -> c.isNotEmpty() } }
            .orEmpty()
        val quickActions = (cardObj["quick_actions"] as? JsonArray)
            ?.mapNotNull { el ->
                val qa = el as? JsonObject ?: return@mapNotNull null
                val action = (qa["action"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val label = (qa["label"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (action.isEmpty() || label.isEmpty()) return@mapNotNull null
                val params = (qa["params"] as? JsonObject) ?: buildJsonObject {}
                val style = (qa["style"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifBlank { "secondary" }
                DailyChatQuickAction(action = action, label = label, params = params, style = style)
            }.orEmpty()
        val choices = (interactiveObj?.get("choices") as? JsonArray)
            ?.mapNotNull { el ->
                val item = el as? JsonObject ?: return@mapNotNull null
                val label = (item["label"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val action = (item["action"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (label.isEmpty() || action.isEmpty()) return@mapNotNull null
                val params = (item["params"] as? JsonObject) ?: buildJsonObject {}
                DailyChatChoiceItem(label = label, action = action, params = params)
            }.orEmpty()
        val interactiveKind = (interactiveObj?.get("kind") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val optionA = (interactiveObj?.get("option_a") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val optionB = (interactiveObj?.get("option_b") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val rangeLow = (interactiveObj?.get("range_low") as? JsonPrimitive)?.intOrNull
        val rangeHigh = (interactiveObj?.get("range_high") as? JsonPrimitive)?.intOrNull
        val needsInput = (interactiveObj?.get("needs_input") as? JsonPrimitive)?.booleanOrNull
        val inputPlaceholder = (interactiveObj?.get("input_placeholder") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val submitAction = (interactiveObj?.get("submit_action") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val botReply = listOfNotNull(
            (botTurnObj?.get("reply_text") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
            (botTurnObj?.get("reply") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
            (interactiveObj?.get("bot_reply") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
            (interactiveObj?.get("bot_reply_text") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
        ).firstOrNull().orEmpty()
        return current.copy(
            isLoading = false,
            resultHeadline = headline,
            resultBadge = badge,
            resultBody = body,
            resultChips = chips,
            quickActions = quickActions,
            choices = choices,
            interactiveKind = interactiveKind,
            optionA = optionA,
            optionB = optionB,
            rangeLow = rangeLow,
            rangeHigh = rangeHigh,
            needsInput = needsInput,
            inputPlaceholder = inputPlaceholder,
            submitAction = submitAction,
            botReply = botReply,
            isLiveServerResult = true,
            isServerUnavailableNotice = false,
            updatedAtMs = nowMs,
        )
    }

    fun launchGame(
        game: GameCatalogItem,
        side: String? = null,
        difficulty: String? = null,
        aiFill: Boolean? = null,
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
        startCreateJobForGame(game, side = side, difficulty = difficulty, aiFill = aiFill)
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
            aiFill = internal.value.lastFailedAiFill,
        )
    }

    private fun startCreateJobForGame(
        game: GameCatalogItem,
        side: String? = null,
        difficulty: String? = null,
        aiFill: Boolean? = null,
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
                lastFailedAiFill = aiFill,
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
                    if (side.isNullOrBlank() && difficulty.isNullOrBlank() && aiFill == null) {
                        togetherRepository.createGameRoom(game.gameType)
                    } else if (aiFill == null) {
                        togetherRepository.createGameRoom(game.gameType, side = side, difficulty = difficulty)
                    } else {
                        togetherRepository.createGameRoom(game.gameType, side = side, difficulty = difficulty, aiFill = aiFill)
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
                            roundNumber = res.data.roundNumber.coerceAtLeast(1),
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
        force: Boolean = false,
        onRoomReadyDetailed: ((newRoomUrl: String, newRoomId: String, roundNumber: Int) -> Unit)? = null,
        onRoomReadyWithId: ((newRoomUrl: String, newRoomId: String) -> Unit)? = null,
        onRoomReady: (newRoomUrl: String) -> Unit = {},
    ) {
        if (internal.value.isCreatingRematch) return
        rematchJob?.cancel()
        rematchJob = viewModelScope.launch {
            internal.update { it.copy(isCreatingRematch = true, rematchError = null) }
            val res = withTimeoutOrNull(ROOM_CREATE_UX_TIMEOUT_MS) {
                if (roomId.isNotBlank()) {
                    if (side.isNullOrBlank() && !force) {
                        togetherRepository.rematchGameRoom(roomId, gameType)
                    } else {
                        togetherRepository.rematchGameRoom(
                            roomId = roomId,
                            gameType = gameType,
                            side = side,
                            difficulty = null,
                            force = force,
                        )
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
                    onRoomReadyDetailed?.invoke(res.data.resolvedUrl, res.data.roomId, res.data.roundNumber)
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
     * Binds initial room URL, `roomId`, and server-reported `roundNumber` on first entry into
     * [GameRoomScreen] (essential for reused rooms & PC handoffs whose initial round is >= 2).
     */
    fun initializeActiveRoomIfNeeded(
        url: String,
        roomId: String,
        roundNumber: Int = 1,
    ) {
        val cleanUrl = url.trim()
        val cleanRoomId = roomId.trim()
        val safeRound = roundNumber.coerceAtLeast(1)
        match.update { prev ->
            if (prev.roomId.isBlank() && prev.roomUrl.isBlank()) {
                MatchRecordState(
                    roomUrl = cleanUrl,
                    roomId = cleanRoomId,
                    roundEpoch = safeRound,
                )
            } else if (
                (cleanRoomId.isBlank() || prev.roomId == cleanRoomId) &&
                prev.result == null &&
                safeRound > prev.roundEpoch
            ) {
                prev.copy(
                    roomUrl = cleanUrl.ifBlank { prev.roomUrl },
                    roundEpoch = safeRound,
                )
            } else {
                prev
            }
        }
    }

    /**
     * Updates active room tracking. When [sameRound] is false (new game or rematch), advances
     * [MatchRecordState.roundEpoch] cleanly so in-place same-room rematches NEVER collide with
     * round 1's deduplication identity or silently drop settlement/scoring.
     */
    fun changeActiveRoom(
        url: String,
        sameRound: Boolean,
        roomId: String = "",
        roundNumber: Int = 0,
    ) {
        match.update { prev ->
            val resolvedId = roomId.trim().ifBlank {
                if (sameRound) prev.roomId else GameRoomBridge.extractRoomId(url)
            }
            if (sameRound) {
                val updatedEpoch = if (prev.result == null && roundNumber > prev.roundEpoch) {
                    roundNumber
                } else {
                    prev.roundEpoch
                }
                prev.copy(roomUrl = url, roomId = resolvedId, roundEpoch = updatedEpoch)
            } else {
                if (resolvedId.isNotBlank()) tornDownRoomKeys.remove(resolvedId)
                val cleanUrl = url.trim()
                if (cleanUrl.isNotBlank()) tornDownRoomKeys.remove(cleanUrl)
                val sameRoomRematch = (resolvedId.isNotBlank() && resolvedId == prev.roomId) ||
                    (resolvedId.isBlank() && cleanUrl.isNotBlank() && cleanUrl == prev.roomUrl)
                val nextEpoch = when {
                    roundNumber > 0 && sameRoomRematch -> maxOf(roundNumber, prev.roundEpoch + 1)
                    roundNumber > 0 -> roundNumber
                    sameRoomRematch -> prev.roundEpoch + 1
                    else -> 1
                }
                MatchRecordState(
                    roomUrl = url,
                    roomId = resolvedId,
                    roundEpoch = nextEpoch,
                )
            }
        }
    }

    /**
     * Handles an in-page WebUI rematch (`gc:round-started`) so round 2+ clears the previous
     * settlement bar and records under a distinct round sequence identity.
     */
    fun onRoundStarted(roomId: String = "", roundNumber: Int = 0) {
        match.update { prev ->
            val resolvedId = roomId.trim().ifBlank { prev.roomId }
            val nextEpoch = when {
                roundNumber > prev.roundEpoch -> roundNumber
                prev.result != null || prev.recorded -> prev.roundEpoch + 1
                roundNumber > 0 -> roundNumber
                else -> prev.roundEpoch
            }
            MatchRecordState(
                roomUrl = prev.roomUrl,
                roomId = resolvedId,
                roundEpoch = nextEpoch,
            )
        }
    }

    /**
     * Handles an in-page WebUI game switch (`gc:game-changed`) cleanly resetting settlement state
     * and preserving the room's reported round number for the newly selected game.
     */
    fun onGameChanged(
        roomId: String = "",
        @Suppress("UNUSED_PARAMETER") newGameType: String = "",
        roundNumber: Int = 0,
    ) {
        match.update { prev ->
            val resolvedId = roomId.trim().ifBlank { prev.roomId }
            MatchRecordState(
                roomUrl = prev.roomUrl,
                roomId = resolvedId,
                roundEpoch = roundNumber.takeIf { it > 0 } ?: 1,
            )
        }
    }

    internal fun roundIdentity(roomId: String, gameType: String, roundSeq: Int = 1): String {
        val auth = authRepository?.authState?.value
        val effectiveRound = roundSeq.coerceAtLeast(1)
        val scope = listOf(auth?.pairingId, auth?.personaId, gameType, roomId, effectiveRound.toString())
            .joinToString("\u0000")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(scope.toByteArray())
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun recordAutomaticMatchResult(
        roomId: String,
        gameType: String,
        gameTitle: String,
        rawWinner: String,
        summary: String = "",
        roundNumber: Int = 0,
    ): String? {
        val outcome = GameRoomBridge.normalizeOutcome(rawWinner) ?: return null
        if (roomId.isBlank()) return null
        val prev = match.value
        // Prevent double-scoring if both legacy CompanionBridge.onGameFinished (roundNumber=0)
        // and gc:finished (roundNumber>=2) arrive for the same finished round before rematch reset.
        if (prev.roomId == roomId && prev.result != null) return null
        val effectiveRound = when {
            roundNumber > 0 -> roundNumber
            prev.roomId == roomId -> prev.roundEpoch.coerceAtLeast(1)
            else -> prev.roundEpoch.coerceAtLeast(1)
        }
        val identity = roundIdentity(roomId, gameType, effectiveRound)
        if (!matchDeduplicator.tryClaim(identity)) return null
        match.value = MatchRecordState(
            roomUrl = prev.roomUrl,
            roomId = roomId,
            roundEpoch = effectiveRound,
            identity = identity,
            result = AutoGameMatchResult(roomId, outcome, summary.trim().take(1024)),
        )
        recordCurrentRound(gameType, gameTitle)
        return outcome
    }

    fun recordCurrentRound(gameType: String, gameTitle: String) {
        val pending = match.value
        val result = pending.result ?: return
        if (pending.writing || pending.recorded ||
            pending.identity != roundIdentity(result.roomId, gameType, pending.roundEpoch)
        ) return
        match.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            val saved = runCatching {
                togetherRepository.recordRound(
                    identity = pending.identity,
                    gameType = gameType,
                    title = gameTitle,
                    outcome = result.outcome,
                    roundNumber = pending.roundEpoch,
                    roomId = result.roomId,
                )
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
        if (current.result != null && current.identity != roundIdentity(current.result.roomId, gameType, current.roundEpoch)) return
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

        private val UNREGISTERED_STATUS_GAME_IDS = setOf(
            "surprise_box",
            "telepathy_sync",
            "number_bomb",
            "idiom_relay",
            "story_relay",
            "emoji_charades",
        )

        private val READ_ONLY_DAILY_CHAT_ACTIONS = setOf(
            "status",
            "list",
            "pouch",
            "catalog",
            "history",
            "categories",
            "suggest",
            "state",
            "rewards",
            "stats",
            "cards",
            "pool",
            "themes",
            "genres",
            "list_packs",
            "replay",
            "状态",
            "战绩",
            "题库",
            "商店",
            "奖励",
            "任务池",
            "集章卡",
            "分类",
            "记录",
            "统计",
            "卡片",
            "惩罚",
        )

        internal fun isReadOnlyDailyChatAction(
            cepAction: String,
            innerAction: String?,
        ): Boolean {
            if (cepAction == "chat_games.state" || cepAction == "chat_games.list") return true
            val effective = innerAction?.trim()?.lowercase().orEmpty()
                .ifBlank { cepAction.substringAfter('.', "").trim().lowercase() }
            return effective in READ_ONLY_DAILY_CHAT_ACTIONS
        }

        /**
         * Resolves a daily chat card action onto a REAL registered CEP endpoint in
         * `astrbot_plugin_game_companion/mobile_chat_bridge.py`:
         * - `"chat_games.state"` -> `("chat_games.state", null)`
         * - Bare verbs without `.` (e.g. `"draw"`, `"lock_user"`, `"guess"`, `"answer"`, `"submit"`, `"add"`)
         *   -> `("chat_games.play", bareVerb)`
         * - Legacy/unregistered `"telepathy_sync.answer"` -> `("chat_games.play", "answer")`
         * - Unregistered `"<id>.status"` -> `("chat_games.state", null)`
         * - Registered canonical actions (e.g. `"daily_fortune.draw"`, `"surprise_box.prepare"`) -> direct.
         */
        internal fun resolveDailyChatCepRoute(
            spec: DailyChatGameSpec,
            actionOverride: String?,
            currentSubmitAction: String,
            trimmedInput: String,
        ): Pair<String, String?> {
            val rawAction = actionOverride?.trim()?.takeIf { it.isNotEmpty() }
                ?: when {
                    trimmedInput.isNotBlank() && currentSubmitAction.isNotBlank() -> currentSubmitAction.trim()
                    spec.id == "telepathy_sync" && trimmedInput.isNotBlank() -> "answer"
                    spec.id == "secret_capsule" && trimmedInput.isNotBlank() -> "secret_capsule.seal"
                    spec.id == "surprise_box" && trimmedInput.isNotBlank() -> "surprise_box.prepare"
                    else -> spec.cepAction
                }
            if (rawAction == "chat_games.state") return "chat_games.state" to null
            if (!rawAction.contains('.')) {
                return if (rawAction.equals("status", ignoreCase = true) && spec.id in UNREGISTERED_STATUS_GAME_IDS) {
                    "chat_games.state" to null
                } else {
                    "chat_games.play" to rawAction
                }
            }
            if (rawAction == "telepathy_sync.answer") {
                return "chat_games.play" to "answer"
            }
            if (rawAction.endsWith(".status") && rawAction.substringBefore('.') in UNREGISTERED_STATUS_GAME_IDS) {
                return "chat_games.state" to null
            }
            return rawAction to null
        }
    }
}
