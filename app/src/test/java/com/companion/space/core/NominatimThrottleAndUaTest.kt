package com.companion.space.core

import com.companion.space.BuildConfig
import com.companion.space.core.location.NominatimRateLimiter
import com.companion.space.core.location.ThreeTierReverseGeocoder
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.network.AboutMetadata
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * PR-A5 compliance tests for Nominatim reverse geocoding:
 * 1. Dynamic User-Agent uses `CompanionSpace-Android/${BuildConfig.VERSION_NAME} (${AboutMetadata.GITHUB_REPO_URL})`.
 * 2. Process-global >=1100ms throttle keeps 10 consecutive cross-grid requests strictly >=1s apart.
 * 3. HTTP 429 and 403 apply exponential backoff (and honor numeric `Retry-After`) while falling back cleanly.
 */
class NominatimThrottleAndUaTest {

    private lateinit var server: MockWebServer
    private lateinit var okHttpClient: OkHttpClient
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        okHttpClient = OkHttpClient()
    }

    @After
    fun tearDown() {
        okHttpClient.dispatcher.cancelAll()
        okHttpClient.connectionPool.evictAll()
        okHttpClient.dispatcher.executorService.shutdownNow()
        runCatching { server.shutdown() }
    }

    @Test
    fun buildNominatimUserAgent_matchesDynamicVersionAndRepoUrlWithoutLegacyVersion() {
        val ua = ThreeTierReverseGeocoder.buildNominatimUserAgent()
        assertEquals(
            "CompanionSpace-Android/${BuildConfig.VERSION_NAME} (${AboutMetadata.GITHUB_REPO_URL})",
            ua,
        )
        assertTrue(ua.contains(BuildConfig.VERSION_NAME))
        assertTrue(ua.contains(AboutMetadata.GITHUB_REPO_URL))
        assertFalse("Legacy hardcoded 1.2.1 UA must be removed", ua.contains("1.2.1"))
    }

    @Test
    fun tenConsecutiveCrossGridNominatimCalls_enforceGlobalAtLeast1100MsSpacingAndDynamicUa() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sharedLimiter = NominatimRateLimiter(
            minIntervalMs = ThreeTierReverseGeocoder.NOMINATIM_MIN_INTERVAL_MS,
            clockMs = { testScheduler.currentTime },
            sleepFn = { ms -> delay(ms) },
        )
        val baseUrl = server.url("/").toString().trimEnd('/')
        val capturedUserAgents = CopyOnWriteArrayList<String>()
        val requestTimestampsMs = mutableListOf<Long>()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                capturedUserAgents += request.getHeader("User-Agent").orEmpty()
                return MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"address":{"city":"上海市","suburb":"徐汇区","road":"衡山路"}}""")
            }
        }

        // Two distinct geocoder instances sharing the global limiter must both obey the single-device gate.
        val geocoderA = ThreeTierReverseGeocoder(
            tier1GatewayLookup = { _, _, _, _ -> null },
            tier2AndroidLookup = { _, _ -> null },
            tier3NominatimLookup = { lat, lng ->
                val result = ThreeTierReverseGeocoder.fetchNominatimReverseGeocode(
                    okHttpClient = okHttpClient,
                    json = json,
                    lat = lat,
                    lng = lng,
                    rateLimiter = sharedLimiter,
                    baseUrl = baseUrl,
                )
                requestTimestampsMs += testScheduler.currentTime
                result
            },
            ioDispatcher = dispatcher,
        )
        val geocoderB = ThreeTierReverseGeocoder(
            tier1GatewayLookup = { _, _, _, _ -> null },
            tier2AndroidLookup = { _, _ -> null },
            tier3NominatimLookup = { lat, lng ->
                val result = ThreeTierReverseGeocoder.fetchNominatimReverseGeocode(
                    okHttpClient = okHttpClient,
                    json = json,
                    lat = lat,
                    lng = lng,
                    rateLimiter = sharedLimiter,
                    baseUrl = baseUrl,
                )
                requestTimestampsMs += testScheduler.currentTime
                result
            },
            ioDispatcher = dispatcher,
        )

        repeat(10) { idx ->
            val target = if (idx % 2 == 0) geocoderA else geocoderB
            val resolved = target.resolve(
                latitude = 31.200 + idx * 0.01,
                longitude = 121.400 + idx * 0.01,
                allowExternal = true,
            )
            assertEquals(3, resolved.tier)
            assertEquals("上海市 · 徐汇区衡山路", resolved.displayLabel)
        }

        assertEquals(10, server.requestCount)
        assertEquals(10, requestTimestampsMs.size)
        val expectedUa = ThreeTierReverseGeocoder.buildNominatimUserAgent()
        assertTrue("Every Nominatim request must send dynamic compliant UA", capturedUserAgents.all { it == expectedUa })

        for (i in 1 until requestTimestampsMs.size) {
            val gapMs = requestTimestampsMs[i] - requestTimestampsMs[i - 1]
            assertTrue(
                "Interval #$i between consecutive Nominatim requests must be >= 1100ms (>= 1s), was ${gapMs}ms",
                gapMs >= 1_100L,
            )
        }
    }

    @Test
    fun nominatim429And403_triggerExponentialBackoffHonorRetryAfterAndRecoverOn200() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val limiter = NominatimRateLimiter(
            minIntervalMs = 1_100L,
            initialBackoffMs = 5_000L,
            maxBackoffMs = 300_000L,
            clockMs = { testScheduler.currentTime },
            sleepFn = { ms -> delay(ms) },
        )
        val baseUrl = server.url("/").toString().trimEnd('/')

        val responses = ArrayDeque<MockResponse>().apply {
            add(MockResponse().setResponseCode(429))
            add(MockResponse().setResponseCode(403))
            add(MockResponse().setResponseCode(429).addHeader("Retry-After", "30"))
            add(MockResponse().setResponseCode(200).setBody("""{"address":{"city":"维也纳","suburb":"内城"}}"""))
            add(MockResponse().setResponseCode(429))
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                responses.removeFirstOrNull() ?: MockResponse().setResponseCode(500)
        }

        val geocoder = ThreeTierReverseGeocoder(
            tier1GatewayLookup = { _, _, _, _ -> null },
            tier2AndroidLookup = { _, _ -> null },
            tier3NominatimLookup = { lat, lng ->
                ThreeTierReverseGeocoder.fetchNominatimReverseGeocode(
                    okHttpClient = okHttpClient,
                    json = json,
                    lat = lat,
                    lng = lng,
                    rateLimiter = limiter,
                    baseUrl = baseUrl,
                )
            },
            ioDispatcher = dispatcher,
        )
        val cafe = SavedPlace(1L, "音乐厅咖啡馆", "custom", 48.2000, 16.3700, 200f)

        // 1. First call gets 429 -> 5s backoff, falls back gracefully to saved place
        val r1 = geocoder.resolve(48.2001, 16.3701, savedPlaces = listOf(cafe), allowExternal = true)
        assertEquals("在音乐厅咖啡馆附近", r1.displayLabel)
        assertEquals(1, server.requestCount)

        // During 5s cooldown -> ZERO network calls issued
        advanceTimeBy(4_000L)
        val blocked1 = geocoder.resolve(48.2100, 16.3800, allowExternal = true)
        assertEquals(0, blocked1.tier)
        assertEquals(1, server.requestCount)

        // 2. After 5s cooldown -> second call hits server, receives 403 -> exponential backoff doubles to 10s
        advanceTimeBy(1_500L)
        geocoder.resolve(48.2200, 16.3900, allowExternal = true)
        assertEquals(2, server.requestCount)

        // At +9s (still inside 10s backoff) -> ZERO network calls
        advanceTimeBy(9_000L)
        geocoder.resolve(48.2300, 16.4000, allowExternal = true)
        assertEquals(2, server.requestCount)

        // 3. After 10s cooldown -> third call receives 429 with Retry-After: 30 -> honors 30s (> 20s exp backoff)
        advanceTimeBy(1_500L)
        geocoder.resolve(48.2400, 16.4100, allowExternal = true)
        assertEquals(3, server.requestCount)

        // At +25s (past 20s exp backoff, still inside 30s Retry-After) -> ZERO network calls
        advanceTimeBy(25_000L)
        geocoder.resolve(48.2500, 16.4200, allowExternal = true)
        assertEquals(3, server.requestCount)

        // 4. After 30s expires -> receives 200 OK and resets exponential backoff counter
        advanceTimeBy(5_500L)
        val recovered = geocoder.resolve(48.2600, 16.4300, allowExternal = true)
        assertEquals(3, recovered.tier)
        assertEquals("维也纳 · 内城", recovered.displayLabel)
        assertEquals(4, server.requestCount)

        // 5. Next 429 after recovery starts back at 5s initial backoff (not 40s!)
        advanceTimeBy(1_200L)
        geocoder.resolve(48.2700, 16.4400, allowExternal = true)
        assertEquals(5, server.requestCount)
        advanceTimeBy(5_100L)
        geocoder.resolve(48.2800, 16.4500, allowExternal = true)
        assertEquals(6, server.requestCount)
    }

    @Test
    fun nominatimRateLimiter_releasesMutexDuringSleepSoConcurrent429AbortsWaitingCaller() = runTest {
        val limiter = NominatimRateLimiter(
            minIntervalMs = 1_100L,
            initialBackoffMs = 5_000L,
            maxBackoffMs = 300_000L,
            clockMs = { testScheduler.currentTime },
            sleepFn = { ms -> delay(ms) },
        )

        // Coroutine A acquires immediate permit at t = 0
        assertTrue(limiter.acquirePermit())

        // Coroutine B starts at t = 100 and waits outside Mutex until t = 1100
        advanceTimeBy(100L)
        val waitingB = async { limiter.acquirePermit() }
        runCurrent()
        assertFalse("B should still be sleeping for the 1100ms spacing window", waitingB.isCompleted)

        // At t = 300 while B is sleeping, Coroutine A receives HTTP 429 and records backoff WITHOUT blocking!
        advanceTimeBy(200L)
        val recordJob = async { limiter.recordRateLimitedOrForbidden(retryAfterSeconds = 10) }
        runCurrent()
        assertTrue("recordRateLimitedOrForbidden must NOT block behind sleeping caller B", recordJob.isCompleted)
        assertEquals(10_000L, recordJob.await())

        // When B wakes at t = 1100, it sees active backoff and aborts cleanly (returns false!)
        advanceTimeBy(900L)
        assertFalse("Waiting caller B must abort instead of sending an out-of-policy request during 429 backoff", waitingB.await())
    }
}
