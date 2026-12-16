package net.clickarr.feature.channels

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.common.titleSortKey
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.Show
import net.clickarr.provider.api.MediaProvider
import net.clickarr.provider.api.allPages

/** Loads library content for the Custom channel wizard. Kept out of the ViewModel for detekt limits. */
internal class EditorLoader(private val provider: () -> MediaProvider?) {
    suspend fun libraries(): Outcome<List<Library>> {
        val p = provider() ?: return noServer()
        return when (val r = p.libraries()) {
            is Outcome.Success -> Outcome.Success(
                r.value.filter { it.kind != LibraryKind.OTHER }.sortedBy { titleSortKey(it.name) },
            )
            is Outcome.Failure -> r
        }
    }

    suspend fun collections(
        lib: Library,
        selected: MediaRef? = null,
        bulkAllowed: Boolean = true,
    ): Outcome<EditorStep.PickCollection> {
        val p = provider() ?: return noServer()
        return when (val r = p.collections(lib.ref)) {
            is Outcome.Success -> Outcome.Success(
                EditorStep.PickCollection(
                    lib,
                    r.value.sortedBy { titleSortKey(it.name) },
                    selected = setOfNotNull(selected),
                    bulkAllowed = bulkAllowed,
                ),
            )
            is Outcome.Failure -> Outcome.Failure(r.error)
        }
    }

    suspend fun playlists(
        lib: Library,
        selected: MediaRef? = null,
        bulkAllowed: Boolean = true,
    ): Outcome<EditorStep.PickPlaylist> {
        val p = provider() ?: return noServer()
        return when (val r = p.playlists()) {
            is Outcome.Success -> Outcome.Success(
                EditorStep.PickPlaylist(
                    lib,
                    r.value.sortedBy { titleSortKey(it.name) },
                    selected = setOfNotNull(selected),
                    bulkAllowed = bulkAllowed,
                ),
            )
            is Outcome.Failure -> Outcome.Failure(r.error)
        }
    }

    suspend fun library(
        lib: Library,
        filter: MediaFilter = MediaFilter(),
        selected: Set<MediaRef> = emptySet(),
        preloaded: List<LibraryTitle>? = null,
    ): Outcome<EditorStep.PickLibrary> {
        val rows = preloaded ?: run {
            val p = provider() ?: return noServer()
            when (val loaded = loadTitles(p, lib)) {
                is Outcome.Success -> loaded.value
                is Outcome.Failure -> return Outcome.Failure(loaded.error)
            }
        }
        val genres = rows.flatMap { it.genres }.distinct().sortedBy(::titleSortKey)
        val decades = rows.mapNotNull { it.year }.map { it - it % 10 }.distinct().sorted()
        val contentRatings = rows.mapNotNull { it.contentRating }
            .distinct()
            .sortedWith(compareBy<String>({ ratingRank(it) }, { it.lowercase() }))
        val networks = rows.mapNotNull { it.network?.trim()?.takeIf(String::isNotEmpty) }.distinct().sortedBy(::titleSortKey)
        val studios = rows.mapNotNull { it.studio?.trim()?.takeIf(String::isNotEmpty) }.distinct().sortedBy(::titleSortKey)
        val labels = rows.flatMap { it.labels }.map(String::trim).filter(String::isNotEmpty).distinct().sortedBy(::titleSortKey)
        val collections = provider()?.collections(lib.ref)?.fold(
            { it.sortedBy { c -> c.name.lowercase() } },
            { emptyList() },
        ) ?: emptyList()
        return Outcome.Success(
            EditorStep.PickLibrary(
                library = lib,
                genres = genres,
                decades = decades,
                contentRatings = contentRatings,
                filter = filter,
                titles = rows,
                selected = selected,
                collections = collections,
                networks = networks,
                studios = studios,
                labels = labels,
            ),
        )
    }

    /**
     * Opens the create-time picker for [source], with filters/titles/collection/playlist prefilled.
     * Resolves the parent library when the source does not store one.
     */
    suspend fun pickerForEdit(source: ProgrammingSource): Outcome<EditorStep> {
        val mode = modeFor(source)
            ?: return Outcome.Failure(ClickarrError.Invalid("This channel's content cannot be edited here"))
        val resolved = when (val r = resolveLibrary(source)) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> return r
        }
        val (lib, preloaded) = resolved
        return when (mode) {
            ChannelMode.LIBRARY -> {
                val (filter, selected) = libraryPrefill(source)
                library(lib, filter, selected, preloaded = preloaded)
            }
            ChannelMode.COLLECTION -> collections(lib, (source as ProgrammingSource.Collection).ref, bulkAllowed = false)
            ChannelMode.PLAYLIST -> playlists(lib, (source as ProgrammingSource.Playlist).ref, bulkAllowed = false)
            ChannelMode.RECENTLY_ADDED -> Outcome.Failure(ClickarrError.Invalid("This channel's content cannot be edited here"))
        }
    }

    /**
     * One row per leaf source. Library, collection, and playlist titles come from the server.
     * A missing server or a removed item becomes "Library", "Collection", or "Playlist".
     */
    suspend fun summarizeSources(source: ProgrammingSource): List<SourceItem> {
        val leaves = EditorSourcesOps.flatten(source)
        val names = resolveNames(leaves)
        return leaves.map { EditorSourcesOps.describe(it, names) }
    }

    /** Every page of movies, shows, or videos, so Library is not stuck on the first container page. */
    private suspend fun loadTitles(p: MediaProvider, lib: Library): Outcome<List<LibraryTitle>> {
        val outcome: Outcome<List<LibraryTitle>> = when (lib.kind) {
            LibraryKind.MOVIES -> allPages { p.movies(lib.ref, it) }.map { movies -> movies.map(::fromMovie) }
            LibraryKind.SHOWS -> allPages { p.shows(lib.ref, it) }.map { shows -> shows.map(::fromShow) }
            LibraryKind.MUSIC_VIDEOS, LibraryKind.HOME_VIDEOS -> allPages { p.videos(lib.ref, it) }.map { videos ->
                videos.map { v ->
                    LibraryTitle(
                        ref = v.ref,
                        title = v.title,
                        year = v.year,
                        genres = v.genres,
                        detail = listOfNotNull(v.artist, v.album).takeIf { it.isNotEmpty() }?.joinToString(" · "),
                        contentRating = v.contentRating,
                        labels = v.labels,
                        runtimeMinutes = v.runtime.inWholeMinutes.toInt().takeIf { it > 0 },
                    )
                }
            }
            LibraryKind.OTHER -> Outcome.Success(emptyList())
        }
        return when (outcome) {
            is Outcome.Success -> Outcome.Success(
                withContext(Dispatchers.Default) {
                    outcome.value
                        .map { it to titleSortKey(it.title) }
                        .sortedBy { it.second }
                        .map { it.first }
                },
            )
            is Outcome.Failure -> outcome
        }
    }

    private suspend fun resolveLibrary(source: ProgrammingSource): Outcome<Pair<Library, List<LibraryTitle>?>> {
        val libs = when (val r = libraries()) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> return r
        }
        if (libs.isEmpty()) return Outcome.Failure(ClickarrError.Invalid("No libraries on this server"))
        return when (source) {
            is ProgrammingSource.Library -> libs.firstOrNull { it.ref == source.library }?.let { Outcome.Success(it to null) }
                ?: Outcome.Failure(ClickarrError.NotFound("That library is no longer on this server"))
            is ProgrammingSource.Shows -> findLibraryWithRefs(libs.filter { it.kind == LibraryKind.SHOWS }, source.shows)
            is ProgrammingSource.Explicit -> findLibraryWithRefs(
                libs.filter { it.kind in EXPLICIT_LIBRARY_KINDS },
                source.items,
            )
            is ProgrammingSource.Collection -> findLibraryForCollection(libs, source.ref).map { it to null }
            is ProgrammingSource.Playlist -> Outcome.Success(libs.first() to null)
            is ProgrammingSource.Union -> Outcome.Failure(
                ClickarrError.Invalid("This channel's content cannot be edited here"),
            )
            is ProgrammingSource.RecentlyAdded -> recentLibrary(libs, source.library)
        }
    }

    private suspend fun findLibraryWithRefs(
        libs: List<Library>,
        refs: List<MediaRef>,
    ): Outcome<Pair<Library, List<LibraryTitle>?>> {
        if (libs.isEmpty()) {
            return Outcome.Failure(ClickarrError.NotFound("No matching library on this server"))
        }
        val p = provider()
        val want = refs.toSet()
        val match = when {
            refs.isEmpty() || p == null -> null
            else -> scanLibsForTitles(p, libs, want)
        }
        return when {
            p == null && refs.isNotEmpty() -> noServer()
            match is Outcome.Failure -> match
            match is Outcome.Success -> match
            // Titles may have been removed; still open a picker so the user can reselect.
            else -> Outcome.Success(libs.first() to null)
        }
    }

    private suspend fun scanLibsForTitles(
        p: MediaProvider,
        libs: List<Library>,
        want: Set<MediaRef>,
    ): Outcome<Pair<Library, List<LibraryTitle>?>>? {
        for (lib in libs) {
            when (val loaded = loadTitles(p, lib)) {
                is Outcome.Success -> if (loaded.value.any { it.ref in want }) {
                    return Outcome.Success(lib to loaded.value)
                }
                is Outcome.Failure -> return Outcome.Failure(loaded.error)
            }
        }
        return null
    }

    private suspend fun findLibraryForCollection(libs: List<Library>, ref: MediaRef): Outcome<Library> {
        val p = provider() ?: return noServer()
        val match = scanLibsForCollection(p, libs, ref)
        return when (match) {
            is Outcome.Failure -> match
            is Outcome.Success -> match
            null -> Outcome.Success(libs.first())
        }
    }

    private suspend fun scanLibsForCollection(
        p: MediaProvider,
        libs: List<Library>,
        ref: MediaRef,
    ): Outcome<Library>? {
        for (lib in libs) {
            when (val r = p.collections(lib.ref)) {
                is Outcome.Success -> if (r.value.any { it.ref == ref }) return Outcome.Success(lib)
                is Outcome.Failure -> return Outcome.Failure(r.error)
            }
        }
        return null
    }

    private fun libraryPrefill(source: ProgrammingSource): Pair<MediaFilter, Set<MediaRef>> = when (source) {
        is ProgrammingSource.Library -> source.filter to emptySet()
        is ProgrammingSource.Shows -> MediaFilter() to source.shows.toSet()
        is ProgrammingSource.Explicit -> MediaFilter() to source.items.toSet()
        else -> MediaFilter() to emptySet()
    }

    private fun fromMovie(m: Movie) = LibraryTitle(
        m.ref,
        m.title,
        m.year,
        m.genres,
        contentRating = m.contentRating,
        studio = m.studio,
        labels = m.labels,
        runtimeMinutes = m.runtime.inWholeMinutes.toInt().takeIf { it > 0 },
    )

    private fun fromShow(s: Show) = LibraryTitle(
        s.ref,
        s.title,
        s.year,
        s.genres,
        detail = "${s.episodeCount} episodes",
        contentRating = s.contentRating,
        studio = s.studio,
        network = s.network,
        labels = s.labels,
    )

    private fun <T> noServer(): Outcome<T> =
        Outcome.Failure(ClickarrError.Invalid("No server connected"))

    private fun ratingRank(rating: String): Int =
        KNOWN_RATINGS.indexOfFirst { it.equals(rating, ignoreCase = true) }.takeIf { it >= 0 } ?: Int.MAX_VALUE

    private suspend fun resolveNames(leaves: List<ProgrammingSource>): SourceNames {
        val p = provider() ?: return SourceNames()
        val needLibraries = leaves.any { sourceNeedsLibraryName(it) }
        val libraries = if (!needLibraries) {
            emptyMap()
        } else {
            when (val r = p.libraries()) {
                is Outcome.Success -> r.value.associate { it.ref to it.name }
                is Outcome.Failure -> emptyMap()
            }
        }
        val playlists = if (leaves.none { it is ProgrammingSource.Playlist }) {
            emptyMap()
        } else {
            when (val r = p.playlists()) {
                is Outcome.Success -> r.value.associate { it.ref to it.name }
                is Outcome.Failure -> emptyMap()
            }
        }
        return SourceNames(libraries, collectionNames(p, leaves, libraries.keys), playlists)
    }

    private suspend fun collectionNames(
        p: MediaProvider,
        leaves: List<ProgrammingSource>,
        libraryRefs: Set<MediaRef>,
    ): Map<MediaRef, String> {
        val fromSources = leaves.filterIsInstance<ProgrammingSource.Collection>().map { it.ref }
        val fromFilters = leaves.filterIsInstance<ProgrammingSource.Library>().flatMap { it.filter.excludeCollections }
        val wanted = (fromSources + fromFilters).toSet()
        if (wanted.isEmpty() || libraryRefs.isEmpty()) return emptyMap()
        val found = linkedMapOf<MediaRef, String>()
        fun keep(items: List<Collection>) {
            for (item in items) {
                if (item.ref in wanted) found[item.ref] = item.name
            }
        }
        for (ref in libraryRefs) {
            if (wanted.all { it in found }) break
            when (val r = p.collections(ref)) {
                is Outcome.Success -> keep(r.value)
                is Outcome.Failure -> Unit
            }
        }
        return found
    }

    companion object {
        private val KNOWN_RATINGS = listOf(
            "TV-Y", "TV-Y7", "TV-Y7-FV", "G", "TV-G", "PG", "TV-PG", "PG-13", "TV-14", "R", "TV-MA", "NC-17",
        )
        private val EXPLICIT_LIBRARY_KINDS = setOf(
            LibraryKind.MOVIES,
            LibraryKind.MUSIC_VIDEOS,
            LibraryKind.HOME_VIDEOS,
        )
    }
}

/** Recently added names a library when one was chosen. With no library, the first server library keeps the type filled. */
private fun recentLibrary(libs: List<Library>, ref: MediaRef?): Outcome<Pair<Library, List<LibraryTitle>?>> {
    if (ref == null) return Outcome.Success(libs.first() to null)
    val match = libs.firstOrNull { it.ref == ref }
        ?: return Outcome.Failure(ClickarrError.NotFound("That library is no longer on this server"))
    return Outcome.Success(match to null)
}

private fun sourceNeedsLibraryName(source: ProgrammingSource): Boolean = when (source) {
    is ProgrammingSource.Library, is ProgrammingSource.Collection -> true
    is ProgrammingSource.RecentlyAdded -> source.library != null
    else -> false
}

private fun <T, R> Outcome<T>.fold(onSuccess: (T) -> R, onFailure: (ClickarrError) -> R): R = when (this) {
    is Outcome.Success -> onSuccess(value)
    is Outcome.Failure -> onFailure(error)
}
