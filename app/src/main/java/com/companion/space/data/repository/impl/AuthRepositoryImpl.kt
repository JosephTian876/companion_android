package com.companion.space.data.repository.impl

import android.os.Build
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.LanMdnsDiscovery
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.PairRequest
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.QrRedeemRequest
import com.companion.space.core.model.RefreshTokenRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.NetworkErrorFormatter
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.MalformedIpAddressException
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.UntrustedCleartextPublicHostException
import com.companion.space.core.security.VaultReadResult
import com.companion.space.core.security.VaultTokens
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepositoryImpl internal constructor(
    private val privacySettingsStore: PrivacySettingsStore,
    private val tokenVault: ResilientTokenVault,
    private val apiClient: GatewayApiClient,
    private val hostValidator: IoHostValidator,
    private val lanMdnsDiscovery: LanMdnsDiscovery,
    private val serverCapabilityCache: ServerCapabilityCache,
    failoverConfig: FailoverConfig,
) : AuthRepository {

    internal data class FailoverConfig(
        val lanHeadStartDelayMs: Long = LAN_HEAD_START_DELAY_MS,
        val failoverCoalesceWindowMs: Long = FAILOVER_COALESCE_WINDOW_MS,
        val isLanEndpoint: (String) -> Boolean = PrivateNetworkPolicy::isLanDirectUrl,
        val clockMs: () -> Long = System::currentTimeMillis,
    )

    private val lanHeadStartDelayMs: Long = failoverConfig.lanHeadStartDelayMs
    private val failoverCoalesceWindowMs: Long = failoverConfig.failoverCoalesceWindowMs
    private val isLanEndpoint: (String) -> Boolean = failoverConfig.isLanEndpoint
    private val clockMs: () -> Long = failoverConfig.clockMs

    @Inject
    constructor(
        privacySettingsStore: PrivacySettingsStore,
        tokenVault: ResilientTokenVault,
        apiClient: GatewayApiClient,
        hostValidator: IoHostValidator,
        lanMdnsDiscovery: LanMdnsDiscovery,
        serverCapabilityCache: ServerCapabilityCache,
    ) : this(
        privacySettingsStore = privacySettingsStore,
        tokenVault = tokenVault,
        apiClient = apiClient,
        hostValidator = hostValidator,
        lanMdnsDiscovery = lanMdnsDiscovery,
        serverCapabilityCache = serverCapabilityCache,
        failoverConfig = FailoverConfig(),
    )

    constructor(
        privacySettingsStore: PrivacySettingsStore,
        tokenVault: ResilientTokenVault,
        apiClient: GatewayApiClient,
        hostValidator: IoHostValidator,
        lanMdnsDiscovery: LanMdnsDiscovery,
    ) : this(
        privacySettingsStore = privacySettingsStore,
        tokenVault = tokenVault,
        apiClient = apiClient,
        hostValidator = hostValidator,
        lanMdnsDiscovery = lanMdnsDiscovery,
        serverCapabilityCache = ServerCapabilityCache(),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private data class RefreshFailure(val generation: Long, val atMs: Long, val error: GatewayResult.Error)
    private var lastRefreshFailure: RefreshFailure? = null
    private val commitMutex = Mutex()
    private val generation = AtomicLong()
    @Volatile private var pendingSave: PendingSession? = null
    private val failoverMutex = Mutex()
    private val initialStateReady = CompletableDeferred<Unit>()

    @Volatile
    private var lastFailoverSuccessAtMs: Long = 0L

    @Volatile
    private var lastFailoverWinner: String? = null

    @Volatile
    private var cachedSessionToken: String? = null

    @Volatile
    private var rotatedSessionToken: String? = null

    @Volatile
    private var cachedGatewayBaseUrl: String = ""

    private val _authState = MutableStateFlow(AuthState())
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    init {
        scope.launch {
            try {
                restoreInitialAuthState()
            } finally {
                initialStateReady.complete(Unit)
            }
        }
    }

    internal suspend fun awaitInitialStateReady() {
        initialStateReady.await()
    }

    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("companion", ignoreCase = true) || !uri.host.equals("pair", ignoreCase = true)) {
            return null
        }
        val query = uri.rawQuery ?: return null
        val params = query.split('&')
            .mapNotNull { segment ->
                val idx = segment.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val k = URLDecoder.decode(segment.substring(0, idx), StandardCharsets.UTF_8.name())
                val v = URLDecoder.decode(segment.substring(idx + 1), StandardCharsets.UTF_8.name())
                k to v
            }
            .toMap()

        val baseUrl = params["url"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val code = params["code"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val version = params["v"]?.toIntOrNull() ?: 2
        val nameHint = params["name"]?.trim().orEmpty()
        val normalizedPrimary = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
        val fallbackUrls = params["urls"]
            ?.split(',')
            ?.map { PrivateNetworkPolicy.normalizeBaseUrl(it) }
            ?.filter { it.isNotBlank() && !it.equals(normalizedPrimary, ignoreCase = true) }
            ?.distinct()
            .orEmpty()

        return ParsedQrPairingUri(
            baseUrl = normalizedPrimary,
            ephemeralCode = code,
            protocolVersion = version,
            roleNameHint = nameHint,
            fallbackUrls = fallbackUrls,
        )
    }

    override suspend fun trustCleartextHost(host: String) {
        val normalized = PrivateNetworkPolicy.normalizeHost(host)
        require(normalized.isNotBlank())
        privacySettingsStore.update { current ->
            current.copy(trustedCleartextHosts = (current.trustedCleartextHosts + normalized).distinct())
        }
        PrivateNetworkPolicy.trustCleartextHost(normalized)
    }

    override suspend fun trustUntilDisconnect(host: String) {
        initialStateReady.await()
        requireNotNull(PrivateNetworkPolicy.trustCleartextHost(host))
    }

    override suspend fun revokeTrustedHost(host: String) {
        val normalized = PrivateNetworkPolicy.normalizeHost(host)
        PrivateNetworkPolicy.revokeTrustedCleartextHost(normalized)
        privacySettingsStore.update { current ->
            current.copy(trustedCleartextHosts = current.trustedCleartextHosts - normalized)
        }
        val active = runCatching { URI(cachedGatewayBaseUrl) }.getOrNull()
        if (active?.scheme == "http" && active.host.equals(normalized, ignoreCase = true)) {
            commitMutex.withLock { disconnectLocked(ConnectionState.UNPAIRED, "已停止未加密连接") }
        }
    }

    override suspend fun pairWithToken(
        baseUrl: String,
        pairingToken: String,
        userId: String,
    ): GatewayResult<AuthSessionData> {
        initialStateReady.await()
        val expected = generation.get()
        val url = hostValidator.validateUrl(PrivateNetworkPolicy.normalizeBaseUrl(baseUrl))
            .getOrElse { return mapUrlValidationError(it) }
        val deviceId = deviceIdOrNull() ?: return storageError()
        val deviceName = resolveDeviceName()
        val health = apiClient.fetchHealth(url, updateCache = false)
        val gateway = (health as? GatewayResult.Success)?.data
        if (expected != generation.get()) return identityError()
        val result = apiClient.pair(
            baseUrl = url,
            pairingToken = pairingToken.trim(),
            request = PairRequest(deviceName, deviceId, userId.trim()),
            preferAuthAlias = gateway?.isV2 == true,
        )
        if (result is GatewayResult.Error) return result
        val data = (result as GatewayResult.Success).data
        if (!data.matches(gateway?.gatewayId.orEmpty(), userId.trim())) return identityError()
        return commitSession(PendingSession(expected, url, data, deviceId, deviceName))
    }

    override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> {
        initialStateReady.await()
        val expected = generation.get()
        val candidates = (listOf(uri.baseUrl) + uri.fallbackUrls)
            .map { PrivateNetworkPolicy.normalizeBaseUrl(it) }
            .filter(String::isNotBlank)
            .distinct()
            .sortedBy { PrivateNetworkPolicy.isLoopbackUrl(it) }
        val deviceId = deviceIdOrNull() ?: return storageError()
        val deviceName = resolveDeviceName()
        var lastError = GatewayResult.Error("二维码网关地址未通过安全校验")
        var blocked: GatewayResult.Error? = null
        val validUrls = mutableListOf<String>()
        for (candidate in candidates) {
            val validation = hostValidator.validateUrl(candidate)
            if (validation.isFailure) {
                lastError = mapUrlValidationError(validation.exceptionOrNull()!!)
                if (lastError.blockedHost != null) blocked = lastError
                continue
            }
            validUrls += validation.getOrThrow()
        }
        if (validUrls.isEmpty()) return blocked ?: lastError

        // 150ms LAN-first parallel /health race when multiple gateway URLs are embedded in the QR.
        // Single-use /auth/qr-redeem is then issued ONCE to the winning reachable endpoint first,
        // avoiding a 15-45s serial stall on an unreachable primary address.
        val orderedUrls = if (validUrls.size > 1) {
            val fastestHealthy: String? = coroutineScope {
                val winnerChannel = Channel<String>(capacity = Channel.BUFFERED)
                val remaining = AtomicInteger(validUrls.size)
                val hasLanTier = validUrls.any(isLanEndpoint)
                val jobs = validUrls.map { candidateUrl ->
                    launch {
                        try {
                            val isLan = isLanEndpoint(candidateUrl)
                            if (hasLanTier && !isLan && lanHeadStartDelayMs > 0L) {
                                delay(lanHeadStartDelayMs)
                            }
                            val probe = try {
                                apiClient.fetchHealth(candidateUrl, fastProbe = true, updateCache = false)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Throwable) {
                                null
                            }
                            if (probe is GatewayResult.Success) {
                                winnerChannel.trySend(candidateUrl)
                            }
                        } finally {
                            if (remaining.decrementAndGet() == 0) {
                                winnerChannel.close()
                            }
                        }
                    }
                }
                val winner = winnerChannel.receiveCatching().getOrNull()
                jobs.forEach { it.cancel() }
                winnerChannel.close()
                winner
            }
            if (fastestHealthy != null) {
                listOf(fastestHealthy) + validUrls.filterNot { it == fastestHealthy }
            } else {
                validUrls
            }
        } else {
            validUrls
        }

        for (url in orderedUrls) {
            if (expected != generation.get()) return identityError()
            val result = apiClient.redeemQr(url, QrRedeemRequest(uri.ephemeralCode, deviceName, deviceId))
            if (result is GatewayResult.Success) {
                return commitSession(
                    PendingSession(
                        expected, url, result.data, deviceId, deviceName,
                        fallbackUrls = candidates - url,
                        roleNameHint = uri.roleNameHint,
                    ),
                )
            }
            val error = result as GatewayResult.Error
            if (error.httpCode in 400..499 || error.errorCode == "missing_session") return error
            lastError = if (error.httpCode == 0 && PrivateNetworkPolicy.isLoopbackUrl(url)) {
                GatewayResult.Error(NetworkErrorFormatter.formatLoopbackQrWarning())
            } else error
        }
        return blocked ?: lastError
    }

    private suspend fun deviceIdOrNull(): String? = try {
        tokenVault.getOrCreateDeviceId()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    private fun mapUrlValidationError(err: Throwable): GatewayResult.Error = when (err) {
        is MalformedIpAddressException -> GatewayResult.Error(
            message = err.message ?: "地址格式有误，请检查是否多输或漏输了数字。",
            errorCode = AuthRepository.ERROR_CODE_MALFORMED_IP,
        )
        is UntrustedCleartextPublicHostException -> GatewayResult.Error(
            message = err.message ?: "安全提示：公网地址默认建议使用 HTTPS 加密连接。",
            errorCode = AuthRepository.ERROR_CODE_UNTRUSTED_CLEARTEXT_HOST,
            blockedHost = err.host,
        )
        else -> GatewayResult.Error(err.message ?: "网关地址未通过安全校验")
    }

    override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> =
        refreshOrRecoverSession(failedSessionToken = null)

    override suspend fun refreshOrRecoverSession(failedSessionToken: String?): GatewayResult<AuthSessionData> {
        initialStateReady.await()
        val expected = generation.get()
        return refreshMutex.withLock {
            if (generation.get() != expected) return@withLock identityError()
            pendingSave?.let { return@withLock commitSession(it) }
            val state = authState.value
            if (!state.hasSession && state.connectionState != ConnectionState.KEYSTORE_RETRY) {
                return@withLock GatewayResult.Error("请先确认配对", httpCode = 401)
            }
            val tokens = readCredentials(useCache = false) ?: return@withLock storageError()
            if (generation.get() != expected) return@withLock identityError()
            if (!failedSessionToken.isNullOrBlank() && failedSessionToken != tokens.sessionToken) {
                if (failedSessionToken != rotatedSessionToken) return@withLock identityError()
                if (tokens.sessionValid()) return@withLock GatewayResult.Success(tokens.toSessionData())
            }
            val deviceId = tokens.deviceId.orEmpty()
            if (tokens.refreshToken.isNullOrBlank() || deviceId.isBlank() ||
                (tokens.refreshExpiresAt > 0 && tokens.refreshExpiresAt <= clockMs() / 1000.0)
            ) {
                return@withLock finishRecoveryError(expected, GatewayResult.Error(RECOVERY_AUTH_REVOKED_MESSAGE, httpCode = 401))
            }
            if (!failedSessionToken.isNullOrBlank()) {
                lastRefreshFailure?.takeIf {
                    it.generation == expected && clockMs() - it.atMs in 0L..2_000L
                }?.let { return@withLock it.error }
            }
            val deviceName = resolveDeviceName()
            val request = RefreshTokenRequest(tokens.refreshToken, deviceId, deviceName, UUID.randomUUID().toString())
            var url = getGatewayBaseUrl()
            if (url.isBlank() || generation.get() != expected) return@withLock identityError()
            var result = apiClient.refreshSession(url, request)
            if (result is GatewayResult.Error && result.httpCode == 0 &&
                tokens.refreshRetryNonce && tokens.gatewayId.isNotBlank() && generation.get() == expected
            ) {
                val next = probeAndSwitchHealthyEndpointInternal(bypassCoalesce = true)
                if (next != null && next != url && generation.get() == expected) {
                    url = next
                    result = apiClient.refreshSession(url, request)
                }
            }
            if (result is GatewayResult.Error) {
                if (result.httpCode == 0 || result.httpCode >= 500) {
                    lastRefreshFailure = RefreshFailure(expected, clockMs(), result)
                }
                return@withLock finishRecoveryError(expected, result)
            }
            lastRefreshFailure = null
            val data = (result as GatewayResult.Success).data
            if (!data.matches(tokens.gatewayId, tokens.userId, tokens.personaId) ||
                (!data.deviceId.isNullOrBlank() && data.deviceId != deviceId)
            ) {
                return@withLock finishRecoveryError(expected, identityError())
            }
            commitSession(PendingSession(expected, url, data, deviceId, deviceName, previous = tokens))
        }
    }

    private suspend fun finishRecoveryError(expected: Long, error: GatewayResult.Error): GatewayResult.Error =
        commitMutex.withLock {
            if (generation.get() != expected) return@withLock identityError()
            val (next, message) = resolveAuthErrorTransition(ConnectionState.RECONNECTING, error, true)
            if (next == ConnectionState.AUTH_EXPIRED) {
                disconnectLocked(ConnectionState.AUTH_EXPIRED, message)
            } else {
                _authState.value = authState.value.copy(connectionState = next, statusMessage = message)
            }
            error
        }

    override suspend fun confirmStatus(pairingId: String, status: GatewayStatusData): Boolean =
        commitMutex.withLock {
            val current = authState.value
            if (!current.hasSession || current.pairingId != pairingId) return@withLock false
            fun conflicts(known: String, confirmed: String) =
                known.isNotBlank() && confirmed.isNotBlank() && known != confirmed
            if (conflicts(current.userId, status.userId) || conflicts(current.gatewayId, status.gatewayId) ||
                conflicts(current.personaId, status.personaId) || conflicts(current.deviceId, status.deviceId)
            ) {
                disconnectLocked(ConnectionState.AUTH_EXPIRED, "小屋的配对身份已变更，请重新扫码配对")
                return@withLock false
            }
            if (status.userId.isBlank() || status.gatewayId.isBlank() || status.personaId.isBlank()) {
                return@withLock !current.hasVerifiedOwner
            }
            val caps = status.capabilities
            val cached = (tokenVault.readTokens() as? VaultReadResult.Success)?.value ?: return@withLock false
            val confirmed = cached.copy(
                gatewayId = status.gatewayId,
                userId = status.userId,
                personaId = status.personaId,
                momentReceipts = caps.momentReceipts,
                locationReceipts = caps.locationReceipts,
                travelPlanRevision = caps.travelPlanRevision,
                healthSnapshotPatch = caps.healthSnapshotPatch,
                refreshRetryNonce = caps.refreshRetryNonce,
            )
            if (cached != confirmed) {
                if (tokenVault.saveTokens(confirmed).isFailure) return@withLock false
                publish(current.baseUrl, confirmed, "已连接陪伴小屋")
            }
            true
        }

    override suspend fun getActiveSessionToken(): String? {
        initialStateReady.await()
        val expected = generation.get()
        pendingSave?.let { attempt ->
            val saved = commitSession(attempt)
            // A failed explicit pairing must never resume a request from the previous pairing.
            if (attempt.previous == null) return null
            return (saved as? GatewayResult.Success)?.data?.sessionToken
        }
        val state = authState.value
        if (!state.hasSession && state.connectionState != ConnectionState.KEYSTORE_RETRY) return null
        val tokens = readCredentials(useCache = true) ?: return null
        if (generation.get() != expected) return null
        if (!tokens.refreshToken.isNullOrBlank() &&
            (tokens.sessionToken.isNullOrBlank() || !tokens.sessionValid(marginSeconds = 300))
        ) {
            val refreshed = refreshOrRecoverSession(tokens.sessionToken)
            if (refreshed is GatewayResult.Success) return refreshed.data.sessionToken
            if (generation.get() != expected || !authState.value.hasSession || !tokens.sessionValid()) return null
        }
        if (!tokens.sessionValid()) {
            finishRecoveryError(expected, GatewayResult.Error(RECOVERY_AUTH_REVOKED_MESSAGE, httpCode = 401))
            return null
        }
        return tokens.sessionToken
    }

    private fun VaultTokens.sessionValid(marginSeconds: Int = 0): Boolean =
        !sessionToken.isNullOrBlank() && (sessionExpiresAt == 0.0 || sessionExpiresAt > clockMs() / 1000.0 + marginSeconds)

    private suspend fun readCredentials(useCache: Boolean): VaultTokens? {
        val expected = generation.get()
        val read = tokenVault.readTokens(useCache)
        return commitMutex.withLock {
            if (expected != generation.get()) return@withLock null
            if (read is VaultReadResult.Success && read.value.hasAnyCredential) {
                val tokens = read.value
                if (authState.value.connectionState == ConnectionState.KEYSTORE_RETRY && pendingSave == null) {
                    restoreInitialAuthState()
                }
                if (authState.value.hasSession && tokens.pairingId == authState.value.pairingId) {
                    return@withLock tokens
                }
            }
            cachedSessionToken = null
            _authState.value = if (read is VaultReadResult.TransientError) {
                authState.value.copy(connectionState = ConnectionState.KEYSTORE_RETRY, statusMessage = read.message)
            } else AuthState(connectionState = ConnectionState.AUTH_EXPIRED, statusMessage = RECOVERY_AUTH_REVOKED_MESSAGE)
            null
        }
    }

    override fun peekCachedSessionToken(): String? = cachedSessionToken

    override fun peekCachedGatewayBaseUrl(): String =
        cachedGatewayBaseUrl.ifBlank { _authState.value.baseUrl }

    override suspend fun getGatewayBaseUrl(): String {
        initialStateReady.await()
        return cachedGatewayBaseUrl
    }

    /**
     * Hedged Parallel Race multi-endpoint roaming (Wi-Fi LAN <-> Tailscale/5G WAN):
     * - Serialized by [failoverMutex] with short coalescing so concurrent network-change observers
     *   never race or rewrite DataStore multiple times.
     * - Direct LAN endpoints start at `t = 0ms`; Tailscale/WAN endpoints start after a 150ms LAN
     *   head-start window (`LAN_HEAD_START_DELAY_MS`). The first matching gateway wins and cancels
     *   all remaining in-flight probes (eliminating 5s+ blackholed LAN hangs on Wi-Fi -> 5G switch).
     */
    override suspend fun probeAndSwitchHealthyEndpoint(): String? =
        probeAndSwitchHealthyEndpointInternal(bypassCoalesce = false)

    private suspend fun probeAndSwitchHealthyEndpointInternal(
        bypassCoalesce: Boolean,
    ): String? = failoverMutex.withLock {
        initialStateReady.await()
        val expected = generation.get()
        val owner = authState.value
        if (!owner.hasSession || owner.gatewayId.isBlank()) return@withLock null
        val settings = privacySettingsStore.currentSettings()
        if (owner.pairingId != settings.pairingId) return@withLock null
        val primary = PrivateNetworkPolicy.normalizeBaseUrl(settings.gatewayBaseUrl)
        val candidates = (listOf(primary) + settings.gatewayFallbackUrls)
            .map { PrivateNetworkPolicy.normalizeBaseUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()
        if (candidates.size <= 1) return@withLock primary.takeIf { it.isNotBlank() }

        val nowMs = clockMs()
        if (!bypassCoalesce &&
            lastFailoverWinner != null &&
            lastFailoverWinner.equals(primary, ignoreCase = true) &&
            (nowMs - lastFailoverSuccessAtMs) in 0L until failoverCoalesceWindowMs
        ) {
            return@withLock lastFailoverWinner
        }

        val validCandidates = candidates.filter { hostValidator.validateUrl(it).isSuccess }
        if (validCandidates.isEmpty()) return@withLock null

        val winner: String? = coroutineScope {
            val winnerChannel = Channel<String>(capacity = Channel.BUFFERED)
            val remaining = AtomicInteger(validCandidates.size)
            val hasLanTier = validCandidates.any(isLanEndpoint)
            val jobs = validCandidates.map { candidate ->
                launch {
                    val isLan = isLanEndpoint(candidate)
                    if (hasLanTier && !isLan && lanHeadStartDelayMs > 0L) {
                        delay(lanHeadStartDelayMs)
                    }
                    val probe = runCatching { apiClient.fetchHealth(candidate, fastProbe = true, updateCache = false) }.getOrNull()
                    if (probe is GatewayResult.Success && probe.data.gatewayId == owner.gatewayId &&
                        (!bypassCoalesce || probe.data.capabilities.refreshRetryNonce)
                    ) {
                        winnerChannel.trySend(candidate)
                    }
                    if (remaining.decrementAndGet() == 0) {
                        winnerChannel.close()
                    }
                }
            }
            val firstWinner = runCatching { winnerChannel.receive() }.getOrNull()
            jobs.forEach { it.cancel() }
            winnerChannel.close()
            firstWinner
        }

        if (winner == null) return@withLock null

        commitMutex.withLock commit@{
            if (generation.get() != expected || !authState.value.hasSession) return@commit null
            if (!winner.equals(primary, ignoreCase = true)) {
                val remainingFallbacks = candidates.filterNot { it.equals(winner, ignoreCase = true) }
                privacySettingsStore.update { current ->
                    current.copy(
                        gatewayBaseUrl = winner,
                        gatewayFallbackUrls = remainingFallbacks,
                    )
                }
                _authState.value = _authState.value.copy(
                    baseUrl = winner,
                    statusMessage = "已自动切换至更通畅的网络线路",
                )
                cachedGatewayBaseUrl = winner
                apiClient.clearMapBundleCache(primary)
            }
            serverCapabilityCache.setActiveServer(winner)
            lastFailoverWinner = winner
            lastFailoverSuccessAtMs = clockMs()
            winner
        }
    }

    companion object {
        const val LAN_HEAD_START_DELAY_MS = 150L
        const val FAILOVER_COALESCE_WINDOW_MS = 1_500L

        const val RECOVERY_AUTH_REVOKED_MESSAGE =
            "配对凭证已失效或已被电脑端撤销，请重新扫码配对"
        const val RECOVERY_VERSION_MISMATCH_MESSAGE =
            "配对凭证已失效或电脑端网关版本不匹配，请重新扫码配对"

        /**
         * Pure state-machine resolver ensuring transient [ConnectionState.RECONNECTING] or
         * [ConnectionState.CONNECTING] states NEVER hang indefinitely on `403`/`404`/`405`/`410`
         * (e.g. pairing revoked or server downgraded without `/auth/refresh`) or `5xx` responses.
         */
        internal fun resolveAuthErrorTransition(
            currentState: ConnectionState,
            error: GatewayResult.Error,
            isSessionRecovery: Boolean,
        ): Pair<ConnectionState, String> {
            val code = error.httpCode
            return when {
                code in setOf(400, 401, 403, 409) -> {
                    val msg = if (isSessionRecovery) {
                        RECOVERY_AUTH_REVOKED_MESSAGE
                    } else {
                        error.message.ifBlank { RECOVERY_AUTH_REVOKED_MESSAGE }
                    }
                    ConnectionState.AUTH_EXPIRED to msg
                }

                code in setOf(404, 405, 410) && isSessionRecovery -> {
                    ConnectionState.AUTH_EXPIRED to RECOVERY_VERSION_MISMATCH_MESSAGE
                }

                code == 0 -> {
                    ConnectionState.OFFLINE to error.message.ifBlank { "暂时无法连接电脑端，等待网络恢复" }
                }

                currentState == ConnectionState.RECONNECTING -> {
                    ConnectionState.OFFLINE to error.message.ifBlank { "电脑端暂时不可用，请稍后重试" }
                }

                currentState == ConnectionState.CONNECTING -> {
                    val fallbackConn = when {
                        code in setOf(404, 405, 410) -> ConnectionState.AUTH_EXPIRED
                        code in 500..599 -> ConnectionState.OFFLINE
                        else -> ConnectionState.UNPAIRED
                    }
                    fallbackConn to error.message
                }

                else -> currentState to error.message
            }
        }
    }

    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> =
        executeWithAutoAuthRetry { url, token -> apiClient.listPairedDevices(url, token) }

    override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> =
        executeWithAutoAuthRetry { url, token -> apiClient.revokeDevice(url, token, deviceId) }

    override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> {
        initialStateReady.await()
        val (url, token) = commitMutex.withLock {
            val url = cachedGatewayBaseUrl
            val token = cachedSessionToken
            val cleared = disconnectLocked(ConnectionState.UNPAIRED, "本机已断开连接")
            if (!cleared) return GatewayResult.Error("本机清理未完成，请检查存储后重试", errorCode = "local_cleanup_failed")
            url to token
        }
        if (url.isBlank() || token.isNullOrBlank()) {
            return GatewayResult.Error("本机已断开，电脑端状态尚未确认", uncertain = true)
        }
        return apiClient.closeSession(url, token, revokeRefresh)
    }

    private suspend fun disconnectLocked(state: ConnectionState, message: String): Boolean = withContext(NonCancellable) {
        generation.incrementAndGet()
        cachedSessionToken = null
        pendingSave = null
        _authState.value = AuthState(connectionState = state, baseUrl = cachedGatewayBaseUrl, statusMessage = message)
        clearServerCaches()
        val reset = runCatching {
            privacySettingsStore.update {
                it.withoutPairingGrants().copy(pairingId = UUID.randomUUID().toString())
            }
        }
        PrivateNetworkPolicy.setTrustedCleartextHosts(privacySettingsStore.currentSettings().trustedCleartextHosts)
        val cleared = runCatching { tokenVault.clearAll() }
        reset.isSuccess && cleared.isSuccess
    }

    private fun clearServerCaches() {
        rotatedSessionToken = null
        lastFailoverWinner = null
        lastFailoverSuccessAtMs = 0L
        serverCapabilityCache.resetForServer(cachedGatewayBaseUrl)
        serverCapabilityCache.setActiveServer("")
        apiClient.clearMapBundleCache()
    }

    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> =
        lanMdnsDiscovery.discoverGateways()

    private suspend fun restoreInitialAuthState() {
        val settings = privacySettingsStore.currentSettings()
        PrivateNetworkPolicy.setTrustedCleartextHosts(settings.trustedCleartextHosts)
        val url = settings.gatewayBaseUrl.trim()
        cachedGatewayBaseUrl = url
        if (url.isBlank()) return
        when (val read = tokenVault.readTokens(useCache = false)) {
            VaultReadResult.Empty -> _authState.value = AuthState(baseUrl = url)
            is VaultReadResult.TransientError -> {
                _authState.value = AuthState(ConnectionState.KEYSTORE_RETRY, url, statusMessage = read.message)
            }
            is VaultReadResult.PermanentlyInvalidated -> {
                _authState.value = AuthState(ConnectionState.AUTH_EXPIRED, url, statusMessage = "安全密钥已重置，请重新配对")
            }
            is VaultReadResult.Success -> {
                val tokens = read.value
                if (tokens.pairingId != settings.pairingId || !tokens.hasAnyCredential) {
                    _authState.value = AuthState(baseUrl = url, statusMessage = "请重新确认配对")
                    return
                }
                publish(url, tokens, "已恢复本机配对，等待小屋确认")
            }
        }
    }

    private data class PendingSession(
        val generation: Long,
        val url: String,
        val session: AuthSessionData,
        val deviceId: String,
        val deviceName: String,
        val fallbackUrls: List<String> = emptyList(),
        val roleNameHint: String = "",
        val previous: VaultTokens? = null,
        val pairingId: String = previous?.pairingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
    )

    private suspend fun commitSession(attempt: PendingSession): GatewayResult<AuthSessionData> = commitMutex.withLock {
        if (attempt.generation != generation.get()) return@withLock identityError()
        val data = attempt.session
        val previous = attempt.previous
        val tokens = VaultTokens(
            sessionToken = data.sessionToken,
            refreshToken = data.refreshToken,
            deviceId = data.deviceId?.takeIf(String::isNotBlank) ?: attempt.deviceId,
            sessionExpiresAt = data.sessionExpiresAt,
            refreshExpiresAt = data.refreshExpiresAt ?: 0.0,
            pairingId = attempt.pairingId,
            gatewayId = data.gatewayId,
            userId = data.userId,
            personaId = data.personaId,
            refreshRetryNonce = data.capabilities.refreshRetryNonce || previous?.refreshRetryNonce == true,
            momentReceipts = data.capabilities.momentReceipts || previous?.momentReceipts == true,
            locationReceipts = data.capabilities.locationReceipts || previous?.locationReceipts == true,
            travelPlanRevision = data.capabilities.travelPlanRevision || previous?.travelPlanRevision == true,
            healthSnapshotPatch = data.capabilities.healthSnapshotPatch || previous?.healthSnapshotPatch == true,
        )
        if (!tokens.sessionValid()) {
            return@withLock GatewayResult.Error("小屋返回的会话已失效，请重新配对", httpCode = 401)
        }
        // The same id must be durable in both stores before credentials become usable.
        withContext(NonCancellable) {
            if (previous == null) {
                cachedSessionToken = null
                _authState.value = AuthState(connectionState = ConnectionState.CONNECTING)
                clearServerCaches()
            }
            val saved = runCatching {
                tokenVault.saveTokens(tokens).getOrThrow()
                if (previous == null || previous.pairingId != tokens.pairingId) {
                    privacySettingsStore.update { settings ->
                        if (previous != null) {
                            settings.copy(pairingId = tokens.pairingId)
                        } else {
                            settings.withoutPairingGrants().copy(
                                pairingId = tokens.pairingId,
                                gatewayBaseUrl = attempt.url,
                                gatewayFallbackUrls = attempt.fallbackUrls,
                                deviceName = settings.deviceName.ifBlank { attempt.deviceName },
                                customRoleAlias = data.roleName.orEmpty().ifBlank { attempt.roleNameHint },
                            )
                        }
                    }
                }
            }
            if (saved.isFailure) {
                pendingSave = attempt
                cachedSessionToken = null
                _authState.value = AuthState(ConnectionState.KEYSTORE_RETRY, statusMessage = storageError().message)
                return@withContext storageError()
            }
            pendingSave = null
            if (previous == null) {
                generation.incrementAndGet()
                serverCapabilityCache.resetForServer(attempt.url)
            }
            val url = if (previous == null) attempt.url else cachedGatewayBaseUrl
            rotatedSessionToken = previous?.sessionToken
            publish(url, tokens, "已连接陪伴小屋")
            if (previous == null) {
                scope.launch {
                    if (authState.value.pairingId == tokens.pairingId) {
                        runCatching { apiClient.prepareRooms(url, data.sessionToken) }
                    }
                }
            }
            GatewayResult.Success(data)
        }
    }

    private fun publish(url: String, tokens: VaultTokens, message: String) {
        val v2 = !tokens.refreshToken.isNullOrBlank()
        cachedSessionToken = tokens.sessionToken?.takeIf { tokens.sessionValid() }
        cachedGatewayBaseUrl = url
        serverCapabilityCache.setActiveServer(url)
        _authState.value = AuthState(
            connectionState = if (v2) ConnectionState.CONNECTED_V2 else ConnectionState.CONNECTED_V1,
            baseUrl = url,
            userId = tokens.userId,
            deviceId = tokens.deviceId.orEmpty(),
            apiVersion = if (v2) "2.0" else "1.0",
            statusMessage = message,
            pairingId = tokens.pairingId,
            gatewayId = tokens.gatewayId,
            personaId = tokens.personaId,
            momentReceipts = tokens.momentReceipts,
            locationReceipts = tokens.locationReceipts,
            travelPlanRevision = tokens.travelPlanRevision,
            healthSnapshotPatch = tokens.healthSnapshotPatch,
        )
    }

    private fun VaultTokens.toSessionData() = AuthSessionData(
        sessionToken = sessionToken.orEmpty(),
        refreshToken = refreshToken,
        sessionExpiresAt = sessionExpiresAt,
        refreshExpiresAt = refreshExpiresAt,
        deviceId = deviceId,
        userId = userId,
        gatewayId = gatewayId,
        personaId = personaId,
        apiVersion = if (refreshToken.isNullOrBlank()) "1.0" else "2.0",
    )

    private fun AuthSessionData.matches(gateway: String, user: String, persona: String = ""): Boolean =
        (gateway.isBlank() || gateway == gatewayId) &&
            (user.isBlank() || user == userId) &&
            (persona.isBlank() || persona == personaId)

    private fun storageError() = GatewayResult.Error("本机暂时无法保存配对，请检查存储后重试", errorCode = "keystore_transient_error")

    private fun identityError() = GatewayResult.Error("配对信息已变更，请重新确认", httpCode = 403, errorCode = "pairing_changed")

    private suspend fun resolveDeviceName(): String {
        val custom = privacySettingsStore.currentSettings().deviceName.trim()
        if (custom.isNotBlank()) return custom
        val brand = runCatching { Build.MANUFACTURER.orEmpty() }.getOrDefault("")
        val model = runCatching { Build.MODEL.orEmpty() }.getOrDefault("Android")
        return listOf(brand, model).filter { it.isNotBlank() }.distinct().joinToString(" ").take(48)
            .ifBlank { "Android 设备" }
    }
}
