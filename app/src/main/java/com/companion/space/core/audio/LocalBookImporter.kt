package com.companion.space.core.audio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.companion.space.core.model.BookChapter
import com.companion.space.core.model.BookFileImporter
import com.companion.space.core.model.ImportedBookContent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local book importer for `.txt` (auto UTF-8 / GB18030 / GBK detection) and `.epub`
 * (pure ZipInputStream parsing container.xml -> OPF spine -> XHTML chapters).
 *
 * ZERO hardcoded demo novels: every book comes strictly from user-selected SAF documents
 * persisted under `filesDir/books/`.
 */
@Singleton
class LocalBookImporter @Inject constructor(
    @ApplicationContext private val context: Context,
) : BookFileImporter {

    override suspend fun importFromUri(uri: Uri): Result<ImportedBookContent> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.readBytes()
            } ?: throw IllegalStateException("无法读取所选电子书文件")

            require(rawBytes.isNotEmpty()) { "电子书文件为空" }
            require(rawBytes.size <= MAX_RAW_BOOK_BYTES) { "电子书文件超过 30MB 限制" }

            val displayName = queryDisplayName(uri) ?: "imported_book.txt"
            val mimeType = context.contentResolver.getType(uri)
                ?: guessMimeType(displayName)

            val parsed = parseBookBytes(displayName, mimeType, rawBytes)
            // Persist a private local copy under filesDir/books/ for instant reload
            persistBookCopy(displayName, rawBytes)
            parsed
        }
    }

    override suspend fun loadSavedBook(localPath: String): Result<ImportedBookContent> = withContext(Dispatchers.IO) {
        runCatching {
            val direct = File(localPath)
            val file = when {
                direct.exists() && direct.isFile -> direct
                else -> File(File(context.filesDir, BOOKS_SUBDIR), sanitizeFileName(File(localPath).name))
            }
            require(file.exists() && file.isFile) { "本地电子书文件不存在：$localPath" }
            val rawBytes = file.readBytes()
            val mimeType = guessMimeType(file.name)
            parseBookBytes(file.name, mimeType, rawBytes)
        }
    }

    fun persistBookCopy(fileName: String, rawBytes: ByteArray): File {
        val booksDir = File(context.filesDir, BOOKS_SUBDIR).apply { mkdirs() }
        val safeName = sanitizeFileName(fileName)
        val outFile = File(booksDir, safeName)
        outFile.writeBytes(rawBytes)
        return outFile
    }

    internal fun parseBookBytes(
        fileName: String,
        mimeType: String,
        rawBytes: ByteArray,
    ): ImportedBookContent {
        val isEpub = fileName.endsWith(".epub", ignoreCase = true) ||
            mimeType.contains("epub", ignoreCase = true) ||
            isZipMagic(rawBytes)

        val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { "未命名书目" }
        return if (isEpub) {
            parseEpub(fallbackTitle, fileName, rawBytes)
        } else {
            parseTxt(fallbackTitle, fileName, rawBytes)
        }
    }

    private fun parseTxt(
        title: String,
        fileName: String,
        rawBytes: ByteArray,
    ): ImportedBookContent {
        val decoded = decodeTextWithCharsetDetection(rawBytes)
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        val lines = decoded.split('\n')
        val chapters = mutableListOf<BookChapter>()
        var currentTitle = "正文"
        val currentParagraphs = mutableListOf<String>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (CHAPTER_HEADING_REGEX.matches(line) && line.length <= 60) {
                if (currentParagraphs.isNotEmpty()) {
                    chapters += BookChapter(currentTitle, currentParagraphs.toList())
                    currentParagraphs.clear()
                }
                currentTitle = line
            } else {
                currentParagraphs += line
            }
        }
        if (currentParagraphs.isNotEmpty()) {
            chapters += BookChapter(currentTitle, currentParagraphs.toList())
        }

        // If a huge file had no chapter headings, split cleanly every 120 paragraphs
        val normalizedChapters = if (chapters.size == 1 && chapters[0].paragraphs.size > 160) {
            chapters[0].paragraphs.chunked(120).mapIndexed { idx, chunk ->
                BookChapter("第 ${idx + 1} 节", chunk)
            }
        } else if (chapters.isEmpty()) {
            listOf(BookChapter("正文", listOf("（该文档暂无可显示的文字内容）")))
        } else {
            chapters
        }

        return ImportedBookContent(
            title = title,
            fileName = fileName,
            mimeType = "text/plain",
            chapters = normalizedChapters,
            rawBytes = rawBytes,
        )
    }

    private fun parseEpub(
        fallbackTitle: String,
        fileName: String,
        rawBytes: ByteArray,
    ): ImportedBookContent {
        val entries = LinkedHashMap<String, ByteArray>()
        var totalUncompressed = 0L

        ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && !name.contains("..")) {
                    val data = zis.readBytes()
                    totalUncompressed += data.size
                    if (totalUncompressed <= MAX_UNCOMPRESSED_EPUB_BYTES) {
                        entries[name] = data
                    }
                }
                zis.closeEntry()
            }
        }

        val containerXml = entries["META-INF/container.xml"]?.toString(StandardCharsets.UTF_8).orEmpty()
        val opfPath = FULL_PATH_REGEX.find(containerXml)?.groupValues?.getOrNull(1)?.trimStart('/')
            ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        val opfDir = opfPath?.substringBeforeLast('/', "")?.let { if (it.isEmpty()) "" else "$it/" }.orEmpty()
        val opfXml = opfPath?.let { entries[it]?.toString(StandardCharsets.UTF_8) }.orEmpty()

        val extractedTitle = DC_TITLE_REGEX.find(opfXml)?.groupValues?.getOrNull(1)
            ?.let { decodeHtmlEntities(it).trim() }
            ?.takeIf { it.isNotBlank() }
            ?: fallbackTitle

        val orderedHtmlPaths = resolveEpubSpinePaths(opfXml, opfDir, entries)
        val chapters = mutableListOf<BookChapter>()

        orderedHtmlPaths.forEachIndexed { index, path ->
            val htmlBytes = entries[path] ?: return@forEachIndexed
            val html = decodeTextWithCharsetDetection(htmlBytes)
            val chapterTitle = HTML_HEADING_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?.let { stripHtmlTags(it).trim() }
                ?.takeIf { it.isNotBlank() }
                ?: HTML_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
                    ?.let { stripHtmlTags(it).trim() }
                    ?.takeIf { it.isNotBlank() }
                ?: "第 ${index + 1} 章"

            val paragraphs = extractParagraphsFromXhtml(html)
            if (paragraphs.isNotEmpty()) {
                chapters += BookChapter(title = chapterTitle, paragraphs = paragraphs)
            }
        }

        val safeChapters = if (chapters.isEmpty()) {
            listOf(BookChapter("正文", listOf("（未能从该 EPUB 中解析出正文段落）")))
        } else {
            chapters
        }

        return ImportedBookContent(
            title = extractedTitle,
            fileName = fileName,
            mimeType = "application/epub+zip",
            chapters = safeChapters,
            rawBytes = rawBytes,
        )
    }

    private fun resolveEpubSpinePaths(
        opfXml: String,
        opfDir: String,
        entries: Map<String, ByteArray>,
    ): List<String> {
        if (opfXml.isBlank()) {
            return entries.keys
                .filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true) }
                .sorted()
        }

        val manifestById = HashMap<String, String>()
        MANIFEST_ITEM_REGEX.findAll(opfXml).forEach { match ->
            val tag = match.value
            val id = ATTR_ID_REGEX.find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            val href = ATTR_HREF_REGEX.find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            manifestById[id] = (opfDir + href).replace("//", "/")
        }

        val spinePaths = mutableListOf<String>()
        SPINE_ITEMREF_REGEX.findAll(opfXml).forEach { match ->
            val idref = match.groupValues.getOrNull(1) ?: return@forEach
            val resolved = manifestById[idref] ?: return@forEach
            if (entries.containsKey(resolved)) {
                spinePaths += resolved
            }
        }

        if (spinePaths.isNotEmpty()) return spinePaths
        return entries.keys
            .filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true) }
            .sorted()
    }

    private fun extractParagraphsFromXhtml(xhtml: String): List<String> {
        val bodyContent = BODY_REGEX.find(xhtml)?.groupValues?.getOrNull(1) ?: xhtml
        val cleaned = bodyContent
            .replace(SCRIPT_STYLE_REGEX, " ")
            .replace(BLOCK_BREAK_REGEX, "\n")
        val plain = stripHtmlTags(cleaned)
        return plain.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun stripHtmlTags(input: String): String =
        decodeHtmlEntities(input.replace(HTML_TAG_REGEX, ""))

    private fun decodeHtmlEntities(input: String): String =
        input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace(NUMERIC_ENTITY_REGEX) { match ->
                val raw = match.groupValues[1]
                val codePoint = if (raw.startsWith("x", true)) {
                    raw.substring(1).toIntOrNull(16)
                } else {
                    raw.toIntOrNull(10)
                }
                if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                    String(Character.toChars(codePoint))
                } else {
                    match.value
                }
            }

    internal fun decodeTextWithCharsetDetection(bytes: ByteArray): String {
        // UTF-8 BOM
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        // UTF-16 BOM
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        }

        // Strict UTF-8 validation first
        val strictUtf8 = runCatching {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        if (strictUtf8 != null) return strictUtf8

        // Fallback to GB18030 / GBK (extremely common for Chinese .txt novels)
        val gbkCharset = runCatching { Charset.forName("GB18030") }.getOrNull()
            ?: runCatching { Charset.forName("GBK") }.getOrNull()
            ?: StandardCharsets.UTF_8
        return String(bytes, gbkCharset)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun guessMimeType(fileName: String): String =
        if (fileName.lowercase(Locale.ROOT).endsWith(".epub")) "application/epub+zip" else "text/plain"

    private fun isZipMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("""[\\/:*?"<>|]"""), "_").take(100).ifBlank { "book_${System.currentTimeMillis()}.txt" }

    companion object {
        const val BOOKS_SUBDIR = "books"
        private const val MAX_RAW_BOOK_BYTES = 30 * 1024 * 1024
        private const val MAX_UNCOMPRESSED_EPUB_BYTES = 40L * 1024L * 1024L

        private val CHAPTER_HEADING_REGEX = Regex(
            """^(第[零一二三四五六七八九十百千万两0-9]+[章节回卷集部篇].*|Chapter\s+\d+.*|序章.*|尾声.*|番外.*)$""",
            RegexOption.IGNORE_CASE,
        )
        private val FULL_PATH_REGEX = Regex("""full-path\s*=\s*["']([^"']+)["']""")
        private val DC_TITLE_REGEX = Regex("""<dc:title[^>]*>(.*?)</dc:title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val MANIFEST_ITEM_REGEX = Regex("""<item\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val ATTR_ID_REGEX = Regex("""\bid\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val ATTR_HREF_REGEX = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val SPINE_ITEMREF_REGEX = Regex("""<itemref\b[^>]*\bidref\s*=\s*["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
        private val BODY_REGEX = Regex("""<body[^>]*>(.*?)</body>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val SCRIPT_STYLE_REGEX = Regex("""<(script|style)[^>]*>.*?</\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val BLOCK_BREAK_REGEX = Regex("""</?(p|div|br|h[1-6]|li|blockquote)\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val HTML_HEADING_REGEX = Regex("""<h[1-3][^>]*>(.*?)</h[1-3]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val HTML_TITLE_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val NUMERIC_ENTITY_REGEX = Regex("""&#([xX][0-9a-fA-F]+|\d+);""")
    }
}
