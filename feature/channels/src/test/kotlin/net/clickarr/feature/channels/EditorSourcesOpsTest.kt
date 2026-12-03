package net.clickarr.feature.channels

import io.kotest.matchers.shouldBe
import net.clickarr.core.model.EpisodeOrder
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import org.junit.jupiter.api.Test

class EditorSourcesOpsTest {
    private val provider = ProviderId("test")
    private fun ref(id: String) = MediaRef(provider, NativeItemId(id))

    private val movies = ProgrammingSource.Library(ref("movies"))
    private val comedies = ProgrammingSource.Library(
        ref("movies"),
        MediaFilter(genres = setOf("Comedy"), contentRatings = setOf("PG"), decades = setOf(1980)),
    )
    private val shows = ProgrammingSource.Shows(listOf(ref("cheers"), ref("frasier")))
    private val oneShow = ProgrammingSource.Shows(listOf(ref("cheers")), EpisodeOrder.INTERLEAVED)
    private val titles = ProgrammingSource.Explicit(listOf(ref("a"), ref("b"), ref("c")))
    private val oneTitle = ProgrammingSource.Explicit(listOf(ref("a")))
    private val collection = ProgrammingSource.Collection(ref("bond"))
    private val playlist = ProgrammingSource.Playlist(ref("weekend"))

    @Test
    fun `flatten unwraps nested unions and keeps a leaf as a one item list`() {
        EditorSourcesOps.flatten(movies) shouldBe listOf(movies)
        EditorSourcesOps.flatten(ProgrammingSource.Union(listOf(movies, shows))) shouldBe listOf(movies, shows)
        val nested = ProgrammingSource.Union(
            listOf(ProgrammingSource.Union(listOf(movies, shows)), collection),
        )
        EditorSourcesOps.flatten(nested) shouldBe listOf(movies, shows, collection)
        EditorSourcesOps.flatten(ProgrammingSource.Union(emptyList())) shouldBe emptyList()
    }

    @Test
    fun `combine returns one part unchanged and wraps every other size`() {
        EditorSourcesOps.combine(listOf(movies)) shouldBe movies
        val wrapped = ProgrammingSource.Union(listOf(movies, shows))
        EditorSourcesOps.combine(listOf(wrapped)) shouldBe wrapped
        EditorSourcesOps.combine(listOf(movies, shows)) shouldBe ProgrammingSource.Union(listOf(movies, shows))
        EditorSourcesOps.combine(emptyList()) shouldBe ProgrammingSource.Union(emptyList())
    }

    @Test
    fun `append adds leaves in order and flattens both sides`() {
        EditorSourcesOps.append(movies, shows) shouldBe ProgrammingSource.Union(listOf(movies, shows))
        val existing = ProgrammingSource.Union(listOf(movies, collection))
        EditorSourcesOps.append(existing, playlist) shouldBe
            ProgrammingSource.Union(listOf(movies, collection, playlist))
        val added = ProgrammingSource.Union(listOf(shows, titles))
        EditorSourcesOps.append(movies, added) shouldBe ProgrammingSource.Union(listOf(movies, shows, titles))
        EditorSourcesOps.append(existing, added) shouldBe
            ProgrammingSource.Union(listOf(movies, collection, shows, titles))
    }

    @Test
    fun `replaceAt swaps a leaf inserts a union and ignores a bad index`() {
        val combined = ProgrammingSource.Union(listOf(movies, shows, collection))
        EditorSourcesOps.replaceAt(combined, 1, playlist) shouldBe
            ProgrammingSource.Union(listOf(movies, playlist, collection))
        val inserted = ProgrammingSource.Union(listOf(titles, oneTitle))
        EditorSourcesOps.replaceAt(combined, 0, inserted) shouldBe
            ProgrammingSource.Union(listOf(titles, oneTitle, shows, collection))
        EditorSourcesOps.replaceAt(movies, 0, playlist) shouldBe playlist
        EditorSourcesOps.replaceAt(combined, 4, playlist) shouldBe combined
        EditorSourcesOps.replaceAt(combined, -1, playlist) shouldBe combined
        EditorSourcesOps.replaceAt(movies, 0, ProgrammingSource.Union(emptyList())) shouldBe movies
    }

    @Test
    fun `removeAt drops a leaf unwraps one remainder and refuses the last source`() {
        val combined = ProgrammingSource.Union(listOf(movies, shows, collection))
        EditorSourcesOps.removeAt(combined, 1) shouldBe ProgrammingSource.Union(listOf(movies, collection))
        EditorSourcesOps.removeAt(combined, 0) shouldBe ProgrammingSource.Union(listOf(shows, collection))
        EditorSourcesOps.removeAt(ProgrammingSource.Union(listOf(movies, shows)), 1) shouldBe movies
        EditorSourcesOps.removeAt(movies, 0) shouldBe null
        EditorSourcesOps.removeAt(ProgrammingSource.Union(listOf(movies)), 0) shouldBe null
        EditorSourcesOps.removeAt(combined, 3) shouldBe combined
        EditorSourcesOps.removeAt(ProgrammingSource.Union(emptyList()), 0) shouldBe
            ProgrammingSource.Union(emptyList())
    }

    @Test
    fun `describe uses resolved names filters and plain fallbacks`() {
        val names = SourceNames(
            libraries = mapOf(ref("movies") to "Movies"),
            collections = mapOf(ref("bond") to "Bond films"),
            playlists = mapOf(ref("weekend") to "Weekend queue"),
        )
        EditorSourcesOps.describe(movies, names) shouldBe SourceItem(movies, "Movies", null)
        EditorSourcesOps.describe(comedies, names) shouldBe
            SourceItem(comedies, "Movies", "1980s, Comedy, PG")
        val legacy = ProgrammingSource.Library(ref("movies"), MediaFilter(decadeStart = 1990))
        EditorSourcesOps.describe(legacy, names).detail shouldBe "1990s"
        val spanned = ProgrammingSource.Library(
            ref("movies"),
            MediaFilter(
                yearFrom = 1982,
                yearTo = 1989,
                networks = setOf("NBC"),
                studios = setOf("Warner Bros."),
                labels = setOf("Comfort"),
            ),
        )
        EditorSourcesOps.describe(spanned, names).detail shouldBe "NBC, Warner Bros., Comfort, 1982-1989"
        EditorSourcesOps.describe(ProgrammingSource.Library(ref("gone")), SourceNames()) shouldBe
            SourceItem(ProgrammingSource.Library(ref("gone")), "Library", null)
        val sameYear = ProgrammingSource.Library(ref("movies"), MediaFilter(yearFrom = 1999, yearTo = 1999))
        EditorSourcesOps.describe(sameYear, names).detail shouldBe "1999"
        EditorSourcesOps.describe(
            ProgrammingSource.Library(ref("movies"), MediaFilter(yearFrom = 1970)),
            names,
        ).detail shouldBe "From 1970"
        EditorSourcesOps.describe(
            ProgrammingSource.Library(ref("movies"), MediaFilter(yearTo = 1965)),
            names,
        ).detail shouldBe "Through 1965"
        EditorSourcesOps.describe(collection, names) shouldBe SourceItem(collection, "Bond films", null)
        EditorSourcesOps.describe(collection, SourceNames()) shouldBe SourceItem(collection, "Collection", null)
        EditorSourcesOps.describe(playlist, names) shouldBe SourceItem(playlist, "Weekend queue", null)
        EditorSourcesOps.describe(playlist, SourceNames()) shouldBe SourceItem(playlist, "Playlist", null)
    }

    @Test
    fun `describe counts shows titles and combined sources`() {
        EditorSourcesOps.describe(shows, SourceNames()) shouldBe SourceItem(shows, "2 shows", null)
        EditorSourcesOps.describe(oneShow, SourceNames()) shouldBe SourceItem(oneShow, "1 show", null)
        EditorSourcesOps.describe(titles, SourceNames()) shouldBe SourceItem(titles, "3 titles", null)
        EditorSourcesOps.describe(oneTitle, SourceNames()) shouldBe SourceItem(oneTitle, "1 title", null)
        EditorSourcesOps.describe(ProgrammingSource.Explicit(emptyList()), SourceNames()) shouldBe
            SourceItem(ProgrammingSource.Explicit(emptyList()), "0 titles", null)
        val combined = ProgrammingSource.Union(listOf(movies, shows, collection))
        EditorSourcesOps.describe(combined, SourceNames()) shouldBe
            SourceItem(combined, "Combined channel", "3 sources")
        val single = ProgrammingSource.Union(listOf(movies))
        EditorSourcesOps.describe(single, SourceNames()) shouldBe SourceItem(single, "Combined channel", "1 source")
    }

    @Test
    fun `describe labels recently added and names excluded collections when it can`() {
        val recent = ProgrammingSource.RecentlyAdded(provider, limit = 50)
        EditorSourcesOps.describe(recent, SourceNames()) shouldBe
            SourceItem(recent, "Recently Added", "Latest 50 titles")
        val scoped = ProgrammingSource.RecentlyAdded(provider, library = ref("movies"), limit = 20)
        val movieNames = SourceNames(libraries = mapOf(ref("movies") to "Movies"))
        EditorSourcesOps.describe(scoped, movieNames).detail shouldBe "Latest 20 titles from Movies"
        EditorSourcesOps.describe(scoped, SourceNames()).detail shouldBe "Latest 20 titles"

        val bond = ref("bond")
        val named = MediaFilter(genres = setOf("Comedy"), excludeCollections = setOf(bond))
        EditorSourcesOps.filterDetail(named, mapOf(bond to "Bond films")) shouldBe "Comedy, Bond films"
        EditorSourcesOps.filterDetail(named) shouldBe "Comedy, Excl. 1 collection"
        val two = setOf(ref("a"), ref("b"))
        EditorSourcesOps.filterDetail(MediaFilter(excludeCollections = two)) shouldBe "Excl. 2 collections"
        EditorSourcesOps.filterDetail(
            MediaFilter(excludeCollections = two),
            mapOf(ref("a") to "Alpha", ref("b") to "Beta"),
        ) shouldBe "Alpha, Beta"
        EditorSourcesOps.filterDetail(
            MediaFilter(excludeCollections = two),
            mapOf(ref("a") to "Alpha"),
        ) shouldBe "Excl. 2 collections"
    }
}
