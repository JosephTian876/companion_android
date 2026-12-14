package com.companion.space.core.location

import android.os.Build
import android.os.Bundle
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.SavedPlace
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

internal fun SavedPlace.forStorage(previous: SavedPlace?): SavedPlace {
    if (previous != null && previous.coordSystem == coordSystem &&
        previous.latitude == latitude && previous.longitude == longitude
    ) return this
    require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    require(coordSystem.lowercase() in setOf("wgs84", "wgs-84", "gcj02", "gcj-02", "mars", "bd09", "bd-09", "bd09ll"))
    val (lat, lon) = CoordinateSystemDetector.toCanonicalWgs84(
        latitude, longitude, coordSystem,
    )
    return copy(latitude = lat, longitude = lon, coordSystem = "wgs84")
}

/**
 * Pure JVM-testable subset of Android [android.location.Location.getExtras] relevant to
 * WGS-84 vs GCJ-02 datum disambiguation on Android fused location providers.
 */
data class LocationExtrasHint(
    val rawCoordType: String? = null,
    val networkLocationType: String? = null,
    val satellitesInFix: Int? = null,
    val vendorSdkMarker: String? = null,
) {
    companion object {
        private val COORD_KEYS = listOf(
            "coord_type",
            "coordType",
            "coordinate_system",
            "coord_system",
            "datum",
            "location_datum",
        )
        private val NET_TYPE_KEYS = listOf(
            "networkLocationType",
            "network_location_type",
            "locationType",
            "source",
            "provider_source",
            "nlp_source",
            "vendor_source",
        )
        private val SATELLITE_KEYS = listOf(
            "satellites",
            "satellites_used",
            "used_satellites",
            "satellitesInFix",
        )
        private val AMAP_FLAG_KEYS = listOf("amap", "gaode", "autonavi", "is_amap", "amap_loc")
        private val TENCENT_FLAG_KEYS = listOf("tencent", "tx_loc", "is_tencent")
        private val BAIDU_FLAG_KEYS = listOf("baidu", "bd09", "bd09ll", "bd_loc", "bd_location", "bdlocation", "is_baidu")

        fun fromBundle(extras: Bundle?): LocationExtrasHint? {
            if (extras == null || extras.isEmpty) return null
            val rawCoord = COORD_KEYS.firstNotNullOfOrNull { key ->
                runCatching { extras.getString(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            }
            val netType = NET_TYPE_KEYS.firstNotNullOfOrNull { key ->
                runCatching { extras.getString(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            }
            val satCount = readNonNegativeIntExtra(extras, SATELLITE_KEYS)
            val vendorMarker = detectVendorSdkMarker(extras, netType)

            if (rawCoord == null && netType == null && satCount == null && vendorMarker == null) return null
            return LocationExtrasHint(
                rawCoordType = rawCoord,
                networkLocationType = netType,
                satellitesInFix = satCount,
                vendorSdkMarker = vendorMarker,
            )
        }

        private fun readNonNegativeIntExtra(extras: Bundle, keys: List<String>): Int? {
            for (key in keys) {
                if (!extras.containsKey(key)) continue
                val intVal = runCatching { extras.getInt(key, -1) }.getOrDefault(-1)
                if (intVal >= 0) return intVal
                val longVal = runCatching { extras.getLong(key, -1L) }.getOrDefault(-1L)
                if (longVal in 0L..Int.MAX_VALUE.toLong()) return longVal.toInt()
                val strVal = runCatching { extras.getString(key) }.getOrNull()?.trim()?.toIntOrNull()
                if (strVal != null && strVal >= 0) return strVal
            }
            return null
        }

        private fun detectVendorSdkMarker(extras: Bundle, netType: String?): String? {
            if (BAIDU_FLAG_KEYS.any { isTruthyExtra(extras, it) }) return "baidu"
            if (AMAP_FLAG_KEYS.any { isTruthyExtra(extras, it) }) return "amap"
            if (TENCENT_FLAG_KEYS.any { isTruthyExtra(extras, it) }) return "tencent"

            val candidateStrings = buildList {
                if (!netType.isNullOrBlank()) add(netType)
                for (key in NET_TYPE_KEYS) {
                    if (!extras.containsKey(key)) continue
                    runCatching { extras.getString(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                }
            }
            for (raw in candidateStrings) {
                classifyVendorSdkString(raw)?.let { return it }
            }
            return null
        }

        internal fun classifyVendorSdkString(raw: String?): String? {
            val norm = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (norm.isEmpty()) return null
            return when {
                norm.contains("baidu") || norm.contains("bd09") || norm.contains("bdlocation") -> "baidu"
                norm.contains("amap") || norm.contains("gaode") || norm.contains("autonavi") -> "amap"
                norm.contains("tencent") || norm.contains("sogou") -> "tencent"
                else -> null
            }
        }

        private fun isTruthyExtra(extras: Bundle, key: String): Boolean {
            if (!extras.containsKey(key)) return false
            if (runCatching { extras.getBoolean(key, false) }.getOrDefault(false)) return true
            if (runCatching { extras.getInt(key, 0) }.getOrDefault(0) != 0) return true
            if (runCatching { extras.getLong(key, 0L) }.getOrDefault(0L) != 0L) return true
            val str = runCatching { extras.getString(key) }.getOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return str.isNotEmpty() && str != "0" && str != "false" && str != "no" && str != "null"
        }
    }
}

/**
 * Reference hardware GNSS (`gps`) fix captured recently so `fused` fixes can be cross-checked
 * empirically against true WGS-84 instead of blindly assuming GCJ-02.
 */
data class ReferenceGpsFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val timestampMs: Long,
)

/**
 * High-precision coordinate utilities, provider-aware WGS-84 vs GCJ-02 detector,
 * and Haversine distance calculations.
 *
 * PRECISION INVARIANT:
 * Coordinates ALWAYS maintain full 6-decimal precision (1e-6 deg ~= 0.11m).
 * Never truncate to 3 decimals.
 */
object CoordinateSystemDetector {

    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val KRASOVSKY_A = 6_378_245.0
    private const val KRASOVSKY_EE = 0.00669342162296594323
    private const val BD09_X_PI = PI * 3000.0 / 180.0
    private const val GCJ02_INVERSE_ITERATIONS = 5

    const val GPS_CROSS_CHECK_MAX_AGE_MS = 30_000L
    const val GPS_WGS84_MATCH_MAX_DELTA_M = 150.0
    const val GCJ02_OFFSET_MIN_M = 300.0
    const val GCJ02_OFFSET_MAX_M = 750.0
    const val GCJ02_ANALYTICAL_MATCH_MAX_M = 140.0

    private val CHINA_VENDOR_BRANDS = setOf(
        "vivo", "iqoo", "xiaomi", "redmi", "poco",
        "oppo", "oneplus", "realme", "huawei", "honor", "meizu",
    )

    private val NETWORK_FALLBACK_TYPES = setOf(
        "cell", "wifi", "wf", "cl", "nlp", "network",
    )

    fun roundSixDecimals(value: Double): Double =
        round(value * 1_000_000.0) / 1_000_000.0

    fun formatSixDecimals(value: Double): String =
        String.format(Locale.US, "%.6f", roundSixDecimals(value))

    // Mainland China + Hainan boundary polygons (lat, lng) with HK/Macau exclusions,
    // mirroring map_companion/core/coord_transform.py so Hong Kong, Macau,
    // Taiwan, Seoul, Kyushu/Osaka, and Northern Vietnam are never falsely shifted.
    private val CHINA_MAINLAND_POLYGON: Array<DoubleArray> = arrayOf(
        doubleArrayOf(53.55, 121.50), doubleArrayOf(53.20, 125.00), doubleArrayOf(50.25, 127.50), doubleArrayOf(49.40, 129.60),
        doubleArrayOf(48.40, 134.80), doubleArrayOf(45.00, 133.50), doubleArrayOf(42.45, 130.65), doubleArrayOf(41.40, 128.20),
        doubleArrayOf(40.00, 124.40), doubleArrayOf(39.65, 123.50), doubleArrayOf(38.70, 121.20), doubleArrayOf(39.90, 121.60),
        doubleArrayOf(40.80, 121.10), doubleArrayOf(39.90, 119.60), doubleArrayOf(38.90, 117.80), doubleArrayOf(37.50, 118.90),
        doubleArrayOf(37.45, 122.70), doubleArrayOf(36.85, 122.55), doubleArrayOf(35.95, 120.50), doubleArrayOf(34.60, 119.50),
        doubleArrayOf(32.00, 121.95), doubleArrayOf(31.30, 122.05), doubleArrayOf(30.70, 122.40), doubleArrayOf(28.00, 121.60),
        doubleArrayOf(26.50, 120.20), doubleArrayOf(25.30, 119.80), doubleArrayOf(24.35, 118.40), doubleArrayOf(23.40, 117.30),
        doubleArrayOf(22.65, 115.20), doubleArrayOf(22.46, 114.60), doubleArrayOf(22.14, 114.46),
        doubleArrayOf(22.14, 113.82), doubleArrayOf(22.10, 113.60), doubleArrayOf(22.09, 113.50),
        doubleArrayOf(21.60, 112.60), doubleArrayOf(21.10, 110.60),
        doubleArrayOf(20.20, 109.90),
        doubleArrayOf(21.45, 109.20), doubleArrayOf(21.55, 108.05), doubleArrayOf(22.05, 106.70), doubleArrayOf(22.90, 105.00),
        doubleArrayOf(22.40, 103.50), doubleArrayOf(21.15, 101.40), doubleArrayOf(21.70, 99.60), doubleArrayOf(24.00, 97.80),
        doubleArrayOf(27.80, 98.20), doubleArrayOf(28.30, 96.60), doubleArrayOf(27.80, 92.20), doubleArrayOf(27.30, 88.80),
        doubleArrayOf(28.00, 85.80), doubleArrayOf(30.20, 81.20), doubleArrayOf(32.50, 78.80), doubleArrayOf(35.50, 76.20),
        doubleArrayOf(37.10, 74.90), doubleArrayOf(39.50, 73.60), doubleArrayOf(41.30, 78.20), doubleArrayOf(45.20, 80.10),
        doubleArrayOf(47.20, 82.80), doubleArrayOf(49.15, 87.30), doubleArrayOf(46.50, 90.80), doubleArrayOf(44.30, 95.30),
        doubleArrayOf(42.50, 101.00), doubleArrayOf(41.60, 106.00), doubleArrayOf(43.50, 111.80), doubleArrayOf(44.80, 116.00),
        doubleArrayOf(47.50, 119.50), doubleArrayOf(49.80, 116.80), doubleArrayOf(50.10, 119.30),
    )

    private val HAINAN_POLYGON: Array<DoubleArray> = arrayOf(
        doubleArrayOf(20.15, 110.05), doubleArrayOf(20.05, 111.05), doubleArrayOf(19.00, 110.75), doubleArrayOf(18.10, 109.60),
        doubleArrayOf(18.40, 108.65), doubleArrayOf(19.45, 108.60), doubleArrayOf(19.95, 109.30),
    )

    // Precise Hong Kong SAR polygon tracing Deep Bay (Shenzhen Bay) -> Shenzhen River -> Mirs Bay
    // so Shenzhen Shekou (22.485, 113.918), Chiwan (22.475, 113.895), Shenzhen Bay (22.498, 113.945),
    // Futian/Luohu, and Dapeng peninsula stay inside Mainland China GCJ-02 while all of Hong Kong
    // (Island, Kowloon, New Territories, Lantau/Airport) remains cleanly excluded!
    private val HK_EXCLUSION: Array<DoubleArray> = arrayOf(
        doubleArrayOf(22.445, 113.860),
        doubleArrayOf(22.468, 113.925),
        doubleArrayOf(22.488, 113.968),
        doubleArrayOf(22.502, 114.008),
        doubleArrayOf(22.515, 114.068),
        doubleArrayOf(22.528, 114.115),
        doubleArrayOf(22.548, 114.155),
        doubleArrayOf(22.550, 114.225),
        doubleArrayOf(22.536, 114.252),
        doubleArrayOf(22.488, 114.345),
        doubleArrayOf(22.460, 114.448),
        doubleArrayOf(22.150, 114.448),
        doubleArrayOf(22.150, 113.830),
        doubleArrayOf(22.385, 113.830),
    )

    // Precise Macau SAR polygon (Peninsula + Taipa + Coloane) tracing Barrier Gate & Shizimen Waterway
    // so Zhuhai Gongbei (22.219, 113.550) and Hengqin Island (22.145, 113.530) stay inside Mainland GCJ-02!
    private val MACAU_EXCLUSION: Array<DoubleArray> = arrayOf(
        doubleArrayOf(22.216, 113.542),
        doubleArrayOf(22.216, 113.568),
        doubleArrayOf(22.186, 113.588),
        doubleArrayOf(22.158, 113.600),
        doubleArrayOf(22.110, 113.598),
        doubleArrayOf(22.108, 113.550),
        doubleArrayOf(22.148, 113.548),
        doubleArrayOf(22.182, 113.542),
        doubleArrayOf(22.198, 113.535),
    )

    private fun pointInPolygon(lat: Double, lng: Double, polygon: Array<DoubleArray>): Boolean {
        var inside = false
        val n = polygon.size
        var j = n - 1
        for (i in 0 until n) {
            val yi = polygon[i][0]
            val xi = polygon[i][1]
            val yj = polygon[j][0]
            val xj = polygon[j][1]
            val crossesLat = (yi > lat) != (yj > lat)
            if (crossesLat) {
                val denom = if (yj != yi) (yj - yi) else 1e-12
                if (lng < (xj - xi) * (lat - yi) / denom + xi) {
                    inside = !inside
                }
            }
            j = i
        }
        return inside
    }

    /**
     * Precise Mainland China + Hainan polygon check for GCJ-02 applicability.
     * Accurately excludes Hong Kong, Macau, Taiwan, Korea (Seoul), Japan (Kyushu/Osaka),
     * and Southeast Asia so cross-border coordinates are never falsely shifted by ~500m.
     */
    fun isInChinaMainland(latitude: Double, longitude: Double): Boolean {
        if (latitude !in 18.0..53.6 || longitude !in 73.5..135.1) {
            return false
        }
        if (pointInPolygon(latitude, longitude, HK_EXCLUSION) ||
            pointInPolygon(latitude, longitude, MACAU_EXCLUSION)
        ) {
            return false
        }
        return pointInPolygon(latitude, longitude, CHINA_MAINLAND_POLYGON) ||
            pointInPolygon(latitude, longitude, HAINAN_POLYGON)
    }

    fun isChinaVendorNlpDevice(manufacturer: String = safeManufacturer()): Boolean {
        val normalized = manufacturer.trim().lowercase(Locale.ROOT)
        return CHINA_VENDOR_BRANDS.any { normalized.contains(it) }
    }

    /**
     * Standard WGS-84 -> GCJ-02 forward transform used as analytical reference and forward step
     * for iterative GCJ-02 -> WGS-84 inversion.
     */
    fun approximateWgs84ToGcj02(wgsLat: Double, wgsLon: Double): Pair<Double, Double> {
        if (!isInChinaMainland(wgsLat, wgsLon)) return roundSixDecimals(wgsLat) to roundSixDecimals(wgsLon)
        val (mgLat, mgLon) = wgs84ToGcj02Exact(wgsLat, wgsLon)
        return roundSixDecimals(mgLat) to roundSixDecimals(mgLon)
    }

    /**
     * High-precision iterative GCJ-02 -> WGS-84 inverse transform (converges to < 1e-10 deg).
     */
    fun gcj02ToWgs84(gcjLat: Double, gcjLon: Double): Pair<Double, Double> {
        if (!isInChinaMainland(gcjLat, gcjLon)) {
            return roundSixDecimals(gcjLat) to roundSixDecimals(gcjLon)
        }
        var wgsLat = gcjLat
        var wgsLon = gcjLon
        repeat(GCJ02_INVERSE_ITERATIONS) {
            val (fwdLat, fwdLon) = wgs84ToGcj02Exact(wgsLat, wgsLon)
            wgsLat -= (fwdLat - gcjLat)
            wgsLon -= (fwdLon - gcjLon)
        }
        return roundSixDecimals(wgsLat) to roundSixDecimals(wgsLon)
    }

    /**
     * Standard BD-09 -> GCJ-02 inverse transform.
     */
    fun bd09ToGcj02(bdLat: Double, bdLon: Double): Pair<Double, Double> {
        val x = bdLon - 0.0065
        val y = bdLat - 0.006
        val z = sqrt(x * x + y * y) - 0.00002 * sin(y * BD09_X_PI)
        val theta = atan2(y, x) - 0.000003 * cos(x * BD09_X_PI)
        val gcjLon = z * cos(theta)
        val gcjLat = z * sin(theta)
        return roundSixDecimals(gcjLat) to roundSixDecimals(gcjLon)
    }

    /**
     * BD-09 -> WGS-84 conversion (BD-09 -> GCJ-02 -> iterative WGS-84).
     */
    fun bd09ToWgs84(bdLat: Double, bdLon: Double): Pair<Double, Double> {
        val (gcjLat, gcjLon) = bd09ToGcj02(bdLat, bdLon)
        return gcj02ToWgs84(gcjLat, gcjLon)
    }

    /**
     * Normalizes coordinates from any supported wire datum (`"wgs84"`, `"gcj02"`, `"bd09"`)
     * into the canonical internal WGS-84 datum at full 6-decimal precision.
     */
    fun toCanonicalWgs84(
        latitude: Double,
        longitude: Double,
        coordSystem: String?,
    ): Pair<Double, Double> {
        return when (coordSystem?.trim()?.lowercase(Locale.ROOT).orEmpty()) {
            "gcj02", "gcj-02", "mars" -> gcj02ToWgs84(latitude, longitude)
            "bd09", "bd-09", "bd09ll" -> bd09ToWgs84(latitude, longitude)
            else -> roundSixDecimals(latitude) to roundSixDecimals(longitude)
        }
    }

    private fun wgs84ToGcj02Exact(wgsLat: Double, wgsLon: Double): Pair<Double, Double> {
        val dLat = transformLat(wgsLon - 105.0, wgsLat - 35.0)
        val dLon = transformLon(wgsLon - 105.0, wgsLat - 35.0)
        val radLat = wgsLat / 180.0 * PI
        val magic = sin(radLat).let { 1.0 - KRASOVSKY_EE * it * it }
        val sqrtMagic = sqrt(magic)
        val mgLat = wgsLat + (dLat * 180.0) / ((KRASOVSKY_A * (1.0 - KRASOVSKY_EE)) / (magic * sqrtMagic) * PI)
        val mgLon = wgsLon + (dLon * 180.0) / (KRASOVSKY_A / sqrtMagic * cos(radLat) * PI)
        return mgLat to mgLon
    }

    /**
     * Returns explicit datum from Chinese map SDK or datum extras (`"bd09"`, `"gcj02"`, or `"wgs84"`),
     * or `null` when extras do not declare an explicit coordinate system / vendor SDK.
     */
    fun detectExplicitExtrasCoordSystem(extrasHint: LocationExtrasHint?): String? {
        if (extrasHint == null) return null
        extrasHint.rawCoordType?.trim()?.lowercase(Locale.ROOT)?.let { raw ->
            if (raw.contains("bd09") || raw.contains("baidu")) return "bd09"
            if (raw.contains("gcj") || raw.contains("mars") || raw.contains("amap") ||
                raw.contains("gaode") || raw.contains("autonavi") || raw.contains("tencent")
            ) {
                return "gcj02"
            }
            if (raw.contains("wgs") || raw == "gps" || raw == "gnss") return "wgs84"
        }
        val sdkMarker = extrasHint.vendorSdkMarker?.trim()?.lowercase(Locale.ROOT)
            ?: LocationExtrasHint.classifyVendorSdkString(extrasHint.networkLocationType)
        return when (sdkMarker) {
            "baidu" -> "bd09"
            "amap", "gaode", "autonavi", "tencent" -> "gcj02"
            else -> null
        }
    }

    /**
     * True when extras explicitly carry a Chinese map SDK marker or non-WGS84 datum tag.
     */
    fun hasChineseMapSdkHint(extrasHint: LocationExtrasHint?): Boolean {
        val explicit = detectExplicitExtrasCoordSystem(extrasHint)
        if (explicit == "gcj02" || explicit == "bd09") return true
        val netType = extrasHint?.networkLocationType?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return netType in NETWORK_FALLBACK_TYPES
    }

    /**
     * True when a `gps`/`gnss` fix explicitly indicates zero satellites used in fix:
     * either `Location.extras["satellites"] == 0` on the fix itself, or (when extras omit a
     * satellite count) a fresh live `GnssStatus` snapshot actively reporting `satellitesUsed == 0`.
     *
     * Indoor Mainland China OEM stacks can emit network-assisted GCJ-02 fixes through
     * `GPS_PROVIDER` with `satellites = 0`; when both extras and live GNSS status are unknown
     * (`null`), returns `false` so standard hardware GPS continues classifying as WGS-84.
     */
    fun isZeroSatelliteAssistedGpsFix(
        extrasHint: LocationExtrasHint? = null,
        satellitesUsed: Int? = null,
    ): Boolean {
        val extraSats = extrasHint?.satellitesInFix
        if (extraSats != null) {
            return extraSats == 0
        }
        return satellitesUsed == 0
    }

    /**
     * Determines wire `coord_system` ("wgs84", "gcj02", or "bd09"):
     * - Explicit [CoordSystemMode.WGS84] / [CoordSystemMode.GCJ02] overrides always take priority.
     * - Under [CoordSystemMode.AUTO]:
     *   - Explicit AMap (`amap`) returns `"gcj02"`.
     *   - Outside Mainland China -> ALWAYS `"wgs84"`.
     *   - Inside Mainland China:
     *     1. Explicit datum or Chinese map SDK markers in [extrasHint] (`amap`/`gaode`/`tencent`
     *        -> `"gcj02"`, `baidu`/`bd09` -> `"bd09"`, `wgs84` -> `"wgs84"`) take priority even on
     *        OEM-assisted `gps` fixes.
     *     2. Hardware GNSS (`gps`, `gnss`) returns `"wgs84"` when satellite-backed or unspecified,
     *        while zero-satellite OEM-assisted `gps` fixes (`satellites == 0` or network-fallback
     *        extras) go through the same Mainland China empirical cross-check & vendor NLP logic
     *        as `fused` (preventing ~465m East indoor shifts).
     *     3. `network`/`nlp`/`cell`/`wifi` returns `"gcj02"`.
     *     4. `fused` cross-checks against [recentHardwareGpsFix] (guaranteed satellite-locked
     *        WGS-84), inspects extras & live GNSS lock (`satellitesUsed >= 4` & `<= 25m`), and
     *        falls back to `"gcj02"` on Mainland China vendor NLP devices indoors.
     */
    fun detectCoordSystem(
        latitude: Double,
        longitude: Double,
        provider: String,
        mode: CoordSystemMode = CoordSystemMode.AUTO,
        vendorChinaNlp: Boolean = isChinaVendorNlpDevice(),
        extrasHint: LocationExtrasHint? = null,
        recentHardwareGpsFix: ReferenceGpsFix? = null,
        fixTimestampMs: Long = System.currentTimeMillis(),
        accuracyMeters: Float? = null,
        satellitesUsed: Int? = null,
    ): String {
        when (mode) {
            CoordSystemMode.WGS84 -> return "wgs84"
            CoordSystemMode.GCJ02 -> return "gcj02"
            CoordSystemMode.AUTO -> Unit
        }

        detectExplicitExtrasCoordSystem(extrasHint)?.let { return it }
        val normProvider = provider.trim().lowercase(Locale.ROOT)
        if (normProvider == "amap") {
            return "gcj02"
        }
        if (!isInChinaMainland(latitude, longitude)) {
            return "wgs84"
        }

        // Check explicit datum / Chinese map SDK extras before provider heuristics
        if (normProvider == "gps" || normProvider == "gnss") {
            val netType = extrasHint?.networkLocationType?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val hasNetworkFallbackExtra = netType in NETWORK_FALLBACK_TYPES
            if (hasNetworkFallbackExtra || isZeroSatelliteAssistedGpsFix(extrasHint, satellitesUsed)) {
                return detectFusedCoordSystemInChina(
                    latitude = latitude,
                    longitude = longitude,
                    vendorChinaNlp = vendorChinaNlp,
                    extrasHint = extrasHint,
                    recentHardwareGpsFix = recentHardwareGpsFix,
                    fixTimestampMs = fixTimestampMs,
                    accuracyMeters = accuracyMeters,
                    satellitesUsed = satellitesUsed,
                )
            }
            return "wgs84"
        }

        return when (normProvider) {
            "network", "nlp", "cell", "wifi" -> "gcj02"
            "fused" -> detectFusedCoordSystemInChina(
                latitude = latitude,
                longitude = longitude,
                vendorChinaNlp = vendorChinaNlp,
                extrasHint = extrasHint,
                recentHardwareGpsFix = recentHardwareGpsFix,
                fixTimestampMs = fixTimestampMs,
                accuracyMeters = accuracyMeters,
                satellitesUsed = satellitesUsed,
            )
            else -> "wgs84"
        }
    }

    private fun detectFusedCoordSystemInChina(
        latitude: Double,
        longitude: Double,
        vendorChinaNlp: Boolean,
        extrasHint: LocationExtrasHint?,
        recentHardwareGpsFix: ReferenceGpsFix?,
        fixTimestampMs: Long,
        accuracyMeters: Float?,
        satellitesUsed: Int?,
    ): String {
        // 1. Cross-check empirically against recent hardware GPS_PROVIDER (guaranteed WGS-84)
        if (recentHardwareGpsFix != null) {
            val refAgeMs = abs(fixTimestampMs - recentHardwareGpsFix.timestampMs)
            if (refAgeMs <= GPS_CROSS_CHECK_MAX_AGE_MS && recentHardwareGpsFix.accuracyMeters <= 60f) {
                val deltaFromWgs84 = distanceMeters(
                    latitude,
                    longitude,
                    recentHardwareGpsFix.latitude,
                    recentHardwareGpsFix.longitude,
                )
                if (deltaFromWgs84 < GPS_WGS84_MATCH_MAX_DELTA_M) {
                    return "wgs84"
                }
                val (expectedGcjLat, expectedGcjLon) = approximateWgs84ToGcj02(
                    recentHardwareGpsFix.latitude,
                    recentHardwareGpsFix.longitude,
                )
                val deltaFromExpectedGcj = distanceMeters(latitude, longitude, expectedGcjLat, expectedGcjLon)
                if (deltaFromExpectedGcj <= GCJ02_ANALYTICAL_MATCH_MAX_M &&
                    deltaFromWgs84 in GCJ02_OFFSET_MIN_M..GCJ02_OFFSET_MAX_M
                ) {
                    return "gcj02"
                }
            }
        }

        // 2. Inspect Android location extras (satellite count or underlying networkLocationType)
        val extraSats = extrasHint?.satellitesInFix ?: 0
        if (extraSats >= 4) {
            return "wgs84"
        }
        val netType = extrasHint?.networkLocationType?.lowercase(Locale.ROOT).orEmpty()
        if (netType == "gps" || netType == "gnss") {
            return "wgs84"
        }
        if (netType in NETWORK_FALLBACK_TYPES) {
            return if (vendorChinaNlp) "gcj02" else "wgs84"
        }

        // 3. Live hardware GNSS lock with sub-25m accuracy indicates GNSS-backed fused fix (WGS-84)
        if ((satellitesUsed ?: 0) >= 4 && accuracyMeters != null && accuracyMeters in 0.1f..25f) {
            return "wgs84"
        }

        // 4. Indoor fallback without GNSS evidence: vendor NLP on China phones uses GCJ-02
        return if (vendorChinaNlp) "gcj02" else "wgs84"
    }

    fun distanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)

        val a = sin(dLat / 2.0).pow(2.0) +
            cos(rLat1) * cos(rLat2) * sin(dLon / 2.0).pow(2.0)
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    fun distanceKm(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double = distanceMeters(lat1, lon1, lat2, lon2) / 1000.0

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLon(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }

    private fun safeManufacturer(): String = runCatching { Build.MANUFACTURER.orEmpty() }.getOrDefault("")
}
