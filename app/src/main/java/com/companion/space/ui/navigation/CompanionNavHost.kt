package com.companion.space.ui.navigation

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.companion.space.core.model.GameDescriptor
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.search.AboutFocusTarget
import com.companion.space.core.search.HomeQuickSignal
import com.companion.space.core.search.LocalSettingsFocusCoordinator
import com.companion.space.core.search.SearchDestination
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.rememberSettingsFocusCoordinator
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.feature.games.GameRoomScreen
import com.companion.space.feature.games.GamesScreen
import com.companion.space.feature.games.StarlightGamesCatalog
import com.companion.space.feature.home.AvatarZoomOverlay
import com.companion.space.feature.home.AvatarZoomPayload
import com.companion.space.feature.home.HomeScreen
import com.companion.space.feature.map.LocalRetainedMapWebViewHost
import com.companion.space.feature.map.MapStageScreen
import com.companion.space.feature.map.MapTopSegment
import com.companion.space.feature.moment.MomentSnapSheet
import com.companion.space.feature.notebook.NoteEditorScreen
import com.companion.space.feature.notebook.NotebookScreen
import com.companion.space.feature.pairing.PairingScreen
import com.companion.space.feature.settings.AboutScreen
import com.companion.space.feature.settings.SettingsScreen
import com.companion.space.feature.settings.SettingsSearchOverlay
import com.companion.space.feature.together.CallScreen
import com.companion.space.feature.together.ReadTogetherScreen
import com.companion.space.feature.together.TogetherHubScreen
import com.companion.space.feature.together.TogetherHubSegment
import com.companion.space.feature.together.WatchTogetherScreen
import com.companion.space.feature.together.WorkRoomWebEnhancer
import com.companion.space.ui.components.FloatingNavIslandMetrics
import com.companion.space.ui.components.MainTab
import com.companion.space.ui.components.SafeWebView
import com.companion.space.ui.theme.BotanicalMotion
import com.companion.space.ui.theme.BotanicalTheme
import com.companion.space.ui.theme.CompanionPredictiveBackHandler
import com.companion.space.ui.theme.LocalBotanicalGlassBackdrop
import com.companion.space.ui.theme.botanicalGlassSource
import com.companion.space.ui.theme.predictiveBackGraphics
import com.companion.space.ui.theme.rememberPredictiveBackState
import com.companion.space.ui.theme.rememberPredictiveBackTransform
import kotlinx.coroutines.launch

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun CompanionNavHost(
    incomingAction: IncomingAppAction?,
    onConsumeIncomingAction: () -> Unit,
    onEnterPip: () -> Unit,
    hapticEngine: HapticFeedbackEngine,
    companionRepository: CompanionRepository,
    togetherRepository: TogetherRepository? = null,
    companionDisplayName: String = "伙伴",
    customRoleAliasSet: Boolean = false,
    pairingId: String = "",
    effectiveMapEnabledOverride: Boolean? = null,
    effectiveGamesEnabledOverride: Boolean? = null,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val gateMapEnabled by companionRepository.effectiveMapEnabled.collectAsStateWithLifecycle()
    val gateGamesEnabled by companionRepository.effectiveGamesEnabled.collectAsStateWithLifecycle()
    val retainedMapHost = LocalRetainedMapWebViewHost.current
    val glassBackdrop = LocalBotanicalGlassBackdrop.current

    val effectiveMapEnabled = effectiveMapEnabledOverride ?: gateMapEnabled
    val effectiveGamesEnabled = effectiveGamesEnabledOverride ?: gateGamesEnabled

    var historyItem by remember { mutableStateOf<com.companion.space.core.model.MomentHistoryRecord?>(null) }
    var pendingPairing by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var showMomentSnapSheet by remember { mutableStateOf(false) }
    var showGlobalSearchOverlay by remember { mutableStateOf(false) }
    var avatarZoomPayload by remember { mutableStateOf<AvatarZoomPayload?>(null) }
    var openHomePrivacySheetSignal by remember { mutableIntStateOf(0) }
    var signalSeq by remember { mutableIntStateOf(0) }
    var homeQuickSignal by remember { mutableStateOf<Pair<Int, HomeQuickSignal>?>(null) }
    var togetherSegmentSignal by remember { mutableStateOf<Pair<Int, TogetherHubSegment>?>(null) }
    var focusGameIdSignal by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var mapSegmentSignal by remember { mutableStateOf<Pair<Int, MapTopSegment>?>(null) }
    var focusMapPinIdSignal by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var aboutFocusSignal by remember { mutableStateOf<Pair<Int, AboutFocusTarget>?>(null) }
    val settingsFocusCoordinator = rememberSettingsFocusCoordinator()
    val navScope = rememberCoroutineScope()
    val navContext = LocalContext.current
    val roomStore = androidx.lifecycle.viewmodel.compose.viewModel<RoomLaunchStore>()
    val launchArg = navArgument("launch") { type = NavType.LongType; defaultValue = 0L }
    var accepting by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val latestPairing by androidx.compose.runtime.rememberUpdatedState(pairingId)
    val gamesVisible by androidx.compose.runtime.rememberUpdatedState(effectiveGamesEnabled)

    LaunchedEffect(pairingId, currentRoute) {
        roomStore.keepOnly(pairingId)
        if (currentRoute != MainTab.HOME.route) accepting?.cancel()
    }


    fun navigateToTabRoute(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun navigateToTab(tab: MainTab) {
        navigateToTabRoute(tab.route)
    }

    fun navigateSingleTop(route: String) {
        val target = when (route) {
            AppDestination.call() -> AppDestination.call(roomStore.hold(RoomLaunch(pairingId)))
            AppDestination.watch() -> AppDestination.watch(roomStore.hold(RoomLaunch(pairingId)))
            AppDestination.read() -> AppDestination.read(launch = roomStore.hold(RoomLaunch(pairingId)))
            else -> route
        }
        navController.navigate(target) {
            launchSingleTop = true
        }
    }

    fun popRoomOrReturnTo(routePattern: String, fallbackRoute: String) {
        navController.currentBackStackEntry?.arguments?.getLong("launch")?.let(roomStore::release)
        val popped = navController.popBackStack(routePattern, inclusive = true)
        if (!popped && !navController.popBackStack()) {
            navigateToTabRoute(fallbackRoute)
        }
    }

    // Safely release residual Map WebView (WITHOUT cancelling Activity-scoped coroutines!)
    // & guard hidden routes whenever map or games mode flips OFF
    LaunchedEffect(effectiveMapEnabled, effectiveGamesEnabled, currentRoute) {
        if (!effectiveMapEnabled) {
            runCatching { retainedMapHost?.releaseWebView() }
        }
        val redirectRoute = CompanionNavTab.resolveGuardRedirectRoute(
            currentRoute = currentRoute,
            effectiveMapEnabled = effectiveMapEnabled,
            effectiveGamesEnabled = effectiveGamesEnabled,
        )
        if (redirectRoute != null) {
            navigateToTabRoute(redirectRoute)
        }
    }

    fun launchGame(type: String, title: String, url: String, roomId: String = "", roundNumber: Int = 1) {
        if (!gamesVisible || pairingId != latestPairing) return
        val id = roomStore.hold(
            RoomLaunch(
                pairingId = pairingId,
                roomUrl = url,
                gameType = type,
                title = title,
                roomId = roomId,
                roundNumber = roundNumber.coerceAtLeast(1),
            ),
        )
        navigateSingleTop(AppDestination.gameRoom(id))
    }

    fun handleHandoff(offer: HandoffOffer) {
        val origin = navController.currentBackStackEntry ?: return
        if (accepting?.isActive == true) return
        fun active() = origin === navController.currentBackStackEntry &&
            origin.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED &&
            companionRepository.handoffOffer.value == offer && pairingId == latestPairing &&
            (offer.expiresAt <= 0.0 || offer.expiresAt * 1_000 > System.currentTimeMillis()) &&
            (offer.kind != "game" || gamesVisible)

        if (!active()) {
            Toast.makeText(navContext, "邀请已变化，请重新确认", Toast.LENGTH_SHORT).show()
            return
        }
        accepting = navScope.launch {
            val result = when {
                offer.invitationId.isNotBlank() && togetherRepository != null ->
                    togetherRepository.joinRoomInvitation(offer.invitationId)
                offer.url.isNotBlank() -> GatewayResult.Success(
                    com.companion.space.core.model.RoomCreateResult(url = offer.url, mode = offer.kind),
                )
                else -> GatewayResult.Error("邀请缺少房间地址")
            }
            if (!active()) return@launch
            if (result is GatewayResult.Error) {
                Toast.makeText(navContext, result.message, Toast.LENGTH_LONG).show()
                return@launch
            }
            val room = (result as GatewayResult.Success).data
            val expected = offer.kind.lowercase().let { if (it == "read") "novel" else it }
            val mode = room.mode.lowercase().ifBlank { expected }.let { if (it == "read") "novel" else it }
            val url = companionRepository.validateRoomUrlOnIo(room.resolvedUrl).getOrNull()
            if (!active()) return@launch
            if (mode != expected || url.isNullOrBlank() || mode !in setOf("call", "watch", "novel", "work", "game")) {
                Toast.makeText(navContext, "房间类型或地址不匹配，请核对邀请", Toast.LENGTH_LONG).show()
                return@launch
            }
            if (mode == "game") {
                val resolvedGameType = resolveHandoffGameType(
                    roomGameType = room.gameType,
                    offerGameType = offer.gameType,
                    offerTitle = offer.title,
                    catalog = companionRepository.availableGameCatalog.value,
                )
                launchGame(
                    type = resolvedGameType,
                    title = offer.title.ifBlank { "接力对局" },
                    url = url,
                    roomId = room.roomId,
                    roundNumber = room.roundNumber.coerceAtLeast(1),
                )
            } else {
                val id = roomStore.hold(RoomLaunch(pairingId, url))
                navigateSingleTop(
                    when (mode) {
                        "call" -> AppDestination.call(id)
                        "watch" -> AppDestination.watch(id)
                        "novel" -> AppDestination.read(launch = id)
                        else -> AppDestination.workRoom(id)
                    },
                )
            }
            if (companionRepository.handoffOffer.value == offer) companionRepository.dismissHandoff()
        }
    }

    @Composable
    fun roomFor(entry: androidx.navigation.NavBackStackEntry): RoomLaunch? {
        val id = entry.arguments?.getLong("launch") ?: 0L
        if (id == 0L && entry.destination.route == AppDestination.READ_PATTERN && (entry.arguments?.getLong("bookId") ?: 0L) > 0L) {
            return RoomLaunch(pairingId)
        }
        val request = roomStore.read(id, pairingId)
        if (request == null) {
            LaunchedEffect(entry) {
                if (entry == navController.currentBackStackEntry) {
                    Toast.makeText(navContext, "请重新选择房间", Toast.LENGTH_SHORT).show()
                    if (!navController.popBackStack()) navigateToTab(MainTab.TOGETHER)
                }
            }
        }
        return request
    }

    LaunchedEffect(incomingAction, effectiveMapEnabled, effectiveGamesEnabled) {
        val action = incomingAction ?: return@LaunchedEffect
        when (action) {
            IncomingAppAction.OpenLocationPrivacy -> {
                navigateToTab(MainTab.HOME)
                openHomePrivacySheetSignal++
            }
            is IncomingAppAction.OpenMomentSnap -> {
                showMomentSnapSheet = true
            }

            is IncomingAppAction.OpenMapTab -> {
                if (effectiveMapEnabled) {
                    navigateToTab(MainTab.MAP)
                } else {
                    // Safe pure-companion deep-link fallback: Home + Location Privacy Sheet (zero black screen!)
                    navigateToTab(MainTab.HOME)
                    openHomePrivacySheetSignal++
                }
            }

            is IncomingAppAction.OpenMapScene -> {
                if (effectiveMapEnabled) {
                    signalSeq++
                    mapSegmentSignal = signalSeq to MapTopSegment.SCENE
                    navigateToTab(MainTab.MAP)
                } else {
                    navigateToTab(MainTab.HOME)
                }
            }

            is IncomingAppAction.OpenPostcard -> {
                if (effectiveMapEnabled && action.pinId.isNotBlank()) {
                    signalSeq++
                    focusMapPinIdSignal = signalSeq to action.pinId
                    navigateToTab(MainTab.MAP)
                } else {
                    navigateToTab(MainTab.HOME)
                    navigateSingleTop(AppDestination.NOTEBOOK)
                }
            }

            is IncomingAppAction.OpenNotebook -> {
                navigateToTab(MainTab.HOME)
                navigateSingleTop(AppDestination.NOTEBOOK)
            }

            is IncomingAppAction.OpenGamesTab -> {
                if (effectiveGamesEnabled) {
                    navigateToTab(MainTab.GAMES)
                } else {
                    navigateToTab(MainTab.TOGETHER)
                }
            }

            is IncomingAppAction.OpenCall -> {
                navigateSingleTop(AppDestination.call())
            }

            is IncomingAppAction.OpenSettingsTab -> {
                navigateToTab(MainTab.SETTINGS)
            }

            is IncomingAppAction.OpenPairingQr -> {
                val request = ++signalSeq
                pendingPairing = request.toLong() to action.rawUri
                navController.navigate(AppDestination.pairing(request.toLong())) {
                    if (currentRoute == AppDestination.PAIRING_PATTERN) {
                        popUpTo(AppDestination.PAIRING_PATTERN) { inclusive = true }
                    }
                }
            }
        }
        onConsumeIncomingAction()
    }

    fun openGlobalSearch() {
        hapticEngine.perform(HapticEmotion.TAB_TICK)
        showGlobalSearchOverlay = true
    }

    fun handleSearchDestination(destination: SearchDestination) {
        when (destination) {
            is SearchDestination.SettingsAnchor -> {
                navigateToTab(MainTab.SETTINGS)
                settingsFocusCoordinator.requestFocus(destination.anchor)
            }

            is SearchDestination.SettingsSheet -> {
                navigateToTab(MainTab.SETTINGS)
                settingsFocusCoordinator.requestDirectSheet(
                    sheet = destination.sheet,
                    fallbackAnchor = destination.fallbackAnchor,
                )
            }

            is SearchDestination.AppRoute -> {
                val resolvedRoute = destination.routeResolver(effectiveMapEnabled)
                // Defense-in-depth: never route to hidden tab_map in pure companion mode
                if (!effectiveMapEnabled && resolvedRoute == MainTab.MAP.route) {
                    navigateToTab(MainTab.SETTINGS)
                    settingsFocusCoordinator.requestFocus(SettingAnchorKey.CONN_MAP_FEATURE_MODE)
                    return
                }
                if (!effectiveGamesEnabled && resolvedRoute == MainTab.GAMES.route) {
                    navigateToTab(MainTab.SETTINGS)
                    settingsFocusCoordinator.requestFocus(SettingAnchorKey.CONN_GAME_FEATURE_MODE)
                    return
                }
                destination.aboutTarget?.let { target ->
                    signalSeq++
                    aboutFocusSignal = signalSeq to target
                }
                if (AppDestination.isMainTabRoute(resolvedRoute)) {
                    navigateToTabRoute(resolvedRoute)
                } else {
                    navigateSingleTop(resolvedRoute)
                }
            }

            is SearchDestination.HomeSignal -> {
                navigateToTab(MainTab.HOME)
                signalSeq++
                homeQuickSignal = signalSeq to destination.signal
            }

            is SearchDestination.OpenMomentSnap -> {
                showMomentSnapSheet = true
            }

            is SearchDestination.GameLaunch -> {
                if (!effectiveGamesEnabled) {
                    navigateToTab(MainTab.SETTINGS)
                    settingsFocusCoordinator.requestFocus(SettingAnchorKey.CONN_GAME_FEATURE_MODE)
                    return
                }
                signalSeq++
                focusGameIdSignal = signalSeq to destination.gameId
                navigateToTab(MainTab.GAMES)
            }

            is SearchDestination.OfflineMoment -> historyItem = destination.record
            is SearchDestination.OfflineNote -> {
                navigateSingleTop(AppDestination.noteEditor(destination.noteId))
            }

            is SearchDestination.OfflineBook -> {
                navigateSingleTop(AppDestination.read(destination.bookId))
            }
        }
    }

    historyItem?.let { moment ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { historyItem = null },
            title = { androidx.compose.material3.Text("此刻回忆") },
            text = {
                androidx.compose.material3.Text(
                    listOf(
                        java.text.DateFormat.getDateTimeInstance().format(java.util.Date(moment.createdAtMs)),
                        moment.locationLabel,
                        moment.caption.ifBlank { "已记录" },
                        if (moment.pinnedToMap) "已保存到地图" else "",
                    ).filter(String::isNotBlank).joinToString("\n"),
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { historyItem = null }) {
                    androidx.compose.material3.Text("关闭")
                }
            },
        )
    }

    val showBottomIsland = AppDestination.isMainTabRoute(currentRoute)
    val useMapRail = with(LocalConfiguration.current) {
        FloatingNavIslandMetrics.useMapRail(screenWidthDp, screenHeightDp)
    }

    CompositionLocalProvider(LocalSettingsFocusCoordinator provides settingsFocusCoordinator) {
        SharedTransitionLayout(modifier = modifier.fillMaxSize()) {
        val sharedScope = this

        Box(modifier = Modifier.fillMaxSize()) {
            val enableNavBackdropSource = showBottomIsland && currentRoute != MainTab.MAP.route
            LaunchedEffect(glassBackdrop, enableNavBackdropSource) {
                if (!enableNavBackdropSource) {
                    glassBackdrop?.invalidateRecordedContent()
                }
            }
            NavHost(
                navController = navController,
                startDestination = MainTab.HOME.route,
                modifier = Modifier
                    .fillMaxSize()
                    .let { m ->
                        if (glassBackdrop != null) {
                            m.botanicalGlassSource(glassBackdrop, enabled = enableNavBackdropSource)
                        } else {
                            m
                        }
                    },
                enterTransition = {
                    fadeIn(animationSpec = BotanicalMotion.effectsDefault()) +
                        scaleIn(
                            initialScale = 0.985f,
                            animationSpec = BotanicalMotion.spatialDefault(),
                        )
                },
                exitTransition = {
                    fadeOut(animationSpec = BotanicalMotion.effectsDefault())
                },
                popEnterTransition = {
                    fadeIn(animationSpec = BotanicalMotion.effectsDefault()) +
                        scaleIn(
                            initialScale = 0.97f,
                            animationSpec = BotanicalMotion.spatialDefault(),
                        )
                },
                popExitTransition = {
                    fadeOut(animationSpec = BotanicalMotion.effectsDefault()) +
                        scaleOut(
                            targetScale = 0.96f,
                            animationSpec = BotanicalMotion.spatialDefault(),
                        )
                },
            ) {
                composable(MainTab.HOME.route) {
                    HomeScreen(
                        onOpenMomentSnap = { showMomentSnapSheet = true },
                        onOpenMapTab = {
                            if (effectiveMapEnabled) {
                                navigateToTab(MainTab.MAP)
                            } else {
                                openHomePrivacySheetSignal++
                            }
                        },
                        onOpenMapScene = {
                            if (effectiveMapEnabled) {
                                signalSeq++
                                mapSegmentSignal = signalSeq to MapTopSegment.SCENE
                                navigateToTab(MainTab.MAP)
                            } else {
                                openHomePrivacySheetSignal++
                            }
                        },
                        onOpenSettingsTab = { navigateToTab(MainTab.SETTINGS) },
                        onOpenPairing = { navController.navigate(AppDestination.pairing()) },
                        onAcceptHandoff = ::handleHandoff,
                        showGameHandoffs = effectiveGamesEnabled,
                        onOpenNotebook = {
                            navigateSingleTop(AppDestination.NOTEBOOK)
                        },
                        onOpenNoteEditor = { noteId -> navigateSingleTop(AppDestination.noteEditor(noteId)) },
                        onOpenGlobalSearch = ::openGlobalSearch,
                        effectiveMapEnabledOverride = effectiveMapEnabled,
                        openPrivacySheetSignal = openHomePrivacySheetSignal,
                        onConsumeOpenPrivacySheet = { openHomePrivacySheetSignal = 0 },
                        homeQuickSignal = homeQuickSignal,
                        onConsumeHomeQuickSignal = { homeQuickSignal = null },
                        sharedTransitionScope = sharedScope,
                        isAvatarZoomOpen = avatarZoomPayload != null,
                        onOpenAvatarZoom = { avatarZoomPayload = it },
                    )
                }

                composable(MainTab.TOGETHER.route) {
                    TogetherHubScreen(
                        onOpenCall = { navigateSingleTop(AppDestination.call()) },
                        onOpenWatch = { mediaUrl ->
                            val id = roomStore.hold(RoomLaunch(pairingId, mediaUrl = mediaUrl))
                            navigateSingleTop(AppDestination.watch(id))
                        },
                        onOpenRead = { bookId ->
                            val id = roomStore.hold(RoomLaunch(pairingId))
                            navigateSingleTop(AppDestination.read(bookId, id))
                        },
                        onOpenWorkRoom = { url ->
                            val id = roomStore.hold(RoomLaunch(pairingId, url))
                            navigateSingleTop(AppDestination.workRoom(id))
                        },
                        showMergedGamesSegment = false,
                        onOpenGameRoom = { type, title, url, roomId ->
                            launchGame(type, title, url, roomId)
                        },
                        onOpenGameRoomWithRound = { type, title, url, roomId, roundNumber ->
                            launchGame(type, title, url, roomId, roundNumber)
                        },
                        selectSegmentSignal = togetherSegmentSignal,
                        onConsumeSelectSegment = { togetherSegmentSignal = null },
                        focusGameIdSignal = focusGameIdSignal,
                        onConsumeFocusGameId = { focusGameIdSignal = null },
                    )
                }

                // Hot-upgrade compatibility route for v1.0.0 users previously parked on `tab_moments`:
                // smoothly redirects to HOME -> pushed full-screen「时光手记」(`NOTEBOOK`).
                composable(AppDestination.MOMENTS_TAB) {
                    LaunchedEffect(Unit) {
                        navigateToTab(MainTab.HOME)
                        navigateSingleTop(AppDestination.NOTEBOOK)
                    }
                }

                // Independent first-class「游戏」Bottom-Nav Tab (107-game Botanical Hub)
                composable(MainTab.GAMES.route) {
                    if (effectiveGamesEnabled) {
                        GamesScreen(
                            onOpenGameRoom = { type, title, url, roomId ->
                                launchGame(type, title, url, roomId)
                            },
                            onOpenGameRoomWithRound = { type, title, url, roomId, roundNumber ->
                                launchGame(type, title, url, roomId, roundNumber)
                            },
                            embeddedInTogether = false,
                            focusGameIdSignal = focusGameIdSignal,
                            onConsumeFocusGameId = { focusGameIdSignal = null },
                        )
                    } else {
                        LaunchedEffect(Unit) {
                            navigateToTab(MainTab.TOGETHER)
                        }
                    }
                }

                composable(MainTab.MAP.route) {
                    if (effectiveMapEnabled) {
                        MapStageScreen(
                            useNavigationRail = useMapRail,
                            initialSegmentSignal = mapSegmentSignal,
                            onConsumeInitialSegment = { mapSegmentSignal = null },
                            focusPinIdSignal = focusMapPinIdSignal,
                            onConsumeFocusPinId = { focusMapPinIdSignal = null },
                            onNavigateToCottage = { navigateToTab(MainTab.HOME) },
                            onCloseMapView = { navigateToTab(MainTab.HOME) },
                        )
                    } else {
                        LaunchedEffect(Unit) {
                            navigateToTab(MainTab.HOME)
                        }
                    }
                }

                composable(MainTab.SETTINGS.route) {
                    SettingsScreen(
                        onOpenPairing = { navController.navigate(AppDestination.pairing()) },
                        onOpenAbout = { navigateSingleTop(AppDestination.ABOUT) },
                        onOpenGlobalSearch = ::openGlobalSearch,
                        focusCoordinator = settingsFocusCoordinator,
                    )
                }

                composable(AppDestination.ABOUT) {
                    AboutScreen(
                        onNavigateBack = { navController.popBackStack() },
                        focusTargetSignal = aboutFocusSignal,
                        onConsumeFocusTarget = { aboutFocusSignal = null },
                    )
                }

                composable(AppDestination.NOTEBOOK) {
                    NotebookScreen(
                        onNavigateBack = { navController.popBackStack() },
                        onOpenNoteEditor = { noteId -> navigateSingleTop(AppDestination.noteEditor(noteId)) },
                        isPrimaryTab = false,
                        onOpenMomentSnap = { showMomentSnapSheet = true },
                        sharedTransitionScope = sharedScope,
                        animatedVisibilityScope = this,
                    )
                }

                composable(
                    route = AppDestination.NOTE_EDITOR_PATTERN,
                    arguments = listOf(navArgument("noteId") { type = NavType.LongType; defaultValue = -1L }),
                ) { entry ->
                    val noteId = entry.arguments?.getLong("noteId") ?: -1L
                    NoteEditorScreen(
                        noteId = noteId,
                        onNavigateBack = { navController.popBackStack() },
                        sharedTransitionScope = sharedScope,
                        animatedVisibilityScope = this,
                    )
                }

                composable(
                    route = AppDestination.PAIRING_PATTERN,
                    arguments = listOf(navArgument("request") { type = NavType.LongType; defaultValue = 0L }),
                ) { entry ->
                    val request = entry.arguments?.getLong("request") ?: 0L
                    PairingScreen(
                        initialQrUri = pendingPairing?.takeIf { it.first == request }?.second,
                        onConsumeExternalQr = { if (pendingPairing?.first == request) pendingPairing = null },
                        onPairedSuccess = {
                            pendingPairing = null
                            navController.navigate(MainTab.HOME.route) {
                                popUpTo(navController.graph.findStartDestination().id)
                                launchSingleTop = true
                            }
                        },
                        onNavigateBack = { navController.popBackStack() },
                    )
                }

                composable(
                    route = AppDestination.CALL_PATTERN,
                    arguments = listOf(launchArg),
                ) { entry ->
                    val url = (roomFor(entry) ?: return@composable).roomUrl
                    CallScreen(
                        roomUrl = url,
                        onEnterPip = onEnterPip,
                        onNavigateBack = { popRoomOrReturnTo(AppDestination.CALL_PATTERN, MainTab.TOGETHER.route) },
                    )
                }

                composable(
                    route = AppDestination.WATCH_PATTERN,
                    arguments = listOf(launchArg),
                ) { entry ->
                    val target = roomFor(entry) ?: return@composable
                    val roomUrl = target.roomUrl
                    val mediaUrl = target.mediaUrl
                    WatchTogetherScreen(
                        roomUrl = roomUrl,
                        initialMediaUrl = mediaUrl,
                        onEnterPip = onEnterPip,
                        onNavigateBack = { popRoomOrReturnTo(AppDestination.WATCH_PATTERN, MainTab.TOGETHER.route) },
                    )
                }

                composable(
                    route = AppDestination.READ_PATTERN,
                    arguments = listOf(
                        navArgument("bookId") { type = NavType.LongType; defaultValue = -1L },
                        launchArg,
                    ),
                ) { entry ->
                    val bookId = entry.arguments?.getLong("bookId")?.takeIf { it > 0L }
                    val roomUrl = (roomFor(entry) ?: return@composable).roomUrl
                    ReadTogetherScreen(
                        initialBookId = bookId,
                        initialRoomUrl = roomUrl,
                        onNavigateBack = { popRoomOrReturnTo(AppDestination.READ_PATTERN, MainTab.TOGETHER.route) },
                    )
                }

                composable(
                    route = AppDestination.WORK_PATTERN,
                    arguments = listOf(launchArg),
                ) { entry ->
                    val url = (roomFor(entry) ?: return@composable).roomUrl.orEmpty()
                    WorkRoomScreen(
                        roomUrl = url,
                        roleName = companionDisplayName,
                        customRoleAliasSet = customRoleAliasSet,
                        validateUrlOnIo = companionRepository::validateRoomUrlOnIo,
                        onNavigateBack = { popRoomOrReturnTo(AppDestination.WORK_PATTERN, MainTab.TOGETHER.route) },
                    )
                }

                composable(
                    route = AppDestination.GAME_ROOM_PATTERN,
                    arguments = listOf(launchArg),
                ) { entry ->
                    val target = roomFor(entry) ?: return@composable
                    val type = target.gameType
                    val title = target.title
                    val url = target.roomUrl.orEmpty()
                    val targetRoomId = target.roomId
                    val targetRoundNumber = target.roundNumber.coerceAtLeast(1)
                    val gameFallbackRoute = if (effectiveGamesEnabled) MainTab.GAMES.route else MainTab.TOGETHER.route
                    GameRoomScreen(
                        gameType = type,
                        gameTitle = title,
                        roomUrl = url,
                        roomId = targetRoomId,
                        initialRoundNumber = targetRoundNumber,
                        onExitRoom = { popRoomOrReturnTo(AppDestination.GAME_ROOM_PATTERN, gameFallbackRoute) },
                        onOpenNoteEditor = { noteId ->
                            navigateSingleTop(AppDestination.noteEditor(noteId))
                        },
                    )
                }
            }

            if (showBottomIsland) {
                val rail = useMapRail && currentRoute == MainTab.MAP.route
                GoldenNavIsland(
                    useRail = rail,
                    effectiveMapEnabled = effectiveMapEnabled,
                    effectiveGamesEnabled = effectiveGamesEnabled,
                    currentRoute = currentRoute,
                    onSelectRoute = ::navigateToTabRoute,
                    onHaptic = hapticEngine::perform,
                    enableBackdropBlur = enableNavBackdropSource,
                    modifier = Modifier.align(if (rail) Alignment.CenterStart else Alignment.BottomCenter),
                )
            }

            // Top-level SharedTransitionLayout AvatarZoomOverlay strictly ABOVE GoldenNavIsland!
            var lastZoomPayload by remember { mutableStateOf<AvatarZoomPayload?>(null) }
            if (avatarZoomPayload != null) {
                lastZoomPayload = avatarZoomPayload
            }
            AnimatedVisibility(
                visible = avatarZoomPayload != null,
                enter = fadeIn(BotanicalMotion.effectsDefault()),
                exit = fadeOut(BotanicalMotion.effectsDefault()),
                modifier = Modifier.fillMaxSize(),
            ) {
                lastZoomPayload?.let { zoom ->
                    AvatarZoomOverlay(
                        roleName = zoom.roleName,
                        avatarUrl = zoom.avatarUrl,
                        isPaired = zoom.isPaired,
                        moodLabel = zoom.moodLabel,
                        moodEmoji = zoom.moodEmoji,
                        quote = zoom.quote,
                        sharedTransitionScope = sharedScope,
                        animatedVisibilityScope = this,
                        onDismiss = { avatarZoomPayload = null },
                    )
                }
            }

            if (showMomentSnapSheet) {
                MomentSnapSheet(
                    onDismiss = { showMomentSnapSheet = false },
                    effectiveMapEnabledOverride = effectiveMapEnabled,
                )
            }

            SettingsSearchOverlay(
                visible = showGlobalSearchOverlay,
                effectiveMapEnabled = effectiveMapEnabled,
                effectiveGamesEnabled = effectiveGamesEnabled,
                onDismiss = { showGlobalSearchOverlay = false },
                onNavigateDestination = ::handleSearchDestination,
            )
        }
    }
    }
}

@Composable
private fun WorkRoomScreen(
    roomUrl: String,
    roleName: String,
    customRoleAliasSet: Boolean,
    validateUrlOnIo: suspend (String) -> Result<String>,
    onNavigateBack: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    var hasExited by remember { mutableStateOf(false) }
    val polishScript = remember(roleName, colors.isDark, customRoleAliasSet) {
        WorkRoomWebEnhancer.buildPolishScript(roleName, colors.isDark, customRoleAliasSet)
    }

    fun performExit() {
        if (hasExited) return
        hasExited = true
        onNavigateBack()
    }

    val backVisualState = rememberPredictiveBackState()
    val backTransform = rememberPredictiveBackTransform(backVisualState)
    CompanionPredictiveBackHandler(
        enabled = !hasExited,
        state = backVisualState,
        onBack = ::performExit,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .predictiveBackGraphics(backTransform)
            .background(colors.background)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::performExit) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
            }
            Text(
                text = "工作协同空间",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
        }
        SafeWebView(
            url = roomUrl,
            validateUrlOnIo = validateUrlOnIo,
            visibleDocumentScript = polishScript,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
    }
}

internal fun resolveHandoffGameType(
    roomGameType: String,
    offerGameType: String,
    offerTitle: String,
    catalog: List<GameDescriptor>,
): String {
    fun resolveNamespaceIfBare(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.contains(':')) return clean
        val matches = catalog.filter { it.canonicalKind.equals(clean, ignoreCase = true) && it.resolvedId.isNotBlank() }
        if (matches.isEmpty()) return clean
        val externalMatch = matches.firstOrNull { desc ->
            desc.resolvedId.startsWith("ext:", ignoreCase = true) ||
                (!desc.engine.equals("native_v2", ignoreCase = true) && !desc.resolvedId.startsWith("native_v2:", ignoreCase = true))
        }
        return (externalMatch ?: matches.first()).resolvedId
    }

    val fromRoom = roomGameType.trim()
    if (fromRoom.isNotEmpty() && !fromRoom.equals("handoff", ignoreCase = true)) {
        return resolveNamespaceIfBare(fromRoom)
    }
    val fromOffer = offerGameType.trim()
    if (fromOffer.isNotEmpty() && !fromOffer.equals("handoff", ignoreCase = true)) {
        return resolveNamespaceIfBare(fromOffer)
    }
    val cleanTitle = offerTitle.trim()
    if (cleanTitle.isNotEmpty()) {
        catalog.firstOrNull { desc ->
            val descTitle = desc.resolvedTitle.trim()
            descTitle.equals(cleanTitle, ignoreCase = true) ||
                (descTitle.length >= 2 && cleanTitle.contains(descTitle, ignoreCase = true))
        }?.resolvedId?.takeIf { it.isNotBlank() }?.let { return it }
        StarlightGamesCatalog.webUiEntries.firstOrNull {
            it.title.equals(cleanTitle, ignoreCase = true) ||
                (it.title.length >= 2 && cleanTitle.contains(it.title, ignoreCase = true))
        }?.id?.let { return resolveNamespaceIfBare(it) }
    }
    return "handoff"
}
