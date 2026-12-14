package com.companion.space.core

import com.companion.space.core.sync.DiaryDelivery
import com.companion.space.core.sync.TravelReplay
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.MomentUploadRequest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.PendingTravelEventDao
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.LanMdnsDiscovery
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.ConnectionState
import io.mockk.every
import kotlinx.coroutines.flow.MutableStateFlow
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.security.InMemoryVaultStorage
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultCryptoBackend
import com.companion.space.core.security.VaultKeyMissingException
import com.companion.space.core.security.VaultReadResult
import com.companion.space.core.security.VaultTokens
import com.companion.space.core.sync.OfflineOutboxDrainer
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import com.companion.space.data.repository.impl.AuthRepositoryImpl
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException

class P2AuthSocketOutboxResilienceTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @After
    fun tearDown() {
        PrivateNetworkPolicy.clearTrustedCleartextHosts()
    }

    private class PlainPassCryptoBackend(
        var decryptException: (() -> Exception)? = null,
    ) : VaultCryptoBackend {
        var deleteCount = 0
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext
        override fun decrypt(ciphertext: ByteArray): ByteArray {
            decryptException?.let { throw it() }
            return ciphertext
        }

        override fun deleteKeyQuietly() {
            deleteCount++
        }
    }

    @Test
    fun authRepository_blocksColdStartUntilTrustedCleartextHostsLoaded_andDeduplicatesConcurrent401Refresh() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val refreshCalls = AtomicInteger(0)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.path.orEmpty().contains("/auth/refresh")) {
                        val n = refreshCalls.incrementAndGet()
                        Thread.sleep(80L)
                        return MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "application/json")
                            .setBody(
                                """{"ok":true,"data":{"session_token":"new_sess_$n","refresh_token":"new_refr_$n","device_id":"dev1","api_version":"2.0","session_expires_at":9999999999.0}}""",
                            )
                    }
                    return MockResponse().setResponseCode(404)
                }
            }

            val settingsStore = mockk<PrivacySettingsStore>(relaxed = true)
            coEvery { settingsStore.currentSettings() } coAnswers {
                // Simulate slow cold-start DataStore read so any unguarded caller would race!
                delay(60L)
                PrivacySettings(
                    gatewayBaseUrl = baseUrl,
                    trustedCleartextHosts = listOf("selfhosted.example.com"),
                )
            }

            val vault = ResilientTokenVault(
                cryptoBackend = PlainPassCryptoBackend(),
                storageBackend = InMemoryVaultStorage(),
                ioDispatcher = Dispatchers.IO,
                retryDelaysMs = listOf(1L),
            )
            vault.saveTokens(
                VaultTokens(
                    sessionToken = "stale_sess_0",
                    refreshToken = "refr_0",
                    deviceId = "dev1",
                    sessionExpiresAt = 9_999_999_999.0,
                ),
            )

            val apiClient = GatewayApiClient(OkHttpClient(), json)
            val repo = AuthRepositoryImpl(
                privacySettingsStore = settingsStore,
                tokenVault = vault,
                apiClient = apiClient,
                hostValidator = IoHostValidator(),
                lanMdnsDiscovery = mockk<LanMdnsDiscovery>(relaxed = true),
            )

            // 1. Cold-start getGatewayBaseUrl MUST wait until trustedCleartextHosts is populated!
            assertEquals(baseUrl, repo.getGatewayBaseUrl())
            assertTrue(
                "Cold-start trustedCleartextHosts MUST be loaded before first gateway call!",
                PrivateNetworkPolicy.isUserTrustedCleartextHost("selfhosted.example.com"),
            )

            // 2. 5 concurrent 401 callers with the same failedSessionToken trigger ONLY ONE /auth/refresh!
            val results = (1..5).map {
                async(Dispatchers.IO) {
                    repo.refreshOrRecoverSession(failedSessionToken = "stale_sess_0")
                }
            }.awaitAll()

            assertEquals("Concurrent 401s with same failedSessionToken MUST rotate ONLY ONCE", 1, refreshCalls.get())
            results.forEach { res ->
                assertTrue(res is GatewayResult.Success)
                assertEquals("new_sess_1", (res as GatewayResult.Success).data.sessionToken)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun executeWithAutoAuthRetry_reReadsUpdatedBaseUrlAfterFailoverOn401() = runBlocking {
        var currentBase = "http://192.168.1.99:6322"
        val authRepo = mockk<AuthRepository>(relaxed = true)
        val owner = MutableStateFlow(AuthState(ConnectionState.CONNECTED_V2, pairingId = "a"))
        every { authRepo.authState } returns owner
        coEvery { authRepo.getGatewayBaseUrl() } answers { currentBase }
        coEvery { authRepo.getActiveSessionToken() } returns "old_tok"
        coEvery { authRepo.refreshOrRecoverSession("old_tok") } coAnswers {
            // Simulate failover switching gateway URL during session recovery
            currentBase = "http://100.64.10.2:6322"
            GatewayResult.Success(AuthSessionData(sessionToken = "fresh_tok", apiVersion = "2.0"))
        }

        val attemptedUrls = mutableListOf<String>()
        val result = authRepo.executeWithAutoAuthRetry { url, token ->
            attemptedUrls += "$url|$token"
            if (token == "old_tok") {
                GatewayResult.Error("expired", httpCode = 401)
            } else {
                GatewayResult.Success("ok_from_$url")
            }
        }
        assertTrue(result is GatewayResult.Success)
        assertEquals("ok_from_http://100.64.10.2:6322", (result as GatewayResult.Success).data)
        assertEquals(
            listOf("http://192.168.1.99:6322|old_tok", "http://100.64.10.2:6322|fresh_tok"),
            attemptedUrls,
        )
        var attempts = 0
        val stale = authRepo.executeWithAutoAuthRetry { _, _ ->
            attempts++
            owner.value = owner.value.copy(pairingId = "b")
            GatewayResult.Error("expired", httpCode = 401)
        }
        assertEquals(1, attempts)
        assertEquals("pairing_changed", (stale as GatewayResult.Error).errorCode)
    }

    @Test
    fun resilientTokenVault_treatsAeadBadTagAndMissingKeyAsPermanentlyInvalidated() = runBlocking {
        val crypto = PlainPassCryptoBackend()
        val storage = InMemoryVaultStorage()
        val vault = ResilientTokenVault(crypto, storage, Dispatchers.IO, retryDelaysMs = listOf(1L))
        vault.saveTokens(VaultTokens(sessionToken = "s1", refreshToken = "r1"))
        vault.clearMemoryCacheOnly()

        crypto.decryptException = { AEADBadTagException("GCM tag mismatch") }
        val badTagRes = vault.readTokens(useCache = false)
        assertTrue("AEADBadTagException must self-heal via PermanentlyInvalidated", badTagRes is VaultReadResult.PermanentlyInvalidated)
        assertEquals(1, crypto.deleteCount)

        // Missing keystore key also triggers PermanentlyInvalidated
        crypto.decryptException = null
        vault.saveTokens(VaultTokens(sessionToken = "s2", refreshToken = "r2"))
        vault.clearMemoryCacheOnly()
        crypto.decryptException = { VaultKeyMissingException("Key deleted") }
        val missingRes = vault.readTokens(useCache = false)
        assertTrue("VaultKeyMissingException must trigger PermanentlyInvalidated", missingRes is VaultReadResult.PermanentlyInvalidated)
        assertEquals(2, crypto.deleteCount)
    }

    @Test
    fun companionEventsSocket_ignoresRssiJitterAndPreservesBackoffWhileWakingOnRealNetworkChange() {
        val socket = CompanionEventsSocket(
            okHttpClient = OkHttpClient(),
            json = json,
            hostValidator = IoHostValidator(),
            randomSource = { 0.5 },
        )
        try {
            // Hold the token lookup so the race is strictly between timers and route callbacks.
            socket.start(baseUrl = "http://127.0.0.1:6322") { kotlinx.coroutines.awaitCancellation() }
            socket.scheduleReconnectForTest()
            assertTrue(socket.isWaitingForBackoff())
            val retryBefore = socket.currentRetryCount()
            assertTrue(retryBefore >= 1)

            // First capabilities report sets fingerprint (net-100, WIFI) -> wakes once
            assertTrue(socket.onCapabilitiesChangedForTest(networkId = "net-100", hasRoute = true, transportMask = 1))
            val wakesAfterFirst = socket.wakeCount()

            // Simulate server offline again -> backoff active
            socket.scheduleReconnectForTest()
            val retryDuringBackoff = socket.currentRetryCount()

            // Repeated Wi-Fi RSSI / link-speed callbacks on the SAME net-100 WIFI MUST NOT reset backoff!
            assertFalse(socket.onCapabilitiesChangedForTest(networkId = "net-100", hasRoute = true, transportMask = 1))
            assertFalse(socket.onCapabilitiesChangedForTest(networkId = "net-100", hasRoute = true, transportMask = 1))
            assertEquals(wakesAfterFirst, socket.wakeCount())
            assertEquals(retryDuringBackoff, socket.currentRetryCount())
            assertTrue(socket.isWaitingForBackoff())

            // Switching to 5G cellular (net-200, CELLULAR) IS a genuine route change -> wakes immediately!
            assertTrue(socket.onCapabilitiesChangedForTest(networkId = "net-200", hasRoute = true, transportMask = 2))
            assertEquals(wakesAfterFirst + 1, socket.wakeCount())
            assertEquals(0, socket.currentRetryCount())
            repeat(80) {
                val network = "synthetic-$it"
                socket.scheduleReconnectForTest()
                assertTrue(socket.onCapabilitiesChangedForTest(network, true, 2))
                socket.scheduleReconnectForTest()
                assertFalse(socket.onCapabilitiesChangedForTest(network, true, 2))
                assertTrue(socket.isWaitingForBackoff())
                assertEquals(1, socket.currentRetryCount())
            }
        } finally {
            socket.stop()
        }
    }

    @Test
    fun offlineOutboxDrainer_clearsPermanent4xxDiaryEntryInsteadOfInfiniteRetryLoop() = runBlocking {
        val authRepo = mockk<AuthRepository>(relaxed = true)
        val state = MutableStateFlow(AuthState(connectionState = ConnectionState.CONNECTED_V2, pairingId = "pair-a", gatewayId = "home-a", userId = "user-a", personaId = "role-a", momentReceipts = true))
        every { authRepo.authState } returns state
        coEvery { authRepo.getGatewayBaseUrl() } returns "http://127.0.0.1:6322"
        coEvery { authRepo.getActiveSessionToken() } returns "tok_ok"

        val apiClient = mockk<GatewayApiClient>(relaxed = true)
        coEvery { apiClient.uploadMoment(any(), any(), any()) } returns GatewayResult.Error("Payload Too Large", httpCode = 413)

        val travelDao = mockk<PendingTravelEventDao>(relaxed = true)
        coEvery { travelDao.pendingForPairing(any(), any()) } returns emptyList()

        val diaryEntity = DiaryEntryEntity(
            id = 42L,
            title = "Offline Photo",
            content = "too large",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            syncMomentId = "pending",
            syncedAtMs = 0L,
        )
        val diaryDao = mockk<DiaryEntryDao>(relaxed = true)
        val prefs = mockk<PrivacySettingsStore>()
        coEvery { prefs.currentSettings() } returns PrivacySettings(pairingId = "pair-a")
        val delivery = DiaryDelivery(authRepo, apiClient, diaryDao, mockk(relaxed = true), prefs, mockk(), json)
        val drainer = OfflineOutboxDrainer(authRepo, travelDao, diaryDao, delivery, TravelReplay(authRepo, apiClient, travelDao, prefs, json))
        var queued = diaryEntity
        coEvery { diaryDao.queueShare(any(), any(), any(), any(), any(), any()) } answers {
            queued = diaryEntity.copy(shareId = arg(4), sharePairing = arg(3), sharePayload = arg(5), delivery = "queued")
            1
        }
        coEvery { diaryDao.getById(42L) } answers { queued }
        coEvery { diaryDao.pendingIds("pair-a", 0L, 40) } returns listOf(42L)
        coEvery { diaryDao.setDelivery(42L, any(), "checking") } returns 1
        delivery.prepare(diaryEntity.toDomain(), MomentUploadRequest("text", capturedAt = 1.0, pairingId = "pair-a"))
        state.value = state.value.copy(pairingId = "pair-b")
        assertTrue(delivery.retry(42L) is GatewayResult.Error)
        coVerify(exactly = 0) { apiClient.uploadMoment(any(), any(), any()) }
        state.value = state.value.copy(pairingId = "pair-a")
        val report = drainer.drainAll(nowMs = 1_700_000_600_000L)
        assertEquals(0, report.transientFailures)
        assertEquals(1, report.droppedExpired)
        coVerify(exactly = 1) { diaryDao.finishShare(42L, queued.shareId, "paused", "", 0L) }
    }
}
