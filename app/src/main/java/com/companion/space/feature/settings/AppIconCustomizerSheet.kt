package com.companion.space.feature.settings

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.ShortcutPermissionGuide
import com.companion.space.core.icon.ShortcutPermissionHelper
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Dual-mode App Icon Customizer Sheet:
 * - Part A: 9 curated adaptive launcher icons (`<activity-alias>` switcher in a crisp 3x3 grid)
 * - Part B: 1-click live companion avatar shortcut + custom gallery photo desktop icon (`ShortcutManagerCompat.requestPinShortcut`)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppIconCustomizerSheet(
    onDismiss: () -> Unit,
    viewModel: AppIconViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var iconLabel by rememberSaveable { mutableStateOf(AppIconManager.DEFAULT_APP_LABEL) }
    var lastGallerySourceUri by remember { mutableStateOf<Uri?>(null) }
    var cropGalleryUri by remember { mutableStateOf<Uri?>(null) }
    var cropPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.onHostPaused()
                Lifecycle.Event.ON_RESUME -> viewModel.onHostResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    @Composable
    fun IconFeedback() {
        state.feedbackMessage?.let { msg ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (state.isFeedbackError) colors.coralAlertSoft else colors.accentSoft,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (state.isFeedbackError) colors.coralAlertBorder else colors.accentBorder,
                ),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
    }

    val close = {
        viewModel.clearPreview()
        onDismiss()
    }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        AppIconManager.endExternalActivityFlow()
        if (uri != null) {
            lastGallerySourceUri = uri
            cropPreviewBitmap = null
            cropGalleryUri = uri
        }
    }

    CompanionBottomSheet(
        onDismissRequest = close,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "更换应用图标",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "支持切换 ${AppIconPreset.entries.size} 款系统桌面图标，或用相册照片与伙伴头像定制专属图标",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = close) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            // Presets
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "精选系统图标（${AppIconPreset.entries.size} 款）",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val cellWidth = 86.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val columns = ((maxWidth + 10.dp) / (cellWidth + 10.dp)).toInt().coerceIn(1, 3)
                    Column(
                        modifier = Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AppIconPreset.entries.chunked(columns).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                row.forEach { preset ->
                                    IconPresetTile(
                                        preset = preset,
                                        selected = preset == state.activePreset,
                                        pending = preset == state.pendingPreset,
                                        enabled = !state.isSaving,
                                        onClick = { viewModel.selectPreset(preset) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                if (state.feedbackForPreset) IconFeedback()
                Text(
                    text = if (state.customNotification) {
                        "通知正在使用自选头像。选择任意系统图标可让通知重新跟随预设；切回桌面后图标将自动无感生效。"
                    } else {
                        "为防止系统强退，切换桌面图标将在切回桌面后自动无感生效；通知头像会立即同步更新。"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textTertiary,
                )
            }

            HorizontalDivider(color = colors.hairlineRim)

            // Part B: 1-Click Live Companion Avatar + Custom Gallery Photo Desktop Icon
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "一键伙伴头像 / 自定义桌面图标",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )

                // Prominent 1-Click Companion Avatar Pin Card
                Surface(
                    onClick = { viewModel.pinCompanionAvatarDirectly() },
                    enabled = state.isPinSupported && state.hasSyncedCompanionAvatar && !state.isPinningCompanionAvatar,
                    shape = MaterialTheme.shapes.medium,
                    color = colors.accentSoft,
                    border = BorderStroke(1.dp, colors.accentBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CompanionAvatar(
                            avatarUrl = state.companionAvatarUrl,
                            roleName = state.companionDisplayName,
                            isPaired = state.hasSyncedCompanionAvatar,
                            shape = MaterialTheme.shapes.small,
                            borderWidth = 1.5.dp,
                            fallbackIconSize = 20.dp,
                            initialStyle = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.size(44.dp),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = AppIconManager.formatCompanionAvatarShortcutButtonLabel(state.companionDisplayName),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                            Text(
                                text = if (!state.isPinSupported) {
                                    "当前桌面不支持添加快捷方式，仍可设置通知头像。"
                                } else if (state.hasSyncedCompanionAvatar) {
                                    "满幅适配系统图标比例，直接添加到手机桌面"
                                } else {
                                    "完成配对并同步头像后即可一键创建专属桌面图标"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(colors.accentPrimary),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.isPinningCompanionAvatar) {
                                CircularProgressIndicator(
                                    color = colors.accentOnPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.AddToHomeScreen,
                                    contentDescription = null,
                                    tint = colors.accentOnPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Live Squircle Preview (displays the 72/108 desktop visible region 1:1)
                        val customBmp: Bitmap? = state.customPreviewBitmap
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .border(1.5.dp, colors.accentBorder, MaterialTheme.shapes.medium)
                                .then(
                                    if (customBmp != null && !state.isLoadingImage) {
                                        Modifier.clickable {
                                            val originalUri = lastGallerySourceUri
                                            if (originalUri != null) {
                                                cropPreviewBitmap = null
                                                cropGalleryUri = originalUri
                                            } else {
                                                cropGalleryUri = null
                                                cropPreviewBitmap = customBmp
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                state.isLoadingImage -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(colors.surface),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            color = colors.accentPrimary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }

                                customBmp != null -> {
                                    Image(
                                        bitmap = customBmp.asImageBitmap(),
                                        contentDescription = "自定义图标预览（点击可重新裁切）",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                val launcherScale = 1f / CropTransformMath.ADAPTIVE_ICON_SAFE_ZONE_RATIO
                                                scaleX = launcherScale
                                                scaleY = launcherScale
                                            },
                                    )
                                }

                                else -> {
                                    AppIconPresetArtwork(
                                        preset = state.activePreset,
                                        size = 72.dp,
                                        cornerRadius = BotanicalRadius.Panel,
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = AppIconManager.shortcutLabel(iconLabel),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                            if (customBmp != null && !state.isLoadingImage) {
                                TextButton(
                                    onClick = {
                                        val originalUri = lastGallerySourceUri
                                        if (originalUri != null) {
                                            cropPreviewBitmap = null
                                            cropGalleryUri = originalUri
                                        } else {
                                            cropGalleryUri = null
                                            cropPreviewBitmap = customBmp
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Icon(Icons.Rounded.Crop, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("缩放/拖动微调裁切", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            maxItemsInEachRow = if (maxWidth < 220.dp * LocalDensity.current.fontScale) 1 else 2,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    AppIconManager.beginExternalActivityFlow()
                                    runCatching {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    }.onFailure {
                                        AppIconManager.endExternalActivityFlow()
                                    }
                                },
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, colors.accentBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("选相册", style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = {
                                    lastGallerySourceUri = null
                                    viewModel.loadFromCompanionAvatar()
                                },
                                enabled = state.hasSyncedCompanionAvatar,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, colors.accentBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Rounded.Face, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("伙伴头像", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                if (!state.feedbackForPreset) IconFeedback()
                state.shortcutPermissionGuide?.let { guide ->
                    ShortcutPermissionGuideCard(
                        guide = guide,
                        onOpenSettings = {
                            AppIconManager.beginExternalActivityFlow()
                            if (!ShortcutPermissionHelper.openShortcutPermissionSettings(context, guide.romFamily)) {
                                AppIconManager.endExternalActivityFlow()
                            }
                        },
                        onDismiss = viewModel::dismissPermissionGuide,
                    )
                }
                OutlinedButton(
                    onClick = { viewModel.usePreviewForNotifications() },
                    enabled = state.customPreviewBitmap != null && !state.isLoadingImage && !state.isSaving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, colors.accentBorder),
                ) {
                    Text("用作通知头像")
                }
                if (state.isPinSupported) {
                    OutlinedTextField(
                        value = iconLabel,
                        onValueChange = { iconLabel = AppIconManager.limitLabel(it) },
                        label = { Text("自定义图标名称") },
                        placeholder = { Text("例如：陪伴空间，或伙伴的名字") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Button(
                        onClick = { viewModel.pinCustomIcon(iconLabel) },
                        enabled = state.customPreviewBitmap != null && !state.isLoadingImage && !state.isPinningCompanionAvatar,
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accentPrimary,
                            contentColor = colors.accentOnPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "添加到手机桌面",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }

                    Text(
                        text = "桌面快捷方式仅用于打开应用，添加后通知头像保持不变。",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textTertiary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }

    if (cropGalleryUri != null || cropPreviewBitmap != null) {
        FullScreenImageCropDialog(
            title = "裁切桌面应用图标",
            subtitle = "双指缩放、单指拖动构图；铺满外框导出 432×432 满幅自适应图标",
            mode = CropDialogMode.ADAPTIVE_APP_ICON,
            initialUri = cropGalleryUri,
            initialBitmap = cropPreviewBitmap,
            allowReset = false,
            confirmLabel = "使用裁切结果",
            onConfirmFrame = { frame ->
                val rendered = withContext(Dispatchers.IO) {
                    runCatching {
                        frame.renderBitmap(
                            AppIconManager.TARGET_ICON_SIZE_PX,
                            AppIconManager.TARGET_ICON_SIZE_PX,
                        )
                    }.getOrNull()
                }
                if (rendered == null) {
                    "裁切失败，请重新选择图片"
                } else {
                    viewModel.applyCroppedCustomPreview(rendered)
                    null
                }
            },
            onConfirmSourceUri = { committedUri ->
                lastGallerySourceUri = resolveGallerySourceUriAfterCrop(
                    previousUri = lastGallerySourceUri,
                    committedUri = committedUri,
                    confirmed = true,
                )
            },
            onDismiss = {
                cropGalleryUri = null
                cropPreviewBitmap = null
            },
        )
    }
}

internal fun resolveGallerySourceUriAfterCrop(
    previousUri: Uri?,
    committedUri: Uri?,
    confirmed: Boolean,
): Uri? = if (confirmed) committedUri else previousUri

@Composable
internal fun ShortcutPermissionGuideCard(
    guide: ShortcutPermissionGuide,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.warmLampSoft,
        border = BorderStroke(1.dp, colors.warmLamp.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = guide.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭权限引导",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = guide.message,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            Text(
                text = guide.steps,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onOpenSettings,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp),
                ) {
                    Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(guide.buttonLabel, style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = onDismiss,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Text("稍后再说", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun IconPresetTile(
    preset: AppIconPreset,
    selected: Boolean,
    pending: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) colors.accentSoft else colors.surfaceElevated)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.accentPrimary else colors.hairlineRim,
                shape = MaterialTheme.shapes.medium,
            )
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            AppIconPresetArtwork(
                preset = preset,
                size = 54.dp,
                cornerRadius = BotanicalRadius.SubCard,
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(colors.accentPrimary)
                        .border(1.5.dp, colors.frostedCard, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = colors.accentOnPrimary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = preset.title,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.accentPrimary else colors.textPrimary,
            )
            Text(
                text = if (pending) "切回桌面生效" else preset.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (pending) colors.accentPrimary else colors.textTertiary,
            )
        }
    }
}

/**
 * Pure Compose preview of any [AppIconPreset]'s adaptive artwork:
 * - Portrait/bitmap presets render their bundled high-resolution drawable cleanly cropped inside a squircle
 * - [AppIconPreset.STARLIGHT_GLOW] renders its twilight-to-dawn gradient + twin-star & leaf halo
 * - Classic botanical vector presets render their dual-leaf + warm star emblem
 */
@Composable
fun AppIconPresetArtwork(
    preset: AppIconPreset,
    size: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    val shape = RoundedCornerShape(cornerRadius)
    val drawableRes = preset.previewDrawableRes
    if (drawableRes != null) {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(Color(preset.bgColorHex))
                .border(1.dp, colors.hairlineRim, shape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(id = drawableRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    Canvas(
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(1.dp, colors.hairlineRim, shape),
    ) {
        val w = this.size.width
        val h = this.size.height
        val s = minOf(w, h) / 108f

        if (preset == AppIconPreset.STARLIGHT_GLOW) {
            // 1. Starry night-to-warm-dawn gradient backdrop
            drawRect(
                brush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF111936),
                        0.42f to Color(0xFF29254D),
                        0.72f to Color(0xFF6E4266),
                        1.0f to Color(0xFFE3A578),
                    ),
                    start = Offset(20f * s, 0f),
                    end = Offset(88f * s, 108f * s),
                ),
            )
            // Soft dawn radial warmth
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x55FFE4B8), Color.Transparent),
                    center = Offset(54f * s, 76f * s),
                    radius = 50f * s,
                ),
                radius = 50f * s,
                center = Offset(54f * s, 76f * s),
            )
            // Ambient upper-sky star motes
            drawCircle(color = Color(0xCCFFF4D8), radius = 1.6f * s, center = Offset(33f * s, 33.4f * s))
            drawCircle(color = Color(0xB8E4EEFF), radius = 1.3f * s, center = Offset(75f * s, 30f * s))
            drawCircle(color = Color(0x99FFE9C6), radius = 1.1f * s, center = Offset(28f * s, 48f * s))
            drawCircle(color = Color(0x99FFE9C6), radius = 1.2f * s, center = Offset(79f * s, 53f * s))

            // 2. Open celestial halo arc
            val arcDiameter = 50f * s
            drawArc(
                color = Color(0xFFF7DFAD),
                startAngle = -25f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = Offset(29f * s, 29f * s),
                size = Size(arcDiameter, arcDiameter),
                style = Stroke(width = 2.6f * s, cap = StrokeCap.Round),
            )

            // 3. Twin cradling botanical leaves
            val leftLeaf = Path().apply {
                moveTo(54f * s, 77f * s)
                cubicTo(45f * s, 76f * s, 37f * s, 70f * s, 34f * s, 62f * s)
                cubicTo(42f * s, 63f * s, 49f * s, 68f * s, 54f * s, 77f * s)
                close()
            }
            val rightLeaf = Path().apply {
                moveTo(54f * s, 77f * s)
                cubicTo(63f * s, 76f * s, 71f * s, 70f * s, 74f * s, 62f * s)
                cubicTo(66f * s, 63f * s, 59f * s, 68f * s, 54f * s, 77f * s)
                close()
            }
            drawPath(path = leftLeaf, color = Color(0xFF96DFB9))
            drawPath(path = rightLeaf, color = Color(0xFF7FD1A7))

            // 4. Primary warm curved star
            val primaryStar = Path().apply {
                moveTo(48f * s, 35.5f * s)
                quadraticTo(50.2f * s, 46.8f * s, 61.5f * s, 49f * s)
                quadraticTo(50.2f * s, 51.2f * s, 48f * s, 62.5f * s)
                quadraticTo(45.8f * s, 51.2f * s, 34.5f * s, 49f * s)
                quadraticTo(45.8f * s, 46.8f * s, 48f * s, 35.5f * s)
                close()
            }
            drawPath(
                path = primaryStar,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFFFFCF2), Color(0xFFF7D387)),
                    start = Offset(38f * s, 36f * s),
                    end = Offset(58f * s, 62f * s),
                ),
            )

            // 5. Secondary twin star nestled inside halo opening
            val twinStar = Path().apply {
                moveTo(66f * s, 30.8f * s)
                quadraticTo(67.3f * s, 36.7f * s, 73.2f * s, 38f * s)
                quadraticTo(67.3f * s, 39.3f * s, 66f * s, 45.2f * s)
                quadraticTo(64.7f * s, 39.3f * s, 58.8f * s, 38f * s)
                quadraticTo(64.7f * s, 36.7f * s, 66f * s, 30.8f * s)
                close()
            }
            drawPath(
                path = twinStar,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFE8FFF4), Color(0xFFF9E3AE)),
                    start = Offset(60f * s, 31f * s),
                    end = Offset(72f * s, 44f * s),
                ),
            )

            // 6. Delicate accent star mote
            val moteStar = Path().apply {
                moveTo(63.5f * s, 52.9f * s)
                quadraticTo(64.1f * s, 54.9f * s, 66.1f * s, 55.5f * s)
                quadraticTo(64.1f * s, 56.1f * s, 63.5f * s, 58.1f * s)
                quadraticTo(62.9f * s, 56.1f * s, 60.9f * s, 55.5f * s)
                quadraticTo(62.9f * s, 54.9f * s, 63.5f * s, 52.9f * s)
                close()
            }
            drawPath(path = moteStar, color = Color(0xFFFFF4D6))
            return@Canvas
        }

        // Background
        drawRect(color = Color(preset.bgColorHex))
        // Soft circular halo
        drawCircle(
            color = Color(preset.haloColorHex),
            radius = 42f * s,
            center = Offset(w / 2f, h / 2f),
        )
        // Dual botanical leaf
        val leafPath = Path().apply {
            moveTo(54f * s, 26f * s)
            cubicTo(38f * s, 34f * s, 30f * s, 48f * s, 34f * s, 64f * s)
            cubicTo(44f * s, 64f * s, 52f * s, 56f * s, 54f * s, 44f * s)
            cubicTo(56f * s, 56f * s, 64f * s, 64f * s, 74f * s, 64f * s)
            cubicTo(78f * s, 48f * s, 70f * s, 34f * s, 54f * s, 26f * s)
            close()
        }
        drawPath(path = leafPath, color = Color(preset.leafColorHex))

        // Four-point warm star
        val starPath = Path().apply {
            moveTo(54f * s, 58f * s)
            lineTo(57f * s, 66f * s)
            lineTo(65f * s, 69f * s)
            lineTo(57f * s, 72f * s)
            lineTo(54f * s, 80f * s)
            lineTo(51f * s, 72f * s)
            lineTo(43f * s, 69f * s)
            lineTo(51f * s, 66f * s)
            close()
        }
        drawPath(path = starPath, color = Color(preset.starColorHex))
    }
}
