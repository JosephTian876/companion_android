package com.companion.space.feature.games

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.companion.space.ui.theme.BotanicalTheme
import androidx.compose.material3.MaterialTheme

/**
 * Bespoke flagship vector/Canvas atelier emblem badges (`52.dp`, `16.dp` radius) for all 19 games,
 * replacing raw OS emojis with cohesive warm pastel botanical artwork that adapts smoothly to
 * both Light Warm Paper and Deep Emerald Dark themes.
 */
object GameEmblemCatalog {
    val BESPOKE_EMBLEM_KINDS: Set<String> = setOf(
        "gomoku",
        "xiangqi",
        "tictactoe",
        "othello",
        "connect4",
        "liars_dice",
        "battleship",
        "mastermind",
        "twenty_questions",
        "fate_roulette",
        "ludo",
        "liars_bar",
        "old_maid",
        "custom_board",
        "truth_or_dare",
        "turtle_soup",
        "pig_dice",
        "draw_guess",
        "blackjack",
    )
}

@Composable
fun GameEmblemBadge(
    gameKind: String,
    modifier: Modifier = Modifier,
    category: GameCategory = GameCategory.BOARD,
    emoji: String = "",
) {
    val isDark = BotanicalTheme.colors.isDark
    val kind = gameKind.substringAfter(':').ifBlank { gameKind }.lowercase()

    val (bgStart, bgEnd, borderColor) = when (kind) {
        "gomoku" -> if (isDark) {
            Triple(Color(0xFF332B1E), Color(0xFF262016), Color(0xFF56472E))
        } else {
            Triple(Color(0xFFF6EBD4), Color(0xFFEBDCB9), Color(0xFFDDC79D))
        }

        "xiangqi" -> if (isDark) {
            Triple(Color(0xFF36211F), Color(0xFF291817), Color(0xFF623834))
        } else {
            Triple(Color(0xFFFCEEE8), Color(0xFFF6DFD5), Color(0xFFE7BFB1))
        }

        "tictactoe" -> if (isDark) {
            Triple(Color(0xFF1A3127), Color(0xFF13251D), Color(0xFF2E5746))
        } else {
            Triple(Color(0xFFEBF4EE), Color(0xFFDCECE2), Color(0xFFC2DEC9))
        }

        "othello" -> if (isDark) {
            Triple(Color(0xFF1B3229), Color(0xFF13241D), Color(0xFF305C4A))
        } else {
            Triple(Color(0xFFE9F4EE), Color(0xFFD8EBE0), Color(0xFFBAD8C6))
        }

        "connect4" -> if (isDark) {
            Triple(Color(0xFF232C3D), Color(0xFF18202F), Color(0xFF3E4F6E))
        } else {
            Triple(Color(0xFFEDF2FA), Color(0xFFDFE8F7), Color(0xFFC2D3EC))
        }

        "custom_board" -> if (isDark) {
            Triple(Color(0xFF2F2A22), Color(0xFF231F18), Color(0xFF524938))
        } else {
            Triple(Color(0xFFF5F0E6), Color(0xFFEBE3D3), Color(0xFFD8CBB2))
        }

        "battleship" -> if (isDark) {
            Triple(Color(0xFF162C36), Color(0xFF0F2028), Color(0xFF2B5364))
        } else {
            Triple(Color(0xFFEAF5F8), Color(0xFFD8ECF2), Color(0xFFB7D9E4))
        }

        "ludo" -> if (isDark) {
            Triple(Color(0xFF282D22), Color(0xFF1E2219), Color(0xFF47523C))
        } else {
            Triple(Color(0xFFF2F6E9), Color(0xFFE6EED7), Color(0xFFCEDBB6))
        }

        "liars_dice" -> if (isDark) {
            Triple(Color(0xFF36281F), Color(0xFF291D16), Color(0xFF614736))
        } else {
            Triple(Color(0xFFFCF1E6), Color(0xFFF6E3CF), Color(0xFFE5C6A7))
        }

        "mastermind" -> if (isDark) {
            Triple(Color(0xFF2B2438), Color(0xFF1F1A2B), Color(0xFF4C3F63))
        } else {
            Triple(Color(0xFFF3EFFA), Color(0xFFE7E0F5), Color(0xFFD0C3E8))
        }

        "twenty_questions" -> if (isDark) {
            Triple(Color(0xFF1C2E34), Color(0xFF142228), Color(0xFF32535E))
        } else {
            Triple(Color(0xFFECF5F6), Color(0xFFDCEDF0), Color(0xFFBEDBE0))
        }

        "fate_roulette" -> if (isDark) {
            Triple(Color(0xFF36262F), Color(0xFF281B22), Color(0xFF614254))
        } else {
            Triple(Color(0xFFFCF0F4), Color(0xFFF6E0E8), Color(0xFFE5C1CE))
        }

        "liars_bar" -> if (isDark) {
            Triple(Color(0xFF352320), Color(0xFF271917), Color(0xFF603D37))
        } else {
            Triple(Color(0xFFFBF0EA), Color(0xFFF5E1D6), Color(0xFFE3C2B0))
        }

        "old_maid" -> if (isDark) {
            Triple(Color(0xFF332732), Color(0xFF261C25), Color(0xFF5B4459))
        } else {
            Triple(Color(0xFFFAF0F8), Color(0xFFF2E2EF), Color(0xFFDFC3D9))
        }

        "truth_or_dare" -> if (isDark) {
            Triple(Color(0xFF382328), Color(0xFF2A191D), Color(0xFF663C46))
        } else {
            Triple(Color(0xFFFDF0F2), Color(0xFFF8DFE4), Color(0xFFE8BFC7))
        }

        "draw_guess" -> if (isDark) {
            Triple(Color(0xFF30232E), Color(0xFF241A23), Color(0xFF553B52))
        } else {
            Triple(Color(0xFFFAF0F5), Color(0xFFF3E2EB), Color(0xFFE3C6D6))
        }

        "turtle_soup" -> if (isDark) {
            Triple(Color(0xFF20283A), Color(0xFF171E2D), Color(0xFF384664))
        } else {
            Triple(Color(0xFFEEF2FA), Color(0xFFE1E8F5), Color(0xFFC8D4EC))
        }

        "blackjack" -> if (isDark) {
            Triple(Color(0xFF1B2E26), Color(0xFF14221C), Color(0xFF305344))
        } else {
            Triple(Color(0xFFEDF5F0), Color(0xFFDCECE3), Color(0xFFBED8C9))
        }

        "pig_dice" -> if (isDark) {
            Triple(Color(0xFF34271D), Color(0xFF271D15), Color(0xFF5C4432))
        } else {
            Triple(Color(0xFFFCF3E8), Color(0xFFF7E5D1), Color(0xFFE8CBAE))
        }

        else -> proceduralEmblemPalette(category = category, isDark = isDark)
    }

    val shape = MaterialTheme.shapes.medium
    Box(
        modifier = modifier
            .size(52.dp)
            .clip(shape)
            .background(Brush.linearGradient(colors = listOf(bgStart, bgEnd)))
            .border(1.dp, borderColor, shape),
        contentAlignment = Alignment.Center,
    ) {
        when (kind) {
            "gomoku" -> GomokuEmblemCanvas(isDark = isDark)
            "xiangqi" -> XiangqiEmblemBadge(isDark = isDark)
            "tictactoe" -> TicTacToeEmblemCanvas(isDark = isDark)
            "othello" -> OthelloEmblemCanvas(isDark = isDark)
            "connect4" -> Connect4EmblemCanvas(isDark = isDark)
            "custom_board" -> CustomBoardEmblemCanvas(isDark = isDark)
            "battleship" -> BattleshipEmblemCanvas(isDark = isDark)
            "ludo" -> LudoEmblemCanvas(isDark = isDark)
            "liars_dice" -> LiarsDiceEmblemCanvas(isDark = isDark)
            "mastermind" -> MastermindEmblemCanvas(isDark = isDark)
            "twenty_questions" -> TwentyQuestionsEmblemBadge(isDark = isDark)
            "fate_roulette" -> FateRouletteEmblemCanvas(isDark = isDark)
            "liars_bar" -> LiarsBarEmblemCanvas(isDark = isDark)
            "old_maid" -> OldMaidEmblemBadge(isDark = isDark)
            "truth_or_dare" -> TruthOrDareEmblemCanvas(isDark = isDark)
            "draw_guess" -> DrawGuessEmblemCanvas(isDark = isDark)
            "turtle_soup" -> TurtleSoupEmblemCanvas(isDark = isDark)
            "blackjack" -> BlackjackEmblemBadge(isDark = isDark)
            "pig_dice" -> DiceEmblemCanvas(isDark = isDark)
            else -> ProceduralBotanicalGameEmblem(
                kind = kind,
                category = category,
                emoji = emoji,
                isDark = isDark,
            )
        }
    }
}

private fun proceduralEmblemPalette(
    category: GameCategory,
    isDark: Boolean,
): Triple<Color, Color, Color> = when (category) {
    GameCategory.BOARD -> if (isDark) {
        Triple(Color(0xFF332B1E), Color(0xFF262016), Color(0xFF56472E))
    } else {
        Triple(Color(0xFFF6EED9), Color(0xFFECE0C1), Color(0xFFDBC69E))
    }
    GameCategory.STRATEGY -> if (isDark) {
        Triple(Color(0xFF1A3127), Color(0xFF13241D), Color(0xFF2F5947))
    } else {
        Triple(Color(0xFFEAF4EE), Color(0xFFDAEBE0), Color(0xFFBDD8C7))
    }
    GameCategory.CARD_PARTY -> if (isDark) {
        Triple(Color(0xFF36242A), Color(0xFF281A1F), Color(0xFF613E4A))
    } else {
        Triple(Color(0xFFFDF0F3), Color(0xFFF6E0E6), Color(0xFFE6C0CA))
    }
    GameCategory.ARCADE -> if (isDark) {
        Triple(Color(0xFF162C36), Color(0xFF0F2028), Color(0xFF2B5364))
    } else {
        Triple(Color(0xFFEAF5F8), Color(0xFFD7ECF2), Color(0xFFB5D8E3))
    }
    GameCategory.DEDUCTION_COOP -> if (isDark) {
        Triple(Color(0xFF252338), Color(0xFF1A1829), Color(0xFF474166))
    } else {
        Triple(Color(0xFFF2EFFA), Color(0xFFE6E0F5), Color(0xFFCDC2E8))
    }
    GameCategory.DAILY_CHAT -> if (isDark) {
        Triple(Color(0xFF36291D), Color(0xFF281E15), Color(0xFF604933))
    } else {
        Triple(Color(0xFFFCF3E6), Color(0xFFF6E5CE), Color(0xFFE5C9A8))
    }
    GameCategory.ALL -> if (isDark) {
        Triple(Color(0xFF1C3028), Color(0xFF14241E), Color(0xFF2E4E41))
    } else {
        Triple(Color(0xFFEAF2EC), Color(0xFFDFECE3), Color(0xFFC5DACB))
    }
}

/**
 * Procedural Botanical Warm Paper vector motif + crisp centered emoji glyph for all non-bespoke
 * games across the 107-game catalog (zero raw ASCII icon strings, deterministic per game ID).
 */
@Composable
private fun ProceduralBotanicalGameEmblem(
    kind: String,
    category: GameCategory,
    emoji: String,
    isDark: Boolean,
) {
    val motifSeed = (kind.hashCode() and 0x7FFFFFFF) % 4
    val motifColor = when (category) {
        GameCategory.BOARD -> if (isDark) Color(0x33D8BC84) else Color(0x338C6E3B)
        GameCategory.STRATEGY -> if (isDark) Color(0x337FD1A5) else Color(0x332D6A4F)
        GameCategory.CARD_PARTY -> if (isDark) Color(0x33E89AAE) else Color(0x33A8455C)
        GameCategory.ARCADE -> if (isDark) Color(0x3376CBE0) else Color(0x33246A80)
        GameCategory.DEDUCTION_COOP -> if (isDark) Color(0x33B0A0EA) else Color(0x335A4896)
        GameCategory.DAILY_CHAT -> if (isDark) Color(0x33E6B980) else Color(0x339C652A)
        GameCategory.ALL -> if (isDark) Color(0x337FD1A5) else Color(0x332D6A4F)
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round)
            val cx = size.width / 2f
            val cy = size.height / 2f
            when (motifSeed) {
                0 -> {
                    // Constellation orbital rings
                    drawCircle(motifColor, radius = size.minDimension * 0.39f, center = Offset(cx, cy), style = stroke)
                    drawCircle(motifColor, radius = 2.dp.toPx(), center = Offset(cx + size.width * 0.30f, cy - size.height * 0.25f))
                }
                1 -> {
                    // Harmonic botanical diamond frame
                    val r = size.minDimension * 0.37f
                    val diamond = Path().apply {
                        moveTo(cx, cy - r)
                        lineTo(cx + r, cy)
                        lineTo(cx, cy + r)
                        lineTo(cx - r, cy)
                        close()
                    }
                    drawPath(diamond, motifColor, style = stroke)
                }
                2 -> {
                    // Corner harmonic grid dots
                    val off = size.minDimension * 0.32f
                    listOf(
                        Offset(cx - off, cy - off),
                        Offset(cx + off, cy - off),
                        Offset(cx - off, cy + off),
                        Offset(cx + off, cy + off),
                    ).forEach { pt ->
                        drawCircle(motifColor, radius = 2.2.dp.toPx(), center = pt)
                    }
                }
                else -> {
                    // Soft double diagonal botanical arc
                    drawRoundRect(
                        color = motifColor,
                        topLeft = Offset(size.width * 0.14f, size.height * 0.14f),
                        size = Size(size.width * 0.72f, size.height * 0.72f),
                        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                        style = stroke,
                    )
                }
            }
        }
        val safeGlyph = if (GameCatalogMetadataResolver.isPureEmojiGlyph(emoji)) {
            emoji
        } else {
            StarlightGamesCatalog.webUiById[kind]?.emoji
                ?: StarlightGamesCatalog.dailyChatById[kind]?.emoji
                ?: "✦"
        }
        Text(
            text = safeGlyph,
            fontSize = 22.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun GomokuEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val pad = size.width * 0.2f
        val span = size.width - pad * 2f
        val step = span / 3f
        val gridColor = if (isDark) Color(0x88C8AE78) else Color(0x998C6E3B)

        for (i in 0..3) {
            val pos = pad + i * step
            drawLine(gridColor, Offset(pad, pos), Offset(pad + span, pos), strokeWidth = 1.2.dp.toPx())
            drawLine(gridColor, Offset(pos, pad), Offset(pos, pad + span), strokeWidth = 1.2.dp.toPx())
        }

        val stoneR = step * 0.44f
        val b1 = Offset(pad + step, pad + step)
        val b2 = Offset(pad + step * 2f, pad + step * 2f)
        val w1 = Offset(pad + step * 2f, pad + step)
        val w2 = Offset(pad + step, pad + step * 2f)

        listOf(b1, b2).forEach { c ->
            drawCircle(Color(0xFF1F2622), radius = stoneR, center = c)
            drawCircle(Color(0x55FFFFFF), radius = stoneR * 0.28f, center = Offset(c.x - stoneR * 0.28f, c.y - stoneR * 0.28f))
        }
        listOf(w1, w2).forEach { c ->
            drawCircle(Color(0xFFFDFBF4), radius = stoneR, center = c)
            drawCircle(
                Color(0x55756648),
                radius = stoneR,
                center = c,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun XiangqiEmblemBadge(isDark: Boolean) {
    val sealRed = if (isDark) Color(0xFFE77B6F) else Color(0xFFB43326)
    val pieceBg = if (isDark) Color(0xFF2E1E1B) else Color(0xFFFFFAF0)
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension * 0.36f
            drawCircle(pieceBg, radius = r, center = center)
            drawCircle(sealRed, radius = r, center = center, style = Stroke(width = 1.8.dp.toPx()))
            drawCircle(sealRed.copy(alpha = 0.45f), radius = r * 0.8f, center = center, style = Stroke(width = 0.9.dp.toPx()))
        }
        Text(
            text = "帥",
            color = sealRed,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TicTacToeEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val grid = if (isDark) Color(0x6674C69D) else Color(0x66497A62)
        val crossColor = if (isDark) Color(0xFF7FD1A5) else Color(0xFF2D6A4F)
        val ringColor = if (isDark) Color(0xFFEB8B80) else Color(0xFFC25E44)
        val strokeW = 2.6.dp.toPx()

        // Crisp center cross divider
        drawLine(grid, Offset(size.width * 0.5f, size.height * 0.18f), Offset(size.width * 0.5f, size.height * 0.82f), 1.1.dp.toPx())
        drawLine(grid, Offset(size.width * 0.18f, size.height * 0.5f), Offset(size.width * 0.82f, size.height * 0.5f), 1.1.dp.toPx())

        // Top-left X
        val xLeft = size.width * 0.22f
        val xRight = size.width * 0.42f
        val yTop = size.height * 0.22f
        val yBot = size.height * 0.42f
        drawLine(crossColor, Offset(xLeft, yTop), Offset(xRight, yBot), strokeW, cap = StrokeCap.Round)
        drawLine(crossColor, Offset(xRight, yTop), Offset(xLeft, yBot), strokeW, cap = StrokeCap.Round)

        // Bottom-right O
        drawCircle(
            color = ringColor,
            radius = size.width * 0.115f,
            center = Offset(size.width * 0.68f, size.height * 0.68f),
            style = Stroke(width = strokeW),
        )
    }
}

@Composable
private fun DrawGuessEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val paletteFill = if (isDark) Color(0xFF42313F) else Color(0xFFFFFFFF)
        val paletteRim = if (isDark) Color(0xFF8C6B86) else Color(0xFFD8B7C9)
        val brushHandle = if (isDark) Color(0xFFE5BD79) else Color(0xFF9C6639)
        val brushTip = if (isDark) Color(0xFF7FD1A5) else Color(0xFF2D6A4F)

        // Rounded artist palette body
        drawOval(
            color = paletteFill,
            topLeft = Offset(size.width * 0.15f, size.height * 0.22f),
            size = Size(size.width * 0.62f, size.height * 0.56f),
        )
        drawOval(
            color = paletteRim,
            topLeft = Offset(size.width * 0.15f, size.height * 0.22f),
            size = Size(size.width * 0.62f, size.height * 0.56f),
            style = Stroke(width = 1.4.dp.toPx()),
        )

        // 3 botanical pigment wells
        drawCircle(Color(0xFF2D6A4F), radius = 3.2.dp.toPx(), center = Offset(size.width * 0.34f, size.height * 0.41f))
        drawCircle(Color(0xFFD16047), radius = 3.2.dp.toPx(), center = Offset(size.width * 0.52f, size.height * 0.37f))
        drawCircle(Color(0xFFD99A36), radius = 3.2.dp.toPx(), center = Offset(size.width * 0.36f, size.height * 0.59f))

        // Angled brush stroke across corner
        drawLine(
            color = brushHandle,
            start = Offset(size.width * 0.56f, size.height * 0.62f),
            end = Offset(size.width * 0.84f, size.height * 0.24f),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawCircle(brushTip, radius = 3.5.dp.toPx(), center = Offset(size.width * 0.53f, size.height * 0.66f))
    }
}

@Composable
private fun TurtleSoupEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val bowlColor = if (isDark) Color(0xFF9AB2E2) else Color(0xFF3E5682)
        val moonGold = if (isDark) Color(0xFFE5BD79) else Color(0xFFC58A2B)
        val steamColor = if (isDark) Color(0xFF7FD1A5) else Color(0xFF2D6A4F)

        // Warm soup bowl silhouette
        val bowlPath = Path().apply {
            moveTo(size.width * 0.2f, size.height * 0.54f)
            lineTo(size.width * 0.8f, size.height * 0.54f)
            cubicTo(
                size.width * 0.78f,
                size.height * 0.78f,
                size.width * 0.22f,
                size.height * 0.78f,
                size.width * 0.2f,
                size.height * 0.54f,
            )
            close()
        }
        drawPath(bowlPath, color = bowlColor)

        // Subtle base rim
        drawLine(
            color = bowlColor,
            start = Offset(size.width * 0.36f, size.height * 0.78f),
            end = Offset(size.width * 0.64f, size.height * 0.78f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )

        // Rising mystery vapor curls
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        val s1 = Path().apply {
            moveTo(size.width * 0.4f, size.height * 0.46f)
            quadraticTo(size.width * 0.33f, size.height * 0.36f, size.width * 0.42f, size.height * 0.27f)
        }
        val s2 = Path().apply {
            moveTo(size.width * 0.56f, size.height * 0.46f)
            quadraticTo(size.width * 0.63f, size.height * 0.36f, size.width * 0.54f, size.height * 0.25f)
        }
        drawPath(s1, color = steamColor, style = stroke)
        drawPath(s2, color = steamColor, style = stroke)

        // Small mystery star sparkle
        drawCircle(moonGold, radius = 2.4.dp.toPx(), center = Offset(size.width * 0.73f, size.height * 0.3f))
    }
}

@Composable
private fun BlackjackEmblemBadge(isDark: Boolean) {
    val cardBack = if (isDark) Color(0xFF284B3C) else Color(0xFFD3E6DA)
    val cardFront = if (isDark) Color(0xFFF5F8F4) else Color(0xFFFFFFFF)
    val cardRim = if (isDark) Color(0xFF74C69D) else Color(0xFF9EBCA9)
    val suitRed = Color(0xFFC0392B)
    val inkDark = Color(0xFF1B2821)

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cardW = size.width * 0.42f
            val cardH = size.height * 0.56f
            val rad = CornerRadius(5.dp.toPx(), 5.dp.toPx())

            rotate(degrees = -11f, pivot = center) {
                drawRoundRect(
                    color = cardBack,
                    topLeft = Offset(size.width * 0.2f, size.height * 0.22f),
                    size = Size(cardW, cardH),
                    cornerRadius = rad,
                )
            }
            rotate(degrees = 7f, pivot = center) {
                drawRoundRect(
                    color = cardFront,
                    topLeft = Offset(size.width * 0.36f, size.height * 0.2f),
                    size = Size(cardW, cardH),
                    cornerRadius = rad,
                )
                drawRoundRect(
                    color = cardRim,
                    topLeft = Offset(size.width * 0.36f, size.height * 0.2f),
                    size = Size(cardW, cardH),
                    cornerRadius = rad,
                    style = Stroke(width = 1.1.dp.toPx()),
                )
            }
            // Small red diamond accent
            val cx = size.width * 0.65f
            val cy = size.height * 0.62f
            val d = 3.2.dp.toPx()
            val diamond = Path().apply {
                moveTo(cx, cy - d)
                lineTo(cx + d, cy)
                lineTo(cx, cy + d)
                lineTo(cx - d, cy)
                close()
            }
            drawPath(diamond, color = suitRed)
        }
        Text(
            text = "21",
            color = inkDark,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun DiceEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val dieFill = if (isDark) Color(0xFFF6F1E6) else Color(0xFFFFFFFF)
        val dieRim = if (isDark) Color(0xFFBFA582) else Color(0xFFD5BE9E)
        val centerPip = Color(0xFFC44536)
        val cornerPip = Color(0xFF233029)

        val dieSize = size.width * 0.58f
        val left = (size.width - dieSize) / 2f
        val top = (size.height - dieSize) / 2f
        val rad = CornerRadius(7.dp.toPx(), 7.dp.toPx())

        drawRoundRect(dieFill, Offset(left, top), Size(dieSize, dieSize), rad)
        drawRoundRect(dieRim, Offset(left, top), Size(dieSize, dieSize), rad, style = Stroke(width = 1.4.dp.toPx()))

        val pipR = 2.4.dp.toPx()
        val inset = dieSize * 0.26f
        // 5-pip classic die face
        drawCircle(cornerPip, pipR, Offset(left + inset, top + inset))
        drawCircle(cornerPip, pipR, Offset(left + dieSize - inset, top + inset))
        drawCircle(cornerPip, pipR, Offset(left + inset, top + dieSize - inset))
        drawCircle(cornerPip, pipR, Offset(left + dieSize - inset, top + dieSize - inset))
        drawCircle(centerPip, pipR * 1.15f, Offset(left + dieSize / 2f, top + dieSize / 2f))
    }
}

@Composable
private fun OthelloEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val boardTint = if (isDark) Color(0xFF28523F) else Color(0xFF3D7A5E)
        val darkDisc = Color(0xFF1D2421)
        val pearlDisc = Color(0xFFFAF7EE)
        val rim = if (isDark) Color(0xFF7FD1A5) else Color(0xFF2D6A4F)

        drawRoundRect(
            color = boardTint.copy(alpha = 0.25f),
            topLeft = Offset(size.width * 0.16f, size.height * 0.16f),
            size = Size(size.width * 0.68f, size.height * 0.68f),
            cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx()),
        )
        val r = size.width * 0.165f
        drawCircle(darkDisc, r, Offset(size.width * 0.37f, size.height * 0.38f))
        drawCircle(pearlDisc, r, Offset(size.width * 0.63f, size.height * 0.62f))
        drawCircle(rim.copy(alpha = 0.45f), r, Offset(size.width * 0.63f, size.height * 0.62f), style = Stroke(1.1.dp.toPx()))
        drawCircle(pearlDisc, r * 0.66f, Offset(size.width * 0.64f, size.height * 0.35f))
        drawCircle(darkDisc, r * 0.66f, Offset(size.width * 0.36f, size.height * 0.65f))
    }
}

@Composable
private fun Connect4EmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val frame = if (isDark) Color(0xFF466596) else Color(0xFF38578A)
        val hole = if (isDark) Color(0xFF18202F) else Color(0xFFEDF2FA)
        val red = Color(0xFFD96452)
        val gold = Color(0xFFE7B84F)

        val padX = size.width * 0.17f
        val padY = size.height * 0.22f
        val w = size.width - padX * 2f
        val h = size.height - padY * 2f
        drawRoundRect(frame, Offset(padX, padY), Size(w, h), CornerRadius(6.dp.toPx(), 6.dp.toPx()))

        val cols = 4
        val rows = 3
        val cellW = w / cols
        val cellH = h / rows
        val r = (minOf(cellW, cellH) * 0.36f)
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val cx = padX + cellW * (col + 0.5f)
                val cy = padY + cellH * (row + 0.5f)
                val discColor = when {
                    row == 2 && col in 0..3 -> red
                    row == 1 && (col == 1 || col == 2) -> gold
                    else -> hole
                }
                drawCircle(discColor, r, Offset(cx, cy))
            }
        }
    }
}

@Composable
private fun CustomBoardEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val lightCell = if (isDark) Color(0xFF4B4232) else Color(0xFFFDF8ED)
        val darkCell = if (isDark) Color(0xFF352E22) else Color(0xFFD7C29E)
        val accent = if (isDark) Color(0xFF7FD1A5) else Color(0xFF2D6A4F)

        val pad = size.width * 0.2f
        val cell = (size.width - pad * 2f) / 3f
        for (r in 0..2) {
            for (c in 0..2) {
                drawRect(
                    color = if ((r + c) % 2 == 0) lightCell else darkCell,
                    topLeft = Offset(pad + c * cell, pad + r * cell),
                    size = Size(cell, cell),
                )
            }
        }
        drawCircle(accent, radius = cell * 0.44f, center = Offset(pad + cell * 1.5f, pad + cell * 1.5f))
        drawCircle(Color(0xFFFFF6DE), radius = cell * 0.18f, center = Offset(pad + cell * 1.5f, pad + cell * 1.5f))
    }
}

@Composable
private fun BattleshipEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val ring = if (isDark) Color(0x667CC8DF) else Color(0x662D6C84)
        val hull = if (isDark) Color(0xFF9AD9EC) else Color(0xFF24576B)
        val target = Color(0xFFD96452)

        drawCircle(ring, radius = size.minDimension * 0.36f, center = center, style = Stroke(1.2.dp.toPx()))
        drawCircle(ring, radius = size.minDimension * 0.22f, center = center, style = Stroke(1.dp.toPx()))
        drawLine(ring, Offset(size.width * 0.16f, center.y), Offset(size.width * 0.84f, center.y), 0.9.dp.toPx())
        drawLine(ring, Offset(center.x, size.height * 0.16f), Offset(center.x, size.height * 0.84f), 0.9.dp.toPx())

        val ship = Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.56f)
            lineTo(size.width * 0.76f, size.height * 0.56f)
            lineTo(size.width * 0.68f, size.height * 0.68f)
            lineTo(size.width * 0.30f, size.height * 0.68f)
            close()
        }
        drawPath(ship, hull)
        drawRect(hull, Offset(size.width * 0.42f, size.height * 0.42f), Size(size.width * 0.18f, size.height * 0.14f))
        drawCircle(target, radius = 3.dp.toPx(), center = Offset(size.width * 0.68f, size.height * 0.33f))
    }
}

@Composable
private fun LudoEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val pad = size.width * 0.2f
        val sq = size.width * 0.24f
        val rad = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        drawRoundRect(Color(0xFFD96452), Offset(pad, pad), Size(sq, sq), rad)
        drawRoundRect(Color(0xFF3E8E68), Offset(size.width - pad - sq, pad), Size(sq, sq), rad)
        drawRoundRect(Color(0xFF4A78B8), Offset(pad, size.height - pad - sq), Size(sq, sq), rad)
        drawRoundRect(Color(0xFFE5B44C), Offset(size.width - pad - sq, size.height - pad - sq), Size(sq, sq), rad)

        val planeColor = if (isDark) Color(0xFFF5F8F4) else Color(0xFF1F2B24)
        val plane = Path().apply {
            moveTo(center.x, size.height * 0.34f)
            lineTo(size.width * 0.62f, size.height * 0.62f)
            lineTo(center.x, size.height * 0.55f)
            lineTo(size.width * 0.38f, size.height * 0.62f)
            close()
        }
        drawPath(plane, planeColor)
    }
}

@Composable
private fun LiarsDiceEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cup = if (isDark) Color(0xFFC88E5B) else Color(0xFF8C5630)
        val cupRim = if (isDark) Color(0xFFEBC394) else Color(0xFFB57A4B)
        val sparkle = if (isDark) Color(0xFFF7D387) else Color(0xFFC98B2E)

        val body = Path().apply {
            moveTo(size.width * 0.32f, size.height * 0.24f)
            lineTo(size.width * 0.68f, size.height * 0.24f)
            lineTo(size.width * 0.76f, size.height * 0.72f)
            lineTo(size.width * 0.24f, size.height * 0.72f)
            close()
        }
        drawPath(body, cup)
        drawLine(cupRim, Offset(size.width * 0.22f, size.height * 0.72f), Offset(size.width * 0.78f, size.height * 0.72f), 2.4.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(Color(0xFFFFFAF0), 2.3.dp.toPx(), Offset(size.width * 0.44f, size.height * 0.46f))
        drawCircle(Color(0xFFFFFAF0), 2.3.dp.toPx(), Offset(size.width * 0.56f, size.height * 0.56f))
        drawCircle(sparkle, 2.5.dp.toPx(), Offset(size.width * 0.77f, size.height * 0.26f))
    }
}

@Composable
private fun MastermindEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val tray = if (isDark) Color(0xFF3E3354) else Color(0xFFFFFFFF)
        val rim = if (isDark) Color(0xFF7B6AA3) else Color(0xFFC7B8E3)
        drawRoundRect(
            color = tray,
            topLeft = Offset(size.width * 0.16f, size.height * 0.28f),
            size = Size(size.width * 0.68f, size.height * 0.44f),
            cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
        )
        drawRoundRect(
            color = rim,
            topLeft = Offset(size.width * 0.16f, size.height * 0.28f),
            size = Size(size.width * 0.68f, size.height * 0.44f),
            cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
            style = Stroke(1.3.dp.toPx()),
        )
        val pegs = listOf(Color(0xFF2D6A4F), Color(0xFFD96452), Color(0xFFE5B44C), Color(0xFF5D7EC4))
        val pegR = 3.8.dp.toPx()
        pegs.forEachIndexed { i, c ->
            val x = size.width * (0.27f + i * 0.153f)
            drawCircle(c, pegR, Offset(x, center.y))
        }
    }
}

@Composable
private fun TwentyQuestionsEmblemBadge(isDark: Boolean) {
    val bubbleBg = if (isDark) Color(0xFF2B4B57) else Color(0xFFFFFFFF)
    val bubbleRim = if (isDark) Color(0xFF7CC8DF) else Color(0xFF3B7B8C)
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRoundRect(
                color = bubbleBg,
                topLeft = Offset(size.width * 0.18f, size.height * 0.2f),
                size = Size(size.width * 0.64f, size.height * 0.52f),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
            )
            drawRoundRect(
                color = bubbleRim,
                topLeft = Offset(size.width * 0.18f, size.height * 0.2f),
                size = Size(size.width * 0.64f, size.height * 0.52f),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                style = Stroke(1.5.dp.toPx()),
            )
            val tail = Path().apply {
                moveTo(size.width * 0.34f, size.height * 0.72f)
                lineTo(size.width * 0.28f, size.height * 0.83f)
                lineTo(size.width * 0.46f, size.height * 0.72f)
                close()
            }
            drawPath(tail, bubbleRim)
        }
        Text(
            text = "20?",
            color = bubbleRim,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun FateRouletteEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val r = size.minDimension * 0.34f
        val topLeft = Offset(center.x - r, center.y - r)
        val arcSize = Size(r * 2f, r * 2f)
        val slices = listOf(
            Color(0xFF2D6A4F),
            Color(0xFFD96452),
            Color(0xFFE5B44C),
            Color(0xFF5D7EC4),
            Color(0xFFBA6D8A),
            Color(0xFF6BA588),
        )
        slices.forEachIndexed { idx, col ->
            drawArc(
                color = col,
                startAngle = idx * 60f,
                sweepAngle = 60f,
                useCenter = true,
                topLeft = topLeft,
                size = arcSize,
            )
        }
        drawCircle(if (isDark) Color(0xFFF6E7CE) else Color(0xFFFFFFFF), r * 0.26f, center)
        drawCircle(if (isDark) Color(0xFFE5BD79) else Color(0xFF9C6639), r, center, style = Stroke(1.5.dp.toPx()))
        val pointer = Path().apply {
            moveTo(center.x, size.height * 0.1f)
            lineTo(center.x - 4.dp.toPx(), size.height * 0.2f)
            lineTo(center.x + 4.dp.toPx(), size.height * 0.2f)
            close()
        }
        drawPath(pointer, Color(0xFFD96452))
    }
}

@Composable
private fun LiarsBarEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val card1 = if (isDark) Color(0xFF593832) else Color(0xFFF2D6C8)
        val card2 = if (isDark) Color(0xFFF5EFE6) else Color(0xFFFFFFFF)
        val accent = Color(0xFFC8503C)
        val gold = if (isDark) Color(0xFFE5BD79) else Color(0xFFC58A2B)

        val cw = size.width * 0.38f
        val ch = size.height * 0.52f
        val rad = CornerRadius(4.5.dp.toPx(), 4.5.dp.toPx())
        rotate(-14f, pivot = center) {
            drawRoundRect(card1, Offset(size.width * 0.22f, size.height * 0.24f), Size(cw, ch), rad)
        }
        rotate(10f, pivot = center) {
            drawRoundRect(card2, Offset(size.width * 0.38f, size.height * 0.22f), Size(cw, ch), rad)
            drawRoundRect(gold, Offset(size.width * 0.38f, size.height * 0.22f), Size(cw, ch), rad, style = Stroke(1.2.dp.toPx()))
        }
        drawCircle(accent, 4.dp.toPx(), Offset(size.width * 0.58f, size.height * 0.48f))
    }
}

@Composable
private fun OldMaidEmblemBadge(isDark: Boolean) {
    val cardBack = if (isDark) Color(0xFF4F3850) else Color(0xFFE8D1E6)
    val cardFront = if (isDark) Color(0xFFFDF8FC) else Color(0xFFFFFFFF)
    val crown = Color(0xFFC85F78)
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cw = size.width * 0.4f
            val ch = size.height * 0.54f
            val rad = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            rotate(-12f, pivot = center) {
                drawRoundRect(cardBack, Offset(size.width * 0.2f, size.height * 0.23f), Size(cw, ch), rad)
            }
            rotate(8f, pivot = center) {
                drawRoundRect(cardFront, Offset(size.width * 0.36f, size.height * 0.21f), Size(cw, ch), rad)
                drawRoundRect(crown, Offset(size.width * 0.36f, size.height * 0.21f), Size(cw, ch), rad, style = Stroke(1.2.dp.toPx()))
            }
        }
        Text(
            text = "J",
            color = crown,
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun TruthOrDareEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val heartColor = if (isDark) Color(0xFFEB8B9E) else Color(0xFFC8526B)
        val starGold = if (isDark) Color(0xFFF7D387) else Color(0xFFD1932C)

        val heart = Path().apply {
            val cx = size.width * 0.44f
            val cy = size.height * 0.56f
            moveTo(cx, cy + size.height * 0.18f)
            cubicTo(cx - size.width * 0.24f, cy + size.height * 0.02f, cx - size.width * 0.22f, cy - size.height * 0.22f, cx, cy - size.height * 0.08f)
            cubicTo(cx + size.width * 0.22f, cy - size.height * 0.22f, cx + size.width * 0.24f, cy + size.height * 0.02f, cx, cy + size.height * 0.18f)
            close()
        }
        drawPath(heart, heartColor)

        val sx = size.width * 0.72f
        val sy = size.height * 0.32f
        val sr = 5.5.dp.toPx()
        val star = Path().apply {
            moveTo(sx, sy - sr)
            lineTo(sx + sr * 0.28f, sy - sr * 0.28f)
            lineTo(sx + sr, sy)
            lineTo(sx + sr * 0.28f, sy + sr * 0.28f)
            lineTo(sx, sy + sr)
            lineTo(sx - sr * 0.28f, sy + sr * 0.28f)
            lineTo(sx - sr, sy)
            lineTo(sx - sr * 0.28f, sy - sr * 0.28f)
            close()
        }
        drawPath(star, starGold)
    }
}

@Composable
private fun FallbackGameEmblemCanvas(isDark: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val accent = if (isDark) Color(0xFF7FD1A5) else Color(0xFF2D6A4F)
        drawCircle(accent.copy(alpha = 0.22f), radius = size.minDimension * 0.28f, center = center)
        drawCircle(accent, radius = size.minDimension * 0.14f, center = center)
    }
}
