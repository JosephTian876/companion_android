package com.companion.space.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.botanicalSpecularTopRim

/**
 * Shared design tokens for [CompanionBottomSheet].
 */
object CompanionBottomSheetDefaults {
    val TopCornerRadius = 28.dp
    val DragHandleWidth = 40.dp
    val DragHandleHeight = 4.5.dp
    val SheetShape = RoundedCornerShape(topStart = TopCornerRadius, topEnd = TopCornerRadius)
}

/**
 * Unified Botanical green drag handle pill rendered at the top of [CompanionBottomSheet].
 */
@Composable
fun CompanionBottomSheetDragHandle(
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 10.dp)
            .semantics { contentDescription = "向下滑动关闭面板" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(CompanionBottomSheetDefaults.DragHandleWidth)
                .height(CompanionBottomSheetDefaults.DragHandleHeight)
                .clip(CircleShape)
                .background(colors.accentPrimary.copy(alpha = if (colors.isDark) 0.56f else 0.44f)),
        )
    }
}

/**
 * Unified flagship Botanical modal bottom sheet for Companion Space.
 *
 * Guarantees consistent 28dp warm top corners, botanical accent drag handle, soft mist scrim,
 * opaque legible sheet fill, top specular highlight rim, and zero-double-inset handling of
 * `imePadding()`, `navigationBarsPadding()`, and horizontal `displayCutout` safe insets so
 * soft keyboards and side camera cutouts never obscure text inputs or action buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompanionBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BotanicalTheme.colors
    val frostedDepth = BotanicalTheme.frostedDepth
    val containerColor = colors.frostedCardStrong.copy(alpha = 1f)
    val scrimColor = if (colors.isDark) {
        Color.Black.copy(alpha = 0.62f)
    } else {
        colors.textPrimary.copy(alpha = 0.34f)
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        modifier = modifier.botanicalSpecularTopRim(
            cornerRadius = CompanionBottomSheetDefaults.TopCornerRadius,
            rimColor = colors.specularRimTop,
            enabled = true,
            isDark = colors.isDark,
            frostedDepth = frostedDepth,
        ),
        shape = CompanionBottomSheetDefaults.SheetShape,
        containerColor = containerColor,
        contentColor = colors.textPrimary,
        tonalElevation = 0.dp,
        scrimColor = scrimColor,
        dragHandle = { CompanionBottomSheetDragHandle() },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .navigationBarsPadding()
                .imePadding(),
            content = content,
        )
    }
}
