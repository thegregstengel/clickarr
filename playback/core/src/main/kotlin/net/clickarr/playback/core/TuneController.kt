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
 *  - every [driftInterval] it compares player position to the schedule and re-seeks direct play
 *    that is still on the live edge when it is off by more than [driftTolerance] (10.1)
 *  - pause holds the current program. Resume continues from that position. Once the hold exceeds
 *    [driftTolerance], playback is behind live: drift correction stays off, and the slot end does
 *    not cut the program off. Jump to live reloads the channel at the schedule position.
 *  - rapid channel changes are debounced so intermediate channels never start loading (10.2)
 *  - returning to a channel never resumes a previous offset; it always recomputes (10.4)
 *
 * No Android here. The clock and player are injected so tests run on virtual time.
 */
@Suppress("TooManyFunctions", "LongParameterList")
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
    private val extraLineupsFor: suspend (Channel) -> Map<LineupSnapshotId, LineupSnapshot> = { emptyMap() },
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
    private val prewarm = PrewarmBuffer(scope)
    private var activeLoadId: Long = -1L
    private var transcodeFallbackUsed = false
    private var reconnects = 0
    private var lastDrop: Instant? = null

    /** Wall-clock instant of the current pause, or null while playing. */
    private var pausedAt: Instant? = null

    /** Time spent paused since the last tune, retune, stop, or jump to live. */
    private var accumulatedPause = Duration.ZERO

    /** Set when [pause] arrives during debounce or loading so the incoming session stays paused. */
    private var pausePending = false

    /**
     * Schedule offset the current engine timeline represents, and the engine position that lines up with it.
     * Direct play seeks to the offset, so both are equal. HLS starts the player at [PlaybackSource.startAt]
     * (often zero) while the server timeline began at the schedule offset.
     */
    private var scheduleOrigin = Duration.ZERO
    private var engineOrigin = Duration.ZERO

    init {
        scope.launch {
            engine.events.collect { raw ->
                val event = when (raw) {
                    is PlayerEvent.Tagged -> {
                        if (raw.loadId != activeLoadId) return@collect
                        raw.event
                    }
                    else -> raw
                }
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
                    is PlayerEvent.Tagged -> Unit
                }
            }
        }
    }

    /** Current playback position relative to the airing's content start (accurate for both Direct Play and HLS). */
    fun currentPosition(): Duration? {
        val pos = engine.position() ?: return null
        return (scheduleOrigin + (pos - engineOrigin)).coerceAtLeast(Duration.ZERO)
    }

    /** Change channel. Calls arriving within [debounce] of each other only act on the last one. */
    fun tune(channel: Channel) {
        // Stop the previous program before clearing behind-live, or a slot boundary can still advance it.
        activeLoadId = -1L
        transcodeFallbackUsed = false
        tuneJob?.cancel()
        sessionJob?.cancel()
        prewarm.release()
        clearHold()
        _state.update {
            it.copy(
                channel = channel,
                airing = null,
                next = null,
                status = TuneStatus.Loading,
                position = Duration.ZERO,
                delivery = null,
                behindLive = false,
            )
        }
        tuneJob = scope.launch {
            delay(debounce)
            startSession(channel)
        }
    }

    /** Recompute the live position for the current channel, for example after returning to the player. */
    fun retune() {
        val channel = _state.value.channel ?: return
        activeLoadId = -1L
        transcodeFallbackUsed = false
        tuneJob?.cancel()
        sessionJob?.cancel()
        prewarm.release()
        clearHold()
        // Drop the held program before the reload so a stale Ended event cannot advance the old slot.
        _state.update {
            it.copy(
                airing = null,
                next = null,
                status = TuneStatus.Loading,
                position = Duration.ZERO,
                delivery = null,
                behindLive = false,
            )
        }
        tuneJob = scope.launch { startSession(channel) }
    }

    fun stop() {
        activeLoadId = -1L
        transcodeFallbackUsed = false
        tuneJob?.cancel()
        sessionJob?.cancel()
        prewarm.release()
        clearHold()
        releaseCurrent()
        engine.stop()
        _state.update { TuneState(channel = it.channel) }
    }

    /**
     * Hold the current program. The session and media item stay loaded.
     * Ignored unless a program is playing or still loading.
     */
    fun pause() {
        val s = _state.value
        if (s.status != TuneStatus.Playing && s.status != TuneStatus.Loading) return
        if (s.status == TuneStatus.Loading) pausePending = true
        val enginePos = engine.position()
        val position = enginePos?.let { (scheduleOrigin + (it - engineOrigin)).coerceAtLeast(Duration.ZERO) } ?: s.position
        pausedAt = clock.now()
        engine.pause()
        _state.update {
            it.copy(
                status = TuneStatus.Paused,
                position = position,
                behindLive = s.behindLive || accumulatedPause > driftTolerance,
            )
        }
    }

    /**
     * Continue from the held position. A hold longer than [driftTolerance], any positive HLS pause
     * (since HLS cannot seek forward to catch up), or direct-play drift past tolerance is behind live.
     * Any other status tunes the channel live again.
     */
    fun resume() {
        val s = _state.value
        val airing = s.airing
        if (s.status != TuneStatus.Paused || airing == null || s.channel == null) {
            retune()
            return
        }
        pausePending = false
        val now = clock.now()
        accumulatedPause += pausedAt?.let { now - it } ?: Duration.ZERO
        pausedAt = null
        val enginePos = engine.position()
        val held = enginePos?.let { (scheduleOrigin + (it - engineOrigin)).coerceAtLeast(Duration.ZERO) } ?: s.position
        val comparable = enginePos?.takeIf { it > Duration.ZERO } ?: s.position
        val hlsBehind = currentSource is PlaybackSource.Hls && accumulatedPause > Duration.ZERO
        val scheduleBehind = currentSource !is PlaybackSource.Hls && now - airing.start - comparable > driftTolerance
        val behind = accumulatedPause > driftTolerance || hlsBehind || scheduleBehind
        _state.update { it.copy(status = TuneStatus.Playing, position = held, behindLive = behind) }
        engine.play()
    }

    /** Drop the hold and reload the current channel at the live schedule position. */
    fun jumpToLive() {
        val channel = _state.value.channel
        tuneJob?.cancel()
        sessionJob?.cancel()
        clearHold()
        if (channel != null) {
            _state.update {
                it.copy(
                    airing = null,
                    next = null,
                    status = TuneStatus.Loading,
                    position = Duration.ZERO,
                    delivery = null,
                    behindLive = false,
                )
            }
        }
        retune()
    }

    /** Watch the current program from the beginning (marks behind live when started mid-slot). */
    fun startOver() {
        val s = _state.value
        val airing = s.airing ?: return
        if (s.channel == null) return
        val liveOffset = (clock.now() - airing.start).coerceAtLeast(Duration.ZERO)
        val behind = liveOffset > driftTolerance
        if (currentSource is PlaybackSource.DirectPlay) {
            engine.seekTo(Duration.ZERO)
            engine.play()
            pausedAt = null
            _state.update { it.copy(status = TuneStatus.Playing, position = Duration.ZERO, behindLive = behind) }
        } else {
            tuneJob?.cancel()
            tuneJob = scope.launch {
                _state.update { it.copy(status = TuneStatus.Loading, position = Duration.ZERO, behindLive = behind) }
                when (val loaded = loadContent(airing, Duration.ZERO)) {
                    is Outcome.Success -> _state.update { it.copy(behindLive = behind) }
                    is Outcome.Failure -> _state.update { it.copy(status = TuneStatus.Unavailable(loaded.error.message)) }
                }
            }
        }
    }

    /** Step playback backward (instant replay) or forward (clamped to live edge) on Direct Play streams. */
    fun seekRelative(delta: Duration): Boolean {
        val s = _state.value
        val airing = s.airing ?: return false
        if (currentSource !is PlaybackSource.DirectPlay) return false
        val current = currentPosition() ?: s.position
        val liveEdge = (clock.now() - airing.start).coerceIn(Duration.ZERO, airing.contentEnd - airing.start)
        val target = (current + delta).coerceIn(Duration.ZERO, liveEdge)
        engine.seekTo(target)
        val behind = liveEdge - target > driftTolerance
        _state.update { it.copy(position = target, behindLive = behind) }
        return true
    }

    private suspend fun startSession(channel: Channel) {
        if (!pausePending) clearHold()
        sessionJob?.cancel()
        releaseCurrent()
        val lineup = lineups(channel.lineup)
        if (lineup == null) {
            _state.update { it.copy(status = TuneStatus.Unavailable("Channel has no lineup yet")) }
            return
        }
        val extras = extraLineupsFor(channel)
        val now = clock.now()
        val airing = strategy.airingAt(channel, lineup, now, extras)
        if (airing == null) {
            _state.update { it.copy(status = TuneStatus.Unavailable("Nothing scheduled")) }
            return
        }
        sessionJob = scope.launch { runAiring(channel, lineup, extras, airing) }
    }

    private suspend fun runAiring(
        initialChannel: Channel,
        initialLineup: LineupSnapshot,
        initialExtras: Map<LineupSnapshotId, LineupSnapshot>,
        initialAiring: Airing,
    ) {
        var channel = initialChannel
        var lineup = initialLineup
        var extras = initialExtras
        var airing: Airing? = initialAiring
        while (airing != null) {
            val current = airing
            val next = strategy.next(channel, lineup, current, extras)
            transcodeFallbackUsed = false
            val initialStatus = if (pausePending) TuneStatus.Paused else TuneStatus.Loading
            _state.update {
                it.copy(
                    channel = channel,
                    airing = current,
                    next = next,
                    status = initialStatus,
                    position = Duration.ZERO,
                    delivery = null,
                    behindLive = false,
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
            waitForBoundary(current, next)
            releaseCurrent()
            val advance = advanceAtBoundary(channel, lineup, extras, next)
            channel = advance.channel
            lineup = advance.lineup
            extras = advance.extras
            airing = advance.airing
        }
        _state.update { it.copy(status = TuneStatus.Unavailable("End of schedule")) }
    }

    /**
     * Wait until the slot ends. Paused or behind-live playback is not cut off at [Airing.end]:
     * the loop keeps ticking until jump to live, a channel change, or a fresh session cancels it,
     * or until the file ends while playing and the slot is still open.
     * Pre-resolves [next]'s playback source shortly before the boundary so program transitions cut instantly.
     */
    private suspend fun waitForBoundary(airing: Airing, next: Airing?) {
        var prewarmStarted = false
        while (true) {
            val s = _state.value
            val holding = s.status == TuneStatus.Paused || s.behindLive
            if (holding) {
                delay(driftInterval)
            } else {
                val remaining = airing.end - clock.now()
                if (remaining <= Duration.ZERO) return
                if (!prewarmStarted && next != null && remaining <= PREWARM_LEAD) {
                    prewarmStarted = true
                    prewarm.start(next, providers(next.entry.ref.provider), profile, captions(), playbackChoice()) {
                        _state.value.next == next && _state.value.channel?.id == next.channelId
                    }
                }
                val untilPrewarm = if (!prewarmStarted && next != null) remaining - PREWARM_LEAD else remaining
                val step = minOf(remaining, driftInterval, untilPrewarm.coerceAtLeast(1.milliseconds))
                delay(step.coerceAtLeast(1.milliseconds))
            }
            checkDrift(airing)
        }
    }

    /** Re-read the channel at a boundary so a queued lineup cutover or schedule edit takes effect without retuning. */
    private suspend fun advanceAtBoundary(
        channel: Channel,
        lineup: LineupSnapshot,
        extras: Map<LineupSnapshotId, LineupSnapshot>,
        fallbackNext: Airing?,
    ): BoundaryAdvance {
        val fresh = latestChannel(channel.id)
        if (fresh != null && (fresh.lineup != lineup.id || fresh.schedule != channel.schedule)) {
            val nextLineup = if (fresh.lineup != lineup.id) lineups(fresh.lineup) else lineup
            if (nextLineup != null) {
                val nextExtras = extraLineupsFor(fresh)
                val nextAiring = strategy.airingAt(fresh, nextLineup, clock.now(), nextExtras)
                return BoundaryAdvance(fresh, nextLineup, nextExtras, nextAiring)
            }
        }
        return BoundaryAdvance(fresh ?: channel, lineup, extras, fallbackNext)
    }

    private suspend fun loadContent(
        airing: Airing,
        offset: Duration,
        forceTranscode: Boolean = false,
    ): Outcome<Unit> {
        val provider = providers(airing.entry.ref.provider)
            ?: return Outcome.Failure(ClickarrError.Unsupported("No server for ${airing.entry.ref.provider.value}"))
        val cap = captions()
        val choice = playbackChoice()
        val prewarmed = if (!forceTranscode && offset <= PREWARM_MAX_OFFSET) prewarm.take(airing) else null.also { prewarm.release() }
        val source = prewarmed?.let { Outcome.Success(it) }
            ?: resolvePlaybackSource(provider, airing, profile, offset, cap, choice, forceTranscode)
        return when (source) {
            is Outcome.Success -> {
                currentSource = source.value
                currentProvider = provider
                scheduleOrigin = offset
                engineOrigin = source.value.startAt
                _state.update { it.copy(delivery = source.value.delivery) }
                engine.load(source.value)
                activeLoadId = engine.currentLoadId
                if (source.value is PlaybackSource.DirectPlay && choice != null) {
                    engine.selectAudio(choice.audioId, choice.preferredAudioLanguage)
                }
                applyCaptions(engine, cap)
                if (pausePending || _state.value.status == TuneStatus.Paused) {
                    engine.pause()
                    if (pausedAt == null) pausedAt = clock.now()
                } else {
                    engine.play()
                }
                Outcome.Success(Unit)
            }
            is Outcome.Failure -> {
                Log.w(TAG) { "playbackSource failed for ${airing.entry.title}: ${source.error.message}" }
                source
            }
        }
    }

    private fun checkDrift(airing: Airing) {
        val s = _state.value
        if (s.status == TuneStatus.Paused) {
            val started = pausedAt
            val elapsed = if (started != null) accumulatedPause + (clock.now() - started) else accumulatedPause
            if (started != null && !s.behindLive && elapsed > driftTolerance) {
                _state.update { it.copy(behindLive = true) }
            }
            return
        }
        if (s.status != TuneStatus.Playing) return
        val enginePos = engine.position() ?: return
        val shown = (scheduleOrigin + (enginePos - engineOrigin)).coerceAtLeast(Duration.ZERO)
        _state.update { it.copy(position = shown) }
        // Behind live keeps the held program. A transcode also cannot be seeked: its position is relative
        // to the server timeline. Only direct play that is still on the live edge is corrected in place.
        if (s.behindLive || currentSource is PlaybackSource.Hls) return
        val expected = clock.now() - airing.start
        val delta = expected - enginePos
        if (delta.absoluteValue > driftTolerance) {
            Log.i(TAG) { "drift ${delta.inWholeSeconds}s on ${airing.entry.title}, re-seeking" }
            engine.seekTo(expected)
        }
    }

    private fun onEndedEarly() {
        val s = _state.value
        val airing = s.airing
        val channel = s.channel
        if (s.status != TuneStatus.Playing && s.status != TuneStatus.Loading) return
        if (airing == null || channel == null) return
        if (s.behindLive && clock.now() >= airing.end) {
            // The held program finished after its slot. Tune to whatever is live now.
            tuneJob?.cancel()
            tuneJob = scope.launch {
                val fresh = latestChannel(channel.id) ?: channel
                startSession(fresh)
            }
            return
        }
        clearHold()
        _state.update { it.copy(status = TuneStatus.Filler, behindLive = false) }
    }

    /**
     * A stream that drops mid-programme (the server ended a transcode, a segment came back with an error, the network
     * blinked) is picked up again at the live position, the way a TV picks a channel back up. Only when it keeps failing
     * does the unavailable card take over the rest of the slot.
     */
    private fun onPlayerError(error: PlayerEvent.Error) {
        val s = _state.value
        // A paused program does not reconnect in the background. A fatal error still ends the slot.
        if (s.status == TuneStatus.Paused && error.recoverable) return
        val airing = s.airing
        if (error.canFallbackToTranscode(transcodeFallbackUsed, s) && airing != null) {
            transcodeFallbackUsed = true
            Log.w(TAG) { "direct play decode/parse error (${error.message}); falling back to transcode" }
            _state.update { it.copy(status = TuneStatus.Loading) }
            tuneJob?.cancel()
            tuneJob = scope.launch {
                val offset = (clock.now() - airing.start).coerceAtLeast(Duration.ZERO)
                when (val loaded = loadContent(airing, offset, forceTranscode = true)) {
                    is Outcome.Success -> Unit
                    is Outcome.Failure -> _state.update {
                        it.copy(status = TuneStatus.Unavailable(loaded.error.message), delivery = null)
                    }
                }
            }
            return
        }
        val channel = s.channel
        if (channel != null && shouldReconnect(error, s)) {
            Log.w(TAG) { "player error: ${error.message}, reconnecting ($reconnects of $MAX_RECONNECTS)" }
            _state.update { it.copy(status = TuneStatus.Loading) }
            tuneJob?.cancel()
            sessionJob?.cancel()
            tuneJob = scope.launch {
                delay(RECONNECT_DELAY * reconnects)
                if (_state.value.status == TuneStatus.Paused) return@launch
                startSession(channel)
            }
            return
        }
        clearHold()
        Log.w(TAG) { "player error: ${error.message}" }
        _state.update { it.copy(status = TuneStatus.Unavailable(error.message), behindLive = false) }
    }

    /**
     * Whether this drop should reload the channel at the live position.
     * A transcode is not restarted backward, so behind-live playback, even past the original content end,
     * is picked up on the schedule.
     */
    private fun shouldReconnect(error: PlayerEvent.Error, s: TuneState): Boolean {
        val playing = s.status == TuneStatus.Playing
        val loading = s.status == TuneStatus.Loading
        val now = clock.now()
        val inSlot = s.airing?.let { now < it.contentEnd } == true
        val onAir = (playing || loading) && (inSlot || (playing && s.behindLive))
        if (!error.recoverable || s.channel == null || !onAir) return false
        if (lastDrop?.let { now - it > reconnectWindow } != false) reconnects = 0
        lastDrop = now
        if (reconnects >= MAX_RECONNECTS) return false
        reconnects++
        return true
    }

    /** Forget pause accounting and the engine timeline. The next load records a new origin. */
    private fun clearHold() {
        pausedAt = null
        pausePending = false
        accumulatedPause = Duration.ZERO
        scheduleOrigin = Duration.ZERO
        engineOrigin = Duration.ZERO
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
        private val PREWARM_LEAD = 12.seconds
        private val PREWARM_MAX_OFFSET = 5.seconds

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
    /**
     * Position within the current program. Updated when playback pauses, resumes, or the drift tick runs,
     * so the overlay can show progress while paused or behind live. Not updated on every frame.
     */
    val position: Duration = Duration.ZERO,
    /** How the media server is delivering the active stream (Direct Play, Remux, or Transcode). */
    val delivery: StreamDelivery? = null,
    /**
     * True when the viewer is holding a program behind the live edge (pause longer than the drift tolerance,
     * or direct play that has drifted past it). Drift correction and the slot boundary leave this program alone.
     */
    val behindLive: Boolean = false,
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

private fun applyCaptions(engine: PlayerEngine, cap: CaptionRequest?) {
    when {
        cap == null -> engine.setCaptions(false, null)
        cap.streamId != null -> engine.selectSubtitle(cap.streamId, cap.language, cap.embeddedIndex)
        else -> engine.setCaptions(true, cap.language)
    }
}

private fun PlayerEvent.Error.canFallbackToTranscode(alreadyUsed: Boolean, s: TuneState): Boolean =
    fallbackToTranscode && !alreadyUsed && s.channel != null

private suspend fun resolvePlaybackSource(
    provider: MediaProvider,
    airing: Airing,
    profile: DeviceProfile,
    offset: Duration,
    cap: CaptionRequest?,
    choice: PlaybackChoice?,
    forceTranscode: Boolean,
): Outcome<PlaybackSource> {
    val effectiveProfile = if (forceTranscode) {
        profile.copy(containers = emptySet(), videoCodecs = emptySet(), supportsHevc = false)
    } else {
        profile
    }
    val first = provider.playbackSource(airing.entry.ref, effectiveProfile, offset, cap, choice)
    if (first is Outcome.Failure && first.error is ClickarrError.Unreachable) {
        Log.w("Tune") { "playbackSource unreachable for ${airing.entry.title}, retrying once" }
        delay(1500.milliseconds)
        return provider.playbackSource(airing.entry.ref, effectiveProfile, offset, cap, choice)
    }
    return first
}

private data class BoundaryAdvance(
    val channel: Channel,
    val lineup: LineupSnapshot,
    val extras: Map<LineupSnapshotId, LineupSnapshot>,
    val airing: Airing?,
)

private class PrewarmBuffer(private val scope: CoroutineScope) {
    private var airing: Airing? = null
    private var source: PlaybackSource? = null
    private var provider: MediaProvider? = null

    fun start(
        next: Airing,
        p: MediaProvider?,
        profile: DeviceProfile,
        cap: CaptionRequest?,
        choice: PlaybackChoice?,
        stillValid: () -> Boolean,
    ) {
        p ?: return
        scope.launch {
            val result = p.playbackSource(next.entry.ref, profile, Duration.ZERO, cap, choice)
            if (result is Outcome.Success) {
                if (stillValid()) {
                    release()
                    airing = next
                    source = result.value
                    provider = p
                } else {
                    p.endPlayback(result.value)
                }
            }
        }
    }

    fun take(target: Airing): PlaybackSource? {
        if (airing != target) {
            release()
            return null
        }
        val out = source
        airing = null
        source = null
        provider = null
        return out
    }

    fun release() {
        val src = source ?: return
        val p = provider
        airing = null
        source = null
        provider = null
        if (p != null) scope.launch { p.endPlayback(src) }
    }
}
