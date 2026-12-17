package com.companion.space.core.search

import androidx.compose.runtime.Immutable
import com.companion.space.core.model.GameDescriptor
import com.companion.space.feature.games.GameCatalogMetadataResolver
import com.companion.space.feature.settings.SettingsHubCategory
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.navigation.AppDestination

enum class SettingsSubExpand {
    NONE,
    PAIRED_DEVICES,
    LIFE_PACK_3B,
    LIFE_PACK_SENSITIVE,
    OEM_KEEP_ALIVE_GUIDE,
    ADVANCED_DEBUG,
}

/**
 * Strongly-typed settings anchor keys shared between UI composables and [SettingSearchRegistry].
 * Every enum value is guarded by unit tests to guarantee 100% search registration coverage.
 */
enum class SettingAnchorKey(
    val category: SettingsHubCategory?,
    val requiresSubExpand: SettingsSubExpand = SettingsSubExpand.NONE,
    val parentMasterAnchor: SettingAnchorKey? = null,
) {
    // Card 1: 小屋连接 (8)
    CONN_STATUS(SettingsHubCategory.CONNECTION),
    CONN_PAIRING(SettingsHubCategory.CONNECTION),
    CONN_DIAGNOSTICS(SettingsHubCategory.CONNECTION),
    CONN_MAP_FEATURE_MODE(SettingsHubCategory.CONNECTION),
    CONN_GAME_FEATURE_MODE(SettingsHubCategory.CONNECTION),
    CONN_ROLE_ALIAS(SettingsHubCategory.CONNECTION),
    CONN_PAIRED_DEVICES(SettingsHubCategory.CONNECTION, SettingsSubExpand.PAIRED_DEVICES),
    CONN_SIGN_OUT(SettingsHubCategory.CONNECTION),

    // Card 2: 视觉与感官 (12)
    APP_THEME_MODE(SettingsHubCategory.APPEARANCE),
    APP_DYNAMIC_AVATAR_THEME(SettingsHubCategory.APPEARANCE),
    APP_ACCENT_PALETTE(SettingsHubCategory.APPEARANCE),
    APP_FROSTED_DEPTH(SettingsHubCategory.APPEARANCE),
    APP_CUSTOM_AVATAR(SettingsHubCategory.APPEARANCE),
    APP_DAY_WALLPAPER(SettingsHubCategory.APPEARANCE),
    APP_NIGHT_WALLPAPER(SettingsHubCategory.APPEARANCE),
    APP_ICON_CUSTOMIZER(SettingsHubCategory.APPEARANCE),
    APP_ICON_PIN_AVATAR(SettingsHubCategory.APPEARANCE),
    APP_ATMOSPHERE_PARTICLES(SettingsHubCategory.APPEARANCE),
    APP_HOME_COTTAGE_SCHEDULE_CAPSULE(SettingsHubCategory.APPEARANCE),
    APP_HAPTIC_INTENSITY(SettingsHubCategory.APPEARANCE),
    APP_LIVE_UPDATES(SettingsHubCategory.APPEARANCE),
    APP_CALL_MODE(SettingsHubCategory.APPEARANCE),
    APP_CALL_LANGUAGE(SettingsHubCategory.APPEARANCE),
    APP_CALL_BACKGROUND_SERVICE(SettingsHubCategory.APPEARANCE),
    APP_WATCH_DUCK(SettingsHubCategory.APPEARANCE),
    APP_READER_STYLE(SettingsHubCategory.APPEARANCE),
    APP_READER_PAPER(SettingsHubCategory.APPEARANCE),
    APP_READER_EYE(SettingsHubCategory.APPEARANCE),
    APP_READER_SCROLL(SettingsHubCategory.APPEARANCE),
    APP_READER_VOLUME(SettingsHubCategory.APPEARANCE),

    // Card 3: 生活与健康感知 (39)
    LIFE_HEALTH_MASTER(SettingsHubCategory.LIFE_HEALTH),
    LIFE_HEALTH_STEPS(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),
    LIFE_HEALTH_SLEEP(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),
    LIFE_HEALTH_HEART_RATE(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),
    LIFE_HEALTH_AVERAGE_RATE(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),
    LIFE_HEALTH_BLOOD_PRESSURE(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),
    LIFE_HEALTH_EXERCISE(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),
    LIFE_HEALTH_WORKOUT_DETAILS(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_EXERCISE),
    LIFE_HEALTH_BACKGROUND(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),
    LIFE_HEALTH_PERMISSIONS_SYNC(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_HEALTH_MASTER),

    LIFE_NOW_PLAYING(SettingsHubCategory.LIFE_HEALTH),
    LIFE_GENTLE_ROUTINE(SettingsHubCategory.LIFE_HEALTH),
    LIFE_OUTING_GREETING(SettingsHubCategory.LIFE_HEALTH),

    LIFE_SIGNALS_MASTER(SettingsHubCategory.LIFE_HEALTH),
    LIFE_SIGNALS_NOTIF_ACCESS(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_SIGNALS_DETAIL_LEVEL(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_SIGNALS_TRANSIENT_TTL(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),

    LIFE_CAT_NAVIGATION(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_CAT_TRAVEL_TICKETS(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_CAT_RIDE_HAILING(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_CAT_FOOD_DELIVERY(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_CAT_DRINK_PICKUP(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_CAT_PARCEL_DELIVERY(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),
    LIFE_CAT_WEATHER_ALERT(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),

    LIFE_CAT_ENTERTAINMENT_EVENTS(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_3B,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_FOCUS_TIMER(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_3B,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_BIKE_SHARING(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_3B,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_DINING_QUEUE(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_3B,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_GROCERY_HOTEL(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_3B,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),

    LIFE_CAT_SENSITIVE_IM(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_SENSITIVE,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_SENSITIVE_SMS_OTP(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_SENSITIVE,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_SENSITIVE_FINANCE(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_SENSITIVE,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_SENSITIVE_EMAIL(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_SENSITIVE,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),
    LIFE_CAT_SENSITIVE_SECURITY(
        SettingsHubCategory.LIFE_HEALTH,
        SettingsSubExpand.LIFE_PACK_SENSITIVE,
        parentMasterAnchor = LIFE_SIGNALS_MASTER,
    ),

    LIFE_CUSTOM_APP_WHITELIST(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SIGNALS_MASTER),

    LIFE_SYSTEM_CONTEXT_MASTER(SettingsHubCategory.LIFE_HEALTH),
    LIFE_WIFI_ANCHORS(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_SYSTEM_CONTEXT_MASTER),
    LIFE_FOREGROUND_ACTIVITY(SettingsHubCategory.LIFE_HEALTH),
    LIFE_ACTIVITY_PRIVACY(SettingsHubCategory.LIFE_HEALTH, parentMasterAnchor = LIFE_FOREGROUND_ACTIVITY),
    LIFE_SCREEN_HEARTBEAT(SettingsHubCategory.LIFE_HEALTH),
    LIFE_DEVICE_STATUS(SettingsHubCategory.LIFE_HEALTH),
    LIFE_EXTERNAL_ADDRESS(SettingsHubCategory.LIFE_HEALTH),
    LIFE_EXTERNAL_TILES(SettingsHubCategory.LIFE_HEALTH),
    LIFE_LOCATION_SHARING(SettingsHubCategory.LIFE_HEALTH),
    LIFE_MAP_COORD_CALIBRATION(SettingsHubCategory.LIFE_HEALTH),

    // Card 4: 隐私与关于 (12)
    PRIV_DISCLOSURE(SettingsHubCategory.PRIVACY_ABOUT),
    PRIV_KEEP_ALIVE_BATTERY(SettingsHubCategory.PRIVACY_ABOUT),
    PRIV_KEEP_ALIVE_NOTIF(SettingsHubCategory.PRIVACY_ABOUT),
    PRIV_KEEP_ALIVE_LOC_ALARM(SettingsHubCategory.PRIVACY_ABOUT),
    PRIV_KEEP_ALIVE_OEM_GUIDE(SettingsHubCategory.PRIVACY_ABOUT, SettingsSubExpand.OEM_KEEP_ALIVE_GUIDE),
    PRIV_NOTIF_LAB(SettingsHubCategory.PRIVACY_ABOUT, SettingsSubExpand.ADVANCED_DEBUG),
    PRIV_FULL_DIAGNOSTICS(SettingsHubCategory.PRIVACY_ABOUT, SettingsSubExpand.ADVANCED_DEBUG),
    PRIV_SAFE_RESET(SettingsHubCategory.PRIVACY_ABOUT),
    PRIV_ABOUT_SPACE(SettingsHubCategory.PRIVACY_ABOUT),
    PRIV_CHECK_UPDATE(null),
    PRIV_OPEN_SOURCE_REPO(null),
    PRIV_LICENSES_PRIVACY(null),
}

enum class SettingsDirectSheet {
    DIAGNOSTICS,
    APP_ICON,
    NOTIFICATION_ONBOARDING,
    NOTIFICATION_LAB,
    PRIVACY_DISCLOSURE,
    CUSTOM_APP_PICKER,
    WIDGET_GUIDE,
    QS_TILES_GUIDE,
}

enum class HomeQuickSignal {
    PRIVACY_PANEL,
    SAVED_PLACES,
    TRAVEL_PLAN,
    HEALTH_QUICK,
    ANNIVERSARIES,
}

enum class AboutFocusTarget {
    OVERVIEW,
    CHECK_UPDATE,
    OPEN_SOURCE_REPO,
    LICENSES,
}

sealed interface SearchDestination {
    data class SettingsAnchor(val anchor: SettingAnchorKey) : SearchDestination
    data class SettingsSheet(
        val sheet: SettingsDirectSheet,
        val fallbackAnchor: SettingAnchorKey,
    ) : SearchDestination
    data class AppRoute(
        val routeResolver: (effectiveMapEnabled: Boolean) -> String,
        val openTogetherGamesSegment: Boolean = false,
        val aboutTarget: AboutFocusTarget? = null,
    ) : SearchDestination
    data class HomeSignal(val signal: HomeQuickSignal) : SearchDestination
    data object OpenMomentSnap : SearchDestination
    data class GameLaunch(val gameId: String) : SearchDestination
    data class OfflineNote(val noteId: Long) : SearchDestination
    data class OfflineMoment(val record: com.companion.space.core.model.MomentHistoryRecord) : SearchDestination
    data class OfflineBook(val bookId: Long) : SearchDestination
}

enum class InlineToggleTier {
    TIER_1_LOCAL,
    TIER_2_PERMISSION_AWARE,
}

/**
 * Safety-tiered inline switches rendered inside search rows:
 * - 10 Tier 1 pure local preference toggles
 * - 6 Tier 2 permission/action-aware toggles (high-risk & sensitive items strictly disallowed)
 */
enum class InlineToggleBinding(val tier: InlineToggleTier) {
    // Tier 1: Pure local switches (10)
    DYNAMIC_AVATAR_THEME(InlineToggleTier.TIER_1_LOCAL),
    ATMOSPHERE_PARTICLES(InlineToggleTier.TIER_1_LOCAL),
    HOME_COTTAGE_SCHEDULE_CAPSULE(InlineToggleTier.TIER_1_LOCAL),
    LIVE_UPDATES(InlineToggleTier.TIER_1_LOCAL),
    GENTLE_ROUTINE(InlineToggleTier.TIER_1_LOCAL),
    ACTIVITY_PRIVACY(InlineToggleTier.TIER_1_LOCAL),
    SCREEN_HEARTBEAT(InlineToggleTier.TIER_1_LOCAL),
    DEVICE_STATUS(InlineToggleTier.TIER_1_LOCAL),
    BACKGROUND_VOICE_FGS(InlineToggleTier.TIER_1_LOCAL),
    WATCH_AUTO_DUCK(InlineToggleTier.TIER_1_LOCAL),
    READ_EYE_CARE(InlineToggleTier.TIER_1_LOCAL),
    READ_AUTO_SCROLL(InlineToggleTier.TIER_1_LOCAL),
    READ_VOLUME_PAGE_TURN(InlineToggleTier.TIER_1_LOCAL),

    // Tier 2: Permission / action-aware switches (6)
    HEALTH_MASTER(InlineToggleTier.TIER_2_PERMISSION_AWARE),
    NOW_PLAYING(InlineToggleTier.TIER_2_PERMISSION_AWARE),
    LIFE_SIGNALS_MASTER(InlineToggleTier.TIER_2_PERMISSION_AWARE),
    SYSTEM_CONTEXT_MASTER(InlineToggleTier.TIER_2_PERMISSION_AWARE),
    FOREGROUND_ACTIVITY(InlineToggleTier.TIER_2_PERMISSION_AWARE),
    STEALTH_ONE_HOUR(InlineToggleTier.TIER_2_PERMISSION_AWARE),
}

enum class MapVisibilityPolicy {
    ALWAYS,
    REQUIRES_MAP_ENABLED,
}

@Immutable
data class QuickScenarioChip(
    val label: String,
    val query: String,
)

@Immutable
data class SearchCatalogEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val groupLabel: String,
    val bucket: SearchResultBucket,
    val synonyms: List<String>,
    val destination: SearchDestination,
    val anchorKey: SettingAnchorKey? = null,
    val mapVisibility: MapVisibilityPolicy = MapVisibilityPolicy.ALWAYS,
    val inlineToggle: InlineToggleBinding? = null,
    val priorityBoost: Int = 0,
    val emoji: String? = null,
)

/** Static settings and deep links. Games are indexed from the current server catalog. */
object SettingSearchRegistry {

    const val PURE_MODE_MAP_GUIDE_ID = "pure_mode_map_guide"

    val QUICK_SCENARIO_CHIPS: List<QuickScenarioChip> = listOf(
        QuickScenarioChip("⚡ 省电保活", "省电"),
        QuickScenarioChip("🔗 扫码配对", "扫码"),
        QuickScenarioChip("🎨 换头像/皮肤", "换肤"),
        QuickScenarioChip("🧋 外卖奶茶卡片", "奶茶"),
        QuickScenarioChip("🕶️ 1小时隐身", "隐身"),
        QuickScenarioChip("🎮 一起玩游戏", "游戏"),
    )

    val PURE_MODE_MAP_GUIDE_ENTRY: SearchCatalogEntry = SearchCatalogEntry(
        id = PURE_MODE_MAP_GUIDE_ID,
        title = "地图功能当前已隐藏",
        subtitle = "当前处于纯净陪伴模式，点此前往开启地图与位置纠偏",
        groupLabel = "小屋连接",
        bucket = SearchResultBucket.SETTINGS,
        synonyms = listOf("地图", "纠偏", "开启地图", "双城地图", "室内空间"),
        destination = SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_MAP_FEATURE_MODE),
        anchorKey = SettingAnchorKey.CONN_MAP_FEATURE_MODE,
        mapVisibility = MapVisibilityPolicy.ALWAYS,
        inlineToggle = null,
        priorityBoost = 90,
    )

    private val EXPLICIT_MAP_KEYWORDS = listOf(
        "地图", "纠偏", "坐标", "偏移", "双城", "室内空间", "定位保活",
        "ditu", "jiupian", "zuobiao", "map", "wgs", "gcj", "dt", "jp",
    )

    fun isExplicitMapQuery(rawQuery: String): Boolean {
        val tokens = CompanionSearchEngine.tokenizeQuery(rawQuery)
        if (tokens.isEmpty()) return false
        return tokens.any { tok ->
            EXPLICIT_MAP_KEYWORDS.any { kw ->
                if (kw.length <= 2 && kw.all { it in 'a'..'z' }) {
                    tok == kw
                } else {
                    tok.contains(kw) || (tok.length >= 2 && kw.contains(tok))
                }
            }
        }
    }

    private val staticBaseEntries: List<SearchCatalogEntry> = listOf(
        // =====================================================================
        // Card 1: 小屋连接 (7 entries)
        // =====================================================================
        SearchCatalogEntry(
            id = "conn_status",
            title = "小屋连接状态与地址",
            subtitle = "查看当前电脑端小屋连通状态与连接地址",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("连接状态", "在线", "离线", "服务器地址", "ip", "局域网", "连不上"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_STATUS),
            anchorKey = SettingAnchorKey.CONN_STATUS,
        ),
        SearchCatalogEntry(
            id = "conn_pairing",
            title = "重新配对连接",
            subtitle = "通过扫一扫、相册二维码、手动令牌或局域网发现配对",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("扫码", "扫一扫", "二维码", "配对", "令牌", "token", "换电脑", "换手机", "重连", "局域网", "sm"),
            destination = SearchDestination.AppRoute({ AppDestination.pairing() }),
            anchorKey = SettingAnchorKey.CONN_PAIRING,
            priorityBoost = 80,
        ),
        SearchCatalogEntry(
            id = "conn_diagnostics",
            title = "连接诊断与一键修复",
            subtitle = "排查网络连通、权限状态并生成脱敏诊断记录",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("诊断", "连不上", "断线", "断连", "修复", "体检", "排查", "网络异常", "zd"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.DIAGNOSTICS,
                fallbackAnchor = SettingAnchorKey.CONN_DIAGNOSTICS,
            ),
            anchorKey = SettingAnchorKey.CONN_DIAGNOSTICS,
            priorityBoost = 40,
        ),
        SearchCatalogEntry(
            id = "conn_map_feature_mode",
            title = "地图功能显示模式",
            subtitle = "在自动检测、纯净陪伴与始终显示之间自由切换",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("地图显示", "纯净陪伴", "纯净模式", "隐藏地图", "开启地图", "地图开关", "完整地图", "地图"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_MAP_FEATURE_MODE),
            anchorKey = SettingAnchorKey.CONN_MAP_FEATURE_MODE,
            inlineToggle = null,
            priorityBoost = 50,
        ),
        SearchCatalogEntry(
            id = "conn_game_feature_mode",
            title = "游戏功能显示模式",
            subtitle = "自动发现电脑端小游戏扩展，未开启时零入口零干扰",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("游戏显示", "小游戏开关", "隐藏游戏", "开启游戏", "游戏扩展", "游戏模式", "yx"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_GAME_FEATURE_MODE),
            anchorKey = SettingAnchorKey.CONN_GAME_FEATURE_MODE,
            inlineToggle = null,
            priorityBoost = 45,
        ),
        SearchCatalogEntry(
            id = "conn_role_alias",
            title = "伙伴称呼自定义",
            subtitle = "修改你在手机端看到和听到的伙伴专属称呼",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("改名", "昵称", "称呼", "叫什么", "备注名", "自定义名字", "伙伴名字"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_ROLE_ALIAS),
            anchorKey = SettingAnchorKey.CONN_ROLE_ALIAS,
            priorityBoost = 30,
        ),
        SearchCatalogEntry(
            id = "conn_paired_devices",
            title = "管理已配对设备与移除",
            subtitle = "查看已授权手机列表并随时撤销旧设备连接",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("已配对设备", "设备管理", "移除设备", "踢下线", "解绑手机", "旧手机"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_PAIRED_DEVICES),
            anchorKey = SettingAnchorKey.CONN_PAIRED_DEVICES,
        ),
        SearchCatalogEntry(
            id = "conn_sign_out",
            title = "退出配对",
            subtitle = "安全断开与电脑端小屋的连接并清除本机登录凭证",
            groupLabel = "小屋连接",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("退出登录", "断开连接", "解除配对", "解绑", "注销"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.CONN_SIGN_OUT),
            anchorKey = SettingAnchorKey.CONN_SIGN_OUT,
            inlineToggle = null,
        ),

        // =====================================================================
        // Card 2: 视觉与感官 (12 entries)
        // =====================================================================
        SearchCatalogEntry(
            id = "app_theme_mode",
            title = "主题外观与深浅模式",
            subtitle = "自由选择跟随系统、温润浅纸、深翠暗夜或随伙伴昼夜",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("换肤", "皮肤", "主题", "深色", "暗夜", "夜间模式", "浅色", "白天", "昼夜", "外观"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_THEME_MODE),
            anchorKey = SettingAnchorKey.APP_THEME_MODE,
            priorityBoost = 70,
        ),
        SearchCatalogEntry(
            id = "app_dynamic_avatar_theme",
            title = "随伙伴头像自动取色",
            subtitle = "提取伙伴头像柔和主色染色界面，并同步刷新桌面小组件",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("头像取色", "动态取色", "染色", "换肤", "皮肤", "主题色", "配色", "oklch", "tx"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_DYNAMIC_AVATAR_THEME),
            anchorKey = SettingAnchorKey.APP_DYNAMIC_AVATAR_THEME,
            inlineToggle = InlineToggleBinding.DYNAMIC_AVATAR_THEME,
            priorityBoost = 60,
        ),
        SearchCatalogEntry(
            id = "app_accent_palette",
            title = "主题色板（7 套护眼配色）",
            subtitle = "挑选极光薄荷、深海静蓝、暮色玫瑰等 7 套护眼色板",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("配色", "色板", "颜色", "换肤", "皮肤", "薄荷", "玫瑰", "丁香", "换颜色"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_ACCENT_PALETTE),
            anchorKey = SettingAnchorKey.APP_ACCENT_PALETTE,
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "app_frosted_depth",
            title = "卡片通透质感与毛玻璃",
            subtitle = "调节卡片与浮层的磨砂通透程度，默认保持温润浅纸",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("毛玻璃", "磨砂", "透明", "半透明", "通透", "虚化", "高斯模糊", "rendereffect", "mbl"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_FROSTED_DEPTH),
            anchorKey = SettingAnchorKey.APP_FROSTED_DEPTH,
            priorityBoost = 70,
        ),
        SearchCatalogEntry(
            id = "app_custom_avatar",
            title = "本地伙伴头像裁剪与恢复",
            subtitle = "从相册自选圆形伙伴头像，或一键恢复同步电脑端头像",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("换头像", "头像", "裁剪头像", "恢复头像", "伙伴头像", "tx", "touxiang"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_CUSTOM_AVATAR),
            anchorKey = SettingAnchorKey.APP_CUSTOM_AVATAR,
            priorityBoost = 75,
        ),
        SearchCatalogEntry(
            id = "app_day_wallpaper",
            title = "浅色日间背景壁纸",
            subtitle = "为白天模式更换首页自定义壁纸或恢复柔和浅纸渐变",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("壁纸", "日间壁纸", "浅色壁纸", "背景图", "换背景", "首页背景"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_DAY_WALLPAPER),
            anchorKey = SettingAnchorKey.APP_DAY_WALLPAPER,
            priorityBoost = 35,
        ),
        SearchCatalogEntry(
            id = "app_night_wallpaper",
            title = "深色夜间背景壁纸",
            subtitle = "为暗夜模式更换首页自定义壁纸或恢复深翠夜色背景",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("壁纸", "夜间壁纸", "深色壁纸", "暗夜壁纸", "背景图", "换背景"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_NIGHT_WALLPAPER),
            anchorKey = SettingAnchorKey.APP_NIGHT_WALLPAPER,
            priorityBoost = 30,
        ),
        SearchCatalogEntry(
            id = "app_icon_customizer",
            title = "更换应用图标与名称",
            subtitle = "挑选 9 套精选图标或用相册照片定制专属桌面图标",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("换图标", "应用图标", "桌面图标", "图标", "改图标", "自定义图标", "app图标"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.APP_ICON,
                fallbackAnchor = SettingAnchorKey.APP_ICON_CUSTOMIZER,
            ),
            anchorKey = SettingAnchorKey.APP_ICON_CUSTOMIZER,
            priorityBoost = 60,
        ),
        SearchCatalogEntry(
            id = "app_icon_pin_avatar",
            title = "用伙伴头像设为桌面图标",
            subtitle = "自动裁切当前伙伴头像并一键添加到手机主屏幕",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("头像图标", "桌面图标", "快捷方式", "伙伴头像桌面", "固定桌面", "tx"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_ICON_PIN_AVATAR),
            anchorKey = SettingAnchorKey.APP_ICON_PIN_AVATAR,
            priorityBoost = 40,
        ),
        SearchCatalogEntry(
            id = "app_atmosphere_particles",
            title = "天气与窗灯氛围粒子",
            subtitle = "在首页卡片柔和呈现微光、细雨或飘雪的陪伴氛围",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("粒子", "氛围", "动画", "下雪", "下雨", "特效", "省电动画"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_ATMOSPHERE_PARTICLES),
            anchorKey = SettingAnchorKey.APP_ATMOSPHERE_PARTICLES,
            inlineToggle = InlineToggleBinding.ATMOSPHERE_PARTICLES,
        ),
        SearchCatalogEntry(
            id = "app_home_cottage_schedule_capsule",
            title = "首页与小组件显示小屋日程",
            subtitle = "在首页卡片与桌面大号小组件展示陪伴小屋今日进行中日程胶囊",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("桌面日程", "进行中活动", "小组件日程", "小屋日程", "今日日程", "日程胶囊", "首页日程", "zmrc", "rc"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_HOME_COTTAGE_SCHEDULE_CAPSULE),
            anchorKey = SettingAnchorKey.APP_HOME_COTTAGE_SCHEDULE_CAPSULE,
            inlineToggle = InlineToggleBinding.HOME_COTTAGE_SCHEDULE_CAPSULE,
            priorityBoost = 40,
        ),
        SearchCatalogEntry(
            id = "app_haptic_intensity",
            title = "触觉反馈强度与试震",
            subtitle = "按喜好调整关闭、轻柔或标准震动手感并现场试震",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("震动", "振动", "触感", "手感", "马达", "试震", "关闭震动"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_HAPTIC_INTENSITY),
            anchorKey = SettingAnchorKey.APP_HAPTIC_INTENSITY,
        ),
        SearchCatalogEntry(
            id = "app_live_updates",
            title = "状态栏实时胶囊提醒",
            subtitle = "通话、一起看与旅途中在状态栏展示陪伴实时进度",
            groupLabel = "视觉与感官",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("实时胶囊", "状态栏", "常驻通知", "灵动胶囊", "胶囊提醒", "通知栏"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_LIVE_UPDATES),
            anchorKey = SettingAnchorKey.APP_LIVE_UPDATES,
            inlineToggle = InlineToggleBinding.LIVE_UPDATES,
        ),

        // =====================================================================
        // Card 3: 生活与健康感知 (39 entries)
        // =====================================================================
        // 3a. 健康作息守护 (7)
        SearchCatalogEntry(
            id = "life_health_master",
            title = "健康作息守护总开关",
            subtitle = "融合本机计步与系统健康记录，按需同步摘要给伙伴",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("健康", "作息", "健康守护", "计步", "运动健康", "步数", "睡眠", "心率"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_MASTER),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_MASTER,
            inlineToggle = InlineToggleBinding.HEALTH_MASTER,
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "life_health_steps",
            title = "今日步数记录",
            subtitle = "自动融合本机硬件计步与系统健康步数统计",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("步数", "计步", "走路", "步行", "微信运动", "bs"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_STEPS),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_STEPS,
            priorityBoost = 45,
        ),
        SearchCatalogEntry(
            id = "life_health_sleep",
            title = "昨晚睡眠时长",
            subtitle = "仅读取昨晚睡眠时长摘要，熬夜时收到温柔关心",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("睡眠", "睡觉", "熬夜", "失眠", "作息时长"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_SLEEP),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_SLEEP,
        ),
        SearchCatalogEntry(
            id = "life_health_heart_rate",
            title = "静息心率记录",
            subtitle = "读取最近一次静息心率摘要，守护日常身心状态",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("心率", "心跳", "脉搏", "静息心率"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_HEART_RATE),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_HEART_RATE,
        ),
        SearchCatalogEntry(
            id = "life_health_average_rate",
            title = "24小时平均心率",
            subtitle = "单独读取常规心率摘要，仅同步平均值给伙伴",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("平均心率", "常规心率", "心率均值", "全天心率", "pjxl"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_AVERAGE_RATE),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_AVERAGE_RATE,
        ),
        SearchCatalogEntry(
            id = "life_health_blood_pressure",
            title = "血压记录",
            subtitle = "读取收缩压与舒张压摘要，关照身体变化",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("血压", "高压低压", "健康数据"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_BLOOD_PRESSURE),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_BLOOD_PRESSURE,
        ),
        SearchCatalogEntry(
            id = "life_health_exercise",
            title = "运动记录（跑步与健身）",
            subtitle = "同步最近的跑步、骑行或健身记录，运动后收一句关心",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("运动", "跑步", "健身", "骑行", "锻炼", "体能"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_EXERCISE),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_EXERCISE,
        ),
        SearchCatalogEntry(
            id = "life_health_workout_details",
            title = "同步当天运动明细",
            subtitle = "包含今天最近多次运动的类型、开始时间与时长",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("运动明细", "健身详情", "跑步记录", "运动详情", "ydmx"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_WORKOUT_DETAILS),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_WORKOUT_DETAILS,
        ),
        SearchCatalogEntry(
            id = "life_health_background",
            title = "后台读取健康摘要",
            subtitle = "退出页面后按需同步已勾选的健康步数与睡眠摘要",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("后台健康", "后台同步健康", "健康后台读取", "锁屏计步", "htjk"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_BACKGROUND),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_BACKGROUND,
        ),
        SearchCatalogEntry(
            id = "life_health_permissions_sync",
            title = "健康权限授权与立即同步",
            subtitle = "授权本机计步与系统健康读取，并立刻刷新今日数据",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("健康权限", "计步权限", "授权健康", "同步步数", "health connect", "健康连接"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_HEALTH_PERMISSIONS_SYNC),
            anchorKey = SettingAnchorKey.LIFE_HEALTH_PERMISSIONS_SYNC,
        ),

        // 3b. 日常感知 (3)
        SearchCatalogEntry(
            id = "life_now_playing",
            title = "正在听的歌与播客",
            subtitle = "同步音乐播放器与小宇宙播客信息，和伙伴聊同一首歌",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("听歌", "音乐", "播客", "小宇宙", "网易云", "qq音乐", "媒体读取", "在听什么"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_NOW_PLAYING),
            anchorKey = SettingAnchorKey.LIFE_NOW_PLAYING,
            inlineToggle = InlineToggleBinding.NOW_PLAYING,
            priorityBoost = 50,
        ),
        SearchCatalogEntry(
            id = "life_gentle_routine",
            title = "早安与晚安作息感知",
            subtitle = "仅在清晨亮屏或深夜充电熄屏时轻声同步作息，绝不看屏幕",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("早安", "晚安", "起床", "睡觉提醒", "作息", "亮屏熄屏"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_GENTLE_ROUTINE),
            anchorKey = SettingAnchorKey.LIFE_GENTLE_ROUTINE,
            inlineToggle = InlineToggleBinding.GENTLE_ROUTINE,
            priorityBoost = 35,
        ),
        SearchCatalogEntry(
            id = "life_outing_greeting",
            title = "出行与日常打招呼节奏",
            subtitle = "在静默同步、关键节点与贴心报平安三档间自由调节频率",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("打招呼", "主动关心", "报平安", "太吵", "免打扰", "静默", "频率", "话太多"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_OUTING_GREETING),
            anchorKey = SettingAnchorKey.LIFE_OUTING_GREETING,
        ),

        // 3c. 生活小动态卡片 (22)
        SearchCatalogEntry(
            id = "life_signals_master",
            title = "生活小动态感知总开关",
            subtitle = "自动读懂外卖、奶茶、快递、车票与天气提醒，按类目自由开关",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("生活卡片", "生活动态", "外卖卡片", "奶茶卡片", "快递卡片", "自动提醒", "通知感知"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_SIGNALS_MASTER),
            anchorKey = SettingAnchorKey.LIFE_SIGNALS_MASTER,
            inlineToggle = InlineToggleBinding.LIFE_SIGNALS_MASTER,
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "life_signals_notif_access",
            title = "开启通知使用权引导",
            subtitle = "三步完成系统通知使用权授权，开启听歌与生活卡片感知",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("通知使用权", "通知权限", "监听通知", "三步引导", "开启通知权", "收不到卡片"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.NOTIFICATION_ONBOARDING,
                fallbackAnchor = SettingAnchorKey.LIFE_SIGNALS_NOTIF_ACCESS,
            ),
            anchorKey = SettingAnchorKey.LIFE_SIGNALS_NOTIF_ACCESS,
        ),
        SearchCatalogEntry(
            id = "life_signals_detail_level",
            title = "数据共享精细度（4 档切换）",
            subtitle = "自由选择全量原始、完整伴侣、平衡伴侣或极简状态档位",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("精细度", "详细程度", "脱敏", "遮蔽", "极简状态", "全量原始", "共享程度"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_SIGNALS_DETAIL_LEVEL),
            anchorKey = SettingAnchorKey.LIFE_SIGNALS_DETAIL_LEVEL,
        ),
        SearchCatalogEntry(
            id = "life_signals_transient_ttl",
            title = "取餐码与取件码保留时长",
            subtitle = "设置 2 / 4 / 6 小时自动淡出，或选择过期后继续留存",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("取餐码", "取件码", "保留", "保留时长", "过期", "淡出", "外卖", "奶茶", "快递"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_SIGNALS_TRANSIENT_TTL),
            anchorKey = SettingAnchorKey.LIFE_SIGNALS_TRANSIENT_TTL,
            priorityBoost = 40,
        ),
        // Core Life Pack (7)
        SearchCatalogEntry(
            id = "life_cat_navigation",
            title = "导航出行卡片",
            subtitle = "支持高德、百度、腾讯等导航路线与预计抵达提醒",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("导航", "高德", "百度导航", "腾讯导航", "开车", "预计到达", "路线"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_NAVIGATION),
            anchorKey = SettingAnchorKey.LIFE_CAT_NAVIGATION,
        ),
        SearchCatalogEntry(
            id = "life_cat_travel_tickets",
            title = "票务行程卡片（火车与航班）",
            subtitle = "自动读懂铁路 12306、航旅纵横、飞常准车次与检票口",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("12306", "高铁", "火车票", "航班", "机票", "航旅纵横", "飞常准", "检票口", "登机口", "车票"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_TRAVEL_TICKETS),
            anchorKey = SettingAnchorKey.LIFE_CAT_TRAVEL_TICKETS,
            priorityBoost = 60,
        ),
        SearchCatalogEntry(
            id = "life_cat_ride_hailing",
            title = "打车行程卡片",
            subtitle = "识别滴滴、高德打车、曹操等网约车接驾与抵达动态",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("打车", "滴滴", "网约车", "高德打车", "出租车", "曹操出行", "t3"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_RIDE_HAILING),
            anchorKey = SettingAnchorKey.LIFE_CAT_RIDE_HAILING,
        ),
        SearchCatalogEntry(
            id = "life_cat_food_delivery",
            title = "外卖配送卡片",
            subtitle = "读懂美团、饿了么、京东外卖的备餐与骑手送达进度",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("外卖", "美团", "饿了么", "点餐", "骑手", "送餐", "干饭", "wm"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_FOOD_DELIVERY),
            anchorKey = SettingAnchorKey.LIFE_CAT_FOOD_DELIVERY,
            priorityBoost = 65,
        ),
        SearchCatalogEntry(
            id = "life_cat_drink_pickup",
            title = "饮品取餐卡片（奶茶与咖啡）",
            subtitle = "同步瑞幸、霸王茶姬、喜茶、星巴克等取餐码与出餐状态",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("奶茶", "咖啡", "瑞幸", "霸王茶姬", "喜茶", "星巴克", "库迪", "饮品", "取餐码", "nc"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_DRINK_PICKUP),
            anchorKey = SettingAnchorKey.LIFE_CAT_DRINK_PICKUP,
            priorityBoost = 65,
        ),
        SearchCatalogEntry(
            id = "life_cat_parcel_delivery",
            title = "快递取件卡片",
            subtitle = "读懂菜鸟、顺丰、京东快递的派送与驿站取件码提醒",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("快递", "菜鸟", "顺丰", "京东快递", "驿站", "包裹", "取件码"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_PARCEL_DELIVERY),
            anchorKey = SettingAnchorKey.LIFE_CAT_PARCEL_DELIVERY,
            priorityBoost = 50,
        ),
        SearchCatalogEntry(
            id = "life_cat_weather_alert",
            title = "极端天气预警卡片",
            subtitle = "及时同步系统天气、彩云天气、墨迹天气的大风暴雨预警",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("天气预警", "暴雨", "台风", "大风", "彩云天气", "墨迹天气", "极端天气"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_WEATHER_ALERT),
            anchorKey = SettingAnchorKey.LIFE_CAT_WEATHER_ALERT,
        ),
        // Expansion Pack (5)
        SearchCatalogEntry(
            id = "life_cat_entertainment_events",
            title = "电影与演出卡片",
            subtitle = "同步猫眼、淘票票、大麦的电影开场与演唱会座位提醒",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("电影票", "演出", "猫眼", "淘票票", "大麦", "演唱会", "看电影"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_ENTERTAINMENT_EVENTS),
            anchorKey = SettingAnchorKey.LIFE_CAT_ENTERTAINMENT_EVENTS,
        ),
        SearchCatalogEntry(
            id = "life_cat_focus_timer",
            title = "专注计时卡片",
            subtitle = "感知番茄钟与专注应用状态，学习办公期间自动减少打扰",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("专注", "番茄钟", "番茄todo", "滴答清单", "forest", "学习", "自习", "计时器"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_FOCUS_TIMER),
            anchorKey = SettingAnchorKey.LIFE_CAT_FOCUS_TIMER,
        ),
        SearchCatalogEntry(
            id = "life_cat_bike_sharing",
            title = "共享骑行卡片",
            subtitle = "同步哈啰单车、美团单车的骑行与还车动态",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("共享单车", "骑车", "骑行", "哈啰", "美团单车", "单车"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_BIKE_SHARING),
            anchorKey = SettingAnchorKey.LIFE_CAT_BIKE_SHARING,
        ),
        SearchCatalogEntry(
            id = "life_cat_dining_queue",
            title = "餐饮排号卡片",
            subtitle = "识别海底捞、美味不用等餐厅排队叫号进度",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("排号", "排队", "海底捞", "餐厅", "叫号", "美味不用等", "吃饭"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_DINING_QUEUE),
            anchorKey = SettingAnchorKey.LIFE_CAT_DINING_QUEUE,
        ),
        SearchCatalogEntry(
            id = "life_cat_grocery_hotel",
            title = "生鲜与酒旅卡片",
            subtitle = "读懂盒马、叮咚买菜及携程、飞猪、去哪儿入住提醒",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("买菜", "生鲜", "盒马", "叮咚", "酒店", "携程", "飞猪", "去哪儿", "住宿"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_GROCERY_HOTEL),
            anchorKey = SettingAnchorKey.LIFE_CAT_GROCERY_HOTEL,
        ),
        // Sensitive Opt-In Pack (5) — STRICT inlineToggle = null!
        SearchCatalogEntry(
            id = "life_cat_sensitive_im",
            title = "即时通讯通知感知",
            subtitle = "默认关闭；确认后按需感知微信、QQ、飞书、钉钉等聊天提醒",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("微信", "wx", "qq", "飞书", "钉钉", "telegram", "聊天消息", "即时通讯"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_SENSITIVE_IM),
            anchorKey = SettingAnchorKey.LIFE_CAT_SENSITIVE_IM,
            inlineToggle = null,
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "life_cat_sensitive_sms_otp",
            title = "短信与验证码感知",
            subtitle = "默认关闭；需在设置详情中手动确认后再开启",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("短信", "验证码", "信息", "sms", "otp"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_SENSITIVE_SMS_OTP),
            anchorKey = SettingAnchorKey.LIFE_CAT_SENSITIVE_SMS_OTP,
            inlineToggle = null,
        ),
        SearchCatalogEntry(
            id = "life_cat_sensitive_finance",
            title = "银行与支付通知感知",
            subtitle = "默认关闭；支付宝、云闪付及银行动账通知需手动确认",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("银行", "支付", "支付宝", "云闪付", "账单", "动账", "消费"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_SENSITIVE_FINANCE),
            anchorKey = SettingAnchorKey.LIFE_CAT_SENSITIVE_FINANCE,
            inlineToggle = null,
        ),
        SearchCatalogEntry(
            id = "life_cat_sensitive_email",
            title = "电子邮件通知感知",
            subtitle = "默认关闭；常用个人与工作邮箱提醒需手动确认开启",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("邮箱", "邮件", "email", "工作邮件", "收件箱"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_SENSITIVE_EMAIL),
            anchorKey = SettingAnchorKey.LIFE_CAT_SENSITIVE_EMAIL,
            inlineToggle = null,
        ),
        SearchCatalogEntry(
            id = "life_cat_sensitive_security",
            title = "安全与验证应用感知",
            subtitle = "默认关闭；密码管理与二次验证提醒需手动确认开启",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("安全应用", "验证器", "密码管理", "二次验证", "令牌应用"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_CAT_SENSITIVE_SECURITY),
            anchorKey = SettingAnchorKey.LIFE_CAT_SENSITIVE_SECURITY,
            inlineToggle = null,
        ),
        SearchCatalogEntry(
            id = "life_custom_app_whitelist",
            title = "自定义已安装应用白名单",
            subtitle = "自由勾选手机上任意已安装应用，不受内置分类限制",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("白名单", "自定义应用", "已安装应用", "添加应用", "选择软件", "任意应用"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.CUSTOM_APP_PICKER,
                fallbackAnchor = SettingAnchorKey.LIFE_CUSTOM_APP_WHITELIST,
            ),
            anchorKey = SettingAnchorKey.LIFE_CUSTOM_APP_WHITELIST,
            priorityBoost = 40,
        ),

        // 3d. 零耗电锚点与位置 (7)
        SearchCatalogEntry(
            id = "life_system_context_master",
            title = "系统原生情景感知",
            subtitle = "零耗电识别家与公司网络、车载静音、耳机、勿扰、闹钟与低电量",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("情景感知", "零耗电", "车载蓝牙", "耳机", "勿扰", "闹钟", "低电量", "行车静音", "省电"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_SYSTEM_CONTEXT_MASTER),
            anchorKey = SettingAnchorKey.LIFE_SYSTEM_CONTEXT_MASTER,
            inlineToggle = InlineToggleBinding.SYSTEM_CONTEXT_MASTER,
            priorityBoost = 45,
        ),
        SearchCatalogEntry(
            id = "life_wifi_anchors",
            title = "Wi-Fi 家与公司快捷锚点",
            subtitle = "一键绑定常用无线网络，零耗电瞬时知晓到家或到公司",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("wifi", "无线网", "到家", "公司wifi", "家wifi", "省电", "耗电", "锚点", "ssid"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_WIFI_ANCHORS),
            anchorKey = SettingAnchorKey.LIFE_WIFI_ANCHORS,
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "life_foreground_activity",
            title = "当前在忙什么",
            subtitle = "轻声告知伙伴你在听歌、看剧或办公，自动过滤私密软件",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("在忙什么", "当前应用", "应用使用情况", "使用权限", "前台状态"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_FOREGROUND_ACTIVITY),
            anchorKey = SettingAnchorKey.LIFE_FOREGROUND_ACTIVITY,
            inlineToggle = InlineToggleBinding.FOREGROUND_ACTIVITY,
        ),
        SearchCatalogEntry(
            id = "life_activity_privacy",
            title = "活动感知隐私保护模式",
            subtitle = "隐藏具体私密应用名称，仅分享听歌、学习等温柔氛围",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("隐藏应用", "隐私保护", "不暴露软件", "私密应用", "隐私"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_ACTIVITY_PRIVACY),
            anchorKey = SettingAnchorKey.LIFE_ACTIVITY_PRIVACY,
            inlineToggle = InlineToggleBinding.ACTIVITY_PRIVACY,
        ),
        SearchCatalogEntry(
            id = "life_screen_heartbeat",
            title = "打开应用时通知伙伴",
            subtitle = "打开空间时让伙伴知道你来了，绝不录屏或截屏",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("在线同步", "心跳", "来了", "在线状态"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_SCREEN_HEARTBEAT),
            anchorKey = SettingAnchorKey.LIFE_SCREEN_HEARTBEAT,
            inlineToggle = InlineToggleBinding.SCREEN_HEARTBEAT,
        ),
        SearchCatalogEntry(
            id = "life_device_status",
            title = "共享设备状态",
            synonyms = listOf("电量", "亮屏"),
            subtitle = "向小屋同步电量、充电和亮屏状态",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_DEVICE_STATUS),
            anchorKey = SettingAnchorKey.LIFE_DEVICE_STATUS,
            inlineToggle = InlineToggleBinding.DEVICE_STATUS,
        ),
        SearchCatalogEntry(
            id = "life_external_address",
            title = "允许外部地名查询",
            subtitle = "允许手机将当前坐标发送给外部地名服务",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("地名", "地址"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_EXTERNAL_ADDRESS),
            anchorKey = SettingAnchorKey.LIFE_EXTERNAL_ADDRESS,
        ),
        SearchCatalogEntry(
            id = "life_external_tiles",
            title = "允许外部底图",
            subtitle = "允许手机从外部地图服务请求可见区域",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("地图", "底图"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_EXTERNAL_TILES),
            anchorKey = SettingAnchorKey.LIFE_EXTERNAL_TILES,
            mapVisibility = MapVisibilityPolicy.REQUIRES_MAP_ENABLED,
        ),
        SearchCatalogEntry(
            id = "life_location_sharing",
            title = "智能省电位置共享",
            subtitle = "在关闭、仅前台与持续后台间按需选择，随时可隐身",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("位置共享", "定位", "省电", "耗电", "掉电", "关闭定位", "后台定位", "所在城市", "sd"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_LOCATION_SHARING),
            anchorKey = SettingAnchorKey.LIFE_LOCATION_SHARING,
            priorityBoost = 60,
        ),
        SearchCatalogEntry(
            id = "life_map_coord_calibration",
            title = "地图位置纠偏",
            subtitle = "在自动适配、国际地图与国内地图间切换，避免小蓝点偏移",
            groupLabel = "生活感知",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("纠偏", "坐标偏移", "定位偏了", "位置不准", "gcj02", "wgs84", "地图", "坐标系"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.LIFE_MAP_COORD_CALIBRATION),
            anchorKey = SettingAnchorKey.LIFE_MAP_COORD_CALIBRATION,
            mapVisibility = MapVisibilityPolicy.REQUIRES_MAP_ENABLED,
            priorityBoost = 45,
        ),

        // =====================================================================
        // Card 4: 隐私与关于 (12 entries)
        // =====================================================================
        SearchCatalogEntry(
            id = "priv_disclosure",
            title = "隐私与数据透明说明",
            subtitle = "逐项查看哪些记录仅存本机、哪些需手动开启才会同步",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("隐私说明", "数据安全", "本地保存", "透明说明", "隐私政策", "收集什么"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.PRIVACY_DISCLOSURE,
                fallbackAnchor = SettingAnchorKey.PRIV_DISCLOSURE,
            ),
            anchorKey = SettingAnchorKey.PRIV_DISCLOSURE,
        ),
        SearchCatalogEntry(
            id = "priv_keep_alive_battery",
            title = "后台保活：电池与防杀后台",
            subtitle = "设置不受电池优化限制，防止锁屏切后台后被系统清理",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("省电", "耗电", "掉电", "发烫", "发热", "杀后台", "保活", "后台", "电池优化", "收不到消息", "断连", "sd"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_BATTERY),
            anchorKey = SettingAnchorKey.PRIV_KEEP_ALIVE_BATTERY,
            priorityBoost = 85,
        ),
        SearchCatalogEntry(
            id = "priv_keep_alive_notif",
            title = "后台保活：通知与锁屏权限",
            subtitle = "确认系统通知权限已开启，锁屏也能稳定接收陪伴提醒",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("通知权限", "锁屏提醒", "收不到通知", "消息不弹", "保活"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_NOTIF),
            anchorKey = SettingAnchorKey.PRIV_KEEP_ALIVE_NOTIF,
        ),
        SearchCatalogEntry(
            id = "priv_keep_alive_loc_alarm",
            title = "后台保活：定位与定时权限",
            subtitle = "仅在开启完整地图与位置共享时用于保持锁屏稳定同步",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("后台定位", "定时保活", "闹钟权限", "锁屏定位", "保活"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_LOC_ALARM),
            anchorKey = SettingAnchorKey.PRIV_KEEP_ALIVE_LOC_ALARM,
            mapVisibility = MapVisibilityPolicy.REQUIRES_MAP_ENABLED,
        ),
        SearchCatalogEntry(
            id = "priv_keep_alive_oem_guide",
            title = "各品牌手机保活指引",
            subtitle = "查看小米、华为、荣耀、OPPO、vivo、三星防杀后台两步法",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("小米", "华为", "荣耀", "oppo", "vivo", "三星", "杀后台", "自启动", "保活指引", "耗电", "掉电", "省电"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.PRIV_KEEP_ALIVE_OEM_GUIDE),
            anchorKey = SettingAnchorKey.PRIV_KEEP_ALIVE_OEM_GUIDE,
            priorityBoost = 50,
        ),
        SearchCatalogEntry(
            id = "priv_notif_lab",
            title = "本地通知实验室",
            subtitle = "离线模拟外卖、车票等生活卡片，随时预览脱敏效果",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("通知实验室", "离线模拟", "测试卡片", "调试", "脱敏预览", "ringbuffer"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.NOTIFICATION_LAB,
                fallbackAnchor = SettingAnchorKey.PRIV_NOTIF_LAB,
            ),
            anchorKey = SettingAnchorKey.PRIV_NOTIF_LAB,
        ),
        SearchCatalogEntry(
            id = "priv_full_diagnostics",
            title = "全链路连接诊断与日志复制",
            subtitle = "一键检测所有连接与权限并复制安全脱敏的诊断信息",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("全链路诊断", "复制日志", "导出诊断", "故障排查", "高级调试"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.DIAGNOSTICS,
                fallbackAnchor = SettingAnchorKey.PRIV_FULL_DIAGNOSTICS,
            ),
            anchorKey = SettingAnchorKey.PRIV_FULL_DIAGNOSTICS,
        ),
        SearchCatalogEntry(
            id = "priv_safe_reset",
            title = "清理临时缓存并恢复默认外观",
            subtitle = "清理临时缓存并还原默认色板与壁纸，完整保留配对连接",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("清缓存", "清理缓存", "重置", "恢复默认", "太卡", "释放空间"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.PRIV_SAFE_RESET),
            anchorKey = SettingAnchorKey.PRIV_SAFE_RESET,
            inlineToggle = null,
            priorityBoost = 35,
        ),
        SearchCatalogEntry(
            id = "priv_about_space",
            title = "关于陪伴空间与版本信息",
            subtitle = "查看当前版本号、生态联动介绍与项目详情",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("关于", "版本号", "版本", "当前版本", "陪伴空间"),
            destination = SearchDestination.AppRoute(
                routeResolver = { AppDestination.ABOUT },
                aboutTarget = AboutFocusTarget.OVERVIEW,
            ),
            anchorKey = SettingAnchorKey.PRIV_ABOUT_SPACE,
        ),
        SearchCatalogEntry(
            id = "priv_check_update",
            title = "检查新版本更新",
            subtitle = "匿名检测是否有新版本发布，一键前往下载页面",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("更新", "检查更新", "升级", "新版本", "最新版本", "semver", "release"),
            destination = SearchDestination.AppRoute(
                routeResolver = { AppDestination.ABOUT },
                aboutTarget = AboutFocusTarget.CHECK_UPDATE,
            ),
            anchorKey = SettingAnchorKey.PRIV_CHECK_UPDATE,
            priorityBoost = 40,
        ),
        SearchCatalogEntry(
            id = "priv_open_source_repo",
            title = "开源仓库与生态联动",
            subtitle = "查看项目开源主页、文档链接与配套插件生态",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("开源", "仓库", "源码", "github", "生态", "插件"),
            destination = SearchDestination.AppRoute(
                routeResolver = { AppDestination.ABOUT },
                aboutTarget = AboutFocusTarget.OPEN_SOURCE_REPO,
            ),
            anchorKey = SettingAnchorKey.PRIV_OPEN_SOURCE_REPO,
        ),
        SearchCatalogEntry(
            id = "priv_licenses_privacy",
            title = "开源协议与组件致谢",
            subtitle = "查看 MIT 开源协议声明与所用的开源基础组件致谢",
            groupLabel = "隐私与关于",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("开源协议", "mit", "致谢", "许可", "组件", "版权"),
            destination = SearchDestination.AppRoute(
                routeResolver = { AppDestination.ABOUT },
                aboutTarget = AboutFocusTarget.LICENSES,
            ),
            anchorKey = SettingAnchorKey.PRIV_LICENSES_PRIVACY,
        ),

        // =====================================================================
        // Cross-Page Privacy & In-Scene Settings (14 entries)
        // =====================================================================
        SearchCatalogEntry(
            id = "loc_privacy_panel",
            title = "位置隐私透明预览面板",
            subtitle = "一眼看清伙伴可见的位置摘要，随时开关、隐身或清空",
            groupLabel = "位置与隐私",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("位置隐私", "隐私面板", "位置预览", "不看位置", "隐身", "定位隐私"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.PRIVACY_PANEL),
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "loc_stealth_one_hour",
            title = "隐身 1 小时与结束隐身",
            subtitle = "临时暂停位置同步一小时，时间到自动恢复或随时结束",
            groupLabel = "位置与隐私",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("隐身", "1小时隐身", "一小时隐身", "暂停位置", "不想被看到", "悄悄", "ys"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.PRIVACY_PANEL),
            inlineToggle = InlineToggleBinding.STEALTH_ONE_HOUR,
            priorityBoost = 85,
        ),
        SearchCatalogEntry(
            id = "loc_revoke_server",
            title = "清空云端已上报位置",
            subtitle = "打开隐私面板确认清空已上传到电脑端的历史位置记录",
            groupLabel = "位置与隐私",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("清空位置", "删位置", "删除位置", "清除定位", "抹除位置"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.PRIVACY_PANEL),
            inlineToggle = null,
        ),
        SearchCatalogEntry(
            id = "loc_activity_note",
            title = "设置此刻活动备注",
            subtitle = "写一句如「正在自习」或「在喝咖啡」让伙伴一眼了解",
            groupLabel = "位置与隐私",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("活动备注", "状态备注", "正在自习", "此刻状态", "备注"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.PRIVACY_PANEL),
        ),
        SearchCatalogEntry(
            id = "loc_saved_places",
            title = "常用地点与省电围栏",
            subtitle = "管理家、公司、车站等常用地点，进出时更省电准确",
            groupLabel = "位置与隐私",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("常用地点", "地理围栏", "家和公司", "地点管理", "省电围栏"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.SAVED_PLACES),
        ),
        SearchCatalogEntry(
            id = "loc_travel_plan",
            title = "旅途与出行计划",
            subtitle = "记录航班、高铁或通勤计划，让伙伴在起落时准时问候",
            groupLabel = "位置与隐私",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("旅途计划", "出行计划", "航班计划", "高铁行程", "通勤", "12306"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.TRAVEL_PLAN),
            priorityBoost = 40,
        ),
        SearchCatalogEntry(
            id = "call_talk_mode",
            title = "通话说话模式切换",
            subtitle = "在持续自然聆听与按住说话两种语音互动方式间切换",
            groupLabel = "通话与影音",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("说话模式", "按住说话", "持续聆听", "语音模式", "麦克风", "vad", "ptt"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_CALL_MODE),
            anchorKey = SettingAnchorKey.APP_CALL_MODE,
        ),
        SearchCatalogEntry(
            id = "call_tts_language",
            title = "通话伙伴播报语种",
            subtitle = "选择语音通话时伙伴朗读回复使用的语言风格",
            groupLabel = "通话与影音",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("播报语种", "语音语言", "英文", "日文", "中文", "配音", "tts"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_CALL_LANGUAGE),
            anchorKey = SettingAnchorKey.APP_CALL_LANGUAGE,
        ),
        SearchCatalogEntry(
            id = "together_background_voice_fgs",
            title = "息屏语音通话保活服务",
            subtitle = "锁屏或切换应用时保持语音通话与听剧不断线，挂断即自动关闭",
            groupLabel = "通话与影音",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf(
                "锁屏通话",
                "息屏不断麦",
                "后台语音",
                "息屏通话",
                "后台听剧",
                "切微信不断线",
                "通话保活",
                "xpt",
                "xpth",
                "spth",
                "htyy",
            ),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_CALL_BACKGROUND_SERVICE),
            anchorKey = SettingAnchorKey.APP_CALL_BACKGROUND_SERVICE,
            inlineToggle = InlineToggleBinding.BACKGROUND_VOICE_FGS,
            priorityBoost = 60,
        ),
        SearchCatalogEntry(
            id = "watch_auto_duck_audio",
            title = "一起看点评自动降音",
            subtitle = "伙伴开口点评影片时自动轻柔压低背景声，听得更清楚",
            groupLabel = "通话与影音",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("自动降音", "降音", "看片声音", "观影降音", "音量压低", "一起看"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_WATCH_DUCK),
            anchorKey = SettingAnchorKey.APP_WATCH_DUCK,
            inlineToggle = InlineToggleBinding.WATCH_AUTO_DUCK,
            priorityBoost = 45,
        ),
        SearchCatalogEntry(
            id = "read_typography_sheet",
            title = "一起读字号与行距排版",
            subtitle = "调节共读电子书时的字体大小、行间距与宋体黑体",
            groupLabel = "阅读设置",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("字号", "行距", "字体", "排版", "宋体", "黑体", "放大字", "看书设置"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_READER_STYLE),
            anchorKey = SettingAnchorKey.APP_READER_STYLE,
        ),
        SearchCatalogEntry(
            id = "read_paper_theme",
            title = "一起读护眼纸纹背景",
            subtitle = "切换宣纸、暖杏、松绿与夜墨 4 套柔和阅读纸感背景",
            groupLabel = "阅读设置",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("纸纹", "阅读背景", "宣纸", "暖杏", "松绿", "夜墨", "护眼背景"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_READER_PAPER),
            anchorKey = SettingAnchorKey.APP_READER_PAPER,
        ),
        SearchCatalogEntry(
            id = "read_eye_care_filter",
            title = "一起读护眼暖光滤镜",
            subtitle = "夜晚共读时叠加柔和暖黄滤镜，缓解长时间阅读疲劳",
            groupLabel = "阅读设置",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("护眼", "暖光", "滤镜", "护眼模式", "防蓝光", "夜读"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_READER_EYE),
            anchorKey = SettingAnchorKey.APP_READER_EYE,
            inlineToggle = InlineToggleBinding.READ_EYE_CARE,
            priorityBoost = 45,
        ),
        SearchCatalogEntry(
            id = "read_auto_scroll",
            title = "一起读自动滚屏",
            subtitle = "开启解放双手的平稳自动滚动阅读模式",
            groupLabel = "阅读设置",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("自动滚屏", "滚屏", "自动翻页", "解放双手", "看书滚动"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_READER_SCROLL),
            anchorKey = SettingAnchorKey.APP_READER_SCROLL,
            inlineToggle = InlineToggleBinding.READ_AUTO_SCROLL,
        ),
        SearchCatalogEntry(
            id = "read_volume_page_turn",
            title = "一起读音量键翻页",
            subtitle = "单手握持时按手机音量上下键即可轻松翻页",
            groupLabel = "阅读设置",
            bucket = SearchResultBucket.SETTINGS,
            synonyms = listOf("音量键翻页", "翻页", "单手看书", "音量翻页", "实体键翻页"),
            destination = SearchDestination.SettingsAnchor(SettingAnchorKey.APP_READER_VOLUME),
            anchorKey = SettingAnchorKey.APP_READER_VOLUME,
            inlineToggle = InlineToggleBinding.READ_VOLUME_PAGE_TURN,
        ),

        // =====================================================================
        // Global High-Frequency Feature Entries (14 entries)
        // =====================================================================
        SearchCatalogEntry(
            id = "nav_write_note",
            title = "写陪伴手记",
            subtitle = "立刻记下一段温暖心情、照片或语音手记，本地离线安心保存",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("写手记", "写日记", "记事", "手记", "新建笔记", "sj"),
            destination = SearchDestination.AppRoute({ AppDestination.noteEditor(-1L) }),
            priorityBoost = 75,
        ),
        SearchCatalogEntry(
            id = "nav_moments_notebook",
            title = "时光与陪伴手记列表",
            subtitle = "翻看所有手记、纪念日倒数与分享过的此刻回忆",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("手记", "时光", "笔记本", "日记本", "回忆", "历史记录", "sj"),
            destination = SearchDestination.AppRoute({ mapOn ->
                if (!mapOn) AppDestination.MOMENTS_TAB else AppDestination.NOTEBOOK
            }),
            priorityBoost = 65,
        ),
        SearchCatalogEntry(
            id = "nav_anniversaries",
            title = "纪念日与倒数日管理",
            subtitle = "新增或编辑生日、相识纪念日与重要倒数提醒",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("纪念日", "倒数日", "生日", "重要日子", "日程", "纪念"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.ANNIVERSARIES),
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "nav_share_moment",
            title = "分享此刻（拍照与语音）",
            subtitle = "随手拍张照片、选相册美图或录段语音分享给伙伴",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("分享此刻", "拍照", "发照片", "发语音", "此刻", "随手拍"),
            destination = SearchDestination.OpenMomentSnap,
            priorityBoost = 65,
        ),
        SearchCatalogEntry(
            id = "nav_health_quick",
            title = "今日健康与步数速览",
            subtitle = "快速查看今日步数、睡眠与心率卡片并一键同步",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("步数速览", "今日步数", "健康卡片", "看了多少步", "健康速览"),
            destination = SearchDestination.HomeSignal(HomeQuickSignal.HEALTH_QUICK),
            priorityBoost = 50,
        ),
        SearchCatalogEntry(
            id = "nav_call_together",
            title = "一起语音与视频通话",
            subtitle = "清晰降噪的实时语音与视频通话，支持小窗悬浮",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("通话", "打电话", "语音通话", "视频通话", "连麦", "语音聊天"),
            destination = SearchDestination.AppRoute({ AppDestination.call() }),
            priorityBoost = 60,
        ),
        SearchCatalogEntry(
            id = "nav_watch_together",
            title = "一起看影片与画中画",
            subtitle = "导入本地视频或打开影厅，和伙伴边看边聊",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("一起看", "看电影", "看片", "观影", "视频", "画中画", "小窗播放"),
            destination = SearchDestination.AppRoute({ AppDestination.watch() }),
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "nav_read_together",
            title = "一起读本地电子书",
            subtitle = "导入电子书共读，划选段落随时问问伙伴的想法",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("一起读", "读书", "看书", "电子书", "小说", "txt", "epub", "书架"),
            destination = SearchDestination.AppRoute({ AppDestination.read() }),
            priorityBoost = 55,
        ),
        SearchCatalogEntry(
            id = "nav_work_together",
            title = "一起工作专注协同",
            subtitle = "开启安静专注空间，和伙伴一起整理任务与同步节奏",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("一起工作", "专注空间", "办公协同", "自习室", "番茄陪伴", "工作协同"),
            destination = SearchDestination.AppRoute({ MainTab.TOGETHER.route }),
        ),
        SearchCatalogEntry(
            id = "nav_games_hub",
            title = "双人互动小游戏大厅",
            subtitle = "挑选棋类、策略、推理或派对小游戏，随时默契开局",
            groupLabel = "小游戏",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("游戏", "小游戏", "游戏大厅", "一起玩", "桌游", "下棋", "派对游戏"),
            destination = SearchDestination.AppRoute(
                routeResolver = { mapOn -> if (!mapOn) MainTab.TOGETHER.route else MainTab.GAMES.route },
                openTogetherGamesSegment = true,
            ),
            priorityBoost = 70,
        ),
        SearchCatalogEntry(
            id = "nav_map_stage",
            title = "双城地图与室内空间",
            subtitle = "查看双城天气距离、漫步足迹与温馨室内场景互动",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("地图", "双城地图", "室内空间", "小屋房间", "足迹", "陪伴地图"),
            destination = SearchDestination.AppRoute({ MainTab.MAP.route }),
            mapVisibility = MapVisibilityPolicy.REQUIRES_MAP_ENABLED,
            priorityBoost = 50,
        ),
        SearchCatalogEntry(
            id = "nav_desktop_widgets",
            title = "桌面小组件与色板同步",
            subtitle = "添加三款陪伴桌面小组件，自动同步头像与护眼主题色",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("小组件", "桌面小组件", "桌面卡片", "插件", "widget", "zj", "主屏组件"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.WIDGET_GUIDE,
                fallbackAnchor = SettingAnchorKey.APP_DYNAMIC_AVATAR_THEME,
            ),
            priorityBoost = 65,
        ),
        SearchCatalogEntry(
            id = "nav_quick_settings_tiles",
            title = "下拉快捷磁贴说明",
            subtitle = "在手机系统下拉控制中心添加「分享此刻」等一键磁贴",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("快捷磁贴", "磁贴", "控制中心", "下拉栏", "快捷开关", "tile"),
            destination = SearchDestination.SettingsSheet(
                sheet = SettingsDirectSheet.QS_TILES_GUIDE,
                fallbackAnchor = SettingAnchorKey.CONN_MAP_FEATURE_MODE,
            ),
            priorityBoost = 40,
        ),
        SearchCatalogEntry(
            id = "nav_desktop_handoff",
            title = "电脑端房间接力",
            subtitle = "一键承接电脑端发起的通话、看片、共读或对局房间",
            groupLabel = "陪伴功能",
            bucket = SearchResultBucket.FEATURES_AND_GAMES,
            synonyms = listOf("接力", "电脑接力", "房间接力", "跨端同步", "无缝切换"),
            destination = SearchDestination.AppRoute({ MainTab.TOGETHER.route }),
        ),
    )

    /**
     * Static SSOT catalog (99 entries: 71 settings + 14 cross-page + 14 global features).
     * Individual games are NEVER statically hardcoded here — they are dynamically indexed from
     * server `/status` via [buildDynamicGameEntries] ONLY when `GameFeatureGate` is enabled!
     */
    val entries: List<SearchCatalogEntry> = staticBaseEntries

    /**
     * Dynamically builds searchable catalog entries from live server-advertised games
     * (7 built-in V2 games, 62+ external plugin games, or any future catalog) with zero app updates.
     */
    fun buildDynamicGameEntries(catalog: List<GameDescriptor>): List<SearchCatalogEntry> {
        val seen = linkedSetOf<String>()
        return catalog.mapNotNull { desc ->
            if (!desc.enabled) return@mapNotNull null
            val rawId = desc.resolvedId.trim()
            if (rawId.isBlank() || !seen.add(rawId.lowercase())) return@mapNotNull null
            val resolved = GameCatalogMetadataResolver.resolve(desc, stats = null, serverReady = true)
            SearchCatalogEntry(
                id = "game_${rawId.lowercase()}",
                title = resolved.title,
                subtitle = "${resolved.categoryTag}小游戏 · ${resolved.subtitle}",
                groupLabel = "小游戏",
                bucket = SearchResultBucket.FEATURES_AND_GAMES,
                synonyms = GameCatalogMetadataResolver.buildSynonymsForSearch(desc, resolved),
                destination = SearchDestination.GameLaunch(resolved.gameType),
                priorityBoost = 25,
                emoji = resolved.emoji,
            )
        }
    }

    /** Explicit audit map linking every user-facing persisted DataStore key to its SSOT search entry. */
    val REGISTRY_COVERED_DATASTORE_KEYS: Map<String, String> = mapOf(
        "health_connect_enabled" to "life_health_master",
        "health_steps_enabled" to "life_health_steps",
        "health_sleep_enabled" to "life_health_sleep",
        "health_heart_rate_enabled" to "life_health_heart_rate",
        "health_average_rate_enabled" to "life_health_average_rate",
        "health_blood_pressure_enabled" to "life_health_blood_pressure",
        "health_exercise_enabled" to "life_health_exercise",
        "health_workout_details_enabled" to "life_health_workout_details",
        "health_background_enabled" to "life_health_background",
        "now_playing_enabled" to "life_now_playing",
        "gentle_routine_enabled" to "life_gentle_routine",
        "screen_heartbeat_enabled" to "life_screen_heartbeat",
        "device_status_sharing_enabled" to "life_device_status",
        "external_address_lookup" to "life_external_address",
        "external_map_tiles" to "life_external_tiles",
        "life_signals_enabled" to "life_signals_master",
        "life_signal_enabled_categories" to "life_cat_food_delivery",
        "life_signal_custom_packages" to "life_custom_app_whitelist",
        "life_signal_detail_level" to "life_signals_detail_level",
        "life_signal_transient_ttl_hours" to "life_signals_transient_ttl",
        "life_signal_persist_transient" to "life_signals_transient_ttl",
        "system_context_signals_enabled" to "life_system_context_master",
        "proactive_travel_mode" to "life_outing_greeting",
        "travel_reaction_mode" to "life_outing_greeting",
        "unified_travel_mode" to "life_outing_greeting",
        "home_wifi_anchor_hash" to "life_wifi_anchors",
        "home_wifi_anchor_label" to "life_wifi_anchors",
        "work_wifi_anchor_hash" to "life_wifi_anchors",
        "work_wifi_anchor_label" to "life_wifi_anchors",
        "location_sharing_enabled" to "life_location_sharing",
        "location_share_mode" to "life_location_sharing",
        "location_paused_until_epoch_ms" to "loc_stealth_one_hour",
        "location_activity_note" to "loc_activity_note",
        "foreground_activity_enabled" to "life_foreground_activity",
        "activity_privacy_mode" to "life_activity_privacy",
        "coord_system_mode" to "life_map_coord_calibration",
        "active_trip_plan_json" to "loc_travel_plan",
        "map_feature_mode" to "conn_map_feature_mode",
        "game_feature_mode" to "conn_game_feature_mode",
        "theme_mode" to "app_theme_mode",
        "accent_palette" to "app_accent_palette",
        "dynamic_avatar_theme_enabled" to "app_dynamic_avatar_theme",
        "frosted_depth" to "app_frosted_depth",
        "custom_avatar_path" to "app_custom_avatar",
        "day_wallpaper_path" to "app_day_wallpaper",
        "night_wallpaper_path" to "app_night_wallpaper",
        "atmosphere_particles_enabled" to "app_atmosphere_particles",
        "home.show_cottage_schedule_capsule" to "app_home_cottage_schedule_capsule",
        "haptic_intensity" to "app_haptic_intensity",
        "live_updates_enabled" to "app_live_updates",
        "call_talk_mode" to "call_talk_mode",
        "call_tts_language" to "call_tts_language",
        "together.background_voice_fgs_enabled" to "together_background_voice_fgs",
        "watch_together_auto_duck_audio" to "watch_auto_duck_audio",
        "reader_font_size_sp" to "read_typography_sheet",
        "reader_line_spacing" to "read_typography_sheet",
        "reader_font_choice" to "read_typography_sheet",
        "reader_paper_theme" to "read_paper_theme",
        "reader_eye_care_filter" to "read_eye_care_filter",
        "reader_auto_scroll" to "read_auto_scroll",
        "reader_volume_key_page_turn" to "read_volume_page_turn",
        "gateway_base_url" to "conn_pairing",
        "gateway_fallback_urls" to "conn_pairing",
        "trusted_cleartext_hosts" to "conn_pairing",
        "device_name" to "conn_paired_devices",
        "custom_role_alias" to "conn_role_alias",
        "about.custom_update_mirror_url" to "priv_check_update",
    )

    /**
     * Explicit Gate E allowlist of strictly non-user-facing internal runtime, cryptographic,
     * grant-revocation, hardware step calibration, and geofence dwell-tracking DataStore keys.
     *
     * Any new user-facing preference key added anywhere in `app/src/main/java` MUST be registered
     * in [REGISTRY_COVERED_DATASTORE_KEYS] (never dumped here); `SettingSearchRegistryGuardTest`
     * enforces bidirectional set equality (`ALL_DATASTORE_KEYS == COVERED U INTERNAL`).
     */
    val INTERNAL_RUNTIME_DATASTORE_KEYS: Map<String, String> = mapOf(
        // PrivacySettingsStore internal pairing/grant/salt/baseline state
        "step_grant" to "Internal UUID grant token invalidating stale hardware step uploads across toggles/pairings",
        "location_grant_id" to "Internal UUID grant token invalidating stale background location work across toggles/pairings",
        "wifi_anchor_salt" to "Internal per-device cryptographic salt for salted SHA-256 Wi-Fi SSID anchor hashing",
        "wifi_anchor_last_confirmed" to "Internal cold-start Wi-Fi anchor baseline preventing false arrived_home alerts",
        "wifi_anchor_last_left_home_ms" to "Internal last-left-home timestamp guarding cold-start Wi-Fi anchor transitions",
        "pairing_id" to "Internal active pairing scope identifier managed automatically by pairing/sign-out lifecycle",
        // HealthStateStore internal hardware TYPE_STEP_COUNTER calibration & cached summary
        "step_estimated" to "Internal flag tracking whether today's hardware step count is estimated",
        "hw_step_date_iso" to "Internal local ISO date bucket for hardware step counter midnight rollover",
        "hw_step_baseline_raw" to "Internal daily baseline reading from Android TYPE_STEP_COUNTER sensor",
        "hw_step_last_raw" to "Internal last raw sensor reading used to detect device reboot counter resets",
        "hw_step_accumulated_reboot" to "Internal accumulated step subtotal across device reboots within the same day",
        "hw_step_last_boot_count" to "Internal Settings.Global.BOOT_COUNT cache for reboot detection",
        "hw_step_today_steps" to "Internal cached daily hardware step count snapshot",
        "hw_step_updated_at_ms" to "Internal timestamp of the latest hardware step counter sample",
        "health_summary_snapshot_json" to "Internal cached HealthSummarySnapshot JSON payload for offline UI hydration",
        // GeofenceStateStore internal dwell-state persistence
        "active_place_id" to "Internal currently occupied saved place ID for geofence dwell tracking",
        "active_place_entered_at_ms" to "Internal geofence entry timestamp for dwell duration checks",
        "dwell_reported_for_place_id" to "Internal deduplication marker preventing repeat dwell reports for the same stay",
        "last_confirmed_place_name" to "Internal cached display name of the last confirmed geofence place",
        "last_confirmed_place_kind" to "Internal cached place category of the last confirmed geofence place",
    )

    private val groupOrderMap = mapOf(
        "小屋连接" to 0,
        "视觉与感官" to 1,
        "生活感知" to 2,
        "隐私与关于" to 3,
        "位置与隐私" to 4,
        "通话与影音" to 5,
        "阅读设置" to 6,
        "陪伴功能" to 7,
        "小游戏" to 8,
    )

    private val internalKeysByEntryId: Map<String, List<String>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val grouped = LinkedHashMap<String, MutableList<String>>()
        REGISTRY_COVERED_DATASTORE_KEYS.forEach { (prefKey, entryId) ->
            grouped.getOrPut(entryId) { mutableListOf() }.add(prefKey)
        }
        grouped
    }

    private val engine: CompanionSearchEngine<SearchCatalogEntry> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        CompanionSearchEngine(
            entries.map { entry ->
                SearchDocument(
                    id = entry.id,
                    payload = entry,
                    title = entry.title,
                    subtitle = entry.subtitle,
                    groupLabel = entry.groupLabel,
                    groupOrder = groupOrderMap[entry.groupLabel] ?: 9,
                    synonyms = entry.synonyms,
                    priorityBoost = entry.priorityBoost,
                    internalKeys = internalKeysByEntryId[entry.id].orEmpty(),
                )
            },
        )
    }

    /**
     * Searches static catalog + dynamically discovered server games honoring [effectiveMapEnabled],
     * [effectiveGamesEnabled], and [bucket].
     * - When `effectiveMapEnabled == false`: all 3 map-only items are strictly hidden.
     * - When `effectiveGamesEnabled == false`: `nav_games_hub` and ALL game entries are strictly hidden (0 noise).
     * - When `effectiveGamesEnabled == true`: all [dynamicGames] from `:6322 /status` are searchable by title/pinyin!
     */
    fun searchStatic(
        rawQuery: String,
        effectiveMapEnabled: Boolean,
        bucket: SearchResultBucket = SearchResultBucket.ALL,
        limit: Int = 30,
        effectiveGamesEnabled: Boolean = false,
        dynamicGames: List<GameDescriptor> = emptyList(),
    ): List<SearchHit<SearchCatalogEntry>> {
        if (bucket == SearchResultBucket.MY_RECORDS) return emptyList()

        val staticHits = engine.search(
            rawQuery = rawQuery,
            limit = limit,
            predicate = { entry ->
                val visibleForMap = effectiveMapEnabled || entry.mapVisibility != MapVisibilityPolicy.REQUIRES_MAP_ENABLED
                val visibleForGames = effectiveGamesEnabled || entry.id != "nav_games_hub"
                val matchesBucket = bucket == SearchResultBucket.ALL || entry.bucket == bucket
                visibleForMap && visibleForGames && matchesBucket
            },
        )

        val dynamicGameHits = if (
            effectiveGamesEnabled &&
            dynamicGames.isNotEmpty() &&
            (bucket == SearchResultBucket.ALL || bucket == SearchResultBucket.FEATURES_AND_GAMES)
        ) {
            val gameEntries = buildDynamicGameEntries(dynamicGames)
            val gameEngine = CompanionSearchEngine(
                gameEntries.map { entry ->
                    SearchDocument(
                        id = entry.id,
                        payload = entry,
                        title = entry.title,
                        subtitle = entry.subtitle,
                        groupLabel = entry.groupLabel,
                        groupOrder = groupOrderMap[entry.groupLabel] ?: 8,
                        synonyms = entry.synonyms,
                        priorityBoost = entry.priorityBoost,
                    )
                },
            )
            gameEngine.search(rawQuery = rawQuery, limit = limit)
        } else {
            emptyList()
        }

        val hits = if (dynamicGameHits.isEmpty()) {
            staticHits
        } else {
            (staticHits + dynamicGameHits)
                .sortedWith(
                    compareByDescending<SearchHit<SearchCatalogEntry>> { it.score }
                        .thenBy { it.document.groupOrder }
                        .thenBy { it.document.title.length },
                )
                .take(limit)
        }

        if (!effectiveMapEnabled &&
            (bucket == SearchResultBucket.ALL || bucket == SearchResultBucket.SETTINGS) &&
            isExplicitMapQuery(rawQuery)
        ) {
            val guideDoc = SearchDocument(
                id = PURE_MODE_MAP_GUIDE_ENTRY.id,
                payload = PURE_MODE_MAP_GUIDE_ENTRY,
                title = PURE_MODE_MAP_GUIDE_ENTRY.title,
                subtitle = PURE_MODE_MAP_GUIDE_ENTRY.subtitle,
                groupLabel = PURE_MODE_MAP_GUIDE_ENTRY.groupLabel,
                groupOrder = 0,
                synonyms = PURE_MODE_MAP_GUIDE_ENTRY.synonyms,
                priorityBoost = PURE_MODE_MAP_GUIDE_ENTRY.priorityBoost,
            )
            val guideHit = SearchHit(
                document = guideDoc,
                score = 920,
                matchKind = SearchMatchKind.SYNONYM,
                matchReason = "纯净模式引导",
                titleHighlightRanges = listOf(0..1),
            )
            return (listOf(guideHit) + hits).take(limit)
        }

        return hits
    }
}
