package net.clickarr.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.Holiday
import net.clickarr.data.StudioServer
import net.clickarr.ui.design.ChannelIconMark
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/** Settings, Channels: create, holiday, suggest, refresh, channel groups, and the channel list. */
@Composable
internal fun ChannelsPane(
    vm: SettingsViewModel,
    actions: SettingsActions,
    park: FocusPark,
    /** Restored after Back from Custom channel / editor so focus does not fall to the Guide tab. */
    entryFocus: FocusRequester = remember { FocusRequester() },
) {
    var managingGroups by remember { mutableStateOf(false) }
    var restoreToken by remember { mutableIntStateOf(0) }
    if (managingGroups) {
        ChannelGroupsPane(onBack = {
            restoreToken += 1
            managingGroups = false
        })
    } else {
        ChannelEditor(vm, actions, park, entryFocus, restoreToken) { managingGroups = true }
    }
}

/** Channel list, favorites, and the entrance to channel groups. */
@Composable
private fun ChannelEditor(
    vm: SettingsViewModel,
    actions: SettingsActions,
    park: FocusPark,
    entryFocus: FocusRequester,
    restoreToken: Int,
    onManageGroups: () -> Unit,
) {
    val list by vm.channelList.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val message by vm.message.collectAsState()
    var movingId by remember { mutableStateOf<ChannelId?>(null) }
    var deletedNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(deletedNonce) {
        if (deletedNonce > 0) runCatching { entryFocus.requestFocus() }
    }
    BackHandler(enabled = movingId != null) { movingId = null }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = actions.onCreateChannel, modifier = Modifier.focusRequester(entryFocus)) {
            Text("Custom channel")
        }
        Button(onClick = actions.onHolidayChannels) { Text("Holiday channels") }
        Button(onClick = actions.onSuggestChannels) { Text("Suggest channels") }
        Button(onClick = vm::refreshAllLineups) { Text("Refresh all lineups") }
    }
    message?.let { Caption(it) }
    ChannelStudioCard()
    val refresh by vm.refreshInfo.collectAsState()
    Label("Keep lineups current")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Automatic, daily", selected = refresh.automatic) { vm.setAutoRefresh(true) }
        Chip("Only when I press Refresh", selected = !refresh.automatic) { vm.setAutoRefresh(false) }
    }
    Caption(refreshCaption(refresh))
    val g by vm.general.collectAsState()
    Label("Guide shows the next")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(3, 6, 12, 24).forEach { h -> Chip("$h hours", selected = g.guideHours == h) { vm.setGuideHours(h) } }
    }
    val favoritesTab by vm.favoritesTab.collectAsState()
    Label("Favorites tab")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Show", selected = favoritesTab) { vm.setFavoritesTab(true) }
        Chip("Hide", selected = !favoritesTab) { vm.setFavoritesTab(false) }
    }
    Caption("Hide takes Favorites out of the top row. Stars in the guide still work, for whenever you want it back.")
    val groups by hiltViewModel<ChannelGroupsViewModel>().groups.collectAsState()
    val groupsFocus = remember { FocusRequester() }
    LaunchedEffect(restoreToken) {
        if (restoreToken > 0) runCatching { groupsFocus.requestFocus() }
    }
    val groupLabel = if (groups.isEmpty()) "Channel groups" else "Channel groups (${groups.size})"
    Button(onClick = onManageGroups, modifier = Modifier.focusRequester(groupsFocus)) { Text(groupLabel) }
    Caption("Create mood views such as Kids or 90s for the top bar.")
    if (list.isEmpty()) {
        Caption("No channels yet. Create one from a show, a whole library, a collection, or a playlist.")
    }
    val year = AppTime.local(vm.now()).year
    list.forEach { ch ->
        key(ch.id) {
            ChannelRow(
                ch = ch,
                favorite = ch.id in favorites,
                year = year,
                moving = movingId == ch.id,
                onEdit = { actions.onEditChannel(ch.id) },
                onToggleMove = { movingId = if (movingId == ch.id) null else ch.id },
                onMove = { delta -> vm.moveChannel(ch.id, delta) },
                onDelete = {
                    park.park()
                    movingId = null
                    vm.deleteChannel(ch.id)
                    deletedNonce += 1
                },
            )
        }
    }
}

/**
 * One channel in Settings, Channels. Regular channels get a reorder handle on the left and Delete on the
 * right; holiday channels do not (they are managed under Holiday channels).
 */
@Composable
@Suppress("LongParameterList")
private fun ChannelRow(
    ch: Channel,
    favorite: Boolean,
    year: Int,
    moving: Boolean,
    onEdit: () -> Unit,
    onToggleMove: () -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    val regular = ch.holiday == null
    var confirmDelete by remember { mutableStateOf(false) }
    var restoreDeleteFocus by remember { mutableStateOf(true) }
    val deleteFocus = remember { FocusRequester() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (regular) ReorderHandle(moving, onToggleMove, onMove)
        ListItem(
            selected = false,
            onClick = onEdit,
            headlineContent = { Text(ch.name, style = ClickarrTextStyles.RowTitle) },
            supportingContent = ch.holiday?.let { h ->
                {
                    Text(holidayLabel(h, year), style = ClickarrTextStyles.Caption, color = ClickarrColors.TextSecondary)
                }
            },
            leadingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(ch.number.toString(), style = ClickarrTextStyles.RowTitle, modifier = Modifier.width(56.dp))
                    ChannelIconMark(ch.icon, 32.dp)
                }
            },
            trailingContent = {
                if (favorite) Text("★", style = ClickarrTextStyles.RowTitle, color = ClickarrColors.AccentGlow)
            },
            modifier = Modifier.weight(1f),
        )
        if (regular) {
            Button(
                onClick = { confirmDelete = true },
                modifier = Modifier
                    .focusRequester(deleteFocus)
                    .semantics { contentDescription = "Delete ${ch.name}" },
            ) { Text("Delete") }
        }
    }
    if (confirmDelete) {
        DeleteChannelDialog(
            name = ch.name,
            onConfirm = {
                restoreDeleteFocus = false
                confirmDelete = false
                onDelete()
            },
            onDismiss = {
                restoreDeleteFocus = true
                confirmDelete = false
            },
        )
    }
    var wasConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirmDelete) {
        if (wasConfirm && !confirmDelete && restoreDeleteFocus) {
            runCatching { deleteFocus.requestFocus() }
        }
        wasConfirm = confirmDelete
    }
}

/**
 * Select to enter move mode; Up/Down then moves among regulars; select again to commit. Outside move mode,
 * Up/Down leave the key alone so focus walks the reorder column like the name and Delete columns.
 */
@Composable
private fun ReorderHandle(moving: Boolean, onToggle: () -> Unit, onMove: (Int) -> Unit) {
    var drag by remember { mutableFloatStateOf(0f) }
    val label = if (moving) "Reorder, moving" else "Reorder"
    Button(
        onClick = onToggle,
        modifier = Modifier
            .width(56.dp)
            .semantics { contentDescription = label }
            .onPreviewKeyEvent { e ->
                if (!moving || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionUp -> {
                        onMove(-1)
                        true
                    }
                    Key.DirectionDown -> {
                        onMove(+1)
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(moving) {
                if (!moving) return@pointerInput
                detectVerticalDragGestures(
                    onDragEnd = { drag = 0f },
                    onVerticalDrag = { _, amount ->
                        drag += amount
                        when {
                            drag <= -DRAG_STEP -> {
                                onMove(-1)
                                drag = 0f
                            }
                            drag >= DRAG_STEP -> {
                                onMove(+1)
                                drag = 0f
                            }
                        }
                    },
                )
            },
    ) {
        Text(
            "≡",
            color = if (moving) ClickarrColors.AccentGlow else ClickarrColors.TextPrimary,
        )
    }
}

/** Confirm before removing a channel; Back or Cancel leaves it. Matches the Settings picker dialog shell. */
@Composable
private fun DeleteChannelDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(ClickarrColors.BgBase.copy(alpha = SCRIM_ALPHA)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .width(DIALOG_WIDTH)
                    .clip(RoundedCornerShape(ClickarrDimens.RadiusCard))
                    .background(ClickarrColors.BgPanel)
                    .padding(ClickarrDimens.CardPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    "Are you sure you want to delete $name?",
                    style = ClickarrTextStyles.RowTitle,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onDismiss, modifier = Modifier.focusRequester(cancelFocus)) { Text("Cancel") }
                    Button(onClick = onConfirm) { Text("Delete") }
                }
            }
        }
    }
}

private const val DRAG_STEP = 48f
private val DIALOG_WIDTH = 560.dp
private const val SCRIM_ALPHA = 0.85f
private const val STUDIO_BORDER_ALPHA = 0.55f
private const val STUDIO_PILL_BG_ALPHA = 0.16f
private const val STUDIO_PILL_BORDER_ALPHA = 0.55f

/** Opt-in LAN Channel Studio launcher card; stays alive after leaving Settings until stopped or 30m idle. */
@Composable
private fun ChannelStudioCard(vm: StudioViewModel = hiltViewModel()) {
    val state by vm.state.collectAsState()
    val running = state as? StudioServer.State.Running
    val shape = RoundedCornerShape(ClickarrDimens.RadiusCard)
    val borderColor = if (running != null) {
        ClickarrColors.AccentPrimary.copy(alpha = STUDIO_BORDER_ALPHA)
    } else {
        ClickarrColors.BgCellBorder
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ClickarrColors.BgPanel)
            .border(1.5.dp, borderColor, shape)
            .padding(ClickarrDimens.CardPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Channel Studio (Phone & Laptop)", style = ClickarrTextStyles.RowTitle)
            if (running != null) {
                val pillShape = RoundedCornerShape(ClickarrDimens.RadiusBadge)
                Row(
                    Modifier
                        .clip(pillShape)
                        .background(ClickarrColors.StatusOk.copy(alpha = STUDIO_PILL_BG_ALPHA))
                        .border(1.dp, ClickarrColors.StatusOk.copy(alpha = STUDIO_PILL_BORDER_ALPHA), pillShape)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(ClickarrColors.StatusOk))
                    Text("LIVE · 30 min idle timeout", style = ClickarrTextStyles.Caption, color = ClickarrColors.StatusOk)
                }
            }
        }
        Caption("Manage channels, badges, dayparts, and groups from any phone or laptop on your Wi-Fi.")
        when (val current = state) {
            StudioServer.State.Stopped -> Unit
            is StudioServer.State.Running -> {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(ClickarrDimens.RadiusCell))
                        .background(ClickarrColors.BgCell)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(current.url, style = ClickarrTextStyles.ScreenTitle, color = ClickarrColors.AccentGlow)
                }
                Text(
                    "Stays active while you watch TV until you stop it or 30 minutes of inactivity.",
                    style = ClickarrTextStyles.Caption,
                    color = ClickarrColors.TextMuted,
                )
            }
            is StudioServer.State.Failed -> {
                Text(current.message, style = ClickarrTextStyles.Caption, color = ClickarrColors.StatusWarn)
            }
        }
        Button(onClick = vm::toggle) {
            Text(if (running != null) "Stop Studio" else "Start Channel Studio")
        }
    }
}

@Composable
private fun Caption(text: String) = Text(text, style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)

@Composable
private fun Label(text: String) = Text(text, style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        selected = selected,
        onClick = onClick,
        headlineContent = { Text(label, style = ClickarrTextStyles.Caption) },
        modifier = Modifier.widthIn(min = 140.dp, max = 260.dp),
    )
}

/** "Holiday: Christmas, Dec 1 to Dec 25" for the channel list, with this year's dates. */
private fun holidayLabel(h: Holiday, year: Int): String {
    val w = h.window(year)
    fun md(d: kotlinx.datetime.LocalDate) =
        "${d.month.name.lowercase().replaceFirstChar(Char::uppercase).take(3)} ${d.dayOfMonth}"
    return "Holiday: ${h.label}, ${md(w.start)} to ${md(w.endInclusive)}"
}

private fun refreshCaption(r: SettingsViewModel.RefreshInfo): String {
    val last = r.lastAt?.let { at ->
        val local = AppTime.local(at)
        val month = local.month.name.lowercase().replaceFirstChar(Char::uppercase).take(MONTH_ABBREVIATION)
        "$month ${local.dayOfMonth}, ${AppTime.timeOfDay(at)}"
    }
    return when {
        !r.automatic -> "New episodes join a channel only when you press Refresh."
        last == null ->
            "Each channel's source is re-read from the server once a day; new episodes join at the next program boundary."
        else -> "Last automatic refresh $last: ${r.note ?: "no changes"}."
    }
}

private const val MONTH_ABBREVIATION = 3
