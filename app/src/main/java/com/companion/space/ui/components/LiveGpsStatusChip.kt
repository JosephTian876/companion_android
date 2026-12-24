package com.companion.space.ui.components

import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.LocationHudFormatter
import com.companion.space.core.location.LocationHudToken
import com.companion.space.core.location.LocationHudTokenKind
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Compact live GNSS precision, satellite quality (incl. L5 dual-freq), sync staleness, and
 * Tailscale/VPN status pill group rendered in a wrapping [FlowRow] so `Tailscale 已连` and
 * satellite/accuracy tokens never ellipsize on narrow (360dp) screens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveGpsStatusChip(
    telemetry: LocationLiveTelemetry,
    snapshot: LocationSnapshot?,
    nowMs: Long,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = BotanicalTheme.colors
    val statusLine = LocationHudFormatter.formatStatusLine(
        telemetry = telemetry,
        snapshot = snapshot,
        nowMs = nowMs,
    )
    val tokens = LocationHudFormatter.buildStatusTokens(
        telemetry = telemetry,
        snapshot = snapshot,
        nowMs = nowMs,
    )
    val syncAtMs = LocationHudFormatter.resolveEffectiveSyncAtMs(telemetry, snapshot)
    val isFresh = syncAtMs > 0L && (nowMs - syncAtMs) in 0L..120_000L
    val dotColor by animateColorAsState(
        targetValue = when {
            telemetry.isUploading -> colors.warmLamp
            telemetry.isVpnConnected && isFresh -> colors.success
            isFresh -> colors.accentPrimary
            !telemetry.isOnline -> colors.coralAlert
            else -> colors.textTertiary
        },
        animationSpec = tween(220),
        label = "gps_hud_dot_color",
    )
    val shouldPulseDot = telemetry.isUploading || (isFresh && telemetry.isVpnConnected)

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressAlpha by animateFloatAsState(
        targetValue = if (onClick != null && isPressed) 0.72f else 1f,
        animationSpec = tween(120),
        label = "gps_hud_press_alpha",
    )

    FlowRow(
        modifier = modifier
            .graphicsLayer { alpha = pressAlpha }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = statusLine
            },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        tokens.forEach { token ->
            val (containerColor, borderColor, textColor) = when (token.kind) {
                LocationHudTokenKind.ACCURACY -> Triple(
                    colors.surfaceElevated,
                    colors.hairlineRim,
                    colors.textSecondary,
                )
                LocationHudTokenKind.SATELLITES -> if (token.highlighted) {
                    Triple(colors.accentSoft, colors.accentBorder, colors.accentPrimary)
                } else {
                    Triple(colors.surfaceElevated, colors.hairlineRim, colors.textSecondary)
                }
                LocationHudTokenKind.SYNC -> if (token.highlighted) {
                    Triple(colors.warmLampSoft, colors.warmLampBorder, colors.textPrimary)
                } else {
                    Triple(colors.surfaceElevated, colors.hairlineRim, colors.textSecondary)
                }
                LocationHudTokenKind.STAY_MODE -> Triple(
                    colors.warmLampSoft,
                    colors.warmLampBorder,
                    colors.warmLamp,
                )
                LocationHudTokenKind.VPN -> when {
                    token.highlighted -> Triple(colors.accentSoft, colors.accentBorder, colors.accentPrimary)
                    token.warning -> Triple(colors.coralAlertSoft, colors.coralAlertBorder, colors.coralAlert)
                    else -> Triple(colors.surfaceElevated, colors.hairlineRim, colors.textSecondary)
                }
            }

            LiveGpsTokenBadge(
                token = token,
                containerColor = containerColor,
                borderColor = borderColor,
                textColor = textColor,
                showPulseDot = token.kind == LocationHudTokenKind.ACCURACY,
                dotColor = dotColor,
                dotPulsing = shouldPulseDot,
            )
        }
    }
}

@Composable
private fun LiveGpsTokenBadge(
    token: LocationHudToken,
    containerColor: Color,
    borderColor: Color,
    textColor: Color,
    showPulseDot: Boolean,
    dotColor: Color,
    dotPulsing: Boolean,
) {
    val shape = CircleShape
    Row(
        modifier = Modifier
            .clip(shape)
            .background(containerColor)
            .border(BorderStroke(1.dp, borderColor), shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showPulseDot) {
            Box(
                modifier = Modifier.size(9.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (dotPulsing) {
                    BreathingDotHalo(
                        color = dotColor,
                        size = 8.dp,
                        minScale = 0.9f,
                        maxScale = 1.35f,
                        maxAlpha = 0.34f,
                        minAlpha = 0.14f,
                        durationMillis = 1200,
                        label = "gps_hud_pulse",
                    )
                }
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
        Text(
            text = token.text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (token.highlighted) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = textColor,
        )
    }
}

/**
 * Prominent, silky-smooth 1-tap 「立即上报定位」 capsule action button with live spinner
 * feedback during the 3–5s high-precision GNSS burst & upload.
 */
@Composable
fun QuickLocationUploadButton(
    isUploading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "立即上报定位",
    uploadingLabel: String = "精准上报中…",
    enabled: Boolean = true,
) {
    val colors = BotanicalTheme.colors
    val shape = CircleShape
    val bgColor by animateColorAsState(
        targetValue = if (isUploading) colors.accentSoft else colors.accentPrimary,
        animationSpec = tween(180),
        label = "quick_upload_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isUploading) colors.accentBorder else colors.accentPrimary,
        animationSpec = tween(180),
        label = "quick_upload_border",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isUploading) colors.accentPrimary else colors.accentOnPrimary,
        animationSpec = tween(180),
        label = "quick_upload_fg",
    )

    Row(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(shape)
            .background(bgColor)
            .border(BorderStroke(1.dp, borderColor), shape)
            .clickable(enabled = enabled && !isUploading, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedContent(
            targetState = isUploading,
            transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(140)) },
            label = "quick_upload_icon",
        ) { busy ->
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 1.8.dp,
                    color = contentColor,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Text(
            text = if (isUploading) uploadingLabel else label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
        )
    }
}
