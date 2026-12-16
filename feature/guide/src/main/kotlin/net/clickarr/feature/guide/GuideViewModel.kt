package net.clickarr.feature.guide

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import net.clickarr.core.common.AppTime
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Log
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.inSeason
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.LineupSnapshotId
import net.clickarr.core.scheduling.ScheduleStrategy
import net.clickarr.data.ChannelGroupRepository
import net.clickarr.data.ChannelRepository
import net.clickarr.data.DevicePrefs
import net.clickarr.provider.api.ArtworkSize
import net.clickarr.data.ProviderRegistry
import net.clickarr.core.model.ArtworkRef
import net.clickarr.core.model.Episode
import net.clickarr.core.model.MediaItem
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Movie
import net.clickarr.core.model.Season
import net.clickarr.core.model.Show
import net.clickarr.core.model.Video
import kotlinx.coroutines.Job

/**
 * Builds the guide window (proposal 11.1): from the previous half-hour boundary before now, for a
 * few hours, for every channel. Recomputed when channels change and once a minute for the now-line.
 */
@HiltViewModel
class GuideViewModel @Inject constructor(
    private val repository: ChannelRepository,
    private val groupRepo: ChannelGroupRepository,
    private val strategy: ScheduleStrategy,
    private val clock: Clock,
    private val prefs: DevicePrefs,
    private val registry: ProviderRegistry,
) : ViewModel() {
    @Immutable
    data class Row(val channel: Channel, val airings: List<Airing>)

    @Immutable
    data class Window(
        val from: Instant,
        val to: Instant,
        val now: Instant,
        val rows: List<Row>,
        val currentChannelId: String?,
        val favorites: Set<String>,
        val groups: List<ChannelGroup> = emptyList(),
    )

    private data class GuideSources(
        val channels: List<Channel>,
        val favorites: Set<String>,
        val hours: Int,
        val groups: List<ChannelGroup>,
    )

    private val _window = MutableStateFlow<Window?>(null)
    val window: StateFlow<Window?> = _window.asStateFlow()

    /** What the preview card shows for the focused program: synopsis, original air/release date, rating, and thumbnail. */
    @Immutable
    data class Preview(
        val ref: MediaRef,
        val summary: String?,
        val thumbUrl: String?,
        val airDate: LocalDate? = null,
        val year: Int? = null,
        val contentRating: String? = null,
        val isEpisode: Boolean = false,
        val artist: String? = null,
    )

    fun artUrl(ref: ArtworkRef): String? = registry.get(ref.provider)?.artworkUrl(ref, ArtworkSize.LOGO)

    fun now(): Instant = clock.now()

    private val _preview = MutableStateFlow<Preview?>(null)
    val preview: StateFlow<Preview?> = _preview.asStateFlow()
    private val previews = object : LinkedHashMap<MediaRef, Preview>(PREVIEW_CACHE, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MediaRef, Preview>?) = size > PREVIEW_CACHE
    }
    private var previewJob: Job? = null

    /** Called as focus moves; waits a moment so a fast scroll does not fire a request per cell. */
    fun focus(airing: Airing) {
        val ref = airing.entry.ref
        previewJob?.cancel()
        val cached = previews[ref]
        if (cached != null) {
            _preview.value = cached
            return
        }
        _preview.value = null
        previewJob = viewModelScope.launch {
            delay(PREVIEW_DEBOUNCE_MS)
            val provider = registry.get(ref.provider) ?: return@launch
            val item = (provider.items(listOf(ref)) as? Outcome.Success)?.value?.firstOrNull() ?: return@launch
            val preview = buildPreview(ref, item, provider)
            previews[ref] = preview
            _preview.value = preview
        }
    }

    private fun buildPreview(
        ref: MediaRef,
        item: MediaItem,
        provider: net.clickarr.provider.api.MediaProvider,
    ): Preview {
        val summary = when (item) {
            is Episode -> item.summary
            is Movie -> item.summary
            is Show -> item.summary
            is Video -> item.summary ?: listOfNotNull(item.artist, item.album)
                .takeIf { it.isNotEmpty() }
                ?.joinToString(" · ")
            is Season -> null
        }
        val airDate = when (item) {
            is Episode -> item.airDate
            is Movie -> item.airDate
            is Video -> item.airDate
            is Show, is Season -> null
        }
        val art = item.artwork.thumb ?: item.artwork.poster
        return Preview(
            ref = ref,
            summary = summary,
            thumbUrl = art?.let { provider.artworkUrl(it, ArtworkSize.THUMB) },
            airDate = airDate,
            year = item.year,
            contentRating = item.contentRating,
            isEpisode = item is Episode,
            artist = (item as? Video)?.artist,
        )
    }

    private val lineups = HashMap<LineupSnapshotId, LineupSnapshot>()

    init {
        val ticks = flow {
            while (true) {
                emit(Unit)
                delay(MINUTE_MS)
            }
        }
        viewModelScope.launch {
            combine(
                repository.channels,
                repository.favorites,
                prefs.guideHours,
                groupRepo.observe(),
                ticks,
            ) { channels, favorites, hours, groups, _ ->
                GuideSources(channels, favorites.map { it.value }.toSet(), hours, groups)
            }.collectLatest { sources ->
                rebuild(sources.channels, sources.favorites, sources.hours, sources.groups)
            }
        }
    }

    private suspend fun rebuild(
        channels: List<Channel>,
        favorites: Set<String>,
        hours: Int,
        groups: List<ChannelGroup>,
    ) {
        val now = clock.now()
        val from = floorToHalfHour(now)
        val to = from + hours.hours
        val today = AppTime.local(now).date
        val visible = channels.filter { it.inSeason(today) }.sortedBy { it.number }
        val activeIds = visible.map { it.lineup }.toSet()
        lineups.keys.retainAll(activeIds)
        val resolved = visible.map { ch ->
            val base = lineups[ch.lineup] ?: repository.lineup(ch.lineup)?.also { lineups[ch.lineup] = it }
            val extras = repository.extraLineups(ch)
            Triple(ch, base, extras)
        }
        val rows = withContext(Dispatchers.Default) {
            resolved.map { (ch, lineup, extras) ->
                Row(ch, lineup?.let { strategy.airingsBetween(ch, it, from, to, extras) } ?: emptyList())
            }
        }
        val currentId = prefs.lastChannelId.first()
        _window.value = Window(from, to, now, rows, currentId, favorites, groups)
    }

    fun toggleFavorite(id: ChannelId) {
        viewModelScope.launch {
            val favorites = _window.value?.favorites.orEmpty()
            runCatching { repository.setFavorite(id, id.value !in favorites) }
                .onFailure { Log.w(TAG) { "could not update favorite: ${it.message}" } }
        }
    }

    /** Adds or removes [channelId] from [groupId]. The guide drops the row when that group is the open filter. */
    fun toggleGroupMember(groupId: ChannelGroupId, channelId: ChannelId) {
        viewModelScope.launch {
            val result = groupRepo.toggleMember(groupId, channelId)
            if (result is Outcome.Failure) Log.w(TAG) { "could not update group: ${result.error.message}" }
        }
    }

    fun tune(channel: Channel, then: () -> Unit) {
        viewModelScope.launch {
            prefs.setLastChannelId(channel.id.value)
            then()
        }
    }

    private fun floorToHalfHour(t: Instant): Instant {
        val tz = AppTime.zone
        val local = t.toLocalDateTime(tz)
        val minute = if (local.minute < 30) 0 else 30
        return LocalDateTime(local.date, LocalTime(local.hour, minute)).toInstant(tz)
    }

}

private const val TAG = "Guide"
private const val MINUTE_MS = 60_000L
private const val PREVIEW_CACHE = 200
private const val PREVIEW_DEBOUNCE_MS = 250L
private const val LOAD_FACTOR = 0.75f
