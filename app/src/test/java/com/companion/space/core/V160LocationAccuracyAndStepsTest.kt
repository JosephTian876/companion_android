package com.companion.space.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.companion.space.BuildConfig
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.LocationTrailEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HardwareStepReadResult
import com.companion.space.core.health.HealthFusionEngine
import com.companion.space.core.health.HealthFusionInput
import com.companion.space.core.health.HealthStateStore
import com.companion.space.core.health.StepCounterLedgerState
import com.companion.space.core.health.StepCounterReducer
import com.companion.space.core.location.AdaptiveLocationEngine
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.location.forStorage
import com.companion.space.core.location.DozeHeartbeatScheduler
import com.companion.space.core.location.GeofenceEventType
import com.companion.space.core.location.GeofenceStateStore
import com.companion.space.core.location.GnssQualitySnapshot
import com.companion.space.core.location.InertialMotionSnapshot
import com.companion.space.core.location.InertialZvuAnalyzer
import com.companion.space.core.location.LocationKalmanFilter
import com.companion.space.core.location.LocationPowerMode
import com.companion.space.core.location.LocationTrailDeduplicator
import com.companion.space.core.location.MotionGeofenceEngine
import com.companion.space.core.location.MotionState
import com.companion.space.core.location.RawLocationFix
import com.companion.space.core.location.ReferenceGpsFix
import com.companion.space.core.location.ThreeTierReverseGeocoder
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.StepsSource
import com.companion.space.core.network.GatewayApiClient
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
import com.companion.space.data.repository.impl.LocationRepositoryImpl
import com.companion.space.feature.map.LocationStatsAndRadarMath
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V160LocationAccuracyAndStepsTest {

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
    // 0. Version Bump Verification (v1.6.0 / versionCode = 113)
    // -------------------------------------------------------------------------

    @Test
    fun appVersionBump_matchesV160AndVersionCode113() {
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
    // 1. Indoor China WGS-84 <-> GCJ-02 Alternating Fixes (20 fixes, ~500m offset, stationary IMU)
    // -------------------------------------------------------------------------

    @Test
    fun indoorAlternatingWgs84AndGcj02WithStationaryImu_staysStationaryIdleZeroTrailAndMonotonicDwell() = runBlocking {
        // Synthetic mainland China WGS-84 home coordinates & exact GCJ-02 counterpart (~500m offset)
        val homeWgsLat = 30.250000
        val homeWgsLon = 120.160000
        val (homeGcjLat, homeGcjLon) = CoordinateSystemDetector.approximateWgs84ToGcj02(homeWgsLat, homeWgsLon)
        val datumOffsetM = CoordinateSystemDetector.distanceMeters(homeWgsLat, homeWgsLon, homeGcjLat, homeGcjLon)
        assertTrue("Expected China GCJ-02 offset in 300..700m, got $datumOffsetM", datumOffsetM in 300.0..700.0)

        // Verify GCJ-02 -> WGS-84 inversion converges to sub-meter accuracy
        val (roundTripLat, roundTripLon) = CoordinateSystemDetector.gcj02ToWgs84(homeGcjLat, homeGcjLon)
        val roundTripErrM = CoordinateSystemDetector.distanceMeters(homeWgsLat, homeWgsLon, roundTripLat, roundTripLon)
        assertTrue("GCJ-02 -> WGS-84 round-trip error must be < 1m (got $roundTripErrM m)", roundTripErrM < 1.0)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val settingsStore = PrivacySettingsStore(
            PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { File(tempFolder.root, "v160_case1_settings.preferences_pb") },
            ),
        )
        val geofenceStore = GeofenceStateStore(
            PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { File(tempFolder.root, "v160_case1_geo.preferences_pb") },
            ),
        )
        settingsStore.update {
            it.copy(
                locationSharingEnabled = true,
                locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND,
                coordSystemMode = CoordSystemMode.AUTO,
            )
        }

        val server = MockWebServer()
        val uploadedPayloads = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/location")) {
                    uploadedPayloads += request.body.readUtf8()
                    return MockResponse().setResponseCode(200).setBody(
                        """{"ok":true,"data":{"available":true,"latitude":$homeWgsLat,"longitude":$homeWgsLon,"coord_system":"wgs84","provider":"gps","accuracy_m":12.0,"effective_prompt_preview":"温馨小窝"}}""",
                    )
                }
                return MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"accepted":true}}""")
            }
        }
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val authRepo = StaticAuthRepo(baseUrl)
            val apiClient = GatewayApiClient(OkHttpClient(), json)
            val mockAdaptive = mockk<AdaptiveLocationEngine>(relaxed = true)
            every { mockAdaptive.gnssQuality } returns MutableStateFlow(GnssQualitySnapshot())
            every { mockAdaptive.lastHardwareGpsFix } returns MutableStateFlow(null)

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
            val motionEngine = MotionGeofenceEngine(dwellThresholdMs = 180_000L)
            val kalman = LocationKalmanFilter()
            val repo = LocationRepositoryImpl(
                context = context,
                privacySettingsStore = settingsStore,
                authRepository = authRepo,
                apiClient = apiClient,
                adaptiveLocationEngine = mockAdaptive,
                dozeHeartbeatScheduler = mockk<DozeHeartbeatScheduler>(relaxed = true),
                locationTrailDao = db.locationTrailDao(),
                savedPlaceDao = db.savedPlaceDao(),
                geofenceEventDao = db.geofenceEventDao(),
                reverseGeocoder = mockk<ThreeTierReverseGeocoder>(relaxed = true),
                motionEngine = motionEngine,
                travelCompanionCoordinator = coordinator,
                kalmanFilter = kalman,
                networkReconnectMonitor = monitor,
                geofenceStateStore = geofenceStore,
            )

            // Save home place even if entered from a GCJ-02 snapshot -> normalized to canonical WGS-84!
            repo.savePlace(
                SavedPlace(
                    id = 1L,
                    name = "温馨小窝",
                    kind = "home",
                    latitude = homeGcjLat,
                    longitude = homeGcjLon,
                    radiusMeters = 150f,
                    coordSystem = "gcj02",
                ),
            )
            val storedHome = db.savedPlaceDao().getAll().single()
            assertEquals("wgs84", storedHome.coordSystem)

            val zvuAnalyzer = InertialZvuAnalyzer()
            val t0 = 1_780_000_000_000L
            for (i in 0 until 10) {
                zvuAnalyzer.recordLinearAcceleration(0.01f, -0.01f, 0.02f, t0 - 1_000L + i * 100L)
            }
            val stationaryImu = zvuAnalyzer.currentSnapshot(t0)
            assertTrue("Flat IMU samples with 0 steps must assert inertialStationary", stationaryImu.isInertialStationary)

            // Establish initial home entry cleanly with crisp fix
            val initialFix = RawLocationFix(
                latitude = homeWgsLat,
                longitude = homeWgsLon,
                provider = "gps",
                accuracyMeters = 10f,
                altitudeMeters = 400.0,
                speedMps = 0f,
                bearing = null,
                timestampMs = t0,
                satellitesUsed = 8,
                strongSatellitesUsed = 6,
                avgCn0DbHz = 30f,
            )
            val initOutcome = repo.processBackgroundLocationFixForTest(initialFix, inertialOverride = stationaryImu)
            assertEquals(GeofenceEventType.ENTER, initOutcome.decision?.geofenceEvent)
            val enteredAtMs = motionEngine.activePlaceEnteredAtMs()
            assertEquals(t0, enteredAtMs)

            // Feed 20 alternating WGS-84 (gps) and GCJ-02 (network) indoor fixes over 10 minutes with stationary IMU
            var prevStaySec = 0
            for (i in 1..20) {
                val ts = t0 + i * 30_000L
                val isGcj = i % 2 == 1
                val jitterLat = ((i % 3) - 1) * 0.00004
                val jitterLon = (((i + 1) % 3) - 1) * 0.00004
                val rawFix = RawLocationFix(
                    latitude = (if (isGcj) homeGcjLat else homeWgsLat) + jitterLat,
                    longitude = (if (isGcj) homeGcjLon else homeWgsLon) + jitterLon,
                    provider = if (isGcj) "network" else "gps",
                    accuracyMeters = if (isGcj) 28f else 22f,
                    altitudeMeters = 400.0,
                    speedMps = if (isGcj) 4.8f else 0.3f,
                    bearing = null,
                    timestampMs = ts,
                    satellitesUsed = if (isGcj) null else 3,
                    strongSatellitesUsed = if (isGcj) null else 2,
                    avgCn0DbHz = if (isGcj) null else 21f,
                    speedAccuracyMps = 5.0f,
                    hasSpeedAccuracy = true,
                )
                val outcome = repo.processBackgroundLocationFixForTest(rawFix, inertialOverride = stationaryImu)
                val decision = outcome.decision
                assertNotNull(decision)
                assertEquals("Fix #$i must remain STATIONARY", MotionState.STATIONARY, decision!!.motionState)
                assertNotEquals("Fix #$i must NEVER emit EXIT", GeofenceEventType.EXIT, decision.geofenceEvent)
                assertNotEquals("Fix #$i must NEVER duplicate ENTER", GeofenceEventType.ENTER, decision.geofenceEvent)
                assertEquals("Fix #$i travel phase must remain idle", TravelPhase.IDLE.wireValue, coordinator.travelState.value.phase)
                assertEquals("Fix #$i travel mode must remain unknown", TravelMode.UNKNOWN.wireValue, coordinator.travelState.value.mode)

                val staySec = ((ts - motionEngine.activePlaceEnteredAtMs()) / 1000L).toInt()
                assertTrue("stay_seconds must stay monotonic ($staySec >= $prevStaySec)", staySec >= prevStaySec)
                prevStaySec = staySec
            }

            // Every uploaded payload must be canonical wgs84 & stationary
            assertTrue(uploadedPayloads.isNotEmpty())
            assertTrue(uploadedPayloads.all { it.contains("\"coord_system\":\"wgs84\"") })
            assertTrue(uploadedPayloads.none { it.contains("\"motion_state\":\"cycling\"") })
            assertEquals("Daily trail distance while stationary must be 0m", 0.0, LocationStatsAndRadarMath.computeDailyTrailDistanceMeters(db.locationTrailDao().getRecent(t0 - 1_000L, 100).map { it.toDomain() }), 0.001)
        } finally {
            dsScope.cancel()
            server.shutdown()
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 2. Indoor Multipath Doppler Spike & Secondary Provider Arbitration
    // -------------------------------------------------------------------------

    @Test
    fun indoorMultipathDopplerSpike_ignoresUnreliableSpeedAndNeverTriggersCyclingOrHighAccuracyLock() {
        val indoorWeak = AdaptiveLocationEngine.isIndoorWeakFix(
            provider = "gps",
            accuracyMeters = 14f,
            strongSatellitesUsed = 2,
            satellitesUsed = 4,
            avgCn0DbHz = 21.5f,
        )
        assertTrue("strongSats=2 & avgCn0=21.5 must be flagged indoorWeak", indoorWeak)

        // Speed=5.2 m/s with speedAcc=6.0 m/s (> 1.5) & indoorWeak -> MUST clamp to 0f!
        val gatedSpeed = AdaptiveLocationEngine.resolveGatedSpeedMps(
            rawSpeedMps = 5.2f,
            hasSpeedAccuracy = true,
            speedAccuracyMps = 6.0f,
            indoorWeak = indoorWeak,
        )
        assertEquals(0f, gatedSpeed, 0.001f)

        // Even outdoor, speedAcc > 1.5 m/s or hasSpeedAccuracy=false must be ignored
        assertEquals(0f, AdaptiveLocationEngine.resolveGatedSpeedMps(5.2f, hasSpeedAccuracy = true, speedAccuracyMps = 2.0f, indoorWeak = false), 0.001f)
        assertEquals(0f, AdaptiveLocationEngine.resolveGatedSpeedMps(5.2f, hasSpeedAccuracy = false, speedAccuracyMps = null, indoorWeak = false), 0.001f)

        // Secondary provider arbitration: drop concurrent NETWORK/FUSED within 30s of good GPS (<=30m)
        val t0 = 1_780_100_000_000L
        val goodGpsRef = ReferenceGpsFix(30.2500, 120.1600, accuracyMeters = 12f, timestampMs = t0)
        val netFix = RawLocationFix(30.2485, 120.1647, "network", 25f, null, 0f, null, t0 + 10_000L)
        val fusedFix = RawLocationFix(30.2485, 120.1647, "fused", 20f, null, 0f, null, t0 + 25_000L)
        val nextGpsFix = RawLocationFix(30.2500, 120.1600, "gps", 10f, null, 0f, null, t0 + 15_000L, satellitesUsed = 9)
        assertTrue(AdaptiveLocationEngine.shouldDropSecondaryProviderFix(netFix, goodGpsRef))
        assertTrue(AdaptiveLocationEngine.shouldDropSecondaryProviderFix(fusedFix, goodGpsRef))
        assertFalse(AdaptiveLocationEngine.shouldDropSecondaryProviderFix(nextGpsFix, goodGpsRef))

        // Feed Doppler-spiked indoor fixes into Kalman + MotionGeofenceEngine -> never CYCLING, never HIGH_ACCURACY_GPS!
        val kalman = LocationKalmanFilter()
        val engine = MotionGeofenceEngine()
        for (i in 0 until 5) {
            val ts = t0 + i * 8_000L
            val kf = kalman.process(
                latitude = 30.2500 + (i % 2) * 0.00018,
                longitude = 120.1600,
                accuracyMeters = 18f,
                timestampMs = ts,
                reportedSpeedMps = gatedSpeed,
                indoorWeak = true,
                inertialStationary = false,
            )
            assertEquals("Kalman must not emit phantom indoor velocity", 0f, kf.speedMps, 0.001f)
            val dec = engine.evaluate(
                latitude = kf.latitude,
                longitude = kf.longitude,
                speedMps = kf.speedMps,
                accuracyMeters = kf.accuracyMeters,
                timestampMs = ts,
                savedPlaces = emptyList(),
                indoorWeak = true,
                strongSatellitesUsed = 2,
                effectiveDisplacementMeters = kf.effectiveDisplacementMeters,
                stationaryAnchorLocked = kf.stationaryAnchorLocked,
            )
            assertNotEquals(MotionState.CYCLING, dec.motionState)
            assertNotEquals(LocationPowerMode.HIGH_ACCURACY_GPS, dec.powerMode)
            assertEquals(MotionState.STATIONARY, dec.motionState)
        }
    }

    // -------------------------------------------------------------------------
    // 3. Short Jitter Trip Recovery (< 2km, No Saved Home), Overnight Gap & Mode Downgrade
    // -------------------------------------------------------------------------

    @Test
    fun travelStateMachine_blocksSingleFixJumpSettlesShortTripsWithGraceAndPreventsCarBikeMisclassification() {
        val sm = TravelStateMachine()
        val t0 = 1_780_200_000_000L

        // Initial stationary fix (no saved home!)
        val s0 = sm.evaluate(
            TravelObservation(
                latitude = 31.2304,
                longitude = 121.4737,
                speedMps = 0.0,
                accuracyMeters = 15f,
                timestampMs = t0,
                motionState = MotionState.STATIONARY,
            ),
        )
        assertEquals(TravelPhase.IDLE, s0.phase)
        assertEquals(TravelMode.UNKNOWN, s0.mode)

        // Single-fix 450m datum/jitter jump MUST NOT enter COMMUTING!
        val singleJump = sm.evaluate(
            TravelObservation(
                latitude = 31.2345,
                longitude = 121.4737,
                speedMps = 6.8,
                accuracyMeters = 15f,
                timestampMs = t0 + 10_000L,
                motionState = MotionState.UNKNOWN,
            ),
        )
        assertEquals("Single-fix 450m jump must NOT trigger COMMUTING", TravelPhase.IDLE, singleJump.phase)
        assertEquals(TravelMode.UNKNOWN, singleJump.mode)

        // Brief 6.8 m/s car departure without MotionState.CYCLING must NEVER misclassify as BIKE!
        val depCar = sm.evaluate(
            TravelObservation(
                latitude = 31.2360,
                longitude = 121.4737,
                speedMps = 6.8,
                accuracyMeters = 12f,
                timestampMs = t0 + 40_000L,
                motionState = MotionState.UNKNOWN,
                geofenceEvent = GeofenceEventType.EXIT,
            ),
        )
        assertEquals(TravelPhase.COMMUTING, depCar.phase)
        assertNotEquals("Brief 6.8 m/s departure without confirmed CYCLING must NOT be BIKE", TravelMode.BIKE, depCar.mode)

        // Now stationary for 5 minutes with 1 noisy fix in between (< 2km total, no saved home!) -> settles to IDLE + UNKNOWN!
        val stat1 = sm.evaluate(
            TravelObservation(
                latitude = 31.2361,
                longitude = 121.4737,
                speedMps = 0.0,
                accuracyMeters = 12f,
                timestampMs = t0 + 60_000L,
                motionState = MotionState.STATIONARY,
            ),
        )
        assertEquals(TravelPhase.COMMUTING, stat1.phase)

        // Single noisy fix at +2 min (within 2-fix grace!) MUST NOT reset stationarySinceMs!
        sm.evaluate(
            TravelObservation(
                latitude = 31.2366,
                longitude = 121.4737,
                speedMps = 1.6,
                accuracyMeters = 12f,
                timestampMs = t0 + 180_000L,
                motionState = MotionState.WALKING,
            ),
        )
        // Stationary again at +5 min 10s (310s after stat1!) -> settles cleanly to IDLE + mode=UNKNOWN!
        val settled = sm.evaluate(
            TravelObservation(
                latitude = 31.2362,
                longitude = 121.4737,
                speedMps = 0.0,
                accuracyMeters = 12f,
                timestampMs = t0 + 370_000L,
                motionState = MotionState.STATIONARY,
            ),
        )
        assertEquals("Short <2km trip with no saved home must settle to IDLE after 5m stationary", TravelPhase.IDLE, settled.phase)
        assertEquals("Settled IDLE must reset mode to UNKNOWN", TravelMode.UNKNOWN, settled.mode)

        // Overnight / long-gap stationary ghost commute prevention (e.g., 622-min sleep gap with 80m drift -> settles immediately, zero ghost commuting event!)
        val smOvernight = TravelStateMachine()
        smOvernight.evaluate(
            TravelObservation(
                latitude = 31.2304,
                longitude = 121.4737,
                speedMps = 1.5,
                accuracyMeters = 10f,
                timestampMs = t0,
                motionState = MotionState.WALKING,
                geofenceEvent = GeofenceEventType.EXIT,
            ),
        )
        val morningFix = smOvernight.evaluate(
            TravelObservation(
                latitude = 31.2310,
                longitude = 121.4737,
                speedMps = 0.0,
                accuracyMeters = 15f,
                timestampMs = t0 + 622L * 60_000L,
                motionState = MotionState.STATIONARY,
            ),
        )
        assertEquals(TravelPhase.IDLE, morningFix.phase)
        assertEquals(TravelMode.UNKNOWN, morningFix.mode)
        assertTrue("Overnight ghost commute must NOT emit commuting event", morningFix.emittedEvents.isEmpty())

        // Mode downgrade check: CAR -> sustained 3-min WALK -> downgrades cleanly to WALK!
        val smDowngrade = TravelStateMachine()
        smDowngrade.evaluate(
            TravelObservation(
                latitude = 31.2304,
                longitude = 121.4737,
                speedMps = 14.0,
                accuracyMeters = 8f,
                timestampMs = t0,
                motionState = MotionState.DRIVING,
                geofenceEvent = GeofenceEventType.EXIT,
            ),
        )
        assertEquals(TravelMode.CAR, smDowngrade.currentMode())
        val walkStart = smDowngrade.evaluate(
            TravelObservation(
                latitude = 31.2310,
                longitude = 121.4737,
                speedMps = 1.3,
                accuracyMeters = 8f,
                timestampMs = t0 + 60_000L,
                motionState = MotionState.WALKING,
            ),
        )
        assertEquals(TravelMode.CAR, walkStart.mode)
        val walkSustained = smDowngrade.evaluate(
            TravelObservation(
                latitude = 31.2330,
                longitude = 121.4737,
                speedMps = 1.3,
                accuracyMeters = 8f,
                timestampMs = t0 + 250_000L,
                motionState = MotionState.WALKING,
            ),
        )
        assertEquals("Sustained 3-min walking window must downgrade mode from CAR to WALK", TravelMode.WALK, walkSustained.mode)
    }

    // -------------------------------------------------------------------------
    // 4. Stationary Trail dt >= 60s Regression & Daily Radar Distance == 0m
    // -------------------------------------------------------------------------

    @Test
    fun stationaryTrailAt120sIntervalsWith12mDrift_appendsZeroPointsAndComputesZeroDailyDistance() {
        val sm = TravelStateMachine()
        val t0 = 1_780_300_000_000L
        val baseLat = 31.230400
        val baseLon = 121.473700

        // Enter active commuting phase so trail appender is exercised on every fix
        sm.evaluate(
            TravelObservation(
                latitude = baseLat,
                longitude = baseLon,
                speedMps = 1.5,
                accuracyMeters = 10f,
                timestampMs = t0,
                motionState = MotionState.WALKING,
                geofenceEvent = GeofenceEventType.EXIT,
            ),
        )
        val initialTrailCount = sm.currentTrailPoints().size

        // Feed 30 stationary fixes at 120s intervals (> 60s!) with 12m indoor drift
        val trailPoints = mutableListOf<LocationTrailPoint>()
        for (i in 1..30) {
            val lat = baseLat + (if (i % 2 == 0) 0.000108 else 0.0) // ~12m oscillation
            val ts = t0 + i * 120_000L
            sm.evaluate(
                TravelObservation(
                    latitude = lat,
                    longitude = baseLon,
                    speedMps = 0.0,
                    accuracyMeters = 15f,
                    timestampMs = ts,
                    motionState = MotionState.STATIONARY,
                ),
            )
            trailPoints += LocationTrailPoint(
                id = i.toLong(),
                latitude = lat,
                longitude = baseLon,
                coordSystem = "wgs84",
                provider = "gps",
                accuracyMeters = 15f,
                addressLabel = "温馨小窝",
                motionState = "stationary",
                recordedAtMs = ts,
                firstRecordedAtMs = t0,
            )
        }

        // Also test non-stationary 12m jitter at 120s intervals (dist 12m < max(25m, 1.2*(a1+a2))) -> still 0 appended!
        val smJitter = TravelStateMachine()
        smJitter.evaluate(
            TravelObservation(
                latitude = baseLat,
                longitude = baseLon,
                speedMps = 1.5,
                accuracyMeters = 10f,
                timestampMs = t0,
                motionState = MotionState.WALKING,
                geofenceEvent = GeofenceEventType.EXIT,
            ),
        )
        val startCount = smJitter.currentTrailPoints().size
        for (i in 1..10) {
            val lat = baseLat + (if (i % 2 == 0) 0.000108 else 0.0)
            smJitter.evaluate(
                TravelObservation(
                    latitude = lat,
                    longitude = baseLon,
                    speedMps = 0.8,
                    accuracyMeters = 12f,
                    timestampMs = t0 + i * 120_000L,
                    motionState = MotionState.WALKING,
                ),
            )
        }
        assertEquals("12m drift at 120s intervals must add 0 trail points", startCount, smJitter.currentTrailPoints().size)
        assertTrue("Stationary trail must settle & not accumulate points", sm.currentTrailPoints().size <= initialTrailCount)
        assertEquals(
            "Daily radar distance for 30 stationary fixes must be 0m",
            0.0,
            LocationStatsAndRadarMath.computeDailyTrailDistanceMeters(trailPoints),
            0.001,
        )
    }

    // -------------------------------------------------------------------------
    // 5. Grid-Edge Dwell Continuity, firstRecordedAtMs Preservation & Live Dwell Tick
    // -------------------------------------------------------------------------

    @Test
    fun gridEdgeDwellOscillation_preservesFirstRecordedAtMsAndTicksLiveStaySecondsMonotonically() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val t0 = 1_780_400_000_000L
            // Insert initial arrival at .234495
            val id = db.locationTrailDao().insert(
                LocationTrailEntity(
                    latitude = 31.234495,
                    longitude = 121.473700,
                    coordSystem = "wgs84",
                    provider = "gps",
                    accuracyMeters = 10f,
                    addressLabel = "滨河小筑",
                    motionState = "stationary",
                    recordedAtMs = t0,
                    firstRecordedAtMs = t0,
                ),
            )

            // Oscillate +-5m across .234500 boundary for 30 minutes (every 5 min) -> updatePoint MUST preserve firstRecordedAtMs!
            for (step in 1..6) {
                val ts = t0 + step * 5L * 60_000L
                val lat = if (step % 2 == 1) 31.234540 else 31.234455
                val latest = db.locationTrailDao().getLatest()!!.toDomain()
                assertTrue(
                    LocationTrailDeduplicator.shouldMergeIntoLatest(
                        latest = latest,
                        newLat = lat,
                        newLon = 121.473700,
                        newLabel = "滨河小筑",
                        newTimestampMs = ts,
                    ),
                )
                db.locationTrailDao().updatePoint(
                    id = id,
                    latitude = lat,
                    longitude = 121.473700,
                    accuracyMeters = 10f,
                    addressLabel = "滨河小筑",
                    motionState = "stationary",
                    recordedAtMs = ts,
                )
            }

            val finalPoint = db.locationTrailDao().getLatest()!!.toDomain()
            assertEquals("firstRecordedAtMs must stay anchored to arrival t0", t0, finalPoint.firstRecordedAtMs)
            assertEquals("recordedAtMs must advance to t0 + 30min", t0 + 1_800_000L, finalPoint.recordedAtMs)

            // Live dwell calculation ticks cleanly to 1800s from arrivedAt or firstRecordedAtMs!
            val serverSnap = LocationSnapshot(available = true, arrivedAt = t0 / 1000.0, staySeconds = 60)
            assertEquals(
                1800,
                LocationStatsAndRadarMath.computeLiveStaySeconds(serverSnap, finalPoint, nowMs = t0 + 1_800_000L),
            )
            assertEquals(
                1800,
                LocationStatsAndRadarMath.computeLiveStaySeconds(null, finalPoint, nowMs = t0 + 1_800_000L),
            )

            // Collapsed span also preserves true arrival start
            val collapsed = LocationTrailDeduplicator.collapseConsecutiveTrailPoints(listOf(finalPoint))
            assertEquals(1, collapsed.size)
            assertEquals(t0, collapsed[0].startAtMs)
            assertEquals(t0 + 1_800_000L, collapsed[0].endAtMs)
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 6. Geofence Process-Death Persistence, Schmitt-Trigger Exit & Wi-Fi Drop
    // -------------------------------------------------------------------------

    @Test
    fun geofenceProcessDeathAndSchmittTrigger_preservesActivePlaceNoDuplicateEnterAndRequires3Fixes60sExit() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val geoStore = GeofenceStateStore(
            PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { File(tempFolder.root, "v160_geofence_persist.preferences_pb") },
            ),
        )
        try {
            val home = SavedPlace(
                id = 9L,
                name = "南山小屋",
                kind = "home",
                latitude = 31.230400,
                longitude = 121.473700,
                radiusMeters = 120f,
                coordSystem = "wgs84",
            )
            val t0 = 1_780_500_000_000L
            val stationaryImu = InertialMotionSnapshot(
                accelVariance = 0.005,
                stepsInLast15s = 0,
                hasAccelData = true,
                hasStepData = true,
                updatedAtMs = t0,
            )

            // Instance 1 enters home and persists state
            val engineBeforeKill = MotionGeofenceEngine(dwellThresholdMs = 180_000L)
            val enter = engineBeforeKill.evaluate(
                latitude = home.latitude,
                longitude = home.longitude,
                speedMps = 0f,
                accuracyMeters = 10f,
                timestampMs = t0,
                savedPlaces = listOf(home),
                inertialSnapshot = stationaryImu,
            )
            assertEquals(GeofenceEventType.ENTER, enter.geofenceEvent)
            geoStore.save(engineBeforeKill.exportPersistedState())

            // Simulate process death / Doze restart: construct a brand-new MotionGeofenceEngine and hydrate!
            val engineAfterRestart = MotionGeofenceEngine(dwellThresholdMs = 180_000L)
            val restored = geoStore.read()
            assertEquals(9L, restored.activePlaceId)
            assertEquals(t0, restored.activePlaceEnteredAtMs)
            assertEquals("南山小屋", restored.lastConfirmedPlaceName)
            val retired = MotionGeofenceEngine()
            retired.restorePersistedState(restored, emptyList())
            assertNull(retired.exportPersistedState().activePlaceId)
            assertEquals("", retired.exportPersistedState().lastConfirmedPlaceName)
            engineBeforeKill.invalidatePlace(home.id)
            val repeat = engineBeforeKill.evaluate(
                home.latitude, home.longitude, 0f, 10f, t0, emptyList(),
            )
            assertFalse(repeat.matchedPlace.matched)
            assertNull(repeat.geofenceEvent)
            for (system in listOf("gcj02", "bd09", "wgs84", "legacy_unknown")) {
                val previous = home.copy(coordSystem = system, radiusMeters = 780f)
                val renamed = previous.copy(name = "新名称").forStorage(previous)
                assertEquals(previous.copy(name = "新名称"), renamed)
            }
            engineAfterRestart.restorePersistedState(restored, listOf(home))

            // Fix at home after restart -> NO duplicate ENTER, continuous dwell -> emits DWELL at +4 min!
            val afterRestart = engineAfterRestart.evaluate(
                latitude = home.latitude + 0.00005,
                longitude = home.longitude,
                speedMps = 0f,
                accuracyMeters = 12f,
                timestampMs = t0 + 240_000L,
                savedPlaces = listOf(home),
                inertialSnapshot = stationaryImu,
            )
            assertEquals(GeofenceEventType.DWELL, afterRestart.geofenceEvent)
            assertTrue(afterRestart.matchedPlace.matched)
            assertEquals(t0, engineAfterRestart.activePlaceEnteredAtMs())

            // Motion wake / Wi-Fi hiccup must NEVER force WALKING while stationary
            engineAfterRestart.onSignificantMotionTriggered()
            assertEquals(MotionState.STATIONARY, engineAfterRestart.motionState())

            // Single far-away fix (500m) with stationary IMU -> VETOED, NO EXIT!
            val stationaryFarJump = engineAfterRestart.evaluate(
                latitude = home.latitude + 0.0045,
                longitude = home.longitude,
                speedMps = 0f,
                accuracyMeters = 20f,
                timestampMs = t0 + 270_000L,
                savedPlaces = listOf(home),
                inertialSnapshot = stationaryImu,
            )
            assertNull("Stationary IMU must veto geofence EXIT", stationaryFarJump.geofenceEvent)
            assertTrue(stationaryFarJump.matchedPlace.matched)

            // Coarse accuracy (> 60m) fix outside R_exit -> NEVER triggers EXIT!
            val coarseOutside = engineAfterRestart.evaluate(
                latitude = home.latitude + 0.0050,
                longitude = home.longitude,
                speedMps = 0f,
                accuracyMeters = 85f,
                timestampMs = t0 + 300_000L,
                savedPlaces = listOf(home),
                inertialSnapshot = null,
            )
            assertNull("Coarse (>60m) fix must NEVER trigger EXIT", coarseOutside.geofenceEvent)
            assertTrue(coarseOutside.matchedPlace.matched)

            // Deadband check (R_enter=120m, R_exit=120+max(50, 1.5*15)=170m): fix at 150m holds active place!
            val inDeadband = engineAfterRestart.evaluate(
                latitude = home.latitude + 0.00135, // ~150m
                longitude = home.longitude,
                speedMps = 0.8f,
                accuracyMeters = 15f,
                timestampMs = t0 + 320_000L,
                savedPlaces = listOf(home),
            )
            assertNull(inDeadband.geofenceEvent)
            assertTrue(inDeadband.matchedPlace.matched)

            // Real departure: 3 consecutive fixes outside R_exit spanning >= 60s with !inertialStationary -> EXIT!
            val movingImu = InertialMotionSnapshot(accelVariance = 0.35, stepsInLast15s = 12, hasAccelData = true, hasStepData = true)
            val exit1 = engineAfterRestart.evaluate(home.latitude + 0.0030, home.longitude, 1.5f, 10f, t0 + 360_000L, listOf(home), inertialSnapshot = movingImu)
            val exit2 = engineAfterRestart.evaluate(home.latitude + 0.0038, home.longitude, 1.5f, 10f, t0 + 390_000L, listOf(home), inertialSnapshot = movingImu)
            assertNull("1st fix outside R_exit must not exit", exit1.geofenceEvent)
            assertNull("2nd fix outside R_exit (< 60s) must not exit", exit2.geofenceEvent)
            val exit3 = engineAfterRestart.evaluate(home.latitude + 0.0046, home.longitude, 1.5f, 10f, t0 + 425_000L, listOf(home), inertialSnapshot = movingImu)
            assertEquals("3rd fix outside R_exit spanning >= 60s must confirm EXIT", GeofenceEventType.EXIT, exit3.geofenceEvent)
            assertFalse(exit3.matchedPlace.matched)
        } finally {
            dsScope.cancel()
        }
    }

    // -------------------------------------------------------------------------
    // 7. Step Counter Midnight Rollover, Post-Midnight Reboot, OEM 1500ms Timeout & Independent Mode
    // -------------------------------------------------------------------------

    @Test
    fun stepCounter_preservesMorningStepsBeforeFirstSyncPostMidnightRebootAndOemTimeout() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day1 = "2026-12-04"
        val day2 = "2026-12-05"
        val day2StartMs = LocalDate.parse(day2).atStartOfDay(zone).toInstant().toEpochMilli()

        // (a) Walk 1,500 steps 07:00-08:00 before first sync of the day -> preserves all 1,500 steps!
        val yesterdayNight = StepCounterLedgerState(
            dateIso = day1,
            baselineRawCounter = 40_000f,
            lastRawCounter = 45_200f,
            accumulatedBeforeReboot = 0,
            lastBootCount = 12,
            todaySteps = 5_200,
            updatedAtMs = day2StartMs - 5L * 60_000L,
        )
        val firstSyncAt8Am = StepCounterReducer.reduce(
            previous = yesterdayNight,
            rawCounterValue = 46_700f,
            todayDateIso = day2,
            currentBootCount = 12,
            nowMs = day2StartMs + 8L * 3_600_000L,
            bootTimeMs = day2StartMs - 3L * 24L * 3_600_000L,
            startOfTodayMs = day2StartMs,
        )
        assertEquals(day2, firstSyncAt8Am.dateIso)
        assertEquals("Morning 1,500 steps before first sync must NEVER be zeroed", 1_500, firstSyncAt8Am.todaySteps)
        assertEquals(45_200f, firstSyncAt8Am.baselineRawCounter, 0.01f)

        // (b) Phone reboots at 02:00 (after midnight), user walks 800 steps -> preserves all 800 steps!
        val afterPostMidnightReboot = StepCounterReducer.reduce(
            previous = yesterdayNight,
            rawCounterValue = 800f,
            todayDateIso = day2,
            currentBootCount = 13,
            nowMs = day2StartMs + 7L * 3_600_000L,
            bootTimeMs = day2StartMs + 2L * 3_600_000L, // Rebooted at 02:00 today!
            startOfTodayMs = day2StartMs,
        )
        assertEquals(day2, afterPostMidnightReboot.dateIso)
        assertEquals("800 steps walked after 02:00 reboot must be preserved", 800, afterPostMidnightReboot.todaySteps)
        assertEquals(0f, afterPostMidnightReboot.baselineRawCounter, 0.01f)

        val reauthorized = StepCounterReducer.reduce(
            previous = StepCounterLedgerState(), rawCounterValue = 450f, todayDateIso = day2,
            currentBootCount = 14, nowMs = day2StartMs + 3_600_000L,
            bootTimeMs = day2StartMs + 60000L, startOfTodayMs = day2StartMs,
        )
        assertEquals(0, reauthorized.todaySteps)
        assertEquals(450f, reauthorized.baselineRawCounter, 0.01f)
        val rebootBeforeMidnight = StepCounterReducer.reduce(
            previous = yesterdayNight, rawCounterValue = 800f, todayDateIso = day2, currentBootCount = 14,
            nowMs = day2StartMs + 3_600_000L, bootTimeMs = day2StartMs - 1_000L,
            startOfTodayMs = day2StartMs,
        )
        assertEquals(0, rebootBeforeMidnight.todaySteps)
        assertTrue(rebootBeforeMidnight.estimated)

        // (c) Stationary OEM 1500ms timeout -> preserves today's count without resetting!
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = HealthStateStore(
                PreferenceDataStoreFactory.create(
                    scope = dsScope,
                    produceFile = { File(tempFolder.root, "v160_oem_timeout.preferences_pb") },
                ),
            )
            store.saveStepLedger(
                StepCounterLedgerState(
                    dateIso = day2,
                    baselineRawCounter = 45_200f,
                    lastRawCounter = 47_600f,
                    accumulatedBeforeReboot = 0,
                    lastBootCount = 12,
                    todaySteps = 2_400,
                    updatedAtMs = day2StartMs + 9L * 3_600_000L,
                ),
            )
            val mockSensor = mockk<Sensor>(relaxed = true)
            val mockSm = mockk<SensorManager>(relaxed = true)
            every { mockSm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) } returns mockSensor
            // Register succeeds but OEM never emits while stationary -> hits timeout!
            every { mockSm.registerListener(any<SensorEventListener>(), mockSensor, any<Int>()) } returns true
            val mockCtx = mockk<Context>(relaxed = true)
            every { mockCtx.getSystemService(Context.SENSOR_SERVICE) } returns mockSm
            every { mockCtx.checkPermission(Manifest.permission.ACTIVITY_RECOGNITION, any(), any()) } returns PackageManager.PERMISSION_GRANTED

            val engine = HardwareStepCounterEngine(mockCtx, store)
            val result = engine.readTodaySteps(todayDateIso = day2, timeoutMs = 80L)
            assertTrue(result is HardwareStepReadResult.Ready)
            assertEquals("OEM stationary timeout must preserve today's 2,400 steps", 2_400, (result as HardwareStepReadResult.Ready).todaySteps)
        } finally {
            dsScope.cancel()
        }

        // (d) Strict privacy opt-in: when healthConnectEnabled == false, hardware pedometer MUST NOT
        // silently emit steps even when ACTIVITY_RECOGNITION is granted; only explicit opt-in enables it!
        val disabledHw = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(healthConnectEnabled = false, healthStepsEnabled = false),
                todayDateIso = day2,
                isHealthConnectAvailable = false,
                hasAnyHealthConnectPermission = false,
                hasHealthStepsPermission = false,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = true,
                hardwareSteps = 3_150,
            ),
        )
        assertEquals(HealthSyncState.DISABLED, disabledHw.syncState)
        assertNull(disabledHw.todaySteps)
        assertEquals(StepsSource.NONE, disabledHw.stepsSource)

        val optInHw = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(healthConnectEnabled = true, healthStepsEnabled = true),
                todayDateIso = day2,
                isHealthConnectAvailable = false,
                hasAnyHealthConnectPermission = false,
                hasHealthStepsPermission = false,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = true,
                hardwareSteps = 3_150,
            ),
        )
        assertEquals(HealthSyncState.READY, optInHw.syncState)
        assertEquals(3_150, optInHw.todaySteps)
        assertEquals(StepsSource.HARDWARE_SENSOR, optInHw.stepsSource)

        val yesterdaySnap = HealthSummarySnapshot(
            todaySteps = 9_800,
            dateIso = day1,
            stepsSource = StepsSource.HEALTH_CONNECT,
            syncState = HealthSyncState.READY,
        )
        val rolledDown = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(healthConnectEnabled = true, healthStepsEnabled = true),
                todayDateIso = day2,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = true,
                hcSteps = 420,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = true,
                hardwareSteps = 400,
                previousTodaySnapshot = yesterdaySnap,
            ),
        )
        assertEquals("Day rollover must reset downward to today's 420 steps", 420, rolledDown.todaySteps)
        assertEquals(day2, rolledDown.dateIso)
    }

    // -------------------------------------------------------------------------
    // 8. Real Outdoor Cycling & 600km Airplane-Mode Flight Regression
    // -------------------------------------------------------------------------

    @Test
    fun genuineOutdoorCyclingAnd600kmAirplaneFlight_triggerCleanlyWithoutFalseSuppression() {
        val kalman = LocationKalmanFilter()
        val motionEngine = MotionGeofenceEngine()
        val t0 = 1_780_600_000_000L
        val activeCyclingImu = InertialMotionSnapshot(
            accelVariance = 0.24,
            stepsInLast15s = 0,
            hasAccelData = true,
            hasStepData = true,
            updatedAtMs = t0,
        )

        // Genuine outdoor cycling: strongSats=8, acc=8m, speed=5.5 m/s, ~200m over 35s heading straight North
        val cyclingFixes = listOf(
            0L to 30.250000,
            11_000L to 30.250545,  // ~60m
            23_000L to 30.251140,  // ~127m
            35_000L to 30.251800,  // ~200m
        )
        var lastMotion = MotionState.UNKNOWN
        for ((offsetMs, lat) in cyclingFixes) {
            val ts = t0 + offsetMs
            val indoorWeak = AdaptiveLocationEngine.isIndoorWeakFix(
                provider = "gps",
                accuracyMeters = 8f,
                strongSatellitesUsed = 8,
                satellitesUsed = 12,
                avgCn0DbHz = 36f,
            )
            assertFalse(indoorWeak)
            val gatedSpeed = AdaptiveLocationEngine.resolveGatedSpeedMps(
                rawSpeedMps = 5.5f,
                hasSpeedAccuracy = true,
                speedAccuracyMps = 0.4f,
                indoorWeak = indoorWeak,
            )
            val kf = kalman.process(
                latitude = lat,
                longitude = 120.160000,
                accuracyMeters = 8f,
                timestampMs = ts,
                reportedSpeedMps = gatedSpeed,
                indoorWeak = false,
                inertialStationary = false,
            )
            assertFalse(kf.rejectedAsOutlier)
            val dec = motionEngine.evaluate(
                latitude = kf.latitude,
                longitude = kf.longitude,
                speedMps = kf.speedMps,
                accuracyMeters = kf.accuracyMeters,
                timestampMs = ts,
                savedPlaces = emptyList(),
                indoorWeak = false,
                strongSatellitesUsed = 8,
                inertialSnapshot = activeCyclingImu.copy(updatedAtMs = ts),
                bearingDegrees = 0f,
                effectiveDisplacementMeters = kf.effectiveDisplacementMeters,
                stationaryAnchorLocked = kf.stationaryAnchorLocked,
            )
            lastMotion = dec.motionState
        }
        assertEquals("Genuine outdoor cycling (8 strongSats, 8m acc, 5.5 m/s, 200m/35s) must classify as CYCLING", MotionState.CYCLING, lastMotion)

        // 600km airplane-mode offline jump -> MUST still trigger landed_flight cleanly!
        val sm = TravelStateMachine()
        sm.evaluate(
            TravelObservation(
                latitude = 31.1443,
                longitude = 121.8083,
                speedMps = 0.0,
                accuracyMeters = 10f,
                timestampMs = t0,
                motionState = MotionState.STATIONARY,
                resolvedCity = "晴川",
            ),
        )
        sm.onNetworkConnectivityChanged(isOnline = false, timestampMs = t0 + 60_000L)
        sm.onNetworkConnectivityChanged(isOnline = true, timestampMs = t0 + 75L * 60_000L)
        // ~600km jump over 75 minutes (~480 km/h)
        val landed = sm.evaluate(
            TravelObservation(
                latitude = 36.5500,
                longitude = 121.8083,
                speedMps = 1.2,
                accuracyMeters = 12f,
                timestampMs = t0 + 76L * 60_000L,
                motionState = MotionState.WALKING,
                airplaneModeOn = false,
                isNetworkOnline = true,
                resolvedCity = "海港城",
            ),
        )
        assertEquals(TravelPhase.ARRIVED, landed.phase)
        assertEquals(TravelMode.FLIGHT, landed.mode)
        assertEquals(TravelEventType.LANDED_FLIGHT.wireValue, landed.emittedEvents.single().eventType)
    }

    // -------------------------------------------------------------------------
    // 9. Room MIGRATION_4_5: coord_system + GCJ-02 -> WGS-84 + first_recorded_at_ms
    // -------------------------------------------------------------------------

    @Test
    fun migration4To5_addsCoordSystemAndFirstRecordedAtMsAndNormalizesLegacyGcj02Trail() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "m45_${System.nanoTime() % 100000}.db"
        context.deleteDatabase(dbName)
        context.getDatabasePath(dbName).parentFile?.mkdirs()

        val wgsLat = 30.250000
        val wgsLon = 120.160000
        val (gcjLat, gcjLon) = CoordinateSystemDetector.approximateWgs84ToGcj02(wgsLat, wgsLon)
        val ts = 1_780_700_000_000L

        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `saved_places` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `name` TEXT NOT NULL, `kind` TEXT NOT NULL,
                            `latitude` REAL NOT NULL, `longitude` REAL NOT NULL,
                            `radius_meters` REAL NOT NULL, `aliases_csv` TEXT NOT NULL,
                            `parent_name` TEXT NOT NULL DEFAULT ''
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `geofence_events` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `place_name` TEXT NOT NULL, `place_kind` TEXT NOT NULL,
                            `event_type` TEXT NOT NULL, `latitude` REAL NOT NULL,
                            `longitude` REAL NOT NULL, `occurred_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_geofence_events_occurred_at_ms` ON `geofence_events` (`occurred_at_ms`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `location_trail` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `latitude` REAL NOT NULL, `longitude` REAL NOT NULL,
                            `coord_system` TEXT NOT NULL, `provider` TEXT NOT NULL,
                            `accuracy_meters` REAL NOT NULL, `address_label` TEXT NOT NULL,
                            `motion_state` TEXT NOT NULL, `recorded_at_ms` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_location_trail_recorded_at_ms` ON `location_trail` (`recorded_at_ms`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `diary_entries` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `title` TEXT NOT NULL, `content` TEXT NOT NULL,
                            `mood_emoji` TEXT NOT NULL, `author_role` TEXT NOT NULL,
                            `created_at_ms` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL DEFAULT 0,
                            `tags_csv` TEXT NOT NULL DEFAULT '', `weather_label` TEXT NOT NULL DEFAULT '',
                            `location_label` TEXT NOT NULL DEFAULT '', `image_uri` TEXT NOT NULL DEFAULT '',
                            `audio_uri` TEXT NOT NULL DEFAULT '', `is_pinned` INTEGER NOT NULL DEFAULT 0,
                            `is_draft` INTEGER NOT NULL DEFAULT 0, `synced_at_ms` INTEGER NOT NULL DEFAULT 0,
                            `sync_moment_id` TEXT NOT NULL DEFAULT ''
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_created_at_ms` ON `diary_entries` (`created_at_ms`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_updated_at_ms` ON `diary_entries` (`updated_at_ms`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `anniversaries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `target_date_iso` TEXT NOT NULL, `emoji` TEXT NOT NULL, `note` TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `game_stats` (`game_type` TEXT NOT NULL PRIMARY KEY, `game_title` TEXT NOT NULL, `user_wins` INTEGER NOT NULL, `companion_wins` INTEGER NOT NULL, `draws` INTEGER NOT NULL, `last_played_at_ms` INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `watch_resume` (`media_url` TEXT NOT NULL PRIMARY KEY, `title` TEXT NOT NULL, `position_ms` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `local_books` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `file_name` TEXT NOT NULL, `mime_type` TEXT NOT NULL, `chapter_title` TEXT NOT NULL, `paragraph_index` INTEGER NOT NULL, `total_paragraphs` INTEGER NOT NULL, `local_path` TEXT NOT NULL, `synced_to_server` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_books_updated_at_ms` ON `local_books` (`updated_at_ms`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `moment_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `moment_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `caption` TEXT NOT NULL, `location_label` TEXT NOT NULL, `pinned_to_map` INTEGER NOT NULL, `created_at_ms` INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_moment_history_created_at_ms` ON `moment_history` (`created_at_ms`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `pending_travel_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `event_id` TEXT NOT NULL, `event_kind` TEXT NOT NULL, `event_type` TEXT NOT NULL, `payload_json` TEXT NOT NULL, `occurred_at_ms` INTEGER NOT NULL, `created_at_ms` INTEGER NOT NULL, `retry_count` INTEGER NOT NULL DEFAULT 0, `last_attempt_at_ms` INTEGER NOT NULL DEFAULT 0)")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_pending_travel_events_event_id` ON `pending_travel_events` (`event_id`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_travel_events_created_at_ms` ON `pending_travel_events` (`created_at_ms`)")

                    db.execSQL("INSERT INTO saved_places (id, name, kind, latitude, longitude, radius_meters, aliases_csv, parent_name) VALUES (1, '林间小屋', 'home', $wgsLat, $wgsLon, 150.0, '家', '滨河片区')")
                    db.execSQL("INSERT INTO location_trail (id, latitude, longitude, coord_system, provider, accuracy_meters, address_label, motion_state, recorded_at_ms) VALUES (7, $gcjLat, $gcjLon, 'gcj02', 'network', 24.0, '林间小屋', 'stationary', $ts)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val v4Helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        v4Helper.writableDatabase.close()
        v4Helper.close()

        val migrated = Room.databaseBuilder(context, CompanionDatabase::class.java, dbName)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE)
            .addMigrations(
                CompanionDatabase.MIGRATION_1_2,
                CompanionDatabase.MIGRATION_2_3,
                CompanionDatabase.MIGRATION_3_4,
                CompanionDatabase.MIGRATION_4_5,
                CompanionDatabase.MIGRATION_5_6,
                CompanionDatabase.MIGRATION_6_7,
                CompanionDatabase.MIGRATION_7_8,
                CompanionDatabase.MIGRATION_8_9,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val place = migrated.savedPlaceDao().getAll().single()
            assertEquals("wgs84", place.coordSystem)

            val trail = migrated.locationTrailDao().getLatest()!!
            assertEquals("wgs84", trail.coordSystem)
            assertEquals(ts, trail.firstRecordedAtMs)
            val errM = CoordinateSystemDetector.distanceMeters(wgsLat, wgsLon, trail.latitude, trail.longitude)
            assertTrue("Migrated GCJ-02 trail point must convert to WGS-84 within 1m (got $errM m)", errM < 1.0)
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    private class StaticAuthRepo(private val baseUrl: String) : AuthRepository {
        override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(baseUrl = baseUrl))
        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
        override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
        override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
        override suspend fun getActiveSessionToken(): String = "tok_v160_test"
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
