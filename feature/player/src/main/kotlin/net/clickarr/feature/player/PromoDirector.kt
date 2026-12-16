package net.clickarr.feature.player

import android.content.Context
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Instant
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.core.model.Episode
import net.clickarr.core.model.FillerMode
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.MediaItem
import net.clickarr.core.model.Movie
import net.clickarr.core.model.Season
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import net.clickarr.core.scheduling.FillerScheduler
import net.clickarr.core.scheduling.FillerSlot
import net.clickarr.data.PlayerDeps
import net.clickarr.playback.core.PlayerEvent
import net.clickarr.playback.core.TuneState
import net.clickarr.playback.core.TuneStatus
import net.clickarr.playback.media3.Media3PlayerEngine
import net.clickarr.provider.api.ArtworkSize
import net.clickarr.provider.api.MediaProvider
import net.clickarr.provider.api.PlaybackSource

/**
 * Directs the gap between a program's [Airing.contentEnd] and [Airing.end] (#33):
 *
 * - Plays deterministic trailers or custom bumper clips scheduled by [FillerScheduler] when enabled.
 * - Falls back smoothly to the kinetic "Coming up next" [PromoCard] with backdrop, synopsis,
 *   countdown progress bar, and show theme music when clips finish or are unavailable.
 */
class PromoDirector(
    private val context: Context,
    private val deps: PlayerDeps,
    private val engine: Media3PlayerEngine,
    private val scope: CoroutineScope,
) {
    data class Promo(
        val title: String,
        val subtitle: String?,
        val start: Instant,
        val at: Instant,
        val summary: String?,
        val backdropUrl: String?,
        val later: List<Airing>,
    )

    /** Active trailer or bumper video playing on the main video surface during a program gap. */
    data class ActiveFiller(
        val title: String,
        val tag: String,
        val nextTitle: String,
        val nextAt: Instant,
    )

    private val _promo = MutableStateFlow<Promo?>(null)
    val promo: StateFlow<Promo?> = _promo.asStateFlow()

    private val _activeFiller = MutableStateFlow<ActiveFiller?>(null)
    val activeFiller: StateFlow<ActiveFiller?> = _activeFiller.asStateFlow()

    private var theme: Media3PlayerEngine? = null
    private var job: Job? = null
    private var fillerLoadId: Long = -1L
    private var fillerSource: PlaybackSource? = null
    private var fillerProvider: MediaProvider? = null

    private data class Gap(
        val airing: Airing,
        val next: Airing,
        val channel: Channel,
        val mode: FillerMode,
    )

    fun start(
        state: StateFlow<TuneState>,
        enabled: StateFlow<Boolean>,
        trailersEnabled: StateFlow<Boolean>,
    ) {
        scope.launch {
            combine(state, enabled, trailersEnabled) { s, on, trailers -> gapOf(s, on, trailers) }
                .distinctUntilChanged()
                .collect { gap -> show(gap) }
        }
    }

    fun release() {
        job?.cancel()
        stopFillerVideo()
        theme?.release()
        theme = null
    }

    private fun gapOf(s: TuneState, on: Boolean, trailers: Boolean): Gap? {
        if (s.status != TuneStatus.Filler) return null
        val airing = s.airing
        val next = s.next
        val channel = s.channel
        return if (airing != null && next != null && channel != null) {
            val mode = effectiveMode(channel, on, trailers)
            if (mode == FillerMode.OFF) null else Gap(airing, next, channel, mode)
        } else {
            null
        }
    }

    private fun effectiveMode(channel: Channel, promoOn: Boolean, trailersOn: Boolean): FillerMode {
        channel.filler?.mode?.let { return it }
        if (!promoOn) return FillerMode.OFF
        return if (trailersOn) FillerMode.TRAILERS else FillerMode.PROMO_CARD
    }

    private fun show(gap: Gap?) {
        job?.cancel()
        theme?.stop()
        stopFillerVideo()
        if (gap == null) {
            _promo.value = null
            return
        }
        // Text first, so the card is never empty while artwork, synopsis, or trailers load.
        _promo.value = Promo(
            title = gap.next.entry.title,
            subtitle = gap.next.entry.subtitle,
            start = gap.airing.contentEnd,
            at = gap.next.start,
            summary = null,
            backdropUrl = null,
            later = emptyList(),
        )
        job = scope.launch {
            val provider = deps.provider(gap.next.entry.ref.provider)
            val item = (provider?.items(listOf(gap.next.entry.ref)) as? Outcome.Success)?.value?.firstOrNull()
            val later = laterTonight(gap)
            _promo.value = _promo.value?.copy(
                summary = item?.let(::summaryOf),
                backdropUrl = item?.artwork?.backdrop?.let { provider?.artworkUrl(it, ArtworkSize.BACKDROP) },
                later = later,
            )
            if (gap.mode == FillerMode.TRAILERS || gap.mode == FillerMode.CUSTOM_POOL) {
                playFillers(gap)
            }
            if (deps.clock.now() >= gap.next.start) return@launch
            val themeUrl = item?.artwork?.theme?.let { provider?.themeUrl(it) } ?: return@launch
            val offset = (deps.clock.now() - gap.airing.contentEnd).coerceAtLeast(Duration.ZERO)
            if (offset < THEME_WINDOW) playTheme(themeUrl, offset)
        }
    }

    private suspend fun playFillers(gap: Gap) {
        val (pool, tag) = loadFillerPool(gap)
        if (pool.isEmpty()) return
        val slots = FillerScheduler.fillGap(gap.channel, gap.airing, pool)
        if (slots.isEmpty()) return
        while (true) {
            val now = deps.clock.now()
            val slot = FillerScheduler.activeAt(slots, now) ?: return
            if (!playFillerSlot(gap, slot, tag, now)) return
        }
    }

    private suspend fun playFillerSlot(gap: Gap, slot: FillerSlot, tag: String, now: Instant): Boolean {
        val provider = deps.provider(slot.entry.ref.provider) ?: return false
        val offset = (now - slot.start).coerceAtLeast(Duration.ZERO)
        val source = (provider.playbackSource(slot.entry.ref, deps.profile, offset) as? Outcome.Success)?.value
            ?: return false
        theme?.stop()
        engine.load(source)
        val loadId = engine.currentLoadId
        fillerLoadId = loadId
        fillerSource = source
        fillerProvider = provider
        engine.play()
        _activeFiller.value = ActiveFiller(
            title = slot.entry.title,
            tag = tag,
            nextTitle = gap.next.entry.title,
            nextAt = gap.next.start,
        )
        val waitMs = (slot.end - deps.clock.now()).inWholeMilliseconds.coerceAtLeast(1L)
        withTimeoutOrNull(waitMs) {
            engine.events.first { it.endsLoad(loadId) }
        }
        stopFillerVideo()
        return true
    }

    private suspend fun loadFillerPool(gap: Gap): Pair<List<LineupEntry>, String> {
        if (gap.mode == FillerMode.CUSTOM_POOL) {
            val poolId = gap.channel.filler?.poolLineup
            val extras = deps.channels.extraLineups(gap.channel)
            val snap = poolId?.let { extras[it] ?: deps.channels.lineup(it) }
            val entries = snap?.entries.orEmpty()
            val combined = if (gap.channel.filler?.includeTrailers == true) {
                entries + fetchTrailers(gap)
            } else {
                entries
            }
            return combined to TAG_BUMPER
        }
        return fetchTrailers(gap) to TAG_TRAILER
    }

    private suspend fun fetchTrailers(gap: Gap): List<LineupEntry> {
        val nextProvider = deps.provider(gap.next.entry.ref.provider)
        val nextTrailers = (nextProvider?.trailers(gap.next.entry.ref) as? Outcome.Success)?.value.orEmpty()
        val videos = nextTrailers.ifEmpty {
            val curProvider = deps.provider(gap.airing.entry.ref.provider)
            (curProvider?.trailers(gap.airing.entry.ref) as? Outcome.Success)?.value.orEmpty()
        }
        return videos.filter { it.runtime.isPositive() }.map { v ->
            LineupEntry(
                ref = v.ref,
                duration = v.runtime,
                title = v.title,
                subtitle = v.artist ?: v.year?.toString(),
            )
        }
    }

    private fun stopFillerVideo() {
        val src = fillerSource
        val provider = fillerProvider
        val loadId = fillerLoadId
        fillerSource = null
        fillerProvider = null
        fillerLoadId = -1L
        _activeFiller.value = null
        if (loadId != -1L && engine.currentLoadId == loadId) {
            engine.stop()
        }
        if (src != null && provider != null) {
            scope.launch { provider.endPlayback(src) }
        }
    }

    private suspend fun laterTonight(gap: Gap): List<Airing> {
        val lineup = deps.channels.lineup(gap.channel.lineup) ?: return emptyList()
        val extras = deps.channels.extraLineups(gap.channel)
        val out = ArrayList<Airing>()
        var last = gap.next
        while (out.size < LATER_COUNT) {
            last = deps.strategy.next(gap.channel, lineup, last, extras) ?: break
            out += last
        }
        return out
    }

    private fun playTheme(url: String, offset: Duration) {
        val themeEngine = theme
            ?: Media3PlayerEngine(context, deps.okHttp, "Clickarr", handleAudioFocus = false).also { theme = it }
        themeEngine.setVolume(THEME_VOLUME)
        themeEngine.load(PlaybackSource.DirectPlay(url, emptyMap(), offset, mimeType = null))
        themeEngine.play()
    }

    private fun summaryOf(item: MediaItem): String? = when (item) {
        is Episode -> item.summary
        is Movie -> item.summary
        is Show -> item.summary
        is Video -> item.summary ?: listOfNotNull(item.artist, item.album)
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" · ")
        is Season -> null
    }

    private companion object {
        const val LATER_COUNT = 3
        const val THEME_VOLUME = 0.55f
        const val TAG_TRAILER = "TRAILER"
        const val TAG_BUMPER = "BUMPER"

        /** Themes run about a minute; tuning in later than this into a gap stays silent rather than starting mid-song. */
        val THEME_WINDOW = 2.minutes
    }
}

private fun PlayerEvent.endsLoad(loadId: Long): Boolean =
    this is PlayerEvent.Tagged && this.loadId == loadId && (event is PlayerEvent.Ended || event is PlayerEvent.Error)
