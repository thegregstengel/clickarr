package net.clickarr.core.common

import java.io.File
import kotlinx.datetime.Instant

/**
 * Bounded, redacted rolling log file on local storage so diagnostics survive app restarts and crashes.
 * Pure JVM so it can be unit-tested without Android. Callers should invoke [load] and [append] off the UI thread.
 */
class RollingLogFile(
    private val file: File,
    private val maxEntries: Int = Log.HISTORY,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val lock = Any()

    /** Reads valid persisted entries in chronological order, skipping corrupt lines. */
    fun load(): List<LogEntry> = synchronized(lock) {
        if (!file.exists()) return emptyList()
        runCatching {
            file.readLines(Charsets.UTF_8)
                .mapNotNull(::parseLine)
                .takeLast(maxEntries)
        }.getOrDefault(emptyList())
    }

    /** Appends one redacted entry and compacts the file when it grows past [maxBytes]. */
    fun append(entry: LogEntry) = synchronized(lock) {
        runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            file.appendText(serialize(entry) + "\n", Charsets.UTF_8)
            if (file.length() > maxBytes) compactLocked()
        }
    }

    /** Deletes the persisted log file. */
    fun clear() = synchronized(lock) {
        runCatching { file.delete() }
        Unit
    }

    private fun compactLocked() {
        val lines = file.readLines(Charsets.UTF_8).takeLast(maxEntries)
        // Enforce the byte ceiling as well as the entry ceiling so long lines cannot trigger compaction on every append.
        var totalBytes = 0L
        val keptReversed = ArrayList<String>(lines.size)
        for (i in lines.lastIndex downTo 0) {
            val line = lines[i]
            val lineBytes = line.toByteArray(Charsets.UTF_8).size.toLong() + 1L
            if (keptReversed.isNotEmpty() && totalBytes + lineBytes > maxBytes) break
            keptReversed += line
            totalBytes += lineBytes
        }
        val kept = keptReversed.asReversed()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(kept.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(kept.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun serialize(entry: LogEntry): String {
        val safeTag = entry.tag.replace(SEP, ' ').replace('\n', ' ').replace('\r', ' ')
        val safeMsg = escapeMessage(Redact.apply(entry.message))
        return "${entry.timestamp.toEpochMilliseconds()}$SEP${entry.level.name}$SEP$safeTag$SEP$safeMsg"
    }

    private fun parseLine(line: String): LogEntry? {
        val parts = line.split(SEP, limit = FIELD_COUNT)
        if (parts.size != FIELD_COUNT) return null
        val epochMs = parts[0].toLongOrNull()
        val level = Log.Level.entries.firstOrNull { it.name == parts[1] }
        if (epochMs == null || level == null) return null
        val message = Redact.apply(unescapeMessage(parts[3]))
        return LogEntry(0L, Instant.fromEpochMilliseconds(epochMs), level, parts[2], message)
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 256L * 1024L
        private const val SEP = '\t'
        private const val FIELD_COUNT = 4

        internal fun escapeMessage(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t")

        internal fun unescapeMessage(encoded: String): String = buildString(encoded.length) {
            var i = 0
            while (i < encoded.length) {
                val ch = encoded[i]
                if (ch == '\\' && i + 1 < encoded.length) {
                    val next = encoded[i + 1]
                    append(
                        when (next) {
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            '\\' -> '\\'
                            else -> next
                        },
                    )
                    i += 2
                } else {
                    append(ch)
                    i++
                }
            }
        }
    }
}
