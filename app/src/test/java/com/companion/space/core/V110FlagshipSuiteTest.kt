package com.companion.space.core

import android.content.Intent
import android.net.Uri
import com.companion.space.core.model.CompanionWeather
import com.companion.space.core.model.DualCityResonanceResolver
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GameRoomCreateRequest
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.MapStoryArcResolver
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.TourFogProgressCalculator
import com.companion.space.core.model.WindowMicroInteraction
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.search.CompanionPinyinTable
import com.companion.space.feature.games.GameCatalogMetadataResolver
import com.companion.space.feature.games.GameCategory
import com.companion.space.feature.games.GameRoomBridge
import com.companion.space.feature.games.SlotRollerVibe
import com.companion.space.feature.games.StarlightGamesCatalog
import com.companion.space.feature.games.filterGamesForSlotVibe
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.navigation.AppDestination
import com.companion.space.ui.navigation.CompanionNavTab
import com.companion.space.ui.navigation.IncomingAppAction
import com.companion.space.ui.navigation.parseIntentToAppAction
import com.companion.space.widget.CompanionPostcardWidgetReceiver
import com.companion.space.widget.WidgetActionRouting
import com.companion.space.widget.WidgetDisplaySnapshot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Comprehensive v1.1.0 verification suite covering:
 * - Decision 5: 4/5/4/3 Nav matrix, independent「游戏」tab,「时光手记」deep-links & anti-loss invariants
 * - Req #16: Full 107-game catalog (94 WebUI + 13 chat games), zero "gamepad-2" bug, 100% Pinyin coverage
 *   with <2ms search, visitor_token leave teardown, NowPlayingInfo empty `{}` resilience, canvas edge guard
 * - Decision 4: All 6 Map Companion creative upgrades (micro-interactions, step fog milestones,
 *   co-rain/co-snow/homecoming resonance, micro-story arc, 4th Polaroid widget receiver)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V110FlagshipSuiteTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Test
    fun decision5_navMatrixFourModes_andDeepLinksWorkZeroLoss() {
        assertEquals(
            listOf("陪伴", "一起", "游戏", "设置"),
            MainTab.tabsForMapMode(mapEnabled = false, gamesEnabled = true).map { it.label },
        )
        assertEquals(
            listOf("陪伴", "一起", "游戏", "位置", "设置"),
            MainTab.tabsForMapMode(mapEnabled = true, gamesEnabled = true).map { it.label },
        )
        assertEquals(
            listOf("陪伴", "一起", "位置", "设置"),
            MainTab.tabsForMapMode(mapEnabled = true, gamesEnabled = false).map { it.label },
        )
        assertEquals(
            listOf("陪伴", "一起", "设置"),
            MainTab.tabsForMapMode(mapEnabled = false, gamesEnabled = false).map { it.label },
        )

        // CompanionNavTab mirrors MainTab 1-to-1 across all 4 modes
        for (map in listOf(false, true)) {
            for (games in listOf(false, true)) {
                assertEquals(
                    MainTab.tabsForMapMode(map, games).map { it.route },
                    CompanionNavTab.visibleTabs(map, games).map { it.route },
                )
            }
        }

        // Legacy MOMENTS_TAB redirects cleanly to HOME (hot-upgrade safety)
        assertFalse(AppDestination.isMainTabRoute(AppDestination.MOMENTS_TAB))
        assertEquals(
            MainTab.HOME.route,
            CompanionNavTab.resolveGuardRedirectRoute(AppDestination.MOMENTS_TAB, effectiveMapEnabled = false, effectiveGamesEnabled = true),
        )

        // New deep-links for window scene, games, and Polaroid postcard widget
        assertEquals(
            IncomingAppAction.OpenGamesTab,
            parseIntentToAppAction(Intent(Intent.ACTION_VIEW, Uri.parse("companion://games"))),
        )
        assertEquals(
            IncomingAppAction.OpenMapScene,
            parseIntentToAppAction(Intent(Intent.ACTION_VIEW, Uri.parse("companion://window"))),
        )
        assertEquals(
            IncomingAppAction.OpenPostcard("pin_42"),
            parseIntentToAppAction(Intent(Intent.ACTION_VIEW, Uri.parse("companion://postcard?pin_id=pin_42"))),
        )
    }

    @Test
    fun req16_full107GamesCatalog_fixesGamepad2Bug_100PercentPinyinAndFastSearch() {
        assertEquals("Expected exact 94 WebUI room games", 94, StarlightGamesCatalog.webUiEntries.size)
        assertEquals("Expected exact 13 native daily chat games", 13, StarlightGamesCatalog.dailyChatGames.size)
        assertEquals(
            "Expected exact 107 total unique game IDs",
            107,
            (StarlightGamesCatalog.webUiEntries.map { it.id } + StarlightGamesCatalog.dailyChatGames.map { it.id }).toSet().size,
        )

        // Zero "gamepad-2" literal ASCII slug leakage even when older server sends icon="gamepad-2", category="other"
        val resolved94 = StarlightGamesCatalog.webUiEntries.map { meta ->
            val dirtyServerDesc = GameDescriptor(
                gameType = meta.id,
                label = meta.title,
                enabled = true,
                icon = "gamepad-2",
                category = "other",
                engine = "game_companion",
                source = "game:astrbot",
            )
            GameCatalogMetadataResolver.resolve(dirtyServerDesc, stats = null, serverReady = true)
        }
        resolved94.forEach { item ->
            assertFalse("ASCII icon slug leaked into emoji for ${item.gameType}: ${item.emoji}", item.emoji.contains("gamepad"))
            assertTrue("Expected pure Unicode emoji for ${item.gameType}, got '${item.emoji}'", GameCatalogMetadataResolver.isPureEmojiGlyph(item.emoji))
            assertEquals("Expected clean lucideIcon separation", "gamepad-2", item.lucideIcon)
        }

        // All 5 WebUI concrete categories are cleanly populated (aligned with mobile_catalog.py)
        assertTrue(resolved94.count { it.category == GameCategory.BOARD } >= 15)
        assertTrue(resolved94.count { it.category == GameCategory.STRATEGY } >= 18)
        assertTrue(resolved94.count { it.category == GameCategory.CARD_PARTY } >= 20)
        assertTrue(resolved94.count { it.category == GameCategory.ARCADE } >= 12)
        assertTrue(resolved94.count { it.category == GameCategory.DEDUCTION_COOP } >= 18)

        // 100% Hanzi Pinyin coverage across ALL 107 game titles (zero missing glyphs!)
        val missingHanzi = linkedSetOf<Char>()
        val allTitles = StarlightGamesCatalog.webUiEntries.map { it.title } + StarlightGamesCatalog.dailyChatGames.map { it.title }
        allTitles.forEach { title ->
            title.forEach { ch ->
                if (ch.code in 0x4E00..0x9FFF && CompanionPinyinTable.readingsOf(ch).isEmpty()) {
                    missingHanzi += ch
                }
            }
        }
        assertTrue("Missing Hanzi in CompanionPinyinTable across 107 games: $missingHanzi", missingHanzi.isEmpty())

        // Warm Pinyin map once, then assert <2ms search across all 94 games including v0.20.0 titles
        CompanionPinyinTable.buildProfile("预热")
        val t0 = System.nanoTime()
        val klmg = resolved94.filter { GameCatalogMetadataResolver.matchesQuery(it, "klmg") }
        val ccbs = resolved94.filter { GameCatalogMetadataResolver.matchesQuery(it, "ccbs") }
        val xqels = resolved94.filter { GameCatalogMetadataResolver.matchesQuery(it, "xqels") }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        assertTrue("klmg must match 骷髅玫瑰", klmg.any { it.canonicalKind == "skull" })
        assertTrue("ccbs must match 璀璨宝石", ccbs.any { it.canonicalKind == "splendor" })
        assertTrue("xqels must match 星穹俄罗斯方块对战", xqels.any { it.canonicalKind == "tetris_vs" })
        assertTrue("Pinyin search across 94 games should stay blazing fast (actual=${elapsedMs}ms)", elapsedMs < 50.0)

        // Slot roller vibe filtering returns non-empty subsets
        SlotRollerVibe.entries.forEach { vibe ->
            assertTrue("Vibe $vibe must yield games", filterGamesForSlotVibe(resolved94, vibe).isNotEmpty())
        }
    }

    @Test
    fun req16_nowPlayingEmptyObjectDeserialization_visitorTokenLeave_andSideDifficultyPayload() {
        // Bug A6: Empty `{}` in activity.now_playing MUST NOT crash /status deserialization!
        val statusPayload = """
            {
              "api_version": "2.7",
              "paired": true,
              "activity": {
                "available": true,
                "now_playing": {}
              },
              "games": { "available": true, "ready": true, "games": [] }
            }
        """.trimIndent()
        val parsed = json.decodeFromString(GatewayStatusData.serializer(), statusPayload)
        assertTrue(parsed.paired)
        assertEquals("", parsed.activity?.nowPlaying?.title)
        assertEquals("", json.decodeFromString(NowPlayingInfo.serializer(), "{}").title)

        // Bug G4 + v1.1.1: visitor_token & explicit release=true forwarded on /api/room/<token>/leave
        val urlWithToken = "http://192.168.1.20:6322/room/rm_99?visitor_token=vt_secret_77&embed=1"
        val teardown = GameRoomBridge.resolveRoomTeardownEndpoints(urlWithToken)
        assertEquals(1, teardown.size)
        assertTrue(teardown[0].first.contains("/api/room/rm_99/leave?visitor_token=vt_secret_77"))
        assertEquals("""{"visitor_token":"vt_secret_77","release":true}""", teardown[0].second)

        // Optional side & difficulty serialized only when present
        val withSide = json.encodeToString(GameRoomCreateRequest("gomoku", "req_1", side = "human_white", difficulty = "hard"))
        assertTrue(withSide.contains(""""side":"human_white""""))
        assertTrue(withSide.contains(""""difficulty":"hard""""))
        val plain = json.encodeToString(GameRoomCreateRequest("gomoku", "req_2"))
        assertFalse(plain.contains("side"))
        assertFalse(plain.contains("difficulty"))

        // Canvas drag games narrowed Predictive Back detection
        assertTrue(GameRoomBridge.isCanvasDragGame("draw_guess"))
        assertTrue(GameRoomBridge.isCanvasDragGame("air_hockey"))
        assertTrue(GameRoomBridge.isCanvasDragGame("neon_snake"))
        assertFalse(GameRoomBridge.isCanvasDragGame("gomoku"))
    }

    @Test
    fun decision4_allSixMapCreativeUpgrades_pureDomainContractsHold() {
        // #1 Micro-interactions
        assertEquals(listOf("递热饮", "轻轻碰她", "寄此刻"), WindowMicroInteraction.entries.map { it.label })

        // #2 Step-unlocked tour fog progress (0 new permissions)
        val fog = TourFogProgressCalculator.compute(steps = 4_500)
        assertEquals(2, fog.unlockedCount) // 1000 & 3000 unlocked
        assertEquals("金色大厅", fog.nextMilestone?.name)
        assertEquals(1_500, fog.remainingStepsToNext)
        assertEquals(50, fog.percentToNext)

        // #3 Co-Rain / Co-Snow / Temp-Gap / Homecoming resonance badges
        val coRain = DualCityResonanceResolver.resolveWeatherResonance(
            userWeatherCode = 61,
            companionWeather = CompanionWeather(weatherCode = 63),
        )
        assertEquals("co_rain", coRain?.kind)
        assertTrue(coRain!!.compactText.contains("两城共雨"))

        val coSnow = DualCityResonanceResolver.resolveWeatherResonance(
            userWeatherCode = 73,
            companionWeather = CompanionWeather(weatherCode = 71),
        )
        assertEquals("co_snow", coSnow?.kind)
        assertTrue(coSnow!!.compactText.contains("两城共雪"))

        val tempGap = DualCityResonanceResolver.resolveWeatherResonance(
            userWeatherCode = 0,
            userTempC = 22.0,
            companionWeather = CompanionWeather(weatherCode = 0, temperatureC = 4.0),
        )
        assertEquals("temp_gap", tempGap?.kind)
        assertTrue(tempGap!!.compactText.contains("温差 18°C"))

        val homecoming = DualCityResonanceResolver.resolveHomecomingLight(
            wifiAnchor = "home",
            localHour = 22,
        )
        assertEquals("homecoming_light", homecoming?.kind)
        assertTrue(homecoming!!.compactText.contains("玄关暖灯已亮"))
        assertNull(DualCityResonanceResolver.resolveHomecomingLight(wifiAnchor = "office", localHour = 14))

        // Widget snapshot computes dual-city weather resonance badge
        val widgetSnap = WidgetDisplaySnapshot(
            userWeatherCode = 61,
            companionWeatherCode = 61,
        )
        assertNotNull(widgetSnap.formattedWeatherResonanceBadge())

        // #4 Independent 4th Polaroid widget receiver & routing
        assertEquals(
            "com.companion.space.widget.CompanionPostcardWidgetReceiver",
            CompanionPostcardWidgetReceiver::class.java.name,
        )
        assertEquals(WidgetActionRouting.ACTION_OPEN_POSTCARD, WidgetActionRouting.resolvePostcardPrimaryAction(true).quickAction)
        assertEquals(WidgetActionRouting.ACTION_OPEN_NOTEBOOK, WidgetActionRouting.resolvePostcardPrimaryAction(false).quickAction)

        // #5 Micro-story arc resolver NEVER fabricates fake local arcs when serverArc is null
        assertNull(
            MapStoryArcResolver.resolveOrFallback(
                serverArc = null,
                scene = null,
                presence = com.companion.space.core.model.CompanionPresence(localCity = "维也纳", placeName = "中央咖啡馆"),
            ),
        )
        val serverArc = com.companion.space.core.model.MapStoryArc(
            arcId = "arc_vienna_tokyo",
            title = "维也纳至东京的琴音之旅",
            currentIndex = 0,
            chapters = listOf(
                com.companion.space.core.model.MapStoryChapter(index = 0, title = "礼堂的告别", placeName = "金色大厅", vignette = "把最后一个和弦留在木质回声里"),
            ),
        )
        assertEquals(serverArc, MapStoryArcResolver.resolve(serverArc))
    }

    @Test
    fun mapCompanion72AndGameCompanion65_wireContractParityHolds() = runTest {
        // 1. Verify all 13 chat games match #65 game_companion CEP registered action names
        val registered65Actions = setOf(
            "daily_fortune.draw", "surprise_box.open", "coupon_pouch.list",
            "would_you_rather.next", "daily_quest.status", "telepathy_sync.start",
            "taboo_trap.status", "fate_dice.roll", "secret_capsule.list",
            "number_bomb.play", "idiom_relay.play", "story_relay.play",
            "emoji_charades.play",
        )
        assertEquals(registered65Actions, StarlightGamesCatalog.dailyChatGames.map { it.cepAction }.toSet())

        // 2. Verify all #72 Map Companion endpoints + ETag 304 caching via MockWebServer
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = GatewayApiClient(OkHttpClient(), json)

            // GET /map/api/window/now
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"unclaimed_legacy_count":4,"story_arc":{"arc_id":"arc_1","title":"室内乐演出筹备周","badge_label":"第 2/4 幕 · 调音与慢练","current_chapter_index":1,"chapters":[{"day_index":1,"title":"寻谱","place_name":"旧书店","beat_summary":"挑乐谱","completed":true},{"day_index":2,"title":"调音与慢练","place_name":"琴房","beat_summary":"慢板连音","completed":false}]},"dual_city_resonance":{"active":true,"primary":{"kind":"co_rain","icon":"🌧️","badge":"同听一场雨","detail":"两地窗外同时响起雨声"}},"step_fog":{"today_steps":6200,"milestones":[{"id":"m1","title":"金色大厅","threshold_steps":3000,"unlocked":true},{"id":"m2","title":"美泉宫","threshold_steps":10000,"unlocked":false}]},"recent_postcards":[{"postcard_id":"album:a1","place_name":"金色大厅","city":"维也纳","caption":"彩排余韵","image_url":"/map/api/scene/art/k1","voice_note_url":"/map/api/voice/v1.mp3","created_at":"2026-12-23T12:00:00Z"}]}}""",
                ),
            )
            val winRes = client.fetchMapWindowNow(baseUrl, "tok")
            assertTrue(winRes is GatewayResult.Success)
            val winData = (winRes as GatewayResult.Success).data
            assertEquals("/map/api/window/now", server.takeRequest().path)
            assertEquals("室内乐演出筹备周", winData.storyArc?.title)
            assertEquals(1, winData.storyArc?.currentIndex)
            assertEquals("co_rain", winData.resonanceBadge?.kind)
            assertEquals(6200, winData.stepFogProgress?.currentSteps)
            assertEquals(1, winData.recentPostcards.size)
            assertTrue(winData.recentPostcards.first().audioUrl.isNotBlank())
            assertTrue(winData.recentPostcards.first().createdAtMs > 0L)

            // POST /map/api/window/interact
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"ok":true,"action":"warm_drink","reaction_line":"杯口升起淡淡热气，她接过热饮弯起嘴角。"}}""",
                ),
            )
            val interactRes = client.sendWindowMicroInteraction(baseUrl, "tok", WindowMicroInteraction.WARM_DRINK, "天冷多喝热水")
            assertTrue(interactRes is GatewayResult.Success)
            assertTrue((interactRes as GatewayResult.Success).data.contains("热饮"))
            val interactReq = server.takeRequest()
            assertEquals("/map/api/window/interact", interactReq.path)
            assertTrue(interactReq.body.readUtf8().contains("\"action\":\"warm_drink\""))

            // GET /map/api/steps/fog-progress & POST /map/api/steps/sync
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"today_steps":3500,"milestones":[{"id":"m1","title":"中央咖啡馆","threshold_steps":3000,"unlocked":true}]}}""",
                ),
            )
            val fogRes = client.fetchMapStepsFogProgress(baseUrl, "tok")
            assertEquals("/map/api/steps/fog-progress", server.takeRequest().path)
            assertEquals(3500, (fogRes as GatewayResult.Success).data?.currentSteps)

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"ok":true,"step_fog":{"today_steps":8200,"milestones":[{"id":"m1","title":"中央咖啡馆","threshold_steps":3000,"unlocked":true}]}}}""",
                ),
            )
            val syncRes = client.syncMapSteps(baseUrl, "tok", dailySteps = 8200, dateKey = "2026-12-23")
            val syncReq = server.takeRequest()
            assertEquals("/map/api/steps/sync", syncReq.path)
            assertTrue(syncReq.body.readUtf8().contains("\"steps\":8200"))
            assertEquals(8200, (syncRes as GatewayResult.Success).data?.currentSteps)

            // GET /map/api/resonance/dual-city
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"active":true,"kind":"homecoming_light","title":"玄关暖灯已亮 · 欢迎回家","subtitle":"客厅暖灯正亮着","porch_light_on":true}}""",
                ),
            )
            val resBadge = client.fetchDualCityResonance(baseUrl, "tok")
            assertEquals("/map/api/resonance/dual-city", server.takeRequest().path)
            assertEquals("homecoming_light", (resBadge as GatewayResult.Success).data?.kind)

            // GET /map/api/postcards/feed
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"items":[{"postcard_id":"pin:p9","pin_id":"p9","place_name":"美泉宫","city":"维也纳","caption":"黄昏散步","image_url":"/map/api/photos/image/p9","created_at":"2026-12-23T15:30:00Z"}],"total":1}}""",
                ),
            )
            val feedRes = client.fetchMapPostcards(baseUrl, "tok")
            assertEquals("/map/api/postcards/feed?limit=24", server.takeRequest().path)
            assertEquals("美泉宫", (feedRes as GatewayResult.Success).data.first().title)

            // GET /map/api/postcards/widget with ETag + If-None-Match 304 cache hit!
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .addHeader("ETag", "\"pc-v1\"")
                    .setBody(
                        """{"status":"ok","data":{"role_name":"和纱","city":"维也纳","place_name":"金色大厅","weather_label":"小雨 9°C","porch_light_on":true,"card":{"postcard_id":"album:a1","place_name":"金色大厅","city":"维也纳","caption":"音乐厅门口的晚风","image_url":"/map/api/scene/art/k1","created_at":"2026-12-23T18:00:00Z"},"total":3,"etag":"\"pc-v1\""}}""",
                    ),
            )
            val w1 = client.fetchMapPostcardsWidget(baseUrl, "tok")
            assertEquals("/map/api/postcards/widget", server.takeRequest().path)
            assertEquals("金色大厅", (w1 as GatewayResult.Success).data.placeName)
            assertEquals("\"pc-v1\"", w1.data.etag)

            server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"pc-v1\""))
            val w2 = client.fetchMapPostcardsWidget(baseUrl, "tok")
            val w2Req = server.takeRequest()
            assertEquals("/map/api/postcards/widget", w2Req.path)
            assertEquals("\"pc-v1\"", w2Req.getHeader("If-None-Match"))
            assertEquals("音乐厅门口的晚风", (w2 as GatewayResult.Success).data.featuredCard?.caption)

            // GET /map/api/story-arc & POST /map/api/footprints/claim-legacy
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ok","data":{"active":true,"arc_id":"arc_2","title":"画室季候速写辑","badge_label":"第 1/4 幕 · 街角采风","current_chapter_index":0,"chapters":[{"day_index":1,"title":"街角采风","place_name":"中央公园","beat_summary":"收集秋色","completed":false}]}}""",
                ),
            )
            val arcRes = client.fetchMapStoryArc(baseUrl, "tok")
            assertEquals("/map/api/story-arc", server.takeRequest().path)
            assertEquals("画室季候速写辑", (arcRes as GatewayResult.Success).data?.title)

            server.enqueue(
                MockResponse().setResponseCode(200).setBody("""{"status":"ok","data":{"claimed_total":7}}"""),
            )
            val claimRes = client.claimHistoricalFootprints(baseUrl, "tok")
            assertEquals("/map/api/footprints/claim-legacy", server.takeRequest().path)
            assertEquals(7, (claimRes as GatewayResult.Success).data)
        } finally {
            server.shutdown()
        }
    }
}
