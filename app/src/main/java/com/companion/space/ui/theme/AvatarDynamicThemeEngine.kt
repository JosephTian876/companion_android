package com.companion.space.ui.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Perceptual OKLCH color coordinates (`L` in 0..1, `C` >= 0, `h` in 0..360 degrees).
 */
@Immutable
data class OklchColor(
    val l: Double,
    val c: Double,
    val h: Double,
)

/**
 * Summary of an extracted seed color from a companion portrait or wallpaper.
 */
@Immutable
data class AvatarSeedExtractionResult(
    val seedColor: Color,
    val oklch: OklchColor,
    val isAchromatic: Boolean,
    val sampledPixels: Int,
)

/**
 * Clean-room perceptual OKLCH seed-color extractor & WCAG-calibrated Botanical palette generator.
 *
 * Extracts a harmonious seed hue from any companion portrait (dark, neon, pastel, warm, cool, or
 * monochrome) and synthesizes complete Light & Dark [BotanicalColors] while strictly enforcing
 * Companion Space's eye-care contrast floors:
 * - Primary text on background/surface/card >= 11.0:1
 * - Secondary text on background/surface/card >= 6.2:1
 * - Button foreground (`accentOnPrimary` on `accentPrimary`) >= 4.5:1
 * - Accent foreground (`accentPrimary` on card) >= 4.5:1
 */
object AvatarDynamicThemeEngine {

    const val MIN_PRIMARY_TEXT_CONTRAST = 11.0
    const val MIN_SECONDARY_TEXT_CONTRAST = 6.2
    const val MIN_TERTIARY_TEXT_CONTRAST = 4.5
    const val MIN_ACCENT_BUTTON_CONTRAST = 4.5
    const val MIN_ACCENT_ON_CARD_CONTRAST = 4.5

    // Comfortable target headroom above strict WCAG floor so rounding/compositing never dips below.
    private const val TARGET_PRIMARY_TEXT_CONTRAST = 11.8
    private const val TARGET_SECONDARY_TEXT_CONTRAST = 6.8
    private const val TARGET_TERTIARY_TEXT_CONTRAST = 4.8
    private const val TARGET_LIGHT_ACCENT_CONTRAST = 5.2
    private const val TARGET_DARK_ACCENT_CONTRAST = 5.6
    private const val TARGET_ACCENT_ON_CARD_CONTRAST = 4.8

    private const val HUE_BINS = 36
    private const val ACHROMATIC_CHROMA_THRESHOLD = 0.032
    private const val MAX_SAMPLE_PIXELS = 4096
    private const val MAX_DECODE_DIMENSION_PX = 96

    // Default calm cool-graphite hue for pure grayscale / black-and-white portraits.
    private const val MONOCHROME_FALLBACK_HUE = 232.0
    private const val MONOCHROME_ACCENT_CHROMA = 0.022

    /**
     * Converts a Compose [Color] (sRGB) to perceptual [OklchColor].
     */
    fun colorToOklch(color: Color): OklchColor =
        rgbToOklch(color.red.toDouble(), color.green.toDouble(), color.blue.toDouble())

    /**
     * Converts normalized sRGB components (`0.0..1.0`) to perceptual [OklchColor].
     */
    fun rgbToOklch(r: Double, g: Double, b: Double): OklchColor {
        val lr = srgbToLinear(r)
        val lg = srgbToLinear(g)
        val lb = srgbToLinear(b)

        val l = 0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb
        val m = 0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb
        val s = 0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb

        val lCbrt = cbrt(l.coerceAtLeast(0.0))
        val mCbrt = cbrt(m.coerceAtLeast(0.0))
        val sCbrt = cbrt(s.coerceAtLeast(0.0))

        val okL = 0.2104542553 * lCbrt + 0.7936177850 * mCbrt - 0.0040720468 * sCbrt
        val okA = 1.9779984951 * lCbrt - 2.4285922050 * mCbrt + 0.4505937099 * sCbrt
        val okB = 0.0259040371 * lCbrt + 0.7827717662 * mCbrt - 0.8086757660 * sCbrt

        val chroma = hypot(okA, okB)
        val hueRad = atan2(okB, okA)
        val hueDeg = ((hueRad * 180.0 / PI) + 360.0) % 360.0
        return OklchColor(
            l = okL.coerceIn(0.0, 1.0),
            c = chroma.coerceAtLeast(0.0),
            h = hueDeg,
        )
    }

    /**
     * Converts perceptual [OklchColor] back to an in-gamut opaque sRGB [Color], binary-searching
     * chroma downward when necessary so lightness and hue never visibly shift.
     */
    fun oklchToColor(l: Double, c: Double, h: Double, alpha: Float = 1f): Color {
        val clampedL = l.coerceIn(0.0, 1.0)
        val normalizedH = ((h % 360.0) + 360.0) % 360.0
        val targetC = c.coerceAtLeast(0.0)
        val hRad = normalizedH * PI / 180.0
        val cosH = cos(hRad)
        val sinH = sin(hRad)

        fun linearRgb(chroma: Double): Triple<Double, Double, Double> {
            val a = chroma * cosH
            val b = chroma * sinH
            val lCbrt = clampedL + 0.3963377774 * a + 0.2158037573 * b
            val mCbrt = clampedL - 0.1055613458 * a - 0.0638541728 * b
            val sCbrt = clampedL - 0.0894841775 * a - 1.2914855480 * b

            val lLin = lCbrt * lCbrt * lCbrt
            val mLin = mCbrt * mCbrt * mCbrt
            val sLin = sCbrt * sCbrt * sCbrt

            val rLin = +4.0767416621 * lLin - 3.3077115913 * mLin + 0.2309699292 * sLin
            val gLin = -1.2684380046 * lLin + 2.6097574011 * mLin - 0.3413193965 * sLin
            val bLin = -0.0041960863 * lLin - 0.7034186147 * mLin + 1.7076147010 * sLin
            return Triple(rLin, gLin, bLin)
        }

        fun inGamut(rgb: Triple<Double, Double, Double>): Boolean =
            rgb.first in -1e-6..1.000001 &&
                rgb.second in -1e-6..1.000001 &&
                rgb.third in -1e-6..1.000001

        val direct = linearRgb(targetC)
        val finalLinear = if (inGamut(direct) || targetC <= 1e-6) {
            direct
        } else {
            var lo = 0.0
            var hi = targetC
            var best = linearRgb(0.0)
            repeat(18) {
                val mid = (lo + hi) * 0.5
                val candidate = linearRgb(mid)
                if (inGamut(candidate)) {
                    best = candidate
                    lo = mid
                } else {
                    hi = mid
                }
            }
            best
        }

        val sr = linearToSrgb(finalLinear.first.coerceIn(0.0, 1.0)).toFloat().coerceIn(0f, 1f)
        val sg = linearToSrgb(finalLinear.second.coerceIn(0.0, 1.0)).toFloat().coerceIn(0f, 1f)
        val sb = linearToSrgb(finalLinear.third.coerceIn(0.0, 1.0)).toFloat().coerceIn(0f, 1f)
        return Color(red = sr, green = sg, blue = sb, alpha = alpha.coerceIn(0f, 1f))
    }

    /**
     * Pure JVM-testable seed color extractor operating directly on an ARGB pixel buffer.
     * Favors perceptually salient chromatic hues while gracefully handling monochrome portraits.
     */
    fun extractSeedFromArgbPixels(pixels: IntArray): AvatarSeedExtractionResult {
        if (pixels.isEmpty()) {
            val fallback = BotanicalPalette.LightSageAccent
            val lch = colorToOklch(fallback)
            return AvatarSeedExtractionResult(fallback, lch, isAchromatic = false, sampledPixels = 0)
        }

        val stride = max(1, pixels.size / MAX_SAMPLE_PIXELS)
        val totalSlots = HUE_BINS * 2 // 36 hue sectors x 2 lightness bands (deep vs bright)
        val binCount = IntArray(totalSlots)
        val binWeight = DoubleArray(totalSlots)
        val binSumL = DoubleArray(totalSlots)
        val binSumA = DoubleArray(totalSlots)
        val binSumB = DoubleArray(totalSlots)
        val binSumC = DoubleArray(totalSlots)

        var opaqueCount = 0
        var sumGrayL = 0.0

        var i = 0
        while (i < pixels.size) {
            val argb = pixels[i]
            i += stride
            val a = (argb ushr 24) and 0xFF
            if (a < 128) continue

            val r = ((argb ushr 16) and 0xFF) / 255.0
            val g = ((argb ushr 8) and 0xFF) / 255.0
            val b = (argb and 0xFF) / 255.0
            val lch = rgbToOklch(r, g, b)
            opaqueCount++
            sumGrayL += lch.l

            if (lch.c >= ACHROMATIC_CHROMA_THRESHOLD) {
                val hueIdx = (((lch.h / 360.0) * HUE_BINS).toInt()).coerceIn(0, HUE_BINS - 1)
                val band = if (lch.l >= 0.56) 1 else 0
                val slot = hueIdx * 2 + band

                // Peak perceptual appeal in mid-tones; softly down-weight near-black & near-white.
                val lightnessAppeal = when {
                    lch.l < 0.14 -> 0.20
                    lch.l > 0.94 -> 0.22
                    lch.l in 0.30..0.78 -> 1.0
                    lch.l < 0.30 -> 0.20 + 0.80 * ((lch.l - 0.14) / 0.16)
                    else -> 0.22 + 0.78 * ((0.94 - lch.l) / 0.16)
                }
                val chromaWeight = 0.35 + (lch.c * 5.2).coerceAtMost(1.8)
                val w = lightnessAppeal * chromaWeight
                val hRad = lch.h * PI / 180.0

                binCount[slot]++
                binWeight[slot] += w
                binSumL[slot] += lch.l * w
                binSumA[slot] += (lch.c * cos(hRad)) * w
                binSumB[slot] += (lch.c * sin(hRad)) * w
                binSumC[slot] += lch.c * w
            }
        }

        if (opaqueCount == 0) {
            val fallback = BotanicalPalette.LightSageAccent
            return AvatarSeedExtractionResult(fallback, colorToOklch(fallback), isAchromatic = false, sampledPixels = 0)
        }

        val minChromaticPixels = max(1, (opaqueCount * 0.025).roundToInt())
        var bestSlot = -1
        var bestScore = -1.0
        for (slot in 0 until totalSlots) {
            val count = binCount[slot]
            if (count < minChromaticPixels) continue
            val avgC = binSumC[slot] / binWeight[slot].coerceAtLeast(1e-6)
            val populationRatio = count.toDouble() / opaqueCount.toDouble()
            // Balance representation (population) with perceptual vividness (chroma).
            val score = sqrt(populationRatio) * (0.45 + avgC * 4.2) + (binWeight[slot] / opaqueCount) * 0.35
            if (score > bestScore) {
                bestScore = score
                bestSlot = slot
            }
        }

        if (bestSlot < 0) {
            // Monochrome / grayscale / ink portrait -> refined neutral graphite seed.
            val avgL = (sumGrayL / opaqueCount).coerceIn(0.35, 0.65)
            val monoLch = OklchColor(l = avgL, c = 0.014, h = MONOCHROME_FALLBACK_HUE)
            val monoColor = oklchToColor(monoLch.l, monoLch.c, monoLch.h)
            return AvatarSeedExtractionResult(
                seedColor = monoColor,
                oklch = monoLch,
                isAchromatic = true,
                sampledPixels = opaqueCount,
            )
        }

        val totalW = binWeight[bestSlot].coerceAtLeast(1e-6)
        val meanL = (binSumL[bestSlot] / totalW).coerceIn(0.08, 0.94)
        val meanA = binSumA[bestSlot] / totalW
        val meanB = binSumB[bestSlot] / totalW
        val meanC = hypot(meanA, meanB)
        val meanH = ((atan2(meanB, meanA) * 180.0 / PI) + 360.0) % 360.0
        val seedLch = OklchColor(l = meanL, c = meanC, h = meanH)
        val seedColor = oklchToColor(seedLch.l, seedLch.c, seedLch.h)
        return AvatarSeedExtractionResult(
            seedColor = seedColor,
            oklch = seedLch,
            isAchromatic = meanC < ACHROMATIC_CHROMA_THRESHOLD,
            sampledPixels = opaqueCount,
        )
    }

    /**
     * Extracts a seed color from an Android [Bitmap] by sampling at most 96x96 pixels.
     */
    fun extractSeedFromBitmap(bitmap: Bitmap): AvatarSeedExtractionResult {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) {
            return extractSeedFromArgbPixels(IntArray(0))
        }
        val scaled = if (w > MAX_DECODE_DIMENSION_PX || h > MAX_DECODE_DIMENSION_PX) {
            val scale = min(MAX_DECODE_DIMENSION_PX.toFloat() / w, MAX_DECODE_DIMENSION_PX.toFloat() / h)
            val tw = max(1, (w * scale).roundToInt())
            val th = max(1, (h * scale).roundToInt())
            Bitmap.createScaledBitmap(bitmap, tw, th, true)
        } else {
            bitmap
        }
        return try {
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            extractSeedFromArgbPixels(pixels)
        } finally {
            if (scaled !== bitmap) {
                scaled.recycle()
            }
        }
    }

    /**
     * Asynchronously decodes a downsampled thumbnail on [Dispatchers.IO] from a local file path,
     * `file://` URI, or inline `data:image/...;base64,...` URI and extracts its perceptual seed color.
     */
    suspend fun extractSeedFromAvatarSource(avatarSource: String): AvatarSeedExtractionResult? =
        withContext(Dispatchers.IO) {
            val trimmed = avatarSource.trim()
            if (trimmed.isBlank()) return@withContext null

            val bitmap = runCatching {
                when {
                    trimmed.startsWith("data:image", ignoreCase = true) -> {
                        val commaIdx = trimmed.indexOf(',')
                        if (commaIdx <= 0 || commaIdx >= trimmed.lastIndex) return@runCatching null
                        val bytes = Base64.decode(trimmed.substring(commaIdx + 1).trim(), Base64.DEFAULT)
                        decodeDownsampledBytes(bytes)
                    }

                    trimmed.startsWith("/") || trimmed.startsWith("file://", ignoreCase = true) -> {
                        val file = File(trimmed.removePrefix("file://"))
                        if (!file.exists() || !file.isFile || file.length() <= 0L) return@runCatching null
                        decodeDownsampledFile(file)
                    }

                    else -> null
                }
            }.getOrNull() ?: return@withContext null

            try {
                extractSeedFromBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
        }

    /**
     * Generates a dual-mode [AccentSwatchSpec] from any [seedColor], calibrated so both Light and
     * Dark accents satisfy WCAG button contrast (`>= 4.5:1`) and card legibility (`>= 4.5:1`).
     */
    fun generateAccentSwatch(seedColor: Color): AccentSwatchSpec {
        val raw = colorToOklch(seedColor)
        val isMono = raw.c < ACHROMATIC_CHROMA_THRESHOLD
        val hue = if (isMono && raw.c < 0.008) MONOCHROME_FALLBACK_HUE else raw.h
        val lightChroma = if (isMono) MONOCHROME_ACCENT_CHROMA else raw.c.coerceIn(0.090, 0.155)
        val darkChroma = if (isMono) MONOCHROME_ACCENT_CHROMA else raw.c.coerceIn(0.085, 0.145)

        val lightOnPrimary = Color(0xFFFFFFFF)
        val lightPrimary = calibrateLightAccent(
            hue = hue,
            chroma = lightChroma,
            onPrimary = lightOnPrimary,
            cardBackground = BotanicalPalette.LightFrostedCard,
        )
        val lightSoft = oklchToColor(
            l = 0.954,
            c = min(lightChroma * 0.22, 0.026),
            h = hue,
        )
        val lightBorder = oklchToColor(
            l = 0.872,
            c = min(lightChroma * 0.36, 0.044),
            h = hue,
        )

        val darkOnPrimary = oklchToColor(
            l = 0.185,
            c = min(darkChroma * 0.30, 0.032),
            h = hue,
        )
        val darkCardReference = oklchToColor(
            l = 0.235,
            c = if (isMono) 0.008 else 0.016,
            h = hue,
        )
        val darkPrimary = calibrateDarkAccent(
            hue = hue,
            chroma = darkChroma,
            onPrimary = darkOnPrimary,
            cardBackground = darkCardReference,
        )
        val darkSoft = oklchToColor(
            l = 0.275,
            c = min(darkChroma * 0.34, 0.044),
            h = hue,
        )
        val darkBorder = oklchToColor(
            l = 0.395,
            c = min(darkChroma * 0.44, 0.056),
            h = hue,
        )

        return AccentSwatchSpec(
            lightPrimary = lightPrimary,
            lightOnPrimary = lightOnPrimary,
            lightSoft = lightSoft,
            lightBorder = lightBorder,
            darkPrimary = darkPrimary,
            darkOnPrimary = darkOnPrimary,
            darkSoft = darkSoft,
            darkBorder = darkBorder,
        )
    }

    /**
     * Generates a complete harmonized [BotanicalColors] palette from any [seedColor] (or extracted
     * avatar seed), gently tinting paper/slate surfaces with the portrait's hue and mathematically
     * verifying all WCAG eye-care contrast thresholds.
     */
    fun generateBotanicalColors(
        seedColor: Color,
        isDark: Boolean,
        frostedDepth: Float = 0f,
    ): BotanicalColors {
        val raw = colorToOklch(seedColor)
        val isMono = raw.c < ACHROMATIC_CHROMA_THRESHOLD
        val hue = if (isMono && raw.c < 0.008) MONOCHROME_FALLBACK_HUE else raw.h
        val swatch = generateAccentSwatch(seedColor)
        val depth = frostedDepth.coerceIn(0f, 1f)
        val cardAlpha = if (depth <= 0.01f) 1f else (1f - depth * 0.22f).coerceIn(0.78f, 1f)
        val strongAlpha = if (depth <= 0.01f) 1f else (1f - depth * 0.16f).coerceIn(0.84f, 1f)

        return if (isDark) {
            val base = BotanicalPalette.DarkColors
            val surfC = if (isMono) 0.007 else 0.014
            val background = oklchToColor(0.165, surfC, hue)
            val backgroundAccent = oklchToColor(0.205, surfC * 1.2, hue)
            val surface = oklchToColor(0.214, surfC * 1.25, hue)
            val surfaceElevated = oklchToColor(0.252, surfC * 1.30, hue)
            val cardOpaque = oklchToColor(0.226, surfC * 1.25, hue)
            val cardStrongOpaque = oklchToColor(0.250, surfC * 1.30, hue)
            val hairlineRim = oklchToColor(0.345, surfC * 1.55, hue)
            val specularRimTop = oklchToColor(0.468, surfC * 1.90, hue)
            val navIslandOpaque = oklchToColor(0.210, surfC * 1.25, hue)
            val segmentedTrack = oklchToColor(0.212, surfC * 1.2, hue)
            val segmentedActive = oklchToColor(0.295, surfC * 1.4, hue)
            val switchUncheckedTrack = oklchToColor(0.295, surfC * 1.1, hue)
            val switchUncheckedBorder = oklchToColor(0.420, surfC * 1.3, hue)

            val checkSurfaces = listOf(background, surface, cardOpaque, cardStrongOpaque)
            val textPrimary = calibrateDarkText(
                hue = hue,
                chroma = if (isMono) 0.003 else 0.007,
                surfaces = checkSurfaces,
                minContrast = TARGET_PRIMARY_TEXT_CONTRAST,
            )
            val textSecondary = calibrateDarkText(
                hue = hue,
                chroma = if (isMono) 0.005 else 0.013,
                surfaces = checkSurfaces,
                minContrast = TARGET_SECONDARY_TEXT_CONTRAST,
                initialL = 0.855,
            )
            val textTertiary = calibrateDarkText(
                hue = hue,
                chroma = if (isMono) 0.006 else 0.014,
                surfaces = checkSurfaces,
                minContrast = TARGET_TERTIARY_TEXT_CONTRAST,
                initialL = 0.725,
            )
            val accentPrimary = calibrateDarkAccent(
                hue = hue,
                chroma = if (isMono) MONOCHROME_ACCENT_CHROMA else raw.c.coerceIn(0.085, 0.145),
                onPrimary = swatch.darkOnPrimary,
                cardBackground = cardStrongOpaque,
            )

            base.copy(
                isDark = true,
                background = background,
                backgroundAccent = backgroundAccent,
                surface = surface,
                surfaceElevated = surfaceElevated,
                frostedCard = cardOpaque.copy(alpha = cardAlpha),
                frostedCardStrong = cardStrongOpaque.copy(alpha = strongAlpha),
                hairlineRim = hairlineRim,
                specularRimTop = specularRimTop,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                textTertiary = textTertiary,
                accentPrimary = accentPrimary,
                accentOnPrimary = swatch.darkOnPrimary,
                accentSoft = swatch.darkSoft,
                accentBorder = swatch.darkBorder,
                navIslandBackground = navIslandOpaque.copy(alpha = if (depth > 0.01f) (0.95f - depth * 0.17f).coerceIn(0.78f, 0.95f) else 0.96f),
                navIndicator = swatch.darkSoft,
                segmentedTrack = segmentedTrack,
                segmentedActive = segmentedActive,
                switchUncheckedTrack = switchUncheckedTrack,
                switchUncheckedBorder = switchUncheckedBorder,
                switchThumb = textPrimary,
            )
        } else {
            val base = BotanicalPalette.LightColors
            val surfC = if (isMono) 0.004 else 0.008
            val background = oklchToColor(0.974, surfC, hue)
            val backgroundAccent = oklchToColor(0.954, surfC * 1.25, hue)
            val surface = oklchToColor(0.951, surfC * 1.20, hue)
            val surfaceElevated = oklchToColor(0.970, surfC * 0.90, hue)
            val cardOpaque = Color(0xFFFFFFFF)
            val cardStrongOpaque = Color(0xFFFFFFFF)
            val hairlineRim = oklchToColor(0.916, surfC * 1.50, hue)
            val specularRimTop = Color(0xFFFFFFFF)
            val segmentedTrack = oklchToColor(0.942, surfC * 1.20, hue)
            val switchUncheckedTrack = oklchToColor(0.918, surfC * 1.0, hue)
            val switchUncheckedBorder = oklchToColor(0.835, surfC * 1.2, hue)

            val checkSurfaces = listOf(background, surface, cardOpaque, cardStrongOpaque)
            val textPrimary = calibrateLightText(
                hue = hue,
                chroma = if (isMono) 0.005 else 0.014,
                surfaces = checkSurfaces,
                minContrast = TARGET_PRIMARY_TEXT_CONTRAST,
                initialL = 0.245,
            )
            val textSecondary = calibrateLightText(
                hue = hue,
                chroma = if (isMono) 0.006 else 0.016,
                surfaces = checkSurfaces,
                minContrast = TARGET_SECONDARY_TEXT_CONTRAST,
                initialL = 0.425,
            )
            val textTertiary = calibrateLightText(
                hue = hue,
                chroma = if (isMono) 0.006 else 0.015,
                surfaces = checkSurfaces,
                minContrast = TARGET_TERTIARY_TEXT_CONTRAST,
                initialL = 0.525,
            )
            val accentPrimary = calibrateLightAccent(
                hue = hue,
                chroma = if (isMono) MONOCHROME_ACCENT_CHROMA else raw.c.coerceIn(0.090, 0.155),
                onPrimary = swatch.lightOnPrimary,
                cardBackground = cardOpaque,
            )

            base.copy(
                isDark = false,
                background = background,
                backgroundAccent = backgroundAccent,
                surface = surface,
                surfaceElevated = surfaceElevated,
                frostedCard = cardOpaque.copy(alpha = cardAlpha),
                frostedCardStrong = cardStrongOpaque.copy(alpha = strongAlpha),
                hairlineRim = hairlineRim,
                specularRimTop = specularRimTop,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                textTertiary = textTertiary,
                accentPrimary = accentPrimary,
                accentOnPrimary = swatch.lightOnPrimary,
                accentSoft = swatch.lightSoft,
                accentBorder = swatch.lightBorder,
                navIslandBackground = Color(0xFFFFFFFF).copy(
                    alpha = if (depth > 0.01f) (0.96f - depth * 0.18f).coerceIn(0.78f, 0.96f) else 0.98f,
                ),
                navIndicator = swatch.lightSoft,
                segmentedTrack = segmentedTrack,
                segmentedActive = Color(0xFFFFFFFF),
                switchUncheckedTrack = switchUncheckedTrack,
                switchUncheckedBorder = switchUncheckedBorder,
                switchThumb = Color(0xFFFFFFFF),
            )
        }
    }

    /**
     * Convenience wrapper accepting a 32-bit ARGB integer seed (e.g. persisted in preferences).
     */
    fun generateBotanicalColorsFromArgb(
        seedArgb: Int,
        isDark: Boolean,
        frostedDepth: Float = 0f,
    ): BotanicalColors = generateBotanicalColors(
        seedColor = Color(seedArgb),
        isDark = isDark,
        frostedDepth = frostedDepth,
    )

    /**
     * Encodes a [Color] into an opaque 32-bit ARGB int for lightweight persistence or widget sync.
     */
    fun toOpaqueArgb(color: Color): Int = color.copy(alpha = 1f).toArgb()

    private fun calibrateLightAccent(
        hue: Double,
        chroma: Double,
        onPrimary: Color,
        cardBackground: Color,
    ): Color {
        var hi = 0.54
        var lo = 0.22
        val initial = oklchToColor(hi, chroma, hue)
        if (BotanicalPalette.contrastRatio(onPrimary, initial) >= TARGET_LIGHT_ACCENT_CONTRAST &&
            BotanicalPalette.contrastRatio(initial, cardBackground) >= TARGET_ACCENT_ON_CARD_CONTRAST
        ) {
            return initial
        }
        var best = oklchToColor(lo, chroma, hue)
        repeat(16) {
            val mid = (lo + hi) * 0.5
            val candidate = oklchToColor(mid, chroma, hue)
            val okOnPrimary = BotanicalPalette.contrastRatio(onPrimary, candidate) >= TARGET_LIGHT_ACCENT_CONTRAST
            val okOnCard = BotanicalPalette.contrastRatio(candidate, cardBackground) >= TARGET_ACCENT_ON_CARD_CONTRAST
            if (okOnPrimary && okOnCard) {
                best = candidate
                lo = mid
            } else {
                hi = mid
            }
        }
        return best
    }

    private fun calibrateDarkAccent(
        hue: Double,
        chroma: Double,
        onPrimary: Color,
        cardBackground: Color,
    ): Color {
        var lo = 0.72
        var hi = 0.90
        val initial = oklchToColor(0.79, chroma, hue)
        if (BotanicalPalette.contrastRatio(onPrimary, initial) >= TARGET_DARK_ACCENT_CONTRAST &&
            BotanicalPalette.contrastRatio(initial, cardBackground) >= TARGET_ACCENT_ON_CARD_CONTRAST
        ) {
            return initial
        }
        var best = oklchToColor(hi, chroma, hue)
        repeat(16) {
            val mid = (lo + hi) * 0.5
            val candidate = oklchToColor(mid, chroma, hue)
            val okOnPrimary = BotanicalPalette.contrastRatio(onPrimary, candidate) >= TARGET_DARK_ACCENT_CONTRAST
            val okOnCard = BotanicalPalette.contrastRatio(candidate, cardBackground) >= TARGET_ACCENT_ON_CARD_CONTRAST
            if (okOnPrimary && okOnCard) {
                best = candidate
                hi = mid
            } else {
                lo = mid
            }
        }
        return best
    }

    private fun calibrateLightText(
        hue: Double,
        chroma: Double,
        surfaces: List<Color>,
        minContrast: Double,
        initialL: Double,
    ): Color {
        val candidateInit = oklchToColor(initialL, chroma, hue)
        if (surfaces.all { BotanicalPalette.contrastRatio(candidateInit, it) >= minContrast }) {
            return candidateInit
        }
        var lo = 0.08
        var hi = initialL
        var best = oklchToColor(lo, chroma * 0.6, hue)
        repeat(16) {
            val mid = (lo + hi) * 0.5
            val c = oklchToColor(mid, chroma, hue)
            if (surfaces.all { BotanicalPalette.contrastRatio(c, it) >= minContrast }) {
                best = c
                lo = mid
            } else {
                hi = mid
            }
        }
        return best
    }

    private fun calibrateDarkText(
        hue: Double,
        chroma: Double,
        surfaces: List<Color>,
        minContrast: Double,
        initialL: Double = 0.962,
    ): Color {
        val candidateInit = oklchToColor(initialL, chroma, hue)
        if (surfaces.all { BotanicalPalette.contrastRatio(candidateInit, it) >= minContrast }) {
            return candidateInit
        }
        var lo = initialL
        var hi = 0.992
        var best = oklchToColor(hi, chroma * 0.4, hue)
        repeat(16) {
            val mid = (lo + hi) * 0.5
            val c = oklchToColor(mid, chroma, hue)
            if (surfaces.all { BotanicalPalette.contrastRatio(c, it) >= minContrast }) {
                best = c
                hi = mid
            } else {
                lo = mid
            }
        }
        return best
    }

    private fun decodeDownsampledFile(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        file.inputStream().buffered().use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return file.inputStream().buffered().use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }

    private fun decodeDownsampledBytes(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    private fun computeInSampleSize(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while ((width / sample) > MAX_DECODE_DIMENSION_PX * 2 ||
            (height / sample) > MAX_DECODE_DIMENSION_PX * 2
        ) {
            sample *= 2
        }
        return sample
    }

    private fun srgbToLinear(c: Double): Double {
        val clamped = c.coerceIn(0.0, 1.0)
        return if (clamped <= 0.04045) {
            clamped / 12.92
        } else {
            ((clamped + 0.055) / 1.055).pow(2.4)
        }
    }

    private fun linearToSrgb(v: Double): Double {
        val clamped = v.coerceIn(0.0, 1.0)
        return if (clamped <= 0.0031308) {
            12.92 * clamped
        } else {
            1.055 * clamped.pow(1.0 / 2.4) - 0.055
        }
    }
}
