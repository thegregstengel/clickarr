package net.clickarr.provider.jellyfin

import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Playable
import net.clickarr.core.model.ProgrammingSource

/**
 * Newest movies and episodes on a Jellyfin server, newest first.
 * [fields] must include MediaSources so each item carries a real duration.
 * A null library omits ParentId, so the list covers the whole server.
 */
internal suspend fun resolveRecentlyAdded(
    http: JellyfinHttp,
    map: JellyfinMapper,
    base: String,
    userId: String,
    source: ProgrammingSource.RecentlyAdded,
    fields: String,
): Outcome<List<Playable>> {
    val limit = source.limit.coerceAtLeast(1)
    val url = JellyfinHttp.url(
        base,
        "/Items",
        "userId" to userId,
        "includeItemTypes" to "Movie,Episode",
        "recursive" to "true",
        "sortBy" to "DateCreated",
        "sortOrder" to "Descending",
        "limit" to limit.toString(),
        "fields" to fields,
        "parentId" to source.library?.id?.value,
    )
    return http.get(url, JfItems.serializer()).map { response ->
        response.items.mapNotNull { map.item(it) as? Playable }.distinctBy { it.ref }.take(limit)
    }
}
