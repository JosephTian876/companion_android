package com.companion.space.core.location

import com.companion.space.core.model.LocationSnapshot
import kotlin.math.roundToInt

/**
 * Live GNSS precision, satellite quality, upload staleness, and Tailscale/VPN connectivity
 * state surfaced on HomeScreen, MapStageScreen top HUD, and Quick Settings Tile.
 */
data class LocationLiveTelemetry(
    val accuracyMeters: Float? = null,
    val satellitesUsed: Int = 0,
    val satellitesInView: Int = 0,
    val avgCn0DbHz: Float = 0f,
    val dualFreqL5Locked: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
    val isVpnConnected: Boolean = false,
    val isOnline: Boolean = true,
    val isUploading: Boolean = false,
    val lastProvider: String = "",
)

enum class LocationHudTokenKind {
    ACCURACY,
    SATELLITES,
    SYNC,
    VPN,
    STAY_MODE,
}

data class LocationHudToken(
    val kind: LocationHudTokenKind,
    val text: String,
    val highlighted: Boolean = false,
    val warning: Boolean = false,
)

/**
 * Pure formatter for compact live GPS telemetry status chips:
 * - Full plain-text summary: `精度 ±4m · 14颗卫星 (L5双频) · 刚刚同步 · Tailscale 已连`
 * - Structured wrapping pill tokens: `±4m` · `14星 L5` · `刚刚同步` · `Tailscale 已连`
 *   designed to wrap gracefully inside a `FlowRow` with zero ellipsization on 360dp screens.
 */
object LocationHudFormatter {

    fun buildStatusTokens(
        telemetry: LocationLiveTelemetry,
        snapshot: LocationSnapshot? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): List<LocationHudToken> {
        val tokens = mutableListOf<LocationHudToken>()

        val effectiveAccuracy = telemetry.accuracyMeters?.takeIf { it > 0f }
            ?: snapshot?.accuracyM?.toFloat()?.takeIf { it > 0f }
        tokens += LocationHudToken(
            kind = LocationHudTokenKind.ACCURACY,
            text = if (effectiveAccuracy != null) {
                "±${effectiveAccuracy.roundToInt().coerceAtLeast(1)}m"
            } else {
                "等待定位"
            },
        )

        when {
            telemetry.satellitesUsed > 0 -> {
                val label = if (telemetry.dualFreqL5Locked) {
                    "${telemetry.satellitesUsed}星 L5"
                } else {
                    "${telemetry.satellitesUsed}星"
                }
                tokens += LocationHudToken(
                    kind = LocationHudTokenKind.SATELLITES,
                    text = label,
                    highlighted = true,
                )
            }
            telemetry.satellitesInView > 0 -> {
                tokens += LocationHudToken(
                    kind = LocationHudTokenKind.SATELLITES,
                    text = "${telemetry.satellitesInView}星",
                    highlighted = false,
                )
            }
        }

        val syncText = when {
            telemetry.isUploading -> "正在上报…"
            snapshot?.isGracePeriod == true && snapshot.wifiAnchored ->
                "静止保活 · ${formatSyncAge(resolveEffectiveSyncAtMs(telemetry, snapshot), nowMs)}"
            else -> formatSyncAge(
                lastSyncedAtMs = resolveEffectiveSyncAtMs(telemetry, snapshot),
                nowMs = nowMs,
            )
        }
        tokens += LocationHudToken(
            kind = LocationHudTokenKind.SYNC,
            text = syncText,
            highlighted = telemetry.isUploading,
        )

        if (snapshot?.isTravelingAway == true) {
            val currentCity = snapshot.resolvedAmap?.city?.trim().orEmpty()
            val travelLabel = if (currentCity.isNotBlank()) "旅途中 · $currentCity" else "旅途中"
            tokens += LocationHudToken(
                kind = LocationHudTokenKind.STAY_MODE,
                text = travelLabel,
                highlighted = true,
            )
        }

        tokens += LocationHudToken(
            kind = LocationHudTokenKind.VPN,
            text = if (telemetry.isVpnConnected) "Tailscale 已连" else "Tailscale 未连",
            highlighted = telemetry.isVpnConnected,
            warning = !telemetry.isVpnConnected && !telemetry.isOnline,
        )

        return tokens
    }

    fun formatStatusLine(
        telemetry: LocationLiveTelemetry,
        snapshot: LocationSnapshot? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val parts = mutableListOf<String>()

        val effectiveAccuracy = telemetry.accuracyMeters?.takeIf { it > 0f }
            ?: snapshot?.accuracyM?.toFloat()?.takeIf { it > 0f }
        if (effectiveAccuracy != null) {
            parts += "精度 ±${effectiveAccuracy.roundToInt().coerceAtLeast(1)}m"
        } else {
            parts += "等待定位"
        }

        when {
            telemetry.satellitesUsed > 0 -> {
                val l5Suffix = if (telemetry.dualFreqL5Locked) " (L5双频)" else ""
                parts += "${telemetry.satellitesUsed}颗卫星$l5Suffix"
            }
            telemetry.satellitesInView > 0 -> {
                parts += "${telemetry.satellitesInView}颗可见星"
            }
        }

        val syncPart = when {
            telemetry.isUploading -> "正在上报…"
            snapshot?.isGracePeriod == true && snapshot.wifiAnchored ->
                "静止保活 · ${formatSyncAge(resolveEffectiveSyncAtMs(telemetry, snapshot), nowMs)}"
            else -> formatSyncAge(
                lastSyncedAtMs = resolveEffectiveSyncAtMs(telemetry, snapshot),
                nowMs = nowMs,
            )
        }
        parts += syncPart

        if (snapshot?.isTravelingAway == true) {
            parts += "旅途中"
        }

        parts += if (telemetry.isVpnConnected) "Tailscale 已连" else "Tailscale 未连"

        return parts.joinToString(" · ")
    }

    fun formatSyncAge(lastSyncedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (lastSyncedAtMs <= 0L) return "尚未同步"
        val ageSec = ((nowMs - lastSyncedAtMs) / 1000L).coerceAtLeast(0L)
        return when {
            ageSec < 60L -> "刚刚同步"
            ageSec < 3600L -> "${ageSec / 60L}分钟前同步"
            ageSec < 86400L -> "${ageSec / 3600L}小时前同步"
            else -> "${ageSec / 86400L}天前同步"
        }
    }

    fun resolveEffectiveSyncAtMs(
        telemetry: LocationLiveTelemetry,
        snapshot: LocationSnapshot?,
    ): Long {
        val snapMs = snapshot?.takeIf { it.available }?.effectiveSyncedAtMs ?: 0L
        return maxOf(telemetry.lastSyncedAtMs, snapMs)
    }
}
