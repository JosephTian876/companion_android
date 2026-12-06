package com.companion.space.core.signals

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt

/**
 * 3-Tier Safe Notification Payload Extractor:
 * - Tier 1: Android 16 `Notification.ProgressStyle` (`EXTRA_SHORT_CRITICAL_TEXT`,
 *   `android.progressSegments`, `EXTRA_PROGRESS`)
 * - Tier 2A: Xiaomi HyperOS `miui.focus.param` JSON (`param_v2` safe `runCatching` parse,
 *   clean Apache-2.0/MIT compatible data model)
 * - Tier 2B: vivo SuperX `notification.superx.*` extras
 * - Tier 3: Standard `Notification.extras` (`TITLE`/`TEXT`/`BIG_TEXT`/`SUB_TEXT`/`TEXT_LINES`/`chronometer`)
 *
 * Strictly zero hidden-API reflection (`RemoteViews.mActions`) and zero `RemoteViews.apply()`.
 */
object TieredPayloadExtractor {

    private const val MAX_FOCUS_JSON_LENGTH = 16_384
    private const val MAX_JSON_DEPTH = 6

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val PLACEHOLDER_PATTERNS = listOf(
        "正在导航",
        "正在后台运行",
        "正在运行",
        "点击查看详情",
        "点击返回",
        "is running",
        "tap to return",
    )

    fun extract(
        input: RawNotificationInput,
        nowMs: Long = System.currentTimeMillis(),
    ): TieredExtractedNotification {
        val chronometerRemainingMin = computeChronometerRemainingMinutes(input, nowMs)
        val stdProgressPercent = computeProgressPercent(input.progress, input.progressMax)

        // Tier 1: Android 16 Notification.ProgressStyle public extras
        val isTier1 = input.hasProgressSegments ||
            input.shortCriticalText.isNotBlank() ||
            input.detectedExtrasKeys.any {
                it == RawNotificationInput.KEY_PROGRESS_SEGMENTS ||
                    it == RawNotificationInput.KEY_PROGRESS_POINTS ||
                    it == RawNotificationInput.KEY_SHORT_CRITICAL_TEXT
            }
        if (isTier1) {
            val stdLines = buildStandardLines(input)
            val title = input.title.ifBlank { input.shortCriticalText }
            val text = pickPrimaryStandardText(input).ifBlank { input.shortCriticalText }
            val combined = buildCombined(
                listOf(input.shortCriticalText, title, text) + stdLines,
            )
            return TieredExtractedNotification(
                input = input,
                tier = ExtractionTier.TIER1_A16_PROGRESS,
                primaryTitle = title,
                primaryText = text,
                extraLines = stdLines,
                combinedText = combined,
                progressPercent = stdProgressPercent,
                shortCriticalText = input.shortCriticalText,
                chronometerRemainingMinutes = chronometerRemainingMin,
                hasCustomRemoteViewsFallback = false,
                detectedExtrasKeys = input.detectedExtrasKeys,
            )
        }

        // Tier 2A: Xiaomi HyperOS `miui.focus.param` JSON (100% safe `runCatching` parse)
        val focusJsonRaw = input.miuiFocusParamJson ?: input.miuiFocusCustomJson
        if (!focusJsonRaw.isNullOrBlank()) {
            val parsedFocus = parseHyperOsFocusJson(focusJsonRaw)
            if (parsedFocus != null && parsedFocus.hasReadableContent) {
                val title = parsedFocus.title.ifBlank { input.title }
                val text = parsedFocus.text.ifBlank { pickPrimaryStandardText(input) }
                val lines = (parsedFocus.extraLines + buildStandardLines(input)).distinct()
                val combined = buildCombined(listOf(title, text) + lines)
                return TieredExtractedNotification(
                    input = input,
                    tier = ExtractionTier.TIER2_HYPEROS_FOCUS,
                    primaryTitle = title,
                    primaryText = text,
                    extraLines = lines,
                    combinedText = combined,
                    businessHint = parsedFocus.business,
                    progressPercent = parsedFocus.progressPercent ?: stdProgressPercent,
                    shortCriticalText = parsedFocus.ticker.ifBlank { input.shortCriticalText },
                    chronometerRemainingMinutes = chronometerRemainingMin,
                    hasCustomRemoteViewsFallback = false,
                    detectedExtrasKeys = input.detectedExtrasKeys,
                )
            }
        }

        // Tier 2B: vivo SuperX `notification.superx.*` extras
        if (input.vivoSuperXExtras.isNotEmpty()) {
            val parsedSuperX = parseVivoSuperX(input.vivoSuperXExtras)
            if (parsedSuperX != null && parsedSuperX.hasReadableContent) {
                val title = parsedSuperX.title.ifBlank { input.title }
                val text = parsedSuperX.text.ifBlank { pickPrimaryStandardText(input) }
                val lines = (parsedSuperX.extraLines + buildStandardLines(input)).distinct()
                val combined = buildCombined(listOf(title, text) + lines)
                return TieredExtractedNotification(
                    input = input,
                    tier = ExtractionTier.TIER2_VIVO_SUPERX,
                    primaryTitle = title,
                    primaryText = text,
                    extraLines = lines,
                    combinedText = combined,
                    businessHint = parsedSuperX.scene,
                    progressPercent = parsedSuperX.progressPercent ?: stdProgressPercent,
                    shortCriticalText = input.shortCriticalText,
                    chronometerRemainingMinutes = chronometerRemainingMin,
                    hasCustomRemoteViewsFallback = false,
                    detectedExtrasKeys = input.detectedExtrasKeys,
                )
            }
        }

        // Tier 3: Standard Notification.extras (plus transparent RemoteViews placeholder detection)
        val stdLines = buildStandardLines(input)
        val title = input.title
        val text = pickPrimaryStandardText(input)
        val combined = buildCombined(listOf(title, text) + stdLines)
        val isPlaceholderRemoteViews = input.hasCustomRemoteViews && (
            combined.isBlank() ||
                (combined.length <= 24 && PLACEHOLDER_PATTERNS.any { combined.contains(it, ignoreCase = true) })
            )
        return TieredExtractedNotification(
            input = input,
            tier = if (isPlaceholderRemoteViews) {
                ExtractionTier.REMOTE_VIEWS_FALLBACK
            } else {
                ExtractionTier.TIER3_STANDARD_EXTRAS
            },
            primaryTitle = title,
            primaryText = text,
            extraLines = stdLines,
            combinedText = combined,
            progressPercent = stdProgressPercent,
            shortCriticalText = input.shortCriticalText,
            chronometerRemainingMinutes = chronometerRemainingMin,
            hasCustomRemoteViewsFallback = isPlaceholderRemoteViews,
            detectedExtrasKeys = input.detectedExtrasKeys,
        )
    }

    internal data class ParsedHyperOsFocus(
        val business: String = "",
        val ticker: String = "",
        val title: String = "",
        val text: String = "",
        val extraLines: List<String> = emptyList(),
        val progressPercent: Int? = null,
    ) {
        val hasReadableContent: Boolean
            get() = title.isNotBlank() || text.isNotBlank() || extraLines.isNotEmpty() || ticker.isNotBlank()
    }

    internal fun parseHyperOsFocusJson(rawJson: String): ParsedHyperOsFocus? {
        if (rawJson.length > MAX_FOCUS_JSON_LENGTH) return null
        return runCatching {
            val root = lenientJson.parseToJsonElement(rawJson) as? JsonObject ?: return null
            val v2 = (root["param_v2"] as? JsonObject) ?: root

            val business = v2.str("business").ifBlank { root.str("business") }
            val ticker = v2.str("ticker").ifBlank { v2.str("aodTitle") }

            val baseInfo = v2["baseInfo"] as? JsonObject
            val highlightInfo = v2["highlightInfo"] as? JsonObject
            val hintInfo = v2["hintInfo"] as? JsonObject
            val chatInfo = v2["chatInfo"] as? JsonObject
            val progressInfo = v2["progressInfo"] as? JsonObject
            val island = v2["param_island"] as? JsonObject

            val candidatesTitle = listOf(
                baseInfo?.str("title").orEmpty(),
                chatInfo?.str("title").orEmpty(),
                hintInfo?.str("title").orEmpty(),
                highlightInfo?.str("title").orEmpty(),
                ticker,
            ).filter { it.isNotBlank() }

            val candidatesText = buildList {
                baseInfo?.str("content")?.takeIf { it.isNotBlank() }?.let(::add)
                baseInfo?.str("subTitle")?.takeIf { it.isNotBlank() }?.let(::add)
                baseInfo?.str("extraTitle")?.takeIf { it.isNotBlank() }?.let(::add)
                highlightInfo?.str("text")?.takeIf { it.isNotBlank() }?.let(::add)
                highlightInfo?.str("subContent")?.takeIf { it.isNotBlank() }?.let(::add)
                hintInfo?.str("content")?.takeIf { it.isNotBlank() }?.let(::add)
                chatInfo?.str("content")?.takeIf { it.isNotBlank() }?.let(::add)
                if (island != null) {
                    collectIslandTexts(island, depth = 0, out = this)
                }
                if (ticker.isNotBlank()) add(ticker)
            }.distinct()

            val progress = progressInfo?.int("progress")?.coerceIn(0, 100)
                ?: v2.int("progress")?.coerceIn(0, 100)

            val primaryTitle = candidatesTitle.firstOrNull().orEmpty()
            val primaryText = candidatesText.firstOrNull { it != primaryTitle }
                ?: candidatesText.firstOrNull().orEmpty()
            val extras = (candidatesTitle + candidatesText).distinct()

            ParsedHyperOsFocus(
                business = business,
                ticker = ticker,
                title = primaryTitle,
                text = primaryText,
                extraLines = extras,
                progressPercent = progress,
            )
        }.getOrNull()
    }

    private fun collectIslandTexts(
        element: JsonElement,
        depth: Int,
        out: MutableList<String>,
    ) {
        if (depth > MAX_JSON_DEPTH || out.size >= 16) return
        when (element) {
            is JsonObject -> {
                val textKeys = setOf("title", "content", "frontTitle", "subTitle", "text", "narrowFont", "extraTitle")
                for ((k, v) in element) {
                    if (k in textKeys && v is JsonPrimitive && v.isString) {
                        val cleaned = v.contentOrNull?.trim().orEmpty()
                        if (cleaned.isNotBlank() && cleaned.length <= 120) {
                            out += cleaned
                        }
                    } else if (v is JsonObject || v is JsonArray) {
                        collectIslandTexts(v, depth + 1, out)
                    }
                }
            }
            is JsonArray -> {
                element.take(8).forEach { child ->
                    collectIslandTexts(child, depth + 1, out)
                }
            }
            else -> Unit
        }
    }

    internal data class ParsedVivoSuperX(
        val scene: String = "",
        val title: String = "",
        val text: String = "",
        val extraLines: List<String> = emptyList(),
        val progressPercent: Int? = null,
    ) {
        val hasReadableContent: Boolean
            get() = title.isNotBlank() || text.isNotBlank() || extraLines.isNotEmpty()
    }

    internal fun parseVivoSuperX(extras: Map<String, String>): ParsedVivoSuperX? {
        if (extras.isEmpty()) return null
        val lowerMap = extras.entries.associate { it.key.lowercase() to it.value.trim() }
        val scene = lowerMap["notification.superx.scene"]
            ?: lowerMap["notification.superx.template"]
            ?: lowerMap["notification.superx.operation"]
            ?: ""

        val directTitle = lowerMap["notification.superx.title"].orEmpty()
        val directContent = lowerMap["notification.superx.content"].orEmpty()
        val directSub = lowerMap["notification.superx.subtitle"].orEmpty()
        val directProgress = lowerMap["notification.superx.progress"]?.toIntOrNull()?.coerceIn(0, 100)

        val jsonLines = mutableListOf<String>()
        var jsonProgress: Int? = null
        val rawParam = lowerMap["notification.superx.param"]
            ?: lowerMap["notification.superx.infos"]
            ?: lowerMap["notification.superx.capsule"]
        if (!rawParam.isNullOrBlank() && rawParam.length <= MAX_FOCUS_JSON_LENGTH) {
            runCatching {
                val elem = lenientJson.parseToJsonElement(rawParam)
                collectIslandTexts(elem, depth = 0, out = jsonLines)
                if (elem is JsonObject) {
                    jsonProgress = elem.int("progress")?.coerceIn(0, 100)
                }
            }
        }

        val allLines = (listOf(directTitle, directContent, directSub) + jsonLines)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val title = directTitle.ifBlank { allLines.firstOrNull().orEmpty() }
        val text = directContent.ifBlank {
            allLines.firstOrNull { it != title }.orEmpty()
        }
        return ParsedVivoSuperX(
            scene = scene,
            title = title,
            text = text,
            extraLines = allLines,
            progressPercent = directProgress ?: jsonProgress,
        )
    }

    private fun buildStandardLines(input: RawNotificationInput): List<String> =
        (listOf(input.title, input.bigText, input.text, input.subText, input.infoText, input.summaryText) +
            input.textLines)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

    private fun pickPrimaryStandardText(input: RawNotificationInput): String =
        when {
            input.bigText.isNotBlank() -> input.bigText
            input.text.isNotBlank() -> input.text
            input.subText.isNotBlank() -> input.subText
            input.textLines.isNotEmpty() -> input.textLines.joinToString(" · ")
            else -> input.summaryText.ifBlank { input.infoText }
        }

    private fun buildCombined(parts: List<String>): String =
        parts.map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" | ")

    private fun computeProgressPercent(progress: Int?, max: Int?): Int? {
        if (progress == null || max == null || max <= 0) return null
        return ((progress.toDouble() / max.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
    }

    private fun computeChronometerRemainingMinutes(
        input: RawNotificationInput,
        nowMs: Long,
    ): Int? {
        if (!input.showChronometer || !input.chronometerCountDown || input.whenMs <= 0L) return null
        val diffMs = input.whenMs - nowMs
        if (diffMs <= 0L) return 0
        return ((diffMs + 30_000L) / 60_000L).toInt().coerceIn(0, 720)
    }

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty() }.getOrDefault("")

    private fun JsonObject.int(key: String): Int? =
        runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()
}
