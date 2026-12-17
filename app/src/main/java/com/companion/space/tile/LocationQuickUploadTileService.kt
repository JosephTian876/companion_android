package com.companion.space.tile

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.location.LocationHudFormatter
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.data.repository.LocationRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.math.roundToInt

data class QuickUploadTileVisualState(
    val tileState: Int,
    val label: String,
    val subtitle: String,
)

/**
 * Pure state mapper for [LocationQuickUploadTileService] so unit tests can assert tile state,
 * labels, and subtitles deterministically across stealth, uploading, fresh, and idle states.
 */
object QuickUploadTileStateMapper {
    const val TILE_LABEL = "一键上报定位"

    fun resolve(
        isUploading: Boolean,
        isStealthActive: Boolean,
        telemetry: LocationLiveTelemetry,
        snapshot: LocationSnapshot?,
        lastError: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): QuickUploadTileVisualState {
        if (isUploading) {
            return QuickUploadTileVisualState(
                tileState = Tile.STATE_ACTIVE,
                label = TILE_LABEL,
                subtitle = "正在搜星上报…",
            )
        }
        if (isStealthActive) {
            return QuickUploadTileVisualState(
                tileState = Tile.STATE_INACTIVE,
                label = TILE_LABEL,
                subtitle = "隐身暂停中",
            )
        }
        if (!lastError.isNullOrBlank()) {
            return QuickUploadTileVisualState(
                tileState = Tile.STATE_INACTIVE,
                label = TILE_LABEL,
                subtitle = "上报失败 · 点此重试",
            )
        }
        val syncAtMs = LocationHudFormatter.resolveEffectiveSyncAtMs(telemetry, snapshot)
        val accuracyM = telemetry.accuracyMeters?.takeIf { it > 0f }
            ?: snapshot?.accuracyM?.toFloat()?.takeIf { it > 0f }
        val isRecent = syncAtMs > 0L && (nowMs - syncAtMs) in 0L..(5L * 60L * 1000L)
        val subtitle = when {
            isRecent && accuracyM != null ->
                "±${accuracyM.roundToInt().coerceAtLeast(1)}m · ${LocationHudFormatter.formatSyncAge(syncAtMs, nowMs)}"
            isRecent -> LocationHudFormatter.formatSyncAge(syncAtMs, nowMs)
            syncAtMs > 0L -> LocationHudFormatter.formatSyncAge(syncAtMs, nowMs)
            else -> "点此立即定位"
        }
        return QuickUploadTileVisualState(
            tileState = if (isRecent) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
            label = TILE_LABEL,
            subtitle = subtitle,
        )
    }
}

/**
 * Android Notification-Shade Quick Settings Tile («一键上报定位»).
 * Pull down the shade from ANY app and tap once to trigger a fresh 3–5s multi-sample GNSS burst
 * & immediate location upload (bypassing the 4s coalescer window).
 */
@AndroidEntryPoint
class LocationQuickUploadTileService : TileService() {

    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var locationRepository: LocationRepository
    @Inject lateinit var hapticFeedbackEngine: HapticFeedbackEngine

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val uploadInFlight = AtomicBoolean(false)

    @Volatile
    private var lastError: String? = null

    override fun onStartListening() {
        super.onStartListening()
        tileScope.launch {
            refreshTileState()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::uploadOnce) else uploadOnce()
    }

    private fun uploadOnce() {
        if (!uploadInFlight.compareAndSet(false, true)) return
        lastError = null
        applyTileVisualState(
            QuickUploadTileVisualState(
                tileState = Tile.STATE_ACTIVE,
                label = QuickUploadTileStateMapper.TILE_LABEL,
                subtitle = "正在搜星上报…",
            ),
        )
        tileScope.launch {
            try {
                executeQuickUpload()
            } finally {
                uploadInFlight.set(false)
                refreshTileState()
            }
        }
    }

    internal suspend fun executeQuickUpload(): GatewayResult<LocationSnapshot> {
        val settings = privacySettingsStore.currentSettings()
        if (settings.isLocationStealthActive()) {
            val msg = "当前处于隐身暂停时段，未上报位置"
            lastError = msg
            showToastSafely(msg)
            return GatewayResult.Error(msg)
        }
        val result = locationRepository.requestImmediateLocationSync()
        when (result) {
            is GatewayResult.Success -> {
                lastError = null
                if (::hapticFeedbackEngine.isInitialized) {
                    hapticFeedbackEngine.perform(HapticEmotion.MOMENT_SENT)
                }
                val accPart = result.data.accuracyM.takeIf { it > 0.0 }
                    ?.let { " (±${it.roundToInt().coerceAtLeast(1)}m)" }
                    .orEmpty()
                val preview = result.data.resolvedPreview.ifBlank { "当前位置" }
                showToastSafely("已上报定位：$preview$accPart")
            }
            is GatewayResult.Error -> {
                val msg = result.message.ifBlank { "定位上报失败，请检查定位权限与网络" }
                lastError = msg
                if (::hapticFeedbackEngine.isInitialized) {
                    hapticFeedbackEngine.perform(HapticEmotion.GENTLE_ALERT)
                }
                showToastSafely(msg)
            }
        }
        return result
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private suspend fun refreshTileState() {
        val settings = runCatching { privacySettingsStore.currentSettings() }.getOrNull()
        val telemetry = if (::locationRepository.isInitialized) {
            locationRepository.liveTelemetry.value
        } else {
            LocationLiveTelemetry()
        }
        val snapshot = if (::locationRepository.isInitialized) {
            locationRepository.latestSnapshot.value
        } else {
            null
        }
        val visual = QuickUploadTileStateMapper.resolve(
            isUploading = uploadInFlight.get(),
            isStealthActive = settings?.isLocationStealthActive() == true,
            telemetry = telemetry,
            snapshot = snapshot,
            lastError = lastError,
        )
        applyTileVisualState(visual)
    }

    private fun applyTileVisualState(visual: QuickUploadTileVisualState) {
        val tile = qsTile ?: return
        tile.state = visual.tileState
        tile.label = visual.label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = visual.subtitle
        }
        runCatching { tile.updateTile() }
    }

    private fun showToastSafely(message: String) {
        runCatching {
            mainHandler.post {
                runCatching { Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show() }
            }
        }
    }
}
