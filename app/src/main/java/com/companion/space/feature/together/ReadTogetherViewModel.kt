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
    private var pendingChapter: ChapterRequest? = null
    private var chapterTimeout: Job? = null
    private var openingJob: Job? = null
    private var questionTimeout: Job? = null
    private var pendingQuestion: String? = null
    private data class ChapterRequest(val bookId: String, val chapter: Int, val sequence: Int)

    private fun changeSelection() {
        pendingChapter = null
        openingJob?.cancel()
        chapterTimeout?.cancel()
        progressDebounceJob?.cancel()
        questionTimeout?.cancel()
        pendingQuestion = null
        streamingBuffer.clear()
        internal.update {
            it.copy(
                quotedParagraph = null, quotedParagraphIndex = null, streamingReply = "",
                isSendingChat = false, isImporting = false, jumpToParagraphTarget = null,
            )
        }
    }

    private val progressSeq = AtomicInteger(0)
    private val msgIdSeq = AtomicLong(1L)
    private val streamingBuffer = StringBuilder()

    private var connectionJob: Job? = null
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
            activeLocalBook = local.activeLocalBook?.let { selected ->
                localBooks.firstOrNull { it.id == selected.id && it.localPath == selected.localPath } ?: selected
            },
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

    init {
        viewModelScope.launch {
            var owner = authRepository.authState.value.pairingId
            authRepository.authState.collect { auth ->
                if (auth.pairingId == owner) return@collect
                owner = auth.pairingId
                connectionJob?.cancel()
                wsReconnectJob?.cancel()
                wsSessionActive = false
                activeRoomUrl = null
                wsInitialized = false
                togetherSocketClient.disconnect()
                changeSelection()
                internal.update {
                    it.copy(
                        serverBooks = emptyList(), activeServerBook = null, activeServerChapter = null,
                        isWsConnected = false, isConnectingRoom = false, shelfTab = BookshelfTab.LOCAL,
                        chatMessages = emptyList(), statusMessage = "配对已变更，请重新连接共读房间",
                    )
                }
            }
        }
    }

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
        connectionJob?.cancel()
        connectionJob = viewModelScope.launch {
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
            activeRoomUrl = resolvedRoomUrl
            wsSessionActive = true
            reconnectAttempt = 0
            attachSocketCollectors()
            val connRes = togetherSocketClient.connect(
                roomUrl = resolvedRoomUrl,
                expectedMode = "novel",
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
                    wsReconnectJob = null
                }
            }
        }

        wsDisconnectJob?.cancel()
        wsDisconnectJob = viewModelScope.launch {
            togetherSocketClient.disconnectEvents.collect {
                pendingQuestion = null
                pendingChapter = null
                questionTimeout?.cancel()
                chapterTimeout?.cancel()
                internal.update { it.copy(isSendingChat = false, streamingReply = "") }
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
                        val request = pendingChapter ?: return
                        if (chapter.book.id != request.bookId || chapter.chapterIndex != request.chapter ||
                            (chapter.navigationSequence != null && chapter.navigationSequence != request.sequence)
                        ) return
                        chapterTimeout?.cancel()
                        pendingChapter = null
                        if (chapter.paragraphs.isEmpty()) {
                            internal.update { it.copy(statusMessage = "这一章没有可阅读的正文") }
                            return
                        }
                        val restored = chapter.paragraphIndex.coerceIn(chapter.paragraphs.indices)
                        internal.update {
                            it.copy(
                                activeServerBook = chapter.book,
                                activeServerChapter = chapter,
                                activeLocalBook = null,
                                activeLocalContent = null,
                                chapterIndex = chapter.chapterIndex,
                                paragraphIndex = restored,
                                jumpToParagraphTarget = restored,
                                quotedParagraph = null,
                                quotedParagraphIndex = null,
                                statusMessage = null,
                            )
                        }
                    }

                    "novel_state" -> {
                        val progress = NovelProtocolParser.parseState(frame.payload) ?: return
                        val current = internal.value.activeServerChapter ?: return
                        if (pendingChapter != null || progress.bookId != current.book.id ||
                            progress.chapterIndex != current.chapterIndex ||
                            progress.progressSequence != progressSeq.get() ||
                            progress.paragraphIndex !in current.paragraphs.indices
                        ) return
                        internal.update { it.copy(paragraphIndex = progress.paragraphIndex) }
                    }
                }
            }

            is TogetherSocketFrame.Transcript -> {
                val current = pendingQuestion ?: return
                if (!frame.fromCompanion || frame.replayed ||
                    (frame.utteranceId.isNotBlank() && frame.utteranceId != current)
                ) return
                if (frame.isDelta) {
                    streamingBuffer.append(frame.text)
                    val partial = TogetherTextSanitizer.cleanStreamBuffer(streamingBuffer.toString())
                    internal.update { it.copy(streamingReply = partial, isSendingChat = true) }
                } else {
                    pendingQuestion = null
                    questionTimeout?.cancel()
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
                pendingQuestion = null
                questionTimeout?.cancel()
                chapterTimeout?.cancel()
                pendingChapter = null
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
            val res = togetherSocketClient.reconnect()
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
            val res = togetherSocketClient.reconnect()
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
        requestChapter(book, chapterIndex, opening = true)
    }

    private fun requestChapter(book: ServerNovelBook, chapterIndex: Int, opening: Boolean) {
        if (pendingChapter != null) return
        if (!internal.value.isWsConnected) {
            internal.update { it.copy(statusMessage = "请先连接共读房间") }
            return
        }
        changeSelection()
        val target = ChapterRequest(book.id, chapterIndex.coerceAtLeast(0), navSeq.incrementAndGet())
        pendingChapter = target
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        internal.update { it.copy(statusMessage = "正在打开《${book.title}》…") }
        chapterTimeout = viewModelScope.launch {
            if (opening) togetherSocketClient.sendNovelOpen(target.bookId, target.chapter, target.sequence)
            else togetherSocketClient.sendNovelChapterRequest(target.bookId, target.chapter, target.sequence)
            delay(10_000L)
            if (pendingChapter == target) {
                pendingChapter = null
                internal.update { it.copy(statusMessage = "章节尚未返回，稍后可重试") }
            }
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
        changeSelection()
        internal.update { it.copy(isImporting = true, statusMessage = "正在解析本地电子书…") }
        openingJob = viewModelScope.launch {
            try {
                val content = withContext(Dispatchers.IO) { bookFileImporter.importFromUri(uri).getOrThrow() }
                val record = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    val dir = File(appContext.filesDir, "books").apply { mkdirs() }
                    val extension = if (content.mimeType == "application/epub+zip") ".epub" else ".txt"
                    val target = File.createTempFile("book-", extension, dir)
                    var committed = false
                    try {
                        target.writeBytes(content.rawBytes)
                        val book = LocalBookRecord(
                            title = content.title.ifBlank { content.fileName },
                            fileName = content.fileName,
                            mimeType = content.mimeType,
                            chapterTitle = content.chapters.first().title,
                            totalParagraphs = content.chapters.sumOf { it.paragraphs.size },
                            localPath = target.absolutePath,
                        )
                        val id = togetherRepository.saveImportedBook(book)
                        check(id > 0L)
                        committed = true
                        book.copy(id = id)
                    } finally {
                        if (!committed) target.delete()
                    }
                }
                hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                internal.update {
                    it.copy(
                        shelfTab = BookshelfTab.LOCAL, activeServerBook = null, activeServerChapter = null,
                        activeLocalBook = record, activeLocalContent = content.copy(rawBytes = ByteArray(0)),
                        chapterIndex = 0, paragraphIndex = 0, jumpToParagraphTarget = 0,
                        statusMessage = "已导入《${record.title}》",
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                val reason = (failure as? IllegalArgumentException)?.message ?: "无法保存电子书，请检查文件格式或剩余空间"
                internal.update { it.copy(statusMessage = reason) }
            } finally {
                internal.update { it.copy(isImporting = false) }
            }
        }
    }

    fun openLocalBook(book: LocalBookRecord) {
        changeSelection()
        openingJob = viewModelScope.launch {
            internal.update { it.copy(isImporting = true, statusMessage = null) }
            val loadRes = withContext(Dispatchers.IO) {
                bookFileImporter.loadSavedBook(book.localPath)
            }
            loadRes.fold(
                onSuccess = { content ->
                    var startIndex = 0
                    val restoredChapter = content.chapters.indexOfFirst { chapter ->
                        val range = startIndex until startIndex + chapter.paragraphs.size
                        startIndex += chapter.paragraphs.size
                        book.paragraphIndex in range && chapter.title == book.chapterTitle
                    }.takeIf { it >= 0 }
                        ?: content.chapters.indexOfFirst { it.title == book.chapterTitle }.coerceAtLeast(0)
                    val start = content.chapters.take(restoredChapter).sumOf { it.paragraphs.size }
                    val last = content.chapters[restoredChapter].paragraphs.lastIndex.coerceAtLeast(0)
                    val restoredParagraph = (book.paragraphIndex - start).coerceIn(0, last)
                    internal.update {
                        it.copy(
                            isImporting = false,
                            activeServerBook = null,
                            activeServerChapter = null,
                            activeLocalBook = book,
                            activeLocalContent = content.copy(rawBytes = ByteArray(0)),
                            chapterIndex = restoredChapter,
                            paragraphIndex = restoredParagraph,
                            jumpToParagraphTarget = restoredParagraph,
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
        changeSelection()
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
            requestChapter(serverBook, safeIdx, opening = false)
            return
        }

        val content = state.activeLocalContent ?: return
        changeSelection()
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

        val state = internal.value
        val local = state.activeLocalBook
        val chapter = state.chapterIndex
        if (local != null) {
            val chapters = state.activeLocalContent?.chapters ?: return
            val absolute = chapters.take(chapter).sumOf { it.paragraphs.size } + safePara
            viewModelScope.launch {
                togetherRepository.updateBookProgress(local.id, chapters[chapter].title, absolute)
            }
            return
        }
        val serverBook = state.activeServerBook
        if (serverBook != null && state.isWsConnected) {
            progressDebounceJob?.cancel()
            progressDebounceJob = viewModelScope.launch {
                delay(PROGRESS_SYNC_DEBOUNCE_MS)
                val cur = internal.value
                val book = cur.activeServerBook ?: return@launch
                if (book.id != serverBook.id || cur.chapterIndex != chapter || pendingChapter != null) return@launch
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

    fun sendReaderChat(message: String, onSent: () -> Unit = {}) {
        val state = internal.value
        if (state.isSendingChat || pendingChapter != null) return
        if (!state.isWsConnected || !togetherSocketClient.isConnected.value) {
            internal.update { it.copy(statusMessage = "当前未连接共读房间，草稿已保留") }
            return
        }
        val quoted = state.quotedParagraph
        val quotedIdx = state.quotedParagraphIndex
        val clean = message.trim()
        if (clean.isEmpty() && quoted.isNullOrBlank()) return
        val effectiveText = clean.ifBlank { "展开说说这一段吧" }
        val id = java.util.UUID.randomUUID().toString()
        pendingQuestion = id
        streamingBuffer.clear()
        internal.update { it.copy(isSendingChat = true, streamingReply = "") }
        questionTimeout = viewModelScope.launch {
            // An earlier quote is context for the question, never a reading-progress change.
            val book = state.activeServerBook
            if (book != null && togetherSocketClient.isOwner && progressDebounceJob?.isActive == true) {
                progressDebounceJob?.cancel()
                togetherSocketClient.sendNovelProgress(
                    bookId = book.id,
                    chapterIndex = state.chapterIndex,
                    paragraphIndex = state.paragraphIndex,
                    progressSequence = progressSeq.incrementAndGet(),
                )
            }
            if (pendingQuestion != id) return@launch
            if (internal.value.activeServerBook?.id != book?.id || internal.value.chapterIndex != state.chapterIndex) {
                pendingQuestion = null
                internal.update { it.copy(isSendingChat = false, statusMessage = "阅读位置已变化，请确认后再提问") }
                return@launch
            }
            val sent = togetherSocketClient.sendTextPrompt(
                text = effectiveText, selectedText = quoted, source = "reader_input", utteranceId = id,
                readerPosition = state.activeServerBook?.let {
                    com.companion.space.core.network.ReaderPosition(it.id, state.chapterIndex, quotedIdx ?: state.paragraphIndex)
                },
            )
            if (pendingQuestion != id) return@launch
            if (!sent) {
                pendingQuestion = null
                internal.update { it.copy(isSendingChat = false, statusMessage = "提问未发出，请检查连接后重试") }
                return@launch
            }
            appendChatMessage(ReaderChatMessage(
                id = msgIdSeq.getAndIncrement(), fromCompanion = false, text = effectiveText,
                quotedParagraph = quoted, quotedParagraphIndex = quotedIdx,
            ))
            if (internal.value.quotedParagraph == quoted && internal.value.quotedParagraphIndex == quotedIdx) clearQuote()
            onSent()
            hapticEngine.perform(HapticEmotion.TAB_TICK)
            delay(90_000L)
            if (pendingQuestion == id) {
                pendingQuestion = null
                internal.update { it.copy(isSendingChat = false, statusMessage = "回复尚未确认，请先核对对话") }
            }
        }
    }

    fun syncActiveLocalBookToCloud() {
        val record = internal.value.activeLocalBook ?: return
        val owner = authRepository.authState.value
        if (internal.value.isSyncingBook) return
        if (!owner.hasSession || owner.pairingId.isBlank()) {
            internal.update { it.copy(statusMessage = "请先配对小屋，本机书籍不会自动上传") }
            return
        }
        internal.update { it.copy(isSyncingBook = true, statusMessage = "正在同步到小屋书架…") }
        viewModelScope.launch {
            try {
                val bytes = bookFileImporter.readOriginal(record.localPath).getOrThrow()
                if (owner.pairingId != authRepository.authState.value.pairingId) return@launch
                val roomId = togetherSocketClient.roomId.value
                val resume = togetherSocketClient.resumeToken.value
                val result = if (togetherSocketClient.onPairedGateway && togetherSocketClient.isOwner &&
                    !roomId.isNullOrBlank() && !resume.isNullOrBlank()
                ) {
                    togetherRepository.uploadBookToTogether(roomId, resume, record.fileName, bytes)
                } else {
                    when (val room = togetherRepository.createTogetherRoom("novel")) {
                        is GatewayResult.Error -> room
                        is GatewayResult.Success -> {
                            if (owner.pairingId != authRepository.authState.value.pairingId) return@launch
                            togetherRepository.importBookToTogetherRoom(room.data.resolvedUrl, record.fileName, bytes)
                        }
                    }
                }
                if (owner.pairingId != authRepository.authState.value.pairingId) return@launch
                val note = when (result) {
                    is GatewayResult.Success -> {
                        if (togetherRepository.markBookSynced(record, owner.pairingId, result.data)) {
                            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                            if (togetherSocketClient.onPairedGateway) togetherSocketClient.sendNovelLibraryRequest()
                            "《${record.title}》已加入小屋书架"
                        } else "小屋已收到书籍，本机关联待确认"
                    }
                    is GatewayResult.Error -> result.message.ifBlank { "上传未确认，请先核对小屋书架" }
                }
                internal.update { it.copy(statusMessage = note) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                internal.update { it.copy(statusMessage = "书籍未能同步，请检查书源和小屋书架") }
            } finally {
                internal.update { it.copy(isSyncingBook = false) }
            }
        }
    }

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
        internal.update { it.copy(chatMessages = (it.chatMessages + msg).takeLast(80)) }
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
