package net.clickarr.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.clickarr.data.StudioServer

/**
 * Settings, Channels: controls the opt-in LAN Channel Studio web manager.
 * Intentionally does not stop on screen exit or ViewModel clear so viewers can watch TV while
 * editing channels from a phone or laptop until they stop Studio or 30 minutes of inactivity elapse.
 */
@HiltViewModel
class StudioViewModel @Inject constructor(
    private val server: StudioServer,
) : ViewModel() {
    val state: StateFlow<StudioServer.State> = server.state

    fun toggle() {
        if (server.state.value is StudioServer.State.Running) {
            server.stop()
            return
        }
        viewModelScope.launch { server.start() }
    }
}
