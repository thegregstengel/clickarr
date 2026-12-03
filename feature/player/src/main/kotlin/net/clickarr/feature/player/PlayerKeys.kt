package net.clickarr.feature.player

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import net.clickarr.playback.core.TuneStatus

/**
 * Key-down events, except OK, which is a short press (the overlay) or a hold (captions) and so is decided on
 * key-up. The remote's own captions key, where there is one, switches captions too. The stream panel and
 * mini-guide take the keys they own while they are up.
 */
internal fun playerKey(
    event: KeyEvent,
    vm: PlayerViewModel,
    host: PlayerFocusHost,
    onOpenGuide: () -> Unit,
    onFocusGear: () -> Unit,
    onFocusTransport: () -> Unit,
    onFocusJump: () -> Unit,
): Boolean {
    val native = event.nativeKeyEvent
    val down = event.type == KeyEventType.KeyDown
    val ok = event.key == Key.DirectionCenter || event.key == Key.Enter
    return when {
        // Any button answers "Are you still watching?" or wakes the player, and goes no further.
        down && native.repeatCount == 0 && vm.sleep.onInput() -> true
        // Audio & video list owns OK and D-pad via Compose focus; do not steal them for channel change.
        passesToFocusedChild(host, event.key) -> false
        host != PlayerFocusHost.StreamPanel && ok -> okKey(event, vm, host)
        !down -> false
        native.keyCode == android.view.KeyEvent.KEYCODE_CAPTIONS -> true.also { vm.toggleCaptions() }
        host == PlayerFocusHost.MiniGuide -> handleMiniGuideKey(event.key, vm, onFocusGear)
        else -> handleKey(event.key, vm, host, onOpenGuide, onFocusGear, onFocusTransport, onFocusJump)
    }
}

/**
 * OK is a tap or a hold (captions), so both its down and up events go to the gesture.
 * On Resume or Jump to Live, the tap runs that action. A hold still switches captions.
 */
private fun okKey(event: KeyEvent, vm: PlayerViewModel, host: PlayerFocusHost): Boolean {
    val native = event.nativeKeyEvent
    val gesture = when (host) {
        PlayerFocusHost.Gear -> vm.gearOk
        PlayerFocusHost.Resume -> vm.resumeOk
        PlayerFocusHost.JumpToLive -> vm.jumpOk
        else -> vm.ok
    }
    when (event.type) {
        KeyEventType.KeyDown -> gesture.down(native.eventTime, repeat = native.repeatCount > 0)
        KeyEventType.KeyUp -> gesture.up()
        else -> Unit
    }
    return true
}

/** Remote mapping from design language 2.8, with Left toward the stream gear. Returns true when consumed. */
private fun handleKey(
    key: Key,
    vm: PlayerViewModel,
    host: PlayerFocusHost,
    onOpenGuide: () -> Unit,
    onFocusGear: () -> Unit,
    onFocusTransport: () -> Unit,
    onFocusJump: () -> Unit,
): Boolean {
    val transportUp = vm.tune.value.status == TuneStatus.Paused || vm.tune.value.behindLive
    val paused = vm.tune.value.status == TuneStatus.Paused
    val action: (() -> Unit)? = when (key) {
        Key.DirectionUp, Key.ChannelUp -> vm::channelUp
        Key.DirectionDown, Key.ChannelDown -> vm::channelDown
        Key.Menu -> onOpenGuide
        Key.DirectionLeft -> leftTarget(host, paused, onFocusGear, onFocusTransport)
        Key.DirectionRight -> rightTarget(host, transportUp, onFocusTransport, onFocusJump, vm::openMiniGuide)
        Key.MediaPlayPause, Key.Spacebar -> ({ vm.transport(TransportAction.PLAY_PAUSE) })
        Key.MediaPlay -> ({ vm.transport(TransportAction.PLAY) })
        Key.MediaPause -> ({ vm.transport(TransportAction.PAUSE) })
        in DIGIT_KEYS -> ({ vm.enterDigit(DIGIT_KEYS.indexOf(key)) })
        else -> null
    }
    action?.invoke()
    return action != null
}

/** Left returns to the gear, or from Jump to Live back to Resume while paused. */
private fun leftTarget(
    host: PlayerFocusHost,
    paused: Boolean,
    onFocusGear: () -> Unit,
    onFocusTransport: () -> Unit,
): () -> Unit = if (host == PlayerFocusHost.JumpToLive && paused) onFocusTransport else onFocusGear

/** Right moves from the gear to transport, from Resume to Jump to Live, or opens the mini-guide. */
private fun rightTarget(
    host: PlayerFocusHost,
    transportUp: Boolean,
    onFocusTransport: () -> Unit,
    onFocusJump: () -> Unit,
    onMiniGuide: () -> Unit,
): () -> Unit = when {
    host == PlayerFocusHost.Gear && transportUp -> onFocusTransport
    host == PlayerFocusHost.Resume -> onFocusJump
    else -> onMiniGuide
}

/**
 * Inside the mini-guide: Right moves ahead; Left moves back or, on the first card, returns to the gear.
 * OK closes (Back closes through the BackHandler).
 */
private fun handleMiniGuideKey(key: Key, vm: PlayerViewModel, onFocusGear: () -> Unit): Boolean {
    when (key) {
        Key.DirectionLeft -> {
            val guide = vm.miniGuide.value
            if (guide != null && guide.index > 0) vm.moveMiniGuide(-1) else onFocusGear()
        }
        Key.DirectionRight -> vm.moveMiniGuide(+1)
        Key.DirectionCenter, Key.Enter -> vm.closeMiniGuide()
        else -> return false
    }
    return true
}

private val DIGIT_KEYS = listOf(
    Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine,
)
