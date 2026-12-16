package net.clickarr.feature.settings

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import net.clickarr.core.common.Clock
import net.clickarr.core.common.DiagnosticsReport
import net.clickarr.core.common.Log
import net.clickarr.core.common.LogEntry
import net.clickarr.core.common.LogFilter
import net.clickarr.core.common.filterLogs
import net.clickarr.core.scheduling.SCHEDULER_VERSION
import net.clickarr.core.scheduling.ScheduleStrategy
import net.clickarr.core.secrets.SecretStore
import net.clickarr.data.ChannelRepository
import net.clickarr.data.DevicePrefs
import net.clickarr.data.DiagnosticsServer
import net.clickarr.data.ProviderRegistry

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val registry: ProviderRegistry,
    private val channels: ChannelRepository,
    private val prefs: DevicePrefs,
    private val secrets: SecretStore,
    private val strategy: ScheduleStrategy,
    private val clock: Clock,
    private val server: DiagnosticsServer,
) : ViewModel() {
    enum class Tab { LOGS, SYSTEM }

    data class SummaryBlock(val id: String, val title: String, val lines: List<String>)

    data class UiState(
        val tab: Tab = Tab.LOGS,
        val filter: LogFilter = LogFilter.ALL,
        val query: String = "",
        val entries: List<LogEntry> = emptyList(),
        val summaryBlocks: List<SummaryBlock> = emptyList(),
    ) {
        val visibleEntries: List<LogEntry>
            get() = filterLogs(entries, filter, query, newestFirst = true)

        fun countFor(candidate: LogFilter): Int = entries.count { candidate.matches(it) }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val shareState: StateFlow<DiagnosticsServer.State> = server.state

    fun refresh() {
        viewModelScope.launch {
            val now = clock.now()
            val blocks = buildSummaryBlocks(now)
            val entries = Log.recentEntries()
            _state.update { it.copy(entries = entries, summaryBlocks = blocks) }
        }
    }

    fun selectFilter(filter: LogFilter) {
        _state.update { it.copy(tab = Tab.LOGS, filter = filter) }
    }

    fun selectSystem() {
        _state.update { it.copy(tab = Tab.SYSTEM) }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun toggleSharing() {
        if (server.state.value is DiagnosticsServer.State.Running) {
            server.stop()
            return
        }
        viewModelScope.launch {
            val name = prefs.deviceNameNow().ifBlank { "Clickarr TV" }
            server.start(name) { buildReport() }
        }
    }

    fun stopSharing() {
        server.stop()
    }

    override fun onCleared() {
        server.stop()
        super.onCleared()
    }

    private suspend fun buildReport(): DiagnosticsReport {
        val now = clock.now()
        val blocks = buildSummaryBlocks(now)
        val summaryLines = blocks.flatMap { block -> listOf(block.title) + block.lines + "" }
        return DiagnosticsReport(summary = summaryLines, entries = Log.recentEntries(), generatedAt = now)
    }

    private suspend fun buildSummaryBlocks(now: Instant): List<SummaryBlock> {
        channels.applyPendingCutovers()
        val servers = registry.providers.value.values.map { it.server }
        val deviceLines = buildList {
            add("time (UTC)        $now")
            add("device id         ${prefs.deviceId}")
            val device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            add("device            $device")
            add("scheduler version $SCHEDULER_VERSION")
            add("secret store      ${if (secrets.usingSoftwareKey) "software key (Keystore unavailable)" else "Android Keystore"}")
            servers.forEach { add("server            ${it.name} ${it.baseUrl} v${it.version ?: "?"} id=${it.serverIdentity}") }
            add("playback note     Mid-stream drops: filter Playback or Warnings & errors for Media3 and Tune.")
        }
        val channelBlocks = channels.all().map { ch ->
            val lineup = channels.lineup(ch.lineup)
            val extras = channels.extraLineups(ch)
            val airing = lineup?.let { strategy.airingAt(ch, it, now, extras) }
            val lines = buildList {
                val hash = lineup?.contentHash?.take(12) ?: "-"
                add("lineup ${ch.lineup.value.take(8)} entries=${lineup?.entries?.size ?: 0} hash=$hash")
                add("anchor ${ch.anchor} order=${ch.order} rounding=${ch.slotRounding} seed=${ch.seed}")
                if (airing != null) {
                    val sub = airing.entry.subtitle ?: ""
                    add("now    cycle=${airing.cycle} index=${airing.indexInCycle} ${airing.entry.title} / $sub")
                    add("slot   ${airing.start} .. ${airing.end}  elapsed=${now - airing.start}")
                } else {
                    add("now    nothing airing")
                }
                ch.pendingLineup?.let { add("pending ${it.value.take(8)} at ${ch.pendingAt}") }
            }
            SummaryBlock(id = "ch-${ch.id.value}", title = "Channel ${ch.number} ${ch.name}", lines = lines)
        }
        return listOf(SummaryBlock(id = "device", title = "Device & servers", lines = deviceLines)) + channelBlocks
    }
}
