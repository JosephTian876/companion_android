package com.companion.space.core

import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.search.CompanionPinyinTable
import com.companion.space.core.search.InlineToggleBinding
import com.companion.space.core.search.InlineToggleTier
import com.companion.space.core.search.MapVisibilityPolicy
import com.companion.space.core.search.SearchDestination
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingSearchRegistry
import com.companion.space.feature.games.BuiltInGamesCatalog
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.navigation.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Six automated SSOT quality & safety guards for [SettingSearchRegistry]:
 * 1. Global ID uniqueness, exact 102 static count, 100% SettingAnchorKey & BuiltInGamesCatalog coverage
 * 2. Zero engineering jargon in user-visible titles and subtitles
 * 3. Non-empty completeness, concise titles (<= 18 chars), >= 2 synonyms, 100% Hanzi pinyin coverage
 * 4. Dual-mode zero dead-link route check + strict pure-mode map isolation (never returns tab_map)
 * 5. Tiered inline toggle safety (10 Tier 1 + 6 Tier 2; zero inline toggles on sensitive/destructive items)
 * 6. 36+ plain-language & pinyin acronym golden queries hitting Top-3 at 100%
 */
class SettingSearchRegistryGuardTest {

    @Test
    fun guard1_uniquenessAndFullCoverageOfAnchorsGamesAndDataStoreKeys() {
        val entries = SettingSearchRegistry.entries

        // Exact 107 static entries (79 settings + 14 cross-page + 14 global quick; 0 hardcoded games!)
        assertEquals("Expected exact 107 SSOT static search entries", 107, entries.size)

        // Global ID uniqueness
        val idSet = entries.map { it.id }.toSet()
        assertEquals("Duplicate entry IDs found in SettingSearchRegistry", entries.size, idSet.size)

        // 100% SettingAnchorKey coverage (adding a new anchor enum without registering fails immediately)
        val registeredAnchors = entries.mapNotNull { it.anchorKey }.toSet()
        val missingAnchors = SettingAnchorKey.entries.filterNot { it in registeredAnchors }
        assertTrue(
            "Unregistered SettingAnchorKey values: $missingAnchors",
            missingAnchors.isEmpty(),
        )

        // Adaptive GameFeatureGate: static registry MUST NOT hardcode 19 dead game entries!
        assertEquals(19, BuiltInGamesCatalog.all.size)
        BuiltInGamesCatalog.all.forEach { game ->
            assertFalse(
                "Static search registry must not hardcode game_${game.type} when games are adaptive",
                "game_${game.type}" in idSet,
            )
        }
        // Dynamic game entry builder covers any server-advertised game catalog cleanly
        val dynamicBuiltIns = SettingSearchRegistry.buildDynamicGameEntries(
            BuiltInGamesCatalog.all.map { GameDescriptor(gameType = "native_v2:${it.type}", label = it.title, enabled = true) },
        )
        assertEquals(19, dynamicBuiltIns.size)

        // DataStore audit map points exclusively to valid SSOT IDs
        SettingSearchRegistry.REGISTRY_COVERED_DATASTORE_KEYS.forEach { (prefKey, entryId) ->
            assertTrue(
                "DataStore audit key '$prefKey' references unknown entry '$entryId'",
                entryId in idSet,
            )
        }
    }

    @Test
    fun guard2_zeroEngineeringJargonInUserVisibleTitlesAndSubtitles() {
        val forbiddenTerms = listOf(
            "DataStore",
            "Room",
            "WebView",
            "GCJ-02",
            "GCJ02",
            "WGS-84",
            "WGS84",
            "OKLCH",
            "RenderEffect",
            "RingBuffer",
            "SemVer",
            "UUID",
            "JSON",
            "SQLite",
            "Health Connect",
            "陪伴网关",
            "移动网关",
            "硬封锁",
            "强时效",
            "屏幕在线心跳",
            "状态栏智能提取",
            "载荷预览",
        )
        val forbiddenWordRegexes = listOf(
            Regex("(?<![A-Za-z])VAD(?![A-Za-z])", RegexOption.IGNORE_CASE),
            Regex("(?<![A-Za-z])PTT(?![A-Za-z])", RegexOption.IGNORE_CASE),
            Regex("(?<![A-Za-z])API(?![A-Za-z])", RegexOption.IGNORE_CASE),
        )

        val internalKeyRegex = Regex("""[a-z][a-z0-9_]*\.[a-z0-9_]+|[a-z]+_[a-z0-9_]+""")
        val allEntries = SettingSearchRegistry.entries + SettingSearchRegistry.PURE_MODE_MAP_GUIDE_ENTRY
        val violations = mutableListOf<String>()

        allEntries.forEach { entry ->
            val visible = "${entry.title} | ${entry.subtitle}"
            forbiddenTerms.forEach { term ->
                if (visible.contains(term, ignoreCase = true)) {
                    violations += "${entry.id}: forbidden engineering term '$term' in \"$visible\""
                }
            }
            forbiddenWordRegexes.forEach { regex ->
                if (regex.containsMatchIn(visible)) {
                    violations += "${entry.id}: forbidden acronym '${regex.pattern}' in \"$visible\""
                }
            }
            entry.synonyms.forEach { syn ->
                if (internalKeyRegex.containsMatchIn(syn)) {
                    violations += "${entry.id}: internal key/identifier '$syn' leaked into user-visible synonyms"
                }
            }
        }

        assertTrue("Engineering jargon violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun guard3_nonEmptyCompletenessConciseTitlesAndFullPinyinCoverage() {
        val allEntries = SettingSearchRegistry.entries + SettingSearchRegistry.PURE_MODE_MAP_GUIDE_ENTRY
        val missingPinyinChars = linkedSetOf<Char>()

        allEntries.forEach { entry ->
            assertTrue("${entry.id} title must be non-blank", entry.title.isNotBlank())
            assertTrue(
                "${entry.id} title '${entry.title}' exceeds 18-char readability limit (${entry.title.length})",
                entry.title.length <= 18,
            )
            assertTrue("${entry.id} subtitle must be non-blank", entry.subtitle.isNotBlank())
            assertTrue("${entry.id} groupLabel must be non-blank", entry.groupLabel.isNotBlank())
            assertTrue(
                "${entry.id} must declare at least 2 colloquial synonyms, got ${entry.synonyms.size}",
                entry.synonyms.count { it.isNotBlank() } >= 2,
            )

            // Every Hanzi character used in catalog titles, subtitles, and synonyms must be indexed by CompanionPinyinTable
            val indexedTexts = buildList {
                add(entry.title)
                add(entry.subtitle)
                addAll(entry.synonyms)
            }
            indexedTexts.forEach { text ->
                text.forEach { ch ->
                    if (ch.code in 0x4E00..0x9FFF && CompanionPinyinTable.readingsOf(ch).isEmpty()) {
                        missingPinyinChars += ch
                    }
                }
            }
        }

        assertTrue(
            "Catalog Hanzi (title/subtitle/synonyms) missing from CompanionPinyinTable: $missingPinyinChars",
            missingPinyinChars.isEmpty(),
        )
    }

    @Test
    fun guard4_dualModeZeroDeadLinkRoutesAndStrictPureModeMapIsolation() {
        val validStaticRoutes = setOf(
            MainTab.HOME.route,
            MainTab.TOGETHER.route,
            MainTab.MOMENTS.route,
            MainTab.GAMES.route,
            MainTab.MAP.route,
            MainTab.SETTINGS.route,
            AppDestination.ABOUT,
            AppDestination.MOMENTS_TAB,
            AppDestination.NOTEBOOK,
        )
        val validRoutePrefixes = listOf(
            "pairing?request=",
            "call?launch=",
            "watch?launch=",
            "read?bookId=",
            "work?launch=",
            "game_room?launch=",
            "note_editor?noteId=",
        )

        fun isValidRoute(route: String): Boolean =
            route in validStaticRoutes || validRoutePrefixes.any { route.startsWith(it) }

        // 1. Validate every AppRoute entry in both modes
        SettingSearchRegistry.entries.forEach { entry ->
            val dest = entry.destination
            if (dest is SearchDestination.AppRoute) {
                val fullModeRoute = dest.routeResolver(true)
                assertTrue(
                    "Invalid full-map route '$fullModeRoute' for ${entry.id}",
                    isValidRoute(fullModeRoute),
                )
                if (entry.mapVisibility == MapVisibilityPolicy.ALWAYS) {
                    val pureModeRoute = dest.routeResolver(false)
                    assertTrue(
                        "Invalid pure-mode route '$pureModeRoute' for ${entry.id}",
                        isValidRoute(pureModeRoute),
                    )
                    assertFalse(
                        "Pure-mode visible entry '${entry.id}' MUST NEVER resolve to tab_map!",
                        pureModeRoute == MainTab.MAP.route,
                    )
                }
            }
        }

        // A settings search must not dial or fetch a room, even without a prior pairing.
        val interactionSettings = listOf(
            "call_talk_mode", "call_tts_language", "together_background_voice_fgs",
            "watch_auto_duck_audio", "read_typography_sheet",
            "read_paper_theme", "read_eye_care_filter", "read_auto_scroll", "read_volume_page_turn",
        )
        for (id in interactionSettings) {
            val destination = SettingSearchRegistry.entries.single { it.id == id }.destination
            assertTrue(id, destination is SearchDestination.SettingsAnchor)
        }
        // 2. Verify all map-only entries, including direct tile consent
        val mapOnlyIds = SettingSearchRegistry.entries
            .filter { it.mapVisibility == MapVisibilityPolicy.REQUIRES_MAP_ENABLED }
            .map { it.id }
            .toSet()
        assertEquals(
            setOf("life_map_coord_calibration", "priv_keep_alive_loc_alarm", "nav_map_stage", "life_external_tiles"),
            mapOnlyIds,
        )

        // 3. In pure companion mode, map-only entries NEVER leak into search results; explicit map/calibration
        // queries show gentle guide targeting conn_map_feature_mode (NEVER tab_map!)
        val pureMapQueries = listOf("地图", "纠偏", "双城地图", "室内空间", "ditu", "gcj02", "后台定位")
        pureMapQueries.forEach { q ->
            val hits = SettingSearchRegistry.searchStatic(q, effectiveMapEnabled = false)
            hits.forEach { hit ->
                assertFalse(
                    "Pure mode query '$q' leaked map-only entry ${hit.document.id}",
                    hit.document.id in mapOnlyIds,
                )
                val d = hit.document.payload.destination
                if (d is SearchDestination.AppRoute) {
                    assertFalse(
                        "Pure mode query '$q' produced a tab_map route!",
                        d.routeResolver(false) == MainTab.MAP.route,
                    )
                }
            }
        }

        val pureMapDirect = SettingSearchRegistry.searchStatic("地图", effectiveMapEnabled = false)
        assertTrue(
            "Explicit '地图' search in pure mode should surface gentle guide card",
            pureMapDirect.any { it.document.id == SettingSearchRegistry.PURE_MODE_MAP_GUIDE_ID },
        )
        val guideDest = pureMapDirect
            .first { it.document.id == SettingSearchRegistry.PURE_MODE_MAP_GUIDE_ID }
            .document.payload.destination
        assertEquals(
            SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_MAP_FEATURE_MODE),
            guideDest,
        )

        // 4. In full map mode, map entries ARE visible and resolve properly
        val fullMapDirect = SettingSearchRegistry.searchStatic("地图", effectiveMapEnabled = true)
        assertTrue(fullMapDirect.any { it.document.id == "nav_map_stage" })
        assertFalse(fullMapDirect.any { it.document.id == SettingSearchRegistry.PURE_MODE_MAP_GUIDE_ID })

        val fullCalibration = SettingSearchRegistry.searchStatic("纠偏", effectiveMapEnabled = true)
        assertTrue(fullCalibration.any { it.document.id == "life_map_coord_calibration" })
    }

    @Test
    fun guard5_safetyTieredInlineTogglesAndZeroInlineOnSensitiveOrDestructiveItems() {
        val entriesById = SettingSearchRegistry.entries.associateBy { it.id }

        // Exact 13 Tier 1 + 6 Tier 2 = 19 inline toggles
        val tier1Bindings = InlineToggleBinding.entries.filter { it.tier == InlineToggleTier.TIER_1_LOCAL }
        val tier2Bindings = InlineToggleBinding.entries.filter { it.tier == InlineToggleTier.TIER_2_PERMISSION_AWARE }
        assertEquals("Expected exact 13 Tier 1 local inline toggles", 13, tier1Bindings.size)
        assertEquals("Expected exact 6 Tier 2 permission-aware inline toggles", 6, tier2Bindings.size)

        val wiredBindings = SettingSearchRegistry.entries.mapNotNull { it.inlineToggle }
        assertEquals("Every InlineToggleBinding must be wired exactly once", 19, wiredBindings.size)
        assertEquals(InlineToggleBinding.entries.toSet(), wiredBindings.toSet())

        // High-risk, destructive, map-mode, and 5 sensitive opt-in categories MUST strictly forbid inline toggles
        val strictlyForbiddenInlineIds = listOf(
            "conn_sign_out",
            "conn_map_feature_mode",
            "conn_game_feature_mode",
            "loc_revoke_server",
            "life_external_address",
            "life_external_tiles",
            "priv_safe_reset",
            "life_cat_sensitive_im",
            "life_cat_sensitive_sms_otp",
            "life_cat_sensitive_finance",
            "life_cat_sensitive_email",
            "life_cat_sensitive_security",
        )
        strictlyForbiddenInlineIds.forEach { id ->
            val entry = entriesById[id]
            assertTrue("Missing guarded entry $id", entry != null)
            assertNull("Sensitive/destructive entry '$id' MUST NOT have inlineToggle!", entry!!.inlineToggle)
        }
    }

    @Test
    fun guard6_goldenPlainLanguageAndPinyinAcronymQueriesHitTop3At100Percent() {
        // 36 realistic plain-language, pinyin acronym, full pinyin, typo, hybrid, and multi-word queries
        val goldenCases: List<Pair<String, Set<String>>> = listOf(
            "耗电" to setOf("priv_keep_alive_battery", "life_location_sharing", "life_wifi_anchors", "priv_keep_alive_oem_guide"),
            "掉电" to setOf("priv_keep_alive_battery", "life_location_sharing", "priv_keep_alive_oem_guide"),
            "发烫" to setOf("priv_keep_alive_battery", "life_location_sharing"),
            "杀后台" to setOf("priv_keep_alive_battery", "priv_keep_alive_oem_guide"),
            "毛玻璃" to setOf("app_frosted_depth"),
            "mbl" to setOf("app_frosted_depth"),
            "maoboli" to setOf("app_frosted_depth"),
            "maobloi" to setOf("app_frosted_depth"),
            "mb玻璃" to setOf("app_frosted_depth"),
            "换肤" to setOf("app_theme_mode", "app_accent_palette", "app_dynamic_avatar_theme"),
            "皮肤" to setOf("app_theme_mode", "app_accent_palette", "app_dynamic_avatar_theme"),
            "深色" to setOf("app_theme_mode", "app_night_wallpaper"),
            "奶茶" to setOf("life_cat_drink_pickup", "life_signals_transient_ttl"),
            "nc" to setOf("life_cat_drink_pickup"),
            "外卖" to setOf("life_cat_food_delivery", "life_signals_master", "life_signals_transient_ttl"),
            "wm" to setOf("life_cat_food_delivery"),
            "外卖 保留" to setOf("life_signals_transient_ttl"),
            "12306" to setOf("life_cat_travel_tickets", "loc_travel_plan"),
            "隐身" to setOf("loc_stealth_one_hour", "loc_privacy_panel"),
            "ys" to setOf("loc_stealth_one_hour"),
            "扫码" to setOf("conn_pairing"),
            "sm" to setOf("conn_pairing"),
            "tx" to setOf("app_custom_avatar", "app_dynamic_avatar_theme", "app_icon_pin_avatar"),
            "touxiang" to setOf("app_custom_avatar", "app_dynamic_avatar_theme", "app_icon_pin_avatar"),
            "sd" to setOf("priv_keep_alive_battery", "life_location_sharing"),
            "s电" to setOf("priv_keep_alive_battery", "life_location_sharing", "life_wifi_anchors"),
            "sj" to setOf("nav_write_note", "nav_moments_notebook"),
            "zj" to setOf("nav_desktop_widgets"),
            "wx" to setOf("life_cat_sensitive_im"),
            "五子棋" to setOf("game_native_v2:gomoku"),
            "wzq" to setOf("game_native_v2:gomoku"),
            "海龟汤" to setOf("game_native_v2:turtle_soup"),
            "你画我猜" to setOf("game_native_v2:draw_guess"),
            "wiif" to setOf("life_wifi_anchors"),
            "头像色" to setOf("app_dynamic_avatar_theme"),
            "白名单" to setOf("life_custom_app_whitelist"),
            "护眼" to setOf("read_eye_care_filter", "read_paper_theme", "app_accent_palette"),
            "降音" to setOf("watch_auto_duck_audio"),
            "锁屏通话" to setOf("together_background_voice_fgs"),
            "息屏不断麦" to setOf("together_background_voice_fgs"),
            "后台语音" to setOf("together_background_voice_fgs"),
            "桌面日程" to setOf("app_home_cottage_schedule_capsule"),
            "进行中活动" to setOf("app_home_cottage_schedule_capsule"),
            "小组件日程" to setOf("app_home_cottage_schedule_capsule"),
            "平均心率" to setOf("life_health_average_rate"),
            "运动明细" to setOf("life_health_workout_details"),
            "后台健康" to setOf("life_health_background"),
            // P3-3 pinyin regression for newly added Hanzi: 昵 / 驿 / 聆 / 馨
            "nicheng" to setOf("conn_role_alias"),
            "yizhan" to setOf("life_cat_parcel_delivery"),
            "cxlt" to setOf("call_talk_mode"),
            // PC-01 copied Cottage WebUI desktop schedule key & voice FGS key compatibility
            "home.show_cottage_schedule_capsule" to setOf("app_home_cottage_schedule_capsule"),
            "together.background_voice_fgs_enabled" to setOf("together_background_voice_fgs"),
        )

        val dynamicSampleGames = BuiltInGamesCatalog.all.map {
            GameDescriptor(gameType = "native_v2:${it.type}", label = it.title, enabled = true)
        }

        // Verify ZERO game search noise when effectiveGamesEnabled == false
        val hiddenGameHits = SettingSearchRegistry.searchStatic(
            rawQuery = "五子棋",
            effectiveMapEnabled = false,
            effectiveGamesEnabled = false,
            dynamicGames = dynamicSampleGames,
            limit = 10,
        )
        assertTrue(
            "Expected 0 game hits when GameFeatureGate is disabled, got ${hiddenGameHits.map { it.document.id }}",
            hiddenGameHits.none { it.document.id.startsWith("game_") || it.document.id == "nav_games_hub" },
        )

        val failures = mutableListOf<String>()
        goldenCases.forEach { (query, expectedAnyOf) ->
            val top3 = SettingSearchRegistry.searchStatic(
                rawQuery = query,
                effectiveMapEnabled = false,
                limit = 3,
                effectiveGamesEnabled = true,
                dynamicGames = dynamicSampleGames,
            )
                .map { it.document.id }
            val matched = top3.any { it in expectedAnyOf }
            if (!matched) {
                failures += "Query '$query' expected Top-3 to contain one of $expectedAnyOf, actual Top-3: $top3"
            }
        }

        assertTrue(
            "Golden Top-3 regression failures (${failures.size}/${goldenCases.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    /**
     * Gate E · Bidirectional Android DataStore full-coverage audit:
     * Automatically scans every static `*PreferencesKey(...)` across `app/src/main/java` and asserts:
     * `ALL_DATASTORE_KEYS == REGISTRY_COVERED_DATASTORE_KEYS.keys U INTERNAL_RUNTIME_DATASTORE_KEYS.keys`
     * with zero overlap and zero missed user-facing settings (including `health_background_enabled`,
     * `health_average_rate_enabled`, `health_workout_details_enabled`, `together.background_voice_fgs_enabled`,
     * and `home.show_cottage_schedule_capsule`).
     */
    @Test
    fun guard7_gateE_dataStoreBidirectionalFullCoverageAudit() {
        val mainJavaDir = resolveAppMainJavaDir()
        val discoveredKeys = scanStaticDataStorePreferenceKeys(mainJavaDir)
        assertTrue(
            "Expected at least 75 DataStore PreferencesKeys across app/src/main/java, found ${discoveredKeys.size}",
            discoveredKeys.size >= 75,
        )

        val coveredKeys = SettingSearchRegistry.REGISTRY_COVERED_DATASTORE_KEYS.keys
        val internalKeys = SettingSearchRegistry.INTERNAL_RUNTIME_DATASTORE_KEYS.keys

        // 1. Disjointness: a key cannot be both user-facing and internal runtime state
        val overlap = coveredKeys.intersect(internalKeys)
        assertTrue(
            "DataStore keys listed in BOTH REGISTRY_COVERED_DATASTORE_KEYS and INTERNAL_RUNTIME_DATASTORE_KEYS: $overlap",
            overlap.isEmpty(),
        )

        // 2. Every internal runtime allowlist entry must carry an explicit human rationale comment
        SettingSearchRegistry.INTERNAL_RUNTIME_DATASTORE_KEYS.forEach { (key, rationale) ->
            assertTrue(
                "Internal DataStore allowlist key '$key' must document an explicit rationale (>= 12 chars)",
                rationale.trim().length >= 12,
            )
        }

        // 3. Bidirectional exact set equality: zero missed keys & zero stale/dead audit entries
        val auditedUnion = coveredKeys + internalKeys
        val missingFromAudit = (discoveredKeys - auditedUnion).sorted()
        val staleInAudit = (auditedUnion - discoveredKeys).sorted()
        assertTrue(
            "Gate E failed — unregistered DataStore preference keys found in app/src/main/java: $missingFromAudit.\n" +
                "Register user-facing settings in SettingSearchRegistry.REGISTRY_COVERED_DATASTORE_KEYS (plus SettingAnchorKey & .settingAnchor), " +
                "or document strictly internal runtime keys in INTERNAL_RUNTIME_DATASTORE_KEYS.",
            missingFromAudit.isEmpty(),
        )
        assertTrue(
            "Gate E failed — stale DataStore keys in audit maps no longer exist in app/src/main/java: $staleInAudit",
            staleInAudit.isEmpty(),
        )

        // 4. Explicit regression checks on previously missed & Wave 1/2 user-facing settings
        val requiredUserFacingKeys = listOf(
            "health_background_enabled" to "life_health_background",
            "health_average_rate_enabled" to "life_health_average_rate",
            "health_workout_details_enabled" to "life_health_workout_details",
            "together.background_voice_fgs_enabled" to "together_background_voice_fgs",
            "home.show_cottage_schedule_capsule" to "app_home_cottage_schedule_capsule",
        )
        val entryIds = SettingSearchRegistry.entries.map { it.id }.toSet()
        requiredUserFacingKeys.forEach { (prefKey, expectedEntryId) ->
            assertEquals(
                "User-facing DataStore key '$prefKey' must map to '$expectedEntryId'",
                expectedEntryId,
                SettingSearchRegistry.REGISTRY_COVERED_DATASTORE_KEYS[prefKey],
            )
            assertTrue("Missing SSOT search entry '$expectedEntryId'", expectedEntryId in entryIds)
        }
    }

    /**
     * Gate C · UI anchor zero-dead-link guard:
     * Verifies every [SettingAnchorKey] with a non-null [SettingsHubCategory] is actually bound
     * in Compose UI under `com.companion.space.feature` (zero dead search anchors).
     */
    @Test
    fun guard8_gateC_allSettingsHubAnchorsAreBoundInComposeUi() {
        val featureDir = File(resolveAppMainJavaDir(), "com/companion/space/feature")
        assertTrue("Expected feature directory at ${featureDir.absolutePath}", featureDir.isDirectory)

        val anchorRefRegex = Regex("""SettingAnchorKey\.([A-Z0-9_]+)""")
        val boundAnchorNames = linkedSetOf<String>()
        featureDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                anchorRefRegex.findAll(text).forEach { match ->
                    boundAnchorNames += match.groupValues[1]
                }
            }

        val hubAnchors = SettingAnchorKey.entries.filter { it.category != null }
        val unboundHubAnchors = hubAnchors.map { it.name }.filterNot { it in boundAnchorNames }.sorted()
        assertTrue(
            "Gate C failed — SettingAnchorKey entries with a SettingsHubCategory are NOT bound in feature UI: $unboundHubAnchors",
            unboundHubAnchors.isEmpty(),
        )

        val aboutOnlyAnchors = SettingAnchorKey.entries.filter { it.category == null }.map { it.name }.toSet()
        assertEquals(
            "Only About-page route anchors should have category == null",
            setOf("PRIV_CHECK_UPDATE", "PRIV_OPEN_SOURCE_REPO", "PRIV_LICENSES_PRIVACY"),
            aboutOnlyAnchors,
        )
    }

    @Test
    fun redteamFixes_p3SearchNoRawKeyMatchReasonMultiHopParentAndPinyinAndPc01() {
        // P3-1 & PC-01: Pasting internal keys hits Top-1 without leaking raw key string into matchReason
        val schedHits = SettingSearchRegistry.searchStatic("home.show_cottage_schedule_capsule", effectiveMapEnabled = false, limit = 3)
        assertTrue(schedHits.isNotEmpty())
        assertEquals("app_home_cottage_schedule_capsule", schedHits.first().document.id)
        assertFalse(
            "matchReason must never leak raw internal DataStore key",
            schedHits.first().matchReason.orEmpty().contains("home.show_cottage_schedule_capsule"),
        )

        val fgsHits = SettingSearchRegistry.searchStatic("together.background_voice_fgs_enabled", effectiveMapEnabled = false, limit = 3)
        assertTrue(fgsHits.isNotEmpty())
        assertEquals("together_background_voice_fgs", fgsHits.first().document.id)
        assertFalse(
            "matchReason must never leak together.background_voice_fgs_enabled",
            fgsHits.first().matchReason.orEmpty().contains("together.background_voice_fgs_enabled"),
        )

        // Searching "fgs" / "together" / "background" must never leak the raw key in any hit's matchReason
        for (q in listOf("fgs", "together", "background")) {
            val hits = SettingSearchRegistry.searchStatic(q, effectiveMapEnabled = true, limit = 10)
            hits.forEach { hit ->
                assertFalse(
                    "Query '$q' leaked internal key in matchReason: ${hit.matchReason}",
                    hit.matchReason.orEmpty().contains("together.background_voice_fgs_enabled"),
                )
            }
        }

        // P3-2: LIFE_HEALTH_WORKOUT_DETAILS parent points to LIFE_HEALTH_EXERCISE with 2-hop chain up to LIFE_HEALTH_MASTER
        assertEquals(
            SettingAnchorKey.LIFE_HEALTH_EXERCISE,
            SettingAnchorKey.LIFE_HEALTH_WORKOUT_DETAILS.parentMasterAnchor,
        )
        assertEquals(
            listOf(SettingAnchorKey.LIFE_HEALTH_EXERCISE, SettingAnchorKey.LIFE_HEALTH_MASTER),
            com.companion.space.core.search.SettingsFocusCoordinator.resolveParentAnchorChain(
                SettingAnchorKey.LIFE_HEALTH_WORKOUT_DETAILS,
            ),
        )

        // P3-3: All 4 newly added Hanzi have valid pinyin readings
        assertTrue("ni" in CompanionPinyinTable.readingsOf('昵'))
        assertTrue("yi" in CompanionPinyinTable.readingsOf('驿'))
        assertTrue("ling" in CompanionPinyinTable.readingsOf('聆'))
        assertTrue("xin" in CompanionPinyinTable.readingsOf('馨'))
    }

    private fun scanStaticDataStorePreferenceKeys(mainJavaDir: File): Set<String> {
        val literalKeyRegex = Regex(
            """(?:boolean|int|long|float|double|string|stringSet)PreferencesKey\(\s*"([^"$]+)"\s*\)""",
        )
        val constantRefRegex = Regex(
            """(?:boolean|int|long|float|double|string|stringSet)PreferencesKey\(\s*([A-Za-z0-9_]+\.[A-Za-z0-9_]+)\s*\)""",
        )
        val knownConstantKeys = mapOf(
            "MapFeatureMode.PREF_KEY" to MapFeatureMode.PREF_KEY,
            "GameFeatureMode.PREF_KEY" to GameFeatureMode.PREF_KEY,
        )

        val discovered = linkedSetOf<String>()
        mainJavaDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                literalKeyRegex.findAll(text).forEach { match ->
                    discovered += match.groupValues[1]
                }
                constantRefRegex.findAll(text).forEach { match ->
                    val ref = match.groupValues[1]
                    val resolved = knownConstantKeys[ref]
                        ?: error("Unrecognized constant PreferencesKey reference '$ref' in ${file.name}; add to Gate E resolver")
                    discovered += resolved
                }
            }
        return discovered
    }

    private fun resolveAppMainJavaDir(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val direct = File(cwd, "src/main/java")
        if (direct.isDirectory) return direct
        val nested = File(cwd, "app/src/main/java")
        if (nested.isDirectory) return nested
        throw IllegalStateException("Unable to locate app/src/main/java from ${cwd.absolutePath}")
    }
}
