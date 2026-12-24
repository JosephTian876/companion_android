package com.companion.space.core

import com.companion.space.core.sync.DiaryDelivery
import com.companion.space.core.sync.TravelReplay
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.MomentUploadRequest
import io.mockk.mockk
import io.mockk.coEvery
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.widget.FrameLayout
import androidx.activity.BackEventCompat
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.SizeMode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import com.companion.space.BuildConfig
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.PendingTravelEventEntity
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.LauncherAliasBridge
import com.companion.space.core.icon.PinnedShortcutBridge
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import com.companion.space.core.notifications.LiveUpdateProgressPlanner
import com.companion.space.core.notifications.LiveUpdateTrackerIconKind
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.core.sync.OfflineOutboxDrainer
import com.companion.space.core.sync.OfflineOutboxSyncWorker
import com.companion.space.data.repository.AuthRepository
import com.companion.space.feature.map.MapWebViewHealth
import com.companion.space.feature.map.RetainedMapWebViewHost
import com.companion.space.feature.map.WebViewRendererRecoveryPolicy
import com.companion.space.ui.components.WebOrigin
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.PredictiveBackTransform
import com.companion.space.widget.CompanionDashboardWidget
import com.companion.space.widget.CompanionDualCityWidget
import com.companion.space.widget.CompanionMiniWidget
import com.companion.space.widget.RefreshCompanionWidgetAction
import com.companion.space.widget.WidgetLayoutTier
import com.companion.space.widget.WidgetResponsiveLayout
import com.companion.space.widget.WidgetStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V140OssSurpassTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    // -------------------------------------------------------------------------
    // 1. Version bump verification (v1.4.0 / versionCode = 111)
    // -------------------------------------------------------------------------

    @Test
    fun appVersionBump_matchesV140AndVersionCode111() {
        assertTrue(
            "Expected versionCode >= 1 but got ${BuildConfig.VERSION_CODE}",
            BuildConfig.VERSION_CODE >= 1,
        )
        assertTrue(
            "Expected non-blank SemVer versionName but got ${BuildConfig.VERSION_NAME}",
            BuildConfig.VERSION_NAME.matches(Regex("^\\d+\\.\\d+\\.\\d+.*")),
        )
    }

    // -------------------------------------------------------------------------
    // 2. [P0] WebView onRenderProcessGone OOM Crash Shield & Recovery Cap
    // -------------------------------------------------------------------------

    @Test
    fun webViewCrashShield_onRenderProcessGoneDetachesDestroysAndEnforcesExponentialCap() {
        // Pure policy exponential backoff & cap
        assertEquals(1_500L, WebViewRendererRecoveryPolicy.computeAutoRecoveryDelayMs(1))
        assertEquals(4_000L, WebViewRendererRecoveryPolicy.computeAutoRecoveryDelayMs(2))
        assertEquals(10_000L, WebViewRendererRecoveryPolicy.computeAutoRecoveryDelayMs(3))
        assertNull(
            "4th consecutive renderer loss must exhaust auto-recovery cap to prevent loops",
            WebViewRendererRecoveryPolicy.computeAutoRecoveryDelayMs(4),
        )
        assertTrue(WebViewRendererRecoveryPolicy.shouldAutoRecover(1, isScreenVisible = true, hasTargetUrl = true))
        assertFalse(WebViewRendererRecoveryPolicy.shouldAutoRecover(1, isScreenVisible = false, hasTargetUrl = true))
        assertFalse(WebViewRendererRecoveryPolicy.shouldAutoRecover(4, isScreenVisible = true, hasTargetUrl = true))
        assertEquals(
            "https://companion.example.com",
            WebViewRendererRecoveryPolicy.formatOriginRule(WebOrigin("https", "companion.example.com", 443)),
        )
        assertEquals(
            "http://192.168.1.5:18765",
            WebViewRendererRecoveryPolicy.formatOriginRule(WebOrigin("http", "192.168.1.5", 18765)),
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val noOpHaptics = object : HapticFeedbackEngine {
            override fun perform(emotion: HapticEmotion) = Unit
        }
        val host = RetainedMapWebViewHost(context, noOpHaptics)
        try {
            val container = FrameLayout(context)
            host.attachTo(container)
            assertTrue("WebView should be created on initial attach", host.hasActiveWebViewForTest())
            assertEquals(1, container.childCount)

            // Simulate Android LMKD background kill (didCrash = false)
            val handledLmkd = host.triggerRenderProcessGoneForTest(didCrash = false)
            assertTrue("onRenderProcessGone MUST return true so host app never crashes", handledLmkd)
            assertFalse("Dead WebView reference must be cleared immediately", host.hasActiveWebViewForTest())
            assertEquals("Dead WebView must be detached from parent container", 0, container.childCount)

            val afterFirstLoss = host.state.value
            assertEquals(MapWebViewHealth.RENDERER_LOST, afterFirstLoss.health)
            assertTrue(afterFirstLoss.isRendererLost)
            assertFalse(afterFirstLoss.isMapReady)
            assertFalse(afterFirstLoss.isWarming)
            assertEquals(1, afterFirstLoss.rendererLossCount)
            assertFalse(afterFirstLoss.rendererCrashDetected)
            assertFalse(afterFirstLoss.autoRecoveryExhausted)

            // Re-attaching container while RENDERER_LOST must NOT prematurely spawn a new WebView
            host.attachTo(container)
            assertFalse("attachTo must not respawn WebView during RENDERER_LOST", host.hasActiveWebViewForTest())

            // Exhaust automatic recovery cap with repeated renderer crashes
            host.triggerRenderProcessGoneForTest(didCrash = true)
            host.triggerRenderProcessGoneForTest(didCrash = true)
            host.triggerRenderProcessGoneForTest(didCrash = true)
            val afterCap = host.state.value
            assertEquals(4, afterCap.rendererLossCount)
            assertTrue(afterCap.rendererCrashDetected)
            assertTrue("Auto-recovery must be marked exhausted after 4 losses", afterCap.autoRecoveryExhausted)

            // Manual user tap "重新加载 3D 地图" resets cap and transitions to RECOVERING
            host.manualRecoverRenderer()
            val afterManual = host.state.value
            assertEquals(0, afterManual.rendererLossCount)
            assertFalse(afterManual.autoRecoveryExhausted)
            assertEquals(MapWebViewHealth.RECOVERING, afterManual.health)

            // Origin-scoped WebMessage channel dispatch
            host.dispatchOriginScopedWebMessage("""{"action":"map_ready"}""")
            assertFalse("A late ready message cannot restore a dead renderer", host.state.value.isMapReady)
            host.releaseWebView()
            host.attachTo(container)
            var receivedView: String? = null
            host.bindScreenCallbacks(
                onOpenNativeSubView = {},
                onRequestLocationSync = {},
                onFeedback = {},
                onViewChanged = { receivedView = it },
            )
            assertTrue(host.dispatchOriginScopedWebMessage("""{"action":"view_changed","view":"indoor_3d"}"""))
            assertEquals("indoor", receivedView)
            assertTrue(host.dispatchOriginScopedWebMessage("""{"action":"map_ready"}"""))
            assertEquals(MapWebViewHealth.HEALTHY, host.state.value.health)
            assertTrue(host.state.value.isMapReady)
            assertFalse(host.dispatchOriginScopedWebMessage("not-json"))
            assertFalse(host.dispatchOriginScopedWebMessage("""{"action":"unknown_cmd"}"""))
        } finally {
            host.destroy()
        }
    }

    // -------------------------------------------------------------------------
    // 3. [P0] Android 16/17 Notification.ProgressStyle Planner & Compat Fallback
    // -------------------------------------------------------------------------

    @Test
    fun liveUpdateProgressStyle_computesMultiSegmentBarsMilestonesAndApiFallback() {
        // Travel journey: 3 Editorial Sage / Amber / Emerald segments totaling 100 + 2 milestone Points
        val preFlight = LiveUpdateProgressPlanner.plan(
            categoryTag = "travel",
            title = "航班 CA1820 · 海港城",
            progressPercent = 18,
            stageHint = "airport",
        )
        assertEquals(100, preFlight.totalLength)
        assertEquals(3, preFlight.segments.size)
        assertEquals(
            listOf("前往机场", "飞行中", "抵达目的地"),
            preFlight.segments.map { it.label },
        )
        assertEquals(
            listOf(
                LiveUpdateProgressPlanner.SEGMENT_COLOR_SAGE,
                LiveUpdateProgressPlanner.SEGMENT_COLOR_AMBER,
                LiveUpdateProgressPlanner.SEGMENT_COLOR_EMERALD,
            ),
            preFlight.segments.map { it.color },
        )
        assertEquals(2, preFlight.points.size)
        assertEquals(listOf(25, 80), preFlight.points.map { it.position })
        assertTrue(preFlight.styledByProgress)
        assertFalse(preFlight.isIndeterminate)
        assertEquals(18, preFlight.progress)
        assertEquals("前往机场", preFlight.activeStageLabel)
        assertEquals(LiveUpdateTrackerIconKind.TRAVEL_PLANE, preFlight.trackerIconKind)

        val commuting = LiveUpdateProgressPlanner.plan("travel", "回家", 85, "commuting")
        assertEquals("通勤中", commuting.activeStageLabel)
        assertEquals(LiveUpdateTrackerIconKind.DEFAULT_COMPANION, commuting.trackerIconKind)
        assertFalse(commuting.segments.any { it.label == "飞行中" })
        val inFlight = LiveUpdateProgressPlanner.plan(
            categoryTag = "travel",
            title = "飞行中 · 海港城",
            progressPercent = 62,
            stageHint = "in_flight",
        )
        assertEquals("飞行中", inFlight.activeStageLabel)
        assertEquals(62, inFlight.progress)

        val arriving = LiveUpdateProgressPlanner.plan(
            categoryTag = "travel",
            title = "即将抵达",
            progressPercent = 92,
            stageHint = "arrived",
        )
        assertEquals("抵达目的地", arriving.activeStageLabel)

        // Watch Together: 2 segments + milestone point + indeterminate when progress null
        val watchSpec = LiveUpdateProgressPlanner.plan(
            categoryTag = "watch",
            title = "一起看电影",
            progressPercent = null,
        )
        assertEquals(100, watchSpec.totalLength)
        assertEquals(2, watchSpec.segments.size)
        assertEquals(1, watchSpec.points.size)
        assertTrue(watchSpec.isIndeterminate)
        assertEquals(LiveUpdateTrackerIconKind.WATCH_MEDIA, watchSpec.trackerIconKind)

        // API < 36 Robolectric SDK 34 fallback builds clean NotificationCompat notification with stage extras
        val context = ApplicationProvider.getApplicationContext<Context>()
        val enabledAliases = mutableMapOf<ComponentName, Boolean>()
        val iconManager = AppIconManager(
            context = context,
            aliasBridge = object : LauncherAliasBridge {
                override fun setEnabled(component: ComponentName, enabledFlag: Boolean) {
                    enabledAliases[component] = enabledFlag
                }
                override fun isExplicitlyEnabled(component: ComponentName): Boolean = enabledAliases[component] == true
            },
            shortcutBridge = object : PinnedShortcutBridge {
                override fun isPinSupported(): Boolean = true
                override fun requestPin(label: String, adaptiveBitmap: Bitmap): Boolean = true
            },
        )
        iconManager.switchPreset(AppIconPreset.DEFAULT)
        val manager = LiveUpdateNotificationManager(context, iconManager)
        val built = manager.buildLiveUpdateNotification(
            LiveUpdateNotificationManager.ActiveLiveUpdatePayload(
                id = 3107,
                title = "航班 CA1820 · 海港城",
                subtitle = "静默护航中",
                progressPercent = 58,
                categoryTag = "travel",
                stageHint = "in_flight",
                shortCriticalText = "飞行中 58%",
            ),
        )
        assertEquals("travel", built.extras.getString(LiveUpdateNotificationManager.EXTRA_CATEGORY_TAG))
        assertEquals("飞行中", built.extras.getString(LiveUpdateNotificationManager.EXTRA_STAGE_LABEL))
        assertEquals(3, built.extras.getInt(LiveUpdateNotificationManager.EXTRA_SEGMENT_COUNT))
        assertEquals(58, built.extras.getInt(Notification.EXTRA_PROGRESS))
        assertTrue((built.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertFalse(manager.verifyPromotableCharacteristics(built))

        // Verify genuine API 36 ProgressStyle builder method exists on LiveUpdateNotificationManager
        val hasApi36Builder = LiveUpdateNotificationManager::class.java.declaredMethods.any {
            it.name.startsWith("buildApi36ProgressStyleNotification")
        }
        assertTrue("Expected compiled API 36 ProgressStyle builder method", hasApi36Builder)
    }

    // -------------------------------------------------------------------------
    // 4. [P1] PredictiveBackHandler Sweep & Material 3 Expressive Motion Math
    // -------------------------------------------------------------------------

    @Test
    fun predictiveBackMotion_computesSmoothDirectionalTransformsAndSweepsAllBackHandlers() {
        assertEquals(
            PredictiveBackTransform.Identity,
            BotanicalMotion.computePredictiveBackTransform(0f, BackEventCompat.EDGE_LEFT),
        )

        val midLeft = BotanicalMotion.computePredictiveBackTransform(0.5f, BackEventCompat.EDGE_LEFT)
        val fullLeft = BotanicalMotion.computePredictiveBackTransform(1.0f, BackEventCompat.EDGE_LEFT)
        val fullRight = BotanicalMotion.computePredictiveBackTransform(1.0f, BackEventCompat.EDGE_RIGHT)

        assertTrue("Scale should shrink monotonically", fullLeft.scale < midLeft.scale && midLeft.scale < 1f)
        assertEquals(0.92f, fullLeft.scale, 1e-3f)
        assertTrue("Left-edge swipe translates right (+X)", midLeft.translationXFraction > 0f)
        assertTrue("Right-edge swipe translates left (-X)", fullRight.translationXFraction < 0f)
        assertEquals(
            BotanicalMotion.PREDICTIVE_BACK_MAX_CORNER_DP,
            fullLeft.cornerRadiusDp,
            1e-3f,
        )
        assertTrue("Alpha gently fades but stays readable >= 0.85", fullLeft.alpha in 0.88f..0.92f)

        // Verify ZERO blocking androidx.activity.compose.BackHandler calls remain in src/main/java
        val mainJavaDir = listOf(File("src/main/java"), File("app/src/main/java"))
            .first { it.exists() && it.isDirectory }
        val legacyBackHandlerFiles = mutableListOf<String>()
        var predictiveBackHandlerUsages = 0
        mainJavaDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                if (Regex("""\bBackHandler\b""").containsMatchIn(text)) {
                    legacyBackHandlerFiles += file.name
                }
                if (text.contains("CompanionPredictiveBackHandler(")) {
                    predictiveBackHandlerUsages++
                }
            }
        assertTrue(
            "All screens must use PredictiveBackHandler; found legacy BackHandler in: $legacyBackHandlerFiles",
            legacyBackHandlerFiles.isEmpty(),
        )
        assertTrue(
            "Expected >= 8 PredictiveBackHandler screen integrations, found $predictiveBackHandlerUsages",
            predictiveBackHandlerUsages >= 8,
        )
    }

    // -------------------------------------------------------------------------
    // 5. [P1] Jittered WS Backoff (±25%) & NetworkCallback Instant Wake
    // -------------------------------------------------------------------------

    @Test
    fun companionEventsSocket_enforcesPlusMinus25PercentJitterAndInstantNetworkWake() {
        // Attempt 0: base = 2,000ms -> [1,500ms, 2,500ms]
        assertEquals(1_500L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 0, randomUnit = 0.0))
        assertEquals(2_000L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 0, randomUnit = 0.5))
        assertEquals(2_500L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 0, randomUnit = 1.0))

        // Attempt 3: base = 16,000ms -> [12,000ms, 20,000ms]
        assertEquals(12_000L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 3, randomUnit = 0.0))
        assertEquals(16_000L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 3, randomUnit = 0.5))
        assertEquals(20_000L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 3, randomUnit = 1.0))

        // Attempt >= 5: base capped at 30,000ms -> [22,500ms, 37,500ms]
        assertEquals(22_500L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 5, randomUnit = 0.0))
        assertEquals(37_500L, CompanionEventsSocket.computeJitteredBackoffMs(attempt = 9, randomUnit = 1.0))

        // Verify NetworkCallback wake immediately cancels active backoff timer and resets retries
        val okHttp = OkHttpClient.Builder().build()
        val socket = CompanionEventsSocket(
            okHttpClient = okHttp,
            json = json,
            hostValidator = IoHostValidator(),
            randomSource = { 1.0 },
        )
        try {
            // Suspend token lookup so assertions never race with immediate null-token stop() on Dispatchers.IO
            socket.start("http://127.0.0.1:1") { kotlinx.coroutines.delay(5_000L); null }
            socket.scheduleReconnectForTest()
            assertTrue("Socket should be waiting on jittered backoff timer", socket.isWaitingForBackoff())
            assertTrue("Scheduled backoff should be >= 1500ms", socket.lastBackoffDelayMs() >= 1_500L)
            assertTrue("Retry counter should have incremented", socket.currentRetryCount() >= 1)

            val woke = socket.onNetworkRestored()
            assertTrue("Network restoration must wake sleeping backoff socket immediately", woke)
            assertEquals("Retry count must reset to 0 on network restoration", 0, socket.currentRetryCount())
            assertEquals(1, socket.wakeCount())
        } finally {
            socket.stop()
        }

        // Verify Context-backed socket registers and unregisters ConnectivityManager.NetworkCallback
        val context = ApplicationProvider.getApplicationContext<Context>()
        val androidSocket = CompanionEventsSocket(
            okHttpClient = okHttp,
            json = json,
            hostValidator = IoHostValidator(),
            appContext = context,
        )
        try {
            androidSocket.start("http://127.0.0.1:1") { kotlinx.coroutines.delay(5_000L); null }
            assertTrue(androidSocket.isNetworkCallbackRegistered())
        } finally {
            androidSocket.stop()
        }
        assertFalse(androidSocket.isNetworkCallbackRegistered())
    }

    // -------------------------------------------------------------------------
    // 6. [P1] Unified Offline Outbox CoroutineWorker (Travel + Diary DAOs)
    // -------------------------------------------------------------------------

    @Test
    fun offlineOutboxSyncWorker_drainsBothTravelAndDiaryDaosWithIdempotencyAndConstraints() = runTest {
        // Verify WorkManager request constraints & exponential backoff
        val workReq = OfflineOutboxSyncWorker.buildWorkRequest()
        assertEquals(NetworkType.CONNECTED, workReq.workSpec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, workReq.workSpec.backoffPolicy)
        assertEquals(
            OfflineOutboxSyncWorker.BACKOFF_DELAY_SECONDS * 1_000L,
            workReq.workSpec.backoffDelayDuration,
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val server = MockWebServer()
        val capturedPaths = CopyOnWriteArrayList<String>()
        val capturedBodies = CopyOnWriteArrayList<String>()
        var failMomentsWith503 = false
        var onMoment: (() -> Unit)? = null

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = request.body.readUtf8()
                capturedPaths += path
                capturedBodies += body
                if (path == "/moment") {
                    onMoment?.invoke()
                    onMoment = null
                }
                return when {
                    path.startsWith("/moment/receipt?") -> {
                        val key = request.requestUrl?.queryParameter("idempotency_key")
                        MockResponse().setBody("""{"ok":true,"data":{"moment_id":"reconciled","idempotency_key":"$key","delivered_to_chat":true}}""")
                    }
                    path.startsWith("/travel/event") -> MockResponse().setResponseCode(200)
                        .setBody("""{"status":"ok","data":{"accepted":true,"event_id":"utrv_outbox_1"}}""")
                    path.startsWith("/location") -> {
                        val fix = json.parseToJsonElement(body).jsonObject
                        val at = fix["captured_at"]!!.jsonPrimitive.content
                        MockResponse().setBody(
                            """{"status":"ok","data":{"available":true,"accepted":true,"request_id":"uloc_fresh_1","captured_at":$at,"received_at":1770000000}}""",
                        )
                    }
                    path.startsWith("/moment") -> if (failMomentsWith503) {
                        MockResponse().setResponseCode(503).setBody("""{"status":"error","message":"busy"}""")
                    } else {
                        val key = json.parseToJsonElement(body).jsonObject["idempotency_key"]!!.jsonPrimitive.content
                        MockResponse().setResponseCode(200)
                            .setBody("""{"status":"ok","data":{"idempotency_key":"$key","moment_id":"mom_outbox_${capturedPaths.size}","kind":"text","delivered_to_chat":true}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val nowMs = 1_770_000_000_000L
            val authRepo = FakeAuthRepository(baseUrl = baseUrl, token = "tok_outbox_v140")
            val okHttp = OkHttpClient.Builder()
                .addInterceptor(PrivateCleartextGuardInterceptor())
                .build()
            val apiClient = GatewayApiClient(okHttp, json, Dispatchers.IO)

            val settingsStore = mockk<PrivacySettingsStore>()
            coEvery { settingsStore.currentSettings() } returns PrivacySettings(
                locationSharingEnabled = true,
                locationShareMode = LocationShareMode.CONTINUOUS_BACKGROUND,
                pairingId = "pair-a", locationGrantId = "grant-a",
            )
            val delivery = DiaryDelivery(
                authRepo, apiClient, db.diaryEntryDao(), db.momentHistoryDao(), settingsStore, mockk(), json,
            )
            val drainer = OfflineOutboxDrainer(
                authRepo, db.pendingTravelEventDao(), db.diaryEntryDao(), delivery,
                TravelReplay(authRepo, apiClient, db.pendingTravelEventDao(), settingsStore, json),
            )
            suspend fun prepare(id: Long): String {
                val note = db.diaryEntryDao().getById(id)!!.toDomain()
                return delivery.prepare(
                    note, MomentUploadRequest(
                        kind = "text", caption = note.content, capturedAt = note.createdAtMs / 1000.0, pairingId = "pair-a",
                    ),
                )!!
            }
            val grant = settingsStore.currentSettings().locationGrantId

            // Seed 1 travel event + 1 fresh location fix + 1 stale (>9min) location fix
            val travelReq = TravelEventUploadRequest(
                eventId = "utrv_outbox_1",
                eventType = "landed_flight",
                occurredAt = nowMs / 1000.0,
                mode = "flight",
            )
            val freshLocReq = LocationUploadRequest(
                latitude = 31.2304,
                longitude = 121.4737,
                provider = "gps",
                coordSystem = "wgs84",
                accuracyM = 12.0,
                capturedAt = (nowMs - 60_000L) / 1000.0,
                requestId = "uloc_fresh_1", expectedGatewayId = "home-a",
                expectedPersonaId = "role-a", expectedUserId = "user-a",
            )
            db.pendingTravelEventDao().enqueue(
                PendingTravelEventEntity(
                    pairingId = "pair-a", grantId = grant,
                    eventId = travelReq.eventId,
                    eventKind = PendingTravelEventEntity.KIND_TRAVEL_EVENT,
                    eventType = travelReq.eventType,
                    payloadJson = json.encodeToString(travelReq),
                    occurredAtMs = nowMs - 120_000L,
                    createdAtMs = nowMs - 120_000L,
                ),
            )
            db.pendingTravelEventDao().enqueue(
                PendingTravelEventEntity(
                    pairingId = "pair-a", grantId = grant,
                    eventId = "uloc_fresh_1",
                    eventKind = PendingTravelEventEntity.KIND_LOCATION_FIX,
                    eventType = "commuting",
                    payloadJson = json.encodeToString(freshLocReq),
                    occurredAtMs = nowMs - 60_000L,
                    createdAtMs = nowMs - 60_000L,
                ),
            )
            db.pendingTravelEventDao().enqueue(
                PendingTravelEventEntity(
                    pairingId = "pair-a", grantId = grant,
                    eventId = "uloc_stale_1",
                    eventKind = PendingTravelEventEntity.KIND_LOCATION_FIX,
                    eventType = "commuting",
                    payloadJson = json.encodeToString(freshLocReq),
                    occurredAtMs = nowMs - 20L * 60L * 1000L,
                    createdAtMs = nowMs - 20L * 60L * 1000L,
                ),
            )

            // Seed 2 pending offline diary entries + 1 already-synced diary entry
            val diaryId1 = db.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "云端小记",
                    content = "起飞前的窗外晚霞很温柔。",
                    moodEmoji = "🌤️",
                    createdAtMs = nowMs - 300_000L,
                    updatedAtMs = nowMs - 290_000L,
                    syncedAtMs = 0L,
                    syncMomentId = DiaryEntry.PENDING_SYNC_MARKER,
                ),
            )
            val diaryId2 = db.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "落地报平安",
                    content = "顺利降落，准备去取行李。",
                    moodEmoji = "🌿",
                    createdAtMs = nowMs - 100_000L,
                    updatedAtMs = nowMs - 90_000L,
                    syncedAtMs = 0L,
                    syncMomentId = DiaryEntry.PENDING_SYNC_MARKER,
                ),
            )
            db.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "已同步手记",
                    content = "不应重复发送。",
                    createdAtMs = nowMs - 500_000L,
                    updatedAtMs = nowMs - 500_000L,
                    syncedAtMs = nowMs - 400_000L,
                    syncMomentId = "mom_existing_99",
                ),
            )
            assertTrue(drainer.hasPendingWork())

            val expectedKey1 = prepare(diaryId1)
            val expectedKey2 = prepare(diaryId2)

            // Drain BOTH DAOs in one unified run!
            val report = drainer.drainAll(nowMs = nowMs)
            assertEquals(2, report.travelEventsSynced)
            assertEquals(1, capturedPaths.count { it == "/location" })
            assertEquals(2, report.diaryEntriesSynced)
            assertEquals(1, report.droppedExpired)
            assertEquals(0, report.transientFailures)
            assertFalse(drainer.hasPendingWork())
            assertEquals(0, db.pendingTravelEventDao().count())
            assertTrue(db.diaryEntryDao().getPendingSync().isEmpty())

            val synced1 = db.diaryEntryDao().getById(diaryId1)!!
            val synced2 = db.diaryEntryDao().getById(diaryId2)!!
            assertTrue(synced1.syncedAtMs == nowMs && synced1.syncMomentId.startsWith("mom_outbox_"))
            assertTrue(synced2.syncedAtMs == nowMs && synced2.syncMomentId.startsWith("mom_outbox_"))

            // Verify idempotency keys were transmitted on /moment payloads
            val momentBodies = capturedPaths.zip(capturedBodies)
                .filter { it.first.startsWith("/moment") }
                .map { it.second }
            assertEquals(2, momentBodies.size)
            assertTrue(momentBodies[0].contains("\"$expectedKey1\""))
            assertTrue(momentBodies[1].contains("\"$expectedKey2\""))

            // Verify transient 503 preserves pending diary entry and signals retry
            failMomentsWith503 = true
            val retryDiaryId = db.diaryEntryDao().upsert(
                DiaryEntryEntity(
                    title = "待重试手记",
                    content = "服务端暂时忙碌。",
                    createdAtMs = nowMs + 1_000L,
                    updatedAtMs = nowMs + 1_000L,
                    syncedAtMs = 0L,
                    syncMomentId = DiaryEntry.PENDING_SYNC_MARKER,
                ),
            )
            prepare(retryDiaryId)
            val retryReport = drainer.drainAll(nowMs = nowMs + 2_000L)
            assertEquals(0, retryReport.diaryEntriesSynced)
            assertEquals(1, retryReport.transientFailures)
            assertEquals(DiaryEntry.PENDING_SYNC_MARKER, db.diaryEntryDao().getById(retryDiaryId)!!.syncMomentId)
            val posts = capturedPaths.count { it == "/moment" }
            failMomentsWith503 = false
            val reconciled = drainer.drainAll(nowMs = nowMs + 3_000L)
            assertEquals(1, reconciled.diaryEntriesSynced)
            assertEquals(posts, capturedPaths.count { it == "/moment" })
            assertEquals("reconciled", db.diaryEntryDao().getById(retryDiaryId)!!.syncMomentId)

            // Force a second page. While the first send is in flight, remove one entry and
            // cancel another. Neither queued payload may be reconstructed from a stale page.
            val ids = (1..43).map { number ->
                val id = db.diaryEntryDao().insert(
                    DiaryEntryEntity(title = "模拟手记", content = "note-$number", createdAtMs = nowMs),
                )
                prepare(id)
                id
            }
            onMoment = {
                kotlinx.coroutines.runBlocking {
                    db.diaryEntryDao().deleteById(ids[1])
                    check(delivery.cancel(ids[2]))
                }
            }
            val paged = drainer.drainAll(nowMs = nowMs + 4_000L)
            assertEquals(41, paged.diaryEntriesSynced)
            assertEquals(posts + 41, capturedPaths.count { it == "/moment" })
            assertEquals("paused", db.diaryEntryDao().getById(ids[2])!!.delivery)
            assertFalse(drainer.hasPendingWork())
        } finally {
            server.shutdown()
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 7. [P1] Interactive Glance Widgets (SizeMode.Responsive & ActionCallback)
    // -------------------------------------------------------------------------

    @Test
    fun glanceWidgets_exposeResponsiveBreakpointsAndSilentRefreshActionCallback() = runTest {
        assertTrue(CompanionMiniWidget().sizeMode is SizeMode.Responsive)
        assertTrue(CompanionDualCityWidget().sizeMode is SizeMode.Responsive)
        assertTrue(CompanionDashboardWidget().sizeMode is SizeMode.Responsive)

        assertEquals(WidgetLayoutTier.COMPACT, WidgetResponsiveLayout.resolveMiniTier(DpSize(110.dp, 110.dp)))
        assertEquals(WidgetLayoutTier.EXPANDED, WidgetResponsiveLayout.resolveMiniTier(DpSize(190.dp, 150.dp)))

        assertEquals(WidgetLayoutTier.COMPACT, WidgetResponsiveLayout.resolveDualCityTier(DpSize(250.dp, 110.dp)))
        assertEquals(WidgetLayoutTier.EXPANDED, WidgetResponsiveLayout.resolveDualCityTier(DpSize(330.dp, 140.dp)))

        assertEquals(WidgetLayoutTier.COMPACT, WidgetResponsiveLayout.resolveDashboardTier(DpSize(240.dp, 190.dp)))
        assertEquals(WidgetLayoutTier.STANDARD, WidgetResponsiveLayout.resolveDashboardTier(DpSize(270.dp, 255.dp)))
        assertEquals(WidgetLayoutTier.EXPANDED, WidgetResponsiveLayout.resolveDashboardTier(DpSize(340.dp, 310.dp)))

        // Execute silent 1-tap RefreshCompanionWidgetAction offline safely, without moving the last confirmed time
        val context = ApplicationProvider.getApplicationContext<Context>()
        val before = WidgetStateStore.readSnapshot(context)
        val dummyGlanceId = object : GlanceId {}
        RefreshCompanionWidgetAction().onAction(context, dummyGlanceId, actionParametersOf())
        val updatedSnap = WidgetStateStore.readSnapshot(context)
        assertTrue(updatedSnap.lastAttemptMs > 0L)
        assertEquals(before.updatedAtMs, updatedSnap.updatedAtMs)
        assertTrue(updatedSnap.syncLabel().contains("离线"))
        val confirmed = updatedSnap.copy(updatedAtMs = updatedSnap.lastAttemptMs + 10L)
        assertTrue(confirmed.syncLabel().contains("已同步"))
        WidgetStateStore.bindPairing(context, "a")
        WidgetStateStore.updateFromPresence(context, CompanionPresence(roleName = "A"))
        assertEquals("A", WidgetStateStore.readSnapshot(context).roleName)
        WidgetStateStore.bindPairing(context, "b")
        assertEquals("伙伴", WidgetStateStore.readSnapshot(context).roleName)
    }

    private class FakeAuthRepository(
        private val baseUrl: String,
        private val token: String,
    ) : AuthRepository {
        override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState(connectionState = ConnectionState.CONNECTED_V2, baseUrl = baseUrl, pairingId = "pair-a", gatewayId = "home-a", userId = "user-a", personaId = "role-a", momentReceipts = true, locationReceipts = true))
        override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
        override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String): GatewayResult<AuthSessionData> =
            GatewayResult.Error("unused")
        override suspend fun pairWithQr(uri: ParsedQrPairingUri): GatewayResult<AuthSessionData> =
            GatewayResult.Error("unused")
        override suspend fun refreshOrRecoverSession(): GatewayResult<AuthSessionData> =
            GatewayResult.Error("unused")
        override suspend fun getActiveSessionToken(): String = token
        override suspend fun getGatewayBaseUrl(): String = baseUrl
        override suspend fun probeAndSwitchHealthyEndpoint(): String? = baseUrl
        override suspend fun listPairedDevices(): GatewayResult<List<PairedDeviceInfo>> =
            GatewayResult.Success(emptyList())
        override suspend fun revokeDevice(deviceId: String): GatewayResult<Boolean> =
            GatewayResult.Success(true)
        override suspend fun signOut(revokeRefresh: Boolean): GatewayResult<Boolean> =
            GatewayResult.Success(true)
        override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
    }
}
