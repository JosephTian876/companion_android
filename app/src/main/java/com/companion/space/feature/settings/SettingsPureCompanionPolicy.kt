package com.companion.space.feature.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiagnosticStatus
import com.companion.space.core.model.ProactiveTravelMode
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.preferences.MapFeatureMode

/**
 * Three-tier map display mode aligned 1:1 with core `MapFeatureMode` (`AUTO` / `PURE_COMPANION` / `FULL_MAP`).
 * Persisted under key `"map_feature_mode"` to stay synchronized with core repository preferences.
 */
enum class MapDisplayPreference(
    val title: String,
    val shortTitle: String,
    val subtitle: String,
) {
    AUTO(
        title = "自动检测（推荐）",
        shortTitle = "自动检测",
        subtitle = "电脑端未开启地图插件时自动保持纯净陪伴模式，开插件后自动恢复",
    ),
    PURE_COMPANION(
        title = "隐藏地图（纯净陪伴）",
        shortTitle = "纯净陪伴",
        subtitle = "隐藏地图入口、位置纠偏与定位快捷磁贴，专注轻量日常陪伴",
    ),
    FULL_MAP(
        title = "始终显示",
        shortTitle = "始终显示",
        subtitle = "始终保留完整地图、位置纠偏与定位快捷磁贴",
    );

    fun resolveEffectiveMapEnabled(serverMapAvailable: Boolean): Boolean = when (this) {
        PURE_COMPANION -> false
        FULL_MAP -> true
        AUTO -> serverMapAvailable
    }

    fun toCoreMapFeatureMode(): MapFeatureMode = when (this) {
        AUTO -> MapFeatureMode.AUTO
        PURE_COMPANION -> MapFeatureMode.PURE_COMPANION
        FULL_MAP -> MapFeatureMode.FULL_MAP
    }

    companion object {
        const val PREF_KEY = "map_feature_mode"

        fun fromCoreMapFeatureMode(mode: MapFeatureMode): MapDisplayPreference = when (mode) {
            MapFeatureMode.AUTO -> AUTO
            MapFeatureMode.PURE_COMPANION -> PURE_COMPANION
            MapFeatureMode.FULL_MAP -> FULL_MAP
        }

        fun fromRaw(raw: String?): MapDisplayPreference {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(clean, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Lightweight local store for [MapDisplayPreference] backed by SharedPreferences.
 */
object MapDisplayPreferenceStore {
    private const val PREFS_NAME = "companion_map_display_prefs_v1"

    fun read(context: Context?): MapDisplayPreference {
        if (context == null) return MapDisplayPreference.AUTO
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return MapDisplayPreference.fromRaw(prefs.getString(MapDisplayPreference.PREF_KEY, null))
    }

    fun write(context: Context?, mode: MapDisplayPreference) {
        if (context == null) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(MapDisplayPreference.PREF_KEY, mode.name)
            .apply()
    }
}

/**
 * Unified single outing & greeting cadence switch merging the legacy dual controls
 * (`TravelReactionMode` + `ProactiveTravelMode`) into one intuitive 3-option preference.
 */
enum class UnifiedOutingGreetingMode(
    val title: String,
    val shortTitle: String,
    val subtitle: String,
    val travelReactionMode: TravelReactionMode,
    val proactiveTravelMode: ProactiveTravelMode,
) {
    SILENT(
        title = "静默仅同步",
        shortTitle = "静默同步",
        subtitle = "只静默记录状态，聊天时自然知晓，不主动发打招呼消息",
        travelReactionMode = TravelReactionMode.SILENT,
        proactiveTravelMode = ProactiveTravelMode.MINIMAL_QUIET,
    ),
    MILESTONES(
        title = "关键节点（推荐）",
        shortTitle = "关键节点",
        subtitle = "平时安静陪伴，仅在晚归、长途出行、航班落地或深夜到家时轻声关心",
        travelReactionMode = TravelReactionMode.MILESTONES,
        proactiveTravelMode = ProactiveTravelMode.MINIMAL_QUIET,
    ),
    WARM_ACTIVE(
        title = "贴心报平安",
        shortTitle = "贴心报平安",
        subtitle = "导航快到、外卖饮品就绪或连上家 Wi-Fi 到家时发一句轻声关怀（行车中自动静音）",
        travelReactionMode = TravelReactionMode.ACTIVE,
        proactiveTravelMode = ProactiveTravelMode.WARM_CHECK_IN,
    );

    companion object {
        fun resolveFrom(
            travelReaction: TravelReactionMode,
            proactive: ProactiveTravelMode,
        ): UnifiedOutingGreetingMode = when {
            travelReaction == TravelReactionMode.SILENT -> SILENT
            proactive == ProactiveTravelMode.WARM_CHECK_IN || travelReaction == TravelReactionMode.ACTIVE -> WARM_ACTIVE
            else -> MILESTONES
        }
    }
}

/**
 * The 4 warm, breathing category entry cards replacing the legacy 2,908-line settings wall.
 */
enum class SettingsHubCategory(
    val title: String,
    val defaultSubtitle: String,
) {
    CONNECTION(
        title = "小屋连接",
        defaultSubtitle = "配对状态、伙伴称呼、连接诊断与地图显示",
    ),
    APPEARANCE(
        title = "视觉与感官",
        defaultSubtitle = "主题色板、头像壁纸、桌面图标与触觉反馈",
    ),
    LIFE_HEALTH(
        title = "生活与健康感知",
        defaultSubtitle = "生活小动态、情景锚点、健康步数、听歌与作息",
    ),
    PRIVACY_ABOUT(
        title = "隐私与关于",
        defaultSubtitle = "隐私透明说明、后台常驻引导、高级调试与版本",
    ),
}

/**
 * Ensures diagnostic items cleanly label `/map/health` as skipped in pure companion mode
 * even before or alongside core repository gating.
 */
object DiagnosticsPureCompanionFilter {
    const val PURE_MODE_MAP_SKIP_DETAIL = "已跳过（当前为纯陪伴模式）"

    fun normalize(
        items: List<DiagnosticCheckItem>,
        effectiveMapEnabled: Boolean,
    ): List<DiagnosticCheckItem> {
        if (effectiveMapEnabled) return items
        return items.map { item ->
            val isMapProbe = "world_map" in item.requiresExtensions ||
                item.id.equals("map_companion", ignoreCase = true) ||
                item.title.contains("/map/health", ignoreCase = true)
            if (isMapProbe) {
                item.copy(
                    title = "陪伴地图服务（纯陪伴模式）",
                    status = DiagnosticStatus.SKIPPED,
                    detail = PURE_MODE_MAP_SKIP_DETAIL,
                    latencyMs = null,
                    actionHint = "",
                    actionType = null,
                    actionLabel = "",
                )
            } else {
                item
            }
        }
    }
}

/**
 * Safely enables or disables the two location Quick Settings tiles (`LocationShareTileService`
 * and `LocationQuickUploadTileService`) while ALWAYS preserving `MomentSnapTileService` ("分享此刻").
 */
object LocationTileComponentController {
    private val LOCATION_TILE_CLASSES = listOf(
        "com.companion.space.tile.LocationShareTileService",
        "com.companion.space.tile.LocationQuickUploadTileService",
    )

    fun syncLocationTilesVisibility(context: Context?, enabled: Boolean) {
        if (context == null) return
        val pm = context.packageManager ?: return
        val targetState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        LOCATION_TILE_CLASSES.forEach { className ->
            runCatching {
                val component = ComponentName(context.packageName, className)
                if (pm.getComponentEnabledSetting(component) == targetState) {
                    return@forEach
                }
                pm.setComponentEnabledSetting(
                    component,
                    targetState,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}

/**
 * Friendly keep-alive guidance for popular Android skins using strictly neutral phrasing
 * (zero hardcoded OEM assumptions or forbidden tokens).
 */
data class DeviceKeepAliveTip(
    val brands: String,
    val steps: String,
)

object UniversalDeviceKeepAliveTips {
    const val SECTION_TITLE = "常见机型后台常驻引导"
    const val SECTION_SUBTITLE = "不同品牌手机的省电策略略有区别，按下面 2 步放行即可稳稳保持提醒"

    val entries: List<DeviceKeepAliveTip> = listOf(
        DeviceKeepAliveTip(
            brands = "小米 / Redmi",
            steps = "应用信息 → 省电策略选「无限制」→ 开启「自启动」，多任务界面长按卡片点小锁固定。",
        ),
        DeviceKeepAliveTip(
            brands = "华为 / 荣耀",
            steps = "手机管家 → 应用启动管理 → 关闭「自动管理」，手动勾选允许自启动与允许后台活动。",
        ),
        DeviceKeepAliveTip(
            brands = "OPPO / 一加 / realme",
            steps = "应用管理 → 耗电管理 → 开启「允许完全后台行为」与「允许应用自启动」。",
        ),
        DeviceKeepAliveTip(
            brands = "vivo / iQOO",
            steps = "电池 → 后台耗电管理选「允许后台高耗电」；权限管理 → 位置信息选「始终允许」并开启自启动与关联启动；多任务界面下滑卡片锁定。",
        ),
        DeviceKeepAliveTip(
            brands = "三星 / Pixel 及其他机型",
            steps = "应用信息 → 电池 → 选择「不受限制」，并确认通知权限保持开启即可。",
        ),
    )
}
