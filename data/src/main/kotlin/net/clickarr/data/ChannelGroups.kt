package net.clickarr.data

import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.common.flatMap
import net.clickarr.core.database.ChannelGroupEntity
import net.clickarr.core.database.ChannelGroupMemberEntity
import net.clickarr.core.database.ClickarrDatabase
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.core.model.ChannelId
import net.clickarr.household.protocol.Command

/** Matches the household reducer: a group name is at most 80 characters. */
private const val MAX_GROUP_NAME = 80

/** Groups in [groups] order. Each group's channels come from [members]. */
fun toChannelGroups(groups: List<ChannelGroupEntity>, members: List<ChannelGroupMemberEntity>): List<ChannelGroup> {
    val byGroup = members.groupBy { it.groupId }
    return groups.map { group ->
        ChannelGroup(
            id = ChannelGroupId(group.id),
            name = group.name,
            channelIds = byGroup[group.id].orEmpty().map { ChannelId(it.channelId) }.toSet(),
        )
    }
}

/** Room rows for [groups]. [ChannelGroupEntity.position] follows the list order. */
fun toGroupEntities(groups: List<ChannelGroup>): Pair<List<ChannelGroupEntity>, List<ChannelGroupMemberEntity>> {
    val entities = groups.mapIndexed { index, group -> ChannelGroupEntity(group.id.value, group.name, index) }
    val members = groups.flatMap { group ->
        group.channelIds.map { ChannelGroupMemberEntity(group.id.value, it.value) }
    }
    return entities to members
}

private fun groupName(name: String): Outcome<String> {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return Outcome.Failure(ClickarrError.Invalid("Group name cannot be blank"))
    if (trimmed.length > MAX_GROUP_NAME) return Outcome.Failure(ClickarrError.Invalid("Group name is too long"))
    return Outcome.Success(trimmed)
}

private fun findGroup(groups: List<ChannelGroup>, id: ChannelGroupId): Outcome<ChannelGroup> {
    val group = groups.firstOrNull { it.id == id }
        ?: return Outcome.Failure(ClickarrError.NotFound("No such group ${id.value}"))
    return Outcome.Success(group)
}

/**
 * Named groups of channels, stored beside favorites and synced with the household document.
 * Writes go through the household when this TV is in one, and straight to Room otherwise.
 */
@Singleton
class ChannelGroupRepository @Inject constructor(
    private val db: ClickarrDatabase,
    private val household: HouseholdService,
) {
    fun observe(): Flow<List<ChannelGroup>> = combine(
        db.channelGroups().observeGroups(),
        db.channelGroups().observeMembers(),
    ) { groups, members -> toChannelGroups(groups, members) }

    suspend fun list(): List<ChannelGroup> =
        toChannelGroups(db.channelGroups().listGroups(), db.channelGroups().listMembers())

    suspend fun create(name: String): Outcome<ChannelGroup> = groupName(name).flatMap { trimmed ->
        val created = ChannelGroup(ChannelGroupId(UUID.randomUUID().toString()), trimmed)
        save(list() + created).map { created }
    }

    suspend fun rename(id: ChannelGroupId, name: String): Outcome<Unit> = groupName(name).flatMap { trimmed ->
        val current = list()
        findGroup(current, id).flatMap {
            save(current.map { group -> if (group.id == id) group.copy(name = trimmed) else group })
        }
    }

    suspend fun delete(id: ChannelGroupId): Outcome<Unit> {
        val current = list()
        return findGroup(current, id).flatMap {
            save(current.filter { group -> group.id != id })
        }
    }

    suspend fun setMembers(id: ChannelGroupId, channelIds: Set<ChannelId>): Outcome<Unit> {
        val current = list()
        return findGroup(current, id).flatMap {
            save(current.map { group -> if (group.id == id) group.copy(channelIds = channelIds) else group })
        }
    }

    suspend fun toggleMember(id: ChannelGroupId, channelId: ChannelId): Outcome<Unit> {
        val current = list()
        return findGroup(current, id).flatMap { group ->
            val channelIds = if (channelId in group.channelIds) {
                group.channelIds - channelId
            } else {
                group.channelIds + channelId
            }
            save(current.map { item -> if (item.id == id) item.copy(channelIds = channelIds) else item })
        }
    }

    /**
     * Replace the whole group list. The household applies [Command.SetChannelGroups] when this TV is in one.
     * Otherwise the rows are written here.
     */
    private suspend fun save(groups: List<ChannelGroup>): Outcome<Unit> =
        household.apply(Command.SetChannelGroups(groups)).flatMap { handled ->
            if (!handled) {
                val (groupRows, memberRows) = toGroupEntities(groups)
                db.channelGroups().replaceAll(groupRows, memberRows)
            }
            Outcome.Success(Unit)
        }
}
