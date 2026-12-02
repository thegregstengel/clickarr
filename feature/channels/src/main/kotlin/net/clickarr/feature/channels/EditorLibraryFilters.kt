package net.clickarr.feature.channels

import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef

/**
 * Year range, collection exclusion, and bulk title selection for the Library picker.
 * Kept out of [EditorLibraryOps] so that object stays under the function limit.
 */
internal object EditorLibraryFilters {
    fun apply(step: EditorStep.PickLibrary, action: LibraryUiAction): EditorStep.PickLibrary = when (action) {
        LibraryUiAction.OpenYears -> EditorLibraryOps.openPane(step, LibraryPane.YEARS)
        LibraryUiAction.OpenExcludeCollections -> EditorLibraryOps.openPane(step, LibraryPane.EXCLUDE_COLLECTIONS)
        is LibraryUiAction.SetYearFrom -> updateDraft(step, LibraryPane.YEARS) { it.copy(yearFrom = clampYear(action.year)) }
        is LibraryUiAction.SetYearTo -> updateDraft(step, LibraryPane.YEARS) { it.copy(yearTo = clampYear(action.year)) }
        is LibraryUiAction.ToggleExcludeCollection -> toggleExclude(step, action.ref)
        LibraryUiAction.SelectAllVisible -> selectVisible(step)
        LibraryUiAction.ClearSelection -> clearSelected(step)
        else -> step
    }

    fun hasRangeOrExclusion(filter: MediaFilter): Boolean =
        filter.yearFrom != null || filter.yearTo != null || filter.excludeCollections.isNotEmpty()

    /** A missing year fails when either bound is set, the same rule the providers use when resolving a library. */
    fun yearMatches(title: LibraryTitle, filter: MediaFilter): Boolean {
        if (!yearBounded(filter)) return true
        val year = title.year ?: return false
        return withinFrom(year, filter.yearFrom) && withinTo(year, filter.yearTo)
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

    private fun selectVisible(step: EditorStep.PickLibrary): EditorStep.PickLibrary {
        if (step.pane != LibraryPane.MAIN) return step
        val adding = step.titles.filter { EditorLibraryOps.titleMatches(it, step.filter) }.map { it.ref }
        return step.copy(selected = step.selected + adding)
    }

    private fun clearSelected(step: EditorStep.PickLibrary): EditorStep.PickLibrary {
        if (step.pane != LibraryPane.MAIN) return step
        return step.copy(selected = emptySet())
    }

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2030
}
