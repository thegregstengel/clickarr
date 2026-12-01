package net.clickarr.provider.plex

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PlexSubtitlesTest {
    @Test
    fun `a Plex-selected forced track does not shadow a full subtitle track in the viewer language`() {
        val forcedSelected = PlexStream(
            id = 10,
            streamType = 3,
            codec = "srt",
            languageCode = "eng",
            displayTitle = "English (Forced)",
            forced = true,
            selected = true,
        )
        val full = PlexStream(
            id = 11,
            streamType = 3,
            codec = "pgs",
            languageCode = "eng",
            displayTitle = "English (PGS)",
            forced = false,
            selected = false,
        )
        PlexSubtitles.choose(listOf(forcedSelected, full), language = "eng")?.id shouldBe 11L
    }

    @Test
    fun `explicit streamId overrides automatic selection including forced and other languages`() {
        val forced = PlexStream(id = 10, streamType = 3, codec = "srt", languageCode = "eng", forced = true)
        val french = PlexStream(id = 12, streamType = 3, codec = "srt", languageCode = "fra", forced = false)
        PlexSubtitles.choose(listOf(forced, french), language = "eng", streamId = "10")?.id shouldBe 10L
        PlexSubtitles.choose(listOf(forced, french), language = "eng", streamId = "12")?.id shouldBe 12L
    }
}
