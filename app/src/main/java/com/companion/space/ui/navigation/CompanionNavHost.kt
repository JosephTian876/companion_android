package com.companion.space.ui.navigation

import android.net.Uri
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
import com.companion.space.feature.home.AvatarZoomOverlay
import com.companion.space.feature.home.AvatarZoomPayload
import com.companion.space.feature.home.HomeScreen
import com.companion.space.feature.map.LocalRetainedMapWebViewHost
import com.companion.space.feature.map.MapStageScreen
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
    var aboutFocusSignal by remember { mutableStateOf<Pair<Int, AboutFocusTarget>?>(null) }
    val settingsFocusCoordinator = rememberSettingsFocusCoordinator()
    val navScope = rememberCoroutineScope()
    val navContext = LocalContext.current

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
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    fun popRoomOrReturnTo(routePattern: String, fallbackRoute: String) {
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

    fun openResolvedHandoff(kind: String, title: String, resolvedUrl: String) {
        when (kind.lowercase()) {
            "call" -> navigateSingleTop(AppDestination.call(resolvedUrl))
            "watch" -> navigateSingleTop(AppDestination.watch(roomUrl = resolvedUrl))
            "read", "novel" -> navigateSingleTop(AppDestination.read(roomUrl = resolvedUrl))
            "game" -> navigateSingleTop(
                AppDestination.gameRoom("handoff", title.ifBlank { "接力对局" }, resolvedUrl),
            )
            else -> if (resolvedUrl.isNotBlank()) {
                navigateSingleTop(AppDestination.workRoom(resolvedUrl))
            }
        }
    }

    fun handleHandoff(offer: HandoffOffer) {
        if (offer.url.isNotBlank()) {
            openResolvedHandoff(offer.kind, offer.title, offer.url)
            return
        }
        if (offer.invitationId.isBlank() || togetherRepository == null) {
            runCatching {
                Toast.makeText(navContext, "房间连接信息不完整，请从一起做页面重新发起", Toast.LENGTH_SHORT).show()
            }
            return
        }
        navScope.launch {
            when (val res = togetherRepository.joinRoomInvitation(offer.invitationId)) {
                is GatewayResult.Success -> {
                    val resolvedUrl = res.data.resolvedUrl
                    if (resolvedUrl.isBlank()) {
                        runCatching {
                            Toast.makeText(navContext, "未能获取房间链接，请稍后重试", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        val resolvedKind = res.data.mode.ifBlank { offer.kind }
                        openResolvedHandoff(resolvedKind, offer.title, resolvedUrl)
                    }
                }
                is GatewayResult.Error -> {
                    val msg = res.message.ifBlank { "加入房间失败，请检查网络连接或重试" }
                    runCatching {
                        Toast.makeText(navContext, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    LaunchedEffect(incomingAction, effectiveMapEnabled) {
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

            is IncomingAppAction.OpenNotebook -> {
                if (!effectiveMapEnabled) {
                    navigateToTabRoute(AppDestination.MOMENTS_TAB)
                } else {
                    navigateSingleTop(AppDestination.NOTEBOOK)
                }
            }

            is IncomingAppAction.OpenCall -> {
                navController.navigate(AppDestination.call())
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
                if (destination.openTogetherGamesSegment && !effectiveMapEnabled && effectiveGamesEnabled) {
                    signalSeq++
                    togetherSegmentSignal = signalSeq to TogetherHubSegment.PLAY_GAMES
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
                if (!effectiveMapEnabled) {
                    signalSeq++
                    togetherSegmentSignal = signalSeq to TogetherHubSegment.PLAY_GAMES
                    navigateToTab(MainTab.TOGETHER)
                } else {
                    navigateToTab(MainTab.GAMES)
                }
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
                        onOpenSettingsTab = { navigateToTab(MainTab.SETTINGS) },
                        onOpenPairing = { navController.navigate(AppDestination.pairing()) },
                        onAcceptHandoff = ::handleHandoff,
                        onOpenNotebook = {
                            if (!effectiveMapEnabled) {
                                navigateToTabRoute(AppDestination.MOMENTS_TAB)
                            } else {
                                navigateSingleTop(AppDestination.NOTEBOOK)
                            }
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
                        onOpenWatch = { mediaUrl -> navigateSingleTop(AppDestination.watch(mediaUrl = mediaUrl)) },
                        onOpenRead = { bookId -> navigateSingleTop(AppDestination.read(bookId)) },
                        onOpenWorkRoom = { url -> navigateSingleTop(AppDestination.workRoom(url)) },
                        showMergedGamesSegment = !effectiveMapEnabled && effectiveGamesEnabled,
                        onOpenGameRoom = { type, title, url ->
                            navigateSingleTop(AppDestination.gameRoom(type, title, url))
                        },
                        selectSegmentSignal = togetherSegmentSignal,
                        onConsumeSelectSegment = { togetherSegmentSignal = null },
                        focusGameIdSignal = focusGameIdSignal,
                        onConsumeFocusGameId = { focusGameIdSignal = null },
                    )
                }

                // Golden 4-Tab first-class「时光」Tab (Notebook + Anniversaries + Moments Wall)
                composable(AppDestination.MOMENTS_TAB) {
                    NotebookScreen(
                        onNavigateBack = { navigateToTab(MainTab.HOME) },
                        onOpenNoteEditor = { noteId -> navigateSingleTop(AppDestination.noteEditor(noteId)) },
                        isPrimaryTab = true,
                        onOpenMomentSnap = { showMomentSnapSheet = true },
                        sharedTransitionScope = sharedScope,
                        animatedVisibilityScope = this,
                    )
                }

                // Preserved route alias for legacy shortcuts and full 5-Tab mode
                composable(MainTab.GAMES.route) {
                    if (effectiveGamesEnabled) {
                        GamesScreen(
                            onOpenGameRoom = { type, title, url ->
                                navigateSingleTop(AppDestination.gameRoom(type, title, url))
                            },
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
                    arguments = listOf(navArgument("roomUrl") { type = NavType.StringType; defaultValue = "" }),
                ) { entry ->
                    val url = Uri.decode(entry.arguments?.getString("roomUrl").orEmpty()).ifBlank { null }
                    CallScreen(
                        roomUrl = url,
                        onEnterPip = onEnterPip,
                        onNavigateBack = { popRoomOrReturnTo(AppDestination.CALL_PATTERN, MainTab.TOGETHER.route) },
                    )
                }

                composable(
                    route = AppDestination.WATCH_PATTERN,
                    arguments = listOf(
                        navArgument("roomUrl") { type = NavType.StringType; defaultValue = "" },
                        navArgument("mediaUrl") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) { entry ->
                    val roomUrl = Uri.decode(entry.arguments?.getString("roomUrl").orEmpty()).ifBlank { null }
                    val mediaUrl = Uri.decode(entry.arguments?.getString("mediaUrl").orEmpty()).ifBlank { null }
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
                        navArgument("roomUrl") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) { entry ->
                    val bookId = entry.arguments?.getLong("bookId")?.takeIf { it > 0L }
                    val roomUrl = Uri.decode(entry.arguments?.getString("roomUrl").orEmpty()).ifBlank { null }
                    ReadTogetherScreen(
                        initialBookId = bookId,
                        initialRoomUrl = roomUrl,
                        onNavigateBack = { popRoomOrReturnTo(AppDestination.READ_PATTERN, MainTab.TOGETHER.route) },
                    )
                }

                composable(
                    route = AppDestination.WORK_PATTERN,
                    arguments = listOf(navArgument("roomUrl") { type = NavType.StringType; defaultValue = "" }),
                ) { entry ->
                    val url = Uri.decode(entry.arguments?.getString("roomUrl").orEmpty())
                    WorkRoomScreen(
                        roomUrl = url,
                        roleName = companionDisplayName,
                        validateUrlOnIo = companionRepository::validateRoomUrlOnIo,
                        onNavigateBack = { popRoomOrReturnTo(AppDestination.WORK_PATTERN, MainTab.TOGETHER.route) },
                    )
                }

                composable(
                    route = AppDestination.GAME_ROOM_PATTERN,
                    arguments = listOf(
                        navArgument("type") { type = NavType.StringType; defaultValue = "" },
                        navArgument("title") { type = NavType.StringType; defaultValue = "" },
                        navArgument("url") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) { entry ->
                    val type = Uri.decode(entry.arguments?.getString("type").orEmpty())
                    val title = Uri.decode(entry.arguments?.getString("title").orEmpty())
                    val url = Uri.decode(entry.arguments?.getString("url").orEmpty())
                    val gameFallbackRoute = if (effectiveMapEnabled && effectiveGamesEnabled) {
                        MainTab.GAMES.route
                    } else {
                        MainTab.TOGETHER.route
                    }
                    GameRoomScreen(
                        gameType = type,
                        gameTitle = title,
                        roomUrl = url,
                        onExitRoom = { popRoomOrReturnTo(AppDestination.GAME_ROOM_PATTERN, gameFallbackRoute) },
                        onOpenNoteEditor = { noteId ->
                            navigateSingleTop(AppDestination.noteEditor(noteId))
                        },
                    )
                }
            }

            if (showBottomIsland) {
                GoldenNavIsland(
                    effectiveMapEnabled = effectiveMapEnabled,
                    effectiveGamesEnabled = effectiveGamesEnabled,
                    currentRoute = currentRoute,
                    onSelectRoute = ::navigateToTabRoute,
                    onHaptic = hapticEngine::perform,
                    enableBackdropBlur = enableNavBackdropSource,
                    modifier = Modifier.align(Alignment.BottomCenter),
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
    validateUrlOnIo: suspend (String) -> Result<String>,
    onNavigateBack: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    var hasExited by remember { mutableStateOf(false) }
    val polishScript = remember(roleName, colors.isDark) {
        WorkRoomWebEnhancer.buildPolishScript(roleName = roleName, isDark = colors.isDark)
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
            onPageFinishedScript = polishScript,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
    }
}
