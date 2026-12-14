package com.companion.space.feature.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.companion.space.BuildConfig
import com.companion.space.core.network.AboutMetadata
import com.companion.space.data.repository.AuthRepository
import com.companion.space.ui.components.SafeWebViewOriginGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import com.companion.space.core.datastore.PrivacySettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.resume
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal data class RasterTile(val bitmap: Bitmap, val attribution: String)

/** Cache and coalesce by pairing and actual source, including the tile style and coordinates. */
@Singleton
class DualCityTileLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val authRepository: AuthRepository,
    private val privacy: PrivacySettingsStore,
) {
    private val tileClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .followRedirects(false)
            .connectTimeout(5L, TimeUnit.SECONDS)
            .readTimeout(8L, TimeUnit.SECONDS)
            .build()
    }

    private val memoryCache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private class RequestGroup(val result: Deferred<Bitmap?>, var users: Int = 0)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val slots = Semaphore(4)
    private val requests = mutableMapOf<String, RequestGroup>()
    private val diskCacheDir by lazy { File(context.cacheDir, "dual_city_tiles_v3").apply { mkdirs() } }
    private var diskBytes = -1L

    internal suspend fun loadTile(
        z: Int, x: Int, y: Int,
        gatewayBaseUrl: String?,
        isDarkTheme: Boolean,
        pairingId: String,
        allowExternal: Boolean,
    ): RasterTile? {
        val gateway = gatewayBaseUrl?.takeIf { it == authRepository.peekCachedGatewayBaseUrl() }
        val urls = DualCityTileMapMath.buildCandidateTileUrls(z, x, y, gateway, isDarkTheme, allowExternal)
        for (url in urls) {
            val key = "$pairingId|$url"
            val bitmap = memoryCache.get(key) ?: fetchShared(key, url, gateway, pairingId) ?: continue
            if (pairingId != authRepository.authState.value.pairingId) return null
            val source = when {
                url.contains("/esri_satellite/") || url.startsWith("https://server.arcgisonline.com/") -> "© Esri"
                else -> "© OpenStreetMap contributors"
            }
            return RasterTile(bitmap, source)
        }
        return null
    }

    private suspend fun fetchShared(key: String, url: String, gateway: String?, pairingId: String): Bitmap? {
        val group = synchronized(requests) {
            requests.getOrPut(key) {
                RequestGroup(scope.async {
                    slots.withPermit {
                        val file = File(diskCacheDir, hashKey(key) + ".png")
                        val cached = if (file.isFile) BitmapFactory.decodeFile(file.absolutePath) else null
                        (cached ?: download(url, gateway, pairingId, file))?.also { memoryCache.put(key, it) }
                    }
                })
            }.also { it.users++ }
        }
        return try {
            group.result.await()
        } finally {
            synchronized(requests) {
                if (--group.users == 0) {
                    requests.remove(key)
                    group.result.cancel()
                }
            }
        }
    }

    private suspend fun download(url: String, gateway: String?, pairingId: String, file: File): Bitmap? {
        val builder = Request.Builder().url(url)
            .header("User-Agent", "CompanionSpace-Android/" + BuildConfig.VERSION_NAME + " (" + AboutMetadata.GITHUB_REPO_URL + ")")
            .header("Accept", "image/png,image/jpeg,image/webp")
        if (SafeWebViewOriginGuard.isSameOrigin(SafeWebViewOriginGuard.extractOrigin(gateway), url)) {
            val token = authRepository.getActiveSessionToken() ?: return null
            if (gateway != authRepository.peekCachedGatewayBaseUrl()) return null
            builder.header("Authorization", "Bearer $token").header("X-Companion-Mobile-Token", token)
        } else {
            val current = privacy.currentSettings()
            if (!current.externalMapTiles || current.isLocationStealthActive() || current.pairingId != pairingId) return null
        }
        if (pairingId != authRepository.authState.value.pairingId) return null
        val bytes = readTile(builder.build()) ?: return null
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth !in 64..1024 || size.outHeight !in 64..1024) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        runCatching { saveToDisk(file, bytes) }
        return bitmap
    }

    private suspend fun readTile(request: Request): ByteArray? = suspendCancellableCoroutine { continuation ->
        val call = tileClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
            override fun onResponse(call: Call, response: Response) {
                val bytes = runCatching {
                    response.use {
                        val body = it.body ?: return@use null
                        if (!it.isSuccessful || body.source().request(2 * 1024 * 1024L + 1L)) return@use null
                        body.source().readByteArray()
                    }
                }.getOrNull()
                continuation.resume(bytes)
            }
        })
    }

    @Synchronized
    private fun saveToDisk(file: File, bytes: ByteArray) {
        val limit = 28L * 1024 * 1024
        if (diskBytes < 0) diskBytes = diskCacheDir.listFiles()?.sumOf { it.length() } ?: 0L
        val previous = file.length()
        file.writeBytes(bytes)
        diskBytes += file.length() - previous
        if (diskBytes <= limit) return
        diskCacheDir.listFiles()?.sortedBy { it.lastModified() }?.forEach {
            if (diskBytes <= limit * 3 / 4) return
            val length = it.length()
            if (it.delete()) diskBytes -= length
        }
    }

    private fun hashKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
