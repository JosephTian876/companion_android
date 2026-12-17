package com.companion.space.feature.settings

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.companion.space.core.media.AppearanceImage
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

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
        subtitle = "仅保存在本机，裁剪为 512×512 圆形头像；清空后恢复同步服务端头像",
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
 * Interactive local photo picker & crop sheet for Companion Avatar (512×512 circular)
 * and Day / Night Custom Background Wallpapers (saved strictly locally under `filesDir/custom_media/`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImageCropSheet(
    target: LocalMediaCropTarget,
    currentPath: String,
    onCommit: suspend (String, CropFrame?) -> String?,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val expected = rememberSaveable(target) { currentPath }
    var choice by rememberSaveable(target) { mutableStateOf<Uri?>(null) }
    var loadedBitmap by remember(target) { mutableStateOf<Bitmap?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var zoom by rememberSaveable(target) { mutableFloatStateOf(1f) }
    val offsetSaver = Saver<Offset, FloatArray>(save = { floatArrayOf(it.x, it.y) }, restore = { Offset(it[0], it[1]) })
    var offset by rememberSaveable(target, stateSaver = offsetSaver) { mutableStateOf(Offset.Zero) }
    var isSaving by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(target, choice) {
        val uri = choice
        if (uri == null && expected.isBlank()) return@LaunchedEffect
        loading = true
        loadedBitmap = null
        val loaded = withContext(Dispatchers.IO) {
            if (uri == null) AppearanceImage.read(File(expected), 2048)
            else runCatching {
                context.contentResolver.openInputStream(uri)?.let { AppearanceImage.read(it, 2048) }
            }.getOrNull()
        }
        loadedBitmap = loaded
        loading = false
        error = if (loaded == null) "图片无法读取，请重新选择" else null
    }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null && !isSaving) {
            choice = uri
            zoom = 1f
            offset = Offset.Zero
            error = null
        }
    }

    fun commit(frame: CropFrame?) {
        if (isSaving || loading) return
        isSaving = true
        error = null
        scope.launch {
            try {
                error = onCommit(expected, frame)
                if (error == null) onDismiss()
            } finally {
                isSaving = false
            }
        }
    }

    val close = { if (!isSaving) onDismiss() }
    CompanionBottomSheet(
        onDismissRequest = close,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = target.title, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                    Text(text = target.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                IconButton(onClick = close, enabled = !isSaving) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            // Interactive preview frame (circular for avatar, 9:14 portrait for wallpaper)
            val previewShape = if (target.isCircular) CircleShape else MaterialTheme.shapes.large
            val previewSize = if (target.isCircular) Modifier.size(220.dp) else Modifier.height(260.dp).aspectRatio(9f / 16f)
            val source = loadedBitmap
            Box(
                modifier = previewSize
                    .onSizeChanged { viewport = it }
                    .clip(previewShape)
                    .background(colors.surfaceElevated)
                    .border(2.dp, colors.accentPrimary, previewShape)
                    .pointerInput(source, viewport, isSaving) {
                        if (source == null || isSaving) return@pointerInput
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            zoom = (zoom * gestureZoom).coerceIn(1f, 3.5f)
                            offset = CropFrame(source, zoom, offset + pan, viewport).boundedOffset()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (source != null) {
                    val bitmap = remember(source) { source.asImageBitmap() }
                    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "裁剪预览" }) {
                        val frame = CropFrame(source, zoom, offset, viewport)
                        val pan = frame.boundedOffset()
                        val scale = max(size.width / source.width, size.height / source.height) * zoom
                        val w = (source.width * scale).roundToInt()
                        val h = (source.height * scale).roundToInt()
                        drawImage(
                            image = bitmap,
                            dstOffset = IntOffset(
                                ((size.width - w) / 2 + pan.x).roundToInt(),
                                ((size.height - h) / 2 + pan.y).roundToInt(),
                            ),
                            dstSize = IntSize(w, h),
                        )
                    }
                } else {
                    Text(
                        text = if (loading) "正在读取图片…" else "从相册选择图片",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            if (source != null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "缩放比例：${String.format(java.util.Locale.US, "%.1f×", zoom)}（可双指拖动微调位置）",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    Slider(
                        value = zoom,
                        onValueChange = {
                        zoom = it
                        offset = CropFrame(source, zoom, offset, viewport).boundedOffset()
                    },
                    enabled = !isSaving,
                        valueRange = 1f..3.5f,
                    )
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    maxItemsInEachRow = if (maxWidth < 238.dp * LocalDensity.current.fontScale) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                pickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }.onFailure { error = "相册暂不可用，请稍后重试" }
                        },
                        enabled = !isSaving,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, colors.accentBorder),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("从相册选择")
                    }
                    if (expected.isNotBlank()) {
                        OutlinedButton(
                            onClick = { commit(null) },
                            enabled = !isSaving && !loading,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.coralAlertBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.coralAlert),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("恢复默认")
                        }
                    }
                }
            }
            error?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.coralAlert,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(
                onClick = { source?.let { commit(CropFrame(it, zoom, offset, viewport)) } },
                enabled = source != null && viewport.width > 0 && viewport.height > 0 && !isSaving && !loading,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isSaving) "正在保存…" else "保存裁剪效果")
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
