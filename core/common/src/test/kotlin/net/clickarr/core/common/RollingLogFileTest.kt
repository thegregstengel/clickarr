package net.clickarr.core.common

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import kotlinx.datetime.Instant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RollingLogFileTest {
    @Test
    fun `persists and reloads redacted entries including multiline messages`(@TempDir dir: File) {
        val file = File(dir, "clickarr-diagnostics.log")
        val store = RollingLogFile(file)
        val t1 = Instant.parse("2026-12-07T18:50:00Z")
        val t2 = Instant.parse("2026-12-07T18:51:00Z")

        store.append(LogEntry(1L, t1, Log.Level.INFO, "Plex", "direct play http://plex/p?X-Plex-Token=topsecret"))
        store.append(LogEntry(2L, t2, Log.Level.ERROR, "Media3", "line1\nline2\twith\\slash"))

        val raw = file.readText(Charsets.UTF_8)
        raw shouldNotContain "topsecret"
        raw shouldContain "<redacted>"

        val loaded = store.load()
        loaded shouldHaveSize 2
        loaded[0].timestamp shouldBe t1
        loaded[0].level shouldBe Log.Level.INFO
        loaded[0].tag shouldBe "Plex"
        loaded[0].message shouldContain "X-Plex-Token=<redacted>"
        loaded[1].timestamp shouldBe t2
        loaded[1].level shouldBe Log.Level.ERROR
        loaded[1].message shouldBe "line1\nline2\twith\\slash"
    }

    @Test
    fun `skips malformed lines and compacts when file exceeds byte budget`(@TempDir dir: File) {
        val file = File(dir, "clickarr-diagnostics.log")
        file.writeText("corrupt line without tabs\nnot-a-number\tINFO\tTag\tmsg\n", Charsets.UTF_8)
        val store = RollingLogFile(file, maxEntries = 5, maxBytes = 400L)
        val base = Instant.parse("2026-12-07T18:00:00Z")

        repeat(20) { i ->
            val at = Instant.fromEpochMilliseconds(base.toEpochMilliseconds() + i * 1_000L)
            store.append(LogEntry(i.toLong(), at, Log.Level.INFO, "Tune", "entry number $i with padding text"))
        }

        val loaded = store.load()
        loaded shouldHaveSize 5
        loaded.first().message shouldContain "entry number 15"
        loaded.last().message shouldContain "entry number 19"
        (file.length() <= 400L) shouldBe true
    }

    @Test
    fun `compaction trims to byte ceiling even when fewer than maxEntries lines exceed maxBytes`(@TempDir dir: File) {
        val file = File(dir, "clickarr-diagnostics.log")
        val store = RollingLogFile(file, maxEntries = 100, maxBytes = 220L)
        val base = Instant.parse("2026-12-07T18:00:00Z")

        repeat(10) { i ->
            val at = Instant.fromEpochMilliseconds(base.toEpochMilliseconds() + i * 1_000L)
            store.append(LogEntry(i.toLong(), at, Log.Level.INFO, "Tune", "long line $i " + "x".repeat(60)))
        }

        (file.length() <= 220L) shouldBe true
        val loaded = store.load()
        loaded.last().message shouldContain "long line 9"
    }
}
