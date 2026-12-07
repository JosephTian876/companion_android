package com.companion.space.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Single authoritative rounded-corner design token scale for Companion Space.
 *
 * Built on a strict 4dp harmonic progression (`8 / 12 / 16 / 20 / 24 dp`) plus [CircleShape]
 * for capsules and pills, preserving optical concentric nesting across cards, sheets, dialogs,
 * floating chrome, and Jetpack Glance desktop widgets:
 * - `Panel (16dp) - 4dp inset = SubCard (12dp)` (`CompanionSegmentedBar` track and thumb)
 * - `GlassCard (20dp) - 8dp inset = SubCard (12dp)` (nested rows/cards inside `GlassCard`)
 * - `Stage (24dp) - 12dp padding = SubCard (12dp)` (Glance desktop widgets and modal inner tiles)
 * - `NavIslandOuter (30dp) - 8dp inset = NavIslandInner (22dp)` (`FloatingNavIsland` capsule)
 */
object BotanicalRadius {
    /** Extra-small radius (8dp) for compact controls, inputs, small tags, and compact badges. */
    val Control: Dp = 8.dp

    /** Small radius (12dp) for nested sub-cards, list rows, chat bubbles, and segmented thumbs. */
    val SubCard: Dp = 12.dp

    /** Medium radius (16dp) for standard panels, section cards, and segmented tracks. */
    val Panel: Dp = 16.dp

    /** Large radius (20dp) for flagship `GlassCard` containers and featured cards. */
    val GlassCard: Dp = 20.dp

    /** Extra-large radius (24dp) for primary dialogs, bottom-sheet top corners, and Glance widgets. */
    val Stage: Dp = 24.dp

    /** Floating bottom navigation island outer capsule radius (paired with [NavIslandInner]). */
    val NavIslandOuter: Dp = 30.dp

    /** Concentric active-tab capsule radius inside [NavIslandOuter] (`30dp - 8dp = 22dp`). */
    val NavIslandInner: Dp = 22.dp

    /** Pre-allocated singleton shapes backing [BotanicalShapes] and non-composable defaults. */
    val ControlShape: RoundedCornerShape = RoundedCornerShape(Control)
    val SubCardShape: RoundedCornerShape = RoundedCornerShape(SubCard)
    val PanelShape: RoundedCornerShape = RoundedCornerShape(Panel)
    val GlassCardShape: RoundedCornerShape = RoundedCornerShape(GlassCard)
    val StageShape: RoundedCornerShape = RoundedCornerShape(Stage)

    /** Top-rounded sheet shape (`24dp` top corners, `0dp` bottom) for modal bottom sheets. */
    val TopSheetShape: RoundedCornerShape = RoundedCornerShape(topStart = Stage, topEnd = Stage)

    /** Leading-edge rounded shape (`24dp` start corners) for trailing side drawers. */
    val SideSheetStartShape: RoundedCornerShape = RoundedCornerShape(topStart = Stage, bottomStart = Stage)

    /** Floating navigation island outer and concentric inner capsule shapes. */
    val NavIslandOuterShape: RoundedCornerShape = RoundedCornerShape(NavIslandOuter)
    val NavIslandInnerShape: RoundedCornerShape = RoundedCornerShape(NavIslandInner)

    /** Full capsule / pill shape shared across chips, pills, and circular badges. */
    val PillShape: RoundedCornerShape = CircleShape
}
