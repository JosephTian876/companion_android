package com.companion.space.core.signals

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Thread-safe semantic throttle, deduplicator, and 8-second removal debouncer for life-signal cards.
 *
 * Guarantees:
 * - Stage transitions & critical detail updates (new gate/pickup code/delay) emit immediately.
 * - Ongoing 1Hz progress streams (navigation/delivery/ride): require `>= 120s` min interval AND
 *   (`>= 3 min` ETA delta OR `>= 15%` progress delta OR destination change), bounded to `<= 4`
 *   non-stage updates per 10-minute window (600-event 1Hz stress test -> `<= 4` network pushes!).
 * - Removal debounce (`8s`): instant cancel+repost notification refreshes NEVER trigger false
 *   "trip ended / cancelled" events.
 */
class ThrottleCoalescer(
    private val ongoingMinIntervalMs: Long = DEFAULT_ONGOING_MIN_INTERVAL_MS,
    private val etaDeltaThresholdMin: Int = DEFAULT_ETA_DELTA_MIN,
    private val progressDeltaThresholdPct: Int = DEFAULT_PROGRESS_DELTA_PCT,
    private val discreteDedupWindowMs: Long = DEFAULT_DISCRETE_DEDUP_MS,
    private val removalDebounceMs: Long = DEFAULT_REMOVAL_DEBOUNCE_MS,
    private val ongoingWindowMs: Long = DEFAULT_ONGOING_WINDOW_MS,
    private val maxOngoingUpdatesPerWindow: Int = DEFAULT_MAX_ONGOING_PER_WINDOW,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

    private data class EmittedState(
        val cardKey: String,
        val notificationKey: String,
        val stage: String,
        val etaMinutes: Int?,
        val progressPercent: Int?,
        val destination: String?,
        val criticalDetailSignature: String,
        val emittedAtMs: Long,
        val windowEmitTimestamps: ArrayDeque<Long> = ArrayDeque(),
    )

    private val lock = Any()
    private val stateByCardKey = HashMap<String, EmittedState>()
    private val cardKeyByNotificationKey = ConcurrentHashMap<String, String>()
    private val pendingRemovals = ConcurrentHashMap<String, Job>()

    fun evaluate(
        signal: ExtractedLifeSignal,
        notificationKey: String = signal.cardKey,
        nowMs: Long = clockMs(),
        onReplaced: (String) -> Unit = {},
    ): ThrottleOutcome {
        val criticalSig = buildCriticalSignature(signal)
        synchronized(lock) {
            pendingRemovals.remove(notificationKey)?.cancel()
            val oldKey = cardKeyByNotificationKey.put(notificationKey, signal.cardKey)
            if (oldKey != null && oldKey != signal.cardKey && !cardKeyByNotificationKey.containsValue(oldKey)) {
                stateByCardKey.remove(oldKey)
                onReplaced(oldKey)
            }
            val prev = stateByCardKey[signal.cardKey]
            if (prev == null) {
                val timestamps = ArrayDeque<Long>().apply { addLast(nowMs) }
                stateByCardKey[signal.cardKey] = EmittedState(
                    cardKey = signal.cardKey,
                    notificationKey = notificationKey,
                    stage = signal.stage,
                    etaMinutes = signal.etaMinutes,
                    progressPercent = signal.progressPercent,
                    destination = signal.destination,
                    criticalDetailSignature = criticalSig,
                    emittedAtMs = nowMs,
                    windowEmitTimestamps = timestamps,
                )
                return ThrottleOutcome(
                    decision = ThrottleDecision.EMIT_NEW,
                    reasonZh = "通过上报：首次感知 ${signal.kind}/${signal.stage}",
                )
            }

            // Stage transition or critical milestone detail (e.g. gate/pickup code/delay changed) emits immediately
            if (signal.stage != prev.stage) {
                recordEmitLocked(prev, signal, notificationKey, criticalSig, nowMs, countInOngoingWindow = false)
                return ThrottleOutcome(
                    decision = ThrottleDecision.EMIT_STAGE_CHANGE,
                    reasonZh = "通过上报：阶段跃迁 ${prev.stage} → ${signal.stage}",
                )
            }
            if (criticalSig != prev.criticalDetailSignature) {
                recordEmitLocked(prev, signal, notificationKey, criticalSig, nowMs, countInOngoingWindow = false)
                return ThrottleOutcome(
                    decision = ThrottleDecision.EMIT_STAGE_CHANGE,
                    reasonZh = "通过上报：关键行程/取餐详情更新",
                )
            }

            val elapsedMs = (nowMs - prev.emittedAtMs).coerceAtLeast(0L)

            if (signal.isOngoing) {
                if (elapsedMs < ongoingMinIntervalMs) {
                    val waitSec = ((ongoingMinIntervalMs - elapsedMs) / 1000L).coerceAtLeast(1L)
                    return ThrottleOutcome(
                        decision = ThrottleDecision.SUPPRESSED_THROTTLED,
                        reasonZh = "已节流：进行中卡片最小间隔 120 秒（还需 ${waitSec}s）",
                    )
                }

                pruneWindowLocked(prev.windowEmitTimestamps, nowMs)
                if (prev.windowEmitTimestamps.size >= maxOngoingUpdatesPerWindow) {
                    return ThrottleOutcome(
                        decision = ThrottleDecision.SUPPRESSED_THROTTLED,
                        reasonZh = "已节流：10 分钟窗口内已达上限（${maxOngoingUpdatesPerWindow} 次）",
                    )
                }

                if (signal.etaMinutes != null && prev.etaMinutes == null) {
                    recordEmitLocked(prev, signal, notificationKey, criticalSig, nowMs, countInOngoingWindow = true)
                    return ThrottleOutcome(ThrottleDecision.EMIT_ETA_DELTA)
                }
                val etaDelta = if (signal.etaMinutes != null && prev.etaMinutes != null) {
                    abs(signal.etaMinutes - prev.etaMinutes)
                } else {
                    null
                }
                if (etaDelta != null && etaDelta >= etaDeltaThresholdMin) {
                    recordEmitLocked(prev, signal, notificationKey, criticalSig, nowMs, countInOngoingWindow = true)
                    return ThrottleOutcome(
                        decision = ThrottleDecision.EMIT_ETA_DELTA,
                        reasonZh = "通过上报：ETA 变化 ${etaDelta} 分钟（≥${etaDeltaThresholdMin} 分钟阈值）",
                    )
                }

                val progressDelta = if (signal.progressPercent != null && prev.progressPercent != null) {
                    abs(signal.progressPercent - prev.progressPercent)
                } else {
                    null
                }
                if (progressDelta != null && progressDelta >= progressDeltaThresholdPct) {
                    recordEmitLocked(prev, signal, notificationKey, criticalSig, nowMs, countInOngoingWindow = true)
                    return ThrottleOutcome(
                        decision = ThrottleDecision.EMIT_PROGRESS_DELTA,
                        reasonZh = "通过上报：进度变化 ${progressDelta}%（≥${progressDeltaThresholdPct}% 阈值）",
                    )
                }

                if (signal.destination != prev.destination && !signal.destination.isNullOrBlank()) {
                    recordEmitLocked(prev, signal, notificationKey, criticalSig, nowMs, countInOngoingWindow = true)
                    return ThrottleOutcome(
                        decision = ThrottleDecision.EMIT_INTERVAL_ELAPSED,
                        reasonZh = "通过上报：目的地更新且已过节流窗口",
                    )
                }

                val reason = if (etaDelta != null) {
                    "已节流：ETA 变化仅 ${etaDelta} 分钟（<${etaDeltaThresholdMin} 分钟阈值）"
                } else if (progressDelta != null) {
                    "已节流：进度变化仅 ${progressDelta}%（<${progressDeltaThresholdPct}% 阈值）"
                } else {
                    "已节流：内容无显著变化"
                }
                return ThrottleOutcome(
                    decision = ThrottleDecision.SUPPRESSED_THROTTLED,
                    reasonZh = reason,
                )
            } else {
                // Discrete notification deduplication within TTL window
                if (elapsedMs < discreteDedupWindowMs) {
                    return ThrottleOutcome(
                        decision = ThrottleDecision.SUPPRESSED_DUPLICATE,
                        reasonZh = "已去重：短时间内相同节点通知",
                    )
                }
                recordEmitLocked(prev, signal, notificationKey, criticalSig, nowMs, countInOngoingWindow = false)
                return ThrottleOutcome(
                    decision = ThrottleDecision.EMIT_INTERVAL_ELAPSED,
                    reasonZh = "通过上报：去重窗口已过，刷新节点状态",
                )
            }
        }
    }

    /**
     * Schedules an 8-second debounced removal confirmation so transient cancel+repost notification
     * updates NEVER emit false card removal events.
     */
    fun scheduleRemoval(
        notificationKey: String,
        scope: CoroutineScope,
        onConfirmedRemoved: suspend (cardKey: String) -> Unit,
    ): Boolean {
        synchronized(lock) {
            val cardKey = cardKeyByNotificationKey[notificationKey] ?: return false
            pendingRemovals.remove(notificationKey)?.cancel()
            val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                delay(removalDebounceMs)
                val thisJob = checkNotNull(coroutineContext[Job])
                val removed = synchronized(lock) {
                    pendingRemovals.remove(notificationKey, thisJob) &&
                        cardKeyByNotificationKey.remove(notificationKey, cardKey) &&
                        !cardKeyByNotificationKey.containsValue(cardKey) &&
                        stateByCardKey.remove(cardKey) != null
                }
                if (removed) onConfirmedRemoved(cardKey)
            }
            pendingRemovals[notificationKey] = job
            job.start()
            return true
        }
    }

    fun markUnconfirmed(key: String) {
        synchronized(lock) { stateByCardKey.remove(key) }
    }

    fun activeCardCount(): Int = synchronized(lock) { stateByCardKey.size }

    fun clear() {
        synchronized(lock) {
            pendingRemovals.values.forEach { it.cancel() }
            pendingRemovals.clear()
            cardKeyByNotificationKey.clear()
            stateByCardKey.clear()
        }
    }

    private fun recordEmitLocked(
        prev: EmittedState,
        signal: ExtractedLifeSignal,
        notificationKey: String,
        criticalSig: String,
        nowMs: Long,
        countInOngoingWindow: Boolean,
    ) {
        val timestamps = prev.windowEmitTimestamps
        pruneWindowLocked(timestamps, nowMs)
        if (countInOngoingWindow) {
            timestamps.addLast(nowMs)
        }
        stateByCardKey[signal.cardKey] = EmittedState(
            cardKey = signal.cardKey,
            notificationKey = notificationKey,
            stage = signal.stage,
            etaMinutes = signal.etaMinutes,
            progressPercent = signal.progressPercent,
            destination = signal.destination,
            criticalDetailSignature = criticalSig,
            emittedAtMs = nowMs,
            windowEmitTimestamps = timestamps,
        )
    }

    private fun pruneWindowLocked(timestamps: ArrayDeque<Long>, nowMs: Long) {
        val cutoff = nowMs - ongoingWindowMs
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
    }

    private fun buildCriticalSignature(signal: ExtractedLifeSignal): String = listOf(
        signal.trainOrFlightNo.orEmpty(),
        signal.carriageSeat.orEmpty(),
        signal.gatePlatform.orEmpty(),
        signal.pickupCode.orEmpty(),
        signal.parcelCode.orEmpty(),
        signal.plateTail.orEmpty(),
        signal.movieOrMealSeat.orEmpty(),
        signal.delayMinutes?.toString().orEmpty(),
        signal.weatherAlertType.orEmpty(),
        signal.weatherSeverity.orEmpty(),
    ).joinToString("|")

    companion object {
        const val DEFAULT_ONGOING_MIN_INTERVAL_MS = 120_000L
        const val DEFAULT_ETA_DELTA_MIN = 3
        const val DEFAULT_PROGRESS_DELTA_PCT = 15
        const val DEFAULT_DISCRETE_DEDUP_MS = 300_000L
        const val DEFAULT_REMOVAL_DEBOUNCE_MS = 8_000L
        const val DEFAULT_ONGOING_WINDOW_MS = 600_000L
        const val DEFAULT_MAX_ONGOING_PER_WINDOW = 4
    }
}
