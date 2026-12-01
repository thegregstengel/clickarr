package net.clickarr.provider.plex

import net.clickarr.provider.api.SubtitleOption

/** Which of an item's subtitle tracks to show, and how the player can read the ones that are separate files. */
internal object PlexSubtitles {
    private const val SUBTITLE = 3

    fun of(part: PlexPart?): List<PlexStream> = part?.streams.orEmpty().filter { it.streamType == SUBTITLE }

    /**
     * The track to show when captions are on: an explicit [streamId] when picked in-player, else a full
     * (non-forced) track already chosen in Plex for the viewer's language, else full subtitles in the viewer's
     * language, else any full track Plex selected, else forced in that language, else any full track, else first.
     *
     * Never let a Plex-selected forced track (common on movies with brief foreign dialogue) shadow a full track.
     */
    fun choose(streams: List<PlexStream>, language: String?, streamId: String? = null): PlexStream? {
        if (streamId != null) {
            streams.firstOrNull { it.id.toString() == streamId }?.let { return it }
        }
        val inLanguage = streams.filter { language != null && it.languageCode.equals(language, ignoreCase = true) }
        return inLanguage.firstOrNull { it.selected && !it.forced }
            ?: inLanguage.firstOrNull { !it.forced }
            ?: streams.firstOrNull { it.selected && !it.forced }
            ?: inLanguage.firstOrNull()
            ?: streams.firstOrNull { !it.forced }
            ?: streams.firstOrNull()
    }

    /** Subtitle choices for the in-player Audio & video panel, preserving container order for embedded tracks. */
    fun options(part: PlexPart?): List<SubtitleOption> {
        var embeddedOrdinal = 0
        return of(part).map { s ->
            val external = s.key != null
            val embeddedIndex = if (external) null else embeddedOrdinal++
            SubtitleOption(
                id = s.id.toString(),
                label = label(s),
                language = s.languageCode,
                forced = s.forced,
                external = external,
                embeddedIndex = embeddedIndex,
            )
        }
    }

    /** True when [stream] is an external non-text subtitle (e.g. external PGS/VOBSUB) that must be burned in. */
    fun requiresBurnIn(stream: PlexStream): Boolean = stream.key != null && mimeType(stream.codec) == null

    /** MIME type for a text subtitle file the player can parse, or null for image formats it cannot load as a file. */
    fun mimeType(codec: String?): String? = when (codec?.lowercase()) {
        "srt", "subrip" -> "application/x-subrip"
        "ass", "ssa" -> "text/x-ssa"
        "vtt", "webvtt" -> "text/vtt"
        "ttml" -> "application/ttml+xml"
        else -> null
    }

    private fun label(s: PlexStream): String {
        val base = s.displayTitle?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(s.languageCode, s.codec?.uppercase()).joinToString(" · ").ifBlank { "Subtitle ${s.id}" }
        val extras = buildList {
            if (s.forced && !base.contains("forced", ignoreCase = true)) add("Forced")
            if (s.key != null && !base.contains("external", ignoreCase = true)) add("External")
        }
        return if (extras.isEmpty()) base else "$base (${extras.joinToString(", ")})"
    }
}
