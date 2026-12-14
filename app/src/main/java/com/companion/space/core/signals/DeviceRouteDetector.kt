package com.companion.space.core.signals

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.companion.space.core.model.LifeSignalDetailLevel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class AudioOutputDescriptor(
    val type: Int,
    val productName: String = "",
    val isCarBluetoothClass: Boolean = false,
)

data class DeviceRouteSnapshot(
    val audioRoute: String = "speaker", // "car_audio" | "headphones" | "speaker"
    val deviceName: String = "",
    val drivingQuietShield: Boolean = false,
    val commuteHint: Boolean = false,
    val travelModeHint: String? = null, // "car" when car_audio connected
    val updatedAtMs: Long = 0L,
)

/**
 * Pure JVM-testable audio & Bluetooth device route classifier:
 * - Car audio / Bluetooth handsfree -> `audioRoute = "car_audio"`, `travelModeHint = "car"`,
 *   `drivingQuietShield = true`!
 * - Headphones / earbuds -> `audioRoute = "headphones"`, `commuteHint = true`.
 * - Speaker fallback -> `audioRoute = "speaker"`.
 * - Real Bluetooth device name is ONLY shared under [LifeSignalDetailLevel.FULL_RAW]!
 */
object AudioRouteClassifier {

    private val CAR_DEVICE_NAME_KEYWORDS = listOf(
        "carplay",
        "carlife",
        "car audio",
        "car_audio",
        "handsfree",
        "hands-free",
        "my car",
        "byd",
        "tesla",
        "bmw",
        "audi",
        "benz",
        "mercedes",
        "volvo",
        "geely",
        "nio",
        "xpeng",
        "zeekr",
        "li auto",
        "honda",
        "toyota",
        "lexus",
        "mazda",
        "ford",
        "volkswagen",
        "haval",
        "changan",
        "chery",
        "hyundai",
        "kia",
        "porsche",
        "车载",
        "车机",
        "汽车",
    )

    fun isCarDeviceName(name: String?): Boolean {
        val clean = name?.trim().orEmpty()
        if (clean.isBlank()) return false
        return CAR_DEVICE_NAME_KEYWORDS.any { name ->
            val start = clean.indexOf(name, ignoreCase = true)
            if (start < 0) false else {
                val end = start + name.length
                (start == 0 || !clean[start - 1].isLetter()) && (end == clean.length || !clean[end].isLetter())
            }
        }
    }

    fun classify(
        outputs: List<AudioOutputDescriptor>,
        connectedBtCarDeviceName: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): DeviceRouteSnapshot {
        // 1. Explicit connected Bluetooth car audio class takes top priority
        if (!connectedBtCarDeviceName.isNullOrBlank()) {
            return DeviceRouteSnapshot(
                audioRoute = "car_audio",
                deviceName = connectedBtCarDeviceName.trim(),
                drivingQuietShield = true,
                commuteHint = false,
                travelModeHint = "car",
                updatedAtMs = nowMs,
            )
        }

        // 2. Check audio output descriptors for car audio / handsfree
        val carOutput = outputs.firstOrNull { desc ->
            desc.isCarBluetoothClass ||
                (isBluetoothAudioType(desc.type) && isCarDeviceName(desc.productName))
        }
        if (carOutput != null) {
            return DeviceRouteSnapshot(
                audioRoute = "car_audio",
                deviceName = carOutput.productName.trim(),
                drivingQuietShield = true,
                commuteHint = false,
                travelModeHint = "car",
                updatedAtMs = nowMs,
            )
        }

        // 3. Headphones / Bluetooth earbuds / wired headset -> commute hint
        val headphoneOutput = outputs.firstOrNull { desc ->
            isHeadphoneOrBluetoothType(desc.type)
        }
        if (headphoneOutput != null) {
            return DeviceRouteSnapshot(
                audioRoute = "headphones",
                deviceName = headphoneOutput.productName.trim(),
                drivingQuietShield = false,
                commuteHint = true,
                travelModeHint = null,
                updatedAtMs = nowMs,
            )
        }

        return DeviceRouteSnapshot(
            audioRoute = "speaker",
            deviceName = "",
            drivingQuietShield = false,
            commuteHint = false,
            travelModeHint = null,
            updatedAtMs = nowMs,
        )
    }

    fun outboundDeviceName(
        snapshot: DeviceRouteSnapshot,
        detailLevel: LifeSignalDetailLevel,
    ): String? {
        if (detailLevel != LifeSignalDetailLevel.FULL_RAW) return null
        return snapshot.deviceName.takeIf { it.isNotBlank() }
    }

    private fun isBluetoothAudioType(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER))

    private fun isHeadphoneOrBluetoothType(type: Int): Boolean =
        isBluetoothAudioType(type) ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_HEARING_AID
}

/**
 * Zero-polling AudioManager + Bluetooth ACL route monitor.
 */
@Singleton
class DeviceRouteDetector @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val started = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val audioCallbackRegistered = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _snapshot = MutableStateFlow(DeviceRouteSnapshot())
    val snapshot: StateFlow<DeviceRouteSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var activeBtCarName: String? = null

    @Volatile
    private var onRouteChangedCallback: ((DeviceRouteSnapshot) -> Unit)? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshNow()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshNow()
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent?) {
            val action = intent?.action ?: return
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
            if (!hasBluetoothConnectPermission()) {
                refreshNow()
                return
            }
            val deviceClass = try {
                device?.bluetoothClass?.deviceClass
            } catch (_: SecurityException) {
                null
            }
            val deviceName = try {
                device?.name.orEmpty()
            } catch (_: SecurityException) {
                ""
            }
            val isCar = deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
                AudioRouteClassifier.isCarDeviceName(deviceName)

            when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    if (isCar) {
                        activeBtCarName = deviceName.ifBlank { "车载蓝牙" }
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    if (isCar || (activeBtCarName != null && activeBtCarName == deviceName)) {
                        activeBtCarName = null
                    }
                }
            }
            refreshNow()
        }
    }

    fun setOnRouteChangedListener(callback: (DeviceRouteSnapshot) -> Unit) {
        onRouteChangedCallback = callback
    }

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager != null && audioCallbackRegistered.compareAndSet(false, true)) {
            runCatching { audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler) }
                .onFailure { audioCallbackRegistered.set(false) }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (receiverRegistered.compareAndSet(false, true)) {
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    btReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }.onFailure { receiverRegistered.set(false) }
        }
        refreshNow()
    }

    fun stopMonitoring() {
        if (!started.compareAndSet(true, false)) return
        if (audioCallbackRegistered.compareAndSet(true, false)) {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
        }
        if (receiverRegistered.compareAndSet(true, false)) {
            runCatching { context.unregisterReceiver(btReceiver) }
        }
        activeBtCarName = null
        _snapshot.value = DeviceRouteSnapshot()
    }

    internal fun isMonitoringActive(): Boolean = started.get()

    fun refreshNow(): DeviceRouteSnapshot {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val outputs = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().map { dev ->
                AudioOutputDescriptor(
                    type = dev.type,
                    productName = dev.productName?.toString().orEmpty(),
                    isCarBluetoothClass = false,
                )
            }
        }.getOrDefault(emptyList())

        val next = AudioRouteClassifier.classify(
            outputs = outputs,
            connectedBtCarDeviceName = activeBtCarName,
        )
        val prev = _snapshot.value
        _snapshot.value = next
        if (prev.audioRoute != next.audioRoute || prev.drivingQuietShield != next.drivingQuietShield) {
            onRouteChangedCallback?.invoke(next)
        }
        return next
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
