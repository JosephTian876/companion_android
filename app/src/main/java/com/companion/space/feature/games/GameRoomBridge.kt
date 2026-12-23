package com.companion.space.feature.games

import com.companion.space.core.model.DiaryEntry
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

data class AutoGameMatchResult(
    val roomId: String,
    val outcome: String, // "win" | "loss" | "draw"
    val summary: String = "",
)

/**
 * Thread-safe, strictly idempotent exit teardown guard shared between explicit UI exit paths
 * (`performUnconditionalExit`, `onOpenNoteEditor`) and Compose `DisposableEffect.onDispose`.
 * Guarantees `/leave` teardown fires AT MOST ONCE per room screen lifecycle, while skipping
 * teardown during Android configuration changes (`isChangingConfigurations == true`).
 */
internal class GameRoomTeardownGuard(
    private val alreadyNotified: AtomicBoolean = AtomicBoolean(false),
) {
    val isNotified: Boolean
        get() = alreadyNotified.get()

    fun triggerExplicitExit(onTeardown: () -> Unit): Boolean {
        if (!alreadyNotified.compareAndSet(false, true)) return false
        onTeardown()
        return true
    }

    fun triggerOnDispose(
        isChangingConfigurations: Boolean,
        onTeardown: () -> Unit,
    ): Boolean {
        if (isChangingConfigurations) return false
        if (!alreadyNotified.compareAndSet(false, true)) return false
        onTeardown()
        return true
    }
}

/**
 * Deduplicates automatic match-result recording strictly per `roomId` so a single match is
 * NEVER double-counted even when both `CompanionBridge.onGameFinished`, `window.postMessage`,
 * and DOM `MutationObserver` fire for the same room.
 */
class GameMatchResultDeduplicator {
    private val recordedRoomIds = Collections.synchronizedSet(mutableSetOf<String>())

    fun tryClaim(roomId: String): Boolean {
        val clean = roomId.trim()
        if (clean.isEmpty()) return false
        return recordedRoomIds.add(clean)
    }

    fun hasRecorded(roomId: String): Boolean = recordedRoomIds.contains(roomId.trim())
}

/**
 * Pure JVM-testable helpers for GameRoom URL theme parameter injection, automatic match-result
 * normalization, room ID extraction, compact never-truncated score pills, and complete cohesive
 * Botanical Light/Dark WebView theme injection.
 */
object GameRoomBridge {

    const val JS_BRIDGE_NAME = "CompanionBridge"
    const val OBSERVER_THROTTLE_MS = 250

    /**
     * Device performance adaptive tier: recommends `lite_ui_mode` on low-RAM devices,
     * OS battery saver mode, or low battery (<= 20%).
     */
    fun resolveRecommendedLiteUiMode(
        isLowRamDevice: Boolean,
        isPowerSaveMode: Boolean,
        batteryPercent: Int? = null,
    ): Boolean = isLowRamDevice || isPowerSaveMode || (batteryPercent != null && batteryPercent in 1..20)

    /**
     * Appends `theme=light|dark&embed=1&partner=<encodedPartner>` (and optional `lite=1`) cleanly
     * to any game room URL while strictly preserving `?visitor_token=...` and all other query params
     * without duplicating parameters or corrupting fragments.
     */
    fun buildThemedGameRoomUrl(
        rawUrl: String,
        isDark: Boolean,
        partnerName: String,
        liteUiMode: Boolean = false,
    ): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return trimmed
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val existingParams = linkedMapOf<String, String>()
        uri.rawQuery?.split('&')?.forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx > 0) {
                existingParams[pair.substring(0, idx)] = pair.substring(idx + 1)
            } else {
                existingParams[pair] = ""
            }
        }
        existingParams["theme"] = if (isDark) "dark" else "light"
        existingParams["embed"] = "1"
        val cleanPartner = partnerName.trim().ifBlank { "伙伴" }
        existingParams["partner"] = URLEncoder.encode(cleanPartner, StandardCharsets.UTF_8.name())
        if (liteUiMode) {
            existingParams["lite"] = "1"
        } else {
            existingParams.remove("lite")
        }

        val queryJoined = existingParams.entries.joinToString("&") { (k, v) ->
            if (v.isEmpty()) k else "$k=$v"
        }
        val rebuilt = StringBuilder()
        uri.scheme?.let { rebuilt.append(it).append("://") }
        uri.rawAuthority?.let { rebuilt.append(it) }
        rebuilt.append(uri.rawPath.orEmpty())
        if (queryJoined.isNotEmpty()) {
            rebuilt.append('?').append(queryJoined)
        }
        uri.rawFragment?.takeIf { it.isNotEmpty() }?.let { rebuilt.append('#').append(it) }
        return rebuilt.toString()
    }

    /**
     * Extracts a stable per-room identifier from a room URL for score deduplication.
     */
    fun extractRoomId(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }
        val roomIdx = segments.indexOfFirst {
            it.equals("room", ignoreCase = true) ||
                it.equals("native", ignoreCase = true) ||
                it.equals("join", ignoreCase = true)
        }
        if (roomIdx >= 0 && roomIdx + 1 < segments.size) {
            return segments[roomIdx + 1]
        }
        return segments.lastOrNull()?.takeIf { it.isNotBlank() } ?: trimmed.substringBefore('?')
    }

    /**
     * Normalizes structured authoritative server outcome / winner enums (`"win"`, `"loss"`,
     * `"draw"`, `"user"`, `"companion"`, etc.) into canonical Room score outcomes (`"win"`,
     * `"loss"`, `"draw"`).
     *
     * Authoritative Metadata Contract: NEVER reverse-parses localized Chinese victory/defeat
     * prose; upstream game rooms emit structured `outcome` / `winner` enum values via postMessage
     * or `data-game-outcome` / `data-game-result` attributes.
     */
    fun normalizeOutcome(
        rawOutcome: String,
        @Suppress("UNUSED_PARAMETER") partnerName: String = "",
    ): String? {
        val lower = rawOutcome.trim().lowercase()
        if (lower.isEmpty()) return null
        return when (lower) {
            "win", "user", "player", "human", "self", "me", "victory", "player_win", "you_win", "user_win", "human_win", "team" -> "win"
            "loss", "lose", "companion", "ai", "bot", "assistant", "partner", "npc", "role", "defeat", "bot_win", "ai_win", "companion_win", "role_win" -> "loss"
            "draw", "tie", "even", "push" -> "draw"
            else -> null
        }
    }

    /**
     * Returns true for canvas/drag/arcade games where full-edge Predictive Back gestures could
     * collide with drawing or sliding gameplay, signaling [GameRoomScreen] to narrow the edge zone.
     */
    fun isCanvasDragGame(gameType: String): Boolean {
        val canonical = gameType.substringAfter(':').ifBlank { gameType }.trim().lowercase()
        return canonical in StarlightGamesCatalog.CANVAS_DRAG_ARCADE_GAMES
    }

    /**
     * Extracts `visitor_token` query parameter from a room URL if present (URL-decoded safely).
     */
    fun extractVisitorToken(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val rawQuery = uri.rawQuery ?: return null
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = if (idx > 0) pair.substring(0, idx) else pair
            if (key.equals("visitor_token", ignoreCase = true) && idx > 0) {
                val rawVal = pair.substring(idx + 1).trim()
                if (rawVal.isNotEmpty()) {
                    return runCatching {
                        java.net.URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
                    }.getOrDefault(rawVal).trim().takeIf { it.isNotEmpty() }
                }
            }
        }
        return null
    }

    /**
     * Resolves best-effort HTTP teardown endpoint(s) for an active game room URL on explicit exit
     * so `max_private_rooms: 1` frees immediately across both legacy `/native/<token>` and
     * upstream v0.5.1+ / v0.20.0 `/room/<token>` endpoints.
     * Always includes `"release":true` and forwards `visitor_token` in JSON body (and query param)
     * whenever present in [rawUrl] or supplied via [visitorTokenOverride].
     */
    fun resolveRoomTeardownEndpoints(
        rawUrl: String,
        visitorTokenOverride: String? = null,
    ): List<Pair<String, String>> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return emptyList()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return emptyList()
        val scheme = uri.scheme?.lowercase() ?: return emptyList()
        val authority = uri.rawAuthority?.takeIf { it.isNotBlank() } ?: return emptyList()
        val origin = "$scheme://$authority"
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }
        val visitorToken = visitorTokenOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: extractVisitorToken(trimmed)
        val escapedVisitor = visitorToken
            ?.replace("\\", "\\\\")
            ?.replace("\"", "\\\"")
        val leaveBody = if (!escapedVisitor.isNullOrBlank()) {
            """{"visitor_token":"$escapedVisitor","release":true}"""
        } else {
            """{"release":true}"""
        }
        val leaveQuerySuffix = if (!visitorToken.isNullOrBlank()) {
            "?visitor_token=${URLEncoder.encode(visitorToken, StandardCharsets.UTF_8.name())}"
        } else {
            ""
        }

        val nativeIdx = segments.indexOfFirst { it.equals("native", ignoreCase = true) }
        if (nativeIdx >= 0 && nativeIdx + 1 < segments.size) {
            val token = segments[nativeIdx + 1]
            val prefix = if (nativeIdx > 0) "/" + segments.take(nativeIdx).joinToString("/") else ""
            return listOf(
                "$origin$prefix/api/native/$token/action" to """{"action":"close"}""",
                "$origin$prefix/api/room/$token/leave$leaveQuerySuffix" to leaveBody,
            )
        }

        val roomIdx = segments.indexOfFirst {
            it.equals("room", ignoreCase = true) ||
                it.equals("r", ignoreCase = true) ||
                it.equals("join", ignoreCase = true)
        }
        if (roomIdx >= 0 && roomIdx + 1 < segments.size) {
            val token = segments[roomIdx + 1]
            val prefix = if (roomIdx > 0) "/" + segments.take(roomIdx).joinToString("/") else ""
            return listOf(
                "$origin$prefix/api/room/$token/leave$leaveQuerySuffix" to leaveBody,
            )
        }
        return emptyList()
    }

    /**
     * Minimal chrome-trim stylesheet applied when external game-companion (`--gc-bg` / `v5.css` /
     * `v4.css` / `games_v*.js` / `.mobile-tabs`) is active: preserves 100% of its native theme AND
     * mobile `.mobile-tabs` (Game / Chat switcher) while trimming only the redundant brand header.
     */
    internal fun buildV051EmbedTrimCss(): String = """
        .gc-topbar:not(.mobile-tabs), .game-topbar:not(.mobile-tabs), header.topbar, header.room-header, .embed-hide, .brand-header {
          display: none !important;
        }
        .mobile-tabs {
          display: flex !important;
          visibility: visible !important;
        }
        .gc-shell, .game-shell, main.gc-main {
          padding-top: 6px !important;
        }
    """.trimIndent()

    /**
     * Formats ultra-compact single-line score text so BOTH win digits are ALWAYS 100% visible
     * for 2-to-6+ character partner names (NEVER truncating the partner's score behind `…`!).
     */
    fun formatCompactScorePill(
        userWins: Int,
        partnerName: String,
        companionWins: Int,
        draws: Int = 0,
    ): String {
        val cleanName = partnerName.trim().ifBlank { "伙伴" }
        return buildString {
            if (cleanName.length <= 3) {
                append("我 $userWins 胜 · $cleanName $companionWins 胜")
            } else {
                append("我 $userWins : $companionWins $cleanName")
            }
            if (draws > 0) append(" · 平 $draws")
        }
    }

    /**
     * Rewrites ONLY the `scheme://authority` (host[:port]) prefix of [activeRoomUrl] to match
     * [newGatewayBaseUrl] when the phone roams between LAN Wi-Fi and 5G/Tailscale VPN.
     * Strictly preserves the room path (`/room/{token}` or `/native/{token}`), query string
     * (`?visitor_token=...`), and fragment intact so the active match resumes seamlessly.
     * Returns `null` if either URL is invalid or if the origin is already identical.
     */
    fun rewriteRoomUrlForNewOrigin(
        activeRoomUrl: String,
        newGatewayBaseUrl: String,
    ): String? {
        val activeTrim = activeRoomUrl.trim()
        val gatewayTrim = newGatewayBaseUrl.trim()
        if (activeTrim.isEmpty() || gatewayTrim.isEmpty()) return null
        val activeUri = runCatching { URI(activeTrim) }.getOrNull() ?: return null
        val gatewayUri = runCatching { URI(gatewayTrim) }.getOrNull() ?: return null
        val activeScheme = activeUri.scheme?.lowercase() ?: return null
        val gatewayScheme = gatewayUri.scheme?.lowercase() ?: return null
        if (activeScheme !in setOf("http", "https") || gatewayScheme !in setOf("http", "https")) return null
        val activeAuth = activeUri.rawAuthority?.takeIf { it.isNotBlank() } ?: return null
        val gatewayAuth = gatewayUri.rawAuthority?.takeIf { it.isNotBlank() } ?: return null
        if ("$activeScheme://$activeAuth".equals("$gatewayScheme://$gatewayAuth", ignoreCase = true)) {
            return null
        }
        val path = activeUri.rawPath.orEmpty()
        if (path.isBlank()) return null
        val rebuilt = StringBuilder()
        rebuilt.append(gatewayScheme).append("://").append(gatewayAuth).append(path)
        activeUri.rawQuery?.takeIf { it.isNotEmpty() }?.let { rebuilt.append('?').append(it) }
        activeUri.rawFragment?.takeIf { it.isNotEmpty() }?.let { rebuilt.append('#').append(it) }
        return rebuilt.toString()
    }

    /**
     * Builds a warm local-only [DiaryEntry] draft from a completed game match so the user can
     * archive memorable game moments into 「时光手记」 in one tap (0 network calls).
     */
    fun buildMatchMemoryDraft(
        gameType: String,
        gameTitle: String,
        outcome: String,
        partnerName: String,
        summary: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): DiaryEntry {
        val cleanTitle = gameTitle.trim().ifBlank {
            gameType.substringAfter(':').ifBlank { "互动小游戏" }
        }
        val cleanPartner = partnerName.trim().ifBlank { "伙伴" }
        val (emoji, outcomeLine, moodNote) = when (outcome.trim().lowercase()) {
            "win" -> Triple("🏆", "本局结果：我赢了这一局", "和${cleanPartner}切磋了一局「$cleanTitle」，手感在线，开心记下来！")
            "loss" -> Triple("🌿", "本局结果：${cleanPartner}赢了这一局", "这局「$cleanTitle」惜败给${cleanPartner}了，下一次一定赢回来～")
            else -> Triple("🤝", "本局结果：棋逢对手，本局平局", "和${cleanPartner}在「$cleanTitle」里打得有来有回，默契满满。")
        }
        val cleanSummary = summary.trim()
        val body = buildString {
            append(moodNote)
            append("\n\n")
            append("游戏：$cleanTitle\n")
            append(outcomeLine)
            if (cleanSummary.isNotBlank()) {
                append("\n战报摘要：$cleanSummary")
            }
        }
        return DiaryEntry(
            id = 0L,
            title = "和${cleanPartner}玩了「$cleanTitle」",
            content = body,
            moodEmoji = emoji,
            authorRole = cleanPartner,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            tagsCsv = "游戏回忆,$cleanTitle",
            isDraft = true,
        )
    }

    /**
     * Formats sleek bottom result banner pill text.
     */
    fun formatResultPillText(outcome: String, partnerName: String): String {
        val cleanName = partnerName.trim().ifBlank { "伙伴" }
        return when (outcome) {
            "win" -> "你赢了这一局"
            "loss" -> "$cleanName 赢了这一局"
            else -> "棋逢对手，本局平局"
        }
    }

    /**
     * Builds the complete Botanical Light / Deep Emerald Dark stylesheet injected into game rooms
     * whenever the server does not declare native Botanical theme (`companionThemeNative === "1"`).
     *
     * Covers ALL 7 games (Gomoku, Xiangqi, Tic-Tac-Toe, Draw & Guess, Turtle Soup, Blackjack, Dice):
     * - Collapses redundant inner header (`embed=1`) so the board gets generous vertical space.
     * - Replaces dark surfaces, black cells, and neon-lime accents with WCAG-verified Botanical tokens.
     * - Preserves warm wood Gomoku/Xiangqi boards & crisp black/white stones and red/black chess pieces.
     */
    internal fun buildGameRoomThemeCss(isDark: Boolean): String = if (isDark) {
        """
        :root, html, body {
          color-scheme: dark !important;
          --night: #0F1A15 !important;
          --panel: #17261F !important;
          --panel-raised: #1F332A !important;
          --line: #2B4539 !important;
          --ink: #EFF6F1 !important;
          --muted: #A9BEB3 !important;
          --mint: #74C69D !important;
          --mint-deep: #52A87E !important;
          --coral: #EB8B80 !important;
          --amber: #E5BD79 !important;
          background: #0F1A15 !important;
          background-image: none !important;
          color: #EFF6F1 !important;
        }
        .game-topbar, header.topbar, header.room-header, .embed-hide, .brand-header { display: none !important; }
        .playfield-heading h1 { display: none !important; }
        .game-shell { padding-top: 8px !important; }
        .playfield-heading { padding: 4px 0 12px !important; align-items: center !important; border-bottom: 1px solid #284136 !important; }
        .eyebrow { color: #74C69D !important; font-size: 12px !important; font-weight: 700 !important; margin-bottom: 0 !important; }
        .round-state { background: #1B362A !important; border: 1px solid #2E5A47 !important; color: #74C69D !important; font-size: 12px !important; font-weight: 600 !important; padding: 3px 12px !important; border-radius: 999px !important; }
        .card, .panel, .modal-card, .status-card, .game-panel, .chat-panel,
        .score-panel, .history-panel, .piece-tray, .piece-tray:has(.gomoku-tray-piece),
        .draw-prompt-card, .draw-toolbar, .draw-guesses, .soup-surface, .soup-entries {
          background: #17261F !important;
          background-image: none !important;
          color: #EFF6F1 !important;
          border: 1px solid #284136 !important;
          border-radius: 16px !important;
          box-shadow: 0 6px 20px rgba(0, 0, 0, 0.24) !important;
        }
        .score-item, .soup-entry, .draw-guess-chip {
          background: #1D3027 !important;
          border: 1px solid #2C483B !important;
          border-radius: 12px !important;
          color: #EFF6F1 !important;
        }
        .score-item.player strong, .draw-prompt-word, .piece-tray-heading,
        .soup-entries h2, .soup-solution h3, .soup-verdict { color: #74C69D !important; }
        .score-item.bot strong { color: #EB8B80 !important; }
        .board-cell {
          background: #23382E !important;
          border: 1.5px solid #324F41 !important;
          border-radius: 14px !important;
          color: #EFF6F1 !important;
        }
        .board-cell:enabled:hover { background: #2B4539 !important; border-color: #74C69D !important; }
        .board-cell.logical-occupied { background: #1C2E26 !important; border-color: #2C463A !important; }
        .board-cell.mark-player { color: #74C69D !important; text-shadow: none !important; }
        .board-cell.mark-bot { color: #EB8B80 !important; text-shadow: none !important; }
        .floating-piece.piece-player, .drag-ghost.piece-player {
          background: #1B3A2C !important; color: #74C69D !important; border: 2px solid #74C69D !important; text-shadow: none !important;
        }
        .floating-piece.piece-bot, .drag-ghost.piece-bot {
          background: #3B2220 !important; color: #F2A096 !important; border: 2px solid #EB8B80 !important; text-shadow: none !important;
        }
        .tray-piece { background: #1D3027 !important; border: 1.5px solid #304E40 !important; }
        .tray-piece.piece-player { color: #74C69D !important; border-color: #467A62 !important; }
        .tray-piece.piece-bot { color: #F2A096 !important; border-color: #7D443E !important; }
        .control-button {
          background: #1F332A !important; color: #EFF6F1 !important;
          border: 1px solid #314F42 !important; border-radius: 14px !important; font-weight: 600 !important;
        }
        .control-button.primary, button.primary, .btn-primary, .primary-action {
          background: #74C69D !important; color: #0B2016 !important;
          border: 1px solid #74C69D !important; border-radius: 14px !important;
        }
        .control-button.warm {
          background: #2D1B1A !important; color: #F29B92 !important;
          border: 1px solid #5A3431 !important; border-radius: 14px !important;
        }
        .gomoku-option[aria-pressed="true"], .gomoku-tray-piece[aria-pressed="true"] {
          background: #74C69D !important; color: #0B2016 !important; border-color: #74C69D !important;
        }
        .draw-canvas-shell { background: #FFFDF8 !important; border: 1.5px solid #2D4B3E !important; border-radius: 16px !important; }
        .draw-width-btn { background: #1F332A !important; color: #C5D6CD !important; border: 1px solid #314F42 !important; border-radius: 999px !important; }
        .draw-width-btn[aria-pressed="true"] { background: #74C69D !important; color: #0B2016 !important; border-color: #74C69D !important; }
        .draw-swatch[aria-pressed="true"] { border-color: #74C69D !important; box-shadow: 0 0 0 2.5px rgba(116, 198, 157, 0.35) !important; }
        .board-stage.gomoku-stage { border: 1px solid #A89364 !important; border-radius: 14px !important; background: #DFCDA1 !important; }
        .gomoku-stage .floating-piece, .gomoku-stage .gomoku-piece, .gomoku-stage .drag-ghost {
          background: transparent !important; border: 0 !important; box-shadow: none !important;
        }
        .xiangqi-board { border: 1.5px solid #8F7546 !important; border-radius: 14px !important; background: #2A3830 !important; }
        .xiangqi-cell { background: #1B2922 !important; border-color: rgba(229, 189, 121, 0.25) !important; }
        .xiangqi-cell.piece-red { color: #FF9F87 !important; font-weight: 700 !important; }
        .xiangqi-cell.piece-black { color: #EFE6CE !important; font-weight: 700 !important; }
        .guess-form input { background: #13221B !important; color: #EFF6F1 !important; border: 1px solid #2E4C3E !important; border-radius: 12px !important; }
        """.trimIndent()
    } else {
        """
        :root, html, body {
          color-scheme: light !important;
          --night: #F6F8F5 !important;
          --panel: #FFFFFF !important;
          --panel-raised: #F1F5F1 !important;
          --line: #DDE6DF !important;
          --ink: #1B2821 !important;
          --muted: #52665B !important;
          --mint: #2D6A4F !important;
          --mint-deep: #1E4E39 !important;
          --coral: #C25E44 !important;
          --amber: #9E6622 !important;
          background: #F6F8F5 !important;
          background-image: none !important;
          color: #1B2821 !important;
        }
        .game-topbar, header.topbar, header.room-header, .embed-hide, .brand-header { display: none !important; }
        .playfield-heading h1 { display: none !important; }
        .game-shell { padding-top: 8px !important; }
        .game-board { padding-top: 12px !important; }
        .playfield-heading { padding: 4px 0 12px !important; align-items: center !important; border-bottom: 1px solid #DDE6DF !important; }
        .eyebrow { color: #2D6A4F !important; font-size: 12px !important; font-weight: 700 !important; margin-bottom: 0 !important; }
        .round-state {
          background: #EAF2EC !important;
          border: 1px solid #C7DDD0 !important;
          color: #2D6A4F !important;
          font-size: 12px !important;
          font-weight: 600 !important;
          padding: 3px 12px !important;
          border-radius: 999px !important;
        }
        .card, .panel, .modal-card, .status-card, .game-panel, .chat-panel,
        .score-panel, .history-panel, .piece-tray, .piece-tray:has(.gomoku-tray-piece),
        .draw-prompt-card, .draw-toolbar, .draw-guesses, .soup-surface, .soup-entries {
          background: #FFFFFF !important;
          background-image: none !important;
          color: #1B2821 !important;
          border: 1px solid #DDE6DF !important;
          border-radius: 16px !important;
          box-shadow: 0 4px 16px rgba(27, 40, 33, 0.05) !important;
        }
        .score-item, .soup-entry, .draw-guess-chip {
          background: #F4F7F4 !important;
          border: 1px solid #E1EAE3 !important;
          border-radius: 12px !important;
          color: #1B2821 !important;
        }
        .score-item small, .summary-line, .draw-prompt-note, .piece-tray-hint,
        .game-notice, .history-panel header span, .gomoku-pending-label,
        .gomoku-interaction-readout, .empty-board, .summary-placeholder {
          color: #52665B !important;
        }
        .score-item.player strong, .draw-prompt-word, .piece-tray-heading,
        .soup-entries h2, .soup-solution h3, .soup-verdict {
          color: #2D6A4F !important;
        }
        .score-item.bot strong { color: #C25E44 !important; }
        .history-panel h2, .gomoku-status strong, .game-outcome { color: #1B2821 !important; }
        .history-panel header { border-bottom-color: #E3EBE5 !important; }
        .game-history li { color: #26362E !important; border-bottom-color: #E8EFE9 !important; }
        .game-history li span:last-child { color: #52665B !important; }
        .game-outcome { border-top-color: #DDE6DF !important; }
        .game-notice.error { color: #B42318 !important; }
        .board-cell {
          background: #EEF3EE !important;
          border: 1.5px solid #D2DFD5 !important;
          border-radius: 14px !important;
          color: #1B2821 !important;
          box-shadow: none !important;
        }
        .board-cell:enabled:hover { background: #E3ECE5 !important; border-color: #2D6A4F !important; }
        .board-cell.logical-occupied { background: #F7FAF7 !important; border-color: #D7E3DA !important; }
        .board-cell.mark-player { color: #2D6A4F !important; text-shadow: none !important; }
        .board-cell.mark-bot { color: #C25E44 !important; text-shadow: none !important; }
        .floating-piece.piece-player, .drag-ghost.piece-player {
          background: #EAF2EC !important;
          color: #2D6A4F !important;
          border: 2px solid #2D6A4F !important;
          box-shadow: 0 4px 12px rgba(45, 106, 79, 0.16) !important;
          text-shadow: none !important;
        }
        .floating-piece.piece-bot, .drag-ghost.piece-bot {
          background: #FDF1ED !important;
          color: #C25E44 !important;
          border: 2px solid #C25E44 !important;
          box-shadow: 0 4px 12px rgba(194, 94, 68, 0.16) !important;
          text-shadow: none !important;
        }
        .tray-piece {
          background: #F4F7F4 !important;
          border: 1.5px solid #CFE0D4 !important;
          color: #1B2821 !important;
        }
        .tray-piece.piece-player { background: #EAF2EC !important; color: #2D6A4F !important; border-color: #9CC5AE !important; }
        .tray-piece.piece-bot { background: #FDF1ED !important; color: #C25E44 !important; border-color: #E6B5A7 !important; }
        .control-button {
          background: #FFFFFF !important;
          color: #1B2821 !important;
          border: 1px solid #CEDCD2 !important;
          border-radius: 14px !important;
          font-weight: 600 !important;
          box-shadow: 0 2px 6px rgba(27, 40, 33, 0.04) !important;
        }
        .control-button.primary, button.primary, .btn-primary, .primary-action {
          background: #2D6A4F !important;
          color: #FFFFFF !important;
          border: 1px solid #2D6A4F !important;
          border-radius: 14px !important;
          box-shadow: 0 4px 12px rgba(45, 106, 79, 0.22) !important;
        }
        .control-button.warm {
          background: #FDF2F2 !important;
          color: #B42318 !important;
          border: 1px solid #F2C9C5 !important;
          border-radius: 14px !important;
          box-shadow: none !important;
        }
        .gomoku-option[aria-pressed="true"], .gomoku-tray-piece[aria-pressed="true"] {
          background: #2D6A4F !important;
          color: #FFFFFF !important;
          border-color: #2D6A4F !important;
        }
        .gomoku-option[aria-pressed="false"] {
          background: #FFFFFF !important;
          color: #2D6A4F !important;
          border-color: #C7DDD0 !important;
        }
        .draw-canvas-shell {
          background: #FFFFFF !important;
          border: 1.5px solid #DCE5DE !important;
          border-radius: 16px !important;
          box-shadow: 0 6px 20px rgba(27, 40, 33, 0.06) !important;
        }
        .draw-swatch {
          border: 2px solid #D6E1D9 !important;
          box-shadow: inset 0 0 0 1px rgba(0, 0, 0, 0.08) !important;
        }
        .draw-swatch[aria-pressed="true"] {
          border-color: #2D6A4F !important;
          box-shadow: 0 0 0 2.5px rgba(45, 106, 79, 0.28) !important;
        }
        .draw-width-btn {
          background: #F4F7F4 !important;
          color: #42554B !important;
          border: 1px solid #D5E0D8 !important;
          border-radius: 999px !important;
          font-weight: 600 !important;
        }
        .draw-width-btn[aria-pressed="true"] {
          background: #2D6A4F !important;
          color: #FFFFFF !important;
          border-color: #2D6A4F !important;
        }
        .draw-guesses h2, .soup-surface h2 { color: #9A6324 !important; }
        .draw-guess-chip.correct { background: #EAF2EC !important; border-color: #B9D8C6 !important; color: #2D6A4F !important; }
        .soup-surface p, .soup-entry-prompt, .soup-entry-response { color: #1F2E26 !important; }
        .soup-badge { background: #EAF2EC !important; color: #2D6A4F !important; }
        .soup-entry.is-hint { background: #FCF7EB !important; border-color: #EBD8B0 !important; }
        .soup-entry.is-hint .soup-badge { background: #F7E8C6 !important; color: #8F5C1E !important; }
        .guess-form input {
          background: #FFFFFF !important;
          color: #1B2821 !important;
          border: 1px solid #C9D8CE !important;
          border-radius: 12px !important;
        }
        .board-stage.gomoku-stage {
          border: 1px solid #BEA675 !important;
          border-radius: 14px !important;
          background: #DFCDA1 !important;
          box-shadow: 0 10px 26px rgba(72, 56, 26, 0.14) !important;
        }
        .gomoku-stage .floating-piece, .gomoku-stage .gomoku-piece, .gomoku-stage .drag-ghost {
          background: transparent !important;
          border: 0 !important;
          box-shadow: none !important;
        }
        .xiangqi-board {
          border: 1.5px solid #B5925B !important;
          border-radius: 14px !important;
          background: linear-gradient(90deg, transparent calc(50% - .5px), rgba(154, 114, 56, .28) 50%, transparent calc(50% + .5px)), #E6CFA0 !important;
          box-shadow: 0 10px 26px rgba(72, 56, 26, 0.14) !important;
        }
        .xiangqi-cell {
          background: #FBF6E9 !important;
          border: 1px solid #CBB082 !important;
          color: #5C4727 !important;
          box-shadow: 0 1px 3px rgba(60, 44, 20, 0.14) !important;
        }
        .xiangqi-cell.piece-red { color: #B42318 !important; border-color: #D89488 !important; font-weight: 700 !important; }
        .xiangqi-cell.piece-black { color: #1E2822 !important; border-color: #9AA69E !important; font-weight: 700 !important; }
        .xiangqi-cell.selected, .xiangqi-cell:enabled:hover { background: #EAF2EC !important; border-color: #2D6A4F !important; }
        .xiangqi-cell.legal-target { border-color: #2D6A4F !important; box-shadow: inset 0 0 0 2px rgba(45, 106, 79, 0.45) !important; }
        .blackjack-table {
          border-color: #2D6A4F !important;
          background: radial-gradient(ellipse at 50% 35%, #2D5A44, #1E3E2E 75%) !important;
          box-shadow: 0 10px 28px rgba(27, 40, 33, 0.18) !important;
        }
        .hand-label { color: #E4F0E8 !important; }
        .die {
          background: linear-gradient(145deg, #FFFDF7, #EFE6D2) !important;
          border-color: #D8CCB4 !important;
          color: #1B2821 !important;
        }
        """.trimIndent()
    }

    /**
     * Builds the non-destructive Botanical theme + persona replacement + throttled reflow-free
     * automatic match-result observer JS injected on trusted same-origin game rooms.
     *
     * Key guarantees:
     * - Recognizes external game rooms via `--gc-bg`, `v5.css`, `v4.css`, `games_v*.js`,
     *   `.mobile-tabs`, and `data-gc-version` while preserving `.mobile-tabs` intact.
     * - Syncs `lite_ui_mode` (`data-lite-ui` + `localStorage['game-companion:lite-ui']`).
     * - Throttles `MutationObserver` callbacks to <= 4/sec (`250ms` cadence), inspects only
     *   `mutation.addedNodes`, NEVER reads layout-thrashing `document.body.innerText`, and
     *   immediately calls `obs.disconnect()` once a match result is reported.
     */
    fun buildGameRoomPolishScript(
        isDark: Boolean,
        partnerName: String,
        liteUiMode: Boolean = false,
    ): String {
        val escapedPartner = partnerName
            .trim()
            .ifBlank { "伙伴" }
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", " ")
            .replace("\r", " ")

        val escapedCss = buildGameRoomThemeCss(isDark)
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", " ")

        val escapedV051TrimCss = buildV051EmbedTrimCss()
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", " ")

        val liteFlagStr = if (liteUiMode) "1" else "0"

        return """
        (function() {
          try {
            var partner = '$escapedPartner';
            var isDark = ${if (isDark) "true" else "false"};
            var liteUi = '$liteFlagStr';
            document.documentElement.setAttribute('data-companion-theme', isDark ? 'dark' : 'light');
            document.documentElement.setAttribute('data-embed', '1');
            document.documentElement.setAttribute('data-lite-ui', liteUi);
            try { window.localStorage.setItem('game-companion:lite-ui', liteUi); } catch (_) {}
            try { window.dispatchEvent(new CustomEvent('gc:lite-ui', { detail: { lite: liteUi === '1' } })); } catch (_) {}
            var styleId = 'companion-native-game-theme';
            var v051TrimId = 'companion-v051-embed-trim';
            var hasGcBg = false;
            try {
              var cs = window.getComputedStyle && window.getComputedStyle(document.documentElement);
              hasGcBg = !!(cs && (cs.getPropertyValue('--gc-bg') || '').trim());
            } catch (_) {}
            var hasV5OrV4Link = !!document.querySelector('link[href*="v5.css"], link[href*="v4.css"], script[src*="games_v"]');
            var hasModernGameMarkers = !!document.querySelector('.mobile-tabs')
              || document.documentElement.hasAttribute('data-gc-version');
            var isV051Theme = hasGcBg || hasV5OrV4Link || hasModernGameMarkers;
            var isServerNative = isV051Theme
              || (document.documentElement.dataset && document.documentElement.dataset.companionThemeNative === '1')
              || document.documentElement.hasAttribute('data-native-theme-ready');
            var existingStyle = document.getElementById(styleId);
            var existingTrim = document.getElementById(v051TrimId);
            if (isV051Theme) {
              document.documentElement.dataset.theme = isDark ? '' : 'light';
              try { window.localStorage.setItem('game-companion:theme', isDark ? 'dark' : 'light'); } catch (_) {}
              if (existingStyle) existingStyle.remove();
              if (!existingTrim) {
                existingTrim = document.createElement('style');
                existingTrim.id = v051TrimId;
                document.head && document.head.appendChild(existingTrim);
              }
              existingTrim.textContent = '$escapedV051TrimCss';
            } else if (!isServerNative) {
              if (existingTrim) existingTrim.remove();
              if (!existingStyle) {
                existingStyle = document.createElement('style');
                existingStyle.id = styleId;
                document.head && document.head.appendChild(existingStyle);
              }
              existingStyle.textContent = '$escapedCss';
            } else {
              if (existingStyle) existingStyle.remove();
              if (existingTrim) existingTrim.remove();
            }

            function replacePartnerLabels(root) {
              if (!root || !partner || !root.querySelectorAll) return;
              var selector = '[data-companion-name], [data-role-label="companion"]';
              function apply(el) {
                if (!el || !el.matches(selector) || el.isContentEditable || el.children.length) return;
                if (el.matches('input,textarea,select,option,script,style')) return;
                if (el.textContent !== partner) el.textContent = partner;
              }
              if (root.nodeType === 1) apply(root);
              root.querySelectorAll(selector).forEach(apply);
            }
            replacePartnerLabels(document.body);

            if (!window.__companionGameBridgeInstalled) {
              window.__companionGameBridgeInstalled = true;
              var reported = false;
              var obs = null;
              var throttleTimer = null;
              var lastFlushAt = 0;
              var THROTTLE_MS = $OBSERVER_THROTTLE_MS;
              var pendingNodes = [];
              var RESULT_SELECTORS = '[data-game-outcome], [data-game-result], [data-winner]';

              function stopObserver() {
                if (throttleTimer) {
                  clearTimeout(throttleTimer);
                  throttleTimer = null;
                }
                pendingNodes.length = 0;
                if (obs) {
                  try { obs.disconnect(); } catch (_) {}
                  obs = null;
                }
              }

              function notifyFinished(outcomeOrWinner, summary) {
                if (reported) return;
                var token = String(outcomeOrWinner || '').trim();
                if (!token) return;
                if (window.$JS_BRIDGE_NAME && typeof window.$JS_BRIDGE_NAME.onGameFinished === 'function') {
                  if (window.$JS_BRIDGE_NAME.onGameFinished(token, String(summary || '').slice(0, 1024)) === true) {
                    reported = true;
                    stopObserver();
                  }
                }
              }

              window.addEventListener('message', function(ev) {
                if (ev.source !== window || ev.origin !== location.origin) return;
                var d = ev.data;
                if (d && (d.type === 'companion_game_finished' || d.type === 'game_companion_finished' || d.type === 'gc:finished')) {
                  notifyFinished(d.outcome || d.winner || d.result || '', d.summary || '');
                }
              });

              function inspectStructuredOutcome(el) {
                if (!el || reported || !el.getAttribute) return;
                var raw = el.getAttribute('data-game-outcome')
                  || el.getAttribute('data-game-result')
                  || el.getAttribute('data-winner')
                  || '';
                if (raw) {
                  var summary = el.getAttribute('data-game-summary') || '';
                  notifyFinished(raw, summary);
                }
              }

              function scanResultContainers(nodesBatch) {
                if (reported || !document.body) return;
                var roots = nodesBatch || [document.body];
                for (var i = 0; i < roots.length && !reported; i++) {
                  var node = roots[i];
                  if (!node || node.nodeType !== 1) continue;
                  inspectStructuredOutcome(node);
                  var found = node.querySelectorAll(RESULT_SELECTORS);
                  for (var j = 0; j < found.length && !reported; j++) inspectStructuredOutcome(found[j]);
                }
              }

              function flushMutations() {
                throttleTimer = null;
                lastFlushAt = Date.now();
                if (reported) {
                  stopObserver();
                  return;
                }
                var batch = pendingNodes.splice(0, pendingNodes.length);
                for (var i = 0; i < batch.length; i++) {
                  replacePartnerLabels(batch[i]);
                }
                scanResultContainers(batch);
              }

              function scheduleFlush() {
                if (reported || throttleTimer) return;
                var elapsed = Date.now() - lastFlushAt;
                var wait = elapsed >= THROTTLE_MS ? 0 : (THROTTLE_MS - elapsed);
                throttleTimer = setTimeout(flushMutations, wait);
              }

              obs = new MutationObserver(function(mutations) {
                if (reported) {
                  stopObserver();
                  return;
                }
                for (var i = 0; i < mutations.length; i++) {
                  if (mutations[i].type === 'attributes') {
                    inspectStructuredOutcome(mutations[i].target);
                    if (reported) return;
                    continue;
                  }
                  var added = mutations[i].addedNodes;
                  if (added && added.length) {
                    for (var j = 0; j < added.length; j++) {
                      if (added[j].nodeType !== 1) continue;
                      if (pendingNodes.length >= 64) { clearTimeout(throttleTimer); flushMutations(); }
                      pendingNodes.push(added[j]);
                    }
                  }
                }
                if (pendingNodes.length > 0) {
                  scheduleFlush();
                }
              });
              if (document.body) {
                obs.observe(document.body, {
                  childList: true, subtree: true, attributes: true,
                  attributeFilter: ['data-game-outcome', 'data-game-result', 'data-winner']
                });
                window.addEventListener('pagehide', stopObserver, { once: true });
              }
              scanResultContainers(null);
            }
          } catch (e) {}
        })();
        """.trimIndent()
    }
}
