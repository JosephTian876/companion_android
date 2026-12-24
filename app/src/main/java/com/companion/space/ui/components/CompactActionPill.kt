package com.companion.space.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Shared layout metrics for compact card-header action pills and icon controls so cards across
 * all 5 tabs share identical top padding and title-to-body rhythm without Material 3's 48dp
 * minimumInteractiveComponentSize inflation.
 */
object CardHeaderRhythmSpec {
    val PillHorizontalPadding: Dp = 10.dp
    val PillVerticalPadding: Dp = 5.dp
    val PillShape = BotanicalRadius.PillShape
    val PillIconSize: Dp = 14.dp
    val CircleIconButtonSize: Dp = 32.dp
    val CircleIconGlyphSize: Dp = 18.dp
    val HeaderToBodySpacing: Dp = 10.dp
}

/**
 * Compact clickable botanical pill (~26-28dp rendered height, matching [PrivacyBadge]) built on
 * a plain [Row] + [clickable] so Material 3 `TextButton` / `Surface(onClick)` 40-48dp minimum
 * heights NEVER inflate card header rows or create asymmetric dead whitespace.
 */
@Composable
fun CompactActionPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    containerColor: Color? = null,
    borderColor: Color? = null,
    contentColor: Color? = null,
    horizontalPadding: Dp = CardHeaderRhythmSpec.PillHorizontalPadding,
) {
    val colors = BotanicalTheme.colors
    val shape = CardHeaderRhythmSpec.PillShape
    val resolvedBg = containerColor ?: colors.accentSoft
    val resolvedBorder = borderColor ?: colors.accentBorder
    val resolvedContent = (contentColor ?: colors.accentPrimary).let {
        if (enabled) it else it.copy(alpha = 0.45f)
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(resolvedBg)
            .border(BorderStroke(1.dp, resolvedBorder), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = horizontalPadding,
                vertical = CardHeaderRhythmSpec.PillVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = resolvedContent,
                modifier = Modifier.size(CardHeaderRhythmSpec.PillIconSize),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = resolvedContent,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Compact 32dp circular icon control for card headers (e.g., scene/indoor/location refresh),
 * preventing bare M3 `IconButton` 48dp vertical inflation while preserving crisp hit feedback.
 */
@Composable
fun CompactCircleIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = CardHeaderRhythmSpec.CircleIconButtonSize,
    containerColor: Color? = null,
    borderColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val resolvedBg = containerColor ?: colors.surfaceElevated
    val resolvedBorder = borderColor ?: colors.hairlineRim

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(resolvedBg)
            .border(BorderStroke(1.dp, resolvedBorder), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
