package com.companion.space.core.travel

import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.model.TripPlan

internal val TripPlan.hasEnded: Boolean
    get() = status.lowercase() in setOf("completed", "cancelled", "landed", "landed_flight")

internal data class TravelProgress(val stage: String, val percent: Int? = null) {
    val label: String get() = when (stage) {
        "arrived" -> "已抵达"
        "landed" -> "已落地"
        "planned" -> "待出发"
        "airport" -> "机场候机"
        "in_flight" -> "飞行中"
        "commuting" -> "通勤中"
        else -> "已出发"
    }
}

/** Timetables can estimate progress, but cannot confirm movement or arrival. */
internal fun TravelLiveSnapshot.progressAt(now: Double): TravelProgress? {
    val plan = activePlan
    val status = plan?.status?.lowercase()
    if (status == "cancelled" || status == "completed") return null
    if (status == "landed" || status == "landed_flight" || phase == "landed" || phase == "landed_flight") return TravelProgress("landed", 100)
    if (phase == "arrived") return TravelProgress("arrived", 100)
    val confirmed = phase in setOf("commuting", "departed", "in_flight", "airport")
    if (!confirmed && plan == null) return null
    if (!confirmed && status != "in_transit") return TravelProgress("planned")
    if (phase == "airport") return TravelProgress("airport")
    val start = plan?.departureAt
    val end = plan?.etaAt?.let { it + (plan.delayMinutes ?: 0) * 60.0 }
    val percent = if (start != null && end != null && end > start && now >= start && now < end) {
        ((now - start) / (end - start) * 100).toInt().coerceIn(0, 99)
    } else null
    return TravelProgress(if (confirmed) phase else "departed", percent)
}
