package com.companion.space.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.icon.AppIconLoadState
import com.companion.space.core.icon.IconDrawBounds
import com.companion.space.core.icon.InstalledAppIconCache
import com.companion.space.feature.settings.InstalledAppEntry
import com.companion.space.feature.settings.WhitelistAppSearch
import com.companion.space.ui.theme.BotanicalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class InstalledAppIconCacheAndWhitelistSearchTest {

    // -------------------------------------------------------------------------
    // 1. Botanical Monogram Fallback & 6-Hue Palette Verification
    // -------------------------------------------------------------------------

    @Test
    fun monogramFallback_extractsChineseOrPackageSegmentInitial_andUses6AccessibleSwatches() {
        assertEquals("微", InstalledAppIconCache.resolveAppMonogramChar(label = "微信", packageName = "com.tencent.mm"))
        assertEquals("哔", InstalledAppIconCache.resolveAppMonogramChar(label = "哔哩哔哩", packageName = "tv.danmaku.bili"))
        assertEquals("S", InstalledAppIconCache.resolveAppMonogramChar(label = "spotify", packageName = "com.spotify.music"))
        assertEquals("1", InstalledAppIconCache.resolveAppMonogramChar(label = " 12306 ", packageName = "com.MobileTicket"))
        assertEquals("网", InstalledAppIconCache.resolveAppMonogramChar(label = "「网易云音乐」", packageName = "com.netease.cloudmusic"))

        // When label is absent or falls back to raw package name, pick uppercased last segment initial
        assertEquals("B", InstalledAppIconCache.resolveAppMonogramChar(label = null, packageName = "com.foo.bar"))
        assertEquals("B", InstalledAppIconCache.resolveAppMonogramChar(label = "com.foo.bar", packageName = "com.foo.bar"))
        assertEquals("M", InstalledAppIconCache.resolveAppMonogramChar(label = "", packageName = "com.tencent.mm"))
        assertEquals("1", InstalledAppIconCache.resolveAppMonogramChar(label = "   ", packageName = "org.demo.123"))
        assertEquals("?", InstalledAppIconCache.resolveAppMonogramChar(label = "", packageName = "..."))

        // Deterministic mapping across 6 low-saturation botanical swatches with WCAG >= 4.5 contrast
        assertEquals(6, InstalledAppIconCache.BOTANICAL_MONOGRAM_SWATCHES.size)
        val idx1 = InstalledAppIconCache.monogramSwatchIndex("com.tencent.mm")
        val idx2 = InstalledAppIconCache.monogramSwatchIndex("COM.TENCENT.MM ")
        assertEquals(idx1, idx2)
        assertTrue(idx1 in 0 until 6)

        InstalledAppIconCache.BOTANICAL_MONOGRAM_SWATCHES.forEachIndexed { index, swatch ->
            val lightContrast = BotanicalPalette.contrastRatio(swatch.lightInk, swatch.lightBackground)
            val darkContrast = BotanicalPalette.contrastRatio(swatch.darkInk, swatch.darkBackground)
            assertTrue("Light monogram swatch #$index contrast $lightContrast < 4.5", lightContrast >= 4.5)
            assertTrue("Dark monogram swatch #$index contrast $darkContrast < 4.5", darkContrast >= 4.5)
        }
    }

    // -------------------------------------------------------------------------
    // 2. Negative Cache Idempotency (Icons & Labels)
    // -------------------------------------------------------------------------

    @Test
    fun negativeCache_isIdempotent_andPreventsRepeatedIpcForMissingPackages() = runTest {
        val cache = InstalledAppIconCache(ioDispatcher = Dispatchers.Unconfined)
        var clock = 1L
        val expiring = InstalledAppIconCache(ioDispatcher = Dispatchers.Unconfined, nowMs = { clock })
        val testPackage = "org.example.synthetic"
        expiring.recordVersion(testPackage, 1L, "zh")
        assertEquals(AppIconLoadState.Fallback, expiring.loadIconWithLoader(testPackage) { _, _ -> null })
        clock += 60_001L
        val restored = expiring.loadIconWithLoader(testPackage) { _, _ ->
            Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
        assertTrue(restored is AppIconLoadState.Loaded)
        expiring.recordVersion(testPackage, 2L, "zh")
        assertFalse(expiring.isCached(testPackage))
        expiring.seedInstalledLabels(listOf(testPackage to "已更新"))
        expiring.recordVersion(testPackage, 2L, "en")
        assertNull(expiring.peekLabel(testPackage))
        val iconLoaderCalls = AtomicInteger(0)
        val labelLoaderCalls = AtomicInteger(0)

        val missingPkg = "com.uninstalled.ghost.app"
        val first = cache.loadIconWithLoader(missingPkg, targetPx = 112) { _, _ ->
            iconLoaderCalls.incrementAndGet()
            null
        }
        assertEquals(AppIconLoadState.Fallback, first)
        assertEquals(1, iconLoaderCalls.get())
        assertTrue(cache.isNegativeCached(missingPkg))
        assertEquals(AppIconLoadState.Fallback, cache.peekState(missingPkg))

        // Repeated calls (including different casing/whitespace) MUST hit negative cache without invoking loader
        val second = cache.loadIconWithLoader("COM.UNINSTALLED.GHOST.APP ", targetPx = 112) { _, _ ->
            iconLoaderCalls.incrementAndGet()
            null
        }
        assertEquals(AppIconLoadState.Fallback, second)
        assertEquals(1, iconLoaderCalls.get())

        // Label negative cache is also idempotent and falls back to raw package name
        val label1 = cache.resolveLabelWithLoader(missingPkg) {
            labelLoaderCalls.incrementAndGet()
            null
        }
        val label2 = cache.resolveLabelWithLoader(missingPkg) {
            labelLoaderCalls.incrementAndGet()
            null
        }
        assertEquals(missingPkg, label1)
        assertEquals(missingPkg, label2)
        assertEquals(1, labelLoaderCalls.get())

        // Seeding a newly discovered installed label clears stale negative caches cleanly
        cache.seedInstalledLabels(listOf(missingPkg to "幽灵测试应用"))
        assertFalse(cache.isNegativeCached(missingPkg))
        assertEquals("幽灵测试应用", cache.peekLabel(missingPkg))
    }

    // -------------------------------------------------------------------------
    // 3. 4 MiB LRU Byte Cap, 112px Dimension Cap & Bounded Concurrency
    // -------------------------------------------------------------------------

    @Test
    fun lruCache_enforces4MiBByteBudget_112pxHardCap_andBoundedConcurrency() = runBlocking {
        assertEquals(4 * 1024 * 1024, InstalledAppIconCache.MAX_CACHE_BYTES)
        assertEquals(112, InstalledAppIconCache.MAX_ICON_PX)

        // Target px calculation from 40.dp across device densities
        assertEquals(40, InstalledAppIconCache.resolveIconTargetPx(density = 1.0f))
        assertEquals(80, InstalledAppIconCache.resolveIconTargetPx(density = 2.0f))
        assertEquals(112, InstalledAppIconCache.resolveIconTargetPx(density = 3.0f))
        assertEquals(112, InstalledAppIconCache.resolveIconTargetPx(density = 4.0f))
        assertEquals(36, InstalledAppIconCache.resolveIconTargetPx(density = 0.5f))
        assertEquals(40, InstalledAppIconCache.resolveIconTargetPx(density = Float.NaN))
        assertEquals(112, InstalledAppIconCache.clampIconTargetPx(512))

        val cache = InstalledAppIconCache(
            maxCacheBytes = InstalledAppIconCache.MAX_CACHE_BYTES,
            maxConcurrentDecodes = InstalledAppIconCache.MAX_CONCURRENT_DECODES,
            ioDispatcher = Dispatchers.Default,
        )
        assertEquals(4 * 1024 * 1024, cache.maxCacheByteSize())

        // Insert 100 distinct 112x112 bitmaps (~5.01 MiB total) and confirm strict <= 4 MiB ceiling + LRU eviction
        var observedMaxPx = 0
        for (i in 0 until 100) {
            val pkg = "com.example.app$i"
            val state = cache.loadIconWithLoader(pkg, targetPx = 256) { _, safePx ->
                observedMaxPx = maxOf(observedMaxPx, safePx)
                Bitmap.createBitmap(safePx, safePx, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
            assertTrue(state is AppIconLoadState.Loaded)
            assertTrue("Cache size ${cache.cachedByteSize()} exceeded 4 MiB", cache.cachedByteSize() <= cache.maxCacheByteSize())
        }
        assertEquals(112, observedMaxPx)
        // Oldest entry evicted while newest entry hits synchronously with O(1) peekState
        assertFalse("Oldest entry should have been evicted once 4 MiB ceiling was exceeded", cache.isCached("com.example.app0"))
        assertTrue("Newest entry should remain cached", cache.isCached("com.example.app99"))
        assertTrue(cache.peekState("com.example.app99") is AppIconLoadState.Loaded)

        // Verify Semaphore(4) caps concurrent IO decodes to <= 4
        val concurrencyCache = InstalledAppIconCache(
            maxCacheBytes = InstalledAppIconCache.MAX_CACHE_BYTES,
            maxConcurrentDecodes = 4,
            ioDispatcher = Dispatchers.IO,
        )
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val results = (1..16).map { idx ->
            async(Dispatchers.IO) {
                concurrencyCache.loadIconWithLoader("com.parallel.pkg$idx", targetPx = 64) { _, safePx ->
                    val current = inFlight.incrementAndGet()
                    peakInFlight.accumulateAndGet(current, ::maxOf)
                    try {
                        Thread.sleep(12)
                        Bitmap.createBitmap(safePx, safePx, Bitmap.Config.ARGB_8888).asImageBitmap()
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
            }
        }.awaitAll()

        assertTrue(results.all { it is AppIconLoadState.Loaded })
        assertTrue("Peak concurrent decodes ${peakInFlight.get()} must be <= 4", peakInFlight.get() <= 4)
    }

    // -------------------------------------------------------------------------
    // 4. AdaptiveIconDrawable, Non-Square Aspect Fit & PackageManager Integration
    // -------------------------------------------------------------------------

    @Test
    fun drawableRendering_preservesAspectRatio_supportsAdaptiveIcons_andLoadsFromPackageManager() = runBlocking {
        // Aspect-fit centering geometry
        assertEquals(
            IconDrawBounds(left = 0, top = 25, right = 100, bottom = 75),
            InstalledAppIconCache.computeCenteredAspectFitBounds(200, 100, 100),
        )
        assertEquals(
            IconDrawBounds(left = 25, top = 0, right = 75, bottom = 100),
            InstalledAppIconCache.computeCenteredAspectFitBounds(60, 120, 100),
        )
        assertEquals(
            IconDrawBounds(left = 0, top = 0, right = 112, bottom = 112),
            InstalledAppIconCache.computeCenteredAspectFitBounds(108, 108, 112),
        )
        assertEquals(
            IconDrawBounds(left = 0, top = 0, right = 112, bottom = 112),
            InstalledAppIconCache.computeCenteredAspectFitBounds(-1, -1, 112),
        )

        val context = ApplicationProvider.getApplicationContext<Context>()

        // AdaptiveIconDrawable renders cleanly and respects 112px hard cap
        val adaptive = AdaptiveIconDrawable(ColorDrawable(Color.GREEN), ColorDrawable(Color.WHITE))
        val adaptiveBmp = InstalledAppIconCache.renderDrawableToSquareBitmap(adaptive, targetPx = 300)
        assertEquals(112, adaptiveBmp.width)
        assertEquals(112, adaptiveBmp.height)
        assertEquals(Bitmap.Config.ARGB_8888, adaptiveBmp.config)
        adaptiveBmp.recycle()

        // Non-square legacy drawable renders without stretching and restores original bounds
        val wideBitmap = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
        val wideDrawable = BitmapDrawable(context.resources, wideBitmap)
        val originalBounds = Rect(1, 2, 3, 4)
        wideDrawable.bounds = originalBounds
        val renderedWide = InstalledAppIconCache.renderDrawableToSquareBitmap(wideDrawable, targetPx = 96)
        assertEquals(96, renderedWide.width)
        assertEquals(96, renderedWide.height)
        assertEquals(originalBounds, wideDrawable.bounds)
        renderedWide.recycle()
        wideBitmap.recycle()

        // Robolectric PackageManager end-to-end loadIcon + resolveLabel
        val shadowPm = shadowOf(context.packageManager)
        val pkg = "com.tencent.mm"
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            nonLocalizedLabel = "微信"
            icon = android.R.drawable.sym_def_app_icon
        }
        val pkgInfo = PackageInfo().apply {
            packageName = pkg
            applicationInfo = appInfo
        }
        shadowPm.installPackage(pkgInfo)
        shadowPm.setApplicationIcon(pkg, ColorDrawable(Color.rgb(7, 193, 96)))

        val cache = InstalledAppIconCache(ioDispatcher = Dispatchers.Unconfined)
        val loadedState = cache.loadIcon(context, pkg, targetPx = 180)
        assertTrue(loadedState is AppIconLoadState.Loaded)
        val loadedBmp = (loadedState as AppIconLoadState.Loaded).bitmap
        assertEquals(112, loadedBmp.width)
        assertEquals(112, loadedBmp.height)
        assertEquals("微信", cache.resolveLabel(context, pkg))

        // Uninstalled package gracefully falls back to raw package name & negative-caches icon
        val missing = "com.not.installed.demo"
        assertEquals(AppIconLoadState.Fallback, cache.loadIcon(context, missing, targetPx = 112))
        assertTrue(cache.isNegativeCached(missing))
        assertEquals(missing, cache.resolveLabel(context, missing))
    }

    // -------------------------------------------------------------------------
    // 5. Pinyin Initials Search (wx / zfb / bl), Polyphones, Dedup & Selected Sorting
    // -------------------------------------------------------------------------

    @Test
    fun whitelistSearch_hitsWxZfbBlAndPolyphones_deduplicatesAndPinsSelectedApps() {
        val apps = listOf(
            InstalledAppEntry("com.tencent.mm", "微信"),
            InstalledAppEntry("COM.TENCENT.MM", "com.tencent.mm"), // duplicate with weaker label
            InstalledAppEntry("com.tencent.wework", "企业微信"),
            InstalledAppEntry("com.eg.android.AlipayGphone", "支付宝"),
            InstalledAppEntry("tv.danmaku.bili", "哔哩哔哩"),
            InstalledAppEntry("com.netease.cloudmusic", "网易云音乐"),
            InstalledAppEntry("cmb.pb", "招商银行"),
            InstalledAppEntry("com.sdu.didi.psnger", "滴滴出行"),
            InstalledAppEntry("com.yaya.zone", "叮咚买菜"),
            InstalledAppEntry("com.tencent.qqmusic", "QQ音乐"),
            InstalledAppEntry("com.xingin.xhs", "小红书"),
        )

        // Core initials assertions: wx -> 微信, zfb -> 支付宝, bl -> 哔哩哔哩
        assertEquals("wx", WhitelistAppSearch.primaryInitials("微信"))
        assertEquals("zfb", WhitelistAppSearch.primaryInitials("支付宝"))
        assertEquals("blbl", WhitelistAppSearch.primaryInitials("哔哩哔哩"))

        val wxResults = WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "wx")
        assertEquals("com.tencent.mm", wxResults.first().packageName)
        assertTrue(wxResults.any { it.packageName == "com.tencent.wework" })

        val zfbResults = WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "zfb")
        assertEquals(listOf("com.eg.android.AlipayGphone"), zfbResults.map { it.packageName })

        val blResults = WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "bl")
        assertEquals(listOf("tv.danmaku.bili"), blResults.map { it.packageName })

        val blblResults = WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "blbl")
        assertEquals(listOf("tv.danmaku.bili"), blblResults.map { it.packageName })

        // Level-2 & polyphone & mixed ASCII/Chinese coverage
        assertEquals(
            "com.yaya.zone",
            WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "ddmc").first().packageName,
        )
        assertEquals(
            "com.netease.cloudmusic",
            WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "wyyyy").first().packageName,
        )
        assertEquals(
            "cmb.pb",
            WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "zsyh").first().packageName,
        )
        assertEquals(
            "com.sdu.didi.psnger",
            WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "ddcx").first().packageName,
        )
        assertEquals(
            "com.tencent.qqmusic",
            WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "qqyy").first().packageName,
        )
        assertEquals(
            "tv.danmaku.bili",
            WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "bili").first().packageName,
        )
        assertEquals(
            "com.eg.android.AlipayGphone",
            WhitelistAppSearch.buildDisplayList(apps, emptyList(), query = "alipay").first().packageName,
        )

        // Case-insensitive deduplication + manual uninstalled selected package retention + selected-first sorting
        val selected = listOf("tv.danmaku.bili", "com.custom.uninstalled", "COM.TENCENT.MM")
        val pinnedList = WhitelistAppSearch.buildDisplayList(
            installedApps = apps,
            selectedPackages = selected,
            query = "",
            pinSelectedFirst = true,
        )
        // 10 unique installed apps + 1 manually added uninstalled app = 11 total
        assertEquals(11, pinnedList.size)
        assertEquals(1, pinnedList.count { it.packageName.equals("com.tencent.mm", ignoreCase = true) })
        assertEquals("微信", pinnedList.first { it.packageName.equals("com.tencent.mm", ignoreCase = true) }.label)

        // First 3 entries MUST be the 3 selected packages when pinSelectedFirst = true
        val topThreeKeys = pinnedList.take(3).map { it.packageName.lowercase() }.toSet()
        assertEquals(
            setOf("tv.danmaku.bili", "com.custom.uninstalled", "com.tencent.mm"),
            topThreeKeys,
        )

        // When pinSelectedFirst = false, alphabetical label ordering applies instead of pinning
        val unpinnedList = WhitelistAppSearch.buildDisplayList(
            installedApps = apps,
            selectedPackages = selected,
            query = "",
            pinSelectedFirst = false,
        )
        assertEquals(11, unpinnedList.size)
        assertEquals("com.custom.uninstalled", unpinnedList.first().packageName) // 'c' precedes 'q' & CJK
        assertEquals("com.tencent.qqmusic", unpinnedList[1].packageName) // "qq音乐" precedes CJK
    }

    // -------------------------------------------------------------------------
    // 6. Zero New Permissions Guard
    // -------------------------------------------------------------------------

    @Test
    fun manifest_preservesExistingLauncherQueries_andAddsZeroSensitivePermissions() {
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).first { it.exists() }.readText()

        assertTrue(manifest.contains("android.intent.action.MAIN"))
        assertTrue(manifest.contains("android.intent.category.LAUNCHER"))
        assertFalse(
            "MUST NOT declare sensitive QUERY_ALL_PACKAGES permission",
            manifest.contains("QUERY_ALL_PACKAGES"),
        )
    }
}
