package com.companion.space.core.search

import kotlin.math.abs
import kotlin.math.min

/**
 * Filter buckets shown in the global search overlay.
 */
enum class SearchResultBucket(val label: String) {
    ALL("全部"),
    SETTINGS("设置"),
    FEATURES_AND_GAMES("功能与游戏"),
    MY_RECORDS("我的记录"),
}

enum class SearchMatchKind {
    TITLE_EXACT,
    TITLE_PREFIX,
    TITLE_CONTAINS,
    SYNONYM,
    SUBTITLE,
    PINYIN_FULL,
    PINYIN_INITIALS,
    PINYIN_HYBRID,
    SYNONYM_CLUSTER,
    FUZZY,
    SUBSEQUENCE,
}

data class SearchDocument<T>(
    val id: String,
    val payload: T,
    val title: String,
    val subtitle: String,
    val groupLabel: String,
    val groupOrder: Int = 0,
    val synonyms: List<String> = emptyList(),
    val priorityBoost: Int = 0,
    val body: String = "",
    val internalKeys: List<String> = emptyList(),
)

data class SearchHit<T>(
    val document: SearchDocument<T>,
    val score: Int,
    val matchKind: SearchMatchKind,
    val matchReason: String?,
    val titleHighlightRanges: List<IntRange>,
)

/**
 * Pure-Kotlin 5-layer offline search engine (< 1ms per query on ~150 docs, zero third-party deps):
 * - Layer 1: Direct normalized match (title / synonyms / subtitle / group)
 * - Layer 2: Chinese Pinyin engine (initials / full pinyin / mixed Hanzi+Pinyin)
 * - Layer 3: Plain-language colloquial synonym clusters
 * - Layer 4: 1-edit Damerau-Levenshtein typo tolerance
 * - Layer 5: Compact ordered subsequence match
 * Supports space-separated multi-token AND queries and deterministic tie-breaking.
 */
class CompanionSearchEngine<T>(
    private val documents: List<SearchDocument<T>>,
) {
    private data class IndexedSynonym(
        val raw: String,
        val compact: String,
        val profile: CompanionPinyinTable.PinyinProfile,
    )

    private data class IndexedDoc<T>(
        val doc: SearchDocument<T>,
        val titleCompact: String,
        val titleIndexMap: IntArray, // compact index -> raw title char index
        val titleProfile: CompanionPinyinTable.PinyinProfile,
        val titleSegments: List<String>,
        val subtitleCompact: String,
        val subtitleProfile: CompanionPinyinTable.PinyinProfile,
        val groupCompact: String,
        val synonyms: List<IndexedSynonym>,
        val internalKeysCompact: List<String>,
    )

    private val indexedDocs: List<IndexedDoc<T>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        documents.map { indexDocument(it) }
    }

    fun search(
        rawQuery: String,
        limit: Int = 30,
        predicate: (T) -> Boolean = { true },
    ): List<SearchHit<T>> {
        val tokens = tokenizeQuery(rawQuery)
        if (tokens.isEmpty()) return emptyList()

        val hits = ArrayList<SearchHit<T>>(16)
        val combinedCompact = if (tokens.size > 1) tokens.joinToString("") else tokens[0]

        for (item in indexedDocs) {
            if (!predicate(item.doc.payload)) continue

            var totalScore = 0
            var bestKind = SearchMatchKind.SUBSEQUENCE
            var bestReason: String? = null
            var bestSingleScore = -1
            val highlightRanges = ArrayList<IntRange>(4)
            var matchedAll = true

            for (tok in tokens) {
                val res = scoreSingleToken(item, tok)
                if (res == null) {
                    matchedAll = false
                    break
                }
                totalScore += res.score
                if (res.highlightRange != null) {
                    highlightRanges.add(res.highlightRange)
                }
                if (res.score > bestSingleScore) {
                    bestSingleScore = res.score
                    bestKind = res.kind
                    bestReason = res.reason
                }
            }

            if (!matchedAll) continue

            // Bonus when multi-word query also matches compactly in sequence
            if (tokens.size > 1) {
                val wholeBonus = scoreSingleToken(item, combinedCompact)
                if (wholeBonus != null && wholeBonus.score >= 600) {
                    totalScore += 180
                    wholeBonus.highlightRange?.let { highlightRanges.add(it) }
                }
            }

            hits.add(
                SearchHit(
                    document = item.doc,
                    score = totalScore + item.doc.priorityBoost,
                    matchKind = bestKind,
                    matchReason = bestReason,
                    titleHighlightRanges = mergeRanges(highlightRanges),
                ),
            )
        }

        hits.sortWith(
            compareByDescending<SearchHit<T>> { it.score }
                .thenBy { it.document.groupOrder }
                .thenBy { it.document.title.length }
                .thenBy { it.document.id },
        )

        return if (hits.size > limit) hits.subList(0, limit) else hits
    }

    private data class TokenMatch(
        val score: Int,
        val kind: SearchMatchKind,
        val reason: String?,
        val highlightRange: IntRange?,
    )

    private fun scoreSingleToken(item: IndexedDoc<T>, token: String): TokenMatch? {
        if (token.isEmpty()) return null
        val isAsciiAlpha = isPureAsciiLetters(token)
        val isMixedPinyinHanzi = !isAsciiAlpha && containsAsciiLetter(token) && containsHanzi(token)

        var best: TokenMatch? = null
        fun consider(candidate: TokenMatch) {
            if (best == null || candidate.score > best!!.score) {
                best = candidate
            }
        }

        // =====================================================================
        // Layer 1: Direct normalized match
        // =====================================================================
        val titleIdx = item.titleCompact.indexOf(token)
        if (titleIdx >= 0) {
            val range = mapCompactRangeToOriginal(item.titleIndexMap, titleIdx, titleIdx + token.length - 1)
            when {
                item.titleCompact == token ->
                    consider(TokenMatch(1200, SearchMatchKind.TITLE_EXACT, null, range))
                titleIdx == 0 ->
                    consider(TokenMatch(950, SearchMatchKind.TITLE_PREFIX, null, range))
                else ->
                    consider(TokenMatch(760, SearchMatchKind.TITLE_CONTAINS, null, range))
            }
        }

        for (syn in item.synonyms) {
            val synIdx = syn.compact.indexOf(token)
            if (synIdx >= 0) {
                val score = when {
                    syn.compact == token -> 740
                    synIdx == 0 -> 680
                    else -> 640
                }
                consider(TokenMatch(score, SearchMatchKind.SYNONYM, "命中：${syn.raw}", null))
            }
        }

        // Exact normalized internal key lookup (e.g. pasting `home.show_cottage_schedule_capsule`
        // copied from Cottage WebUI): matches at high precision without ever leaking raw key names
        // into the user-visible `matchReason` badge.
        if (item.internalKeysCompact.any { it == token }) {
            consider(TokenMatch(800, SearchMatchKind.SYNONYM, "设置项精准匹配", null))
        }

        if (item.subtitleCompact.contains(token) || item.doc.body.contains(token, ignoreCase = true)) {
            consider(TokenMatch(380, SearchMatchKind.SUBTITLE, null, null))
        }
        if (item.groupCompact.contains(token)) {
            consider(TokenMatch(300, SearchMatchKind.SUBTITLE, "分类：${item.doc.groupLabel}", null))
        }

        // Fast-path return if we already have an exact/prefix title hit
        if (best != null && best!!.score >= 950) return best

        // =====================================================================
        // Layer 2: Chinese Pinyin Engine (initials / full / hybrid)
        // =====================================================================
        if (isAsciiAlpha || isMixedPinyinHanzi) {
            // 2a. Title full pinyin & initials
            if (isAsciiAlpha) {
                for (full in item.titleProfile.fullVariants) {
                    val idx = full.indexOf(token)
                    if (idx >= 0) {
                        val span = CompanionPinyinTable.matchHybridSpan(item.titleProfile, token)
                        val score = when {
                            full == token -> 880
                            idx == 0 -> 780
                            else -> 660
                        }
                        consider(TokenMatch(score, SearchMatchKind.PINYIN_FULL, "拼音匹配", span))
                    }
                }
                for (init in item.titleProfile.initialsVariants) {
                    val idx = init.indexOf(token)
                    if (idx >= 0) {
                        val span = CompanionPinyinTable.matchHybridSpan(item.titleProfile, token)
                        val score = when {
                            init == token -> 820
                            idx == 0 -> 720
                            else -> 620
                        }
                        consider(TokenMatch(score, SearchMatchKind.PINYIN_INITIALS, "首字母匹配", span))
                    }
                }
            }

            // 2b. Hybrid Hanzi + Pinyin on title (e.g. "mb玻璃", "s电")
            val hybridTitleSpan = CompanionPinyinTable.matchHybridSpan(item.titleProfile, token)
            if (hybridTitleSpan != null) {
                val baseScore = if (hybridTitleSpan.first == 0) 700 else 610
                consider(TokenMatch(baseScore, SearchMatchKind.PINYIN_HYBRID, "拼音匹配", hybridTitleSpan))
            }

            // 2c. Synonym pinyin (initials / full / hybrid)
            for (syn in item.synonyms) {
                var synMatchedScore = 0
                if (isAsciiAlpha) {
                    for (full in syn.profile.fullVariants) {
                        if (full == token) {
                            synMatchedScore = maxOf(synMatchedScore, 700)
                        } else if (full.startsWith(token) && token.length >= 2) {
                            synMatchedScore = maxOf(synMatchedScore, 630)
                        } else if (full.contains(token) && token.length >= 3) {
                            synMatchedScore = maxOf(synMatchedScore, 580)
                        }
                    }
                    for (init in syn.profile.initialsVariants) {
                        if (init == token) {
                            synMatchedScore = maxOf(synMatchedScore, 680)
                        } else if (init.startsWith(token) && token.length >= 2) {
                            synMatchedScore = maxOf(synMatchedScore, 610)
                        } else if (init.contains(token) && token.length >= 2) {
                            synMatchedScore = maxOf(synMatchedScore, 560)
                        }
                    }
                }
                if (synMatchedScore == 0 && CompanionPinyinTable.matchHybridSpan(syn.profile, token) != null) {
                    synMatchedScore = 590
                }
                if (synMatchedScore > 0) {
                    consider(TokenMatch(synMatchedScore, SearchMatchKind.PINYIN_INITIALS, "拼音：${syn.raw}", null))
                }
            }

            // 2d. Subtitle pinyin (require length >= 2 to prevent single-letter spam)
            if (token.length >= 2) {
                if (isAsciiAlpha) {
                    val subHit = item.subtitleProfile.initialsVariants.any { it.contains(token) } ||
                        (token.length >= 3 && item.subtitleProfile.fullVariants.any { it.contains(token) })
                    if (subHit) {
                        consider(TokenMatch(340, SearchMatchKind.PINYIN_INITIALS, "拼音匹配", null))
                    }
                } else if (CompanionPinyinTable.matchHybridSpan(item.subtitleProfile, token) != null) {
                    consider(TokenMatch(340, SearchMatchKind.PINYIN_HYBRID, "拼音匹配", null))
                }
            }
        }

        if (best != null && best!!.score >= 620) return best

        // =====================================================================
        // Layer 3: Plain-language colloquial synonym clusters
        // =====================================================================
        val expandedPeers = expandColloquialCluster(token)
        if (expandedPeers.isNotEmpty()) {
            for (peer in expandedPeers) {
                if (peer == token) continue
                if (item.titleCompact.contains(peer)) {
                    consider(TokenMatch(470, SearchMatchKind.SYNONYM_CLUSTER, "相关：$token", null))
                    break
                }
                if (item.synonyms.any { it.compact.contains(peer) }) {
                    consider(TokenMatch(440, SearchMatchKind.SYNONYM_CLUSTER, "相关：$token", null))
                    break
                }
                if (item.subtitleCompact.contains(peer)) {
                    consider(TokenMatch(350, SearchMatchKind.SYNONYM_CLUSTER, "相关：$token", null))
                }
            }
        }

        if (best != null && best!!.score >= 420) return best

        // =====================================================================
        // Layer 4: 1-Edit Damerau-Levenshtein typo tolerance
        // =====================================================================
        val eligibleForFuzzy = (isAsciiAlpha && token.length >= 3) || (!isAsciiAlpha && token.length >= 2)
        if (eligibleForFuzzy) {
            // Check against title segments & synonyms directly
            for (seg in item.titleSegments) {
                if (seg.length >= 2 && damerauLevenshteinDistance(token, seg) == 1) {
                    consider(TokenMatch(420, SearchMatchKind.FUZZY, "近似：$seg", null))
                }
            }
            for (syn in item.synonyms) {
                if (syn.compact.length >= 2 && damerauLevenshteinDistance(token, syn.compact) == 1) {
                    consider(TokenMatch(390, SearchMatchKind.FUZZY, "近似：${syn.raw}", null))
                }
                if (isAsciiAlpha && token.length >= 4) {
                    for (full in syn.profile.fullVariants) {
                        if (damerauLevenshteinDistance(token, full) == 1) {
                            consider(TokenMatch(360, SearchMatchKind.FUZZY, "容错：${syn.raw}", null))
                        }
                    }
                }
            }
            if (isAsciiAlpha && token.length >= 4) {
                for (full in item.titleProfile.fullVariants) {
                    if (damerauLevenshteinDistance(token, full) == 1) {
                        consider(TokenMatch(380, SearchMatchKind.FUZZY, "容错匹配", null))
                    }
                }
            }
        }

        if (best != null) return best

        // =====================================================================
        // Layer 5: Compact ordered subsequence match (e.g. "头像色" -> "随伙伴头像自动取色")
        // =====================================================================
        if (token.length >= 2 && !isAsciiAlpha) {
            val subseq = matchCompactSubsequence(item.titleCompact, token)
            if (subseq != null) {
                val range = mapCompactRangeToOriginal(item.titleIndexMap, subseq.first, subseq.last)
                val span = subseq.last - subseq.first + 1
                val penalty = (span - token.length) * 18
                val score = (340 - penalty).coerceIn(130, 340)
                consider(TokenMatch(score, SearchMatchKind.SUBSEQUENCE, null, range))
            }
        }

        return best
    }

    private fun indexDocument(doc: SearchDocument<T>): IndexedDoc<T> {
        val (titleCompact, titleMap) = normalizeWithIndexMap(doc.title)
        val titleProfile = CompanionPinyinTable.buildProfile(doc.title)
        val titleSegments = extractSegments(doc.title)
        val (subCompact, _) = normalizeWithIndexMap(doc.subtitle)
        val subProfile = CompanionPinyinTable.buildProfile(doc.subtitle, maxVariants = 4)
        val (grpCompact, _) = normalizeWithIndexMap(doc.groupLabel)
        val indexedSyns = doc.synonyms
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { syn ->
                IndexedSynonym(
                    raw = syn,
                    compact = normalizeCompact(syn),
                    profile = CompanionPinyinTable.buildProfile(syn, maxVariants = 4),
                )
            }
        val internalKeysCompact = doc.internalKeys
            .map(::normalizeCompact)
            .filter { it.isNotEmpty() }
            .distinct()
        return IndexedDoc(
            doc = doc,
            titleCompact = titleCompact,
            titleIndexMap = titleMap,
            titleProfile = titleProfile,
            titleSegments = titleSegments,
            subtitleCompact = subCompact,
            subtitleProfile = subProfile,
            groupCompact = grpCompact,
            synonyms = indexedSyns,
            internalKeysCompact = internalKeysCompact,
        )
    }

    companion object {
        /** Plain-language bidirectional colloquial synonym clusters for zero-jargon discovery. */
        private val COLLOQUIAL_CLUSTERS: List<List<String>> = listOf(
            listOf("耗电", "掉电", "费电", "续航", "发烫", "发热", "省电", "杀后台", "断连", "收不到消息", "后台", "保活", "常驻", "电池", "电量"),
            listOf("毛玻璃", "磨砂", "透明", "半透明", "通透", "换肤", "皮肤", "主题", "配色", "颜色", "深色", "夜间模式", "暗黑", "浅色", "外观", "染色", "色板"),
            listOf("外卖", "美团", "饿了么", "奶茶", "咖啡", "瑞幸", "霸王茶姬", "喜茶", "星巴克", "取餐码", "快递", "菜鸟", "顺丰", "取件码", "高铁", "12306", "机票", "航班", "打车", "滴滴", "导航"),
            listOf("隐身", "不看位置", "关闭定位", "暂停位置", "不想被看到", "隐私", "隐藏应用", "悄悄", "清空位置", "删位置"),
            listOf("扫码", "扫一扫", "二维码", "令牌", "token", "连不上", "断线", "重连", "配对", "换电脑", "换手机", "连接", "诊断", "修复", "局域网", "ip", "地址"),
            listOf("图标", "桌面图标", "换图标", "小组件", "插件", "widget", "桌面卡片", "壁纸", "背景图", "头像"),
            listOf("步数", "计步", "走路", "睡眠", "睡觉", "心率", "心跳", "血压", "跑步", "运动", "健身", "健康"),
            listOf("改名", "昵称", "称呼", "叫什么", "备注", "手记", "日记", "笔记本", "纪念日", "倒数日"),
            listOf("清缓存", "清理", "重置", "恢复默认", "太卡", "更新", "新版本", "版本", "升级", "关于", "开源"),
            listOf("听歌", "音乐", "播客", "小宇宙", "通话", "语音", "视频", "看片", "观影", "电影", "降音", "看书", "读书", "小说", "电子书", "护眼", "翻页", "滚屏", "字号", "排版"),
            listOf("微信", "wx", "qq", "短信", "验证码", "银行", "支付宝", "邮箱", "邮件", "通知", "权限", "白名单"),
            listOf("游戏", "小游戏", "下棋", "棋", "对弈", "桌游", "派对", "娱乐", "开黑", "五子棋", "象棋", "海龟汤", "你画我猜", "真心话"),
            listOf("地图", "纠偏", "偏移", "坐标系", "定位偏移", "室内空间", "双城"),
        )

        private val TERM_TO_CLUSTER_PEERS: Map<String, List<String>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val map = HashMap<String, MutableSet<String>>(256)
            for (cluster in COLLOQUIAL_CLUSTERS) {
                val normalized = cluster.map { normalizeCompact(it) }.filter { it.isNotEmpty() }
                for (term in normalized) {
                    val bucket = map.getOrPut(term) { LinkedHashSet() }
                    bucket.addAll(normalized)
                }
            }
            map.mapValues { it.value.toList() }
        }

        fun expandColloquialCluster(normalizedToken: String): List<String> {
            if (normalizedToken.length < 2) return emptyList()
            return TERM_TO_CLUSTER_PEERS[normalizedToken].orEmpty()
        }

        fun tokenizeQuery(rawQuery: String): List<String> {
            if (rawQuery.isBlank()) return emptyList()
            val parts = rawQuery.trim().split(Regex("[\\s\\u3000]+"))
            return parts.map { normalizeCompact(it) }.filter { it.isNotEmpty() }
        }

        fun normalizeCompact(raw: String): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                val norm = CompanionPinyinTable.normalizeSingleChar(ch)
                if (norm.isLetterOrDigit()) {
                    sb.append(norm)
                }
            }
            return sb.toString()
        }

        private fun normalizeWithIndexMap(raw: String): Pair<String, IntArray> {
            val sb = StringBuilder(raw.length)
            val map = IntArray(raw.length)
            var outLen = 0
            for (i in raw.indices) {
                val norm = CompanionPinyinTable.normalizeSingleChar(raw[i])
                if (norm.isLetterOrDigit()) {
                    sb.append(norm)
                    map[outLen++] = i
                }
            }
            return sb.toString() to map.copyOf(outLen)
        }

        private fun extractSegments(raw: String): List<String> {
            val segs = ArrayList<String>(4)
            val sb = StringBuilder()
            for (ch in raw) {
                val norm = CompanionPinyinTable.normalizeSingleChar(ch)
                if (norm.isLetterOrDigit()) {
                    sb.append(norm)
                } else if (sb.isNotEmpty()) {
                    segs.add(sb.toString())
                    sb.setLength(0)
                }
            }
            if (sb.isNotEmpty()) segs.add(sb.toString())
            return segs
        }

        private fun mapCompactRangeToOriginal(indexMap: IntArray, startCompact: Int, endCompact: Int): IntRange? {
            if (startCompact < 0 || endCompact < startCompact || endCompact >= indexMap.size) return null
            return indexMap[startCompact]..indexMap[endCompact]
        }

        private fun mergeRanges(ranges: List<IntRange>): List<IntRange> {
            if (ranges.size <= 1) return ranges
            val sorted = ranges.sortedBy { it.first }
            val merged = ArrayList<IntRange>(sorted.size)
            var cur = sorted[0]
            for (i in 1 until sorted.size) {
                val next = sorted[i]
                if (next.first <= cur.last + 1) {
                    cur = cur.first..maxOf(cur.last, next.last)
                } else {
                    merged.add(cur)
                    cur = next
                }
            }
            merged.add(cur)
            return merged
        }

        /**
         * Optimal String Alignment (Damerau-Levenshtein) distance with fast early exit when
         * distance exceeds 1. Handles single substitution, insertion, deletion, or adjacent swap
         * (e.g., `maobloi` <-> `maoboli`, `wiif` <-> `wifi`).
         */
        fun damerauLevenshteinDistance(a: String, b: String): Int {
            val n = a.length
            val m = b.length
            if (abs(n - m) > 1) return 2
            if (a == b) return 0
            if (n == 0) return m
            if (m == 0) return n

            // Fast exact 1-edit check (zero 2D array allocation!)
            if (n == m) {
                var firstDiff = -1
                var diffs = 0
                for (i in 0 until n) {
                    if (a[i] != b[i]) {
                        diffs++
                        if (diffs == 1) {
                            firstDiff = i
                        } else if (diffs == 2) {
                            // Check adjacent transposition
                            if (i == firstDiff + 1 && a[firstDiff] == b[i] && a[i] == b[firstDiff]) {
                                // Still valid 1 transposition if rest matches
                            } else {
                                return 2
                            }
                        } else {
                            return 2
                        }
                    }
                }
                return if (diffs <= 2) 1 else 2
            }

            // Length differs by exactly 1: check 1 insertion/deletion
            val shorter = if (n < m) a else b
            val longer = if (n < m) b else a
            var i = 0
            var j = 0
            var skipped = false
            while (i < shorter.length && j < longer.length) {
                if (shorter[i] == longer[j]) {
                    i++
                    j++
                } else {
                    if (skipped) return 2
                    skipped = true
                    j++
                }
            }
            return 1
        }

        /**
         * Finds the tightest ordered subsequence of [query] inside [target].
         * Returns the `start..end` indices in [target] if reasonably compact, or null.
         */
        fun matchCompactSubsequence(target: String, query: String): IntRange? {
            if (query.isEmpty() || target.length < query.length) return null
            val maxSpan = min(target.length, query.length * 4 + 2)
            var bestStart = -1
            var bestEnd = -1
            var bestSpan = Int.MAX_VALUE

            var startPos = target.indexOf(query[0])
            while (startPos >= 0) {
                var t = startPos + 1
                var q = 1
                while (q < query.length && t < target.length) {
                    if (target[t] == query[q]) {
                        q++
                    }
                    t++
                }
                if (q == query.length) {
                    val endPos = t - 1
                    val span = endPos - startPos + 1
                    if (span <= maxSpan && span < bestSpan) {
                        bestSpan = span
                        bestStart = startPos
                        bestEnd = endPos
                    }
                }
                startPos = target.indexOf(query[0], startPos + 1)
            }
            return if (bestStart >= 0) bestStart..bestEnd else null
        }

        private fun isPureAsciiLetters(s: String): Boolean {
            if (s.isEmpty()) return false
            for (ch in s) {
                if (ch !in 'a'..'z') return false
            }
            return true
        }

        private fun containsAsciiLetter(s: String): Boolean {
            for (ch in s) {
                if (ch in 'a'..'z') return true
            }
            return false
        }

        private fun containsHanzi(s: String): Boolean {
            for (ch in s) {
                if (ch.code in 0x4E00..0x9FFF) return true
            }
            return false
        }
    }
}
