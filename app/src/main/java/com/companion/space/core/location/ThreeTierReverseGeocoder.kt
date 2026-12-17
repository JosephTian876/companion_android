package com.companion.space.core.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.companion.space.BuildConfig
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.network.AboutMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Process-wide Nominatim usage-policy rate limiter:
 * - Enforces >=1100ms spacing between consecutive Nominatim reverse-geocode calls.
 * - Applies exponential backoff on HTTP 429 / 403 (honoring numeric `Retry-After` if larger).
 */
internal class NominatimRateLimiter(
    private val minIntervalMs: Long = ThreeTierReverseGeocoder.NOMINATIM_MIN_INTERVAL_MS,
    private val initialBackoffMs: Long = ThreeTierReverseGeocoder.NOMINATIM_INITIAL_BACKOFF_MS,
    private val maxBackoffMs: Long = ThreeTierReverseGeocoder.NOMINATIM_MAX_BACKOFF_MS,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleepFn: suspend (Long) -> Unit = { ms -> delay(ms) },
) {
    private val gate = Mutex()
    private var hasPreviousRequest: Boolean = false
    private var nextAllowedAtMs: Long = 0L
    private var hasActiveBackoff: Boolean = false
    private var backoffUntilMs: Long = 0L
    private var consecutiveBlockedCount: Int = 0

    suspend fun acquirePermit(): Boolean {
        val targetAtMs = gate.withLock {
            val now = clockMs()
            if (hasActiveBackoff) {
                if (now < backoffUntilMs) return false
                hasActiveBackoff = false
            }
            val reservedAtMs = if (hasPreviousRequest && now < nextAllowedAtMs) nextAllowedAtMs else now
            hasPreviousRequest = true
            nextAllowedAtMs = reservedAtMs + minIntervalMs
            reservedAtMs
        }

        // Sleep strictly OUTSIDE `gate` so concurrent HTTP 429/403 backoff updates never block
        // behind a sleeping coroutine and are observed immediately on wake.
        var now = clockMs()
        while (now < targetAtMs) {
            val waitMs = targetAtMs - now
            sleepFn(waitMs)
            val updated = clockMs()
            if (updated <= now) break
            now = updated
            val blockedByBackoff = gate.withLock { hasActiveBackoff && now < backoffUntilMs }
            if (blockedByBackoff) return false
        }

        return gate.withLock {
            val finalNow = clockMs()
            if (hasActiveBackoff) {
                if (finalNow < backoffUntilMs) return@withLock false
                hasActiveBackoff = false
            }
            val minNext = finalNow + minIntervalMs
            if (minNext > nextAllowedAtMs) {
                nextAllowedAtMs = minNext
            }
            true
        }
    }

    suspend fun recordSuccess() = gate.withLock {
        consecutiveBlockedCount = 0
        hasActiveBackoff = false
    }

    suspend fun recordRateLimitedOrForbidden(retryAfterSeconds: Long? = null): Long = gate.withLock {
        consecutiveBlockedCount = (consecutiveBlockedCount + 1).coerceAtMost(8)
        val shift = (consecutiveBlockedCount - 1).coerceIn(0, 6)
        val exponentialMs = (initialBackoffMs shl shift).coerceAtMost(maxBackoffMs)
        val headerMs = retryAfterSeconds
            ?.takeIf { it > 0L }
            ?.let { secs -> if (secs > Long.MAX_VALUE / 1000L) maxBackoffMs else (secs * 1000L).coerceAtMost(maxBackoffMs) }
            ?: 0L
        val appliedMs = maxOf(exponentialMs, headerMs)
        val now = clockMs()
        hasActiveBackoff = true
        backoffUntilMs = now + appliedMs
        if (!hasPreviousRequest || backoffUntilMs > nextAllowedAtMs) {
            hasPreviousRequest = true
            nextAllowedAtMs = backoffUntilMs
        }
        appliedMs
    }

    suspend fun resetForTest() = gate.withLock {
        hasPreviousRequest = false
        nextAllowedAtMs = 0L
        hasActiveBackoff = false
        backoffUntilMs = 0L
        consecutiveBlockedCount = 0
    }
}

data class ReverseGeocodeResult(
    val displayLabel: String,
    val city: String = "",
    val district: String = "",
    val street: String = "",
    val poi: String = "",
    val tier: Int = 0, // 1=gateway, 2=android geocoder, 3=nominatim, 0=saved-place/fallback
)

/**
 * 3-Tier Reverse Geocoder designed for China & global Android phones (including GMS-less ROMs
 * where `android.location.Geocoder` often returns empty):
 *
 * - **Tier 1 (Injected / `POST /location` Amap response)**:
 *   Production reads resolved Chinese addresses directly from `POST /location` (`amap`) and
 *   NEVER probes the non-existent `/map/api/geo/reverse` route (zero 404s!).
 * - **Tier 2 (Native Android `Geocoder(context, Locale.CHINA)` on `Dispatchers.IO`)**:
 *   Uses API 33+ async `GeocodeListener` or legacy fallback cleanly off the main thread.
 * - **Tier 3 (Direct cached Nominatim `accept-language=zh-CN`)**:
 *   Cached by `~100m` grid cell (`0.001°` lat/lng bucket) so repeat fixes incur zero extra requests.
 *
 * Never emits developer jargon (`等待地理解析`): when offline/unresolved, matches nearby saved
 * places (`在<place>附近`) or formats a clean coordinate label (`已共享当前位置 · 31.23°N, 121.47°E`).
 */
@Singleton
class ThreeTierReverseGeocoder(
    private val tier1GatewayLookup: suspend (lat: Double, lng: Double, gatewayBaseUrl: String, bearerToken: String?) -> ReverseGeocodeResult?,
    private val tier2AndroidLookup: suspend (lat: Double, lng: Double) -> ReverseGeocodeResult?,
    private val tier3NominatimLookup: suspend (lat: Double, lng: Double) -> ReverseGeocodeResult?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val gridCache = object : LinkedHashMap<String, ReverseGeocodeResult>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ReverseGeocodeResult>?) = size > 128
    }
    private val lookup = Mutex()

    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        json: Json,
    ) : this(
        // Dead `/map/api/geo/reverse` route never existed on upstream or map_companion;
        // production relies on `POST /location` amap + Tier 2 Android Geocoder + Tier 3 Nominatim.
        tier1GatewayLookup = { _, _, _, _ -> null },
        tier2AndroidLookup = { lat, lng ->
            fetchAndroidGeocoder(context, lat, lng)
        },
        tier3NominatimLookup = { lat, lng ->
            fetchNominatimReverseGeocode(okHttpClient, json, lat, lng, GLOBAL_NOMINATIM_RATE_LIMITER)
        },
        ioDispatcher = Dispatchers.IO,
    )

    suspend fun resolve(
        latitude: Double,
        longitude: Double,
        gatewayBaseUrl: String = "",
        bearerToken: String? = null,
        savedPlaces: List<SavedPlace> = emptyList(),
        allowExternal: Boolean = false,
        pairingId: String = "",
    ): ReverseGeocodeResult = withContext(ioDispatcher) {
        val key = "$pairingId|$gatewayBaseUrl|$allowExternal|" + gridCellKey(latitude, longitude)
        lookup.withLock {
            synchronized(gridCache) { gridCache[key] }?.let { return@withLock it }
            suspend fun query(block: suspend () -> ReverseGeocodeResult?): ReverseGeocodeResult? =
                try {
                    block()?.takeUnless { isUnresolvedPlaceholder(it.displayLabel) }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            val gateway = if (gatewayBaseUrl.isNotBlank()) {
                query { tier1GatewayLookup(latitude, longitude, gatewayBaseUrl.trimEnd('/'), bearerToken) }
            } else null
            val result = gateway ?: if (allowExternal) {
                query { tier2AndroidLookup(latitude, longitude) } ?: query { tier3NominatimLookup(latitude, longitude) }
            } else null
            if (result != null) {
                synchronized(gridCache) { gridCache[key] = result }
                return@withLock result
            }
            val place = findNearestSavedPlace(latitude, longitude, savedPlaces)
            if (place != null) ReverseGeocodeResult(displayLabel = "在" + place.name + "附近", poi = place.name)
            else ReverseGeocodeResult(displayLabel = LocationSnapshot.formatHumanCoordinateLabel(latitude, longitude))
        }
    }

    fun clearCache() {
        synchronized(gridCache) { gridCache.clear() }
    }

    companion object {
        const val UNRESOLVED_FALLBACK_SUBTITLE = "离线或暂未解析地名，联网后自动补全"
        internal const val NOMINATIM_BASE_URL = "https://nominatim.openstreetmap.org"
        internal const val NOMINATIM_MIN_INTERVAL_MS = 1_100L
        internal const val NOMINATIM_INITIAL_BACKOFF_MS = 5_000L
        internal const val NOMINATIM_MAX_BACKOFF_MS = 300_000L
        internal val GLOBAL_NOMINATIM_RATE_LIMITER = NominatimRateLimiter()

        internal fun buildNominatimUserAgent(): String =
            "CompanionSpace-Android/${BuildConfig.VERSION_NAME} (${AboutMetadata.GITHUB_REPO_URL})"

        internal fun parseRetryAfterSeconds(headerValue: String?): Long? =
            headerValue?.trim()?.toLongOrNull()?.takeIf { it > 0L }

        /**
         * ~100m grid bucket key (`0.001°` ~= 111m latitude).
         */
        fun gridCellKey(latitude: Double, longitude: Double): String {
            val latBucket = (latitude * 1000.0).roundToLong()
            val lngBucket = (longitude * 1000.0).roundToLong()
            return "$latBucket:$lngBucket"
        }

        fun isUnresolvedPlaceholder(label: String?): Boolean {
            val clean = label?.trim().orEmpty()
            if (clean.isEmpty()) return true
            if (clean.contains("等待地理解析")) return true
            if (clean == "尚未共享位置" || clean == "未开启位置共享") return true
            if (clean == "已共享当前位置" || clean.startsWith("已共享当前位置 ·")) return true
            return false
        }

        /**
         * Sanitizes any legacy or blank location label for UI rendering so raw developer jargon
         * (`等待地理解析`) can NEVER appear on screen.
         */
        fun sanitizeDisplayLabel(
            rawLabel: String?,
            latitude: Double,
            longitude: Double,
            savedPlaces: List<SavedPlace> = emptyList(),
        ): String {
            val clean = rawLabel?.trim().orEmpty()
            if (clean.isNotEmpty() && !isUnresolvedPlaceholder(clean)) {
                return clean
            }
            findNearestSavedPlace(latitude, longitude, savedPlaces)?.let { place ->
                return "在${place.name}附近"
            }
            return if (latitude != 0.0 || longitude != 0.0) {
                LocationSnapshot.formatHumanCoordinateLabel(latitude, longitude)
            } else {
                "正在获取当前位置…"
            }
        }

        fun findNearestSavedPlace(
            latitude: Double,
            longitude: Double,
            savedPlaces: List<SavedPlace>,
        ): SavedPlace? {
            if (savedPlaces.isEmpty()) return null
            return savedPlaces
                .map { place -> place to haversineMeters(latitude, longitude, place.latitude, place.longitude) }
                .filter { (place, distM) -> distM <= (place.radiusMeters.coerceAtLeast(100f) * 1.8) }
                .minByOrNull { (_, distM) -> distM }
                ?.first
        }

        internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2.0) * sin(dLon / 2.0)
            return 2.0 * r * atan2(sqrt(a), sqrt(1.0 - a))
        }

        internal fun parseReverseGeocodeJson(json: Json, body: String, tier: Int): ReverseGeocodeResult? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val payload = (root["data"] as? JsonObject) ?: root
            val nestedAddr = (payload["address"] as? JsonObject)

            fun pick(vararg keys: String): String {
                for (k in keys) {
                    val direct = (payload[k] as? JsonPrimitive)?.content?.trim().orEmpty()
                    if (direct.isNotBlank() && direct != "null") return direct
                    val fromAddr = (nestedAddr?.get(k) as? JsonPrimitive)?.content?.trim().orEmpty()
                    if (fromAddr.isNotBlank() && fromAddr != "null") return fromAddr
                }
                return ""
            }

            val city = pick("city", "town", "municipality", "state", "province")
            val district = pick("district", "suburb", "county", "city_district", "borough")
            val street = pick("street", "road", "neighbourhood", "residential")
            val poi = pick("poi", "name", "amenity", "building")
            val description = pick("description", "area_label", "street_label", "formatted_address", "display_name")

            val composed = buildChineseAddressLabel(
                city = city,
                district = district,
                street = street,
                poi = poi,
                fallbackDescription = description,
            )
            if (composed.isBlank()) return null
            return ReverseGeocodeResult(
                displayLabel = composed,
                city = city,
                district = district,
                street = street,
                poi = poi,
                tier = tier,
            )
        }

        internal fun buildChineseAddressLabel(
            city: String,
            district: String,
            street: String,
            poi: String,
            fallbackDescription: String = "",
        ): String {
            val parts = mutableListOf<String>()
            val c = city.trim()
            val d = district.trim()
            val s = street.trim()
            val p = poi.trim()

            if (c.isNotBlank()) parts += c
            if (d.isNotBlank() && d != c) parts += d
            if (s.isNotBlank() && s != d && s != c) parts += s
            if (p.isNotBlank() && p != s && p != d && p != c && parts.size < 3) parts += p

            if (parts.isNotEmpty()) {
                return if (parts.size >= 2) {
                    "${parts[0]} · ${parts.drop(1).joinToString("")}"
                } else {
                    parts[0]
                }
            }
            val cleanDesc = fallbackDescription.trim()
            if (cleanDesc.isNotBlank() && !isUnresolvedPlaceholder(cleanDesc)) {
                // Trim verbose Nominatim comma chains to first 3 human segments
                val segs = cleanDesc.split(',').map { it.trim() }.filter { it.isNotBlank() }
                return if (segs.size > 3) segs.take(3).joinToString(" · ") else cleanDesc
            }
            return ""
        }

        private suspend fun fetchAndroidGeocoder(
            context: Context,
            lat: Double,
            lng: Double,
        ): ReverseGeocodeResult? {
            if (!Geocoder.isPresent()) return null
            val geocoder = Geocoder(context, Locale.CHINA)
            val addresses: List<Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(3_500L) {
                    suspendCancellableCoroutine { cont ->
                        runCatching {
                            geocoder.getFromLocation(lat, lng, 1) { list ->
                                if (cont.isActive) cont.resume(list)
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume(emptyList())
                        }
                    }
                }.orEmpty()
            } else {
                @Suppress("DEPRECATION")
                runCatching { geocoder.getFromLocation(lat, lng, 1).orEmpty() }.getOrDefault(emptyList())
            }

            val addr = addresses.firstOrNull() ?: return null
            val city = addr.locality?.trim().orEmpty().ifBlank { addr.adminArea?.trim().orEmpty() }
            val district = addr.subLocality?.trim().orEmpty()
            val street = addr.thoroughfare?.trim().orEmpty()
            val poi = addr.featureName?.trim().orEmpty()
                .takeUnless { it.all { ch -> ch.isDigit() || ch == '-' || ch == '.' } }
                .orEmpty()
            val composed = buildChineseAddressLabel(
                city = city,
                district = district,
                street = street,
                poi = poi,
                fallbackDescription = addr.getAddressLine(0).orEmpty(),
            )
            if (composed.isBlank()) return null
            return ReverseGeocodeResult(
                displayLabel = composed,
                city = city,
                district = district,
                street = street,
                poi = poi,
                tier = 2,
            )
        }

        internal suspend fun fetchNominatimReverseGeocode(
            okHttpClient: OkHttpClient,
            json: Json,
            lat: Double,
            lng: Double,
            rateLimiter: NominatimRateLimiter = GLOBAL_NOMINATIM_RATE_LIMITER,
            baseUrl: String = NOMINATIM_BASE_URL,
        ): ReverseGeocodeResult? {
            if (!rateLimiter.acquirePermit()) return null
            val url = String.format(
                Locale.US,
                "%s/reverse?format=jsonv2&lat=%.6f&lon=%.6f&accept-language=zh-CN",
                baseUrl.trimEnd('/'),
                lat,
                lng,
            )
            val quickClient = okHttpClient.newBuilder()
                .connectTimeout(4L, TimeUnit.SECONDS)
                .readTimeout(4L, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", buildNominatimUserAgent())
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .get()
                .build()
            val outcome = executeNominatimRequest(quickClient, req) ?: return null
            if (outcome.code == 429 || outcome.code == 403) {
                rateLimiter.recordRateLimitedOrForbidden(parseRetryAfterSeconds(outcome.retryAfter))
                return null
            }
            if (!outcome.isSuccessful || outcome.body.isBlank()) return null
            rateLimiter.recordSuccess()
            return parseReverseGeocodeJson(json, outcome.body, tier = 3)
        }

        private data class NominatimHttpOutcome(
            val code: Int,
            val isSuccessful: Boolean,
            val retryAfter: String?,
            val body: String,
        )

        private suspend fun executeNominatimRequest(
            client: OkHttpClient,
            request: Request,
        ): NominatimHttpOutcome? = suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = runCatching {
                        response.use { resp ->
                            NominatimHttpOutcome(
                                code = resp.code,
                                isSuccessful = resp.isSuccessful,
                                retryAfter = resp.header("Retry-After"),
                                body = if (resp.isSuccessful) resp.body?.string().orEmpty() else "",
                            )
                        }
                    }.getOrNull()
                    if (continuation.isActive) continuation.resume(outcome)
                }
            })
        }
    }
}
