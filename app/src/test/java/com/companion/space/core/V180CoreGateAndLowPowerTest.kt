package com.companion.space.core

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.activity.GentleRoutineDetector
import com.companion.space.core.activity.RoutineObservation
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.datastore.PersistedWifiAnchorState
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.location.AdaptiveLocationEngine
import com.companion.space.core.location.LocationPowerMode
import com.companion.space.core.location.DozeHeartbeatScheduler
import com.companion.space.core.location.GeofenceEventType
import com.companion.space.core.location.LocationShareService
import com.companion.space.core.location.MotionGeofenceEngine
import com.companion.space.core.location.MotionState
import com.companion.space.core.location.StepWakeAccumulator
import com.companion.space.core.location.ThreeTierReverseGeocoder
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.DiagnosticStatus
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.NoOpSystemPermissionChecker
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PlaceMatchPayload
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ProactiveTravelMode
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultReadResult
import com.companion.space.core.security.VaultTokens
import com.companion.space.core.signals.DeviceRouteDetector
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.core.signals.SystemContextSnapshot
import com.companion.space.core.signals.WifiAnchorDetector
import com.companion.space.core.signals.WifiAnchorSnapshot
import com.companion.space.core.signals.WifiHomeArrivalEvaluator
import com.companion.space.core.travel.AirplaneModeMonitor
import com.companion.space.core.travel.BarometerSensorMonitor
import com.companion.space.core.travel.TravelAppCategorySignal
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.core.travel.TravelEventType
import com.companion.space.core.travel.TravelMode
import com.companion.space.core.travel.TravelObservation
import com.companion.space.core.travel.TravelPhase
import com.companion.space.core.travel.TravelStateMachine
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.impl.CompanionRepositoryImpl
import com.companion.space.data.repository.impl.DiagnosticsRepositoryImpl
import com.companion.space.data.repository.impl.MomentRepositoryImpl
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V180CoreGateAndLowPowerTest {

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
    // 1. MapFeatureMode 3-mode x ServerCapability intersection & DataStore key
    // -------------------------------------------------------------------------

    @Test
    fun mapFeatureMode_persistsUnderCanonicalKey_andIntersectsWithServerMapAvailability() = runBlocking {
        assertEquals("map_feature_mode", MapFeatureMode.PREF_KEY)
        assertFalse(MapFeatureGate.computeEffectiveMapEnabled(MapFeatureMode.AUTO, serverMapAvailable = false))
        assertTrue(MapFeatureGate.computeEffectiveMapEnabled(MapFeatureMode.AUTO, serverMapAvailable = true))
        assertFalse(MapFeatureGate.computeEffectiveMapEnabled(MapFeatureMode.PURE_COMPANION, serverMapAvailable = true))
        assertFalse(MapFeatureGate.computeEffectiveMapEnabled(MapFeatureMode.PURE_COMPANION, serverMapAvailable = false))
        assertTrue(MapFeatureGate.computeEffectiveMapEnabled(MapFeatureMode.FULL_MAP, serverMapAvailable = false))
        assertTrue(MapFeatureGate.computeEffectiveMapEnabled(MapFeatureMode.FULL_MAP, serverMapAvailable = true))

        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v180_map_mode.preferences_pb") },
        )
        try {
            val store = PrivacySettingsStore(ds)
            val cache = ServerCapabilityCache()
            val gate = MapFeatureGate.createForTest(store, cache, dsScope)

            // Default is AUTO + serverMapAvailable=false -> effectiveMapEnabled=false
            assertEquals(MapFeatureMode.AUTO, store.currentSettings().mapFeatureMode)
            assertFalse(gate.currentEffectiveMapEnabled())

            // Server advertises map available -> AUTO resolves to true
            val url = "http://192.168.1.50:6322"
            cache.setActiveServer(url)
            cache.markMapAvailability(url, true)
            assertTrue(gate.currentEffectiveMapEnabled(url))

            // User chooses PURE_COMPANION -> forced false even when server has map
            gate.setMapFeatureMode(MapFeatureMode.PURE_COMPANION)
            assertEquals(MapFeatureMode.PURE_COMPANION, store.currentSettings().mapFeatureMode)
            assertFalse(gate.currentEffectiveMapEnabled(url))

            // User chooses FULL_MAP -> forced true even when server lacks map
            cache.markMapAvailability(url, false)
            gate.setMapFeatureMode(MapFeatureMode.FULL_MAP)
            assertTrue(gate.currentEffectiveMapEnabled(url))
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun gatewayStatusDeserialization_supportsBothBooleanAndObjectCapabilitiesMap() {
        // S3 enhanced payload with capabilities.map as object {"available": false}
        val s3Json = """
            {
              "api_version": "2.0",
              "paired": true,
              "map": {"available": false, "installed": false, "running": false},
              "capabilities": {
                "life_signals": true,
                "moment": true,
                "qr_pairing": true,
                "travel": true,
                "map": {"available": false}
              }
            }
        """.trimIndent()
        val s3Status = json.decodeFromString(GatewayStatusData.serializer(), s3Json)
        assertFalse(s3Status.map.available)
        assertFalse(s3Status.capabilities.map)
        assertEquals(true, s3Status.capabilities.lifeSignals)
        assertEquals(true, s3Status.capabilities.qrPairing)
        assertTrue(s3Status.capabilities.moment)

        val cache = ServerCapabilityCache()
        val s3Caps = cache.updateFromStatus("http://192.168.1.20:6322", s3Status)
        assertFalse(s3Caps.mapAvailable)
        assertTrue(s3Caps.lifeSignalsSupported)
        assertTrue(s3Caps.momentSupported)
        assertTrue(s3Caps.qrPairingSupported)
        assertTrue(s3Caps.travelEventsSupported)

        // Legacy v1.7.0 / full-map payload with capabilities.map as boolean true
        val fullMapJson = """
            {
              "api_version": "2.0",
              "paired": true,
              "map": {"available": true},
              "capabilities": {"map": true, "presence": true, "moment": true}
            }
        """.trimIndent()
        val fullStatus = json.decodeFromString(GatewayStatusData.serializer(), fullMapJson)
        assertTrue(fullStatus.map.available)
        assertTrue(fullStatus.capabilities.map)
        val fullCaps = cache.updateFromStatus("http://192.168.1.21:6322", fullStatus)
        assertTrue(fullCaps.mapAvailable)
    }

    // -------------------------------------------------------------------------
    // 2. Zero `/map/*` requests in map-free mode across Repo, Diagnostics, Avatar, Geocoder
    // -------------------------------------------------------------------------

    @Test
    fun mapFreeMode_emitsZeroMapRequestsAcrossCompanionRepoDiagnosticsAvatarAndGeocoder() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v180_zero_map.preferences_pb") },
        )
        val server = MockWebServer()
        val requestedPaths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requestedPaths += path
                return when {
                    path.startsWith("/health") -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"api_version":"1.0","service":"private_companion"}}""",
                    )
                    path.startsWith("/status") -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"api_version":"1.0","paired":true,"map":{"available":false},"capabilities":{"map":false}}}""",
                    )
                    path.startsWith("/persona") -> MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"bot_name":"林晚"}""",
                    )
                    path.startsWith("/avatar") -> MockResponse().setResponseCode(404).setBody("""{"ok":false}""")
                    else -> MockResponse().setResponseCode(404).setBody("""{"ok":false}""")
                }
            }
        }
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val store = PrivacySettingsStore(ds)
            store.update { it.copy(gatewayBaseUrl = baseUrl, mapFeatureMode = MapFeatureMode.AUTO) }

            val capCache = ServerCapabilityCache()
            val gate = MapFeatureGate.createForTest(store, capCache, dsScope)
            val okHttp = OkHttpClient()
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO, capCache)
            val authRepo = StaticTestAuthRepo(baseUrl = baseUrl, initialToken = "sess_s1_tok")
            val avatarSyncer = CompanionAvatarSyncer(context, okHttp, json)
            val companionRepo = CompanionRepositoryImpl(
                context = context,
                authRepository = authRepo,
                privacySettingsStore = store,
                apiClient = apiClient,
                eventsSocket = CompanionEventsSocket(okHttp, json, IoHostValidator()),
                hostValidator = IoHostValidator(),
                networkReconnectMonitor = NetworkReconnectMonitor(context),
                hapticFeedbackEngine = NoOpHapticEngine,
                avatarSyncer = avatarSyncer,
                okHttpClient = okHttp,
                serverCapabilityCache = capCache,
                mapFeatureGate = gate,
            )

            // 1. CompanionRepositoryImpl.refreshAll() twice -> ZERO /map/* calls!
            val r1 = companionRepo.refreshAll()
            assertTrue("Expected refreshAll success on S1, got $r1", r1 is GatewayResult.Success)
            val r2 = companionRepo.refreshAll()
            assertTrue(r2 is GatewayResult.Success)
            assertFalse(companionRepo.serverMapAvailable.value)
            assertFalse(gate.currentEffectiveMapEnabled(baseUrl))

            // 2. DiagnosticsRepositoryImpl skips /map/health with SKIPPED and 0 network calls!
            val mockVault = mockk<ResilientTokenVault>(relaxed = true)
            coEvery { mockVault.readTokens(any()) } returns VaultReadResult.Success(VaultTokens(sessionToken = "sess_s1_tok"))
            val mockHc = mockk<HealthConnectBridge>(relaxed = true)
            coEvery { mockHc.isAvailable() } returns false
            val diagnosticsRepo = DiagnosticsRepositoryImpl(
                context = context,
                privacySettingsStore = store,
                authRepository = authRepo,
                tokenVault = mockVault,
                apiClient = apiClient,
                hostValidator = IoHostValidator(),
                networkReconnectMonitor = NetworkReconnectMonitor(context),
                systemPermissionChecker = NoOpSystemPermissionChecker,
                healthConnectBridge = mockHc,
                serverCapabilityCache = capCache,
            )
            val diagItems = diagnosticsRepo.runFullChainHealthCheck()
            assertFalse(diagItems.single { it.id == "dns_policy" }.detail.contains("DNS"))
            assertTrue(diagItems.single { it.id == "realtime_connection" }.status != DiagnosticStatus.PASS)
            val mapDiag = diagItems.firstOrNull { it.id == "map_companion" }
            assertNotNull(mapDiag)
            assertEquals(DiagnosticStatus.SKIPPED, mapDiag!!.status)

            // 3. CompanionAvatarSyncer never hits /persona/avatar or /map/api/avatar/image, and caches /avatar 404!
            avatarSyncer.bindPairing("isolated-avatar-owner")
            avatarSyncer.syncAndCacheAvatar(baseUrl, "sess_s1_tok", "")
            val avatarHitsBefore = requestedPaths.count { it == "/avatar" }
            avatarSyncer.syncAndCacheAvatar(baseUrl, "sess_s1_tok", "")
            val avatarHitsAfter = requestedPaths.count { it == "/avatar" }
            assertTrue("The confirmed owner must have tried the endpoint", avatarHitsBefore > 0)
            assertEquals("Cached /avatar 404 must not be re-polled for same server", avatarHitsBefore, avatarHitsAfter)

            // 4. Production ThreeTierReverseGeocoder never hits /map/api/geo/reverse!
            val prodGeocoder = ThreeTierReverseGeocoder(context, okHttp, json)
            prodGeocoder.resolve(
                latitude = 31.2304,
                longitude = 121.4737,
                gatewayBaseUrl = baseUrl,
                bearerToken = "sess_s1_tok",
                savedPlaces = listOf(SavedPlace(1L, "小窝", "home", 31.2304, 121.4737, 150f)),
            )

            // Assert ZERO /map/* requests and ZERO /persona/avatar requests across the entire run!
            val mapHits = requestedPaths.filter { it.startsWith("/map") }
            assertTrue("Expected ZERO /map/* requests in map-free mode, got $mapHits", mapHits.isEmpty())
            assertTrue(
                "Expected ZERO /persona/avatar requests, got $requestedPaths",
                requestedPaths.none { it.startsWith("/persona/avatar") },
            )
            assertTrue(
                "Expected ZERO /map/api/geo/reverse requests, got $requestedPaths",
                requestedPaths.none { it.contains("/geo/reverse") },
            )
        } finally {
            dsScope.cancel()
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 3. S1 404 per-server capability caching + Moment local-only fallback + Server switch reset
    // -------------------------------------------------------------------------

    @Test
    fun s1FourOhFourDegradation_cachesPerServerUrl_returnsSavedLocalOnlyMoment_andResetsOnServerSwitch() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v180_s1_s3.preferences_pb") },
        )

        val s1Server = MockWebServer()
        val s1Hits = CopyOnWriteArrayList<String>()
        s1Server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                s1Hits += request.path.orEmpty()
                return MockResponse().setResponseCode(404).setBody("""{"ok":false,"message":"not found"}""")
            }
        }
        s1Server.start()

        val s3Server = MockWebServer()
        val s3Hits = CopyOnWriteArrayList<String>()
        s3Server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                s3Hits += path
                return when {
                    path.startsWith("/device/life-signals") -> MockResponse().setResponseCode(200)
                        .setBody("""{"ok":true,"data":{"accepted":true,"count":1}}""")
                    path.startsWith("/travel/event") -> MockResponse().setResponseCode(200)
                        .setBody("""{"ok":true,"data":{"accepted":true,"event_id":"utrv_s3_1"}}""")
                    path.startsWith("/moment") -> MockResponse().setResponseCode(200)
                        .setBody("""{"ok":true,"data":{"moment_id":"mom_s3_1","kind":"text","delivered_to_chat":true,"pinned_to_map":false}}""")
                    else -> MockResponse().setResponseCode(200).setBody("""{"ok":true}""")
                }
            }
        }
        s3Server.start()

        try {
            val s1Url = s1Server.url("/").toString().trimEnd('/')
            val s3Url = s3Server.url("/").toString().trimEnd('/')
            val capCache = ServerCapabilityCache()
            val api = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO, capCache)
            val store = PrivacySettingsStore(ds)
            val gate = MapFeatureGate.createForTest(store, capCache, dsScope)

            val lifeReq = LifeSignalBatchRequest(capturedAt = 1_780_000_000.0)
            val travelReq = TravelEventUploadRequest(eventId = "utrv_s1_1", eventType = "arrived_home", occurredAt = 1_780_000_000.0)
            val momentReq = MomentUploadRequest(kind = "text", caption = "今晚晚霞好美", capturedAt = 1_780_000_000.0, pinToMap = true)

            // --- Server 1 (S1 pure upstream returning 404) ---
            capCache.setActiveServer(s1Url)
            val ls1 = api.uploadLifeSignals(s1Url, "tok", lifeReq)
            assertTrue(ls1 is GatewayResult.Success && ls1.data.serverUnsupported)
            val tr1 = api.uploadTravelEvent(s1Url, "tok", travelReq)
            assertTrue(tr1 is GatewayResult.Success && tr1.data.serverUnsupported)

            val authRepo = StaticTestAuthRepo(baseUrl = s1Url, initialToken = "tok")
            val momentRepo = MomentRepositoryImpl(authRepo, api, db.momentHistoryDao(), gate, store, mockk(), context)
            val mom1 = momentRepo.sendMoment(momentReq)
            assertTrue("Moment 404 must degrade to local-only Success, got $mom1", mom1 is GatewayResult.Success)
            val mom1Data = (mom1 as GatewayResult.Success).data
            assertTrue(mom1Data.unsupportedOnServer)
            assertTrue(mom1Data.savedLocalOnly)
            assertTrue(mom1Data.isSavedLocalOnly)
            assertFalse(mom1Data.pinnedToMap)
            assertEquals("Local moment history must be saved on S1 fallback", 1, db.momentHistoryDao().getRecentCountForTest())

            val s1CountAfterFirst = s1Hits.size
            assertEquals(3, s1CountAfterFirst)

            // Repeat calls to S1 -> ZERO additional network requests!
            val ls2 = api.uploadLifeSignals(s1Url, "tok", lifeReq)
            val tr2 = api.uploadTravelEvent(s1Url, "tok", travelReq)
            val mom2 = momentRepo.sendMoment(momentReq)
            assertTrue(ls2 is GatewayResult.Success && ls2.data.serverUnsupported)
            assertTrue(tr2 is GatewayResult.Success && tr2.data.serverUnsupported)
            assertTrue(mom2 is GatewayResult.Success && mom2.data.isSavedLocalOnly)
            assertEquals("Cached S1 404s MUST suppress all repeat HTTP calls", s1CountAfterFirst, s1Hits.size)

            // --- Switch to Server 2 (S3 enhanced) -> auto re-probe succeeds! ---
            capCache.setActiveServer(s3Url)
            authRepo.baseUrl = s3Url
            val lsS3 = api.uploadLifeSignals(s3Url, "tok", lifeReq)
            val trS3 = api.uploadTravelEvent(s3Url, "tok", travelReq.copy(eventId = "utrv_s3_1"))
            val momS3 = momentRepo.sendMoment(momentReq)
            assertTrue(lsS3 is GatewayResult.Success && lsS3.data.accepted && !lsS3.data.serverUnsupported)
            assertTrue(trS3 is GatewayResult.Success && trS3.data.accepted && !trS3.data.serverUnsupported)
            assertTrue(momS3 is GatewayResult.Success && momS3.data.deliveredToChat && !momS3.data.unsupportedOnServer)
            assertEquals(3, s3Hits.size)

            // Explicit resetForServer(s1Url) re-enables probing for S1
            capCache.resetForServer(s1Url)
            assertTrue(capCache.get(s1Url).lifeSignalsSupported)
            assertTrue(capCache.get(s1Url).momentSupported)
        } finally {
            dsScope.cancel()
            s1Server.shutdown()
            s3Server.shutdown()
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 4. P0 #1: WifiAnchorDetector cold-start never false-reports arrived_home
    //           + TravelStateMachine.onWifiHomeArrived() unified 30m dedup
    // -------------------------------------------------------------------------

    @Test
    fun wifiAnchorColdStartAndFlap_neverFalseReportsArrivedHome_andUnifiesDedupWithTravelStateMachine() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v180_wifi_anchor.preferences_pb") },
        )
        try {
            val store = PrivacySettingsStore(ds)
            val t0 = 1_785_000_000_000L

            // 1. Fresh cold start while already at home -> baseline seed ONLY, zero arrival!
            val eval1 = WifiHomeArrivalEvaluator()
            val coldHome = eval1.evaluateSample(nextAnchor = "home", nowMs = t0)
            assertFalse("Cold-start at home MUST NOT trigger arrived_home", coldHome.shouldScheduleHomeArrival)
            assertEquals("home", coldHome.persistedAnchor)
            store.saveWifiAnchorState(PersistedWifiAnchorState(coldHome.persistedAnchor, coldHome.persistedLeftHomeAtMs))

            // 2. Simulate process kill & restart while still at home -> hydrate persisted "home", zero arrival!
            val restored = store.readWifiAnchorState()
            assertEquals("home", restored.lastConfirmedAnchor)
            val evalAfterKill = WifiHomeArrivalEvaluator()
            evalAfterKill.hydrate(restored)
            val restartHome = evalAfterKill.evaluateSample(nextAnchor = "home", nowMs = t0 + 60_000L)
            assertFalse("Restart while at home MUST NOT trigger arrived_home", restartHome.shouldScheduleHomeArrival)

            // 3. Brief router flap (3 min away < 10 min) -> zero false arrival!
            evalAfterKill.evaluateSample(nextAnchor = null, nowMs = t0 + 120_000L)
            val flapReturn = evalAfterKill.evaluateSample(nextAnchor = "home", nowMs = t0 + 300_000L)
            assertFalse("Brief 3-min Wi-Fi flap MUST NOT trigger arrived_home", flapReturn.shouldScheduleHomeArrival)

            // 4. Genuine outing away for 25 min -> return home -> schedules arrived_home!
            evalAfterKill.evaluateSample(nextAnchor = null, nowMs = t0 + 400_000L)
            val genuineReturn = evalAfterKill.evaluateSample(nextAnchor = "home", nowMs = t0 + 400_000L + 25L * 60_000L)
            assertTrue("Return home after >= 10 min away MUST trigger arrived_home", genuineReturn.shouldScheduleHomeArrival)
            evalAfterKill.confirmHomeArrived()
            assertTrue(evalAfterKill.isHomeConfirmed())

            // 5. TravelStateMachine unified dedup between Wi-Fi and GPS arrived_home (30m cooldown)
            val sm = TravelStateMachine()
            val homePlace = SavedPlace(1L, "小窝", "home", 31.2304, 121.4737, 150f)
            // Depart home first
            sm.evaluate(
                TravelObservation(
                    latitude = 31.2400,
                    longitude = 121.4800,
                    speedMps = 12.0,
                    timestampMs = t0,
                    motionState = MotionState.DRIVING,
                    geofenceEvent = GeofenceEventType.EXIT,
                    savedPlaces = listOf(homePlace),
                ),
            )
            // Wi-Fi detects arrival at home first -> emits exactly 1 arrived_home with source="wifi_anchor"
            val wifiStep = sm.onWifiHomeArrived(
                timestampMs = t0 + 20L * 60_000L,
                modeHint = TravelMode.CAR,
                homePlaceName = "小窝",
                reactionMode = TravelReactionMode.ACTIVE,
            )
            assertEquals(1, wifiStep.emittedEvents.size)
            assertEquals(TravelEventType.ARRIVED_HOME.wireValue, wifiStep.emittedEvents.single().eventType)
            assertEquals("wifi_anchor", wifiStep.emittedEvents.single().source)
            assertEquals(TravelPhase.IDLE, wifiStep.phase)

            // GPS geofence enters home 1 minute later -> MUST NOT duplicate arrived_home!
            val gpsDupStep = sm.evaluate(
                TravelObservation(
                    latitude = homePlace.latitude,
                    longitude = homePlace.longitude,
                    speedMps = 0.0,
                    timestampMs = t0 + 21L * 60_000L,
                    motionState = MotionState.STATIONARY,
                    geofenceEvent = GeofenceEventType.ENTER,
                    matchedPlace = PlaceMatchPayload(id = "1", matched = true, name = "小窝", kind = "home"),
                    savedPlaces = listOf(homePlace),
                ),
            )
            assertTrue("GPS arrival after Wi-Fi arrival must be deduplicated", gpsDupStep.emittedEvents.isEmpty())

            // Reverse order: GPS arrives first, then Wi-Fi connects 2 minutes later -> MUST NOT duplicate!
            val smReverse = TravelStateMachine()
            smReverse.evaluate(
                TravelObservation(
                    latitude = 31.2400,
                    longitude = 121.4800,
                    speedMps = 12.0,
                    timestampMs = t0,
                    motionState = MotionState.DRIVING,
                    geofenceEvent = GeofenceEventType.EXIT,
                    savedPlaces = listOf(homePlace),
                ),
            )
            val gpsFirst = smReverse.evaluate(
                TravelObservation(
                    latitude = homePlace.latitude,
                    longitude = homePlace.longitude,
                    speedMps = 0.0,
                    timestampMs = t0 + 20L * 60_000L,
                    motionState = MotionState.STATIONARY,
                    geofenceEvent = GeofenceEventType.ENTER,
                    matchedPlace = PlaceMatchPayload(id = "1", matched = true, name = "小窝", kind = "home"),
                    savedPlaces = listOf(homePlace),
                ),
            )
            assertEquals(1, gpsFirst.emittedEvents.size)
            val wifiSecond = smReverse.onWifiHomeArrived(timestampMs = t0 + 22L * 60_000L)
            assertTrue("Wi-Fi arrival within 30m of GPS arrival must be deduplicated", wifiSecond.emittedEvents.isEmpty())
        } finally {
            dsScope.cancel()
        }
    }

    // -------------------------------------------------------------------------
    // 5. P0 #2: SystemContextSignalManager 401 auto-refresh retry
    // -------------------------------------------------------------------------

    @Test
    fun systemContextSignalManager_autoRetriesWithRefreshedTokenOnHttp401() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v180_sys_401.preferences_pb") },
        )
        val server = MockWebServer()
        val receivedAuthHeaders = CopyOnWriteArrayList<String>()
        val callCounter = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                receivedAuthHeaders += request.getHeader("Authorization").orEmpty()
                return if (callCounter.incrementAndGet() == 1) {
                    MockResponse().setResponseCode(401).setBody("""{"ok":false,"message":"token expired"}""")
                } else {
                    MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"accepted":true,"count":1}}""")
                }
            }
        }
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val store = PrivacySettingsStore(ds)
            store.update { it.copy(systemContextSignalsEnabled = true, gatewayBaseUrl = baseUrl) }

            val authRepo = StaticTestAuthRepo(
                baseUrl = baseUrl,
                initialToken = "expired_tok",
                refreshedToken = "fresh_tok",
            )
            val api = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO, ServerCapabilityCache())
            val monitor = NetworkReconnectMonitor(context)
            val coordinator = TravelCompanionCoordinator(
                privacySettingsStore = store,
                authRepository = authRepo,
                apiClient = api,
                pendingTravelEventDao = db.pendingTravelEventDao(),
                barometerSensorMonitor = BarometerSensorMonitor(context),
                airplaneModeMonitor = AirplaneModeMonitor(context),
                networkReconnectMonitor = monitor,
                liveUpdatesController = NoOpLiveUpdatesCtrl,
                hapticFeedbackEngine = NoOpHapticEngine,
                travelAppCategorySignal = TravelAppCategorySignal(),
                json = json,
            )
            val manager = SystemContextSignalManager(
                context = context,
                privacySettingsStore = store,
                authRepository = authRepo,
                apiClient = api,
                wifiAnchorDetector = WifiAnchorDetector(context, store),
                deviceRouteDetector = DeviceRouteDetector(context),
                travelAppCategorySignal = TravelAppCategorySignal(),
                travelCompanionCoordinator = coordinator,
            )

            val snap = SystemContextSnapshot(
                wifi = WifiAnchorSnapshot(isWifiConnected = true, currentSsid = "Home5G", matchedAnchor = "home"),
                updatedAtMs = 1_785_100_000_000L,
            )
            val result = manager.pushSystemContextNow(
                forcePush = true,
                snapshotOverride = snap,
                nowMs = 1_785_100_000_000L,
            )
            assertTrue("Expected Success after 401 refresh retry, got $result", result is GatewayResult.Success)
            assertEquals(1, authRepo.refreshCallCount.get())
            assertEquals(listOf("Bearer expired_tok", "Bearer fresh_tok"), receivedAuthHeaders)
            assertNull(manager.pushSystemContextNow(
                forcePush = true,
                snapshotOverride = snap,
                nowMs = snap.updatedAtMs + 7_200_001L,
            ))
            assertEquals(2, callCounter.get())
        } finally {
            dsScope.cancel()
            server.shutdown()
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 6. P0 #3: GentleRoutineDetector unlocks bedtime with GPS OFF or Home Wi-Fi
    // -------------------------------------------------------------------------

    @Test
    fun gentleRoutineDetector_triggersBedtimeWhenGpsOffOrOnHomeWifiEvenWithSavedHomePlace() {
        val detector = GentleRoutineDetector()
        val nightMs = 1_785_200_000_000L

        // GPS ON, saved home exists, NOT inside geofence, NOT on Home Wi-Fi -> blocked (away from home)
        val away = detector.evaluate(
            enabled = true,
            observation = RoutineObservation(
                hourOfDay = 23,
                isInsideHomeGeofence = false,
                isCharging = true,
                isScreenOn = false,
                isDeviceUnlocked = false,
                screenOffDurationMs = 25L * 60_000L,
                nowMs = nightMs,
                hasSavedHomePlace = true,
                isOnHomeWifi = false,
                locationSharingEnabled = true,
            ),
        )
        assertNull(away)

        // Saved home exists, GPS sharing OFF (pure companion mode!) -> bedtime_likely triggers!
        detector.reset()
        val gpsOffBedtime = detector.evaluate(
            enabled = true,
            observation = RoutineObservation(
                hourOfDay = 23,
                isInsideHomeGeofence = false,
                isCharging = true,
                isScreenOn = false,
                isDeviceUnlocked = false,
                screenOffDurationMs = 25L * 60_000L,
                nowMs = nightMs,
                hasSavedHomePlace = true,
                isOnHomeWifi = false,
                locationSharingEnabled = false,
            ),
        )
        assertEquals(GentleRoutineDetector.SIGNAL_BEDTIME_LIKELY, gpsOffBedtime)

        // Saved home exists, GPS ON but indoor fix missed, connected to Home Wi-Fi -> bedtime_likely triggers!
        detector.reset()
        val homeWifiBedtime = detector.evaluate(
            enabled = true,
            observation = RoutineObservation(
                hourOfDay = 23,
                isInsideHomeGeofence = false,
                isCharging = true,
                isScreenOn = false,
                isDeviceUnlocked = false,
                screenOffDurationMs = 25L * 60_000L,
                nowMs = nightMs,
                hasSavedHomePlace = true,
                isOnHomeWifi = true,
                locationSharingEnabled = true,
            ),
        )
        assertEquals(GentleRoutineDetector.SIGNAL_BEDTIME_LIKELY, homeWifiBedtime)
    }

    // -------------------------------------------------------------------------
    // 7. P1 #6-#8: Home/Work Wi-Fi GNSS Burst iron gate, 20-step/15s threshold,
    //    screen-off backoff, Doze alarm removal, lazy signal monitoring,
    //    screen status throttle, and unified travel mode migration
    // -------------------------------------------------------------------------

    @Test
    fun lowPowerEngine_enforcesWifiAnchorGnssGate_20StepThreshold_backoff_dozeCleanup_andUnifiedTravelMode() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Home/Work Wi-Fi iron gate suppresses background GNSS bursts & wakes
        assertTrue(AdaptiveLocationEngine.shouldSuppressGnssBurstForWifiAnchor("home", isManualUserAction = false))
        assertTrue(AdaptiveLocationEngine.shouldSuppressGnssBurstForWifiAnchor("work", isManualUserAction = false))
        assertFalse(AdaptiveLocationEngine.shouldSuppressGnssBurstForWifiAnchor("other", isManualUserAction = false))
        assertFalse(AdaptiveLocationEngine.shouldSuppressGnssBurstForWifiAnchor(null, isManualUserAction = false))
        assertFalse(AdaptiveLocationEngine.shouldSuppressGnssBurstForWifiAnchor("home", isManualUserAction = true))

        assertFalse(AdaptiveLocationEngine.shouldAllowMotionWake("home", stepsIn15s = 30, isSignificantMotionTrigger = true))
        assertFalse(AdaptiveLocationEngine.shouldAllowMotionWake("work", stepsIn15s = 30, isSignificantMotionTrigger = false))
        assertFalse(AdaptiveLocationEngine.shouldAllowMotionWake("other", stepsIn15s = 19, isSignificantMotionTrigger = false))
        assertTrue(AdaptiveLocationEngine.shouldAllowMotionWake("other", stepsIn15s = 20, isSignificantMotionTrigger = false))

        // Live AdaptiveLocationEngine returns null immediately for background burst when on Home Wi-Fi
        val engine = AdaptiveLocationEngine(context)
        engine.setWifiAnchorOverrideForTest("home")
        assertTrue(engine.isAnchoredAtHomeOrWorkWifi())
        for (next in LocationPowerMode.entries) {
            engine.applyPowerMode(next)
            assertEquals(LocationPowerMode.LOW_POWER_GEOFENCE, engine.powerMode.value)
        }
        assertNull(engine.requestBackgroundHighPrecisionBurstFix())
        assertEquals(46_000L, com.companion.space.core.location.sensorSampleTimeMs(6_000_000_000, 10_000_000_000, 50_000))
        assertNull(com.companion.space.core.location.sensorSampleTimeMs(1L, 20_000_000_000L, 60_000L))

        // 2. StepWakeAccumulator requires >= 20 steps within 15 seconds (1 step or 19 steps never wakes!)
        val acc = StepWakeAccumulator()
        val t0 = 1_000_000L
        for (i in 0 until 19) {
            assertFalse("Step #${i + 1} (<20) must NOT wake GPS", acc.recordStep(t0 + i * 500L))
        }
        assertTrue("20th step within 15s MUST wake GPS", acc.recordStep(t0 + 19 * 500L))
        // Steps spread across > 15s prune older steps and do NOT trigger false wake
        for (i in 0 until 15) {
            assertFalse(acc.recordStep(t0 + 50_000L + i * 1_500L))
        }

        // 3. Screen-off polling backoff (6–10 minutes) & permissionless adaptive Doze pulse (28m day / 45m night)
        assertEquals(6L * 60_000L, LocationShareService.resolvePiggybackIntervalMs(isScreenInteractive = false, isAnchoredAtHomeOrWork = false))
        assertEquals(10L * 60_000L, LocationShareService.resolvePiggybackIntervalMs(isScreenInteractive = false, isAnchoredAtHomeOrWork = true))
        assertEquals(60_000L, LocationShareService.resolvePiggybackIntervalMs(isScreenInteractive = true, isAnchoredAtHomeOrWork = false))
        assertTrue(DozeHeartbeatScheduler(context).isDozeBreakingAlarmEnabled())
        assertEquals(DozeHeartbeatScheduler.DAYTIME_DOZE_PULSE_INTERVAL_MS, DozeHeartbeatScheduler.resolveDozePulseIntervalMs(localHour = 14))
        assertEquals(DozeHeartbeatScheduler.NIGHT_DOZE_PULSE_INTERVAL_MS, DozeHeartbeatScheduler.resolveDozePulseIntervalMs(localHour = 3))
        assertEquals(com.companion.space.core.location.LocationPowerMode.BALANCED_MOTION, MotionGeofenceEngine().onSustainedStepWakeTriggered())

        // 4. DeviceContextSyncManager routine screen toggle throttled to 6 min (5–10m)
        assertFalse(
            DeviceContextSyncManager.shouldUploadDeviceStatus(
                force = false,
                fullSignature = "background|false|false|true|80",
                lastFullSignature = "background|false|false|false|80",
                criticalSignature = "background|false|false",
                lastCriticalSignature = "background|false|false",
                elapsedSinceLastUploadMs = 60_000L,
                hasUploadedBefore = true,
            ),
        )
        assertTrue(
            DeviceContextSyncManager.shouldUploadDeviceStatus(
                force = false,
                fullSignature = "background|false|false|true|80",
                lastFullSignature = "background|false|false|false|80",
                criticalSignature = "background|false|false",
                lastCriticalSignature = "background|false|false",
                elapsedSinceLastUploadMs = DeviceContextSyncManager.ROUTINE_SCREEN_STATUS_THROTTLE_MS,
                hasUploadedBefore = true,
            ),
        )
        // Critical charging transition passes after 5s debounce
        assertTrue(
            DeviceContextSyncManager.shouldUploadDeviceStatus(
                force = false,
                fullSignature = "background|true|false|false|80",
                lastFullSignature = "background|false|false|false|80",
                criticalSignature = "background|true|false",
                lastCriticalSignature = "background|false|false",
                elapsedSinceLastUploadMs = 6_000L,
                hasUploadedBefore = true,
            ),
        )

        // 5. Lazy monitoring policy: default OFF unregisters OS listeners
        assertFalse(SystemContextSignalManager.shouldKeepWifiAnchorActive(PrivacySettings()))
        assertTrue(SystemContextSignalManager.shouldKeepWifiAnchorActive(PrivacySettings(systemContextSignalsEnabled = true)))
        assertTrue(
            SystemContextSignalManager.shouldKeepWifiAnchorActive(
                PrivacySettings(homeWifiAnchorHash = "h", gentleRoutineEnabled = true),
            ),
        )

        // 6. Unified travel reaction / proactive mode migration & bidirectional sync
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val legacyDs = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v180_legacy_travel.preferences_pb") },
        )
        try {
            // Simulate v1.7.0 install that only wrote legacy proactive_travel_mode = WARM_CHECK_IN
            legacyDs.edit { prefs ->
                prefs[stringPreferencesKey("proactive_travel_mode")] = ProactiveTravelMode.WARM_CHECK_IN.name
            }
            val store = PrivacySettingsStore(legacyDs)
            val migrated = store.currentSettings()
            assertEquals(TravelReactionMode.ACTIVE, migrated.travelReactionMode)
            assertEquals(ProactiveTravelMode.WARM_CHECK_IN, migrated.proactiveTravelMode)

            // Switching travelReactionMode to SILENT syncs proactiveTravelMode -> MINIMAL_QUIET
            store.update { it.copy(travelReactionMode = TravelReactionMode.SILENT) }
            val silentState = store.currentSettings()
            assertEquals(TravelReactionMode.SILENT, silentState.travelReactionMode)
            assertEquals(ProactiveTravelMode.MINIMAL_QUIET, silentState.proactiveTravelMode)

            // Switching proactiveTravelMode to WARM_CHECK_IN syncs travelReactionMode -> ACTIVE
            store.update { it.copy(proactiveTravelMode = ProactiveTravelMode.WARM_CHECK_IN) }
            val warmState = store.currentSettings()
            assertEquals(TravelReactionMode.ACTIVE, warmState.travelReactionMode)
            assertEquals(ProactiveTravelMode.WARM_CHECK_IN, warmState.proactiveTravelMode)
        } finally {
            dsScope.cancel()
        }
    }

    private suspend fun com.companion.space.core.database.MomentHistoryDao.getRecentCountForTest(): Int =
        observeRecent(limit = 10).first().size

    private class StaticTestAuthRepo(
        @Volatile var baseUrl: String,
        initialToken: String,
        private val refreshedToken: String = "refreshed_tok",
    ) : AuthRepository {
        @Volatile
        private var currentToken: String = initialToken
        val refreshCallCount = AtomicInteger(0)

        override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(baseUrl = baseUrl))
        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) =
            GatewayResult.Error("unused")
        override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
        override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> {
            refreshCallCount.incrementAndGet()
            currentToken = refreshedToken
            return GatewayResult.Success(AuthSessionData(sessionToken = refreshedToken))
        }
        override suspend fun getActiveSessionToken(): String = currentToken
        override suspend fun getGatewayBaseUrl(): String = baseUrl
        override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> =
            GatewayResult.Success(emptyList())
        override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> = GatewayResult.Success(true)
        override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> = GatewayResult.Success(true)
        override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
    }

    private object NoOpHapticEngine : HapticFeedbackEngine {
        override fun perform(emotion: HapticEmotion) = Unit
    }

    private object NoOpLiveUpdatesCtrl : LiveUpdatesController {
        override fun ensureChannels() = Unit
        override fun showActiveLiveUpdate(
            id: Int,
            title: String,
            subtitle: String,
            progressPercent: Int?,
            categoryTag: String,
        ) = Unit
        override fun cancelLiveUpdate(id: Int) = Unit
        override fun isPromotedNotificationSupported(): Boolean = false
    }
}
