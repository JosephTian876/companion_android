package com.companion.space.core.network

import android.content.Context
import com.companion.space.core.location.SingleFlightCoalescer
import com.companion.space.core.media.AppearanceImage
import com.companion.space.core.media.decodeAvatarDataUrl
import com.companion.space.ui.components.SafeWebViewOriginGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Observable synchronization state for the PC-hosted companion avatar. */
sealed interface AvatarSyncState {
    data object Idle : AvatarSyncState
    data object Syncing : AvatarSyncState
    data class Synced(val localPath: String, val version: String = "") : AvatarSyncState
    data object NoRemoteAvatar : AvatarSyncState
    data class Failed(val reason: String) : AvatarSyncState
}

/** Only a verified, local raster image is published to the renderers. */
@Singleton
class CompanionAvatarSyncer @Inject constructor(
    @ApplicationContext private val context: Context,
    okHttpClient: OkHttpClient,
    private val json: Json,
) {
    private val client = okHttpClient.newBuilder()
        .connectTimeout(5L, TimeUnit.SECONDS)
        .readTimeout(8L, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val prefs by lazy { context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }
    private val downloads = SingleFlightCoalescer<String>(coalesceWindowMs = 0L)

    private data class Probe(val owner: String, val base: String, val hint: String)
    private data class Miss(val probe: Probe, val retryAt: Long)

    private sealed interface DownloadOutcome {
        data class ImageBytes(val bytes: ByteArray, val etag: String?) : DownloadOutcome
        data object NotModified : DownloadOutcome
        data class ExplicitNoAvatar(val clearCache: Boolean) : DownloadOutcome
        data class Rejected(val reason: String) : DownloadOutcome
    }

    @Volatile private var pairing: String? = null
    @Volatile private var latest: Probe? = null
    @Volatile private var failure: Miss? = null
    @Volatile private var verifiedPath = ""
    @Volatile private var lastEtagUrl = ""
    @Volatile private var lastEtagValue = ""

    private val _syncState = MutableStateFlow<AvatarSyncState>(AvatarSyncState.Idle)
    val syncState: StateFlow<AvatarSyncState> = _syncState.asStateFlow()

    @Synchronized
    fun resetAvatarProbeCache(baseUrl: String? = null) {
        if (baseUrl.isNullOrBlank() || failure?.probe?.base == baseUrl.trimEnd('/')) {
            failure = null
            lastEtagUrl = ""
            lastEtagValue = ""
        }
    }

    @Synchronized
    fun bindPairing(id: String?) {
        val owner = id?.takeIf { it.isNotBlank() }
        if (pairing == owner && owner != null) return
        pairing = owner
        latest = null
        failure = null
        lastEtagUrl = ""
        lastEtagValue = ""
        downloads.invalidateCache()
        verifiedPath = ""
        val previous = storedFile(context)
        val sameOwner = owner != null && prefs.getString("owner", null) == owner
        val existing = if (sameOwner && previous != null) AppearanceImage.read(previous, 64) else null
        if (previous != null && existing != null) {
            existing.recycle()
            verifiedPath = previous.absolutePath
            _syncState.value = AvatarSyncState.Synced(
                localPath = verifiedPath,
                version = prefs.getString("version", "").orEmpty(),
            )
        } else {
            if (prefs.edit().clear().putString("owner", owner).commit()) previous?.delete()
            _syncState.value = AvatarSyncState.Idle
        }
        // A previous version stored a single unversioned file. Never reuse it across pairings.
        File(context.filesDir, LEGACY_FILE).delete()
    }

    fun getExistingCachedAvatarPath(expectedOwner: String? = pairing): String {
        if (expectedOwner == null || expectedOwner != pairing) return ""
        val path = verifiedPath
        if (path.isBlank()) return ""
        if (File(path).isFile) return path
        synchronized(this) {
            if (verifiedPath == path) {
                verifiedPath = ""
                lastEtagUrl = ""
                lastEtagValue = ""
            }
        }
        return ""
    }

    private fun isLocalFilesystemPath(raw: String): Boolean {
        if (raw.isBlank()) return false
        if (raw.startsWith("file://", ignoreCase = true)) return true
        val filesRoot = context.filesDir.absolutePath
        if (filesRoot.isNotBlank() && raw.startsWith(filesRoot)) return true
        return false
    }

    suspend fun syncAndCacheAvatar(
        baseUrl: String,
        bearerToken: String?,
        rawAvatarUrl: String,
        expectedOwner: String? = pairing,
        forceRefresh: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val owner = expectedOwner?.takeIf { it == pairing } ?: return@withContext ""
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank() || bearerToken.isNullOrBlank()) {
            return@withContext getExistingCachedAvatarPath(owner)
        }
        val raw = rawAvatarUrl.trim()
        val effectiveRaw = if (raw.isNotEmpty() && (raw == verifiedPath || isLocalFilesystemPath(raw))) {
            val localFile = File(raw.removePrefix("file://"))
            if (!forceRefresh && raw == verifiedPath && localFile.isFile) {
                _syncState.value = AvatarSyncState.Synced(verifiedPath, prefs.getString("version", "").orEmpty())
                return@withContext getExistingCachedAvatarPath(owner)
            }
            if (raw == verifiedPath && !localFile.isFile) {
                synchronized(this@CompanionAvatarSyncer) {
                    if (verifiedPath == raw) {
                        verifiedPath = ""
                        lastEtagUrl = ""
                        lastEtagValue = ""
                    }
                }
            }
            // Never leak a local Android filesystem path onto the gateway HTTP URL!
            ""
        } else {
            raw
        }
        val probe = Probe(owner, base, digest(effectiveRaw.encodeToByteArray()))
        synchronized(this@CompanionAvatarSyncer) {
            if (owner != pairing) return@withContext ""
            latest = probe
            if (forceRefresh) {
                failure = null
                lastEtagUrl = ""
                lastEtagValue = ""
            }
        }
        if (!forceRefresh && failure?.let { it.probe == probe && it.retryAt > android.os.SystemClock.elapsedRealtime() } == true) {
            return@withContext getExistingCachedAvatarPath(owner)
        }
        downloads.execute(bypassCoalesceWindow = true, key = if (forceRefresh) Pair(probe, System.nanoTime()) else probe) {
            if (latest != probe || pairing != owner) return@execute ""
            _syncState.value = AvatarSyncState.Syncing

            val primary = effectiveRaw.ifBlank { fetchPersonaAvatarHint(base, bearerToken).orEmpty() }
            val resolved = resolveAvatarUrl(base, primary)
            val candidates = linkedSetOf<String>().apply {
                if (resolved.isNotBlank()) add(resolved)
                add("$base/avatar")
            }

            var lastRejectionReason: String? = null
            var sawExplicitPlaceholder = false
            var sawNotFound = false

            for (candidate in candidates) {
                currentCoroutineContext().ensureActive()
                if (latest != probe || pairing != owner) break

                val hasUsableLocalFile = verifiedPath.isNotBlank() && File(verifiedPath).isFile
                if (!hasUsableLocalFile && (verifiedPath.isNotBlank() || lastEtagValue.isNotBlank())) {
                    synchronized(this@CompanionAvatarSyncer) {
                        if (verifiedPath.isNotBlank() && !File(verifiedPath).isFile) {
                            verifiedPath = ""
                        }
                        if (verifiedPath.isBlank()) {
                            lastEtagUrl = ""
                            lastEtagValue = ""
                        }
                    }
                }

                var outcome = when {
                    candidate.startsWith("data:image", ignoreCase = true) -> {
                        val decoded = decodeDataUrlBytes(candidate)
                        if (decoded != null) {
                            DownloadOutcome.ImageBytes(decoded, etag = null)
                        } else {
                            DownloadOutcome.Rejected("电脑端头像格式不受支持（非有效位图）")
                        }
                    }
                    sameOrigin(base, candidate) -> download(
                        url = candidate,
                        token = bearerToken,
                        etag = if (!forceRefresh && candidate == lastEtagUrl && hasUsableLocalFile) {
                            lastEtagValue.takeIf { it.isNotBlank() }
                        } else {
                            null
                        },
                    )
                    else -> {
                        DownloadOutcome.Rejected("头像来源与当前配对主机不一致")
                    }
                }

                if (outcome is DownloadOutcome.NotModified) {
                    if (verifiedPath.isNotBlank() && File(verifiedPath).isFile) {
                        failure = null
                        _syncState.value = AvatarSyncState.Synced(verifiedPath, prefs.getString("version", "").orEmpty())
                        return@execute verifiedPath
                    }
                    // Cached file vanished mid-flight: clear stale ETag and retry once unconditionally
                    synchronized(this@CompanionAvatarSyncer) {
                        verifiedPath = ""
                        lastEtagUrl = ""
                        lastEtagValue = ""
                    }
                    outcome = download(url = candidate, token = bearerToken, etag = null)
                }

                when (outcome) {
                    is DownloadOutcome.NotModified -> Unit
                    is DownloadOutcome.ImageBytes -> {
                        if (publish(outcome.bytes, probe, candidate, outcome.etag)) {
                            return@execute verifiedPath
                        }
                        lastRejectionReason = "头像图片解码失败或尺寸过小"
                    }
                    is DownloadOutcome.ExplicitNoAvatar -> {
                        if (outcome.clearCache) {
                            sawExplicitPlaceholder = true
                            // Explicit 204 or X-Avatar-Placeholder: 1 from authoritative avatar endpoint
                            if (candidate == "$base/avatar" || candidate.startsWith("$base/avatar?")) {
                                clearCachedAvatarForOwner(owner, probe)
                                if (latest == probe) {
                                    failure = Miss(probe, android.os.SystemClock.elapsedRealtime() + MISS_TTL_MS)
                                    _syncState.value = AvatarSyncState.NoRemoteAvatar
                                }
                                return@execute ""
                            }
                        } else {
                            sawNotFound = true
                        }
                    }
                    is DownloadOutcome.Rejected -> {
                        lastRejectionReason = outcome.reason
                    }
                }
            }

            if (latest == probe && pairing == owner) {
                failure = Miss(probe, android.os.SystemClock.elapsedRealtime() + MISS_TTL_MS)
                val existingPath = getExistingCachedAvatarPath(owner)
                _syncState.value = when {
                    sawExplicitPlaceholder -> AvatarSyncState.NoRemoteAvatar
                    lastRejectionReason != null -> AvatarSyncState.Failed(lastRejectionReason)
                    existingPath.isNotBlank() -> AvatarSyncState.Synced(existingPath, prefs.getString("version", "").orEmpty())
                    sawNotFound -> AvatarSyncState.NoRemoteAvatar
                    else -> AvatarSyncState.Failed("未能获取到电脑端伙伴头像")
                }
            }
            getExistingCachedAvatarPath(owner)
        }
        getExistingCachedAvatarPath(owner)
    }

    @Synchronized
    private fun clearCachedAvatarForOwner(owner: String, probe: Probe) {
        if (owner != pairing || latest != probe) return
        val previous = storedFile(context)
        prefs.edit()
            .putString("owner", owner)
            .remove("name")
            .remove("version")
            .commit()
        verifiedPath = ""
        lastEtagUrl = ""
        lastEtagValue = ""
        previous?.delete()
    }

    private fun sameOrigin(base: String, url: String): Boolean {
        val origin = SafeWebViewOriginGuard.extractOrigin(base)
        return SafeWebViewOriginGuard.isSameOrigin(origin, url)
    }

    private fun request(url: String, token: String, accept: String, etag: String? = null): Request =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("X-Companion-Mobile-Token", token)
            .header("Accept", accept)
            .apply {
                if (!etag.isNullOrBlank()) {
                    header("If-None-Match", etag)
                }
            }
            .build()

    private fun fetchPersonaAvatarHint(base: String, token: String): String? = runCatching {
        client.newCall(request("$base/persona", token, "application/json")).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val source = response.body?.source() ?: return@use null
            if (source.request(MAX_BYTES * 2L + 1)) return@use null
            extractPersonaAvatarField(json, source.readUtf8())
        }
    }.getOrNull()

    private fun download(url: String, token: String, etag: String?): DownloadOutcome = runCatching {
        client.newCall(request(url, token, RASTER_ACCEPT_HEADER, etag)).execute().use { response ->
            if (response.code == 304) {
                return@use DownloadOutcome.NotModified
            }
            val placeholderHeader = response.header("X-Avatar-Placeholder")?.trim()
            if (placeholderHeader == "1" || placeholderHeader.equals("true", ignoreCase = true)) {
                return@use DownloadOutcome.ExplicitNoAvatar(clearCache = true)
            }
            if (response.code == 204) {
                return@use DownloadOutcome.ExplicitNoAvatar(clearCache = true)
            }
            if (response.code == 404) {
                return@use DownloadOutcome.ExplicitNoAvatar(clearCache = false)
            }
            if (!response.isSuccessful) {
                return@use DownloadOutcome.Rejected("网关返回异常（HTTP ${response.code}）")
            }
            val contentTypeHeader = response.header("Content-Type") ?: response.body?.contentType()?.toString()
            if (!isSupportedRasterContentType(contentTypeHeader)) {
                return@use DownloadOutcome.Rejected("电脑端返回非位图格式（${contentTypeHeader.orEmpty().substringBefore(';').ifBlank { "未知" }}）")
            }
            val body = response.body ?: return@use DownloadOutcome.Rejected("头像响应内容为空")
            if (body.contentLength() > MAX_BYTES || body.source().request(MAX_BYTES + 1L)) {
                return@use DownloadOutcome.Rejected("头像文件体积过大")
            }
            val bytes = body.source().readByteArray()
            if (bytes.isEmpty()) {
                return@use DownloadOutcome.ExplicitNoAvatar(clearCache = false)
            }
            if (looksLikeSvgPayload(bytes)) {
                return@use DownloadOutcome.Rejected("电脑端返回矢量占位图，已跳过")
            }
            DownloadOutcome.ImageBytes(bytes = bytes, etag = response.header("ETag")?.trim())
        }
    }.getOrElse {
        DownloadOutcome.Rejected("网络连接失败")
    }

    private fun publish(bytes: ByteArray, probe: Probe, sourceUrl: String, etag: String?): Boolean {
        if (bytes.size !in 1..MAX_BYTES || looksLikeSvgPayload(bytes)) return false
        val version = digest(bytes)
        if (probe.owner == pairing && verifiedPath.isNotBlank() &&
            prefs.getString("version", null) == version && File(verifiedPath).isFile
        ) {
            failure = null
            if (!etag.isNullOrBlank()) {
                lastEtagUrl = sourceUrl
                lastEtagValue = etag
            }
            _syncState.value = AvatarSyncState.Synced(verifiedPath, version)
            return true
        }
        val image = AppearanceImage.decode(bytes, 1024) ?: return false
        val next = try {
            if (minOf(image.width, image.height) < 8) return false
            AppearanceImage.writeVerified(context.filesDir, VERSIONED_FILE, image)
        } finally {
            image.recycle()
        }
        var published = false
        try {
            synchronized(this) {
                if (probe.owner != pairing || latest != probe) return false
                val previous = storedFile(context)
                val previousVersion = prefs.getString("version", null)
                if (!prefs.edit().putString("owner", probe.owner).putString("name", next.name)
                        .putString("version", version).commit()
                ) {
                    // SharedPreferences updates memory before reporting a disk failure.
                    prefs.edit().putString("name", previous?.name).putString("version", previousVersion).apply()
                    return false
                }
                verifiedPath = next.absolutePath
                if (!etag.isNullOrBlank()) {
                    lastEtagUrl = sourceUrl
                    lastEtagValue = etag
                } else {
                    lastEtagUrl = ""
                    lastEtagValue = ""
                }
                published = true
                failure = null
                _syncState.value = AvatarSyncState.Synced(verifiedPath, version)
                previous?.delete()
                return true
            }
        } finally {
            if (!published) next.delete()
        }
    }

    companion object {
        private const val MAX_BYTES = AppearanceImage.MAX_AVATAR_BYTES
        private const val MISS_TTL_MS = 45_000L
        private const val LEGACY_FILE = "synced_companion_avatar.png"
        private const val VERSIONED_FILE = "paired_avatar.png"
        private const val PREFERENCES = "companion_avatar"
        private const val RASTER_ACCEPT_HEADER = "image/jpeg, image/png, image/webp, image/avif, image/gif"
        private val QUERY_PARAM_V_REGEX = Regex("(?i)(?:\\?|&)v=")

        private val SUPPORTED_RASTER_MIME_TYPES = setOf(
            "image/jpeg",
            "image/jpg",
            "image/png",
            "image/webp",
            "image/avif",
            "image/gif",
            "image/bmp",
            "image/heif",
            "image/heic",
            "application/octet-stream",
        )

        /**
         * Strictly validates response `Content-Type`: allows known raster image formats (or
         * omitted header to be checked by pixel decoder) and explicitly rejects `image/svg+xml`
         * and non-image payloads.
         */
        fun isSupportedRasterContentType(contentType: String?): Boolean {
            if (contentType.isNullOrBlank()) return true
            val mediaType = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
            if (mediaType.isEmpty()) return true
            if (mediaType.contains("svg")) return false
            return mediaType in SUPPORTED_RASTER_MIME_TYPES
        }

        /** Defense-in-depth byte check rejecting inline SVG documents masquerading as binary. */
        fun looksLikeSvgPayload(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return false
            val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8)
                .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                .lowercase(Locale.ROOT)
            return head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg"))
        }

        private fun digest(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))

        private fun storedFile(context: Context): File? {
            val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            val name = prefs.getString("name", null) ?: return null
            if (!name.startsWith("paired_avatar_") || !name.endsWith(".png") || name != File(name).name) return null
            return File(context.filesDir, name)
        }

        fun localPath(context: Context, owner: String?): String {
            if (owner.isNullOrBlank()) return ""
            val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            if (prefs.getString("owner", null) != owner) return ""
            return storedFile(context)?.takeIf { it.isFile && it.length() > 0L }?.absolutePath.orEmpty()
        }

        fun resolveAvatarUrl(baseUrl: String, rawAvatarUrl: String): String {
            val clean = rawAvatarUrl.trim()
            if (clean.isEmpty()) return ""
            if (clean.startsWith("data:image", ignoreCase = true) ||
                clean.startsWith("http://", ignoreCase = true) ||
                clean.startsWith("https://", ignoreCase = true) ||
                clean.startsWith("file://", ignoreCase = true)
            ) {
                return clean
            }
            val cleanBase = baseUrl.trim().trimEnd('/')
            if (cleanBase.isEmpty()) return clean
            return if (clean.startsWith("/")) {
                "$cleanBase$clean"
            } else {
                "$cleanBase/$clean"
            }
        }

        /**
         * Combines [rawAvatarUrl] and optional [avatarVersion] so version updates from PC
         * `/presence` or `/persona` always carry a cache-busting `?v=<hash>` query stamp.
         */
        fun appendVersionHint(rawAvatarUrl: String, avatarVersion: String): String {
            val cleanUrl = rawAvatarUrl.trim()
            val cleanVer = avatarVersion.trim()
            if (cleanUrl.isEmpty() || cleanVer.isEmpty()) return cleanUrl
            if (cleanUrl.startsWith("data:", ignoreCase = true) ||
                cleanUrl.startsWith("file://", ignoreCase = true)
            ) {
                return cleanUrl
            }
            val hashIdx = cleanUrl.indexOf('#')
            val basePart = if (hashIdx >= 0) cleanUrl.substring(0, hashIdx) else cleanUrl
            val fragmentPart = if (hashIdx >= 0) cleanUrl.substring(hashIdx) else ""
            if (QUERY_PARAM_V_REGEX.containsMatchIn(basePart)) {
                return cleanUrl
            }
            val encodedVer = URLEncoder.encode(cleanVer, Charsets.UTF_8.name())
            val sep = if (basePart.contains('?')) '&' else '?'
            return "$basePart${sep}v=$encodedVer$fragmentPart"
        }

        /**
         * Pure JVM-safe base64 decoder for raster `data:image/...;base64,...` URIs.
         * Explicitly rejects `data:image/svg+xml`.
         */
        fun decodeDataUrlBytes(dataUrl: String): ByteArray? {
            val trimmed = dataUrl.trim()
            if (trimmed.startsWith("data:image/svg", ignoreCase = true)) return null
            val decoded = decodeAvatarDataUrl(trimmed) ?: return null
            return decoded.takeUnless(::looksLikeSvgPayload)
        }

        fun extractPersonaAvatarField(json: Json, body: String): String? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val data = (root["data"] as? JsonObject) ?: root
            val keys = listOf("avatar_data_url", "avatarDataUrl", "avatar_url", "avatarUrl", "avatar")
            var avatarUrl: String? = null
            for (k in keys) {
                val v = (data[k] as? JsonPrimitive)?.content?.trim().orEmpty()
                if (v.isNotBlank() && v != "null") {
                    avatarUrl = v
                    break
                }
            }
            if (avatarUrl == null) return null
            val version = listOf("avatar_version", "avatarVersion")
                .firstNotNullOfOrNull { k ->
                    (data[k] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() && it != "null" }
                }
                .orEmpty()
            return appendVersionHint(avatarUrl, version)
        }
    }
}
