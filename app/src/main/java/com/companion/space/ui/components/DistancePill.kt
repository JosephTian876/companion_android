package com.companion.space.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalTheme
import java.text.NumberFormat
import java.util.Locale

/**
 * Clickable dual-city distance badge with a softly glowing breathing presence dot.
 * Shows a clean universal invitation label before pairing or before cities are synced.
 */
@Composable
fun DistancePill(
    userCity: String,
    companionCity: String,
    distanceKm: Double?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPaired: Boolean = true,
) {
    val colors = BotanicalTheme.colors
    val shape = RoundedCornerShape(999.dp)
    val transition = rememberInfiniteTransition(label = "distance_pill_breath")
    val haloScale by transition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dot_halo_scale",
    )
    val haloAlpha by transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dot_halo_alpha",
    )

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
            if (isPaired) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .scale(haloScale)
                        .clip(CircleShape)
                        .background(colors.accentPrimary.copy(alpha = haloAlpha)),
                )
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isPaired) colors.accentPrimary else colors.textTertiary),
            )
        }

        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )

        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "查看双城地图",
            tint = colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}
