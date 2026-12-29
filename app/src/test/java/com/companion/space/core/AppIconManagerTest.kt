package com.companion.space.core

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.companion.space.core.model.PrivacySettings
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.settings.AppearanceConflict
import com.companion.space.feature.settings.AppearanceMediaStore
import com.companion.space.feature.settings.CropFrame
import com.companion.space.feature.settings.LocalMediaCropTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.LauncherAliasBridge
import com.companion.space.core.icon.PinIconResult
import com.companion.space.core.icon.PinnedShortcutBridge
import com.companion.space.core.network.CompanionAvatarSyncer
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppIconManagerTest {

    @Test
    fun switchPreset_enablesTargetAliasFirst_thenDisablesOthers_andNeverTouchesMainActivity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recordedCalls = mutableListOf<Pair<ComponentName, Boolean>>()
        val enabledMap = mutableMapOf<ComponentName, Boolean>()

        val aliasBridge = object : LauncherAliasBridge {
            override fun setEnabled(component: ComponentName, enabled: Boolean) {
                recordedCalls += component to enabled
                enabledMap[component] = enabled
            }

            override fun isExplicitlyEnabled(component: ComponentName): Boolean =
                enabledMap[component] == true
        }
        val shortcutBridge = object : PinnedShortcutBridge {
            override fun isPinSupported(): Boolean = true
            override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
        }

        val manager = AppIconManager(context, aliasBridge, shortcutBridge)
        val result = manager.switchPreset(AppIconPreset.STARLIGHT)

        assertTrue(result.isSuccess)
        // ZERO foreground setComponentEnabledSetting calls (prevents MIUI/HyperOS foreground crash!)
        assertTrue("Foreground switchPreset must NOT call setComponentEnabledSetting", recordedCalls.isEmpty())
        assertEquals(AppIconPreset.STARLIGHT, manager.getCurrentPreset())
        assertEquals(AppIconPreset.STARLIGHT, manager.getPendingPreset())

        // Background apply performs minimal diff: target enabled FIRST, only active old alias disabled, never MainActivity
        val applied = manager.applyPendingPresetIfNeeded()
        assertTrue(applied is com.companion.space.core.icon.PendingIconApplyResult.Applied)
        assertTrue(recordedCalls.isNotEmpty())

        // CRITICAL SAFETY RULE: First call MUST enable the target alias!
        val firstCall = recordedCalls.first()
        assertEquals(AppIconPreset.STARLIGHT.componentName(context.packageName), firstCall.first)
        assertTrue("Target alias MUST be enabled before disabling others", firstCall.second)

        // Remaining calls MUST disable only active other aliases, never MainActivity
        val remaining = recordedCalls.drop(1)
        assertTrue(remaining.all { !it.second })
        assertTrue(recordedCalls.none { it.first.className.endsWith(".MainActivity") })

        // Active preset persists & pending cleared cleanly
        assertEquals(AppIconPreset.STARLIGHT, manager.getCurrentPreset())
        assertNull(manager.getPendingPreset())
    }

    @Test
    fun allNineBuiltInIconPresets_haveUniqueAliases_existInManifest_andSwitchSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(9, AppIconPreset.entries.size)
        assertEquals(9, AppIconPreset.entries.map { it.id }.toSet().size)
        assertEquals(9, AppIconPreset.entries.map { it.aliasSuffix }.toSet().size)

        assertEquals(".StarlightAlias", AppIconPreset.STARLIGHT_GLOW.aliasSuffix)
        assertEquals("星韵微光", AppIconPreset.STARLIGHT_GLOW.title)

        assertEquals(".ClassicCompanionIconAlias", AppIconPreset.CLASSIC_COMPANION.aliasSuffix)
        assertEquals("经典星缘", AppIconPreset.CLASSIC_COMPANION.title)
        assertNotNull(AppIconPreset.CLASSIC_COMPANION.previewDrawableRes)

        assertEquals(".KazusaCompanionIconAlias", AppIconPreset.KAZUSA_COMPANION.aliasSuffix)
        assertEquals("冬马和纱", AppIconPreset.KAZUSA_COMPANION.title)
        assertNotNull(AppIconPreset.KAZUSA_COMPANION.previewDrawableRes)

        val manifestFile = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
            .first { it.exists() }
        val manifestText = manifestFile.readText()
        AppIconPreset.entries.forEach { preset ->
            assertTrue(
                "AndroidManifest.xml must declare <activity-alias android:name=\"${preset.aliasSuffix}\">",
                manifestText.contains("android:name=\"${preset.aliasSuffix}\""),
            )
        }

        val enabledMap = mutableMapOf<ComponentName, Boolean>()
        val calls = mutableListOf<Pair<ComponentName, Boolean>>()
        val manager = AppIconManager(
            context = context,
            aliasBridge = object : LauncherAliasBridge {
                override fun setEnabled(component: ComponentName, enabled: Boolean) {
                    calls += component to enabled
                    enabledMap[component] = enabled
                }

                override fun isExplicitlyEnabled(component: ComponentName): Boolean =
                    enabledMap[component] == true
            },
            shortcutBridge = object : PinnedShortcutBridge {
                override fun isPinSupported(): Boolean = true
                override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
            },
        )

        listOf(
            AppIconPreset.STARLIGHT_GLOW,
            AppIconPreset.CLASSIC_COMPANION,
            AppIconPreset.KAZUSA_COMPANION,
        ).forEach { target ->
            calls.clear()
            val res = manager.switchPreset(target)
            assertTrue(res.isSuccess)
            assertTrue("Foreground switch must stay silent", calls.isEmpty())
            assertEquals(target, manager.getCurrentPreset())

            val bgApplied = manager.applyPendingPresetIfNeeded()
            assertTrue(bgApplied is com.companion.space.core.icon.PendingIconApplyResult.Applied)
            assertEquals(target.componentName(context.packageName), calls.first().first)
            assertTrue(calls.first().second)
            assertTrue(calls.drop(1).all { !it.second })
            assertEquals(target, manager.getCurrentPreset())
            assertNull(manager.getPendingPreset())
        }
    }

    @Test
    fun createAdaptiveIconBitmap_centerCropsLandscapeAndPortraitTo256Square() {
        val landscape = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(45, 106, 79))
        }
        val portrait = Bitmap.createBitmap(180, 360, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(182, 123, 62))
        }

        val outLandscape = AppIconManager.createAdaptiveIconBitmap(landscape, 256)
        val outPortrait = AppIconManager.createAdaptiveIconBitmap(portrait, 256)

        assertNotNull(outLandscape)
        assertEquals(256, outLandscape.width)
        assertEquals(256, outLandscape.height)
        assertEquals(Bitmap.Config.ARGB_8888, outLandscape.config)

        assertNotNull(outPortrait)
        assertEquals(256, outPortrait.width)
        assertEquals(256, outPortrait.height)

        landscape.recycle()
        portrait.recycle()
        outLandscape.recycle()
        outPortrait.recycle()
    }

    @Test
    fun createCompanionAvatarAdaptiveBitmap_rendersFullBleedOpaqueSquareWithoutBorders() {
        val avatarColor = Color.rgb(220, 140, 150)
        val portrait = Bitmap.createBitmap(180, 320, Bitmap.Config.ARGB_8888).apply {
            eraseColor(avatarColor)
        }
        val landscape = Bitmap.createBitmap(420, 210, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(90, 150, 130))
        }

        val fullBleedPortrait = AppIconManager.createCompanionAvatarAdaptiveBitmap(portrait, 256)
        val fullBleedLandscape = AppIconManager.createCompanionAvatarAdaptiveBitmap(landscape, 999)

        assertEquals(256, fullBleedPortrait.width)
        assertEquals(256, fullBleedPortrait.height)
        assertEquals(Bitmap.Config.ARGB_8888, fullBleedPortrait.config)
        assertFalse(fullBleedPortrait.isRecycled)
        assertFalse("Source bitmap must remain intact for caller", portrait.isRecycled)

        // Outer adaptive bleed corner uses opaque full-bleed source pixels (never transparent or white border)
        val outerCorner = fullBleedPortrait.getPixel(4, 4)
        assertEquals(255, Color.alpha(outerCorner))
        assertEquals(avatarColor, outerCorner)

        // Clamps oversize requests safely to 512x512
        assertEquals(512, fullBleedLandscape.width)
        assertEquals(512, fullBleedLandscape.height)
        assertEquals(Bitmap.Config.ARGB_8888, fullBleedLandscape.config)

        portrait.recycle()
        landscape.recycle()
        fullBleedPortrait.recycle()
        fullBleedLandscape.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pinCustomDesktopIcon_returnsUnsupportedGracefully_andRequestsWithDefaultLabelWhenSupported() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val aliasBridge = object : LauncherAliasBridge {
            override fun setEnabled(component: ComponentName, enabled: Boolean) = Unit
            override fun isExplicitlyEnabled(component: ComponentName): Boolean = false
        }

        val sample = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }

        // 1. Launcher does NOT support pinned shortcuts -> graceful Chinese guidance
        val unsupportedManager = AppIconManager(
            context = context,
            aliasBridge = aliasBridge,
            shortcutBridge = object : PinnedShortcutBridge {
                override fun isPinSupported(): Boolean = false
                override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = false
            },
        )
        val original = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val originalFile = File(checkNotNull(unsupportedManager.saveCustomBrandIcon(original)))
        val originalBytes = originalFile.readBytes()
        val unsupported = unsupportedManager.pinCustomDesktopIcon("我的伙伴", sample)
        assertTrue(unsupported is PinIconResult.Unsupported)
        assertTrue((unsupported as PinIconResult.Unsupported).message.contains("桌面快捷方式"))

        // 2. Launcher supports pinned shortcuts -> pins 256x256 adaptive bitmap with clean default label
        var pinnedLabel = ""
        var pinnedSize = 0
        val supportedManager = AppIconManager(
            context = context,
            aliasBridge = aliasBridge,
            shortcutBridge = object : PinnedShortcutBridge {
                override fun isPinSupported(): Boolean = true
                override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean {
                    pinnedLabel = label
                    pinnedSize = adaptiveBitmap.width
                    return true
                }
            },
        )
        val requested = supportedManager.pinCustomDesktopIcon("   ", sample)
        assertTrue(requested is PinIconResult.Requested)
        assertEquals(AppIconManager.DEFAULT_APP_LABEL, pinnedLabel)
        assertEquals(AppIconManager.TARGET_ICON_SIZE_PX, pinnedSize)
        assertNull((requested as PinIconResult.Requested).savedPath)
        assertEquals(originalFile, supportedManager.getCustomBrandIconFile())
        assertTrue(originalBytes.contentEquals(originalFile.readBytes()))
        assertEquals(Color.RED, supportedManager.loadActiveNotificationBitmap().getPixel(64, 64))

        val rejected = AppIconManager(context, aliasBridge, object : PinnedShortcutBridge {
            override fun isPinSupported() = true
            override fun requestPin(label: String, adaptiveBitmap: Bitmap) = false
        })
        assertTrue(rejected.pinCompanionAvatarDesktopIcon("测试", sample) is PinIconResult.Failed)
        assertTrue(originalBytes.contentEquals(originalFile.readBytes()))
        val unavailable = object : ContextWrapper(context) {
            override fun getFilesDir() = originalFile
        }
        val failed = AppIconManager(unavailable)
        assertNull(failed.saveCustomBrandIcon(sample))
        assertEquals(originalFile, rejected.getCustomBrandIconFile())
        assertTrue(originalBytes.contentEquals(originalFile.readBytes()))
        assertEquals(Color.RED, rejected.loadActiveNotificationBitmap().getPixel(64, 64))
        original.recycle()

        sample.recycle()
    }

    @Test
    fun pinCompanionAvatarDesktopIcon_labelsWithCompanionNameOrFallback_andFormatsButtonCopy() {
        val family = "家人".repeat(8) + "e\u0301" + "👨‍👩‍👧"
        assertEquals(family, AppIconManager.limitLabel(family + "尾"))
        assertEquals(family, AppIconManager.shortcutLabel(" " + family + "尾 "))
        assertEquals("林晚", AppIconManager.resolveCompanionShortcutLabel("  林晚  "))
        assertEquals(AppIconManager.DEFAULT_APP_LABEL, AppIconManager.resolveCompanionShortcutLabel(""))
        assertEquals(AppIconManager.DEFAULT_APP_LABEL, AppIconManager.resolveCompanionShortcutLabel("伙伴"))
        assertEquals(AppIconManager.DEFAULT_APP_LABEL, AppIconManager.resolveCompanionShortcutLabel("你的伙伴"))
        assertEquals("✨ 用「林晚」头像设为桌面图标", AppIconManager.formatCompanionAvatarShortcutButtonLabel("林晚"))
        assertEquals("✨ 用「伙伴」头像设为桌面图标", AppIconManager.formatCompanionAvatarShortcutButtonLabel("   "))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val pinnedRequests = mutableListOf<Pair<String, Int>>()
        val manager = AppIconManager(
            context = context,
            aliasBridge = object : LauncherAliasBridge {
                override fun setEnabled(component: ComponentName, enabled: Boolean) = Unit
                override fun isExplicitlyEnabled(component: ComponentName): Boolean = false
            },
            shortcutBridge = object : PinnedShortcutBridge {
                override fun isPinSupported(): Boolean = true
                override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean {
                    pinnedRequests += label to adaptiveBitmap.width
                    return true
                }
            },
        )

        val avatar = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(90, 150, 130))
        }

        val namedResult = manager.pinCompanionAvatarDesktopIcon("林晚", avatar)
        assertTrue(namedResult is PinIconResult.Requested)
        assertEquals("林晚", (namedResult as PinIconResult.Requested).label)
        assertEquals("林晚" to AppIconManager.TARGET_ICON_SIZE_PX, pinnedRequests.last())

        val fallbackResult = manager.pinCompanionAvatarDesktopIcon("伙伴", avatar)
        assertTrue(fallbackResult is PinIconResult.Requested)
        assertEquals(AppIconManager.DEFAULT_APP_LABEL, (fallbackResult as PinIconResult.Requested).label)
        assertEquals(AppIconManager.DEFAULT_APP_LABEL to AppIconManager.TARGET_ICON_SIZE_PX, pinnedRequests.last())

        avatar.recycle()
    }

    @Test
    fun loadSyncedCompanionAvatarBitmap_readsLocalFilePathAndSyncedDiskCache() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val syncedFile = File(context.filesDir, "paired_avatar_synthetic.png")
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(66, 132, 108))
        }
        try {
            FileOutputStream(syncedFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            val manager = AppIconManager(
                context = context,
                aliasBridge = object : LauncherAliasBridge {
                    override fun setEnabled(component: ComponentName, enabled: Boolean) = Unit
                    override fun isExplicitlyEnabled(component: ComponentName): Boolean = false
                },
                shortcutBridge = object : PinnedShortcutBridge {
                    override fun isPinSupported(): Boolean = true
                    override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
                },
            )

            val fromDirectPath = manager.loadBitmapFromAvatarUrl(syncedFile.absolutePath)
            assertNotNull("Direct local file path should decode cleanly", fromDirectPath)
            assertEquals(96, fromDirectPath!!.width)
            fromDirectPath.recycle()

            val fromFileUri = manager.loadBitmapFromAvatarUrl("file://${syncedFile.absolutePath}")
            assertNotNull("file:// URI should decode cleanly", fromFileUri)
            assertEquals(96, fromFileUri!!.width)
            fromFileUri.recycle()

            assertNull(manager.loadSyncedCompanionAvatarBitmap())
            context.getSharedPreferences("companion_avatar", Context.MODE_PRIVATE).edit()
                .putString("owner", "test").putString("name", syncedFile.name).apply()
            assertNull(manager.loadSyncedCompanionAvatarBitmap(owner = "other"))
            val fromAutoFallback = manager.loadSyncedCompanionAvatarBitmap(owner = "test")
            assertNotNull("Empty candidate list should fall back to CompanionAvatarSyncer cache", fromAutoFallback)
            assertEquals(96, fromAutoFallback!!.width)
            fromAutoFallback.recycle()
        } finally {
            bmp.recycle()
            syncedFile.delete()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun notificationIconResAndBitmap_syncAcrossPresetsAndCustomPinnedAvatar() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val enabledMap = mutableMapOf<ComponentName, Boolean>()
        val manager = AppIconManager(
            context = context,
            aliasBridge = object : LauncherAliasBridge {
                override fun setEnabled(component: ComponentName, enabled: Boolean) {
                    enabledMap[component] = enabled
                }

                override fun isExplicitlyEnabled(component: ComponentName): Boolean =
                    enabledMap[component] == true
            },
            shortcutBridge = object : PinnedShortcutBridge {
                override fun isPinSupported(): Boolean = true
                override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
            },
        )

        // Verify curated monochrome smallNotificationIconRes per preset family
        assertEquals(com.companion.space.R.drawable.ic_notif_music_note, AppIconPreset.KAZUSA_COMPANION.smallNotificationIconRes)
        assertEquals(com.companion.space.R.drawable.ic_notif_star_moon, AppIconPreset.STARLIGHT.smallNotificationIconRes)
        assertEquals(com.companion.space.R.drawable.ic_notif_star_moon, AppIconPreset.STARLIGHT_GLOW.smallNotificationIconRes)
        assertEquals(com.companion.space.R.drawable.ic_notif_star_moon, AppIconPreset.CLASSIC_COMPANION.smallNotificationIconRes)
        assertEquals(com.companion.space.R.drawable.ic_notif_blossom_petal, AppIconPreset.BLOSSOM.smallNotificationIconRes)
        assertEquals(com.companion.space.R.drawable.ic_notification_companion, AppIconPreset.DEFAULT.smallNotificationIconRes)

        manager.switchPreset(AppIconPreset.KAZUSA_COMPANION)
        assertEquals(com.companion.space.R.drawable.ic_notif_music_note, manager.activeSmallNotificationIconRes())
        val presetBmp = manager.loadActiveNotificationBitmap(128)
        assertNotNull(presetBmp)
        assertEquals(128, presetBmp.width)
        presetBmp.recycle()

        // A shortcut request does not grant permission to change the notification artwork.
        val customAvatar = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(210, 90, 120))
        }
        val pinRes = manager.pinCompanionAvatarDesktopIcon("林晚", customAvatar)
        assertTrue(pinRes is PinIconResult.Requested)
        assertFalse(manager.usingCustomNotification())
        val first = File(checkNotNull(manager.saveCustomBrandIcon(customAvatar)))
        assertTrue(manager.usingCustomNotification())
        val before = manager.loadActiveNotificationBitmap(128)
        assertEquals(Color.rgb(210, 90, 120), before.getPixel(64, 64))
        before.recycle()
        assertEquals(Color.rgb(210, 90, 120), manager.loadActiveNotificationBitmap().getPixel(64, 64))
        val second = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val path = manager.saveCustomBrandIcon(second)
        assertNotNull(path)
        assertNotEquals(first.absolutePath, path)
        assertFalse(first.exists())
        second.recycle()
        val customNotifBmp = manager.loadActiveNotificationBitmap(128)
        assertEquals(Color.GREEN, customNotifBmp.getPixel(64, 64))
        assertNotNull(customNotifBmp)
        assertEquals(128, customNotifBmp.width)
        customNotifBmp.recycle()
        customAvatar.recycle()

        // Switching back to a built-in preset switches notification bitmap cleanly back to that preset
        manager.switchPreset(manager.getCurrentPreset())
        assertFalse(manager.usingCustomNotification())
        assertNotEquals(Color.GREEN, manager.loadActiveNotificationBitmap().getPixel(64, 64))
        manager.switchPreset(AppIconPreset.WARM_PAPER)
        val warmPaperBmp = manager.loadActiveNotificationBitmap(128)
        assertNotNull(warmPaperBmp)
        assertEquals(128, warmPaperBmp.width)
        warmPaperBmp.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cropCommitPreservesPublishedImagesUntilTheSettingsWriteSucceeds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.filesDir, "custom_media")
        val source = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
        for (y in 0 until source.height) {
            for (x in 0 until source.width) source.setPixel(x, y, if (x < 80) Color.RED else Color.GREEN)
        }
        var rejectWrite = false
        val repo = object : PrivacySettingsRepository {
            override val settings = MutableStateFlow(PrivacySettings(locationPausedUntilEpochMs = 55L))
            override suspend fun currentSettings() = settings.value
            override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
                val next = transform(settings.value)
                if (rejectWrite) throw java.io.IOException()
                settings.value = next
            }
        }
        val media = AppearanceMediaStore(dir, repo) { false }
        val target = LocalMediaCropTarget.AVATAR
        val left = CropFrame(source, 1f, Offset(200f, 0f), IntSize(400, 400))
        val right = CropFrame(source, 1f, Offset(-100f, 0f), IntSize(200, 200))
        fun center(path: String) = android.graphics.BitmapFactory.decodeFile(path)!!.getPixel(256, 256)
        assertTrue(media.replace(target, "", left).widgetPending)
        val first = repo.currentSettings().customAvatarPath
        assertEquals(Color.RED, center(first))
        rejectWrite = true
        assertTrue(runCatching { media.replace(target, first, right) }.exceptionOrNull() is java.io.IOException)
        assertEquals(first, repo.currentSettings().customAvatarPath)
        assertEquals(listOf(File(first)), dir.listFiles()!!.toList())
        assertTrue(runCatching { media.reset(repo.currentSettings()) }.isFailure)
        assertEquals(Color.RED, center(first))
        rejectWrite = false
        repo.update { it.copy(dayWallpaperPath = first) }
        val before = repo.currentSettings()
        media.replace(target, first, right)
        val second = repo.currentSettings().customAvatarPath
        assertEquals(Color.GREEN, center(second))
        assertEquals(Color.RED, center(first))
        assertTrue(runCatching { media.replace(target, first, null) }.exceptionOrNull() is AppearanceConflict)
        assertTrue(runCatching { media.reset(before) }.exceptionOrNull() is AppearanceConflict)
        assertEquals(second, repo.currentSettings().customAvatarPath)
        val other = File(dir, "other.png").apply { writeText("unrelated") }
        val after = media.reset(repo.currentSettings())
        assertTrue(after.widgetPending)
        assertFalse(after.cleanupPending)
        assertEquals("", repo.currentSettings().customAvatarPath)
        assertEquals(55L, repo.currentSettings().locationPausedUntilEpochMs)
        assertEquals(listOf(other), dir.listFiles()!!.toList())
        source.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun avatarVersionFollowsVerifiedPixelsAndRejectsOtherPairingsAndOrigins() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val gateway = MockWebServer()
        val unrelated = MockWebServer()
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val calls = AtomicInteger()
        fun solid(color: Int): ByteArray {
            val image = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            val out = java.io.ByteArrayOutputStream()
            check(image.compress(Bitmap.CompressFormat.PNG, 100, out))
            image.recycle()
            return out.toByteArray()
        }
        val red = solid(Color.RED)
        val green = solid(Color.GREEN)
        gateway.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/portrait") return MockResponse().setResponseCode(404)
                val png = when (calls.incrementAndGet()) {
                    1 -> red
                    2 -> green
                    3 -> byteArrayOf(0, 1, 2)
                    4 -> {
                        started.countDown()
                        resume.await(8, TimeUnit.SECONDS)
                        red
                    }
                    else -> green
                }
                return MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(png))
            }
        }
        val syncer = CompanionAvatarSyncer(context, OkHttpClient(), Json)
        try {
            gateway.start()
            unrelated.start()
            val base = gateway.url("/").toString().trimEnd('/')
            assertEquals("", syncer.syncAndCacheAvatar(base, "fake", "/portrait"))
            assertEquals(0, calls.get())
            syncer.bindPairing("owner-a")
            suspend fun sync() = syncer.syncAndCacheAvatar(base, "fake", "/portrait")
            val a = sync()
            val b = sync()
            assertTrue(a.isNotBlank() && b.isNotBlank() && a != b)
            assertFalse(File(a).exists())
            assertEquals(Color.GREEN, android.graphics.BitmapFactory.decodeFile(b)!!.getPixel(40, 40))
            assertEquals(b, sync())
            assertEquals(b, sync())
            assertEquals(3, calls.get())
            assertEquals(b, syncer.syncAndCacheAvatar(base, "fake", unrelated.url("/untrusted").toString()))
            assertEquals(0, unrelated.requestCount)
            syncer.resetAvatarProbeCache()
            val loads = List(6) { async(Dispatchers.IO) { sync() } }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            kotlinx.coroutines.delay(150)
            assertEquals(4, calls.get())
            syncer.bindPairing("owner-b")
            resume.countDown()
            assertTrue(loads.awaitAll().all { it.isBlank() })
            assertTrue(syncer.getExistingCachedAvatarPath("owner-a").isBlank())
            assertFalse(File(b).exists())
            val latest = sync()
            assertTrue(latest.isNotBlank())
            val restarted = CompanionAvatarSyncer(context, OkHttpClient(), Json)
            restarted.bindPairing("owner-b")
            assertEquals(latest, restarted.getExistingCachedAvatarPath("owner-b"))
            restarted.bindPairing(null)
            assertFalse(File(latest).exists())
        } finally {
            resume.countDown()
            gateway.shutdown()
            unrelated.shutdown()
        }
    }
}
