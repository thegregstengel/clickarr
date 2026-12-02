package net.clickarr.feature.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Sources that play together as one channel. The list is on the left. Add source and Done
 * stay on the right, the same way the library picker keeps Create within one D-pad move.
 * Selecting a row edits that source. Remove is on the row when more than one source remains.
 */
@Composable
internal fun ReviewSources(s: EditorStep.ReviewSources, vm: EditorViewModel) {
    Column(Modifier.fillMaxWidth().fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            "These sources play as one channel, in this order.",
            style = ClickarrTextStyles.Body,
            color = ClickarrColors.TextSecondary,
        )
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            SourceList(s, vm, Modifier.weight(1f))
            SourceActions(s, vm)
        }
    }
}

@Composable
private fun SourceList(s: EditorStep.ReviewSources, vm: EditorViewModel, modifier: Modifier) {
    if (s.items.isEmpty()) {
        Text(
            "Nothing here yet.",
            style = ClickarrTextStyles.Secondary,
            color = ClickarrColors.TextMuted,
            modifier = modifier,
        )
    } else {
        LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(s.items) { index, item ->
                SourceRow(index, item, canRemove = s.items.size > 1, vm = vm)
            }
        }
    }
}

@Composable
private fun SourceRow(index: Int, item: SourceItem, canRemove: Boolean, vm: EditorViewModel) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ListItem(
            selected = false,
            onClick = { vm.onSources(SourcesUiAction.EditSource(index)) },
            headlineContent = { Text(item.label, style = ClickarrTextStyles.RowTitle) },
            supportingContent = {
                val detail = item.detail
                if (detail != null) {
                    Text(detail, style = ClickarrTextStyles.Caption, color = ClickarrColors.TextSecondary)
                }
            },
            modifier = Modifier.weight(1f),
        )
        if (canRemove) {
            Button(onClick = { vm.onSources(SourcesUiAction.RemoveSource(index)) }) { Text("Remove") }
        }
    }
}

@Composable
private fun SourceActions(s: EditorStep.ReviewSources, vm: EditorViewModel) {
    val countLabel = if (s.items.size == 1) "1 source" else "${s.items.size} sources"
    Column(Modifier.width(220.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(countLabel, style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
        Button(onClick = { vm.onSources(SourcesUiAction.AddSource) }) { Text("Add source") }
        Button(onClick = { vm.onSources(SourcesUiAction.Done) }) { Text("Done") }
        val problem = s.problem
        if (problem != null) {
            Text(problem, style = ClickarrTextStyles.Secondary, color = ClickarrColors.StatusWarn)
        }
        Text(
            "Select a source to edit it. Add source brings in another library, collection, or playlist.",
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextMuted,
        )
    }
}
