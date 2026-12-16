package net.clickarr.feature.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import kotlin.time.Duration.Companion.minutes
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.EpisodeRuns
import net.clickarr.core.model.FillerConfig
import net.clickarr.core.model.FillerMode
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.ui.design.ChannelBadgePill
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrGlyphs
import net.clickarr.ui.design.ClickarrTextStyles
import net.clickarr.ui.design.GlyphIcon
import net.clickarr.ui.design.NetworkBadges

/** The form is taller than a 1080p screen once the icon row is in; the focused control scrolls into view. */
@Composable
internal fun EditorDetails(d: EditorDraft, vm: EditorViewModel) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        DetailsFields(d, vm)
    }
}

@Composable
private fun DetailsFields(d: EditorDraft, vm: EditorViewModel) {
    val sourceCount = EditorSourcesOps.flatten(d.source).size
    if (sourceCount > 1) {
        Text(
            "Combined channel: $sourceCount sources",
            style = ClickarrTextStyles.Body,
            color = ClickarrColors.TextSecondary,
        )
    }
    if (d.source is ProgrammingSource.RecentlyAdded) {
        Text(
            "Updates automatically with your latest movies and episodes.",
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextMuted,
        )
    }
    Text("Name", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    Row(
        Modifier
            .fillMaxWidth(0.5f)
            .background(ClickarrColors.BgCell, RoundedCornerShape(ClickarrDimens.RadiusCell))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        BasicTextField(
            value = d.name,
            onValueChange = { v -> vm.updateDraft { it.copy(name = v) } },
            singleLine = true,
            cursorBrush = SolidColor(ClickarrColors.AccentGlow),
            textStyle = ClickarrTextStyles.RowTitle.copy(color = ClickarrColors.TextPrimary),
            modifier = Modifier.fillMaxWidth().testTag("editor.name"),
        )
    }
    Text("Channel number", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    val firstIcon = remember { FocusRequester() }
    ChannelNumberRow(d.number, firstIcon, vm)
    val numbers by vm.numbers.collectAsState()
    val owner = numbers.let { vm.numberOwner(d.number, d.editing) }
    Text(
        if (owner == null) "Free. Numbers start at the next one not in use." else "Taken: channel ${d.number} is ${owner.name}.",
        style = ClickarrTextStyles.Caption,
        color = if (owner == null) ClickarrColors.TextMuted else ClickarrColors.StatusWarn,
    )
    Text("Network badge", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    BadgePicker(d.icon, firstIcon) { icon -> vm.updateDraft { it.copy(icon = icon) } }
    Text("Icon", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    IconPicker(d.icon) { icon -> vm.updateDraft { it.copy(icon = icon) } }
    Text("Order", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorChip("In order", d.order == OrderingMode.SEQUENTIAL) {
            vm.updateDraft { it.copy(order = OrderingMode.SEQUENTIAL) }
        }
        EditorChip("Shuffle", d.order == OrderingMode.SHUFFLE) {
            vm.updateDraft { it.copy(order = OrderingMode.SHUFFLE) }
        }
    }
    Text("Episodes in a row", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    Text(
        "How many episodes of one show play back to back, in aired order, before the channel moves on.",
        style = ClickarrTextStyles.Caption,
        color = ClickarrColors.TextMuted,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorChip("One at a time", d.runs == null) { vm.updateDraft { it.copy(runs = null) } }
        RUN_CHOICES.forEach { (label, runs) ->
            EditorChip(label, d.runs == runs) { vm.updateDraft { it.copy(runs = runs) } }
        }
    }
    d.editing?.holiday?.let { h ->
        Text(
            "Holiday channel: on air for ${h.label} each year. Change what plays on it in Settings, Channels, Holiday channels.",
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextMuted,
        )
    }
    Text("Time slots", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorChip("Back to back", d.rounding == null) { vm.updateDraft { it.copy(rounding = null) } }
        EditorChip("15 min", d.rounding == 15.minutes) { vm.updateDraft { it.copy(rounding = 15.minutes) } }
        EditorChip("30 min", d.rounding == 30.minutes) { vm.updateDraft { it.copy(rounding = 30.minutes) } }
        EditorChip("1 hour", d.rounding == 60.minutes) { vm.updateDraft { it.copy(rounding = 60.minutes) } }
    }
    FillerPicker(d.filler) { filler -> vm.updateDraft { it.copy(filler = filler) } }
    SchedulePicker(d.schedule) { schedule -> vm.updateDraft { it.copy(schedule = schedule) } }
    d.problem?.let { Text(it, style = ClickarrTextStyles.Secondary, color = ClickarrColors.StatusWarn) }
    DetailsActions(d, vm)
}

@Composable
private fun ChannelNumberRow(number: Int, firstIcon: FocusRequester, vm: EditorViewModel) {
    val toIcons = Modifier.focusProperties { down = firstIcon }
    var numberText by remember { mutableStateOf(number.toString()) }
    LaunchedEffect(number) {
        if (numberText.toIntOrNull() != number) numberText = number.toString()
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = { vm.updateDraft { it.copy(number = (it.number - 1).coerceAtLeast(MIN_CHANNEL_NUMBER)) } },
            modifier = toIcons,
        ) {
            Text("−")
        }
        Box(
            Modifier
                .width(120.dp)
                .background(ClickarrColors.BgCell, RoundedCornerShape(ClickarrDimens.RadiusCell))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicTextField(
                value = numberText,
                onValueChange = { raw ->
                    val digitsOnly = raw.filter(Char::isDigit).take(MAX_CHANNEL_DIGITS)
                    numberText = digitsOnly
                    val parsed = digitsOnly.toIntOrNull()
                    if (parsed != null && parsed in MIN_CHANNEL_NUMBER..MAX_CHANNEL_NUMBER) {
                        vm.updateDraft { it.copy(number = parsed) }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                cursorBrush = SolidColor(ClickarrColors.AccentGlow),
                textStyle = ClickarrTextStyles.ChannelNumber.copy(
                    color = ClickarrColors.TextPrimary,
                    textAlign = TextAlign.Center,
                    fontFeatureSettings = ClickarrTextStyles.TABULAR_FIGURES,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("editor.number")
                    .then(toIcons)
                    .onFocusChanged { if (!it.isFocused && numberText.toIntOrNull() != number) numberText = number.toString() },
            )
        }
        Button(
            onClick = { vm.updateDraft { it.copy(number = (it.number + 1).coerceAtMost(MAX_CHANNEL_NUMBER)) } },
            modifier = toIcons,
        ) {
            Text("+")
        }
    }
}

private const val MIN_CHANNEL_NUMBER = 1
private const val MAX_CHANNEL_NUMBER = 9999
private const val MAX_CHANNEL_DIGITS = 4

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsActions(d: EditorDraft, vm: EditorViewModel) {
    val editing = d.editing
    if (editing == null) {
        val combined = d.source is ProgrammingSource.Union
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(top = 8.dp),
        ) {
            Button(onClick = vm::save) { Text("Create channel") }
            if (combined) {
                Button(onClick = { vm.onSources(SourcesUiAction.OpenReview) }) { Text("Review sources") }
            }
            Button(onClick = { vm.onSources(SourcesUiAction.AddSource) }) { Text("Add another source") }
        }
        Text(
            if (combined) {
                "Review sources to check this combination, or add another one to the channel."
            } else {
                "Add another source to combine it with this one on the same channel."
            },
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextMuted,
        )
    } else {
        EditActions(d, vm)
    }
}

/** Edit actions wrap so Refresh, Edit, Add, Restart, Save, and Delete all stay on a 1080p screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditActions(d: EditorDraft, vm: EditorViewModel) {
    val editing = d.editing ?: return
    var confirmDelete by remember { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(top = 8.dp),
    ) {
        Button(onClick = { vm.act(EditAction.REFRESH_LINEUP) }) { Text("Refresh Lineup") }
        if (editing.holiday == null) {
            if (d.source !is ProgrammingSource.RecentlyAdded) {
                Button(onClick = vm::editSelections) { Text("Edit Selections") }
            }
            Button(onClick = { vm.onSources(SourcesUiAction.AddSource) }) { Text("Add source") }
        }
        if (d.order == OrderingMode.SEQUENTIAL) {
            Button(onClick = { vm.act(EditAction.RESTART_EPISODE_ONE) }) { Text(restartLabel(editing)) }
        }
        Button(onClick = vm::save) { Text("Save Changes") }
        Button(onClick = { confirmDelete = true }) { Text("Delete Channel") }
    }
    if (confirmDelete) {
        ConfirmDeleteChannelDialog(
            name = editing.name,
            onConfirm = {
                confirmDelete = false
                vm.act(EditAction.DELETE)
            },
            onDismiss = { confirmDelete = false },
        )
    }
    Text(
        "A refreshed lineup starts when the current program ends, so every TV switches together.",
        style = ClickarrTextStyles.Caption,
        color = ClickarrColors.TextMuted,
    )
    if (editing.order == OrderingMode.SEQUENTIAL) {
        Text(restartHint(editing), style = ClickarrTextStyles.Caption, color = ClickarrColors.TextMuted)
    }
}

/** TV shows restart at episode 1. Movies, collections, playlists, and combined channels restart at the first item. */
private fun restartLabel(editing: Channel): String =
    if (editing.source is ProgrammingSource.Shows) "Restart from episode 1" else "Restart from start"

private fun restartHint(editing: Channel): String = if (editing.source is ProgrammingSource.Shows) {
    "Starts this channel at episode 1 right now, on every TV tuned to it."
} else {
    "Starts this channel at the first item right now, on every TV tuned to it."
}

/** Broadcast network badges (MTV, HBO, 80s, SCI-FI, etc.) stamped into the guide and corner bug. */
@Composable
private fun BadgePicker(selected: ChannelIcon?, first: FocusRequester, onPick: (ChannelIcon?) -> Unit) {
    val currentCode = (selected as? ChannelIcon.Badge)?.code
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(NetworkBadges.all, key = { it.code }) { badge ->
            val mod = if (badge == NetworkBadges.all.first()) {
                Modifier.width(126.dp).focusRequester(first)
            } else {
                Modifier.width(126.dp)
            }
            ListItem(
                selected = currentCode == badge.code,
                onClick = { onPick(badge) },
                headlineContent = { ChannelBadgePill(badge, 26.dp) },
                supportingContent = { Text(badge.label, style = ClickarrTextStyles.Caption, maxLines = 1) },
                modifier = mod,
            )
        }
    }
}

/** The Lucide palette as a row of square chips; the first chip is "no icon" (design language 1.6). */
@Composable
private fun IconPicker(selected: ChannelIcon?, onPick: (ChannelIcon?) -> Unit) {
    val current = (selected as? ChannelIcon.Glyph)?.name
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ListItem(
                selected = selected == null,
                onClick = { onPick(null) },
                headlineContent = { Text("None", style = ClickarrTextStyles.Caption) },
                modifier = Modifier.width(96.dp),
            )
        }
        items(ClickarrGlyphs.all, key = { it.name }) { g ->
            ListItem(
                selected = current == g.name,
                onClick = { onPick(ChannelIcon.Glyph(g.name)) },
                headlineContent = { GlyphIcon(g.name, 28.dp) },
                supportingContent = { Text(g.label, style = ClickarrTextStyles.Caption, maxLines = 1) },
                modifier = Modifier.width(112.dp),
            )
        }
    }
}

@Composable
private fun FillerPicker(filler: FillerConfig?, onPick: (FillerConfig?) -> Unit) {
    Text("Gap filler", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorChip("Default", filler == null) { onPick(null) }
        EditorChip("Trailers", filler?.mode == FillerMode.TRAILERS) {
            onPick(FillerConfig(mode = FillerMode.TRAILERS))
        }
        EditorChip("Promo card", filler?.mode == FillerMode.PROMO_CARD) {
            onPick(FillerConfig(mode = FillerMode.PROMO_CARD))
        }
        EditorChip("Off", filler?.mode == FillerMode.OFF) {
            onPick(FillerConfig(mode = FillerMode.OFF))
        }
    }
    Text(
        "What plays in the gap between padded programs. Default follows Settings, Playback.",
        style = ClickarrTextStyles.Caption,
        color = ClickarrColors.TextMuted,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SchedulePicker(schedule: ChannelSchedule?, onPick: (ChannelSchedule?) -> Unit) {
    val hasDayparts = schedule != null && schedule.blocks.isNotEmpty()
    Text("Broadcast schedule", style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorChip("24/7 Cyclic", !hasDayparts) { onPick(null) }
        EditorChip("Daypart preset", hasDayparts) {
            if (!hasDayparts) onPick(defaultDaypartSchedule(AppTime.zone.id))
        }
    }
    if (schedule != null && schedule.blocks.isNotEmpty()) {
        Text(
            "4 broadcast dayparts (${schedule.timeZoneId}). Select any block to toggle Shuffle vs In order.",
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextMuted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DAYPART_PRESETS.forEach { (ids, label, defaultOrder) ->
                val activeOrder = schedule.blocks.firstOrNull { it.id in ids }?.order ?: defaultOrder
                val orderLabel = if (activeOrder == OrderingMode.SHUFFLE) "Shuffle" else "In order"
                ListItem(
                    selected = activeOrder == OrderingMode.SHUFFLE,
                    onClick = { onPick(toggleDaypartOrder(schedule, ids)) },
                    headlineContent = { Text(label, style = ClickarrTextStyles.Caption) },
                    supportingContent = { Text(orderLabel, style = ClickarrTextStyles.Caption, color = ClickarrColors.TextSecondary) },
                    modifier = Modifier.width(236.dp),
                )
            }
        }
    } else {
        Text(
            "Daypart preset splits the day into Morning, Afternoon, Prime Time, and Late Night blocks with independent shuffles.",
            style = ClickarrTextStyles.Caption,
            color = ClickarrColors.TextMuted,
        )
    }
}

private val DAYPART_PRESETS = listOf(
    Triple(setOf("morning"), "Morning (06–12)", OrderingMode.SHUFFLE),
    Triple(setOf("afternoon"), "Afternoon (12–18)", OrderingMode.SHUFFLE),
    Triple(setOf("primetime"), "Prime Time (18–23)", OrderingMode.SEQUENTIAL),
    Triple(setOf("latenight-pm", "latenight-am"), "Late Night (23–06)", OrderingMode.SHUFFLE),
)

private fun defaultDaypartSchedule(timeZoneId: String): ChannelSchedule = ChannelSchedule(
    timeZoneId = timeZoneId,
    blocks = listOf(
        DaypartBlock(id = "morning", label = "Morning", startMinute = 360, endMinute = 720, order = OrderingMode.SHUFFLE),
        DaypartBlock(id = "afternoon", label = "Afternoon", startMinute = 720, endMinute = 1_080, order = OrderingMode.SHUFFLE),
        DaypartBlock(id = "primetime", label = "Prime Time", startMinute = 1_080, endMinute = 1_380, order = OrderingMode.SEQUENTIAL),
        DaypartBlock(id = "latenight-pm", label = "Late Night", startMinute = 1_380, endMinute = 1_440, order = OrderingMode.SHUFFLE),
        DaypartBlock(id = "latenight-am", label = "Late Night", startMinute = 0, endMinute = 360, order = OrderingMode.SHUFFLE),
    ),
)

private fun toggleDaypartOrder(schedule: ChannelSchedule, blockIds: Set<String>): ChannelSchedule {
    val updated = schedule.blocks.map { block ->
        if (block.id in blockIds) {
            val next = if (block.order == OrderingMode.SHUFFLE) OrderingMode.SEQUENTIAL else OrderingMode.SHUFFLE
            block.copy(order = next)
        } else {
            block
        }
    }
    return schedule.copy(blocks = updated)
}

private val RUN_CHOICES = listOf(
    "2 in a row" to EpisodeRuns(2, 2),
    "3 in a row" to EpisodeRuns(3, 3),
    "2 to 4" to EpisodeRuns(2, 4),
    "3 to 6" to EpisodeRuns(3, 6),
)

@Composable
private fun ConfirmDeleteChannelDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(ClickarrColors.BgBase.copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .width(560.dp)
                    .clip(RoundedCornerShape(ClickarrDimens.RadiusCard))
                    .background(ClickarrColors.BgPanel)
                    .padding(ClickarrDimens.CardPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Are you sure you want to delete $name?", style = ClickarrTextStyles.RowTitle)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onDismiss, modifier = Modifier.focusRequester(cancelFocus)) { Text("Cancel") }
                    Button(onClick = onConfirm) { Text("Delete") }
                }
            }
        }
    }
}
