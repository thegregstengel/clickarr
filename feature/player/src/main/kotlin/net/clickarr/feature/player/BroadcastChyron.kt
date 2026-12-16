package net.clickarr.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.datetime.Instant
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelIcon
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Iconic MTV / classic cable lower-third title card (#32).
 *
 * Slides in from the bottom-left during the first 10 seconds and last 10 seconds of a program when
 * enabled in Playback settings and no interactive overlay is open. Schedules exact boundary delays
 * so playback incurs zero per-second recomposition between intro and outro.
 */
@Composable
fun BroadcastChyron(
    channel: Channel?,
    airing: Airing?,
    nowProvider: () -> Instant,
    enabled: Boolean,
    suppressed: Boolean,
    modifier: Modifier = Modifier,
) {
    var phase by remember { mutableStateOf(PHASE_NONE) }
    LaunchedEffect(airing?.start, airing?.contentEnd, enabled) {
        phase = PHASE_NONE
        if (!enabled || airing == null) return@LaunchedEffect
        val now = nowProvider()
        val introEnd = airing.start + CHYRON_WINDOW
        if (now >= airing.start && now < introEnd) {
            phase = PHASE_INTRO
            delay((introEnd - now).inWholeMilliseconds.coerceAtLeast(1L))
            phase = PHASE_NONE
        }
        val duration = airing.contentEnd - airing.start
        if (duration <= MIN_OUTRO_PROGRAM_DURATION) return@LaunchedEffect
        val outroStart = airing.contentEnd - CHYRON_WINDOW
        val afterIntro = nowProvider()
        if (afterIntro < outroStart) {
            delay((outroStart - afterIntro).inWholeMilliseconds.coerceAtLeast(1L))
        }
        val atOutro = nowProvider()
        if (atOutro < airing.contentEnd) {
            phase = PHASE_OUTRO
            delay((airing.contentEnd - atOutro).inWholeMilliseconds.coerceAtLeast(1L))
            phase = PHASE_NONE
        }
    }
    val visible = enabled && !suppressed && channel != null && airing != null && phase != PHASE_NONE
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(start = ClickarrDimens.SafeArea, bottom = CHYRON_BOTTOM_INSET),
        contentAlignment = Alignment.BottomStart,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(ENTER_MS)) { -it / 2 } + fadeIn(tween(ENTER_MS)),
            exit = slideOutHorizontally(tween(EXIT_MS)) { -it / 2 } + fadeOut(tween(EXIT_MS)),
        ) {
            if (channel != null && airing != null) {
                ChyronCard(channel, airing, phase)
            }
        }
    }
}

@Composable
private fun ChyronCard(channel: Channel, airing: Airing, phase: Int) {
    val accent = (channel.icon as? ChannelIcon.Badge)?.let { Color(it.accentHex) } ?: ClickarrColors.AccentGlow
    val kicker = if (phase == PHASE_OUTRO) "NOW PLAYING" else "ON AIR"
    val cardShape = RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp)
    Row(
        modifier = Modifier
            .height(IntrinsicSize.Min)
            .widthIn(min = 340.dp, max = 660.dp)
            .clip(cardShape)
            .background(
                Brush.horizontalGradient(
                    0f to Color(0xE0070B14),
                    0.82f to Color(0xC4070B14),
                    1f to Color(0x66070B14),
                ),
            ),
    ) {
        Box(
            Modifier
                .width(5.dp)
                .fillMaxHeight()
                .background(accent),
        )
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = "$kicker  ·  ${channel.name.uppercase()}",
                style = ClickarrTextStyles.Caption.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                ),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = airing.entry.title.uppercase(),
                style = ClickarrTextStyles.ScreenTitle.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                ),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                airing.entry.subtitle?.takeIf { it.isNotBlank() },
                slotRange(airing),
            ).joinToString("  ·  ")
            Text(
                text = meta.uppercase(),
                style = ClickarrTextStyles.Caption.copy(
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.8.sp,
                    fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES,
                ),
                color = Color.White.copy(alpha = 0.80f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val PHASE_NONE = 0
private const val PHASE_INTRO = 1
private const val PHASE_OUTRO = 2
private val CHYRON_WINDOW: Duration = 10.seconds
private val MIN_OUTRO_PROGRAM_DURATION: Duration = 25.seconds
private val CHYRON_BOTTOM_INSET = 44.dp
private const val ENTER_MS = 360
private const val EXIT_MS = 280
