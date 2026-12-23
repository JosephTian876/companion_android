package com.companion.space.ui.components

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.HapticEmotion
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.botanicalFrostedGlassBackdrop
import com.companion.space.ui.theme.botanicalGlassSheen
import com.companion.space.ui.theme.botanicalSpecularTopRim

enum class MainTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME(
        route = "tab_home",
        label = "陪伴",
        selectedIcon = Icons.Rounded.Spa,
        unselectedIcon = Icons.Outlined.Spa,
    ),
    TOGETHER(
        route = "tab_together",
        label = "一起",
        selectedIcon = Icons.Rounded.Headphones,
        unselectedIcon = Icons.Outlined.Headphones,
    ),
    MOMENTS(
        route = "tab_moments",
        label = "时光",
        selectedIcon = Icons.Rounded.AutoStories,
        unselectedIcon = Icons.Outlined.AutoStories,
    ),
    GAMES(
        route = "tab_games",
        label = "游戏",
        selectedIcon = Icons.Rounded.SportsEsports,
        unselectedIcon = Icons.Outlined.SportsEsports,
    ),
    MAP(
        route = "tab_map",
        label = "位置",
        selectedIcon = Icons.Rounded.Explore,
        unselectedIcon = Icons.Outlined.Explore,
    ),
    SETTINGS(
        route = "tab_settings",
        label = "设置",
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
    );

    companion object {
        /** Minimal 3-Tab Pure Companion layout (`陪伴 · 一起 · 设置`) when both Map & Games are off. */
        val MINIMAL_TABS: List<MainTab> = listOf(HOME, TOGETHER, SETTINGS)

        /** Golden 4-Tab Pure Companion + Games layout (`陪伴 · 一起 · 游戏 · 设置`, ~80.5dp+ spacious slots). */
        val PURE_COMPANION_TABS: List<MainTab> = listOf(HOME, TOGETHER, GAMES, SETTINGS)

        /** 4-Tab Map-only layout (`陪伴 · 一起 · 位置 · 设置`) when Map is active and Games are hidden. */
        val MAP_NO_GAMES_TABS: List<MainTab> = listOf(HOME, TOGETHER, MAP, SETTINGS)

        /** Balanced 5-Tab Full layout (`陪伴 · 一起 · 游戏 · 位置 · 设置`): 5 orthogonal top-level hubs. */
        val FULL_MAP_TABS: List<MainTab> = listOf(HOME, TOGETHER, GAMES, MAP, SETTINGS)

        fun tabsForMapMode(
            mapEnabled: Boolean,
            gamesEnabled: Boolean = true,
        ): List<MainTab> = when {
            mapEnabled && gamesEnabled -> FULL_MAP_TABS
            mapEnabled -> MAP_NO_GAMES_TABS
            gamesEnabled -> PURE_COMPANION_TABS
            else -> MINIMAL_TABS
        }
    }
}

/**
 * Pure JVM-testable geometry and GPU translation metrics for [FloatingNavIsland].
 */
@Immutable
data class FloatingNavIslandMetrics(
    val outerHorizontalPaddingDp: Float,
    val innerHorizontalPaddingDp: Float,
    val slotWidthDp: Float,
) {
    companion object {
        val verticalPadding = 10.dp
        val railWidth = 72.dp

        fun useMapRail(widthDp: Int, heightDp: Int): Boolean =
            widthDp >= 480 && heightDp in 1..479 && widthDp > heightDp

        fun height(fontScale: Float) = if (fontScale > 1.45f) 76.dp else 64.dp

        fun bottomClearance(fontScale: Float) = height(fontScale) + verticalPadding * 2


        /**
         * Computes responsive horizontal paddings and per-tab slot width ensuring comfortable
         * ~80.5dp+ slots in 4-Tab mode on compact 360dp screens and clean zero-clipping 5-Tab slots.
         */
        fun compute(screenWidthDp: Float, tabCount: Int): FloatingNavIslandMetrics {
            val safeCount = tabCount.coerceAtLeast(1)
            val outerPadding = if (safeCount <= 4) 14f else 12f
            val innerPadding = 5f
            val trackWidth = (screenWidthDp - outerPadding * 2f - innerPadding * 2f).coerceAtLeast(0f)
            return FloatingNavIslandMetrics(
                outerHorizontalPaddingDp = outerPadding,
                innerHorizontalPaddingDp = innerPadding,
                slotWidthDp = trackWidth / safeCount,
            )
        }

        /**
         * Computes zero-relayout GPU `translationX` pixel offset for the active pill capsule.
         */
        fun computeIndicatorTranslationXPx(
            animatedIndex: Float,
            slotWidthPx: Float,
            isRtl: Boolean = false,
        ): Float {
            val direction = if (isRtl) -1f else 1f
            return direction * animatedIndex * slotWidthPx
        }
    }
}

/**
 * Responsive 4-Tab Golden / 5-Tab floating frosted pill bottom bar with:
 * - Pure GPU `graphicsLayer { translationX }` spring-animated sliding capsule (0 relayouts/frame)
 * - Tactile press micro-scale feedback via `graphicsLayer` + `HapticEmotion.TAB_TICK`
 * - Android 12+ hardware GPU frosted glass backdrop + luminous curved top specular rim
 */
@Composable
fun FloatingNavIsland(
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    onHaptic: (HapticEmotion) -> Unit,
    modifier: Modifier = Modifier,
    tabs: List<MainTab> = MainTab.FULL_MAP_TABS,
    enableBackdropBlur: Boolean = true,
    useRail: Boolean = false,
) {
    val activeTabs = remember(tabs) { tabs.ifEmpty { MainTab.PURE_COMPANION_TABS } }
    if (useRail) {
        MapNavigationRail(selectedTab, activeTabs, onSelectTab, onHaptic, modifier)
        return
    }
    val colors = BotanicalTheme.colors
    val frostedDepth = BotanicalTheme.frostedDepth
    val selectedIndex = activeTabs.indexOf(selectedTab).coerceIn(0, activeTabs.lastIndex)
    val islandCornerRadius = BotanicalRadius.NavIslandOuter
    val islandShape = BotanicalRadius.NavIslandOuterShape
    val outerHorizontalPadding = if (activeTabs.size <= 4) 14.dp else 12.dp
    val innerHorizontalPadding = 5.dp
    val islandHeight = FloatingNavIslandMetrics.height(LocalDensity.current.fontScale)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // Read animated index exclusively inside graphicsLayer { ... } for zero layout invalidations.
    val animatedIndexState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = BotanicalMotion.spatialDefault(),
        label = "nav_capsule_gpu_index",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawWithCache {
                val base = colors.background
                val fade = androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to base.copy(alpha = 0f),
                    0.35f to base.copy(alpha = 0.93f),
                    1f to base,
                    endY = 66.dp.toPx(),
                )
                onDrawBehind { drawRect(fade) }
            }
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = outerHorizontalPadding, vertical = FloatingNavIslandMetrics.verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = if (activeTabs.size <= 3) 336.dp else 480.dp)
                .height(islandHeight)
                .botanicalFrostedGlassBackdrop(
                    cornerRadius = islandCornerRadius,
                    frostedDepth = frostedDepth,
                    isDark = colors.isDark,
                    specularTint = colors.specularRimTop,
                    isFloatingIsland = true,
                    enabled = enableBackdropBlur,
                )
                .botanicalSpecularTopRim(
                    cornerRadius = islandCornerRadius,
                    rimColor = colors.specularRimTop,
                    enabled = true,
                    isDark = colors.isDark,
                    frostedDepth = frostedDepth,
                ),
            shape = islandShape,
            color = colors.navIslandBackground,
            border = BorderStroke(1.dp, colors.hairlineRim),
            tonalElevation = 0.dp,
            shadowElevation = if (colors.isDark) 10.dp else 5.dp,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .botanicalGlassSheen(
                        cornerRadius = islandCornerRadius,
                        frostedDepth = frostedDepth,
                        isDark = colors.isDark,
                        specularTint = colors.specularRimTop,
                        isFloatingIsland = true,
                        enabled = enableBackdropBlur,
                    )
                    .padding(horizontal = innerHorizontalPadding, vertical = 6.dp),
            ) {
                val tabWidth = maxWidth / activeTabs.size

                // Zero-relayout GPU-translated sliding botanical pill capsule
                Box(
                    modifier = Modifier
                        .width(tabWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = FloatingNavIslandMetrics.computeIndicatorTranslationXPx(
                                animatedIndex = animatedIndexState.value,
                                slotWidthPx = size.width,
                                isRtl = isRtl,
                            )
                        }
                        .clip(BotanicalRadius.NavIslandInnerShape)
                        .background(colors.navIndicator)
                        .botanicalSpecularTopRim(
                            cornerRadius = BotanicalRadius.NavIslandInner,
                            rimColor = colors.specularRimTop,
                            enabled = true,
                            isDark = colors.isDark,
                            frostedDepth = frostedDepth,
                            strokeWidth = 0.75.dp,
                        ),
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    activeTabs.forEach { tab ->
                        val isSelected = tab == selectedTab
                        val contentColor by animateColorAsState(
                            targetValue = if (isSelected) colors.accentPrimary else colors.textSecondary,
                            animationSpec = BotanicalMotion.effectsDefault(),
                            label = "nav_item_color",
                        )
                        val interactionSource = remember(tab) { MutableInteractionSource() }
                        val isPressed by interactionSource.collectIsPressedAsState()
                        val pressScaleState = animateFloatAsState(
                            targetValue = if (isPressed) 0.93f else 1f,
                            animationSpec = BotanicalMotion.spatialFast(),
                            label = "nav_item_press_scale",
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    val s = pressScaleState.value
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(BotanicalRadius.NavIslandInnerShape)
                                .semantics { selected = isSelected }
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = {
                                        if (!isSelected) {
                                            onHaptic(HapticEmotion.TAB_TICK)
                                            onSelectTab(tab)
                                        }
                                    },
                                )
                                .padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = contentColor,
                                modifier = Modifier.size(21.dp),
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = contentColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Keep the map's vertical space available in a short landscape window. */
@Composable
private fun MapNavigationRail(
    selectedTab: MainTab,
    tabs: List<MainTab>,
    onSelectTab: (MainTab) -> Unit,
    onHaptic: (HapticEmotion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val railInsets = WindowInsets.systemBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)
    Surface(
        modifier = modifier
            .windowInsetsPadding(railInsets)
            .width(FloatingNavIslandMetrics.railWidth)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        shape = BotanicalRadius.NavIslandOuterShape,
        color = colors.navIslandBackground,
        border = BorderStroke(1.dp, colors.hairlineRim),
        tonalElevation = 0.dp,
        shadowElevation = if (colors.isDark) 10.dp else 5.dp,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .selectableGroup()
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (tab in tabs) {
                val active = tab == selectedTab
                val tint by animateColorAsState(
                    targetValue = if (active) colors.accentPrimary else colors.textSecondary,
                    animationSpec = BotanicalMotion.effectsDefault(),
                    label = "map_rail_tint",
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(BotanicalRadius.NavIslandInnerShape)
                        .background(if (active) colors.navIndicator else androidx.compose.ui.graphics.Color.Transparent)
                        .selectable(selected = active, role = Role.Tab) {
                            if (!active) {
                                onHaptic(HapticEmotion.TAB_TICK)
                                onSelectTab(tab)
                            }
                        }
                        .padding(horizontal = 2.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (active) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(21.dp),
                    )
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = tint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
