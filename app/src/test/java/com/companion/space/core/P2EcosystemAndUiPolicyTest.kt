package com.companion.space.core

import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.asSharePreview
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalCategory
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.signals.ExtractedLifeSignal
import com.companion.space.core.signals.ExtractionTier
import com.companion.space.core.signals.LifeSignalDetailProjector
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.feature.notebook.NotebookFormatter
import com.companion.space.ui.navigation.AppDestination
import com.companion.space.ui.theme.BotanicalGlassBackdropState
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P2EcosystemAndUiPolicyTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    @After
    fun tearDown() {
        PrivateNetworkPolicy.setTrustedCleartextHosts(emptySet())
    }

    @Test
    fun mobileBundle_refreshesBootstrapWhenServerTopologyVersionChangesAfterInitialBootstrap() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            PrivateNetworkPolicy.setTrustedCleartextHosts(setOf("127.0.0.1", "localhost"))
            val baseUrl = server.url("").toString().trimEnd('/')
            val client = GatewayApiClient(
                okHttpClient = OkHttpClient(),
                json = json,
            )

            // 1. Initial fetch: requests ?include_bootstrap=1 and caches topology_version=topo-v1
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("ETag", "\"etag-1\"")
                    .setBody(
                        """
                        {
                          "ok": true,
                          "topology_version": "topo-v1",
                          "bootstrap": {
                            "world_mode": "indoor",
                            "indoor_spaces": [
                              {
                                "space_id": "home-1",
                                "name": "小屋",
                                "rooms": [
                                  {"id": "living", "name": "客厅", "x": 0.1, "y": 0.1, "w": 0.4, "h": 0.4}
                                ]
                              }
                            ]
                          },
                          "state": {
                            "companion": {"room_id": "living", "location_name": "客厅"}
                          }
                        }
                        """.trimIndent(),
                    ),
            )
            // 2. Subsequent poll: requests ?include_bootstrap=0, server returns new topology_version=topo-v2 without inline bootstrap
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("ETag", "\"etag-2\"")
                    .setBody(
                        """
                        {
                          "ok": true,
                          "topology_version": "topo-v2",
                          "indoor_summary": {"space_id": "home-1", "room_count": 2},
                          "state": {
                            "companion": {"room_id": "study", "location_name": "书房"}
                          }
                        }
                        """.trimIndent(),
                    ),
            )
            // 3. Automatic bootstrap re-fetch: ?include_bootstrap=1 returns updated 2-room topology
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("ETag", "\"etag-2\"")
                    .setBody(
                        """
                        {
                          "ok": true,
                          "topology_version": "topo-v2",
                          "bootstrap": {
                            "world_mode": "indoor",
                            "indoor_spaces": [
                              {
                                "space_id": "home-1",
                                "name": "小屋",
                                "rooms": [
                                  {"id": "living", "name": "客厅", "x": 0.1, "y": 0.1, "w": 0.4, "h": 0.4},
                                  {"id": "study", "name": "书房", "x": 0.55, "y": 0.1, "w": 0.4, "h": 0.4}
                                ]
                              }
                            ]
                          },
                          "state": {
                            "companion": {"room_id": "study", "location_name": "书房"}
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            val first = client.fetchMapScene(baseUrl, "tok-1")
            assertTrue("First fetch must succeed: $first", first is GatewayResult.Success)
            val firstRooms = (first as GatewayResult.Success).data.indoorSpaces.flatMap { it.rooms }
            assertEquals(1, firstRooms.size)

            val second = client.fetchMapScene(baseUrl, "tok-1")
            assertTrue("Second fetch with topology bump must succeed: $second", second is GatewayResult.Success)
            val refreshedRooms = (second as GatewayResult.Success).data.indoorSpaces.flatMap { it.rooms }
            assertEquals(2, refreshedRooms.size)
            assertTrue(refreshedRooms.any { it.id == "study" })

            val req1 = server.takeRequest()
            val req2 = server.takeRequest()
            val req3 = server.takeRequest()
            assertEquals("/map/api/mobile-bundle?include_bootstrap=1", req1.path)
            assertEquals("/map/api/mobile-bundle?include_bootstrap=0", req2.path)
            assertEquals("/map/api/mobile-bundle?include_bootstrap=1", req3.path)

            server.enqueue(MockResponse().setBody("""{"ok":true,"topology_version":"topo-v3","state":{"room_id":"new"}}"""))
            server.enqueue(MockResponse().setResponseCode(503))
            assertTrue(client.fetchMapScene(baseUrl, "tok-1") is GatewayResult.Error)
            server.enqueue(MockResponse().setBody("""{"ok":true,"topology_version":"topo-v3","bootstrap":{"indoor_spaces":[]}}"""))
            val cleared = client.fetchMapScene(baseUrl, "tok-1")
            assertTrue(cleared is GatewayResult.Success && cleared.data.indoorSpaces.isEmpty())
            assertEquals("/map/api/mobile-bundle?include_bootstrap=0", server.takeRequest().path)
            assertEquals("/map/api/mobile-bundle?include_bootstrap=1", server.takeRequest().path)
            val retry = server.takeRequest()
            assertEquals("/map/api/mobile-bundle?include_bootstrap=1", retry.path)
            assertNull(retry.getHeader("If-None-Match"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun lifeSignalDetailProjector_emitsCepV2CanonicalAndLegacyCompatFields_andStripsSourceInMinimalMode() {
        val signal = ExtractedLifeSignal(
            cardKey = "delivery:meituan:order123",
            packageName = "com.sankuai.meituan",
            appLabel = "美团外卖",
            category = LifeSignalCategory.FOOD_DELIVERY,
            categoryWire = "food_delivery",
            kind = "food_delivery",
            stage = "arriving",
            isOngoing = true,
            extractedTier = ExtractionTier.TIER1_A16_PROGRESS,
            capturedAtMs = 1_735_000_000_000L,
            etaMinutes = 6,
            progressPercent = 82,
            storeOrBrand = "鲜花咖啡",
            summary = "骑手距你 300 米",
        )

        val balanced = LifeSignalDetailProjector.project(signal, LifeSignalDetailLevel.BALANCED)
        assertEquals("arriving", balanced.stage)
        assertEquals("arriving", balanced.status)
        assertEquals("food_delivery", balanced.kind)
        assertEquals("food_delivery", balanced.cardType)
        assertEquals("com.sankuai.meituan", balanced.appPackage)
        assertEquals("美团外卖", balanced.appLabel)
        assertEquals("美团外卖", balanced.source)
        assertEquals(82, balanced.progressPercent)
        assertEquals(82, balanced.progressPct)

        val minimal = LifeSignalDetailProjector.project(signal, LifeSignalDetailLevel.MINIMAL)
        assertEquals("arriving", minimal.stage)
        assertEquals("arriving", minimal.status)
        assertEquals("MINIMAL mode must not leak appPackage", "", minimal.appPackage)
        assertEquals("MINIMAL mode must not leak appLabel", "", minimal.appLabel)
        assertNull("MINIMAL mode must not leak source alias", minimal.source)

        val batchJson = json.encodeToString(
            LifeSignalBatchRequest(
                cards = listOf(balanced),
                removedCardKeys = listOf("delivery:meituan:old"),
                capturedAt = 1_735_000_000.0,
            ),
        )
        assertTrue(batchJson.contains("\"removed_card_keys\""))
        assertTrue(batchJson.contains("\"app_package\""))
        assertTrue(batchJson.contains("\"stage\""))
        assertTrue(batchJson.contains("\"kind\""))
    }

    @Test
    fun notebookFormatter_buildsCepV2VoiceAndImageMomentRequests() {
        val voiceEntry = DiaryEntry(
            id = 1L,
            title = "晚风语音",
            content = "今天散步很舒服",
            moodEmoji = "🌙",
            createdAtMs = 1_735_000_000_000L,
            updatedAtMs = 1_735_000_000_000L,
        )
        val voiceReq = NotebookFormatter.buildMomentRequest(
            entry = voiceEntry,
            mediaBase64 = "UklGRg==",
            mimeType = "audio/mp4",
            durationMs = 12_500L,
            nowMs = 1_735_000_000_000L,
        )
        assertEquals("audio", voiceReq.kind)
        assertEquals("audio", voiceReq.mediaType)
        assertEquals("UklGRg==", voiceReq.audioBase64)
        assertEquals(12.5, voiceReq.audioDurationSec ?: 0.0, 1e-3)
        assertTrue(voiceReq.caption.contains(voiceEntry.content))
        assertNull("A typed caption is not a speech transcript", voiceReq.transcript)
        assertEquals("UklGRg==", voiceReq.mediaBase64)

        val serializedVoice = json.parseToJsonElement(json.encodeToString(MomentUploadRequest.serializer(), voiceReq)).jsonObject
        assertEquals("audio", serializedVoice["media_type"]?.jsonPrimitive?.content)
        assertEquals("UklGRg==", serializedVoice["audio_base64"]?.jsonPrimitive?.content)
        assertNotNull(serializedVoice["audio_duration_sec"])

        val imageReq = NotebookFormatter.buildMomentRequest(
            entry = voiceEntry,
            mediaBase64 = "/9j/4AAQ",
            mimeType = "image/jpeg",
            nowMs = 1_735_000_000_000L,
        )
        assertEquals("image", imageReq.kind)
        assertEquals("image", imageReq.mediaType)
        assertEquals("/9j/4AAQ", imageReq.mediaBase64)
        assertNull(imageReq.audioBase64)
        val snapshot = com.companion.space.core.model.LocationSnapshot(
            available = true, latitude = 31.23456, longitude = 121.45678,
            exactLatitude = 31.2345678, exactLongitude = 121.4567890,
            addressPrecision = "district", capturedAt = 1000.0,
        )
        val preview = snapshot.asSharePreview(nowMs = 1_000_001L)!!
        assertEquals(31.23, preview.latitude, 1e-6)
        assertEquals(121.46, preview.longitude, 1e-6)
        assertNull(snapshot.asSharePreview(nowMs = 2_000_000L))
        assertNull(NotebookFormatter.buildMomentRequest(voiceEntry, locationSnapshot = snapshot).location)
    }

    @Test
    fun mapThemeScript_syncsBotanicalDarkAndLightPaletteTokens() {
        val darkScript = RetainedMapWebViewHelper.buildSetThemeScript(
            isDark = true,
            accentHex = "#78C49B",
            accentSoftHex = "#1A3229",
            surfaceHex = "#152520",
            backgroundHex = "#0C1613",
            textPrimaryHex = "#E4EFE9",
            textSecondaryHex = "#A3B8AE",
            embedTheme = "night",
            textFaintHex = "#93ABA1",
        )
        assertTrue(darkScript.contains("embedTheme:'night'"))
        assertTrue(darkScript.contains("scheme:'dark'"))
        assertTrue(darkScript.contains("dataset.embedTheme=p.scheme"))
        assertFalse("Wrong non-canonical --mc-bg must be removed", darkScript.contains("--mc-bg"))
        assertTrue(darkScript.contains("--mc-canvas"))
        assertTrue(darkScript.contains("#0C1613"))
        assertTrue(darkScript.contains("--mc-surface"))
        assertTrue(darkScript.contains("#152520"))
        assertTrue(darkScript.contains("--mc-text"))
        assertTrue(darkScript.contains("#E4EFE9"))
        assertFalse("Wrong non-canonical --mc-text-muted must be removed", darkScript.contains("--mc-text-muted"))
        assertTrue(darkScript.contains("--mc-text-soft"))
        assertTrue(darkScript.contains("#A3B8AE"))
        assertTrue(darkScript.contains("--mc-text-faint"))
        assertTrue(darkScript.contains("#93ABA1"))
        assertTrue(darkScript.contains("mcOverlayActive==='true'"))
        assertTrue(darkScript.contains("__MC_SET_THEME__"))
    }

    @Test
    fun botanicalGlassBackdropState_tracksActiveConsumersWithoutDrawPhaseStateWrites() {
        val state = BotanicalGlassBackdropState.createForTest()
        assertFalse(state.hasActiveConsumers)
        assertFalse(state.hasRecordedContent)

        assertEquals(1, state.attachConsumer())
        assertTrue(state.hasActiveConsumers)
        state.hasRecordedContent = true

        assertEquals(2, state.attachConsumer())
        assertEquals(1, state.detachConsumer())
        assertTrue("Still has 1 consumer", state.hasActiveConsumers)
        assertTrue("Content remains valid while consumers exist", state.hasRecordedContent)

        assertEquals(0, state.detachConsumer())
        assertFalse(state.hasActiveConsumers)
        assertFalse("Detaching final consumer must invalidate stale recorded content", state.hasRecordedContent)

        // Extra detach must clamp cleanly at 0 without underflowing
        assertEquals(0, state.detachConsumer())
        assertFalse(state.hasActiveConsumers)
    }

    @Test
    fun roomNavigationKeepsTicketsOutOfRestoredRoutes() {
        val rooms = com.companion.space.ui.navigation.RoomLaunchStore()
        val request = com.companion.space.ui.navigation.RoomLaunch(
            pairingId = "pair-a", roomUrl = "http://127.0.0.1/join/test-ticket",
        )
        val id = rooms.hold(request)
        val route = AppDestination.read(bookId = 42L, launch = id)
        assertTrue(route.startsWith("read?bookId=42&launch="))
        assertFalse(route.contains("test-ticket"))
        assertEquals(request, rooms.read(id, "pair-a"))
        assertEquals(null, rooms.read(id, "pair-b"))
        rooms.keepOnly("pair-b")
        assertEquals(null, rooms.read(id, "pair-a"))
    }
}
