package net.clickarr

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.clickarr.core.model.ChannelGroup
import net.clickarr.data.ChannelGroupRepository
import net.clickarr.data.ChannelRepository
import kotlinx.datetime.Instant
import net.clickarr.core.common.Clock
import net.clickarr.data.DevicePrefs
import net.clickarr.data.TimeSync
import net.clickarr.data.HouseholdService
import net.clickarr.data.LineupRefresher
import net.clickarr.data.ProviderRegistry

/** App-level state: are providers loaded, is a server connected, are there channels. Drives the start route. */
@HiltViewModel
class AppViewModel @Inject constructor(
    private val registry: ProviderRegistry,
    private val household: HouseholdService,
    channels: ChannelRepository,
    groupRepo: ChannelGroupRepository,
    prefs: DevicePrefs,
    timeSync: TimeSync,
    private val refresher: LineupRefresher,
    private val clock: Clock,
) : ViewModel() {
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** Set synchronously before [_ready] so startup never races an async StateFlow collector into Routes.SETUP. */
    private val _hasServer = MutableStateFlow(false)
    val hasServer: StateFlow<Boolean> = _hasServer.asStateFlow()

    val channelCount: StateFlow<Int> = channels.channels.map { it.size }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val uiScale: StateFlow<Float> = prefs.uiScale.stateIn(viewModelScope, SharingStarted.Eagerly, DevicePrefs.DEFAULT_UI_SCALE)
    val theme: StateFlow<String> = combine(prefs.theme, prefs.cable80sMode) { base, cable80s ->
        when {
            cable80s -> DevicePrefs.THEME_CABLE_80S
            base == DevicePrefs.THEME_CABLE_80S -> DevicePrefs.DEFAULT_THEME
            else -> base
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DevicePrefs.DEFAULT_THEME)
    val favoritesTab: StateFlow<Boolean> = prefs.favoritesTab.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Named channel groups, in display order. Empty until the first list arrives. */
    val groups: StateFlow<List<ChannelGroup>> = groupRepo.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether any channel existed when the app came up; decides the first screen. */
    private val _hadChannelsAtStart = MutableStateFlow(false)
    val hadChannelsAtStart: StateFlow<Boolean> = _hadChannelsAtStart.asStateFlow()

    fun now(): Instant = clock.now()

    init {
        timeSync.start(viewModelScope)
        viewModelScope.launch {
            registry.providers.collect { _hasServer.value = it.isNotEmpty() }
        }
        viewModelScope.launch {
            registry.load()
            _hasServer.value = registry.providers.value.isNotEmpty()
            _hadChannelsAtStart.value = channels.channels.first().isNotEmpty()
            _ready.value = true
            household.start()
            refresher.start(viewModelScope)
        }
    }
}
