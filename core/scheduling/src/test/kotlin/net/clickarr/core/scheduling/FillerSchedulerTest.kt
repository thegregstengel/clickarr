package net.clickarr.core.scheduling

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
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
import org.junit.jupiter.api.Test

class FillerSchedulerTest {
    private val provider = ProviderId("plex-1")
    private val channelId = ChannelId("ch-5")
    private val anchor = Instant.parse("2026-01-01T00:00:00Z")

    private fun clip(id: String, secs: Int) =
        LineupEntry(MediaRef(provider, NativeItemId(id)), secs.seconds, "Clip $id")

    private fun channel() = Channel(
        id = channelId,
        number = 5,
        name = "Movies",
        source = ProgrammingSource.Explicit(emptyList()),
        seed = 99L,
        lineup = LineupSnapshotId("l1"),
        anchor = anchor,
    )

    private fun airing(gapSeconds: Int): Airing {
        val start = Instant.parse("2026-06-15T20:00:00Z")
        val contentEnd = start + 22.minutes
        return Airing(
            channelId = channelId,
            entry = LineupEntry(MediaRef(provider, NativeItemId("ep-1")), 22.minutes, "Episode"),
            start = start,
            contentEnd = contentEnd,
            end = contentEnd + gapSeconds.seconds,
            cycle = 3L,
            indexInCycle = 1,
        )
    }

    @Test
    fun `fills gap deterministically without overflowing airing end`() {
        val ch = channel()
        val air = airing(gapSeconds = 180)
        val pool = listOf(clip("t1", 90), clip("t2", 60), clip("b1", 20), clip("b2", 15))

        val first = FillerScheduler.fillGap(ch, air, pool)
        val second = FillerScheduler.fillGap(ch, air, pool)

        first shouldBe second
        first.shouldNotBeEmpty()
        first.first().start shouldBe air.contentEnd
        (first.last().end <= air.end) shouldBe true
        for (i in 0 until first.lastIndex) {
            first[i].end shouldBe first[i + 1].start
        }
        // Avoids repeating clips when distinct clips fit.
        first.map { it.entry.ref }.distinct().size shouldBe first.size

        // activeAt locates the right slot.
        FillerScheduler.activeAt(first, first.first().start + 1.seconds) shouldBe first.first()
        FillerScheduler.activeAt(first, air.end) shouldBe null
    }

    @Test
    fun `returns empty when gap is smaller than minGap or no clip fits`() {
        val ch = channel()
        FillerScheduler.fillGap(ch, airing(gapSeconds = 3), listOf(clip("b1", 10))).shouldBeEmpty()
        FillerScheduler.fillGap(ch, airing(gapSeconds = 30), listOf(clip("long", 120))).shouldBeEmpty()
        FillerScheduler.fillGap(ch, airing(gapSeconds = 120), emptyList()).shouldBeEmpty()
    }
}
