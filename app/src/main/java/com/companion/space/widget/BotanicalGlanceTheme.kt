package com.companion.space.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.color.ColorProvider as DayNightColorProvider
import androidx.glance.unit.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.ThemeMode
import com.companion.space.tile.MomentSnapTileService
import com.companion.space.ui.theme.AtmosphereWeatherKind
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.CottageScheduleCapsuleResolver
import com.companion.space.ui.theme.classifyAtmosphereWeatherCode
import com.companion.space.ui.theme.classifyAtmosphereWeatherCondition
import kotlin.math.roundToInt

/**
 * Pure JVM-testable day/night color specification for all 3 Glance desktop widgets,
 * derived directly from [BotanicalPalette] (7 curated eye-care palettes + optional dynamic seed)
 * with zero hardcoded legacy mint hex literals.
 */
data class GlanceColorPair(
    val day: Color,
    val night: Color,
) {
    fun toColorProvider(themeMode: ThemeMode = ThemeMode.SYSTEM): ColorProvider = when (themeMode) {
        ThemeMode.LIGHT -> DayNightColorProvider(day = day, night = day)
        ThemeMode.DARK -> DayNightColorProvider(day = night, night = night)
        ThemeMode.SYSTEM, ThemeMode.ATMOSPHERE_AUTO -> DayNightColorProvider(day = day, night = night)
    }
}

data class BotanicalGlanceColorSpec(
    val preset: AccentPalettePreset,
    val themeMode: ThemeMode,
    val background: GlanceColorPair,
    val card: GlanceColorPair,
    val pill: GlanceColorPair,
    val accentBg: GlanceColorPair,
    val accentOnBg: GlanceColorPair,
    val primaryInk: GlanceColorPair,
    val secondaryInk: GlanceColorPair,
    val accentInk: GlanceColorPair,
) {
    fun toPalette(): BotanicalGlancePalette = BotanicalGlancePalette(
        themeMode = themeMode,
        bgColor = background.toColorProvider(themeMode),
        cardColor = card.toColorProvider(themeMode),
        pillBg = pill.toColorProvider(themeMode),
        accentBg = accentBg.toColorProvider(themeMode),
        accentOnBg = accentOnBg.toColorProvider(themeMode),
        primaryInk = primaryInk.toColorProvider(themeMode),
        secondaryInk = secondaryInk.toColorProvider(themeMode),
        accentInk = accentInk.toColorProvider(themeMode),
    )
}

data class BotanicalGlancePalette(
    val themeMode: ThemeMode,
    val bgColor: ColorProvider,
    val cardColor: ColorProvider,
    val pillBg: ColorProvider,
    val accentBg: ColorProvider,
    val accentOnBg: ColorProvider,
    val primaryInk: ColorProvider,
    val secondaryInk: ColorProvider,
    val accentInk: ColorProvider,
)

data class WidgetScheduleCapsulePalette(
    val canonicalDayTheme: String,
    val canonicalNightTheme: String,
    val containerBg: ColorProvider,
    val badgeBg: ColorProvider,
    val badgeInk: ColorProvider,
    val primaryInk: ColorProvider,
    val secondaryInk: ColorProvider,
)

data class WidgetQuickActionSpec(
    val label: String,
    val quickAction: String,
    val targetRoute: String,
)

/**
 * Shared pure-Kotlin action routing resolver for Glance desktop widgets so pure companion mode
 * NEVER renders a dead "陪伴地图" button and instead opens the Notebook ("写手记").
 */
object WidgetActionRouting {
    const val EXTRA_TARGET_ROUTE = "companion_target_route"
    const val ACTION_OPEN_MOMENT = MomentSnapTileService.ACTION_OPEN_MOMENT_SNAP
    const val ACTION_OPEN_CALL = "open_call"
    const val ACTION_OPEN_NOTEBOOK = "open_notebook"
    const val ACTION_OPEN_MAP = "open_map"
    const val ACTION_OPEN_POSTCARD = "open_postcard"

    const val ROUTE_HOME = "home"
    const val ROUTE_MOMENT = "moment"
    const val ROUTE_CALL = "call"
    const val ROUTE_NOTEBOOK = "notebook"
    const val ROUTE_MAP = "map"
    const val ROUTE_POSTCARD = "postcard"

    fun resolvePostcardPrimaryAction(mapEnabled: Boolean): WidgetQuickActionSpec = if (mapEnabled) {
        WidgetQuickActionSpec(
            label = "飞掠足迹",
            quickAction = ACTION_OPEN_POSTCARD,
            targetRoute = ROUTE_POSTCARD,
        )
    } else {
        WidgetQuickActionSpec(
            label = "翻看时光",
            quickAction = ACTION_OPEN_NOTEBOOK,
            targetRoute = ROUTE_NOTEBOOK,
        )
    }

    fun resolveDashboardThirdAction(mapEnabled: Boolean): WidgetQuickActionSpec = if (mapEnabled) {
        WidgetQuickActionSpec(
            label = "陪伴地图",
            quickAction = ACTION_OPEN_MAP,
            targetRoute = ROUTE_MAP,
        )
    } else {
        WidgetQuickActionSpec(
            label = "写手记",
            quickAction = ACTION_OPEN_NOTEBOOK,
            targetRoute = ROUTE_NOTEBOOK,
        )
    }

    /**
     * Primary tap destination for the Dual-City Sky Widget: opens the live Map directly in 1 tap
     * when map extension is enabled, or Home in Pure Companion mode (zero dead routes).
     */
    fun resolveDualCityPrimaryAction(mapEnabled: Boolean): WidgetQuickActionSpec = if (mapEnabled) {
        WidgetQuickActionSpec(
            label = "直达地图",
            quickAction = ACTION_OPEN_MAP,
            targetRoute = ROUTE_MAP,
        )
    } else {
        WidgetQuickActionSpec(
            label = "打开陪伴",
            quickAction = "",
            targetRoute = ROUTE_HOME,
        )
    }

    fun buildMainActivityIntent(
        context: Context,
        quickAction: String? = null,
        targetRoute: String? = null,
    ): Intent = Intent(Intent.ACTION_MAIN).apply {
        component = ComponentName(context.packageName, "com.companion.space.MainActivity")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (!quickAction.isNullOrBlank()) {
            putExtra(MomentSnapTileService.EXTRA_QUICK_ACTION, quickAction)
        }
        if (!targetRoute.isNullOrBlank()) {
            putExtra(EXTRA_TARGET_ROUTE, targetRoute)
        }
    }
}

/**
 * Resolves WCAG-verified Botanical theme tokens for Jetpack Glance widgets from a
 * [WidgetDisplaySnapshot] (supporting all 7 [AccentPalettePreset] themes, optional dynamic avatar
 * seed color, and [ThemeMode] light/dark/system preferences).
 */
object BotanicalGlanceThemeResolver {

    const val MIN_READABLE_FONT_SP = 12f

    fun parsePreset(name: String?): AccentPalettePreset {
        val clean = name?.trim().orEmpty()
        if (clean.isBlank()) return AccentPalettePreset.BOTANICAL_JADE
        return AccentPalettePreset.entries.firstOrNull { it.name.equals(clean, ignoreCase = true) }
            ?: AccentPalettePreset.BOTANICAL_JADE
    }

    fun parseThemeMode(name: String?): ThemeMode {
        val clean = name?.trim().orEmpty()
        if (clean.isBlank()) return ThemeMode.SYSTEM
        return ThemeMode.entries.firstOrNull { it.name.equals(clean, ignoreCase = true) }
            ?: ThemeMode.SYSTEM
    }

    fun resolveSpec(snapshot: WidgetDisplaySnapshot): BotanicalGlanceColorSpec = resolveSpec(
        preset = parsePreset(snapshot.accentPaletteName),
        themeMode = when (val mode = parseThemeMode(snapshot.themeModeName)) {
            ThemeMode.ATMOSPHERE_AUTO -> when (snapshot.companionIsNight) {
                true -> ThemeMode.DARK
                false -> ThemeMode.LIGHT
                null -> ThemeMode.SYSTEM
            }
            else -> mode
        },
        dynamicSeedArgb = snapshot.dynamicSeedArgb,
    )

    fun resolveSpec(
        preset: AccentPalettePreset,
        themeMode: ThemeMode = ThemeMode.SYSTEM,
        dynamicSeedArgb: Long? = null,
    ): BotanicalGlanceColorSpec {
        val baseLight = BotanicalPalette.LightColors
        val baseDark = BotanicalPalette.DarkColors

        val (lightAccent, lightOnAccent, lightSoft, darkAccent, darkOnAccent, darkSoft) =
            if (dynamicSeedArgb != null) {
                deriveDynamicSwatch(Color(dynamicSeedArgb.toInt()), baseLight.background, baseDark.background)
            } else {
                val swatch = BotanicalPalette.swatchFor(preset)
                ResolvedSwatch6(
                    lightPrimary = swatch.lightPrimary,
                    lightOnPrimary = swatch.lightOnPrimary,
                    lightSoft = swatch.lightSoft,
                    darkPrimary = swatch.darkPrimary,
                    darkOnPrimary = swatch.darkOnPrimary,
                    darkSoft = swatch.darkSoft,
                )
            }

        // Gently tint paper & dark slate surfaces with the chosen palette so switching themes
        // visibly refreshes the entire desktop widget card without hurting text legibility.
        val dayBg = blend(baseLight.background, lightSoft, 0.45f)
        val dayCard = blend(Color.White, lightSoft, 0.58f)
        val dayPill = blend(lightSoft, lightAccent, 0.10f)

        val nightBg = blend(baseDark.background, darkSoft, 0.32f)
        val nightCard = blend(baseDark.surfaceElevated, darkSoft, 0.48f)
        val nightPill = blend(darkSoft, darkAccent, 0.14f)

        val daySurfaces = listOf(dayBg, dayCard, dayPill)
        val nightSurfaces = listOf(nightBg, nightCard, nightPill)
        fun ink(day: Color, night: Color) = GlanceColorPair(
            day = BotanicalPalette.readableInk(day, Color.Black, daySurfaces),
            night = BotanicalPalette.readableInk(night, Color.White, nightSurfaces),
        )

        return BotanicalGlanceColorSpec(
            preset = preset,
            themeMode = themeMode,
            background = GlanceColorPair(day = dayBg, night = nightBg),
            card = GlanceColorPair(day = dayCard, night = nightCard),
            pill = GlanceColorPair(day = dayPill, night = nightPill),
            accentBg = GlanceColorPair(day = lightAccent, night = darkAccent),
            accentOnBg = GlanceColorPair(day = lightOnAccent, night = darkOnAccent),
            primaryInk = ink(baseLight.textPrimary, baseDark.textPrimary),
            secondaryInk = ink(baseLight.textSecondary, baseDark.textSecondary),
            accentInk = ink(lightAccent, darkAccent),
        )
    }

    /**
     * Resolves 6-canonical-theme aligned capsule tokens (`courtyard` / `dawn` / `dusk` /
     * `night` / `walnut` / `contrast`) for the 4x4 widget's Cottage ongoing schedule capsule.
     */
    fun resolveScheduleCapsulePalette(
        snapshot: WidgetDisplaySnapshot,
        resolvedThemeMode: ThemeMode = parseThemeMode(snapshot.themeModeName),
    ): WidgetScheduleCapsulePalette {
        val preset = parsePreset(snapshot.accentPaletteName)
        val hint = snapshot.cottageCanonicalTheme.trim().takeIf { it.isNotBlank() }
        val dayThemeId = CottageScheduleCapsuleResolver.resolveCanonicalThemeId(
            cottageThemeHint = hint?.takeUnless { it == "night" || it == "walnut" },
            accentPalette = preset,
            isDark = false,
        )
        val nightThemeId = CottageScheduleCapsuleResolver.resolveCanonicalThemeId(
            cottageThemeHint = hint?.takeIf { it == "night" || it == "walnut" || it == "contrast" },
            accentPalette = preset,
            isDark = true,
        )
        val dayTokens = CottageScheduleCapsuleResolver.tokensForCanonicalTheme(dayThemeId, preferDark = false)
        val nightTokens = CottageScheduleCapsuleResolver.tokensForCanonicalTheme(nightThemeId, preferDark = true)
        return WidgetScheduleCapsulePalette(
            canonicalDayTheme = dayThemeId,
            canonicalNightTheme = nightThemeId,
            containerBg = GlanceColorPair(dayTokens.container, nightTokens.container).toColorProvider(resolvedThemeMode),
            badgeBg = GlanceColorPair(dayTokens.badgeBg, nightTokens.badgeBg).toColorProvider(resolvedThemeMode),
            badgeInk = GlanceColorPair(dayTokens.badgeInk, nightTokens.badgeInk).toColorProvider(resolvedThemeMode),
            primaryInk = GlanceColorPair(dayTokens.primaryInk, nightTokens.primaryInk).toColorProvider(resolvedThemeMode),
            secondaryInk = GlanceColorPair(dayTokens.secondaryInk, nightTokens.secondaryInk).toColorProvider(resolvedThemeMode),
        )
    }

    private data class ResolvedSwatch6(
        val lightPrimary: Color,
        val lightOnPrimary: Color,
        val lightSoft: Color,
        val darkPrimary: Color,
        val darkOnPrimary: Color,
        val darkSoft: Color,
    )

    private fun deriveDynamicSwatch(
        seed: Color,
        lightBackdrop: Color,
        darkBackdrop: Color,
    ): ResolvedSwatch6 {
        // Darken seed iteratively until contrast against light surface is >= 4.5:1
        var lightPrimary = seed.copy(alpha = 1f)
        repeat(16) {
            if (BotanicalPalette.contrastRatio(lightPrimary, lightBackdrop) >= 4.6) return@repeat
            lightPrimary = blend(lightPrimary, Color(0xFF141A18), 0.14f)
        }
        val lightOnPrimary = if (BotanicalPalette.contrastRatio(Color.White, lightPrimary) >= 4.5) {
            Color.White
        } else {
            Color(0xFF111916)
        }
        val lightSoft = blend(Color.White, lightPrimary, 0.12f)

        // Lighten seed iteratively until contrast against dark surface is >= 4.5:1
        var darkPrimary = seed.copy(alpha = 1f)
        repeat(16) {
            if (BotanicalPalette.contrastRatio(darkPrimary, darkBackdrop) >= 5.2) return@repeat
            darkPrimary = blend(darkPrimary, Color(0xFFF3F7F5), 0.16f)
        }
        val darkOnPrimary = if (BotanicalPalette.contrastRatio(Color(0xFF0A1612), darkPrimary) >= 4.5) {
            Color(0xFF0A1612)
        } else {
            Color.White
        }
        val darkSoft = blend(darkBackdrop, darkPrimary, 0.18f)

        return ResolvedSwatch6(
            lightPrimary = lightPrimary,
            lightOnPrimary = lightOnPrimary,
            lightSoft = lightSoft,
            darkPrimary = darkPrimary,
            darkOnPrimary = darkOnPrimary,
            darkSoft = darkSoft,
        )
    }

    private fun blend(base: Color, overlay: Color, ratio: Float): Color {
        val t = ratio.coerceIn(0f, 1f)
        return overlay.copy(alpha = t).compositeOver(base.copy(alpha = 1f))
    }
}

/**
 * Storybook atmospheric sky tone classification for the Dual-City Sky Glance Widget.
 * Every sky tile guarantees WCAG AA (`>= 4.5:1`) contrast for primary & secondary ink.
 */
enum class DualCitySkyMood(
    val glyph: String,
    val label: String,
    val daySurface: Color,
    val nightSurface: Color,
    val dayInk: Color,
    val nightInk: Color,
) {
    DAWN(
        glyph = "🌅",
        label = "晨曦",
        daySurface = Color(0xFFFFEFE2),
        nightSurface = Color(0xFF2B2428),
        dayInk = Color(0xFF422618),
        nightInk = Color(0xFFFBE7D8),
    ),
    DAY_CLEAR(
        glyph = "☀️",
        label = "晴空",
        daySurface = Color(0xFFEAF4FB),
        nightSurface = Color(0xFF1F2D3A),
        dayInk = Color(0xFF16324A),
        nightInk = Color(0xFFE6F2FC),
    ),
    DUSK(
        glyph = "🌇",
        label = "暮色",
        daySurface = Color(0xFFFDEAE2),
        nightSurface = Color(0xFF33222A),
        dayInk = Color(0xFF4A2029),
        nightInk = Color(0xFFFCE2DC),
    ),
    NIGHT_STAR(
        glyph = "🌙",
        label = "星夜",
        daySurface = Color(0xFFE6EBF7),
        nightSurface = Color(0xFF1B2336),
        dayInk = Color(0xFF192544),
        nightInk = Color(0xFFE8EEFB),
    ),
    CLOUDY(
        glyph = "☁️",
        label = "微云",
        daySurface = Color(0xFFEDF1F4),
        nightSurface = Color(0xFF232B33),
        dayInk = Color(0xFF202B36),
        nightInk = Color(0xFFE8EEF2),
    ),
    RAIN(
        glyph = "🌧️",
        label = "细雨",
        daySurface = Color(0xFFE6F0F5),
        nightSurface = Color(0xFF1C2933),
        dayInk = Color(0xFF173042),
        nightInk = Color(0xFFE3F0F7),
    ),
    SNOW(
        glyph = "❄️",
        label = "落雪",
        daySurface = Color(0xFFEFF5FA),
        nightSurface = Color(0xFF23303B),
        dayInk = Color(0xFF183146),
        nightInk = Color(0xFFF0F6FB),
    );

    fun toSurfaceProvider(themeMode: ThemeMode): ColorProvider =
        GlanceColorPair(day = daySurface, night = nightSurface).toColorProvider(themeMode)

    fun toInkProvider(themeMode: ThemeMode): ColorProvider =
        GlanceColorPair(day = dayInk, night = nightInk).toColorProvider(themeMode)
}

object DualCitySkyResolver {

    /**
     * Resolves atmospheric sky mood from weather condition/label, night flag, and optional `HH:mm` clock.
     */
    fun resolveSkyMood(
        condition: String,
        @Suppress("UNUSED_PARAMETER") label: String,
        isNight: Boolean,
        localTimeHhMm: String = "",
        weatherCode: Int? = null,
    ): DualCitySkyMood {
        val weatherKind = if (weatherCode != null) {
            classifyAtmosphereWeatherCode(weatherCode)
        } else {
            classifyAtmosphereWeatherCondition(condition = condition)
        }
        when (weatherKind) {
            AtmosphereWeatherKind.SNOW -> return DualCitySkyMood.SNOW
            AtmosphereWeatherKind.RAIN, AtmosphereWeatherKind.HEAVY_RAIN_STORM -> return DualCitySkyMood.RAIN
            AtmosphereWeatherKind.CLOUDY_OVERCAST, AtmosphereWeatherKind.FOG_HAZE -> return DualCitySkyMood.CLOUDY
            AtmosphereWeatherKind.CLEAR_SUNNY -> Unit
        }
        val hour = parseHourOrNull(localTimeHhMm)
        if (hour != null) {
            if (hour in 5..7) return DualCitySkyMood.DAWN
            if (hour in 17..19) return DualCitySkyMood.DUSK
            if (hour >= 20 || hour <= 4) return DualCitySkyMood.NIGHT_STAR
        }
        return if (isNight) DualCitySkyMood.NIGHT_STAR else DualCitySkyMood.DAY_CLEAR
    }

    internal fun parseHourOrNull(rawTime: String): Int? {
        val clean = rawTime.trim()
        if (clean.isEmpty()) return null
        val match = Regex("""\b(\d{1,2}):\d{2}\b""").find(clean) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        return if (hour in 0..23) hour else null
    }
}

/**
 * Unified Botanical theme wrapper for all 3 Jetpack Glance desktop widgets.
 */
@Composable
fun BotanicalGlanceTheme(
    snapshot: WidgetDisplaySnapshot,
    content: @Composable (BotanicalGlancePalette) -> Unit,
) {
    val palette = BotanicalGlanceThemeResolver.resolveSpec(snapshot).toPalette()
    GlanceTheme {
        content(palette)
    }
}

/**
 * Compact rounded partner portrait badge for Glance widgets, gracefully falling back to
 * the companion mood emoji / botanical emblem when unpaired or no local portrait is cached yet.
 */
@Composable
fun WidgetAvatarBadge(
    avatarBitmap: Bitmap?,
    moodEmoji: String,
    roleName: String,
    palette: BotanicalGlancePalette,
    sizeDp: Dp = 36.dp,
) {
    val corner = (sizeDp.value / 2f).roundToInt().dp
    if (avatarBitmap != null && !avatarBitmap.isRecycled) {
        Box(
            modifier = GlanceModifier
                .size(sizeDp)
                .background(palette.pillBg)
                .cornerRadius(corner),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(avatarBitmap),
                contentDescription = roleName,
                contentScale = ContentScale.Crop,
                modifier = GlanceModifier
                    .size(sizeDp)
                    .cornerRadius(corner),
            )
        }
    } else {
        val glyph = moodEmoji.trim().ifBlank { "🌿" }
        Box(
            modifier = GlanceModifier
                .size(sizeDp)
                .background(palette.pillBg)
                .cornerRadius(corner),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = glyph,
                style = TextStyle(
                    color = palette.accentInk,
                    fontSize = if (sizeDp >= 40.dp) 18.sp else 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }
}
