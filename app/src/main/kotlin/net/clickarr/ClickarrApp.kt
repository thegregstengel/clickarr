package net.clickarr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import androidx.navigation.compose.rememberNavController
import net.clickarr.core.model.ChannelId
import net.clickarr.feature.channels.ChannelEditorScreen
import net.clickarr.feature.channels.HolidaysScreen
import net.clickarr.feature.channels.SuggestScreen
import net.clickarr.feature.guide.PrevueChannelScreen
import net.clickarr.feature.player.PlayerScreen
import net.clickarr.feature.player.PlayerViewModel
import net.clickarr.feature.setup.SetupScreen
import net.clickarr.playback.core.VideoHostMode
import net.clickarr.playback.core.videoHostMode
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrPalettes
import net.clickarr.ui.design.ClickarrTheme

/**
 * Start route: setup when no server is connected, otherwise the player (television starts playing).
 * The shell (Guide, Channels, Favorites, Settings) sits behind Back from the player.
 */
@Composable
fun ClickarrApp(onExit: () -> Unit, viewModel: AppViewModel = hiltViewModel()) {
    val theme by viewModel.theme.collectAsState()
    ClickarrTheme(ClickarrPalettes.byName(theme)) { AppContent(onExit, viewModel) }
}

@Composable
private fun AppContent(onExit: () -> Unit, viewModel: AppViewModel) {
    val ready by viewModel.ready.collectAsState()
    val hasServer by viewModel.hasServer.collectAsState()
    val hadChannels by viewModel.hadChannelsAtStart.collectAsState()
    val uiScale by viewModel.uiScale.collectAsState()
    if (!ready) {
        Box(Modifier.fillMaxSize().background(ClickarrColors.BgBase))
        return
    }
    val nav = rememberNavController()
    // With a server but no channels, Settings, Channels is the only useful place to land; the player would be black.
    val start = remember { if (!hasServer) Routes.SETUP else if (hadChannels) Routes.PLAYER else Routes.shell("settings", "channels") }
    // Settings, Appearance, Size: the design is drawn for 1080p at xhdpi, which fills a TV edge to edge.
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density * uiScale, base.fontScale)) {
        AppNav(nav, start, onExit)
    }
}

@Composable
private fun AppNav(nav: NavHostController, start: String, onExit: () -> Unit) {
    val exitGate = rememberExitConfirmGate()
    var hasWatched by remember { mutableStateOf(start == Routes.PLAYER) }
    var shellShowsGuide by remember { mutableStateOf(false) }
    var insetBounds by remember { mutableStateOf<Rect?>(null) }
    var pendingChannel by remember { mutableStateOf<ChannelId?>(null) }
    // Activity scope: AppNav sits outside NavHost, so this player survives player <-> shell navigation.
    val playerVm: PlayerViewModel? = if (hasWatched) hiltViewModel<PlayerViewModel>() else null
    // Observe only distinct (hasChannel, isIdle) transitions so 10-second position ticks never recompose the app root.
    val session = if (playerVm == null) (false to true) else playerVm.sessionActive.collectAsState().value
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val mode = videoHostMode(
        onPlayerRoute = route == Routes.PLAYER,
        onShellRoute = route?.startsWith("shell") == true,
        shellShowsGuide = shellShowsGuide,
        hasPlayer = playerVm != null,
        hasChannel = session.first,
        isIdle = session.second,
    )
    if (playerVm != null && pendingChannel != null) {
        PendingGuideTune(playerVm, pendingChannel) { pendingChannel = null }
    }
    val watchChannel: (ChannelId?) -> Unit = { channelId ->
        hasWatched = true
        pendingChannel = pendingTune(playerVm, channelId)
        openPlayer(nav)
    }
    Box(Modifier.fillMaxSize()) {
        NavHost(navController = nav, startDestination = start) {
            composable(Routes.SETUP) {
                SetupScreen(onDone = { nav.navigate(Routes.shell("settings", "channels")) { popUpTo(Routes.SETUP) { inclusive = true } } })
            }
            composable(Routes.PLAYER) { Box(Modifier.fillMaxSize()) }
            composable(
                Routes.SHELL,
                arguments = listOf(
                    navArgument("tab") { type = NavType.StringType; defaultValue = "guide" },
                    navArgument("section") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                ShellScreen(
                    initialTab = entry.arguments?.getString("tab") ?: "guide",
                    initialSection = entry.arguments?.getString("section"),
                    exitGate = exitGate,
                    playback = ShellPlayback(
                        onTabChanged = { shellShowsGuide = it },
                        liveInsetActive = mode == VideoHostMode.INSET,
                        onVideoInsetBounds = { insetBounds = it },
                    ),
                    callbacks = ShellCallbacks(
                        onWatch = watchChannel,
                        onCreateChannel = { nav.navigate(Routes.editor()) },
                        onSuggestChannels = { nav.navigate(Routes.SUGGEST) },
                        onHolidayChannels = { nav.navigate(Routes.HOLIDAYS) },
                        onEditChannel = { nav.navigate(Routes.editor(it.value)) },
                        onDisconnected = {
                            playerVm?.onStop()
                            hasWatched = false
                            pendingChannel = null
                            insetBounds = null
                            shellShowsGuide = false
                            nav.navigate(Routes.SETUP) { popUpTo(0) { inclusive = true } }
                        },
                        onExit = exitGate::requestExit,
                        onOpenPrevue = { nav.navigate(Routes.PREVUE) },
                    ),
                )
            }
            composable(Routes.PREVUE) {
                PrevueChannelScreen(onWatch = watchChannel, onBack = { nav.popBackStack() })
            }
            composable(Routes.SUGGEST) {
                SuggestScreen(onDone = { nav.popBackStack() })
            }
            composable(Routes.HOLIDAYS) {
                HolidaysScreen(onDone = { nav.popBackStack() })
            }
            composable(
                Routes.EDITOR,
                arguments = listOf(navArgument("channel") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                ChannelEditorScreen(channelId = entry.arguments?.getString("channel"), onDone = { nav.popBackStack() })
            }
        }
        if (playerVm != null) {
            PlaybackVideoLayer(playerVm, mode, insetBounds)
            if (mode == VideoHostMode.FULLSCREEN) {
                PlayerScreen(
                    onOpenGuide = {
                        shellShowsGuide = true
                        nav.navigate(Routes.shell("guide"))
                    },
                    onOpenShell = {
                        shellShowsGuide = true
                        nav.navigate(Routes.shell())
                    },
                    onRootBack = { navigate -> exitGate.onRootBack(wouldFinish = false, navigate = navigate) },
                    onOpenPrevue = { nav.navigate(Routes.PREVUE) },
                    viewModel = playerVm,
                    showSurface = false,
                    manageLifecycle = false,
                )
            }
        }
        ExitConfirmHost(exitGate, onExit)
    }
}

/** Channel to retry once the player exists, or null when this watch needs no further tune. */
private fun pendingTune(viewModel: PlayerViewModel?, channelId: ChannelId?): ChannelId? {
    if (channelId == null) return null
    val vm = viewModel ?: return channelId
    return if (tuneFromGuide(vm, channelId)) null else channelId
}

/** Return to the player destination without dropping it from the back stack. */
private fun openPlayer(nav: NavHostController) {
    if (!nav.popBackStack(Routes.PLAYER, inclusive = false)) nav.navigate(Routes.PLAYER)
}
