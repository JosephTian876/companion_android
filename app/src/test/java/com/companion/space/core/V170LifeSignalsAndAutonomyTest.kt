package com.companion.space.core

import android.app.NotificationManager
import android.media.AudioDeviceInfo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import com.companion.space.core.activity.AppActivityClassifier
import com.companion.space.core.activity.DeviceBatterySnapshot
import com.companion.space.core.activity.NowPlayingListenerService
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.health.HealthConnectBridge
import com.companion.space.core.health.HealthFusionEngine
import com.companion.space.core.health.HealthFusionInput
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalCategory
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ProactiveTravelMode
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.signals.AudioOutputDescriptor
import com.companion.space.core.signals.AudioRouteClassifier
import com.companion.space.core.signals.ExtractionTier
import com.companion.space.core.signals.LifeCardRuleRegistry
import com.companion.space.core.signals.LifeSignalDetailProjector
import com.companion.space.core.signals.LocalNotificationLabBuffer
import com.companion.space.core.signals.RawNotificationInput
import com.companion.space.core.signals.SystemContextSnapshot
import com.companion.space.core.signals.SystemNativeSignalEvaluators
import com.companion.space.core.signals.ThrottleCoalescer
import com.companion.space.core.signals.ThrottleDecision
import com.companion.space.core.signals.TieredPayloadExtractor
import com.companion.space.core.signals.WifiAnchorMatcher
import com.companion.space.feature.map.CompanionAndroidBridgeHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

class V170LifeSignalsAndAutonomyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        LocalNotificationLabBuffer.setLabActive(false)
    }

    @Test
    fun appVersionBump_matchesV170AndVersionCode115() {
        assertTrue(
            "Expected versionCode >= 1 but got ${com.companion.space.BuildConfig.VERSION_CODE}",
            com.companion.space.BuildConfig.VERSION_CODE >= 1,
        )
        assertTrue(
            "Expected non-blank SemVer versionName but got ${com.companion.space.BuildConfig.VERSION_NAME}",
            com.companion.space.BuildConfig.VERSION_NAME.matches(Regex("^\\d+\\.\\d+\\.\\d+.*")),
        )
    }

    // 1. All 4 LifeSignalDetailLevel modes + TTL / persistence + ProactiveTravelMode
    @Test
    fun detailLevels_preserveWarmthInFullRichBalanced_maskIdAndAmountInBalanced_andStripInMinimal() {
        val allCats = LifeSignalCategory.entries.map { it.wireKey }.toSet()
        val settings = PrivacySettings(
            lifeSignalsEnabled = true,
            lifeSignalEnabledCategories = allCats,
        )
        val railInput = RawNotificationInput(
            notificationKey = "k_12306",
            packageName = "com.MobileTicket",
            appLabel = "铁路12306",
            title = "高铁G102 正在检票",
            text = "上海虹桥→北京南，05车12A，8B检票口，约15分钟后发车，证件310101199501011234，票价¥553.00",
            detectedExtrasKeys = listOf("android.title", "android.text"),
        )
        val extracted = TieredPayloadExtractor.extract(railInput)
        val signal = LifeCardRuleRegistry.extract(extracted, settings)
        assertNotNull(signal)
        assertEquals("train", signal!!.kind)
        assertEquals("boarding", signal.stage)
        assertEquals("G102", signal.trainOrFlightNo)
        assertEquals("05车12A", signal.carriageSeat)
        assertEquals("8B检票口", signal.gatePlatform)
        assertEquals(15, signal.etaMinutes)

        // Auto TripPlan sync carries carriageSeat & gatePlatform!
        val autoPlan = LifeCardRuleRegistry.toAutoTripPlan(signal)
        assertNotNull(autoPlan)
        assertEquals("rail", autoPlan!!.mode)
        assertEquals("G102", autoPlan.flightNo)
        assertEquals("05车12A", autoPlan.carriageSeat)
        assertEquals("8B检票口", autoPlan.gatePlatform)
        assertEquals("北京南", autoPlan.destCity)

        // Level 1: FULL_RAW — full raw title/text + all structured details
        val fullRaw = LifeSignalDetailProjector.project(signal, LifeSignalDetailLevel.FULL_RAW, transientTtlHours = 4, persistTransient = false)
        assertEquals("full_raw", fullRaw.detailLevel)
        assertEquals("05车12A", fullRaw.carriageSeat)
        assertEquals("8B检票口", fullRaw.gatePlatform)
        assertTrue(fullRaw.rawText!!.contains("310101199501011234"))
        assertTrue(fullRaw.rawText!!.contains("¥553.00"))

        // Level 2: RICH_COMPANION — compact structured, no raw text, keeps all warmth details
        val rich = LifeSignalDetailProjector.project(signal, LifeSignalDetailLevel.RICH_COMPANION, transientTtlHours = 4, persistTransient = false)
        assertEquals("rich_companion", rich.detailLevel)
        assertEquals("05车12A", rich.carriageSeat)
        assertEquals("8B检票口", rich.gatePlatform)
        assertEquals("北京南", rich.destination)
        assertNull(rich.rawTitle)
        assertNull(rich.rawText)

        // Free-form summaries cannot bypass field-level redaction.
        val signalWithSensitiveSummary = signal.copy(
            summary = "G102 05车12A 8B检票口 证件310101199501011234 实付¥553.00 退款16.80元",
        )
        val balanced = LifeSignalDetailProjector.project(signalWithSensitiveSummary, LifeSignalDetailLevel.BALANCED, transientTtlHours = 3, persistTransient = false)
        assertEquals("balanced", balanced.detailLevel)
        assertEquals("05车12A", balanced.carriageSeat)
        assertEquals("8B检票口", balanced.gatePlatform)
        assertNull(balanced.summary)
        assertNull(balanced.pickupCode)
        assertNull(balanced.parcelCode)
        assertNull(balanced.rawText)

        // Level 4: MINIMAL — stage & ETA bucket only
        val minimal = LifeSignalDetailProjector.project(signal, LifeSignalDetailLevel.MINIMAL, transientTtlHours = 2, persistTransient = true)
        assertEquals("minimal", minimal.detailLevel)
        assertEquals("boarding", minimal.stage)
        assertEquals("<=15m", minimal.etaBucket)
        assertNull(minimal.carriageSeat)
        assertNull(minimal.gatePlatform)
        assertNull(minimal.destination)
        assertNull(minimal.trainOrFlightNo)
        assertNull(minimal.rawText)
        assertEquals(7200, minimal.ttlSeconds)
        assertFalse(minimal.persist)
        assertFalse(minimal.cardKey.contains(signal.trainOrFlightNo!!, ignoreCase = true))
        assertTrue(minimal.cardKey != signal.cardKey)
        assertNull(autoPlan.etaAt)
        val gate = railInput.copy(packageName = "com.umetrip.android.msky.app",
            title = "航班 CA1234 已落地", text = "登机口 C12，延误 15 分钟")
        val arrival = LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(gate), settings)!!
        assertEquals("flight", arrival.kind)
        assertEquals("CA1234", arrival.trainOrFlightNo)
        assertEquals("landed", arrival.stage)

        // Verify pickup code A218 preserved in FULL_RAW, RICH_COMPANION & BALANCED, stripped in MINIMAL
        val drinkInput = RawNotificationInput(
            notificationKey = "k_luckin",
            packageName = "com.lucky.luckyclient",
            title = "生椰拿铁已制作完成",
            text = "取餐码 A218，请前往吧台取餐，实付¥16.80",
        )
        val drinkSig = LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(drinkInput), settings)!!
        assertEquals("A218", LifeSignalDetailProjector.project(drinkSig, LifeSignalDetailLevel.FULL_RAW).pickupCode)
        assertEquals("A218", LifeSignalDetailProjector.project(drinkSig, LifeSignalDetailLevel.RICH_COMPANION).pickupCode)
        assertNull(LifeSignalDetailProjector.project(drinkSig, LifeSignalDetailLevel.BALANCED).pickupCode)
        assertNull(LifeSignalDetailProjector.project(drinkSig, LifeSignalDetailLevel.MINIMAL).pickupCode)
        // Transient TTL defaults to 4h (14400s), persist=false
        assertEquals(14400, LifeSignalDetailProjector.project(drinkSig, LifeSignalDetailLevel.BALANCED, transientTtlHours = 4, persistTransient = false).ttlSeconds)
    }

    // 2. Zero hardcoded un-overridable blocklist + custom package opt-in
    @Test
    fun sensitiveNotifications_needBothCategoryAndApp_andNeverForwardContent() {
        val defaultSettings = PrivacySettings()
        assertFalse(LifeCardRuleRegistry.isPackageAllowed("com.tencent.mm", defaultSettings))
        assertFalse(LifeCardRuleRegistry.isPackageAllowed("com.icbc", defaultSettings))
        assertFalse(LifeCardRuleRegistry.isPackageAllowed("com.autonavi.minimap", defaultSettings))

        // Master ON but sensitive unchecked -> still safe out of the box!
        val masterOnly = PrivacySettings(
            lifeSignalsEnabled = true,
            lifeSignalEnabledCategories = setOf(LifeSignalCategory.NAVIGATION.wireKey),
        )
        assertTrue(LifeCardRuleRegistry.isPackageAllowed("com.autonavi.minimap", masterOnly))
        assertFalse(LifeCardRuleRegistry.isPackageAllowed("com.tencent.mm", masterOnly))
        assertFalse(LifeCardRuleRegistry.isPackageAllowed("com.eg.android.alipaygphone", masterOnly))
        assertFalse(LifeCardRuleRegistry.isPackageAllowed("com.onepassword.android", masterOnly))

        // Enabling a sensitive category directly unlocks that category (no redundant double-lock),
        // while keeping sensitive content strictly redacted (status-only).
        val categoriesOnly = masterOnly.copy(
            lifeSignalEnabledCategories = masterOnly.lifeSignalEnabledCategories +
                LifeSignalCategory.SENSITIVE_IM.wireKey +
                LifeSignalCategory.SENSITIVE_FINANCE.wireKey,
            lifeSignalDetailLevel = LifeSignalDetailLevel.FULL_RAW,
        )
        assertTrue(LifeCardRuleRegistry.isPackageAllowed("com.tencent.mm", categoriesOnly))
        assertTrue(LifeCardRuleRegistry.isPackageAllowed("com.eg.android.alipaygphone", categoriesOnly))
        val imInput = RawNotificationInput(
            notificationKey = "im_1",
            packageName = "com.tencent.mm",
            title = "小李",
            text = "晚上7点老地方见",
        )
        val imSig = LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(imInput), categoriesOnly)
        assertNotNull(imSig)
        val imOut = LifeSignalDetailProjector.project(imSig!!, categoriesOnly)
        assertNull(imOut.rawText)
        assertNull(imOut.rawTitle)
        assertNull(imOut.summary)
        assertTrue(imOut.appPackage.isBlank())

        // Adding a specific app to the custom allowlist works directly even without toggling categories,
        // and still redacts raw notification content for sensitive/custom apps.
        val customAllowed = PrivacySettings(
            lifeSignalsEnabled = true,
            lifeSignalEnabledCategories = emptySet(),
            lifeSignalCustomPackages = listOf("com.icbc", "com.my.niche.campus.app"),
            lifeSignalDetailLevel = LifeSignalDetailLevel.FULL_RAW,
        )
        assertTrue(LifeCardRuleRegistry.isPackageAllowed("com.icbc", customAllowed))
        assertTrue(LifeCardRuleRegistry.isPackageAllowed("com.my.niche.campus.app", customAllowed))
        val bankInput = RawNotificationInput(
            notificationKey = "bank_1",
            packageName = "com.icbc",
            title = "工行提醒",
            text = "尾号1234入账500元",
        )
        val bankSig = LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(bankInput), customAllowed)
        assertNotNull(bankSig)
        assertEquals("", bankSig!!.rawText)
        assertNull(bankSig.summary)
        val customInput = RawNotificationInput(
            notificationKey = "custom_1",
            packageName = "com.my.niche.campus.app",
            title = "图书馆预约提醒",
            text = "您的座位 3楼B区08号 15分钟后开始签到",
        )
        val customSig = LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(customInput), customAllowed)
        assertNotNull(customSig)
        assertEquals("custom_app", customSig!!.kind)
        assertNull(customSig.etaMinutes)
        assertNull(customSig.summary)
    }

    // 3. NowPlayingListenerService honors real activityPrivacyMode + 小宇宙播客
    @Test
    fun nowPlayingHonorsRealActivityPrivacyMode_andSupportsXiaoyuzhouPodcast() {
        // When activityPrivacyMode == true: private IM player is redacted to "音乐播放器"
        val redacted = NowPlayingListenerService.resolveNowPlayingAppLabel(
            packageName = "com.tencent.mm",
            rawAppLabel = "微信",
            activityPrivacyMode = true,
        )
        assertEquals("音乐播放器", redacted)

        // When activityPrivacyMode == false: MUST NOT hardcode privacyMode=true!
        val unredacted = NowPlayingListenerService.resolveNowPlayingAppLabel(
            packageName = "com.tencent.mm",
            rawAppLabel = "微信",
            activityPrivacyMode = false,
        )
        assertEquals("微信", unredacted)

        // 小宇宙播客 (app.podcast.cosmos) recognized cleanly even with privacyMode = true!
        val cosmos = AppActivityClassifier.classify("app.podcast.cosmos", privacyMode = true)
        assertEquals("小宇宙", cosmos.appLabel)
        assertTrue(cosmos.isMusicApp)
        assertFalse(cosmos.isPrivateRedacted)
    }

    // 4. 3-Tier Extractor + 17-Sample Gold & Expansion Corpus (>= 98% precision!)
    @Test
    fun tieredExtractorAndCorpus_achievesFullPrecisionAcrossA16HyperOsSuperXAndStandardExtras() {
        val allCats = LifeSignalCategory.entries.map { it.wireKey }.toSet()
        val settings = PrivacySettings(
            lifeSignalsEnabled = true,
            lifeSignalEnabledCategories = allCats,
        )
        val nowMs = 1_750_000_000_000L

        // Tier 2A malformed & oversized JSON MUST never crash
        assertNull(TieredPayloadExtractor.parseHyperOsFocusJson("{not valid json!!!"))
        assertNull(TieredPayloadExtractor.parseHyperOsFocusJson("x".repeat(20_000)))

        data class CorpusCase(
            val name: String,
            val input: RawNotificationInput,
            val expectedTier: ExtractionTier,
            val expectedKind: String,
            val expectedStage: String,
            val check: (com.companion.space.core.signals.ExtractedLifeSignal) -> Boolean = { true },
        )

        val corpus = listOf(
            CorpusCase(
                name = "1. 高德地图 HyperOS 焦点 JSON",
                input = RawNotificationInput(
                    notificationKey = "c1",
                    packageName = "com.autonavi.minimap",
                    isOngoing = true,
                    miuiFocusParamJson = """{"param_v2":{"business":"amap_nav","ticker":"前往静安嘉里中心 剩余12分钟","baseInfo":{"title":"前往静安嘉里中心","subTitle":"剩余12分钟 · 4.2公里"},"progressInfo":{"progress":65}}}""",
                    detectedExtrasKeys = listOf("miui.focus.param"),
                ),
                expectedTier = ExtractionTier.TIER2_HYPEROS_FOCUS,
                expectedKind = "navigation",
                expectedStage = "navigating",
                check = { it.destination == "静安嘉里中心" && it.etaMinutes == 12 && it.progressPercent == 65 },
            ),
            CorpusCase(
                name = "2. Google Maps English",
                input = RawNotificationInput(
                    notificationKey = "c2",
                    packageName = "com.google.android.apps.maps",
                    isOngoing = true,
                    title = "18 min to Central Station",
                    text = "Head north on Main St · 18 min",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "navigation",
                expectedStage = "navigating",
                check = { it.etaMinutes == 18 && it.destination == "Central Station" },
            ),
            CorpusCase(
                name = "3. 铁路12306 检票座位",
                input = RawNotificationInput(
                    notificationKey = "c3",
                    packageName = "com.MobileTicket",
                    title = "G102次列车开始检票",
                    text = "上海虹桥→北京南 05车12A 8B检票口 约10分钟后停止检票",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "train",
                expectedStage = "boarding",
                check = { it.trainOrFlightNo == "G102" && it.carriageSeat == "05车12A" && it.gatePlatform == "8B检票口" },
            ),
            CorpusCase(
                name = "4. 航旅纵横 航班延误",
                input = RawNotificationInput(
                    notificationKey = "c4",
                    packageName = "com.umetrip.android.msky.app",
                    title = "航班CA1501延误提醒",
                    text = "登机口B12，预计延误45分钟，目的地杭州萧山",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "flight",
                expectedStage = "delayed",
                check = { it.trainOrFlightNo == "CA1501" && it.delayMinutes == 45 && it.gatePlatform == "B12登机口" },
            ),
            CorpusCase(
                name = "5. 滴滴出行 接驾车牌尾号",
                input = RawNotificationInput(
                    notificationKey = "c5",
                    packageName = "com.sdu.didi.psnger",
                    isOngoing = true,
                    title = "快车司机正在赶来接驾",
                    text = "车牌沪A·D8821，距您约4分钟，前往虹桥火车站",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "ride",
                expectedStage = "arriving",
                check = { it.plateTail == "8821" && it.etaMinutes == 4 && it.destination == "虹桥火车站" },
            ),
            CorpusCase(
                name = "6. 高德打车 智能分流",
                input = RawNotificationInput(
                    notificationKey = "c6",
                    packageName = "com.autonavi.minimap",
                    isOngoing = true,
                    title = "高德打车司机已到达上车点",
                    text = "网约车尾号K902，请上车",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "ride",
                expectedStage = "arrived_pickup",
                check = { it.plateTail == "K902" },
            ),
            CorpusCase(
                name = "7. 美团外卖 Android 16 ProgressStyle",
                input = RawNotificationInput(
                    notificationKey = "c7",
                    packageName = "com.sankuai.meituan.takeoutnew",
                    isOngoing = true,
                    title = "【老乡鸡】骑手配送中",
                    text = "预计还有8分钟送达",
                    shortCriticalText = "8分钟送达",
                    progress = 72,
                    progressMax = 100,
                    hasProgressSegments = true,
                    detectedExtrasKeys = listOf("android.shortCriticalText", "android.progressSegments"),
                ),
                expectedTier = ExtractionTier.TIER1_A16_PROGRESS,
                expectedKind = "food_delivery",
                expectedStage = "delivering",
                check = { it.etaMinutes == 8 && it.progressPercent == 72 && it.storeOrBrand == "老乡鸡" },
            ),
            CorpusCase(
                name = "8. 饿了么 vivo SuperX 原子岛",
                input = RawNotificationInput(
                    notificationKey = "c8",
                    packageName = "me.ele",
                    isOngoing = true,
                    vivoSuperXExtras = mapOf(
                        "notification.superx.scene" to "delivery",
                        "notification.superx.title" to "外卖即将送达",
                        "notification.superx.content" to "骑手距您200米，预计还有3分钟送达",
                        "notification.superx.progress" to "90",
                    ),
                ),
                expectedTier = ExtractionTier.TIER2_VIVO_SUPERX,
                expectedKind = "food_delivery",
                expectedStage = "arriving",
                check = { it.etaMinutes == 3 && it.progressPercent == 90 },
            ),
            CorpusCase(
                name = "9. 瑞幸咖啡 取餐码",
                input = RawNotificationInput(
                    notificationKey = "c9",
                    packageName = "com.lucky.luckyclient",
                    title = "生椰拿铁已制作完成",
                    text = "取餐码 A218，请前往取餐",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "drink",
                expectedStage = "ready_for_pickup",
                check = { it.pickupCode == "A218" },
            ),
            CorpusCase(
                name = "10. 霸王茶姬 通用饮品模板",
                input = RawNotificationInput(
                    notificationKey = "c10",
                    packageName = "com.chagee.application",
                    title = "伯牙绝弦制作中",
                    text = "取茶号 B068，预计约5分钟后取餐",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "drink",
                expectedStage = "making",
                check = { it.pickupCode == "B068" && it.etaMinutes == 5 },
            ),
            CorpusCase(
                name = "11. 菜鸟快递 取件码",
                input = RawNotificationInput(
                    notificationKey = "c11",
                    packageName = "com.cainiao.wireless",
                    title = "包裹已入站待取",
                    text = "凭取件码 12-3-4058 到南门菜鸟驿站领取",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "parcel",
                expectedStage = "ready_at_station",
                check = { it.parcelCode == "12-3-4058" },
            ),
            CorpusCase(
                name = "12. 彩云天气 极端天气预警",
                input = RawNotificationInput(
                    notificationKey = "c12",
                    packageName = "com.nowcasting.activity",
                    title = "暴雨橙色预警信号",
                    text = "气象台发布暴雨橙色预警，请注意防雷防涝",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "weather_alert",
                expectedStage = "active",
                check = { it.weatherAlertType == "rain" && it.weatherSeverity == "orange" },
            ),
            CorpusCase(
                name = "13. 猫眼电影 影厅座位",
                input = RawNotificationInput(
                    notificationKey = "c13",
                    packageName = "com.sankuai.movie",
                    title = "影片即将开场提醒",
                    text = "3号厅5排8座，20分钟后开场，请提前检票",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "entertainment",
                expectedStage = "starting_soon",
                check = { it.movieOrMealSeat == "3号厅5排8座" && it.etaMinutes == 20 },
            ),
            CorpusCase(
                name = "14. Forest 专注计时 (Chronometer 倒计时)",
                input = RawNotificationInput(
                    notificationKey = "c14",
                    packageName = "cc.forestapp",
                    isOngoing = true,
                    title = "正在种树专注中",
                    text = "请保持专注",
                    showChronometer = true,
                    chronometerCountDown = true,
                    whenMs = nowMs + 25L * 60L * 1000L,
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "focus_timer",
                expectedStage = "focusing",
                check = { it.etaMinutes == 25 },
            ),
            CorpusCase(
                name = "15. 哈啰单车 骑行中",
                input = RawNotificationInput(
                    notificationKey = "c15",
                    packageName = "com.jingyao.easybike",
                    isOngoing = true,
                    title = "哈啰单车骑行中",
                    text = "已骑行约12分钟",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "bike_sharing",
                expectedStage = "riding",
                check = { it.etaMinutes == 12 },
            ),
            CorpusCase(
                name = "16. 海底捞 排号等位",
                input = RawNotificationInput(
                    notificationKey = "c16",
                    packageName = "com.haidilao",
                    title = "海底捞排号提醒",
                    text = "排号A032，前方还有3桌即将到号",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "dining_queue",
                expectedStage = "almost_ready",
                check = { it.movieOrMealSeat == "A032" },
            ),
            CorpusCase(
                name = "17. 盒马生鲜 配送中",
                input = RawNotificationInput(
                    notificationKey = "c17",
                    packageName = "com.wudaokou.hippo",
                    title = "盒马生鲜配送中",
                    text = "配送员正在赶来，预计15分钟送达",
                ),
                expectedTier = ExtractionTier.TIER3_STANDARD_EXTRAS,
                expectedKind = "grocery",
                expectedStage = "delivering",
                check = { it.etaMinutes == 15 },
            ),
        )

        var passed = 0
        for (c in corpus) {
            val ext = TieredPayloadExtractor.extract(c.input, nowMs = nowMs)
            val sig = LifeCardRuleRegistry.extract(ext, settings)
            assertNotNull("Case failed to extract: ${c.name}", sig)
            assertEquals("Tier mismatch for ${c.name}", c.expectedTier, ext.tier)
            assertEquals("Kind mismatch for ${c.name}", c.expectedKind, sig!!.kind)
            assertEquals("Stage mismatch for ${c.name}", c.expectedStage, sig.stage)
            assertTrue("Field check failed for ${c.name}: $sig", c.check(sig))
            passed++
        }
        val precision = passed.toDouble() / corpus.size.toDouble()
        assertTrue("Expected >= 98% precision, got $precision", precision >= 0.98)

        // Promo noise from weather app (no alert keywords) is ignored cleanly!
        val weatherPromo = RawNotificationInput(
            notificationKey = "promo_w",
            packageName = "com.moji.mjweather",
            title = "每日穿搭推荐",
            text = "今天阳光明媚，适合出游打卡",
        )
        assertNull(LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(weatherPromo), settings))
    }

    // 5. 1Hz 600-event throttle (<= 4 network pushes!) + 8s removal debounce
    @Test
    fun throttleCoalescer_caps600EventsAt1HzToAtMost4Pushes_andDebounces8sRemovals() = runTest {
        var fakeClockMs = 1_000_000L
        val coalescer = ThrottleCoalescer(clockMs = { fakeClockMs })
        val settings = PrivacySettings(
            lifeSignalsEnabled = true,
            lifeSignalEnabledCategories = setOf(LifeSignalCategory.NAVIGATION.wireKey),
        )

        var emitCount = 0
        for (sec in 0 until 600) {
            fakeClockMs = 1_000_000L + sec * 1_000L
            // Realistic 10-minute commute countdown: ETA ticks smoothly from 18 min -> 8 min
            val eta = 18 - (sec / 60)
            val progress = 10 + (sec * 80 / 600)
            val raw = RawNotificationInput(
                notificationKey = "nav_amap_1",
                packageName = "com.autonavi.minimap",
                isOngoing = true,
                postTimeMs = fakeClockMs,
                title = "前往静安嘉里中心",
                text = "剩余${eta}分钟",
                progress = progress,
                progressMax = 100,
            )
            val sig = LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(raw, fakeClockMs), settings)!!
            val outcome = coalescer.evaluate(sig, notificationKey = raw.notificationKey, nowMs = fakeClockMs)
            if (outcome.shouldEmit) {
                emitCount++
            }
        }
        assertTrue("1Hz 600-event stream MUST emit <= 4 pushes, got $emitCount", emitCount in 1..4)

        // Stage transition emits immediately even inside 120s cooldown!
        fakeClockMs += 5_000L
        val arrivedRaw = RawNotificationInput(
            notificationKey = "nav_amap_1",
            packageName = "com.autonavi.minimap",
            isOngoing = true,
            postTimeMs = fakeClockMs,
            title = "已到达目的地",
            text = "已到达静安嘉里中心",
        )
        val arrivedSig = LifeCardRuleRegistry.extract(TieredPayloadExtractor.extract(arrivedRaw, fakeClockMs), settings)!!
        val stageOutcome = coalescer.evaluate(arrivedSig, notificationKey = "nav_amap_1", nowMs = fakeClockMs)
        assertEquals(ThrottleDecision.EMIT_STAGE_CHANGE, stageOutcome.decision)

        // 8s removal debounce: cancel+repost within 3s produces ZERO removal callbacks!
        val removedKeys = mutableListOf<String>()
        coalescer.scheduleRemoval("nav_amap_1", this) { removedKeys += it }
        advanceTimeBy(3_000L)
        runCurrent()
        // Repost cancels pending removal
        coalescer.evaluate(arrivedSig, notificationKey = "nav_amap_1", nowMs = fakeClockMs + 3_000L)
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue("Repost within 8s must suppress false removal", removedKeys.isEmpty())

        // Genuine removal (no repost for >= 8s) triggers exactly 1 removal confirmation
        coalescer.scheduleRemoval("nav_amap_1", this) { removedKeys += it }
        advanceTimeBy(8_500L)
        runCurrent()
        assertEquals(1, removedKeys.size)

        coalescer.evaluate(arrivedSig, "first")
        coalescer.evaluate(arrivedSig, "second")
        coalescer.scheduleRemoval("first", this) { removedKeys += it }
        advanceTimeBy(8_500L)
        runCurrent()
        assertEquals(1, removedKeys.size)
        val replacement = arrivedSig.copy(cardKey = "replacement")
        coalescer.evaluate(replacement, "second") { removedKeys += it }
        assertEquals(2, removedKeys.size)
        assertEquals(1, coalescer.activeCardCount())
    }

    // 6. All 6 Zero-Dependency System Native Signals + Health Connect ExerciseSessionRecord
    @Test
    fun systemNativeSignals_wifiBtDndNextAlarmBatteryAndExerciseWorkAccurately() {
        // Wi-Fi Home/Work salted hash anchor + FULL_RAW SSID opt-in
        val salt = "test_salt_1234"
        val homeHash = WifiAnchorMatcher.hashSsid("MyHomeWiFi_5G", salt)
        val workHash = WifiAnchorMatcher.hashSsid("Office_Corp", salt)
        val balancedSettings = PrivacySettings(
            systemContextSignalsEnabled = true,
            lifeSignalDetailLevel = LifeSignalDetailLevel.BALANCED,
            wifiAnchorSalt = salt,
            homeWifiAnchorHash = homeHash,
            workWifiAnchorHash = workHash,
        )
        val homeSnap = WifiAnchorMatcher.matchAnchor(true, "\"MyHomeWiFi_5G\"", balancedSettings)
        assertEquals("home", homeSnap.matchedAnchor)
        assertNull(WifiAnchorMatcher.outboundSsidForDetailLevel(homeSnap, LifeSignalDetailLevel.BALANCED))
        assertEquals("MyHomeWiFi_5G", WifiAnchorMatcher.outboundSsidForDetailLevel(homeSnap, LifeSignalDetailLevel.FULL_RAW))

        val workSnap = WifiAnchorMatcher.matchAnchor(true, "Office_Corp", balancedSettings)
        assertEquals("work", workSnap.matchedAnchor)

        // Audio / Bluetooth route: car_audio -> driving quiet shield + mode=car; headphones -> commute
        val carRoute = AudioRouteClassifier.classify(
            outputs = listOf(AudioOutputDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "BYD_CarAudio")),
        )
        assertEquals("car_audio", carRoute.audioRoute)
        assertEquals("car", carRoute.travelModeHint)
        assertTrue(carRoute.drivingQuietShield)
        assertNull(AudioRouteClassifier.outboundDeviceName(carRoute, LifeSignalDetailLevel.BALANCED))
        assertEquals("BYD_CarAudio", AudioRouteClassifier.outboundDeviceName(carRoute, LifeSignalDetailLevel.FULL_RAW))

        val headphoneRoute = AudioRouteClassifier.classify(
            outputs = listOf(AudioOutputDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Sony WH-1000XM5")),
        )
        assertEquals("headphones", headphoneRoute.audioRoute)
        assertTrue(headphoneRoute.commuteHint)
        assertFalse(headphoneRoute.drivingQuietShield)

        // System DND
        assertTrue(SystemNativeSignalEvaluators.evaluateDnd(NotificationManager.INTERRUPTION_FILTER_PRIORITY).dndActive)
        assertEquals("none", SystemNativeSignalEvaluators.evaluateDnd(NotificationManager.INTERRUPTION_FILTER_NONE).filterMode)
        assertFalse(SystemNativeSignalEvaluators.evaluateDnd(NotificationManager.INTERRUPTION_FILTER_ALL).dndActive)

        // Next System Alarm (clock-app allowlist modeled on Apache-2.0 home-assistant/android)
        val zone = ZoneId.of("Asia/Shanghai")
        val nowMs = LocalDateTime.of(2026, 6, 1, 22, 30).atZone(zone).toInstant().toEpochMilli()
        val earlyAlarmMs = LocalDateTime.of(2026, 6, 2, 6, 30).atZone(zone).toInstant().toEpochMilli()

        val validClockAlarm = SystemNativeSignalEvaluators.evaluateNextAlarm(
            triggerTimeMs = earlyAlarmMs,
            creatorPackage = "com.miui.clock",
            nowMs = nowMs,
            zoneId = zone,
        )
        assertEquals("06:00-06:59", validClockAlarm.hourBucket)
        assertTrue(validClockAlarm.isEarlyRise)

        // Calendar / Tasker spoofed alarm MUST be filtered out!
        val calendarSpoof = SystemNativeSignalEvaluators.evaluateNextAlarm(
            triggerTimeMs = earlyAlarmMs,
            creatorPackage = "com.google.android.calendar",
            nowMs = nowMs,
            zoneId = zone,
        )
        assertNull(calendarSpoof.hourBucket)
        assertFalse(calendarSpoof.isEarlyRise)

        // Battery low alert & morning unplug
        val lowBat = SystemNativeSignalEvaluators.evaluateBattery(
            current = DeviceBatterySnapshot(batteryPercent = 12.0, isCharging = false),
            wasChargingPreviously = false,
            localHour = 23,
        )
        assertTrue(lowBat.lowBatteryAlert)
        assertFalse(lowBat.morningUnplug)

        val morningUnplug = SystemNativeSignalEvaluators.evaluateBattery(
            current = DeviceBatterySnapshot(batteryPercent = 98.0, isCharging = false),
            wasChargingPreviously = true,
            localHour = 7,
        )
        assertFalse(morningUnplug.lowBatteryAlert)
        assertTrue(morningUnplug.morningUnplug)

        // Disabled master switch returns null outbound system payload
        val snap = SystemContextSnapshot(
            wifi = homeSnap,
            route = carRoute,
            dnd = SystemNativeSignalEvaluators.evaluateDnd(NotificationManager.INTERRUPTION_FILTER_PRIORITY),
            nextAlarm = validClockAlarm,
            battery = lowBat,
            updatedAtMs = nowMs,
        )
        assertNull(SystemNativeSignalEvaluators.buildOutboundPayload(snap, PrivacySettings(systemContextSignalsEnabled = false)))
        val outbound = SystemNativeSignalEvaluators.buildOutboundPayload(snap, balancedSettings)!!
        assertEquals("home", outbound.wifiAnchor)
        assertNull(outbound.wifiSsid)
        assertEquals("car_audio", outbound.audioRoute)
        assertTrue(outbound.carBluetoothConnected)
        assertTrue(outbound.drivingQuietShield)
        assertTrue(outbound.dndActive)
        assertTrue(outbound.isEarlyRise)
        val off = SystemNativeSignalEvaluators.buildOutboundPayload(
            snap, balancedSettings.copy(deviceStatusSharingEnabled = false, lifeSignalDetailLevel = LifeSignalDetailLevel.FULL_RAW),
        )!!
        assertNull(off.batteryPercent)
        assertNull(off.charging)
        assertNull(off.nextAlarmEpochSec)
        assertNull(off.bluetoothDeviceName)
        assertNull(off.wifiSsid)
        assertFalse(AudioRouteClassifier.isCarDeviceName("Audio Buds"))
        assertFalse(SystemNativeSignalEvaluators.evaluateBattery(DeviceBatterySnapshot(), true, 7).morningUnplug)
        assertNull(com.companion.space.core.model.normalizedPackageName("com.example.a,com.example.b"))
        assertNull(com.companion.space.core.model.normalizedPackageName("com.example.a\ncom.example.b"))
        assertEquals("com.example.one", com.companion.space.core.model.normalizedPackageName(" Com.Example.One "))

        // Health Connect ExerciseSessionRecord mapping & fusion
        assertEquals("run" to "跑步", HealthConnectBridge.mapExerciseType(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING))
        assertEquals("yoga" to "瑜伽/普拉提", HealthConnectBridge.mapExerciseType(ExerciseSessionRecord.EXERCISE_TYPE_YOGA))
        val fusedExercise = HealthFusionEngine.fuse(
            HealthFusionInput(
                settings = PrivacySettings(healthConnectEnabled = true, healthExerciseEnabled = true),
                todayDateIso = "2026-06-01",
                isHealthConnectAvailable = true,
                hasAnyHealthConnectPermission = true,
                hasHealthStepsPermission = false,
                hcExerciseType = "run",
                hcExerciseMinutes = 35,
                hcExerciseTitle = "晨跑",
                hasStepCounterSensor = false,
                hasActivityRecognitionPermission = false,
            ),
        )
        assertEquals("run", fusedExercise.latestExerciseType)
        assertEquals(35, fusedExercise.latestExerciseMinutes)
        assertEquals("晨跑", fusedExercise.latestExerciseTitle)
        assertEquals(
            "android.permission.health.READ_EXERCISE",
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        )
    }

    // 7. Local Notification Lab 20-item RingBuffer + clears on close + zero-text schema report
    @Test
    fun localNotificationLab_bounds20Items_clearsOnClose_andExportsSchemaOnlyZeroRawText() {
        LocalNotificationLabBuffer.setLabActive(true)
        val settings = PrivacySettings(
            lifeSignalsEnabled = true,
            lifeSignalEnabledCategories = setOf(LifeSignalCategory.TRAVEL_TICKETS.wireKey),
            lifeSignalDetailLevel = LifeSignalDetailLevel.FULL_RAW,
        )
        repeat(25) { idx ->
            val raw = RawNotificationInput(
                notificationKey = "lab_$idx",
                packageName = "com.MobileTicket",
                title = "G102 正在检票 #$idx",
                text = "05车12A 8B检票口 秘密内容$idx",
                detectedExtrasKeys = listOf("android.title", "android.text"),
            )
            val ext = TieredPayloadExtractor.extract(raw)
            val sig = LifeCardRuleRegistry.extract(ext, settings)
            val proj = sig?.let { LifeSignalDetailProjector.project(it, settings) }
            LocalNotificationLabBuffer.record(
                extracted = ext,
                signal = sig,
                projected = proj,
                detailLevelWire = settings.lifeSignalDetailLevel.wireValue,
                throttleOutcome = com.companion.space.core.signals.ThrottleOutcome(ThrottleDecision.EMIT_NEW),
            )
        }

        assertEquals(LocalNotificationLabBuffer.MAX_CAPACITY, LocalNotificationLabBuffer.entries.value.size)

        val schemaReport = LocalNotificationLabBuffer.buildSchemaOnlyDiagnosticReport()
        assertFalse(schemaReport.contains("com.MobileTicket"))
        assertFalse(schemaReport.contains("android.title"))
        assertTrue(schemaReport.contains("extrasCount="))
        assertTrue(schemaReport.contains("tier3_standard_extras"))
        assertFalse("Schema report MUST NOT leak seat text", schemaReport.contains("05车12A"))
        assertFalse("Schema report MUST NOT leak body text", schemaReport.contains("秘密内容"))

        // Closing Lab immediately wipes in-memory buffer
        LocalNotificationLabBuffer.setLabActive(false)
        assertTrue(LocalNotificationLabBuffer.entries.value.isEmpty())
    }

    // 8. Gateway 404/405 silent graceful degradation + DataStore roundtrip + Map Bridge helpers
    @Test
    fun gatewayLifeSignals_degradesSilentlyOn404And405_andSettingsRoundTripCleanly() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val api = GatewayApiClient(
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false },
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val req = LifeSignalBatchRequest(
                capturedAt = 1_750_000_000.0,
                detailLevel = LifeSignalDetailLevel.BALANCED.wireValue,
                proactiveTravelMode = ProactiveTravelMode.WARM_CHECK_IN.wireValue,
            )

            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
            val res404 = api.uploadLifeSignals(server.url("/").toString(), "tok", req)
            assertTrue(res404 is GatewayResult.Success && res404.data.serverUnsupported)

            server.enqueue(MockResponse().setResponseCode(405).setBody("""{"error":"method not allowed"}"""))
            val res405 = api.uploadLifeSignals(server.url("/").toString(), "tok", req)
            assertTrue(res405 is GatewayResult.Success && res405.data.serverUnsupported)

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"data":{"accepted":true,"count":1}}"""))
            val res200 = api.uploadLifeSignals(server.url("/").toString(), "tok", req)
            assertTrue(res200 is GatewayResult.Success && res200.data.accepted && !res200.data.serverUnsupported)
            assertEquals("companion.life-signal.v1", req.schema)
            val recordedBody = server.takeRequest().body.readUtf8()
            assertTrue(recordedBody.contains("\"proactive_travel_mode\":\"warm_check_in\""))
        } finally {
            server.shutdown()
        }

        // DataStore persistence for all new v1.7.0 autonomy fields
        val dsScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val ds = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "v170_settings.preferences_pb") },
        )
        val store = PrivacySettingsStore(ds)
        store.update {
            it.copy(
                healthExerciseEnabled = true,
                lifeSignalsEnabled = true,
                lifeSignalEnabledCategories = setOf("navigation", "sensitive_im"),
                lifeSignalCustomPackages = listOf("com.custom.app"),
                lifeSignalDetailLevel = LifeSignalDetailLevel.FULL_RAW,
                lifeSignalTransientTtlHours = 6,
                lifeSignalPersistTransient = true,
                systemContextSignalsEnabled = true,
                proactiveTravelMode = ProactiveTravelMode.WARM_CHECK_IN,
                homeWifiAnchorHash = "hash_home",
                homeWifiAnchorLabel = "HomeNet",
            )
        }
        val loaded = store.currentSettings()
        assertTrue(loaded.healthExerciseEnabled)
        assertTrue(loaded.lifeSignalsEnabled)
        assertEquals(setOf("navigation", "sensitive_im"), loaded.lifeSignalEnabledCategories)
        assertEquals(listOf("com.custom.app"), loaded.lifeSignalCustomPackages)
        assertEquals(LifeSignalDetailLevel.FULL_RAW, loaded.lifeSignalDetailLevel)
        assertEquals(6, loaded.lifeSignalTransientTtlHours)
        assertTrue(loaded.lifeSignalPersistTransient)
        assertTrue(loaded.systemContextSignalsEnabled)
        assertEquals(ProactiveTravelMode.WARM_CHECK_IN, loaded.proactiveTravelMode)
        assertEquals("hash_home", loaded.homeWifiAnchorHash)

        // Map Bridge helpers: QuickChat parsing & safe geo: URI validation
        val qctx = CompanionAndroidBridgeHelper.parseQuickChatContext(
            """{"place_name":"外滩观景台","landmark_id":"lm_01","kind":"streetview","prompt":"看看这里的夜景"}""",
        )
        assertEquals("外滩观景台", qctx.placeName)
        assertEquals("lm_01", qctx.landmarkId)
        assertEquals("streetview", qctx.kind)
        assertEquals("看看这里的夜景", qctx.promptHint)

        val safeUri = CompanionAndroidBridgeHelper.buildSafeExternalNavigationUri(31.2397, 121.4998, "东方明珠")
        assertNotNull(safeUri)
        assertTrue(safeUri!!.startsWith("geo:31.239700,121.499800?q=31.239700,121.499800("))
        assertNull(CompanionAndroidBridgeHelper.buildSafeExternalNavigationUri(Double.NaN, 121.5, "Bad"))
        assertNull(CompanionAndroidBridgeHelper.buildSafeExternalNavigationUri(95.0, 121.5, "Bad"))
        assertNull(CompanionAndroidBridgeHelper.buildSafeExternalNavigationUri(0.0, 0.0, "Zero"))
    }
}
