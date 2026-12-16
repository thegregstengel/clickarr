package net.clickarr.feature.player

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import net.clickarr.playback.core.TuneState
import net.clickarr.playback.core.insetBadge
import net.clickarr.playback.core.insetStatusLine
import net.clickarr.playback.media3.Media3PlayerEngine
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * The video surface. Uses a native SurfaceView during full-screen playback (native 4K HWC output,
 * HDR10/Dolby Vision, and hardware frame pacing) and hands off to a TextureView via
 * [PlayerView.switchTargetView] when shrunk into the rounded Guide inset.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerVideoSurface(
    engine: Media3PlayerEngine,
    showSubtitles: Boolean,
    modifier: Modifier = Modifier,
    keepScreenOn: Boolean = true,
    useTextureView: Boolean = false,
) {
    AndroidView(
        factory = { ctx ->
            PlayerSurfaceHost(ctx).apply {
                bind(engine.player, useTextureView, showSubtitles, keepScreenOn)
            }
        },
        update = { host ->
            host.bind(engine.player, useTextureView, showSubtitles, keepScreenOn)
        },
        onRelease = { host -> host.release() },
        modifier = modifier.focusProperties { canFocus = false },
    )
}

@OptIn(UnstableApi::class)
private class PlayerSurfaceHost(context: Context) : FrameLayout(context) {
    private var activeView: PlayerView? = null
    private var activeIsTexture: Boolean? = null

    init {
        blockFocus()
    }

    fun bind(
        player: Player,
        useTextureView: Boolean,
        showSubtitles: Boolean,
        keepScreenOn: Boolean,
    ) {
        val current = activeView
        val target = if (current == null || activeIsTexture != useTextureView) {
            val next = inflatePlayerView(useTextureView)
            addView(
                next,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            if (current != null) {
                PlayerView.switchTargetView(player, current, next)
                removeView(current)
            } else {
                next.player = player
            }
            activeView = next
            activeIsTexture = useTextureView
            next
        } else {
            if (current.player !== player) current.player = player
            current
        }
        target.keepScreenOn = keepScreenOn
        target.blockFocus()
        target.subtitleView?.visibility = if (showSubtitles) View.VISIBLE else View.GONE
        this.keepScreenOn = keepScreenOn
        blockFocus()
    }

    fun release() {
        activeView?.player = null
        removeAllViews()
        activeView = null
        activeIsTexture = null
    }

    private fun inflatePlayerView(useTextureView: Boolean): PlayerView {
        val layout = if (useTextureView) {
            R.layout.clickarr_player_view
        } else {
            R.layout.clickarr_player_surface_view
        }
        val view = LayoutInflater.from(context).inflate(layout, this, false) as PlayerView
        view.useController = false
        view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        view.subtitleView?.applyClickarrStyle()
        view.blockFocus()
        return view
    }
}

/**
 * Status for the guide inset well. A dark card covers filler, loading, and unavailable.
 * A corner badge always names the channel, so the well is never a blank rectangle.
 */
@Composable
fun InsetStatusOverlay(state: TuneState, modifier: Modifier = Modifier) {
    val message = insetStatusLine(state.status)
    val badge = state.channel?.let { insetBadge(state.status, state.behindLive, it.number) }
    Box(modifier) {
        if (message != null) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(ClickarrColors.BgBase.copy(alpha = INSET_CARD_ALPHA))
                    .padding(12.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                state.channel?.let {
                    Text(it.number.toString(), style = ClickarrTextStyles.RowTitle, color = ClickarrColors.TextPrimary)
                }
                Text(
                    message,
                    style = ClickarrTextStyles.Caption,
                    color = ClickarrColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        badge?.let { label ->
            Text(
                label,
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.TextPrimary,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(ClickarrColors.BgBase.copy(alpha = INSET_BADGE_ALPHA), RoundedCornerShape(ClickarrDimens.RadiusBadge))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

private fun ViewGroup.blockFocus() {
    isFocusable = false
    isFocusableInTouchMode = false
    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
}

private const val INSET_CARD_ALPHA = 0.92f
private const val INSET_BADGE_ALPHA = 0.72f
