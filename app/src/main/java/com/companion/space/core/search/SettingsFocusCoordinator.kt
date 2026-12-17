package com.companion.space.core.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay

internal class AnchorHandle(
    val bringIntoView: suspend (topClearancePx: Float, bottomClearancePx: Float) -> Unit,
)

data class SettingsFocusRequest(
    val requestId: Long,
    val anchor: SettingAnchorKey,
)

data class SettingsDirectSheetRequest(
    val requestId: Long,
    val sheet: SettingsDirectSheet,
    val fallbackAnchor: SettingAnchorKey,
)

/**
 * Two-stage precision scroll & highlight coordinator for [com.companion.space.feature.settings.SettingsScreen]:
 * - Stage 1: Expands target [com.companion.space.feature.settings.SettingsHubCategory] card +
 *   nested sub-sections (`showDevicesSection`, `expandPack3B`, `expandSensitivePack`,
 *   `showDeviceGuide`, `showAdvancedDebug`), and scrolls the outer `LazyColumn` to the card.
 * - Stage 2: Waits for `AnimatedVisibility` layout frames, calls the target composable's
 *   `BringIntoViewRequester` with 120dp bottom clearance above the floating navigation island,
 *   and triggers a 1.2s botanical-green breathing highlight (falling back to parent master toggle
 *   when a sub-setting is currently collapsed behind an OFF master switch).
 */
@Stable
class SettingsFocusCoordinator {

    private var seq: Long = 0L
    private val anchors = LinkedHashMap<SettingAnchorKey, AnchorHandle>()

    var pendingRequest: SettingsFocusRequest? by mutableStateOf(null)
        private set

    var pendingDirectSheet: SettingsDirectSheetRequest? by mutableStateOf(null)
        private set

    var highlightedAnchor: SettingAnchorKey? by mutableStateOf(null)
        private set

    fun requestFocus(anchor: SettingAnchorKey) {
        seq++
        pendingRequest = SettingsFocusRequest(requestId = seq, anchor = anchor)
    }

    fun requestDirectSheet(
        sheet: SettingsDirectSheet,
        fallbackAnchor: SettingAnchorKey,
    ) {
        seq++
        pendingDirectSheet = SettingsDirectSheetRequest(
            requestId = seq,
            sheet = sheet,
            fallbackAnchor = fallbackAnchor,
        )
    }

    fun consumePendingRequest(requestId: Long) {
        if (pendingRequest?.requestId == requestId) {
            pendingRequest = null
        }
    }

    fun consumePendingDirectSheet(requestId: Long) {
        if (pendingDirectSheet?.requestId == requestId) {
            pendingDirectSheet = null
        }
    }

    internal fun registerAnchor(anchor: SettingAnchorKey, handle: AnchorHandle) {
        anchors[anchor] = handle
    }

    internal fun unregisterAnchor(anchor: SettingAnchorKey, handle: AnchorHandle) {
        if (anchors[anchor] === handle) {
            anchors.remove(anchor)
        }
    }

    /**
     * Executes Stage 2 of precision focusing after Stage 1 has expanded the target card and
     * scrolled it into the `LazyColumn` viewport.
     */
    suspend fun executeStage2BringIntoViewAndPulse(
        anchor: SettingAnchorKey,
        topClearancePx: Float,
        bottomClearancePx: Float,
        onFallbackToParentMaster: ((SettingAnchorKey) -> Unit)? = null,
    ) {
        // Wait for AnimatedVisibility + nested sub-sections to compose & lay out
        var resolvedAnchor = anchor
        var handle = anchors[anchor]
        var attempts = 0
        while (handle == null && attempts < 18) {
            withFrameNanos { }
            delay(20L)
            handle = anchors[anchor]
            attempts++
        }

        // If target sub-item is collapsed behind one or more OFF parent toggles (e.g.
        // LIFE_HEALTH_WORKOUT_DETAILS -> LIFE_HEALTH_EXERCISE -> LIFE_HEALTH_MASTER), walk up
        // the parentMasterAnchor chain until an active composed parent anchor is found.
        if (handle == null) {
            var fallbackMaster: SettingAnchorKey? = null
            for (candidate in resolveParentAnchorChain(anchor)) {
                fallbackMaster = candidate
                resolvedAnchor = candidate
                var masterAttempts = 0
                handle = anchors[candidate]
                while (handle == null && masterAttempts < 10) {
                    withFrameNanos { }
                    delay(20L)
                    handle = anchors[candidate]
                    masterAttempts++
                }
                if (handle != null) break
            }
            if (fallbackMaster != null) {
                onFallbackToParentMaster?.invoke(fallbackMaster)
            }
        }

        // Let layout settle one more frame before calling bringIntoView with 120dp bottom clearance
        withFrameNanos { }
        handle?.bringIntoView(topClearancePx, bottomClearancePx)
        // Second gentle bringIntoView after card expansion animation progresses
        delay(180L)
        handle?.bringIntoView(topClearancePx, bottomClearancePx)

        // Trigger 1.2s botanical breathing pulse highlight (reset cleanly afterwards)
        highlightedAnchor = null
        withFrameNanos { }
        highlightedAnchor = resolvedAnchor
        try {
            delay(1_260L)
        } finally {
            if (highlightedAnchor == resolvedAnchor) highlightedAnchor = null
        }
    }

    companion object {
        /**
         * Returns the ordered, cycle-safe parent anchor fallback chain for [anchor]
         * (nearest parent first, up to top-level master).
         */
        fun resolveParentAnchorChain(anchor: SettingAnchorKey): List<SettingAnchorKey> {
            val chain = ArrayList<SettingAnchorKey>(4)
            val visited = HashSet<SettingAnchorKey>().apply { add(anchor) }
            var current = anchor.parentMasterAnchor
            while (current != null && visited.add(current)) {
                chain += current
                current = current.parentMasterAnchor
            }
            return chain
        }
    }
}

val LocalSettingsFocusCoordinator = staticCompositionLocalOf<SettingsFocusCoordinator?> { null }

@Composable
fun rememberSettingsFocusCoordinator(): SettingsFocusCoordinator =
    remember { SettingsFocusCoordinator() }
