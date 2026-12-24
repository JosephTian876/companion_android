package com.companion.space.preview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiagnosticStatus
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GamesStatus
import com.companion.space.core.model.GatewayCapabilities
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.MapServiceStatus
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.model.TogetherStatus
import com.companion.space.core.model.WindowMicroInteraction
import com.companion.space.core.preferences.ServerCapabilities
import com.companion.space.feature.games.DailyChatCardState
import com.companion.space.feature.games.DailyChatFlipCard
import com.companion.space.feature.games.GameCatalogItem
import com.companion.space.feature.games.GameCategory
import com.companion.space.feature.games.GameEmblemBadge
import com.companion.space.feature.games.StarlightGamesCatalog
import com.companion.space.feature.map.MapTopSegment
import com.companion.space.feature.map.UnifiedLocationHeaderBar
import com.companion.space.feature.pairing.PairingTab
import com.companion.space.feature.pairing.PairingThreeStepGuideContent
import com.companion.space.feature.settings.ServerCapabilityRadarItem
import com.companion.space.feature.settings.buildServerCapabilityRadar
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.DistancePill
import com.companion.space.ui.components.FloatingNavIsland
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionSpaceTheme
import com.companion.space.ui.theme.CottageScheduleCapsuleResolver
import com.companion.space.widget.BotanicalGlanceThemeResolver

/**
 * Synthetic public-demo Jetpack Compose @Preview gallery for Companion Space visual showcase.
 * Features original copyright-free vector piano motif artwork & 100% synthetic demo records
 * (zero real private chats, zero real addresses/QQ/IPs, zero copyrighted CGs/sprites).
 * Compiled strictly inside the `debug` source set (excluded from release & releaseLite APKs).
 */
private object DemoData {
    const val ROLE_NAME = "冬马和纱"
    const val ROLE_SHORT = "和纱"
    const val USER_NAME = "有所思"
    const val USER_CITY = "上海"
    const val COMP_CITY = "维也纳"
    const val LAN_URL = "http://192.168.1.10:6322"

    val showcaseGames: List<GameCatalogItem> = listOf(
        GameCatalogItem(
            gameType = "gomoku",
            title = "五子棋",
            subtitle = "经典五子连珠，练琴间隙轻松手谈一局",
            emoji = "⚫",
            stats = GameStatsRecord("gomoku", "五子棋", userWins = 6, companionWins = 4, draws = 1),
            isServerAvailable = true,
            category = GameCategory.BOARD,
            categoryTag = "棋类",
            supportsSideChoice = true,
        ),
        GameCatalogItem(
            gameType = "splendor",
            title = "璀璨宝石",
            subtitle = "收集宝石发展商路，优雅桌面博弈",
            emoji = "💎",
            stats = GameStatsRecord("splendor", "璀璨宝石", userWins = 4, companionWins = 3, draws = 0),
            isServerAvailable = true,
            category = GameCategory.STRATEGY,
            categoryTag = "策略桌游",
            aiFill = true,
            minPlayers = 2,
            maxPlayers = 4,
        ),
        GameCatalogItem(
            gameType = "draw_guess",
            title = "你画我猜",
            subtitle = "灵魂画笔接力，猜猜和纱画的是什么",
            emoji = "🎨",
            stats = GameStatsRecord("draw_guess", "你画我猜", userWins = 5, companionWins = 4, draws = 2),
            isServerAvailable = true,
            category = GameCategory.CARD_PARTY,
            categoryTag = "扑克派对",
        ),
        GameCatalogItem(
            gameType = "turtle_soup",
            title = "海龟汤",
            subtitle = "冬夜微推理，层层抽丝剥茧还原真相",
            emoji = "🥣",
            stats = GameStatsRecord("turtle_soup", "海龟汤", userWins = 3, companionWins = 2, draws = 1),
            isServerAvailable = true,
            category = GameCategory.DEDUCTION_COOP,
            categoryTag = "推理合作",
            supportsCoop = true,
        ),
    )
}

/**
 * 100% original copyright-free vector piano-key & botanical music-note emblem avatar
 * rendered purely via Jetpack Compose Canvas (zero third-party artwork or sprites).
 */
@Composable
private fun PianoMotifAvatar(
    modifier: Modifier = Modifier,
    borderWidth: Dp = 2.dp,
) {
    val colors = BotanicalTheme.colors
    val isDark = colors.isDark
    val bgStart = if (isDark) Color(0xFF1A342B) else Color(0xFFF3F7F1)
    val bgEnd = if (isDark) Color(0xFF28241C) else Color(0xFFFAF1E2)
    val keyWhite = if (isDark) Color(0xFFEBE4D4) else Color(0xFFFFFFFF)
    val keyEdge = if (isDark) Color(0xFF506B5E) else Color(0xFFCAD8CE)
    val keyBlack = if (isDark) Color(0xFF101916) else Color(0xFF25322B)
    val noteColor = if (isDark) Color(0xFF7FD1A5) else Color(0xFF2D6A4F)
    val sparkleGold = if (isDark) Color(0xFFE5BD79) else Color(0xFFB67B3E)

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(bgStart, bgEnd)))
            .border(borderWidth, colors.accentPrimary.copy(alpha = 0.62f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Delicate lower-arc miniature grand piano keyboard (4 white + 3 black keys)
            val kbTop = h * 0.56f
            val kbHeight = h * 0.36f
            val kbLeft = w * 0.16f
            val kbWidth = w * 0.68f
            val keyW = kbWidth / 4f
            for (i in 0 until 4) {
                val kx = kbLeft + i * keyW
                drawRoundRect(
                    color = keyWhite,
                    topLeft = Offset(kx + 0.6.dp.toPx(), kbTop),
                    size = Size(keyW - 1.2.dp.toPx(), kbHeight),
                    cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                )
                drawRoundRect(
                    color = keyEdge,
                    topLeft = Offset(kx + 0.6.dp.toPx(), kbTop),
                    size = Size(keyW - 1.2.dp.toPx(), kbHeight),
                    cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                    style = Stroke(width = 0.8.dp.toPx()),
                )
            }
            // 3 ebony accidental keys
            val blackW = keyW * 0.56f
            val blackH = kbHeight * 0.56f
            listOf(0, 1, 2).forEach { idx ->
                val bx = kbLeft + (idx + 1) * keyW - blackW / 2f
                drawRoundRect(
                    color = keyBlack,
                    topLeft = Offset(bx, kbTop),
                    size = Size(blackW, blackH),
                    cornerRadius = CornerRadius(1.8.dp.toPx(), 1.8.dp.toPx()),
                )
            }

            // Graceful minimalist double eighth-note above keys
            val headR = w * 0.068f
            val n1 = Offset(w * 0.38f, h * 0.43f)
            val n2 = Offset(w * 0.60f, h * 0.39f)
            val strokeW = (w * 0.042f).coerceAtLeast(1.6.dp.toPx())
            drawLine(
                color = noteColor,
                start = Offset(n1.x + headR * 0.72f, n1.y),
                end = Offset(n1.x + headR * 0.72f, h * 0.21f),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = noteColor,
                start = Offset(n2.x + headR * 0.72f, n2.y),
                end = Offset(n2.x + headR * 0.72f, h * 0.17f),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = noteColor,
                start = Offset(n1.x + headR * 0.72f, h * 0.21f),
                end = Offset(n2.x + headR * 0.72f, h * 0.17f),
                strokeWidth = strokeW * 1.35f,
                cap = StrokeCap.Round,
            )
            drawCircle(noteColor, radius = headR, center = n1)
            drawCircle(noteColor, radius = headR, center = n2)

            // Warm autumn/winter tiny four-point gold glint
            val sx = w * 0.74f
            val sy = h * 0.27f
            val sr = w * 0.055f
            drawLine(sparkleGold, Offset(sx - sr, sy), Offset(sx + sr, sy), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(sparkleGold, Offset(sx, sy - sr), Offset(sx, sy + sr), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

// =================================================================================================
// 1 & 2. HERO HOME + 时光手记 (LIGHT & DARK) — Hero Trio Left + Light/Dark Theme Showcase
// =================================================================================================

@Preview(name = "HeroHomeLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewHeroHomeLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        ShowcaseHomeContent(isDark = false)
    }
}

@Preview(name = "HeroHomeDark", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewHeroHomeDark() {
    CompanionSpaceTheme(themeMode = ThemeMode.DARK) {
        ShowcaseHomeContent(isDark = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowcaseHomeContent(isDark: Boolean) {
    val colors = BotanicalTheme.colors
    val scheduleTokens = CottageScheduleCapsuleResolver.tokensForCanonicalTheme(
        themeId = if (isDark) "night" else "courtyard",
        preferDark = isDark,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background))),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            // 1. Living Character Hero Card
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = BotanicalRadius.Stage,
                containerColor = colors.frostedCardStrong,
                contentPadding = PaddingValues(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                    ) {
                        Box(modifier = Modifier.size(64.dp)) {
                            PianoMotifAvatar(modifier = Modifier.fillMaxSize())
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(colors.success.copy(alpha = 0.30f)),
                                )
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(colors.success)
                                        .border(2.dp, colors.frostedCardStrong, CircleShape),
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = DemoData.ROLE_NAME,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.hairlineRim),
                                ) {
                                    Box(
                                        modifier = Modifier.size(32.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Search,
                                            contentDescription = "全站搜索",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                }
                            }
                            Surface(
                                shape = CircleShape,
                                color = colors.accentSoft,
                                border = BorderStroke(1.dp, colors.accentBorder),
                            ) {
                                Text(
                                    text = if (isDark) "🌙 琴房暖灯夜练" else "🎹 午后练琴小憩",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (isDark) Icons.Rounded.NightsStay else Icons.Rounded.WbSunny,
                                    contentDescription = null,
                                    tint = colors.warmLamp,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = if (isDark) "维也纳 · 21:15 · 细雪微凉 2°C" else "维也纳 · 15:20 · 晴朗微风 14°C",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Cottage Schedule Capsule
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = scheduleTokens.container,
                        border = BorderStroke(1.dp, scheduleTokens.border),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = scheduleTokens.badgeBg,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(scheduleTokens.badgeInk),
                                    )
                                    Text(
                                        text = "进行中",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = scheduleTokens.badgeInk,
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isDark) "琴房慢练夜曲与整理乐谱" else "金色大厅彩排与练习曲合奏",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = scheduleTokens.primaryInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (isDark) "维也纳琴房 · 20:30–22:00 · 4/5" else "排练厅 · 14:30–16:00 · 3/5",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheduleTokens.secondaryInk,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Quote Box
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = if (isDark) {
                                "「${DemoData.USER_NAME}，琴房窗外飘雪了，今晚来一局五子棋？」"
                            } else {
                                "「${DemoData.USER_NAME}，刚结束彩排，窗外梧桐叶落了满阶。」"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            maxLines = 2,
                        )
                    }

                    DistancePill(
                        userCity = DemoData.USER_CITY,
                        companionCity = DemoData.COMP_CITY,
                        distanceKm = 8490.0,
                        isPaired = true,
                        isOnline = true,
                        resonanceBadge = if (isDark) "❄️ 归途初雪" else "☀️ 天光共鸣",
                        onClick = {},
                    )
                }
            }

            // 2. Window Mood Strip (推窗见冬马和纱 · 隔空微互动)
            GlassCard(
                containerColor = colors.warmLampSoft,
                borderColor = colors.warmLampBorder,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CameraAlt,
                                contentDescription = null,
                                tint = colors.warmLamp,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "推窗见${DemoData.ROLE_NAME} · 隔空互动",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                        }
                        Text(
                            text = "直连对话余韵 ›",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.warmLamp,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        WindowMicroInteraction.entries.forEach { action ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = colors.frostedCardStrong,
                                border = BorderStroke(1.dp, colors.warmLampBorder),
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Text(text = action.emoji, fontSize = 13.sp)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = action.label,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.warmLamp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Compact Dual Live Status Cards (正在听的歌 + 健康作息)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassCard(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "正在听的歌",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "夜曲 Op.9 No.2",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = "钢琴独奏 · 同频播放",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }

                GlassCard(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = colors.coralAlert,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "健康作息",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "6,840 步 · 7.5h",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                        maxLines = 1,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { 0.72f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape),
                        color = colors.accentPrimary,
                        trackColor = colors.accentSoft,
                    )
                }
            }

            // 4. Unified 时光手记 Card
            GlassCard(
                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 13.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoStories,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = "时光手记",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "12 篇",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textTertiary,
                        )
                    }
                    CompactActionPill(
                        text = "记一笔",
                        leadingIcon = Icons.Rounded.Add,
                        onClick = {},
                    )
                }
                Spacer(modifier = Modifier.height(7.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.accentSoft,
                        border = BorderStroke(1.dp, colors.accentBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Cake,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "初雪音乐会 · 还有 18 天",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.accentPrimary,
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = colors.warmLampSoft,
                        border = BorderStroke(1.dp, colors.warmLampBorder),
                    ) {
                        Text(
                            text = "📮 维也纳明信片 ×3",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.warmLamp,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "📌 🎹 金色大厅试音手记",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "12/24 14:40",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                        )
                    }
                    Text(
                        text = "给${DemoData.USER_NAME}留了一张傍晚彩排的座位票根，夹进离线暖纸手记本里好好收着。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 5-Tab Botanical Floating Nav Island
        FloatingNavIsland(
            selectedTab = MainTab.HOME,
            onSelectTab = {},
            onHaptic = {},
            tabs = MainTab.FULL_MAP_TABS,
            enableBackdropBlur = false,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp),
        )
    }
}

// =================================================================================================
// 3. HERO GAMES HUB (CENTER PHONE) — 107 Warm-Paper Games + Starlight Random Pick + 游戏 Tab
// =================================================================================================

@Preview(name = "HeroGamesLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewHeroGamesLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background))),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, top = 36.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Header
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "和${DemoData.ROLE_NAME}玩一局",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "${DemoData.USER_NAME} · 已同步 94 款房间游戏 + 13 款日常互动",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }

                // Flagship Total Scoreboard + Starlight Random Pick
                GlassCard(
                    containerColor = colors.frostedCardStrong,
                    borderColor = colors.accentBorder,
                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PianoMotifAvatar(
                                modifier = Modifier.size(36.dp),
                                borderWidth = 1.5.dp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "默契总战绩",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "${DemoData.USER_NAME} × ${DemoData.ROLE_SHORT} · 本机记录 46 场",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary,
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = colors.accentSoft,
                                border = BorderStroke(1.dp, colors.accentBorder),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.success),
                                    )
                                    Text(
                                        text = "在线",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = colors.accentPrimary,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DemoScoreCell("${DemoData.USER_NAME}赢", 21, colors.accentPrimary, Modifier.weight(1f))
                            DemoScoreCell("平局", 7, colors.warmLamp, Modifier.weight(1f))
                            DemoScoreCell("${DemoData.ROLE_SHORT}赢", 18, colors.coralAlert, Modifier.weight(1f))
                        }

                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = colors.warmLampSoft,
                            border = BorderStroke(1.dp, colors.warmLampBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = colors.warmLamp,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "星穹随机摇一局",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.warmLamp,
                                )
                            }
                        }
                    }
                }

                // Pinyin Instant Search Capsule
                Surface(
                    shape = CircleShape,
                    color = colors.frostedCard,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 13.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = "搜 107 款游戏（拼音首字母如 lrs / wzq / klmg）",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Category Pills Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    listOf("全部" to true, "棋类 16" to false, "策略 23" to false, "派对 21" to false, "日常 13" to false).forEach { (label, active) ->
                        Surface(
                            shape = CircleShape,
                            color = if (active) colors.accentPrimary else colors.frostedCard,
                            border = BorderStroke(1.dp, if (active) colors.accentPrimary else colors.hairlineRim),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (active) colors.accentOnPrimary else colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }

                // 4 Flagship Warm-Paper Game Cards with Genuine GameEmblemBadge
                DemoData.showcaseGames.forEach { game ->
                    DemoGameCard(game = game)
                }
            }

            FloatingNavIsland(
                selectedTab = MainTab.GAMES,
                onSelectTab = {},
                onHaptic = {},
                tabs = MainTab.FULL_MAP_TABS,
                enableBackdropBlur = false,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun DemoScoreCell(
    label: String,
    value: Int,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = valueColor,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun DemoGameCard(
    game: GameCatalogItem,
) {
    val colors = BotanicalTheme.colors
    val userWins = game.stats?.userWins ?: 0
    val compWins = game.stats?.companionWins ?: 0
    GlassCard(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GameEmblemBadge(
                gameKind = game.canonicalKind,
                category = game.category,
                emoji = game.safeDisplayEmoji,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = game.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                    )
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = colors.accentSoft,
                        border = BorderStroke(0.75.dp, colors.accentBorder),
                    ) {
                        Text(
                            text = game.categoryTag,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentPrimary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
                Text(
                    text = game.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceElevated,
                        border = BorderStroke(0.75.dp, colors.hairlineRim),
                    ) {
                        Text(
                            text = "${DemoData.USER_NAME} $userWins : $compWins ${DemoData.ROLE_SHORT}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.accentPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    val badge = when {
                        game.aiFill && game.maxPlayers > 2 -> "2–4人·AI补位"
                        game.supportsCoop -> "协作"
                        else -> ""
                    }
                    if (badge.isNotBlank()) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                        )
                    }
                }
            }
            if (game.supportsSideChoice) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                ) {
                    Box(modifier = Modifier.padding(7.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colors.accentPrimary,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = colors.accentOnPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "开局",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentOnPrimary,
                    )
                }
            }
        }
    }
}

// =================================================================================================
// 4. HERO MAP TAB (RIGHT PHONE) — Embedded Apple Maps Style Mobile View + Dual-City Card
// =================================================================================================

@Preview(name = "HeroMapLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewHeroMapLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background))),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Seamless edge-to-edge top header container behind status bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.frostedCardStrong)
                        .padding(top = 34.dp),
                ) {
                    UnifiedLocationHeaderBar(
                        selectedSegment = MapTopSegment.MAP,
                        onSelectSegment = {},
                        precision = "district",
                        isSharingActive = true,
                        isStealthActive = false,
                        onOpenPrivacySheet = {},
                        isLiveEarthActive = true,
                        canUseLiveEarth = true,
                        onToggleEarthCard = {},
                        showEarthMenu = false,
                        onOpenEarthMenu = {},
                        onDismissEarthMenu = {},
                        onForceRefreshEarth = {},
                        onOpenTravelPlanSheet = {},
                        showCompactGpsPill = false,
                        isGpsHudExpanded = false,
                        gpsTelemetry = LocationLiveTelemetry(),
                        gpsSnapshot = null,
                        isUploadingLocation = false,
                        onToggleGpsHud = {},
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    // Apple Maps Style Embedded Mobile Map Stage
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(322.dp),
                        shape = BotanicalRadius.StageShape,
                        color = Color(0xFFE7EFF2),
                        border = BorderStroke(1.dp, colors.hairlineRim),
                        shadowElevation = 2.dp,
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            AppleMapsStyleCartographyCanvas(
                                accentPrimary = colors.accentPrimary,
                                warmLamp = colors.warmLamp,
                                modifier = Modifier.fillMaxSize(),
                            )

                            // Top Floating Apple Maps Style Mode Capsule Row
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                listOf("3D建筑" to true, "卫星地球" to false, "实景夜景" to false, "矢量手绘" to false).forEach { (label, active) ->
                                    Surface(
                                        shape = CircleShape,
                                        color = if (active) Color(0xFFB57249) else Color(0xF0FFFFFF),
                                        border = BorderStroke(0.75.dp, if (active) Color(0xFF9F5E38) else Color(0xFFD9DFDA)),
                                        shadowElevation = 2.dp,
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            ),
                                            color = if (active) Color.White else Color(0xFF33443B),
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }

                            // Right Single-Column Minimalist Control Rail
                            Column(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(
                                    Icons.Rounded.Search,
                                    Icons.Rounded.MyLocation,
                                    Icons.Rounded.Explore,
                                    Icons.Rounded.Layers,
                                ).forEach { icon ->
                                    Surface(
                                        shape = CircleShape,
                                        color = Color(0xF2FFFFFF),
                                        border = BorderStroke(0.75.dp, Color(0xFFD6DFD9)),
                                        shadowElevation = 3.dp,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = Color(0xFF2B4136),
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            // Companion Pin Label (Vienna Musikverein)
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 66.dp, end = 60.dp),
                                shape = CircleShape,
                                color = Color(0xFAFFFFFF),
                                border = BorderStroke(1.2.dp, colors.warmLamp),
                                shadowElevation = 4.dp,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    PianoMotifAvatar(
                                        modifier = Modifier.size(20.dp),
                                        borderWidth = 1.dp,
                                    )
                                    Text(
                                        text = "维也纳 · 金色大厅",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                    )
                                }
                            }

                            // User Pin Label (Shanghai · 有所思)
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 24.dp, bottom = 46.dp),
                                shape = CircleShape,
                                color = Color(0xFAFFFFFF),
                                border = BorderStroke(1.2.dp, colors.accentPrimary),
                                shadowElevation = 4.dp,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(colors.accentPrimary),
                                    )
                                    Text(
                                        text = "上海 · ${DemoData.USER_NAME}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                    )
                                }
                            }

                            // Bottom-Right Subtle Attribution Chip
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp),
                                shape = CircleShape,
                                color = Color(0xE8FFFFFF),
                                border = BorderStroke(0.75.dp, colors.accentBorder),
                            ) {
                                Text(
                                    text = "☀️ 晴朗天光 · 巡演通勤弧",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = colors.accentPrimary,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    // Dual-City Companion Card (Apple Maps Bottom Drawer Aesthetics)
                    GlassCard(
                        cornerRadius = BotanicalRadius.Stage,
                        containerColor = colors.frostedCardStrong,
                        contentPadding = PaddingValues(15.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PianoMotifAvatar(
                                        modifier = Modifier.size(40.dp),
                                        borderWidth = 1.5.dp,
                                    )
                                    Column {
                                        Text(
                                            text = "维也纳金色大厅 · 彩排琴房",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = colors.textPrimary,
                                        )
                                        Text(
                                            text = "${DemoData.ROLE_NAME} · 晴朗微风 14°C · 15:20 CET",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary,
                                        )
                                    }
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = colors.accentSoft,
                                    border = BorderStroke(1.dp, colors.accentBorder),
                                ) {
                                    Text(
                                        text = "8,490 km",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.accentPrimary,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            }

                            // Micro-Story Arc Pill
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = colors.surfaceElevated,
                                border = BorderStroke(1.dp, colors.hairlineRim),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "📖 第 2/4 幕 · 维也纳冬日巡演四日拾光",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = colors.textPrimary,
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = colors.textTertiary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            // Dual-City Gradient Banner
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF473A2C), Color(0xFF7B5E42), Color(0xFF3E594A)),
                                        ),
                                    )
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column {
                                        Text(
                                            text = "上海 · ${DemoData.USER_NAME}",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = Color(0xFFFFF8EE),
                                        )
                                        Text(
                                            text = "22:20 · 晴 12°C",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFE7DAC8),
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = "🎹 跨城琴声共鸣",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color(0xFFF6D9A5),
                                        )
                                        Text(
                                            text = "···· ✈ ···· 时差 -7h",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFDCD3C5),
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "维也纳 · ${DemoData.ROLE_SHORT}",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = Color(0xFFFFF8EE),
                                        )
                                        Text(
                                            text = "15:20 · 微风 14°C",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFE7DAC8),
                                        )
                                    }
                                }
                            }

                            // Compact Afterglow Actions
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                WindowMicroInteraction.entries.forEach { action ->
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = colors.warmLampSoft,
                                        border = BorderStroke(1.dp, colors.warmLampBorder),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(vertical = 7.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(action.emoji, fontSize = 13.sp)
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = action.label,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.warmLamp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            FloatingNavIsland(
                selectedTab = MainTab.MAP,
                onSelectTab = {},
                onHaptic = {},
                tabs = MainTab.FULL_MAP_TABS,
                enableBackdropBlur = false,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun AppleMapsStyleCartographyCanvas(
    accentPrimary: Color,
    warmLamp: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        drawRect(Color(0xFFF3EFE6))

        // Danube river / bay water contour
        val water = Path().apply {
            moveTo(0f, h * 0.62f)
            cubicTo(w * 0.25f, h * 0.56f, w * 0.45f, h * 0.78f, w * 0.66f, h * 0.74f)
            cubicTo(w * 0.82f, h * 0.70f, w * 0.90f, h * 0.58f, w, h * 0.63f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(water, Color(0xFFC8E0EE))
        drawPath(water, Color(0xFFB3D1E3), style = Stroke(width = 1.4.dp.toPx()))

        // Stadtpark / botanical green park parcels
        drawRoundRect(
            color = Color(0xFFD0E5C8),
            topLeft = Offset(w * 0.08f, h * 0.16f),
            size = Size(w * 0.34f, h * 0.28f),
            cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
        )
        drawRoundRect(
            color = Color(0xFFD7E9CF),
            topLeft = Offset(w * 0.54f, h * 0.36f),
            size = Size(w * 0.28f, h * 0.22f),
            cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
        )

        val minorRoad = Color(0xFFFFFFFF)
        for (i in 1..6) {
            val x = w * (i / 7f)
            drawLine(minorRoad, Offset(x, 0f), Offset(x - w * 0.08f, h * 0.74f), strokeWidth = 2.6.dp.toPx())
        }
        for (j in 1..5) {
            val y = h * (j / 7f)
            drawLine(minorRoad, Offset(0f, y), Offset(w, y + h * 0.06f), strokeWidth = 2.4.dp.toPx())
        }

        // Golden Ringstrasse avenue
        val avenuePath = Path().apply {
            moveTo(0f, h * 0.44f)
            cubicTo(w * 0.30f, h * 0.36f, w * 0.62f, h * 0.42f, w, h * 0.22f)
        }
        drawPath(avenuePath, Color(0xFFE7C582), style = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round))
        drawPath(avenuePath, Color(0xFFFBE7B5), style = Stroke(width = 4.2.dp.toPx(), cap = StrokeCap.Round))

        // Crisp 3D isometric warm sunlit architectural footprints
        val buildings = listOf(
            Triple(Offset(w * 0.46f, h * 0.16f), Size(w * 0.12f, h * 0.11f), Color(0xFFE9E2D4)),
            Triple(Offset(w * 0.62f, h * 0.14f), Size(w * 0.14f, h * 0.13f), Color(0xFFE5DDD0)),
            Triple(Offset(w * 0.48f, h * 0.30f), Size(w * 0.10f, h * 0.09f), Color(0xFFECE5D8)),
            Triple(Offset(w * 0.18f, h * 0.48f), Size(w * 0.14f, h * 0.10f), Color(0xFFE8E0D2)),
            Triple(Offset(w * 0.35f, h * 0.50f), Size(w * 0.12f, h * 0.11f), Color(0xFFE4DCCC)),
            Triple(Offset(w * 0.72f, h * 0.28f), Size(w * 0.11f, h * 0.10f), Color(0xFFEBE4D7)),
        )
        buildings.forEach { (pos, sz, fill) ->
            drawRoundRect(
                color = Color(0x22685A46),
                topLeft = Offset(pos.x + 3.dp.toPx(), pos.y + 4.dp.toPx()),
                size = sz,
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
            drawRoundRect(
                color = fill,
                topLeft = pos,
                size = sz,
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
            drawRoundRect(
                color = Color(0xFFD0C5B2),
                topLeft = pos,
                size = sz,
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                style = Stroke(width = 0.9.dp.toPx()),
            )
        }

        // Geodesic curved companionship arc (Shanghai -> Vienna)
        val pUser = Offset(w * 0.22f, h * 0.77f)
        val pComp = Offset(w * 0.70f, h * 0.32f)
        val ctrl = Offset(w * 0.36f, h * 0.26f)
        val arc = Path().apply {
            moveTo(pUser.x, pUser.y)
            quadraticTo(ctrl.x, ctrl.y, pComp.x, pComp.y)
        }
        drawPath(
            path = arc,
            color = accentPrimary.copy(alpha = 0.22f),
            style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round),
        )
        drawPath(
            path = arc,
            brush = Brush.linearGradient(listOf(accentPrimary, warmLamp), pUser, pComp),
            style = Stroke(
                width = 2.6.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)),
            ),
        )

        val midX = 0.25f * pUser.x + 0.5f * ctrl.x + 0.25f * pComp.x
        val midY = 0.25f * pUser.y + 0.5f * ctrl.y + 0.25f * pComp.y
        drawCircle(warmLamp.copy(alpha = 0.32f), radius = 10.dp.toPx(), center = Offset(midX, midY))
        drawCircle(Color.White, radius = 5.dp.toPx(), center = Offset(midX, midY))
        drawCircle(warmLamp, radius = 3.2.dp.toPx(), center = Offset(midX, midY))

        drawCircle(accentPrimary.copy(alpha = 0.24f), radius = 14.dp.toPx(), center = pUser)
        drawCircle(Color.White, radius = 7.dp.toPx(), center = pUser)
        drawCircle(accentPrimary, radius = 4.6.dp.toPx(), center = pUser)

        drawCircle(warmLamp.copy(alpha = 0.26f), radius = 15.dp.toPx(), center = pComp)
        drawCircle(Color.White, radius = 7.5.dp.toPx(), center = pComp)
        drawCircle(warmLamp, radius = 5.dp.toPx(), center = pComp)
    }
}

// =================================================================================================
// 5 & 6. GAMES ROOM & 13 DAILY FLIP CARDS — games-room-and-cards.webp
// =================================================================================================

@Preview(name = "DailyFlipCardsLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewDailyFlipCardsLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        val dailySpecs = StarlightGamesCatalog.dailyChatGames
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background))),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "和${DemoData.ROLE_NAME}玩一局",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "${DemoData.USER_NAME} · 13 款原生暖纸日常翻牌，0 加载直连互动",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }

                // Category Row with `日常互动 13` selected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    listOf("全部" to false, "棋类 16" to false, "派对 21" to false, "日常互动 13" to true).forEach { (label, active) ->
                        Surface(
                            shape = CircleShape,
                            color = if (active) colors.accentPrimary else colors.frostedCard,
                            border = BorderStroke(1.dp, if (active) colors.accentPrimary else colors.hairlineRim),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (active) colors.accentOnPrimary else colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }

                Text(
                    text = "日常轻互动翻牌（13 款 · 零加载原生）",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                )

                // Card 1: Flipped Warm-Paper Result Face
                GlassCard(
                    containerColor = colors.frostedCardStrong,
                    borderColor = colors.accentBorder,
                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 13.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("🎋", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "每日星运签 · 和${DemoData.ROLE_NAME}互动",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = colors.surfaceElevated,
                                border = BorderStroke(1.dp, colors.hairlineRim),
                            ) {
                                Text(
                                    text = "翻回",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                )
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = colors.warmLampSoft,
                                border = BorderStroke(0.75.dp, colors.warmLampBorder),
                            ) {
                                Text(
                                    text = "✨ 上上签 · 琴键微风",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.warmLamp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                text = "${DemoData.USER_NAME}，今天适合放慢半拍，听完一首温柔的钢琴夜曲，再把心事慢慢讲给${DemoData.ROLE_SHORT}听。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "幸运色：松影绿 · 默契值 98% · 宜约一局五子棋",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accentPrimary,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Button(
                                onClick = {},
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("再抽今日星运签", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                }

                // Cards 2, 3, 4: Genuine DailyChatFlipCard Front Faces
                listOf(dailySpecs[1], dailySpecs[3], dailySpecs[2]).forEach { spec ->
                    DailyChatFlipCard(
                        cardState = DailyChatCardState(spec = spec),
                        roleName = DemoData.ROLE_NAME,
                        onTriggerPlay = {},
                        onHaptic = {},
                    )
                }
            }

            FloatingNavIsland(
                selectedTab = MainTab.GAMES,
                onSelectTab = {},
                onHaptic = {},
                tabs = MainTab.FULL_MAP_TABS,
                enableBackdropBlur = false,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            )
        }
    }
}

@Preview(name = "GameRoomEndSheetLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewGameRoomEndSheetLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .padding(bottom = 14.dp),
        ) {
            // Exact GameRoomScreen Top Header Bar (edge-to-edge under status bar)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(start = 8.dp, end = 8.dp, top = 36.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = {}) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "退出对局",
                        tint = colors.textPrimary,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "五子棋",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "${DemoData.USER_NAME} vs ${DemoData.ROLE_NAME}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentPrimary,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "特效",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重开",
                        tint = colors.accentPrimary,
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .size(20.dp),
                    )
                    Text(
                        text = "结束",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.coralAlert,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            // Live Botanical Warm-Paper Game Room Canvas (Gomoku Winning Board)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Companion Live Chat Bubble Inside Room
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = colors.frostedCardStrong,
                    border = BorderStroke(1.dp, colors.accentBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PianoMotifAvatar(
                            modifier = Modifier.size(34.dp),
                            borderWidth = 1.5.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${DemoData.ROLE_NAME} · 执白",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                            )
                            Text(
                                text = "「${DemoData.USER_NAME}，这手斜线冲四太妙了，下一局我可不会再让步了。」",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                                maxLines = 2,
                            )
                        }
                    }
                }

                // Warm Sandalwood-Paper Gomoku Board
                Surface(
                    shape = BotanicalRadius.StageShape,
                    color = Color(0xFFF3E7CC),
                    border = BorderStroke(1.5.dp, Color(0xFFD5BE93)),
                    shadowElevation = 3.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(352.dp),
                ) {
                    GomokuLiveBoardCanvas(
                        accentPrimary = colors.accentPrimary,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp),
                    )
                }

                // Match Turn Summary Pill
                Surface(
                    shape = CircleShape,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                ) {
                    Text(
                        text = "第 27 手 · 五子连珠终局 · 用时 03:42",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                    )
                }
            }

            // Exact GameRoomScreen Animated Botanical Result Action Bar + 「🌿 存进时光」
            Surface(
                color = colors.frostedCardStrong,
                border = BorderStroke(1.25.dp, colors.accentBorder),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                shape = BotanicalRadius.GlassCardShape,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Text(
                                text = "✨ ${DemoData.USER_NAME}赢了本局！",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = colors.warmLampSoft,
                            border = BorderStroke(1.dp, colors.warmLampBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BookmarkAdd,
                                    contentDescription = null,
                                    tint = colors.warmLamp,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = "🌿 存进时光",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.warmLamp,
                                )
                            }
                        }
                    }

                    // Mini Save-to-Journal Preview Strip
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "一键生成「五子棋 · ${DemoData.USER_NAME}与${DemoData.ROLE_NAME}的对局回忆」写入时光手记",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {},
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentPrimary,
                                contentColor = colors.accentOnPrimary,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("再来一局")
                        }
                        OutlinedButton(
                            onClick = {},
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.hairlineRim),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("返回大厅", color = colors.textPrimary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GomokuLiveBoardCanvas(
    accentPrimary: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val gridN = 9
        val cell = minOf(size.width, size.height) / (gridN - 1)
        val ox = (size.width - cell * (gridN - 1)) / 2f
        val oy = (size.height - cell * (gridN - 1)) / 2f
        val lineColor = Color(0x9980653B)

        for (i in 0 until gridN) {
            val x = ox + i * cell
            val y = oy + i * cell
            drawLine(lineColor, Offset(ox, y), Offset(ox + cell * (gridN - 1), y), strokeWidth = 1.2.dp.toPx())
            drawLine(lineColor, Offset(x, oy), Offset(x, oy + cell * (gridN - 1)), strokeWidth = 1.2.dp.toPx())
        }
        listOf(2 to 2, 6 to 2, 4 to 4, 2 to 6, 6 to 6).forEach { (gx, gy) ->
            drawCircle(Color(0xFF7B6037), radius = 3.2.dp.toPx(), center = Offset(ox + gx * cell, oy + gy * cell))
        }

        val winLine = listOf(2 to 6, 3 to 5, 4 to 4, 5 to 3, 6 to 2)
        val extraBlack = listOf(3 to 4, 5 to 5, 4 to 2, 2 to 4)
        val whiteStones = listOf(3 to 3, 4 to 3, 5 to 4, 4 to 5, 6 to 3, 2 to 5, 5 to 2, 6 to 4, 3 to 6)

        val pStart = Offset(ox + 2 * cell, oy + 6 * cell)
        val pEnd = Offset(ox + 6 * cell, oy + 2 * cell)
        drawLine(
            color = accentPrimary.copy(alpha = 0.28f),
            start = pStart,
            end = pEnd,
            strokeWidth = cell * 0.72f,
            cap = StrokeCap.Round,
        )

        val r = cell * 0.41f
        (winLine + extraBlack).forEach { (gx, gy) ->
            val c = Offset(ox + gx * cell, oy + gy * cell)
            drawCircle(Color(0x28000000), radius = r, center = Offset(c.x + 2.dp.toPx(), c.y + 2.5.dp.toPx()))
            drawCircle(Color(0xFF1F2722), radius = r, center = c)
            drawCircle(Color(0x55FFFFFF), radius = r * 0.28f, center = Offset(c.x - r * 0.28f, c.y - r * 0.28f))
            if ((gx to gy) in winLine) {
                drawCircle(accentPrimary, radius = r + 1.5.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
            }
        }
        whiteStones.forEach { (gx, gy) ->
            val c = Offset(ox + gx * cell, oy + gy * cell)
            drawCircle(Color(0x22000000), radius = r, center = Offset(c.x + 1.5.dp.toPx(), c.y + 2.dp.toPx()))
            drawCircle(Color(0xFFFDFBF5), radius = r, center = c)
            drawCircle(Color(0x447B6B4D), radius = r, center = c, style = Stroke(width = 1.dp.toPx()))
        }
    }
}

// =================================================================================================
// 7. ANDROID 4x2 POLAROID POSTCARD HOME WIDGET — home-postcard-widget.webp
// =================================================================================================

@Preview(name = "HomeScreenWithPostcardWidget", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewHomeScreenWithPostcardWidget() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFFE2E9E3),
                            Color(0xFFECEAE3),
                            Color(0xFFE7DFD3),
                        ),
                    ),
                ),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0x55FFFFFF), Color.Transparent),
                        center = Offset(size.width * 0.25f, size.height * 0.18f),
                        radius = size.width * 0.7f,
                    ),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0x44BFD8C8), Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.65f),
                        radius = size.width * 0.75f,
                    ),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 48.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "15:20",
                            fontSize = 62.sp,
                            fontWeight = FontWeight.Light,
                            color = Color(0xFF1F2D25),
                            letterSpacing = (-2).sp,
                        )
                        Text(
                            text = "12月24日 星期四 · 晴朗 12°C",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = Color(0xFF45594E),
                        )
                    }

                    PolaroidPostcardWidgetShowcaseCard(isDark = false)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        HomeAppTile(Icons.Rounded.Spa, "陪伴空间", Color(0xFF2D6A4F), Color.White)
                        HomeAppTile(Icons.Rounded.AutoStories, "时光手记", Color(0xFFFDFBF6), Color(0xFF2D6A4F))
                        HomeAppTile(Icons.Rounded.SportsEsports, "小游戏", Color(0xFFFCF3E6), Color(0xFFB67B3E))
                        HomeAppTile(Icons.Rounded.Explore, "陪伴地图", Color(0xFFEAF3EC), Color(0xFF2D6A4F))
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xB8FFFFFF),
                        border = BorderStroke(1.dp, Color(0x66FFFFFF)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, tint = Color(0xFF4D6055), modifier = Modifier.size(18.dp))
                                Text("搜索应用与桌面小组件", style = MaterialTheme.typography.bodySmall, color = Color(0xFF5D6F65))
                            }
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = Color(0xFF4D6055), modifier = Modifier.size(18.dp))
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        HomeDockCircle(Icons.Rounded.MusicNote, Color(0xD9FFFFFF), Color(0xFF2D6A4F))
                        HomeDockCircle(Icons.Rounded.CameraAlt, Color(0xD9FFFFFF), Color(0xFF8C5A2E))
                        HomeDockCircle(Icons.Rounded.Spa, Color(0xFF2D6A4F), Color.White)
                        HomeDockCircle(Icons.Rounded.Favorite, Color(0xD9FFFFFF), Color(0xFFB44235))
                    }
                }
            }
        }
    }
}

@Preview(name = "PostcardWidgetStandaloneLight", widthDp = 360, heightDp = 172, showBackground = false)
@Composable
fun PreviewPostcardWidgetStandaloneLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        PolaroidPostcardWidgetShowcaseCard(isDark = false)
    }
}

@Preview(name = "PostcardWidgetStandaloneDark", widthDp = 360, heightDp = 172, showBackground = false)
@Composable
fun PreviewPostcardWidgetStandaloneDark() {
    CompanionSpaceTheme(themeMode = ThemeMode.DARK) {
        PolaroidPostcardWidgetShowcaseCard(isDark = true)
    }
}

@Composable
private fun PolaroidPostcardWidgetShowcaseCard(isDark: Boolean) {
    val spec = BotanicalGlanceThemeResolver.resolveSpec(
        preset = AccentPalettePreset.BOTANICAL_JADE,
        themeMode = if (isDark) ThemeMode.DARK else ThemeMode.LIGHT,
    )
    val bgColor = if (isDark) spec.background.night else spec.background.day
    val cardColor = if (isDark) spec.card.night else spec.card.day
    val pillBg = if (isDark) spec.pill.night else spec.pill.day
    val accentBg = if (isDark) spec.accentBg.night else spec.accentBg.day
    val accentOnBg = if (isDark) spec.accentOnBg.night else spec.accentOnBg.day
    val primaryInk = if (isDark) spec.primaryInk.night else spec.primaryInk.day
    val secondaryInk = if (isDark) spec.secondaryInk.night else spec.secondaryInk.day
    val accentInk = if (isDark) spec.accentInk.night else spec.accentInk.day

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(172.dp),
        shape = BotanicalRadius.StageShape,
        color = bgColor,
        border = BorderStroke(1.dp, if (isDark) Color(0xFF2A493E) else Color(0xFFD5E3DA)),
        shadowElevation = if (isDark) 8.dp else 5.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(BotanicalRadius.SubCardShape)
                    .background(cardColor)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PianoMotifAvatar(
                        modifier = Modifier.size(36.dp),
                        borderWidth = 1.5.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isDark) "📮 萨尔茨堡 · 细雪微凉 · 2°C" else "📮 维也纳 · 晴朗微风 · 14°C",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentInk,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = "${DemoData.ROLE_NAME}的时光明信片",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = primaryInk,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(BotanicalRadius.SubCardShape)
                            .background(pillBg)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "↻",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentInk,
                        )
                    }
                }

                Text(
                    text = if (isDark) {
                        "「给${DemoData.USER_NAME}：音乐厅外飘起了细雪，练完最后一曲就把晚安寄到你桌面。」"
                    } else {
                        "「给${DemoData.USER_NAME}：彩排结束在中央咖啡馆靠窗坐了会儿，把傍晚的光寄给你。」"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = primaryInk,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "刚刚同步 · 寄给${DemoData.USER_NAME}的桌面拍立得",
                    fontSize = 12.sp,
                    color = secondaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(BotanicalRadius.SubCardShape)
                        .background(accentBg)
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "寄此刻",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentOnBg,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeAppTile(icon: ImageVector, label: String, bg: Color, tint: Color) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = bg,
            shadowElevation = 3.dp,
            modifier = Modifier.size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
            }
        }
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF283A30),
        )
    }
}

@Composable
private fun HomeDockCircle(icon: ImageVector, bg: Color, tint: Color) {
    Surface(
        shape = CircleShape,
        color = bg,
        shadowElevation = 2.dp,
        modifier = Modifier.size(50.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

// =================================================================================================
// 8 & 9. 30-SECOND PAIRING SETUP & ALL-GREEN DIAGNOSTICS — connect-and-diagnostics.webp
// =================================================================================================

@Preview(name = "PairingSetupLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewPairingSetupLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background)))
                .padding(top = 34.dp, bottom = 18.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = {}) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("连接我的陪伴小屋", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                    Text("扫码连接，或手动填写小屋地址", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Rounded.HelpOutline, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(16.dp))
                    Text("排查步骤", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = colors.accentPrimary)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CompanionSegmentedBar(
                    items = listOf(
                        SegmentedTabItem(PairingTab.QR_SCAN, PairingTab.QR_SCAN.label, Icons.Rounded.QrCodeScanner),
                        SegmentedTabItem(PairingTab.MANUAL, PairingTab.MANUAL.label, Icons.Rounded.Link),
                    ),
                    selectedValue = PairingTab.QR_SCAN,
                    onSelect = {},
                )

                GlassCard(
                    containerColor = colors.frostedCardStrong,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(colors.accentSoft)
                                .border(1.dp, colors.accentBorder, MaterialTheme.shapes.medium),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(24.dp))
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("扫码一键连接", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Text("扫描电脑上的二维码，也可以选择配对截图。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                    }
                    Spacer(Modifier.height(13.dp))
                    Button(
                        onClick = {},
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accentPrimary,
                            contentColor = colors.accentOnPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("扫一扫", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                    }
                    Spacer(Modifier.height(9.dp))
                    OutlinedButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accentPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("从相册选二维码", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium))
                    }
                }

                // Same-Wi-Fi Auto Discovery Card with synthetic 192.168.1.10:6322
                GlassCard(contentPadding = PaddingValues(15.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Icon(Icons.Rounded.Wifi, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(19.dp))
                            Text("同一 Wi-Fi 自动发现", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        }
                        Text("↻ 刷新", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = colors.accentPrimary)
                    }
                    Spacer(Modifier.height(9.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small)
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "陪伴小屋 · ${DemoData.ROLE_NAME}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                            Text(
                                text = DemoData.LAN_URL,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        OutlinedButton(
                            onClick = {},
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("填入", color = colors.accentPrimary)
                        }
                    }
                }

                GlassCard(contentPadding = PaddingValues(15.dp)) {
                    Text("在哪里找配对二维码？", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.height(10.dp))
                    PairingThreeStepGuideContent()
                }
            }
        }
    }
}

@Preview(name = "DiagnosticsAllGreenLight", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewDiagnosticsAllGreenLight() {
    CompanionSpaceTheme(themeMode = ThemeMode.LIGHT) {
        val colors = BotanicalTheme.colors
        val demoStatus = GatewayStatusData(
            apiVersion = "2.0",
            paired = true,
            together = TogetherStatus(available = true, enabled = true, running = true, ready = true),
            games = GamesStatus(
                available = true,
                enabled = true,
                running = true,
                ready = true,
                providers = listOf("game_companion"),
                games = List(94) { idx -> GameDescriptor(id = "g_$idx", enabled = true) },
            ),
            map = MapServiceStatus(available = true, installed = true, running = true),
            capabilities = GatewayCapabilities(
                presence = true,
                room = true,
                games = true,
                map = true,
                eventsWs = true,
            ),
        )
        val radarItems = buildServerCapabilityRadar(
            gatewayStatus = demoStatus,
            serverCapabilities = ServerCapabilities(
                mapAvailable = true,
                gamesAvailable = true,
                presenceSupported = true,
                statusProbed = true,
            ),
            isPaired = true,
        )
        val checkItems = listOf(
            DiagnosticCheckItem(
                id = "gateway_reach",
                title = "小屋网络可达",
                status = DiagnosticStatus.PASS,
                detail = "已直连 ${DemoData.LAN_URL}，局域网延迟极低",
                latencyMs = 12L,
            ),
            DiagnosticCheckItem(
                id = "token_vault",
                title = "硬件密库与会话令牌",
                status = DiagnosticStatus.PASS,
                detail = "AndroidKeyStore 加密保护正常，滑动令牌健康有效",
            ),
            DiagnosticCheckItem(
                id = "events_ws",
                title = "实时事件通道 (/events/ws)",
                status = DiagnosticStatus.PASS,
                detail = "双向推送已连通，角色状态与动态实时同步",
                latencyMs = 18L,
            ),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x181B2821)),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 42.dp),
                shape = BotanicalRadius.TopSheetShape,
                color = colors.frostedCardStrong,
                border = BorderStroke(1.dp, colors.hairlineRim),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(colors.hairlineRim),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("连接诊断", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
                            Text(
                                text = "检测网络安全、电脑端连接、位置同步与实时推送",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary, modifier = Modifier.size(22.dp))
                    }

                    DemoRadarCard(items = radarItems)

                    checkItems.forEach { item ->
                        DemoDiagnosticRow(item = item)
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = {},
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("重新检测")
                        }
                        Button(
                            onClick = {},
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentPrimary,
                                contentColor = colors.accentOnPrimary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("复制报告")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoRadarCard(items: List<ServerCapabilityRadarItem>) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.accentBorder, MaterialTheme.shapes.medium)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "服务端能力雷达",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Surface(
                shape = CircleShape,
                color = colors.accentSoft,
                border = BorderStroke(1.dp, colors.accentBorder),
            ) {
                Text(
                    text = "${items.size} / ${items.size} 已就绪",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.5.dp),
                )
            }
        }
        items.forEach { radar ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.frostedCard)
                    .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.success),
                    )
                    Text(
                        text = radar.label,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "已就绪",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.success,
                    )
                }
                Text(
                    text = radar.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DemoDiagnosticRow(item: DiagnosticCheckItem) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = "正常", tint = colors.success, modifier = Modifier.size(16.dp))
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item.latencyMs?.let { ms ->
                    Text("${ms}ms", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
                Surface(
                    shape = CircleShape,
                    color = colors.accentSoft,
                    border = BorderStroke(1.dp, colors.success.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = "正常",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.success,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Text(
            text = item.detail,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
