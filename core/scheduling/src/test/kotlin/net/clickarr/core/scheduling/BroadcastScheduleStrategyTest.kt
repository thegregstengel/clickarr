package net.clickarr.core.scheduling

import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import net.clickarr.core.model.AppointmentOverride
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import org.junit.jupiter.api.Test

class BroadcastScheduleStrategyTest {
    private val strategy = BroadcastScheduleStrategy()
    private val provider = ProviderId("plex-1")
    private val channelId = ChannelId("ch-10")
    private val anchor = Instant.parse("2026-01-01T00:00:00Z")

    private fun entry(id: String, title: String, minutes: Int = 30, group: String? = null) =
        LineupEntry(MediaRef(provider, NativeItemId(id)), minutes.minutes, title, group = group)

    private fun snapshot(id: String, entries: List<LineupEntry>): LineupSnapshot =
        Lineups.create(LineupSnapshotId(id), channelId, entries, anchor)

    private fun channel(lineup: LineupSnapshot, schedule: ChannelSchedule? = null) = Channel(
        id = channelId,
        number = 10,
        name = "Cable 10",
        source = ProgrammingSource.Explicit(lineup.entries.map { it.ref }),
        order = OrderingMode.SEQUENTIAL,
        slotRounding = 30.minutes,
        seed = 42L,
        lineup = lineup.id,
        anchor = anchor,
        schedule = schedule,
    )

    @Test
    fun `channel without schedule matches CyclicLineupStrategy identically`() {
        val base = snapshot("base", listOf(entry("1", "Show A"), entry("2", "Show B")))
        val ch = channel(base)
        val cyclic = CyclicLineupStrategy()
        val from = Instant.parse("2026-06-01T12:00:00Z")
        val to = from + 6.hours
        strategy.airingsBetween(ch, base, from, to) shouldBe cyclic.airingsBetween(ch, base, from, to)
    }

    @Test
    fun `daypart blocks switch lineups by local time and tile seamlessly with zero gaps`() {
        val base = snapshot("base", listOf(entry("b1", "Late Base"), entry("b2", "Late Base 2")))
        val kids = snapshot("kids", listOf(entry("k1", "Saturday Cartoons"), entry("k2", "Recess")))
        val prime = snapshot("prime", listOf(entry("p1", "Prime Drama", 60), entry("p2", "Prime Movie", 90)))
        val schedule = ChannelSchedule(
            timeZoneId = "UTC",
            blocks = listOf(
                DaypartBlock(id = "kids", label = "Morning Kids", startMinute = 6 * 60, endMinute = 12 * 60, lineup = kids.id),
                DaypartBlock(id = "prime", label = "Prime Time", startMinute = 20 * 60, endMinute = 23 * 60, lineup = prime.id),
            ),
        )
        val ch = channel(base, schedule)
        val extras = mapOf(kids.id to kids, prime.id to prime)

        val dayStart = Instant.parse("2026-06-15T00:00:00Z")
        val dayEnd = dayStart + 24.hours
        val airings = strategy.airingsBetween(ch, base, dayStart, dayEnd, extras)
        airings.shouldNotBeEmpty()

        // Verify zero gaps and zero overlaps across the entire 24-hour day.
        for (i in 0 until airings.lastIndex) {
            airings[i].end shouldBe airings[i + 1].start
        }
        (airings.first().start <= dayStart) shouldBe true
        (airings.last().end >= dayEnd) shouldBe true

        // 08:15 UTC is inside Morning Kids; 21:00 UTC is inside Prime Time; 03:00 UTC is Base.
        val morning = strategy.airingAt(ch, base, Instant.parse("2026-06-15T08:15:00Z"), extras)!!
        (morning.entry.ref in kids.entries.map { it.ref }) shouldBe true

        val primeTime = strategy.airingAt(ch, base, Instant.parse("2026-06-15T21:00:00Z"), extras)!!
        (primeTime.entry.ref in prime.entries.map { it.ref }) shouldBe true

        val overnight = strategy.airingAt(ch, base, Instant.parse("2026-06-15T03:00:00Z"), extras)!!
        (overnight.entry.ref in base.entries.map { it.ref }) shouldBe true
    }

    @Test
    fun `day-of-week filter restricts daypart blocks to matching days`() {
        val base = snapshot("base", listOf(entry("b1", "Weekday Show")))
        val sat = snapshot("sat", listOf(entry("s1", "Saturday Morning")))
        val schedule = ChannelSchedule(
            timeZoneId = "UTC",
            blocks = listOf(
                DaypartBlock(
                    id = "sat-am",
                    label = "Saturday Morning",
                    days = setOf(DayOfWeek.SATURDAY),
                    startMinute = 7 * 60,
                    endMinute = 11 * 60,
                    lineup = sat.id,
                ),
            ),
        )
        val ch = channel(base, schedule)
        val extras = mapOf(sat.id to sat)

        // 2026-06-13 is Saturday, 2026-06-14 is Sunday.
        val onSat = strategy.airingAt(ch, base, Instant.parse("2026-06-13T08:30:00Z"), extras)!!
        onSat.entry.title shouldBe "Saturday Morning"

        val onSun = strategy.airingAt(ch, base, Instant.parse("2026-06-14T08:30:00Z"), extras)!!
        onSun.entry.title shouldBe "Weekday Show"
    }

    @Test
    fun `appointment overrides preempt base and daypart blocks cleanly`() {
        val base = snapshot("base", listOf(entry("b1", "Regular Show")))
        val movieStart = Instant.parse("2026-06-19T20:00:00Z")
        val movieEnd = Instant.parse("2026-06-19T22:00:00Z")
        val feature = entry("m1", "Friday Night Feature", 110)
        val schedule = ChannelSchedule(
            timeZoneId = "UTC",
            overrides = listOf(AppointmentOverride("fri-movie", "Movie Night", movieStart, movieEnd, feature)),
        )
        val ch = channel(base, schedule)

        val window = strategy.airingsBetween(ch, base, movieStart - 1.hours, movieEnd + 1.hours)
        for (i in 0 until window.lastIndex) {
            window[i].end shouldBe window[i + 1].start
        }
        val during = strategy.airingAt(ch, base, movieStart + 30.minutes)!!
        during.entry shouldBe feature
        during.start shouldBe movieStart
        during.end shouldBe movieEnd
        during.contentEnd shouldBe movieStart + 110.minutes
    }

    @Test
    fun `DST spring-forward and fall-back transitions tile without gaps or overlaps`() {
        val base = snapshot("base", listOf(entry("b1", "Night Owl")))
        val morning = snapshot("am", listOf(entry("m1", "Early Bird")))
        val schedule = ChannelSchedule(
            timeZoneId = "America/New_York",
            blocks = listOf(
                DaypartBlock(id = "early", label = "Early", startMinute = 1 * 60, endMinute = 5 * 60, lineup = morning.id),
            ),
        )
        val ch = channel(base, schedule)
        val extras = mapOf(morning.id to morning)

        // 2026-03-08 (US spring-forward) and 2026-11-01 (US fall-back).
        for (fromStr in listOf("2026-03-08T04:00:00Z", "2026-11-01T04:00:00Z")) {
            val from = Instant.parse(fromStr)
            val to = from + 8.hours
            val airings = strategy.airingsBetween(ch, base, from, to, extras)
            airings.shouldNotBeEmpty()
            for (i in 0 until airings.lastIndex) {
                airings[i].end shouldBe airings[i + 1].start
            }
            // Every sample inside the window agrees with airingAt().
            var probe = from
            while (probe < to) {
                val at = strategy.airingAt(ch, base, probe, extras)
                at shouldNotBe null
                airings.any { it.start <= probe && probe < it.end && it == at } shouldBe true
                probe += 15.minutes
            }
        }
    }

    @Test
    fun `groupFilter daypart works without requiring an extra lineup snapshot`() {
        val base = snapshot(
            "base",
            listOf(
                entry("k1", "Cartoon 1", group = "kids"),
                entry("a1", "Adult Drama 1", group = "drama"),
            ),
        )
        val schedule = ChannelSchedule(
            timeZoneId = "UTC",
            blocks = listOf(
                DaypartBlock(
                    id = "kids-only",
                    label = "Kids",
                    startMinute = 6 * 60,
                    endMinute = 12 * 60,
                    groupFilter = setOf("kids"),
                ),
            ),
        )
        val ch = channel(base, schedule)
        val morning = strategy.airingAt(ch, base, Instant.parse("2026-06-15T09:00:00Z"))!!
        morning.entry.group shouldBe "kids"
    }
}
