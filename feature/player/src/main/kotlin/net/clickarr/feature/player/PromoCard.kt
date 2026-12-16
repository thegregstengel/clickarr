package net.clickarr.feature.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlin.time.Duration
import kotlinx.datetime.Instant
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Channel
import net.clickarr.ui.design.ChannelIconMark
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Kinetic "Coming up next" broadcast card between programs (#33): slowly drifting backdrop,
 * station badge/icon header, live gap progress bar, countdown, synopsis, and upcoming schedule.
 * With the channel overlay up along the bottom, only the picture and header stay visible.
 */
@Composable
fun PromoCard(
    promo: PromoDirector.Promo,
    channel: Channel?,
    now: Instant,
    showText: Boolean,
    artUrl: (ArtworkRef) -> String? = { null },
) {
    val drift = rememberInfiniteTransition(label = "promo").animateFloat(
        initialValue = 1f,
        targetValue = DRIFT_SCALE,
        animationSpec = infiniteRepeatable(tween(DRIFT_MS, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift",
    )
    Box(Modifier.fillMaxSize().background(ClickarrColors.BgBase)) {
        promo.backdropUrl?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = drift.value
                    scaleY = drift.value
                },
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to ClickarrColors.BgBase.copy(alpha = SCRIM),
                    0.72f to ClickarrColors.BgBase.copy(alpha = 0.15f),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.5f to Color.Transparent,
                    1f to ClickarrColors.BgBase.copy(alpha = BOTTOM_SCRIM),
                ),
            ),
        )
        channel?.let { ch ->
            Row(
                Modifier.align(Alignment.TopStart).padding(ClickarrDimens.SafeArea),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ChannelIconMark(
                    icon = ch.icon,
                    size = 38.dp,
                    tint = ClickarrColors.TextPrimary,
                    artContent = { ref -> ChannelArtLogo(ref, artUrl) },
                )
                Column {
                    Text(
                        ch.number.toString(),
                        style = ClickarrTextStyles.ChannelNumber.copy(
                            fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES,
                        ),
                    )
                    Text(
                        ch.name.uppercase(),
                        style = ClickarrTextStyles.LabelAllCaps,
                        color = ClickarrColors.TextSecondary,
                    )
                }
            }
        }
        if (showText) {
            Row(
                Modifier.align(Alignment.BottomStart).padding(ClickarrDimens.SafeArea),
                horizontalArrangement = Arrangement.spacedBy(64.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                ComingUp(promo, now)
                if (promo.later.isNotEmpty()) LaterTonight(promo)
            }
        }
    }
}

/**
 * Minimal broadcast HUD shown over an active trailer or bumper clip during a program gap:
 * subtle top-left `"TRAILER"` / `"BUMPER"` corner pill and bottom-right `"UP NEXT"` countdown tag.
 */
@Composable
fun FillerVideoHud(filler: PromoDirector.ActiveFiller, now: Instant, showHud: Boolean) {
    if (!showHud) return
    val wait = (filler.nextAt - now).coerceAtLeast(Duration.ZERO)
    val pillShape = RoundedCornerShape(8.dp)
    Box(Modifier.fillMaxSize().padding(ClickarrDimens.SafeArea)) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .clip(pillShape)
                .background(Color.Black.copy(alpha = HUD_ALPHA))
                .border(1.dp, Color.White.copy(alpha = HUD_BORDER_ALPHA), pillShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(ClickarrColors.AccentGlow))
            Text(
                text = filler.tag,
                style = ClickarrTextStyles.Caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
                color = Color.White,
            )
            if (filler.title.isNotBlank()) {
                Text(
                    text = "·  ${filler.title}",
                    style = ClickarrTextStyles.Caption,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .clip(pillShape)
                .background(Color.Black.copy(alpha = HUD_ALPHA))
                .border(1.dp, Color.White.copy(alpha = HUD_BORDER_ALPHA), pillShape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "UP NEXT  ·  IN ${mmss(wait)}",
                style = ClickarrTextStyles.Caption.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES,
                ),
                color = ClickarrColors.AccentGlow,
            )
            Text(
                text = filler.nextTitle,
                style = ClickarrTextStyles.Secondary.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ComingUp(promo: PromoDirector.Promo, now: Instant) {
    val totalMs = (promo.at - promo.start).inWholeMilliseconds.coerceAtLeast(1L)
    val elapsedMs = (now - promo.start).inWholeMilliseconds.coerceIn(0L, totalMs)
    val progress = elapsedMs.toFloat() / totalMs.toFloat()
    Column(Modifier.width(TEXT_WIDTH), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("COMING UP NEXT", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.AccentGlow)
        Text(promo.title, style = ClickarrTextStyles.ProgramTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
        promo.subtitle?.let { Text(it, style = ClickarrTextStyles.RowTitle, color = ClickarrColors.TextSecondary) }
        val wait = (promo.at - now).coerceAtLeast(Duration.ZERO)
        Text(
            "${timeOfDay(promo.at)}  ·  in ${mmss(wait)}",
            style = ClickarrTextStyles.Secondary.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
            color = ClickarrColors.AccentGlow,
        )
        Box(
            Modifier
                .width(PROGRESS_WIDTH)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ClickarrColors.TextMuted.copy(alpha = 0.45f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(6.dp)
                    .background(ClickarrColors.BrandGradient),
            )
        }
        promo.summary?.let {
            Text(
                it,
                style = ClickarrTextStyles.Secondary,
                color = ClickarrColors.TextSecondary,
                maxLines = SUMMARY_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LaterTonight(promo: PromoDirector.Promo) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("LATER", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
        promo.later.forEach { a ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    timeOfDay(a.start),
                    style = ClickarrTextStyles.Secondary.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
                    color = ClickarrColors.TextSecondary,
                )
                Text(a.entry.title, style = ClickarrTextStyles.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private const val DRIFT_SCALE = 1.08f
private const val DRIFT_MS = 40_000
private const val SCRIM = 0.92f
private const val BOTTOM_SCRIM = 0.78f
private const val HUD_ALPHA = 0.62f
private const val HUD_BORDER_ALPHA = 0.18f
private const val SUMMARY_LINES = 3
private val TEXT_WIDTH = 820.dp
private val PROGRESS_WIDTH = 460.dp
