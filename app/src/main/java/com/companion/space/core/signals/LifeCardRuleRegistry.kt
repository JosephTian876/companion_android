package com.companion.space.core.signals

import android.app.Notification
import com.companion.space.core.model.LifeSignalCategory
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TripPlan
import java.util.Locale

/**
 * Declarative, user-sovereign Life Card Rule Registry.
 *
 * ZERO PATERNALISTIC HARD-BLOCKS:
 * - Sensitive categories (IM, SMS/OTP, Finance/Bank, Email, Security) start unchecked (`false`)
 *   out of the box for safe onboarding, NEVER hardcoded impossible to enable!
 * - User can toggle ANY category in [PrivacySettings.lifeSignalEnabledCategories] AND freely pick
 *   ANY installed app package via [PrivacySettings.lifeSignalCustomPackages].
 */
object LifeCardRuleRegistry {

    private data class KnownPackageEntry(
        val packageName: String,
        val defaultLabel: String,
        val category: LifeSignalCategory,
    )

    private val KNOWN_PACKAGES: List<KnownPackageEntry> = listOf(
        // Core Life Pack — Navigation
        KnownPackageEntry("com.autonavi.minimap", "高德地图", LifeSignalCategory.NAVIGATION),
        KnownPackageEntry("com.baidu.baidumap", "百度地图", LifeSignalCategory.NAVIGATION),
        KnownPackageEntry("com.google.android.apps.maps", "Google Maps", LifeSignalCategory.NAVIGATION),
        KnownPackageEntry("com.tencent.map", "腾讯地图", LifeSignalCategory.NAVIGATION),

        // Core Life Pack — Rail & Airline Tickets
        KnownPackageEntry("com.mobileticket", "铁路12306", LifeSignalCategory.TRAVEL_TICKETS),
        KnownPackageEntry("com.umetrip.android.msky.app", "航旅纵横", LifeSignalCategory.TRAVEL_TICKETS),
        KnownPackageEntry("com.veryzhun.pro", "飞常准", LifeSignalCategory.TRAVEL_TICKETS),
        KnownPackageEntry("com.feeyo.vz.pro.shadow", "飞常准", LifeSignalCategory.TRAVEL_TICKETS),

        // Core Life Pack — Ride-hailing
        KnownPackageEntry("com.sdu.didi.psnger", "滴滴出行", LifeSignalCategory.RIDE_HAILING),
        KnownPackageEntry("com.xiaojukeji.didi.global.customer", "滴滴出行", LifeSignalCategory.RIDE_HAILING),
        KnownPackageEntry("com.t3go.passenger", "T3出行", LifeSignalCategory.RIDE_HAILING),
        KnownPackageEntry("com.caocao.passenger", "曹操出行", LifeSignalCategory.RIDE_HAILING),

        // Core Life Pack — Food Delivery
        KnownPackageEntry("com.sankuai.meituan", "美团", LifeSignalCategory.FOOD_DELIVERY),
        KnownPackageEntry("com.sankuai.meituan.takeoutnew", "美团外卖", LifeSignalCategory.FOOD_DELIVERY),
        KnownPackageEntry("me.ele", "饿了么", LifeSignalCategory.FOOD_DELIVERY),
        KnownPackageEntry("com.jingdong.app.mall", "京东外卖", LifeSignalCategory.FOOD_DELIVERY),
        KnownPackageEntry("com.dada.mobile.shop.android", "京东到家/达达", LifeSignalCategory.FOOD_DELIVERY),

        // Core Life Pack — Drink Pickup (Unified Template)
        KnownPackageEntry("com.lucky.luckyclient", "瑞幸咖啡", LifeSignalCategory.DRINK_PICKUP),
        KnownPackageEntry("com.chagee.application", "霸王茶姬", LifeSignalCategory.DRINK_PICKUP),
        KnownPackageEntry("com.heyteago", "喜茶", LifeSignalCategory.DRINK_PICKUP),
        KnownPackageEntry("com.starbucks.cn", "星巴克", LifeSignalCategory.DRINK_PICKUP),
        KnownPackageEntry("com.cotticoffee.cotticlient", "库迪咖啡", LifeSignalCategory.DRINK_PICKUP),

        // Core Life Pack — Parcel Delivery
        KnownPackageEntry("com.cainiao.wireless", "菜鸟", LifeSignalCategory.PARCEL_DELIVERY),
        KnownPackageEntry("com.sf.activity", "顺丰速运", LifeSignalCategory.PARCEL_DELIVERY),
        KnownPackageEntry("com.jd.jdlogistic", "京东快递", LifeSignalCategory.PARCEL_DELIVERY),

        // Core Life Pack — Extreme Weather Alerts
        KnownPackageEntry("com.miui.weather2", "系统天气", LifeSignalCategory.WEATHER_ALERT),
        KnownPackageEntry("com.huawei.android.totemweather", "系统天气", LifeSignalCategory.WEATHER_ALERT),
        KnownPackageEntry("com.coloros.weather2", "系统天气", LifeSignalCategory.WEATHER_ALERT),
        KnownPackageEntry("com.vivo.weather", "系统天气", LifeSignalCategory.WEATHER_ALERT),
        KnownPackageEntry("com.sec.android.daemonapp", "系统天气", LifeSignalCategory.WEATHER_ALERT),
        KnownPackageEntry("com.google.android.apps.weather", "系统天气", LifeSignalCategory.WEATHER_ALERT),
        KnownPackageEntry("com.nowcasting.activity", "彩云天气", LifeSignalCategory.WEATHER_ALERT),
        KnownPackageEntry("com.moji.mjweather", "墨迹天气", LifeSignalCategory.WEATHER_ALERT),

        // Optional Expansion Pack — Entertainment (Movies & Concerts)
        KnownPackageEntry("com.sankuai.movie", "猫眼", LifeSignalCategory.ENTERTAINMENT_EVENTS),
        KnownPackageEntry("com.taobao.movie.android", "淘票票", LifeSignalCategory.ENTERTAINMENT_EVENTS),
        KnownPackageEntry("cn.damai", "大麦", LifeSignalCategory.ENTERTAINMENT_EVENTS),

        // Optional Expansion Pack — Focus Timer
        KnownPackageEntry("cc.forestapp", "Forest", LifeSignalCategory.FOCUS_TIMER),
        KnownPackageEntry("com.plan.kot32.tomatotime", "番茄ToDo", LifeSignalCategory.FOCUS_TIMER),
        KnownPackageEntry("cn.ticktick.task", "滴答清单", LifeSignalCategory.FOCUS_TIMER),

        // Optional Expansion Pack — Bike Sharing
        KnownPackageEntry("com.jingyao.easybike", "哈啰", LifeSignalCategory.BIKE_SHARING),

        // Optional Expansion Pack — Dining Queue
        KnownPackageEntry("com.haidilao", "海底捞", LifeSignalCategory.DINING_QUEUE),
        KnownPackageEntry("com.puscene.client", "美味不用等", LifeSignalCategory.DINING_QUEUE),

        // Optional Expansion Pack — Grocery & Hotel/Travel
        KnownPackageEntry("com.wudaokou.hippo", "盒马", LifeSignalCategory.GROCERY_HOTEL),
        KnownPackageEntry("com.yaya.zone", "叮咚买菜", LifeSignalCategory.GROCERY_HOTEL),
        KnownPackageEntry("ctrip.android.view", "携程旅行", LifeSignalCategory.GROCERY_HOTEL),
        KnownPackageEntry("com.taobao.trip", "飞猪旅行", LifeSignalCategory.GROCERY_HOTEL),
        KnownPackageEntry("com.qunar", "去哪儿旅行", LifeSignalCategory.GROCERY_HOTEL),

        // Sensitive Opt-In Categories (default unchecked = false, 100% user-unlockable!)
        KnownPackageEntry("com.tencent.mm", "微信", LifeSignalCategory.SENSITIVE_IM),
        KnownPackageEntry("com.tencent.mobileqq", "QQ", LifeSignalCategory.SENSITIVE_IM),
        KnownPackageEntry("com.tencent.tim", "TIM", LifeSignalCategory.SENSITIVE_IM),
        KnownPackageEntry("org.telegram.messenger", "Telegram", LifeSignalCategory.SENSITIVE_IM),
        KnownPackageEntry("com.whatsapp", "WhatsApp", LifeSignalCategory.SENSITIVE_IM),
        KnownPackageEntry("com.ss.android.lark", "飞书", LifeSignalCategory.SENSITIVE_IM),
        KnownPackageEntry("com.alibaba.android.rimet", "钉钉", LifeSignalCategory.SENSITIVE_IM),
        KnownPackageEntry("com.tencent.wework", "企业微信", LifeSignalCategory.SENSITIVE_IM),

        KnownPackageEntry("com.android.mms", "短信", LifeSignalCategory.SENSITIVE_SMS_OTP),
        KnownPackageEntry("com.google.android.apps.messaging", "Google 信息", LifeSignalCategory.SENSITIVE_SMS_OTP),

        KnownPackageEntry("com.eg.android.alipaygphone", "支付宝", LifeSignalCategory.SENSITIVE_FINANCE),
        KnownPackageEntry("com.unionpay", "云闪付", LifeSignalCategory.SENSITIVE_FINANCE),
        KnownPackageEntry("com.icbc", "工商银行", LifeSignalCategory.SENSITIVE_FINANCE),
        KnownPackageEntry("cmb.pb", "招商银行", LifeSignalCategory.SENSITIVE_FINANCE),
        KnownPackageEntry("com.chinamworld.main", "建设银行", LifeSignalCategory.SENSITIVE_FINANCE),

        KnownPackageEntry("com.google.android.gm", "Gmail", LifeSignalCategory.SENSITIVE_EMAIL),
        KnownPackageEntry("com.microsoft.office.outlook", "Outlook", LifeSignalCategory.SENSITIVE_EMAIL),
        KnownPackageEntry("com.tencent.androidqqmail", "QQ邮箱", LifeSignalCategory.SENSITIVE_EMAIL),
        KnownPackageEntry("com.netease.mail", "网易邮箱大师", LifeSignalCategory.SENSITIVE_EMAIL),

        KnownPackageEntry("com.onepassword.android", "1Password", LifeSignalCategory.SENSITIVE_SECURITY),
        KnownPackageEntry("com.x8bit.bitwarden", "Bitwarden", LifeSignalCategory.SENSITIVE_SECURITY),
        KnownPackageEntry("com.google.android.apps.authenticator2", "Authenticator", LifeSignalCategory.SENSITIVE_SECURITY),
    )

    private val KNOWN_PACKAGE_BY_LOWER: Map<String, KnownPackageEntry> =
        KNOWN_PACKAGES.associateBy { it.packageName.lowercase(Locale.ROOT) }

    // Dual-purpose packages that can belong to two categories (e.g., 高德地图 + 高德打车, 美团外卖 + 美团单车)
    private val MULTI_CATEGORY_PACKAGES: Map<String, Set<LifeSignalCategory>> = mapOf(
        "com.autonavi.minimap" to setOf(LifeSignalCategory.NAVIGATION, LifeSignalCategory.RIDE_HAILING),
        "com.sankuai.meituan" to setOf(LifeSignalCategory.FOOD_DELIVERY, LifeSignalCategory.BIKE_SHARING),
    )

    /**
     * O(1) Gatekeeper checked BEFORE reading notification extras!
     * Returns true iff master switch is ON AND either:
     * 1. The package is explicitly added to user's custom allowlist (`lifeSignalCustomPackages`), OR
     * 2. Any category matching this package is checked in `lifeSignalEnabledCategories`.
     *
     * There is NO hardcoded un-overridable blacklist.
     */
    fun isPackageAllowed(
        packageName: String,
        settings: PrivacySettings,
    ): Boolean {
        if (!settings.lifeSignalsEnabled) return false
        val pkgLower = packageName.trim().lowercase(Locale.ROOT)
        if (pkgLower.isBlank()) return false

        // 1. User custom allowlist ALWAYS wins (full user autonomy!)
        if (settings.lifeSignalCustomPackages.any { it.trim().equals(pkgLower, ignoreCase = true) }) {
            return true
        }

        // 2. Check multi-category packages (高德地图/打车, 美团外卖/单车)
        val multi = MULTI_CATEGORY_PACKAGES[pkgLower]
        if (multi != null && multi.any { it.wireKey in settings.lifeSignalEnabledCategories }) {
            return true
        }

        // 3. Check primary known package / heuristic category
        val category = classifyPackageCategory(pkgLower) ?: return false
        return category.wireKey in settings.lifeSignalEnabledCategories
    }

    fun classifyPackageCategory(packageName: String): LifeSignalCategory? {
        val pkgLower = packageName.trim().lowercase(Locale.ROOT)
        KNOWN_PACKAGE_BY_LOWER[pkgLower]?.let { return it.category }

        return when {
            pkgLower.contains("weather") || pkgLower.contains("meteo") -> LifeSignalCategory.WEATHER_ALERT
            pkgLower.contains("sms") || pkgLower.contains("mms") || pkgLower.contains("messaging") ->
                LifeSignalCategory.SENSITIVE_SMS_OTP
            pkgLower.contains("bank") || pkgLower.contains("wallet") || pkgLower.contains("alipay") || pkgLower.contains("pay") ->
                LifeSignalCategory.SENSITIVE_FINANCE
            pkgLower.contains("mail") || pkgLower.contains("outlook") ->
                LifeSignalCategory.SENSITIVE_EMAIL
            pkgLower.contains("password") || pkgLower.contains("bitwarden") || pkgLower.contains("authenticator") || pkgLower.contains("keepass") ->
                LifeSignalCategory.SENSITIVE_SECURITY
            pkgLower.contains("wechat") || pkgLower.contains("telegram") || pkgLower.contains("whatsapp") || pkgLower.contains("mobileqq") ->
                LifeSignalCategory.SENSITIVE_IM
            else -> null
        }
    }

    fun resolveAppLabel(packageName: String, rawLabel: String = ""): String {
        val clean = rawLabel.trim()
        if (clean.isNotBlank()) return clean
        return KNOWN_PACKAGE_BY_LOWER[packageName.trim().lowercase(Locale.ROOT)]?.defaultLabel
            ?: packageName.substringAfterLast('.').ifBlank { packageName }
    }

    /**
     * Parses a [TieredExtractedNotification] into a structured [ExtractedLifeSignal] using declarative
     * category rules, or returns `null` when the notification is irrelevant noise (e.g., promo ads).
     */
    fun extract(
        extracted: TieredExtractedNotification,
        settings: PrivacySettings,
    ): ExtractedLifeSignal? {
        val input = extracted.input
        val pkgLower = input.packageName.trim().lowercase(Locale.ROOT)
        if (!isPackageAllowed(pkgLower, settings)) return null

        val isCustomAllowed = settings.lifeSignalCustomPackages.any {
            it.trim().equals(pkgLower, ignoreCase = true)
        }
        val appLabel = resolveAppLabel(pkgLower, input.appLabel)
        val text = extracted.combinedText
        if (text.isBlank() && !extracted.hasCustomRemoteViewsFallback) return null

        // Resolve effective category prioritizing Android Notification standard metadata first
        // (EXTRA_TEMPLATE / MessagingStyle / Notification.category / NotificationChannel) before heuristics
        val effectiveCategory = resolveEffectiveCategory(
            pkgLower = pkgLower,
            input = input,
            text = text,
            businessHint = extracted.businessHint,
            settings = settings,
        )

        // When not custom-allowed, verify the disambiguated category is actually enabled
        if (!isCustomAllowed && effectiveCategory != null &&
            effectiveCategory.wireKey !in settings.lifeSignalEnabledCategories
        ) {
            return null
        }

        return when (effectiveCategory) {
            LifeSignalCategory.NAVIGATION -> extractNavigation(extracted, appLabel)
            LifeSignalCategory.TRAVEL_TICKETS -> extractTravelTicket(extracted, appLabel)
            LifeSignalCategory.RIDE_HAILING -> extractRideHailing(extracted, appLabel)
            LifeSignalCategory.FOOD_DELIVERY -> extractFoodDelivery(extracted, appLabel)
            LifeSignalCategory.DRINK_PICKUP -> extractDrinkPickup(extracted, appLabel)
            LifeSignalCategory.PARCEL_DELIVERY -> extractParcel(extracted, appLabel)
            LifeSignalCategory.WEATHER_ALERT -> extractWeatherAlert(extracted, appLabel)
            LifeSignalCategory.ENTERTAINMENT_EVENTS -> extractEntertainment(extracted, appLabel)
            LifeSignalCategory.FOCUS_TIMER -> extractFocusTimer(extracted, appLabel)
            LifeSignalCategory.BIKE_SHARING -> extractBikeSharing(extracted, appLabel)
            LifeSignalCategory.DINING_QUEUE -> extractDiningQueue(extracted, appLabel)
            LifeSignalCategory.GROCERY_HOTEL -> extractGroceryOrHotel(extracted, appLabel)
            LifeSignalCategory.SENSITIVE_IM,
            LifeSignalCategory.SENSITIVE_SMS_OTP,
            LifeSignalCategory.SENSITIVE_FINANCE,
            LifeSignalCategory.SENSITIVE_EMAIL,
            LifeSignalCategory.SENSITIVE_SECURITY,
            null,
            -> extractGenericOrCustomApp(extracted, appLabel, effectiveCategory)
        }
    }

    /**
     * Converts a 12306 / 航旅纵横 / 飞常准 life signal into an auto-syncable [TripPlan] so users
     * NEVER have to manually fill out travel forms!
     */
    fun toAutoTripPlan(signal: ExtractedLifeSignal): TripPlan? {
        if (signal.kind != "train" && signal.kind != "flight") return null
        val number = signal.trainOrFlightNo?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (number.isBlank()) return null

        val mode = if (signal.kind == "flight") "flight" else "rail"
        val status = when (signal.stage) {
            "boarding" -> "boarding"
            "departed", "in_transit" -> "in_transit"
            "landed", "arrived" -> "landed"
            "completed" -> "completed"
            "cancelled" -> "cancelled"
            else -> "planned"
        }
        val dest = signal.destCity?.ifBlank { signal.destination.orEmpty() }
            ?: signal.destination.orEmpty()
        val origin = signal.originCity.orEmpty()
        val detailSuffix = listOfNotNull(
            signal.carriageSeat?.takeIf { it.isNotBlank() },
            signal.gatePlatform?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        val title = buildString {
            append(if (mode == "flight") "航班 " else "列车 ")
            append(number)
            if (dest.isNotBlank()) append(" 前往$dest")
            if (detailSuffix.isNotBlank()) append(" ($detailSuffix)")
        }
        val etaEpochSec = signal.etaMinutes?.takeIf { it > 0 }?.let {
            (signal.capturedAtMs / 1000.0) + (it * 60.0)
        }
        return TripPlan(
            planId = "auto_${mode}_${number.lowercase(Locale.ROOT)}",
            title = title,
            mode = mode,
            flightNo = number,
            originCity = origin,
            destCity = dest,
            etaAt = etaEpochSec,
            status = status,
            carriageSeat = signal.carriageSeat.orEmpty(),
            gatePlatform = signal.gatePlatform.orEmpty(),
            delayMinutes = signal.delayMinutes,
            source = "life_signal_auto",
        )
    }

    /**
     * Resolves a category from Android standard notification metadata (`EXTRA_TEMPLATE` /
     * `MessagingStyle` / `Notification.category` / `NotificationChannel`) prior to package/text heuristics.
     */
    internal fun classifyFromAndroidNotificationMetadata(input: RawNotificationInput): LifeSignalCategory? {
        val cat = input.category?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val channelHint = "${input.channelId.orEmpty()} ${input.channelName.orEmpty()}".lowercase(Locale.ROOT)
        val template = input.templateName.orEmpty()

        if (input.isMessagingStyle ||
            template.contains("MessagingStyle", ignoreCase = true) ||
            cat == Notification.CATEGORY_MESSAGE
        ) {
            return LifeSignalCategory.SENSITIVE_IM
        }
        if (cat == Notification.CATEGORY_EMAIL) {
            return LifeSignalCategory.SENSITIVE_EMAIL
        }
        if (cat == Notification.CATEGORY_NAVIGATION ||
            channelHint.contains("navig") ||
            channelHint.contains("route_guidance")
        ) {
            return LifeSignalCategory.NAVIGATION
        }
        if (cat == Notification.CATEGORY_ALARM ||
            cat == Notification.CATEGORY_STOPWATCH ||
            (input.showChronometer && input.chronometerCountDown && channelHint.contains("focus"))
        ) {
            return LifeSignalCategory.FOCUS_TIMER
        }
        if (channelHint.contains("ride") || channelHint.contains("taxi") || channelHint.contains("trip_car")) {
            return LifeSignalCategory.RIDE_HAILING
        }
        if (channelHint.contains("bike") || channelHint.contains("cycling")) {
            return LifeSignalCategory.BIKE_SHARING
        }
        if (channelHint.contains("weather_alert") || channelHint.contains("meteo_warning")) {
            return LifeSignalCategory.WEATHER_ALERT
        }
        return null
    }

    private fun resolveEffectiveCategory(
        pkgLower: String,
        input: RawNotificationInput,
        text: String,
        businessHint: String,
        @Suppress("UNUSED_PARAMETER") settings: PrivacySettings,
    ): LifeSignalCategory? {
        // 1. OS standard notification metadata first for multi-purpose & custom/unknown apps
        val osCategory = classifyFromAndroidNotificationMetadata(input)

        if (pkgLower == "com.autonavi.minimap") {
            if (osCategory == LifeSignalCategory.RIDE_HAILING || osCategory == LifeSignalCategory.NAVIGATION) {
                return osCategory
            }
            val isRideText = RIDE_DISAMBIGUATION_KEYWORDS.any { text.contains(it, ignoreCase = true) } ||
                businessHint.contains("taxi", ignoreCase = true) ||
                businessHint.contains("ride", ignoreCase = true)
            if (isRideText) return LifeSignalCategory.RIDE_HAILING
            return LifeSignalCategory.NAVIGATION
        }
        if (pkgLower == "com.sankuai.meituan") {
            if (osCategory == LifeSignalCategory.BIKE_SHARING) return LifeSignalCategory.BIKE_SHARING
            val isBikeText = BIKE_DISAMBIGUATION_KEYWORDS.any { text.contains(it, ignoreCase = true) } ||
                businessHint.contains("bike", ignoreCase = true)
            if (isBikeText) return LifeSignalCategory.BIKE_SHARING
            return LifeSignalCategory.FOOD_DELIVERY
        }
        return classifyPackageCategory(pkgLower) ?: osCategory
    }

    // region Core Life Pack Rules

    private fun extractNavigation(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val isNavSignal = ext.input.isOngoing ||
            ext.input.category == Notification.CATEGORY_NAVIGATION ||
            ext.tier == ExtractionTier.TIER1_A16_PROGRESS ||
            ext.tier == ExtractionTier.TIER2_HYPEROS_FOCUS ||
            NAV_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isNavSignal) return null

        val eta = extractEtaMinutes(text) ?: ext.chronometerRemainingMinutes
        val dest = extractDestination(ext.primaryTitle, text)
        val stage = when {
            ext.progressPercent == 100 ||
                text.contains("已到达") || text.contains("到达目的地") || text.contains("Arrived", ignoreCase = true) -> "arrived"
            text.contains("即将到达") || (eta != null && eta <= 5) -> "arriving"
            else -> "navigating"
        }
        val summary = buildString {
            append(appLabel)
            if (!dest.isNullOrBlank()) append(" 前往$dest") else append(" 导航中")
            if (eta != null) append(" · 约${eta}分钟")
        }
        return baseSignal(ext, appLabel, LifeSignalCategory.NAVIGATION, kind = "navigation", stage = stage)
            .copy(
                etaMinutes = eta,
                destination = dest,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractTravelTicket(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val trainNo = TRAIN_NO_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
        val flightNo = FLIGHT_NO_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
        val isFlight = flightNo != null ||
            ext.input.packageName.contains("umetrip", ignoreCase = true) ||
            ext.input.packageName.contains("veryzhun", ignoreCase = true) ||
            ext.input.packageName.contains("feeyo", ignoreCase = true) ||
            text.contains("航班") || text.contains("登机") || text.contains("起飞") || text.contains("值机")

        val isRail = trainNo != null ||
            ext.input.packageName.equals("com.MobileTicket", ignoreCase = true) ||
            text.contains("检票") || text.contains("车厢") || text.contains("列车") || text.contains("高铁") || text.contains("站台")

        if (!isFlight && !isRail) return null

        val kind = if (isFlight && trainNo == null) "flight" else "train"
        val number = if (kind == "flight") flightNo else trainNo
        val carriageSeat = extractCarriageSeat(text)
        val gatePlatform = extractGatePlatform(text)
        val delayMin = extractDelayMinutes(text)
        val eta = extractEtaMinutes(text)
        val (originCity, destCity) = extractCityPair(text)
        val dest = destCity ?: extractDestination(ext.primaryTitle, text)

        val stage = when {
            text.contains("取消") || text.contains("cancelled", ignoreCase = true) -> "cancelled"
            text.contains("延误") || text.contains("晚点") || delayMin != null -> "delayed"
            text.contains("已落地") || text.contains("已到达") || text.contains("到达终点") -> "landed"
            text.contains("正在检票") || text.contains("开始检票") || text.contains("开始登机") || text.contains("正在登机") || text.contains("登机口") && text.contains("催促") -> "boarding"
            text.contains("已发车") || text.contains("已起飞") || text.contains("飞行中") || text.contains("运行中") -> "departed"
            text.contains("值机") || text.contains("候车") || text.contains("检票口") || text.contains("登机口") -> "checkin"
            else -> "scheduled"
        }

        val summary = buildList {
            if (!number.isNullOrBlank()) add(if (kind == "flight") "航班$number" else "列车$number")
            if (!carriageSeat.isNullOrBlank()) add(carriageSeat)
            if (!gatePlatform.isNullOrBlank()) add(gatePlatform)
            if (!dest.isNullOrBlank()) add("前往$dest")
            if (delayMin != null) add("延误${delayMin}分钟")
            else if (eta != null) add("${eta}分钟")
        }.joinToString(" · ").ifBlank { "$appLabel 行程动态" }

        val cardKey = if (!number.isNullOrBlank()) {
            "ticket_${kind}_${number.lowercase(Locale.ROOT)}"
        } else {
            "ticket_${ext.input.notificationKey}"
        }
        return baseSignal(ext, appLabel, LifeSignalCategory.TRAVEL_TICKETS, kind = kind, stage = stage, cardKey = cardKey)
            .copy(
                etaMinutes = eta,
                destination = dest,
                originCity = originCity,
                destCity = destCity,
                trainOrFlightNo = number,
                carriageSeat = carriageSeat,
                gatePlatform = gatePlatform,
                delayMinutes = delayMin,
                summary = summary,
                isTransientCodeCard = false,
            )
    }

    private fun extractRideHailing(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val isRide = ext.input.isOngoing ||
            RIDE_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isRide) return null

        val eta = extractEtaMinutes(text)
        val plateTail = extractPlateTail(text)
        val dest = extractDestination(ext.primaryTitle, text)
        val stage = when {
            text.contains("已到达目的地") || text.contains("行程结束") || text.contains("已完成") -> "completed"
            text.contains("行程中") || text.contains("送往") || text.contains("前往") && text.contains("分钟") && !text.contains("接驾") && !text.contains("距您") -> "on_trip"
            text.contains("已到达上车点") || text.contains("已到达约定地点") || text.contains("请上车") -> "arrived_pickup"
            text.contains("即将到达") || text.contains("距您") || text.contains("正赶来") || text.contains("赶往") -> "arriving"
            else -> "dispatched"
        }
        val summary = buildList {
            add(if (appLabel == "高德地图") "高德打车" else appLabel)
            if (!plateTail.isNullOrBlank()) add("尾号$plateTail")
            if (!dest.isNullOrBlank()) add("前往$dest")
            if (eta != null) add("约${eta}分钟")
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.RIDE_HAILING, kind = "ride", stage = stage)
            .copy(
                etaMinutes = eta,
                plateTail = plateTail,
                destination = dest,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractFoodDelivery(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val isDelivery = ext.input.isOngoing ||
            ext.tier == ExtractionTier.TIER1_A16_PROGRESS ||
            ext.tier == ExtractionTier.TIER2_HYPEROS_FOCUS ||
            FOOD_DELIVERY_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isDelivery) return null

        val eta = extractEtaMinutes(text)
        val store = extractStoreName(ext.primaryTitle, text)
        val stage = when {
            text.contains("已送达") || text.contains("已签收") || text.contains("已放入") || text.contains("祝您用餐愉快") -> "delivered"
            text.contains("即将送达") || text.contains("即将到达") || (eta != null && eta <= 5) -> "arriving"
            text.contains("配送中") || text.contains("已取餐") || text.contains("正在赶往") || text.contains("骑手已取货") -> "delivering"
            text.contains("骑手已接单") || text.contains("已接单") || text.contains("出餐中") || text.contains("备餐") -> "preparing"
            else -> "ordered"
        }
        val summary = buildList {
            add(store ?: appLabel)
            add(
                when (stage) {
                    "delivered" -> "外卖已送达"
                    "arriving" -> "外卖即将送达"
                    "delivering" -> "骑手配送中"
                    "preparing" -> "商家备餐中"
                    else -> "外卖订单进展"
                },
            )
            if (eta != null && stage != "delivered") add("约${eta}分钟")
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.FOOD_DELIVERY, kind = "food_delivery", stage = stage)
            .copy(
                etaMinutes = eta,
                storeOrBrand = store,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractDrinkPickup(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val pickupCode = extractPickupCode(text)
        val isDrinkEvent = pickupCode != null ||
            DRINK_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isDrinkEvent) return null

        val eta = extractEtaMinutes(text)
        val stage = when {
            text.contains("已取餐") || text.contains("已完成") -> "completed"
            text.contains("已制作完成") || text.contains("制作完成") || text.contains("已出餐") || text.contains("请取餐") || text.contains("请前往取") || text.contains("可取") || text.contains("ready", ignoreCase = true) -> "ready_for_pickup"
            else -> "making"
        }
        val summary = buildList {
            add(appLabel)
            if (!pickupCode.isNullOrBlank()) add("取餐码$pickupCode")
            add(
                when (stage) {
                    "ready_for_pickup" -> "已出餐请取餐"
                    "completed" -> "已取餐"
                    else -> "饮品制作中"
                },
            )
            if (eta != null && stage == "making") add("约${eta}分钟")
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.DRINK_PICKUP, kind = "drink", stage = stage)
            .copy(
                etaMinutes = eta,
                pickupCode = pickupCode,
                storeOrBrand = appLabel,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractParcel(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val parcelCode = extractParcelCode(text)
        val isParcel = parcelCode != null ||
            PARCEL_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isParcel) return null

        val stage = when {
            text.contains("已签收") || text.contains("已取件") -> "delivered"
            parcelCode != null || text.contains("待取") || text.contains("已入柜") || text.contains("驿站") || text.contains("快递柜") || text.contains("取件") -> "ready_at_station"
            else -> "out_for_delivery"
        }
        val station = PARCEL_STATION_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        val summary = buildList {
            add(appLabel)
            if (!parcelCode.isNullOrBlank()) add("取件码$parcelCode")
            if (!station.isNullOrBlank()) add(station)
            if (parcelCode == null) {
                add(
                    when (stage) {
                        "ready_at_station" -> "包裹待取"
                        "delivered" -> "包裹已签收"
                        else -> "包裹派送中"
                    },
                )
            }
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.PARCEL_DELIVERY, kind = "parcel", stage = stage)
            .copy(
                parcelCode = parcelCode,
                storeOrBrand = station ?: appLabel,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractWeatherAlert(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val isAlert = WEATHER_ALERT_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isAlert) return null

        val alertType = when {
            text.contains("台风") || text.contains("typhoon", ignoreCase = true) -> "typhoon"
            text.contains("暴雨") || text.contains("强降雨") || text.contains("rainstorm", ignoreCase = true) -> "rain"
            text.contains("雷电") || text.contains("雷暴") || text.contains("thunder", ignoreCase = true) -> "thunder"
            text.contains("大风") || text.contains("阵风") || text.contains("gale", ignoreCase = true) || text.contains("wind", ignoreCase = true) -> "wind"
            text.contains("暴雪") || text.contains("道路结冰") || text.contains("snow", ignoreCase = true) -> "snow"
            text.contains("冰雹") || text.contains("hail", ignoreCase = true) -> "hail"
            text.contains("寒潮") || text.contains("霜冻") || text.contains("低温") -> "cold"
            text.contains("高温") || text.contains("heat", ignoreCase = true) -> "heat"
            text.contains("大雾") || text.contains("浓雾") || text.contains("fog", ignoreCase = true) -> "fog"
            text.contains("沙尘") || text.contains("dust", ignoreCase = true) -> "dust"
            else -> "severe"
        }
        val severity = when {
            text.contains("红色") || text.contains("red", ignoreCase = true) -> "red"
            text.contains("橙色") || text.contains("orange", ignoreCase = true) -> "orange"
            text.contains("黄色") || text.contains("yellow", ignoreCase = true) -> "yellow"
            text.contains("蓝色") || text.contains("blue", ignoreCase = true) -> "blue"
            else -> "advisory"
        }
        val stage = if (text.contains("解除")) "cleared" else "active"
        val summary = ext.primaryTitle.ifBlank { "$appLabel 气象预警" }.take(60)
        val cardKey = "weather_alert_${alertType}_${severity}"

        return baseSignal(ext, appLabel, LifeSignalCategory.WEATHER_ALERT, kind = "weather_alert", stage = stage, cardKey = cardKey)
            .copy(
                weatherAlertType = alertType,
                weatherSeverity = severity,
                summary = summary,
                isTransientCodeCard = false,
            )
    }

    // endregion

    // region Optional Expansion Pack Rules

    private fun extractEntertainment(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val seat = MOVIE_SEAT_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        val isEvent = seat != null || ENTERTAINMENT_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isEvent) return null

        val eta = extractEtaMinutes(text)
        val stage = when {
            text.contains("即将开场") || text.contains("即将开始") || (eta != null && eta <= 30) -> "starting_soon"
            text.contains("出票") || text.contains("取票") -> "ticket_ready"
            else -> "upcoming"
        }
        val summary = buildList {
            add(ext.primaryTitle.ifBlank { appLabel }.take(32))
            if (!seat.isNullOrBlank()) add(seat)
            if (eta != null) add("${eta}分钟后开场")
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.ENTERTAINMENT_EVENTS, kind = "entertainment", stage = stage)
            .copy(
                etaMinutes = eta,
                movieOrMealSeat = seat,
                storeOrBrand = appLabel,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractFocusTimer(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val isFocus = ext.input.isOngoing ||
            ext.input.category == Notification.CATEGORY_ALARM ||
            ext.input.category == Notification.CATEGORY_STOPWATCH ||
            ext.chronometerRemainingMinutes != null ||
            FOCUS_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isFocus) return null

        val eta = ext.chronometerRemainingMinutes ?: extractEtaMinutes(text)
        val stage = when {
            ext.progressPercent == 100 ||
                text.contains("完成") || text.contains("结束") || text.contains("成功种下") -> "completed"
            text.contains("休息") || text.contains("break", ignoreCase = true) -> "break"
            else -> "focusing"
        }
        val summary = buildList {
            add(appLabel)
            add(
                when (stage) {
                    "completed" -> "专注已完成"
                    "break" -> "番茄休息中"
                    else -> "专注计时中"
                },
            )
            if (eta != null && stage != "completed") add("剩余${eta}分钟")
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.FOCUS_TIMER, kind = "focus_timer", stage = stage)
            .copy(
                etaMinutes = eta,
                storeOrBrand = appLabel,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractBikeSharing(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val isBike = ext.input.isOngoing || BIKE_DISAMBIGUATION_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isBike) return null

        val durationMin = extractEtaMinutes(text)
        val stage = when {
            text.contains("已关锁") || text.contains("已还车") || text.contains("骑行结束") -> "locked"
            else -> "riding"
        }
        val summary = buildList {
            add(if (appLabel == "美团") "美团单车" else appLabel)
            add(if (stage == "locked") "已还车关锁" else "共享骑行中")
            if (durationMin != null) add("${durationMin}分钟")
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.BIKE_SHARING, kind = "bike_sharing", stage = stage)
            .copy(
                etaMinutes = durationMin,
                storeOrBrand = appLabel,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractDiningQueue(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val isQueue = DINING_QUEUE_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!isQueue) return null

        val queueNo = QUEUE_NO_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        val tablesAhead = TABLES_AHEAD_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val stage = when {
            text.contains("已过号") -> "expired"
            text.contains("即将到号") || (tablesAhead != null && tablesAhead in 1..5) -> "almost_ready"
            text.contains("请就餐") || text.contains("已叫号") || text.contains("已到号") || tablesAhead == 0 -> "called"
            else -> "waiting"
        }
        val summary = buildList {
            add(appLabel)
            if (!queueNo.isNullOrBlank()) add("排号$queueNo")
            if (tablesAhead != null) add("前方${tablesAhead}桌")
            else add(if (stage == "called") "已叫号请入座" else "等位排队中")
        }.joinToString(" · ")

        return baseSignal(ext, appLabel, LifeSignalCategory.DINING_QUEUE, kind = "dining_queue", stage = stage)
            .copy(
                movieOrMealSeat = queueNo,
                storeOrBrand = appLabel,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    private fun extractGroceryOrHotel(
        ext: TieredExtractedNotification,
        appLabel: String,
    ): ExtractedLifeSignal? {
        val text = ext.combinedText
        val pkgLower = ext.input.packageName.lowercase(Locale.ROOT)
        val isGrocery = pkgLower.contains("hippo") || pkgLower.contains("yaya") ||
            text.contains("配送") || text.contains("生鲜") || text.contains("送达")
        if (isGrocery) {
            val eta = extractEtaMinutes(text)
            val stage = when {
                text.contains("已送达") || text.contains("已签收") -> "delivered"
                text.contains("配送中") || text.contains("即将送达") -> "delivering"
                else -> "preparing"
            }
            return baseSignal(ext, appLabel, LifeSignalCategory.GROCERY_HOTEL, kind = "grocery", stage = stage)
                .copy(
                    etaMinutes = eta,
                    storeOrBrand = appLabel,
                    summary = "$appLabel · ${if (stage == "delivered") "生鲜已送达" else "生鲜配送中"}",
                    isTransientCodeCard = true,
                )
        }

        // Hotel / travel booking (携程/飞猪/去哪儿)
        val hasBookingKeyword = HOTEL_TRAVEL_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        if (!hasBookingKeyword) return null

        // If it actually has a flight/train number, extract ticket fields too!
        val trainOrFlight = TRAIN_NO_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
            ?: FLIGHT_NO_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
        val stage = when {
            text.contains("退房") -> "checkout_soon"
            text.contains("办理入住") || text.contains("今日入住") -> "checkin_today"
            else -> "upcoming"
        }
        val dest = extractDestination(ext.primaryTitle, text)
        return baseSignal(ext, appLabel, LifeSignalCategory.GROCERY_HOTEL, kind = "hotel_booking", stage = stage)
            .copy(
                destination = dest,
                trainOrFlightNo = trainOrFlight,
                storeOrBrand = appLabel,
                summary = ext.primaryTitle.ifBlank { "$appLabel 行程提醒" }.take(48),
                isTransientCodeCard = false,
            )
    }

    // endregion

    // region Generic / Custom / Opt-In Sensitive App Rule

    private fun extractGenericOrCustomApp(
        ext: TieredExtractedNotification,
        appLabel: String,
        category: LifeSignalCategory?,
    ): ExtractedLifeSignal {
        val kind = category?.wireKey ?: "custom_app"
        val stage = if (ext.input.isOngoing) "ongoing" else "notified"
        val eta = extractEtaMinutes(ext.combinedText) ?: ext.chronometerRemainingMinutes
        val summary = listOf(ext.primaryTitle, ext.primaryText)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" · ")
            .take(80)
            .ifBlank { "$appLabel 通知" }

        return baseSignal(ext, appLabel, category, kind = kind, stage = stage)
            .copy(
                etaMinutes = eta,
                storeOrBrand = appLabel,
                summary = summary,
                isTransientCodeCard = true,
            )
    }

    // endregion

    // region Extraction Helpers

    private fun baseSignal(
        ext: TieredExtractedNotification,
        appLabel: String,
        category: LifeSignalCategory?,
        kind: String,
        stage: String,
        cardKey: String = "${ext.input.packageName.lowercase(Locale.ROOT)}:${kind}:${ext.input.notificationKey.hashCode()}",
    ): ExtractedLifeSignal = ExtractedLifeSignal(
        cardKey = cardKey,
        packageName = ext.input.packageName,
        appLabel = appLabel,
        category = category,
        categoryWire = category?.wireKey ?: "custom_app",
        kind = kind,
        stage = stage,
        isOngoing = ext.input.isOngoing,
        extractedTier = ext.tier,
        capturedAtMs = ext.input.postTimeMs,
        progressPercent = ext.progressPercent,
        rawTitle = ext.primaryTitle.take(200),
        rawText = ext.primaryText.take(600),
    )

    internal fun extractEtaMinutes(text: String): Int? {
        HOUR_MIN_REGEX.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val total = h * 60 + min
            if (total in 1..1440) return total
        }
        ETA_MIN_REGEXES.forEach { regex ->
            regex.find(text)?.let { m ->
                val min = m.groupValues[1].toIntOrNull()
                if (min != null && min in 0..720) return min
            }
        }
        return null
    }

    internal fun extractCarriageSeat(text: String): String? {
        CARRIAGE_SEAT_REGEX.find(text)?.let { m ->
            val car = m.groupValues[1]
            val seat = m.groupValues[2].uppercase(Locale.ROOT)
            return "${car}车${seat}"
        }
        CARRIAGE_BERTH_REGEX.find(text)?.let { m ->
            return m.groupValues[1].replace(" ", "")
        }
        SEAT_ONLY_REGEX.find(text)?.let { m ->
            return m.groupValues[1].trim().uppercase(Locale.ROOT)
        }
        return null
    }

    internal fun extractGatePlatform(text: String): String? {
        GATE_BEFORE_REGEX.find(text)?.let { m ->
            val label = m.groupValues[1]
            val code = m.groupValues[2].uppercase(Locale.ROOT)
            return "${code}${label}"
        }
        GATE_AFTER_REGEX.find(text)?.let { m ->
            return m.groupValues[1].replace(" ", "").uppercase(Locale.ROOT)
        }
        PLATFORM_REGEX.find(text)?.let { m ->
            return m.groupValues[1].replace(" ", "")
        }
        return null
    }

    internal fun extractPickupCode(text: String): String? {
        PICKUP_CODE_LABELED_REGEX.find(text)?.let { m ->
            return m.groupValues[1].uppercase(Locale.ROOT)
        }
        PICKUP_CODE_COMPACT_REGEX.find(text)?.let { m ->
            val candidate = m.groupValues[1].uppercase(Locale.ROOT)
            // Exclude common train numbers like G102 / D301 if text mentions train keywords
            if (!text.contains("列车") && !text.contains("检票") && !text.contains("高铁")) {
                return candidate
            }
        }
        return null
    }

    internal fun extractParcelCode(text: String): String? {
        PARCEL_CODE_LABELED_REGEX.find(text)?.let { m ->
            return m.groupValues[1].trim()
        }
        PARCEL_HYPHEN_CODE_REGEX.find(text)?.let { m ->
            return m.groupValues[1].trim()
        }
        return null
    }

    internal fun extractPlateTail(text: String): String? {
        PLATE_TAIL_LABELED_REGEX.find(text)?.let { m ->
            return m.groupValues[1].uppercase(Locale.ROOT)
        }
        CN_PLATE_REGEX.find(text)?.let { m ->
            val suffix = m.groupValues[1].uppercase(Locale.ROOT)
            return suffix.takeLast(4)
        }
        return null
    }

    internal fun extractDelayMinutes(text: String): Int? {
        DELAY_MIN_REGEX.find(text)?.let { m ->
            return m.groupValues[1].toIntOrNull()?.coerceIn(1, 1440)
        }
        DELAY_HOUR_REGEX.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return null
            return (h * 60).coerceIn(30, 1440)
        }
        return null
    }

    internal fun extractCityPair(text: String): Pair<String?, String?> {
        CITY_PAIR_REGEX.find(text)?.let { m ->
            val from = m.groupValues[1].trim()
            val to = m.groupValues[2].trim()
            if (from.length in 2..8 && to.length in 2..8) {
                return from to to
            }
        }
        return null to null
    }

    internal fun extractDestination(title: String, text: String): String? {
        DEST_REGEX.find(text)?.let { m ->
            val clean = m.groupValues[1].trim().trimEnd('，', ',', '。', '.', '；', ';', ')', '）')
            if (clean.length in 2..28) return clean
        }
        DEST_EN_REGEX.find(text)?.let { m ->
            val clean = m.groupValues[1].trim()
            if (clean.length in 2..32) return clean
        }
        if (title.startsWith("导航至") || title.startsWith("前往")) {
            val rest = title.removePrefix("导航至").removePrefix("前往").trim()
            if (rest.length in 2..24) return rest
        }
        return null
    }

    private fun extractStoreName(title: String, text: String): String? {
        STORE_BRACKET_REGEX.find(text)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.length in 2..20 && !name.contains("外卖") && !name.contains("通知")) {
                return name
            }
        }
        if (title.length in 2..18 && !title.contains("骑手") && !title.contains("外卖") && !title.contains("订单")) {
            return title
        }
        return null
    }

    // endregion

    // region Constants & Regexes

    private val NAV_KEYWORDS = listOf("导航", "剩余", "预计", "分钟", "公里", "km", "min", "到达", "Turn", "Head ")
    private val RIDE_DISAMBIGUATION_KEYWORDS = listOf("打车", "快车", "专车", "网约车", "司机", "接驾", "上车点", "车牌", "尾号")
    private val RIDE_KEYWORDS = listOf("打车", "快车", "专车", "司机", "接驾", "上车点", "行程中", "送往", "车牌", "尾号", "到达目的地")
    private val FOOD_DELIVERY_KEYWORDS = listOf("外卖", "骑手", "送达", "配送", "取餐", "接单", "备餐", "出餐")
    private val DRINK_KEYWORDS = listOf("取餐", "取茶", "取杯", "出餐", "制作完成", "制作中", "咖啡", "奶茶", "饮品", "ready")
    private val PARCEL_KEYWORDS = listOf("取件", "快递", "包裹", "驿站", "快递柜", "派送", "派件", "签收", "丰巢")
    private val WEATHER_ALERT_KEYWORDS = listOf("预警", "暴雨", "大风", "台风", "雷电", "雷暴", "寒潮", "高温", "暴雪", "冰雹", "大雾", "沙尘", "warning", "advisory")
    private val ENTERTAINMENT_KEYWORDS = listOf("开场", "影厅", "电影", "演出", "演唱会", "排", "座", "检票", "出票")
    private val FOCUS_KEYWORDS = listOf("专注", "番茄", "计时", "休息", "种树", "focus", "pomodoro")
    private val BIKE_DISAMBIGUATION_KEYWORDS = listOf("单车", "骑行", "开锁", "关锁", "还车", "助力车")
    private val DINING_QUEUE_KEYWORDS = listOf("排号", "等位", "前方", "叫号", "到号", "就餐", "桌")
    private val HOTEL_TRAVEL_KEYWORDS = listOf("酒店", "入住", "退房", "航班", "列车", "高铁", "值机", "登机", "行程")

    private val HOUR_MIN_REGEX = Regex("""(\d{1,2})\s*(?:小时|hr|hrs|h)\s*(\d{1,2})\s*(?:分钟?|min|m)""", RegexOption.IGNORE_CASE)
    private val ETA_MIN_REGEXES = listOf(
        Regex("""(?:剩余|还有|约|预计|距离到达|还需)\s*(\d{1,3})\s*分钟?"""),
        Regex("""(\d{1,3})\s*分钟后?(?:到达|送达|开场|开始|签到|发车|登机|起飞|取餐|完成)"""),
        Regex("""(\d{1,3})\s*(?:min|mins|minutes)\b""", RegexOption.IGNORE_CASE),
    )
    private val TRAIN_NO_REGEX = Regex("""(?<![A-Za-z0-9])([GDZTKCLY]\d{1,4})(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val FLIGHT_NO_REGEX = Regex(
        """(?<![A-Za-z0-9])((?:CA|MU|CZ|HU|ZH|MF|3U|SC|HO|9C|FM|GS|KN|PN|EU|GJ|TV|AQ|JD|BK|NS|QW|DZ|DR|8L|G5|OQ|UQ|NH|JL|SQ|CX|UA|AA|DL|LH|BA|AF)\d{3,4})(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val CARRIAGE_SEAT_REGEX = Regex("""(\d{1,2})\s*车(?:厢)?\s*(\d{1,2}[A-DFa-df])(?:号|座)?""")
    private val CARRIAGE_BERTH_REGEX = Regex("""(\d{1,2}\s*车(?:厢)?\s*\d{1,3}(?:号)?(?:上|中|下)铺)""")
    private val SEAT_ONLY_REGEX = Regex("""(?:座位|座号|席位)[:：\s]*(\d{1,2}[A-Fa-f])""")
    private val GATE_BEFORE_REGEX = Regex("""(检票口|登机口|登机门)[:：\s]*([A-Za-z0-9\-]{1,6})""")
    private val GATE_AFTER_REGEX = Regex("""([A-Za-z0-9]{1,4}\s*(?:检票口|登机口))""")
    private val PLATFORM_REGEX = Regex("""(\d{1,2}\s*站台)""")
    private val PICKUP_CODE_LABELED_REGEX = Regex("""(?:取餐码|取茶码|取茶号|取单号|取餐号|取杯码)[:：\s#]*([A-Za-z]?\d{2,5}[A-Za-z]?)""")
    private val PICKUP_CODE_COMPACT_REGEX = Regex("""(?<![A-Za-z0-9])([A-Z]\d{3,4})(?![A-Za-z0-9])""")
    private val PARCEL_CODE_LABELED_REGEX = Regex("""(?:取件码|提货码|凭码)[:：\s]*([A-Za-z0-9]{1,4}(?:-[A-Za-z0-9]{1,4}){1,3}|[A-Za-z0-9]{4,10})""")
    private val PARCEL_HYPHEN_CODE_REGEX = Regex("""(?<![0-9])(\d{1,3}-\d{1,2}-\d{3,5})(?![0-9])""")
    private val PARCEL_STATION_REGEX = Regex("""([\u4e00-\u9fa5A-Za-z0-9]{2,14}(?:菜鸟驿站|驿站|丰巢|快递柜|速递易))""")
    private val PLATE_TAIL_LABELED_REGEX = Regex("""(?:车牌尾号|尾号)[:：\s]*([A-Za-z0-9]{3,5})""")
    private val CN_PLATE_REGEX = Regex("""[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-Z][·•\s]?([A-Z0-9]{5,6})""")
    private val DELAY_MIN_REGEX = Regex("""(?:延误|晚点)\s*(?:约)?\s*(\d{1,3})\s*分""")
    private val DELAY_HOUR_REGEX = Regex("""(?:延误|晚点)\s*(?:约)?\s*(\d{1,2})\s*小时""")
    private val CITY_PAIR_REGEX = Regex("""([\u4e00-\u9fa5]{2,8})\s*(?:→|->|—|至)\s*([\u4e00-\u9fa5]{2,8})""")
    private val DEST_REGEX = Regex("""(?:前往|目的地|开往|导航至|去往|终点)[:：\s]*([^\s,，。；;|·]{2,24})""")
    private val DEST_EN_REGEX = Regex("""(?:to|toward|towards)\s+([A-Za-z0-9][A-Za-z0-9 '\-]{2,28})""", RegexOption.IGNORE_CASE)
    private val STORE_BRACKET_REGEX = Regex("""[【\[]([^】\]]{2,20})[】\]]""")
    private val MOVIE_SEAT_REGEX = Regex("""((?:\d{1,2}号?厅\s*)?\d{1,2}排\d{1,2}座)""")
    private val QUEUE_NO_REGEX = Regex("""(?:排号|号码|号牌)[:：\s]*([A-Z]?\d{1,4})""", RegexOption.IGNORE_CASE)
    private val TABLES_AHEAD_REGEX = Regex("""(?:前方|前面|还有)\s*(\d{1,3})\s*桌""")

    // endregion
}
