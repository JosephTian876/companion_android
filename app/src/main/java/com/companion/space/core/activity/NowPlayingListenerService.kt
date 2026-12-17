package com.companion.space.core.activity

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.signals.LifeCardRuleRegistry
import com.companion.space.core.signals.LifeSignalPipeline
import com.companion.space.core.signals.RawNotificationInput
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Opt-in Media Metadata (`nowPlayingEnabled`) + Declarative Life-Card Signal (`lifeSignalsEnabled`)
 * Listener Service.
 *
 * Dual-channel media detection:
 * 1. `MediaSessionManager.getActiveSessions(componentName)` + `OnActiveSessionsChangedListener`
 *    + live `MediaController.Callback` (`onMetadataChanged` / `onPlaybackStateChanged`)
 * 2. Fallback scan of active media notifications (`Notification.EXTRA_MEDIA_SESSION` token only)
 *
 * Opt-in life-card signal channel:
 * - Strictly O(1) gated by `settings.lifeSignalsEnabled` AND user-selected categories / custom packages.
 * - When `lifeSignalsEnabled == false`, ZERO notification text extras are ever read.
 * - Honors the user's real `settings.activityPrivacyMode` (never hardcodes `privacyMode = true`).
 * - Zero hidden-API `RemoteViews.mActions` reflection, zero `RemoteViews.apply()`, zero AccessibilityService.
 */
@AndroidEntryPoint
class NowPlayingListenerService : NotificationListenerService() {

    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var lifeSignalPipeline: LifeSignalPipeline

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbackLock = Any()
    private val trackedControllers = mutableListOf<Pair<MediaController, MediaController.Callback>>()
    private val activeSessionsListenerRegistered = AtomicBoolean(false)
    private val appLabelCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var optInEnabled: Boolean = false

    @Volatile
    private var latestSettings: PrivacySettings = PrivacySettings()

    private val componentName: ComponentName by lazy {
        ComponentName(this, NowPlayingListenerService::class.java)
    }

    private val activeSessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        if (!optInEnabled) {
            unregisterControllerCallbacks()
            _nowPlaying.value = null
            return@OnActiveSessionsChangedListener
        }
        val list = controllers.orEmpty()
        attachControllerCallbacks(list)
        publishFromControllersOrNotifications(list)
    }

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            privacySettingsStore.settings.collect { settings ->
                val privacyModeChanged = latestSettings.activityPrivacyMode != settings.activityPrivacyMode
                lifeSignalPipeline.onSettingsChanged(latestSettings, settings)
                latestSettings = settings
                optInEnabled = settings.nowPlayingEnabled
                if (!optInEnabled) {
                    unregisterActiveSessionsListener()
                    unregisterControllerCallbacks()
                    _nowPlaying.value = null
                } else {
                    registerActiveSessionsListener()
                    if (privacyModeChanged || _nowPlaying.value == null) {
                        refreshFromActiveMediaSessions()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        connected.value = false
        mainHandler.removeCallbacksAndMessages(null)
        unregisterActiveSessionsListener()
        unregisterControllerCallbacks()
        serviceScope.cancel()
        _nowPlaying.value = null
        super.onDestroy()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected.value = true
        if (optInEnabled) {
            registerActiveSessionsListener()
            refreshFromActiveMediaSessions()
        } else {
            _nowPlaying.value = null
        }
    }

    override fun onListenerDisconnected() {
        connected.value = false
        unregisterActiveSessionsListener()
        unregisterControllerCallbacks()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (optInEnabled) {
            val extracted = extractMediaMetadataOnly(sbn)
            if (extracted != null) {
                _nowPlaying.value = extracted
            }
        }
        // O(1) gatekeeper BEFORE touching any notification extras!
        val settings = latestSettings
        if (settings.lifeSignalsEnabled) {
            val pkg = sbn.packageName.orEmpty()
            if (LifeCardRuleRegistry.isPackageAllowed(pkg, settings)) {
                val header = RawNotificationInput.header(sbn)
                val known = LifeCardRuleRegistry.classifyPackageCategory(pkg)
                val category = known?.takeIf { it.isSensitiveOptIn }
                    ?: LifeCardRuleRegistry.classifyFromAndroidNotificationMetadata(header) ?: known
                val custom = settings.lifeSignalCustomPackages.any { it.equals(pkg, ignoreCase = true) }
                if (category?.isSensitiveOptIn == true &&
                    (!custom || category.wireKey !in settings.lifeSignalEnabledCategories)
                ) return
                val input = if (category == null || category.isSensitiveOptIn) header
                    else RawNotificationInput.fromStatusBarNotification(sbn, resolveInstalledAppLabel(pkg))
                lifeSignalPipeline.submitNotificationAsync(input, settings)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val settings = latestSettings
        if (settings.lifeSignalsEnabled && sbn != null) {
            val notifKey = sbn.key.orEmpty().ifBlank { "${sbn.packageName}:${sbn.id}" }
            lifeSignalPipeline.submitRemovalAsync(notifKey, settings)
        }
        if (!optInEnabled) {
            _nowPlaying.value = null
            return
        }
        val current = _nowPlaying.value ?: return
        val removedPkg = sbn?.packageName ?: return
        val rawLabel = resolveInstalledAppLabel(removedPkg)
        val classified = classifyPackageForNowPlaying(
            packageName = removedPkg,
            rawAppLabel = rawLabel,
            activityPrivacyMode = settings.activityPrivacyMode,
        )
        if (current.app == classified.appLabel || current.app == removedPkg || current.app == rawLabel) {
            refreshFromActiveMediaSessions()
        }
    }

    private fun registerActiveSessionsListener() {
        if (activeSessionsListenerRegistered.get()) return
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        mainHandler.post {
            if (!optInEnabled || !activeSessionsListenerRegistered.compareAndSet(false, true)) return@post
            val registered = runCatching {
                msm.addOnActiveSessionsChangedListener(activeSessionsChangedListener, componentName, mainHandler)
                true
            }.getOrDefault(false)
            if (!registered) {
                activeSessionsListenerRegistered.set(false)
            }
        }
    }

    private fun unregisterActiveSessionsListener() {
        if (!activeSessionsListenerRegistered.compareAndSet(true, false)) return
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        runCatching { msm.removeOnActiveSessionsChangedListener(activeSessionsChangedListener) }
    }

    private fun attachControllerCallbacks(controllers: List<MediaController>) {
        synchronized(callbackLock) {
            trackedControllers.forEach { (ctrl, cb) ->
                runCatching { ctrl.unregisterCallback(cb) }
            }
            trackedControllers.clear()
            controllers.take(6).forEach { controller ->
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        if (optInEnabled) serviceScope.launch { refreshFromActiveMediaSessions() }
                    }

                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        if (optInEnabled) serviceScope.launch { refreshFromActiveMediaSessions() }
                    }

                    override fun onSessionDestroyed() {
                        if (optInEnabled) serviceScope.launch { refreshFromActiveMediaSessions() }
                    }
                }
                val ok = runCatching {
                    controller.registerCallback(cb, mainHandler)
                    true
                }.getOrDefault(false)
                if (ok) {
                    trackedControllers += controller to cb
                }
            }
        }
    }

    private fun unregisterControllerCallbacks() {
        synchronized(callbackLock) {
            trackedControllers.forEach { (ctrl, cb) ->
                runCatching { ctrl.unregisterCallback(cb) }
            }
            trackedControllers.clear()
        }
    }

    private fun refreshFromActiveMediaSessions() {
        if (!optInEnabled) {
            _nowPlaying.value = null
            return
        }
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        val activeControllers = runCatching {
            msm?.getActiveSessions(componentName)
        }.getOrNull().orEmpty()
        if (activeControllers.isNotEmpty()) {
            attachControllerCallbacks(activeControllers)
        }
        publishFromControllersOrNotifications(activeControllers)
    }

    private fun publishFromControllersOrNotifications(controllers: List<MediaController>) {
        val candidates = controllers.mapNotNull { extractFromController(it) }
        val preferred = candidates.firstOrNull { it.isPlaying } ?: candidates.firstOrNull()
        if (preferred != null) {
            _nowPlaying.value = preferred
            return
        }
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        val found = active.firstNotNullOfOrNull { sbn -> extractMediaMetadataOnly(sbn) }
        _nowPlaying.value = found
    }

    private fun extractFromController(controller: MediaController): NowPlayingInfo? {
        val metadata = controller.metadata ?: return null
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?.trim()
            ?.take(100)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val artist = (
            metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            )?.trim()?.take(80).orEmpty()
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
            ?.trim()
            ?.take(80)
            .orEmpty()

        val playbackState = controller.playbackState?.state
        val isPlaying = playbackState == PlaybackState.STATE_PLAYING ||
            playbackState == PlaybackState.STATE_BUFFERING

        val pkg = controller.packageName.orEmpty()
        val rawLabel = resolveInstalledAppLabel(pkg)
        val appName = resolveNowPlayingAppLabel(
            packageName = pkg,
            rawAppLabel = rawLabel,
            activityPrivacyMode = latestSettings.activityPrivacyMode,
        )

        return NowPlayingInfo(
            title = title,
            artist = artist,
            album = album,
            app = appName,
            isPlaying = isPlaying,
        )
    }

    private fun resolveInstalledAppLabel(packageName: String): String {
        if (packageName.isBlank()) return ""
        appLabelCache[packageName]?.let { return it }
        val resolved = runCatching {
            val appInfo = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(appInfo)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        if (appLabelCache.size >= MAX_APP_LABEL_CACHE_SIZE) {
            appLabelCache.clear()
        }
        appLabelCache[packageName] = resolved
        return resolved
    }

    /**
     * Strictly reads ONLY MediaSession token metadata. Returns null for ALL non-media notifications
     * without ever inspecting notification text/content fields.
     */
    private fun extractMediaMetadataOnly(sbn: StatusBarNotification): NowPlayingInfo? {
        val notification = sbn.notification ?: return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val category = notification.category
        if (category != null && category != Notification.CATEGORY_TRANSPORT && category in NON_MEDIA_NOTIFICATION_CATEGORIES) {
            return null
        }
        val extras = notification.extras ?: return null
        if (category != Notification.CATEGORY_TRANSPORT && !extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) {
            return null
        }
        val token: MediaSession.Token = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        } ?: return null

        val controller = runCatching { MediaController(this, token) }.getOrNull() ?: return null
        return extractFromController(controller)
    }

    companion object {
        private const val MAX_APP_LABEL_CACHE_SIZE = 256
        private val NON_MEDIA_NOTIFICATION_CATEGORIES = setOf(
            Notification.CATEGORY_MESSAGE,
            Notification.CATEGORY_EMAIL,
            Notification.CATEGORY_ALARM,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_STATUS,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_PROMO,
            Notification.CATEGORY_SOCIAL,
            Notification.CATEGORY_RECOMMENDATION,
            Notification.CATEGORY_REMINDER,
            Notification.CATEGORY_EVENT,
        )
        private val connected = MutableStateFlow(false)
        val listenerConnected: StateFlow<Boolean> = connected.asStateFlow()
        private val _nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)
        val nowPlaying: StateFlow<NowPlayingInfo?> = _nowPlaying.asStateFlow()

        fun clearNowPlaying() {
            _nowPlaying.value = null
        }

        @Volatile
        internal var rebindInvokerForTest: ((ComponentName) -> Unit)? = null

        @Volatile
        internal var accessGrantedOverrideForTest: Boolean? = null

        fun classifyPackageForNowPlaying(
            packageName: String,
            rawAppLabel: String = "",
            activityPrivacyMode: Boolean,
        ): ClassifiedAppActivity = AppActivityClassifier.classify(
            packageName = packageName,
            rawAppLabel = rawAppLabel,
            privacyMode = activityPrivacyMode,
        )

        fun resolveNowPlayingAppLabel(
            packageName: String,
            rawAppLabel: String = "",
            activityPrivacyMode: Boolean,
        ): String {
            val classified = classifyPackageForNowPlaying(
                packageName = packageName,
                rawAppLabel = rawAppLabel,
                activityPrivacyMode = activityPrivacyMode,
            )
            return if (classified.isPrivateRedacted) {
                "音乐播放器"
            } else {
                classified.appLabel.take(40)
            }
        }

        fun isNotificationAccessGranted(context: Context): Boolean {
            accessGrantedOverrideForTest?.let { return it }
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            val expected = ComponentName(context, NowPlayingListenerService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
        }

        /**
         * Requests Android's NotificationManager to rebind [NowPlayingListenerService] cleanly on
         * app foreground or device reboot so background kills never leave listeners stuck silent.
         */
        fun requestRebindSafely(context: Context) {
            if (!isNotificationAccessGranted(context)) return
            val cn = ComponentName(context, NowPlayingListenerService::class.java)
            rebindInvokerForTest?.let { invoker ->
                invoker(cn)
                return
            }
            runCatching {
                requestRebind(cn)
            }
        }
    }
}
