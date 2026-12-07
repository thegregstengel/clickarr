package net.clickarr.core.common

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone

/** Quick log filters shared by the TV Diagnostics screen and the LAN browser viewer. */
enum class LogFilter(val label: String) {
    ALL("All"),
    ERRORS("Warnings & errors"),
    PLAYBACK("Playback"),
    SYNC("Sync"),
    ;

    fun matches(entry: LogEntry): Boolean = when (this) {
        ALL -> true
        ERRORS -> entry.level.ordinal >= Log.Level.WARN.ordinal
        PLAYBACK -> entry.tag in PLAYBACK_TAGS
        SYNC -> entry.tag in SYNC_TAGS
    }

    companion object {
        private val PLAYBACK_TAGS = setOf(
            "Media3",
            "Tune",
            "Plex",
            "PlexHttp",
            "Jellyfin",
            "JellyfinHttp",
            "Streams",
            "FrameRate",
            "Watch",
            "DeviceProfile",
        )
        private val SYNC_TAGS = setOf(
            "Household",
            "Coordinator",
            "HouseholdClient",
            "Discovery",
            "HouseholdPane",
            "DriveSync",
            "Drive",
            "GoogleAuth",
            "TimeSync",
            "Refresh",
        )
    }
}

/** Filters log entries by preset category and case-insensitive substring query. */
fun filterLogs(
    entries: List<LogEntry>,
    filter: LogFilter = LogFilter.ALL,
    query: String = "",
    newestFirst: Boolean = true,
): List<LogEntry> {
    val needle = query.trim()
    val matched = entries.filter { entry ->
        filter.matches(entry) && (needle.isEmpty() || entryMatchesQuery(entry, needle))
    }
    return if (newestFirst) matched.asReversed() else matched
}

private fun entryMatchesQuery(entry: LogEntry, needle: String): Boolean =
    entry.message.contains(needle, ignoreCase = true) ||
        entry.tag.contains(needle, ignoreCase = true) ||
        entry.level.name.contains(needle, ignoreCase = true)

/** Snapshot of system diagnostics and redacted logs for display, download, or LAN serving. */
data class DiagnosticsReport(
    val summary: List<String>,
    val entries: List<LogEntry>,
    val generatedAt: Instant,
) {
    /** Plain-text bug report suitable for copying into an issue or downloading as a file. */
    fun toPlainText(zone: TimeZone = AppTime.zone): String = buildString {
        summary.forEach { appendLine(Redact.apply(it)) }
        appendLine()
        appendLine("=== Log (${entries.size} entries, oldest first) ===")
        entries.forEach { entry ->
            appendLine("${Redact.apply(entry.formatIso())} [${LogEntry.formatClock(entry.timestamp, zone)}]")
        }
    }

    /** JSON payload consumed by the temporary LAN browser viewer. */
    fun toJson(zone: TimeZone = AppTime.zone): String = buildString {
        append('{')
        append("\"generatedAt\":").append(jsonString(generatedAt.toString())).append(',')
        append("\"summary\":[")
        summary.forEachIndexed { i, line ->
            if (i > 0) append(',')
            append(jsonString(Redact.apply(line)))
        }
        append("],\"entries\":[")
        entries.forEachIndexed { i, entry ->
            if (i > 0) append(',')
            append('{')
            append("\"id\":").append(entry.id).append(',')
            append("\"iso\":").append(jsonString(entry.timestamp.toString())).append(',')
            append("\"time\":").append(jsonString(LogEntry.formatClock(entry.timestamp, zone))).append(',')
            append("\"level\":").append(jsonString(entry.level.name)).append(',')
            append("\"tag\":").append(jsonString(entry.tag)).append(',')
            append("\"message\":").append(jsonString(Redact.apply(entry.message))).append(',')
            append("\"category\":").append(jsonString(categoryOf(entry)))
            append('}')
        }
        append("]}")
    }
}

private fun categoryOf(entry: LogEntry): String = when {
    LogFilter.PLAYBACK.matches(entry) -> "playback"
    LogFilter.SYNC.matches(entry) -> "sync"
    else -> "other"
}

internal fun jsonString(raw: String): String = buildString(raw.length + 2) {
    append('"')
    for (ch in raw) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < JSON_CONTROL_LIMIT) {
                append("\\u%04x".format(ch.code))
            } else {
                append(ch)
            }
        }
    }
    append('"')
}

private const val JSON_CONTROL_LIMIT = 0x20
