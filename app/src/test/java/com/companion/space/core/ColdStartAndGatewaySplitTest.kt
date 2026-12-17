package com.companion.space.core

import com.companion.space.CompanionSpaceApp
import com.companion.space.DeferredBackgroundStartupCoordinator
import com.companion.space.MainActivity
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.network.AuthGatewayApi
import com.companion.space.core.network.CompanionGatewayApi
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.MapGatewayApi
import com.companion.space.core.network.TogetherGatewayApi
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.core.sync.OfflineOutboxDrainer
import com.companion.space.core.travel.TravelCompanionCoordinator
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.ParameterizedType
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * PR-A7a regression suite:
 * 1. Verifies cold-start heavy monitors in [CompanionSpaceApp] and [MainActivity] use [dagger.Lazy]
 *    and are NEVER initialized synchronously on the main thread during `onCreate`.
 * 2. Verifies [DeferredBackgroundStartupCoordinator] dispatches monitor bootstrap off-thread on
 *    [Dispatchers.IO] after the first frame, exactly once.
 * 3. Verifies [GatewayApiClient] delegates cleanly to [AuthGatewayApi], [CompanionGatewayApi],
 *    [TogetherGatewayApi], and [MapGatewayApi] while remaining 100% facade-compatible.
 */
class ColdStartAndGatewaySplitTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    @Test
    fun companionSpaceApp_injectsHeavyBackgroundMonitorsAsDaggerLazy() {
        val expectedLazyFields = mapOf(
            "deviceContextSyncManager" to DeviceContextSyncManager::class.java,
            "systemContextSignalManager" to SystemContextSignalManager::class.java,
            "travelCompanionCoordinator" to TravelCompanionCoordinator::class.java,
            "offlineOutboxDrainer" to OfflineOutboxDrainer::class.java,
        )

        expectedLazyFields.forEach { (fieldName, expectedTarget) ->
            val field = CompanionSpaceApp::class.java.getDeclaredField(fieldName)
            assertEquals(
                "CompanionSpaceApp.$fieldName must be declared as dagger.Lazy<${expectedTarget.simpleName}>",
                Lazy::class.java,
                field.type,
            )
            val genericType = field.genericType as ParameterizedType
            assertEquals(
                "CompanionSpaceApp.$fieldName generic argument must be ${expectedTarget.simpleName}",
                expectedTarget,
                genericType.actualTypeArguments.single(),
            )
        }

        // MainActivity also defers heavy repositories & monitors behind dagger.Lazy so onCreate stays light (P2-10).
        listOf(
            "deviceContextSyncManager" to DeviceContextSyncManager::class.java,
            "locationRepository" to com.companion.space.data.repository.LocationRepository::class.java,
            "healthTelemetryRepository" to com.companion.space.data.repository.HealthTelemetryRepository::class.java,
        ).forEach { (fieldName, expectedTarget) ->
            val activityField = MainActivity::class.java.getDeclaredField(fieldName)
            assertEquals("MainActivity.$fieldName must be dagger.Lazy", Lazy::class.java, activityField.type)
            assertEquals(
                expectedTarget,
                (activityField.genericType as ParameterizedType).actualTypeArguments.single(),
            )
        }

        // LocationRepositoryImpl must wrap TravelCompanionCoordinator behind dagger.Lazy so it never pulls Room/sensors eagerly
        val locTravelField = com.companion.space.data.repository.impl.LocationRepositoryImpl::class.java
            .getDeclaredField("travelCompanionCoordinator")
        assertEquals(Lazy::class.java, locTravelField.type)
        assertEquals(
            TravelCompanionCoordinator::class.java,
            (locTravelField.genericType as ParameterizedType).actualTypeArguments.single(),
        )
    }

    @Test
    fun deferredStartup_doesNotInitializeLazyMonitorsDuringOnCreate_andRunsOnceOnIoAfterFirstFrame() = runBlocking {
        val callerThreadName = Thread.currentThread().name
        val events = CopyOnWriteArrayList<String>()
        val workerThreads = CopyOnWriteArrayList<String>()
        val deviceInitCount = AtomicInteger(0)
        val signalInitCount = AtomicInteger(0)
        val travelInitCount = AtomicInteger(0)
        val outboxInitCount = AtomicInteger(0)
        val outboxEnqueueCount = AtomicInteger(0)

        val lazyDevice = Lazy {
            deviceInitCount.incrementAndGet()
            workerThreads.add(Thread.currentThread().name)
            "device"
        }
        val lazySignal = Lazy {
            signalInitCount.incrementAndGet()
            workerThreads.add(Thread.currentThread().name)
            "signal"
        }
        val lazyTravel = Lazy {
            travelInitCount.incrementAndGet()
            workerThreads.add(Thread.currentThread().name)
            "travel"
        }
        val lazyOutbox = Lazy {
            outboxInitCount.incrementAndGet()
            workerThreads.add(Thread.currentThread().name)
            "outbox"
        }

        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var deferredTrigger: (() -> Unit)? = null
            var capturedOutboxCallback: (() -> Unit)? = null

            val coordinator = DeferredBackgroundStartupCoordinator(
                ioScope = ioScope,
                startDeviceContextMonitoring = {
                    lazyDevice.get()
                    events.add("device.startMonitoring")
                },
                startSystemSignalMonitoring = {
                    lazySignal.get()
                    events.add("signal.startMonitoring")
                },
                startTravelMonitoring = { onEnqueued ->
                    lazyTravel.get()
                    capturedOutboxCallback = onEnqueued
                    events.add("travel.registerOutbox")
                    events.add("travel.startMonitoring")
                },
                checkPendingOutboxWork = {
                    lazyOutbox.get()
                    events.add("outbox.hasPendingWork")
                    true
                },
                enqueueOutboxWork = {
                    outboxEnqueueCount.incrementAndGet()
                    events.add("outbox.enqueue")
                },
                cleanupStaleAudioCache = {
                    events.add("cache.cleanup")
                },
            )

            // Simulate CompanionSpaceApp.onCreate() calling coordinator.schedule(...)
            coordinator.schedule { trigger ->
                deferredTrigger = trigger
            }

            // CRITICAL INVARIANT: ZERO lazy monitor singletons touched synchronously during onCreate!
            assertFalse("Deferred startup must not launch before first frame", coordinator.isLaunched())
            assertEquals(0, deviceInitCount.get())
            assertEquals(0, signalInitCount.get())
            assertEquals(0, travelInitCount.get())
            assertEquals(0, outboxInitCount.get())
            assertTrue("No startup work should run synchronously on caller thread", events.isEmpty())
            assertNotNull("Post-first-frame callback must be registered", deferredTrigger)

            // Trigger post-first-frame callback
            deferredTrigger!!.invoke()
            assertTrue(coordinator.isLaunched())
            coordinator.lastJob!!.join()

            // Verify idempotency (second trigger e.g. from headless fallback is a no-op)
            assertNull("Second triggerOnce() must be ignored", coordinator.triggerOnce())

            assertEquals(1, deviceInitCount.get())
            assertEquals(1, signalInitCount.get())
            assertEquals(1, travelInitCount.get())
            assertEquals(1, outboxInitCount.get())
            assertEquals(1, outboxEnqueueCount.get())
            assertEquals(
                listOf(
                    "device.startMonitoring",
                    "signal.startMonitoring",
                    "travel.registerOutbox",
                    "travel.startMonitoring",
                    "outbox.hasPendingWork",
                    "outbox.enqueue",
                    "cache.cleanup",
                ),
                events,
            )
            assertTrue(
                "All 4 lazy singletons must initialize off the main/caller thread, saw: $workerThreads (caller=$callerThreadName)",
                workerThreads.size == 4 && workerThreads.all { it != callerThreadName },
            )

            // Verify TravelCompanionCoordinator outbox callback delegates to enqueueOutboxWork
            assertNotNull(capturedOutboxCallback)
            capturedOutboxCallback!!.invoke()
            assertEquals(2, outboxEnqueueCount.get())
        } finally {
            ioScope.cancel()
        }
    }

    @Test
    fun gatewayApiClient_isSlimFacadeDelegatingToFourDomainApis() = runBlocking {
        val appDir = resolveAppDir()
        val facadeFile = File(appDir, "src/main/java/com/companion/space/core/network/GatewayApiClient.kt")
        assertTrue("GatewayApiClient.kt must exist", facadeFile.isFile)
        val lineCount = facadeFile.readLines(Charsets.UTF_8).size
        assertTrue(
            "GatewayApiClient.kt should be a slim facade (< 500 lines), found $lineCount lines",
            lineCount < 500,
        )

        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = GatewayApiClient(OkHttpClient(), json)

            // Verify all 4 domain APIs are exposed cleanly
            val authApi: AuthGatewayApi = client.auth
            val companionApi: CompanionGatewayApi = client.companion
            val togetherApi: TogetherGatewayApi = client.together
            val mapApi: MapGatewayApi = client.map
            assertNotNull(authApi)
            assertNotNull(companionApi)
            assertNotNull(togetherApi)
            assertNotNull(mapApi)
            assertSame(client.longRequestClient, client.roomCreationClient)
            assertEquals(90_000, client.longRequestClient.readTimeoutMillis)

            // 1. Auth domain via facade
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"status":"ok","gateway_version":"2.0"}}"""))
            val health = client.fetchHealth(baseUrl)
            assertTrue("Expected health success, got $health", health is GatewayResult.Success)
            assertEquals("/health", server.takeRequest().path)

            // 2. Companion domain via direct domain API
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"bot_name":"和纱","source":"cottage"}}"""))
            val persona = companionApi.fetchPersona(baseUrl, "tok-1")
            assertTrue("Expected persona success, got $persona", persona is GatewayResult.Success)
            assertEquals("和纱", (persona as GatewayResult.Success).data.roleName)
            assertEquals("/persona", server.takeRequest().path)

            // 3. Together domain via direct domain API
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"ready":true}}"""))
            val prep = togetherApi.prepareRooms(baseUrl, "tok-1")
            assertTrue("Expected prepareRooms success, got $prep", prep is GatewayResult.Success)
            assertEquals("/room/prepare", server.takeRequest().path)

            // 4. Map domain via direct domain API & facade cache sharing
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            val mapHealth = mapApi.fetchMapHealth(baseUrl, "tok-1")
            assertTrue("Expected map health success, got $mapHealth", mapHealth is GatewayResult.Success)
            assertEquals(true, (mapHealth as GatewayResult.Success).data)
            assertEquals("/map/health", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    private fun resolveAppDir(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val direct = File(cwd, "src/main/java")
        if (direct.isDirectory) return cwd
        val nested = File(cwd, "app")
        if (File(nested, "src/main/java").isDirectory) return nested
        throw IllegalStateException("Unable to locate app module directory from ${cwd.absolutePath}")
    }
}
