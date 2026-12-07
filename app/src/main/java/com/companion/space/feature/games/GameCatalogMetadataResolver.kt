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
            builtIn?.emoji ?: defaultEmojiForCategory(resolvedCategory)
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
        tags: List<String> = emptyList(),
        canonicalKind: String = "",
        title: String = "",
        builtInFallback: GameCategory? = null,
    ): GameCategory {
        // Sole authoritative source: explicit server-advertised `category`
        parseExplicitCategory(serverCategory)?.let { return it }

        // Secondary structured server signal: exact canonical category token in `tags`
        for (tag in tags) {
            parseExplicitCategory(tag)?.let { return it }
        }

        // Legacy fallback ONLY for built-in canonical games when older servers omit `category`
        if (builtInFallback != null && builtInFallback != GameCategory.ALL) {
            return builtInFallback
        }

        // Uncategorized external games default cleanly to PARTY (never substring-guessed!)
        return GameCategory.PARTY
    }

    internal fun parseExplicitCategory(raw: String): GameCategory? {
        val clean = raw.trim().lowercase()
        if (clean.isEmpty()) return null
        return when (clean) {
            "board", "chess", "棋类", "棋牌棋类", "对弈" -> GameCategory.BOARD
            "strategy", "card", "cards", "tabletop", "tactics", "策略", "牌类", "卡牌", "桌游", "策略牌类" -> GameCategory.STRATEGY
            "deduction", "mystery", "social_deduction", "puzzle", "quiz", "logic", "推理", "解谜", "社交推理", "益智" -> GameCategory.DEDUCTION
            "party", "casual", "coop", "arcade", "rhythm", "word", "interactive", "派对", "休闲", "互动", "协作", "聚会" -> GameCategory.PARTY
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

    private fun defaultEmojiForCategory(category: GameCategory): String = when (category) {
        GameCategory.BOARD -> "⚫"
        GameCategory.STRATEGY -> "♟️"
        GameCategory.DEDUCTION -> "🔍"
        GameCategory.PARTY, GameCategory.ALL -> "🎲"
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
