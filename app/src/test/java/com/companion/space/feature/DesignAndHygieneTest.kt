package com.companion.space.feature

import androidx.compose.ui.text.font.FontFamily
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.ThemeMode
import com.companion.space.feature.map.MapStageTab
import com.companion.space.feature.map.formatMapCalibrationLabel
import com.companion.space.feature.settings.BackgroundKeepAliveCopy
import com.companion.space.feature.settings.mapCalibrationHelperCaption
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.BotanicalTypography
import com.companion.space.ui.theme.resolveDarkTheme
import com.companion.space.widget.WidgetDisplaySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DesignAndHygieneTest {

    @Test
    fun darkModePalette_meetsStrictWcagContrastThresholds_andUsesOpaqueCards() {
        val dark = BotanicalPalette.DarkColors

        assertEquals(1f, dark.frostedCard.alpha, 1e-4f)
        assertEquals(1f, dark.frostedCardStrong.alpha, 1e-4f)
        assertEquals(1f, dark.warmLampSoft.alpha, 1e-4f)
        assertEquals(1f, dark.accentSoft.alpha, 1e-4f)
        assertEquals(1f, dark.coralAlertSoft.alpha, 1e-4f)

        val primaryOnBg = BotanicalPalette.contrastRatio(dark.textPrimary, dark.background)
        val primaryOnSurface = BotanicalPalette.contrastRatio(dark.textPrimary, dark.surface)
        val primaryOnCard = BotanicalPalette.contrastRatioOnSurface(
            fg = dark.textPrimary,
            surface = dark.frostedCard,
            backdrop = dark.background,
        )

        val secondaryOnBg = BotanicalPalette.contrastRatio(dark.textSecondary, dark.background)
        val secondaryOnSurface = BotanicalPalette.contrastRatio(dark.textSecondary, dark.surface)
        val secondaryOnCard = BotanicalPalette.contrastRatioOnSurface(
            fg = dark.textSecondary,
            surface = dark.frostedCard,
            backdrop = dark.background,
        )

        assertTrue("Dark primary on background ($primaryOnBg) must be >= 11.0", primaryOnBg >= 11.0)
        assertTrue("Dark primary on surface ($primaryOnSurface) must be >= 11.0", primaryOnSurface >= 11.0)
        assertTrue("Dark primary on card ($primaryOnCard) must be >= 11.0", primaryOnCard >= 11.0)

        assertTrue("Dark secondary on background ($secondaryOnBg) must be >= 6.2", secondaryOnBg >= 6.2)
        assertTrue("Dark secondary on surface ($secondaryOnSurface) must be >= 6.2", secondaryOnSurface >= 6.2)
        assertTrue("Dark secondary on card ($secondaryOnCard) must be >= 6.2", secondaryOnCard >= 6.2)
    }

    @Test
    fun lightModePalette_meetsStrictWcagContrastThresholds_andUsesOpaqueCards() {
        val light = BotanicalPalette.LightColors

        assertEquals(1f, light.frostedCard.alpha, 1e-4f)
        assertEquals(1f, light.frostedCardStrong.alpha, 1e-4f)
        assertEquals(1f, light.warmLampSoft.alpha, 1e-4f)
        assertEquals(1f, light.accentSoft.alpha, 1e-4f)
        assertEquals(1f, light.coralAlertSoft.alpha, 1e-4f)

        val primaryOnBg = BotanicalPalette.contrastRatio(light.textPrimary, light.background)
        val primaryOnSurface = BotanicalPalette.contrastRatio(light.textPrimary, light.surface)
        val primaryOnCard = BotanicalPalette.contrastRatioOnSurface(
            fg = light.textPrimary,
            surface = light.frostedCard,
            backdrop = light.background,
        )

        val secondaryOnBg = BotanicalPalette.contrastRatio(light.textSecondary, light.background)
        val secondaryOnSurface = BotanicalPalette.contrastRatio(light.textSecondary, light.surface)
        val secondaryOnCard = BotanicalPalette.contrastRatioOnSurface(
            fg = light.textSecondary,
            surface = light.frostedCard,
            backdrop = light.background,
        )

        assertTrue("Light primary on background ($primaryOnBg) must be >= 11.0", primaryOnBg >= 11.0)
        assertTrue("Light primary on surface ($primaryOnSurface) must be >= 11.0", primaryOnSurface >= 11.0)
        assertTrue("Light primary on card ($primaryOnCard) must be >= 11.0", primaryOnCard >= 11.0)

        assertTrue("Light secondary on background ($secondaryOnBg) must be >= 6.2", secondaryOnBg >= 6.2)
        assertTrue("Light secondary on surface ($secondaryOnSurface) must be >= 6.2", secondaryOnSurface >= 6.2)
        assertTrue("Light secondary on card ($secondaryOnCard) must be >= 6.2", secondaryOnCard >= 6.2)
    }

    @Test
    fun typography_enforcesSansSerifAndReadableFloorAtLeast12sp_andAtmosphereThemeResolves() {
        val styles = listOf(
            BotanicalTypography.displaySmall,
            BotanicalTypography.headlineMedium,
            BotanicalTypography.headlineSmall,
            BotanicalTypography.titleLarge,
            BotanicalTypography.titleMedium,
            BotanicalTypography.titleSmall,
            BotanicalTypography.bodyLarge,
            BotanicalTypography.bodyMedium,
            BotanicalTypography.bodySmall,
            BotanicalTypography.labelLarge,
            BotanicalTypography.labelMedium,
            BotanicalTypography.labelSmall,
        )
        styles.forEach { style ->
            assertTrue("Font size ${style.fontSize.value}sp must be >= 12sp", style.fontSize.value >= 12f)
            assertEquals("Typography must strictly use SansSerif", FontFamily.SansSerif, style.fontFamily)
        }

        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemDark = false, companionIsNight = false))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemDark = true, companionIsNight = true))
        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemDark = true, companionIsNight = false))
        assertTrue(resolveDarkTheme(ThemeMode.ATMOSPHERE_AUTO, systemDark = false, companionIsNight = true))
        assertFalse(resolveDarkTheme(ThemeMode.ATMOSPHERE_AUTO, systemDark = true, companionIsNight = false))
    }

    @Test
    fun unpairedPresenceAndWidgetDefaults_containZeroHardcodedCityOrWeather() {
        val defaultPresence = CompanionPresence()
        assertEquals("", defaultPresence.localCity)
        assertEquals("", defaultPresence.timezone)
        assertEquals("", defaultPresence.weather.label)

        val defaultWidget = WidgetDisplaySnapshot()
        assertEquals("", defaultWidget.companionCity)
        assertEquals("", defaultWidget.companionWeatherLabel)
    }

    @Test
    fun universalKeepAliveAndLocationCopy_areFreeOfOemAssumptionsAndJargon() {
        val allKeepAlive = listOf(
            BackgroundKeepAliveCopy.CARD_TITLE,
            BackgroundKeepAliveCopy.CARD_SUBTITLE,
            BackgroundKeepAliveCopy.ADAPTED_CHIP,
            BackgroundKeepAliveCopy.STEP_BATTERY_TITLE,
            BackgroundKeepAliveCopy.STEP_BATTERY_OK,
            BackgroundKeepAliveCopy.STEP_BATTERY_HINT,
            BackgroundKeepAliveCopy.STEP_NOTIFY_TITLE,
            BackgroundKeepAliveCopy.STEP_LOCATION_TITLE,
            BackgroundKeepAliveCopy.STEP_LOCATION_OK,
            BackgroundKeepAliveCopy.STEP_LOCATION_HINT,
        ).joinToString(" ")

        assertTrue(allKeepAlive.contains("后台常驻与系统权限体检"))
        assertTrue(allKeepAlive.contains("始终允许"))
        assertFalse(allKeepAlive.contains("Doze", ignoreCase = true))

        // Map tabs have concise 4-char labels with zero emojis
        assertEquals(listOf("陪伴地图", "室内空间", "位置隐私"), MapStageTab.entries.map { it.label })

        // Human-friendly map calibration copy with zero WGS-84 / GCJ-02 raw labels
        for (mode in CoordSystemMode.entries) {
            val helper = mapCalibrationHelperCaption(mode)
            val label = formatMapCalibrationLabel(null, mode)
            assertFalse("Helper should not expose raw WGS-84: $helper", helper.contains("WGS", ignoreCase = true))
            assertFalse("Helper should not expose raw GCJ-02: $helper", helper.contains("GCJ", ignoreCase = true))
            assertFalse("Label should not expose raw WGS-84: $label", label.contains("WGS", ignoreCase = true))
            assertFalse("Label should not expose raw GCJ-02: $label", label.contains("GCJ", ignoreCase = true))
        }
    }

    @Test
    fun securityHygieneDetectors_catchNeutralSyntheticViolationsAndAllowDocPlaceholders() {
        // Hardcoded non-placeholder private / CGNAT IPv4 literals
        assertTrue(containsForbiddenPrivateIp("http://100.64.12.34:6322"))
        assertTrue(containsForbiddenPrivateIp("http://192.168.42.99:6322"))
        assertTrue(containsForbiddenPrivateIp("http://10.20.30.40:6322"))
        assertFalse(containsForbiddenPrivateIp("http://192.168.1.10:6322"))
        assertFalse(containsForbiddenPrivateIp("Tailscale CGNAT (100.64.0.0/10)"))
        assertFalse(containsForbiddenPrivateIp("127.0.0.1"))

        // Hardcoded secrets / tokens / private key headers
        assertTrue(containsForbiddenSecret("token = \"ghp_ExampleTokenPlaceholder1234567890abcd\""))
        assertTrue(containsForbiddenSecret("key = \"github_pat_Example1234567890abcdef1234\""))
        assertTrue(containsForbiddenSecret("-----BEGIN RSA PRIVATE KEY-----"))
        assertFalse(containsForbiddenSecret("Authorization: Bearer <token>"))

        // Windows absolute drive paths
        assertTrue(containsForbiddenWindowsDrivePath("C:\\Users\\alice\\project"))
        assertTrue(containsForbiddenWindowsDrivePath("D:\\workspace\\demo"))
        assertFalse(containsForbiddenWindowsDrivePath("app/src/main/java/com/companion/space"))

        // Copyleft GPL / AGPL declarations
        assertTrue(containsForbiddenCopyleftLicense("Licensed under the GNU General Public License v3"))
        assertTrue(containsForbiddenCopyleftLicense("SPDX-License-Identifier: AGPL-3.0-only"))
        assertFalse(containsForbiddenCopyleftLicense("Licensed under the MIT License and Apache-2.0"))
        assertFalse(containsForbiddenCopyleftLicense("\"/META-INF/{AL2.0,LGPL2.1}\""))
    }

    @Test
    fun repoSourceTestsAndDocs_containZeroSecurityPrivacyGplOrHygieneViolations() {
        val mainDir = resolveAppMainDir().canonicalFile
        val repoRoot = mainDir.parentFile!!.parentFile!!.parentFile!!

        // Internal handoff documents must never exist in the public tree
        assertFalse(
            "Internal handoff document docs/HANDOFF.md must not exist in public release",
            File(repoRoot, "docs/HANDOFF.md").exists(),
        )

        val forbiddenMainOnlyTileTokens = listOf(
            "carto" + "cdn",
            "basemaps." + "carto",
        )
        val forbiddenInternalMarkers = listOf(
            "w6-and-core-gate",
            "Hot-Deploy",
            "Blueprint 2",
            "Blueprint 3",
            "M-3 #",
            "Track 1",
            "Track 2",
            "Track 3",
            "HANDOFF.md",
        )
        val forbiddenUiJargon = listOf(
            "陪伴" + "网关",
            "移动" + "网关",
            "程序" + "硬封锁",
            "载荷" + "预览",
        )
        val forbiddenBotRegex = Regex("(?<![A-Za-z])Bot(?![A-Za-z])")
        val forbiddenSegmented = "SingleChoice" + "SegmentedButtonRow"
        val forbiddenVerboseScanButton = "打开全屏" + "扫一扫"

        val allScannedFiles = buildList {
            File(mainDir, "java").walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { add(it) }
            File(mainDir, "AndroidManifest.xml").takeIf { it.exists() }?.let { add(it) }
            File(mainDir, "res/values/strings.xml").takeIf { it.exists() }?.let { add(it) }
            File(repoRoot, "app/build.gradle.kts").takeIf { it.exists() }?.let { add(it) }
            File(repoRoot, "app/src/test/java").walkTopDown()
                .filter { it.isFile && it.extension == "kt" && it.name != "DesignAndHygieneTest.kt" }
                .forEach { add(it) }
            listOf("README.md", "RELEASE_NOTES.md", "PRIVACY.md", "THIRD_PARTY_NOTICES.md").forEach { docName ->
                File(repoRoot, docName).takeIf { it.exists() }?.let { add(it) }
            }
        }

        assertTrue("Expected source files to scan", allScannedFiles.isNotEmpty())
        val violations = mutableListOf<String>()

        allScannedFiles.forEach { file ->
            val normalizedPath = file.path.replace('\\', '/')
            val isMainSrc = normalizedPath.contains("/src/main/")
            val isGradleScript = normalizedPath.endsWith("/app/build.gradle.kts")
            val isRootDoc = file.parentFile?.canonicalFile == repoRoot.canonicalFile && file.extension == "md"
            val isUiOrFeature = isMainSrc && (
                normalizedPath.contains("/ui/") ||
                    normalizedPath.contains("/feature/") ||
                    normalizedPath.endsWith("/strings.xml")
                )

            file.readLines().forEachIndexed { idx, line ->
                val lineNo = idx + 1
                val trimmed = line.trim()
                val isCommentLine = trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")

                if (containsForbiddenSecret(line)) {
                    violations += "${file.name}:$lineNo contains potential hardcoded secret/token -> $trimmed"
                }
                if (containsForbiddenWindowsDrivePath(line)) {
                    violations += "${file.name}:$lineNo contains Windows absolute drive path -> $trimmed"
                }
                if (containsForbiddenCopyleftLicense(line)) {
                    violations += "${file.name}:$lineNo contains forbidden copyleft/GPL license marker -> $trimmed"
                }
                if ((isMainSrc || isRootDoc) && containsForbiddenPrivateIp(line)) {
                    violations += "${file.name}:$lineNo contains non-placeholder hardcoded private IP -> $trimmed"
                }
                if (isMainSrc || isGradleScript || isRootDoc) {
                    forbiddenInternalMarkers.forEach { marker ->
                        if (line.contains(marker, ignoreCase = false)) {
                            violations += "${file.name}:$lineNo contains internal dev marker '$marker' -> $trimmed"
                        }
                    }
                }
                if (isUiOrFeature) {
                    if (forbiddenBotRegex.containsMatchIn(line)) {
                        violations += "${file.name}:$lineNo contains forbidden standalone Bot token -> $trimmed"
                    }
                    if (!isCommentLine) {
                        forbiddenUiJargon.forEach { jargon ->
                            if (line.contains(jargon)) {
                                violations += "${file.name}:$lineNo contains forbidden engineering jargon '$jargon' -> $trimmed"
                            }
                        }
                    }
                }
                if (isMainSrc) {
                    forbiddenMainOnlyTileTokens.forEach { token ->
                        if (line.contains(token, ignoreCase = true)) {
                            violations += "${file.name}:$lineNo contains forbidden tile CDN token -> $trimmed"
                        }
                    }
                    if (line.contains(forbiddenSegmented)) {
                        violations += "${file.name}:$lineNo still uses legacy $forbiddenSegmented -> $trimmed"
                    }
                    if (line.contains(forbiddenVerboseScanButton)) {
                        violations += "${file.name}:$lineNo still uses verbose $forbiddenVerboseScanButton -> $trimmed"
                    }
                }
            }
        }

        val pairingScreenFile = File(mainDir, "java/com/companion/space/feature/pairing/PairingScreen.kt")
        val pairingScreenSource = pairingScreenFile.readText()
        assertTrue(
            "PairingScreen primary scan CTA should be concise 「扫一扫」",
            pairingScreenSource.contains("text = \"扫一扫\"") && pairingScreenSource.contains("「扫一扫」"),
        )

        assertTrue(
            "Hygiene violations found:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    private fun resolveAppMainDir(): File {
        val candidates = listOf(
            File("src/main"),
            File("app/src/main"),
        )
        return candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate app/src/main from working directory ${File(".").absolutePath}")
    }

    companion object {
        private val PRIVATE_IPV4_REGEX = Regex(
            """\b(?:10\.\d{1,3}\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3})\b""",
        )
        private val ALLOWED_DOC_PLACEHOLDER_IPS = setOf(
            "10.0.0.0",
            "10.0.0.1",
            "10.0.2.2",
            "172.16.0.0",
            "172.31.255.255",
            "192.168.0.0",
            "192.168.1.1",
            "192.168.1.5",
            "192.168.1.10",
            "192.168.1.256",
            "192.168.1.999",
            "100.64.0.0",
            "100.64.0.1",
            "100.64.1.2",
            "100.127.255.255",
        )
        private val SECRET_TOKEN_REGEX = Regex(
            """(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AIza[0-9A-Za-z_-]{35}|sk-[A-Za-z0-9]{20,}|-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----)""",
        )
        private val WINDOWS_DRIVE_PATH_REGEX = Regex(
            """(?i)(?<![A-Za-z0-9_])[C-Z]:\\(?:Users|Documents|Desktop|Program Files|Work|Workspace|Projects|Dev[A-Za-z0-9_-]*|Temp)\\""",
        )
        private val COPYLEFT_GPL_REGEX = Regex(
            """(?i)(?:GNU\s+(?:General\s+Public|Affero\s+General\s+Public)\s+License|\bA?GPLv?[23]\b|\bA?GPL-[23]\.0\b)""",
        )

        internal fun containsForbiddenPrivateIp(line: String): Boolean =
            PRIVATE_IPV4_REGEX.findAll(line).any { match ->
                match.value !in ALLOWED_DOC_PLACEHOLDER_IPS
            }

        internal fun containsForbiddenSecret(line: String): Boolean =
            SECRET_TOKEN_REGEX.containsMatchIn(line)

        internal fun containsForbiddenWindowsDrivePath(line: String): Boolean =
            WINDOWS_DRIVE_PATH_REGEX.containsMatchIn(line)

        internal fun containsForbiddenCopyleftLicense(line: String): Boolean =
            COPYLEFT_GPL_REGEX.containsMatchIn(line)
    }
}
