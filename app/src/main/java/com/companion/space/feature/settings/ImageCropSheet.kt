package com.companion.space.feature.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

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
@Composable
fun ImageCropSheet(
    target: LocalMediaCropTarget,
    currentPath: String,
    onSaved: (String) -> Unit,
    onCleared: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var loadedBitmap by remember(currentPath) {
        mutableStateOf(
            currentPath.takeIf { it.isNotBlank() }?.let { path ->
                runCatching {
                    val f = File(path)
                    if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                }.getOrNull()
            },
        )
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var isSaving by remember { mutableStateOf(false) }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { decodeSampledBitmap(context, uri, 1600) }
                if (bmp != null) {
                    loadedBitmap = bmp
                    zoom = 1f
                    offset = Offset.Zero
                }
            }
        }
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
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
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            // Interactive preview frame (circular for avatar, 9:14 portrait for wallpaper)
            val previewShape = if (target.isCircular) CircleShape else RoundedCornerShape(20.dp)
            Box(
                modifier = if (target.isCircular) {
                    Modifier.size(220.dp)
                } else {
                    Modifier
                        .height(260.dp)
                        .aspectRatio(9f / 16f)
                }
                    .clip(previewShape)
                    .background(colors.surfaceElevated)
                    .border(2.dp, colors.accentPrimary, previewShape)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            zoom = (zoom * gestureZoom).coerceIn(1f, 3.5f)
                            offset = Offset(
                                x = (offset.x + pan.x).coerceIn(-360f, 360f),
                                y = (offset.y + pan.y).coerceIn(-360f, 360f),
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val bmp = loadedBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "裁剪预览",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoom,
                                scaleY = zoom,
                                translationX = offset.x,
                                translationY = offset.y,
                            ),
                    )
                } else {
                    Text(
                        text = "点击下方从相册选图",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            if (loadedBitmap != null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "缩放比例：${String.format(java.util.Locale.US, "%.1f×", zoom)}（可双指拖动微调位置）",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    Slider(
                        value = zoom,
                        onValueChange = { zoom = it },
                        valueRange = 1f..3.5f,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        pickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.accentBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("选择照片", maxLines = 1, softWrap = false)
                }

                if (currentPath.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            runCatching { File(currentPath).delete() }
                            onCleared()
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.coralAlertBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.coralAlert),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("恢复默认", maxLines = 1, softWrap = false)
                    }
                }
            }

            Button(
                onClick = {
                    val bmp = loadedBitmap ?: return@Button
                    if (isSaving) return@Button
                    isSaving = true
                    scope.launch {
                        val savedPath = withContext(Dispatchers.IO) {
                            renderAndSaveCropped(
                                context = context,
                                source = bmp,
                                target = target,
                                zoom = zoom,
                                panX = offset.x,
                                panY = offset.y,
                            )
                        }
                        isSaving = false
                        if (!savedPath.isNullOrBlank()) {
                            onSaved(savedPath)
                        }
                    }
                },
                enabled = loadedBitmap != null && !isSaving,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isSaving) "正在保存…" else "保存裁剪效果", maxLines = 1, softWrap = false)
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

private fun decodeSampledBitmap(context: Context, uri: Uri, maxEdge: Int): Bitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    val longest = max(opts.outWidth, opts.outHeight).coerceAtLeast(1)
    var sample = 1
    while (longest / sample > maxEdge * 2) sample *= 2
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
}.getOrNull()

private fun renderAndSaveCropped(
    context: Context,
    source: Bitmap,
    target: LocalMediaCropTarget,
    zoom: Float,
    panX: Float,
    panY: Float,
): String? = runCatching {
    val outW = target.outputWidth
    val outH = target.outputHeight
    val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(outBmp)

    val baseScale = max(outW.toFloat() / source.width.toFloat(), outH.toFloat() / source.height.toFloat())
    val finalScale = baseScale * zoom.coerceIn(1f, 3.5f)
    val matrix = Matrix().apply {
        postTranslate(-source.width / 2f, -source.height / 2f)
        postScale(finalScale, finalScale)
        val previewRef = min(outW, outH) / 220f
        postTranslate(outW / 2f + panX * previewRef, outH / 2f + panY * previewRef)
    }
    canvas.drawBitmap(source, matrix, null)

    val dir = File(context.filesDir, "custom_media").apply { mkdirs() }
    val outFile = File(dir, target.fileName)
    FileOutputStream(outFile).use { fos ->
        if (target.isCircular) {
            outBmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
        } else {
            outBmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
        }
    }
    outBmp.recycle()
    outFile.absolutePath
}.getOrNull()
