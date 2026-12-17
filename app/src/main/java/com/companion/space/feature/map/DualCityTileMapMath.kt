package com.companion.space.feature.map

import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

data class LatLngPoint(
    val latitude: Double,
    val longitude: Double,
)

data class TileMapCamera(
    val centerLat: Double,
    val centerLng: Double,
    val zoom: Double,
    val rotationDeg: Float = 0f,
)

data class VisibleMapTile(
    val z: Int,
    val x: Int,
    val y: Int,
    val drawLeftPx: Float,
    val drawTopPx: Float,
    val drawSizePx: Float,
)

enum class TileCacheStorage {
    MEMORY_ONLY,
    MEMORY_AND_DISK,
}

data class TileCachePolicy(
    val attribution: String,
    val storage: TileCacheStorage,
    val ttlMs: Long,
)

/**
 * Pure JVM-testable Web Mercator tile-math & geodesic great-circle projection helpers
 * backing [DualCityTileMapCanvas].
 */
object DualCityTileMapMath {

    const val TILE_SIZE = 256.0
    const val MIN_ZOOM = 1
    const val MAX_ZOOM = 14
    const val MAX_MERCATOR_LAT = 85.05112878
    const val ESRI_MEMORY_TTL_MS = 30L * 60L * 1000L
    const val OSM_DISK_TTL_MS = 7L * 24L * 60L * 60L * 1000L

    fun clampLat(lat: Double): Double = lat.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)

    fun normalizeLng(lng: Double): Double {
        var x = lng
        while (x > 180.0) x -= 360.0
        while (x < -180.0) x += 360.0
        return x
    }

    /**
     * Converts WGS-84 `(lat, lng)` to global Web Mercator pixel coordinates at fractional [zoom].
     */
    fun latLngToWorldPixel(lat: Double, lng: Double, zoom: Double): Pair<Double, Double> {
        val clampedLat = clampLat(lat)
        val scale = TILE_SIZE * 2.0.pow(zoom)
        val x = ((normalizeLng(lng) + 180.0) / 360.0) * scale
        val sinLat = sin(Math.toRadians(clampedLat))
        val y = (0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)) * scale
        return x to y
    }

    /**
     * Inverse Web Mercator conversion from world pixel `(px, py)` at [zoom] back to `(lat, lng)`.
     */
    fun worldPixelToLatLng(px: Double, py: Double, zoom: Double): LatLngPoint {
        val scale = TILE_SIZE * 2.0.pow(zoom)
        val lng = normalizeLng((px / scale) * 360.0 - 180.0)
        val n = PI - (2.0 * PI * py / scale)
        val lat = Math.toDegrees(atan2(sinh(n), 1.0))
        return LatLngPoint(clampLat(lat), lng)
    }

    /**
     * Computes a camera `(centerLat, centerLng, zoom)` that cleanly frames:
     * - BOTH user & companion pins with comfortable margin (choosing shortest longitude span),
     * - OR single available pin at city zoom (`10.5`),
     * - OR a crisp global world overview (`zoom = 1.6`) when unpaired (NEVER an empty gray box).
     */
    fun computeFramingCamera(
        userPoint: LatLngPoint?,
        companionPoint: LatLngPoint?,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
    ): TileMapCamera {
        val w = max(viewportWidthPx.toDouble(), 240.0)
        val h = max(viewportHeightPx.toDouble(), 160.0)

        if (userPoint == null && companionPoint == null) {
            return TileMapCamera(centerLat = 24.0, centerLng = 25.0, zoom = 1.55)
        }
        if (userPoint != null && companionPoint == null) {
            return TileMapCamera(centerLat = clampLat(userPoint.latitude), centerLng = normalizeLng(userPoint.longitude), zoom = 10.5)
        }
        if (userPoint == null && companionPoint != null) {
            return TileMapCamera(centerLat = clampLat(companionPoint.latitude), centerLng = normalizeLng(companionPoint.longitude), zoom = 10.5)
        }

        val u = userPoint!!
        val c = companionPoint!!

        // Choose shortest east-west wrap between user and companion
        val uLng = normalizeLng(u.longitude)
        var cLng = normalizeLng(c.longitude)
        val rawDiff = cLng - uLng
        if (rawDiff > 180.0) cLng -= 360.0
        if (rawDiff < -180.0) cLng += 360.0

        val midLng = normalizeLng((uLng + cLng) / 2.0)

        val (ux0, uy0) = latLngToWorldPixel(u.latitude, uLng, 0.0)
        val cx0 = ((cLng + 180.0) / 360.0) * TILE_SIZE
        val (_, cy0) = latLngToWorldPixel(c.latitude, c.longitude, 0.0)

        val spanX0 = kotlin.math.abs(cx0 - ux0).coerceAtLeast(1e-4)
        val spanY0 = kotlin.math.abs(cy0 - uy0).coerceAtLeast(1e-4)

        // Frame with generous 56% active inner box so both pins + avatars + HUD pill breathe
        val usableW = w * 0.56
        val usableH = h * 0.54
        val zoomX = log2(usableW / spanX0)
        val zoomY = log2(usableH / spanY0)
        val targetZoom = min(zoomX, zoomY).coerceIn(MIN_ZOOM.toDouble(), 12.5)

        val midY0 = (uy0 + cy0) / 2.0
        val centerLat = worldPixelToLatLng(TILE_SIZE / 2.0, midY0, 0.0).latitude

        return TileMapCamera(
            centerLat = clampLat(centerLat),
            centerLng = midLng,
            zoom = targetZoom,
        )
    }

    /**
     * Projects [point] into screen pixels `(x, y)` relative to [camera] (including [TileMapCamera.rotationDeg]),
     * automatically wrapping longitude to the shortest horizontal offset from [camera.centerLng].
     */
    fun projectToScreen(
        point: LatLngPoint,
        camera: TileMapCamera,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
    ): Pair<Float, Float> {
        val scale = TILE_SIZE * 2.0.pow(camera.zoom)
        val (centerPx, centerPy) = latLngToWorldPixel(camera.centerLat, camera.centerLng, camera.zoom)
        val (ptPx, ptPy) = latLngToWorldPixel(point.latitude, point.longitude, camera.zoom)

        var dx = ptPx - centerPx
        if (dx > scale / 2.0) dx -= scale
        if (dx < -scale / 2.0) dx += scale
        val dy = ptPy - centerPy

        val rotDeg = MapTouchGesturePolicy.normalizeRotationDegrees(camera.rotationDeg)
        val (rx, ry) = if (rotDeg == 0f) {
            dx to dy
        } else {
            val rad = Math.toRadians(rotDeg.toDouble())
            val cosR = cos(rad)
            val sinR = sin(rad)
            (dx * cosR - dy * sinR) to (dx * sinR + dy * cosR)
        }

        val sx = (viewportWidthPx / 2.0 + rx).toFloat()
        val sy = (viewportHeightPx / 2.0 + ry).toFloat()
        return sx to sy
    }

    /**
     * Computes all integer Mercator tiles `(z, x, y)` covering the viewport (automatically expanding
     * the bounding box when [TileMapCamera.rotationDeg] is non-zero so rotated corners never show gaps).
     */
    fun computeVisibleTiles(
        camera: TileMapCamera,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
    ): List<VisibleMapTile> {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return emptyList()
        val tileZ = floor(camera.zoom).toInt().coerceIn(MIN_ZOOM, MAX_ZOOM)
        val zoomScaleFactor = 2.0.pow(camera.zoom - tileZ)
        val tileDrawSize = (TILE_SIZE * zoomScaleFactor).toFloat()
        val maxTiles = 1 shl tileZ

        val (centerWorldX, centerWorldY) = latLngToWorldPixel(camera.centerLat, camera.centerLng, camera.zoom)
        val topLeftWorldX = centerWorldX - viewportWidthPx / 2.0
        val topLeftWorldY = centerWorldY - viewportHeightPx / 2.0

        val rotDeg = MapTouchGesturePolicy.normalizeRotationDegrees(camera.rotationDeg)
        val (halfBoundsW, halfBoundsH) = if (rotDeg == 0f) {
            (viewportWidthPx / 2.0) to (viewportHeightPx / 2.0)
        } else {
            val rad = Math.toRadians(rotDeg.toDouble())
            val absCos = kotlin.math.abs(cos(rad))
            val absSin = kotlin.math.abs(sin(rad))
            val bw = (viewportWidthPx / 2.0) * absCos + (viewportHeightPx / 2.0) * absSin
            val bh = (viewportWidthPx / 2.0) * absSin + (viewportHeightPx / 2.0) * absCos
            bw to bh
        }

        val minTileX = floor((centerWorldX - halfBoundsW) / tileDrawSize).toInt()
        val maxTileX = floor((centerWorldX + halfBoundsW) / tileDrawSize).toInt()
        val minTileY = floor((centerWorldY - halfBoundsH) / tileDrawSize).toInt().coerceIn(0, maxTiles - 1)
        val maxTileY = floor((centerWorldY + halfBoundsH) / tileDrawSize).toInt().coerceIn(0, maxTiles - 1)

        val result = ArrayList<VisibleMapTile>((maxTileX - minTileX + 1) * (maxTileY - minTileY + 1))
        for (ty in minTileY..maxTileY) {
            val drawTop = (ty * tileDrawSize - topLeftWorldY).toFloat()
            for (txRaw in minTileX..maxTileX) {
                val drawLeft = (txRaw * tileDrawSize - topLeftWorldX).toFloat()
                val wrappedX = ((txRaw % maxTiles) + maxTiles) % maxTiles
                result += VisibleMapTile(
                    z = tileZ,
                    x = wrappedX,
                    y = ty,
                    drawLeftPx = drawLeft,
                    drawTopPx = drawTop,
                    drawSizePx = tileDrawSize,
                )
            }
        }
        return result
    }

    /**
     * Samples a true spherical great-circle geodesic arc between [from] and [to] using slerp.
     */
    fun sampleGeodesicArc(
        from: LatLngPoint,
        to: LatLngPoint,
        steps: Int = 40,
    ): List<LatLngPoint> {
        val count = steps.coerceAtLeast(2)
        val lat1 = Math.toRadians(clampLat(from.latitude))
        val lon1 = Math.toRadians(normalizeLng(from.longitude))
        val lat2 = Math.toRadians(clampLat(to.latitude))
        val lon2 = Math.toRadians(normalizeLng(to.longitude))

        val x1 = cos(lat1) * cos(lon1)
        val y1 = cos(lat1) * sin(lon1)
        val z1 = sin(lat1)

        val x2 = cos(lat2) * cos(lon2)
        val y2 = cos(lat2) * sin(lon2)
        val z2 = sin(lat2)

        val dot = (x1 * x2 + y1 * y2 + z1 * z2).coerceIn(-1.0, 1.0)
        val omega = acos(dot)
        val sinOmega = sin(omega)

        return (0..count).map { idx ->
            val t = idx.toDouble() / count.toDouble()
            if (sinOmega < 1e-6) {
                LatLngPoint(
                    latitude = from.latitude + (to.latitude - from.latitude) * t,
                    longitude = from.longitude + (to.longitude - from.longitude) * t,
                )
            } else {
                val a = sin((1.0 - t) * omega) / sinOmega
                val b = sin(t * omega) / sinOmega
                val x = a * x1 + b * x2
                val y = a * y1 + b * y2
                val z = a * z1 + b * z2
                val lat = Math.toDegrees(asin(z.coerceIn(-1.0, 1.0)))
                val lng = Math.toDegrees(atan2(y, x))
                LatLngPoint(clampLat(lat), normalizeLng(lng))
            }
        }
    }

    /**
     * Builds ordered, zero-API-key, watermark-free candidate tile URLs (ZERO Carto CDN!):
     * - Light theme:
     *   1. Paired PC gateway `/map/api/tiles/osm/{z}/{x}/{y}` (fast local LRU + proxy-capable)
     *   2. Direct Esri World Street Map (`World_Street_Map/MapServer/tile/{z}/{y}/{x}`, zero API key)
     *   3. Direct OpenStreetMap (`tile.openstreetmap.org/{z}/{x}/{y}.png`)
     * - Dark theme:
     *   1. Direct Esri World Dark Gray Base (`Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}`, zero API key)
     *   2. Paired PC gateway `/map/api/tiles/esri_satellite/{z}/{x}/{y}` (crisp dark earth imagery)
     *   3. Paired PC gateway `/map/api/tiles/osm/{z}/{x}/{y}`
     *   4. Direct OpenStreetMap fallback
     */
    fun buildCandidateTileUrls(
        z: Int,
        x: Int,
        y: Int,
        gatewayBaseUrl: String?,
        isDarkTheme: Boolean,
        allowExternal: Boolean = false,
    ): List<String> {
        val esriLightUrl = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/$z/$y/$x"
        val esriDarkUrl = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/$z/$y/$x"
        val osmUrl = "https://tile.openstreetmap.org/$z/$x/$y.png"

        val cleanGateway = gatewayBaseUrl?.trim()?.trimEnd('/').orEmpty()
        return buildList {
            if (cleanGateway.isNotEmpty()) {
                if (isDarkTheme) add("$cleanGateway/map/api/tiles/esri_satellite/$z/$x/$y")
                add("$cleanGateway/map/api/tiles/osm/$z/$x/$y")
            }
            if (allowExternal) {
                add(if (isDarkTheme) esriDarkUrl else esriLightUrl)
                add(osmUrl)
            }
        }
    }

    /**
     * Identifies Esri ArcGIS tile sources (direct `server.arcgisonline.com` or gateway `/esri_satellite/`),
     * which MUST remain strictly memory-only per Esri Master Agreement.
     */
    fun isEsriTileUrl(url: String): Boolean {
        val normalized = url.trim().lowercase(Locale.US)
        if (normalized.isEmpty()) return false
        val uri = runCatching { URI(normalized) }.getOrNull()
        val host = uri?.host.orEmpty()
        val path = uri?.path.orEmpty()
        return host == "server.arcgisonline.com" ||
            host.endsWith(".arcgisonline.com") ||
            host == "arcgisonline.com" ||
            host.endsWith(".arcgis.com") ||
            path.contains("/esri_satellite/") ||
            normalized.contains("/esri_satellite/")
    }

    /**
     * Resolves provider-compliant tile storage & TTL policy:
     * - Esri (`server.arcgisonline.com` / `/esri_satellite/`): memory-only, TTL <= 30 min (0 disk writes).
     * - OpenStreetMap / open tiles: memory + disk cache with TTL <= 7 days.
     */
    fun resolveTileCachePolicy(url: String): TileCachePolicy =
        if (isEsriTileUrl(url)) {
            TileCachePolicy(
                attribution = "© Esri",
                storage = TileCacheStorage.MEMORY_ONLY,
                ttlMs = ESRI_MEMORY_TTL_MS,
            )
        } else {
            TileCachePolicy(
                attribution = "© OpenStreetMap contributors",
                storage = TileCacheStorage.MEMORY_AND_DISK,
                ttlMs = OSM_DISK_TTL_MS,
            )
        }

    /**
     * Computes effective TTL respecting server `Cache-Control` / `Expires` while never exceeding [policy.ttlMs].
     * Returns `0L` when `Cache-Control: no-store` or `max-age=0` forbids caching.
     */
    fun resolveEffectiveTileTtlMs(
        policy: TileCachePolicy,
        cacheControlHeader: String?,
        expiresHeader: String?,
        nowMs: Long,
    ): Long {
        val maxPolicyTtl = policy.ttlMs.coerceAtLeast(0L)
        if (maxPolicyTtl == 0L) return 0L

        val directives = cacheControlHeader
            ?.split(',')
            ?.map { it.trim().lowercase(Locale.US) }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        if (directives.any { it == "no-store" }) return 0L

        val maxAgeSec = directives
            .firstOrNull { it.startsWith("max-age=") }
            ?.substringAfter("max-age=")
            ?.trim()
            ?.trim('"')
            ?.toLongOrNull()
        if (maxAgeSec != null) {
            if (maxAgeSec <= 0L) return 0L
            val maxAgeMs = if (maxAgeSec > Long.MAX_VALUE / 1000L) Long.MAX_VALUE else maxAgeSec * 1000L
            return min(maxPolicyTtl, maxAgeMs)
        }

        val expiresRaw = expiresHeader?.trim().orEmpty()
        if (expiresRaw.isNotEmpty()) {
            val expiresMs = runCatching {
                ZonedDateTime.parse(expiresRaw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }.getOrNull()
            if (expiresMs != null) {
                val deltaMs = (expiresMs - nowMs).coerceAtLeast(0L)
                return min(maxPolicyTtl, deltaMs)
            }
        }
        return maxPolicyTtl
    }

    /**
     * Pans [camera] by screen pixel delta `(deltaX, deltaY)`, accounting for [TileMapCamera.rotationDeg]
     * so dragging always moves the map in the exact screen direction under the user's finger.
     */
    fun panCamera(camera: TileMapCamera, deltaX: Float, deltaY: Float): TileMapCamera {
        if (!deltaX.isFinite() || !deltaY.isFinite()) return camera
        val (cx, cy) = latLngToWorldPixel(camera.centerLat, camera.centerLng, camera.zoom)
        val scale = TILE_SIZE * 2.0.pow(camera.zoom)
        val rotDeg = MapTouchGesturePolicy.normalizeRotationDegrees(camera.rotationDeg)
        val (worldPanX, worldPanY) = if (rotDeg == 0f) {
            deltaX.toDouble() to deltaY.toDouble()
        } else {
            val rad = Math.toRadians(rotDeg.toDouble())
            val cosR = cos(rad)
            val sinR = sin(rad)
            (deltaX * cosR + deltaY * sinR) to (-deltaX * sinR + deltaY * cosR)
        }
        val nextY = (cy - worldPanY).coerceIn(0.0, scale)
        val next = worldPixelToLatLng(cx - worldPanX, nextY, camera.zoom)
        return camera.copy(centerLat = next.latitude, centerLng = next.longitude)
    }

    /**
     * Applies simultaneous focal-point pinch zoom, two-finger twist rotation, and pan in a single
     * atomic step so the geographic coordinate under `(previousCentroidX, previousCentroidY)` stays
     * pinned cleanly under `(currentCentroidX, currentCentroidY)`.
     */
    fun applyTransformGesture(
        camera: TileMapCamera,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        previousCentroidX: Float,
        previousCentroidY: Float,
        currentCentroidX: Float,
        currentCentroidY: Float,
        zoomFactor: Float,
        rotationDeltaDeg: Float,
    ): TileMapCamera {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return camera
        if (!previousCentroidX.isFinite() || !previousCentroidY.isFinite() ||
            !currentCentroidX.isFinite() || !currentCentroidY.isFinite()
        ) {
            return camera
        }
        val safeZoom = if (zoomFactor.isFinite() && zoomFactor > 0f) zoomFactor.toDouble() else 1.0
        val safeRotDelta = if (rotationDeltaDeg.isFinite()) rotationDeltaDeg else 0f

        val oldZoom = camera.zoom
        val zoomDelta = if (safeZoom != 1.0) ln(safeZoom) / ln(2.0) else 0.0
        val nextZoom = (oldZoom + zoomDelta).coerceIn(MIN_ZOOM.toDouble(), MAX_ZOOM.toDouble())
        val effectiveScaleRatio = 2.0.pow(nextZoom - oldZoom)

        val oldRotDeg = MapTouchGesturePolicy.normalizeRotationDegrees(camera.rotationDeg)
        val nextRotDeg = MapTouchGesturePolicy.normalizeRotationDegrees(oldRotDeg + safeRotDelta)

        val halfW = viewportWidthPx / 2.0
        val halfH = viewportHeightPx / 2.0

        val prevSx = previousCentroidX.toDouble() - halfW
        val prevSy = previousCentroidY.toDouble() - halfH
        val currSx = currentCentroidX.toDouble() - halfW
        val currSy = currentCentroidY.toDouble() - halfH

        val oldRad = Math.toRadians(oldRotDeg.toDouble())
        val oldCos = cos(oldRad)
        val oldSin = sin(oldRad)
        val oldOffsetX = prevSx * oldCos + prevSy * oldSin
        val oldOffsetY = -prevSx * oldSin + prevSy * oldCos

        val nextRad = Math.toRadians(nextRotDeg.toDouble())
        val nextCos = cos(nextRad)
        val nextSin = sin(nextRad)
        val nextOffsetX = currSx * nextCos + currSy * nextSin
        val nextOffsetY = -currSx * nextSin + currSy * nextCos

        val (centerOldX, centerOldY) = latLngToWorldPixel(camera.centerLat, camera.centerLng, oldZoom)
        val nextWorldScale = TILE_SIZE * 2.0.pow(nextZoom)

        val nextCenterX = effectiveScaleRatio * (centerOldX + oldOffsetX) - nextOffsetX
        val nextCenterY = (effectiveScaleRatio * (centerOldY + oldOffsetY) - nextOffsetY)
            .coerceIn(0.0, nextWorldScale)

        val nextCenterLatLng = worldPixelToLatLng(nextCenterX, nextCenterY, nextZoom)
        return TileMapCamera(
            centerLat = nextCenterLatLng.latitude,
            centerLng = nextCenterLatLng.longitude,
            zoom = nextZoom,
            rotationDeg = nextRotDeg,
        )
    }

    /**
     * Simplified offline vector continent polygons `(lat, lng)` drawn beneath real tiles so
     * the map card renders genuine coastlines even in 100% offline / airplane mode.
     */
    val OFFLINE_WORLD_POLYGONS: List<List<LatLngPoint>> = listOf(
        // Eurasia
        listOf(
            LatLngPoint(36.0, -9.0), LatLngPoint(43.0, -9.0), LatLngPoint(48.0, -4.0),
            LatLngPoint(51.0, 2.0), LatLngPoint(54.0, 8.0), LatLngPoint(60.0, 5.0),
            LatLngPoint(70.0, 24.0), LatLngPoint(69.0, 40.0), LatLngPoint(72.0, 75.0),
            LatLngPoint(73.0, 125.0), LatLngPoint(66.0, 170.0), LatLngPoint(58.0, 162.0),
            LatLngPoint(54.0, 140.0), LatLngPoint(42.0, 131.0), LatLngPoint(35.0, 129.0),
            LatLngPoint(38.0, 121.0), LatLngPoint(31.0, 122.0), LatLngPoint(22.0, 114.0),
            LatLngPoint(10.0, 107.0), LatLngPoint(1.0, 104.0), LatLngPoint(16.0, 97.0),
            LatLngPoint(22.0, 88.0), LatLngPoint(8.0, 77.0), LatLngPoint(24.0, 67.0),
            LatLngPoint(26.0, 56.0), LatLngPoint(13.0, 44.0), LatLngPoint(30.0, 34.0),
            LatLngPoint(36.0, 28.0), LatLngPoint(41.0, 16.0), LatLngPoint(44.0, 8.0),
        ),
        // Africa
        listOf(
            LatLngPoint(35.0, -6.0), LatLngPoint(37.0, 10.0), LatLngPoint(31.0, 32.0),
            LatLngPoint(12.0, 44.0), LatLngPoint(11.0, 51.0), LatLngPoint(-10.0, 40.0),
            LatLngPoint(-26.0, 33.0), LatLngPoint(-34.0, 18.0), LatLngPoint(-17.0, 11.0),
            LatLngPoint(4.0, 9.0), LatLngPoint(5.0, -8.0), LatLngPoint(15.0, -17.0),
            LatLngPoint(28.0, -13.0),
        ),
        // North America
        listOf(
            LatLngPoint(70.0, -162.0), LatLngPoint(71.0, -130.0), LatLngPoint(68.0, -85.0),
            LatLngPoint(54.0, -56.0), LatLngPoint(44.0, -64.0), LatLngPoint(35.0, -75.0),
            LatLngPoint(25.0, -80.0), LatLngPoint(30.0, -90.0), LatLngPoint(21.0, -97.0),
            LatLngPoint(14.0, -87.0), LatLngPoint(8.0, -78.0), LatLngPoint(18.0, -104.0),
            LatLngPoint(32.0, -117.0), LatLngPoint(49.0, -125.0), LatLngPoint(60.0, -148.0),
        ),
        // South America
        listOf(
            LatLngPoint(11.0, -75.0), LatLngPoint(10.0, -61.0), LatLngPoint(0.0, -50.0),
            LatLngPoint(-7.0, -35.0), LatLngPoint(-23.0, -43.0), LatLngPoint(-35.0, -56.0),
            LatLngPoint(-54.0, -68.0), LatLngPoint(-45.0, -75.0), LatLngPoint(-18.0, -71.0),
            LatLngPoint(-4.0, -81.0), LatLngPoint(8.0, -78.0),
        ),
        // Australia
        listOf(
            LatLngPoint(-12.0, 131.0), LatLngPoint(-11.0, 142.0), LatLngPoint(-20.0, 149.0),
            LatLngPoint(-35.0, 151.0), LatLngPoint(-38.0, 141.0), LatLngPoint(-34.0, 115.0),
            LatLngPoint(-22.0, 114.0),
        ),
        // Japan & UK accents
        listOf(
            LatLngPoint(31.0, 130.0), LatLngPoint(35.0, 140.0), LatLngPoint(43.0, 145.0),
            LatLngPoint(41.0, 140.0), LatLngPoint(34.0, 133.0),
        ),
        listOf(
            LatLngPoint(50.0, -5.0), LatLngPoint(51.0, 1.0), LatLngPoint(58.0, -2.0),
            LatLngPoint(57.0, -6.0),
        ),
    )
}
