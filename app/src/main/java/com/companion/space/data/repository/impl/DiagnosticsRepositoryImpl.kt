package com.companion.space.data.repository.impl

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.discovery.NetworkReconnectMonitor
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.model.DiagnosticActionType
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiagnosticStatus
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.network.CompanionEventsSocket
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.IoHostValidator
import com.companion.space.core.preferences.MapFeatureMode
import com.companion.space.core.preferences.ServerCapabilityCache
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultReadResult
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.DiagnosticsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DiagnosticsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository,
    private val tokenVault: ResilientTokenVault,
    private val apiClient: GatewayApiClient,
    private val hostValidator: IoHostValidator,
    private val networkReconnectMonitor: NetworkReconnectMonitor,
    private val systemPermissionChecker: SystemPermissionChecker,
    private val healthConnectBridge: HealthConnectBridge,
    private val serverCapabilityCache: ServerCapabilityCache,
    private val eventsSocket: CompanionEventsSocket? = null,
) : DiagnosticsRepository {

    constructor(
        context: Context,
        privacySettingsStore: PrivacySettingsStore,
        authRepository: AuthRepository,
        tokenVault: ResilientTokenVault,
        apiClient: GatewayApiClient,
        hostValidator: IoHostValidator,
        networkReconnectMonitor: NetworkReconnectMonitor,
        systemPermissionChecker: SystemPermissionChecker,
        healthConnectBridge: HealthConnectBridge,
    ) : this(
        context = context,
        privacySettingsStore = privacySettingsStore,
        authRepository = authRepository,
        tokenVault = tokenVault,
        apiClient = apiClient,
        hostValidator = hostValidator,
        networkReconnectMonitor = networkReconnectMonitor,
        systemPermissionChecker = systemPermissionChecker,
        healthConnectBridge = healthConnectBridge,
        serverCapabilityCache = ServerCapabilityCache(),
    )

    override suspend fun runFullChainHealthCheck(): List<DiagnosticCheckItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<DiagnosticCheckItem>()
        val settings = privacySettingsStore.currentSettings()
        val pairing = settings.pairingId
        val baseUrl = settings.gatewayBaseUrl.trim()

        // 1. Network Transport
        val online = networkReconnectMonitor.isOnline.value
        items += DiagnosticCheckItem(
            id = "network_transport",
            title = "网络连接状态",
            status = if (online) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
            detail = if (online) "当前链路：${networkReconnectMonitor.currentTransportLabel()}" else "设备离线，请检查 Wi-Fi、移动网络或 Tailscale",
            actionHint = if (online) "" else "请打开网络连接或确认 Tailscale 已启用",
        )

        // 2. Private Network Security & DNS Validation (on Dispatchers.IO)
        if (baseUrl.isBlank()) {
            items += DiagnosticCheckItem(
                id = "dns_policy",
                title = "网关地址与安全策略",
                status = DiagnosticStatus.WARN,
                detail = "尚未配置网关地址",
                actionHint = "请前往配对页扫码或手动填写网关地址",
            )
        } else {
            val t0 = System.currentTimeMillis()
            val validated = hostValidator.validateUrl(baseUrl)
            val latency = System.currentTimeMillis() - t0
            items += if (validated.isSuccess) {
                DiagnosticCheckItem(
                    id = "dns_policy",
                    title = "网关地址与安全策略",
                    status = DiagnosticStatus.PASS,
                    detail = "地址格式与连接策略通过",
                    latencyMs = latency,
                )
            } else {
                DiagnosticCheckItem(
                    id = "dns_policy",
                    title = "网关地址与安全策略",
                    status = DiagnosticStatus.FAIL,
                    detail = validated.exceptionOrNull()?.message ?: "地址未通过安全校验",
                    latencyMs = latency,
                    actionHint = "公网请使用 HTTPS，局域网/Tailscale 可使用私网 HTTP",
                )
            }
        }

        // 3. Gateway /health
        if (baseUrl.isNotBlank()) {
            val t0 = System.currentTimeMillis()
            val health = apiClient.fetchHealth(baseUrl)
            val latency = System.currentTimeMillis() - t0
            items += when (health) {
                is GatewayResult.Success -> {
                    val data = health.data
                    val modeTag = if (data.isV2) "Gateway v2 (${data.apiVersion})" else "Gateway v1 (${data.apiVersion} 兼容)"
                    DiagnosticCheckItem(
                        id = "gateway_health",
                        title = "网关连通性 (/health)",
                        status = DiagnosticStatus.PASS,
                        detail = "$modeTag · 路径 ${data.executionPath.ifBlank { "normal" }}",
                        latencyMs = latency,
                    )
                }
                is GatewayResult.Error -> DiagnosticCheckItem(
                    id = "gateway_health",
                    title = "网关连通性 (/health)",
                    status = DiagnosticStatus.FAIL,
                    detail = health.message,
                    latencyMs = latency,
                    actionHint = "请确认桌面端服务与移动网关端口已启动且处于同一局域网/Tailscale",
                )
            }
        } else {
            items += DiagnosticCheckItem(
                id = "gateway_health",
                title = "网关连通性 (/health)",
                status = DiagnosticStatus.SKIPPED,
                detail = "未配置网关地址，已跳过检测",
            )
        }

        // 4. Hardware Token Vault Health
        items += when (val vaultRes = tokenVault.readTokens(useCache = false)) {
            is VaultReadResult.Success -> {
                val hasSession = !vaultRes.value.sessionToken.isNullOrBlank()
                val hasRefresh = !vaultRes.value.refreshToken.isNullOrBlank()
                DiagnosticCheckItem(
                    id = "token_vault",
                    title = "本地硬件加密凭证库",
                    status = if (hasSession) DiagnosticStatus.PASS else DiagnosticStatus.WARN,
                    detail = when {
                        hasSession && hasRefresh -> "AES-256-GCM 正常（已持有 30 天滑动续期凭证）"
                        hasSession -> "AES-256-GCM 正常（v1 会话凭证）"
                        else -> "密钥库可读，但尚未完成配对登录"
                    },
                )
            }
            VaultReadResult.Empty -> DiagnosticCheckItem(
                id = "token_vault",
                title = "本地硬件加密凭证库",
                status = DiagnosticStatus.WARN,
                detail = "尚未存储配对凭证",
                actionHint = "请扫码配对以生成加密凭证",
            )
            is VaultReadResult.TransientError -> DiagnosticCheckItem(
                id = "token_vault",
                title = "本地硬件加密凭证库",
                status = DiagnosticStatus.WARN,
                detail = "系统密钥库暂时繁忙，已完整保留密文等待自动重试",
                actionHint = "解锁屏幕或稍后点击重试即可恢复，无需重新配对",
            )
            is VaultReadResult.PermanentlyInvalidated -> DiagnosticCheckItem(
                id = "token_vault",
                title = "本地硬件加密凭证库",
                status = DiagnosticStatus.FAIL,
                detail = "系统安全密钥已永久失效（如重置锁屏凭证）",
                actionHint = "请重新扫码配对",
            )
        }

        // 5. Authenticated /status & capabilities
        val token = authRepository.getActiveSessionToken()
        if (pairing != authRepository.authState.value.pairingId || baseUrl != authRepository.getGatewayBaseUrl()) {
            return@withContext items
        }
        var mapAvailable: Boolean? = null
        if (baseUrl.isNotBlank() && !token.isNullOrBlank()) {
            val t0 = System.currentTimeMillis()
            val statusRes = apiClient.fetchStatus(baseUrl, token)
            val latency = System.currentTimeMillis() - t0
            items += when (statusRes) {
                is GatewayResult.Success -> {
                    if (!authRepository.confirmStatus(pairing, statusRes.data)) return@withContext items
                    serverCapabilityCache.updateFromStatus(baseUrl, statusRes.data)
                    val caps = statusRes.data.capabilities
                    mapAvailable = statusRes.data.map.available || caps.map
                    val enabledCaps = buildList {
                        if (caps.presence) add("实时状态")
                        if (caps.moment) add("此刻直传")
                        if (caps.lifeSignals == true) add("生活卡片")
                        if (caps.map || statusRes.data.map.available) add("陪伴地图")
                        if (caps.call || statusRes.data.together.ready) add("一起看/连线")
                        if (caps.games || statusRes.data.games.ready) add("双人游戏")
                    }.joinToString(" / ").ifBlank { "基础陪伴服务" }
                    DiagnosticCheckItem(
                        id = "gateway_auth_status",
                        title = "会话鉴权与能力探测 (/status)",
                        status = DiagnosticStatus.PASS,
                        detail = "已鉴权 · 可用能力：$enabledCaps",
                        latencyMs = latency,
                    )
                }
                is GatewayResult.Error -> DiagnosticCheckItem(
                    id = "gateway_auth_status",
                    title = "会话鉴权与能力探测 (/status)",
                    status = DiagnosticStatus.FAIL,
                    detail = statusRes.message,
                    latencyMs = latency,
                    actionHint = if (statusRes.httpCode == 401) "请尝试刷新会话或重新扫码配对" else "请检查服务端状态",
                )
            }
        } else {
            items += DiagnosticCheckItem(
                id = "gateway_auth_status",
                title = "会话鉴权与能力探测 (/status)",
                status = DiagnosticStatus.SKIPPED,
                detail = "未持有有效会话凭证，已跳过",
            )
        }

        val connected = eventsSocket?.isConnected?.value == true &&
            eventsSocket.currentBaseUrlSnapshot().trimEnd('/') == baseUrl.trimEnd('/')
        items += DiagnosticCheckItem(
            id = "realtime_connection",
            title = "实时连接",
            status = when {
                connected -> DiagnosticStatus.PASS
                token.isNullOrBlank() -> DiagnosticStatus.SKIPPED
                else -> DiagnosticStatus.WARN
            },
            detail = when {
                connected -> "当前小屋实时通道已连接"
                token.isNullOrBlank() -> "完成配对后可查看实时状态"
                else -> "实时通道未连接，仍可手动刷新"
            },
        )

        val clockSkewSec = eventsSocket?.latestClockSkewSeconds()
        if (clockSkewSec != null) {
            val absSkew = kotlin.math.abs(clockSkewSec)
            val skewMinutes = (absSkew / 60L).coerceAtLeast(1L)
            items += DiagnosticCheckItem(
                id = "clock_skew",
                title = "设备与小屋时钟同步",
                status = when {
                    absSkew >= 600L -> DiagnosticStatus.FAIL
                    absSkew >= 300L -> DiagnosticStatus.WARN
                    else -> DiagnosticStatus.PASS
                },
                detail = when {
                    absSkew >= 600L -> "手机与电脑时钟相差约 ${skewMinutes} 分钟（已超过 10 分钟安全窗口，定位与动态上报会被拒）"
                    absSkew >= 300L -> "手机与电脑时钟相差约 ${skewMinutes} 分钟，接近 10 分钟校验上限"
                    else -> "时钟偏差在安全范围内（${absSkew} 秒）"
                },
                actionHint = if (absSkew >= 300L) "请在手机与电脑系统设置中开启「自动设置日期与时间」" else "",
            )
        }

        // 6. Companion Map Proxy (/map/health) — strictly skipped without network call when map is disabled!
        val effectiveMapEnabled = settings.mapFeatureMode.resolveEffectiveEnabled(mapAvailable == true)
        if (pairing != authRepository.authState.value.pairingId) return@withContext items
        if (!effectiveMapEnabled) {
            items += DiagnosticCheckItem(
                id = "map_companion",
                title = "陪伴地图服务",
                status = DiagnosticStatus.SKIPPED,
                detail = when (settings.mapFeatureMode) {
                    MapFeatureMode.PURE_COMPANION -> "已跳过（当前为纯陪伴模式）"
                    else -> if (mapAvailable == null) "本次未能确认地图状态" else "小屋未启用地图，不影响基础陪伴"
                },
                requiresExtensions = setOf("world_map"),
            )
        } else if (baseUrl.isNotBlank() && !token.isNullOrBlank()) {
            val t0 = System.currentTimeMillis()
            val mapHealth = apiClient.fetchMapHealth(baseUrl, token)
            val latency = System.currentTimeMillis() - t0
            items += when (mapHealth) {
                is GatewayResult.Success -> DiagnosticCheckItem(
                    id = "map_companion",
                    title = "陪伴地图服务 (/map/health)",
                    status = DiagnosticStatus.PASS,
                    detail = "陪伴地图服务运行正常",
                    latencyMs = latency,
                    requiresExtensions = setOf("world_map"),
                )
                is GatewayResult.Error -> DiagnosticCheckItem(
                    id = "map_companion",
                    title = "陪伴地图服务 (/map/health)",
                    status = DiagnosticStatus.WARN,
                    detail = when (mapHealth.httpCode) {
                        401, 403 -> "本次没有访问地图的权限，请检查配对"
                        404, 405 -> "当前小屋不支持这个地图入口"
                        else -> "暂时无法确认地图状态，请稍后重试"
                    },
                    latencyMs = latency,
                    requiresExtensions = setOf("world_map"),
                )
            }
        } else {
            items += DiagnosticCheckItem(
                id = "map_companion",
                title = "陪伴地图服务",
                status = DiagnosticStatus.SKIPPED,
                detail = "未配对登录，已跳过地图探测",
                requiresExtensions = setOf("world_map"),
            )
        }

        // 7. OS Keep-Alive & Permissions
        val perms = runCatching { systemPermissionChecker.checkAll() }.getOrNull()
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryExempt = perms?.isIgnoringBatteryOptimizations
            ?: runCatching { pm?.isIgnoringBatteryOptimizations(context.packageName) == true }.getOrDefault(false)
        val hasFineLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasNotif = perms?.hasNotificationPermission
            ?: (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

        val background = settings.allowsBackgroundLocationWork()
        val needsLocation = settings.locationSharingEnabled && perms?.hasLocationPermission != true && !hasFineLoc
        val needsNotification = background && !hasNotif
        val needsBattery = background && !batteryExempt
        val keepAliveAction = when {
            needsLocation -> DiagnosticActionType.REQUEST_LOCATION to "授予定位"
            needsNotification -> DiagnosticActionType.REQUEST_NOTIFICATION to "开启通知"
            needsBattery -> DiagnosticActionType.REQUEST_BATTERY_EXEMPTION to "检查后台权限"
            else -> null
        }
        val summary = when {
            !settings.locationSharingEnabled -> "未启用位置共享，无需补充定位权限"
            needsLocation -> "当前位置共享缺少定位权限"
            !background -> "仅在应用前台使用定位"
            needsNotification -> "持续共享的状态通知不可见"
            needsBattery -> "系统可能限制持续后台更新"
            else -> "当前模式所需的权限已就绪"
        }
        items += DiagnosticCheckItem(
            id = "permissions_keepalive",
            title = "位置共享和后台权限",
            status = when {
                keepAliveAction != null -> DiagnosticStatus.WARN
                !settings.locationSharingEnabled -> DiagnosticStatus.SKIPPED
                else -> DiagnosticStatus.PASS
            },
            detail = summary,
            actionType = keepAliveAction?.first,
            actionLabel = keepAliveAction?.second.orEmpty(),
        )

        // 8. Health Connect Service & Permissions
        val hcAvailable = runCatching { healthConnectBridge.isAvailable() }.getOrDefault(false)
        val hasHcPerm = perms?.hasHealthConnectPermission == true
        items += DiagnosticCheckItem(
            id = "health_connect",
            title = "系统健康连接 (Health Connect)",
            status = when {
                !settings.healthConnectEnabled -> DiagnosticStatus.SKIPPED
                hcAvailable && hasHcPerm -> DiagnosticStatus.PASS
                hcAvailable -> DiagnosticStatus.WARN
                else -> DiagnosticStatus.WARN
            },
            detail = when {
                !settings.healthConnectEnabled -> "健康作息守护当前处于关闭状态（可在隐私设置按需开启）"
                hcAvailable && hasHcPerm -> "服务可用且已授予读取权限（支持步数/睡眠/心率融合）"
                hcAvailable -> "服务可用，但尚未授予健康连接读取权限"
                else -> "当前设备未启用 Health Connect，将自动优先使用本机硬件计步"
            },
            actionHint = if (settings.healthConnectEnabled && hcAvailable && !hasHcPerm) {
                "点击下方按钮前往系统健康连接授予读取权限"
            } else {
                ""
            },
            actionType = if (settings.healthConnectEnabled && hcAvailable && !hasHcPerm) {
                DiagnosticActionType.REQUEST_HEALTH_CONNECT
            } else {
                null
            },
            actionLabel = if (settings.healthConnectEnabled && hcAvailable && !hasHcPerm) "授权健康连接" else "",
        )

        // 9. Activity Recognition & Hardware Step Counter Sensor
        val hasStepSensor = perms?.hasStepCounterSensor == true
        val hasActivityPerm = perms?.hasActivityRecognitionPermission == true
        val stepsRequested = settings.allowsHardwareStepTracking
        items += DiagnosticCheckItem(
            id = "hardware_step_counter",
            title = "运动权限与硬件计步器",
            status = when {
                !stepsRequested -> DiagnosticStatus.SKIPPED
                !hasStepSensor -> DiagnosticStatus.WARN
                hasActivityPerm -> DiagnosticStatus.PASS
                settings.healthConnectEnabled || settings.locationSharingEnabled -> DiagnosticStatus.WARN
                else -> DiagnosticStatus.SKIPPED
            },
            detail = when {
                !stepsRequested -> "未选择本机计步"
                !hasStepSensor -> "未检测到硬件计步传感器，可按需选择系统健康连接"
                hasActivityPerm -> "硬件计步器就绪，运动与健身权限已授权"
                else -> "已检测到硬件计步传感器，但尚未授予「运动与健身」权限"
            },
            actionHint = if (stepsRequested && hasStepSensor && !hasActivityPerm) {
                "授予运动与健身权限后，即可零依赖本机精准计步并提升静止省电识别"
            } else {
                ""
            },
            actionType = if (stepsRequested && hasStepSensor && !hasActivityPerm) {
                DiagnosticActionType.REQUEST_ACTIVITY_RECOGNITION
            } else {
                null
            },
            actionLabel = if (stepsRequested && hasStepSensor && !hasActivityPerm) "授权本机计步" else "",
        )

        // 10. Media Notification Listener (Now Playing)
        val hasNotifListener = perms?.hasNotificationListenerPermission == true
        items += DiagnosticCheckItem(
            id = "media_notification_listener",
            title = "媒体通知读取权限（正在听的歌）",
            status = when {
                !settings.nowPlayingEnabled -> DiagnosticStatus.SKIPPED
                hasNotifListener -> DiagnosticStatus.PASS
                else -> DiagnosticStatus.WARN
            },
            detail = when {
                !settings.nowPlayingEnabled -> "「正在听的歌」默认关闭，未申请媒体监听权限"
                hasNotifListener -> "已开启媒体读取权限，可实时同步歌名与歌手（不读聊天内容）"
                else -> "已开启「正在听的歌」，但系统通知读取权限尚未授予"
            },
            actionHint = if (settings.nowPlayingEnabled && !hasNotifListener) {
                "前往系统通知使用权开启「陪伴空间」即可同步正在播放的音乐"
            } else {
                ""
            },
            actionType = if (settings.nowPlayingEnabled && !hasNotifListener) {
                DiagnosticActionType.OPEN_NOTIFICATION_LISTENER
            } else {
                null
            },
            actionLabel = if (settings.nowPlayingEnabled && !hasNotifListener) "开启媒体读取" else "",
        )

        // 11. App Usage Access Permission (Foreground Activity)
        val hasUsageStats = perms?.hasUsageAccessPermission == true
        items += DiagnosticCheckItem(
            id = "usage_access_stats",
            title = "应用使用情况统计权限",
            status = when {
                !settings.foregroundActivityEnabled -> DiagnosticStatus.SKIPPED
                hasUsageStats -> DiagnosticStatus.PASS
                else -> DiagnosticStatus.WARN
            },
            detail = when {
                !settings.foregroundActivityEnabled -> "「当前在忙什么」默认关闭，未申请应用使用统计权限"
                hasUsageStats -> "已开启应用使用情况权限，隐私脱敏规则正常生效"
                else -> "已开启「当前在忙什么」，但尚未在系统设置中授予使用情况访问权限"
            },
            actionHint = if (settings.foregroundActivityEnabled && !hasUsageStats) {
                "点击下方按钮前往系统「使用情况访问权限」开启「陪伴空间」"
            } else {
                ""
            },
            actionType = if (settings.foregroundActivityEnabled && !hasUsageStats) {
                DiagnosticActionType.OPEN_USAGE_ACCESS
            } else {
                null
            },
            actionLabel = if (settings.foregroundActivityEnabled && !hasUsageStats) "开启统计权限" else "",
        )

        items
    }

    override fun formatSanitizedReport(items: List<DiagnosticCheckItem>): String = buildString {
        appendLine("陪伴空间 · 连接诊断")
        appendLine("Android API " + Build.VERSION.SDK_INT)
        for (item in items) {
            // Fixed local fields only. A gateway may echo personal data in its error details.
            append(item.status.name)
            append(" · ")
            append(item.id)
            item.latencyMs?.let { append(" · $it ms") }
            appendLine()
        }
    }.trimEnd()
}
