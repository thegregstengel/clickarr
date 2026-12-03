package net.clickarr.playback.core

import net.clickarr.core.model.ChannelId

/**
 * Where the single player surface is drawn.
 * Full screen covers the player route. The inset sits in the guide well. Hidden keeps the surface attached at zero size.
 */
enum class VideoHostMode {
    FULLSCREEN,
    INSET,
    HIDDEN,
}

/** What to do with playback when the host mode changes. A viewer pause is left alone. */
enum class NavPlayback {
    PAUSE,
    RESUME,
    RETUNE,
    NONE,
}

/**
 * Chooses the video host from the current route and tune session.
 * The guide inset stays up only while Guide or Favorites is showing and a channel is already on screen.
 */
fun videoHostMode(
    onPlayerRoute: Boolean,
    onShellRoute: Boolean,
    shellShowsGuide: Boolean,
    hasPlayer: Boolean,
    hasChannel: Boolean,
    isIdle: Boolean,
): VideoHostMode {
    if (onPlayerRoute) return VideoHostMode.FULLSCREEN
    val onGuide = onShellRoute && shellShowsGuide && hasPlayer
    val sessionUp = hasChannel && !isIdle
    return if (onGuide && sessionUp) VideoHostMode.INSET else VideoHostMode.HIDDEN
}

/**
 * Pause when a covered route hides the picture. Resume only that pause when the picture returns.
 * [allowRetune] is false the first time the host attaches, so startup does not fight the view model's own tune.
 */
fun navPlaybackAction(
    mode: VideoHostMode,
    status: TuneStatus,
    hasChannel: Boolean,
    pausedByNav: Boolean,
    allowRetune: Boolean,
): NavPlayback = when {
    mode == VideoHostMode.HIDDEN && status.pausesForNav() -> NavPlayback.PAUSE
    mode != VideoHostMode.HIDDEN && pausedByNav && status == TuneStatus.Paused -> NavPlayback.RESUME
    mode != VideoHostMode.HIDDEN && allowRetune && status == TuneStatus.Idle && hasChannel -> NavPlayback.RETUNE
    else -> NavPlayback.NONE
}

/**
 * True when OK on a guide row should load [requested] instead of only expanding the current picture.
 * The same channel, already playing, paused, or in a gap, expands with no second tune.
 */
fun shouldTuneChannel(current: ChannelId?, requested: ChannelId, status: TuneStatus): Boolean {
    if (current != requested) return true
    return status == TuneStatus.Idle || status is TuneStatus.Unavailable
}

/** Corner label for the guide inset, so the well is never an unlabeled picture. */
fun insetBadge(status: TuneStatus, behindLive: Boolean, channelNumber: Int): String {
    val label = when {
        status == TuneStatus.Paused -> "PAUSED"
        behindLive -> "BEHIND"
        else -> "LIVE"
    }
    return "$label · Ch $channelNumber"
}

/** Copy for a compact card when the inset has no picture to show. Null while video is on screen. */
fun insetStatusLine(status: TuneStatus): String? = when (status) {
    TuneStatus.Filler -> "Up next..."
    TuneStatus.Loading -> "Loading..."
    is TuneStatus.Unavailable -> "Unavailable"
    else -> null
}

private fun TuneStatus.pausesForNav(): Boolean =
    this == TuneStatus.Playing || this == TuneStatus.Loading || this == TuneStatus.Filler
