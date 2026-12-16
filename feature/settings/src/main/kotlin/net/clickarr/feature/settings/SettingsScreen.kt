package net.clickarr.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import net.clickarr.core.common.AppTime
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import net.clickarr.data.UpdateChecker
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrPalettes
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/** Settings: left nav, right pane (design language 4, "Settings"). */
@Composable
fun SettingsScreen(
    appVersion: String,
    appVersionCode: Int,
    initialSection: String?,
    actions: SettingsActions,
    focus: SettingsFocus = SettingsFocus(entry = remember { FocusRequester() }),
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    var section by rememberSaveable {
        mutableStateOf(SettingsSection.entries.firstOrNull { it.name.equals(initialSection, true) } ?: SettingsSection.GENERAL)
    }
    // The settings lock (General, "Settings lock"): one code per visit; leaving Settings locks it again.
    val locked by viewModel.lock.locked.collectAsState()
    DisposableEffect(Unit) { onDispose { viewModel.lock.relock() } }
    val park = remember { FocusPark() }
    // First section shares [focus.entry] so Down from the cog and unlock both land on General.
    val sectionFocus = remember(focus.entry) {
        SettingsSection.entries.associateWith { s ->
            if (s == SettingsSection.entries.first()) focus.entry else FocusRequester()
        }
    }
    val channelsEntry = remember { FocusRequester() }
    // When the gate goes away on a correct code, focus is parked; hand it to the section list.
    var wasLocked by remember { mutableStateOf(locked) }
    LaunchedEffect(locked) {
        if (wasLocked && !locked) runCatching { sectionFocus.getValue(section).requestFocus() }
        wasLocked = locked
    }
    Box(Modifier.fillMaxSize()) {
        FocusParkAnchor(park)
        if (locked) {
            LockGate(viewModel.lock, park, firstKey = focus.entry)
        } else {
            SettingsBody(
                section = section,
                onSection = { section = it },
                sectionFocus = sectionFocus,
                channelsEntry = channelsEntry,
                focus = focus,
                park = park,
                appVersion = appVersion,
                appVersionCode = appVersionCode,
                actions = actions,
                viewModel = viewModel,
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun SettingsBody(
    section: SettingsSection,
    onSection: (SettingsSection) -> Unit,
    sectionFocus: Map<SettingsSection, FocusRequester>,
    channelsEntry: FocusRequester,
    focus: SettingsFocus,
    park: FocusPark,
    appVersion: String,
    appVersionCode: Int,
    actions: SettingsActions,
    viewModel: SettingsViewModel,
) {
    val servers by viewModel.servers.collectAsState()
    val connected = servers.firstOrNull()?.kind
    // A deep link or a remembered section may name the server this TV does not use; show General instead.
    val shown = if (section.enabledFor(connected)) section else SettingsSection.GENERAL
    val firstEnabled = SettingsSection.entries.first { it.enabledFor(connected) }
    // Open / return from a nested editor: land on the selected section, or Custom channel under Channels,
    // so focus does not fall through to the Guide tab in the shell row.
    LaunchedEffect(focus.take, shown) {
        if (!focus.take) return@LaunchedEffect
        val target = when (shown) {
            SettingsSection.CHANNELS -> channelsEntry
            else -> sectionFocus[shown] ?: focus.entry
        }
        runCatching { target.requestFocus() }
    }
    Row(Modifier.fillMaxSize()) {
        SettingsNavRail(shown, firstEnabled, connected, sectionFocus, focus.exit, onSection)
        if (shown == SettingsSection.DIAGNOSTICS) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(shown.label, style = ClickarrTextStyles.ScreenTitle)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    DiagnosticsPane()
                }
            }
        } else {
            // Key scroll state per section so scrolling in Channels does not leave About/Server scrolled down.
            key(shown) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(shown.label, style = ClickarrTextStyles.ScreenTitle)
                    SettingsPane(shown, park, appVersion, appVersionCode, actions, channelsEntry, viewModel)
                }
            }
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun SettingsNavRail(
    shown: SettingsSection,
    firstEnabled: SettingsSection,
    connected: net.clickarr.core.model.ProviderKind?,
    sectionFocus: Map<SettingsSection, FocusRequester>,
    exitFocus: FocusRequester?,
    onSection: (SettingsSection) -> Unit,
) {
    // Lazy so the focused entry scrolls into view; eight rows do not fit above the fold at 1080p.
    LazyColumn(
        Modifier.width(320.dp).fillMaxHeight().background(ClickarrColors.BgPanel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(SettingsSection.entries) { s ->
            val isFirst = s == firstEnabled
            ListItem(
                selected = shown == s,
                enabled = s.enabledFor(connected),
                onClick = { onSection(s) },
                headlineContent = { Text(s.label, style = ClickarrTextStyles.RowTitle) },
                modifier = Modifier
                    .focusRequester(sectionFocus.getValue(s))
                    .then(
                        if (isFirst && exitFocus != null) Modifier.focusProperties { up = exitFocus } else Modifier,
                    ),
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun SettingsPane(
    shown: SettingsSection,
    park: FocusPark,
    appVersion: String,
    appVersionCode: Int,
    actions: SettingsActions,
    channelsEntry: FocusRequester,
    viewModel: SettingsViewModel,
) {
    when (shown) {
        SettingsSection.GENERAL -> GeneralPane(viewModel, park)
        SettingsSection.PLEX -> PlexPane(viewModel, actions.onDisconnected)
        SettingsSection.JELLYFIN -> JellyfinPane(viewModel, actions.onDisconnected)
        SettingsSection.CHANNELS -> ChannelsPane(viewModel, actions, park, entryFocus = channelsEntry)
        SettingsSection.PLAYBACK -> PlaybackPane()
        SettingsSection.SYNC -> SyncPane()
        SettingsSection.DIAGNOSTICS -> Unit
        SettingsSection.ABOUT -> AboutPane(appVersion, appVersionCode, viewModel, actions)
    }
}

@Composable
private fun Caption(text: String) = Text(text, style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)

@Composable
private fun Label(text: String) = Text(text, style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)

private val ZONES = listOf(
    "Eastern" to "America/New_York", "Central" to "America/Chicago", "Mountain" to "America/Denver",
    "Arizona" to "America/Phoenix", "Pacific" to "America/Los_Angeles", "Alaska" to "America/Anchorage",
    "Hawaii" to "Pacific/Honolulu", "UTC" to "UTC", "London" to "Europe/London", "Berlin" to "Europe/Berlin",
    "Sydney" to "Australia/Sydney", "Tokyo" to "Asia/Tokyo",
)

/** A choice in a row. ListItem fills the width by default, which would push its siblings off screen. */
@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        selected = selected,
        onClick = onClick,
        headlineContent = { Text(label, style = ClickarrTextStyles.Caption) },
        modifier = Modifier.widthIn(min = 140.dp, max = 260.dp),
    )
}

@Composable
private fun GeneralPane(vm: SettingsViewModel, park: FocusPark) {
    val g by vm.general.collectAsState()
    Label("This TV")
    Text(g.deviceName.ifBlank { "Clickarr TV" }, style = ClickarrTextStyles.RowTitle)
    Caption("Device id ${g.deviceId.take(8)}. The name is what other TVs in a household will see.")
    Label("Appearance")
    Cable80sSwitchRow(enabled = g.cable80sMode) { vm.setCable80sMode(!g.cable80sMode) }
    PickerRow("Theme", ClickarrPalettes.baseThemes.map { PickerOption(it.name, it.label) }, g.theme) { vm.setTheme(it) }
    PickerRow("Size", SIZES, g.uiScale, caption = "How large everything is drawn. Small fits the most on screen.") { vm.setUiScale(it) }
    PickerRow("Overlay stays for", OVERLAY_SECONDS.map { PickerOption(it * MS_PER_S, "$it seconds") }, g.overlayTimeoutMs) {
        vm.setOverlayTimeout(it)
    }
    Label("Time")
    var clockText by remember { mutableStateOf(AppTime.timeOfDay(vm.now())) }
    LaunchedEffect(g.timeZoneId, g.autoTime) {
        while (true) {
            clockText = AppTime.timeOfDay(vm.now())
            delay(CLOCK_REFRESH_MS)
        }
    }
    Caption("Now $clockText. Automatic time checks a public time server so the guide lines up with the clock.")
    PickerRow("Clock", CLOCKS, g.autoTime) { vm.setAutoTime(it) }
    PickerRow("Time zone", zoneOptions(), g.timeZoneId) { vm.setTimeZone(it) }
    LockBlock(vm.lock, park)
}

private const val MS_PER_S = 1_000
private const val CLOCK_REFRESH_MS = 15_000L
private val OVERLAY_SECONDS = listOf(3, 5, 8)
private val SIZES = listOf(PickerOption(0.55f, "Small"), PickerOption(0.65f, "Medium"), PickerOption(0.75f, "Large"))
private val CLOCKS = listOf(
    PickerOption(true, "Automatic", "Checked against a public time server at start and every few hours"),
    PickerOption(false, "Device clock", "Trust the TV's own clock"),
)

private fun zoneOptions(): List<PickerOption<String?>> =
    listOf(PickerOption<String?>(null, "Device", AppTime.zone.id)) + ZONES.map { (label, id) -> PickerOption<String?>(id, label, id) }

@Composable
private fun Cable80sSwitchRow(enabled: Boolean, onToggle: () -> Unit) {
    ListItem(
        selected = enabled,
        onClick = onToggle,
        headlineContent = { Text("80s Cable mode", style = ClickarrTextStyles.RowTitle) },
        supportingContent = {
            Text(
                "Classic Prevue Guide sapphire blue & amber-gold look. Turn off to return to your theme.",
                style = ClickarrTextStyles.Caption,
                color = ClickarrColors.TextSecondary,
            )
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (enabled) "ON" else "OFF",
                    style = ClickarrTextStyles.LabelAllCaps,
                    color = if (enabled) ClickarrColors.AccentPrimary else ClickarrColors.TextMuted,
                )
                Box(
                    modifier = Modifier
                        .width(48.dp)
                        .height(26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (enabled) ClickarrColors.AccentPrimary else ClickarrColors.BgCell)
                        .border(
                            1.dp,
                            if (enabled) ClickarrColors.AccentPrimary else ClickarrColors.TextMuted,
                            RoundedCornerShape(13.dp),
                        )
                        .padding(3.dp),
                    contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(if (enabled) ClickarrColors.OnAccent else ClickarrColors.TextSecondary),
                    )
                }
            }
        },
    )
}

@Composable
private fun AboutPane(appVersion: String, appVersionCode: Int, vm: SettingsViewModel, actions: SettingsActions) {
    Text("Clickarr $appVersion (build $appVersionCode)", style = ClickarrTextStyles.RowTitle)
    Caption("Turn your media library into TV. Open source, MIT licensed. clickarr.net")
    Caption("Clickarr is an independent project, not affiliated with Plex or Jellyfin.")
    UpdatesBlock(appVersionCode, vm)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = actions.onExit) { Text("Exit Clickarr") }
    }
}

/**
 * Channel choice, then one button that is the check, the download, and the install in turn. One button
 * rather than one per step, so focus stays on it while the state moves underneath; a button that vanished
 * mid-download used to drop focus into the section list, which read as leaving the screen.
 */
@Composable
private fun UpdatesBlock(appVersionCode: Int, vm: SettingsViewModel) {
    val channel by vm.updateChannel.collectAsState()
    val state by vm.updateState.collectAsState()
    Label("Updates")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Nightly", selected = channel == UpdateChecker.CHANNEL_NIGHTLY) { vm.setUpdateChannel(UpdateChecker.CHANNEL_NIGHTLY) }
        Chip("Release", selected = channel == UpdateChecker.CHANNEL_RELEASE) { vm.setUpdateChannel(UpdateChecker.CHANNEL_RELEASE) }
    }
    Caption("Nightly and release builds are signed with different keys, so switching between them means uninstalling Clickarr once.")
    Button(onClick = {
        when (state) {
            is SettingsViewModel.UpdateState.Available -> vm.downloadUpdate()
            is SettingsViewModel.UpdateState.Ready, is SettingsViewModel.UpdateState.NeedsPermission -> vm.installUpdate()
            SettingsViewModel.UpdateState.Checking,
            is SettingsViewModel.UpdateState.Downloading,
            is SettingsViewModel.UpdateState.Installing,
            -> Unit
            else -> vm.checkForUpdates(appVersionCode)
        }
    }) { Text(updateButtonLabel(state)) }
    (state as? SettingsViewModel.UpdateState.Downloading)?.let { ProgressBar(it.progress) }
    updateStatusLine(state, channel)?.let { Caption(it) }
}

private fun updateButtonLabel(s: SettingsViewModel.UpdateState): String = when (s) {
    SettingsViewModel.UpdateState.Checking -> "Checking…"
    is SettingsViewModel.UpdateState.Available -> "Download ${s.latest.versionName}"
    is SettingsViewModel.UpdateState.Downloading -> "Downloading… ${(s.progress * PERCENT).toInt()}%"
    is SettingsViewModel.UpdateState.Ready -> "Install ${s.latest.versionName}"
    is SettingsViewModel.UpdateState.NeedsPermission -> "Install ${s.latest.versionName}"
    is SettingsViewModel.UpdateState.Installing -> "Installing…"
    else -> "Check for updates"
}

private fun updateStatusLine(s: SettingsViewModel.UpdateState, channel: String): String? = when (s) {
    SettingsViewModel.UpdateState.Idle, SettingsViewModel.UpdateState.Checking, is SettingsViewModel.UpdateState.Downloading -> null
    is SettingsViewModel.UpdateState.UpToDate -> "You have the latest $channel build (${s.versionName})."
    is SettingsViewModel.UpdateState.Available ->
        "${s.latest.versionName} (build ${s.latest.versionCode}) is available. The download is checked against its checksum."
    is SettingsViewModel.UpdateState.Ready ->
        s.problem ?: "Downloaded and verified. Install asks the TV to confirm, then Clickarr restarts on the new build."
    is SettingsViewModel.UpdateState.NeedsPermission ->
        "Allow Clickarr to install apps on the TV's settings page that just opened, then press Install again. " +
            "Fire TV: My Fire TV, Developer options, Install unknown apps."
    is SettingsViewModel.UpdateState.Installing -> s.note
    is SettingsViewModel.UpdateState.Failed -> s.message
}

private const val PERCENT = 100

@Composable
private fun ProgressBar(progress: Float) {
    Box(
        Modifier.fillMaxWidth(PROGRESS_WIDTH).height(6.dp).clip(RoundedCornerShape(3.dp)).background(ClickarrColors.BgCell),
    ) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(ClickarrColors.AccentPrimary))
    }
}

private const val PROGRESS_WIDTH = 0.6f
