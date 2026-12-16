package net.clickarr.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlin.time.Duration
import kotlinx.datetime.Instant
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.Airing
import net.clickarr.core.model.ArtworkRef
import net.clickarr.playback.core.TuneState
import net.clickarr.playback.core.TuneStatus
import net.clickarr.provider.api.StreamDelivery
import net.clickarr.ui.design.ChannelIconMark
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrLogoPill
import net.clickarr.ui.design.ClickarrTextStyles
import net.clickarr.ui.design.clickarrFocusable
import net.clickarr.ui.design.R as DesignR

/** Bottom overlay: channel badge, name, program, slot time, progress, Up Next (design language 4). */
@Composable
fun ChannelOverlay(
    state: TuneState,
    now: Instant,
    digits: String,
    captionsOn: Boolean = false,
    sleepInMinutes: Long? = null,
    controls: OverlayControls? = null,
) {
    val channel = state.channel ?: return
    val streamGear = controls?.gear
    val transport = controls?.transport
    val artUrl: (ArtworkRef) -> String? = controls?.artUrl ?: { null }
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to ClickarrColors.BgBase.copy(alpha = 0.85f))),
    ) {
        ClickarrLogoPill(Modifier.align(Alignment.TopStart).padding(ClickarrDimens.SafeArea))
        Column(
            Modifier.align(Alignment.TopEnd).padding(ClickarrDimens.SafeArea),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(clock(now), style = ClickarrTextStyles.ScreenTitle.tabular())
            CaptionHint(captionsOn)
            sleepInMinutes?.let { Text("Sleeping in $it min", style = ClickarrTextStyles.Caption, color = ClickarrColors.AccentGlow) }
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(ClickarrDimens.SafeArea),
            verticalAlignment = Alignment.Bottom,
        ) {
            val showTransport = transport != null && (state.status == TuneStatus.Paused || state.behindLive)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChannelBadge(if (digits.isNotEmpty()) digits else channel.number.toString(), highlight = digits.isNotEmpty())
                streamGear?.let { StreamGear(it, if (showTransport) transport?.primary else null) }
            }
            Spacer(Modifier.width(20.dp))
            NowPlayingColumn(state, now, showTransport, transport, streamGear?.focus, artUrl)
            state.next?.let { UpNextCard(it) }
        }
    }
}

@Composable
private fun RowScope.NowPlayingColumn(
    state: TuneState,
    now: Instant,
    showTransport: Boolean,
    transport: TransportBinding?,
    gearFocus: FocusRequester?,
    artUrl: (ArtworkRef) -> String?,
) {
    val airing = state.airing
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ChannelIconMark(
                icon = state.channel?.icon,
                size = 24.dp,
                tint = ClickarrColors.TextSecondary,
                artContent = { ref -> ChannelArtLogo(ref, artUrl) },
            )
            val name = state.channel?.name.orEmpty().uppercase()
            Text(name, style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextSecondary)
            state.delivery?.let { DeliveryBadge(it) }
            behindLiveLabel(state, now)?.let { StatusPill(it) }
        }
        Text(programHeadline(airing, state.status), style = ClickarrTextStyles.ProgramTitle, maxLines = 1)
        airing?.entry?.subtitle?.let { Text(it, style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary) }
        if (airing != null) {
            Text(slotRange(airing), style = ClickarrTextStyles.Secondary.tabular(), color = ClickarrColors.TextSecondary)
            Spacer(Modifier.height(4.dp))
            ProgressRow(state, now)
            if (showTransport && transport != null) {
                Spacer(Modifier.height(8.dp))
                TransportActions(state, transport, gearFocus)
            }
        }
    }
}

private fun programHeadline(airing: Airing?, status: TuneStatus): String = when {
    airing != null -> airing.entry.title
    status == TuneStatus.Loading -> "Tuning…"
    else -> "Nothing scheduled"
}

/**
 * Ghost gear under the channel badge. Focus lands here on Left / overlay show; OK is handled by
 * [PlayerViewModel.gearOk] while this has focus so hold-OK captions still work.
 */
@Composable
private fun StreamGear(gear: StreamGearBinding, transportFocus: FocusRequester?) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .focusRequester(gear.focus)
            .onFocusChanged { gear.onFocused(it.isFocused) }
            .focusProperties {
                // Stay on the gear for Left. Right moves to transport when that row is showing.
                left = FocusRequester.Cancel
                if (transportFocus != null) right = transportFocus
            }
            .clickarrFocusable(interaction, radius = ClickarrDimens.RadiusBadge, idleColor = Color.Transparent)
            .focusable(interactionSource = interaction)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(DesignR.drawable.ic_ui_settings),
            contentDescription = "Audio and video",
            modifier = Modifier.size(28.dp),
            tint = ClickarrColors.TextSecondary,
        )
    }
}

@Composable
private fun ChannelBadge(text: String, highlight: Boolean) {
    Box(
        Modifier
            .size(width = 88.dp, height = 64.dp)
            .background(
                if (highlight) ClickarrColors.AccentPrimary else ClickarrColors.BgSurface,
                RoundedCornerShape(ClickarrDimens.RadiusBadge),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = ClickarrTextStyles.ChannelNumber.tabular())
    }
}

@Composable
private fun ProgressRow(state: TuneState, now: Instant) {
    val airing = state.airing ?: return
    val slot = airing.end - airing.start
    val pos = overlayPosition(state, now)
    val fraction = overlayProgress(state, now)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.width(560.dp)) {
        Box(Modifier.weight(1f).height(6.dp).background(ClickarrColors.TextMuted.copy(alpha = 0.6f), RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(fraction).height(6.dp).background(ClickarrColors.AccentGlow, RoundedCornerShape(3.dp)))
        }
        Spacer(Modifier.width(16.dp))
        Text("${mmss(pos)} / ${mmss(slot)}", style = ClickarrTextStyles.Secondary.tabular(), color = ClickarrColors.TextSecondary)
    }
}

@Composable
private fun UpNextCard(next: Airing) {
    Column(
        Modifier
            .width(360.dp)
            .background(ClickarrColors.BgSurface.copy(alpha = 0.9f), RoundedCornerShape(ClickarrDimens.RadiusCard))
            .padding(ClickarrDimens.CardPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Up Next", style = ClickarrTextStyles.Caption, color = ClickarrColors.TextSecondary)
        Text(next.entry.title, style = ClickarrTextStyles.RowTitle, maxLines = 1)
        Text(slotRange(next), style = ClickarrTextStyles.Secondary.tabular(), color = ClickarrColors.TextSecondary)
    }
}

/** "CC" with its state, and how to switch it, under the clock while the overlay is up. */
@Composable
private fun CaptionHint(on: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "CC",
            style = ClickarrTextStyles.LabelAllCaps,
            color = if (on) ClickarrColors.BgBase else ClickarrColors.TextSecondary,
            modifier = Modifier
                .background(if (on) ClickarrColors.TextPrimary else ClickarrColors.BgSurface, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
        Text(if (on) "Hold OK to turn captions off" else "Hold OK for captions", style = ClickarrTextStyles.Caption)
    }
}

/** Pause or behind-live state, next to the channel name while the overlay is up. */
@Composable
private fun StatusPill(label: String) {
    Text(
        label,
        style = ClickarrTextStyles.Caption,
        color = Color.White,
        modifier = Modifier
            .background(ClickarrColors.AccentPrimary, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Resume while paused, and Jump to Live while paused or behind live. */
@Composable
private fun TransportActions(state: TuneState, transport: TransportBinding, gearFocus: FocusRequester?) {
    val paused = state.status == TuneStatus.Paused
    val left = gearFocus ?: FocusRequester.Cancel
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (paused) {
            TransportButton("Resume", transport.primary, left, transport.onResumeFocused)
            TransportButton("Jump to Live", transport.jump, transport.primary, transport.onJumpFocused)
        } else {
            TransportButton("Jump to Live", transport.primary, left, transport.onJumpFocused)
        }
    }
}

@Composable
private fun TransportButton(
    label: String,
    requester: FocusRequester,
    left: FocusRequester,
    onFocused: (Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Text(
        label,
        style = ClickarrTextStyles.RowTitle,
        color = if (focused) Color.White else ClickarrColors.TextPrimary,
        modifier = Modifier
            .focusRequester(requester)
            .onFocusChanged { onFocused(it.isFocused) }
            .focusProperties {
                this.left = left
                right = FocusRequester.Cancel
            }
            .clickarrFocusable(interaction, radius = ClickarrDimens.RadiusBadge, idleColor = ClickarrColors.BgSurface)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** Subtle stream-delivery pill next to the channel name while the overlay is visible. */
@Composable
private fun DeliveryBadge(delivery: StreamDelivery) {
    val bg = when (delivery) {
        StreamDelivery.DIRECT_PLAY -> ClickarrColors.BgSurface
        StreamDelivery.REMUX -> ClickarrColors.AccentPrimaryDeep
        StreamDelivery.TRANSCODE -> ClickarrColors.BgSurface
    }
    val fg = when (delivery) {
        StreamDelivery.DIRECT_PLAY -> ClickarrColors.TextSecondary
        StreamDelivery.REMUX -> ClickarrColors.TextPrimary
        StreamDelivery.TRANSCODE -> ClickarrColors.AccentGlow
    }
    Text(
        delivery.label,
        style = ClickarrTextStyles.Caption,
        color = fg,
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** A short "Captions on" or "Captions off" after switching, top centre, clear of the subtitles at the bottom. */
@Composable
fun CaptionNotice(text: String) {
    Box(Modifier.fillMaxSize().padding(ClickarrDimens.SafeArea), contentAlignment = Alignment.TopCenter) {
        Text(
            text,
            style = ClickarrTextStyles.RowTitle,
            modifier = Modifier
                .background(ClickarrColors.BgSurface.copy(alpha = 0.92f), RoundedCornerShape(ClickarrDimens.RadiusBadge))
                .padding(horizontal = 24.dp, vertical = 12.dp),
        )
    }
}

@Composable
fun DigitBadge(digits: String, matchedName: String? = null) {
    Box(Modifier.fillMaxSize().padding(ClickarrDimens.SafeArea), contentAlignment = Alignment.TopStart) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ChannelBadge(digits, highlight = true)
            matchedName?.let { name ->
                Text(
                    name,
                    style = ClickarrTextStyles.RowTitle,
                    color = ClickarrColors.TextPrimary,
                    modifier = Modifier
                        .background(ClickarrColors.BgSurface.copy(alpha = 0.92f), RoundedCornerShape(ClickarrDimens.RadiusBadge))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

// Formatting helpers (design language 6: short local time, en dash between times, tabular figures).

private fun androidx.compose.ui.text.TextStyle.tabular() = copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES)

internal fun clock(now: Instant): String = timeOfDay(now)

internal fun slotRange(a: Airing): String = "${timeOfDay(a.start)} – ${timeOfDay(a.end)}"

internal fun timeOfDay(instant: Instant): String = AppTime.timeOfDay(instant)

internal fun mmss(d: Duration): String {
    val total = d.inWholeSeconds
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
