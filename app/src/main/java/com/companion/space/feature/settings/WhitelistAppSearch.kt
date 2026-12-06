package com.companion.space.feature.settings

import com.companion.space.core.search.CompanionPinyinTable

/**
 * Lightweight descriptor of an installed or allowlisted application entry.
 */
internal data class InstalledAppEntry(
    val packageName: String,
    val label: String,
)

/**
 * Zero-dependency Chinese Pinyin initials + fulltext search & sorting helpers for the
 * custom installed-app allowlist picker.
 *
 * Reuses [CompanionPinyinTable] as the single source of truth for all GB2312 Level-1 Simplified
 * Chinese characters and common polyphones, supplemented by a tiny lazily-parsed table for
 * Level-2 / Traditional characters and extra multi-initial polyphones frequent in app names.
 */
internal object WhitelistAppSearch {

    private const val EXTRA_SINGLE_INITIAL_GROUPS: String =
        "a:愛|b:寶報|c:宸車辭場|d:東電點動讀島|f:飛風豐|g:莞購關國館廣貴|h:話畫匯華漢護" +
            "|j:橘珺機記鏡間際檢濟|k:鲲開|l:鹭岚锂泸麟璐錄連龍曆聯蘭魯|m:咩魅茉淼闵買賣碼貓馬門" +
            "|n:鳥寧|o:瓯|p:噗頻評|q:蜻穹麒琪茜淇錢氣慶齊|r:榕睿|s:書視鎖攝掃輸設時順蘇" +
            "|t:蜓钛圖騰鐵頭聽廳臺|w:網聞為衛灣烏|x:咻禧骁鑫璇訊戲學習寫" +
            "|y:焱驿钰邕甬曜瑜芸奕雲銀遊藝運醫藥鑰優魚郵語譯園陽|z:吒圳芷帳鐘鄭"

    private const val EXTRA_MULTI_INITIALS: String =
        "都:dz|会:hk|奇:qj|区:qo|厦:xs|说:sy|着:zc|胖:pb|强:qj|血:xh|觉:jx|佛:fb|和:hx|茄:qj|喔:wo|樂:yl|傳:cz"

    private val extraInitials: Map<Char, String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val map = HashMap<Char, String>(200)
        EXTRA_SINGLE_INITIAL_GROUPS.split('|').forEach { group ->
            val colon = group.indexOf(':')
            if (colon == 1 && colon + 1 < group.length) {
                val initial = group.substring(0, 1)
                for (i in (colon + 1) until group.length) {
                    map[group[i]] = initial
                }
            }
        }
        EXTRA_MULTI_INITIALS.split('|').forEach { pair ->
            val colon = pair.indexOf(':')
            if (colon == 1 && colon + 1 < pair.length) {
                map[pair[0]] = pair.substring(colon + 1)
            }
        }
        map
    }

    /**
     * Resolves possible lowercase Pinyin initial letter(s) for a single character.
     */
    fun pinyinInitialsForChar(ch: Char): String {
        extraInitials[ch]?.let { return it }
        if (ch in 'A'..'Z') return ch.lowercaseChar().toString()
        if (ch in 'a'..'z' || ch in '0'..'9') return ch.toString()
        if (!isCjkIdeograph(ch)) return ""

        val readings = CompanionPinyinTable.readingsOf(ch)
        if (readings.isEmpty()) return ""
        if (readings.size == 1) return readings[0][0].toString()
        return buildString(readings.size) {
            for (reading in readings) {
                val initial = reading[0]
                if (indexOf(initial) < 0) append(initial)
            }
        }
    }

    /**
     * Extracts ordered searchable initial slots for a label (each slot holds 1+ possible lowercase
     * initial chars).
     *
     * Examples:
     * - `"微信"` -> `["w", "x"]`
     * - `"支付宝"` -> `["z", "f", "b"]`
     * - `"哔哩哔哩"` -> `["b", "l", "b", "l"]`
     * - `"QQ音乐"` -> `["q", "q", "y", "yl"]`
     * - `"Google Chrome"` -> `["g", "c"]`
     */
    fun extractInitialSlots(label: String): List<String> {
        if (label.isBlank()) return emptyList()
        val slots = ArrayList<String>(label.length)
        var i = 0
        while (i < label.length) {
            val ch = label[i]
            when {
                isCjkIdeograph(ch) -> {
                    val initials = pinyinInitialsForChar(ch)
                    if (initials.isNotEmpty()) slots += initials
                    i++
                }
                ch.isAsciiLetterOrDigit() -> {
                    val start = i
                    while (i < label.length && label[i].isAsciiLetterOrDigit()) {
                        i++
                    }
                    val token = label.substring(start, i)
                    val isCompactAcronymOrDigits = token.length <= 4 &&
                        token.all { it in 'A'..'Z' || it in '0'..'9' }
                    if (isCompactAcronymOrDigits) {
                        token.forEach { slots += it.lowercaseChar().toString() }
                    } else {
                        slots += token.first().lowercaseChar().toString()
                    }
                }
                else -> i++
            }
        }
        return slots
    }

    /**
     * Convenience canonical primary Pinyin initial string (e.g. `"微信"` -> `"wx"`).
     */
    fun primaryInitials(label: String): String =
        buildString {
            extractInitialSlots(label).forEach { slot ->
                if (slot.isNotEmpty()) append(slot[0])
            }
        }

    /**
     * Computes a relevance score (`> 0` on match, `0` on mismatch) for an app against [query].
     */
    fun matchScore(entry: InstalledAppEntry, query: String): Int {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return 1

        val labelLower = entry.label.trim().lowercase()
        val pkgLower = entry.packageName.trim().lowercase()

        if (labelLower == q) return 1000
        if (labelLower.startsWith(q)) return 850
        if (labelLower.contains(q)) return 700

        var bestScore = 0
        val compactQuery = q.filterNot { it.isWhitespace() }
        if (compactQuery.isNotEmpty()) {
            val slots = extractInitialSlots(entry.label)
            if (slots.isNotEmpty() && compactQuery.all { it.isAsciiLetterOrDigit() }) {
                bestScore = when {
                    compactQuery.length == slots.size && matchesAt(slots, compactQuery, 0) -> 660
                    compactQuery.length < slots.size && matchesAt(slots, compactQuery, 0) -> 620
                    compactQuery.length <= slots.size &&
                        (1..(slots.size - compactQuery.length)).any { start -> matchesAt(slots, compactQuery, start) } -> 540
                    compactQuery.length >= 2 && matchesOrderedSubsequence(slots, compactQuery) -> 320
                    else -> 0
                }
            }
        }

        val lastSegment = pkgLower.substringAfterLast('.', pkgLower)
        val pkgScore = when {
            lastSegment.startsWith(q) -> 480
            pkgLower.contains(q) -> 420
            else -> 0
        }
        return maxOf(bestScore, pkgScore)
    }

    /**
     * Deduplicates installed and manually selected packages (case-insensitive by packageName),
     * filters by [query], and orders entries cleanly with optional selected-first pinning.
     */
    fun buildDisplayList(
        installedApps: List<InstalledAppEntry>,
        selectedPackages: List<String>,
        query: String,
        pinSelectedFirst: Boolean = true,
    ): List<InstalledAppEntry> {
        val selectedKeys = selectedPackages
            .mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }
            .toSet()

        val mergedByKey = LinkedHashMap<String, InstalledAppEntry>(installedApps.size + selectedKeys.size)
        installedApps.forEach { app ->
            val cleanPkg = app.packageName.trim()
            val key = cleanPkg.lowercase()
            if (key.isEmpty()) return@forEach
            val cleanLabel = app.label.trim().ifEmpty { cleanPkg }
            val existing = mergedByKey[key]
            if (existing == null || existing.label.equals(existing.packageName, ignoreCase = true)) {
                mergedByKey[key] = InstalledAppEntry(packageName = cleanPkg, label = cleanLabel)
            }
        }
        // Keep manually entered / uninstalled allowlisted packages visible so users can inspect or remove them.
        selectedPackages.forEach { rawPkg ->
            val cleanPkg = rawPkg.trim()
            val key = cleanPkg.lowercase()
            if (key.isNotEmpty() && key !in mergedByKey) {
                mergedByKey[key] = InstalledAppEntry(packageName = cleanPkg, label = cleanPkg)
            }
        }

        val trimmedQuery = query.trim()
        return mergedByKey.values
            .mapNotNull { entry ->
                val score = matchScore(entry, trimmedQuery)
                if (score > 0) entry to score else null
            }
            .sortedWith(
                compareByDescending<Pair<InstalledAppEntry, Int>> { (entry, _) ->
                    pinSelectedFirst && entry.packageName.lowercase() in selectedKeys
                }
                    .thenByDescending { (_, score) -> score }
                    .thenBy { (entry, _) -> entry.label.lowercase() }
                    .thenBy { (entry, _) -> entry.packageName.lowercase() },
            )
            .map { (entry, _) -> entry }
    }

    private fun matchesAt(slots: List<String>, query: String, start: Int): Boolean {
        for (offset in query.indices) {
            if (query[offset] !in slots[start + offset]) return false
        }
        return true
    }

    private fun matchesOrderedSubsequence(slots: List<String>, query: String): Boolean {
        var qIdx = 0
        for (slot in slots) {
            if (query[qIdx] in slot) {
                qIdx++
                if (qIdx == query.length) return true
            }
        }
        return false
    }

    private fun isCjkIdeograph(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
    }

    private fun Char.isAsciiLetterOrDigit(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}
