package com.companion.space.feature.home

import com.companion.space.core.model.AnniversaryItem
import com.companion.space.ui.LocalDay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import java.time.LocalDate

internal class AnniversarySchedule(
    val items: List<AnniversaryItem>,
    val today: LocalDate,
) {
    val nearest = AnniversaryCountdownMath.resolveNearest(items, today)
}

// Only database and local-day changes need to parse the dates, not every telemetry update.
internal fun Flow<List<AnniversaryItem>>.scheduleByDay() =
    combine(onStart { emit(emptyList()) }, LocalDay.today, ::AnniversarySchedule)
