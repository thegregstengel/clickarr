package net.clickarr.provider.api

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.LocalDate
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Episode
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaItem
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.Playable
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.Season
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import net.clickarr.core.model.decadeSet

/** Helpers every provider needs: paging to the end, gathering per-item results, and evaluating a [MediaFilter]. */

/** Every page of a paged listing, stopping at the first failure. */
suspend fun <T> allPages(fetch: suspend (Page) -> Outcome<PageOf<T>>): Outcome<List<T>> {
    val out = ArrayList<T>()
    var page = Page.first()
    while (true) {
        val p = when (val result = fetch(page)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> return result
        }
        out += p.items
        if (!p.hasMore || p.items.isEmpty()) return Outcome.Success(out)
        // Advance by how many came back: servers may return fewer than [Page.size] per call.
        page = Page(page.offset + p.items.size, page.size)
    }
}

/**
 * When a server omits a total count: empty or short page means end; a full page means try one more.
 * Callers that know the real total should pass that instead.
 */
fun pageTotalWhenUnknown(page: Page, itemCount: Int): Int = when {
    itemCount == 0 -> page.offset
    itemCount < page.size -> page.offset + itemCount
    else -> page.offset + itemCount + 1
}

/** [fetch] for each input in order, concatenated, stopping at the first failure. */
suspend fun <I, T> collectAll(inputs: List<I>, fetch: suspend (I) -> Outcome<List<T>>): Outcome<List<T>> {
    val out = ArrayList<T>()
    for (i in inputs) {
        when (val r = fetch(i)) {
            is Outcome.Success -> out += r.value
            is Outcome.Failure -> return r
        }
    }
    return Outcome.Success(out)
}

/**
 * Bounded-concurrency [fetch] preserving input order so multi-show channels resolve in parallel without
 * overwhelming a home NAS. Stops and returns the first failure in input order.
 */
suspend fun <I, T> collectAllConcurrent(
    inputs: List<I>,
    parallelism: Int = DEFAULT_PARALLELISM,
    fetch: suspend (I) -> Outcome<List<T>>,
): Outcome<List<T>> {
    if (inputs.size <= 1) return collectAll(inputs, fetch)
    val gate = Semaphore(parallelism.coerceAtLeast(1))
    val results = coroutineScope {
        inputs.map { input ->
            async { gate.withPermit { fetch(input) } }
        }.awaitAll()
    }
    val out = ArrayList<T>()
    for (r in results) {
        when (r) {
            is Outcome.Success -> out += r.value
            is Outcome.Failure -> return r
        }
    }
    return Outcome.Success(out)
}

/** The MIME type a player expects for a container name as servers report it, or null to let the player sniff. */
fun mimeFor(container: String?): String? = when (container?.lowercase()) {
    "mp4", "m4v" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "webm" -> "video/webm"
    "ts", "mpegts" -> "video/mp2t"
    else -> null
}

/**
 * Client-side evaluation of a MediaFilter against normalized items (proposal 6.2: no tag-id round trips).
 * A missing year fails a decade or year bound. A decade and a year range both have to match.
 */
fun MediaFilter.matches(item: MediaItem): Boolean =
    matchesYears(item.year) && matchesTags(item) && matchesRuntime(item)

private fun MediaFilter.matchesYears(year: Int?): Boolean {
    val decades = decadeSet()
    val decadeOk = decades.isEmpty() || (year != null && decades.any { start -> year in start until start + DECADE_YEARS })
    val fromOk = yearFrom == null || (year != null && year >= yearFrom!!)
    val toOk = yearTo == null || (year != null && year <= yearTo!!)
    return decadeOk && fromOk && toOk
}

private fun MediaFilter.matchesTags(item: MediaItem): Boolean {
    val genreOk = genres.isEmpty() || item.genres.any { g -> genres.any { wanted -> wanted.equals(g, ignoreCase = true) } }
    val studioOk = studios.isEmpty() || item.studioOrNull().matchesAny(studios)
    val networkOk = networks.isEmpty() || (item as? Show)?.network.matchesAny(networks)
    val ratingOk = contentRatings.isEmpty() || item.contentRating.matchesAny(contentRatings)
    val labelOk = labels.isEmpty() || item.labels.any { l -> labels.any { wanted -> wanted.equals(l, ignoreCase = true) } }
    return genreOk && studioOk && networkOk && ratingOk && labelOk
}

private fun MediaFilter.matchesRuntime(item: MediaItem): Boolean {
    val min = minRuntimeMinutes
    val max = maxRuntimeMinutes
    if ((min == null && max == null) || item !is Playable) return true
    val mins = item.runtime.inWholeMinutes
    val minOk = min == null || mins >= min
    val maxOk = max == null || mins <= max
    return minOk && maxOk
}

/**
 * Drops playables that belong to [excludeCollections]. An empty set makes no extra requests.
 * If any collection cannot be resolved, the failure is returned as-is so a deleted collection
 * does not silently leave its titles in the channel.
 */
suspend fun <T : Playable> MediaProvider.applyExclusionCollections(
    items: List<T>,
    excludeCollections: Set<MediaRef>,
): Outcome<List<T>> {
    if (excludeCollections.isEmpty()) return Outcome.Success(items)
    return collectAllConcurrent(excludeCollections.toList()) { ref ->
        resolve(ProgrammingSource.Collection(ref))
    }.map { excludedItems ->
        val excluded = excludedItems.map { it.ref }.toSet()
        items.filterNot { it.ref in excluded }
    }
}

private fun MediaItem.studioOrNull(): String? = when (this) {
    is Movie -> studio
    is Show -> studio
    is Episode, is Season, is Video -> null
}

private fun String?.matchesAny(wanted: Set<String>): Boolean {
    val value = this?.trim().orEmpty()
    return value.isNotEmpty() && wanted.any { it.trim().equals(value, ignoreCase = true) }
}

/** Parses an ISO-8601 date prefix (`YYYY-MM-DD`) from Plex `originallyAvailableAt` or Jellyfin `PremiereDate`. */
fun parseIsoDate(raw: String?): LocalDate? {
    val trimmed = raw?.trim()?.takeIf { it.length >= ISO_DATE_LENGTH } ?: return null
    return runCatching { LocalDate.parse(trimmed.substring(0, ISO_DATE_LENGTH)) }.getOrNull()
}

private const val ISO_DATE_LENGTH = 10
private const val DECADE_YEARS = 10
private const val DEFAULT_PARALLELISM = 6
