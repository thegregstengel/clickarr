package net.clickarr.feature.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrDimens
import net.clickarr.ui.design.ClickarrTextStyles

/** Full-height Controls, Sleep & Audio/Video panel over the player. Back dismisses only this panel. */
@Composable
fun StreamOptionsPanel(
    streams: StreamOptionsController,
    globalCaptions: Boolean,
    quick: PlayerQuickActions,
    onDismiss: () -> Unit,
) {
    val options by streams.options.collectAsState()
    val selectedMedia by streams.selectedMedia.collectAsState()
    val selectedAudio by streams.selectedAudio.collectAsState()
    val selectedSubtitle by streams.selectedSubtitle.collectAsState()
    val effectiveSubtitle = selectedSubtitle ?: if (globalCaptions) SUBTITLE_AUTO_ID else SUBTITLE_OFF_ID
    val firstFocus = remember { FocusRequester() }
    BackHandler(onBack = onDismiss)
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().background(ClickarrColors.BgBase.copy(alpha = SCRIM_ALPHA)),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            Modifier
                .width(PANEL_WIDTH)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topStart = ClickarrDimens.RadiusCard, bottomStart = ClickarrDimens.RadiusCard))
                .background(ClickarrColors.BgPanel)
                .padding(ClickarrDimens.CardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Playback & streams", style = ClickarrTextStyles.ScreenTitle)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item { SectionHeader("Playback", topPad = false) }
                item {
                    StreamRow(
                        if (quick.paused) "Resume" else "Pause",
                        selected = false,
                        onClick = { onDismiss(); quick.onTogglePause() },
                        modifier = Modifier.focusRequester(firstFocus),
                    )
                }
                item {
                    StreamRow(
                        "Start over",
                        selected = false,
                        onClick = { onDismiss(); quick.onStartOver() },
                    )
                }
                quick.previousChannel?.let { prev ->
                    item {
                        StreamRow(
                            "Previous: ${prev.number} ${prev.name}",
                            selected = false,
                            onClick = { onDismiss(); quick.onLastChannel() },
                        )
                    }
                }
                item { SectionHeader(sleepHeader(quick.sleepInMinutes)) }
                item {
                    StreamRow("30 minutes", selected = false, onClick = { onDismiss(); quick.onSleepMinutes(30) })
                }
                item {
                    StreamRow("60 minutes", selected = false, onClick = { onDismiss(); quick.onSleepMinutes(60) })
                }
                item {
                    StreamRow("End of this program", selected = false, onClick = { onDismiss(); quick.onSleepEndOfShow() })
                }
                if (quick.sleepInMinutes != null) {
                    item {
                        StreamRow("Cancel sleep timer", selected = false, onClick = { onDismiss(); quick.onSleepMinutes(null) })
                    }
                }
                if (options.videos.isNotEmpty()) {
                    item { SectionHeader("Video") }
                    itemsIndexed(options.videos) { _, option ->
                        val selected = (option.id == AUTO_VIDEO_ID && selectedMedia == null) || option.id == selectedMedia
                        StreamRow(
                            option.label,
                            selected = selected,
                            onClick = { streams.pickVideo(if (option.id == AUTO_VIDEO_ID) null else option.id) },
                        )
                    }
                }
                if (options.audios.isNotEmpty()) {
                    item { SectionHeader("Audio") }
                    itemsIndexed(options.audios) { _, option ->
                        StreamRow(
                            option.label,
                            selected = option.id == selectedAudio,
                            onClick = { streams.pickAudio(option.id, option.language) },
                        )
                    }
                }
                if (options.subtitles.isNotEmpty()) {
                    item { SectionHeader("Subtitles") }
                    item {
                        StreamRow(
                            "Off",
                            selected = effectiveSubtitle == SUBTITLE_OFF_ID,
                            onClick = { streams.pickSubtitle(null) },
                        )
                    }
                    item {
                        StreamRow(
                            "Auto",
                            selected = effectiveSubtitle == SUBTITLE_AUTO_ID,
                            onClick = { streams.pickSubtitle(AUTO_SUBTITLE_OPTION) },
                        )
                    }
                    itemsIndexed(options.subtitles) { _, option ->
                        StreamRow(
                            option.label,
                            selected = effectiveSubtitle == option.id,
                            onClick = { streams.pickSubtitle(option) },
                        )
                    }
                }
            }
        }
    }
}

private fun sleepHeader(minutes: Long?): String =
    if (minutes != null) "Sleep timer (in $minutes min)" else "Sleep timer"

@Composable
private fun SectionHeader(label: String, topPad: Boolean = true) {
    Text(
        label,
        style = ClickarrTextStyles.LabelAllCaps,
        color = ClickarrColors.TextMuted,
        modifier = if (topPad) Modifier.padding(top = 12.dp) else Modifier,
    )
}

@Composable
private fun StreamRow(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        selected = selected,
        onClick = onClick,
        headlineContent = { Text(label, style = ClickarrTextStyles.RowTitle) },
        trailingContent = { if (selected) Text("✓", style = ClickarrTextStyles.RowTitle) },
        modifier = modifier,
    )
}

private val PANEL_WIDTH = 560.dp
private const val SCRIM_ALPHA = 0.85f
