package net.clickarr.household.protocol

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.Instant
import net.clickarr.core.model.AppointmentOverride
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.DeviceId
import net.clickarr.core.model.FillerConfig
import net.clickarr.core.model.FillerMode
import net.clickarr.core.model.Household
import net.clickarr.core.model.HouseholdId
import net.clickarr.core.model.HouseholdState
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.scheduling.Lineups
import org.junit.jupiter.api.Test

/**
 * Wire-format checks. The golden file pins the JSON shape of a command so a change to it is a
 * conscious review decision (proposal 17.1), and the discriminator test guards the sealed types.
 */
class ProtocolJsonTest {
    private val now = Instant.parse("2026-10-09T19:00:00Z")

    private fun sampleCommand(): Command {
        val id = ChannelId("ch-10")
        val ref = MediaRef(ProviderId("plex-1"), NativeItemId("2011"))
        val lineup = Lineups.create(
            LineupSnapshotId("lineup-1"), id,
            listOf(LineupEntry(ref, 22.minutes, "The Office (US)", "S1E1 Pilot")),
            now,
        )
        val channel = Channel(
            id = id, number = 10, name = "Sitcoms",
            source = ProgrammingSource.Shows(listOf(MediaRef(ProviderId("plex-1"), NativeItemId("201")))),
            slotRounding = 30.minutes, seed = 42L, lineup = lineup.id, anchor = now,
        )
        return Command.CreateChannel(channel, lineup)
    }

    @Test
    fun `commands round-trip through JSON with a type discriminator`() {
        val json = ProtocolJson.encodeToString(Command.serializer(), sampleCommand())
        json shouldContain "\"type\":\"createChannel\""
        ProtocolJson.decodeFromString(Command.serializer(), json) shouldBe sampleCommand()
    }

    @Test
    fun `events and info round-trip`() {
        val info = InfoResponse(
            schedulerVersion = 1,
            householdId = HouseholdId("h"),
            householdName = "Home",
            coordinator = DeviceId("d"),
            revision = 7,
            now = now,
        )
        val encoded = ProtocolJson.encodeToString(InfoResponse.serializer(), info)
        ProtocolJson.decodeFromString(InfoResponse.serializer(), encoded) shouldBe info
        val ev: Event = Event.RevisionChanged(8)
        ProtocolJson.decodeFromString(Event.serializer(), ProtocolJson.encodeToString(Event.serializer(), ev)) shouldBe ev
    }

    @Test
    fun `unknown fields are ignored so newer coordinators do not break older members`() {
        val json = """{"type":"revision","revision":9,"futureField":"ignored"}"""
        ProtocolJson.decodeFromString(Event.serializer(), json) shouldBe Event.RevisionChanged(9)
    }

    @Test
    fun `recently added sources and media filters round-trip, and older filters still decode`() {
        val provider = ProviderId("plex-1")
        val source = ProgrammingSource.RecentlyAdded(
            providerId = provider,
            library = MediaRef(provider, NativeItemId("1")),
            limit = 25,
        )
        val sourceJson = ProtocolJson.encodeToString(ProgrammingSource.serializer(), source)
        sourceJson shouldContain "\"type\":\"recently_added\""
        ProtocolJson.decodeFromString(ProgrammingSource.serializer(), sourceJson) shouldBe source

        val filter = MediaFilter(
            yearFrom = 1990,
            yearTo = 1999,
            excludeCollections = setOf(MediaRef(provider, NativeItemId("301"))),
        )
        val filterJson = ProtocolJson.encodeToString(MediaFilter.serializer(), filter)
        ProtocolJson.decodeFromString(MediaFilter.serializer(), filterJson) shouldBe filter

        val legacy = """{"genres":["Comedy"],"decadeStart":1980,"decades":[1980]}"""
        ProtocolJson.decodeFromString(MediaFilter.serializer(), legacy) shouldBe MediaFilter(
            genres = setOf("Comedy"),
            decadeStart = 1980,
            decades = setOf(1980),
        )
        ProtocolJson.decodeFromString(MediaFilter.serializer(), "{}") shouldBe MediaFilter()
    }

    @Test
    fun `household state and set channel groups round-trip, and a legacy state has no groups`() {
        val state = HouseholdState(
            revision = 1,
            schedulerVersion = 1,
            household = Household(HouseholdId("h"), "Home", DeviceId("d"), now),
            devices = emptyList(),
            servers = emptyList(),
            channels = emptyList(),
            lineups = emptyList(),
            favorites = emptySet(),
            groups = listOf(ChannelGroup(ChannelGroupId("g1"), "Comedy", setOf(ChannelId("ch-10")))),
        )
        val encoded = ProtocolJson.encodeToString(HouseholdState.serializer(), state)
        encoded shouldContain "\"groups\""
        ProtocolJson.decodeFromString(HouseholdState.serializer(), encoded) shouldBe state

        val command = Command.SetChannelGroups(state.groups)
        val commandJson = ProtocolJson.encodeToString(Command.serializer(), command)
        commandJson shouldContain "\"type\":\"set_channel_groups\""
        ProtocolJson.decodeFromString(Command.serializer(), commandJson) shouldBe command

        val bare = state.copy(groups = emptyList())
        val legacy = ProtocolJson.encodeToString(HouseholdState.serializer(), bare).replace(",\"groups\":[]", "")
        legacy.contains("\"groups\"") shouldBe false
        ProtocolJson.decodeFromString(HouseholdState.serializer(), legacy) shouldBe bare
    }

    @Test
    fun `golden command JSON matches the committed file`() {
        val actual = ProtocolJson.encodeToString(Command.serializer(), sampleCommand())
        val resource = javaClass.getResourceAsStream("/golden/create-channel.json")
        if (resource == null) {
            // First run on a new wire shape: print it so it can be reviewed and committed as the golden file.
            println("GOLDEN create-channel.json BEGIN\n$actual\nGOLDEN create-channel.json END")
            return
        }
        actual shouldBe resource.bufferedReader().readText().trim()
    }

    @Test
    fun `broadcast badge, daypart schedule, overrides, and filler config round-trip cleanly`() {
        val id = ChannelId("ch-80")
        val ref = MediaRef(ProviderId("plex-1"), NativeItemId("801"))
        val entry = LineupEntry(ref, 24.minutes, "Miami Vice", "S1E1")
        val lineup = Lineups.create(LineupSnapshotId("l-base"), id, listOf(entry), now)
        val primeLineup = Lineups.create(LineupSnapshotId("l-prime"), id, listOf(entry), now)
        val ch = Channel(
            id = id,
            number = 80,
            name = "80s Cable",
            icon = ChannelIcon.Badge(code = "80s", label = "80s Cable", accentHex = 0xFFE94560),
            source = ProgrammingSource.Explicit(listOf(ref)),
            seed = 7L,
            lineup = lineup.id,
            anchor = now,
            schedule = ChannelSchedule(
                timeZoneId = "America/New_York",
                blocks = listOf(
                    DaypartBlock(id = "prime", label = "Prime", startMinute = 20 * 60, endMinute = 23 * 60, lineup = primeLineup.id),
                ),
                overrides = listOf(
                    AppointmentOverride("fri", "Movie Night", now, now + 90.minutes, entry),
                ),
            ),
            filler = FillerConfig(mode = FillerMode.TRAILERS, includeTrailers = true),
        )
        val cmd: Command = Command.CreateChannel(ch, lineup, extraLineups = listOf(primeLineup))
        val encoded = ProtocolJson.encodeToString(Command.serializer(), cmd)
        encoded shouldContain "\"type\":\"badge\""
        ProtocolJson.decodeFromString(Command.serializer(), encoded) shouldBe cmd
    }
}
