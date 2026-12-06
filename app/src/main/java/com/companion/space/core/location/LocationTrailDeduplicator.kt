package com.companion.space.core.location

import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.SavedPlace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/**
 * Single-flight `Mutex` + burst coalescer:
 * - Concurrent callers hitting [execute] while a request is already in flight share the SAME
 *   in-flight `Deferred<T>` result (preventing duplicate concurrent uploads!).
 * - When a successful result completed within [coalesceWindowMs] (e.g., overlapping startup triggers
 *   from `MainActivity.onStart`, `LocationShareService`, and `MapStageViewModel`), returns the
 *   fresh cached result immediately without triggering a redundant GPS fix & upload!
 */
class SingleFlightCoalescer<T>(
    private val coalesceWindowMs: Long = 4_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val isCacheableResult: (T) -> Boolean = { true },
) {
    private val mutex = Mutex()
    private var inFlight: CompletableDeferred<T>? = null
    private var lastSuccessValue: T? = null
    private var lastSuccessAtMs: Long = 0L

    suspend fun execute(
        bypassCoalesceWindow: Boolean = false,
        block: suspend () -> T,
    ): T {
        val existing: CompletableDeferred<T>?
        val owned: CompletableDeferred<T>?

        mutex.withLock {
            val now = clockMs()
            val cached = lastSuccessValue
            if (!bypassCoalesceWindow &&
                cached != null &&
                (now - lastSuccessAtMs) in 0L..coalesceWindowMs
            ) {
                return cached
            }
            val current = inFlight
            if (current != null) {
                existing = current
                owned = null
            } else {
                val created = CompletableDeferred<T>()
                inFlight = created
                existing = null
                owned = created
            }
        }

        if (existing != null) {
            return existing.await()
        }

        val deferred = owned!!
        return try {
            val result = block()
            mutex.withLock {
                if (isCacheableResult(result)) {
                    lastSuccessValue = result
                    lastSuccessAtMs = clockMs()
                }
                if (inFlight === deferred) {
                    inFlight = null
                }
            }
            deferred.complete(result)
            result
        } catch (t: Throwable) {
            mutex.withLock {
                if (inFlight === deferred) {
                    inFlight = null
                }
            }
            deferred.completeExceptionally(t)
            throw t
        }
    }

    suspend fun invalidateCache() {
        mutex.withLock {
            lastSuccessValue = null
            lastSuccessAtMs = 0L
        }
    }
}
