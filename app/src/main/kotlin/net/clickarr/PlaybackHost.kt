package net.clickarr

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.clickarr.core.model.ChannelId
import net.clickarr.feature.player.InsetStatusOverlay
import net.clickarr.feature.player.PlayerVideoSurface
import net.clickarr.feature.player.PlayerViewModel
import net.clickarr.feature.player.TransportAction
import net.clickarr.feature.player.MatchDisplayRefreshRate
import net.clickarr.playback.core.NavPlayback
import net.clickarr.playback.core.TuneStatus
import net.clickarr.playback.core.VideoHostMode
import net.clickarr.playback.core.navPlaybackAction
import net.clickarr.playback.core.shouldTuneChannel
import net.clickarr.ui.design.ClickarrDimens

/**
 * Loads [channelId] on an existing player when it is not already the current session.
 * Returns false when the channel list is not ready yet, so the caller can retry.
 */
internal fun tuneFromGuide(viewModel: PlayerViewModel, channelId: ChannelId): Boolean {
    val tune = viewModel.tune.value
    if (!shouldTuneChannel(tune.channel?.id, channelId, tune.status)) return true
    val match = viewModel.channels.value.firstOrNull { it.id == channelId } ?: return false
    viewModel.tuneTo(match)
    return true
}

/** Retries [tuneFromGuide] once the in-season channel list has arrived. */
@Composable
internal fun PendingGuideTune(viewModel: PlayerViewModel, channelId: ChannelId?, onConsumed: () -> Unit) {
    val channels by viewModel.channels.collectAsState()
    LaunchedEffect(channelId, channels) {
        val id = channelId ?: return@LaunchedEffect
        if (tuneFromGuide(viewModel, id)) onConsumed()
    }
}

/**
 * One [PlayerVideoSurface] for the whole activity. Full screen, the guide well, or attached at zero size.
 * Moving between the player and the guide hands off the target view without stopping the session.
 */
@Composable
fun PlaybackVideoLayer(
    viewModel: PlayerViewModel,
    mode: VideoHostMode,
    insetBounds: Rect?,
    modifier: Modifier = Modifier,
) {
    if (mode != VideoHostMode.HIDDEN) {
        val frameRateMatch by viewModel.frameRateMatch.collectAsState()
        val videoFrameRate by viewModel.engine.videoFrameRate.collectAsState()
        MatchDisplayRefreshRate(frameRateMatch, videoFrameRate)
    }
    HostLifecycle(viewModel, mode)
    NavPauseEffect(viewModel, mode)
    val activeScreenOn by remember(viewModel) {
        viewModel.tune
            .map { it.status == TuneStatus.Playing || it.status == TuneStatus.Loading || it.status == TuneStatus.Filler }
            .distinctUntilChanged()
    }.collectAsState(initial = true)
    val inset = insetBounds.takeIf { mode == VideoHostMode.INSET }
    val surfaceModifier = when {
        mode == VideoHostMode.FULLSCREEN -> Modifier.fillMaxSize()
        inset != null -> insetModifier(inset)
        else -> Modifier.size(0.dp)
    }
    val keepScreenOn = mode != VideoHostMode.HIDDEN && activeScreenOn
    Box(modifier.fillMaxSize().focusProperties { canFocus = false }) {
        PlayerVideoSurface(
            engine = viewModel.engine,
            showSubtitles = mode == VideoHostMode.FULLSCREEN,
            keepScreenOn = keepScreenOn,
            useTextureView = mode != VideoHostMode.FULLSCREEN,
            modifier = surfaceModifier,
        )
        if (inset != null) {
            val tune by viewModel.tune.collectAsState()
            Box(insetModifier(inset)) {
                InsetStatusOverlay(tune, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun insetModifier(bounds: Rect): Modifier {
    val density = LocalDensity.current
    val width = with(density) { bounds.width.toDp() }
    val height = with(density) { bounds.height.toDp() }
    return Modifier
        .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
        .size(width, height)
        .clip(RoundedCornerShape(ClickarrDimens.RadiusCell))
}

/**
 * Activity pause, stop, and resume.
 * Keyed only on [lifecycleOwner] so switching between FULLSCREEN, INSET, and HIDDEN never triggers a
 * synthetic ON_RESUME retune. Only a real activity background/return calls [PlayerViewModel.onResume].
 */
@Composable
private fun HostLifecycle(viewModel: PlayerViewModel, mode: VideoHostMode) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentMode by rememberUpdatedState(mode)
    DisposableEffect(lifecycleOwner) {
        var backgrounded = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    backgrounded = true
                    viewModel.onPause()
                }
                Lifecycle.Event.ON_STOP -> {
                    backgrounded = true
                    viewModel.onStop()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (backgrounded) {
                        backgrounded = false
                        if (currentMode != VideoHostMode.HIDDEN) viewModel.onResume()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Settings and the editors cover the picture without an activity stop.
 * Only that cover-up pause resumes on the way back. A pause the viewer chose stays paused.
 */
@Composable
private fun NavPauseEffect(viewModel: PlayerViewModel, mode: VideoHostMode) {
    var pausedByNav by remember { mutableStateOf(false) }
    var wasBehindLive by remember { mutableStateOf(false) }
    val attached = remember { booleanArrayOf(false) }
    LaunchedEffect(mode) {
        val tune = viewModel.tune.value
        val allowRetune = attached[0]
        attached[0] = true
        when (navPlaybackAction(mode, tune.status, tune.channel != null, pausedByNav, allowRetune)) {
            NavPlayback.PAUSE -> {
                wasBehindLive = tune.behindLive
                viewModel.onPause()
                pausedByNav = tune.status != TuneStatus.Filler
            }
            NavPlayback.RESUME -> {
                pausedByNav = false
                // Leaving to Settings while live should return live instead of dropping into "Behind live".
                if (!wasBehindLive) viewModel.onResume() else viewModel.transport(TransportAction.PLAY)
            }
            NavPlayback.RETUNE -> {
                pausedByNav = false
                viewModel.onResume()
            }
            NavPlayback.NONE -> if (mode != VideoHostMode.HIDDEN) pausedByNav = false
        }
    }
}
