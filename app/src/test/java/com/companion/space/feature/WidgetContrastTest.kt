package com.companion.space.feature

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.CompanionWeather
import com.companion.space.core.model.ThemeMode
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.resolveDarkTheme
import com.companion.space.widget.BotanicalGlanceThemeResolver
import com.companion.space.widget.WidgetDisplaySnapshot
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetContrastTest {
    @Test
    fun textRemainsReadableAfterActualPillAndCardTint() {
        assertTrue(BotanicalPalette.contrastRatio(Color(0xFFB34D2E), Color(0xFFF5E0D8)) < 4.5)
        for (preset in AccentPalettePreset.entries) {
            for (seed in listOf(null, 0xFFFFFFFFL, 0xFF000000L, 0xFFFF4000L, 0xFF00FF88L)) {
                val spec = BotanicalGlanceThemeResolver.resolveSpec(preset, dynamicSeedArgb = seed)
                for (surface in listOf(spec.background, spec.card, spec.pill)) {
                    for (ink in listOf(spec.primaryInk, spec.secondaryInk, spec.accentInk)) {
                        assertTrue("$preset $seed day", BotanicalPalette.contrastRatio(ink.day, surface.day) >= 4.5)
                        assertTrue("$preset $seed night", BotanicalPalette.contrastRatio(ink.night, surface.night) >= 4.5)
                    }
                }
                if (seed == null) {
                    val ratio = BotanicalPalette.contrastRatio(spec.accentInk.day, spec.pill.day)
                    println("$preset ink=%08x pill=%08x ratio=$ratio".format(spec.accentInk.day.toArgb(), spec.pill.day.toArgb()))
                }
            }
        }
    }

    @Test
    fun autoUsesARealPartnerReportOrFallsBackToSystem() {
        assertNull(Json.decodeFromString<CompanionWeather>("{}").isNight)
        val old = Json { ignoreUnknownKeys = true }.decodeFromString<WidgetDisplaySnapshot>("""{"companionIsNight":false}""")
        assertNull(old.companionIsNight)
        for (night in listOf(null, false, true)) {
            val mode = ThemeMode.ATMOSPHERE_AUTO
            val snapshot = WidgetDisplaySnapshot(companionIsNight = night, themeModeName = mode.name)
            val resolved = BotanicalGlanceThemeResolver.resolveSpec(snapshot).themeMode
            for (system in listOf(false, true)) {
                assertEquals(night ?: system, resolveDarkTheme(mode, system, night))
                assertEquals(night ?: system, resolveDarkTheme(resolved, system, null))
            }
        }
    }
}
