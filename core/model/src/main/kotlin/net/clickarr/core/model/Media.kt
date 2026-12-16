package net.clickarr.core.model

import kotlin.time.Duration
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** The media servers Clickarr connects to (ADR 0022); a TV uses one at a time. */
@Serializable
enum class ProviderKind(val label: String) { PLEX("Plex"), JELLYFIN("Jellyfin") }

@Serializable
data class ServerInfo(
    val providerId: ProviderId,
    val kind: ProviderKind,
    /** Stable across URL changes: Plex's machineIdentifier, Jellyfin's server Id. */
    val serverIdentity: String,
    val name: String,
    val baseUrl: String,
    val version: String? = null,
)

@Serializable
enum class LibraryKind { MOVIES, SHOWS, MUSIC_VIDEOS, HOME_VIDEOS, OTHER }

@Serializable
data class Library(val ref: MediaRef, val name: String, val kind: LibraryKind)

@Serializable
data class ArtworkRef(val provider: ProviderId, val path: String)

@Serializable
data class Artwork(
    val poster: ArtworkRef? = null,
    val thumb: ArtworkRef? = null,
    val backdrop: ArtworkRef? = null,
    /** Theme music (the server's show theme), played under the "Coming up next" promo. Audio, not an image. */
    val theme: ArtworkRef? = null,
    /** Transparent show, movie, or network clear-logo for channel bugs and title treatments. */
    val logo: ArtworkRef? = null,
)

@Serializable
data class MediaVersion(
    val id: String,
    val container: String?,
    val videoCodec: String?,
    val audioCodec: String?,
    val width: Int?,
    val height: Int?,
    val bitrateKbps: Int?,
    /** File duration as reported by the server. This is what schedules are built from. */
    val duration: Duration,
)

/** Anything that can be put in a lineup. */
sealed interface Playable {
    val ref: MediaRef
    val runtime: Duration
    val media: List<MediaVersion>
}

sealed interface MediaItem {
    val ref: MediaRef
    val title: String
    val artwork: Artwork
    val genres: List<String>
    val year: Int?
    val contentRating: String? get() = null
    val labels: List<String> get() = emptyList()
}

@Suppress("LongParameterList")
@Serializable
data class Show(
    override val ref: MediaRef,
    override val title: String,
    override val artwork: Artwork = Artwork(),
    override val genres: List<String> = emptyList(),
    override val year: Int? = null,
    val studio: String? = null,
    val network: String? = null,
    val seasonCount: Int = 0,
    val episodeCount: Int = 0,
    /** The server's synopsis, for the guide's preview card. */
    val summary: String? = null,
    override val contentRating: String? = null,
    override val labels: List<String> = emptyList(),
) : MediaItem

@Serializable
data class Season(
    override val ref: MediaRef,
    override val title: String,
    override val artwork: Artwork = Artwork(),
    override val genres: List<String> = emptyList(),
    override val year: Int? = null,
    val show: MediaRef,
    val index: Int,
) : MediaItem

@Serializable
data class Episode(
    override val ref: MediaRef,
    override val title: String,
    override val artwork: Artwork = Artwork(),
    override val genres: List<String> = emptyList(),
    override val year: Int? = null,
    val show: MediaRef,
    val showTitle: String,
    val season: MediaRef?,
    val seasonIndex: Int,
    val episodeIndex: Int,
    override val runtime: Duration,
    override val media: List<MediaVersion> = emptyList(),
    /** The server's synopsis, for the guide's preview card. */
    val summary: String? = null,
    /** Original broadcast date (Plex originallyAvailableAt, Jellyfin PremiereDate). */
    val airDate: LocalDate? = null,
) : MediaItem, Playable

@Serializable
data class Movie(
    override val ref: MediaRef,
    override val title: String,
    override val artwork: Artwork = Artwork(),
    override val genres: List<String> = emptyList(),
    override val year: Int? = null,
    val studio: String? = null,
    override val runtime: Duration,
    override val media: List<MediaVersion> = emptyList(),
    /** The server's synopsis, for the guide's preview card. */
    val summary: String? = null,
    override val contentRating: String? = null,
    /** Original theatrical or release date (Plex originallyAvailableAt, Jellyfin PremiereDate). */
    val airDate: LocalDate? = null,
    override val labels: List<String> = emptyList(),
) : MediaItem, Playable

@Serializable
enum class VideoKind { MUSIC_VIDEO, HOME_VIDEO, TRAILER, BUMPER, OTHER }

/** A standalone video clip: music video, home video, trailer, or station bumper. */
@Suppress("LongParameterList")
@Serializable
data class Video(
    override val ref: MediaRef,
    override val title: String,
    override val artwork: Artwork = Artwork(),
    override val genres: List<String> = emptyList(),
    override val year: Int? = null,
    val artist: String? = null,
    val album: String? = null,
    val kind: VideoKind = VideoKind.OTHER,
    override val runtime: Duration,
    override val media: List<MediaVersion> = emptyList(),
    val summary: String? = null,
    override val contentRating: String? = null,
    val airDate: LocalDate? = null,
    override val labels: List<String> = emptyList(),
) : MediaItem, Playable

/** [itemCount] is how many titles the server says it holds, when it says (Plex childCount, Jellyfin ChildCount). */
@Serializable
data class Collection(val ref: MediaRef, val name: String, val itemCount: Int? = null)

/** [itemCount] is how many items the server says it holds, when it says (Plex leafCount, Jellyfin ChildCount). */
@Serializable
data class Playlist(val ref: MediaRef, val name: String, val itemCount: Int? = null)
