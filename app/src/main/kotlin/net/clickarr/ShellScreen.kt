package net.clickarr

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.hilt.navigation.compose.hiltViewModel
import net.clickarr.core.common.Log
import net.clickarr.core.model.ChannelId
import net.clickarr.feature.guide.GuideScreen
import net.clickarr.feature.settings.SettingsActions
import net.clickarr.feature.settings.SettingsFocus
import net.clickarr.feature.settings.SettingsScreen
import net.clickarr.ui.design.ClickarrColors

private const val TAG = "Shell"
private const val TAB_FOCUS_WINDOW_MS = 1_500L

/**
 * Guide inset signals for the persistent player.
 * [onTabChanged] is true on Guide, Favorites, and a channel group, and false on Settings.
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
    val onOpenPrevue: () -> Unit = {},
)

/**
 * The tabbed shell behind Back from the player (design language 4, "Shell"): Guide, Favorites, and
 * channel groups in the row, with a settings cog at the far right. Channels are managed under Settings, Channels.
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
    val showFavorites by viewModel.favoritesTab.collectAsState()
    val groups by viewModel.groups.collectAsState()
    var tabKey by rememberSaveable { mutableStateOf(shellTabKey(initialTab)) }
    val pills = remember(showFavorites, groups) { visibleShellTabs(showFavorites, groups) }
    // Settings, Channels, Favorites tab: hidden for people with a few channels who do not want a second list.
    LaunchedEffect(showFavorites) {
        if (!showFavorites && tabKey == ShellTab.Favorites.key) tabKey = ShellTab.Guide.key
    }
    RestoreGuideOnMissingGroup(tabKey, pills, groups) { tabKey = ShellTab.Guide.key }
    val showsGuide = shellShowsGuide(tabKey)
    SideEffect {
        playback.onTabChanged(showsGuide)
        if (!showsGuide) playback.onVideoInsetBounds(null)
    }
    // Do not ask to exit while sleep UI is up (player owns that); here Back is the shell root or player hop.
    BackHandler(enabled = !exitGate.open) {
        exitGate.onRootBack(wouldFinish = channelCount == 0) {
            if (channelCount > 0) callbacks.onWatch(null)
        }
    }
    // Tabs follow focus only when the viewer just pressed a key. A disappearing control can hand focus
    // to the Guide pill, and that must not change tabs.
    val lastKeyAt = remember { longArrayOf(0L) }
    val pillFocus = remember { mutableMapOf<String, FocusRequester>() }
    val shellFocus = remember { ShellFocus(FocusRequester(), FocusRequester(), pillFocus) }
    // The tab opened from the player gets focus inside it. After that, moving across the row keeps focus
    // on the row until Down, so the pills do not pull focus into the grid as they go by.
    var switched by rememberSaveable { mutableStateOf(false) }
    fun select(tab: ShellTab) {
        if (SystemClock.uptimeMillis() - lastKeyAt[0] <= TAB_FOCUS_WINDOW_MS) {
            if (tab.key != tabKey) switched = true
            tabKey = tab.key
        } else {
            Log.d(TAG) { "ignored stray focus on ${tab.label}" }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(ClickarrColors.BgBase)
            .onPreviewKeyEvent { lastKeyAt[0] = SystemClock.uptimeMillis(); false }
            .onKeyEvent { event ->
                handleShellKey(event, showsGuide) { next, isSwitched ->
                    switched = isSwitched
                    tabKey = next
                }
            },
    ) {
        ShellTopRow(
            tabKey = tabKey,
            pills = pills,
            focus = shellFocus,
            onFocusTab = ::select,
            onSelectTab = { tab ->
                switched = if (tab == ShellTab.Settings) false else (switched || tab.key != tabKey)
                tabKey = tab.key
            },
            onOpenPrevue = callbacks.onOpenPrevue,
            now = viewModel::now,
        )
        val current = resolveShellTab(tabKey, groups)
        val exitKey = pills.firstOrNull { it.key == current.key }?.key ?: ShellTab.Guide.key
        // weight(1f), not fillMaxSize: a Column child with fillMaxSize can leave the body with an
        // unbounded height on some TV OEMs, and Guide's LazyColumn then crashes when measured.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ShellPage(current, switched, shellFocus, exitKey, initialSection, callbacks, playback)
        }
    }
}

@Composable
private fun ShellPage(
    tab: ShellTab,
    switched: Boolean,
    focus: ShellFocus,
    exitKey: String,
    initialSection: String?,
    callbacks: ShellCallbacks,
    playback: ShellPlayback,
) {
    when (tab) {
        ShellTab.Settings -> SettingsScreen(
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            initialSection = initialSection,
            focus = SettingsFocus(
                entry = focus.settingsEntry,
                exit = focus.settingsTab,
                // Claim the left rail when Settings is opened directly or returned to from a nested editor,
                // but stay on the top-bar cog when merely arrowing right across the tab strip.
                take = !switched,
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
        else -> key(tab.key) {
            GuideScreen(
                onWatch = { callbacks.onWatch(it) },
                filter = tab.guideFilter(),
                takeFocus = !switched,
                exitFocus = focus.pill(exitKey),
                liveInsetActive = playback.liveInsetActive,
                onVideoInsetBounds = playback.onVideoInsetBounds,
            )
        }
    }
}

private fun handleShellKey(
    event: KeyEvent,
    showsGuide: Boolean,
    onNavigate: (String, Boolean) -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount != 0) return false
    return when {
        event.key == Key.Menu -> {
            val next = if (showsGuide) ShellTab.Settings.key else ShellTab.Guide.key
            onNavigate(next, showsGuide)
            true
        }
        event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_SETTINGS -> {
            if (showsGuide) onNavigate(ShellTab.Settings.key, true)
            true
        }
        else -> false
    }
}
