package com.companion.space.core.network

/**
 * Shared text sanitizer for Together Voice/Video Call, Watch Together, and Read Together.
 * Strips `<pc_tts>...</pc_tts>`, `<pc-tts>...</pc-tts>`, `<tts>...</tts>` XML tags
 * and filters known internal server placeholder notices before displaying captions or bubbles.
 */
object TogetherTextSanitizer {

    private val TTS_BLOCK_REGEX = Regex(
        """<\s*(?:pc[_-]?tts|tts)\b[^>]*>.*?<\s*/\s*(?:pc[_-]?tts|tts)\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val STRAY_TTS_TAG_REGEX = Regex(
        """<\s*/?\s*(?:pc[_-]?tts|tts)\b[^>]*>""",
        RegexOption.IGNORE_CASE,
    )

    private val PLACEHOLDER_PHRASES = listOf(
        "主动承接占位",
        "下一条是bot主动发出的内容",
        "用户还没发来新消息",
    )

    /**
     * Cleans a complete message or subtitle for user display.
     * Returns empty string when the text is purely a hidden TTS tag or server placeholder.
     */
    fun cleanForDisplay(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val withoutBlocks = TTS_BLOCK_REGEX.replace(raw, "")
        val withoutStray = STRAY_TTS_TAG_REGEX.replace(withoutBlocks, "")
        val collapsed = withoutStray
            .replace(Regex("""[ \t]{2,}"""), " ")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        if (collapsed.isEmpty()) return ""
        if (PLACEHOLDER_PHRASES.any { collapsed.contains(it, ignoreCase = true) }) {
            return ""
        }
        return collapsed
    }

    /**
     * Cleans a streaming delta chunk while preserving internal spacing between tokens.
     */
    fun cleanStreamBuffer(accumulated: String): String {
        if (accumulated.isBlank()) return ""
        // Strip complete tags and hide any trailing unclosed <pc_tts... / <tts... fragment while streaming
        var cleaned = TTS_BLOCK_REGEX.replace(accumulated, "")
        cleaned = STRAY_TTS_TAG_REGEX.replace(cleaned, "")
        val openIdx = cleaned.lastIndexOf('<')
        if (openIdx >= 0) {
            val tail = cleaned.substring(openIdx).lowercase()
            if (tail.startsWith("<pc") || tail.startsWith("<tts") || tail.startsWith("</pc") || tail.startsWith("</tts")) {
                cleaned = cleaned.substring(0, openIdx)
            }
        }
        val trimmed = cleaned.trim()
        if (trimmed.isEmpty()) return ""
        if (PLACEHOLDER_PHRASES.any { trimmed.contains(it, ignoreCase = true) }) {
            return ""
        }
        return trimmed
    }
}
