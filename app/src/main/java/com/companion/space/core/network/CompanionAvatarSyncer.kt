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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Only a verified, local image is published to the renderers. */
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

    @Volatile private var pairing: String? = null
    @Volatile private var latest: Probe? = null
    @Volatile private var failure: Miss? = null
    @Volatile private var verifiedPath = ""

    @Synchronized
    fun resetAvatarProbeCache(baseUrl: String? = null) {
        if (baseUrl.isNullOrBlank() || failure?.probe?.base == baseUrl.trimEnd('/')) failure = null
    }

    @Synchronized
    fun bindPairing(id: String?) {
        val owner = id?.takeIf { it.isNotBlank() }
        if (pairing == owner && owner != null) return
        pairing = owner
        latest = null
        failure = null
        downloads.invalidateCache()
        verifiedPath = ""
        val previous = storedFile(context)
        val sameOwner = owner != null && prefs.getString("owner", null) == owner
        val existing = if (sameOwner && previous != null) AppearanceImage.read(previous, 64) else null
        if (previous != null && existing != null) {
            existing.recycle()
            verifiedPath = previous.absolutePath
        } else {
            if (prefs.edit().clear().putString("owner", owner).commit()) previous?.delete()
        }
        // A previous version stored a single unversioned file. Never reuse it across pairings.
        File(context.filesDir, LEGACY_FILE).delete()
    }

    fun getExistingCachedAvatarPath(expectedOwner: String? = pairing): String =
        verifiedPath.takeIf { expectedOwner != null && expectedOwner == pairing }.orEmpty()

    suspend fun syncAndCacheAvatar(
        baseUrl: String,
        bearerToken: String?,
        rawAvatarUrl: String,
        expectedOwner: String? = pairing,
    ): String = withContext(Dispatchers.IO) {
        val owner = expectedOwner?.takeIf { it == pairing } ?: return@withContext ""
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank() || bearerToken.isNullOrBlank()) return@withContext getExistingCachedAvatarPath(owner)
        val raw = rawAvatarUrl.trim()
        if (raw.isNotEmpty() && raw == verifiedPath) return@withContext getExistingCachedAvatarPath(owner)
        val probe = Probe(owner, base, digest(raw.encodeToByteArray()))
        synchronized(this@CompanionAvatarSyncer) {
            if (owner != pairing) return@withContext ""
            latest = probe
        }
        if (failure?.let { it.probe == probe && it.retryAt > android.os.SystemClock.elapsedRealtime() } == true) {
            return@withContext getExistingCachedAvatarPath(owner)
        }
        downloads.execute(bypassCoalesceWindow = true, key = probe) {
            if (latest != probe || pairing != owner) return@execute ""
            val primary = raw.ifBlank { fetchPersonaAvatarHint(base, bearerToken).orEmpty() }
            val resolved = resolveAvatarUrl(base, primary)
            for (candidate in linkedSetOf(resolved, "$base/avatar")) {
                currentCoroutineContext().ensureActive()
                if (latest != probe || pairing != owner) break
                val bytes = when {
                    candidate.startsWith("data:image", true) -> decodeDataUrlBytes(candidate)
                    sameOrigin(base, candidate) -> download(candidate, bearerToken)
                    else -> null
                } ?: continue
                if (publish(bytes, probe)) return@execute verifiedPath
            }
            if (latest == probe) failure = Miss(probe, android.os.SystemClock.elapsedRealtime() + MISS_TTL_MS)
            getExistingCachedAvatarPath(owner)
        }
        getExistingCachedAvatarPath(owner)
    }

    private fun sameOrigin(base: String, url: String): Boolean {
        val origin = SafeWebViewOriginGuard.extractOrigin(base)
        return SafeWebViewOriginGuard.isSameOrigin(origin, url)
    }

    private fun request(url: String, token: String, accept: String): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $token")
        .header("X-Companion-Mobile-Token", token)
        .header("Accept", accept)
        .build()

    private fun fetchPersonaAvatarHint(base: String, token: String): String? = runCatching {
        client.newCall(request("$base/persona", token, "application/json")).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val source = response.body?.source() ?: return@use null
            if (source.request(MAX_BYTES * 2L + 1)) return@use null
            extractPersonaAvatarField(json, source.readUtf8())
        }
    }.getOrNull()

    private fun download(url: String, token: String): ByteArray? = runCatching {
        client.newCall(request(url, token, "image/*")).execute().use { response ->
            if (!response.isSuccessful || response.header("X-Avatar-Placeholder") == "1") return@use null
            val body = response.body ?: return@use null
            val type = body.contentType()?.type
            if (type != null && type != "image" && body.contentType()?.subtype != "octet-stream") return@use null
            if (body.contentLength() > MAX_BYTES || body.source().request(MAX_BYTES + 1L)) return@use null
            body.source().readByteArray()
        }
    }.getOrNull()

    private fun publish(bytes: ByteArray, probe: Probe): Boolean {
        if (bytes.size !in 1..MAX_BYTES) return false
        val version = digest(bytes)
        if (probe.owner == pairing && verifiedPath.isNotBlank() &&
            prefs.getString("version", null) == version && File(verifiedPath).isFile
        ) {
            failure = null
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
                published = true
                failure = null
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
         * Pure JVM-safe base64 decoder for `data:image/...;base64,...` URIs.
         */
        fun decodeDataUrlBytes(dataUrl: String): ByteArray? = decodeAvatarDataUrl(dataUrl)

        fun extractPersonaAvatarField(json: Json, body: String): String? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val data = (root["data"] as? JsonObject) ?: root
            val keys = listOf("avatar_data_url", "avatarDataUrl", "avatar_url", "avatarUrl", "avatar")
            for (k in keys) {
                val v = (data[k] as? JsonPrimitive)?.content?.trim().orEmpty()
                if (v.isNotBlank() && v != "null") return v
            }
            return null
        }
    }
}
