package com.companion.space.core

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.companion.space.core.audio.AndroidTogetherMediaServiceController
import com.companion.space.core.audio.AudioDuckingController
import com.companion.space.core.audio.FullDuplexAudioEngine
import com.companion.space.core.audio.LocalTtsFallbackPlayer
import com.companion.space.core.audio.TogetherMediaForegroundService
import com.companion.space.core.audio.TogetherMediaServicePolicy
import com.companion.space.core.audio.TogetherMediaSessionBridge
import com.companion.space.core.network.TogetherHandshakeHttpException
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.CallAudioState
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.RoomCreateResult
import com.companion.space.core.model.TogetherMediaServiceController
import com.companion.space.core.model.TogetherMediaSessionKind
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.model.WatchSyncEvent
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.feature.together.CallViewModel
import com.companion.space.feature.together.WatchTogetherViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TogetherMediaForegroundServiceRobolectricTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var app: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        TogetherMediaSessionBridge.resetForTest()
        TogetherMediaForegroundService.resetSessionStateForTest()
    }

    @After
    fun tearDown() {
        TogetherMediaSessionBridge.resetForTest()
        TogetherMediaForegroundService.resetSessionStateForTest()
        Dispatchers.resetMain()
    }

    @Test
    fun policy_enforcesAndroid14To16ForegroundAndPermissionRedLines() {
        // 1. Feature disabled -> blocked
        val disabled = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.VOICE_CALL,
            featureEnabled = false,
            isAppInForeground = true,
            hasRecordAudioPermission = true,
            sdkInt = 36,
        )
        assertFalse(disabled.allowed)
        assertEquals(TogetherMediaServicePolicy.StartBlockReason.FEATURE_DISABLED, disabled.blockReason)

        // 2. Cold background / BOOT_COMPLETED -> strictly blocked!
        val backgroundBlocked = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.VOICE_CALL,
            featureEnabled = true,
            isAppInForeground = false,
            hasRecordAudioPermission = true,
            sdkInt = 36,
        )
        assertFalse(backgroundBlocked.allowed)
        assertEquals(TogetherMediaServicePolicy.StartBlockReason.NOT_IN_FOREGROUND, backgroundBlocked.blockReason)

        val watchBgBlocked = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.WATCH_AUDIO,
            featureEnabled = true,
            isAppInForeground = false,
            hasRecordAudioPermission = false,
            sdkInt = 36,
        )
        assertFalse(watchBgBlocked.allowed)
        assertEquals(TogetherMediaServicePolicy.StartBlockReason.NOT_IN_FOREGROUND, watchBgBlocked.blockReason)

        // 3. Voice call without RECORD_AUDIO -> strictly blocked!
        val noMic = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.VOICE_CALL,
            featureEnabled = true,
            isAppInForeground = true,
            hasRecordAudioPermission = false,
            listenOnlyCall = false,
            sdkInt = 36,
        )
        assertFalse(noMic.allowed)
        assertEquals(TogetherMediaServicePolicy.StartBlockReason.MISSING_RECORD_AUDIO_PERMISSION, noMic.blockReason)

        // 4. Voice call with RECORD_AUDIO -> microphone | mediaPlayback
        val voiceAllowed = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.VOICE_CALL,
            featureEnabled = true,
            isAppInForeground = true,
            hasRecordAudioPermission = true,
            listenOnlyCall = false,
            sdkInt = 36,
        )
        assertTrue(voiceAllowed.allowed)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            voiceAllowed.foregroundServiceTypes,
        )

        // 5. Listen-only call without RECORD_AUDIO -> mediaPlayback only
        val listenOnly = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.VOICE_CALL,
            featureEnabled = true,
            isAppInForeground = true,
            hasRecordAudioPermission = false,
            listenOnlyCall = true,
            sdkInt = 36,
        )
        assertTrue(listenOnly.allowed)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, listenOnly.foregroundServiceTypes)

        // 6. Watch audio without RECORD_AUDIO -> mediaPlayback only
        val watchAllowed = TogetherMediaServicePolicy.evaluateStartPolicy(
            kind = TogetherMediaSessionKind.WATCH_AUDIO,
            featureEnabled = true,
            isAppInForeground = true,
            hasRecordAudioPermission = false,
            sdkInt = 36,
        )
        assertTrue(watchAllowed.allowed)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, watchAllowed.foregroundServiceTypes)
    }

    @Test
    fun service_blocksVoiceStartWithoutMicPermissionOrForegroundFlag() {
        // Without RECORD_AUDIO -> refuses startForeground and calls stopSelf()
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val noMicController = Robolectric.buildService(TogetherMediaForegroundService::class.java).create()
        val noMicService = noMicController.get()
        val startNoMic = TogetherMediaForegroundService.buildStartCallIntent(
            context = app,
            roleName = "伙伴",
            isMuted = false,
            listenOnly = false,
            foregroundInitiated = true,
        )
        noMicService.onStartCommand(startNoMic, 0, 1)
        assertTrue("Service must stopSelf when RECORD_AUDIO is denied", shadowOf(noMicService).isStoppedBySelf)
        assertNull(noMicService.currentActiveKindForTest)
        assertFalse(noMicService.hasActiveAudioFocusForTest)
        assertFalse(TogetherMediaForegroundService.isRunningFor(TogetherMediaSessionKind.VOICE_CALL))

        // With RECORD_AUDIO granted, but NOT foreground-initiated -> refuses start and calls stopSelf()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val coldBgController = Robolectric.buildService(TogetherMediaForegroundService::class.java).create()
        val coldBgService = coldBgController.get()
        val coldBgIntent = TogetherMediaForegroundService.buildStartCallIntent(
            context = app,
            roleName = "伙伴",
            isMuted = false,
            listenOnly = false,
            foregroundInitiated = false,
        )
        coldBgService.onStartCommand(coldBgIntent, 0, 2)
        assertTrue("Service must refuse cold background start", shadowOf(coldBgService).isStoppedBySelf)
        assertNull(coldBgService.currentActiveKindForTest)
        assertFalse(coldBgService.hasActiveAudioFocusForTest)
    }

    @Test
    fun service_voiceCallLifecycle_startsForeground_togglesMute_andCleansUpOnHangup() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val shadowAudio = shadowOf(app.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        shadowAudio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        val muteToggleCount = AtomicInteger(0)
        val hangUpCount = AtomicInteger(0)
        TogetherMediaSessionBridge.registerVoiceCall(
            TogetherMediaSessionBridge.VoiceCallCallbacks(
                onToggleMute = { muteToggleCount.incrementAndGet() },
                onHangUp = { hangUpCount.incrementAndGet() },
                onAudioFocusChanged = {},
            ),
        )

        val controller = Robolectric.buildService(TogetherMediaForegroundService::class.java).create()
        val service = controller.get()
        val startIntent = TogetherMediaForegroundService.buildStartCallIntent(
            context = app,
            roleName = "星光",
            isMuted = false,
            listenOnly = false,
            foregroundInitiated = true,
        )
        val stickyMode = service.onStartCommand(startIntent, 0, 1)
        assertEquals(android.app.Service.START_NOT_STICKY, stickyMode)
        assertEquals(TogetherMediaSessionKind.VOICE_CALL, service.currentActiveKindForTest)
        assertTrue(TogetherMediaForegroundService.isRunningFor(TogetherMediaSessionKind.VOICE_CALL))
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            service.currentActiveTypesForTest,
        )
        assertTrue("AudioFocusRequest should be acquired during active call", service.hasActiveAudioFocusForTest)

        val shadowService = shadowOf(service)
        assertFalse(shadowService.isStoppedBySelf)
        val fgNotif = shadowService.lastForegroundNotification
        assertNotNull("Foreground notification must be posted", fgNotif)
        assertEquals(NotificationCompat.CATEGORY_CALL, fgNotif.category)
        val actionTitles = fgNotif.actions.map { it.title.toString() }
        assertTrue("Notification should show Mute action: $actionTitles", "静音" in actionTitles)
        assertTrue("Notification should show Hangup action: $actionTitles", "挂断" in actionTitles)

        // Toggle mute from notification bar
        service.onStartCommand(
            Intent(app, TogetherMediaForegroundService::class.java).apply {
                action = TogetherMediaForegroundService.ACTION_TOGGLE_MUTE
            },
            0,
            2,
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, muteToggleCount.get())
        val updatedNotif = service.buildCallNotification()
        assertTrue(updatedNotif.actions.any { it.title.toString() == "取消静音" })

        // Hang up from notification bar -> removes foreground notification, releases AudioFocus, stops service!
        service.onStartCommand(
            Intent(app, TogetherMediaForegroundService::class.java).apply {
                action = TogetherMediaForegroundService.ACTION_HANG_UP
            },
            0,
            3,
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, hangUpCount.get())
        assertTrue("Service must stopSelf immediately on hangup", shadowService.isStoppedBySelf)
        assertTrue("Foreground notification must be removed on hangup", shadowService.isForegroundStopped)
        assertFalse("AudioFocus must be released on hangup", service.hasActiveAudioFocusForTest)
        assertNull(service.currentActiveKindForTest)
        assertFalse(TogetherMediaForegroundService.isRunningFor(TogetherMediaSessionKind.VOICE_CALL))
    }

    @Test
    fun service_watchAudioLifecycle_startsMediaPlaybackWithoutMic_andHandlesPauseAndStop() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val shadowAudio = shadowOf(app.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        shadowAudio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        val pauseCount = AtomicInteger(0)
        val stopCount = AtomicInteger(0)
        TogetherMediaSessionBridge.registerWatchAudio(
            TogetherMediaSessionBridge.WatchAudioCallbacks(
                onTogglePause = { pauseCount.incrementAndGet() },
                onStopListening = { stopCount.incrementAndGet() },
                onAudioFocusChanged = {},
            ),
        )

        val controller = Robolectric.buildService(TogetherMediaForegroundService::class.java).create()
        val service = controller.get()
        service.onStartCommand(
            TogetherMediaForegroundService.buildStartWatchIntent(
                context = app,
                roleName = "星光",
                mediaTitle = "雨夜音乐会",
                isPlaying = true,
                foregroundInitiated = true,
            ),
            0,
            1,
        )
        assertEquals(TogetherMediaSessionKind.WATCH_AUDIO, service.currentActiveKindForTest)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.currentActiveTypesForTest)
        assertTrue(service.hasActiveAudioFocusForTest)

        val notif = service.buildWatchNotification()
        assertTrue(notif.actions.any { it.title.toString() == "暂停" })
        assertTrue(notif.actions.any { it.title.toString() == "结束伴听" })

        service.onStartCommand(
            Intent(app, TogetherMediaForegroundService::class.java).apply {
                action = TogetherMediaForegroundService.ACTION_TOGGLE_PAUSE
            },
            0,
            2,
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, pauseCount.get())
        assertTrue(service.buildWatchNotification().actions.any { it.title.toString() == "继续播放" })

        service.onStartCommand(
            Intent(app, TogetherMediaForegroundService::class.java).apply {
                action = TogetherMediaForegroundService.ACTION_STOP
                putExtra(TogetherMediaForegroundService.EXTRA_TARGET_KIND, TogetherMediaSessionKind.WATCH_AUDIO.wireValue)
                putExtra(TogetherMediaForegroundService.EXTRA_FROM_NOTIFICATION, true)
            },
            0,
            3,
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, stopCount.get())
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertFalse(service.hasActiveAudioFocusForTest)
        assertFalse(TogetherMediaForegroundService.isRunningFor(TogetherMediaSessionKind.WATCH_AUDIO))
    }

    @Test
    fun fullDuplexAudioEngine_andAudioDuckingController_keepAudioAliveWhenScreenOffWithBackgroundKeepAlive() = runBlocking {
        val server = MockWebServer()
        server.start()
        val sockets = CopyOnWriteArrayList<WebSocket>()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(PrivateCleartextGuardInterceptor())
            .build()
        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            encodeDefaults = true
            coerceInputValues = true
        }
        val socketClient = TogetherSocketClient(okHttp, json, IoHostValidator())
        try {
            val mockContext = mockk<Context>(relaxed = true)
            every { mockContext.getSystemService(Context.AUDIO_SERVICE) } returns null
            val mockStore = mockk<PrivacySettingsStore>(relaxed = true)
            coEvery { mockStore.currentSettings() } returns PrivacySettings(
                callTalkMode = CallTalkMode.PUSH_TO_TALK,
                backgroundVoiceFgsEnabled = true,
            )
            every { mockStore.settings } returns MutableStateFlow(PrivacySettings(watchTogetherAutoDuckAudio = true))
            val localTts = mockk<LocalTtsFallbackPlayer>(relaxed = true)

            // 1. Voice Call: screen off with backgroundKeepAlive=true keeps speech playback active!
            val engine = FullDuplexAudioEngine(mockContext, socketClient, mockStore, localTts)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            sockets += webSocket
                            webSocket.send(
                                """{"type":"ready","room":{"id":"room_bg_1","mode":"call","call":{"tts_enabled":true}},
                                    "resume_token":"res_bg_1","member_role":"owner","member_id":"local"}""",
                            )
                        }
                    },
                ),
            )
            engine.connect(server.url("/join/bg1").toString(), "星光")
            withTimeout(3_000) { engine.state.first { it.isConnected } }

            engine.setBackgroundKeepAlive(enabled = true, externalFocusManaged = true)
            // Simulate screen lock / switching to WeChat
            engine.setCallVisible(false)

            val startedSlot = slot<() -> Unit>()
            engine.handleIncomingFrameOnIo(
                TogetherSocketFrame.TtsFallback(
                    text = "锁屏时也能听见我的声音",
                    displayText = "锁屏时也能听见我的声音",
                    language = "zh-CN",
                ),
            )
            verify(timeout = 2_000) {
                localTts.speak(any(), "锁屏时也能听见我的声音", "zh-CN", capture(startedSlot), any())
            }
            startedSlot.captured()
            assertTrue("Companion speech must stay active while locked with FGS keep-alive", engine.state.value.isCompanionSpeaking)

            // External phone call takes focus -> pauses cleanly; focus regain resumes
            engine.onExternalAudioFocusChanged(paused = true)
            withTimeout(2_000) { engine.state.first { !it.isCompanionSpeaking } }
            engine.onExternalAudioFocusChanged(paused = false)

            // Turning keep-alive OFF while locked stops playback immediately
            engine.setBackgroundKeepAlive(enabled = false, externalFocusManaged = false)
            engine.disconnect()

            // 2. Watch Together: screen off with backgroundKeepAlive=true keeps commentary active!
            val watchSocket = TogetherSocketClient(okHttp, json, IoHostValidator())
            val watchTts = mockk<LocalTtsFallbackPlayer>(relaxed = true)
            val ducking = AudioDuckingController(app, watchSocket, mockStore, watchTts)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            sockets += webSocket
                            webSocket.send("""{"type":"ready","room":{"id":"watch_bg_1","mode":"watch"},"resume_token":"res_w1"}""")
                        }
                    },
                ),
            )
            ducking.connect(server.url("/join/wbg1").toString())
            ducking.setBackgroundKeepAlive(true)
            ducking.setWatchVisible(false)
            val watchStart = slot<() -> Unit>()
            sockets.last().send("""{"type":"tts_fallback","text":"后台伴听点评","language":"zh-CN"}""")
            verify(timeout = 3_000) { watchTts.speak(any(), "后台伴听点评", "zh-CN", capture(watchStart), any()) }
            watchStart.captured()
            assertTrue("Watch commentary must stay active in background listening mode", ducking.isCompanionSpeaking.value)

            // P1-2 regression: Encoded AudioChunk commentary MUST succeed when visible=false && backgroundKeepAlive=true!
            org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider {
                org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(1_000, 0)
            }
            ducking.applyDucking(false)
            val fakeMp3B64 = java.util.Base64.getEncoder().encodeToString(byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00))
            sockets.last().send("""{"type":"audio","mime":"audio/mpeg","data":"$fakeMp3B64"}""")
            withTimeout(3_000) {
                ducking.isCompanionSpeaking.first { it }
            }
            assertTrue(
                "Encoded AudioChunk must play & duck when screen is locked with backgroundKeepAlive=true",
                ducking.isCompanionSpeaking.value,
            )
            ducking.disconnect()
        } finally {
            socketClient.disconnect()
            sockets.forEach { runCatching { it.cancel() } }
            okHttp.dispatcher.cancelAll()
            okHttp.connectionPool.evictAll()
            okHttp.dispatcher.executorService.shutdownNow()
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun privacySettingsStore_persistsBackgroundVoiceFgsEnabledDefaultTrue() = runBlocking {
        val tmpDir = File(app.cacheDir, "fgs_pref_test_${System.nanoTime()}").apply { mkdirs() }
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(scope = storeScope) {
                File(tmpDir, "test_prefs.preferences_pb")
            }
            val store = PrivacySettingsStore(ds)
            assertTrue("together.background_voice_fgs_enabled must default to true", store.currentSettings().backgroundVoiceFgsEnabled)
            store.update { it.copy(backgroundVoiceFgsEnabled = false) }
            assertFalse(store.currentSettings().backgroundVoiceFgsEnabled)
            store.update { it.copy(backgroundVoiceFgsEnabled = true) }
            assertTrue(store.currentSettings().backgroundVoiceFgsEnabled)
        } finally {
            storeScope.cancel()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun callAndWatchViewModels_coordinateForegroundServiceAndTearDownCleanly() = runTest(testDispatcher) {

        // Spy controller for CallViewModel + WatchTogetherViewModel
        val startedKinds = mutableListOf<TogetherMediaSessionKind>()
        val stoppedKinds = mutableListOf<TogetherMediaSessionKind?>()
        val updatedMuteValues = mutableListOf<Boolean>()
        val spyMediaController = object : TogetherMediaServiceController {
            private var activeKind: TogetherMediaSessionKind? = null
            override fun startVoiceCall(roleName: String, isMuted: Boolean, listenOnly: Boolean, isAppInForeground: Boolean): Boolean {
                if (!isAppInForeground) return false
                activeKind = TogetherMediaSessionKind.VOICE_CALL
                startedKinds += TogetherMediaSessionKind.VOICE_CALL
                return true
            }

            override fun updateVoiceCall(roleName: String, isMuted: Boolean, statusSubtitle: String?) {
                updatedMuteValues += isMuted
            }

            override fun startWatchAudio(roleName: String, mediaTitle: String, isPlaying: Boolean, isAppInForeground: Boolean): Boolean {
                if (!isAppInForeground) return false
                activeKind = TogetherMediaSessionKind.WATCH_AUDIO
                startedKinds += TogetherMediaSessionKind.WATCH_AUDIO
                return true
            }

            override fun stopSession(kind: TogetherMediaSessionKind?) {
                stoppedKinds += kind
                if (kind == null || kind == activeKind) activeKind = null
            }

            override fun isActive(kind: TogetherMediaSessionKind): Boolean = activeKind == kind
        }

        val callStateFlow = MutableStateFlow(CallAudioState(isConnected = true))
        var callKeepAliveEnabled = false
        var callVisible = true
        val fakeCallController = object : CallSessionController {
            override val state: StateFlow<CallAudioState> = callStateFlow
            override suspend fun connect(roomUrl: String, roleName: String) {
                callStateFlow.value = callStateFlow.value.copy(isConnected = true)
            }
            override suspend fun disconnect() {
                callStateFlow.value = CallAudioState()
            }
            override fun setMuted(muted: Boolean) {
                callStateFlow.value = callStateFlow.value.copy(isMuted = muted)
            }
            override fun setSpeaker(enabled: Boolean) {
                callStateFlow.value = callStateFlow.value.copy(isSpeakerOn = enabled)
            }
            override fun setCallVisible(visible: Boolean) {
                callVisible = visible
            }
            override fun setBackgroundKeepAlive(enabled: Boolean, externalFocusManaged: Boolean) {
                callKeepAliveEnabled = enabled && externalFocusManaged
            }
            override suspend fun sendVideoFrame(jpegBytes: ByteArray) = Unit
            override suspend fun sendTextPrompt(text: String) = Unit
        }

        val settingsFlow = MutableStateFlow(PrivacySettings(backgroundVoiceFgsEnabled = true))
        val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
        every { privacyRepo.settings } returns settingsFlow
        coEvery { privacyRepo.currentSettings() } answers { settingsFlow.value }
        coEvery { privacyRepo.update(any()) } answers {
            val fn = firstArg<(PrivacySettings) -> PrivacySettings>()
            settingsFlow.value = fn(settingsFlow.value)
        }
        val companionRepo = mockk<CompanionRepository>(relaxed = true)
        every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "星光"))
        val togetherRepo = mockk<TogetherRepository>(relaxed = true)
        coEvery { togetherRepo.createTogetherRoom("call") } returns GatewayResult.Success(
            RoomCreateResult(url = "http://127.0.0.1/join/call1", mode = "call"),
        )
        val liveUpdates = mockk<LiveUpdatesController>(relaxed = true)
        val haptics = object : HapticFeedbackEngine {
            override fun perform(emotion: HapticEmotion) = Unit
        }

        val callVm = CallViewModel(
            callSessionController = fakeCallController,
            togetherRepository = togetherRepo,
            companionRepository = companionRepo,
            privacySettingsRepository = privacyRepo,
            hapticEngine = haptics,
            liveUpdatesController = liveUpdates,
            mediaServiceController = spyMediaController,
        )
        callVm.startCallIfNeeded("http://127.0.0.1/join/call1")
        runCurrent()

        assertTrue("CallViewModel must start VOICE_CALL FGS on connect", TogetherMediaSessionKind.VOICE_CALL in startedKinds)
        assertTrue("CallSessionController keep-alive must be enabled", callKeepAliveEnabled)

        // Screen lock keeps keep-alive enabled
        callVm.onVisibilityChanged(visible = false, micAllowed = true)
        runCurrent()
        assertFalse(callVisible)
        assertTrue(callKeepAliveEnabled)

        // Notification mute toggle updates both state and service notification
        callVm.toggleMute()
        runCurrent()
        assertTrue(callStateFlow.value.isMuted)
        assertEquals(listOf(true), updatedMuteValues)

        // Hangup immediately stops VOICE_CALL FGS and clears keep-alive
        var exited = false
        callVm.hangUp { exited = true }
        runCurrent()
        assertTrue(exited)
        assertFalse(callKeepAliveEnabled)
        assertTrue(TogetherMediaSessionKind.VOICE_CALL in stoppedKinds)

        // WatchTogetherViewModel syncs WATCH_AUDIO FGS and stops cleanly on leaveWatch()
        var watchKeepAlive = false
        val fakeWatchController = object : WatchDuckingSessionController {
            override val events: Flow<WatchSyncEvent> = MutableSharedFlow()
            override val isCompanionSpeaking: StateFlow<Boolean> = MutableStateFlow(false)
            override val currentDuckVolume: StateFlow<Float> = MutableStateFlow(1.0f)
            override suspend fun connect(roomUrl: String) = Unit
            override suspend fun disconnect() = Unit
            override fun setBackgroundKeepAlive(enabled: Boolean) {
                watchKeepAlive = enabled
            }
            override suspend fun sendPlaybackState(
                isPlaying: Boolean,
                positionMs: Long,
                title: String,
                durationMs: Long,
                source: String,
                playbackRate: Float,
                event: String?,
            ) = Unit
            override suspend fun sendComment(
                text: String,
                isPlaying: Boolean,
                positionMs: Long,
                durationMs: Long,
                title: String,
                source: String,
                playbackRate: Float,
            ) = Unit
            override fun applyDucking(speaking: Boolean) = Unit
        }
        val watchVm = WatchTogetherViewModel(
            duckingController = fakeWatchController,
            togetherRepository = togetherRepo,
            companionRepository = companionRepo,
            privacySettingsRepository = privacyRepo,
            hapticEngine = haptics,
            liveUpdatesController = liveUpdates,
            mediaServiceController = spyMediaController,
        )
        assertTrue(
            watchVm.syncBackgroundAudioService(
                isPlaying = true,
                mediaTitle = "测试剧集",
                hasMedia = true,
                isAppInForeground = true,
            ),
        )
        assertTrue(watchKeepAlive)
        assertTrue(TogetherMediaSessionKind.WATCH_AUDIO in startedKinds)

        watchVm.leaveWatch()
        runCurrent()
        assertFalse(watchKeepAlive)
        assertTrue(TogetherMediaSessionKind.WATCH_AUDIO in stoppedKinds)
    }

    @Test
    fun manifest_declaresVoiceAndMediaPlaybackFgs_andPreservesKazusaIconAlias() {
        val manifest = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.exists())
        val xml = manifest.readText()
        assertTrue(xml.contains("android.permission.FOREGROUND_SERVICE_MICROPHONE"))
        assertTrue(xml.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"))
        assertTrue(xml.contains(".core.audio.TogetherMediaForegroundService"))
        assertTrue(xml.contains("android:foregroundServiceType=\"microphone|mediaPlayback\""))
        assertTrue("Kazusa icon alias must remain strictly preserved", xml.contains(".KazusaCompanionIconAlias"))
    }

    @Test
    fun redteamFixes_fgsImportanceContractRapidStopNoisyAudioFocusAndLockScreenHangup() = runTest(testDispatcher) {
        // P1-1a: Strict IMPORTANCE_FOREGROUND check rejects IMPORTANCE_FOREGROUND_SERVICE (LocationShareService bypass!)
        assertTrue(
            TogetherMediaServicePolicy.isProcessImportanceForeground(
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND,
            ),
        )
        assertFalse(
            TogetherMediaServicePolicy.isProcessImportanceForeground(
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE,
            ),
        )
        assertFalse(
            TogetherMediaServicePolicy.isProcessImportanceForeground(
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE,
            ),
        )

        // P1-1b: Denied startForegroundService() satisfies minimal startForeground() BEFORE stopForeground + stopSelf
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val deniedSvc = Robolectric.buildService(TogetherMediaForegroundService::class.java).create().get()
        val deniedStartIntent = TogetherMediaForegroundService.buildStartCallIntent(
            context = app,
            roleName = "星光",
            isMuted = false,
            listenOnly = false,
            foregroundInitiated = true,
        ).apply {
            putExtra(TogetherMediaForegroundService.EXTRA_STARTED_AS_FOREGROUND_SERVICE, true)
        }
        deniedSvc.onStartCommand(deniedStartIntent, 0, 1)
        assertEquals(
            "Minimal startForeground must be invoked before stopSelf to avoid ForegroundServiceDidNotStartInTimeException",
            1,
            deniedSvc.foregroundStartCountForTest,
        )
        assertTrue(shadowOf(deniedSvc).isForegroundStopped)
        assertTrue(shadowOf(deniedSvc).isStoppedBySelf)
        assertNull(deniedSvc.currentActiveKindForTest)

        // P2-2: Async start followed by rapid stopSession BEFORE onStartCommand revokes generation (no orphan FGS!)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val controller = AndroidTogetherMediaServiceController(app)
        assertTrue(controller.startVoiceCall("星光", isMuted = false, listenOnly = false, isAppInForeground = true))
        val startedIntent = shadowOf(app).nextStartedService
        assertNotNull(startedIntent)
        // Stop BEFORE onStartCommand executes!
        controller.stopSession(TogetherMediaSessionKind.VOICE_CALL)
        val orphanGuardSvc = Robolectric.buildService(TogetherMediaForegroundService::class.java).create().get()
        orphanGuardSvc.onStartCommand(startedIntent, 0, 2)
        assertTrue("Revoked start intent must self-terminate immediately", shadowOf(orphanGuardSvc).isStoppedBySelf)
        assertNull("Revoked start intent must not activate session", orphanGuardSvc.currentActiveKindForTest)
        assertFalse(orphanGuardSvc.hasActiveAudioFocusForTest)
        assertFalse(TogetherMediaForegroundService.isRunningFor(TogetherMediaSessionKind.VOICE_CALL))

        // P2-3 + P2-4: AUDIOFOCUS_REQUEST_FAILED dispatches paused=true; ACTION_AUDIO_BECOMING_NOISY pauses watch audio
        val shadowAudio = shadowOf(app.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        shadowAudio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val watchFocusPaused = CopyOnWriteArrayList<Boolean>()
        val noisyPauseCount = AtomicInteger(0)
        TogetherMediaSessionBridge.registerWatchAudio(
            TogetherMediaSessionBridge.WatchAudioCallbacks(
                onTogglePause = {},
                onStopListening = {},
                onAudioFocusChanged = { watchFocusPaused += it },
                onPauseForNoisy = { noisyPauseCount.incrementAndGet() },
            ),
        )
        val watchSvc = Robolectric.buildService(TogetherMediaForegroundService::class.java).create().get()
        watchSvc.onStartCommand(
            TogetherMediaForegroundService.buildStartWatchIntent(
                context = app,
                roleName = "星光",
                mediaTitle = "雨夜音乐会",
                isPlaying = true,
                foregroundInitiated = true,
            ),
            0,
            3,
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("AUDIOFOCUS_REQUEST_FAILED must pause session", watchFocusPaused.contains(true))
        assertFalse(watchSvc.hasActiveAudioFocusForTest)

        // Broadcast ACTION_AUDIO_BECOMING_NOISY -> triggers onPauseForNoisy
        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("ACTION_AUDIO_BECOMING_NOISY must pause watch playback", 1, noisyPauseCount.get())
        watchSvc.onStartCommand(TogetherMediaForegroundService.buildStopIntent(app), 0, 4)

        // P2-4: Unrecoverable HTTP 401/403/404/410 classification
        assertTrue(FullDuplexAudioEngine.isUnrecoverableReconnectFailure(TogetherHandshakeHttpException(401, "401"), null))
        assertTrue(FullDuplexAudioEngine.isUnrecoverableReconnectFailure(TogetherHandshakeHttpException(404, "404"), null))
        assertTrue(FullDuplexAudioEngine.isUnrecoverableReconnectFailure(TogetherHandshakeHttpException(410, "410"), null))
        assertFalse(FullDuplexAudioEngine.isUnrecoverableReconnectFailure(java.io.IOException("timeout"), "网络波动"))

        // P1-3 & P2-4: CallViewModel handles remoteHangupRequested & unrecoverableDisconnect & reconnect subtitle in viewModelScope even when screen locked!
        val callStateFlow = MutableStateFlow(CallAudioState(isConnected = true))
        val stoppedKinds = CopyOnWriteArrayList<TogetherMediaSessionKind?>()
        val updatedSubtitles = CopyOnWriteArrayList<String?>()
        val disconnectCount = AtomicInteger(0)
        val fakeCallCtrl = object : CallSessionController {
            override val state: StateFlow<CallAudioState> = callStateFlow
            override suspend fun connect(roomUrl: String, roleName: String) {
                callStateFlow.value = callStateFlow.value.copy(isConnected = true)
            }
            override suspend fun disconnect() {
                disconnectCount.incrementAndGet()
            }
            override fun setMuted(muted: Boolean) {}
            override fun setSpeaker(enabled: Boolean) {}
            override suspend fun sendVideoFrame(jpegBytes: ByteArray) = Unit
            override suspend fun sendTextPrompt(text: String) = Unit
        }
        val spyMedia = object : TogetherMediaServiceController {
            override fun startVoiceCall(roleName: String, isMuted: Boolean, listenOnly: Boolean, isAppInForeground: Boolean): Boolean = true
            override fun updateVoiceCall(roleName: String, isMuted: Boolean, statusSubtitle: String?) {
                updatedSubtitles += statusSubtitle
            }
            override fun stopSession(kind: TogetherMediaSessionKind?) {
                stoppedKinds += kind
            }
            override fun isActive(kind: TogetherMediaSessionKind): Boolean = kind == TogetherMediaSessionKind.VOICE_CALL
        }
        val companionRepo = mockk<CompanionRepository>(relaxed = true)
        every { companionRepo.presence } returns MutableStateFlow(CompanionPresence(roleName = "星光"))
        val privacyRepo = mockk<PrivacySettingsRepository>(relaxed = true)
        val settingsFlow = MutableStateFlow(PrivacySettings(backgroundVoiceFgsEnabled = true))
        every { privacyRepo.settings } returns settingsFlow
        coEvery { privacyRepo.currentSettings() } returns settingsFlow.value
        val togetherRepo = mockk<TogetherRepository>(relaxed = true)
        val haptics = mockk<HapticFeedbackEngine>(relaxed = true)
        val liveUpdates = mockk<LiveUpdatesController>(relaxed = true)

        val callVm = CallViewModel(
            callSessionController = fakeCallCtrl,
            togetherRepository = togetherRepo,
            companionRepository = companionRepo,
            privacySettingsRepository = privacyRepo,
            hapticEngine = haptics,
            liveUpdatesController = liveUpdates,
            mediaServiceController = spyMedia,
        )
        callVm.startCallIfNeeded("http://127.0.0.1/join/locktest")
        runCurrent()
        // Lock screen! No UI collector active!
        callVm.onVisibilityChanged(visible = false, micAllowed = true)
        runCurrent()

        // Reconnect updates notification subtitle to "正在重连…"
        callStateFlow.value = callStateFlow.value.copy(isConnected = false, reconnectingInSeconds = 4)
        runCurrent()
        assertTrue("Reconnecting must update FGS notification subtitle", updatedSubtitles.contains("正在重连…"))

        // Server requests remote hangup while screen locked (0 UI collectors active!) -> ViewModel immediately stops FGS!
        callStateFlow.value = callStateFlow.value.copy(remoteHangupRequested = true)
        runCurrent()
        assertTrue("Lock-screen remoteHangupRequested must stop VOICE_CALL FGS", TogetherMediaSessionKind.VOICE_CALL in stoppedKinds)
        // When user later unlocks and CallScreen re-subscribes to uiState, serviceHangupRequested is immediately true
        val uiCollector = kotlinx.coroutines.CoroutineScope(testDispatcher).launch {
            callVm.uiState.collect {}
        }
        runCurrent()
        assertTrue(
            "Lock-screen remoteHangupRequested must emit serviceHangupRequested on UI resume",
            callVm.uiState.value.serviceHangupRequested,
        )
        uiCollector.cancel()
    }
}
