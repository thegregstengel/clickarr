package net.clickarr.provider.testing

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Artwork
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Episode
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaItem
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.MediaVersion
import net.clickarr.core.model.Movie
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.Playable
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.ProviderKind
import net.clickarr.core.model.ServerInfo
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import net.clickarr.core.model.VideoKind
import net.clickarr.provider.api.ArtworkSize
import net.clickarr.provider.api.DeviceProfile
import net.clickarr.provider.api.MediaProvider
import net.clickarr.provider.api.Page
import net.clickarr.provider.api.PageOf
import net.clickarr.provider.api.PlaybackSource
import net.clickarr.provider.api.PlaybackState
import net.clickarr.provider.api.applyExclusionCollections
import net.clickarr.provider.api.matches

/**
 * An in-memory provider with a small, realistic library. Used by the contract suite, by scheduler
 * and UI tests, and as the "demo" server in debug builds so the app can be exercised without Plex.
 */
class FakeMediaProvider(
    override val id: ProviderId = ProviderId("fake"),
    val library: FakeLibrary = FakeLibrary.sitcomsAndMovies(id),
    var failWith: ClickarrError? = null,
) : MediaProvider {
    override val kind: ProviderKind = ProviderKind.PLEX
    override val server: ServerInfo = ServerInfo(id, kind, "fake-server", "Fake Server", "http://fake.local:32400", "0.0.0")

    val endedSessions = mutableListOf<String>()
    val progressReports = mutableListOf<Triple<MediaRef, Duration, PlaybackState>>()

    private fun <T> guard(block: () -> T): Outcome<T> = failWith?.let { Outcome.Failure(it) } ?: Outcome.Success(block())

    override suspend fun ping(): Outcome<ServerInfo> = guard { server }

    override suspend fun libraries(): Outcome<List<Library>> = guard { library.libraries }

    override suspend fun shows(library: MediaRef, page: Page): Outcome<PageOf<Show>> = guard {
        val all = this.library.shows.filter { this.library.libraryOf[it.ref] == library }
        PageOf(all.drop(page.offset).take(page.size), page, all.size)
    }

    override suspend fun movies(library: MediaRef, page: Page): Outcome<PageOf<Movie>> = guard {
        val all = this.library.movies.filter { this.library.libraryOf[it.ref] == library }
        PageOf(all.drop(page.offset).take(page.size), page, all.size)
    }

    override suspend fun videos(library: MediaRef, page: Page): Outcome<PageOf<Video>> = guard {
        val all = this.library.videos.filter { this.library.libraryOf[it.ref] == library }
        PageOf(all.drop(page.offset).take(page.size), page, all.size)
    }

    override suspend fun episodes(show: MediaRef): Outcome<List<Episode>> = guard {
        library.episodes.filter { it.show == show }.sortedWith(compareBy({ it.seasonIndex }, { it.episodeIndex }))
    }

    override suspend fun trailers(item: MediaRef): Outcome<List<Video>> = guard {
        library.trailersByItem[item].orEmpty()
    }

    override suspend fun collections(library: MediaRef): Outcome<List<Collection>> = guard { this.library.collections.keys.toList() }

    override suspend fun playlists(): Outcome<List<Playlist>> = guard { library.playlists.keys.toList() }

    override suspend fun items(refs: List<MediaRef>): Outcome<List<MediaItem>> = guard {
        val index = library.allItems.associateBy { it.ref }
        refs.mapNotNull { index[it] }
    }

    override suspend fun resolve(source: ProgrammingSource): Outcome<List<Playable>> {
        val error = failWith
        if (error != null) return Outcome.Failure(error)
        return resolveFake(this, source)
    }

    override suspend fun playbackSource(
        item: MediaRef,
        profile: DeviceProfile,
        startAt: Duration,
        captions: net.clickarr.provider.api.CaptionRequest?,
        choice: net.clickarr.provider.api.PlaybackChoice?,
    ): Outcome<PlaybackSource> {
        failWith?.let { return Outcome.Failure(it) }
        val playable = (library.playables + library.allTrailers).firstOrNull { it.ref == item }
            ?: return Outcome.Failure(ClickarrError.NotFound("No item ${item.id.value}"))
        return Outcome.Success(
            PlaybackSource.DirectPlay(
                url = "${server.baseUrl}/fake/${playable.ref.id.value}.mp4",
                headers = emptyMap(),
                startAt = startAt,
                mimeType = "video/mp4",
            ),
        )
    }

    override suspend fun endPlayback(source: PlaybackSource): Outcome<Unit> {
        if (source is PlaybackSource.Hls) endedSessions += source.sessionId
        return Outcome.Success(Unit)
    }

    override fun artworkUrl(ref: ArtworkRef, size: ArtworkSize): String =
        if (size == ArtworkSize.LOGO) {
            "${server.baseUrl}${ref.path}?w=${size.width}&h=${size.height}&format=png"
        } else {
            "${server.baseUrl}${ref.path}?w=${size.width}&h=${size.height}"
        }

    override suspend fun reportProgress(item: MediaRef, position: Duration, state: PlaybackState): Outcome<Unit> {
        progressReports += Triple(item, position, state)
        return Outcome.Success(Unit)
    }

    val playedItems = mutableListOf<MediaRef>()

    override suspend fun markPlayed(item: MediaRef): Outcome<Unit> {
        playedItems += item
        return Outcome.Success(Unit)
    }
}

/** A tiny library shaped like a real one: two shows with seasons, a few movies, videos, a collection, a playlist. */
class FakeLibrary(
    val libraries: List<Library>,
    val shows: List<Show>,
    val episodes: List<Episode>,
    val movies: List<Movie>,
    val collections: Map<Collection, List<Playable>>,
    val playlists: Map<Playlist, List<Playable>>,
    val libraryOf: Map<MediaRef, MediaRef>,
    val videos: List<Video> = emptyList(),
    val trailersByItem: Map<MediaRef, List<Video>> = emptyMap(),
) {
    val allTrailers: List<Video> get() = trailersByItem.values.flatten().distinctBy { it.ref }
    val playables: List<Playable> get() = episodes + movies + videos
    val allItems: List<MediaItem> get() = shows + episodes + movies + videos + allTrailers

    companion object {
        fun sitcomsAndMovies(provider: ProviderId): FakeLibrary {
            fun ref(id: String) = MediaRef(provider, NativeItemId(id))
            fun version(id: String, d: Duration) = MediaVersion(id, "mkv", "h264", "aac", 1920, 1080, 8000, d)
            val tvLib = Library(ref("lib-tv"), "TV Shows", LibraryKind.SHOWS)
            val movieLib = Library(ref("lib-movies"), "Movies", LibraryKind.MOVIES)
            val musicVideosLib = Library(ref("lib-music-videos"), "Music Videos", LibraryKind.MUSIC_VIDEOS)
            val homeVideosLib = Library(ref("lib-home-videos"), "Home Videos", LibraryKind.HOME_VIDEOS)

            val office = Show(
                ref("show-office"), "The Office",
                Artwork(poster = ArtworkRef(provider, "/art/office"), logo = ArtworkRef(provider, "/art/office-logo")),
                listOf("Comedy"), 2005, "NBC", "NBC", 2, 4,
                contentRating = "TV-14",
                labels = listOf("Favorites", "Work Comedy"),
            )
            val parks = Show(
                ref("show-parks"), "Parks and Recreation", Artwork(), listOf("Comedy"), 2009, "NBC", "NBC", 1, 2,
                contentRating = "TV-PG",
                labels = listOf("Comfort"),
            )
            val episodes = buildList {
                var n = 0
                for ((show, seasons) in listOf(office to 2, parks to 1)) {
                    for (s in 1..seasons) for (e in 1..2) {
                        n++
                        val d = (20 + n).minutes
                        add(
                            Episode(
                                ref = ref("ep-$n"),
                                title = "${show.title} S${s}E$e",
                                artwork = Artwork(thumb = ArtworkRef(provider, "/art/ep-$n")),
                                genres = show.genres,
                                year = show.year,
                                show = show.ref,
                                showTitle = show.title,
                                season = ref("season-${show.ref.id.value}-$s"),
                                seasonIndex = s,
                                episodeIndex = e,
                                runtime = d,
                                media = listOf(version("v-ep-$n", d)),
                            ),
                        )
                    }
                }
            }
            fun movie(
                id: String,
                title: String,
                genres: List<String>,
                year: Int,
                studio: String,
                minutes: Int,
                labels: List<String> = emptyList(),
            ) = Movie(
                ref("mv-$id"), title, Artwork(), genres, year, studio, minutes.minutes, listOf(version("v-$id", minutes.minutes)),
                labels = labels,
            )
            val movies = listOf(
                movie(
                    "fellowship", "The Fellowship of the Ring", listOf("Fantasy", "Adventure"), 2001, "New Line", 178,
                    labels = listOf("Favorites", "Extended"),
                ),
                movie("towers", "The Two Towers", listOf("Fantasy", "Adventure"), 2002, "New Line", 179, labels = listOf("Extended")),
                movie(
                    "bttf", "Back to the Future", listOf("Comedy", "Sci-Fi"), 1985, "Universal", 116,
                    labels = listOf("Favorites", "80s Classics"),
                ),
                movie("goonies", "The Goonies", listOf("Adventure", "Comedy"), 1985, "Warner", 114),
            )
            val musicVideos = sampleMusicVideos(provider)
            val homeVideos = sampleHomeVideos(provider)
            val trailersByItem = sampleTrailers(provider)
            val lotr = Collection(ref("col-lotr"), "The Lord of the Rings")
            val playlist = Playlist(ref("pl-80s"), "80s Night")
            val libraryOf = buildMap {
                listOf(office, parks).forEach { put(it.ref, tvLib.ref) }
                movies.forEach { put(it.ref, movieLib.ref) }
                musicVideos.forEach { put(it.ref, musicVideosLib.ref) }
                homeVideos.forEach { put(it.ref, homeVideosLib.ref) }
            }
            return FakeLibrary(
                libraries = listOf(tvLib, movieLib, musicVideosLib, homeVideosLib),
                shows = listOf(office, parks),
                episodes = episodes,
                movies = movies,
                collections = mapOf(lotr to movies.take(2)),
                playlists = mapOf(playlist to movies.drop(2)),
                libraryOf = libraryOf,
                videos = musicVideos + homeVideos,
                trailersByItem = trailersByItem,
            )
        }

        private fun sampleMusicVideos(provider: ProviderId): List<Video> = listOf(
            Video(
                ref = MediaRef(provider, NativeItemId("mv-vid-1")),
                title = "Take On Me",
                artwork = Artwork(thumb = ArtworkRef(provider, "/art/mv-vid-1")),
                genres = listOf("Pop", "Synth-Pop"),
                year = 1985,
                artist = "a-ha",
                album = "Hunting High and Low",
                kind = VideoKind.MUSIC_VIDEO,
                runtime = 4.minutes,
                media = listOf(MediaVersion("v-mv-vid-1", "mkv", "h264", "aac", 1920, 1080, 8000, 4.minutes)),
            ),
            Video(
                ref = MediaRef(provider, NativeItemId("mv-vid-2")),
                title = "Thriller",
                artwork = Artwork(thumb = ArtworkRef(provider, "/art/mv-vid-2")),
                genres = listOf("Pop"),
                year = 1983,
                artist = "Michael Jackson",
                album = "Thriller",
                kind = VideoKind.MUSIC_VIDEO,
                runtime = 14.minutes,
                media = listOf(MediaVersion("v-mv-vid-2", "mkv", "h264", "aac", 1920, 1080, 8000, 14.minutes)),
            ),
        )

        private fun sampleHomeVideos(provider: ProviderId): List<Video> = listOf(
            Video(
                ref = MediaRef(provider, NativeItemId("hv-1")),
                title = "Summer Vacation 1998",
                artwork = Artwork(thumb = ArtworkRef(provider, "/art/hv-1")),
                genres = listOf("Family"),
                year = 1998,
                kind = VideoKind.HOME_VIDEO,
                runtime = 12.minutes,
                media = listOf(MediaVersion("v-hv-1", "mkv", "h264", "aac", 1920, 1080, 8000, 12.minutes)),
            ),
        )

        private fun sampleTrailers(provider: ProviderId): Map<MediaRef, List<Video>> = mapOf(
            MediaRef(provider, NativeItemId("mv-bttf")) to listOf(
                Video(
                    ref = MediaRef(provider, NativeItemId("tr-bttf")),
                    title = "Back to the Future — Theatrical Trailer",
                    year = 1985,
                    kind = VideoKind.TRAILER,
                    runtime = 2.minutes,
                    media = listOf(MediaVersion("v-tr-bttf", "mkv", "h264", "aac", 1920, 1080, 8000, 2.minutes)),
                ),
            ),
        )
    }
}

private suspend fun resolveFake(provider: FakeMediaProvider, source: ProgrammingSource): Outcome<List<Playable>> {
    val library = provider.library
    return when (source) {
        is ProgrammingSource.Shows -> Outcome.Success(
            source.shows.flatMap { show ->
                library.episodes.filter { it.show == show }.sortedWith(compareBy({ it.seasonIndex }, { it.episodeIndex }))
            },
        )
        is ProgrammingSource.Library -> resolveFakeLibrary(provider, source)
        is ProgrammingSource.RecentlyAdded -> Outcome.Success(
            library.playables.sortedWith(recentlyAddedOrder()).take(source.limit.coerceAtLeast(1)),
        )
        is ProgrammingSource.Collection ->
            Outcome.Success(library.collections.entries.firstOrNull { it.key.ref == source.ref }?.value.orEmpty())
        is ProgrammingSource.Playlist ->
            Outcome.Success(library.playlists.entries.firstOrNull { it.key.ref == source.ref }?.value.orEmpty())
        is ProgrammingSource.Explicit ->
            Outcome.Success(source.items.mapNotNull { ref -> (library.playables + library.allTrailers).firstOrNull { it.ref == ref } })
        is ProgrammingSource.Union -> resolveFakeUnion(provider, source)
    }
}

private suspend fun resolveFakeLibrary(provider: FakeMediaProvider, source: ProgrammingSource.Library): Outcome<List<Playable>> {
    val library = provider.library
    val kind = library.libraries.firstOrNull { it.ref == source.library }?.kind
    val matched: List<Playable> = when (kind) {
        LibraryKind.SHOWS -> library.shows
            .filter { library.libraryOf[it.ref] == source.library && source.filter.matches(it) }
            .flatMap { show -> library.episodes.filter { it.show == show.ref } }
        LibraryKind.MUSIC_VIDEOS, LibraryKind.HOME_VIDEOS -> library.videos
            .filter { library.libraryOf[it.ref] == source.library && source.filter.matches(it) }
        else -> {
            val playables = ArrayList<Playable>()
            playables += library.movies.filter { library.libraryOf[it.ref] == source.library }
            library.shows.filter { library.libraryOf[it.ref] == source.library }.forEach { show ->
                playables += library.episodes.filter { it.show == show.ref }
            }
            playables.filter { item -> item is MediaItem && source.filter.matches(item) }
        }
    }
    return provider.applyExclusionCollections(matched, source.filter.excludeCollections)
}

private fun recentlyAddedOrder(): Comparator<Playable> =
    compareByDescending<Playable> { (it as? MediaItem)?.year ?: 0 }.thenByDescending { it.ref.id.value }

private suspend fun resolveFakeUnion(provider: FakeMediaProvider, source: ProgrammingSource.Union): Outcome<List<Playable>> {
    val merged = ArrayList<Playable>()
    for (part in source.sources) {
        when (val result = resolveFake(provider, part)) {
            is Outcome.Success -> merged += result.value
            is Outcome.Failure -> return result
        }
    }
    return Outcome.Success(merged.distinctBy { it.ref })
}
