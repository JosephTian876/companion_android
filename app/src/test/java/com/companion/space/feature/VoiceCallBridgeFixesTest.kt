package com.companion.space.feature

import android.content.Context
import com.companion.space.core.audio.AudioDuckingController
import com.companion.space.core.audio.FullDuplexAudioEngine
import com.companion.space.core.audio.HoldToTalkBuffer
import com.companion.space.core.audio.LocalTtsFallbackPlayer
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.CallAudioState
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CallTtsLanguage
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.feature.together.CallViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCallBridgeFixesTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var server: MockWebServer
    private lateinit var json: Json
    private lateinit var okHttpClient: OkHttpClient
    private lateinit var socketClient: TogetherSocketClient
    private val serverSockets = CopyOnWriteArrayList<WebSocket>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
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
        socketClient = TogetherSocketClient(
            okHttpClient = okHttpClient,
            json = json,
            hostValidator = IoHostValidator(),
        )
    }

    @After
    fun tearDown() {
        socketClient.disconnect()
        serverSockets.forEach { runCatching { it.cancel() } }
        serverSockets.clear()
        okHttpClient.dispatcher.cancelAll()
        okHttpClient.connectionPool.evictAll()
        okHttpClient.dispatcher.executorService.shutdownNow()
        runCatching { server.shutdown() }
        Dispatchers.resetMain()
    }

    @Test
    fun onePressBuffersThroughTheLimitUntilReleaseAndCancelDiscardsIt() {
        val held = HoldToTalkBuffer(maxBytes = 8)
        assertTrue(held.begin())
        assertFalse(held.append(ByteArray(5)))
        assertTrue(held.append(ByteArray(6)))
        assertTrue(held.append(ByteArray(3)))
        held.cancel()
        assertNull(held.release())
        assertTrue(held.begin())
        assertFalse(held.begin())
        assertTrue(held.append(ByteArray(8)))
        assertEquals(8, held.release()?.size)
        assertNull(held.release())
        assertTrue(held.begin())
        assertFalse(held.append(ByteArray(3)))
        assertEquals(3, held.release()?.size)
    }

    @Test
    fun callTtsLanguage_fromWireAndChipLabelsCoverAllModes() {
        assertEquals(CallTtsLanguage.FOLLOW_PLUGIN, CallTtsLanguage.fromWire(null))
        assertEquals(CallTtsLanguage.FOLLOW_PLUGIN, CallTtsLanguage.fromWire("follow_plugin_tts"))
        assertEquals(CallTtsLanguage.FOLLOW_PLUGIN, CallTtsLanguage.fromWire("unknown_value"))
        assertEquals(CallTtsLanguage.ZH, CallTtsLanguage.fromWire("zh-CN"))
        assertEquals(CallTtsLanguage.JA, CallTtsLanguage.fromWire("ja-JP"))
        assertEquals(CallTtsLanguage.EN, CallTtsLanguage.fromWire("en-US"))
        assertEquals(CallTtsLanguage.KO, CallTtsLanguage.fromWire("ko-KR"))
        assertEquals(CallTtsLanguage.AUTO, CallTtsLanguage.fromWire("auto"))

        assertEquals("语种·跟随(日)", CallTtsLanguage.FOLLOW_PLUGIN.chipLabel("ja", "ja"))
        assertEquals("语种·跟随(中)", CallTtsLanguage.FOLLOW_PLUGIN.chipLabel("", "zh"))
        assertEquals("语种·跟随", CallTtsLanguage.FOLLOW_PLUGIN.chipLabel("", ""))
        assertEquals("语种·日语", CallTtsLanguage.JA.chipLabel("ja", "zh"))
        assertEquals("语种·韩语", CallTtsLanguage.KO.chipLabel("ko", "ja"))
        assertEquals("日语", CallTtsLanguage.displayNameForCode("ja"))
        assertEquals("韩语", CallTtsLanguage.displayNameForCode("ko"))
    }

    @Test
    fun togetherSocketClient_decodesCallLanguageAndErrorFrames_andSendsLanguageSwitchAndAudio() = runBlocking {
        val receivedOnServer = LinkedBlockingQueue<String>()
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverSockets += webSocket
                        webSocket.send(
                            """
                            {
                              "type": "ready",
                              "resume_token": "res_voice_1",
                              "member_role": "owner",
                              "room": {
                                "id": "room_voice_1",
                                "mode": "call",
                                "bot_name": "小伴",
                                "call": {
                                  "idle_seconds": 90,
                                  "tts_enabled": true,
                                  "tts_language": "follow_plugin_tts",
                                  "effective_tts_language": "ja",
                                  "plugin_tts_language": "ja"
                                }
                              }
                            }
                            """.trimIndent(),
                        )
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        receivedOnServer.offer(text)
                        val obj = json.parseToJsonElement(text).jsonObject
                        if (obj["type"]?.jsonPrimitive?.content == "set_call_tts_language") {
                            val lang = obj["language"]?.jsonPrimitive?.content ?: "follow_plugin_tts"
                            webSocket.send(
                                """{"type":"call_tts_language","language":"$lang","effective_language":"$lang","plugin_language":"ja"}""",
                            )
                        }
                    }
                },
            ),
        )

        // Sending before connection returns false cleanly instead of throwing
        assertFalse(socketClient.sendPcmAudioChunk(ByteArray(32) { 1 }))
        assertFalse(socketClient.sendSetCallTtsLanguage("ja"))

        val roomUrl = server.url("/join/tkt_voice_1").toString()
        val ready = socketClient.openAndAwaitReady(roomUrl).getOrThrow()
        assertEquals("follow_plugin_tts", ready.callTtsLanguage)
        assertEquals("ja", ready.effectiveTtsLanguage)
        assertEquals("ja", ready.pluginTtsLanguage)

        val langEventDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            socketClient.frames.first { it is TogetherSocketFrame.CallTtsLanguageChanged }
                as TogetherSocketFrame.CallTtsLanguageChanged
        }
        assertTrue(socketClient.sendSetCallTtsLanguage("zh"))
        val rawSwitch = receivedOnServer.poll(3, TimeUnit.SECONDS)
        val parsedSwitch = json.parseToJsonElement(rawSwitch!!).jsonObject
        assertEquals("set_call_tts_language", parsedSwitch["type"]?.jsonPrimitive?.content)
        assertEquals("zh", parsedSwitch["language"]?.jsonPrimitive?.content)

        val langChanged = withTimeout(3_000L) { langEventDeferred.await() }
        assertEquals("zh", langChanged.language)
        assertEquals("zh", langChanged.effectiveLanguage)
        assertEquals("ja", langChanged.pluginLanguage)

        assertTrue(socketClient.sendPcmAudioChunk(ByteArray(64) { 2 }, sampleRate = 16000))
        val rawAudio = receivedOnServer.poll(3, TimeUnit.SECONDS)
        val parsedAudio = json.parseToJsonElement(rawAudio!!).jsonObject
        assertEquals("audio_utterance", parsedAudio["type"]?.jsonPrimitive?.content)
        assertEquals("audio/wav", parsedAudio["mime"]?.jsonPrimitive?.content)

        // Decode error & tts_fallback frames directly
        val errorDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            socketClient.frames.first { it is TogetherSocketFrame.ErrorNotice }
                as TogetherSocketFrame.ErrorNotice
        }
        socketClient.decodeTextFrameOnIo("""{"type":"error","code":"stt_unavailable","message":"语音识别未配置"}""")
        val errFrame = withTimeout(3_000L) { errorDeferred.await() }
        assertEquals("stt_unavailable", errFrame.code)
        assertTrue(errFrame.message.contains("语音识别"))

        val fallbackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            socketClient.frames.first { it is TogetherSocketFrame.TtsFallback }
                as TogetherSocketFrame.TtsFallback
        }
        socketClient.decodeTextFrameOnIo(
            """{"type":"tts_fallback","text":"おはよう","display_text":"早安","language":"ja-JP"}""",
        )
        val fallbackFrame = withTimeout(3_000L) { fallbackDeferred.await() }
        assertEquals("ja-JP", fallbackFrame.language)
        assertEquals("早安", fallbackFrame.displayText)
    }

    @Test
    fun watchRestoresVolumeOnPlaybackErrorAndIgnoresLateStart() = runBlocking {
        val context = mockk<Context>()
        every { context.getSystemService(Context.AUDIO_SERVICE) } returns null
        val store = mockk<PrivacySettingsStore>()
        every { store.settings } returns MutableStateFlow(PrivacySettings(watchTogetherAutoDuckAudio = true))
        val player = mockk<LocalTtsFallbackPlayer>(relaxed = true)
        val watch = AudioDuckingController(context, socketClient, store, player)
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                serverSockets += webSocket
                webSocket.send("""{"type":"ready","room":{"id":"fixture","mode":"watch"},"resume_token":"res"}""")
            }
        }))
        watch.connect(server.url("/join/fixture").toString())
        try {
            val started = slot<() -> Unit>()
            val ended = slot<(LocalTtsFallbackPlayer.End) -> Unit>()
            serverSockets.single().send("""{"type":"tts_fallback","text":"hello","language":"en-US"}""")
            verify(timeout = 3_000) { player.speak(any(), "hello", "en-US", capture(started), capture(ended)) }
            started.captured()
            withTimeout(3_000) { watch.currentDuckVolume.first { it == AudioDuckingController.DUCKED_VOLUME } }
            ended.captured(LocalTtsFallbackPlayer.End.FAILED)
            withTimeout(3_000) { watch.currentDuckVolume.first { it == AudioDuckingController.FULL_VOLUME } }
            assertFalse(watch.isCompanionSpeaking.value)
            watch.setWatchVisible(false)
            started.captured()
            assertFalse(watch.isCompanionSpeaking.value)
        } finally {
            watch.disconnect()
        }
    }

    @Test
    fun fullDuplexAudioEngine_surfacesErrorNotices_clearsOnTranscript_andSyncsCallLanguage() = runBlocking {
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.getSystemService(Context.AUDIO_SERVICE) } returns null
        val mockStore = mockk<PrivacySettingsStore>(relaxed = true)
        val mockLocalTts = mockk<LocalTtsFallbackPlayer>(relaxed = true)

        val engine = FullDuplexAudioEngine(
            context = mockContext,
            togetherSocketClient = socketClient,
            privacySettingsStore = mockStore,
            localTtsPlayer = mockLocalTts,
        )

        // 1. Ready frame updates plugin & effective TTS language
        coEvery { mockStore.currentSettings() } returns com.companion.space.core.model.PrivacySettings(
            callTalkMode = CallTalkMode.PUSH_TO_TALK,
        )
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                serverSockets += webSocket
                webSocket.send(
                    """{"type":"ready","room":{"id":"room_1","mode":"call","call":{"tts_enabled":true,
                        "tts_language":"follow_plugin_tts","effective_tts_language":"ja","plugin_tts_language":"ja"}},
                        "resume_token":"res_1","member_role":"owner","member_id":"local"}""",
                )
            }
        }))
        engine.setMuted(true)
        engine.connect(server.url("/join/fixture").toString(), "伙伴")
        withTimeout(3_000) { engine.state.first { it.isRoomOwner && it.isConnected } }
        assertTrue(engine.state.value.isMuted)
        assertEquals(CallTtsLanguage.FOLLOW_PLUGIN, engine.state.value.callTtsLanguage)
        assertEquals("ja", engine.state.value.effectiveTtsLanguage)
        assertEquals("ja", engine.state.value.pluginTtsLanguage)
        assertNull(engine.state.value.lastErrorMessage)

        // 2. ErrorNotice MUST surface into state (never swallowed silently!)
        engine.handleIncomingFrameOnIo(
            TogetherSocketFrame.ErrorNotice(
                message = "未配置语音转文字模型",
                code = "stt_unavailable",
            ),
        )
        assertEquals("stt_unavailable", engine.state.value.lastErrorCode)
        assertEquals("未配置语音转文字模型", engine.state.value.lastErrorMessage)
        assertEquals("未配置语音转文字模型", engine.state.value.statusText)

        // 3. Switching language persists preference & updates state
        engine.setCallTtsLanguage(CallTtsLanguage.KO)
        assertEquals(CallTtsLanguage.KO, engine.state.value.callTtsLanguage)
        assertEquals("ko", engine.state.value.effectiveTtsLanguage)
        coVerify { mockStore.update(any()) }

        // 4. Server call_tts_language sync updates effective & plugin language
        engine.handleIncomingFrameOnIo(
            TogetherSocketFrame.CallTtsLanguageChanged(
                language = "en",
                effectiveLanguage = "en",
                pluginLanguage = "ja",
            ),
        )
        assertEquals(CallTtsLanguage.EN, engine.state.value.callTtsLanguage)
        assertEquals("en", engine.state.value.effectiveTtsLanguage)
        assertEquals("ja", engine.state.value.pluginTtsLanguage)

        // 5. TtsFallback passes language code to LocalTtsFallbackPlayer and clears stale error
        engine.handleIncomingFrameOnIo(
            TogetherSocketFrame.TtsFallback(
                text = "Good morning",
                displayText = "早上好",
                language = "en-US",
            ),
        )
        assertNull(engine.state.value.lastErrorMessage)
        assertFalse(engine.state.value.isCompanionSpeaking)
        val started = slot<() -> Unit>()
        val ended = slot<(LocalTtsFallbackPlayer.End) -> Unit>()
        verify {
            mockLocalTts.speak(
                session = any(),
                text = "Good morning",
                languageCode = "en-US",
                onStart = capture(started),
                onComplete = capture(ended),
            )
        }
        started.captured()
        assertTrue(engine.state.value.isCompanionSpeaking)
        ended.captured(LocalTtsFallbackPlayer.End.FAILED)
        assertFalse(engine.state.value.isCompanionSpeaking)
        assertEquals(0f, engine.state.value.outputLevel)

        engine.handleIncomingFrameOnIo(TogetherSocketFrame.TtsFallback("Next", "下一句", "en-US"))
        val nextStart = slot<() -> Unit>()
        verify { mockLocalTts.speak(any(), "Next", "en-US", capture(nextStart), any()) }
        nextStart.captured()
        assertTrue(engine.state.value.isCompanionSpeaking)
        engine.setCallVisible(false)
        withTimeout(3_000) { engine.state.first { !it.isCompanionSpeaking && it.outputLevel == 0f } }
        nextStart.captured()
        assertFalse(engine.state.value.isCompanionSpeaking)

        // 6. Manual error dismissal clears both message & code
        engine.handleIncomingFrameOnIo(TogetherSocketFrame.ErrorNotice(message = "测试错误", code = "stt_failed"))
        assertEquals("测试错误", engine.state.value.lastErrorMessage)
        engine.clearErrorNotice()
        assertNull(engine.state.value.lastErrorMessage)
        assertNull(engine.state.value.lastErrorCode)
        engine.setCompanionTtsEnabled(false)
        engine.handleIncomingFrameOnIo(TogetherSocketFrame.CallTtsChanged(enabled = true))
        assertFalse("Local subtitles stay selected", engine.state.value.isCompanionTtsEnabled)
        for (person in listOf("other", "local", "other")) {
            val id = if (person == "local") "u2" else "u1"
            engine.handleIncomingFrameOnIo(
                TogetherSocketFrame.Transcript("同一句", false, memberId = person, utteranceId = id),
            )
        }
        assertEquals(listOf("房间成员", "你"), engine.state.value.transcriptHistory.map { it.speakerLabel })
        engine.disconnect()
    }

    @Test
    fun callViewModel_delegatesLanguageSwitchAndErrorDismissWithHaptics() = runTest(testDispatcher) {
        val stateFlow = MutableStateFlow(
            CallAudioState(
                isConnected = true,
                lastErrorMessage = "STT 暂不可用",
                lastErrorCode = "stt_unavailable",
            ),
        )
        var switchedTo: CallTtsLanguage? = null
        var clearedCount = 0
        val controller = object : CallSessionController {
            override val state: StateFlow<CallAudioState> = stateFlow
            override suspend fun connect(roomUrl: String, roleName: String) = Unit
            override suspend fun disconnect() = Unit
            override fun setMuted(muted: Boolean) = Unit
            override fun setSpeaker(enabled: Boolean) = Unit
            override fun setTalkMode(mode: CallTalkMode) = Unit
            override fun setPttPressed(pressed: Boolean) = Unit
            override suspend fun setCompanionTtsEnabled(enabled: Boolean) = Unit
            override suspend fun setCallTtsLanguage(language: CallTtsLanguage) {
                switchedTo = language
                stateFlow.value = stateFlow.value.copy(callTtsLanguage = language)
            }
            override fun clearErrorNotice() {
                clearedCount++
                stateFlow.value = stateFlow.value.copy(lastErrorMessage = null, lastErrorCode = null)
            }
            override suspend fun sendVideoFrame(jpegBytes: ByteArray) = Unit
            override suspend fun sendTextPrompt(text: String) = Unit
        }
        val haptics = mutableListOf<HapticEmotion>()
        val vm = CallViewModel(
            callSessionController = controller,
            togetherRepository = mockk(relaxed = true),
            companionRepository = mockk(relaxed = true),
            privacySettingsRepository = mockk(relaxed = true),
            hapticEngine = object : HapticFeedbackEngine {
                override fun perform(emotion: HapticEmotion) {
                    haptics += emotion
                }
            },
            liveUpdatesController = mockk(relaxed = true),
        )

        vm.setCallTtsLanguage(CallTtsLanguage.JA)
        runCurrent()
        assertEquals(CallTtsLanguage.JA, switchedTo)
        assertTrue(HapticEmotion.TAB_TICK in haptics)

        vm.dismissErrorNotice()
        assertEquals(1, clearedCount)
        assertNull(stateFlow.value.lastErrorMessage)

        // Cancel CallViewModel's periodic elapsedTimerJob cleanly before runTest exits
        vm.hangUp {}
        runCurrent()
    }
}
