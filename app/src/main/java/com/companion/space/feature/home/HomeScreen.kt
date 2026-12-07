package com.companion.space.feature.home

import android.Manifest
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.QrCodeScanner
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.ConnectionState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.NoteSyncStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PrivacySettings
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
import com.companion.space.ui.theme.BotanicalAtmosphereCanvas
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalRadius
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberBreathingPulseScale
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val HERO_AVATAR_SHARED_KEY = "companion_hero_avatar"

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun HomeScreen(
    onOpenMomentSnap: () -> Unit,
    onOpenMapTab: () -> Unit,
    onOpenSettingsTab: () -> Unit,
    onOpenPairing: () -> Unit,
    onAcceptHandoff: (HandoffOffer) -> Unit,
    onOpenNotebook: () -> Unit = {},
    onOpenNoteEditor: (Long) -> Unit = {},
    onOpenGlobalSearch: () -> Unit = {},
    effectiveMapEnabledOverride: Boolean? = null,
    openPrivacySheetSignal: Int = 0,
    onConsumeOpenPrivacySheet: () -> Unit = {},
    homeQuickSignal: Pair<Int, HomeQuickSignal>? = null,
    onConsumeHomeQuickSignal: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var showAvatarZoom by remember { mutableStateOf(false) }
    var showHealthQuickSheet by remember { mutableStateOf(false) }
    var showTravelPlanSheet by remember { mutableStateOf(false) }
    var showAnniversarySheet by remember { mutableStateOf(false) }
    var showPrivacyPreviewSheet by remember { mutableStateOf(false) }
    var showPlacesSheet by remember { mutableStateOf(false) }

    val effectiveMapEnabled = effectiveMapEnabledOverride ?: state.effectiveMapEnabled

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grantMap ->
        val granted = grantMap[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grantMap[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.onLocationPermissionForUploadResult(granted)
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
            HomeQuickSignal.ANNIVERSARIES -> showAnniversarySheet = true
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

    SharedTransitionLayout(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.backgroundAccent, colors.background),
                ),
            ),
    ) {
        val sharedScope = this

        // Asynchronous Coil wallpaper loading (zero main-thread file decoding)
        val activeWallpaperFile = wallpaperFile
        if (activeWallpaperFile != null) {
            val wallpaperRequest = remember(activeWallpaperFile.absolutePath) {
                ImageRequest.Builder(context)
                    .data(activeWallpaperFile)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = wallpaperRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // Soft readability scrim ensuring WCAG text/card contrast over any user wallpaper
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        colors.background.copy(alpha = if (colors.isDark) 0.56f else 0.44f),
                    ),
            )
        }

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
                if (state.authState.connectionState == ConnectionState.UNPAIRED ||
                    state.authState.connectionState == ConnectionState.AUTH_EXPIRED
                ) {
                    item(key = "pairing_banner") {
                        ConnectionAlertCard(
                            connectionState = state.authState.connectionState,
                            statusMessage = state.authState.statusMessage,
                            effectiveMapEnabled = effectiveMapEnabled,
                            onOpenPairing = onOpenPairing,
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
                        effectiveMapEnabled = effectiveMapEnabled,
                        nearestAnniversary = state.nearestAnniversary,
                        nowPlaying = state.nowPlaying,
                        rhythmHighlight = primaryRhythmHighlight,
                        showAvatarInHero = !showAvatarZoom,
                        sharedTransitionScope = sharedScope,
                        onAvatarClick = { if (isPaired) showAvatarZoom = true else onOpenPairing() },
                        onDistanceClick = if (isPaired) onOpenMapTab else onOpenPairing,
                        onPresencePillClick = {
                            if (isPaired) showAnniversarySheet = true else onOpenPairing()
                        },
                        onOpenGlobalSearch = onOpenGlobalSearch,
                    )
                }

                state.handoffOffer?.let { offer ->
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
                            onUploadLocationNow = {
                                if (!state.permissions.hasLocationPermission) {
                                    locationPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                        ),
                                    )
                                } else {
                                    viewModel.uploadLocationNow()
                                }
                            },
                            onOpenTravelSheet = { showTravelPlanSheet = true },
                            onClick = onOpenMapTab,
                        )
                    }
                }

                item(key = "live_status_row") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        NowPlayingStatusCard(
                            enabled = state.settings.nowPlayingEnabled,
                            hasNotificationListenerPermission = state.permissions.hasNotificationListenerPermission,
                            nowPlaying = state.nowPlaying,
                            onClick = {
                                if (state.settings.nowPlayingEnabled && !state.permissions.hasNotificationListenerPermission) {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    }.onFailure { onOpenSettingsTab() }
                                } else {
                                    onOpenSettingsTab()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        HealthSummaryStatusCard(
                            enabled = state.settings.healthConnectEnabled,
                            summary = state.healthSummary,
                            onClick = { showHealthQuickSheet = true },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                item(key = "offline_journal") {
                    OfflineJournalCard(
                        roleName = if (isPaired) state.displayRoleName else "伙伴",
                        entries = state.diaryEntries,
                        compactForMomentsTab = !effectiveMapEnabled,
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
                                horizontalArrangement = Arrangement.SpaceBetween,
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

        // One-shot SharedTransitionLayout avatar appreciation overlay
        AnimatedVisibility(
            visible = showAvatarZoom,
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
                sharedTransitionScope = sharedScope,
                animatedVisibilityScope = this,
                onDismiss = { showAvatarZoom = false },
            )
        }
    }

    if (showAnniversarySheet) {
        AnniversaryManagerSheet(
            roleName = if (isPaired) state.displayRoleName else "伙伴",
            anniversaries = state.anniversaries,
            onSaveAnniversary = { item ->
                viewModel.saveAnniversary(item)
            },
            onDismiss = { showAnniversarySheet = false },
        )
    }

    if (showPrivacyPreviewSheet) {
        PrivacyPreviewBottomSheet(
            roleName = if (isPaired) state.displayRoleName else "伙伴",
            snapshot = state.locationSnapshot,
            settings = state.settings,
            isSharingActive = state.isLocationSharingActive,
            savedPlaces = state.savedPlaces,
            isBusy = state.isPrivacyBusy,
            onToggleSharing = viewModel::toggleLocationSharing,
            onSelectLocationMode = viewModel::setLocationShareMode,
            onUpdateActivityNote = viewModel::updateLocationActivityNote,
            onPauseStealthOneHour = viewModel::pauseLocationStealthOneHour,
            onResumeFromStealth = viewModel::resumeLocationFromStealth,
            onRevokeServerLocation = viewModel::revokeServerLocation,
            onUploadNow = {
                if (!state.permissions.hasLocationPermission) {
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                    )
                } else {
                    viewModel.uploadLocationNow()
                }
            },
            onOpenPlacesSheet = { showPlacesSheet = true },
            travelState = state.travelState,
            onOpenTravelPlanSheet = { showTravelPlanSheet = true },
            latestTrailPoint = state.latestTrailPoint,
            hasLocationPermission = state.permissions.hasLocationPermission,
            onRequestLocationPermission = {
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                )
            },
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

@Composable
private fun ConnectionAlertCard(
    connectionState: ConnectionState,
    statusMessage: String,
    effectiveMapEnabled: Boolean,
    onOpenPairing: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val isExpired = connectionState == ConnectionState.AUTH_EXPIRED
    val title = if (isExpired) {
        "连接已过期，请重新配对"
    } else {
        "欢迎来到陪伴空间"
    }
    val subtitle = statusMessage.ifBlank {
        if (effectiveMapEnabled) {
            "连上电脑端的陪伴小屋，开启实时动态与日常陪伴"
        } else {
            "连上电脑端的陪伴小屋，随时一起听歌、看片、记下此刻"
        }
    }

    GlassCard(
        containerColor = colors.warmLampSoft,
        borderColor = colors.warmLampBorder,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.warmLamp.copy(alpha = if (colors.isDark) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isExpired) Icons.Rounded.LinkOff else Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    tint = colors.warmLamp,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Button(
                onClick = onOpenPairing,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(40.dp),
            ) {
                Text(
                    text = "去配对",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun LivingCharacterHeroCard(
    roleName: String,
    presence: CompanionPresence,
    connectionState: ConnectionState,
    particlesEnabled: Boolean,
    effectiveMapEnabled: Boolean,
    nearestAnniversary: AnniversaryCountdown?,
    nowPlaying: NowPlayingInfo?,
    rhythmHighlight: String?,
    showAvatarInHero: Boolean,
    sharedTransitionScope: SharedTransitionScope,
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
                            with(sharedTransitionScope) {
                                CompanionAvatar(
                                    avatarUrl = presence.avatarUrl,
                                    roleName = roleName,
                                    isPaired = isPaired,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .sharedBounds(
                                            sharedContentState = rememberSharedContentState(HERO_AVATAR_SHARED_KEY),
                                            animatedVisibilityScope = this@AnimatedVisibility,
                                        ),
                                )
                            }
                        }

                        // Online breathing status dot (animation ONLY active when online!)
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isOnline) {
                                val pulseScale by rememberBreathingPulseScale(active = true)
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .scale(pulseScale)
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
                                        imageVector = if (presence.weather.isNight) {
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
                        onClick = onDistanceClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun HandoffBannerCard(
    offer: HandoffOffer,
    roleName: String,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val modeLabel = when (offer.kind.lowercase()) {
        "watch" -> "一起看"
        "call" -> "语音通话"
        "read", "novel" -> "一起读"
        "game" -> "小游戏对局"
        else -> "陪伴房间"
    }
    val headline = offer.title.ifBlank { "正在电脑端和$roleName$modeLabel" }

    GlassCard(
        containerColor = colors.accentSoft,
        borderColor = colors.accentBorder,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Devices,
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "电脑端有正在进行的陪伴，可一键切到手机继续",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onAccept,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) {
                Text(
                    text = "一键接力",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "忽略接力",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun MomentSnapCtaCard(
    roleName: String,
    effectiveMapEnabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        onClick = onClick,
        containerColor = colors.warmLampSoft,
        borderColor = colors.warmLampBorder,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.warmLamp.copy(alpha = if (colors.isDark) 0.24f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = "分享此刻",
                    tint = colors.warmLamp,
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = "分享此刻",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
                Text(
                    text = if (effectiveMapEnabled) {
                        "拍下眼前风景或录段语音，分享给${roleName}或留存到陪伴地图"
                    } else {
                        "拍下眼前风景或录段语音，把这一刻分享给${roleName}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.warmLamp,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun LocationStatusCard(
    roleName: String,
    snapshot: LocationSnapshot?,
    telemetry: LocationLiveTelemetry,
    settings: PrivacySettings,
    isSharingActive: Boolean,
    isUploadingLocation: Boolean,
    hasLocationPermission: Boolean,
    travelState: TravelLiveSnapshot,
    onUploadLocationNow: () -> Unit,
    onOpenTravelSheet: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val stealth = settings.isLocationStealthActive()
    val precision = snapshot?.addressPrecision ?: "district"
    var liveNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Only tick relative-time display when location sharing or a fix is active (zero idle polling!)
    LaunchedEffect(snapshot?.capturedAt, telemetry.lastSyncedAtMs, isSharingActive) {
        liveNowMs = System.currentTimeMillis()
        if (!isSharingActive && snapshot == null) return@LaunchedEffect
        while (true) {
            delay(15_000L)
            liveNowMs = System.currentTimeMillis()
        }
    }

    val preview = when {
        stealth -> "隐身模式中（暂停位置更新）"
        isSharingActive && !hasLocationPermission && snapshot == null -> "需要定位权限 · 点此前往开启"
        snapshot != null && snapshot.resolvedPreview.isNotBlank() -> snapshot.resolvedPreview
        isSharingActive -> "位置共享已开启，正在获取定位…"
        else -> "位置共享默认关闭，随时可一键上报或开启共享"
    }

    GlassCard(onClick = onClick) {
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
                    imageVector = Icons.Rounded.LocationOn,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "位置陪伴",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
            }
            PrivacyBadge(
                precision = precision,
                isSharingActive = isSharingActive,
                isStealthActive = stealth,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "发给${roleName}的描述：$preview",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(8.dp))
        LiveGpsStatusChip(
            telemetry = telemetry.copy(isUploading = telemetry.isUploading || isUploadingLocation),
            snapshot = snapshot,
            nowMs = liveNowMs,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            QuickLocationUploadButton(
                isUploading = isUploadingLocation || telemetry.isUploading,
                enabled = !stealth,
                onClick = onUploadLocationNow,
            )
            if (travelState.isActivelyTraveling) {
                Spacer(modifier = Modifier.width(8.dp))
                CompactActionPill(
                    text = TravelCardCopy.formatCompactEntryPill(travelState),
                    leadingIcon = TravelCardCopy.iconForMode(
                        travelState.activePlan?.mode?.takeIf { it.isNotBlank() } ?: travelState.mode,
                    ),
                    onClick = onOpenTravelSheet,
                    containerColor = colors.accentSoft,
                    borderColor = colors.accentBorder,
                    contentColor = colors.accentPrimary,
                )
            }
        }
    }
}

@Composable
private fun NowPlayingStatusCard(
    enabled: Boolean,
    hasNotificationListenerPermission: Boolean,
    nowPlaying: NowPlayingInfo?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = if (enabled) colors.accentPrimary else colors.textTertiary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "正在听的歌",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        if (!enabled) {
            Text(
                text = "默认关闭",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textSecondary,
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
                text = "点此前往系统授权",
                style = MaterialTheme.typography.bodySmall,
                color = colors.accentPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (nowPlaying != null && nowPlaying.title.isNotBlank()) {
            Text(
                text = nowPlaying.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            val subtitle = listOf(nowPlaying.artist, nowPlaying.app)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "音乐播放中" }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = "此刻静悄悄",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "播放音乐时自动同步",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HealthSummaryStatusCard(
    enabled: Boolean,
    summary: HealthSummarySnapshot,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BotanicalTheme.colors
    GlassCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Favorite,
                contentDescription = null,
                tint = if (enabled) colors.coralAlert else colors.textTertiary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "健康作息",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = HealthCardCopy.formatPrimaryLine(enabled, summary),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = if (enabled) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = HealthCardCopy.formatSecondaryLine(enabled, summary),
            style = MaterialTheme.typography.bodySmall,
            color = if (enabled) colors.textSecondary else colors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OfflineJournalCard(
    roleName: String,
    entries: List<DiaryEntry>,
    compactForMomentsTab: Boolean,
    onOpenNotebook: () -> Unit,
    onAddEntryClick: () -> Unit,
    onOpenEntry: (DiaryEntry) -> Unit,
) {
    val colors = BotanicalTheme.colors
    val formatter = remember { SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()) }
    val previewLimit = if (compactForMomentsTab) 1 else 3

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
                    text = if (compactForMomentsTab) "最近手记" else "陪伴手记",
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
                    text = "哪怕在飞行模式下，也可以随时记下想和${roleName}分享的小事、照片或语音，保存在本机空间。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (compactForMomentsTab) "进入「时光」手记" else "打开陪伴手记本",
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
                                text = entry.syncStatus.label,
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
                        text = if (compactForMomentsTab) {
                            "在「时光」查看全部 ${entries.size} 篇"
                        } else {
                            "查看全部 ${entries.size} 篇手记"
                        },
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AvatarZoomOverlay(
    roleName: String,
    avatarUrl: String,
    isPaired: Boolean,
    moodLabel: String,
    moodEmoji: String,
    quote: String,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        state = backVisualState,
        onBack = onDismiss,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (colors.isDark) 0.68f else 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassCard(
            containerColor = colors.frostedCardStrong,
            cornerRadius = BotanicalRadius.Stage,
            modifier = Modifier
                .fillMaxWidth()
                .predictiveBackGraphics(backTransform)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                with(sharedTransitionScope) {
                    CompanionAvatar(
                        avatarUrl = avatarUrl,
                        roleName = roleName,
                        isPaired = isPaired,
                        shape = MaterialTheme.shapes.large,
                        fallbackIconSize = 56.dp,
                        initialStyle = MaterialTheme.typography.displaySmall,
                        modifier = Modifier
                            .size(220.dp)
                            .sharedBounds(
                                sharedContentState = rememberSharedContentState(HERO_AVATAR_SHARED_KEY),
                                animatedVisibilityScope = animatedVisibilityScope,
                            ),
                    )
                }
                Text(
                    text = "$roleName · ${moodEmoji.ifBlank { "🌿" }} ${moodLabel.ifBlank { "安静陪伴中" }}",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                if (quote.isNotBlank()) {
                    Text(
                        text = quote,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                OutlinedButton(
                    onClick = onDismiss,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("收起", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
