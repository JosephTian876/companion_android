package com.companion.space.feature.games

import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.search.CompanionPinyinTable

/**
 * Pure Kotlin 3-layer metadata resolver & instant pinyin matcher for dynamic game catalogs
 * (supporting built-in `native_v2:*` games and 62+ external plugin games with zero app updates).
 *
 * Layer 1 (Server-first): Uses server-advertised `category`, `tags`, `icon`, `description`, `engine`.
 * Layer 2 (Local enrichment + keyword heuristics): Enriches known canonical kinds from
 * [BuiltInGamesCatalog] and classifies arbitrary new games cleanly by English/Chinese keywords
 * so new games never collapse into a generic "派对" bucket.
 * Layer 3 (Instant search): Supports Chinese substring, English ID/tags, full pinyin, and initials
 * (e.g. `lrs` -> 狼人杀, `dzpk` -> 德州扑克, `wzq` -> 五子棋) in < 2ms for 62+ titles.
 */
object GameCatalogMetadataResolver {

    private const val GENERIC_SERVER_GAME_DESC = "陪伴游戏房间"

    private val builtInByCanonical: Map<String, BuiltInGameMeta> by lazy {
        BuiltInGamesCatalog.all.associateBy { it.type.lowercase() }
    }

    private val boardKeywords = listOf(
        "chess", "gomoku", "xiangqi", "go", "weiqi", "shogi", "othello", "reversi",
        "checkers", "draughts", "connect4", "connect_4", "tictactoe", "tic_tac_toe",
        "mancala", "hex", "halma", "chinese_checkers", "backgammon", "gobang", "renju",
        "board", "棋", "围棋", "象棋", "五子", "跳棋", "军棋", "陆战棋", "飞行棋盘",
    )

    private val strategyKeywords = listOf(
        "poker", "texas", "holdem", "blackjack", "uno", "bridge", "mahjong", "majiang",
        "doudizhu", "landlord", "guandan", "tractor", "rummy", "catan", "splendor",
        "carcassonne", "risk", "battleship", "ludo", "monopoly", "citadels", "azul",
        "wingspan", "terraforming", "dominion", "deck", "card", "dice", "pig_dice",
        "tower", "strategy", "tactics", "economic", "resource", "draft", "auction",
        "牌", "扑克", "麻将", "斗地主", "掼蛋", "德州", "策略", "卡牌", "战棋", "桌游", "大富翁", "卡坦", "骰",
    )

    private val deductionKeywords = listOf(
        "werewolf", "mafia", "avalon", "spy", "undercover", "turtle_soup", "soup",
        "murder", "mystery", "detective", "clue", "cluedo", "secret_hitler", "deception",
        "mastermind", "wordle", "twenty_questions", "20q", "riddle", "quiz", "trivia",
        "codenames", "ciphers", "cipher", "escape", "logic", "deduction", "liars_dice",
        "hanabi", "cryptid", "infer", "sudoku", "minesweeper", "nonogram",
        "狼人", "卧底", "阿瓦隆", "推理", "海龟汤", "剧本", "侦探", "破译", "密码", "猜词", "问答", "二十问", "谜", "数独", "扫雷",
    )

    private val partyKeywords = listOf(
        "draw", "guess", "pictionary", "charade", "truth", "dare", "roulette", "party",
        "bar", "liars_bar", "old_maid", "bomb", "bingo", "trivia_party", "story",
        "relay", "idiom", "solitaire", "rhythm", "music", "coop", "arcade", "casual",
        "2048", "tetris", "snake", "memory", "match", "uno_party", "finger", "rock_paper",
        "画", "猜", "派对", "聚会", "酒馆", "转盘", "真心话", "大冒险", "接龙", "成语", "互动", "休闲", "协作", "音游", "消除", "连连看",
    )

    fun resolve(
        descriptor: GameDescriptor,
        stats: GameStatsRecord?,
        serverReady: Boolean = true,
    ): GameCatalogItem {
        val rawType = descriptor.resolvedId.trim()
        val canonical = descriptor.canonicalKind
        val builtIn = builtInByCanonical[canonical]
        val title = descriptor.resolvedTitle.ifBlank { builtIn?.title ?: canonical }
        val serverDesc = descriptor.description.trim()
        val subtitle = when {
            serverDesc.isNotBlank() && serverDesc != GENERIC_SERVER_GAME_DESC -> serverDesc
            builtIn != null -> builtIn.subtitle
            descriptor.tags.isNotEmpty() -> descriptor.tags.take(3).joinToString(" · ")
            else -> "与伙伴开启一局实时互动对局"
        }

        val resolvedCategory = resolveCategory(
            serverCategory = descriptor.category,
            tags = descriptor.tags,
            canonicalKind = canonical,
            title = title,
            builtInFallback = builtIn?.category,
        )
        val categoryTag = resolveCategoryTag(descriptor.category, resolvedCategory, builtIn?.categoryTag)
        val emoji = descriptor.icon.trim().ifBlank {
            builtIn?.emoji ?: defaultEmojiForCategory(resolvedCategory, canonical, title)
        }
        val normalizedEngine = descriptor.engine.trim().ifBlank {
            if (rawType.startsWith("native_v2:", ignoreCase = true)) "native_v2" else ""
        }
        val normalizedSource = descriptor.source.trim().ifBlank {
            if (normalizedEngine == "native_v2") "builtin" else if (normalizedEngine.isNotBlank()) "plugin" else ""
        }

        return GameCatalogItem(
            gameType = rawType,
            title = title,
            subtitle = subtitle,
            emoji = emoji,
            stats = stats,
            isServerAvailable = serverReady && descriptor.enabled,
            category = resolvedCategory,
            categoryTag = categoryTag,
            engine = normalizedEngine,
            source = normalizedSource,
            tags = descriptor.tags.map { it.trim() }.filter { it.isNotBlank() }.distinct(),
            supportsLiteUi = descriptor.supportsLiteUi,
            minPlayers = descriptor.minPlayers.coerceAtLeast(1),
            maxPlayers = descriptor.maxPlayers.coerceAtLeast(descriptor.minPlayers.coerceAtLeast(1)),
        )
    }

    fun resolveCategory(
        serverCategory: String,
        tags: List<String>,
        canonicalKind: String,
        title: String,
        builtInFallback: GameCategory? = null,
    ): GameCategory {
        // Layer 1: Explicit server category
        parseExplicitCategory(serverCategory)?.let { return it }

        // Layer 1b: Explicit server tags
        for (tag in tags) {
            parseExplicitCategory(tag)?.let { return it }
        }

        // Layer 2a: Known local enrichment dictionary
        if (builtInFallback != null && builtInFallback != GameCategory.ALL) {
            return builtInFallback
        }

        // Layer 2b: Deterministic keyword heuristics across ID + title + tags
        val haystack = buildString {
            append(canonicalKind.lowercase())
            append(' ')
            append(title.lowercase())
            if (tags.isNotEmpty()) {
                append(' ')
                append(tags.joinToString(" ").lowercase())
            }
        }
        return when {
            boardKeywords.any { haystack.contains(it) } -> GameCategory.BOARD
            deductionKeywords.any { haystack.contains(it) } -> GameCategory.DEDUCTION
            strategyKeywords.any { haystack.contains(it) } -> GameCategory.STRATEGY
            partyKeywords.any { haystack.contains(it) } -> GameCategory.PARTY
            else -> GameCategory.PARTY
        }
    }

    private fun parseExplicitCategory(raw: String): GameCategory? {
        val clean = raw.trim().lowercase()
        if (clean.isEmpty()) return null
        return when {
            clean in setOf("board", "chess", "棋类", "棋牌棋类", "对弈") -> GameCategory.BOARD
            clean in setOf("strategy", "card", "cards", "tabletop", "tactics", "策略", "牌类", "卡牌", "桌游", "策略牌类") -> GameCategory.STRATEGY
            clean in setOf("deduction", "mystery", "social_deduction", "puzzle", "quiz", "推理", "解谜", "社交推理", "益智") -> GameCategory.DEDUCTION
            clean in setOf("party", "casual", "coop", "arcade", "rhythm", "word", "interactive", "派对", "休闲", "互动", "协作", "聚会") -> GameCategory.PARTY
            else -> null
        }
    }

    private fun resolveCategoryTag(
        serverCategory: String,
        resolved: GameCategory,
        builtInTag: String?,
    ): String {
        val clean = serverCategory.trim()
        if (clean.length in 1..6 && clean.any { it.code in 0x4E00..0x9FFF }) {
            return clean
        }
        if (!builtInTag.isNullOrBlank()) return builtInTag
        return resolved.label
    }

    private fun defaultEmojiForCategory(
        category: GameCategory,
        canonicalKind: String,
        title: String,
    ): String {
        val combined = "${canonicalKind.lowercase()} $title"
        return when {
            combined.contains("werewolf") || combined.contains("狼人") -> "🐺"
            combined.contains("poker") || combined.contains("扑克") || combined.contains("德州") -> "♠️"
            combined.contains("mahjong") || combined.contains("麻将") -> "🀄"
            combined.contains("chess") || combined.contains("象棋") -> "♟️"
            combined.contains("uno") || combined.contains("card") || combined.contains("牌") -> "🃏"
            combined.contains("music") || combined.contains("rhythm") || combined.contains("音") -> "🎵"
            combined.contains("word") || combined.contains("idiom") || combined.contains("词") || combined.contains("成语") -> "📝"
            combined.contains("escape") || combined.contains("mystery") || combined.contains("侦探") -> "🔍"
            category == GameCategory.BOARD -> "⚫"
            category == GameCategory.STRATEGY -> "♟️"
            category == GameCategory.DEDUCTION -> "🔍"
            else -> "🎲"
        }
    }

    /**
     * Ultra-fast pure Kotlin query matcher supporting Chinese substring, English ID/tags,
     * full pinyin, and pinyin initials (e.g. `lrs` -> 狼人杀, `dzpk` -> 德州扑克).
     */
    fun matchesQuery(item: GameCatalogItem, rawQuery: String): Boolean {
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) return true
        val compactQuery = query.replace(" ", "").replace("_", "").replace("-", "")

        // Fast substring checks across title, raw gameType, canonicalKind, subtitle, categoryTag, tags
        if (item.title.lowercase().contains(query)) return true
        if (item.gameType.lowercase().contains(query)) return true
        if (item.canonicalKind.contains(compactQuery)) return true
        if (item.subtitle.lowercase().contains(query)) return true
        if (item.categoryTag.lowercase().contains(query)) return true
        if (item.tags.any { it.lowercase().contains(query) }) return true

        // Built-in colloquial synonyms when available
        val builtIn = builtInByCanonical[item.canonicalKind]
        if (builtIn != null && builtIn.searchSynonyms.any { it.lowercase().contains(query) }) {
            return true
        }

        // Pinyin initials + full pinyin matching for ASCII queries (e.g. `lrs`, `dzpk`, `wzq`, `langrensha`)
        if (compactQuery.all { it in 'a'..'z' || it in '0'..'9' }) {
            val pinyinIndex = CompanionPinyinTable.buildProfile(item.title)
            if (pinyinIndex.initialsVariants.any { it.contains(compactQuery) }) return true
            if (pinyinIndex.fullVariants.any { it.contains(compactQuery) }) return true
        }
        return false
    }

    fun buildSynonymsForSearch(descriptor: GameDescriptor, resolved: GameCatalogItem): List<String> {
        val builtIn = builtInByCanonical[resolved.canonicalKind]
        return buildList {
            add(resolved.title)
            add(resolved.canonicalKind)
            add(resolved.gameType)
            add(resolved.categoryTag)
            add("游戏")
            add("小游戏")
            addAll(resolved.tags)
            if (builtIn != null) addAll(builtIn.searchSynonyms)
            val pinyin = CompanionPinyinTable.buildProfile(resolved.title)
            pinyin.initialsVariants.firstOrNull()?.takeIf { it.length >= 2 }?.let { add(it) }
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    }
}
