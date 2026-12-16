package net.clickarr.feature.channels

import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef

/**
 * Year range, runtime, network/studio/label filters, collection exclusion, search query, and bulk
 * title selection for the Library picker. Kept out of [EditorLibraryOps] for detekt limits.
 */
internal object EditorLibraryFilters {
    fun apply(step: EditorStep.PickLibrary, action: LibraryUiAction): EditorStep.PickLibrary = when (action) {
        is LibraryUiAction.SetQuery -> if (step.pane == LibraryPane.MAIN) step.copy(query = action.query) else step
        LibraryUiAction.SelectAllVisible -> selectVisible(step)
        LibraryUiAction.ClearSelection -> clearSelected(step)
        else -> applyOpenPane(step, action) ?: applyDraftAction(step, action)
    }

    private fun applyOpenPane(step: EditorStep.PickLibrary, action: LibraryUiAction): EditorStep.PickLibrary? = when (action) {
        LibraryUiAction.OpenYears -> EditorLibraryOps.openPane(step, LibraryPane.YEARS)
        LibraryUiAction.OpenExcludeCollections -> EditorLibraryOps.openPane(step, LibraryPane.EXCLUDE_COLLECTIONS)
        LibraryUiAction.OpenNetworks -> EditorLibraryOps.openPane(step, LibraryPane.NETWORKS)
        LibraryUiAction.OpenStudios -> EditorLibraryOps.openPane(step, LibraryPane.STUDIOS)
        LibraryUiAction.OpenLabels -> EditorLibraryOps.openPane(step, LibraryPane.LABELS)
        LibraryUiAction.OpenRuntime -> EditorLibraryOps.openPane(step, LibraryPane.RUNTIME)
        else -> null
    }

    private fun applyDraftAction(step: EditorStep.PickLibrary, action: LibraryUiAction): EditorStep.PickLibrary = when (action) {
        is LibraryUiAction.SetYearFrom -> updateDraft(step, LibraryPane.YEARS) { it.copy(yearFrom = clampYear(action.year)) }
        is LibraryUiAction.SetYearTo -> updateDraft(step, LibraryPane.YEARS) { it.copy(yearTo = clampYear(action.year)) }
        is LibraryUiAction.ToggleExcludeCollection -> toggleExclude(step, action.ref)
        is LibraryUiAction.ToggleNetwork -> updateDraft(step, LibraryPane.NETWORKS) {
            it.copy(networks = toggleCaseInsensitive(it.networks, action.network))
        }
        is LibraryUiAction.ToggleStudio -> updateDraft(step, LibraryPane.STUDIOS) {
            it.copy(studios = toggleCaseInsensitive(it.studios, action.studio))
        }
        is LibraryUiAction.ToggleLabel -> updateDraft(step, LibraryPane.LABELS) {
            it.copy(labels = toggleCaseInsensitive(it.labels, action.label))
        }
        is LibraryUiAction.SetRuntimeBucket -> updateDraft(step, LibraryPane.RUNTIME) {
            it.copy(minRuntimeMinutes = action.min, maxRuntimeMinutes = action.max)
        }
        else -> step
    }

    fun hasRangeOrExclusion(filter: MediaFilter): Boolean =
        filter.yearFrom != null ||
            filter.yearTo != null ||
            filter.excludeCollections.isNotEmpty() ||
            filter.minRuntimeMinutes != null ||
            filter.maxRuntimeMinutes != null

    /** A missing year fails when either bound is set, the same rule the providers use when resolving a library. */
    fun yearMatches(title: LibraryTitle, filter: MediaFilter): Boolean {
        if (!yearBounded(filter)) return true
        val year = title.year ?: return false
        return withinFrom(year, filter.yearFrom) && withinTo(year, filter.yearTo)
    }

    /** Inclusive runtime bounds in minutes; missing runtime fails when either bound is set. */
    fun runtimeMatches(title: LibraryTitle, filter: MediaFilter): Boolean {
        val min = filter.minRuntimeMinutes
        val max = filter.maxRuntimeMinutes
        if (min == null && max == null) return true
        val runtime = title.runtimeMinutes ?: return false
        return (min == null || runtime >= min) && (max == null || runtime <= max)
    }

    /** Compact runtime summary for chip labels and suggested channel names. */
    fun runtimeSpan(filter: MediaFilter): String? {
        val min = filter.minRuntimeMinutes
        val max = filter.maxRuntimeMinutes
        return when {
            min == null && max == null -> null
            min == null && max != null -> if (max == SHORT_MAX_MINUTES) "< 30m" else "≤ ${max}m"
            min != null && max == null -> "${min}m+"
            else -> "$min–${max}m"
        }
    }

    /** True when Apply on the Years pane would store a start year after the end year. */
    fun yearsInverted(filter: MediaFilter?): Boolean {
        val from = filter?.yearFrom ?: return false
        val to = filter.yearTo ?: return false
        return from > to
    }

    private fun yearBounded(filter: MediaFilter): Boolean = filter.yearFrom != null || filter.yearTo != null

    private fun withinFrom(year: Int, from: Int?): Boolean = from == null || year >= from

    private fun withinTo(year: Int, to: Int?): Boolean = to == null || year <= to

    private fun clampYear(year: Int?): Int? = year?.coerceIn(MIN_YEAR, MAX_YEAR)

    private fun updateDraft(
        step: EditorStep.PickLibrary,
        pane: LibraryPane,
        transform: (MediaFilter) -> MediaFilter,
    ): EditorStep.PickLibrary {
        if (step.pane != pane) return step
        val draft = step.draftFilter ?: step.filter
        return step.copy(draftFilter = transform(draft))
    }

    private fun toggleExclude(step: EditorStep.PickLibrary, ref: MediaRef): EditorStep.PickLibrary =
        updateDraft(step, LibraryPane.EXCLUDE_COLLECTIONS) { draft ->
            val current = draft.excludeCollections
            val next = if (ref in current) current - ref else current + ref
            draft.copy(excludeCollections = next)
        }

    private fun toggleCaseInsensitive(current: Set<String>, value: String): Set<String> {
        val existing = current.firstOrNull { it.equals(value, ignoreCase = true) }
        return if (existing != null) current - existing else current + value
    }

    private fun selectVisible(step: EditorStep.PickLibrary): EditorStep.PickLibrary {
        if (step.pane != LibraryPane.MAIN) return step
        val adding = step.titles
            .filter { EditorLibraryOps.titleMatches(it, step.filter) && EditorLibraryOps.queryMatches(it, step.query) }
            .map { it.ref }
        return step.copy(selected = step.selected + adding)
    }

    private fun clearSelected(step: EditorStep.PickLibrary): EditorStep.PickLibrary {
        if (step.pane != LibraryPane.MAIN) return step
        return step.copy(selected = emptySet())
    }

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2030
    private const val SHORT_MAX_MINUTES = 29
}
