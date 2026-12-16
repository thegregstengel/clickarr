package net.clickarr.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import net.clickarr.core.model.Airing
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelIcon
import net.clickarr.data.DevicePrefs
import net.clickarr.ui.design.ChannelIconMark
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Broadcast-authentic bottom-right corner station bug (#32).
 *
 * Respects [DevicePrefs.watermarkMode]:
 * - `WATERMARK_OFF`: hidden
 * - `WATERMARK_FADE`: visible for 12s on channel tune or program change, then smoothly fades out
 * - `WATERMARK_ALWAYS`: persistent translucent corner bug (`alpha = 0.55f`)
 *
 * Auto-hides whenever [suppressed] is true (overlay, mini-guide, stream panel, or promo/filler card).
 */
@Composable
fun StationWatermark(
    channel: Channel?,
    airing: Airing?,
    mode: String,
    suppressed: Boolean,
    artUrl: (ArtworkRef) -> String?,
    modifier: Modifier = Modifier,
) {
    var fadeWindowOpen by remember { mutableStateOf(false) }
    LaunchedEffect(channel?.id, airing?.start, mode) {
        if (mode == DevicePrefs.WATERMARK_FADE && channel != null) {
            fadeWindowOpen = true
            delay(WATERMARK_FADE_MS)
            fadeWindowOpen = false
        } else {
            fadeWindowOpen = false
        }
    }
    val show = channel != null && !suppressed && when (mode) {
        DevicePrefs.WATERMARK_ALWAYS -> true
        DevicePrefs.WATERMARK_FADE -> fadeWindowOpen
        else -> false
    }
    val bugAlpha = if (mode == DevicePrefs.WATERMARK_ALWAYS) ALWAYS_ALPHA else FADE_ALPHA
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(end = ClickarrDimens.SafeArea, bottom = BUG_BOTTOM_INSET),
        contentAlignment = Alignment.BottomEnd,
    ) {
        AnimatedVisibility(
            visible = show,
            enter = fadeIn(tween(BUG_ENTER_MS)),
            exit = fadeOut(tween(BUG_EXIT_MS)),
        ) {
            channel?.let { ch -> WatermarkBugPlate(ch, bugAlpha, artUrl) }
        }
    }
}

@Composable
private fun WatermarkBugPlate(
    channel: Channel,
    bugAlpha: Float,
    artUrl: (ArtworkRef) -> String?,
) {
    val badge = channel.icon as? ChannelIcon.Badge
    val dotColor = badge?.let { Color(it.accentHex) } ?: ClickarrColors.AccentGlow
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .alpha(bugAlpha)
            .clip(shape)
            .background(Color.Black.copy(alpha = PLATE_ALPHA))
            .border(1.dp, Color.White.copy(alpha = BORDER_ALPHA), shape)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        ChannelIconMark(
            icon = channel.icon,
            size = 24.dp,
            tint = Color.White,
            artContent = { ref -> ChannelArtLogo(ref, artUrl) },
        )
        Text(
            text = channel.number.toString(),
            style = ClickarrTextStyles.Secondary.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES,
            ),
            color = Color.White,
            maxLines = 1,
        )
        if (channel.icon == null) {
            Text(
                text = channel.name.uppercase(),
                style = ClickarrTextStyles.Caption.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                ),
                color = Color.White.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Coil-backed renderer for [ChannelIcon.Art] inside [ChannelIconMark]. */
@Composable
internal fun ChannelArtLogo(ref: ArtworkRef, artUrl: (ArtworkRef) -> String?) {
    artUrl(ref)?.let { url ->
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private const val WATERMARK_FADE_MS = 12_000L
private const val ALWAYS_ALPHA = 0.55f
private const val FADE_ALPHA = 0.78f
private const val PLATE_ALPHA = 0.42f
private const val BORDER_ALPHA = 0.16f
private const val BUG_ENTER_MS = 400
private const val BUG_EXIT_MS = 800
private val BUG_BOTTOM_INSET = 36.dp
