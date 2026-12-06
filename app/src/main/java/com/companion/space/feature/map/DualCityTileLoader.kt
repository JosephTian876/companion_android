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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Memory (`LruCache`) + disk-backed tile loader for [DualCityTileMapCanvas].
 * Uses zero-API-key, watermark-free map tiles: paired PC gateway `/map/api/tiles/{source}/{z}/{x}/{y}`
 * (injecting Bearer auth ONLY on the trusted gateway origin), Esri World Street / Dark Gray, and OSM.
 * Purges legacy `dual_city_tiles` cache directory on first init so no stale watermarked tiles remain.
 */
@Singleton
class DualCityTileLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val authRepository: AuthRepository,
) {
    private val tileClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(5L, TimeUnit.SECONDS)
            .readTimeout(8L, TimeUnit.SECONDS)
            .build()
    }

    private val memoryCache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

    private val diskCacheDir: File by lazy {
        // Purge legacy cache directory so outdated watermarked tiles are never reused.
        runCatching {
            val legacyDir = File(context.cacheDir, "dual_city_tiles")
            if (legacyDir.exists()) {
                legacyDir.deleteRecursively()
            }
        }
        File(context.cacheDir, "dual_city_tiles_v2").apply { mkdirs() }
    }

    fun peekCachedTile(z: Int, x: Int, y: Int, isDarkTheme: Boolean): Bitmap? =
        memoryCache.get(cacheKey(z, x, y, isDarkTheme))

    suspend fun loadTile(
        z: Int,
        x: Int,
        y: Int,
        gatewayBaseUrl: String?,
        isDarkTheme: Boolean,
    ): Bitmap? {
        val key = cacheKey(z, x, y, isDarkTheme)
        memoryCache.get(key)?.let { return it }

        val newDeferred = CompletableDeferred<Bitmap?>()
        val existing = inFlight.putIfAbsent(key, newDeferred)
        if (existing != null) {
            return existing.await()
        }

        return try {
            val loaded = withContext(Dispatchers.IO) {
                loadFromDisk(key)?.also { memoryCache.put(key, it) }
                    ?: fetchFromNetwork(z, x, y, gatewayBaseUrl, isDarkTheme, key)
            }
            newDeferred.complete(loaded)
            loaded
        } catch (_: Throwable) {
            newDeferred.complete(null)
            null
        } finally {
            inFlight.remove(key, newDeferred)
        }
    }

    private fun loadFromDisk(key: String): Bitmap? {
        val file = File(diskCacheDir, hashKey(key) + ".png")
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            BitmapFactory.decodeFile(file.absolutePath)
        }.getOrNull()
    }

    private suspend fun fetchFromNetwork(
        z: Int,
        x: Int,
        y: Int,
        gatewayBaseUrl: String?,
        isDarkTheme: Boolean,
        key: String,
    ): Bitmap? {
        val candidates = DualCityTileMapMath.buildCandidateTileUrls(z, x, y, gatewayBaseUrl, isDarkTheme)
        val gatewayOrigin = SafeWebViewOriginGuard.extractOrigin(gatewayBaseUrl)
        val token = if (gatewayOrigin != null) {
            runCatching { authRepository.getActiveSessionToken() }.getOrNull()
        } else {
            null
        }

        for (candidateUrl in candidates) {
            val reqBuilder = Request.Builder()
                .url(candidateUrl)
                .header("User-Agent", "CompanionSpace-Android/${BuildConfig.VERSION_NAME} (${AboutMetadata.GITHUB_REPO_URL})")
                .header("Accept", "image/png,image/jpeg,image/webp,image/*;q=0.8")
                .get()

            // Strictly attach Bearer token ONLY to our trusted paired PC gateway origin
            if (!token.isNullOrBlank() && SafeWebViewOriginGuard.isSameOrigin(gatewayOrigin, candidateUrl)) {
                reqBuilder.header("Authorization", "Bearer $token")
                reqBuilder.header("X-Companion-Mobile-Token", token)
            }

            val bytes = runCatching {
                tileClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    if (ct.isNotBlank() && !ct.startsWith("image/") && ct != "application/octet-stream") {
                        return@use null
                    }
                    resp.body?.bytes()?.takeIf { it.size > 100 }
                }
            }.getOrNull() ?: continue

            val bmp = runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()?.takeIf { it.width >= 64 && it.height >= 64 } ?: continue

            memoryCache.put(key, bmp)
            saveToDisk(key, bytes)
            return bmp
        }
        return null
    }

    private fun saveToDisk(key: String, bytes: ByteArray) {
        runCatching {
            val file = File(diskCacheDir, hashKey(key) + ".png")
            file.writeBytes(bytes)
            pruneDiskCacheIfNeeded()
        }
    }

    private fun pruneDiskCacheIfNeeded() {
        val files = diskCacheDir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        val maxBytes = 28L * 1024L * 1024L
        if (total <= maxBytes) return
        files.sortedBy { it.lastModified() }.forEach { f ->
            if (total <= maxBytes * 3 / 4) return
            total -= f.length()
            runCatching { f.delete() }
        }
    }

    private fun cacheKey(z: Int, x: Int, y: Int, isDarkTheme: Boolean): String =
        "${if (isDarkTheme) "d" else "l"}_${z}_${x}_${y}"

    private fun hashKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
