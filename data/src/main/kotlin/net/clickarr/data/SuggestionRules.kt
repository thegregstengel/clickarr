package net.clickarr.data

import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.Collection
import net.clickarr.core.model.EpisodeRuns
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaItem
import net.clickarr.core.model.Movie
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import net.clickarr.data.ChannelSuggester.Suggestion

/** What the suggester read from the server, library by library. */
@Suppress("LongParameterList")
data class LibraryScan(
    val shows: Map<Library, List<Show>>,
    val movies: Map<Library, List<Movie>>,
    val collections: List<Pair<Library, Collection>>,
    val playlists: List<Playlist>,
    val providerId: ProviderId? = null,
    val recentlyAddedCount: Int = 0,
    val musicVideoLibraries: List<Library> = emptyList(),
    val homeVideoLibraries: List<Library> = emptyList(),
    val musicVideos: Map<Library, List<Video>> = emptyMap(),
    val homeVideos: Map<Library, List<Video>> = emptyMap(),
) {
    val titleCount: Int
        get() = shows.values.sumOf { it.size } +
            movies.values.sumOf { it.size } +
            musicVideos.values.sumOf { it.size } +
            homeVideos.values.sumOf { it.size }
}

/**
 * The rules behind "Suggest channels": what a person with an afternoon would make from this library.
 * Rerun channels for the shows with the most episodes, the collections someone bothered to curate,
 * the genres, networks, studios, and decades with enough to fill a day, one shuffled movie channel,
 * and playlists. Every suggestion plays back to back; padded slots are a choice, not a default.
 * Thresholds scale down for a small library, which gets what it has rather than nothing. Pure, so it
 * is unit tested directly.
 */
object SuggestionRules {
    /** Minimum sizes before a grouping is worth a channel. */
    @Suppress("LongParameterList")
    data class Thresholds(
        val rerunEpisodes: Int,
        val collectionItems: Int,
        val genreShows: Int,
        val genreMovies: Int,
        val networkShows: Int,
        val studioMovies: Int,
        val decadeShows: Int,
        val decadeMovies: Int,
        val allMovies: Int,
        val playlistItems: Int,
        val minRecentlyAdded: Int = 5,
    )

    val NORMAL = Thresholds(
        rerunEpisodes = 12, collectionItems = 2, genreShows = 5, genreMovies = 12,
        networkShows = 4, studioMovies = 6,
        decadeShows = 6, decadeMovies = 15, allMovies = 20, playlistItems = 3, minRecentlyAdded = 5,
    )
    val SMALL = Thresholds(
        rerunEpisodes = 2, collectionItems = 2, genreShows = 2, genreMovies = 2,
        networkShows = 2, studioMovies = 2,
        decadeShows = 2, decadeMovies = 2, allMovies = 3, playlistItems = 2, minRecentlyAdded = 2,
    )

    /** A grouping of genre tags that reads as one channel: "Cartoons" is Animation plus Children plus Kids. */
    data class Theme(val name: String, val tags: Set<String>, val glyph: String)

    fun plan(scan: LibraryScan, existing: Set<String> = emptySet()): List<Suggestion> {
        val t = if (scan.titleCount < SMALL_LIBRARY) SMALL else NORMAL
        val out = ArrayList<Suggestion>()
        out += reruns(scan, t).take(MAX_RERUNS)
        out += recentlyAdded(scan, t)
        out += videoChannels(scan)
        out += collections(scan, t).take(MAX_COLLECTIONS)
        out += themes(scan, t).take(MAX_THEMES)
        out += networks(scan, t).take(MAX_NETWORKS)
        out += studios(scan, t).take(MAX_STUDIOS)
        out += decades(scan, t).take(MAX_DECADES)
        out += movieChannels(scan, t).take(1)
        out += playlists(scan, t).take(MAX_PLAYLISTS)
        return out.filter { it.name.lowercase() !in existing }.distinctBy { it.name.lowercase() }.take(ChannelSuggester.MAX)
    }

    /**
     * One channel of whatever just arrived. Placed before the later rules so a large library
     * cannot push it past the suggestion cap.
     */
    fun recentlyAdded(scan: LibraryScan, t: Thresholds): List<Suggestion> {
        val server = scan.providerId ?: return emptyList()
        if (scan.recentlyAddedCount < t.minRecentlyAdded) return emptyList()
        return listOf(
            Suggestion(
                "Recently Added",
                ProgrammingSource.RecentlyAdded(providerId = server),
                glyph("sparkles"),
                OrderingMode.SEQUENTIAL,
                null,
                "Newest movies and episodes, in the order they were added",
            ),
        )
    }

    /** Music video ("MTV") and home video ("Home Movies") channels when those libraries have items. */
    fun videoChannels(scan: LibraryScan): List<Suggestion> {
        val out = ArrayList<Suggestion>()
        activeVideoLibraries(scan.musicVideos, scan.musicVideoLibraries).forEachIndexed { index, (lib, count) ->
            val name = if (index == 0) "MTV" else lib.name
            val reason = count?.let { "$it music videos, shuffled" } ?: "Music videos, shuffled"
            out += Suggestion(
                name = name,
                source = ProgrammingSource.Library(lib.ref),
                icon = ChannelIcon.Badge("MTV", "Music TV", MTV_BADGE_ACCENT),
                order = OrderingMode.SHUFFLE,
                slotRounding = null,
                reason = reason,
            )
        }
        activeVideoLibraries(scan.homeVideos, scan.homeVideoLibraries).forEachIndexed { index, (lib, count) ->
            val name = if (index == 0) "Home Movies" else lib.name
            val reason = count?.let { "$it home videos, shuffled" } ?: "Home videos, shuffled"
            out += Suggestion(
                name = name,
                source = ProgrammingSource.Library(lib.ref),
                icon = glyph("video"),
                order = OrderingMode.SHUFFLE,
                slotRounding = null,
                reason = reason,
            )
        }
        return out
    }

    /** One show, all its episodes, start to finish: the rerun channel, and the most asked-for kind. */
    fun reruns(scan: LibraryScan, t: Thresholds): List<Suggestion> =
        scan.shows.values.flatten()
            .filter { it.episodeCount >= t.rerunEpisodes }
            .sortedWith(compareBy<Show> { isDailyFormat(it) }.thenByDescending { it.episodeCount })
            .map { show ->
                Suggestion(
                    show.title, ProgrammingSource.Shows(listOf(show.ref)), glyph(glyphFor(show.genres, "tv")),
                    OrderingMode.SEQUENTIAL, null, "${show.episodeCount} episodes, start to finish",
                )
            }

    fun collections(scan: LibraryScan, t: Thresholds): List<Suggestion> =
        scan.collections
            .groupBy { (_, c) -> c.name.trim().lowercase() }
            .values
            .mapNotNull { group ->
                if (group.size == 1) singleCollection(group.first(), t) else mergedCollection(group, t)
            }
            .sortedByDescending { it.first }
            .map { it.second }

    /** One collection, unchanged: a movie library reads as films, video libraries as videos, anything else as shows. */
    private fun singleCollection(entry: Pair<Library, Collection>, t: Thresholds): Pair<Int, Suggestion>? {
        val (lib, c) = entry
        if ((c.itemCount ?: Int.MAX_VALUE) < t.collectionItems) return null
        val unit = when (lib.kind) {
            LibraryKind.MOVIES -> "movies"
            LibraryKind.MUSIC_VIDEOS, LibraryKind.HOME_VIDEOS -> "videos"
            else -> "shows"
        }
        val iconName = when (lib.kind) {
            LibraryKind.MOVIES -> "film"
            LibraryKind.MUSIC_VIDEOS -> "music"
            LibraryKind.HOME_VIDEOS -> "video"
            else -> "tv"
        }
        val count = c.itemCount?.let { "$it $unit, " } ?: ""
        val suggestion = Suggestion(
            c.name, ProgrammingSource.Collection(c.ref), glyph(iconName),
            OrderingMode.SEQUENTIAL, null, "Your collection: ${count}in order",
        )
        return (c.itemCount ?: 0) to suggestion
    }

    /**
     * The same trimmed name on more than one collection becomes one union, so Suggest offers it once.
     * An unknown count qualifies the group, the same way a single collection with an unknown count does,
     * so a smaller namesake cannot drop it. Known counts still make the displayed total. When every
     * count is missing, the group sorts as empty.
     */
    private fun mergedCollection(group: List<Pair<Library, Collection>>, t: Thresholds): Pair<Int, Suggestion>? {
        val counts = group.map { it.second.itemCount }
        val known = counts.filterNotNull()
        val total = known.sum()
        val qualifyingSize = if (counts.any { it == null }) Int.MAX_VALUE else total
        if (qualifyingSize < t.collectionItems) return null
        val names = group.map { it.second.name }
        val label = names.groupingBy { it }.eachCount().maxBy { it.value }.key.trim()
        val reason = if (known.isEmpty()) {
            "Combined collection across ${group.size} libraries"
        } else {
            "Combined collection: $total items across ${group.size} libraries"
        }
        val iconName = when {
            group.all { it.first.kind == LibraryKind.MOVIES } -> "film"
            group.all { it.first.kind == LibraryKind.SHOWS } -> "tv"
            else -> "clapperboard"
        }
        val suggestion = Suggestion(
            label, ProgrammingSource.Union(group.map { ProgrammingSource.Collection(it.second.ref) }),
            glyph(iconName), OrderingMode.SEQUENTIAL, null, reason,
        )
        return (if (known.isEmpty()) 0 else total) to suggestion
    }

    /** Genre themes with enough titles, strongest first across every library. */
    fun themes(scan: LibraryScan, t: Thresholds): List<Suggestion> {
        val scored = ArrayList<Pair<Int, Suggestion>>()
        for ((lib, shows) in scan.shows) {
            for (theme in SHOW_THEMES) {
                val n = countTagged(shows, theme.tags)
                if (n >= t.genreShows) scored += n to themed(lib, theme, shows, n, "shows")
            }
        }
        for ((lib, movies) in scan.movies) {
            for (theme in MOVIE_THEMES) {
                val n = countTagged(movies, theme.tags)
                if (n >= t.genreMovies) scored += n to themed(lib, theme, movies, n, "movies")
            }
        }
        return scored.sortedByDescending { it.first }.map { it.second }
    }

    /** TV networks with enough shows to sustain a channel, strongest first across show libraries. */
    fun networks(scan: LibraryScan, t: Thresholds): List<Suggestion> {
        val scored = ArrayList<Pair<Int, Suggestion>>()
        for ((lib, shows) in scan.shows) {
            val grouped = shows
                .mapNotNull { show ->
                    show.network?.trim()?.takeIf { it.isNotEmpty() && !isFilmStudioName(it) }?.let { it to show }
                }
                .groupBy { (network, _) -> network.lowercase() }
            for ((_, entries) in grouped) {
                if (entries.size < t.networkShows) continue
                val spellings = entries.map { it.first }
                val label = spellings.groupingBy { it }.eachCount().maxBy { it.value }.key
                val suggestion = Suggestion(
                    label,
                    ProgrammingSource.Library(lib.ref, MediaFilter(networks = spellings.toSet())),
                    glyph("tv"),
                    OrderingMode.SHUFFLE,
                    null,
                    "${entries.size} shows, shuffled",
                    runs = runsFor("shows"),
                )
                scored += entries.size to suggestion
            }
        }
        return scored.sortedWith(compareByDescending<Pair<Int, Suggestion>> { it.first }.thenBy { it.second.name.lowercase() })
            .map { it.second }
    }

    /** Movie studios with enough films to sustain a channel, strongest first across movie libraries. */
    fun studios(scan: LibraryScan, t: Thresholds): List<Suggestion> {
        val scored = ArrayList<Pair<Int, Suggestion>>()
        for ((lib, movies) in scan.movies) {
            val grouped = movies
                .mapNotNull { movie -> movie.studio?.trim()?.takeIf(String::isNotEmpty)?.let { it to movie } }
                .groupBy { (studio, _) -> studio.lowercase() }
            for ((_, entries) in grouped) {
                if (entries.size < t.studioMovies) continue
                val spellings = entries.map { it.first }
                val label = spellings.groupingBy { it }.eachCount().maxBy { it.value }.key
                val suggestion = Suggestion(
                    studioChannelName(label),
                    ProgrammingSource.Library(lib.ref, MediaFilter(studios = spellings.toSet())),
                    glyph("film"),
                    OrderingMode.SHUFFLE,
                    null,
                    "${entries.size} movies, shuffled",
                )
                scored += entries.size to suggestion
            }
        }
        return scored.sortedWith(compareByDescending<Pair<Int, Suggestion>> { it.first }.thenBy { it.second.name.lowercase() })
            .map { it.second }
    }

    fun decades(scan: LibraryScan, t: Thresholds): List<Suggestion> {
        val scored = ArrayList<Pair<Int, Suggestion>>()
        for ((lib, shows) in scan.shows) scored += byDecade(lib, shows, t.decadeShows, "Shows", "shows")
        for ((lib, movies) in scan.movies) scored += byDecade(lib, movies, t.decadeMovies, "Movies", "movies")
        return scored.sortedByDescending { it.first }.map { it.second }
    }

    fun movieChannels(scan: LibraryScan, t: Thresholds): List<Suggestion> =
        scan.movies.entries
            .filter { (_, movies) -> movies.size >= t.allMovies }
            .sortedByDescending { (_, movies) -> movies.size }
            .map { (lib, movies) ->
                val name = if (scan.movies.size > 1) "${lib.name} Channel" else "Movie Channel"
                Suggestion(
                    name, ProgrammingSource.Library(lib.ref), glyph("clapperboard"), OrderingMode.SHUFFLE, null,
                    "All ${movies.size} movies, shuffled",
                )
            }

    fun playlists(scan: LibraryScan, t: Thresholds): List<Suggestion> =
        scan.playlists
            .filter { (it.itemCount ?: Int.MAX_VALUE) >= t.playlistItems }
            .sortedByDescending { it.itemCount ?: 0 }
            .map { p ->
                val count = p.itemCount?.let { ", $it items" } ?: ""
                Suggestion(p.name, ProgrammingSource.Playlist(p.ref), glyph("star"), OrderingMode.SEQUENTIAL, null, "Your playlist$count")
            }

    /** The filter carries the tags as this library spells them, so the editor shows "Sci-Fi", not a guess. */
    private fun themed(lib: Library, theme: Theme, items: List<MediaItem>, n: Int, unit: String): Suggestion {
        val tags = items.flatMap { it.genres }.filter { it.lowercase() in theme.tags }.toSet()
        return Suggestion(
            theme.name, ProgrammingSource.Library(lib.ref, MediaFilter(genres = tags)), glyph(theme.glyph),
            OrderingMode.SHUFFLE, null, "$n $unit, shuffled", runs = runsFor(unit),
        )
    }

    private fun byDecade(
        lib: Library,
        items: List<MediaItem>,
        minimum: Int,
        label: String,
        unit: String,
    ): List<Pair<Int, Suggestion>> =
        items.mapNotNull { it.year }.map { it - it % DECADE }.groupingBy { it }.eachCount().entries
            .filter { it.value >= minimum }
            .map { (decade, count) ->
                val suggestion = Suggestion(
                    "${decadeName(decade)} $label", ProgrammingSource.Library(lib.ref, MediaFilter(decadeStart = decade)),
                    glyph("history"), OrderingMode.SHUFFLE, null, "$count $unit from the ${decade}s", runs = runsFor(unit),
                )
                count to suggestion
            }

    /** 1980 reads as "80s"; 2000 and later keep the century ("2000s", "2010s"). */
    fun decadeName(decade: Int): String = if (decade < CENTURY_2000) "${decade % CENTURY}s" else "${decade}s"

    /** Append "Movies" when a studio name does not already read as a film studio (e.g. "A24" -> "A24 Movies"). */
    fun studioChannelName(studio: String): String {
        val lower = studio.lowercase()
        val alreadyFilm = STUDIO_SUFFIXES.any { lower.endsWith(it) }
        return if (alreadyFilm) studio else "$studio Movies"
    }

    const val SMALL_LIBRARY = 40
    private const val MTV_BADGE_ACCENT = 0xFFF43F5EL
    private const val MAX_RERUNS = 4
    private const val MAX_COLLECTIONS = 4
    private const val MAX_THEMES = 5
    private const val MAX_NETWORKS = 4
    private const val MAX_STUDIOS = 3
    private const val MAX_DECADES = 3
    private const val MAX_PLAYLISTS = 2
    private const val DECADE = 10
    private const val CENTURY = 100
    private const val CENTURY_2000 = 2000
    private val STUDIO_SUFFIXES = listOf("pictures", "films", "movies", "cinema", "studios", "animation", "entertainment")

    val SHOW_THEMES = listOf(
        Theme("Sitcoms", setOf("comedy"), "laugh"),
        Theme("Cartoons", setOf("animation", "children", "kids", "family"), "baby"),
        Theme("Dramas", setOf("drama"), "drama"),
        Theme("Crime TV", setOf("crime", "mystery"), "skull"),
        Theme("Sci-Fi TV", setOf("science fiction", "sci-fi", "sci-fi & fantasy", "fantasy"), "rocket"),
        Theme("Documentaries", setOf("documentary"), "video"),
        Theme("Reality TV", setOf("reality", "reality tv"), "users"),
        Theme("Action TV", setOf("action", "adventure", "action & adventure"), "swords"),
        Theme("Cooking Shows", setOf("food", "cooking"), "chef-hat"),
        Theme("Horror TV", setOf("horror", "thriller"), "ghost"),
    )

    val MOVIE_THEMES = listOf(
        Theme("Comedy Movies", setOf("comedy"), "laugh"),
        Theme("Action Movies", setOf("action", "adventure"), "swords"),
        Theme("Sci-Fi Movies", setOf("science fiction", "sci-fi"), "rocket"),
        Theme("Fantasy Movies", setOf("fantasy"), "wand-sparkles"),
        Theme("Horror Movies", setOf("horror"), "ghost"),
        Theme("Thrillers", setOf("thriller", "mystery", "crime"), "zap"),
        Theme("Drama Movies", setOf("drama"), "drama"),
        Theme("Family Movies", setOf("animation", "family", "children", "kids"), "baby"),
        Theme("Romance Movies", setOf("romance"), "heart"),
        Theme("Documentary Films", setOf("documentary"), "video"),
        Theme("Westerns", setOf("western"), "mountain"),
        Theme("War Movies", setOf("war"), "swords"),
    )
}

private const val SHOW_RUN_MAX = 3

private val DAILY_FORMAT_GENRES = setOf("talk", "talk show", "news", "game show", "game-show", "soap")

private val FILM_STUDIO_NETWORK_SUFFIXES = listOf(
    "pictures", "films", "movies", "cinema", "entertainment", "productions", "animation", "studios",
)

private fun isDailyFormat(show: Show): Boolean =
    show.genres.any { it.trim().lowercase() in DAILY_FORMAT_GENRES }

private fun isFilmStudioName(name: String): Boolean {
    val lower = name.trim().lowercase()
    return FILM_STUDIO_NETWORK_SUFFIXES.any { lower.endsWith(it) }
}

private val GENRE_GLYPHS = mapOf(
    "comedy" to "laugh", "drama" to "drama", "horror" to "ghost", "science fiction" to "rocket", "sci-fi" to "rocket",
    "action" to "swords", "adventure" to "compass", "romance" to "heart", "animation" to "baby", "children" to "baby",
    "kids" to "baby", "family" to "baby", "documentary" to "video", "music" to "music", "sport" to "trophy", "sports" to "trophy",
    "reality" to "users", "crime" to "skull", "thriller" to "zap", "fantasy" to "wand-sparkles", "war" to "swords",
    "western" to "mountain", "history" to "history", "food" to "chef-hat", "cooking" to "chef-hat", "news" to "newspaper",
)

private fun glyph(name: String) = ChannelIcon.Glyph(name)

private fun countTagged(items: List<MediaItem>, tags: Set<String>): Int =
    items.count { item -> item.genres.any { it.lowercase() in tags } }

/** Shuffled shows play two or three episodes in a row (the "Episodes in a row" setting); movies one at a time. */
private fun runsFor(unit: String): EpisodeRuns? = if (unit == "shows") EpisodeRuns(2, SHOW_RUN_MAX) else null

private fun glyphFor(genres: List<String>, fallback: String): String =
    genres.firstNotNullOfOrNull { GENRE_GLYPHS[it.lowercase()] } ?: fallback

private fun activeVideoLibraries(
    scanned: Map<Library, List<Video>>,
    explicit: List<Library>,
): List<Pair<Library, Int?>> {
    val seen = LinkedHashMap<Library, Int?>()
    scanned.entries
        .filter { (_, videos) -> videos.isNotEmpty() }
        .sortedByDescending { (_, videos) -> videos.size }
        .forEach { (lib, videos) -> seen[lib] = videos.size }
    explicit.forEach { lib ->
        if (lib !in seen && (lib !in scanned || scanned[lib].orEmpty().isNotEmpty())) {
            seen[lib] = scanned[lib]?.size
        }
    }
    return seen.entries.map { it.key to it.value }
}
