package net.clickarr.playback.core

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import net.clickarr.core.model.ChannelId
import org.junit.jupiter.api.Test

class VideoHostTest {
    @Test
    fun `player route is full screen and the guide inset needs a live session`() {
        videoHostMode(true, false, false, true, true, false) shouldBe VideoHostMode.FULLSCREEN
        videoHostMode(false, true, true, true, true, false) shouldBe VideoHostMode.INSET
        videoHostMode(false, true, true, true, true, true) shouldBe VideoHostMode.HIDDEN
        videoHostMode(false, true, false, true, true, false) shouldBe VideoHostMode.HIDDEN
        videoHostMode(false, false, true, true, true, false) shouldBe VideoHostMode.HIDDEN
        videoHostMode(false, true, true, false, true, false) shouldBe VideoHostMode.HIDDEN
        videoHostMode(false, true, true, true, false, false) shouldBe VideoHostMode.HIDDEN
    }

    @Test
    fun `nav pause resumes only a nav pause and retune waits until the host has attached`() {
        navPlaybackAction(VideoHostMode.HIDDEN, TuneStatus.Playing, true, false, true) shouldBe NavPlayback.PAUSE
        navPlaybackAction(VideoHostMode.HIDDEN, TuneStatus.Loading, true, false, true) shouldBe NavPlayback.PAUSE
        navPlaybackAction(VideoHostMode.HIDDEN, TuneStatus.Filler, true, false, true) shouldBe NavPlayback.PAUSE
        navPlaybackAction(VideoHostMode.HIDDEN, TuneStatus.Paused, true, false, true) shouldBe NavPlayback.NONE
        navPlaybackAction(VideoHostMode.INSET, TuneStatus.Paused, true, true, true) shouldBe NavPlayback.RESUME
        navPlaybackAction(VideoHostMode.FULLSCREEN, TuneStatus.Paused, true, false, true) shouldBe NavPlayback.NONE
        navPlaybackAction(VideoHostMode.INSET, TuneStatus.Idle, true, false, false) shouldBe NavPlayback.NONE
        navPlaybackAction(VideoHostMode.INSET, TuneStatus.Idle, true, true, true) shouldBe NavPlayback.RETUNE
        navPlaybackAction(VideoHostMode.INSET, TuneStatus.Idle, false, true, true) shouldBe NavPlayback.NONE
        navPlaybackAction(VideoHostMode.FULLSCREEN, TuneStatus.Playing, true, false, true) shouldBe NavPlayback.NONE
    }

    @Test
    fun `same channel expands without a tune unless the session is idle or unavailable`() {
        val channel = ChannelId("news")
        val other = ChannelId("movies")
        shouldTuneChannel(channel, other, TuneStatus.Playing) shouldBe true
        shouldTuneChannel(null, channel, TuneStatus.Idle) shouldBe true
        shouldTuneChannel(channel, channel, TuneStatus.Playing) shouldBe false
        shouldTuneChannel(channel, channel, TuneStatus.Paused) shouldBe false
        shouldTuneChannel(channel, channel, TuneStatus.Loading) shouldBe false
        shouldTuneChannel(channel, channel, TuneStatus.Filler) shouldBe false
        shouldTuneChannel(channel, channel, TuneStatus.Idle) shouldBe true
        shouldTuneChannel(channel, channel, TuneStatus.Unavailable("gone")) shouldBe true
    }

    @Test
    fun `inset badge and status line name the picture in the well`() {
        insetBadge(TuneStatus.Playing, behindLive = false, channelNumber = 12) shouldBe "LIVE · Ch 12"
        insetBadge(TuneStatus.Paused, behindLive = true, channelNumber = 4) shouldBe "PAUSED · Ch 4"
        insetBadge(TuneStatus.Playing, behindLive = true, channelNumber = 7) shouldBe "BEHIND · Ch 7"
        insetStatusLine(TuneStatus.Filler) shouldBe "Up next..."
        insetStatusLine(TuneStatus.Loading) shouldBe "Loading..."
        insetStatusLine(TuneStatus.Unavailable("offline")) shouldBe "Unavailable"
        insetStatusLine(TuneStatus.Playing).shouldBeNull()
        insetStatusLine(TuneStatus.Paused).shouldBeNull()
    }
}
