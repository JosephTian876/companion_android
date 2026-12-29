package com.companion.space.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable

enum class LocalMediaCropTarget(
    val title: String,
    val subtitle: String,
    val fileName: String,
    val isCircular: Boolean,
    val outputWidth: Int,
    val outputHeight: Int,
) {
    AVATAR(
        title = "自定义伙伴头像",
        subtitle = "仅保存在本机，裁剪为 512×512 圆形头像；清空后恢复同步电脑端头像",
        fileName = "custom_avatar.png",
        isCircular = true,
        outputWidth = 512,
        outputHeight = 512,
    ),
    DAY_WALLPAPER(
        title = "浅色日间背景壁纸",
        subtitle = "仅保存在本机，浅色模式下柔和展示并自动添加文字护眼遮罩",
        fileName = "wallpaper_day.jpg",
        isCircular = false,
        outputWidth = 1080,
        outputHeight = 1920,
    ),
    NIGHT_WALLPAPER(
        title = "深色夜间背景壁纸",
        subtitle = "仅保存在本机，暗夜模式下展示并自动叠加柔和暗幕确保可读性",
        fileName = "wallpaper_night.jpg",
        isCircular = false,
        outputWidth = 1080,
        outputHeight = 1920,
    ),
}

/**
 * Interactive full-screen photo picker & cropper for Companion Avatar (512×512 circular)
 * and Day / Night Custom Background Wallpapers (saved strictly locally under `filesDir/custom_media/`).
 */
@Composable
internal fun ImageCropSheet(
    target: LocalMediaCropTarget,
    currentPath: String,
    onCommit: suspend (String, CropFrame?) -> String?,
    onDismiss: () -> Unit,
) {
    val expected = rememberSaveable(target) { currentPath }
    val mode = if (target.isCircular) {
        CropDialogMode.CIRCULAR_AVATAR
    } else {
        CropDialogMode.PORTRAIT_WALLPAPER
    }
    FullScreenImageCropDialog(
        title = target.title,
        subtitle = target.subtitle,
        mode = mode,
        initialFilePath = expected,
        allowReset = expected.isNotBlank(),
        confirmLabel = "保存裁剪效果",
        onConfirmFrame = { frame -> onCommit(expected, frame) },
        onReset = if (expected.isNotBlank()) {
            { onCommit(expected, null) }
        } else {
            null
        },
        onDismiss = onDismiss,
    )
}
