package com.companion.space.data.repository.impl

import android.os.Build
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.LanMdnsDiscovery
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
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
    private val failoverMutex = Mutex()
    private val initialStateReady = CompletableDeferred<Unit>()

    @Volatile
    private var lastFailoverSuccessAtMs: Long = 0L

    @Volatile
    private var lastFailoverWinner: String? = null

    @Volatile
    private var cachedSessionToken: String? = null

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
        val normalized = PrivateNetworkPolicy.trustCleartextHost(host) ?: return
        privacySettingsStore.update { current ->
            current.copy(
                trustedCleartextHosts = (current.trustedCleartextHosts + normalized).distinct(),
            )
        }
    }

    override suspend fun pairWithToken(
        baseUrl: String,
        pairingToken: String,
        userId: String,
    ): GatewayResult<AuthSessionData> {
        initialStateReady.await()
        val normalizedUrl = PrivateNetworkPolicy.normalizeBaseUrl(baseUrl)
        val validated = hostValidator.validateUrl(normalizedUrl).getOrElse { err ->
            return mapUrlValidationError(err)
        }

        _authState.value = _authState.value.copy(
            connectionState = ConnectionState.CONNECTING,
            baseUrl = validated,
            statusMessage = "正在连接网关...",
        )

        serverCapabilityCache.resetForServer(validated)
        serverCapabilityCache.setActiveServer(validated)

        val health = apiClient.fetchHealth(validated)
        val isV2Gateway = (health as? GatewayResult.Success)?.data?.isV2 == true

        val deviceId = tokenVault.getOrCreateDeviceId()
        val deviceName = resolveDeviceName()
        val pairResult = apiClient.pair(
            baseUrl = validated,
            pairingToken = pairingToken.trim(),
            request = PairRequest(
                deviceName = deviceName,
                deviceId = deviceId,
                userId = userId.trim(),
            ),
            preferAuthAlias = isV2Gateway,
        )

        return handleAuthSuccess(
            baseUrl = validated,
            result = pairResult,
            fallbackDeviceId = deviceId,
            deviceName = deviceName,
            v1FallbackPairingToken = pairingToken.trim(),
        )
    }

    override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> {
        initialStateReady.await()
        val orderedCandidates = (listOf(uri.baseUrl) + uri.fallbackUrls)
            .map { PrivateNetworkPolicy.normalizeBaseUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()
        // Try non-loopback endpoints before any accidentally generated loopback address
        val candidates = orderedCandidates.filterNot { PrivateNetworkPolicy.isLoopbackUrl(it) } +
            orderedCandidates.filter { PrivateNetworkPolicy.isLoopbackUrl(it) }

        val deviceId = tokenVault.getOrCreateDeviceId()
        val deviceName = resolveDeviceName()
        var lastError: GatewayResult.Error = GatewayResult.Error("二维码网关地址未通过安全校验")
        var untrustedPublicError: GatewayResult.Error? = null
        var malformedIpError: GatewayResult.Error? = null
        var attemptedAnyNetworkCall = false

        for (candidate in candidates) {
            val validation = hostValidator.validateUrl(candidate)
            if (validation.isFailure) {
                val mapped = mapUrlValidationError(
                    validation.exceptionOrNull() ?: IllegalArgumentException("二维码网关地址未通过安全校验"),
                )
                lastError = mapped
                if (mapped.errorCode == AuthRepository.ERROR_CODE_UNTRUSTED_CLEARTEXT_HOST && untrustedPublicError == null) {
                    untrustedPublicError = mapped
                } else if (mapped.errorCode == AuthRepository.ERROR_CODE_MALFORMED_IP && malformedIpError == null) {
                    malformedIpError = mapped
                }
                continue
            }
            val validated = validation.getOrThrow()
            attemptedAnyNetworkCall = true
            serverCapabilityCache.resetForServer(validated)
            serverCapabilityCache.setActiveServer(validated)

            _authState.value = _authState.value.copy(
                connectionState = ConnectionState.CONNECTING,
                baseUrl = validated,
                statusMessage = "正在验证临时配对二维码…",
            )

            val redeemResult = apiClient.redeemQr(
                baseUrl = validated,
                request = QrRedeemRequest(
                    code = uri.ephemeralCode,
                    deviceName = deviceName,
                    deviceId = deviceId,
                    userId = "",
                ),
            )

            if (redeemResult is GatewayResult.Success) {
                val persistedFallbacks = orderedCandidates.filterNot { it.equals(validated, ignoreCase = true) }
                if (uri.roleNameHint.isNotBlank()) {
                    val currentSettings = privacySettingsStore.currentSettings()
                    if (currentSettings.customRoleAlias.isBlank()) {
                        privacySettingsStore.update { it.copy(customRoleAlias = uri.roleNameHint) }
                    }
                }
                return handleAuthSuccess(
                    baseUrl = validated,
                    result = redeemResult,
                    fallbackDeviceId = deviceId,
                    deviceName = deviceName,
                    v1FallbackPairingToken = null, // QR pairing NEVER stores master pairing_token
                    fallbackUrls = persistedFallbacks,
                )
            }

            val err = redeemResult as GatewayResult.Error
            lastError = if (err.httpCode == 0 && PrivateNetworkPolicy.isLoopbackUrl(validated)) {
                GatewayResult.Error(NetworkErrorFormatter.formatLoopbackQrWarning())
            } else {
                err
            }
            // Stop immediately if the gateway explicitly rejected/expired the code (4xx)
            if (err.httpCode in 400..499) {
                return handleAuthSuccess(
                    baseUrl = validated,
                    result = err,
                    fallbackDeviceId = deviceId,
                    deviceName = deviceName,
                    v1FallbackPairingToken = null,
                )
            }
        }

        if (!attemptedAnyNetworkCall && malformedIpError != null) {
            return malformedIpError
        }
        if (untrustedPublicError != null) {
            return untrustedPublicError
        }
        return lastError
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
        return refreshMutex.withLock {
        val baseUrl = getGatewayBaseUrl()
        if (baseUrl.isBlank()) {
            _authState.value = AuthState(connectionState = ConnectionState.UNPAIRED)
            return@withLock GatewayResult.Error("尚未配对网关")
        }

        when (val read = tokenVault.readTokens(useCache = false)) {
            VaultReadResult.Empty -> {
                _authState.value = AuthState(
                    connectionState = ConnectionState.UNPAIRED,
                    baseUrl = baseUrl,
                    statusMessage = "请重新扫码或输入配对密钥",
                )
                return@withLock GatewayResult.Error("本地无有效凭证")
            }
            is VaultReadResult.TransientError -> {
                // CRITICAL: Preserve ciphertext and signal KEYSTORE_RETRY rather than signing out!
                _authState.value = _authState.value.copy(
                    connectionState = ConnectionState.KEYSTORE_RETRY,
                    baseUrl = baseUrl,
                    statusMessage = read.message,
                )
                return@withLock GatewayResult.Error(read.message, errorCode = "keystore_transient_error")
            }
            is VaultReadResult.PermanentlyInvalidated -> {
                _authState.value = AuthState(
                    connectionState = ConnectionState.AUTH_EXPIRED,
                    baseUrl = baseUrl,
                    statusMessage = "系统安全密钥已重置，请重新扫码配对",
                )
                return@withLock GatewayResult.Error("系统密钥已永久失效，请重新配对", errorCode = "keystore_invalidated")
            }
            is VaultReadResult.Success -> {
                val tokens = read.value
                // Single-flight 401 deduplication: if another concurrent coroutine already rotated
                // the session while we waited on refreshMutex, immediately reuse the fresh token
                // instead of triggering a duplicate /auth/refresh rotation storm!
                val cleanFailed = failedSessionToken?.trim()?.takeIf { it.isNotEmpty() }
                val currentSession = tokens.sessionToken?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanFailed != null && currentSession != null && currentSession != cleanFailed) {
                    val hasRefresh = !tokens.refreshToken.isNullOrBlank()
                    return@withLock GatewayResult.Success(
                        AuthSessionData(
                            sessionToken = currentSession,
                            refreshToken = tokens.refreshToken,
                            deviceId = tokens.deviceId,
                            sessionExpiresAt = tokens.sessionExpiresAt,
                            refreshExpiresAt = tokens.refreshExpiresAt.takeIf { it > 0.0 },
                            apiVersion = if (hasRefresh) "2.0" else "1.0",
                        ),
                    )
                }

                val deviceId = tokens.deviceId?.takeIf { it.isNotBlank() } ?: tokenVault.getOrCreateDeviceId()
                val deviceName = resolveDeviceName()
                // Single-use retry_nonce bound to this recovery attempt so a weak-network
                // failover retry hits the server's 15s grace window instead of triggering RFC 6819 revocation.
                val retryNonce = UUID.randomUUID().toString()

                _authState.value = _authState.value.copy(
                    connectionState = ConnectionState.RECONNECTING,
                    baseUrl = baseUrl,
                    statusMessage = "正在静默续期会话...",
                )

                suspend fun executeRecoveryCall(targetBaseUrl: String): GatewayResult<AuthSessionData> = when {
                    !tokens.refreshToken.isNullOrBlank() -> {
                        apiClient.refreshSession(
                            baseUrl = targetBaseUrl,
                            request = RefreshTokenRequest(
                                refreshToken = tokens.refreshToken,
                                deviceId = deviceId,
                                deviceName = deviceName,
                                retryNonce = retryNonce,
                            ),
                            fallbackPairingToken = tokens.pairingToken,
                        )
                    }
                    !tokens.pairingToken.isNullOrBlank() -> {
                        apiClient.pair(
                            baseUrl = targetBaseUrl,
                            pairingToken = tokens.pairingToken,
                            request = PairRequest(
                                deviceName = deviceName,
                                deviceId = deviceId,
                            ),
                        )
                    }
                    else -> GatewayResult.Error("无可用续期凭证", httpCode = 401)
                }

                if (tokens.refreshToken.isNullOrBlank() && tokens.pairingToken.isNullOrBlank()) {
                    _authState.value = _authState.value.copy(
                        connectionState = ConnectionState.AUTH_EXPIRED,
                        statusMessage = "登录已过期，请重新扫码配对",
                    )
                    return@withLock GatewayResult.Error("无可用续期凭证", httpCode = 401)
                }

                var activeBaseUrl = baseUrl
                var result = executeRecoveryCall(activeBaseUrl)

                // Linked endpoint failover: if refresh/pair hit a network transport failure
                // (e.g. Wi-Fi -> 5G leaving a blackholed LAN IP), race healthy endpoints and retry ONCE!
                if (result is GatewayResult.Error && result.httpCode == 0) {
                    val switchedUrl = probeAndSwitchHealthyEndpointInternal(bypassCoalesce = true)
                    if (!switchedUrl.isNullOrBlank() && !switchedUrl.equals(activeBaseUrl, ignoreCase = true)) {
                        activeBaseUrl = switchedUrl
                        result = executeRecoveryCall(activeBaseUrl)
                    }
                }

                return@withLock handleAuthSuccess(
                    baseUrl = activeBaseUrl,
                    result = result,
                    fallbackDeviceId = deviceId,
                    deviceName = deviceName,
                    v1FallbackPairingToken = tokens.pairingToken,
                    isSessionRecovery = true,
                )
            }
        }
        }
    }

    override suspend fun getActiveSessionToken(): String? {
        initialStateReady.await()
        val read = tokenVault.readTokens(useCache = true)
        if (read is VaultReadResult.Success) {
            val tokens = read.value
            val nowSec = System.currentTimeMillis() / 1000.0
            val expiresSoon = tokens.sessionExpiresAt > 0.0 && (tokens.sessionExpiresAt - nowSec) < 300.0
            if (!tokens.sessionToken.isNullOrBlank() && !expiresSoon) {
                cachedSessionToken = tokens.sessionToken
                return tokens.sessionToken
            }
            if (!tokens.refreshToken.isNullOrBlank() || !tokens.pairingToken.isNullOrBlank()) {
                val refreshed = refreshOrRecoverSession(failedSessionToken = tokens.sessionToken)
                if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                    cachedSessionToken = refreshed.data.sessionToken
                    return refreshed.data.sessionToken
                }
            }
            val fallback = tokens.sessionToken?.takeIf { it.isNotBlank() }
            if (fallback != null) {
                cachedSessionToken = fallback
            }
            return fallback
        }
        return null
    }

    override fun peekCachedSessionToken(): String? = cachedSessionToken

    override fun peekCachedGatewayBaseUrl(): String =
        cachedGatewayBaseUrl.ifBlank { _authState.value.baseUrl }

    override suspend fun getGatewayBaseUrl(): String {
        initialStateReady.await()
        val resolved = privacySettingsStore.currentSettings().gatewayBaseUrl.trim()
        if (resolved.isNotBlank()) {
            cachedGatewayBaseUrl = resolved
        }
        return resolved
    }

    /**
     * Hedged Parallel Race multi-endpoint roaming (Wi-Fi LAN <-> Tailscale/5G WAN):
     * - Serialized by [failoverMutex] with short coalescing so concurrent network-change observers
     *   never race or rewrite DataStore multiple times.
     * - Direct LAN endpoints start at `t = 0ms`; Tailscale/WAN endpoints start after a 150ms LAN
     *   head-start window (`LAN_HEAD_START_DELAY_MS`). First 200 OK wins immediately and cancels
     *   all remaining in-flight probes (eliminating 5s+ blackholed LAN hangs on Wi-Fi -> 5G switch).
     */
    override suspend fun probeAndSwitchHealthyEndpoint(): String? =
        probeAndSwitchHealthyEndpointInternal(bypassCoalesce = false)

    private suspend fun probeAndSwitchHealthyEndpointInternal(
        bypassCoalesce: Boolean,
    ): String? = failoverMutex.withLock {
        val settings = privacySettingsStore.currentSettings()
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
                    val probe = runCatching { apiClient.fetchHealth(candidate, fastProbe = true) }.getOrNull()
                    if (probe is GatewayResult.Success) {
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
                code in setOf(401, 403) -> {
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

    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> {
        val baseUrl = getGatewayBaseUrl()
        val token = getActiveSessionToken()
            ?: return GatewayResult.Error("尚未登录网关", httpCode = 401)
        val first = apiClient.listPairedDevices(baseUrl, token)
        if (first is GatewayResult.Error && first.httpCode == 401) {
            val repaired = refreshOrRecoverSession(failedSessionToken = token)
            if (repaired is GatewayResult.Success && repaired.data.sessionToken.isNotBlank()) {
                val latestBaseUrl = getGatewayBaseUrl().ifBlank { baseUrl }
                return apiClient.listPairedDevices(latestBaseUrl, repaired.data.sessionToken)
            }
        }
        return first
    }

    override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> {
        val baseUrl = getGatewayBaseUrl()
        val token = getActiveSessionToken()
            ?: return GatewayResult.Error("尚未登录网关", httpCode = 401)
        val first = apiClient.revokeDevice(baseUrl, token, deviceId)
        if (first is GatewayResult.Error && first.httpCode == 401) {
            val repaired = refreshOrRecoverSession(failedSessionToken = token)
            if (repaired is GatewayResult.Success && repaired.data.sessionToken.isNotBlank()) {
                val latestBaseUrl = getGatewayBaseUrl().ifBlank { baseUrl }
                return apiClient.revokeDevice(latestBaseUrl, repaired.data.sessionToken, deviceId)
            }
        }
        return first
    }

    override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> {
        val baseUrl = getGatewayBaseUrl()
        val token = (tokenVault.readTokens() as? VaultReadResult.Success)?.value?.sessionToken
        val remoteRes = if (baseUrl.isNotBlank() && !token.isNullOrBlank()) {
            apiClient.closeSession(baseUrl, token, revokeRefresh)
        } else {
            GatewayResult.Success(true)
        }
        tokenVault.clearAll()
        cachedSessionToken = null
        serverCapabilityCache.resetForServer(baseUrl)
        _authState.value = AuthState(
            connectionState = ConnectionState.UNPAIRED,
            baseUrl = baseUrl,
            statusMessage = "已安全退出登录",
        )
        return remoteRes
    }

    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> =
        lanMdnsDiscovery.discoverGateways()

    private suspend fun restoreInitialAuthState() {
        val settings = privacySettingsStore.currentSettings()
        PrivateNetworkPolicy.setTrustedCleartextHosts(settings.trustedCleartextHosts)
        val baseUrl = settings.gatewayBaseUrl.trim()
        cachedGatewayBaseUrl = baseUrl
        serverCapabilityCache.setActiveServer(baseUrl)
        if (baseUrl.isBlank()) {
            _authState.value = AuthState(connectionState = ConnectionState.UNPAIRED)
            return
        }

        when (val read = tokenVault.readTokens(useCache = false)) {
            VaultReadResult.Empty -> {
                _authState.value = AuthState(
                    connectionState = ConnectionState.UNPAIRED,
                    baseUrl = baseUrl,
                )
            }
            is VaultReadResult.TransientError -> {
                _authState.value = AuthState(
                    connectionState = ConnectionState.KEYSTORE_RETRY,
                    baseUrl = baseUrl,
                    statusMessage = read.message,
                )
            }
            is VaultReadResult.PermanentlyInvalidated -> {
                _authState.value = AuthState(
                    connectionState = ConnectionState.AUTH_EXPIRED,
                    baseUrl = baseUrl,
                    statusMessage = "安全密钥已重置，请重新配对",
                )
            }
            is VaultReadResult.Success -> {
                val tokens = read.value
                if (!tokens.hasAnyCredential) {
                    cachedSessionToken = null
                    _authState.value = AuthState(connectionState = ConnectionState.UNPAIRED, baseUrl = baseUrl)
                } else {
                    cachedSessionToken = tokens.sessionToken?.takeIf { it.isNotBlank() }
                    val isV2 = !tokens.refreshToken.isNullOrBlank()
                    _authState.value = AuthState(
                        connectionState = if (isV2) ConnectionState.CONNECTED_V2 else ConnectionState.CONNECTED_V1,
                        baseUrl = baseUrl,
                        deviceId = tokens.deviceId.orEmpty(),
                        apiVersion = if (isV2) "2.0" else "1.0",
                        statusMessage = "已恢复安全会话",
                    )
                }
            }
        }
    }

    private suspend fun handleAuthSuccess(
        baseUrl: String,
        result: GatewayResult<AuthSessionData>,
        fallbackDeviceId: String,
        deviceName: String,
        v1FallbackPairingToken: String?,
        fallbackUrls: List<String>? = null,
        isSessionRecovery: Boolean = false,
    ): GatewayResult<AuthSessionData> {
        return when (result) {
            is GatewayResult.Error -> {
                val (nextConn, nextMessage) = resolveAuthErrorTransition(
                    currentState = _authState.value.connectionState,
                    error = result,
                    isSessionRecovery = isSessionRecovery,
                )
                _authState.value = _authState.value.copy(
                    connectionState = nextConn,
                    baseUrl = baseUrl,
                    statusMessage = nextMessage,
                )
                result
            }
            is GatewayResult.Success -> {
                val data = result.data
                val resolvedDeviceId = data.deviceId?.takeIf { it.isNotBlank() } ?: fallbackDeviceId
                val hasRefreshToken = !data.refreshToken.isNullOrBlank()
                val isV2 = data.apiVersion.startsWith("2.") || hasRefreshToken

                // Retain manually entered static pairingToken in hardware AndroidKeyStore so
                // repairSession() can silently re-pair via POST /pair after an AstrBot restart
                // clears in-memory sessions or when switching back to a pure upstream V2 7.x gateway.
                // Ephemeral QR redemptions pass v1FallbackPairingToken = null so they NEVER store a master token.
                val persistedPairingToken = v1FallbackPairingToken?.trim()?.takeIf { it.isNotEmpty() }
                val tokensToStore = VaultTokens(
                    sessionToken = data.sessionToken,
                    refreshToken = data.refreshToken,
                    pairingToken = persistedPairingToken,
                    deviceId = resolvedDeviceId,
                    sessionExpiresAt = data.sessionExpiresAt,
                    refreshExpiresAt = data.refreshExpiresAt ?: 0.0,
                )
                tokenVault.saveTokens(tokensToStore)
                cachedSessionToken = data.sessionToken.takeIf { it.isNotBlank() }
                cachedGatewayBaseUrl = baseUrl

                privacySettingsStore.update { current ->
                    val mergedFallbacks = if (fallbackUrls != null) {
                        fallbackUrls
                            .map { PrivateNetworkPolicy.normalizeBaseUrl(it) }
                            .filter { it.isNotBlank() && !it.equals(baseUrl, ignoreCase = true) }
                            .distinct()
                    } else {
                        current.gatewayFallbackUrls
                            .filterNot { it.equals(baseUrl, ignoreCase = true) }
                    }
                    current.copy(
                        gatewayBaseUrl = baseUrl,
                        gatewayFallbackUrls = mergedFallbacks,
                        deviceName = current.deviceName.ifBlank { deviceName },
                        customRoleAlias = current.customRoleAlias.ifBlank { data.roleName.orEmpty() },
                    )
                }

                _authState.value = AuthState(
                    connectionState = if (isV2) ConnectionState.CONNECTED_V2 else ConnectionState.CONNECTED_V1,
                    baseUrl = baseUrl,
                    userId = data.userId,
                    deviceId = resolvedDeviceId,
                    apiVersion = if (isV2) data.apiVersion.ifBlank { "2.0" } else "1.0",
                    statusMessage = if (isV2) "已连接陪伴小屋（实时模式）" else "已连接陪伴小屋（兼容模式）",
                )

                // Fire-and-forget post-pair room/tunnel warmup (`POST /room/prepare`)
                if (data.sessionToken.isNotBlank()) {
                    scope.launch {
                        runCatching { apiClient.prepareRooms(baseUrl, data.sessionToken) }
                    }
                }
                result
            }
        }
    }

    private suspend fun resolveDeviceName(): String {
        val custom = privacySettingsStore.currentSettings().deviceName.trim()
        if (custom.isNotBlank()) return custom
        val brand = runCatching { Build.MANUFACTURER.orEmpty() }.getOrDefault("")
        val model = runCatching { Build.MODEL.orEmpty() }.getOrDefault("Android")
        return listOf(brand, model).filter { it.isNotBlank() }.distinct().joinToString(" ").take(48)
            .ifBlank { "Android 设备" }
    }
}
