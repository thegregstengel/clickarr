package net.clickarr.provider.plex

import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Log
import net.clickarr.core.common.Outcome
import net.clickarr.core.common.flatMap
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Episode
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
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
import net.clickarr.core.model.VideoKind
import net.clickarr.provider.api.ArtworkSize
import net.clickarr.provider.api.AudioOption
import net.clickarr.provider.api.CaptionRequest
import net.clickarr.provider.api.ClientIdentity
import net.clickarr.provider.api.DeviceProfile
import net.clickarr.provider.api.MediaProvider
import net.clickarr.provider.api.Page
import net.clickarr.provider.api.PageOf
import net.clickarr.provider.api.PlaybackChoice
import net.clickarr.provider.api.PlaybackOptions
import net.clickarr.provider.api.PlaybackSource
import net.clickarr.provider.api.PlaybackState
import net.clickarr.provider.api.Subtitle
import net.clickarr.provider.api.VideoOption
import net.clickarr.provider.api.allPages
import net.clickarr.provider.api.applyExclusionCollections
import net.clickarr.provider.api.collectAll
import net.clickarr.provider.api.collectAllConcurrent
import net.clickarr.provider.api.matches
import net.clickarr.provider.api.mimeFor
import okhttp3.OkHttpClient

/**
 * Plex Media Server as a [MediaProvider]. One instance per connected server.
 * Endpoints are listed in proposal section 6.2; fixtures in src/test/resources mirror each one.
 */
class PlexProvider(
    override val id: ProviderId,
    override val server: ServerInfo,
    private val token: String,
    private val identity: ClientIdentity,
    client: OkHttpClient,
) : MediaProvider {
    override val kind = ProviderKind.PLEX
    private val http = PlexHttp(client, identity) { token }
    private val map = PlexMapper(id)
    private val libraryKinds = ConcurrentHashMap<MediaRef, LibraryKind>()
    private val base get() = server.baseUrl

    private fun url(path: String, vararg query: Pair<String, String?>) = PlexHttp.url(base, path, *query)

    override suspend fun ping(): Outcome<ServerInfo> =
        http.get(url("/"), PlexResponse.serializer()).map { r ->
            server.copy(
                serverIdentity = r.container.machineIdentifier ?: server.serverIdentity,
                name = r.container.friendlyName ?: server.name,
                version = r.container.version,
            )
        }

    override suspend fun libraries(): Outcome<List<Library>> =
        http.get(url("/library/sections"), PlexResponse.serializer()).map { r ->
            r.container.directories.map(map::library).onEach { libraryKinds[it.ref] = it.kind }
        }

    override suspend fun shows(library: MediaRef, page: Page): Outcome<PageOf<Show>> =
        http.pageOf(url("/library/sections/${library.id.value}/all", "type" to "2"), page, map::show)

    override suspend fun movies(library: MediaRef, page: Page): Outcome<PageOf<Movie>> =
        http.pageOf(url("/library/sections/${library.id.value}/all", "type" to "1"), page, map::movie)

    override suspend fun videos(library: MediaRef, page: Page): Outcome<PageOf<Video>> {
        val defaultKind = when (libraryKinds[library]) {
            LibraryKind.MUSIC_VIDEOS -> VideoKind.MUSIC_VIDEO
            LibraryKind.HOME_VIDEOS -> VideoKind.HOME_VIDEO
            else -> null
        }
        return http.pageOf(url("/library/sections/${library.id.value}/all"), page) { m ->
            map.video(m, defaultKind ?: inferPlexVideoKind(m))
        }
    }

    override suspend fun episodes(show: MediaRef): Outcome<List<Episode>> =
        http.get(url("/library/metadata/${show.id.value}/allLeaves"), PlexResponse.serializer()).map { r ->
            r.container.metadata.filter { it.type == "episode" }.map(map::episode)
                .sortedWith(compareBy({ it.seasonIndex }, { it.episodeIndex }))
        }

    override suspend fun trailers(item: MediaRef): Outcome<List<Video>> =
        http.get(url("/library/metadata/${item.id.value}/extras"), PlexResponse.serializer()).map { r ->
            r.container.metadata
                .filter { isPlexTrailer(it, map) }
                .map { map.video(it, VideoKind.TRAILER) }
        }

    override suspend fun collections(library: MediaRef): Outcome<List<Collection>> =
        http.get(url("/library/sections/${library.id.value}/collections"), PlexResponse.serializer())
            .map { r -> r.container.metadata.map(map::collection) }

    override suspend fun playlists(): Outcome<List<Playlist>> =
        http.get(url("/playlists", "playlistType" to "video"), PlexResponse.serializer())
            .map { r -> r.container.metadata.map(map::playlist) }

    override suspend fun items(refs: List<MediaRef>): Outcome<List<MediaItem>> {
        if (refs.isEmpty()) return Outcome.Success(emptyList())
        val chunks = refs.map { it.id.value }.distinct().chunked(IDS_PER_REQUEST)
        return collectAll(chunks) { chunk ->
            val keys = chunk.joinToString(",")
            http.get(url("/library/metadata/$keys"), PlexResponse.serializer()).map { r ->
                r.container.metadata.mapNotNull(map::item)
            }
        }.map { found ->
            val byKey = found.associateBy { it.ref }
            refs.mapNotNull { byKey[it] }
        }
    }

    override suspend fun resolve(source: ProgrammingSource): Outcome<List<Playable>> = when (source) {
        is ProgrammingSource.Shows -> collectAllConcurrent(source.shows) { episodes(it) }
        is ProgrammingSource.Library -> resolvePlexLibrary(this, source)
        is ProgrammingSource.Collection ->
            plexPlayablesFrom(http, map, url("/library/collections/${source.ref.id.value}/children"), ::episodes)
        is ProgrammingSource.Playlist ->
            plexPlayablesFrom(http, map, url("/playlists/${source.ref.id.value}/items"), ::episodes)
        is ProgrammingSource.Explicit -> items(source.items).map { list -> list.filterIsInstance<Playable>() }
        is ProgrammingSource.Union -> collectAll(source.sources) { resolve(it) }.map { it.distinctBy { p -> p.ref } }
        is ProgrammingSource.RecentlyAdded -> resolveRecentlyAdded(http, map, base, source)
    }

    override suspend fun playbackSource(
        item: MediaRef,
        profile: DeviceProfile,
        startAt: Duration,
        captions: CaptionRequest?,
        choice: PlaybackChoice?,
    ): Outcome<PlaybackSource> =
        http.get(url("/library/metadata/${item.id.value}", "checkFiles" to "1"), PlexResponse.serializer()).flatMap { r ->
            val m = r.container.metadata.firstOrNull()
                ?: return@flatMap Outcome.Failure(ClickarrError.NotFound("No item ${item.id.value}"))
            val mediaIndex = plexMediaIndex(m.media, choice?.mediaId)
            val media = m.media.getOrNull(mediaIndex)
            val part = media?.parts?.firstOrNull()
            if (part != null && !part.isAvailable()) {
                return@flatMap Outcome.Failure(
                    ClickarrError.NotFound("${m.title} is unavailable on your Plex server."),
                )
            }
            val subtitles = PlexSubtitles.of(part)
            val audioId = plexAudioStreamId(part, choice)
            val chosenSub = captions?.let { PlexSubtitles.choose(subtitles, it.language, it.streamId) }
            val forceBurn = captions?.streamId != null && chosenSub != null && PlexSubtitles.requiresBurnIn(chosenSub)
            val canDirect = media != null && part?.key != null && profile.canDirectPlay(media)
            val tracks = subtitles.joinToString { "${it.codec}/${it.languageCode}${if (it.key != null) "/file" else ""}" }
            if (canDirect && !forceBurn) {
                val directMedia = checkNotNull(media)
                val partKey = checkNotNull(part?.key)
                Log.i(TAG) {
                    "direct play ${m.title}: ${directMedia.container}/${directMedia.videoCodec}/${directMedia.audioCodec}, " +
                        "mediaIndex=$mediaIndex audio=$audioId, subtitles [$tracks]"
                }
                Outcome.Success(
                    PlaybackSource.DirectPlay(
                        url = url(partKey, "X-Plex-Token" to token).toString(),
                        headers = emptyMap(),
                        startAt = startAt,
                        mimeType = mimeFor(directMedia.container),
                        subtitles = plexSidecars(subtitles) { key -> url(key, "X-Plex-Token" to token).toString() },
                    ),
                )
            } else {
                Outcome.Success(
                    plexTranscodeSource(
                        PlexTranscodeInput(
                            http, base, token, identity, m, media, part, mediaIndex,
                            profile, startAt, audioId, subtitles, chosenSub, captions != null, tracks,
                        ),
                    ),
                )
            }
        }

    override suspend fun playbackOptions(item: MediaRef, mediaId: String?): Outcome<PlaybackOptions> =
        http.get(url("/library/metadata/${item.id.value}", "checkFiles" to "1"), PlexResponse.serializer()).map { r ->
            val m = r.container.metadata.firstOrNull() ?: return@map PlaybackOptions()
            val videos = m.media.mapIndexed { i, media ->
                val baseLabel = plexVideoLabel(media)
                VideoOption(
                    id = media.id?.toString() ?: i.toString(),
                    label = if (media.isAvailable()) baseLabel else "$baseLabel (Unavailable)",
                    duration = media.duration?.milliseconds,
                )
            }
            val part = m.media.getOrNull(plexMediaIndex(m.media, mediaId))?.parts?.firstOrNull()
            val audios = part?.streams.orEmpty().filter { it.streamType == AUDIO_STREAM }.map { s ->
                AudioOption(
                    id = s.id.toString(),
                    label = s.displayTitle ?: listOfNotNull(s.languageCode, s.codec).joinToString(" · ").ifBlank { "Audio ${s.id}" },
                    language = s.languageCode,
                )
            }
            PlaybackOptions(videos, audios, PlexSubtitles.options(part))
        }

    override suspend fun endPlayback(source: PlaybackSource): Outcome<Unit> = when (source) {
        is PlaybackSource.Hls -> http.touch(url("/video/:/transcode/universal/stop", "session" to source.sessionId))
        is PlaybackSource.DirectPlay -> Outcome.Success(Unit)
    }

    override fun themeUrl(ref: ArtworkRef): String = url(ref.path, "X-Plex-Token" to token).toString()

    override fun artworkUrl(ref: ArtworkRef, size: ArtworkSize): String = url(
        "/photo/:/transcode",
        "width" to size.width.toString(),
        "height" to size.height.toString(),
        "minSize" to "1",
        "upscale" to if (size == ArtworkSize.LOGO) "0" else "1",
        "format" to if (size == ArtworkSize.LOGO) "png" else null,
        "url" to ref.path,
        "X-Plex-Token" to token,
    ).toString()

    override suspend fun reportProgress(item: MediaRef, position: Duration, state: PlaybackState): Outcome<Unit> = http.touch(
        url(
            "/:/timeline",
            "ratingKey" to item.id.value,
            "key" to "/library/metadata/${item.id.value}",
            "state" to state.name.lowercase(),
            "time" to position.inWholeMilliseconds.toString(),
            "identifier" to "com.plexapp.plugins.library",
        ),
    )

    override suspend fun markPlayed(item: MediaRef): Outcome<Unit> = http.touch(
        url("/:/scrobble", "key" to item.id.value, "identifier" to "com.plexapp.plugins.library"),
    )

}

private suspend fun resolvePlexLibrary(
    provider: PlexProvider,
    source: ProgrammingSource.Library,
): Outcome<List<Playable>> {
    val kind = provider.libraries().flatMap { libs ->
        libs.firstOrNull { it.ref == source.library }?.let { Outcome.Success(it.kind) }
            ?: Outcome.Failure(ClickarrError.NotFound("Library ${source.library.id.value} not found"))
    }
    return kind.flatMap { k ->
        when (k) {
            LibraryKind.MOVIES -> allPages { provider.movies(source.library, it) }
                .map { all -> all.filter { source.filter.matches(it) } }
                .flatMap { filtered -> provider.applyExclusionCollections(filtered, source.filter.excludeCollections) }
            LibraryKind.SHOWS -> allPages { provider.shows(source.library, it) }.flatMap { all ->
                collectAllConcurrent(all.filter { source.filter.matches(it) }.map { it.ref }) { provider.episodes(it) }
            }.flatMap { episodes -> provider.applyExclusionCollections(episodes, source.filter.excludeCollections) }
            LibraryKind.MUSIC_VIDEOS, LibraryKind.HOME_VIDEOS -> allPages { provider.videos(source.library, it) }
                .map { all -> all.filter { source.filter.matches(it) } }
                .flatMap { filtered -> provider.applyExclusionCollections(filtered, source.filter.excludeCollections) }
            LibraryKind.OTHER -> Outcome.Success(emptyList())
        }
    }
}

/** A collection or playlist's children, in order: shows expand to episodes, playables pass through. */
private suspend fun plexPlayablesFrom(
    http: PlexHttp,
    map: PlexMapper,
    listUrl: okhttp3.HttpUrl,
    episodes: suspend (MediaRef) -> Outcome<List<Episode>>,
): Outcome<List<Playable>> =
    http.get(listUrl, PlexResponse.serializer()).flatMap { r ->
        val out = ArrayList<Playable>()
        for (m in r.container.metadata) {
            if (m.type == "show") {
                when (val eps = episodes(map.ref(m.ratingKey))) {
                    is Outcome.Success -> out += eps.value
                    is Outcome.Failure -> return@flatMap eps
                }
            } else {
                (map.item(m) as? Playable)?.let(out::add)
            }
        }
        Outcome.Success(out)
    }

private fun inferPlexVideoKind(m: PlexMetadata): VideoKind =
    if (m.grandparentTitle != null) VideoKind.MUSIC_VIDEO else VideoKind.HOME_VIDEO

private fun isPlexTrailer(m: PlexMetadata, map: PlexMapper): Boolean {
    if (!m.type.equals("clip", ignoreCase = true)) return false
    return m.subtype.equals("trailer", ignoreCase = true) ||
        (m.subtype.isNullOrBlank() && map.runtime(m).isPositive())
}

internal fun DeviceProfile.canDirectPlay(media: PlexMedia): Boolean {
    val container = media.container?.lowercase().orEmpty()
    val audio = media.audioCodec?.lowercase().orEmpty()
    return container in containers && audio in audioCodecs && canDirectStreamVideo(media)
}

/** True when the video track itself fits this device profile so Plex can copy video (remux) instead of re-encoding it. */
internal fun DeviceProfile.canDirectStreamVideo(media: PlexMedia): Boolean {
    val video = media.videoCodec?.lowercase().orEmpty()
    val videoOk = video in videoCodecs || (video == "hevc" && supportsHevc)
    val sizeOk = (media.height ?: 0) <= maxHeight && (media.width ?: 0) <= maxWidth
    val bitrateOk = (media.bitrate ?: 0) <= (maxBitrateKbps ?: Int.MAX_VALUE)
    return videoOk && sizeOk && bitrateOk
}

/** Index of the chosen Media, or 0 for Auto. */
internal fun plexMediaIndex(media: List<PlexMedia>, mediaId: String?): Int {
    if (mediaId == null) {
        val available = media.indexOfFirst { it.isAvailable() }
        return if (available >= 0) available else 0
    }
    val byId = media.indexOfFirst { it.id?.toString() == mediaId }
    if (byId >= 0) return byId
    return mediaId.toIntOrNull()?.takeIf { it in media.indices } ?: 0
}

/** Explicit stream id, else preferred language, else null (server default / player pick). */
internal fun plexAudioStreamId(part: PlexPart?, choice: PlaybackChoice?): Long? {
    choice ?: return null
    choice.audioId?.toLongOrNull()?.let { return it }
    val lang = choice.preferredAudioLanguage?.lowercase() ?: return null
    return part?.streams.orEmpty()
        .filter { it.streamType == AUDIO_STREAM }
        .firstOrNull { it.languageCode?.lowercase() == lang }
        ?.id
}

internal fun plexVideoLabel(media: PlexMedia): String {
    val res = media.height?.let { "${it}p" }
    val codec = media.videoCodec
    val rate = media.bitrate?.let { kbps ->
        if (kbps >= 1_000) "${kbps / 1_000}.${(kbps % 1_000) / 100} Mbps" else "$kbps kbps"
    }
    return listOfNotNull(res, codec, rate, media.container).joinToString(" · ").ifBlank { "Version" }
}

/** Separate subtitle files the player can parse, each fetched through Plex with the token. */
internal fun plexSidecars(streams: List<PlexStream>, urlFor: (String) -> String): List<Subtitle> =
    streams.mapNotNull { s ->
        val key = s.key ?: return@mapNotNull null
        val mime = PlexSubtitles.mimeType(s.codec) ?: return@mapNotNull null
        Subtitle(urlFor(key), mime, s.languageCode, s.displayTitle, id = s.id.toString(), forced = s.forced)
    }

private const val TAG = "Plex"
private const val AUDIO_STREAM = 2
private const val IDS_PER_REQUEST = 100
