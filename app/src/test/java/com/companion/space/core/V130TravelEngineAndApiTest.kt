package com.companion.space.core

import com.companion.space.core.activity.AppActivityClassifier
import com.companion.space.core.location.GeofenceEventType
import com.companion.space.core.location.MotionGeofenceEngine
import com.companion.space.core.location.MotionState
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.PlaceMatchPayload
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TravelPlaceRef
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.model.TripPlan
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.travel.BarometerCabinAnalyzer
import com.companion.space.core.travel.BarometerSample
import com.companion.space.core.travel.TravelEventType
import com.companion.space.core.travel.TravelMode
import com.companion.space.core.travel.TravelObservation
import com.companion.space.core.travel.TravelPhase
import com.companion.space.core.travel.TravelStateMachine
import com.companion.space.core.travel.TravelStepResult
import com.companion.space.feature.home.TravelCardCopy
import com.companion.space.ui.components.CardHeaderRhythmSpec
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class V130TravelEngineAndApiTest {

    private val homePlace = SavedPlace(
        id = 1L,
        name = "林间小屋",
        kind = "home",
        latitude = 31.2304,
        longitude = 121.4737,
        radiusMeters = 180f,
    )

    private val airportPlace = SavedPlace(
        id = 2L,
        name = "星港国际机场T2",
        kind = "airport",
        latitude = 31.1443,
        longitude = 121.8083,
        radiusMeters = 600f,
    )

    private val workPlace = SavedPlace(
        id = 3L,
        name = "海湾工作室",
        kind = "work",
        latitude = 31.2010,
        longitude = 121.5200,
        radiusMeters = 180f,
    )

    @Test
    fun travelStateMachine_tracksDepartureCommutingAirportFlightOfflineAndLandedJump() {
        val seq = AtomicInteger(0)
        val sm = TravelStateMachine(eventIdFactory = { "utrv_test_${seq.incrementAndGet()}" })
        val t0 = 1_764_750_000_000L

        // 1. Start at home (stationary)
        val atHome = sm.evaluate(
            TravelObservation(
                latitude = homePlace.latitude,
                longitude = homePlace.longitude,
                timestampMs = t0,
                motionState = MotionState.STATIONARY,
                geofenceEvent = GeofenceEventType.ENTER,
                matchedPlace = PlaceMatchPayload(id = "1", matched = true, name = homePlace.name, kind = "home"),
                savedPlaces = listOf(homePlace, airportPlace),
                resolvedCity = "晴川",
            ),
        )
        assertEquals(TravelPhase.IDLE, atHome.phase)
        assertTrue(atHome.emittedEvents.isEmpty())

        // 2. Exit home by car -> departed
        val depStep = sm.evaluate(
            TravelObservation(
                latitude = 31.2250,
                longitude = 121.5100,
                speedMps = 14.5,
                timestampMs = t0 + 5L * 60_000L,
                motionState = MotionState.DRIVING,
                geofenceEvent = GeofenceEventType.EXIT,
                matchedPlace = PlaceMatchPayload(matched = false),
                savedPlaces = listOf(homePlace, airportPlace),
                resolvedCity = "晴川",
                foregroundAppCategory = "navigation",
            ),
        )
        assertEquals(TravelPhase.COMMUTING, depStep.phase)
        assertEquals(TravelMode.CAR, depStep.mode)
        assertEquals(1, depStep.emittedEvents.size)
        assertEquals(TravelEventType.DEPARTED.wireValue, depStep.emittedEvents[0].eventType)
        assertEquals("utrv_test_1", depStep.emittedEvents[0].eventId)
        assertEquals("home", depStep.emittedEvents[0].fromPlace?.kind)

        // 3. Commuting progress after >= 10 minutes / >= 5 km -> throttled commuting event
        val commuteStep = sm.evaluate(
            TravelObservation(
                latitude = 31.1850,
                longitude = 121.6600,
                speedMps = 18.0,
                timestampMs = t0 + 18L * 60_000L,
                motionState = MotionState.DRIVING,
                matchedPlace = PlaceMatchPayload(matched = false),
                savedPlaces = listOf(homePlace, airportPlace),
                resolvedCity = "晴川",
            ),
        )
        assertEquals(TravelPhase.COMMUTING, commuteStep.phase)
        assertEquals(1, commuteStep.emittedEvents.size)
        assertEquals(TravelEventType.COMMUTING.wireValue, commuteStep.emittedEvents[0].eventType)
        val queued = Json { encodeDefaults = true }.encodeToString(
            TravelEventUploadRequest.serializer(), commuteStep.emittedEvents[0],
        )
        assertFalse(queued.contains("trail_points"))

        // 4. Arrive at airport -> arrived_airport (and duplicate dwell tick does NOT double-emit!)
        val airportStep = sm.evaluate(
            TravelObservation(
                latitude = airportPlace.latitude,
                longitude = airportPlace.longitude,
                speedMps = 0.5,
                timestampMs = t0 + 35L * 60_000L,
                motionState = MotionState.WALKING,
                geofenceEvent = GeofenceEventType.ENTER,
                matchedPlace = PlaceMatchPayload(id = "2", matched = true, name = airportPlace.name, kind = "airport"),
                savedPlaces = listOf(homePlace, airportPlace),
                resolvedCity = "晴川",
            ),
        )
        assertEquals(TravelPhase.AIRPORT, airportStep.phase)
        assertEquals(1, airportStep.emittedEvents.size)
        assertEquals(TravelEventType.ARRIVED_AIRPORT.wireValue, airportStep.emittedEvents[0].eventType)

        val airportDwellDup = sm.evaluate(
            TravelObservation(
                latitude = airportPlace.latitude + 0.0002,
                longitude = airportPlace.longitude + 0.0002,
                speedMps = 0.0,
                timestampMs = t0 + 45L * 60_000L,
                motionState = MotionState.STATIONARY,
                geofenceEvent = GeofenceEventType.DWELL,
                matchedPlace = PlaceMatchPayload(id = "2", matched = true, name = airportPlace.name, kind = "airport"),
                savedPlaces = listOf(homePlace, airportPlace),
                resolvedCity = "晴川",
            ),
        )
        assertTrue("Second airport dwell fix must not duplicate arrived_airport", airportDwellDup.emittedEvents.isEmpty())

        // 5. Airplane mode switched ON at airport -> flight_offline
        val flightPlan = TripPlan(
            planId = "tplan_fl01",
            title = "CA1820 前往海港城",
            mode = "flight",
            flightNo = "CA1820",
            originCity = "晴川",
            destCity = "海港城",
            status = "boarding",
        )
        val offlineStep = sm.onAirplaneModeChanged(
            airplaneModeOn = true,
            timestampMs = t0 + 60L * 60_000L,
            activeTripPlan = flightPlan,
            reactionMode = TravelReactionMode.MILESTONES,
        )
        assertEquals(TravelPhase.IN_FLIGHT, offlineStep.phase)
        assertEquals(TravelMode.FLIGHT, offlineStep.mode)
        assertEquals(1, offlineStep.emittedEvents.size)
        assertEquals(TravelEventType.FLIGHT_OFFLINE.wireValue, offlineStep.emittedEvents[0].eventType)
        assertEquals("tplan_fl01", offlineStep.emittedEvents[0].tripPlanId)
        assertEquals("milestones", offlineStep.emittedEvents[0].reactionMode)

        // 6. Reconnect after 110 min & ~1,080 km jump (~589 km/h) -> landed_flight
        sm.onNetworkConnectivityChanged(isOnline = false, timestampMs = t0 + 61L * 60_000L)
        sm.onNetworkConnectivityChanged(isOnline = true, timestampMs = t0 + 170L * 60_000L)
        val landedStep = sm.evaluate(
            TravelObservation(
                latitude = 39.9042,
                longitude = 116.4074,
                speedMps = 3.2,
                timestampMs = t0 + 171L * 60_000L,
                motionState = MotionState.WALKING,
                airplaneModeOn = false,
                isNetworkOnline = true,
                resolvedCity = "海港城",
                resolvedPlaceLabel = "海港国际机场T3",
                activeTripPlan = flightPlan,
                reactionMode = TravelReactionMode.MILESTONES,
            ),
        )
        assertEquals(TravelPhase.ARRIVED, landedStep.phase)
        assertEquals(TravelMode.FLIGHT, landedStep.mode)
        assertEquals(1, landedStep.emittedEvents.size)
        val landedEvent = landedStep.emittedEvents[0]
        assertEquals(TravelEventType.LANDED_FLIGHT.wireValue, landedEvent.eventType)
        assertEquals(TravelEventType.LANDED_FLIGHT.wireValue, landedEvent.type)
        assertTrue((landedEvent.distanceKm ?: 0.0) >= 900.0)
        assertTrue(landedEvent.offlineGapMin >= 100)
        assertEquals("海港城", landedEvent.toPlace?.city)
    }

    @Test
    fun travelStateMachine_detectsOfflineGapFlightLandingEvenWithoutPriorFlightOfflineAndIgnoresShortTrain() {
        val sm = TravelStateMachine()
        val t0 = 1_764_800_000_000L

        // Initial fix in city A
        sm.evaluate(
            TravelObservation(
                latitude = 31.2304,
                longitude = 121.4737,
                timestampMs = t0,
                motionState = MotionState.STATIONARY,
                resolvedCity = "晴川",
            ),
        )

        // Short 20 min / 80 km movement (240 km/h rail) must NOT fire landed_flight
        val railStep = sm.evaluate(
            TravelObservation(
                latitude = 31.9500,
                longitude = 121.4737,
                speedMps = 65.0,
                timestampMs = t0 + 20L * 60_000L,
                motionState = MotionState.DRIVING,
                resolvedCity = "江北",
            ),
        )
        assertTrue(railStep.emittedEvents.none { it.eventType == TravelEventType.LANDED_FLIGHT.wireValue })

        // Cold 85 min offline jump of 980 km (~691 km/h) -> landed_flight fires cleanly!
        sm.onNetworkConnectivityChanged(isOnline = false, timestampMs = t0 + 21L * 60_000L)
        val jumpStep = sm.evaluate(
            TravelObservation(
                latitude = 23.1291,
                longitude = 113.2644,
                speedMps = 1.2,
                timestampMs = t0 + 106L * 60_000L,
                motionState = MotionState.WALKING,
                isNetworkOnline = true,
                resolvedCity = "南湾",
                reactionMode = TravelReactionMode.SILENT,
            ),
        )
        assertEquals(1, jumpStep.emittedEvents.size)
        assertEquals(TravelEventType.LANDED_FLIGHT.wireValue, jumpStep.emittedEvents[0].eventType)
        assertEquals("silent", jumpStep.emittedEvents[0].reactionMode)

        val cityA = TravelObservation(latitude = 31.2304, longitude = 121.4737, timestampMs = t0)
        val cityB = cityA.copy(latitude = 23.1291, longitude = 113.2644, timestampMs = t0 + 106L * 60_000)
        fun TravelStepResult.landed() = emittedEvents.any { it.eventType == TravelEventType.LANDED_FLIGHT.wireValue }
        val rail = TravelStateMachine()
        rail.evaluate(cityA)
        assertFalse("GPS-only gaps are not outages", rail.evaluate(cityB.copy(speedMps = 78.0)).landed())
        assertFalse("A delayed fix cannot rewrite the route", rail.evaluate(cityA).landed())
        val terminal = listOf(
            TripPlan(mode = "rail"),
            TripPlan(status = "completed"),
            TripPlan(status = "cancelled"),
            TripPlan(status = "landed"),
            TripPlan(status = "landed_flight"),
            TripPlan(departureAt = t0 / 1000.0 + 86_400),
        )
        terminal.forEach { plan ->
            val detector = TravelStateMachine()
            detector.evaluate(cityA.copy(activeTripPlan = plan))
            detector.onNetworkConnectivityChanged(false, t0 + 1_000)
            assertFalse(detector.evaluate(cityB.copy(activeTripPlan = plan)).landed())
        }
        val stationary = TravelStateMachine()
        val waiting = cityA.copy(
            matchedPlace = PlaceMatchPayload(id = "2", matched = true, name = airportPlace.name, kind = "airport"),
            activeTripPlan = TripPlan(planId = "still-waiting", status = "boarding"),
        )
        stationary.evaluate(waiting)
        stationary.onAirplaneModeChanged(true, t0 + 60_000, waiting.activeTripPlan, TravelReactionMode.MILESTONES)
        assertFalse(stationary.evaluate(waiting.copy(timestampMs = t0 + 13 * 60_000)).landed())
        assertFalse(sm.evaluate(cityB).landed())
    }

    @Test
    fun barometerCabinAnalyzer_detectsAircraftCabinPressureDropAndTriggersFlightOffline() {
        val t0 = 1_764_850_000_000L
        // Gentle weather drift (1013 -> 1006 hPa): NOT a cabin climb
        val weatherDrift = BarometerCabinAnalyzer.analyze(
            listOf(
                BarometerSample(1013.2, t0),
                BarometerSample(1009.5, t0 + 10L * 60_000L),
                BarometerSample(1006.1, t0 + 20L * 60_000L),
            ),
            nowMs = t0 + 20L * 60_000L,
        )
        assertFalse(weatherDrift.cabinClimbDetected)
        assertFalse(BarometerCabinAnalyzer.analyze(
            listOf(BarometerSample(1012.0, t0), BarometerSample(810.0, t0 + 500L)),
        ).cabinClimbDetected)
        assertFalse(BarometerCabinAnalyzer.analyze(
            listOf(BarometerSample(1012.0, t0), BarometerSample(920.0, t0 + 500L), BarometerSample(810.0, t0 + 900L)),
        ).cabinClimbDetected)
        assertEquals(7.1, weatherDrift.pressureDropHpa, 0.2)

        // Real takeoff climb cabin depressurization (1012 -> 812 hPa = 200 hPa drop)
        val climb = BarometerCabinAnalyzer.analyze(
            listOf(
                BarometerSample(1012.4, t0),
                BarometerSample(935.0, t0 + 6L * 60_000L),
                BarometerSample(812.0, t0 + 15L * 60_000L),
            ),
            nowMs = t0 + 15L * 60_000L,
        )
        assertTrue(climb.cabinClimbDetected)
        assertEquals(812.0, climb.latestHpa!!, 0.1)
        assertEquals(200.4, climb.pressureDropHpa, 0.2)

        // Feed cabin climb directly into TravelStateMachine -> emits flight_offline even without airplane mode!
        val sm = TravelStateMachine()
        val res = sm.evaluate(
            TravelObservation(
                latitude = airportPlace.latitude,
                longitude = airportPlace.longitude,
                altitudeMeters = 2400.0,
                speedMps = 45.0,
                timestampMs = t0 + 15L * 60_000L,
                baroHpa = climb.latestHpa,
                cabinPressureDropHpa = climb.pressureDropHpa,
                cabinClimbDetected = climb.cabinClimbDetected,
                airplaneModeOn = false,
                reactionMode = TravelReactionMode.ACTIVE,
            ),
            barometerAvailable = true,
        )
        assertEquals(TravelPhase.IN_FLIGHT, res.phase)
        assertEquals(1, res.emittedEvents.size)
        assertEquals(TravelEventType.FLIGHT_OFFLINE.wireValue, res.emittedEvents[0].eventType)
        assertEquals("active", res.emittedEvents[0].reactionMode)
        assertTrue(res.snapshot.cabinPressureDropDetected)
    }

    @Test
    fun travelStateMachine_emitsArrivedDestinationAndArrivedHomeWithUniqueIds() {
        val sm = TravelStateMachine()
        val t0 = 1_764_900_000_000L

        // Depart home
        val dep = sm.evaluate(
            TravelObservation(
                latitude = 31.2200,
                longitude = 121.4850,
                speedMps = 10.0,
                timestampMs = t0,
                motionState = MotionState.DRIVING,
                geofenceEvent = GeofenceEventType.EXIT,
                savedPlaces = listOf(homePlace, workPlace),
                resolvedCity = "晴川",
            ),
        )
        assertEquals(TravelEventType.DEPARTED.wireValue, dep.emittedEvents.single().eventType)

        // Enter work saved place -> arrived_destination
        val dest = sm.evaluate(
            TravelObservation(
                latitude = workPlace.latitude,
                longitude = workPlace.longitude,
                speedMps = 0.2,
                timestampMs = t0 + 15L * 60_000L,
                motionState = MotionState.STATIONARY,
                geofenceEvent = GeofenceEventType.ENTER,
                matchedPlace = PlaceMatchPayload(id = "3", matched = true, name = workPlace.name, kind = "work"),
                savedPlaces = listOf(homePlace, workPlace),
                resolvedCity = "晴川",
            ),
        )
        assertEquals(TravelEventType.ARRIVED_DESTINATION.wireValue, dest.emittedEvents.single().eventType)

        // Depart work and enter home -> arrived_home
        val depWork = sm.evaluate(
            TravelObservation(
                latitude = 31.2150,
                longitude = 121.5000,
                speedMps = 11.0,
                timestampMs = t0 + 40L * 60_000L,
                motionState = MotionState.DRIVING,
                geofenceEvent = GeofenceEventType.EXIT,
                savedPlaces = listOf(homePlace, workPlace),
                resolvedCity = "晴川",
            ),
        )
        assertEquals(TravelEventType.DEPARTED.wireValue, depWork.emittedEvents.single().eventType)

        val homeArr = sm.evaluate(
            TravelObservation(
                latitude = homePlace.latitude,
                longitude = homePlace.longitude,
                speedMps = 0.0,
                timestampMs = t0 + 55L * 60_000L,
                motionState = MotionState.STATIONARY,
                geofenceEvent = GeofenceEventType.ENTER,
                matchedPlace = PlaceMatchPayload(id = "1", matched = true, name = homePlace.name, kind = "home"),
                savedPlaces = listOf(homePlace, workPlace),
                resolvedCity = "晴川",
            ),
        )
        assertEquals(TravelPhase.IDLE, homeArr.phase)
        assertEquals(TravelEventType.ARRIVED_HOME.wireValue, homeArr.emittedEvents.single().eventType)
        assertNotEquals(dep.emittedEvents.single().eventId, homeArr.emittedEvents.single().eventId)
    }

    @Test
    fun motionGeofenceEngine_duplicateEvaluationGuardPreservesGeofenceEvent() {
        val engine = MotionGeofenceEngine()
        val ts = 1_764_950_000_000L

        val first = engine.evaluate(
            latitude = homePlace.latitude,
            longitude = homePlace.longitude,
            speedMps = 0.0f,
            accuracyMeters = 10f,
            timestampMs = ts,
            savedPlaces = listOf(homePlace),
        )
        assertEquals(GeofenceEventType.ENTER, first.geofenceEvent)
        assertTrue(first.matchedPlace.matched)

        // Back-to-back evaluation of the exact same fix must NOT wipe ENTER or re-mutate hysteresis!
        val duplicate = engine.evaluate(
            latitude = homePlace.latitude,
            longitude = homePlace.longitude,
            speedMps = 0.0f,
            accuracyMeters = 10f,
            timestampMs = ts,
            savedPlaces = listOf(homePlace),
        )
        assertEquals(first, duplicate)
        assertEquals(GeofenceEventType.ENTER, duplicate.geofenceEvent)
    }

    @Test
    fun appActivityClassifier_classifiesNavigationAndTravelPackagesWithoutLeakingPrivateApps() {
        val navPackages = listOf(
            "com.autonavi.minimap" to "高德地图",
            "com.baidu.BaiduMap" to "百度地图",
            "com.google.android.apps.maps" to "Google Maps",
            "com.tencent.map" to "腾讯地图",
        )
        navPackages.forEach { (pkg, expectedLabel) ->
            val classified = AppActivityClassifier.classify(pkg, privacyMode = true)
            assertEquals("Expected navigation category for $pkg", "navigation", classified.category)
            assertEquals(expectedLabel, classified.appLabel)
            assertFalse(classified.isPrivateRedacted)
            assertTrue(classified.isNavigationOrTravelApp)
        }

        val travelPackages = listOf(
            "com.umetrip.android.msky.app" to "航旅纵横",
            "com.veryzhun.pro" to "飞常准",
            "com.MobileTicket" to "铁路12306",
            "com.sdu.didi.psnger" to "滴滴出行",
            "ctrip.android.view" to "携程旅行",
        )
        travelPackages.forEach { (pkg, expectedLabel) ->
            val classified = AppActivityClassifier.classify(pkg, privacyMode = true)
            assertEquals("Expected travel category for $pkg", "travel", classified.category)
            assertEquals(expectedLabel, classified.appLabel)
            assertFalse(classified.isPrivateRedacted)
            assertTrue(classified.isNavigationOrTravelApp)
        }

        // Private messaging / banking apps remain strictly redacted
        val bank = AppActivityClassifier.classify("com.eg.android.alipaygphone", privacyMode = true)
        assertTrue(bank.isPrivateRedacted)
        assertEquals("private", bank.category)
    }

    @Test
    fun gatewayApiClient_supportsTravelEventPlanCrudLocationEnrichmentAndGraceful404Fallback() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            val client = GatewayApiClient(OkHttpClient(), json)
            val baseUrl = server.url("/").toString().trimEnd('/')

            // 1. POST /travel/event (200 OK)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"accepted":true,"deduplicated":false,"event_id":"utrv_abc","phase":"in_flight"}}"""),
            )
            val eventRes = client.uploadTravelEvent(
                baseUrl = baseUrl,
                sessionToken = "tok_live",
                request = TravelEventUploadRequest(
                    eventId = "utrv_abc",
                    eventType = "flight_offline",
                    occurredAt = 1764750000.0,
                    mode = "flight",
                    fromPlace = TravelPlaceRef("星港机场", "airport", "晴川"),
                    toPlace = TravelPlaceRef("海港机场", "airport", "海港城"),
                    lat = 31.14431234,
                    lng = 121.80831234,
                    reactionMode = "milestones",
                ),
            )
            assertTrue(eventRes is GatewayResult.Success)
            val eventData = (eventRes as GatewayResult.Success).data
            assertTrue(eventData.accepted)
            assertFalse(eventData.serverUnsupported)
            assertEquals("in_flight", eventData.phase)

            val recordedEventReq = server.takeRequest()
            assertEquals("POST", recordedEventReq.method)
            assertEquals("/travel/event", recordedEventReq.path)
            val eventBody = recordedEventReq.body.readUtf8()
            assertFalse(eventBody.contains("trail_points"))
            assertTrue(eventBody.contains("\"event_type\":\"flight_offline\""))
            assertTrue(eventBody.contains("\"type\":\"flight_offline\""))
            assertTrue(eventBody.contains("\"reaction_mode\":\"milestones\""))
            assertTrue(eventBody.contains("31.144312"))

            // 2. POST /travel/plan & GET /travel/plan & DELETE /travel/plan
            val plan = TripPlan(
                planId = "tplan_1",
                title = "CA1820 前往海港城",
                mode = "flight",
                flightNo = "CA1820",
                originCity = "晴川",
                destCity = "海港城",
                status = "planned",
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"plan":{"plan_id":"tplan_1","title":"CA1820 前往海港城","mode":"flight","flight_no":"CA1820","origin_city":"晴川","dest_city":"海港城","status":"planned"}}}"""),
            )
            val saveRes = client.saveTravelPlan(baseUrl, "tok_live", plan)
            assertTrue(saveRes is GatewayResult.Success)
            assertEquals("CA1820", (saveRes as GatewayResult.Success).data.flightNo)
            assertEquals("/travel/plan", server.takeRequest().path)

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ok":true,"data":{"plan":{"plan_id":"tplan_1","title":"CA1820 前往海港城","mode":"flight","flight_no":"CA1820","origin_city":"晴川","dest_city":"海港城","status":"in_transit"}}}"""),
            )
            val fetchRes = client.fetchTravelPlan(baseUrl, "tok_live")
            assertTrue(fetchRes is GatewayResult.Success)
            assertEquals("in_transit", (fetchRes as GatewayResult.Success).data?.status)
            assertEquals("GET", server.takeRequest().method)

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            val delRes = client.deleteTravelPlan(baseUrl, "tok_live", "tplan_1")
            assertTrue(delRes is GatewayResult.Success)
            val delReq = server.takeRequest()
            assertEquals("DELETE", delReq.method)
            assertTrue(delReq.path!!.startsWith("/travel/plan"))

            // 3. Additive travel fields on POST /location
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"available":true}}"""))
            val locRes = client.uploadLocation(
                baseUrl = baseUrl,
                sessionToken = "tok_live",
                request = LocationUploadRequest(
                    latitude = 31.144312,
                    longitude = 121.808312,
                    provider = "gps",
                    coordSystem = "wgs84",
                    accuracyM = 8.0,
                    capturedAt = 1764750000.0,
                    travelPhase = "airport",
                    travelMode = "car",
                    baroHpa = 1012.3,
                    airplaneMode = false,
                ),
            )
            assertTrue(locRes is GatewayResult.Success)
            val locBody = server.takeRequest().body.readUtf8()
            assertTrue(locBody.contains("\"travel_phase\":\"airport\""))
            assertTrue(locBody.contains("\"travel_mode\":\"car\""))
            assertTrue(locBody.contains("\"baro_hpa\":1012.3"))
            assertTrue(locBody.contains("\"airplane_mode\":false"))

            // 4. Graceful 404 fallback when older gateway doesn't expose /travel/* yet
            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"ok":false}"""))
            val fallbackEvent = client.uploadTravelEvent(
                baseUrl = baseUrl,
                sessionToken = "tok_live",
                request = TravelEventUploadRequest(
                    eventId = "utrv_legacy",
                    eventType = "departed",
                    occurredAt = 1764750000.0,
                ),
            )
            assertTrue(fallbackEvent is GatewayResult.Success)
            assertTrue((fallbackEvent as GatewayResult.Success).data.serverUnsupported)

            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"ok":false}"""))
            val fallbackPlan = client.fetchTravelPlan(baseUrl, "tok_live")
            assertTrue(fallbackPlan is GatewayResult.Success)
            assertNull((fallbackPlan as GatewayResult.Success).data)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun compactCardHeaderRhythm_eliminates48dpBloatAcrossAllFiveTabsAndFormatsTravelCopy() {
        // Verify shared rhythm metrics align with PrivacyBadge (~26-28dp pill, 32dp icon, 10dp spacing)
        assertEquals(5f, CardHeaderRhythmSpec.PillVerticalPadding.value, 1e-4f)
        assertEquals(10f, CardHeaderRhythmSpec.PillHorizontalPadding.value, 1e-4f)
        assertEquals(32f, CardHeaderRhythmSpec.CircleIconButtonSize.value, 1e-4f)
        assertEquals(10f, CardHeaderRhythmSpec.HeaderToBodySpacing.value, 1e-4f)

        // Verify HomeScreen, MapStageScreen, SettingsScreen, TogetherHubScreen use compact controls
        val mainDir = resolveMainJavaDir()
        val homeSrc = File(mainDir, "com/companion/space/feature/home/HomeScreen.kt").readText()
        val mapSrc = File(mainDir, "com/companion/space/feature/map/MapStageScreen.kt").readText()
        val settingsSrc = File(mainDir, "com/companion/space/feature/settings/SettingsScreen.kt").readText()
        val togetherSrc = File(mainDir, "com/companion/space/feature/together/TogetherHubScreen.kt").readText()

        val journalCardBlock = homeSrc.substringAfter("private fun OfflineJournalCard(")
            .substringBefore("private fun DiaryEntryListItem(")
        assertTrue("OfflineJournalCard must use CompactActionPill", journalCardBlock.contains("CompactActionPill("))
        assertFalse("OfflineJournalCard must NOT use 48dp TextButton", journalCardBlock.contains("TextButton("))
        assertTrue(journalCardBlock.contains("CardHeaderRhythmSpec.HeaderToBodySpacing"))

        val bareIconButtonRegex = Regex("(?<![A-Za-z])IconButton\\(")
        val sceneStageBlock = mapSrc.substringAfter("private fun NativeSceneStageContent(")
            .substringBefore("private fun IndoorStageContent(")
        val mapCreativeSrc = File(mainDir, "com/companion/space/feature/map/MapCreativeComponents.kt").readText()
        val windowCardBlock = mapCreativeSrc.substringAfter("internal fun WindowPeerAtmosphereCard(")
            .substringBefore("internal fun MapStoryArcStrip(")
        assertTrue(
            "NativeSceneStageContent / WindowPeerAtmosphereCard must use CompactCircleIconButton",
            sceneStageBlock.contains("CompactCircleIconButton(onClick = onRefreshScene)") ||
                windowCardBlock.contains("CompactCircleIconButton(onClick = onRefreshScene)"),
        )
        assertFalse("NativeSceneStageContent must NOT use bare IconButton", bareIconButtonRegex.containsMatchIn(sceneStageBlock))
        assertFalse("WindowPeerAtmosphereCard must NOT use bare IconButton", bareIconButtonRegex.containsMatchIn(windowCardBlock))

        val indoorStageBlock = mapSrc.substringAfter("private fun IndoorStageContent(")
            .substringBefore("private fun SceneChatHistoryCard(")
        assertTrue("IndoorStageContent must use CompactCircleIconButton", indoorStageBlock.contains("CompactCircleIconButton(onClick = onRefreshScene)"))
        assertFalse("IndoorStageContent must NOT use bare IconButton", bareIconButtonRegex.containsMatchIn(indoorStageBlock))

        assertTrue("SettingsScreen haptic test must use CompactActionPill", settingsSrc.contains("text = \"试震\""))
        assertTrue("SettingsScreen avatar reset must use CompactActionPill", settingsSrc.contains("text = \"恢复自动同步电脑端头像\""))
        assertFalse("TogetherHubScreen error bar must NOT use TextButton", togetherSrc.contains("TextButton("))

        // Verify TravelCardCopy formatting
        val idleCopy = TravelCardCopy.formatCompactEntryPill(TravelLiveSnapshot())
        assertEquals("出行计划", idleCopy)
        val flightCopy = TravelCardCopy.formatCompactEntryPill(
            TravelLiveSnapshot(
                phase = "in_flight",
                mode = "flight",
                activePlan = TripPlan(mode = "flight", flightNo = "CA1820", destCity = "海港城"),
            ),
        )
        assertEquals("CA1820 飞行中", flightCopy)
        assertNotNull(TravelCardCopy.iconForMode("flight"))
    }

    private fun resolveMainJavaDir(): File {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
        )
        return candidates.first { it.exists() }
    }
}
