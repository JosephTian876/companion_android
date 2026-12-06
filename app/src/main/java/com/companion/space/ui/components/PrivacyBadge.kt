package com.companion.space.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalTheme

/**
 * High-contrast privacy tier chip displaying precision tier ("区级" / "街道商圈" / "精确地址")
 * or paused / stealth sharing state.
 */
@Composable
fun PrivacyBadge(
    precision: String,
    isSharingActive: Boolean,
    isStealthActive: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = BotanicalTheme.colors
    val shape = RoundedCornerShape(999.dp)

    val label: String
    val icon: ImageVector
    val tint: Color
    val bg: Color

    when {
        isStealthActive -> {
            label = if (compact) "隐身" else "隐身守护中"
            icon = Icons.Rounded.VisibilityOff
            tint = colors.warmLamp
            bg = colors.warmLampSoft
        }

        !isSharingActive -> {
            label = if (compact) "已暂停" else "共享已暂停"
            icon = Icons.Rounded.PauseCircle
            tint = colors.textSecondary
            bg = colors.surfaceElevated
        }

        else -> {
            when (precision.lowercase()) {
                "precise" -> {
                    label = if (compact) "精确" else "精确地址"
                    icon = Icons.Rounded.GpsFixed
                    tint = colors.accentPrimary
                    bg = colors.accentSoft
                }

                "street" -> {
                    label = if (compact) "商圈" else "街道商圈"
                    icon = Icons.Rounded.LocationCity
                    tint = colors.accentPrimary
                    bg = colors.accentSoft
                }

                else -> {
                    label = "区级"
                    icon = Icons.Rounded.Shield
                    tint = colors.accentPrimary
                    bg = colors.accentSoft
                }
            }
        }
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(1.dp, tint.copy(alpha = 0.35f)), shape)
            .padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 4.dp else 5.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(if (compact) 13.dp else 14.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
    }
}
