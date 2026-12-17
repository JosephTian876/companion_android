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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

internal data class RasterTile(val bitmap: Bitmap, val attribution: String)

/**
 * Cache and coalesce by pairing and actual source, enforcing provider tile-usage terms:
 * - Esri (`server.arcgisonline.com` / `/esri_satellite/`): strictly memory-only with <=30 min TTL (zero disk writes).
 * - OpenStreetMap / open tiles: memory + timestamped disk cache with <=7 day TTL and automatic expiry cleanup.
 */
@Singleton
class DualCityTileLoader internal constructor(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val authRepository: AuthRepository,
    private val privacy: PrivacySettingsStore,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        authRepository: AuthRepository,
        privacy: PrivacySettingsStore,
    ) : this(context, okHttpClient, authRepository, privacy, System::currentTimeMillis)

    private val tileClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .cache(null)
            .followRedirects(false)
            .connectTimeout(5L, TimeUnit.SECONDS)
            .readTimeout(8L, TimeUnit.SECONDS)
            .build()
    }

    private data class CachedMemoryTile(
        val bitmap: Bitmap,
        val expiresAtMs: Long,
    )

    private data class DownloadedTile(
        val bytes: ByteArray,
        val cacheControl: String?,
        val expires: String?,
    )

    private val memoryCache = object : LruCache<String, CachedMemoryTile>(12 * 1024) {
        override fun sizeOf(key: String, value: CachedMemoryTile): Int = (value.bitmap.byteCount / 1024).coerceAtLeast(1)
    }

    private class RequestGroup(val result: Deferred<Bitmap?>, var users: Int = 0)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val slots = Semaphore(4)
    private val requests = mutableMapOf<String, RequestGroup>()
    private val diskCacheDir by lazy { File(context.cacheDir, DISK_CACHE_DIR_NAME) }
    private val legacyCacheCleaned = AtomicBoolean(false)
    private val tempFileSeq = AtomicLong(0L)
    private var diskBytes = -1L
    private var lastDiskSweepAtMs = Long.MIN_VALUE

    private fun purgeLegacyEsriCacheDirIfNeeded() {
        if (!legacyCacheCleaned.compareAndSet(false, true)) return
        runCatching {
            val legacyDir = File(context.cacheDir, LEGACY_DISK_CACHE_DIR_NAME)
            if (legacyDir.exists()) {
                legacyDir.deleteRecursively()
            }
        }
    }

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
            val policy = DualCityTileMapMath.resolveTileCachePolicy(url)
            val key = "$pairingId|$url"
            val bitmap = getFreshMemoryTile(key, clockMs())
                ?: fetchShared(key, url, gateway, pairingId, policy)
                ?: continue
            if (pairingId != authRepository.authState.value.pairingId) return null
            return RasterTile(bitmap, policy.attribution)
        }
        return null
    }

    private fun getFreshMemoryTile(key: String, nowMs: Long): Bitmap? {
        val cached = memoryCache.get(key) ?: return null
        if (nowMs >= cached.expiresAtMs) {
            memoryCache.remove(key)
            return null
        }
        return cached.bitmap
    }

    private suspend fun fetchShared(
        key: String,
        url: String,
        gateway: String?,
        pairingId: String,
        policy: TileCachePolicy,
    ): Bitmap? {
        val group = synchronized(requests) {
            requests.getOrPut(key) {
                RequestGroup(scope.async {
                    slots.withPermit {
                        purgeLegacyEsriCacheDirIfNeeded()
                        val nowMs = clockMs()
                        getFreshMemoryTile(key, nowMs)?.let { return@withPermit it }
                        val file = File(diskCacheDir, hashKey(key) + ".png")
                        val cached = if (policy.storage == TileCacheStorage.MEMORY_AND_DISK) {
                            readFreshDiskTile(file, policy, nowMs)
                        } else {
                            // Esri tiles must stay strictly memory-only; remove any legacy disk file if present.
                            deleteDiskTile(file)
                            null
                        }
                        val resolved = cached ?: download(url, gateway, pairingId, policy, file)
                        resolved?.also { entry ->
                            if (entry.expiresAtMs > clockMs()) {
                                memoryCache.put(key, entry)
                            }
                        }?.bitmap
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

    private suspend fun download(
        url: String,
        gateway: String?,
        pairingId: String,
        policy: TileCachePolicy,
        file: File,
    ): CachedMemoryTile? {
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
        val downloaded = readTile(builder.build()) ?: return null
        val bytes = downloaded.bytes
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth !in 64..1024 || size.outHeight !in 64..1024) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null

        val fetchedAtMs = clockMs()
        val effectiveTtlMs = DualCityTileMapMath.resolveEffectiveTileTtlMs(
            policy = policy,
            cacheControlHeader = downloaded.cacheControl,
            expiresHeader = downloaded.expires,
            nowMs = fetchedAtMs,
        )
        val expiresAtMs = fetchedAtMs + effectiveTtlMs
        if (policy.storage == TileCacheStorage.MEMORY_AND_DISK && effectiveTtlMs > 0L) {
            runCatching { saveToDisk(file, bytes, fetchedAtMs, expiresAtMs) }
        }
        return CachedMemoryTile(bitmap, expiresAtMs)
    }

    private suspend fun readTile(request: Request): DownloadedTile? = suspendCancellableCoroutine { continuation ->
        val call = tileClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
            override fun onResponse(call: Call, response: Response) {
                val downloaded = runCatching {
                    response.use {
                        val body = it.body ?: return@use null
                        if (!it.isSuccessful || body.source().request(2 * 1024 * 1024L + 1L)) return@use null
                        DownloadedTile(
                            bytes = body.source().readByteArray(),
                            cacheControl = it.header("Cache-Control"),
                            expires = it.header("Expires"),
                        )
                    }
                }.getOrNull()
                continuation.resume(downloaded)
            }
        })
    }

    private fun readFreshDiskTile(file: File, policy: TileCachePolicy, nowMs: Long): CachedMemoryTile? {
        purgeLegacyEsriCacheDirIfNeeded()
        if (!diskCacheDir.isDirectory) return null
        val snapshot: Pair<ByteArray, Long> = synchronized(this) {
            if (!file.isFile) return null
            val (writtenAtMs, boundedExpiryMs) = readDiskTimestamps(file, policy.ttlMs) ?: run {
                deleteDiskTileLocked(file)
                return null
            }
            if (isDiskTileExpired(writtenAtMs, boundedExpiryMs, policy.ttlMs, nowMs)) {
                deleteDiskTileLocked(file)
                return null
            }
            val bytes = runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: run {
                deleteDiskTileLocked(file)
                return null
            }
            bytes to boundedExpiryMs
        }
        val bitmap = BitmapFactory.decodeByteArray(snapshot.first, 0, snapshot.first.size)
        if (bitmap == null) {
            deleteDiskTile(file)
            return null
        }
        return CachedMemoryTile(bitmap, snapshot.second)
    }

    @Synchronized
    internal fun pruneExpiredDiskTiles(nowMs: Long = clockMs()): Int {
        if (!diskCacheDir.isDirectory) {
            diskBytes = 0L
            lastDiskSweepAtMs = nowMs
            return 0
        }
        var removed = 0
        val files = diskCacheDir.listFiles().orEmpty()
        val pngFiles = files.filter { it.isFile && it.name.endsWith(".png") }
        val activePngBasenames = HashSet<String>(pngFiles.size)
        for (png in pngFiles) {
            val timestamps = readDiskTimestamps(png, DualCityTileMapMath.OSM_DISK_TTL_MS)
            val expired = timestamps == null || isDiskTileExpired(
                writtenAtMs = timestamps.first,
                expiresAtMs = timestamps.second,
                maxTtlMs = DualCityTileMapMath.OSM_DISK_TTL_MS,
                nowMs = nowMs,
            )
            if (expired) {
                if (deleteDiskTileLocked(png)) removed++
            } else {
                activePngBasenames += png.nameWithoutExtension
            }
        }
        for (file in files) {
            if (file.isFile && (file.name.endsWith(".tmp") || (file.name.endsWith(".meta") && file.nameWithoutExtension !in activePngBasenames))) {
                file.delete()
            }
        }
        diskBytes = diskCacheDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
        lastDiskSweepAtMs = nowMs
        return removed
    }

    @Synchronized
    private fun saveToDisk(file: File, bytes: ByteArray, writtenAtMs: Long, expiresAtMs: Long) {
        purgeLegacyEsriCacheDirIfNeeded()
        if (!diskCacheDir.isDirectory) diskCacheDir.mkdirs()
        if (diskBytes < 0L || lastDiskSweepAtMs == Long.MIN_VALUE || (writtenAtMs - lastDiskSweepAtMs) >= DISK_SWEEP_INTERVAL_MS) {
            pruneExpiredDiskTiles(writtenAtMs)
        }
        val metaFile = metaFileFor(file)
        val previous = (if (file.isFile) file.length() else 0L) + (if (metaFile.isFile) metaFile.length() else 0L)
        writeBytesAtomically(file, bytes, writtenAtMs)
        writeBytesAtomically(metaFile, "$writtenAtMs:$expiresAtMs".toByteArray(Charsets.UTF_8), writtenAtMs)
        diskBytes += file.length() + metaFile.length() - previous
        if (diskBytes <= DISK_LIMIT_BYTES) return
        diskCacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".png") }
            ?.sortedBy { readDiskTimestamps(it, DualCityTileMapMath.OSM_DISK_TTL_MS)?.first ?: it.lastModified() }
            ?.forEach {
                if (diskBytes <= DISK_LIMIT_BYTES * 3 / 4) return
                deleteDiskTileLocked(it)
            }
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray, modifiedAtMs: Long) {
        val parent = target.parentFile ?: diskCacheDir
        val tmp = File(parent, "${target.name}.${tempFileSeq.incrementAndGet()}.tmp")
        try {
            tmp.writeBytes(bytes)
            runCatching { tmp.setLastModified(modifiedAtMs) }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Throwable) {
                try {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } catch (_: Throwable) {
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        runCatching { target.setLastModified(modifiedAtMs) }
                    }
                }
            }
        } finally {
            if (tmp.exists()) {
                runCatching { tmp.delete() }
            }
        }
    }

    @Synchronized
    private fun deleteDiskTile(file: File) {
        if (!diskCacheDir.isDirectory) return
        deleteDiskTileLocked(file)
    }

    private fun deleteDiskTileLocked(file: File): Boolean {
        val metaFile = metaFileFor(file)
        var deletedAny = false
        if (file.isFile) {
            val len = file.length()
            if (file.delete()) {
                if (diskBytes >= 0L) diskBytes = (diskBytes - len).coerceAtLeast(0L)
                deletedAny = true
            }
        }
        if (metaFile.isFile) {
            val len = metaFile.length()
            if (metaFile.delete()) {
                if (diskBytes >= 0L) diskBytes = (diskBytes - len).coerceAtLeast(0L)
                deletedAny = true
            }
        }
        return deletedAny
    }

    private fun readDiskTimestamps(file: File, maxTtlMs: Long): Pair<Long, Long>? {
        val metaFile = metaFileFor(file)
        if (metaFile.isFile) {
            val parsed = runCatching { metaFile.readText(Charsets.UTF_8).trim() }.getOrNull()
            val parts = parsed?.split(':')
            if (parts != null && parts.size == 2) {
                val written = parts[0].toLongOrNull()
                val expires = parts[1].toLongOrNull()
                if (written != null && expires != null && written > 0L && expires >= written) {
                    return written to minOf(expires, written + maxTtlMs)
                }
            }
        }
        val modified = file.lastModified()
        return if (modified > 0L) modified to (modified + maxTtlMs) else null
    }

    private fun isDiskTileExpired(writtenAtMs: Long, expiresAtMs: Long, maxTtlMs: Long, nowMs: Long): Boolean =
        writtenAtMs <= 0L || nowMs >= expiresAtMs || (nowMs - writtenAtMs) >= maxTtlMs

    private fun metaFileFor(file: File): File = File(file.parentFile, file.nameWithoutExtension + ".meta")

    private fun hashKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        internal const val LEGACY_DISK_CACHE_DIR_NAME = "dual_city_tiles_v3"
        internal const val DISK_CACHE_DIR_NAME = "dual_city_tiles_v4_osm"
        private const val DISK_LIMIT_BYTES = 28L * 1024L * 1024L
        private const val DISK_SWEEP_INTERVAL_MS = 10L * 60L * 1000L
    }
}
