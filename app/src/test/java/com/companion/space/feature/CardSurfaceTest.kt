package com.companion.space.feature

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.ui.theme.BotanicalGlassPolicy
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.BotanicalPalette.wallpaperScrim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardSurfaceTest {
    @Test
    fun wallpapersKeepEverySmallInkReadable() {
        var checks = 0
        var lowest = Double.MAX_VALUE
        var pair = ""
        val pixels = listOf(Color.Black, Color.White, Color(0xFF3C5265), Color(0xFFB3CFCA), Color.Red, Color.Green)
        for (dark in listOf(true, false)) for (depth in listOf(0f, 0.65f, 1f)) {
            val themes = AccentPalettePreset.entries.map { BotanicalPalette.forPreset(it, dark, depth) } +
                pixels.map { BotanicalPalette.forDynamicSeed(it, dark, depth) }
            for (theme in themes) {
                for (wall in pixels) for (card in listOf(theme.frostedCard, theme.frostedCardStrong)) {
                    val surface = card.compositeOver(theme.wallpaperScrim().compositeOver(wall))
                    val sheen = theme.specularRimTop.copy(alpha = if (dark) 0.18f else 0.32f)
                    for (bg in listOf(surface, sheen.compositeOver(surface))) {
                        for (ink in listOf(theme.textPrimary, theme.textSecondary, theme.textTertiary, theme.accentPrimary)) {
                            checks++
                            val ratio = BotanicalPalette.contrastRatio(ink, bg)
                            if (ratio < lowest) {
                                pair = "ink=%08x surface=%08x".format(ink.toArgb(), bg.toArgb())
                                lowest = ratio
                            }
                        }
                    }
                }
            }
        }
        println("$checks composited text/background pairs, minimum $lowest, $pair")
        assertTrue("$pair $lowest", lowest >= 4.5)
    }

    @Test
    fun wallpaperLayersRequireHardwareBlurAndPositiveDepth() {
        for (api in 26..36) assertEquals(api >= 31, BotanicalGlassPolicy.supportsHardwareBackdropBlur(api))
        assertEquals(0f, BotanicalGlassPolicy.computeBlurRadiusDp(0f, false), 0f)
        assertTrue(BotanicalGlassPolicy.computeBlurRadiusDp(1f, false) > 0f)
    }
}
