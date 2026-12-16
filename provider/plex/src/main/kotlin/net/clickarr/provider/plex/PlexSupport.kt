package net.clickarr.provider.plex

import java.util.UUID
import kotlin.time.Duration
import net.clickarr.core.common.Log
import net.clickarr.core.common.Outcome
import net.clickarr.provider.api.ClientIdentity
import net.clickarr.provider.api.DeviceProfile
import net.clickarr.provider.api.Page
import net.clickarr.provider.api.PageOf
import net.clickarr.provider.api.PlaybackSource
import net.clickarr.provider.api.StreamDelivery
import net.clickarr.provider.api.pageTotalWhenUnknown
import okhttp3.HttpUrl

/** Plex's paging, kept out of PlexProvider to keep it readable. Shared helpers live in provider:api. */

internal suspend fun <T> PlexHttp.pageOf(listUrl: HttpUrl, page: Page, mapper: (PlexMetadata) -> T): Outcome<PageOf<T>> =
    get(
        listUrl,
        PlexResponse.serializer(),
        mapOf("X-Plex-Container-Start" to page.offset.toString(), "X-Plex-Container-Size" to page.size.toString()),
    ).map { r ->
        val items = r.container.metadata.map(mapper)
        // When totalSize is absent, a full page means "maybe more"; a short or empty page means end.
        val total = r.container.totalSize ?: pageTotalWhenUnknown(page, items.size)
        PageOf(items, page, total)
    }

@Suppress("LongParameterList")
internal class PlexTranscodeInput(
    val http: PlexHttp,
    val base: String,
    val token: String,
    val identity: ClientIdentity,
    val metadata: PlexMetadata,
    val media: PlexMedia?,
    val part: PlexPart?,
    val mediaIndex: Int,
    val profile: DeviceProfile,
    val startAt: Duration,
    val audioId: Long?,
    val subtitles: List<PlexStream>,
    val burn: PlexStream?,
    val captionsOn: Boolean,
    val tracks: String,
)

internal suspend fun plexTranscodeSource(i: PlexTranscodeInput): PlaybackSource.Hls {
    // A transcode starts at the offset on the server, so a separate subtitle file would be out of step;
    // the chosen track is burned into the picture instead, and "none" keeps a Plex default out of it.
    // directStream MUST be 0 when burning subtitles or when video cannot be direct-streamed (including
    // forceTranscode after a decode error), or PMS remuxes video untouched.
    Log.i("Plex") {
        "transcode ${i.metadata.title}: ${i.media?.container}/${i.media?.videoCodec}/${i.media?.audioCodec}, " +
            "mediaIndex=${i.mediaIndex} audio=${i.audioId}, subtitles [${i.tracks}], " +
            "captions ${if (!i.captionsOn) "off" else "on, burning ${i.burn?.let { "${it.id} ${it.codec}" } ?: "nothing"}"}"
    }
    plexSyncPartStreams(i.http, i.base, i.part, i.subtitles, i.burn, i.audioId)
    val session = UUID.randomUUID().toString()
    val canRemuxVideo = i.burn == null && i.media != null && i.profile.canDirectStreamVideo(i.media)
    val hls = PlexHttp.url(
        i.base,
        "/video/:/transcode/universal/start.m3u8",
        "path" to "/library/metadata/${i.metadata.ratingKey}",
        "mediaIndex" to i.mediaIndex.toString(),
        "partIndex" to "0",
        "protocol" to "hls",
        "directPlay" to "0",
        "directStream" to if (canRemuxVideo) "1" else "0",
        "hasMDE" to "1",
        "fastSeek" to "1",
        "offset" to i.startAt.inWholeSeconds.toString(),
        "session" to session,
        "videoResolution" to "${i.profile.maxWidth}x${i.profile.maxHeight}",
        "videoQuality" to "100",
        "autoAdjustQuality" to "0",
        "maxVideoBitrate" to i.profile.maxBitrateKbps?.toString(),
        "audioStreamID" to i.audioId?.toString(),
        "subtitles" to if (i.burn != null) "burn" else "none",
        "subtitleSize" to if (i.burn != null) "100" else null,
        "subtitleStreamID" to i.burn?.id?.toString(),
        "X-Plex-Session-Identifier" to session,
        "X-Plex-Client-Identifier" to i.identity.deviceId.value,
        "X-Plex-Platform" to i.identity.platform,
        "X-Plex-Product" to "Clickarr",
        "X-Plex-Token" to i.token,
    )
    val delivery = if (canRemuxVideo) StreamDelivery.REMUX else StreamDelivery.TRANSCODE
    return PlaybackSource.Hls(
        url = hls.toString(),
        headers = emptyMap(),
        startAt = Duration.ZERO,
        sessionId = session,
        delivery = delivery,
    )
}

internal suspend fun plexSyncPartStreams(
    http: PlexHttp,
    base: String,
    part: PlexPart?,
    subtitles: List<PlexStream>,
    burn: PlexStream?,
    audioId: Long?,
) {
    val partId = part?.id ?: return
    val subtitleParam = when {
        burn != null -> burn.id.toString()
        subtitles.any { it.selected } -> "0"
        else -> null
    }
    if (subtitleParam == null && audioId == null) return
    http.touch(
        PlexHttp.url(
            base,
            "/library/parts/$partId",
            "subtitleStreamID" to subtitleParam,
            "audioStreamID" to audioId?.toString(),
            "allParts" to "1",
        ),
        "PUT",
    )
}
