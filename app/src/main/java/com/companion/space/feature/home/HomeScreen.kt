package com.companion.space.feature.home

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalDensity
import com.companion.space.ui.components.LocationAction
import com.companion.space.ui.components.rememberLocationRequest
import com.companion.space.core.model.LocationShareMode
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.companion.space.core.location.LocationLiveTelemetry
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.DualCityResonanceResolver
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TourFogProgressCalculator
import com.companion.space.core.model.TravelLiveSnapshot
import com.companion.space.core.search.HomeQuickSignal
import com.companion.space.feature.map.PlacesSheet
import com.companion.space.feature.map.PrivacyPreviewBottomSheet
import com.companion.space.feature.settings.HomeSearchIconButton
import com.companion.space.ui.components.CardHeaderRhythmSpec
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionAvatar
import com.companion.space.ui.components.DistancePill
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.components.LiveGpsStatusChip
import com.companion.space.ui.components.PrivacyBadge
import com.companion.space.ui.components.QuickLocationUploadButton
import com.companion.space.ui.theme.BotanicalGlassPolicy
import com.companion.space.ui.theme.BotanicalPalette.wallpaperScrim
import com.companion.space.ui.theme.LocalWallpaperBackdrop
import com.companion.space.ui.theme.botanicalGlassSource
import com.companion.space.ui.theme.rememberBotanicalGlassBackdropState
import com.companion.space.ui.theme.BotanicalAtmosphereCanvas
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CottageScheduleCapsuleResolver
import com.companion.space.ui.theme.CottageScheduleCapsuleState
import com.companion.space.ui.theme.rememberBreathingPulseScale
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val HERO_AVATAR_SHARED_KEY = "companion_hero_avatar"

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    onOpenMomentSnap: () -> Unit,
    onOpenMapTab: () -> Unit,
    onOpenSettingsTab: () -> Unit,
    onOpenPairing: () -> Unit,
    onAcceptHandoff: (HandoffOffer) -> Unit,
    showGameHandoffs: Boolean = false,
    onOpenNotebook: () -> Unit = {},
    onOpenNoteEditor: (Long) -> Unit = {},
    onOpenGlobalSearch: () -> Unit = {},
    onOpenMapScene: () -> Unit = onOpenMapTab,
    effectiveMapEnabledOverride: Boolean? = null,
    openPrivacySheetSignal: Int = 0,
    onConsumeOpenPrivacySheet: () -> Unit = {},
    homeQuickSignal: Pair<Int, HomeQuickSignal>? = null,
    onConsumeHomeQuickSignal: () -> Unit = {},
    sharedTransitionScope: SharedTransitionScope? = null,
    isAvatarZoomOpen: Boolean = false,
    onOpenAvatarZoom: ((AvatarZoomPayload) -> Unit)? = null,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var localAvatarZoom by remember { mutableStateOf(false) }
    val avatarZoomActive = if (onOpenAvatarZoom != null) isAvatarZoomOpen else localAvatarZoom
    var showHealthQuickSheet by remember { mutableStateOf(false) }
    var showNowPlayingQuickSheet by remember { mutableStateOf(false) }
    var showTravelPlanSheet by rememberSaveable { mutableStateOf(false) }
    var showPrivacyPreviewSheet by remember { mutableStateOf(false) }
    var showPlacesSheet by rememberSaveable { mutableStateOf(false) }

    val effectiveMapEnabled = effectiveMapEnabledOverride ?: state.effectiveMapEnabled

    val requestLocation = rememberLocationRequest(state.settings.pairingId) { action, granted ->
        viewModel.refreshSystemPermissions()
        when {
            !granted -> viewModel.onLocationPermissionForUploadResult(false)
            action is LocationAction.Select -> viewModel.setLocationShareMode(action.mode)
            action == LocationAction.UploadOnce -> viewModel.uploadLocationNow()
            else -> Unit
        }
    }

    LaunchedEffect(openPrivacySheetSignal) {
        if (openPrivacySheetSignal > 0) {
            showPrivacyPreviewSheet = true
            onConsumeOpenPrivacySheet()
        }
    }

    LaunchedEffect(homeQuickSignal) {
        val target = homeQuickSignal?.second ?: return@LaunchedEffect
        when (target) {
            HomeQuickSignal.PRIVACY_PANEL -> showPrivacyPreviewSheet = true
            HomeQuickSignal.SAVED_PLACES -> showPlacesSheet = true
            HomeQuickSignal.TRAVEL_PLAN -> showTravelPlanSheet = true
            HomeQuickSignal.HEALTH_QUICK -> showHealthQuickSheet = true
            HomeQuickSignal.ANNIVERSARIES -> viewModel.anniversaryEditor.open()
        }
        onConsumeHomeQuickSignal()
    }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { msg ->
            runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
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

    val isPaired = state.authState.connectionState != ConnectionState.UNPAIRED
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val effectiveAvatarUrl = state.settings.customAvatarPath.trim().ifBlank { state.presence.avatarUrl }
    val wallpaperPath = if (colors.isDark) {
        state.settings.nightWallpaperPath.trim().ifBlank { state.settings.dayWallpaperPath.trim() }
    } else {
        state.settings.dayWallpaperPath.trim()
    }
    val wallpaperFile by produceState<File?>(initialValue = null, key1 = wallpaperPath) {
        value = if (wallpaperPath.isBlank()) {
            null
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                File(wallpaperPath).takeIf { it.exists() && it.length() > 0L }
            }
        }
    }

    val primaryRhythmHighlight = state.todayRhythmItems.firstOrNull()?.let { "${it.emoji} ${it.title}" }
    val tourFogProgress = remember(effectiveMapEnabled, state.settings.healthConnectEnabled, state.healthSummary.todaySteps) {
        if (effectiveMapEnabled && state.settings.healthConnectEnabled) {
            TourFogProgressCalculator.compute(state.healthSummary.todaySteps)
        } else {
            null
        }
    }
    val homecomingBadge = remember(state.travelState.phase, state.travelState.isActivelyTraveling, state.systemContext.wifi.matchedAnchor) {
        DualCityResonanceResolver.resolveHomecomingLight(
            travelPhase = state.travelState.phase,
            isActivelyTraveling = state.travelState.isActivelyTraveling,
            wifiAnchor = state.systemContext.wifi.matchedAnchor,
        )
    }
    val weatherResonanceBadge = remember(state.presence.weather, state.activeLifeCards, state.todayRhythmItems) {
        val userWeatherCondition = state.activeLifeCards
            .firstOrNull { card ->
                val text = "${card.category} ${card.kind} ${card.summary.orEmpty()}"
                card.category.contains("weather", ignoreCase = true) ||
                    text.contains("雨") || text.contains("雪")
            }
            ?.let { it.summary.orEmpty().ifBlank { "${it.category} ${it.stage}" }.trim() }
            ?: state.todayRhythmItems
                .firstOrNull { it.kind == RhythmItemKind.LIFE_CARD && (it.title.contains("雨") || it.title.contains("雪") || it.subtitle.contains("雨") || it.subtitle.contains("雪")) }
                ?.let { "${it.title} ${it.subtitle}".trim() }
                .orEmpty()
        DualCityResonanceResolver.resolveWeatherResonance(
            userWeatherCode = null,
            userWeatherCondition = userWeatherCondition,
            userTempC = null,
            companionWeather = state.presence.weather,
        )
    }

    HomeBackdrop(wallpaperFile?.takeIf { it.path == wallpaperPath }) {

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .displayCutoutPadding(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 14.dp,
                    bottom = 116.dp + navBarBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (state.authState.connectionState == ConnectionState.UNPAIRED) {
                    item(key = "first_launch_welcome") {
                        FirstLaunchWelcomeCard(
                            effectiveMapEnabled = effectiveMapEnabled,
                            onOpenPairing = onOpenPairing,
                            onTryOfflineJournal = { onOpenNoteEditor(-1L) },
                        )
                    }
                } else if (state.authState.connectionState == ConnectionState.AUTH_EXPIRED ||
                    state.authState.connectionState == ConnectionState.KEYSTORE_RETRY ||
                    state.authState.connectionState == ConnectionState.OFFLINE
                ) {
                    item(key = "pairing_banner") {
                        ConnectionAlertCard(
                            connectionState = state.authState.connectionState,
                            statusMessage = state.authState.statusMessage,
                            effectiveMapEnabled = effectiveMapEnabled,
                            onOpenPairing = onOpenPairing,
                            onRetryConnection = viewModel::retryConnection,
                            onOpenSettings = onOpenSettingsTab,
                        )
                    }
                }

                state.serverClockSkewSeconds?.takeIf { isPaired && kotlin.math.abs(it) >= 300L }?.let { skew ->
                    item(key = "clock_skew_banner") {
                        ClockSkewWarningCard(
                            skewSeconds = skew,
                            onOpenDateSettings = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
                                }.onFailure { onOpenSettingsTab() }
                            },
                        )
                    }
                }

                item(key = "hero_card") {
                    LivingCharacterHeroCard(
                        roleName = if (isPaired) {
                            state.displayRoleName
                        } else {
                            state.settings.customRoleAlias.trim().ifBlank { "你的伙伴" }
                        },
                        presence = state.presence.copy(avatarUrl = effectiveAvatarUrl),
                        connectionState = state.authState.connectionState,
                        particlesEnabled = state.settings.atmosphereParticlesEnabled,
                        showCottageScheduleCapsule = state.settings.showCottageScheduleCapsule,
                        accentPalette = state.settings.accentPalette,
                        effectiveMapEnabled = effectiveMapEnabled,
                        nearestAnniversary = state.nearestAnniversary,
                        nowPlaying = state.nowPlaying,
                        rhythmHighlight = primaryRhythmHighlight,
                        distanceResonanceBadge = weatherResonanceBadge?.compactText,
                        homecomingHint = homecomingBadge?.compactText,
                        showAvatarInHero = !avatarZoomActive,
                        sharedTransitionScope = sharedTransitionScope,
                        onAvatarClick = {
                            if (isPaired) {
                                val payload = AvatarZoomPayload(
                                    roleName = state.displayRoleName,
                                    avatarUrl = effectiveAvatarUrl,
                                    isPaired = isPaired,
                                    moodLabel = state.presence.moodLabel,
                                    moodEmoji = state.presence.moodEmoji,
                                    quote = state.presence.shortQuote,
                                )
                                if (onOpenAvatarZoom != null) {
                                    onOpenAvatarZoom(payload)
                                } else {
                                    localAvatarZoom = true
                                }
                            } else {
                                onOpenPairing()
                            }
                        },
                        onDistanceClick = if (isPaired) onOpenMapTab else onOpenPairing,
                        onPresencePillClick = {
                            if (isPaired || state.nearestAnniversary != null) viewModel.anniversaryEditor.open() else onOpenPairing()
                        },
                        onOpenGlobalSearch = onOpenGlobalSearch,
                    )
                }

                state.handoffOffer?.takeIf { showGameHandoffs || !it.kind.equals("game", ignoreCase = true) }?.let { offer ->
                    item(key = "handoff_banner") {
                        HandoffBannerCard(
                            offer = offer,
                            roleName = state.displayRoleName,
                            onAccept = { onAcceptHandoff(offer) },
                            onDismiss = viewModel::dismissHandoff,
                        )
                    }
                }

                item(key = "moment_cta") {
                    MomentSnapCtaCard(
                        roleName = if (isPaired) state.displayRoleName else "伙伴",
                        effectiveMapEnabled = effectiveMapEnabled,
                        onClick = onOpenMomentSnap,
                    )
                }

                if (!effectiveMapEnabled) {
                    // TodayRhythmCard replaces LocationStatusCard in Pure Companion Mode
                    item(key = "today_rhythm_card") {
                        TodayRhythmCard(
                            roleName = if (isPaired) state.displayRoleName else "伙伴",
                            items = state.todayRhythmItems,
                            settings = state.settings,
                            isLocationSharingActive = state.isLocationSharingActive,
                            onDismissItem = viewModel::dismissRhythmCard,
                            onOpenPrivacySheet = { showPrivacyPreviewSheet = true },
                            onOpenTravelSheet = { showTravelPlanSheet = true },
                            onOpenSettings = onOpenSettingsTab,
                        )
                    }
                } else {
                    item(key = "location_status_card") {
                        LocationStatusCard(
                            roleName = if (isPaired) state.displayRoleName else "伙伴",
                            snapshot = state.locationSnapshot,
                            telemetry = state.locationTelemetry,
                            settings = state.settings,
                            isSharingActive = state.isLocationSharingActive,
                            isUploadingLocation = state.isUploadingLocation,
                            hasLocationPermission = state.permissions.hasLocationPermission,
                            travelState = state.travelState,
                            homecomingHint = homecomingBadge?.compactText,
                            onUploadLocationNow = { requestLocation(LocationAction.UploadOnce) },
                            onOpenTravelSheet = { showTravelPlanSheet = true },
                            onOpenMapScene = onOpenMapScene,
                            onClick = onOpenMapTab,
                        )
                    }
                }

                item(key = "live_status_row") {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stack = maxWidth.value / LocalDensity.current.fontScale < 320f
                        if (stack) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                NowPlayingStatusCard(
                                    enabled = state.settings.nowPlayingEnabled,
                                    hasNotificationListenerPermission = state.permissions.hasNotificationListenerPermission,
                                    nowPlaying = state.nowPlaying,
                                    onClick = { showNowPlayingQuickSheet = true },
                                    equalizeHeight = false,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                HealthSummaryStatusCard(
                                    enabled = state.settings.healthConnectEnabled,
                                    summary = state.healthSummary,
                                    tourFogProgress = tourFogProgress,
                                    onClick = { showHealthQuickSheet = true },
                                    equalizeHeight = false,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                NowPlayingStatusCard(
                                    enabled = state.settings.nowPlayingEnabled,
                                    hasNotificationListenerPermission = state.permissions.hasNotificationListenerPermission,
                                    nowPlaying = state.nowPlaying,
                                    onClick = { showNowPlayingQuickSheet = true },
                                    equalizeHeight = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                                HealthSummaryStatusCard(
                                    enabled = state.settings.healthConnectEnabled,
                                    summary = state.healthSummary,
                                    tourFogProgress = tourFogProgress,
                                    onClick = { showHealthQuickSheet = true },
                                    equalizeHeight = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }

                item(key = "offline_journal") {
                    val pendingSyncCount = remember(state.diaryEntries, state.authState.pairingId) {
                        state.diaryEntries.count { it.pendingFor(state.authState.pairingId) }
                    }
                    OfflineJournalCard(
                        roleName = if (isPaired) state.displayRoleName else "伙伴",
                        entries = state.diaryEntries,
                        compactForMomentsTab = effectiveMapEnabled,
                        nearestAnniversary = state.nearestAnniversary,
                        pendingSyncCount = pendingSyncCount,
                        onOpenAnniversaries = { viewModel.anniversaryEditor.open() },
                        onOpenNotebook = onOpenNotebook,
                        onAddEntryClick = { onOpenNoteEditor(-1L) },
                        onOpenEntry = { entry -> onOpenNoteEditor(entry.id) },
                    )
                }

                state.feedbackMessage?.let { msg ->
                    item(key = "feedback_note") {
                        GlassCard(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            containerColor = colors.coralAlertSoft,
                            borderColor = colors.coralAlertBorder,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                CompactActionPill(
                                    text = "知道了",
                                    onClick = viewModel::clearFeedback,
                                    containerColor = colors.frostedCard,
                                    borderColor = colors.coralAlertBorder,
                                    contentColor = colors.accentPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Fallback overlay ONLY for standalone previews without CompanionNavHost's top-level host.
        if (onOpenAvatarZoom == null) {
            AnimatedVisibility(
                visible = localAvatarZoom,
                enter = fadeIn(BotanicalMotion.effectsDefault()),
                exit = fadeOut(BotanicalMotion.effectsDefault()),
                modifier = Modifier.fillMaxSize(),
            ) {
                AvatarZoomOverlay(
                    roleName = state.displayRoleName,
                    avatarUrl = effectiveAvatarUrl,
                    isPaired = isPaired,
                    moodLabel = state.presence.moodLabel,
                    moodEmoji = state.presence.moodEmoji,
                    quote = state.presence.shortQuote,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = this,
                    onDismiss = { localAvatarZoom = false },
                )
            }
        }
    }

    AnniversaryManagerSheet(
        roleName = if (isPaired) state.displayRoleName else "伙伴",
        anniversaries = state.anniversaries,
        editor = viewModel.anniversaryEditor,
    )

    if (showPrivacyPreviewSheet) {
        PrivacyPreviewBottomSheet(
            roleName = if (isPaired) state.displayRoleName else "伙伴",
            snapshot = state.locationSnapshot,
            settings = state.settings,
            isSharingActive = state.isLocationSharingActive,
            savedPlaces = state.savedPlaces,
            isBusy = state.isPrivacyBusy,
            onToggleSharing = { enabled ->
                requestLocation(LocationAction.Select(if (enabled) LocationShareMode.FOREGROUND_ONLY else LocationShareMode.OFF))
            },
            onSelectLocationMode = { requestLocation(LocationAction.Select(it)) },
            onUpdateActivityNote = viewModel::updateLocationActivityNote,
            onPauseStealthOneHour = viewModel::pauseLocationStealthOneHour,
            onResumeFromStealth = viewModel::resumeLocationFromStealth,
            onRevokeServerLocation = viewModel::revokeServerLocation,
            onUploadNow = { requestLocation(LocationAction.UploadOnce) },
            onOpenPlacesSheet = { showPlacesSheet = true },
            travelState = state.travelState,
            onOpenTravelPlanSheet = { showTravelPlanSheet = true },
            latestTrailPoint = state.latestTrailPoint,
            hasLocationPermission = state.permissions.hasLocationPermission,
            onRequestLocationPermission = { requestLocation(LocationAction.Check) },
            telemetry = state.locationTelemetry,
            isUploadingLocation = state.isUploadingLocation,
            showMapCalibration = effectiveMapEnabled,
            onDismiss = { showPrivacyPreviewSheet = false },
        )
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

    if (showHealthQuickSheet) {
        HealthQuickSheet(
            settings = state.settings,
            summary = state.healthSummary,
            permissions = state.permissions,
            isHealthConnectAvailable = state.isHealthConnectAvailable,
            isSyncing = state.isSyncingHealth,
            onEnableHealthQuick = viewModel::enableHealthQuick,
            onSyncNow = viewModel::syncHealthNow,
            onActivityRecognitionResult = viewModel::onActivityRecognitionPermissionResult,
            onHealthConnectResult = viewModel::onHealthConnectPermissionResult,
            onPermissionHint = viewModel::showFeedbackMessage,
            onOpenFullSettings = onOpenSettingsTab,
            onDismiss = { showHealthQuickSheet = false },
            effectiveMapEnabled = effectiveMapEnabled,
            tourFogProgress = tourFogProgress,
            onOpenMapTab = onOpenMapTab,
        )
    }

    if (showNowPlayingQuickSheet) {
        NowPlayingQuickSheet(
            enabled = state.settings.nowPlayingEnabled,
            hasNotificationListenerPermission = state.permissions.hasNotificationListenerPermission,
            nowPlaying = state.nowPlaying,
            onToggleEnabled = viewModel::setNowPlayingEnabled,
            onOpenNotificationListenerSettings = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }.onFailure { onOpenSettingsTab() }
            },
            onOpenFullSettings = onOpenSettingsTab,
            onDismiss = { showNowPlayingQuickSheet = false },
        )
    }

    if (showTravelPlanSheet) {
        val defaultOrigin = state.locationSnapshot?.resolvedAmap?.city
            ?.takeIf { it.isNotBlank() }
            ?: state.presence.userCity
        TravelPlanSheet(
            roleName = if (isPaired) state.displayRoleName else "伙伴",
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

/** Cards read only the wallpaper. The floating island separately reads the finished page. */
@Composable
private fun HomeBackdrop(wallpaper: File?, content: @Composable () -> Unit) {
    val colors = BotanicalTheme.colors
    val backdrop = if (wallpaper != null && BotanicalTheme.frostedDepth > 0.01f &&
        BotanicalGlassPolicy.supportsHardwareBackdropBlur()
    ) rememberBotanicalGlassBackdropState() else null
    Box(
        modifier = Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(colors.backgroundAccent, colors.background)),
        ),
    ) {
        if (wallpaper != null) {
            val context = LocalContext.current
            val request = remember(context, wallpaper) {
                ImageRequest.Builder(context).data(wallpaper).crossfade(true).build()
            }
            val source = if (backdrop == null) Modifier else Modifier.botanicalGlassSource(backdrop)
            Box(source.fillMaxSize()) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(Modifier.fillMaxSize().background(colors.wallpaperScrim()))
            }
        }
        CompositionLocalProvider(LocalWallpaperBackdrop provides backdrop, content = content)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun LivingCharacterHeroCard(
    roleName: String,
    presence: CompanionPresence,
    connectionState: ConnectionState,
    particlesEnabled: Boolean,
    showCottageScheduleCapsule: Boolean,
    accentPalette: AccentPalettePreset,
    effectiveMapEnabled: Boolean,
    nearestAnniversary: AnniversaryCountdown?,
    nowPlaying: NowPlayingInfo?,
    rhythmHighlight: String?,
    distanceResonanceBadge: String? = null,
    homecomingHint: String? = null,
    showAvatarInHero: Boolean,
    sharedTransitionScope: SharedTransitionScope?,
    onAvatarClick: () -> Unit,
    onDistanceClick: () -> Unit,
    onPresencePillClick: () -> Unit,
    onOpenGlobalSearch: () -> Unit = {},
) {
    val colors = BotanicalTheme.colors
    val isPaired = connectionState != ConnectionState.UNPAIRED
    val isOnline = connectionState == ConnectionState.CONNECTED_V2 ||
        connectionState == ConnectionState.CONNECTED_V1

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
        cornerRadius = BotanicalRadius.Stage,
        containerColor = colors.frostedCardStrong,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (isPaired && particlesEnabled) {
                BotanicalAtmosphereCanvas(
                    weather = presence.weather,
                    enabled = true,
                    isOnline = isOnline,
                    modifier = Modifier.matchParentSize(),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Tappable companion portrait/avatar with SharedTransitionLayout hero zoom
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clickable(onClick = onAvatarClick),
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showAvatarInHero,
                            enter = fadeIn(BotanicalMotion.effectsDefault()),
                            exit = fadeOut(BotanicalMotion.effectsDefault()),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            val heroAvatarMod = if (sharedTransitionScope != null) {
                                with(sharedTransitionScope) {
                                    Modifier
                                        .fillMaxSize()
                                        .sharedBounds(
                                            sharedContentState = rememberSharedContentState(HERO_AVATAR_SHARED_KEY),
                                            animatedVisibilityScope = this@AnimatedVisibility,
                                        )
                                }
                            } else {
                                Modifier.fillMaxSize()
                            }
                            CompanionAvatar(
                                avatarUrl = presence.avatarUrl,
                                roleName = roleName,
                                isPaired = isPaired,
                                modifier = heroAvatarMod,
                            )
                        }

                        // Online breathing status dot (zero-recomposition draw-phase halo ONLY when online!)
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isOnline) {
                                val pulseScaleState = rememberBreathingPulseScale(
                                    active = true,
                                    minScale = 1.0f,
                                    maxScale = 1.38f,
                                    durationMillis = 2000,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .graphicsLayer {
                                            val s = pulseScaleState.value
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .clip(CircleShape)
                                        .background(colors.success.copy(alpha = 0.32f)),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnline) colors.success else colors.textTertiary)
                                    .border(2.dp, colors.frostedCardStrong, CircleShape),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = roleName,
                                style = MaterialTheme.typography.headlineMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            HomeSearchIconButton(
                                onClick = onOpenGlobalSearch,
                            )
                        }

                        // Status / Mood pill
                        Surface(
                            shape = CircleShape,
                            color = if (isPaired) colors.accentSoft else colors.surface,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isPaired) colors.accentBorder else colors.hairlineRim,
                            ),
                        ) {
                            Text(
                                text = if (isPaired) {
                                    "${presence.moodEmoji.ifBlank { "🌿" }} ${presence.moodLabel.ifBlank { "安静陪伴中" }}"
                                } else {
                                    "等待配对连接"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isPaired) colors.accentPrimary else colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }

                        if (isPaired) {
                            val cityPart = presence.localCity.trim()
                            val timePart = presence.localTimeDisplay.trim()
                            val weatherLabel = presence.weather.label.trim()
                            val tempPart = presence.weather.temperatureC?.let { "${it.toInt()}°C" }.orEmpty()
                            val weatherCombined = listOf(weatherLabel, tempPart)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                            val cityWeatherLine = listOf(cityPart, timePart, weatherCombined)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")

                            if (cityWeatherLine.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = if (presence.weather.isNight ?: colors.isDark) {
                                            Icons.Rounded.NightsStay
                                        } else {
                                            Icons.Rounded.WbSunny
                                        },
                                        contentDescription = null,
                                        tint = colors.warmLamp,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = cityWeatherLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isPaired) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = "连上电脑端的陪伴小屋后，就能看见伙伴的昵称、头像、近况与天气",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                } else {
                    val currentDay by com.companion.space.ui.LocalDay.today.collectAsStateWithLifecycle()
                    val scheduleCapsule = remember(
                        presence,
                        showCottageScheduleCapsule,
                        accentPalette,
                        colors.isDark,
                        isOnline,
                        currentDay,
                    ) {
                        CottageScheduleCapsuleResolver.resolveFromPresence(
                            presence = presence,
                            enabled = showCottageScheduleCapsule,
                            accentPalette = accentPalette,
                            isDark = colors.isDark,
                            isOnline = isOnline,
                        )
                    }
                    if (scheduleCapsule != null) {
                        CottageScheduleCapsuleBar(
                            capsule = scheduleCapsule,
                            preferDark = colors.isDark,
                            isOnline = isOnline,
                            homecomingHint = homecomingHint,
                        )
                    } else {
                        val roomAndActivity = listOf(presence.room, presence.activity)
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        if (roomAndActivity.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(colors.warmLamp),
                                )
                                Text(
                                    text = roomAndActivity,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = colors.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    val quoteText = presence.shortQuote.trim().ifBlank {
                        if (effectiveMapEnabled) {
                            "「不管相隔多少公里，点开这里我就一直在。」"
                        } else {
                            "「不管何时点开这里，我都会安静陪着你。」"
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.medium)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = quoteText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                    }
                }

                // PresencePulsePill in Pure Companion Mode; DistancePill in Full Map Mode
                if (!effectiveMapEnabled) {
                    PresencePulsePill(
                        isPaired = isPaired,
                        isOnline = isOnline,
                        roleName = roleName,
                        nearestAnniversary = nearestAnniversary,
                        nowPlaying = nowPlaying,
                        rhythmHighlight = rhythmHighlight,
                        onClick = onPresencePillClick,
                    )
                } else {
                    DistancePill(
                        userCity = presence.userCity,
                        companionCity = presence.localCity,
                        distanceKm = presence.distanceKm,
                        isPaired = isPaired,
                        isOnline = isOnline,
                        resonanceBadge = distanceResonanceBadge,
                        onClick = onDistanceClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun CottageScheduleCapsuleBar(
    capsule: CottageScheduleCapsuleState,
    preferDark: Boolean,
    isOnline: Boolean,
    homecomingHint: String? = null,
    modifier: Modifier = Modifier,
) {
    val tokens = remember(capsule.canonicalThemeId, preferDark) {
        CottageScheduleCapsuleResolver.tokensForCanonicalTheme(
            themeId = capsule.canonicalThemeId,
            preferDark = preferDark,
        )
    }
    val metaLine = remember(capsule, homecomingHint) {
        listOf(capsule.formattedMetadataLine(), homecomingHint.orEmpty())
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }
    val shape = MaterialTheme.shapes.medium

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = tokens.container,
        border = BorderStroke(1.dp, tokens.border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = tokens.badgeBg,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isOnline) tokens.badgeInk else tokens.badgeInk.copy(alpha = 0.65f)),
                    )
                    Text(
                        text = capsule.badgeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.badgeInk,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = capsule.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.primaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.secondaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun NowPlayingStatusCard(
    enabled: Boolean,
    hasNotificationListenerPermission: Boolean,
    nowPlaying: NowPlayingInfo?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    equalizeHeight: Boolean = false,
) {
    val colors = BotanicalTheme.colors
    val presentation = remember(enabled, hasNotificationListenerPermission, nowPlaying) {
        NowPlayingCardPresentation.resolve(
            enabled = enabled,
            hasNotificationListenerPermission = hasNotificationListenerPermission,
            nowPlaying = nowPlaying,
        )
    }
    val headerIcon = when {
        !enabled || !hasNotificationListenerPermission || !presentation.hasActiveMedia -> Icons.Rounded.MusicNote
        presentation.mediaKind == NowPlayingMediaKind.PODCAST -> Icons.Rounded.Headphones
        presentation.mediaKind == NowPlayingMediaKind.BACKGROUND_AUDIO -> Icons.Rounded.Headphones
        presentation.mediaKind == NowPlayingMediaKind.VIDEO -> Icons.Rounded.SmartDisplay
        else -> Icons.Rounded.MusicNote
    }

    GlassCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
    ) {
        BentoStatusCardHeader(
            icon = headerIcon,
            title = presentation.cardTitle,
            iconTint = if (enabled) colors.accentPrimary else colors.textTertiary,
            badgeContainerColor = if (enabled) colors.accentSoft else colors.surfaceElevated,
            badgeBorderColor = if (enabled) colors.accentBorder else colors.hairlineRim,
        )
        Spacer(modifier = Modifier.height(10.dp))
        if (!enabled) {
            Text(
                text = "默认关闭",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "点击去设置开启",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (!hasNotificationListenerPermission) {
            // P2 #14: Crisp two-line copy without duplicating the permission prompt twice.
            Text(
                text = "需要媒体读取权限",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.warmLamp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "仅同步当前播放状态",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (presentation.hasActiveMedia) {
            Text(
                text = presentation.primaryText,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = presentation.secondaryText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = "此刻静悄悄",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "播放音乐或播客时同步",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        if (equalizeHeight) {
            Spacer(modifier = Modifier.weight(1f))
        }

        val (pillBg, pillBorder, pillInk) = when (presentation.footerTone) {
            NowPlayingFooterTone.LIVE_ACCENT -> Triple(
                colors.accentSoft,
                colors.accentBorder,
                colors.accentPrimary,
            )
            NowPlayingFooterTone.PAUSED_WARM -> Triple(
                colors.warmLampSoft,
                colors.warmLampBorder,
                colors.warmLamp,
            )
            NowPlayingFooterTone.MUTED -> Triple(
                colors.surfaceElevated,
                colors.hairlineRim,
                colors.textTertiary,
            )
        }
        val footerIcon = when {
            presentation.hasActiveMedia && presentation.isPlaying -> Icons.Rounded.PlayArrow
            presentation.hasActiveMedia && !presentation.isPlaying -> Icons.Rounded.Pause
            else -> null
        }

        BentoFooterStatusPill(
            text = presentation.footerLabel,
            leadingIcon = footerIcon,
            containerColor = pillBg,
            borderColor = pillBorder,
            contentColor = pillInk,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflineJournalCard(
    roleName: String,
    entries: List<DiaryEntry>,
    compactForMomentsTab: Boolean,
    nearestAnniversary: AnniversaryCountdown? = null,
    pendingSyncCount: Int = 0,
    onOpenAnniversaries: () -> Unit = {},
    onOpenNotebook: () -> Unit,
    onAddEntryClick: () -> Unit,
    onOpenEntry: (DiaryEntry) -> Unit,
) {
    val colors = BotanicalTheme.colors
    val formatter = remember { SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()) }
    val previewLimit = if (compactForMomentsTab) 1 else 2

    GlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable(onClick = onOpenNotebook),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoStories,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "时光手记",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                if (entries.isNotEmpty()) {
                    Text(
                        text = "${entries.size} 篇",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textTertiary,
                    )
                }
            }
            CompactActionPill(
                text = "记一笔",
                leadingIcon = Icons.Rounded.Add,
                onClick = onAddEntryClick,
            )
        }
        if (nearestAnniversary != null || pendingSyncCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                nearestAnniversary?.let { ann ->
                    val label = if (ann.isToday) {
                        "${ann.item.title} · 就在今天"
                    } else {
                        "${ann.item.title} · 还有 ${ann.daysUntil} 天"
                    }
                    Surface(
                        onClick = onOpenAnniversaries,
                        shape = CircleShape,
                        color = colors.accentSoft,
                        border = BorderStroke(1.dp, colors.accentBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Cake,
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (pendingSyncCount > 0) {
                    Surface(
                        onClick = onOpenNotebook,
                        shape = CircleShape,
                        color = colors.warmLampSoft,
                        border = BorderStroke(1.dp, colors.warmLampBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = null,
                                tint = colors.warmLamp,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "待同步 $pendingSyncCount",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.warmLamp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(CardHeaderRhythmSpec.HeaderToBodySpacing))
        if (entries.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onOpenNotebook),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "记录日常心情、照片语音、重要纪念日与此刻留影，本机私密保存，随时分享给${roleName}。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "打开时光手记",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                entries.take(previewLimit).forEach { entry ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineRim, MaterialTheme.shapes.small)
                            .clickable { onOpenEntry(entry) }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${if (entry.isPinned) "📌 " else ""}${entry.moodEmoji} ${entry.title}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatter.format(Date(entry.effectiveUpdatedAtMs)),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textTertiary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (entry.content.isNotBlank()) {
                            Text(
                                text = entry.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (entry.syncStatus != NoteSyncStatus.LOCAL_ONLY) {
                            Text(
                                text = entry.deliveryLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (entry.syncStatus == NoteSyncStatus.SYNCED) colors.accentPrimary else colors.warmLamp,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.extraSmall)
                        .clickable(onClick = onOpenNotebook)
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "打开时光手记",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
