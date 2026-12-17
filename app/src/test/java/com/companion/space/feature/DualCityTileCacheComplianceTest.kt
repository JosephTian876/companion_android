package com.companion.space.feature

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.AuthState
import com.companion.space.data.repository.AuthRepository
import com.companion.space.feature.map.DualCityTileLoader
import com.companion.space.feature.map.DualCityTileMapMath
import com.companion.space.feature.map.TileCacheStorage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * PR-A3 compliance tests for Esri (memory-only <=30 min TTL, zero disk writes)
 * and OpenStreetMap (<=7 day TTL with automatic expiry cleanup & re-fetch).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DualCityTileCacheComplianceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun tileCachePolicy_classifiesEsriAsMemoryOnly30Min_andOsmAsDisk7Days() {
        val esriDirectLight = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/4/6/12"
        val esriDirectDark = "https://SERVER.ARCGISONLINE.COM/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/4/6/12"
        val esriGateway = "http://192.168.1.8:6322/map/api/tiles/esri_satellite/4/12/6"
        val osmDirect = "https://tile.openstreetmap.org/4/12/6.png"
        val osmGateway = "http://192.168.1.8:6322/map/api/tiles/osm/4/12/6"

        for (esriUrl in listOf(esriDirectLight, esriDirectDark, esriGateway)) {
            assertTrue("Expected Esri URL match for $esriUrl", DualCityTileMapMath.isEsriTileUrl(esriUrl))
            val policy = DualCityTileMapMath.resolveTileCachePolicy(esriUrl)
            assertEquals("© Esri", policy.attribution)
            assertEquals(TileCacheStorage.MEMORY_ONLY, policy.storage)
            assertEquals(DualCityTileMapMath.ESRI_MEMORY_TTL_MS, policy.ttlMs)
            assertEquals(30L * 60L * 1000L, policy.ttlMs)
            // Upstream Cache-Control cannot extend Esri TTL beyond 30 minutes
            assertEquals(
                DualCityTileMapMath.ESRI_MEMORY_TTL_MS,
                DualCityTileMapMath.resolveEffectiveTileTtlMs(policy, "public, max-age=86400", null, 1_700_000_000_000L),
            )
            assertEquals(
                600_000L,
                DualCityTileMapMath.resolveEffectiveTileTtlMs(policy, "public, max-age=600", null, 1_700_000_000_000L),
            )
            assertEquals(
                0L,
                DualCityTileMapMath.resolveEffectiveTileTtlMs(policy, "no-store", null, 1_700_000_000_000L),
            )
        }

        for (osmUrl in listOf(osmDirect, osmGateway)) {
            assertFalse("Expected non-Esri URL for $osmUrl", DualCityTileMapMath.isEsriTileUrl(osmUrl))
            val policy = DualCityTileMapMath.resolveTileCachePolicy(osmUrl)
            assertEquals("© OpenStreetMap contributors", policy.attribution)
            assertEquals(TileCacheStorage.MEMORY_AND_DISK, policy.storage)
            assertEquals(DualCityTileMapMath.OSM_DISK_TTL_MS, policy.ttlMs)
            assertEquals(7L * 24L * 60L * 60L * 1000L, policy.ttlMs)
            // Upstream Cache-Control cannot extend OSM TTL beyond 7 days
            assertEquals(
                DualCityTileMapMath.OSM_DISK_TTL_MS,
                DualCityTileMapMath.resolveEffectiveTileTtlMs(policy, "public, max-age=2592000", null, 1_700_000_000_000L),
            )
            assertEquals(
                3_600_000L,
                DualCityTileMapMath.resolveEffectiveTileTtlMs(policy, "public, max-age=3600", null, 1_700_000_000_000L),
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun esriDirectAndGatewayTiles_neverWriteToDisk_andExpireFromMemoryAfter30Minutes() = runBlocking {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val isolatedCacheDir = tempFolder.newFolder("esri_cache")
        val testContext = object : ContextWrapper(baseContext) {
            override fun getCacheDir(): File = isolatedCacheDir
        }
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "esri_tile_prefs.preferences_pb") },
        )
        val privacyStore = PrivacySettingsStore(ds)
        val pairingId = "pair-esri-1"
        privacyStore.update { it.copy(pairingId = pairingId, externalMapTiles = true) }

        val gatewayUrl = "http://192.168.1.9:6322"
        val authRepo = mockk<AuthRepository>(relaxed = true)
        every { authRepo.authState } returns MutableStateFlow(AuthState(pairingId = pairingId))
        every { authRepo.peekCachedGatewayBaseUrl() } returns gatewayUrl
        coEvery { authRepo.getActiveSessionToken() } returns "tok-esri"

        val tilePng = createSolidPng(Color.rgb(40, 80, 120))
        val requestedUrls = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "image/png")
                    .header("Cache-Control", "public, max-age=86400")
                    .body(tilePng.toResponseBody("image/png".toMediaType()))
                    .build()
            }
            .build()

        val nowMs = AtomicLong(1_700_000_000_000L)
        val loader = DualCityTileLoader(
            context = testContext,
            okHttpClient = client,
            authRepository = authRepo,
            privacy = privacyStore,
            clockMs = { nowMs.get() },
        )

        try {
            // 1. Direct external Esri tile (unpaired gatewayBaseUrl = null, allowExternal = true)
            val firstDirect = loader.loadTile(4, 12, 6, gatewayBaseUrl = null, isDarkTheme = false, pairingId = pairingId, allowExternal = true)
            assertNotNull(firstDirect)
            assertEquals("© Esri", firstDirect!!.attribution)
            assertEquals(1, requestedUrls.size)
            assertTrue(requestedUrls.last().startsWith("https://server.arcgisonline.com/"))

            val diskDir = File(isolatedCacheDir, DualCityTileLoader.DISK_CACHE_DIR_NAME)
            assertTrue(
                "Esri direct tile MUST NEVER write to disk cache, found: ${diskDir.listFiles()?.toList()}",
                diskDir.listFiles().orEmpty().isEmpty(),
            )

            // Within 30m TTL -> served from memory cache (0 extra network calls, still 0 disk files)
            nowMs.addAndGet(29L * 60L * 1000L)
            val cachedDirect = loader.loadTile(4, 12, 6, gatewayBaseUrl = null, isDarkTheme = false, pairingId = pairingId, allowExternal = true)
            assertNotNull(cachedDirect)
            assertEquals(1, requestedUrls.size)
            assertTrue(diskDir.listFiles().orEmpty().isEmpty())

            // Past 30m TTL -> memory entry expires and re-fetches from Esri, STILL 0 disk files!
            nowMs.addAndGet(2L * 60L * 1000L)
            val refreshedDirect = loader.loadTile(4, 12, 6, gatewayBaseUrl = null, isDarkTheme = false, pairingId = pairingId, allowExternal = true)
            assertNotNull(refreshedDirect)
            assertEquals(2, requestedUrls.size)
            assertTrue(diskDir.listFiles().orEmpty().isEmpty())

            // 2. Paired gateway /esri_satellite/ tile (dark theme picks gateway esri_satellite first)
            val firstGatewayEsri = loader.loadTile(5, 10, 8, gatewayBaseUrl = gatewayUrl, isDarkTheme = true, pairingId = pairingId, allowExternal = false)
            assertNotNull(firstGatewayEsri)
            assertEquals("© Esri", firstGatewayEsri!!.attribution)
            assertTrue(requestedUrls.last().contains("/esri_satellite/"))
            assertTrue(
                "Gateway /esri_satellite/ tile MUST NEVER write to disk cache, found: ${diskDir.listFiles()?.toList()}",
                diskDir.listFiles().orEmpty().isEmpty(),
            )

            // Past 30m TTL -> gateway /esri_satellite/ also expires from memory and re-fetches, 0 disk files
            nowMs.addAndGet(31L * 60L * 1000L)
            val refreshedGatewayEsri = loader.loadTile(5, 10, 8, gatewayBaseUrl = gatewayUrl, isDarkTheme = true, pairingId = pairingId, allowExternal = false)
            assertNotNull(refreshedGatewayEsri)
            assertEquals(4, requestedUrls.size)
            assertTrue(diskDir.listFiles().orEmpty().isEmpty())
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun osmTiles_cacheOnDiskWithin7Days_expireAndRefetchAfter7Days_andAutoPruneStaleFiles() = runBlocking {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val isolatedCacheDir = tempFolder.newFolder("osm_cache")
        val testContext = object : ContextWrapper(baseContext) {
            override fun getCacheDir(): File = isolatedCacheDir
        }
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "osm_tile_prefs.preferences_pb") },
        )
        val privacyStore = PrivacySettingsStore(ds)
        val pairingId = "pair-osm-1"
        privacyStore.update { it.copy(pairingId = pairingId, externalMapTiles = true) }

        val gatewayUrl = "http://192.168.1.9:6322"
        val authRepo = mockk<AuthRepository>(relaxed = true)
        every { authRepo.authState } returns MutableStateFlow(AuthState(pairingId = pairingId))
        every { authRepo.peekCachedGatewayBaseUrl() } returns gatewayUrl
        coEvery { authRepo.getActiveSessionToken() } returns "tok-osm"

        val tilePngV1 = createSolidPng(Color.rgb(30, 120, 70))
        val tilePngV2 = createSolidPng(Color.rgb(180, 90, 40))
        val requestedUrls = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                val payload = if (requestedUrls.size <= 1) tilePngV1 else tilePngV2
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "image/png")
                    .body(payload.toResponseBody("image/png".toMediaType()))
                    .build()
            }
            .build()

        val nowMs = AtomicLong(1_700_000_000_000L)
        val diskDir = File(isolatedCacheDir, DualCityTileLoader.DISK_CACHE_DIR_NAME)

        fun newLoader() = DualCityTileLoader(
            context = testContext,
            okHttpClient = client,
            authRepository = authRepo,
            privacy = privacyStore,
            clockMs = { nowMs.get() },
        )

        try {
            // P2-5: Verify clean v4_osm directory migration purges any legacy v3 directory containing old Esri tiles!
            assertEquals("dual_city_tiles_v4_osm", DualCityTileLoader.DISK_CACHE_DIR_NAME)
            val legacyV3Dir = File(isolatedCacheDir, DualCityTileLoader.LEGACY_DISK_CACHE_DIR_NAME).apply { mkdirs() }
            val legacyEsriTile = File(legacyV3Dir, "stale_esri_without_meta.png").apply { writeBytes(tilePngV1) }
            assertTrue(legacyEsriTile.isFile)

            // Seed an 8-day-old expired legacy OSM file + 1-day-old valid OSM file to verify auto-cleanup
            diskDir.mkdirs()
            val stalePng = File(diskDir, "stale_legacy_osm.png").apply {
                writeBytes(tilePngV1)
                setLastModified(nowMs.get() - 8L * 24L * 60L * 60L * 1000L)
            }
            val freshNeighborPng = File(diskDir, "fresh_neighbor_osm.png").apply {
                writeBytes(tilePngV1)
                setLastModified(nowMs.get() - 1L * 24L * 60L * 60L * 1000L)
            }

            // 1. First load fetches OSM tile from gateway, writes .png + .meta atomically, and purges legacy v3 dir
            val loader1 = newLoader()
            val firstOsm = loader1.loadTile(4, 12, 6, gatewayBaseUrl = gatewayUrl, isDarkTheme = false, pairingId = pairingId, allowExternal = false)
            assertNotNull(firstOsm)
            assertFalse("Legacy dual_city_tiles_v3 dir must be purged to guarantee zero Esri residue", legacyV3Dir.exists())
            assertTrue("Atomic disk write must leave zero leftover .tmp files", diskDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
            assertEquals("© OpenStreetMap contributors", firstOsm!!.attribution)
            assertEquals(1, requestedUrls.size)
            assertTrue(requestedUrls.first().contains("/map/api/tiles/osm/"))
            assertFalse("Expired 8-day-old OSM tile must be auto-pruned", stalePng.exists())
            assertTrue("Fresh 1-day-old OSM tile should remain cached", freshNeighborPng.exists())
            assertTrue("Timestamp metadata sidecar must be recorded for OSM tiles", diskDir.listFiles().orEmpty().any { it.name.endsWith(".meta") })

            // 2. Simulate cold restart (new loader with empty memory cache) 3 days later -> hits disk cache, 0 network calls!
            nowMs.addAndGet(3L * 24L * 60L * 60L * 1000L)
            val loader2 = newLoader()
            val diskHit = loader2.loadTile(4, 12, 6, gatewayBaseUrl = gatewayUrl, isDarkTheme = false, pairingId = pairingId, allowExternal = false)
            assertNotNull(diskHit)
            assertEquals(1, requestedUrls.size)
            assertEquals(Color.rgb(30, 120, 70), diskHit!!.bitmap.getPixel(32, 32))

            // 3. Advance past 7-day TTL (now at +7 days + 1 min) -> disk entry expires, deletes old cache, re-fetches V2!
            nowMs.addAndGet(4L * 24L * 60L * 60L * 1000L + 60_000L)
            val loader3 = newLoader()
            val refreshed = loader3.loadTile(4, 12, 6, gatewayBaseUrl = gatewayUrl, isDarkTheme = false, pairingId = pairingId, allowExternal = false)
            assertNotNull(refreshed)
            assertEquals("Expired OSM tile (>7 days) must trigger network re-fetch", 2, requestedUrls.size)
            assertEquals(Color.rgb(180, 90, 40), refreshed!!.bitmap.getPixel(32, 32))
            assertFalse("Neighbor OSM tile now >8 days old must also be cleaned up", freshNeighborPng.exists())
        } finally {
            dsScope.cancel()
        }
    }

    private fun createSolidPng(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val out = ByteArrayOutputStream()
        check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        bmp.recycle()
        return out.toByteArray()
    }
}
