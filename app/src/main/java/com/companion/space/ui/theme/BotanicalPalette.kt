package com.companion.space.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.companion.space.core.model.AccentPalettePreset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Botanical Warm Paper (Light) & Deep Emerald Slate (Dark) design tokens
 * with 7 curated WCAG-verified accent palettes and strictly OPAQUE default card fills
 * (optional subtle frosted translucency only when user enables frostedDepth > 0f).
 */
@Immutable
data class BotanicalColors(
    val isDark: Boolean,
    val background: Color,
    val backgroundAccent: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val frostedCard: Color,
    val frostedCardStrong: Color,
    val hairlineRim: Color,
    val specularRimTop: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accentPrimary: Color,
    val accentOnPrimary: Color,
    val accentSoft: Color,
    val accentBorder: Color,
    val warmLamp: Color,
    val warmLampSoft: Color,
    val warmLampBorder: Color,
    val coralAlert: Color,
    val coralAlertSoft: Color,
    val coralAlertBorder: Color,
    val success: Color,
    val navIslandBackground: Color,
    val navIndicator: Color,
    val segmentedTrack: Color,
    val segmentedActive: Color,
    val switchUncheckedTrack: Color,
    val switchUncheckedBorder: Color,
    val switchThumb: Color,
)

data class AccentSwatchSpec(
    val lightPrimary: Color,
    val lightOnPrimary: Color,
    val lightSoft: Color,
    val lightBorder: Color,
    val darkPrimary: Color,
    val darkOnPrimary: Color,
    val darkSoft: Color,
    val darkBorder: Color,
)

object BotanicalPalette {
    // Deep Emerald Slate (Dark Mode) — opaque surfaces for crisp elevation
    val DarkBackground = Color(0xFF0C1613)
    val DarkBackgroundAccent = Color(0xFF10221C)
    val DarkSurface = Color(0xFF13241E)
    val DarkSurfaceElevated = Color(0xFF192E27)
    val DarkFrostedCard = Color(0xFF152822)
    val DarkFrostedCardStrong = Color(0xFF193028)
    val DarkHairlineRim = Color(0xFF28463B)
    val DarkSpecularRimTop = Color(0xFF396152)
    val DarkTextPrimary = Color(0xFFF5F7F2)
    val DarkTextSecondary = Color(0xFFC8D8D2)
    val DarkTextTertiary = Color(0xFF93ABA1)
    val DarkJadeAccent = Color(0xFF7FD1A5)
    val DarkOnJadeAccent = Color(0xFF092016)
    val DarkJadeSoft = Color(0xFF1B3A2E)
    val DarkJadeBorder = Color(0xFF2D5947)
    val DarkWarmLamp = Color(0xFFE5BD79)
    val DarkWarmLampSoft = Color(0xFF272117)
    val DarkWarmLampBorder = Color(0xFF4C3E28)
    val DarkCoralAlert = Color(0xFFEB8B80)
    val DarkCoralAlertSoft = Color(0xFF2B1A19)
    val DarkCoralAlertBorder = Color(0xFF5A312D)
    val DarkSuccess = Color(0xFF7FD19E)
    val DarkNavIsland = Color(0xF513241F)
    val DarkNavIndicator = Color(0xFF213F35)
    val DarkSegmentedTrack = Color(0xFF13251F)
    val DarkSegmentedActive = Color(0xFF213E34)
    val DarkSwitchUncheckedTrack = Color(0xFF253B34)
    val DarkSwitchUncheckedBorder = Color(0xFF3F5B51)
    val DarkSwitchThumb = Color(0xFFF5F7F2)

    // Botanical Warm Alabaster & Pure White Cards (Light Mode)
    val LightBackground = Color(0xFFF6F8F5)
    val LightBackgroundAccent = Color(0xFFEDF3EE)
    val LightSurface = Color(0xFFEEF3EE)
    val LightSurfaceElevated = Color(0xFFF5F8F5)
    val LightFrostedCard = Color(0xFFFFFFFF)
    val LightFrostedCardStrong = Color(0xFFFFFFFF)
    val LightHairlineRim = Color(0xFFE3EAE4)
    val LightSpecularRimTop = Color(0xFFFFFFFF)
    val LightTextPrimary = Color(0xFF1B2821)
    val LightTextSecondary = Color(0xFF42554B)
    val LightTextTertiary = Color(0xFF5E7166)
    val LightSageAccent = Color(0xFF2D6A4F)
    val LightOnSageAccent = Color(0xFFFFFFFF)
    val LightSageSoft = Color(0xFFEAF2EC)
    val LightSageBorder = Color(0xFFCBE0D3)
    val LightWarmAmber = Color(0xFF8F5A20)
    val LightWarmAmberSoft = Color(0xFFFCF6EE)
    val LightWarmAmberBorder = Color(0xFFEEDCC3)
    val LightCoralAlert = Color(0xFFB42318)
    val LightCoralAlertSoft = Color(0xFFFDF2F2)
    val LightCoralAlertBorder = Color(0xFFF4CECB)
    val LightSuccess = Color(0xFF246A4C)
    val LightNavIsland = Color(0xFAFFFFFF)
    val LightNavIndicator = Color(0xFFEAF2EC)
    val LightSegmentedTrack = Color(0xFFE9EFEA)
    val LightSegmentedActive = Color(0xFFFFFFFF)
    val LightSwitchUncheckedTrack = Color(0xFFE2E8E4)
    val LightSwitchUncheckedBorder = Color(0xFFC4CFC7)
    val LightSwitchThumb = Color(0xFFFFFFFF)

    val DarkColors = BotanicalColors(
        isDark = true,
        background = DarkBackground,
        backgroundAccent = DarkBackgroundAccent,
        surface = DarkSurface,
        surfaceElevated = DarkSurfaceElevated,
        frostedCard = DarkFrostedCard,
        frostedCardStrong = DarkFrostedCardStrong,
        hairlineRim = DarkHairlineRim,
        specularRimTop = DarkSpecularRimTop,
        textPrimary = DarkTextPrimary,
        textSecondary = DarkTextSecondary,
        textTertiary = DarkTextTertiary,
        accentPrimary = DarkJadeAccent,
        accentOnPrimary = DarkOnJadeAccent,
        accentSoft = DarkJadeSoft,
        accentBorder = DarkJadeBorder,
        warmLamp = DarkWarmLamp,
        warmLampSoft = DarkWarmLampSoft,
        warmLampBorder = DarkWarmLampBorder,
        coralAlert = DarkCoralAlert,
        coralAlertSoft = DarkCoralAlertSoft,
        coralAlertBorder = DarkCoralAlertBorder,
        success = DarkSuccess,
        navIslandBackground = DarkNavIsland,
        navIndicator = DarkNavIndicator,
        segmentedTrack = DarkSegmentedTrack,
        segmentedActive = DarkSegmentedActive,
        switchUncheckedTrack = DarkSwitchUncheckedTrack,
        switchUncheckedBorder = DarkSwitchUncheckedBorder,
        switchThumb = DarkSwitchThumb,
    )

    val LightColors = BotanicalColors(
        isDark = false,
        background = LightBackground,
        backgroundAccent = LightBackgroundAccent,
        surface = LightSurface,
        surfaceElevated = LightSurfaceElevated,
        frostedCard = LightFrostedCard,
        frostedCardStrong = LightFrostedCardStrong,
        hairlineRim = LightHairlineRim,
        specularRimTop = LightSpecularRimTop,
        textPrimary = LightTextPrimary,
        textSecondary = LightTextSecondary,
        textTertiary = LightTextTertiary,
        accentPrimary = LightSageAccent,
        accentOnPrimary = LightOnSageAccent,
        accentSoft = LightSageSoft,
        accentBorder = LightSageBorder,
        warmLamp = LightWarmAmber,
        warmLampSoft = LightWarmAmberSoft,
        warmLampBorder = LightWarmAmberBorder,
        coralAlert = LightCoralAlert,
        coralAlertSoft = LightCoralAlertSoft,
        coralAlertBorder = LightCoralAlertBorder,
        success = LightSuccess,
        navIslandBackground = LightNavIsland,
        navIndicator = LightNavIndicator,
        segmentedTrack = LightSegmentedTrack,
        segmentedActive = LightSegmentedActive,
        switchUncheckedTrack = LightSwitchUncheckedTrack,
        switchUncheckedBorder = LightSwitchUncheckedBorder,
        switchThumb = LightSwitchThumb,
    )

    fun swatchFor(preset: AccentPalettePreset): AccentSwatchSpec = when (preset) {
        AccentPalettePreset.BOTANICAL_JADE -> AccentSwatchSpec(
            lightPrimary = LightSageAccent,
            lightOnPrimary = Color(0xFFFFFFFF),
            lightSoft = LightSageSoft,
            lightBorder = LightSageBorder,
            darkPrimary = DarkJadeAccent,
            darkOnPrimary = DarkOnJadeAccent,
            darkSoft = DarkJadeSoft,
            darkBorder = DarkJadeBorder,
        )
        AccentPalettePreset.DEEP_SEA_BLUE -> AccentSwatchSpec(
            lightPrimary = Color(0xFF1F5B8C),
            lightOnPrimary = Color(0xFFFFFFFF),
            lightSoft = Color(0xFFEAF2FA),
            lightBorder = Color(0xFFC5DBEE),
            darkPrimary = Color(0xFF82C4F8),
            darkOnPrimary = Color(0xFF0A1F33),
            darkSoft = Color(0xFF162D42),
            darkBorder = Color(0xFF284D6E),
        )
        AccentPalettePreset.DUSK_ROSE -> AccentSwatchSpec(
            lightPrimary = Color(0xFF9F3D5E),
            lightOnPrimary = Color(0xFFFFFFFF),
            lightSoft = Color(0xFFFAEDF2),
            lightBorder = Color(0xFFEBCAD6),
            darkPrimary = Color(0xFFF2A1BA),
            darkOnPrimary = Color(0xFF330F1B),
            darkSoft = Color(0xFF381E28),
            darkBorder = Color(0xFF5D3143),
        )
        AccentPalettePreset.SUNSET_CORAL -> AccentSwatchSpec(
            lightPrimary = Color(0xFFB34D2E),
            lightOnPrimary = Color(0xFFFFFFFF),
            lightSoft = Color(0xFFFCF0EB),
            lightBorder = Color(0xFFF0D2C5),
            darkPrimary = Color(0xFFF5A989),
            darkOnPrimary = Color(0xFF33150A),
            darkSoft = Color(0xFF3A2218),
            darkBorder = Color(0xFF633B2A),
        )
        AccentPalettePreset.FOREST_TEAL -> AccentSwatchSpec(
            lightPrimary = Color(0xFF1C6B66),
            lightOnPrimary = Color(0xFFFFFFFF),
            lightSoft = Color(0xFFE8F4F2),
            lightBorder = Color(0xFFC1E0DC),
            darkPrimary = Color(0xFF76D6CE),
            darkOnPrimary = Color(0xFF082422),
            darkSoft = Color(0xFF153634),
            darkBorder = Color(0xFF265A56),
        )
        AccentPalettePreset.MIST_LILAC -> AccentSwatchSpec(
            lightPrimary = Color(0xFF654EA3),
            lightOnPrimary = Color(0xFFFFFFFF),
            lightSoft = Color(0xFFF2EEFA),
            lightBorder = Color(0xFFD8CEEE),
            darkPrimary = Color(0xFFC4B0F7),
            darkOnPrimary = Color(0xFF20143A),
            darkSoft = Color(0xFF2B2242),
            darkBorder = Color(0xFF49396E),
        )
        AccentPalettePreset.MOONLIGHT_SILVER -> AccentSwatchSpec(
            lightPrimary = Color(0xFF455360),
            lightOnPrimary = Color(0xFFFFFFFF),
            lightSoft = Color(0xFFEDF1F4),
            lightBorder = Color(0xFFCFD8DF),
            darkPrimary = Color(0xFFC4D1DC),
            darkOnPrimary = Color(0xFF161D24),
            darkSoft = Color(0xFF222B33),
            darkBorder = Color(0xFF3C4B58),
        )
    }

    /**
     * Resolves a complete [BotanicalColors] for any of the 7 curated accent palettes and
     * optional subtle frosted translucency (`frostedDepth` in `0f..1f`, default `0f` = opaque).
     */
    fun forPreset(
        preset: AccentPalettePreset,
        isDark: Boolean,
        frostedDepth: Float = 0f,
    ): BotanicalColors {
        val base = if (isDark) DarkColors else LightColors
        val swatch = swatchFor(preset)
        val depth = frostedDepth.coerceIn(0f, 1f)
        // Strictly opaque (1f) at default frostedDepth = 0f; gently frosted (down to 0.78f) when enabled
        val cardAlpha = if (depth <= 0.01f) 1f else (1f - depth * 0.22f).coerceIn(0.78f, 1f)
        val strongAlpha = if (depth <= 0.01f) 1f else (1f - depth * 0.16f).coerceIn(0.84f, 1f)
        val navAlpha = when {
            depth <= 0.01f -> base.navIslandBackground.alpha
            isDark -> (0.95f - depth * 0.17f).coerceIn(0.78f, 0.95f)
            else -> (0.96f - depth * 0.18f).coerceIn(0.78f, 0.96f)
        }

        return if (isDark) {
            base.copy(
                frostedCard = base.frostedCard.copy(alpha = cardAlpha),
                frostedCardStrong = base.frostedCardStrong.copy(alpha = strongAlpha),
                accentPrimary = swatch.darkPrimary,
                accentOnPrimary = swatch.darkOnPrimary,
                accentSoft = swatch.darkSoft,
                accentBorder = swatch.darkBorder,
                navIslandBackground = base.navIslandBackground.copy(alpha = navAlpha),
                navIndicator = swatch.darkSoft,
            )
        } else {
            base.copy(
                frostedCard = base.frostedCard.copy(alpha = cardAlpha),
                frostedCardStrong = base.frostedCardStrong.copy(alpha = strongAlpha),
                accentPrimary = swatch.lightPrimary,
                accentOnPrimary = swatch.lightOnPrimary,
                accentSoft = swatch.lightSoft,
                accentBorder = swatch.lightBorder,
                navIslandBackground = base.navIslandBackground.copy(alpha = navAlpha),
                navIndicator = swatch.lightSoft,
            )
        }.withReadableCardInk()
    }

    /**
     * Synthesizes a complete WCAG-verified [BotanicalColors] palette dyed from an extracted
     * companion avatar or wallpaper [seedColor].
     */
    fun forDynamicSeed(
        seedColor: Color,
        isDark: Boolean,
        frostedDepth: Float = 0f,
    ): BotanicalColors = AvatarDynamicThemeEngine.generateBotanicalColors(
        seedColor = seedColor,
        isDark = isDark,
        frostedDepth = frostedDepth,
    )

    /**
     * Unified resolver choosing [forDynamicSeed] when [dynamicSeedColor] is provided,
     * otherwise falling back cleanly to the curated [preset].
     */
    fun resolveColors(
        preset: AccentPalettePreset,
        isDark: Boolean,
        frostedDepth: Float = 0f,
        dynamicSeedColor: Color? = null,
    ): BotanicalColors = if (dynamicSeedColor != null) {
        forDynamicSeed(
            seedColor = dynamicSeedColor,
            isDark = isDark,
            frostedDepth = frostedDepth,
        )
    } else {
        forPreset(
            preset = preset,
            isDark = isDark,
            frostedDepth = frostedDepth,
        )
    }

    internal fun BotanicalColors.wallpaperScrim(): Color =
        background.copy(alpha = if (isDark) 0.56f else 0.44f)

    /** Solve once per theme, against the full range a wallpaper pixel can produce behind a card. */
    internal fun BotanicalColors.withReadableCardInk(): BotanicalColors {
        val backdrop = wallpaperScrim().compositeOver(if (isDark) Color.White else Color.Black)
        val surfaces = listOf(frostedCard, frostedCardStrong).flatMap { card ->
            val surface = card.compositeOver(backdrop)
            listOf(surface, specularRimTop.copy(alpha = if (isDark) 0.18f else 0.32f).compositeOver(surface))
        }
        val limit = if (isDark) Color.White else Color.Black
        fun checked(ink: Color) = readableInk(ink, limit, surfaces)
        return copy(
            textPrimary = checked(textPrimary),
            textSecondary = checked(textSecondary),
            textTertiary = checked(textTertiary),
            accentPrimary = checked(accentPrimary),
            warmLamp = checked(warmLamp),
        )
    }


    /** Keep the original hue until the measured background requires a darker or lighter ink. */
    internal fun readableInk(ink: Color, limit: Color, surfaces: List<Color>): Color {
        fun readable(color: Color) = surfaces.all { contrastRatio(color, it) >= 4.5 }
        if (readable(ink)) return ink
        var low = 0f
        var high = 1f
        repeat(8) {
            val amount = (low + high) / 2f
            if (readable(limit.copy(alpha = amount).compositeOver(ink))) high = amount else low = amount
        }
        return limit.copy(alpha = high).compositeOver(ink)
    }

    /**
     * Computes WCAG 2.1 relative luminance for an opaque [Color].
     */
    fun relativeLuminance(color: Color): Double {
        fun linearize(channel: Float): Double {
            val c = channel.toDouble().coerceIn(0.0, 1.0)
            return if (c <= 0.04045) {
                c / 12.92
            } else {
                ((c + 0.055) / 1.055).pow(2.4)
            }
        }
        return 0.2126 * linearize(color.red) +
            0.7152 * linearize(color.green) +
            0.0722 * linearize(color.blue)
    }

    /**
     * Computes WCAG 2.1 contrast ratio between [fg] and [bg].
     */
    fun contrastRatio(fg: Color, bg: Color): Double {
        val opaqueBg = if (bg.alpha < 1f) bg.copy(alpha = 1f) else bg
        val resolvedFg = if (fg.alpha < 1f) fg.compositeOver(opaqueBg) else fg
        val l1 = relativeLuminance(resolvedFg)
        val l2 = relativeLuminance(opaqueBg)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Computes WCAG 2.1 contrast ratio for surfaces composited onto [backdrop].
     */
    fun contrastRatioOnSurface(fg: Color, surface: Color, backdrop: Color): Double {
        val effectiveSurface = if (surface.alpha < 1f) {
            surface.compositeOver(backdrop.copy(alpha = 1f))
        } else {
            surface
        }
        return contrastRatio(fg, effectiveSurface)
    }
}
