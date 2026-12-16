package net.clickarr.data

import androidx.room.withTransaction
import kotlinx.datetime.Instant
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import net.clickarr.core.database.CHANNEL_EXTRAS_PREFIX
import net.clickarr.core.database.ClickarrDatabase
import net.clickarr.core.database.HouseholdEntity
import net.clickarr.core.database.SyncStateEntity
import net.clickarr.core.database.channelExtrasKey
import net.clickarr.core.database.encodeChannelExtras
import net.clickarr.core.database.toEntities
import net.clickarr.core.database.toEntity
import net.clickarr.core.database.toExtras
import net.clickarr.core.database.toLineup
import net.clickarr.core.database.toModel
import net.clickarr.core.model.Channel
import net.clickarr.core.model.DeviceId
import net.clickarr.core.model.Household
import net.clickarr.core.model.HouseholdId
import net.clickarr.core.model.HouseholdState
import net.clickarr.core.model.referencedLineups
import net.clickarr.core.secrets.SecretStore
import net.clickarr.household.coordinator.CoordinatorStore
import net.clickarr.household.coordinator.PairedDevice

/**
 * The household document mapped onto the local database. Channels, lineups, favorites, and groups are the same
 * tables the player reads, so applying a synced state is one transaction and the UI follows through
 * Room's flows. Device tokens live in the SecretStore as one encrypted JSON map.
 */
class RoomCoordinatorStore(
    private val db: ClickarrDatabase,
    private val secrets: SecretStore,
    private val now: () -> Instant,
) : CoordinatorStore {
    private val json = Json
    private val tokenMap = MapSerializer(String.serializer(), String.serializer())

    override suspend fun loadState(): HouseholdState? {
        val h = db.household().get() ?: return null
        return assemble(h)
    }

    suspend fun assemble(h: HouseholdEntity): HouseholdState {
        val channels = loadHydratedChannels(db)
        val snapshots = db.lineups().allSnapshots()
        val entries = snapshots.map { it.id }
            .chunked(SQL_IN_CHUNK)
            .flatMap { chunk -> db.lineups().entriesFor(chunk) }
            .groupBy { it.lineupId }
        return HouseholdState(
            revision = h.revision,
            schedulerVersion = h.schedulerVersion,
            household = Household(
                HouseholdId(h.householdId), h.name, DeviceId(h.coordinatorDeviceId), Instant.fromEpochMilliseconds(h.createdAtEpochMs),
            ),
            devices = db.household().devices().map { it.toModel() },
            servers = db.household().servers().map { it.toModel() },
            channels = channels,
            lineups = snapshots.map { toLineup(it, entries[it.id].orEmpty()) },
            favorites = db.favorites().all().map { net.clickarr.core.model.ChannelId(it) }.toSet(),
            groups = toChannelGroups(db.channelGroups().listGroups(), db.channelGroups().listMembers()),
        )
    }

    override suspend fun saveState(state: HouseholdState) = db.withTransaction {
        val existing = db.household().get()
        db.household().upsert(
            HouseholdEntity(
                householdId = state.household.id.value,
                name = state.household.name,
                coordinatorDeviceId = state.household.coordinator.value,
                createdAtEpochMs = state.household.createdAt.toEpochMilliseconds(),
                role = existing?.role ?: ROLE_NONE,
                revision = state.revision,
                schedulerVersion = state.schedulerVersion,
                coordinatorBaseUrl = existing?.coordinatorBaseUrl,
                coordinatorFingerprint = existing?.coordinatorFingerprint,
                lastSyncEpochMs = now().toEpochMilliseconds(),
            ),
        )
        db.household().replaceDevices(state.devices.map { it.toEntity() })
        db.household().replaceServers(state.servers.map { it.toEntity() })
        syncLineups(state)
        val t = now()
        val existingChannels = db.channels().all().map { it.toModel() }
        val incomingBaseChannels = state.channels.map { it.copy(schedule = null, filler = null) }
        if (existingChannels != incomingBaseChannels) {
            db.channels().replaceAll(state.channels.map { it.toEntity(t) })
        }
        syncChannelExtras(state.channels)
        val incomingFavs = state.favorites.map { it.value }.toSet()
        if (db.favorites().all().toSet() != incomingFavs) {
            db.favorites().replaceAll(incomingFavs.toList())
        }
        val existingGroups = toChannelGroups(db.channelGroups().listGroups(), db.channelGroups().listMembers())
        if (existingGroups != state.groups) {
            val (groupRows, memberRows) = toGroupEntities(state.groups)
            db.channelGroups().replaceAll(groupRows, memberRows)
        }
    }

    private suspend fun syncLineups(state: HouseholdState) {
        // Lineup snapshots are immutable by UUID: only delete removed ones and insert brand-new ones
        // so starring a channel or renaming a group touches zero lineup_entry rows.
        val referencedIds = state.channels.flatMap { it.referencedLineups() }.map { it.value }.toSet()
        val existingSnapshots = db.lineups().allSnapshots().associateBy { it.id }
        val incomingSnapshots = state.lineups.associateBy { it.id.value }
        existingSnapshots.keys.forEach { id ->
            if (id !in incomingSnapshots && id !in referencedIds) db.lineups().delete(id)
        }
        state.lineups.forEach { l ->
            val current = existingSnapshots[l.id.value]
            if (current == null || current.contentHash != l.contentHash) {
                val (snap, entries) = l.toEntities()
                if (current != null) db.lineups().delete(l.id.value)
                db.lineups().insert(snap, entries)
            }
        }
    }

    private suspend fun syncChannelExtras(channels: List<Channel>) {
        val existing = db.syncState().byPrefix(CHANNEL_EXTRAS_PREFIX)
            .filter { it.key.startsWith(CHANNEL_EXTRAS_PREFIX) }
            .associate { it.key to it.value }
        val incoming = buildMap {
            channels.forEach { ch ->
                ch.toExtras()?.let { put(channelExtrasKey(ch.id.value), encodeChannelExtras(it)) }
            }
        }
        existing.keys.forEach { key ->
            if (key !in incoming) db.syncState().delete(key)
        }
        incoming.forEach { (key, value) ->
            if (existing[key] != value) db.syncState().put(SyncStateEntity(key, value))
        }
    }

    override suspend fun loadTokens(): Map<String, PairedDevice> {
        val raw = secrets.get(TOKENS_KEY) ?: return emptyMap()
        return json.decodeFromString(tokenMap, raw).mapValues { (_, v) ->
            val (id, fp) = v.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            PairedDevice(DeviceId(id), fp)
        }
    }

    override suspend fun saveToken(token: String, device: PairedDevice) {
        val all = loadTokens().mapValues { it.value.packed() } + (token to device.packed())
        secrets.put(TOKENS_KEY, json.encodeToString(tokenMap, all))
    }

    override suspend fun removeTokensFor(deviceId: DeviceId) {
        val kept = loadTokens().filterValues { it.deviceId != deviceId }.mapValues { it.value.packed() }
        secrets.put(TOKENS_KEY, json.encodeToString(tokenMap, kept))
    }

    private fun PairedDevice.packed() = "${deviceId.value}|$certFingerprint"

    companion object {
        const val ROLE_NONE = "NONE"
        const val ROLE_COORDINATOR = "COORDINATOR"
        const val ROLE_MEMBER = "MEMBER"
        private const val TOKENS_KEY = "household:tokens"
        private const val SQL_IN_CHUNK = 500
    }
}

