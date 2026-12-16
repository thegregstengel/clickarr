package net.clickarr.provider.plex

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import net.clickarr.core.common.ClickarrError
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
import net.clickarr.provider.api.DeviceProfile
import net.clickarr.provider.api.Page
import net.clickarr.provider.api.PlaybackOptions
import net.clickarr.provider.api.PlaybackSource
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class PlexVideosAndTrailersTest {
    private val server = MockWebServer()
    private val providerId = ProviderId("plex-p3")
    private val mapper = PlexMapper(providerId)
    private val identity = ClientIdentity("device-1", "Test TV", "0.0.1")

    private fun provider(): PlexProvider {
        val baseUrl = server.url("/").toString().trimEnd('/')
        return PlexProvider(
            id = providerId,
            server = ServerInfo(providerId, ProviderKind.PLEX, "m-id", "Living Room", baseUrl),
            token = "tok",
            identity = identity,
            client = OkHttpClient(),
        )
    }

    private fun <T> Outcome<T>.value(): T = when (this) {
        is Outcome.Success -> value
        is Outcome.Failure -> error("expected success, got $error")
    }

    private fun ref(key: String) = MediaRef(providerId, NativeItemId(key))

    @AfterEach
    fun tearDown() = server.shutdown()

    @Test
    fun `clearLogo is extracted from metadata images and LOGO artwork URL requests transparent png`() {
        val withLogo = PlexMetadata(
            ratingKey = "101",
            type = "show",
            title = "The Office",
            thumb = "/library/metadata/101/thumb/1",
            images = listOf(
                PlexImage(type = "background", url = "/library/metadata/101/art/1"),
                PlexImage(type = "clearLogo", url = "/library/metadata/101/clearLogo/1"),
            ),
        )
        mapper.artwork(withLogo).logo shouldBe ArtworkRef(providerId, "/library/metadata/101/clearLogo/1")

        val withoutLogo = PlexMetadata(ratingKey = "102", type = "movie", title = "No Logo")
        mapper.artwork(withoutLogo).logo shouldBe null

        val url = provider().artworkUrl(ArtworkRef(providerId, "/library/metadata/101/clearLogo/1"), ArtworkSize.LOGO)
        url shouldContain "/photo/:/transcode"
        url shouldContain "width=400"
        url shouldContain "height=150"
        url shouldContain "format=png"
        url shouldContain "X-Plex-Token=tok"
    }

    @Test
    fun `library classification distinguishes standard movies, home videos, music videos, and music`() {
        mapper.library(PlexDirectory("1", "movie", "Movies", agent = "tv.plex.agents.movie")).kind shouldBe LibraryKind.MOVIES
        mapper.library(PlexDirectory("2", "movie", "Movies", agent = "com.plexapp.agents.imdb")).kind shouldBe LibraryKind.MOVIES
        mapper.library(PlexDirectory("3", "movie", "Movies")).kind shouldBe LibraryKind.MOVIES
        mapper.library(PlexDirectory("4", "movie", "Home Videos", agent = "com.plexapp.agents.none")).kind shouldBe LibraryKind.HOME_VIDEOS
        mapper.library(PlexDirectory("5", "movie", "Personal", scanner = "Plex Personal Media")).kind shouldBe LibraryKind.HOME_VIDEOS
        mapper.library(
            PlexDirectory("6", "movie", "Music Videos", agent = "tv.plex.agents.none", scanner = "Plex Video Files Scanner"),
        ).kind shouldBe LibraryKind.MUSIC_VIDEOS
        mapper.library(PlexDirectory("7", "artist", "Music", agent = "tv.plex.agents.music")).kind shouldBe LibraryKind.OTHER
        mapper.library(PlexDirectory("8", "clip", "Clips")).kind shouldBe LibraryKind.MUSIC_VIDEOS
    }

    @Test
    fun `clip metadata maps to Video with artist, album, and subtype-inferred kind`() {
        val clip = PlexMetadata(
            ratingKey = "700",
            type = "clip",
            subtype = "musicVideo",
            title = "Take On Me",
            year = 1985,
            parentTitle = "Hunting High and Low",
            grandparentTitle = "a-ha",
            duration = 240_000,
        )
        val mapped = mapper.item(clip) as Video
        mapped.artist shouldBe "a-ha"
        mapped.album shouldBe "Hunting High and Low"
        mapped.kind shouldBe VideoKind.MUSIC_VIDEO
        mapped.runtime shouldBe 240.seconds

        val singleArtist = mapper.video(
            PlexMetadata(ratingKey = "701", type = "clip", title = "Live", parentTitle = "Depeche Mode", duration = 180_000),
            defaultKind = VideoKind.HOME_VIDEO,
        )
        singleArtist.artist shouldBe "Depeche Mode"
        singleArtist.album shouldBe null
        singleArtist.kind shouldBe VideoKind.HOME_VIDEO
    }

    @Test
    fun `videos endpoint paginates, infers library video kind, and resolves filtered libraries`() = runTest {
        val sectionsJson = """
            {"MediaContainer":{"size":2,"Directory":[
              {"key":"3","type":"movie","title":"Home Videos","agent":"com.plexapp.agents.none"},
              {"key":"4","type":"movie","title":"Music Videos","agent":"tv.plex.agents.none"}
            ]}}
        """.trimIndent()
        val homeJson = """
            {"MediaContainer":{"size":2,"totalSize":2,"Metadata":[
              {"ratingKey":"301","type":"movie","title":"Beach 1998","year":1998,"duration":600000,"Genre":[{"tag":"Family"}]},
              {"ratingKey":"302","type":"movie","title":"Skiing 2004","year":2004,"duration":300000,"Genre":[{"tag":"Sports"}]}
            ]}}
        """.trimIndent()
        val musicJson = """
            {"MediaContainer":{"size":1,"totalSize":1,"Metadata":[
              {"ratingKey":"401","type":"clip","title":"Take On Me","year":1985,"grandparentTitle":"a-ha","duration":240000}
            ]}}
        """.trimIndent()
        val recorded = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recorded += request
                return when (request.requestUrl?.encodedPath) {
                    "/library/sections" -> jsonOk(sectionsJson)
                    "/library/sections/3/all" -> jsonOk(homeJson)
                    "/library/sections/4/all" -> jsonOk(musicJson)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val p = provider()
        p.libraries().value().map { it.kind } shouldBe listOf(LibraryKind.HOME_VIDEOS, LibraryKind.MUSIC_VIDEOS)

        val homePage = p.videos(ref("3"), Page(offset = 0, size = 25)).value()
        homePage.items.map { it.ref.id.value } shouldBe listOf("301", "302")
        homePage.items.map { it.kind } shouldBe listOf(VideoKind.HOME_VIDEO, VideoKind.HOME_VIDEO)
        recorded.last().getHeader("X-Plex-Container-Start") shouldBe "0"
        recorded.last().getHeader("X-Plex-Container-Size") shouldBe "25"

        val musicPage = p.videos(ref("4")).value()
        musicPage.items.single().kind shouldBe VideoKind.MUSIC_VIDEO
        musicPage.items.single().artist shouldBe "a-ha"

        val filtered = p.resolve(ProgrammingSource.Library(ref("3"), MediaFilter(genres = setOf("Family")))).value()
        filtered.map { it.ref.id.value } shouldBe listOf("301")
    }

    @Test
    fun `trailers endpoint fetches extras and keeps trailer clips or positive-duration untyped clips`() = runTest {
        val extrasJson = """
            {"MediaContainer":{"size":4,"Metadata":[
              {"ratingKey":"801","type":"clip","subtype":"trailer","title":"Official Trailer","duration":145000},
              {"ratingKey":"802","type":"clip","subtype":"behindTheScenes","title":"Making Of","duration":300000},
              {"ratingKey":"803","type":"clip","title":"Teaser","duration":60000},
              {"ratingKey":"804","type":"clip","title":"Broken Clip","duration":0}
            ]}}
        """.trimIndent()
        server.enqueue(jsonOk(extrasJson))

        val trailers = provider().trailers(ref("101")).value()
        trailers.map { it.ref.id.value } shouldBe listOf("801", "803")
        trailers.map { it.kind } shouldBe listOf(VideoKind.TRAILER, VideoKind.TRAILER)
        server.takeRequest().requestUrl?.encodedPath shouldBe "/library/metadata/101/extras"
    }

    @Test
    fun `Plex Label tags decode and map to labels on shows, movies, and videos`() {
        val raw = """
            {"MediaContainer":{"Metadata":[
              {"ratingKey":"1","type":"show","title":"The Office","Label":[{"tag":" Favorites "},{"tag":""},{"tag":"Work"}]},
              {"ratingKey":"2","type":"movie","title":"Alien","duration":7020000,"Label":[{"tag":"Sci-Fi Classic"},{"tag":"   "}]},
              {"ratingKey":"3","type":"clip","title":"Take On Me","duration":240000,"Label":[{"tag":"80s"}]}
            ]}}
        """.trimIndent()
        val items = plexJson.decodeFromString(PlexResponse.serializer(), raw).container.metadata
        mapper.show(items[0]).labels shouldBe listOf("Favorites", "Work")
        mapper.movie(items[1]).labels shouldBe listOf("Sci-Fi Classic")
        mapper.video(items[2]).labels shouldBe listOf("80s")
    }

    @Test
    fun `playbackSource skips unavailable versions and reports offline files clearly`() = runTest {
        val multiVersion = """
            {"MediaContainer":{"Metadata":[{
              "ratingKey":"55","type":"movie","title":"Star Wars","duration":7200000,
              "Media":[
                {"id":10,"container":"mkv","videoCodec":"hevc","audioCodec":"eac3","width":1920,"height":1080,
                 "Part":[{"id":100,"key":"/library/parts/100/file.mkv","accessible":false,"exists":false}]},
                {"id":11,"container":"mp4","videoCodec":"h264","audioCodec":"aac","width":1920,"height":1080,
                 "Part":[{"id":101,"key":"/library/parts/101/file.mp4","accessible":true,"exists":true}]}
              ]
            }]}}
        """.trimIndent()
        val onlyOffline = """
            {"MediaContainer":{"Metadata":[{
              "ratingKey":"56","type":"movie","title":"Star Wars Offline","duration":7200000,
              "Media":[
                {"id":12,"container":"mkv","videoCodec":"hevc","audioCodec":"eac3","width":1920,"height":1080,
                 "Part":[{"id":102,"key":"/library/parts/102/file.mkv","accessible":false,"exists":false}]}
              ]
            }]}}
        """.trimIndent()
        server.enqueue(jsonOk(multiVersion))
        server.enqueue(jsonOk(multiVersion))
        server.enqueue(jsonOk(onlyOffline))

        val plex = provider()
        val picked = plex.playbackSource(MediaRef(providerId, NativeItemId("55")), DeviceProfile.Conservative, Duration.ZERO)
        val direct = picked.shouldBeInstanceOf<Outcome.Success<PlaybackSource.DirectPlay>>().value
        direct.url shouldContain "/library/parts/101/file.mp4"

        val options = plex.playbackOptions(MediaRef(providerId, NativeItemId("55")))
            .shouldBeInstanceOf<Outcome.Success<PlaybackOptions>>().value
        options.videos[0].label shouldContain "(Unavailable)"
        options.videos[1].label.contains("(Unavailable)") shouldBe false

        val failed = plex.playbackSource(MediaRef(providerId, NativeItemId("56")), DeviceProfile.Conservative, Duration.ZERO)
        val err = failed.shouldBeInstanceOf<Outcome.Failure>().error
        err.shouldBeInstanceOf<ClickarrError.NotFound>().message shouldContain "unavailable"

        server.takeRequest().requestUrl?.queryParameter("checkFiles") shouldBe "1"
        server.takeRequest().requestUrl?.queryParameter("checkFiles") shouldBe "1"
        server.takeRequest().requestUrl?.queryParameter("checkFiles") shouldBe "1"
    }

    @Test
    fun `soft-deleted Plex parts and media versions are skipped even without accessible or exists flags`() = runTest {
        val softDeletedFirst = """
            {"MediaContainer":{"Metadata":[{
              "ratingKey":"57","type":"movie","title":"Star Wars: Episode IV","duration":7200000,
              "Media":[
                {"id":20,"duration":7100000,"container":"mp4","videoCodec":"h264","audioCodec":"aac","width":1920,"height":1080,
                 "Part":[{"id":200,"key":"/library/parts/200/old.mp4","deletedAt":1797365738}]},
                {"id":21,"duration":7500000,"container":"mkv","videoCodec":"h264","audioCodec":"aac","width":1920,"height":1080,
                 "Part":[{"id":201,"key":"/library/parts/201/new.mkv"}]}
              ]
            }]}}
        """.trimIndent()
        server.enqueue(jsonOk(softDeletedFirst))

        val plex = provider()
        val picked = plex.playbackSource(MediaRef(providerId, NativeItemId("57")), DeviceProfile.Conservative, Duration.ZERO)
        val direct = picked.shouldBeInstanceOf<Outcome.Success<PlaybackSource.DirectPlay>>().value
        direct.url shouldContain "/library/parts/201/new.mkv"

        val meta = plexJson.decodeFromString(PlexResponse.serializer(), softDeletedFirst).container.metadata.single()
        val mapped = mapper.movie(meta)
        mapped.runtime shouldBe 7500.seconds
        mapped.media.map { it.id } shouldBe listOf("21")
    }

    private fun jsonOk(body: String) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
}
