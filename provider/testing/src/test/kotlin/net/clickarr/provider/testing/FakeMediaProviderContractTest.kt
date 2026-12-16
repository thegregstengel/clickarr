package net.clickarr.provider.testing

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.VideoKind
import net.clickarr.provider.api.ArtworkSize
import net.clickarr.provider.api.DeviceProfile
import net.clickarr.provider.api.MediaProvider
import net.clickarr.provider.api.Page
import net.clickarr.provider.api.allPages
import net.clickarr.provider.api.pageTotalWhenUnknown
import org.junit.jupiter.api.Test

class FakeMediaProviderContractTest : MediaProviderContractTest() {
    override fun provider(): MediaProvider = FakeMediaProvider()

    @Test
    fun `allPages walks short pages without skipping titles`() = runTest {
        val p = FakeMediaProvider()
        val movieLib = p.libraries().value()[1].ref
        val pageSize = 1
        val all = allPages { page -> p.movies(movieLib, Page(page.offset, pageSize)) }.value()
        all.map { it.ref.id.value }.sorted() shouldBe listOf("mv-bttf", "mv-fellowship", "mv-goonies", "mv-towers")
        pageTotalWhenUnknown(Page(0, 200), itemCount = 40) shouldBe 40
        pageTotalWhenUnknown(Page(0, 40), itemCount = 40) shouldBe 41
    }

    @Test
    fun `library filter by decade and genre narrows the result`() = runTest {
        val p = FakeMediaProvider()
        val movieLib = p.libraries().value()[1].ref
        val eighties = p.resolve(ProgrammingSource.Library(movieLib, MediaFilter(decadeStart = 1980))).value()
        eighties.map { it.ref.id.value }.sorted() shouldBe listOf("mv-bttf", "mv-goonies")
        val multi = p.resolve(ProgrammingSource.Library(movieLib, MediaFilter(decades = setOf(1980, 2000)))).value()
        multi.map { it.ref.id.value }.sorted() shouldBe listOf("mv-bttf", "mv-fellowship", "mv-goonies", "mv-towers")
        val sciFiEighties = MediaFilter(genres = setOf("Sci-Fi"), decadeStart = 1980)
        val eightiesComedy = p.resolve(ProgrammingSource.Library(movieLib, sciFiEighties)).value()
        eightiesComedy.map { it.ref.id.value } shouldBe listOf("mv-bttf")
    }

    @Test
    fun `recently added is the newest playables and a library can leave a collection out`() = runTest {
        val p = FakeMediaProvider()
        val newest = p.resolve(ProgrammingSource.RecentlyAdded(p.id, limit = 3)).value()
        newest.map { it.ref.id.value } shouldBe listOf("ep-6", "ep-5", "ep-4")

        val movieLib = p.libraries().value().first { it.kind == LibraryKind.MOVIES }.ref
        val lotr = p.library.collections.keys.first { it.name == "The Lord of the Rings" }.ref
        val kept = p.resolve(
            ProgrammingSource.Library(movieLib, MediaFilter(excludeCollections = setOf(lotr))),
        ).value()
        kept.map { it.ref.id.value }.sorted() shouldBe listOf("mv-bttf", "mv-goonies")
    }

    @Test
    fun `a show library filter matches the show before expanding its episodes`() = runTest {
        val p = FakeMediaProvider()
        val showLib = p.libraries().value().first { it.kind == LibraryKind.SHOWS }.ref
        val allEpisodes = listOf("ep-1", "ep-2", "ep-3", "ep-4", "ep-5", "ep-6")
        val officeEpisodes = listOf("ep-1", "ep-2", "ep-3", "ep-4")
        suspend fun ids(filter: MediaFilter) =
            p.resolve(ProgrammingSource.Library(showLib, filter)).value().map { it.ref.id.value }
        ids(MediaFilter(networks = setOf("NBC"))) shouldBe allEpisodes
        ids(MediaFilter(studios = setOf("NBC"))) shouldBe allEpisodes
        ids(MediaFilter(contentRatings = setOf("TV-14"))) shouldBe officeEpisodes
        ids(MediaFilter(labels = setOf("favorites"))) shouldBe officeEpisodes
    }

    @Test
    fun `library filters support labels and runtime bounds`() = runTest {
        val p = FakeMediaProvider()
        val movieLib = p.libraries().value().first { it.kind == LibraryKind.MOVIES }.ref
        suspend fun ids(filter: MediaFilter) =
            p.resolve(ProgrammingSource.Library(movieLib, filter)).value().map { it.ref.id.value }.sorted()
        ids(MediaFilter(labels = setOf("favorites"))) shouldBe listOf("mv-bttf", "mv-fellowship")
        ids(MediaFilter(maxRuntimeMinutes = 120)) shouldBe listOf("mv-bttf", "mv-goonies")
        ids(MediaFilter(minRuntimeMinutes = 170)) shouldBe listOf("mv-fellowship", "mv-towers")
    }

    @Test
    fun `failures propagate as typed errors`() = runTest {
        val p = FakeMediaProvider(failWith = ClickarrError.Unauthorized())
        (p.libraries() is Outcome.Failure) shouldBe true
        (p.playbackSource(p.library.movies.first().ref, DeviceProfile.Conservative, 1.minutes) is Outcome.Failure) shouldBe true
    }

    @Test
    fun `music videos, home videos, trailers, and logo artwork URLs work`() = runTest {
        val p = FakeMediaProvider()
        val libs = p.libraries().value()
        val musicLib = libs.first { it.kind == LibraryKind.MUSIC_VIDEOS }
        val homeLib = libs.first { it.kind == LibraryKind.HOME_VIDEOS }

        val musicVideos = p.videos(musicLib.ref).value().items
        musicVideos.map { it.ref.id.value } shouldBe listOf("mv-vid-1", "mv-vid-2")
        musicVideos.first().kind shouldBe VideoKind.MUSIC_VIDEO
        musicVideos.first().artist shouldBe "a-ha"

        val homeVideos = p.resolve(ProgrammingSource.Library(homeLib.ref)).value()
        homeVideos.map { it.ref.id.value } shouldBe listOf("hv-1")

        val bttf = p.library.movies.first { it.ref.id.value == "mv-bttf" }.ref
        val trailers = p.trailers(bttf).value()
        trailers.map { it.ref.id.value } shouldBe listOf("tr-bttf")
        trailers.single().kind shouldBe VideoKind.TRAILER
        (p.playbackSource(trailers.single().ref, DeviceProfile.Conservative, 0.minutes) is Outcome.Success) shouldBe true

        val logoUrl = p.artworkUrl(ArtworkRef(p.id, "/art/office-logo"), ArtworkSize.LOGO)
        logoUrl shouldContain "w=400"
        logoUrl shouldContain "h=150"
        logoUrl shouldContain "format=png"
    }
}
