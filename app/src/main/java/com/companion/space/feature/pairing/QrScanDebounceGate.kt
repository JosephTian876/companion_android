package com.companion.space.feature.pairing

/**
 * Thread-safe debounce, deduplication, and error-pause gate for live CameraX QR scanning.
 *
 * Prevents 30fps camera analysis frames from spamming error banners or triggering repeated
 * haptic vibrations when the camera remains pointed at an invalid or failing QR code:
 * - While [isBusy] is true (pairing request in flight, already paired, or decoding gallery),
 *   all camera frames are ignored.
 * - Once a QR payload triggers an error, re-scanning the SAME payload is paused until:
 *   1) the user dismisses the error banner (`X`) or taps retry (`重试`), OR
 *   2) the user points the camera away (no matching QR detected for >= [pointAwayResetMs]), OR
 *   3) a different QR payload is detected.
 * - Identical payloads also obey a minimum [identicalPayloadCooldownMs] cooldown (default 4000ms)
 *   unless explicitly cleared by a user retry action.
 */
class QrScanDebounceGate(
    private val identicalPayloadCooldownMs: Long = DEFAULT_IDENTICAL_COOLDOWN_MS,
    private val pointAwayResetMs: Long = DEFAULT_POINT_AWAY_RESET_MS,
) {
    companion object {
        const val DEFAULT_IDENTICAL_COOLDOWN_MS = 4_000L
        const val DEFAULT_POINT_AWAY_RESET_MS = 1_500L
    }

    private val lock = Any()

    @Volatile
    var lastProcessedRaw: String? = null
        private set

    @Volatile
    var lastProcessedAtMs: Long = 0L
        private set

    @Volatile
    var scannerPausedForError: Boolean = false
        private set

    private var pausedErrorPayload: String? = null
    private var lastMatchingFrameSeenAtMs: Long = 0L
    private var acceptanceGeneration: Long = 0L
    private var pausedForGeneration: Long = -1L

    /**
     * Pauses re-scanning of the most recently accepted (or explicitly specified) QR payload
     * after an error occurs. Safe to call repeatedly across recompositions for the same error.
     */
    fun pauseForError(nowMs: Long, payload: String? = null) = synchronized(lock) {
        val explicit = payload?.trim()?.takeIf { it.isNotEmpty() }
        val target = explicit ?: lastProcessedRaw ?: return
        if (explicit == null && pausedForGeneration == acceptanceGeneration) {
            // Already paused (and possibly subsequently unpaused via point-away/dismiss) for this scan.
            return
        }
        scannerPausedForError = true
        pausedErrorPayload = target
        lastProcessedRaw = target
        lastProcessedAtMs = maxOf(lastProcessedAtMs, nowMs)
        lastMatchingFrameSeenAtMs = nowMs
        if (acceptanceGeneration == 0L) {
            acceptanceGeneration = 1L
        }
        pausedForGeneration = acceptanceGeneration
    }

    /**
     * Called when the user dismisses the error banner (`X`).
     * Lifts the error pause while preserving the identical-payload cooldown window.
     */
    fun onErrorDismissed() = synchronized(lock) {
        scannerPausedForError = false
        pausedErrorPayload = null
        pausedForGeneration = acceptanceGeneration
    }

    /**
     * Called when the user explicitly taps Retry (`重试`) or re-opens the scanner.
     * Lifts the error pause AND resets identical-payload cooldown so scanning can proceed immediately.
     */
    fun onRetryRequested() = synchronized(lock) {
        scannerPausedForError = false
        pausedErrorPayload = null
        lastProcessedRaw = null
        lastProcessedAtMs = 0L
        lastMatchingFrameSeenAtMs = 0L
        pausedForGeneration = -1L
    }

    /**
     * Evaluates a live camera frame result.
     *
     * @return `true` ONLY when this frame represents a newly accepted QR detection that should
     *         trigger handling and a single haptic feedback pulse.
     */
    fun shouldAcceptFrame(
        decodedRaw: String?,
        isBusy: Boolean,
        hasActiveError: Boolean = false,
        nowMs: Long,
    ): Boolean = synchronized(lock) {
        if (isBusy) return false

        if (hasActiveError && lastProcessedRaw != null && pausedForGeneration != acceptanceGeneration) {
            scannerPausedForError = true
            pausedErrorPayload = lastProcessedRaw
            lastProcessedAtMs = maxOf(lastProcessedAtMs, nowMs)
            lastMatchingFrameSeenAtMs = nowMs
            pausedForGeneration = acceptanceGeneration
        }

        val normalized = decodedRaw?.trim()?.takeIf { it.isNotEmpty() }

        if (scannerPausedForError) {
            val pausedTarget = pausedErrorPayload
            if (normalized == null) {
                if (pausedTarget != null && (nowMs - lastMatchingFrameSeenAtMs) >= pointAwayResetMs) {
                    scannerPausedForError = false
                    pausedErrorPayload = null
                }
                return false
            }
            if (normalized == pausedTarget) {
                lastMatchingFrameSeenAtMs = nowMs
                return false
            }
            // User pointed at a different QR payload: immediately lift the old error pause.
            scannerPausedForError = false
            pausedErrorPayload = null
        }

        if (normalized == null) {
            return false
        }

        // Enforce minimum cooldown on identical payloads.
        if (normalized == lastProcessedRaw && (nowMs - lastProcessedAtMs) < identicalPayloadCooldownMs) {
            lastMatchingFrameSeenAtMs = nowMs
            return false
        }

        lastProcessedRaw = normalized
        lastProcessedAtMs = nowMs
        lastMatchingFrameSeenAtMs = nowMs
        acceptanceGeneration++
        return true
    }
}
