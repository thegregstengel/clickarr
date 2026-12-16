package net.clickarr.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import net.clickarr.core.common.AppTime
import net.clickarr.data.AudioPrefs
import net.clickarr.data.DevicePrefs
import net.clickarr.ui.design.ClickarrColors
import net.clickarr.ui.design.ClickarrTextStyles

/** Settings, Playback: what this TV decodes, and how watching behaves (between programs, captions, sleep). */
@Composable
internal fun PlaybackPane(vm: PlaybackSettingsViewModel = hiltViewModel()) {
    val p = vm.profile
    PaneLabel("Direct play profile")
    PaneCaption("Up to ${p.maxWidth}×${p.maxHeight}, video ${p.videoCodecs.joinToString()}, audio ${p.audioCodecs.joinToString()}.")
    PaneCaption("Probed from this TV's decoders and display at startup. Anything outside it is transcoded by the server.")
    val between by vm.betweenPrograms.collectAsState()
    PaneLabel("Between programs")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Coming up next", selected = between == DevicePrefs.BETWEEN_PROMO) { vm.setBetweenPrograms(DevicePrefs.BETWEEN_PROMO) }
        PaneChip("Countdown", selected = between == DevicePrefs.BETWEEN_COUNTDOWN) { vm.setBetweenPrograms(DevicePrefs.BETWEEN_COUNTDOWN) }
    }
    PaneCaption(
        "On channels with 15, 30, or 60-minute slots, the gap before the next program shows its backdrop, time, and " +
            "synopsis with the show's theme music, all from what your server already has. Or a plain countdown.",
    )
    BroadcastIdentityBlock(vm)
    val captions by vm.captions.collectAsState()
    PaneLabel("Captions")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Off", selected = !captions) { vm.setCaptions(false) }
        PaneChip("On", selected = captions) { vm.setCaptions(true) }
    }
    PaneCaption(
        "Shows the program's subtitles in this TV's language when it has them. Hold OK while watching to switch. " +
            "Clickarr draws them in its own clean style; captions burned in by a server transcode keep the server's look.",
    )
    val audio by vm.preferredAudio.collectAsState()
    PaneLabel("Preferred audio")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Device language", selected = audio == AudioPrefs.AUDIO_DEVICE) {
            vm.setPreferredAudio(AudioPrefs.AUDIO_DEVICE)
        }
        PaneChip("Original", selected = audio == AudioPrefs.AUDIO_ORIGINAL) {
            vm.setPreferredAudio(AudioPrefs.AUDIO_ORIGINAL)
        }
        PaneChip("English", selected = audio == "eng") { vm.setPreferredAudio("eng") }
    }
    PaneCaption(
        "Default audio track when a programme has more than one. The in-player Audio & video panel can pick a " +
            "track for the current programme; that language is remembered for the next tune on this TV.",
    )
    val frameRate by vm.frameRateMatch.collectAsState()
    PaneLabel("Match frame rate")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Off", selected = frameRate == DevicePrefs.FRAME_RATE_OFF) {
            vm.setFrameRateMatch(DevicePrefs.FRAME_RATE_OFF)
        }
        PaneChip("Seamless", selected = frameRate == DevicePrefs.FRAME_RATE_SEAMLESS) {
            vm.setFrameRateMatch(DevicePrefs.FRAME_RATE_SEAMLESS)
        }
        PaneChip("Always", selected = frameRate == DevicePrefs.FRAME_RATE_ALWAYS) {
            vm.setFrameRateMatch(DevicePrefs.FRAME_RATE_ALWAYS)
        }
    }
    PaneCaption(
        when (frameRate) {
            DevicePrefs.FRAME_RATE_SEAMLESS ->
                "Matches the video frame rate only when this TV supports seamless switching without a blank screen."
            DevicePrefs.FRAME_RATE_ALWAYS ->
                "Switches the TV refresh rate to match movies and shows. Expect a brief blank screen when changing channels."
            else -> "Keeps the TV at its current refresh rate so channel changes stay fast."
        },
    )
    SleepBlock(vm)
}

/** Settings, Plex or Jellyfin: whether, and how much, the server hears about what plays on this TV. */
@Composable
internal fun WatchReportingBlock(server: String, vm: PlaybackSettingsViewModel = hiltViewModel()) {
    val watch by vm.watchReporting.collectAsState()
    PaneLabel("Tell $server what you watched")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Off", selected = watch == DevicePrefs.WATCH_OFF) { vm.setWatchReporting(DevicePrefs.WATCH_OFF) }
        PaneChip("Mark watched", selected = watch == DevicePrefs.WATCH_WATCHED) { vm.setWatchReporting(DevicePrefs.WATCH_WATCHED) }
        PaneChip("Progress too", selected = watch == DevicePrefs.WATCH_PROGRESS) { vm.setWatchReporting(DevicePrefs.WATCH_PROGRESS) }
    }
    PaneCaption(
        when (watch) {
            DevicePrefs.WATCH_OFF -> "$server never hears about what plays here."
            DevicePrefs.WATCH_PROGRESS ->
                "Episodes you sit through are marked watched, and the running position is sent too, so they appear in Continue Watching."
            else -> "An episode is marked watched once this TV has played most of it in one sitting. Tuning in for the last five minutes " +
                "does not count, and nothing lands in Continue Watching."
        },
    )
}

@Composable
private fun BroadcastIdentityBlock(vm: PlaybackSettingsViewModel) {
    val watermark by vm.watermarkMode.collectAsState()
    PaneLabel("Station bug watermark")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Fade", selected = watermark == DevicePrefs.WATERMARK_FADE) {
            vm.setWatermarkMode(DevicePrefs.WATERMARK_FADE)
        }
        PaneChip("Always", selected = watermark == DevicePrefs.WATERMARK_ALWAYS) {
            vm.setWatermarkMode(DevicePrefs.WATERMARK_ALWAYS)
        }
        PaneChip("Off", selected = watermark == DevicePrefs.WATERMARK_OFF) {
            vm.setWatermarkMode(DevicePrefs.WATERMARK_OFF)
        }
    }
    PaneCaption(
        when (watermark) {
            DevicePrefs.WATERMARK_ALWAYS ->
                "Keeps a translucent network badge and channel number in the bottom-right corner while watching."
            DevicePrefs.WATERMARK_OFF -> "Never shows a corner station watermark over video."
            else -> "Shows the station bug for 12 seconds after tuning or when a new program begins, then fades out."
        },
    )
    val chyrons by vm.mtvChyrons.collectAsState()
    PaneLabel("Broadcast lower-third chyrons")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("On", selected = chyrons) { vm.setMtvChyrons(true) }
        PaneChip("Off", selected = !chyrons) { vm.setMtvChyrons(false) }
    }
    PaneCaption(
        "Slides an MTV-style lower-third title card into the bottom-left during the first and last 10 seconds of a program.",
    )
    val trailers by vm.fillerTrailers.collectAsState()
    PaneLabel("Play trailers between programs")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("On", selected = trailers) { vm.setFillerTrailers(true) }
        PaneChip("Off", selected = !trailers) { vm.setFillerTrailers(false) }
    }
    PaneCaption(
        "Plays trailers from your server during gaps between padded programs before showing the Coming up next card.",
    )
}

/** Sleep timer and "Are you still watching?". Five timer chips do not fit one row at every UI size, so they wrap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepBlock(vm: PlaybackSettingsViewModel) {
    val sleepAt by vm.sleepAt.collectAsState()
    PaneLabel("Sleep timer")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Off", selected = sleepAt == null) { vm.setSleepIn(null) }
        SLEEP_CHOICES.forEach { (label, minutes) -> PaneChip(label, selected = false) { vm.setSleepIn(minutes) } }
    }
    PaneCaption(
        sleepAt?.let {
            "Playback stops at ${AppTime.timeOfDay(it)}. Clickarr shows a bouncing logo screensaver; press any button to tune back in."
        } ?: "Stop playing after a while, for falling asleep in front of the TV.",
    )
    val hours by vm.stillWatchingHours.collectAsState()
    PaneLabel("Are you still watching?")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaneChip("Never", selected = hours == 0) { vm.setStillWatchingHours(0) }
        listOf(2, 3, 4).forEach { h -> PaneChip("After $h hours", selected = hours == h) { vm.setStillWatchingHours(h) } }
    }
    PaneCaption(
        "After that long without a button press, Clickarr asks. With no answer in a minute it stops, so a channel left " +
            "on overnight does not stream all night or mark episodes watched.",
    )
}

private val SLEEP_CHOICES = listOf("30 min" to 30, "1 hour" to 60, "90 min" to 90, "2 hours" to 120)

@Composable
private fun PaneCaption(text: String) = Text(text, style = ClickarrTextStyles.Secondary, color = ClickarrColors.TextSecondary)

@Composable
private fun PaneLabel(text: String) = Text(text, style = ClickarrTextStyles.LabelAllCaps, color = ClickarrColors.TextMuted)

@Composable
private fun PaneChip(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        selected = selected,
        onClick = onClick,
        headlineContent = { Text(label, style = ClickarrTextStyles.Caption) },
        modifier = Modifier.widthIn(min = 140.dp, max = 260.dp),
    )
}
