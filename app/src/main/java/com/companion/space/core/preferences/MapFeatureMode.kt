package com.companion.space.core.preferences

/**
 * User-controlled display & network gate for the optional Companion Map module.
 * Persisted in DataStore under key [PREF_KEY] (`"map_feature_mode"`), defaulting to [AUTO].
 */
enum class MapFeatureMode(
    val wireValue: String,
    val title: String,
    val subtitle: String,
) {
    AUTO(
        wireValue = "auto",
        title = "自动检测（推荐）",
        subtitle = "服务端开启地图插件时自动显示，未开启时保持纯净陪伴模式",
    ),
    PURE_COMPANION(
        wireValue = "pure_companion",
        title = "隐藏地图（纯净陪伴）",
        subtitle = "始终隐藏地图页与地图请求，专注轻巧省电的纯陪伴体验",
    ),
    FULL_MAP(
        wireValue = "full_map",
        title = "始终显示地图",
        subtitle = "保留完整 5 页地图与双城场景入口",
    );

    /**
     * Resolves the effective runtime map feature gate combining user preference and server capability:
     * - [PURE_COMPANION] -> always `false`
     * - [FULL_MAP] -> always `true`
     * - [AUTO] -> [serverMapAvailable]
     */
    fun resolveEffectiveEnabled(serverMapAvailable: Boolean): Boolean = when (this) {
        PURE_COMPANION -> false
        FULL_MAP -> true
        AUTO -> serverMapAvailable
    }

    companion object {
        const val PREF_KEY = "map_feature_mode"

        fun fromRaw(raw: String?): MapFeatureMode {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return AUTO
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    it.wireValue.equals(clean, ignoreCase = true)
            } ?: when (clean.lowercase()) {
                "off", "disabled", "hidden", "pure", "map_free" -> PURE_COMPANION
                "on", "enabled", "full", "always" -> FULL_MAP
                else -> AUTO
            }
        }
    }
}
