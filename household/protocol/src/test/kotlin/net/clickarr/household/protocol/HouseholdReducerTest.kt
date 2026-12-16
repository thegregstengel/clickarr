package net.clickarr.household.protocol

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.Instant
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.FillerConfig
import net.clickarr.core.model.FillerMode
import net.clickarr.core.model.DeviceId
import net.clickarr.core.model.Holiday
import net.clickarr.core.model.Household
import net.clickarr.core.model.HouseholdDevice
import net.clickarr.core.model.HouseholdId
import net.clickarr.core.model.HouseholdState
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.scheduling.Lineups
import org.junit.jupiter.api.Test

class HouseholdReducerTest {
    private val now = Instant.parse("2026-10-09T19:00:00Z")
    private val reducer = HouseholdReducer()
    private val coordinator = DeviceId("living-room")

    private fun lineup(channel: ChannelId, id: String = "l-${channel.value}") = Lineups.create(
        LineupSnapshotId(id), channel,
        listOf(LineupEntry(MediaRef(ProviderId("plex"), NativeItemId("1")), 22.minutes, "The Office")),
        now,
    )

    private fun channel(id: String, number: Int, lineupId: String = "l-$id", holiday: Holiday? = null) = Channel(
        id = ChannelId(id), number = number, name = id, source = ProgrammingSource.Explicit(emptyList()),
        seed = 1, holiday = holiday, lineup = LineupSnapshotId(lineupId), anchor = now,
    )

    private val empty = HouseholdState(
        revision = 0, schedulerVersion = 1,
        household = Household(HouseholdId("h"), "Home", coordinator, now),
        devices = listOf(HouseholdDevice(coordinator, "Living Room", now)),
        servers = emptyList(), channels = emptyList(), lineups = emptyList(), favorites = emptySet(),
    )

    private fun HouseholdState.apply(c: Command, at: Instant = now): HouseholdState =
        (reducer.apply(this, c, at) as Outcome.Success).value

    @Test
    fun `creating a channel bumps the revision and stores the lineup`() {
        val s = empty.apply(Command.CreateChannel(channel("a", 10), lineup(ChannelId("a"))))
        s.revision shouldBe 1
        s.channels.map { it.number } shouldContainExactly listOf(10)
        s.lineups.map { it.id.value } shouldContainExactly listOf("l-a")
    }

    @Test
    fun `duplicate channel numbers and ids are rejected without changing state`() {
        val s = empty.apply(Command.CreateChannel(channel("a", 10), lineup(ChannelId("a"))))
        val dupNumber = reducer.apply(s, Command.CreateChannel(channel("b", 10), lineup(ChannelId("b"))), now)
        dupNumber.shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.Invalid>()
        val dupId = reducer.apply(s, Command.CreateChannel(channel("a", 11, "l-a2"), lineup(ChannelId("a"), "l-a2")), now)
        dupId.shouldBeInstanceOf<Outcome.Failure>()
    }

    @Test
    fun `deleting a channel removes it, its favorite flag, and its orphaned lineup`() {
        val s = empty.apply(Command.CreateChannel(channel("a", 10), lineup(ChannelId("a"))))
            .apply(Command.SetFavorite(ChannelId("a"), true))
        s.favorites shouldBe setOf(ChannelId("a"))
        val after = s.apply(Command.DeleteChannel(ChannelId("a")))
        after.channels shouldBe emptyList()
        after.favorites shouldBe emptySet()
        after.lineups shouldBe emptyList()
        after.revision shouldBe 3
    }

    @Test
    fun `a pending lineup is promoted once its cut-over time passes`() {
        val s = empty.apply(Command.CreateChannel(channel("a", 10), lineup(ChannelId("a"))))
        val newLineup = lineup(ChannelId("a"), "l-a-new")
        val cutover = now + 30.minutes
        val updated = s.channels.single().copy(pendingLineup = newLineup.id, pendingAt = cutover)
        val queued = s.apply(Command.UpdateChannel(updated, newLineup))
        queued.channels.single().lineup.value shouldBe "l-a"
        queued.lineups.size shouldBe 2
        val later = reducer.applyCutovers(queued, cutover)
        later.channels.single().lineup.value shouldBe "l-a-new"
        later.channels.single().anchor shouldBe cutover
        later.channels.single().pendingLineup shouldBe null
        later.lineups.map { it.id.value } shouldContainExactly listOf("l-a-new")
    }

    @Test
    fun `an anchor update without a lineup is kept, and a due pending lineup promotes`() {
        val s = empty.apply(Command.CreateChannel(channel("a", 10), lineup(ChannelId("a"))))
        val restarted = now + 45.minutes
        val withAnchor = s.channels.single().copy(anchor = restarted)
        val afterAnchor = s.apply(Command.UpdateChannel(withAnchor, lineup = null))
        afterAnchor.channels.single().anchor shouldBe restarted
        afterAnchor.channels.single().lineup.value shouldBe "l-a"
        afterAnchor.lineups.map { it.id.value } shouldContainExactly listOf("l-a")

        val pending = lineup(ChannelId("a"), "l-a-next")
        val holding = afterAnchor.channels.single().copy(pendingLineup = pending.id, pendingAt = now + 30.minutes)
        val held = afterAnchor.apply(Command.UpdateChannel(holding, pending))
        held.channels.single().anchor shouldBe restarted
        held.channels.single().pendingLineup?.value shouldBe "l-a-next"

        val due = held.channels.single().copy(pendingAt = now)
        val promoted = held.apply(Command.UpdateChannel(due, lineup = null))
        promoted.channels.single().lineup.value shouldBe "l-a-next"
        promoted.channels.single().anchor shouldBe now
        promoted.channels.single().pendingLineup shouldBe null
        promoted.channels.single().pendingAt shouldBe null
        promoted.lineups.map { it.id.value } shouldContainExactly listOf("l-a-next")
    }

    @Test
    fun `the coordinator cannot be removed and unknown devices are not found`() {
        reducer.apply(empty, Command.RemoveDevice(coordinator), now).shouldBeInstanceOf<Outcome.Failure>()
        reducer.apply(empty, Command.RemoveDevice(DeviceId("ghost")), now)
            .shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.NotFound>()
    }

    @Test
    fun `registering a server replaces an entry with the same identity`() {
        val a = net.clickarr.core.model.ServerLocation(net.clickarr.core.model.ProviderKind.PLEX, "m1", "Media Room", listOf("http://a"))
        val b = a.copy(urls = listOf("http://b"))
        val s = empty.apply(Command.RegisterServer(a)).apply(Command.RegisterServer(b))
        s.servers shouldContainExactly listOf(b)
    }

    @Test
    fun `reordering regulars swaps their numbers and leaves holiday channels alone`() {
        val s = empty
            .apply(Command.CreateChannel(channel("a", 1), lineup(ChannelId("a"))))
            .apply(Command.CreateChannel(channel("b", 2), lineup(ChannelId("b"))))
            .apply(Command.CreateChannel(channel("xmas", 100, holiday = Holiday.CHRISTMAS), lineup(ChannelId("xmas"))))
        val after = s.apply(Command.ReorderChannels(listOf(ChannelId("b"), ChannelId("a"))))
        after.channels.associate { it.id.value to it.number } shouldBe mapOf("a" to 2, "b" to 1, "xmas" to 100)
        after.revision shouldBe s.revision + 1
    }

    @Test
    fun `reorder that includes a holiday or omits a regular is rejected`() {
        val s = empty
            .apply(Command.CreateChannel(channel("a", 1), lineup(ChannelId("a"))))
            .apply(Command.CreateChannel(channel("xmas", 100, holiday = Holiday.CHRISTMAS), lineup(ChannelId("xmas"))))
        reducer.apply(s, Command.ReorderChannels(listOf(ChannelId("a"), ChannelId("xmas"))), now)
            .shouldBeInstanceOf<Outcome.Failure>()
        reducer.apply(s, Command.ReorderChannels(emptyList()), now)
            .shouldBeInstanceOf<Outcome.Failure>()
    }

    @Test
    fun `updating a channel with an empty lineup is rejected`() {
        val s = empty.apply(Command.CreateChannel(channel("a", 10), lineup(ChannelId("a"))))
        val emptyLineup = Lineups.create(LineupSnapshotId("l-empty"), ChannelId("a"), emptyList(), now)
        val updated = s.channels.single().copy(pendingLineup = emptyLineup.id, pendingAt = now + 30.minutes)
        reducer.apply(s, Command.UpdateChannel(updated, emptyLineup), now)
            .shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.Invalid>()
    }

    @Test
    fun `validateState enforces bounds on full remote household documents`() {
        val valid = empty.apply(Command.CreateChannel(channel("a", 10), lineup(ChannelId("a"))))
        reducer.validateState(valid) shouldBe null

        val badNumber = valid.copy(channels = listOf(valid.channels.single().copy(number = 99_999)))
        reducer.validateState(badNumber).shouldBeInstanceOf<ClickarrError.Invalid>()

        val emptySnap = Lineups.create(LineupSnapshotId("l-a"), ChannelId("a"), emptyList(), now)
        val badLineup = valid.copy(lineups = listOf(emptySnap))
        reducer.validateState(badLineup).shouldBeInstanceOf<ClickarrError.Invalid>()

        val clash = valid.copy(
            channels = valid.channels + channel("b", 10),
            lineups = valid.lineups + lineup(ChannelId("b")),
        )
        reducer.validateState(clash).shouldBeInstanceOf<ClickarrError.Invalid>()

        val named = ChannelGroup(ChannelGroupId("g"), "n".repeat(80))
        reducer.validateState(valid.copy(groups = listOf(named))) shouldBe null
        val tooLong = named.copy(name = "n".repeat(81))
        reducer.validateState(valid.copy(groups = listOf(tooLong))).shouldBeInstanceOf<ClickarrError.Invalid>()
        val blank = named.copy(name = " ")
        reducer.validateState(valid.copy(groups = listOf(blank))).shouldBeInstanceOf<ClickarrError.Invalid>()
        val duplicate = listOf(named, named.copy(name = "Other"))
        reducer.validateState(valid.copy(groups = duplicate)).shouldBeInstanceOf<ClickarrError.Invalid>()
    }

    @Test
    fun `set channel groups creates, renames, reorders, and keeps only known channels`() {
        val a = ChannelId("a")
        val b = ChannelId("b")
        val s = empty
            .apply(Command.CreateChannel(channel("a", 10), lineup(a)))
            .apply(Command.CreateChannel(channel("b", 11), lineup(b)))
        val created = s.apply(
            Command.SetChannelGroups(
                listOf(
                    ChannelGroup(ChannelGroupId("g1"), "  Comedy  ", setOf(a, ChannelId("missing"))),
                    ChannelGroup(ChannelGroupId("g2"), "Drama", setOf(b)),
                ),
            ),
        )
        created.revision shouldBe s.revision + 1
        created.groups.map { it.name } shouldContainExactly listOf("Comedy", "Drama")
        created.groups[0].channelIds shouldBe setOf(a)
        created.groups[1].channelIds shouldBe setOf(b)

        val renamed = created.apply(
            Command.SetChannelGroups(listOf(created.groups[0].copy(name = "Sitcoms"), created.groups[1])),
        )
        renamed.groups.map { it.name } shouldContainExactly listOf("Sitcoms", "Drama")

        val reordered = renamed.apply(Command.SetChannelGroups(listOf(renamed.groups[1], renamed.groups[0])))
        reordered.groups.map { it.id.value } shouldContainExactly listOf("g2", "g1")

        val members = reordered.apply(
            Command.SetChannelGroups(
                listOf(
                    reordered.groups[0].copy(channelIds = setOf(a, b)),
                    reordered.groups[1].copy(channelIds = emptySet()),
                ),
            ),
        )
        members.groups[0].channelIds shouldBe setOf(a, b)
        members.groups[1].channelIds shouldBe emptySet()
    }

    @Test
    fun `set channel groups rejects a blank name, a long name, a blank id, and a duplicate id`() {
        val a = ChannelId("a")
        val s = empty.apply(Command.CreateChannel(channel("a", 10), lineup(a)))
        val id = ChannelGroupId("g1")
        val accepted = reducer.apply(s, Command.SetChannelGroups(listOf(ChannelGroup(id, "n".repeat(80)))), now)
        accepted.shouldBeInstanceOf<Outcome.Success<HouseholdState>>()
        accepted.value.groups.single().name shouldBe "n".repeat(80)

        reducer.apply(s, Command.SetChannelGroups(listOf(ChannelGroup(id, "   "))), now)
            .shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.Invalid>()
        reducer.apply(s, Command.SetChannelGroups(listOf(ChannelGroup(id, "n".repeat(81)))), now)
            .shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.Invalid>()
        reducer.apply(s, Command.SetChannelGroups(listOf(ChannelGroup(ChannelGroupId(" "), "Ok"))), now)
            .shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.Invalid>()
        reducer.apply(s, Command.SetChannelGroups(listOf(ChannelGroup(id, "One", setOf(a)), ChannelGroup(id, "Two"))), now)
            .shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.Invalid>()
        s.groups shouldBe emptyList()
        s.revision shouldBe 1
    }

    @Test
    fun `deleting a channel strips it from favorites and every group`() {
        val a = ChannelId("a")
        val b = ChannelId("b")
        val s = empty
            .apply(Command.CreateChannel(channel("a", 10), lineup(a)))
            .apply(Command.CreateChannel(channel("b", 11), lineup(b)))
            .apply(Command.SetFavorite(a, true))
            .apply(
                Command.SetChannelGroups(
                    listOf(
                        ChannelGroup(ChannelGroupId("g1"), "One", setOf(a, b)),
                        ChannelGroup(ChannelGroupId("g2"), "Two", setOf(a)),
                        ChannelGroup(ChannelGroupId("g3"), "Three", setOf(b)),
                    ),
                ),
            )
        val after = s.apply(Command.DeleteChannel(a))
        after.favorites shouldBe emptySet()
        after.channels.map { it.id } shouldContainExactly listOf(b)
        after.groups.map { it.channelIds } shouldBe listOf(setOf(b), emptySet(), setOf(b))
    }

    @Test
    fun `daypart and filler extra lineups are retained across cutovers and validated`() {
        val chId = ChannelId("a")
        val base = lineup(chId, "l-base")
        val blockSnap = lineup(chId, "l-prime")
        val fillerSnap = lineup(chId, "l-filler")
        val ch = channel("a", 10).copy(
            lineup = base.id,
            icon = ChannelIcon.Badge("HBO", "Home Box", 0xFF8B5CF6),
            schedule = ChannelSchedule(
                timeZoneId = "UTC",
                blocks = listOf(DaypartBlock("prime", "Prime", startMinute = 20 * 60, endMinute = 23 * 60, lineup = blockSnap.id)),
            ),
            filler = FillerConfig(mode = FillerMode.CUSTOM_POOL, poolLineup = fillerSnap.id),
        )
        // Missing extra lineups is rejected.
        reducer.apply(empty, Command.CreateChannel(ch, base), now)
            .shouldBeInstanceOf<Outcome.Failure>().error.shouldBeInstanceOf<ClickarrError.Invalid>()

        // Providing extra lineups succeeds and retains all three snapshots after cutover pruning.
        val created = empty.apply(Command.CreateChannel(ch, base, extraLineups = listOf(blockSnap, fillerSnap)))
        created.lineups.map { it.id }.toSet() shouldBe setOf(base.id, blockSnap.id, fillerSnap.id)
        reducer.validateState(created) shouldBe null

        // Invalid timezone or oversized badge code is rejected.
        val badTz = ch.copy(schedule = ChannelSchedule(timeZoneId = "Not/A_Zone"))
        reducer.validateState(created.copy(channels = listOf(badTz))).shouldBeInstanceOf<ClickarrError.Invalid>()
        val badBadge = ch.copy(icon = ChannelIcon.Badge("TOOLONGCODE", "Label", 0L))
        reducer.validateState(created.copy(channels = listOf(badBadge))).shouldBeInstanceOf<ClickarrError.Invalid>()
    }
}
