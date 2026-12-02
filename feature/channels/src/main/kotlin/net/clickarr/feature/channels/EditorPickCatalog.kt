package net.clickarr.feature.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.core.model.MediaRef
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Collections or playlists. Create mode is a multi-select with a right rail.
 * Edit, append, and replace stay a one-click list.
 */
@Composable
internal fun PickCatalog(
    title: String,
    rows: List<CatalogRow>,
    selected: Set<MediaRef>,
    bulkAllowed: Boolean,
    onAction: (CatalogUiAction) -> Unit,
    onBack: () -> Unit,
) {
    if (bulkAllowed) {
        BulkCatalog(title, rows, selected, onAction, onBack)
    } else {
        SingleCatalog(title, rows, selected, onAction)
    }
}

@Composable
private fun SingleCatalog(
    title: String,
    rows: List<CatalogRow>,
    selected: Set<MediaRef>,
    onAction: (CatalogUiAction) -> Unit,
) {
    Text(title, style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
    if (rows.isEmpty()) {
        Text("Nothing here.", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextMuted)
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(rows, key = { it.ref.id.value }) { row ->
            val on = row.ref in selected
            ListItem(
                selected = on,
                onClick = { onAction(CatalogUiAction.ConfirmSingle(row.ref)) },
                headlineContent = { Text(row.name, style = ClickarrTextStyles.RowTitle) },
                trailingContent = { if (on) Text("✓", style = ClickarrTextStyles.RowTitle) },
            )
        }
    }
}

@Composable
private fun BulkCatalog(
    title: String,
    rows: List<CatalogRow>,
    selected: Set<MediaRef>,
    onAction: (CatalogUiAction) -> Unit,
    onBack: () -> Unit,
) {
    val count = selected.size
    val canSelectAll = rows.isNotEmpty() && rows.any { it.ref !in selected }
    val canClear = selected.isNotEmpty()
    val canCreate = count > 0
    val selectAllFocus = remember { FocusRequester() }
    val clearFocus = remember { FocusRequester() }
    val createFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val railFocus = when {
        canSelectAll -> selectAllFocus
        canClear -> clearFocus
        canCreate -> createFocus
        else -> backFocus
    }
    val toRail = Modifier.focusProperties { right = railFocus }
    Column(Modifier.fillMaxWidth().fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            CatalogList(rows, selected, toRail) { onAction(CatalogUiAction.Toggle(it)) }
            Column(
                Modifier.width(200.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("$count selected", style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
                Button(
                    onClick = { onAction(CatalogUiAction.SelectAll) },
                    enabled = canSelectAll,
                    modifier = Modifier.focusRequester(selectAllFocus),
                ) { Text("Select all") }
                Button(
                    onClick = { onAction(CatalogUiAction.Clear) },
                    enabled = canClear,
                    modifier = Modifier.focusRequester(clearFocus),
                ) { Text("Clear selection") }
                Button(
                    onClick = { onAction(CatalogUiAction.Confirm) },
                    enabled = canCreate,
                    modifier = Modifier.focusRequester(createFocus),
                ) { Text(catalogPrimaryLabel(count)) }
                Button(onClick = onBack, modifier = Modifier.focusRequester(backFocus)) { Text("Back") }
            }
        }
    }
}

@Composable
private fun RowScope.CatalogList(
    rows: List<CatalogRow>,
    selected: Set<MediaRef>,
    rowModifier: Modifier,
    onToggle: (MediaRef) -> Unit,
) {
    if (rows.isEmpty()) {
        Text("Nothing here.", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextMuted)
    } else {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(rows, key = { it.ref.id.value }) { row ->
                val on = row.ref in selected
                ListItem(
                    selected = on,
                    onClick = { onToggle(row.ref) },
                    headlineContent = { Text(row.name, style = ClickarrTextStyles.RowTitle) },
                    supportingContent = {
                        row.itemCount?.let { count ->
                            Text(
                                itemCountText(count),
                                style = ClickarrTextStyles.Caption,
                                color = ClickarrColors.TextSecondary,
                            )
                        }
                    },
                    trailingContent = { if (on) Text("✓", style = ClickarrTextStyles.RowTitle) },
                    modifier = rowModifier,
                )
            }
        }
    }
}

@Composable
internal fun BulkResultView(result: EditorStep.BulkResult, onDone: () -> Unit) {
    val noun = if (result.created == 1) "channel" else "channels"
    val done = remember { FocusRequester() }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            "Created ${result.created} $noun",
            style = ClickarrTextStyles.Body,
            color = ClickarrColors.TextSecondary,
        )
        if (result.failures.isNotEmpty()) {
            Text(
                "Some channels could not be created.",
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.StatusWarn,
            )
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(result.failures) { failure ->
                    Text(failure, style = ClickarrTextStyles.Caption, color = ClickarrColors.StatusError)
                }
            }
        }
        Button(onClick = onDone, modifier = Modifier.focusRequester(done)) { Text("Done") }
    }
    LaunchedEffect(done) { done.requestFocus() }
}

private fun catalogPrimaryLabel(count: Int): String = when (count) {
    0 -> "Create"
    1 -> "Continue"
    else -> "Create $count channels"
}

private fun itemCountText(count: Int): String = if (count == 1) "1 item" else "$count items"
