package net.clickarr.feature.player

import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Instant
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.playback.core.TuneState
import net.clickarr.playback.core.TuneStatus
import org.junit.jupiter.api.Test

class PlayerTransportTest {
    private val start = Instant.parse("2026-10-09T19:00:00Z")

    @Test
    fun `transport keys pause resume and jump from the current status`() {
        transportEffect(TransportAction.PLAY_PAUSE, TuneStatus.Playing) shouldBe TransportEffect.PAUSE
        transportEffect(TransportAction.PLAY_PAUSE, TuneStatus.Loading) shouldBe TransportEffect.PAUSE
        transportEffect(TransportAction.PLAY_PAUSE, TuneStatus.Paused) shouldBe TransportEffect.RESUME
        transportEffect(TransportAction.PLAY_PAUSE, TuneStatus.Idle) shouldBe TransportEffect.RESUME
        transportEffect(TransportAction.PAUSE, TuneStatus.Playing) shouldBe TransportEffect.PAUSE
        transportEffect(TransportAction.PAUSE, TuneStatus.Paused) shouldBe TransportEffect.NONE
        transportEffect(TransportAction.PLAY, TuneStatus.Paused) shouldBe TransportEffect.RESUME
        transportEffect(TransportAction.PLAY, TuneStatus.Playing) shouldBe TransportEffect.NONE
        transportEffect(TransportAction.JUMP_TO_LIVE, TuneStatus.Paused) shouldBe TransportEffect.JUMP_TO_LIVE
        transportEffect(TransportAction.JUMP_TO_LIVE, TuneStatus.Playing) shouldBe TransportEffect.JUMP_TO_LIVE
    }

    @Test
    fun `behind live label is quiet on the live edge and names the hold`() {
        val live = sample(TuneStatus.Playing)
        behindLiveLabel(live, start + 10.minutes) shouldBe null

        behindLiveLabel(sample(TuneStatus.Paused), start + 12.minutes) shouldBe "Paused"
        behindLiveLabel(sample(TuneStatus.Paused, behindLive = true), start + 12.minutes) shouldBe "Paused \u00B7 Behind live"

        val justBehind = sample(TuneStatus.Playing, behindLive = true, position = 10.minutes)
        behindLiveLabel(justBehind, start + 10.minutes + 30.seconds) shouldBe "Behind live"
        behindLiveLabel(justBehind, start + 12.minutes) shouldBe "Behind live \u00B7 2m"
    }

    @Test
    fun `overlay progress holds the paused or behind live position`() {
        val slot = 30.minutes
        val paused = sample(TuneStatus.Paused, position = 10.minutes)
        overlayProgress(paused, start + 18.minutes) shouldBe fraction(10.minutes, slot)
        overlayPosition(paused, start + 18.minutes) shouldBe 10.minutes

        val behind = sample(TuneStatus.Playing, behindLive = true, position = 10.minutes)
        overlayProgress(behind, start + 18.minutes) shouldBe fraction(10.minutes, slot)

        val onAir = sample(TuneStatus.Playing, position = Duration.ZERO)
        val liveFraction = overlayProgress(onAir, start + 15.minutes)
        liveFraction shouldBeGreaterThan 0.49f
        liveFraction shouldBeLessThan 0.51f
    }

    private fun fraction(position: Duration, slot: Duration): Float =
        position.inWholeMilliseconds.toFloat() / slot.inWholeMilliseconds

    private fun sample(
        status: TuneStatus,
        behindLive: Boolean = false,
        position: Duration = 10.minutes,
    ): TuneState {
        val entry = LineupEntry(MediaRef(ProviderId("p"), NativeItemId("e")), 21.minutes, "Pilot")
        val airing = Airing(ChannelId("10"), entry, start, start + 30.minutes, start + 21.minutes, 0, 0)
        val channel = Channel(
            id = ChannelId("10"),
            number = 10,
            name = "Sitcoms",
            source = ProgrammingSource.Explicit(emptyList()),
            seed = 1,
            lineup = LineupSnapshotId("l"),
            anchor = start,
        )
        return TuneState(channel = channel, airing = airing, status = status, position = position, behindLive = behindLive)
    }
}
