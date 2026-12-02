package net.clickarr.feature.channels

import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Collection
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource

/** Row actions for the collection and playlist pickers. One ViewModel entry point keeps the class small. */
sealed interface CatalogUiAction {
    data class Toggle(val ref: MediaRef) : CatalogUiAction
    data object SelectAll : CatalogUiAction
    data object Clear : CatalogUiAction
    data object Confirm : CatalogUiAction
    data class ConfirmSingle(val ref: MediaRef) : CatalogUiAction
}

/** One collection or playlist that should become a channel, in list order. */
internal data class CatalogSelection(val source: ProgrammingSource, val name: String)

/** One collection or playlist row in the picker. */
internal data class CatalogRow(val ref: MediaRef, val name: String, val itemCount: Int?)

/**
 * Pure collection and playlist selection. [createMany] saves every item and keeps going after a failure
 * so channels that already succeeded stay saved.
 */
internal object EditorCatalogOps {
    fun applySelection(step: EditorStep, action: CatalogUiAction): EditorStep = when (step) {
        is EditorStep.PickCollection -> step.copy(
            selected = nextSelected(step.selected, step.collections.map { it.ref }, action),
        )
        is EditorStep.PickPlaylist -> step.copy(
            selected = nextSelected(step.selected, step.playlists.map { it.ref }, action),
        )
        else -> step
    }

    /** Selected rows in the order they appear on screen. */
    fun selectedItems(step: EditorStep): List<CatalogSelection> = when (step) {
        is EditorStep.PickCollection -> step.collections.filter { it.ref in step.selected }.map { item ->
            CatalogSelection(ProgrammingSource.Collection(item.ref), item.name)
        }
        is EditorStep.PickPlaylist -> step.playlists.filter { it.ref in step.selected }.map { item ->
            CatalogSelection(ProgrammingSource.Playlist(item.ref), item.name)
        }
        else -> emptyList()
    }

    /** The row for [ref] when this picker is a one-click edit. Null in create mode, where bulk selection is used. */
    fun singleItem(step: EditorStep, ref: MediaRef): CatalogSelection? = when (step) {
        is EditorStep.PickCollection -> oneItem(step.bulkAllowed, step.collections, ref, Collection::ref) { item ->
            CatalogSelection(ProgrammingSource.Collection(item.ref), item.name)
        }
        is EditorStep.PickPlaylist -> oneItem(step.bulkAllowed, step.playlists, ref, Playlist::ref) { item ->
            CatalogSelection(ProgrammingSource.Playlist(item.ref), item.name)
        }
        else -> null
    }

    /** Null for row toggles. Confirm and ConfirmSingle return the rows that should be created. */
    fun confirmed(step: EditorStep, action: CatalogUiAction): List<CatalogSelection>? = when (action) {
        CatalogUiAction.Confirm -> selectedItems(step)
        is CatalogUiAction.ConfirmSingle -> listOfNotNull(singleItem(step, action.ref))
        else -> null
    }

    suspend fun createMany(
        items: List<CatalogSelection>,
        onProgress: (done: Int, total: Int, name: String) -> Unit,
        createOne: suspend (CatalogSelection) -> Outcome<*>,
    ): EditorStep.BulkResult {
        var created = 0
        val failures = mutableListOf<String>()
        for ((index, item) in items.withIndex()) {
            onProgress(index + 1, items.size, item.name)
            when (val result = createOne(item)) {
                is Outcome.Success -> created++
                is Outcome.Failure -> failures += "${item.name}: ${result.error.message}"
            }
        }
        return EditorStep.BulkResult(created, failures)
    }

    private fun nextSelected(selected: Set<MediaRef>, all: List<MediaRef>, action: CatalogUiAction): Set<MediaRef> =
        when (action) {
            is CatalogUiAction.Toggle -> if (action.ref in selected) selected - action.ref else selected + action.ref
            CatalogUiAction.SelectAll -> all.toSet()
            CatalogUiAction.Clear -> emptySet()
            else -> selected
        }

    private fun <T> oneItem(
        bulkAllowed: Boolean,
        items: List<T>,
        ref: MediaRef,
        refOf: (T) -> MediaRef,
        toSelection: (T) -> CatalogSelection,
    ): CatalogSelection? {
        if (bulkAllowed) return null
        val item = items.firstOrNull { refOf(it) == ref } ?: return null
        return toSelection(item)
    }
}
