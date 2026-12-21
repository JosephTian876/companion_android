package com.companion.space.core.network

import com.companion.space.core.model.WatchMediaOffer
import com.companion.space.core.security.PrivateNetworkPolicy
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import com.companion.space.data.repository.AuthRepository
import com.companion.space.ui.components.SafeWebViewOriginGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.utf8Size
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Base64
import java.util.UUID
import javax.inject.Inject

data class WatchMediaStatePayload(
    val paused: Boolean,
    val currentTimeSeconds: Double,
    val durationSeconds: Double = 0.0,
    val title: String = "",
    val source: String = "url",
    val playbackRate: Float = 1.0f,
)

data class ReaderPosition(val bookId: String, val chapter: Int, val paragraph: Int)

class TogetherHandshakeHttpException(
    val httpCode: Int,
    message: String,
) : IllegalStateException(message)

sealed interface TogetherSocketFrame {
    data class Ready(
        val resumeToken: String,
        val roomId: String,
        val mode: String,
        val resumed: Boolean,
        val memberRole: String,
        val companionName: String = "",
        val callIdleSeconds: Int = 120,
        val callTtsEnabled: Boolean = true,
        val callTtsLanguage: String = "follow_plugin_tts",
        val effectiveTtsLanguage: String = "",
        val pluginTtsLanguage: String = "",
        val memberId: String = "",
    ) : TogetherSocketFrame

    data class AudioChunk(
        val bytes: ByteArray,
        val mimeType: String,
        val sampleRate: Int = 24000,
        val isRawPcm: Boolean = false,
        val text: String? = null,
        val displayText: String? = null,
        val afterPlaybackAction: String? = null,
        val seq: Int? = null,
        val streamTurnId: String? = null,
        val streamFinal: Boolean = false,
    ) : TogetherSocketFrame

    data class AfterPlaybackAction(
        val action: String,
        val streamTurnId: String? = null,
    ) : TogetherSocketFrame

    data class TtsFallback(
        val text: String,
        val displayText: String,
        val language: String = "",
    ) : TogetherSocketFrame

    data class CallTtsChanged(val enabled: Boolean) : TogetherSocketFrame
    data class CallTtsLanguageChanged(
        val language: String,
        val effectiveLanguage: String = "",
        val pluginLanguage: String = "",
    ) : TogetherSocketFrame
    data class StopAudio(val interrupted: Boolean = true) : TogetherSocketFrame
    data class SpeakingState(val companionSpeaking: Boolean) : TogetherSocketFrame
    data class StatusUpdate(val state: String, val text: String, val requestId: String? = null) : TogetherSocketFrame
    data class Transcript(
        val text: String,
        val fromCompanion: Boolean,
        val isDelta: Boolean = false,
        val memberId: String = "",
        val speakerLabel: String = "",
        val utteranceId: String = "",
        val replayed: Boolean = false,
        val streamTurnId: String = "",
        val replaceStreamBubble: Boolean = false,
    ) : TogetherSocketFrame

    data class PlaybackSync(
        val isPlaying: Boolean? = null,
        val positionMs: Long? = null,
        val mediaUrl: String? = null,
        val mediaTitle: String? = null,
        val audioUrl: String? = null,
        val durationSeconds: Double? = null,
        val requestId: String? = null,
    ) : TogetherSocketFrame

    class MediaAccess(
        val requestId: String,
        val offerId: String?,
        val expiresInSeconds: Int,
    ) : TogetherSocketFrame

    data class MediaReady(
        val url: String,
        val audioUrl: String = "",
        val title: String = "",
        val durationSeconds: Double = 0.0,
        val source: String = "",
        val resumeTimeSeconds: Double = 0.0,
        val qualityLabel: String = "",
        val requestId: String? = null,
        val accountMode: String? = null,
        val accountReason: String? = null,
    ) : TogetherSocketFrame

    data class CompanionComment(val text: String) : TogetherSocketFrame
    data class NovelUpdate(val frameType: String, val payload: JsonObject) : TogetherSocketFrame
    data class ModeChanged(val mode: String) : TogetherSocketFrame
    data class Pong(val timestampSeconds: Double?) : TogetherSocketFrame
    data class ErrorNotice(val message: String, val code: String? = null, val requestId: String? = null) : TogetherSocketFrame
}

/**
 * WebSocket transport for Together Voice/Video Call, Watch Together, and Read Together rooms.
 *
 * Wire protocol matches `private_companion` v7.4.0+ and Reality Mobile Gateway v2:
 * - Handshake URL preserves `/ws?ticket=<ticket>` extracted from `/join/<ticket>` or
 *   `/ws?resume=<resume_token>` on reconnect.
 * - Upgrade headers include `Origin` and `X-Together-Native-Client` (`android-v1` / `android-watch-v1`).
 * - Client local time metadata (`client_local_time`, `client_timezone`) injected on
 *   `audio_utterance`, `user_text`, and `call_idle`.
 * - Outbound/inbound frames sanitize `<pc_tts>` / `<tts>` XML tags & server placeholders cleanly.
 * - ALL DNS validation & Base64 encoding/decoding runs strictly on `Dispatchers.IO`.
 */
class TogetherSocketClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val hostValidator: IoHostValidator,
    private val auth: AuthRepository? = null,
) {

    // Sequential single-lane IO dispatcher guarantees strict FIFO WebSocket wire frame order
    // (e.g. `ready` always persists `resume_token` before an immediately following `audio` frame).
    private val inboundDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val ioScope = CoroutineScope(SupervisorJob() + inboundDispatcher)

    private val _frames = MutableSharedFlow<TogetherSocketFrame>(extraBufferCapacity = 64)
    val frames: SharedFlow<TogetherSocketFrame> = _frames.asSharedFlow()

    private val _disconnectEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val disconnectEvents: SharedFlow<String> = _disconnectEvents.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _resumeToken = MutableStateFlow<String?>(null)
    val resumeToken: StateFlow<String?> = _resumeToken.asStateFlow()

    private val _roomId = MutableStateFlow<String?>(null)
    val roomId: StateFlow<String?> = _roomId.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    private data class Room(
        val url: String,
        val pairing: String?,
        val header: String,
        val mode: String?,
        val gatewayOrigin: String?,
    )

    private val stateLock = Any()
    private var generation = 0L
    private var pairingWatch: Job? = null
    @Volatile private var room: Room? = null
    @Volatile private var opening: CompletableDeferred<TogetherSocketFrame.Ready>? = null
    @Volatile private var currentMember: TogetherSocketFrame.Ready? = null
    val isOwner: Boolean get() = currentMember?.memberRole == "owner"
    val onPairedGateway: Boolean get() = room?.gatewayOrigin != null && activeSocket() != null

    private fun currentPairing() = auth?.authState?.value?.takeIf { it.hasSession }?.pairingId

    private fun activeSocket(ownerOnly: Boolean = false): WebSocket? {
        val target = room ?: return null
        if (!_isConnected.value || target.pairing != currentPairing() || ownerOnly && !isOwner) return null
        return webSocket
    }

    private fun isCurrent(socket: WebSocket): Boolean = synchronized(stateLock) {
        webSocket === socket && room?.pairing == currentPairing()
    }

    suspend fun connect(
        roomUrl: String,
        sessionToken: String? = null,
        resumeToken: String? = null,
        nativeClientHeader: String = CLIENT_HEADER_CALL,
        expectedMode: String? = null,
    ): Result<Unit> = establish(
        roomUrl, sessionToken, resumeToken, nativeClientHeader, expectedMode, 10_000L,
    ).map { Unit }

    suspend fun openAndAwaitReady(
        roomUrl: String,
        sessionToken: String? = null,
        timeoutMs: Long = 10_000L,
        nativeClientHeader: String = CLIENT_HEADER_CALL,
        expectedMode: String? = null,
    ): Result<TogetherSocketFrame.Ready> = establish(
        roomUrl, sessionToken, null, nativeClientHeader, expectedMode, timeoutMs,
    )

    private suspend fun establish(
        roomUrl: String,
        sessionToken: String?,
        resumeToken: String?,
        header: String,
        expectedMode: String?,
        timeoutMs: Long,
        previous: Room? = null,
    ): Result<TogetherSocketFrame.Ready> {
        val pairing = currentPairing()
        val attempt = synchronized(stateLock) {
            if (previous != null && (room !== previous || previous.pairing != pairing)) {
                return Result.failure(IllegalStateException("配对已变化，请重新进入房间"))
            }
            closeLocked(clearResumeState = previous == null)
            ++generation
        }
        val waiting = CompletableDeferred<TogetherSocketFrame.Ready>()
        var established = false
        var unrecoverableFailure = false
        try {
            val verified = hostValidator.validateUrl(roomUrl).getOrThrow()
            val url = hostValidator.validateUrl(deriveTogetherWebSocketUrl(verified, resumeToken)).getOrThrow()
            val uri = URI(url)
            require(uri.userInfo == null)
            val origin = (if (uri.scheme == "wss") "https" else "http") + "://" + uri.rawAuthority
            val base = auth?.getGatewayBaseUrl().orEmpty()
            val sameOrigin = SafeWebViewOriginGuard.isSameOrigin(SafeWebViewOriginGuard.extractOrigin(base), origin)
            // No URL, caller-supplied token or private IP is proof of the paired origin.
            val token = if (sameOrigin && pairing != null) auth?.getActiveSessionToken() else null
            if (sameOrigin && !sessionToken.isNullOrBlank() && sessionToken != token) {
                unrecoverableFailure = true
                return Result.failure(IllegalStateException("登录状态已变化，请重新进入房间"))
            }
            if (token.isNullOrBlank() && uri.rawQuery.orEmpty().split('&').none {
                    it.substringBefore('=') in setOf("ticket", "resume") && it.substringAfter('=', "").isNotBlank()
                }
            ) {
                unrecoverableFailure = true
                return Result.failure(IllegalStateException("房间票据已失效，请重新进入"))
            }
            val target = Room(verified, pairing, header, expectedMode, base.takeIf { sameOrigin })
            val request = Request.Builder()
                .url(url)
                .header("Origin", origin)
                .header(HEADER_NATIVE_CLIENT, header.ifBlank { CLIENT_HEADER_CALL })
                .apply {
                    if (!token.isNullOrBlank()) {
                        header("Authorization", "Bearer $token")
                        header("X-Companion-Mobile-Token", token)
                    }
                }.build()
            synchronized(stateLock) {
                check(attempt == generation && currentPairing() == pairing) { "配对已变化，请重新进入房间" }
                room = target
                opening = waiting
                webSocket = okHttpClient.newWebSocket(request, listener)
                if (auth != null) {
                    pairingWatch = ioScope.launch {
                        auth.authState.first { state -> state.pairingId.takeIf { state.hasSession } != pairing }
                        synchronized(stateLock) {
                            if (attempt == generation) {
                                closeLocked(true)
                                _disconnectEvents.tryEmit("配对已变化，请重新进入房间")
                            }
                        }
                    }
                }
            }
            val ready = withTimeoutOrNull(timeoutMs) { waiting.await() }
                ?: throw IllegalStateException("房间暂未就绪，请稍后重试")
            check(room === target && currentPairing() == pairing && _isConnected.value) { "房间已关闭" }
            established = true
            return Result.success(ready)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is TogetherHandshakeHttpException && failure.httpCode in UNRECOVERABLE_HTTP_CODES) {
                unrecoverableFailure = true
            }
            return Result.failure(failure)
        } finally {
            synchronized(stateLock) {
                if (generation == attempt && !established) {
                    closeLocked(clearResumeState = previous == null || unrecoverableFailure)
                }
            }
        }
    }

    suspend fun reconnect(sessionTokenOverride: String? = null): Result<Unit> {
        val previous = room ?: return Result.failure(IllegalStateException("尚未建立房间连接"))
        val ticket = _resumeToken.value ?: return Result.failure(IllegalStateException("请重新进入房间"))
        val active = auth?.getGatewayBaseUrl()?.trimEnd('/')
        val target = if (previous.gatewayOrigin != null && !active.isNullOrBlank() && active != previous.gatewayOrigin) {
            val original = URI(previous.url)
            active + original.rawPath + original.rawQuery?.let { "?$it" }.orEmpty()
        } else previous.url
        return establish(
            target, sessionTokenOverride, ticket, previous.header, previous.mode, 10_000L, previous,
        ).map { Unit }
    }

    fun disconnect(clearResumeState: Boolean = true) = synchronized(stateLock) {
        closeLocked(clearResumeState)
    }

    private fun closeLocked(clearResumeState: Boolean) {
        generation++
        pairingWatch?.cancel()
        pairingWatch = null
        val socket = webSocket
        webSocket = null
        opening?.completeExceptionally(IllegalStateException("房间连接已取消"))
        opening = null
        currentMember = null
        _isConnected.value = false
        if (clearResumeState) {
            _resumeToken.value = null
            _roomId.value = null
            room = null
        }
        socket?.close(1000, "client_disconnect")
    }

    suspend fun sendCallState(active: Boolean) = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        val payload = buildJsonObject {
            put("type", "call_state")
            put("active", active)
        }.toString()
        socket.send(payload)
    }

    suspend fun sendCallActivity() = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        socket.send("""{"type":"call_activity"}""")
    }

    suspend fun sendCallIdle() = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext
        socket.send(buildCallIdlePayload())
    }

    suspend fun sendAudioUtterance(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav",
        frameJpegBytes: ByteArray? = null,
        utteranceId: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext false
        if (audioBytes.isEmpty()) return@withContext false
        val payload = buildAudioUtterancePayload(
            audioBytes = audioBytes,
            mimeType = mimeType,
            frameJpegBytes = frameJpegBytes,
            utteranceId = utteranceId,
        )
        socket.send(payload)
    }

    suspend fun sendPcmAudioChunk(
        pcmBytes: ByteArray,
        sampleRate: Int = 16000,
        frameJpegBytes: ByteArray? = null,
        utteranceId: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        if (pcmBytes.isEmpty()) return@withContext false
        val wavBytes = wrapPcm16AsWav(pcmBytes = pcmBytes, sampleRate = sampleRate, channels = 1)
        sendAudioUtterance(
            audioBytes = wavBytes,
            mimeType = "audio/wav",
            frameJpegBytes = frameJpegBytes,
            utteranceId = utteranceId,
        )
    }

    suspend fun sendVideoFrame(jpegBytes: ByteArray) = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        if (jpegBytes.isEmpty()) return@withContext
        socket.send(buildCallFramePayload(jpegBytes))
    }

    suspend fun sendCallFrameActive(active: Boolean) = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        val payload = buildJsonObject {
            put("type", "call_frame")
            put("active", active)
        }.toString()
        socket.send(payload)
    }

    suspend fun sendCallCameraInactive() = sendCallFrameActive(false)

    suspend fun sendTextPrompt(
        text: String,
        selectedText: String? = null,
        mediaState: WatchMediaStatePayload? = null,
        frameJpegBytes: ByteArray? = null,
        source: String? = "android_native",
        utteranceId: String = UUID.randomUUID().toString(),
        readerPosition: ReaderPosition? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext false
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext false
        socket.send(
            buildUserTextPayload(
                text = trimmed,
                selectedText = selectedText,
                mediaState = mediaState.takeIf { isOwner },
                utteranceId = utteranceId,
                readerPosition = readerPosition,
                frameJpegBytes = frameJpegBytes,
                source = source,
            )
        )
    }

    suspend fun sendPlaybackSync(
        isPlaying: Boolean,
        positionMs: Long,
        title: String,
        durationMs: Long = 0L,
        event: String? = null,
        source: String = "url",
        playbackRate: Float = 1.0f,
    ) = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext
        socket.send(
            buildPlayerStatePayload(
                isPlaying = isPlaying,
                positionMs = positionMs,
                title = title,
                durationMs = durationMs,
                event = event,
                source = source,
                playbackRate = playbackRate,
            )
        )
    }

    suspend fun sendWatchComment(
        text: String,
        mediaState: WatchMediaStatePayload? = null,
        frameJpegBytes: ByteArray? = null,
    ) = sendTextPrompt(
        text = text,
        selectedText = null,
        mediaState = mediaState,
        frameJpegBytes = frameJpegBytes.takeIf { isOwner },
        source = "android_native",
    )

    suspend fun sendWatchFrame(
        jpegBytes: ByteArray,
        trigger: String = "manual",
        capturedAtSeconds: Double = 0.0,
        sceneScore: Double = 0.0,
        mediaState: WatchMediaStatePayload? = null,
    ) = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext
        if (jpegBytes.isEmpty()) return@withContext
        socket.send(
            buildWatchFramePayload(
                jpegBytes = jpegBytes,
                trigger = trigger,
                capturedAtSeconds = capturedAtSeconds,
                sceneScore = sceneScore,
                mediaState = mediaState,
            )
        )
    }

    suspend fun requestMediaAccess(): WatchMediaOffer? {
        val socket = activeSocket(ownerOnly = true) ?: return null
        if (!onPairedGateway || currentMember?.mode != "watch") return null
        val requestId = UUID.randomUUID().toString()
        val request = buildJsonObject {
            put("type", "media_access")
            put("request_id", requestId)
        }
        val offer = withTimeoutOrNull(4_000L) {
            val response = async(start = CoroutineStart.UNDISPATCHED) {
                frames.filterIsInstance<TogetherSocketFrame.MediaAccess>().first { it.requestId == requestId }
            }
            if (!socket.send(request.toString())) {
                response.cancel()
                return@withTimeoutOrNull null
            }
            response.await()
        } ?: return null
        val id = offer.offerId ?: return null
        if (socket !== activeSocket(ownerOnly = true)) return null
        return WatchMediaOffer(id, offer.expiresInSeconds) {
            socket === activeSocket(ownerOnly = true)
        }
    }

    suspend fun sendResolveMedia(url: String, requestId: String, offer: WatchMediaOffer? = null): Boolean =
        withContext(Dispatchers.IO) {
            val socket = activeSocket(ownerOnly = true) ?: return@withContext false
            val clean = url.trim()
            if (clean.isEmpty()) return@withContext false
            val payload = buildJsonObject {
                put("type", "resolve_media")
                put("request_id", requestId)
                put("url", clean)
                if (onPairedGateway) offer?.take()?.let { put("offer_id", it) }
            }
            socket.send(payload.toString())
        }

    /** Resolve room-local media against the verified room mount, without copying the join ticket. */
    internal fun roomMediaUrl(value: String): String? {
        val address = runCatching { URI(value.trim()) }.getOrNull() ?: return null
        if (address.isAbsolute) {
            return value.takeIf { address.scheme in setOf("http", "https") &&
                address.host != null && address.rawUserInfo == null }
        }
        if (!ROOM_MEDIA_PATH.matches(value)) return null
        val target = room ?: return null
        val ws = URI(deriveTogetherWebSocketUrl(target.url, null))
        val scheme = if (ws.scheme == "wss") "https" else "http"
        return "$scheme://${ws.rawAuthority}${ws.rawPath.removeSuffix("/ws")}$value"
    }

    suspend fun sendNovelLibraryRequest() = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        socket.send("""{"type":"novel_library_request"}""")
    }

    suspend fun sendNovelOpen(
        bookId: String,
        chapterIndex: Int = 0,
        navigationSequence: Int = 0,
    ) = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        val payload = buildJsonObject {
            put("type", "novel_open")
            put("book_id", bookId)
            put("chapter_index", chapterIndex.coerceAtLeast(0))
            if (navigationSequence > 0) {
                put("navigation_sequence", navigationSequence)
            }
        }.toString()
        socket.send(payload)
    }

    suspend fun sendNovelChapterRequest(
        bookId: String,
        chapterIndex: Int,
        navigationSequence: Int = 0,
    ) = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        val payload = buildJsonObject {
            put("type", "novel_chapter_request")
            put("book_id", bookId)
            put("chapter_index", chapterIndex.coerceAtLeast(0))
            if (navigationSequence > 0) {
                put("navigation_sequence", navigationSequence)
            }
        }.toString()
        socket.send(payload)
    }

    suspend fun sendNovelProgress(
        bookId: String,
        chapterIndex: Int,
        paragraphIndex: Int,
        progressSequence: Int = 0,
    ) = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext
        val payload = buildJsonObject {
            put("type", "novel_progress")
            put("book_id", bookId)
            put("chapter_index", chapterIndex.coerceAtLeast(0))
            put("paragraph_index", paragraphIndex.coerceAtLeast(0))
            if (progressSequence > 0) {
                put("progress_sequence", progressSequence)
            }
        }.toString()
        socket.send(payload)
    }

    suspend fun sendInterrupt() = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        socket.send("""{"type":"interrupt"}""")
    }

    suspend fun sendPing() = withContext(Dispatchers.IO) {
        val socket = activeSocket() ?: return@withContext
        socket.send("""{"type":"ping"}""")
    }

    suspend fun sendSetMode(mode: String) = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext
        val payload = buildJsonObject {
            put("type", "set_mode")
            put("mode", mode)
        }.toString()
        socket.send(payload)
    }

    suspend fun sendSetCallTts(enabled: Boolean) = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext
        val payload = buildJsonObject {
            put("type", "set_call_tts")
            put("enabled", enabled)
        }.toString()
        socket.send(payload)
    }

    suspend fun sendSetCallTtsLanguage(language: String): Boolean = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext false
        socket.send(buildSetCallTtsLanguagePayload(language))
    }

    internal fun buildSetCallTtsLanguagePayload(language: String): String = buildJsonObject {
        put("type", "set_call_tts_language")
        put("language", language.trim().ifBlank { "follow_plugin_tts" })
    }.toString()

    suspend fun sendSetWatchTts(enabled: Boolean) = withContext(Dispatchers.IO) {
        val socket = activeSocket(ownerOnly = true) ?: return@withContext
        val payload = buildJsonObject {
            put("type", "set_watch_tts")
            put("enabled", enabled)
        }.toString()
        socket.send(payload)
    }

    private val listener = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            ioScope.launch {
                if (isCurrent(webSocket)) decodeTextFrameOnIo(text, webSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            ioScope.launch {
                if (!isCurrent(webSocket) || !_isConnected.value) return@launch
                _frames.emit(TogetherSocketFrame.AudioChunk(bytes.toByteArray(), "audio/pcm", isRawPcm = true))
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            ended(webSocket, "房间连接已关闭")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            ended(webSocket, "房间连接已关闭")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val httpCode = response?.code
            val message = if (httpCode != null) {
                "房间连接被拒绝 (HTTP $httpCode)"
            } else {
                NetworkErrorFormatter.formatThrowable(t).message
            }
            ended(webSocket, message, httpCode)
        }

        private fun ended(socket: WebSocket, message: String, httpCode: Int? = null) = synchronized(stateLock) {
            if (!isCurrent(socket)) return@synchronized
            val wasReady = _isConnected.value
            if (!wasReady && httpCode != null) {
                opening?.completeExceptionally(TogetherHandshakeHttpException(httpCode, message))
            }
            val clearResume = !wasReady && (httpCode in UNRECOVERABLE_HTTP_CODES || _resumeToken.value.isNullOrBlank())
            closeLocked(clearResumeState = clearResume)
            if (wasReady) _disconnectEvents.tryEmit(message)
            Unit
        }
    }

    internal suspend fun decodeTextFrameOnIo(rawText: String, source: WebSocket? = null) {
        val root = runCatching { json.parseToJsonElement(rawText).jsonObject }.getOrNull() ?: return
        val type = root.stringField("type").orEmpty().lowercase()
        val dataObj = (root["data"] as? JsonObject) ?: root
        if (source != null && !isCurrent(source)) return
        if (source != null && !_isConnected.value && type != "ready") {
            if (type in setOf("error", "error_notice")) {
                opening?.completeExceptionally(IllegalStateException("房间拒绝了连接，请重新进入"))
            }
            return
        }

        fun transcript(text: String, fromCompanion: Boolean, isDelta: Boolean = false) =
            TogetherSocketFrame.Transcript(
                text = text,
                fromCompanion = fromCompanion,
                isDelta = isDelta,
                memberId = dataObj.stringField("member_id").orEmpty(),
                speakerLabel = dataObj.stringField("speaker_label").orEmpty(),
                utteranceId = dataObj.stringField("utterance_id") ?: root.stringField("utterance_id").orEmpty(),
                replayed = (dataObj["replayed"] ?: root["replayed"])?.jsonPrimitive?.booleanOrNull == true,
            )

        when (type) {
            "ready" -> {
                val resume = root.stringField("resume_token").orEmpty()
                val roomObj = root["room"] as? JsonObject
                val callObj = roomObj?.get("call") as? JsonObject
                val id = roomObj?.stringField("room_id")
                    ?: roomObj?.stringField("id")
                    ?: root.stringField("room_id")
                    .orEmpty()
                val mode = roomObj?.stringField("mode")
                    ?: roomObj?.stringField("room_mode")
                    ?: root.stringField("room_mode")
                    ?: root.stringField("mode")
                    .orEmpty()
                val resumed = root["resumed"]?.jsonPrimitive?.booleanOrNull ?: false
                val memberRole = root.stringField("member_role").orEmpty()
                val companionName = roomObj?.stringField("bot_name")
                    ?: roomObj?.stringField("role_name")
                    ?: root.stringField("bot_name")
                    .orEmpty()
                val idleSec = (callObj?.get("idle_seconds")?.jsonPrimitive?.intOrNull ?: 120).coerceIn(30, 600)
                val ttsEnabled = callObj?.get("tts_enabled")?.jsonPrimitive?.booleanOrNull ?: true
                val ttsLanguage = callObj?.stringField("tts_language")
                    ?: root.stringField("tts_language")
                    ?: "follow_plugin_tts"
                val effectiveTtsLanguage = callObj?.stringField("effective_tts_language")
                    ?: root.stringField("effective_tts_language")
                    .orEmpty()
                val pluginTtsLanguage = callObj?.stringField("plugin_tts_language")
                    ?: root.stringField("plugin_tts_language")
                    .orEmpty()

                val ready = TogetherSocketFrame.Ready(
                    resumeToken = resume,
                    roomId = id,
                    mode = mode,
                    resumed = resumed,
                    memberRole = memberRole,
                    companionName = companionName,
                    callIdleSeconds = idleSec,
                    callTtsEnabled = ttsEnabled,
                    callTtsLanguage = ttsLanguage,
                    effectiveTtsLanguage = effectiveTtsLanguage,
                    pluginTtsLanguage = pluginTtsLanguage,
                    memberId = root.stringField("member_id").orEmpty(),
                )
                synchronized(stateLock) {
                    if (source != null && !isCurrent(source)) return
                    val expected = room?.mode
                    if (source != null && (resume.isBlank() || id.isBlank() ||
                            (expected != null && !mode.equals(expected, ignoreCase = true)) ||
                            (_roomId.value != null && id != _roomId.value))
                    ) {
                        opening?.completeExceptionally(IllegalStateException("房间身份或类型不匹配，请重新进入"))
                        return
                    }
                    _resumeToken.value = resume.takeIf { it.isNotBlank() }
                    _roomId.value = id.takeIf { it.isNotBlank() }
                    currentMember = ready
                    if (source != null) {
                        _isConnected.value = true
                        opening?.complete(ready)
                        opening = null
                    }
                }
                _frames.emit(ready)
            }

            "call_tts" -> {
                val enabled = root["enabled"]?.jsonPrimitive?.booleanOrNull
                    ?: dataObj["enabled"]?.jsonPrimitive?.booleanOrNull
                    ?: true
                _frames.emit(TogetherSocketFrame.CallTtsChanged(enabled))
            }

            "call_tts_language" -> {
                val lang = root.stringField("language")
                    ?: dataObj.stringField("language")
                    ?: "follow_plugin_tts"
                val effective = root.stringField("effective_language")
                    ?: dataObj.stringField("effective_language")
                    .orEmpty()
                val pluginLang = root.stringField("plugin_language")
                    ?: dataObj.stringField("plugin_language")
                    .orEmpty()
                _frames.emit(
                    TogetherSocketFrame.CallTtsLanguageChanged(
                        language = lang,
                        effectiveLanguage = effective,
                        pluginLanguage = pluginLang,
                    )
                )
            }

            "audio", "audio_chunk", "tts_audio", "companion_audio" -> {
                val topLevelDataString = (root["data"] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                val b64 = topLevelDataString
                    ?: dataObj.stringField("audio_base64")
                    ?: dataObj.stringField("audio")
                    ?: dataObj.stringField("data_base64")
                val captionsOnly = currentMember?.mode == "novel" ||
                    (dataObj["replayed"] ?: root["replayed"])?.jsonPrimitive?.booleanOrNull == true
                val decoded = if (!captionsOnly && !b64.isNullOrBlank() && rawText.utf8Size() < PROXY_FRAME_BYTES) {
                    runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                } else null
                val mime = root.stringField("mime")
                    ?: dataObj.stringField("mime")
                    ?: dataObj.stringField("mime_type")
                    ?: dataObj.stringField("format")
                    ?: "audio/wav"
                val sampleRate = dataObj["sample_rate"]?.jsonPrimitive?.intOrNull ?: 24000
                val isPcm = mime.contains("pcm", ignoreCase = true)
                val spokenText = TogetherTextSanitizer.cleanForDisplay(
                    root.stringField("text") ?: dataObj.stringField("text"),
                ).takeIf { it.isNotBlank() }
                val rawDisplay = root.stringField("display_text")
                    ?: dataObj.stringField("display_text")
                    ?: spokenText
                val cleanDisplay = TogetherTextSanitizer.cleanForDisplay(rawDisplay).takeIf { it.isNotBlank() }
                val afterAction = root.stringField("after_playback_action")
                    ?: dataObj.stringField("after_playback_action")
                val seq = (root["seq"] ?: dataObj["seq"])?.jsonPrimitive?.intOrNull
                val streamTurnId = root.stringField("stream_turn_id")
                    ?: dataObj.stringField("stream_turn_id")
                val streamFinal = (root["stream_final"] ?: dataObj["stream_final"])
                    ?.jsonPrimitive?.booleanOrNull == true
                if (decoded != null && decoded.isNotEmpty()) _frames.emit(
                    TogetherSocketFrame.AudioChunk(
                        bytes = decoded,
                        mimeType = mime,
                        sampleRate = sampleRate,
                        isRawPcm = isPcm,
                        text = spokenText,
                        displayText = cleanDisplay,
                        afterPlaybackAction = afterAction,
                        seq = seq,
                        streamTurnId = streamTurnId,
                        streamFinal = streamFinal,
                    )
                )
                if (!cleanDisplay.isNullOrBlank()) {
                    _frames.emit(
                        transcript(text = cleanDisplay, fromCompanion = true).copy(
                            streamTurnId = streamTurnId.orEmpty(),
                        )
                    )
                    _frames.emit(TogetherSocketFrame.CompanionComment(cleanDisplay))
                }
            }

            "after_playback_action" -> {
                val action = dataObj.stringField("action")
                    ?: root.stringField("action")
                    ?: return
                val streamTurnId = dataObj.stringField("stream_turn_id")
                    ?: root.stringField("stream_turn_id")
                _frames.emit(
                    TogetherSocketFrame.AfterPlaybackAction(
                        action = action,
                        streamTurnId = streamTurnId,
                    )
                )
            }

            "tts_fallback" -> {
                val spoken = TogetherTextSanitizer.cleanForDisplay(
                    dataObj.stringField("text") ?: root.stringField("text"),
                )
                val display = TogetherTextSanitizer.cleanForDisplay(
                    dataObj.stringField("display_text")
                        ?: root.stringField("display_text")
                        ?: spoken,
                )
                val language = dataObj.stringField("language")
                    ?: root.stringField("language")
                    .orEmpty()
                val effective = display.ifBlank { spoken }
                if (effective.isNotBlank()) {
                    _frames.emit(
                        TogetherSocketFrame.TtsFallback(
                            text = spoken.ifBlank { effective },
                            displayText = effective,
                            language = language,
                        )
                    )
                    _frames.emit(transcript(text = effective, fromCompanion = true))
                    _frames.emit(TogetherSocketFrame.CompanionComment(effective))
                }
            }

            "stop_audio" -> {
                val interrupted = dataObj["interrupted"]?.jsonPrimitive?.booleanOrNull ?: true
                _frames.emit(TogetherSocketFrame.StopAudio(interrupted = interrupted))
                _frames.emit(TogetherSocketFrame.SpeakingState(companionSpeaking = false))
            }

            "status" -> {
                val state = dataObj.stringField("state").orEmpty()
                val text = TogetherTextSanitizer.cleanForDisplay(dataObj.stringField("text"))
                _frames.emit(TogetherSocketFrame.StatusUpdate(state = state, text = text))
                when (state.lowercase()) {
                    "speaking" -> _frames.emit(TogetherSocketFrame.SpeakingState(true))
                    "listening", "idle" -> _frames.emit(TogetherSocketFrame.SpeakingState(false))
                }
            }

            "speaking", "companion_speaking", "tts_state" -> {
                val speaking = dataObj["speaking"]?.jsonPrimitive?.booleanOrNull
                    ?: dataObj["is_speaking"]?.jsonPrimitive?.booleanOrNull
                    ?: false
                _frames.emit(TogetherSocketFrame.SpeakingState(speaking))
            }

            "user_text", "transcript", "asr", "user_transcript" -> {
                val text = dataObj.stringField("text") ?: dataObj.stringField("transcript") ?: return
                val clean = TogetherTextSanitizer.cleanForDisplay(text)
                if (clean.isNotBlank()) {
                    _frames.emit(transcript(clean, fromCompanion = false))
                }
            }

            "bot_delta" -> {
                val text = dataObj.stringField("text") ?: return
                _frames.emit(transcript(text = text, fromCompanion = true, isDelta = true))
            }

            "bot_text", "reply", "companion_reply", "assistant_text", "chat" -> {
                val raw = dataObj.stringField("display_text")
                    ?: dataObj.stringField("text")
                    ?: dataObj.stringField("message")
                    ?: return
                val clean = TogetherTextSanitizer.cleanForDisplay(raw)
                if (clean.isBlank()) return
                val role = dataObj.stringField("role").orEmpty()
                val fromCompanion = if (type == "chat") role != "user" else true
                val streamTurnId = (dataObj.stringField("stream_turn_id")
                    ?: root.stringField("stream_turn_id")).orEmpty()
                val replaceStreamBubble = (dataObj["replace_stream_bubble"] ?: root["replace_stream_bubble"])
                    ?.jsonPrimitive?.booleanOrNull == true
                _frames.emit(
                    transcript(text = clean, fromCompanion = fromCompanion).copy(
                        streamTurnId = streamTurnId,
                        replaceStreamBubble = replaceStreamBubble,
                    )
                )
                if (fromCompanion && !replaceStreamBubble) {
                    _frames.emit(TogetherSocketFrame.CompanionComment(clean))
                }
            }

            "comment", "companion_comment" -> {
                val raw = dataObj.stringField("text") ?: dataObj.stringField("comment") ?: return
                val clean = TogetherTextSanitizer.cleanForDisplay(raw)
                if (clean.isNotBlank()) {
                    _frames.emit(TogetherSocketFrame.CompanionComment(clean))
                }
            }

            "media_access" -> {
                val id = (dataObj["offer_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val available = (dataObj["available"] as? JsonPrimitive)?.let { !it.isString && it.booleanOrNull == true }
                val seconds = (dataObj["expires_in_seconds"] as? JsonPrimitive)?.intOrNull ?: 0
                _frames.emit(TogetherSocketFrame.MediaAccess(
                    requestId = dataObj.stringField("request_id") ?: return,
                    offerId = id?.takeIf { available == true && it.isNotBlank() && it.length <= 256 && seconds in 1..120 },
                    expiresInSeconds = seconds,
                ))
            }

            "media_ready" -> {
                val url = dataObj.stringField("url").orEmpty()
                val audioUrl = dataObj.stringField("audio_url").orEmpty()
                val title = dataObj.stringField("title").orEmpty()
                val duration = dataObj["duration"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
                val source = dataObj.stringField("source").orEmpty()
                val resumeTime = dataObj["resume_time"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
                val qualityLabel = dataObj.stringField("quality_label").orEmpty()
                _frames.emit(
                    TogetherSocketFrame.MediaReady(
                        url = url,
                        audioUrl = audioUrl,
                        title = title,
                        durationSeconds = duration,
                        source = source,
                        resumeTimeSeconds = resumeTime,
                        qualityLabel = qualityLabel,
                        requestId = dataObj.stringField("request_id"),
                        accountMode = dataObj.stringField("account_mode"),
                        accountReason = dataObj.stringField("account_reason"),
                    )
                )
                _frames.emit(
                    TogetherSocketFrame.PlaybackSync(
                        requestId = dataObj.stringField("request_id"),
                        positionMs = (resumeTime * 1000.0).toLong().takeIf { it > 0L },
                        mediaUrl = url.takeIf { it.isNotBlank() },
                        mediaTitle = title.takeIf { it.isNotBlank() },
                        audioUrl = audioUrl.takeIf { it.isNotBlank() },
                        durationSeconds = duration.takeIf { it > 0.0 },
                    )
                )
            }

            "media_resolving" -> {
                val text = dataObj.stringField("message") ?: dataObj.stringField("text") ?: "正在解析视频…"
                _frames.emit(TogetherSocketFrame.StatusUpdate(state = "media_resolving", text = text, requestId = dataObj.stringField("request_id")))
            }

            "media_error", "error" -> {
                val msg = NetworkErrorFormatter.sanitizeRawMessage(
                    dataObj.stringField("message") ?: dataObj.stringField("text") ?: "房间发生异常",
                ).ifBlank { "房间发生异常" }
                val code = dataObj.stringField("code")
                _frames.emit(TogetherSocketFrame.ErrorNotice(message = msg, code = code, requestId = dataObj.stringField("request_id")))
            }

            "notice" -> {
                val raw = dataObj.stringField("message") ?: dataObj.stringField("text") ?: return
                val msg = TogetherTextSanitizer.cleanForDisplay(raw)
                if (msg.isNotBlank()) {
                    _frames.emit(TogetherSocketFrame.StatusUpdate(state = "notice", text = msg))
                }
            }

            "novel_library", "novel_chapter", "novel_state" -> {
                _frames.emit(TogetherSocketFrame.NovelUpdate(frameType = type, payload = root))
            }

            "mode" -> {
                val mode = dataObj.stringField("mode") ?: return
                _frames.emit(TogetherSocketFrame.ModeChanged(mode))
            }

            "pong" -> {
                val ts = dataObj["ts"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                _frames.emit(TogetherSocketFrame.Pong(ts))
            }

            "playback_sync", "sync", "watch_sync" -> {
                val isPlaying = dataObj["is_playing"]?.jsonPrimitive?.booleanOrNull
                val posMs = dataObj["position_ms"]?.jsonPrimitive?.longOrNull
                val mediaUrl = dataObj.stringField("media_url") ?: dataObj.stringField("url")
                val title = dataObj.stringField("title") ?: dataObj.stringField("media_title")
                _frames.emit(
                    TogetherSocketFrame.PlaybackSync(
                        isPlaying = isPlaying,
                        positionMs = posMs,
                        mediaUrl = mediaUrl,
                        mediaTitle = title,
                    )
                )
            }
        }
    }

    internal fun deriveTogetherWebSocketUrl(
        roomUrl: String,
        resumeToken: String? = null,
    ): String {
        val uri = URI(roomUrl)
        val wsScheme = when (uri.scheme?.lowercase()) {
            "https", "wss" -> "wss"
            else -> "ws"
        }
        val rawHost = PrivateNetworkPolicy.extractHost(uri)
            ?: throw IllegalArgumentException("房间地址缺少有效主机名")
        val hostPart = if (rawHost.contains(':') && !rawHost.startsWith("[")) "[$rawHost]" else rawHost
        val explicitPort = PrivateNetworkPolicy.extractPort(uri)
        val portPart = if (explicitPort > 0) ":$explicitPort" else ""
        val path = uri.rawPath.orEmpty()

        val extractedTicket = extractJoinTicket(path)
        val wsPath = when {
            path.endsWith("/ws") -> path
            else -> {
                // Preserve reverse-proxy mount prefix before `/room/`, `/native/`, or `/join/`
                // e.g. `/companion/join/abc` -> `/companion/ws`, `/join/abc` -> `/ws`
                val markerIdx = listOf("/room/", "/native/", "/join/")
                    .map { marker -> path.indexOf(marker) }
                    .filter { it >= 0 }
                    .minOrNull()
                if (markerIdx != null) {
                    val prefix = path.substring(0, markerIdx).trimEnd('/')
                    val isLegacyPluginMobilePrefix = prefix.equals("/astrbot_plugin_reality_companion/mobile", ignoreCase = true) ||
                        prefix.equals("/astrbot_plugin_private_companion/mobile", ignoreCase = true)
                    if (prefix.isEmpty() || isLegacyPluginMobilePrefix) "/ws" else "$prefix/ws"
                } else {
                    "${path.trimEnd('/')}/ws"
                }
            }
        }

        val queryParts = mutableListOf<String>()
        var hasTicket = false
        var hasResume = false

        val cleanResume = resumeToken?.trim()?.takeIf { it.isNotEmpty() }
        uri.rawQuery?.takeIf { it.isNotBlank() }?.split("&")?.forEach { part ->
            if (part.isBlank()) return@forEach
            val key = part.substringBefore("=").lowercase()
            if (key == "token" || key == "session_token") return@forEach
            if (cleanResume != null && (key == "ticket" || key == "resume")) {
                return@forEach
            }
            if (key == "ticket") hasTicket = true
            if (key == "resume") hasResume = true
            queryParts += part
        }

        if (cleanResume != null) {
            queryParts += "resume=${urlEncode(cleanResume)}"
        } else if (!hasResume && !hasTicket && !extractedTicket.isNullOrBlank()) {
            queryParts += "ticket=$extractedTicket"
        }

        val querySuffix = if (queryParts.isNotEmpty()) "?${queryParts.joinToString("&")}" else ""
        return "$wsScheme://$hostPart$portPart$wsPath$querySuffix"
    }

    internal fun buildCallIdlePayload(
        localTime: String = OffsetDateTime.now().toString(),
        timezone: String = ZoneId.systemDefault().id,
    ): String = buildJsonObject {
        put("type", "call_idle")
        put("client_local_time", localTime)
        put("client_timezone", timezone)
    }.toString()

    internal fun buildAudioUtterancePayload(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav",
        frameJpegBytes: ByteArray? = null,
        utteranceId: String? = null,
        localTime: String = OffsetDateTime.now().toString(),
        timezone: String = ZoneId.systemDefault().id,
    ): String {
        val encodedAudio = Base64.getEncoder().encodeToString(audioBytes)
        val encodedFrame = frameJpegBytes?.takeIf { it.isNotEmpty() }?.let {
            "data:image/jpeg;base64,${Base64.getEncoder().encodeToString(it)}"
        }
        val effectiveId = utteranceId?.trim()?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString().replace("-", "")
        return buildJsonObject {
            put("type", "audio_utterance")
            put("data", encodedAudio)
            put("mime", mimeType)
            put("utterance_id", effectiveId)
            put("client_local_time", localTime)
            put("client_timezone", timezone)
            if (encodedFrame != null) {
                put("frame", encodedFrame)
            }
        }.toString()
    }

    internal fun buildCallFramePayload(jpegBytes: ByteArray): String {
        val encoded = Base64.getEncoder().encodeToString(jpegBytes)
        return buildJsonObject {
            put("type", "call_frame")
            put("active", true)
            put("image", "data:image/jpeg;base64,$encoded")
        }.toString()
    }

    internal fun buildUserTextPayload(
        text: String,
        selectedText: String? = null,
        mediaState: WatchMediaStatePayload? = null,
        frameJpegBytes: ByteArray? = null,
        source: String? = "android_native",
        utteranceId: String = UUID.randomUUID().toString(),
        readerPosition: ReaderPosition? = null,
        localTime: String = OffsetDateTime.now().toString(),
        timezone: String = ZoneId.systemDefault().id,
    ): String {
        val encodedFrame = frameJpegBytes?.takeIf { it.isNotEmpty() }?.let {
            "data:image/jpeg;base64,${Base64.getEncoder().encodeToString(it)}"
        }
        return buildJsonObject {
            put("type", "user_text")
            put("utterance_id", utteranceId)
            if (readerPosition != null) {
                put("book_id", readerPosition.bookId)
                put("chapter_index", readerPosition.chapter)
                put("paragraph_index", readerPosition.paragraph)
            }
            put("text", text)
            if (!source.isNullOrBlank()) {
                put("source", source)
                if (source == "reader_input") put("text_only", true)
            }
            put("client_local_time", localTime)
            put("client_timezone", timezone)
            if (!selectedText.isNullOrBlank()) {
                put("selected_text", selectedText)
            }
            if (mediaState != null) {
                put("state", mediaState.toJsonObject())
            }
            if (encodedFrame != null) {
                put("frame", encodedFrame)
            }
        }.toString()
    }

    internal fun buildPlayerStatePayload(
        isPlaying: Boolean,
        positionMs: Long,
        title: String,
        durationMs: Long = 0L,
        event: String? = null,
        source: String = "url",
        playbackRate: Float = 1.0f,
    ): String {
        val normalizedEvent = event?.trim()?.lowercase()
        val resolvedEvent = when (normalizedEvent) {
            "seek", "seeked" -> "seeked"
            "play", "pause", "ended", "loaded" -> normalizedEvent
            else -> if (isPlaying) "play" else "pause"
        }
        val state = WatchMediaStatePayload(
            paused = !isPlaying,
            currentTimeSeconds = (positionMs.coerceAtLeast(0L)) / 1000.0,
            durationSeconds = (durationMs.coerceAtLeast(0L)) / 1000.0,
            title = title,
            source = source.ifBlank { "url" },
            playbackRate = playbackRate.coerceIn(0.25f, 4.0f),
        )
        return buildJsonObject {
            put("type", "player_state")
            put("event", resolvedEvent)
            put("state", state.toJsonObject())
        }.toString()
    }

    internal fun buildWatchFramePayload(
        jpegBytes: ByteArray,
        trigger: String = "manual",
        capturedAtSeconds: Double = 0.0,
        sceneScore: Double = 0.0,
        mediaState: WatchMediaStatePayload? = null,
    ): String {
        val normalizedTrigger = trigger.trim().lowercase().takeIf {
            it in setOf("manual", "opening", "scene_change", "heartbeat", "ending")
        } ?: "manual"
        val encoded = Base64.getEncoder().encodeToString(jpegBytes)
        return buildJsonObject {
            put("type", "watch_frame")
            put("image", "data:image/jpeg;base64,$encoded")
            put("trigger", normalizedTrigger)
            put("captured_at", capturedAtSeconds.coerceAtLeast(0.0))
            put("scene_score", sceneScore.coerceIn(0.0, 1.0))
            if (mediaState != null) {
                put("state", mediaState.toJsonObject())
            }
        }.toString()
    }

    private fun WatchMediaStatePayload.toJsonObject(): JsonObject = buildJsonObject {
        put("paused", paused)
        put("current_time", currentTimeSeconds.coerceAtLeast(0.0))
        put("duration", durationSeconds.coerceAtLeast(0.0))
        put("title", title)
        put("source", source.ifBlank { "url" })
        put("playback_rate", playbackRate.toDouble())
    }

    private fun extractJoinTicket(rawPath: String): String? {
        val marker = "/join/"
        val idx = rawPath.indexOf(marker)
        if (idx < 0) return null
        val tail = rawPath.substring(idx + marker.length).trim('/')
        if (tail.isBlank()) return null
        return tail.substringBefore('/').takeIf { it.isNotBlank() }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun JsonObject.stringField(key: String): String? {
        val prim = this[key] as? JsonPrimitive ?: return null
        return prim.contentOrNull?.takeIf { it.isNotBlank() }
    }

    companion object {
        private val ROOM_MEDIA_PATH = Regex("/media/[A-Za-z0-9_-]{1,128}(?:/audio)?")
        private val UNRECOVERABLE_HTTP_CODES = setOf(401, 403, 404, 410)
        const val HEADER_NATIVE_CLIENT = "X-Together-Native-Client"
        private const val PROXY_FRAME_BYTES = 16L * 1024 * 1024
        const val CLIENT_HEADER_CALL = "android-v1"
        const val CLIENT_HEADER_WATCH = "android-watch-v1"

        /**
         * Wraps 16-bit signed little-endian PCM bytes in a standard 44-byte RIFF/WAVE header
         * so `together/speech_methods.py` accepts the utterance natively as `audio/wav`
         * without requiring FFmpeg transcoding on the host.
         */
        fun wrapPcm16AsWav(
            pcmBytes: ByteArray,
            sampleRate: Int = 16000,
            channels: Int = 1,
        ): ByteArray {
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)
            val dataSize = pcmBytes.size
            val chunkSize = 36 + dataSize

            val out = ByteArrayOutputStream(44 + dataSize)
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(StandardCharsets.US_ASCII))
                putInt(chunkSize)
                put("WAVE".toByteArray(StandardCharsets.US_ASCII))
                put("fmt ".toByteArray(StandardCharsets.US_ASCII))
                putInt(16) // PCM fmt chunk size
                putShort(1) // PCM audio format
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(bitsPerSample.toShort())
                put("data".toByteArray(StandardCharsets.US_ASCII))
                putInt(dataSize)
            }
            out.write(header.array())
            out.write(pcmBytes)
            return out.toByteArray()
        }
    }
}
