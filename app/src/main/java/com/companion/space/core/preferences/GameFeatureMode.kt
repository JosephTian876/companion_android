package com.companion.space.core.preferences

/**
 * User-controlled display & discovery gate for the optional Companion Games module
 * (built-in `native_v2:*` games and external game extension plugins such as 62+ game catalogs).
 *
 * Persisted in DataStore under key [PREF_KEY] (`"game_feature_mode"`), defaulting to [AUTO].
 */
enum class GameFeatureMode(
    val wireValue: String,
    val title: String,
    val subtitle: String,
) {
    AUTO(
        wireValue = "auto",
        title = "自动检测（推荐）",
        subtitle = "服务端开启内置游戏或游戏扩展时自动显示，未开启时零入口零干扰",
    ),
    HIDDEN(
        wireValue = "hidden",
        title = "隐藏游戏入口",
        subtitle = "始终隐藏游戏大厅与搜索入口，保持极简陪伴界面",
    ),
    ENABLED(
        wireValue = "enabled",
        title = "始终显示游戏",
        subtitle = "手动展开游戏入口，便于离线查看历史战绩与对局记录",
    );

    /**
     * Resolves the effective runtime game feature gate combining user preference and server capability:
     * - [HIDDEN] -> always `false`
     * - [ENABLED] -> always `true`
     * - [AUTO] -> [serverGamesAvailable]
     */
    fun resolveEffectiveEnabled(serverGamesAvailable: Boolean): Boolean = when (this) {
        HIDDEN -> false
        ENABLED -> true
        AUTO -> serverGamesAvailable
    }

    companion object {
        const val PREF_KEY = "game_feature_mode"

        fun fromRaw(raw: String?): GameFeatureMode {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return AUTO
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    it.wireValue.equals(clean, ignoreCase = true)
            } ?: when (clean.lowercase()) {
                "off", "disabled", "none", "hide" -> HIDDEN
                "on", "always", "show", "full" -> ENABLED
                else -> AUTO
            }
        }
    }
}
