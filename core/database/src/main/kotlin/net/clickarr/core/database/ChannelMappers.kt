package net.clickarr.core.database

import kotlin.time.Duration.Companion.milliseconds
import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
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
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId

fun Channel.toEntity(updatedAt: Instant) = ChannelEntity(
    id = id.value,
    number = number,
    name = name,
    icon = icon?.let { DbJson.json.encodeToString(ChannelIcon.serializer(), it) },
    source = DbJson.json.encodeToString(ProgrammingSource.serializer(), source),
    orderMode = order.name,
    slotRoundingMs = slotRounding?.inWholeMilliseconds,
    seed = seed,
    runsMin = runs?.min,
    runsMax = runs?.max,
    season = holiday?.name,
    lineupId = lineup.value,
    anchorEpochMs = anchor.toEpochMilliseconds(),
    pendingLineupId = pendingLineup?.value,
    pendingAtEpochMs = pendingAt?.toEpochMilliseconds(),
    enabled = enabled,
    updatedAt = updatedAt.toEpochMilliseconds(),
)

fun ChannelEntity.toModel() = Channel(
    id = ChannelId(id),
    number = number,
    name = name,
    icon = icon?.let { DbJson.json.decodeFromString(ChannelIcon.serializer(), it) },
    source = DbJson.json.decodeFromString(ProgrammingSource.serializer(), source),
    order = OrderingMode.valueOf(orderMode),
    slotRounding = slotRoundingMs?.milliseconds,
    seed = seed,
    runs = if (runsMin != null && runsMax != null) EpisodeRuns(runsMin, runsMax) else null,
    holiday = season?.let { name -> Holiday.entries.firstOrNull { it.name == name } },
    lineup = LineupSnapshotId(lineupId),
    anchor = Instant.fromEpochMilliseconds(anchorEpochMs),
    pendingLineup = pendingLineupId?.let(::LineupSnapshotId),
    pendingAt = pendingAtEpochMs?.let(Instant::fromEpochMilliseconds),
    enabled = enabled,
)

fun LineupSnapshot.toEntities(): Pair<LineupSnapshotEntity, List<LineupEntryEntity>> =
    LineupSnapshotEntity(id.value, channelId.value, createdAt.toEpochMilliseconds(), contentHash, entries.size) to
        entries.mapIndexed { i, e ->
            LineupEntryEntity(
                id.value, i, e.ref.provider.value, e.ref.id.value, e.duration.inWholeMilliseconds, e.title, e.subtitle, e.group,
            )
        }

fun toLineup(snapshot: LineupSnapshotEntity, entries: List<LineupEntryEntity>) = LineupSnapshot(
    id = LineupSnapshotId(snapshot.id),
    channelId = ChannelId(snapshot.channelId),
    createdAt = Instant.fromEpochMilliseconds(snapshot.createdAtEpochMs),
    entries = entries.sortedBy { it.position }.map {
        LineupEntry(
            MediaRef(ProviderId(it.providerId), NativeItemId(it.nativeId)), it.durationMs.milliseconds, it.title, it.subtitle, it.groupKey,
        )
    },
    contentHash = snapshot.contentHash,
)

const val CHANNEL_EXTRAS_PREFIX = "ch_extras:"

/**
 * Broadcast schedule and filler config persisted alongside [ChannelEntity] in `sync_state`
 * under `"ch_extras:<channelId>"` so Room schema v7 remains unchanged.
 */
@Serializable
data class ChannelExtras(
    val schedule: ChannelSchedule? = null,
    val filler: FillerConfig? = null,
) {
    val isEmpty: Boolean get() = schedule == null && filler == null
}

fun channelExtrasKey(channelId: String): String = "$CHANNEL_EXTRAS_PREFIX$channelId"

fun Channel.toExtras(): ChannelExtras? = ChannelExtras(schedule, filler).takeUnless { it.isEmpty }

fun encodeChannelExtras(extras: ChannelExtras): String =
    DbJson.json.encodeToString(ChannelExtras.serializer(), extras)

fun decodeChannelExtras(raw: String): ChannelExtras? =
    runCatching { DbJson.json.decodeFromString(ChannelExtras.serializer(), raw) }.getOrNull()

fun Channel.withExtras(extras: ChannelExtras?): Channel =
    if (extras == null) this else copy(schedule = extras.schedule, filler = extras.filler)

fun parseChannelExtras(rows: List<SyncStateEntity>): Map<String, ChannelExtras> {
    if (rows.isEmpty()) return emptyMap()
    val out = HashMap<String, ChannelExtras>(rows.size)
    for (row in rows) {
        if (row.key.startsWith(CHANNEL_EXTRAS_PREFIX)) {
            val extras = decodeChannelExtras(row.value)
            if (extras != null && !extras.isEmpty) {
                out[row.key.removePrefix(CHANNEL_EXTRAS_PREFIX)] = extras
            }
        }
    }
    return out
}
