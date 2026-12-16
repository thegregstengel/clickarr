package net.clickarr.provider.api

import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import net.clickarr.core.model.VideoKind
import org.junit.jupiter.api.Test

class MediaFilterMatchesTest {
    private fun film(year: Int?, minutes: Int = 90, labels: List<String> = emptyList()) = Movie(
        MediaRef(ProviderId("p"), NativeItemId("m")),
        "Title",
        year = year,
        runtime = minutes.minutes,
        labels = labels,
    )

    @Test
    fun `a missing year fails a year or decade bound and passes when none is set`() {
        val undated = film(null)
        MediaFilter().matches(undated) shouldBe true
        MediaFilter(yearFrom = 1990).matches(undated) shouldBe false
        MediaFilter(yearTo = 1999).matches(undated) shouldBe false
        MediaFilter(decades = setOf(1990)).matches(undated) shouldBe false
    }

    @Test
    fun `yearFrom and yearTo each bound one side`() {
        MediaFilter(yearFrom = 1990).matches(film(1990)) shouldBe true
        MediaFilter(yearFrom = 1990).matches(film(1989)) shouldBe false
        MediaFilter(yearTo = 1999).matches(film(1999)) shouldBe true
        MediaFilter(yearTo = 1999).matches(film(2000)) shouldBe false
    }

    @Test
    fun `a decade and a year range both have to match`() {
        val eightiesSlice = MediaFilter(decades = setOf(1980), yearFrom = 1985, yearTo = 1987)
        eightiesSlice.matches(film(1984)) shouldBe false
        eightiesSlice.matches(film(1986)) shouldBe true
        eightiesSlice.matches(film(1988)) shouldBe false
        eightiesSlice.matches(film(1990)) shouldBe false
        MediaFilter(decades = setOf(1990), yearFrom = 1980, yearTo = 1999).matches(film(1986)) shouldBe false
    }

    @Test
    fun `video items match genres, decades, years, and content ratings`() {
        val clip = Video(
            ref = MediaRef(ProviderId("p"), NativeItemId("v1")),
            title = "Take On Me",
            genres = listOf("Pop", "Synth-Pop"),
            year = 1985,
            artist = "a-ha",
            kind = VideoKind.MUSIC_VIDEO,
            runtime = 4.minutes,
            contentRating = "TV-PG",
        )
        MediaFilter(genres = setOf("pop"), decades = setOf(1980), contentRatings = setOf("tv-pg")).matches(clip) shouldBe true
        MediaFilter(yearFrom = 1980, yearTo = 1989).matches(clip) shouldBe true
        MediaFilter(genres = setOf("Rock")).matches(clip) shouldBe false
        MediaFilter(decades = setOf(1990)).matches(clip) shouldBe false
        MediaFilter(contentRatings = setOf("TV-MA")).matches(clip) shouldBe false
    }

    @Test
    fun `labels match case-insensitively with OR semantics on movies, shows, and videos`() {
        val labeledMovie = film(1999, labels = listOf("Favorites", "4K"))
        val unlabeledMovie = film(1999)
        val labeledShow = Show(
            ref = MediaRef(ProviderId("p"), NativeItemId("s1")),
            title = "Sitcom",
            labels = listOf("Comfort"),
        )
        val labeledVideo = Video(
            ref = MediaRef(ProviderId("p"), NativeItemId("v2")),
            title = "Clip",
            runtime = 5.minutes,
            labels = listOf("80s Hits"),
        )

        MediaFilter(labels = setOf("favorites")).matches(labeledMovie) shouldBe true
        MediaFilter(labels = setOf("Horror", "4k")).matches(labeledMovie) shouldBe true
        MediaFilter(labels = setOf("Horror")).matches(labeledMovie) shouldBe false
        MediaFilter(labels = setOf("Favorites")).matches(unlabeledMovie) shouldBe false
        MediaFilter(labels = setOf("comfort")).matches(labeledShow) shouldBe true
        MediaFilter(labels = setOf("80s hits")).matches(labeledVideo) shouldBe true
        MediaFilter().matches(unlabeledMovie) shouldBe true
    }

    @Test
    fun `min and max runtime bounds filter playables inclusively and leave non-playable shows untouched`() {
        val shortFilm = film(2020, minutes = 80)
        val mediumFilm = film(2020, minutes = 100)
        val longFilm = film(2020, minutes = 150)
        val show = Show(MediaRef(ProviderId("p"), NativeItemId("s2")), "Show")

        val minFilter = MediaFilter(minRuntimeMinutes = 100)
        minFilter.matches(shortFilm) shouldBe false
        minFilter.matches(mediumFilm) shouldBe true
        minFilter.matches(longFilm) shouldBe true
        minFilter.matches(show) shouldBe true

        val maxFilter = MediaFilter(maxRuntimeMinutes = 100)
        maxFilter.matches(shortFilm) shouldBe true
        maxFilter.matches(mediumFilm) shouldBe true
        maxFilter.matches(longFilm) shouldBe false
        maxFilter.matches(show) shouldBe true

        val rangeFilter = MediaFilter(minRuntimeMinutes = 90, maxRuntimeMinutes = 120)
        rangeFilter.matches(shortFilm) shouldBe false
        rangeFilter.matches(mediumFilm) shouldBe true
        rangeFilter.matches(longFilm) shouldBe false
        rangeFilter.matches(show) shouldBe true
    }
}
