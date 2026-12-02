package net.clickarr.feature.channels

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.Show
import net.clickarr.feature.channels.HolidaysViewModel.Mode
import net.clickarr.feature.channels.HolidaysViewModel.Option
import org.junit.jupiter.api.Test

class HolidaysOpsTest {
    private val provider = ProviderId("plex")
    private fun ref(id: String) = MediaRef(provider, NativeItemId(id))
    private fun key(id: String) = "${provider.value}/$id"
    private val movies = Library(ref("movies"), "Movies", LibraryKind.MOVIES)
    private val classics = Library(ref("classics"), "Classics", LibraryKind.MOVIES)
    private val shows = Library(ref("shows"), "TV Shows", LibraryKind.SHOWS)

    private fun movie(id: String, title: String, year: Int, vararg genres: String) =
        Movie(ref(id), title, genres = genres.toList(), year = year, runtime = 90.minutes)

    private fun show(id: String, title: String, episodes: Int, year: Int? = null) =
        Show(ref(id), title, year = year, episodeCount = episodes)

    private fun scan(
        movies: Map<Library, List<Movie>> = emptyMap(),
        shows: Map<Library, List<Show>> = emptyMap(),
        collections: List<Pair<Library, Collection>> = emptyList(),
        playlists: List<Playlist> = emptyList(),
    ) = HolidaysOps.Scan(movies, shows, collections, playlists)

    @Test
    fun `genres list every movie genre and become one library filter, or a union across libraries`() {
        val library = scan(
            movies = mapOf(
                movies to listOf(
                    movie("elf", "Elf", 2003, "Comedy"),
                    movie("home", "Home Alone", 1990, "Comedy"),
                    movie("santa", "The Santa Clause", 1994, "Family"),
                ),
                classics to listOf(movie("carol", "A Christmas Carol", 1951, "Drama")),
            ),
        )
        HolidaysOps.options(library, Mode.GENRES) shouldContainExactly listOf(
            Option("Comedy", "Comedy", "2 movies"),
            Option("Drama", "Drama", "1 movies"),
            Option("Family", "Family", "1 movies"),
        )
        HolidaysOps.sourceFor(library, Mode.GENRES, setOf("Comedy")) shouldBe
            ProgrammingSource.Library(movies.ref, MediaFilter(genres = setOf("Comedy")))
        HolidaysOps.sourceFor(library, Mode.GENRES, setOf("Comedy", "Drama")) shouldBe ProgrammingSource.Union(
            listOf(
                ProgrammingSource.Library(movies.ref, MediaFilter(genres = setOf("Comedy", "Drama"))),
                ProgrammingSource.Library(classics.ref, MediaFilter(genres = setOf("Comedy", "Drama"))),
            ),
        )
    }

    @Test
    fun `collections keep library detail and become one collection or a union`() {
        val library = scan(
            collections = listOf(
                movies to Collection(ref("shorts"), "Holiday Shorts", itemCount = null),
                classics to Collection(ref("box"), "The Grinch Collection", itemCount = 3),
            ),
        )
        HolidaysOps.options(library, Mode.COLLECTIONS) shouldContainExactly listOf(
            Option(key("box"), "The Grinch Collection", "3 items · Classics"),
            Option(key("shorts"), "Holiday Shorts", "Movies"),
        )
        HolidaysOps.sourceFor(library, Mode.COLLECTIONS, setOf(key("box"))) shouldBe
            ProgrammingSource.Collection(ref("box"))
        HolidaysOps.sourceFor(library, Mode.COLLECTIONS, setOf(key("shorts"), key("box"))) shouldBe
            ProgrammingSource.Union(
                listOf(ProgrammingSource.Collection(ref("shorts")), ProgrammingSource.Collection(ref("box"))),
            )
    }

    @Test
    fun `a selection is one explicit list of the picked movies in scan order`() {
        val library = scan(
            movies = mapOf(
                movies to listOf(
                    movie("santa", "The Santa Clause", 1994),
                    movie("elf", "Elf", 2003),
                    movie("home", "Home Alone", 1990),
                ),
            ),
        )
        HolidaysOps.options(library, Mode.SELECTION).map { it.label } shouldContainExactly
            listOf("Elf", "Home Alone", "The Santa Clause")
        HolidaysOps.sourceFor(library, Mode.SELECTION, setOf(key("elf"), key("home"))) shouldBe
            ProgrammingSource.Explicit(listOf(ref("elf"), ref("home")))
    }

    @Test
    fun `one playlist stays a playlist source`() {
        val library = scan(
            playlists = listOf(
                Playlist(ref("zed"), "Zed Specials", itemCount = 2),
                Playlist(ref("story"), "A Christmas Story", itemCount = 8),
                Playlist(ref("elf"), "Elf Episodes", itemCount = null),
            ),
        )
        HolidaysOps.options(library, Mode.PLAYLISTS) shouldContainExactly listOf(
            Option(key("story"), "A Christmas Story", "8 items"),
            Option(key("elf"), "Elf Episodes", null),
            Option(key("zed"), "Zed Specials", "2 items"),
        )
        HolidaysOps.sourceFor(library, Mode.PLAYLISTS, setOf(key("story"))) shouldBe
            ProgrammingSource.Playlist(ref("story"))
    }

    @Test
    fun `several playlists become a union in scan order`() {
        val library = scan(
            playlists = listOf(
                Playlist(ref("zed"), "Zed Specials", itemCount = 2),
                Playlist(ref("story"), "A Christmas Story", itemCount = 8),
                Playlist(ref("elf"), "Elf Episodes", itemCount = null),
            ),
        )
        HolidaysOps.sourceFor(library, Mode.PLAYLISTS, setOf(key("zed"), key("elf"))) shouldBe
            ProgrammingSource.Union(
                listOf(ProgrammingSource.Playlist(ref("zed")), ProgrammingSource.Playlist(ref("elf"))),
            )
    }

    @Test
    fun `tv shows list episode counts and become one shows source`() {
        val library = scan(
            shows = mapOf(
                shows to listOf(
                    show("office", "The Office", episodes = 201, year = 2005),
                    show("community", "Community", episodes = 110, year = 2009),
                    show("lost", "Lost", episodes = 121, year = null),
                ),
            ),
        )
        HolidaysOps.options(library, Mode.SHOWS) shouldContainExactly listOf(
            Option(key("community"), "Community", "110 episodes · 2009"),
            Option(key("lost"), "Lost", "121 episodes"),
            Option(key("office"), "The Office", "201 episodes · 2005"),
        )
        val source = HolidaysOps.sourceFor(library, Mode.SHOWS, setOf(key("office"), key("community")))
        source shouldBe ProgrammingSource.Shows(listOf(ref("office"), ref("community")))
    }
}
