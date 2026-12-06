package com.companion.space.core

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.NetworkErrorFormatter
import com.companion.space.core.security.MalformedIpAddressException
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.UntrustedCleartextPublicHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PrivacyDefaultsAndPolicyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        PrivateNetworkPolicy.clearTrustedCleartextHosts()
    }

    @Test
    fun allPrivacyOptInFlagsStrictlyDefaultToFalse() = runTest {
        // 1. Direct model defaults
        val defaults = PrivacySettings()
        assertAllOptInsOff(defaults)

        // 2. Fresh Preferences DataStore defaults
        val dataStoreScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempFolder.root, "fresh_privacy.preferences_pb") },
        )
        val store = PrivacySettingsStore(dataStore)
        val loaded = store.currentSettings()
        assertAllOptInsOff(loaded)
    }

    private fun assertAllOptInsOff(settings: PrivacySettings) {
        assertFalse("healthConnectEnabled MUST default to false", settings.healthConnectEnabled)
        assertFalse("healthStepsEnabled MUST default to false", settings.healthStepsEnabled)
        assertFalse("healthSleepEnabled MUST default to false", settings.healthSleepEnabled)
        assertFalse("healthHeartRateEnabled MUST default to false", settings.healthHeartRateEnabled)
        assertFalse("healthBloodPressureEnabled MUST default to false", settings.healthBloodPressureEnabled)
        assertFalse("healthExerciseEnabled MUST default to false", settings.healthExerciseEnabled)
        assertFalse("nowPlayingEnabled MUST default to false", settings.nowPlayingEnabled)
        assertFalse("gentleRoutineEnabled MUST default to false", settings.gentleRoutineEnabled)
        assertFalse("lifeSignalsEnabled MUST default to false", settings.lifeSignalsEnabled)
        assertTrue("lifeSignalEnabledCategories MUST default to empty", settings.lifeSignalEnabledCategories.isEmpty())
        assertTrue("lifeSignalCustomPackages MUST default to empty", settings.lifeSignalCustomPackages.isEmpty())
        assertFalse("lifeSignalPersistTransient MUST default to false", settings.lifeSignalPersistTransient)
        assertFalse("systemContextSignalsEnabled MUST default to false", settings.systemContextSignalsEnabled)
        assertEquals(
            com.companion.space.core.model.LifeSignalDetailLevel.BALANCED,
            settings.lifeSignalDetailLevel,
        )
        assertEquals(
            com.companion.space.core.model.ProactiveTravelMode.MINIMAL_QUIET,
            settings.proactiveTravelMode,
        )
        assertFalse("locationSharingEnabled MUST default to false", settings.locationSharingEnabled)
        assertFalse("foregroundActivityEnabled MUST default to false", settings.foregroundActivityEnabled)
        assertTrue("activityPrivacyMode should default to true", settings.activityPrivacyMode)
        assertTrue("trustedCleartextHosts should default to empty", settings.trustedCleartextHosts.isEmpty())
    }

    @Test
    fun privateNetworkPolicyAllowsRfc1918TailscaleCgnatLoopbackIpv6PrivateAndPrivateHostnames() {
        val allowedHttpUrls = listOf(
            "http://127.0.0.1:6322/health",
            "http://localhost:6322/health",
            "http://[::1]:6322/health",
            "http://10.0.0.1:6322/health",
            "http://10.255.255.254:6322/health",
            "http://172.16.0.1:6322/health",
            "http://172.31.255.254:6322/health",
            "http://192.168.1.42:6322/health",
            "http://100.64.0.1:6322/health",
            "http://100.100.100.100:6322/health",
            "http://100.127.255.254:6322/health",
            "ws://100.64.12.34:6322/events",
            "http://my-desktop.tail1a2b.ts.net:6322/health",
            "ws://my-desktop.tail1a2b.ts.net:6322/events",
            "http://companion.local:6322/health",
            "http://server.lan:6322/health",
            "http://gateway.home:6322/health",
            "http://gateway.home.arpa:6322/health",
            "http://node.internal:6322/health",
            "http://home-pc:6322/health",
            "ws://my-nas:6322/events",
            "http://[fc00::1]:6322/health",
            "http://[fd7a:115c:a1e0::1]:6322/health",
            "http://[fe80::1]:6322/health",
            "https://example.com/health",
            "https://8.8.8.8/health",
        )
        allowedHttpUrls.forEach { url ->
            assertTrue("Expected allowed: $url", PrivateNetworkPolicy.isUrlAllowed(url))
        }
    }

    @Test
    fun privateNetworkPolicyBlocksPublicHostsAndBoundaryIpsOnCleartextHttp() {
        val blockedHttpUrls = listOf(
            "http://8.8.8.8:6322/health",
            "http://1.1.1.1/health",
            "http://100.63.255.255:6322/health",
            "http://100.128.0.1:6322/health",
            "http://172.15.255.255:6322/health",
            "http://172.32.0.1:6322/health",
            "http://192.169.1.1:6322/health",
            "http://example.com/health",
            "http://api.example.org:6322/status",
            "http://not-ts.net/health",
        )
        blockedHttpUrls.forEach { url ->
            assertFalse("Expected BLOCKED on HTTP: $url", PrivateNetworkPolicy.isUrlAllowed(url))
        }
    }

    @Test
    fun malformedIpv4TyposAreDiagnosedAsFormatErrorsNotPublicAddressErrors() = runTest {
        val validator = IoHostValidator(StandardTestDispatcher(testScheduler))
        val malformedUrls = listOf(
            "http://100.0.9.80.4:6322" to "100.0.9.80.4",
            "https://100.0.9.80.4:6322" to "100.0.9.80.4",
            "http://192.168.1:6322" to "192.168.1",
            "http://192.168.1.256:6322" to "192.168.1.256",
            "http://192.168..1:6322" to "192.168..1",
            "http://192.168.01.1:6322" to "192.168.01.1",
        )

        malformedUrls.forEach { (url, expectedHost) ->
            assertTrue("Expected malformed IPv4 literal: $expectedHost", PrivateNetworkPolicy.isMalformedIpv4Literal(expectedHost))
            assertFalse("Expected malformed URL rejected: $url", PrivateNetworkPolicy.isUrlAllowed(url))

            val res = validator.validateUrl(url)
            assertTrue("Expected validation failure for $url", res.isFailure)
            val err = res.exceptionOrNull()
            assertTrue("Expected MalformedIpAddressException for $url, got $err", err is MalformedIpAddressException)
            val msg = err?.message.orEmpty()
            assertEquals(
                "地址格式有误（$expectedHost 不是有效的 IP 地址），请检查是否多输或漏输了数字。",
                msg,
            )
            assertFalse("Malformed IP MUST NOT be mislabeled as 公网地址: $msg", msg.contains("公网地址"))

            val formatted = NetworkErrorFormatter.formatThrowable(err!!, url)
            assertEquals("地址格式有误", formatted.title)
            assertFalse(formatted.message.contains("公网地址"))
        }

        // Loopback warning stays crystal clear
        val qrLoopbackMsg = NetworkErrorFormatter.formatLoopbackQrWarning()
        assertTrue(qrLoopbackMsg.contains("二维码中的地址是电脑本机地址"))
        assertTrue(qrLoopbackMsg.contains("127.0.0.1"))
    }

    @Test
    fun explicitOptInTrustsSelfHostedPublicHttpHostWithoutOpeningOtherPublicHosts() = runTest {
        val validator = IoHostValidator(StandardTestDispatcher(testScheduler))
        val selfHostedUrl = "http://203.0.113.10:6322"
        val otherPublicUrl = "http://198.51.100.20:6322"

        // 1. Blocked by default with UntrustedCleartextPublicHostException
        val initial = validator.validateUrl(selfHostedUrl)
        assertTrue(initial.isFailure)
        val err = initial.exceptionOrNull()
        assertTrue(err is UntrustedCleartextPublicHostException)
        assertEquals("203.0.113.10", (err as UntrustedCleartextPublicHostException).host)
        assertFalse(PrivateNetworkPolicy.isUrlAllowed(selfHostedUrl))

        // 2. Malformed IPs can never be trusted
        assertEquals(null, PrivateNetworkPolicy.trustCleartextHost("100.0.9.80.4"))
        assertFalse(PrivateNetworkPolicy.isUrlAllowed("http://100.0.9.80.4:6322"))

        // 3. Explicit user opt-in unlocks ONLY the trusted self-hosted host
        assertEquals("203.0.113.10", PrivateNetworkPolicy.trustCleartextHost("203.0.113.10"))
        assertTrue(PrivateNetworkPolicy.isUrlAllowed(selfHostedUrl))
        assertTrue(PrivateNetworkPolicy.isUrlAllowed("ws://203.0.113.10:6322/events"))
        assertTrue(validator.validateUrl(selfHostedUrl).isSuccess)

        // Other public hosts remain strictly blocked
        assertFalse(PrivateNetworkPolicy.isUrlAllowed(otherPublicUrl))
        assertTrue(validator.validateUrl(otherPublicUrl).isFailure)

        // 4. Persisted in PrivacySettingsStore and preserved across UI resets
        val dataStoreScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempFolder.root, "trusted_hosts.preferences_pb") },
        )
        val store = PrivacySettingsStore(dataStore)
        store.update { it.copy(trustedCleartextHosts = listOf("203.0.113.10")) }
        assertEquals(listOf("203.0.113.10"), store.currentSettings().trustedCleartextHosts)
        store.resetUiPreferencesPreservingConnection()
        assertEquals(listOf("203.0.113.10"), store.currentSettings().trustedCleartextHosts)
    }

    @Test
    fun cleartextGuardInterceptorRejectsPublicHttpRequestBeforeNetworkCallAndAllowsTrustedHost() {
        val client = OkHttpClient.Builder()
            .addInterceptor(PrivateCleartextGuardInterceptor())
            .build()

        val blockedTargets = listOf(
            "http://example.com/health",
            "http://8.8.8.8:6322/health",
            "http://100.128.0.1:6322/health",
            "http://172.32.0.1:6322/health",
        )
        blockedTargets.forEach { target ->
            try {
                client.newCall(Request.Builder().url(target).build()).execute()
                fail("Expected IOException for cleartext public target: $target")
            } catch (_: IOException) {
                // Expected security block
            }
        }

        // Verify interceptor allows explicitly trusted host (tested against loopback MockWebServer via host trust)
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.start()
        try {
            val response = client.newCall(Request.Builder().url(server.url("/health")).build()).execute()
            assertEquals(200, response.code)
            response.close()
        } finally {
            server.shutdown()
        }
    }
}
