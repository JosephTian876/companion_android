package com.companion.space.core

import android.media.AudioDeviceInfo
import android.os.Build
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import com.companion.space.core.audio.FullDuplexAudioEngine
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.health.HealthFusionEngine
import com.companion.space.core.health.HealthFusionInput
import com.companion.space.core.location.BootRecoveryReceiver
import com.companion.space.core.location.LocationRecovery
import com.companion.space.core.location.locationRecovery
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.ui.components.SafeWebViewOriginGuard
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for Android 14–16 background FGS, Health Connect, border precision, audio, and WebView OOM hardening:
 * 1. Android 14-16 boot location FGS background-permission guard.
 * 2. Health Connect background permission guard, overlapping sleep deduplication,
 *    and resting HR vs 24h average HR separation.
 * 3. Precise Shenzhen / Zhuhai vs Hong Kong / Macau GCJ-02 polygon borders.
 * 4. FullDuplexAudioEngine headset-aware speaker routing policy.
 * 5. HardwareStepCounterEngine DataStore write throttling policy.
 * 6. SafeWebViewResourceInterceptor heavy 3D asset bypass & bounded body ceiling.
 */
class P2BackgroundHealthAudioOomTest {

    @Test
    fun bootRecoveryFgsPolicy_requiresBackgroundLocationOnApi29Plus() {
        val pause = com.companion.space.core.model.PrivacySettings(
            locationSharingEnabled = true, locationGrantId = "current",
            locationShareMode = com.companion.space.core.model.LocationShareMode.CONTINUOUS_BACKGROUND,
            locationPausedUntilEpochMs = 60L * 60_000,
        )
        assertEquals(LocationRecovery.WAIT, pause.locationRecovery(59L * 60_000, true, false, "current"))
        assertEquals(LocationRecovery.START, pause.locationRecovery(60L * 60_000, true, false, "current"))
        assertEquals(LocationRecovery.RUNNING, pause.locationRecovery(61L * 60_000, true, true, "current"))
        assertEquals(LocationRecovery.STOP, pause.locationRecovery(61L * 60_000, true, false, "old"))
        assertEquals(LocationRecovery.NEEDS_FOREGROUND, pause.locationRecovery(61L * 60_000, false, false))
        assertEquals(LocationRecovery.STOP, pause.copy(locationSharingEnabled = false).locationRecovery(59L * 60_000, true, false))
        assertFalse(
            BootRecoveryReceiver.canStartLocationFgsFromBackground(
                hasForegroundLocation = false,
                hasBackgroundLocation = true,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        assertFalse(
            "Android 14+ boot location FGS MUST be blocked without ACCESS_BACKGROUND_LOCATION",
            BootRecoveryReceiver.canStartLocationFgsFromBackground(
                hasForegroundLocation = true,
                hasBackgroundLocation = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        assertTrue(
            BootRecoveryReceiver.canStartLocationFgsFromBackground(
                hasForegroundLocation = true,
                hasBackgroundLocation = true,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        assertTrue(
            BootRecoveryReceiver.canStartLocationFgsFromBackground(
                hasForegroundLocation = true,
                hasBackgroundLocation = false,
                sdkInt = Build.VERSION_CODES.P,
            ),
        )
    }

    @Test
    fun healthConnect_sleepOverlapMerge_backgroundPermGuard_andRestingVsAvgHrSeparation() {
        val baseMs = 1_770_000_000_000L
        val hourMs = 3_600_000L
        // Smartwatch records 23:00-07:00 (8h) and phone simultaneously records 23:30-07:30 (8h)
        // Union is 23:00-07:30 = 8.5h = 510 minutes (NEVER 960 minutes!)
        val mergedMinutes = HealthConnectBridge.mergeOverlappingSleepMinutes(
            listOf(
                baseMs to (baseMs + 8 * hourMs),
                (baseMs + hourMs / 2) to (baseMs + 8 * hourMs + hourMs / 2),
                // Separate 30m afternoon nap
                (baseMs + 14 * hourMs) to (baseMs + 14 * hourMs + hourMs / 2),
            ),
        )
        assertEquals(540L, mergedMinutes)

        assertFalse(
            HealthConnectBridge.canReadInBackground(
                setOf(HealthPermission.getReadPermission(StepsRecord::class)),
            ),
        )
        assertTrue(
            HealthConnectBridge.canReadInBackground(
                setOf(
                    HealthPermission.getReadPermission(StepsRecord::class),
                    HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND,
                ),
            ),
        )

        // HealthFusionEngine keeps resting HR and 24h average HR cleanly separated
        val fused = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(
                    healthConnectEnabled = true,
                    healthStepsEnabled = false,
                    healthHeartRateEnabled = true,
                    healthAverageRateEnabled = true,
                ),
                todayDateIso = "2026-12-11",
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = false,
                hcHeartRateBpm = 58,
                hcAvgHeartRateBpm = 92,
                hasStepCounterSensor = false,
                hasActivityRecognitionPermission = false,
            ),
        )
        assertEquals(58, fused.restingHeartRateBpm)
        assertEquals(92, fused.avgHeartRateBpm)

        // When only 24h avg HR is available (no RestingHeartRateRecord), restingHeartRateBpm remains null!
        val avgOnlyFused = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(
                    healthConnectEnabled = true,
                    healthStepsEnabled = false,
                    healthHeartRateEnabled = true,
                    healthAverageRateEnabled = true,
                ),
                todayDateIso = "2026-12-11",
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = false,
                hcHeartRateBpm = null,
                hcAvgHeartRateBpm = 88,
                hasStepCounterSensor = false,
                hasActivityRecognitionPermission = false,
            ),
        )
        assertNull("24h exercise-inflated avg HR must NEVER be written into restingHeartRateBpm", avgOnlyFused.restingHeartRateBpm)
        assertEquals(88, avgOnlyFused.avgHeartRateBpm)

        val restingOnly = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(healthConnectEnabled = true, healthHeartRateEnabled = true),
                todayDateIso = "2026-12-11", isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true, hasHealthStepsPermission = false,
                hcHeartRateBpm = 58, hcAvgHeartRateBpm = 92,
                hasStepCounterSensor = false, hasActivityRecognitionPermission = false,
            ),
        )
        assertNull(restingOnly.avgHeartRateBpm)
        val stepInput = HealthFusionInput(
            settings = PrivacySettings(healthConnectEnabled = true, healthStepsEnabled = true),
            todayDateIso = "2026-12-11", isHealthConnectAvailable = true,
            hasAnyHealthConnectPermission = true, hasHealthStepsPermission = true,
            hcSteps = 500, hasStepCounterSensor = true,
            hasActivityRecognitionPermission = true, hardwareSteps = 100,
        )
        val counted = HealthFusionEngine.fuse(stepInput)
        val missed = HealthFusionEngine.fuse(stepInput.copy(hcSteps = null, previousTodaySnapshot = counted))
        val missedAgain = HealthFusionEngine.fuse(stepInput.copy(hcSteps = null, previousTodaySnapshot = missed))
        assertEquals(500, missedAgain.todaySteps)
        assertEquals(counted.stepsSource, missedAgain.stepsSource)

        // Check permission constants exist for resting HR + sleep + HR
        assertTrue(HealthPermission.getReadPermission(RestingHeartRateRecord::class).contains("RESTING_HEART_RATE"))
        assertTrue(HealthPermission.getReadPermission(HeartRateRecord::class).contains("HEART_RATE"))
        assertTrue(HealthPermission.getReadPermission(SleepSessionRecord::class).contains("SLEEP"))
    }

    @Test
    fun coordinateBorders_shenzhenAndZhuhaiStayMainland_whileHongKongAndMacauStayExcluded() {
        // Mainland Shenzhen & Zhuhai coastal points MUST stay inside Mainland China GCJ-02
        assertTrue("Shenzhen Shekou", CoordinateSystemDetector.isInChinaMainland(22.485, 113.918))
        assertTrue("Shenzhen Bay", CoordinateSystemDetector.isInChinaMainland(22.498, 113.945))
        assertTrue("Shenzhen Futian Port", CoordinateSystemDetector.isInChinaMainland(22.518, 114.068))
        assertTrue("Shenzhen Luohu", CoordinateSystemDetector.isInChinaMainland(22.532, 114.118))
        assertTrue("Shenzhen Dapeng", CoordinateSystemDetector.isInChinaMainland(22.520, 114.480))
        assertTrue("Zhuhai Hengqin", CoordinateSystemDetector.isInChinaMainland(22.145, 113.530))
        assertTrue("Zhuhai Gongbei", CoordinateSystemDetector.isInChinaMainland(22.219, 113.550))

        // Hong Kong & Macau SAR points MUST remain excluded (true WGS-84, zero 500m shift)
        assertFalse("Hong Kong Central", CoordinateSystemDetector.isInChinaMainland(22.280, 114.159))
        assertFalse("Hong Kong Airport", CoordinateSystemDetector.isInChinaMainland(22.308, 113.918))
        assertFalse("Hong Kong Tsim Sha Tsui", CoordinateSystemDetector.isInChinaMainland(22.297, 114.172))
        assertFalse("Macau Peninsula", CoordinateSystemDetector.isInChinaMainland(22.198, 113.548))
        assertFalse("Macau Taipa", CoordinateSystemDetector.isInChinaMainland(22.158, 113.560))

        // Overseas & Taiwan remain excluded
        assertFalse("Taipei", CoordinateSystemDetector.isInChinaMainland(25.033, 121.565))
        assertFalse("Tokyo", CoordinateSystemDetector.isInChinaMainland(35.681, 139.767))
    }

    @Test
    fun fullDuplexAudio_respectsConnectedHeadsetsInsteadOfForcingSpeakerphone() {
        assertTrue(
            "No headset connected -> speakerphone ON by default",
            FullDuplexAudioEngine.resolveInitialSpeakerState(
                listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
            ),
        )
        assertFalse(
            "Wired headset connected -> MUST NOT force speakerphone",
            FullDuplexAudioEngine.resolveInitialSpeakerState(
                listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADSET),
            ),
        )
        assertFalse(
            "USB-C headset connected -> MUST NOT force speakerphone",
            FullDuplexAudioEngine.resolveInitialSpeakerState(
                listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_USB_HEADSET),
            ),
        )
        assertFalse(
            "Bluetooth SCO headset connected -> MUST NOT force speakerphone",
            FullDuplexAudioEngine.resolveInitialSpeakerState(
                listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_SCO),
            ),
        )
        assertFalse(
            "BLE LE Audio headset connected -> MUST NOT force speakerphone",
            FullDuplexAudioEngine.resolveInitialSpeakerState(
                listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLE_HEADSET),
            ),
        )
    }

    @Test
    fun hardwareStepCounter_throttlesContinuousDataStoreWrites() {
        assertTrue(
            "First reading must persist immediately",
            HardwareStepCounterEngine.shouldPersistContinuousSample(
                rawValue = 100f,
                todayDateIso = "2026-12-11",
                nowMs = 1_000L,
                lastPersistedRaw = -1f,
                lastPersistedDateIso = "",
                lastPersistedAtMs = 0L,
            ),
        )
        assertFalse(
            "Small 3-step increment within 5s must be throttled in RAM",
            HardwareStepCounterEngine.shouldPersistContinuousSample(
                rawValue = 103f,
                todayDateIso = "2026-12-11",
                nowMs = 6_000L,
                lastPersistedRaw = 100f,
                lastPersistedDateIso = "2026-12-11",
                lastPersistedAtMs = 1_000L,
            ),
        )
        assertTrue(
            "Delta >= 20 steps must flush to DataStore",
            HardwareStepCounterEngine.shouldPersistContinuousSample(
                rawValue = 120f,
                todayDateIso = "2026-12-11",
                nowMs = 6_000L,
                lastPersistedRaw = 100f,
                lastPersistedDateIso = "2026-12-11",
                lastPersistedAtMs = 1_000L,
            ),
        )
        assertTrue(
            "Elapsed >= 30s must flush to DataStore",
            HardwareStepCounterEngine.shouldPersistContinuousSample(
                rawValue = 101f,
                todayDateIso = "2026-12-11",
                nowMs = 31_000L,
                lastPersistedRaw = 100f,
                lastPersistedDateIso = "2026-12-11",
                lastPersistedAtMs = 1_000L,
            ),
        )
        assertTrue(
            "Date rollover must flush immediately",
            HardwareStepCounterEngine.shouldPersistContinuousSample(
                rawValue = 101f,
                todayDateIso = "2026-12-12",
                nowMs = 2_000L,
                lastPersistedRaw = 100f,
                lastPersistedDateIso = "2026-12-11",
                lastPersistedAtMs = 1_000L,
            ),
        )
    }

    @Test
    fun safeWebViewResourceInterceptor_bypassesHeavy3dAssetsToAvoidOom() {
        assertTrue(SafeWebViewProxyHelper.isHeavyStaticOr3dAsset("http://192.168.1.5:6322/map/assets/scene.glb"))
        assertTrue(SafeWebViewProxyHelper.isHeavyStaticOr3dAsset("http://192.168.1.5:6322/map/assets/sky.ktx2"))
        assertTrue(SafeWebViewProxyHelper.isHeavyStaticOr3dAsset("http://192.168.1.5:6322/map/assets/draco.wasm"))
        assertTrue(SafeWebViewProxyHelper.isHeavyStaticOr3dAsset("http://192.168.1.5:6322/map/models/sofa.bin"))
        assertFalse(SafeWebViewProxyHelper.isHeavyStaticOr3dAsset("http://192.168.1.5:6322/map/index.html"))
        assertFalse(SafeWebViewProxyHelper.isHeavyStaticOr3dAsset("http://192.168.1.5:6322/map/api/tiles/12/1/2.pbf"))

        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/map/").toString()
            val trustedOrigin = SafeWebViewOriginGuard.extractOrigin(baseUrl)
            val interceptor = SafeWebViewResourceInterceptor(
                okHttpClient = OkHttpClient(),
                bearerTokenProvider = { "tok_oom" },
            )
            val glbRes = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = server.url("/map/models/cottage.glb").toString(),
                method = "GET",
                isForMainFrame = false,
            )
            assertNull("Heavy .glb 3D model MUST bypass synchronous interceptor", glbRes)
            assertEquals("Zero OkHttp calls should be made for bypassed .glb assets", 0, server.requestCount)

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/javascript")
                    .setBody("console.log('ok');"),
            )
            val jsRes = interceptor.fetchSameOriginGet(
                trustedOrigin = trustedOrigin,
                requestUrl = server.url("/map/js/app.js").toString(),
                method = "GET",
                isForMainFrame = false,
            )
            assertNotNull("Small JS asset still intercepted when interceptor is attached", jsRes)
        } finally {
            server.shutdown()
        }
    }
}
