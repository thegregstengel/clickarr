package net.clickarr.playback.core

import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Instant
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Clock
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.scheduling.BroadcastScheduleStrategy
import net.clickarr.core.scheduling.CyclicLineupStrategy
import net.clickarr.core.scheduling.Lineups
import net.clickarr.provider.api.DeviceProfile
import net.clickarr.provider.api.PlaybackSource
import net.clickarr.provider.testing.FakeMediaProvider
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TuneControllerTest {
    private val anchor = Instant.parse("2026-10-09T19:00:00Z")
    // TuneController waits 300 ms; advanceTimeBy(301) runs that task, so loads happen at +300 ms exactly.
    private val debounce = 300.milliseconds
    private val provider = FakeMediaProvider()

    // Four sitcom episodes from the fake library, 30-minute slots, sequential.
    private val entries = provider.library.episodes.take(4).map { LineupEntry(it.ref, it.runtime, it.title) }
    private val lineup = Lineups.create(LineupSnapshotId("l"), ChannelId("10"), entries, anchor)
    private val channel = Channel(
        id = ChannelId("10"), number = 10, name = "Sitcoms", source = ProgrammingSource.Explicit(emptyList()),
        order = OrderingMode.SEQUENTIAL, slotRounding = 30.minutes, seed = 1, lineup = lineup.id, anchor = anchor,
    )

    private class Harness(scope: TestScope, provider: FakeMediaProvider, lineup: net.clickarr.core.model.LineupSnapshot, start: Instant) {
        val engine = FakePlayerEngine { scope.testScheduler.currentTime }
        val clock = Clock { Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + scope.testScheduler.currentTime) }
        val controller = TuneController(
            strategy = CyclicLineupStrategy(),
            lineups = { if (it == lineup.id) lineup else null },
            providers = { provider },
            profile = DeviceProfile.Conservative,
            engine = engine,
            clock = clock,
            scope = scope.backgroundScope,
        )
    }

    @Test
    fun `tuning at 7-17 loads the first episode 17 minutes in and reports the slot position`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 17.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.loads.size shouldBe 1
        h.engine.loads.single().startAt shouldBe 17.minutes + debounce
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[0].title
        h.controller.state.value.next.shouldNotBeNull().entry.title shouldBe entries[1].title
        h.controller.state.value.status shouldBe TuneStatus.Loading
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Playing
        // The clock itself sits at +301 ms after advanceTimeBy(301).
        h.controller.state.value.slotPosition(h.clock.now()) shouldBe 17.minutes + 301.milliseconds
    }

    @Test
    fun `rapid channel surfing only loads the channel the user settled on`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 1.minutes)
        val other = channel.copy(id = ChannelId("11"), number = 11)
        h.controller.tune(channel)
        advanceTimeBy(100)
        h.controller.tune(other)
        advanceTimeBy(100)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.loads.size shouldBe 1
        h.controller.state.value.channel?.number shouldBe 10
    }

    @Test
    fun `at the slot boundary the controller advances to the next program at offset zero`() = runTest {
        // Episode 0 runs 21 minutes in a 30-minute slot; tune in at 7:20 so content is still playing.
        val h = Harness(this, provider, lineup, anchor + 20.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        h.engine.loads.size shouldBe 1
        advanceTimeBy(10.minutes.inWholeMilliseconds)
        runCurrent()
        h.engine.loads.size shouldBe 2
        h.engine.loads[1].startAt shouldBe 0.seconds
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[1].title
    }

    @Test
    fun `a file that ends early shows filler until the slot ends, then advances`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 20.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.engine.emit(PlayerEvent.Ended)
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Filler
        advanceTimeBy(10.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[1].title
        h.controller.state.value.status shouldBe TuneStatus.Loading
    }

    @Test
    fun `tuning into the filler part of a slot does not load anything`() = runTest {
        // Episode 0 is 21 minutes in a 30-minute slot; at 7:25 we are in filler.
        val h = Harness(this, provider, lineup, anchor + 25.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.loads.size shouldBe 0
        h.controller.state.value.status shouldBe TuneStatus.Filler
    }

    @Test
    fun `drift beyond tolerance is corrected by a seek`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 5.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        advanceTimeBy(10.seconds.inWholeMilliseconds)
        runCurrent()
        h.engine.seeks.size shouldBe 0 // in sync: no correction
        h.engine.stall(10.seconds)
        advanceTimeBy(10.seconds.inWholeMilliseconds)
        runCurrent()
        h.engine.seeks.size shouldBe 1
        h.engine.seeks.single() shouldBe 5.minutes + 20.seconds + debounce
    }

    @Test
    fun `unavailable items show a reason and still advance at the boundary`() = runTest {
        val failing = FakeMediaProvider(failWith = ClickarrError.Unauthorized("Sign in again"))
        val h = Harness(this, failing, lineup, anchor + 20.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.controller.state.value.status.shouldBeInstanceOf<TuneStatus.Unavailable>().reason shouldBe "Sign in again"
        advanceTimeBy(11.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[1].title
    }

    @Test
    fun `resume after pause continues from the paused position and marks behind live`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 2.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.pause()
        val held = h.controller.state.value.position
        h.controller.state.value.status shouldBe TuneStatus.Paused
        h.controller.state.value.behindLive shouldBe false
        h.engine.isPlaying shouldBe false
        h.engine.position() shouldBe held
        h.engine.loads.size shouldBe 1
        advanceTimeBy(3.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Paused
        h.controller.state.value.behindLive shouldBe true
        h.controller.state.value.position shouldBe held
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[0].title
        h.engine.seeks.size shouldBe 0
        h.controller.resume()
        runCurrent()
        h.engine.loads.size shouldBe 1
        h.engine.seeks.size shouldBe 0
        h.engine.isPlaying shouldBe true
        h.engine.position() shouldBe held
        h.controller.state.value.status shouldBe TuneStatus.Playing
        h.controller.state.value.behindLive shouldBe true
        h.controller.state.value.position shouldBe held
    }

    @Test
    fun `jump to live after pause or behind-live resume re-syncs to the live offset`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 2.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.pause()
        advanceTimeBy(3.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.state.value.behindLive shouldBe true
        h.controller.jumpToLive()
        runCurrent()
        h.engine.loads.size shouldBe 2
        h.controller.state.value.behindLive shouldBe false
        val live = h.controller.state.value.airing.shouldNotBeNull()
        live.entry.title shouldBe entries[0].title
        h.engine.loads.last().startAt shouldBe h.clock.now() - live.start

        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.pause()
        advanceTimeBy(1.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.resume()
        runCurrent()
        h.controller.state.value.behindLive shouldBe true
        h.engine.loads.size shouldBe 2
        advanceTimeBy(30.seconds.inWholeMilliseconds)
        runCurrent()
        h.controller.jumpToLive()
        runCurrent()
        h.engine.loads.size shouldBe 3
        h.controller.state.value.behindLive shouldBe false
        val again = h.controller.state.value.airing.shouldNotBeNull()
        h.engine.loads.last().startAt shouldBe h.clock.now() - again.start
    }

    @Test
    fun `drift correction is skipped while playing behind live`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 5.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.pause()
        advanceTimeBy(1.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.resume()
        runCurrent()
        h.controller.state.value.behindLive shouldBe true
        h.engine.stall(10.seconds)
        advanceTimeBy(10.seconds.inWholeMilliseconds)
        runCurrent()
        h.engine.seeks.size shouldBe 0
        h.engine.loads.size shouldBe 1
    }

    @Test
    fun `paused or behind-live program is not cut off at original slot end and tunes live when it finishes`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 20.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.pause()
        h.engine.emit(PlayerEvent.Ended)
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Paused
        advanceTimeBy(12.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Paused
        h.controller.state.value.behindLive shouldBe true
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[0].title
        h.engine.loads.size shouldBe 1

        h.controller.resume()
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Playing
        h.controller.state.value.behindLive shouldBe true
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[0].title

        h.engine.emit(PlayerEvent.Ended)
        runCurrent()
        h.controller.state.value.behindLive shouldBe false
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[1].title
    }

    @Test
    fun `channel change while behind live tunes the new channel live`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 4.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.pause()
        advanceTimeBy(2.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.resume()
        runCurrent()
        h.controller.state.value.behindLive shouldBe true
        val other = channel.copy(id = ChannelId("11"), number = 11, name = "Other")
        h.controller.tune(other)
        h.controller.state.value.behindLive shouldBe false
        h.controller.state.value.channel?.number shouldBe 11
        advanceTimeBy(301)
        runCurrent()
        h.engine.loads.size shouldBe 2
        h.controller.state.value.behindLive shouldBe false
        h.controller.state.value.channel?.number shouldBe 11
        val airing = h.controller.state.value.airing.shouldNotBeNull()
        // advanceTimeBy(301) runs the 300 ms debounce, then leaves the clock 1 ms later.
        h.engine.loads.last().startAt shouldBe h.clock.now() - airing.start - 1.milliseconds
    }

    @Test
    fun `recoverable stream error while playing behind live past original content end reconnects at live`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 2.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.pause()
        advanceTimeBy(1.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.resume()
        runCurrent()
        h.controller.state.value.behindLive shouldBe true
        advanceTimeBy(30.minutes.inWholeMilliseconds)
        runCurrent()
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[0].title
        h.controller.state.value.status shouldBe TuneStatus.Playing
        h.engine.loads.size shouldBe 1
        h.engine.emit(PlayerEvent.Error("ERROR_CODE_IO_BAD_HTTP_STATUS", recoverable = true))
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Loading
        advanceTimeBy(2.seconds.inWholeMilliseconds + 1)
        runCurrent()
        h.engine.loads.size shouldBe 2
        h.controller.state.value.behindLive shouldBe false
        val airing = h.controller.state.value.airing.shouldNotBeNull()
        airing.entry.title shouldBe entries[1].title
        // advanceTimeBy(2s + 1ms) runs the 2 s reconnect delay, then leaves the clock 1 ms later.
        h.engine.loads.last().startAt shouldBe h.clock.now() - airing.start - 1.milliseconds
    }

    @Test
    fun `ending playback releases the provider session`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 1.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.loads.single().shouldBeInstanceOf<PlaybackSource.DirectPlay>()
        h.controller.stop()
        runCurrent()
        h.engine.stops shouldBe 1
        h.controller.state.value.status shouldBe TuneStatus.Idle
    }

    @Test
    fun `a stream that drops mid-programme is picked up again at the live position`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 10.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        advanceTimeBy(5.minutes.inWholeMilliseconds)
        h.engine.emit(PlayerEvent.Error("ERROR_CODE_IO_BAD_HTTP_STATUS", recoverable = true))
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Loading
        advanceTimeBy(2.seconds.inWholeMilliseconds + 1)
        runCurrent()
        h.engine.loads.size shouldBe 2
        h.engine.loads.last().startAt shouldBe 15.minutes + 2.seconds + 301.milliseconds
        h.controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[0].title
    }

    @Test
    fun `an error that is not worth retrying shows the unavailable card`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 10.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.Error("ERROR_CODE_DECODING_FAILED"))
        runCurrent()
        h.controller.state.value.status.shouldBeInstanceOf<TuneStatus.Unavailable>()
        advanceTimeBy(10.seconds.inWholeMilliseconds)
        h.engine.loads.size shouldBe 1
    }

    @Test
    fun `a stream that keeps dropping gives up after four reconnects`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 10.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        repeat(4) {
            h.engine.emit(PlayerEvent.Error("ERROR_CODE_IO_BAD_HTTP_STATUS", recoverable = true))
            advanceTimeBy(10.seconds.inWholeMilliseconds)
            runCurrent()
        }
        h.engine.loads.size shouldBe 5
        h.engine.emit(PlayerEvent.Error("ERROR_CODE_IO_BAD_HTTP_STATUS", recoverable = true))
        runCurrent()
        h.controller.state.value.status.shouldBeInstanceOf<TuneStatus.Unavailable>()
    }

    @Test
    fun `a successful first frame after reconnect resets the reconnect budget`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 10.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        repeat(4) {
            h.engine.emit(PlayerEvent.Error("ERROR_CODE_IO_BAD_HTTP_STATUS", recoverable = true))
            advanceTimeBy(10.seconds.inWholeMilliseconds)
            runCurrent()
        }
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.engine.emit(PlayerEvent.Error("ERROR_CODE_IO_BAD_HTTP_STATUS", recoverable = true))
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Loading
    }

    @Test
    fun `pausing during tune debounce keeps the incoming session paused`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 5.minutes)
        h.controller.tune(channel)
        advanceTimeBy(100)
        h.controller.pause()
        advanceTimeBy(300)
        runCurrent()
        h.engine.loads.size shouldBe 1
        h.engine.isPlaying shouldBe false
        h.controller.state.value.status shouldBe TuneStatus.Paused
        h.controller.resume()
        runCurrent()
        h.engine.isPlaying shouldBe true
        h.controller.state.value.status shouldBe TuneStatus.Playing
    }

    @Test
    fun `a promoted lineup cutover takes effect at the next program boundary`() = runTest {
        val nextEntries = provider.library.episodes.drop(2).take(2).map { LineupEntry(it.ref, it.runtime, it.title) }
        val nextLineup = Lineups.create(LineupSnapshotId("l-next"), ChannelId("10"), nextEntries, anchor + 30.minutes)
        var currentChannel = channel
        val engine = FakePlayerEngine { testScheduler.currentTime }
        val start = anchor + 20.minutes
        val clock = Clock { Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + testScheduler.currentTime) }
        val controller = TuneController(
            strategy = CyclicLineupStrategy(),
            lineups = { id ->
                when (id) {
                    lineup.id -> lineup
                    nextLineup.id -> nextLineup
                    else -> null
                }
            },
            providers = { provider },
            profile = DeviceProfile.Conservative,
            engine = engine,
            clock = clock,
            scope = backgroundScope,
            requests = TuneRequests(latestChannel = { currentChannel }),
        )
        controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[0].title

        // Simulate pending lineup promotion before the slot ends.
        currentChannel = channel.copy(lineup = nextLineup.id, anchor = anchor + 30.minutes)
        advanceTimeBy(10.minutes.inWholeMilliseconds)
        runCurrent()
        controller.state.value.airing.shouldNotBeNull().entry.title shouldBe nextEntries[0].title
        controller.state.value.channel?.lineup shouldBe nextLineup.id
    }

    @Test
    fun `tune state exposes stream delivery and clears it on stop`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 5.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.controller.state.value.delivery shouldBe net.clickarr.provider.api.StreamDelivery.DIRECT_PLAY

        h.controller.stop()
        h.controller.state.value.delivery shouldBe null
    }

    @Test
    fun `stale tagged events from an earlier load are ignored`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 5.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        // FakePlayerEngine has currentLoadId = 0; a stale event tagged with loadId = 99 must be ignored.
        h.engine.emit(PlayerEvent.Tagged(99L, PlayerEvent.FirstFrame))
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Loading

        h.engine.emit(PlayerEvent.Tagged(0L, PlayerEvent.FirstFrame))
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Playing
    }

    @Test
    fun `direct play decode error automatically falls back to transcode once`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 5.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.loads.size shouldBe 1
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()
        h.controller.state.value.status shouldBe TuneStatus.Playing

        h.engine.emit(PlayerEvent.Error("ERROR_CODE_DECODING_FAILED", recoverable = false, fallbackToTranscode = true))
        runCurrent()
        h.engine.loads.size shouldBe 2
        h.controller.state.value.status shouldBe TuneStatus.Loading

        // A second decode error on the same airing gives up instead of looping.
        h.engine.emit(PlayerEvent.Error("ERROR_CODE_DECODING_FAILED", recoverable = false, fallbackToTranscode = true))
        runCurrent()
        h.controller.state.value.status.shouldBeInstanceOf<TuneStatus.Unavailable>()
    }

    @Test
    fun `startOver and seekRelative move direct play and mark behind live`() = runTest {
        val h = Harness(this, provider, lineup, anchor + 5.minutes)
        h.controller.tune(channel)
        advanceTimeBy(301)
        runCurrent()
        h.engine.emit(PlayerEvent.FirstFrame)
        runCurrent()

        h.controller.seekRelative((-10).seconds) shouldBe true
        (h.controller.state.value.position < 5.minutes) shouldBe true
        h.controller.state.value.behindLive shouldBe true

        h.controller.startOver()
        h.controller.state.value.position shouldBe kotlin.time.Duration.ZERO
        h.controller.state.value.behindLive shouldBe true
        h.engine.position() shouldBe kotlin.time.Duration.ZERO
    }

    @Test
    fun `daypart block plays extra lineup during block and transitions back to base lineup at block end`() = runTest {
        val baseLineup = Lineups.create(LineupSnapshotId("l-base"), ChannelId("10"), entries.take(2), anchor)
        val blockLineup = Lineups.create(LineupSnapshotId("l-block"), ChannelId("10"), entries.drop(2), anchor)
        // anchor is 19:00 UTC (minute 1140); block covers 19:00..19:30 UTC (1140..1170).
        val scheduledChannel = channel.copy(
            lineup = baseLineup.id,
            schedule = ChannelSchedule(
                timeZoneId = "UTC",
                blocks = listOf(
                    DaypartBlock(
                        id = "prime",
                        label = "Prime Time",
                        startMinute = 1140,
                        endMinute = 1170,
                        lineup = blockLineup.id,
                        order = OrderingMode.SEQUENTIAL,
                    ),
                ),
            ),
        )
        val engine = FakePlayerEngine { testScheduler.currentTime }
        val start = anchor + 20.minutes
        val clock = Clock { Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + testScheduler.currentTime) }
        val controller = TuneController(
            strategy = BroadcastScheduleStrategy(),
            lineups = { id -> if (id == baseLineup.id) baseLineup else null },
            providers = { provider },
            profile = DeviceProfile.Conservative,
            engine = engine,
            clock = clock,
            scope = backgroundScope,
            extraLineupsFor = { mapOf(blockLineup.id to blockLineup) },
        )

        controller.tune(scheduledChannel)
        advanceTimeBy(301)
        runCurrent()
        controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[2].title
        controller.state.value.next.shouldNotBeNull().entry.title shouldBe entries[1].title

        // Cross the 19:30 UTC block end boundary; controller advances to the base lineup slot.
        advanceTimeBy(10.minutes.inWholeMilliseconds)
        runCurrent()
        controller.state.value.airing.shouldNotBeNull().entry.title shouldBe entries[1].title
    }
}
