package com.companion.space.core.signals

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.companion.space.core.datastore.PersistedWifiAnchorState
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.PrivacySettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class WifiAnchorSnapshot(
    val isWifiConnected: Boolean = false,
    val currentSsid: String = "",
    val matchedAnchor: String? = null, // "home" | "work" | "other" | null
    val updatedAtMs: Long = 0L,
)

/**
 * Pure JVM-testable salted Wi-Fi SSID hashing & Home/Work anchor resolver.
 *
 * PRIVACY & AUTONOMY:
 * - By default (`BALANCED` / `RICH_COMPANION` / `MINIMAL`), ONLY the abstract anchor tag
 *   (`"home"` / `"work"` / `"other"`) is shared; raw SSID stays strictly on-device via local
 *   salted SHA-256 hash.
 * - Under [LifeSignalDetailLevel.FULL_RAW], the user explicitly opted into full local trust so the
 *   real SSID may also be shared to their self-hosted server.
 */
object WifiAnchorMatcher {

    fun normalizeSsid(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return ""
        val unquoted = if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
        if (unquoted.isBlank() ||
            unquoted.equals("<unknown ssid>", ignoreCase = true) ||
            unquoted.equals("0x", ignoreCase = true)
        ) {
            return ""
        }
        return unquoted
    }

    fun generateLocalSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hashSsid(ssid: String, salt: String): String {
        val cleanSsid = normalizeSsid(ssid)
        if (cleanSsid.isBlank()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$salt|$cleanSsid".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun matchAnchor(
        isWifiConnected: Boolean,
        rawSsid: String?,
        settings: PrivacySettings,
        nowMs: Long = System.currentTimeMillis(),
    ): WifiAnchorSnapshot {
        if (!isWifiConnected) {
            return WifiAnchorSnapshot(
                isWifiConnected = false,
                currentSsid = "",
                matchedAnchor = null,
                updatedAtMs = nowMs,
            )
        }
        val ssid = normalizeSsid(rawSsid)
        if (ssid.isBlank()) {
            return WifiAnchorSnapshot(
                isWifiConnected = true,
                currentSsid = "",
                matchedAnchor = "other",
                updatedAtMs = nowMs,
            )
        }
        val candidateHash = if (settings.wifiAnchorSalt.isNotBlank()) {
            hashSsid(ssid, settings.wifiAnchorSalt)
        } else {
            ""
        }
        val anchor = when {
            candidateHash.isNotBlank() && candidateHash == settings.homeWifiAnchorHash -> "home"
            candidateHash.isNotBlank() && candidateHash == settings.workWifiAnchorHash -> "work"
            settings.homeWifiAnchorLabel.isNotBlank() &&
                settings.homeWifiAnchorLabel.equals(ssid, ignoreCase = false) &&
                settings.homeWifiAnchorHash.isBlank() -> "home"
            settings.workWifiAnchorLabel.isNotBlank() &&
                settings.workWifiAnchorLabel.equals(ssid, ignoreCase = false) &&
                settings.workWifiAnchorHash.isBlank() -> "work"
            else -> "other"
        }
        return WifiAnchorSnapshot(
            isWifiConnected = true,
            currentSsid = ssid,
            matchedAnchor = anchor,
            updatedAtMs = nowMs,
        )
    }

    fun outboundSsidForDetailLevel(
        snapshot: WifiAnchorSnapshot,
        detailLevel: LifeSignalDetailLevel,
    ): String? {
        if (detailLevel != LifeSignalDetailLevel.FULL_RAW) return null
        return snapshot.currentSsid.takeIf { it.isNotBlank() }
    }
}

data class WifiTransitionDecision(
    val shouldScheduleHomeArrival: Boolean,
    val shouldPersistState: Boolean,
    val persistedAnchor: String?,
    val persistedLeftHomeAtMs: Long,
)

/**
 * Pure JVM-testable Wi-Fi home arrival state machine eliminating cold-start / process-restart
 * false `arrived_home` emissions:
 * 1. Hydrates persisted `(lastConfirmedAnchor, lastLeftHomeAtMs)` from DataStore.
 * 2. The VERY FIRST live sample after startup strictly seeds the baseline (`shouldScheduleHomeArrival = false`).
 * 3. Only emits `arrived_home` on a real transition `non-home -> home` after being away from
 *    home for at least [minAwayFromHomeMs] (default 10 minutes), filtering out brief router flaps.
 */
class WifiHomeArrivalEvaluator(
    private val minAwayFromHomeMs: Long = MIN_AWAY_FROM_HOME_MS,
) {
    private val lock = Any()
    private var baselineSeeded: Boolean = false
    private var lastConfirmedAnchor: String? = null
    private var leftHomeAtMs: Long = 0L

    fun hydrate(state: PersistedWifiAnchorState) {
        synchronized(lock) {
            baselineSeeded = false
            lastConfirmedAnchor = state.lastConfirmedAnchor
            leftHomeAtMs = state.lastLeftHomeAtMs
        }
    }

    fun seedBaseline(anchor: String?, nowMs: Long): PersistedWifiAnchorState = synchronized(lock) {
        baselineSeeded = true
        lastConfirmedAnchor = anchor
        if (anchor == "home") {
            leftHomeAtMs = 0L
        } else if (leftHomeAtMs <= 0L) {
            leftHomeAtMs = nowMs
        }
        PersistedWifiAnchorState(lastConfirmedAnchor, leftHomeAtMs)
    }

    fun currentPersistedState(): PersistedWifiAnchorState = synchronized(lock) {
        PersistedWifiAnchorState(lastConfirmedAnchor, leftHomeAtMs)
    }

    fun evaluateSample(nextAnchor: String?, nowMs: Long): WifiTransitionDecision = synchronized(lock) {
        if (!baselineSeeded) {
            // Cold-start first sample strictly seeds baseline: NEVER emit a fake arrived_home!
            baselineSeeded = true
            lastConfirmedAnchor = nextAnchor
            if (nextAnchor == "home") {
                leftHomeAtMs = 0L
            } else if (leftHomeAtMs <= 0L) {
                leftHomeAtMs = nowMs
            }
            return WifiTransitionDecision(
                shouldScheduleHomeArrival = false,
                shouldPersistState = true,
                persistedAnchor = lastConfirmedAnchor,
                persistedLeftHomeAtMs = leftHomeAtMs,
            )
        }

        if (nextAnchor == "home") {
            if (lastConfirmedAnchor == "home") {
                return WifiTransitionDecision(
                    shouldScheduleHomeArrival = false,
                    shouldPersistState = false,
                    persistedAnchor = lastConfirmedAnchor,
                    persistedLeftHomeAtMs = leftHomeAtMs,
                )
            }
            val awayDurationMs = if (leftHomeAtMs > 0L && nowMs >= leftHomeAtMs) {
                nowMs - leftHomeAtMs
            } else {
                0L
            }
            val genuineReturnHome = leftHomeAtMs > 0L && awayDurationMs >= minAwayFromHomeMs
            if (genuineReturnHome) {
                return WifiTransitionDecision(
                    shouldScheduleHomeArrival = true,
                    shouldPersistState = false,
                    persistedAnchor = lastConfirmedAnchor,
                    persistedLeftHomeAtMs = leftHomeAtMs,
                )
            }
            // Brief router flap (< 10 min away): restore home state silently without false arrival
            lastConfirmedAnchor = "home"
            leftHomeAtMs = 0L
            return WifiTransitionDecision(
                shouldScheduleHomeArrival = false,
                shouldPersistState = true,
                persistedAnchor = lastConfirmedAnchor,
                persistedLeftHomeAtMs = leftHomeAtMs,
            )
        }

        // Away from home (disconnected, work, or other Wi-Fi)
        val changed = lastConfirmedAnchor != nextAnchor
        if (lastConfirmedAnchor == "home" || leftHomeAtMs <= 0L) {
            leftHomeAtMs = nowMs
        }
        lastConfirmedAnchor = nextAnchor
        return WifiTransitionDecision(
            shouldScheduleHomeArrival = false,
            shouldPersistState = changed,
            persistedAnchor = lastConfirmedAnchor,
            persistedLeftHomeAtMs = leftHomeAtMs,
        )
    }

    fun confirmHomeArrived(): PersistedWifiAnchorState = synchronized(lock) {
        baselineSeeded = true
        lastConfirmedAnchor = "home"
        leftHomeAtMs = 0L
        PersistedWifiAnchorState(lastConfirmedAnchor, leftHomeAtMs)
    }

    fun isHomeConfirmed(): Boolean = synchronized(lock) { lastConfirmedAnchor == "home" }

    companion object {
        const val MIN_AWAY_FROM_HOME_MS = 10L * 60L * 1000L
    }
}

/**
 * Zero-polling Wi-Fi Home/Work anchor detector using `ConnectivityManager.NetworkCallback`.
 * Persists baseline anchor across process restarts and only fires `<2s` Home Arrival callback
 * on genuine `non-home (>= 10 min) -> home` transitions!
 */
@Singleton
class WifiAnchorDetector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val privacySettingsStore: PrivacySettingsStore,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val networkCallbackRegistered = AtomicBoolean(false)
    private val arrivalEvaluator = WifiHomeArrivalEvaluator()

    private val _snapshot = MutableStateFlow(WifiAnchorSnapshot())
    val snapshot: StateFlow<WifiAnchorSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var latestSettings: PrivacySettings = PrivacySettings()

    @Volatile
    private var onHomeArrivedCallback: (suspend () -> Unit)? = null

    @Volatile
    private var onSnapshotChangedCallback: (suspend (WifiAnchorSnapshot) -> Unit)? = null

    private var startupJob: Job? = null
    private var settingsCollectorJob: Job? = null
    private var homeArrivalConfirmJob: Job? = null

    fun isAnchoredAtHomeOrWork(): Boolean {
        val anchor = _snapshot.value.matchedAnchor
        return anchor == "home" || anchor == "work"
    }

    internal fun isMonitoringActive(): Boolean = started.get()

    private val networkCallback: ConnectivityManager.NetworkCallback by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val wifiInfo = caps.transportInfo as? WifiInfo
                    val ssid = WifiAnchorMatcher.normalizeSsid(wifiInfo?.ssid)
                        .ifBlank { readFallbackWifiSsid() }
                    updateFromLiveWifi(isWifiConnected = true, rawSsid = ssid)
                }

                override fun onLost(network: Network) {
                    updateFromLiveWifi(isWifiConnected = false, rawSsid = null)
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    updateFromLiveWifi(isWifiConnected = true, rawSsid = readFallbackWifiSsid())
                }

                override fun onLost(network: Network) {
                    updateFromLiveWifi(isWifiConnected = false, rawSsid = null)
                }
            }
        }
    }

    fun setListeners(
        onHomeArrived: suspend () -> Unit,
        onSnapshotChanged: suspend (WifiAnchorSnapshot) -> Unit,
    ) {
        onHomeArrivedCallback = onHomeArrived
        onSnapshotChangedCallback = onSnapshotChanged
    }

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return
        startupJob?.cancel()
        startupJob = scope.launch {
            latestSettings = runCatching { privacySettingsStore.currentSettings() }
                .getOrDefault(PrivacySettings())
            val persisted = runCatching { privacySettingsStore.readWifiAnchorState() }
                .getOrDefault(PersistedWifiAnchorState())
            arrivalEvaluator.hydrate(persisted)

            // Seed initial baseline from live Wi-Fi BEFORE registering callbacks (eliminates cold-start false arrived_home!)
            refreshCurrentWifiNow()

            if (!started.get()) return@launch

            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null && networkCallbackRegistered.compareAndSet(false, true)) {
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                runCatching { cm.registerNetworkCallback(req, networkCallback) }
                    .onFailure { networkCallbackRegistered.set(false) }
            }

            settingsCollectorJob?.cancel()
            settingsCollectorJob = scope.launch {
                privacySettingsStore.settings.collect { settings ->
                    latestSettings = settings
                    refreshCurrentWifiNow()
                }
            }
        }
    }

    fun stopMonitoring() {
        if (!started.compareAndSet(true, false)) return
        startupJob?.cancel()
        startupJob = null
        _snapshot.value = WifiAnchorSnapshot()
        settingsCollectorJob?.cancel()
        settingsCollectorJob = null
        homeArrivalConfirmJob?.cancel()
        homeArrivalConfirmJob = null
        if (networkCallbackRegistered.compareAndSet(true, false)) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(networkCallback) }
        }
    }

    fun ensureHydrated(settings: PrivacySettings): WifiAnchorSnapshot {
        latestSettings = settings
        val existing = _snapshot.value
        if (existing.updatedAtMs > 0L) return existing
        return refreshCurrentWifiNow()
    }

    fun refreshCurrentWifiNow(): WifiAnchorSnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = runCatching { cm?.activeNetwork }.getOrNull()
        val caps = runCatching { activeNetwork?.let { cm?.getNetworkCapabilities(it) } }.getOrNull()
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val ssid = if (isWifi) {
            val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                (caps?.transportInfo as? WifiInfo)?.ssid
            } else {
                null
            }
            WifiAnchorMatcher.normalizeSsid(fromCaps).ifBlank { readFallbackWifiSsid() }
        } else {
            ""
        }
        return updateFromLiveWifi(isWifiConnected = isWifi, rawSsid = ssid)
    }

    /**
     * 1-tap bind current Wi-Fi as Home or Work anchor using local salted SHA-256 hash.
     */
    suspend fun bindCurrentWifiAs(kind: String): Result<String> {
        val snap = refreshCurrentWifiNow()
        val ssid = snap.currentSsid
        if (!snap.isWifiConnected || ssid.isBlank()) {
            return Result.failure(
                IllegalStateException("暂未读取到当前 Wi-Fi 名称（请先连接 Wi-Fi 并授予定位权限）"),
            )
        }
        privacySettingsStore.update { cur ->
            val salt = cur.wifiAnchorSalt.ifBlank { WifiAnchorMatcher.generateLocalSalt() }
            val hash = WifiAnchorMatcher.hashSsid(ssid, salt)
            when (kind.lowercase()) {
                "home" -> cur.copy(
                    wifiAnchorSalt = salt,
                    homeWifiAnchorHash = hash,
                    homeWifiAnchorLabel = "家",
                )
                "work" -> cur.copy(
                    wifiAnchorSalt = salt,
                    workWifiAnchorHash = hash,
                    workWifiAnchorLabel = "公司",
                )
                else -> cur
            }
        }
        latestSettings = privacySettingsStore.currentSettings()
        if (kind.equals("home", ignoreCase = true)) {
            val seeded = arrivalEvaluator.seedBaseline("home", System.currentTimeMillis())
            runCatching { privacySettingsStore.saveWifiAnchorState(seeded) }
        }
        refreshCurrentWifiNow()
        return Result.success(if (kind == "home") "家" else "公司")
    }

    suspend fun clearWifiAnchor(kind: String) {
        privacySettingsStore.update { cur ->
            when (kind.lowercase()) {
                "home" -> cur.copy(homeWifiAnchorHash = "", homeWifiAnchorLabel = "")
                "work" -> cur.copy(workWifiAnchorHash = "", workWifiAnchorLabel = "")
                else -> cur
            }
        }
        latestSettings = privacySettingsStore.currentSettings()
        refreshCurrentWifiNow()
    }

    private fun updateFromLiveWifi(
        isWifiConnected: Boolean,
        rawSsid: String?,
    ): WifiAnchorSnapshot {
        val nowMs = System.currentTimeMillis()
        val settings = latestSettings
        val next = WifiAnchorMatcher.matchAnchor(
            isWifiConnected = isWifiConnected,
            rawSsid = rawSsid,
            settings = settings,
            nowMs = nowMs,
        )
        val prev = _snapshot.value
        _snapshot.value = next

        val anchorChanged = prev.matchedAnchor != next.matchedAnchor ||
            (settings.lifeSignalDetailLevel == LifeSignalDetailLevel.FULL_RAW && prev.currentSsid != next.currentSsid)

        val decision = arrivalEvaluator.evaluateSample(next.matchedAnchor, nowMs)
        if (decision.shouldPersistState) {
            scope.launch {
                runCatching {
                    privacySettingsStore.saveWifiAnchorState(
                        PersistedWifiAnchorState(
                            lastConfirmedAnchor = decision.persistedAnchor,
                            lastLeftHomeAtMs = decision.persistedLeftHomeAtMs,
                        ),
                    )
                }
            }
        }

        if (decision.shouldScheduleHomeArrival) {
            homeArrivalConfirmJob?.cancel()
            homeArrivalConfirmJob = scope.launch {
                delay(HOME_ARRIVAL_ANTI_FLAP_MS)
                if (_snapshot.value.matchedAnchor == "home" && !arrivalEvaluator.isHomeConfirmed()) {
                    val confirmed = arrivalEvaluator.confirmHomeArrived()
                    runCatching { privacySettingsStore.saveWifiAnchorState(confirmed) }
                    if (latestSettings.systemContextSignalsEnabled) {
                        runCatching { onHomeArrivedCallback?.invoke() }
                    }
                }
            }
        } else if (next.matchedAnchor != "home") {
            homeArrivalConfirmJob?.cancel()
        }

        if (anchorChanged && settings.systemContextSignalsEnabled) {
            scope.launch {
                runCatching { onSnapshotChangedCallback?.invoke(next) }
            }
        }
        return next
    }

    @Suppress("DEPRECATION")
    private fun readFallbackWifiSsid(): String {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine) return ""
        return runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            WifiAnchorMatcher.normalizeSsid(wm?.connectionInfo?.ssid)
        }.getOrDefault("")
    }

    companion object {
        const val HOME_ARRIVAL_ANTI_FLAP_MS = 1_200L // < 2s instant home arrival while resisting brief flaps
    }
}
