package net.clickarr.household.protocol

import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.clashesWith
import net.clickarr.core.model.referencedLineups
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.HouseholdState

/**
 * The coordinator's write path as a pure function: (state, command) -> new state with revision + 1,
 * or a typed failure. Validation lives here so the same rules apply to local edits and remote
 * commands, and so they can be tested without a server (proposal 14.2).
 */
class HouseholdReducer {

    fun apply(state: HouseholdState, command: Command, now: Instant): Outcome<HouseholdState> {
        val next = when (command) {
            is Command.CreateChannel -> createChannel(state, command)
            is Command.UpdateChannel -> updateChannel(state, command)
            is Command.DeleteChannel -> deleteChannel(state, command)
            is Command.ReorderChannels -> reorderChannels(state, command)
            is Command.SetFavorite -> setFavorite(state, command)
            is Command.SetChannelGroups -> setChannelGroups(state, command)
            is Command.RenameHousehold -> rename(state, command.name)
            is Command.RenameDevice -> renameDevice(state, command)
            is Command.RegisterServer -> Outcome.Success(
                state.copy(servers = state.servers.filter { it.serverIdentity != command.server.serverIdentity } + command.server),
            )
            is Command.RemoveDevice -> removeDevice(state, command)
        }
        return next.map { it.copy(revision = state.revision + 1) }.map { applyCutovers(it, now) }
    }

    /** Promote pending lineups whose time has come and drop snapshots nothing references. */
    fun applyCutovers(state: HouseholdState, now: Instant): HouseholdState {
        val channels = state.channels.map { ch ->
            val pending = ch.pendingLineup
            val at = ch.pendingAt
            val due = pending != null && at != null && at <= now
            if (due) ch.copy(lineup = pending!!, anchor = at!!, pendingLineup = null, pendingAt = null) else ch
        }
        val referenced = channels.flatMap { it.referencedLineups() }.toSet()
        return state.copy(channels = channels, lineups = state.lineups.filter { it.id in referenced })
    }

    private fun createChannel(state: HouseholdState, c: Command.CreateChannel): Outcome<HouseholdState> {
        val added = listOf(c.lineup) + c.extraLineups.orEmpty()
        val addedById = added.associateBy { it.id }
        val extraProblem = extraLineupsProblem(c.channel, addedById)
        val problem = firstProblem(
            "Channel ${c.channel.id.value} already exists" to state.channels.any { it.id == c.channel.id },
            "Channel number ${c.channel.number} is taken" to state.channels.any { c.channel.clashesWith(it) },
            "Channel does not reference the supplied lineup" to (c.lineup.id != c.channel.lineup),
            "Lineup is empty" to c.lineup.entries.isEmpty(),
            "Lineup belongs to another channel" to (c.lineup.channelId != c.channel.id),
            "A new channel cannot have a pending lineup" to (c.channel.pendingLineup != null),
        ) ?: firstProblem(shape(c.channel, c.lineup)) ?: extraProblem
        if (problem != null) return invalid(problem)
        val mergedLineups = mergeLineups(state.lineups, added)
        return Outcome.Success(state.copy(channels = state.channels + c.channel, lineups = mergedLineups))
    }

    private fun updateChannel(state: HouseholdState, c: Command.UpdateChannel): Outcome<HouseholdState> {
        val existing = state.channels.firstOrNull { it.id == c.channel.id } ?: return notFound(c.channel.id.value)
        val supplied = listOfNotNull(c.lineup) + c.extraLineups.orEmpty()
        val lineups = mergeLineups(state.lineups, supplied)
        val byId = lineups.associateBy { it.id }
        val problem = firstProblem(
            "Channel number ${c.channel.number} is taken" to state.channels.any { c.channel.clashesWith(it) },
            "Lineup is empty" to (c.lineup != null && c.lineup.entries.isEmpty()),
            "Unknown lineup ${c.channel.lineup.value}" to (c.channel.lineup !in byId),
            "Unknown pending lineup" to (c.channel.pendingLineup != null && c.channel.pendingLineup !in byId),
        ) ?: firstProblem(shape(c.channel, c.lineup)) ?: extraLineupsProblem(c.channel, byId)
        if (problem != null) return invalid(problem)
        val channels = state.channels.map { if (it.id == existing.id) c.channel else it }
        return Outcome.Success(state.copy(channels = channels, lineups = lineups))
    }

    /**
     * Validate a full [HouseholdState] received from another TV or Google Drive before persisting it.
     * Enforces the same channel, lineup, and group bounds as individual commands.
     */
    fun validateState(state: HouseholdState): ClickarrError? {
        val byId = state.lineups.associateBy { it.id }
        val seenIds = HashSet<String>(state.channels.size)
        for ((index, ch) in state.channels.withIndex()) {
            val lineup = byId[ch.lineup]
            val pending = ch.pendingLineup?.let { byId[it] }
            val problem = firstProblem(
                "Duplicate channel id ${ch.id.value}" to !seenIds.add(ch.id.value),
                "Channel number ${ch.number} is taken" to state.channels.subList(0, index).any { ch.clashesWith(it) },
                "Unknown lineup ${ch.lineup.value}" to (lineup == null),
                "Lineup is empty" to (lineup != null && lineup.entries.isEmpty()),
                "Unknown pending lineup" to (ch.pendingLineup != null && pending == null),
                "Pending lineup is empty" to (pending != null && pending.entries.isEmpty()),
            ) ?: firstProblem(shape(ch, lineup)) ?: firstProblem(shape(ch, pending)) ?: extraLineupsProblem(ch, byId)
            if (problem != null) return ClickarrError.Invalid(problem)
        }
        return groupProblem(state.groups)?.let { ClickarrError.Invalid(it) }
    }

    /**
     * Bounds every member must respect, whoever they are: a paired TV, or a Drive document someone else wrote.
     * Out-of-range numbers and rounding would otherwise be persisted by every device and crash the scheduler.
     */
    private fun shape(ch: Channel, lineup: LineupSnapshot?): List<Pair<String, Boolean>> = listOf(
        "Channel number must be between 1 and $MAX_NUMBER" to (ch.number !in 1..MAX_NUMBER),
        "Channel name is too long" to (ch.name.length > MAX_NAME),
        "Slot rounding is out of range" to (ch.slotRounding?.let { it !in MIN_ROUNDING..MAX_ROUNDING } ?: false),
        "Lineup has too many entries" to ((lineup?.entries?.size ?: 0) > MAX_ENTRIES),
        "Lineup belongs to another channel" to (lineup != null && lineup.channelId != ch.id),
        "Invalid channel badge" to badgeInvalid(ch.icon),
        "Invalid channel schedule" to scheduleInvalid(ch.schedule),
    )

    /** The message of the first failed check, or null when all pass. */
    private fun firstProblem(vararg checks: Pair<String, Boolean>): String? = firstProblem(checks.toList())

    private fun firstProblem(checks: List<Pair<String, Boolean>>): String? = checks.firstOrNull { it.second }?.first

    private fun deleteChannel(state: HouseholdState, c: Command.DeleteChannel): Outcome<HouseholdState> {
        if (state.channels.none { it.id == c.channelId }) return notFound(c.channelId.value)
        val groups = state.groups.map { group -> group.copy(channelIds = group.channelIds - c.channelId) }
        return Outcome.Success(
            state.copy(
                channels = state.channels.filter { it.id != c.channelId },
                favorites = state.favorites - c.channelId,
                groups = groups,
            ),
        )
    }

    private fun reorderChannels(state: HouseholdState, c: Command.ReorderChannels): Outcome<HouseholdState> =
        applyRegularChannelOrder(state.channels, c.orderedIds).map { state.copy(channels = it) }

    private fun setFavorite(state: HouseholdState, c: Command.SetFavorite): Outcome<HouseholdState> {
        if (state.channels.none { it.id == c.channelId }) return notFound(c.channelId.value)
        val favorites = if (c.favorite) state.favorites + c.channelId else state.favorites - c.channelId
        return Outcome.Success(state.copy(favorites = favorites))
    }

    /**
     * Replace groups wholesale. Revision is bumped by [apply], the same way [setFavorite] is.
     * Unknown channel ids are dropped so a deleted channel cannot linger in a group.
     */
    private fun setChannelGroups(state: HouseholdState, c: Command.SetChannelGroups): Outcome<HouseholdState> {
        val known = state.channels.map { it.id }.toSet()
        val seen = HashSet<String>(c.groups.size)
        val normalized = ArrayList<ChannelGroup>(c.groups.size)
        for (group in c.groups) {
            val name = group.name.trim()
            val problem = groupProblem(listOf(group.copy(name = name)), seen)
            if (problem != null) return invalid(problem)
            normalized += group.copy(name = name, channelIds = group.channelIds.filter { it in known }.toSet())
        }
        return Outcome.Success(state.copy(groups = normalized))
    }

    private fun rename(state: HouseholdState, name: String): Outcome<HouseholdState> {
        if (name.isBlank()) return invalid("Household name cannot be blank")
        return Outcome.Success(state.copy(household = state.household.copy(name = name.trim())))
    }

    private fun renameDevice(state: HouseholdState, c: Command.RenameDevice): Outcome<HouseholdState> {
        if (state.devices.none { it.id == c.deviceId }) return notFound(c.deviceId.value)
        if (c.name.isBlank()) return invalid("Device name cannot be blank")
        return Outcome.Success(state.copy(devices = state.devices.map { if (it.id == c.deviceId) it.copy(name = c.name.trim()) else it }))
    }

    private fun removeDevice(state: HouseholdState, c: Command.RemoveDevice): Outcome<HouseholdState> {
        if (c.deviceId == state.household.coordinator) return invalid("The coordinator cannot remove itself")
        if (state.devices.none { it.id == c.deviceId }) return notFound(c.deviceId.value)
        return Outcome.Success(state.copy(devices = state.devices.filter { it.id != c.deviceId }))
    }

    private fun invalid(message: String) = Outcome.Failure(ClickarrError.Invalid(message))

    private fun notFound(id: String) = Outcome.Failure(ClickarrError.NotFound("No such item $id"))
}

private const val MAX_NUMBER = 9_999
private const val MAX_NAME = 80
private const val MAX_ENTRIES = 5_000
private const val MAX_BADGE_CODE = 8
private const val MAX_BADGE_LABEL = 40
private const val MAX_BLOCKS = 48
private const val MAX_OVERRIDES = 200
private val MIN_ROUNDING = 1.seconds
private val MAX_ROUNDING = 6.hours

/**
 * First group that breaks a bound, or null when every group is acceptable.
 * [seen] collects ids so a repeated id fails. Callers that trim names should trim before calling.
 */
private fun groupProblem(groups: List<ChannelGroup>, seen: MutableSet<String> = HashSet(groups.size)): String? {
    for (group in groups) {
        val problem = when {
            group.id.value.isBlank() -> "Group id cannot be blank"
            group.name.isBlank() -> "Group name cannot be blank"
            group.name.length > MAX_NAME -> "Group name is too long"
            !seen.add(group.id.value) -> "Duplicate group id ${group.id.value}"
            else -> null
        }
        if (problem != null) return problem
    }
    return null
}

private fun extraLineupsProblem(
    ch: Channel,
    byId: Map<net.clickarr.core.model.LineupSnapshotId, LineupSnapshot>,
): String? {
    val extras = ch.referencedLineups() - setOfNotNull(ch.lineup, ch.pendingLineup)
    return extras.firstNotNullOfOrNull { id ->
        val snap = byId[id]
        when {
            snap == null -> "Unknown lineup ${id.value}"
            snap.entries.isEmpty() -> "Lineup is empty"
            snap.entries.size > MAX_ENTRIES -> "Lineup has too many entries"
            snap.channelId != ch.id -> "Lineup belongs to another channel"
            else -> null
        }
    }
}

private fun mergeLineups(existing: List<LineupSnapshot>, updates: List<LineupSnapshot>): List<LineupSnapshot> {
    if (updates.isEmpty()) return existing
    val replaced = updates.map { it.id }.toSet()
    return existing.filter { it.id !in replaced } + updates
}

private fun badgeInvalid(icon: ChannelIcon?): Boolean =
    icon is ChannelIcon.Badge &&
        (icon.code.isBlank() || icon.code.length > MAX_BADGE_CODE || icon.label.length > MAX_BADGE_LABEL)

private fun scheduleInvalid(schedule: ChannelSchedule?): Boolean {
    if (schedule == null) return false
    val validTz = runCatching { TimeZone.of(schedule.timeZoneId) }.isSuccess
    return !validTz || schedule.blocks.size > MAX_BLOCKS || schedule.overrides.size > MAX_OVERRIDES
}
