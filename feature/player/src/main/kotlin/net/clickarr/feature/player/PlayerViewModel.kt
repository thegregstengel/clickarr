package net.clickarr.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import net.clickarr.core.model.Airing
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import net.clickarr.core.common.AppTime
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Channel
import net.clickarr.core.model.inSeason
import net.clickarr.data.AudioPrefs
import net.clickarr.data.DevicePrefs
import net.clickarr.data.PlayerDeps
import net.clickarr.playback.core.TuneStatus
import net.clickarr.data.SleepPrefs
import net.clickarr.playback.core.TuneController
import net.clickarr.playback.core.TuneRequests
import net.clickarr.playback.core.TuneState
import net.clickarr.playback.core.WatchReporter
import net.clickarr.playback.media3.Media3PlayerEngine
import net.clickarr.provider.api.ArtworkSize
import net.clickarr.provider.api.CaptionRequest

/**
 * Owns the player engine and the tune controller for the lifetime of the player screen.
 * Launch behavior (proposal: "Launch Clickarr, television starts playing"): tune the last channel,
 * or the lowest-numbered one, as soon as the channel list is available.
 */
@HiltViewModel
@Suppress("TooManyFunctions")
class PlayerViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val deps: PlayerDeps,
    audioPrefs: AudioPrefs,
    private val sleepPrefs: SleepPrefs,
) : ViewModel() {
    val engine = Media3PlayerEngine(context, deps.okHttp, "Clickarr")

    /** Captions on or off; starts from Settings, Playback (or the TV's own setting), switched by holding OK. */
    val captions: StateFlow<Boolean> = deps.prefs.captions.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Settings, Playback, Match frame rate: off (default), seamless, or always. */
    val frameRateMatch: StateFlow<String> =
        deps.prefs.frameRateMatch.stateIn(viewModelScope, SharingStarted.Eagerly, DevicePrefs.FRAME_RATE_OFF)

    /** Settings, Playback, Station bug watermark: fade (default), always, or off. */
    val watermarkMode: StateFlow<String> =
        deps.prefs.watermarkMode.stateIn(viewModelScope, SharingStarted.Eagerly, DevicePrefs.WATERMARK_FADE)

    /** Settings, Playback, Broadcast lower-third chyrons during first/last 10s of a program. */
    val mtvChyrons: StateFlow<Boolean> =
        deps.prefs.mtvChyrons.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Settings, Playback, Play trailers between programs during gaps. */
    val fillerTrailers: StateFlow<Boolean> =
        deps.prefs.fillerTrailers.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun artUrl(ref: ArtworkRef): String? = deps.provider(ref.provider)?.artworkUrl(ref, ArtworkSize.LOGO)

    private val captionLanguage: String? = runCatching { java.util.Locale.getDefault().isO3Language }.getOrNull()

    private val preferredAudioLang: StateFlow<String?> =
        audioPrefs.preferredLanguage.stateIn(viewModelScope, SharingStarted.Eagerly, AudioPrefs.AUDIO_DEVICE)
    private val lastAudioLang: StateFlow<String?> =
        audioPrefs.lastLanguage.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var choiceProvider: () -> net.clickarr.provider.api.PlaybackChoice? = { null }
    private var captionsProvider: () -> CaptionRequest? = { if (captions.value) CaptionRequest(captionLanguage) else null }

    private val controller = TuneController(
        strategy = deps.strategy,
        lineups = { deps.channels.lineup(it) },
        providers = { deps.provider(it) },
        profile = deps.profile,
        engine = engine,
        clock = deps.clock,
        scope = viewModelScope,
        requests = TuneRequests(
            captions = { captionsProvider() },
            playbackChoice = { choiceProvider() },
            latestChannel = { id ->
                deps.channels.applyPendingCutovers()
                deps.channels.byId(id)
            },
        ),
        extraLineupsFor = { ch -> deps.channels.extraLineups(ch) },
    )

    val tune: StateFlow<TuneState> = controller.state

    /** Distinct `(hasChannel, isIdle)` pair for AppNav so 10-second position ticks never recompose the app root. */
    val sessionActive: StateFlow<Pair<Boolean, Boolean>> = controller.state
        .map { (it.channel != null) to (it.status == TuneStatus.Idle) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false to true)

    /** In-player Audio & video panel (gear on the overlay). */
    val streams = StreamOptionsController(
        scope = viewModelScope,
        audioPrefs = audioPrefs,
        engine = engine,
        controller = controller,
        providers = { ref -> deps.provider(ref.provider) },
        tune = { controller.state.value },
        preferredAudioLanguage = {
            lastAudioLang.value ?: when (val pref = preferredAudioLang.value) {
                null, AudioPrefs.AUDIO_DEVICE -> captionLanguage
                AudioPrefs.AUDIO_ORIGINAL -> null
                else -> pref
            }
        },
        captionLanguage = captionLanguage,
    )

    /** True when captions are currently active (global preference or per-program subtitle pick). */
    val captionsActive: StateFlow<Boolean> = combine(captions, streams.selectedSubtitle, tune) { global, _, _ ->
        streams.currentCaptions(global) != null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val watchMode: StateFlow<WatchReporter.Mode> = deps.prefs.watchReporting
        .map { name -> WatchReporter.Mode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: WatchReporter.Mode.OFF }
        .stateIn(viewModelScope, SharingStarted.Eagerly, WatchReporter.Mode.OFF)

    /** Settings, Plex or Jellyfin, "Tell <server> what you watched". */
    private val reporter = WatchReporter(
        providers = { deps.provider(it) },
        engine = engine,
        scope = viewModelScope,
        mode = { watchMode.value },
        positionProvider = { controller.currentPosition() },
    )

    /** Settings, Playback, Between programs: the "Coming up next" promo, or the plain countdown card. */
    private val promoOn: StateFlow<Boolean> = deps.prefs.betweenPrograms.map { it == DevicePrefs.BETWEEN_PROMO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    private val promos = PromoDirector(context, deps, engine, viewModelScope)
    val promo: StateFlow<PromoDirector.Promo?> = promos.promo
    val activeFiller: StateFlow<PromoDirector.ActiveFiller?> = promos.activeFiller

    private val sleepAt = sleepPrefs.sleepAt.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val stillWatching =
        sleepPrefs.stillWatchingHours.stateIn(viewModelScope, SharingStarted.Eagerly, SleepPrefs.DEFAULT_STILL_WATCHING_HOURS)

    /**
     * Sleep timer and "Are you still watching?" (Settings, Playback).
     * The timer uses wall-clock time, including while paused or behind live, and stops playback when it fires.
     * Waking tunes the current channel live. Still-watching idle time counts only while status is Playing
     * (including behind live) and does not arm while paused.
     */
    val sleep = SleepGuard(
        scope = viewModelScope,
        nowMs = { deps.clock.now().toEpochMilliseconds() },
        sleepAt = { sleepAt.value },
        stillWatchingHours = { stillWatching.value },
        isWatching = { controller.state.value.status == TuneStatus.Playing },
        onSleep = { controller.stop() },
        onWake = { controller.state.value.channel?.let(::tuneTo) },
        clearTimer = { sleepPrefs.setSleepAt(null) },
    )

    /** Minutes until the sleep timer, for the overlay, or null. */
    fun sleepInMinutes(): Long? = sleepAt.value?.let { (it - deps.clock.now().toEpochMilliseconds()) / MS_PER_MINUTE }?.takeIf { it >= 0 }

    /** Set or cancel the sleep timer right from the player without leaving playback. */
    fun setSleepMinutes(minutes: Int?) {
        val target = minutes?.let { deps.clock.now().toEpochMilliseconds() + it * MS_PER_MINUTE }
        viewModelScope.launch { sleepPrefs.setSleepAt(target) }
        showNotice(if (minutes == null) "Sleep timer off" else "Sleeping in $minutes min")
    }

    /** Arm the sleep timer for the end of the current airing. */
    fun sleepAtEndOfShow() {
        val end = tune.value.airing?.end ?: return
        viewModelScope.launch { sleepPrefs.setSleepAt(end.toEpochMilliseconds()) }
        showNotice("Sleeping after this program")
    }

    init {
        choiceProvider = { streams.currentChoice() }
        captionsProvider = { streams.currentCaptions(captions.value) }
        sleep.start()
        promos.start(controller.state, promoOn, fillerTrailers)
        reporter.start(controller.state)
        viewModelScope.launch { captions.collect { on -> engine.setCaptions(on, captionLanguage) } }
        viewModelScope.launch {
            frameRateMatch.collect { mode -> engine.setFrameRateMatching(mode == DevicePrefs.FRAME_RATE_SEAMLESS) }
        }
    }

    /** "Captions on" for a moment after the viewer switches them. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    private var noticeJob: Job? = null

    fun toggleCaptions() {
        val on = !captions.value
        streams.clearSubtitleChoice()
        viewModelScope.launch {
            deps.prefs.setCaptions(on)
            // Captions burned into a transcode need a fresh one; text tracks switch in place.
            if (!engine.setCaptions(on, captionLanguage)) controller.retune()
        }
        showNotice(if (on) "Captions on" else "Captions off")
    }

    private fun showNotice(text: String) {
        noticeJob?.cancel()
        _notice.value = text
        noticeJob = viewModelScope.launch {
            delay(NOTICE_MS)
            _notice.value = null
        }
    }

    /** OK: a short press shows or hides the overlay, a hold switches captions. */
    val ok = OkKeyGesture(onTap = { toggleOverlay() }, onHold = { toggleCaptions() })

    /** OK on the overlay gear: short press opens Audio & video; hold still switches captions. */
    val gearOk = OkKeyGesture(onTap = { streams.open() }, onHold = { toggleCaptions() })

    /** OK on Resume: short press continues the held program; hold still switches captions. */
    val resumeOk = OkKeyGesture(onTap = { transport(TransportAction.PLAY) }, onHold = { toggleCaptions() })

    /** OK on Jump to Live: short press re-syncs to the schedule; hold still switches captions. */
    val jumpOk = OkKeyGesture(onTap = { transport(TransportAction.JUMP_TO_LIVE) }, onHold = { toggleCaptions() })

    /** The channels in season today; surfing and numbers skip a Christmas channel in July. */
    private val minuteTicks = flow {
        while (true) {
            emit(Unit)
            delay(MS_PER_MINUTE)
        }
    }

    val channels: StateFlow<List<Channel>> = combine(deps.channels.channels, minuteTicks) { list, _ ->
        list.filter { it.inSeason(AppTime.local(deps.clock.now()).date) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _overlayVisible = MutableStateFlow(false)
    val overlayVisible: StateFlow<Boolean> = _overlayVisible.asStateFlow()

    private val _digits = MutableStateFlow("")
    val digits: StateFlow<String> = _digits.asStateFlow()

    /** Emits when the viewer dials channel 0 (Prevue / TV Guide Channel) and commits it. */
    private val _openPrevue = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val openPrevue: SharedFlow<Unit> = _openPrevue.asSharedFlow()

    /** The channel tuned before the current one, for cable-style Last Channel / Recall. */
    private val _previousChannel = MutableStateFlow<Channel?>(null)
    val previousChannel: StateFlow<Channel?> = _previousChannel.asStateFlow()

    /** A channel's current program and the next few (design language 4, "Mini-guide"). Up/Down peeks other channels. */
    data class MiniGuide(val channel: Channel, val items: List<Airing>, val index: Int)

    private val _miniGuide = MutableStateFlow<MiniGuide?>(null)
    val miniGuide: StateFlow<MiniGuide?> = _miniGuide.asStateFlow()

    fun openMiniGuide() {
        val channel = tune.value.channel ?: return
        loadMiniGuide(channel, tune.value.airing)
    }

    fun stepMiniGuideChannel(delta: Int) {
        val list = channels.value
        if (list.size <= 1) return
        val current = _miniGuide.value?.channel ?: tune.value.channel ?: return
        val idx = list.indexOfFirst { it.id == current.id }
        val target = list[if (idx < 0) 0 else Math.floorMod(idx + delta, list.size)]
        loadMiniGuide(target, null)
    }

    private fun loadMiniGuide(channel: Channel, currentAiring: Airing?) {
        viewModelScope.launch {
            val lineup = deps.channels.lineup(channel.lineup) ?: return@launch
            val extras = deps.channels.extraLineups(channel)
            val first = currentAiring ?: deps.strategy.airingAt(channel, lineup, deps.clock.now(), extras) ?: return@launch
            val items = ArrayList<Airing>().apply { add(first) }
            var last = first
            while (items.size <= MINI_GUIDE_AHEAD) {
                last = deps.strategy.next(channel, lineup, last, extras) ?: break
                items += last
            }
            hideOverlay()
            _miniGuide.value = MiniGuide(channel, items, 0)
        }
    }

    fun moveMiniGuide(delta: Int) {
        _miniGuide.update { g -> g?.copy(index = (g.index + delta).coerceIn(0, g.items.lastIndex)) }
    }

    fun confirmMiniGuide() {
        val guide = _miniGuide.value ?: return
        closeMiniGuide()
        if (guide.channel.id != tune.value.channel?.id) tuneTo(guide.channel)
    }

    fun closeMiniGuide() {
        _miniGuide.value = null
    }

    /** Back closes digit entry, stream panel, mini-guide, then the overlay; false means the caller should leave. */
    fun handleBack(): Boolean {
        when {
            _digits.value.isNotEmpty() -> cancelDigits()
            streams.handleBack() -> Unit
            _miniGuide.value != null -> closeMiniGuide()
            _overlayVisible.value -> hideOverlay()
            else -> return false
        }
        return true
    }

    private var hideJob: Job? = null
    private var digitJob: Job? = null
    private var lastChannelSaveJob: Job? = null
    private var overlayTimeoutMs = 5_000

    init {
        viewModelScope.launch {
            deps.prefs.overlayTimeoutMs.collect { overlayTimeoutMs = it }
        }
        viewModelScope.launch {
            deps.channels.applyPendingCutovers()
            val list = channels.first { it.isNotEmpty() }
            val last = deps.prefs.lastChannelId.first()
            tuneTo(list.firstOrNull { it.id.value == last } ?: list.first())
        }
    }

    fun now(): Instant = deps.clock.now()

    fun tuneTo(channel: Channel) {
        val current = tune.value.channel
        if (current != null && current.id != channel.id) {
            _previousChannel.value = current
        }
        controller.tune(channel)
        // Debounce DataStore disk writes when rapidly surfing channels.
        lastChannelSaveJob?.cancel()
        lastChannelSaveJob = viewModelScope.launch {
            delay(LAST_CHANNEL_DEBOUNCE_MS)
            deps.prefs.setLastChannelId(channel.id.value)
        }
        showOverlay()
    }

    /** Cable-style Recall: bounce back to the previous channel. */
    fun lastChannel() {
        val prev = _previousChannel.value ?: return
        val live = channels.value.firstOrNull { it.id == prev.id } ?: prev
        tuneTo(live)
    }

    fun startOver() {
        controller.startOver()
        showOverlay()
    }

    fun instantReplay() {
        if (controller.seekRelative((-10).seconds)) showOverlay()
    }

    fun skipForward() {
        if (controller.seekRelative(30.seconds)) showOverlay()
    }

    fun channelUp() = step(+1)

    fun channelDown() = step(-1)

    private fun step(delta: Int) {
        val list = channels.value
        if (list.isEmpty()) return
        val current = tune.value.channel
        val index = list.indexOfFirst { it.id == current?.id }
        val next = if (index < 0) 0 else Math.floorMod(index + delta, list.size)
        tuneTo(list[next])
    }

    fun toggleOverlay() {
        if (_overlayVisible.value) hideOverlay() else showOverlay()
    }

    fun showOverlay() {
        _overlayVisible.value = true
        hideJob?.cancel()
        // Leave the overlay up while paused so Resume and Jump to Live stay in reach.
        if (tune.value.status == TuneStatus.Paused) return
        hideJob = viewModelScope.launch {
            delay(overlayTimeoutMs.toLong())
            if (tune.value.status == TuneStatus.Paused) return@launch
            _overlayVisible.value = false
        }
    }

    fun hideOverlay() {
        hideJob?.cancel()
        _overlayVisible.value = false
    }

    /** Numeric entry: digits accumulate and commit on OK or after a short pause (design language 2.8). */
    fun enterDigit(d: Int) {
        _digits.value = (_digits.value + d).takeLast(4)
        digitJob?.cancel()
        digitJob = viewModelScope.launch {
            delay(DIGIT_COMMIT_MS)
            commitDigits()
        }
    }

    fun commitDigits() {
        digitJob?.cancel()
        val raw = _digits.value
        if (raw.isEmpty()) return
        val number = raw.toIntOrNull()
        _digits.value = ""
        if (number == 0) {
            _openPrevue.tryEmit(Unit)
            return
        }
        val target = number?.let { n -> channels.value.firstOrNull { it.number == n } }
        if (target != null) tuneTo(target) else showNotice("Channel $raw not found")
    }

    fun cancelDigits() {
        digitJob?.cancel()
        _digits.value = ""
    }

    fun transport(action: TransportAction) {
        when (transportEffect(action, tune.value.status)) {
            TransportEffect.PAUSE -> controller.pause()
            TransportEffect.RESUME -> controller.resume()
            TransportEffect.JUMP_TO_LIVE -> controller.jumpToLive()
            TransportEffect.NONE -> return
        }
        showOverlay()
    }

    fun onResume() = controller.retune()

    /**
     * Another screen covered the player. Silence any filler theme and pause through the controller so
     * direct-play drift does not seek while backgrounded. [onResume] tunes back to live.
     */
    fun onPause() {
        promos.release()
        controller.pause()
    }

    /**
     * Home / background / leaving the player entry. Stop the tune session and promo theme so a later
     * airing boundary or reconnect cannot resume audio under another app. [onResume] retunes live.
     */
    fun onStop() {
        promos.release()
        controller.stop()
    }

    override fun onCleared() {
        reporter.stop()
        promos.release()
        controller.stop()
        engine.release()
    }

    companion object {
        private const val DIGIT_COMMIT_MS = 2_000L
    }
}

private const val MINI_GUIDE_AHEAD = 3
private const val NOTICE_MS = 2_000L
private const val LAST_CHANNEL_DEBOUNCE_MS = 400L
private const val MS_PER_MINUTE = 60_000L
