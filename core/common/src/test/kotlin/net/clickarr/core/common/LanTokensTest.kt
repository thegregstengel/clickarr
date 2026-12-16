package net.clickarr.core.common

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.string.shouldMatch
import java.util.Random
import org.junit.jupiter.api.Test

class LanTokensTest {
    @Test
    fun `word list is large, unique, and easy to type`() {
        val words = LanTokens.allWords()
        words.size shouldBeGreaterThanOrEqual 400
        words.distinct() shouldHaveSize words.size
        words.forEach { word -> word shouldMatch Regex("^[a-z]{3,9}$") }
    }

    @Test
    fun `randomWord returns valid words from the list`() {
        val rng = Random(42L)
        val picks = (1..20).map { LanTokens.randomWord(rng) }
        picks.toSet().size shouldBeGreaterThanOrEqual 10
        picks.forEach { it shouldMatch Regex("^[a-z]{3,9}$") }
    }
}
