package net.clickarr.feature.channels

import net.clickarr.core.common.Outcome
import net.clickarr.core.common.titleSortKey
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.Show
import net.clickarr.feature.channels.HolidaysViewModel.Mode
import net.clickarr.feature.channels.HolidaysViewModel.Option
import net.clickarr.provider.api.MediaProvider
import net.clickarr.provider.api.Page
import net.clickarr.provider.api.PageOf

/**
 * Holiday picker reads and source mapping, kept out of [HolidaysViewModel] for detekt limits.
 * [options] and [sourceFor] are pure. [load] pages movies and shows, and reads playlists once for the server.
 */
internal object HolidaysOps {
    /** One pass over the server for the holiday picker. */
    data class Scan(
        val movies: Map<Library, List<Movie>>,
        val shows: Map<Library, List<Show>>,
        val collections: List<Pair<Library, Collection>>,
        val playlists: List<Playlist>,
    )

    /**
     * Reads every library the holiday picker can use.
     * Playlists are server-wide, so they are fetched once, outside the per-library loop.
     * A playlist or collection failure leaves that list empty and does not block the other modes.
     */
    suspend fun load(provider: MediaProvider): Outcome<Scan> {
        val libraries = when (val r = provider.libraries()) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> return r
        }
        val playlists = (provider.playlists() as? Outcome.Success)?.value.orEmpty()
        return Outcome.Success(assemble(provider, libraries, playlists))
    }

    fun options(scan: Scan, mode: Mode): List<Option> = when (mode) {
        Mode.GENRES -> scan.movies.values.flatten().flatMap { it.genres }.groupingBy { it }.eachCount().entries
            .sortedBy { titleSortKey(it.key) }
            .map { (genre, n) -> Option(genre, genre, "$n movies") }
        Mode.COLLECTIONS -> scan.collections.sortedBy { titleSortKey(it.second.name) }.map { (lib, c) ->
            val detail = listOfNotNull(c.itemCount?.let { "$it items" }, lib.name).joinToString(" · ")
            Option(key(c.ref), c.name, detail)
        }
        Mode.SELECTION -> scan.movies.values.flatten().sortedBy { titleSortKey(it.title) }
            .map { m -> Option(key(m.ref), m.title, m.year?.toString()) }
        Mode.PLAYLISTS -> scan.playlists.sortedBy { titleSortKey(it.name) }.map { playlist ->
            Option(key(playlist.ref), playlist.name, playlist.itemCount?.let { "$it items" })
        }
        Mode.SHOWS -> scan.shows.values.flatten().sortedBy { titleSortKey(it.title) }.map { show ->
            val detail = listOfNotNull("${show.episodeCount} episodes", show.year?.toString())
            Option(key(show.ref), show.title, detail.joinToString(" · "))
        }
    }

    /**
     * One playlist, collection, or genre library stays a single source. Several become a union.
     * Picked TV shows stay one [ProgrammingSource.Shows] list. Picked movies stay one explicit list.
     */
    fun sourceFor(scan: Scan, mode: Mode, picked: Set<String>): ProgrammingSource {
        val parts: List<ProgrammingSource> = when (mode) {
            Mode.GENRES -> scan.movies.entries
                .filter { (_, movies) -> movies.any { m -> m.genres.any { it in picked } } }
                .map { (lib, _) -> ProgrammingSource.Library(lib.ref, MediaFilter(genres = picked)) }
            Mode.COLLECTIONS -> scan.collections.filter { (_, c) -> key(c.ref) in picked }
                .map { (_, c) -> ProgrammingSource.Collection(c.ref) }
            Mode.SELECTION -> listOf(
                ProgrammingSource.Explicit(scan.movies.values.flatten().filter { key(it.ref) in picked }.map { it.ref }),
            )
            Mode.PLAYLISTS -> scan.playlists.filter { key(it.ref) in picked }
                .map { playlist -> ProgrammingSource.Playlist(playlist.ref) }
            Mode.SHOWS -> listOf(
                ProgrammingSource.Shows(scan.shows.values.flatten().filter { key(it.ref) in picked }.map { it.ref }),
            )
        }
        return parts.singleOrNull() ?: ProgrammingSource.Union(parts)
    }

    private suspend fun assemble(provider: MediaProvider, libraries: List<Library>, playlists: List<Playlist>): Scan {
        val movies = LinkedHashMap<Library, List<Movie>>()
        val shows = LinkedHashMap<Library, List<Show>>()
        val collections = ArrayList<Pair<Library, Collection>>()
        for (lib in libraries) {
            when (lib.kind) {
                LibraryKind.MOVIES -> movies[lib] = pageAll(MAX_MOVIES) { provider.movies(lib.ref, it) }
                LibraryKind.SHOWS -> shows[lib] = pageAll(MAX_SHOWS) { provider.shows(lib.ref, it) }
                LibraryKind.MUSIC_VIDEOS, LibraryKind.HOME_VIDEOS, LibraryKind.OTHER -> Unit
            }
            (provider.collections(lib.ref) as? Outcome.Success)?.value?.forEach { collections += lib to it }
        }
        return Scan(movies, shows, collections, playlists)
    }

    /** Pages until the server runs out or [cap] items have been collected, whichever comes first. */
    private suspend fun <T> pageAll(cap: Int, fetch: suspend (Page) -> Outcome<PageOf<T>>): List<T> {
        val all = ArrayList<T>()
        var page = Page.first()
        while (true) {
            val batch = (fetch(page) as? Outcome.Success)?.value ?: return all
            all += batch.items
            if (!batch.hasMore || all.size >= cap) return all
            page = page.next()
        }
    }

    private fun key(ref: MediaRef) = "${ref.provider.value}/${ref.id.value}"

    private const val MAX_MOVIES = 5_000
    private const val MAX_SHOWS = 5_000
}
