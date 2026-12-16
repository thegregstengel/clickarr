package net.clickarr.data

import kotlin.time.Duration
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import net.clickarr.core.common.AppTime
import net.clickarr.core.database.CHANNEL_EXTRAS_PREFIX
import net.clickarr.core.database.ClickarrDatabase
import net.clickarr.core.database.SyncStateEntity
import net.clickarr.core.database.channelExtrasKey
import net.clickarr.core.database.decodeChannelExtras
import net.clickarr.core.database.encodeChannelExtras
import net.clickarr.core.database.parseChannelExtras
import net.clickarr.core.database.toEntities
import net.clickarr.core.database.toExtras
import net.clickarr.core.database.toModel
import net.clickarr.core.database.withExtras
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.Episode
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.Movie
import net.clickarr.core.model.Playable
import net.clickarr.core.model.Video
import net.clickarr.core.model.referencedLineups

internal suspend fun loadHydratedChannels(db: ClickarrDatabase): List<Channel> {
    val extrasById = parseChannelExtras(db.syncState().byPrefix(CHANNEL_EXTRAS_PREFIX))
    return db.channels().all().map { row -> row.toModel().withExtras(extrasById[row.id]) }
}

internal suspend fun loadHydratedChannel(db: ClickarrDatabase, id: ChannelId): Channel? {
    val entity = db.channels().byId(id.value) ?: return null
    val extras = db.syncState().get(channelExtrasKey(id.value))?.let(::decodeChannelExtras)
    return entity.toModel().withExtras(extras)
}

internal suspend fun writeChannelExtras(db: ClickarrDatabase, channel: Channel) {
    val key = channelExtrasKey(channel.id.value)
    val extras = channel.toExtras()
    if (extras == null) {
        db.syncState().delete(key)
    } else {
        db.syncState().put(SyncStateEntity(key, encodeChannelExtras(extras)))
    }
}

internal suspend fun insertSnapshots(db: ClickarrDatabase, snapshots: List<LineupSnapshot>) {
    snapshots.forEach { snapshot ->
        val (snapEntity, entryEntities) = snapshot.toEntities()
        db.lineups().insert(snapEntity, entryEntities)
    }
}

/** Delete snapshots not referenced by any channel's base, pending, daypart, or filler lineups. */
internal suspend fun deleteOrphanLineups(db: ClickarrDatabase) {
    val referenced = loadHydratedChannels(db)
        .flatMap { it.referencedLineups() }
        .map { it.value }
        .toSet()
    db.lineups().allSnapshots().forEach { snap ->
        if (snap.id !in referenced) db.lineups().delete(snap.id)
    }
}

internal fun Playable.toLineupEntry(): LineupEntry = when (this) {
    is Episode -> LineupEntry(ref, runtime, showTitle, "S${seasonIndex}E$episodeIndex $title", group = show.id.value)
    is Movie -> LineupEntry(ref, runtime, title, year?.toString())
    is Video -> LineupEntry(
        ref = ref,
        duration = runtime,
        title = title,
        subtitle = artist?.takeIf { it.isNotBlank() } ?: album?.takeIf { it.isNotBlank() },
        group = artist?.takeIf { it.isNotBlank() } ?: "video:${kind.name}",
    )
}

/**
 * With slot rounding, start the schedule on a wall-clock boundary (7:00, 7:30) in the local time
 * zone so the guide columns line up with the clock. Without it, the anchor is simply now.
 */
internal fun alignedAnchor(now: Instant, rounding: Duration?): Instant {
    if (rounding == null || rounding <= Duration.ZERO) return now
    val tz = AppTime.zone
    val local = now.toLocalDateTime(tz)
    val minutesIntoDay = local.hour * 60 + local.minute
    val step = rounding.inWholeMinutes.toInt().coerceAtLeast(1)
    val floored = minutesIntoDay - minutesIntoDay % step
    val boundary = LocalDateTime(local.date, LocalTime(floored / 60, floored % 60))
    return boundary.toInstant(tz)
}
