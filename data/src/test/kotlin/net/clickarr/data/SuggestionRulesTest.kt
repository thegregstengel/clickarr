package net.clickarr.data

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.Collection
import net.clickarr.core.model.EpisodeRuns
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import net.clickarr.core.model.VideoKind
import org.junit.jupiter.api.Test

class SuggestionRulesTest {
    private val provider = ProviderId("test")
    private fun ref(id: String) = MediaRef(provider, NativeItemId(id))
    private val tv = Library(ref("tv"), "TV Shows", LibraryKind.SHOWS)
    private val films = Library(ref("films"), "Movies", LibraryKind.MOVIES)

    private fun show(title: String, episodes: Int, vararg genres: String, year: Int = 2010, network: String? = null) =
        Show(ref(title), title, genres = genres.toList(), year = year, studio = network, network = network, episodeCount = episodes)

    private fun movie(title: String, vararg genres: String, year: Int = 2010, studio: String? = null) =
        Movie(ref(title), title, genres = genres.toList(), year = year, studio = studio, runtime = 100.minutes)

    /** Enough titles to count as a normal library, with no genre strong enough to make a channel on its own. */
    private fun ballast(): List<Movie> = (1..40).map { movie("Ballast $it", "Genre$it", year = 1900 + it) }

    private fun scan(
        shows: List<Show> = emptyList(),
        movies: List<Movie> = emptyList(),
        collections: List<Pair<Library, Collection>> = emptyList(),
        playlists: List<Playlist> = emptyList(),
    ) = LibraryScan(mapOf(tv to shows), mapOf(films to movies), collections, playlists)

    @Test
    fun `a show with many episodes becomes a rerun channel, first in the list, in order`() {
        val plan = SuggestionRules.plan(scan(shows = listOf(show("The Office", 201, "Comedy"), show("Pilot Only", 1)), movies = ballast()))
        plan.first().name shouldBe "The Office"
        plan.first().order shouldBe OrderingMode.SEQUENTIAL
        plan.first().source shouldBe ProgrammingSource.Shows(listOf(ref("The Office")))
        plan.first().slotRounding.shouldBeNull()
        plan.map { it.name } shouldNotContain "Pilot Only"
    }

    @Test
    fun `three dramas are not a channel in a normal library, six comedies are Sitcoms with episode runs`() {
        val shows = (1..3).map { show("Drama $it", 10, "Drama") } + (1..6).map { show("Comedy $it", 10, "Comedy") }
        val plan = SuggestionRules.plan(scan(shows = shows, movies = ballast()))
        plan.map { it.name } shouldNotContain "Dramas"
        val sitcoms = plan.first { it.name == "Sitcoms" }
        sitcoms.order shouldBe OrderingMode.SHUFFLE
        sitcoms.runs shouldBe EpisodeRuns(2, 3)
        sitcoms.slotRounding.shouldBeNull()
        sitcoms.reason shouldBe "6 shows, shuffled"
    }

    @Test
    fun `cartoon tags merge into one Cartoons channel`() {
        val shows = (1..3).map { show("Toon $it", 10, "Animation") } + (1..3).map { show("Kid $it", 10, "Kids") }
        val plan = SuggestionRules.plan(scan(shows = shows, movies = ballast()))
        plan.map { it.name } shouldContain "Cartoons"
        plan.map { it.name } shouldNotContain "Animation TV"
    }

    @Test
    fun `a small library relaxes the thresholds instead of suggesting nothing`() {
        val plan = SuggestionRules.plan(
            scan(
                shows = listOf(show("The Office", 4, "Comedy"), show("Parks and Recreation", 2, "Comedy")),
                movies = listOf(movie("Fellowship", "Fantasy", year = 2001), movie("Two Towers", "Fantasy", year = 2002)),
                collections = listOf(films to Collection(ref("lotr"), "The Lord of the Rings", itemCount = 2)),
                playlists = listOf(Playlist(ref("p"), "80s Night", itemCount = 2)),
            ),
        )
        val names = plan.map { it.name }
        names shouldContain "The Office"
        names shouldContain "The Lord of the Rings"
        names shouldContain "Sitcoms"
        names shouldContain "80s Night"
        plan.first { it.name == "The Lord of the Rings" }.reason shouldBe "Your collection: 2 movies, in order"
    }

    @Test
    fun `a one-film collection and a tiny playlist are skipped in a normal library`() {
        val plan = SuggestionRules.plan(
            scan(
                movies = ballast(),
                collections = listOf(films to Collection(ref("solo"), "Just One", itemCount = 1)),
                playlists = listOf(Playlist(ref("p"), "Two Songs", itemCount = 2)),
            ),
        )
        plan.map { it.name } shouldNotContain "Just One"
        plan.map { it.name } shouldNotContain "Two Songs"
    }

    @Test
    fun `a big shows library does not crowd the movie channel out`() {
        val shows = (1..10).map { show("Big Show $it", 100 + it, "Comedy") }
        val movies = (1..30).map { movie("Film $it", "Drama", year = 1980 + it % 10) }
        val plan = SuggestionRules.plan(scan(shows = shows, movies = movies))
        val names = plan.map { it.name }
        names shouldContain "Movie Channel"
        names shouldContain "80s Movies"
        names.count { it.startsWith("Big Show") } shouldBe 4
        (plan.size <= ChannelSuggester.MAX) shouldBe true
    }

    @Test
    fun `channels that already exist are left out, whatever the case`() {
        val plan = SuggestionRules.plan(scan(shows = listOf(show("The Office", 201)), movies = ballast()), existing = setOf("the office"))
        plan.map { it.name } shouldNotContain "The Office"
    }

    @Test
    fun `decades read the way people say them`() {
        SuggestionRules.decadeName(1980) shouldBe "80s"
        SuggestionRules.decadeName(2000) shouldBe "2000s"
        SuggestionRules.decadeName(2010) shouldBe "2010s"
    }

    @Test
    fun `networks and studios with enough titles become shuffled channels`() {
        val shows = (1..5).map { show("NBC Show $it", 8, "Comedy", network = "NBC") } +
            (1..2).map { show("Small Net $it", 8, "Drama", network = "CW") }
        val movies = (1..6).map { movie("A24 Film $it", "Drama", year = 2015, studio = "A24") } +
            (1..6).map { movie("Uni Film $it", "Action", year = 1995, studio = "Universal Pictures") } +
            ballast()
        val plan = SuggestionRules.plan(scan(shows = shows, movies = movies))
        val names = plan.map { it.name }
        names shouldContain "NBC"
        names shouldNotContain "CW"
        names shouldContain "A24 Movies"
        names shouldContain "Universal Pictures"

        val nbc = plan.first { it.name == "NBC" }
        nbc.order shouldBe OrderingMode.SHUFFLE
        nbc.runs shouldBe EpisodeRuns(2, 3)
        nbc.reason shouldBe "5 shows, shuffled"

        val a24 = plan.first { it.name == "A24 Movies" }
        a24.order shouldBe OrderingMode.SHUFFLE
        a24.runs.shouldBeNull()
        a24.reason shouldBe "6 movies, shuffled"
    }

    @Test
    fun `a large diverse library produces more than twelve suggestions up to the cap`() {
        val shows = (1..5).map { show("Long Show $it", 100 + it, "Comedy", year = 1990, network = "NBC") } +
            (1..5).map { show("SciFi Show $it", 10, "Sci-Fi", year = 2000, network = "HBO") } +
            (1..5).map { show("Crime Show $it", 10, "Crime", year = 2010, network = "FX") } +
            (1..5).map { show("Toon Show $it", 10, "Animation", year = 2010, network = "Cartoon Network") }
        val movies = (1..15).map { movie("Comedy $it", "Comedy", year = 1985, studio = "A24") } +
            (1..15).map { movie("Action $it", "Action", year = 1995, studio = "Universal Pictures") } +
            (1..15).map { movie("Horror $it", "Horror", year = 2005, studio = "Blumhouse") }
        val collections = (1..4).map { films to Collection(ref("c-$it"), "Collection $it", itemCount = 4) }
        val playlists = (1..2).map { Playlist(ref("p-$it"), "Playlist $it", itemCount = 5) }

        val plan = SuggestionRules.plan(scan(shows, movies, collections, playlists))
        (plan.size > 12) shouldBe true
        (plan.size <= ChannelSuggester.MAX) shouldBe true
        plan.map { it.name } shouldContain "NBC"
        plan.map { it.name } shouldContain "A24 Movies"
        plan.map { it.name } shouldContain "Universal Pictures"
    }

    @Test
    fun `a collection in one library keeps its own source and reason`() {
        val movie = SuggestionRules.collections(
            scan(collections = listOf(films to Collection(ref("lotr"), "The Lord of the Rings", itemCount = 3))),
            SuggestionRules.NORMAL,
        ).single()
        movie.name shouldBe "The Lord of the Rings"
        movie.source shouldBe ProgrammingSource.Collection(ref("lotr"))
        movie.reason shouldBe "Your collection: 3 movies, in order"
        movie.icon shouldBe ChannelIcon.Glyph("film")

        val show = SuggestionRules.collections(
            scan(collections = listOf(tv to Collection(ref("sitcoms"), "Sitcom Classics", itemCount = 4))),
            SuggestionRules.NORMAL,
        ).single()
        show.source shouldBe ProgrammingSource.Collection(ref("sitcoms"))
        show.reason shouldBe "Your collection: 4 shows, in order"
        show.icon shouldBe ChannelIcon.Glyph("tv")
    }

    @Test
    fun `same-name collections across libraries merge into one union without duplicates`() {
        val moreTv = Library(ref("more-tv"), "More TV", LibraryKind.SHOWS)
        val suggestions = SuggestionRules.collections(
            scan(
                collections = listOf(
                    films to Collection(ref("halloween"), "Halloween", itemCount = 12),
                    films to Collection(ref("sw-m"), "Star Wars", itemCount = 2),
                    tv to Collection(ref("sw-t"), " star wars ", itemCount = 4),
                    moreTv to Collection(ref("sw-2"), "Star Wars", itemCount = 3),
                    tv to Collection(ref("peanuts"), "Peanuts", itemCount = 5),
                    films to Collection(ref("part-m"), "Partial", itemCount = 3),
                    tv to Collection(ref("part-t"), "Partial", itemCount = null),
                    films to Collection(ref("tiny-m"), "Tiny", itemCount = 1),
                    tv to Collection(ref("tiny-t"), "Tiny", itemCount = 0),
                    films to Collection(ref("mystery-m"), "Mystery", itemCount = null),
                    tv to Collection(ref("mystery-t"), "Mystery", itemCount = null),
                ),
            ),
            SuggestionRules.NORMAL,
        )
        suggestions.map { it.name } shouldContainExactly listOf("Halloween", "Star Wars", "Peanuts", "Partial", "Mystery")

        val merged = suggestions.first { it.name == "Star Wars" }
        merged.source shouldBe ProgrammingSource.Union(
            listOf(
                ProgrammingSource.Collection(ref("sw-m")),
                ProgrammingSource.Collection(ref("sw-t")),
                ProgrammingSource.Collection(ref("sw-2")),
            ),
        )
        merged.reason shouldBe "Combined collection: 9 items across 3 libraries"
        merged.order shouldBe OrderingMode.SEQUENTIAL
        merged.icon shouldBe ChannelIcon.Glyph("clapperboard")

        suggestions.first { it.name == "Halloween" }.reason shouldBe "Your collection: 12 movies, in order"
        suggestions.first { it.name == "Peanuts" }.source shouldBe ProgrammingSource.Collection(ref("peanuts"))
        suggestions.first { it.name == "Peanuts" }.reason shouldBe "Your collection: 5 shows, in order"
        suggestions.first { it.name == "Partial" }.reason shouldBe "Combined collection: 3 items across 2 libraries"
        suggestions.first { it.name == "Mystery" }.reason shouldBe "Combined collection across 2 libraries"
        suggestions.map { it.name } shouldNotContain "Tiny"
    }

    @Test
    fun `a merged collection with counts null and 1 is kept`() {
        val suggestions = SuggestionRules.collections(
            scan(
                collections = listOf(
                    films to Collection(ref("shared-m"), "Shared", itemCount = null),
                    tv to Collection(ref("shared-t"), "Shared", itemCount = 1),
                ),
            ),
            SuggestionRules.NORMAL,
        )
        val merged = suggestions.single()
        merged.name shouldBe "Shared"
        merged.source shouldBe ProgrammingSource.Union(
            listOf(
                ProgrammingSource.Collection(ref("shared-m")),
                ProgrammingSource.Collection(ref("shared-t")),
            ),
        )
        merged.reason shouldBe "Combined collection: 1 items across 2 libraries"
    }

    @Test
    fun `recently added is suggested once enough new playables exist, and skipped otherwise`() {
        val normal = scan(movies = ballast()).copy(providerId = provider, recentlyAddedCount = 5)
        val hit = SuggestionRules.plan(normal).first { it.name == "Recently Added" }
        hit.source shouldBe ProgrammingSource.RecentlyAdded(provider)
        hit.order shouldBe OrderingMode.SEQUENTIAL
        hit.runs.shouldBeNull()
        hit.slotRounding.shouldBeNull()
        hit.icon shouldBe ChannelIcon.Glyph("sparkles")
        hit.reason shouldBe "Newest movies and episodes, in the order they were added"

        SuggestionRules.plan(normal.copy(recentlyAddedCount = 4)).map { it.name } shouldNotContain "Recently Added"

        val small = scan(movies = listOf(movie("Only", "Drama"))).copy(providerId = provider, recentlyAddedCount = 2)
        SuggestionRules.plan(small).map { it.name } shouldContain "Recently Added"
        SuggestionRules.plan(small.copy(recentlyAddedCount = 1)).map { it.name } shouldNotContain "Recently Added"

        val noServer = scan(movies = ballast()).copy(recentlyAddedCount = 20)
        SuggestionRules.plan(noServer).map { it.name } shouldNotContain "Recently Added"
    }

    @Test
    fun `an existing Recently Added channel is left out whatever the case`() {
        val plan = SuggestionRules.plan(
            scan(movies = ballast()).copy(providerId = provider, recentlyAddedCount = 8),
            existing = setOf("recently added"),
        )
        plan.map { it.name } shouldNotContain "Recently Added"
    }

    @Test
    fun `recently added stays in the list when the library would otherwise fill the cap`() {
        val shows = (1..5).map { show("Long Show $it", 100 + it, "Comedy", year = 1990, network = "NBC") } +
            (1..5).map { show("SciFi Show $it", 10, "Sci-Fi", year = 2000, network = "HBO") } +
            (1..5).map { show("Crime Show $it", 10, "Crime", year = 2010, network = "FX") } +
            (1..5).map { show("Toon Show $it", 10, "Animation", year = 2010, network = "Cartoon Network") }
        val movies = (1..15).map { movie("Comedy $it", "Comedy", year = 1985, studio = "A24") } +
            (1..15).map { movie("Action $it", "Action", year = 1995, studio = "Universal Pictures") } +
            (1..15).map { movie("Horror $it", "Horror", year = 2005, studio = "Blumhouse") }
        val collections = (1..4).map { films to Collection(ref("c-$it"), "Collection $it", itemCount = 4) }
        val playlists = (1..2).map { Playlist(ref("p-$it"), "Playlist $it", itemCount = 5) }
        val plan = SuggestionRules.plan(
            scan(shows, movies, collections, playlists).copy(providerId = provider, recentlyAddedCount = 5),
        )
        plan.map { it.name } shouldContain "Recently Added"
        plan.size shouldBe ChannelSuggester.MAX
    }

    @Test
    fun `music video and home video libraries suggest MTV and Home Movies when populated`() {
        val musicLib = Library(ref("mv"), "Music Videos", LibraryKind.MUSIC_VIDEOS)
        val homeLib = Library(ref("hv"), "Home Videos", LibraryKind.HOME_VIDEOS)
        val mv = Video(ref("mv1"), "Take On Me", artist = "a-ha", kind = VideoKind.MUSIC_VIDEO, runtime = 225.seconds)
        val hv = Video(ref("hv1"), "Summer 99", kind = VideoKind.HOME_VIDEO, runtime = 180.seconds)

        val populated = scan(movies = ballast()).copy(
            musicVideos = mapOf(musicLib to listOf(mv)),
            homeVideos = mapOf(homeLib to listOf(hv)),
        )
        val plan = SuggestionRules.plan(populated)
        val mtv = plan.first { it.name == "MTV" }
        mtv.icon shouldBe ChannelIcon.Badge("MTV", "Music TV", 0xFFF43F5EL)
        mtv.source shouldBe ProgrammingSource.Library(musicLib.ref)
        mtv.order shouldBe OrderingMode.SHUFFLE
        mtv.reason shouldBe "1 music videos, shuffled"

        val home = plan.first { it.name == "Home Movies" }
        home.icon shouldBe ChannelIcon.Glyph("video")
        home.source shouldBe ProgrammingSource.Library(homeLib.ref)
        home.order shouldBe OrderingMode.SHUFFLE
        home.reason shouldBe "1 home videos, shuffled"

        // Empty scanned libraries produce no video channel suggestions.
        val empty = scan(movies = ballast()).copy(
            musicVideos = mapOf(musicLib to emptyList()),
            homeVideos = mapOf(homeLib to emptyList()),
        )
        SuggestionRules.plan(empty).map { it.name } shouldNotContain "MTV"
        SuggestionRules.plan(empty).map { it.name } shouldNotContain "Home Movies"

        // Explicitly provided library lists also work without video lists.
        val explicit = scan().copy(musicVideoLibraries = listOf(musicLib), homeVideoLibraries = listOf(homeLib))
        SuggestionRules.plan(explicit).map { it.name } shouldContain "MTV"
        SuggestionRules.plan(explicit).map { it.name } shouldContain "Home Movies"
    }

    @Test
    fun `reruns deprioritize daily talk, news, game, and soap shows behind scripted shows`() {
        val shows = listOf(
            show("Late Night", 2_000, "Talk Show"),
            show("Daily Briefing", 1_500, "News"),
            show("Quiz Time", 900, "Game Show"),
            show("Daytime Drama", 800, "Soap"),
            show("The Office", 201, "Comedy"),
            show("Breaking Bad", 62, "Drama"),
        )
        val reruns = SuggestionRules.reruns(scan(shows = shows), SuggestionRules.NORMAL)
        reruns.map { it.name } shouldContainExactly listOf(
            "The Office",
            "Breaking Bad",
            "Late Night",
            "Daily Briefing",
            "Quiz Time",
            "Daytime Drama",
        )

        // When fewer than 4 scripted shows exist, daily shows still fill remaining rerun slots.
        val sparsePlan = SuggestionRules.plan(scan(shows = shows, movies = ballast()))
        sparsePlan.map { it.name } shouldContain "Late Night"

        // When 4 scripted shows exist, a 2,000-episode talk show does not crowd them out.
        val scripted = (1..4).map { show("Sitcom $it", 50 + it, "Comedy") }
        val crowdedPlan = SuggestionRules.plan(scan(shows = scripted + show("Late Night", 2_000, "Talk"), movies = ballast()))
        crowdedPlan.map { it.name } shouldNotContain "Late Night"
    }

    @Test
    fun `networks filter out film-production studio names while keeping real TV networks`() {
        val studioNames = listOf(
            "Warner Bros. Pictures",
            "Universal Films",
            "Indie Movies",
            "Art Cinema",
            "Sony Pictures Entertainment",
            "Bad Robot Productions",
            "Pixar Animation",
            "20th Century Studios",
        )
        val studioShows = studioNames.flatMapIndexed { idx, studio ->
            (1..4).map { n -> show("StudioShow-$idx-$n", 10, "Drama", network = studio) }
        }
        val tvShows = (1..5).map { show("NBC Show $it", 10, "Comedy", network = "NBC") } +
            (1..4).map { show("HBO Show $it", 10, "Drama", network = "HBO") } +
            (1..4).map { show("CN Show $it", 10, "Animation", network = "Cartoon Network") }

        val networks = SuggestionRules.networks(scan(shows = studioShows + tvShows), SuggestionRules.NORMAL)
        networks.map { it.name } shouldContainExactly listOf("NBC", "Cartoon Network", "HBO")
    }
}
