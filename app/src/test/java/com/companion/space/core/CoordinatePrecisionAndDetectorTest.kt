package com.companion.space.core

import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.location.GeofenceEventType
import com.companion.space.core.location.LocationPowerMode
import com.companion.space.core.location.MotionGeofenceEngine
import com.companion.space.core.location.MotionState
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.SavedPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinatePrecisionAndDetectorTest {

    @Test
    fun preservesFullSixDecimalPrecisionWithoutThreeDecimalTruncation() {
        val lat = 39.93451234
        val lon = 116.45512389

        val roundedLat = CoordinateSystemDetector.roundSixDecimals(lat)
        val roundedLon = CoordinateSystemDetector.roundSixDecimals(lon)

        assertEquals(39.934512, roundedLat, 1e-9)
        assertEquals(116.455124, roundedLon, 1e-9)
        assertEquals("39.934512", CoordinateSystemDetector.formatSixDecimals(lat))
        assertEquals("116.455124", CoordinateSystemDetector.formatSixDecimals(lon))
        // Must NEVER truncate to 3 decimals like 39.935 / 116.455
        assertTrue(roundedLat != 39.935)
        assertTrue(roundedLon != 116.455)
    }

    @Test
    fun detectsWgs84VsGcj02ByProviderRegionAndExplicitOverride() {
        // Beijing (Mainland China)
        val bjLat = 39.934512
        val bjLon = 116.455123
        assertTrue(CoordinateSystemDetector.isInChinaMainland(bjLat, bjLon))

        // Hardware GPS is ALWAYS WGS-84 even inside China
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(bjLat, bjLon, "gps", CoordSystemMode.AUTO, vendorChinaNlp = true),
        )
        // Vendor China network provider -> GCJ-02
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(bjLat, bjLon, "network", CoordSystemMode.AUTO, vendorChinaNlp = true),
        )
        // Fused provider on China vendor NLP -> GCJ-02; non-China NLP -> WGS-84
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(bjLat, bjLon, "fused", CoordSystemMode.AUTO, vendorChinaNlp = true),
        )
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(bjLat, bjLon, "fused", CoordSystemMode.AUTO, vendorChinaNlp = false),
        )

        // London (outside China) -> ALWAYS WGS-84 under AUTO
        val lonLat = 51.507400
        val lonLng = -0.127800
        assertFalse(CoordinateSystemDetector.isInChinaMainland(lonLat, lonLng))
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(lonLat, lonLng, "network", CoordSystemMode.AUTO, vendorChinaNlp = true),
        )

        // Explicit user overrides ALWAYS win
        assertEquals(
            "wgs84",
            CoordinateSystemDetector.detectCoordSystem(bjLat, bjLon, "network", CoordSystemMode.WGS84, vendorChinaNlp = true),
        )
        assertEquals(
            "gcj02",
            CoordinateSystemDetector.detectCoordSystem(bjLat, bjLon, "gps", CoordSystemMode.GCJ02, vendorChinaNlp = false),
        )
    }

    @Test
    fun haversineDistanceBeijingToLondonIsApproximately8140Km() {
        val distanceKm = CoordinateSystemDetector.distanceKm(
            lat1 = 39.9042,
            lon1 = 116.4074,
            lat2 = 51.5074,
            lon2 = -0.1278,
        )
        assertTrue("Expected ~8140 km, actual=$distanceKm", distanceKm in 8100.0..8180.0)
    }

    @Test
    fun stationaryInsideHomeGeofenceReleasesGpsAndReEngagesOnExit() {
        val engine = MotionGeofenceEngine(dwellThresholdMs = 180_000L)
        val home = SavedPlace(
            id = 1L,
            name = "温馨小窝",
            kind = "home",
            latitude = 39.934512,
            longitude = 116.455123,
            radiusMeters = 150f,
        )

        // 1. Arrive home & stationary -> ENTER + LOW_POWER_GEOFENCE (GPS released!)
        val t0 = 1_700_000_000_000L
        val enterDecision = engine.evaluate(
            latitude = 39.934520,
            longitude = 116.455130,
            speedMps = 0.0f,
            accuracyMeters = 8f,
            timestampMs = t0,
            savedPlaces = listOf(home),
        )
        assertEquals(GeofenceEventType.ENTER, enterDecision.geofenceEvent)
        assertEquals(MotionState.STATIONARY, enterDecision.motionState)
        assertEquals(LocationPowerMode.LOW_POWER_GEOFENCE, enterDecision.powerMode)
        assertTrue(enterDecision.shouldReleaseGps)
        assertTrue(enterDecision.matchedPlace.matched)
        assertEquals("温馨小窝", enterDecision.matchedPlace.name)

        // 2. Still stationary 4 minutes later -> DWELL + GPS stays released
        val dwellDecision = engine.evaluate(
            latitude = 39.934525,
            longitude = 116.455128,
            speedMps = 0.0f,
            accuracyMeters = 10f,
            timestampMs = t0 + 240_000L,
            savedPlaces = listOf(home),
        )
        assertEquals(GeofenceEventType.DWELL, dwellDecision.geofenceEvent)
        assertEquals(LocationPowerMode.LOW_POWER_GEOFENCE, dwellDecision.powerMode)
        assertTrue(dwellDecision.shouldReleaseGps)

        // 3. Walk outside home geofence (~500m away) over >=3 fixes & >=60s -> EXIT + WALKING + HIGH_ACCURACY_GPS!
        val out1 = engine.evaluate(
            latitude = 39.936800,
            longitude = 116.455123,
            speedMps = 1.4f,
            accuracyMeters = 6f,
            timestampMs = t0 + 300_000L,
            savedPlaces = listOf(home),
        )
        assertEquals(null, out1.geofenceEvent)
        assertTrue(out1.matchedPlace.matched)

        val out2 = engine.evaluate(
            latitude = 39.938000,
            longitude = 116.455123,
            speedMps = 1.4f,
            accuracyMeters = 6f,
            timestampMs = t0 + 330_000L,
            savedPlaces = listOf(home),
        )
        assertEquals(null, out2.geofenceEvent)
        assertTrue(out2.matchedPlace.matched)

        val exitDecision = engine.evaluate(
            latitude = 39.939200,
            longitude = 116.455123,
            speedMps = 1.4f,
            accuracyMeters = 6f,
            timestampMs = t0 + 365_000L,
            savedPlaces = listOf(home),
        )
        assertEquals(GeofenceEventType.EXIT, exitDecision.geofenceEvent)
        assertEquals(MotionState.WALKING, exitDecision.motionState)
        assertEquals(LocationPowerMode.HIGH_ACCURACY_GPS, exitDecision.powerMode)
        assertFalse(exitDecision.shouldReleaseGps)
        assertFalse(exitDecision.matchedPlace.matched)
    }

    @Test
    fun significantMotionWakesGpsFromLowPowerGeofence() {
        val engine = MotionGeofenceEngine()
        val home = SavedPlace(
            id = 2L,
            name = "家",
            kind = "home",
            latitude = 39.934512,
            longitude = 116.455123,
            radiusMeters = 120f,
        )
        val decision = engine.evaluate(
            latitude = 39.934512,
            longitude = 116.455123,
            speedMps = 0f,
            accuracyMeters = 12f,
            timestampMs = 1_700_000_000_000L,
            savedPlaces = listOf(home),
        )
        assertEquals(LocationPowerMode.LOW_POWER_GEOFENCE, decision.powerMode)

        val wokenMode = engine.onSignificantMotionTriggered()
        assertEquals(LocationPowerMode.HIGH_ACCURACY_GPS, wokenMode)
    }
}
