package net.clickarr.feature.channels

import kotlin.time.Duration
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.Collection
import net.clickarr.core.model.EpisodeRuns
import net.clickarr.core.model.FillerConfig
import net.clickarr.core.model.Library
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource

/** How content is picked under a library on the Custom channel screen. */
enum class ChannelMode(val label: String, val hint: String) {
    LIBRARY(
        "Library",
        "Filter and/or pick titles from this library. 0-9 / A-Z jump.",
    ),
    COLLECTION("Collections", "A collection from this library, in its order."),
    PLAYLIST("Playlists", "A playlist from your server, in its order."),
    RECENTLY_ADDED("Recently added", "Latest additions from this library, updated automatically."),
}

/** One title in the Library picker list. */
@Suppress("LongParameterList")
data class LibraryTitle(
    val ref: MediaRef,
    val title: String,
    val year: Int?,
    val genres: List<String>,
    /** Extra line under the title, e.g. episode count for a show. */
    val detail: String? = null,
    val contentRating: String? = null,
    val studio: String? = null,
    val network: String? = null,
    val labels: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
)

/** Sub-screen on the Library picker: the title list, or a filter pane with Apply. */
enum class LibraryPane {
    MAIN,
    GENRES,
    DECADES,
    RATINGS,
    YEARS,
    EXCLUDE_COLLECTIONS,
    NETWORKS,
    STUDIOS,
    LABELS,
    RUNTIME,
}

sealed interface EditorStep {
    data object Loading : EditorStep
    data class ChooseLibrary(val libraries: List<Library>) : EditorStep
    data class ChooseMode(val library: Library, val modes: List<ChannelMode>) : EditorStep
    /**
     * Library content step. [pane] is MAIN for the title list, or a filter pane with Apply.
     * [draftFilter] holds in-progress edits on those panes until Apply.
     * [collections] are the library's collections, used to exclude titles. Empty if that list could not be loaded.
     */
    @Suppress("LongParameterList")
    data class PickLibrary(
        val library: Library,
        val genres: List<String>,
        val decades: List<Int>,
        val contentRatings: List<String>,
        val filter: MediaFilter,
        val titles: List<LibraryTitle>,
        val selected: Set<MediaRef> = emptySet(),
        val pane: LibraryPane = LibraryPane.MAIN,
        val draftFilter: MediaFilter? = null,
        val collections: List<Collection> = emptyList(),
        val query: String = "",
        val networks: List<String> = emptyList(),
        val studios: List<String> = emptyList(),
        val labels: List<String> = emptyList(),
    ) : EditorStep
    data class PickCollection(
        val library: Library,
        val collections: List<Collection>,
        /** Checked rows. One entry when editing or appending; empty until the user picks in create mode. */
        val selected: Set<MediaRef> = emptySet(),
        /** False while editing, appending, or replacing a source, so one click still chooses a single row. */
        val bulkAllowed: Boolean = true,
    ) : EditorStep
    data class PickPlaylist(
        val library: Library,
        val playlists: List<Playlist>,
        /** Checked rows. One entry when editing or appending; empty until the user picks in create mode. */
        val selected: Set<MediaRef> = emptySet(),
        /** False while editing, appending, or replacing a source, so one click still chooses a single row. */
        val bulkAllowed: Boolean = true,
    ) : EditorStep
    data class Details(val draft: EditorDraft) : EditorStep
    /**
     * Sources combined into one channel. Opened from Edit Selections when the channel is already a
     * union, from Review sources on create, and after Add source. Done returns to [Details].
     * Back returns to [Details], except when Back on create Details opened this list: that next
     * Back returns to the library list.
     */
    data class ReviewSources(
        val draft: EditorDraft,
        val items: List<SourceItem>,
        val problem: String? = null,
    ) : EditorStep
    data class Saving(
        val name: String,
        val building: Boolean = true,
        val message: String = "Saving...",
    ) : EditorStep
    data class Saved(val name: String, val number: Int) : EditorStep
    /** Channels created together from collections or playlists, and the names that could not be saved. */
    data class BulkResult(val created: Int, val failures: List<String>) : EditorStep
    data class Failed(val message: String) : EditorStep
    /** The channel is gone (deleted); leave the editor. */
    data object Closed : EditorStep
}

@Suppress("LongParameterList")
data class EditorDraft(
    val source: ProgrammingSource,
    val suggestedName: String,
    val name: String,
    val number: Int,
    val order: OrderingMode = OrderingMode.SEQUENTIAL,
    val rounding: Duration? = null,
    val icon: ChannelIcon? = null,
    val runs: EpisodeRuns? = null,
    val filler: FillerConfig? = null,
    val schedule: ChannelSchedule? = null,
    /** Set when editing an existing channel. */
    val editing: Channel? = null,
    /** Why the last Save did not go through, shown by the form. */
    val problem: String? = null,
)

/** One programming source as a row in the combined-channel list. */
data class SourceItem(
    val source: ProgrammingSource,
    val label: String,
    val detail: String?,
)

/** Buttons and row actions on [EditorStep.ReviewSources]. One entry point keeps the ViewModel small. */
sealed interface SourcesUiAction {
    data object AddSource : SourcesUiAction
    data class EditSource(val index: Int) : SourcesUiAction
    data class RemoveSource(val index: Int) : SourcesUiAction
    data object Done : SourcesUiAction

    /** Create Details: open the source list for a combined channel. */
    data object OpenReview : SourcesUiAction
}

enum class EditAction { REFRESH_LINEUP, DELETE, RESTART_EPISODE_ONE }

fun modesFor(): List<ChannelMode> = listOf(
    ChannelMode.LIBRARY,
    ChannelMode.COLLECTION,
    ChannelMode.PLAYLIST,
    ChannelMode.RECENTLY_ADDED,
)

/** Picker mode for an existing channel's source, or null when Edit Selections cannot open it (a union or recently added). */
fun modeFor(source: ProgrammingSource): ChannelMode? = when (source) {
    is ProgrammingSource.Library, is ProgrammingSource.Shows, is ProgrammingSource.Explicit -> ChannelMode.LIBRARY
    is ProgrammingSource.Collection -> ChannelMode.COLLECTION
    is ProgrammingSource.Playlist -> ChannelMode.PLAYLIST
    is ProgrammingSource.Union, is ProgrammingSource.RecentlyAdded -> null
}

fun EditorStep.libraryOrNull(): Library? = when (this) {
    is EditorStep.PickLibrary -> library
    is EditorStep.PickCollection -> library
    is EditorStep.PickPlaylist -> library
    is EditorStep.ChooseMode -> library
    else -> null
}
