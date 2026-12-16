package net.clickarr.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.ChannelIcon

/**
 * Curated catalog of broadcast-style network badges for channels (guide column, overlay, station bug, editor).
 * Each badge pairs a crisp short callsign with a vibrant accent color that pops on dark TV screens.
 */
object NetworkBadges {
    val all: List<ChannelIcon.Badge> = listOf(
        ChannelIcon.Badge(code = "MTV", label = "Music TV", accentHex = 0xFFFF2E93L),
        ChannelIcon.Badge(code = "HBO", label = "Prestige", accentHex = 0xFF7B61FFL),
        ChannelIcon.Badge(code = "80s", label = "80s Retro", accentHex = 0xFFFF6B35L),
        ChannelIcon.Badge(code = "90s", label = "90s Classic", accentHex = 0xFF00D4A8L),
        ChannelIcon.Badge(code = "SCI-FI", label = "Sci-Fi", accentHex = 0xFF00C2FFL),
        ChannelIcon.Badge(code = "TOON", label = "Animation", accentHex = 0xFFFFC300L),
        ChannelIcon.Badge(code = "CINE", label = "Cinema", accentHex = 0xFFE53935L),
        ChannelIcon.Badge(code = "COMEDY", label = "Comedy", accentHex = 0xFFFF9F1CL),
        ChannelIcon.Badge(code = "DOCS", label = "Docs", accentHex = 0xFF2EC4B6L),
        ChannelIcon.Badge(code = "HORROR", label = "Horror", accentHex = 0xFFDC143CL),
        ChannelIcon.Badge(code = "RETRO", label = "Classic TV", accentHex = 0xFF5C7CFAL),
        ChannelIcon.Badge(code = "LIVE", label = "Live", accentHex = 0xFF0CE568L),
    )

    private val byCodeMap: Map<String, ChannelIcon.Badge> = all.associateBy { it.code.uppercase() }

    fun byCode(code: String): ChannelIcon.Badge? = byCodeMap[code.uppercase()]
}

/** Crisp broadcast network badge pill (e.g. MTV, HBO, 80s) scaled to [size] height. */
@Composable
fun ChannelBadgePill(
    badge: ChannelIcon.Badge,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val accent = Color(badge.accentHex)
    val shape = RoundedCornerShape((size.value * 0.24f).coerceIn(5f, 10f).dp)
    val fontSp = (size.value * 0.44f).coerceIn(10f, 18f).sp
    val lineSp = (size.value * 0.52f).coerceIn(12f, 22f).sp
    val padH = (size.value * 0.28f).coerceIn(6f, 12f).dp
    Box(
        modifier = modifier
            .height(size)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = 0.34f),
                        Color(0xFF0B0F1A).copy(alpha = 0.88f),
                    ),
                ),
            )
            .border(1.5.dp, accent.copy(alpha = 0.9f), shape)
            .padding(horizontal = padH),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = badge.code.uppercase(),
            style = ClickarrTextStyles.LabelAllCaps.copy(
                fontWeight = FontWeight.Bold,
                fontSize = fontSp,
                lineHeight = lineSp,
                letterSpacing = 0.8.sp,
            ),
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

/**
 * Renders any [ChannelIcon] (Lucide glyph, broadcast badge pill, or custom server artwork).
 * Where Coil is available, pass [artContent] to render [ChannelIcon.Art]; otherwise it falls back
 * to a clean framed television mark so artwork icons never collapse to an empty gap.
 */
@Composable
fun ChannelIconMark(
    icon: ChannelIcon?,
    size: Dp,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    artContent: (@Composable (ArtworkRef) -> Unit)? = null,
) {
    when (icon) {
        null -> Unit
        is ChannelIcon.Glyph -> GlyphIcon(icon.name, size, modifier = modifier, tint = tint)
        is ChannelIcon.Badge -> ChannelBadgePill(icon, size, modifier = modifier)
        is ChannelIcon.Art -> {
            val shape = RoundedCornerShape(6.dp)
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(ClickarrColors.BgSurface.copy(alpha = 0.65f))
                    .border(1.dp, ClickarrColors.BgCellBorder, shape),
                contentAlignment = Alignment.Center,
            ) {
                if (artContent != null) {
                    artContent(icon.ref)
                } else {
                    GlyphIcon("tv", size * 0.68f, tint = tint)
                }
            }
        }
    }
}
