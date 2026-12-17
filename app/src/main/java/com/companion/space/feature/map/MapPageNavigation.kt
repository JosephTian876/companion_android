package com.companion.space.feature.map

/** Main-thread state belonging to one retained map document. */
internal class MapPageNavigation {
    private var confirmed: MapTopSegment? = null
    private var revision = 0L

    fun invalidate(clearView: Boolean = false) {
        revision++
        if (clearView) confirmed = null
    }

    fun beginSwitch(segment: MapTopSegment): Long? {
        // A second switch may target the original tab before the first evaluation finishes.
        invalidate()
        if (segment == confirmed) return null
        confirmed = null
        return revision
    }

    fun confirm(request: Long, segment: MapTopSegment) {
        if (request == revision) confirmed = segment
    }

    fun report(segment: MapTopSegment) {
        invalidate()
        confirmed = segment
    }

    fun beginBack() = ++revision

    fun isCurrent(request: Long) = request == revision
}
