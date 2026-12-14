package com.companion.space.core.travel

import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.location.GeofenceEventType
import com.companion.space.core.location.MotionState
import com.companion.space.core.model.PlaceMatchPayload
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TravelPlaceRef
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.model.TripPlan
import java.util.UUID
import kotlin.math.abs
import kotlin.math.round

enum class TravelPhase(val wireValue: String, val label: String) {
    IDLE("idle", "常态待机"),
    DEPARTED("departed", "刚刚出发"),
    COMMUTING("commuting", "行程途中"),
    AIRPORT("airport", "机场候机"),
    IN_FLIGHT("in_flight", "航班飞行中"),
    ARRIVED("arrived", "刚刚抵达"),
}

enum class TravelMode(val wireValue: String, val label: String) {
    WALK("walk", "步行"),
    BIKE("bike", "骑行"),
    CAR("car", "驾车打车"),
    TRANSIT("transit", "公交地铁"),
    RAIL("rail", "高铁火车"),
    FLIGHT("flight", "航班"),
    UNKNOWN("unknown", "出行");

    companion object {
        fun fromWire(raw: String?): TravelMode =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

enum class TravelEventType(val wireValue: String) {
    DEPARTED("departed"),
    COMMUTING("commuting"),
    ARRIVED_AIRPORT("arrived_airport"),
    FLIGHT_OFFLINE("flight_offline"),
    LANDED_FLIGHT("landed_flight"),
    ARRIVED_HOME("arrived_home"),
    ARRIVED_DESTINATION("arrived_destination"),
}

data class TravelObservation(
    val latitude: Double,
    val longitude: Double,
    val coordSystem: String = "wgs84",
    val altitudeMeters: Double? = null,
    val speedMps: Double = 0.0,
    val accuracyMeters: Float = 15f,
    val timestampMs: Long,
    val motionState: MotionState = MotionState.UNKNOWN,
    val geofenceEvent: GeofenceEventType? = null,
    val matchedPlace: PlaceMatchPayload = PlaceMatchPayload(),
    val savedPlaces: List<SavedPlace> = emptyList(),
    val resolvedCity: String = "",
    val resolvedPlaceLabel: String = "",
    val baroHpa: Double? = null,
    val cabinPressureDropHpa: Double = 0.0,
    val cabinClimbDetected: Boolean = false,
    val airplaneModeOn: Boolean = false,
    val isNetworkOnline: Boolean = true,
    val foregroundAppCategory: String? = null,
    val activeTripPlan: TripPlan? = null,
    val reactionMode: TravelReactionMode = TravelReactionMode.MILESTONES,
)

data class TravelStepResult(
    val phase: TravelPhase,
    val mode: TravelMode,
    val emittedEvents: List<TravelEventUploadRequest>,
    val snapshot: TravelLiveSnapshot,
)

/**
 * Pure, deterministic multi-sensor travel & flight state machine.
 *
 * Fuses:
 * - GPS speed, altitude, displacement & geofence transitions (`home`/`work`/`airport`)
 * - Optional hardware barometer cabin pressurization drops (`Sensor.TYPE_PRESSURE`)
 * - Airplane mode transitions (`Settings.Global.AIRPLANE_MODE_ON`)
 * - Network offline-gap jump detection (`offline >= 35min` & `displacement >= 250km` & `avg >= 250km/h` -> `landed_flight`)
 * - Active `TripPlan` & opt-in foreground `navigation`/`travel` package-category hints
 *
 * Strictly deduplicates milestones with unique `utrv_<uuid>` event IDs and respects user's
 * 3-mode [TravelReactionMode] (`silent` / `milestones` / `active`).
 */
class TravelStateMachine(
    private val eventIdFactory: () -> String = { "utrv_${UUID.randomUUID().toString().replace("-", "").take(16)}" },
) {
    private var phase: TravelPhase = TravelPhase.IDLE
    private var mode: TravelMode = TravelMode.UNKNOWN

    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var lastAccuracyMeters: Float = 15f
    private var lastTimestampMs: Long = 0L
    private var lastCity: String = ""
    private var lastPlaceRef: TravelPlaceRef? = null

    private var tripOriginPlace: TravelPlaceRef? = null
    private var tripStartAtMs: Long = 0L
    private var tripDistanceKm: Double = 0.0
    private var stationarySinceMs: Long = 0L
    private var nonStationaryGraceCount: Int = 0

    // Sustained moving departure candidate (replaces single-fix / 350m COMMUTING trigger)
    private var movingCandidateSinceMs: Long = 0L
    private var movingCandidateOriginLat: Double? = null
    private var movingCandidateOriginLon: Double? = null

    // Mode downgrade confirmation window (allows mode downgrade after sustained lower-speed window)
    private var pendingLowerMode: TravelMode? = null
    private var lowerModeSinceMs: Long = 0L

    private var lastAirportPlace: TravelPlaceRef? = null
    private var lastAirportSeenAtMs: Long = 0L
    private var airportEventReportedForName: String = ""

    private var offlineStartedAtMs: Long = 0L
    private var reconnectedAtMs: Long = 0L
    private var lastNetworkEventMs: Long = 0L
    private var flightOfflineReportedAtMs: Long = 0L
    private var lastCommuteEventAtMs: Long = 0L
    private var lastCommuteEventDistanceKm: Double = 0.0

    private val lastEventAtByType = mutableMapOf<TravelEventType, Long>()
    private val trailBuffer = ArrayDeque<List<Double>>() // [lat, lng, epoch_sec], bounded <= 64
    private val trailAccuracies = ArrayDeque<Float>()
    private val recentTrailSpeeds = ArrayDeque<Double>() // W=7 Hampel/MAD speed window

    private var lastEmittedEventType: String = ""
    private var lastEmittedEventAtMs: Long = 0L

    fun currentPhase(): TravelPhase = phase
    fun currentMode(): TravelMode = mode
    internal fun currentTrailPoints(): List<List<Double>> = trailBuffer.toList()

    fun forgetPlace(names: Set<String>) {
        if (lastPlaceRef?.name in names) lastPlaceRef = null
        if (lastAirportPlace?.name in names) lastAirportPlace = null
        if (tripOriginPlace?.name in names) tripOriginPlace = null
        if (airportEventReportedForName in names) airportEventReportedForName = ""
    }

    fun reset() {
        phase = TravelPhase.IDLE
        mode = TravelMode.UNKNOWN
        lastLat = null
        lastLon = null
        lastAccuracyMeters = 15f
        lastTimestampMs = 0L
        lastCity = ""
        lastPlaceRef = null
        tripOriginPlace = null
        tripStartAtMs = 0L
        tripDistanceKm = 0.0
        stationarySinceMs = 0L
        nonStationaryGraceCount = 0
        movingCandidateSinceMs = 0L
        movingCandidateOriginLat = null
        movingCandidateOriginLon = null
        pendingLowerMode = null
        lowerModeSinceMs = 0L
        lastAirportPlace = null
        lastAirportSeenAtMs = 0L
        airportEventReportedForName = ""
        offlineStartedAtMs = 0L
        reconnectedAtMs = 0L
        lastNetworkEventMs = 0L
        flightOfflineReportedAtMs = 0L
        lastCommuteEventAtMs = 0L
        lastCommuteEventDistanceKm = 0.0
        lastEventAtByType.clear()
        clearTrailBuffers()
        lastEmittedEventType = ""
        lastEmittedEventAtMs = 0L
    }

    fun onNetworkConnectivityChanged(isOnline: Boolean, timestampMs: Long) {
        if (timestampMs < lastNetworkEventMs) return
        lastNetworkEventMs = timestampMs
        if (!isOnline) {
            if (offlineStartedAtMs == 0L || reconnectedAtMs != 0L) offlineStartedAtMs = timestampMs
            reconnectedAtMs = 0L
        } else if (offlineStartedAtMs > 0L && reconnectedAtMs == 0L) {
            reconnectedAtMs = timestampMs
        }
    }

    /**
     * Immediate transition hook when Airplane Mode switches ON before GPS stops.
     * Emits `flight_offline` if the user was recently at an airport, has an active flight plan,
     * or shows hardware barometer cabin pressurization drop.
     */
    fun onAirplaneModeChanged(
        airplaneModeOn: Boolean,
        timestampMs: Long,
        activeTripPlan: TripPlan?,
        reactionMode: TravelReactionMode,
        baroHpa: Double? = null,
        cabinClimbDetected: Boolean = false,
        barometerAvailable: Boolean = false,
    ): TravelStepResult {
        val events = mutableListOf<TravelEventUploadRequest>()
        if (airplaneModeOn) {
            onNetworkConnectivityChanged(false, timestampMs)
            val recentAirport = lastAirportSeenAtMs > 0L &&
                (timestampMs - lastAirportSeenAtMs) in 0L..RECENT_AIRPORT_WINDOW_MS
            val activeFlightPlan = activeTripPlan?.isFlightPlanActive(timestampMs) == true
            val shouldEnterInFlight = phase != TravelPhase.IN_FLIGHT && timestampMs >= lastTimestampMs &&
                (activeTripPlan == null || activeFlightPlan) &&
                (cabinClimbDetected || recentAirport && activeFlightPlan)

            if (shouldEnterInFlight && canEmitEvent(TravelEventType.FLIGHT_OFFLINE, timestampMs, COOLDOWN_FLIGHT_OFFLINE_MS)) {
                phase = TravelPhase.IN_FLIGHT
                mode = TravelMode.FLIGHT
                flightOfflineReportedAtMs = timestampMs
                if (tripStartAtMs == 0L) tripStartAtMs = timestampMs
                val fromRef = lastAirportPlace
                    ?: activeTripPlan?.originCity?.takeIf { it.isNotBlank() }?.let {
                        TravelPlaceRef(name = it, kind = "airport", city = it)
                    }
                    ?: lastPlaceRef
                val toRef = activeTripPlan?.destCity?.takeIf { it.isNotBlank() }?.let {
                    TravelPlaceRef(name = it, kind = "airport", city = it)
                }
                events += buildEvent(
                    type = TravelEventType.FLIGHT_OFFLINE,
                    timestampMs = timestampMs,
                    mode = TravelMode.FLIGHT,
                    fromPlace = fromRef,
                    toPlace = toRef,
                    lat = lastLat,
                    lng = lastLon,
                    coordSystem = "wgs84",
                    altitudeM = null,
                    speedMps = null,
                    distanceKm = tripDistanceKm.takeIf { it > 0.0 },
                    durationMin = elapsedMinutes(tripStartAtMs, timestampMs),
                    offlineGapMin = 0,
                    confidence = if (recentAirport || activeFlightPlan) 0.94 else 0.86,
                    tripPlanId = activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                    reactionMode = reactionMode,
                )
            }
        }
        return TravelStepResult(
            phase = phase,
            mode = mode,
            emittedEvents = events,
            snapshot = buildSnapshot(
                baroHpa = baroHpa,
                barometerAvailable = barometerAvailable,
                cabinClimbDetected = cabinClimbDetected,
                airplaneModeOn = airplaneModeOn,
                activeTripPlan = activeTripPlan,
                reactionMode = reactionMode,
            ),
        )
    }

    /**
     * Unified Wi-Fi Home Anchor arrival hook sharing the exact same [COOLDOWN_ARRIVED_HOME_MS]
     * (30 min) deduplication window and trip reset as GPS geofence `arrived_home`, preventing
     * double home-arrival messages/memories when Wi-Fi and GPS fire back-to-back.
     */
    fun onWifiHomeArrived(
        timestampMs: Long,
        modeHint: TravelMode = TravelMode.UNKNOWN,
        homePlaceName: String = "家",
        activeTripPlan: TripPlan? = null,
        reactionMode: TravelReactionMode = TravelReactionMode.MILESTONES,
        proactiveTravelModeWire: String? = null,
        baroHpa: Double? = null,
        cabinClimbDetected: Boolean = false,
        airplaneModeOn: Boolean = false,
        barometerAvailable: Boolean = false,
    ): TravelStepResult {
        val events = mutableListOf<TravelEventUploadRequest>()
        if (canEmitEvent(TravelEventType.ARRIVED_HOME, timestampMs, COOLDOWN_ARRIVED_HOME_MS)) {
            val homeRef = TravelPlaceRef(
                name = homePlaceName.trim().ifBlank { "家" },
                kind = "home",
                city = lastCity,
            )
            val resolvedMode = when {
                mode != TravelMode.UNKNOWN -> mode
                modeHint != TravelMode.UNKNOWN -> modeHint
                else -> TravelMode.UNKNOWN
            }
            events += buildEvent(
                type = TravelEventType.ARRIVED_HOME,
                timestampMs = timestampMs,
                mode = resolvedMode,
                fromPlace = tripOriginPlace ?: lastPlaceRef,
                toPlace = homeRef,
                lat = lastLat,
                lng = lastLon,
                coordSystem = "wgs84",
                altitudeM = null,
                speedMps = null,
                distanceKm = roundTwoDecimals(tripDistanceKm).takeIf { it > 0.0 },
                durationMin = elapsedMinutes(tripStartAtMs, timestampMs),
                offlineGapMin = 0,
                confidence = 0.96,
                tripPlanId = activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                reactionMode = reactionMode,
            ).copy(
                proactiveTravelMode = proactiveTravelModeWire ?: reactionMode.toProactiveTravelMode().wireValue,
                source = "wifi_anchor",
            )
            phase = TravelPhase.IDLE
            mode = TravelMode.UNKNOWN
            tripOriginPlace = homeRef
            tripStartAtMs = 0L
            tripDistanceKm = 0.0
            stationarySinceMs = timestampMs
            nonStationaryGraceCount = 0
            movingCandidateSinceMs = 0L
            movingCandidateOriginLat = null
            movingCandidateOriginLon = null
            pendingLowerMode = null
            lowerModeSinceMs = 0L
            clearTrailBuffers()
            lastTimestampMs = maxOf(lastTimestampMs, timestampMs)
            lastPlaceRef = homeRef
        }
        return TravelStepResult(
            phase = phase,
            mode = mode,
            emittedEvents = events,
            snapshot = buildSnapshot(
                baroHpa = baroHpa,
                barometerAvailable = barometerAvailable,
                cabinClimbDetected = cabinClimbDetected,
                airplaneModeOn = airplaneModeOn,
                activeTripPlan = activeTripPlan,
                reactionMode = reactionMode,
            ),
        )
    }

    fun evaluate(
        obs: TravelObservation,
        barometerAvailable: Boolean = obs.baroHpa != null,
    ): TravelStepResult {
        // Exact duplicate fix guard
        val prevLat = lastLat
        val prevLon = lastLon
        if (prevLat != null &&
            prevLon != null &&
            (obs.timestampMs < lastTimestampMs ||
                obs.timestampMs == lastTimestampMs &&
                abs(obs.latitude - prevLat) < 1e-7 && abs(obs.longitude - prevLon) < 1e-7)
        ) {
            return TravelStepResult(
                phase = phase,
                mode = mode,
                emittedEvents = emptyList(),
                snapshot = buildSnapshot(
                    baroHpa = obs.baroHpa,
                    barometerAvailable = barometerAvailable,
                    cabinClimbDetected = obs.cabinClimbDetected,
                    airplaneModeOn = obs.airplaneModeOn,
                    activeTripPlan = obs.activeTripPlan,
                    reactionMode = obs.reactionMode,
                ),
            )
        }

        val events = mutableListOf<TravelEventUploadRequest>()
        val displacementMeters = if (prevLat != null && prevLon != null) {
            CoordinateSystemDetector.distanceMeters(prevLat, prevLon, obs.latitude, obs.longitude)
        } else {
            0.0
        }
        val displacementKm = displacementMeters / 1000.0
        val fixGapMs = if (lastTimestampMs > 0L && obs.timestampMs > lastTimestampMs) {
            obs.timestampMs - lastTimestampMs
        } else {
            0L
        }
        val reconnected = obs.isNetworkOnline && !obs.airplaneModeOn
        onNetworkConnectivityChanged(reconnected, obs.timestampMs)
        val effectiveOfflineGapMs = if (
            reconnected && offlineStartedAtMs > 0L &&
            obs.timestampMs - reconnectedAtMs in 0L..RECOVERY_FIX_WINDOW_MS
        ) {
            (reconnectedAtMs - offlineStartedAtMs).coerceAtLeast(0L)
        } else 0L
        val offlineGapMin = (effectiveOfflineGapMs / 60_000L).toInt()
        val avgJumpSpeedKmh = if (effectiveOfflineGapMs > 0L) {
            displacementKm / (effectiveOfflineGapMs / 3_600_000.0)
        } else {
            0.0
        }

        val currentCity = obs.resolvedCity.trim().ifBlank { lastCity }
        val currentPlaceRef = resolveCurrentPlaceRef(obs, currentCity)
        val atAirport = isAirportLocation(obs)
        val atHome = obs.matchedPlace.matched && obs.matchedPlace.kind.equals("home", ignoreCase = true)

        // A missing fix is not evidence of an offline flight. Require a plausible ground
        // arrival and independent evidence of travel before changing any flight plan.
        val recentAirport = lastAirportSeenAtMs > 0L &&
            (obs.timestampMs - lastAirportSeenAtMs) in 0L..RECENT_AIRPORT_WINDOW_MS
        val activeFlightPlan = obs.activeTripPlan?.isFlightPlanActive(obs.timestampMs) == true
        val flightPossible = obs.activeTripPlan == null || activeFlightPlan
        val sameAirport = atAirport && lastAirportPlace?.name?.let { it == currentPlaceRef?.name } == true
        val groundArrival = reconnected && flightPossible && !sameAirport &&
            obs.speedMps < 18.0 && !obs.cabinClimbDetected &&
            obs.accuracyMeters <= 250f && lastAccuracyMeters <= 250f
        val isFlightJumpLanding = groundArrival && prevLat != null &&
            offlineGapMin >= FLIGHT_OFFLINE_GAP_MIN &&
            displacementKm >= FLIGHT_JUMP_DISTANCE_KM &&
            avgJumpSpeedKmh in FLIGHT_JUMP_AVG_SPEED_KMH..1_300.0 &&
            (activeFlightPlan || recentAirport || atAirport || avgJumpSpeedKmh >= 450.0)
        val isInFlightRecoveryLanding = groundArrival && phase == TravelPhase.IN_FLIGHT &&
            flightOfflineReportedAtMs > 0L && obs.timestampMs - flightOfflineReportedAtMs >= 10L * 60_000L &&
            displacementKm >= 150.0 && (atAirport || activeFlightPlan || effectiveOfflineGapMs > 0L)

        if ((isFlightJumpLanding || isInFlightRecoveryLanding) &&
            canEmitEvent(TravelEventType.LANDED_FLIGHT, obs.timestampMs, COOLDOWN_LANDED_FLIGHT_MS)
        ) {
            val fromRef = lastAirportPlace
                ?: tripOriginPlace
                ?: obs.activeTripPlan?.originCity?.takeIf { it.isNotBlank() }?.let {
                    TravelPlaceRef(name = it, kind = "airport", city = it)
                }
                ?: lastPlaceRef
            val toRef = currentPlaceRef
                ?: obs.activeTripPlan?.destCity?.takeIf { it.isNotBlank() }?.let {
                    TravelPlaceRef(name = it, kind = "airport", city = it)
                }

            val totalKm = maxOf(tripDistanceKm + displacementKm, displacementKm)
            phase = TravelPhase.ARRIVED
            mode = TravelMode.FLIGHT
            offlineStartedAtMs = 0L
            reconnectedAtMs = 0L
            flightOfflineReportedAtMs = 0L
            events += buildEvent(
                type = TravelEventType.LANDED_FLIGHT,
                timestampMs = obs.timestampMs,
                mode = TravelMode.FLIGHT,
                fromPlace = fromRef,
                toPlace = toRef,
                lat = obs.latitude,
                lng = obs.longitude,
                coordSystem = obs.coordSystem,
                altitudeM = obs.altitudeMeters,
                speedMps = obs.speedMps,
                distanceKm = roundTwoDecimals(totalKm),
                durationMin = maxOf(offlineGapMin, elapsedMinutes(tripStartAtMs, obs.timestampMs)),
                offlineGapMin = offlineGapMin,
                confidence = if (isFlightJumpLanding) 0.96 else 0.90,
                tripPlanId = obs.activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                reactionMode = obs.reactionMode,
            )
            // Start a fresh post-flight ground leg from the arrival airport/city
            tripOriginPlace = toRef
            tripStartAtMs = obs.timestampMs
            tripDistanceKm = 0.0
            clearTrailBuffers()
            appendTrailPoint(obs)
            updateCursor(obs, currentCity, currentPlaceRef)
            return TravelStepResult(
                phase = phase,
                mode = mode,
                emittedEvents = events,
                snapshot = buildSnapshot(
                    baroHpa = obs.baroHpa,
                    barometerAvailable = barometerAvailable,
                    cabinClimbDetected = obs.cabinClimbDetected,
                    airplaneModeOn = obs.airplaneModeOn,
                    activeTripPlan = obs.activeTripPlan,
                    reactionMode = obs.reactionMode,
                ),
            )
        }

        // Clear stale offline window once online and not a flight jump
        if (reconnected) {
            offlineStartedAtMs = 0L
            reconnectedAtMs = 0L
            // Gate-delay recovery: if airplane mode was briefly toggled off while still at departure airport
            if (phase == TravelPhase.IN_FLIGHT && atAirport && displacementKm < 5.0 && !obs.cabinClimbDetected) {
                phase = TravelPhase.AIRPORT
                mode = TravelMode.UNKNOWN
                flightOfflineReportedAtMs = 0L
            }
        }

        // ------------------------------------------------------------------
        // 2. Airborne / Cabin Pressurization / Airplane Mode Takeoff Detection
        // ------------------------------------------------------------------
        val highAltitudeFlightGps = (obs.altitudeMeters ?: 0.0) >= 2500.0 && obs.speedMps >= 65.0
        val cabinPressureFlight = obs.cabinClimbDetected &&
            obs.baroHpa != null &&
            obs.baroHpa in BarometerCabinAnalyzer.CABIN_PLATEAU_LOW_HPA..BarometerCabinAnalyzer.CABIN_PLATEAU_HIGH_HPA
        val airplaneModeFlight = obs.airplaneModeOn && (atAirport || recentAirport) && activeFlightPlan

        if (phase != TravelPhase.IN_FLIGHT && flightPossible &&
            (cabinPressureFlight || highAltitudeFlightGps || airplaneModeFlight) &&
            canEmitEvent(TravelEventType.FLIGHT_OFFLINE, obs.timestampMs, COOLDOWN_FLIGHT_OFFLINE_MS)
        ) {
            phase = TravelPhase.IN_FLIGHT
            mode = TravelMode.FLIGHT
            flightOfflineReportedAtMs = obs.timestampMs
            if (tripStartAtMs == 0L) tripStartAtMs = obs.timestampMs
            val fromRef = lastAirportPlace
                ?: currentPlaceRef
                ?: obs.activeTripPlan?.originCity?.takeIf { it.isNotBlank() }?.let {
                    TravelPlaceRef(name = it, kind = "airport", city = it)
                }
            val toRef = obs.activeTripPlan?.destCity?.takeIf { it.isNotBlank() }?.let {
                TravelPlaceRef(name = it, kind = "airport", city = it)
            }
            val confidence = when {
                cabinPressureFlight && (recentAirport || activeFlightPlan || obs.airplaneModeOn) -> 0.96
                highAltitudeFlightGps -> 0.95
                cabinPressureFlight -> 0.89
                else -> 0.91
            }
            events += buildEvent(
                type = TravelEventType.FLIGHT_OFFLINE,
                timestampMs = obs.timestampMs,
                mode = TravelMode.FLIGHT,
                fromPlace = fromRef,
                toPlace = toRef,
                lat = obs.latitude,
                lng = obs.longitude,
                coordSystem = obs.coordSystem,
                altitudeM = obs.altitudeMeters,
                speedMps = obs.speedMps,
                distanceKm = tripDistanceKm.takeIf { it > 0.0 },
                durationMin = elapsedMinutes(tripStartAtMs, obs.timestampMs),
                offlineGapMin = 0,
                confidence = confidence,
                tripPlanId = obs.activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                reactionMode = obs.reactionMode,
            )
            updateCursor(obs, currentCity, currentPlaceRef)
            return TravelStepResult(
                phase = phase,
                mode = mode,
                emittedEvents = events,
                snapshot = buildSnapshot(
                    baroHpa = obs.baroHpa,
                    barometerAvailable = barometerAvailable,
                    cabinClimbDetected = obs.cabinClimbDetected,
                    airplaneModeOn = obs.airplaneModeOn,
                    activeTripPlan = obs.activeTripPlan,
                    reactionMode = obs.reactionMode,
                ),
            )
        }

        // ------------------------------------------------------------------
        // 3. Airport Arrival / Dwell Detection
        // ------------------------------------------------------------------
        if (atAirport) {
            val airportRef = currentPlaceRef ?: TravelPlaceRef(
                name = obs.matchedPlace.name.ifBlank { obs.resolvedPlaceLabel.ifBlank { "机场" } },
                kind = "airport",
                city = currentCity,
            )
            lastAirportPlace = airportRef
            lastAirportSeenAtMs = obs.timestampMs
            val isNewAirportVisit = phase != TravelPhase.AIRPORT ||
                !airportEventReportedForName.equals(airportRef.name, ignoreCase = true)
            if (isNewAirportVisit &&
                canEmitEvent(TravelEventType.ARRIVED_AIRPORT, obs.timestampMs, COOLDOWN_AIRPORT_MS)
            ) {
                phase = TravelPhase.AIRPORT
                airportEventReportedForName = airportRef.name
                val inferredMode = inferTravelMode(obs, displacementKm, fixGapMs)
                if (inferredMode != TravelMode.UNKNOWN) mode = inferredMode
                if (displacementKm > 0.0 && displacementKm < 500.0) {
                    tripDistanceKm += displacementKm
                }
                appendTrailPoint(obs)
                events += buildEvent(
                    type = TravelEventType.ARRIVED_AIRPORT,
                    timestampMs = obs.timestampMs,
                    mode = if (mode == TravelMode.UNKNOWN) TravelMode.CAR else mode,
                    fromPlace = tripOriginPlace ?: lastPlaceRef,
                    toPlace = airportRef,
                    lat = obs.latitude,
                    lng = obs.longitude,
                    coordSystem = obs.coordSystem,
                    altitudeM = obs.altitudeMeters,
                    speedMps = obs.speedMps,
                    distanceKm = roundTwoDecimals(tripDistanceKm).takeIf { it > 0.0 },
                    durationMin = elapsedMinutes(tripStartAtMs, obs.timestampMs),
                    offlineGapMin = 0,
                    confidence = 0.93,
                    tripPlanId = obs.activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                    reactionMode = obs.reactionMode,
                )
                updateCursor(obs, currentCity, airportRef)
                return TravelStepResult(
                    phase = phase,
                    mode = mode,
                    emittedEvents = events,
                    snapshot = buildSnapshot(
                        baroHpa = obs.baroHpa,
                        barometerAvailable = barometerAvailable,
                        cabinClimbDetected = obs.cabinClimbDetected,
                        airplaneModeOn = obs.airplaneModeOn,
                        activeTripPlan = obs.activeTripPlan,
                        reactionMode = obs.reactionMode,
                    ),
                )
            }
        }

        // ------------------------------------------------------------------
        // 4. Home Arrival Detection (`arrived_home`)
        // ------------------------------------------------------------------
        if (atHome &&
            (obs.geofenceEvent == GeofenceEventType.ENTER || phase in setOf(TravelPhase.DEPARTED, TravelPhase.COMMUTING, TravelPhase.ARRIVED)) &&
            phase != TravelPhase.IDLE &&
            canEmitEvent(TravelEventType.ARRIVED_HOME, obs.timestampMs, COOLDOWN_ARRIVED_HOME_MS)
        ) {
            if (displacementKm > 0.0 && displacementKm < 500.0) {
                tripDistanceKm += displacementKm
            }
            appendTrailPoint(obs)
            val homeRef = currentPlaceRef ?: TravelPlaceRef(
                name = obs.matchedPlace.name.ifBlank { "家" },
                kind = "home",
                city = currentCity,
            )
            val arrivalEventMode = if (mode == TravelMode.UNKNOWN) inferTravelMode(obs, displacementKm, fixGapMs) else mode
            events += buildEvent(
                type = TravelEventType.ARRIVED_HOME,
                timestampMs = obs.timestampMs,
                mode = arrivalEventMode,
                fromPlace = tripOriginPlace ?: lastPlaceRef,
                toPlace = homeRef,
                lat = obs.latitude,
                lng = obs.longitude,
                coordSystem = obs.coordSystem,
                altitudeM = obs.altitudeMeters,
                speedMps = obs.speedMps,
                distanceKm = roundTwoDecimals(tripDistanceKm).takeIf { it > 0.0 },
                durationMin = elapsedMinutes(tripStartAtMs, obs.timestampMs),
                offlineGapMin = 0,
                confidence = 0.95,
                tripPlanId = obs.activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                reactionMode = obs.reactionMode,
            )
            phase = TravelPhase.IDLE
            mode = TravelMode.UNKNOWN
            tripOriginPlace = homeRef
            tripStartAtMs = 0L
            tripDistanceKm = 0.0
            stationarySinceMs = obs.timestampMs
            nonStationaryGraceCount = 0
            movingCandidateSinceMs = 0L
            movingCandidateOriginLat = null
            movingCandidateOriginLon = null
            pendingLowerMode = null
            lowerModeSinceMs = 0L
            clearTrailBuffers()
            updateCursor(obs, currentCity, homeRef)
            return TravelStepResult(
                phase = phase,
                mode = mode,
                emittedEvents = events,
                snapshot = buildSnapshot(
                    baroHpa = obs.baroHpa,
                    barometerAvailable = barometerAvailable,
                    cabinClimbDetected = obs.cabinClimbDetected,
                    airplaneModeOn = obs.airplaneModeOn,
                    activeTripPlan = obs.activeTripPlan,
                    reactionMode = obs.reactionMode,
                ),
            )
        }

        // ------------------------------------------------------------------
        // 5. Departure & Commuting Detection (`departed` / `commuting`)
        // ------------------------------------------------------------------
        val inferredMode = inferTravelMode(obs, displacementKm, fixGapMs)
        val confirmedMovingObs = obs.motionState in setOf(
            MotionState.WALKING,
            MotionState.RUNNING,
            MotionState.CYCLING,
            MotionState.DRIVING,
        ) && obs.accuracyMeters in 0.1f..TRAIL_MAX_ACCURACY_M

        if (confirmedMovingObs && !atHome && !obs.matchedPlace.matched) {
            if (movingCandidateSinceMs == 0L) {
                movingCandidateSinceMs = obs.timestampMs
                movingCandidateOriginLat = prevLat ?: obs.latitude
                movingCandidateOriginLon = prevLon ?: obs.longitude
            }
        } else if (obs.motionState == MotionState.STATIONARY || atHome || obs.matchedPlace.matched) {
            movingCandidateSinceMs = 0L
            movingCandidateOriginLat = null
            movingCandidateOriginLon = null
        }

        val sustainedMovingDurationMs = if (movingCandidateSinceMs > 0L) {
            (obs.timestampMs - movingCandidateSinceMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val sustainedMovingNetDispM = if (movingCandidateOriginLat != null && movingCandidateOriginLon != null) {
            CoordinateSystemDetector.distanceMeters(
                movingCandidateOriginLat!!,
                movingCandidateOriginLon!!,
                obs.latitude,
                obs.longitude,
            )
        } else {
            0.0
        }
        val sustainedMovingOutside = confirmedMovingObs &&
            !obs.matchedPlace.matched &&
            sustainedMovingDurationMs >= DEPARTURE_MIN_DURATION_MS &&
            sustainedMovingNetDispM >= DEPARTURE_MIN_NET_DISP_M

        val isDepartureTrigger = (phase == TravelPhase.IDLE || phase == TravelPhase.ARRIVED) &&
            !atHome &&
            (obs.geofenceEvent == GeofenceEventType.EXIT || sustainedMovingOutside)

        if (isDepartureTrigger &&
            canEmitEvent(TravelEventType.DEPARTED, obs.timestampMs, COOLDOWN_DEPARTED_MS)
        ) {
            phase = TravelPhase.COMMUTING
            mode = if (inferredMode != TravelMode.UNKNOWN) inferredMode else TravelMode.WALK
            tripOriginPlace = lastPlaceRef ?: currentPlaceRef
            tripStartAtMs = obs.timestampMs
            tripDistanceKm = if (sustainedMovingOutside) {
                (sustainedMovingNetDispM / 1000.0).coerceIn(0.0, 50.0)
            } else {
                displacementKm.coerceIn(0.0, 50.0)
            }
            stationarySinceMs = 0L
            nonStationaryGraceCount = 0
            movingCandidateSinceMs = 0L
            movingCandidateOriginLat = null
            movingCandidateOriginLon = null
            pendingLowerMode = null
            lowerModeSinceMs = 0L
            lastCommuteEventAtMs = obs.timestampMs
            lastCommuteEventDistanceKm = tripDistanceKm
            clearTrailBuffers()
            if (prevLat != null && prevLon != null && lastTimestampMs > 0L && lastAccuracyMeters <= TRAIL_MAX_ACCURACY_M) {
                appendTrailPointRaw(prevLat, prevLon, lastTimestampMs, lastAccuracyMeters)
            }
            appendTrailPoint(obs)

            val plannedDest = obs.activeTripPlan?.destCity?.takeIf { it.isNotBlank() }?.let {
                TravelPlaceRef(name = it, kind = "destination", city = it)
            }
            events += buildEvent(
                type = TravelEventType.DEPARTED,
                timestampMs = obs.timestampMs,
                mode = mode,
                fromPlace = tripOriginPlace,
                toPlace = plannedDest,
                lat = obs.latitude,
                lng = obs.longitude,
                coordSystem = obs.coordSystem,
                altitudeM = obs.altitudeMeters,
                speedMps = obs.speedMps,
                distanceKm = roundTwoDecimals(tripDistanceKm).takeIf { it > 0.0 },
                durationMin = 0,
                offlineGapMin = 0,
                confidence = if (obs.geofenceEvent == GeofenceEventType.EXIT) 0.92 else 0.84,
                tripPlanId = obs.activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                reactionMode = obs.reactionMode,
            )
            updateCursor(obs, currentCity, currentPlaceRef)
            return TravelStepResult(
                phase = phase,
                mode = mode,
                emittedEvents = events,
                snapshot = buildSnapshot(
                    baroHpa = obs.baroHpa,
                    barometerAvailable = barometerAvailable,
                    cabinClimbDetected = obs.cabinClimbDetected,
                    airplaneModeOn = obs.airplaneModeOn,
                    activeTripPlan = obs.activeTripPlan,
                    reactionMode = obs.reactionMode,
                ),
            )
        }

        // ------------------------------------------------------------------
        // 6. Active Commuting Accumulation, Settle Recovery & Arrival
        // ------------------------------------------------------------------
        if (phase == TravelPhase.COMMUTING || phase == TravelPhase.DEPARTED) {
            val minValidStepM = maxOf(
                TRAIL_MIN_DIST_M,
                1.2 * (lastAccuracyMeters.toDouble() + obs.accuracyMeters.toDouble()),
            )
            val isRealDisplacement = obs.motionState != MotionState.STATIONARY &&
                obs.accuracyMeters in 0.1f..TRAIL_MAX_ACCURACY_M &&
                displacementMeters >= minValidStepM &&
                displacementKm < 500.0
            if (isRealDisplacement) {
                tripDistanceKm += displacementKm
            }
            if (inferredMode != TravelMode.UNKNOWN) {
                mode = resolveUpdatedTravelMode(mode, inferredMode, obs.timestampMs)
            }
            appendTrailPoint(obs)

            val avgGapSpeedMps = if (fixGapMs > 0L) displacementMeters / (fixGapMs / 1000.0) else 0.0
            val isStationaryNow = (obs.motionState == MotionState.STATIONARY && obs.speedMps < 0.6) ||
                (obs.motionState == MotionState.UNKNOWN && obs.speedMps < 0.3 && displacementMeters < 20.0) ||
                (obs.speedMps < 0.5 && fixGapMs >= DESTINATION_SETTLE_MS && displacementMeters < 150.0 && avgGapSpeedMps < 0.5)
            if (isStationaryNow) {
                if (stationarySinceMs == 0L) {
                    // If the device slept/stayed still across a >=5min gap with minimal displacement,
                    // backdate stationarySinceMs to lastTimestampMs so overnight/post-arrival ghost commutes settle immediately!
                    stationarySinceMs = if (lastTimestampMs > 0L &&
                        fixGapMs >= DESTINATION_SETTLE_MS &&
                        displacementMeters < 150.0
                    ) {
                        lastTimestampMs
                    } else {
                        obs.timestampMs
                    }
                }
                nonStationaryGraceCount = 0
            } else if (stationarySinceMs > 0L) {
                // 2-fix grace: 1 noisy fix must NOT reset the stationary settle timer
                if (isRealDisplacement) {
                    nonStationaryGraceCount++
                }
                if (nonStationaryGraceCount >= STATIONARY_RESET_GRACE_FIXES) {
                    stationarySinceMs = 0L
                    nonStationaryGraceCount = 0
                }
            }

            val settledForFiveMin = stationarySinceMs > 0L &&
                (obs.timestampMs - stationarySinceMs) >= DESTINATION_SETTLE_MS

            val enteredNamedDest = obs.geofenceEvent == GeofenceEventType.ENTER &&
                obs.matchedPlace.matched &&
                !atHome &&
                !atAirport
            val cityChangedAndSettled = currentCity.isNotBlank() &&
                tripOriginPlace?.city?.isNotBlank() == true &&
                !currentCity.equals(tripOriginPlace?.city, ignoreCase = true) &&
                settledForFiveMin
            val longTripSettled = tripDistanceKm >= 2.0 && settledForFiveMin

            if ((enteredNamedDest || cityChangedAndSettled || longTripSettled) &&
                canEmitEvent(TravelEventType.ARRIVED_DESTINATION, obs.timestampMs, COOLDOWN_ARRIVAL_MS)
            ) {
                val arrivalEventMode = mode
                phase = TravelPhase.ARRIVED
                mode = TravelMode.UNKNOWN
                val destRef = currentPlaceRef ?: TravelPlaceRef(
                    name = obs.resolvedPlaceLabel.ifBlank { currentCity.ifBlank { "目的地" } },
                    kind = obs.matchedPlace.kind.ifBlank { "destination" },
                    city = currentCity,
                )
                events += buildEvent(
                    type = TravelEventType.ARRIVED_DESTINATION,
                    timestampMs = obs.timestampMs,
                    mode = arrivalEventMode,
                    fromPlace = tripOriginPlace,
                    toPlace = destRef,
                    lat = obs.latitude,
                    lng = obs.longitude,
                    coordSystem = obs.coordSystem,
                    altitudeM = obs.altitudeMeters,
                    speedMps = obs.speedMps,
                    distanceKm = roundTwoDecimals(tripDistanceKm),
                    durationMin = elapsedMinutes(tripStartAtMs, obs.timestampMs),
                    offlineGapMin = 0,
                    confidence = if (enteredNamedDest || cityChangedAndSettled) 0.91 else 0.85,
                    tripPlanId = obs.activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                    reactionMode = obs.reactionMode,
                )
                tripOriginPlace = destRef
                tripStartAtMs = 0L
                tripDistanceKm = 0.0
                stationarySinceMs = 0L
                nonStationaryGraceCount = 0
                pendingLowerMode = null
                lowerModeSinceMs = 0L
                clearTrailBuffers()
                updateCursor(obs, currentCity, destRef)
                return TravelStepResult(
                    phase = phase,
                    mode = mode,
                    emittedEvents = events,
                    snapshot = buildSnapshot(
                        baroHpa = obs.baroHpa,
                        barometerAvailable = barometerAvailable,
                        cabinClimbDetected = obs.cabinClimbDetected,
                        airplaneModeOn = obs.airplaneModeOn,
                        activeTripPlan = obs.activeTripPlan,
                        reactionMode = obs.reactionMode,
                    ),
                )
            }

            // Always settle COMMUTING -> IDLE after 5 min stationary regardless of tripDistanceKm < 2.0 or saved home
            if (settledForFiveMin) {
                phase = TravelPhase.IDLE
                mode = TravelMode.UNKNOWN
                tripOriginPlace = currentPlaceRef ?: tripOriginPlace
                tripStartAtMs = 0L
                tripDistanceKm = 0.0
                stationarySinceMs = 0L
                nonStationaryGraceCount = 0
                pendingLowerMode = null
                lowerModeSinceMs = 0L
                clearTrailBuffers()
                updateCursor(obs, currentCity, currentPlaceRef)
                return TravelStepResult(
                    phase = phase,
                    mode = mode,
                    emittedEvents = events,
                    snapshot = buildSnapshot(
                        baroHpa = obs.baroHpa,
                        barometerAvailable = barometerAvailable,
                        cabinClimbDetected = obs.cabinClimbDetected,
                        airplaneModeOn = obs.airplaneModeOn,
                        activeTripPlan = obs.activeTripPlan,
                        reactionMode = obs.reactionMode,
                    ),
                )
            }

            // Throttled context-only commuting progress update (only while actively moving, never while stationary)
            if (!isStationaryNow) {
                val commuteIntervalMs = if (obs.reactionMode == TravelReactionMode.ACTIVE) {
                    COMMUTE_EMIT_INTERVAL_ACTIVE_MS
                } else {
                    COMMUTE_EMIT_INTERVAL_DEFAULT_MS
                }
                val commuteDistDeltaKm = tripDistanceKm - lastCommuteEventDistanceKm
                if ((obs.timestampMs - lastCommuteEventAtMs) >= commuteIntervalMs ||
                    commuteDistDeltaKm >= COMMUTE_EMIT_DISTANCE_KM
                ) {
                    lastCommuteEventAtMs = obs.timestampMs
                    lastCommuteEventDistanceKm = tripDistanceKm
                    val plannedDest = obs.activeTripPlan?.destCity?.takeIf { it.isNotBlank() }?.let {
                        TravelPlaceRef(name = it, kind = "destination", city = it)
                    }
                    events += buildEvent(
                        type = TravelEventType.COMMUTING,
                        timestampMs = obs.timestampMs,
                        mode = mode,
                        fromPlace = tripOriginPlace,
                        toPlace = plannedDest,
                        lat = obs.latitude,
                        lng = obs.longitude,
                        coordSystem = obs.coordSystem,
                        altitudeM = obs.altitudeMeters,
                        speedMps = obs.speedMps,
                        distanceKm = roundTwoDecimals(tripDistanceKm),
                        durationMin = elapsedMinutes(tripStartAtMs, obs.timestampMs),
                        offlineGapMin = 0,
                        confidence = 0.85,
                        tripPlanId = obs.activeTripPlan?.planId?.takeIf { it.isNotBlank() },
                        reactionMode = obs.reactionMode,
                    )
                }
            }
        } else if (phase == TravelPhase.IDLE && mode != TravelMode.UNKNOWN) {
            mode = TravelMode.UNKNOWN
        }

        updateCursor(obs, currentCity, currentPlaceRef)
        return TravelStepResult(
            phase = phase,
            mode = mode,
            emittedEvents = events,
            snapshot = buildSnapshot(
                baroHpa = obs.baroHpa,
                barometerAvailable = barometerAvailable,
                cabinClimbDetected = obs.cabinClimbDetected,
                airplaneModeOn = obs.airplaneModeOn,
                activeTripPlan = obs.activeTripPlan,
                reactionMode = obs.reactionMode,
            ),
        )
    }

    private fun inferTravelMode(
        obs: TravelObservation,
        displacementKm: Double,
        fixGapMs: Long,
    ): TravelMode {
        if (obs.motionState == MotionState.STATIONARY && !obs.cabinClimbDetected) {
            return TravelMode.UNKNOWN
        }
        val avgMps = if (obs.speedMps > 0.2) {
            obs.speedMps
        } else if (fixGapMs >= 5_000L && displacementKm > 0.025 && obs.accuracyMeters <= TRAIL_MAX_ACCURACY_M) {
            (displacementKm * 1000.0) / (fixGapMs / 1000.0)
        } else {
            0.0
        }
        val planMode = obs.activeTripPlan
            ?.takeUnless { it.hasEnded }
            ?.mode
            ?.let { TravelMode.fromWire(it) }

        return when {
            obs.cabinClimbDetected || ((obs.altitudeMeters ?: 0.0) >= 2500.0 && avgMps >= 60.0) -> TravelMode.FLIGHT
            avgMps >= 36.0 -> TravelMode.RAIL
            avgMps >= 18.0 && planMode == TravelMode.RAIL -> TravelMode.RAIL
            avgMps >= 10.0 || (obs.motionState == MotionState.DRIVING && avgMps >= 8.5) ->
                if (planMode == TravelMode.TRANSIT) TravelMode.TRANSIT else TravelMode.CAR
            avgMps >= 4.5 && planMode == TravelMode.TRANSIT -> TravelMode.TRANSIT
            // Only classify BIKE when MotionGeofenceEngine confirmed sustained outdoor CYCLING
            // (never misclassify a brief 6.8 m/s car departure as bike!)
            obs.motionState == MotionState.CYCLING || planMode == TravelMode.BIKE -> {
                if (obs.foregroundAppCategory == "navigation" || obs.foregroundAppCategory == "travel") {
                    planMode?.takeIf { it != TravelMode.UNKNOWN && it != TravelMode.FLIGHT } ?: TravelMode.CAR
                } else {
                    TravelMode.BIKE
                }
            }
            avgMps >= 4.5 && (obs.foregroundAppCategory == "navigation" || obs.foregroundAppCategory == "travel") ->
                planMode?.takeIf { it != TravelMode.UNKNOWN && it != TravelMode.FLIGHT } ?: TravelMode.CAR
            obs.motionState in setOf(MotionState.WALKING, MotionState.RUNNING) ||
                (avgMps in 0.5..2.6 && obs.motionState != MotionState.STATIONARY) -> TravelMode.WALK
            planMode != null && planMode != TravelMode.UNKNOWN && planMode != TravelMode.FLIGHT -> planMode
            else -> TravelMode.UNKNOWN
        }
    }

    private fun resolveUpdatedTravelMode(
        current: TravelMode,
        incoming: TravelMode,
        timestampMs: Long,
    ): TravelMode {
        if (current == TravelMode.UNKNOWN) {
            pendingLowerMode = null
            lowerModeSinceMs = 0L
            return incoming
        }
        val rank = mapOf(
            TravelMode.UNKNOWN to 0,
            TravelMode.WALK to 1,
            TravelMode.BIKE to 2,
            TravelMode.TRANSIT to 3,
            TravelMode.CAR to 4,
            TravelMode.RAIL to 5,
            TravelMode.FLIGHT to 6,
        )
        val curRank = rank[current] ?: 0
        val inRank = rank[incoming] ?: 0
        if (inRank >= curRank) {
            pendingLowerMode = null
            lowerModeSinceMs = 0L
            return incoming
        }
        // Allow mode downgrade after sustained lower-speed window (3 minutes)
        if (pendingLowerMode == incoming) {
            if ((timestampMs - lowerModeSinceMs) >= MODE_DOWNGRADE_WINDOW_MS) {
                pendingLowerMode = null
                lowerModeSinceMs = 0L
                return incoming
            }
        } else {
            pendingLowerMode = incoming
            lowerModeSinceMs = timestampMs
        }
        return current
    }

    /**
     * Authoritative geofence `place_kind` & structured AMap POI taxonomy (`1501*` = airport/terminal)
     * check. NEVER overrides an explicit non-airport matched geofence `kind` (e.g., `"cafe"` named
     * "机场路咖啡馆" will NOT trigger false flight-mode transitions!).
     */
    private fun isAirportLocation(obs: TravelObservation): Boolean {
        if (obs.matchedPlace.matched) {
            val explicitKind = obs.matchedPlace.kind.trim().lowercase()
            if (explicitKind == "airport") return true
            if (explicitKind.isNotEmpty() && explicitKind != "custom" && explicitKind != "unknown") {
                return false
            }
        }
        val poiType = obs.matchedPlace.amap?.poiType.orEmpty().trim()
        if (poiType.startsWith("1501")) return true
        return false
    }

    private fun resolveCurrentPlaceRef(obs: TravelObservation, city: String): TravelPlaceRef? {
        if (obs.matchedPlace.matched && obs.matchedPlace.name.isNotBlank()) {
            return TravelPlaceRef(
                name = obs.matchedPlace.name,
                kind = obs.matchedPlace.kind.ifBlank { "custom" },
                city = city,
            )
        }
        if (obs.resolvedPlaceLabel.isNotBlank()) {
            val kind = if (obs.matchedPlace.amap?.poiType.orEmpty().trim().startsWith("1501")) {
                "airport"
            } else {
                "custom"
            }
            return TravelPlaceRef(
                name = obs.resolvedPlaceLabel.take(48),
                kind = kind,
                city = city,
            )
        }
        if (city.isNotBlank()) {
            return TravelPlaceRef(name = city, kind = "city", city = city)
        }
        return null
    }

    /**
     * Appends a trail point strictly when ALL hygiene gates hold:
     * 1. Non-stationary (`motionState != STATIONARY`)
     * 2. Crisp accuracy (`accuracyMeters <= 35 m`)
     * 3. Non-overlapping displacement (`dist >= max(25 m, 1.2 * (prevAcc + curAcc))`) — NEVER
     *    appends stationary points solely because `dt >= 60 s`
     * 4. Plausibility + W=7 Hampel/MAD speed outlier gate (`<= 45 m/s` unless rail/flight)
     */
    private fun appendTrailPoint(obs: TravelObservation) {
        if (obs.motionState == MotionState.STATIONARY) return
        if (obs.accuracyMeters <= 0f || obs.accuracyMeters > TRAIL_MAX_ACCURACY_M) return
        val last = trailBuffer.lastOrNull()
        val lastAcc = trailAccuracies.lastOrNull() ?: obs.accuracyMeters
        if (last != null) {
            val distM = CoordinateSystemDetector.distanceMeters(last[0], last[1], obs.latitude, obs.longitude)
            val minDistM = maxOf(
                TRAIL_MIN_DIST_M,
                TRAIL_ACCURACY_MULTIPLIER * (lastAcc.toDouble() + obs.accuracyMeters.toDouble()),
            )
            if (distM < minDistM) return

            val dtSec = ((obs.timestampMs / 1000.0) - last[2]).coerceAtLeast(0.0)
            if (dtSec > 0.0) {
                val impliedSpeed = distM / dtSec
                val highSpeedAllowed = mode == TravelMode.RAIL || mode == TravelMode.FLIGHT
                if (!highSpeedAllowed && impliedSpeed > MAX_GROUND_TRAIL_SPEED_MPS) {
                    return
                }
                if (!highSpeedAllowed && isHampelSpeedOutlier(impliedSpeed)) {
                    return
                }
                recentTrailSpeeds.addLast(impliedSpeed)
                while (recentTrailSpeeds.size > HAMPEL_WINDOW_SIZE) {
                    recentTrailSpeeds.removeFirst()
                }
            }
        }
        appendTrailPointRaw(obs.latitude, obs.longitude, obs.timestampMs, obs.accuracyMeters)
    }

    private fun appendTrailPointRaw(lat: Double, lng: Double, timestampMs: Long, accuracyMeters: Float) {
        trailBuffer.addLast(
            listOf(
                CoordinateSystemDetector.roundSixDecimals(lat),
                CoordinateSystemDetector.roundSixDecimals(lng),
                round(timestampMs / 1000.0),
            ),
        )
        trailAccuracies.addLast(accuracyMeters)
        while (trailBuffer.size > MAX_TRAIL_POINTS) {
            trailBuffer.removeFirst()
            if (trailAccuracies.isNotEmpty()) trailAccuracies.removeFirst()
        }
    }

    private fun clearTrailBuffers() {
        trailBuffer.clear()
        trailAccuracies.clear()
        recentTrailSpeeds.clear()
    }

    private fun isHampelSpeedOutlier(candidateSpeedMps: Double): Boolean {
        if (recentTrailSpeeds.size < 5) return false
        val sorted = recentTrailSpeeds.sorted()
        val med = medianSorted(sorted)
        val deviations = sorted.map { abs(it - med) }.sorted()
        val mad = medianSorted(deviations)
        if (mad <= 0.5) return false
        return abs(candidateSpeedMps - med) > HAMPEL_K * HAMPEL_MAD_SCALE * mad
    }

    private fun medianSorted(sorted: List<Double>): Double {
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5
    }

    private fun canEmitEvent(type: TravelEventType, timestampMs: Long, cooldownMs: Long): Boolean {
        val last = lastEventAtByType[type] ?: return true
        return (timestampMs - last) >= cooldownMs
    }

    private fun buildEvent(
        type: TravelEventType,
        timestampMs: Long,
        mode: TravelMode,
        fromPlace: TravelPlaceRef?,
        toPlace: TravelPlaceRef?,
        lat: Double?,
        lng: Double?,
        coordSystem: String,
        altitudeM: Double?,
        speedMps: Double?,
        distanceKm: Double?,
        durationMin: Int,
        offlineGapMin: Int,
        confidence: Double,
        tripPlanId: String?,
        reactionMode: TravelReactionMode,
    ): TravelEventUploadRequest {
        lastEventAtByType[type] = timestampMs
        lastEmittedEventType = type.wireValue
        lastEmittedEventAtMs = timestampMs
        return TravelEventUploadRequest(
            eventId = eventIdFactory(),
            eventType = type.wireValue,
            type = type.wireValue,
            occurredAt = timestampMs / 1000.0,
            mode = mode.wireValue,
            fromPlace = fromPlace,
            toPlace = toPlace,
            lat = lat?.let { CoordinateSystemDetector.roundSixDecimals(it) },
            lng = lng?.let { CoordinateSystemDetector.roundSixDecimals(it) },
            coordSystem = coordSystem,
            altitudeM = altitudeM?.let { roundOneDecimal(it) },
            speedMps = speedMps?.let { roundTwoDecimals(it) },
            distanceKm = distanceKm?.let { roundTwoDecimals(it) },
            durationMin = durationMin.coerceAtLeast(0),
            offlineGapMin = offlineGapMin.coerceAtLeast(0),
            confidence = roundTwoDecimals(confidence.coerceIn(0.0, 1.0)),
            tripPlanId = tripPlanId,
            reactionMode = reactionMode.wireValue,
        )
    }

    private fun buildSnapshot(
        baroHpa: Double?,
        barometerAvailable: Boolean,
        cabinClimbDetected: Boolean,
        airplaneModeOn: Boolean,
        activeTripPlan: TripPlan?,
        reactionMode: TravelReactionMode,
    ): TravelLiveSnapshot = TravelLiveSnapshot(
        phase = phase.wireValue,
        mode = mode.wireValue,
        fromPlace = tripOriginPlace ?: lastAirportPlace,
        toPlace = lastPlaceRef ?: activeTripPlan?.destCity?.takeIf { it.isNotBlank() }?.let {
            TravelPlaceRef(name = it, kind = "destination", city = it)
        },
        distanceKm = roundTwoDecimals(tripDistanceKm),
        durationMin = elapsedMinutes(tripStartAtMs, lastTimestampMs),
        baroHpa = baroHpa,
        barometerAvailable = barometerAvailable,
        cabinPressureDropDetected = cabinClimbDetected,
        airplaneModeOn = airplaneModeOn,
        activePlan = activeTripPlan,
        lastEventType = lastEmittedEventType,
        lastEventAtMs = lastEmittedEventAtMs,
        reactionMode = reactionMode,
    )

    private fun updateCursor(obs: TravelObservation, city: String, placeRef: TravelPlaceRef?) {
        lastLat = obs.latitude
        lastLon = obs.longitude
        lastAccuracyMeters = obs.accuracyMeters.coerceAtLeast(1f)
        lastTimestampMs = obs.timestampMs
        if (city.isNotBlank()) lastCity = city
        if (placeRef != null) lastPlaceRef = placeRef
    }

    private fun elapsedMinutes(startMs: Long, nowMs: Long): Int {
        if (startMs <= 0L || nowMs <= startMs) return 0
        return ((nowMs - startMs) / 60_000L).toInt()
    }

    private fun TripPlan.isFlightPlanActive(nowMs: Long): Boolean {
        if (!mode.equals("flight", ignoreCase = true) || hasEnded) return false
        val now = nowMs / 1000.0
        val delaySeconds = (delayMinutes ?: 0).coerceAtLeast(0) * 60.0
        if (departureAt != null && now < departureAt + delaySeconds - 3_600) return false
        if (etaAt != null && now > etaAt + delaySeconds + 10_800) return false
        return true
    }

    private fun roundOneDecimal(v: Double): Double = round(v * 10.0) / 10.0
    private fun roundTwoDecimals(v: Double): Double = round(v * 100.0) / 100.0

    companion object {
        private const val RECOVERY_FIX_WINDOW_MS = 10L * 60_000L
        const val FLIGHT_OFFLINE_GAP_MIN = 35
        const val FLIGHT_JUMP_DISTANCE_KM = 250.0
        const val FLIGHT_JUMP_AVG_SPEED_KMH = 250.0
        const val MAX_TRAIL_POINTS = 64

        private const val RECENT_AIRPORT_WINDOW_MS = 3L * 60L * 60L * 1000L
        private const val DESTINATION_SETTLE_MS = 5L * 60L * 1000L
        private const val STATIONARY_RESET_GRACE_FIXES = 2
        private const val DEPARTURE_MIN_DURATION_MS = 60_000L
        private const val DEPARTURE_MIN_NET_DISP_M = 150.0
        private const val MODE_DOWNGRADE_WINDOW_MS = 3L * 60L * 1000L
        private const val COMMUTE_EMIT_INTERVAL_DEFAULT_MS = 10L * 60L * 1000L
        private const val COMMUTE_EMIT_INTERVAL_ACTIVE_MS = 5L * 60L * 1000L
        private const val COMMUTE_EMIT_DISTANCE_KM = 5.0
        private const val TRAIL_MIN_DIST_M = 25.0
        private const val TRAIL_MAX_ACCURACY_M = 35.0f
        private const val TRAIL_ACCURACY_MULTIPLIER = 1.2
        private const val MAX_GROUND_TRAIL_SPEED_MPS = 45.0
        private const val HAMPEL_WINDOW_SIZE = 7
        private const val HAMPEL_K = 3.0
        private const val HAMPEL_MAD_SCALE = 1.4826

        private const val COOLDOWN_DEPARTED_MS = 10L * 60L * 1000L
        private const val COOLDOWN_AIRPORT_MS = 30L * 60L * 1000L
        private const val COOLDOWN_FLIGHT_OFFLINE_MS = 30L * 60L * 1000L
        private const val COOLDOWN_LANDED_FLIGHT_MS = 30L * 60L * 1000L
        private const val COOLDOWN_ARRIVAL_MS = 10L * 60L * 1000L
        const val COOLDOWN_ARRIVED_HOME_MS = 30L * 60L * 1000L
    }
}
