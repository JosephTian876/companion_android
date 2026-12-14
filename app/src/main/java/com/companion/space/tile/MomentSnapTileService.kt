package com.companion.space.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Android Quick Settings Tile for instant one-tap Moment Snap ("分享此刻").
 * Uses `startActivityAndCollapse(PendingIntent)` on Android 14+ to comply with API 34–36 rules.
 */
class MomentSnapTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = "分享此刻"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = "拍照或发语音"
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(packageName, "com.companion.space.MainActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_QUICK_ACTION, ACTION_OPEN_MOMENT_SNAP)
        }

        openFromTile(intent, requestCode = 3102)
    }

    companion object {
        const val EXTRA_QUICK_ACTION = "companion_quick_action"
        const val ACTION_OPEN_MOMENT_SNAP = "open_moment_snap"
    }
}

internal fun TileService.openFromTile(intent: Intent, requestCode: Int) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val target = PendingIntent.getActivity(
            this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { startActivityAndCollapse(target) }
    } else {
        startLegacyActivityAndCollapse(intent)
    }
}

// The PendingIntent overload does not exist on API 26–33.
@Suppress("DEPRECATION")
@SuppressLint("StartActivityAndCollapseDeprecated")
private fun TileService.startLegacyActivityAndCollapse(intent: Intent) {
    runCatching { startActivityAndCollapse(intent) }
}
