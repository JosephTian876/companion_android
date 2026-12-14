package com.companion.space.core.signals

import com.companion.space.core.model.LifeSignalCardPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory 20-item RingBuffer backing 「本地通知实验室 (Local Notification Lab)」.
 *
 * STRICT PRIVACY & STORAGE INVARIANT:
 * - Zero disk writes (never persisted to Room, SharedPreferences, DataStore, or files).
 * - Automatically clears all entries when the Lab screen closes (`setLabActive(false)`).
 * - Schema-only diagnostic report exports ONLY package names, extraction tier, extras key names,
 *   character lengths, and matched rule/stage — ZERO raw notification text values!
 */
object LocalNotificationLabBuffer {

    const val MAX_CAPACITY = 20

    private val lock = Any()
    private val ring = ArrayDeque<NotificationLabEntry>(MAX_CAPACITY)
    private val idCounter = AtomicLong(1L)
    private val labActive = AtomicBoolean(false)

    private val _entries = MutableStateFlow<List<NotificationLabEntry>>(emptyList())
    val entries: StateFlow<List<NotificationLabEntry>> = _entries.asStateFlow()

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = false
        explicitNulls = false
    }

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    private var generation = 0L

    fun isLabActive(): Boolean = labActive.get()

    fun currentSession(): Long? = synchronized(lock) { generation.takeIf { labActive.get() } }

    fun setLabActive(active: Boolean) = synchronized(lock) {
        if (labActive.getAndSet(active) == active) return@synchronized
        clear()
    }

    fun record(
        extracted: TieredExtractedNotification,
        signal: ExtractedLifeSignal?,
        projected: LifeSignalCardPayload?,
        detailLevelWire: String,
        throttleOutcome: ThrottleOutcome,
        isSimulated: Boolean = false,
        session: Long? = currentSession(),
    ) {
        if (session == null) return

        val previewJson = if (projected != null) {
            runCatching { prettyJson.encodeToString(projected) }.getOrDefault("{}")
        } else {
            "{}"
        }
        val entry = NotificationLabEntry(
            id = idCounter.getAndIncrement(),
            capturedAtMs = extracted.input.postTimeMs,
            packageName = extracted.input.packageName,
            appLabel = LifeCardRuleRegistry.resolveAppLabel(
                extracted.input.packageName,
                extracted.input.appLabel,
            ),
            tier = extracted.tier,
            hasCustomRemoteViewsFallback = extracted.hasCustomRemoteViewsFallback,
            detectedExtrasKeys = extracted.detectedExtrasKeys.take(24),
            titleLength = extracted.primaryTitle.length,
            textLength = extracted.primaryText.length,
            matchedRuleKind = signal?.kind ?: "unmatched",
            matchedStage = signal?.stage ?: "-",
            detailLevelWire = detailLevelWire,
            projectedPayload = projected,
            projectedJsonPreview = previewJson,
            throttleOutcome = throttleOutcome,
            isSimulated = isSimulated,
        )

        synchronized(lock) {
            if (!labActive.get() || generation != session) return
            while (ring.size >= MAX_CAPACITY) {
                ring.removeFirst()
            }
            ring.addLast(entry)
            _entries.value = ring.toList().asReversed()
        }
    }

    fun clear() {
        synchronized(lock) {
            generation++
            ring.clear()
            _entries.value = emptyList()
        }
    }

    /**
     * Generates a 100% schema-only diagnostic report (packageName, tier, extras key names,
     * title/text lengths, matched rule & throttle decision — ZERO raw text/PII values!).
     */
    fun buildSchemaOnlyDiagnosticReport(entriesList: List<NotificationLabEntry> = _entries.value): String {
        if (entriesList.isEmpty()) {
            return "Companion Space · 本地通知实验室结构诊断（暂无样本）"
        }
        return buildString {
            appendLine("=== Companion Space · 本地通知实验室（仅结构脱敏报告 · 零原文） ===")
            appendLine("样本数: ${entriesList.size} / $MAX_CAPACITY")
            entriesList.forEachIndexed { idx, item ->
                val ts = runCatching {
                    Instant.ofEpochMilli(item.capturedAtMs)
                        .atZone(ZoneId.systemDefault())
                        .format(timeFormatter)
                }.getOrDefault("--:--:--")
                appendLine()
                appendLine("[#${idx + 1}] $ts | pkg=${item.packageName} | tier=${item.tier.wireValue} | sim=${item.isSimulated}")
                appendLine("  rule=${item.matchedRuleKind}/${item.matchedStage} | level=${item.detailLevelWire} | remoteViewsFallback=${item.hasCustomRemoteViewsFallback}")
                appendLine("  lengths: titleLen=${item.titleLength}, textLen=${item.textLength}")
                appendLine("  throttle: ${item.throttleOutcome.decision.name}")
                appendLine("  extrasKeys(${item.detectedExtrasKeys.size}): ${item.detectedExtrasKeys.joinToString(", ")}")
            }
        }.trimEnd()
    }

    /**
     * Offline simulator sample cards for 1-tap testing in 「本地通知实验室」.
     */
    data class SimulatorSample(
        val id: String,
        val chipLabel: String,
        val inputFactory: (nowMs: Long) -> RawNotificationInput,
    )

    val OFFLINE_SIMULATOR_SAMPLES: List<SimulatorSample> = listOf(
        SimulatorSample(
            id = "rail_12306",
            chipLabel = "12306 高铁",
            inputFactory = { now ->
                RawNotificationInput(
                    notificationKey = "sim:12306:$now",
                    packageName = "com.MobileTicket",
                    appLabel = "铁路12306",
                    isOngoing = false,
                    postTimeMs = now,
                    title = "高铁G102 正在检票",
                    text = "上海虹桥→北京南，05车12A，8B检票口，约15分钟后发车，票价¥553.00",
                    detectedExtrasKeys = listOf("android.title", "android.text"),
                )
            },
        ),
        SimulatorSample(
            id = "amap_hyperos",
            chipLabel = "高德 HyperOS",
            inputFactory = { now ->
                RawNotificationInput(
                    notificationKey = "sim:amap:nav",
                    packageName = "com.autonavi.minimap",
                    appLabel = "高德地图",
                    isOngoing = true,
                    postTimeMs = now,
                    miuiFocusParamJson = """{"param_v2":{"business":"amap_nav","ticker":"前往静安嘉里中心 剩余12分钟","baseInfo":{"title":"前往静安嘉里中心","subTitle":"前方500米右转 · 剩余12分钟"},"progressInfo":{"progress":62}}}""",
                    detectedExtrasKeys = listOf("miui.focus.param", "android.title"),
                )
            },
        ),
        SimulatorSample(
            id = "luckin_pickup",
            chipLabel = "瑞幸取餐码",
            inputFactory = { now ->
                RawNotificationInput(
                    notificationKey = "sim:luckin:$now",
                    packageName = "com.lucky.luckyclient",
                    appLabel = "瑞幸咖啡",
                    isOngoing = false,
                    postTimeMs = now,
                    title = "您的生椰拿铁已制作完成",
                    text = "取餐码 A218，请前往吧台取餐，实付¥16.80",
                    detectedExtrasKeys = listOf("android.title", "android.text"),
                )
            },
        ),
        SimulatorSample(
            id = "meituan_a16",
            chipLabel = "美团 A16 进度",
            inputFactory = { now ->
                RawNotificationInput(
                    notificationKey = "sim:meituan:delivery",
                    packageName = "com.sankuai.meituan.takeoutnew",
                    appLabel = "美团外卖",
                    isOngoing = true,
                    postTimeMs = now,
                    title = "【老乡鸡】骑手配送中",
                    text = "预计还有8分钟送达，请留意电话",
                    shortCriticalText = "8分钟送达",
                    progress = 72,
                    progressMax = 100,
                    hasProgressSegments = true,
                    progressSegmentsCount = 3,
                    detectedExtrasKeys = listOf(
                        "android.title",
                        "android.text",
                        "android.shortCriticalText",
                        "android.progress",
                        "android.progressMax",
                        "android.progressSegments",
                    ),
                )
            },
        ),
        SimulatorSample(
            id = "cainiao_parcel",
            chipLabel = "菜鸟取件码",
            inputFactory = { now ->
                RawNotificationInput(
                    notificationKey = "sim:cainiao:$now",
                    packageName = "com.cainiao.wireless",
                    appLabel = "菜鸟",
                    isOngoing = false,
                    postTimeMs = now,
                    title = "包裹已到达菜鸟驿站",
                    text = "凭取件码 12-3-4058 到南门菜鸟驿站领取",
                    detectedExtrasKeys = listOf("android.title", "android.text"),
                )
            },
        ),
        SimulatorSample(
            id = "weather_alert",
            chipLabel = "天气预警",
            inputFactory = { now ->
                RawNotificationInput(
                    notificationKey = "sim:weather:$now",
                    packageName = "com.nowcasting.activity",
                    appLabel = "彩云天气",
                    isOngoing = false,
                    postTimeMs = now,
                    title = "大风蓝色预警信号",
                    text = "气象台发布大风蓝色预警，预计未来6小时阵风可达7-8级，出行注意防范",
                    detectedExtrasKeys = listOf("android.title", "android.text"),
                )
            },
        ),
        SimulatorSample(
            id = "didi_ride",
            chipLabel = "滴滴打车",
            inputFactory = { now ->
                RawNotificationInput(
                    notificationKey = "sim:didi:ride",
                    packageName = "com.sdu.didi.psnger",
                    appLabel = "滴滴出行",
                    isOngoing = true,
                    postTimeMs = now,
                    title = "快车司机正在赶来接驾",
                    text = "车牌沪A·D8821，距您约4分钟，前往虹桥火车站",
                    detectedExtrasKeys = listOf("android.title", "android.text"),
                )
            },
        ),
    )
}
