package com.companion.space.feature.together

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.model.BookFileImporter
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.ImportedBookContent
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ReaderFontChoice
import com.companion.space.core.model.ReaderLineSpacing
import com.companion.space.core.model.ReaderPaperTheme
import com.companion.space.core.network.NovelProtocolParser
import com.companion.space.core.network.ServerNovelBook
import com.companion.space.core.network.ServerNovelChapterData
import com.companion.space.core.network.ServerNovelTocItem
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.network.TogetherTextSanitizer
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

enum class BookshelfTab(val label: String) {
    CLOUD("云端书架"),
    LOCAL("本机导入"),
}

data class ReaderChatMessage(
    val id: Long,
    val fromCompanion: Boolean,
    val text: String,
    val quotedParagraph: String? = null,
    val quotedParagraphIndex: Int? = null,
)

data class ReadTogetherUiState(
    val roleName: String = "伙伴",
    val shelfTab: BookshelfTab = BookshelfTab.CLOUD,
    val searchQuery: String = "",
    val serverBooks: List<ServerNovelBook> = emptyList(),
    val localBooks: List<LocalBookRecord> = emptyList(),
    val isWsConnected: Boolean = false,
    val isConnectingRoom: Boolean = false,
    val reconnectingInSeconds: Int? = null,
    // Active reader (either cloud server book OR local imported book)
    val activeServerBook: ServerNovelBook? = null,
    val activeServerChapter: ServerNovelChapterData? = null,
    val activeLocalBook: LocalBookRecord? = null,
    val activeLocalContent: ImportedBookContent? = null,
    val chapterIndex: Int = 0,
    val paragraphIndex: Int = 0,
    val jumpToParagraphTarget: Int? = null,
    // Reader typography & visual polish (persisted)
    val fontSizeSp: Float = 17f,
    val lineSpacing: ReaderLineSpacing = ReaderLineSpacing.COMFORTABLE,
    val fontChoice: ReaderFontChoice = ReaderFontChoice.SYSTEM,
    val paperTheme: ReaderPaperTheme = ReaderPaperTheme.XUAN_PAPER,
    val eyeCareFilter: Boolean = false,
    val autoScrollEnabled: Boolean = false,
    val volumeKeyPageTurn: Boolean = false,
    // Spoiler-free co-reading chat drawer
    val quotedParagraph: String? = null,
    val quotedParagraphIndex: Int? = null,
    val chatMessages: List<ReaderChatMessage> = emptyList(),
    val streamingReply: String = "",
    val isSendingChat: Boolean = false,
    val isImporting: Boolean = false,
    val isSyncingBook: Boolean = false,
    val statusMessage: String? = null,
) {
    val isReaderOpen: Boolean
        get() = activeServerChapter != null || activeLocalContent != null

    val activeBookTitle: String
        get() = activeServerBook?.title ?: activeLocalBook?.title ?: "一起读书架"

    val activeChapterTitle: String
        get() = activeServerChapter?.chapterTitle
            ?: activeLocalContent?.chapters?.getOrNull(chapterIndex)?.title
            ?: ""

    val activeParagraphs: List<String>
        get() = activeServerChapter?.paragraphs
            ?: activeLocalContent?.chapters?.getOrNull(chapterIndex)?.paragraphs
            ?: emptyList()

    val activeToc: List<ServerNovelTocItem>
        get() = activeServerChapter?.chapters
            ?: activeLocalContent?.chapters?.mapIndexed { idx, ch ->
                ServerNovelTocItem(index = idx, title = ch.title.ifBlank { "第 ${idx + 1} 章" })
            }
            ?: emptyList()

    val filteredServerBooks: List<ServerNovelBook>
        get() {
            val q = searchQuery.trim()
            if (q.isEmpty()) return serverBooks
            return serverBooks.filter {
                it.title.contains(q, ignoreCase = true) || it.author.contains(q, ignoreCase = true)
            }
        }
}

private data class ReadInternalState(
    val shelfTab: BookshelfTab = BookshelfTab.CLOUD,
    val searchQuery: String = "",
    val serverBooks: List<ServerNovelBook> = emptyList(),
    val isWsConnected: Boolean = false,
    val isConnectingRoom: Boolean = false,
    val reconnectingInSeconds: Int? = null,
    val activeServerBook: ServerNovelBook? = null,
    val activeServerChapter: ServerNovelChapterData? = null,
    val activeLocalBook: LocalBookRecord? = null,
    val activeLocalContent: ImportedBookContent? = null,
    val chapterIndex: Int = 0,
    val paragraphIndex: Int = 0,
    val jumpToParagraphTarget: Int? = null,
    val quotedParagraph: String? = null,
    val quotedParagraphIndex: Int? = null,
    val chatMessages: List<ReaderChatMessage> = emptyList(),
    val streamingReply: String = "",
    val isSendingChat: Boolean = false,
    val isImporting: Boolean = false,
    val isSyncingBook: Boolean = false,
    val statusMessage: String? = null,
)

@HiltViewModel
class ReadTogetherViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val bookFileImporter: BookFileImporter,
    private val togetherRepository: TogetherRepository,
    private val companionRepository: CompanionRepository,
    private val authRepository: AuthRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val togetherSocketClient: TogetherSocketClient,
    private val hapticEngine: HapticFeedbackEngine,
) : ViewModel() {

    private val internal = MutableStateFlow(ReadInternalState())
    private val navSeq = AtomicInteger(0)
    private val progressSeq = AtomicInteger(0)
    private val msgIdSeq = AtomicLong(1L)
    private val streamingBuffer = StringBuilder()

    private var wsSessionActive = false
    private var wsInitialized = false
    private var activeRoomUrl: String? = null
    private var reconnectAttempt = 0
    private var wsFramesJob: Job? = null
    private var wsConnJob: Job? = null
    private var wsDisconnectJob: Job? = null
    private var wsPingJob: Job? = null
    private var wsReconnectJob: Job? = null
    private var progressDebounceJob: Job? = null

    val uiState: StateFlow<ReadTogetherUiState> = combine(
        internal,
        togetherRepository.localBooks,
        companionRepository.presence,
        privacySettingsRepository.settings,
    ) { local, localBooks, presence: CompanionPresence, settings: PrivacySettings ->
        val role = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
        ReadTogetherUiState(
            roleName = role,
            shelfTab = local.shelfTab,
            searchQuery = local.searchQuery,
            serverBooks = local.serverBooks,
            localBooks = localBooks,
            isWsConnected = local.isWsConnected,
            isConnectingRoom = local.isConnectingRoom,
            reconnectingInSeconds = local.reconnectingInSeconds,
            activeServerBook = local.activeServerBook,
            activeServerChapter = local.activeServerChapter,
            activeLocalBook = local.activeLocalBook,
            activeLocalContent = local.activeLocalContent,
            chapterIndex = local.chapterIndex,
            paragraphIndex = local.paragraphIndex,
            jumpToParagraphTarget = local.jumpToParagraphTarget,
            fontSizeSp = settings.readerFontSizeSp,
            lineSpacing = settings.readerLineSpacing,
            fontChoice = settings.readerFontChoice,
            paperTheme = settings.readerPaperTheme,
            eyeCareFilter = settings.readerEyeCareFilter,
            autoScrollEnabled = settings.readerAutoScroll,
            volumeKeyPageTurn = settings.readerVolumeKeyPageTurn,
            quotedParagraph = local.quotedParagraph,
            quotedParagraphIndex = local.quotedParagraphIndex,
            chatMessages = local.chatMessages,
            streamingReply = local.streamingReply,
            isSendingChat = local.isSendingChat,
            isImporting = local.isImporting,
            isSyncingBook = local.isSyncingBook,
            statusMessage = local.statusMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ReadTogetherUiState(),
    )

    fun startNovelSessionIfNeeded(initialRoomUrl: String? = null) {
        val cleanUrl = initialRoomUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanUrl != null && cleanUrl != activeRoomUrl) {
            wsInitialized = true
            connectNovelRoom(explicitRoomUrl = cleanUrl)
            return
        }
        if (wsInitialized) return
        wsInitialized = true
        connectNovelRoom(explicitRoomUrl = cleanUrl)
    }

    fun refreshNovelRoomAndLibrary() {
        if (internal.value.isWsConnected) {
            viewModelScope.launch {
                runCatching { togetherSocketClient.sendNovelLibraryRequest() }
            }
        } else {
            connectNovelRoom(explicitRoomUrl = activeRoomUrl)
        }
    }

    private fun connectNovelRoom(explicitRoomUrl: String? = null) {
        viewModelScope.launch {
            val cleanExplicitUrl = explicitRoomUrl?.trim()?.takeIf { it.isNotEmpty() }
            val baseUrl = authRepository.getGatewayBaseUrl()
            if (cleanExplicitUrl == null && baseUrl.isBlank()) {
                internal.update {
                    it.copy(
                        shelfTab = BookshelfTab.LOCAL,
                        isConnectingRoom = false,
                        statusMessage = "尚未配对陪伴小屋，当前可阅读本机导入的电子书",
                    )
                }
                return@launch
            }

            internal.update { it.copy(isConnectingRoom = true, statusMessage = null) }
            val resolvedRoomUrl = if (cleanExplicitUrl != null) {
                cleanExplicitUrl
            } else {
                when (val roomRes = togetherRepository.createTogetherRoom("novel")) {
                    is GatewayResult.Error -> {
                        internal.update {
                            it.copy(
                                isConnectingRoom = false,
                                shelfTab = if (it.serverBooks.isEmpty()) BookshelfTab.LOCAL else it.shelfTab,
                                statusMessage = "在线共读未就绪（${roomRes.message.ifBlank { "请确认电脑端一起陪伴已启动" }}），仍可阅读本机电子书",
                            )
                        }
                        return@launch
                    }

                    is GatewayResult.Success -> roomRes.data.resolvedUrl.ifBlank { roomRes.data.url }
                }
            }
            val token = authRepository.getActiveSessionToken()
            activeRoomUrl = resolvedRoomUrl
            wsSessionActive = true
            reconnectAttempt = 0
            attachSocketCollectors()
            val connRes = togetherSocketClient.connect(
                roomUrl = resolvedRoomUrl,
                sessionToken = token,
                nativeClientHeader = TogetherSocketClient.CLIENT_HEADER_CALL,
            )
            if (connRes.isFailure) {
                wsSessionActive = false
                internal.update {
                    it.copy(
                        isConnectingRoom = false,
                        statusMessage = connRes.exceptionOrNull()?.message ?: "共读房间连接失败",
                    )
                }
            }
        }
    }

    private fun attachSocketCollectors() {
        wsConnJob?.cancel()
        wsConnJob = viewModelScope.launch {
            togetherSocketClient.isConnected.collect { connected ->
                internal.update {
                    it.copy(
                        isWsConnected = connected,
                        isConnectingRoom = if (connected) false else it.isConnectingRoom,
                        reconnectingInSeconds = if (connected) null else it.reconnectingInSeconds,
                    )
                }
                if (connected) {
                    reconnectAttempt = 0
                    wsReconnectJob?.cancel()
                    wsReconnectJob = null
                }
            }
        }

        wsDisconnectJob?.cancel()
        wsDisconnectJob = viewModelScope.launch {
            togetherSocketClient.disconnectEvents.collect {
                if (wsSessionActive) {
                    scheduleReconnectCountdown()
                }
            }
        }

        wsPingJob?.cancel()
        wsPingJob = viewModelScope.launch {
            while (isActive && wsSessionActive) {
                delay(30_000L)
                if (togetherSocketClient.isConnected.value) {
                    runCatching { togetherSocketClient.sendPing() }
                }
            }
        }

        wsFramesJob?.cancel()
        wsFramesJob = viewModelScope.launch {
            togetherSocketClient.frames.collect { frame ->
                handleNovelSocketFrame(frame)
            }
        }
    }

    private suspend fun handleNovelSocketFrame(frame: TogetherSocketFrame) {
        when (frame) {
            is TogetherSocketFrame.Ready -> {
                internal.update { it.copy(isConnectingRoom = false, reconnectingInSeconds = null) }
                // Protocol handshake: set_mode("novel") -> novel_library_request
                togetherSocketClient.sendSetMode("novel")
                togetherSocketClient.sendNovelLibraryRequest()
            }

            is TogetherSocketFrame.NovelUpdate -> {
                when (frame.frameType) {
                    "novel_library" -> {
                        val books = NovelProtocolParser.parseLibrary(frame.payload)
                        internal.update {
                            it.copy(
                                serverBooks = books,
                                isConnectingRoom = false,
                            )
                        }
                    }

                    "novel_chapter" -> {
                        val chapter = NovelProtocolParser.parseChapter(frame.payload) ?: return
                        internal.update {
                            it.copy(
                                activeServerBook = chapter.book,
                                activeServerChapter = chapter,
                                activeLocalBook = null,
                                activeLocalContent = null,
                                chapterIndex = chapter.chapterIndex,
                                paragraphIndex = chapter.paragraphIndex,
                                jumpToParagraphTarget = chapter.paragraphIndex.takeIf { p -> p > 0 },
                                statusMessage = null,
                            )
                        }
                    }

                    "novel_state" -> {
                        val progress = NovelProtocolParser.parseState(frame.payload) ?: return
                        internal.update {
                            it.copy(
                                chapterIndex = progress.chapterIndex,
                                paragraphIndex = progress.paragraphIndex,
                            )
                        }
                    }
                }
            }

            is TogetherSocketFrame.Transcript -> {
                if (!frame.fromCompanion) return
                if (frame.isDelta) {
                    streamingBuffer.append(frame.text)
                    val partial = TogetherTextSanitizer.cleanStreamBuffer(streamingBuffer.toString())
                    internal.update { it.copy(streamingReply = partial, isSendingChat = true) }
                } else {
                    streamingBuffer.clear()
                    val clean = TogetherTextSanitizer.cleanForDisplay(frame.text)
                    if (clean.isNotBlank()) {
                        hapticEngine.perform(HapticEmotion.COMPANION_REPLY)
                        appendChatMessage(
                            ReaderChatMessage(
                                id = msgIdSeq.getAndIncrement(),
                                fromCompanion = true,
                                text = clean,
                            ),
                        )
                    }
                    internal.update { it.copy(streamingReply = "", isSendingChat = false) }
                }
            }

            is TogetherSocketFrame.ErrorNotice -> {
                internal.update {
                    it.copy(
                        isConnectingRoom = false,
                        isSendingChat = false,
                        streamingReply = "",
                        statusMessage = frame.message,
                    )
                }
            }

            else -> Unit
        }
    }

    private fun scheduleReconnectCountdown() {
        if (wsReconnectJob?.isActive == true || !wsSessionActive) return
        wsReconnectJob = viewModelScope.launch {
            val waitSec = RECONNECT_BACKOFF_SECONDS[reconnectAttempt.coerceAtMost(RECONNECT_BACKOFF_SECONDS.lastIndex)]
            reconnectAttempt++
            for (sec in waitSec downTo 1) {
                if (!wsSessionActive || togetherSocketClient.isConnected.value) {
                    internal.update { it.copy(reconnectingInSeconds = null) }
                    return@launch
                }
                internal.update { it.copy(reconnectingInSeconds = sec) }
                delay(1_000L)
            }
            if (!wsSessionActive || togetherSocketClient.isConnected.value) return@launch
            internal.update { it.copy(reconnectingInSeconds = 0) }
            val freshToken = authRepository.getActiveSessionToken()
            val res = togetherSocketClient.reconnect(sessionTokenOverride = freshToken)
            if (res.isFailure && wsSessionActive) {
                wsReconnectJob = null
                scheduleReconnectCountdown()
            }
        }
    }

    fun reconnectNow() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        wsReconnectJob?.cancel()
        wsReconnectJob = null
        viewModelScope.launch {
            internal.update { it.copy(reconnectingInSeconds = null) }
            val freshToken = authRepository.getActiveSessionToken()
            val res = togetherSocketClient.reconnect(sessionTokenOverride = freshToken)
            if (res.isFailure) {
                connectNovelRoom(explicitRoomUrl = activeRoomUrl)
            }
        }
    }

    fun selectShelfTab(tab: BookshelfTab) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(shelfTab = tab) }
    }

    fun updateSearchQuery(query: String) {
        internal.update { it.copy(searchQuery = query) }
    }

    fun openServerBook(book: ServerNovelBook, chapterIndex: Int = 0) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update {
            it.copy(
                activeServerBook = book,
                statusMessage = "正在打开《${book.title}》…",
            )
        }
        viewModelScope.launch {
            val seq = navSeq.incrementAndGet()
            togetherSocketClient.sendNovelOpen(
                bookId = book.id,
                chapterIndex = chapterIndex.coerceAtLeast(0),
                navigationSequence = seq,
            )
        }
    }

    fun openBookById(bookId: Long?) {
        if (bookId == null || bookId <= 0L) return
        viewModelScope.launch {
            val match = togetherRepository.localBooks.firstOrNull()
                ?.firstOrNull { it.id == bookId }
                ?: return@launch
            openLocalBook(match)
        }
    }

    fun importLocalBook(uri: Uri) {
        if (internal.value.isImporting) return
        viewModelScope.launch {
            internal.update { it.copy(isImporting = true, statusMessage = "正在解析本地电子书…") }
            val importedResult = withContext(Dispatchers.IO) {
                bookFileImporter.importFromUri(uri)
            }
            importedResult.fold(
                onSuccess = { content ->
                    val savedPath = withContext(Dispatchers.IO) {
                        val dir = File(appContext.filesDir, "books").apply { mkdirs() }
                        val safeName = content.fileName.replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_")
                            .ifBlank { "book-${System.currentTimeMillis()}.txt" }
                        val target = File(dir, safeName)
                        if (!target.exists() && content.rawBytes.isNotEmpty()) {
                            target.writeBytes(content.rawBytes)
                        }
                        target.absolutePath
                    }
                    val totalParagraphs = content.chapters.sumOf { it.paragraphs.size }
                    val record = LocalBookRecord(
                        title = content.title.ifBlank { content.fileName },
                        fileName = content.fileName,
                        mimeType = content.mimeType,
                        chapterTitle = content.chapters.firstOrNull()?.title.orEmpty(),
                        paragraphIndex = 0,
                        totalParagraphs = totalParagraphs,
                        localPath = savedPath,
                        syncedToServer = false,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                    val insertedId = togetherRepository.saveImportedBook(record)
                    hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                    internal.update {
                        it.copy(
                            isImporting = false,
                            shelfTab = BookshelfTab.LOCAL,
                            activeServerBook = null,
                            activeServerChapter = null,
                            activeLocalBook = record.copy(id = insertedId),
                            activeLocalContent = content,
                            chapterIndex = 0,
                            paragraphIndex = 0,
                            statusMessage = "已导入《${record.title}》",
                        )
                    }
                },
                onFailure = { err ->
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    internal.update {
                        it.copy(
                            isImporting = false,
                            statusMessage = err.message ?: "无法读取该电子书文件，请确认是 .txt 或 .epub 格式",
                        )
                    }
                },
            )
        }
    }

    fun openLocalBook(book: LocalBookRecord) {
        viewModelScope.launch {
            internal.update { it.copy(isImporting = true, statusMessage = null) }
            val loadRes = withContext(Dispatchers.IO) {
                bookFileImporter.loadSavedBook(book.localPath)
            }
            loadRes.fold(
                onSuccess = { content ->
                    val restoredChapter = content.chapters.indexOfFirst { it.title == book.chapterTitle }
                        .takeIf { it >= 0 } ?: 0
                    internal.update {
                        it.copy(
                            isImporting = false,
                            activeServerBook = null,
                            activeServerChapter = null,
                            activeLocalBook = book,
                            activeLocalContent = content,
                            chapterIndex = restoredChapter,
                            paragraphIndex = 0,
                            quotedParagraph = null,
                            quotedParagraphIndex = null,
                        )
                    }
                },
                onFailure = { err ->
                    internal.update {
                        it.copy(
                            isImporting = false,
                            statusMessage = err.message ?: "本地书源已移动或不可读取，请重新导入",
                        )
                    }
                },
            )
        }
    }

    fun closeReaderToShelf() {
        internal.update {
            it.copy(
                activeServerBook = null,
                activeServerChapter = null,
                activeLocalBook = null,
                activeLocalContent = null,
                quotedParagraph = null,
                quotedParagraphIndex = null,
                jumpToParagraphTarget = null,
            )
        }
    }

    fun selectChapter(index: Int) {
        val state = internal.value
        val serverBook = state.activeServerBook
        if (serverBook != null) {
            val total = state.activeServerChapter?.chapters?.size ?: serverBook.chapterCount
            val safeIdx = if (total > 0) index.coerceIn(0, total - 1) else index.coerceAtLeast(0)
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            internal.update { it.copy(chapterIndex = safeIdx, paragraphIndex = 0) }
            viewModelScope.launch {
                val seq = navSeq.incrementAndGet()
                togetherSocketClient.sendNovelChapterRequest(
                    bookId = serverBook.id,
                    chapterIndex = safeIdx,
                    navigationSequence = seq,
                )
            }
            return
        }

        val content = state.activeLocalContent ?: return
        val safeIdx = index.coerceIn(0, (content.chapters.size - 1).coerceAtLeast(0))
        val chapterTitle = content.chapters.getOrNull(safeIdx)?.title.orEmpty()
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(chapterIndex = safeIdx, paragraphIndex = 0, jumpToParagraphTarget = 0) }
        val record = state.activeLocalBook ?: return
        viewModelScope.launch {
            val precedingParagraphs = content.chapters.take(safeIdx).sumOf { it.paragraphs.size }
            togetherRepository.updateBookProgress(record.id, chapterTitle, precedingParagraphs)
        }
    }

    /**
     * Debounced (~800ms) real-time paragraph progress sync (`novel_progress` with monotonic `progress_sequence`)
     * so the companion always knows the exact spoiler-free reading boundary.
     */
    fun onVisibleParagraphChanged(paragraphIndex: Int) {
        val safePara = paragraphIndex.coerceAtLeast(0)
        if (safePara == internal.value.paragraphIndex) return
        internal.update { it.copy(paragraphIndex = safePara) }

        val serverBook = internal.value.activeServerBook
        if (serverBook != null && internal.value.isWsConnected) {
            progressDebounceJob?.cancel()
            progressDebounceJob = viewModelScope.launch {
                delay(PROGRESS_SYNC_DEBOUNCE_MS)
                val cur = internal.value
                val book = cur.activeServerBook ?: return@launch
                val seq = progressSeq.incrementAndGet()
                togetherSocketClient.sendNovelProgress(
                    bookId = book.id,
                    chapterIndex = cur.chapterIndex,
                    paragraphIndex = safePara,
                    progressSequence = seq,
                )
            }
        }
    }

    fun selectParagraphToQuote(paragraph: String, index: Int) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update {
            it.copy(
                quotedParagraph = paragraph,
                quotedParagraphIndex = index,
            )
        }
        onVisibleParagraphChanged(index)
    }

    fun clearQuote() {
        internal.update { it.copy(quotedParagraph = null, quotedParagraphIndex = null) }
    }

    fun requestJumpToParagraph(paragraphIndex: Int) {
        internal.update { it.copy(jumpToParagraphTarget = paragraphIndex.coerceAtLeast(0)) }
    }

    fun consumeJumpTarget() {
        internal.update { it.copy(jumpToParagraphTarget = null) }
    }

    fun sendReaderChat(message: String) {
        val clean = message.trim()
        val quoted = internal.value.quotedParagraph
        val quotedIdx = internal.value.quotedParagraphIndex
        if (clean.isEmpty() && quoted.isNullOrBlank()) return

        val effectiveText = clean.ifBlank { "这段写得很有意思，展开说说？" }
        appendChatMessage(
            ReaderChatMessage(
                id = msgIdSeq.getAndIncrement(),
                fromCompanion = false,
                text = effectiveText,
                quotedParagraph = quoted,
                quotedParagraphIndex = quotedIdx,
            ),
        )
        internal.update {
            it.copy(
                quotedParagraph = null,
                quotedParagraphIndex = null,
                isSendingChat = true,
                streamingReply = "",
            )
        }

        viewModelScope.launch {
            if (!internal.value.isWsConnected) {
                internal.update {
                    it.copy(
                        isSendingChat = false,
                        statusMessage = "当前未连接到共读房间，请先点击重连后再聊",
                    )
                }
                return@launch
            }
            streamingBuffer.clear()
            togetherSocketClient.sendTextPrompt(
                text = effectiveText,
                selectedText = quoted,
                source = "reader_input",
            )
            hapticEngine.perform(HapticEmotion.TAB_TICK)
        }
    }

    fun syncActiveLocalBookToCloud() {
        val content = internal.value.activeLocalContent ?: return
        val record = internal.value.activeLocalBook ?: return
        if (internal.value.isSyncingBook) return

        viewModelScope.launch {
            internal.update { it.copy(isSyncingBook = true, statusMessage = "正在同步到云端共读书库…") }
            val existingRoomId = togetherSocketClient.roomId.value.orEmpty()
            val existingResume = togetherSocketClient.resumeToken.value.orEmpty()

            val uploadRes = if (internal.value.isWsConnected && existingRoomId.isNotBlank() && existingResume.isNotBlank()) {
                togetherRepository.uploadBookToTogether(
                    roomId = existingRoomId,
                    resumeToken = existingResume,
                    fileName = content.fileName.ifBlank { "${record.title}.txt" },
                    bytes = content.rawBytes,
                )
            } else {
                when (val roomRes = togetherRepository.createTogetherRoom("novel")) {
                    is GatewayResult.Error -> GatewayResult.Error(roomRes.message)
                    is GatewayResult.Success -> togetherRepository.importBookToTogetherRoom(
                        roomUrl = roomRes.data.url,
                        fileName = content.fileName.ifBlank { "${record.title}.txt" },
                        bytes = content.rawBytes,
                    )
                }
            }

            when (uploadRes) {
                is GatewayResult.Success -> {
                    hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                    val updated = record.copy(syncedToServer = true)
                    togetherRepository.saveImportedBook(updated)
                    if (internal.value.isWsConnected) {
                        togetherSocketClient.sendNovelLibraryRequest()
                    }
                    internal.update {
                        it.copy(
                            isSyncingBook = false,
                            activeLocalBook = updated,
                            statusMessage = "已同步至云端书架，${uiState.value.roleName}现在也能和你一起无剧透伴读了",
                        )
                    }
                }
                is GatewayResult.Error -> {
                    internal.update {
                        it.copy(
                            isSyncingBook = false,
                            statusMessage = uploadRes.message.ifBlank { "上传书库失败，请稍后重试" },
                        )
                    }
                }
            }
        }
    }

    // Persisted Reader Typography & P1 Polish Setters
    fun adjustFontSize(deltaSp: Float) {
        viewModelScope.launch {
            privacySettingsRepository.update {
                it.copy(readerFontSizeSp = (it.readerFontSizeSp + deltaSp).coerceIn(14f, 24f))
            }
        }
    }

    fun setLineSpacing(spacing: ReaderLineSpacing) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(readerLineSpacing = spacing) }
        }
    }

    fun setFontChoice(choice: ReaderFontChoice) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(readerFontChoice = choice) }
        }
    }

    fun setPaperTheme(theme: ReaderPaperTheme) {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(readerPaperTheme = theme) }
        }
    }

    fun setEyeCareFilter(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(readerEyeCareFilter = enabled) }
        }
    }

    fun setAutoScroll(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(readerAutoScroll = enabled) }
        }
    }

    fun setVolumeKeyPageTurn(enabled: Boolean) {
        viewModelScope.launch {
            privacySettingsRepository.update { it.copy(readerVolumeKeyPageTurn = enabled) }
        }
    }

    fun clearStatusMessage() {
        internal.update { it.copy(statusMessage = null) }
    }

    private fun appendChatMessage(msg: ReaderChatMessage) {
        internal.update { cur ->
            val last = cur.chatMessages.lastOrNull()
            if (last != null && last.fromCompanion == msg.fromCompanion && last.text == msg.text) {
                cur
            } else {
                cur.copy(chatMessages = (cur.chatMessages + msg).takeLast(80))
            }
        }
    }

    override fun onCleared() {
        wsSessionActive = false
        wsFramesJob?.cancel()
        wsConnJob?.cancel()
        wsDisconnectJob?.cancel()
        wsPingJob?.cancel()
        wsReconnectJob?.cancel()
        progressDebounceJob?.cancel()
        togetherSocketClient.disconnect()
        super.onCleared()
    }

    companion object {
        private const val PROGRESS_SYNC_DEBOUNCE_MS = 800L
        private val RECONNECT_BACKOFF_SECONDS = intArrayOf(2, 4, 8, 15)
    }
}
