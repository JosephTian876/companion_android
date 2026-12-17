package com.companion.space.core.model

import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.MapFeatureMode

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT,
    ATMOSPHERE_AUTO,
}

enum class AccentPalettePreset(
    val title: String,
    val subtitle: String,
) {
    BOTANICAL_JADE("极光薄荷", "默认清润青绿"),
    DEEP_SEA_BLUE("深海静蓝", "沉静澄澈海蓝"),
    DUSK_ROSE("暮色玫瑰", "柔和暖粉玫瑰"),
    SUNSET_CORAL("日落珊瑚", "温暖珊瑚陶土"),
    FOREST_TEAL("森林青绿", "深邃松林黛青"),
    MIST_LILAC("雾紫丁香", "轻盈微醺紫罗兰"),
    MOONLIGHT_SILVER("月光银灰", "极简清雅石墨灰"),
}

enum class HapticIntensity {
    OFF,
    SUBTLE,
    STANDARD,
}

enum class CoordSystemMode {
    AUTO,
    WGS84,
    GCJ02,
}

enum class LocationShareMode {
    OFF,
    FOREGROUND_ONLY,
    CONTINUOUS_BACKGROUND,
}

enum class TravelReactionMode(
    val wireValue: String,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
) {
    SILENT(
        wireValue = "silent",
        title = "静默仅同步",
        shortTitle = "静默同步",
        subtitle = "仅静默同步旅途轨迹与地图展示，不触发主动消息",
    ),
    MILESTONES(
        wireValue = "milestones",
        title = "仅关键节点（推荐）",
        shortTitle = "关键节点",
        subtitle = "仅在到达机场、航班落地、跨城抵达或深夜到家时轻声关心",
    ),
    ACTIVE(
        wireValue = "active",
        title = "积极陪伴",
        shortTitle = "积极陪伴",
        subtitle = "在出发、候机、换乘与落地等旅途进展中更积极地陪伴互动",
    );

    companion object {
        fun fromWire(raw: String?): TravelReactionMode =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: MILESTONES
    }

    /** Maps the unified travel companion mode onto the legacy `proactive_travel_mode` wire field. */
    fun toProactiveTravelMode(): ProactiveTravelMode = when (this) {
        ACTIVE -> ProactiveTravelMode.WARM_CHECK_IN
        SILENT, MILESTONES -> ProactiveTravelMode.MINIMAL_QUIET
    }
}

enum class CallTalkMode {
    CONTINUOUS_VAD,
    PUSH_TO_TALK,
}

enum class ReaderLineSpacing(val label: String, val multiplier: Float) {
    COMPACT("紧凑", 1.4f),
    COMFORTABLE("舒适", 1.7f),
    SPACIOUS("宽松", 2.0f),
}

enum class ReaderFontChoice(val label: String) {
    SYSTEM("系统"),
    SERIF("宋体"),
    SANS("黑体"),
}

enum class ReaderPaperTheme(val label: String) {
    XUAN_PAPER("宣纸"),
    WARM_APRICOT("暖杏"),
    PINE_GREEN("松绿"),
    NIGHT_INK("夜墨"),
}

/**
 * User-selectable data sharing fidelity for life signals & system native signals.
 * Zero paternalistic hard-blocks: user chooses exact granularity freely.
 */
enum class LifeSignalDetailLevel(
    val wireValue: String,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
) {
    FULL_RAW(
        wireValue = "full_raw",
        title = "全量原始共享",
        shortTitle = "全量原始",
        subtitle = "已选生活类通知可包含标题、正文和取件码。敏感应用及未识别应用只传状态",
    ),
    RICH_COMPANION(
        wireValue = "rich_companion",
        title = "完整贴心伴侣",
        shortTitle = "完整伴侣",
        subtitle = "紧凑结构化提取：保留车次/航班、车厢座位(05车12A)、检票口、取餐/取件码、目的地、店铺、车牌尾号与 ETA",
    ),
    BALANCED(
        wireValue = "balanced",
        title = "平衡伴侣（默认）",
        shortTitle = "平衡伴侣",
        subtitle = "保留目的地、车次、座位、检票口和预计时间，不附通知正文或取件码",
    ),
    MINIMAL(
        wireValue = "minimal",
        title = "极简状态",
        shortTitle = "极简状态",
        subtitle = "仅分享状态及大致时间，不含具体名称、行程编号和原文",
    );

    companion object {
        fun fromWire(raw: String?): LifeSignalDetailLevel =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

/**
 * Proactive outing greeting preference synced to gateway (`proactive_travel_mode`).
 * Code default is strictly [MINIMAL_QUIET] with 1-click toggle to [WARM_CHECK_IN].
 */
enum class ProactiveTravelMode(
    val wireValue: String,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
) {
    MINIMAL_QUIET(
        wireValue = "minimal_quiet",
        title = "极简静默派（默认）",
        shortTitle = "极简静默派",
        subtitle = "平时聊天时自然知晓，仅在晚归、长途、延误或到家时轻声关心",
    ),
    WARM_CHECK_IN(
        wireValue = "warm_check_in",
        title = "贴心报平安派",
        shortTitle = "贴心报平安派",
        subtitle = "导航快到、外卖/饮品就绪或连上家 Wi-Fi 到家时发一句轻声关怀（行车中自动静音）",
    );

    companion object {
        fun fromWire(raw: String?): ProactiveTravelMode =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: MINIMAL_QUIET
    }

    /** Maps the legacy `proactive_travel_mode` value onto the unified [TravelReactionMode]. */
    fun toTravelReactionMode(): TravelReactionMode = when (this) {
        WARM_CHECK_IN -> TravelReactionMode.ACTIVE
        MINIMAL_QUIET -> TravelReactionMode.MILESTONES
    }
}

enum class LifeSignalCategoryGroup(
    val title: String,
    val subtitle: String,
) {
    GOLD_PACK("核心生活包", "日常导航、票务、打车、外卖饮品、快递与极端天气预警"),
    EXPANSION_PACK("扩展场景包", "按需开启电影演出、专注计时、骑行、排号与生鲜酒旅"),
    SENSITIVE_OPT_IN("高自主扩展类目", "需同时选择类别和具体应用，只分享通知状态"),
}

private val packageNamePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+")

fun normalizedPackageName(input: String): String? =
    input.trim().takeIf { it.length <= 255 && packageNamePattern.matches(it) }?.lowercase()

enum class LifeSignalCategory(
    val wireKey: String,
    val title: String,
    val subtitle: String,
    val group: LifeSignalCategoryGroup,
) {
    // Core Life Pack
    NAVIGATION("navigation", "导航出行", "高德地图、百度地图、Google Maps、腾讯地图", LifeSignalCategoryGroup.GOLD_PACK),
    TRAVEL_TICKETS("travel_tickets", "票务行程", "铁路12306、航旅纵横、飞常准（自动同步行程单与座位/检票口）", LifeSignalCategoryGroup.GOLD_PACK),
    RIDE_HAILING("ride_hailing", "打车行程", "滴滴出行、高德打车、T3、曹操出行", LifeSignalCategoryGroup.GOLD_PACK),
    FOOD_DELIVERY("food_delivery", "外卖配送", "美团外卖、饿了么、京东外卖/达达", LifeSignalCategoryGroup.GOLD_PACK),
    DRINK_PICKUP("drink_pickup", "饮品取餐", "瑞幸、霸王茶姬、喜茶、星巴克、库迪取餐码", LifeSignalCategoryGroup.GOLD_PACK),
    PARCEL_DELIVERY("parcel_delivery", "快递取件", "菜鸟、顺丰速运、京东快递取件提醒", LifeSignalCategoryGroup.GOLD_PACK),
    WEATHER_ALERT("weather_alert", "极端天气预警", "系统天气、彩云天气、墨迹天气预警直连", LifeSignalCategoryGroup.GOLD_PACK),

    // Optional Expansion Packs
    ENTERTAINMENT_EVENTS("entertainment_events", "电影与演出", "猫眼、淘票票、大麦开场与座位提醒", LifeSignalCategoryGroup.EXPANSION_PACK),
    FOCUS_TIMER("focus_timer", "专注计时", "Forest、番茄ToDo、滴答清单（专注中自动免打扰）", LifeSignalCategoryGroup.EXPANSION_PACK),
    BIKE_SHARING("bike_sharing", "共享骑行", "哈啰单车、美团单车骑行状态", LifeSignalCategoryGroup.EXPANSION_PACK),
    DINING_QUEUE("dining_queue", "餐饮排号", "海底捞、美味不用等排队进展", LifeSignalCategoryGroup.EXPANSION_PACK),
    GROCERY_HOTEL("grocery_hotel", "生鲜与酒旅", "盒马、叮咚买菜、携程、飞猪、去哪儿", LifeSignalCategoryGroup.EXPANSION_PACK),

    // Sensitive Opt-In Categories (default unchecked = false, NEVER hard-blocked!)
    SENSITIVE_IM("sensitive_im", "即时通讯通知", "微信、QQ、Telegram、WhatsApp、飞书、钉钉等", LifeSignalCategoryGroup.SENSITIVE_OPT_IN),
    SENSITIVE_SMS_OTP("sensitive_sms_otp", "短信与验证码", "系统短信与动态验证通知", LifeSignalCategoryGroup.SENSITIVE_OPT_IN),
    SENSITIVE_FINANCE("sensitive_finance", "银行与支付通知", "支付宝、云闪付及银行动账通知", LifeSignalCategoryGroup.SENSITIVE_OPT_IN),
    SENSITIVE_EMAIL("sensitive_email", "电子邮件通知", "常用个人与工作邮箱通知", LifeSignalCategoryGroup.SENSITIVE_OPT_IN),
    SENSITIVE_SECURITY("sensitive_security", "安全与验证应用", "密码管理器与二次验证通知", LifeSignalCategoryGroup.SENSITIVE_OPT_IN);

    val isSensitiveOptIn: Boolean
        get() = group == LifeSignalCategoryGroup.SENSITIVE_OPT_IN

    companion object {
        fun fromWireKey(raw: String?): LifeSignalCategory? =
            entries.firstOrNull { it.wireKey.equals(raw?.trim(), ignoreCase = true) }
    }
}

/**
 * All privacy-sensitive features MUST default to false (explicit opt-in on device).
 */
data class PrivacySettings(
    // Mandatory opt-in switches (ALL DEFAULT OFF = false!)
    val healthConnectEnabled: Boolean = false,
    val healthStepsEnabled: Boolean = false,
    val stepGrantId: String = "",
    val healthSleepEnabled: Boolean = false,
    val healthHeartRateEnabled: Boolean = false,
    val healthBloodPressureEnabled: Boolean = false,
    val healthExerciseEnabled: Boolean = false,
    val healthAverageRateEnabled: Boolean = false,
    val healthWorkoutDetailsEnabled: Boolean = false,
    val healthBackgroundEnabled: Boolean = false,
    val nowPlayingEnabled: Boolean = false,
    val gentleRoutineEnabled: Boolean = false,
    val screenHeartbeatEnabled: Boolean = false,
    val deviceStatusSharingEnabled: Boolean = true,

    // Life Signals & System Native Context (ALL opt-ins DEFAULT OFF = false; zero hard-blocks!)
    val lifeSignalsEnabled: Boolean = false,
    val lifeSignalEnabledCategories: Set<String> = emptySet(),
    val lifeSignalCustomPackages: List<String> = emptyList(),
    val lifeSignalDetailLevel: LifeSignalDetailLevel = LifeSignalDetailLevel.BALANCED,
    val lifeSignalTransientTtlHours: Int = 4,
    val lifeSignalPersistTransient: Boolean = false,
    val systemContextSignalsEnabled: Boolean = false,
    val proactiveTravelMode: ProactiveTravelMode = ProactiveTravelMode.MINIMAL_QUIET,
    val homeWifiAnchorHash: String = "",
    val homeWifiAnchorLabel: String = "",
    val workWifiAnchorHash: String = "",
    val workWifiAnchorLabel: String = "",
    val wifiAnchorSalt: String = "",

    // Location & Activity explicit consent switches (DEFAULT OFF)
    val locationSharingEnabled: Boolean = false,
    val locationGrantId: String = "",
    val externalAddressLookup: Boolean = false,
    val externalMapTiles: Boolean = false,
    val locationShareMode: LocationShareMode = LocationShareMode.OFF,
    val locationPausedUntilEpochMs: Long = 0L,
    val locationActivityNote: String = "",
    val foregroundActivityEnabled: Boolean = false,
    val activityPrivacyMode: Boolean = true,
    val coordSystemMode: CoordSystemMode = CoordSystemMode.AUTO,
    val travelReactionMode: TravelReactionMode = TravelReactionMode.MILESTONES,
    val activeTripPlanJson: String = "",

    // Visual & Tactile Preferences
    val mapFeatureMode: MapFeatureMode = MapFeatureMode.AUTO,
    val gameFeatureMode: GameFeatureMode = GameFeatureMode.AUTO,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentPalette: AccentPalettePreset = AccentPalettePreset.BOTANICAL_JADE,
    val dynamicAvatarThemeEnabled: Boolean = false,
    val frostedDepth: Float = 0f,
    val customAvatarPath: String = "",
    val dayWallpaperPath: String = "",
    val nightWallpaperPath: String = "",
    val atmosphereParticlesEnabled: Boolean = true,
    val showCottageScheduleCapsule: Boolean = true,
    val hapticIntensity: HapticIntensity = HapticIntensity.STANDARD,
    val liveUpdatesEnabled: Boolean = true,

    // Call, Watch Together & Reader UX preferences
    val callTalkMode: CallTalkMode = CallTalkMode.CONTINUOUS_VAD,
    val callTtsLanguage: String = "follow_plugin_tts",
    val backgroundVoiceFgsEnabled: Boolean = true,
    val watchTogetherAutoDuckAudio: Boolean = false,
    val readerFontSizeSp: Float = 17f,
    val readerLineSpacing: ReaderLineSpacing = ReaderLineSpacing.COMFORTABLE,
    val readerFontChoice: ReaderFontChoice = ReaderFontChoice.SYSTEM,
    val readerPaperTheme: ReaderPaperTheme = ReaderPaperTheme.XUAN_PAPER,
    val readerEyeCareFilter: Boolean = false,
    val readerAutoScroll: Boolean = false,
    val readerVolumeKeyPageTurn: Boolean = false,

    // Saved connection metadata (tokens stay ONLY in ResilientTokenVault!)
    val pairingId: String = "",
    val gatewayBaseUrl: String = "",
    val gatewayFallbackUrls: List<String> = emptyList(),
    val trustedCleartextHosts: List<String> = emptyList(),
    val deviceName: String = "",
    val customRoleAlias: String = "",
    val customUpdateMirrorUrl: String = "",
) {
    /** An explicit pairing starts with its own grants. Personal files stay on this device. */
    fun withoutPairingGrants() = copy(
        gatewayFallbackUrls = emptyList(),
        customRoleAlias = "",
        healthConnectEnabled = false,
        healthStepsEnabled = false,
        healthSleepEnabled = false,
        healthHeartRateEnabled = false,
        healthBloodPressureEnabled = false,
        healthExerciseEnabled = false,
        healthAverageRateEnabled = false,
        healthWorkoutDetailsEnabled = false,
        healthBackgroundEnabled = false,
        nowPlayingEnabled = false,
        gentleRoutineEnabled = false,
        screenHeartbeatEnabled = false,
        deviceStatusSharingEnabled = false,
        lifeSignalsEnabled = false,
        lifeSignalEnabledCategories = emptySet(),
        lifeSignalCustomPackages = emptyList(),
        lifeSignalPersistTransient = false,
        systemContextSignalsEnabled = false,
        locationSharingEnabled = false,
        locationShareMode = LocationShareMode.OFF,
        externalAddressLookup = false,
        externalMapTiles = false,
        locationActivityNote = "",
        foregroundActivityEnabled = false,
        homeWifiAnchorHash = "",
        workWifiAnchorHash = "",
        homeWifiAnchorLabel = "",
        workWifiAnchorLabel = "",
        wifiAnchorSalt = "",
        activeTripPlanJson = "",
    )

    fun withHealthEnabled(enabled: Boolean): PrivacySettings = if (enabled) copy(healthConnectEnabled = true)
        else copy(
            healthConnectEnabled = false, healthStepsEnabled = false, healthSleepEnabled = false,
            healthHeartRateEnabled = false, healthBloodPressureEnabled = false,
            healthExerciseEnabled = false, healthAverageRateEnabled = false,
            healthWorkoutDetailsEnabled = false, healthBackgroundEnabled = false,
        )

    fun isLocationStealthActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        locationPausedUntilEpochMs > nowMs

    val effectiveLocationShareMode: LocationShareMode
        get() = if (locationSharingEnabled) locationShareMode else LocationShareMode.OFF

    fun allowsLocationUpdate(visible: Boolean, manual: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean =
        !isLocationStealthActive(nowMs) && (manual || when (effectiveLocationShareMode) {
            LocationShareMode.OFF -> false
            LocationShareMode.FOREGROUND_ONLY -> visible
            LocationShareMode.CONTINUOUS_BACKGROUND -> true
        })

    /**
     * Strict background location gate: ONLY true when the user explicitly chose
     * [LocationShareMode.CONTINUOUS_BACKGROUND] and is NOT in 1-hour stealth pause.
     * Guarantees [LocationShareMode.FOREGROUND_ONLY] NEVER triggers background GPS,
     * boot recovery, WorkManager heartbeats, or network-reconnect fixes.
     */
    fun allowsBackgroundLocationWork(nowMs: Long = System.currentTimeMillis()): Boolean =
        effectiveLocationShareMode == LocationShareMode.CONTINUOUS_BACKGROUND &&
            !isLocationStealthActive(nowMs)

    /**
     * Strict opt-in gate for hardware step counter (`TYPE_STEP_COUNTER`):
     * requires BOTH master [healthConnectEnabled] AND [healthStepsEnabled] to be explicitly ON.
     * Prevents silent step tracking/upload merely because `ACTIVITY_RECOGNITION` was granted.
     */
    val allowsHardwareStepTracking: Boolean
        get() = healthConnectEnabled && healthStepsEnabled

    /** Canonical unified travel companion pacing switch (syncs both legacy fields). */
    val unifiedTravelMode: TravelReactionMode
        get() = travelReactionMode

    fun withUnifiedTravelMode(mode: TravelReactionMode): PrivacySettings = copy(
        travelReactionMode = mode,
        proactiveTravelMode = mode.toProactiveTravelMode(),
    )
}

/** Reset only visual choices. Personal, privacy, call and input preferences remain in force. */
fun PrivacySettings.withDefaultAppearance(): PrivacySettings {
    val defaults = PrivacySettings()
    return copy(
        themeMode = defaults.themeMode,
        accentPalette = defaults.accentPalette,
        dynamicAvatarThemeEnabled = defaults.dynamicAvatarThemeEnabled,
        frostedDepth = defaults.frostedDepth,
        customAvatarPath = "",
        dayWallpaperPath = "",
        nightWallpaperPath = "",
        atmosphereParticlesEnabled = defaults.atmosphereParticlesEnabled,
        showCottageScheduleCapsule = defaults.showCottageScheduleCapsule,
        readerFontSizeSp = defaults.readerFontSizeSp,
        readerLineSpacing = defaults.readerLineSpacing,
        readerFontChoice = defaults.readerFontChoice,
        readerPaperTheme = defaults.readerPaperTheme,
        readerEyeCareFilter = defaults.readerEyeCareFilter,
    )
}
