package net.clickarr.feature.player

import kotlin.time.Duration
import kotlinx.datetime.Instant
import net.clickarr.playback.core.TuneState
import net.clickarr.playback.core.TuneStatus

/** Remote and overlay transport. One entry point keeps [PlayerViewModel] within its function budget. */
enum class TransportAction {
    PLAY_PAUSE,
    PLAY,
    PAUSE,
    JUMP_TO_LIVE,
}

/** What [PlayerViewModel.transport] should ask the tune controller to do. */
enum class TransportEffect {
    RESUME,
    PAUSE,
    JUMP_TO_LIVE,
    NONE,
}

/**
 * Maps a transport key to a controller action.
 * Play/pause toggles while a program is on screen, and resumes from idle or unavailable by tuning live.
 */
fun transportEffect(action: TransportAction, status: TuneStatus): TransportEffect = when (action) {
    TransportAction.PLAY_PAUSE -> when (status) {
        TuneStatus.Paused -> TransportEffect.RESUME
        TuneStatus.Playing, TuneStatus.Loading -> TransportEffect.PAUSE
        else -> TransportEffect.RESUME
    }
    TransportAction.PAUSE ->
        if (status == TuneStatus.Playing || status == TuneStatus.Loading) TransportEffect.PAUSE else TransportEffect.NONE
    TransportAction.PLAY -> if (status == TuneStatus.Paused) TransportEffect.RESUME else TransportEffect.NONE
    TransportAction.JUMP_TO_LIVE -> TransportEffect.JUMP_TO_LIVE
}

/**
 * Overlay status for pause and behind-live playback.
 * Returns null while the viewer is on the live edge.
 * Minute lag is included once the viewer is at least one minute behind.
 */
fun behindLiveLabel(state: TuneState, now: Instant): String? = when {
    state.status == TuneStatus.Paused && state.behindLive -> "Paused \u00B7 Behind live"
    state.status == TuneStatus.Paused -> "Paused"
    state.behindLive -> behindLivePlayingLabel(state, now)
    else -> null
}

/** Progress through the current slot, from 0 to 1. Paused and behind-live playback use the held position. */
fun overlayProgress(state: TuneState, now: Instant): Float {
    val airing = state.airing ?: return 0f
    val slotMs = (airing.end - airing.start).inWholeMilliseconds
    if (slotMs <= 0L) return 0f
    return (overlayPosition(state, now).inWholeMilliseconds.toFloat() / slotMs).coerceIn(0f, 1f)
}

/** Position within the current slot. Paused and behind-live playback use [TuneState.position]. */
internal fun overlayPosition(state: TuneState, now: Instant): Duration {
    val airing = state.airing ?: return Duration.ZERO
    val slot = (airing.end - airing.start).coerceAtLeast(Duration.ZERO)
    val raw = if (state.status == TuneStatus.Paused || state.behindLive) state.position else now - airing.start
    return raw.coerceIn(Duration.ZERO, slot)
}

private fun behindLivePlayingLabel(state: TuneState, now: Instant): String {
    val start = state.airing?.start ?: return "Behind live"
    val minutes = (now - start - state.position).coerceAtLeast(Duration.ZERO).inWholeMinutes
    return if (minutes >= 1) "Behind live \u00B7 ${minutes}m" else "Behind live"
}
