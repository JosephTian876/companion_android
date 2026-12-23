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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalTheme
import java.text.NumberFormat
import java.util.Locale

/**
 * Clickable dual-city distance badge with a softly glowing breathing presence dot.
 * Shows a clean universal invitation label before pairing or before cities are synced,
 * and gates the zero-recomposition [BreathingDotHalo] strictly on [isPaired].
 */
@Composable
fun DistancePill(
    userCity: String,
    companionCity: String,
    distanceKm: Double?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPaired: Boolean = true,
    isOnline: Boolean = isPaired,
    resonanceBadge: String? = null,
) {
    val colors = BotanicalTheme.colors
    val shape = CircleShape

    val formattedDistance = distanceKm?.let { km ->
        if (km >= 100.0 || kotlin.math.abs(km - kotlin.math.round(km)) < 0.05) {
            "${NumberFormat.getIntegerInstance(Locale.US).format(kotlin.math.round(km).toLong())} km"
        } else {
            String.format(Locale.US, "%.1f km", km)
        }
    }

    val cleanUserCity = userCity.trim()
    val cleanCompanionCity = companionCity.trim()
    val label = when {
        !isPaired -> "双城陪伴 · 配对后开启"
        cleanCompanionCity.isBlank() && formattedDistance == null -> "双城地图 · 同步城市后开启"
        else -> buildString {
            append(cleanUserCity.ifBlank { "你的城市" })
            append(" ↔ ")
            append(cleanCompanionCity.ifBlank { "伙伴城市" })
            if (formattedDistance != null) {
                append(" · $formattedDistance")
            }
        }
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.surfaceElevated)
            .border(BorderStroke(1.dp, colors.hairlineRim), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isPaired && isOnline) {
                BreathingDotHalo(
                    color = colors.accentPrimary,
                    size = 10.dp,
                    minScale = 1.0f,
                    maxScale = 1.65f,
                    maxAlpha = 0.42f,
                    minAlpha = 0.08f,
                    durationMillis = 2200,
                    label = "distance_pill_breath",
                )
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isPaired && isOnline) colors.accentPrimary else colors.textTertiary),
            )
        }

        Text(
            text = if (isPaired && !resonanceBadge.isNullOrBlank()) "$label · $resonanceBadge" else label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )

        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = if (isPaired) "查看双城地图" else "前往配对",
            tint = colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}
