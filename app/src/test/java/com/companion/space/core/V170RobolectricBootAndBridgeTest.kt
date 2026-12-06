package com.companion.space.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.activity.NowPlayingListenerService
import com.companion.space.core.location.BootRecoveryReceiver
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.PrivacySettings
import com.companion.space.feature.map.CompanionAndroidBridge
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.feature.settings.NotificationAccessIntentHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V170RobolectricBootAndBridgeTest {

    @After
    fun tearDown() {
        NowPlayingListenerService.rebindInvokerForTest = null
        NowPlayingListenerService.accessGrantedOverrideForTest = null
    }

    @Test
    fun bootRecoveryPolicy_andRequestRebindSafely_invokesRebindWhenPermissionGranted() {
        val context: Context = ApplicationProvider.getApplicationContext()

        assertFalse(BootRecoveryReceiver.shouldRequestNotificationRebind(PrivacySettings()))
        assertTrue(BootRecoveryReceiver.shouldRequestNotificationRebind(PrivacySettings(nowPlayingEnabled = true)))
        assertTrue(BootRecoveryReceiver.shouldRequestNotificationRebind(PrivacySettings(lifeSignalsEnabled = true)))

        val rebound = mutableListOf<ComponentName>()
        NowPlayingListenerService.rebindInvokerForTest = { cn -> rebound += cn }

        // Not granted -> does not call rebind
        NowPlayingListenerService.accessGrantedOverrideForTest = false
        NowPlayingListenerService.requestRebindSafely(context)
        assertTrue(rebound.isEmpty())

        // Granted -> invokes rebind on NowPlayingListenerService cleanly
        NowPlayingListenerService.accessGrantedOverrideForTest = true
        NowPlayingListenerService.requestRebindSafely(context)
        assertEquals(1, rebound.size)
        assertEquals(NowPlayingListenerService::class.java.name, rebound.first().className)
    }

    @Test
    fun notificationOnboardingIntentHelper_buildsValidSystemSettingsIntents() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val listenerIntent = NotificationAccessIntentHelper.buildNotificationListenerSettingsIntent(context)
        assertNotNull(listenerIntent.action)
        val detailsIntent = NotificationAccessIntentHelper.buildAppDetailsIntent(context)
        assertEquals("android.settings.APPLICATION_DETAILS_SETTINGS", detailsIntent.action)
        assertEquals("package:${context.packageName}", detailsIntent.dataString)
    }

    @Test
    fun mapBridge_openQuickChatAndOpenExternalNavigation_dispatchSafelyOnMainThread() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val capturedChats = mutableListOf<CompanionAndroidBridgeHelper.QuickChatContext>()
        val feedback = mutableListOf<String>()
        val launchedIntents = mutableListOf<Intent>()

        val bridge = CompanionAndroidBridge(
            context = context,
            scope = scope,
            hapticEngine = object : HapticFeedbackEngine {
                override fun perform(emotion: HapticEmotion) = Unit
            },
            viewRefProvider = { null },
            onMapReadyCallback = {},
            onOpenNativeSubViewCallback = {},
            onRequestLocationSyncCallback = {},
            onPostcardFeedbackCallback = { feedback += it },
            onOpenQuickChatCallback = { capturedChats += it },
        )
        bridge.externalNavLauncherForTest = { intent ->
            launchedIntents += intent
            true
        }

        bridge.openQuickChat("""{"place_name":"西湖断桥","kind":"landmark","prompt":"想去这里散步"}""")
        bridge.openExternalNavigation(30.2587, 120.1516, "西湖断桥")
        bridge.openExternalNavigation(999.0, 120.1516, "Invalid")

        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals(1, capturedChats.size)
        assertEquals("西湖断桥", capturedChats.first().placeName)
        assertEquals("想去这里散步", capturedChats.first().promptHint)

        assertEquals(1, launchedIntents.size)
        assertEquals(Intent.ACTION_VIEW, launchedIntents.first().action)
        assertTrue(launchedIntents.first().dataString!!.startsWith("geo:30.258700,120.151600?q="))

        assertTrue(feedback.any { it.contains("坐标无效") })
    }
}
