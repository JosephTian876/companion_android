package com.companion.space.core.network

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import android.graphics.BitmapFactory
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Automatically resolves, downloads (with gateway-scoped Bearer auth), and disk-caches the
 * companion's real portrait (`filesDir/synced_companion_avatar.png`) so Home Hero, Dual-City Pin,
 * Indoor Floorplan Pin, Widgets, and Settings preview display the real photo instantaneously.
 */
@Singleton
class CompanionAvatarSyncer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) {
    private val quickClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(5L, TimeUnit.SECONDS)
            .readTimeout(8L, TimeUnit.SECONDS)
            .build()
    }

    // Per-server negative cache for `/avatar` 404 (prevents repeated 404 polling on avatar-less servers)
    private val avatarEndpoint404ByServer = ConcurrentHashMap<String, Boolean>()

    fun resetAvatarProbeCache(baseUrl: String? = null) {
        if (baseUrl.isNullOrBlank()) {
            avatarEndpoint404ByServer.clear()
        } else {
            avatarEndpoint404ByServer.remove(baseUrl.trim().trimEnd('/').lowercase())
        }
    }

    @Volatile private var pairing: String? = null

    @Synchronized
    fun bindPairing(id: String?) {
        if (pairing == id) return
        pairing = id
        val prefs = context.getSharedPreferences("companion_avatar", Context.MODE_PRIVATE)
        if (id == null || id != prefs.getString("owner", null)) {
            resetAvatarProbeCache()
            cachedAvatarFile().delete()
            prefs.edit().putString("owner", id).apply()
        }
    }

    fun cachedAvatarFile(): File = File(context.filesDir, SYNCED_AVATAR_FILENAME)

    fun getExistingCachedAvatarPath(): String =
        cachedAvatarFile().takeIf { it.exists() && it.length() > 100L }?.absolutePath.orEmpty()

    /**
     * Resolves and caches the companion portrait from the paired gateway:
     * 1. Explicit [rawAvatarUrl] (including `data:image/...;base64,...`, absolute URL, or relative `/avatar`)
     * 2. `GET /persona` (`avatar_data_url` / `avatar_url`)
     * 3. Gateway `/avatar` route (NEVER probes dead `/persona/avatar` or `/map/api/avatar/image` 404 paths!)
     *
     * Returns the absolute local cached file path when synced (or existing cached file / resolved URL fallback).
     */
    suspend fun syncAndCacheAvatar(
        baseUrl: String,
        bearerToken: String?,
        rawAvatarUrl: String,
    ): String = withContext(Dispatchers.IO) {
        val owner = pairing
        val cleanBase = baseUrl.trim().trimEnd('/')
        val resolvedPrimary = resolveAvatarUrl(cleanBase, rawAvatarUrl)

        // 1. Direct data:image/...;base64,... URI -> decode and cache immediately
        if (resolvedPrimary.startsWith("data:image", ignoreCase = true)) {
            decodeDataUrlBytes(resolvedPrimary)?.let { bytes ->
                if (saveBytesAtomically(bytes, owner)) {
                    return@withContext cachedAvatarFile().absolutePath
                }
            }
            return@withContext ""
        }

        // 2. Build ordered candidate image URLs (primary + gateway probes)
        val candidates = linkedSetOf<String>()
        if (resolvedPrimary.startsWith("http://", ignoreCase = true) ||
            resolvedPrimary.startsWith("https://", ignoreCase = true)
        ) {
            candidates += resolvedPrimary
        }

        // Probe GET /persona for avatar_data_url or avatar_url if primary is blank
        if (cleanBase.isNotBlank() && resolvedPrimary.isBlank()) {
            val personaAvatar = fetchPersonaAvatarHint(cleanBase, bearerToken)
            if (!personaAvatar.isNullOrBlank()) {
                val resolvedPersona = resolveAvatarUrl(cleanBase, personaAvatar)
                if (resolvedPersona.startsWith("data:image", ignoreCase = true)) {
                    decodeDataUrlBytes(resolvedPersona)?.let { bytes ->
                        if (saveBytesAtomically(bytes, owner)) {
                            return@withContext cachedAvatarFile().absolutePath
                        }
                    }
                    return@withContext ""
                }
                if (resolvedPersona.startsWith("http://", ignoreCase = true) ||
                    resolvedPersona.startsWith("https://", ignoreCase = true)
                ) {
                    candidates += resolvedPersona
                }
            }
        }

        val serverKey = cleanBase.lowercase()
        if (cleanBase.isNotBlank() && avatarEndpoint404ByServer[serverKey] != true) {
            candidates += "$cleanBase/avatar"
        }

        for (candidate in candidates) {
            val outcome = downloadImageBytesWithStatus(candidate, cleanBase, bearerToken)
            if (outcome.bytes != null && saveBytesAtomically(outcome.bytes, owner)) {
                if (candidate == "$cleanBase/avatar") {
                    avatarEndpoint404ByServer.remove(serverKey)
                }
                return@withContext cachedAvatarFile().absolutePath
            }
            if (candidate == "$cleanBase/avatar" && outcome.httpCode in setOf(404, 405)) {
                avatarEndpoint404ByServer[serverKey] = true
            }
        }

        // Fall back to existing disk cache if offline, else resolved URL
        getExistingCachedAvatarPath().ifBlank { resolvedPrimary }
    }

    private fun fetchPersonaAvatarHint(baseUrl: String, bearerToken: String?): String? {
        val reqBuilder = Request.Builder()
            .url("$baseUrl/persona")
            .header("Accept", "application/json")
            .get()
        if (!bearerToken.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
            reqBuilder.header("X-Companion-Mobile-Token", bearerToken.trim())
        }
        return runCatching {
            quickClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                extractPersonaAvatarField(json, body)
            }
        }.getOrNull()
    }

    private data class AvatarDownloadOutcome(
        val bytes: ByteArray? = null,
        val httpCode: Int = 0,
    )

    private fun downloadImageBytesWithStatus(
        url: String,
        gatewayBaseUrl: String,
        bearerToken: String?,
    ): AvatarDownloadOutcome {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "image/webp,image/png,image/jpeg,image/*;q=0.8")
            .get()
        val gatewayOrigin = com.companion.space.ui.components.SafeWebViewOriginGuard.extractOrigin(gatewayBaseUrl)
        if (!bearerToken.isNullOrBlank() &&
            com.companion.space.ui.components.SafeWebViewOriginGuard.isSameOrigin(gatewayOrigin, url)
        ) {
            reqBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
            reqBuilder.header("X-Companion-Mobile-Token", bearerToken.trim())
        }
        return runCatching {
            quickClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use AvatarDownloadOutcome(bytes = null, httpCode = resp.code)
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.contains("text/html") || ct.contains("application/json")) {
                    return@use AvatarDownloadOutcome(bytes = null, httpCode = resp.code)
                }
                val body = resp.body ?: return@use AvatarDownloadOutcome()
                if (body.contentLength() > MAX_BYTES || body.source().request(MAX_BYTES + 1L)) {
                    return@use AvatarDownloadOutcome()
                }
                val bytes = body.source().readByteArray()
                if (bytes.size < 100) {
                    return@use AvatarDownloadOutcome(bytes = null, httpCode = resp.code)
                }
                AvatarDownloadOutcome(bytes = bytes, httpCode = resp.code)
            }
        }.getOrDefault(AvatarDownloadOutcome())
    }

    @Synchronized
    private fun saveBytesAtomically(bytes: ByteArray, owner: String?): Boolean {
        if (pairing != owner || bytes.size !in 100..MAX_BYTES) return false
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth !in 1..8192 || options.outHeight !in 1..8192) return false
        val target = cachedAvatarFile()
        val tmp = File(target.parentFile, "$SYNCED_AVATAR_FILENAME.tmp")
        return runCatching {
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        }.onFailure { tmp.delete() }.getOrDefault(false)
    }

    companion object {
        private const val MAX_BYTES = com.companion.space.core.media.AppearanceImage.MAX_AVATAR_BYTES
        const val SYNCED_AVATAR_FILENAME = "synced_companion_avatar.png"

        /**
         * Resolves gateway-relative avatar paths (e.g. `"/avatar"`, `"persona/avatar"`),
         * inline base64 `data:image/...;base64,...` URIs, or absolute `http(s)://...` URLs cleanly.
         */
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
        fun decodeDataUrlBytes(dataUrl: String): ByteArray? {
            val trimmed = dataUrl.trim()
            if (trimmed.length > MAX_BYTES * 2 || !trimmed.startsWith("data:image", ignoreCase = true)) return null
            val commaIdx = trimmed.indexOf(',')
            if (commaIdx <= 0 || commaIdx >= trimmed.lastIndex) return null
            val payload = trimmed.substring(commaIdx + 1).replace("\\s+".toRegex(), "")
            if (payload.isEmpty() || payload.length > (MAX_BYTES + 2) / 3 * 4) return null
            return runCatching { Base64.getDecoder().decode(payload) }
                .getOrNull()
                ?.takeIf { it.size in 1..MAX_BYTES }
        }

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
