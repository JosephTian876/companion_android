package com.companion.space.core

import com.companion.space.core.model.DeviceActivityRequest
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.MomentLocationPayload
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.QrRedeemRequest
import com.companion.space.core.model.RefreshTokenRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class GatewayApiClientTest {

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
        server.shutdown()
    }

    @Test
    fun fetchCompanionPresenceParsesV2Payload() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "role_name": "小星",
                    "avatar_url": "/avatar",
                    "mood": "calm_warm",
                    "mood_label": "平静而温暖",
                    "mood_emoji": "🎹",
                    "local_city": "苏黎世",
                    "timezone": "Europe/Zurich",
                    "local_time_display": "19:15",
                    "weather": {
                      "condition": "snow",
                      "label": "小雪",
                      "icon": "snow",
                      "temperature_c": -1.0,
                      "is_night": true
                    },
                    "room": "书房",
                    "activity": "刚泡好一杯热红茶",
                    "short_quote": "今晚窗外又飘雪了，你那边别熬太晚。",
                    "companion_coords": {"latitude": 47.3769, "longitude": 8.5417},
                    "user_city": "北京",
                    "distance_km": 7985,
                    "map_available": true,
                    "source": "map_and_v2_state"
                  }
                }
                """.trimIndent()
            )
        )

        val baseUrl = server.url("/").toString().trimEnd('/')
        val res = client.fetchCompanionPresence(baseUrl, "sess_v2_token")

        assertTrue(res is GatewayResult.Success)
        val presence = (res as GatewayResult.Success).data
        assertEquals("小星", presence.roleName)
        assertEquals("苏黎世", presence.localCity)
        assertEquals(7985.0, presence.distanceKm!!, 1e-6)
        assertEquals("snow", presence.weather.condition)
        assertTrue(presence.mapAvailable)

        val req = server.takeRequest()
        assertEquals("/companion/presence", req.path)
        assertEquals("Bearer sess_v2_token", req.getHeader("Authorization"))
    }

    @Test
    fun fetchCompanionPresenceFallsBackToV1PersonaAndStatusOn404() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        // 1. /companion/presence -> 404 (v1 server)
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"ok": false, "message": "not found"}"""))
        // 2. /persona -> 200
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok": true, "bot_name": "小星", "source": "v1"}"""))
        // 3. /status -> 200
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "api_version": "1.0",
                    "paired": true,
                    "location": {
                      "available": true,
                      "amap": {"city": "北京市", "district": "朝阳区"}
                    },
                    "map": {"available": false}
                  }
                }
                """.trimIndent()
            )
        )

        val baseUrl = server.url("/").toString().trimEnd('/')
        val res = client.fetchCompanionPresence(baseUrl, "sess_v1_token")

        assertTrue(res is GatewayResult.Success)
        val presence = (res as GatewayResult.Success).data
        assertEquals("小星", presence.roleName)
        assertEquals("北京市", presence.userCity)
        assertEquals("v1_synthesized", presence.source)
        assertEquals("/companion/presence", server.takeRequest().path)
        assertEquals("/persona", server.takeRequest().path)
        assertEquals("/status", server.takeRequest().path)
    }

    @Test
    fun authRefreshRequiresValidSessionAndNeverRePairsOnRejection() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        val baseUrl = server.url("/").toString().trimEnd('/')

        // Case A: v2 /auth/refresh succeeds
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "session_token": "new_sess_v2",
                    "session_expires_at": 1796754900.0,
                    "refresh_token": "rotated_refresh_v2",
                    "refresh_expires_at": 1798742100.0,
                    "device_id": "android-dev-01",
                    "user_id": "u_001",
                    "api_version": "2.0"
                  }
                }
                """.trimIndent()
            )
        )

        val v2Res = client.refreshSession(
            baseUrl = baseUrl,
            request = RefreshTokenRequest(refreshToken = "old_refresh", deviceId = "android-dev-01", deviceName = "Android Phone"),
        )
        assertTrue(v2Res is GatewayResult.Success)
        assertEquals("new_sess_v2", (v2Res as GatewayResult.Success).data.sessionToken)
        assertEquals("rotated_refresh_v2", v2Res.data.refreshToken)
        assertEquals("/auth/refresh", server.takeRequest().path)

        for (status in listOf(401, 403, 404, 405)) {
            server.enqueue(MockResponse().setResponseCode(status).setBody("""{"ok":false,"code":"rejected"}"""))
            val rejected = client.refreshSession(baseUrl, RefreshTokenRequest("old_refresh", "android-dev-01"))
            assertEquals(status, (rejected as GatewayResult.Error).httpCode)
            assertEquals("/auth/refresh", server.takeRequest().path)
        }
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{}}"""))
        val empty = client.refreshSession(baseUrl, RefreshTokenRequest("old_refresh", "android-dev-01"))
        assertEquals("missing_session", (empty as GatewayResult.Error).errorCode)
        assertEquals(6, server.requestCount)

        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{}}"""))
        assertTrue(client.revokeDevice(baseUrl, "active", "other") is GatewayResult.Error)
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"closed":true,"refresh_revoked":false}}"""))
        assertTrue(client.closeSession(baseUrl, "active", true) is GatewayResult.Error)
    }

    @Test
    fun qrRedeemAndMomentUploadWorkPerV2Contract() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        val baseUrl = server.url("/").toString().trimEnd('/')

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "session_token": "qr_sess_123",
                    "refresh_token": "qr_refr_456",
                    "device_id": "android-01",
                    "api_version": "2.0",
                    "role_name": "小星"
                  }
                }
                """.trimIndent()
            )
        )
        val qrRes = client.redeemQr(
            baseUrl = baseUrl,
            request = QrRedeemRequest(code = "ephemeral_code_32", deviceName = "Android Phone", deviceId = "android-01"),
        )
        assertTrue(qrRes is GatewayResult.Success)
        assertEquals("qr_sess_123", (qrRes as GatewayResult.Success).data.sessionToken)
        assertEquals("/auth/qr-redeem", server.takeRequest().path)

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "moment_id": "mom_20261201_ab12cd",
                    "kind": "photo",
                    "delivered_to_chat": true,
                    "pinned_to_map": true,
                    "map_pin_id": "pin_9812"
                  }
                }
                """.trimIndent()
            )
        )
        val momentRes = client.uploadMoment(
            baseUrl = baseUrl,
            sessionToken = "qr_sess_123",
            request = MomentUploadRequest(
                kind = "photo",
                caption = "下班路上的橘子海晚霞",
                mediaBase64 = "aGVsbG8=",
                mimeType = "image/jpeg",
                capturedAt = 1796150100.0,
                location = MomentLocationPayload(39.934512, 116.455123, "wgs84", "三里屯附近"),
                pinToMap = true,
            ),
        )
        assertTrue(momentRes is GatewayResult.Success)
        val moment = (momentRes as GatewayResult.Success).data
        assertEquals("mom_20261201_ab12cd", moment.momentId)
        assertTrue(moment.pinnedToMap)
        assertEquals("pin_9812", moment.mapPinId)
        assertEquals("/moment", server.takeRequest().path)
    }

    @Test
    fun extendedLocationPreservesSixDecimalsAndParsesAmapPreviewAnd409Heartbeat() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        val baseUrl = server.url("/").toString().trimEnd('/')

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "available": true,
                    "latitude": 39.935,
                    "longitude": 116.455,
                    "exact_latitude": 39.934512,
                    "exact_longitude": 116.455123,
                    "coord_system": "wgs84",
                    "provider": "gps",
                    "accuracy_m": 4.2,
                    "address_precision": "street",
                    "amap": {
                      "city": "北京市",
                      "district": "朝阳区",
                      "street": "三里屯路",
                      "street_label": "北京市朝阳区 · 三里屯路附近"
                    },
                    "effective_prompt_preview": "北京市朝阳区 · 三里屯路附近"
                  }
                }
                """.trimIndent()
            )
        )

        val locRes = client.uploadLocation(
            baseUrl = baseUrl,
            sessionToken = "sess_tok",
            request = LocationUploadRequest(
                latitude = 39.9345124,
                longitude = 116.4551232,
                provider = "gps",
                coordSystem = "wgs84",
                accuracyM = 4.2,
                capturedAt = 1796150100.0,
                motionState = "walking",
                geofenceEvent = "exit",
            ),
        )

        assertTrue(locRes is GatewayResult.Success)
        val snap = (locRes as GatewayResult.Success).data
        assertNotNull(snap.amap)
        assertEquals("朝阳区", snap.amap?.district)
        assertEquals("北京市朝阳区 · 三里屯路附近", snap.effectivePromptPreview)

        val recorded = server.takeRequest()
        assertEquals("/location", recorded.path)
        val sentJson = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals(39.934512, sentJson["latitude"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(116.455123, sentJson["longitude"]!!.jsonPrimitive.double, 1e-9)
        assertEquals("gps", sentJson["provider"]!!.jsonPrimitive.content)
        assertEquals("wgs84", sentJson["coord_system"]!!.jsonPrimitive.content)

        // Test 409 reacquire_location heartbeat handling
        server.enqueue(
            MockResponse().setResponseCode(409).setBody(
                """{"ok": false, "code": "mobile_location_reacquire_required", "reacquire_location": true, "message": "位置已过期"}"""
            )
        )
        val hbRes = client.sendLocationHeartbeat(baseUrl, "sess_tok")
        assertTrue(hbRes is GatewayResult.Error)
        val err = hbRes as GatewayResult.Error
        assertEquals(409, err.httpCode)
        assertTrue(err.reacquireLocation)
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"ok":false,"code":"revision_conflict"}"""))
        val conflict = client.sendLocationHeartbeat(baseUrl, "sess_tok")
        assertTrue(conflict is GatewayResult.Error && !conflict.reacquireLocation)
        val fresh = LocationUploadRequest(1.1, 2.2, "gps", "wgs84", 12.0, capturedAt = 100.125, requestId = "fix-b")
        fun receipt(id: String) = MockResponse().setBody(
            """{"ok":true,"data":{"available":true,"accepted":true,"captured_at":100.125,"received_at":101,"request_id":"$id"}}""",
        )
        server.enqueue(receipt("fix-a"))
        val mismatched = client.uploadLocation(baseUrl, "sess_tok", fresh)
        assertTrue(mismatched is GatewayResult.Error && mismatched.uncertain)
        server.enqueue(receipt("fix-b"))
        assertTrue(client.uploadLocation(baseUrl, "sess_tok", fresh) is GatewayResult.Success)
    }

    @Test
    fun extendedDeviceActivitySerializesOptionalNowPlayingAndRoutineSignal() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        val baseUrl = server.url("/").toString().trimEnd('/')

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "available": true,
                    "category": "music",
                    "app_label": "QQ音乐",
                    "display_title": "QQ音乐",
                    "now_playing": {
                      "title": "届かない恋",
                      "artist": "上原れな",
                      "app": "QQ音乐",
                      "is_playing": true
                    },
                    "routine_signal": "bedtime_likely"
                  }
                }
                """.trimIndent()
            )
        )

        val res = client.uploadDeviceActivity(
            baseUrl = baseUrl,
            sessionToken = "sess_tok",
            request = DeviceActivityRequest(
                consent = true,
                capturedAt = 1796150100.0,
                appId = "com.tencent.qqmusic",
                appLabel = "QQ音乐",
                displayTitle = "QQ音乐",
                category = "music",
                musicPlaying = true,
                musicSource = "QQ音乐",
                nowPlaying = NowPlayingInfo(
                    title = "届かない恋",
                    artist = "上原れな",
                    album = "WHITE ALBUM2 Original Soundtrack",
                    app = "QQ音乐",
                    isPlaying = true,
                ),
                routineSignal = "bedtime_likely",
            ),
        )
        assertTrue(res is GatewayResult.Success)
        val snap = (res as GatewayResult.Success).data
        assertEquals("届かない恋", snap.nowPlaying?.title)
        assertEquals("bedtime_likely", snap.routineSignal)

        val sentBody = server.takeRequest().body.readUtf8()
        val sentJson = json.parseToJsonElement(sentBody).jsonObject
        assertNotNull(sentJson["now_playing"])
        assertEquals("bedtime_likely", sentJson["routine_signal"]?.jsonPrimitive?.content)

        // When opt-in fields are null, verify they are cleanly omitted (not sent as junk)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok": true, "data": {"available": true}}"""))
        client.uploadDeviceActivity(
            baseUrl = baseUrl,
            sessionToken = "sess_tok",
            request = DeviceActivityRequest(
                consent = true,
                capturedAt = 1796150200.0,
                appId = "tv.danmaku.bili",
                appLabel = "B站",
                displayTitle = "B站",
                category = "video",
                nowPlaying = null,
                routineSignal = null,
            ),
        )
        val secondBody = server.takeRequest().body.readUtf8()
        val secondJson = json.parseToJsonElement(secondBody).jsonObject
        assertFalse(secondJson.containsKey("now_playing"))
        assertFalse(secondJson.containsKey("routine_signal"))
    }

    @Test
    fun fetchCompanionPresenceParsesFloatDistanceKmAndNullRoom() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "role_name": "小星",
                    "local_city": "苏黎世",
                    "user_city": "北京",
                    "room": null,
                    "distance_km": 12.3,
                    "map_available": true,
                    "source": "map_and_v2_state"
                  }
                }
                """.trimIndent()
            )
        )

        val baseUrl = server.url("/").toString().trimEnd('/')
        val res = client.fetchCompanionPresence(baseUrl, "sess_v2_token")

        assertTrue("Expected Success on float distance_km & null room, got $res", res is GatewayResult.Success)
        val presence = (res as GatewayResult.Success).data
        assertEquals(12.3, presence.distanceKm!!, 1e-6)
        assertEquals("", presence.room)
    }

    @Test
    fun fetchStatusParsesLiveServerGameDescriptorsWithGameTypeAndLabel() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "api_version": "2.0",
                    "paired": true,
                    "games": {
                      "available": true,
                      "enabled": true,
                      "running": true,
                      "ready": true,
                      "games": [
                        {
                          "game_type": "native_v2:gomoku",
                          "label": "五子棋",
                          "description": "陪伴游戏房间",
                          "enabled": true,
                          "mode": "native_v2"
                        },
                        {
                          "game_type": "native_v2:tictactoe",
                          "label": "井字棋",
                          "description": "陪伴游戏房间",
                          "enabled": true,
                          "mode": "native_v2"
                        },
                        {
                          "game_type": "native_v2:pig_dice",
                          "label": "掷骰竞分",
                          "description": "陪伴游戏房间",
                          "enabled": true,
                          "mode": "native_v2"
                        }
                      ]
                    }
                  }
                }
                """.trimIndent()
            )
        )

        val baseUrl = server.url("/").toString().trimEnd('/')
        val res = client.fetchStatus(baseUrl, "sess_v2_token")

        assertTrue(res is GatewayResult.Success)
        val games = (res as GatewayResult.Success).data.games.games
        assertEquals(3, games.size)
        assertEquals("native_v2:gomoku", games[0].resolvedId)
        assertEquals("五子棋", games[0].resolvedTitle)
        assertEquals("gomoku", games[0].canonicalKind)
        assertEquals("native_v2", games[0].mode)
        assertTrue(games[0].enabled)

        assertEquals("native_v2:tictactoe", games[1].resolvedId)
        assertEquals("井字棋", games[1].resolvedTitle)
        assertEquals("tictactoe", games[1].canonicalKind)

        assertEquals("native_v2:pig_dice", games[2].resolvedId)
        assertEquals("掷骰竞分", games[2].resolvedTitle)
        assertEquals("pig_dice", games[2].canonicalKind)
    }

    @Test
    fun listPairedDevicesHandlesNullLastSeenAndRefreshExpiresAt() = runTest {
        val client = GatewayApiClient(okHttpClient, json, StandardTestDispatcher(testScheduler))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "ok": true,
                  "data": {
                    "devices": [
                      {
                        "device_id": "dev_null_ts",
                        "device_name": "Android Phone",
                        "created_at": 1796150000.0,
                        "last_seen_at": null,
                        "refresh_expires_at": null,
                        "current": true
                      }
                    ]
                  }
                }
                """.trimIndent()
            )
        )

        val baseUrl = server.url("/").toString().trimEnd('/')
        val res = client.listPairedDevices(baseUrl, "sess_v2_token")

        assertTrue("Expected Success on null timestamps, got $res", res is GatewayResult.Success)
        val devices = (res as GatewayResult.Success).data
        assertEquals(1, devices.size)
        assertEquals("dev_null_ts", devices[0].deviceId)
        assertEquals(0.0, devices[0].lastSeenAt, 1e-6)
        assertEquals(0.0, devices[0].refreshExpiresAt, 1e-6)
        assertTrue(devices[0].current)
    }

    @Test
    fun sendMapSceneChatUses90sLongRequestReadTimeout() = runTest {
        val observedTimeouts = mutableMapOf<String, Int>()
        val shortBaseClient = OkHttpClient.Builder()
            .readTimeout(150L, TimeUnit.MILLISECONDS)
            .addInterceptor(PrivateCleartextGuardInterceptor())
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    observedTimeouts[req.url.encodedPath] = chain.readTimeoutMillis()
                    chain.proceed(req)
                },
            )
            .build()

        val client = GatewayApiClient(shortBaseClient, json, StandardTestDispatcher(testScheduler))
        assertEquals(90_000, client.longRequestClient.readTimeoutMillis)
        assertSame(client.longRequestClient, client.roomCreationClient)

        val baseUrl = server.url("/").toString().trimEnd('/')

        // Delay response beyond the 150ms base client timeout to prove sendMapSceneChat
        // executes on the 90s longRequestClient rather than timing out on the default client.
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeadersDelay(350L, TimeUnit.MILLISECONDS)
                .setBody(
                    """
                    {
                      "ok": true,
                      "data": {
                        "reply_message": {
                          "text": "慢慢想清楚啦，窗边泡好了热茶。"
                        }
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val chatRes = client.sendMapSceneChat(baseUrl, "sess_map_token", "在想什么呢？")
        assertTrue("Expected Success on delayed scene chat, got $chatRes", chatRes is GatewayResult.Success)
        assertEquals("慢慢想清楚啦，窗边泡好了热茶。", (chatRes as GatewayResult.Success).data.text)
        assertEquals(90_000, observedTimeouts["/map/api/scene/chat"])

        val recorded = server.takeRequest()
        assertEquals("/map/api/scene/chat", recorded.path)
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"ok":false,"status":"unavailable","message":"offline"}}"""))
        assertTrue(client.sendMapSceneChat(baseUrl, "sess_map_token", "test") is GatewayResult.Error)
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"scene_snapshot":{"status_line":"status"}}}"""))
        assertTrue(client.sendMapSceneChat(baseUrl, "sess_map_token", "test") is GatewayResult.Error)
        assertEquals("POST", recorded.method)
        val sentJson = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertTrue(sentJson["request_id"]?.jsonPrimitive?.content?.isNotBlank() == true)
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"status":"unknown","reply":"stale"}}"""))
        val unknown = client.sendMapSceneChat(baseUrl, "sess_map_token", "test")
        assertTrue(unknown is GatewayResult.Error && unknown.uncertain)
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"request_id":"other","reply":"stale"}}"""))
        val stale = client.sendMapSceneChat(baseUrl, "sess_map_token", "test", requestId = "current")
        assertTrue(stale is GatewayResult.Error && stale.uncertain)
        assertEquals("在想什么呢？", sentJson["text"]?.jsonPrimitive?.content)
        assertEquals("在想什么呢？", sentJson["message"]?.jsonPrimitive?.content)

        // Contrast: lightweight map health check continues using the default client readTimeout.
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok": true}"""))
        val healthRes = client.fetchMapHealth(baseUrl, "sess_map_token")
        assertTrue(healthRes is GatewayResult.Success)
        assertEquals(150, observedTimeouts["/map/health"])
    }

    @Test
    fun importNovelToTogetherUses90sLongRequestReadTimeout() = runTest {
        val observedTimeouts = mutableMapOf<String, Int>()
        val shortBaseClient = OkHttpClient.Builder()
            .readTimeout(150L, TimeUnit.MILLISECONDS)
            .addInterceptor(PrivateCleartextGuardInterceptor())
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    observedTimeouts[req.url.encodedPath] = chain.readTimeoutMillis()
                    chain.proceed(req)
                },
            )
            .build()

        val client = GatewayApiClient(shortBaseClient, json, StandardTestDispatcher(testScheduler))
        assertEquals(90_000, client.longRequestClient.readTimeoutMillis)

        val baseUrl = server.url("/").toString().trimEnd('/')

        // Delay response beyond the 150ms base client timeout to prove importNovelToTogether
        // executes on the 90s longRequestClient rather than timing out on the default client.
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeadersDelay(350L, TimeUnit.MILLISECONDS)
                .setBody("""{"ok":true,"book":{"id":"book-123"}}"""),
        )

        val payload = "第一章 清晨窗边的微风。".toByteArray(Charsets.UTF_8)
        val importRes = client.importNovelToTogether(
            baseUrl = baseUrl,
            sessionToken = "sess_novel_token",
            roomId = "room_read_42",
            resumeToken = "resume_tok_99",
            fileName = "sample_novel.epub",
            bytes = payload,
        )
        assertTrue("Expected Success on delayed novel import, got $importRes", importRes is GatewayResult.Success)
        assertEquals("book-123", (importRes as GatewayResult.Success).data)
        assertEquals(90_000, observedTimeouts["/api/novels/import"])

        val recorded = server.takeRequest()
        assertEquals("/api/novels/import", recorded.path)
        assertEquals("POST", recorded.method)
        assertEquals("sess_novel_token", recorded.getHeader("X-Companion-Mobile-Token"))
        assertEquals("Bearer sess_novel_token", recorded.getHeader("Authorization"))
        assertEquals("room_read_42", recorded.getHeader("X-Together-Room"))
        assertEquals("resume_tok_99", recorded.getHeader("X-Together-Resume"))
        val rawMultipart = recorded.body.readUtf8()
        assertTrue(rawMultipart.contains("filename=\"sample_novel.epub\""))
        assertTrue(rawMultipart.contains("application/epub+zip"))
        assertTrue(rawMultipart.contains("第一章 清晨窗边的微风。"))

        // Contrast: lightweight health check continues using the default client readTimeout.
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok": true, "data": {"status": "ok"}}"""))
        val healthRes = client.fetchHealth(baseUrl)
        assertTrue(healthRes is GatewayResult.Success)
        assertEquals(150, observedTimeouts["/health"])
    }
}
