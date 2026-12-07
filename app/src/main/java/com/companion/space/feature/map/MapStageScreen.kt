package com.companion.space.feature.map

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.feature.home.TravelPlanSheet
import com.companion.space.ui.components.CardHeaderRhythmSpec
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompactCircleIconButton
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.LiveGpsStatusChip
import com.companion.space.ui.components.PrivacyBadge
import com.companion.space.ui.components.QuickLocationUploadButton
import kotlinx.coroutines.delay
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MapStageScreen(
    viewModel: MapStageViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val retainedWebHost = LocalRetainedMapWebViewHost.current
    val retainedWebState = retainedWebHost?.state?.collectAsStateWithLifecycle()?.value
        ?: RetainedMapWebState()
    var showPlacesSheet by remember { mutableStateOf(false) }
    var showTravelPlanSheet by remember { mutableStateOf(false) }
    var showEarthMenu by remember { mutableStateOf(false) }
    var pendingFilePathCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val nativeCardListState = rememberLazyListState()

    val webFileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { activityResult ->
        val callback = pendingFilePathCallback
        pendingFilePathCallback = null
        if (callback != null) {
            val parsed = WebChromeClient.FileChooserParams.parseResult(
                activityResult.resultCode,
                activityResult.data,
            )
            runCatching { callback.onReceiveValue(parsed) }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grantMap ->
        val granted = grantMap[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grantMap[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.onLocationPermissionResult(granted)
    }

    fun requestLocationPermission() {
        locationPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    fun forceRefreshLiveEarth() {
        val url = state.authenticatedMapUrl
        if (retainedWebHost != null && !url.isNullOrBlank()) {
            viewModel.openLiveEarthWebMap()
            retainedWebHost.manualRecoverRenderer(
                rawUrl = url,
                validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                primeCookiesOnIo = viewModel::primeMapSessionCookies,
            )
            viewModel.showActionFeedback("正在重新加载 3D 地图…")
        } else {
            viewModel.retryLiveWebMap()
        }
    }

    val showLiveGlobeLayer = retainedWebHost != null &&
        state.isMapWebAvailable &&
        retainedWebState.isMapReady &&
        !retainedWebState.isWebGlUnsupported &&
        !retainedWebState.isRendererLost &&
        !state.preferNativeDualCityCard &&
        retainedWebState.inlineError == null

    val globeAlpha by animateFloatAsState(
        targetValue = if (showLiveGlobeLayer) 1f else 0f,
        animationSpec = BotanicalMotion.effectsDefault(),
        label = "live_globe_crossfade",
    )

    // Predictive back & WebView modal back-stack:
    // 1) When the live WebView is visible, give window.__MC_HANDLE_BACK__() first chance to close
    //    lightbox, #7 postcard, tool drawer, or search dropdown without exiting the map!
    // 2) Otherwise return smoothly from Scene/Indoor sub-stage to the primary Map view,
    //    or delegate cleanly to NavHost back when already at Map root.
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var bypassWebBack by remember { mutableStateOf(false) }
    LaunchedEffect(bypassWebBack) {
        if (bypassWebBack) {
            backDispatcher?.onBackPressed()
            bypassWebBack = false
        }
    }
    val mapBackVisualState = rememberPredictiveBackState()
    val mapBackTransform = rememberPredictiveBackTransform(mapBackVisualState)
    CompanionPredictiveBackHandler(
        enabled = !bypassWebBack &&
            !state.isPrivacySheetOpen &&
            !showPlacesSheet &&
            !showTravelPlanSheet &&
            (showLiveGlobeLayer || state.selectedSegment != MapTopSegment.MAP),
        state = mapBackVisualState,
    ) {
        val host = retainedWebHost
        if (showLiveGlobeLayer && host != null) {
            host.tryHandleWebBack { consumed ->
                if (!consumed) {
                    if (state.selectedSegment != MapTopSegment.MAP) {
                        viewModel.selectTopSegment(MapTopSegment.MAP, isLiveWebViewActive = true)
                        host.switchWebViewMode(MapTopSegment.MAP.webViewKey)
                    } else {
                        bypassWebBack = true
                    }
                }
            }
        } else if (state.selectedSegment != MapTopSegment.MAP) {
            viewModel.selectTopSegment(MapTopSegment.MAP, isLiveWebViewActive = false)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.onMapScreenVisible()
    }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { msg ->
            runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
        }
    }

    // Zero-reload live dark/light & OKLCH accent palette sync (never destroys WebGL2 context!).
    val accentHex = remember(colors.accentPrimary) { colorToHexRgb(colors.accentPrimary) }
    val accentSoftHex = remember(colors.accentSoft) { colorToHexRgb(colors.accentSoft) }
    val surfaceHex = remember(colors.surface) { colorToHexRgb(colors.surface) }
    LaunchedEffect(colors.isDark, accentHex, accentSoftHex, surfaceHex, retainedWebState.isMapReady) {
        if (retainedWebHost != null && retainedWebState.isMapReady) {
            viewModel.updateLastDarkTheme(colors.isDark)
            retainedWebHost.applyThemeLive(
                isDark = colors.isDark,
                accentHex = accentHex,
                accentSoftHex = accentSoftHex,
                surfaceHex = surfaceHex,
            )
        } else if (state.authenticatedMapUrl.isNullOrBlank()) {
            viewModel.refreshMapUrl(colors.isDark)
        } else {
            viewModel.updateLastDarkTheme(colors.isDark)
        }
    }

    // Bind native JS bridge callbacks while MapStageScreen is active (including 1:1 onViewChanged,
    // co-build room updates, and native file chooser for 3D room photo / .glb / .vox uploads).
    // Uses rememberUpdatedState + live permission check so granting permission never invokes a
    // stale closure, and unbinds ALL Activity-scoped callbacks in onDispose to prevent ViewModel leaks.
    val latestHasLocationPermission by rememberUpdatedState(state.hasLocationPermission)
    val latestRequestLocationPermission by rememberUpdatedState(::requestLocationPermission)
    val latestWebFileChooserLauncher by rememberUpdatedState(webFileChooserLauncher)
    DisposableEffect(retainedWebHost, viewModel) {
        retainedWebHost?.bindScreenCallbacks(
            onOpenNativeSubView = viewModel::handleBridgeSubViewRequest,
            onRequestLocationSync = {
                val liveGranted = latestHasLocationPermission ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (liveGranted) {
                    viewModel.uploadLocationNow()
                } else {
                    latestRequestLocationPermission()
                }
            },
            onFeedback = viewModel::showActionFeedback,
            onViewChanged = viewModel::syncSegmentFromWebView,
            onCoBuildEvent = viewModel::onWebViewCoBuildEvent,
            onOpenQuickChat = viewModel::openBridgeQuickChat,
            onShowFileChooser = { filePathCallback, fileChooserParams ->
                if (filePathCallback == null) {
                    false
                } else {
                    runCatching { pendingFilePathCallback?.onReceiveValue(null) }
                    pendingFilePathCallback = filePathCallback
                    val intent = runCatching { fileChooserParams?.createIntent() }.getOrNull()
                    if (intent == null) {
                        pendingFilePathCallback = null
                        runCatching { filePathCallback.onReceiveValue(null) }
                        false
                    } else {
                        runCatching {
                            latestWebFileChooserLauncher.launch(intent)
                            true
                        }.getOrElse {
                            pendingFilePathCallback = null
                            runCatching { filePathCallback.onReceiveValue(null) }
                            false
                        }
                    }
                }
            },
            webResourceInterceptor = viewModel.webResourceInterceptor,
            onRecoverAuthOnIo = viewModel::recoverMapAuthOn401,
        )
        onDispose {
            retainedWebHost?.unbindScreenCallbacks()
            runCatching { pendingFilePathCallback?.onReceiveValue(null) }
            pendingFilePathCallback = null
        }
    }

    // Track screen visibility so background LMKD WebGL2 renderer kills stay zero-RAM until return
    DisposableEffect(retainedWebHost) {
        retainedWebHost?.setScreenVisible(true)
        onDispose {
            retainedWebHost?.setScreenVisible(false)
        }
    }

    // Forward realtime socket map/co-build pushes into the active WebGL2 WebView cleanly
    LaunchedEffect(retainedWebHost, viewModel, showLiveGlobeLayer) {
        if (retainedWebHost != null && showLiveGlobeLayer) {
            viewModel.liveMapPushEvents.collect { pushEvent ->
                retainedWebHost.dispatchNativePushEvent(pushEvent)
            }
        }
    }

    // Warm the Activity-retained WebView in background while 0ms native Dual-City card renders immediately!
    val mapUrl = state.authenticatedMapUrl
    LaunchedEffect(retainedWebHost, mapUrl, state.isMapWebAvailable, state.webMapRefreshKey) {
        if (retainedWebHost != null && state.isMapWebAvailable && !mapUrl.isNullOrBlank()) {
            retainedWebHost.ensureLoaded(
                rawUrl = mapUrl,
                validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                primeCookiesOnIo = viewModel::primeMapSessionCookies,
                forceReload = state.webMapRefreshKey > 0 && retainedWebState.inlineError != null,
            )
        }
    }

    // When live WebView becomes ready while user already selected 场景 or 室内, sync WebView immediately!
    LaunchedEffect(showLiveGlobeLayer) {
        if (showLiveGlobeLayer && state.selectedSegment != MapTopSegment.MAP) {
            retainedWebHost?.switchWebViewMode(state.selectedSegment.webViewKey)
        }
    }

    LaunchedEffect(state.nativeCardSubViewRequest) {
        if (state.nativeCardSubViewRequest == "trail") {
            runCatching { nativeCardListState.animateScrollToItem(0) }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .predictiveBackGraphics(mapBackTransform)
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            )
            .statusBarsPadding()
            .displayCutoutPadding(),
    ) {
        // SINGLE Compact 48dp Native Header Bar — ZERO double topbars, ZERO floating pill collisions!
        UnifiedLocationHeaderBar(
            selectedSegment = state.selectedSegment,
            onSelectSegment = { segment ->
                viewModel.selectTopSegment(segment, isLiveWebViewActive = showLiveGlobeLayer)
                if (showLiveGlobeLayer) {
                    retainedWebHost?.switchWebViewMode(segment.webViewKey)
                }
            },
            precision = state.locationSnapshot?.addressPrecision ?: "district",
            isSharingActive = state.isLocationSharingActive,
            isStealthActive = state.settings.isLocationStealthActive(),
            onOpenPrivacySheet = viewModel::openPrivacySheet,
            isLiveEarthActive = showLiveGlobeLayer,
            canUseLiveEarth = retainedWebHost != null && state.isMapWebAvailable && !retainedWebState.isWebGlUnsupported,
            onToggleEarthCard = {
                if (showLiveGlobeLayer) {
                    viewModel.switchToNativeDualCityCard()
                } else {
                    viewModel.openLiveEarthWebMap()
                    val url = state.authenticatedMapUrl
                    if (retainedWebHost != null && !url.isNullOrBlank() && !retainedWebState.isMapReady) {
                        if (retainedWebState.isRendererLost) {
                            retainedWebHost.manualRecoverRenderer(
                                rawUrl = url,
                                validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                                primeCookiesOnIo = viewModel::primeMapSessionCookies,
                            )
                        } else {
                            retainedWebHost.ensureLoaded(
                                rawUrl = url,
                                validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                                primeCookiesOnIo = viewModel::primeMapSessionCookies,
                                forceReload = retainedWebState.inlineError != null,
                            )
                        }
                    }
                }
            },
            showEarthMenu = showEarthMenu,
            onOpenEarthMenu = { showEarthMenu = true },
            onDismissEarthMenu = { showEarthMenu = false },
            onForceRefreshEarth = {
                showEarthMenu = false
                forceRefreshLiveEarth()
            },
            onOpenTravelPlanSheet = {
                showEarthMenu = false
                showTravelPlanSheet = true
            },
        )
        // Compact Top-Bar Live GPS Telemetry HUD + 1-Tap 「立即上报定位」 Button
        MapTopGpsHudBar(
            telemetry = state.locationTelemetry,
            snapshot = state.locationSnapshot,
            isUploading = state.isUploadingLocation || state.locationTelemetry.isUploading,
            isStealthActive = state.settings.isLocationStealthActive(),
            onUploadLocationNow = {
                if (!state.hasLocationPermission) {
                    requestLocationPermission()
                } else {
                    viewModel.uploadLocationNow()
                }
            },
            onOpenPrivacySheet = viewModel::openPrivacySheet,
        )
        HorizontalDivider(color = colors.hairlineRim.copy(alpha = 0.7f), thickness = 0.75.dp)

        state.actionFeedback?.let { feedback ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(12.dp),
                color = colors.accentSoft,
                border = BorderStroke(1.dp, colors.accentBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionPill(
                        text = "知道了",
                        onClick = viewModel::clearFeedback,
                        containerColor = colors.frostedCard,
                        borderColor = colors.accentBorder,
                        contentColor = colors.accentPrimary,
                    )
                }
            }
        }

        // Main Viewport: Layer A (Continuously Mounted Live WebGL2 Earth/Scene/Indoor) + Layer B (Native 0ms Fallback Cards)
        Box(modifier = Modifier.fillMaxSize()) {
            if (retainedWebHost != null && state.isMapWebAvailable && !retainedWebState.isWebGlUnsupported) {
                var containerRef by remember { mutableStateOf<MapWebViewHostFrameLayout?>(null) }
                DisposableEffect(retainedWebHost) {
                    onDispose {
                        containerRef?.let { retainedWebHost.detachFrom(it) }
                    }
                }
                // Zero competing Compose pointerInput/scroll modifiers around the WebGL map surface;
                // 82dp clears the 64dp FloatingNavIsland + 10dp bottom inset with a crisp 8dp air gap.
                // Avoid holding an unnecessary permanent offscreen hardware FBO once crossfade settles.
                val webViewContainerModifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 82.dp + navBarBottom)
                    .zIndex(if (showLiveGlobeLayer) 2f else 0f)
                    .let { base ->
                        if (shouldApplyGlobeAlphaLayer(globeAlpha)) {
                            base.graphicsLayer { alpha = globeAlpha }
                        } else {
                            base
                        }
                    }
                Box(modifier = webViewContainerModifier) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            MapWebViewHostFrameLayout(ctx).also { frame ->
                                frame.touchInteractive = showLiveGlobeLayer
                                containerRef = frame
                                retainedWebHost.attachTo(frame)
                            }
                        },
                        update = { frame ->
                            frame.touchInteractive = showLiveGlobeLayer
                            containerRef = frame
                            retainedWebHost.attachTo(frame)
                        },
                    )
                }
            }

            if (!showLiveGlobeLayer) {
                when (state.selectedSegment) {
                    MapTopSegment.MAP -> {
                        LazyColumn(
                            state = nativeCardListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(1f),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 10.dp,
                                bottom = 116.dp + navBarBottom,
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (retainedWebHost != null &&
                                state.isMapWebAvailable &&
                                retainedWebState.isWarming &&
                                !state.preferNativeDualCityCard &&
                                retainedWebState.inlineError == null &&
                                !retainedWebState.isWebGlUnsupported
                            ) {
                                item(key = "globe_warming_bar") {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = colors.accentSoft,
                                        border = BorderStroke(1.dp, colors.accentBorder),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = "正在后台预热实景地球，当前轻简卡片可立即交互…",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colors.textPrimary,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                CompactActionPill(
                                                    text = "留在此页",
                                                    onClick = viewModel::switchToNativeDualCityCard,
                                                    containerColor = colors.frostedCard,
                                                    borderColor = colors.accentBorder,
                                                    contentColor = colors.accentPrimary,
                                                )
                                            }
                                            LinearProgressIndicator(
                                                progress = { (retainedWebState.loadProgress / 100f).coerceIn(0.12f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(2.5.dp)
                                                    .clip(RoundedCornerShape(999.dp)),
                                                color = colors.accentPrimary,
                                                trackColor = colors.surface,
                                            )
                                        }
                                    }
                                }
                            }

                            if (retainedWebHost != null &&
                                state.isMapWebAvailable &&
                                retainedWebState.isRendererLost &&
                                !retainedWebState.isWebGlUnsupported
                            ) {
                                item(key = "globe_renderer_lost_banner") {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = colors.accentSoft,
                                        border = BorderStroke(1.dp, colors.accentBorder),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Public,
                                                contentDescription = null,
                                                tint = colors.accentPrimary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = when {
                                                    retainedWebState.health == MapWebViewHealth.RECOVERING ->
                                                        "正在自动恢复 3D 地图渲染，当前轻简地图可随时交互…"
                                                    retainedWebState.autoRecoveryExhausted ->
                                                        "系统多次回收了 3D 地图渲染进程，已为你切换轻简地图以保持流畅"
                                                    retainedWebState.rendererCrashDetected ->
                                                        "3D 地图渲染进程意外退出，已安全回落到轻简地图"
                                                    else ->
                                                        "系统后台回收了 3D 地图渲染进程，已安全保留轻简地图"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textPrimary,
                                                modifier = Modifier.weight(1f),
                                            )
                                            CompactActionPill(
                                                text = "重新加载 3D 地图",
                                                onClick = ::forceRefreshLiveEarth,
                                                containerColor = colors.frostedCard,
                                                borderColor = colors.accentBorder,
                                                contentColor = colors.accentPrimary,
                                            )
                                        }
                                    }
                                }
                            }

                            retainedWebState.inlineError?.let { webErr ->
                                item(key = "globe_inline_error") {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = colors.warmLampSoft,
                                        border = BorderStroke(1.dp, colors.warmLampBorder),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.WarningAmber,
                                                contentDescription = null,
                                                tint = colors.warmLamp,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = webErr,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textPrimary,
                                                modifier = Modifier.weight(1f),
                                            )
                                            CompactActionPill(
                                                text = "重试",
                                                onClick = ::forceRefreshLiveEarth,
                                                containerColor = colors.frostedCard,
                                                borderColor = colors.warmLampBorder,
                                                contentColor = colors.warmLamp,
                                            )
                                            IconButton(
                                                onClick = { retainedWebHost?.dismissError() },
                                                modifier = Modifier.size(28.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "关闭提示",
                                                    tint = colors.textSecondary,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (retainedWebState.isWebGlUnsupported) {
                                item(key = "webgl_unsupported_note") {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = colors.surfaceElevated,
                                        border = BorderStroke(1.dp, colors.hairlineRim),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Info,
                                                contentDescription = null,
                                                tint = colors.accentPrimary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = "当前设备的 WebView 暂不支持 WebGL 3D 渲染，已为你自动使用流畅的原生轻简地图卡片。",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary,
                                            )
                                        }
                                    }
                                }
                            }

                            item(key = "dual_city_fallback") {
                                DualCityFallbackCanvas(
                                    roleName = state.roleName,
                                    presence = state.presence,
                                    locationSnapshot = state.locationSnapshot,
                                    todayTrail = state.todayTrail,
                                    sceneState = state.sceneState,
                                    savedPlaces = state.savedPlaces,
                                    geofenceEvents = state.todayGeofenceEvents,
                                    isPaired = state.isPaired,
                                    hasCompletedInitialSync = state.hasCompletedInitialSync,
                                    locationSharingEnabled = state.settings.locationSharingEnabled || state.isLocationSharingActive,
                                    isStealthActive = state.settings.isLocationStealthActive(),
                                    hasLocationPermission = state.hasLocationPermission,
                                    customAvatarPath = state.settings.customAvatarPath,
                                    gatewayBaseUrl = state.gatewayBaseUrl,
                                    tileLoader = viewModel.tileLoader,
                                    showOpenEarthPill = state.isMapWebAvailable && !retainedWebState.isWebGlUnsupported,
                                    showRefreshLiveMapChip = state.isMapWebAvailable && retainedWebState.inlineError != null,
                                    requestedSubView = state.nativeCardSubViewRequest,
                                    onConsumeRequestedSubView = viewModel::consumeNativeCardSubViewRequest,
                                    onOpenLiveEarth = {
                                        viewModel.openLiveEarthWebMap()
                                        val url = state.authenticatedMapUrl
                                        if (retainedWebHost != null && !url.isNullOrBlank() && !retainedWebState.isMapReady) {
                                            if (retainedWebState.isRendererLost) {
                                                retainedWebHost.manualRecoverRenderer(
                                                    rawUrl = url,
                                                    validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                                                    primeCookiesOnIo = viewModel::primeMapSessionCookies,
                                                )
                                            } else {
                                                retainedWebHost.ensureLoaded(
                                                    rawUrl = url,
                                                    validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                                                    primeCookiesOnIo = viewModel::primeMapSessionCookies,
                                                    forceReload = retainedWebState.inlineError != null,
                                                )
                                            }
                                        }
                                    },
                                    onOpenIndoorStage = {
                                        viewModel.selectTopSegment(MapTopSegment.INDOOR, isLiveWebViewActive = false)
                                    },
                                    onRefreshLiveMap = ::forceRefreshLiveEarth,
                                    onRefreshPresence = viewModel::refreshPresenceAndMap,
                                    onRequestLocationPermission = ::requestLocationPermission,
                                )
                            }
                        }
                    }

                    MapTopSegment.SCENE -> {
                        NativeSceneStageContent(
                            state = state,
                            bottomClearance = 96.dp + navBarBottom,
                            onRefreshScene = viewModel::refreshIndoorScene,
                            onOpenIndoor = {
                                viewModel.selectTopSegment(MapTopSegment.INDOOR, isLiveWebViewActive = false)
                            },
                            onTriggerAction = viewModel::triggerSceneAction,
                            onSendChat = viewModel::sendSceneChat,
                        )
                    }

                    MapTopSegment.INDOOR -> {
                        IndoorStageContent(
                            state = state,
                            bottomClearance = 96.dp + navBarBottom,
                            onRefreshScene = viewModel::refreshIndoorScene,
                            onInviteToRoom = viewModel::inviteCompanionToRoom,
                            onTriggerAction = viewModel::triggerSceneAction,
                            onSendChat = viewModel::sendSceneChat,
                        )
                    }
                }
            }
        }
    }

    // Native Botanical Privacy Sheet (triggered by header PrivacyBadge or WebView openNativePrivacy())
    if (state.isPrivacySheetOpen) {
        val privacySheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        CompanionBottomSheet(
            onDismissRequest = viewModel::closePrivacySheet,
            sheetState = privacySheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "位置隐私与常用地点",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                    IconButton(onClick = viewModel::closePrivacySheet) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                    }
                }
                PrivacyPreviewPanel(
                    roleName = state.roleName,
                    snapshot = state.locationSnapshot,
                    settings = state.settings,
                    isSharingActive = state.isLocationSharingActive,
                    savedPlaces = state.savedPlaces,
                    isBusy = state.isBusy,
                    onToggleSharing = { enable ->
                        viewModel.toggleLocationSharing(enable)
                        if (enable && !state.hasLocationPermission) {
                            requestLocationPermission()
                        }
                    },
                    onSelectLocationMode = { mode ->
                        viewModel.setLocationShareMode(mode)
                        if (mode != LocationShareMode.OFF && !state.hasLocationPermission) {
                            requestLocationPermission()
                        }
                    },
                    onUpdateActivityNote = viewModel::updateActivityNote,
                    onPauseStealthOneHour = viewModel::pauseStealthOneHour,
                    onResumeFromStealth = viewModel::resumeFromStealth,
                    onRevokeServerLocation = viewModel::revokeServerLocation,
                    onUploadNow = {
                        if (!state.hasLocationPermission) {
                            requestLocationPermission()
                        } else {
                            viewModel.uploadLocationNow()
                        }
                    },
                    onOpenPlacesSheet = { showPlacesSheet = true },
                    travelState = state.travelState,
                    onOpenTravelPlanSheet = { showTravelPlanSheet = true },
                    latestTrailPoint = state.todayTrail.firstOrNull(),
                    hasLocationPermission = state.hasLocationPermission,
                    onRequestLocationPermission = ::requestLocationPermission,
                    telemetry = state.locationTelemetry,
                    isUploadingLocation = state.isUploadingLocation || state.locationTelemetry.isUploading,
                )
            }
        }
    }

    state.activeQuickChatContext?.let { quickCtx ->
        val quickChatSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var quickInput by remember(quickCtx) { mutableStateOf(quickCtx.promptHint) }
        CompanionBottomSheet(
            onDismissRequest = viewModel::dismissBridgeQuickChat,
            sheetState = quickChatSheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = quickCtx.placeName.ifBlank { "地图轻聊 · 和${state.roleName}聊聊这里" },
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "仅在地图内温柔回复并悄悄同步记忆上下文",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    IconButton(onClick = viewModel::dismissBridgeQuickChat) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                    }
                }
                if (state.sceneChatMessages.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.sceneChatMessages.takeLast(4).forEach { msg ->
                            Text(
                                text = if (msg.isUser) "你：${msg.text}" else "${state.roleName}：${msg.text}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                            )
                        }
                    }
                }
                SceneLightChatBar(
                    roleName = state.roleName,
                    chatInput = quickInput,
                    isSending = state.isSendingSceneChat,
                    onChatInputChange = { quickInput = it },
                    onSend = {
                        val toSend = quickInput.trim()
                        if (toSend.isNotBlank()) {
                            quickInput = ""
                            viewModel.sendBridgeQuickChat(toSend)
                        }
                    },
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }

    if (showPlacesSheet) {
        PlacesSheet(
            places = state.savedPlaces,
            currentSnapshot = state.locationSnapshot,
            onSavePlace = viewModel::savePlace,
            onDeletePlace = viewModel::deletePlace,
            onDismiss = { showPlacesSheet = false },
        )
    }

    if (showTravelPlanSheet) {
        val defaultOrigin = state.locationSnapshot?.resolvedAmap?.city
            ?.takeIf { it.isNotBlank() }
            ?: state.presence.userCity
        TravelPlanSheet(
            roleName = state.roleName,
            travelState = state.travelState,
            defaultOriginCity = defaultOrigin,
            onSavePlan = { plan ->
                viewModel.saveTripPlan(plan)
                showTravelPlanSheet = false
            },
            onClearPlan = viewModel::clearTripPlan,
            onSelectReactionMode = viewModel::setTravelReactionMode,
            onReplayPendingQueue = viewModel::replayPendingTravelQueue,
            onDismiss = { showTravelPlanSheet = false },
        )
    }
}

/**
 * Single ultra-clean 48dp native header bar replacing the legacy double topbar and colliding pills:
 * - Sleek 3-segment switcher (`地图 | 场景 | 室内`)
 * - Compact clickable `PrivacyBadge` pill (opens `位置隐私` sheet)
 * - Compact `地球/轻简` toggle icon (tap switches Earth/Card; long-press opens menu with Refresh)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnifiedLocationHeaderBar(
    selectedSegment: MapTopSegment,
    onSelectSegment: (MapTopSegment) -> Unit,
    precision: String,
    isSharingActive: Boolean,
    isStealthActive: Boolean,
    onOpenPrivacySheet: () -> Unit,
    isLiveEarthActive: Boolean,
    canUseLiveEarth: Boolean,
    onToggleEarthCard: () -> Unit,
    showEarthMenu: Boolean,
    onOpenEarthMenu: () -> Unit,
    onDismissEarthMenu: () -> Unit,
    onForceRefreshEarth: () -> Unit,
    onOpenTravelPlanSheet: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(colors.frostedCardStrong)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 3-segment capsule: 地图 | 场景 | 室内
        Row(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.hairlineRim, RoundedCornerShape(999.dp))
                .padding(2.5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MapTopSegment.entries.forEach { segment ->
                val isSelected = segment == selectedSegment
                val bgColor by animateColorAsState(
                    targetValue = if (isSelected) colors.accentPrimary else colors.surfaceElevated,
                    animationSpec = tween(160),
                    label = "map_seg_bg",
                )
                val txtColor by animateColorAsState(
                    targetValue = if (isSelected) colors.accentOnPrimary else colors.textSecondary,
                    animationSpec = tween(160),
                    label = "map_seg_txt",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(bgColor)
                        .clickable { onSelectSegment(segment) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = segment.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = txtColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // Trailing compact PrivacyBadge pill -> opens 位置隐私 sheet
        PrivacyBadge(
            precision = precision,
            isSharingActive = isSharingActive,
            isStealthActive = isStealthActive,
            compact = true,
            modifier = Modifier.clickable(onClick = onOpenPrivacySheet),
        )

        // Trailing compact Earth/Card toggle icon (tap toggles, long-press opens Refresh menu)
        Box {
            val toggleBg = if (isLiveEarthActive) colors.accentSoft else colors.surfaceElevated
            val toggleBorder = if (isLiveEarthActive) colors.accentBorder else colors.hairlineRim
            val toggleTint = if (isLiveEarthActive) colors.accentPrimary else colors.textSecondary
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(toggleBg)
                    .border(1.dp, toggleBorder, RoundedCornerShape(10.dp))
                    .combinedClickable(
                        onClick = {
                            if (canUseLiveEarth) {
                                onToggleEarthCard()
                            } else {
                                onOpenEarthMenu()
                            }
                        },
                        onLongClick = onOpenEarthMenu,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isLiveEarthActive) Icons.Rounded.Map else Icons.Rounded.Public,
                    contentDescription = if (isLiveEarthActive) "切换为轻简卡片" else "切换为实景地球",
                    tint = toggleTint,
                    modifier = Modifier.size(18.dp),
                )
            }

            DropdownMenu(
                expanded = showEarthMenu,
                onDismissRequest = onDismissEarthMenu,
            ) {
                if (canUseLiveEarth) {
                    DropdownMenuItem(
                        text = { Text(if (isLiveEarthActive) "切到轻简卡片" else "切到实景地球") },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isLiveEarthActive) Icons.Rounded.Map else Icons.Rounded.Public,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            onDismissEarthMenu()
                            onToggleEarthCard()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("出行与旅途陪伴") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.FlightTakeoff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = onOpenTravelPlanSheet,
                )
                DropdownMenuItem(
                    text = { Text("刷新实景地球") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = onForceRefreshEarth,
                )
            }
        }
    }
}

@Composable
private fun MapTopGpsHudBar(
    telemetry: LocationLiveTelemetry,
    snapshot: LocationSnapshot?,
    isUploading: Boolean,
    isStealthActive: Boolean,
    onUploadLocationNow: () -> Unit,
    onOpenPrivacySheet: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    var liveNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(snapshot?.capturedAt, telemetry.lastSyncedAtMs) {
        liveNowMs = System.currentTimeMillis()
        while (true) {
            delay(15_000L)
            liveNowMs = System.currentTimeMillis()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.frostedCardStrong)
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LiveGpsStatusChip(
            telemetry = telemetry.copy(isUploading = isUploading),
            snapshot = snapshot,
            nowMs = liveNowMs,
            onClick = onOpenPrivacySheet,
            modifier = Modifier.weight(1f),
        )
        QuickLocationUploadButton(
            isUploading = isUploading,
            enabled = !isStealthActive,
            onClick = onUploadLocationNow,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeSceneStageContent(
    state: MapStageUiState,
    bottomClearance: androidx.compose.ui.unit.Dp,
    onRefreshScene: () -> Unit,
    onOpenIndoor: () -> Unit,
    onTriggerAction: (String) -> Unit,
    onSendChat: (String) -> Unit,
) {
    val colors = BotanicalTheme.colors
    var chatInput by remember { mutableStateOf("") }
    val scene = state.sceneState

    Column(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f)
            .padding(bottom = bottomClearance),
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "native_scene_card") {
                GlassCard(containerColor = colors.frostedCardStrong) {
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
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = colors.warmLamp,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "${state.roleName}的此刻场景",
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.textPrimary,
                            )
                        }
                        CompactCircleIconButton(onClick = onRefreshScene) {
                            if (state.isSceneLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accentPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "刷新场景",
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(CardHeaderRhythmSpec.CircleIconGlyphSize),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(CardHeaderRhythmSpec.HeaderToBodySpacing))

                    val locationPath = listOf(
                        scene?.worldName.orEmpty(),
                        scene?.placeName.orEmpty().ifBlank { state.presence.placeName },
                        scene?.roomName.orEmpty().ifBlank { state.presence.room },
                    ).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "陪伴空间" }

                    Text(
                        text = locationPath,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                    )

                    val atmosphere = listOf(
                        scene?.timeLabel.orEmpty().ifBlank { state.presence.localTimeDisplay },
                        scene?.weatherLabel.orEmpty().ifBlank { state.presence.weather.label },
                        scene?.characterMood.orEmpty().ifBlank { state.presence.moodLabel },
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    if (atmosphere.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = atmosphere,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = scene?.narrative?.ifBlank { null }
                            ?: state.presence.shortQuote.ifBlank { "光线柔和地落在窗边，${state.roleName}正在安静地等你。" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    val actions = scene?.actions.orEmpty().ifEmpty {
                        listOf("泡杯热茶", "窗边看雨", "靠过来休息", "聊会儿天")
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        actions.forEach { action ->
                            AssistChip(
                                onClick = { onTriggerAction(action) },
                                shape = RoundedCornerShape(12.dp),
                                label = { Text(action, maxLines = 1, softWrap = false) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onOpenIndoor,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.accentBorder),
                    ) {
                        Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("查看室内平面图", maxLines = 1, softWrap = false)
                    }
                }
            }

            if (state.sceneChatMessages.isNotEmpty()) {
                item(key = "scene_chat_history_tab") {
                    SceneChatHistoryCard(
                        roleName = state.roleName,
                        messages = state.sceneChatMessages,
                    )
                }
            }
        }

        SceneLightChatBar(
            roleName = state.roleName,
            chatInput = chatInput,
            isSending = state.isSendingSceneChat,
            onChatInputChange = { chatInput = it },
            onSend = {
                val clean = chatInput.trim()
                if (clean.isNotBlank()) {
                    onSendChat(clean)
                    chatInput = ""
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IndoorStageContent(
    state: MapStageUiState,
    bottomClearance: androidx.compose.ui.unit.Dp,
    onRefreshScene: () -> Unit,
    onInviteToRoom: (IndoorRoomLayout, String) -> Unit,
    onTriggerAction: (String) -> Unit,
    onSendChat: (String) -> Unit,
) {
    val colors = BotanicalTheme.colors
    var chatInput by remember { mutableStateOf("") }
    val scene = state.sceneState

    Column(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f)
            .padding(bottom = bottomClearance),
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "stage_card") {
                GlassCard(containerColor = colors.frostedCardStrong) {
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
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = colors.warmLamp,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "${state.roleName}的室内空间",
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.textPrimary,
                            )
                        }
                        CompactCircleIconButton(onClick = onRefreshScene) {
                            if (state.isSceneLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accentPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "刷新空间",
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(CardHeaderRhythmSpec.CircleIconGlyphSize),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(CardHeaderRhythmSpec.HeaderToBodySpacing))

                    if (scene != null) {
                        val locationPath = listOf(scene.worldName, scene.placeName, scene.roomName)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                            .ifBlank { state.presence.room.ifBlank { "客厅" } }
                        Text(
                            text = locationPath,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                        )
                        val atmosphere = listOf(scene.timeLabel, scene.weatherLabel, scene.characterMood)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        if (atmosphere.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = atmosphere,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = scene.narrative.ifBlank {
                                state.presence.shortQuote.ifBlank { "房间里灯光很柔和，${state.roleName}正在安静等你。" }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                    } else {
                        Text(
                            text = state.sceneError ?: "点击任意房间可查看陈设或邀请${state.roleName}过来陪伴",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    IndoorFloorplanCanvas(
                        roleName = state.roleName,
                        companionAvatarUrl = state.presence.avatarUrl,
                        customAvatarPath = state.settings.customAvatarPath,
                        currentRoomName = scene?.roomName?.ifBlank { state.presence.room } ?: state.presence.room,
                        currentRoomId = scene?.roomId.orEmpty(),
                        currentFloorId = scene?.floorId.orEmpty(),
                        activeSpaceId = scene?.activeSpaceId.orEmpty(),
                        liveSceneCaption = scene?.narrative.orEmpty(),
                        spaces = scene?.indoorSpaces.orEmpty(),
                        fallbackBackdropUrl = scene?.backdropImageUrl.orEmpty(),
                        isBusy = state.isSceneLoading,
                        onInviteToRoom = onInviteToRoom,
                    )

                    val actions = scene?.actions.orEmpty().ifEmpty {
                        listOf("泡杯热茶", "窗边看雨", "靠过来休息", "聊会儿天")
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        actions.forEach { action ->
                            AssistChip(
                                onClick = { onTriggerAction(action) },
                                shape = RoundedCornerShape(12.dp),
                                label = { Text(action, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
            }

            if (state.sceneChatMessages.isNotEmpty()) {
                item(key = "scene_chat_history") {
                    SceneChatHistoryCard(
                        roleName = state.roleName,
                        messages = state.sceneChatMessages,
                    )
                }
            }
        }

        SceneLightChatBar(
            roleName = state.roleName,
            chatInput = chatInput,
            isSending = state.isSendingSceneChat,
            onChatInputChange = { chatInput = it },
            onSend = {
                val clean = chatInput.trim()
                if (clean.isNotBlank()) {
                    onSendChat(clean)
                    chatInput = ""
                }
            },
        )
    }
}

@Composable
private fun SceneChatHistoryCard(
    roleName: String,
    messages: List<SceneChatMessage>,
) {
    val colors = BotanicalTheme.colors
    GlassCard {
        Text(
            text = "室内轻聊记录",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textSecondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            messages.forEach { msg ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (msg.isUser) colors.accentSoft else colors.surfaceElevated,
                            )
                            .border(
                                1.dp,
                                if (msg.isUser) colors.accentBorder else colors.hairlineRim,
                                RoundedCornerShape(16.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = if (msg.isUser) msg.text else "$roleName：${msg.text}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneLightChatBar(
    roleName: String,
    chatInput: String,
    isSending: Boolean,
    onChatInputChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        color = colors.frostedCardStrong,
        border = BorderStroke(1.dp, colors.hairlineRim),
        shadowElevation = if (colors.isDark) 3.dp else 1.5.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = chatInput,
                onValueChange = onChatInputChange,
                placeholder = { Text("在房间里轻声对${roleName}说…") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onSend,
                enabled = !isSending && chatInput.isNotBlank(),
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.accentPrimary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "发送轻聊",
                        tint = colors.accentPrimary,
                    )
                }
            }
        }
    }
}

internal fun shouldApplyGlobeAlphaLayer(globeAlpha: Float): Boolean = globeAlpha < 0.999f

private fun colorToHexRgb(color: Color): String =
    String.format(java.util.Locale.US, "#%06X", color.toArgb() and 0xFFFFFF)
