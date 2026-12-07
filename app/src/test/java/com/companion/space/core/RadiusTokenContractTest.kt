package com.companion.space.core

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.companion.space.ui.components.CardHeaderRhythmSpec
import com.companion.space.ui.components.CompanionBottomSheetDefaults
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalShapes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Automated design-token and static source-code regression guards for the unified rounded-corner
 * scale (`8 / 12 / 16 / 20 / 24 dp` + [CircleShape]) across Compose screens, shared components,
 * and Jetpack Glance desktop widgets.
 */
class RadiusTokenContractTest {

    private val unitDensity = Density(density = 1f, fontScale = 1f)
    private val sampleBox = Size(200f, 200f)

    @Test
    fun botanicalRadiusAndShapes_followExact4dpHarmonicScaleAndConcentricInvariants() {
        // Exact 4dp harmonic progression
        assertEquals(8.dp, BotanicalRadius.Control)
        assertEquals(12.dp, BotanicalRadius.SubCard)
        assertEquals(16.dp, BotanicalRadius.Panel)
        assertEquals(20.dp, BotanicalRadius.GlassCard)
        assertEquals(24.dp, BotanicalRadius.Stage)

        // Concentric optical nesting invariants (outer - inset == inner)
        assertEquals(BotanicalRadius.SubCard, BotanicalRadius.Panel - 4.dp)
        assertEquals(BotanicalRadius.SubCard, BotanicalRadius.GlassCard - 8.dp)
        assertEquals(BotanicalRadius.SubCard, BotanicalRadius.Stage - 12.dp)
        assertEquals(BotanicalRadius.NavIslandInner, BotanicalRadius.NavIslandOuter - 8.dp)

        // Material 3 BotanicalShapes exact corner dimensions
        assertUniformCornerDp(BotanicalShapes.extraSmall, 8f)
        assertUniformCornerDp(BotanicalShapes.small, 12f)
        assertUniformCornerDp(BotanicalShapes.medium, 16f)
        assertUniformCornerDp(BotanicalShapes.large, 20f)
        assertUniformCornerDp(BotanicalShapes.extraLarge, 24f)

        // Shared sheet & pill defaults bound to unified tokens
        assertEquals(BotanicalRadius.Stage, CompanionBottomSheetDefaults.TopCornerRadius)
        assertEquals(BotanicalRadius.TopSheetShape, CompanionBottomSheetDefaults.SheetShape)
        assertEquals(CircleShape, BotanicalRadius.PillShape)
        assertEquals(CircleShape, CardHeaderRhythmSpec.PillShape)
    }

    @Test
    fun sourceTree_hasZeroRawNumericRoundedCornerShape_zero999Dp_andActiveMaterialShapesUsage() {
        val sourceRoot = File(resolveMainJavaDir(), "com/companion/space")
        assertTrue("Expected source root at ${sourceRoot.absolutePath}", sourceRoot.isDirectory)

        val ktFiles = sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected Kotlin source files under ${sourceRoot.absolutePath}", ktFiles.size >= 40)

        val rawNumericRoundedCornerRegex = Regex("""RoundedCornerShape\([^)]*\d+\s*\.dp[^)]*\)""")
        val pill999Regex = Regex("""999\s*\.dp""")
        val materialShapesRegex = Regex("""MaterialTheme\.shapes\.(extraSmall|small|medium|large|extraLarge)\b""")

        val rawRoundedViolations = mutableListOf<String>()
        val pill999Violations = mutableListOf<String>()
        var materialShapesCallSites = 0
        var materialShapesFiles = 0

        for (file in ktFiles) {
            val rel = file.relativeTo(sourceRoot).invariantSeparatorsPath
            val content = file.readText()
            val lines = content.lines()

            val shapesMatches = materialShapesRegex.findAll(content).count()
            if (shapesMatches > 0) {
                materialShapesFiles++
                materialShapesCallSites += shapesMatches
            }

            lines.forEachIndexed { idx, line ->
                if (pill999Regex.containsMatchIn(line)) {
                    pill999Violations += "$rel:${idx + 1}: ${line.trim()}"
                }
                if (rel != "ui/theme/BotanicalRadius.kt" && rawNumericRoundedCornerRegex.containsMatchIn(line)) {
                    rawRoundedViolations += "$rel:${idx + 1}: ${line.trim()}"
                }
            }
        }

        assertTrue(
            "Found forbidden 999.dp pill radius literals (use CircleShape instead):\n${pill999Violations.joinToString("\n")}",
            pill999Violations.isEmpty(),
        )
        assertTrue(
            "Found raw numeric RoundedCornerShape(...) outside BotanicalRadius.kt " +
                "(use MaterialTheme.shapes.*, BotanicalRadius.*, or CircleShape):\n${rawRoundedViolations.joinToString("\n")}",
            rawRoundedViolations.isEmpty(),
        )
        assertTrue(
            "Expected MaterialTheme.shapes.* to be actively consumed across UI screens " +
                "(found $materialShapesCallSites call sites in $materialShapesFiles files)",
            materialShapesCallSites >= 200 && materialShapesFiles >= 30,
        )
    }

    @Test
    fun allThreeGlanceWidgets_unifyOuterFrameToStage24dp_andUseZeroRawNumericCornerRadii() {
        val widgetDir = File(resolveMainJavaDir(), "com/companion/space/widget")
        val widgetFiles = listOf(
            "CompanionDashboardWidget.kt",
            "CompanionDualCityWidget.kt",
            "CompanionMiniWidget.kt",
        )
        val rawWidgetCornerRegex = Regex("""\.cornerRadius\(\s*\d+""")

        for (name in widgetFiles) {
            val file = File(widgetDir, name)
            assertTrue("Expected Glance widget file ${file.absolutePath}", file.isFile)
            val content = file.readText()

            assertTrue(
                "$name must unify outer frame to BotanicalRadius.Stage (24.dp)",
                content.contains(".cornerRadius(BotanicalRadius.Stage)"),
            )

            val rawHits = content.lines().mapIndexedNotNull { idx, line ->
                if (rawWidgetCornerRegex.containsMatchIn(line)) "$name:${idx + 1}: ${line.trim()}" else null
            }
            assertTrue(
                "$name must not hardcode raw numeric .cornerRadius(...):\n${rawHits.joinToString("\n")}",
                rawHits.isEmpty(),
            )
        }
    }

    private fun assertUniformCornerDp(shape: CornerBasedShape, expectedDp: Float) {
        assertEquals(expectedDp, shape.topStart.toPx(sampleBox, unitDensity), 0.01f)
        assertEquals(expectedDp, shape.topEnd.toPx(sampleBox, unitDensity), 0.01f)
        assertEquals(expectedDp, shape.bottomEnd.toPx(sampleBox, unitDensity), 0.01f)
        assertEquals(expectedDp, shape.bottomStart.toPx(sampleBox, unitDensity), 0.01f)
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
