package com.companion.space.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.botanicalFrostedGlassBackdrop
import com.companion.space.ui.theme.botanicalGlassSheen
import com.companion.space.ui.theme.botanicalSpecularTopRim

/**
 * Clean flagship Botanical Warm Paper / Frosted Crystal card with crisp 1dp hairline border,
 * luminous curved top specular highlight rim (`specularRimTop`), opaque default fill at
 * `frostedDepth = 0f`, and hardware-accelerated Android 12+ GPU frosted glass backdrop when
 * `frostedDepth > 0f` (gracefully falling back to warm paper texture on Android 8–11).
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    cornerRadius: Dp = BotanicalRadius.GlassCard,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    containerColor: Color = BotanicalTheme.colors.frostedCard,
    borderColor: Color = BotanicalTheme.colors.hairlineRim,
    showSpecularRim: Boolean = true,
    enableBackdropBlur: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BotanicalTheme.colors
    val frostedDepth = BotanicalTheme.frostedDepth
    val shape = when (cornerRadius) {
        BotanicalRadius.Control -> MaterialTheme.shapes.extraSmall
        BotanicalRadius.SubCard -> MaterialTheme.shapes.small
        BotanicalRadius.Panel -> MaterialTheme.shapes.medium
        BotanicalRadius.GlassCard -> MaterialTheme.shapes.large
        BotanicalRadius.Stage -> MaterialTheme.shapes.extraLarge
        else -> RoundedCornerShape(cornerRadius)
    }
    val border = BorderStroke(1.dp, borderColor)
    val elevation = if (colors.isDark) 3.dp else 1.5.dp

    val surfaceModifier = modifier
        .botanicalFrostedGlassBackdrop(
            cornerRadius = cornerRadius,
            frostedDepth = frostedDepth,
            isDark = colors.isDark,
            specularTint = colors.specularRimTop,
            isFloatingIsland = false,
            enabled = enableBackdropBlur,
        )
        .botanicalSpecularTopRim(
            cornerRadius = cornerRadius,
            rimColor = colors.specularRimTop,
            enabled = showSpecularRim,
            isDark = colors.isDark,
            frostedDepth = frostedDepth,
        )

    val innerContentModifier = Modifier
        .fillMaxWidth()
        .botanicalGlassSheen(
            cornerRadius = cornerRadius,
            frostedDepth = frostedDepth,
            isDark = colors.isDark,
            specularTint = colors.specularRimTop,
            isFloatingIsland = false,
            enabled = enableBackdropBlur,
        )
        .padding(contentPadding)

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = surfaceModifier,
            shape = shape,
            color = containerColor,
            contentColor = colors.textPrimary,
            border = border,
            tonalElevation = 0.dp,
            shadowElevation = elevation,
        ) {
            Column(
                modifier = innerContentModifier,
                content = content,
            )
        }
    } else {
        Surface(
            modifier = surfaceModifier,
            shape = shape,
            color = containerColor,
            contentColor = colors.textPrimary,
            border = border,
            tonalElevation = 0.dp,
            shadowElevation = elevation,
        ) {
            Column(
                modifier = innerContentModifier,
                content = content,
            )
        }
    }
}
