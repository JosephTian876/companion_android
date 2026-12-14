package com.companion.space.core.location

import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.SavedPlace
import kotlinx.coroutines.CompletableDeferred
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

data class CollapsedTrailSpan(
    val label: String,
    val startAtMs: Long,
    val endAtMs: Long,
    val pointCount: Int,
)

/**
 * Pure JVM-testable deduplicator & timeline stay-span collapser for `LocationTrailPoint`.
 */
object LocationTrailDeduplicator {

    const val MERGE_DISTANCE_METERS = 30.0
    const val MERGE_WINDOW_MS = 10L * 60L * 1000L

    fun normalizeLabel(raw: String): String =
        raw.trim().replace(Regex("""\s+"""), " ")

    /**
     * Returns `true` when the new point should be merged into [latest] (extending its stay span)
     * instead of inserting a duplicate row:
     * - Same local calendar day
     * - Distance `< 30m`
     * - Same normalized non-blank address label
     * - Within 10 minutes (`<= 10 min`)
     */
    fun shouldMergeIntoLatest(
        latest: LocationTrailPoint?,
        newLat: Double,
        newLon: Double,
        newLabel: String,
        newTimestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (latest == null) return false
        val prevDay = Instant.ofEpochMilli(latest.recordedAtMs).atZone(zoneId).toLocalDate()
        val newDay = Instant.ofEpochMilli(newTimestampMs).atZone(zoneId).toLocalDate()
        if (prevDay != newDay) return false

        val timeDeltaMs = abs(newTimestampMs - latest.recordedAtMs)
        if (timeDeltaMs > MERGE_WINDOW_MS) return false

        val prevNorm = normalizeLabel(latest.addressLabel)
        val newNorm = normalizeLabel(newLabel)
        if (prevNorm.isBlank() || prevNorm != newNorm) return false

        val distM = CoordinateSystemDetector.distanceMeters(
            latest.latitude,
            latest.longitude,
            newLat,
            newLon,
        )
        return distM < MERGE_DISTANCE_METERS
    }

    /**
     * Collapses consecutive identical place entries (ordered newest-first as returned by Room)
     * into compact stay spans so `今日足迹` never spams duplicate `18:48` / `18:48` lines!
     */
    fun collapseConsecutiveTrailPoints(
        pointsNewestFirst: List<LocationTrailPoint>,
        savedPlaces: List<SavedPlace> = emptyList(),
    ): List<CollapsedTrailSpan> {
        if (pointsNewestFirst.isEmpty()) return emptyList()
        val result = mutableListOf<CollapsedTrailSpan>()
        for (pt in pointsNewestFirst) {
            val cleanLabel = ThreeTierReverseGeocoder.sanitizeDisplayLabel(
                rawLabel = pt.addressLabel,
                latitude = pt.latitude,
                longitude = pt.longitude,
                savedPlaces = savedPlaces,
            )
            val norm = normalizeLabel(cleanLabel)
            val ptStartMs = if (pt.firstRecordedAtMs in 1L..pt.recordedAtMs) pt.firstRecordedAtMs else pt.recordedAtMs
            val last = result.lastOrNull()
            if (last != null && normalizeLabel(last.label) == norm) {
                result[result.lastIndex] = last.copy(
                    startAtMs = minOf(last.startAtMs, ptStartMs),
                    endAtMs = maxOf(last.endAtMs, pt.recordedAtMs),
                    pointCount = last.pointCount + 1,
                )
            } else {
                result += CollapsedTrailSpan(
                    label = cleanLabel,
                    startAtMs = ptStartMs,
                    endAtMs = pt.recordedAtMs,
                    pointCount = 1,
                )
            }
        }
        return result
    }
}

/** Only requests with the same permission, recipient and purpose can share a result. */
class SingleFlightCoalescer<T>(
    private val coalesceWindowMs: Long = 4_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val isCacheableResult: (T) -> Boolean = { true },
) {
    private val pending = mutableMapOf<Any, CompletableDeferred<T>>()
    private var cachedKey: Any? = null
    private var lastSuccessValue: T? = null
    private var lastSuccessAtMs: Long = 0L

    suspend fun execute(
        bypassCoalesceWindow: Boolean = false,
        key: Any = Unit,
        block: suspend () -> T,
    ): T {
        val mine = CompletableDeferred<T>()
        val current = synchronized(pending) {
            val cached = lastSuccessValue
            if (!bypassCoalesceWindow && key == cachedKey && cached != null &&
                (clockMs() - lastSuccessAtMs) in 0L..coalesceWindowMs
            ) return cached
            pending.getOrPut(key) { mine }
        }
        if (current !== mine) return current.await()
        return try {
            val result = block()
            synchronized(pending) {
                if (pending.remove(key, mine) && isCacheableResult(result)) {
                    cachedKey = key
                    lastSuccessValue = result
                    lastSuccessAtMs = clockMs()
                }
            }
            mine.complete(result)
            result
        } catch (failure: Throwable) {
            synchronized(pending) { pending.remove(key, mine) }
            mine.completeExceptionally(failure)
            throw failure
        }
    }

    fun invalidateCache() {
        synchronized(pending) {
            pending.clear()
            cachedKey = null
            lastSuccessValue = null
            lastSuccessAtMs = 0L
        }
    }
}
