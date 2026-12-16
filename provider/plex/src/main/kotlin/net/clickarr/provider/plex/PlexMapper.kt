package net.clickarr.provider.plex

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import net.clickarr.core.model.Artwork
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Episode
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaItem
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.MediaVersion
import net.clickarr.core.model.Movie
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProviderId
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import net.clickarr.core.model.VideoKind
import net.clickarr.provider.api.parseIsoDate

/** Plex wire types to normalized model. Pure functions; unit tested with fixtures. */
internal class PlexMapper(private val provider: ProviderId) {
    fun ref(ratingKey: String) = MediaRef(provider, NativeItemId(ratingKey))

    fun library(d: PlexDirectory) = Library(
        ref = ref(d.key),
        name = d.title,
        kind = classifyLibrary(d),
    )

    private fun classifyLibrary(d: PlexDirectory): LibraryKind = when (d.type.lowercase()) {
        "movie" -> classifyMovieSection(d)
        "show" -> LibraryKind.SHOWS
        "clip", "musicvideo" -> LibraryKind.MUSIC_VIDEOS
        "artist", "music" -> if (looksLikeMusicVideos(d)) LibraryKind.MUSIC_VIDEOS else LibraryKind.OTHER
        else -> LibraryKind.OTHER
    }

    private fun classifyMovieSection(d: PlexDirectory): LibraryKind {
        val isPersonal = d.agent?.contains("none", ignoreCase = true) == true ||
            d.scanner?.contains("Personal", ignoreCase = true) == true
        return when {
            !isPersonal -> LibraryKind.MOVIES
            looksLikeMusicVideos(d) -> LibraryKind.MUSIC_VIDEOS
            else -> LibraryKind.HOME_VIDEOS
        }
    }

    private fun looksLikeMusicVideos(d: PlexDirectory): Boolean {
        val hints = listOfNotNull(d.title, d.scanner, d.agent)
        return hints.any { h ->
            h.contains("music video", ignoreCase = true) || h.contains("musicvideo", ignoreCase = true)
        } || d.scanner?.contains("clip", ignoreCase = true) == true
    }

    fun artwork(m: PlexMetadata) = Artwork(
        poster = m.thumb?.let { ArtworkRef(provider, it) },
        thumb = m.thumb?.let { ArtworkRef(provider, it) },
        backdrop = (m.art ?: m.grandparentArt)?.let { ArtworkRef(provider, it) },
        theme = (m.theme ?: m.grandparentTheme)?.let { ArtworkRef(provider, it) },
        logo = m.images
            .firstOrNull { it.type.equals("clearLogo", ignoreCase = true) }
            ?.url
            ?.takeIf { it.isNotBlank() }
            ?.let { ArtworkRef(provider, it) },
    )

    fun show(m: PlexMetadata) = Show(
        ref = ref(m.ratingKey),
        title = m.title,
        summary = m.summary,
        artwork = artwork(m),
        genres = m.genres.map { it.tag },
        year = m.year,
        studio = m.studio,
        network = m.studio,
        seasonCount = m.childCount ?: 0,
        episodeCount = m.leafCount ?: 0,
        contentRating = m.contentRating?.trim()?.takeIf { it.isNotEmpty() },
        labels = labels(m),
    )

    fun movie(m: PlexMetadata) = Movie(
        ref = ref(m.ratingKey),
        title = m.title,
        summary = m.summary,
        artwork = artwork(m),
        genres = m.genres.map { it.tag },
        year = m.year,
        studio = m.studio,
        runtime = runtime(m),
        media = versions(m),
        contentRating = m.contentRating?.trim()?.takeIf { it.isNotEmpty() },
        airDate = parseIsoDate(m.originallyAvailableAt),
        labels = labels(m),
    )

    fun episode(m: PlexMetadata) = Episode(
        ref = ref(m.ratingKey),
        title = m.title,
        summary = m.summary,
        artwork = artwork(m),
        genres = m.genres.map { it.tag },
        year = m.year,
        show = ref(m.grandparentRatingKey ?: ""),
        showTitle = m.grandparentTitle ?: "",
        season = m.parentRatingKey?.let { ref(it) },
        seasonIndex = m.parentIndex ?: 0,
        episodeIndex = m.index ?: 0,
        runtime = runtime(m),
        media = versions(m),
        airDate = parseIsoDate(m.originallyAvailableAt),
    )

    fun video(m: PlexMetadata, defaultKind: VideoKind = VideoKind.OTHER) = Video(
        ref = ref(m.ratingKey),
        title = m.title,
        artwork = artwork(m),
        genres = m.genres.map { it.tag },
        year = m.year,
        artist = m.grandparentTitle ?: m.parentTitle,
        album = m.parentTitle?.takeIf { m.grandparentTitle != null },
        kind = videoKind(m.subtype, defaultKind),
        runtime = runtime(m),
        media = versions(m),
        summary = m.summary,
        contentRating = m.contentRating?.trim()?.takeIf { it.isNotEmpty() },
        airDate = parseIsoDate(m.originallyAvailableAt),
        labels = labels(m),
    )

    private fun labels(m: PlexMetadata): List<String> =
        m.labels.mapNotNull { it.tag.trim().takeIf(String::isNotEmpty) }

    private fun videoKind(subtype: String?, defaultKind: VideoKind): VideoKind = when (subtype?.lowercase()) {
        "trailer" -> VideoKind.TRAILER
        "musicvideo" -> VideoKind.MUSIC_VIDEO
        else -> defaultKind
    }

    fun collection(m: PlexMetadata) = Collection(ref(m.ratingKey), m.title, itemCount = m.childCount)

    fun playlist(m: PlexMetadata) = Playlist(ref(m.ratingKey), m.title, itemCount = m.leafCount)

    /** Episodes, movies, and clips become Playable; shows stay Show. Anything else is dropped. */
    fun item(m: PlexMetadata): MediaItem? = when (m.type) {
        "movie" -> movie(m)
        "episode" -> episode(m)
        "show" -> show(m)
        "clip" -> video(m)
        else -> null
    }

    /** File duration from the first available media version, falling back to metadata duration. Never zero. */
    fun runtime(m: PlexMetadata): Duration {
        val preferred = m.media.firstOrNull { it.isAvailable() } ?: m.media.firstOrNull()
        val ms = preferred?.duration ?: m.duration ?: 0L
        return ms.coerceAtLeast(0L).milliseconds
    }

    private fun versions(m: PlexMetadata): List<MediaVersion> {
        val active = m.media.filter { it.isAvailable() }.ifEmpty { m.media }
        return active.map { v ->
            MediaVersion(
                id = v.id?.toString() ?: "",
                container = v.container,
                videoCodec = v.videoCodec,
                audioCodec = v.audioCodec,
                width = v.width,
                height = v.height,
                bitrateKbps = v.bitrate,
                duration = (v.duration ?: m.duration ?: 0L).milliseconds,
            )
        }
    }
}
