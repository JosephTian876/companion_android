package com.companion.space.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.ThemeMode
import java.util.Collections

val LocalBotanicalColors = staticCompositionLocalOf { BotanicalPalette.LightColors }
val LocalFrostedDepth = staticCompositionLocalOf { 0f }
val LocalDynamicAvatarSeedColor = staticCompositionLocalOf<Color?> { null }

private val avatarSeedMemoryCache: MutableMap<String, Color> = Collections.synchronizedMap(
    object : LinkedHashMap<String, Color>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?): Boolean =
            size > 16
    },
)

private fun buildMaterialColorScheme(colors: BotanicalColors): ColorScheme {
    return if (colors.isDark) {
        darkColorScheme(
            primary = colors.accentPrimary,
            onPrimary = colors.accentOnPrimary,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.textPrimary,
            secondary = colors.warmLamp,
            onSecondary = colors.accentOnPrimary,
            secondaryContainer = colors.warmLampSoft,
            onSecondaryContainer = colors.textPrimary,
            tertiary = colors.coralAlert,
            onTertiary = colors.accentOnPrimary,
            background = colors.background,
            onBackground = colors.textPrimary,
            surface = colors.frostedCard,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceElevated,
            onSurfaceVariant = colors.textSecondary,
            surfaceContainerLowest = colors.background,
            surfaceContainerLow = colors.surface,
            surfaceContainer = colors.frostedCard,
            surfaceContainerHigh = colors.surfaceElevated,
            surfaceContainerHighest = colors.navIndicator,
            outline = colors.hairlineRim,
            outlineVariant = colors.hairlineRim,
            error = colors.coralAlert,
            onError = colors.accentOnPrimary,
        )
    } else {
        lightColorScheme(
            primary = colors.accentPrimary,
            onPrimary = colors.accentOnPrimary,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.textPrimary,
            secondary = colors.warmLamp,
            onSecondary = colors.accentOnPrimary,
            secondaryContainer = colors.warmLampSoft,
            onSecondaryContainer = colors.textPrimary,
            tertiary = colors.coralAlert,
            onTertiary = colors.accentOnPrimary,
            background = colors.background,
            onBackground = colors.textPrimary,
            surface = colors.frostedCard,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surface,
            onSurfaceVariant = colors.textSecondary,
            surfaceContainerLowest = colors.frostedCard,
            surfaceContainerLow = colors.background,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.segmentedTrack,
            surfaceContainerHighest = colors.accentSoft,
            outline = colors.hairlineRim,
            outlineVariant = colors.hairlineRim,
            error = colors.coralAlert,
            onError = colors.accentOnPrimary,
        )
    }
}

/**
 * Crisp SansSerif typography scale with clean Chinese readability and strict >= 12sp floor.
 */
val BotanicalTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 35.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 31.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 27.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 25.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

object BotanicalTheme {
    val colors: BotanicalColors
        @Composable
        @ReadOnlyComposable
        get() = LocalBotanicalColors.current

    val frostedDepth: Float
        @Composable
        @ReadOnlyComposable
        get() = LocalFrostedDepth.current

    val dynamicAvatarSeedColor: Color?
        @Composable
        @ReadOnlyComposable
        get() = LocalDynamicAvatarSeedColor.current
}

/**
 * Pure JVM-testable system status/navigation bar contrast polarity matching [CompanionSpaceTheme].
 */
@Immutable
data class SystemBarAppearance(
    val isDarkTheme: Boolean,
    val useLightSystemBarIcons: Boolean,
)

fun resolveDarkTheme(
    themeMode: ThemeMode,
    systemDark: Boolean,
    companionIsNight: Boolean?,
): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.ATMOSPHERE_AUTO -> companionIsNight ?: systemDark
}

/**
 * Resolves exact status bar and navigation bar icon contrast polarity for any combination of
 * [themeMode], system dark mode, and companion day/night atmosphere.
 */
fun resolveSystemBarAppearance(
    themeMode: ThemeMode,
    systemDark: Boolean,
    companionIsNight: Boolean?,
): SystemBarAppearance {
    val dark = resolveDarkTheme(
        themeMode = themeMode,
        systemDark = systemDark,
        companionIsNight = companionIsNight,
    )
    return SystemBarAppearance(
        isDarkTheme = dark,
        useLightSystemBarIcons = dark,
    )
}

internal val LocalReducedMotion = compositionLocalOf { false }

@Composable
private fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    var reduced by remember(context) { mutableStateOf(isSystemReducedMotionEnabled(context)) }
    LifecycleResumeEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = isSystemReducedMotionEnabled(context)
            }
        }
        val key = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(key, false, observer)
        reduced = isSystemReducedMotionEnabled(context)
        onPauseOrDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return reduced
}


/**
 * Checks Android's system accessibility animation scale (`ANIMATOR_DURATION_SCALE == 0f`)
 * safely across all API levels and unit-test environments.
 */
fun isSystemReducedMotionEnabled(context: Context): Boolean = runCatching {
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
    scale <= 0.01f
}.getOrDefault(false)

/**
 * Asynchronously extracts and caches a perceptual seed [Color] from a local companion avatar
 * file path, `file://` URI, or inline `data:image/...` URI without blocking the main thread.
 */
@Composable
fun rememberAvatarSeedColor(
    avatarSource: String,
    enabled: Boolean = true,
): Color? {
    val source = avatarSource.trim()
    if (!enabled || source.isEmpty()) return null
    val cacheKey = source.takeIf { it.startsWith("/") && it.length <= 512 }
    val result by produceState<Pair<String, Color>?>(initialValue = null, key1 = source) {
        val seed = cacheKey?.let { avatarSeedMemoryCache[it] }
            ?: AvatarDynamicThemeEngine.extractSeedFromAvatarSource(source)?.seedColor
        if (cacheKey != null && seed != null) avatarSeedMemoryCache[cacheKey] = seed
        value = seed?.let { source to it }
    }
    return result?.takeIf { it.first == source }?.second
}

@Composable
fun CompanionSpaceTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentPalette: AccentPalettePreset = AccentPalettePreset.BOTANICAL_JADE,
    frostedDepth: Float = 0f,
    companionIsNight: Boolean? = null,
    dynamicAvatarSeedColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = resolveDarkTheme(
        themeMode = themeMode,
        systemDark = systemDark,
        companionIsNight = companionIsNight,
    )
    val clampedFrosted = frostedDepth.coerceIn(0f, 1f)
    val botanicalColors = remember(useDark, accentPalette, clampedFrosted, dynamicAvatarSeedColor) {
        BotanicalPalette.resolveColors(
            preset = accentPalette,
            isDark = useDark,
            frostedDepth = clampedFrosted,
            dynamicSeedColor = dynamicAvatarSeedColor,
        )
    }
    val materialScheme = remember(botanicalColors) {
        buildMaterialColorScheme(botanicalColors)
    }

    CompositionLocalProvider(
        LocalReducedMotion provides rememberReducedMotion(),
        LocalBotanicalColors provides botanicalColors,
        LocalFrostedDepth provides clampedFrosted,
        LocalDynamicAvatarSeedColor provides dynamicAvatarSeedColor,
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = BotanicalTypography,
            shapes = BotanicalShapes,
            content = content,
        )
    }
}
