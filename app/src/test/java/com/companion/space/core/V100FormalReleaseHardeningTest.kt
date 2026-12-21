package com.companion.space.core

import com.companion.space.core.audio.FullDuplexAudioEngine
import com.companion.space.core.audio.LocalTtsFallbackPlayer
import com.companion.space.core.audio.QueuedAudioClip
import com.companion.space.core.audio.SequentialAudioQueue
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.HealthConnectRawRead
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.StepsSource
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.model.WatchSyncEvent
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.CompanionPushEvent
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.network.TogetherSocketClient
import com.companion.space.core.network.TogetherSocketFrame
import com.companion.space.core.search.SearchDestination
import com.companion.space.core.search.SettingSearchRegistry
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.navigation.AppDestination
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.HealthTelemetryRepositoryImpl
import com.companion.space.feature.map.RetainedMapWebViewHelper
import com.companion.space.feature.notebook.formatMemoryCategoryBreakdown
import com.companion.space.feature.together.WatchTogetherViewModel
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.PrivacySettings
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class V100FormalReleaseHardeningTest {

    private val networkJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    @Test
    fun sequentialAudioQueue_playsStreamedSentencesInOrderWithoutCuttingPreviousSentence_andDefersHangup() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val epoch = AtomicLong(0L)
            val playedOrder = Collections.synchronizedList(mutableListOf<Int>())
            val clip0Release = CompletableDeferred<Unit>()
            val clip0Started = CompletableDeferred<Unit>()
            val clip1Release = CompletableDeferred<Unit>()
            val idleDone = CompletableDeferred<Boolean>()
            val aborts = AtomicInteger(0)

            val queue = SequentialAudioQueue(
                scope = scope,
                epochCounter = epoch,
                isPlaybackAllowed = { true },
                playClip = { clip, _ ->
                    val seq = clip.seq ?: -1
                    playedOrder += seq
                    when (seq) {
                        0 -> {
                            clip0Started.complete(Unit)
                            clip0Release.await()
                        }
                        1 -> clip1Release.await()
                    }
                },
                onAbortActiveClip = { aborts.incrementAndGet() },
                onQueueStarted = {},
                onQueueIdle = { hangup -> idleDone.complete(hangup) },
            )

            // Enqueue sentence 0, wait until playing, then enqueue sentence 1 & 2 of the SAME stream turn
            queue.enqueue(QueuedAudioClip(byteArrayOf(1), "audio/wav", streamTurnId = "turn_1", seq = 0))
            withTimeout(2_000) { clip0Started.await() }

            queue.enqueue(QueuedAudioClip(byteArrayOf(2), "audio/wav", streamTurnId = "turn_1", seq = 1))
            queue.enqueue(QueuedAudioClip(byteArrayOf(3), "audio/wav", streamTurnId = "turn_1", seq = 2))

            // Standalone after_playback_action arrives while sentence 0 is still playing -> MUST defer!
            assertFalse(queue.requestHangupAfterPlayback("turn_1"))
            assertEquals("Same turn must NEVER abort currently playing sentence 0", 0, aborts.get())
            assertEquals(listOf(0), playedOrder.toList())
            assertFalse(idleDone.isCompleted)

            // Let sentence 0 finish -> sentence 1 starts, still not idle
            clip0Release.complete(Unit)
            delay(80L)
            assertEquals(listOf(0, 1), playedOrder.toList())
            assertFalse(idleDone.isCompleted)

            // Let sentence 1 finish -> sentence 2 plays -> queue drains & fires deferred hangup!
            clip1Release.complete(Unit)
            val hangupFired = withTimeout(2_000) { idleDone.await() }
            assertTrue("Deferred hangup must fire after final queued clip finishes", hangupFired)
            assertEquals(listOf(0, 1, 2), playedOrder.toList())
            assertEquals(0, aborts.get())

            // When already idle, requestHangupAfterPlayback returns true immediately
            assertTrue(queue.requestHangupAfterPlayback("turn_1"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sequentialAudioQueue_newerDistinctTurnIdInterruptsStaleTurnCleanly() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val epoch = AtomicLong(0L)
            val playedTurns = Collections.synchronizedList(mutableListOf<String>())
            val clipStarted = CompletableDeferred<Unit>()
            val activeGate = AtomicBoolean(true)
            val stallGate = CompletableDeferred<Unit>()
            val idleAfterNewTurn = CompletableDeferred<Unit>()
            val aborts = AtomicInteger(0)

            val queue = SequentialAudioQueue(
                scope = scope,
                epochCounter = epoch,
                isPlaybackAllowed = { true },
                playClip = { clip, _ ->
                    val turn = clip.streamTurnId.orEmpty()
                    playedTurns += turn
                    if (turn == "turn_old") {
                        clipStarted.complete(Unit)
                        stallGate.await()
                    }
                },
                onAbortActiveClip = {
                    aborts.incrementAndGet()
                    activeGate.set(false)
                    stallGate.complete(Unit)
                },
                onQueueStarted = {},
                onQueueIdle = {
                    if (playedTurns.contains("turn_new")) idleAfterNewTurn.complete(Unit)
                },
            )

            queue.enqueue(QueuedAudioClip(byteArrayOf(1), "audio/wav", streamTurnId = "turn_old", seq = 0))
            queue.enqueue(QueuedAudioClip(byteArrayOf(2), "audio/wav", streamTurnId = "turn_old", seq = 1))
            withTimeout(2_000) { clipStarted.await() }

            // New distinct stream turn supersedes old turn
            queue.enqueue(QueuedAudioClip(byteArrayOf(9), "audio/wav", streamTurnId = "turn_new", seq = 0))
            withTimeout(2_000) { idleAfterNewTurn.await() }
            assertEquals(1, aborts.get())
            assertEquals(listOf("turn_old", "turn_new"), playedTurns.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun togetherSocketClient_parsesStreamingAudioMetadata_afterPlaybackAction_andReplaceStreamBubble() = runBlocking {
        val client = TogetherSocketClient(
            okHttpClient = OkHttpClient(),
            json = networkJson,
            hostValidator = IoHostValidator(),
        )
        val received = Collections.synchronizedList(mutableListOf<TogetherSocketFrame>())
        val collectJob = launch { client.frames.collect { received += it } }
        delay(30L)
        try {
            val wavB64 = Base64.getEncoder().encodeToString(byteArrayOf(0x52, 0x49, 0x46, 0x46))
            client.decodeTextFrameOnIo(
                """{"type":"audio","mime":"audio/wav","data":"$wavB64","text":"第一句","display_text":"第一句","seq":0,"stream_turn_id":"t_42","stream_final":false}""",
            )
            client.decodeTextFrameOnIo(
                """{"type":"after_playback_action","action":"hangup","stream_turn_id":"t_42"}""",
            )
            client.decodeTextFrameOnIo(
                """{"type":"bot_text","text":"第一句。第二句。","stream_turn_id":"t_42","replace_stream_bubble":true}""",
            )
            delay(50L)

            val audio = received.filterIsInstance<TogetherSocketFrame.AudioChunk>().single()
            assertEquals(0, audio.seq)
            assertEquals("t_42", audio.streamTurnId)
            assertFalse(audio.streamFinal)

            val action = received.filterIsInstance<TogetherSocketFrame.AfterPlaybackAction>().single()
            assertEquals("hangup", action.action)
            assertEquals("t_42", action.streamTurnId)

            val transcripts = received.filterIsInstance<TogetherSocketFrame.Transcript>()
            assertEquals(2, transcripts.size)
            assertEquals("t_42", transcripts[0].streamTurnId)
            assertFalse(transcripts[0].replaceStreamBubble)
            assertEquals("t_42", transcripts[1].streamTurnId)
            assertTrue(transcripts[1].replaceStreamBubble)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun fullDuplexAudioEngine_mergesStreamingTurnTranscripts_andTracksSampleRateChanges() = runBlocking {
        val mockContext = mockk<android.content.Context>(relaxed = true)
        val socketClient = TogetherSocketClient(OkHttpClient(), networkJson, IoHostValidator())
        val mockStore = mockk<PrivacySettingsStore>(relaxed = true)
        val mockTts = mockk<LocalTtsFallbackPlayer>(relaxed = true)
        val engine = FullDuplexAudioEngine(mockContext, socketClient, mockStore, mockTts)

        engine.handleIncomingFrameOnIo(
            TogetherSocketFrame.Transcript(text = "你好呀，", fromCompanion = true, streamTurnId = "turn_9"),
        )
        engine.handleIncomingFrameOnIo(
            TogetherSocketFrame.Transcript(text = "今晚风很温柔。", fromCompanion = true, streamTurnId = "turn_9"),
        )
        assertEquals(1, engine.state.value.transcriptHistory.size)
        assertEquals("你好呀，今晚风很温柔。", engine.state.value.transcriptHistory.single().text)

        // CompanionComment duplicate echo does not create a second bubble
        engine.handleIncomingFrameOnIo(TogetherSocketFrame.CompanionComment("今晚风很温柔。"))
        assertEquals(1, engine.state.value.transcriptHistory.size)

        // Final replace_stream_bubble replaces in place
        engine.handleIncomingFrameOnIo(
            TogetherSocketFrame.Transcript(
                text = "你好呀，今晚风很温柔！（完整版）",
                fromCompanion = true,
                streamTurnId = "turn_9",
                replaceStreamBubble = true,
            ),
        )
        assertEquals(1, engine.state.value.transcriptHistory.size)
        assertEquals("你好呀，今晚风很温柔！（完整版）", engine.state.value.transcriptHistory.single().text)

        // AudioTrack sample-rate transition tracking
        assertEquals(16_000, engine.ensureAudioTrackForTest(16_000))
        assertEquals(24_000, engine.ensureAudioTrackForTest(24_000))
    }

    @Test
    fun locationUploadRequest_andHealthSnapshot_omitNullExpectedIdentityKeys_preventingHttp409() {
        val unverifiedLoc = LocationUploadRequest(
            latitude = 31.2304,
            longitude = 121.4737,
            provider = "gps",
            coordSystem = "wgs84",
            accuracyM = 8.0,
            capturedAt = 1_766_000_000.0,
        )
        val unverifiedJson = networkJson.encodeToString(unverifiedLoc)
        assertFalse("Unverified LocationUploadRequest must NOT send expected_gateway_id=\"\": $unverifiedJson", unverifiedJson.contains("expected_gateway_id"))
        assertFalse("Unverified LocationUploadRequest must NOT send expected_user_id=\"\": $unverifiedJson", unverifiedJson.contains("expected_user_id"))
        assertFalse("Unverified LocationUploadRequest must NOT send expected_persona_id=\"\": $unverifiedJson", unverifiedJson.contains("expected_persona_id"))

        val verifiedLoc = unverifiedLoc.copy(
            expectedGatewayId = "gw_main",
            expectedUserId = "u_42",
            expectedPersonaId = null,
        )
        val verifiedJson = networkJson.encodeToString(verifiedLoc)
        assertTrue(verifiedJson.contains(""""expected_gateway_id":"gw_main""""))
        assertTrue(verifiedJson.contains(""""expected_user_id":"u_42""""))
        assertFalse(verifiedJson.contains("expected_persona_id"))

        val healthReq = HealthTelemetryRepositoryImpl.buildHealthSnapshotRequest(
            todayIso = "2026-12-21",
            fused = HealthSummarySnapshot(todaySteps = 6500, stepsSource = StepsSource.HEALTH_CONNECT, dateIso = "2026-12-21"),
            hcRead = HealthConnectRawRead(available = true, todaySteps = 6500),
            nowEpochSec = 1_766_000_000.0,
            timezone = "Asia/Shanghai",
            patchSupported = true,
            expectedGatewayId = "gw_main",
            expectedUserId = "u_42",
            expectedPersonaId = "",
        )
        assertNotNull(healthReq)
        val healthJson = networkJson.encodeToString(healthReq!!)
        assertTrue(healthJson.contains(""""expected_gateway_id":"gw_main""""))
        assertTrue(healthJson.contains(""""expected_user_id":"u_42""""))
        assertFalse(healthJson.contains("expected_persona_id"))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun watchTogetherViewModel_assignsStrictlyUniqueBubbleIdsForSameMillisecondBurst() = runBlocking {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
        try {
            val fakeEvents = MutableSharedFlow<WatchSyncEvent>(extraBufferCapacity = 32)
            val fakeDucking = object : WatchDuckingSessionController {
                override val events: Flow<WatchSyncEvent> = fakeEvents
                override val isCompanionSpeaking: StateFlow<Boolean> = MutableStateFlow(false)
                override val currentDuckVolume: StateFlow<Float> = MutableStateFlow(1f)
                override suspend fun connect(roomUrl: String) = Unit
                override suspend fun disconnect() = Unit
                override suspend fun sendPlaybackState(
                    isPlaying: Boolean, positionMs: Long, title: String, durationMs: Long,
                    source: String, playbackRate: Float, event: String?,
                ) = Unit
                override suspend fun sendComment(
                    text: String, isPlaying: Boolean, positionMs: Long, durationMs: Long,
                    title: String, source: String, playbackRate: Float,
                ) = Unit
                override fun applyDucking(speaking: Boolean) = Unit
            }
            val companionRepo = mockk<CompanionRepository>(relaxed = true) {
                io.mockk.every { presence } returns MutableStateFlow(CompanionPresence())
            }
            val settingsRepo = mockk<PrivacySettingsRepository>(relaxed = true) {
                io.mockk.every { settings } returns flowOf(PrivacySettings())
            }
            val vm = WatchTogetherViewModel(
                duckingController = fakeDucking,
                togetherRepository = mockk(relaxed = true),
                companionRepository = companionRepo,
                privacySettingsRepository = settingsRepo,
                hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) = Unit },
                liveUpdatesController = mockk<LiveUpdatesController>(relaxed = true),
            )
            val collector = launch(Dispatchers.Main) { vm.uiState.collect {} }
            try {
                repeat(10) { idx ->
                    fakeEvents.tryEmit(WatchSyncEvent(companionComment = "同毫秒点评 #$idx"))
                }
                scheduler.runCurrent()
                val comments = vm.uiState.value.comments
                assertEquals(10, comments.size)
                assertEquals(
                    "All WatchCommentBubble IDs must be strictly unique to prevent LazyColumn crash",
                    comments.size,
                    comments.map { it.id }.toSet().size,
                )
            } finally {
                collector.cancelAndJoin()
                vm.leaveWatch()
                scheduler.advanceUntilIdle()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun mapWebViewBridge_forwardsPresenceSceneUiPrefsMapChanged_andReports403DistHint() {
        val presenceEncoded = RetainedMapWebViewHelper.encodePushEventForWebView(
            CompanionPushEvent.PresenceUpdate(CompanionPresence(roleName = "和纱", moodLabel = "听雨中")),
        )
        assertNotNull(presenceEncoded)
        assertEquals("presence_update", presenceEncoded!!.first)

        val sceneEncoded = RetainedMapWebViewHelper.encodePushEventForWebView(
            CompanionPushEvent.SceneUpdate("""{"place":"书房"}"""),
        )
        assertEquals("scene_update", sceneEncoded?.first)

        val prefsEncoded = RetainedMapWebViewHelper.encodePushEventForWebView(
            CompanionPushEvent.UiPrefsUpdated("""{"theme":"night"}"""),
        )
        assertEquals("ui_prefs_updated", prefsEncoded?.first)

        val mapChangedEncoded = RetainedMapWebViewHelper.encodePushEventForWebView(
            CompanionPushEvent.MapChanged("ev_1", 12L, "private", "kazusa", "w_1", "presence"),
        )
        assertEquals("map_changed", mapChangedEncoded?.first)
        assertTrue(mapChangedEncoded!!.second.contains(""""event_id":"ev_1""""))

        val err403 = RetainedMapWebViewHelper.resolveBrokenPageError(null, criticalHttpStatus = 403)
        assertTrue(err403.contains("403") && err403.contains("/dist/"))
    }

    @Test
    fun companionEventsSocket_parsesSceneAndUiPrefs_andTracksClockSkewFromHello() {
        val socket = CompanionEventsSocket(OkHttpClient(), networkJson, IoHostValidator())
        val serverTimeBehind10Min = (System.currentTimeMillis() / 1000.0) - 620.0
        val hello = socket.parsePushEvent("""{"type":"hello","api_version":"2.0","server_time":$serverTimeBehind10Min}""")
        assertTrue(hello is CompanionPushEvent.Hello)
        val skew = socket.latestClockSkewSeconds()
        assertNotNull(skew)
        assertTrue("Expected skew >= 600s, got $skew", kotlin.math.abs(skew!!) >= 600L)

        assertTrue(socket.parsePushEvent("""{"type":"ext.map.scene_update","data":{"room":"studio"}}""") is CompanionPushEvent.SceneUpdate)
        assertTrue(socket.parsePushEvent("""{"type":"ui_prefs_updated","data":{"theme":"night"}}""") is CompanionPushEvent.UiPrefsUpdated)
    }

    @Test
    fun memoryCardBreakdown_formatsCategoriesAndSkipsTotalAndZero() {
        val items = formatMemoryCategoryBreakdown(
            mapOf(
                "total" to 42,
                "profile" to 12,
                "preference" to 8,
                "relationship" to 0,
                "private_conversation" to 22,
                "other" to 0,
            ),
        )
        assertEquals(
            listOf("人物档案" to 12, "喜好偏好" to 8, "日常点滴" to 22),
            items,
        )
    }

    @Test
    fun unifiedNavigationSearchRoutes_andPrivacyBackupExclusions_holdForFormalV100() {
        val momentsEntry = SettingSearchRegistry.entries.single { it.id == "nav_moments_notebook" }
        val momentsDest = momentsEntry.destination as SearchDestination.AppRoute
        assertEquals(AppDestination.MOMENTS_TAB, momentsDest.routeResolver(false))
        assertEquals(AppDestination.MOMENTS_TAB, momentsDest.routeResolver(true))

        val gamesEntry = SettingSearchRegistry.entries.single { it.id == "nav_games_hub" }
        val gamesDest = gamesEntry.destination as SearchDestination.AppRoute
        assertEquals(MainTab.TOGETHER.route, gamesDest.routeResolver(false))
        assertEquals(MainTab.TOGETHER.route, gamesDest.routeResolver(true))
        assertTrue(gamesDest.openTogetherGamesSegment)

        val repoRoot = listOf(java.io.File("."), java.io.File("..")).first { java.io.File(it, "app/build.gradle.kts").isFile }
        val dataExtraction = java.io.File(repoRoot, "app/src/main/res/xml/data_extraction_rules.xml").readText()
        val backupRules = java.io.File(repoRoot, "app/src/main/res/xml/backup_rules.xml").readText()
        assertTrue(
            "data_extraction_rules.xml must exclude all private files from cloud & D2D transfer",
            dataExtraction.split("""<exclude domain="file" path="." />""").size >= 3,
        )
        assertTrue(
            "backup_rules.xml must exclude all private files from Auto Backup",
            backupRules.contains("""<exclude domain="file" path="." />"""),
        )
    }

    @Test
    fun sequentialAudioQueue_concurrentRapidEnqueueAndStopAll_neverDoubleDrainsOrSticksSpeaking() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val epoch = java.util.concurrent.atomic.AtomicLong(0L)
        val concurrentPlayers = java.util.concurrent.atomic.AtomicInteger(0)
        val maxConcurrentPlayers = java.util.concurrent.atomic.AtomicInteger(0)
        val speaking = java.util.concurrent.atomic.AtomicBoolean(false)
        val queueRef = java.util.concurrent.atomic.AtomicReference<SequentialAudioQueue?>()

        val queue = SequentialAudioQueue(
            scope = scope,
            epochCounter = epoch,
            isPlaybackAllowed = { true },
            playClip = { _, _ ->
                val activeNow = concurrentPlayers.incrementAndGet()
                maxConcurrentPlayers.accumulateAndGet(activeNow, ::maxOf)
                try {
                    delay(8L)
                } finally {
                    concurrentPlayers.decrementAndGet()
                }
            },
            onAbortActiveClip = {
                // Re-entrancy check: reading queue.isBusy() inside callback must NEVER deadlock.
                queueRef.get()?.isBusy()
            },
            onQueueStarted = {
                speaking.set(true)
            },
            onQueueIdle = { _ ->
                // Re-entrancy check: reading queue.isBusy() outside lock must NEVER deadlock.
                queueRef.get()?.isBusy()
                speaking.set(false)
            },
        )
        queueRef.set(queue)

        try {
            // Burst 40 concurrent enqueue + stopAll races across multiple threads
            repeat(8) { round ->
                val jobs = (0 until 6).map { idx ->
                    launch(Dispatchers.Default) {
                        queue.enqueue(
                            QueuedAudioClip(
                                bytes = byteArrayOf(round.toByte(), idx.toByte()),
                                mimeType = "audio/mpeg",
                                streamTurnId = "turn_${round}_${idx % 2}",
                                seq = idx,
                            ),
                        )
                        if (idx % 3 == 2) {
                            delay(2L)
                            queue.stopAll()
                        }
                    }
                }
                jobs.forEach { it.join() }
                queue.stopAll()
                withTimeout(2_000L) {
                    while (speaking.get() || concurrentPlayers.get() > 0) {
                        delay(5L)
                    }
                }
                assertFalse("Speaking flag must NEVER stay stuck true after stopAll() (round $round)", speaking.get())
                assertFalse("Queue must be idle after stopAll() (round $round)", queue.isBusy())
            }
            assertTrue(
                "At most 1 clip may ever play concurrently (max observed=${maxConcurrentPlayers.get()})",
                maxConcurrentPlayers.get() <= 1,
            )
        } finally {
            queue.stopAll()
            scope.cancel()
        }
    }
}
