package com.companion.space.ui.components

import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Cohesive Botanical Switch eliminating Material 3's default lavender unchecked track.
 */
@Composable
fun CompanionSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = BotanicalTheme.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.switchThumb,
            checkedTrackColor = colors.accentPrimary,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = colors.switchThumb,
            uncheckedTrackColor = colors.switchUncheckedTrack,
            uncheckedBorderColor = colors.switchUncheckedBorder,
            disabledCheckedThumbColor = colors.switchThumb.copy(alpha = 0.7f),
            disabledCheckedTrackColor = colors.accentPrimary.copy(alpha = 0.4f),
            disabledUncheckedThumbColor = colors.switchThumb.copy(alpha = 0.7f),
            disabledUncheckedTrackColor = colors.switchUncheckedTrack.copy(alpha = 0.5f),
            disabledUncheckedBorderColor = colors.switchUncheckedBorder.copy(alpha = 0.5f),
        ),
    )
}
