package com.companion.space.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.CompanionPresence
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Resolved view state for the Cottage ongoing schedule capsule rendered in both
 * `HomeScreen` and the 4x4 `CompanionDashboardWidget`.
 */
@Immutable
data class CottageScheduleCapsuleState(
    val title: String,
    val timeRange: String = "",
    val room: String = "",
    val progressLabel: String = "",
    val canonicalThemeId: String = "courtyard",
    val isExplicitSchedule: Boolean = false,
    val status: String = if (isExplicitSchedule) "ongoing" else "",
    val badgeLabel: String = resolveBadgeLabel(isExplicitSchedule, status),
    val dateIso: String = "",
    val endEpochMs: Long? = null,
) {
    fun formattedMetadataLine(): String = listOf(room, timeRange, progressLabel)
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .joinToString(" · ")

    fun formattedWidgetCompactLine(): String {
        val meta = listOf(timeRange, progressLabel)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        return if (meta.isNotBlank()) "$title · $meta" else title
    }

    companion object {
        fun resolveBadgeLabel(isExplicitSchedule: Boolean, status: String): String {
            if (!isExplicitSchedule) return "此刻"
            return when (status.trim().lowercase()) {
                "upcoming", "pending", "planned", "scheduled" -> "即将开始"
                else -> "进行中"
            }
        }
    }
}

/**
 * Visual tokens aligned 1-to-1 with the 6 canonical Cottage / Map WebUI themes:
 * `courtyard`, `dawn`, `dusk`, `night`, `walnut`, `contrast`.
 * Every foreground/background pair is verified for >= 4.5:1 WCAG AA readability
 * in both light and dark host appearances.
 */
@Immutable
data class CottageCapsuleThemeTokens(
    val themeId: String,
    val isDark: Boolean,
    val container: Color,
    val border: Color,
    val badgeBg: Color,
    val badgeInk: Color,
    val primaryInk: Color,
    val secondaryInk: Color,
    val liveDot: Color,
)

object CottageScheduleCapsuleResolver {

    val CANONICAL_THEMES: Set<String> = setOf(
        "courtyard",
        "dawn",
        "dusk",
        "night",
        "walnut",
        "contrast",
    )

    private val GENERIC_PLACEHOLDER_ACTIVITIES: Set<String> = setOf(
        "在线等待你的消息",
        "正在等你来聊聊",
        "安静陪伴中",
    )

    internal val TERMINAL_SCHEDULE_STATUSES: Set<String> = setOf(
        "completed",
        "done",
        "finished",
        "cancelled",
        "canceled",
        "ended",
        "skipped",
        "expired",
    )

    private val UPCOMING_SCHEDULE_STATUSES: Set<String> = setOf(
        "upcoming",
        "pending",
        "planned",
        "scheduled",
    )

    private val TIME_HH_MM_REGEX = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?!\d)""")
    private val ISO_DATE_PREFIX_REGEX = Regex("""^(\d{4}-\d{2}-\d{2})""")
    internal const val OFFLINE_OPEN_SCHEDULE_MAX_AGE_MS = 4L * 60L * 60L * 1000L
    private const val ONLINE_END_GRACE_MS = 2L * 60L * 1000L

    /**
     * Resolves the canonical 6-theme identifier shared across Cottage Web, Map Web,
     * HomeScreen schedule capsule, and the 4x4 Glance widget.
     */
    fun resolveCanonicalThemeId(
        cottageThemeHint: String? = null,
        accentPalette: AccentPalettePreset = AccentPalettePreset.BOTANICAL_JADE,
        isDark: Boolean = false,
    ): String {
        val clean = cottageThemeHint?.trim()?.lowercase().orEmpty()
        if (clean in CANONICAL_THEMES) {
            return clean
        }
        when (clean) {
            "light", "courtyard_sage", "moss_courtyard", "grove" -> return "courtyard"
            "dark", "starlight_blueprint", "midnight_ink" -> return "night"
            "muji_paper", "warm_cream", "mist", "classical_copper" -> return "dawn"
            "dusk_amber", "amber_dusk", "coral" -> return "dusk"
            "walnut_study" -> return "walnut"
            "high_contrast", "hc" -> return "contrast"
        }
        return if (isDark) {
            when (accentPalette) {
                AccentPalettePreset.SUNSET_CORAL,
                AccentPalettePreset.DUSK_ROSE,
                -> "walnut"
                else -> "night"
            }
        } else {
            when (accentPalette) {
                AccentPalettePreset.BOTANICAL_JADE,
                AccentPalettePreset.FOREST_TEAL,
                AccentPalettePreset.DEEP_SEA_BLUE,
                -> "courtyard"
                AccentPalettePreset.SUNSET_CORAL,
                AccentPalettePreset.DUSK_ROSE,
                -> "dusk"
                AccentPalettePreset.MIST_LILAC,
                AccentPalettePreset.MOONLIGHT_SILVER,
                -> "dawn"
            }
        }
    }

    /**
     * Returns visual tokens for one of the 6 canonical themes, automatically adapting light cottage
     * themes (`courtyard`/`dawn`/`dusk`) to high-contrast dark surfaces when [preferDark] is true
     * so dark-mode screens never flash glaring pastel bars.
     */
    fun tokensForCanonicalTheme(
        themeId: String,
        preferDark: Boolean = false,
    ): CottageCapsuleThemeTokens = when (themeId.trim().lowercase()) {
        "dawn" -> if (preferDark) {
            CottageCapsuleThemeTokens(
                themeId = "dawn",
                isDark = true,
                container = Color(0xFF261E16),
                border = Color(0xFF4F3E2E),
                badgeBg = Color(0xFFE8BA82),
                badgeInk = Color(0xFF241608),
                primaryInk = Color(0xFFF7F0E6),
                secondaryInk = Color(0xFFD4C2AE),
                liveDot = Color(0xFFE8BA82),
            )
        } else {
            CottageCapsuleThemeTokens(
                themeId = "dawn",
                isDark = false,
                container = Color(0xFFFAF3E8),
                border = Color(0xFFE6D4BC),
                badgeBg = Color(0xFF8C5427),
                badgeInk = Color(0xFFFFFFFF),
                primaryInk = Color(0xFF2B2017),
                secondaryInk = Color(0xFF5D4B3A),
                liveDot = Color(0xFF9C602D),
            )
        }
        "dusk" -> if (preferDark) {
            CottageCapsuleThemeTokens(
                themeId = "dusk",
                isDark = true,
                container = Color(0xFF2B1C1A),
                border = Color(0xFF563834),
                badgeBg = Color(0xFFF0A293),
                badgeInk = Color(0xFF29110D),
                primaryInk = Color(0xFFF9EFEA),
                secondaryInk = Color(0xFFDABDB7),
                liveDot = Color(0xFFF0A293),
            )
        } else {
            CottageCapsuleThemeTokens(
                themeId = "dusk",
                isDark = false,
                container = Color(0xFFFBF0EC),
                border = Color(0xFFECCDC2),
                badgeBg = Color(0xFFA24535),
                badgeInk = Color(0xFFFFFFFF),
                primaryInk = Color(0xFF2F1D19),
                secondaryInk = Color(0xFF63453E),
                liveDot = Color(0xFFB3503E),
            )
        }
        "night" -> CottageCapsuleThemeTokens(
            themeId = "night",
            isDark = true,
            container = Color(0xFF162A24),
            border = Color(0xFF2D5346),
            badgeBg = Color(0xFF7FD1A5),
            badgeInk = Color(0xFF092016),
            primaryInk = Color(0xFFF3F7F4),
            secondaryInk = Color(0xFFC0D4CB),
            liveDot = Color(0xFF7FD1A5),
        )
        "walnut" -> CottageCapsuleThemeTokens(
            themeId = "walnut",
            isDark = true,
            container = Color(0xFF251D17),
            border = Color(0xFF4C3D31),
            badgeBg = Color(0xFFE6B87A),
            badgeInk = Color(0xFF24170A),
            primaryInk = Color(0xFFF7F0E8),
            secondaryInk = Color(0xFFCDBCA9),
            liveDot = Color(0xFFE6B87A),
        )
        "contrast" -> if (preferDark) {
            CottageCapsuleThemeTokens(
                themeId = "contrast",
                isDark = true,
                container = Color(0xFF0E1613),
                border = Color(0xFF86E0B0),
                badgeBg = Color(0xFF86E0B0),
                badgeInk = Color(0xFF06150E),
                primaryInk = Color(0xFFFFFFFF),
                secondaryInk = Color(0xFFD8E6DF),
                liveDot = Color(0xFF86E0B0),
            )
        } else {
            CottageCapsuleThemeTokens(
                themeId = "contrast",
                isDark = false,
                container = Color(0xFFFFFFFF),
                border = Color(0xFF1D4F3A),
                badgeBg = Color(0xFF1D4F3A),
                badgeInk = Color(0xFFFFFFFF),
                primaryInk = Color(0xFF0E1713),
                secondaryInk = Color(0xFF2D3F36),
                liveDot = Color(0xFF1D4F3A),
            )
        }
        else -> if (preferDark) {
            CottageCapsuleThemeTokens(
                themeId = "courtyard",
                isDark = true,
                container = Color(0xFF162A24),
                border = Color(0xFF2D5346),
                badgeBg = Color(0xFF7FD1A5),
                badgeInk = Color(0xFF092016),
                primaryInk = Color(0xFFF3F7F4),
                secondaryInk = Color(0xFFC0D4CB),
                liveDot = Color(0xFF7FD1A5),
            )
        } else {
            CottageCapsuleThemeTokens(
                themeId = "courtyard",
                isDark = false,
                container = Color(0xFFEAF3EC),
                border = Color(0xFFC3DDD0),
                badgeBg = Color(0xFF2D6A4F),
                badgeInk = Color(0xFFFFFFFF),
                primaryInk = Color(0xFF1B2821),
                secondaryInk = Color(0xFF40544A),
                liveDot = Color(0xFF2D6A4F),
            )
        }
    }

    /**
     * Resolves an active Cottage schedule capsule from [presence], strictly honoring
     * `CottageScheduleItem.status`, midnight rollover, end-time expiration, and offline staleness.
     * Returns `null` when [enabled] is `false` or when no valid active schedule/activity exists.
     */
    fun resolveFromPresence(
        presence: CompanionPresence,
        enabled: Boolean = true,
        accentPalette: AccentPalettePreset = AccentPalettePreset.BOTANICAL_JADE,
        isDark: Boolean = false,
        nowEpochMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        isOnline: Boolean = true,
    ): CottageScheduleCapsuleState? {
        if (!enabled) return null

        val canonicalTheme = resolveCanonicalThemeId(
            cottageThemeHint = presence.cottageTheme,
            accentPalette = accentPalette,
            isDark = isDark,
        )
        val effectiveZone = runCatching {
            presence.timezone.trim().takeIf { it.isNotEmpty() }?.let(ZoneId::of)
        }.getOrNull() ?: zoneId
        val todayIso = Instant.ofEpochMilli(nowEpochMs).atZone(effectiveZone).toLocalDate().toString()
        val explicitPresenceDateIso = resolvePresenceDateIso(presence, effectiveZone)
        val scheduleDateIso = explicitPresenceDateIso ?: todayIso
        val updatedAtMs = if (presence.updatedAt > 0.0) (presence.updatedAt * 1000.0).toLong() else 0L

        val item = presence.currentSchedule
        val structuredStatus = item?.status?.trim()?.lowercase().orEmpty()
        val structuredIsTerminal = item != null && structuredStatus in TERMINAL_SCHEDULE_STATUSES
        val structuredTitle = item?.title?.trim().orEmpty()
        if (structuredTitle.isNotEmpty() && !structuredIsTerminal) {
            val range = item!!.timeRange.trim().ifBlank {
                val start = item.startTime.trim()
                val end = item.endTime.trim()
                when {
                    start.isNotBlank() && end.isNotBlank() -> "$start–$end"
                    start.isNotBlank() -> start
                    else -> presence.scheduleTimeRange.trim()
                }
            }
            val endEpochMs = computeScheduleEndEpochMs(
                timeRange = range,
                startTime = item.startTime,
                endTime = item.endTime,
                dateIso = scheduleDateIso,
                zoneId = effectiveZone,
            )
            if (isScheduleExpired(
                    explicitDateIso = explicitPresenceDateIso,
                    todayIso = todayIso,
                    endEpochMs = endEpochMs,
                    updatedAtMs = updatedAtMs,
                    nowEpochMs = nowEpochMs,
                    isOnline = isOnline,
                )
            ) {
                return null
            }
            val completed = item.completedCount ?: presence.scheduleCompletedCount
            val total = item.totalCount ?: presence.scheduleTotalCount
            val normalizedStatus = if (structuredStatus in UPCOMING_SCHEDULE_STATUSES) "upcoming" else "ongoing"
            return CottageScheduleCapsuleState(
                title = structuredTitle,
                timeRange = range,
                room = item.room.trim().ifBlank { presence.room.trim() },
                progressLabel = formatProgressLabel(completed, total),
                canonicalThemeId = canonicalTheme,
                isExplicitSchedule = true,
                status = normalizedStatus,
                badgeLabel = CottageScheduleCapsuleState.resolveBadgeLabel(true, normalizedStatus),
                dateIso = scheduleDateIso,
                endEpochMs = endEpochMs,
            )
        }

        val flatTitle = presence.scheduleTitle.trim()
        if (flatTitle.isNotEmpty() && !structuredIsTerminal) {
            val range = presence.scheduleTimeRange.trim()
            val endEpochMs = computeScheduleEndEpochMs(
                timeRange = range,
                startTime = "",
                endTime = "",
                dateIso = scheduleDateIso,
                zoneId = effectiveZone,
            )
            if (isScheduleExpired(
                    explicitDateIso = explicitPresenceDateIso,
                    todayIso = todayIso,
                    endEpochMs = endEpochMs,
                    updatedAtMs = updatedAtMs,
                    nowEpochMs = nowEpochMs,
                    isOnline = isOnline,
                )
            ) {
                return null
            }
            return CottageScheduleCapsuleState(
                title = flatTitle,
                timeRange = range,
                room = presence.room.trim(),
                progressLabel = formatProgressLabel(
                    presence.scheduleCompletedCount,
                    presence.scheduleTotalCount,
                ),
                canonicalThemeId = canonicalTheme,
                isExplicitSchedule = true,
                status = "ongoing",
                badgeLabel = CottageScheduleCapsuleState.resolveBadgeLabel(true, "ongoing"),
                dateIso = scheduleDateIso,
                endEpochMs = endEpochMs,
            )
        }

        // Graceful fallback for gateways that only populate `activity` & `room` (never shown as "进行中")
        if (!isOnline && explicitPresenceDateIso != null && explicitPresenceDateIso != todayIso) {
            return null
        }
        val fallbackActivity = presence.activity.trim()
        if (fallbackActivity.isNotEmpty() && fallbackActivity !in GENERIC_PLACEHOLDER_ACTIVITIES) {
            return CottageScheduleCapsuleState(
                title = fallbackActivity,
                timeRange = presence.localTimeDisplay.trim(),
                room = presence.room.trim(),
                progressLabel = "",
                canonicalThemeId = canonicalTheme,
                isExplicitSchedule = false,
                status = "",
                badgeLabel = "此刻",
                dateIso = scheduleDateIso,
                endEpochMs = null,
            )
        }
        return null
    }

    internal fun resolvePresenceDateIso(presence: CompanionPresence, zoneId: ZoneId): String? {
        val isoPrefix = ISO_DATE_PREFIX_REGEX.find(presence.localTimeIso.trim())?.groupValues?.getOrNull(1)
        if (!isoPrefix.isNullOrBlank() && runCatching { LocalDate.parse(isoPrefix) }.isSuccess) {
            return isoPrefix
        }
        if (presence.updatedAt > 0.0) {
            val epochMs = (presence.updatedAt * 1000.0).toLong()
            return runCatching {
                Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate().toString()
            }.getOrNull()
        }
        return null
    }

    internal fun computeScheduleEndEpochMs(
        timeRange: String,
        startTime: String = "",
        endTime: String = "",
        dateIso: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val baseDate = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return null
        val rangeTimes = TIME_HH_MM_REGEX.findAll(timeRange).mapNotNull(::parseLocalTime).toList()
        val parsedStart = parseLocalTimeString(startTime) ?: rangeTimes.firstOrNull()
        val parsedEnd = parseLocalTimeString(endTime)
            ?: rangeTimes.takeIf { it.size >= 2 }?.last()
            ?: return null
        val endDate = if (parsedStart != null && !parsedEnd.isAfter(parsedStart)) {
            baseDate.plusDays(1)
        } else {
            baseDate
        }
        return endDate.atTime(parsedEnd).atZone(zoneId).toInstant().toEpochMilli()
    }

    private fun parseLocalTimeString(raw: String): LocalTime? {
        val match = TIME_HH_MM_REGEX.find(raw.trim()) ?: return null
        return parseLocalTime(match)
    }

    private fun parseLocalTime(match: MatchResult): LocalTime? {
        val hour = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
        val minute = match.groupValues.getOrNull(2)?.toIntOrNull() ?: return null
        return runCatching { LocalTime.of(hour, minute) }.getOrNull()
    }

    private fun isScheduleExpired(
        explicitDateIso: String?,
        todayIso: String,
        endEpochMs: Long?,
        updatedAtMs: Long,
        nowEpochMs: Long,
        isOnline: Boolean,
    ): Boolean {
        if (explicitDateIso != null && explicitDateIso != todayIso) {
            if (endEpochMs == null || nowEpochMs >= endEpochMs) return true
        }
        if (!isOnline) {
            if (endEpochMs != null && nowEpochMs >= endEpochMs) return true
            if (endEpochMs == null && updatedAtMs > 0L && (nowEpochMs - updatedAtMs) > OFFLINE_OPEN_SCHEDULE_MAX_AGE_MS) {
                return true
            }
        } else if (updatedAtMs > 0L && endEpochMs != null && nowEpochMs >= endEpochMs + ONLINE_END_GRACE_MS && updatedAtMs < endEpochMs) {
            return true
        }
        return false
    }

    internal fun formatProgressLabel(completed: Int?, total: Int?): String {
        if (total == null || total <= 0) return ""
        val done = (completed ?: 0).coerceIn(0, total)
        return "$done/$total"
    }
}
