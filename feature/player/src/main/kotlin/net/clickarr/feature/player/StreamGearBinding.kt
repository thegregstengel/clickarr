package net.clickarr.feature.player

import androidx.compose.ui.focus.FocusRequester

/** Focus wiring for the overlay Audio & video gear (packs ChannelOverlay parameters for Detekt). */
class StreamGearBinding(
    val focus: FocusRequester,
    val onFocused: (Boolean) -> Unit,
)

/**
 * Focus wiring for Resume and Jump to Live.
 * [primary] is Resume while paused, and Jump to Live while playing behind live.
 * [jump] is the second button, used only while paused.
 */
class TransportBinding(
    val primary: FocusRequester,
    val jump: FocusRequester,
    val onResumeFocused: (Boolean) -> Unit,
    val onJumpFocused: (Boolean) -> Unit,
)

/** Park, gear, and transport focus targets for the player surface. */
class PlayerFocusTargets(
    val park: FocusRequester,
    val gear: FocusRequester,
    val transport: FocusRequester,
)

/** Gear and transport controls passed into the overlay together. */
class OverlayControls(
    val gear: StreamGearBinding,
    val transport: TransportBinding,
)

/** Remote actions the player surface does not own itself. */
class PlayerKeyActions(
    val onOpenGuide: () -> Unit,
    val onFocusGear: () -> Unit,
    val onFocusTransport: () -> Unit,
    val onFocusJump: () -> Unit,
)
