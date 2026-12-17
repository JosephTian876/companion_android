package com.companion.space.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.companion.space.BuildConfig
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.network.AboutMetadata
import com.companion.space.core.network.AppUpdateCheckResult
import com.companion.space.core.network.AppUpdateChecker
import com.companion.space.core.search.AboutFocusTarget
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

object AboutCopy {
    const val SCREEN_TITLE = "关于陪伴空间"
    const val HERO_SUBTITLE = "开源原生陪伴客户端，直连你自己的 AstrBot 陪伴生态，把细腻的日常陪伴装进口袋。"
    const val UPDATE_UP_TO_DATE = "当前已是最新版本"
    const val UPDATE_NO_RELEASE = "最近的发布记录中没有适用版本"
    const val UPDATE_NETWORK_ERROR = "暂时无法连接 GitHub，请检查网络或手动前往发布页查看"
    const val UPDATE_OPEN_RELEASES = "打开发布页"
    const val UPDATE_DOWNLOAD_CTA = "前往下载"
    const val COPY_SUCCESS = "已复制仓库链接到剪贴板"
    const val NO_BROWSER_NOTICE = "无法打开链接，可复制后在浏览器查看"

    fun formatVersionBadge(versionName: String, versionCode: Int): String =
        "v$versionName (Build $versionCode)"

    fun formatSettingsVersionSubtitle(versionName: String): String =
        "v${AppUpdateChecker.normalizedDisplayVersion(versionName)}"

    fun formatNewVersionTitle(latestVersion: String): String =
        "发现新版本 v${AppUpdateChecker.normalizedDisplayVersion(latestVersion)}"
}

sealed interface UpdateCheckUiState {
    data object Idle : UpdateCheckUiState
    data object Checking : UpdateCheckUiState
    data class Ready(val result: AppUpdateCheckResult) : UpdateCheckUiState
}

data class AboutUiState(
    val activeIconPreset: AppIconPreset = AppIconPreset.DEFAULT,
    val updateState: UpdateCheckUiState = UpdateCheckUiState.Idle,
)

@HiltViewModel
class AboutViewModel @Inject constructor(
    private val appUpdateChecker: AppUpdateChecker,
    private val appIconManager: AppIconManager,
    private val hapticEngine: HapticFeedbackEngine,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AboutUiState(
            activeIconPreset = runCatching { appIconManager.getCurrentPreset() }
                .getOrDefault(AppIconPreset.DEFAULT),
        ),
    )
    val uiState: StateFlow<AboutUiState> = _uiState.asStateFlow()

    fun checkForUpdates(currentVersionName: String = BuildConfig.VERSION_NAME) {
        if (_uiState.value.updateState is UpdateCheckUiState.Checking) return
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        _uiState.update { it.copy(updateState = UpdateCheckUiState.Checking) }
        viewModelScope.launch {
            val result = appUpdateChecker.checkLatestRelease(currentVersionName)
            when (result) {
                is AppUpdateCheckResult.UpdateAvailable -> hapticEngine.perform(HapticEmotion.MOMENT_SENT)
                is AppUpdateCheckResult.NetworkError -> hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                is AppUpdateCheckResult.UpToDate,
                is AppUpdateCheckResult.NoPublishedRelease,
                -> hapticEngine.perform(HapticEmotion.TAB_TICK)
            }
            _uiState.update { it.copy(updateState = UpdateCheckUiState.Ready(result)) }
        }
    }

    fun performCopyHaptic() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(
    onNavigateBack: () -> Unit,
    focusTargetSignal: Pair<Int, AboutFocusTarget>? = null,
    onConsumeFocusTarget: () -> Unit = {},
    viewModel: AboutViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()

    var pendingUrl by remember { mutableStateOf<String?>(null) }
    var copyFeedback by remember { mutableStateOf<String?>(null) }
    var isCopyFeedbackError by remember { mutableStateOf(false) }

    LaunchedEffect(focusTargetSignal) {
        val target = focusTargetSignal?.second ?: return@LaunchedEffect
        val index = when (target) {
            AboutFocusTarget.OVERVIEW -> 0
            AboutFocusTarget.CHECK_UPDATE -> 1
            AboutFocusTarget.OPEN_SOURCE_REPO -> 2
            AboutFocusTarget.LICENSES -> 4
        }
        runCatching { listState.animateScrollToItem(index) }
        onConsumeFocusTarget()
    }

    fun openExternalLink(url: String) {
        if (!openExternalHttpsUrl(context, url) && AppUpdateChecker.isSafeHttpsUrl(url)) {
            pendingUrl = url
        }
    }

    fun copyUrl(url: String): Boolean = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("陪伴空间", url))
    }.isSuccess

    pendingUrl?.let { url ->
        var failed by remember(url) { mutableStateOf(false) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingUrl = null },
            title = { Text(AboutCopy.NO_BROWSER_NOTICE) },
            text = { Text(if (failed) "复制失败，请重试\n$url" else url) },
            confirmButton = {
                TextButton(onClick = {
                    failed = !copyUrl(url)
                    if (!failed) {
                        viewModel.performCopyHaptic()
                        pendingUrl = null
                    }
                }) { Text("复制链接") }
            },
            dismissButton = { TextButton(onClick = { pendingUrl = null }) { Text("取消") } },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            )
            .statusBarsPadding(),
    ) {
        // Botanical Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.textPrimary,
                )
            }
            Text(
                text = AboutCopy.SCREEN_TITLE,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 6.dp,
                bottom = 32.dp + navBarBottom,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Hero App Identity Card
            item(key = "about_hero") {
                GlassCard(
                    containerColor = colors.frostedCardStrong,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.extraLarge)
                                .background(colors.accentSoft)
                                .border(1.dp, colors.accentBorder, MaterialTheme.shapes.extraLarge)
                                .padding(6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AppIconPresetArtwork(
                                preset = state.activeIconPreset,
                                size = 68.dp,
                                cornerRadius = BotanicalRadius.Panel,
                            )
                        }

                        Text(
                            text = AboutMetadata.APP_NAME,
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.textPrimary,
                            textAlign = TextAlign.Center,
                        )

                        Surface(
                            shape = CircleShape,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Text(
                                text = AboutCopy.formatVersionBadge(
                                    versionName = BuildConfig.VERSION_NAME,
                                    versionCode = BuildConfig.VERSION_CODE,
                                ),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            )
                        }

                        Text(
                            text = AboutCopy.HERO_SUBTITLE,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }

            // 2. Live Update Checker Card (GitHub Releases SemVer)
            item(key = "about_update") {
                UpdateCheckCard(
                    updateState = state.updateState,
                    onCheckUpdates = { viewModel.checkForUpdates(BuildConfig.VERSION_NAME) },
                    onOpenUrl = ::openExternalLink,
                )
            }

            // 3. Open-Source Repository Card (GitHub)
            item(key = "about_repo") {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(21.dp),
                            )
                            Text(
                                text = "开源仓库",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.hairlineRim),
                        ) {
                            Text(
                                text = "GitHub",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.hairlineRim),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = AboutMetadata.GITHUB_REPO_URL,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { openExternalLink(AboutMetadata.GITHUB_REPO_URL) },
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentPrimary,
                                contentColor = colors.accentOnPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "打开仓库",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                isCopyFeedbackError = !copyUrl(AboutMetadata.GITHUB_REPO_URL)
                                copyFeedback = if (isCopyFeedbackError) "未能复制，请重试" else AboutCopy.COPY_SUCCESS
                                if (!isCopyFeedbackError) viewModel.performCopyHaptic()
                            },
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, colors.accentBorder),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "复制链接",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    copyFeedback?.let { notice ->
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (isCopyFeedbackError) colors.coralAlertSoft else colors.accentSoft,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isCopyFeedbackError) colors.coralAlertBorder else colors.accentBorder,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = notice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isCopyFeedbackError) colors.coralAlert else colors.accentPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { copyFeedback = null },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                ) {
                                    Text("知道了", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Ecosystem Linkage Card
            item(key = "about_ecosystem") {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Hub,
                                contentDescription = null,
                                tint = colors.warmLamp,
                                modifier = Modifier.size(21.dp),
                            )
                            Text(
                                text = "生态联动信息",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = colors.accentSoft,
                            border = BorderStroke(1.dp, colors.accentBorder),
                        ) {
                            Text(
                                text = AboutMetadata.GATEWAY_PROTOCOL,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AboutMetadata.ECOSYSTEM_COMPONENTS.forEachIndexed { index, (name, description) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 7.dp)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentPrimary),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                    )
                                    Text(
                                        text = description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            if (index < AboutMetadata.ECOSYSTEM_COMPONENTS.lastIndex) {
                                HorizontalDivider(color = colors.hairlineRim)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.hairlineRim),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "小屋连接协议",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                            Text(
                                text = "${AboutMetadata.GATEWAY_PROTOCOL}（兼容 v1.0）",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                        }
                    }
                }
            }

            // 5. Open-Source License & Privacy Statement Card
            item(key = "about_license_privacy") {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(21.dp),
                            )
                            Text(
                                text = "开源协议与隐私声明",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = colors.warmLampSoft,
                            border = BorderStroke(1.dp, colors.warmLampBorder),
                        ) {
                            Text(
                                text = AboutMetadata.LICENSE_NAME,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.warmLamp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.hairlineRim),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "${AboutMetadata.LICENSE_NAME} 开源许可",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "客户端源代码遵循 MIT 协议完全开放，欢迎查阅代码、自由自编译与参与社区改进。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.hairlineRim),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "100% 自托管直连 · 零第三方遥测",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "所有日常陪伴互动、位置与媒体状态仅直连你自己的电脑服务，无任何第三方中转或统计追踪；检查更新仅在手动点击时匿名访问 GitHub 公开接口，不附带账号令牌或设备标识。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }

            // 6. Open-Source Components Acknowledgements Card
            item(key = "about_acknowledgements") {
                GlassCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = colors.warmLamp,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "开源组件致谢",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "感谢以下优秀开源组件对陪伴空间原生体验的支撑：",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AboutMetadata.OPEN_SOURCE_LIBRARIES.forEach { libName ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = colors.surfaceElevated,
                                border = BorderStroke(1.dp, colors.hairlineRim),
                            ) {
                                Text(
                                    text = libName,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateCheckCard(
    updateState: UpdateCheckUiState,
    onCheckUpdates: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val colors = BotanicalTheme.colors
    val emeraldContainer = if (colors.isDark) Color(0xFF1B3A2E) else Color(0xFFEAF2EC)
    val emeraldContent = if (colors.isDark) Color(0xFF7FD19E) else Color(0xFF246A4C)
    val emeraldBorder = if (colors.isDark) Color(0xFF2D5947) else Color(0xFFB9D8C6)

    GlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(21.dp),
                )
                Text(
                    text = "检查更新",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
            }
            Surface(
                shape = CircleShape,
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.hairlineRim),
            ) {
                Text(
                    text = "GitHub Releases",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when (updateState) {
            is UpdateCheckUiState.Idle -> {
                Text(
                    text = "点击匿名查询 GitHub 官方最新版本，不附带任何账号信息或追踪标识。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            is UpdateCheckUiState.Checking -> {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.hairlineRim),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            color = colors.accentPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "正在连接 GitHub 检查最新版本…",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            is UpdateCheckUiState.Ready -> {
                when (val result = updateState.result) {
                    is AppUpdateCheckResult.UpdateAvailable -> {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = colors.warmLampSoft,
                            border = BorderStroke(1.dp, colors.warmLampBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.NewReleases,
                                        contentDescription = null,
                                        tint = colors.warmLamp,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = AboutCopy.formatNewVersionTitle(result.latestVersion),
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                    )
                                }

                                Text(
                                    text = result.releaseNotesPreview,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )

                                Button(
                                    onClick = { onOpenUrl(result.downloadUrl) },
                                    shape = MaterialTheme.shapes.small,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.accentPrimary,
                                        contentColor = colors.accentOnPrimary,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(46.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (result.hasDirectApkAsset) AboutCopy.UPDATE_DOWNLOAD_CTA else "查看发布页",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }

                                if (result.hasDirectApkAsset && result.downloadUrl != result.releasePageUrl) {
                                    TextButton(
                                        onClick = { onOpenUrl(result.releasePageUrl) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.align(Alignment.End),
                                    ) {
                                        Text(
                                            text = "查看发布详情",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                            color = colors.accentPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is AppUpdateCheckResult.UpToDate -> {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = emeraldContainer,
                            border = BorderStroke(1.dp, emeraldBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = emeraldContent,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = AboutCopy.UPDATE_UP_TO_DATE,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = emeraldContent,
                                    )
                                    Text(
                                        text = "本机 v" + result.currentVersion + " · 已查到 v" + result.latestVersion,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }

                    is AppUpdateCheckResult.NoPublishedRelease -> {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = emeraldContainer,
                            border = BorderStroke(1.dp, emeraldBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = emeraldContent,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = AboutCopy.UPDATE_NO_RELEASE,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = emeraldContent,
                                )
                            }
                        }
                    }

                    is AppUpdateCheckResult.NetworkError -> {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = colors.coralAlertSoft,
                            border = BorderStroke(1.dp, colors.coralAlertBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudOff,
                                        contentDescription = null,
                                        tint = colors.coralAlert,
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(19.dp),
                                    )
                                    Text(
                                        text = AboutCopy.UPDATE_NETWORK_ERROR,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textPrimary,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onOpenUrl(result.releasesPageUrl) },
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(1.dp, colors.coralAlertBorder),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        tint = colors.coralAlert,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = AboutCopy.UPDATE_OPEN_RELEASES,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                        color = colors.coralAlert,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val isChecking = updateState is UpdateCheckUiState.Checking
        val hasPrimaryCtaInsideCard =
            updateState is UpdateCheckUiState.Ready && updateState.result is AppUpdateCheckResult.UpdateAvailable
        if (hasPrimaryCtaInsideCard) {
            OutlinedButton(
                onClick = onCheckUpdates,
                enabled = !isChecking,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, colors.hairlineRim),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "重新检查更新",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            Button(
                onClick = onCheckUpdates,
                enabled = !isChecking,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isChecking) "检查中…" else "检查更新",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

internal fun openExternalHttpsUrl(context: Context, url: String): Boolean {
    if (!AppUpdateChecker.isSafeHttpsUrl(url)) return false
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
