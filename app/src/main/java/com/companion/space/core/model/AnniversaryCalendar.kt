package com.companion.space.core.model

import java.time.DateTimeException
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A future date is the first occurrence. Only past dates repeat annually. */
internal object AnniversaryCalendar {
    fun daysUntil(dateIso: String, today: LocalDate): Long? = try {
        val first = LocalDate.parse(dateIso.trim())
        // Always use the original month and day, even after observing Feb 29 on Feb 28.
        val next = if (first >= today) first else {
            first.withYear(today.year).takeUnless { it < today } ?: first.withYear(today.year + 1)
        }
        ChronoUnit.DAYS.between(today, next)
    } catch (_: DateTimeException) {
        null
    }

    fun nearest(items: List<AnniversaryItem>, today: LocalDate): AnniversaryItem? =
        items.asSequence()
            .mapNotNull { item -> daysUntil(item.targetDateIso, today)?.let { item to it } }
            .minByOrNull { it.second }?.first
}
