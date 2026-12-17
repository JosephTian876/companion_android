package com.companion.space.feature

import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.feature.map.MapStageViewModel
import com.companion.space.feature.map.RetainedMapWebViewHelper
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapThemeContractAndCleanupTest {

    @Test
    fun resolveCanonicalMapTheme_coversAllSixOfficialThemesAndFixesLightToCourtyard() {
        assertEquals(
            setOf("dawn", "courtyard", "dusk", "night", "walnut", "contrast"),
            RetainedMapWebViewHelper.CANONICAL_MAP_THEMES,
        )

        // Android default light -> courtyard (NEVER legacy "light" -> brown "dawn"), dark -> night
        assertEquals("courtyard", RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = false))
        assertEquals("night", RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = true))
        assertEquals("courtyard", RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = false, requestedTheme = "light"))
        assertEquals("night", RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = true, requestedTheme = "dark"))

        // All 6 canonical themes pass through 1:1 with exact light/dark scheme mapping
        val expectedSchemes = mapOf(
            "dawn" to false,
            "courtyard" to false,
            "dusk" to false,
            "night" to true,
            "walnut" to true,
            "contrast" to false,
        )
        expectedSchemes.forEach { (themeId, isDarkExpected) ->
            assertEquals(
                themeId,
                RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = !isDarkExpected, requestedTheme = themeId),
            )
            assertEquals(isDarkExpected, RetainedMapWebViewHelper.isDarkCanonicalTheme(themeId))
        }

        // Unsafe / unknown theme strings fall back cleanly without JS injection
        assertEquals(
            "courtyard",
            RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = false, requestedTheme = "';alert(1)//"),
        )
        assertEquals(
            "night",
            RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = true, requestedTheme = "unknown_theme"),
        )
    }

    @Test
    fun buildSetThemeScript_emitsCanonicalTokensAndAlignsMcOverlayActiveContract() {
        val lightScript = RetainedMapWebViewHelper.buildSetThemeScript(
            isDark = false,
            accentHex = "#2D6A4F",
            accentSoftHex = "#EAF2EC",
            surfaceHex = "#EEF3EE",
            backgroundHex = "#F6F8F5",
            textPrimaryHex = "#1B2821",
            textSecondaryHex = "#42554B",
            textFaintHex = "#5E7166",
        )

        assertTrue("Light mode must invoke with canonical 'courtyard'", lightScript.contains(")('courtyard',{"))
        assertTrue("Light mode must emit theme:'courtyard'", lightScript.contains("theme:'courtyard'"))
        assertTrue("Light mode must emit scheme:'light'", lightScript.contains("scheme:'light'"))
        assertFalse("Light mode must never pass legacy 'light' as dataset.theme", lightScript.contains(")('light',"))

        // Canonical CSS tokens only; old typo variables --mc-bg & --mc-text-muted are strictly gone
        assertTrue(lightScript.contains("'--mc-canvas',p.background"))
        assertTrue(lightScript.contains("'--mc-text-soft',p.textSecondary"))
        assertTrue(lightScript.contains("'--mc-text-faint',p.textFaint"))
        assertTrue(lightScript.contains("'--mc-accent',p.accent"))
        assertTrue(lightScript.contains("'--mc-accent-solid',p.accent"))
        assertTrue(lightScript.contains("'--mc-accent-soft',p.accentSoft"))
        assertTrue(lightScript.contains("'--mc-accent-quiet',p.accentSoft"))
        assertTrue(lightScript.contains("'--mc-surface',p.surface"))
        assertTrue(lightScript.contains("'--mc-text',p.textPrimary"))
        assertFalse(lightScript.contains("--mc-bg"))
        assertFalse(lightScript.contains("--mc-text-muted"))

        // Aligns with map-side mcOverlayActive contract (zero 500ms brown flash)
        assertTrue(lightScript.contains("r.dataset.mcOverlayActive==='true'"))
        assertTrue(lightScript.contains("r.dataset.mcPreOverlayTheme=m"))
        assertTrue(lightScript.contains("delete r.dataset.mcPreOverlayTheme"))
        assertTrue(lightScript.contains("window.__MC_ANDROID_LOCKED_THEME__=m"))
        assertFalse(
            "Android host theme sync must never claim mcOverlayActive='true'",
            lightScript.contains("mcOverlayActive='true'"),
        )

        // Dark walnut canonical theme produces dark scheme and preserves exact ID
        val walnutScript = RetainedMapWebViewHelper.buildSetThemeScript(
            isDark = true,
            backgroundHex = "#1D1A16",
            textSecondaryHex = "#B3AA99",
            embedTheme = "walnut",
        )
        assertTrue(walnutScript.contains(")('walnut',{"))
        assertTrue(walnutScript.contains("scheme:'dark'"))
        assertTrue(walnutScript.contains("dark:(p.scheme==='dark')"))

        // 9-token inline cleanup contract matches astrbot_plugin_map_companion so theme switches leave zero stale tokens
        assertEquals(9, RetainedMapWebViewHelper.NATIVE_INLINE_THEME_TOKENS.size)
        assertTrue(lightScript.contains("r.style.removeProperty(k)"))
        for (token in RetainedMapWebViewHelper.NATIVE_INLINE_THEME_TOKENS) {
            assertTrue("Cleanup loop must remove $token", lightScript.contains("'$token'"))
        }

        // URL theme rewrite & verification helpers keep cold-start/force-refresh theme in sync
        val baseLightUrl = "http://192.168.1.10:6322/map/?embed=android&theme=courtyard"
        assertTrue(SafeWebViewProxyHelper.hasExpectedEmbedTheme(baseLightUrl, "courtyard"))
        assertFalse(SafeWebViewProxyHelper.hasExpectedEmbedTheme(baseLightUrl, "night"))
        assertEquals(
            "http://192.168.1.10:6322/map/?embed=android&theme=night",
            SafeWebViewProxyHelper.withEmbedTheme(baseLightUrl, "night"),
        )
    }

    @Test
    fun buildEmbeddedMapUrl_usesCanonicalCourtyardAndNightThemes() {
        assertEquals(
            "http://192.168.1.10:6322/map/?embed=android&theme=courtyard",
            SafeWebViewProxyHelper.buildEmbeddedMapUrl("http://192.168.1.10:6322/", isDarkTheme = false),
        )
        assertEquals(
            "http://192.168.1.10:6322/map/?embed=android&theme=night",
            SafeWebViewProxyHelper.buildEmbeddedMapUrl("http://192.168.1.10:6322/", isDarkTheme = true),
        )
        assertEquals(
            "http://192.168.1.10:6322/map/?embed=android&theme=walnut",
            SafeWebViewProxyHelper.buildEmbeddedMapUrl(
                baseUrl = "http://192.168.1.10:6322/",
                isDarkTheme = true,
                canonicalTheme = "walnut",
            ),
        )
    }

    @Test
    fun mapStageViewModel_noLongerConstructsIdleSafeWebViewResourceInterceptor() {
        val interceptorFields = MapStageViewModel::class.java.declaredFields.filter {
            it.type == SafeWebViewResourceInterceptor::class.java
        }
        assertTrue(
            "Dead SafeWebViewResourceInterceptor field must be removed from MapStageViewModel",
            interceptorFields.isEmpty(),
        )
        val okHttpParams = MapStageViewModel::class.java.declaredConstructors.flatMap { ctor ->
            ctor.parameterTypes.filter { it == OkHttpClient::class.java }
        }
        assertTrue(
            "Unused OkHttpClient constructor parameter must be removed from MapStageViewModel",
            okHttpParams.isEmpty(),
        )
    }
}
