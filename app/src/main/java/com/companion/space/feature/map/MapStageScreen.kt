package com.companion.space.feature.map

import com.companion.space.ui.components.LocationAction
import com.companion.space.ui.components.rememberLocationRequest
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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.location.LocationHudFormatter
import com.companion.space.core.location.LocationLiveTelemetry
import kotlin.math.roundToInt
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.feature.home.TravelPlanSheet
import com.companion.space.ui.components.CardHeaderRhythmSpec
import com.companion.space.ui.components.FloatingNavIslandMetrics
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
import androidx.compose.foundation.shape.CircleShape

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MapStageScreen(
    onNavigateToCottage: () -> Unit = {},
    onCloseMapView: () -> Unit = {},
    viewModel: MapStageViewModel = hiltViewModel(),
    useNavigationRail: Boolean = false,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val retainedWebHost = LocalRetainedMapWebViewHost.current
    val retainedWebState = retainedWebHost?.state?.collectAsStateWithLifecycle()?.value
        ?: RetainedMapWebState()
    var showPlacesSheet by rememberSaveable { mutableStateOf(false) }
    var showTravelPlanSheet by rememberSaveable { mutableStateOf(false) }
    var showEarthMenu by remember { mutableStateOf(false) }
    var gpsOverlayState by remember { mutableStateOf(MapGpsHudPolicy.GpsOverlayState()) }

    fun collapseGpsOverlay(trigger: GpsOverlayCollapseTrigger) {
        gpsOverlayState = MapGpsHudPolicy.reduceOverlayCollapse(gpsOverlayState, trigger)
    }
    var pendingFilePathCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val islandHeight = if (useNavigationRail) 0.dp else FloatingNavIslandMetrics.bottomClearance(LocalDensity.current.fontScale)
    val mapBottomInset = navBarBottom + islandHeight
    val nativeCardListState = rememberLazyListState()
    val effectiveUploadingLocation = state.isUploadingLocation || state.locationTelemetry.isUploading
    val isStealthActive = state.settings.isLocationStealthActive()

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

    val requestLocation = rememberLocationRequest(state.settings.pairingId) { action, granted ->
        if (action !is LocationAction.Select || action.mode != LocationShareMode.OFF) {
            viewModel.onLocationPermissionResult(granted)
        }
        if (granted) {
            when (action) {
                LocationAction.Check -> Unit
                LocationAction.UploadOnce -> viewModel.uploadLocationNow()
                is LocationAction.Select -> viewModel.setLocationShareMode(action.mode)
            }
        }
    }

    fun requestLocationPermission() = requestLocation(LocationAction.UploadOnce)

    val canonicalMapTheme = remember(colors.isDark) {
        RetainedMapWebViewHelper.resolveCanonicalMapTheme(isDark = colors.isDark)
    }
    androidx.compose.runtime.SideEffect {
        viewModel.updateLastDarkTheme(colors.isDark)
    }

    fun forceRefreshLiveEarth() {
        val url = state.authenticatedMapUrl
        viewModel.updateLastDarkTheme(colors.isDark)
        if (retainedWebHost != null && !url.isNullOrBlank()) {
            val themedUrl = com.companion.space.core.network.SafeWebViewProxyHelper.withEmbedTheme(
                rawUrl = url,
                canonicalTheme = canonicalMapTheme,
            )
            viewModel.openLiveEarthWebMap()
            if (themedUrl != url) {
                viewModel.refreshMapUrl(colors.isDark)
            }
            retainedWebHost.manualRecoverRenderer(
                rawUrl = themedUrl,
                validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                primeCookiesOnIo = viewModel::primeMapSessionCookies,
            )
        } else {
            viewModel.retryLiveWebMap()
        }
    }

    fun openEarth() {
        if (retainedWebState.isRendererLost) forceRefreshLiveEarth()
        else viewModel.openLiveEarthWebMap()
    }

    val showLiveGlobeLayer = retainedWebHost != null &&
        state.shouldRenderLiveWebMap &&
        retainedWebState.isMapReady &&
        !retainedWebState.isWebGlUnsupported &&
        !retainedWebState.isRendererLost &&
        retainedWebState.inlineError == null

    val gpsOverlayExpanded = MapGpsHudPolicy.shouldShowExpandedOverlay(
        showLiveGlobeLayer = showLiveGlobeLayer,
        isExpandedInLiveGlobe = gpsOverlayState.isExpanded,
    )
    val anyModalSheetOpen = state.isPrivacySheetOpen || showPlacesSheet || showTravelPlanSheet
    val gpsOverlayBackEnabled = MapGpsHudPolicy.shouldActivateDismissScrimAndBackIntercept(
        showLiveGlobeLayer = showLiveGlobeLayer,
        isExpandedInLiveGlobe = gpsOverlayState.isExpanded,
        isAnyModalSheetOpen = anyModalSheetOpen,
    )

    // Keep crossfade alpha as State<Float> read inside graphicsLayer draw phase -> zero 60fps recomposition!
    val globeAlphaState = animateFloatAsState(
        targetValue = if (showLiveGlobeLayer) 1f else 0f,
        animationSpec = BotanicalMotion.effectsDefault(),
        label = "live_globe_crossfade",
    )
    val needsGlobeAlphaLayer by remember {
        androidx.compose.runtime.derivedStateOf { shouldApplyGlobeAlphaLayer(globeAlphaState.value) }
    }

    // Predictive back & WebView modal back-stack:
    // 1) If LiveGlobeExpandedGpsOverlay is expanded, system Back collapses it first via a dedicated
    //    CompanionPredictiveBackHandler with its own visual state so Predictive Back never peels
    //    the entire map screen or exits early.
    // 2) When the live WebView is visible, give window.__MC_HANDLE_BACK__() first chance to close
    //    lightbox, #7 postcard, tool drawer, or search dropdown without exiting the map!
    // 3) Otherwise return smoothly from Scene/Indoor sub-stage to the primary Map view,
    //    or delegate cleanly to NavHost back when already at Map root.
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var bypassWebBack by remember { mutableStateOf(false) }
    val canApplyWebBack by rememberUpdatedState(
        showLiveGlobeLayer && !gpsOverlayExpanded && !anyModalSheetOpen && !showEarthMenu,
    )
    LaunchedEffect(bypassWebBack) {
        if (bypassWebBack) {
            backDispatcher?.onBackPressed()
            bypassWebBack = false
        }
    }
    val mapBackVisualState = rememberPredictiveBackState()
    val mapBackTransform = rememberPredictiveBackTransform(mapBackVisualState)
    val gpsOverlayBackVisualState = rememberPredictiveBackState()
    CompanionPredictiveBackHandler(
        enabled = !bypassWebBack &&
            !anyModalSheetOpen &&
            !gpsOverlayBackEnabled &&
            (showLiveGlobeLayer || state.selectedSegment != MapTopSegment.MAP),
        state = mapBackVisualState,
    ) {
        if (gpsOverlayExpanded) {
            collapseGpsOverlay(GpsOverlayCollapseTrigger.SYSTEM_BACK)
            return@CompanionPredictiveBackHandler
        }
        if (showLiveGlobeLayer) {
            retainedWebHost.tryHandleWebBack { consumed ->
                if (!consumed && canApplyWebBack) {
                    if (state.selectedSegment != MapTopSegment.MAP) {
                        viewModel.selectTopSegment(MapTopSegment.MAP, isLiveWebViewActive = true)
                        retainedWebHost.switchWebViewMode(MapTopSegment.MAP.webViewKey)
                    } else {
                        bypassWebBack = true
                    }
                }
            }
        } else if (state.selectedSegment != MapTopSegment.MAP) {
            viewModel.selectTopSegment(MapTopSegment.MAP, isLiveWebViewActive = false)
        }
    }
    CompanionPredictiveBackHandler(
        enabled = gpsOverlayBackEnabled,
        state = gpsOverlayBackVisualState,
    ) {
        collapseGpsOverlay(GpsOverlayCollapseTrigger.SYSTEM_BACK)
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
    // Sends canonical Map WebUI theme IDs (`courtyard` light / `night` dark) plus accent tokens only,
    // clearing stale inline canvas/text tokens so all 6 frontend themes retain their authentic palettes.
    val accentHex = remember(colors.accentPrimary) { colorToHexRgb(colors.accentPrimary) }
    val accentSoftHex = remember(colors.accentSoft) { colorToHexRgb(colors.accentSoft) }
    LaunchedEffect(
        colors.isDark,
        canonicalMapTheme,
        accentHex,
        accentSoftHex,
        retainedWebState.isMapReady,
        state.authenticatedMapUrl,
    ) {
        if (retainedWebHost != null && retainedWebState.isMapReady) {
            viewModel.updateLastDarkTheme(colors.isDark)
            retainedWebHost.applyThemeLive(
                isDark = colors.isDark,
                accentHex = accentHex,
                accentSoftHex = accentSoftHex,
                embedTheme = canonicalMapTheme,
            )
        } else if (
            state.authenticatedMapUrl.isNullOrBlank() ||
            !com.companion.space.core.network.SafeWebViewProxyHelper.hasExpectedEmbedTheme(
                state.authenticatedMapUrl,
                canonicalMapTheme,
            )
        ) {
            viewModel.refreshMapUrl(colors.isDark)
        } else {
            viewModel.updateLastDarkTheme(colors.isDark)
        }
    }

    // Bind native JS bridge callbacks while MapStageScreen is active (including 1:1 onViewChanged,
    // navigateToCottage / closeMapView, co-build room updates, and native file chooser).
    // Uses rememberUpdatedState + live permission check so granting permission never invokes a
    // stale closure, and unbinds ALL Activity-scoped callbacks in onDispose to prevent ViewModel leaks.
    val liveMapVisible by rememberUpdatedState(showLiveGlobeLayer)
    val latestHasLocationPermission by rememberUpdatedState(state.hasLocationPermission)
    val latestRequestLocationPermission by rememberUpdatedState(::requestLocationPermission)
    val latestWebFileChooserLauncher by rememberUpdatedState(webFileChooserLauncher)
    val latestOnNavigateToCottage by rememberUpdatedState(onNavigateToCottage)
    val latestOnCloseMapView by rememberUpdatedState(onCloseMapView)
    DisposableEffect(retainedWebHost, viewModel, retainedWebState.sessionEpoch) {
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
            onViewChanged = { if (liveMapVisible) viewModel.syncSegmentFromWebView(it) },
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
            // Let Chromium stream /map/* JS, 3D .glb models, and map tiles natively via HTTP/2 &
            // disk cache using the flushed HttpOnly mc_map_sid cookie (zero JVM heap OOM buffering).
            webResourceInterceptor = null,
            onRecoverAuthOnIo = viewModel::recoverMapAuthOn401,
            onNavigateToCottage = { latestOnNavigateToCottage() },
            onCloseMapView = { latestOnCloseMapView() },
        )
        onDispose {
            retainedWebHost?.unbindScreenCallbacks()
            runCatching { pendingFilePathCallback?.onReceiveValue(null) }
            pendingFilePathCallback = null
        }
    }

    // Track screen visibility so background LMKD WebGL2 renderer kills stay zero-RAM until return,
    // and ensure any expanded live-globe GPS overlay collapses cleanly when leaving the screen.
    val wantsEarth = state.shouldRenderLiveWebMap && !retainedWebState.isWebGlUnsupported
    DisposableEffect(retainedWebHost, retainedWebState.sessionEpoch, wantsEarth) {
        retainedWebHost?.setScreenVisible(wantsEarth)
        onDispose {
            collapseGpsOverlay(GpsOverlayCollapseTrigger.LEAVE_SCREEN)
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
    LaunchedEffect(retainedWebHost, retainedWebState.sessionEpoch, mapUrl, wantsEarth, state.webMapRefreshKey) {
        if (retainedWebHost != null && wantsEarth && !mapUrl.isNullOrBlank()) {
            retainedWebHost.ensureLoaded(
                rawUrl = mapUrl,
                validateUrlOnIo = viewModel::validateRoomUrlOnIo,
                primeCookiesOnIo = viewModel::primeMapSessionCookies,
                forceReload = false,
            )
        }
    }

    // The native card can change all three tabs while the retained document is hidden.
    LaunchedEffect(showLiveGlobeLayer, retainedWebState.sessionEpoch) {
        gpsOverlayState = MapGpsHudPolicy.reduceLiveGlobeVisibilityChange(
            current = gpsOverlayState,
            showLiveGlobeLayer = showLiveGlobeLayer,
        )
        if (showLiveGlobeLayer) {
            retainedWebHost?.switchWebViewMode(state.selectedSegment.webViewKey)
        }
    }

    // Automatically collapse the expanded live-globe GPS overlay on any top-tab / WebView segment switch
    // (地图 <-> 场景 <-> 室内) so the GPS strip never floats above Scene or Indoor views.
    LaunchedEffect(state.selectedSegment) {
        collapseGpsOverlay(GpsOverlayCollapseTrigger.TAB_SWITCH)
    }

    // Gently auto-collapse the expanded live-globe GPS overlay once an explicit upload finishes
    // (after a brief beat so the user sees the fresh "刚刚同步" confirmation).
    LaunchedEffect(gpsOverlayState.pendingCollapseAfterUpload, effectiveUploadingLocation) {
        if (!gpsOverlayState.pendingCollapseAfterUpload) {
            if (gpsOverlayState.sawUploadInProgress) {
                gpsOverlayState = gpsOverlayState.copy(sawUploadInProgress = false)
            }
            return@LaunchedEffect
        }
        if (effectiveUploadingLocation) {
            gpsOverlayState = gpsOverlayState.copy(sawUploadInProgress = true)
        } else if (gpsOverlayState.sawUploadInProgress) {
            delay(850L)
            collapseGpsOverlay(GpsOverlayCollapseTrigger.UPLOAD_COMPLETED)
        } else {
            delay(1_200L)
            if (!effectiveUploadingLocation) {
                collapseGpsOverlay(GpsOverlayCollapseTrigger.UPLOAD_COMPLETED)
            }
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
            } else if (event == Lifecycle.Event.ON_STOP) {
                collapseGpsOverlay(GpsOverlayCollapseTrigger.LEAVE_SCREEN)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            collapseGpsOverlay(GpsOverlayCollapseTrigger.LEAVE_SCREEN)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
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
            .windowInsetsPadding(
                WindowInsets.statusBars
                    .union(WindowInsets.displayCutout)
                    .union(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(start = if (useNavigationRail) FloatingNavIslandMetrics.railWidth else 0.dp),
    ) {
        // Allow the native header to wrap before measuring the remaining viewport.
        UnifiedLocationHeaderBar(
            selectedSegment = state.selectedSegment,
            onSelectSegment = { segment ->
                collapseGpsOverlay(GpsOverlayCollapseTrigger.TAB_SWITCH)
                viewModel.selectTopSegment(segment, isLiveWebViewActive = showLiveGlobeLayer)
                if (showLiveGlobeLayer) {
                    retainedWebHost?.switchWebViewMode(segment.webViewKey)
                }
            },
            precision = state.locationSnapshot?.addressPrecision ?: "district",
            isSharingActive = state.isLocationSharingActive,
            isStealthActive = isStealthActive,
            onOpenPrivacySheet = {
                collapseGpsOverlay(GpsOverlayCollapseTrigger.OPEN_PRIVACY_SHEET)
                viewModel.openPrivacySheet()
            },
            isLiveEarthActive = showLiveGlobeLayer,
            canUseLiveEarth = retainedWebHost != null && state.isMapWebAvailable && !retainedWebState.isWebGlUnsupported,
            onToggleEarthCard = {
                collapseGpsOverlay(GpsOverlayCollapseTrigger.EXIT_LIVE_GLOBE)
                if (showLiveGlobeLayer) {
                    viewModel.switchToNativeDualCityCard()
                } else {
                    openEarth()
                }
            },
            showEarthMenu = showEarthMenu,
            onOpenEarthMenu = {
                collapseGpsOverlay(GpsOverlayCollapseTrigger.OPEN_HEADER_MENU)
                showEarthMenu = true
            },
            onDismissEarthMenu = { showEarthMenu = false },
            onForceRefreshEarth = {
                showEarthMenu = false
                collapseGpsOverlay(GpsOverlayCollapseTrigger.OPEN_HEADER_MENU)
                forceRefreshLiveEarth()
            },
            onOpenTravelPlanSheet = {
                showEarthMenu = false
                collapseGpsOverlay(GpsOverlayCollapseTrigger.OPEN_HEADER_MENU)
                showTravelPlanSheet = true
            },
            showCompactGpsPill = MapGpsHudPolicy.shouldShowCompactHeaderPill(showLiveGlobeLayer),
            isGpsHudExpanded = gpsOverlayExpanded,
            gpsTelemetry = state.locationTelemetry,
            gpsSnapshot = state.locationSnapshot,
            isUploadingLocation = effectiveUploadingLocation,
            onToggleGpsHud = {
                gpsOverlayState = MapGpsHudPolicy.reduceOverlayToggle(
                    current = gpsOverlayState,
                    showLiveGlobeLayer = showLiveGlobeLayer,
                )
            },
        )
        // Native fallback cards keep the full GPS telemetry HUD bar directly visible inline.
        if (MapGpsHudPolicy.shouldShowInlineFullBar(showLiveGlobeLayer)) {
            MapTopGpsHudBar(
                telemetry = state.locationTelemetry,
                snapshot = state.locationSnapshot,
                isUploading = effectiveUploadingLocation,
                isStealthActive = isStealthActive,
                onUploadLocationNow = {
                    if (!state.hasLocationPermission) {
                        requestLocationPermission()
                    } else {
                        viewModel.uploadLocationNow()
                    }
                },
                onOpenPrivacySheet = viewModel::openPrivacySheet,
            )
        }
        HorizontalDivider(color = colors.hairlineRim.copy(alpha = 0.7f), thickness = 0.75.dp)

        state.actionFeedback?.let { feedback ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                shape = MaterialTheme.shapes.small,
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
            if (retainedWebHost != null && wantsEarth && retainedWebState.health != MapWebViewHealth.ERROR) {
                var containerRef by remember { mutableStateOf<MapWebViewHostFrameLayout?>(null) }
                DisposableEffect(retainedWebHost, retainedWebState.sessionEpoch) {
                    onDispose {
                        containerRef?.let { retainedWebHost.detachFrom(it) }
                    }
                }
                // Reserve the island and its fade inset. The WebView owns its entire touch area.
                val webViewContainerModifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = mapBottomInset)
                    .zIndex(if (showLiveGlobeLayer) 2f else 0f)
                    .let { base ->
                        if (needsGlobeAlphaLayer) {
                            base.graphicsLayer { alpha = globeAlphaState.value }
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

            // Transparent tap-outside scrim mounted strictly while LiveGlobeExpandedGpsOverlay
            // is expanded (zIndex 3f above WebView, beneath overlay at zIndex 4f). Keeps WebView
            // bounds untouched (0 WebGL2 surface resize) and removes zero-overhead when collapsed.
            if (gpsOverlayExpanded) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(3f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClickLabel = "收起定位详情",
                        ) {
                            collapseGpsOverlay(GpsOverlayCollapseTrigger.SCRIM_TAP)
                        },
                )
            }

            // Expandable GPS HUD overlay in live 3D Earth mode: animates with spring physics
            // right beneath the header without ever resizing the live WebGL2 surface.
            LiveGlobeExpandedGpsOverlay(
                visible = gpsOverlayExpanded,
                telemetry = state.locationTelemetry,
                snapshot = state.locationSnapshot,
                isUploading = effectiveUploadingLocation,
                isStealthActive = isStealthActive,
                onUploadLocationNow = {
                    if (!state.hasLocationPermission) {
                        requestLocationPermission()
                    } else {
                        gpsOverlayState = gpsOverlayState.copy(pendingCollapseAfterUpload = true)
                        viewModel.uploadLocationNow()
                    }
                },
                onOpenPrivacySheet = {
                    collapseGpsOverlay(GpsOverlayCollapseTrigger.OPEN_PRIVACY_SHEET)
                    viewModel.openPrivacySheet()
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .zIndex(4f),
            )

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
                                bottom = if (useNavigationRail) mapBottomInset + 20.dp else 116.dp + navBarBottom,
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
                                        shape = MaterialTheme.shapes.small,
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
                                                    .clip(CircleShape),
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
                                        shape = MaterialTheme.shapes.small,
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
                                        shape = MaterialTheme.shapes.small,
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
                                        shape = MaterialTheme.shapes.small,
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
                                    gatewayBaseUrl = state.gatewayBaseUrl.takeIf { state.isPaired },
                                    pairingId = state.settings.pairingId,
                                    allowExternalTiles = state.settings.externalMapTiles && !state.settings.isLocationStealthActive(),
                                    tileLoader = viewModel.tileLoader,
                                    showOpenEarthPill = state.isMapWebAvailable && !retainedWebState.isWebGlUnsupported,
                                    showRefreshLiveMapChip = state.isMapWebAvailable && retainedWebState.inlineError != null,
                                    requestedSubView = state.nativeCardSubViewRequest,
                                    onConsumeRequestedSubView = viewModel::consumeNativeCardSubViewRequest,
                                    onOpenLiveEarth = ::openEarth,
                                    onOpenIndoorStage = {
                                        viewModel.selectTopSegment(MapTopSegment.INDOOR, isLiveWebViewActive = false)
                                    },
                                    onRefreshLiveMap = ::forceRefreshLiveEarth,
                                    onRefreshPresence = viewModel::refreshPresenceAndMap,
                                    onRequestLocationPermission = { requestLocation(LocationAction.Check) },
                                )
                            }
                        }
                    }

                    MapTopSegment.SCENE -> {
                        NativeSceneStageContent(
                            state = state,
                            bottomClearance = if (useNavigationRail) mapBottomInset else 96.dp + navBarBottom,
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
                            bottomClearance = if (useNavigationRail) mapBottomInset else 96.dp + navBarBottom,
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
                    onToggleSharing = { enabled ->
                        requestLocation(LocationAction.Select(if (enabled) LocationShareMode.FOREGROUND_ONLY else LocationShareMode.OFF))
                    },
                    onSelectLocationMode = { requestLocation(LocationAction.Select(it)) },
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
                    onRequestLocationPermission = { requestLocation(LocationAction.Check) },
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
                            text = "在当前地图场景里轻聊，记忆保存以小屋回执为准",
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
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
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
            onEditPlan = viewModel::editTripPlan,
            onResolveConflict = viewModel::resolveTripPlan,
            onSelectReactionMode = viewModel::setTravelReactionMode,
            onReplayPendingQueue = viewModel::replayPendingTravelQueue,
            onDismiss = { showTravelPlanSheet = false },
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
    onTriggerAction: (com.companion.space.core.model.SceneAction) -> Unit,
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
                    val actions = scene?.actions.orEmpty()
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        actions.forEach { action ->
                            AssistChip(
                                onClick = { onTriggerAction(action) },
                                shape = MaterialTheme.shapes.small,
                                label = { Text(action.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onOpenIndoor,
                        shape = MaterialTheme.shapes.small,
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
    onTriggerAction: (com.companion.space.core.model.SceneAction) -> Unit,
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

                    val actions = scene?.actions.orEmpty()
                    Spacer(modifier = Modifier.height(12.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        actions.forEach { action ->
                            AssistChip(
                                onClick = { onTriggerAction(action) },
                                shape = MaterialTheme.shapes.small,
                                label = { Text(action.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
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
) = MapStageSceneChatHistoryCard(roleName = roleName, messages = messages)

/**
 * Triggers that cleanly collapse [LiveGlobeExpandedGpsOverlay] in live 3D Earth mode.
 */
internal enum class GpsOverlayCollapseTrigger {
    SCRIM_TAP,
    SYSTEM_BACK,
    TAB_SWITCH,
    EXIT_LIVE_GLOBE,
    LEAVE_SCREEN,
    OPEN_PRIVACY_SHEET,
    OPEN_HEADER_MENU,
    UPLOAD_COMPLETED,
}

/**
 * Pure JVM-testable state, responsiveness, and formatting policy for the collapsible live-globe
 * GPS HUD strip in [MapStageScreen].
 */
internal object MapGpsHudPolicy {
    const val ICON_ONLY_PRIVACY_WIDTH_THRESHOLD_DP: Float = 384f
    const val ICON_ONLY_PRIVACY_FONT_SCALE_THRESHOLD: Float = 1.15f

    data class GpsOverlayState(
        val isExpanded: Boolean = false,
        val pendingCollapseAfterUpload: Boolean = false,
        val sawUploadInProgress: Boolean = false,
    )

    /** Inline full GPS HUD strip stays directly mounted in native fallback card mode. */
    fun shouldShowInlineFullBar(showLiveGlobeLayer: Boolean): Boolean = !showLiveGlobeLayer

    /** Compact GPS status pill mounts in the 48dp top bar whenever live 3D Earth is visible. */
    fun shouldShowCompactHeaderPill(showLiveGlobeLayer: Boolean): Boolean = showLiveGlobeLayer

    /** Expandable GPS overlay opens on tap only while live 3D Earth is active. */
    fun shouldShowExpandedOverlay(
        showLiveGlobeLayer: Boolean,
        isExpandedInLiveGlobe: Boolean,
    ): Boolean = showLiveGlobeLayer && isExpandedInLiveGlobe

    /**
     * Activates the transparent tap-outside dismissal scrim (`zIndex(3f)`) and dedicated
     * [CompanionPredictiveBackHandler] only while the live-globe GPS overlay is expanded and
     * no modal bottom sheet owns the back stack.
     */
    fun shouldActivateDismissScrimAndBackIntercept(
        showLiveGlobeLayer: Boolean,
        isExpandedInLiveGlobe: Boolean,
        isAnyModalSheetOpen: Boolean = false,
    ): Boolean = shouldShowExpandedOverlay(
        showLiveGlobeLayer = showLiveGlobeLayer,
        isExpandedInLiveGlobe = isExpandedInLiveGlobe,
    ) && !isAnyModalSheetOpen

    fun reduceOverlayToggle(
        current: GpsOverlayState,
        showLiveGlobeLayer: Boolean,
    ): GpsOverlayState {
        if (!showLiveGlobeLayer) return GpsOverlayState()
        return GpsOverlayState(
            isExpanded = !current.isExpanded,
            pendingCollapseAfterUpload = false,
            sawUploadInProgress = false,
        )
    }

    fun reduceOverlayCollapse(
        current: GpsOverlayState,
        @Suppress("UNUSED_PARAMETER") trigger: GpsOverlayCollapseTrigger,
    ): GpsOverlayState = if (
        !current.isExpanded &&
        !current.pendingCollapseAfterUpload &&
        !current.sawUploadInProgress
    ) {
        current
    } else {
        GpsOverlayState()
    }

    fun reduceSegmentChange(
        current: GpsOverlayState,
        previousSegment: MapTopSegment,
        nextSegment: MapTopSegment,
    ): GpsOverlayState = if (previousSegment != nextSegment) {
        reduceOverlayCollapse(current, GpsOverlayCollapseTrigger.TAB_SWITCH)
    } else {
        current
    }

    fun reduceLiveGlobeVisibilityChange(
        @Suppress("UNUSED_PARAMETER") current: GpsOverlayState,
        @Suppress("UNUSED_PARAMETER") showLiveGlobeLayer: Boolean,
    ): GpsOverlayState = GpsOverlayState()

    /**
     * Switches the header privacy chip to its circular icon-only form on narrow screens (<384dp)
     * or enlarged font scales (>=1.15x) when the compact GPS pill shares the 48dp header, ensuring
     * the 3-segment switcher (`地图 | 场景 | 室内`) never squeezes or truncates on 360dp devices.
     */
    fun shouldUseIconOnlyPrivacyBadge(
        availableWidthDp: Float,
        fontScale: Float,
        showCompactGpsPill: Boolean,
    ): Boolean = showCompactGpsPill && (
        availableWidthDp < ICON_ONLY_PRIVACY_WIDTH_THRESHOLD_DP ||
            fontScale >= ICON_ONLY_PRIVACY_FONT_SCALE_THRESHOLD
    )

    fun formatCompactPillLabel(
        telemetry: LocationLiveTelemetry,
        snapshot: LocationSnapshot?,
        isUploading: Boolean,
        isStealthActive: Boolean,
    ): String {
        if (isUploading || telemetry.isUploading) return "上报中"
        if (isStealthActive) return "隐身"
        if (!telemetry.isOnline) return "离线"
        val effectiveAccuracy = telemetry.accuracyMeters?.takeIf { it > 0f }
            ?: snapshot?.accuracyM?.toFloat()?.takeIf { it > 0f }
        if (effectiveAccuracy != null) {
            return if (effectiveAccuracy >= 1000f) {
                String.format(java.util.Locale.US, "±%.1fkm", effectiveAccuracy / 1000f)
            } else {
                "±${effectiveAccuracy.roundToInt().coerceAtLeast(1)}m"
            }
        }
        return if (telemetry.isVpnConnected) "已连" else "定位"
    }

    fun buildCompactPillContentDescription(
        telemetry: LocationLiveTelemetry,
        snapshot: LocationSnapshot?,
        nowMs: Long,
        isUploading: Boolean,
        isStealthActive: Boolean,
        isExpanded: Boolean,
    ): String {
        val statusLine = LocationHudFormatter.formatStatusLine(
            telemetry = telemetry.copy(isUploading = isUploading),
            snapshot = snapshot,
            nowMs = nowMs,
        )
        val stealthPrefix = if (isStealthActive) "隐身守护中 · " else ""
        val actionHint = if (isExpanded) "点击收起定位详情" else "点击展开定位详情与立即上报"
        return "定位状态：$stealthPrefix$statusLine，$actionHint"
    }
}

internal fun shouldApplyGlobeAlphaLayer(globeAlpha: Float): Boolean = globeAlpha < 0.999f

private fun colorToHexRgb(color: Color): String =
    String.format(java.util.Locale.US, "#%06X", color.toArgb() and 0xFFFFFF)
