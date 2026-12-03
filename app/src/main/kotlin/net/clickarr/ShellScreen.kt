package net.clickarr

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Text
import net.clickarr.ui.design.R as DesignR
import net.clickarr.feature.settings.SettingsActions
import androidx.tv.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import net.clickarr.core.common.Log
import net.clickarr.core.common.AppTime
import kotlinx.datetime.Instant
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Rect
import net.clickarr.core.model.ChannelId
import net.clickarr.feature.guide.GuideScreen
import net.clickarr.feature.settings.SettingsFocus
import net.clickarr.feature.settings.SettingsScreen
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrLogoHorizontal
import net.clickarr.ui.design.ClickarrTextStyles
import net.clickarr.ui.design.clickarrFocusable

private enum class ShellTab(val label: String) { GUIDE("Guide"), FAVORITES("Favorites"), SETTINGS("Settings") }

/**
 * Guide inset signals for the persistent player.
 * [onTabChanged] is true on Guide and Favorites, and false on Settings.
 */
class ShellPlayback(
    val onTabChanged: (Boolean) -> Unit = {},
    val liveInsetActive: Boolean = false,
    val onVideoInsetBounds: (Rect?) -> Unit = {},
)

/** What the shell asks the app to do. Back passes a null channel to restore whatever is already playing. */
class ShellCallbacks(
    val onWatch: (ChannelId?) -> Unit,
    val onCreateChannel: () -> Unit,
    val onSuggestChannels: () -> Unit,
    val onHolidayChannels: () -> Unit,
    val onEditChannel: (ChannelId) -> Unit,
    val onDisconnected: () -> Unit,
    val onExit: () -> Unit,
)

/**
 * The tabbed shell behind Back from the player (design language 4, "Shell"): Guide and Favorites in the
 * row, a settings cog at the far right. Channels are managed under Settings, Channels.
 */
@Composable
fun ShellScreen(
    initialTab: String,
    initialSection: String?,
    callbacks: ShellCallbacks,
    exitGate: ExitConfirmGate,
    playback: ShellPlayback = ShellPlayback(),
    viewModel: AppViewModel = hiltViewModel(),
) {
    val channelCount by viewModel.channelCount.collectAsState()
    var tab by rememberSaveable { mutableStateOf(ShellTab.entries.firstOrNull { it.name.equals(initialTab, true) } ?: ShellTab.GUIDE) }
    // Settings, Channels, Favorites tab: hidden for people with five channels who do not want a second list.
    val showFavorites by viewModel.favoritesTab.collectAsState()
    LaunchedEffect(showFavorites) { if (!showFavorites && tab == ShellTab.FAVORITES) tab = ShellTab.GUIDE }
    val onGuide = tab == ShellTab.GUIDE || tab == ShellTab.FAVORITES
    SideEffect {
        playback.onTabChanged(onGuide)
        if (!onGuide) playback.onVideoInsetBounds(null)
    }
    // Do not ask to exit while sleep UI is up (player owns that); here Back is the shell root or player hop.
    BackHandler(enabled = !exitGate.open) {
        exitGate.onRootBack(wouldFinish = channelCount == 0) {
            if (channelCount > 0) callbacks.onWatch(null)
        }
    }
    // Tabs follow focus, but only focus the viewer moved there. When a focused control disappears (a pane swaps
    // its content, a text field closes), Compose hands focus to the first focusable, which is the Guide tab, and
    // that must not change tabs. A key press within the last moment is the signal that the viewer did it.
    val lastKeyAt = remember { longArrayOf(0L) }
    // Down from the settings cog lands on the first section (or the lock pad), not on whatever pane content is nearest.
    // Up from the first guide row lands on the active tab: spatial search alone often misses the top row when
    // Favorites is hidden (Guide far left, Settings far right), which traps focus in the grid.
    val shellFocus = remember {
        ShellFocus(FocusRequester(), FocusRequester(), FocusRequester(), FocusRequester())
    }
    // The tab opened from the player gets focus inside it; after that, moving across the row keeps focus on the
    // row until Down is pressed, so Guide and Favorites do not pull focus into the grid as they go by.
    var switched by rememberSaveable { mutableStateOf(false) }
    fun select(t: ShellTab) {
        if (SystemClock.uptimeMillis() - lastKeyAt[0] <= TAB_FOCUS_WINDOW_MS) {
            if (t != tab) switched = true
            tab = t
        } else {
            Log.d(TAG) { "ignored stray focus on ${t.name}" }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(ClickarrColors.BgBase)
            .onPreviewKeyEvent { lastKeyAt[0] = SystemClock.uptimeMillis(); false }
            .onKeyEvent { e ->
                handleShellKey(e, tab) { next, isSwitched ->
                    switched = isSwitched
                    tab = next
                }
            },
    ) {
        ShellTopRow(
            tab,
            showFavorites = showFavorites,
            focus = shellFocus,
            onFocusTab = ::select,
            onSelectTab = { t -> switched = switched || t != tab; tab = t },
            now = viewModel::now,
        )
        // weight(1f), not fillMaxSize: a Column child with fillMaxSize can leave the body with an
        // unbounded height on some TV OEMs, and Guide's LazyColumn then crashes when measured.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                ShellTab.GUIDE -> GuideScreen(
                    onWatch = { callbacks.onWatch(it) },
                    takeFocus = !switched,
                    exitFocus = shellFocus.guideTab,
                    liveInsetActive = playback.liveInsetActive,
                    onVideoInsetBounds = playback.onVideoInsetBounds,
                )
                ShellTab.FAVORITES -> GuideScreen(
                    onWatch = { callbacks.onWatch(it) },
                    onlyFavorites = true,
                    takeFocus = !switched,
                    exitFocus = shellFocus.favoritesTab,
                    liveInsetActive = playback.liveInsetActive,
                    onVideoInsetBounds = playback.onVideoInsetBounds,
                )
                ShellTab.SETTINGS -> SettingsScreen(
                    appVersion = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                    initialSection = initialSection,
                    focus = SettingsFocus(
                        entry = shellFocus.settingsEntry,
                        exit = shellFocus.settingsTab,
                        // Claim the left rail (or Custom channel) when Settings is shown, including return from
                        // a nested editor. Skip while LockGate is up so OK on the cog is not eaten as a digit.
                        take = true,
                    ),
                    actions = SettingsActions(
                        onDisconnected = callbacks.onDisconnected,
                        onExit = callbacks.onExit,
                        onCreateChannel = callbacks.onCreateChannel,
                        onSuggestChannels = callbacks.onSuggestChannels,
                        onHolidayChannels = callbacks.onHolidayChannels,
                        onEditChannel = callbacks.onEditChannel,
                    ),
                )
            }
        }
    }
}

/** Focus targets for the shell tab row and the first control inside Settings. */
private class ShellFocus(
    val guideTab: FocusRequester,
    val favoritesTab: FocusRequester,
    /** The settings cog itself; Up from the first left-rail item lands here. */
    val settingsTab: FocusRequester,
    val settingsEntry: FocusRequester,
)

/** Logo, Guide and Favorites, and the settings cog at the far right. */
@Composable
private fun ShellTopRow(
    tab: ShellTab,
    showFavorites: Boolean,
    focus: ShellFocus,
    onFocusTab: (ShellTab) -> Unit,
    onSelectTab: (ShellTab) -> Unit,
    now: () -> Instant,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ClickarrDimens.SafeArea, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClickarrLogoHorizontal(markSize = 40.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOfNotNull(ShellTab.GUIDE, ShellTab.FAVORITES.takeIf { showFavorites }).forEach { t ->
                val tabFocus = if (t == ShellTab.GUIDE) focus.guideTab else focus.favoritesTab
                ShellTabPill(
                    t,
                    selected = tab == t,
                    onFocus = { onFocusTab(t) },
                    onSelect = { onSelectTab(t) },
                    modifier = Modifier.focusRequester(tabFocus),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        ShellClock(now)
        ShellTabPill(
            ShellTab.SETTINGS,
            selected = tab == ShellTab.SETTINGS,
            onFocus = { onFocusTab(ShellTab.SETTINGS) },
            onSelect = { onSelectTab(ShellTab.SETTINGS) },
            modifier = Modifier
                .testTag("shell.settings")
                .focusRequester(focus.settingsTab)
                .then(if (tab == ShellTab.SETTINGS) Modifier.focusProperties { down = focus.settingsEntry } else Modifier),
        )
    }
}

/** The time, in the app's zone and with its clock corrections, ticking every few seconds. */
@Composable
private fun ShellClock(now: () -> Instant) {
    var text by remember { mutableStateOf(AppTime.timeOfDay(now())) }
    LaunchedEffect(Unit) {
        while (true) {
            text = AppTime.timeOfDay(now())
            delay(CLOCK_TICK_MS)
        }
    }
    Text(text, style = ClickarrTextStyles.ScreenTitle, color = ClickarrColors.TextSecondary)
}

/** Tab per design language 3, "Tab": rest muted, selected deep accent, focused accent, both with a ring. */
@Composable
private fun ShellTabPill(t: ShellTab, selected: Boolean, onFocus: () -> Unit, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val color = if (selected) ClickarrColors.TextPrimary else ClickarrColors.TextSecondary
    Box(
        modifier
            .semantics(mergeDescendants = true) {}
            .clickarrFocusable(interaction, radius = ClickarrDimens.RadiusCell, idleColor = ClickarrColors.BgBase, selected = selected)
            .onFocusChanged { if (it.isFocused) onFocus() }
            .onKeyEvent { e ->
                val select = e.type == KeyEventType.KeyUp && (e.key == Key.DirectionCenter || e.key == Key.Enter)
                if (select) onSelect()
                select
            }
            .focusable(interactionSource = interaction)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (t == ShellTab.SETTINGS) {
            Icon(painterResource(DesignR.drawable.ic_ui_settings), contentDescription = t.label, Modifier.size(30.dp), tint = color)
        } else {
            Text(t.label, style = ClickarrTextStyles.ScreenTitle, color = color)
        }
    }
}

private fun handleShellKey(
    e: androidx.compose.ui.input.key.KeyEvent,
    tab: ShellTab,
    onNavigate: (ShellTab, Boolean) -> Unit,
): Boolean {
    if (e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount != 0) return false
    return when {
        e.key == Key.Menu -> {
            if (tab == ShellTab.SETTINGS) onNavigate(ShellTab.GUIDE, false) else onNavigate(ShellTab.SETTINGS, true)
            true
        }
        e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_SETTINGS -> {
            if (tab != ShellTab.SETTINGS) onNavigate(ShellTab.SETTINGS, true)
            true
        }
        else -> false
    }
}

private const val TAG = "Shell"
private const val TAB_FOCUS_WINDOW_MS = 1_500L
private const val CLOCK_TICK_MS = 5_000L
