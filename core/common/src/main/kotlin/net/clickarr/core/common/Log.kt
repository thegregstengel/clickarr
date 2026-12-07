package net.clickarr.core.common

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** One redacted log record kept in memory and persisted to the rolling diagnostics log. */
data class LogEntry(
    val id: Long,
    val timestamp: Instant,
    val level: Log.Level,
    val tag: String,
    val message: String,
) {
    /** Compact local-time line for on-screen display ("13:45:02 W/Media3: ..."). */
    fun format(zone: TimeZone = AppTime.zone): String = "${formatClock(timestamp, zone)} ${level.name.first()}/$tag: $message"

    /** Full UTC ISO-8601 timestamp line for bug reports and downloads. */
    fun formatIso(): String = "$timestamp ${level.name.first()}/$tag: $message"

    companion object {
        fun formatClock(instant: Instant, zone: TimeZone): String {
            val local = instant.toLocalDateTime(zone)
            return "%02d:%02d:%02d".format(local.hour, local.minute, local.second)
        }
    }
}

/**
 * Tiny logging facade so pure-Kotlin modules can log without an Android dependency.
 * The app installs an Android-backed [Sink] at startup; tests get the default no-op or a capturing sink.
 * Every message passes through [Redact] before reaching a sink or history buffer.
 */
object Log {
    enum class Level { VERBOSE, DEBUG, INFO, WARN, ERROR }

    fun interface Sink {
        fun log(level: Level, tag: String, message: String, throwable: Throwable?)
    }

    @Volatile
    var sink: Sink = Sink { _, _, _, _ -> }

    @Volatile
    var minLevel: Level = Level.DEBUG

    @Volatile
    var clock: Clock = Clock.System

    /** Optional hook invoked after each entry is recorded (for rolling file persistence). */
    @Volatile
    var entryListener: ((LogEntry) -> Unit)? = null

    const val HISTORY = 1_000
    private val history = ArrayDeque<LogEntry>(HISTORY)
    private var nextId = 1L

    /** The most recent structured entries, oldest first, already redacted. */
    fun recentEntries(): List<LogEntry> = synchronized(history) { history.toList() }

    /** The most recent formatted lines, oldest first, already redacted. */
    fun recent(): List<String> = recentEntries().map { it.format() }

    /**
     * Prepends persisted entries from a previous session ahead of any entries emitted since startup.
     * Reassigns monotonic IDs and trims to [HISTORY].
     */
    fun seed(entries: List<LogEntry>) {
        if (entries.isEmpty()) return
        synchronized(history) {
            val existing = history.toList()
            val combined = (entries + existing).takeLast(HISTORY)
            history.clear()
            combined.forEach { e ->
                history.addLast(e.copy(id = nextId++, message = Redact.apply(e.message)))
            }
        }
    }

    /** Clears the in-memory ring buffer. Used by tests. */
    fun clearHistory() = synchronized(history) { history.clear() }

    fun v(tag: String, message: () -> String) = emit(Level.VERBOSE, tag, null, message)
    fun d(tag: String, message: () -> String) = emit(Level.DEBUG, tag, null, message)
    fun i(tag: String, message: () -> String) = emit(Level.INFO, tag, null, message)
    fun w(tag: String, throwable: Throwable? = null, message: () -> String) = emit(Level.WARN, tag, throwable, message)
    fun e(tag: String, throwable: Throwable? = null, message: () -> String) = emit(Level.ERROR, tag, throwable, message)

    private inline fun emit(level: Level, tag: String, throwable: Throwable?, message: () -> String) {
        if (level.ordinal < minLevel.ordinal) return
        val text = Redact.apply(message())
        val cause = throwable?.let(::formatThrowable).orEmpty()
        val entry = synchronized(history) {
            if (history.size >= HISTORY) history.removeFirst()
            val created = LogEntry(
                id = nextId++,
                timestamp = clock.now(),
                level = level,
                tag = tag,
                message = "$text$cause",
            )
            history.addLast(created)
            created
        }
        entryListener?.invoke(entry)
        sink.log(level, tag, text, throwable)
    }

    private fun formatThrowable(throwable: Throwable): String {
        val outer = "${throwable::class.simpleName}: ${Redact.apply(throwable.message.orEmpty())}"
        var root: Throwable = throwable
        var depth = 0
        while (root.cause != null && root.cause !== root && depth < MAX_CAUSE_DEPTH) {
            root = root.cause!!
            depth++
        }
        if (root === throwable) return " ($outer)"
        val inner = "${root::class.simpleName}: ${Redact.apply(root.message.orEmpty())}"
        return " ($outer -> $inner)"
    }

    private const val MAX_CAUSE_DEPTH = 10
}
