package com.companion.space

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.view.Choreographer
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.audio.TogetherMediaForegroundService
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.BackgroundAppIconApplier
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.network.GatewayImageAuthInterceptor
import com.companion.space.core.network.GatewayImageTokenAuthenticator
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import com.companion.space.core.security.CrashReportStore
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.core.sync.OfflineOutboxDrainer
import com.companion.space.core.sync.OfflineOutboxSyncWorker
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.data.repository.AuthRepository
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Coordinates post-first-frame initialization of heavy background monitors on [Dispatchers.IO].
 *
 * Keeping these singletons behind [dagger.Lazy] guarantees [CompanionSpaceApp.onCreate] does NOT
 * synchronously construct Room/DataStore/sensor/connectivity graphs on the main thread during
 * cold launch.
 */
internal class DeferredBackgroundStartupCoordinator(
    private val ioScope: CoroutineScope,
    private val startDeviceContextMonitoring: () -> Unit,
    private val startSystemSignalMonitoring: () -> Unit,
    private val startTravelMonitoring: (onOutboxEnqueued: () -> Unit) -> Unit,
    private val checkPendingOutboxWork: suspend () -> Boolean,
    private val enqueueOutboxWork: () -> Unit,
    private val cleanupStaleAudioCache: () -> Unit,
) {
    private val launched = AtomicBoolean(false)

    @Volatile
    var lastJob: Job? = null
        private set

    fun isLaunched(): Boolean = launched.get()

    /**
     * Schedules deferred startup without touching any underlying [Lazy] monitor synchronously.
     */
    fun schedule(postAfterFirstFrame: (() -> Unit) -> Unit) {
        postAfterFirstFrame {
            triggerOnce()
        }
    }

    /**
     * Idempotently dispatches heavy monitor bootstrap onto [ioScope].
     * Returns the launched [Job] on the first invocation, or `null` if already triggered.
     */
    fun triggerOnce(): Job? {
        if (!launched.compareAndSet(false, true)) return null
        val job = ioScope.launch {
            runCatching { startDeviceContextMonitoring() }
            runCatching { startSystemSignalMonitoring() }
            runCatching {
                startTravelMonitoring {
                    enqueueOutboxWork()
                }
            }
            if (runCatching { checkPendingOutboxWork() }.getOrDefault(false)) {
                runCatching { enqueueOutboxWork() }
            }
            runCatching { cleanupStaleAudioCache() }
        }
        lastJob = job
        return job
    }
}

@HiltAndroidApp
class CompanionSpaceApp : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var authRepository: AuthRepository
    @Inject lateinit var notificationManager: LiveUpdateNotificationManager
    @Inject lateinit var deviceContextSyncManager: Lazy<DeviceContextSyncManager>
    @Inject lateinit var systemContextSignalManager: Lazy<SystemContextSignalManager>
    @Inject lateinit var travelCompanionCoordinator: Lazy<TravelCompanionCoordinator>
    @Inject lateinit var offlineOutboxDrainer: Lazy<OfflineOutboxDrainer>
    @Inject lateinit var appIconManager: Lazy<AppIconManager>

    internal var deferredIoDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val appScope by lazy { CoroutineScope(SupervisorJob() + deferredIoDispatcher) }

    internal var deferredStartupCoordinator: DeferredBackgroundStartupCoordinator? = null
        private set
    private var backgroundAppIconApplier: BackgroundAppIconApplier? = null

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun newImageLoader(): ImageLoader {
        // Dedicated Dispatcher isolates Coil image fetches from the shared API OkHttp pool,
        // and GatewayImageAuthInterceptor reads ONLY non-blocking cached token snapshots (0 runBlocking!).
        val imageDispatcher = Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 6
        }
        val imageClient = okHttpClient.newBuilder()
            .dispatcher(imageDispatcher)
            .addNetworkInterceptor(
                GatewayImageAuthInterceptor(
                    gatewayBaseUrlProvider = { authRepository.peekCachedGatewayBaseUrl() },
                    bearerTokenProvider = { authRepository.peekCachedSessionToken() },
                ),
            )
            .authenticator(
                GatewayImageTokenAuthenticator(
                    gatewayBaseUrlProvider = { authRepository.peekCachedGatewayBaseUrl() },
                    cachedTokenProvider = { authRepository.peekCachedSessionToken() },
                    refreshSessionToken = { failedToken ->
                        val future = CompletableFuture<String?>()
                        appScope.launch {
                            val recovered = runCatching {
                                val res = authRepository.refreshOrRecoverSession(failedSessionToken = failedToken)
                                (res as? GatewayResult.Success)?.data?.sessionToken?.takeIf { it.isNotBlank() }
                            }.getOrNull()
                            future.complete(recovered)
                        }
                        runCatching { future.get(4L, TimeUnit.SECONDS) }.getOrNull()
                    },
                ),
            )
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(imageClient)
            .crossfade(true)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .detectLeakedSqlLiteObjects()
                    .detectActivityLeaks()
                    .penaltyLog()
                    .build(),
            )
        }
        CrashReportStore.installUncaughtHandler(this)
        notificationManager.ensureChannels()
        registerBackgroundAppIconApplier()

        val coordinator = DeferredBackgroundStartupCoordinator(
            ioScope = appScope,
            startDeviceContextMonitoring = { deviceContextSyncManager.get().startMonitoring() },
            startSystemSignalMonitoring = { systemContextSignalManager.get().startMonitoring() },
            startTravelMonitoring = { onOutboxEnqueued ->
                val travel = travelCompanionCoordinator.get()
                travel.registerOutboxEnqueuedCallback(onOutboxEnqueued)
                travel.startMonitoring()
            },
            checkPendingOutboxWork = { offlineOutboxDrainer.get().hasPendingWork() },
            enqueueOutboxWork = { OfflineOutboxSyncWorker.enqueue(this@CompanionSpaceApp) },
            cleanupStaleAudioCache = { cleanupStaleAudioCacheNow() },
        )
        deferredStartupCoordinator = coordinator
        coordinator.schedule(::scheduleAfterFirstFrame)
    }

    private fun registerBackgroundAppIconApplier() {
        val applier = BackgroundAppIconApplier(
            ioScope = appScope,
            appIconManager = appIconManager,
            isMediaSessionBusy = {
                TogetherMediaForegroundService.isAnySessionActiveOrPending() ||
                    AppIconManager.isExternalActivityFlowActive()
            },
        )
        backgroundAppIconApplier = applier
        runCatching {
            ProcessLifecycleOwner.get().lifecycle.addObserver(applier)
        }
    }

    private fun scheduleAfterFirstFrame(action: () -> Unit) {
        val mainHandler = Handler(Looper.getMainLooper())
        val fired = AtomicBoolean(false)
        lateinit var fallbackRunnable: Runnable
        val dispatchOnce = Runnable {
            if (fired.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(fallbackRunnable)
                action()
            }
        }
        fallbackRunnable = dispatchOnce

        // Post after next Choreographer frame so the first frame draws without main-thread contention.
        val scheduledFrame = runCatching {
            Choreographer.getInstance().postFrameCallback {
                mainHandler.post(dispatchOnce)
            }
            true
        }.getOrDefault(false)

        // Bounded fallback ensures headless starts (WorkManager / Widget / Receiver) also initialize.
        val fallbackDelayMs = if (scheduledFrame) HEADLESS_STARTUP_FALLBACK_MS else 0L
        mainHandler.postDelayed(fallbackRunnable, fallbackDelayMs)
    }

    private fun cleanupStaleAudioCacheNow() {
        val cutoffMs = System.currentTimeMillis() - 6L * 60L * 60L * 1000L
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.startsWith("reply-") || file.name.startsWith("watch-reply-") || file.name.startsWith("voice-moment-"))) {
                if (file.lastModified() < cutoffMs) {
                    runCatching { file.delete() }
                }
            }
        }
        val momentsCache = File(cacheDir, "moments_cache")
        momentsCache.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoffMs) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        internal const val HEADLESS_STARTUP_FALLBACK_MS = 600L
    }
}
