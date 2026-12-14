package com.companion.space.feature

import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.feature.pairing.PairingTab
import com.companion.space.feature.pairing.PairingViewModel
import com.companion.space.feature.pairing.QrImageDecoder
import com.companion.space.feature.pairing.QrScanClassification
import com.companion.space.feature.pairing.QrScanDebounceGate
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class PairingAndQrDecoderTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        PrivateNetworkPolicy.clearTrustedCleartextHosts()
    }

    @After
    fun tearDown() {
        PrivateNetworkPolicy.clearTrustedCleartextHosts()
        Dispatchers.resetMain()
    }

    @Test
    fun qrImageDecoder_decodesStandardAndDarkModeInvertedGalleryQrPixels() {
        val payload = "companion://pair?url=http%3A%2F%2F100.64.12.8%3A6322&code=eph_abc123&v=2"
        val size = 280
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size)

        // 1. Standard dark-on-light QR screenshot
        val lightPixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                lightPixels[y * size + x] = if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        }
        assertEquals(payload, QrImageDecoder.decodeFromPixels(lightPixels, size, size))

        // 2. Inverted dark-mode light-on-dark QR screenshot
        val darkPixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                darkPixels[y * size + x] = if (matrix[x, y]) 0xFFFFFFFF.toInt() else 0xFF101815.toInt()
            }
        }
        assertEquals(payload, QrImageDecoder.decodeFromPixels(darkPixels, size, size))

        // 3. Plain photo with no QR code returns null cleanly
        val blankPixels = IntArray(120 * 120) { 0xFFEAF2EC.toInt() }
        assertNull(QrImageDecoder.decodeFromPixels(blankPixels, 120, 120))
    }

    @Test
    fun classifyScanPayload_distinguishesEmptyInvalidAndMultiEndpointValidQr() {
        assertEquals(
            QrScanClassification.EmptyImage,
            QrImageDecoder.classifyScanPayload("   ", ::parseCompanionUri),
        )

        val invalid = QrImageDecoder.classifyScanPayload("https://example.com/not-companion", ::parseCompanionUri)
        assertTrue(invalid is QrScanClassification.UnsupportedQr)
        val unsupported = invalid as QrScanClassification.UnsupportedQr
        assertEquals(QrImageDecoder.MSG_NOT_COMPANION_QR, unsupported.userMessage)
        assertFalse("User-facing error should not leak raw URI scheme jargon", unsupported.userMessage.contains("companion://pair"))

        val multiUrlPayload =
            "companion://pair?url=http%3A%2F%2F100.64.1.2%3A6322&code=code999&v=2&urls=http%3A%2F%2F100.64.1.2%3A6322,http%3A%2F%2F192.168.1.10%3A6322"
        val valid = QrImageDecoder.classifyScanPayload(multiUrlPayload, ::parseCompanionUri)
        assertTrue(valid is QrScanClassification.ValidPairingQr)
        val parsed = (valid as QrScanClassification.ValidPairingQr).parsed
        assertEquals("http://100.64.1.2:6322", parsed.baseUrl)
        assertEquals("code999", parsed.ephemeralCode)
        assertEquals(listOf("http://192.168.1.10:6322"), parsed.fallbackUrls)
    }

    @Test
    fun qrScanDebounceGate_preventsInfiniteErrorAndVibrationSpamAcross30FpsFrames() {
        val gate = QrScanDebounceGate(
            identicalPayloadCooldownMs = 4_000L,
            pointAwayResetMs = 1_500L,
        )
        var vibrations = 0

        fun simulateFrame(raw: String?, isBusy: Boolean = false, hasActiveError: Boolean = false, nowMs: Long): Boolean {
            val accepted = gate.shouldAcceptFrame(raw, isBusy = isBusy, hasActiveError = hasActiveError, nowMs = nowMs)
            if (accepted) vibrations++
            return accepted
        }

        // 1. Frames ignored while pairing is in flight (isBusy = true)
        assertFalse(simulateFrame("bad_qr_1", isBusy = true, nowMs = 100L))
        assertEquals(0, vibrations)

        // 2. First detection of invalid QR accepted ONCE -> single vibration
        assertTrue(simulateFrame("bad_qr_1", nowMs = 1_000L))
        assertEquals(1, vibrations)

        // 3. Error surfaces -> gate pauses re-scanning the SAME QR payload
        gate.pauseForError(nowMs = 1_050L)
        assertTrue(gate.scannerPausedForError)

        // Simulate 300 continuous frames (~10 seconds at 30fps) pointed at the SAME bad QR:
        // ZERO additional acceptances, ZERO additional vibrations even well past 4000ms!
        for (i in 1..300) {
            val frameTime = 1_050L + i * 33L
            assertFalse(
                "Frame $i at ${frameTime}ms must be suppressed while pointed at same failing QR",
                simulateFrame("bad_qr_1", hasActiveError = true, nowMs = frameTime),
            )
        }
        assertEquals("Vibration MUST fire at most once for repeated frames of same bad QR", 1, vibrations)

        // 4. Pointing away briefly (< 1500ms) does NOT lift pause
        assertFalse(simulateFrame(null, hasActiveError = true, nowMs = 11_500L))
        assertTrue(gate.scannerPausedForError)
        assertFalse(simulateFrame("bad_qr_1", hasActiveError = true, nowMs = 11_600L))
        assertEquals(1, vibrations)

        // 5. Scanning a DIFFERENT QR payload immediately lifts pause and triggers 1 crisp vibration
        assertTrue(simulateFrame("good_qr_2", hasActiveError = true, nowMs = 11_700L))
        assertFalse(gate.scannerPausedForError)
        assertEquals(2, vibrations)

        // 6. Identical payload cooldown enforces minimum 4000ms even without error pause
        assertFalse(simulateFrame("good_qr_2", nowMs = 15_699L))
        assertEquals(2, vibrations)
        assertTrue(simulateFrame("good_qr_2", nowMs = 15_700L))
        assertEquals(3, vibrations)

        // 7. Error pause lifted by pointing away >= 1500ms AND waiting >= 4000ms cooldown
        gate.pauseForError(nowMs = 15_750L)
        assertTrue(gate.scannerPausedForError)
        assertFalse(simulateFrame(null, hasActiveError = true, nowMs = 17_250L)) // 1500ms away -> unpaused!
        assertFalse(gate.scannerPausedForError)
        // Still within 4000ms cooldown of 15_750L
        assertFalse(simulateFrame("good_qr_2", hasActiveError = true, nowMs = 19_000L))
        // Once >= 4000ms passed after unpausing, identical payload can be retried once
        assertTrue(simulateFrame("good_qr_2", hasActiveError = true, nowMs = 19_800L))
        assertEquals(4, vibrations)

        // 8. Dismissing error (`X`) lifts pause; explicit Retry (`重试`) lifts pause AND cooldown immediately
        gate.pauseForError(nowMs = 20_000L)
        gate.onErrorDismissed()
        assertFalse(gate.scannerPausedForError)
        assertFalse(simulateFrame("good_qr_2", nowMs = 21_000L)) // 4000ms cooldown still active
        gate.onRetryRequested()
        assertTrue(simulateFrame("good_qr_2", nowMs = 21_050L)) // Retry allows immediate scan
        assertEquals(5, vibrations)
    }

    @Test
    fun pairingViewModel_suppressesRepeatedFailingCameraQrAndSupportsPublicHttpOptIn() = runTest(testDispatcher) {
        var fakeNow = 10_000L
        val authRepo = FakePairingAuthRepository()
        val companionRepo = FakePairingCompanionRepository()
        val haptics = RecordingPairingHaptics()

        val vm = PairingViewModel(
            authRepository = authRepo,
            companionRepository = companionRepo,
            hapticEngine = haptics,
            clockMs = { fakeNow },
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        // 1. Failing QR scanned across 30 consecutive frames -> only 1 backend attempt, 0 error haptic spam!
        authRepo.nextQrError = GatewayResult.Error("配对二维码已过期")
        val expiredQr = "companion://pair?url=http%3A%2F%2F192.168.1.20%3A6322&code=expired_1&v=2"
        repeat(30) { idx ->
            fakeNow = 10_000L + idx * 33L
            vm.handleQrPayload(expiredQr, fromGallery = false)
        }
        assertEquals("Failing camera QR must only hit backend ONCE without infinite retry loop", 1, authRepo.qrPairCallCount)
        assertEquals("配对二维码已过期", vm.uiState.value.errorMessage)
        assertTrue("Camera error must NOT spam GENTLE_ALERT vibrations", haptics.events.isEmpty())

        // 2. Manual pairing with untrusted self-hosted public HTTP IP exposes opt-in button & retries cleanly
        authRepo.nextManualError = GatewayResult.Error(
            message = "安全提示：公网地址 203.0.113.10 默认建议使用 HTTPS/WSS 加密连接",
            errorCode = AuthRepository.ERROR_CODE_UNTRUSTED_CLEARTEXT_HOST,
            blockedHost = "203.0.113.10",
        )
        vm.selectTab(PairingTab.MANUAL)
        vm.updateGatewayUrl("http://203.0.113.10:6322")
        vm.updatePairingToken("pair_secret_123")
        vm.pairManually()

        assertFalse(vm.uiState.value.isPairedSuccess)
        assertEquals("203.0.113.10", vm.uiState.value.untrustedCleartextHost)

        // User taps "这是我信任的自建服务，仍用 HTTP 连接"
        authRepo.nextManualError = null
        vm.trustCleartextHostAndRetry()

        assertTrue("Expected 203.0.113.10 to be registered as trusted", authRepo.trustedHosts.contains("203.0.113.10"))
        assertTrue("Expected pairing to succeed immediately on opt-in retry", vm.uiState.value.isPairedSuccess)
        assertNull(vm.uiState.value.untrustedCleartextHost)
        assertNull(vm.uiState.value.errorMessage)

        job.cancel()
    }

    @Test
    fun pairingViewModel_handlesInvalidQrGalleryFailureLanFillAndValidPair() = runTest(testDispatcher) {
        val authRepo = FakePairingAuthRepository()
        val companionRepo = FakePairingCompanionRepository()
        val haptics = RecordingPairingHaptics()

        val vm = PairingViewModel(
            authRepository = authRepo,
            companionRepository = companionRepo,
            hapticEngine = haptics,
        )
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        // 1. Gallery decode failure surfaces friendly error & alert haptic
        vm.reportGalleryDecodeFailure()
        assertEquals(QrImageDecoder.MSG_NO_QR_IN_IMAGE, vm.uiState.value.errorMessage)
        assertTrue(haptics.events.contains(HapticEmotion.GENTLE_ALERT))

        // 2. Non-companion QR shows friendly message without silently ignoring it
        vm.handleQrPayload("https://wechat.example/qr/123", fromGallery = false)
        assertEquals(QrImageDecoder.MSG_NOT_COMPANION_QR, vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isPairedSuccess)

        // 3. Discovered LAN gateway fills URL and switches to Manual tab cleanly
        val gw = DiscoveredGateway("陪伴小屋主机", "192.168.1.20", 6322)
        vm.fillFromDiscoveredGateway(gw)
        assertEquals(PairingTab.MANUAL, vm.uiState.value.selectedTab)
        assertEquals("http://192.168.1.20:6322", vm.uiState.value.gatewayUrl)

        val ipv6 = DiscoveredGateway("IPv6", "fd00::c0de", 6322)
        assertEquals("http://[fd00::c0de]:6322", ipv6.baseUrl)
        val external = "companion://pair?url=http%3A%2F%2F192.168.1.20%3A6322&code=ok_code&v=2"
        vm.handleQrPayload(external, fromGallery = true, external = true)
        assertFalse(vm.uiState.value.isPairedSuccess)
        assertTrue(vm.uiState.value.confirmationTarget.orEmpty().contains("192.168.1.20"))
        assertFalse(vm.uiState.value.confirmationTarget.orEmpty().contains("ok_code"))
        vm.rejectPairing()
        assertEquals(0, companionRepo.refreshCount)

        // 4. Valid pairing QR redeems and completes pairing
        vm.handleQrPayload("companion://pair?url=http%3A%2F%2F192.168.1.20%3A6322&code=ok_code&v=2", fromGallery = true)
        assertTrue(vm.uiState.value.isPairedSuccess)
        assertNull(vm.uiState.value.errorMessage)
        assertEquals(1, companionRepo.refreshCount)
        assertTrue(haptics.events.contains(HapticEmotion.CALL_CONNECT))

        job.cancel()
    }

    private fun parseCompanionUri(raw: String): ParsedQrPairingUri? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("companion", ignoreCase = true) || !uri.host.equals("pair", ignoreCase = true)) {
            return null
        }
        val params = (uri.rawQuery ?: return null).split('&')
            .mapNotNull { seg ->
                val idx = seg.indexOf('=')
                if (idx <= 0) null else {
                    URLDecoder.decode(seg.substring(0, idx), StandardCharsets.UTF_8.name()) to
                        URLDecoder.decode(seg.substring(idx + 1), StandardCharsets.UTF_8.name())
                }
            }
            .toMap()
        val url = params["url"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val code = params["code"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val primary = PrivateNetworkPolicy.normalizeBaseUrl(url)
        val fallbacks = params["urls"]
            ?.split(',')
            ?.map { PrivateNetworkPolicy.normalizeBaseUrl(it) }
            ?.filter { it.isNotBlank() && !it.equals(primary, ignoreCase = true) }
            ?.distinct()
            .orEmpty()
        return ParsedQrPairingUri(
            baseUrl = primary,
            ephemeralCode = code,
            protocolVersion = params["v"]?.toIntOrNull() ?: 2,
            roleNameHint = params["name"].orEmpty(),
            fallbackUrls = fallbacks,
        )
    }
}

private class RecordingPairingHaptics : HapticFeedbackEngine {
    val events = mutableListOf<HapticEmotion>()
    override fun perform(emotion: HapticEmotion) {
        events += emotion
    }
}

private class FakePairingAuthRepository : AuthRepository {
    var qrPairCallCount = 0
    var nextQrError: GatewayResult.Error? = null
    var nextManualError: GatewayResult.Error? = null
    val trustedHosts = mutableSetOf<String>()

    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState())
    override suspend fun getGatewayBaseUrl(): String = ""
    override suspend fun getActiveSessionToken(): String? = null
    override suspend fun trustCleartextHost(host: String) {
        trustedHosts += host
        PrivateNetworkPolicy.trustCleartextHost(host)
    }
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) =
        nextManualError ?: GatewayResult.Success(AuthSessionData(sessionToken = "tok"))
    override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> {
        qrPairCallCount++
        return nextQrError ?: GatewayResult.Success(AuthSessionData(sessionToken = "qr_tok"))
    }
    override suspend fun refreshOrRecoverSession() = GatewayResult.Error("none")
    override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
    override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("companion", ignoreCase = true) || !uri.host.equals("pair", ignoreCase = true)) {
            return null
        }
        val params = (uri.rawQuery ?: return null).split('&')
            .mapNotNull { seg ->
                val idx = seg.indexOf('=')
                if (idx <= 0) null else {
                    URLDecoder.decode(seg.substring(0, idx), StandardCharsets.UTF_8.name()) to
                        URLDecoder.decode(seg.substring(idx + 1), StandardCharsets.UTF_8.name())
                }
            }
            .toMap()
        val url = params["url"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val code = params["code"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return ParsedQrPairingUri(baseUrl = PrivateNetworkPolicy.normalizeBaseUrl(url), ephemeralCode = code)
    }
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = flowOf(emptyList())
}

private class FakePairingCompanionRepository : CompanionRepository {
    var refreshCount = 0
    override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence())
    override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
    override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
    override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
    override suspend fun refreshAll(): GatewayResult<CompanionPresence> {
        refreshCount++
        return GatewayResult.Success(presence.value)
    }
    override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() = Unit
    override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Error("off")
    override suspend fun sendSceneChat(message: String): GatewayResult<String> = GatewayResult.Error("off")
    override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Error("off")
    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}
