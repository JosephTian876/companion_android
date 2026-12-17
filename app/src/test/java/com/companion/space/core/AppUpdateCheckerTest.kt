package com.companion.space.core

import com.companion.space.core.network.AboutMetadata
import com.companion.space.core.network.AppUpdateCheckResult
import com.companion.space.core.network.AppUpdateChecker
import com.companion.space.core.network.GitHubReleaseAsset
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.feature.settings.AboutCopy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppUpdateCheckerTest {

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
    fun semVerComparison_handlesDebugSuffixLeadingVAndUpgradesCorrectly() {
        // 1.2.3-debug vs v1.2.3 -> up to date
        assertEquals(0, AppUpdateChecker.compareSemVer("1.2.3-debug", "v1.2.3"))
        assertFalse(AppUpdateChecker.isRemoteNewer("1.2.3-debug", "v1.2.3"))
        assertEquals(0, AppUpdateChecker.compareSemVer("1.2.3", "V1.2.3"))

        // Patch / minor / major upgrades -> update available
        assertTrue(AppUpdateChecker.isRemoteNewer("1.2.3", "v1.2.4"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.2.3", "v1.3.0"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.2.3", "v2.0.0"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.2.3-debug", "v1.2.4"))

        // Numeric (not lexicographical) segment comparison
        assertTrue(AppUpdateChecker.isRemoteNewer("1.2.9", "v1.2.10"))
        assertFalse(AppUpdateChecker.isRemoteNewer("1.2.10", "v1.2.9"))

        // Local ahead of remote -> up to date
        assertFalse(AppUpdateChecker.isRemoteNewer("1.2.3", "v1.2.2"))
        assertFalse(AppUpdateChecker.isRemoteNewer("2.0.0", "v1.9.9"))

        // Pre-release ordering: alpha < beta.1 < beta.2 < beta.10 < rc.1 < stable
        assertTrue(AppUpdateChecker.isRemoteNewer("1.0.0-alpha.1", "v1.0.0-beta.1"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.0.0-beta.1", "v1.0.0-beta.2"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.0.0-beta.2", "v1.0.0-beta.10"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.0.0-beta.1", "v1.0.0-rc.1"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.0.0-beta.1", "v1.0.0"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.0.0-beta.1-debug", "v1.0.0-beta.2"))
        assertEquals(0, AppUpdateChecker.compareSemVer("1.0.0-beta.1-debug", "v1.0.0-beta.1"))
        assertTrue(AppUpdateChecker.isRemoteNewer("1.2.3-rc.1", "v1.2.3"))
        assertFalse(AppUpdateChecker.isRemoteNewer("1.2.3", "v1.2.3-beta.1"))
        assertFalse(AppUpdateChecker.isRemoteNewer("1.0.0", "v1.0.0-beta.1"))

        assertTrue(AppUpdateChecker.isPreReleaseVersion("1.0.0-beta.1"))
        assertTrue(AppUpdateChecker.isPreReleaseVersion("1.0.0-beta.1-debug"))
        assertTrue(AppUpdateChecker.isPreReleaseVersion("1.0.0-rc.1"))
        assertTrue(AppUpdateChecker.isPreReleaseVersion("1.0.0-alpha.2"))
        assertFalse(AppUpdateChecker.isPreReleaseVersion("1.0.0"))
        assertFalse(AppUpdateChecker.isPreReleaseVersion("1.0.0-debug"))

        // Malformed versions safely rejected
        assertNull(AppUpdateChecker.compareSemVer("1.2.3", "not-a-version"))
        assertFalse(AppUpdateChecker.isRemoteNewer("1.2.3", ""))
    }

    @Test
    fun assetUrlSelection_prefersReleaseApkElseHtmlUrlElseReleasesPage() {
        val htmlUrl = "https://github.com/JosephTian876/companion_android/releases/tag/v1.3.0"
        val debugApk = GitHubReleaseAsset(
            name = "companion-space-v1.3.0-debug.apk",
            browserDownloadUrl = "https://github.com/JosephTian876/companion_android/releases/download/v1.3.0/app-debug.apk",
        )
        val releaseApk = GitHubReleaseAsset(
            name = "companion-space-v1.3.0-release.apk",
            browserDownloadUrl = "https://github.com/JosephTian876/companion_android/releases/download/v1.3.0/app-release.apk",
        )
        val checksumFile = GitHubReleaseAsset(
            name = "SHA256SUMS.txt",
            browserDownloadUrl = "https://github.com/JosephTian876/companion_android/releases/download/v1.3.0/SHA256SUMS.txt",
        )

        // Prefers non-debug release APK when multiple assets exist
        assertEquals(
            releaseApk.browserDownloadUrl,
            AppUpdateChecker.selectDownloadUrl(listOf(checksumFile, debugApk, releaseApk), htmlUrl),
        )

        // Debug packages and unrelated hosts must not be offered as release downloads.
        assertNull(AppUpdateChecker.selectPreferredApkAssetUrl(listOf(
            releaseApk.copy(browserDownloadUrl = "https://other.invalid/app-release.apk"),
        )))
        assertNull(AppUpdateChecker.compareSemVer("1.2.3", "v1.3.0-debug"))
        assertNull(AppUpdateChecker.compareSemVer("1.2.3", "1.3.0.1"))
        assertEquals(
            htmlUrl,
            AppUpdateChecker.selectDownloadUrl(listOf(checksumFile, debugApk), htmlUrl),
        )

        // Falls back to html_url when no APK asset is attached
        assertEquals(
            htmlUrl,
            AppUpdateChecker.selectDownloadUrl(listOf(checksumFile), htmlUrl),
        )

        // Rejects unsafe non-HTTPS URLs and falls back cleanly to official releases page
        assertEquals(
            AboutMetadata.GITHUB_RELEASES_URL,
            AppUpdateChecker.selectDownloadUrl(
                assets = listOf(GitHubReleaseAsset("app.apk", "http://insecure.example/app.apk")),
                htmlUrl = "javascript:alert(1)",
            ),
        )
    }

    @Test
    fun checkLatestRelease_sendsUnauthenticatedHeadersAndParsesNewReleaseWithApk() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val endpoint = server.url("/repos/JosephTian876/companion_android/releases/latest").toString()
        val checker = AppUpdateChecker(okHttpClient, json, dispatcher, endpoint, timeoutSeconds = 3L)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "tag_name": "v1.3.0",
                      "name": "陪伴空间 v1.3.0",
                      "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.3.0",
                      "body": "### 新特性\n- 新增「关于陪伴空间」与版本检查\n- 优化植物学暖纸视觉细节",
                      "assets": [
                        {
                          "name": "SHA256SUMS.txt",
                          "browser_download_url": "https://github.com/JosephTian876/companion_android/releases/download/v1.3.0/SHA256SUMS.txt"
                        },
                        {
                          "name": "companion-space-v1.3.0.apk",
                          "browser_download_url": "https://github.com/JosephTian876/companion_android/releases/download/v1.3.0/companion-space-v1.3.0.apk"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val result = checker.checkLatestRelease("1.2.3-debug")
        assertTrue("Expected UpdateAvailable but got $result", result is AppUpdateCheckResult.UpdateAvailable)
        val update = result as AppUpdateCheckResult.UpdateAvailable
        assertEquals("1.2.3", update.currentVersion)
        assertEquals("1.3.0", update.latestVersion)
        assertTrue(update.hasDirectApkAsset)
        assertEquals(
            "https://github.com/JosephTian876/companion_android/releases/download/v1.3.0/companion-space-v1.3.0.apk",
            update.downloadUrl,
        )
        assertEquals(
            "https://github.com/JosephTian876/companion_android/releases/tag/v1.3.0",
            update.releasePageUrl,
        )
        assertTrue(update.releaseNotesPreview.contains("关于陪伴空间"))

        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals(AboutMetadata.UPDATE_ACCEPT_HEADER, recorded.getHeader("Accept"))
        assertEquals(AboutMetadata.UPDATE_USER_AGENT, recorded.getHeader("User-Agent"))
        assertNull("Update check must never attach Authorization header", recorded.getHeader("Authorization"))
        assertNull("Update check must never attach Cookie header", recorded.getHeader("Cookie"))
    }

    @Test
    fun checkLatestRelease_returnsUpToDateWhenDebugBuildMatchesLatestTag() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val endpoint = server.url("/repos/JosephTian876/companion_android/releases/latest").toString()
        val checker = AppUpdateChecker(okHttpClient, json, dispatcher, endpoint, timeoutSeconds = 3L)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "tag_name": "v1.2.3",
                      "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.2.3",
                      "assets": []
                    }
                    """.trimIndent(),
                ),
        )

        val result = checker.checkLatestRelease("1.2.3-debug")
        assertTrue("Expected UpToDate but got $result", result is AppUpdateCheckResult.UpToDate)
        val upToDate = result as AppUpdateCheckResult.UpToDate
        assertEquals("1.2.3", upToDate.currentVersion)
        assertEquals("1.2.3", upToDate.latestVersion)
    }

    @Test
    fun checkLatestRelease_mapsHttp404AndEmptyReleasesListToFriendlyNoPublishedRelease() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val endpoint = server.url("/repos/JosephTian876/companion_android/releases/latest").toString()
        val checker = AppUpdateChecker(okHttpClient, json, dispatcher, endpoint, timeoutSeconds = 3L)

        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("""{"message": "Not Found"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("[]"),
        )

        val result = checker.checkLatestRelease("1.0.0")
        assertTrue("Expected NoPublishedRelease but got $result", result is AppUpdateCheckResult.NoPublishedRelease)
        val noRelease = result as AppUpdateCheckResult.NoPublishedRelease
        assertEquals("1.0.0", noRelease.currentVersion)
        assertEquals(AboutMetadata.GITHUB_RELEASES_URL, noRelease.releasesPageUrl)

        val firstReq = server.takeRequest()
        assertEquals("/repos/JosephTian876/companion_android/releases/latest", firstReq.path)
        assertNull(firstReq.getHeader("Authorization"))
        val fallbackReq = server.takeRequest()
        assertEquals("/repos/JosephTian876/companion_android/releases?per_page=5", fallbackReq.path)
        assertNull(fallbackReq.getHeader("Authorization"))

        // Ensure user-facing 404 copy never leaks raw "404"
        assertEquals("最近的发布记录中没有适用版本", AboutCopy.UPDATE_NO_RELEASE)
        assertFalse(AboutCopy.UPDATE_NO_RELEASE.contains("404"))
    }

    @Test
    fun checkLatestRelease_prereleaseBeta1QueriesReleasesFeedAndReceivesBeta2AndStable100() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val endpoint = server.url("/repos/JosephTian876/companion_android/releases/latest").toString()
        val checker = AppUpdateChecker(okHttpClient, json, dispatcher, endpoint, timeoutSeconds = 3L)

        // 1. 1.0.0-beta.1 sees newer beta.2 while ignoring higher draft release
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "tag_name": "v2.0.0",
                        "name": "Draft 2.0",
                        "draft": true,
                        "prerelease": false,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v2.0.0",
                        "assets": []
                      },
                      {
                        "tag_name": "v1.0.0-beta.2",
                        "name": "陪伴空间 v1.0.0-beta.2",
                        "draft": false,
                        "prerelease": true,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.0.0-beta.2",
                        "body": "### 尝鲜优化\n- 修复若干细节问题",
                        "assets": [
                          {
                            "name": "companion-space-v1.0.0-beta.2.apk",
                            "browser_download_url": "https://github.com/JosephTian876/companion_android/releases/download/v1.0.0-beta.2/companion-space-v1.0.0-beta.2.apk"
                          }
                        ]
                      },
                      {
                        "tag_name": "v1.0.0-beta.1",
                        "name": "陪伴空间 v1.0.0-beta.1",
                        "draft": false,
                        "prerelease": true,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.0.0-beta.1",
                        "assets": []
                      }
                    ]
                    """.trimIndent(),
                ),
        )

        val beta2Result = checker.checkLatestRelease("1.0.0-beta.1-debug")
        assertTrue("Expected UpdateAvailable but got $beta2Result", beta2Result is AppUpdateCheckResult.UpdateAvailable)
        val beta2Update = beta2Result as AppUpdateCheckResult.UpdateAvailable
        assertEquals("1.0.0-beta.1", beta2Update.currentVersion)
        assertEquals("1.0.0-beta.2", beta2Update.latestVersion)
        assertTrue(beta2Update.hasDirectApkAsset)
        assertEquals(
            "https://github.com/JosephTian876/companion_android/releases/download/v1.0.0-beta.2/companion-space-v1.0.0-beta.2.apk",
            beta2Update.downloadUrl,
        )

        val req1 = server.takeRequest()
        assertEquals("/repos/JosephTian876/companion_android/releases?per_page=5", req1.path)
        assertNull(req1.getHeader("Authorization"))

        // 2. 1.0.0-beta.1 seamlessly upgrades to stable v1.0.0 even when listed below older beta entries
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "tag_name": "v1.0.0-beta.2",
                        "draft": false,
                        "prerelease": true,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.0.0-beta.2",
                        "assets": []
                      },
                      {
                        "tag_name": "v1.0.0",
                        "name": "陪伴空间 v1.0.0 正式版",
                        "draft": false,
                        "prerelease": false,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.0.0",
                        "body": "正式版发布",
                        "assets": [
                          {
                            "name": "companion-space-v1.0.0.apk",
                            "browser_download_url": "https://github.com/JosephTian876/companion_android/releases/download/v1.0.0/companion-space-v1.0.0.apk"
                          }
                        ]
                      }
                    ]
                    """.trimIndent(),
                ),
        )

        val stableResult = checker.checkLatestRelease("1.0.0-beta.1")
        assertTrue("Expected UpdateAvailable to 1.0.0 but got $stableResult", stableResult is AppUpdateCheckResult.UpdateAvailable)
        val stableUpdate = stableResult as AppUpdateCheckResult.UpdateAvailable
        assertEquals("1.0.0", stableUpdate.latestVersion)
        assertEquals("陪伴空间 v1.0.0 正式版", stableUpdate.releaseTitle)
        server.takeRequest()

        // 3. 1.0.0-beta.1 reports UpToDate when highest non-draft release is v1.0.0-beta.1
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "tag_name": "v1.0.0-beta.2",
                        "draft": true,
                        "prerelease": true,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.0.0-beta.2",
                        "assets": []
                      },
                      {
                        "tag_name": "v1.0.0-beta.1",
                        "draft": false,
                        "prerelease": true,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.0.0-beta.1",
                        "assets": []
                      }
                    ]
                    """.trimIndent(),
                ),
        )

        val upToDateResult = checker.checkLatestRelease("1.0.0-beta.1")
        assertTrue("Expected UpToDate but got $upToDateResult", upToDateResult is AppUpdateCheckResult.UpToDate)
        val upToDate = upToDateResult as AppUpdateCheckResult.UpToDate
        assertEquals("1.0.0-beta.1", upToDate.currentVersion)
        assertEquals("1.0.0-beta.1", upToDate.latestVersion)
        server.takeRequest()
    }

    @Test
    fun checkLatestRelease_stableVersionFallsBackToReleasesFeedWhenLatestIs404() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val endpoint = server.url("/repos/JosephTian876/companion_android/releases/latest").toString()
        val checker = AppUpdateChecker(okHttpClient, json, dispatcher, endpoint, timeoutSeconds = 3L)

        // When repo only has a beta prerelease, /releases/latest returns 404 -> fallback to /releases?per_page=5
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "tag_name": "v1.1.0-beta.1",
                        "name": "陪伴空间 v1.1.0-beta.1",
                        "draft": false,
                        "prerelease": true,
                        "html_url": "https://github.com/JosephTian876/companion_android/releases/tag/v1.1.0-beta.1",
                        "assets": []
                      }
                    ]
                    """.trimIndent(),
                ),
        )

        val result = checker.checkLatestRelease("1.0.0")
        assertTrue(result is AppUpdateCheckResult.NoPublishedRelease)
        val mixed = checker.parseReleasesListPayload(
            """[{"tag_name":"v2.0.0-beta.2"},{"tag_name":"v1.9.0","prerelease":true},{"tag_name":"v1.1.0"}]""",
            "1.0.0",
        )
        assertEquals("1.1.0", (mixed as AppUpdateCheckResult.UpdateAvailable).latestVersion)
        assertEquals("/repos/JosephTian876/companion_android/releases/latest", server.takeRequest().path)
        assertEquals("/repos/JosephTian876/companion_android/releases?per_page=5", server.takeRequest().path)
    }

    @Test
    fun checkLatestRelease_mapsServerFailureAndNetworkDisconnectToFriendlyNetworkError() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val endpoint = server.url("/repos/JosephTian876/companion_android/releases/latest").toString()
        val checker = AppUpdateChecker(okHttpClient, json, dispatcher, endpoint, timeoutSeconds = 2L)

        // 1. Server 503 error
        server.enqueue(MockResponse().setResponseCode(503).setBody("Service Unavailable"))
        val serverErr = checker.checkLatestRelease("1.2.3")
        assertTrue(serverErr is AppUpdateCheckResult.NetworkError)
        assertEquals(AboutMetadata.GITHUB_RELEASES_URL, (serverErr as AppUpdateCheckResult.NetworkError).releasesPageUrl)

        // 2. Sudden disconnect / IO error
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val ioErr = checker.checkLatestRelease("1.2.3")
        assertTrue(ioErr is AppUpdateCheckResult.NetworkError)
        assertEquals(AboutMetadata.GITHUB_RELEASES_URL, (ioErr as AppUpdateCheckResult.NetworkError).releasesPageUrl)
    }

    @Test
    fun aboutMetadataAndCopy_matchExpectedRepoEcosystemAndFormatting() {
        assertEquals("https://github.com/JosephTian876/companion_android", AboutMetadata.GITHUB_REPO_URL)
        assertEquals("https://github.com/JosephTian876/companion_android/releases", AboutMetadata.GITHUB_RELEASES_URL)
        assertEquals(
            "https://api.github.com/repos/JosephTian876/companion_android/releases/latest",
            AboutMetadata.GITHUB_LATEST_RELEASE_API_URL,
        )
        assertEquals(
            "https://api.github.com/repos/JosephTian876/companion_android/releases?per_page=5",
            AboutMetadata.GITHUB_RELEASES_LIST_API_URL,
        )
        assertEquals("MIT License", AboutMetadata.LICENSE_NAME)
        assertEquals("Gateway v2", AboutMetadata.GATEWAY_PROTOCOL)
        assertEquals(8L, AboutMetadata.UPDATE_TIMEOUT_SECONDS)

        val ecosystemNames = AboutMetadata.ECOSYSTEM_COMPONENTS.map { it.first }
        assertEquals(
            listOf("AstrBot", "我会永远陪着你", "我会牢牢记住你", "陪伴地图"),
            ecosystemNames,
        )
        val mapComponentDesc = AboutMetadata.ECOSYSTEM_COMPONENTS.first { it.first == "陪伴地图" }.second
        assertEquals("可选扩展：跨城天气、室内平面图与位置陪伴", mapComponentDesc)

        assertEquals(
            listOf(
                "Jetpack Compose",
                "Material 3",
                "Hilt",
                "OkHttp",
                "Coil",
                "CameraX",
                "ZXing",
                "Media3",
                "Glance",
                "Room",
            ),
            AboutMetadata.OPEN_SOURCE_LIBRARIES,
        )
        assertTrue(AboutMetadata.OPEN_SOURCE_LIBRARIES.contains("ZXing"))

        assertEquals("v1.2.3 (Build 105)", AboutCopy.formatVersionBadge("1.2.3", 105))
        assertEquals("v1.2.3-debug (Build 105)", AboutCopy.formatVersionBadge("1.2.3-debug", 105))
        assertEquals("v1.2.3", AboutCopy.formatSettingsVersionSubtitle("1.2.3-debug"))
        assertEquals("发现新版本 v1.2.4", AboutCopy.formatNewVersionTitle("v1.2.4"))
        assertEquals("当前已是最新版本", AboutCopy.UPDATE_UP_TO_DATE)
        assertEquals("暂时无法连接 GitHub，请检查网络或手动前往发布页查看", AboutCopy.UPDATE_NETWORK_ERROR)
        assertEquals("打开发布页", AboutCopy.UPDATE_OPEN_RELEASES)
        assertEquals("前往下载", AboutCopy.UPDATE_DOWNLOAD_CTA)
    }
}
