package com.companion.space.core

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.icon.AliasComponentState
import com.companion.space.core.icon.AliasStateChange
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.BackgroundAppIconApplier
import com.companion.space.core.icon.LauncherAliasBridge
import com.companion.space.core.icon.OemRomFamily
import com.companion.space.core.icon.PendingIconApplyResult
import com.companion.space.core.icon.PinnedShortcutBridge
import com.companion.space.core.icon.ShortcutPermissionHelper
import com.companion.space.core.icon.ShortcutPermissionState
import com.companion.space.core.media.AppearanceImage
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.AvatarSyncState
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.impl.CompanionRepositoryImpl
import com.companion.space.feature.settings.AppIconViewModel
import com.companion.space.feature.settings.CropDialogMode
import com.companion.space.feature.settings.CropFrame
import com.companion.space.feature.settings.CropTransformMath
import com.companion.space.feature.settings.SafeBitmapRecycleGuard
import com.companion.space.feature.settings.buildCropAperturePath
import com.companion.space.feature.settings.computeCropApertureRect
import com.companion.space.feature.settings.drawCropStage
import com.companion.space.feature.settings.resolveCompanionAvatarSubtitle
import com.companion.space.feature.settings.resolveGallerySourceUriAfterCrop
import com.companion.space.widget.WidgetStateStore
import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AvatarCropAndAppIconFixesTest {

    // =========================================================================
    // 1. Full-Screen Crop Transform Math, WYSIWYG Matrix Export & EXIF Auto-Fix
    // =========================================================================

    @Test
    fun cropTransformMath_preservesCentroidAnchor_clampsZoom1to5_andAppliesRubberBand() {
        val cropCenter = Offset(500f, 500f)
        val centroid = Offset(620f, 440f) // off-center two-finger midpoint
        val initialZoom = 1f
        val initialOffset = Offset.Zero

        // Double zoom anchored at centroid -> pixel under centroid MUST remain stationary!
        val result = CropTransformMath.applyPinchAndPan(
            currentZoom = initialZoom,
            currentOffset = initialOffset,
            zoomChange = 2f,
            panChange = Offset.Zero,
            centroid = centroid,
            cropCenter = cropCenter,
        )
        assertEquals(2f, result.zoom, 1e-4f)
        // pivot = (120, -60); nextOffset = (0 - pivot) * 2 + pivot = -pivot = (-120, 60)
        assertEquals(-120f, result.offset.x, 1e-3f)
        assertEquals(60f, result.offset.y, 1e-3f)

        // Simultaneous zoom (2x) + pan (+45, -30) using previous-frame centroid:
        // Image point P under previous centroid cOld MUST land at cOld + panChange with zero drift!
        val startZoom = 1.5f
        val startOffset = Offset(24f, -18f)
        val cOld = Offset(620f, 440f)
        val panDelta = Offset(45f, -30f)
        val zoomDelta = 2f
        val imgPtUnderCOld = (cOld - cropCenter - startOffset) / startZoom
        val combined = CropTransformMath.applyPinchAndPan(
            currentZoom = startZoom,
            currentOffset = startOffset,
            zoomChange = zoomDelta,
            panChange = panDelta,
            centroid = cOld,
            cropCenter = cropCenter,
        )
        val landedScreenPt = cropCenter + combined.offset + imgPtUnderCOld * combined.zoom
        assertEquals(cOld.x + panDelta.x, landedScreenPt.x, 1e-3f)
        assertEquals(cOld.y + panDelta.y, landedScreenPt.y, 1e-3f)

        // Verify zoom ceiling clamps cleanly at 5x and floor at 1x
        val overZoom = CropTransformMath.applyPinchAndPan(
            currentZoom = 4f,
            currentOffset = Offset(10f, -10f),
            zoomChange = 3f,
            panChange = Offset(5f, 5f),
            centroid = cropCenter,
            cropCenter = cropCenter,
        )
        assertEquals(CropTransformMath.MAX_ZOOM, overZoom.zoom, 1e-4f)

        val underZoom = CropTransformMath.applyPinchAndPan(
            currentZoom = 1.2f,
            currentOffset = Offset.Zero,
            zoomChange = 0.2f,
            panChange = Offset.Zero,
            centroid = cropCenter,
            cropCenter = cropCenter,
        )
        assertEquals(CropTransformMath.MIN_ZOOM, underZoom.zoom, 1e-4f)

        // 1:1 square at 1x has maxOffset = (0, 0): rubber-band still gives damped tactile feedback < maxOverscroll
        val damped = CropTransformMath.applyRubberBand(
            rawOffset = Offset(200f, -200f),
            maxOffset = Offset.Zero,
            maxOverscroll = 80f,
        )
        assertTrue("Overscroll must be positive and strictly below maxOverscroll", damped.x > 0f && damped.x < 80f)
        assertTrue("Negative overscroll must be symmetric", damped.y < 0f && damped.y > -80f)

        // Adaptive icon safe zone ratio is exact 72 / 108
        assertEquals(72f / 108f, CropTransformMath.ADAPTIVE_ICON_SAFE_ZONE_RATIO, 1e-5f)

        // Aperture geometry check
        val iconRect = computeCropApertureRect(IntSize(1080, 1800), CropDialogMode.ADAPTIVE_APP_ICON)
        assertEquals(iconRect.width, iconRect.height, 1e-2f)
        val wallpaperRect = computeCropApertureRect(IntSize(1080, 1800), CropDialogMode.PORTRAIT_WALLPAPER)
        assertEquals(9f / 16f, wallpaperRect.width / wallpaperRect.height, 1e-2f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cropFrame_supportsZoomUpTo5x_rotation90_andExportsExact432AdaptiveBitmap() {
        // 4-quadrant color source: TL=RED, TR=GREEN, BL=BLUE, BR=YELLOW
        val source = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        for (y in 0 until 200) {
            for (x in 0 until 200) {
                val color = when {
                    x < 100 && y < 100 -> Color.RED
                    x >= 100 && y < 100 -> Color.GREEN
                    x < 100 && y >= 100 -> Color.BLUE
                    else -> Color.YELLOW
                }
                source.setPixel(x, y, color)
            }
        }
        try {
            // Zoom 4x and pan strongly down-right -> moves top-left quadrant (RED) into center!
            val zoomedPan = CropFrame(
                image = source,
                zoom = 4f,
                offset = Offset(600f, 600f),
                preview = IntSize(300, 300),
            )
            val exported = zoomedPan.renderBitmap(AppIconManager.TARGET_ICON_SIZE_PX, AppIconManager.TARGET_ICON_SIZE_PX)
            assertEquals(432, exported.width)
            assertEquals(432, exported.height)
            assertEquals(Color.RED, exported.getPixel(216, 216))
            exported.recycle()

            // Rotate 90° CW: TL(RED) moves to TR; BL(BLUE) moves to TL
            val rotated = CropFrame(
                image = source,
                zoom = 1f,
                offset = Offset.Zero,
                preview = IntSize(300, 300),
                rotationQuarterTurns = 1,
            ).renderBitmap(200, 200)
            assertEquals(Color.BLUE, rotated.getPixel(25, 25))
            assertEquals(Color.RED, rotated.getPixel(175, 25))
            assertEquals(Color.YELLOW, rotated.getPixel(25, 175))
            assertEquals(Color.GREEN, rotated.getPixel(175, 175))
            rotated.recycle()
        } finally {
            source.recycle()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun appearanceImage_exifOrientation_autoCorrectsRotationAndMirror() {
        // Rectangular 120x60 bitmap: left half RED, right half BLUE
        fun makeSource(): Bitmap = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    setPixel(x, y, if (x < 60) Color.RED else Color.BLUE)
                }
            }
        }

        // 1. ROTATE_90 turns 120x60 into 60x120 with top=RED, bottom=BLUE
        val rotated90 = AppearanceImage.applyExifOrientation(makeSource(), ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(60, rotated90.width)
        assertEquals(120, rotated90.height)
        assertEquals(Color.RED, rotated90.getPixel(30, 20))
        assertEquals(Color.BLUE, rotated90.getPixel(30, 100))
        rotated90.recycle()

        // 2. FLIP_HORIZONTAL mirrors left/right -> left=BLUE, right=RED
        val flipped = AppearanceImage.applyExifOrientation(makeSource(), ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
        assertEquals(120, flipped.width)
        assertEquals(60, flipped.height)
        assertEquals(Color.BLUE, flipped.getPixel(20, 30))
        assertEquals(Color.RED, flipped.getPixel(100, 30))
        flipped.recycle()

        // 3. Real JPEG file with EXIF Orientation=ROTATE_90 read through AppearanceImage.read
        val context = ApplicationProvider.getApplicationContext<Context>()
        val jpegFile = File(context.cacheDir, "exif_test_rot90.jpg")
        try {
            val raw = makeSource()
            FileOutputStream(jpegFile).use { fos ->
                check(raw.compress(Bitmap.CompressFormat.JPEG, 95, fos))
            }
            raw.recycle()
            ExifInterface(jpegFile.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val decoded = AppearanceImage.read(jpegFile, 512)
            assertNotNull(decoded)
            assertEquals("EXIF ROTATE_90 JPEG must swap width and height", 60, decoded!!.width)
            assertEquals("EXIF ROTATE_90 JPEG must swap width and height", 120, decoded.height)
            decoded.recycle()
        } finally {
            jpegFile.delete()
        }
    }

    // =========================================================================
    // 2. Deferred Background App Icon Switching + Minimal Diff + Media Guard
    // =========================================================================

    @Test
    fun deferredAppIconSwitch_zeroForegroundCalls_minimalDiff_mediaGuard_andIdempotency() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pkg = context.packageName
        val stateMap = mutableMapOf<ComponentName, AliasComponentState>()
        // Initial manifest state: LauncherDefault is DEFAULT (active), all others DISABLED
        AppIconPreset.entries.forEach { preset ->
            stateMap[preset.componentName(pkg)] =
                if (preset == AppIconPreset.DEFAULT) AliasComponentState.DEFAULT else AliasComponentState.DISABLED
        }
        val atomicBatches = mutableListOf<List<AliasStateChange>>()

        val aliasBridge = object : LauncherAliasBridge {
            override fun setEnabled(component: ComponentName, enabled: Boolean) {
                stateMap[component] = if (enabled) AliasComponentState.ENABLED else AliasComponentState.DISABLED
            }

            override fun isExplicitlyEnabled(component: ComponentName): Boolean =
                stateMap[component] == AliasComponentState.ENABLED

            override fun getState(component: ComponentName): AliasComponentState =
                stateMap[component] ?: AliasComponentState.DISABLED

            override fun applyChangesAtomically(changes: List<AliasStateChange>) {
                atomicBatches += changes
                changes.forEach { setEnabled(it.component, it.enabled) }
            }
        }
        val shortcutBridge = object : PinnedShortcutBridge {
            override fun isPinSupported(): Boolean = true
            override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
        }

        val manager = AppIconManager(context, aliasBridge, shortcutBridge)

        // Rapid foreground switches across 4 presets -> ZERO PackageManager IPC calls!
        manager.switchPreset(AppIconPreset.WARM_PAPER)
        manager.switchPreset(AppIconPreset.BLOSSOM)
        manager.switchPreset(AppIconPreset.STARLIGHT_GLOW)
        manager.switchPreset(AppIconPreset.KAZUSA_COMPANION)

        assertTrue("Foreground preset switches MUST NEVER touch PackageManager", atomicBatches.isEmpty())
        assertEquals(AppIconPreset.KAZUSA_COMPANION, manager.getCurrentPreset())
        assertEquals(AppIconPreset.KAZUSA_COMPANION, manager.getPendingPreset())
        assertTrue(manager.hasPendingPresetSwitch())

        // Background transition while active voice call / media session is running -> DEFERRED!
        val mediaBusy = AtomicBoolean(true)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val applier = BackgroundAppIconApplier(
            ioScope = ioScope,
            appIconManager = Lazy { manager },
            isMediaSessionBusy = { mediaBusy.get() },
        )
        val dummyOwner = object : LifecycleOwner {
            private val reg = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = reg
        }
        applier.onStop(dummyOwner)

        assertTrue("Active call/media session must defer icon alias switch", atomicBatches.isEmpty())
        assertEquals(AppIconPreset.KAZUSA_COMPANION, manager.getPendingPreset())

        // Call ends -> next background onStop applies MINIMAL DIFF (only 2 components, NOT 9!)
        mediaBusy.set(false)
        applier.onStop(dummyOwner)

        assertEquals(1, atomicBatches.size)
        val diff = atomicBatches.single()
        assertEquals("Minimal diff must touch only target + previously active default alias", 2, diff.size)
        assertEquals(AppIconPreset.KAZUSA_COMPANION.componentName(pkg), diff[0].component)
        assertTrue("Target alias MUST be enabled first", diff[0].enabled)
        assertEquals(AppIconPreset.DEFAULT.componentName(pkg), diff[1].component)
        assertFalse("Old default alias MUST be disabled second", diff[1].enabled)
        assertNull("Pending preset must clear after apply", manager.getPendingPreset())
        assertFalse(manager.hasPendingPresetSwitch())

        // Second background onStop is strictly idempotent (NoPending, zero extra IPC)
        val second = manager.applyPendingPresetIfNeeded()
        assertTrue(second is PendingIconApplyResult.NoPending)
        assertEquals(1, atomicBatches.size)

        // Selecting another preset then reverting back to currently active KAZUSA clears pending -> 0 IPC!
        manager.switchPreset(AppIconPreset.MINIMAL)
        assertEquals(AppIconPreset.MINIMAL, manager.getPendingPreset())
        manager.switchPreset(AppIconPreset.KAZUSA_COMPANION)
        assertNull("Reverting to currently active launcher alias must clear pending", manager.getPendingPreset())
        assertTrue(manager.applyPendingPresetIfNeeded() is PendingIconApplyResult.NoPending)
        assertEquals(1, atomicBatches.size)
    }

    // =========================================================================
    // 3. MIUI 10017 Detection, Manifest Declaration, Callback & Timeout Guide
    // =========================================================================

    @Test
    fun shortcutPermissionHelper_detectsMiui10017_manifestDeclaresInstallShortcut_andBuildsOemIntents() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Manifest must declare INSTALL_SHORTCUT and MIUI APP_PERM_EDITOR query
        val manifestFile = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
            .first { it.exists() }
        val manifest = manifestFile.readText()
        assertTrue(manifest.contains("com.android.launcher.permission.INSTALL_SHORTCUT"))
        assertTrue(manifest.contains("miui.intent.action.APP_PERM_EDITOR"))

        // ROM family detection
        assertEquals(
            OemRomFamily.XIAOMI_MIUI_HYPEROS,
            ShortcutPermissionHelper.detectOemRomFamily(manufacturer = "Xiaomi", brand = "Redmi") { "" },
        )
        assertEquals(
            OemRomFamily.XIAOMI_MIUI_HYPEROS,
            ShortcutPermissionHelper.detectOemRomFamily(manufacturer = "Generic", brand = "Generic") { key ->
                if (key == "ro.mi.os.version.name") "OS2.0" else ""
            },
        )
        assertEquals(
            OemRomFamily.OPPO_COLOROS,
            ShortcutPermissionHelper.detectOemRomFamily(manufacturer = "OPPO", brand = "OnePlus") { "" },
        )
        assertEquals(
            OemRomFamily.VIVO_ORIGINOS,
            ShortcutPermissionHelper.detectOemRomFamily(manufacturer = "vivo", brand = "iQOO") { "" },
        )

        // MIUI 10017 AppOps mode mapping & reflection-failure graceful fallback
        assertEquals(
            ShortcutPermissionState.ALLOWED,
            ShortcutPermissionHelper.checkShortcutPermission(context, OemRomFamily.XIAOMI_MIUI_HYPEROS) {
                AppOpsManager.MODE_ALLOWED
            },
        )
        assertEquals(
            ShortcutPermissionState.DENIED,
            ShortcutPermissionHelper.checkShortcutPermission(context, OemRomFamily.XIAOMI_MIUI_HYPEROS) {
                AppOpsManager.MODE_IGNORED
            },
        )
        assertEquals(
            ShortcutPermissionState.ASK,
            ShortcutPermissionHelper.checkShortcutPermission(context, OemRomFamily.XIAOMI_MIUI_HYPEROS) {
                ShortcutPermissionHelper.MIUI_MODE_ASK
            },
        )
        assertEquals(
            ShortcutPermissionState.UNKNOWN,
            ShortcutPermissionHelper.checkShortcutPermission(context, OemRomFamily.XIAOMI_MIUI_HYPEROS) {
                AppOpsManager.MODE_DEFAULT
            },
        )
        assertEquals(
            ShortcutPermissionState.UNKNOWN,
            ShortcutPermissionHelper.checkShortcutPermission(context, OemRomFamily.XIAOMI_MIUI_HYPEROS) { null },
        )
        assertEquals(
            ShortcutPermissionState.UNKNOWN,
            ShortcutPermissionHelper.checkShortcutPermission(context, OemRomFamily.OTHER) {
                AppOpsManager.MODE_IGNORED
            },
        )

        // Xiaomi settings intent chain starts with miui APP_PERM_EDITOR and ends with ACTION_APPLICATION_DETAILS_SETTINGS
        val miuiIntents = ShortcutPermissionHelper.buildPermissionSettingsIntents("com.companion.space", OemRomFamily.XIAOMI_MIUI_HYPEROS)
        assertEquals("miui.intent.action.APP_PERM_EDITOR", miuiIntents.first().action)
        assertEquals("com.companion.space", miuiIntents.first().getStringExtra("extra_pkgname"))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, miuiIntents.last().action)

        // Every ROM family terminates cleanly with universal App Info settings
        OemRomFamily.entries.forEach { family ->
            val chain = ShortcutPermissionHelper.buildPermissionSettingsIntents("com.companion.space", family)
            assertTrue(chain.isNotEmpty())
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, chain.last().action)
        }
    }

    @Test
    fun appIconViewModel_shortcutPin_handlesDenied_callbackConfirmation_andTimeoutGuideWithoutLeaks() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cleanups = AtomicInteger(0)
        var capturedOnConfirmed: (() -> Unit)? = null
        var permissionState = ShortcutPermissionState.DENIED
        var pinRequestCount = 0

        val aliasBridge = object : LauncherAliasBridge {
            override fun setEnabled(component: ComponentName, enabled: Boolean) = Unit
            override fun isExplicitlyEnabled(component: ComponentName): Boolean = false
        }
        val shortcutBridge = object : PinnedShortcutBridge {
            override fun isPinSupported(): Boolean = true
            override fun checkPermissionState(): ShortcutPermissionState = permissionState
            override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
            override fun requestPinWithCallback(label: String, adaptiveBitmap: Bitmap, requestId: String): Boolean {
                pinRequestCount++
                return true
            }
            override fun registerPinResultReceiver(requestId: String, onConfirmed: () -> Unit): () -> Unit {
                capturedOnConfirmed = onConfirmed
                val closed = AtomicBoolean(false)
                return {
                    if (closed.compareAndSet(false, true)) {
                        cleanups.incrementAndGet()
                    }
                }
            }
        }
        val iconManager = AppIconManager(context, aliasBridge, shortcutBridge)
        val vm = buildTestAppIconViewModel(context, iconManager, pinTimeoutMs = 120L, pinGraceMs = 200L)
        val sample = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val collector = launch(Dispatchers.Unconfined) { vm.uiState.collect {} }

        suspend fun awaitCondition(maxTries: Int = 60, predicate: () -> Boolean) {
            repeat(maxTries) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
                if (predicate()) return
                delay(20)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
        }

        try {
            // Wait for init coroutine + combine(Dispatchers.IO) to populate isPinSupported
            awaitCondition { vm.uiState.value.isPinSupported }
            assertTrue("ViewModel uiState must report isPinSupported=true", vm.uiState.value.isPinSupported)
            vm.applyCroppedCustomPreview(sample)
            awaitCondition { vm.uiState.value.customPreviewBitmap != null }

            // Case A: MIUI permission DENIED -> surfaces guide immediately, zero fake "系统弹窗" message, zero requestPin call
            vm.pinCustomIcon("林晚")
            awaitCondition { vm.uiState.value.shortcutPermissionGuide != null }
            val deniedState = vm.uiState.value
            assertEquals(0, pinRequestCount)
            assertNotNull("Permission denied must surface OEM guide card", deniedState.shortcutPermissionGuide)
            assertTrue(deniedState.isFeedbackError)
            assertFalse(deniedState.feedbackMessage.orEmpty().contains("请在系统弹窗中确认"))
            assertEquals(1, cleanups.get())

            // Case B: Permission ALLOWED + launcher silently swallows (no callback) -> 120ms timeout surfaces guide
            permissionState = ShortcutPermissionState.ALLOWED
            vm.dismissPermissionGuide()
            awaitCondition { vm.uiState.value.shortcutPermissionGuide == null }
            vm.pinCustomIcon("林晚")
            awaitCondition { vm.uiState.value.shortcutPermissionGuide != null }
            val timeoutState = vm.uiState.value
            assertEquals(1, pinRequestCount)
            assertNotNull("Silent interception timeout must surface permission guide", timeoutState.shortcutPermissionGuide)
            assertTrue(timeoutState.isFeedbackError)

            // Case C: Late callback arrives during grace period -> dismisses guide and flips to genuine success!
            capturedOnConfirmed?.invoke()
            awaitCondition { vm.uiState.value.shortcutPermissionGuide == null && !vm.uiState.value.isFeedbackError }
            val confirmedState = vm.uiState.value
            assertNull("Confirmed broadcast must dismiss permission guide", confirmedState.shortcutPermissionGuide)
            assertFalse(confirmedState.isFeedbackError)
            assertTrue(confirmedState.feedbackMessage.orEmpty().contains("已成功将「林晚」添加到手机桌面"))
            assertEquals("Receiver cleanup must run with zero leaks", 2, cleanups.get())
        } finally {
            collector.cancel()
            sample.recycle()
        }
    }

    // =========================================================================
    // 4. Companion Avatar Syncer: Reject SVG, Handle X-Avatar-Placeholder & 204,
    //    Versioned ?v= Cache Busting, ETag/304, & Truthful UI Subtitle
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun avatarSyncer_rejectsSvg_evictsCacheOnPlaceholderOr204_bypassesCooldownOnVersionChange_andHonorsEtag304() = runBlocking {
        // Pure raster Content-Type & SVG payload checks
        assertTrue(CompanionAvatarSyncer.isSupportedRasterContentType("image/jpeg"))
        assertTrue(CompanionAvatarSyncer.isSupportedRasterContentType("image/png; charset=binary"))
        assertTrue(CompanionAvatarSyncer.isSupportedRasterContentType("image/webp"))
        assertFalse(CompanionAvatarSyncer.isSupportedRasterContentType("image/svg+xml"))
        assertFalse(CompanionAvatarSyncer.isSupportedRasterContentType("image/svg+xml; charset=utf-8"))
        assertFalse(CompanionAvatarSyncer.isSupportedRasterContentType("text/html"))
        assertFalse(CompanionAvatarSyncer.isSupportedRasterContentType("application/json"))
        assertTrue(CompanionAvatarSyncer.looksLikeSvgPayload("<svg xmlns='http://www.w3.org/2000/svg'></svg>".toByteArray()))
        assertTrue(CompanionAvatarSyncer.looksLikeSvgPayload("<?xml version='1.0'?><svg></svg>".toByteArray()))
        assertNull(CompanionAvatarSyncer.decodeDataUrlBytes("data:image/svg+xml;base64,PHN2Zz48L3N2Zz4="))

        // Truthful subtitle helper never claims "已自动同步" on failure or missing remote avatar
        assertTrue(
            resolveCompanionAvatarSubtitle("", true, "", AvatarSyncState.NoRemoteAvatar).contains("暂未设置"),
        )
        assertTrue(
            resolveCompanionAvatarSubtitle("", true, "", AvatarSyncState.Failed("返回矢量占位图")).contains("同步失败"),
        )
        assertEquals(
            "已同步电脑端伙伴头像",
            resolveCompanionAvatarSubtitle("", true, "/cached.png", AvatarSyncState.Synced("/cached.png")),
        )
        assertEquals(
            "已使用本机自选圆形头像",
            resolveCompanionAvatarSubtitle("/local.png", true, "", AvatarSyncState.Failed("err")),
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val server = MockWebServer()
        val png1 = encodeSolidPng(Color.rgb(220, 110, 130))
        val png2 = encodeSolidPng(Color.rgb(80, 160, 120))
        val mode = MutableStateFlow("svg")
        val avatarRequests = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path == "/persona") {
                    return MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"ok":true,"bot_name":"林晚","avatar_url":"/avatar?v=v2hash","avatar_version":"v2hash"}""")
                }
                if (path.startsWith("/avatar")) {
                    avatarRequests.incrementAndGet()
                    return when (mode.value) {
                        "svg" -> MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "image/svg+xml")
                            .setBody("<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>")
                        "png1" -> {
                            if (request.getHeader("If-None-Match") == "\"etag-v1\"") {
                                MockResponse().setResponseCode(304)
                            } else {
                                MockResponse()
                                    .setResponseCode(200)
                                    .setHeader("Content-Type", "image/png")
                                    .setHeader("ETag", "\"etag-v1\"")
                                    .setBody(okio.Buffer().write(png1))
                            }
                        }
                        "png2" -> MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "image/png")
                            .setHeader("ETag", "\"etag-v2\"")
                            .setBody(okio.Buffer().write(png2))
                        "placeholder" -> MockResponse()
                            .setResponseCode(404)
                            .setHeader("X-Avatar-Placeholder", "1")
                        else -> MockResponse().setResponseCode(204)
                    }
                }
                return MockResponse().setResponseCode(404)
            }
        }

        val json = Json { ignoreUnknownKeys = true }
        val syncer = CompanionAvatarSyncer(context, OkHttpClient(), json)
        try {
            server.start()
            val base = server.url("/").toString().trimEnd('/')
            syncer.bindPairing("paired-owner")

            // 1. SVG response MUST be rejected and expose Failed state (never synced!)
            val svgRes = syncer.syncAndCacheAvatar(base, "tok", "/avatar?v=bad")
            assertEquals("", svgRes)
            assertTrue("SVG response must put syncState in Failed", syncer.syncState.value is AvatarSyncState.Failed)

            // 2. Version change (/avatar?v=v1) immediately bypasses 45s miss cooldown and syncs raster PNG!
            mode.value = "png1"
            val syncedPath1 = syncer.syncAndCacheAvatar(base, "tok", "/avatar?v=v1")
            assertTrue(syncedPath1.isNotBlank())
            assertTrue(File(syncedPath1).isFile)
            assertTrue(syncer.syncState.value is AvatarSyncState.Synced)

            // 3. Re-syncing same version with ETag honors HTTP 304 Not Modified without changing file!
            val syncedPath304 = syncer.syncAndCacheAvatar(base, "tok", "/avatar?v=v1")
            assertEquals(syncedPath1, syncedPath304)
            assertTrue(syncer.syncState.value is AvatarSyncState.Synced)

            // 4. Version bump (/avatar?v=v2) refreshes pixels immediately!
            mode.value = "png2"
            val syncedPath2 = syncer.syncAndCacheAvatar(base, "tok", "/avatar?v=v2")
            assertTrue(syncedPath2.isNotBlank() && syncedPath2 != syncedPath1)
            assertEquals(Color.rgb(80, 160, 120), android.graphics.BitmapFactory.decodeFile(syncedPath2)!!.getPixel(40, 40))

            // 5. PC removes avatar (404 + X-Avatar-Placeholder: 1) -> evicts stale cached file & exposes NoRemoteAvatar!
            mode.value = "placeholder"
            val clearedPath = syncer.syncAndCacheAvatar(base, "tok", "/avatar?v=none")
            assertEquals("", clearedPath)
            assertFalse("Stale cached avatar must be deleted on X-Avatar-Placeholder: 1", File(syncedPath2).exists())
            assertEquals(AvatarSyncState.NoRemoteAvatar, syncer.syncState.value)

            // 6. GatewayApiClient.fetchPersona parses avatar_url & avatar_version cleanly!
            val api = GatewayApiClient(OkHttpClient(), json, Dispatchers.IO)
            val personaRes = api.fetchPersona(base, "tok")
            assertTrue(personaRes is GatewayResult.Success)
            val persona = (personaRes as GatewayResult.Success).data
            assertEquals("/avatar?v=v2hash", persona.avatarUrl)
            assertEquals("v2hash", persona.avatarVersion)
        } finally {
            server.shutdown()
        }
    }

    // =========================================================================
    // 5. 432x432 Full-Bleed Companion Avatar Adaptive Bitmap (Zero Shrink/Rim)
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun companionAvatarAdaptiveBitmap_isFullBleed432x432_opaqueEdgeToEdge_withZeroInsetOrRim() {
        assertEquals(432, AppIconManager.TARGET_ICON_SIZE_PX)

        val coral = Color.rgb(235, 118, 126)
        val portrait = Bitmap.createBitmap(240, 400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(coral)
        }
        val fullBleed = AppIconManager.createCompanionAvatarAdaptiveBitmap(portrait)
        try {
            assertEquals(432, fullBleed.width)
            assertEquals(432, fullBleed.height)
            assertEquals(Bitmap.Config.ARGB_8888, fullBleed.config)

            // Every corner, bleed edge, adaptive mask perimeter (16.67% = 72px, 17.8% = 77px), and center
            // MUST be 100% opaque source coral — ZERO dark-green frame, ZERO rim line, ZERO rounded corner cutout!
            val probePoints = listOf(
                0 to 0,
                431 to 0,
                0 to 431,
                431 to 431,
                58 to 58,   // former 13.5% photoInset zone
                72 to 72,   // 72/108 adaptive visible mask corner
                77 to 77,   // former 17.8% rimInset zone
                216 to 216, // center
                323 to 323, // former 74.8% sparkle zone
            )
            probePoints.forEach { (x, y) ->
                val pixel = fullBleed.getPixel(x, y)
                assertEquals("Pixel ($x,$y) must be fully opaque", 255, Color.alpha(pixel))
                assertEquals("Pixel ($x,$y) must be pure full-bleed source color with zero border/rim", coral, pixel)
            }
        } finally {
            portrait.recycle()
            fullBleed.recycle()
        }

        // Transparent source still produces 100% opaque 432x432 canvas (zero transparent alpha holes)
        val transparent = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
        }
        val filled = AppIconManager.createCompanionAvatarAdaptiveBitmap(transparent)
        try {
            assertEquals(432, filled.width)
            assertEquals(255, Color.alpha(filled.getPixel(0, 0)))
            assertEquals(255, Color.alpha(filled.getPixel(216, 216)))
            assertNotEquals(Color.BLACK, filled.getPixel(0, 0))
        } finally {
            transparent.recycle()
            filled.recycle()
        }

        // Source-level contract guard: AppIconManager must use IconCompat.createWithAdaptiveBitmap, never createWithBitmap
        val mainDir = listOf(File("src/main/java"), File("app/src/main/java")).first { it.exists() }
        val iconManagerSrc = File(mainDir, "com/companion/space/core/icon/AppIconManager.kt").readText()
        assertTrue(iconManagerSrc.contains("IconCompat.createWithAdaptiveBitmap"))
        assertFalse(iconManagerSrc.contains("IconCompat.createWithBitmap"))
    }

    // =========================================================================
    // 6. Regression Guards: Debug Namespace Alias, Safe Bitmap Recycle,
    //    Reentrant Pin Seq, Pure-Companion Map Gate & Missing Cache Recovery
    // =========================================================================

    @Test
    fun appIconPreset_componentName_usesManifestNamespace_inDebugAndReleasePackages() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val debugPkg = "com.companion.space.debug"
        val releasePkg = "com.companion.space"

        AppIconPreset.entries.forEach { preset ->
            val debugComp = preset.componentName(debugPkg)
            assertEquals(debugPkg, debugComp.packageName)
            assertEquals("com.companion.space${preset.aliasSuffix}", debugComp.className)
            assertFalse(
                "Alias className must NEVER include .debug suffix",
                debugComp.className.contains(".debug."),
            )

            val releaseComp = preset.componentName(releasePkg)
            assertEquals(releasePkg, releaseComp.packageName)
            assertEquals("com.companion.space${preset.aliasSuffix}", releaseComp.className)

            // Real Robolectric PackageManager query must succeed without IllegalArgumentException
            val realComp = preset.componentName(context.packageName)
            val pmState = context.packageManager.getComponentEnabledSetting(realComp)
            assertTrue(pmState >= 0)
        }
    }

    @Test
    fun safeBitmapRecycleGuard_defersRecycleWhileExportInFlight_andRecyclesAfterRelease() {
        val guard = SafeBitmapRecycleGuard()
        val first = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val second = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)

        guard.replaceOwned(first)
        assertTrue(guard.acquireForRead(first))

        // Replacing or disposing while IO export holds reader must NOT recycle first prematurely
        guard.replaceOwned(second)
        assertFalse("Bitmap must stay alive while IO export reads it", first.isRecycled)
        assertFalse(second.isRecycled)

        guard.disposeOwned()
        assertTrue("Unused second bitmap recycles immediately on dispose", second.isRecycled)
        assertFalse("In-flight first bitmap must still remain unrecycled until released", first.isRecycled)

        // Once export completes and releases, first recycles cleanly with zero leak
        guard.releaseAfterRead(first)
        assertTrue("Deferred bitmap must recycle immediately upon last reader release", first.isRecycled)
    }

    @Test
    fun appIconViewModel_reentrantPinRequest_neverLetsCancelledFinallyClobberNewBusyState() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secondPinGate = java.util.concurrent.CountDownLatch(1)
        val secondPinEntered = java.util.concurrent.CountDownLatch(1)
        val calls = AtomicInteger(0)

        val aliasBridge = object : LauncherAliasBridge {
            override fun setEnabled(component: ComponentName, enabled: Boolean) = Unit
            override fun isExplicitlyEnabled(component: ComponentName): Boolean = false
        }
        val shortcutBridge = object : PinnedShortcutBridge {
            override fun isPinSupported(): Boolean = true
            override fun checkPermissionState(): ShortcutPermissionState = ShortcutPermissionState.ALLOWED
            override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
            override fun requestPinWithCallback(label: String, adaptiveBitmap: Bitmap, requestId: String): Boolean {
                val n = calls.incrementAndGet()
                if (n == 2) {
                    secondPinEntered.countDown()
                    secondPinGate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
                return true
            }
        }
        val iconManager = AppIconManager(context, aliasBridge, shortcutBridge)
        val vm = buildTestAppIconViewModel(context, iconManager, pinTimeoutMs = 5_000L, pinGraceMs = 5_000L)
        val sample = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val collector = launch(Dispatchers.Unconfined) { vm.uiState.collect {} }

        suspend fun drain(maxTries: Int = 50, predicate: () -> Boolean) {
            repeat(maxTries) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                if (predicate()) return
                delay(15)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        }

        try {
            drain { vm.uiState.value.isPinSupported }
            vm.applyCroppedCustomPreview(sample)
            drain { vm.uiState.value.customPreviewBitmap != null }

            // 1st pin enters Requested & hangs waiting in monitor window (isPinningCompanionAvatar becomes false)
            vm.pinCustomIcon("第一枚")
            drain { calls.get() == 1 && !vm.uiState.value.isPinningCompanionAvatar }

            // 2nd pin cancels 1st monitor job and blocks on IO gate; 1st finally runs on Main Looper!
            vm.pinCustomIcon("第二枚")
            assertTrue(secondPinEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            // Drain Main Looper thoroughly so cancelled 1st coroutine's finally has already executed
            repeat(10) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                delay(15)
            }
            assertTrue(
                "Cancelled 1st pin monitor finally must NEVER clear 2nd request's isPinningCompanionAvatar",
                vm.uiState.value.isPinningCompanionAvatar,
            )

            secondPinGate.countDown()
            drain { !vm.uiState.value.isPinningCompanionAvatar && vm.uiState.value.feedbackMessage.orEmpty().contains("第二枚") }
            assertTrue(vm.uiState.value.feedbackMessage.orEmpty().contains("第二枚"))
        } finally {
            secondPinGate.countDown()
            collector.cancel()
            sample.recycle()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun companionRepository_forceSyncCompanionAvatar_respectsPureCompanionGate_andPreservesMapSceneFusion() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pngBytes = encodeSolidPng(Color.rgb(120, 180, 140))
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/status" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"ok":true,"data":{"capabilities":{"map":true},"map":{"available":true,"installed":true,"running":true}}}""")
                    path == "/companion/presence" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"ok":true,"data":{"role_name":"林晚","avatar_url":"/avatar?v=h1","avatar_version":"h1","map_available":true,"local_city":"上海","room":"书房"}}""")
                    path.startsWith("/map/api/") -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"ok":true,"data":{"available":true,"role_name":"林晚","companion_city":"京都","current_room":"茶室","activity":"泡茶"}}""")
                    path.startsWith("/avatar") -> MockResponse()
                        .setHeader("Content-Type", "image/png")
                        .setBody(okio.Buffer().write(pngBytes))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val dsFile = File(context.filesDir, "datastore/force_sync_gate_${System.nanoTime()}.preferences_pb").apply {
            parentFile?.mkdirs()
        }
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(scope = dsScope) { dsFile }
        val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        val okHttp = OkHttpClient()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val store = PrivacySettingsStore(ds)
            store.update { it.copy(gatewayBaseUrl = baseUrl, pairingId = "pair-gate-test", mapFeatureMode = MapFeatureMode.PURE_COMPANION) }
            val capCache = ServerCapabilityCache()
            val gate = MapFeatureGate.createForTest(store, capCache, dsScope)
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO, capCache)
            val authRepo = object : AuthRepository {
                override val authState = MutableStateFlow(
                    AuthState(
                        baseUrl = baseUrl,
                        pairingId = "pair-gate-test",
                        connectionState = ConnectionState.CONNECTED_V2,
                    ),
                )
                override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
                override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
                override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
                override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
                override suspend fun getActiveSessionToken(): String = "tok-gate"
                override suspend fun getGatewayBaseUrl(): String = baseUrl
                override suspend fun listPairedDevices() = GatewayResult.Success(emptyList<PairedDeviceInfo>())
                override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
                override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
                override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
            }
            val syncer = CompanionAvatarSyncer(context, okHttp, json)
            syncer.bindPairing("pair-gate-test")
            val repo = CompanionRepositoryImpl(
                context = context,
                authRepository = authRepo,
                privacySettingsStore = store,
                apiClient = apiClient,
                eventsSocket = CompanionEventsSocket(okHttp, json, IoHostValidator()),
                hostValidator = IoHostValidator(),
                networkReconnectMonitor = NetworkReconnectMonitor(context),
                hapticFeedbackEngine = object : HapticFeedbackEngine {
                    override fun perform(emotion: HapticEmotion) = Unit
                },
                avatarSyncer = syncer,
                okHttpClient = okHttp,
                serverCapabilityCache = capCache,
                mapFeatureGate = gate,
            )

            // 1. PURE_COMPANION mode: forceSyncCompanionAvatar must sync avatar AND keep mapAvailable=false!
            val syncRes = repo.forceSyncCompanionAvatar()
            assertTrue("Expected Synced state, got $syncRes", syncRes is AvatarSyncState.Synced)
            assertFalse(
                "PURE_COMPANION mode must never leak mapAvailable=true during forceSyncCompanionAvatar",
                repo.presence.value.mapAvailable,
            )
            assertTrue(repo.presence.value.avatarUrl.isNotBlank())

            // 2. Missing cached file on disk with raw == verifiedPath triggers fresh redownload (P3-2)
            val cachedPath = repo.presence.value.avatarUrl
            assertTrue(File(cachedPath).delete())
            val redownloaded = syncer.syncAndCacheAvatar(baseUrl, "tok-gate", cachedPath, expectedOwner = "pair-gate-test")
            assertTrue("Deleted local file must trigger redownload instead of returning missing path", redownloaded.isNotBlank() && File(redownloaded).isFile)

            // 3. FULL_MAP mode: forceSyncCompanionAvatar preserves fused MapSceneState fields & mapAvailable=true
            store.update { it.copy(mapFeatureMode = MapFeatureMode.FULL_MAP) }
            delay(50)
            repo.refreshAll()
            assertTrue(repo.presence.value.mapAvailable)
            val beforeCity = repo.presence.value.localCity
            val beforeRoom = repo.presence.value.room
            repo.forceSyncCompanionAvatar()
            assertTrue(repo.presence.value.mapAvailable)
            assertEquals("Map scene fused city must be preserved", beforeCity, repo.presence.value.localCity)
            assertEquals("Map scene fused room must be preserved", beforeRoom, repo.presence.value.room)
        } finally {
            dsScope.cancel()
            dsFile.delete()
            server.shutdown()
        }
    }

    // =========================================================================
    // 7. R2 Deep Review Regression Guards (P0 Pixel Cutout, P1 ETag 304 &
    //    No Local Path Leak, P1 Cancellation, P2 NaN, P2 Query Encoding, P2 Pause)
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun drawCropStage_preservesUnobstructedPhotoPixelsInsideAperture_andDimsOutsideAcrossAllModes() {
        val coral = Color.rgb(220, 120, 80)
        val source = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(coral) }
        val canvasSize = IntSize(400, 400)
        val matrix = Matrix()
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

        try {
            CropDialogMode.entries.forEach { mode ->
                val cropRect = computeCropApertureRect(canvasSize, mode)
                val cropViewport = IntSize(cropRect.width.toInt(), cropRect.height.toInt())
                val aperturePath = buildCropAperturePath(cropRect, mode)
                val target = ImageBitmap(canvasSize.width, canvasSize.height)
                val drawScope = CanvasDrawScope()

                drawScope.draw(
                    density = Density(1f),
                    layoutDirection = LayoutDirection.Ltr,
                    canvas = ComposeCanvas(target),
                    size = Size(canvasSize.width.toFloat(), canvasSize.height.toFloat()),
                ) {
                    drawCropStage(
                        source = source,
                        cropRect = cropRect,
                        cropViewport = cropViewport,
                        mode = mode,
                        zoom = 1.6f,
                        offset = Offset.Zero,
                        rotationQuarterTurns = 0,
                        aperturePath = aperturePath,
                        gridAlpha = 0f,
                        drawMatrix = matrix,
                        bitmapPaint = paint,
                    )
                }

                val rendered = target.asAndroidBitmap()
                // Center of crop aperture MUST display exact unobstructed source coral (NEVER black hole!)
                val centerPx = rendered.getPixel(cropRect.center.x.toInt(), cropRect.center.y.toInt())
                assertEquals("Mode $mode center alpha must be opaque", 255, Color.alpha(centerPx))
                assertEquals("Mode $mode center must preserve unobstructed photo color", coral, centerPx)

                // Corner strictly outside aperture MUST be dimmed by ~68% black scrim (red drops from 220 -> ~70)
                val outsidePx = rendered.getPixel(4, 4)
                assertTrue(
                    "Mode $mode pixel outside aperture must be dimmed (red=${Color.red(outsidePx)})",
                    Color.red(outsidePx) in 40..105,
                )
            }
        } finally {
            source.recycle()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun avatarSyncer_recoversFromMissingDiskFileOn304_neverLeaksLocalPathOverHttp_andEncodesVersionParam() = runBlocking {
        // P2-2: Exact 'v' query param detection & URL encoding
        assertEquals(
            "/avatar?rev=1&v=abc",
            CompanionAvatarSyncer.appendVersionHint("/avatar?rev=1", "abc"),
        )
        assertEquals(
            "/avatar?env=prod&dev=1&v=abc",
            CompanionAvatarSyncer.appendVersionHint("/avatar?env=prod&dev=1", "abc"),
        )
        assertEquals(
            "/avatar?v=existing",
            CompanionAvatarSyncer.appendVersionHint("/avatar?v=existing", "newver"),
        )
        assertEquals(
            "/avatar?v=a%26b+%231#frag",
            CompanionAvatarSyncer.appendVersionHint("/avatar#frag", "a&b #1"),
        )

        // P1-1: Deleted cache + stale ETag never deadlocks on 304, and deleted local path never leaks to HTTP
        val context = ApplicationProvider.getApplicationContext<Context>()
        val png = encodeSolidPng(Color.rgb(95, 165, 135))
        val requestedPaths = mutableListOf<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                synchronized(requestedPaths) { requestedPaths += path }
                if (path == "/persona") {
                    return MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"ok":true,"bot_name":"林晚","avatar_url":"/avatar?rev=2","avatar_version":"ver2"}""")
                }
                if (path.startsWith("/avatar")) {
                    return if (request.getHeader("If-None-Match") == "\"etag-missing\"") {
                        MockResponse().setResponseCode(304)
                    } else {
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "image/png")
                            .setHeader("ETag", "\"etag-missing\"")
                            .setBody(okio.Buffer().write(png))
                    }
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val json = Json { ignoreUnknownKeys = true }
        val syncer = CompanionAvatarSyncer(context, OkHttpClient(), json)
        try {
            val base = server.url("/").toString().trimEnd('/')
            syncer.bindPairing("etag-recovery-owner")

            // Initial sync stores file + ETag "etag-missing"
            val initialPath = syncer.syncAndCacheAvatar(base, "tok", "/avatar?rev=2&v=ver2")
            assertTrue(initialPath.isNotBlank() && File(initialPath).isFile)

            // Simulate OS/external cache deletion while verifiedPath & ETag remain in memory
            assertTrue(File(initialPath).delete())
            assertEquals("", syncer.getExistingCachedAvatarPath("etag-recovery-owner"))

            // Passing the deleted local filesystem path as rawAvatarUrl must NEVER emit HTTP GET /data/... or /files/...
            requestedPaths.clear()
            val recoveredPath = syncer.syncAndCacheAvatar(base, "tok", initialPath)
            assertTrue("Must recover cleanly with fresh downloaded file", recoveredPath.isNotBlank() && File(recoveredPath).isFile)
            assertTrue(syncer.syncState.value is AvatarSyncState.Synced)
            assertTrue(
                "Must never leak internal Android path in HTTP request: $requestedPaths",
                requestedPaths.none { it.contains("paired_avatar") || it.contains("/files/") || it.contains("/data/") },
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cropTransformMath_andCropFrame_rejectNaNAndUnspecifiedOffsetsCleanly() {
        val cropCenter = Offset(500f, 500f)
        val res1 = CropTransformMath.applyPinchAndPan(
            currentZoom = 2f,
            currentOffset = Offset(10f, -20f),
            zoomChange = Float.NaN,
            panChange = Offset.Unspecified,
            centroid = Offset.Unspecified,
            cropCenter = cropCenter,
        )
        assertTrue(res1.zoom.isFinite())
        assertTrue(CropTransformMath.isFiniteOffset(res1.offset))

        val dampedNaN = CropTransformMath.applyRubberBand(
            rawOffset = Offset(Float.NaN, Float.POSITIVE_INFINITY),
            maxOffset = Offset(50f, 50f),
            maxOverscroll = 40f,
        )
        assertEquals(Offset.Zero, dampedNaN)

        val src = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        try {
            val frame = CropFrame(
                image = src,
                zoom = 2f,
                offset = Offset(Float.NaN, Float.NEGATIVE_INFINITY),
                preview = IntSize(200, 200),
            )
            val bounded = frame.boundedOffset()
            assertEquals(Offset.Zero, bounded)
        } finally {
            src.recycle()
        }
    }

    @Test
    fun appIconViewModel_hostPausedDuringPin_suppressesFalseTimeoutError_andConfirmsLateCallback() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var capturedConfirm: (() -> Unit)? = null
        val aliasBridge = object : LauncherAliasBridge {
            override fun setEnabled(component: ComponentName, enabled: Boolean) = Unit
            override fun isExplicitlyEnabled(component: ComponentName): Boolean = false
        }
        val shortcutBridge = object : PinnedShortcutBridge {
            override fun isPinSupported(): Boolean = true
            override fun checkPermissionState(): ShortcutPermissionState = ShortcutPermissionState.ASK
            override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
            override fun registerPinResultReceiver(requestId: String, onConfirmed: () -> Unit): () -> Unit {
                capturedConfirm = onConfirmed
                return {}
            }
        }
        val iconManager = AppIconManager(context, aliasBridge, shortcutBridge)
        val vm = buildTestAppIconViewModel(context, iconManager, pinTimeoutMs = 100L, pinGraceMs = 400L)
        val sample = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val collector = launch(Dispatchers.Unconfined) { vm.uiState.collect {} }

        suspend fun step(maxTries: Int = 40, pred: () -> Boolean) {
            repeat(maxTries) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
                if (pred()) return
                delay(15)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
        }

        try {
            step { vm.uiState.value.isPinSupported }
            vm.applyCroppedCustomPreview(sample)
            step { vm.uiState.value.customPreviewBitmap != null }

            vm.pinCustomIcon("林晚")
            step { capturedConfirm != null }
            // System dialog appeared -> host receives ON_PAUSE!
            vm.onHostPaused()

            // Advance well past 100ms pinTimeoutMs while user is reading the system dialog
            repeat(8) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
                delay(15)
            }
            assertNull("Paused host (real system dialog) must NOT trigger false permission error card", vm.uiState.value.shortcutPermissionGuide)
            assertFalse("Paused host must NOT flip isFeedbackError=true at 2.5s", vm.uiState.value.isFeedbackError)

            // User taps Add -> broadcast fires during grace window -> genuine success!
            capturedConfirm?.invoke()
            step { vm.uiState.value.feedbackMessage.orEmpty().contains("已成功") }
            assertTrue(vm.uiState.value.feedbackMessage.orEmpty().contains("已成功将「林晚」添加到手机桌面"))
        } finally {
            collector.cancel()
            sample.recycle()
        }
    }

    @Test
    fun companionRepository_forceSyncCompanionAvatar_propagatesCancellationWithoutMutatingPresence() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val avatarHit = java.util.concurrent.CountDownLatch(1)
        val releaseServer = java.util.concurrent.CountDownLatch(1)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path == "/companion/presence") {
                    return MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"ok":true,"data":{"role_name":"新名字","avatar_url":"/avatar?v=slow","map_available":false}}""")
                }
                if (path.startsWith("/avatar")) {
                    avatarHit.countDown()
                    releaseServer.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(200)
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val dsFile = File(context.filesDir, "datastore/cancel_sync_${System.nanoTime()}.preferences_pb").apply {
            parentFile?.mkdirs()
        }
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(scope = dsScope) { dsFile }
        val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        val okHttp = OkHttpClient()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val store = PrivacySettingsStore(ds)
            store.update { it.copy(gatewayBaseUrl = baseUrl, pairingId = "pair-cancel") }
            val capCache = ServerCapabilityCache()
            val gate = MapFeatureGate.createForTest(store, capCache, dsScope)
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO, capCache)
            val authRepo = object : AuthRepository {
                override val authState = MutableStateFlow(
                    AuthState(baseUrl = baseUrl, pairingId = "pair-cancel", connectionState = ConnectionState.CONNECTED_V2),
                )
                override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
                override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Error("unused")
                override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Error("unused")
                override suspend fun refreshOrRecoverSession() = GatewayResult.Error("unused")
                override suspend fun getActiveSessionToken(): String = "tok-cancel"
                override suspend fun getGatewayBaseUrl(): String = baseUrl
                override suspend fun listPairedDevices() = GatewayResult.Success(emptyList<PairedDeviceInfo>())
                override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
                override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
                override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
            }
            val syncer = CompanionAvatarSyncer(context, okHttp, json)
            syncer.bindPairing("pair-cancel")
            val repo = CompanionRepositoryImpl(
                context = context,
                authRepository = authRepo,
                privacySettingsStore = store,
                apiClient = apiClient,
                eventsSocket = CompanionEventsSocket(okHttp, json, IoHostValidator()),
                hostValidator = IoHostValidator(),
                networkReconnectMonitor = NetworkReconnectMonitor(context),
                hapticFeedbackEngine = object : HapticFeedbackEngine {
                    override fun perform(emotion: HapticEmotion) = Unit
                },
                avatarSyncer = syncer,
                okHttpClient = okHttp,
                serverCapabilityCache = capCache,
                mapFeatureGate = gate,
            )
            val initialRole = repo.presence.value.roleName

            var caughtCancellation = false
            val job = launch(Dispatchers.IO) {
                try {
                    repo.forceSyncCompanionAvatar()
                } catch (e: CancellationException) {
                    caughtCancellation = true
                    throw e
                }
            }
            assertTrue(avatarHit.await(5, java.util.concurrent.TimeUnit.SECONDS))
            job.cancel()
            releaseServer.countDown()
            job.join()

            assertTrue("forceSyncCompanionAvatar must propagate CancellationException", caughtCancellation)
            assertEquals("Cancelled sync must NOT mutate _presence", initialRole, repo.presence.value.roleName)
        } finally {
            releaseServer.countDown()
            dsScope.cancel()
            dsFile.delete()
            server.shutdown()
        }
    }

    // =========================================================================
    // 8. R3 Regression Guards (Widget avatarVersion v1->v2 No Re-Bake Churn,
    //    Cropper "换一张" Gallery URI Sync & Process-Level External Flow Reset)
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun widgetStateStore_updateFromPresence_advancesAvatarVersionOnV1ToV2_withoutRepeatedRebake() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val owner = "widget-version-owner"
        val v1File = File(context.filesDir, "paired_avatar_v1_test.png")
        val v2File = File(context.filesDir, "paired_avatar_v2_test.png")
        val avatarPrefs = context.getSharedPreferences("companion_avatar", Context.MODE_PRIVATE)
        try {
            v1File.writeBytes(encodeSolidPng(Color.rgb(210, 80, 90)))
            v2File.writeBytes(encodeSolidPng(Color.rgb(60, 150, 210)))

            WidgetStateStore.bindPairing(context, owner)

            // 1. Sync v1 -> snapshot persists widget_avatar_144.png & avatarVersion = v1 filename
            avatarPrefs.edit().putString("owner", owner).putString("name", v1File.name).commit()
            WidgetStateStore.updateFromPresence(
                context,
                CompanionPresence(roleName = "林晚", avatarUrl = v1File.absolutePath),
            )
            val snap1 = WidgetStateStore.readSnapshot(context)
            assertEquals(v1File.name, snap1.avatarVersion)
            assertTrue(File(snap1.cachedAvatarLocalPath).isFile)

            // 2. Remote avatar updates v1 -> v2 (same fixed target filename widget_avatar_144.png!):
            //    avatarVersion MUST advance to v2 filename!
            avatarPrefs.edit().putString("owner", owner).putString("name", v2File.name).commit()
            WidgetStateStore.updateFromPresence(
                context,
                CompanionPresence(roleName = "林晚", avatarUrl = v2File.absolutePath),
            )
            val snap2 = WidgetStateStore.readSnapshot(context)
            assertEquals("avatarVersion must advance when remote avatar changes v1 -> v2", v2File.name, snap2.avatarVersion)
            val cachedWidgetFile = File(snap2.cachedAvatarLocalPath)
            assertTrue(cachedWidgetFile.isFile)
            val bakedV2 = android.graphics.BitmapFactory.decodeFile(cachedWidgetFile.absolutePath)!!
            assertEquals(Color.rgb(60, 150, 210), bakedV2.getPixel(bakedV2.width / 2, bakedV2.height / 2))
            bakedV2.recycle()

            // 3. Subsequent presence push with unchanged v2 must NOT re-bake or rewrite widget_avatar_144.png
            val sentinelTime = cachedWidgetFile.lastModified() - 5_000L
            assertTrue(cachedWidgetFile.setLastModified(sentinelTime))
            WidgetStateStore.updateFromPresence(
                context,
                CompanionPresence(roleName = "林晚", avatarUrl = v2File.absolutePath, shortQuote = "微风轻拂"),
            )
            assertEquals(
                "Unchanged v2 presence push must not re-bake widget avatar file",
                sentinelTime,
                cachedWidgetFile.lastModified(),
            )
        } finally {
            v1File.delete()
            v2File.delete()
            avatarPrefs.edit().clear().commit()
        }
    }

    @Test
    fun cropperGalleryUriSync_andProcessStartExternalFlowReset() {
        val uriA = android.net.Uri.parse("content://media/external/images/101")
        val uriB = android.net.Uri.parse("content://media/external/images/202")

        // Confirming after "换一张" updates lastGallerySourceUri from A -> B
        assertEquals(uriB, resolveGallerySourceUriAfterCrop(previousUri = uriA, committedUri = uriB, confirmed = true))
        // Confirming after "换一张" starting from companion avatar (null) adopts B
        assertEquals(uriB, resolveGallerySourceUriAfterCrop(previousUri = null, committedUri = uriB, confirmed = true))
        // Cancelling after "换一张" preserves previously confirmed A
        assertEquals(uriA, resolveGallerySourceUriAfterCrop(previousUri = uriA, committedUri = uriB, confirmed = false))
        // Confirming companion avatar crop without gallery URI keeps null
        assertNull(resolveGallerySourceUriAfterCrop(previousUri = uriA, committedUri = null, confirmed = true))

        // P3-1: ProcessLifecycleOwner.onStart always clears external flow suppression
        AppIconManager.resetExternalActivityFlow()
        AppIconManager.beginExternalActivityFlow()
        assertTrue(AppIconManager.isExternalActivityFlowActive())
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dummyManager = AppIconManager(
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
        val applier = BackgroundAppIconApplier(
            ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            appIconManager = Lazy { dummyManager },
            isMediaSessionBusy = { false },
        )
        val dummyOwner = object : LifecycleOwner {
            private val reg = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = reg
        }
        applier.onStart(dummyOwner)
        assertFalse(AppIconManager.isExternalActivityFlowActive())
    }

    // =========================================================================
    // Test helpers
    // =========================================================================

    private fun encodeSolidPng(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val out = ByteArrayOutputStream()
        check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        bmp.recycle()
        return out.toByteArray()
    }

    private fun buildTestAppIconViewModel(
        context: Context,
        iconManager: AppIconManager,
        pinTimeoutMs: Long,
        pinGraceMs: Long,
    ): AppIconViewModel = AppIconViewModel(
        appIconManager = iconManager,
        companionRepository = object : CompanionRepository {
            override val presence: StateFlow<CompanionPresence> = MutableStateFlow(CompanionPresence())
            override val gatewayStatus: StateFlow<GatewayStatusData?> = MutableStateFlow(null)
            override val handoffOffer: StateFlow<HandoffOffer?> = MutableStateFlow(null)
            override val nowPlaying: StateFlow<NowPlayingInfo?> = MutableStateFlow(null)
            override suspend fun refreshAll() = GatewayResult.Success(CompanionPresence())
            override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
            override fun startRealtimePush() = Unit
            override fun stopRealtimePush() = Unit
            override fun dismissHandoff() = Unit
            override suspend fun fetchMapScene(): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
            override suspend fun sendSceneChat(message: String): GatewayResult<String> = GatewayResult.Error("unused")
            override suspend fun triggerSceneAction(action: String): GatewayResult<MapSceneState> = GatewayResult.Error("unused")
            override suspend fun buildAuthenticatedMapUrl(): String? = null
            override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
        },
        privacySettingsRepository = object : PrivacySettingsRepository {
            private val s = MutableStateFlow(PrivacySettings())
            override val settings: Flow<PrivacySettings> = s
            override suspend fun currentSettings(): PrivacySettings = s.value
            override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
                s.value = transform(s.value)
            }
        },
        avatarSyncer = CompanionAvatarSyncer(context, OkHttpClient(), Json { ignoreUnknownKeys = true }),
        hapticEngine = object : HapticFeedbackEngine {
            override fun perform(emotion: HapticEmotion) = Unit
        },
        liveUpdatesController = object : LiveUpdatesController {
            override fun ensureChannels() = Unit
            override fun showActiveLiveUpdate(id: Int, title: String, subtitle: String, progressPercent: Int?, categoryTag: String) = Unit
            override fun cancelLiveUpdate(id: Int) = Unit
            override fun refreshActiveNotifications() = Unit
            override fun isPromotedNotificationSupported(): Boolean = false
        },
        pinTimeoutMs = pinTimeoutMs,
        pinGraceMs = pinGraceMs,
    )
}
