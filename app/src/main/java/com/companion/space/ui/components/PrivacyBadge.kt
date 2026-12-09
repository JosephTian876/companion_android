package com.companion.space.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalTheme
import androidx.compose.foundation.shape.CircleShape

/**
 * High-contrast privacy tier chip displaying precision tier ("区级" / "街道商圈" / "精确地址")
 * or paused / stealth sharing state. Supports an [iconOnly] circular form for narrow headers.
 */
@Composable
fun PrivacyBadge(
    precision: String,
    isSharingActive: Boolean,
    isStealthActive: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    iconOnly: Boolean = false,
) {
    val colors = BotanicalTheme.colors
    val shape = CircleShape

    val label: String
    val fullLabel: String
    val icon: ImageVector
    val tint: Color
    val bg: Color

    when {
        isStealthActive -> {
            fullLabel = "隐身守护中"
            label = if (compact) "隐身" else fullLabel
            icon = Icons.Rounded.VisibilityOff
            tint = colors.warmLamp
            bg = colors.warmLampSoft
        }

        !isSharingActive -> {
            fullLabel = "共享已暂停"
            label = if (compact) "已暂停" else fullLabel
            icon = Icons.Rounded.PauseCircle
            tint = colors.textSecondary
            bg = colors.surfaceElevated
        }

        else -> {
            when (precision.lowercase()) {
                "precise" -> {
                    fullLabel = "精确地址"
                    label = if (compact) "精确" else fullLabel
                    icon = Icons.Rounded.GpsFixed
                    tint = colors.accentPrimary
                    bg = colors.accentSoft
                }

                "street" -> {
                    fullLabel = "街道商圈"
                    label = if (compact) "商圈" else fullLabel
                    icon = Icons.Rounded.LocationCity
                    tint = colors.accentPrimary
                    bg = colors.accentSoft
                }

                else -> {
                    fullLabel = "区级"
                    label = fullLabel
                    icon = Icons.Rounded.Shield
                    tint = colors.accentPrimary
                    bg = colors.accentSoft
                }
            }
        }
    }

    if (iconOnly) {
        Box(
            modifier = modifier
                .size(34.dp)
                .clip(shape)
                .background(bg)
                .border(BorderStroke(1.dp, tint.copy(alpha = 0.35f)), shape)
                .semantics(mergeDescendants = true) {
                    contentDescription = "位置隐私：$fullLabel"
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
        return
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(1.dp, tint.copy(alpha = 0.35f)), shape)
            .semantics(mergeDescendants = true) {
                contentDescription = "位置隐私：$fullLabel"
            }
            .padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 4.dp else 5.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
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
