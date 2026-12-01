package net.clickarr.playback.core

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Log
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.model.ProviderId
import net.clickarr.core.scheduling.ScheduleStrategy
import net.clickarr.provider.api.CaptionRequest
import net.clickarr.provider.api.DeviceProfile
import net.clickarr.provider.api.MediaProvider
import net.clickarr.provider.api.PlaybackChoice
import net.clickarr.provider.api.PlaybackSource
import net.clickarr.provider.api.StreamDelivery

/**
 * Turns "this channel, right now" into player commands and keeps the illusion of a live broadcast:
 *
 *  - tune-in computes the current airing and loads it at `now - airing.start` (proposal 10.2)
 *  - at `airing.end` it advances to the next airing on the same channel (10.3)
 *  - a file that ends early shows filler until the slot ends; a file that is unavailable shows
 *    an unavailable card until the slot ends (10.3, 15.4)
 *  - every [driftInterval] it compares player position to the schedule and re-seeks if off by
 *    more than [driftTolerance] (10.1)
 *  - rapid channel changes are debounced so intermediate channels never start loading (10.2)
 *  - returning to a channel never resumes; it always recomputes (10.4)
 *
 * No Android here. The clock and player are injected so tests run on virtual time.
 */
class TuneController(
    private val strategy: ScheduleStrategy,
    private val lineups: suspend (LineupSnapshotId) -> LineupSnapshot?,
    private val providers: (ProviderId) -> MediaProvider?,
    private val profile: DeviceProfile,
    private val engine: PlayerEngine,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val config: TuneConfig = TuneConfig(),
    private val requests: TuneRequests = TuneRequests(),
) {
    private val debounce get() = config.debounce
    private val driftInterval get() = config.driftInterval
    private val driftTolerance get() = config.driftTolerance
    private val captions get() = requests.captions
    private val playbackChoice get() = requests.playbackChoice
    private val latestChannel get() = requests.latestChannel

    private val _state = MutableStateFlow(TuneState())
    val state: StateFlow<TuneState> = _state.asStateFlow()

    private var tuneJob: Job? = null
    private var sessionJob: Job? = null
    private var currentSource: PlaybackSource? = null
    private var currentProvider: MediaProvider? = null
    private var reconnects = 0
    private var lastDrop: Instant? = null

    init {
        scope.launch {
            engine.events.collect { event ->
                when (event) {
                    PlayerEvent.FirstFrame -> {
                        // A successful recover starts a fresh incident budget so a later drop can retry again.
                        if (reconnects > 0) {
                            reconnects = 0
                            lastDrop = null
                            Log.i(TAG) { "first frame after reconnect; reset reconnect budget" }
                        }
                        _state.update {
                            if (it.status == TuneStatus.Loading) it.copy(status = TuneStatus.Playing) else it
                        }
                    }
                    PlayerEvent.Ended -> onEndedEarly()
                    is PlayerEvent.Error -> onPlayerError(event)
                }
            }
        }
    }

    /** Change channel. Calls arriving within [debounce] of each other only act on the last one. */
    fun tune(channel: Channel) {
        _state.update { it.copy(channel = channel, airing = null, next = null, status = TuneStatus.Loading, delivery = null) }
        tuneJob?.cancel()
        tuneJob = scope.launch {
            delay(debounce)
            startSession(channel)
        }
    }

    /** Recompute the live position for the current channel, for example after a pause or on resume. */
    fun retune() {
        val channel = _state.value.channel ?: return
        tuneJob?.cancel()
        tuneJob = scope.launch { startSession(channel) }
    }

    fun stop() {
        tuneJob?.cancel()
        sessionJob?.cancel()
        releaseCurrent()
        engine.stop()
        _state.update { TuneState(channel = it.channel) }
    }

    /** Pausing is allowed; resuming goes back to the live position rather than where it was paused (10.6). */
    fun pause() {
        engine.pause()
        _state.update { it.copy(status = TuneStatus.Paused) }
    }

    fun resume() = retune()

    private suspend fun startSession(channel: Channel) {
        sessionJob?.cancel()
        releaseCurrent()
        val lineup = lineups(channel.lineup)
        if (lineup == null) {
            _state.update { it.copy(status = TuneStatus.Unavailable("Channel has no lineup yet")) }
            return
        }
        val now = clock.now()
        val airing = strategy.airingAt(channel, lineup, now)
        if (airing == null) {
            _state.update { it.copy(status = TuneStatus.Unavailable("Nothing scheduled")) }
            return
        }
        sessionJob = scope.launch { runAiring(channel, lineup, airing) }
    }

    private suspend fun runAiring(initialChannel: Channel, initialLineup: LineupSnapshot, initialAiring: Airing) {
        var channel = initialChannel
        var lineup = initialLineup
        var airing: Airing? = initialAiring
        while (airing != null) {
            val current = airing
            val next = strategy.next(channel, lineup, current)
            _state.update {
                it.copy(
                    channel = channel,
                    airing = current,
                    next = next,
                    status = TuneStatus.Loading,
                    position = Duration.ZERO,
                    delivery = null,
                )
            }
            val now = clock.now()
            val offset = (now - current.start).coerceAtLeast(Duration.ZERO)
            if (now < current.contentEnd) {
                when (val loaded = loadContent(current, offset)) {
                    is Outcome.Success -> Unit
                    is Outcome.Failure -> _state.update { it.copy(status = TuneStatus.Unavailable(loaded.error.message), delivery = null) }
                }
            } else {
                engine.stop()
                _state.update { it.copy(status = TuneStatus.Filler, delivery = null) }
            }
            waitForBoundary(current)
            releaseCurrent()
            val advance = advanceAtBoundary(channel, lineup, next)
            channel = advance.first
            lineup = advance.second
            airing = advance.third
        }
        _state.update { it.copy(status = TuneStatus.Unavailable("End of schedule")) }
    }

    private suspend fun waitForBoundary(airing: Airing) {
        while (true) {
            val remaining = airing.end - clock.now()
            if (remaining <= Duration.ZERO) return
            delay(minOf(remaining, driftInterval))
            checkDrift(airing)
        }
    }

    /** Re-read the channel at a boundary so a queued lineup cutover takes effect without retuning. */
    private suspend fun advanceAtBoundary(
        channel: Channel,
        lineup: LineupSnapshot,
        fallbackNext: Airing?,
    ): Triple<Channel, LineupSnapshot, Airing?> {
        val fresh = latestChannel(channel.id)
        if (fresh != null && fresh.lineup != lineup.id) {
            val nextLineup = lineups(fresh.lineup)
            if (nextLineup != null) {
                return Triple(fresh, nextLineup, strategy.airingAt(fresh, nextLineup, clock.now()))
            }
        }
        return Triple(fresh ?: channel, lineup, fallbackNext)
    }

    private suspend fun loadContent(airing: Airing, offset: Duration): Outcome<Unit> {
        val provider = providers(airing.entry.ref.provider)
            ?: return Outcome.Failure(ClickarrError.Unsupported("No server for ${airing.entry.ref.provider.value}"))
        val cap = captions()
        return when (val source = provider.playbackSource(airing.entry.ref, profile, offset, cap, playbackChoice())) {
            is Outcome.Success -> {
                currentSource = source.value
                currentProvider = provider
                _state.update { it.copy(delivery = source.value.delivery) }
                engine.load(source.value)
                syncCaptions(cap)
                engine.play()
                Outcome.Success(Unit)
            }
            is Outcome.Failure -> {
                Log.w(TAG) { "playbackSource failed for ${airing.entry.title}: ${source.error.message}" }
                source
            }
        }
    }

    private fun syncCaptions(cap: CaptionRequest?) {
        when {
            cap == null -> engine.setCaptions(false, null)
            cap.streamId != null -> engine.selectSubtitle(cap.streamId, cap.language, cap.embeddedIndex)
            else -> engine.setCaptions(true, cap.language)
        }
    }

    private fun checkDrift(airing: Airing) {
        val s = _state.value
        if (s.status != TuneStatus.Playing) return
        val expected = clock.now() - airing.start
        val actual = engine.position() ?: return
        _state.update { it.copy(position = actual) }
        // A transcode carries its offset server-side, so the player's own position is relative to the
        // transcode start and cannot be compared to the schedule. Direct play can be corrected in place.
        if (currentSource is PlaybackSource.Hls) return
        val delta = expected - actual
        if (delta.absoluteValue > driftTolerance) {
            Log.i(TAG) { "drift ${delta.inWholeSeconds}s on ${airing.entry.title}, re-seeking" }
            engine.seekTo(expected)
        }
    }

    private fun onEndedEarly() {
        val s = _state.value
        if (s.status != TuneStatus.Playing && s.status != TuneStatus.Loading) return
        _state.update { it.copy(status = TuneStatus.Filler) }
    }

    /**
     * A stream that drops mid-programme (the server ended a transcode, a segment came back with an error, the network
     * blinked) is picked up again at the live position, the way a TV picks a channel back up. Only when it keeps failing
     * does the unavailable card take over the rest of the slot.
     */
    private fun onPlayerError(error: PlayerEvent.Error) {
        val s = _state.value
        val channel = s.channel
        val now = clock.now()
        val onAir = (s.status == TuneStatus.Playing || s.status == TuneStatus.Loading) && s.airing?.let { now < it.contentEnd } == true
        if (error.recoverable && onAir && channel != null) {
            if (lastDrop?.let { now - it > reconnectWindow } != false) reconnects = 0
            lastDrop = now
            if (reconnects < MAX_RECONNECTS) {
                reconnects++
                Log.w(TAG) { "player error: ${error.message}, reconnecting ($reconnects of $MAX_RECONNECTS)" }
                _state.update { it.copy(status = TuneStatus.Loading) }
                tuneJob?.cancel()
                tuneJob = scope.launch {
                    delay(RECONNECT_DELAY * reconnects)
                    startSession(channel)
                }
                return
            }
        }
        Log.w(TAG) { "player error: ${error.message}" }
        _state.update { it.copy(status = TuneStatus.Unavailable(error.message)) }
    }

    private fun releaseCurrent() {
        val src = currentSource ?: return
        val provider = currentProvider
        currentSource = null
        currentProvider = null
        if (provider != null) scope.launch { provider.endPlayback(src) }
    }

    companion object {
        private const val TAG = "Tune"
        /** Enough for a flaky HLS segment run without sticking on Unavailable for the rest of a long film. */
        private const val MAX_RECONNECTS = 4
        private val RECONNECT_DELAY = 2.seconds

        /** Drops further apart than this are separate incidents, each with its own reconnect attempts. */
        private val reconnectWindow = 5.minutes
    }
}

/** Timing knobs. Defaults are the proposal's numbers (10.1, 10.2). */
data class TuneConfig(
    val debounce: Duration = 300.milliseconds,
    val driftInterval: Duration = 10.seconds,
    val driftTolerance: Duration = 5.seconds,
)

/** Per-load requests from the player (captions toggle, in-player Audio & video pick, boundary refresh). */
data class TuneRequests(
    val captions: () -> CaptionRequest? = { null },
    val playbackChoice: () -> PlaybackChoice? = { null },
    val latestChannel: suspend (ChannelId) -> Channel? = { null },
)

data class TuneState(
    val channel: Channel? = null,
    val airing: Airing? = null,
    val next: Airing? = null,
    val status: TuneStatus = TuneStatus.Idle,
    /** Last observed player position. Updated on the drift interval, not every frame. */
    val position: Duration = Duration.ZERO,
    /** How the media server is delivering the active stream (Direct Play, Remux, or Transcode). */
    val delivery: StreamDelivery? = null,
) {
    /** Where the channel is within the current slot, by the schedule rather than the player. */
    fun slotPosition(now: Instant): Duration? = airing?.let { (now - it.start).coerceIn(Duration.ZERO, it.end - it.start) }
}

sealed interface TuneStatus {
    data object Idle : TuneStatus
    data object Loading : TuneStatus
    data object Playing : TuneStatus
    data object Paused : TuneStatus

    /** Content ended before the slot did; the filler card is showing. */
    data object Filler : TuneStatus

    data class Unavailable(val reason: String) : TuneStatus
}
