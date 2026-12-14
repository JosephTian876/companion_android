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
import java.io.ByteArrayOutputStream
import java.io.InputStream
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
                stream.readBounded(MAX_RAW_BOOK_BYTES)
            } ?: throw IllegalStateException("无法读取所选电子书文件")

            require(rawBytes.isNotEmpty()) { "电子书文件为空" }
            require(rawBytes.size <= MAX_RAW_BOOK_BYTES) { "电子书文件超过 30MB 限制" }

            val displayName = queryDisplayName(uri) ?: "imported_book.txt"
            val mimeType = context.contentResolver.getType(uri)
                ?: guessMimeType(displayName)

            parseBookBytes(displayName, mimeType, rawBytes)
        }
    }

    override suspend fun loadSavedBook(localPath: String): Result<ImportedBookContent> = withContext(Dispatchers.IO) {
        val name = File(localPath).name
        readOriginal(localPath).mapCatching { parseBookBytes(name, guessMimeType(name), it) }
    }

    override suspend fun readOriginal(localPath: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(localPath).canonicalFile
            require(file.isFile && file.toPath().startsWith(context.filesDir.canonicalFile.toPath())) {
                "本机书源已移动或不可读取"
            }
            file.inputStream().use { it.readBounded(MAX_RAW_BOOK_BYTES) }
        }
    }

    private fun InputStream.readBounded(limit: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(limit, DEFAULT_BUFFER_SIZE))
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = 0
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            count += n
            require(count <= limit) { "文档内容超出读取上限" }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    internal fun parseBookBytes(
        fileName: String,
        mimeType: String,
        rawBytes: ByteArray,
    ): ImportedBookContent {
        val isEpub = fileName.endsWith(".epub", ignoreCase = true) ||
            mimeType.contains("epub", ignoreCase = true) ||
            isZipMagic(rawBytes)

        require(rawBytes.size in 1..MAX_RAW_BOOK_BYTES) { "请使用不超过 30 MB 的文本或 EPUB 文件" }
        val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { "未命名书目" }
        return if (isEpub) {
            require(isZipMagic(rawBytes)) { "这不是有效的 EPUB 文件" }
            parseEpub(fallbackTitle, fileName, rawBytes)
        } else {
            val type = mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
            require(type == "text/plain" || type == "application/octet-stream" || type.isBlank()) {
                "请选择纯文本或 EPUB 电子书"
            }
            require(!(rawBytes.size >= 5 && String(rawBytes, 0, 5, StandardCharsets.US_ASCII) == "%PDF-")) {
                "暂不支持 PDF，请选择纯文本或 EPUB 电子书"
            }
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

        require(decoded.isNotBlank() && decoded.none {
            it == '\uFFFD' || (it.isISOControl() && !it.isWhitespace())
        }) { "未能识别有效的文本正文，请检查文件格式或编码" }
        val lines = decoded.lineSequence()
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
            throw IllegalArgumentException("文档中没有可阅读的正文")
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
        var remaining = MAX_UNCOMPRESSED_EPUB_BYTES.toInt()
        var count = 0
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                require(++count <= 4096) { "电子书章节与资源数量超出上限" }
                val name = entry.name.replace('\\', '/').trimStart('/')
                val text = !entry.isDirectory && name.substringAfterLast('.').lowercase(Locale.ROOT) in TEXT_EXTENSIONS
                val output = if (text) ByteArrayOutputStream() else null
                while (true) {
                    val n = zis.read(buffer)
                    if (n == -1) break
                    remaining -= n
                    require(remaining >= 0) { "电子书解压内容超过 40 MB" }
                    output?.write(buffer, 0, n)
                }
                if (output != null) {
                    require(name !in entries && ".." !in name.split('/')) { "电子书目录中有重复或无效的路径" }
                    entries[name] = output.toByteArray()
                }
                zis.closeEntry()
            }
        }

        val containerXml = entries["META-INF/container.xml"]?.toString(StandardCharsets.UTF_8).orEmpty()
        val opfPath = FULL_PATH_REGEX.find(containerXml)?.groupValues?.getOrNull(1)?.trimStart('/')
            ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        val opfDir = opfPath?.substringBeforeLast('/', "")?.let { if (it.isEmpty()) "" else "$it/" }.orEmpty()
        val opfXml = opfPath?.let { entries[it]?.toString(StandardCharsets.UTF_8) }.orEmpty()

        require(opfXml.isNotBlank()) { "缺少 EPUB 书籍目录" }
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

        require(chapters.isNotEmpty()) { "没有找到可阅读的 EPUB 正文" }

        return ImportedBookContent(
            title = extractedTitle,
            fileName = fileName,
            mimeType = "application/epub+zip",
            chapters = chapters,
            rawBytes = rawBytes,
        )
    }

    private fun resolveEpubSpinePaths(
        opfXml: String,
        opfDir: String,
        entries: Map<String, ByteArray>,
    ): List<String> {
        val manifestById = HashMap<String, String>()
        MANIFEST_ITEM_REGEX.findAll(opfXml).forEach { match ->
            val tag = match.value
            val id = ATTR_ID_REGEX.find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            val href = ATTR_HREF_REGEX.find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            val path = java.net.URI("/$opfDir").resolve(href.substringBefore('#')).normalize().path
            if (!path.isNullOrBlank()) manifestById[id] = path.trimStart('/')
        }

        val spinePaths = mutableListOf<String>()
        SPINE_ITEMREF_REGEX.findAll(opfXml).forEach { match ->
            val idref = match.groupValues.getOrNull(1) ?: return@forEach
            val resolved = manifestById[idref]
            require(resolved != null && resolved in entries) { "EPUB 目录中的章节文件缺失" }
            spinePaths += resolved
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

    companion object {
        const val BOOKS_SUBDIR = "books"
        private val TEXT_EXTENSIONS = setOf("xml", "opf", "xhtml", "html", "htm")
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
