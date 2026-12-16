package net.clickarr.feature.guide

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.Instant
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.Airing
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.core.model.ChannelId
import net.clickarr.ui.design.ChannelIconMark
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles
import net.clickarr.ui.design.clickarrFocusable

private val CHANNEL_COLUMN = 288.dp
private val ROW_HEIGHT = 64.dp
private val HEADER_HEIGHT = 40.dp
private const val ROW_JUMP = 5
private const val VISIBLE_HALF_HOURS = 4
private val TIME_JUMP = 3.hours

/** Which rows the guide shows: every channel, favorites, or one channel group. */
sealed interface GuideFilter {
    data object All : GuideFilter
    data object Favorites : GuideFilter
    data class Group(val id: ChannelGroupId, val name: String) : GuideFilter
}

/**
 * Grid guide (design language 4, "Guide grid"). OK on a program tunes to that channel.
 * OK on the channel name toggles a favorite, or removes the channel from the open group.
 * The preview band sits above the time header and is not focusable.
 *
 * On TV, Compose's default bring-into-view spec scrolls a focused item to a pivot position, which
 * would shift the whole grid every time focus moves. The guide manages its own horizontal scroll, so
 * it opts out and uses the plain spec.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GuideScreen(
    onWatch: (ChannelId) -> Unit,
    filter: GuideFilter = GuideFilter.All,
    takeFocus: Boolean = true,
    /** Tab (or other chrome) above the grid; Up from the first row lands here when set. */
    exitFocus: FocusRequester? = null,
    liveInsetActive: Boolean = false,
    onVideoInsetBounds: (Rect?) -> Unit = {},
    viewModel: GuideViewModel = hiltViewModel(),
) {
    val window by viewModel.window.collectAsState()
    val preview by viewModel.preview.collectAsState()
    val all = window ?: return
    val w = all.copy(rows = filteredRows(all, filter))
    val focus = remember(w.rows.size) { GuideFocus(w.rows.size) }
    val scroll = remember { GuideScroll() }
    val density = LocalDensity.current
    var focused by remember { mutableStateOf<Pair<Channel, Airing>?>(null) }
    var details by remember { mutableStateOf<Pair<Channel, Airing>?>(null) }

    val actions = remember(viewModel, filter, onWatch) {
        GuideActions(
            onFocusAiring = { ch, airing -> focused = ch to airing; viewModel.focus(airing) },
            onDetails = { details = it },
            onTune = { ch -> viewModel.tune(ch) { onWatch(ch.id) } },
            onToggleChannel = { ch ->
                when (filter) {
                    is GuideFilter.Group -> viewModel.toggleGroupMember(filter.id, ch.id)
                    GuideFilter.All, GuideFilter.Favorites -> viewModel.toggleFavorite(ch.id)
                }
            },
            artUrl = viewModel::artUrl,
        )
    }
    val pane = GuidePane(focused, preview, details, liveInsetActive, onVideoInsetBounds)
    // Two hours fill the grid at any size setting: four half-hour columns beside the channel column.
    BoxWithConstraints {
        val halfHour = (maxWidth - ClickarrDimens.SafeArea - CHANNEL_COLUMN) / VISIBLE_HALF_HOURS
        val minutePx = with(density) { (halfHour / 30).toPx() }
        val listState = rememberLazyListState()
        val grid = GuideGrid(w, minutePx, halfHour, scroll, focus, exitFocus, listState)
        CompositionLocalProvider(LocalBringIntoViewSpec provides PlainBringIntoViewSpec) {
            GuideBody(grid, filter, takeFocus, pane, actions)
        }
    }
}

/** Focused program, the details card, and the live inset well. */
@Immutable
private data class GuidePane(
    val focused: Pair<Channel, Airing>?,
    val preview: GuideViewModel.Preview?,
    val details: Pair<Channel, Airing>?,
    val liveInsetActive: Boolean,
    val onVideoInsetBounds: (Rect?) -> Unit,
)

/** Everything a row can ask the screen to do. */
@Immutable
private data class GuideActions(
    val onFocusAiring: (Channel, Airing) -> Unit,
    val onDetails: (Pair<Channel, Airing>?) -> Unit,
    val onTune: (Channel) -> Unit,
    val onToggleChannel: (Channel) -> Unit,
    val artUrl: (ArtworkRef) -> String?,
)

@Composable
private fun GuideBody(
    grid: GuideGrid,
    filter: GuideFilter,
    takeFocus: Boolean,
    pane: GuidePane,
    actions: GuideActions,
) {
    val w = grid.window
    val scroll = grid.scroll
    val minutePx = grid.minutePx
    val scope = rememberCoroutineScope()
    // Entering the grid from the tab row lands wherever Compose's search puts it; the first cell to gain focus
    // on entry hands it to the current program instead, so Down from a tab always opens on what is on now.
    val entered = remember { booleanArrayOf(false) }
    fun currentRow() = w.rows.indexOfFirst { it.channel.id.value == w.currentChannelId }.takeIf { it >= 0 } ?: 0
    val onEnter: () -> Unit = {
        if (!entered[0]) {
            entered[0] = true
            scope.launch { grid.focusRow(currentRow(), w.now) }
        }
    }
    val focusedChannel = pane.focused?.first
    val focusedAiring = pane.focused?.second
    val density = LocalDensity.current
    val channelColPx = with(density) { CHANNEL_COLUMN.roundToPx() }
    Column(
        Modifier
            .fillMaxSize()
            .background(ClickarrColors.BgBase)
            .padding(horizontal = ClickarrDimens.SafeArea / 2)
            .onFocusChanged { if (!it.hasFocus) entered[0] = false },
    ) {
        GuidePreviewBand(
            airing = focusedAiring,
            channel = focusedChannel,
            preview = pane.preview?.takeIf { it.ref == focusedAiring?.entry?.ref },
            liveInsetActive = pane.liveInsetActive,
            onVideoInsetBounds = pane.onVideoInsetBounds,
        )
        TimeHeader(w.from, w.to, grid.halfHourWidth, scroll)
        Box(
            Modifier
                .weight(1f)
                .onSizeChanged { scroll.viewportSize = (it.width - channelColPx).coerceAtLeast(0) },
        ) {
            if (w.rows.isEmpty()) {
                emptyGuideMessage(filter)?.let { message ->
                    Text(
                        message,
                        style = ClickarrTextStyles.Secondary,
                        color = ClickarrColors.TextSecondary,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
            LazyColumn(state = grid.listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(w.rows, key = { _, r -> r.channel.id.value }) { rowIndex, row ->
                    GuideRow(
                        row = row,
                        rowIndex = rowIndex,
                        grid = grid,
                        isCurrent = row.channel.id.value == w.currentChannelId,
                        badge = channelBadge(row.channel.id.value in w.favorites, filter),
                        actions = actions,
                        onEnter = onEnter,
                    )
                }
            }
            // Initial focus: scroll the current channel into view, then focus its program on now.
            // Requesting focus on a LazyColumn cell before it is placed crashes on some Google TV OEMs (API 30).
            LaunchedEffect(w.rows.size, w.currentChannelId, takeFocus) {
                if (takeFocus) {
                    entered[0] = true
                    grid.focusRow(currentRow(), w.now)
                }
            }
            NowLine(w, minutePx, scroll)
            pane.details?.let { (ch, a) ->
                DetailsCard(
                    channel = ch,
                    airing = a,
                    preview = pane.preview?.takeIf { it.ref == a.entry.ref },
                    onTune = { actions.onTune(ch) },
                    onClose = {
                        actions.onDetails(null)
                        val rowIndex = w.rows.indexOfFirst { it.channel.id == ch.id }
                        if (rowIndex >= 0) {
                            scope.launch { grid.focusRow(rowIndex, maxOf(a.start, w.from)) }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TimeHeader(from: Instant, to: Instant, halfHourWidth: Dp, scroll: GuideScroll) {
    Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT)) {
        Box(Modifier.width(CHANNEL_COLUMN), contentAlignment = Alignment.CenterStart) {
            Text("Today", style = ClickarrTextStyles.Caption, color = ClickarrColors.TextSecondary)
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            Row(Modifier.offset { IntOffset(-scroll.value, 0) }) {
                var t = from
                while (t < to) {
                    Box(Modifier.width(halfHourWidth), contentAlignment = Alignment.CenterStart) {
                        Text(headerLabel(t), style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)
                    }
                    t += 30.minutes
                }
            }
        }
    }
}

/**
 * Per-cell focus requesters so Up/Down land on the program overlapping the focused time
 * (design language 2.8), instead of wherever Compose's default spatial search lands.
 *
 * LazyColumn only attaches requesters for composed rows. Pointing focusProperties or requestFocus
 * at a recycled/unplaced FocusRequester throws IllegalStateException on some TV devices (TCL API 30).
 */
private class GuideFocus(rowCount: Int) {
    val rows = List(rowCount) { HashMap<Int, FocusRequester>() }
    val airings = List(rowCount) { ArrayList<Airing>() }
    private val composed = HashSet<Int>()

    fun requester(row: Int, cell: Int): FocusRequester = rows[row].getOrPut(cell) { FocusRequester() }

    fun markComposed(row: Int, attached: Boolean) {
        if (attached) {
            composed.add(row)
        } else {
            composed.remove(row)
            rows.getOrNull(row)?.clear()
        }
    }

    /** FocusRequester only when that row is composed and the cell map already has an entry. */
    fun attachedRequester(row: Int, cell: Int): FocusRequester? =
        if (row in composed) rows.getOrNull(row)?.get(cell) else null

    /** The cell in [row] that contains [at], or the first cell that starts after it. */
    fun cellAt(row: Int, at: Instant): Int? {
        val list = airings.getOrNull(row) ?: return null
        val i = list.indexOfFirst { at >= it.start && at < it.end }
        return if (i >= 0) i else list.indexOfFirst { it.start >= at }.takeIf { it >= 0 }
    }

    /** Returns true when focus moved to an attached cell. */
    fun requestAt(row: Int, at: Instant): Boolean {
        val cell = cellAt(row, at) ?: return false
        val fr = attachedRequester(row, cell) ?: return false
        return runCatching { fr.requestFocus() }.getOrDefault(false)
    }

    /**
     * Neighbor for Up/Down only when that row is fully on screen. Prefetch attaches requesters for
     * off-screen rows; linking those skips LazyColumn scroll on some Google TV builds (#19).
     */
    fun visibleNeighbor(listState: LazyListState, neighborRow: Int, at: Instant): FocusRequester? {
        if (!listState.isRowFullyVisible(neighborRow)) return null
        val cell = cellAt(neighborRow, at) ?: return null
        return attachedRequester(neighborRow, cell)
    }
}

/**
 * Minimal-distance bring-into-view (what non-TV Compose does): scroll only as far as needed to make
 * the focused cell fully visible, never to a pivot. Compose keeps its own default internal.
 */
@OptIn(ExperimentalFoundationApi::class)
private object PlainBringIntoViewSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        return when {
            offset >= 0f && trailing <= containerSize -> 0f
            offset < 0f && trailing > containerSize -> 0f
            kotlin.math.abs(offset) < kotlin.math.abs(trailing - containerSize) -> offset
            else -> trailing - containerSize
        }
    }
}

/** What every row shares: the time window, the scale, the horizontal scroll, and the focus map. */
/**
 * The grid's horizontal position, moved only by the keep-in-view rule in the row (whole columns at a time).
 * It is not a Compose scroll container on purpose: a scrollable brings every newly focused child fully into
 * view on its own, and a cell's gutter sitting a few pixels past the edge nudged the whole grid on row changes.
 */
@Stable
private class GuideScroll {
    private val position = Animatable(0f)
    val value: Int get() = position.value.roundToInt()
    var viewportSize by mutableIntStateOf(0)

    suspend fun animateScrollTo(target: Int) {
        position.animateTo(target.toFloat())
    }

    /** Keep the focused program's start time inside the horizontal window (one half-hour margin). */
    suspend fun keepTimeInView(focusTime: Instant, windowFrom: Instant, minutePx: Float, halfHourPx: Float) {
        val leftPx = ((focusTime - windowFrom).inWholeMinutes * minutePx).toInt()
        val margin = halfHourPx.toInt()
        val target = (leftPx - margin).coerceAtLeast(0)
        if (leftPx < value || leftPx > value + viewportSize - margin) {
            animateScrollTo(target)
        }
    }
}

private class GuideGrid(
    val window: GuideViewModel.Window,
    val minutePx: Float,
    val halfHourWidth: Dp,
    val scroll: GuideScroll,
    val focus: GuideFocus,
    val exitFocus: FocusRequester?,
    val listState: LazyListState,
) {
    suspend fun focusRow(row: Int, at: Instant) {
        if (window.rows.isEmpty()) return
        val target = row.coerceIn(0, window.rows.lastIndex)
        listState.scrollToItem(target)
        var attempts = 0
        while (attempts < FOCUS_ATTACH_ATTEMPTS && !focus.requestAt(target, at)) {
            attempts++
            yield()
        }
    }
}

@Composable
private fun GuideRow(
    row: GuideViewModel.Row,
    rowIndex: Int,
    grid: GuideGrid,
    isCurrent: Boolean,
    badge: ChannelBadge,
    actions: GuideActions,
    onEnter: () -> Unit,
) {
    val window = grid.window
    val minutePx = grid.minutePx
    val scroll = grid.scroll
    val focus = grid.focus
    focus.airings[rowIndex].let { it.clear(); it.addAll(row.airings) }
    DisposableEffect(focus, rowIndex) {
        focus.markComposed(rowIndex, attached = true)
        onDispose { focus.markComposed(rowIndex, attached = false) }
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val leaveUp = grid.exitFocus.takeIf { rowIndex == 0 }
    val halfHourPx = with(density) { grid.halfHourWidth.toPx() }
    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(vertical = ClickarrDimens.GuideCellGutter / 2)) {
        ChannelCell(
            channel = row.channel,
            isCurrent = isCurrent,
            badge = badge,
            modifier = Modifier.focusProperties {
                leaveUp?.let { up = it }
                grid.exitFocus?.let { left = it }
            },
            onEnter = onEnter,
            onRowFocused = { scope.launch { grid.listState.ensureRowVisible(rowIndex) } },
            actions = actions,
        )
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Layout(
                modifier = Modifier.offset { IntOffset(-scroll.value, 0) },
                content = {
                    row.airings.forEachIndexed { i, airing ->
                        val focusTime = maxOf(airing.start, window.from)
                        ProgramCell(
                            airing = airing,
                            window = window,
                            modifier = Modifier
                                .focusRequester(focus.requester(rowIndex, i))
                                .focusProperties {
                                    leaveUp?.let { up = it }
                                        ?: focus.visibleNeighbor(grid.listState, rowIndex - 1, focusTime)
                                            ?.let { up = it }
                                    focus.visibleNeighbor(grid.listState, rowIndex + 1, focusTime)
                                        ?.let { down = it }
                                },
                            onFocus = {
                                onEnter()
                                actions.onFocusAiring(row.channel, airing)
                                scope.launch {
                                    grid.listState.ensureRowVisible(rowIndex)
                                    scroll.keepTimeInView(focusTime, window.from, minutePx, halfHourPx)
                                }
                            },
                            actions = CellActions(
                                tune = { actions.onTune(row.channel) },
                                details = { actions.onDetails(row.channel to airing) },
                                jumpRows = { d ->
                                    val dest = (rowIndex + d).coerceIn(0, maxOf(0, focus.rows.lastIndex))
                                    scope.launch { grid.focusRow(dest, focusTime) }
                                },
                                jumpTime = { d ->
                                    focus.requestAt(
                                        rowIndex,
                                        (focusTime + d).coerceIn(window.from, window.to - 1.minutes),
                                    )
                                },
                            ),
                        )
                    }
                },
            ) { measurables, constraints ->
                val placeables = measurables.mapIndexed { i, m ->
                    val a = row.airings[i]
                    val start = maxOf(a.start, window.from)
                    val w = ((a.end - start).inWholeSeconds * minutePx / SECONDS_PER_MINUTE).roundToInt().coerceAtLeast(1)
                    m.measure(constraints.copy(minWidth = w, maxWidth = w))
                }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeables.forEachIndexed { i, p ->
                        val start = maxOf(row.airings[i].start, window.from)
                        p.place(((start - window.from).inWholeSeconds * minutePx / SECONDS_PER_MINUTE).roundToInt(), 0)
                    }
                }
            }
        }
    }
}

/** Number, name, glyph, and a star. OK toggles the favorite, or removes the channel from the open group. */
@Composable
private fun ChannelCell(
    channel: Channel,
    isCurrent: Boolean,
    badge: ChannelBadge,
    modifier: Modifier,
    onEnter: () -> Unit,
    onRowFocused: () -> Unit,
    actions: GuideActions,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .width(CHANNEL_COLUMN)
            .fillMaxHeight()
            .padding(end = 12.dp)
            .clickarrFocusable(
                interaction,
                idleColor = if (isCurrent) ClickarrColors.AccentPrimaryDeep else ClickarrColors.BgPanel,
                selected = isCurrent,
            )
            .onFocusChanged {
                if (it.isFocused) {
                    onEnter()
                    onRowFocused()
                }
            }
            .onKeyEvent { e ->
                val select = e.type == KeyEventType.KeyDown && (e.key == Key.DirectionCenter || e.key == Key.Enter)
                if (select) actions.onToggleChannel(channel)
                select
            }
            .focusable(interactionSource = interaction)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            channel.number.toString(),
            style = ClickarrTextStyles.RowTitle.copy(fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES),
            modifier = Modifier.width(44.dp),
        )
        Text(
            channel.name.uppercase(),
            style = ClickarrTextStyles.LabelAllCaps.copy(fontSize = 18.sp, lineHeight = 20.sp, letterSpacing = 0.4.sp),
            color = ClickarrColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ChannelIconMark(
            icon = channel.icon,
            size = 28.dp,
            modifier = Modifier.padding(start = 8.dp),
            artContent = { ref ->
                actions.artUrl(ref)?.let { url ->
                    AsyncImage(
                        model = url,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
        Text(
            when {
                badge.isGroup -> "×"
                badge.favorite -> "★"
                else -> "☆"
            },
            style = ClickarrTextStyles.RowTitle,
            color = if (!badge.isGroup && badge.favorite) ClickarrColors.AccentGlow else ClickarrColors.TextMuted,
            modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = badge.okDescription },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProgramCell(
    airing: Airing,
    window: GuideViewModel.Window,
    modifier: Modifier,
    onFocus: () -> Unit,
    actions: CellActions,
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val past = airing.end <= window.now
    val current = airing.start <= window.now && window.now < airing.end
    val label = listOfNotNull(airing.entry.title, airing.entry.subtitle).joinToString("  ·  ")
    Box(
        modifier
            .fillMaxSize()
            .padding(horizontal = ClickarrDimens.GuideCellGutter / 2)
            .clickarrFocusable(interaction)
            .border(1.dp, ClickarrColors.BgCellBorder, RoundedCornerShape(ClickarrDimens.RadiusCell))
            .onFocusChanged { if (it.isFocused) onFocus() }
            .onKeyEvent { e -> handleCellKey(e, current, actions) }
            .focusable(interactionSource = interaction)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Scrolls the label across the cell while focused, only when it does not fit (basicMarquee is a no-op otherwise).
        Text(
            label,
            style = ClickarrTextStyles.RowTitle,
            color = if (past) ClickarrColors.TextMuted else ClickarrColors.TextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = if (isFocused) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = if (isFocused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 800) else Modifier,
        )
        if (current) {
            // Thin progress along the bottom edge of the program airing now (design language, "Cells").
            val elapsed = (window.now - airing.start).inWholeSeconds.toFloat()
            val length = (airing.end - airing.start).inWholeSeconds.coerceAtLeast(1).toFloat()
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth((elapsed / length).coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(ClickarrColors.AccentGlow),
            )
        }
    }
}

/** What a cell can do; the key map lives in [handleCellKey] (design language, key map). */
private class CellActions(
    val tune: () -> Unit,
    val details: () -> Unit,
    val jumpRows: (Int) -> Unit,
    val jumpTime: (Duration) -> Unit,
)

private fun handleCellKey(e: KeyEvent, current: Boolean, a: CellActions): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    when (e.key) {
        Key.DirectionCenter, Key.Enter -> if (current) a.tune() else a.details()
        Key.MediaPlayPause, Key.MediaPlay -> a.tune()
        Key.ChannelUp -> a.jumpRows(-ROW_JUMP)
        Key.ChannelDown -> a.jumpRows(ROW_JUMP)
        Key.MediaFastForward -> a.jumpTime(TIME_JUMP)
        Key.MediaRewind -> a.jumpTime(-TIME_JUMP)
        else -> return false
    }
    return true
}

/** Details for a program that is not on now: OK on a future cell (design language, "Details"). */
@Composable
private fun DetailsCard(
    channel: Channel,
    airing: Airing,
    preview: GuideViewModel.Preview?,
    onTune: () -> Unit,
    onClose: () -> Unit,
) {
    val tuneFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LaunchedEffect(airing) { runCatching { tuneFocus.requestFocus() } }
        Box(
            Modifier.fillMaxSize().background(ClickarrColors.BgBase.copy(alpha = 0.65f)).padding(ClickarrDimens.SafeArea),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .width(560.dp)
                    .background(ClickarrColors.BgSurface.copy(alpha = 0.98f), RoundedCornerShape(ClickarrDimens.RadiusCard))
                    .padding(ClickarrDimens.CardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ChannelIconMark(icon = channel.icon, size = 24.dp, tint = ClickarrColors.TextSecondary)
                    Text(
                        "${channel.number}  ${channel.name.uppercase()}",
                        style = ClickarrTextStyles.LabelAllCaps,
                        color = ClickarrColors.TextSecondary,
                    )
                }
                Text(airing.entry.title, style = ClickarrTextStyles.ProgramTitle, maxLines = 2)
                val subtitle = airing.entry.subtitle ?: preview?.artist
                subtitle?.let { Text(it, style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary) }
                Text(
                    listOfNotNull(
                        "${timeOfDay(airing.start)} – ${timeOfDay(airing.end)}",
                        preview?.artist?.takeIf { it != subtitle },
                        previewReleaseLabel(preview),
                        preview?.contentRating,
                    ).joinToString("  ·  "),
                    style = ClickarrTextStyles.Secondary,
                    color = ClickarrColors.TextSecondary,
                )
                preview?.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                    Text(
                        summary,
                        style = ClickarrTextStyles.Caption,
                        color = ClickarrColors.TextSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onTune, modifier = Modifier.focusRequester(tuneFocus)) { Text("Tune to channel") }
                    Button(onClick = onClose) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun NowLine(window: GuideViewModel.Window, minutePx: Float, scroll: GuideScroll) {
    // Defer scroll.value reads into Modifier.offset so horizontal scrolling never recomposes GuideBody at 60fps.
    val baseOffsetPx = ((window.now - window.from).inWholeSeconds * minutePx / SECONDS_PER_MINUTE).roundToInt()
    Box(Modifier.padding(start = CHANNEL_COLUMN).fillMaxSize().clipToBounds()) {
        Box(
            Modifier
                .offset { IntOffset(baseOffsetPx - scroll.value, 0) }
                .width(2.dp)
                .fillMaxHeight()
                .background(ClickarrColors.AccentGlow),
        )
    }
}

private const val SECONDS_PER_MINUTE = 60f

/** Midnight columns carry the day, so a window that crosses it reads "Sat 12:00 AM". */
private fun headerLabel(instant: Instant): String {
    val local = AppTime.local(instant)
    val time = timeOfDay(instant)
    if (local.hour != 0 || local.minute != 0) return time
    val day = local.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
    return "$day $time"
}

private fun timeOfDay(instant: Instant): String = AppTime.timeOfDay(instant)

/** Frames to wait for a LazyColumn row's FocusRequester to attach after scrollToItem. */
private const val FOCUS_ATTACH_ATTEMPTS = 16

/** True when [index] is composed and fully inside the LazyColumn viewport (not merely prefetched). */
private fun LazyListState.isRowFullyVisible(index: Int): Boolean {
    val info = layoutInfo
    val item = info.visibleItemsInfo.find { it.index == index } ?: return false
    return item.offset >= info.viewportStartOffset && item.offset + item.size <= info.viewportEndOffset
}

private fun filteredRows(window: GuideViewModel.Window, filter: GuideFilter): List<GuideViewModel.Row> = when (filter) {
    GuideFilter.All -> window.rows
    GuideFilter.Favorites -> window.rows.filter { it.channel.id.value in window.favorites }
    is GuideFilter.Group -> {
        val group = window.groups.firstOrNull { it.id == filter.id }
        if (group == null) emptyList() else window.rows.filter { it.channel.id in group.channelIds }
    }
}

private fun emptyGuideMessage(filter: GuideFilter): String? = when (filter) {
    GuideFilter.Favorites -> "No favorites yet. Press OK on a channel in the Guide to add a favorite."
    is GuideFilter.Group -> filter.name.takeIf { it.isNotEmpty() }?.let { name ->
        "No channels in $name yet. Add channels under Settings, Channels, Channel groups."
    }
    GuideFilter.All -> "No channels yet."
}

/** The star means favorite on All/Favorites; on a Group tab, OK removes from the group so show a clear remove glyph. */
@Immutable
private data class ChannelBadge(val favorite: Boolean, val isGroup: Boolean, val okDescription: String)

private fun channelBadge(favorite: Boolean, filter: GuideFilter): ChannelBadge {
    val isGroup = filter is GuideFilter.Group
    val description = when (filter) {
        is GuideFilter.Group -> "In this group. Press OK to remove."
        GuideFilter.All, GuideFilter.Favorites ->
            if (favorite) "Favorite. Press OK to remove." else "Not a favorite. Press OK to add."
    }
    return ChannelBadge(favorite, isGroup, description)
}

/**
 * Scroll the guide list just enough that [index] sits fully in the viewport.
 *
 * Focus can land on a prefetched LazyColumn row via FocusRequester before bring-into-view runs
 * (or when OEM bring-into-view is unreliable). Without this, Down can park the highlight off the
 * visible rows and the list never advances (#19).
 */
private suspend fun LazyListState.ensureRowVisible(index: Int) {
    val info = layoutInfo
    val viewportStart = info.viewportStartOffset
    val viewportEnd = info.viewportEndOffset
    val item = info.visibleItemsInfo.find { it.index == index }
    when {
        item == null -> scrollToItem(index.coerceAtLeast(0))
        item.offset < viewportStart -> animateScrollBy((item.offset - viewportStart).toFloat())
        item.offset + item.size > viewportEnd -> animateScrollBy((item.offset + item.size - viewportEnd).toFloat())
    }
}
