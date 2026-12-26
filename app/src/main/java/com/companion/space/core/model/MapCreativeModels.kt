package com.companion.space.core.model

import androidx.compose.runtime.Immutable
import com.companion.space.ui.theme.AtmosphereWeatherKind
import com.companion.space.ui.theme.classifyAtmosphereWeather
import com.companion.space.ui.theme.classifyAtmosphereWeatherCode
import com.companion.space.ui.theme.classifyAtmosphereWeatherCondition
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalTime
import kotlin.math.abs

/**
 * Decision 4 #1: Three lightweight tactile micro-interactions inside「推窗见她」
 * that record a 2-hour CEP v2 `afterglow.record` so the companion naturally remembers them in chat.
 */
enum class WindowMicroInteraction(
    val wireKey: String,
    val label: String,
    val emoji: String,
    val defaultFeedback: String,
) {
    WARM_DRINK(
        wireKey = "warm_drink",
        label = "递热饮",
        emoji = "☕",
        defaultFeedback = "已把一杯温热饮品轻轻放到桌角，余韵已记入陪伴记忆",
    ),
    GENTLE_NUDGE(
        wireKey = "gentle_nudge",
        label = "轻轻碰她",
        emoji = "🫧",
        defaultFeedback = "轻轻碰了碰她的衣袖，这份温柔余韵会在接下来的聊天里延续",
    ),
    SEND_MOMENT(
        wireKey = "send_moment",
        label = "寄此刻",
        emoji = "📮",
        defaultFeedback = "已把这一刻的心情寄进她的窗边，余韵已同步",
    ),
}

/**
 * Decision 4 #2: Single tour landmark unlocked progressively by real daily walking steps
 * (0 new permissions, 100% reusing existing Health Connect / hardware step counter).
 */
@Immutable
@Serializable
data class TourFogMilestone(
    val id: String = "",
    val name: String = "",
    val city: String = "",
    @SerialName("required_steps") val requiredSteps: Int = 1000,
    val emoji: String = "🎵",
    val teaser: String = "",
    val unlocked: Boolean = false,
)

@Immutable
@Serializable
data class TourFogProgressSummary(
    val currentSteps: Int,
    val milestones: List<TourFogMilestone>,
    val unlockedCount: Int,
    val nextMilestone: TourFogMilestone?,
    val progressToNext: Float, // 0f..1f
    val remainingStepsToNext: Int,
    val isCumulative: Boolean = false,
    val todaySteps: Int? = null,
) {
    val percentToNext: Int
        get() = (progressToNext * 100f).toInt().coerceIn(0, 100)

    val allUnlocked: Boolean
        get() = nextMilestone == null && milestones.isNotEmpty()
}

object TourFogProgressCalculator {

    val DEFAULT_MILESTONES: List<TourFogMilestone> = listOf(
        TourFogMilestone(
            id = "vienna_apartment_lane",
            name = "石板街转角",
            city = "维也纳",
            requiredSteps = 1_000,
            emoji = "🌿",
            teaser = "清晨微风穿过梧桐与老石板路",
        ),
        TourFogMilestone(
            id = "cafe_central",
            name = "中央咖啡馆",
            city = "维也纳",
            requiredSteps = 3_000,
            emoji = "☕",
            teaser = "靠窗的暖灯木桌与刚端上的热茶",
        ),
        TourFogMilestone(
            id = "musikverein",
            name = "金色大厅",
            city = "维也纳",
            requiredSteps = 6_000,
            emoji = "🎹",
            teaser = "午后彩排间里流淌的钢琴余音",
        ),
        TourFogMilestone(
            id = "schonbrunn_gardens",
            name = "美泉宫长廊",
            city = "维也纳",
            requiredSteps = 10_000,
            emoji = "🏛️",
            teaser = "黄昏漫步与明信片邮筒",
        ),
        TourFogMilestone(
            id = "salzburg_festspielhaus",
            name = "萨尔茨堡节日大厅",
            city = "萨尔茨堡",
            requiredSteps = 15_000,
            emoji = "🎻",
            teaser = "拨开巡演迷雾，解锁专属演出纪念卡",
        ),
        TourFogMilestone(
            id = "philharmonie_paris",
            name = "巴黎爱乐大厅",
            city = "巴黎",
            requiredSteps = 25_000,
            emoji = "✨",
            teaser = "巡演收官安可与星空明信片",
        ),
    )

    fun compute(
        steps: Int?,
        serverMilestones: List<TourFogMilestone> = emptyList(),
        isCumulative: Boolean = false,
        todaySteps: Int? = null,
    ): TourFogProgressSummary {
        val safeSteps = (steps ?: 0).coerceAtLeast(0)
        val rawList = serverMilestones.ifEmpty { DEFAULT_MILESTONES }
            .sortedBy { it.requiredSteps }
        val evaluated = rawList.map { stop ->
            stop.copy(unlocked = stop.unlocked || safeSteps >= stop.requiredSteps)
        }
        val unlockedCount = evaluated.count { it.unlocked }
        val next = evaluated.firstOrNull { !it.unlocked }
        val prevThreshold = evaluated.lastOrNull { it.unlocked }?.requiredSteps ?: 0
        val progress = if (next == null) {
            1f
        } else {
            val span = (next.requiredSteps - prevThreshold).coerceAtLeast(1)
            ((safeSteps - prevThreshold).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        }
        val remaining = if (next == null) 0 else (next.requiredSteps - safeSteps).coerceAtLeast(0)
        return TourFogProgressSummary(
            currentSteps = safeSteps,
            milestones = evaluated,
            unlockedCount = unlockedCount,
            nextMilestone = next,
            progressToNext = progress,
            remainingStepsToNext = remaining,
            isCumulative = isCumulative,
            todaySteps = todaySteps,
        )
    }
}

/**
 * Decision 4 #3: Objective dual-city weather & homecoming resonance detector (zero wordlists!).
 */
@Immutable
@Serializable
data class DualCityResonanceBadge(
    val kind: String, // co_snow | co_rain | temp_gap | homecoming_light
    val emoji: String,
    val label: String,
) {
    val compactText: String get() = "$emoji $label"

    val isWeatherResonance: Boolean
        get() = kind in setOf("co_rain", "co_snow", "temp_gap")

    val isHomecomingLight: Boolean
        get() = kind in setOf("homecoming_light", "porch_light")
}

object DualCityResonanceResolver {

    fun resolveWeatherResonance(
        userWeatherCode: Int?,
        userWeatherCondition: String = "",
        userTempC: Double? = null,
        companionWeather: CompanionWeather,
    ): DualCityResonanceBadge? {
        val compKind = classifyAtmosphereWeather(companionWeather)
        val userKind = when {
            userWeatherCode != null -> classifyAtmosphereWeatherCode(userWeatherCode)
            userWeatherCondition.isNotBlank() -> classifyAtmosphereWeatherCondition(userWeatherCondition)
            else -> null
        }

        if (userKind != null) {
            val bothSnow = userKind == AtmosphereWeatherKind.SNOW && compKind == AtmosphereWeatherKind.SNOW
            if (bothSnow) {
                return DualCityResonanceBadge(
                    kind = "co_snow",
                    emoji = "❄️",
                    label = "两城共雪 · 隔空赏雪",
                )
            }
            val rainKinds = setOf(AtmosphereWeatherKind.RAIN, AtmosphereWeatherKind.HEAVY_RAIN_STORM)
            if (userKind in rainKinds && compKind in rainKinds) {
                return DualCityResonanceBadge(
                    kind = "co_rain",
                    emoji = "🌧️",
                    label = "两城共雨 · 同撑一伞",
                )
            }
        }

        val cTemp = companionWeather.temperatureC
        if (userTempC != null && cTemp != null) {
            val delta = abs(cTemp - userTempC).toInt()
            if (delta >= 15) {
                return DualCityResonanceBadge(
                    kind = "temp_gap",
                    emoji = "🌡️",
                    label = "温差 ${delta}°C · 添减衣物",
                )
            }
        }
        return null
    }

    /**
     * Objective homecoming light detection: triggers when returning from travel or arriving on
     * home Wi-Fi during evening/late-night hours (20:00–05:00).
     */
    fun resolveHomecomingLight(
        travelPhase: String = "",
        isActivelyTraveling: Boolean = false,
        wifiAnchor: String? = null,
        localHour: Int = LocalTime.now().hour,
    ): DualCityResonanceBadge? {
        val cleanPhase = travelPhase.trim().lowercase()
        val isLateNight = localHour >= 20 || localHour < 5
        val isHomeWifi = wifiAnchor?.trim()?.equals("home", ignoreCase = true) == true
        val returningOrArrived = cleanPhase == "arrived" ||
            (isActivelyTraveling && isLateNight) ||
            (isHomeWifi && isLateNight)
        if (!returningOrArrived) return null
        return DualCityResonanceBadge(
            kind = "homecoming_light",
            emoji = "🕯️",
            label = "玄关暖灯已亮 · 等你到家",
        )
    }
}

/**
 * Decision 4 #4: Unified Polaroid audio postcard item shown in「时光手记」and 4x2 Polaroid widget.
 */
@Immutable
@Serializable
data class PostcardMemoryItem(
    val id: String = "",
    @SerialName("pin_id") val pinId: String = "",
    val title: String = "",
    val caption: String = "",
    val city: String = "",
    @SerialName("location_label") val locationLabel: String = "",
    @SerialName("weather_label") val weatherLabel: String = "",
    @SerialName("image_url") val imageUrl: String = "",
    @SerialName("audio_url") val audioUrl: String = "",
    @SerialName("created_at_ms") val createdAtMs: Long = 0L,
    val kind: String = "photo", // photo | voice | postcard | text
    @SerialName("pinned_to_map") val pinnedToMap: Boolean = false,
)

/**
 * Decision 4 #5: Lightweight 3-5 step micro-story arc replacing repetitive static map templates.
 */
@Immutable
@Serializable
data class MapStoryChapter(
    val index: Int = 0,
    val title: String = "",
    val placeName: String = "",
    val vignette: String = "",
    val completed: Boolean = false,
    val current: Boolean = false,
)

@Immutable
@Serializable
data class MapStoryArc(
    @SerialName("arc_id") val arcId: String = "",
    val title: String = "",
    val subtitle: String = "",
    @SerialName("current_index") val currentIndex: Int = 0,
    val chapters: List<MapStoryChapter> = emptyList(),
)

object MapStoryArcResolver {
    /**
     * Resolves an authoritative server-provided [MapStoryArc] when it has at least one chapter.
     * Never fabricates boilerplate local arcs when the server has no active story arc.
     */
    fun resolve(serverArc: MapStoryArc?): MapStoryArc? =
        serverArc?.takeIf { it.chapters.isNotEmpty() }

    fun resolveOrFallback(
        serverArc: MapStoryArc?,
        @Suppress("UNUSED_PARAMETER") scene: MapSceneState? = null,
        @Suppress("UNUSED_PARAMETER") presence: CompanionPresence? = null,
    ): MapStoryArc? = resolve(serverArc)
}

/**
 * Response snapshot for `GET /map/api/window/now` (#72 light-first atmospheric window).
 */
@Immutable
data class MapWindowNowSnapshot(
    val scene: MapSceneState? = null,
    val storyArc: MapStoryArc? = null,
    val resonanceBadge: DualCityResonanceBadge? = null,
    val porchLightOn: Boolean = false,
    val stepFogProgress: TourFogProgressSummary? = null,
    val recentPostcards: List<PostcardMemoryItem> = emptyList(),
    val unclaimedLegacyCount: Int = 0,
    val userCity: String = "",
    val userWeatherTempC: Double? = null,
    val userWeatherCode: Int? = null,
    val userWeatherLabel: String = "",
)

/**
 * Pure JVM-testable selector feeding HomeScreen & HealthQuickSheet with authoritative server
 * cumulative `step_fog`, `dual_city_resonance` (including `porch_light_on`), and structured
 * dual-city weather — zero notification keyword guessing and zero midnight step-progress resets.
 */
object HomeResonanceSelector {

    fun resolveTourFogProgress(
        effectiveMapEnabled: Boolean,
        healthConnectEnabled: Boolean,
        mapSceneState: MapSceneState?,
        localTodaySteps: Int?,
    ): TourFogProgressSummary? {
        if (!effectiveMapEnabled) return null
        mapSceneState?.stepFogProgress?.let { serverFog ->
            return serverFog
        }
        return if (healthConnectEnabled) {
            TourFogProgressCalculator.compute(localTodaySteps)
        } else {
            null
        }
    }

    fun resolveWeatherResonance(
        mapSceneState: MapSceneState?,
        companionWeather: CompanionWeather,
    ): DualCityResonanceBadge? {
        val serverBadge = mapSceneState?.dualCityResonance
        if (serverBadge != null && serverBadge.isWeatherResonance) {
            return serverBadge
        }
        val scene = mapSceneState ?: return null
        if (scene.userWeatherCode == null && scene.userWeatherTempC == null && scene.userWeatherLabel.isBlank()) {
            return null
        }
        return DualCityResonanceResolver.resolveWeatherResonance(
            userWeatherCode = scene.userWeatherCode,
            userWeatherCondition = scene.userWeatherLabel,
            userTempC = scene.userWeatherTempC,
            companionWeather = companionWeather,
        )
    }

    fun resolveHomecomingBadge(
        mapSceneState: MapSceneState?,
        travelPhase: String = "",
        isActivelyTraveling: Boolean = false,
        wifiAnchor: String? = null,
        localHour: Int = LocalTime.now().hour,
    ): DualCityResonanceBadge? {
        val serverBadge = mapSceneState?.dualCityResonance
        if (serverBadge != null && serverBadge.isHomecomingLight) {
            return serverBadge
        }
        if (mapSceneState?.porchLightOn == true) {
            return DualCityResonanceBadge(
                kind = "homecoming_light",
                emoji = "🕯️",
                label = "玄关暖灯已亮 · 等你到家",
            )
        }
        return DualCityResonanceResolver.resolveHomecomingLight(
            travelPhase = travelPhase,
            isActivelyTraveling = isActivelyTraveling,
            wifiAnchor = wifiAnchor,
            localHour = localHour,
        )
    }
}

/**
 * ETag-cached 4×2 Polaroid widget response for `GET /map/api/postcards/widget` (#72).
 */
@Immutable
data class MapPostcardWidgetPayload(
    val roleName: String = "",
    val worldName: String = "",
    val headline: String = "",
    val placeName: String = "",
    val city: String = "",
    val weatherLabel: String = "",
    val porchLightOn: Boolean = false,
    val featuredCard: PostcardMemoryItem? = null,
    val recentCards: List<PostcardMemoryItem> = emptyList(),
    val total: Int = 0,
    val unclaimedLegacyCount: Int = 0,
    val etag: String = "",
)
