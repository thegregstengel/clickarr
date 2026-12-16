package net.clickarr.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.datetime.Instant
import net.clickarr.core.model.ArtworkRef
import net.clickarr.ui.design.ChannelIconMark
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Scrollable bottom mini-guide over live video. Left/Right steps through programs; Up/Down peeks at other
 * channels; OK tunes to the peeked channel (or closes when on the current channel).
 */
@Composable
fun MiniGuide(
    guide: PlayerViewModel.MiniGuide,
    now: Instant,
    isCurrentChannel: Boolean,
    modifier: Modifier = Modifier,
    artUrl: (ArtworkRef) -> String? = { null },
) {
    val listState = rememberLazyListState()
    LaunchedEffect(guide.channel.id, guide.index) {
        listState.animateScrollToItem(guide.index)
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(ClickarrColors.BgBase.copy(alpha = STRIP_ALPHA))
            .padding(horizontal = ClickarrDimens.SafeArea, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(guide.channel.number.toString(), style = ClickarrTextStyles.RowTitle, color = ClickarrColors.AccentGlow)
            ChannelIconMark(
                icon = guide.channel.icon,
                size = 24.dp,
                tint = ClickarrColors.TextSecondary,
                artContent = { ref -> ChannelArtLogo(ref, artUrl) },
            )
            Text(guide.channel.name.uppercase(), style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextPrimary)
            val hint = if (isCurrentChannel) "Up/Down: browse channels" else "OK: tune to channel ${guide.channel.number}"
            Text("·  $hint", style = ClickarrTextStyles.Caption, color = ClickarrColors.TextMuted)
        }
        LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(guide.items) { i, airing ->
                val selected = i == guide.index
                val live = airing.start <= now && now < airing.end
                val shape = RoundedCornerShape(ClickarrDimens.RadiusCell)
                Column(
                    Modifier
                        .width(CARD_WIDTH)
                        .background(
                            if (selected) ClickarrColors.AccentPrimary else ClickarrColors.BgSurface.copy(alpha = CARD_ALPHA),
                            shape,
                        )
                        .then(if (selected) Modifier.border(2.dp, ClickarrColors.FocusRing, shape) else Modifier)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        if (live) "Now" else slotRange(airing),
                        style = ClickarrTextStyles.Caption,
                        color = if (live && !selected) ClickarrColors.AccentGlow else ClickarrColors.TextSecondary,
                    )
                    Text(airing.entry.title, style = ClickarrTextStyles.RowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    airing.entry.subtitle?.let {
                        Text(
                            it,
                            style = ClickarrTextStyles.Caption,
                            color = ClickarrColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (live) Text(slotRange(airing), style = ClickarrTextStyles.Caption, color = ClickarrColors.TextMuted)
                }
            }
        }
    }
}

private val CARD_WIDTH = 300.dp
private const val STRIP_ALPHA = 0.88f
private const val CARD_ALPHA = 0.92f
