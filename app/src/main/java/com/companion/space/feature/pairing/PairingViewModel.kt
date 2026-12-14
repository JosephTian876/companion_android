package com.companion.space.feature.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class PairingTab(val label: String) {
    QR_SCAN("扫码连接"),
    MANUAL("手动连接"),
}

data class PairingUiState(
    val selectedTab: PairingTab = PairingTab.QR_SCAN,
    val gatewayUrl: String = "",
    val pairingToken: String = "",
    val userId: String = "",
    val discoveredGateways: List<DiscoveredGateway> = emptyList(),
    val isDiscoveringLan: Boolean = true,
    val lanDiscoveryTimedOut: Boolean = false,
    val isSubmitting: Boolean = false,
    val isPairedSuccess: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val untrustedCleartextHost: String? = null,
    val confirmationTarget: String? = null,
)

private data class PairingFormState(
    val selectedTab: PairingTab = PairingTab.QR_SCAN,
    val gatewayUrl: String = "",
    val pairingToken: String = "",
    val userId: String = "",
    val isDiscoveringLan: Boolean = true,
    val lanDiscoveryTimedOut: Boolean = false,
    val isSubmitting: Boolean = false,
    val isPairedSuccess: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val untrustedCleartextHost: String? = null,
    val confirmationTarget: String? = null,
)

private sealed interface PendingPairingRetry {
    data class Manual(val url: String, val token: String, val userId: String) : PendingPairingRetry
    data class Qr(val parsed: ParsedQrPairingUri, val raw: String) : PendingPairingRetry
}

@HiltViewModel
class PairingViewModel(
    private val authRepository: AuthRepository,
    private val companionRepository: CompanionRepository,
    private val hapticEngine: HapticFeedbackEngine,
    private val clockMs: () -> Long,
) : ViewModel() {

    @Inject
    constructor(
        authRepository: AuthRepository,
        companionRepository: CompanionRepository,
        hapticEngine: HapticFeedbackEngine,
    ) : this(
        authRepository = authRepository,
        companionRepository = companionRepository,
        hapticEngine = hapticEngine,
        clockMs = System::currentTimeMillis,
    )

    private val form = MutableStateFlow(PairingFormState())
    private val discoveryRefreshTick = MutableStateFlow(0)
    private val qrDebounceGate = QrScanDebounceGate()
    private var pendingRetryAction: PendingPairingRetry? = null
    private var pendingConfirmation: PendingPairingRetry? = null
    private var discoveryTimeoutJob: Job? = null

    private val lanGateways = discoveryRefreshTick.flatMapLatest {
        kotlinx.coroutines.flow.channelFlow {
            send(emptyList<DiscoveredGateway>())
            kotlinx.coroutines.withTimeoutOrNull(6_000L) {
                authRepository.discoverLanGateways().catch { emit(emptyList()) }.collect { send(it) }
            }
        }
    }

    val uiState: StateFlow<PairingUiState> = combine(
        form,
        lanGateways,
    ) { state, discovered ->
        PairingUiState(
            selectedTab = state.selectedTab,
            gatewayUrl = state.gatewayUrl,
            pairingToken = state.pairingToken,
            userId = state.userId,
            discoveredGateways = discovered,
            isDiscoveringLan = if (discovered.isNotEmpty()) false else state.isDiscoveringLan,
            lanDiscoveryTimedOut = if (discovered.isNotEmpty()) false else state.lanDiscoveryTimedOut,
            isSubmitting = state.isSubmitting,
            isPairedSuccess = state.isPairedSuccess,
            errorMessage = state.errorMessage,
            infoMessage = state.infoMessage,
            untrustedCleartextHost = state.untrustedCleartextHost,
            confirmationTarget = state.confirmationTarget,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PairingUiState(),
    )

    init {
        viewModelScope.launch {
            val savedUrl = authRepository.getGatewayBaseUrl()
            if (savedUrl.isNotBlank()) {
                form.update { if (it.gatewayUrl.isBlank()) it.copy(gatewayUrl = savedUrl) else it }
            }
        }
        startDiscoveryTimeoutWindow()
    }

    fun refreshLanDiscovery() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        form.update { it.copy(isDiscoveringLan = true, lanDiscoveryTimedOut = false) }
        discoveryRefreshTick.update { it + 1 }
        startDiscoveryTimeoutWindow()
    }

    private fun startDiscoveryTimeoutWindow() {
        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = viewModelScope.launch {
            delay(6_000L)
            form.update { it.copy(isDiscoveringLan = false, lanDiscoveryTimedOut = true) }
        }
    }

    fun selectTab(tab: PairingTab) {
        if (form.value.isSubmitting) return
        rejectPairing()
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        pendingRetryAction = null
        form.update {
            it.copy(
                selectedTab = tab,
                errorMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun updateGatewayUrl(value: String) {
        if (form.value.isSubmitting) return
        pendingRetryAction = null
        rejectPairing()
        form.update {
            it.copy(
                gatewayUrl = value,
                errorMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun updatePairingToken(value: String) {
        if (form.value.isSubmitting) return
        pendingRetryAction = null
        rejectPairing()
        form.update {
            it.copy(
                pairingToken = value,
                errorMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun updateUserId(value: String) {
        if (form.value.isSubmitting) return
        pendingRetryAction = null
        rejectPairing()
        form.update {
            it.copy(
                userId = value,
                errorMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun clearMessages() {
        pendingRetryAction = null
        qrDebounceGate.onRetryRequested()
        form.update {
            it.copy(
                errorMessage = null,
                infoMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun dismissError() {
        pendingRetryAction = null
        qrDebounceGate.onErrorDismissed()
        form.update {
            it.copy(
                errorMessage = null,
                infoMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun retryQrScan() {
        pendingRetryAction = null
        qrDebounceGate.onRetryRequested()
        form.update {
            it.copy(
                errorMessage = null,
                infoMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun reportGalleryDecodeFailure(message: String = QrImageDecoder.MSG_NO_QR_IN_IMAGE) {
        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
        form.update {
            it.copy(
                errorMessage = message,
                infoMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun fillFromDiscoveredGateway(gateway: DiscoveredGateway) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        pendingRetryAction = null
        form.update {
            it.copy(
                selectedTab = PairingTab.MANUAL,
                gatewayUrl = gateway.baseUrl,
                infoMessage = "已填入同一 Wi-Fi 发现的服务：${gateway.serviceName}",
                errorMessage = null,
                untrustedCleartextHost = null,
            )
        }
    }

    fun handleQrPayload(
        raw: String, fromGallery: Boolean = false, external: Boolean = false, frameAccepted: Boolean = false,
    ) {
        val trimmed = raw.trim()
        val now = clockMs()
        if (trimmed.isBlank() || form.value.isSubmitting || form.value.isPairedSuccess || pendingConfirmation != null) return

        if (!fromGallery && !frameAccepted) {
            val accepted = qrDebounceGate.shouldAcceptFrame(
                decodedRaw = trimmed,
                isBusy = form.value.isSubmitting || form.value.isPairedSuccess,
                hasActiveError = !form.value.errorMessage.isNullOrBlank(),
                nowMs = now,
            )
            if (!accepted) return
        }

        when (val outcome = QrImageDecoder.classifyScanPayload(trimmed, authRepository::parseQrPairingUri)) {
            QrScanClassification.EmptyImage -> {
                reportGalleryDecodeFailure()
                return
            }

            is QrScanClassification.UnsupportedQr -> {
                if (!fromGallery) {
                    qrDebounceGate.pauseForError(now, trimmed)
                }
                pendingRetryAction = null
                form.update {
                    it.copy(
                        errorMessage = outcome.userMessage,
                        infoMessage = null,
                        untrustedCleartextHost = null,
                    )
                }
                return
            }

            is QrScanClassification.ValidPairingQr -> {
                if (external || authRepository.authState.value.hasSession) {
                    requestConfirmation(PendingPairingRetry.Qr(outcome.parsed, trimmed), outcome.parsed.baseUrl, external)
                    return
                }
                executeQrPairing(
                    parsed = outcome.parsed,
                    rawPayload = trimmed,
                    fromGallery = fromGallery,
                )
            }
        }
    }

    fun pairManually() {
        val current = form.value
        if (current.isSubmitting) return
        val url = current.gatewayUrl.trim()
        val token = current.pairingToken.trim()
        if (url.isBlank() || token.isBlank()) {
            form.update {
                it.copy(
                    errorMessage = "请填写电脑端连接地址与配对令牌",
                    untrustedCleartextHost = null,
                )
            }
            return
        }
        val action = PendingPairingRetry.Manual(url, token, current.userId.trim())
        if (authRepository.authState.value.hasSession) requestConfirmation(action, url, false)
        else executeManualPairing(action.url, action.token, action.userId)
    }

    private fun requestConfirmation(action: PendingPairingRetry, address: String, external: Boolean) {
        val target = runCatching {
            val uri = java.net.URI(address)
            val host = requireNotNull(uri.host)
            require(uri.userInfo == null && uri.scheme in setOf("http", "https"))
            uri.scheme + "://" + host + if (uri.port > 0) ":" + uri.port else ""
        }.getOrNull() ?: return reportGalleryDecodeFailure("小屋地址无效，请核对后重试")
        pendingConfirmation = action
        val origin = if (external) "外部链接请求配对" else "更换当前小屋"
        form.update { it.copy(confirmationTarget = "$origin\n$target") }
    }

    fun rejectPairing() {
        pendingConfirmation = null
        form.update { it.copy(confirmationTarget = null) }
    }

    fun confirmPairing() {
        val action = pendingConfirmation ?: return
        rejectPairing()
        executeConfirmed(action)
    }

    private fun executeConfirmed(action: PendingPairingRetry) {
        when (action) {
            is PendingPairingRetry.Manual -> executeManualPairing(action.url, action.token, action.userId)
            is PendingPairingRetry.Qr -> executeQrPairing(action.parsed, action.raw, fromGallery = true)
        }
    }

    fun trustCleartextHostAndRetry() = confirmTrust(rememberHost = true)

    fun confirmTrust(rememberHost: Boolean) {
        val host = form.value.untrustedCleartextHost?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val retry = pendingRetryAction ?: return
        if (form.value.isSubmitting) return
        form.update { it.copy(isSubmitting = true) }
        viewModelScope.launch {
            val saved = runCatching {
                if (rememberHost) authRepository.trustCleartextHost(host)
                else authRepository.trustUntilDisconnect(host)
            }
            if (saved.isFailure || pendingRetryAction !== retry) {
                form.update { it.copy(isSubmitting = false, errorMessage = "未能保存本次选择，请重新确认地址") }
                return@launch
            }
            qrDebounceGate.onRetryRequested()
            form.update { it.copy(errorMessage = null, untrustedCleartextHost = null) }
            executeConfirmed(retry)
        }
    }

    private fun executeQrPairing(
        parsed: ParsedQrPairingUri,
        rawPayload: String,
        fromGallery: Boolean,
    ) {
        viewModelScope.launch {
            form.update {
                it.copy(
                    isSubmitting = true,
                    errorMessage = null,
                    untrustedCleartextHost = null,
                    infoMessage = "已识别配对二维码，正在连接…",
                )
            }
            when (val res = authRepository.pairWithQr(parsed)) {
                is GatewayResult.Success -> {
                    pendingRetryAction = null
                    hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                    val refreshed = companionRepository.refreshAll()
                    companionRepository.startRealtimePush()
                    form.update {
                        it.copy(
                            isSubmitting = false,
                            isPairedSuccess = true,
                            errorMessage = null,
                            untrustedCleartextHost = null,
                            infoMessage = if (refreshed is GatewayResult.Success) "配对成功，欢迎回家" else "已配对，近况暂未更新",
                        )
                    }
                }

                is GatewayResult.Error -> {
                    // Pause re-scanning this identical failing payload instead of clearing debounce!
                    if (!fromGallery) {
                        qrDebounceGate.pauseForError(clockMs(), rawPayload)
                    }
                    val blockedHost = res.blockedHost
                        ?.takeIf { res.errorCode == AuthRepository.ERROR_CODE_UNTRUSTED_CLEARTEXT_HOST }
                    pendingRetryAction = if (blockedHost != null) {
                        PendingPairingRetry.Qr(parsed = parsed, raw = rawPayload)
                    } else {
                        null
                    }
                    form.update {
                        it.copy(
                            isSubmitting = false,
                            infoMessage = null,
                            untrustedCleartextHost = blockedHost,
                            errorMessage = res.message.ifBlank {
                                "配对二维码已过期或连接失败，请在电脑端重新生成二维码后再试"
                            },
                        )
                    }
                }
            }
        }
    }

    private fun executeManualPairing(
        url: String,
        token: String,
        userId: String,
    ) {
        viewModelScope.launch {
            form.update {
                it.copy(
                    isSubmitting = true,
                    errorMessage = null,
                    untrustedCleartextHost = null,
                    infoMessage = "正在连接陪伴小屋…",
                )
            }
            when (val res = authRepository.pairWithToken(url, token, userId)) {
                is GatewayResult.Success -> {
                    pendingRetryAction = null
                    hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                    val refreshed = companionRepository.refreshAll()
                    companionRepository.startRealtimePush()
                    form.update {
                        it.copy(
                            isSubmitting = false,
                            isPairedSuccess = true,
                            errorMessage = null,
                            untrustedCleartextHost = null,
                            infoMessage = if (refreshed is GatewayResult.Success) "配对成功，欢迎回家" else "已配对，近况暂未更新",
                        )
                    }
                }

                is GatewayResult.Error -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    val blockedHost = res.blockedHost
                        ?.takeIf { res.errorCode == AuthRepository.ERROR_CODE_UNTRUSTED_CLEARTEXT_HOST }
                    pendingRetryAction = if (blockedHost != null) {
                        PendingPairingRetry.Manual(url = url, token = token, userId = userId)
                    } else {
                        null
                    }
                    form.update {
                        it.copy(
                            isSubmitting = false,
                            infoMessage = null,
                            untrustedCleartextHost = blockedHost,
                            errorMessage = res.message.ifBlank { "连接失败，请检查地址与配对令牌是否正确" },
                        )
                    }
                }
            }
        }
    }
}
