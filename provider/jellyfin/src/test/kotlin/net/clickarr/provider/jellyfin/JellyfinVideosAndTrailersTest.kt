package net.clickarr.provider.jellyfin

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.ProviderKind
import net.clickarr.core.model.ServerInfo
import net.clickarr.core.model.Video
import net.clickarr.core.model.VideoKind
import net.clickarr.provider.api.ArtworkSize
import net.clickarr.provider.api.ClientIdentity
import net.clickarr.provider.api.Page
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class JellyfinVideosAndTrailersTest {
    private val server = MockWebServer()
    private val providerId = ProviderId("jf-p3")
    private val mapper = JellyfinMapper(providerId)
    private val identity = ClientIdentity("device-1", "Test TV", "0.0.1")

    private fun provider(): JellyfinProvider {
        val baseUrl = server.url("/").toString().trimEnd('/')
        return JellyfinProvider(
            id = providerId,
            server = ServerInfo(providerId, ProviderKind.JELLYFIN, providerId.value, "Den", baseUrl),
            token = "jf-token",
            userId = "user-1",
            identity = identity,
            client = OkHttpClient(),
        )
    }

    private fun <T> Outcome<T>.value(): T = when (this) {
        is Outcome.Success -> value
        is Outcome.Failure -> error("expected success, got $error")
    }

    private fun ref(id: String) = MediaRef(providerId, NativeItemId(id))

    @AfterEach
    fun tearDown() = server.shutdown()

    @Test
    fun `logo artwork maps own Logo tag, falls back to parent logo, and LOGO URL uses maxWidth without cropping`() {
        val ownLogo = JfItem(
            id = "show-1",
            name = "The Office",
            type = "Series",
            imageTags = mapOf("Logo" to "own-tag"),
            parentLogoItemId = "other",
            parentLogoImageTag = "other-tag",
        )
        mapper.show(ownLogo).artwork.logo shouldBe ArtworkRef(providerId, "/Items/show-1/Images/Logo?tag=own-tag")

        val inheritedLogo = JfItem(
            id = "ep-1",
            name = "Pilot",
            type = "Episode",
            seriesId = "show-1",
            parentLogoItemId = "show-1",
            parentLogoImageTag = "series-logo",
        )
        mapper.episode(inheritedLogo).artwork.logo shouldBe ArtworkRef(providerId, "/Items/show-1/Images/Logo?tag=series-logo")

        val logoUrl = provider().artworkUrl(ArtworkRef(providerId, "/Items/show-1/Images/Logo?tag=own-tag"), ArtworkSize.LOGO)
        logoUrl shouldContain "/Items/show-1/Images/Logo?tag=own-tag"
        logoUrl shouldContain "maxWidth=400"
        logoUrl shouldNotContain "fillWidth"
        logoUrl shouldNotContain "fillHeight"
        logoUrl shouldNotContain "jf-token"
    }

    @Test
    fun `libraries map musicvideos and homevideos and items map MusicVideo, Video, and Trailer`() {
        mapper.library(JfItem("l1", "Music Videos", collectionType = "musicvideos")).kind shouldBe LibraryKind.MUSIC_VIDEOS
        mapper.library(JfItem("l2", "Home Videos", collectionType = "homevideos")).kind shouldBe LibraryKind.HOME_VIDEOS
        mapper.library(JfItem("l3", "Movies", collectionType = "movies")).kind shouldBe LibraryKind.MOVIES

        val mv = mapper.item(
            JfItem(
                id = "mv-1",
                name = "Take On Me",
                type = "MusicVideo",
                artists = listOf("a-ha"),
                album = "Hunting High and Low",
                runTimeTicks = 2_400_000_000L,
            ),
        ) as Video
        mv.kind shouldBe VideoKind.MUSIC_VIDEO
        mv.artist shouldBe "a-ha"
        mv.album shouldBe "Hunting High and Low"
        mv.runtime shouldBe 240.seconds

        (mapper.item(JfItem(id = "hv-1", name = "Vacation", type = "Video")) as Video).kind shouldBe VideoKind.HOME_VIDEO
        (mapper.item(JfItem(id = "tr-1", name = "Trailer", type = "Trailer")) as Video).kind shouldBe VideoKind.TRAILER
    }

    @Test
    fun `videos endpoint queries user items with expected parameters and resolves video libraries`() = runTest {
        val viewsJson = """
            {"Items":[
              {"Id":"lib-mv","Name":"Music Videos","Type":"CollectionFolder","CollectionType":"musicvideos"},
              {"Id":"lib-hv","Name":"Home Videos","Type":"CollectionFolder","CollectionType":"homevideos"}
            ],"TotalRecordCount":2}
        """.trimIndent()
        val videosJson = """
            {"Items":[
              {"Id":"mv-1","Name":"Take On Me","Type":"MusicVideo","ProductionYear":1985,"Genres":["Pop"],
               "Artists":["a-ha"],"Album":"Hunting High and Low","RunTimeTicks":2400000000},
              {"Id":"hv-1","Name":"Family Clip","Type":"Video","ProductionYear":1998,"Genres":["Family"],
               "RunTimeTicks":1200000000}
            ],"TotalRecordCount":2}
        """.trimIndent()
        val recorded = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recorded += request
                return when (request.requestUrl?.encodedPath) {
                    "/UserViews" -> jsonOk(viewsJson)
                    "/Users/user-1/Items" -> jsonOk(videosJson)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val p = provider()
        val page = p.videos(ref("lib-mv"), Page(offset = 10, size = 20)).value()
        page.items.map { it.ref.id.value } shouldBe listOf("mv-1", "hv-1")
        page.items.map { it.kind } shouldBe listOf(VideoKind.MUSIC_VIDEO, VideoKind.HOME_VIDEO)

        val url = recorded.last().requestUrl!!
        url.encodedPath shouldBe "/Users/user-1/Items"
        url.queryParameter("ParentId") shouldBe "lib-mv"
        url.queryParameter("Recursive") shouldBe "true"
        url.queryParameter("IncludeItemTypes") shouldBe "MusicVideo,Video"
        url.queryParameter("Fields") shouldBe "Genres,Studios,Overview,ProductionYear,PremiereDate,MediaSources"
        url.queryParameter("StartIndex") shouldBe "10"
        url.queryParameter("Limit") shouldBe "20"

        val filtered = p.resolve(ProgrammingSource.Library(ref("lib-mv"), MediaFilter(genres = setOf("Pop")))).value()
        filtered.map { it.ref.id.value } shouldBe listOf("mv-1")
    }

    @Test
    fun `trailers endpoint fetches LocalTrailers array and maps items to TRAILER`() = runTest {
        val trailersJson = """
            [
              {"Id":"tr-1","Name":"Theatrical Trailer","Type":"Trailer","RunTimeTicks":1400000000},
              {"Id":"tr-2","Name":"Teaser","Type":"Video","RunTimeTicks":600000000}
            ]
        """.trimIndent()
        server.enqueue(jsonOk(trailersJson))

        val trailers = provider().trailers(ref("movie-1")).value()
        trailers.map { it.ref.id.value } shouldBe listOf("tr-1", "tr-2")
        trailers.map { it.kind } shouldBe listOf(VideoKind.TRAILER, VideoKind.TRAILER)
        trailers.first().runtime shouldBe 140.seconds
        server.takeRequest().requestUrl?.encodedPath shouldBe "/Users/user-1/Items/movie-1/LocalTrailers"
    }

    @Test
    fun `Jellyfin Tags decode and map to labels on shows, movies, and videos`() {
        val raw = """
            {"Items":[
              {"Id":"s1","Name":"The Office","Type":"Series","Tags":[" Favorites ","","Work"]},
              {"Id":"m1","Name":"Alien","Type":"Movie","RunTimeTicks":70200000000,"Tags":["Sci-Fi Classic","   "]},
              {"Id":"v1","Name":"Take On Me","Type":"MusicVideo","RunTimeTicks":2400000000,"Tags":["80s"]}
            ]}
        """.trimIndent()
        val items = jellyfinJson.decodeFromString(JfItems.serializer(), raw).items
        mapper.show(items[0]).labels shouldBe listOf("Favorites", "Work")
        mapper.movie(items[1]).labels shouldBe listOf("Sci-Fi Classic")
        mapper.video(items[2]).labels shouldBe listOf("80s")
    }

    private fun jsonOk(body: String) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
}
