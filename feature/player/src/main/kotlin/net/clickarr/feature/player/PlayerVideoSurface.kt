package net.clickarr.feature.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
 * The one video surface. Callers move it between full screen and the guide well.
 * It stays attached to its parent so the picture does not detach and flash.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerVideoSurface(
    engine: Media3PlayerEngine,
    showSubtitles: Boolean,
    modifier: Modifier = Modifier,
    keepScreenOn: Boolean = true,
) {
    AndroidView(
        factory = { ctx ->
            val view = LayoutInflater.from(ctx).inflate(R.layout.clickarr_player_view, null) as PlayerView
            view.player = engine.player
            view.useController = false
            view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            view.keepScreenOn = keepScreenOn
            view.subtitleView?.applyClickarrStyle()
            view.blockFocus()
            view
        },
        update = { view ->
            if (view.player !== engine.player) view.player = engine.player
            view.keepScreenOn = keepScreenOn
            view.blockFocus()
            view.subtitleView?.visibility = if (showSubtitles) View.VISIBLE else View.GONE
        },
        onRelease = { view -> view.player = null },
        modifier = modifier.focusProperties { canFocus = false },
    )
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

private fun PlayerView.blockFocus() {
    isFocusable = false
    isFocusableInTouchMode = false
    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
}

private const val INSET_CARD_ALPHA = 0.92f
private const val INSET_BADGE_ALPHA = 0.72f
