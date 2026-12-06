package com.companion.space.tile

import android.os.Build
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
        tileScope.launch {
            val settings = privacySettingsStore.currentSettings()
            if (settings.locationSharingEnabled && !settings.isLocationStealthActive()) {
                locationRepository.stopSharing()
            } else {
                locationRepository.startSharing()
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
                active -> "共享守护中"
                else -> "已关闭"
            }
        }
        tile.updateTile()
    }
}
