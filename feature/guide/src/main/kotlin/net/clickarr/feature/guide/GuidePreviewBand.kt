package net.clickarr.feature.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.tv.material3.Text
import kotlinx.datetime.LocalDate
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

private val BAND_HEIGHT = 166.dp
private val BAND_BOTTOM_SPACE = 8.dp
private val WELL_WIDTH = 288.dp
private val WELL_HEIGHT = 162.dp
private const val TITLE_LINES = 2
private const val SYNOPSIS_LINES = 3

/**
 * Compact preview above the guide grid. The band is not focusable, so Up from the first row still
 * reaches the shell tab and Left from the channel column still leaves the grid.
 *
 * When [liveInsetActive] is true, the left well is a placeholder. The persistent player surface is
 * drawn over that exact rectangle. Otherwise the well shows the focused program's still.
 */
@Composable
fun GuidePreviewBand(
    airing: Airing?,
    channel: Channel?,
    preview: GuideViewModel.Preview?,
    liveInsetActive: Boolean,
    onVideoInsetBounds: (Rect?) -> Unit,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(Unit) {
        onDispose { onVideoInsetBounds(null) }
    }
    LaunchedEffect(liveInsetActive) {
        if (!liveInsetActive) onVideoInsetBounds(null)
    }
    Column(modifier.fillMaxWidth().focusProperties { canFocus = false }) {
        Row(
            Modifier.fillMaxWidth().height(BAND_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PreviewWell(preview, liveInsetActive, onVideoInsetBounds)
            PreviewCopy(airing, channel, preview)
        }
        Spacer(Modifier.height(BAND_BOTTOM_SPACE))
    }
}

@Composable
private fun PreviewWell(
    preview: GuideViewModel.Preview?,
    liveInsetActive: Boolean,
    onVideoInsetBounds: (Rect?) -> Unit,
) {
    val shape = RoundedCornerShape(ClickarrDimens.RadiusCell)
    val positioned = if (liveInsetActive) {
        Modifier.onGloballyPositioned { onVideoInsetBounds(it.boundsInRoot()) }
    } else {
        Modifier
    }
    Box(
        Modifier
            .width(WELL_WIDTH)
            .height(WELL_HEIGHT)
            .then(positioned)
            .clip(shape)
            .background(if (liveInsetActive) ClickarrColors.BgElevated else ClickarrColors.BgCell)
            .then(
                if (liveInsetActive) Modifier.border(1.dp, ClickarrColors.BgCellBorder, shape) else Modifier,
            ),
    ) {
        if (!liveInsetActive) {
            preview?.thumbUrl?.let {
                AsyncImage(model = it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}

@Composable
private fun RowScope.PreviewCopy(airing: Airing?, channel: Channel?, preview: GuideViewModel.Preview?) {
    if (airing == null) return
    val slot = "${AppTime.timeOfDay(airing.start)} – ${AppTime.timeOfDay(airing.end)}"
    val channelLabel = channel?.let { "${it.number}  ${it.name}" }
    val meta = listOfNotNull(
        channelLabel,
        preview?.artist?.takeIf { it.isNotBlank() && it != airing.entry.title },
        slot,
        previewReleaseLabel(preview),
        preview?.contentRating,
    ).joinToString("  ·  ")
    Column(Modifier.weight(1f).height(WELL_HEIGHT), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(airing.entry.title, style = ClickarrTextStyles.ScreenTitle, maxLines = TITLE_LINES, overflow = TextOverflow.Ellipsis)
        Text(
            meta,
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        preview?.summary?.let {
            Text(
                it,
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.TextMuted,
                maxLines = SYNOPSIS_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Original air or release date for the preview and the details card. */
internal fun previewReleaseLabel(preview: GuideViewModel.Preview?): String? {
    preview ?: return null
    val formatted = preview.airDate?.let(::formatShortDate) ?: preview.year?.toString() ?: return null
    return if (preview.isEpisode) "Aired $formatted" else formatted
}

private fun formatShortDate(date: LocalDate): String {
    val month = date.month.name.lowercase().replaceFirstChar(Char::uppercase).take(3)
    return "$month ${date.dayOfMonth}, ${date.year}"
}
