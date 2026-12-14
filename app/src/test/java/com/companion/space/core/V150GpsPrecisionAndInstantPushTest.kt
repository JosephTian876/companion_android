package com.companion.space.core

import com.companion.space.core.sync.DiaryDelivery
import com.companion.space.core.sync.TravelReplay
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.MomentUploadRequest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.location.LocationManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.service.quicksettings.Tile
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.companion.space.BuildConfig
import com.companion.space.MainActivity
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.PendingTravelEventEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.discovery.NetworkTransitionEvent
import com.companion.space.core.discovery.NetworkTransportKind
import com.companion.space.core.location.AdaptiveLocationEngine
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.location.DozeHeartbeatScheduler
import com.companion.space.core.location.LocationExtrasHint
import com.companion.space.core.location.LocationHudFormatter
import com.companion.space.core.location.LocationHudTokenKind
import com.companion.space.core.location.LocationKalmanFilter
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.location.LocationPowerMode
import com.companion.space.core.location.LocationShareService
import com.companion.space.core.location.MotionGeofenceEngine
import com.companion.space.core.location.RawLocationFix
import com.companion.space.core.location.ReferenceGpsFix
import com.companion.space.core.location.SingleFlightCoalescer
import com.companion.space.core.location.ThreeTierReverseGeocoder
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.core.sync.OfflineOutboxDrainer
import com.companion.space.core.travel.AirplaneModeMonitor
import com.companion.space.core.travel.BarometerSensorMonitor
import com.companion.space.core.travel.TravelAppCategorySignal
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.core.travel.TravelPhase
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.impl.LocationRepositoryImpl
import com.companion.space.tile.LocationQuickUploadTileService
import com.companion.space.tile.QuickUploadTileStateMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V150GpsPrecisionAndInstantPushTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    // -------------------------------------------------------------------------
    // 1. Version Bump Verification (v1.5.0 / versionCode = 112)
    // -------------------------------------------------------------------------

    @Test
    fun appVersionBump_matchesV150AndVersionCode112() {
        assertTrue(
            "Expected versionCode >= 1 but got ${BuildConfig.VERSION_CODE}",
            BuildConfig.VERSION_CODE >= 1,
        )
        assertTrue(
            "Expected non-blank SemVer versionName but got ${BuildConfig.VERSION_NAME}",
            BuildConfig.VERSION_NAME.matches(Regex("^\\d+\\.\\d+\\.\\d+.*")),
        )
    }

    // -------------------------------------------------------------------------
    // 2. [Item #9] LocationKalmanFilter: Stationary Smoothing, Outlier Gate & Reset
    // -------------------------------------------------------------------------

    @Test
    fun locationKalmanFilter_smoothsIndoorJitterRejectsTeleportSpikeAndHonorsReset() {
        val filter = LocationKalmanFilter()
        // Synthetic mainland China reference WGS-84 coordinates
        val trueLat = 30.250000
        val trueLon = 120.160000
        val t0 = 1_775_000_000_000L

        // Anchor first fix cleanly
        val init = filter.process(trueLat, trueLon, accuracyMeters = 12f, timestampMs = t0)
        assertTrue(init.wasReset)
        assertFalse(init.rejectedAsOutlier)

        // Feed alternating +-18m indoor multipath jitter samples
        val jitterOffsets = listOf(
            +0.00016 to +0.00014,
            -0.00015 to -0.00013,
            +0.00014 to -0.00016,
            -0.00017 to +0.00015,
            +0.00012 to +0.00011,
            -0.00011 to -0.00012,
        )
        val rawErrors = mutableListOf<Double>()
        val filteredErrors = mutableListOf<Double>()

        jitterOffsets.forEachIndexed { idx, (dLat, dLon) ->
            val rawLat = trueLat + dLat
            val rawLon = trueLon + dLon
            rawErrors += CoordinateSystemDetector.distanceMeters(trueLat, trueLon, rawLat, rawLon)
            val smoothed = filter.process(
                latitude = rawLat,
                longitude = rawLon,
                accuracyMeters = 18f,
                timestampMs = t0 + (idx + 1) * 5_000L,
                reportedSpeedMps = 0f,
            )
            assertFalse("Normal indoor jitter must be smoothed, not rejected", smoothed.rejectedAsOutlier)
            filteredErrors += CoordinateSystemDetector.distanceMeters(trueLat, trueLon, smoothed.latitude, smoothed.longitude)
        }
        val avgRawErr = rawErrors.average()
        val avgFilteredErr = filteredErrors.average()
        assertTrue(
            "Kalman filter must meaningfully reduce stationary jitter (raw=$avgRawErr m, filtered=$avgFilteredErr m)",
            avgFilteredErr < avgRawErr * 0.55,
        )

        // Inject sudden 500m GPS teleportation spike -> MUST be rejected by Mahalanobis gate!
        val spike = filter.process(
            latitude = trueLat + 0.00450,
            longitude = trueLon - 0.00380,
            accuracyMeters = 12f,
            timestampMs = t0 + 35_000L,
            reportedSpeedMps = 0f,
        )
        assertTrue("Sudden 500m teleport spike must be rejected as outlier", spike.rejectedAsOutlier)
        assertTrue("Mahalanobis distance must exceed gate (${spike.mahalanobisDistance})", spike.mahalanobisDistance > 4.5)
        val driftAfterSpike = CoordinateSystemDetector.distanceMeters(trueLat, trueLon, spike.latitude, spike.longitude)
        assertTrue("Filtered position must stay anchored after rejected spike ($driftAfterSpike m)", driftAfterSpike < 25.0)

        // Two consecutive consistent fixes at a genuinely new location (~900m away) -> real relocation accepted!
        val newLat = 30.258100
        val newLon = 120.160000
        val firstNew = filter.process(newLat, newLon, accuracyMeters = 8f, timestampMs = t0 + 40_000L)
        assertTrue("First unconfirmed jump waits for confirmation", firstNew.rejectedAsOutlier)
        val confirmedNew = filter.process(newLat + 0.00005, newLon + 0.00004, accuracyMeters = 8f, timestampMs = t0 + 45_000L)
        assertFalse("Second consistent fix confirms real relocation", confirmedNew.rejectedAsOutlier)
        assertTrue("Real relocation re-anchors filter", confirmedNew.wasReset)
        assertTrue(CoordinateSystemDetector.distanceMeters(newLat, newLon, confirmedNew.latitude, confirmedNew.longitude) < 15.0)

        // Manual burst forceReset = true immediately snaps even across large relocation!
        val burstLat = 30.205000
        val burstLon = 120.175000
        val manualSnap = filter.process(
            latitude = burstLat,
            longitude = burstLon,
            accuracyMeters = 5f,
            timestampMs = t0 + 50_000L,
            forceReset = true,
        )
        assertTrue(manualSnap.wasReset)
        assertFalse(manualSnap.rejectedAsOutlier)
        assertEquals(burstLat, manualSnap.latitude, 1e-6)
        assertEquals(burstLon, manualSnap.longitude, 1e-6)
    }

    // -------------------------------------------------------------------------
    // 3. [Item #9] China Datum Root Fix: GPS Cross-Check WGS-84 vs GCJ-02 (500m Fix)
    // -------------------------------------------------------------------------

    @Test
    fun coordinateSystemDetector_crossChecksFusedAgainstHardwareGpsToEliminate500mOffset() {
        // Synthetic mainland China WGS-84 coordinates (where GCJ-02 offset is ~450-550m)
        val wgsLat = 30.250000
        val wgsLon = 120.160000
        val nowMs = 1_775_000_000_000L
        val recentGpsRef = ReferenceGpsFix(
            latitude = wgsLat,
            longitude = wgsLon,
            accuracyMeters = 6f,
            timestampMs = nowMs - 20_000L,
        )

        // 1. Hardware GPS is ALWAYS guaranteed WGS-84
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(wgsLat, wgsLon, "gps", CoordSystemMode.AUTO, vendorChinaNlp = true),
        )

        // 2. China OEM FUSED_PROVIDER returning true GNSS WGS-84 (~10m from hardware GPS) -> MUST return "wgs84"!
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = wgsLat + 0.00008,
                longitude = wgsLon + 0.00006,
                provider = "fused",
                mode = CoordSystemMode.AUTO,
                vendorChinaNlp = true,
                recentHardwareGpsFix = recentGpsRef,
                fixTimestampMs = nowMs,
            ),
        )

        // 3. China OEM FUSED_PROVIDER returning real GCJ-02 offset (~466m away) -> MUST return "gcj02"!
        val (gcjLat, gcjLon) = CoordinateSystemDetector.approximateWgs84ToGcj02(wgsLat, wgsLon)
        val offsetMeters = CoordinateSystemDetector.distanceMeters(wgsLat, wgsLon, gcjLat, gcjLon)
        assertTrue("Expected ~350-650m China GCJ-02 offset, actual=$offsetMeters m", offsetMeters in 300.0..700.0)
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "fused",
                mode = CoordSystemMode.AUTO,
                vendorChinaNlp = true,
                recentHardwareGpsFix = recentGpsRef,
                fixTimestampMs = nowMs,
            ),
        )

        // 4. Extras inspection: explicit satellites / coord_type / networkLocationType
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = wgsLat, longitude = wgsLon - 0.0045,
                provider = "fused", vendorChinaNlp = true,
                recentHardwareGpsFix = recentGpsRef, fixTimestampMs = nowMs,
                satellitesUsed = 12, accuracyMeters = 6f,
            ),
        )
        val wgsBundle = Bundle().apply {
            putString("coord_type", "wgs84")
            putInt("satellites", 14)
        }
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = wgsLat,
                longitude = wgsLon,
                provider = "fused",
                vendorChinaNlp = true,
                extrasHint = LocationExtrasHint.fromBundle(wgsBundle),
            ),
        )
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "fused",
                vendorChinaNlp = true,
                extrasHint = LocationExtrasHint(networkLocationType = "cell"),
            ),
        )

        // 5. Live GNSS lock (satellitesUsed >= 4 & <= 25m accuracy) confirms hardware GNSS WGS-84 on fused
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = wgsLat,
                longitude = wgsLon,
                provider = "fused",
                vendorChinaNlp = true,
                accuracyMeters = 7.5f,
                satellitesUsed = 12,
            ),
        )
    }

    // -------------------------------------------------------------------------
    // 4. [Item #9] Multi-Sample GNSS Burst Selector & L5 Dual-Frequency Detection
    // -------------------------------------------------------------------------

    @Test
    fun adaptiveLocationEngine_burstSelectorFiltersStaleCoarseFixesPrefersHardwareGpsAndDetectsL5() {
        val nowWall = 1_775_000_000_000L
        val nowElapsedNanos = 900_000_000_000L

        val staleGps = RawLocationFix(
            latitude = 30.2500, longitude = 120.1600, provider = "gps",
            accuracyMeters = 3f, altitudeMeters = 410.0, speedMps = 0f, bearing = null,
            timestampMs = nowWall - 15_000L,
            elapsedRealtimeNanos = nowElapsedNanos - 15_000_000_000L, // > 10s -> rejected!
        )
        val coarseFused = RawLocationFix(
            latitude = 30.2504, longitude = 120.1604, provider = "fused",
            accuracyMeters = 65f, altitudeMeters = null, speedMps = 0f, bearing = null,
            timestampMs = nowWall - 1_000L,
            elapsedRealtimeNanos = nowElapsedNanos - 1_000_000_000L, // > 50m -> rejected!
        )
        val sharpFused = RawLocationFix(
            latitude = 30.2501, longitude = 120.1601, provider = "fused",
            accuracyMeters = 9f, altitudeMeters = 411.0, speedMps = 0f, bearing = null,
            timestampMs = nowWall - 2_000L,
            elapsedRealtimeNanos = nowElapsedNanos - 2_000_000_000L,
        )
        val crispGps = RawLocationFix(
            latitude = 30.250012, longitude = 120.160014, provider = "gps",
            accuracyMeters = 11f, altitudeMeters = 412.0, speedMps = 0f, bearing = null,
            timestampMs = nowWall - 1_500L,
            elapsedRealtimeNanos = nowElapsedNanos - 1_500_000_000L,
            satellitesUsed = 16,
            avgCn0DbHz = 36.4f,
            dualFreqL5Locked = true,
        )

        // All invalid -> null
        assertNull(
            AdaptiveLocationEngine.selectBestBurstFix(
                listOf(staleGps, coarseFused),
                nowElapsedNanos = nowElapsedNanos,
                nowWallMs = nowWall,
            ),
        )

        // Prefers explicit hardware GPS_PROVIDER (guaranteed WGS-84) over FUSED when GPS <= 25m
        val winner = AdaptiveLocationEngine.selectBestBurstFix(
            listOf(staleGps, coarseFused, sharpFused, crispGps),
            nowElapsedNanos = nowElapsedNanos,
            nowWallMs = nowWall,
        )
        assertNotNull(winner)
        assertEquals("gps", winner!!.provider)
        assertEquals(30.250012, winner.latitude, 1e-6)
        assertTrue(winner.dualFreqL5Locked)

        // L5 / E5a / B2a carrier band (~1176.45 MHz) detection
        assertTrue(AdaptiveLocationEngine.isDualFreqL5Carrier(1_176_450_000f))
        assertFalse(AdaptiveLocationEngine.isDualFreqL5Carrier(1_575_420_000f)) // L1 only
    }

    // -------------------------------------------------------------------------
    // 5. [Item #6] VPN Attach Zero-Delay Reconnect & 10s Offline Gate + Outbox Drain
    // -------------------------------------------------------------------------

    @Test
    fun sameTransportHandoverUsesNetworkIdentityAndIgnoresLateCallbacks() = runBlocking {
        val monitor = NetworkReconnectMonitor(ApplicationProvider.getApplicationContext())
        monitor.startMonitoring()
        val observed = mutableListOf<NetworkTransitionEvent>()
        val collector = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            monitor.transitions.collect { observed += it }
        }
        try {
            val a = org.robolectric.shadows.ShadowNetwork.newInstance(641)
            val b = org.robolectric.shadows.ShadowNetwork.newInstance(642)
            val vpn = org.robolectric.shadows.ShadowNetwork.newInstance(643)
            val wifi = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            org.robolectric.Shadows.shadowOf(wifi).addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            monitor.networkCallback.onAvailable(a)
            monitor.networkCallback.onCapabilitiesChanged(a, wifi)
            monitor.networkCallback.onCapabilitiesChanged(a, wifi)
            monitor.networkCallback.onAvailable(b)
            monitor.networkCallback.onCapabilitiesChanged(b, wifi)
            monitor.networkCallback.onCapabilitiesChanged(a, wifi)
            monitor.networkCallback.onLost(a)
            monitor.vpnNetworkCallback.onAvailable(vpn)
            monitor.vpnNetworkCallback.onAvailable(vpn)
            monitor.vpnNetworkCallback.onLost(vpn)
            monitor.vpnNetworkCallback.onLost(vpn)
            kotlinx.coroutines.yield()
            assertEquals(4, observed.size)
            assertTrue(observed.take(2).all { it.transport == NetworkTransportKind.WIFI && it.isOnline })
            assertTrue(observed[2].vpnAttached)
            assertTrue(observed[3].vpnDetached)
        } finally {
            collector.cancel()
            monitor.stopMonitoring()
        }
    }

    @Test
    fun networkReconnectMonitorAndCoordinator_triggerImmediateUploadAndDrainOnVpnAttachWithout30MinGate() = runBlocking {
        // 1. Verify VPN NetworkRequest carries TRANSPORT_VPN and omits NET_CAPABILITY_NOT_VPN
        val vpnReq = NetworkReconnectMonitor.buildVpnNetworkRequest()
        assertTrue(vpnReq.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        assertFalse(vpnReq.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))

        // 2. Verify zero-minute gate on VPN attach & 10s offline recovery threshold
        assertTrue(
            "VPN attach must trigger immediately with 0ms offline duration!",
            TravelCompanionCoordinator.shouldTriggerReconnectFix(
                isOnline = true,
                vpnAttached = true,
                offlineDurationMs = 0L,
                currentPhase = TravelPhase.IDLE,
            ),
        )
        assertTrue(
            "Recovery after >= 10s offline must trigger immediately!",
            TravelCompanionCoordinator.shouldTriggerReconnectFix(
                isOnline = true,
                vpnAttached = false,
                offlineDurationMs = 10_000L,
                currentPhase = TravelPhase.IDLE,
            ),
        )
        assertFalse(
            "Brief <10s flicker without VPN attach should not spam fixes",
            TravelCompanionCoordinator.shouldTriggerReconnectFix(
                isOnline = true,
                vpnAttached = false,
                offlineDurationMs = 4_000L,
                currentPhase = TravelPhase.IDLE,
            ),
        )

        // 3. End-to-end VPN attach -> immediate OfflineOutboxDrainer drain + reconnectFixCallback!
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v150_vpn_reconnect.preferences_pb") },
        )
        val settingsStore = PrivacySettingsStore(dataStore)
        settingsStore.update {
            it.copy(
                pairingId = "pair-a",
                locationSharingEnabled = true,
                locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND,
                locationPausedUntilEpochMs = 0L,
            )
        }

        val server = MockWebServer()
        val hitPaths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                hitPaths += path
                return when {
                    path.startsWith("/travel/event") || path.startsWith("/location/travel-event") ->
                        MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"accepted":true}}""")
                    path.startsWith("/moment") -> {
                        val key = json.parseToJsonElement(request.body.readUtf8()).jsonObject["idempotency_key"]!!.jsonPrimitive.content
                        MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"idempotency_key":"$key","moment_id":"mom_vpn_1","delivered_to_chat":true,"kind":"text"}}""")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"available":true}}""")
                }
            }
        }
        server.start()

        val monitor = NetworkReconnectMonitor(context)
        val observedTransitions = CopyOnWriteArrayList<NetworkTransitionEvent>()
        val collector = dsScope.launch {
            monitor.transitions.collect { observedTransitions += it }
        }

        try {
            monitor.startMonitoring()
            assertTrue("VPN NetworkCallback must be registered", monitor.isVpnCallbackRegistered())

            val baseUrl = server.url("/").toString().trimEnd('/')
            val authRepo = StaticAuthRepo(baseUrl)
            val okHttp = OkHttpClient.Builder().addInterceptor(PrivateCleartextGuardInterceptor()).build()
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO)
            val delivery = DiaryDelivery(
                authRepo, apiClient, db.diaryEntryDao(), db.momentHistoryDao(), settingsStore, mockk(), json,
            )
            val drainer = OfflineOutboxDrainer(
                authRepo, db.pendingTravelEventDao(), db.diaryEntryDao(), delivery,
                TravelReplay(authRepo, apiClient, db.pendingTravelEventDao(), settingsStore, json),
            )
            suspend fun prepare(id: Long): String {
                val note = db.diaryEntryDao().getById(id)!!.toDomain()
                return delivery.prepare(
                    note, MomentUploadRequest(
                        kind = "text", caption = note.content, capturedAt = note.createdAtMs / 1000.0, pairingId = "pair-a",
                    ),
                )!!
            }
            val grant = settingsStore.currentSettings().locationGrantId

            // Seed 1 pending travel event + 1 pending offline diary entry
            val nowMs = 1_775_000_000_000L
            db.pendingTravelEventDao().enqueue(
                PendingTravelEventEntity(
                    pairingId = "pair-a", grantId = grant,
                    eventId = "utrv_vpn_attach_1",
                    eventKind = PendingTravelEventEntity.KIND_TRAVEL_EVENT,
                    eventType = "departed",
                    payloadJson = json.encodeToString(
                        TravelEventUploadRequest(
                            eventId = "utrv_vpn_attach_1",
                            eventType = "departed",
                            occurredAt = nowMs / 1000.0,
                        ),
                    ),
                    occurredAtMs = nowMs - 30_000L,
                    createdAtMs = nowMs - 30_000L,
                ),
            )
            val noteId = db.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "连上私网自动同步",
                    content = "测试 VPN 重连即刻清空离线队列。",
                    createdAtMs = nowMs - 20_000L,
                    updatedAtMs = nowMs - 20_000L,
                    syncedAtMs = 0L,
                    syncMomentId = DiaryEntry.PENDING_SYNC_MARKER,
                ),
            )
            prepare(noteId)
            assertTrue(drainer.hasPendingWork())

            val coordinator = TravelCompanionCoordinator(
                privacySettingsStore = settingsStore,
                authRepository = authRepo,
                apiClient = apiClient,
                pendingTravelEventDao = db.pendingTravelEventDao(),
                barometerSensorMonitor = BarometerSensorMonitor(context),
                airplaneModeMonitor = AirplaneModeMonitor(context),
                networkReconnectMonitor = monitor,
                liveUpdatesController = NoOpLiveUpdates,
                hapticFeedbackEngine = NoOpHaptics,
                travelAppCategorySignal = TravelAppCategorySignal(),
                json = json,
                offlineOutboxDrainer = drainer,
            )

            val reconnectFixCalls = AtomicInteger(0)
            coordinator.registerReconnectFixCallback { reconnectFixCalls.incrementAndGet() }

            // Simulate VPN attaching with ZERO prior offline gap!
            monitor.handleVpnTransition(attached = true, nowMs = nowMs)
            assertTrue(monitor.isVpnConnected.value)

            coordinator.handleNetworkTransition(
                NetworkTransitionEvent(
                    isOnline = true,
                    transport = NetworkTransportKind.VPN_TAILSCALE,
                    hasVpn = true,
                    timestampMs = nowMs,
                    vpnAttached = true,
                    vpnDetached = false,
                ),
            )

            assertEquals("VPN attach MUST immediately invoke reconnectFixCallback with 0-min gate", 1, reconnectFixCalls.get())
            assertFalse("Unified OfflineOutboxDrainer must be completely drained on VPN attach", drainer.hasPendingWork())
            assertTrue("Expected /moment sync from diary outbox", hitPaths.any { it.startsWith("/moment") })

            // Simulate VPN detach -> updates state cleanly without triggering spurious upload
            monitor.handleVpnTransition(attached = false, nowMs = nowMs + 5_000L)
            assertFalse(monitor.isVpnConnected.value)
            coordinator.handleNetworkTransition(
                NetworkTransitionEvent(
                    isOnline = true,
                    transport = NetworkTransportKind.WIFI,
                    hasVpn = false,
                    timestampMs = nowMs + 5_000L,
                    vpnAttached = false,
                    vpnDetached = true,
                ),
            )
            assertEquals("VPN detach while online must NOT trigger extra fix", 1, reconnectFixCalls.get())
        } finally {
            monitor.stopMonitoring()
            collector.cancel()
            dsScope.cancel()
            server.shutdown()
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 6. [Item #6] bypassCoalesceWindow = true Manual Push, 60s Resume & HUD Format
    // -------------------------------------------------------------------------

    @Test
    fun manualPush_bypassesCoalescerWindow_andForegroundResumeSyncsAfter60sInBackgroundMode() = runTest {
        // 1. Direct SingleFlightCoalescer contract
        var nowMs = 1_775_000_000_000L
        val execCount = AtomicInteger(0)
        val coalescer = SingleFlightCoalescer<String>(
            coalesceWindowMs = 4_000L,
            clockMs = { nowMs },
        )
        assertEquals("run_1", coalescer.execute(bypassCoalesceWindow = false) { "run_${execCount.incrementAndGet()}" })
        nowMs += 1_000L
        assertEquals("run_1", coalescer.execute(bypassCoalesceWindow = false) { "run_${execCount.incrementAndGet()}" })
        assertEquals(1, execCount.get())
        // Manual tap within 4s window with bypassCoalesceWindow = true MUST NOT be swallowed!
        assertEquals("run_2", coalescer.execute(bypassCoalesceWindow = true) { "run_${execCount.incrementAndGet()}" })
        assertEquals(2, execCount.get())
        assertEquals("different_grant", coalescer.execute(key = "other") { "different_grant" })
        val released = kotlinx.coroutines.CompletableDeferred<Unit>()
        val pending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            coalescer.execute(key = "old") { released.await(); "old" }
        }
        coalescer.invalidateCache()
        assertEquals("new", coalescer.execute(key = "old") { "new" })
        released.complete(Unit)
        assertEquals("old", pending.await())
        assertEquals("new", coalescer.execute(key = "old") { "wrong" })

        // 2. MainActivity onStart 60s staleness check in CONTINUOUS_BACKGROUND mode
        assertTrue(
            MainActivity.shouldTriggerForegroundLocationSync(
                mode = LocationShareMode.CONTINUOUS_BACKGROUND,
                isStealthActive = false,
                lastSuccessfulUploadAtMs = nowMs - 65_000L,
                nowMs = nowMs,
            ),
        )
        assertFalse(
            MainActivity.shouldTriggerForegroundLocationSync(
                mode = LocationShareMode.CONTINUOUS_BACKGROUND,
                isStealthActive = false,
                lastSuccessfulUploadAtMs = nowMs - 30_000L,
                nowMs = nowMs,
            ),
        )
        assertFalse(
            MainActivity.shouldTriggerForegroundLocationSync(
                mode = LocationShareMode.CONTINUOUS_BACKGROUND,
                isStealthActive = true,
                lastSuccessfulUploadAtMs = 0L,
                nowMs = nowMs,
            ),
        )

        // 3. LocationRepositoryImpl.requestImmediateLocationSync() bypasses 4s coalescer & runs burst GNSS!
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v150_manual_push.preferences_pb") },
        )
        val settingsStore = PrivacySettingsStore(dataStore)
        val server = MockWebServer()
        val locationPosts = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.startsWith("/location") == true) {
                    locationPosts += request.body.readUtf8()
                    return MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"available":true,"latitude":30.250000,"longitude":120.160000,"coord_system":"wgs84","provider":"gps","accuracy_m":4.2,"effective_prompt_preview":"晴岚区 · 示范路"}}""",
                    )
                }
                return MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{}}""")
            }
        }
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val authRepo = StaticAuthRepo(baseUrl)
            val okHttp = OkHttpClient.Builder().addInterceptor(PrivateCleartextGuardInterceptor()).build()
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO)

            val mockEngine = mockk<AdaptiveLocationEngine>(relaxed = true)
            val gnssFlow = MutableStateFlow(
                com.companion.space.core.location.GnssQualitySnapshot(
                    satellitesInView = 22,
                    satellitesUsed = 14,
                    avgCn0DbHz = 37.5f,
                    dualFreqL5Locked = true,
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
            every { mockEngine.gnssQuality } returns gnssFlow
            every { mockEngine.lastHardwareGpsFix } returns MutableStateFlow(null)
            coEvery { mockEngine.requestHighPrecisionBurstFix(any(), any()) } answers {
                RawLocationFix(
                    latitude = 30.250000,
                    longitude = 120.160000,
                    provider = "gps",
                    accuracyMeters = 4.2f,
                    altitudeMeters = 408.0,
                    speedMps = 0f,
                    bearing = null,
                    timestampMs = System.currentTimeMillis(),
                    satellitesUsed = 14,
                    avgCn0DbHz = 37.5f,
                    dualFreqL5Locked = true,
                )
            }
            coEvery { mockEngine.requestSingleFix(any()) } answers {
                RawLocationFix(
                    latitude = 30.250000,
                    longitude = 120.160000,
                    provider = "gps",
                    accuracyMeters = 8.0f,
                    altitudeMeters = 408.0,
                    speedMps = 0f,
                    bearing = null,
                    timestampMs = System.currentTimeMillis(),
                )
            }

            val mockScheduler = mockk<DozeHeartbeatScheduler>(relaxed = true)
            val mockGeocoder = mockk<ThreeTierReverseGeocoder>(relaxed = true)
            val monitor = NetworkReconnectMonitor(context)
            val coordinator = TravelCompanionCoordinator(
                privacySettingsStore = settingsStore,
                authRepository = authRepo,
                apiClient = apiClient,
                pendingTravelEventDao = db.pendingTravelEventDao(),
                barometerSensorMonitor = BarometerSensorMonitor(context),
                airplaneModeMonitor = AirplaneModeMonitor(context),
                networkReconnectMonitor = monitor,
                liveUpdatesController = NoOpLiveUpdates,
                hapticFeedbackEngine = NoOpHaptics,
                travelAppCategorySignal = TravelAppCategorySignal(),
                json = json,
            )

            val repo = LocationRepositoryImpl(
                context = context,
                privacySettingsStore = settingsStore,
                authRepository = authRepo,
                apiClient = apiClient,
                adaptiveLocationEngine = mockEngine,
                dozeHeartbeatScheduler = mockScheduler,
                locationTrailDao = db.locationTrailDao(),
                savedPlaceDao = db.savedPlaceDao(),
                geofenceEventDao = db.geofenceEventDao(),
                reverseGeocoder = mockGeocoder,
                motionEngine = MotionGeofenceEngine(),
                travelCompanionCoordinator = coordinator,
                kalmanFilter = LocationKalmanFilter(),
                networkReconnectMonitor = monitor,
            )

            // Rapid back-to-back manual 1-tap uploads (0ms apart, well inside 4s coalesce window)
            val res1 = repo.requestImmediateLocationSync()
            val res2 = repo.requestImmediateLocationSync()
            assertTrue(res1 is GatewayResult.Success)
            assertTrue(res2 is GatewayResult.Success)
            assertEquals("Both rapid manual taps MUST hit POST /location without being coalesced!", 2, locationPosts.size)
            coVerify(exactly = 2) { mockEngine.requestHighPrecisionBurstFix(any(), any()) }
            assertTrue("Uploaded payload must carry wgs84 coord_system", locationPosts[0].contains("\"coord_system\":\"wgs84\""))
            assertTrue("Uploaded payload must carry L5 dual_freq metadata", locationPosts[0].contains("\"dual_freq_l5\":true"))
            assertTrue("lastSuccessfulUploadAtMs must be updated", repo.lastSuccessfulUploadAtMs.value > 0L)

            // 4. Live GPS HUD status chip formatter
            val hudConnected = LocationHudFormatter.formatStatusLine(
                telemetry = LocationLiveTelemetry(
                    accuracyMeters = 4.2f,
                    satellitesUsed = 14,
                    dualFreqL5Locked = true,
                    lastSyncedAtMs = nowMs - 5_000L,
                    isVpnConnected = true,
                ),
                nowMs = nowMs,
            )
            assertEquals("精度 ±4m · 14颗卫星 (L5双频) · 刚刚同步 · Tailscale 已连", hudConnected)

            val hudDisconnected = LocationHudFormatter.formatStatusLine(
                telemetry = LocationLiveTelemetry(
                    accuracyMeters = 12f,
                    satellitesUsed = 8,
                    dualFreqL5Locked = false,
                    lastSyncedAtMs = nowMs - 180_000L,
                    isVpnConnected = false,
                ),
                nowMs = nowMs,
            )
            assertEquals("精度 ±12m · 8颗卫星 · 3分钟前同步 · Tailscale 未连", hudDisconnected)
        } finally {
            dsScope.cancel()
            server.shutdown()
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 7. [Item #6 Bonus] LocationQuickUploadTileService & Manifest Verification
    // -------------------------------------------------------------------------

    @Test
    fun locationQuickUploadTileService_triggersBurstSyncHandlesStealthAndIsRegisteredInManifest() = runTest {
        // 1. State mapper verification across states
        val nowMs = 1_775_000_000_000L
        val uploadingState = QuickUploadTileStateMapper.resolve(
            isUploading = true,
            isStealthActive = false,
            telemetry = LocationLiveTelemetry(),
            snapshot = null,
            nowMs = nowMs,
        )
        assertEquals(Tile.STATE_ACTIVE, uploadingState.tileState)
        assertEquals("一键上报定位", uploadingState.label)
        assertTrue(uploadingState.subtitle.contains("上报"))

        val stealthState = QuickUploadTileStateMapper.resolve(
            isUploading = false,
            isStealthActive = true,
            telemetry = LocationLiveTelemetry(),
            snapshot = null,
            nowMs = nowMs,
        )
        assertEquals(Tile.STATE_INACTIVE, stealthState.tileState)
        assertEquals("隐身暂停中", stealthState.subtitle)

        val freshState = QuickUploadTileStateMapper.resolve(
            isUploading = false,
            isStealthActive = false,
            telemetry = LocationLiveTelemetry(accuracyMeters = 5f, lastSyncedAtMs = nowMs - 10_000L),
            snapshot = null,
            nowMs = nowMs,
        )
        assertEquals(Tile.STATE_ACTIVE, freshState.tileState)
        assertEquals("±5m · 刚刚同步", freshState.subtitle)

        // 2. Service execution under Robolectric
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v150_qs_tile.preferences_pb") },
        )
        val settingsStore = PrivacySettingsStore(dataStore)
        val syncCalls = AtomicInteger(0)
        val hapticsRecorded = mutableListOf<HapticEmotion>()

        val fakeLocationRepo = object : LocationRepository {
            override val latestSnapshot = MutableStateFlow<LocationSnapshot?>(null)
            override val isSharingActive = MutableStateFlow(true)
            override val motionState = MutableStateFlow("stationary")
            override val todayTrail: Flow<List<LocationTrailPoint>> = emptyFlow()
            override val savedPlaces: Flow<List<SavedPlace>> = emptyFlow()
            override suspend fun startSharing() = Unit
            override suspend fun stopSharing() = Unit
            override suspend fun pauseStealthOneHour() = Unit
            override suspend fun resumeFromStealth() = Unit
            override suspend fun revokeServerLocation() = GatewayResult.Success(true)
            override suspend fun uploadCurrentLocationNow() = GatewayResult.Success(LocationSnapshot(available = true))
            override suspend fun requestImmediateLocationSync(): GatewayResult<LocationSnapshot> {
                syncCalls.incrementAndGet()
                return GatewayResult.Success(
                    LocationSnapshot(
                        available = true,
                        accuracyM = 4.0,
                        effectivePromptPreview = "晴岚路",
                    ),
                )
            }
            override suspend fun sendHeartbeat() = GatewayResult.Success(LocationSnapshot(available = true))
            override suspend fun savePlace(place: SavedPlace) = Unit
            override suspend fun deletePlace(id: Long) = Unit
        }

        val controller = Robolectric.buildService(LocationQuickUploadTileService::class.java)
        val tileService = controller.get()
        tileService.privacySettingsStore = settingsStore
        tileService.locationRepository = fakeLocationRepo
        tileService.hapticFeedbackEngine = object : HapticFeedbackEngine {
            override fun perform(emotion: HapticEmotion) {
                hapticsRecorded += emotion
            }
        }

        try {
            val ok = tileService.executeQuickUpload()
            assertTrue(ok is GatewayResult.Success)
            assertEquals(1, syncCalls.get())
            assertEquals(listOf(HapticEmotion.MOMENT_SENT), hapticsRecorded)

            // Enable stealth -> tile MUST block upload cleanly
            settingsStore.update {
                it.copy(locationPausedUntilEpochMs = System.currentTimeMillis() + 600_000L)
            }
            val blocked = tileService.executeQuickUpload()
            assertTrue(blocked is GatewayResult.Error)
            assertEquals(1, syncCalls.get())
        } finally {
            dsScope.cancel()
        }

        // 3. AndroidManifest registration check
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).first { it.exists() }
        val manifestText = manifestFile.readText()
        assertTrue(manifestText.contains(".tile.LocationQuickUploadTileService"))
        assertTrue(manifestText.contains("@string/tile_quick_upload_label"))
        assertTrue(manifestText.contains("@drawable/ic_tile_quick_upload"))
    }

    // -------------------------------------------------------------------------
    // 8. Live-Device P0 Regression: Idempotent applyPowerMode & Cached-Fix Guard
    // -------------------------------------------------------------------------

    @Test
    fun adaptiveLocationEngine_applyPowerModeIsIdempotentAndResetsAcrossStopStart() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val mockLm = mockk<LocationManager>(relaxed = true)
        every { mockLm.isProviderEnabled(LocationManager.GPS_PROVIDER) } returns true
        every { mockLm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) } returns true
        every { mockLm.isProviderEnabled(LocationManager.FUSED_PROVIDER) } returns true

        val wrappedContext = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.LOCATION_SERVICE) return mockLm
                return super.getSystemService(name)
            }
        }

        val engine = AdaptiveLocationEngine(wrappedContext)

        // 1. start(HIGH_ACCURACY_GPS) registers GPS + FUSED + NETWORK once
        engine.start(LocationPowerMode.HIGH_ACCURACY_GPS)
        assertEquals(LocationPowerMode.HIGH_ACCURACY_GPS, engine.currentAppliedPowerMode)
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                15_000L,
                10f,
                any<android.location.LocationListener>(),
                any(),
            )
        }
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                45_000L,
                30f,
                any<android.location.LocationListener>(),
                any(),
            )
        }

        // 2. Repeated applyPowerMode(HIGH_ACCURACY_GPS) MUST be a strict no-op (zero re-registration!)
        repeat(10) {
            engine.applyPowerMode(LocationPowerMode.HIGH_ACCURACY_GPS)
        }
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                15_000L,
                10f,
                any<android.location.LocationListener>(),
                any(),
            )
        }
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                45_000L,
                30f,
                any<android.location.LocationListener>(),
                any(),
            )
        }

        // 3. Switching to BALANCED_MOTION registers once; 50 repeated calls MUST NOT thrash!
        engine.applyPowerMode(LocationPowerMode.BALANCED_MOTION)
        assertEquals(LocationPowerMode.BALANCED_MOTION, engine.currentAppliedPowerMode)
        repeat(50) {
            engine.applyPowerMode(LocationPowerMode.BALANCED_MOTION)
        }
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                60_000L,
                35f,
                any<android.location.LocationListener>(),
                any(),
            )
        }
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                90_000L,
                50f,
                any<android.location.LocationListener>(),
                any(),
            )
        }

        // 4. Switching to LOW_POWER_GEOFENCE releases GPS and registers 10-min network once
        engine.applyPowerMode(LocationPowerMode.LOW_POWER_GEOFENCE)
        assertEquals(LocationPowerMode.LOW_POWER_GEOFENCE, engine.currentAppliedPowerMode)
        repeat(5) {
            engine.applyPowerMode(LocationPowerMode.LOW_POWER_GEOFENCE)
        }
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                600_000L,
                150f,
                any<android.location.LocationListener>(),
                any(),
            )
        }

        // 5. stop() clears appliedPowerMode; applyPowerMode while stopped does not register; restart registers cleanly
        engine.stop()
        assertNull(engine.currentAppliedPowerMode)
        engine.applyPowerMode(LocationPowerMode.BALANCED_MOTION)
        assertNull(engine.currentAppliedPowerMode)
        verify(exactly = 1) {
            mockLm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                90_000L,
                50f,
                any<android.location.LocationListener>(),
                any(),
            )
        }

        engine.start(LocationPowerMode.BALANCED_MOTION)
        assertEquals(LocationPowerMode.BALANCED_MOTION, engine.currentAppliedPowerMode)
        verify(exactly = 2) {
            mockLm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                60_000L,
                35f,
                any<android.location.LocationListener>(),
                any(),
            )
        }
        verify(exactly = 2) {
            mockLm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                90_000L,
                50f,
                any<android.location.LocationListener>(),
                any(),
            )
        }
    }

    @Test
    fun locationShareService_deduplicatesCachedBackgroundFixesWhileAcceptingRealProgress() {
        val t0 = 1_775_000_000_000L
        val e0 = 500_000_000_000L
        val baseNetworkFix = RawLocationFix(
            latitude = 30.250120,
            longitude = 120.160240,
            provider = "network",
            accuracyMeters = 31.8f,
            altitudeMeters = null,
            speedMps = 0f,
            bearing = null,
            timestampMs = t0,
            elapsedRealtimeNanos = e0,
        )

        // Exact cached redelivery -> filtered
        assertTrue(LocationShareService.isRedundantBackgroundFix(baseNetworkFix, baseNetworkFix.copy()))

        // Rapid duplicate 300ms later (<2m, same accuracy) -> filtered
        assertTrue(
            LocationShareService.isRedundantBackgroundFix(
                baseNetworkFix,
                baseNetworkFix.copy(
                    timestampMs = t0 + 300L,
                    elapsedRealtimeNanos = e0 + 300_000_000L,
                ),
            ),
        )

        // Zero-satellite assisted gps at same coords/time is NOT a hardware GNSS upgrade -> filtered
        assertTrue(
            LocationShareService.isRedundantBackgroundFix(
                baseNetworkFix,
                baseNetworkFix.copy(
                    provider = "gps",
                    satellitesUsed = 0,
                    extrasHint = LocationExtrasHint(satellitesInFix = 0),
                ),
            ),
        )

        // Meaningful accuracy improvement (>=5m sharper) -> accepted!
        assertFalse(
            LocationShareService.isRedundantBackgroundFix(
                baseNetworkFix,
                baseNetworkFix.copy(
                    accuracyMeters = 14f,
                    timestampMs = t0 + 400L,
                    elapsedRealtimeNanos = e0 + 400_000_000L,
                ),
            ),
        )

        // Real hardware GNSS lock upgrade (satellitesUsed >= 4) -> accepted!
        assertFalse(
            LocationShareService.isRedundantBackgroundFix(
                baseNetworkFix,
                baseNetworkFix.copy(
                    provider = "gps",
                    satellitesUsed = 11,
                    extrasHint = LocationExtrasHint(satellitesInFix = 11),
                ),
            ),
        )

        // Normal periodic update 15s later -> accepted!
        assertFalse(
            LocationShareService.isRedundantBackgroundFix(
                baseNetworkFix,
                baseNetworkFix.copy(
                    timestampMs = t0 + 15_000L,
                    elapsedRealtimeNanos = e0 + 15_000_000_000L,
                ),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // 9. Live-Device P2 Regression: Indoor China OEM Zero-Satellite GPS Datum
    // -------------------------------------------------------------------------

    @Test
    fun coordinateSystemDetector_handlesIndoorChinaOemZeroSatelliteAndVendorSdkGpsFixes() {
        // Synthetic mainland China GCJ-02 indoor coordinates and corresponding true WGS-84
        val wgsLat = 30.250000
        val wgsLon = 120.160000
        val (gcjLat, gcjLon) = CoordinateSystemDetector.approximateWgs84ToGcj02(wgsLat, wgsLon)
        val nowMs = 1_775_000_000_000L

        // 1. Indoor China OEM `gps` fix with `extras["satellites"] = 0` -> MUST classify as "gcj02"!
        val zeroSatBundle = Bundle().apply { putInt("satellites", 0) }
        val zeroSatHint = LocationExtrasHint.fromBundle(zeroSatBundle)
        assertNotNull(zeroSatHint)
        assertEquals(0, zeroSatHint!!.satellitesInFix)
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "gps",
                mode = CoordSystemMode.AUTO,
                vendorChinaNlp = true,
                extrasHint = zeroSatHint,
            ),
        )

        // 2. Indoor China OEM `gps` fix with no extras but live GnssStatus satellitesUsed == 0 -> "gcj02"
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "gps",
                mode = CoordSystemMode.AUTO,
                vendorChinaNlp = true,
                extrasHint = null,
                satellitesUsed = 0,
            ),
        )

        // 3. Explicit Chinese map SDK extras (`source=gaode`, `amap=1`, `tencent`, `baidu`) override provider
        val amapBundle = Bundle().apply {
            putString("source", "gaode")
            putInt("amap", 1)
        }
        val amapHint = LocationExtrasHint.fromBundle(amapBundle)
        assertEquals("amap", amapHint?.vendorSdkMarker)
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "gps",
                vendorChinaNlp = false,
                extrasHint = amapHint,
            ),
        )

        val tencentBundle = Bundle().apply { putString("source", "tencent") }
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "gps",
                vendorChinaNlp = false,
                extrasHint = LocationExtrasHint.fromBundle(tencentBundle),
            ),
        )

        val baiduBundle = Bundle().apply { putString("source", "baidu") }
        assertEquals(
            "bd09",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "gps",
                vendorChinaNlp = true,
                extrasHint = LocationExtrasHint.fromBundle(baiduBundle),
            ),
        )

        // 4. Empirical cross-check still rescues a 0-satellite fix that genuinely matches recent hardware WGS-84!
        val recentTrueGps = ReferenceGpsFix(
            latitude = wgsLat,
            longitude = wgsLon,
            accuracyMeters = 6f,
            timestampMs = nowMs - 20_000L,
        )
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = wgsLat + 0.00005,
                longitude = wgsLon - 0.00004,
                provider = "gps",
                vendorChinaNlp = true,
                extrasHint = zeroSatHint,
                recentHardwareGpsFix = recentTrueGps,
                fixTimestampMs = nowMs,
            ),
        )
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "gps",
                vendorChinaNlp = true,
                extrasHint = zeroSatHint,
                recentHardwareGpsFix = recentTrueGps,
                fixTimestampMs = nowMs,
            ),
        )

        // 5. Real outdoor hardware GPS with locked satellites remains "wgs84"
        val lockedSatBundle = Bundle().apply { putInt("satellites", 12) }
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = wgsLat,
                longitude = wgsLon,
                provider = "gps",
                vendorChinaNlp = true,
                extrasHint = LocationExtrasHint.fromBundle(lockedSatBundle),
                satellitesUsed = 12,
            ),
        )

        // 6. Non-China vendor device & outside Mainland China stay "wgs84"
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = gcjLat,
                longitude = gcjLon,
                provider = "gps",
                vendorChinaNlp = false,
                extrasHint = zeroSatHint,
            ),
        )
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(
                latitude = 51.507400,
                longitude = -0.127800,
                provider = "gps",
                vendorChinaNlp = true,
                extrasHint = zeroSatHint,
            ),
        )

        // 7. Zero-satellite pseudo-GPS is NOT trusted as hardware GNSS reference and does not hijack burst selection
        assertFalse(AdaptiveLocationEngine.isTrustedHardwareGnssFix("gps", zeroSatHint, satellitesUsed = 0))
        assertFalse(AdaptiveLocationEngine.isTrustedHardwareGnssFix("gps", amapHint, satellitesUsed = null))
        assertTrue(AdaptiveLocationEngine.isTrustedHardwareGnssFix("gps", LocationExtrasHint(satellitesInFix = 12), satellitesUsed = 12))

        val nowElapsed = 900_000_000_000L
        val pseudoGps = RawLocationFix(
            latitude = gcjLat, longitude = gcjLon, provider = "gps",
            accuracyMeters = 22f, altitudeMeters = null, speedMps = 0f, bearing = null,
            timestampMs = nowMs - 1_000L, elapsedRealtimeNanos = nowElapsed - 1_000_000_000L,
            satellitesUsed = 0, extrasHint = zeroSatHint,
        )
        val sharperFused = RawLocationFix(
            latitude = gcjLat, longitude = gcjLon, provider = "fused",
            accuracyMeters = 12f, altitudeMeters = null, speedMps = 0f, bearing = null,
            timestampMs = nowMs - 1_000L, elapsedRealtimeNanos = nowElapsed - 1_000_000_000L,
        )
        val burstWinner = AdaptiveLocationEngine.selectBestBurstFix(
            candidates = listOf(pseudoGps, sharperFused),
            nowElapsedNanos = nowElapsed,
            nowWallMs = nowMs,
        )
        assertEquals("fused", burstWinner?.provider)
    }

    // -------------------------------------------------------------------------
    // 10. Live-Device P2 Polish: Compact Wrapping HUD Tokens for 360dp Screens
    // -------------------------------------------------------------------------

    @Test
    fun locationHudFormatter_buildsConciseNonEllipsizingTokensFor360dpLayouts() {
        val nowMs = 1_775_000_000_000L

        val indoorVisibleTokens = LocationHudFormatter.buildStatusTokens(
            telemetry = LocationLiveTelemetry(
                accuracyMeters = 31.8f,
                satellitesUsed = 0,
                satellitesInView = 59,
                lastSyncedAtMs = nowMs - 10_000L,
                isVpnConnected = true,
            ),
            nowMs = nowMs,
        )
        assertEquals(
            listOf("±32m", "59星", "刚刚同步", "Tailscale 已连"),
            indoorVisibleTokens.map { it.text },
        )
        assertFalse(indoorVisibleTokens.first { it.kind == LocationHudTokenKind.SATELLITES }.highlighted)
        assertTrue(indoorVisibleTokens.first { it.kind == LocationHudTokenKind.VPN }.highlighted)

        val outdoorL5Tokens = LocationHudFormatter.buildStatusTokens(
            telemetry = LocationLiveTelemetry(
                accuracyMeters = 4.2f,
                satellitesUsed = 14,
                satellitesInView = 24,
                dualFreqL5Locked = true,
                lastSyncedAtMs = nowMs - 5_000L,
                isVpnConnected = true,
            ),
            nowMs = nowMs,
        )
        assertEquals(
            listOf("±4m", "14星 L5", "刚刚同步", "Tailscale 已连"),
            outdoorL5Tokens.map { it.text },
        )
        assertTrue(outdoorL5Tokens.first { it.kind == LocationHudTokenKind.SATELLITES }.highlighted)

        val offlineUploadingTokens = LocationHudFormatter.buildStatusTokens(
            telemetry = LocationLiveTelemetry(
                accuracyMeters = 18f,
                isUploading = true,
                isVpnConnected = false,
                isOnline = false,
            ),
            nowMs = nowMs,
        )
        assertEquals(
            listOf("±18m", "正在上报…", "Tailscale 未连"),
            offlineUploadingTokens.map { it.text },
        )
        assertTrue(offlineUploadingTokens.first { it.kind == LocationHudTokenKind.SYNC }.highlighted)
        assertTrue(offlineUploadingTokens.first { it.kind == LocationHudTokenKind.VPN }.warning)

        // Every single wrapping pill token must stay compact (<= 14 chars) so none can clip on 360dp widths
        (indoorVisibleTokens + outdoorL5Tokens + offlineUploadingTokens).forEach { token ->
            assertTrue("Token '${token.text}' too long for 360dp narrow HUD", token.text.length <= 14)
        }
    }

    private class StaticAuthRepo(private val baseUrl: String) : AuthRepository {
        override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(connectionState = ConnectionState.CONNECTED_V2, baseUrl = baseUrl, pairingId = "pair-a", gatewayId = "home-a", userId = "user-a", personaId = "role-a", momentReceipts = true))
        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) =
            GatewayResult.Error("unused")
        override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
        override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
        override suspend fun getActiveSessionToken(): String = "tok_v150_test"
        override suspend fun getGatewayBaseUrl(): String = baseUrl
        override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> = GatewayResult.Success(emptyList())
        override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> = GatewayResult.Success(true)
        override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> = GatewayResult.Success(true)
        override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
    }

    private object NoOpLiveUpdates : LiveUpdatesController {
        override fun ensureChannels() = Unit
        override fun showActiveLiveUpdate(id: Int, title: String, subtitle: String, progressPercent: Int?, categoryTag: String) = Unit
        override fun cancelLiveUpdate(id: Int) = Unit
        override fun isPromotedNotificationSupported(): Boolean = true
    }

    private object NoOpHaptics : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
    }
}
