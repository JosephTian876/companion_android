package com.companion.space.data.repository

import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.location.MotionGeofenceDecision
import com.companion.space.core.location.RawLocationFix
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionMemorySummary
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.GeofenceTransitionRecord
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.SceneAction
import com.companion.space.core.model.SceneReply
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.RoomInviteResult
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.network.AvatarSyncState
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

interface PrivacySettingsRepository {
    val settings: Flow<PrivacySettings>
    suspend fun currentSettings(): PrivacySettings
    suspend fun update(transform: (PrivacySettings) -> PrivacySettings)
    suspend fun setMapFeatureMode(mode: MapFeatureMode) {
        update { it.copy(mapFeatureMode = mode) }
    }
    suspend fun setGameFeatureMode(mode: GameFeatureMode) {
        update { it.copy(gameFeatureMode = mode) }
    }
    suspend fun resetUiPreferencesPreservingConnection() {}
}

interface AuthRepository {
    companion object {
        const val ERROR_CODE_MALFORMED_IP = "malformed_ip_address"
        const val ERROR_CODE_UNTRUSTED_CLEARTEXT_HOST = "untrusted_cleartext_host"
    }

    val authState: StateFlow<AuthState>
    fun parseQrPairingUri(raw: String): ParsedQrPairingUri?
    suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String = ""): GatewayResult<AuthSessionData>
    suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData>
    suspend fun trustCleartextHost(host: String) {}
    suspend fun trustUntilDisconnect(host: String) {}
    suspend fun revokeTrustedHost(host: String) {}
    suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData>
    suspend fun refreshOrRecoverSession(failedSessionToken: String?): GatewayResult<AuthSessionData> =
        refreshOrRecoverSession()
    suspend fun confirmStatus(pairingId: String, status: GatewayStatusData): Boolean =
        authState.value.pairingId == pairingId
    suspend fun getActiveSessionToken(): String?
    suspend fun getGatewayBaseUrl(): String
    /** Non-blocking memory snapshot of the latest active session token for Coil/OkHttp interceptors. */
    fun peekCachedSessionToken(): String? = null
    /** Non-blocking memory snapshot of the active gateway base URL for Coil/OkHttp interceptors. */
    fun peekCachedGatewayBaseUrl(): String = authState.value.baseUrl
    suspend fun probeAndSwitchHealthyEndpoint(): String? = null
    suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>>
    suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean>
    suspend fun signOut(revokeRefresh: Boolean = true): GatewayResult<Boolean>
    fun discoverLanGateways(): Flow<List<DiscoveredGateway>>
}

/**
 * Executes an authenticated gateway call with:
 * 1. Fresh `baseUrl` and active session token lookup;
 * 2. Deduplicated single-flight HTTP 401 refresh (`refreshOrRecoverSession(failedSessionToken)`)
 *    followed by retry against the **latest** `getGatewayBaseUrl()` (honoring any LAN <-> Tailscale
 *    failover performed during session recovery);
 * 3. Optional transport-error (`httpCode == 0`) endpoint failover retry.
 */
suspend fun <T> AuthRepository.executeWithAutoAuthRetry(
    initialBaseUrl: String? = null,
    allowEndpointFailover: Boolean = false,
    call: suspend (baseUrl: String, token: String) -> GatewayResult<T>,
): GatewayResult<T> {
    // Capture the recipient before any suspension. A refresh may rotate the token or switch
    // routes, but an explicit replacement pairing must never receive this call or its retry.
    val pairing = authState.value.pairingId
    fun changed() = pairing != authState.value.pairingId
    fun stale() = GatewayResult.Error("配对已变更，请重新确认", errorCode = "pairing_changed")
    val token = getActiveSessionToken()
        ?: return GatewayResult.Error("尚未登录陪伴小屋", httpCode = 401)
    val activeBaseUrl = getGatewayBaseUrl().ifBlank { initialBaseUrl.orEmpty().trim() }
    if (activeBaseUrl.isBlank()) return GatewayResult.Error("尚未连接陪伴小屋")
    if (changed()) return stale()
    var result = call(activeBaseUrl, token)
    if (changed()) return stale()
    if (allowEndpointFailover && result is GatewayResult.Error && result.httpCode == 0) {
        val switched = probeAndSwitchHealthyEndpoint()
        if (changed()) return stale()
        if (!switched.isNullOrBlank() && !switched.equals(activeBaseUrl, ignoreCase = true)) {
            result = call(switched, token)
        }
    }
    if (changed()) return stale()
    if (result is GatewayResult.Error && result.httpCode == 401) {
        val refreshed = refreshOrRecoverSession(failedSessionToken = token)
        if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
            val latestBaseUrl = getGatewayBaseUrl()
            if (changed() || latestBaseUrl.isBlank()) return stale()
            result = call(latestBaseUrl, refreshed.data.sessionToken)
        }
    }
    return if (changed()) stale() else result
}

interface CompanionRepository {
    val presence: StateFlow<CompanionPresence>
    val gatewayStatus: StateFlow<GatewayStatusData?>
    val serverCapabilities: StateFlow<ServerCapabilities>
        get() = MutableStateFlow(ServerCapabilities())
    val serverMapAvailable: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val mapFeatureMode: StateFlow<MapFeatureMode>
        get() = MutableStateFlow(MapFeatureMode.AUTO)
    val effectiveMapEnabled: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val isMapExperienceEnabled: StateFlow<Boolean>
        get() = effectiveMapEnabled
    val serverGamesAvailable: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val gameFeatureMode: StateFlow<GameFeatureMode>
        get() = MutableStateFlow(GameFeatureMode.AUTO)
    val effectiveGamesEnabled: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val availableGameCatalog: StateFlow<List<GameDescriptor>>
        get() = MutableStateFlow(emptyList())
    val gameProviders: StateFlow<Set<String>>
        get() = MutableStateFlow(emptySet())
    val gameCompanionCepActions: StateFlow<Set<String>>
        get() = MutableStateFlow(emptySet())
    val dailyChatGamesSupported: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val extensionsProbed: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val mapSceneState: StateFlow<MapSceneState?>
        get() = MutableStateFlow(null)
    val mapLiveEvents: Flow<CompanionPushEvent>
        get() = emptyFlow()
    val gameCompanionLiveEvents: Flow<CompanionPushEvent.GameCompanionEvent>
        get() = emptyFlow()
    val handoffOffer: StateFlow<HandoffOffer?>
    val nowPlaying: StateFlow<NowPlayingInfo?>
    val memorySummary: StateFlow<CompanionMemorySummary?>
        get() = MutableStateFlow(null)
    val serverClockSkewSeconds: StateFlow<Long?>
        get() = MutableStateFlow(null)
    val avatarSyncState: StateFlow<AvatarSyncState>
        get() = MutableStateFlow(AvatarSyncState.Idle)

    suspend fun refreshAll(): GatewayResult<CompanionPresence>
    suspend fun forceSyncCompanionAvatar(): AvatarSyncState = AvatarSyncState.Idle
    suspend fun refreshMemorySummary(): GatewayResult<CompanionMemorySummary?> = GatewayResult.Success(null)
    suspend fun updateRoleAlias(alias: String): GatewayResult<String>
    fun startRealtimePush()
    fun stopRealtimePush()
    fun dismissHandoff()

    // Map / VN Stage helpers (via /map/* proxy)
    suspend fun fetchMapScene(): GatewayResult<MapSceneState>
    suspend fun refreshWidgetDualCitySnapshot(): Boolean = false
    suspend fun refreshPostcardWidgetSnapshot(): Boolean = false
    suspend fun refreshMapWindowSnapshot(): Boolean = false
    suspend fun sendSceneChat(message: String): GatewayResult<String>
    suspend fun sendSceneMessage(message: String): GatewayResult<SceneReply> =
        when (val reply = sendSceneChat(message)) {
            is GatewayResult.Success -> GatewayResult.Success(SceneReply(reply.data))
            is GatewayResult.Error -> reply
        }
    suspend fun selectSceneAction(action: SceneAction): GatewayResult<MapSceneState> = triggerSceneAction(action.command)
    suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState>
    suspend fun triggerSceneAction(
        action: String,
        roomId: String?,
        placeId: String?,
    ): GatewayResult<MapSceneState> = triggerSceneAction(action)
    suspend fun buildAuthenticatedMapUrl(): String?
    suspend fun buildAuthenticatedMapUrl(isDarkTheme: Boolean): String? = buildAuthenticatedMapUrl()
    /** Null means the probe failed. Only an authenticated legacy 2xx response may return an empty list. */
    suspend fun primeMapSessionCookies(): List<Pair<String, String>>? = null
    suspend fun validateRoomUrlOnIo(url: String): Result<String>

    /** Invokes a CEP v1 mobile extension action (`POST /ext/<namespace>/<action>`). */
    suspend fun invokeExtensionAction(
        namespace: String,
        action: String,
        payload: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.buildJsonObject {},
    ): GatewayResult<kotlinx.serialization.json.JsonObject> =
        GatewayResult.Error("当前连接暂不支持扩展动作", httpCode = 404, errorCode = "extension_action_unsupported")

    suspend fun sendWindowMicroInteraction(
        interaction: com.companion.space.core.model.WindowMicroInteraction,
        note: String = "",
    ): GatewayResult<String> = GatewayResult.Success(interaction.defaultFeedback)

    suspend fun fetchMapPostcards(): GatewayResult<List<com.companion.space.core.model.PostcardMemoryItem>> =
        GatewayResult.Success(emptyList())

    suspend fun claimHistoricalFootprints(): GatewayResult<Int> =
        GatewayResult.Success(0)
}

data class BackgroundLocationResult(
    val decision: MotionGeofenceDecision? = null,
    val uploaded: Boolean = false,
    val droppedAsSecondaryProvider: Boolean = false,
    val rejectedAsOutlier: Boolean = false,
    val uploadResult: GatewayResult<LocationSnapshot>? = null,
)

interface LocationRepository {
    val latestSnapshot: StateFlow<LocationSnapshot?>
    val isSharingActive: StateFlow<Boolean>
    val motionState: StateFlow<String>
    val todayTrail: Flow<List<LocationTrailPoint>>
    val savedPlaces: Flow<List<SavedPlace>>
    val todayGeofenceEvents: Flow<List<GeofenceTransitionRecord>>
        get() = emptyFlow()
    val liveTelemetry: StateFlow<LocationLiveTelemetry>
        get() = kotlinx.coroutines.flow.MutableStateFlow(LocationLiveTelemetry())
    val lastSuccessfulUploadAtMs: StateFlow<Long>
        get() = kotlinx.coroutines.flow.MutableStateFlow(0L)

    fun setAppVisible(visible: Boolean) {}
    suspend fun startSharing()
    suspend fun stopSharing()
    suspend fun setLocationShareMode(mode: LocationShareMode) {
        when (mode) {
            LocationShareMode.OFF -> stopSharing()
            LocationShareMode.FOREGROUND_ONLY, LocationShareMode.CONTINUOUS_BACKGROUND -> startSharing()
        }
    }
    suspend fun updateActivityNote(note: String) {}
    suspend fun pauseStealthOneHour()
    suspend fun resumeFromStealth()
    suspend fun recoverSharing(expectedGrant: String? = null): Boolean = false
    suspend fun revokeServerLocation(): GatewayResult<Boolean>
    suspend fun uploadCurrentLocationNow(): GatewayResult<LocationSnapshot>
    suspend fun processBackgroundLocationFix(fix: RawLocationFix): BackgroundLocationResult =
        BackgroundLocationResult()
    suspend fun requestImmediateLocationSync(): GatewayResult<LocationSnapshot> = uploadCurrentLocationNow()
    suspend fun reacquireExpiredLocation(): GatewayResult<LocationSnapshot> =
        GatewayResult.Error("小屋需要更新位置，请重新定位")
    suspend fun sendHeartbeat(): GatewayResult<LocationSnapshot>
    suspend fun savePlace(place: SavedPlace)
    suspend fun deletePlace(id: Long)
}

interface MomentRepository {
    val recentMoments: Flow<List<MomentHistoryRecord>>
    suspend fun sendMoment(request: MomentUploadRequest): GatewayResult<MomentUploadResult>
    suspend fun sendDiary(entry: DiaryEntry, request: MomentUploadRequest): GatewayResult<MomentUploadResult> =
        sendMoment(request)
    suspend fun retryDiary(id: Long): GatewayResult<MomentUploadResult> = GatewayResult.Error("请重新确认分享")
    suspend fun cancelDiary(id: Long): Boolean = false
}

interface TogetherRepository {
    val lastWatched: Flow<WatchResumeRecord?>
    val localBooks: Flow<List<LocalBookRecord>>
    val gameStats: Flow<List<GameStatsRecord>>

    suspend fun createTogetherRoom(mode: String): GatewayResult<RoomCreateResult>
    suspend fun createGameRoom(gameType: String): GatewayResult<RoomCreateResult>
    suspend fun createGameRoom(
        gameType: String,
        side: String?,
        difficulty: String?,
    ): GatewayResult<RoomCreateResult> = createGameRoom(gameType)
    suspend fun createGameRoom(
        gameType: String,
        side: String?,
        difficulty: String?,
        aiFill: Boolean?,
    ): GatewayResult<RoomCreateResult> = createGameRoom(gameType, side, difficulty)
    suspend fun rematchGameRoom(roomId: String, gameType: String): GatewayResult<RoomCreateResult> =
        createGameRoom(gameType)
    suspend fun rematchGameRoom(
        roomId: String,
        gameType: String,
        side: String?,
        difficulty: String?,
    ): GatewayResult<RoomCreateResult> = rematchGameRoom(roomId, gameType)
    suspend fun rematchGameRoom(
        roomId: String,
        gameType: String,
        side: String?,
        difficulty: String?,
        force: Boolean,
    ): GatewayResult<RoomCreateResult> = rematchGameRoom(roomId, gameType, side, difficulty)
    fun clearPendingGameRequestId(gameType: String) {}
    fun clearAllPendingGameRequestIds(exceptGameType: String? = null) {}
    suspend fun endGameRoom(roomUrl: String): GatewayResult<Boolean> = GatewayResult.Success(true)
    suspend fun endGameRoom(
        roomUrl: String,
        roomId: String = "",
        visitorToken: String? = null,
    ): GatewayResult<Boolean> = endGameRoom(roomUrl)

    /**
     * Dispatches game room `/leave` teardown on an application/repository-lifetime IO scope
     * with [CoroutineStart.ATOMIC] + [NonCancellable] so `ViewModel.onCleared()` popping a
     * `NavBackStackEntry` can NEVER cancel the outbound teardown request.
     */
    fun fireAndForgetEndGameRoom(
        roomUrl: String,
        roomId: String = "",
        visitorToken: String? = null,
    ): Job {
        val cleanUrl = roomUrl.trim()
        val cleanRoomId = roomId.trim()
        if (cleanUrl.isBlank() && cleanRoomId.isBlank()) {
            return CompletableDeferred(Unit)
        }
        return fallbackApplicationTeardownScope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) {
                withTimeoutOrNull(DEFAULT_END_GAME_ROOM_TIMEOUT_MS) {
                    runCatching { endGameRoom(cleanUrl, cleanRoomId, visitorToken) }
                }
            }
        }
    }

    suspend fun inviteRoom(mode: String, title: String = "", roomUrl: String = ""): GatewayResult<RoomInviteResult> =
        GatewayResult.Error("当前版本暂不支持房间邀请")
    suspend fun joinRoomInvitation(invitationId: String): GatewayResult<RoomCreateResult> =
        GatewayResult.Error("当前版本暂不支持加入邀请")
    suspend fun saveWatchProgress(record: WatchResumeRecord)
    suspend fun recordRound(identity: String, gameType: String, title: String, outcome: String): String {
        recordGameOutcome(gameType, title, outcome)
        return outcome
    }
    suspend fun recordRound(
        identity: String,
        gameType: String,
        title: String,
        outcome: String,
        roundNumber: Int,
        roomId: String,
    ): String = recordRound(identity, gameType, title, outcome)

    suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) // win | loss | draw
    suspend fun saveImportedBook(book: LocalBookRecord): Long
    suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int)
    suspend fun uploadBookToTogether(roomId: String, resumeToken: String, fileName: String, bytes: ByteArray): GatewayResult<String>
    suspend fun importBookToTogetherRoom(roomUrl: String, fileName: String, bytes: ByteArray): GatewayResult<String>
    suspend fun markBookSynced(book: LocalBookRecord, pairing: String, remoteId: String): Boolean = false

    companion object {
        const val DEFAULT_END_GAME_ROOM_TIMEOUT_MS = 5_000L
        private val fallbackApplicationTeardownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

interface LocalJournalRepository {
    val diaryEntries: Flow<List<DiaryEntry>>
    suspend fun addDiaryEntry(entry: DiaryEntry)
    suspend fun getById(id: Long): DiaryEntry? = null
    suspend fun saveDraftOnce(entry: DiaryEntry): Long = upsert(entry)
    suspend fun upsert(entry: DiaryEntry): Long {
        addDiaryEntry(entry)
        return entry.id
    }
    fun search(query: String): Flow<List<DiaryEntry>> = diaryEntries
    suspend fun togglePin(id: Long, pinned: Boolean) {}
    suspend fun markSynced(id: Long, momentId: String, syncedAtMs: Long = System.currentTimeMillis()) {}
    suspend fun markPendingSync(id: Long, updatedAtMs: Long = System.currentTimeMillis()) {}
    fun observePendingSync(): Flow<List<DiaryEntry>> = emptyFlow()
    suspend fun getPendingSync(): List<DiaryEntry> = emptyList()
    suspend fun deleteById(id: Long) {}
    suspend fun seedInitialAnniversariesIfEmpty()
}

interface HealthTelemetryRepository {
    val healthSummary: StateFlow<HealthSummarySnapshot>
    suspend fun isHealthConnectAvailable(): Boolean
    suspend fun syncHealthIfEnabled(): GatewayResult<HealthSummarySnapshot>
    suspend fun syncHealthIfEnabled(isBackground: Boolean): GatewayResult<HealthSummarySnapshot> =
        syncHealthIfEnabled()
}

interface DiagnosticsRepository {
    suspend fun runFullChainHealthCheck(): List<DiagnosticCheckItem>
    fun formatSanitizedReport(items: List<DiagnosticCheckItem>): String
}
