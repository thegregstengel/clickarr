package net.clickarr.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/**
 * Settings, Channels, Channel groups. The header stays put. The body scrolls inside the 444 dp safe area
 * so a long checklist is reachable with the remote. Back from a group returns to this list. Back from the
 * list returns to Channels.
 */
@Composable
internal fun ChannelGroupsPane(
    onBack: () -> Unit,
    viewModel: ChannelGroupsViewModel = hiltViewModel(),
) {
    val groups by viewModel.groups.collectAsState()
    val channels by viewModel.channels.collectAsState()
    val error by viewModel.error.collectAsState()
    var editingId by remember { mutableStateOf<ChannelGroupId?>(null) }
    val editing = groups.firstOrNull { it.id == editingId }
    BackHandler {
        viewModel.clearError()
        if (editing != null) editingId = null else onBack()
    }
    if (editing == null) {
        GroupList(
            groups = groups,
            error = error,
            onBack = {
                viewModel.clearError()
                onBack()
            },
            onOpen = { id ->
                viewModel.clearError()
                editingId = id
            },
            viewModel = viewModel,
        )
    } else {
        GroupEditor(
            group = editing,
            channels = channels,
            error = error,
            onBack = {
                viewModel.clearError()
                editingId = null
            },
            viewModel = viewModel,
        )
    }
}

/** Header stays on screen. [body] fills the rest of the 444 dp pane and scrolls when it is taller. */
@Composable
private fun GroupPane(title: String, onBack: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().height(PANE_MAX),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GroupHeader(title, onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = body,
        )
    }
}

@Composable
private fun GroupHeader(title: String, onBack: () -> Unit) {
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(onClick = onBack, modifier = Modifier.focusRequester(backFocus)) { Text("Back") }
        Text(title, style = ClickarrTextStyles.ScreenTitle)
    }
}

@Composable
private fun GroupList(
    groups: List<ChannelGroup>,
    error: String?,
    onBack: () -> Unit,
    onOpen: (ChannelGroupId) -> Unit,
    viewModel: ChannelGroupsViewModel,
) {
    var draft by remember { mutableStateOf("") }
    GroupPane(title = "Channel groups", onBack = onBack) {
        Text(GROUPS_INTRO, style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NameField(
                value = draft,
                placeholder = "New group name",
                onValueChange = { draft = it },
                tag = "channelGroups.name",
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    viewModel.create(draft.trim()) { id ->
                        draft = ""
                        onOpen(id)
                    }
                },
                enabled = acceptedName(draft),
            ) { Text("Add group") }
        }
        NameHint(draft)
        ErrorBanner(error)
        if (groups.isEmpty()) {
            Text("No channel groups yet.", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)
        }
        groups.forEach { group ->
            key(group.id) { GroupSummary(group) { onOpen(group.id) } }
        }
    }
}

@Composable
private fun GroupEditor(
    group: ChannelGroup,
    channels: List<Channel>,
    error: String?,
    onBack: () -> Unit,
    viewModel: ChannelGroupsViewModel,
) {
    var draft by remember(group.id) { mutableStateOf(group.name) }
    var confirm by remember(group.id) { mutableStateOf(false) }
    var restoreDeleteFocus by remember { mutableStateOf(true) }
    val deleteFocus = remember { FocusRequester() }
    BackHandler(enabled = confirm) { confirm = false }
    GroupPane(title = group.name, onBack = onBack) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NameField(
                value = draft,
                placeholder = "Group name",
                onValueChange = { draft = it },
                tag = "channelGroups.rename",
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { viewModel.rename(group.id, draft.trim()) },
                enabled = acceptedName(draft, group.name),
            ) { Text("Rename") }
            Button(
                onClick = { confirm = true },
                modifier = Modifier
                    .focusRequester(deleteFocus)
                    .semantics { contentDescription = "Delete ${group.name}" },
            ) { Text("Delete") }
        }
        NameHint(draft)
        ErrorBanner(error)
        Text("Select channels for this group", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)
        if (channels.isEmpty()) {
            Text("No channels yet.", style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)
        }
        channels.forEach { channel ->
            key(channel.id) {
                ChannelCheck(
                    channel = channel,
                    checked = channel.id in group.channelIds,
                    onToggle = { viewModel.toggleMember(group.id, channel.id) },
                )
            }
        }
    }
    if (confirm) {
        DeleteGroupDialog(
            name = group.name,
            onConfirm = {
                restoreDeleteFocus = false
                confirm = false
                viewModel.delete(group.id, onBack)
            },
            onDismiss = {
                restoreDeleteFocus = true
                confirm = false
            },
        )
    }
    var wasConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) {
        if (wasConfirm && !confirm && restoreDeleteFocus) runCatching { deleteFocus.requestFocus() }
        wasConfirm = confirm
    }
}

@Composable
private fun NameField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .background(ClickarrColors.BgCell, RoundedCornerShape(ClickarrDimens.RadiusCell))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, style = ClickarrTextStyles.RowTitle, color = ClickarrColors.TextMuted)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            cursorBrush = SolidColor(ClickarrColors.AccentGlow),
            textStyle = ClickarrTextStyles.RowTitle.copy(color = ClickarrColors.TextPrimary),
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}

@Composable
private fun NameHint(draft: String) {
    if (draft.trim().length <= MAX_GROUP_NAME) return
    Text("Use 80 characters or fewer.", style = ClickarrTextStyles.Caption, color = ClickarrColors.StatusWarn)
}

@Composable
private fun ErrorBanner(message: String?) {
    if (message == null) return
    Text(
        message,
        style = ClickarrTextStyles.Secondary,
        color = ClickarrColors.StatusError,
        modifier = Modifier
            .fillMaxWidth()
            .background(ClickarrColors.BgCell, RoundedCornerShape(ClickarrDimens.RadiusCell))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun GroupSummary(group: ChannelGroup, onOpen: (ChannelGroupId) -> Unit) {
    ListItem(
        selected = false,
        onClick = { onOpen(group.id) },
        headlineContent = { Text(group.name, style = ClickarrTextStyles.RowTitle) },
        supportingContent = {
            Text(
                membershipLabel(group.channelIds.size),
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.TextSecondary,
            )
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ChannelCheck(channel: Channel, checked: Boolean, onToggle: () -> Unit) {
    ListItem(
        selected = checked,
        onClick = onToggle,
        headlineContent = {
            Text("Ch ${channel.number} · ${channel.name}", style = ClickarrTextStyles.RowTitle)
        },
        supportingContent = channel.holiday?.let { holiday ->
            {
                Text(
                    "Holiday: ${holiday.label}",
                    style = ClickarrTextStyles.Caption,
                    color = ClickarrColors.TextSecondary,
                )
            }
        },
        trailingContent = {
            Text(
                if (checked) "On" else "Off",
                style = ClickarrTextStyles.RowTitle,
                color = if (checked) ClickarrColors.AccentGlow else ClickarrColors.TextMuted,
            )
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Confirm before removing a group. Back or Cancel leaves it. Matches the Settings delete dialog. */
@Composable
private fun DeleteGroupDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val confirmFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { confirmFocus.requestFocus() } }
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
                Text("Delete $name?", style = ClickarrTextStyles.RowTitle)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onConfirm, modifier = Modifier.focusRequester(confirmFocus)) {
                        Text("Delete group")
                    }
                    Button(onClick = onDismiss) { Text("Cancel") }
                }
            }
        }
    }
}

/** A name can be saved when it is not blank, within 80 characters, and different from [current]. */
private fun acceptedName(draft: String, current: String? = null): Boolean {
    val trimmed = draft.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_GROUP_NAME) return false
    return current == null || trimmed != current
}

private fun membershipLabel(count: Int): String = when (count) {
    0 -> "0 channels (hidden in bar)"
    1 -> "1 channel"
    else -> "$count channels"
}

private const val MAX_GROUP_NAME = 80
private val PANE_MAX = 444.dp
private val DIALOG_WIDTH = 560.dp
private const val SCRIM_ALPHA = 0.85f
private const val GROUPS_INTRO = "Create mood or household views such as Kids or 90s. " +
    "Groups with at least one channel appear in the top bar beside Guide."
