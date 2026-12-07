package net.clickarr.core.common

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.IOException
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class LogTest {
    private val fixedInstant = Instant.parse("2026-12-07T18:52:17Z")

    @BeforeEach
    fun setUp() {
        Log.clearHistory()
        Log.minLevel = Log.Level.VERBOSE
        Log.clock = Clock { fixedInstant }
        Log.entryListener = null
    }

    @AfterEach
    fun tearDown() {
        Log.clearHistory()
        Log.minLevel = Log.Level.DEBUG
        Log.clock = Clock.System
        Log.entryListener = null
    }

    @Test
    fun `entries include timestamps, redaction, and root cause of chained throwables`() {
        val root = IOException("Connection reset on http://plex/video?X-Plex-Token=secret999")
        val outer = IllegalStateException("Source error", root)
        Log.w("Media3", outer) { "ExoPlayer error ERROR_CODE_IO_UNSPECIFIED" }

        val entries = Log.recentEntries()
        entries shouldHaveSize 1
        val entry = entries.single()
        entry.timestamp shouldBe fixedInstant
        entry.level shouldBe Log.Level.WARN
        entry.tag shouldBe "Media3"
        entry.message shouldContain "IllegalStateException: Source error -> IOException: Connection reset"
        entry.message shouldContain "X-Plex-Token=<redacted>"
        entry.message shouldNotContain "secret999"
        entry.format(TimeZone.UTC) shouldContain "18:52:17 W/Media3: ExoPlayer error"
    }

    @Test
    fun `seed prepends prior session entries ahead of startup entries`() {
        Log.i("Tune") { "current session line" }
        val earlier = Instant.parse("2026-12-07T18:00:00Z")
        Log.seed(
            listOf(
                LogEntry(0L, earlier, Log.Level.WARN, "Media3", "prior error http://plex/p?X-Plex-Token=tok123"),
            ),
        )

        val entries = Log.recentEntries()
        entries shouldHaveSize 2
        entries[0].tag shouldBe "Media3"
        entries[0].message shouldNotContain "tok123"
        entries[0].message shouldContain "<redacted>"
        entries[1].tag shouldBe "Tune"
        (entries[1].id > entries[0].id) shouldBe true
    }

    @Test
    fun `filterLogs filters by category, severity, and search query newest first`() {
        val t1 = Instant.parse("2026-12-07T18:50:00Z")
        val t2 = Instant.parse("2026-12-07T18:51:00Z")
        val t3 = Instant.parse("2026-12-07T18:52:00Z")
        val t4 = Instant.parse("2026-12-07T18:53:00Z")
        val entries = listOf(
            LogEntry(1L, t1, Log.Level.INFO, "Plex", "direct play Movie A"),
            LogEntry(2L, t2, Log.Level.WARN, "Media3", "ExoPlayer error ERROR_CODE_IO_BAD_HTTP_STATUS HTTP 404"),
            LogEntry(3L, t3, Log.Level.INFO, "DriveSync", "synced revision 12"),
            LogEntry(4L, t4, Log.Level.ERROR, "Household", "coordinator timeout"),
        )

        filterLogs(entries, LogFilter.ALL).map { it.id } shouldBe listOf(4L, 3L, 2L, 1L)
        filterLogs(entries, LogFilter.ERRORS).map { it.id } shouldBe listOf(4L, 2L)
        filterLogs(entries, LogFilter.PLAYBACK).map { it.id } shouldBe listOf(2L, 1L)
        filterLogs(entries, LogFilter.SYNC).map { it.id } shouldBe listOf(4L, 3L)
        filterLogs(entries, LogFilter.ALL, query = "404").map { it.id } shouldBe listOf(2L)
        filterLogs(entries, LogFilter.PLAYBACK, query = "media3").map { it.id } shouldBe listOf(2L)
        filterLogs(entries, LogFilter.SYNC, query = "404").shouldBeEmpty()
    }

    @Test
    fun `DiagnosticsReport plain text and json escape special characters and redact tokens`() {
        val entry = LogEntry(
            id = 7L,
            timestamp = fixedInstant,
            level = Log.Level.WARN,
            tag = "Media3",
            message = "line \"quoted\" with\nnewline and http://jf/v?api_key=leak42",
        )
        val report = DiagnosticsReport(
            summary = listOf("device Living Room", "url http://jf?ApiKey=secret1"),
            entries = listOf(entry),
            generatedAt = fixedInstant,
        )

        val text = report.toPlainText(TimeZone.UTC)
        text shouldContain "device Living Room"
        text shouldContain "2026-12-07T18:52:17Z W/Media3:"
        text shouldNotContain "secret1"
        text shouldNotContain "leak42"

        val json = report.toJson(TimeZone.UTC)
        json shouldContain "\"generatedAt\":\"2026-12-07T18:52:17Z\""
        json shouldContain "\"category\":\"playback\""
        json shouldContain "\\\"quoted\\\""
        json shouldContain "\\n"
        json shouldNotContain "secret1"
        json shouldNotContain "leak42"
    }

    @Test
    fun `DiagnosticsHtml escapes device name and wires session token paths`() {
        val html = DiagnosticsHtml.render("abc12345", "TV <Living> & \"Den\"")
        html shouldContain "TV &lt;Living&gt; &amp; &quot;Den&quot;"
        html shouldNotContain "<Living>"
        html shouldContain "/abc12345/clickarr-diagnostics.txt"
        html shouldContain "const BASE = \"/abc12345\";"
    }
}
