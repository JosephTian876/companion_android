package com.companion.space.core

import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.CottageScheduleItem
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.network.AboutMetadata
import com.companion.space.core.network.AppUpdateCheckResult
import com.companion.space.core.network.AppUpdateChecker
import com.companion.space.core.network.UpdateSourceEndpoint
import com.companion.space.core.search.SettingSearchRegistry
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.ui.theme.CottageScheduleCapsuleResolver
import com.companion.space.widget.BotanicalGlanceThemeResolver
import com.companion.space.widget.WidgetDisplaySnapshot
import com.companion.space.widget.WidgetStateStore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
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
import java.io.ByteArrayInputStream

/**
 * PR-A7b regression suite:
 * 1. Update checker mirror/proxy fallback, friendly rate-limit guidance, and APK SHA-256 verification.
 * 2. Cottage ongoing schedule capsule resolution, 6-canonical-theme WCAG AA contrast alignment,
 *    4x4 Glance widget palette/snapshot persistence, and `home.show_cottage_schedule_capsule` defaults.
 */
class UpdateResilienceAndScheduleCapsuleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var primaryServer: MockWebServer
    private lateinit var mirrorServer: MockWebServer
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    @Before
    fun setUp() {
        primaryServer = MockWebServer().apply { start() }
        mirrorServer = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        primaryServer.shutdown()
        mirrorServer.shutdown()
    }

    @Test
    fun updateChecker_fallsBackToMirrorSourceWhenPrimaryIsRateLimited_andExtractsAssetSha256() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val expectedSha = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"

        // Primary hits GitHub 403 rate limit
        primaryServer.enqueue(
            MockResponse()
                .setResponseCode(403)
                .addHeader("X-RateLimit-Remaining", "0")
                .addHeader("Retry-After", "900")
                .setBody("""{"message":"API rate limit exceeded"}"""),
        )
        // Mirror responds cleanly with GitHub release payload including asset digest
        mirrorServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "tag_name": "v1.4.0",
                      "name": "陪伴空间 v1.4.0",
                      "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.4.0",
                      "body": "### 更新内容\n- 首页接入陪伴小屋日程胶囊",
                      "assets": [
                        {
                          "name": "companion_android-1.4.0.apk",
                          "browser_download_url": "https://github.com/JosephTian876/companion_android/releases/download/v1.4.0/companion_android-1.4.0.apk",
                          "digest": "sha256:$expectedSha"
                        },
                        {
                          "name": "SHA256SUMS.txt",
                          "browser_download_url": "https://github.com/JosephTian876/companion_android/releases/download/v1.4.0/SHA256SUMS.txt"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val mirrorEndpoint = UpdateSourceEndpoint(
            label = AboutMetadata.MIRROR_SOURCE_LABEL,
            latestReleaseUrl = mirrorServer.url("/repos/JosephTian876/companion_android/releases/latest").toString(),
            downloadMirrorPrefix = "https://mirror.example.com",
        )
        val checker = AppUpdateChecker(
            okHttpClient = OkHttpClient(),
            json = json,
            ioDispatcher = dispatcher,
            endpointUrl = primaryServer.url("/repos/JosephTian876/companion_android/releases/latest").toString(),
            timeoutSeconds = 4L,
            fallbackSources = listOf(mirrorEndpoint),
            autoFetchChecksumsAsset = false,
        )

        val result = checker.checkLatestRelease("1.0.0")
        assertTrue("Expected mirror fallback to succeed, got $result", result is AppUpdateCheckResult.UpdateAvailable)
        val update = result as AppUpdateCheckResult.UpdateAvailable
        assertEquals("1.4.0", update.latestVersion)
        assertEquals(AboutMetadata.MIRROR_SOURCE_LABEL, update.sourceLabel)
        assertEquals(expectedSha, update.expectedSha256)
        assertEquals("companion_android-1.4.0.apk", update.apkAssetName)
        assertEquals(
            "https://github.com/JosephTian876/companion_android/releases/download/v1.4.0/companion_android-1.4.0.apk",
            update.downloadUrl,
        )
        assertEquals(
            "https://mirror.example.com/https://github.com/JosephTian876/companion_android/releases/download/v1.4.0/companion_android-1.4.0.apk",
            update.mirrorDownloadUrl,
        )
        assertEquals(
            "https://github.com/JosephTian876/companion_android/releases/download/v1.4.0/SHA256SUMS.txt",
            update.checksumsAssetUrl,
        )
    }

    @Test
    fun updateChecker_reportsFriendlyRateLimitMessageWhenAllSourcesExhausted() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        primaryServer.enqueue(
            MockResponse()
                .setResponseCode(429)
                .addHeader("Retry-After", "1200")
                .setBody("""{"message":"rate limit exceeded"}"""),
        )
        val checker = AppUpdateChecker(
            okHttpClient = OkHttpClient(),
            json = json,
            ioDispatcher = dispatcher,
            endpointUrl = primaryServer.url("/repos/JosephTian876/companion_android/releases/latest").toString(),
            timeoutSeconds = 4L,
        )

        val result = checker.checkLatestRelease("1.0.0")
        assertTrue(result is AppUpdateCheckResult.NetworkError)
        val err = result as AppUpdateCheckResult.NetworkError
        assertTrue("Expected isRateLimited=true", err.isRateLimited)
        assertEquals(20, err.retryAfterMinutes)
        assertTrue("Expected friendly rate-limit guidance, got: ${err.userMessage}", err.userMessage.contains("20 分钟"))
        assertTrue(err.userMessage.contains("镜像"))
    }

    @Test
    fun updateChecker_parsesChecksumsVerifiesLocalApkAndRejectsUnsafeMirrors() {
        val sampleBytes = "companion-space-release-apk-bytes".toByteArray(Charsets.UTF_8)
        val actualSha = AppUpdateChecker.computeSha256Hex(ByteArrayInputStream(sampleBytes))
        assertEquals(64, actualSha.length)

        val checksumText = """
            deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef  other.zip
            $actualSha  companion_android-1.0.0.apk
        """.trimIndent()
        assertEquals(
            actualSha,
            AppUpdateChecker.parseSha256ForAsset(checksumText, "companion_android-1.0.0.apk"),
        )

        val apkFile = tempFolder.newFile("companion_android-1.0.0.apk").apply { writeBytes(sampleBytes) }
        val ok = AppUpdateChecker.verifyApkSha256(apkFile, actualSha)
        assertNotNull(ok)
        assertTrue(ok!!.matched)
        assertEquals(actualSha, ok.actualSha256)

        val wrong = AppUpdateChecker.verifyApkSha256(apkFile, "0".repeat(64))
        assertNotNull(wrong)
        assertFalse(wrong!!.matched)

        // Unsafe mirrors must be strictly rejected
        assertNull(AppUpdateChecker.normalizeSafeMirrorPrefix("http://insecure.mirror.local"))
        assertNull(AppUpdateChecker.normalizeSafeMirrorPrefix("https://user:pass@mirror.example.com"))
        assertNull(AppUpdateChecker.buildMirrorSource("javascript:alert(1)"))
        assertEquals("https://gh.mirror.example", AppUpdateChecker.normalizeSafeMirrorPrefix("https://gh.mirror.example/"))
    }

    @Test
    fun cottageScheduleCapsule_resolvesStructuredScheduleAndRespectsToggleDefaultTrue() {
        assertTrue(
            "home.show_cottage_schedule_capsule must default to true",
            PrivacySettings().showCottageScheduleCapsule,
        )

        val presence = CompanionPresence(
            roleName = "和纱",
            room = "客厅",
            activity = "听黑胶",
            cottageTheme = "courtyard",
            currentSchedule = CottageScheduleItem(
                title = "被炉听黑胶与闲聊放松",
                startTime = "21:10",
                endTime = "22:35",
                room = "暖桌角",
                completedCount = 9,
                totalCount = 12,
            ),
        )

        val capsule = CottageScheduleCapsuleResolver.resolveFromPresence(
            presence = presence,
            enabled = true,
            accentPalette = AccentPalettePreset.BOTANICAL_JADE,
            isDark = false,
        )
        assertNotNull(capsule)
        assertEquals("被炉听黑胶与闲聊放松", capsule!!.title)
        assertEquals("21:10–22:35", capsule.timeRange)
        assertEquals("暖桌角", capsule.room)
        assertEquals("9/12", capsule.progressLabel)
        assertEquals("courtyard", capsule.canonicalThemeId)
        assertTrue(capsule.isExplicitSchedule)
        assertEquals("暖桌角 · 21:10–22:35 · 9/12", capsule.formattedMetadataLine())

        // Toggle OFF hides the capsule cleanly
        assertNull(
            CottageScheduleCapsuleResolver.resolveFromPresence(
                presence = presence,
                enabled = false,
            ),
        )

        // Legacy presence without currentSchedule falls back gracefully to non-generic activity
        val legacyPresence = CompanionPresence(room = "书房", activity = "整理乐谱笔记", localTimeDisplay = "19:30")
        val legacyCapsule = CottageScheduleCapsuleResolver.resolveFromPresence(legacyPresence, enabled = true)
        assertNotNull(legacyCapsule)
        assertEquals("整理乐谱笔记", legacyCapsule!!.title)
        assertEquals("书房", legacyCapsule.room)
        assertFalse(legacyCapsule.isExplicitSchedule)

        // Generic placeholder activity never renders fake schedule capsule
        val placeholderPresence = CompanionPresence(activity = "在线等待你的消息")
        assertNull(CottageScheduleCapsuleResolver.resolveFromPresence(placeholderPresence, enabled = true))
    }

    @Test
    fun cottageScheduleCapsule_allSixCanonicalThemesMeetWcagAaAndSyncToWidgetSnapshot() {
        val themes = listOf("courtyard", "dawn", "dusk", "night", "walnut", "contrast")
        for (themeId in themes) {
            val polarities = if (themeId == "contrast") listOf(false, true) else listOf(themeId == "night" || themeId == "walnut")
            for (dark in polarities) {
                val tokens = CottageScheduleCapsuleResolver.tokensForCanonicalTheme(themeId, preferDark = dark)
                assertEquals(themeId, tokens.themeId)
                val primaryContrast = BotanicalPalette.contrastRatio(tokens.primaryInk, tokens.container)
                val secondaryContrast = BotanicalPalette.contrastRatio(tokens.secondaryInk, tokens.container)
                val badgeContrast = BotanicalPalette.contrastRatio(tokens.badgeInk, tokens.badgeBg)
                assertTrue(
                    "Theme $themeId (dark=$dark) primary ink contrast $primaryContrast < 4.5",
                    primaryContrast >= 4.5,
                )
                assertTrue(
                    "Theme $themeId (dark=$dark) secondary ink contrast $secondaryContrast < 4.5",
                    secondaryContrast >= 4.5,
                )
                assertTrue(
                    "Theme $themeId (dark=$dark) badge contrast $badgeContrast < 4.5",
                    badgeContrast >= 4.5,
                )
            }
        }

        // Widget snapshot backwards compatibility & Glance palette resolution
        val legacySnapshotJson = """{"roleName":"和纱","shortQuote":"晚安"}"""
        val decodedLegacy = json.decodeFromString<WidgetDisplaySnapshot>(legacySnapshotJson)
        assertTrue("Legacy cached widget snapshots must default showCottageScheduleCapsule=true", decodedLegacy.showCottageScheduleCapsule)

        val updated = WidgetStateStore.mergeAppearance(
            current = decodedLegacy.copy(
                cottageScheduleTitle = "被炉听黑胶与闲聊放松",
                cottageScheduleTimeRange = "21:10–22:35",
                cottageScheduleProgress = "9/12",
                cottageCanonicalTheme = "courtyard",
            ),
            themeMode = ThemeMode.SYSTEM,
            showCottageScheduleCapsule = false,
        )
        assertFalse(updated.showCottageScheduleCapsule)
        val roundTrip = json.decodeFromString<WidgetDisplaySnapshot>(json.encodeToString(updated))
        assertEquals("被炉听黑胶与闲聊放松", roundTrip.cottageScheduleTitle)
        assertEquals("courtyard", roundTrip.cottageCanonicalTheme)
        assertFalse(roundTrip.showCottageScheduleCapsule)

        val glancePalette = BotanicalGlanceThemeResolver.resolveScheduleCapsulePalette(roundTrip)
        assertEquals("courtyard", glancePalette.canonicalDayTheme)
        assertEquals("night", glancePalette.canonicalNightTheme)

        // Verify required search aliases hit Top-3
        for (alias in listOf("桌面日程", "进行中活动", "小组件日程")) {
            val hits = SettingSearchRegistry.searchStatic(alias, effectiveMapEnabled = false, limit = 3)
            assertTrue(
                "Alias '$alias' must hit app_home_cottage_schedule_capsule in Top-3, got ${hits.map { it.document.id }}",
                hits.any { it.document.id == "app_home_cottage_schedule_capsule" },
            )
        }
    }

    @Test
    fun redteamFixes_sha256ZeroReadMirrorCustomDownload404AndScheduleBoundaries() = runTest {
        // P1-5: InputStream returning 0 bytes before EOF must NOT prematurely truncate SHA-256!
        val payload = "companion-space-apk-zero-read-boundary-check".toByteArray(Charsets.UTF_8)
        val expectedFullSha = AppUpdateChecker.computeSha256Hex(ByteArrayInputStream(payload))
        val zeroReadStream = object : java.io.InputStream() {
            private var pos = 0
            private var calls = 0
            override fun read(): Int = if (pos < payload.size) payload[pos++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= payload.size) return -1
                calls++
                if (calls % 2 == 1) return 0 // Simulate non-blocking 0-byte read!
                val count = minOf(7, len, payload.size - pos)
                System.arraycopy(payload, pos, b, off, count)
                pos += count
                return count
            }
        }
        assertEquals(expectedFullSha, AppUpdateChecker.computeSha256Hex(zeroReadStream))

        // P2-9a: Multi-APK SHA256SUMS.txt with unmatched assetName must return null (never borrow another APK's digest!)
        val otherSha = "1".repeat(64)
        val multiApkChecksums = "$otherSha  other-variant-1.4.0.apk\n"
        assertNull(AppUpdateChecker.parseSha256ForAsset(multiApkChecksums, "companion_android-1.4.0.apk"))

        // P2-9b: Official API succeeds while customMirrorBaseUrl is configured -> mirrorDownloadUrl MUST still be derived!
        val dispatcher = StandardTestDispatcher(testScheduler)
        primaryServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "tag_name": "v1.5.0",
                      "name": "陪伴空间 v1.5.0",
                      "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.5.0",
                      "body": "新版本发布",
                      "assets": [
                        {
                          "name": "companion_android-1.5.0.apk",
                          "browser_download_url": "https://github.com/JosephTian876/companion_android/releases/download/v1.5.0/companion_android-1.5.0.apk"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        val checkerWithCustomMirror = AppUpdateChecker(
            okHttpClient = OkHttpClient(),
            json = json,
            ioDispatcher = dispatcher,
            endpointUrl = primaryServer.url("/repos/JosephTian876/companion_android/releases/latest").toString(),
            timeoutSeconds = 4L,
        )
        val officialWithMirror = checkerWithCustomMirror.checkLatestRelease(
            currentVersionName = "1.0.0",
            customMirrorBaseUrl = "https://ghproxy.example.com/",
        )
        assertTrue(officialWithMirror is AppUpdateCheckResult.UpdateAvailable)
        assertEquals(
            "https://ghproxy.example.com/https://github.com/JosephTian876/companion_android/releases/download/v1.5.0/companion_android-1.5.0.apk",
            (officialWithMirror as AppUpdateCheckResult.UpdateAvailable).mirrorDownloadUrl,
        )

        // P2-9c: Non-official mirror HTTP 404 must be treated as NetworkError (not false NoPublishedRelease) and continue fallback!
        primaryServer.enqueue(MockResponse().setResponseCode(503))
        mirrorServer.enqueue(MockResponse().setResponseCode(404))
        mirrorServer.enqueue(MockResponse().setResponseCode(404))
        val checker404 = AppUpdateChecker(
            okHttpClient = OkHttpClient(),
            json = json,
            ioDispatcher = dispatcher,
            endpointUrl = primaryServer.url("/repos/JosephTian876/companion_android/releases/latest").toString(),
            timeoutSeconds = 4L,
            fallbackSources = listOf(
                UpdateSourceEndpoint(
                    label = AboutMetadata.MIRROR_SOURCE_LABEL,
                    latestReleaseUrl = mirrorServer.url("/bad/releases/latest").toString(),
                    downloadMirrorPrefix = "https://mirror.example.com",
                    isOfficial = false,
                ),
            ),
        )
        val mirror404Result = checker404.checkLatestRelease("1.0.0")
        assertTrue("Mirror 404 must surface NetworkError, not NoPublishedRelease; got $mirror404Result", mirror404Result is AppUpdateCheckResult.NetworkError)

        // P2-8: Schedule status filtering, midnight/offline expiry, explicit-only widget guard, dark-mode contrast
        val completedPresence = CompanionPresence(
            currentSchedule = CottageScheduleItem(
                title = "晚间散步",
                startTime = "20:00",
                endTime = "21:00",
                status = "completed",
            ),
        )
        assertNull(CottageScheduleCapsuleResolver.resolveFromPresence(completedPresence, enabled = true))

        val upcomingPresence = CompanionPresence(
            currentSchedule = CottageScheduleItem(
                title = "睡前读书",
                startTime = "22:30",
                endTime = "23:15",
                status = "upcoming",
            ),
        )
        val upcomingCapsule = CottageScheduleCapsuleResolver.resolveFromPresence(upcomingPresence, enabled = true)
        assertNotNull(upcomingCapsule)
        assertEquals("即将开始", upcomingCapsule!!.badgeLabel)

        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val yesterdayLate = java.time.LocalDate.of(2026, 12, 16)
            .atTime(23, 55).atZone(zone).toInstant().toEpochMilli()
        val afterMidnight = java.time.LocalDate.of(2026, 12, 17)
            .atTime(0, 15).atZone(zone).toInstant().toEpochMilli()
        val staleYesterdayPresence = CompanionPresence(
            localTimeIso = "2026-12-16T23:20:00+08:00",
            updatedAt = yesterdayLate / 1000.0,
            currentSchedule = CottageScheduleItem(
                title = "昨日夜读",
                startTime = "23:00",
                endTime = "23:50",
                status = "ongoing",
            ),
        )
        assertNull(
            "Yesterday ended schedule must hide after midnight rollover",
            CottageScheduleCapsuleResolver.resolveFromPresence(
                presence = staleYesterdayPresence,
                enabled = true,
                nowEpochMs = afterMidnight,
                zoneId = zone,
                isOnline = false,
            ),
        )

        // Non-explicit activity fallback must NOT render a duplicate widget schedule capsule
        val nonExplicitWidget = WidgetDisplaySnapshot(
            cottageScheduleTitle = "听黑胶",
            cottageScheduleIsExplicit = false,
            showCottageScheduleCapsule = true,
        )
        assertNull(nonExplicitWidget.effectiveCottageSchedule(todayIso = "2026-12-17", nowMs = afterMidnight))

        // Dark mode must adapt courtyard/dawn/dusk into dark WCAG AA surfaces (never bright light bars)
        for (lightTheme in listOf("courtyard", "dawn", "dusk")) {
            val darkTokens = CottageScheduleCapsuleResolver.tokensForCanonicalTheme(lightTheme, preferDark = true)
            assertTrue("Theme $lightTheme with preferDark=true must emit dark surface", darkTokens.isDark)
            assertTrue(BotanicalPalette.contrastRatio(darkTokens.primaryInk, darkTokens.container) >= 4.5)
            assertTrue(BotanicalPalette.contrastRatio(darkTokens.secondaryInk, darkTokens.container) >= 4.5)
            assertTrue(BotanicalPalette.contrastRatio(darkTokens.badgeInk, darkTokens.badgeBg) >= 4.5)
        }
    }
}
