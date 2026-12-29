package com.companion.space.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

@Serializable
data class GatewayHealthResponse(
    val ok: Boolean = false,
    val data: GatewayHealthData? = null,
    val message: String? = null,
)

@Serializable
data class GatewayHealthData(
    @SerialName("gateway_id") val gatewayId: String = "",
    val service: String = "",
    @SerialName("api_version") val apiVersion: String = "1.0",
    @SerialName("min_supported_api_version") val minSupportedApiVersion: String = "1.0",
    @SerialName("pairing_required") val pairingRequired: Boolean = true,
    val owner: String = "",
    @SerialName("execution_path") val executionPath: String = "",
    @SerialName("gateway_version") val gatewayVersion: String = "",
    val features: GatewayFeaturesV2 = GatewayFeaturesV2(),
    val capabilities: GatewayCapabilities = GatewayCapabilities(),
) {
    val isV2: Boolean
        get() = apiVersion.startsWith("2.") ||
            features.presence ||
            features.refreshToken ||
            capabilities.presence ||
            capabilities.refreshToken
}

@Serializable
data class GatewayFeaturesV2(
    val presence: Boolean = false,
    @SerialName("refresh_token") val refreshToken: Boolean = false,
    @SerialName("qr_redeem") val qrRedeem: Boolean = false,
    @SerialName("qr_pairing") val qrPairing: Boolean = false,
    @SerialName("map_proxy") val mapProxy: Boolean = false,
    val moment: Boolean = false,
    @SerialName("life_signals") val lifeSignals: Boolean = false,
    val travel: Boolean = false,
    @SerialName("location_preview") val locationPreview: Boolean = false,
    @SerialName("activity_v2") val activityV2: Boolean = false,
    @SerialName("events_ws") val eventsWs: Boolean = false,
)

@Serializable
data class PairRequest(
    @SerialName("device_name") val deviceName: String,
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("user_id") val userId: String = "",
)

@Serializable
data class QrRedeemRequest(
    val code: String,
    @SerialName("device_name") val deviceName: String,
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("user_id") val userId: String = "",
)

@Serializable
data class RefreshTokenRequest(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("retry_nonce") val retryNonce: String? = null,
)

@Serializable
data class AuthSessionData(
    @SerialName("session_token") val sessionToken: String = "",
    @SerialName("session_expires_at") val sessionExpiresAt: Double = 0.0,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("refresh_expires_at") val refreshExpiresAt: Double? = null,
    @SerialName("device_id") val deviceId: String? = null,
    @SerialName("user_id") val userId: String = "",
    @SerialName("api_version") val apiVersion: String = "1.0",
    @SerialName("role_name") val roleName: String? = null,
    @SerialName("grace_retry") val graceRetry: Boolean = false,
    @SerialName("gateway_id") val gatewayId: String = "",
    @SerialName("persona_id") val personaId: String = "",
    val capabilities: GatewayCapabilities = GatewayCapabilities(),
)

data class ParsedQrPairingUri(
    val baseUrl: String,
    val ephemeralCode: String,
    val protocolVersion: Int = 2,
    val roleNameHint: String = "",
    val fallbackUrls: List<String> = emptyList(),
)

@Serializable
data class ExtensionsCatalogData(
    @SerialName("cep_version") val cepVersion: String = "",
    @SerialName("cep_v2_version") val cepV2Version: String = "",
    @SerialName("gateway_extensions") val gatewayExtensions: List<JsonElement> = emptyList(),
    val actions: Map<String, JsonElement> = emptyMap(),
    val extensions: JsonElement? = null,
    @SerialName("media_resolvers") val mediaResolvers: List<JsonElement> = emptyList(),
    @SerialName("game_providers") val gameProviders: List<JsonElement> = emptyList(),
) {
    private fun collectActionNames(raw: JsonElement?, out: MutableSet<String>) {
        when (raw) {
            is JsonArray -> raw.forEach { elem ->
                when (elem) {
                    is JsonPrimitive -> elem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
                    is JsonObject -> {
                        val name = (elem["action"] as? JsonPrimitive)?.contentOrNull
                            ?: (elem["name"] as? JsonPrimitive)?.contentOrNull
                            ?: (elem["id"] as? JsonPrimitive)?.contentOrNull
                        name?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
                    }
                    else -> Unit
                }
            }
            is JsonObject -> {
                val nested = raw["actions"]
                if (nested is JsonArray || nested is JsonObject) {
                    collectActionNames(nested, out)
                } else {
                    raw.keys.forEach { key ->
                        key.trim().takeIf { it.isNotEmpty() }?.let { out += it }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun collectAllExtensionEntries(): Map<String, JsonElement> {
        val merged = linkedMapOf<String, JsonElement>()
        actions.forEach { (k, v) -> merged[k] = v }
        fun ingestElement(el: JsonElement?) {
            when (el) {
                is JsonArray -> el.forEach { item ->
                    val obj = item as? JsonObject ?: return@forEach
                    val ns = ((obj["namespace"] ?: obj["id"] ?: obj["name"]) as? JsonPrimitive)
                        ?.contentOrNull?.trim().orEmpty()
                    val acts = obj["actions"]
                    if (ns.isNotEmpty() && acts != null && !merged.containsKey(ns)) {
                        merged[ns] = acts
                    }
                }
                is JsonObject -> el.forEach { (k, v) ->
                    if (!merged.containsKey(k)) {
                        merged[k] = v
                    }
                }
                else -> Unit
            }
        }
        ingestElement(extensions)
        gatewayExtensions.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val ns = ((obj["namespace"] ?: obj["id"] ?: obj["name"]) as? JsonPrimitive)
                ?.contentOrNull?.trim().orEmpty()
            val acts = obj["actions"]
            if (ns.isNotEmpty() && acts != null && !merged.containsKey(ns)) {
                merged[ns] = acts
            }
        }
        return merged
    }

    /**
     * Extracts normalized registered action names for [namespace] (and any alias such as
     * `astrbot_plugin_game_companion` -> `game_companion`), handling `actions` maps,
     * `extensions` arrays/objects, and `gateway_extensions` entries cleanly.
     */
    fun extractActionsForNamespace(vararg namespaces: String): Set<String> {
        val entries = collectAllExtensionEntries()
        val out = linkedSetOf<String>()
        for (ns in namespaces) {
            val raw = entries[ns]
                ?: entries.entries.firstOrNull { it.key.equals(ns, ignoreCase = true) }?.value
                ?: continue
            collectActionNames(raw, out)
        }
        return out
    }

    fun extractAllActionsByNamespace(): Map<String, Set<String>> {
        val entries = collectAllExtensionEntries()
        if (entries.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, Set<String>>()
        entries.keys.forEach { ns ->
            val extracted = extractActionsForNamespace(ns)
            if (extracted.isNotEmpty()) {
                result[ns] = extracted
            }
        }
        return result
    }
}

@Serializable
data class GatewayStatusData(
    @SerialName("gateway_id") val gatewayId: String = "",
    @SerialName("persona_id") val personaId: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("api_version") val apiVersion: String = "1.0",
    val paired: Boolean = false,
    @SerialName("user_id") val userId: String = "",
    val location: LocationSnapshot? = null,
    val device: DeviceStatusSnapshot? = null,
    val activity: DeviceActivitySnapshot? = null,
    val together: TogetherStatus = TogetherStatus(),
    val games: GamesStatus = GamesStatus(),
    val map: MapServiceStatus = MapServiceStatus(),
    val capabilities: GatewayCapabilities = GatewayCapabilities(),
    val features: GatewayFeaturesV2 = GatewayFeaturesV2(),
    val extensions: ExtensionsCatalogData? = null,
)

/**
 * Resilient serializer for capability flags that may arrive either as a plain JSON boolean
 * (`"map": false`) or as a nested capability object (`"map": {"available": false}`).
 */
object FlexibleCapabilityFlagSerializer : KSerializer<Boolean> {
    override val descriptor: SerialDescriptor = Boolean.serializer().descriptor

    override fun serialize(encoder: Encoder, value: Boolean) {
        encoder.encodeBoolean(value)
    }

    override fun deserialize(decoder: Decoder): Boolean {
        val jsonDecoder = decoder as? JsonDecoder ?: return decoder.decodeBoolean()
        return when (val elem = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> elem.booleanOrNull
                ?: elem.contentOrNull?.trim()?.equals("true", ignoreCase = true)
                ?: false
            is JsonObject -> (elem["available"] as? JsonPrimitive)?.booleanOrNull
                ?: (elem["enabled"] as? JsonPrimitive)?.booleanOrNull
                ?: false
            else -> false
        }
    }
}

@Serializable
data class GatewayCapabilities(
    @SerialName("refresh_retry_nonce") val refreshRetryNonce: Boolean = false,
    @SerialName("moment_receipts") val momentReceipts: Boolean = false,
    @SerialName("location_receipts") val locationReceipts: Boolean = false,
    @SerialName("travel_plan_revision") val travelPlanRevision: Boolean = false,
    @SerialName("memory_summary") val memorySummary: Boolean? = null,
    @SerialName("health_snapshot_patch") val healthSnapshotPatch: Boolean = false,
    val room: Boolean = false,
    val call: Boolean = false,
    val watch: Boolean = false,
    val novel: Boolean = false,
    val work: Boolean = false,
    val invite: Boolean = false,
    val join: Boolean = false,
    val location: Boolean = true,
    val telemetry: Boolean = false,
    val activity: Boolean = false,
    val games: Boolean = false,
    @Serializable(with = FlexibleCapabilityFlagSerializer::class)
    val map: Boolean = false,
    @SerialName("map_proxy") val mapProxy: Boolean = false,
    val presence: Boolean = false,
    val moment: Boolean = false,
    @SerialName("events_ws") val eventsWs: Boolean = false,
    @SerialName("life_signals") val lifeSignals: Boolean? = null,
    @SerialName("qr_pairing") val qrPairing: Boolean? = null,
    @SerialName("qr_redeem") val qrRedeem: Boolean? = null,
    val travel: Boolean? = null,
    @SerialName("refresh_token") val refreshToken: Boolean = false,
)

@Serializable
data class TogetherStatus(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val running: Boolean = false,
    val ready: Boolean = false,
    val modes: List<String> = emptyList(),
    val reason: String? = null,
    val blockers: List<String> = emptyList(),
)

@Serializable
data class GamesStatus(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val running: Boolean = false,
    val ready: Boolean = false,
    val blockers: List<String> = emptyList(),
    val providers: List<String> = emptyList(),
    val games: List<GameDescriptor> = emptyList(),
)

@Serializable
data class GameDescriptor(
    @SerialName("game_type") val gameType: String = "",
    val label: String = "",
    val enabled: Boolean = true,
    val mode: String = "",
    val type: String = "",
    val id: String = "",
    val name: String = "",
    val title: String = "",
    val description: String = "",
    val icon: String = "",
    @SerialName("icon_emoji") val iconEmoji: String = "",
    @SerialName("lucide_icon") val lucideIcon: String = "",
    val category: String = "",
    @SerialName("sub_category") val subCategory: String = "",
    val tags: List<String> = emptyList(),
    val engine: String = "",
    val source: String = "",
    @SerialName("min_players") val minPlayers: Int = 1,
    @SerialName("max_players") val maxPlayers: Int = 2,
    @SerialName("supports_solo") val supportsSolo: Boolean = false,
    @SerialName("supports_coop") val supportsCoop: Boolean = false,
    @SerialName("ai_fill") val aiFill: Boolean = false,
    @SerialName("supports_side_choice") val supportsSideChoice: Boolean = false,
    @SerialName("supports_lite_ui") val supportsLiteUi: Boolean = false,
    @SerialName("constellation_index") val constellationIndex: Int = 0,
) {
    val resolvedId: String get() = gameType.ifBlank { type.ifBlank { id } }
    val resolvedTitle: String get() = label.ifBlank { name.ifBlank { title.ifBlank { resolvedId } } }
    val canonicalKind: String get() = resolvedId.substringAfter(':').ifBlank { resolvedId }.lowercase()
}

@Serializable
data class MapServiceStatus(
    val available: Boolean = false,
    val installed: Boolean = false,
    val running: Boolean = false,
    @SerialName("proxy_base") val proxyBase: String = "/map",
    val reason: String? = null,
)

@Serializable
data class CottageScheduleItem(
    val title: String = "",
    @SerialName("time_range") val timeRange: String = "",
    @SerialName("start_time") val startTime: String = "",
    @SerialName("end_time") val endTime: String = "",
    val room: String = "",
    val status: String = "ongoing",
    @SerialName("completed_count") val completedCount: Int? = null,
    @SerialName("total_count") val totalCount: Int? = null,
)

@Serializable
data class CompanionPresence(
    @SerialName("role_name") val roleName: String = "伙伴",
    @SerialName("avatar_url") val avatarUrl: String = "",
    @SerialName("avatar_version") val avatarVersion: String = "",
    val mood: String = "calm_warm",
    @SerialName("mood_label") val moodLabel: String = "安静陪伴中",
    @SerialName("mood_emoji") val moodEmoji: String = "🌿",
    @SerialName("local_city") val localCity: String = "",
    val timezone: String = "",
    @SerialName("local_time_iso") val localTimeIso: String = "",
    @SerialName("local_time_display") val localTimeDisplay: String = "",
    val weather: CompanionWeather = CompanionWeather(),
    val room: String = "",
    val activity: String = "",
    @SerialName("short_quote") val shortQuote: String = "",
    @SerialName("companion_coords") val companionCoords: GeoPoint? = null,
    @SerialName("user_city") val userCity: String = "",
    @SerialName("distance_km") val distanceKm: Double? = null,
    @SerialName("map_available") val mapAvailable: Boolean = false,
    @SerialName("world_mode") val worldMode: String = "",
    @SerialName("world_name") val worldName: String = "",
    @SerialName("place_name") val placeName: String = "",
    @SerialName("room_available") val roomAvailable: Boolean = false,
    @SerialName("stay_mode") val stayMode: String = "",
    @SerialName("user_home_city") val userHomeCity: String = "",
    @SerialName("current_schedule") val currentSchedule: CottageScheduleItem? = null,
    @SerialName("schedule_title") val scheduleTitle: String = "",
    @SerialName("schedule_time_range") val scheduleTimeRange: String = "",
    @SerialName("schedule_completed_count") val scheduleCompletedCount: Int? = null,
    @SerialName("schedule_total_count") val scheduleTotalCount: Int? = null,
    @SerialName("cottage_theme") val cottageTheme: String = "",
    @SerialName("updated_at") val updatedAt: Double = 0.0,
    val source: String = "fallback",
) {
    val isVirtualWorld: Boolean
        get() {
            val clean = worldMode.trim().lowercase()
            return clean.isNotEmpty() && clean != "real" && clean != "real_earth"
        }
}

@Serializable
data class CompanionWeather(
    val condition: String = "clear",
    val label: String = "",
    val icon: String = "clear",
    @SerialName("temperature_c") val temperatureC: Double? = null,
    @SerialName("is_night") val isNight: Boolean? = null,
    @SerialName("weather_code") val weatherCode: Int? = null,
    @SerialName("adverse_level") val adverseLevel: Int? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class GeoPoint(
    @JsonNames("lat") val latitude: Double,
    @JsonNames("lng") val longitude: Double,
)

@Serializable
data class PlaceMatchPayload(
    val id: String = "",
    val matched: Boolean = false,
    val name: String = "",
    val kind: String = "",
    @SerialName("distance_m") val distanceM: Double = 0.0,
    @SerialName("radius_m") val radiusM: Double = 150.0,
    val confidence: String = "",
    val aliases: List<String> = emptyList(),
    @SerialName("parent_name") val parentName: String = "",
    val amap: AmapGeoInfo? = null,
)

@Serializable
data class AmapGeoInfo(
    val province: String = "",
    val city: String = "",
    val district: String = "",
    val township: String = "",
    val street: String = "",
    val number: String = "",
    @SerialName("business_area") val businessArea: String = "",
    val aoi: String = "",
    val building: String = "",
    val neighborhood: String = "",
    val poi: String = "",
    @SerialName("poi_type") val poiType: String = "",
    @SerialName("formatted_address") val formattedAddress: String = "",
    @SerialName("area_label") val areaLabel: String = "",
    @SerialName("street_label") val streetLabel: String = "",
    @SerialName("precise_label") val preciseLabel: String = "",
    val source: String = "",
)

@Serializable
data class LocationUploadRequest(
    val latitude: Double,
    val longitude: Double,
    val provider: String,
    @SerialName("coord_system") val coordSystem: String,
    @SerialName("accuracy_m") val accuracyM: Double,
    @SerialName("altitude_m") val altitudeM: Double? = null,
    @SerialName("speed_mps") val speedMps: Double = 0.0,
    val bearing: Double? = null,
    @SerialName("captured_at") val capturedAt: Double,
    val label: String = "",
    @SerialName("motion_state") val motionState: String = "unknown",
    @SerialName("geofence_event") val geofenceEvent: String? = null,
    val place: PlaceMatchPayload = PlaceMatchPayload(),
    @SerialName("travel_phase") val travelPhase: String? = null,
    @SerialName("travel_mode") val travelMode: String? = null,
    @SerialName("baro_hpa") val baroHpa: Double? = null,
    @SerialName("airplane_mode") val airplaneMode: Boolean? = null,
    @SerialName("satellites_used") val satellitesUsed: Int? = null,
    @SerialName("avg_cn0_db_hz") val avgCn0DbHz: Double? = null,
    @SerialName("dual_freq_l5") val dualFreqL5: Boolean? = null,
    @SerialName("request_id") val requestId: String = "",
    @SerialName("expected_gateway_id") val expectedGatewayId: String? = null,
    @SerialName("expected_user_id") val expectedUserId: String? = null,
    @SerialName("expected_persona_id") val expectedPersonaId: String? = null,
)

@Serializable
data class TravelPlaceRef(
    val name: String = "",
    val kind: String = "custom",
    val city: String = "",
)

@Serializable
data class TravelEventUploadRequest(
    val schema: String = "companion.user-travel-event.v1",
    @SerialName("event_id") val eventId: String,
    @SerialName("event_type") val eventType: String,
    val type: String = eventType,
    @SerialName("occurred_at") val occurredAt: Double,
    val mode: String = "unknown",
    @SerialName("from_place") val fromPlace: TravelPlaceRef? = null,
    @SerialName("to_place") val toPlace: TravelPlaceRef? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("coord_system") val coordSystem: String = "wgs84",
    @SerialName("altitude_m") val altitudeM: Double? = null,
    @SerialName("speed_mps") val speedMps: Double? = null,
    @SerialName("distance_km") val distanceKm: Double? = null,
    @SerialName("duration_min") val durationMin: Int = 0,
    @SerialName("offline_gap_min") val offlineGapMin: Int = 0,
    val confidence: Double = 0.85,
    @SerialName("trip_plan_id") val tripPlanId: String? = null,
    @SerialName("reaction_mode") val reactionMode: String = "milestones",
    @SerialName("proactive_travel_mode") val proactiveTravelMode: String? = null,
    val source: String? = null,
)

@Serializable
data class TravelEventResponse(
    val accepted: Boolean = true,
    val deduplicated: Boolean = false,
    @SerialName("event_id") val eventId: String = "",
    val phase: String = "",
    val serverUnsupported: Boolean = false,
)

@Serializable
data class TripPlan(
    @SerialName("plan_id") val planId: String = "",
    val title: String = "",
    val mode: String = "flight", // walk | transit | car | rail | flight
    @SerialName("flight_no") val flightNo: String = "",
    @SerialName("origin_city") val originCity: String = "",
    @SerialName("dest_city") val destCity: String = "",
    @SerialName("origin_lat") val originLat: Double? = null,
    @SerialName("origin_lng") val originLng: Double? = null,
    @SerialName("dest_lat") val destLat: Double? = null,
    @SerialName("dest_lng") val destLng: Double? = null,
    @SerialName("departure_at") val departureAt: Double? = null,
    @SerialName("eta_at") val etaAt: Double? = null,
    val status: String = "planned", // planned | boarding | in_transit | landed | completed | cancelled
    @SerialName("carriage_seat") val carriageSeat: String = "",
    @SerialName("gate_platform") val gatePlatform: String = "",
    @SerialName("delay_minutes") val delayMinutes: Int? = null,
    val source: String = "",
)

@Serializable
data class TripPlanRecord(val plan: TripPlan?, val revision: Long? = null)

data class TravelLiveSnapshot(
    val phase: String = "idle", // idle | departed | commuting | airport | in_flight | arrived
    val mode: String = "unknown", // walk | bike | car | transit | rail | flight | unknown
    val fromPlace: TravelPlaceRef? = null,
    val toPlace: TravelPlaceRef? = null,
    val distanceKm: Double = 0.0,
    val durationMin: Int = 0,
    val baroHpa: Double? = null,
    val barometerAvailable: Boolean = false,
    val cabinPressureDropDetected: Boolean = false,
    val airplaneModeOn: Boolean = false,
    val activePlan: TripPlan? = null,
    val planVersion: String = "",
    val planSyncMessage: String = "",
    val planConflict: TripPlanRecord? = null,
    val lastEventType: String = "",
    val lastEventAtMs: Long = 0L,
    val pendingQueueCount: Int = 0,
    val reactionMode: TravelReactionMode = TravelReactionMode.MILESTONES,
) {
    val isActivelyTraveling: Boolean
        get() = phase in setOf("departed", "commuting", "airport", "in_flight") ||
            (activePlan != null && activePlan.status !in setOf("completed", "cancelled"))
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LocationSnapshot(
    val available: Boolean = false,
    val reason: String? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    @SerialName("exact_latitude") val exactLatitude: Double? = null,
    @SerialName("exact_longitude") val exactLongitude: Double? = null,
    @SerialName("coord_system") val coordSystem: String = "wgs84",
    val provider: String = "",
    @SerialName("address_precision") val addressPrecision: String = "district",
    @SerialName("accuracy_m") val accuracyM: Double = 0.0,
    @SerialName("speed_mps") val speedMps: Double = 0.0,
    val label: String = "",
    val amap: AmapGeoInfo? = null,
    @SerialName("effective_prompt_preview") val effectivePromptPreview: String = "",
    val place: PlaceMatchPayload? = null,
    @SerialName("captured_at") val capturedAt: Double = 0.0,
    @SerialName("received_at") val receivedAt: Double = 0.0,
    @SerialName("heartbeat_renewed_at") val heartbeatRenewedAt: Double = 0.0,
    @SerialName("arrived_at") val arrivedAt: Double = 0.0,
    @SerialName("stay_seconds") val staySeconds: Int = 0,
    @SerialName("age_seconds") val ageSeconds: Int = 0,
    val freshness: String = "",
    val stale: Boolean = false,
    @SerialName("fresh_ttl_seconds") val freshTtlSeconds: Int? = null,
    @SerialName("grace_ttl_seconds")
    @JsonNames("heartbeat_grace_seconds")
    val graceTtlSeconds: Int? = null,
    @SerialName("grace_remaining_seconds") val graceRemainingSeconds: Int? = null,
    @SerialName("is_grace_period") val isGracePeriod: Boolean = false,
    @SerialName("wifi_anchored") val wifiAnchored: Boolean = false,
    @SerialName("stay_mode") val stayMode: String = "",
    @SerialName("home_city")
    @JsonNames("home_base_city")
    val homeCity: String = "",
    @SerialName("distance_from_home_km") val distanceFromHomeKm: Double? = null,
    @SerialName("request_id") val requestId: String = "",
    val accepted: Boolean? = null,
) {
    val homeBaseCity: String
        get() = homeCity

    val heartbeatGraceSeconds: Int?
        get() = graceTtlSeconds

    val isInGracePeriod: Boolean
        get() = freshness.equals("grace", ignoreCase = true) || stale || isGracePeriod

    val isTravelingAway: Boolean
        get() = stayMode.equals("traveling_away", ignoreCase = true)

    val effectiveSyncedAtMs: Long
        get() {
            val latestSec = maxOf(capturedAt, receivedAt, heartbeatRenewedAt)
            return if (latestSec > 0.0) (latestSec * 1000.0).toLong() else 0L
        }
    val resolvedAmap: AmapGeoInfo?
        get() = amap ?: place?.amap

    val resolvedPreview: String
        get() {
            if (effectivePromptPreview.isNotBlank()) return effectivePromptPreview
            if (place?.matched == true && place.name.isNotBlank()) return "${place.name}（常用地点）"
            val geo = resolvedAmap
            if (geo != null) {
                val resolved = when (addressPrecision) {
                    "precise" -> geo.preciseLabel.ifBlank { geo.formattedAddress.ifBlank { geo.streetLabel.ifBlank { geo.areaLabel } } }
                    "street" -> geo.streetLabel.ifBlank { geo.areaLabel }
                    else -> geo.areaLabel.ifBlank { listOf(geo.city, geo.district).filter { it.isNotBlank() }.joinToString("") }
                }
                if (resolved.isNotBlank()) return resolved
            }
            val lat = exactLatitude ?: latitude
            val lon = exactLongitude ?: longitude
            val hasCoords = (lat != 0.0 || lon != 0.0)
            return when {
                (available || hasCoords) && hasCoords -> formatHumanCoordinateLabel(lat, lon)
                available -> "已共享当前位置"
                else -> ""
            }
        }

    companion object {
        fun formatHumanCoordinateLabel(latitude: Double, longitude: Double): String {
            val ns = if (latitude >= 0.0) "N" else "S"
            val ew = if (longitude >= 0.0) "E" else "W"
            return String.format(
                java.util.Locale.US,
                "已共享当前位置 · %.2f°%s, %.2f°%s",
                kotlin.math.abs(latitude),
                ns,
                kotlin.math.abs(longitude),
                ew,
            )
        }
    }
}

@Serializable
data class DeviceStatusRequest(
    @SerialName("device_name") val deviceName: String,
    val platform: String = "android",
    @SerialName("app_state") val appState: String,
    @SerialName("battery_percent") val batteryPercent: Double?,
    val charging: Boolean,
    @SerialName("captured_at") val capturedAt: Double,
    @SerialName("screen_on") val screenOn: Boolean? = null,
    @SerialName("local_time") val localTime: String? = null,
    val timezone: String? = null,
    @SerialName("proactive_travel_mode") val proactiveTravelMode: String? = null,
    @SerialName("wifi_anchor") val wifiAnchor: String? = null,
    @SerialName("wifi_ssid") val wifiSsid: String? = null,
    @SerialName("audio_route") val audioRoute: String? = null,
    @SerialName("bluetooth_device_name") val bluetoothDeviceName: String? = null,
    @SerialName("car_bluetooth_connected") val carBluetoothConnected: Boolean? = null,
    @SerialName("driving_quiet_shield") val drivingQuietShield: Boolean? = null,
    @SerialName("dnd_active") val dndActive: Boolean? = null,
    @SerialName("dnd_filter_mode") val dndFilterMode: String? = null,
    @SerialName("next_alarm_hour_bucket") val nextAlarmHourBucket: String? = null,
    @SerialName("next_alarm_epoch_sec") val nextAlarmEpochSec: Double? = null,
    @SerialName("is_early_rise") val isEarlyRise: Boolean? = null,
    @SerialName("low_battery_alert") val lowBatteryAlert: Boolean? = null,
    @SerialName("morning_unplug") val morningUnplug: Boolean? = null,
)

@Serializable
data class LifeSignalCardPayload(
    @SerialName("card_key") val cardKey: String,
    val kind: String,
    val category: String,
    val stage: String,
    @SerialName("app_package") val appPackage: String = "",
    @SerialName("app_label") val appLabel: String = "",
    @SerialName("detail_level") val detailLevel: String = "balanced",
    @SerialName("extraction_tier") val extractionTier: String = "tier3_standard_extras",
    @SerialName("is_ongoing") val isOngoing: Boolean = false,
    @SerialName("eta_minutes") val etaMinutes: Int? = null,
    @SerialName("eta_bucket") val etaBucket: String? = null,
    @SerialName("progress_percent") val progressPercent: Int? = null,
    val destination: String? = null,
    @SerialName("train_or_flight_no") val trainOrFlightNo: String? = null,
    @SerialName("carriage_seat") val carriageSeat: String? = null,
    @SerialName("gate_platform") val gatePlatform: String? = null,
    @SerialName("pickup_code") val pickupCode: String? = null,
    @SerialName("parcel_code") val parcelCode: String? = null,
    @SerialName("store_or_brand") val storeOrBrand: String? = null,
    @SerialName("plate_tail") val plateTail: String? = null,
    @SerialName("movie_or_meal_seat") val movieOrMealSeat: String? = null,
    @SerialName("delay_minutes") val delayMinutes: Int? = null,
    @SerialName("weather_alert_type") val weatherAlertType: String? = null,
    @SerialName("weather_severity") val weatherSeverity: String? = null,
    val summary: String? = null,
    @SerialName("raw_title") val rawTitle: String? = null,
    @SerialName("raw_text") val rawText: String? = null,
    @SerialName("ttl_seconds") val ttlSeconds: Int = 14400,
    val persist: Boolean = false,
    @SerialName("captured_at") val capturedAt: Double = 0.0,
    // Backward-compatible aliases for legacy gateways alongside canonical CEP v2 fields (`stage`, `app_package`, `kind`, `progress_percent`)
    val status: String? = null,
    val source: String? = null,
    @SerialName("card_type") val cardType: String? = null,
    @SerialName("progress_pct") val progressPct: Int? = null,
)

@Serializable
data class SystemContextSignalPayload(
    @SerialName("ttl_seconds") val ttlSeconds: Int = 7_200,
    @SerialName("wifi_anchor") val wifiAnchor: String? = null,
    @SerialName("wifi_ssid") val wifiSsid: String? = null,
    @SerialName("audio_route") val audioRoute: String? = null,
    @SerialName("bluetooth_device_name") val bluetoothDeviceName: String? = null,
    @SerialName("car_bluetooth_connected") val carBluetoothConnected: Boolean = false,
    @SerialName("driving_quiet_shield") val drivingQuietShield: Boolean = false,
    @SerialName("dnd_active") val dndActive: Boolean = false,
    @SerialName("dnd_filter_mode") val dndFilterMode: String = "all",
    @SerialName("next_alarm_hour_bucket") val nextAlarmHourBucket: String? = null,
    @SerialName("next_alarm_epoch_sec") val nextAlarmEpochSec: Double? = null,
    @SerialName("is_early_rise") val isEarlyRise: Boolean = false,
    @SerialName("battery_percent") val batteryPercent: Double? = null,
    val charging: Boolean? = null,
    @SerialName("low_battery_alert") val lowBatteryAlert: Boolean? = null,
    @SerialName("morning_unplug") val morningUnplug: Boolean? = null,
    @SerialName("captured_at") val capturedAt: Double = 0.0,
)

@Serializable
data class LifeSignalBatchRequest(
    val schema: String = "companion.life-signal.v1",
    @SerialName("captured_at") val capturedAt: Double,
    @SerialName("detail_level") val detailLevel: String = "balanced",
    @SerialName("proactive_travel_mode") val proactiveTravelMode: String = "minimal_quiet",
    val cards: List<LifeSignalCardPayload> = emptyList(),
    @SerialName("removed_card_keys") val removedCardKeys: List<String> = emptyList(),
    @SerialName("system_context") val systemContext: SystemContextSignalPayload? = null,
)

@Serializable
data class LifeSignalPushResponse(
    val accepted: Boolean = false,
    @SerialName("driving_quiet_shield") val drivingQuietShield: Boolean? = null,
    val count: Int = 0,
    val serverUnsupported: Boolean = false,
)

@Serializable
data class DeviceStatusSnapshot(
    val available: Boolean = false,
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("app_state") val appState: String = "",
    @SerialName("battery_percent") val batteryPercent: Double? = null,
    val charging: Boolean = false,
)

@Serializable
data class NowPlayingInfo(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val app: String = "",
    @SerialName("is_playing") val isPlaying: Boolean = true,
)

@Serializable
data class DeviceActivityRequest(
    val consent: Boolean = true,
    @SerialName("captured_at") val capturedAt: Double,
    @SerialName("app_id") val appId: String,
    @SerialName("app_label") val appLabel: String,
    @SerialName("display_title") val displayTitle: String,
    val category: String,
    @SerialName("app_state") val appState: String = "foreground",
    @SerialName("privacy_mode") val privacyMode: Boolean = true,
    @SerialName("music_playing") val musicPlaying: Boolean = false,
    @SerialName("music_source") val musicSource: String = "",
    @SerialName("now_playing") val nowPlaying: NowPlayingInfo? = null,
    @SerialName("routine_signal") val routineSignal: String? = null,
)

@Serializable
data class DeviceActivitySnapshot(
    val available: Boolean = false,
    val category: String = "",
    @SerialName("app_label") val appLabel: String = "",
    @SerialName("display_title") val displayTitle: String = "",
    @SerialName("now_playing") val nowPlaying: NowPlayingInfo? = null,
    @SerialName("routine_signal") val routineSignal: String? = null,
)

@Serializable
data class TelemetryMeasurement(
    val type: String,
    val value: Double,
    val unit: String,
    val label: String = "",
    @SerialName("captured_at") val capturedAt: Double,
    @SerialName("date_iso") val dateIso: String? = null,
)

@Serializable
data class TelemetryEvent(
    @SerialName("event_id") val eventId: String = "",
    val type: String,
    val label: String = "",
    val category: String = "",
    @SerialName("occurred_at") val occurredAt: Double,
    @SerialName("started_at") val startedAt: Double? = null,
    @SerialName("ended_at") val endedAt: Double? = null,
    @SerialName("duration_minutes") val durationMinutes: Double? = null,
    val calories: Double? = null,
)

@Serializable
data class TelemetryUploadRequest(
    val source: String = "health_connect",
    @SerialName("captured_at") val capturedAt: Double,
    val measurements: List<TelemetryMeasurement>,
    val events: List<TelemetryEvent> = emptyList(),
)

@Serializable
data class HealthSnapshotDevicePayload(
    val platform: String = "android",
    val name: String = "",
)

@Serializable
data class HealthSnapshotSleepPayload(
    @SerialName("in_bed_min") val inBedMin: Int? = null,
    @SerialName("asleep_min") val asleepMin: Int? = null,
    @SerialName("deep_min") val deepMin: Int? = null,
    @SerialName("rem_min") val remMin: Int? = null,
    @SerialName("awake_count") val awakeCount: Int? = null,
    val bedtime: Double? = null,
    val waketime: Double? = null,
)

@Serializable
data class HealthSnapshotWorkoutPayload(
    val type: String, // running | walking | cycling | swimming | strength | other
    val start: Double,
    @SerialName("duration_sec") val durationSec: Int,
    @SerialName("energy_kcal") val energyKcal: Double? = null,
    @SerialName("distance_m") val distanceM: Double? = null,
)

@Serializable
data class HealthSnapshotDayPayload(
    @SerialName("update_fields") val updateFields: List<String>? = null,
    val date: String, // YYYY-MM-DD
    val sleep: HealthSnapshotSleepPayload? = null,
    @SerialName("resting_hr") val restingHr: Int? = null,
    @SerialName("hrv_sdnn_ms") val hrvSdnnMs: Double? = null,
    val steps: Int? = null,
    @SerialName("active_energy_kcal") val activeEnergyKcal: Double? = null,
    val workouts: List<HealthSnapshotWorkoutPayload> = emptyList(),
)

@Serializable
data class HealthSnapshotUploadRequest(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("expected_gateway_id") val expectedGatewayId: String? = null,
    @SerialName("expected_user_id") val expectedUserId: String? = null,
    @SerialName("expected_persona_id") val expectedPersonaId: String? = null,
    val source: String = "health_connect",
    val timezone: String,
    @SerialName("captured_at") val capturedAt: Double,
    val device: HealthSnapshotDevicePayload? = null,
    val days: List<HealthSnapshotDayPayload>,
)

@Serializable
data class HealthSnapshotUploadReceipt(
    val accepted: Boolean = false,
    @SerialName("days_written") val daysWritten: Int = 0,
    val serverUnsupported: Boolean = false,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CompanionMemoryHighlight(
    val id: String = "",
    val title: String = "",
    @JsonNames("summary", "text", "snippet")
    val content: String = "",
    val category: String = "",
    @SerialName("date_label")
    @JsonNames("date", "time_label")
    val dateLabel: String = "",
    @SerialName("created_at") val createdAt: Double = 0.0,
) {
    val displayText: String get() = content.ifBlank { title }.trim()
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CompanionMemorySummary(
    val available: Boolean = true,
    @SerialName("total_memories")
    @JsonNames("total", "count", "memory_count")
    val totalMemories: Int? = null,
    val counts: Map<String, Int> = emptyMap(),
    val summary: String = "",
    @JsonNames("recent_highlights", "items", "memories", "entries")
    val highlights: List<CompanionMemoryHighlight> = emptyList(),
    @SerialName("recent_topics")
    @JsonNames("topics", "tags")
    val recentTopics: List<String> = emptyList(),
    @SerialName("updated_at") val updatedAt: Double = 0.0,
) {
    val hasVisibleContent: Boolean
        get() = available && (summary.isNotBlank() || highlights.any { it.displayText.isNotBlank() } || totalMemories != null)
}

@Serializable
data class MomentLocationPayload(
    val latitude: Double,
    val longitude: Double,
    @SerialName("coord_system") val coordSystem: String = "wgs84",
    val label: String = "",
    @SerialName("captured_at") val capturedAt: Double = 0.0,
) {
    fun isRecent(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs - (capturedAt * 1000).toLong() in 0L..540_000L
}

fun LocationSnapshot.asSharePreview(nowMs: Long = System.currentTimeMillis()): MomentLocationPayload? {
    val ageMs = nowMs - (capturedAt * 1000).toLong()
    if (!available || ageMs !in 0L..540_000L || (latitude == 0.0 && longitude == 0.0)) return null
    val precision = when (addressPrecision) {
        "precise" -> 1_000_000.0
        "street" -> 1_000.0
        else -> 100.0
    }
    val lat = kotlin.math.round(latitude * precision) / precision
    val lon = kotlin.math.round(longitude * precision) / precision
    val label = when (addressPrecision) {
        "precise" -> resolvedPreview
        "street" -> resolvedAmap?.streetLabel.orEmpty()
        else -> resolvedAmap?.areaLabel.orEmpty()
    }.ifBlank { LocationSnapshot.formatHumanCoordinateLabel(lat, lon) }
    return MomentLocationPayload(lat, lon, coordSystem, label, capturedAt)
}

@Serializable
data class MomentUploadRequest(
    val kind: String,
    val caption: String = "",
    @SerialName("media_base64") val mediaBase64: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("duration_ms") val durationMs: Long = 0L,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("captured_at") val capturedAt: Double,
    val location: MomentLocationPayload? = null,
    @SerialName("weather_hint") val weatherHint: String = "",
    @SerialName("pin_to_map") val pinToMap: Boolean = false,
    @SerialName("deliver_to_chat") val deliverToChat: Boolean = true,
    @SerialName("idempotency_key") val idempotencyKey: String? = null,
    @SerialName("expected_gateway_id") val expectedGatewayId: String? = null,
    @SerialName("expected_user_id") val expectedUserId: String? = null,
    @SerialName("expected_persona_id") val expectedPersonaId: String? = null,
    @kotlinx.serialization.Transient val pairingId: String = "",
    @kotlinx.serialization.Transient val locationGrantId: String = "",
    // CEP v2 voice & media contract fields
    @SerialName("media_type") val mediaType: String? = null,
    @SerialName("audio_base64") val audioBase64: String? = null,
    @SerialName("audio_duration_sec") val audioDurationSec: Double? = null,
    val transcript: String? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MomentUploadResult(
    @SerialName("moment_id")
    @JsonNames("id")
    val momentId: String = "",
    val kind: String = "",
    @SerialName("media_kind") val mediaKind: String = "",
    @SerialName("delivered_to_chat") val deliveredToChat: Boolean = false,
    @SerialName("pinned_to_map")
    @JsonNames("pinned")
    val pinnedToMap: Boolean = false,
    @SerialName("map_pin_id")
    @JsonNames("pin_id")
    val mapPinId: String? = null,
    @SerialName("map_pin_reason") val mapPinReason: String? = null,
    @SerialName("received_at") val receivedAt: Double = 0.0,
    @SerialName("idempotency_key") val idempotencyKey: String? = null,
    @SerialName("delivery_status") val deliveryStatus: String = "",
    @kotlinx.serialization.Transient val historySaved: Boolean = true,
    val unsupportedOnServer: Boolean = false,
    val savedLocalOnly: Boolean = false,
) {
    val confirmedChat: Boolean
        get() = !isSavedLocalOnly && momentId.isNotBlank() && deliveredToChat &&
            (deliveryStatus.isBlank() || deliveryStatus == "delivered")

    fun receiptLabel(requestedMap: Boolean = false): String {
        val chat = when {
            isSavedLocalOnly -> "仅保存在本机"
            confirmedChat -> "已记入对话"
            momentId.isNotBlank() && deliveryStatus in setOf("failed", "not_requested") -> "小屋已收到，未记入对话"
            momentId.isNotBlank() -> "小屋已收到，对话状态待确认"
            else -> "暂时无法确认送达"
        }
        return when {
            !requestedMap || isSavedLocalOnly -> chat
            pinnedToMap -> "$chat，已保存到地图"
            else -> "$chat，地图未确认保存"
        }
    }

    val isSavedLocalOnly: Boolean
        get() = savedLocalOnly || unsupportedOnServer

    fun resolvedKind(fallbackKind: String): String {
        val explicit = kind.trim().takeIf { it.isNotEmpty() && !it.equals("none", ignoreCase = true) }
        if (explicit != null) return explicit
        val media = mediaKind.trim().takeIf { it.isNotEmpty() && !it.equals("none", ignoreCase = true) }
        if (media != null) return media
        return fallbackKind.trim().ifBlank { "text" }
    }

    companion object {
        fun savedLocalOnly(
            kind: String = "text",
            localMomentId: String = "",
        ): MomentUploadResult = MomentUploadResult(
            momentId = localMomentId,
            kind = kind,
            deliveredToChat = false,
            pinnedToMap = false,
            mapPinId = null,
            mapPinReason = "saved_local_only",
            receivedAt = 0.0,
            unsupportedOnServer = true,
            savedLocalOnly = true,
        )
    }
}

@Serializable
data class RoomCreateRequest(
    val mode: String,
    @SerialName("request_id") val requestId: String,
    val client: String = "android_native",
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RoomCreateResult(
    val url: String = "",
    @SerialName("join_url") val joinUrl: String = "",
    @SerialName("room_url") val roomUrl: String = "",
    @SerialName("room_id") val roomId: String = "",
    @kotlinx.serialization.json.JsonNames("room_mode") val mode: String = "",
    @SerialName("game_type") val gameType: String = "",
    val engine: String = "",
    @SerialName("reused_room") val reusedRoom: Boolean = false,
    @SerialName("switched_game") val switchedGame: Boolean = false,
    val uncertain: Boolean = false,
    @SerialName("expires_at") val expiresAt: Double? = null,
    @SerialName("request_id") val requestId: String = "",
    @SerialName("round_number") val roundNumber: Int = 1,
) {
    val resolvedUrl: String get() = url.ifBlank { joinUrl }.ifBlank { roomUrl }
}

@Serializable
data class RoomPrepareResult(
    val ready: Boolean = false,
)

@Serializable
data class RoomInviteRequest(
    val mode: String = "call",
    val title: String = "",
    @SerialName("room_url") val roomUrl: String = "",
    @SerialName("request_id") val requestId: String = "",
)

@Serializable
data class RoomInviteResult(
    @SerialName("invitation_id") val invitationId: String = "",
    val url: String = "",
    val mode: String = "",
    @SerialName("expires_at") val expiresAt: Double? = null,
)

@Serializable
data class RoomJoinRequest(
    @SerialName("invitation_id") val invitationId: String,
    @SerialName("request_id") val requestId: String = "",
    val client: String = "android_native",
)

@Serializable
data class ScreenHeartbeatRequest(
    @SerialName("client_id") val clientId: String,
    val streaming: Boolean = false,
)

@Serializable
data class GameRoomCreateRequest(
    @SerialName("game_type") val gameType: String,
    @SerialName("request_id") val requestId: String,
    val side: String? = null,
    val difficulty: String? = null,
    @SerialName("ai_fill") val aiFill: Boolean? = null,
)

@Serializable
data class HandoffOffer(
    val kind: String = "",
    val title: String = "",
    val url: String = "",
    @SerialName("invitation_id") val invitationId: String = "",
    @SerialName("expires_at") val expiresAt: Double = 0.0,
    @SerialName("game_type") val gameType: String = "",
)

@Serializable
data class PairedDeviceInfo(
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("created_at") val createdAt: Double = 0.0,
    @SerialName("last_seen_at") val lastSeenAt: Double = 0.0,
    @SerialName("refresh_expires_at") val refreshExpiresAt: Double = 0.0,
    val current: Boolean = false,
)

private object IndoorJsonNormalizer {

    fun canonicalize(
        source: JsonObject,
        aliasMap: Map<String, List<String>>,
    ): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(source.size)
        for ((k, v) in source) {
            out[k] = v
        }
        for ((canonical, aliases) in aliasMap) {
            val existing = out[canonical]
            val existingMissing = existing == null || existing is JsonNull ||
                (existing is JsonPrimitive && existing.isString && existing.content.isBlank())
            if (existingMissing) {
                for (alias in aliases) {
                    val candidate = out[alias]
                    if (candidate != null && candidate !is JsonNull) {
                        out[canonical] = candidate
                        break
                    }
                }
            }
            for (alias in aliases) {
                if (alias != canonical) {
                    out.remove(alias)
                }
            }
        }
        return JsonObject(out)
    }

    fun extractFurnitureLabels(arr: JsonArray): JsonArray = buildJsonArray {
        arr.forEach { item ->
            val label = when (item) {
                is JsonPrimitive -> item.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                is JsonObject -> listOf("label", "name", "type", "kind")
                    .firstNotNullOfOrNull { key ->
                        (item[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    }
                else -> null
            }
            if (!label.isNullOrBlank()) {
                add(JsonPrimitive(label))
            }
        }
    }

    fun parseViewBoxAspectRatio(elem: JsonElement?): Float? {
        if (elem == null || elem is JsonNull) return null
        return when (elem) {
            is JsonArray -> {
                val w = (elem.getOrNull(2) as? JsonPrimitive)?.floatOrNull ?: return null
                val h = (elem.getOrNull(3) as? JsonPrimitive)?.floatOrNull ?: return null
                if (w > 0f && h > 0f) (w / h).coerceIn(1.0f, 1.85f) else null
            }
            is JsonPrimitive -> {
                val parts = elem.content.trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
                if (parts.size >= 4 && parts[2] > 0f && parts[3] > 0f) {
                    (parts[2] / parts[3]).coerceIn(1.0f, 1.85f)
                } else {
                    null
                }
            }
            else -> null
        }
    }
}

object FlexibleVoxelBlocksSerializer : KSerializer<List<List<Int>>> {
    private val delegate = ListSerializer(ListSerializer(Int.serializer()))
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: List<List<Int>>) {
        delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): List<List<Int>> {
        val jsonDecoder = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val arr = jsonDecoder.decodeJsonElement() as? JsonArray ?: return emptyList()
        return arr.mapNotNull { entry ->
            when (entry) {
                is JsonArray -> {
                    if (entry.size < 4) return@mapNotNull null
                    val x = entry[0].asCoercedInt() ?: return@mapNotNull null
                    val y = entry[1].asCoercedInt() ?: return@mapNotNull null
                    val z = entry[2].asCoercedInt() ?: return@mapNotNull null
                    val mat = entry[3].asCoercedInt() ?: 1
                    listOf(x, y, z, mat)
                }
                is JsonObject -> {
                    val x = entry["x"].asCoercedInt() ?: return@mapNotNull null
                    val y = entry["y"].asCoercedInt() ?: return@mapNotNull null
                    val z = entry["z"].asCoercedInt() ?: return@mapNotNull null
                    val mat = entry["mat_id"].asCoercedInt()
                        ?: entry["matId"].asCoercedInt()
                        ?: entry["material"].asCoercedInt()
                        ?: 1
                    listOf(x, y, z, mat)
                }
                else -> null
            }
        }
    }

    private fun JsonElement?.asCoercedInt(): Int? {
        val prim = this as? JsonPrimitive ?: return null
        return prim.intOrNull ?: prim.floatOrNull?.toInt()
    }
}

@Serializable(with = IndoorLightingSpecSerializer::class)
data class IndoorLightingSpec(
    @SerialName("ambient_preset") val ambientPreset: String = "auto",
    @SerialName("lamps_on") val lampsOn: Boolean = true,
    @SerialName("curtain_open") val curtainOpen: Boolean = true,
    @SerialName("window_view") val windowView: String = "auto",
)

@Serializable
private data class IndoorLightingSpecSurrogate(
    @SerialName("ambient_preset") val ambientPreset: String = "auto",
    @SerialName("lamps_on") val lampsOn: Boolean = true,
    @SerialName("curtain_open") val curtainOpen: Boolean = true,
    @SerialName("window_view") val windowView: String = "auto",
)

object IndoorLightingSpecSerializer : KSerializer<IndoorLightingSpec> {
    override val descriptor: SerialDescriptor = IndoorLightingSpecSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorLightingSpec) {
        encoder.encodeSerializableValue(
            IndoorLightingSpecSurrogate.serializer(),
            IndoorLightingSpecSurrogate(
                ambientPreset = value.ambientPreset,
                lampsOn = value.lampsOn,
                curtainOpen = value.curtainOpen,
                windowView = value.windowView,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorLightingSpec {
        val raw = if (decoder is JsonDecoder) {
            val elem = decoder.decodeJsonElement()
            val obj = elem as? JsonObject ?: return IndoorLightingSpec()
            val normalized = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf(
                    "ambient_preset" to listOf("ambientPreset", "preset"),
                    "lamps_on" to listOf("lampsOn", "lamp_on", "lampOn"),
                    "curtain_open" to listOf("curtainOpen"),
                    "window_view" to listOf("windowView"),
                ),
            )
            decoder.json.decodeFromJsonElement(IndoorLightingSpecSurrogate.serializer(), normalized)
        } else {
            decoder.decodeSerializableValue(IndoorLightingSpecSurrogate.serializer())
        }
        return IndoorLightingSpec(
            ambientPreset = raw.ambientPreset.ifBlank { "auto" },
            lampsOn = raw.lampsOn,
            curtainOpen = raw.curtainOpen,
            windowView = raw.windowView.ifBlank { "auto" },
        )
    }
}

@Serializable(with = IndoorVoxelLayerSerializer::class)
data class IndoorVoxelLayer(
    @SerialName("grid_unit_m") val gridUnitM: Float = 0.25f,
    val bounds: List<Int> = listOf(32, 16, 24),
    @Serializable(with = FlexibleVoxelBlocksSerializer::class)
    val blocks: List<List<Int>> = emptyList(),
) {
    val blockCount: Int get() = blocks.size
}

@Serializable
private data class IndoorVoxelLayerSurrogate(
    @SerialName("grid_unit_m") val gridUnitM: Float = 0.25f,
    val bounds: List<Int> = listOf(32, 16, 24),
    @Serializable(with = FlexibleVoxelBlocksSerializer::class)
    val blocks: List<List<Int>> = emptyList(),
)

object IndoorVoxelLayerSerializer : KSerializer<IndoorVoxelLayer> {
    override val descriptor: SerialDescriptor = IndoorVoxelLayerSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorVoxelLayer) {
        encoder.encodeSerializableValue(
            IndoorVoxelLayerSurrogate.serializer(),
            IndoorVoxelLayerSurrogate(
                gridUnitM = value.gridUnitM,
                bounds = value.bounds,
                blocks = value.blocks,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorVoxelLayer {
        val raw = if (decoder is JsonDecoder) {
            val elem = decoder.decodeJsonElement()
            val obj = elem as? JsonObject ?: return IndoorVoxelLayer()
            val normalized = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf("grid_unit_m" to listOf("gridUnitM")),
            )
            decoder.json.decodeFromJsonElement(IndoorVoxelLayerSurrogate.serializer(), normalized)
        } else {
            decoder.decodeSerializableValue(IndoorVoxelLayerSurrogate.serializer())
        }
        return IndoorVoxelLayer(
            gridUnitM = raw.gridUnitM,
            bounds = raw.bounds.takeIf { it.size >= 3 } ?: listOf(32, 16, 24),
            blocks = raw.blocks,
        )
    }
}

@Serializable(with = IndoorFurnitureItemSerializer::class)
data class IndoorFurnitureItem(
    val type: String = "",
    val label: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val rotation: Int = 0,
    @SerialName("item_id") val itemId: String? = null,
    val z: Float? = null,
    val elevation: Float? = null,
    val style: String? = null,
    val surface: String? = null,
    @SerialName("placed_by") val placedBy: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("photo_ref") val photoRef: String? = null,
    @SerialName("glb_url") val glbUrl: String? = null,
    @SerialName("lamp_on") val lampOn: Boolean? = null,
)

@Serializable
private data class IndoorFurnitureItemSurrogate(
    val type: String = "",
    val label: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val rotation: Int = 0,
    @SerialName("item_id") val itemId: String? = null,
    val z: Float? = null,
    val elevation: Float? = null,
    val style: String? = null,
    val surface: String? = null,
    @SerialName("placed_by") val placedBy: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("photo_ref") val photoRef: String? = null,
    @SerialName("glb_url") val glbUrl: String? = null,
    @SerialName("lamp_on") val lampOn: Boolean? = null,
)

object IndoorFurnitureItemSerializer : KSerializer<IndoorFurnitureItem> {
    override val descriptor: SerialDescriptor = IndoorFurnitureItemSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorFurnitureItem) {
        encoder.encodeSerializableValue(
            IndoorFurnitureItemSurrogate.serializer(),
            IndoorFurnitureItemSurrogate(
                type = value.type,
                label = value.label,
                x = value.x,
                y = value.y,
                width = value.width,
                height = value.height,
                rotation = value.rotation,
                itemId = value.itemId,
                z = value.z,
                elevation = value.elevation,
                style = value.style,
                surface = value.surface,
                placedBy = value.placedBy,
                updatedAt = value.updatedAt,
                photoRef = value.photoRef,
                glbUrl = value.glbUrl,
                lampOn = value.lampOn,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorFurnitureItem {
        val raw = if (decoder is JsonDecoder) {
            val obj = decoder.decodeJsonElement() as? JsonObject ?: return IndoorFurnitureItem()
            val normalized = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf(
                    "type" to listOf("kind"),
                    "label" to listOf("name"),
                    "width" to listOf("w"),
                    "height" to listOf("h"),
                    "item_id" to listOf("itemId", "id"),
                    "placed_by" to listOf("placedBy"),
                    "updated_at" to listOf("updatedAt"),
                    "photo_ref" to listOf("photoRef"),
                    "glb_url" to listOf("glbUrl"),
                    "lamp_on" to listOf("lampOn"),
                ),
            )
            decoder.json.decodeFromJsonElement(IndoorFurnitureItemSurrogate.serializer(), normalized)
        } else {
            decoder.decodeSerializableValue(IndoorFurnitureItemSurrogate.serializer())
        }
        return IndoorFurnitureItem(
            type = raw.type,
            label = raw.label,
            x = raw.x,
            y = raw.y,
            width = raw.width,
            height = raw.height,
            rotation = raw.rotation,
            itemId = raw.itemId?.takeIf { it.isNotBlank() },
            z = raw.z,
            elevation = raw.elevation,
            style = raw.style?.takeIf { it.isNotBlank() },
            surface = raw.surface?.takeIf { it.isNotBlank() },
            placedBy = raw.placedBy?.takeIf { it.isNotBlank() },
            updatedAt = raw.updatedAt?.takeIf { it.isNotBlank() },
            photoRef = raw.photoRef?.takeIf { it.isNotBlank() },
            glbUrl = raw.glbUrl?.takeIf { it.isNotBlank() },
            lampOn = raw.lampOn,
        )
    }
}

@Serializable(with = IndoorDoorwaySpecSerializer::class)
data class IndoorDoorwaySpec(
    val x: Float = 0f,
    val y: Float = 0f,
    val orientation: String = "right",
    val radiusNorm: Float = 0.045f,
)

@Serializable
private data class IndoorDoorwaySpecSurrogate(
    val x: Float = 0f,
    val y: Float = 0f,
    val orientation: String = "right",
    val radiusNorm: Float = 0.045f,
)

object IndoorDoorwaySpecSerializer : KSerializer<IndoorDoorwaySpec> {
    override val descriptor: SerialDescriptor = IndoorDoorwaySpecSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorDoorwaySpec) {
        encoder.encodeSerializableValue(
            IndoorDoorwaySpecSurrogate.serializer(),
            IndoorDoorwaySpecSurrogate(value.x, value.y, value.orientation, value.radiusNorm),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorDoorwaySpec {
        val raw = if (decoder is JsonDecoder) {
            val obj = decoder.decodeJsonElement() as? JsonObject ?: return IndoorDoorwaySpec()
            val normalized = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf("radiusNorm" to listOf("radius_norm", "radius")),
            )
            decoder.json.decodeFromJsonElement(IndoorDoorwaySpecSurrogate.serializer(), normalized)
        } else {
            decoder.decodeSerializableValue(IndoorDoorwaySpecSurrogate.serializer())
        }
        return IndoorDoorwaySpec(raw.x, raw.y, raw.orientation, raw.radiusNorm)
    }
}

@Serializable(with = IndoorWindowSpecSerializer::class)
data class IndoorWindowSpec(
    val x: Float = 0f,
    val y: Float = 0f,
    val lengthNorm: Float = 0.14f,
    val side: String = "top",
)

@Serializable
private data class IndoorWindowSpecSurrogate(
    val x: Float = 0f,
    val y: Float = 0f,
    val lengthNorm: Float = 0.14f,
    val side: String = "top",
)

object IndoorWindowSpecSerializer : KSerializer<IndoorWindowSpec> {
    override val descriptor: SerialDescriptor = IndoorWindowSpecSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorWindowSpec) {
        encoder.encodeSerializableValue(
            IndoorWindowSpecSurrogate.serializer(),
            IndoorWindowSpecSurrogate(value.x, value.y, value.lengthNorm, value.side),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorWindowSpec {
        val raw = if (decoder is JsonDecoder) {
            val obj = decoder.decodeJsonElement() as? JsonObject ?: return IndoorWindowSpec()
            val normalized = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf("lengthNorm" to listOf("length_norm", "length", "w")),
            )
            decoder.json.decodeFromJsonElement(IndoorWindowSpecSurrogate.serializer(), normalized)
        } else {
            decoder.decodeSerializableValue(IndoorWindowSpecSurrogate.serializer())
        }
        return IndoorWindowSpec(raw.x, raw.y, raw.lengthNorm, raw.side)
    }
}

@Serializable(with = IndoorRoomLayoutSerializer::class)
data class IndoorRoomLayout(
    val id: String = "",
    val name: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0.45f,
    val height: Float = 0.45f,
    val kind: String = "room",
    val description: String = "",
    val furniture: List<String> = emptyList(),
    val floorId: String = "F1",
    val flooring: String = "oak_plank",
    val furnitureItems: List<IndoorFurnitureItem> = emptyList(),
    val doorways: List<IndoorDoorwaySpec> = emptyList(),
    val windows: List<IndoorWindowSpec> = emptyList(),
    @SerialName("render_mode") val renderMode: String? = null,
    @SerialName("layout_rev") val layoutRev: Int? = null,
    @SerialName("house_style") val houseStyle: String? = null,
    @SerialName("wall_material") val wallMaterial: String? = null,
    val palette: Map<String, String>? = null,
    val lighting: IndoorLightingSpec? = null,
    val voxels: IndoorVoxelLayer? = null,
)

@Serializable
private data class IndoorRoomLayoutSurrogate(
    val id: String = "",
    val name: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0.45f,
    val height: Float = 0.45f,
    val kind: String = "room",
    val description: String = "",
    val furniture: List<String> = emptyList(),
    val floorId: String = "F1",
    val flooring: String = "oak_plank",
    val furnitureItems: List<IndoorFurnitureItem> = emptyList(),
    val doorways: List<IndoorDoorwaySpec> = emptyList(),
    val windows: List<IndoorWindowSpec> = emptyList(),
    @SerialName("render_mode") val renderMode: String? = null,
    @SerialName("layout_rev") val layoutRev: Int? = null,
    @SerialName("house_style") val houseStyle: String? = null,
    @SerialName("wall_material") val wallMaterial: String? = null,
    val palette: Map<String, String>? = null,
    val lighting: IndoorLightingSpec? = null,
    val voxels: IndoorVoxelLayer? = null,
)

object IndoorRoomLayoutSerializer : KSerializer<IndoorRoomLayout> {
    override val descriptor: SerialDescriptor = IndoorRoomLayoutSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorRoomLayout) {
        encoder.encodeSerializableValue(
            IndoorRoomLayoutSurrogate.serializer(),
            IndoorRoomLayoutSurrogate(
                id = value.id,
                name = value.name,
                x = value.x,
                y = value.y,
                width = value.width,
                height = value.height,
                kind = value.kind,
                description = value.description,
                furniture = value.furniture,
                floorId = value.floorId,
                flooring = value.flooring,
                furnitureItems = value.furnitureItems,
                doorways = value.doorways,
                windows = value.windows,
                renderMode = value.renderMode,
                layoutRev = value.layoutRev,
                houseStyle = value.houseStyle,
                wallMaterial = value.wallMaterial,
                palette = value.palette,
                lighting = value.lighting,
                voxels = value.voxels,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorRoomLayout {
        val raw = if (decoder is JsonDecoder) {
            val obj = decoder.decodeJsonElement() as? JsonObject ?: return IndoorRoomLayout()
            val canonical = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf(
                    "id" to listOf("room_id"),
                    "width" to listOf("w"),
                    "height" to listOf("h"),
                    "description" to listOf("ambient_text", "subtitle", "atmosphere"),
                    "floorId" to listOf("floor_id"),
                    "furnitureItems" to listOf("furniture_items"),
                    "render_mode" to listOf("renderMode"),
                    "layout_rev" to listOf("layoutRev"),
                    "house_style" to listOf("houseStyle"),
                    "wall_material" to listOf("wallMaterial"),
                ),
            )
            val mutable = LinkedHashMap<String, JsonElement>(canonical)
            val rawFurniture = mutable["furniture"] as? JsonArray
            if (rawFurniture != null) {
                val hasObjectItems = rawFurniture.any { it is JsonObject }
                if (hasObjectItems) {
                    val existingItems = mutable["furnitureItems"] as? JsonArray
                    if (existingItems == null || existingItems.isEmpty()) {
                        mutable["furnitureItems"] = buildJsonArray {
                            rawFurniture.filterIsInstance<JsonObject>().forEach { add(it) }
                        }
                    }
                    mutable["furniture"] = IndoorJsonNormalizer.extractFurnitureLabels(rawFurniture)
                }
            }
            val existingDoorways = mutable["doorways"] as? JsonArray
            val singleDoor = mutable["door"] as? JsonObject
            if ((existingDoorways == null || existingDoorways.isEmpty()) && singleDoor != null && singleDoor.isNotEmpty()) {
                mutable["doorways"] = buildJsonArray { add(singleDoor) }
            }
            mutable.remove("door")
            decoder.json.decodeFromJsonElement(IndoorRoomLayoutSurrogate.serializer(), JsonObject(mutable))
        } else {
            decoder.decodeSerializableValue(IndoorRoomLayoutSurrogate.serializer())
        }
        return IndoorRoomLayout(
            id = raw.id,
            name = raw.name,
            x = raw.x,
            y = raw.y,
            width = raw.width,
            height = raw.height,
            kind = raw.kind,
            description = raw.description,
            furniture = raw.furniture,
            floorId = raw.floorId,
            flooring = raw.flooring,
            furnitureItems = raw.furnitureItems,
            doorways = raw.doorways,
            windows = raw.windows,
            renderMode = raw.renderMode?.takeIf { it.isNotBlank() },
            layoutRev = raw.layoutRev,
            houseStyle = raw.houseStyle?.takeIf { it.isNotBlank() },
            wallMaterial = raw.wallMaterial?.takeIf { it.isNotBlank() },
            palette = raw.palette?.takeIf { it.isNotEmpty() },
            lighting = raw.lighting,
            voxels = raw.voxels,
        )
    }
}

@Serializable(with = IndoorFloorLayoutSerializer::class)
data class IndoorFloorLayout(
    val floorId: String = "F1",
    val label: String = "1层",
    val level: Int = 1,
    val rooms: List<IndoorRoomLayout> = emptyList(),
)

@Serializable
private data class IndoorFloorLayoutSurrogate(
    val floorId: String = "F1",
    val label: String = "1层",
    val level: Int = 1,
    val rooms: List<IndoorRoomLayout> = emptyList(),
)

object IndoorFloorLayoutSerializer : KSerializer<IndoorFloorLayout> {
    override val descriptor: SerialDescriptor = IndoorFloorLayoutSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorFloorLayout) {
        encoder.encodeSerializableValue(
            IndoorFloorLayoutSurrogate.serializer(),
            IndoorFloorLayoutSurrogate(value.floorId, value.label, value.level, value.rooms),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorFloorLayout {
        val raw = if (decoder is JsonDecoder) {
            val obj = decoder.decodeJsonElement() as? JsonObject ?: return IndoorFloorLayout()
            val normalized = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf(
                    "floorId" to listOf("floor_id", "id"),
                    "label" to listOf("name"),
                ),
            )
            decoder.json.decodeFromJsonElement(IndoorFloorLayoutSurrogate.serializer(), normalized)
        } else {
            decoder.decodeSerializableValue(IndoorFloorLayoutSurrogate.serializer())
        }
        return IndoorFloorLayout(raw.floorId, raw.label, raw.level, raw.rooms)
    }
}

@Serializable(with = IndoorSpaceLayoutSerializer::class)
data class IndoorSpaceLayout(
    val id: String = "default_home",
    val name: String = "温馨公寓",
    val backdropImageUrl: String = "",
    val rooms: List<IndoorRoomLayout> = emptyList(),
    val placeId: String = "",
    val subtitle: String = "",
    val exteriorLabel: String = "",
    val backdropMode: String = "vector",
    val viewboxAspectRatio: Float = 640f / 440f,
    val isMobileBase: Boolean = false,
    val mobileBaseKind: String = "",
    val mobileBaseLabel: String = "",
    val floors: List<IndoorFloorLayout> = emptyList(),
    @SerialName("render_mode") val renderMode: String? = null,
    @SerialName("layout_rev") val layoutRev: Int? = null,
    @SerialName("house_style") val houseStyle: String? = null,
    val palette: Map<String, String>? = null,
    val lighting: IndoorLightingSpec? = null,
    val voxels: IndoorVoxelLayer? = null,
) {
    val effectiveFloors: List<IndoorFloorLayout>
        get() = if (floors.isNotEmpty()) {
            floors
        } else if (rooms.isNotEmpty()) {
            listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = rooms))
        } else {
            emptyList()
        }

    val effectiveRenderMode: String
        get() = renderMode?.trim()?.lowercase()?.takeIf { it in setOf("2d", "3d", "voxel") } ?: "3d"

    val effectiveLayoutRev: Int
        get() = (layoutRev ?: 1).coerceAtLeast(1)
}

@Serializable
private data class IndoorSpaceLayoutSurrogate(
    val id: String = "default_home",
    val name: String = "温馨公寓",
    val backdropImageUrl: String = "",
    val rooms: List<IndoorRoomLayout> = emptyList(),
    val placeId: String = "",
    val subtitle: String = "",
    val exteriorLabel: String = "",
    val backdropMode: String = "vector",
    val viewboxAspectRatio: Float = 640f / 440f,
    val isMobileBase: Boolean = false,
    val mobileBaseKind: String = "",
    val mobileBaseLabel: String = "",
    val floors: List<IndoorFloorLayout> = emptyList(),
    @SerialName("render_mode") val renderMode: String? = null,
    @SerialName("layout_rev") val layoutRev: Int? = null,
    @SerialName("house_style") val houseStyle: String? = null,
    val palette: Map<String, String>? = null,
    val lighting: IndoorLightingSpec? = null,
    val voxels: IndoorVoxelLayer? = null,
)

object IndoorSpaceLayoutSerializer : KSerializer<IndoorSpaceLayout> {
    override val descriptor: SerialDescriptor = IndoorSpaceLayoutSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: IndoorSpaceLayout) {
        encoder.encodeSerializableValue(
            IndoorSpaceLayoutSurrogate.serializer(),
            IndoorSpaceLayoutSurrogate(
                id = value.id,
                name = value.name,
                backdropImageUrl = value.backdropImageUrl,
                rooms = value.rooms,
                placeId = value.placeId,
                subtitle = value.subtitle,
                exteriorLabel = value.exteriorLabel,
                backdropMode = value.backdropMode,
                viewboxAspectRatio = value.viewboxAspectRatio,
                isMobileBase = value.isMobileBase,
                mobileBaseKind = value.mobileBaseKind,
                mobileBaseLabel = value.mobileBaseLabel,
                floors = value.floors,
                renderMode = value.renderMode,
                layoutRev = value.layoutRev,
                houseStyle = value.houseStyle,
                palette = value.palette,
                lighting = value.lighting,
                voxels = value.voxels,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): IndoorSpaceLayout {
        val raw = if (decoder is JsonDecoder) {
            val obj = decoder.decodeJsonElement() as? JsonObject ?: return IndoorSpaceLayout()
            val canonical = IndoorJsonNormalizer.canonicalize(
                obj,
                mapOf(
                    "id" to listOf("space_id"),
                    "name" to listOf("title"),
                    "backdropImageUrl" to listOf("backdrop_image_url", "background_image_url"),
                    "placeId" to listOf("place_id"),
                    "exteriorLabel" to listOf("exterior_label"),
                    "backdropMode" to listOf("backdrop_mode"),
                    "viewboxAspectRatio" to listOf("viewbox_aspect_ratio"),
                    "isMobileBase" to listOf("is_mobile_base"),
                    "mobileBaseKind" to listOf("mobile_base_kind"),
                    "mobileBaseLabel" to listOf("mobile_base_label"),
                    "render_mode" to listOf("renderMode"),
                    "layout_rev" to listOf("layoutRev"),
                    "house_style" to listOf("houseStyle"),
                ),
            )
            val mutable = LinkedHashMap<String, JsonElement>(canonical)
            if (!mutable.containsKey("viewboxAspectRatio")) {
                IndoorJsonNormalizer.parseViewBoxAspectRatio(mutable["viewbox"])?.let { ratio ->
                    mutable["viewboxAspectRatio"] = JsonPrimitive(ratio)
                }
            }
            decoder.json.decodeFromJsonElement(IndoorSpaceLayoutSurrogate.serializer(), JsonObject(mutable))
        } else {
            decoder.decodeSerializableValue(IndoorSpaceLayoutSurrogate.serializer())
        }
        return IndoorSpaceLayout(
            id = raw.id,
            name = raw.name,
            backdropImageUrl = raw.backdropImageUrl,
            rooms = raw.rooms,
            placeId = raw.placeId,
            subtitle = raw.subtitle,
            exteriorLabel = raw.exteriorLabel,
            backdropMode = raw.backdropMode,
            viewboxAspectRatio = raw.viewboxAspectRatio,
            isMobileBase = raw.isMobileBase,
            mobileBaseKind = raw.mobileBaseKind,
            mobileBaseLabel = raw.mobileBaseLabel,
            floors = raw.floors,
            renderMode = raw.renderMode?.takeIf { it.isNotBlank() },
            layoutRev = raw.layoutRev,
            houseStyle = raw.houseStyle?.takeIf { it.isNotBlank() },
            palette = raw.palette?.takeIf { it.isNotEmpty() },
            lighting = raw.lighting,
            voxels = raw.voxels,
        )
    }
}

@Serializable
data class RoomCoBuildDeltaEvent(
    @SerialName("space_id") val spaceId: String = "",
    @SerialName("place_id") val placeId: String = "",
    @SerialName("room_id") val roomId: String = "",
    @SerialName("room_name") val roomName: String = "",
    @SerialName("layout_rev") val layoutRev: Int? = null,
    val actor: String = "",
    val gate: String = "",
    val narration: String = "",
    @SerialName("diff_summary") val diffSummary: List<String> = emptyList(),
    @SerialName("highlight_item_ids") val highlightItemIds: List<String> = emptyList(),
    @SerialName("indoor_space") val indoorSpace: IndoorSpaceLayout? = null,
)

@Serializable
data class RoomProposalEvent(
    @SerialName("proposal_id") val proposalId: String = "",
    @SerialName("space_id") val spaceId: String = "",
    @SerialName("room_id") val roomId: String = "",
    @SerialName("base_rev") val baseRev: Int? = null,
    @SerialName("layout_rev") val layoutRev: Int? = null,
    val actor: String = "",
    val narration: String = "",
    val summary: String = "",
    val status: String = "",
    val decision: String = "",
    @SerialName("diff_summary") val diffSummary: List<String> = emptyList(),
)

@Serializable
data class IndoorLayoutUpdatedEvent(
    @SerialName("space_id") val spaceId: String = "",
    @SerialName("layout_rev") val layoutRev: Int? = null,
    val action: String = "",
    @SerialName("restored_from_rev") val restoredFromRev: Int? = null,
    @SerialName("indoor_space") val indoorSpace: IndoorSpaceLayout? = null,
)

@Serializable
data class MapPhotoPinnedEvent(
    @SerialName("pin_id") val pinId: String = "",
    @SerialName("place_id") val placeId: String = "",
    @SerialName("room_id") val roomId: String = "",
    val title: String = "",
    val caption: String = "",
    @SerialName("image_url") val imageUrl: String = "",
    val visibility: String = "",
)

@Serializable
data class MapMemoryAddedEvent(
    @SerialName("memory_id") val memoryId: String = "",
    @SerialName("place_id") val placeId: String = "",
    @SerialName("room_id") val roomId: String = "",
    val title: String = "",
    val content: String = "",
    val visibility: String = "",
)

@Serializable
data class VirtualWorldNode(
    val placeId: String = "",
    val name: String = "",
    val city: String = "",
    val kind: String = "landmark",
    val xPct: Float = 0.5f,
    val yPct: Float = 0.5f,
    val fogState: String = "discovered",
    val discovered: Boolean = true,
    val isHome: Boolean = false,
    val isCurrent: Boolean = false,
    val indoorSpaceId: String = "",
    val summary: String = "",
)

@Serializable
data class VirtualWorldRoute(
    val edgeId: String = "",
    val fromPlaceId: String = "",
    val toPlaceId: String = "",
    val mode: String = "walk",
    val durationMinutes: Int = 0,
    val label: String = "",
)

@Serializable
data class SceneAction(
    val command: String,
    val label: String,
    val mood: String? = null,
) {
    val supported: Boolean
        get() = command in setOf("join", "observe", "leave") ||
            (command == "set_mood" && !mood.isNullOrBlank())
}

data class SceneReply(
    val text: String,
    val historyRecorded: Boolean? = null,
    val memorySynced: Boolean? = null,
    val delivered: Boolean? = null,
    val memoryStatus: String? = null,
    val deliveryStatus: String? = null,
    val deduplicated: Boolean? = null,
)

@Serializable
data class MapSceneState(
    val worldId: String = "",
    val roleId: String = "",
    val worldName: String = "",
    val placeName: String = "",
    val roomName: String = "",
    val characterMood: String = "",
    val weatherLabel: String = "",
    val timeLabel: String = "",
    val narrative: String = "",
    val actions: List<SceneAction> = emptyList(),
    val activeSpaceId: String = "",
    val backdropImageUrl: String = "",
    val indoorSpaces: List<IndoorSpaceLayout> = emptyList(),
    val worldMode: String = "real_earth",
    val city: String = "",
    val weatherTempC: Double? = null,
    val weatherCode: Int? = null,
    val weatherAdverseLevel: Int? = null,
    val companionCoords: GeoPoint? = null,
    val distanceKm: Double? = null,
    val placeId: String = "",
    val roomId: String = "",
    val floorId: String = "",
    val floorLabel: String = "",
    val worldMapImageUrl: String = "",
    val terrainStyle: String = "coastal",
    val virtualNodes: List<VirtualWorldNode> = emptyList(),
    val virtualRoutes: List<VirtualWorldRoute> = emptyList(),
    val unclaimedFootprintCount: Int = 0,
    val storyArc: MapStoryArc? = null,
    val tourFogMilestones: List<TourFogMilestone> = emptyList(),
    val recentPostcards: List<PostcardMemoryItem> = emptyList(),
    val stepFogProgress: TourFogProgressSummary? = null,
    val dualCityResonance: DualCityResonanceBadge? = null,
    val porchLightOn: Boolean = false,
    val presenceStatus: String = "",
    val userCity: String = "",
    val userWeatherTempC: Double? = null,
    val userWeatherCode: Int? = null,
    val userWeatherLabel: String = "",
) {
    val isVirtualWorld: Boolean
        get() {
            val clean = worldMode.trim().lowercase()
            return clean.isNotEmpty() && clean != "real" && clean != "real_earth"
        }

    val isCommuting: Boolean
        get() = presenceStatus.trim().lowercase() in setOf("commuting", "traveling", "in_transit")
}

sealed interface GatewayResult<out T> {
    data class Success<T>(val data: T) : GatewayResult<T>
    data class Error(
        val message: String,
        val httpCode: Int = 0,
        val errorCode: String = "",
        val reacquireLocation: Boolean = false,
        val uncertain: Boolean = false,
        val blockedHost: String? = null,
    ) : GatewayResult<Nothing>
}
