package com.companion.space.core.signals

import android.app.Notification
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.companion.space.core.model.LifeSignalCardPayload
import com.companion.space.core.model.LifeSignalCategory

/**
 * 3-tier safe extraction channel classification (ZERO hidden-API reflection, ZERO `RemoteViews.apply()`).
 */
enum class ExtractionTier(
    val wireValue: String,
    val badgeLabel: String,
) {
    TIER1_A16_PROGRESS("tier1_a16_progress", "T1 · A16 实况进度"),
    TIER2_HYPEROS_FOCUS("tier2_hyperos_focus", "T2 · HyperOS 焦点 JSON"),
    TIER2_VIVO_SUPERX("tier2_vivo_superx", "T2 · vivo 原子岛"),
    TIER3_STANDARD_EXTRAS("tier3_standard_extras", "T3 · 标准 Extras"),
    REMOTE_VIEWS_FALLBACK("remote_views_fallback", "RemoteViews 里程碑兜底"),
}

/**
 * Pure Kotlin snapshot of public [Notification.extras] fields for off-main-thread processing & JVM testing.
 */
data class RawNotificationInput(
    val notificationKey: String,
    val packageName: String,
    val appLabel: String = "",
    val isOngoing: Boolean = false,
    val postTimeMs: Long = System.currentTimeMillis(),
    val category: String? = null,
    val channelId: String? = null,
    val channelName: String? = null,
    val templateName: String? = null,
    val isMessagingStyle: Boolean = false,
    val title: String = "",
    val text: String = "",
    val bigText: String = "",
    val subText: String = "",
    val infoText: String = "",
    val summaryText: String = "",
    val textLines: List<String> = emptyList(),
    val shortCriticalText: String = "",
    val progress: Int? = null,
    val progressMax: Int? = null,
    val progressIndeterminate: Boolean = false,
    val hasProgressSegments: Boolean = false,
    val progressSegmentsCount: Int = 0,
    val showChronometer: Boolean = false,
    val chronometerCountDown: Boolean = false,
    val whenMs: Long = 0L,
    val miuiFocusParamJson: String? = null,
    val miuiFocusCustomJson: String? = null,
    val vivoSuperXExtras: Map<String, String> = emptyMap(),
    val detectedExtrasKeys: List<String> = emptyList(),
    val hasCustomRemoteViews: Boolean = false,
) {
    companion object {
        const val KEY_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
        const val KEY_PROGRESS_SEGMENTS = "android.progressSegments"
        const val KEY_PROGRESS_POINTS = "android.progressPoints"
        const val KEY_MIUI_FOCUS_PARAM = "miui.focus.param"
        const val KEY_MIUI_FOCUS_CUSTOM = "miui.focus.param.custom"
        const val PREFIX_VIVO_SUPERX = "notification.superx."
        private const val MAX_JSON_EXTRA_CHARS = 16_384

        /**
         * Reads ONLY public `Notification.extras` fields.
         * NEVER reflects `RemoteViews.mActions` and NEVER calls `RemoteViews.apply()`.
         */
        fun header(sbn: StatusBarNotification): RawNotificationInput {
            val notification = sbn.notification
            val extras = notification.extras
            val template = extras?.getString(Notification.EXTRA_TEMPLATE)
            return RawNotificationInput(
                notificationKey = sbn.key.orEmpty().ifBlank { sbn.packageName + ":" + sbn.id },
                packageName = sbn.packageName.orEmpty(),
                postTimeMs = sbn.postTime,
                category = notification.category,
                channelId = notification.channelId,
                templateName = template,
                isMessagingStyle = template?.endsWith("MessagingStyle") == true ||
                    extras?.containsKey(Notification.EXTRA_MESSAGES) == true,
                isOngoing = sbn.isOngoing,
            )
        }

        fun fromStatusBarNotification(
            sbn: StatusBarNotification,
            appLabel: String = "",
        ): RawNotificationInput {
            val notification = sbn.notification
            val extras = notification?.extras ?: Bundle.EMPTY
            val keys = runCatching { extras.keySet().take(64).sorted() }.getOrDefault(emptyList())

            fun readCharSeq(key: String): String =
                runCatching { extras.getCharSequence(key)?.take(2048)?.toString()?.trim().orEmpty() }
                    .getOrDefault("")

            fun readStringCapped(key: String): String? =
                runCatching {
                    extras.getString(key)?.take(MAX_JSON_EXTRA_CHARS)?.takeIf { it.isNotBlank() }
                }.getOrNull()

            val lines = runCatching {
                extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                    ?.take(12)
                    ?.mapNotNull { it?.take(512)?.toString()?.trim()?.takeIf { s -> s.isNotBlank() } }
                    .orEmpty()
            }.getOrDefault(emptyList())

            val shortCritical = runCatching {
                if (Build.VERSION.SDK_INT >= 36) {
                    notification?.shortCriticalText?.toString()?.trim().orEmpty()
                } else {
                    ""
                }
            }.getOrDefault("").ifBlank { readCharSeq(KEY_SHORT_CRITICAL_TEXT) }

            val progressMax = if (extras.containsKey(Notification.EXTRA_PROGRESS_MAX)) {
                extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0).takeIf { it > 0 }
            } else {
                null
            }
            val progress = if (extras.containsKey(Notification.EXTRA_PROGRESS)) {
                extras.getInt(Notification.EXTRA_PROGRESS, -1).takeIf { it >= 0 }
            } else {
                null
            }
            val progressIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)

            val hasSegmentsKey = keys.any {
                it == KEY_PROGRESS_SEGMENTS || it == KEY_PROGRESS_POINTS
            }
            val segmentsCount = if (hasSegmentsKey) {
                runCatching {
                    @Suppress("DEPRECATION")
                    val raw = extras.get(KEY_PROGRESS_SEGMENTS)
                    when (raw) {
                        is Collection<*> -> raw.size
                        is Array<*> -> raw.size
                        else -> if (raw != null) 1 else 0
                    }
                }.getOrDefault(1)
            } else {
                0
            }

            val superXMap = buildMap {
                keys.filter { it.startsWith(PREFIX_VIVO_SUPERX, ignoreCase = true) }.take(8).forEach { k ->
                    val v = runCatching {
                        @Suppress("DEPRECATION")
                        extras.get(k)?.toString()?.trim()?.take(4096)
                    }.getOrNull()
                    if (!v.isNullOrBlank()) {
                        put(k, v)
                    }
                }
            }

            // Strictly boolean presence hint only — NEVER calls RemoteViews.apply() or reflects mActions!
            val hasCustomView = runCatching {
                @Suppress("DEPRECATION")
                notification?.contentView != null || notification?.bigContentView != null
            }.getOrDefault(false)

            val isOngoingFlag = sbn.isOngoing ||
                ((notification?.flags ?: 0) and Notification.FLAG_ONGOING_EVENT) != 0

            val templateName = readStringCapped(Notification.EXTRA_TEMPLATE)
            val isMessagingStyleFlag = templateName?.contains("MessagingStyle", ignoreCase = true) == true ||
                extras.containsKey(Notification.EXTRA_MESSAGES) ||
                notification?.category == Notification.CATEGORY_MESSAGE

            return RawNotificationInput(
                notificationKey = sbn.key.orEmpty().ifBlank { "${sbn.packageName}:${sbn.id}" },
                packageName = sbn.packageName.orEmpty().trim(),
                appLabel = appLabel.trim(),
                isOngoing = isOngoingFlag,
                postTimeMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
                category = notification?.category,
                channelId = runCatching { notification?.channelId }.getOrNull(),
                templateName = templateName,
                isMessagingStyle = isMessagingStyleFlag,
                title = readCharSeq(Notification.EXTRA_TITLE),
                text = readCharSeq(Notification.EXTRA_TEXT),
                bigText = readCharSeq(Notification.EXTRA_BIG_TEXT),
                subText = readCharSeq(Notification.EXTRA_SUB_TEXT),
                infoText = readCharSeq(Notification.EXTRA_INFO_TEXT),
                summaryText = readCharSeq(Notification.EXTRA_SUMMARY_TEXT),
                textLines = lines,
                shortCriticalText = shortCritical,
                progress = progress,
                progressMax = progressMax,
                progressIndeterminate = progressIndeterminate,
                hasProgressSegments = hasSegmentsKey,
                progressSegmentsCount = segmentsCount,
                showChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false),
                chronometerCountDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false),
                whenMs = notification?.`when` ?: 0L,
                miuiFocusParamJson = readStringCapped(KEY_MIUI_FOCUS_PARAM),
                miuiFocusCustomJson = readStringCapped(KEY_MIUI_FOCUS_CUSTOM),
                vivoSuperXExtras = superXMap,
                detectedExtrasKeys = keys,
                hasCustomRemoteViews = hasCustomView,
            )
        }
    }
}

data class TieredExtractedNotification(
    val input: RawNotificationInput,
    val tier: ExtractionTier,
    val primaryTitle: String,
    val primaryText: String,
    val extraLines: List<String> = emptyList(),
    val combinedText: String,
    val businessHint: String = "",
    val progressPercent: Int? = null,
    val shortCriticalText: String = "",
    val chronometerRemainingMinutes: Int? = null,
    val hasCustomRemoteViewsFallback: Boolean = false,
    val detectedExtrasKeys: List<String> = emptyList(),
)

data class ExtractedLifeSignal(
    val cardKey: String,
    val packageName: String,
    val appLabel: String,
    val category: LifeSignalCategory?,
    val categoryWire: String,
    val kind: String,
    val stage: String,
    val isOngoing: Boolean,
    val extractedTier: ExtractionTier,
    val capturedAtMs: Long,
    val etaMinutes: Int? = null,
    val progressPercent: Int? = null,
    val destination: String? = null,
    val trainOrFlightNo: String? = null,
    val carriageSeat: String? = null,
    val gatePlatform: String? = null,
    val pickupCode: String? = null,
    val parcelCode: String? = null,
    val storeOrBrand: String? = null,
    val plateTail: String? = null,
    val movieOrMealSeat: String? = null,
    val delayMinutes: Int? = null,
    val originCity: String? = null,
    val destCity: String? = null,
    val weatherAlertType: String? = null,
    val weatherSeverity: String? = null,
    val summary: String? = null,
    val rawTitle: String = "",
    val rawText: String = "",
    val isTransientCodeCard: Boolean = true,
)

enum class ThrottleDecision(
    val shouldEmit: Boolean,
    val labelZh: String,
) {
    EMIT_NEW(true, "通过上报（新卡片）"),
    EMIT_STAGE_CHANGE(true, "通过上报（阶段跃迁）"),
    EMIT_ETA_DELTA(true, "通过上报（ETA变化≥3分钟）"),
    EMIT_PROGRESS_DELTA(true, "通过上报（进度变化≥15%）"),
    EMIT_INTERVAL_ELAPSED(true, "通过上报（最小间隔已达）"),
    EMIT_REMOVED(true, "卡片已移除（8秒消抖确认）"),
    SUPPRESSED_THROTTLED(false, "已节流（低于上报阈值）"),
    SUPPRESSED_DUPLICATE(false, "已去重（短期相同内容）"),
    SUPPRESSED_DISABLED(false, "已忽略（功能开关未启用）"),
    SUPPRESSED_UNSELECTED_APP(false, "已忽略（未勾选该类目/应用）"),
}

data class ThrottleOutcome(
    val decision: ThrottleDecision,
    val reasonZh: String = decision.labelZh,
) {
    val shouldEmit: Boolean get() = decision.shouldEmit
}

/**
 * In-memory diagnostic entry shown in 「本地通知实验室」 (zero disk writes, clears on close).
 */
data class NotificationLabEntry(
    val id: Long,
    val capturedAtMs: Long,
    val packageName: String,
    val appLabel: String,
    val tier: ExtractionTier,
    val hasCustomRemoteViewsFallback: Boolean,
    val detectedExtrasKeys: List<String>,
    val titleLength: Int,
    val textLength: Int,
    val matchedRuleKind: String,
    val matchedStage: String,
    val detailLevelWire: String,
    val projectedPayload: LifeSignalCardPayload?,
    val projectedJsonPreview: String,
    val throttleOutcome: ThrottleOutcome,
    val isSimulated: Boolean = false,
)
