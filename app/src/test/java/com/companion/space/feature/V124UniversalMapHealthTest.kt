package com.companion.space.feature

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.space.core.activity.GentleRoutineDetector
import com.companion.space.core.activity.RoutineObservation
import com.companion.space.core.health.HardwareStepCounterEngine
import com.companion.space.core.health.HardwareStepReadResult
import com.companion.space.core.health.HealthFusionEngine
import com.companion.space.core.health.HealthFusionInput
import com.companion.space.core.health.HealthStateStore
import com.companion.space.core.health.StepCounterLedgerState
import com.companion.space.core.health.StepCounterReducer
import io.mockk.every
import io.mockk.mockk
import com.companion.space.core.location.LocationTrailDeduplicator
import com.companion.space.core.location.SingleFlightCoalescer
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.StepsSource
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.feature.home.HealthCardCopy
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import com.companion.space.feature.map.resolveDualCityHeaderState
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.widget.WidgetDisplaySnapshot
import com.companion.space.widget.WidgetStateStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class V124UniversalMapHealthTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // -------------------------------------------------------------------------
    // 1. HardwareStepCounterEngine / StepCounterReducer
    //    (normal increment, midnight rollover, reboot counter reset, NaN guard)
    // -------------------------------------------------------------------------

    @Test
    fun stepCounterReducer_handlesNormalIncrementMidnightRolloverAndDeviceRebootWithZeroDrift() {
        val day1 = "2026-12-01"
        val day2 = "2026-12-02"

        // First reading establishes baseline = 10_000 -> 0 steps so far since activation
        val init = StepCounterReducer.reduce(
            previous = StepCounterLedgerState(),
            rawCounterValue = 10_000f,
            todayDateIso = day1,
            currentBootCount = 5,
            nowMs = 1_000L,
        )
        assertEquals(day1, init.dateIso)
        assertEquals(0, init.todaySteps)
        assertEquals(10_000f, init.baselineRawCounter, 0.01f)

        // Normal same-day increment (+1,450 steps)
        val midDay = StepCounterReducer.reduce(
            previous = init,
            rawCounterValue = 11_450f,
            todayDateIso = day1,
            currentBootCount = 5,
            nowMs = 2_000L,
        )
        assertEquals(1_450, midDay.todaySteps)
        assertEquals(0, midDay.accumulatedBeforeReboot)

        // Device reboots mid-day: BOOT_COUNT increments to 6 and raw hardware counter resets to 320!
        val afterReboot = StepCounterReducer.reduce(
            previous = midDay,
            rawCounterValue = 320f,
            todayDateIso = day1,
            currentBootCount = 6,
            nowMs = 3_000L,
        )
        assertEquals(1_450, afterReboot.accumulatedBeforeReboot)
        assertEquals(1_770, afterReboot.todaySteps)
        assertEquals(0f, afterReboot.baselineRawCounter, 0.01f)

        // Additional walking after reboot (+230 steps -> raw 550 -> 1450 + 550 = 2000)
        val evening = StepCounterReducer.reduce(
            previous = afterReboot,
            rawCounterValue = 550f,
            todayDateIso = day1,
            currentBootCount = 6,
            nowMs = 4_000L,
        )
        assertEquals(2_000, evening.todaySteps)

        // Second reboot detected purely via raw counter drop (even when bootCount unavailable = -1)
        val afterSecondReboot = StepCounterReducer.reduce(
            previous = evening,
            rawCounterValue = 120f,
            todayDateIso = day1,
            currentBootCount = -1,
            nowMs = 5_000L,
        )
        assertEquals(2_000, afterSecondReboot.accumulatedBeforeReboot)
        assertEquals(2_120, afterSecondReboot.todaySteps)

        // Midnight 00:00 rollover -> resets cleanly to 0 with new baseline!
        val nextDayFirst = StepCounterReducer.reduce(
            previous = afterSecondReboot,
            rawCounterValue = 120f,
            todayDateIso = day2,
            currentBootCount = 6,
            nowMs = 6_000L,
        )
        assertEquals(day2, nextDayFirst.dateIso)
        assertEquals(0, nextDayFirst.todaySteps)
        assertEquals(0, nextDayFirst.accumulatedBeforeReboot)
        assertEquals(120f, nextDayFirst.baselineRawCounter, 0.01f)

        val nextDayWalk = StepCounterReducer.reduce(
            previous = nextDayFirst,
            rawCounterValue = 620f,
            todayDateIso = day2,
            currentBootCount = 6,
            nowMs = 7_000L,
        )
        assertEquals(500, nextDayWalk.todaySteps)

        // Invalid NaN / negative hardware noise is strictly ignored
        val afterInvalid = StepCounterReducer.reduce(
            previous = nextDayWalk,
            rawCounterValue = Float.NaN,
            todayDateIso = day2,
            currentBootCount = 6,
            nowMs = 8_000L,
        )
        assertEquals(500, afterInvalid.todaySteps)
    }

    @Test
    fun hardwareStepCounterEngine_reportsUnsupportedHardwareGracefullyOnSensorlessDevice() = runTest {
        val dsScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "sensorless_hw_test.preferences_pb") },
        )
        val store = HealthStateStore(ds)
        val mockSensorManager = mockk<SensorManager>()
        every { mockSensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) } returns null
        val mockContext = mockk<Context>()
        every { mockContext.getSystemService(Context.SENSOR_SERVICE) } returns mockSensorManager

        val engine = HardwareStepCounterEngine(mockContext, store)
        assertFalse(engine.hasStepCounterSensor())
        assertEquals(HardwareStepReadResult.UnsupportedHardware, engine.readTodaySteps("2026-12-02"))
    }

    @Test
    fun healthStateStore_persistsTodaySummaryAndRollsOverAtMidnight() = runTest {
        val dsScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "health_state_test.preferences_pb") },
        )
        val store = HealthStateStore(ds)

        val snap = HealthSummarySnapshot(
            todaySteps = 4_820,
            lastNightSleepHours = 7.5,
            restingHeartRateBpm = 64,
            syncedAtMs = 1_700_000_000_000L,
            dateIso = "2026-12-02",
            stepsSource = StepsSource.MERGED,
            syncState = HealthSyncState.READY,
            statusDetail = "已融合健康连接与本机计步",
        )
        store.saveTodaySummary(snap)

        // Cold start on same day immediately restores 4,820 steps (NEVER resets to null!)
        val sameDay = store.readTodaySummary("2026-12-02")
        assertNotNull(sameDay)
        assertEquals(4_820, sameDay!!.todaySteps)
        assertEquals(StepsSource.MERGED, sameDay.stepsSource)
        assertEquals(HealthSyncState.READY, sameDay.syncState)

        // Next calendar day cleanly expires yesterday's snapshot
        val nextDay = store.readTodaySummary("2026-12-03")
        assertNull(nextDay)
    }

    // -------------------------------------------------------------------------
    // 2. Dual-Source Health Fusion & Explicit 7-State Machine
    // -------------------------------------------------------------------------

    @Test
    fun healthFusionEngine_coversAllStatesDualSourceFusionAndOemNoWriterFallback() {
        val today = "2026-12-02"
        val enabledSteps = PrivacySettings(healthConnectEnabled = true, healthStepsEnabled = true)

        // 1. DISABLED
        val disabled = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(healthConnectEnabled = false),
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = false,
                hasHealthStepsPermission = false,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = false,
            ),
        )
        assertEquals(HealthSyncState.DISABLED, disabled.syncState)

        // 2. NO_METRICS_SELECTED
        val noMetrics = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(healthConnectEnabled = true),
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = true,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = true,
            ),
        )
        assertEquals(HealthSyncState.NO_METRICS_SELECTED, noMetrics.syncState)

        // 3. UNSUPPORTED_HARDWARE (sensorless emulator/tablet without Health Connect)
        val unsupported = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = enabledSteps,
                todayDateIso = today,
                isHealthConnectAvailable = false,
                hasAnyHealthConnectPermission = false,
                hasHealthStepsPermission = false,
                hasStepCounterSensor = false,
                hasActivityRecognitionPermission = false,
            ),
        )
        assertEquals(HealthSyncState.UNSUPPORTED_HARDWARE, unsupported.syncState)

        // 4. NEEDS_PERMISSION (sensor present, no ACTIVITY_RECOGNITION and no HC permission)
        val needsPerm = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = enabledSteps,
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = false,
                hasHealthStepsPermission = false,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = false,
            ),
        )
        assertEquals(HealthSyncState.NEEDS_PERMISSION, needsPerm.syncState)

        // 5. NO_WRITER_DATA (HC granted, 0 writers -> null, no hardware step sensor)
        val noWriter = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = enabledSteps,
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = true,
                hcSteps = null,
                hasStepCounterSensor = false,
                hasActivityRecognitionPermission = false,
            ),
        )
        assertEquals(HealthSyncState.NO_WRITER_DATA, noWriter.syncState)
        assertNull(noWriter.todaySteps)

        // 6. OEM fallback: Health Connect has 0 writers (hcSteps == null), hardware pedometer delivers 3,210!
        val hwFallback = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = enabledSteps,
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = true,
                hcSteps = null,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = true,
                hardwareSteps = 3_210,
            ),
        )
        assertEquals(HealthSyncState.READY, hwFallback.syncState)
        assertEquals(3_210, hwFallback.todaySteps)
        assertEquals(StepsSource.HARDWARE_SENSOR, hwFallback.stepsSource)

        // 7. Dual-source MERGED: maxOfNotNull(hcSteps=5120, hwSteps=4890) == 5120 (ZERO double count!)
        val merged = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = enabledSteps,
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = true,
                hcSteps = 5_120,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = true,
                hardwareSteps = 4_890,
            ),
        )
        assertEquals(HealthSyncState.READY, merged.syncState)
        assertEquals(5_120, merged.todaySteps)
        assertEquals(StepsSource.MERGED, merged.stepsSource)

        // 8. ERROR state when read fails and no valid data exists
        val errorState = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = enabledSteps,
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = true,
                hasStepCounterSensor = false,
                hasActivityRecognitionPermission = false,
                errorMessage = "健康连接服务暂时繁忙",
            ),
        )
        assertEquals(HealthSyncState.ERROR, errorState.syncState)

        // 9. Anti-clobber: transient empty read on same day preserves previous 5,120 steps!
        val preserved = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = enabledSteps,
                todayDateIso = today,
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = true,
                hcSteps = null,
                hasStepCounterSensor = true,
                hasActivityRecognitionPermission = true,
                hardwareSteps = null,
                previousTodaySnapshot = merged,
            ),
        )
        assertEquals(HealthSyncState.READY, preserved.syncState)
        assertEquals(5_120, preserved.todaySteps)

        // 10. HealthCardCopy NEVER emits dead "步数待同步" across ALL HealthSyncState values!
        HealthSyncState.entries.forEach { st ->
            val snap = HealthSummarySnapshot(syncState = st)
            val p = HealthCardCopy.formatPrimaryLine(enabled = true, summary = snap)
            val s = HealthCardCopy.formatSecondaryLine(enabled = true, summary = snap)
            assertFalse("Primary must never say 步数待同步 for $st: $p", p.contains("步数待同步"))
            assertFalse("Secondary must never say 步数待同步 for $st: $s", s.contains("步数待同步"))
        }
    }

    // -------------------------------------------------------------------------
    // 3. Location Single-Flight Mutex Coalescing + <30m Trail Dedup + Midnight Rollover
    // -------------------------------------------------------------------------

    @Test
    fun singleFlightCoalescer_deduplicatesConcurrentStartupTriggers() = runTest {
        var now = 10_000L
        val executions = AtomicInteger(0)
        val gate = CompletableDeferred<String>()
        val coalescer = SingleFlightCoalescer<String>(
            coalesceWindowMs = 4_000L,
            clockMs = { now },
        )

        // 5 concurrent startup triggers hit execute() simultaneously -> strictly 1 underlying execution!
        val deferreds = (1..5).map {
            async {
                coalescer.execute {
                    executions.incrementAndGet()
                    gate.await()
                }
            }
        }
        testScheduler.runCurrent()
        assertEquals(1, executions.get())
        gate.complete("fix_ok")
        val results = deferreds.awaitAll()
        assertTrue(results.all { it == "fix_ok" })
        assertEquals(1, executions.get())

        // Follow-up trigger 1.5s later inside coalesce window reuses fresh result (0 extra executions!)
        now += 1_500L
        val coalesced = coalescer.execute {
            executions.incrementAndGet()
            "fix_should_not_run"
        }
        assertEquals("fix_ok", coalesced)
        assertEquals(1, executions.get())

        // After coalesce window expires (>4s), fresh execution proceeds cleanly
        now += 5_000L
        val fresh = coalescer.execute {
            executions.incrementAndGet()
            "fix_fresh"
        }
        assertEquals("fix_fresh", fresh)
        assertEquals(2, executions.get())
    }

    @Test
    fun locationTrailDeduplicator_mergesWithin30mAnd10Min_respectsMidnight_andCollapsesSpans() {
        val zone = ZoneId.of("UTC")
        val day1EndMs = LocalDate.of(2026, 12, 1).atTime(23, 55).atZone(zone).toInstant().toEpochMilli()
        val day1Plus5m = day1EndMs + 5L * 60L * 1000L // 00:00 next day!
        val day1Minus5m = day1EndMs - 5L * 60L * 1000L // 23:50 same day

        val latest = LocationTrailPoint(
            id = 10L,
            latitude = 31.230400,
            longitude = 121.473700,
            coordSystem = "gcj02",
            provider = "gps",
            accuracyMeters = 10f,
            addressLabel = "上海市 · 黄浦区人民大道",
            motionState = "stationary",
            recordedAtMs = day1Minus5m,
        )

        // Same day, ~11m away (<30m), same label, 5 min later -> MUST merge!
        assertTrue(
            LocationTrailDeduplicator.shouldMergeIntoLatest(
                latest = latest,
                newLat = 31.230500,
                newLon = 121.473700,
                newLabel = "上海市 · 黄浦区人民大道",
                newTimestampMs = day1EndMs,
                zoneId = zone,
            ),
        )

        // Same label & position, but >10 minutes apart -> do NOT merge
        assertFalse(
            LocationTrailDeduplicator.shouldMergeIntoLatest(
                latest = latest,
                newLat = 31.230450,
                newLon = 121.473700,
                newLabel = "上海市 · 黄浦区人民大道",
                newTimestampMs = day1Minus5m + 12L * 60L * 1000L,
                zoneId = zone,
            ),
        )

        // >30m away (~111m) -> do NOT merge
        assertFalse(
            LocationTrailDeduplicator.shouldMergeIntoLatest(
                latest = latest,
                newLat = 31.231400,
                newLon = 121.473700,
                newLabel = "上海市 · 黄浦区人民大道",
                newTimestampMs = day1EndMs,
                zoneId = zone,
            ),
        )

        // Different label -> do NOT merge
        assertFalse(
            LocationTrailDeduplicator.shouldMergeIntoLatest(
                latest = latest,
                newLat = 31.230400,
                newLon = 121.473700,
                newLabel = "上海市 · 静安区南京西路",
                newTimestampMs = day1EndMs,
                zoneId = zone,
            ),
        )

        // Across midnight rollover (23:55 -> 00:00 next day, only 5 min delta!) -> MUST NOT merge!
        val at2355 = latest.copy(recordedAtMs = day1EndMs)
        assertFalse(
            LocationTrailDeduplicator.shouldMergeIntoLatest(
                latest = at2355,
                newLat = 31.230400,
                newLon = 121.473700,
                newLabel = "上海市 · 黄浦区人民大道",
                newTimestampMs = day1Plus5m,
                zoneId = zone,
            ),
        )

        // Consecutive identical places collapse into stay span (eliminates duplicate 18:48 / 18:48 rows)
        val collapsed = LocationTrailDeduplicator.collapseConsecutiveTrailPoints(
            pointsNewestFirst = listOf(
                latest.copy(id = 3L, recordedAtMs = 300_000L, addressLabel = "街角咖啡馆"),
                latest.copy(id = 2L, recordedAtMs = 200_000L, addressLabel = "街角咖啡馆"),
                latest.copy(id = 1L, recordedAtMs = 100_000L, addressLabel = "滨江公园"),
            ),
        )
        assertEquals(2, collapsed.size)
        assertEquals("街角咖啡馆", collapsed[0].label)
        assertEquals(200_000L, collapsed[0].startAtMs)
        assertEquals(300_000L, collapsed[0].endAtMs)
        assertEquals(2, collapsed[0].pointCount)
        assertEquals("滨江公园", collapsed[1].label)
        assertEquals(1, collapsed[1].pointCount)
    }

    // -------------------------------------------------------------------------
    // 4. SafeWebView URL Hash Invariance (#lat=), Embedded Map URL, SSE/Range & Bridge
    // -------------------------------------------------------------------------

    @Test
    fun safeWebViewProxyHelper_preventsHashReloadLoopAndPassesThroughSseAndRange() {
        val baseMapUrl = SafeWebViewProxyHelper.buildEmbeddedMapUrl(
            baseUrl = "http://192.168.1.20:6322/",
            encodedToken = "tok_123",
            isDarkTheme = true,
        )
        assertEquals("http://192.168.1.20:6322/map/?embed=android&theme=night", baseMapUrl)
        assertFalse("Embedded map URL must NOT leak token in query string", baseMapUrl.contains("token="))

        // MapLibre mutates window.location.hash to #lat=...&lng=...&z=... -> MUST NOT reload!
        val mutatedWebViewUrl = "$baseMapUrl#lat=31.2304&lng=121.4737&z=11.5&pitch=45"
        assertFalse(
            "Hash-only change MUST NOT trigger WebView.loadUrl() reload loop",
            SafeWebViewProxyHelper.shouldReloadWebView(
                lastLoadedUrl = baseMapUrl,
                currentWebViewUrl = mutatedWebViewUrl,
                targetUrl = baseMapUrl,
            ),
        )

        // Switching theme from dark (night) -> light (courtyard) IS a genuine URL change -> MUST reload!
        val lightMapUrl = SafeWebViewProxyHelper.buildEmbeddedMapUrl(
            baseUrl = "http://192.168.1.20:6322",
            encodedToken = "tok_123",
            isDarkTheme = false,
        )
        assertEquals("http://192.168.1.20:6322/map/?embed=android&theme=courtyard", lightMapUrl)
        assertTrue(
            SafeWebViewProxyHelper.shouldReloadWebView(
                lastLoadedUrl = baseMapUrl,
                currentWebViewUrl = mutatedWebViewUrl,
                targetUrl = lightMapUrl,
            ),
        )

        // SSE & PMTiles Range requests are NOT intercepted (return null -> Chromium streams natively!)
        val server = MockWebServer()
        server.start()
        try {
            val mapRoot = server.url("/map/").toString()
            val origin = SafeWebViewOriginGuard.extractOrigin(mapRoot)
            val interceptor = SafeWebViewResourceInterceptor(
                okHttpClient = OkHttpClient(),
                bearerTokenProvider = { "tok_123" },
            )
            assertNull(
                "SSE text/event-stream must bypass OkHttp byte-array buffering",
                interceptor.fetchSameOriginGet(
                    trustedOrigin = origin,
                    requestUrl = server.url("/map/api/events").toString(),
                    method = "GET",
                    requestHeaders = mapOf("Accept" to "text/event-stream"),
                ),
            )
            assertNull(
                "PMTiles Range request must bypass OkHttp so Chromium handles HTTP 206 natively",
                interceptor.fetchSameOriginGet(
                    trustedOrigin = origin,
                    requestUrl = server.url("/map/tiles/world.pmtiles").toString(),
                    method = "GET",
                    requestHeaders = mapOf("Range" to "bytes=0-16383"),
                ),
            )
            // Normal asset still works cleanly when interceptor is used
            server.enqueue(MockResponse().setResponseCode(200).addHeader("Content-Type", "text/css").setBody("body{}"))
            val css = interceptor.fetchSameOriginGet(
                trustedOrigin = origin,
                requestUrl = server.url("/map/style.css").toString(),
                method = "GET",
            )
            assertNotNull(css)
            assertEquals(200, css!!.statusCode)
        } finally {
            server.shutdown()
        }

        // CompanionAndroidBridgeHelper decodes valid PNG dataUrl & resolves native sub-views
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        val b64 = Base64.getEncoder().encodeToString(pngHeader)
        val decoded = CompanionAndroidBridgeHelper.decodePostcardDataUrl("data:image/png;base64,$b64")
        assertNotNull(decoded)
        assertEquals("image/png", decoded!!.mimeType)
        assertEquals("png", decoded.extension)
        assertArrayEquals(pngHeader, decoded.bytes)
        assertNull(CompanionAndroidBridgeHelper.decodePostcardDataUrl("javascript:alert(1)"))
        assertEquals(
            CompanionAndroidBridgeHelper.NativeSubViewTarget.PRIVACY_PLACES,
            CompanionAndroidBridgeHelper.resolveSubViewTarget("privacy"),
        )
        assertEquals(
            CompanionAndroidBridgeHelper.NativeSubViewTarget.LOCAL_RADAR,
            CompanionAndroidBridgeHelper.resolveSubViewTarget("radar"),
        )
    }

    // -------------------------------------------------------------------------
    // 5. WidgetStateStore Null-Clobber Guard & Midnight Rollover
    // -------------------------------------------------------------------------

    @Test
    fun widgetStateStore_guardsAgainstNullClobberAndRollsOverAtMidnight() {
        val day1 = "2026-12-02"
        val day2 = "2026-12-03"

        val initial = WidgetDisplaySnapshot()
        val withSteps = WidgetStateStore.mergeHealthSteps(initial, incomingSteps = 6_420, todayDateIso = day1, nowMs = 1_000L)
        assertEquals(6_420, withSteps.todaySteps)
        assertEquals(day1, withSteps.stepsDateIso)
        assertEquals(6_420, withSteps.effectiveTodaySteps(day1))

        // Transient null step sync on SAME day MUST NOT clobber 6,420!
        val afterNull = WidgetStateStore.mergeHealthSteps(withSteps, incomingSteps = null, todayDateIso = day1, nowMs = 2_000L)
        assertEquals(6_420, afterNull.todaySteps)
        assertEquals(day1, afterNull.stepsDateIso)

        // Lower transient reading on same day preserves higher valid count
        val afterLower = WidgetStateStore.mergeHealthSteps(afterNull, incomingSteps = 6_100, todayDateIso = day1, nowMs = 3_000L)
        assertEquals(6_420, afterLower.todaySteps)

        // Higher reading updates cleanly
        val afterHigher = WidgetStateStore.mergeHealthSteps(afterLower, incomingSteps = 7_050, todayDateIso = day1, nowMs = 4_000L)
        assertEquals(7_050, afterHigher.todaySteps)

        // Reading on next calendar day expires yesterday's steps immediately!
        assertNull(afterHigher.effectiveTodaySteps(day2))
        val rolledOver = WidgetStateStore.mergeHealthSteps(afterHigher, incomingSteps = null, todayDateIso = day2, nowMs = 5_000L)
        assertNull(rolledOver.todaySteps)
        assertEquals(day2, rolledOver.stepsDateIso)
    }

    // -------------------------------------------------------------------------
    // 6. GentleRoutineDetector Decoupled from Saved Home Geofence + DualCity Synced Empty
    // -------------------------------------------------------------------------

    @Test
    fun gentleRoutineDetector_worksWithoutSavedHomePlace_andDualCityExitsSyncingAfterFetch() {
        val detector = GentleRoutineDetector()

        // No saved "home" place -> nighttime + charging + screen off 25m emits bedtime_likely!
        val noHomeBedtime = detector.evaluate(
            enabled = true,
            observation = RoutineObservation(
                hourOfDay = 23,
                isInsideHomeGeofence = false,
                isCharging = true,
                isScreenOn = false,
                isDeviceUnlocked = false,
                screenOffDurationMs = 25L * 60L * 1000L,
                nowMs = 1_700_000_000_000L,
                hasSavedHomePlace = false,
            ),
        )
        assertEquals(GentleRoutineDetector.SIGNAL_BEDTIME_LIKELY, noHomeBedtime)

        // When user DOES have a saved "home" place and is outside it -> does NOT emit bedtime_likely
        detector.reset()
        val awayFromHome = detector.evaluate(
            enabled = true,
            observation = RoutineObservation(
                hourOfDay = 23,
                isInsideHomeGeofence = false,
                isCharging = true,
                isScreenOn = false,
                isDeviceUnlocked = false,
                screenOffDurationMs = 25L * 60L * 1000L,
                nowMs = 1_700_000_000_000L,
                hasSavedHomePlace = true,
            ),
        )
        assertNull(awayFromHome)

        // Dual-City header does NOT hang on "同步中" / "正在同步状态…" after initial fetch finishes empty
        val afterEmptyFetch = resolveDualCityHeaderState(
            isPaired = true,
            roleName = "林晚",
            userCity = "",
            companionCity = "",
            distanceKm = null,
            companionWeatherLabel = "",
            companionTempC = null,
            companionCoords = null,
            hasCompletedInitialSync = true,
        )
        assertFalse(afterEmptyFetch.title.contains("同步中"))
        assertFalse(afterEmptyFetch.companionStatusText.contains("正在同步"))
    }
}
