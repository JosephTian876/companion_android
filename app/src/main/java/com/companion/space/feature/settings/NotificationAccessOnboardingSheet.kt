package com.companion.space.feature.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.companion.space.core.activity.NowPlayingListenerService
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import androidx.compose.foundation.shape.CircleShape

/**
 * Pure intent builders for Android 13–16 sideloaded Restricted Settings onboarding.
 */
object NotificationAccessIntentHelper {

    fun buildNotificationListenerSettingsIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cn = ComponentName(context, NowPlayingListenerService::class.java)
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, cn.flattenToString())
            }
            if (detail.resolveActivity(context.packageManager) != null) {
                return detail
            }
        }
        return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }

    fun buildAppDetailsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
}

/**
 * Android 13–16 Sideloaded APK "受限设置" 3-Step Guided Onboarding Bottom Sheet.
 * Automatically re-checks Notification Access on `ON_RESUME` and flips the top badge green while
 * calling `NowPlayingListenerService.requestRebindSafely(context)`.
 */
@Composable
fun NotificationAccessOnboardingSheet(
    enabled: Boolean,
    onPermissionVerified: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val connected by NowPlayingListenerService.listenerConnected.collectAsStateWithLifecycle()
    var isGranted by remember {
        mutableStateOf(NowPlayingListenerService.isNotificationAccessGranted(context))
    }

    DisposableEffect(lifecycleOwner, enabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowGranted = NowPlayingListenerService.isNotificationAccessGranted(context)
                isGranted = nowGranted
                if (nowGranted) {
                    if (enabled && !connected) NowPlayingListenerService.requestRebindSafely(context)
                    onPermissionVerified()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "开启通知使用权（三步引导）",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Android 13–16 直接安装的应用需先解除一次「受限设置」",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            // Live Auto-Detect Status Banner
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colors.accentSoft,
                border = BorderStroke(1.dp, if (isGranted) colors.success else colors.accentBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (isGranted) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = if (isGranted) colors.success else colors.accentPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isGranted && connected -> "通知服务已连接"
                                isGranted -> "通知使用权已授予"
                                else -> "等待授权 · 返回本页将自动检测"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isGranted) colors.success else colors.textPrimary,
                        )
                        Text(
                            text = if (isGranted) {
                                when {
                                    !enabled -> "共享已关闭，可在设置中选择需要的类别"
                                    connected -> "仅处理已选择的项目"
                                    else -> "尚未连接，请稍后检查服务状态"
                                }
                            } else {
                                "若下方步骤 1 开关灰显不可点，请按顺序点一次步骤 1，再进步骤 2 解除限制"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            // Step 1
            OnboardingStepCard(
                stepNumber = "步骤 1",
                title = "先轻触一次通知使用权开关",
                description = "前往系统「通知使用权」找到「陪伴空间」。若开关呈灰色，轻点一次让系统弹出「受限设置」提示（部分机型需先触发一次才会在应用详情中显示解除入口）。",
                actionLabel = "前往通知使用权",
                isPrimary = !isGranted,
                onAction = {
                    val intent = NotificationAccessIntentHelper.buildNotificationListenerSettingsIntent(context)
                    runCatching { context.startActivity(intent) }
                        .onFailure {
                            runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        }
                },
            )

            // Step 2
            OnboardingStepCard(
                stepNumber = "步骤 2",
                title = "在应用详情里允许「受限设置」",
                description = "打开本应用详情页，点右上角「⋮」菜单选择「允许受限设置」（Android 15+ 部分系统也可向下滑动找到该开关），通过锁屏密码或指纹确认即可。",
                actionLabel = "去应用详情解除受限",
                isPrimary = false,
                onAction = {
                    runCatching {
                        context.startActivity(NotificationAccessIntentHelper.buildAppDetailsIntent(context))
                    }
                },
            )

            // Step 3
            OnboardingStepCard(
                stepNumber = "步骤 3",
                title = "返回开启开关并自动亮绿",
                description = "再次进入「通知使用权」打开「陪伴空间」的开关，返回本页后上方状态栏会自动变为绿色「已就绪」。",
                actionLabel = if (isGranted) "已完成，关闭引导" else "返回开启开关",
                isPrimary = isGranted,
                onAction = {
                    if (isGranted) {
                        onDismiss()
                    } else {
                        val intent = NotificationAccessIntentHelper.buildNotificationListenerSettingsIntent(context)
                        runCatching { context.startActivity(intent) }
                            .onFailure {
                                runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                            }
                    }
                },
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun OnboardingStepCard(
    stepNumber: String,
    title: String,
    description: String,
    actionLabel: String,
    isPrimary: Boolean,
    onAction: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = colors.accentSoft,
                border = BorderStroke(1.dp, colors.accentBorder),
            ) {
                Text(
                    text = stepNumber,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        if (isPrimary) {
            Button(
                onClick = onAction,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(actionLabel, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
            }
        } else {
            OutlinedButton(
                onClick = onAction,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, colors.accentBorder),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = if (stepNumber.contains("2")) Icons.Rounded.Security else Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                )
            }
        }
    }
}
