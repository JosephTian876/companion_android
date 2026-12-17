package com.companion.space.core.network

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Public metadata & open-source identity constants for Companion Space.
 * Strictly zero auth tokens, zero tracking identifiers, and zero personal endpoints.
 */
object AboutMetadata {
    const val APP_NAME = "陪伴空间"
    const val GITHUB_OWNER = "JosephTian876"
    const val GITHUB_REPO = "companion_android"
    const val GITHUB_REPO_URL = "https://github.com/JosephTian876/companion_android"
    const val GITHUB_RELEASES_URL = "https://github.com/JosephTian876/companion_android/releases"
    const val GITHUB_LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/JosephTian876/companion_android/releases/latest"
    const val GITHUB_RELEASES_LIST_API_URL =
        "https://api.github.com/repos/JosephTian876/companion_android/releases?per_page=5"
    const val UPDATE_ACCEPT_HEADER = "application/vnd.github+json"
    const val UPDATE_USER_AGENT = "CompanionSpace-Android"
    const val UPDATE_TIMEOUT_SECONDS = 8L
    const val LICENSE_NAME = "MIT License"
    const val GATEWAY_PROTOCOL = "Gateway v2"

    val ECOSYSTEM_COMPONENTS: List<Pair<String, String>> = listOf(
        "AstrBot" to "自托管智能体底座与多端插件生态",
        "我会永远陪着你" to "实时陪伴互动、通话与共处房间",
        "我会牢牢记住你" to "长期记忆沉淀与细腻日常理解",
        "陪伴地图" to "可选扩展：跨城天气、室内平面图与位置陪伴",
    )

    val OPEN_SOURCE_LIBRARIES: List<String> = listOf(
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
    )
}

data class GitHubReleaseAsset(
    val name: String,
    val browserDownloadUrl: String,
)

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)

        val thisHasPre = preRelease.isNotEmpty()
        val otherHasPre = other.preRelease.isNotEmpty()
        if (!thisHasPre && !otherHasPre) return 0
        if (!thisHasPre) return 1
        if (!otherHasPre) return -1

        val count = minOf(preRelease.size, other.preRelease.size)
        for (index in 0 until count) {
            val left = preRelease[index]
            val right = other.preRelease[index]
            if (left == right) continue
            val leftNum = left.toIntOrNull()
            val rightNum = right.toIntOrNull()
            return when {
                leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                leftNum != null -> -1
                rightNum != null -> 1
                else -> left.compareTo(right, ignoreCase = true)
            }
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }
}

sealed interface AppUpdateCheckResult {
    data class UpdateAvailable(
        val currentVersion: String,
        val latestVersion: String,
        val releaseTitle: String,
        val releaseNotesPreview: String,
        val downloadUrl: String,
        val releasePageUrl: String,
        val hasDirectApkAsset: Boolean,
    ) : AppUpdateCheckResult

    data class UpToDate(
        val currentVersion: String,
        val latestVersion: String,
        val releasePageUrl: String,
    ) : AppUpdateCheckResult

    data class NoPublishedRelease(
        val currentVersion: String,
        val releasesPageUrl: String = AboutMetadata.GITHUB_RELEASES_URL,
    ) : AppUpdateCheckResult

    data class NetworkError(
        val releasesPageUrl: String = AboutMetadata.GITHUB_RELEASES_URL,
    ) : AppUpdateCheckResult
}

/**
 * Privacy-first, unauthenticated GitHub Releases SemVer update checker.
 * Sends strictly `Accept` and `User-Agent` headers with an 8-second timeout and zero tracking.
 */
@Singleton
class AppUpdateChecker internal constructor(
    okHttpClient: OkHttpClient,
    private val json: Json,
    private val ioDispatcher: CoroutineDispatcher,
    private val endpointUrl: String,
    private val releasesListEndpointUrl: String = deriveReleasesListUrl(endpointUrl),
    private val timeoutSeconds: Long = AboutMetadata.UPDATE_TIMEOUT_SECONDS,
) {
    @Inject
    constructor(
        okHttpClient: OkHttpClient,
        json: Json,
    ) : this(
        okHttpClient = okHttpClient,
        json = json,
        ioDispatcher = Dispatchers.IO,
        endpointUrl = AboutMetadata.GITHUB_LATEST_RELEASE_API_URL,
        releasesListEndpointUrl = AboutMetadata.GITHUB_RELEASES_LIST_API_URL,
        timeoutSeconds = AboutMetadata.UPDATE_TIMEOUT_SECONDS,
    )

    private val updateHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun checkLatestRelease(currentVersionName: String): AppUpdateCheckResult =
        withContext(ioDispatcher) {
            val normalizedCurrent = normalizedDisplayVersion(currentVersionName)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)

            // Preview / pre-release builds (e.g. 1.0.0-beta.1) directly inspect the recent releases
            // feed so users seamlessly receive both newer beta/rc builds and the final stable release.
            if (isPreReleaseVersion(currentVersionName)) {
                return@withContext fetchHighestFromReleasesList(
                    currentVersionName = currentVersionName,
                    normalizedCurrent = normalizedCurrent,
                    deadline = deadline,
                )
            }

            val response = executeGet(endpointUrl, deadline)
                ?: return@withContext AppUpdateCheckResult.NetworkError()

            var fallbackToReleasesList = false
            val primaryResult: AppUpdateCheckResult? = response.use { httpResponse ->
                if (httpResponse.code == 404) {
                    fallbackToReleasesList = true
                    return@use null
                }
                if (!httpResponse.isSuccessful) {
                    return@use AppUpdateCheckResult.NetworkError()
                }
                val rawBody = try {
                    httpResponse.body?.string().orEmpty()
                } catch (_: IOException) {
                    return@use AppUpdateCheckResult.NetworkError()
                }
                if (rawBody.isBlank()) {
                    return@use AppUpdateCheckResult.NetworkError()
                }
                parseReleasePayload(
                    rawBody = rawBody,
                    currentVersionName = currentVersionName,
                )
            }

            if (fallbackToReleasesList) {
                fetchHighestFromReleasesList(
                    currentVersionName = currentVersionName,
                    normalizedCurrent = normalizedCurrent,
                    deadline = deadline,
                )
            } else {
                primaryResult ?: AppUpdateCheckResult.NetworkError()
            }
        }

    private suspend fun fetchHighestFromReleasesList(
        currentVersionName: String,
        normalizedCurrent: String,
        deadline: Long,
    ): AppUpdateCheckResult {
        val response = executeGet(releasesListEndpointUrl, deadline)
            ?: return AppUpdateCheckResult.NetworkError()

        return response.use { httpResponse ->
            if (httpResponse.code == 404) {
                return@use AppUpdateCheckResult.NoPublishedRelease(
                    currentVersion = normalizedCurrent,
                )
            }
            if (!httpResponse.isSuccessful) {
                return@use AppUpdateCheckResult.NetworkError()
            }
            val rawBody = try {
                httpResponse.body?.string().orEmpty()
            } catch (_: IOException) {
                return@use AppUpdateCheckResult.NetworkError()
            }
            if (rawBody.isBlank()) {
                return@use AppUpdateCheckResult.NetworkError()
            }
            parseReleasesListPayload(
                rawBody = rawBody,
                currentVersionName = currentVersionName,
            )
        }
    }

    private suspend fun executeGet(url: String, deadline: Long): Response? {
        if (System.nanoTime() >= deadline) return null
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", AboutMetadata.UPDATE_ACCEPT_HEADER)
            .header("User-Agent", AboutMetadata.UPDATE_USER_AGENT)
            .build()
        return try {
            val call = updateHttpClient.newCall(request)
            call.timeout().deadlineNanoTime(deadline)
            executeCancellable(call)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: IOException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseReleasePayload(
        rawBody: String,
        currentVersionName: String,
    ): AppUpdateCheckResult {
        val root = runCatching {
            json.parseToJsonElement(rawBody) as? JsonObject
        }.getOrNull() ?: return AppUpdateCheckResult.NetworkError()
        return parseReleaseObject(root, currentVersionName)
    }

    internal fun parseReleasesListPayload(
        rawBody: String,
        currentVersionName: String,
    ): AppUpdateCheckResult {
        val normalizedCurrent = normalizedDisplayVersion(currentVersionName)
        val array = runCatching {
            json.parseToJsonElement(rawBody) as? JsonArray
        }.getOrNull() ?: return AppUpdateCheckResult.NetworkError()

        val published = array.filterIsInstance<JsonObject>().filterNot { it.booleanValue("draft") }
        val releases = published.mapNotNull { obj ->
            val version = releaseVersion(obj.stringValue("tag_name")) ?: return@mapNotNull null
            obj to version
        }
        if (published.isNotEmpty() && releases.isEmpty()) return AppUpdateCheckResult.NetworkError()
        val allowPreview = isPreReleaseVersion(currentVersionName)
        val best = releases.filter { (entry, version) ->
            allowPreview || (!entry.booleanValue("prerelease") && version.preRelease.isEmpty())
        }.maxByOrNull { it.second }
            ?: return AppUpdateCheckResult.NoPublishedRelease(currentVersion = normalizedCurrent)
        return parseReleaseObject(best.first, currentVersionName)
    }

    private fun parseReleaseObject(
        root: JsonObject,
        currentVersionName: String,
    ): AppUpdateCheckResult {
        val tagName = root.stringValue("tag_name")
        if (tagName.isBlank()) {
            return AppUpdateCheckResult.NetworkError()
        }

        val remote = releaseVersion(tagName) ?: return AppUpdateCheckResult.NetworkError()
        val local = parseSemVer(currentVersionName) ?: return AppUpdateCheckResult.NetworkError()
        if (root.booleanValue("draft") || (local.preRelease.isEmpty() &&
                (remote.preRelease.isNotEmpty() || root.booleanValue("prerelease")))
        ) {
            return AppUpdateCheckResult.NoPublishedRelease(normalizedDisplayVersion(currentVersionName))
        }
        val comparison = local.compareTo(remote)

        val normalizedCurrent = normalizedDisplayVersion(currentVersionName)
        val normalizedRemote = normalizedDisplayVersion(tagName)
        val htmlUrl = root.stringValue("html_url")
        val releasePageUrl = htmlUrl.takeIf { it == AboutMetadata.GITHUB_RELEASES_URL + "/tag/" + tagName }
            ?: AboutMetadata.GITHUB_RELEASES_URL

        if (comparison >= 0) {
            return AppUpdateCheckResult.UpToDate(
                currentVersion = normalizedCurrent,
                latestVersion = normalizedRemote,
                releasePageUrl = releasePageUrl,
            )
        }

        val assets = parseAssets(root["assets"] as? JsonArray)
        val selectedApkUrl = selectPreferredApkAssetUrl(assets.filter {
            it.browserDownloadUrl.startsWith(AboutMetadata.GITHUB_RELEASES_URL + "/download/" + tagName + "/")
        })
        val downloadUrl = selectedApkUrl ?: releasePageUrl
        val releaseTitle = root.stringValue("name").ifBlank { "v$normalizedRemote" }
        val notesPreview = formatReleaseNotesPreview(root.stringValue("body"))

        return AppUpdateCheckResult.UpdateAvailable(
            currentVersion = normalizedCurrent,
            latestVersion = normalizedRemote,
            releaseTitle = releaseTitle,
            releaseNotesPreview = notesPreview,
            downloadUrl = downloadUrl,
            releasePageUrl = releasePageUrl,
            hasDirectApkAsset = selectedApkUrl != null,
        )
    }

    private suspend fun executeCancellable(call: Call): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.failure(e))
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (continuation.isActive) {
                            continuation.resume(response)
                        } else {
                            response.close()
                        }
                    }
                },
            )
        }

    private fun parseAssets(assetsArray: JsonArray?): List<GitHubReleaseAsset> {
        if (assetsArray == null) return emptyList()
        return assetsArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.stringValue("name")
            val downloadUrl = obj.stringValue("browser_download_url")
            if (downloadUrl.isBlank()) null else GitHubReleaseAsset(name = name, browserDownloadUrl = downloadUrl)
        }
    }

    private fun JsonObject.stringValue(key: String): String {
        val primitive = this[key] as? JsonPrimitive ?: return ""
        return primitive.contentOrNull?.trim().orEmpty()
    }

    private fun JsonObject.booleanValue(key: String): Boolean {
        val primitive = this[key] as? JsonPrimitive ?: return false
        return primitive.booleanOrNull ?: primitive.contentOrNull.equals("true", ignoreCase = true)
    }

    companion object {
        private const val DEFAULT_RELEASE_NOTES_FALLBACK = "包含最新体验优化与问题修复，欢迎前往下载更新。"
        private val DEBUG_SUFFIX_REGEX = Regex("(?i)-debug$")
        private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
        private val MARKDOWN_HEADING_REGEX = Regex("^#{1,6}\\s+")
        private val MARKDOWN_BULLET_REGEX = Regex("^[*+-]\\s+")

        /**
         * Derives the GitHub Releases list endpoint (`.../releases?per_page=5`) from a `/releases/latest` URL.
         */
        internal fun deriveReleasesListUrl(latestEndpointUrl: String): String {
            val clean = latestEndpointUrl.trim()
            return when {
                clean.endsWith("/releases/latest", ignoreCase = true) ->
                    clean.dropLast("/latest".length) + "?per_page=5"
                clean.contains("/releases/latest?", ignoreCase = true) ->
                    clean.replace("/releases/latest?", "/releases?per_page=5&", ignoreCase = true)
                else -> AboutMetadata.GITHUB_RELEASES_LIST_API_URL
            }
        }

        /**
         * Returns `true` when [rawVersion] carries a SemVer pre-release identifier (e.g. `-beta.1`,
         * `-rc.1`, `-alpha.1`), ignoring build metadata (`+...`) and the local `-debug` suffix.
         */
        fun isPreReleaseVersion(rawVersion: String): Boolean =
            parseSemVer(rawVersion)?.preRelease?.isNotEmpty() == true

        /**
         * Strips leading `v`/`V` and trailing `-debug` suffix for clean display
         * (e.g. `1.0.0-beta.1-debug` -> `1.0.0-beta.1`).
         */
        fun normalizedDisplayVersion(rawVersion: String): String {
            var cleaned = rawVersion.trim()
            if (cleaned.startsWith("v", ignoreCase = true)) {
                cleaned = cleaned.substring(1).trim()
            }
            cleaned = cleaned.substringBefore('+').trim()
            cleaned = DEBUG_SUFFIX_REGEX.replace(cleaned, "").trim()
            return cleaned
        }

        /**
         * Parses a SemVer string after stripping leading `v`/`V`, `+build` metadata, and `-debug` suffix.
         */
        fun parseSemVer(rawVersion: String): SemVer? {
            val cleaned = normalizedDisplayVersion(rawVersion)
            if (cleaned.isBlank()) return null

            val dashIndex = cleaned.indexOf('-')
            val corePart = if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned
            val preReleasePart = if (dashIndex >= 0) cleaned.substring(dashIndex + 1).trim() else ""

            val numericParts = corePart.split('.')
            if (numericParts.isEmpty() || numericParts.size > 3) return null
            val numbers = numericParts.map { segment ->
                if (segment.isEmpty() || !segment.all { it.isDigit() }) return null
                segment.toIntOrNull() ?: return null
            }

            val preIds = if (preReleasePart.isNotEmpty()) {
                preReleasePart.split('.').map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                emptyList()
            }

            return SemVer(
                major = numbers.getOrElse(0) { 0 },
                minor = numbers.getOrElse(1) { 0 },
                patch = numbers.getOrElse(2) { 0 },
                preRelease = preIds,
            )
        }

        /**
         * Compares [localVersion] against [remoteVersion]:
         * - `< 0` when [remoteVersion] is newer than [localVersion]
         * - `0` when equal (e.g. `1.0.0-debug` vs `v1.0.0`)
         * - `> 0` when [localVersion] is ahead of [remoteVersion]
         * - `null` when either version cannot be parsed
         */
        fun compareSemVer(localVersion: String, remoteVersion: String): Int? {
            val local = parseSemVer(localVersion) ?: return null
            val remote = releaseVersion(remoteVersion) ?: return null
            return local.compareTo(remote)
        }

        fun isRemoteNewer(localVersion: String, remoteVersion: String): Boolean {
            val cmp = compareSemVer(localVersion, remoteVersion) ?: return false
            return cmp < 0
        }

        /**
         * Selects the best download URL for a GitHub release:
         * 1. Prefers an `.apk` asset's `browser_download_url` (prioritizing non-debug/release APKs)
         * 2. Falls back to [htmlUrl] if valid HTTPS
         * 3. Falls back to [AboutMetadata.GITHUB_RELEASES_URL]
         */
        private val releaseTag = Regex(
            """[vV]?(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-(?:alpha|beta|rc)(?:\.\d+)?)?(?:\+[0-9A-Za-z.-]+)?""",
        )

        private fun releaseVersion(tag: String): SemVer? =
            if (releaseTag.matches(tag)) parseSemVer(tag) else null

        fun selectDownloadUrl(
            assets: List<GitHubReleaseAsset>,
            htmlUrl: String?,
        ): String {
            selectPreferredApkAssetUrl(assets)?.let { return it }
            val prefix = AboutMetadata.GITHUB_RELEASES_URL + "/tag/"
            val safeHtml = htmlUrl?.trim()?.takeIf { it.startsWith(prefix) && releaseTag.matches(it.removePrefix(prefix)) }
            return safeHtml ?: AboutMetadata.GITHUB_RELEASES_URL
        }

        fun selectPreferredApkAssetUrl(assets: List<GitHubReleaseAsset>): String? {
            val prefix = AboutMetadata.GITHUB_RELEASES_URL + "/download/"
            return assets.firstOrNull { asset ->
                val url = asset.browserDownloadUrl
                val path = url.removePrefix(prefix).split('/')
                url.startsWith(prefix) && path.size == 2 && releaseTag.matches(path.first()) &&
                    isReleaseApk(asset.name) && isReleaseApk(path.last())
            }?.browserDownloadUrl
        }

        private fun isReleaseApk(name: String): Boolean =
            name.matches(Regex("""[a-zA-Z0-9+._-]+\.apk""", RegexOption.IGNORE_CASE)) &&
                !name.contains("debug", true) && !name.contains("unsigned", true) &&
                (name.contains("release", true) || name.startsWith("companion-space-", true))

        fun isSafeHttpsUrl(url: String?): Boolean = runCatching {
            val uri = java.net.URI(url?.trim().orEmpty())
            uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.port in setOf(-1, 443)
        }.getOrDefault(false)

        fun formatReleaseNotesPreview(
            rawBody: String?,
            maxLines: Int = 8,
            maxChars: Int = 420,
        ): String {
            val normalized = rawBody
                .orEmpty()
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .trim()
            if (normalized.isBlank()) return DEFAULT_RELEASE_NOTES_FALLBACK

            val cleanedLines = mutableListOf<String>()
            var lastWasBlank = false
            for (rawLine in normalized.lines()) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) {
                    if (cleanedLines.isNotEmpty() && !lastWasBlank) {
                        cleanedLines += ""
                        lastWasBlank = true
                    }
                    continue
                }
                if (trimmed == "---" || trimmed == "***") continue
                var line = MARKDOWN_HEADING_REGEX.replace(trimmed, "")
                line = MARKDOWN_BULLET_REGEX.replace(line, "• ")
                line = MARKDOWN_LINK_REGEX.replace(line, "$1")
                line = line.replace("**", "").replace("__", "").replace("`", "")
                if (line.isNotBlank()) {
                    cleanedLines += line.trim()
                    lastWasBlank = false
                }
            }

            if (cleanedLines.isEmpty()) return DEFAULT_RELEASE_NOTES_FALLBACK

            val limitedLines = cleanedLines.take(maxLines)
            var joined = limitedLines.joinToString("\n").trim()
            val truncatedByLines = cleanedLines.size > maxLines
            if (joined.length > maxChars) {
                joined = joined.take(maxChars).trimEnd() + "…"
            } else if (truncatedByLines) {
                joined = "$joined\n…"
            }
            return joined.ifBlank { DEFAULT_RELEASE_NOTES_FALLBACK }
        }
    }
}
