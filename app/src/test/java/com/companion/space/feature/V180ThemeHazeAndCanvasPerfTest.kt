package com.companion.space.feature

import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.companion.space.MainActivity
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.CompanionWeather
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.media.CompanionAvatarSource
import com.companion.space.ui.components.CompanionBottomSheetDefaults
import com.companion.space.ui.components.FloatingNavIslandMetrics
import com.companion.space.ui.components.MainTab
import com.companion.space.core.media.resolveCompanionAvatarSource
import com.companion.space.ui.navigation.IncomingAppAction
import com.companion.space.ui.theme.AtmosphereWeatherKind
import com.companion.space.ui.theme.AvatarDynamicThemeEngine
import com.companion.space.ui.theme.BotanicalGlassPolicy
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.classifyAtmosphereWeather
import com.companion.space.ui.theme.classifyAtmosphereWeatherCode
import com.companion.space.ui.theme.classifyAtmosphereWeatherCondition
import com.companion.space.ui.theme.resolveSystemBarAppearance
import com.companion.space.ui.theme.shouldAnimateAtmosphere
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class V180ThemeHazeAndCanvasPerfTest {

    @Test
    fun avatarDynamicThemeEngine_fiveColorFamiliesAndExtremes_passStrictWcagFloorsInLightAndDark() {
        // 5 distinct synthetic avatar families (dark, bright/pastel, warm rose, cool blue, monochrome)
        val avatarFamilies = linkedMapOf(
            "dark_midnight" to buildAvatarPixels(0xFF0E131B.toInt(), 0xFF223042.toInt()),
            "bright_sunlit_gold" to buildAvatarPixels(0xFFFFFDF4.toInt(), 0xFFFFDF5D.toInt()),
            "warm_sakura_rose" to buildAvatarPixels(0xFFFF7AA2.toInt(), 0xFFFFD6E5.toInt()),
            "cool_ocean_blue" to buildAvatarPixels(0xFF1D6FD8.toInt(), 0xFF7CC4FA.toInt()),
            "monochrome_ink" to buildAvatarPixels(0xFF1B1B1B.toInt(), 0xFFD9D9D9.toInt()),
        )

        val extractedSeeds = mutableMapOf<String, Color>()
        for ((family, pixels) in avatarFamilies) {
            val extraction = AvatarDynamicThemeEngine.extractSeedFromArgbPixels(pixels)
            assertTrue("Expected non-zero sampled pixels for $family", extraction.sampledPixels > 0)
            extractedSeeds[family] = extraction.seedColor

            if (family == "monochrome_ink") {
                assertTrue("Monochrome portrait should be detected as achromatic", extraction.isAchromatic)
            } else if (family == "warm_sakura_rose" || family == "cool_ocean_blue") {
                assertFalse("Chromatic portrait $family should preserve chromatic seed", extraction.isAchromatic)
            }

            assertPaletteMeetsAllEyeCareFloors(
                label = family,
                seedColor = extraction.seedColor,
            )
        }

        // Warm pink and cool blue portraits must yield clearly distinct accent colors
        val warmLight = BotanicalPalette.forDynamicSeed(extractedSeeds.getValue("warm_sakura_rose"), isDark = false)
        val coolLight = BotanicalPalette.forDynamicSeed(extractedSeeds.getValue("cool_ocean_blue"), isDark = false)
        assertNotEquals(warmLight.accentPrimary, coolLight.accentPrimary)

        // Extreme direct edge-case seed colors across the full RGB cube
        val extremeSeeds = listOf(
            "pitch_black" to Color(0xFF000000),
            "pure_white" to Color(0xFFFFFFFF),
            "neon_yellow" to Color(0xFFFFFF00),
            "electric_cyan" to Color(0xFF00FFFF),
            "vivid_crimson" to Color(0xFFFF1744),
            "neon_lime" to Color(0xFF76FF03),
            "deep_violet" to Color(0xFF651FFF),
            "mid_gray" to Color(0xFF808080),
        )
        for ((label, seed) in extremeSeeds) {
            assertPaletteMeetsAllEyeCareFloors(label = label, seedColor = seed)
        }
    }

    @Test
    fun avatarDynamicThemeEngine_oklchRoundTripAndPaletteResolverFallbackWorkCleanly() {
        val sampleColors = listOf(
            Color(0xFF2D6A4F),
            Color(0xFF9F3D5E),
            Color(0xFF1F5B8C),
            Color(0xFFB34D2E),
            Color(0xFF654EA3),
        )
        for (orig in sampleColors) {
            val lch = AvatarDynamicThemeEngine.colorToOklch(orig)
            val roundTripped = AvatarDynamicThemeEngine.oklchToColor(lch.l, lch.c, lch.h)
            assertTrue("Red mismatch for $orig vs $roundTripped", abs(orig.red - roundTripped.red) < 0.015f)
            assertTrue("Green mismatch for $orig vs $roundTripped", abs(orig.green - roundTripped.green) < 0.015f)
            assertTrue("Blue mismatch for $orig vs $roundTripped", abs(orig.blue - roundTripped.blue) < 0.015f)
        }

        // Null dynamic seed falls back identically to curated preset
        val presetColors = BotanicalPalette.forPreset(AccentPalettePreset.DUSK_ROSE, isDark = false, frostedDepth = 0f)
        val resolvedFallback = BotanicalPalette.resolveColors(
            preset = AccentPalettePreset.DUSK_ROSE,
            isDark = false,
            frostedDepth = 0f,
            dynamicSeedColor = null,
        )
        assertEquals(presetColors, resolvedFallback)

        // Non-null dynamic seed overrides preset cleanly
        val dynamicResolved = BotanicalPalette.resolveColors(
            preset = AccentPalettePreset.BOTANICAL_JADE,
            isDark = false,
            frostedDepth = 0f,
            dynamicSeedColor = Color(0xFF1E6FD9),
        )
        assertNotEquals(
            BotanicalPalette.forPreset(AccentPalettePreset.BOTANICAL_JADE, isDark = false).accentPrimary,
            dynamicResolved.accentPrimary,
        )
    }

    @Test
    fun botanicalAtmosphereCanvas_mapsAllChineseAndEnglishWeatherTerms_andPausesOfflineOrReducedMotion() {
        // Authoritative WMO weather_code (0–99) mapping — takes precedence over arbitrary localized prose!
        assertEquals(AtmosphereWeatherKind.CLEAR_SUNNY, classifyAtmosphereWeatherCode(0))
        assertEquals(AtmosphereWeatherKind.CLEAR_SUNNY, classifyAtmosphereWeatherCode(1))
        assertEquals(AtmosphereWeatherKind.CLOUDY_OVERCAST, classifyAtmosphereWeatherCode(2))
        assertEquals(AtmosphereWeatherKind.CLOUDY_OVERCAST, classifyAtmosphereWeatherCode(3))
        assertEquals(AtmosphereWeatherKind.FOG_HAZE, classifyAtmosphereWeatherCode(45))
        assertEquals(AtmosphereWeatherKind.FOG_HAZE, classifyAtmosphereWeatherCode(48))
        assertEquals(AtmosphereWeatherKind.RAIN, classifyAtmosphereWeatherCode(51))
        assertEquals(AtmosphereWeatherKind.RAIN, classifyAtmosphereWeatherCode(61))
        assertEquals(AtmosphereWeatherKind.RAIN, classifyAtmosphereWeatherCode(80))
        assertEquals(AtmosphereWeatherKind.HEAVY_RAIN_STORM, classifyAtmosphereWeatherCode(65))
        assertEquals(AtmosphereWeatherKind.HEAVY_RAIN_STORM, classifyAtmosphereWeatherCode(95))
        assertEquals(AtmosphereWeatherKind.SNOW, classifyAtmosphereWeatherCode(71))
        assertEquals(AtmosphereWeatherKind.SNOW, classifyAtmosphereWeatherCode(85))

        // Adversarial check: WMO code 0 ("clear") with misleading Chinese label "今日无雪" MUST stay CLEAR_SUNNY!
        assertEquals(
            AtmosphereWeatherKind.CLEAR_SUNNY,
            classifyAtmosphereWeather(CompanionWeather(condition = "clear", label = "今日无雪", weatherCode = 0)),
        )
        assertEquals(
            AtmosphereWeatherKind.RAIN,
            classifyAtmosphereWeather(CompanionWeather(condition = "clear", label = "小雨", weatherCode = 61)),
        )
        assertEquals(
            AtmosphereWeatherKind.SNOW,
            classifyAtmosphereWeather(CompanionWeather(condition = "", label = "小雪", weatherCode = 73)),
        )
        assertEquals(
            AtmosphereWeatherKind.FOG_HAZE,
            classifyAtmosphereWeather(CompanionWeather(condition = "clear", label = "轻度霾", weatherCode = 45)),
        )

        // Legacy backend canonical ASCII condition/icon fallback compatibility
        assertEquals(AtmosphereWeatherKind.RAIN, classifyAtmosphereWeatherCondition("light drizzle"))
        assertEquals(AtmosphereWeatherKind.HEAVY_RAIN_STORM, classifyAtmosphereWeatherCondition("thunderstorm"))
        assertEquals(AtmosphereWeatherKind.SNOW, classifyAtmosphereWeatherCondition("sleet"))
        assertEquals(AtmosphereWeatherKind.FOG_HAZE, classifyAtmosphereWeatherCondition("haze"))
        assertEquals(AtmosphereWeatherKind.CLOUDY_OVERCAST, classifyAtmosphereWeatherCondition("overcast"))
        assertEquals(AtmosphereWeatherKind.CLEAR_SUNNY, classifyAtmosphereWeatherCondition("clear"))

        // Power-saving pause rules: offline / disabled / reduced-motion MUST stop animation
        assertTrue(shouldAnimateAtmosphere(enabled = true, isOnline = true, reducedMotion = false))
        assertFalse(shouldAnimateAtmosphere(enabled = true, isOnline = false, reducedMotion = false))
        assertFalse(shouldAnimateAtmosphere(enabled = false, isOnline = true, reducedMotion = false))
        assertFalse(shouldAnimateAtmosphere(enabled = true, isOnline = true, reducedMotion = true))
    }

    @Test
    fun floatingNavIsland_supportsGolden4TabAnd5TabLayouts_andGpuTranslationMath() {
        assertEquals(
            listOf(MainTab.HOME, MainTab.TOGETHER, MainTab.GAMES, MainTab.SETTINGS),
            MainTab.PURE_COMPANION_TABS,
        )
        assertEquals(listOf("陪伴", "一起", "游戏", "设置"), MainTab.PURE_COMPANION_TABS.map { it.label })
        assertEquals(
            listOf(MainTab.HOME, MainTab.TOGETHER, MainTab.GAMES, MainTab.MAP, MainTab.SETTINGS),
            MainTab.FULL_MAP_TABS,
        )
        assertEquals(
            listOf(MainTab.HOME, MainTab.TOGETHER, MainTab.MAP, MainTab.SETTINGS),
            MainTab.MAP_NO_GAMES_TABS,
        )
        assertEquals(
            listOf(MainTab.HOME, MainTab.TOGETHER, MainTab.SETTINGS),
            MainTab.MINIMAL_TABS,
        )
        assertEquals(MainTab.PURE_COMPANION_TABS, MainTab.tabsForMapMode(mapEnabled = false, gamesEnabled = true))
        assertEquals(MainTab.FULL_MAP_TABS, MainTab.tabsForMapMode(mapEnabled = true, gamesEnabled = true))
        assertEquals(MainTab.MAP_NO_GAMES_TABS, MainTab.tabsForMapMode(mapEnabled = true, gamesEnabled = false))
        assertEquals(MainTab.MINIMAL_TABS, MainTab.tabsForMapMode(mapEnabled = false, gamesEnabled = false))

        // 360dp compact screen 4-Tab slot must be spacious (~80.5dp, zero truncation)
        val compact4 = FloatingNavIslandMetrics.compute(screenWidthDp = 360f, tabCount = 4)
        assertTrue("Expected 360dp 4-Tab slot >= 80dp, got ${compact4.slotWidthDp}", compact4.slotWidthDp >= 80f)

        // 412dp standard screen 4-Tab slot must be >= 90dp
        val standard4 = FloatingNavIslandMetrics.compute(screenWidthDp = 412f, tabCount = 4)
        assertTrue("Expected 412dp 4-Tab slot >= 90dp, got ${standard4.slotWidthDp}", standard4.slotWidthDp >= 90f)

        // 360dp compact screen 5-Tab slot must comfortably fit 2-char Chinese labels (>= 64dp)
        val compact5 = FloatingNavIslandMetrics.compute(screenWidthDp = 360f, tabCount = 5)
        assertTrue("Expected 360dp 5-Tab slot >= 64dp, got ${compact5.slotWidthDp}", compact5.slotWidthDp >= 64f)

        // Pure GPU translationX math (LTR & RTL)
        assertEquals(0f, FloatingNavIslandMetrics.computeIndicatorTranslationXPx(0f, 240f, isRtl = false), 1e-4f)
        assertEquals(480f, FloatingNavIslandMetrics.computeIndicatorTranslationXPx(2f, 240f, isRtl = false), 1e-4f)
        assertEquals(-480f, FloatingNavIslandMetrics.computeIndicatorTranslationXPx(2f, 240f, isRtl = true), 1e-4f)
    }

    @Test
    fun botanicalGlassPolicy_enforcesApi31BlurCapabilityAndBudgetCap() {
        assertFalse(BotanicalGlassPolicy.supportsHardwareBackdropBlur(sdkInt = Build.VERSION_CODES.O))
        assertFalse(BotanicalGlassPolicy.supportsHardwareBackdropBlur(sdkInt = Build.VERSION_CODES.Q))
        assertFalse(BotanicalGlassPolicy.supportsHardwareBackdropBlur(sdkInt = Build.VERSION_CODES.R))
        assertTrue(BotanicalGlassPolicy.supportsHardwareBackdropBlur(sdkInt = Build.VERSION_CODES.S))
        assertTrue(BotanicalGlassPolicy.supportsHardwareBackdropBlur(sdkInt = 36))

        assertEquals(0f, BotanicalGlassPolicy.computeBlurRadiusDp(0f, isFloatingIsland = false), 1e-4f)
        assertTrue(BotanicalGlassPolicy.computeBlurRadiusDp(0f, isFloatingIsland = true) >= 8f)
        assertTrue(
            BotanicalGlassPolicy.computeBlurRadiusDp(1f, isFloatingIsland = false) <= BotanicalGlassPolicy.MAX_BLUR_RADIUS_DP,
        )
        assertTrue(
            BotanicalGlassPolicy.computeBlurRadiusDp(1f, isFloatingIsland = true) <= BotanicalGlassPolicy.MAX_BLUR_RADIUS_DP,
        )
        assertFalse(BotanicalGlassPolicy.shouldRenderGlassSheen(0f, isFloatingIsland = false))
        assertTrue(BotanicalGlassPolicy.shouldRenderGlassSheen(0.4f, isFloatingIsland = false))
        assertTrue(BotanicalGlassPolicy.shouldRenderGlassSheen(0f, isFloatingIsland = true))
    }

    @Test
    fun companionAvatarSourceResolution_handlesAllFormatsWithoutMainThreadDecode() {
        assertEquals(
            CompanionAvatarSource.LocalFile("/data/user/0/avatar.png"),
            resolveCompanionAvatarSource("/data/user/0/avatar.png", isPaired = false),
        )
        assertEquals(
            CompanionAvatarSource.LocalFile("/storage/emulated/0/pic.jpg"),
            resolveCompanionAvatarSource("file:///storage/emulated/0/pic.jpg", isPaired = true),
        )
        assertEquals(
            CompanionAvatarSource.ContentUri("content://media/external/images/42"),
            resolveCompanionAvatarSource("content://media/external/images/42", isPaired = false),
        )
        assertEquals(
            CompanionAvatarSource.InlineDataUrl("data:image/png;base64,AAAA"),
            resolveCompanionAvatarSource("data:image/png;base64,AAAA", isPaired = false),
        )
        assertEquals(
            CompanionAvatarSource.RemoteUrl("https://example.invalid/avatar.png"),
            resolveCompanionAvatarSource("https://example.invalid/avatar.png", isPaired = true),
        )
        assertEquals(
            CompanionAvatarSource.Fallback,
            resolveCompanionAvatarSource("https://example.invalid/avatar.png", isPaired = false),
        )
        assertEquals(
            CompanionAvatarSource.Fallback,
            resolveCompanionAvatarSource("   ", isPaired = true),
        )
    }

    @Test
    fun mainActivity_systemBarPolarityAllFourCombinations_andMapDeepLinkSafetyGuard() {
        // 1. System Light + App Dark -> dark theme, light (white) status icons
        val sysLightAppDark = resolveSystemBarAppearance(
            themeMode = ThemeMode.DARK,
            systemDark = false,
            companionIsNight = false,
        )
        assertTrue(sysLightAppDark.isDarkTheme)
        assertTrue(sysLightAppDark.useLightSystemBarIcons)

        // 2. System Dark + App Light -> light theme, dark status icons
        val sysDarkAppLight = resolveSystemBarAppearance(
            themeMode = ThemeMode.LIGHT,
            systemDark = true,
            companionIsNight = true,
        )
        assertFalse(sysDarkAppLight.isDarkTheme)
        assertFalse(sysDarkAppLight.useLightSystemBarIcons)

        // 3. System Light + ATMOSPHERE_AUTO night -> dark theme, light status icons
        val autoNight = resolveSystemBarAppearance(
            themeMode = ThemeMode.ATMOSPHERE_AUTO,
            systemDark = false,
            companionIsNight = true,
        )
        assertTrue(autoNight.isDarkTheme)
        assertTrue(autoNight.useLightSystemBarIcons)

        // 4. System Dark + ATMOSPHERE_AUTO day -> light theme, dark status icons
        val autoDay = resolveSystemBarAppearance(
            themeMode = ThemeMode.ATMOSPHERE_AUTO,
            systemDark = true,
            companionIsNight = false,
        )
        assertFalse(autoDay.isDarkTheme)
        assertFalse(autoDay.useLightSystemBarIcons)

        // System mode tracks OS theme cleanly
        assertTrue(resolveSystemBarAppearance(ThemeMode.SYSTEM, systemDark = true, companionIsNight = false).useLightSystemBarIcons)
        assertFalse(resolveSystemBarAppearance(ThemeMode.SYSTEM, systemDark = false, companionIsNight = true).useLightSystemBarIcons)

        // Map deep-link availability resolution
        assertFalse(MainActivity.resolveMapDeepLinkAllowed(presenceMapAvailable = false, gatewayMapAvailable = false))
        assertTrue(MainActivity.resolveMapDeepLinkAllowed(presenceMapAvailable = true, gatewayMapAvailable = false))
        assertTrue(MainActivity.resolveMapDeepLinkAllowed(presenceMapAvailable = false, gatewayMapAvailable = true))
        assertFalse(
            MainActivity.resolveMapDeepLinkAllowed(
                presenceMapAvailable = true,
                gatewayMapAvailable = true,
                explicitMapFeatureEnabled = false,
            ),
        )
        assertTrue(
            MainActivity.resolveMapDeepLinkAllowed(
                presenceMapAvailable = false,
                gatewayMapAvailable = false,
                explicitMapFeatureEnabled = true,
            ),
        )

        // companion://map safe fallback in map-free mode
        assertNull(
            MainActivity.sanitizeIncomingActionForMapAvailability(
                action = IncomingAppAction.OpenMapTab,
                mapFeatureEnabled = false,
            ),
        )
        assertEquals(
            IncomingAppAction.OpenSettingsTab,
            MainActivity.sanitizeIncomingActionForMapAvailability(
                action = IncomingAppAction.OpenMapTab,
                mapFeatureEnabled = false,
                fallbackAction = IncomingAppAction.OpenSettingsTab,
            ),
        )
        assertEquals(
            IncomingAppAction.OpenMapTab,
            MainActivity.sanitizeIncomingActionForMapAvailability(
                action = IncomingAppAction.OpenMapTab,
                mapFeatureEnabled = true,
            ),
        )
        assertEquals(
            IncomingAppAction.OpenMomentSnap,
            MainActivity.sanitizeIncomingActionForMapAvailability(
                action = IncomingAppAction.OpenMomentSnap,
                mapFeatureEnabled = false,
            ),
        )
    }

    @Test
    fun performanceAndComponentHygieneGuards_verifyZeroShaderInDraw_zeroBitmapFactoryInAvatar_andSheetTokens() {
        assertEquals(BotanicalRadius.Stage, CompanionBottomSheetDefaults.TopCornerRadius)
        assertTrue(CompanionBottomSheetDefaults.DragHandleWidth >= 36.dp)

        val mainJavaDir = resolveMainJavaDir()

        // 1. BotanicalAtmosphereCanvas: zero Brush.radialGradient inside onDrawBehind draw callback
        val canvasSource = File(mainJavaDir, "com/companion/space/ui/theme/BotanicalAtmosphereCanvas.kt").readText()
        val drawCacheStart = canvasSource.lastIndexOf("drawWithCache {")
        val drawSectionStart = canvasSource.lastIndexOf("onDrawBehind {")
        assertTrue("Expected drawWithCache { before onDrawBehind { in BotanicalAtmosphereCanvas.kt", drawCacheStart in 1 until drawSectionStart)
        val cacheSetupBody = canvasSource.substring(drawCacheStart, drawSectionStart)
        val drawCallbackBody = canvasSource.substring(drawSectionStart)
        assertTrue("Expected pre-cached Brush.radialGradient inside drawWithCache", cacheSetupBody.contains("Brush.radialGradient"))
        assertFalse(
            "onDrawBehind must never allocate Brush.radialGradient per frame",
            drawCallbackBody.contains("Brush.radialGradient"),
        )

        // 2. FloatingNavIsland: pure GPU graphicsLayer translationX, zero layout-invalidating animateDpAsState/.offset
        val navSource = File(mainJavaDir, "com/companion/space/ui/components/FloatingNavIsland.kt").readText()
        assertTrue("FloatingNavIsland must use graphicsLayer translationX", navSource.contains("graphicsLayer") && navSource.contains("translationX"))
        assertFalse("FloatingNavIsland must not use animateDpAsState for capsule slider", navSource.contains("animateDpAsState"))
        assertFalse("FloatingNavIsland must not use Modifier.offset for capsule slider", navSource.contains(".offset("))

        // 3. CompanionAvatar: zero BitmapFactory.decodeFile on UI thread
        val avatarSource = File(mainJavaDir, "com/companion/space/ui/components/CompanionAvatar.kt").readText()
        assertFalse("CompanionAvatar must not call BitmapFactory.decodeFile", avatarSource.contains("BitmapFactory"))
        assertTrue("CompanionAvatar must use Coil async image loader", avatarSource.contains("SubcomposeAsyncImage"))

        // 4. GlassCard: specular rim wired & active
        val glassSource = File(mainJavaDir, "com/companion/space/ui/components/GlassCard.kt").readText()
        assertTrue("GlassCard must render botanicalSpecularTopRim", glassSource.contains("botanicalSpecularTopRim"))
        assertTrue("GlassCard must wire botanicalFrostedGlassBackdrop", glassSource.contains("botanicalFrostedGlassBackdrop"))

        // 5. CompanionBottomSheet: unified insets and drag handle
        val sheetSource = File(mainJavaDir, "com/companion/space/ui/components/CompanionBottomSheet.kt").readText()
        assertTrue("CompanionBottomSheet must apply imePadding()", sheetSource.contains("imePadding()"))
        assertTrue("CompanionBottomSheet must apply navigationBarsPadding()", sheetSource.contains("navigationBarsPadding()"))
        assertTrue("CompanionBottomSheet must apply displayCutout safe insets", sheetSource.contains("displayCutout"))
        assertTrue("CompanionBottomSheet must render botanical drag handle", sheetSource.contains("CompanionBottomSheetDragHandle"))
    }

    private fun assertPaletteMeetsAllEyeCareFloors(
        label: String,
        seedColor: Color,
    ) {
        for (isDark in listOf(false, true)) {
            for (frostedDepth in listOf(0f, 0.65f)) {
                val modeTag = "$label(dark=$isDark,frosted=$frostedDepth)"
                val palette = BotanicalPalette.forDynamicSeed(
                    seedColor = seedColor,
                    isDark = isDark,
                    frostedDepth = frostedDepth,
                )

                if (frostedDepth == 0f) {
                    assertEquals("$modeTag frostedCard must be opaque at 0f", 1f, palette.frostedCard.alpha, 1e-4f)
                    assertEquals("$modeTag frostedCardStrong must be opaque at 0f", 1f, palette.frostedCardStrong.alpha, 1e-4f)
                }

                val primaryOnBg = BotanicalPalette.contrastRatio(palette.textPrimary, palette.background)
                val primaryOnSurface = BotanicalPalette.contrastRatio(palette.textPrimary, palette.surface)
                val primaryOnCard = BotanicalPalette.contrastRatioOnSurface(
                    fg = palette.textPrimary,
                    surface = palette.frostedCard,
                    backdrop = palette.background,
                )
                val primaryOnCardStrong = BotanicalPalette.contrastRatioOnSurface(
                    fg = palette.textPrimary,
                    surface = palette.frostedCardStrong,
                    backdrop = palette.background,
                )

                val secondaryOnBg = BotanicalPalette.contrastRatio(palette.textSecondary, palette.background)
                val secondaryOnSurface = BotanicalPalette.contrastRatio(palette.textSecondary, palette.surface)
                val secondaryOnCard = BotanicalPalette.contrastRatioOnSurface(
                    fg = palette.textSecondary,
                    surface = palette.frostedCard,
                    backdrop = palette.background,
                )
                val secondaryOnCardStrong = BotanicalPalette.contrastRatioOnSurface(
                    fg = palette.textSecondary,
                    surface = palette.frostedCardStrong,
                    backdrop = palette.background,
                )

                val buttonContrast = BotanicalPalette.contrastRatio(palette.accentOnPrimary, palette.accentPrimary)
                val accentOnCardContrast = BotanicalPalette.contrastRatioOnSurface(
                    fg = palette.accentPrimary,
                    surface = palette.frostedCard,
                    backdrop = palette.background,
                )

                assertTrue("$modeTag primary/bg ($primaryOnBg) >= 11.0", primaryOnBg >= 11.0)
                assertTrue("$modeTag primary/surface ($primaryOnSurface) >= 11.0", primaryOnSurface >= 11.0)
                assertTrue("$modeTag primary/card ($primaryOnCard) >= 11.0", primaryOnCard >= 11.0)
                assertTrue("$modeTag primary/cardStrong ($primaryOnCardStrong) >= 11.0", primaryOnCardStrong >= 11.0)

                assertTrue("$modeTag secondary/bg ($secondaryOnBg) >= 6.2", secondaryOnBg >= 6.2)
                assertTrue("$modeTag secondary/surface ($secondaryOnSurface) >= 6.2", secondaryOnSurface >= 6.2)
                assertTrue("$modeTag secondary/card ($secondaryOnCard) >= 6.2", secondaryOnCard >= 6.2)
                assertTrue("$modeTag secondary/cardStrong ($secondaryOnCardStrong) >= 6.2", secondaryOnCardStrong >= 6.2)

                assertTrue("$modeTag button ($buttonContrast) >= 4.5", buttonContrast >= 4.5)
                assertTrue("$modeTag accent/card ($accentOnCardContrast) >= 4.5", accentOnCardContrast >= 4.5)
            }
        }
    }

    private fun buildAvatarPixels(primaryArgb: Int, secondaryArgb: Int, count: Int = 1024): IntArray =
        IntArray(count) { idx ->
            if (idx % 3 == 0) secondaryArgb else primaryArgb
        }

    private fun resolveMainJavaDir(): File {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
        )
        return candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate app/src/main/java from ${File(".").absolutePath}")
    }
}
