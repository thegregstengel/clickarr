package net.clickarr.feature.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import net.clickarr.core.common.titleSortKey
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.decadeSet
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Library picker: Genres, Decades, Years, Ratings, and Exclude wrap on top. The title list is a
 * multi-select with a 0-9 / A-Z jump. Create (or Apply when editing) sits on the far right.
 * Filter panes keep Apply on the right so the D-pad never needs a scroll back up.
 */
@Composable
internal fun PickLibrary(s: EditorStep.PickLibrary, vm: EditorViewModel) {
    if (s.pane == LibraryPane.MAIN) {
        LibraryMain(s, vm)
    } else {
        PickLibraryFilterPane(s, s.draftFilter ?: s.filter, vm)
    }
}

@Composable
private fun PickLibraryFilterPane(s: EditorStep.PickLibrary, active: MediaFilter, vm: EditorViewModel) {
    when (s.pane) {
        LibraryPane.MAIN -> Unit
        LibraryPane.GENRES -> StringFilterPane("Genres", s.genres, active.genres, vm) {
            vm.onLibrary(LibraryUiAction.ToggleGenre(it))
        }
        LibraryPane.DECADES -> {
            val decadesOn = active.decadeSet()
            FilterMultiSelect(
                title = "Decades",
                items = s.decades,
                selected = { it in decadesOn },
                label = { "${it}s" },
                onToggle = { vm.onLibrary(LibraryUiAction.ToggleDecade(it)) },
                onApply = { vm.onLibrary(LibraryUiAction.ApplyFilters) },
                onCancel = vm::back,
            )
        }
        LibraryPane.RATINGS -> StringFilterPane("Content ratings", s.contentRatings, active.contentRatings, vm) {
            vm.onLibrary(LibraryUiAction.ToggleRating(it))
        }
        LibraryPane.YEARS -> YearRangePane(s, vm)
        LibraryPane.EXCLUDE_COLLECTIONS -> ExcludeCollectionsPane(s, vm)
        LibraryPane.NETWORKS -> StringFilterPane("Networks", s.networks, active.networks, vm) {
            vm.onLibrary(LibraryUiAction.ToggleNetwork(it))
        }
        LibraryPane.STUDIOS -> StringFilterPane("Studios", s.studios, active.studios, vm) {
            vm.onLibrary(LibraryUiAction.ToggleStudio(it))
        }
        LibraryPane.LABELS -> StringFilterPane("Labels", s.labels, active.labels, vm) {
            vm.onLibrary(LibraryUiAction.ToggleLabel(it))
        }
        LibraryPane.RUNTIME -> RuntimePane(s, vm)
    }
}

@Composable
private fun StringFilterPane(
    title: String,
    items: List<String>,
    active: Set<String>,
    vm: EditorViewModel,
    onToggle: (String) -> Unit,
) {
    FilterMultiSelect(
        title = title,
        items = items,
        selected = { value -> active.any { it.equals(value, ignoreCase = true) } },
        label = { it },
        onToggle = onToggle,
        onApply = { vm.onLibrary(LibraryUiAction.ApplyFilters) },
        onCancel = vm::back,
    )
}

@Composable
private fun LibraryMain(s: EditorStep.PickLibrary, vm: EditorViewModel) {
    val filterMatched = remember(s.filter, s.titles) {
        s.titles.filter { EditorLibraryOps.titleMatches(it, s.filter) }
    }
    val displayed = remember(filterMatched, s.query) {
        filterMatched.filter { EditorLibraryOps.queryMatches(it, s.query) }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val railFocus = remember { LibraryRailFocus() }
    val pickedVisible = remember(filterMatched, s.selected) {
        filterMatched.filter { it.ref in s.selected }
    }
    val canCreate = remember(s.pane, s.filter, s.titles) { EditorLibraryOps.canCreate(s) }
    val canSelectAll = remember(displayed, s.selected) {
        displayed.isNotEmpty() && displayed.any { it.ref !in s.selected }
    }
    val canClear = s.selected.isNotEmpty()
    val railTarget = when {
        canSelectAll -> railFocus.selectAll
        canClear -> railFocus.clear
        canCreate -> railFocus.create
        else -> railFocus.cancel
    }
    val toAction = Modifier.focusProperties { right = railTarget }
    Column(Modifier.fillMaxWidth().fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterActions(s, vm)
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TitleSearchBar(s.query) { vm.onLibrary(LibraryUiAction.SetQuery(it)) }
                TitleList(
                    titles = displayed,
                    selected = s.selected,
                    query = s.query,
                    onToggle = { vm.onLibrary(LibraryUiAction.ToggleTitle(it)) },
                    listState = listState,
                    modifier = Modifier.weight(1f),
                )
            }
            LetterIndex(displayed, rowModifier = toAction) { key ->
                val index = displayed.indexOfFirst { titleJumpKey(it.title) == key }
                if (index >= 0) scope.launch { listState.animateScrollToItem(index) }
            }
            LibraryActionRail(
                s = s,
                vm = vm,
                shownCount = displayed.size,
                pickedCount = pickedVisible.size,
                canSelectAll = canSelectAll,
                canCreate = canCreate,
                focus = railFocus,
            )
        }
    }
}

private class LibraryRailFocus {
    val selectAll = FocusRequester()
    val clear = FocusRequester()
    val create = FocusRequester()
    val cancel = FocusRequester()
}

@Composable
private fun TitleSearchBar(query: String, onQuery: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .background(ClickarrColors.BgCell, RoundedCornerShape(ClickarrDimens.RadiusCell))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (query.isEmpty()) {
                Text("Search titles…", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextMuted)
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                cursorBrush = SolidColor(ClickarrColors.AccentGlow),
                textStyle = ClickarrTextStyles.Secondary.copy(color = ClickarrColors.TextPrimary),
                modifier = Modifier.fillMaxWidth().testTag("editor.library.search"),
            )
        }
        if (query.isNotEmpty()) {
            Button(onClick = { onQuery("") }) { Text("×") }
        }
    }
}

@Composable
private fun LibraryActionRail(
    s: EditorStep.PickLibrary,
    vm: EditorViewModel,
    shownCount: Int,
    pickedCount: Int,
    canSelectAll: Boolean,
    canCreate: Boolean,
    focus: LibraryRailFocus,
) {
    val confirmLabel = if (vm.isEditingSelections()) "Apply" else "Create"
    val hasFilters = EditorLibraryOps.hasFilter(s.filter)
    Column(
        Modifier.width(200.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("$shownCount titles", style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
        Text("$pickedCount selected", style = ClickarrTextStyles.Caption, color = ClickarrColors.TextMuted)
        Button(
            onClick = { vm.onLibrary(LibraryUiAction.SelectAllVisible) },
            enabled = canSelectAll,
            modifier = Modifier.focusRequester(focus.selectAll),
        ) { Text("Select all") }
        Button(
            onClick = { vm.onLibrary(LibraryUiAction.ClearSelection) },
            enabled = s.selected.isNotEmpty(),
            modifier = Modifier.focusRequester(focus.clear),
        ) { Text("Clear selection") }
        Button(
            onClick = { vm.onLibrary(LibraryUiAction.Confirm) },
            enabled = canCreate,
            modifier = Modifier.focusRequester(focus.create),
        ) { Text(confirmLabel) }
        Button(onClick = vm::back, modifier = Modifier.focusRequester(focus.cancel)) { Text("Cancel") }
        val excluded = s.filter.excludeCollections.size
        if (excluded > 0) {
            Text(exclusionCaption(excluded), style = ClickarrTextStyles.Caption, color = ClickarrColors.TextMuted)
        }
        Text(
            when {
                pickedCount > 0 -> "Press Right past the letter index to reach $confirmLabel."
                hasFilters -> "$confirmLabel uses every title matching the filters."
                canCreate -> "$confirmLabel uses every title in ${s.library.name}."
                else -> "Apply a filter or select titles to $confirmLabel."
            },
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextMuted,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterActions(s: EditorStep.PickLibrary, vm: EditorViewModel) {
    val hasRuntimes = remember(s.titles) { s.titles.any { it.runtimeMinutes != null } }
    val runtimeSpan = EditorLibraryFilters.runtimeSpan(s.filter)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(onClick = { vm.onLibrary(LibraryUiAction.OpenGenres) }) {
            Text(filterLabel("Genres", s.filter.genres.size))
        }
        Button(onClick = { vm.onLibrary(LibraryUiAction.OpenDecades) }) {
            Text(filterLabel("Decades", s.filter.decadeSet().size))
        }
        Button(onClick = { vm.onLibrary(LibraryUiAction.OpenYears) }) {
            Text(yearsLabel(s.filter))
        }
        Button(onClick = { vm.onLibrary(LibraryUiAction.OpenRatings) }) {
            Text(filterLabel("Ratings", s.filter.contentRatings.size))
        }
        if (s.networks.isNotEmpty() || s.filter.networks.isNotEmpty()) {
            Button(onClick = { vm.onLibrary(LibraryUiAction.OpenNetworks) }) {
                Text(filterLabel("Networks", s.filter.networks.size))
            }
        }
        if (s.studios.isNotEmpty() || s.filter.studios.isNotEmpty()) {
            Button(onClick = { vm.onLibrary(LibraryUiAction.OpenStudios) }) {
                Text(filterLabel("Studios", s.filter.studios.size))
            }
        }
        if (s.labels.isNotEmpty() || s.filter.labels.isNotEmpty()) {
            Button(onClick = { vm.onLibrary(LibraryUiAction.OpenLabels) }) {
                Text(filterLabel("Labels", s.filter.labels.size))
            }
        }
        if (hasRuntimes || runtimeSpan != null) {
            Button(onClick = { vm.onLibrary(LibraryUiAction.OpenRuntime) }) {
                Text(if (runtimeSpan != null) "Runtime ($runtimeSpan)" else "Runtime")
            }
        }
        if (s.collections.isNotEmpty()) {
            Button(onClick = { vm.onLibrary(LibraryUiAction.OpenExcludeCollections) }) {
                Text(filterLabel("Exclude", s.filter.excludeCollections.size))
            }
        }
        if (EditorLibraryOps.hasFilter(s.filter)) {
            Button(onClick = { vm.onLibrary(LibraryUiAction.ClearFilters) }) { Text("Clear filters") }
        }
    }
}

private fun filterLabel(name: String, count: Int): String = if (count > 0) "$name ($count)" else name

private fun yearsLabel(filter: MediaFilter): String {
    val span = EditorSourcesOps.yearSpan(filter.yearFrom, filter.yearTo) ?: return "Years"
    return "Years ($span)"
}

private fun exclusionCaption(count: Int): String {
    val noun = if (count == 1) "collection" else "collections"
    return "Excludes $count $noun when scheduled"
}

@Composable
private fun <T> FilterMultiSelect(
    title: String,
    items: List<T>,
    selected: (T) -> Boolean,
    label: (T) -> String,
    onToggle: (T) -> Unit,
    onApply: () -> Unit,
    onCancel: () -> Unit,
) {
    val applyFocus = remember { FocusRequester() }
    val toApply = Modifier.focusProperties { right = applyFocus }
    Row(Modifier.fillMaxWidth().fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
            if (items.isEmpty()) {
                Text("Nothing here.", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextMuted)
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(items, key = { label(it) }) { item ->
                        val on = selected(item)
                        ListItem(
                            selected = on,
                            onClick = { onToggle(item) },
                            headlineContent = { Text(label(item), style = ClickarrTextStyles.RowTitle) },
                            trailingContent = { if (on) Text("✓", style = ClickarrTextStyles.RowTitle) },
                            modifier = toApply,
                        )
                    }
                }
            }
        }
        Column(Modifier.width(200.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onApply, modifier = Modifier.focusRequester(applyFocus)) { Text("Apply") }
            Button(onClick = onCancel) { Text("Cancel") }
            Text(
                "Press Right from any row to reach Apply.",
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.TextMuted,
            )
        }
    }
}

@Composable
private fun TitleList(
    titles: List<LibraryTitle>,
    selected: Set<MediaRef>,
    query: String,
    onToggle: (MediaRef) -> Unit,
    listState: LazyListState,
    modifier: Modifier,
) {
    if (titles.isEmpty()) {
        val emptyMsg = if (query.isNotBlank()) "No titles match \"${query.trim()}\"." else "Nothing matches these filters."
        Text(emptyMsg, style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextMuted)
    } else {
        LazyColumn(modifier, state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(titles, key = { _, t -> t.ref.id.value }) { _, title ->
                val picked = title.ref in selected
                ListItem(
                    selected = picked,
                    onClick = { onToggle(title.ref) },
                    headlineContent = { Text(title.title, style = ClickarrTextStyles.RowTitle) },
                    supportingContent = {
                        val line = buildList {
                            title.detail?.let(::add)
                            title.year?.let { add(it.toString()) }
                            title.runtimeMinutes?.let { add("${it}m") }
                            title.contentRating?.let(::add)
                        }.joinToString(" · ")
                        if (line.isNotEmpty()) {
                            Text(line, style = ClickarrTextStyles.Caption, color = ClickarrColors.TextSecondary)
                        }
                    },
                    trailingContent = { if (picked) Text("✓", style = ClickarrTextStyles.RowTitle) },
                )
            }
        }
    }
}

@Composable
private fun LetterIndex(titles: List<LibraryTitle>, rowModifier: Modifier = Modifier, onKey: (Char) -> Unit) {
    val present = remember(titles) {
        titles.mapNotNull { titleJumpKey(it.title) }.toSet()
    }
    Column(
        Modifier.width(56.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (key in JUMP_KEYS) {
            val enabled = key in present
            ListItem(
                selected = false,
                onClick = { if (enabled) onKey(key) },
                headlineContent = {
                    Text(
                        key.toString(),
                        style = ClickarrTextStyles.Caption,
                        color = if (enabled) ClickarrColors.TextPrimary else ClickarrColors.TextMuted,
                    )
                },
                modifier = Modifier.width(56.dp).then(rowModifier),
            )
        }
    }
}

@Composable
internal fun EditorChip(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        selected = selected,
        onClick = onClick,
        headlineContent = { Text(label, style = ClickarrTextStyles.Caption) },
        modifier = Modifier.widthIn(min = 140.dp, max = 260.dp),
    )
}

/** First character of the sort key when it is a digit or letter; used by the jump index. */
internal fun titleJumpKey(title: String): Char? {
    val c = titleSortKey(title).firstOrNull()?.uppercaseChar() ?: return null
    return when {
        c in '0'..'9' || c in 'A'..'Z' -> c
        else -> null
    }
}

private val JUMP_KEYS: List<Char> = ('0'..'9') + ('A'..'Z')
