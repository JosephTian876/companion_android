package com.companion.space.core.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Single encoded audio clip queued for ordered sequential playback (e.g. sentence-streamed TTS
 * `seq = 0, 1, 2...` belonging to a single `stream_turn_id`).
 */
internal data class QueuedAudioClip(
    val bytes: ByteArray,
    val mimeType: String,
    val streamTurnId: String? = null,
    val seq: Int? = null,
    val hangupAfterPlayback: Boolean = false,
)

/**
 * Thread-safe, strictly ordered FIFO playback queue for encoded companion TTS clips.
 *
 * Guarantees:
 * 1. Consecutive streamed sentences sharing the same `streamTurnId` (or queued commentary)
 *    NEVER interrupt the currently playing sentence.
 * 2. A newer distinct `streamTurnId` supersedes any stale previous turn cleanly.
 * 3. `stopAll()` / barge-in immediately invalidates the active epoch, flushes queued clips,
 *    and invokes [onAbortActiveClip] to stop and release the active native player cleanly.
 * 4. Deferred `after_playback_action == "hangup"` (whether inline on the final clip or delivered
 *    via a standalone `after_playback_action` WS frame) fires ONLY AFTER the entire queued turn
 *    finishes playing (or immediately if playback is already idle).
 */
internal class SequentialAudioQueue(
    private val scope: CoroutineScope,
    private val epochCounter: AtomicLong,
    private val maxQueuedClips: Int = DEFAULT_MAX_QUEUED_CLIPS,
    private val isPlaybackAllowed: () -> Boolean,
    private val playClip: suspend (clip: QueuedAudioClip, epoch: Long) -> Unit,
    private val onAbortActiveClip: () -> Unit,
    private val onQueueStarted: () -> Unit,
    private val onQueueIdle: (hangupRequested: Boolean) -> Unit,
) {
    private val lock = Any()
    private val playbackGate = Mutex()
    private val speakingNotified = AtomicBoolean(false)
    private val pending = ArrayDeque<QueuedAudioClip>()
    private var drainJob: Job? = null
    private var activeTurnId: String? = null
    private var activePlaying: Boolean = false
    private var pendingHangupAfterDrain: Boolean = false

    fun enqueue(clip: QueuedAudioClip) {
        if (clip.bytes.isEmpty()) return
        val incomingTurn = clip.streamTurnId?.trim()?.takeIf { it.isNotEmpty() }
        var shouldAbortPrevious = false
        var jobToStart: Job? = null

        synchronized(lock) {
            val supersedesPreviousTurn =
                incomingTurn != null && activeTurnId != null && activeTurnId != incomingTurn
            if (supersedesPreviousTurn) {
                resetStateLocked()
                shouldAbortPrevious = true
            }
            if (incomingTurn != null) {
                activeTurnId = incomingTurn
            }
            if (pending.size >= maxQueuedClips) {
                pending.removeFirst()
            }
            pending.addLast(clip)
            if (clip.hangupAfterPlayback) {
                pendingHangupAfterDrain = true
            }
            if (!activePlaying) {
                val drainEpoch = epochCounter.get()
                activePlaying = true
                val job = createLazyDrainJob(drainEpoch)
                drainJob = job
                jobToStart = job
            }
        }

        if (shouldAbortPrevious) {
            runCatching { onAbortActiveClip() }
        }
        jobToStart?.start()
    }

    /**
     * Registers a deferred hangup action (from standalone `after_playback_action` WS frame).
     * Returns `true` if no clip is currently playing/queued (caller may trigger hangup immediately),
     * or `false` if deferred until the active queued turn finishes playing.
     */
    fun requestHangupAfterPlayback(streamTurnId: String?): Boolean {
        val targetTurn = streamTurnId?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            val isBusy = activePlaying || pending.isNotEmpty()
            if (!isBusy) {
                return true
            }
            if (targetTurn == null || activeTurnId == null || activeTurnId == targetTurn) {
                pendingHangupAfterDrain = true
            }
            return false
        }
    }

    fun stopAll() {
        synchronized(lock) {
            resetStateLocked()
        }
        runCatching { onAbortActiveClip() }
        // If a superseded turn was cancelled before its consumer entered playbackGate,
        // ensure queue-level speaking/ducking state still returns to idle cleanly.
        val stillIdle = synchronized(lock) { !activePlaying }
        if (stillIdle && speakingNotified.compareAndSet(true, false)) {
            onQueueIdle(false)
        }
    }

    fun isBusy(): Boolean = synchronized(lock) { activePlaying || pending.isNotEmpty() }

    private fun resetStateLocked() {
        epochCounter.incrementAndGet()
        pending.clear()
        activeTurnId = null
        activePlaying = false
        pendingHangupAfterDrain = false
        drainJob?.cancel()
        drainJob = null
    }

    private fun createLazyDrainJob(initialEpoch: Long): Job = scope.launch(start = CoroutineStart.LAZY) {
        playbackGate.withLock {
            if (epochCounter.get() != initialEpoch) return@withLock
            var notifiedStarted = false
            var idleToNotify = false
            var hangupToNotify = false
            try {
                while (isActive) {
                    var shouldNotifyStarted = false
                    val nextClip: QueuedAudioClip? = synchronized(lock) {
                        if (epochCounter.get() != initialEpoch) {
                            return@synchronized null
                        }
                        if (!isPlaybackAllowed()) {
                            hangupToNotify = pendingHangupAfterDrain
                            pending.clear()
                            activeTurnId = null
                            activePlaying = false
                            pendingHangupAfterDrain = false
                            drainJob = null
                            idleToNotify = true
                            return@synchronized null
                        }
                        if (pending.isEmpty()) {
                            hangupToNotify = pendingHangupAfterDrain
                            activeTurnId = null
                            activePlaying = false
                            pendingHangupAfterDrain = false
                            drainJob = null
                            idleToNotify = true
                            return@synchronized null
                        }
                        if (!notifiedStarted) {
                            shouldNotifyStarted = true
                        }
                        pending.removeFirst()
                    }
                    if (nextClip == null) break
                    if (shouldNotifyStarted) {
                        if (epochCounter.get() != initialEpoch) break
                        notifiedStarted = true
                        speakingNotified.set(true)
                        onQueueStarted()
                    }
                    if (epochCounter.get() != initialEpoch) break
                    try {
                        playClip(nextClip, initialEpoch)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        // A single corrupted/failed clip must not stall subsequent queued sentences.
                    }
                    if (epochCounter.get() != initialEpoch) break
                }
            } finally {
                if (idleToNotify) {
                    // Only emit idle if hangup is requested or no newer epoch has already resumed playback.
                    val stillIdle = hangupToNotify || synchronized(lock) { !activePlaying }
                    if (stillIdle) {
                        speakingNotified.set(false)
                        onQueueIdle(hangupToNotify)
                    }
                } else if (notifiedStarted && epochCounter.get() != initialEpoch) {
                    // If stopAll() raced while onQueueStarted() was in flight, ensure speaking/ducking
                    // never stays stuck true unless a newer epoch has already taken over playback.
                    val stillIdle = synchronized(lock) { !activePlaying }
                    if (stillIdle) {
                        speakingNotified.set(false)
                        onQueueIdle(false)
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_QUEUED_CLIPS = 24
    }
}

/**
 * Helper to wake a suspended clip playback immediately when aborted or completed.
 */
internal fun CompletableDeferred<Unit>?.completeQuietly() {
    this?.complete(Unit)
}
