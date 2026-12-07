package com.companion.space.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.companion.space.core.model.HapticEmotion
import com.companion.space.ui.components.FloatingNavIsland
import com.companion.space.ui.components.MainTab

/**
 * Adaptive top-level navigation destinations supporting both:
 * - Pure Companion Golden 4-Tab (`陪伴 · 一起 · 时光 · 设置`)
 * - Full Map 5-Tab (`陪伴 · 一起 · 游戏 · 位置 · 设置`)
 */
enum class CompanionNavTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val legacyMainTab: MainTab?,
) {
    HOME(
        route = MainTab.HOME.route,
        label = "陪伴",
        selectedIcon = Icons.Rounded.Spa,
        unselectedIcon = Icons.Outlined.Spa,
        legacyMainTab = MainTab.HOME,
    ),
    TOGETHER(
        route = MainTab.TOGETHER.route,
        label = "一起",
        selectedIcon = Icons.Rounded.Headphones,
        unselectedIcon = Icons.Outlined.Headphones,
        legacyMainTab = MainTab.TOGETHER,
    ),
    MOMENTS(
        route = AppDestination.MOMENTS_TAB,
        label = "时光",
        selectedIcon = Icons.Rounded.AutoStories,
        unselectedIcon = Icons.Outlined.AutoStories,
        legacyMainTab = MainTab.MOMENTS,
    ),
    GAMES(
        route = MainTab.GAMES.route,
        label = "游戏",
        selectedIcon = Icons.Rounded.SportsEsports,
        unselectedIcon = Icons.Outlined.SportsEsports,
        legacyMainTab = MainTab.GAMES,
    ),
    MAP(
        route = MainTab.MAP.route,
        label = "位置",
        selectedIcon = Icons.Rounded.Explore,
        unselectedIcon = Icons.Outlined.Explore,
        legacyMainTab = MainTab.MAP,
    ),
    SETTINGS(
        route = MainTab.SETTINGS.route,
        label = "设置",
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        legacyMainTab = MainTab.SETTINGS,
    );

    companion object {
        val GOLDEN_FOUR_TABS: List<CompanionNavTab> = listOf(
            HOME,
            TOGETHER,
            MOMENTS,
            SETTINGS,
        )

        val MAP_NO_GAMES_FOUR_TABS: List<CompanionNavTab> = listOf(
            HOME,
            TOGETHER,
            MAP,
            SETTINGS,
        )

        val FULL_MAP_FIVE_TABS: List<CompanionNavTab> = listOf(
            HOME,
            TOGETHER,
            GAMES,
            MAP,
            SETTINGS,
        )

        fun visibleTabs(
            effectiveMapEnabled: Boolean,
            effectiveGamesEnabled: Boolean = true,
        ): List<CompanionNavTab> = when {
            effectiveMapEnabled && effectiveGamesEnabled -> FULL_MAP_FIVE_TABS
            effectiveMapEnabled -> MAP_NO_GAMES_FOUR_TABS
            else -> GOLDEN_FOUR_TABS
        }

        fun resolveSelectedTab(
            currentRoute: String?,
            effectiveMapEnabled: Boolean,
            effectiveGamesEnabled: Boolean = true,
        ): CompanionNavTab {
            val visible = visibleTabs(effectiveMapEnabled, effectiveGamesEnabled)
            if (currentRoute == MainTab.GAMES.route && (!effectiveMapEnabled || !effectiveGamesEnabled)) {
                return TOGETHER
            }
            return visible.firstOrNull { it.route == currentRoute } ?: HOME
        }

        /**
         * Returns a safe fallback route when the user is on a route hidden by the current mode
         * (e.g., sitting on `tab_map` when map mode switches OFF, or `tab_games` when games switch OFF).
         */
        fun resolveGuardRedirectRoute(
            currentRoute: String?,
            effectiveMapEnabled: Boolean,
            effectiveGamesEnabled: Boolean = true,
        ): String? = when {
            !effectiveMapEnabled && currentRoute == MainTab.MAP.route -> MainTab.HOME.route
            !effectiveGamesEnabled && currentRoute == MainTab.GAMES.route -> MainTab.TOGETHER.route
            effectiveMapEnabled && currentRoute == AppDestination.MOMENTS_TAB -> MainTab.HOME.route
            else -> null
        }
    }
}

/**
 * Adaptive floating navigation bar uniting the hardware GPU frosted-glass [FloatingNavIsland]
 * with the dynamic 4-Tab / Map-4-Tab / Full-5-Tab routing contract:
 * - Pure Companion Mode (`!effectiveMapEnabled`): Golden 4-Tab (`陪伴 · 一起 · 时光 · 设置`)
 * - Map Only Mode (`effectiveMapEnabled && !effectiveGamesEnabled`): 4-Tab (`陪伴 · 一起 · 位置 · 设置`)
 * - Full Map + Games Mode (`effectiveMapEnabled && effectiveGamesEnabled`): Full 5-Tab (`陪伴 · 一起 · 游戏 · 位置 · 设置`)
 */
@Composable
fun GoldenNavIsland(
    effectiveMapEnabled: Boolean,
    currentRoute: String?,
    onSelectRoute: (String) -> Unit,
    onHaptic: (HapticEmotion) -> Unit,
    modifier: Modifier = Modifier,
    effectiveGamesEnabled: Boolean = true,
    enableBackdropBlur: Boolean = true,
) {
    val resolvedTab = CompanionNavTab.resolveSelectedTab(
        currentRoute = currentRoute,
        effectiveMapEnabled = effectiveMapEnabled,
        effectiveGamesEnabled = effectiveGamesEnabled,
    )
    val mainTab = resolvedTab.legacyMainTab ?: MainTab.HOME
    FloatingNavIsland(
        selectedTab = mainTab,
        onSelectTab = { tab -> onSelectRoute(tab.route) },
        onHaptic = onHaptic,
        modifier = modifier,
        tabs = MainTab.tabsForMapMode(
            mapEnabled = effectiveMapEnabled,
            gamesEnabled = effectiveGamesEnabled,
        ),
        enableBackdropBlur = enableBackdropBlur,
    )
}
