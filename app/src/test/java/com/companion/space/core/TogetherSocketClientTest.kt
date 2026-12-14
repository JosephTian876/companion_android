package com.companion.space.core

import com.companion.space.core.model.AuthState
import com.companion.space.core.model.ConnectionState
import com.companion.space.data.repository.AuthRepository
import com.companion.space.core.network.IoHostValidator
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.network.WatchMediaStatePayload
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class TogetherSocketClientTest {

    private lateinit var server: MockWebServer
    private lateinit var json: Json
    private lateinit var okHttpClient: OkHttpClient
    private lateinit var client: TogetherSocketClient
    private val serverSockets = CopyOnWriteArrayList<WebSocket>()

    @Before
    fun setUp() {
        serverSockets.clear()
        server = MockWebServer()
        server.start()
        json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            encodeDefaults = true
            coerceInputValues = true
        }
        okHttpClient = OkHttpClient.Builder()
            .addInterceptor(PrivateCleartextGuardInterceptor())
            .build()
        client = TogetherSocketClient(
            okHttpClient = okHttpClient,
            json = json,
            hostValidator = IoHostValidator(),
        )
    }

    @After
    fun tearDown() {
        client.disconnect()
        serverSockets.forEach { runCatching { it.cancel() } }
        serverSockets.clear()
        okHttpClient.dispatcher.cancelAll()
        okHttpClient.connectionPool.evictAll()
        okHttpClient.dispatcher.executorService.shutdownNow()
        runCatching { server.shutdown() }
    }

    @Test
    fun deriveTogetherWebSocketUrlExtractsTicketAndSupportsResumeOverride() {
        assertEquals(
            "ws://100.64.1.2:6322/ws?ticket=tkt_abc123",
            client.deriveTogetherWebSocketUrl("http://100.64.1.2:6322/join/tkt_abc123"),
        )
        assertEquals(
            "wss://companion.example.ts.net/ws?ticket=tkt_abc123",
            client.deriveTogetherWebSocketUrl("https://companion.example.ts.net/join/tkt_abc123"),
        )
        assertEquals(
            "ws://100.64.1.2:6322/ws?resume=res_xyz987",
            client.deriveTogetherWebSocketUrl(
                roomUrl = "http://100.64.1.2:6322/join/tkt_abc123",
                resumeToken = "res_xyz987",
            ),
        )
        assertEquals(
            "ws://100.64.1.2:6322/ws?ticket=already_present",
            client.deriveTogetherWebSocketUrl("http://100.64.1.2:6322/ws?ticket=already_present"),
        )
        assertEquals(
            "ws://100.64.1.2:6322/ws?foo=bar&ticket=tkt_abc123",
            client.deriveTogetherWebSocketUrl("http://100.64.1.2:6322/join/tkt_abc123?foo=bar"),
        )
        assertEquals(
            "ws://100.64.1.2:6322/ws?ticket=tkt_legacy",
            client.deriveTogetherWebSocketUrl(
                "http://100.64.1.2:6322/astrbot_plugin_reality_companion/mobile/join/tkt_legacy"
            ),
        )
    }

    @Test
    fun inboundFrameBuildersMatchTogetherServerSchemaAndWavHeader() {
        // 1. WAV wrapper + audio_utterance
        val pcmSamples = ByteArray(64) { (it % 127).toByte() }
        val wavBytes = TogetherSocketClient.wrapPcm16AsWav(pcmSamples, sampleRate = 16000, channels = 1)
        assertEquals("RIFF", String(wavBytes.copyOfRange(0, 4), StandardCharsets.US_ASCII))
        assertEquals("WAVE", String(wavBytes.copyOfRange(8, 12), StandardCharsets.US_ASCII))
        assertEquals("fmt ", String(wavBytes.copyOfRange(12, 16), StandardCharsets.US_ASCII))
        assertEquals("data", String(wavBytes.copyOfRange(36, 40), StandardCharsets.US_ASCII))
        assertEquals(44 + pcmSamples.size, wavBytes.size)

        val audioObj = json.parseToJsonElement(
            client.buildAudioUtterancePayload(
                audioBytes = wavBytes,
                mimeType = "audio/wav",
                utteranceId = "utt_01",
            )
        ).jsonObject
        assertEquals("audio_utterance", audioObj["type"]?.jsonPrimitive?.content)
        assertEquals("audio/wav", audioObj["mime"]?.jsonPrimitive?.content)
        assertEquals("utt_01", audioObj["utterance_id"]?.jsonPrimitive?.content)
        val decodedWav = Base64.getDecoder().decode(audioObj["data"]!!.jsonPrimitive.content)
        assertArrayEquals(wavBytes, decodedWav)

        // 2. call_frame with full JPEG data URL
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val callFrameObj = json.parseToJsonElement(client.buildCallFramePayload(fakeJpeg)).jsonObject
        assertEquals("call_frame", callFrameObj["type"]?.jsonPrimitive?.content)
        val imageUrl = callFrameObj["image"]!!.jsonPrimitive.content
        assertTrue(imageUrl.startsWith("data:image/jpeg;base64,"))
        assertArrayEquals(fakeJpeg, Base64.getDecoder().decode(imageUrl.substringAfter(",")))

        // 3. user_text with selected_text, state, and frame
        val watchState = WatchMediaStatePayload(
            paused = false,
            currentTimeSeconds = 42.5,
            durationSeconds = 180.0,
            title = "冬日奏鸣曲",
        )
        val userTextObj = json.parseToJsonElement(
            client.buildUserTextPayload(
                text = "这段旋律真好听",
                selectedText = "窗外飘起细雪",
                mediaState = watchState,
                frameJpegBytes = fakeJpeg,
            )
        ).jsonObject
        assertEquals("user_text", userTextObj["type"]?.jsonPrimitive?.content)
        assertFalse(userTextObj.containsKey("text_only"))
        val reading = json.parseToJsonElement(client.buildUserTextPayload(
            text = "合成提问", source = "reader_input",
        )).jsonObject
        assertTrue(reading.getValue("text_only").jsonPrimitive.boolean)
        assertEquals("这段旋律真好听", userTextObj["text"]?.jsonPrimitive?.content)
        assertEquals("窗外飘起细雪", userTextObj["selected_text"]?.jsonPrimitive?.content)
        assertFalse(userTextObj["state"]!!.jsonObject["paused"]!!.jsonPrimitive.boolean)
        assertTrue(userTextObj["frame"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,"))

        // 4. player_state (including "seek" -> "seeked" server alignment)
        val playerStateObj = json.parseToJsonElement(
            client.buildPlayerStatePayload(
                isPlaying = false,
                positionMs = 12_500L,
                title = "音乐会录像",
                durationMs = 600_000L,
            )
        ).jsonObject
        assertEquals("player_state", playerStateObj["type"]?.jsonPrimitive?.content)
        assertEquals("pause", playerStateObj["event"]?.jsonPrimitive?.content)
        val stateNested = playerStateObj["state"]!!.jsonObject
        assertTrue(stateNested["paused"]!!.jsonPrimitive.boolean)
        assertEquals(12.5, stateNested["current_time"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(600.0, stateNested["duration"]!!.jsonPrimitive.double, 1e-6)
        assertEquals("音乐会录像", stateNested["title"]!!.jsonPrimitive.content)

        val seekStateObj = json.parseToJsonElement(
            client.buildPlayerStatePayload(
                isPlaying = true,
                positionMs = 45_000L,
                title = "音乐会录像",
                durationMs = 600_000L,
                event = "seek",
            )
        ).jsonObject
        assertEquals("seeked", seekStateObj["event"]?.jsonPrimitive?.content)

        // 5. watch_frame
        val watchFrameObj = json.parseToJsonElement(
            client.buildWatchFramePayload(
                jpegBytes = fakeJpeg,
                trigger = "scene_change",
                capturedAtSeconds = 35.0,
                sceneScore = 0.82,
                mediaState = watchState,
            )
        ).jsonObject
        assertEquals("watch_frame", watchFrameObj["type"]?.jsonPrimitive?.content)
        assertEquals("scene_change", watchFrameObj["trigger"]?.jsonPrimitive?.content)
        assertEquals(35.0, watchFrameObj["captured_at"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(0.82, watchFrameObj["scene_score"]!!.jsonPrimitive.double, 1e-6)
        assertTrue(watchFrameObj["image"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,"))
    }

    @Test
    fun decodeTextFrameOnIoParsesReadyAudioBotTextDeltaStopAudioMediaReadyAndNovelFrames() = runBlocking {
        // 1. ready frame persists resume_token & room_id
        val readyDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.first() }
        client.decodeTextFrameOnIo(
            """
            {
              "type": "ready",
              "resume_token": "res_token_777",
              "resumed": false,
              "member_role": "owner",
              "room": {"id": "room_abc", "mode": "call"}
            }
            """.trimIndent()
        )
        val readyFrame = withTimeout(2_000L) { readyDeferred.await() }
        assertTrue(readyFrame is TogetherSocketFrame.Ready)
        readyFrame as TogetherSocketFrame.Ready
        assertEquals("res_token_777", readyFrame.resumeToken)
        assertEquals("room_abc", readyFrame.roomId)
        assertEquals("call", readyFrame.mode)
        assertEquals("res_token_777", client.resumeToken.value)
        assertEquals("room_abc", client.roomId.value)

        // 2. audio frame with top-level "data" base64 string + "mime" + "display_text"
        val rawWav = TogetherSocketClient.wrapPcm16AsWav(byteArrayOf(1, 2, 3, 4), sampleRate = 24000)
        val b64Wav = Base64.getEncoder().encodeToString(rawWav)
        val audioFramesDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.take(3).toList() }
        client.decodeTextFrameOnIo(
            """
            {
              "type": "audio",
              "mime": "audio/wav",
              "data": "$b64Wav",
              "text": "晚安",
              "display_text": "晚安，记得盖好被子。",
              "after_playback_action": "hangup"
            }
            """.trimIndent()
        )
        val audioFrames = withTimeout(2_000L) { audioFramesDeferred.await() }
        val chunk = audioFrames[0] as TogetherSocketFrame.AudioChunk
        assertArrayEquals(rawWav, chunk.bytes)
        assertEquals("audio/wav", chunk.mimeType)
        assertFalse(chunk.isRawPcm)
        assertEquals("晚安", chunk.text)
        assertEquals("晚安，记得盖好被子。", chunk.displayText)
        assertEquals("hangup", chunk.afterPlaybackAction)
        assertEquals(
            TogetherSocketFrame.Transcript(text = "晚安，记得盖好被子。", fromCompanion = true),
            audioFrames[1],
        )
        assertEquals(
            TogetherSocketFrame.CompanionComment(text = "晚安，记得盖好被子。"),
            audioFrames[2],
        )

        // 3. bot_text & bot_delta
        val fallback = async(start = CoroutineStart.UNDISPATCHED) { client.frames.take(2).toList() }
        client.decodeTextFrameOnIo("""{"type":"audio","data":"!","display_text":"保留完整字幕"}""")
        val fallbackFrames = withTimeout(2_000L) { fallback.await() }
        assertEquals(TogetherSocketFrame.Transcript("保留完整字幕", fromCompanion = true), fallbackFrames.first())
        assertTrue(fallbackFrames.none { it is TogetherSocketFrame.AudioChunk })

        val botTextDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.take(2).toList() }
        client.decodeTextFrameOnIo("""{"type":"bot_text","text":"我在听呢","source":"call"}""")
        val botTextFrames = withTimeout(2_000L) { botTextDeferred.await() }
        assertEquals(TogetherSocketFrame.Transcript("我在听呢", fromCompanion = true), botTextFrames[0])
        assertEquals(TogetherSocketFrame.CompanionComment("我在听呢"), botTextFrames[1])

        val botDeltaDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.first() }
        client.decodeTextFrameOnIo("""{"type":"bot_delta","text":"窗外的雪"}""")
        assertEquals(
            TogetherSocketFrame.Transcript("窗外的雪", fromCompanion = true, isDelta = true),
            withTimeout(2_000L) { botDeltaDeferred.await() },
        )

        // 4. stop_audio emits StopAudio + SpeakingState(false)
        val stopDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.take(2).toList() }
        client.decodeTextFrameOnIo("""{"type":"stop_audio","interrupted":true}""")
        val stopFrames = withTimeout(2_000L) { stopDeferred.await() }
        assertEquals(TogetherSocketFrame.StopAudio(interrupted = true), stopFrames[0])
        assertEquals(TogetherSocketFrame.SpeakingState(companionSpeaking = false), stopFrames[1])

        val access = async(start = CoroutineStart.UNDISPATCHED) { client.frames.take(2).toList() }
        client.decodeTextFrameOnIo("""{"type":"media_access","request_id":"a","available":"true","offer_id":"fake","expires_in_seconds":120}""")
        client.decodeTextFrameOnIo("""{"type":"media_access","request_id":"b","available":true,"offer_id":"once","expires_in_seconds":120}""")
        val responses = withTimeout(2_000L) { access.await() }.filterIsInstance<TogetherSocketFrame.MediaAccess>()
        assertEquals(null, responses.first().offerId)
        assertEquals("once", responses.last().offerId)
        assertEquals(null, client.roomMediaUrl("file:///private"))
        assertEquals(null, client.roomMediaUrl("//example.invalid/media/ticket"))
        assertEquals(null, client.roomMediaUrl("/media/../room"))

        // 5. media_ready emits MediaReady + PlaybackSync
        val mediaDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.take(2).toList() }
        client.decodeTextFrameOnIo(
            """
            {
              "type": "media_ready",
              "account_mode": "anonymous",
              "account_reason": "authorization_changed",
              "request_id": "request",
              "url": "/media/tok_123",
              "audio_url": "/media/tok_123/audio",
              "title": "雪夜音乐会",
              "duration": 360.5,
              "source": "bilibili",
              "resume_time": 15.0
            }
            """.trimIndent()
        )
        val mediaFrames = withTimeout(2_000L) { mediaDeferred.await() }
        val mediaReady = mediaFrames[0] as TogetherSocketFrame.MediaReady
        assertEquals("/media/tok_123", mediaReady.url)
        assertEquals("anonymous", mediaReady.accountMode)
        assertEquals("authorization_changed", mediaReady.accountReason)
        assertEquals("request", mediaReady.requestId)
        assertEquals("/media/tok_123/audio", mediaReady.audioUrl)
        assertEquals("雪夜音乐会", mediaReady.title)
        assertEquals(360.5, mediaReady.durationSeconds, 1e-6)
        val syncFrame = mediaFrames[1] as TogetherSocketFrame.PlaybackSync
        assertEquals("/media/tok_123", syncFrame.mediaUrl)
        assertEquals("雪夜音乐会", syncFrame.mediaTitle)
        assertEquals(15_000L, syncFrame.positionMs)

        // 6. novel_library / novel_chapter / novel_state
        val novelDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.first() }
        client.decodeTextFrameOnIo("""{"type":"novel_state","state":{"book_id":"bk_1","chapter_index":2,"paragraph_index":5}}""")
        val novelFrame = withTimeout(2_000L) { novelDeferred.await() } as TogetherSocketFrame.NovelUpdate
        assertEquals("novel_state", novelFrame.frameType)
        assertEquals(2, novelFrame.payload["state"]!!.jsonObject["chapter_index"]!!.jsonPrimitive.int)
    }

    @Test
    fun liveWebSocketHandshakeSendsTicketPersistsResumeTokenAndExchangesWireFrames() = runBlocking {
        val receivedOnServer = LinkedBlockingQueue<String>()
        val rawWav = TogetherSocketClient.wrapPcm16AsWav(byteArrayOf(7, 8, 9, 10), sampleRate = 24000)
        val b64Wav = Base64.getEncoder().encodeToString(rawWav)

        // First connection: initial ticket handshake
        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    serverSockets += webSocket
                    webSocket.send(
                        """{"type":"ready","resume_token":"res_live_42","room":{"id":"room_live","mode":"call"},"resumed":false,"member_role":"owner"}"""
                    )
                    webSocket.send(
                        """{"type":"audio","mime":"audio/wav","data":"$b64Wav","text":"你好","display_text":"你好呀"}"""
                    )
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    receivedOnServer.offer(text)
                }
            })
        )

        // Second connection: reconnect with resume token
        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    serverSockets += webSocket
                    webSocket.send(
                        """{"type":"ready","resume_token":"res_live_42","room":{"id":"room_live","mode":"call"},"resumed":true,"member_role":"owner"}"""
                    )
                }
            })
        )

        val joinUrl = server.url("/join/tkt_live_99").toString()
        val audioReceived = async(start = CoroutineStart.UNDISPATCHED) {
            client.frames.first { it is TogetherSocketFrame.AudioChunk } as TogetherSocketFrame.AudioChunk
        }

        val connectResult = client.connect(joinUrl, sessionToken = "sess_tok")
        assertTrue(connectResult.isSuccess)

        val firstUpgradeReq = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(firstUpgradeReq)
        assertEquals("/ws?ticket=tkt_live_99", firstUpgradeReq!!.path)
        assertNull(firstUpgradeReq.getHeader("Authorization"))
        assertNull(firstUpgradeReq.getHeader("X-Companion-Mobile-Token"))
        assertEquals("http://${server.hostName}:${server.port}", firstUpgradeReq.getHeader("Origin"))

        val audioFrame = withTimeout(5_000L) { audioReceived.await() }
        assertArrayEquals(rawWav, audioFrame.bytes)
        assertEquals("audio/wav", audioFrame.mimeType)
        assertEquals("res_live_42", client.resumeToken.value)

        // Send all real inbound frame types and verify server receives exact schema
        client.sendCallState(true)
        client.sendVideoFrame(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02))
        client.sendPcmAudioChunk(ByteArray(32) { 1 }, sampleRate = 16000)
        client.sendTextPrompt("今天怎么样")
        client.sendPlaybackSync(isPlaying = true, positionMs = 5_000L, title = "电影", durationMs = 120_000L)
        client.sendNovelLibraryRequest()
        client.sendNovelOpen("book_1", chapterIndex = 1)
        client.sendNovelChapterRequest("book_1", chapterIndex = 2, navigationSequence = 3)
        client.sendNovelProgress("book_1", chapterIndex = 2, paragraphIndex = 9, progressSequence = 4)
        client.sendInterrupt()
        client.sendPing()
        client.sendSetMode("watch")
        client.sendSetCallTts(true)
        client.sendSetWatchTts(false)

        val receivedTypes = (1..14).map {
            val raw = receivedOnServer.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected frame #$it on server", raw)
            json.parseToJsonElement(raw!!).jsonObject["type"]!!.jsonPrimitive.content
        }
        assertEquals(
            listOf(
                "call_state",
                "call_frame",
                "audio_utterance",
                "user_text",
                "player_state",
                "novel_library_request",
                "novel_open",
                "novel_chapter_request",
                "novel_progress",
                "interrupt",
                "ping",
                "set_mode",
                "set_call_tts",
                "set_watch_tts",
            ),
            receivedTypes,
        )

        // Reconnect MUST pass ?resume=res_live_42 instead of consumed ?ticket=
        val resumedReady = async(start = CoroutineStart.UNDISPATCHED) {
            client.frames.first { it is TogetherSocketFrame.Ready && it.resumed } as TogetherSocketFrame.Ready
        }
        assertTrue(client.reconnect().isSuccess)
        val reconnectReq = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(reconnectReq)
        assertEquals("/ws?resume=res_live_42", reconnectReq!!.path)
        val resumedFrame = withTimeout(5_000L) { resumedReady.await() }
        assertTrue(resumedFrame.resumed)
        client.disconnect()
        assertNull(client.resumeToken.value)
        assertNull(client.roomId.value)
        assertTrue(client.reconnect().isFailure)
    }

    @Test
    fun roomHeadersRequireTheCurrentPairingAndSamePort() = runBlocking {
        val base = server.url("/").toString().trimEnd('/')
        val state = MutableStateFlow(
            AuthState(connectionState = ConnectionState.CONNECTED_V2, baseUrl = base, pairingId = "pair-a"),
        )
        val auth = mockk<AuthRepository>()
        every { auth.authState } returns state
        coEvery { auth.getGatewayBaseUrl() } answers { state.value.baseUrl }
        coEvery { auth.getActiveSessionToken() } returns "sample-token"
        val scoped = TogetherSocketClient(okHttpClient, json, IoHostValidator(), auth)
        fun allowRoom() = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                serverSockets += webSocket
                webSocket.send("""{"type":"ready","resume_token":"room-only","room":{"id":"local","mode":"call"},"member_role":"guest"}""")
            }
        })
        try {
            server.enqueue(allowRoom())
            assertTrue(scoped.connect("$base/join/test", expectedMode = "call").isSuccess)
            assertEquals("Bearer sample-token", server.takeRequest(3, TimeUnit.SECONDS)?.getHeader("Authorization"))
            assertFalse(scoped.isOwner)
            state.value = state.value.copy(pairingId = "pair-b", baseUrl = "http://localhost:2")
            assertTrue(scoped.reconnect().isFailure)
            scoped.disconnect()
            server.enqueue(allowRoom())
            assertTrue(scoped.connect("$base/join/foreign", expectedMode = "call").isSuccess)
            val foreign = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertNull(foreign.getHeader("Authorization"))
            assertNull(foreign.getHeader("X-Companion-Mobile-Token"))
            server.enqueue(allowRoom())
            assertTrue(scoped.connect("$base/join/mismatched", expectedMode = "novel").isFailure)
            assertFalse(scoped.isConnected.value)
            assertNull(scoped.resumeToken.value)
        } finally {
            scoped.disconnect()
        }
    }

    @Test
    fun openAndAwaitReadyHandshakeProvidesAuthoritativeRoomIdAndResumeToken() = runBlocking {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    serverSockets += webSocket
                    webSocket.send(
                        """{"type":"ready","resume_token":"res_novel_888","room":{"id":"room_novel_99","mode":"novel"},"resumed":false,"member_role":"owner"}"""
                    )
                }
            })
        )

        val joinUrl = server.url("/join/tkt_novel_1?mode=novel").toString()
        val readyRes = client.openAndAwaitReady(roomUrl = joinUrl, sessionToken = "sess_tok", timeoutMs = 5_000L)
        assertTrue("Expected ready handshake success, got $readyRes", readyRes.isSuccess)
        val ready = readyRes.getOrThrow()
        assertEquals("room_novel_99", ready.roomId)
        assertEquals("res_novel_888", ready.resumeToken)
        assertEquals("novel", ready.mode)

        val req = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(req)
        assertEquals("/ws?mode=novel&ticket=tkt_novel_1", req!!.path)
        assertEquals("http://${server.hostName}:${server.port}", req.getHeader("Origin"))
    }
}
