package com.companion.space.core.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.companion.space.R
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.location.LocationShareService
import com.companion.space.core.model.LiveUpdatesController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class LiveUpdateTrackerIconKind {
    TRAVEL_PLANE,
    WATCH_MEDIA,
    DEFAULT_COMPANION,
}

data class LiveUpdateSegmentSpec(
    val id: Int,
    val label: String,
    val length: Int,
    val color: Int,
)

data class LiveUpdatePointSpec(
    val id: Int,
    val label: String,
    val position: Int,
    val color: Int,
)

data class LiveUpdateProgressSpec(
    val progress: Int,
    val totalLength: Int,
    val isIndeterminate: Boolean,
    val styledByProgress: Boolean,
    val segments: List<LiveUpdateSegmentSpec>,
    val points: List<LiveUpdatePointSpec>,
    val activeStageLabel: String,
    val shortCriticalText: String,
    val trackerIconKind: LiveUpdateTrackerIconKind,
)

/**
 * Pure JVM-testable planner computing multi-segment Android 16/17 [Notification.ProgressStyle]
 * layouts (Editorial Botanical Sage / Warm Amber / Emerald segments + milestone points).
 */
object LiveUpdateProgressPlanner {
    const val SEGMENT_COLOR_SAGE: Int = 0xFF2D6A4F.toInt()
    const val SEGMENT_COLOR_AMBER: Int = 0xFFB67B3E.toInt()
    const val SEGMENT_COLOR_EMERALD: Int = 0xFF40916C.toInt()
    const val POINT_COLOR_MILESTONE: Int = 0xFFD99B52.toInt()

    const val STAGE_PRE_FLIGHT = "前往机场"
    const val STAGE_IN_FLIGHT = "飞行中"
    const val STAGE_ARRIVING = "抵达目的地"

    fun plan(
        categoryTag: String,
        title: String,
        progressPercent: Int?,
        stageHint: String? = null,
        explicitShortCriticalText: String? = null,
    ): LiveUpdateProgressSpec {
        val tag = categoryTag.trim().lowercase()
        val hint = stageHint?.trim()?.lowercase().orEmpty()
        return when (tag) {
            "travel" -> planTravel(
                title = title,
                progressPercent = progressPercent,
                stageHint = hint,
                explicitShortCriticalText = explicitShortCriticalText,
            )

            "watch" -> planWatch(
                title = title,
                progressPercent = progressPercent,
                explicitShortCriticalText = explicitShortCriticalText,
            )

            else -> planOngoingCompanion(
                title = title,
                progressPercent = progressPercent,
                stageHint = hint,
                explicitShortCriticalText = explicitShortCriticalText,
            )
        }
    }

    private fun planTravel(
        title: String,
        progressPercent: Int?,
        stageHint: String,
        explicitShortCriticalText: String?,
    ): LiveUpdateProgressSpec {
        val flight = stageHint in setOf("airport", "in_flight", "landed")
        val arrived = stageHint == "arrived" || stageHint == "landed"
        val resolvedProgress = if (arrived) 100 else progressPercent?.coerceIn(0, 99) ?: 0
        val segments = listOf(
            LiveUpdateSegmentSpec(
                id = 1,
                label = if (flight) STAGE_PRE_FLIGHT else "出发",
                length = 25,
                color = SEGMENT_COLOR_SAGE,
            ),
            LiveUpdateSegmentSpec(
                id = 2,
                label = if (flight) STAGE_IN_FLIGHT else "途中",
                length = 55,
                color = SEGMENT_COLOR_AMBER,
            ),
            LiveUpdateSegmentSpec(
                id = 3,
                label = STAGE_ARRIVING,
                length = 20,
                color = SEGMENT_COLOR_EMERALD,
            ),
        )
        val points = listOf(
            LiveUpdatePointSpec(
                id = 101,
                label = "启程",
                position = 25,
                color = POINT_COLOR_MILESTONE,
            ),
            LiveUpdatePointSpec(
                id = 102,
                label = if (flight) "降落" else "抵达",
                position = 80,
                color = POINT_COLOR_MILESTONE,
            ),
        )
        val stageLabel = when (stageHint) {
            "arrived", "landed" -> STAGE_ARRIVING
            "in_flight" -> STAGE_IN_FLIGHT
            "airport" -> STAGE_PRE_FLIGHT
            "planned" -> "待出发"
            "departed" -> "已出发"
            "commuting" -> "通勤中"
            else -> "旅途动态"
        }
        val critical = explicitShortCriticalText?.trim()?.takeIf { it.isNotBlank() }?.take(12)
            ?: if (progressPercent == null) stageLabel else "$stageLabel $resolvedProgress%".take(12)

        return LiveUpdateProgressSpec(
            progress = resolvedProgress,
            totalLength = segments.sumOf { it.length },
            isIndeterminate = false,
            styledByProgress = true,
            segments = segments,
            points = points,
            activeStageLabel = stageLabel,
            shortCriticalText = critical.ifBlank { title.take(12) },
            trackerIconKind = if (flight) LiveUpdateTrackerIconKind.TRAVEL_PLANE else LiveUpdateTrackerIconKind.DEFAULT_COMPANION,
        )
    }

    private fun planWatch(
        title: String,
        progressPercent: Int?,
        explicitShortCriticalText: String?,
    ): LiveUpdateProgressSpec {
        val segments = listOf(
            LiveUpdateSegmentSpec(
                id = 1,
                label = "同步观影",
                length = 80,
                color = SEGMENT_COLOR_SAGE,
            ),
            LiveUpdateSegmentSpec(
                id = 2,
                label = "尾声彩蛋",
                length = 20,
                color = SEGMENT_COLOR_AMBER,
            ),
        )
        val points = listOf(
            LiveUpdatePointSpec(
                id = 201,
                label = "尾声",
                position = 80,
                color = POINT_COLOR_MILESTONE,
            ),
        )
        val clamped = progressPercent?.coerceIn(0, 100)
        val critical = explicitShortCriticalText?.trim()?.takeIf { it.isNotBlank() }?.take(12)
            ?: if (clamped != null) "一起看 ${clamped}%" else title.take(12)
        return LiveUpdateProgressSpec(
            progress = clamped ?: 0,
            totalLength = segments.sumOf { it.length },
            isIndeterminate = clamped == null,
            styledByProgress = true,
            segments = segments,
            points = points,
            activeStageLabel = if (clamped != null && clamped >= 80) "尾声彩蛋" else "同步观影",
            shortCriticalText = critical,
            trackerIconKind = LiveUpdateTrackerIconKind.WATCH_MEDIA,
        )
    }

    private fun planOngoingCompanion(
        title: String,
        progressPercent: Int?,
        stageHint: String,
        explicitShortCriticalText: String?,
    ): LiveUpdateProgressSpec {
        val segments = listOf(
            LiveUpdateSegmentSpec(
                id = 1,
                label = stageHint.ifBlank { "陪伴连线中" },
                length = 100,
                color = SEGMENT_COLOR_SAGE,
            ),
        )
        val clamped = progressPercent?.coerceIn(0, 100)
        val critical = explicitShortCriticalText?.trim()?.takeIf { it.isNotBlank() }?.take(12)
            ?: title.take(12)
        return LiveUpdateProgressSpec(
            progress = clamped ?: 0,
            totalLength = 100,
            isIndeterminate = clamped == null,
            styledByProgress = true,
            segments = segments,
            points = emptyList(),
            activeStageLabel = stageHint.ifBlank { "实时陪伴" },
            shortCriticalText = critical,
            trackerIconKind = LiveUpdateTrackerIconKind.DEFAULT_COMPANION,
        )
    }
}

/**
 * Manages notification channels and genuine Android 16/17 Live Updates
 * (`Notification.ProgressStyle` with multi-segment journey bars, milestone `Point`s,
 * tracker icons, `setStyledByProgress(true)`, and `hasPromotableCharacteristics()` verification),
 * with clean enhanced `NotificationCompat.Builder` fallback on API < 36.
 * Syncs `smallIcon`, `largeIcon`, and `color` dynamically with the active [AppIconManager] preset.
 * ZERO "Bot" strings anywhere.
 */
@Singleton
class LiveUpdateNotificationManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appIconManager: AppIconManager,
) : LiveUpdatesController {

    internal data class ActiveLiveUpdatePayload(
        val id: Int,
        val title: String,
        val subtitle: String,
        val progressPercent: Int?,
        val categoryTag: String,
        val stageHint: String? = null,
        val shortCriticalText: String? = null,
    )

    private val activeNotifications = ConcurrentHashMap<Int, ActiveLiveUpdatePayload>()
    private var currentPairing = ""
    private var updatesEnabled = false

    @Synchronized
    override fun updateLiveUpdatePolicy(pairingId: String, enabled: Boolean) {
        if (currentPairing != pairingId || !enabled) {
            activeNotifications.keys.toList().forEach(::cancelLiveUpdate)
        }
        currentPairing = pairingId
        updatesEnabled = enabled
    }

    private val systemNotificationManager: NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    @Volatile
    var lastPromotableCharacteristicsVerified: Boolean? = null
        private set

    override fun ensureChannels() {
        val manager = systemNotificationManager ?: return
        val channels = listOf(
            NotificationChannel(
                CHANNEL_LOCATION,
                "位置陪伴服务",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持自适应低功耗位置守护与到家提醒"
                setShowBadge(false)
            },
            NotificationChannel(
                CHANNEL_LIVE_UPDATES,
                "实时陪伴胶囊",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "通话、一起看与出行旅途实时状态胶囊"
                setShowBadge(false)
            },
            NotificationChannel(
                CHANNEL_TOGETHER_MEDIA,
                "息屏通话与后台伴听",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持语音通话与一起听剧在锁屏或切换应用期间持续运行，挂断即自动关闭"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
            NotificationChannel(
                CHANNEL_GENERAL,
                "陪伴空间提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "此刻分享、跨端接力与重要状态提醒"
            },
        )
        runCatching { manager.createNotificationChannels(channels) }
    }

    override fun showActiveLiveUpdate(
        id: Int,
        title: String,
        subtitle: String,
        progressPercent: Int?,
        categoryTag: String,
    ) {
        showSegmentedLiveUpdate(
            id = id,
            title = title,
            subtitle = subtitle,
            progressPercent = progressPercent,
            categoryTag = categoryTag,
            stageHint = null,
            shortCriticalText = null,
        )
    }

    @Synchronized
    override fun showSegmentedLiveUpdate(
        id: Int,
        title: String,
        subtitle: String,
        progressPercent: Int?,
        categoryTag: String,
        stageHint: String?,
        shortCriticalText: String?,
    ) {
        val payload = ActiveLiveUpdatePayload(
            id = id,
            title = title,
            subtitle = subtitle,
            progressPercent = progressPercent,
            categoryTag = categoryTag,
            stageHint = stageHint,
            shortCriticalText = shortCriticalText,
        )
        if (!updatesEnabled || !hasNotificationPermission()) {
            cancelLiveUpdate(id)
            return
        }
        if (activeNotifications[id] == payload) return
        ensureChannels()

        val notification = buildLiveUpdateNotification(payload)
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
            activeNotifications[id] = payload
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore safely
        } catch (_: Throwable) {
            // Ignore transient NotificationManager IPC failures
        }
    }

    internal fun buildLiveUpdateNotification(payload: ActiveLiveUpdatePayload): Notification {
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(context.packageName, "com.companion.space.MainActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("live_update_tag", payload.categoryTag)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            payload.id,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val spec = LiveUpdateProgressPlanner.plan(
            categoryTag = payload.categoryTag,
            title = payload.title,
            progressPercent = payload.progressPercent,
            stageHint = payload.stageHint,
            explicitShortCriticalText = payload.shortCriticalText,
        )

        val largeBitmap = runCatching {
            appIconManager.loadActiveNotificationBitmap(AppIconManager.DEFAULT_NOTIFICATION_ICON_SIZE_PX)
        }.getOrNull()

        return if (Build.VERSION.SDK_INT >= 36 && (payload.categoryTag != "travel" || payload.progressPercent != null)) {
            buildApi36ProgressStyleNotification(
                payload = payload,
                spec = spec,
                contentIntent = contentIntent,
                largeBitmap = largeBitmap,
            )
        } else {
            buildCompatFallbackNotification(
                payload = payload,
                spec = spec,
                contentIntent = contentIntent,
                largeBitmap = largeBitmap,
            )
        }
    }

    @RequiresApi(36)
    internal fun buildApi36ProgressStyleNotification(
        payload: ActiveLiveUpdatePayload,
        spec: LiveUpdateProgressSpec,
        contentIntent: PendingIntent,
        largeBitmap: Bitmap?,
    ): Notification {
        val extras = Bundle().apply {
            putString(EXTRA_CATEGORY_TAG, payload.categoryTag)
            putString(EXTRA_STAGE_LABEL, spec.activeStageLabel)
            putInt(EXTRA_SEGMENT_COUNT, spec.segments.size)
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
            putCharSequence(EXTRA_SHORT_CRITICAL_TEXT, spec.shortCriticalText)
        }

        val progressStyle = Notification.ProgressStyle().apply {
            setStyledByProgress(spec.styledByProgress)
            setProgressSegments(
                spec.segments.map { seg ->
                    Notification.ProgressStyle.Segment(seg.length)
                        .setId(seg.id)
                        .setColor(seg.color)
                },
            )
            if (spec.points.isNotEmpty()) {
                setProgressPoints(
                    spec.points.map { pt ->
                        Notification.ProgressStyle.Point(pt.position)
                            .setId(pt.id)
                            .setColor(pt.color)
                    },
                )
            }
            if (spec.isIndeterminate) {
                setProgressIndeterminate(true)
            } else {
                setProgress(spec.progress)
            }
            runCatching {
                setProgressTrackerIcon(
                    Icon.createWithResource(context, resolveTrackerIconRes(spec.trackerIconKind)),
                )
            }
        }

        val builder = Notification.Builder(context, CHANNEL_LIVE_UPDATES)
            .setSmallIcon(appIconManager.activeSmallNotificationIconRes())
            .setColor(appIconManager.activePresetAccentColor())
            .setContentTitle(payload.title)
            .setContentText(payload.subtitle)
            .setSubText(spec.activeStageLabel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(contentIntent)
            .setShortCriticalText(spec.shortCriticalText)
            .setStyle(progressStyle)
            .addExtras(extras)

        if (largeBitmap != null) {
            builder.setLargeIcon(largeBitmap)
        }

        val notification = builder.build()
        lastPromotableCharacteristicsVerified = verifyPromotableCharacteristics(notification)
        return notification
    }

    internal fun buildCompatFallbackNotification(
        payload: ActiveLiveUpdatePayload,
        spec: LiveUpdateProgressSpec,
        contentIntent: PendingIntent,
        largeBitmap: Bitmap?,
    ): Notification {
        val extras = Bundle().apply {
            putString(EXTRA_CATEGORY_TAG, payload.categoryTag)
            putString(EXTRA_STAGE_LABEL, spec.activeStageLabel)
            putInt(EXTRA_SEGMENT_COUNT, spec.segments.size)
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_LIVE_UPDATES)
            .setSmallIcon(appIconManager.activeSmallNotificationIconRes())
            .setColor(appIconManager.activePresetAccentColor())
            .setContentTitle(payload.title)
            .setContentText(payload.subtitle)
            .setSubText(spec.activeStageLabel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(contentIntent)
            .addExtras(extras)

        if (largeBitmap != null) {
            builder.setLargeIcon(largeBitmap)
        }
        if (payload.progressPercent != null) {
            builder.setProgress(100, spec.progress, false)
        }
        return builder.build()
    }

    internal fun verifyPromotableCharacteristics(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return runCatching { notification.hasPromotableCharacteristics() }.getOrDefault(false)
    }

    private fun resolveTrackerIconRes(kind: LiveUpdateTrackerIconKind): Int = when (kind) {
        LiveUpdateTrackerIconKind.TRAVEL_PLANE -> R.drawable.ic_notif_travel_plane
        LiveUpdateTrackerIconKind.WATCH_MEDIA -> R.drawable.ic_notif_music_note
        LiveUpdateTrackerIconKind.DEFAULT_COMPANION -> appIconManager.activeSmallNotificationIconRes()
    }

    @Synchronized
    override fun cancelLiveUpdate(id: Int) {
        activeNotifications.remove(id)
        runCatching {
            NotificationManagerCompat.from(context).cancel(id)
        }
    }

    /**
     * Immediately re-posts all currently active Live Update notifications and notifies
     * [LocationShareService] (if running) so notification shade avatars, accent tint, and
     * status bar monochrome smallIcons reflect the newly selected icon preset right away!
     */
    @Synchronized
    override fun refreshActiveNotifications() {
        LocationShareService.refreshNotificationIconSafely(context)
        if (!updatesEnabled || !hasNotificationPermission()) {
            activeNotifications.keys.toList().forEach(::cancelLiveUpdate)
            return
        }
        ensureChannels()
        activeNotifications.values.forEach { payload ->
            val refreshed = buildLiveUpdateNotification(payload)
            try {
                NotificationManagerCompat.from(context).notify(payload.id, refreshed)
            } catch (_: SecurityException) {
                // Permission revoked concurrently; ignore safely
            } catch (_: Throwable) {
                // Ignore transient NotificationManager IPC failures
            }
        }
    }

    override fun isPromotedNotificationSupported(): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val manager = systemNotificationManager ?: return false
        return runCatching {
            val method = NotificationManager::class.java.getMethod("canPostPromotedNotifications")
            (method.invoke(manager) as? Boolean) ?: true
        }.getOrDefault(true)
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val CHANNEL_LOCATION = "companion_location_service"
        const val CHANNEL_LIVE_UPDATES = "companion_live_updates"
        const val CHANNEL_TOGETHER_MEDIA = "companion_together_media"
        const val CHANNEL_GENERAL = "companion_general"

        const val EXTRA_CATEGORY_TAG = "companion_category_tag"
        const val EXTRA_STAGE_LABEL = "companion_progress_stage"
        const val EXTRA_SEGMENT_COUNT = "companion_progress_segments_count"

        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    }
}
