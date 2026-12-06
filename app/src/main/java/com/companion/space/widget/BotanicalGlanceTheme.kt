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
import com.companion.space.ui.theme.BotanicalPalette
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
    val bgColor: ColorProvider,
    val cardColor: ColorProvider,
    val pillBg: ColorProvider,
    val accentBg: ColorProvider,
    val accentOnBg: ColorProvider,
    val primaryInk: ColorProvider,
    val secondaryInk: ColorProvider,
    val accentInk: ColorProvider,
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

    const val ROUTE_HOME = "home"
    const val ROUTE_MOMENT = "moment"
    const val ROUTE_CALL = "call"
    const val ROUTE_NOTEBOOK = "notebook"
    const val ROUTE_MAP = "map"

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
        themeMode = parseThemeMode(snapshot.themeModeName),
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

        return BotanicalGlanceColorSpec(
            preset = preset,
            themeMode = themeMode,
            background = GlanceColorPair(day = dayBg, night = nightBg),
            card = GlanceColorPair(day = dayCard, night = nightCard),
            pill = GlanceColorPair(day = dayPill, night = nightPill),
            accentBg = GlanceColorPair(day = lightAccent, night = darkAccent),
            accentOnBg = GlanceColorPair(day = lightOnAccent, night = darkOnAccent),
            primaryInk = GlanceColorPair(day = baseLight.textPrimary, night = baseDark.textPrimary),
            secondaryInk = GlanceColorPair(day = baseLight.textSecondary, night = baseDark.textSecondary),
            accentInk = GlanceColorPair(day = lightAccent, night = darkAccent),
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
