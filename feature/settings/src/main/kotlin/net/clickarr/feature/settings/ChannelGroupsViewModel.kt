package net.clickarr.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroup
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.core.model.ChannelId
import net.clickarr.data.ChannelGroupRepository
import net.clickarr.data.ChannelRepository

/** Settings, Channels, Channel groups: named mood views over the channels this TV already has. */
@HiltViewModel
class ChannelGroupsViewModel @Inject constructor(
    private val groupRepo: ChannelGroupRepository,
    private val channelRepo: ChannelRepository,
) : ViewModel() {
    val groups: StateFlow<List<ChannelGroup>> =
        groupRepo.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /**
     * Enabled channels in channel-number order, the same list Settings, Channels shows. Holiday channels
     * stay in the list outside their season so a group can include them before they return to the guide.
     */
    val channels: StateFlow<List<Channel>> = channelRepo.channels
        .map { incoming -> incoming.filter { it.enabled }.sortedBy { it.number } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    private val _error = MutableStateFlow<String?>(null)

    /** The latest group action that failed, or null. The next action clears it. */
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Creates [name] and, on success, calls [onCreated] so the checklist for that group can open. */
    fun create(name: String, onCreated: (ChannelGroupId) -> Unit) {
        runOutcome(block = { groupRepo.create(name) }) { created -> onCreated(created.id) }
    }

    fun rename(id: ChannelGroupId, name: String) {
        runOutcome(block = { groupRepo.rename(id, name) })
    }

    fun toggleMember(id: ChannelGroupId, channelId: ChannelId) {
        runOutcome(block = { groupRepo.toggleMember(id, channelId) })
    }

    /** Removes the group and, on success, calls [onDeleted]. */
    fun delete(id: ChannelGroupId, onDeleted: () -> Unit) {
        runOutcome(block = { groupRepo.delete(id) }) { onDeleted() }
    }

    fun clearError() {
        _error.value = null
    }

    private fun <T> runOutcome(block: suspend () -> Outcome<T>, onSuccess: ((T) -> Unit)? = null) {
        viewModelScope.launch {
            _error.value = null
            when (val result = block()) {
                is Outcome.Success -> onSuccess?.invoke(result.value)
                is Outcome.Failure -> _error.value = result.error.message
            }
        }
    }

    private companion object {
        const val STOP_MS = 5_000L
    }
}
