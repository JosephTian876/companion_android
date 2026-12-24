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
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.ceil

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
    const val OFFICIAL_SOURCE_LABEL = "GitHub 官方"
    const val MIRROR_SOURCE_LABEL = "镜像加速源"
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

    val GEOSPATIAL_ATTRIBUTIONS: List<Pair<String, String>> = listOf(
        "OpenStreetMap & Nominatim" to "ODbL 1.0 · © OpenStreetMap contributors",
        "Esri World Imagery / Street Map" to "Tiles © Esri",
    )
}

data class GitHubReleaseAsset(
    val name: String,
    val browserDownloadUrl: String,
    val digest: String? = null,
)

/**
 * Configurable metadata & download mirror source for resilient GitHub Release checks.
 * Official GitHub release URLs are still strictly validated before exposing APK downloads.
 */
data class UpdateSourceEndpoint(
    val label: String,
    val latestReleaseUrl: String,
    val releasesListUrl: String = AppUpdateChecker.deriveReleasesListUrl(latestReleaseUrl),
    val downloadMirrorPrefix: String? = null,
    val isOfficial: Boolean = downloadMirrorPrefix == null && label == AboutMetadata.OFFICIAL_SOURCE_LABEL,
)

data class ApkSha256VerificationResult(
    val matched: Boolean,
    val expectedSha256: String,
    val actualSha256: String,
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
        val apkAssetName: String = "",
        val expectedSha256: String? = null,
        val checksumsAssetUrl: String? = null,
        val sourceLabel: String = AboutMetadata.OFFICIAL_SOURCE_LABEL,
        val mirrorDownloadUrl: String? = null,
    ) : AppUpdateCheckResult

    data class UpToDate(
        val currentVersion: String,
        val latestVersion: String,
        val releasePageUrl: String,
        val sourceLabel: String = AboutMetadata.OFFICIAL_SOURCE_LABEL,
    ) : AppUpdateCheckResult

    data class NoPublishedRelease(
        val currentVersion: String,
        val releasesPageUrl: String = AboutMetadata.GITHUB_RELEASES_URL,
        val sourceLabel: String = AboutMetadata.OFFICIAL_SOURCE_LABEL,
    ) : AppUpdateCheckResult

    data class NetworkError(
        val releasesPageUrl: String = AboutMetadata.GITHUB_RELEASES_URL,
        val isRateLimited: Boolean = false,
        val retryAfterMinutes: Int? = null,
        val userMessage: String = AppUpdateChecker.formatNetworkErrorMessage(
            isRateLimited = isRateLimited,
            retryAfterMinutes = retryAfterMinutes,
        ),
        val triedSources: List<String> = emptyList(),
    ) : AppUpdateCheckResult
}

/**
 * Privacy-first, unauthenticated GitHub Releases SemVer update checker with optional
 * HTTPS mirror/proxy fallback, friendly rate-limit guidance, and APK SHA-256 verification.
 * Sends strictly `Accept` and `User-Agent` headers with zero tracking.
 */
@Singleton
class AppUpdateChecker internal constructor(
    okHttpClient: OkHttpClient,
    private val json: Json,
    private val ioDispatcher: CoroutineDispatcher,
    private val endpointUrl: String,
    private val releasesListEndpointUrl: String = deriveReleasesListUrl(endpointUrl),
    private val timeoutSeconds: Long = AboutMetadata.UPDATE_TIMEOUT_SECONDS,
    private val fallbackSources: List<UpdateSourceEndpoint> = emptyList(),
    private val autoFetchChecksumsAsset: Boolean = false,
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
        fallbackSources = emptyList(),
        autoFetchChecksumsAsset = true,
    )

    private val updateHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun checkLatestRelease(
        currentVersionName: String,
        customMirrorBaseUrl: String? = null,
    ): AppUpdateCheckResult = withContext(ioDispatcher) {
        val normalizedCurrent = normalizedDisplayVersion(currentVersionName)
        val normalizedCustomMirror = normalizeSafeMirrorPrefix(customMirrorBaseUrl)
        val primarySource = UpdateSourceEndpoint(
            label = AboutMetadata.OFFICIAL_SOURCE_LABEL,
            latestReleaseUrl = endpointUrl,
            releasesListUrl = releasesListEndpointUrl,
            downloadMirrorPrefix = null,
            isOfficial = true,
        )
        val candidateSources = buildList {
            add(primarySource)
            addAll(fallbackSources)
            buildMirrorSource(normalizedCustomMirror)?.let { mirror ->
                if (none { it.latestReleaseUrl == mirror.latestReleaseUrl }) {
                    add(mirror)
                }
            }
        }

        val totalBudgetSec = timeoutSeconds * candidateSources.size.coerceAtLeast(1).coerceAtMost(2)
        val totalDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(totalBudgetSec)
        val triedLabels = mutableListOf<String>()
        var lastError: AppUpdateCheckResult.NetworkError? = null

        for ((index, source) in candidateSources.withIndex()) {
            if (System.nanoTime() >= totalDeadline) break
            triedLabels += source.label
            val remainingSources = (candidateSources.size - index).coerceAtLeast(1)
            val remainingNanos = (totalDeadline - System.nanoTime()).coerceAtLeast(0L)
            val perSourceDeadline = System.nanoTime() + minOf(
                TimeUnit.SECONDS.toNanos(timeoutSeconds),
                (remainingNanos / remainingSources).coerceAtLeast(TimeUnit.SECONDS.toNanos(1L)),
            )

            val effectiveDownloadMirrorPrefix = source.downloadMirrorPrefix ?: normalizedCustomMirror
            val outcome = checkAgainstSource(
                source = source,
                currentVersionName = currentVersionName,
                normalizedCurrent = normalizedCurrent,
                deadline = minOf(totalDeadline, perSourceDeadline),
                downloadMirrorPrefixOverride = effectiveDownloadMirrorPrefix,
            )
            when (outcome) {
                is AppUpdateCheckResult.UpdateAvailable -> {
                    val enriched = enrichChecksumsIfNeeded(
                        update = outcome,
                        source = source,
                        deadline = totalDeadline,
                        fallbackMirrorPrefix = normalizedCustomMirror,
                    )
                    return@withContext enriched
                }
                is AppUpdateCheckResult.UpToDate,
                is AppUpdateCheckResult.NoPublishedRelease,
                -> return@withContext outcome
                is AppUpdateCheckResult.NetworkError -> {
                    // Prefer preserving rate-limit telemetry if any source hit GitHub rate limit
                    lastError = if (lastError?.isRateLimited == true && !outcome.isRateLimited) {
                        lastError.copy(triedSources = triedLabels.toList())
                    } else {
                        outcome.copy(triedSources = triedLabels.toList())
                    }
                }
            }
        }

        lastError ?: AppUpdateCheckResult.NetworkError(triedSources = triedLabels.toList())
    }

    /**
     * Fetches a release's `SHA256SUMS.txt` asset and extracts the 64-hex SHA-256 digest matching [assetName].
     * Strictly bounded in payload size and never attaches credentials.
     */
    suspend fun fetchExpectedSha256FromChecksums(
        checksumsUrl: String,
        assetName: String,
        customMirrorBaseUrl: String? = null,
    ): String? = withContext(ioDispatcher) {
        val cleanUrl = checksumsUrl.trim()
        if (cleanUrl.isBlank()) return@withContext null
        val targetUrl = buildMirroredUrl(cleanUrl, customMirrorBaseUrl) ?: cleanUrl
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(minOf(timeoutSeconds, 5L))
        fetchSha256FromUrl(targetUrl, assetName, deadline)
    }

    private suspend fun enrichChecksumsIfNeeded(
        update: AppUpdateCheckResult.UpdateAvailable,
        source: UpdateSourceEndpoint,
        deadline: Long,
        fallbackMirrorPrefix: String? = null,
    ): AppUpdateCheckResult.UpdateAvailable {
        if (!autoFetchChecksumsAsset || !update.expectedSha256.isNullOrBlank()) return update
        val checksumsUrl = update.checksumsAssetUrl?.takeIf { it.isNotBlank() } ?: return update
        val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        if (remainingMs < 350L) return update

        val candidateUrls = buildList {
            val sourceMirrored = source.downloadMirrorPrefix?.let { buildMirroredUrl(checksumsUrl, it) }
            val customMirrored = fallbackMirrorPrefix?.let { buildMirroredUrl(checksumsUrl, it) }
            if (sourceMirrored != null) {
                add(sourceMirrored)
                add(checksumsUrl)
            } else {
                add(checksumsUrl)
                if (customMirrored != null) add(customMirrored)
            }
        }.distinct()

        var sha256: String? = null
        for (url in candidateUrls) {
            sha256 = fetchSha256FromUrl(
                url = url,
                assetName = update.apkAssetName,
                deadline = deadline,
            )
            if (!sha256.isNullOrBlank()) break
        }
        return if (!sha256.isNullOrBlank()) update.copy(expectedSha256 = sha256) else update
    }

    private suspend fun fetchSha256FromUrl(
        url: String,
        assetName: String,
        deadline: Long,
    ): String? {
        val response = executeGet(url, deadline, acceptHeader = "text/plain") ?: return null
        return response.use { resp ->
            if (!resp.isSuccessful) return@use null
            val raw = runCatching { resp.body?.string().orEmpty().take(MAX_CHECKSUM_BYTES) }.getOrDefault("")
            parseSha256ForAsset(raw, assetName)
        }
    }

    private suspend fun checkAgainstSource(
        source: UpdateSourceEndpoint,
        currentVersionName: String,
        normalizedCurrent: String,
        deadline: Long,
        downloadMirrorPrefixOverride: String? = source.downloadMirrorPrefix,
    ): AppUpdateCheckResult {
        // Preview / pre-release builds (e.g. 1.0.0-beta.1) directly inspect the recent releases
        // feed so users seamlessly receive both newer beta/rc builds and the final stable release.
        if (isPreReleaseVersion(currentVersionName)) {
            return fetchHighestFromReleasesList(
                source = source,
                currentVersionName = currentVersionName,
                normalizedCurrent = normalizedCurrent,
                deadline = deadline,
                downloadMirrorPrefixOverride = downloadMirrorPrefixOverride,
            )
        }

        val response = executeGet(source.latestReleaseUrl, deadline)
            ?: return AppUpdateCheckResult.NetworkError(triedSources = listOf(source.label))

        var fallbackToReleasesList = false
        val primaryResult: AppUpdateCheckResult? = response.use { httpResponse ->
            if (httpResponse.code == 404) {
                fallbackToReleasesList = true
                return@use null
            }
            val rawBody = try {
                httpResponse.body?.string().orEmpty()
            } catch (_: IOException) {
                return@use AppUpdateCheckResult.NetworkError(triedSources = listOf(source.label))
            }
            if (!httpResponse.isSuccessful) {
                return@use buildHttpErrorResult(httpResponse, rawBody, source.label)
            }
            if (rawBody.isBlank()) {
                return@use AppUpdateCheckResult.NetworkError(triedSources = listOf(source.label))
            }
            parseReleasePayload(
                rawBody = rawBody,
                currentVersionName = currentVersionName,
                sourceLabel = source.label,
                downloadMirrorPrefix = downloadMirrorPrefixOverride,
            )
        }

        return if (fallbackToReleasesList) {
            fetchHighestFromReleasesList(
                source = source,
                currentVersionName = currentVersionName,
                normalizedCurrent = normalizedCurrent,
                deadline = deadline,
                downloadMirrorPrefixOverride = downloadMirrorPrefixOverride,
            )
        } else {
            primaryResult ?: AppUpdateCheckResult.NetworkError(triedSources = listOf(source.label))
        }
    }

    private suspend fun fetchHighestFromReleasesList(
        source: UpdateSourceEndpoint,
        currentVersionName: String,
        normalizedCurrent: String,
        deadline: Long,
        downloadMirrorPrefixOverride: String? = source.downloadMirrorPrefix,
    ): AppUpdateCheckResult {
        val response = executeGet(source.releasesListUrl, deadline)
            ?: return AppUpdateCheckResult.NetworkError(triedSources = listOf(source.label))

        return response.use { httpResponse ->
            if (httpResponse.code == 404) {
                return@use if (source.isOfficial) {
                    AppUpdateCheckResult.NoPublishedRelease(
                        currentVersion = normalizedCurrent,
                        sourceLabel = source.label,
                    )
                } else {
                    AppUpdateCheckResult.NetworkError(
                        releasesPageUrl = AboutMetadata.GITHUB_RELEASES_URL,
                        userMessage = formatNetworkErrorMessage(isRateLimited = false),
                        triedSources = listOf(source.label),
                    )
                }
            }
            val rawBody = try {
                httpResponse.body?.string().orEmpty()
            } catch (_: IOException) {
                return@use AppUpdateCheckResult.NetworkError(triedSources = listOf(source.label))
            }
            if (!httpResponse.isSuccessful) {
                return@use buildHttpErrorResult(httpResponse, rawBody, source.label)
            }
            if (rawBody.isBlank()) {
                return@use AppUpdateCheckResult.NetworkError(triedSources = listOf(source.label))
            }
            parseReleasesListPayload(
                rawBody = rawBody,
                currentVersionName = currentVersionName,
                sourceLabel = source.label,
                downloadMirrorPrefix = downloadMirrorPrefixOverride,
            )
        }
    }

    private fun buildHttpErrorResult(
        response: Response,
        rawBody: String,
        sourceLabel: String,
    ): AppUpdateCheckResult.NetworkError {
        val remaining = response.header("X-RateLimit-Remaining")?.trim()
        val rateLimited = response.code == 429 ||
            (response.code == 403 && (remaining == "0" || rawBody.contains("rate limit", ignoreCase = true)))
        val retryMinutes = if (rateLimited) {
            parseRetryAfterMinutes(
                retryAfterHeader = response.header("Retry-After"),
                rateLimitResetHeader = response.header("X-RateLimit-Reset"),
            )
        } else {
            null
        }
        return AppUpdateCheckResult.NetworkError(
            releasesPageUrl = AboutMetadata.GITHUB_RELEASES_URL,
            isRateLimited = rateLimited,
            retryAfterMinutes = retryMinutes,
            userMessage = formatNetworkErrorMessage(
                isRateLimited = rateLimited,
                retryAfterMinutes = retryMinutes,
            ),
            triedSources = listOf(sourceLabel),
        )
    }

    private suspend fun executeGet(
        url: String,
        deadline: Long,
        acceptHeader: String = AboutMetadata.UPDATE_ACCEPT_HEADER,
    ): Response? {
        if (System.nanoTime() >= deadline) return null
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", acceptHeader)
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
        sourceLabel: String = AboutMetadata.OFFICIAL_SOURCE_LABEL,
        downloadMirrorPrefix: String? = null,
    ): AppUpdateCheckResult {
        val root = runCatching {
            json.parseToJsonElement(rawBody) as? JsonObject
        }.getOrNull() ?: return AppUpdateCheckResult.NetworkError()
        return parseReleaseObject(root, currentVersionName, sourceLabel, downloadMirrorPrefix)
    }

    internal fun parseReleasesListPayload(
        rawBody: String,
        currentVersionName: String,
        sourceLabel: String = AboutMetadata.OFFICIAL_SOURCE_LABEL,
        downloadMirrorPrefix: String? = null,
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
            ?: return AppUpdateCheckResult.NoPublishedRelease(
                currentVersion = normalizedCurrent,
                sourceLabel = sourceLabel,
            )
        return parseReleaseObject(best.first, currentVersionName, sourceLabel, downloadMirrorPrefix)
    }

    private fun parseReleaseObject(
        root: JsonObject,
        currentVersionName: String,
        sourceLabel: String,
        downloadMirrorPrefix: String?,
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
            return AppUpdateCheckResult.NoPublishedRelease(
                currentVersion = normalizedDisplayVersion(currentVersionName),
                sourceLabel = sourceLabel,
            )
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
                sourceLabel = sourceLabel,
            )
        }

        val assets = parseAssets(root["assets"] as? JsonArray)
        val tagAssetPrefix = AboutMetadata.GITHUB_RELEASES_URL + "/download/" + tagName + "/"
        val officialTagAssets = assets.filter { it.browserDownloadUrl.startsWith(tagAssetPrefix) }
        val selectedApkAsset = selectPreferredApkAsset(officialTagAssets)
        val selectedApkUrl = selectedApkAsset?.browserDownloadUrl
        val checksumsAssetUrl = selectChecksumsAssetUrl(officialTagAssets)
        val rawBodyText = root.stringValue("body")

        val expectedSha256 = parseSha256FromDigest(selectedApkAsset?.digest)
            ?: parseSha256ForAsset(rawBodyText, selectedApkAsset?.name)

        val downloadUrl = selectedApkUrl ?: releasePageUrl
        val mirrorDownloadUrl = if (selectedApkUrl != null && !downloadMirrorPrefix.isNullOrBlank()) {
            buildMirroredUrl(selectedApkUrl, downloadMirrorPrefix)
        } else {
            null
        }
        val releaseTitle = root.stringValue("name").ifBlank { "v$normalizedRemote" }
        val notesPreview = formatReleaseNotesPreview(rawBodyText)

        return AppUpdateCheckResult.UpdateAvailable(
            currentVersion = normalizedCurrent,
            latestVersion = normalizedRemote,
            releaseTitle = releaseTitle,
            releaseNotesPreview = notesPreview,
            downloadUrl = downloadUrl,
            releasePageUrl = releasePageUrl,
            hasDirectApkAsset = selectedApkUrl != null,
            apkAssetName = selectedApkAsset?.name.orEmpty(),
            expectedSha256 = expectedSha256,
            checksumsAssetUrl = checksumsAssetUrl,
            sourceLabel = sourceLabel,
            mirrorDownloadUrl = mirrorDownloadUrl,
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
            val digest = obj.stringValue("digest").takeIf { it.isNotBlank() }
            if (downloadUrl.isBlank()) null else GitHubReleaseAsset(
                name = name,
                browserDownloadUrl = downloadUrl,
                digest = digest,
            )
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
        private const val MAX_CHECKSUM_BYTES = 128 * 1024
        private val DEBUG_SUFFIX_REGEX = Regex("(?i)-debug$")
        private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
        private val MARKDOWN_HEADING_REGEX = Regex("^#{1,6}\\s+")
        private val MARKDOWN_BULLET_REGEX = Regex("^[*+-]\\s+")
        private val SHA256_HEX_REGEX = Regex("^[a-fA-F0-9]{64}$")
        private val SHA256_LINE_REGEX = Regex("""(?i)\b([a-f0-9]{64})\b(?:\s+\*?([^\s`<>]+))?""")
        private val SHA256_LABELED_REGEX = Regex("""(?i)sha[-_ ]?256\s*[:=：]\s*`?([a-f0-9]{64})`?""")

        fun formatNetworkErrorMessage(
            isRateLimited: Boolean,
            retryAfterMinutes: Int? = null,
        ): String = when {
            isRateLimited && retryAfterMinutes != null && retryAfterMinutes > 0 ->
                "GitHub 匿名查询频率已达上限（约 $retryAfterMinutes 分钟后恢复），可填写镜像加速源重试或直接前往发布页下载。"
            isRateLimited ->
                "GitHub 匿名查询触发限流，建议稍后再试、填写镜像加速源检查，或直接前往发布页下载。"
            else ->
                "暂时无法连接 GitHub，请检查网络、配置可选镜像加速源重试，或手动前往发布页查看。"
        }

        internal fun parseRetryAfterMinutes(
            retryAfterHeader: String?,
            rateLimitResetHeader: String?,
            nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        ): Int? {
            retryAfterHeader?.trim()?.toLongOrNull()?.takeIf { it > 0L }?.let { seconds ->
                return ceil(seconds / 60.0).toInt().coerceIn(1, 120)
            }
            rateLimitResetHeader?.trim()?.toLongOrNull()?.let { resetEpoch ->
                val delta = resetEpoch - nowEpochSeconds
                if (delta > 0L) {
                    return ceil(delta / 60.0).toInt().coerceIn(1, 120)
                }
            }
            return null
        }

        /**
         * Builds a validated HTTPS mirror/proxy [UpdateSourceEndpoint] from a user-supplied base URL
         * (e.g. `https://ghproxy.example.com`). Rejects non-HTTPS, credentials, or malformed URLs.
         */
        fun buildMirrorSource(
            rawMirrorBaseUrl: String?,
            label: String = AboutMetadata.MIRROR_SOURCE_LABEL,
        ): UpdateSourceEndpoint? {
            val cleanPrefix = normalizeSafeMirrorPrefix(rawMirrorBaseUrl) ?: return null
            val latestUrl = "$cleanPrefix/${AboutMetadata.GITHUB_LATEST_RELEASE_API_URL}"
            val listUrl = "$cleanPrefix/${AboutMetadata.GITHUB_RELEASES_LIST_API_URL}"
            return UpdateSourceEndpoint(
                label = label,
                latestReleaseUrl = latestUrl,
                releasesListUrl = listUrl,
                downloadMirrorPrefix = cleanPrefix,
                isOfficial = false,
            )
        }

        fun buildMirroredUrl(targetHttpsUrl: String, rawMirrorBaseUrl: String?): String? {
            val cleanPrefix = normalizeSafeMirrorPrefix(rawMirrorBaseUrl) ?: return null
            val cleanTarget = targetHttpsUrl.trim()
            if (!isSafeHttpsUrl(cleanTarget)) return null
            return "$cleanPrefix/$cleanTarget"
        }

        fun normalizeSafeMirrorPrefix(rawMirrorBaseUrl: String?): String? {
            val clean = rawMirrorBaseUrl?.trim()?.trimEnd('/') ?: return null
            if (clean.isBlank() || !isSafeHttpsUrl(clean)) return null
            return clean
        }

        /**
         * Extracts a normalized lowercase 64-hex SHA-256 digest from a GitHub asset `digest` field
         * (e.g. `sha256:abcdef...`).
         */
        fun parseSha256FromDigest(rawDigest: String?): String? {
            val clean = rawDigest?.trim().orEmpty()
            if (clean.isBlank()) return null
            val hex = clean.removePrefix("sha256:").removePrefix("SHA256:").trim()
            return hex.takeIf { SHA256_HEX_REGEX.matches(it) }?.lowercase(Locale.ROOT)
        }

        /**
         * Parses a 64-hex SHA-256 digest matching [assetName] from `SHA256SUMS.txt` or release notes.
         * Falls back to a labeled `SHA-256: <hex>` line when no per-file table is present.
         */
        fun parseSha256ForAsset(checksumText: String?, assetName: String? = null): String? {
            val text = checksumText?.trim().orEmpty()
            if (text.isBlank()) return null
            val targetName = assetName?.trim()?.lowercase(Locale.ROOT).orEmpty()

            var firstApkDigest: String? = null
            var singleUnnamedDigest: String? = null
            var digestCount = 0
            var hasNamedFileEntries = false

            for (rawLine in text.lineSequence()) {
                val line = rawLine.trim()
                if (line.isBlank()) continue
                val match = SHA256_LINE_REGEX.find(line) ?: continue
                val hex = match.groupValues[1].lowercase(Locale.ROOT)
                val fileToken = match.groupValues.getOrNull(2).orEmpty().trim().substringAfterLast('/').lowercase(Locale.ROOT)
                digestCount++
                if (fileToken.isNotEmpty()) {
                    hasNamedFileEntries = true
                }
                if (targetName.isNotEmpty() && fileToken == targetName) {
                    return hex
                }
                if (fileToken.endsWith(".apk") && firstApkDigest == null) {
                    firstApkDigest = hex
                }
                if (singleUnnamedDigest == null) {
                    singleUnnamedDigest = hex
                }
            }

            // When a specific assetName was requested against a multi-asset checksum table, never
            // borrow an unrelated APK's digest (which would falsely reject the real package).
            if (targetName.isNotEmpty()) {
                if (hasNamedFileEntries) return null
                SHA256_LABELED_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { labeled ->
                    return labeled.lowercase(Locale.ROOT)
                }
                return null
            }

            if (firstApkDigest != null) return firstApkDigest

            SHA256_LABELED_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { labeled ->
                return labeled.lowercase(Locale.ROOT)
            }
            return singleUnnamedDigest.takeIf { digestCount == 1 }
        }

        fun computeSha256Hex(stream: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                digest.update(buffer, 0, read)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun computeFileSha256(file: File): String? = runCatching {
            if (!file.isFile) return null
            file.inputStream().use(::computeSha256Hex)
        }.getOrNull()

        fun verifyApkSha256(
            stream: InputStream,
            expectedSha256: String,
        ): ApkSha256VerificationResult? {
            val normalizedExpected = parseSha256FromDigest(expectedSha256) ?: return null
            val actual = computeSha256Hex(stream)
            return ApkSha256VerificationResult(
                matched = actual.equals(normalizedExpected, ignoreCase = true),
                expectedSha256 = normalizedExpected,
                actualSha256 = actual,
            )
        }

        fun verifyApkSha256(
            file: File,
            expectedSha256: String,
        ): ApkSha256VerificationResult? {
            val normalizedExpected = parseSha256FromDigest(expectedSha256) ?: return null
            val actual = computeFileSha256(file) ?: return null
            return ApkSha256VerificationResult(
                matched = actual.equals(normalizedExpected, ignoreCase = true),
                expectedSha256 = normalizedExpected,
                actualSha256 = actual,
            )
        }

        fun formatShortSha256(hex: String): String {
            val clean = hex.trim().lowercase(Locale.ROOT)
            return if (clean.length >= 20) "${clean.take(10)}…${clean.takeLast(8)}" else clean
        }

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

        fun selectPreferredApkAssetUrl(assets: List<GitHubReleaseAsset>): String? =
            selectPreferredApkAsset(assets)?.browserDownloadUrl

        internal fun selectPreferredApkAsset(assets: List<GitHubReleaseAsset>): GitHubReleaseAsset? {
            val prefix = AboutMetadata.GITHUB_RELEASES_URL + "/download/"
            return assets.firstOrNull { asset ->
                val url = asset.browserDownloadUrl
                val path = url.removePrefix(prefix).split('/')
                url.startsWith(prefix) && path.size == 2 && releaseTag.matches(path.first()) &&
                    isReleaseApk(asset.name) && isReleaseApk(path.last())
            }
        }

        internal fun selectChecksumsAssetUrl(assets: List<GitHubReleaseAsset>): String? {
            val prefix = AboutMetadata.GITHUB_RELEASES_URL + "/download/"
            return assets.firstOrNull { asset ->
                val url = asset.browserDownloadUrl
                val path = url.removePrefix(prefix).split('/')
                val lowerName = asset.name.lowercase(Locale.ROOT)
                url.startsWith(prefix) && path.size == 2 && releaseTag.matches(path.first()) &&
                    (lowerName == "sha256sums.txt" || (lowerName.contains("sha256") && lowerName.endsWith(".txt")))
            }?.browserDownloadUrl
        }

        private fun isReleaseApk(name: String): Boolean =
            name.matches(Regex("""[a-zA-Z0-9+._-]+\.apk""", RegexOption.IGNORE_CASE)) &&
                !name.contains("debug", true) && !name.contains("unsigned", true) &&
                (name.contains("release", true) ||
                    name.startsWith("companion-space-", true) ||
                    name.startsWith("companion_android-", true))

        fun isSafeHttpsUrl(url: String?): Boolean = runCatching {
            val uri = URI(url?.trim().orEmpty())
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
