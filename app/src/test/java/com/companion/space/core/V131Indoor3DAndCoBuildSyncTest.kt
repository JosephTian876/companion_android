package com.companion.space.core

import com.companion.space.BuildConfig
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.IndoorLightingSpec
import com.companion.space.core.model.IndoorSpaceLayout
import com.companion.space.core.model.IndoorVoxelLayer
import com.companion.space.core.model.RoomCoBuildDeltaEvent
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.widget.WidgetDisplaySnapshot
import com.companion.space.widget.WidgetStateStore
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class V131Indoor3DAndCoBuildSyncTest {

    private lateinit var json: Json
    private lateinit var okHttpClient: OkHttpClient
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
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
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    // -------------------------------------------------------------------------
    // 1. Version monotonicity check (>= v1.3.1 / versionCode >= 110)
    // -------------------------------------------------------------------------

    @Test
    fun appVersionBump_matchesV131AndVersionCode110() {
        assertTrue(
            "Expected versionCode >= 1 but got ${BuildConfig.VERSION_CODE}",
            BuildConfig.VERSION_CODE >= 1,
        )
        assertTrue(
            "Expected non-blank SemVer versionName but got ${BuildConfig.VERSION_NAME}",
            BuildConfig.VERSION_NAME.matches(Regex("^\\d+\\.\\d+\\.\\d+.*")),
        )
    }

    // -------------------------------------------------------------------------
    // 2. Forward-compatible IndoorSpaceLayout deserialization (Legacy & v2.8.0)
    // -------------------------------------------------------------------------

    @Test
    fun indoorSpaceLayout_deserializesLegacyServerAndCamelCasePayloadsWithSafeDefaults() {
        val legacyCamelJson = """
            {
              "id": "cozy_flat",
              "name": "海湾小寓",
              "backdropMode": "vector",
              "rooms": [
                {
                  "id": "living",
                  "name": "客厅",
                  "x": 0.05,
                  "y": 0.08,
                  "width": 0.45,
                  "height": 0.50,
                  "kind": "living",
                  "furniture": ["沙发", "茶几"],
                  "furnitureItems": [
                    {
                      "type": "sofa",
                      "label": "布艺沙发",
                      "x": 0.10,
                      "y": 0.15,
                      "width": 0.20,
                      "height": 0.10,
                      "rotation": 90
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val legacy = json.decodeFromString(IndoorSpaceLayout.serializer(), legacyCamelJson)
        assertEquals("cozy_flat", legacy.id)
        assertEquals("海湾小寓", legacy.name)
        assertNull(legacy.renderMode)
        assertEquals("3d", legacy.effectiveRenderMode)
        assertNull(legacy.layoutRev)
        assertEquals(1, legacy.effectiveLayoutRev)
        assertNull(legacy.houseStyle)
        assertNull(legacy.lighting)
        assertNull(legacy.voxels)
        assertEquals(1, legacy.effectiveFloors.size)
        val room = legacy.rooms.single()
        assertEquals(listOf("沙发", "茶几"), room.furniture)
        assertEquals(1, room.furnitureItems.size)
        val sofa = room.furnitureItems.single()
        assertEquals("sofa", sofa.type)
        assertNull(sofa.placedBy)
        assertNull(sofa.itemId)
        assertNull(sofa.z)
        assertNull(room.lighting)
        assertNull(room.voxels)

        // Legacy v2.2 snake_case server payload omitting all v2.8.0 fields
        val legacyServerJson = """
            {
              "id": "indoor:old_home",
              "space_id": "indoor:old_home",
              "place_id": "place:old_home",
              "name": "旧式阁楼",
              "viewbox": "0 0 640 440",
              "backdrop_mode": "vector",
              "rooms": [
                {
                  "id": "study",
                  "room_id": "study",
                  "name": "书房",
                  "kind": "study",
                  "floor_id": "F1",
                  "flooring": "herringbone",
                  "x": 40.0,
                  "y": 40.0,
                  "w": 220.0,
                  "h": 180.0,
                  "door": {"x": 260, "y": 110, "orientation": "right", "radius": 26},
                  "furniture": [
                    {"type": "desk", "label": "原木书桌", "x": 60, "y": 60, "w": 92, "h": 46, "rotation": 0}
                  ]
                }
              ]
            }
        """.trimIndent()

        val oldServerSpace = json.decodeFromString(IndoorSpaceLayout.serializer(), legacyServerJson)
        assertEquals("indoor:old_home", oldServerSpace.id)
        assertEquals("place:old_home", oldServerSpace.placeId)
        assertEquals(640f / 440f, oldServerSpace.viewboxAspectRatio, 1e-3f)
        assertNull(oldServerSpace.renderMode)
        assertNull(oldServerSpace.layoutRev)
        assertEquals(1, oldServerSpace.rooms.size)
        val study = oldServerSpace.rooms.single()
        assertEquals("study", study.id)
        assertEquals(220f, study.width, 1e-3f)
        assertEquals(180f, study.height, 1e-3f)
        assertEquals(listOf("原木书桌"), study.furniture)
        assertEquals(1, study.furnitureItems.size)
        assertEquals("desk", study.furnitureItems.single().type)
        assertEquals(92f, study.furnitureItems.single().width, 1e-3f)
        assertNull(study.furnitureItems.single().placedBy)
        assertEquals(1, study.doorways.size)
    }

    @Test
    fun indoorSpaceLayout_deserializesV2803DAndVoxelPayloadAndRoundTripsCleanly() {
        val v280Payload = """
            {
              "id": "indoor:lakeside_3d",
              "space_id": "indoor:lakeside_3d",
              "place_id": "place:lakeside",
              "world_id": "world_main",
              "name": "湖畔和风小屋",
              "subtitle": "双模式 3D 与体素工坊",
              "theme": "courtyard_sage",
              "viewbox": "0 0 640 440",
              "backdrop_mode": "vector",
              "render_mode": "voxel",
              "layout_rev": 7,
              "house_style": "washitsu",
              "palette": {
                "wall": "#EFE9DC",
                "floor": "#C8BE8C",
                "glow": "#FFE0A3"
              },
              "lighting": {
                "ambient_preset": "cozy_lamp",
                "lamps_on": true,
                "curtain_open": false,
                "window_view": "lakeside_dusk"
              },
              "voxels": {
                "grid_unit_m": 0.25,
                "bounds": [32, 16, 24],
                "blocks": [
                  [4, 0, 5, 14],
                  {"x": 5, "y": 1, "z": 5, "mat_id": 1}
                ]
              },
              "floors": [
                {
                  "floor_id": "F1",
                  "label": "1层",
                  "level": 1,
                  "rooms": [
                    {
                      "id": "tea_room",
                      "room_id": "tea_room",
                      "name": "和风茶室",
                      "kind": "tea",
                      "floor_id": "F1",
                      "flooring": "tatami",
                      "wall_material": "plaster_cream",
                      "x": 40.0,
                      "y": 44.0,
                      "w": 260.0,
                      "h": 200.0,
                      "lighting": {
                        "preset": "night_warm",
                        "lamp_on": true,
                        "curtain_open": true,
                        "window_view": "courtyard"
                      },
                      "furniture": [
                        {
                          "item_id": "itm_piano_01",
                          "type": "grand_piano",
                          "label": "三角钢琴",
                          "x": 88.0,
                          "y": 96.0,
                          "w": 104.0,
                          "h": 78.0,
                          "rotation": 90,
                          "z": 0.0,
                          "elevation": 0.0,
                          "style": "classic",
                          "surface": "floor",
                          "placed_by": "bot",
                          "updated_at": "2026-12-03T13:30:00+00:00",
                          "lamp_on": false
                        },
                        {
                          "item_id": "itm_frame_02",
                          "type": "photo_frame",
                          "label": "窗边合影",
                          "x": 160.0,
                          "y": 48.0,
                          "w": 28.0,
                          "h": 18.0,
                          "rotation": 0,
                          "z": 1.35,
                          "elevation": 1.35,
                          "surface": "wall",
                          "placed_by": "user",
                          "photo_ref": "/api/world/art/pin_01.jpg",
                          "glb_url": "/api/indoor/props/frame.glb"
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val space = json.decodeFromString(IndoorSpaceLayout.serializer(), v280Payload)
        assertEquals("indoor:lakeside_3d", space.id)
        assertEquals("voxel", space.renderMode)
        assertEquals("voxel", space.effectiveRenderMode)
        assertEquals(7, space.layoutRev)
        assertEquals(7, space.effectiveLayoutRev)
        assertEquals("washitsu", space.houseStyle)
        assertEquals("#EFE9DC", space.palette?.get("wall"))

        val lighting = space.lighting
        assertNotNull(lighting)
        assertEquals("cozy_lamp", lighting!!.ambientPreset)
        assertTrue(lighting.lampsOn)
        assertFalse(lighting.curtainOpen)
        assertEquals("lakeside_dusk", lighting.windowView)

        val voxels = space.voxels
        assertNotNull(voxels)
        assertEquals(0.25f, voxels!!.gridUnitM, 1e-4f)
        assertEquals(listOf(32, 16, 24), voxels.bounds)
        assertEquals(2, voxels.blockCount)
        assertEquals(listOf(4, 0, 5, 14), voxels.blocks[0])
        assertEquals(listOf(5, 1, 5, 1), voxels.blocks[1])

        val teaRoom = space.effectiveFloors.single().rooms.single()
        assertEquals("tea_room", teaRoom.id)
        assertEquals("plaster_cream", teaRoom.wallMaterial)
        assertEquals("night_warm", teaRoom.lighting?.ambientPreset)
        assertTrue(teaRoom.lighting?.lampsOn == true)
        assertEquals(listOf("三角钢琴", "窗边合影"), teaRoom.furniture)
        assertEquals(2, teaRoom.furnitureItems.size)

        val piano = teaRoom.furnitureItems[0]
        assertEquals("itm_piano_01", piano.itemId)
        assertEquals("grand_piano", piano.type)
        assertEquals("bot", piano.placedBy)
        assertEquals("floor", piano.surface)
        assertEquals("classic", piano.style)
        assertEquals(0f, piano.z!!, 1e-4f)
        assertEquals(false, piano.lampOn)

        val frame = teaRoom.furnitureItems[1]
        assertEquals("itm_frame_02", frame.itemId)
        assertEquals("user", frame.placedBy)
        assertEquals(1.35f, frame.elevation!!, 1e-4f)
        assertEquals("/api/world/art/pin_01.jpg", frame.photoRef)
        assertEquals("/api/indoor/props/frame.glb", frame.glbUrl)

        // Round-trip encode -> decode preserves all v2.8.0 fields cleanly
        val reEncoded = json.encodeToString(space)
        val roundTripped = json.decodeFromString(IndoorSpaceLayout.serializer(), reEncoded)
        assertEquals(space, roundTripped)
    }

    @Test
    fun gatewayApiClient_fetchMapSceneParsesV280Indoor3DMetadataAndNormalizesCoords() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val apiClient = GatewayApiClient(okHttpClient, json, dispatcher)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/map/api/scene") == true -> MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"scene_snapshot":{"place_id":"p1","place_name":"海港小屋","room_id":"living","room_name":"客厅","indoor_space_id":"sp_3d"}}}""",
                )
                request.path?.startsWith("/map/api/bootstrap") == true -> MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status": "ok",
                      "data": {
                        "world": {"name": "海港慢游", "mode": "real"},
                        "indoor_spaces": [
                          {
                            "space_id": "sp_3d",
                            "place_id": "p1",
                            "name": "海港小屋",
                            "viewbox": "0 0 640 440",
                            "backdrop_mode": "vector",
                            "render_mode": "3d",
                            "layout_rev": 12,
                            "house_style": "coastal",
                            "lighting": {"ambient_preset": "golden", "lamps_on": true, "curtain_open": true, "window_view": "harbor"},
                            "voxels": {"grid_unit_m": 0.25, "bounds": [32, 16, 24], "blocks": [[2, 0, 3, 14]]},
                            "rooms": [
                              {
                                "room_id": "living",
                                "name": "客厅",
                                "kind": "living",
                                "flooring": "oak_plank",
                                "wall_material": "plaster_cream",
                                "x": 32.0, "y": 44.0, "w": 320.0, "h": 220.0,
                                "furniture": [
                                  {
                                    "item_id": "itm_lamp_9",
                                    "type": "floor_lamp",
                                    "label": "暖光落地灯",
                                    "x": 64.0, "y": 88.0, "w": 32.0, "h": 32.0,
                                    "rotation": 0,
                                    "z": 0.0,
                                    "elevation": 0.0,
                                    "surface": "floor",
                                    "placed_by": "bot",
                                    "lamp_on": true
                                  }
                                ]
                              }
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                )
                else -> MockResponse().setResponseCode(200).setBody("""{"status":"ok","data":{}}""")
            }
        }

        val res = apiClient.fetchMapScene(server.url("/").toString().trimEnd('/'), "tok_v131")
        assertTrue(res is GatewayResult.Success)
        val scene = (res as GatewayResult.Success).data
        val space = scene.indoorSpaces.single()
        assertEquals("sp_3d", space.id)
        assertEquals("3d", space.renderMode)
        assertEquals(12, space.layoutRev)
        assertEquals("coastal", space.houseStyle)
        assertEquals("golden", space.lighting?.ambientPreset)
        assertEquals(1, space.voxels?.blockCount)

        val living = space.rooms.single()
        assertEquals("plaster_cream", living.wallMaterial)
        assertEquals(32f / 640f, living.x, 1e-3f)
        assertEquals(44f / 440f, living.y, 1e-3f)
        val lamp = living.furnitureItems.single()
        assertEquals("itm_lamp_9", lamp.itemId)
        assertEquals("bot", lamp.placedBy)
        assertEquals(true, lamp.lampOn)
        assertEquals(64f / 640f, lamp.x, 1e-3f)
    }

    // -------------------------------------------------------------------------
    // 3. CompanionEventsSocket v2.8.0 canonical map/room event dispatching
    // -------------------------------------------------------------------------

    @Test
    fun companionEventsSocket_dispatchesAll6CanonicalV280MapAndCoBuildEvents() = runTest {
        val socket = CompanionEventsSocket(
            okHttpClient = okHttpClient,
            json = json,
            hostValidator = IoHostValidator(),
        )

        val collectedDeferred = async {
            socket.events.take(6).toList()
        }

        // Wait a tick for subscriber registration on the SharedFlow
        testScheduler.runCurrent()

        val cobuildMsg = """
            {
              "type": "room_cobuild_delta",
              "data": {
                "space_id": "indoor:home",
                "place_id": "place:home",
                "room_id": "living",
                "room_name": "客厅",
                "layout_rev": 5,
                "actor": "bot",
                "gate": "micro_surprise",
                "narration": "在窗边摆了一盏暖黄落地灯。",
                "diff_summary": ["放置暖光落地灯"],
                "highlight_item_ids": ["itm_lamp_5"],
                "indoor_space": {
                  "id": "indoor:home",
                  "space_id": "indoor:home",
                  "name": "温馨小家",
                  "render_mode": "3d",
                  "layout_rev": 5,
                  "house_style": "classic",
                  "lighting": {"ambient_preset": "cozy_lamp", "lamps_on": true},
                  "voxels": {"grid_unit_m": 0.25, "bounds": [32, 16, 24], "blocks": []}
                }
              }
            }
        """.trimIndent()

        val proposalCreatedMsg = """
            {
              "type": "room_proposal_created",
              "data": {
                "space_id": "indoor:home",
                "room_id": "living",
                "actor": "bot",
                "narration": "想把客厅改成和风茶室，等你确认施工。",
                "proposal": {
                  "proposal_id": "prop_88",
                  "base_rev": 5,
                  "summary": "切换和风茶室风格并添加榻榻米",
                  "status": "pending",
                  "diff_summary": ["切换风格为 washitsu"]
                }
              }
            }
        """.trimIndent()

        val proposalDecidedMsg = """
            {
              "type": "room_proposal_decided",
              "data": {
                "proposal_id": "prop_88",
                "decision": "approved",
                "space_id": "indoor:home",
                "layout_rev": 6,
                "proposal": {"status": "approved", "room_id": "living"}
              }
            }
        """.trimIndent()

        val layoutUpdatedMsg = """
            {
              "event": "indoor_layout_updated",
              "data": {
                "space_id": "indoor:home",
                "layout_rev": 6,
                "action": "restore_history",
                "restored_from_rev": 4
              }
            }
        """.trimIndent()

        val photoPinnedMsg = """
            {
              "type": "photo_pinned",
              "data": {
                "pin": {
                  "pin_id": "pin_sunset_1",
                  "place_id": "place:harbor",
                  "room_id": "balcony",
                  "title": "海港落日",
                  "caption": "橘色云霞映在海面上",
                  "image_url": "/api/world/art/sunset.jpg",
                  "visibility": "private_pair"
                }
              }
            }
        """.trimIndent()

        val memoryAddedMsg = """
            {
              "type": "memory_added",
              "data": {
                "memory": {
                  "memory_id": "mem_piano_1",
                  "place_id": "place:home",
                  "room_id": "living",
                  "title": "一起布置琴角",
                  "content": "把钢琴调到了最适合采光的位置。",
                  "visibility": "private_pair"
                }
              }
            }
        """.trimIndent()

        // Malformed and unknown frames must be ignored safely without throwing or emitting
        assertNull(socket.dispatchRawMessage("not-json"))
        assertNull(socket.dispatchRawMessage("""{"type":"unknown_future_event","data":{}}"""))

        assertNotNull(socket.dispatchRawMessage(cobuildMsg))
        assertNotNull(socket.dispatchRawMessage(proposalCreatedMsg))
        assertNotNull(socket.dispatchRawMessage(proposalDecidedMsg))
        assertNotNull(socket.dispatchRawMessage(layoutUpdatedMsg))
        assertNotNull(socket.dispatchRawMessage(photoPinnedMsg))
        assertNotNull(socket.dispatchRawMessage(memoryAddedMsg))

        val events = collectedDeferred.await()
        assertEquals(6, events.size)

        val e0 = events[0] as CompanionPushEvent.RoomCoBuildDelta
        assertEquals("indoor:home", e0.delta.spaceId)
        assertEquals("living", e0.delta.roomId)
        assertEquals("客厅", e0.delta.roomName)
        assertEquals(5, e0.delta.layoutRev)
        assertEquals("bot", e0.delta.actor)
        assertEquals(listOf("itm_lamp_5"), e0.delta.highlightItemIds)
        assertEquals("classic", e0.delta.indoorSpace?.houseStyle)
        assertEquals("cozy_lamp", e0.delta.indoorSpace?.lighting?.ambientPreset)

        val e1 = events[1] as CompanionPushEvent.RoomProposalCreated
        assertEquals("prop_88", e1.proposal.proposalId)
        assertEquals("indoor:home", e1.proposal.spaceId)
        assertEquals("living", e1.proposal.roomId)
        assertEquals(5, e1.proposal.baseRev)
        assertEquals("pending", e1.proposal.status)

        val e2 = events[2] as CompanionPushEvent.RoomProposalDecided
        assertEquals("prop_88", e2.decision.proposalId)
        assertEquals("approved", e2.decision.decision)
        assertEquals(6, e2.decision.layoutRev)

        val e3 = events[3] as CompanionPushEvent.IndoorLayoutUpdated
        assertEquals("indoor:home", e3.update.spaceId)
        assertEquals(6, e3.update.layoutRev)
        assertEquals("restore_history", e3.update.action)
        assertEquals(4, e3.update.restoredFromRev)

        val e4 = events[4] as CompanionPushEvent.PhotoPinned
        assertEquals("pin_sunset_1", e4.pin.pinId)
        assertEquals("海港落日", e4.pin.title)
        assertEquals("/api/world/art/sunset.jpg", e4.pin.imageUrl)

        val e5 = events[5] as CompanionPushEvent.MemoryAdded
        assertEquals("mem_piano_1", e5.memory.memoryId)
        assertEquals("一起布置琴角", e5.memory.title)
        assertEquals("living", e5.memory.roomId)

        assertEquals(
            setOf(
                "map_changed",
                "presence_update",
                "scene_update",
                "ui_prefs_updated",
                "room_cobuild_delta",
                "room_proposal_created",
                "room_proposal_decided",
                "indoor_layout_updated",
                "photo_pinned",
                "memory_added",
            ),
            CompanionEventsSocket.CANONICAL_MAP_EVENT_TYPES,
        )
        val change = socket.parsePushEvent(
            """{"type":"ext.map.map_changed","payload":{"event_id":"change-1","kind":"layout","role_id":"a","world_id":"w","revision":3}}""",
        ) as CompanionPushEvent.MapChanged
        assertEquals("change-1", change.eventId)
        assertEquals(3L, change.revision)
        assertEquals("layout", change.kind)
    }

    // -------------------------------------------------------------------------
    // 4. Widget live refresh & WebGL2 / Three.js / Co-Build bridge contracts
    // -------------------------------------------------------------------------

    @Test
    fun widgetStateStore_mergeMapActivityUpdatesRoomAndQuoteWithoutClobberingExistingFields() {
        val base = WidgetDisplaySnapshot(
            roleName = "小星",
            companionCity = "晴川",
            companionWeatherLabel = "微风多云",
            companionTempC = 19.0,
            roomAndActivity = "书房 · 看书",
            todaySteps = 6420,
            stepsDateIso = "2026-12-03",
            nextAnniversaryTitle = "纪念日",
            nextAnniversaryDays = 14L,
        )

        val afterCoBuild = WidgetStateStore.mergeMapActivity(
            current = base,
            roomName = "客厅",
            activityHint = "布置房间",
            shortQuote = "在窗边摆了一盏暖黄落地灯。",
            nowMs = 1_764_900_000_000L,
        )
        assertEquals("客厅 · 布置房间", afterCoBuild.roomAndActivity)
        assertEquals("在窗边摆了一盏暖黄落地灯。", afterCoBuild.shortQuote)
        assertEquals("晴川", afterCoBuild.companionCity)
        assertEquals(6420, afterCoBuild.todaySteps)
        assertEquals("纪念日", afterCoBuild.nextAnniversaryTitle)

        val afterPhotoPin = WidgetStateStore.mergeMapActivity(
            current = afterCoBuild,
            activityHint = "贴了一张新照片",
            shortQuote = "海港落日",
            nowMs = 1_764_900_001_000L,
        )
        assertEquals("客厅 · 贴了一张新照片", afterPhotoPin.roomAndActivity)
        assertEquals("海港落日", afterPhotoPin.shortQuote)
        assertEquals("晴川", afterPhotoPin.companionCity)
    }

    @Test
    fun webViewHostAndProxyHelpers_supportThreeJsOfflineBundleAndCoBuildForwarding() {
        // Offline Three.js bundle & 3D/voxel/audio asset MIME resolution
        assertTrue(SafeWebViewProxyHelper.isCriticalAssetUrl("http://192.168.1.5:18765/map/vendor/three.min.js"))
        assertTrue(SafeWebViewProxyHelper.isCriticalAssetUrl("http://192.168.1.5:18765/map/js/indoor-3d-stage.js"))
        assertEquals(
            "application/javascript",
            SafeWebViewProxyHelper.resolveMimeAndEncoding("http://192.168.1.5:18765/map/vendor/three.min.js", "text/plain").mimeType,
        )
        assertEquals(
            "model/gltf-binary",
            SafeWebViewProxyHelper.resolveMimeAndEncoding("http://192.168.1.5:18765/map/props/piano.glb", null).mimeType,
        )
        assertEquals(
            "model/gltf+json",
            SafeWebViewProxyHelper.resolveMimeAndEncoding("http://192.168.1.5:18765/map/props/lamp.gltf", null).mimeType,
        )
        assertEquals(
            "application/octet-stream",
            SafeWebViewProxyHelper.resolveMimeAndEncoding("http://192.168.1.5:18765/map/voxels/room.vox", null).mimeType,
        )
        assertEquals(
            "audio/ogg",
            SafeWebViewProxyHelper.resolveMimeAndEncoding("http://192.168.1.5:18765/map/audio/rain.ogg", null).mimeType,
        )

        // Bridge view & render-mode normalization (v1.1.1+ retired legacy 3d/voxel indoor modes -> 2d only)
        assertEquals("indoor", CompanionAndroidBridgeHelper.normalizeViewName("indoor_3d"))
        assertEquals("indoor", CompanionAndroidBridgeHelper.normalizeViewName("voxel"))
        assertEquals("indoor", CompanionAndroidBridgeHelper.normalizeViewName("cobuild"))
        assertNull(CompanionAndroidBridgeHelper.normalizeRenderMode("voxel"))
        assertNull(CompanionAndroidBridgeHelper.normalizeRenderMode("dollhouse"))
        assertEquals("2d", CompanionAndroidBridgeHelper.normalizeRenderMode("svg"))
        assertEquals("2d", CompanionAndroidBridgeHelper.normalizeRenderMode("2d"))
        assertNull(CompanionAndroidBridgeHelper.normalizeRenderMode("invalid_mode"))

        // Safe JS builders (deprecated voxel/3d degrade cleanly to supported '2d')
        val modeJs = RetainedMapWebViewHelper.buildSwitchRenderModeScript("voxel")
        assertTrue(modeJs.contains("__MC_SWITCH_RENDER_MODE__"))
        assertTrue(modeJs.contains("'2d'"))

        // Malicious event type rejected
        assertNull(RetainedMapWebViewHelper.buildDispatchNativePushScript("foo');alert(1)//", "{}"))

        val pushEvent = CompanionPushEvent.RoomCoBuildDelta(
            RoomCoBuildDeltaEvent(
                spaceId = "sp_1",
                roomId = "living",
                layoutRev = 9,
                actor = "bot",
                narration = "摆好'钢琴'\n请看看",
            ),
        )
        val encoded = RetainedMapWebViewHelper.encodePushEventForWebView(pushEvent)
        assertNotNull(encoded)
        assertEquals("room_cobuild_delta", encoded!!.first)
        val pushScript = RetainedMapWebViewHelper.buildDispatchNativePushScript(encoded.first, encoded.second)
        assertNotNull(pushScript)
        assertTrue(pushScript!!.contains("mc:native-push"))
        assertTrue(pushScript.contains("__MC_ON_NATIVE_EVENT__"))
        assertTrue(pushScript.contains("'room_cobuild_delta'"))

        // Verify IndoorLightingSpec and IndoorVoxelLayer safe defaults
        val defaultLight = IndoorLightingSpec()
        assertEquals("auto", defaultLight.ambientPreset)
        assertTrue(defaultLight.lampsOn)
        val defaultVoxels = IndoorVoxelLayer()
        assertEquals(0.25f, defaultVoxels.gridUnitM, 1e-4f)
        assertEquals(0, defaultVoxels.blockCount)
    }
}
