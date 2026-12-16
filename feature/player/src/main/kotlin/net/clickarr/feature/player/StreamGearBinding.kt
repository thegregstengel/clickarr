package net.clickarr.feature.player

import androidx.compose.runtime.Immutable
import androidx.compose.ui.focus.FocusRequester
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Channel

/** Focus wiring for the overlay Audio & video gear (packs ChannelOverlay parameters for Detekt). */
@Immutable
data class StreamGearBinding(
    val focus: FocusRequester,
    val onFocused: (Boolean) -> Unit,
)

/**
 * Focus wiring for Resume and Jump to Live.
 * [primary] is Resume while paused, and Jump to Live while playing behind live.
 * [jump] is the second button, used only while paused.
 */
@Immutable
data class TransportBinding(
    val primary: FocusRequester,
    val jump: FocusRequester,
    val onResumeFocused: (Boolean) -> Unit,
    val onJumpFocused: (Boolean) -> Unit,
)

/** Park, gear, and transport focus targets for the player surface. */
@Immutable
data class PlayerFocusTargets(
    val park: FocusRequester,
    val gear: FocusRequester,
    val transport: FocusRequester,
)

/** Gear, transport, and artwork hooks passed into the overlay together. */
@Immutable
data class OverlayControls(
    val gear: StreamGearBinding,
    val transport: TransportBinding,
    val artUrl: (ArtworkRef) -> String? = { null },
)

/** Remote actions the player surface does not own itself. */
@Immutable
data class PlayerKeyActions(
    val onOpenGuide: () -> Unit,
    val onFocusGear: () -> Unit,
    val onFocusTransport: () -> Unit,
    val onFocusJump: () -> Unit,
)

/** Quick playback actions & sleep timer accessible from any remote inside the side panel. */
@Immutable
data class PlayerQuickActions(
    val paused: Boolean,
    val previousChannel: Channel?,
    val sleepInMinutes: Long?,
    val onTogglePause: () -> Unit,
    val onStartOver: () -> Unit,
    val onLastChannel: () -> Unit,
    val onSleepMinutes: (Int?) -> Unit,
    val onSleepEndOfShow: () -> Unit,
)
