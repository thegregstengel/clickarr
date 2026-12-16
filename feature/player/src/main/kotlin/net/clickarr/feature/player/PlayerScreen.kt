package net.clickarr.feature.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import net.clickarr.playback.core.TuneState
import net.clickarr.playback.core.TuneStatus
import net.clickarr.ui.design.ClickarrMotion

/**
 * Full-screen video with the overlay laid on top (design language 4, "Playback overlay").
 * The remote is handled here; the view model owns the player.
 *
 * While a channel plays: Up/Down change channel; Left moves focus toward the Audio & video gear;
 * Right opens the mini-guide (upcoming). From the mini-guide, Left returns toward the gear.
 *
 * [showSurface] is false when a persistent surface underneath this screen draws the picture.
 * [manageLifecycle] is false when that host also owns activity pause, stop, resume, and frame-rate matching.
 */
@Composable
fun PlayerScreen(
    onOpenGuide: () -> Unit,
    onOpenShell: () -> Unit,
    /** Root Back after mini-guide and overlay are closed: arm double-Back or open the shell. */
    onRootBack: (navigate: () -> Unit) -> Boolean = { navigate -> navigate(); true },
    onOpenPrevue: () -> Unit = {},
    viewModel: PlayerViewModel = hiltViewModel(),
    showSurface: Boolean = true,
    manageLifecycle: Boolean = true,
) {
    val tune by viewModel.tune.collectAsState()
    val overlayVisible by viewModel.overlayVisible.collectAsState()
    val digits by viewModel.digits.collectAsState()
    val captionsOn by viewModel.captionsActive.collectAsState()
    val globalCaptions by viewModel.captions.collectAsState()
    val notice by viewModel.notice.collectAsState()
    val activeFiller by viewModel.activeFiller.collectAsState()
    val sleepState by viewModel.sleep.state.collectAsState()
    val miniGuide by viewModel.miniGuide.collectAsState()
    val streamPanel by viewModel.streams.open.collectAsState()
    val previousChannel by viewModel.previousChannel.collectAsState()
    val allChannels by viewModel.channels.collectAsState()
    PlayerSessionEffects(viewModel, manageLifecycle)
    PlayerNavigationEffects(viewModel, sleepState, onRootBack, onOpenShell, onOpenPrevue)
    val videoShowing = tune.status == TuneStatus.Playing || tune.status == TuneStatus.Paused || activeFiller != null
    val backdrop = if (showSurface || !videoShowing) Color.Black else Color.Transparent
    val parkFocus = remember { FocusRequester() }
    val gearFocus = remember { FocusRequester() }
    val transportFocus = remember { FocusRequester() }
    val jumpFocus = remember { FocusRequester() }
    var gearFocused by remember { mutableStateOf(false) }
    var resumeFocused by remember { mutableStateOf(false) }
    var jumpFocused by remember { mutableStateOf(false) }
    var pendingGearFocus by remember { mutableStateOf(false) }
    val paused = tune.status == TuneStatus.Paused
    // 1-second ticker so Filler/Promo countdowns, overlay progress bar, and clock stay live while visible.
    val tickNow = rememberPlayerClock(overlayVisible, miniGuide != null, tune, viewModel::now)
    LaunchedEffect(overlayVisible, pendingGearFocus) {
        if (overlayVisible && pendingGearFocus) {
            pendingGearFocus = false
            runCatching { gearFocus.requestFocus() }
        }
    }
    val focusHost = resolvePlayerFocusHost(
        streamPanel,
        miniGuide != null,
        gearFocused,
        overlayVisible,
        resumeFocused,
        jumpFocused,
    )
    val focuses = PlayerFocusTargets(parkFocus, gearFocus, transportFocus)
    SyncPlayerFocus(overlayVisible, streamPanel, miniGuide != null, paused, focuses) {
        gearFocused = false
        resumeFocused = false
        jumpFocused = false
        pendingGearFocus = false
    }

    PlayerSurface(
        viewModel = viewModel,
        focusHost = focusHost,
        focuses = focuses,
        showSurface = showSurface,
        backdrop = backdrop,
        keys = PlayerKeyActions(
            onOpenGuide = onOpenGuide,
            onFocusGear = {
                viewModel.closeMiniGuide()
                if (overlayVisible) {
                    runCatching { gearFocus.requestFocus() }
                } else {
                    pendingGearFocus = true
                    viewModel.showOverlay()
                }
            },
            onFocusTransport = {
                viewModel.showOverlay()
                runCatching { transportFocus.requestFocus() }
            },
            onFocusJump = {
                viewModel.showOverlay()
                runCatching { jumpFocus.requestFocus() }
            },
        ),
    ) {
        GapLayer(viewModel, tune, activeFiller, tickNow, overlayVisible)
        BroadcastChromeLayer(viewModel, tune, activeFiller, overlayVisible, miniGuide != null, streamPanel)
        PlayerOverlayLayer(
            visible = overlayVisible && tune.channel != null,
            tune = tune,
            now = tickNow,
            digits = digits,
            captionsOn = captionsOn,
            sleepInMinutes = viewModel.sleepInMinutes(),
            controls = OverlayControls(
                gear = StreamGearBinding(gearFocus) { gearFocused = it },
                transport = TransportBinding(
                    primary = transportFocus,
                    jump = jumpFocus,
                    onResumeFocused = { resumeFocused = it },
                    onJumpFocused = { jumpFocused = it },
                ),
                artUrl = viewModel::artUrl,
            ),
        )
        PlayerAuxiliaryLayers(
            viewModel = viewModel,
            tune = tune,
            tickNow = tickNow,
            streamPanel = streamPanel,
            globalCaptions = globalCaptions,
            paused = paused,
            previousChannel = previousChannel,
            notice = notice,
            sleepState = sleepState,
            digits = digits,
            overlayVisible = overlayVisible,
            allChannels = allChannels,
            miniGuide = miniGuide,
        )
    }
}

@Composable
private fun PlayerNavigationEffects(
    viewModel: PlayerViewModel,
    sleepState: SleepGuard.State,
    onRootBack: (navigate: () -> Unit) -> Boolean,
    onOpenShell: () -> Unit,
    onOpenPrevue: () -> Unit,
) {
    val currentOnOpenPrevue by rememberUpdatedState(onOpenPrevue)
    LaunchedEffect(viewModel) {
        viewModel.openPrevue.collect { currentOnOpenPrevue() }
    }
    BackHandler {
        if (sleepState != SleepGuard.State.Awake) {
            viewModel.sleep.onInput()
        } else if (!viewModel.handleBack()) {
            onRootBack(onOpenShell)
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun androidx.compose.foundation.layout.BoxScope.PlayerAuxiliaryLayers(
    viewModel: PlayerViewModel,
    tune: TuneState,
    tickNow: kotlinx.datetime.Instant,
    streamPanel: Boolean,
    globalCaptions: Boolean,
    paused: Boolean,
    previousChannel: net.clickarr.core.model.Channel?,
    notice: String?,
    sleepState: SleepGuard.State,
    digits: String,
    overlayVisible: Boolean,
    allChannels: List<net.clickarr.core.model.Channel>,
    miniGuide: PlayerViewModel.MiniGuide?,
) {
    if (streamPanel) {
        StreamOptionsPanel(
            streams = viewModel.streams,
            globalCaptions = globalCaptions,
            quick = PlayerQuickActions(
                paused = paused,
                previousChannel = previousChannel,
                sleepInMinutes = viewModel.sleepInMinutes(),
                onTogglePause = { viewModel.transport(TransportAction.PLAY_PAUSE) },
                onStartOver = viewModel::startOver,
                onLastChannel = viewModel::lastChannel,
                onSleepMinutes = viewModel::setSleepMinutes,
                onSleepEndOfShow = viewModel::sleepAtEndOfShow,
            ),
            onDismiss = viewModel.streams::close,
        )
    }
    TopLayers(notice, sleepState)
    if (digits.isNotEmpty() && !overlayVisible) {
        val matched = digits.toIntOrNull()?.let { n ->
            if (n == 0) "Prevue Channel" else allChannels.firstOrNull { it.number == n }?.name
        }
        DigitBadge(digits, matchedName = matched)
    }
    miniGuide?.let {
        MiniGuide(
            guide = it,
            now = tickNow,
            isCurrentChannel = it.channel.id == tune.channel?.id,
            modifier = Modifier.align(Alignment.BottomCenter),
            artUrl = viewModel::artUrl,
        )
    }
}

/** Frame-rate matching and activity lifecycle, when this screen owns the player session. */
@Composable
private fun PlayerSessionEffects(viewModel: PlayerViewModel, enabled: Boolean) {
    if (!enabled) return
    val frameRateMatch by viewModel.frameRateMatch.collectAsState()
    val videoFrameRate by viewModel.engine.videoFrameRate.collectAsState()
    MatchDisplayRefreshRate(frameRateMatch, videoFrameRate)
    PlayerLifecycle(viewModel)
}

@Composable
private fun PlayerLifecycle(viewModel: PlayerViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onResume()
                Lifecycle.Event.ON_PAUSE -> viewModel.onPause()
                Lifecycle.Event.ON_STOP -> viewModel.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** Keep Compose focus on the park, gear, or stream panel as those surfaces open and close. */
@Composable
private fun SyncPlayerFocus(
    overlayVisible: Boolean,
    streamPanel: Boolean,
    miniGuideOpen: Boolean,
    paused: Boolean,
    focuses: PlayerFocusTargets,
    onPark: () -> Unit,
) {
    LaunchedEffect(Unit) { focuses.park.requestFocus() }
    LaunchedEffect(overlayVisible, streamPanel, miniGuideOpen, paused) {
        when {
            streamPanel -> Unit
            miniGuideOpen -> runCatching { focuses.park.requestFocus() }
            overlayVisible && paused -> runCatching { focuses.transport.requestFocus() }
            // Keep focus parked when overlay opens via OK so a second OK tap hides it cleanly;
            // Left explicitly moves focus to the Audio & video gear.
            overlayVisible -> Unit
            else -> {
                onPark()
                runCatching { focuses.park.requestFocus() }
            }
        }
    }
}

@Composable
private fun PlayerSurface(
    viewModel: PlayerViewModel,
    focusHost: PlayerFocusHost,
    focuses: PlayerFocusTargets,
    showSurface: Boolean,
    backdrop: Color,
    keys: PlayerKeyActions,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(backdrop)
            .focusRequester(focuses.park)
            .focusable()
            .onPreviewKeyEvent { event ->
                playerKey(
                    event,
                    viewModel,
                    focusHost,
                    keys.onOpenGuide,
                    keys.onFocusGear,
                    keys.onFocusTransport,
                    keys.onFocusJump,
                )
            },
    ) {
        if (showSurface) {
            PlayerVideoSurface(viewModel.engine, showSubtitles = true, modifier = Modifier.fillMaxSize())
        }
        content()
    }
}

@Composable
private fun PlayerOverlayLayer(
    visible: Boolean,
    tune: TuneState,
    now: kotlinx.datetime.Instant,
    digits: String,
    captionsOn: Boolean,
    sleepInMinutes: Long?,
    controls: OverlayControls,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(ClickarrMotion.ENTER_MS)) + slideInVertically(tween(ClickarrMotion.ENTER_MS)) { it / 6 },
        exit = fadeOut(tween(ClickarrMotion.EXIT_MS)) + slideOutVertically(tween(ClickarrMotion.EXIT_MS)) { it / 6 },
    ) {
        ChannelOverlay(
            tune,
            now = now,
            digits = digits,
            captionsOn = captionsOn,
            sleepInMinutes = sleepInMinutes,
            controls = controls,
        )
    }
}

/** Corner station bug watermark and MTV-style lower-third chyron over live video. */
@Composable
private fun BroadcastChromeLayer(
    viewModel: PlayerViewModel,
    tune: TuneState,
    activeFiller: PromoDirector.ActiveFiller?,
    overlayVisible: Boolean,
    miniGuideOpen: Boolean,
    streamPanel: Boolean,
) {
    val watermarkMode by viewModel.watermarkMode.collectAsState()
    val mtvChyrons by viewModel.mtvChyrons.collectAsState()
    val suppressed = overlayVisible || miniGuideOpen || streamPanel ||
        tune.status is TuneStatus.Unavailable ||
        (tune.status is TuneStatus.Filler && activeFiller == null)
    StationWatermark(
        channel = tune.channel,
        airing = tune.airing,
        mode = watermarkMode,
        suppressed = suppressed,
        artUrl = viewModel::artUrl,
    )
    BroadcastChyron(
        channel = tune.channel,
        airing = tune.airing,
        nowProvider = viewModel::now,
        enabled = mtvChyrons && tune.status == TuneStatus.Playing,
        suppressed = suppressed,
    )
}

/** Between programs and when nothing can play: trailer/bumper HUD, kinetic promo card, or plain countdown. */
@Composable
private fun GapLayer(
    viewModel: PlayerViewModel,
    tune: TuneState,
    activeFiller: PromoDirector.ActiveFiller?,
    now: kotlinx.datetime.Instant,
    overlayVisible: Boolean,
) {
    val currentPromo = viewModel.promo.collectAsState().value
    val status = tune.status
    when {
        status is TuneStatus.Filler && activeFiller != null ->
            FillerVideoHud(activeFiller, now, showHud = !overlayVisible)
        status is TuneStatus.Filler && currentPromo != null ->
            PromoCard(currentPromo, tune.channel.takeIf { !overlayVisible }, now, showText = !overlayVisible, artUrl = viewModel::artUrl)
        status is TuneStatus.Filler || status is TuneStatus.Unavailable || tune.channel == null ->
            FillerCard(
                tune,
                now,
                streamFailed = status is TuneStatus.Unavailable,
                reason = (status as? TuneStatus.Unavailable)?.reason,
                showHeader = !overlayVisible,
            )
    }
}

/** The short captions notice, and the still-watching question or the asleep screen over everything. */
@Composable
private fun TopLayers(notice: String?, sleepState: SleepGuard.State) {
    notice?.let { CaptionNotice(it) }
    when (sleepState) {
        is SleepGuard.State.Asking -> StillWatchingPrompt(sleepState.deadlineMs)
        SleepGuard.State.Asleep -> AsleepScreen()
        SleepGuard.State.Awake -> Unit
    }
}

@Composable
private fun rememberPlayerClock(
    overlayVisible: Boolean,
    miniGuideOpen: Boolean,
    tune: TuneState,
    now: () -> kotlinx.datetime.Instant,
): kotlinx.datetime.Instant {
    val active = overlayVisible || miniGuideOpen || tune.status is TuneStatus.Filler || tune.status is TuneStatus.Unavailable
    var current by remember { mutableStateOf(now()) }
    LaunchedEffect(active, tune.airing) {
        current = now()
        if (!active) return@LaunchedEffect
        while (true) {
            delay(TICK_MS)
            current = now()
        }
    }
    return current
}

private fun <T> tween(ms: Int) = androidx.compose.animation.core.tween<T>(durationMillis = ms)

private const val TICK_MS = 1_000L
