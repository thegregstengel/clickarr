package net.clickarr.feature.channels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.core.model.ChannelId
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/** Custom channel wizard, or the editor for an existing channel. One step per screen, D-pad friendly. */
@Composable
fun ChannelEditorScreen(channelId: String?, onDone: () -> Unit, viewModel: EditorViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsState()
    LaunchedEffect(channelId) {
        if (channelId != null) viewModel.load(ChannelId(channelId)) else viewModel.startCreate()
    }
    LaunchedEffect(step) { if (step is EditorStep.Saved || step is EditorStep.Closed) onDone() }
    val editing = (step as? EditorStep.Details)?.draft?.editing != null
    // Adding or replacing a source reuses Choose library. Back must return to the form, not leave the editor.
    val atStart = (step is EditorStep.ChooseLibrary || step is EditorStep.Failed) && !viewModel.isEditingSelections()
    val canBack = step !is EditorStep.Loading && step !is EditorStep.Saving &&
        step !is EditorStep.Saved && step !is EditorStep.Closed && !editing
    BackHandler(enabled = canBack) {
        if (atStart) onDone() else viewModel.back()
    }

    Column(
        Modifier.fillMaxSize().background(ClickarrColors.BgBase).padding(ClickarrDimens.SafeArea),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            if (channelId == null) "Custom channel" else "Edit channel",
            style = ClickarrTextStyles.ScreenTitle,
        )
        StepContent(step, viewModel, onDone)
    }
}

@Composable
private fun StepContent(step: EditorStep, viewModel: EditorViewModel, onDone: () -> Unit) {
    when (val s = step) {
        is EditorStep.ChooseLibrary -> Picker("Which library?", s.libraries, { it.name }) { viewModel.chooseLibrary(it) }
        is EditorStep.ChooseMode -> ChooseMode(s, viewModel)
        is EditorStep.PickLibrary -> PickLibrary(s, viewModel)
        is EditorStep.PickCollection -> PickCatalog(
            title = "Which collection?",
            rows = s.collections.map { CatalogRow(it.ref, it.name, it.itemCount) },
            selected = s.selected,
            bulkAllowed = s.bulkAllowed,
            onAction = viewModel::onCatalog,
            onBack = viewModel::back,
        )
        is EditorStep.PickPlaylist -> PickCatalog(
            title = "Which playlist?",
            rows = s.playlists.map { CatalogRow(it.ref, it.name, it.itemCount) },
            selected = s.selected,
            bulkAllowed = s.bulkAllowed,
            onAction = viewModel::onCatalog,
            onBack = viewModel::back,
        )
        is EditorStep.ReviewSources -> ReviewSources(s, viewModel)
        is EditorStep.Details -> EditorDetails(s.draft, viewModel)
        else -> StatusStep(s, viewModel, onDone)
    }
}

@Composable
private fun StatusStep(step: EditorStep, viewModel: EditorViewModel, onDone: () -> Unit) {
    when (step) {
        EditorStep.Loading -> Text("Loading…", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)
        is EditorStep.Saving -> Text(step.message, style = ClickarrTextStyles.Secondary)
        is EditorStep.Saved -> Text("Channel ${step.number} saved", style = ClickarrTextStyles.Secondary)
        is EditorStep.BulkResult -> BulkResultView(step, onDone)
        is EditorStep.Failed -> FailedStep(step, viewModel)
        EditorStep.Closed -> Unit
        else -> Unit
    }
}

@Composable
private fun FailedStep(s: EditorStep.Failed, viewModel: EditorViewModel) {
    Text(s.message, style = ClickarrTextStyles.Secondary, color = ClickarrColors.StatusError)
    if (viewModel.isEditingSelections()) {
        Button(onClick = viewModel::back) { Text("Back") }
    } else {
        Button(onClick = viewModel::startCreate) { Text("Start over") }
    }
}

@Composable
private fun ChooseMode(s: EditorStep.ChooseMode, vm: EditorViewModel) {
    Text(
        "What from ${s.library.name}?",
        style = ClickarrTextStyles.Body,
        color = ClickarrColors.TextSecondary,
    )
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(s.modes) { mode ->
            ListItem(
                selected = false,
                onClick = { vm.chooseMode(mode) },
                headlineContent = { Text(mode.label, style = ClickarrTextStyles.RowTitle) },
                supportingContent = { Text(mode.hint, style = ClickarrTextStyles.Caption, color = ClickarrColors.TextSecondary) },
            )
        }
    }
}

@Composable
private fun <T> Picker(
    title: String,
    items: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean = { false },
    onPick: (T) -> Unit,
) {
    Text(title, style = ClickarrTextStyles.Body, color = ClickarrColors.TextSecondary)
    if (items.isEmpty()) Text("Nothing here.", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextMuted)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(items) { item ->
            val on = selected(item)
            ListItem(
                selected = on,
                onClick = { onPick(item) },
                headlineContent = { Text(label(item), style = ClickarrTextStyles.RowTitle) },
                trailingContent = { if (on) Text("✓", style = ClickarrTextStyles.RowTitle) },
            )
        }
    }
}
