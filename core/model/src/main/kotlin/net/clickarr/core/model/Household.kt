package net.clickarr.core.model

import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable

@Serializable
data class Household(
    val id: HouseholdId,
    val name: String,
    val coordinator: DeviceId,
    val createdAt: Instant,
)

@Serializable
data class HouseholdDevice(
    val id: DeviceId,
    val name: String,
    val joinedAt: Instant,
    val lastSeen: Instant? = null,
)

/** Where a media server lives. Never carries credentials (ADR 0014). */
@Serializable
data class ServerLocation(
    val kind: ProviderKind,
    val serverIdentity: String,
    val name: String,
    val urls: List<String>,
)

/** Stable id for a [ChannelGroup]. */
@Serializable
@JvmInline
value class ChannelGroupId(val value: String)

/**
 * A named collection of channels. Order in [HouseholdState.groups] is the display order.
 * Membership is a set of channel ids; an empty set is a group with no channels yet.
 */
@Serializable
data class ChannelGroup(
    val id: ChannelGroupId,
    val name: String,
    val channelIds: Set<ChannelId> = emptySet(),
)

/** The single synchronized document (ADR 0011). */
@Serializable
data class HouseholdState(
    val revision: Long,
    val schedulerVersion: Int,
    val household: Household,
    val devices: List<HouseholdDevice>,
    val servers: List<ServerLocation>,
    val channels: List<Channel>,
    val lineups: List<LineupSnapshot>,
    val favorites: Set<ChannelId>,
    /** Named channel groups, in display order. Omitted documents decode as an empty list. */
    val groups: List<ChannelGroup> = emptyList(),
)
