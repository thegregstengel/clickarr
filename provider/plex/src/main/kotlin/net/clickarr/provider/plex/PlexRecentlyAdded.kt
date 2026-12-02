package net.clickarr.provider.plex

import net.clickarr.core.common.Outcome
import net.clickarr.core.common.flatMap
import net.clickarr.core.model.Playable
import net.clickarr.core.model.ProgrammingSource

/**
 * Newest movies and episodes on a Plex server. A hub groups freshly added TV under a season,
 * so a season entry is expanded to its episodes before anything else is counted.
 */
internal suspend fun resolveRecentlyAdded(
    http: PlexHttp,
    map: PlexMapper,
    base: String,
    source: ProgrammingSource.RecentlyAdded,
): Outcome<List<Playable>> {
    val limit = source.limit.coerceAtLeast(1)
    val collected = ArrayList<Playable>()
    var start = 0
    var more = true
    var page = 0
    while (recentScanContinues(more, page, collected.size, limit)) {
        when (val step = loadRecentPage(http, map, base, source, collected, limit, start)) {
            is Outcome.Failure -> return step
            is Outcome.Success -> {
                more = step.value.more
                start = step.value.nextStart
            }
        }
        page += 1
    }
    return Outcome.Success(collected.distinctBy { it.ref }.take(limit))
}

private fun recentScanContinues(more: Boolean, page: Int, collected: Int, limit: Int): Boolean {
    if (!more) return false
    if (page >= MAX_RECENT_PAGES) return false
    return collected < limit
}

private suspend fun loadRecentPage(
    http: PlexHttp,
    map: PlexMapper,
    base: String,
    source: ProgrammingSource.RecentlyAdded,
    collected: MutableList<Playable>,
    limit: Int,
    start: Int,
): Outcome<RecentCursor> {
    val pageSize = limit.coerceAtLeast(1)
    return http.get(
        PlexHttp.url(base, recentlyAddedPath(source)),
        PlexResponse.serializer(),
        mapOf(
            "X-Plex-Container-Start" to start.toString(),
            "X-Plex-Container-Size" to pageSize.toString(),
        ),
    ).flatMap { response ->
        val meta = response.container.metadata
        val total = response.container.totalSize
        collectRecent(http, map, base, meta, collected, limit).map {
            RecentCursor(more = recentPageContinues(meta.size, pageSize, start, total), nextStart = start + meta.size)
        }
    }
}

/** A short page, an empty page, or a page that reaches totalSize means the hub has no further items. */
private fun recentPageContinues(count: Int, pageSize: Int, start: Int, total: Int?): Boolean {
    if (count < pageSize) return false
    if (total != null && start + count >= total) return false
    return true
}

private fun recentlyAddedPath(source: ProgrammingSource.RecentlyAdded): String {
    val library = source.library ?: return "/library/recentlyAdded"
    return "/library/sections/${library.id.value}/recentlyAdded"
}

private suspend fun collectRecent(
    http: PlexHttp,
    map: PlexMapper,
    base: String,
    metadata: List<PlexMetadata>,
    collected: MutableList<Playable>,
    limit: Int,
): Outcome<Unit> {
    for (item in metadata) {
        if (collected.size >= limit) break
        when (val added = appendRecent(http, map, base, item, collected, limit)) {
            is Outcome.Failure -> return added
            is Outcome.Success -> Unit
        }
    }
    return Outcome.Success(Unit)
}

private suspend fun appendRecent(
    http: PlexHttp,
    map: PlexMapper,
    base: String,
    item: PlexMetadata,
    collected: MutableList<Playable>,
    limit: Int,
): Outcome<Unit> = when (item.type) {
    "movie", "episode" -> {
        (map.item(item) as? Playable)?.let { addPlayable(collected, it, limit) }
        Outcome.Success(Unit)
    }
    "season" -> appendSeason(http, map, base, item, collected, limit)
    else -> Outcome.Success(Unit)
}

private suspend fun appendSeason(
    http: PlexHttp,
    map: PlexMapper,
    base: String,
    season: PlexMetadata,
    collected: MutableList<Playable>,
    limit: Int,
): Outcome<Unit> {
    // No container size: Plex returns the whole season. Sort every episode, then keep what still fits.
    val children = http.get(
        PlexHttp.url(base, "/library/metadata/${season.ratingKey}/children"),
        PlexResponse.serializer(),
    )
    return when (children) {
        is Outcome.Failure -> children
        is Outcome.Success -> {
            val episodes = children.value.container.metadata.filter { it.type == "episode" }.sortedWith(RECENT_EPISODE_ORDER)
            for (episode in episodes) {
                if (collected.size >= limit) break
                (map.item(episode) as? Playable)?.let { addPlayable(collected, it, limit) }
            }
            Outcome.Success(Unit)
        }
    }
}

/** Newest addedAt first. Equal timestamps keep the later season, then the later episode. */
private val RECENT_EPISODE_ORDER: Comparator<PlexMetadata> =
    compareByDescending<PlexMetadata> { it.addedAt ?: 0L }
        .thenByDescending { it.parentIndex ?: 0 }
        .thenByDescending { it.index ?: 0 }

private fun addPlayable(collected: MutableList<Playable>, item: Playable, limit: Int) {
    if (collected.size >= limit) return
    if (collected.any { it.ref == item.ref }) return
    collected.add(item)
}

private data class RecentCursor(val more: Boolean, val nextStart: Int)

/** Hub pages skipped for albums, photos, and artists. Five pages is enough to fill a channel limit. */
private const val MAX_RECENT_PAGES = 5
