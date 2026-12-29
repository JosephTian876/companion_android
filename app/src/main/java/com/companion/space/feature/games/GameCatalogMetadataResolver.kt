package com.companion.space.feature.games

import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.search.CompanionPinyinTable

/**
 * Pure Kotlin server-authoritative metadata resolver & instant pinyin matcher for dynamic game
 * catalogs (supporting built-in `native_v2:*` games and 62+ external plugin games with zero app
 * updates and ZERO fragile client keyword lists).
 *
 * Layer 1 (Server-Authoritative): Treats server-advertised `category` (and exact category tokens
 * in `tags`) as the single source of truth — never guesses via substring keyword tables so IDs
 * like `bingo`, `sushi_go`, `monopoly_go`, `dragon_*`, `gold_*` are never misclassified.
 * Layer 2 (Built-in Canonical Enrichment): Supplies localized subtitle/icon/fallback category ONLY
 * for the known built-in canonical IDs in [BuiltInGamesCatalog] when older servers omit metadata.
 * Layer 3 (Instant search): Supports Chinese substring, English ID/tags, full pinyin, and initials
 * (e.g. `lrs` -> 狼人杀, `dzpk` -> 德州扑克, `wzq` -> 五子棋) in < 2ms for 62+ titles.
 */
object GameCatalogMetadataResolver {

    private const val GENERIC_SERVER_GAME_DESC = "陪伴游戏房间"

    private val builtInByCanonical: Map<String, BuiltInGameMeta> by lazy {
        BuiltInGamesCatalog.all.associateBy { it.type.lowercase() }
    }

    private val ASCII_ICON_TOKEN_REGEX = Regex("^[a-zA-Z0-9_.:/-]+$")

    /**
     * Strictly separates pure Unicode emoji glyphs from Lucide/Material ASCII icon identifiers
     * such as `"gamepad-2"`, `"chess"`, `"dice-5"`, or `"sparkles"` so literal icon slugs NEVER
     * leak into visible chip or card text!
     */
    fun isPureEmojiGlyph(raw: String): Boolean {
        val clean = raw.trim()
        if (clean.isEmpty()) return false
        if (ASCII_ICON_TOKEN_REGEX.matches(clean)) return false
        return clean.any { it.code > 127 }
    }

    fun sanitizeEmojiIcon(
        iconEmoji: String,
        rawIcon: String,
        fallbackEmoji: String,
    ): String = when {
        isPureEmojiGlyph(iconEmoji) -> iconEmoji.trim()
        isPureEmojiGlyph(rawIcon) -> rawIcon.trim()
        else -> fallbackEmoji
    }

    fun resolve(
        descriptor: GameDescriptor,
        stats: GameStatsRecord?,
        serverReady: Boolean = true,
    ): GameCatalogItem {
        val rawType = descriptor.resolvedId.trim()
        val canonical = descriptor.canonicalKind
        val builtIn = builtInByCanonical[canonical]
        val starlightMeta = StarlightGamesCatalog.webUiById[canonical]
        val title = descriptor.resolvedTitle.ifBlank { starlightMeta?.title ?: builtIn?.title ?: canonical }
        val serverDesc = descriptor.description.trim()
        val subtitle = when {
            serverDesc.isNotBlank() && serverDesc != GENERIC_SERVER_GAME_DESC -> serverDesc
            builtIn != null -> builtIn.subtitle
            descriptor.tags.isNotEmpty() -> descriptor.tags.take(3).joinToString(" · ")
            else -> "与伙伴开启一局实时互动对局"
        }

        val resolvedCategory = resolveCategory(
            serverCategory = descriptor.category.ifBlank { descriptor.subCategory },
            tags = descriptor.tags,
            canonicalKind = canonical,
            title = title,
            builtInFallback = starlightMeta?.category ?: builtIn?.category,
        )
        val categoryTag = resolvedCategory.label
        val fallbackEmoji = starlightMeta?.emoji
            ?: builtIn?.emoji
            ?: defaultEmojiForCategory(resolvedCategory)
        val emoji = sanitizeEmojiIcon(
            iconEmoji = descriptor.iconEmoji,
            rawIcon = descriptor.icon,
            fallbackEmoji = fallbackEmoji,
        )
        val normalizedEngine = descriptor.engine.trim().ifBlank {
            if (rawType.startsWith("native_v2:", ignoreCase = true)) "native_v2" else ""
        }
        val normalizedSource = descriptor.source.trim().ifBlank {
            if (normalizedEngine == "native_v2") "builtin" else if (normalizedEngine.isNotBlank()) "plugin" else ""
        }
        val hasAuthoritativeServerMeta = descriptor.constellationIndex > 0
        val minP = if (hasAuthoritativeServerMeta) {
            descriptor.minPlayers.coerceAtLeast(1)
        } else {
            descriptor.minPlayers.takeIf { it > 1 } ?: starlightMeta?.minPlayers ?: descriptor.minPlayers.coerceAtLeast(1)
        }
        val maxP = if (hasAuthoritativeServerMeta) {
            descriptor.maxPlayers.coerceAtLeast(minP)
        } else {
            descriptor.maxPlayers.takeIf { it > 2 }
                ?: (starlightMeta?.maxPlayers ?: descriptor.maxPlayers).coerceAtLeast(minP)
        }

        return GameCatalogItem(
            gameType = rawType,
            title = title,
            subtitle = subtitle,
            emoji = emoji,
            lucideIcon = descriptor.lucideIcon.trim().ifBlank {
                if (ASCII_ICON_TOKEN_REGEX.matches(descriptor.icon.trim())) descriptor.icon.trim() else ""
            },
            stats = stats,
            isServerAvailable = serverReady && descriptor.enabled,
            category = resolvedCategory,
            categoryTag = categoryTag,
            engine = normalizedEngine,
            source = normalizedSource,
            tags = descriptor.tags.map { it.trim() }.filter { it.isNotBlank() }.distinct(),
            supportsLiteUi = descriptor.supportsLiteUi,
            supportsSolo = if (hasAuthoritativeServerMeta) descriptor.supportsSolo else (descriptor.supportsSolo || starlightMeta?.supportsSolo == true),
            supportsCoop = if (hasAuthoritativeServerMeta) descriptor.supportsCoop else (descriptor.supportsCoop || starlightMeta?.supportsCoop == true),
            aiFill = if (hasAuthoritativeServerMeta) descriptor.aiFill else (descriptor.aiFill || starlightMeta?.aiFill == true),
            supportsSideChoice = if (hasAuthoritativeServerMeta) descriptor.supportsSideChoice else (descriptor.supportsSideChoice || starlightMeta?.supportsSideChoice == true),
            minPlayers = minP.coerceAtLeast(1),
            maxPlayers = maxP.coerceAtLeast(minP.coerceAtLeast(1)),
        )
    }

    fun resolveCategory(
        serverCategory: String,
        tags: List<String> = emptyList(),
        canonicalKind: String = "",
        title: String = "",
        builtInFallback: GameCategory? = null,
    ): GameCategory {
        // Sole authoritative source: explicit server-advertised `category` (ignoring generic `"other"`)
        parseExplicitCategory(serverCategory)?.let { return it }

        // Secondary structured server signal: exact canonical category token in `tags`
        for (tag in tags) {
            parseExplicitCategory(tag)?.let { return it }
        }

        // Exact canonical ID metadata fallback (ZERO substring heuristics!) when server omits category or sends "other"
        if (builtInFallback != null && builtInFallback != GameCategory.ALL) {
            return builtInFallback
        }
        StarlightGamesCatalog.webUiById[canonicalKind.trim().lowercase()]?.category?.let { return it }

        // Uncategorized external games default cleanly to CARD_PARTY (never substring-guessed!)
        return GameCategory.CARD_PARTY
    }

    internal fun parseExplicitCategory(raw: String): GameCategory? {
        val clean = raw.trim().lowercase()
        if (clean.isEmpty() || clean == "other" || clean == "misc") return null
        return when (clean) {
            "board", "chess", "棋类", "棋牌棋类", "对弈" -> GameCategory.BOARD
            "strategy", "tabletop", "duel_tabletop", "tactics", "策略", "桌游", "策略桌游", "策略牌类" -> GameCategory.STRATEGY
            "card_party", "card", "cards", "party", "casual", "interactive", "扑克派对", "派对", "牌类", "卡牌", "休闲", "聚会" -> GameCategory.CARD_PARTY
            "arcade", "action", "rhythm", "reflex", "speed", "街机", "街机竞技", "竞技", "音游" -> GameCategory.ARCADE
            "deduction_coop", "deduction", "coop", "co_op", "mystery", "social_deduction", "puzzle", "puzzle_party", "quiz", "logic", "word", "推理", "推理合作", "合作", "解谜", "社交推理", "益智", "协作" -> GameCategory.DEDUCTION_COOP
            "daily_chat", "chat", "chat_game", "日常互动", "对话游戏" -> GameCategory.DAILY_CHAT
            else -> null
        }
    }

    private fun defaultEmojiForCategory(category: GameCategory): String = when (category) {
        GameCategory.BOARD -> "⚫"
        GameCategory.STRATEGY -> "♟️"
        GameCategory.CARD_PARTY -> "🃏"
        GameCategory.ARCADE -> "🕹️"
        GameCategory.DEDUCTION_COOP -> "🔍"
        GameCategory.DAILY_CHAT -> "🎋"
        GameCategory.ALL -> "🎲"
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
