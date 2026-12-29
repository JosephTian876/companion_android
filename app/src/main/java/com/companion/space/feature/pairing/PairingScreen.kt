package com.companion.space.feature.pairing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.feature.settings.UniversalDeviceKeepAliveTips
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PairingScreen(
    initialQrUri: String? = null,
    onConsumeExternalQr: () -> Unit = {},
    onPairedSuccess: () -> Unit,
    onNavigateBack: () -> Unit,
    viewModel: PairingViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp / LocalDensity.current.fontScale < 330 || config.screenHeightDp < 440

    var showFullScreenScanner by remember { mutableStateOf(false) }
    var isDecodingGallery by remember { mutableStateOf(false) }
    var showTrustChoice by remember { mutableStateOf(false) }
    var showTokenPlain by remember { mutableStateOf(false) }
    var showTroubleshootingSheet by remember { mutableStateOf(false) }
    var showDeviceKeepAliveTips by remember { mutableStateOf(false) }

    val galleryQrLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isDecodingGallery = true
                val decoded = QrImageDecoder.decodeFromUri(context, uri)
                isDecodingGallery = false
                if (!decoded.isNullOrBlank()) {
                    viewModel.handleQrPayload(decoded, fromGallery = true)
                } else {
                    viewModel.reportGalleryDecodeFailure()
                }
            }
        }
    }

    LaunchedEffect(initialQrUri) {
        if (!initialQrUri.isNullOrBlank()) {
            viewModel.handleQrPayload(initialQrUri, fromGallery = true, external = true)
            onConsumeExternalQr()
        }
    }

    state.confirmationTarget?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::rejectPairing,
            title = { Text("确认配对？") },
            text = {
                Text(
                    "$target\n\n如已有配对，新连接成功后会替换它。本机手记保留。",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPairing) { Text("确认配对") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::rejectPairing) { Text("取消") }
            },
        )
    }
    if (showTrustChoice && state.untrustedCleartextHost != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showTrustChoice = false },
            title = { Text("确认未加密连接") },
            text = {
                Text(
                    state.untrustedCleartextHost.orEmpty() + " 使用 HTTP，传输中的内容可能被其他人读取。请核对地址，优先使用 HTTPS。",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                Column {
                    TextButton(onClick = {
                        showTrustChoice = false
                        viewModel.confirmTrust(rememberHost = false)
                    }) { Text("仅本次连接") }
                    TextButton(onClick = {
                        showTrustChoice = false
                        viewModel.confirmTrust(rememberHost = true)
                    }) { Text("记住此主机") }
                }
            },
            dismissButton = { TextButton(onClick = { showTrustChoice = false }) { Text("取消") } },
        )
    }

    LaunchedEffect(state.isPairedSuccess) {
        if (state.isPairedSuccess) {
            delay(700L)
            showFullScreenScanner = false
            onPairedSuccess()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(colors.backgroundAccent, colors.background),
                    ),
                )
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Clean Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.textPrimary,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (compact) "连接小屋" else "连接我的陪伴小屋",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!compact) {
                        Text(
                            text = "扫码连接，或手动填写小屋地址",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                if (compact) {
                    IconButton(onClick = { showTroubleshootingSheet = true }) {
                        Icon(Icons.Rounded.HelpOutline, contentDescription = "排查步骤", tint = colors.accentPrimary)
                    }
                } else {
                    TextButton(
                        onClick = { showTroubleshootingSheet = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Rounded.HelpOutline, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("排查步骤", color = colors.accentPrimary)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "pair_tabs") {
                    CompanionSegmentedBar(
                        items = listOf(
                            SegmentedTabItem(PairingTab.QR_SCAN, PairingTab.QR_SCAN.label, Icons.Rounded.QrCodeScanner),
                            SegmentedTabItem(PairingTab.MANUAL, PairingTab.MANUAL.label, Icons.Rounded.Link),
                        ),
                        selectedValue = state.selectedTab,
                        onSelect = viewModel::selectTab,
                    )
                }

                // Status / Error Banner
                (state.errorMessage ?: state.infoMessage)?.let { msg ->
                    item(key = "pair_status") {
                        val isErr = state.errorMessage != null
                        GlassCard(
                            containerColor = if (isErr) colors.coralAlertSoft else colors.accentSoft,
                            borderColor = if (isErr) colors.coralAlertBorder else colors.accentBorder,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = when {
                                            state.isPairedSuccess -> Icons.Rounded.CheckCircle
                                            isErr -> Icons.Rounded.ErrorOutline
                                            else -> Icons.Rounded.QrCodeScanner
                                        },
                                        contentDescription = null,
                                        tint = when {
                                            state.isPairedSuccess -> colors.success
                                            isErr -> colors.coralAlert
                                            else -> colors.accentPrimary
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isErr && !compact) {
                                        TextButton(
                                            onClick = { showTroubleshootingSheet = true },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        ) {
                                            Text("连不上？", color = colors.coralAlert, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }

                                if (isErr && compact) {
                                    TextButton(onClick = { showTroubleshootingSheet = true }) {
                                        Text("查看排查步骤", color = colors.coralAlert)
                                    }
                                }
                                if (isErr && !state.untrustedCleartextHost.isNullOrBlank()) {
                                    OutlinedButton(
                                        onClick = { showTrustChoice = true },
                                        enabled = !state.isSubmitting,
                                        shape = MaterialTheme.shapes.small,
                                        border = BorderStroke(1.dp, colors.coralAlertBorder),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = colors.textPrimary,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = "这是我信任的自建服务，仍用 HTTP 连接",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 2,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.selectedTab == PairingTab.QR_SCAN) {
                    // 1. Primary Hero CTA Card (Full-Screen Scanner + Album QR Picker)
                    item(key = "qr_hero_cta") {
                        GlassCard(containerColor = colors.frostedCardStrong) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(colors.accentSoft)
                                        .border(1.dp, colors.accentBorder, MaterialTheme.shapes.medium),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.QrCodeScanner,
                                        contentDescription = null,
                                        tint = colors.accentPrimary,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = "扫码一键连接",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary,
                                    )
                                    Text(
                                        text = "扫描电脑上的二维码，也可以选择配对截图。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Button(
                                onClick = {
                                    viewModel.clearMessages()
                                    showFullScreenScanner = true
                                },
                                enabled = !state.isSubmitting && !isDecodingGallery,
                                shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp),
                            ) {
                                if (state.isSubmitting) {
                                    CircularProgressIndicator(
                                        color = colors.accentOnPrimary,
                                        strokeWidth = 2.2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("正在连接…", maxLines = 1, softWrap = false)
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.QrCodeScanner,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "扫一扫",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            OutlinedButton(
                                onClick = {
                                    viewModel.clearMessages()
                                    galleryQrLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                },
                                enabled = !state.isSubmitting && !isDecodingGallery,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, colors.accentBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accentPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) {
                                if (isDecodingGallery) {
                                    CircularProgressIndicator(
                                        color = colors.accentPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("正在识别截图…", maxLines = 1, softWrap = false)
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.PhotoLibrary,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (compact) "从相册选择" else "从相册选二维码",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    )
                                }
                            }
                        }
                    }

                    // 1b. Prominent Universal Manual Pairing Shortcut Card (works for ALL S1 & S3 hosts!)
                    item(key = "manual_universal_entry") {
                        GlassCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .background(colors.accentSoft)
                                        .border(1.dp, colors.accentBorder, MaterialTheme.shapes.small),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Link,
                                        contentDescription = null,
                                        tint = colors.accentPrimary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = "手动连接",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                    )
                                    Text(
                                        text = "填写小屋地址与配对令牌。手机只保存配对后的登录凭证。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { viewModel.selectTab(PairingTab.MANUAL) },
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, colors.accentBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accentPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "填写连接信息",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                )
                            }
                        }
                    }

                    // 2. Crystal-Clear 3-Step Visual Guide Card
                    item(key = "qr_three_step_guide") {
                        GlassCard {
                            Text(
                                text = "在哪里找配对二维码？",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            PairingThreeStepGuideContent()
                        }
                    }
                } else {
                    // Manual Connect Card
                    item(key = "manual_card") {
                        GlassCard(containerColor = colors.frostedCardStrong) {
                            Text(
                                text = "手动填写小屋地址与配对令牌",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "在电脑端「现实拓展 → 手机端连接」查看地址和配对令牌。也可在下方选择已发现的小屋填入地址。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                            Spacer(modifier = Modifier.height(14.dp))

                            OutlinedTextField(
                                value = state.gatewayUrl,
                                onValueChange = viewModel::updateGatewayUrl,
                                label = { Text("电脑端连接地址") },
                                placeholder = { Text("例如 http://192.168.1.10:6322") },
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedTextField(
                                value = state.pairingToken,
                                onValueChange = viewModel::updatePairingToken,
                                label = { Text("配对令牌") },
                                placeholder = { Text("粘贴电脑端页面生成的配对令牌") },
                                visualTransformation = if (showTokenPlain) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                trailingIcon = {
                                    IconButton(onClick = { showTokenPlain = !showTokenPlain }) {
                                        Icon(
                                            imageVector = if (showTokenPlain) {
                                                Icons.Rounded.VisibilityOff
                                            } else {
                                                Icons.Rounded.Visibility
                                            },
                                            contentDescription = if (showTokenPlain) "隐藏令牌" else "显示令牌",
                                            tint = colors.textSecondary,
                                        )
                                    }
                                },
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedTextField(
                                value = state.userId,
                                onValueChange = viewModel::updateUserId,
                                label = { Text("用户标识（可选，通常留空）") },
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(16.dp))

                            Button(
                                onClick = viewModel::pairManually,
                                enabled = !state.isSubmitting,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp),
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.accentOnPrimary,
                                ),
                            ) {
                                if (state.isSubmitting) {
                                    CircularProgressIndicator(
                                        color = colors.accentOnPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("正在连接…", maxLines = 1, softWrap = false)
                                } else {
                                    Text(
                                        text = "立即连接",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Same-Wi-Fi Auto Discovery Card (zero "mDNS" jargon!)
                item(key = "lan_discovery_card") {
                    GlassCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Wifi,
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = "同一 Wi-Fi 自动发现",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                )
                            }
                            TextButton(
                                onClick = viewModel::refreshLanDiscovery,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "刷新",
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("刷新", maxLines = 1, softWrap = false)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        if (state.discoveredGateways.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(colors.surfaceElevated)
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (state.isDiscoveringLan && !state.lanDiscoveryTimedOut) {
                                    CircularProgressIndicator(
                                        color = colors.accentPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "正在寻找同一局域网内的陪伴小屋服务…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                } else {
                                    Text(
                                        text = "暂未发现同一 Wi-Fi 下的电脑端服务，请确认已开启电脑端连接服务，或直接点上方「扫一扫」与手动填写地址连接。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.discoveredGateways.forEach { gw ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.small)
                                            .background(colors.surfaceElevated)
                                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = gw.serviceName,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = gw.baseUrl,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        OutlinedButton(
                                            onClick = { viewModel.fillFromDiscoveredGateway(gw) },
                                            shape = MaterialTheme.shapes.small,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp),
                                        ) {
                                            Text("填入", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Friendly Keep-Alive Tips Card for Popular Android Brands
                item(key = "pairing_keep_alive_tips") {
                    GlassCard(contentPadding = PaddingValues(0.dp)) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showDeviceKeepAliveTips = !showDeviceKeepAliveTips }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneAndroid,
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = UniversalDeviceKeepAliveTips.SECTION_TITLE,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                    )
                                    Text(
                                        text = "小米 / 华为 / OPPO / vivo / 三星等贴心保活小贴士",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                                Icon(
                                    imageVector = if (showDeviceKeepAliveTips) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (showDeviceKeepAliveTips) "收起" else "展开",
                                    tint = colors.textSecondary,
                                )
                            }
                            AnimatedVisibility(visible = showDeviceKeepAliveTips) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    UniversalDeviceKeepAliveTips.entries.forEach { tip ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(MaterialTheme.shapes.small)
                                                .background(colors.surfaceElevated)
                                                .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = tip.brands,
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.accentPrimary,
                                            )
                                            Text(
                                                text = tip.steps,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Full-Screen Immersive Edge-to-Edge QR Scanner Overlay
        if (showFullScreenScanner) {
            FullScreenQrScannerOverlay(
                isSubmitting = state.isSubmitting || state.confirmationTarget != null || showTrustChoice,
                isPairedSuccess = state.isPairedSuccess,
                errorMessage = state.errorMessage,
                infoMessage = state.infoMessage,
                untrustedCleartextHost = state.untrustedCleartextHost,
                onTrustCleartextHost = { showTrustChoice = true },
                onQrScanned = { raw, fromGallery ->
                    viewModel.handleQrPayload(raw, fromGallery = fromGallery, frameAccepted = !fromGallery)
                },
                onGalleryDecodeFailed = { viewModel.reportGalleryDecodeFailure() },
                onDismissError = viewModel::dismissError,
                onRetryScan = viewModel::retryQrScan,
                onSwitchToManual = {
                    showFullScreenScanner = false
                    viewModel.selectTab(PairingTab.MANUAL)
                },
                onClose = {
                    showFullScreenScanner = false
                },
            )
        }

        if (showTroubleshootingSheet) {
            PairingTroubleshootingSheet(
                onDismiss = { showTroubleshootingSheet = false },
            )
        }
    }
}

@Composable
internal fun PairingThreeStepGuideContent() {
    val colors = BotanicalTheme.colors
    val strongStyle = SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.textPrimary)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PairingGuideStepRow(
            number = "1",
            text = buildAnnotatedString {
                append("在电脑打开 ")
                withStyle(strongStyle) { append("AstrBot 网页后台") }
                append("，点左侧菜单的 ")
                withStyle(strongStyle) { append("「我会永远陪着你」") }
            },
        )
        PairingGuideStepRow(
            number = "2",
            text = buildAnnotatedString {
                append("在左侧边栏点开 ")
                withStyle(strongStyle) { append("「手机端连接」") }
                append("（确认电脑端手机连接服务已开启）")
            },
        )
        PairingGuideStepRow(
            number = "3",
            text = buildAnnotatedString {
                append("点击页面里的 ")
                withStyle(strongStyle) { append("「生成配对二维码」") }
                append("，再点上方 ")
                withStyle(strongStyle) { append("「扫一扫」") }
                append(" 对准屏幕即可秒连")
            },
        )

        Surface(
            shape = MaterialTheme.shapes.small,
            color = colors.accentSoft,
            border = BorderStroke(1.dp, colors.accentBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.TipsAndUpdates,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "同一 Wi-Fi 下可在下方查找小屋，选中后填入地址，再输入配对令牌。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun PairingGuideStepRow(
    number: String,
    text: androidx.compose.ui.text.AnnotatedString,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(colors.accentSoft)
                .border(1.dp, colors.accentBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.accentPrimary,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}
