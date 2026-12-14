package com.companion.space.core

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.activity.ForegroundUsageSample
import com.companion.space.core.activity.GentleRoutineDetector
import com.companion.space.core.audio.WatchMediaSourceHelper
import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.GameStatsEntity
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocalBookEntity
import com.companion.space.core.database.WatchResumeDao
import com.companion.space.core.database.WatchResumeEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.location.GeofenceEventType
import com.companion.space.core.location.MotionGeofenceEngine
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CallAudioState
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GameStatsRecord
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocalBookRecord
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ReaderLineSpacing
import com.companion.space.core.model.ReaderPaperTheme
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.RoomInviteRequest
import com.companion.space.core.model.RoomJoinRequest
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.ScreenHeartbeatRequest
import com.companion.space.core.model.WatchResumeRecord
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.NetworkErrorFormatter
import com.companion.space.core.network.NovelProtocolParser
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.network.TogetherTextSanitizer
import com.companion.space.core.security.CrashReportStore
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.InMemoryIdempotentRequestStore
import com.companion.space.data.repository.impl.LocationRepositoryImpl
import com.companion.space.data.repository.impl.TogetherRepositoryImpl
import com.companion.space.feature.map.LocationStatsAndRadarMath
import com.companion.space.feature.together.CallViewModel
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.theme.BotanicalPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ParityV12CapabilitiesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var json: Json
    private lateinit var okHttpClient: OkHttpClient

    @Before
    fun setUp() {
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
    }

    @After
    fun tearDown() {
        okHttpClient.dispatcher.cancelAll()
        okHttpClient.connectionPool.evictAll()
        okHttpClient.dispatcher.executorService.shutdownNow()
        runCatching { server.shutdown() }
    }

    // 1. P0-1 Device Status & Activity Privacy Gate
    @Test
    fun deviceActivityPayload_strictlyRespectsDefaultOffOptInToggles() {
        val defaultSettings = PrivacySettings()
        assertFalse("screenHeartbeatEnabled MUST default to false", defaultSettings.screenHeartbeatEnabled)
        assertFalse(DeviceContextSyncManager.hasAnyActivityOptIn(defaultSettings))

        // Even with all signals present, when all 3 toggles are OFF -> returns null (ZERO uploads!)
        val blocked = DeviceContextSyncManager.buildDeviceActivityPayload(
            settings = defaultSettings,
            usageSample = ForegroundUsageSample("tv.danmaku.bili", "B站"),
            audioMusicActive = true,
            nowPlaying = NowPlayingInfo(title = "夜曲", artist = "歌手", app = "QQ音乐", isPlaying = true),
            routineSignal = GentleRoutineDetector.SIGNAL_BEDTIME_LIKELY,
        )
        assertNull("Must return null when all opt-in toggles are OFF", blocked)

        // Foreground Activity ON + privacyMode ON: redacts IM, does NOT leak NowPlaying or Routine!
        val fgOnly = DeviceContextSyncManager.buildDeviceActivityPayload(
            settings = defaultSettings.copy(foregroundActivityEnabled = true, activityPrivacyMode = true),
            usageSample = ForegroundUsageSample("com.tencent.mm", "微信"),
            audioMusicActive = false,
            nowPlaying = NowPlayingInfo(title = "秘密歌", artist = "歌手", app = "QQ音乐", isPlaying = true),
            routineSignal = GentleRoutineDetector.SIGNAL_MORNING_AWAKE,
        )
        assertNotNull(fgOnly)
        assertEquals("private", fgOnly!!.category)
        assertEquals("私密应用", fgOnly.displayTitle)
        assertNull("NowPlaying must NOT upload when nowPlayingEnabled=false", fgOnly.nowPlaying)
        assertNull("Routine signal must NOT upload when gentleRoutineEnabled=false", fgOnly.routineSignal)

        // Now Playing + Gentle Routine ON: both uploaded cleanly
        val fullOptIn = DeviceContextSyncManager.buildDeviceActivityPayload(
            settings = defaultSettings.copy(
                foregroundActivityEnabled = true,
                nowPlayingEnabled = true,
                gentleRoutineEnabled = true,
            ),
            usageSample = ForegroundUsageSample("com.tencent.qqmusic", "QQ音乐"),
            audioMusicActive = true,
            nowPlaying = NowPlayingInfo(title = "晴天", artist = "歌手A", app = "QQ音乐", isPlaying = true),
            routineSignal = GentleRoutineDetector.SIGNAL_MORNING_AWAKE,
        )
        assertNotNull(fullOptIn)
        assertEquals("music", fullOptIn!!.category)
        assertTrue(fullOptIn.musicPlaying)
        assertEquals("晴天", fullOptIn.nowPlaying?.title)
        assertEquals(GentleRoutineDetector.SIGNAL_MORNING_AWAKE, fullOptIn.routineSignal)
    }

    // 2. P0-2 Novel WS Protocol Parser & Handshake
    @Test
    fun novelProtocolParser_parsesLibraryChapterAndStateFrames() {
        val libJson = json.parseToJsonElement(
            """
            {
              "type": "novel_library",
              "books": [
                {"id": "b1", "title": "林间笔记", "author": "作者甲", "chapter_count": 12},
                {"id": "b2", "title": "夏夜星光", "author": "作者乙", "chapter_count": 8}
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val books = NovelProtocolParser.parseLibrary(libJson)
        assertEquals(2, books.size)
        assertEquals("b1", books[0].id)
        assertEquals("林间笔记", books[0].title)
        assertEquals(12, books[0].chapterCount)

        val chapterJson = json.parseToJsonElement(
            """
            {
              "type": "novel_chapter",
              "book": {"id": "b1", "title": "林间笔记", "author": "作者甲"},
              "chapter": {
                "title": "第二章 晨雾",
                "chapter_index": 1,
                "paragraphs": ["第一段清晨的露水。", "第二段树影斑驳。"]
              },
              "chapters": [
                {"index": 0, "title": "第一章 初见"},
                {"index": 1, "title": "第二章 晨雾"}
              ],
              "state": {"chapter_index": 1, "paragraph_index": 1}
            }
            """.trimIndent(),
        ).jsonObject
        val chapter = NovelProtocolParser.parseChapter(chapterJson)
        assertNotNull(chapter)
        assertEquals("第二章 晨雾", chapter!!.chapterTitle)
        assertEquals(1, chapter.chapterIndex)
        assertEquals(1, chapter.paragraphIndex)
        assertEquals(2, chapter.paragraphs.size)
        assertEquals(2, chapter.chapters.size)

        val stateJson = json.parseToJsonElement(
            """{"type":"novel_state","state":{"chapter_index":1,"paragraph_index":5}}""",
        ).jsonObject
        val progress = NovelProtocolParser.parseState(stateJson)
        assertEquals(1, progress?.chapterIndex)
        assertEquals(5, progress?.paragraphIndex)
    }

    // 3. P0-3 Watch Together Bilibili DASH MergingMediaSource & Playback Protocol
    @Test
    fun watchTogether_detectsBilibiliUrls_dashMerge_headers_andPlayerStateFields() {
        assertTrue(WatchMediaSourceHelper.isBilibiliUrl("https://www.bilibili.com/video/BV1xx411c7mD"))
        assertTrue(WatchMediaSourceHelper.isBilibiliUrl("https://b23.tv/abc123"))
        assertTrue(WatchMediaSourceHelper.isBilibiliUrl("https://m.bilibili.com/video/BV123"))
        assertFalse(WatchMediaSourceHelper.isBilibiliUrl("https://cdn.example.com/movie.mp4"))
        assertFalse(WatchMediaSourceHelper.isBilibiliUrl("https://example.invalid/?next=//www.bilibili.com/"))
        assertFalse(WatchMediaSourceHelper.isBilibiliUrl("https://www.bilibili.com@example.invalid/video"))
        assertTrue(WatchMediaSourceHelper.isBilibiliUrl("b23.tv/synthetic"))
        assertEquals(null, WatchMediaSourceHelper.networkLink("file:///private"))
        assertFalse(WatchMediaSourceHelper.isBilibiliUrl("content://media/external/video/media/42"))

        assertTrue(
            WatchMediaSourceHelper.shouldMergeAudioStream(
                videoUrl = "https://upos-sz-mirrorcos.bilivideo.com/v.m4s",
                audioUrl = "https://upos-sz-mirrorcos.bilivideo.com/a.m4s",
            ),
        )
        assertFalse(
            WatchMediaSourceHelper.shouldMergeAudioStream(
                videoUrl = "https://cdn.example.com/movie.mp4",
                audioUrl = "",
            ),
        )
        assertEquals(
            "https://www.bilibili.com/",
            WatchMediaSourceHelper.buildHttpHeaders("https://upos.bilivideo.com/v.m4s", "bilibili")["Referer"],
        )
        assertEquals("local", WatchMediaSourceHelper.classifySource("content://com.android.providers/video/1"))
        assertEquals("bilibili", WatchMediaSourceHelper.classifySource("https://b23.tv/xyz"))

        val socketClient = TogetherSocketClient(okHttpClient, json, IoHostValidator())
        val payload = json.parseToJsonElement(
            socketClient.buildPlayerStatePayload(
                isPlaying = true,
                positionMs = 30_000L,
                title = "纪录片",
                durationMs = 120_000L,
                event = "play",
                source = "bilibili",
                playbackRate = 1.25f,
            ),
        ).jsonObject
        val st = payload["state"]!!.jsonObject
        assertEquals("bilibili", st["source"]!!.jsonPrimitive.content)
        assertEquals(1.25, st["playback_rate"]!!.jsonPrimitive.double, 1e-4)
    }

    // 4. P0-4 Call Protocol: Sanitizer, Client Time, call_idle, call_tts, tts_fallback, Native Client Header
    @Test
    fun callProtocol_sanitizerAndWireFramesWorkCleanly() = runBlocking {
        // XML tag stripping + placeholder filtering
        assertEquals(
            "今天天气不错，要不要出去散散步？",
            TogetherTextSanitizer.cleanForDisplay("<pc_tts>温柔语气</pc_tts>今天天气不错，<tts>轻笑</tts>要不要出去散散步？"),
        )
        assertEquals(
            "晚安",
            TogetherTextSanitizer.cleanForDisplay("<pc-tts>low</pc-tts>晚安"),
        )
        assertEquals("", TogetherTextSanitizer.cleanForDisplay("主动承接占位"))
        assertEquals("", TogetherTextSanitizer.cleanForDisplay("下一条是bot主动发出的内容"))
        assertEquals("", TogetherTextSanitizer.cleanForDisplay("用户还没发来新消息"))
        assertEquals(
            "正在说话",
            TogetherTextSanitizer.cleanStreamBuffer("正在说话<pc_tts"),
        )

        val client = TogetherSocketClient(okHttpClient, json, IoHostValidator())

        // Outbound frames carry client_local_time & client_timezone and call_frame active:true
        val idleObj = json.parseToJsonElement(client.buildCallIdlePayload()).jsonObject
        assertEquals("call_idle", idleObj["type"]!!.jsonPrimitive.content)
        assertTrue(idleObj["client_local_time"]!!.jsonPrimitive.content.isNotBlank())
        assertTrue(idleObj["client_timezone"]!!.jsonPrimitive.content.isNotBlank())

        val frameObj = json.parseToJsonElement(client.buildCallFramePayload(byteArrayOf(1, 2, 3))).jsonObject
        assertTrue(frameObj["active"]!!.jsonPrimitive.boolean)

        val textObj = json.parseToJsonElement(
            client.buildUserTextPayload(text = "你好", selectedText = "摘录", source = "reader_input"),
        ).jsonObject
        assertEquals("reader_input", textObj["source"]!!.jsonPrimitive.content)
        assertTrue(textObj["client_local_time"]!!.jsonPrimitive.content.isNotBlank())

        // Inbound ready.room.call, call_tts, tts_fallback, media_ready quality_label
        val readyDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.first() }
        client.decodeTextFrameOnIo(
            """
            {
              "type": "ready",
              "resume_token": "res_1",
              "room": {"id": "r1", "mode": "call", "bot_name": "小星", "call": {"idle_seconds": 90, "tts_enabled": false}}
            }
            """.trimIndent(),
        )
        val ready = withTimeout(2_000L) { readyDeferred.await() } as TogetherSocketFrame.Ready
        assertEquals(90, ready.callIdleSeconds)
        assertFalse(ready.callTtsEnabled)

        val callTtsDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.first() }
        client.decodeTextFrameOnIo("""{"type":"call_tts","enabled":true}""")
        val callTts = withTimeout(2_000L) { callTtsDeferred.await() } as TogetherSocketFrame.CallTtsChanged
        assertTrue(callTts.enabled)

        val fallbackDeferred = async(start = CoroutineStart.UNDISPATCHED) { client.frames.take(3).toList() }
        client.decodeTextFrameOnIo("""{"type":"tts_fallback","text":"<pc_tts>x</pc_tts>你好呀","display_text":"你好呀"}""")
        val fbFrames = withTimeout(2_000L) { fallbackDeferred.await() }
        assertTrue(fbFrames[0] is TogetherSocketFrame.TtsFallback)
        assertEquals("你好呀", (fbFrames[0] as TogetherSocketFrame.TtsFallback).text)

        // Verify X-Together-Native-Client upgrade header on live MockWebServer
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.close(1000, "ok")
            }
        }))
        val roomUrl = server.url("/join/tkt_watch_12345678").toString()
        val connRes = client.connect(
            roomUrl = roomUrl,
            sessionToken = "tok_w",
            nativeClientHeader = TogetherSocketClient.CLIENT_HEADER_WATCH,
        )
        assertTrue("Transport without ready is not a room", connRes.isFailure)
        assertFalse(client.isConnected.value)
        val upgradeReq = server.takeRequest()
        assertEquals("android-watch-v1", upgradeReq.getHeader(TogetherSocketClient.HEADER_NATIVE_CLIENT))
        client.disconnect()
    }

    // 5. P0-5 Gateway 90s Room Client, Legacy 404 Fallback, Loopback Rewrite, Request ID, Room Prepare/Invite/Join, NetworkErrorFormatter
    @Test
    fun gatewayResilience_90sTimeout_404LegacyFallback_loopbackRewrite_andNetworkErrorFormatter() = runTest {
        val api = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        assertEquals(90_000, api.roomCreationClient.readTimeoutMillis)

        val baseUrl = server.url("/").toString().trimEnd('/')

        // HTTP 404 legacy prefix fallback on /room/prepare
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"ok":false}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"ready":true}}"""))
        val prepRes = api.prepareRooms(baseUrl, "sess_tok")
        assertTrue(prepRes is GatewayResult.Success)
        assertTrue((prepRes as GatewayResult.Success).data.ready)
        assertEquals("/room/prepare", server.takeRequest().path)
        assertEquals("${GatewayApiClient.LEGACY_MOBILE_PREFIX}/room/prepare", server.takeRequest().path)

        // POST /room/invite, /room/join, /screen/heartbeat
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"invitation_id":"inv_1","url":"/join/abc","mode":"call"}}"""))
        val invRes = api.inviteRoom(baseUrl, "sess_tok", RoomInviteRequest(mode = "call", title = "语音通话"))
        assertTrue(invRes is GatewayResult.Success)
        assertEquals("inv_1", (invRes as GatewayResult.Success).data.invitationId)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"url":"http://127.0.0.1:6322/join/abc","mode":"call"}}"""))
        val joinRes = api.joinRoom(baseUrl, "sess_tok", RoomJoinRequest("inv_1"))
        assertTrue(joinRes is GatewayResult.Success)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"ok":true}}"""))
        val hbRes = api.sendScreenHeartbeat(baseUrl, "sess_tok", ScreenHeartbeatRequest("dev_1", streaming = false))
        assertTrue(hbRes is GatewayResult.Success)

        // Loopback room URL rewrite
        assertEquals(
            "http://100.64.2.8:6322/join/tkt_abc?foo=1",
            TogetherRepositoryImpl.rewriteLoopbackRoomUrl(
                gatewayBaseUrl = "http://100.64.2.8:6322",
                rawRoomUrl = "http://127.0.0.1:8765/join/tkt_abc?foo=1",
            ),
        )
        assertEquals(
            "https://my-pc.tail123.ts.net/join/tkt_xyz",
            TogetherRepositoryImpl.rewriteLoopbackRoomUrl(
                gatewayBaseUrl = "https://my-pc.tail123.ts.net",
                rawRoomUrl = "http://localhost:6322/join/tkt_xyz",
            ),
        )

        // Idempotent request_id persistence across retries
        val reqStore = InMemoryIdempotentRequestStore()
        val id1 = reqStore.getOrCreate("together_call", "req")
        val id2 = reqStore.getOrCreate("together_call", "req")
        assertEquals(id1, id2)
        reqStore.clear("together_call")
        val id3 = reqStore.getOrCreate("together_call", "req")
        assertTrue(id3 != id1)

        // NetworkErrorFormatter: ZERO raw English socket strings!
        val loopbackErr = NetworkErrorFormatter.formatThrowable(ConnectException("Failed to connect to /127.0.0.1:6185"))
        assertTrue(loopbackErr.title.contains("回环"))
        assertFalse(loopbackErr.message.contains("Failed to connect", ignoreCase = true))

        val timeoutErr = NetworkErrorFormatter.formatThrowable(SocketTimeoutException("timeout"))
        assertTrue(timeoutErr.title.contains("超时"))
        assertFalse(timeoutErr.message.contains("SocketTimeout", ignoreCase = true))

        val dnsErr = NetworkErrorFormatter.formatThrowable(UnknownHostException("Unable to resolve host"))
        assertTrue(dnsErr.title.contains("找不到"))

        val qrExpired = NetworkErrorFormatter.formatHttpError(410, null, "qr_code_expired")
        assertTrue(qrExpired.contains("二维码已过期"))
    }

    // 6. P0-6 SafeWebView Strict Same-Origin Guard
    @Test
    fun safeWebViewOriginGuard_enforcesStrictSchemeHostPortMatch() {
        val origin = SafeWebViewOriginGuard.extractOrigin("http://192.168.1.10:6322/join/abc")
        assertNotNull(origin)
        assertTrue(SafeWebViewOriginGuard.isSameOrigin(origin, "http://192.168.1.10:6322/assets/app.js"))
        assertFalse(SafeWebViewOriginGuard.isSameOrigin(origin, "https://192.168.1.10:6322/join/abc"))
        assertFalse(SafeWebViewOriginGuard.isSameOrigin(origin, "http://192.168.1.10:8080/join/abc"))
        assertFalse(SafeWebViewOriginGuard.isSameOrigin(origin, "https://evil.example.com/phish"))
        assertFalse(SafeWebViewOriginGuard.isSameOrigin(origin, "javascript:alert(1)"))
    }

    // 7. P1-1 & P1-2: 2-Consecutive-Fix Geofence Hysteresis, parent_name, Activity Note, Radar Math & Daily Stats
    @Test
    fun geofenceHysteresis_preventsSingleFixFlaps_andFormatsActivityNoteAndStats() {
        val engine = MotionGeofenceEngine(strictTwoFixHysteresis = true)
        val cafe = SavedPlace(
            id = 7L,
            name = "街角咖啡馆",
            kind = "custom",
            latitude = 39.934512,
            longitude = 116.455123,
            radiusMeters = 100f,
            parentName = "艺术园区",
        )
        val t0 = 1_700_000_000_000L

        // 1st fix inside -> confirming (no premature ENTER!)
        val fix1 = engine.evaluate(39.934520, 116.455130, 0f, 15f, t0, listOf(cafe))
        assertNull(fix1.geofenceEvent)
        assertEquals(MotionGeofenceEngine.CONFIDENCE_CONFIRMING, fix1.matchedPlace.confidence)

        // 2nd consecutive fix inside -> confirmed ENTER with parent_name!
        val fix2 = engine.evaluate(39.934522, 116.455132, 0f, 12f, t0 + 15_000L, listOf(cafe))
        assertEquals(GeofenceEventType.ENTER, fix2.geofenceEvent)
        assertEquals(MotionGeofenceEngine.CONFIDENCE_CONFIRMED, fix2.matchedPlace.confidence)
        assertEquals("艺术园区", fix2.matchedPlace.parentName)
        assertEquals("7", fix2.matchedPlace.id)

        // 1st brief GPS jitter outside R_exit (~188m > 150m) -> departure_confirming (holds place, no premature EXIT!)
        val jitterOut1 = engine.evaluate(39.936200, 116.455123, 1.2f, 15f, t0 + 30_000L, listOf(cafe))
        assertNull(jitterOut1.geofenceEvent)
        assertTrue(jitterOut1.matchedPlace.matched)
        assertEquals(MotionGeofenceEngine.CONFIDENCE_DEPARTURE_CONFIRMING, jitterOut1.matchedPlace.confidence)

        // 2nd fix outside R_exit (only 30s elapsed < 60s) -> STILL departure_confirming!
        val jitterOut2 = engine.evaluate(39.936400, 116.455123, 1.2f, 12f, t0 + 60_000L, listOf(cafe))
        assertNull(jitterOut2.geofenceEvent)
        assertTrue(jitterOut2.matchedPlace.matched)
        assertEquals(MotionGeofenceEngine.CONFIDENCE_DEPARTURE_CONFIRMING, jitterOut2.matchedPlace.confidence)

        // 3rd consecutive fix outside R_exit spanning >= 60s -> confirmed EXIT!
        val confirmedOut = engine.evaluate(39.936700, 116.455123, 1.2f, 10f, t0 + 95_000L, listOf(cafe))
        assertEquals(GeofenceEventType.EXIT, confirmedOut.geofenceEvent)
        assertFalse(confirmedOut.matchedPlace.matched)
        assertEquals(MotionGeofenceEngine.CONFIDENCE_OUTSIDE, confirmedOut.matchedPlace.confidence)

        // Activity Note formatting
        assertEquals("活动备注：喝咖啡看书", LocationRepositoryImpl.formatLocationLabel("喝咖啡看书", "街角咖啡馆"))
        assertEquals("活动备注：加班中", LocationRepositoryImpl.formatLocationLabel("活动备注：加班中", "公司"))
        assertEquals("街角咖啡馆", LocationRepositoryImpl.formatLocationLabel("   ", "街角咖啡馆"))

        // Radar bearing & daily distance
        val northBearing = LocationStatsAndRadarMath.computeBearingDegrees(39.90, 116.40, 40.00, 116.40)
        assertEquals("北", LocationStatsAndRadarMath.formatDirectionCompass(northBearing))

        val trail = listOf(
            LocationTrailPoint(1, 39.9000, 116.4000, "wgs84", "gps", 5f, "", "walking", t0),
            LocationTrailPoint(2, 39.9010, 116.4000, "wgs84", "gps", 5f, "", "walking", t0 + 60_000L),
        )
        val distM = LocationStatsAndRadarMath.computeDailyTrailDistanceMeters(trail)
        assertTrue("Expected ~111m, got $distM", distM in 95.0..130.0)
        assertEquals("1小时20分", LocationStatsAndRadarMath.formatStayDuration(4800))
    }

    // 8. P2: 7 Accent Palettes WCAG Contrast, Crash Redaction, and Safe UI Reset Preserving Connection
    @Test
    fun allSevenAccentPalettesMeetWcag_crashLogRedactsSecrets_andSafeResetPreservesConnection() = runTest {
        for (preset in AccentPalettePreset.entries) {
            val light = BotanicalPalette.forPreset(preset, isDark = false, frostedDepth = 0f)
            val dark = BotanicalPalette.forPreset(preset, isDark = true, frostedDepth = 0f)
            assertEquals("Light default card alpha must be opaque for $preset", 1f, light.frostedCard.alpha, 1e-4f)
            assertEquals("Dark default card alpha must be opaque for $preset", 1f, dark.frostedCard.alpha, 1e-4f)
            val lightAccentContrast = BotanicalPalette.contrastRatio(light.accentOnPrimary, light.accentPrimary)
            val darkAccentContrast = BotanicalPalette.contrastRatio(dark.accentOnPrimary, dark.accentPrimary)
            assertTrue("Light accent button contrast for $preset ($lightAccentContrast) >= 4.5", lightAccentContrast >= 4.5)
            assertTrue("Dark accent button contrast for $preset ($darkAccentContrast) >= 4.5", darkAccentContrast >= 4.5)
        }

        // Crash log redaction
        val rawCrash = "Error at http://192.168.1.55:6322 Authorization: Bearer secret_token_abcdef123456789012345678 lat=39.934512"
        val sanitized = CrashReportStore.sanitize(rawCrash)
        assertFalse(sanitized.contains("192.168.1.55"))
        assertFalse(sanitized.contains("secret_token_abcdef123456789012345678"))
        assertFalse(sanitized.contains("39.934512"))

        // Safe UI Reset preserves gateway URLs & device name while resetting visual/reader/call prefs!
        val dsScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "safe_reset_test.preferences_pb") },
        )
        val store = PrivacySettingsStore(ds)
        store.update {
            it.copy(
                gatewayBaseUrl = "http://100.64.5.10:6322",
                gatewayFallbackUrls = listOf("http://192.168.1.10:6322"),
                deviceName = "My Phone",
                pairingId = "pair-1",
                locationPausedUntilEpochMs = 987654321L,
                healthConnectEnabled = true,
                lifeSignalsEnabled = true,
                deviceStatusSharingEnabled = false,
                accentPalette = AccentPalettePreset.MIST_LILAC,
                frostedDepth = 0.7f,
                customAvatarPath = "/tmp/avatar.png",
                callTalkMode = CallTalkMode.PUSH_TO_TALK,
                watchTogetherAutoDuckAudio = true,
                readerVolumeKeyPageTurn = true,
                readerLineSpacing = ReaderLineSpacing.SPACIOUS,
                readerPaperTheme = ReaderPaperTheme.NIGHT_INK,
            )
        }
        store.resetUiPreferencesPreservingConnection()
        val after = store.currentSettings()
        assertEquals("http://100.64.5.10:6322", after.gatewayBaseUrl)
        assertEquals(listOf("http://192.168.1.10:6322"), after.gatewayFallbackUrls)
        assertEquals("My Phone", after.deviceName)
        assertEquals("pair-1", after.pairingId)
        assertEquals(987654321L, after.locationPausedUntilEpochMs)
        assertTrue(after.healthConnectEnabled)
        assertTrue(after.lifeSignalsEnabled)
        assertFalse(after.deviceStatusSharingEnabled)
        assertEquals(AccentPalettePreset.BOTANICAL_JADE, after.accentPalette)
        assertEquals(0f, after.frostedDepth, 1e-4f)
        assertEquals("", after.customAvatarPath)
        assertEquals(CallTalkMode.PUSH_TO_TALK, after.callTalkMode)
        assertTrue(after.watchTogetherAutoDuckAudio)
        assertTrue(after.readerVolumeKeyPageTurn)
        assertEquals(ReaderLineSpacing.COMFORTABLE, after.readerLineSpacing)
        assertEquals(ReaderPaperTheme.XUAN_PAPER, after.readerPaperTheme)
    }

    // 9. P0-5 Multi-Endpoint Failover + Idempotent request_id + Loopback Room URL Rewrite End-to-End
    @Test
    fun togetherRepository_multiEndpointFailoverReusesRequestIdAndRewritesLoopbackRoomUrl() = runTest {
        val fallbackBaseUrl = server.url("/").toString().trimEnd('/')
        val deadPrimary = "http://127.0.0.1:1"
        var activeUrl = deadPrimary
        var failoverCalls = 0

        val fakeAuth = object : AuthRepository {
            override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState())
            override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
            override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) =
                GatewayResult.Error("unused")
            override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
            override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
            override suspend fun getActiveSessionToken(): String = "sess_failover"
            override suspend fun getGatewayBaseUrl(): String = activeUrl
            override suspend fun probeAndSwitchHealthyEndpoint(): String {
                failoverCalls += 1
                activeUrl = fallbackBaseUrl
                return fallbackBaseUrl
            }
            override suspend fun listPairedDevices() = GatewayResult.Success(emptyList<PairedDeviceInfo>())
            override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
            override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
            override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = flowOf(emptyList())
        }

        val api = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        val socketClient = TogetherSocketClient(okHttpClient, json, IoHostValidator())
        val reqStore = InMemoryIdempotentRequestStore()
        val repo = TogetherRepositoryImpl(
            authRepository = fakeAuth,
            apiClient = api,
            hostValidator = IoHostValidator(),
            togetherSocketClient = socketClient,
            watchResumeDao = StubWatchResumeDao,
            localBookDao = StubLocalBookDao,
            gameStatsDao = StubGameStatsDao,
            requestStore = reqStore,
        )

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"data":{"url":"http://127.0.0.1:8765/join/tkt_failover_1","mode":"call"}}""",
            ),
        )

        val result = repo.createTogetherRoom("call")
        assertTrue("Expected failover room create success, got $result", result is GatewayResult.Success)
        assertEquals(1, failoverCalls)
        val createdUrl = (result as GatewayResult.Success).data.url
        assertTrue("Loopback room URL must be rewritten to fallback host", createdUrl.startsWith(fallbackBaseUrl))
        assertTrue(createdUrl.endsWith("/join/tkt_failover_1"))

        val req = server.takeRequest()
        val bodyJson = json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertTrue(bodyJson["request_id"]!!.jsonPrimitive.content.startsWith("req_"))
    }

    // 10. P0-4 & P1-4 CallViewModel Camera Flip, PTT vs VAD, Companion TTS Mute & Pro Camera Controls
    @Test
    fun callViewModel_cameraFlip_pttVsVad_ttsMute_andProCameraStateTransitions() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val audioState = MutableStateFlow(CallAudioState(isConnected = true, isCompanionTtsEnabled = true))
                var lastTalkMode: CallTalkMode = CallTalkMode.CONTINUOUS_VAD
                var lastPttPressed = false
                var lastCameraActive = false
                var interruptedCount = 0

                val fakeController = object : CallSessionController {
                    override val state: StateFlow<CallAudioState> = audioState
                    override suspend fun connect(roomUrl: String, roleName: String) = Unit
                    override fun setMuted(muted: Boolean) {
                        audioState.value = audioState.value.copy(isMuted = muted)
                    }
                    override fun setSpeaker(enabled: Boolean) {
                        audioState.value = audioState.value.copy(isSpeakerOn = enabled)
                    }
                    override fun setTalkMode(mode: CallTalkMode) {
                        lastTalkMode = mode
                        audioState.value = audioState.value.copy(talkMode = mode)
                    }
                    override fun setPttPressed(pressed: Boolean) {
                        lastPttPressed = pressed
                        audioState.value = audioState.value.copy(isPttPressed = pressed)
                    }
                    override suspend fun setCompanionTtsEnabled(enabled: Boolean) {
                        audioState.value = audioState.value.copy(isCompanionTtsEnabled = enabled)
                    }
                    override suspend fun setCameraActive(active: Boolean) {
                        lastCameraActive = active
                    }
                    override fun updateLatestCameraFrame(jpegBytes: ByteArray?) = Unit
                    override fun interruptCompanionAudio() {
                        interruptedCount += 1
                    }
                    override suspend fun sendVideoFrame(jpegBytes: ByteArray) = Unit
                    override suspend fun sendTextPrompt(text: String) = Unit
                    override suspend fun reconnectNow() = Unit
                    override suspend fun disconnect() = Unit
                }

                val vm = CallViewModel(
                    callSessionController = fakeController,
                    togetherRepository = StubTogetherRepository,
                    companionRepository = StubCompanionRepository,
                    privacySettingsRepository = StubPrivacySettingsRepository,
                    hapticEngine = object : HapticFeedbackEngine {
                        override fun perform(emotion: HapticEmotion) = Unit
                    },
                    liveUpdatesController = object : LiveUpdatesController {
                        override fun ensureChannels() = Unit
                        override fun showActiveLiveUpdate(
                            id: Int,
                            title: String,
                            subtitle: String,
                            progressPercent: Int?,
                            categoryTag: String,
                        ) = Unit
                        override fun cancelLiveUpdate(id: Int) = Unit
                        override fun isPromotedNotificationSupported(): Boolean = false
                    },
                )
                val collectJob = backgroundScope.launch(dispatcher) { vm.uiState.collect {} }

                // Camera enable -> default front camera -> front soft flash works, rear torch ignored
                try {
                    vm.setCameraEnabled(true)
                    assertTrue(vm.uiState.value.isCameraEnabled)
                    assertFalse("A pending camera bind must not claim an active frame", lastCameraActive)
                    vm.onCameraFrame(byteArrayOf(1), periodic = false)
                    assertTrue(lastCameraActive)
                    assertTrue(vm.uiState.value.useFrontCamera)

                    vm.toggleFrontScreenFlash()
                    assertTrue(vm.uiState.value.isFrontScreenFlashOn)
                    vm.toggleRearTorch()
                    assertFalse("Rear torch must NOT turn on when front camera is active", vm.uiState.value.isRearTorchOn)

                    // Flip camera -> switches to rear, resets flash & zoom -> rear torch works, front flash ignored
                    vm.updateZoomRatio(3.5f)
                    assertEquals(3.5f, vm.uiState.value.zoomRatio, 1e-4f)
                    vm.flipCamera()
                    assertFalse("Switching lenses retires the old frame", lastCameraActive)
                    vm.onCameraFrame(byteArrayOf(2), periodic = false)
                    assertTrue(lastCameraActive)
                    assertFalse(vm.uiState.value.useFrontCamera)
                    assertFalse(vm.uiState.value.isFrontScreenFlashOn)
                    assertEquals(1.0f, vm.uiState.value.zoomRatio, 1e-4f)

                    vm.toggleRearTorch()
                    assertTrue(vm.uiState.value.isRearTorchOn)
                    vm.toggleFrontScreenFlash()
                    assertFalse("Front screen flash must NOT turn on when rear camera is active", vm.uiState.value.isFrontScreenFlashOn)

                    // Talk mode PTT <-> VAD, PTT hold, companion TTS mute, barge-in interrupt
                    vm.setTalkMode(CallTalkMode.PUSH_TO_TALK)
                    assertEquals(CallTalkMode.PUSH_TO_TALK, lastTalkMode)
                    vm.setPttPressed(true)
                    assertTrue(lastPttPressed)
                    vm.setPttPressed(false)
                    assertFalse(lastPttPressed)

                    vm.toggleCompanionTts()
                    assertFalse(vm.uiState.value.audioState.isCompanionTtsEnabled)
                    vm.interruptCompanionVoice()
                    assertEquals(1, interruptedCount)
                    vm.setCameraEnabled(false)
                    vm.onCameraFrame(byteArrayOf(3), periodic = true)
                    assertFalse(lastCameraActive)
                } finally {
                    collectJob.cancel()
                    vm.viewModelScope.cancel()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private object StubWatchResumeDao : WatchResumeDao {
        override fun observeLatest(): Flow<WatchResumeEntity?> = flowOf(null)
        override suspend fun getByUrl(mediaUrl: String): WatchResumeEntity? = null
        override suspend fun upsert(entity: WatchResumeEntity) = Unit
    }

    private object StubLocalBookDao : LocalBookDao {
        override fun observeAll(): Flow<List<LocalBookEntity>> = flowOf(emptyList())
        override suspend fun getAll(): List<LocalBookEntity> = emptyList()
        override suspend fun getById(id: Long): LocalBookEntity? = null
        override suspend fun upsert(entity: LocalBookEntity): Long = 1L
        override suspend fun updateProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int, updatedAtMs: Long) = Unit
        override suspend fun markSynced(bookId: Long, path: String, pairing: String, remoteId: String) = 1
    }

    private object StubGameStatsDao : GameStatsDao {
        override suspend fun claimRound(round: com.companion.space.core.database.GameRoundEntity) = 1L
        override suspend fun roundOutcome(identity: String): String? = null
        override fun observeAll(): Flow<List<GameStatsEntity>> = flowOf(emptyList())
        override suspend fun getAll(): List<GameStatsEntity> = emptyList()
        override suspend fun getByType(gameType: String): GameStatsEntity? = null
        override suspend fun upsert(entity: GameStatsEntity) = Unit
    }

    private object StubTogetherRepository : TogetherRepository {
        override val lastWatched: Flow<WatchResumeRecord?> = flowOf(null)
        override val localBooks: Flow<List<LocalBookRecord>> = flowOf(emptyList())
        override val gameStats: Flow<List<GameStatsRecord>> = flowOf(emptyList())
        override suspend fun createTogetherRoom(mode: String) = GatewayResult.Error("unused")
        override suspend fun createGameRoom(gameType: String) = GatewayResult.Error("unused")
        override suspend fun saveWatchProgress(record: WatchResumeRecord) = Unit
        override suspend fun recordGameOutcome(gameType: String, gameTitle: String, outcome: String) = Unit
        override suspend fun saveImportedBook(book: LocalBookRecord): Long = 1L
        override suspend fun updateBookProgress(bookId: Long, chapterTitle: String, paragraphIndex: Int) = Unit
        override suspend fun uploadBookToTogether(
            roomId: String,
            resumeToken: String,
            fileName: String,
            bytes: ByteArray,
        ) = GatewayResult.Success("test-book")
        override suspend fun importBookToTogetherRoom(
            roomUrl: String,
            fileName: String,
            bytes: ByteArray,
        ) = GatewayResult.Success("test-book")
    }

    private object StubCompanionRepository : CompanionRepository {
        override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence())
        override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
        override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
        override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
        override suspend fun refreshAll() = GatewayResult.Success(CompanionPresence())
        override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
        override fun startRealtimePush() = Unit
        override fun stopRealtimePush() = Unit
        override fun dismissHandoff() = Unit
        override suspend fun fetchMapScene() = GatewayResult.Success(MapSceneState())
        override suspend fun sendSceneChat(message: String) = GatewayResult.Success("ok")
        override suspend fun triggerSceneAction(action: String) = GatewayResult.Success(MapSceneState())
        override suspend fun buildAuthenticatedMapUrl(): String? = null
        override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
    }

    private object StubPrivacySettingsRepository : PrivacySettingsRepository {
        override val settings: Flow<PrivacySettings> = flowOf(PrivacySettings())
        override suspend fun currentSettings(): PrivacySettings = PrivacySettings()
        override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) = Unit
    }
}
