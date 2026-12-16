package net.clickarr

import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.datetime.Instant
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.feature.guide.GuideFilter
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrLogoHorizontal
import net.clickarr.ui.design.ClickarrTextStyles
import net.clickarr.ui.design.LocalClickarrPalette
import net.clickarr.ui.design.R as DesignR
import net.clickarr.ui.design.clickarrFocusable

private const val GROUP_KEY_PREFIX = "group:"
private const val CLOCK_TICK_MS = 5_000L

/** Shell pages. A group key is stable for the life of that group, so its focus target can stay put. */
sealed interface ShellTab {
    val key: String
    val label: String

    data object Guide : ShellTab {
        override val key: String = "guide"
        override val label: String = "Guide"
    }

    data object Favorites : ShellTab {
        override val key: String = "favorites"
        override val label: String = "Favorites"
    }

    data class Group(val id: ChannelGroupId, val name: String) : ShellTab {
        override val key: String = groupTabKey(id)
        override val label: String = name
    }

    data object Settings : ShellTab {
        override val key: String = "settings"
        override val label: String = "Settings"
    }
}

/** Focus targets for the shell row. Each pill key keeps one requester so Up from the grid returns there. */
internal class ShellFocus(
    val settingsTab: FocusRequester,
    val settingsEntry: FocusRequester,
    private val pills: MutableMap<String, FocusRequester>,
) {
    fun pill(key: String): FocusRequester = pills.getOrPut(key) { FocusRequester() }
}

internal fun groupTabKey(id: ChannelGroupId): String = "$GROUP_KEY_PREFIX${id.value}"

/** True on Guide, Favorites, and every group. False only on Settings, so the live inset stays up. */
internal fun shellShowsGuide(tabKey: String): Boolean = tabKey != ShellTab.Settings.key

/**
 * Guide, then Favorites when that tab is on, then each group that still has channels.
 * Empty groups stay off the row.
 */
internal fun visibleShellTabs(showFavorites: Boolean, groups: List<ChannelGroup>): List<ShellTab> {
    val tabs = ArrayList<ShellTab>(groups.size + 2)
    tabs.add(ShellTab.Guide)
    if (showFavorites) tabs.add(ShellTab.Favorites)
    for (group in groups) {
        if (group.channelIds.isNotEmpty()) tabs.add(ShellTab.Group(group.id, group.name))
    }
    return tabs
}

/** Route values such as "guide", plus a saved group key. Anything else opens Guide. */
internal fun shellTabKey(initial: String): String {
    val raw = initial.trim()
    return when (raw.lowercase()) {
        "", "guide" -> ShellTab.Guide.key
        "favorites" -> ShellTab.Favorites.key
        "settings" -> ShellTab.Settings.key
        else -> if (raw.startsWith(GROUP_KEY_PREFIX)) raw else ShellTab.Guide.key
    }
}

/** The page for [key]. A group that has not loaded yet keeps its id and a blank name. */
internal fun resolveShellTab(key: String, groups: List<ChannelGroup>): ShellTab = when (key) {
    ShellTab.Favorites.key -> ShellTab.Favorites
    ShellTab.Settings.key -> ShellTab.Settings
    ShellTab.Guide.key -> ShellTab.Guide
    else -> groups.firstOrNull { groupTabKey(it.id) == key }?.let { ShellTab.Group(it.id, it.name) }
        ?: unnamedGroupOrGuide(key)
}

private fun unnamedGroupOrGuide(key: String): ShellTab = if (key.startsWith(GROUP_KEY_PREFIX)) {
    ShellTab.Group(ChannelGroupId(key.removePrefix(GROUP_KEY_PREFIX)), "")
} else {
    ShellTab.Guide
}

/** Settings is not a guide. Callers use this only for Guide, Favorites, and groups. */
internal fun ShellTab.guideFilter(): GuideFilter = when (this) {
    ShellTab.Guide -> GuideFilter.All
    ShellTab.Favorites -> GuideFilter.Favorites
    is ShellTab.Group -> GuideFilter.Group(id, name)
    ShellTab.Settings -> GuideFilter.All
}

/**
 * Opens Guide when the current group pill disappears because the group was deleted or emptied.
 * The first empty list can be the flow's starting value, before the database answers, so a restored
 * group tab stays put until a non-empty list arrives or a later list drops that group.
 */
@Composable
internal fun RestoreGuideOnMissingGroup(
    tabKey: String,
    pills: List<ShellTab>,
    groups: List<ChannelGroup>,
    onGuide: () -> Unit,
) {
    val currentKey by rememberUpdatedState(tabKey)
    var sawGroups by remember { mutableStateOf(false) }
    LaunchedEffect(pills, groups) {
        val settled = sawGroups || groups.isNotEmpty()
        val missing = currentKey.startsWith(GROUP_KEY_PREFIX) && pills.none { it.key == currentKey }
        if (settled && missing) onGuide()
        if (groups.isNotEmpty()) sawGroups = true
    }
}

/** Logo, scrolling guide pills, the clock, and the settings cog. Groups never cover the clock. */
@Composable
internal fun ShellTopRow(
    tabKey: String,
    pills: List<ShellTab>,
    focus: ShellFocus,
    onFocusTab: (ShellTab) -> Unit,
    onSelectTab: (ShellTab) -> Unit,
    onOpenPrevue: () -> Unit,
    now: () -> Instant,
) {
    val onSettings = tabKey == ShellTab.Settings.key
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ClickarrDimens.SafeArea, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClickarrLogoHorizontal(markSize = 40.dp)
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            pills.forEach { tab ->
                ShellTabPill(
                    tab,
                    selected = tabKey == tab.key,
                    onFocus = { onFocusTab(tab) },
                    onSelect = { onSelectTab(tab) },
                    modifier = Modifier.focusRequester(focus.pill(tab.key)),
                )
            }
            PrevueTabChip(onSelect = onOpenPrevue)
        }
        ShellClock(now)
        ShellTabPill(
            ShellTab.Settings,
            selected = onSettings,
            onFocus = { onFocusTab(ShellTab.Settings) },
            onSelect = { onSelectTab(ShellTab.Settings) },
            modifier = Modifier
                .testTag("shell.settings")
                .focusRequester(focus.settingsTab)
                .then(settingsDown(onSettings, focus.settingsEntry)),
        )
    }
}

private fun settingsDown(onSettings: Boolean, entry: FocusRequester): Modifier =
    if (onSettings) Modifier.focusProperties { down = entry } else Modifier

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
private fun ShellTabPill(
    tab: ShellTab,
    selected: Boolean,
    onFocus: () -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val color = if (selected) ClickarrColors.TextPrimary else ClickarrColors.TextSecondary
    Box(
        modifier
            .semantics(mergeDescendants = true) {}
            .clickarrFocusable(interaction, radius = ClickarrDimens.RadiusCell, idleColor = ClickarrColors.BgBase, selected = selected)
            .onFocusChanged { if (it.isFocused) onFocus() }
            .onKeyEvent { event ->
                val select = event.type == KeyEventType.KeyUp && (event.key == Key.DirectionCenter || event.key == Key.Enter)
                if (select) onSelect()
                select
            }
            .focusable(interactionSource = interaction)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (tab == ShellTab.Settings) {
            Icon(painterResource(DesignR.drawable.ic_ui_settings), contentDescription = tab.label, Modifier.size(30.dp), tint = color)
        } else {
            Text(tab.label, style = ClickarrTextStyles.ScreenTitle, color = color, maxLines = 1, softWrap = false)
        }
    }
}

/** Channel 0 Prevue launcher chip; activates only on OK/Enter so arrowing across the bar stays smooth. */
@Composable
private fun PrevueTabChip(onSelect: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val palette = LocalClickarrPalette.current
    val textColor = if (focused) palette.onAccent else ClickarrColors.TextSecondary
    Box(
        Modifier
            .testTag("shell.prevue")
            .semantics(mergeDescendants = true) {}
            .clickarrFocusable(
                interaction,
                radius = ClickarrDimens.RadiusCell,
                idleColor = ClickarrColors.BgSurface.copy(alpha = 0.65f),
            )
            .onKeyEvent { event ->
                val select = event.type == KeyEventType.KeyUp && (event.key == Key.DirectionCenter || event.key == Key.Enter)
                if (select) onSelect()
                select
            }
            .focusable(interactionSource = interaction)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("Ch. 0 Prevue", style = ClickarrTextStyles.ScreenTitle, color = textColor, maxLines = 1, softWrap = false)
    }
}
