package net.clickarr.data

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.Video
import net.clickarr.core.model.VideoKind
import org.junit.jupiter.api.Test

class ChannelStorageTest {
    private val provider = ProviderId("p1")

    @Test
    fun `Video converts to LineupEntry with artist or album subtitle and artist or kind group`() {
        val withArtist = Video(
            ref = MediaRef(provider, NativeItemId("v1")),
            title = "Take On Me",
            artist = "a-ha",
            album = "Hunting High and Low",
            kind = VideoKind.MUSIC_VIDEO,
            runtime = 225.seconds,
        ).toLineupEntry()
        withArtist.title shouldBe "Take On Me"
        withArtist.subtitle shouldBe "a-ha"
        withArtist.group shouldBe "a-ha"
        withArtist.duration shouldBe 225.seconds

        val albumOnly = Video(
            ref = MediaRef(provider, NativeItemId("v2")),
            title = "Beach Trip",
            artist = "  ",
            album = "Summer 1998",
            kind = VideoKind.HOME_VIDEO,
            runtime = 120.seconds,
        ).toLineupEntry()
        albumOnly.title shouldBe "Beach Trip"
        albumOnly.subtitle shouldBe "Summer 1998"
        albumOnly.group shouldBe "video:HOME_VIDEO"

        val plain = Video(
            ref = MediaRef(provider, NativeItemId("v3")),
            title = "Station ID",
            kind = VideoKind.BUMPER,
            runtime = 10.seconds,
        ).toLineupEntry()
        plain.title shouldBe "Station ID"
        plain.subtitle.shouldBeNull()
        plain.group shouldBe "video:BUMPER"
    }
}
