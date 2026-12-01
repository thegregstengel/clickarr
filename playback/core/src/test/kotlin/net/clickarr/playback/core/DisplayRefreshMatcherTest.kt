package net.clickarr.playback.core

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DisplayRefreshMatcherTest {
    private val tvModes = listOf(
        DisplayRefreshMode(id = 1, width = 3840, height = 2160, refreshRateHz = 60.0f),
        DisplayRefreshMode(id = 2, width = 3840, height = 2160, refreshRateHz = 59.94f),
        DisplayRefreshMode(id = 3, width = 3840, height = 2160, refreshRateHz = 50.0f),
        DisplayRefreshMode(id = 4, width = 3840, height = 2160, refreshRateHz = 24.0f),
        DisplayRefreshMode(id = 5, width = 3840, height = 2160, refreshRateHz = 23.976f),
        DisplayRefreshMode(id = 6, width = 1920, height = 1080, refreshRateHz = 23.976f),
    )
    private val active4k60 = tvModes.first()

    @Test
    fun `matches exact 1x rate at active resolution for 23-976 fps and 24 fps film`() {
        DisplayRefreshMatcher.bestModeId(tvModes, active4k60, 23.976f) shouldBe 5
        DisplayRefreshMatcher.bestModeId(tvModes, active4k60, 24.0f) shouldBe 4
    }

    @Test
    fun `matches 2x integer multiples for 25 fps PAL and 29-97 fps NTSC`() {
        DisplayRefreshMatcher.bestModeId(tvModes, active4k60, 25.0f) shouldBe 3
        DisplayRefreshMatcher.bestModeId(tvModes, active4k60, 29.97f) shouldBe 2
    }

    @Test
    fun `never switches away from the active display resolution`() {
        val only1080p24 = listOf(
            active4k60,
            DisplayRefreshMode(id = 9, width = 1920, height = 1080, refreshRateHz = 23.976f),
        )
        DisplayRefreshMatcher.bestModeId(only1080p24, active4k60, 23.976f).shouldBeNull()
    }

    @Test
    fun `prefers 1x over 2x when both match with equal accuracy`() {
        val modes = listOf(
            DisplayRefreshMode(id = 10, width = 1920, height = 1080, refreshRateHz = 60.0f),
            DisplayRefreshMode(id = 11, width = 1920, height = 1080, refreshRateHz = 48.0f),
            DisplayRefreshMode(id = 12, width = 1920, height = 1080, refreshRateHz = 24.0f),
        )
        DisplayRefreshMatcher.bestModeId(modes, modes.first(), 24.0f) shouldBe 12
    }

    @Test
    fun `returns null for invalid or non-positive frame rates`() {
        DisplayRefreshMatcher.bestModeId(tvModes, active4k60, 0f).shouldBeNull()
        DisplayRefreshMatcher.bestModeId(tvModes, active4k60, -1f).shouldBeNull()
        DisplayRefreshMatcher.bestModeId(tvModes, active4k60, Float.NaN).shouldBeNull()
    }
}
