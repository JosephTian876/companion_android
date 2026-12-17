package com.companion.space.core.activity

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DeviceBatterySnapshot(
    val batteryPercent: Double? = null,
    val isCharging: Boolean = false,
    val chargingKnown: Boolean = batteryPercent != null,
    val updatedAtMs: Long = 0L,
)

/**
 * BroadcastReceiver reporting battery percentage and charging state transitions cleanly.
 */
class DeviceBatteryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val snapshot = parseIntent(intent)
        if (snapshot != null) {
            _batteryState.value = snapshot
        } else {
            _batteryState.value = readCurrentBattery(context)
        }
    }

    companion object {
        private val _batteryState = MutableStateFlow(DeviceBatterySnapshot())
        val batteryState: StateFlow<DeviceBatterySnapshot> = _batteryState.asStateFlow()

        fun readCurrentBattery(context: Context): DeviceBatterySnapshot {
            val sticky = runCatching {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            val parsed = sticky?.let { parseIntent(it) } ?: DeviceBatterySnapshot(
                updatedAtMs = System.currentTimeMillis(),
            )
            _batteryState.value = parsed
            return parsed
        }

        private fun parseIntent(intent: Intent): DeviceBatterySnapshot? {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            if (level < 0 && status < 0) return null

            val pct = if (level >= 0 && scale > 0) {
                ((level * 1000.0) / scale).toInt() / 10.0
            } else {
                null
            }
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            return DeviceBatterySnapshot(
                batteryPercent = pct,
                isCharging = charging,
                chargingKnown = charging || status == BatteryManager.BATTERY_STATUS_DISCHARGING ||
                    status == BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }
}
