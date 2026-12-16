package net.clickarr.data

import androidx.room.withTransaction
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.datetime.Instant
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Outcome
import net.clickarr.core.common.flatMap
import net.clickarr.core.database.CHANNEL_EXTRAS_PREFIX
import net.clickarr.core.database.ClickarrDatabase
import net.clickarr.core.database.FavoriteEntity
import net.clickarr.core.database.channelExtrasKey
import net.clickarr.core.database.parseChannelExtras
import net.clickarr.core.database.toEntity
import net.clickarr.core.database.toLineup
import net.clickarr.core.database.toModel
import net.clickarr.core.database.withExtras
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.EpisodeRuns
import net.clickarr.core.model.FillerConfig
import net.clickarr.core.model.Holiday
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.referencedLineups
import net.clickarr.core.scheduling.Lineups
import net.clickarr.core.scheduling.ScheduleStrategy
import net.clickarr.household.protocol.Command
import net.clickarr.household.protocol.applyRegularChannelOrder

/**
 * Channels and their lineup snapshots. Creating a channel resolves its programming source through the
 * provider once and freezes the result (ADR 0008); later refreshes cut over at a program boundary
 * (ADR 0010). In Phase 2 the household coordinator takes over the write side of this class.
 */
@Singleton
class ChannelRepository @Inject constructor(
    private val db: ClickarrDatabase,
    private val registry: ProviderRegistry,
    private val strategy: ScheduleStrategy,
    private val clock: Clock,
    private val household: HouseholdService,
) {
    /** Lineup snapshots are immutable by UUID, so caching them in memory makes tune-ins and guide rebuilds sub-millisecond. */
    private val lineupCache = LineupCache()

    val channels: Flow<List<Channel>> = combine(
        db.channels().observeAll(),
        db.syncState().observeByPrefix(CHANNEL_EXTRAS_PREFIX),
    ) { channelRows, extraRows ->
        val extrasById = parseChannelExtras(extraRows)
        channelRows.map { row -> row.toModel().withExtras(extrasById[row.id]) }
    }.distinctUntilChanged()

    suspend fun all(): List<Channel> = loadHydratedChannels(db)

    val favorites: Flow<Set<ChannelId>> = db.favorites().observeAll().map { ids -> ids.map(::ChannelId).toSet() }

    suspend fun setFavorite(id: ChannelId, favorite: Boolean) {
        if (routed(Command.SetFavorite(id, favorite))) return
        if (favorite) db.favorites().add(FavoriteEntity(id.value)) else db.favorites().remove(FavoriteEntity(id.value))
    }

    /** True when the household took the write (or refused it, in which case the error is logged). */
    private suspend fun routed(command: Command): Boolean = when (val r = household.apply(command)) {
        is Outcome.Success -> r.value
        is Outcome.Failure -> throw HouseholdWriteException(r.error)
    }

    /** Re-resolve every channel's source; changes cut over at each channel's next program boundary. */
    suspend fun refreshAll(): Int = all().count { refreshLineup(it.id, applyNow = false) is Outcome.Success }

    suspend fun byId(id: ChannelId): Channel? = loadHydratedChannel(db, id)

    suspend fun lineup(id: LineupSnapshotId): LineupSnapshot? {
        lineupCache.get(id)?.let { return it }
        val snap = db.lineups().snapshot(id.value) ?: return null
        return toLineup(snap, db.lineups().entries(id.value)).also(lineupCache::put)
    }

    /** Load all extra snapshots referenced by [channel] (pending, daypart blocks, filler pool), excluding its base lineup. */
    suspend fun extraLineups(channel: Channel): Map<LineupSnapshotId, LineupSnapshot> {
        val extraIds = channel.referencedLineups() - channel.lineup
        if (extraIds.isEmpty()) return emptyMap()
        val result = LinkedHashMap<LineupSnapshotId, LineupSnapshot>(extraIds.size)
        for (id in extraIds) {
            lineup(id)?.let { result[id] = it }
        }
        return result
    }

    /** Resolve an auxiliary source (such as a daypart block or filler pool) into a frozen lineup snapshot. */
    suspend fun resolveSnapshot(channelId: ChannelId, source: ProgrammingSource): Outcome<LineupSnapshot> =
        resolveEntries(source).flatMap { entries ->
            if (entries.isEmpty()) return@flatMap Outcome.Failure(ClickarrError.Invalid("Nothing to schedule for that source"))
            Outcome.Success(Lineups.create(LineupSnapshotId(UUID.randomUUID().toString()), channelId, entries, clock.now()))
        }

    /** Whether [number] is held by a channel this one cannot share it with (Channel.clashesWith). */
    suspend fun numberTaken(number: Int, id: ChannelId?, holiday: Holiday?): Boolean =
        db.channels().byNumber(number).map { it.toModel() }.any { other ->
            other.id != id && !(holiday != null && other.holiday != null && holiday != other.holiday)
        }

    suspend fun nextFreeNumber(): Int {
        val used = db.channels().all().map { it.number }.toSet()
        return generateSequence(1) { it + 1 }.first { it !in used }
    }

    @Suppress("LongParameterList")
    suspend fun create(
        number: Int,
        name: String,
        source: ProgrammingSource,
        order: OrderingMode = OrderingMode.SEQUENTIAL,
        slotRounding: Duration? = 30.minutes,
        icon: ChannelIcon? = null,
        runs: EpisodeRuns? = null,
        holiday: Holiday? = null,
        schedule: ChannelSchedule? = null,
        filler: FillerConfig? = null,
        extraLineups: List<LineupSnapshot> = emptyList(),
    ): Outcome<Channel> {
        if (numberTaken(number, null, holiday)) return Outcome.Failure(ClickarrError.Invalid("Channel $number already exists"))
        return resolveEntries(source).flatMap { entries ->
            if (entries.isEmpty()) return@flatMap Outcome.Failure(ClickarrError.Invalid("Nothing to schedule for that source"))
            val channelId = ChannelId(UUID.randomUUID().toString())
            val now = clock.now()
            val snapshot = Lineups.create(LineupSnapshotId(UUID.randomUUID().toString()), channelId, entries, now)
            val resolvedExtras = extraLineups.map { it.copy(channelId = channelId) }
            val channel = Channel(
                id = channelId, number = number, name = name, icon = icon, source = source, order = order,
                slotRounding = slotRounding, seed = Random.nextLong(), runs = runs, holiday = holiday, lineup = snapshot.id,
                anchor = alignedAnchor(now, slotRounding), schedule = schedule, filler = filler,
            )
            persist(channel, snapshot, resolvedExtras, now)
        }
    }

    /** Through the household when in one, otherwise straight into the database. */
    private suspend fun persist(
        channel: Channel,
        snapshot: LineupSnapshot,
        extraLineups: List<LineupSnapshot>,
        now: Instant,
    ): Outcome<Channel> =
        household.apply(Command.CreateChannel(channel, snapshot, extraLineups.ifEmpty { null })).flatMap { handled ->
            if (!handled) {
                db.withTransaction {
                    insertSnapshots(db, listOf(snapshot) + extraLineups)
                    db.channels().upsert(channel.toEntity(now))
                    writeChannelExtras(db, channel)
                }
            }
            lineupCache.put(snapshot)
            extraLineups.forEach(lineupCache::put)
            Outcome.Success(channel)
        }

    /** Edits that do not touch the base lineup: name, number, icon, order, rounding, schedule, filler. */
    suspend fun update(channel: Channel, extraLineups: List<LineupSnapshot> = emptyList()): Outcome<Channel> {
        if (numberTaken(channel.number, channel.id, channel.holiday)) {
            return Outcome.Failure(ClickarrError.Invalid("Channel ${channel.number} already exists"))
        }
        val normalizedExtras = extraLineups.map { it.copy(channelId = channel.id) }
        return household.apply(Command.UpdateChannel(channel, extraLineups = normalizedExtras.ifEmpty { null })).flatMap { handled ->
            if (!handled) {
                db.withTransaction {
                    insertSnapshots(db, normalizedExtras)
                    db.channels().upsert(channel.toEntity(clock.now()))
                    writeChannelExtras(db, channel)
                    deleteOrphanLineups(db)
                }
            }
            normalizedExtras.forEach(lineupCache::put)
            Outcome.Success(channel)
        }
    }

    /**
     * Replaces an existing channel's programming source and lineup atomically in place so its id,
     * favorites, and group memberships stay intact and a failed resolution never deletes the old channel.
     */
    suspend fun replaceSource(channel: Channel, newNumber: Int, newSource: ProgrammingSource): Outcome<Channel> {
        if (numberTaken(newNumber, channel.id, channel.holiday)) {
            return Outcome.Failure(ClickarrError.Invalid("Channel $newNumber already exists"))
        }
        return resolveEntries(newSource).flatMap { entries ->
            if (entries.isEmpty()) return@flatMap Outcome.Failure(ClickarrError.Invalid("Nothing to schedule for that source"))
            val now = clock.now()
            val snapshot = Lineups.create(LineupSnapshotId(UUID.randomUUID().toString()), channel.id, entries, now)
            val updated = channel.copy(
                number = newNumber,
                source = newSource,
                lineup = snapshot.id,
                anchor = alignedAnchor(now, channel.slotRounding),
                pendingLineup = null,
                pendingAt = null,
            )
            household.apply(Command.UpdateChannel(updated, snapshot)).flatMap { handled ->
                if (!handled) {
                    db.withTransaction {
                        insertSnapshots(db, listOf(snapshot))
                        db.channels().upsert(updated.toEntity(now))
                        writeChannelExtras(db, updated)
                        deleteOrphanLineups(db)
                    }
                }
                lineupCache.put(snapshot)
                Outcome.Success(updated)
            }
        }
    }

    suspend fun delete(id: ChannelId) {
        if (routed(Command.DeleteChannel(id))) return
        db.withTransaction {
            db.channels().delete(id.value)
            db.syncState().delete(channelExtrasKey(id.value))
            deleteOrphanLineups(db)
            db.favorites().remove(FavoriteEntity(id.value))
            db.channelGroups().deleteMembersForChannel(id.value)
        }
    }

    /** Persist a new order for every non-holiday channel. Holiday channels are unchanged. */
    suspend fun reorderRegulars(orderedIds: List<ChannelId>): Outcome<Unit> =
        household.apply(Command.ReorderChannels(orderedIds)).flatMap { handled ->
            if (!handled) {
                val current = all()
                when (val next = applyRegularChannelOrder(current, orderedIds)) {
                    is Outcome.Failure -> return@flatMap next
                    is Outcome.Success -> {
                        val before = current.associateBy { it.id }
                        val now = clock.now()
                        db.withTransaction {
                            next.value.forEach { ch ->
                                if (before[ch.id] != ch) db.channels().upsert(ch.toEntity(now))
                            }
                        }
                    }
                }
            }
            Outcome.Success(Unit)
        }

    /**
     * Re-resolve the source. With [applyNow] the new lineup starts immediately at a fresh anchor;
     * otherwise it is queued to start when the current program ends, so every device switches together.
     */
    suspend fun refreshLineup(id: ChannelId, applyNow: Boolean): Outcome<Channel> {
        val channel = byId(id) ?: return Outcome.Failure(ClickarrError.NotFound("Channel not found"))
        return resolveEntries(channel.source).flatMap { entries ->
            if (entries.isEmpty()) return@flatMap Outcome.Failure(ClickarrError.Invalid("Nothing to schedule for that source"))
            val now = clock.now()
            val snapshot = Lineups.create(LineupSnapshotId(UUID.randomUUID().toString()), id, entries, now)
            val current = lineup(channel.lineup)
            if (current?.contentHash == snapshot.contentHash) return@flatMap Outcome.Success(channel)
            // Already queued (by this TV or another one in the household): nothing to add.
            val pending = channel.pendingLineup?.let { lineup(it) }
            if (pending?.contentHash == snapshot.contentHash) return@flatMap Outcome.Success(channel)
            val extras = if (applyNow || current == null) emptyMap() else extraLineups(channel)
            val cutover = if (applyNow || current == null) null else strategy.airingAt(channel, current, now, extras)?.end
            val updated = if (cutover == null) {
                channel.copy(
                    lineup = snapshot.id, anchor = alignedAnchor(now, channel.slotRounding), pendingLineup = null, pendingAt = null,
                )
            } else {
                channel.copy(pendingLineup = snapshot.id, pendingAt = cutover)
            }
            household.apply(Command.UpdateChannel(updated, snapshot)).flatMap { handled ->
                if (!handled) {
                    db.withTransaction {
                        insertSnapshots(db, listOf(snapshot))
                        db.channels().upsert(updated.toEntity(now))
                    }
                }
                lineupCache.put(snapshot)
                Outcome.Success(updated)
            }
        }
    }

    /** Promote any pending lineup whose time has come. Cheap; skips JSON decoding and orphan queries when none are pending. */
    suspend fun applyPendingCutovers() {
        val entities = db.channels().all()
        val now = clock.now()
        val due = entities.filter { it.pendingLineupId != null && (it.pendingAtEpochMs ?: Long.MAX_VALUE) <= now.toEpochMilliseconds() }
        if (due.isEmpty()) return
        db.withTransaction {
            due.forEach { entity ->
                val ch = entity.toModel()
                val promoted = ch.copy(lineup = ch.pendingLineup!!, anchor = ch.pendingAt!!, pendingLineup = null, pendingAt = null)
                db.channels().upsert(promoted.toEntity(now))
            }
            deleteOrphanLineups(db)
        }
    }

    private suspend fun resolveEntries(source: ProgrammingSource): Outcome<List<LineupEntry>> {
        val providerId = source.providerId() ?: return Outcome.Failure(ClickarrError.Invalid("Source has no items"))
        val provider = registry.get(providerId) ?: return Outcome.Failure(ClickarrError.Unreachable("Server not connected"))
        return provider.resolve(source).map { playables -> playables.filter { it.runtime.isPositive() }.map { it.toLineupEntry() } }
    }
}

/** The server a source lives on. Recently added names its server; every other source uses its first media reference. */
fun ProgrammingSource.providerId(): ProviderId? = when (val source = this) {
    is ProgrammingSource.RecentlyAdded -> {
        // First component is the server named on the source. library?.provider wins when a library is set.
        val (server, libraryRef) = source
        libraryRef?.provider ?: server
    }
    else -> source.firstRef()?.provider
}

private fun ProgrammingSource.firstRef(): MediaRef? = when (this) {
    is ProgrammingSource.Shows -> shows.firstOrNull()
    is ProgrammingSource.Library -> library
    is ProgrammingSource.Collection -> ref
    is ProgrammingSource.Playlist -> ref
    is ProgrammingSource.Explicit -> items.firstOrNull()
    is ProgrammingSource.Union -> sources.firstNotNullOfOrNull { it.firstRef() }
    is ProgrammingSource.RecentlyAdded -> library
}

/** A household refused or could not take a write; the message is user-facing. */
class HouseholdWriteException(val error: ClickarrError) : RuntimeException(error.message)

private const val MAX_CACHED_LINEUPS = 64

private class LineupCache {
    private val lock = Any()
    private val map = object : LinkedHashMap<LineupSnapshotId, LineupSnapshot>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LineupSnapshotId, LineupSnapshot>?) =
            size > MAX_CACHED_LINEUPS
    }

    fun get(id: LineupSnapshotId): LineupSnapshot? = synchronized(lock) { map[id] }

    fun put(snapshot: LineupSnapshot) {
        synchronized(lock) { map[snapshot.id] = snapshot }
    }
}
