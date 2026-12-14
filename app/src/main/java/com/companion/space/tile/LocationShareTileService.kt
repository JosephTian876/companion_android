package com.companion.space.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import com.companion.space.MainActivity
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.data.repository.LocationRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Android Quick Settings Tile for one-tap toggling of adaptive location sharing.
 */
@AndroidEntryPoint
class LocationShareTileService : TileService() {

    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var locationRepository: LocationRepository

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        tileScope.launch {
            refreshTileState()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::changeSharing) else changeSharing()
    }

    private fun changeSharing() {
        tileScope.launch {
            val settings = privacySettingsStore.currentSettings()
            if (settings.locationSharingEnabled && !settings.isLocationStealthActive()) {
                locationRepository.stopSharing()
            } else {
                val intent = Intent(this@LocationShareTileService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra(MomentSnapTileService.EXTRA_QUICK_ACTION, "open_location_privacy")
                }
                if (Build.VERSION.SDK_INT >= 34) {
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    startActivityAndCollapse(PendingIntent.getActivity(this@LocationShareTileService, 3108, intent, flags))
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            }
            refreshTileState()
        }
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private suspend fun refreshTileState() {
        val tile = qsTile ?: return
        val settings = privacySettingsStore.currentSettings()
        val active = settings.locationSharingEnabled && !settings.isLocationStealthActive()
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "位置陪伴"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                settings.isLocationStealthActive() -> "隐身暂停中"
                active -> "点击停止共享"
                else -> "选择共享方式"
            }
        }
        tile.updateTile()
    }
}
