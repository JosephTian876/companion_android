package com.companion.space.core.network

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class ServerNovelBook(
    val id: String,
    val title: String,
    val author: String = "",
    val chapterCount: Int = 0,
)

data class ServerNovelTocItem(
    val index: Int,
    val title: String,
)

data class ServerNovelChapterData(
    val book: ServerNovelBook,
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphs: List<String>,
    val chapters: List<ServerNovelTocItem>,
    val paragraphIndex: Int = 0,
    val navigationSequence: Int? = null,
)

data class ServerNovelProgressState(
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val bookId: String = "",
    val progressSequence: Int? = null,
)

/**
 * Pure parser for Together Novel WebSocket inbound frames:
 * - `novel_library`: `{books:[{id, title, author, chapter_count}]}`
 * - `novel_chapter`: `{book:{...}, chapter:{title, chapter_index, paragraphs:[...]}, chapters:[{index,title}], state:{chapter_index, paragraph_index}}`
 * - `novel_state`: `{state:{chapter_index, paragraph_index}}`
 */
object NovelProtocolParser {

    fun parseLibrary(payload: JsonObject): List<ServerNovelBook> {
        val dataObj = (payload["data"] as? JsonObject) ?: payload
        val booksArr = (dataObj["books"] as? JsonArray)
            ?: (payload["books"] as? JsonArray)
            ?: return emptyList()
        return booksArr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: obj.str("book_id") ?: return@mapNotNull null
            val title = obj.str("title") ?: obj.str("name") ?: id
            val author = obj.str("author").orEmpty()
            val count = obj.intVal("chapter_count") ?: obj.intVal("chapters_count") ?: 0
            ServerNovelBook(
                id = id,
                title = title,
                author = author,
                chapterCount = count.coerceAtLeast(0),
            )
        }
    }

    fun parseChapter(payload: JsonObject): ServerNovelChapterData? {
        val dataObj = (payload["data"] as? JsonObject) ?: payload
        val bookObj = (dataObj["book"] as? JsonObject) ?: (payload["book"] as? JsonObject)
        val chapterObj = (dataObj["chapter"] as? JsonObject) ?: (payload["chapter"] as? JsonObject) ?: return null
        val stateObj = (dataObj["state"] as? JsonObject) ?: (payload["state"] as? JsonObject)

        val bookId = bookObj?.str("id") ?: dataObj.str("book_id") ?: ""
        val bookTitle = bookObj?.str("title") ?: dataObj.str("book_title") ?: "共读书目"
        val bookAuthor = bookObj?.str("author").orEmpty()

        val chapterIdx = chapterObj.intVal("chapter_index")
            ?: chapterObj.intVal("index")
            ?: stateObj?.intVal("chapter_index")
            ?: 0
        val chapterTitle = chapterObj.str("title") ?: "第 ${chapterIdx + 1} 章"

        val paragraphsArr = chapterObj["paragraphs"] as? JsonArray
        val paragraphs = paragraphsArr?.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull?.takeIf { it.isNotBlank() }
                is JsonObject -> item.str("text") ?: item.str("content")
                else -> null
            }
        }.orEmpty()

        val chaptersArr = (dataObj["chapters"] as? JsonArray) ?: (payload["chapters"] as? JsonArray)
        val toc = chaptersArr?.mapIndexedNotNull { idx, elem ->
            when (elem) {
                is JsonObject -> {
                    val cIdx = elem.intVal("index") ?: elem.intVal("chapter_index") ?: idx
                    val cTitle = elem.str("title") ?: "第 ${cIdx + 1} 章"
                    ServerNovelTocItem(index = cIdx, title = cTitle)
                }
                is JsonPrimitive -> {
                    val cTitle = elem.contentOrNull ?: "第 ${idx + 1} 章"
                    ServerNovelTocItem(index = idx, title = cTitle)
                }
                else -> null
            }
        }.orEmpty()

        val paraIdx = stateObj?.intVal("paragraph_index") ?: 0
        val book = ServerNovelBook(
            id = bookId,
            title = bookTitle,
            author = bookAuthor,
            chapterCount = toc.size.coerceAtLeast(bookObj?.intVal("chapter_count") ?: 0),
        )
        return ServerNovelChapterData(
            book = book,
            chapterIndex = chapterIdx.coerceAtLeast(0),
            chapterTitle = chapterTitle,
            paragraphs = paragraphs,
            chapters = toc,
            paragraphIndex = paraIdx.coerceAtLeast(0),
            navigationSequence = stateObj?.intVal("navigation_sequence")
                ?: dataObj.intVal("navigation_sequence") ?: payload.intVal("navigation_sequence"),
        )
    }

    fun parseState(payload: JsonObject): ServerNovelProgressState? {
        val dataObj = (payload["data"] as? JsonObject) ?: payload
        val stateObj = (dataObj["state"] as? JsonObject) ?: (payload["state"] as? JsonObject) ?: dataObj
        val cIdx = stateObj.intVal("chapter_index") ?: return null
        val pIdx = stateObj.intVal("paragraph_index") ?: 0
        return ServerNovelProgressState(
            chapterIndex = cIdx.coerceAtLeast(0),
            paragraphIndex = pIdx.coerceAtLeast(0),
            bookId = stateObj.str("book_id") ?: dataObj.str("book_id").orEmpty(),
            progressSequence = stateObj.intVal("progress_sequence") ?: dataObj.intVal("progress_sequence"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.intVal(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
}
