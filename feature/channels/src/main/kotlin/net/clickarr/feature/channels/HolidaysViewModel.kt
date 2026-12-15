package net.clickarr.feature.channels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import net.clickarr.core.common.AppTime
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.Holiday
import net.clickarr.core.model.OrderingMode
import net.clickarr.data.ChannelRepository
import net.clickarr.data.ProviderRegistry

/**
 * Settings, Channels, Holiday channels. Each holiday can be switched on, and is then filled from genres,
 * collections, hand-picked movies, playlists, or whole TV shows. Switching one on creates a shuffled, back-to-back
 * channel tagged with the holiday, so it only shows in that holiday's window; switching it off deletes the channel.
 */
@HiltViewModel
class HolidaysViewModel @Inject constructor(
    private val registry: ProviderRegistry,
    private val repository: ChannelRepository,
    private val clock: Clock,
) : ViewModel() {
    enum class Mode(val label: String, val hint: String) {
        GENRES("Genres", "Every movie in the genres you pick. Grows as you add movies."),
        COLLECTIONS("Collections", "The collections you pick from your server."),
        SELECTION("Selection", "Exactly the movies you pick."),
        PLAYLISTS("Playlists", "The playlists you pick from your server, including holiday TV episodes."),
        SHOWS("TV shows", "Whole TV series you pick from your server."),
    }

    /**
     * One choice in a picker: a genre, a collection, a movie, a playlist, or a TV show.
     * [key] is unique within the list.
     */
    data class Option(val key: String, val label: String, val detail: String?)

    sealed interface Step {
        data object List : Step
        data class ChooseMode(val holiday: Holiday) : Step
        data class Loading(val holiday: Holiday) : Step
        data class Pick(
            val holiday: Holiday,
            val mode: Mode,
            val options: kotlin.collections.List<Option>,
            val picked: Set<String>,
            /** The channel number; holiday channels for different holidays can share one. */
            val number: Int,
            /** Why [number] cannot be used, or null. */
            val numberProblem: String? = null,
        ) : Step
        data class Working(val holiday: Holiday) : Step
        data class Failed(val message: String) : Step
    }

    private val _step = MutableStateFlow<Step>(Step.List)
    val step: StateFlow<Step> = _step.asStateFlow()

    /** The holiday channels that exist, by holiday. */
    val channels: StateFlow<Map<Holiday, Channel>> = repository.channels
        .map { list -> list.mapNotNull { ch -> ch.holiday?.let { it to ch } }.toMap() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun today(): LocalDate = AppTime.local(clock.now()).date

    fun open(holiday: Holiday) {
        _step.value = Step.ChooseMode(holiday)
    }

    fun back() {
        _step.update { s -> if (s is Step.Pick) Step.ChooseMode(s.holiday) else Step.List }
    }

    fun turnOff(holiday: Holiday) {
        val ch = channels.value[holiday] ?: return
        _step.value = Step.Working(holiday)
        viewModelScope.launch {
            runCatching { repository.delete(ch.id) }
            _step.value = Step.List
        }
    }

    fun choose(holiday: Holiday, mode: Mode) {
        _step.value = Step.Loading(holiday)
        viewModelScope.launch {
            _step.value = when (val r = library()) {
                is Outcome.Failure -> Step.Failed(r.error.message)
                is Outcome.Success -> {
                    val number = channels.value[holiday]?.number ?: DEFAULT_NUMBER
                    checkNumber(Step.Pick(holiday, mode, HolidaysOps.options(r.value, mode), emptySet(), number))
                }
            }
        }
    }

    private var numberCheckJob: Job? = null

    fun changeNumber(delta: Int) {
        val s = _step.value as? Step.Pick ?: return
        val updated = s.copy(number = (s.number + delta).coerceIn(1, MAX_NUMBER))
        _step.value = updated
        numberCheckJob?.cancel()
        numberCheckJob = viewModelScope.launch {
            val checked = checkNumber(updated)
            _step.update { cur -> if (cur is Step.Pick && cur.number == checked.number) checked else cur }
        }
    }

    /** A regular channel on the number blocks it; another holiday's channel does not. */
    private suspend fun checkNumber(s: Step.Pick): Step.Pick {
        val existing = channels.value[s.holiday]
        val taken = repository.numberTaken(s.number, existing?.id, s.holiday)
        return s.copy(numberProblem = if (taken) "Channel ${s.number} is taken by a regular channel." else null)
    }

    fun toggle(key: String) {
        _step.update { s -> if (s is Step.Pick) s.copy(picked = if (key in s.picked) s.picked - key else s.picked + key) else s }
    }

    fun create() {
        val s = _step.value as? Step.Pick ?: return
        if (s.picked.isEmpty() || s.numberProblem != null) return
        val scan = cached ?: return
        _step.value = Step.Working(s.holiday)
        viewModelScope.launch {
            val existing = channels.value[s.holiday]
            val source = HolidaysOps.sourceFor(scan, s.mode, s.picked)
            val r = if (existing != null) {
                repository.replaceSource(existing, s.number, source)
            } else {
                repository.create(
                    s.number, s.holiday.label, source, OrderingMode.SHUFFLE, null,
                    ChannelIcon.Glyph(GLYPH.getValue(s.holiday)), null, s.holiday,
                )
            }
            _step.value = when (r) {
                is Outcome.Success -> Step.List
                is Outcome.Failure -> Step.Failed(r.error.message)
            }
        }
    }

    // ---- The library, read once per visit ----

    private var cached: HolidaysOps.Scan? = null

    private suspend fun library(): Outcome<HolidaysOps.Scan> {
        cached?.let { return Outcome.Success(it) }
        val provider = registry.primary
            ?: return Outcome.Failure(net.clickarr.core.common.ClickarrError.Invalid("No server connected"))
        return HolidaysOps.load(provider).also { result ->
            if (result is Outcome.Success) cached = result.value
        }
    }

    private companion object {
        const val DEFAULT_NUMBER = 100
        const val MAX_NUMBER = 9_999
        val GLYPH = mapOf(
            Holiday.VALENTINES to "heart",
            Holiday.EASTER to "egg",
            Holiday.HALLOWEEN to "ghost",
            Holiday.THANKSGIVING to "drumstick",
            Holiday.CHRISTMAS to "tree-pine",
        )
    }
}
