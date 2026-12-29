package com.companion.space.feature.home

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TourFogProgressSummary
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.LiveGpsStatusChip
import com.companion.space.ui.components.PrivacyBadge
import com.companion.space.ui.components.QuickLocationUploadButton
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay

data class AvatarZoomPayload(
    val roleName: String,
    val avatarUrl: String,
    val isPaired: Boolean,
    val moodLabel: String,
    val moodEmoji: String,
    val quote: String,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FirstLaunchWelcomeCard(
    effectiveMapEnabled: Boolean,
    onOpenPairing: () -> Unit,
    onTryOfflineJournal: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        containerColor = colors.frostedCardStrong,
        borderColor = colors.accentBorder,
        cornerRadius = BotanicalRadius.Stage,
        contentPadding = PaddingValues(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "欢迎来到陪伴空间",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "直连你自己的 AstrBot 陪伴小屋，零云端中转，把细腻陪伴装进口袋。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val highlights = listOf(
                    "🎙️ 语音通话 · 一起看 · 共读",
                    "📖 离线手记与纪念日",
                    if (effectiveMapEnabled) "🗺️ 双城天气与实时地图" else "🔒 敏感权限默认全部关闭",
                )
                highlights.forEach { badge ->
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.hairlineRim),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onOpenPairing,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "扫码 / 局域网连接我的小屋",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                OutlinedButton(
                    onClick = onTryOfflineJournal,
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EditNote,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "先写一篇离线手记体验",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ClockSkewWarningCard(
    skewSeconds: Long,
    onOpenDateSettings: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val absSkew = kotlin.math.abs(skewSeconds)
    val minutes = (absSkew / 60L).coerceAtLeast(1L)
    val isCritical = absSkew >= 600L

    GlassCard(
        containerColor = if (isCritical) colors.coralAlertSoft else colors.warmLampSoft,
        borderColor = if (isCritical) colors.coralAlertBorder else colors.warmLampBorder,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = if (isCritical) colors.coralAlert else colors.warmLamp,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (isCritical) "手机与小屋时钟偏差约 ${minutes} 分钟" else "检测到时钟轻微偏差（约 ${minutes} 分钟）",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                Text(
                    text = if (isCritical) {
                        "偏差超过 10 分钟会导致定位与动态同步被拒，请开启系统自动对时"
                    } else {
                        "建议确认手机与电脑均已开启自动日期与时间同步"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            CompactActionPill(
                text = "去校准",
                onClick = onOpenDateSettings,
                containerColor = colors.frostedCard,
                borderColor = if (isCritical) colors.coralAlertBorder else colors.warmLampBorder,
                contentColor = if (isCritical) colors.coralAlert else colors.warmLamp,
            )
        }
    }
}

@Composable
internal fun ConnectionAlertCard(
    connectionState: ConnectionState,
    statusMessage: String,
    effectiveMapEnabled: Boolean,
    onOpenPairing: () -> Unit,
    onRetryConnection: () -> Unit = onOpenPairing,
    onOpenSettings: (() -> Unit)? = null,
) {
    val colors = BotanicalTheme.colors
    val isExpired = connectionState == ConnectionState.AUTH_EXPIRED
    val isKeystoreRetry = connectionState == ConnectionState.KEYSTORE_RETRY
    val isOffline = connectionState == ConnectionState.OFFLINE
    val isRecoveryState = isKeystoreRetry || isOffline

    val title = when (connectionState) {
        ConnectionState.AUTH_EXPIRED -> "连接已过期，请重新配对"
        ConnectionState.KEYSTORE_RETRY -> "安全凭证暂时锁定"
        ConnectionState.OFFLINE -> "暂时未连上电脑端小屋"
        else -> "欢迎来到陪伴空间"
    }
    val subtitle = statusMessage.ifBlank {
        when (connectionState) {
            ConnectionState.KEYSTORE_RETRY ->
                "设备刚重启或系统密钥忙碌，点一下重试即可恢复，无需重新配对"
            ConnectionState.OFFLINE ->
                "可检查 Wi-Fi 或 Tailscale 连接，离线手记仍可正常保存"
            else -> if (effectiveMapEnabled) {
                "连上电脑端的陪伴小屋，开启实时动态与日常陪伴"
            } else {
                "连上电脑端的陪伴小屋，随时一起听歌、看片、记下此刻"
            }
        }
    }
    val leadingIcon = when (connectionState) {
        ConnectionState.AUTH_EXPIRED -> Icons.Rounded.LinkOff
        ConnectionState.KEYSTORE_RETRY -> Icons.Rounded.VpnKey
        ConnectionState.OFFLINE -> Icons.Rounded.WifiOff
        else -> Icons.Rounded.QrCodeScanner
    }
    val actionLabel = when (connectionState) {
        ConnectionState.KEYSTORE_RETRY -> "立即重试"
        ConnectionState.OFFLINE -> "重新连接"
        else -> "去配对"
    }
    val cardContainer = if (isOffline) colors.coralAlertSoft else colors.warmLampSoft
    val cardBorder = if (isOffline) colors.coralAlertBorder else colors.warmLampBorder
    val iconTint = if (isOffline) colors.coralAlert else colors.warmLamp

    GlassCard(
        containerColor = cardContainer,
        borderColor = cardBorder,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(iconTint.copy(alpha = if (colors.isDark) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                if (isOffline && onOpenSettings != null) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .clickable(onClick = onOpenSettings),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = "前往设置查看线路诊断 →",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = colors.accentPrimary,
                        )
                    }
                }
            }
            Button(
                onClick = if (isRecoveryState) onRetryConnection else onOpenPairing,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                if (isRecoveryState) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun HandoffBannerCard(
    offer: HandoffOffer,
    roleName: String,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val modeLabel = when (offer.kind.lowercase()) {
        "watch" -> "一起看"
        "call" -> "语音通话"
        "read", "novel" -> "一起读"
        "game" -> "小游戏对局"
        else -> "陪伴房间"
    }
    val headline = offer.title.ifBlank { "正在电脑端和$roleName$modeLabel" }

    GlassCard(
        containerColor = colors.accentSoft,
        borderColor = colors.accentBorder,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Devices,
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "电脑端有正在进行的陪伴，可一键切到手机继续",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onAccept,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                Text(
                    text = "一键接力",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "忽略接力",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun MomentSnapCtaCard(
    roleName: String,
    effectiveMapEnabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        onClick = onClick,
        containerColor = colors.warmLampSoft,
        borderColor = colors.warmLampBorder,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.warmLamp.copy(alpha = if (colors.isDark) 0.24f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = "分享此刻",
                    tint = colors.warmLamp,
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = "分享此刻",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (effectiveMapEnabled) {
                        "拍下眼前风景或录段语音，分享给${roleName}或留存到陪伴地图"
                    } else {
                        "拍下眼前风景或录段语音，把这一刻分享给${roleName}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.warmLamp,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocationStatusCard(
    roleName: String,
    snapshot: LocationSnapshot?,
    telemetry: LocationLiveTelemetry,
    settings: PrivacySettings,
    isSharingActive: Boolean,
    isUploadingLocation: Boolean,
    hasLocationPermission: Boolean,
    travelState: TravelLiveSnapshot,
    homecomingHint: String? = null,
    onUploadLocationNow: () -> Unit,
    onOpenTravelSheet: () -> Unit,
    onOpenMapScene: () -> Unit = {},
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val precision = snapshot?.addressPrecision ?: "district"
    var liveNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val stealth = settings.isLocationStealthActive(liveNowMs)

    // Isolated 15s relative-time ticker strictly scoped to LocationStatusCard (zero HomeScreen recomposition!)
    LaunchedEffect(snapshot?.capturedAt, telemetry.lastSyncedAtMs, isSharingActive) {
        liveNowMs = System.currentTimeMillis()
        if (!isSharingActive && snapshot == null && !stealth) return@LaunchedEffect
        while (true) {
            delay(15_000L)
            liveNowMs = System.currentTimeMillis()
        }
    }

    val preview = when {
        stealth -> "隐身模式中（暂停位置更新）"
        isSharingActive && !hasLocationPermission -> "未授予定位权限，可在位置隐私中管理"
        isSharingActive && snapshot != null && snapshot.resolvedPreview.isNotBlank() -> "分享给$roleName · ${snapshot.resolvedPreview}"
        isSharingActive -> "位置共享已开启，正在获取定位…"
        else -> "位置共享已关闭，可单次上报位置。"
    }

    GlassCard(onClick = onClick) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.LocationOn,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "位置陪伴",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
            }
            PrivacyBadge(
                precision = precision,
                isSharingActive = isSharingActive,
                isStealthActive = stealth,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = preview,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
        )
        if (!homecomingHint.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                color = colors.warmLampSoft,
                border = BorderStroke(1.dp, colors.warmLampBorder),
            ) {
                Text(
                    text = homecomingHint,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.warmLamp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        LiveGpsStatusChip(
            telemetry = telemetry.copy(isUploading = telemetry.isUploading || isUploadingLocation),
            snapshot = snapshot,
            nowMs = liveNowMs,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickLocationUploadButton(
                isUploading = isUploadingLocation || telemetry.isUploading,
                enabled = !stealth,
                onClick = onUploadLocationNow,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            CompactActionPill(
                text = "推窗看她",
                leadingIcon = Icons.Rounded.AutoAwesome,
                onClick = onOpenMapScene,
                containerColor = colors.warmLampSoft,
                borderColor = colors.warmLampBorder,
                contentColor = colors.warmLamp,
                horizontalPadding = 14.dp,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .heightIn(min = 48.dp),
            )
            if (travelState.isActivelyTraveling) {
                CompactActionPill(
                    text = TravelCardCopy.formatCompactEntryPill(travelState),
                    leadingIcon = TravelCardCopy.iconForMode(
                        travelState.activePlan?.mode?.takeIf { it.isNotBlank() } ?: travelState.mode,
                    ),
                    onClick = onOpenTravelSheet,
                    containerColor = colors.accentSoft,
                    borderColor = colors.accentBorder,
                    contentColor = colors.accentPrimary,
                    horizontalPadding = 14.dp,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .heightIn(min = 48.dp),
                )
            }
        }
    }
}

internal enum class NowPlayingMediaKind {
    MUSIC,
    PODCAST,
    BACKGROUND_AUDIO,
    VIDEO,
}

internal enum class NowPlayingFooterTone {
    LIVE_ACCENT,
    PAUSED_WARM,
    MUTED,
}

internal data class NowPlayingCardModel(
    val cardTitle: String,
    val mediaKind: NowPlayingMediaKind,
    val hasActiveMedia: Boolean,
    val isPlaying: Boolean,
    val primaryText: String,
    val secondaryText: String,
    val sourceApp: String,
    val footerLabel: String,
    val footerTone: NowPlayingFooterTone,
)

/**
 * Pure JVM-testable presentation resolver for [NowPlayingStatusCard]:
 * - Classifies music vs podcast vs background-audio video (`B站`/`YouTube`/`小宇宙` etc.)
 * - Strips cramped video background-mode suffixes (e.g. `·后台听视频`) from artist lines
 * - Keeps source app cleanly separated in the bottom live-state pill (`播放中 · <app>` / `已暂停 · <app>`)
 */
internal object NowPlayingCardPresentation {
    private val PODCAST_MARKERS = listOf(
        "小宇宙",
        "podcast",
        "播客",
        "喜马拉雅",
        "蜻蜓",
        "荔枝",
        "猫耳",
        "漫播",
        "audible",
        "overcast",
        "castro",
        "pocket casts",
    )

    private val BACKGROUND_AUDIO_MARKERS = listOf(
        "后台听视频",
        "听视频",
        "后台收听",
        "语音播报",
    )

    private val VIDEO_MARKERS = listOf(
        "b站",
        "哔哩哔哩",
        "bilibili",
        "youtube",
        "抖音",
        "快手",
        "爱奇艺",
        "优酷",
        "腾讯视频",
        "芒果tv",
        "netflix",
        "twitch",
        "斗鱼",
        "虎牙",
        "小红书",
    )

    private val BACKGROUND_SUFFIX_REGEX = Regex(
        """(?i)[\s·•\-—|/（(]*后台(?:听视频|播放|收听)中?[）)]*""",
    )

    private val TRAILING_SEPARATORS = charArrayOf(' ', '\t', '·', '•', '-', '—', '|', '/', '：', ':')

    fun classifyMediaKind(app: String, artist: String): NowPlayingMediaKind {
        val haystack = "${app.trim()} ${artist.trim()}".lowercase()
        if (PODCAST_MARKERS.any { haystack.contains(it) }) {
            return NowPlayingMediaKind.PODCAST
        }
        if (BACKGROUND_AUDIO_MARKERS.any { haystack.contains(it) }) {
            return NowPlayingMediaKind.BACKGROUND_AUDIO
        }
        if (VIDEO_MARKERS.any { haystack.contains(it) }) {
            return NowPlayingMediaKind.VIDEO
        }
        return NowPlayingMediaKind.MUSIC
    }

    fun cleanArtist(rawArtist: String, rawApp: String): String {
        val stripped = BACKGROUND_SUFFIX_REGEX.replace(rawArtist.trim(), "")
            .trim(*TRAILING_SEPARATORS)
        if (stripped.isBlank()) return ""
        val cleanApp = rawApp.trim()
        if (cleanApp.isNotEmpty() && stripped.equals(cleanApp, ignoreCase = true)) {
            return ""
        }
        return stripped
    }

    fun cleanSourceApp(rawApp: String): String {
        val trimmed = rawApp.trim()
        if (trimmed.isBlank()) return ""
        val cleaned = BACKGROUND_SUFFIX_REGEX.replace(trimmed, "").trim(*TRAILING_SEPARATORS)
        return cleaned.ifBlank { trimmed }
    }

    fun resolve(
        enabled: Boolean,
        hasNotificationListenerPermission: Boolean,
        nowPlaying: NowPlayingInfo?,
    ): NowPlayingCardModel {
        if (!enabled) {
            return NowPlayingCardModel(
                cardTitle = "正在听的歌",
                mediaKind = NowPlayingMediaKind.MUSIC,
                hasActiveMedia = false,
                isPlaying = false,
                primaryText = "默认关闭",
                secondaryText = "点击去设置开启",
                sourceApp = "",
                footerLabel = "点此开启",
                footerTone = NowPlayingFooterTone.MUTED,
            )
        }
        if (!hasNotificationListenerPermission) {
            return NowPlayingCardModel(
                cardTitle = "正在听的歌",
                mediaKind = NowPlayingMediaKind.MUSIC,
                hasActiveMedia = false,
                isPlaying = false,
                primaryText = "需要媒体读取权限",
                secondaryText = "仅同步当前播放状态",
                sourceApp = "",
                footerLabel = "前往系统授权",
                footerTone = NowPlayingFooterTone.PAUSED_WARM,
            )
        }
        if (nowPlaying == null || nowPlaying.title.isBlank()) {
            return NowPlayingCardModel(
                cardTitle = "正在听的歌",
                mediaKind = NowPlayingMediaKind.MUSIC,
                hasActiveMedia = false,
                isPlaying = false,
                primaryText = "此刻静悄悄",
                secondaryText = "播放音乐或播客时同步",
                sourceApp = "",
                footerLabel = "自动同步就绪",
                footerTone = NowPlayingFooterTone.MUTED,
            )
        }

        val kind = classifyMediaKind(app = nowPlaying.app, artist = nowPlaying.artist)
        val cardTitle = when (kind) {
            NowPlayingMediaKind.MUSIC -> "正在听的歌"
            NowPlayingMediaKind.PODCAST -> "正在收听"
            NowPlayingMediaKind.BACKGROUND_AUDIO -> "正在收听"
            NowPlayingMediaKind.VIDEO -> "正在播放"
        }
        val sourceApp = cleanSourceApp(nowPlaying.app)
        val cleanedArtist = cleanArtist(nowPlaying.artist, sourceApp)
        val fallbackAlbum = nowPlaying.album.trim().takeIf {
            it.isNotBlank() && !it.equals(sourceApp, ignoreCase = true)
        }.orEmpty()
        val secondary = when {
            cleanedArtist.isNotBlank() -> cleanedArtist
            fallbackAlbum.isNotBlank() -> fallbackAlbum
            kind == NowPlayingMediaKind.PODCAST -> "播客节目"
            kind == NowPlayingMediaKind.BACKGROUND_AUDIO -> "后台音频"
            kind == NowPlayingMediaKind.VIDEO -> "视频内容"
            else -> "当前播放曲目"
        }
        val stateWord = if (nowPlaying.isPlaying) "播放中" else "已暂停"
        val footerLabel = if (sourceApp.isNotBlank()) "$stateWord · $sourceApp" else stateWord
        val footerTone = if (nowPlaying.isPlaying) {
            NowPlayingFooterTone.LIVE_ACCENT
        } else {
            NowPlayingFooterTone.PAUSED_WARM
        }

        return NowPlayingCardModel(
            cardTitle = cardTitle,
            mediaKind = kind,
            hasActiveMedia = true,
            isPlaying = nowPlaying.isPlaying,
            primaryText = nowPlaying.title.trim(),
            secondaryText = secondary,
            sourceApp = sourceApp,
            footerLabel = footerLabel,
            footerTone = footerTone,
        )
    }
}

/**
 * Shared concentric `28.dp` soft-tinted icon badge + title header used by BOTH Home Bento live
 * status cards ([NowPlayingStatusCard] and [HealthSummaryStatusCard]) so optical icon weight,
 * corner concentricity (`BotanicalRadius.Control` / `8.dp`), and title baseline match pixel-for-pixel.
 */
@Composable
internal fun BentoStatusCardHeader(
    icon: ImageVector,
    title: String,
    iconTint: Color,
    badgeContainerColor: Color,
    badgeBorderColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(BotanicalRadius.ControlShape)
                .background(badgeContainerColor)
                .border(BorderStroke(1.dp, badgeBorderColor), BotanicalRadius.ControlShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun BentoFooterStatusPill(
    text: String,
    containerColor: Color,
    borderColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
) {
    Surface(
        modifier = modifier,
        shape = BotanicalRadius.ControlShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun HealthSummaryStatusCard(
    enabled: Boolean,
    summary: HealthSummarySnapshot,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tourFogProgress: TourFogProgressSummary? = null,
    equalizeHeight: Boolean = false,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
    ) {
        BentoStatusCardHeader(
            icon = Icons.Rounded.Favorite,
            title = "健康作息",
            iconTint = if (enabled) colors.coralAlert else colors.textTertiary,
            badgeContainerColor = if (enabled) colors.coralAlertSoft else colors.surfaceElevated,
            badgeBorderColor = if (enabled) colors.coralAlertBorder else colors.hairlineRim,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = HealthCardCopy.formatPrimaryLine(enabled, summary),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = if (enabled) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = HealthCardCopy.formatSecondaryLine(enabled, summary),
            style = MaterialTheme.typography.bodySmall,
            color = if (enabled) colors.textSecondary else colors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(10.dp))
        if (equalizeHeight) {
            Spacer(modifier = Modifier.weight(1f))
        }
        if (enabled && tourFogProgress != null && (tourFogProgress.isCumulative || tourFogProgress.currentSteps > 0 || summary.todaySteps != null)) {
            val fogCaption = tourFogProgress.nextMilestone?.let { next ->
                val countLabel = if (tourFogProgress.isCumulative && tourFogProgress.unlockedCount > 0) {
                    "累计 ${tourFogProgress.unlockedCount}/${tourFogProgress.milestones.size} · "
                } else {
                    "同行 · "
                }
                "${countLabel}${next.name} ${tourFogProgress.percentToNext}%"
            } ?: "同行巡演 · 已全部点亮"
            Text(
                text = fogCaption,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.accentPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(5.dp))
            LinearProgressIndicator(
                progress = { tourFogProgress.progressToNext.coerceIn(0.04f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape),
                color = colors.accentPrimary,
                trackColor = colors.accentSoft,
            )
        } else {
            val footerText = when {
                !enabled -> "点此开启"
                summary.todaySteps != null -> "今日步数已同步"
                else -> "点此查看详情"
            }
            BentoFooterStatusPill(
                text = footerText,
                containerColor = if (enabled && summary.todaySteps != null) colors.accentSoft else colors.surfaceElevated,
                borderColor = if (enabled && summary.todaySteps != null) colors.accentBorder else colors.hairlineRim,
                contentColor = if (enabled && summary.todaySteps != null) colors.accentPrimary else colors.textTertiary,
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AvatarZoomOverlay(
    roleName: String,
    avatarUrl: String,
    isPaired: Boolean,
    moodLabel: String,
    moodEmoji: String,
    quote: String,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        state = backVisualState,
        onBack = onDismiss,
    )

    val closeButton = remember { FocusRequester() }
    LaunchedEffect(Unit) { closeButton.requestFocus() }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (colors.isDark) 0.68f else 0.45f))
            .safeDrawingPadding()
            .padding(horizontal = 22.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val avatarSize = minOf(220.dp, maxHeight * 0.52f, maxWidth - 40.dp).coerceAtLeast(64.dp)
        Box(Modifier.matchParentSize().pointerInput(onDismiss) {
            detectTapGestures { onDismiss() }
        })
        GlassCard(
            containerColor = colors.frostedCardStrong,
            cornerRadius = BotanicalRadius.Stage,
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .predictiveBackGraphics(backTransform)
                .semantics { paneTitle = "头像预览" }
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.align(Alignment.End).focusRequester(closeButton),
                ) { Text("收起") }
                Column(
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val avatarModifier = if (sharedTransitionScope != null) {
                            with(sharedTransitionScope) {
                                Modifier
                                    .size(avatarSize)
                                    .sharedBounds(
                                        sharedContentState = rememberSharedContentState(HERO_AVATAR_SHARED_KEY),
                                        animatedVisibilityScope = animatedVisibilityScope,
                                    )
                            }
                        } else {
                            Modifier.size(avatarSize)
                        }
                        CompanionAvatar(
                            avatarUrl = avatarUrl,
                            roleName = roleName,
                            isPaired = isPaired,
                            shape = MaterialTheme.shapes.large,
                            fallbackIconSize = 56.dp,
                            initialStyle = MaterialTheme.typography.displaySmall,
                            modifier = avatarModifier,
                        )
                        Text(
                            text = "$roleName · ${moodEmoji.ifBlank { "🌿" }} ${moodLabel.ifBlank { "安静陪伴中" }}",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        if (quote.isNotBlank()) {
                            Text(
                                text = quote,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
            }
        }
    }
}
