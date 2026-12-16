package net.clickarr.playback.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.clickarr.core.common.Log
import net.clickarr.core.common.Redact
import net.clickarr.playback.core.EngineAudioTrack
import net.clickarr.playback.core.EngineSubtitleTrack
import net.clickarr.playback.core.PlayerEngine
import net.clickarr.playback.core.PlayerEvent
import net.clickarr.provider.api.PlaybackSource
import okhttp3.OkHttpClient

/**
 * ExoPlayer behind the [PlayerEngine] interface. All methods must be called on the main thread,
 * which is where the TuneController's scope runs in the app. One instance lives for the whole
 * player screen so codecs are not re-initialized on every channel change (proposal 10.1).
 */
@OptIn(UnstableApi::class)
class Media3PlayerEngine(
    context: Context,
    okHttp: OkHttpClient,
    userAgent: String,
    handleAudioFocus: Boolean = true,
) : PlayerEngine {
    // Never follow redirects on media, subtitle, or theme URLs because server tokens may travel in query parameters.
    private val safeHttp = okHttp.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val dataSourceFactory = OkHttpDataSource.Factory(safeHttp).setUserAgent(userAgent)
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs= */ MIN_BUFFER_MS,
            /* maxBufferMs= */ MAX_BUFFER_MS,
            /* bufferForPlaybackMs= */ BUFFER_FOR_PLAYBACK_MS,
            /* bufferForPlaybackAfterRebufferMs= */ BUFFER_AFTER_REBUFFER_MS,
        )
        .setBackBuffer(/* backBufferDurationMs= */ BACK_BUFFER_MS, /* retainBackBufferFromKeyframe= */ true)
        .build()
    private val renderersFactory = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
    private val exo: ExoPlayer = ExoPlayer.Builder(context, renderersFactory)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory))
        .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            handleAudioFocus,
        )
        .build()

    /** For PlayerView. Exposed as the common Player type so UI modules need no ExoPlayer dependency. */
    val player: Player get() = exo

    private val _events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<PlayerEvent> = _events

    private val _videoFrameRate = MutableStateFlow<Float?>(null)
    val videoFrameRate: StateFlow<Float?> = _videoFrameRate.asStateFlow()

    override var currentLoadId: Long = 0L
        private set

    init {
        player.addListener(
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    val loadId = activeMediaLoadId() ?: return
                    updateVideoFrameRate(player.currentTracks)
                    _events.tryEmit(PlayerEvent.Tagged(loadId, PlayerEvent.FirstFrame))
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        val loadId = activeMediaLoadId() ?: return
                        _events.tryEmit(PlayerEvent.Tagged(loadId, PlayerEvent.Ended))
                    }
                }

                override fun onTracksChanged(tracks: Tracks) {
                    updateVideoFrameRate(tracks)
                    pickTextTrackIfNeeded(tracks)
                }

                override fun onPlayerError(error: PlaybackException) {
                    val loadId = activeMediaLoadId() ?: currentLoadId
                    // The status and path say which side failed (a 404 on a segment is a transcode the server ended).
                    val http = generateSequence<Throwable>(error) { it.cause }
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                    val detail = http?.let { " HTTP ${it.responseCode} on ${it.dataSpec.uri.path}" }.orEmpty()
                    Log.w(TAG, error) { "ExoPlayer error ${error.errorCodeName}$detail" }
                    val directUnavailable = http != null &&
                        http.responseCode in DIRECT_UNAVAILABLE_HTTP &&
                        loaded is PlaybackSource.DirectPlay
                    val message = if (directUnavailable) {
                        "Media server returned HTTP ${http!!.responseCode} — file may be offline or unavailable"
                    } else {
                        error.errorCodeName
                    }
                    val missingDirect = http?.responseCode == HTTP_NOT_FOUND && loaded is PlaybackSource.DirectPlay
                    val recoverable = !missingDirect &&
                        (error.errorCode in IO_ERRORS || error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW)
                    val decodeFallback = error.errorCode in DECODE_OR_PARSE_ERRORS && loaded is PlaybackSource.DirectPlay
                    _events.tryEmit(
                        PlayerEvent.Tagged(
                            loadId,
                            PlayerEvent.Error(
                                message,
                                recoverable = recoverable,
                                fallbackToTranscode = decodeFallback,
                            ),
                        ),
                    )
                }
            },
        )
    }

    private fun activeMediaLoadId(): Long? = (player.currentMediaItem?.localConfiguration?.tag as? Long)
        ?.takeIf { it == currentLoadId }

    private data class SubtitlePick(val trackId: String, val language: String?, val embeddedIndex: Int?)

    private var loaded: PlaybackSource? = null
    private var captionsOn = false
    private var sidecarIds: Set<String> = emptySet()
    private var chosenSubtitle: SubtitlePick? = null

    override fun load(source: PlaybackSource) {
        val loadId = ++currentLoadId
        dataSourceFactory.setDefaultRequestProperties(source.headers)
        loaded = source
        sidecarIds = (source as? PlaybackSource.DirectPlay)?.subtitles?.mapNotNull { it.id }?.toSet().orEmpty()
        val item = MediaItem.Builder()
            .setUri(source.url)
            .setTag(loadId)
            .apply {
                when (source) {
                    is PlaybackSource.Hls -> setMimeType(MimeTypes.APPLICATION_M3U8)
                    is PlaybackSource.DirectPlay -> {
                        source.mimeType?.let(::setMimeType)
                        setSubtitleConfigurations(
                            source.subtitles.map { s ->
                                MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(s.url))
                                    .setId(s.id)
                                    .setMimeType(s.mimeType)
                                    .setLanguage(s.language)
                                    .setLabel(s.label)
                                    .setSelectionFlags(if (s.forced) C.SELECTION_FLAG_FORCED else 0)
                                    .build()
                            },
                        )
                    }
                }
            }
            .build()
        Log.i(TAG) { "load ${Redact.apply(source.url)} at ${source.startAt}" }
        // Fast keyframe seek on direct play live tune-in avoids decoding seconds of GOP frames before frame 1.
        exo.setSeekParameters(
            if (source is PlaybackSource.DirectPlay && source.startAt > Duration.ZERO) {
                SeekParameters.PREVIOUS_SYNC
            } else {
                SeekParameters.DEFAULT
            },
        )
        player.setMediaItem(item, source.startAt.inWholeMilliseconds)
        player.prepare()
    }

    override fun play() {
        player.playWhenReady = true
    }

    override fun pause() {
        player.playWhenReady = false
    }

    override fun stop() {
        currentLoadId++
        loaded = null
        _videoFrameRate.value = null
        player.stop()
        player.clearMediaItems()
    }

    /** Opt-in Media3 seamless frame-rate matching; off by default so channel surfing stays blink-free. */
    fun setFrameRateMatching(seamless: Boolean) {
        exo.videoChangeFrameRateStrategy = if (seamless) {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
        } else {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        }
    }

    private fun updateVideoFrameRate(tracks: Tracks) {
        val fromExo = exo.videoFormat?.frameRate?.takeIf { it > 0f }
        val fromTracks = tracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).frameRate } }
            ?.takeIf { it > 0f }
        _videoFrameRate.value = fromExo ?: fromTracks
    }

    override fun seekTo(position: Duration) = player.seekTo(position.inWholeMilliseconds)

    override fun setCaptions(enabled: Boolean, language: String?): Boolean {
        captionsOn = enabled
        chosenSubtitle = null
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .setPreferredTextLanguage(language)
            .setSelectUndeterminedTextLanguage(true)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        if (enabled) pickTextTrackIfNeeded(player.currentTracks)
        // Burned-in captions are part of the picture; only a fresh transcode can add or remove them.
        return loaded !is PlaybackSource.Hls
    }

    override fun audioTracks(): List<EngineAudioTrack> {
        if (loaded !is PlaybackSource.DirectPlay) return emptyList()
        return player.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
            .mapIndexed { i, g ->
                val f = g.mediaTrackGroup.getFormat(0)
                val id = g.mediaTrackGroup.id ?: "a$i"
                EngineAudioTrack(
                    id = id,
                    language = f.language,
                    label = f.label ?: f.language ?: "Audio ${i + 1}",
                )
            }
    }

    override fun selectAudio(trackId: String?, language: String?): Boolean {
        if (loaded is PlaybackSource.Hls) return false
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .setPreferredAudioLanguage(language)
        if (trackId != null) {
            val supported = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
            val group = supported.withIndex().firstOrNull { (i, g) -> (g.mediaTrackGroup.id ?: "a$i") == trackId }?.value
            if (group != null) builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        }
        player.trackSelectionParameters = builder.build()
        return true
    }

    override fun subtitleTracks(): List<EngineSubtitleTrack> {
        if (loaded !is PlaybackSource.DirectPlay) return emptyList()
        return player.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
            .mapIndexed { i, g ->
                val f = g.mediaTrackGroup.getFormat(0)
                val id = g.mediaTrackGroup.id ?: f.id ?: "s$i"
                EngineSubtitleTrack(
                    id = id,
                    language = f.language,
                    label = f.label ?: f.language ?: "Subtitle ${i + 1}",
                    forced = (f.selectionFlags and C.SELECTION_FLAG_FORCED) != 0,
                )
            }
    }

    override fun selectSubtitle(trackId: String?, language: String?, embeddedIndex: Int?): Boolean {
        if (trackId == null) return setCaptions(false, null)
        val pick = SubtitlePick(trackId, language, embeddedIndex)
        captionsOn = true
        chosenSubtitle = pick
        val current = player.currentTracks
        return when {
            loaded is PlaybackSource.Hls -> false
            current.groups.isEmpty() -> {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage(language)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .build()
                true
            }
            else -> {
                val group = findSubtitleGroup(current, pick)?.takeIf { it.isSupported }
                if (group != null) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                        .build()
                }
                group != null
            }
        }
    }

    /** ExoPlayer leaves text off when no track matches the language; with captions on, any track beats none. */
    private fun pickTextTrackIfNeeded(tracks: Tracks) {
        if (!captionsOn) return
        val all = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (all.isNotEmpty()) {
            Log.i(TAG) {
                "text tracks: " + all.joinToString { g ->
                    val f = g.mediaTrackGroup.getFormat(0)
                    "${f.sampleMimeType}/${f.language}${if (g.isSupported) "" else " (unsupported)"}${if (g.isSelected) " *" else ""}"
                }
            }
        }
        val explicit = chosenSubtitle
        if (explicit != null) {
            val match = findSubtitleGroup(tracks, explicit)
            if (match != null && match.isSupported && !match.isSelected) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(match.mediaTrackGroup, 0))
                    .build()
            }
            return
        }
        val text = all.filter { it.isSupported }
        if (text.isEmpty() || text.any { it.isSelected }) return
        val best = text.firstOrNull { (it.mediaTrackGroup.getFormat(0).selectionFlags and C.SELECTION_FLAG_FORCED) == 0 }
            ?: text.first()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(best.mediaTrackGroup, 0))
            .build()
    }

    private fun findSubtitleGroup(tracks: Tracks, pick: SubtitlePick): Tracks.Group? {
        val allText = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val byId = allText.withIndex().firstOrNull { (i, g) ->
            val f = g.mediaTrackGroup.getFormat(0)
            g.mediaTrackGroup.id == pick.trackId || f.id == pick.trackId || "s$i" == pick.trackId
        }?.value
        if (byId != null) return byId
        if (pick.embeddedIndex != null) {
            val embedded = allText.filter { g ->
                val f = g.mediaTrackGroup.getFormat(0)
                f.id !in sidecarIds && g.mediaTrackGroup.id !in sidecarIds
            }
            embedded.getOrNull(pick.embeddedIndex)?.let { return it }
        }
        return pick.language?.let { lang ->
            allText.firstOrNull { it.isSupported && it.mediaTrackGroup.getFormat(0).language.equals(lang, ignoreCase = true) }
        }
    }

    override fun position(): Duration? = if (player.mediaItemCount == 0) null else player.currentPosition.milliseconds

    override val isPlaying: Boolean get() = player.isPlaying

    fun release() = player.release()

    /** 0 to 1; the promo's theme music sits under the picture rather than at full volume. */
    fun setVolume(volume: Float) {
        player.volume = volume.coerceIn(0f, 1f)
    }

    companion object {
        private const val TAG = "Media3"
        /** Fast startup and TV-stick-safe RAM ceiling (vs Media3 defaults of 2500ms / 5000ms / 50000ms). */
        private const val MIN_BUFFER_MS = 10_000
        private const val MAX_BUFFER_MS = 20_000
        private const val BUFFER_FOR_PLAYBACK_MS = 600
        private const val BUFFER_AFTER_REBUFFER_MS = 1_500
        private const val BACK_BUFFER_MS = 5_000
        /** Media3's input and output codes (network, HTTP status, missing segment); worth reconnecting for. */
        private val IO_ERRORS = 2000..2999
        /** Media3's parsing (3000..3999) and decoding (4000..4999) codes; trigger Direct Play -> transcode fallback. */
        private val DECODE_OR_PARSE_ERRORS = 3000..4999
        private const val HTTP_NOT_FOUND = 404
        private val DIRECT_UNAVAILABLE_HTTP = setOf(HTTP_NOT_FOUND, 503)
    }
}
