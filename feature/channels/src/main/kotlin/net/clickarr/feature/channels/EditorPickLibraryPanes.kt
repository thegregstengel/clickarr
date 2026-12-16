package net.clickarr.feature.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.core.model.MediaFilter
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrTextStyles

/** From year and To year, with Apply on the right so Right on the D-pad leaves the controls. */
@Composable
internal fun YearRangePane(step: EditorStep.PickLibrary, vm: EditorViewModel) {
    val draft = step.draftFilter ?: step.filter
    val inverted = EditorLibraryFilters.yearsInverted(draft)
    val applyFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val railFocus = if (inverted) cancelFocus else applyFocus
    val toRail = Modifier.focusProperties { right = railFocus }
    Row(Modifier.fillMaxWidth().fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Years", style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
            YearBoundRow("From year", draft.yearFrom, fromYearPivot(step.titles), toRail) { year ->
                vm.onLibrary(LibraryUiAction.SetYearFrom(year))
            }
            YearBoundRow("To year", draft.yearTo, toYearPivot(step.titles), toRail) { year ->
                vm.onLibrary(LibraryUiAction.SetYearTo(year))
            }
        }
        Column(Modifier.width(200.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(yearSummary(draft), style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
            if (inverted) {
                Text(
                    "From year must be on or before To year",
                    style = ClickarrTextStyles.Caption,
                    color = ClickarrColors.StatusWarn,
                )
            }
            Button(
                onClick = { vm.onLibrary(LibraryUiAction.ApplyFilters) },
                enabled = !inverted,
                modifier = Modifier.focusRequester(applyFocus),
            ) { Text("Apply") }
            Button(onClick = vm::back, modifier = Modifier.focusRequester(cancelFocus)) { Text("Cancel") }
        }
    }
}

@Composable
private fun YearBoundRow(
    label: String,
    year: Int?,
    pivot: Int,
    railTarget: Modifier,
    onYear: (Int?) -> Unit,
) {
    Text(label, style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(onClick = { onYear(null) }) { Text("Any") }
        Button(onClick = { onYear(adjustYear(year, -10, pivot)) }) { Text("-10") }
        Button(onClick = { onYear(adjustYear(year, -1, pivot)) }) { Text("-1") }
        Text(
            year?.toString() ?: "Any",
            style = ClickarrTextStyles.RowTitle,
            modifier = Modifier.widthIn(min = 72.dp),
        )
        Button(onClick = { onYear(adjustYear(year, 1, pivot)) }) { Text("+1") }
        Button(onClick = { onYear(adjustYear(year, 10, pivot)) }, modifier = railTarget) { Text("+10") }
    }
}

/** Collections to leave out of a library channel. A failed collection list never opens this pane. */
@Composable
internal fun ExcludeCollectionsPane(step: EditorStep.PickLibrary, vm: EditorViewModel) {
    val selected = (step.draftFilter ?: step.filter).excludeCollections
    val applyFocus = remember { FocusRequester() }
    val toApply = Modifier.focusProperties { right = applyFocus }
    Row(Modifier.fillMaxWidth().fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Exclude collections", style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
            if (step.collections.isEmpty()) {
                Text("Nothing here.", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextMuted)
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(step.collections, key = { it.ref.id.value }) { item ->
                        val on = item.ref in selected
                        ListItem(
                            selected = on,
                            onClick = { vm.onLibrary(LibraryUiAction.ToggleExcludeCollection(item.ref)) },
                            headlineContent = { Text(item.name, style = ClickarrTextStyles.RowTitle) },
                            supportingContent = {
                                item.itemCount?.let { count ->
                                    Text(
                                        itemCountText(count),
                                        style = ClickarrTextStyles.Caption,
                                        color = ClickarrColors.TextSecondary,
                                    )
                                }
                            },
                            trailingContent = { if (on) Text("✓", style = ClickarrTextStyles.RowTitle) },
                            modifier = toApply,
                        )
                    }
                }
            }
        }
        Column(Modifier.width(200.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(excludedLabel(selected.size), style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
            Button(
                onClick = { vm.onLibrary(LibraryUiAction.ApplyFilters) },
                modifier = Modifier.focusRequester(applyFocus),
            ) { Text("Apply") }
            Button(onClick = vm::back) { Text("Cancel") }
            Text(
                "Press Right from any row to reach Apply.",
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.TextMuted,
            )
        }
    }
}

/** Runtime length bucket picker for movies and videos, with Apply on the right rail. */
@Composable
internal fun RuntimePane(step: EditorStep.PickLibrary, vm: EditorViewModel) {
    val draft = step.draftFilter ?: step.filter
    val applyFocus = remember { FocusRequester() }
    val toApply = Modifier.focusProperties { right = applyFocus }
    Row(Modifier.fillMaxWidth().fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Runtime", style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(RUNTIME_BUCKETS, key = { it.label }) { bucket ->
                    val on = draft.minRuntimeMinutes == bucket.min && draft.maxRuntimeMinutes == bucket.max
                    ListItem(
                        selected = on,
                        onClick = { vm.onLibrary(LibraryUiAction.SetRuntimeBucket(bucket.min, bucket.max)) },
                        headlineContent = { Text(bucket.label, style = ClickarrTextStyles.RowTitle) },
                        trailingContent = { if (on) Text("✓", style = ClickarrTextStyles.RowTitle) },
                        modifier = toApply,
                    )
                }
            }
        }
        Column(Modifier.width(200.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                EditorLibraryFilters.runtimeSpan(draft) ?: "Any length",
                style = ClickarrTextStyles.Body,
                color = ClickarrColors.TextSecondary,
            )
            Button(
                onClick = { vm.onLibrary(LibraryUiAction.ApplyFilters) },
                modifier = Modifier.focusRequester(applyFocus),
            ) { Text("Apply") }
            Button(onClick = vm::back) { Text("Cancel") }
            Text(
                "Press Right from any row to reach Apply.",
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.TextMuted,
            )
        }
    }
}

private data class RuntimeBucket(val label: String, val min: Int?, val max: Int?)

private val RUNTIME_BUCKETS = listOf(
    RuntimeBucket("Any length", null, null),
    RuntimeBucket("Short (< 30m)", null, 29),
    RuntimeBucket("Medium (30–60m)", 30, 60),
    RuntimeBucket("Standard (60–100m)", 60, 100),
    RuntimeBucket("Feature (100m+)", 100, null),
)

private fun yearSummary(filter: MediaFilter): String {
    val from = filter.yearFrom?.toString() ?: "Any"
    val to = filter.yearTo?.toString() ?: "Any"
    return "From $from to $to"
}

private fun adjustYear(current: Int?, delta: Int, pivot: Int): Int {
    val base = current ?: pivot
    return (base + delta).coerceIn(MIN_YEAR, MAX_YEAR)
}

private fun fromYearPivot(titles: List<LibraryTitle>): Int =
    titles.mapNotNull { it.year }.minOrNull() ?: DEFAULT_FROM

private fun toYearPivot(titles: List<LibraryTitle>): Int =
    titles.mapNotNull { it.year }.maxOrNull() ?: DEFAULT_TO

private fun itemCountText(count: Int): String = if (count == 1) "1 item" else "$count items"

private fun excludedLabel(count: Int): String = if (count == 1) "1 excluded" else "$count excluded"

private const val MIN_YEAR = 1900
private const val MAX_YEAR = 2030
private const val DEFAULT_FROM = 1980
private const val DEFAULT_TO = 2025
