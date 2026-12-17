package com.companion.space.core

import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.health.HealthConnectRawRead
import com.companion.space.core.location.AdaptiveLocationEngine
import com.companion.space.core.location.DozeHeartbeatScheduler
import com.companion.space.core.location.LocationHudFormatter
import com.companion.space.core.location.LocationHudTokenKind
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.location.LocationShareService
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSnapshotWorkoutPayload
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.RoomJoinRequest
import com.companion.space.core.model.StepsSource
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.GatewayImageAuthInterceptor
import com.companion.space.core.network.GatewayImageTokenAuthenticator
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.data.repository.impl.HealthTelemetryRepositoryImpl
import com.companion.space.feature.map.CompanionAndroidBridge
import com.companion.space.ui.components.WebOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V100Beta7HardeningAndZeroGpsTest {

    private val testJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
    }

    @Test
    fun networkReconnectMonitor_referenceCountingKeepsCallbacksLiveWhenUiStops() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val monitor = NetworkReconnectMonitor(context)

        monitor.acquireMonitoring(NetworkReconnectMonitor.OWNER_TRAVEL_COORDINATOR)
        monitor.acquireMonitoring(NetworkReconnectMonitor.OWNER_LOCATION_SERVICE)
        monitor.acquireMonitoring(NetworkReconnectMonitor.OWNER_REALTIME_PUSH_UI)
        assertEquals(3, monitor.activeMonitorOwnerCount())
        assertTrue(monitor.isDefaultCallbackRegistered())
        assertTrue(monitor.isVpnCallbackRegistered())

        // Simulating MainActivity.onStop -> CompanionRepositoryImpl.stopRealtimePush()
        monitor.releaseMonitoring(NetworkReconnectMonitor.OWNER_REALTIME_PUSH_UI)
        assertEquals(2, monitor.activeMonitorOwnerCount())
        assertTrue(
            "Background VPN & network callbacks MUST remain registered when UI stops",
            monitor.isDefaultCallbackRegistered() && monitor.isVpnCallbackRegistered(),
        )

        monitor.releaseMonitoring(NetworkReconnectMonitor.OWNER_LOCATION_SERVICE)
        assertEquals(1, monitor.activeMonitorOwnerCount())
        assertTrue(monitor.isDefaultCallbackRegistered())

        monitor.releaseMonitoring(NetworkReconnectMonitor.OWNER_TRAVEL_COORDINATOR)
        assertEquals(0, monitor.activeMonitorOwnerCount())
        assertFalse(monitor.isDefaultCallbackRegistered())
        assertFalse(monitor.isVpnCallbackRegistered())
    }

    @Test
    fun adaptiveLocationEngine_zeroGpsWifiAnchorProviderSelectionAnd4TierHeartbeatGates() {
        val allProviders = setOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )

        // Indoor Home/Work Wi-Fi anchor MUST NEVER pick GPS_PROVIDER
        assertEquals(
            LocationManager.NETWORK_PROVIDER,
            AdaptiveLocationEngine.selectPreferredSingleFixProvider(
                enabledProviders = allProviders,
                isAnchoredAtHomeOrWorkWifi = true,
                allowHardwareGps = true,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        assertEquals(
            LocationManager.PASSIVE_PROVIDER,
            AdaptiveLocationEngine.selectPreferredSingleFixProvider(
                enabledProviders = setOf(LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER),
                isAnchoredAtHomeOrWorkWifi = true,
                allowHardwareGps = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        // Outdoor unanchored fix still prefers hardware GPS_PROVIDER
        assertEquals(
            LocationManager.GPS_PROVIDER,
            AdaptiveLocationEngine.selectPreferredSingleFixProvider(
                enabledProviders = allProviders,
                isAnchoredAtHomeOrWorkWifi = false,
                allowHardwareGps = true,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )

        // Tier (a) piggyback >= 8m real elapsedRealtime
        val nowMs = 10_000_000L
        assertFalse(
            LocationShareService.shouldPiggybackLocationHeartbeat(
                elapsedSinceLastAttemptMs = 7L * 60_000L,
                lastSuccessfulUploadAtMs = nowMs - 20L * 60_000L,
                nowWallMs = nowMs,
            ),
        )
        assertFalse(
            LocationShareService.shouldPiggybackLocationHeartbeat(
                elapsedSinceLastAttemptMs = 10L * 60_000L,
                lastSuccessfulUploadAtMs = nowMs - 5L * 60_000L,
                nowWallMs = nowMs,
            ),
        )
        assertTrue(
            LocationShareService.shouldPiggybackLocationHeartbeat(
                elapsedSinceLastAttemptMs = 8L * 60_000L,
                lastSuccessfulUploadAtMs = nowMs - 9L * 60_000L,
                nowWallMs = nowMs,
            ),
        )

        // Tier (b) ACTION_USER_PRESENT unlock pulse respects user toggle, 10m staleness & 2m cooldown
        assertFalse(
            DeviceContextSyncManager.shouldTriggerUnlockLocationHeartbeat(
                allowsBackgroundLocation = false,
                lastSuccessfulUploadAtMs = 0L,
                nowWallMs = nowMs,
                elapsedSinceLastAttemptMs = Long.MAX_VALUE,
            ),
        )
        assertFalse(
            DeviceContextSyncManager.shouldTriggerUnlockLocationHeartbeat(
                allowsBackgroundLocation = true,
                lastSuccessfulUploadAtMs = nowMs - 5L * 60_000L,
                nowWallMs = nowMs,
                elapsedSinceLastAttemptMs = 10L * 60_000L,
            ),
        )
        assertFalse(
            DeviceContextSyncManager.shouldTriggerUnlockLocationHeartbeat(
                allowsBackgroundLocation = true,
                lastSuccessfulUploadAtMs = nowMs - 15L * 60_000L,
                nowWallMs = nowMs,
                elapsedSinceLastAttemptMs = 60_000L,
            ),
        )
        assertTrue(
            DeviceContextSyncManager.shouldTriggerUnlockLocationHeartbeat(
                allowsBackgroundLocation = true,
                lastSuccessfulUploadAtMs = nowMs - 11L * 60_000L,
                nowWallMs = nowMs,
                elapsedSinceLastAttemptMs = 3L * 60_000L,
            ),
        )

        // Tier (d) permissionless Doze pulse: 28m daytime / 45m night
        assertEquals(DozeHeartbeatScheduler.DAYTIME_DOZE_PULSE_INTERVAL_MS, DozeHeartbeatScheduler.resolveDozePulseIntervalMs(9))
        assertEquals(DozeHeartbeatScheduler.DAYTIME_DOZE_PULSE_INTERVAL_MS, DozeHeartbeatScheduler.resolveDozePulseIntervalMs(23))
        assertEquals(DozeHeartbeatScheduler.NIGHT_DOZE_PULSE_INTERVAL_MS, DozeHeartbeatScheduler.resolveDozePulseIntervalMs(0))
        assertEquals(DozeHeartbeatScheduler.NIGHT_DOZE_PULSE_INTERVAL_MS, DozeHeartbeatScheduler.resolveDozePulseIntervalMs(6))
    }

    @Test
    fun dualLayerTtlAndTravelingAwayStayMode_formattedCleanlyWithoutOverwritingHome() {
        // Exact PR-MobileGW JSON payload shape (no legacy wifi_anchored/is_grace_period/home_base_city)
        val gatewayJson = """
            {
              "available": true,
              "latitude": 30.658,
              "longitude": 104.065,
              "accuracy_m": 28.0,
              "captured_at": 1700000000.0,
              "received_at": 1700001200.0,
              "arrived_at": 1700000000.0,
              "stay_seconds": 1200,
              "age_seconds": 2100,
              "stale": true,
              "freshness": "grace",
              "fresh_ttl_seconds": 1800,
              "grace_ttl_seconds": 14400,
              "grace_remaining_seconds": 12300,
              "stay_mode": "traveling_away",
              "home_city": "西安市",
              "distance_from_home_km": 604.2,
              "amap": {"city": "成都市", "district": "武侯区"}
            }
        """.trimIndent()
        val snap = testJson.decodeFromString(LocationSnapshot.serializer(), gatewayJson)
        assertTrue(snap.isInGracePeriod)
        assertTrue(snap.stale)
        assertEquals("grace", snap.freshness)
        assertEquals(1800, snap.freshTtlSeconds)
        assertEquals(14400, snap.graceTtlSeconds)
        assertEquals(14400, snap.heartbeatGraceSeconds)
        assertEquals(12300, snap.graceRemainingSeconds)
        assertEquals("西安市", snap.homeCity)
        assertEquals("西安市", snap.homeBaseCity)
        assertEquals("成都市", snap.amap?.city)
        assertEquals(604.2, snap.distanceFromHomeKm!!, 0.01)
        assertTrue(snap.isTravelingAway)
        assertEquals(1_700_001_200_000L, snap.effectiveSyncedAtMs)

        val nowMs = 1_700_001_230_000L
        val tokens = LocationHudFormatter.buildStatusTokens(
            telemetry = LocationLiveTelemetry(isOnline = true, isVpnConnected = true),
            snapshot = snap,
            nowMs = nowMs,
        )
        val syncToken = tokens.first { it.kind == LocationHudTokenKind.SYNC }
        assertTrue("Expected grace-period stationary renewal copy, got ${syncToken.text}", syncToken.text.contains("静止保活"))
        val statusLine = LocationHudFormatter.formatStatusLine(
            telemetry = LocationLiveTelemetry(isOnline = true, isVpnConnected = true),
            snapshot = snap,
            nowMs = nowMs,
        )
        assertTrue("Expected statusLine stationary renewal copy, got $statusLine", statusLine.contains("静止保活"))
        val travelToken = tokens.firstOrNull { it.kind == LocationHudTokenKind.STAY_MODE }
        assertNotNull("Expected traveling_away badge token", travelToken)
        assertTrue(travelToken!!.text.contains("旅途中"))

        // Legacy alias compatibility (@JsonNames for heartbeat_grace_seconds & home_base_city)
        val legacySnap = testJson.decodeFromString(
            LocationSnapshot.serializer(),
            """{"available":true,"heartbeat_grace_seconds":10800,"is_grace_period":true,"home_base_city":"西安市"}""",
        )
        assertTrue(legacySnap.isInGracePeriod)
        assertEquals(10800, legacySnap.graceTtlSeconds)
        assertEquals("西安市", legacySnap.homeCity)
    }

    @Test
    fun roomJoin_healthSnapshot_moment_memorySummary_andMapWsPrefixContracts() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val capCache = ServerCapabilityCache()
            val api = GatewayApiClient(
                okHttpClient = OkHttpClient(),
                json = testJson,
                capabilityCache = capCache,
            )

            // 1. POST /room/join sends client="android_native" and parses join_url into resolvedUrl
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"join_url":"$baseUrl/room/abc?tok=1","mode":"call","request_id":"req_1"}}"""),
            )
            val joinRes = api.joinRoom(
                baseUrl = baseUrl,
                sessionToken = "sess_1",
                request = RoomJoinRequest(invitationId = "inv_42", requestId = "req_1"),
            )
            val joinReq = server.takeRequest()
            val joinBody = joinReq.body.readUtf8()
            assertTrue("RoomJoinRequest must carry client=android_native: $joinBody", joinBody.contains(""""client":"android_native""""))
            check(joinRes is GatewayResult.Success) { "Expected Success, got $joinRes" }
            assertEquals("$baseUrl/room/abc?tok=1", joinRes.data.resolvedUrl)

            // 2. POST /health/snapshot schema matches unified_health.py v1 (including resting_hr!)
            val healthReq = HealthTelemetryRepositoryImpl.buildHealthSnapshotRequest(
                todayIso = "2026-12-12",
                fused = HealthSummarySnapshot(
                    todaySteps = 8420,
                    lastNightSleepHours = 7.5,
                    restingHeartRateBpm = 58,
                    stepsSource = StepsSource.HEALTH_CONNECT,
                    dateIso = "2026-12-12",
                ),
                hcRead = HealthConnectRawRead(
                    available = true,
                    todaySteps = 8420,
                    sleepHours = 7.5,
                    sleepMinutes = 450,
                    restingHeartRateBpm = 58,
                    workouts = listOf(
                        HealthSnapshotWorkoutPayload(
                            type = "running",
                            start = 1_765_500_000.0,
                            durationSec = 1800,
                        ),
                    ),
                ),
                nowEpochSec = 1_765_530_000.0,
                timezone = "Asia/Shanghai",
                deviceName = "Android Test",
            )
            assertNotNull(healthReq)
            val sleepRead = HealthConnectRawRead(
                available = true, sleepMinutes = 440, sleepBedtimeSec = 1000.0, sleepWaketimeSec = 27400.0,
            )
            fun partial(patch: Boolean) = HealthTelemetryRepositoryImpl.buildHealthSnapshotRequest(
                "2026-12-12", HealthSummarySnapshot(lastNightSleepHours = 7.3),
                sleepRead, 1_765_530_000.0, "Asia/Shanghai", patchSupported = patch,
            )
            assertTrue(partial(false) == null)
            val acceptedSleep = partial(true)!!.days.single()
            assertEquals(listOf("sleep"), acceptedSleep.updateFields)
            assertEquals(440, acceptedSleep.sleep?.asleepMin)
            assertTrue(acceptedSleep.sleep?.bedtime == null && acceptedSleep.sleep?.waketime == null)
            assertTrue(partial(true)!!.requestId != partial(true)!!.requestId)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"accepted":true,"days_written":1}}"""),
            )
            val healthRes = api.uploadHealthSnapshot(baseUrl, "sess_1", healthReq!!)
            val recordedHealth = server.takeRequest()
            val healthJson = recordedHealth.body.readUtf8()
            assertEquals("/health/snapshot", recordedHealth.path)
            assertTrue(healthJson.contains(""""schema_version":1"""))
            assertTrue(healthJson.contains(""""resting_hr":58"""))
            assertTrue(healthJson.contains(""""steps":8420"""))
            assertFalse("Must never include forbidden user_id key", healthJson.contains(""""user_id""""))
            assertTrue(healthRes is GatewayResult.Success && healthRes.data.accepted && healthRes.data.daysWritten == 1)

            // 3. POST /moment includes deliver_to_chat, duration_seconds, idempotency_key & preserves kind even when gateway emits media_kind only
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"moment_id":"mom_99","media_kind":"voice","delivered_to_chat":true,"received_at":1765530005.5}}"""),
            )
            val momRes = api.uploadMoment(
                baseUrl = baseUrl,
                sessionToken = "sess_1",
                request = MomentUploadRequest(
                    kind = "voice",
                    caption = "晚风很舒服",
                    durationMs = 4200L,
                    capturedAt = 1_765_530_000.0,
                    deliverToChat = true,
                    idempotencyKey = "idem_voice_1",
                ),
            )
            val momBody = server.takeRequest().body.readUtf8()
            assertTrue(momBody.contains(""""deliver_to_chat":true"""))
            assertTrue(momBody.contains(""""duration_seconds":4.2"""))
            assertTrue(momBody.contains(""""idempotency_key":"idem_voice_1""""))
            check(momRes is GatewayResult.Success) { "Expected Success, got $momRes" }
            assertEquals("mom_99", momRes.data.momentId)
            assertEquals("", momRes.data.kind)
            assertEquals("voice", momRes.data.mediaKind)
            assertEquals("voice", momRes.data.resolvedKind("voice"))
            assertEquals(1_765_530_005.5, momRes.data.receivedAt, 0.01)

            // Legacy / text gateway omitting kind or emitting media_kind="none" preserves fallbackKind cleanly
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"moment_id":"mom_100","media_kind":"none","delivered_to_chat":true,"received_at":1765530010.0}}"""),
            )
            val photoLegacyRes = api.uploadMoment(
                baseUrl = baseUrl,
                sessionToken = "sess_1",
                request = MomentUploadRequest(
                    kind = "photo",
                    caption = "夕阳",
                    capturedAt = 1_765_530_008.0,
                    deliverToChat = true,
                    idempotencyKey = "idem_photo_1",
                ),
            )
            server.takeRequest()
            check(photoLegacyRes is GatewayResult.Success) { "Expected Success, got $photoLegacyRes" }
            assertEquals("photo", photoLegacyRes.data.resolvedKind("photo"))

            // 4. GET /ext/memory/summary parses highlights on 200 and degrades to null cleanly on 404
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"available":true,"total_memories":12,"summary":"最近常聊到旅行与音乐","recent_highlights":[{"id":"m1","title":"咖啡偏好","content":"喜欢热拿铁少糖","date_label":"昨天"}]}}"""),
            )
            val memRes = api.fetchMemorySummary(baseUrl, "sess_1")
            assertEquals("/ext/memory/summary", server.takeRequest().path)
            check(memRes is GatewayResult.Success) { "Expected Success, got $memRes" }
            val memSummary = memRes.data
            assertNotNull(memSummary)
            assertEquals(12, memSummary!!.totalMemories)
            assertEquals("喜欢热拿铁少糖", memSummary.highlights.first().displayText)

            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"ok":false,"code":"summary_read_failed"}"""))
            val transient = api.fetchMemorySummary(baseUrl, "sess_1")
            assertTrue(transient is GatewayResult.Error)
            assertTrue(capCache.get(baseUrl).memorySummarySupported)
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"available":true,"total_memories":0,"counts":{}}}"""))
            val empty = api.fetchMemorySummary(baseUrl, "sess_1")
            assertTrue(empty is GatewayResult.Success && empty.data?.totalMemories == 0)
            server.enqueue(MockResponse().setResponseCode(403).setBody("""{"ok":false,"code":"memory_read_denied"}"""))
            val denied = api.fetchMemorySummary(baseUrl, "sess_1")
            assertTrue(denied is GatewayResult.Error && denied.httpCode == 403)

            // 5. CompanionEventsSocket strips `ext.map.` prefix for live map events
            val socket = CompanionEventsSocket(OkHttpClient(), testJson, IoHostValidator())
            val ev1 = socket.parsePushEvent("""{"type":"ext.map.room_cobuild_delta","data":{"space_id":"s1","room_name":"客厅","narration":"换了盏台灯"}}""")
            assertTrue("Expected RoomCoBuildDelta, got $ev1", ev1 is CompanionPushEvent.RoomCoBuildDelta)
            val ev2 = socket.parsePushEvent("""{"type":"ext.map.photo_pinned","data":{"pin":{"id":"p1","caption":"锦里夜景"}}}""")
            assertTrue("Expected PhotoPinned, got $ev2", ev2 is CompanionPushEvent.PhotoPinned)
            val ev3 = socket.parsePushEvent("""{"type":"ext.map.memory_added","data":{"memory":{"id":"m2","title":"小记"}}}""")
            assertTrue("Expected MemoryAdded, got $ev3", ev3 is CompanionPushEvent.MemoryAdded)
            val ev4 = socket.parsePushEvent("""{"type":"ext.map.indoor_layout_updated","data":{"space_id":"s1","layout_rev":3}}""")
            assertTrue("Expected IndoorLayoutUpdated, got $ev4", ev4 is CompanionPushEvent.IndoorLayoutUpdated)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun companionAndroidBridge_isStrictlyFailClosedOnBlankOrCrossOriginUrl() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val triggered = AtomicInteger(0)
        val trusted = WebOrigin("https", "cottage.example", 443)
        var cachedUrl: String? = null

        val bridge = CompanionAndroidBridge(
            context = context,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            hapticEngine = object : HapticFeedbackEngine {
                override fun perform(emotion: HapticEmotion) = Unit
            },
            viewRefProvider = { null },
            onMapReadyCallback = {},
            onOpenNativeSubViewCallback = {},
            onRequestLocationSyncCallback = {},
            onPostcardFeedbackCallback = {},
            trustedOriginProvider = { trusted },
            currentPageUrlProvider = { cachedUrl },
            enforceOriginCheck = true,
            onNavigateToCottageCallback = { triggered.incrementAndGet() },
        )

        // 1. Blank / null cached URL MUST fail CLOSED (fixes JavaBridge webView.url bypass!)
        cachedUrl = null
        assertFalse(bridge.isTrustedTopLevelCaller())
        bridge.navigateToCottage()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, triggered.get())

        // 2. Cross-origin URL MUST fail CLOSED
        cachedUrl = "https://untrusted.example/map/"
        assertFalse(bridge.isTrustedTopLevelCaller())
        bridge.navigateToCottage()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, triggered.get())

        // 3. Exact same-origin URL succeeds cleanly
        cachedUrl = "https://cottage.example/map/?embed=android"
        assertTrue(bridge.isTrustedTopLevelCaller())
        bridge.navigateToCottage()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, triggered.get())
    }

    @Test
    fun coilImageAuthInterceptorAndAuthenticator_nonBlockingSnapshotAnd401SingleRetry() {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            var cachedToken = "expired_tok"
            val refreshCalls = AtomicInteger(0)

            val client = OkHttpClient.Builder()
                .addNetworkInterceptor(
                    GatewayImageAuthInterceptor(
                        gatewayBaseUrlProvider = { baseUrl },
                        bearerTokenProvider = { cachedToken },
                    ),
                )
                .authenticator(
                    GatewayImageTokenAuthenticator(
                        gatewayBaseUrlProvider = { baseUrl },
                        cachedTokenProvider = { cachedToken },
                        refreshSessionToken = {
                            refreshCalls.incrementAndGet()
                            cachedToken = "fresh_tok_v2"
                            cachedToken
                        },
                    ),
                )
                .build()

            server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok-image-bytes"))

            val req = Request.Builder().url("$baseUrl/avatar.png").get().build()
            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("ok-image-bytes", resp.body?.string())
            }
            assertEquals(1, refreshCalls.get())
            val firstReq = server.takeRequest()
            val retryReq = server.takeRequest()
            assertEquals("Bearer expired_tok", firstReq.getHeader("Authorization"))
            assertEquals("Bearer fresh_tok_v2", retryReq.getHeader("Authorization"))
            assertEquals("fresh_tok_v2", retryReq.getHeader("X-Companion-Mobile-Token"))
        } finally {
            server.shutdown()
        }
    }
}
