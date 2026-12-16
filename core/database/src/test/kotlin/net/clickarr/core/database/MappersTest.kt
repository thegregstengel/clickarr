package net.clickarr.core.database

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import net.clickarr.core.model.AppointmentOverride
import net.clickarr.core.model.Artwork
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.FillerConfig
import net.clickarr.core.model.FillerMode
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.Video
import net.clickarr.core.model.VideoKind
import org.junit.jupiter.api.Test

class MappersTest {
    private val provider = ProviderId("p1")
    private val ref = MediaRef(provider, NativeItemId("v1"))
    private val now = Instant.parse("2026-10-09T19:00:00Z")

    @Test
    fun `Video round-trips through MediaItemEntity preserving artist, album, kind, and logo artwork`() {
        val video = Video(
            ref = ref,
            title = "Take On Me",
            artwork = Artwork(
                thumb = ArtworkRef(provider, "/thumb/1"),
                logo = ArtworkRef(provider, "/logo/1"),
            ),
            genres = listOf("Synthpop", "80s"),
            year = 1985,
            artist = "a-ha",
            album = "Hunting High and Low",
            kind = VideoKind.MUSIC_VIDEO,
            runtime = 225.seconds,
        )
        val entity = video.toEntity(now)
        entity.type shouldBe "VIDEO:MUSIC_VIDEO"
        entity.grandparentTitle shouldBe "a-ha"
        entity.studio shouldBe "Hunting High and Low"

        val restored = entity.toModel() as Video
        restored.ref shouldBe video.ref
        restored.title shouldBe video.title
        restored.artist shouldBe "a-ha"
        restored.album shouldBe "Hunting High and Low"
        restored.kind shouldBe VideoKind.MUSIC_VIDEO
        restored.artwork.logo shouldBe ArtworkRef(provider, "/logo/1")
        restored.runtime shouldBe 225.seconds
        restored.year shouldBe 1985
        restored.genres shouldBe listOf("Synthpop", "80s")
    }

    @Test
    fun `LibraryEntity maps MUSIC_VIDEOS and HOME_VIDEOS and falls back to OTHER on unknown kind`() {
        val mv = Library(ref, "Music Videos", LibraryKind.MUSIC_VIDEOS)
        mv.toEntity().toModel() shouldBe mv

        val hv = Library(ref, "Home Movies", LibraryKind.HOME_VIDEOS)
        hv.toEntity().toModel() shouldBe hv

        LibraryEntity(provider.value, "x", "Mystery", "FUTURE_KIND").toModel().kind shouldBe LibraryKind.OTHER
    }

    @Test
    fun `ChannelExtras and ChannelIcon Badge round-trip cleanly`() {
        val blockSnap = LineupSnapshotId("snap-block")
        val fillerSnap = LineupSnapshotId("snap-filler")
        val schedule = ChannelSchedule(
            timeZoneId = "America/New_York",
            blocks = listOf(
                DaypartBlock(
                    id = "morning",
                    label = "Morning Cartoons",
                    days = setOf(DayOfWeek.SATURDAY),
                    startMinute = 480,
                    endMinute = 720,
                    lineup = blockSnap,
                ),
            ),
            overrides = listOf(
                AppointmentOverride(
                    id = "friday-movie",
                    label = "Friday Movie Night",
                    start = now,
                    end = now + 120.minutes,
                    entry = LineupEntry(ref, 100.minutes, "Back to the Future", "1985"),
                ),
            ),
        )
        val filler = FillerConfig(mode = FillerMode.CUSTOM_POOL, poolLineup = fillerSnap, includeTrailers = true)
        val channel = Channel(
            id = ChannelId("ch-1"),
            number = 12,
            name = "MTV",
            icon = ChannelIcon.Badge("MTV", "Music TV", 0xFFF43F5EL),
            source = ProgrammingSource.Library(ref),
            seed = 42L,
            lineup = LineupSnapshotId("snap-base"),
            anchor = now,
            schedule = schedule,
            filler = filler,
        )

        val base = channel.toEntity(now).toModel()
        base.icon shouldBe ChannelIcon.Badge("MTV", "Music TV", 0xFFF43F5EL)
        base.schedule.shouldBeNull()
        base.filler.shouldBeNull()

        val extras = channel.toExtras()!!
        val row = SyncStateEntity(channelExtrasKey(channel.id.value), encodeChannelExtras(extras))
        val parsed = parseChannelExtras(listOf(row, SyncStateEntity("drive:base", "5")))
        parsed.keys shouldBe setOf("ch-1")

        val hydrated = base.withExtras(parsed[base.id.value])
        hydrated shouldBe channel
    }
}
