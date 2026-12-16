package net.clickarr.provider.api

import kotlin.time.Duration
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Library
import net.clickarr.core.model.MediaItem
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.Playable
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.ProviderKind
import net.clickarr.core.model.ServerInfo
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video

/**
 * One connected media server, speaking only normalized types. Nothing outside provider:* may
 * see a Plex wire object. See ADR 0007 and proposal section 5.
 *
 * Implementations are safe to call from any thread; all calls are suspending and may do I/O.
 */
interface MediaProvider {
    val id: ProviderId
    val kind: ProviderKind
    val server: ServerInfo

    /** Cheap liveness and version check. Used at startup and by the household UI. */
    suspend fun ping(): Outcome<ServerInfo>

    suspend fun libraries(): Outcome<List<Library>>

    suspend fun shows(library: MediaRef, page: Page = Page.first()): Outcome<PageOf<Show>>

    suspend fun movies(library: MediaRef, page: Page = Page.first()): Outcome<PageOf<Movie>>

    /** Standalone videos (music videos, home videos) in a video library. */
    suspend fun videos(library: MediaRef, page: Page = Page.first()): Outcome<PageOf<Video>> =
        Outcome.Success(PageOf(emptyList(), page, 0))

    /** Every episode of a show across all seasons, in aired order. */
    suspend fun episodes(show: MediaRef): Outcome<List<net.clickarr.core.model.Episode>>

    /** Local trailers associated with a movie or show. */
    suspend fun trailers(item: MediaRef): Outcome<List<Video>> = Outcome.Success(emptyList())

    suspend fun collections(library: MediaRef): Outcome<List<Collection>>

    suspend fun playlists(): Outcome<List<Playlist>>

    /** Batch lookup for cache refresh. Missing items are omitted, not errors. */
    suspend fun items(refs: List<MediaRef>): Outcome<List<MediaItem>>

    /**
     * Expand a programming source into concrete playables with durations, in the provider's natural
     * order (aired order for shows, release order for movies, list order for playlists and explicit picks).
     * This is the only input the scheduler ever sees from a provider (through a LineupSnapshot).
     */
    suspend fun resolve(source: ProgrammingSource): Outcome<List<Playable>>

    /**
     * Decide how this device should play this item right now. Direct play is preferred. With [captions], the
     * source carries the item's subtitles (as tracks the player can switch, or burned into a transcode).
     * [choice] picks a server version and/or audio track for this programme only.
     */
    suspend fun playbackSource(
        item: MediaRef,
        profile: DeviceProfile,
        startAt: Duration,
        captions: CaptionRequest? = null,
        choice: PlaybackChoice? = null,
    ): Outcome<PlaybackSource>

    /**
     * Video versions and audio tracks the in-player Audio & video panel can offer for [item].
     * When [mediaId] is set, audio tracks reflect that server version rather than the first.
     * Empty lists mean the server only has one implicit choice (or none known yet).
     */
    suspend fun playbackOptions(item: MediaRef, mediaId: String? = null): Outcome<PlaybackOptions> =
        Outcome.Success(PlaybackOptions())

    /** Tell the server a playback session is over so it can release transcoder resources. */
    suspend fun endPlayback(source: PlaybackSource): Outcome<Unit>

    fun artworkUrl(ref: ArtworkRef, size: ArtworkSize): String

    /** A playable URL for an audio asset such as a show's theme music, or null when the provider has none. */
    fun themeUrl(ref: ArtworkRef): String? = null

    /** Optional. Providers that cannot report progress return success without doing anything. */
    suspend fun reportProgress(item: MediaRef, position: Duration, state: PlaybackState): Outcome<Unit>

    /** Mark the item watched on the server, as if played to the end. Optional, like [reportProgress]. */
    suspend fun markPlayed(item: MediaRef): Outcome<Unit>
}

data class Page(val offset: Int, val size: Int) {
    companion object {
        const val DEFAULT_SIZE = 200
        fun first(size: Int = DEFAULT_SIZE) = Page(0, size)
    }

    fun next() = Page(offset + size, size)
}

data class PageOf<T>(val items: List<T>, val page: Page, val total: Int) {
    val hasMore: Boolean get() = page.offset + items.size < total
}

enum class ArtworkSize(val width: Int, val height: Int) {
    THUMB(320, 180),
    POSTER(300, 450),
    BACKDROP(1920, 1080),
    LOGO(400, 150),
}

enum class PlaybackState { PLAYING, PAUSED, STOPPED }

/** What this device can decode. Built once at startup; never synchronized. Proposal section 10.5. */
data class DeviceProfile(
    val maxWidth: Int,
    val maxHeight: Int,
    val videoCodecs: Set<String>,
    val audioCodecs: Set<String>,
    val containers: Set<String>,
    val maxBitrateKbps: Int? = null,
    val supportsHevc: Boolean = false,
    val supportsHdr10: Boolean = false,
    val supportsDolbyVision: Boolean = false,
) {
    companion object {
        /** A conservative profile most Android TV and Fire TV devices satisfy. Used until the real one is probed. */
        val Conservative = DeviceProfile(
            maxWidth = 1920,
            maxHeight = 1080,
            videoCodecs = setOf("h264"),
            audioCodecs = setOf("aac", "mp3", "ac3", "eac3"),
            containers = setOf("mp4", "mkv"),
            maxBitrateKbps = 20_000,
        )
    }
}

/**
 * Captions are wanted; [language] is the viewer's preferred ISO 639-2 code ("eng"), or null for any.
 * When [streamId] is set, that specific subtitle stream is requested instead of automatic language choice;
 * [embeddedIndex] identifies an embedded container track's 0-based subtitle ordinal for direct play.
 */
data class CaptionRequest(
    val language: String?,
    val streamId: String? = null,
    val embeddedIndex: Int? = null,
)

/**
 * In-player stream pick for the current programme. Null [mediaId]/[audioId] mean Auto: the provider's usual
 * first version, and audio from [preferredAudioLanguage] or the server default.
 */
data class PlaybackChoice(
    val mediaId: String? = null,
    val audioId: String? = null,
    val preferredAudioLanguage: String? = null,
)

/** One server version / media source the viewer can pick. */
data class VideoOption(val id: String, val label: String, val duration: Duration? = null)

/** One audio track on the chosen (or default) version. */
data class AudioOption(val id: String, val label: String, val language: String? = null)

/** One subtitle track on the chosen (or default) version. */
data class SubtitleOption(
    val id: String,
    val label: String,
    val language: String? = null,
    val forced: Boolean = false,
    val external: Boolean = false,
    /** 0-based index among embedded subtitle streams in the container, or null for external files. */
    val embeddedIndex: Int? = null,
)

data class PlaybackOptions(
    val videos: List<VideoOption> = emptyList(),
    val audios: List<AudioOption> = emptyList(),
    val subtitles: List<SubtitleOption> = emptyList(),
)

/** A subtitle file the player can load alongside the video. */
data class Subtitle(
    val url: String,
    val mimeType: String,
    val language: String?,
    val label: String?,
    val id: String? = null,
    val forced: Boolean = false,
)

/** How the media server is delivering the current stream to the player. */
enum class StreamDelivery(val label: String) {
    DIRECT_PLAY("Direct Play"),
    REMUX("Remux"),
    TRANSCODE("Transcode"),
}

sealed interface PlaybackSource {
    val url: String
    val headers: Map<String, String>

    /** The offset the player must still seek to. Zero when the server applied it (transcodes). */
    val startAt: Duration

    val delivery: StreamDelivery

    data class DirectPlay(
        override val url: String,
        override val headers: Map<String, String>,
        override val startAt: Duration,
        val mimeType: String?,
        /** Subtitle files that sit beside the video; subtitles inside the container are found by the player. */
        val subtitles: List<Subtitle> = emptyList(),
    ) : PlaybackSource {
        override val delivery: StreamDelivery get() = StreamDelivery.DIRECT_PLAY
    }

    data class Hls(
        override val url: String,
        override val headers: Map<String, String>,
        override val startAt: Duration,
        /** Provider-specific session handle, passed back to [MediaProvider.endPlayback]. */
        val sessionId: String,
        override val delivery: StreamDelivery = StreamDelivery.TRANSCODE,
    ) : PlaybackSource
}
