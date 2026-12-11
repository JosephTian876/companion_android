package com.companion.space

import android.app.Application
import android.os.StrictMode
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.companion.space.core.activity.DeviceContextSyncManager
import com.companion.space.core.network.GatewayImageAuthInterceptor
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import com.companion.space.core.security.CrashReportStore
import com.companion.space.core.signals.SystemContextSignalManager
import com.companion.space.core.sync.OfflineOutboxDrainer
import com.companion.space.core.sync.OfflineOutboxSyncWorker
import com.companion.space.core.travel.TravelCompanionCoordinator
import com.companion.space.data.repository.AuthRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class CompanionSpaceApp : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var authRepository: AuthRepository
    @Inject lateinit var notificationManager: LiveUpdateNotificationManager
    @Inject lateinit var deviceContextSyncManager: DeviceContextSyncManager
    @Inject lateinit var systemContextSignalManager: SystemContextSignalManager
    @Inject lateinit var travelCompanionCoordinator: TravelCompanionCoordinator
    @Inject lateinit var offlineOutboxDrainer: OfflineOutboxDrainer

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun newImageLoader(): ImageLoader {
        val imageClient = okHttpClient.newBuilder()
            .addNetworkInterceptor(
                GatewayImageAuthInterceptor(
                    gatewayBaseUrlProvider = {
                        authRepository.authState.value.baseUrl.ifBlank {
                            runCatching { runBlocking { authRepository.getGatewayBaseUrl() } }.getOrDefault("")
                        }
                    },
                    bearerTokenProvider = {
                        runCatching { runBlocking { authRepository.getActiveSessionToken() } }.getOrNull()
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
        deviceContextSyncManager.startMonitoring()
        systemContextSignalManager.startMonitoring()
        travelCompanionCoordinator.registerOutboxEnqueuedCallback {
            OfflineOutboxSyncWorker.enqueue(this)
        }
        travelCompanionCoordinator.startMonitoring()
        appScope.launch {
            if (runCatching { offlineOutboxDrainer.hasPendingWork() }.getOrDefault(false)) {
                OfflineOutboxSyncWorker.enqueue(this@CompanionSpaceApp)
            }
        }
        cleanupStaleAudioCache()
    }

    private fun cleanupStaleAudioCache() {
        appScope.launch {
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
    }
}
