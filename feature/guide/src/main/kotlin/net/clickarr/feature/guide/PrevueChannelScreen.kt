package net.clickarr.feature.guide

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.datetime.Instant
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.Airing
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.ChannelId
import net.clickarr.ui.design.ChannelIconMark
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles
import net.clickarr.ui.design.clickarrFocusable

/**
 * Channel 0: classic 80s/90s Prevue Channel split-screen ambient TV guide.
 * Top half spotlights a channel (auto-rotating every 12s while idle, or locked to the D-pad focused row).
 * Bottom half scrolls the live "On Now / Up Next" sapphire listings grid every 5s when idle (pausing on D-pad input).
 */
@Composable
fun PrevueChannelScreen(
    onWatch: (ChannelId) -> Unit,
    onBack: () -> Unit,
    viewModel: GuideViewModel = hiltViewModel(),
) {
    BackHandler { onBack() }
    val window by viewModel.window.collectAsState()
    val preview by viewModel.preview.collectAsState()
    val liveNow = rememberPrevueClock(viewModel::now)
    val rows = window?.rows.orEmpty()
    val listState = rememberLazyListState()
    val firstRowFocus = remember { FocusRequester() }
    var spotlightIndex by remember { mutableIntStateOf(0) }
    var lastInputMs by remember { mutableLongStateOf(0L) }
    var focusedOnce by remember { mutableStateOf(false) }

    val safeIndex = if (rows.isEmpty()) 0 else spotlightIndex.coerceIn(0, rows.lastIndex)
    val featuredRow = rows.getOrNull(safeIndex)
    val featuredCurrent = featuredRow?.let { currentAiring(it, liveNow) }
    val featuredNext = featuredRow?.let { nextAiring(it, featuredCurrent, liveNow) }

    LaunchedEffect(featuredCurrent?.entry?.ref) {
        featuredCurrent?.let(viewModel::focus)
    }
    LaunchedEffect(rows.isNotEmpty()) {
        if (rows.isNotEmpty() && !focusedOnce) {
            focusedOnce = true
            runCatching { firstRowFocus.requestFocus() }
        }
    }
    PrevueAmbientEffects(
        rowCount = rows.size,
        listState = listState,
        isIdle = { lastInputMs == 0L || SystemClock.uptimeMillis() - lastInputMs >= IDLE_RESUME_MS },
        onRotate = { spotlightIndex = if (rows.isEmpty()) 0 else (spotlightIndex + 1) % rows.size },
    )

    val watchChannel: (GuideViewModel.Row) -> Unit = remember(viewModel, onWatch) {
        { row -> viewModel.tune(row.channel) { onWatch(row.channel.id) } }
    }
    val spotlight = SpotlightModel(
        row = featuredRow,
        current = featuredCurrent,
        next = featuredNext,
        preview = preview?.takeIf { it.ref == featuredCurrent?.entry?.ref },
        now = liveNow,
        channelCount = rows.size,
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(PRE_BASE_BG)
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) lastInputMs = SystemClock.uptimeMillis()
                false
            },
    ) {
        PrevueSpotlight(
            model = spotlight,
            artUrl = viewModel::artUrl,
            onWatchFeatured = { featuredRow?.let(watchChannel) },
            modifier = Modifier.fillMaxWidth().weight(SPOTLIGHT_WEIGHT),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(Brush.horizontalGradient(listOf(PRE_GOLD, ClickarrColors.AccentCyan, ClickarrColors.AccentPrimary))),
        )
        PrevueListingsGrid(
            rows = rows,
            now = liveNow,
            spotlightIndex = safeIndex,
            listState = listState,
            firstRowFocus = firstRowFocus,
            artUrl = viewModel::artUrl,
            onFocusRow = { idx -> spotlightIndex = idx },
            onWatchRow = watchChannel,
            modifier = Modifier.fillMaxWidth().weight(GRID_WEIGHT),
        )
    }
}

@Immutable
private data class SpotlightModel(
    val row: GuideViewModel.Row?,
    val current: Airing?,
    val next: Airing?,
    val preview: GuideViewModel.Preview?,
    val now: Instant,
    val channelCount: Int,
)

@Composable
private fun PrevueSpotlight(
    model: SpotlightModel,
    artUrl: (ArtworkRef) -> String?,
    onWatchFeatured: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.background(PRE_SPOTLIGHT_BG)) {
        model.preview?.thumbUrl?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to PRE_SPOTLIGHT_BG.copy(alpha = 0.94f),
                        0.58f to PRE_SPOTLIGHT_BG.copy(alpha = 0.80f),
                        1.0f to PRE_SPOTLIGHT_BG.copy(alpha = 0.42f),
                    ),
                ),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to PRE_SPOTLIGHT_BG.copy(alpha = 0.45f),
                        0.75f to Color.Transparent,
                        1.0f to PRE_SPOTLIGHT_BG.copy(alpha = 0.92f),
                    ),
                ),
        )
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = ClickarrDimens.SafeArea, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            SpotlightHeader(model.now, model.channelCount)
            SpotlightBody(model, artUrl, onWatchFeatured)
        }
    }
}

@Composable
private fun SpotlightHeader(now: Instant, channelCount: Int) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val pillShape = RoundedCornerShape(8.dp)
            Box(
                Modifier
                    .clip(pillShape)
                    .background(PRE_GOLD)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    "CH 0 · PREVUE CHANNEL",
                    style = ClickarrTextStyles.LabelAllCaps.copy(fontWeight = FontWeight.Bold),
                    color = PRE_BASE_BG,
                )
            }
            if (channelCount > 0) {
                Text(
                    "$channelCount channels on air",
                    style = ClickarrTextStyles.Caption,
                    color = PRE_TEXT_MUTED,
                )
            }
        }
        Text(
            AppTime.timeOfDay(now),
            style = ClickarrTextStyles.ScreenTitle.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
            color = Color.White,
        )
    }
}

@Composable
private fun SpotlightBody(
    model: SpotlightModel,
    artUrl: (ArtworkRef) -> String?,
    onWatchFeatured: () -> Unit,
) {
    val row = model.row
    if (row == null) {
        Text("No channels on air yet. Press Back to return.", style = ClickarrTextStyles.Body, color = PRE_TEXT_MUTED)
        return
    }
    val channel = row.channel
    val current = model.current
    val meta = buildList {
        current?.let { add("${AppTime.timeOfDay(it.start)} – ${AppTime.timeOfDay(it.end)}") }
        previewReleaseLabel(model.preview)?.let(::add)
        model.preview?.contentRating?.let(::add)
        current?.let { add(remainingLabel(it, model.now)) }
    }.joinToString("  ·  ")

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChannelIconMark(
                    icon = channel.icon,
                    size = 30.dp,
                    tint = PRE_GOLD,
                    artContent = { ref -> PrevueChannelArt(ref, artUrl) },
                )
                Text(
                    "CH ${channel.number}  ·  ${channel.name.uppercase()}",
                    style = ClickarrTextStyles.LabelAllCaps.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
                    color = PRE_GOLD,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                current?.entry?.title ?: "Off Air",
                style = ClickarrTextStyles.ProgramTitle,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(current?.entry?.subtitle, meta.takeIf(String::isNotEmpty)).joinToString("  ·  ")
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = ClickarrTextStyles.Caption,
                    color = PRE_TEXT_SECONDARY,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            model.preview?.summary?.takeIf(String::isNotBlank)?.let { synopsis ->
                Text(
                    synopsis,
                    style = ClickarrTextStyles.Caption,
                    color = PRE_TEXT_MUTED,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (current != null) {
                SpotlightProgress(progressFraction(current, model.now), model.next)
            }
        }
        Button(onClick = onWatchFeatured) {
            Text("Press OK to watch Ch. ${channel.number}")
        }
    }
}

@Composable
private fun SpotlightProgress(fraction: Float, next: Airing?) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier
                .width(280.dp)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.22f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(ClickarrColors.AccentCyan),
            )
        }
        next?.let { upNext ->
            Text(
                "UP NEXT ${AppTime.timeOfDay(upNext.start)} · ${upNext.entry.title}",
                style = ClickarrTextStyles.Caption.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
                color = PRE_TEXT_SECONDARY,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun PrevueListingsGrid(
    rows: List<GuideViewModel.Row>,
    now: Instant,
    spotlightIndex: Int,
    listState: LazyListState,
    firstRowFocus: FocusRequester,
    artUrl: (ArtworkRef) -> String?,
    onFocusRow: (Int) -> Unit,
    onWatchRow: (GuideViewModel.Row) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .background(Brush.verticalGradient(listOf(PRE_GRID_TOP, PRE_GRID_BOTTOM)))
            .padding(horizontal = ClickarrDimens.SafeArea, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(PRE_HEADER_BG, RoundedCornerShape(8.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("CH", style = ClickarrTextStyles.LabelAllCaps, color = PRE_GOLD, modifier = Modifier.width(CH_COL_WIDTH))
            Text("ON NOW", style = ClickarrTextStyles.LabelAllCaps, color = PRE_GOLD, modifier = Modifier.weight(ON_NOW_WEIGHT))
            Spacer(Modifier.width(16.dp))
            Text("UP NEXT", style = ClickarrTextStyles.LabelAllCaps, color = PRE_GOLD, modifier = Modifier.weight(UP_NEXT_WEIGHT))
        }
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Add channels in Settings to populate the Prevue lineup.",
                    style = ClickarrTextStyles.Secondary,
                    color = PRE_TEXT_MUTED,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(rows, key = { _, r -> r.channel.id.value }) { index, row ->
                    val rowModifier = if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier
                    PrevueListingRow(
                        row = row,
                        now = now,
                        isSpotlight = index == spotlightIndex,
                        artUrl = artUrl,
                        onFocused = { onFocusRow(index) },
                        onWatch = { onWatchRow(row) },
                        modifier = rowModifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrevueListingRow(
    row: GuideViewModel.Row,
    now: Instant,
    isSpotlight: Boolean,
    artUrl: (ArtworkRef) -> String?,
    onFocused: () -> Unit,
    onWatch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val current = currentAiring(row, now)
    val next = nextAiring(row, current, now)
    val shape = RoundedCornerShape(ClickarrDimens.RadiusCell)
    val borderColor = if (isSpotlight) PRE_GOLD.copy(alpha = 0.75f) else PRE_ROW_BORDER

    Row(
        modifier
            .fillMaxWidth()
            .clickarrFocusable(interaction, idleColor = PRE_ROW_BG, selected = isSpotlight)
            .border(1.dp, borderColor, shape)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .onKeyEvent { e ->
                val ok = e.type == KeyEventType.KeyDown && (e.key == Key.DirectionCenter || e.key == Key.Enter)
                if (ok) onWatch()
                ok
            }
            .focusable(interactionSource = interaction)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.width(CH_COL_WIDTH),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                row.channel.number.toString(),
                style = ClickarrTextStyles.RowTitle.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES,
                ),
                color = PRE_GOLD,
                modifier = Modifier.width(44.dp),
            )
            ChannelIconMark(
                icon = row.channel.icon,
                size = 24.dp,
                tint = Color.White,
                artContent = { ref -> PrevueChannelArt(ref, artUrl) },
            )
            Text(
                row.channel.name.uppercase(),
                style = ClickarrTextStyles.Caption.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Column(Modifier.weight(ON_NOW_WEIGHT), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                current?.entry?.title ?: "Off Air",
                style = ClickarrTextStyles.RowTitle,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            current?.let {
                Text(
                    remainingLabel(it, now),
                    style = ClickarrTextStyles.Caption.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
                    color = ClickarrColors.AccentCyan,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(UP_NEXT_WEIGHT), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                next?.entry?.title ?: "—",
                style = ClickarrTextStyles.Secondary,
                color = PRE_TEXT_SECONDARY,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            next?.let {
                Text(
                    AppTime.timeOfDay(it.start),
                    style = ClickarrTextStyles.Caption.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
                    color = PRE_TEXT_MUTED,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PrevueChannelArt(ref: ArtworkRef, artUrl: (ArtworkRef) -> String?) {
    artUrl(ref)?.let { url ->
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun rememberPrevueClock(nowProvider: () -> Instant): Instant {
    var now by remember { mutableStateOf(nowProvider()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = nowProvider()
            delay(CLOCK_TICK_MS)
        }
    }
    return now
}

@Composable
private fun PrevueAmbientEffects(
    rowCount: Int,
    listState: LazyListState,
    isIdle: () -> Boolean,
    onRotate: () -> Unit,
) {
    val currentIsIdle by rememberUpdatedState(isIdle)
    val currentOnRotate by rememberUpdatedState(onRotate)
    LaunchedEffect(rowCount) {
        if (rowCount <= 1) return@LaunchedEffect
        while (true) {
            delay(SPOTLIGHT_ROTATE_MS)
            if (currentIsIdle()) currentOnRotate()
        }
    }
    LaunchedEffect(rowCount) {
        if (rowCount <= 1) return@LaunchedEffect
        while (true) {
            delay(GRID_SCROLL_MS)
            if (currentIsIdle()) {
                val nextIndex = (listState.firstVisibleItemIndex + 1) % rowCount
                listState.animateScrollToItem(nextIndex)
            }
        }
    }
}

private fun currentAiring(row: GuideViewModel.Row, now: Instant): Airing? =
    row.airings.firstOrNull { it.start <= now && now < it.end } ?: row.airings.firstOrNull { it.end > now }

private fun nextAiring(row: GuideViewModel.Row, current: Airing?, now: Instant): Airing? = when (current) {
    null -> row.airings.firstOrNull { it.start > now }
    else -> row.airings.firstOrNull { it.start >= current.end }
}

private fun remainingLabel(airing: Airing, now: Instant): String {
    val minutes = (airing.end - now).inWholeMinutes
    return if (minutes <= 0) "< 1m left" else "${minutes}m left"
}

private fun progressFraction(airing: Airing, now: Instant): Float {
    val elapsed = (now - airing.start).inWholeSeconds.toFloat()
    val total = (airing.end - airing.start).inWholeSeconds.coerceAtLeast(1).toFloat()
    return (elapsed / total).coerceIn(0f, 1f)
}

private const val SPOTLIGHT_WEIGHT = 0.46f
private const val GRID_WEIGHT = 0.54f
private const val ON_NOW_WEIGHT = 1.15f
private const val UP_NEXT_WEIGHT = 0.85f
private const val CLOCK_TICK_MS = 5_000L
private const val SPOTLIGHT_ROTATE_MS = 12_000L
private const val GRID_SCROLL_MS = 5_000L
private const val IDLE_RESUME_MS = 15_000L
private val CH_COL_WIDTH = 276.dp

private val PRE_BASE_BG = Color(0xFF040B1C)
private val PRE_SPOTLIGHT_BG = Color(0xFF07122B)
private val PRE_GRID_TOP = Color(0xFF0A1B42)
private val PRE_GRID_BOTTOM = Color(0xFF06112C)
private val PRE_HEADER_BG = Color(0xFF10285C)
private val PRE_ROW_BG = Color(0xFF112654)
private val PRE_ROW_BORDER = Color(0xFF1B3A78)
private val PRE_GOLD = Color(0xFFF5B82E)
private val PRE_TEXT_SECONDARY = Color(0xFFD2DDF5)
private val PRE_TEXT_MUTED = Color(0xFF8EA5D6)
