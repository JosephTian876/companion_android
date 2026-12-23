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
 * Adaptive top-level navigation destinations supporting the clean 2x2 layout matrix:
 * - Pure + Games: 4-Tab (`陪伴 · 一起 · 游戏 · 设置`)
 * - Full Map + Games: 5-Tab (`陪伴 · 一起 · 游戏 · 位置 · 设置`)
 * - Map Only: 4-Tab (`陪伴 · 一起 · 位置 · 设置`)
 * - Minimal: 3-Tab (`陪伴 · 一起 · 设置`)
 * (「时光手记」lives stably on Home as a zero-loss full-screen destination.)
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
        val MINIMAL_THREE_TABS: List<CompanionNavTab> = listOf(
            HOME,
            TOGETHER,
            SETTINGS,
        )

        val GOLDEN_FOUR_TABS: List<CompanionNavTab> = listOf(
            HOME,
            TOGETHER,
            GAMES,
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
            effectiveGamesEnabled -> GOLDEN_FOUR_TABS
            else -> MINIMAL_THREE_TABS
        }

        fun isTabVisible(
            tab: CompanionNavTab,
            effectiveMapEnabled: Boolean,
            effectiveGamesEnabled: Boolean = true,
        ): Boolean = tab in visibleTabs(effectiveMapEnabled, effectiveGamesEnabled)

        fun resolveSelectedTab(
            currentRoute: String?,
            effectiveMapEnabled: Boolean,
            effectiveGamesEnabled: Boolean = true,
        ): CompanionNavTab {
            val visible = visibleTabs(effectiveMapEnabled, effectiveGamesEnabled)
            if (currentRoute == MainTab.GAMES.route && GAMES !in visible) {
                return TOGETHER
            }
            if (currentRoute == AppDestination.MOMENTS_TAB) {
                return HOME
            }
            return visible.firstOrNull { it.route == currentRoute } ?: HOME
        }

        /**
         * Single-source-of-truth route guard backed directly by [visibleTabs]:
         * returns a safe fallback route whenever [currentRoute] is a primary tab route that is
         * currently hidden in the active `(effectiveMapEnabled, effectiveGamesEnabled)` layout
         * (including legacy `tab_moments` after v1.0.0 -> v1.1.0 hot-upgrade).
         */
        fun resolveGuardRedirectRoute(
            currentRoute: String?,
            effectiveMapEnabled: Boolean,
            effectiveGamesEnabled: Boolean = true,
        ): String? {
            if (currentRoute.isNullOrBlank()) return null
            val visibleRoutes = visibleTabs(effectiveMapEnabled, effectiveGamesEnabled)
                .mapTo(hashSetOf()) { it.route }
            if (currentRoute in visibleRoutes) return null
            return when (currentRoute) {
                MainTab.MAP.route -> MainTab.HOME.route
                MainTab.GAMES.route -> MainTab.TOGETHER.route
                AppDestination.MOMENTS_TAB -> MainTab.HOME.route
                else -> null
            }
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
    useRail: Boolean = false,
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
        useRail = useRail,
    )
}
