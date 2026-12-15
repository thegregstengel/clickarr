package net.clickarr.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.core.common.AppTime
import net.clickarr.core.common.Log
import net.clickarr.core.common.LogEntry
import net.clickarr.core.common.LogFilter
import net.clickarr.data.DiagnosticsServer
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Settings, Diagnostics: D-pad scrollable logs with timestamps, category filters, text search,
 * system/channel summary, and a temporary opt-in LAN browser viewer.
 */
@Composable
internal fun DiagnosticsPane(vm: DiagnosticsViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) { vm.refresh() }
    DisposableEffect(Unit) { onDispose { vm.stopSharing() } }
    val state by vm.state.collectAsState()
    val share by vm.shareState.collectAsState()

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DiagnosticsActionsRow(share, onRefresh = vm::refresh, onToggleShare = vm::toggleSharing)
        ShareBanner(share)
        FilterChipsRow(state, onSelectFilter = vm::selectFilter, onSelectSystem = vm::selectSystem)
        if (state.tab == DiagnosticsViewModel.Tab.LOGS) {
            LogSearchBar(query = state.query, onChange = vm::setQuery)
            LogEntriesList(entries = state.visibleEntries, total = state.entries.size, modifier = Modifier.weight(1f))
        } else {
            SystemSummaryList(blocks = state.summaryBlocks, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun DiagnosticsActionsRow(
    share: DiagnosticsServer.State,
    onRefresh: () -> Unit,
    onToggleShare: () -> Unit,
) {
    val sharing = share is DiagnosticsServer.State.Running
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onRefresh) { Text("Refresh") }
        Button(onClick = onToggleShare) { Text(if (sharing) "Stop sharing" else "View in browser") }
        Text(
            "Tokens are redacted. Logs stay across restarts.",
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextSecondary,
        )
    }
}

@Composable
private fun ShareBanner(share: DiagnosticsServer.State) {
    when (share) {
        DiagnosticsServer.State.Stopped -> Unit
        is DiagnosticsServer.State.Running -> {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(ClickarrColors.BgPanel, RoundedCornerShape(ClickarrDimens.RadiusCell))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "Open on a phone or computer on this Wi-Fi (stops when you leave Diagnostics):",
                    style = ClickarrTextStyles.Caption,
                    color = ClickarrColors.TextSecondary,
                )
                Text(share.url, style = ClickarrTextStyles.RowTitle, color = ClickarrColors.AccentGlow)
            }
        }
        is DiagnosticsServer.State.Failed -> {
            Text(share.message, style = ClickarrTextStyles.Caption, color = ClickarrColors.StatusWarn)
        }
    }
}

@Composable
private fun FilterChipsRow(
    state: DiagnosticsViewModel.UiState,
    onSelectFilter: (LogFilter) -> Unit,
    onSelectSystem: () -> Unit,
) {
    LazyRow(
        modifier = Modifier.testTag("diagnostics.tabs"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(LogFilter.entries, key = { it.name }) { filter ->
            val selected = state.tab == DiagnosticsViewModel.Tab.LOGS && state.filter == filter
            DiagChip(
                label = "${filter.label} (${state.countFor(filter)})",
                selected = selected,
                onClick = { onSelectFilter(filter) },
            )
        }
        item(key = "system") {
            DiagChip(
                label = "System & channels",
                selected = state.tab == DiagnosticsViewModel.Tab.SYSTEM,
                onClick = onSelectSystem,
            )
        }
    }
}

@Composable
private fun LogSearchBar(query: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .background(ClickarrColors.BgCell, RoundedCornerShape(ClickarrDimens.RadiusCell))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (query.isEmpty()) {
                Text(
                    "Search logs (for example: Media3, HTTP, 404, Tune)",
                    style = ClickarrTextStyles.Caption,
                    color = ClickarrColors.TextMuted,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                cursorBrush = SolidColor(ClickarrColors.AccentPrimary),
                textStyle = ClickarrTextStyles.Caption.copy(color = ClickarrColors.TextPrimary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Button(onClick = { onChange("") }) { Text("Clear") }
        }
    }
}

@Composable
private fun LogEntriesList(entries: List<LogEntry>, total: Int, modifier: Modifier = Modifier) {
    if (entries.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                if (total == 0) "No log entries recorded yet." else "No log entries match this filter.",
                style = ClickarrTextStyles.Secondary,
                color = ClickarrColors.TextSecondary,
            )
        }
        return
    }
    var expandedId by remember { mutableStateOf<Long?>(null) }
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 16.sp)
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        items(entries, key = { it.id }) { entry ->
            val expanded = expandedId == entry.id
            val color = levelColor(entry.level)
            ListItem(
                selected = expanded,
                onClick = { expandedId = if (expanded) null else entry.id },
                headlineContent = {
                    Text(
                        "${LogEntry.formatClock(entry.timestamp, AppTime.zone)}  ${entry.level.name.first()}/${entry.tag}",
                        style = mono,
                        color = color,
                    )
                },
                supportingContent = {
                    Text(
                        entry.message,
                        style = mono,
                        color = ClickarrColors.TextPrimary,
                        maxLines = if (expanded) Int.MAX_VALUE else COLLAPSED_LINES,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun SystemSummaryList(blocks: List<DiagnosticsViewModel.SummaryBlock>, modifier: Modifier = Modifier) {
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 16.sp)
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        items(blocks, key = { it.id }) { block ->
            ListItem(
                selected = false,
                onClick = {},
                headlineContent = { Text(block.title, style = ClickarrTextStyles.RowTitle) },
                supportingContent = {
                    Text(
                        block.lines.joinToString("\n"),
                        style = mono,
                        color = ClickarrColors.TextSecondary,
                    )
                },
            )
        }
    }
}

@Composable
private fun DiagChip(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        selected = selected,
        onClick = onClick,
        headlineContent = { Text(label, style = ClickarrTextStyles.Caption) },
        modifier = Modifier.widthIn(min = 120.dp, max = 300.dp),
    )
}

@Composable
private fun levelColor(level: Log.Level): Color = when (level) {
    Log.Level.ERROR -> ClickarrColors.StatusError
    Log.Level.WARN -> ClickarrColors.StatusWarn
    Log.Level.INFO -> ClickarrColors.AccentGlow
    Log.Level.DEBUG, Log.Level.VERBOSE -> ClickarrColors.TextMuted
}

private const val COLLAPSED_LINES = 3
