package net.clickarr.feature.channels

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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.Library
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.data.ChannelRepository
import net.clickarr.data.ProviderRegistry

/**
 * Custom channel wizard: pick a library, then a mode, then the content, then name, number, and order.
 * Add source is optional and combines what you picked into one channel. A single source never stops
 * on an extra screen. On create, Back from a combined channel opens the source list instead of the
 * last single-source picker. Review sources opens that same list. With [load], the same form edits
 * an existing channel: refresh, edit selections, add a source, restart a sequential channel from the
 * first item, and delete.
 * Edit Selections opens the source list for a combined channel, or the create-time picker for one source.
 * Apply updates the open draft. Save Changes writes it.
 */
@HiltViewModel
class EditorViewModel @Inject constructor(
    private val repository: ChannelRepository,
    private val registry: ProviderRegistry,
    private val clock: Clock,
) : ViewModel() {
    private val loader = EditorLoader { registry.primary }
    private val _step = MutableStateFlow<EditorStep>(EditorStep.Loading)
    val step: StateFlow<EditorStep> = _step.asStateFlow()

    /** Every channel's number and name, so the form can say "12 is already Sitcoms" before anyone presses Save. */
    val numbers: StateFlow<Map<Int, List<Channel>>> =
        repository.channels.map { list -> list.groupBy { it.number } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private var mode: ChannelMode = ChannelMode.LIBRARY
    private var library: Library? = null

    /**
     * When non-null, a picker is open on top of this draft. [sourceTarget] says whether Apply
     * replaces the whole source, appends one, or replaces the leaf at [editIndex].
     * Cancel and Back put the draft back. They do not leave the editor.
     */
    private var selectionsDraft: EditorDraft? = null
    private var sourceTarget: SourceTarget = SourceTarget.REPLACE_ALL
    private var editIndex: Int = 0

    /** True when canceling the picker should reopen the combined-source list instead of Details. */
    private var returnToReview: Boolean = false

    /**
     * True when this visit to the source list was opened by Back from create Details.
     * The next Back leaves the combination and returns to the library list.
     */
    private var reviewFromDetailsBack: Boolean = false
    private val pickerReturn = PickerReturn()

    /** True while a picker is open from Edit Selections, Add source, or a row on the source list. */
    fun isEditingSelections(): Boolean = selectionsDraft != null

    /** The channel already holding [number] that [editing] could not share it with, or null when it is free. */
    fun numberOwner(number: Int, editing: Channel?): Channel? = numbers.value[number].orEmpty().firstOrNull { other ->
        other.id != editing?.id && !(editing?.holiday != null && other.holiday != null && editing.holiday != other.holiday)
    }

    fun startCreate() {
        selectionsDraft = null
        returnToReview = false
        reviewFromDetailsBack = false
        sourceTarget = SourceTarget.REPLACE_ALL
        editIndex = 0
        library = null
        mode = ChannelMode.LIBRARY
        goLibraries()
    }

    fun chooseLibrary(picked: Library) {
        library = picked
        _step.value = EditorStep.ChooseMode(picked, modesFor())
    }

    fun chooseMode(picked: ChannelMode) {
        mode = picked
        val lib = library ?: return
        openMode(lib, picked)
    }

    fun back() {
        when (val s = _step.value) {
            is EditorStep.ChooseLibrary -> if (selectionsDraft != null) pickerReturn.restore()
            is EditorStep.ChooseMode -> goLibraries()
            is EditorStep.ReviewSources -> {
                val leaveWizard = reviewFromDetailsBack && s.draft.editing == null
                selectionsDraft = null
                returnToReview = false
                reviewFromDetailsBack = false
                if (leaveWizard) goLibraries() else _step.value = EditorStep.Details(s.draft)
            }
            is EditorStep.PickLibrary,
            is EditorStep.PickCollection,
            is EditorStep.PickPlaylist,
            is EditorStep.Details,
            -> navigateBack(s)
            is EditorStep.Failed -> if (selectionsDraft != null) pickerReturn.restore() else startCreate()
            // Channels are already saved. Back leaves the editor instead of returning to the picker.
            is EditorStep.BulkResult -> _step.value = EditorStep.Closed
            else -> Unit
        }
    }

    /** Library picker actions (filters, multi-select, confirm). See [LibraryUiAction]. */
    fun onLibrary(action: LibraryUiAction) {
        if (action is LibraryUiAction.Confirm) {
            val s = _step.value as? EditorStep.PickLibrary ?: return
            // Enabled when a filter is applied and/or at least one title is selected.
            val result = EditorLibraryOps.confirm(s) ?: return
            applySource(result.first, result.second)
            return
        }
        _step.update { s ->
            if (s is EditorStep.PickLibrary) EditorLibraryOps.apply(s, action) else s
        }
    }

    /** Collection and playlist picker: toggle rows, or create one channel or many. */
    fun onCatalog(action: CatalogUiAction) {
        val picks = EditorCatalogOps.confirmed(_step.value, action)
        if (picks == null) {
            _step.update { current -> EditorCatalogOps.applySelection(current, action) }
            return
        }
        when (picks.size) {
            0 -> Unit
            1 -> {
                val item = picks.first()
                applySource(item.source, item.name)
            }
            else -> viewModelScope.launch {
                _step.value = EditorCatalogOps.createMany(
                    picks,
                    onProgress = { done, total, name ->
                        _step.value = EditorStep.Saving(name, message = "Creating $done of $total: $name")
                    },
                    createOne = { sel ->
                        val number = repository.nextFreeNumber()
                        repository.create(
                            number = number,
                            name = sel.name,
                            source = sel.source,
                            order = OrderingMode.SEQUENTIAL,
                            slotRounding = null,
                            icon = null,
                            runs = null,
                        )
                    },
                )
            }
        }
    }

    /** Open the details form for an existing channel. */
    fun load(id: ChannelId) {
        selectionsDraft = null
        returnToReview = false
        reviewFromDetailsBack = false
        sourceTarget = SourceTarget.REPLACE_ALL
        editIndex = 0
        _step.value = EditorStep.Loading
        viewModelScope.launch {
            val c = repository.byId(id) ?: run {
                _step.value = EditorStep.Failed("That channel no longer exists")
                return@launch
            }
            _step.value = EditorStep.Details(
                EditorDraft(
                    source = c.source,
                    suggestedName = c.name,
                    name = c.name,
                    number = c.number,
                    order = c.order,
                    rounding = c.slotRounding,
                    icon = c.icon,
                    runs = c.runs,
                    filler = c.filler,
                    schedule = c.schedule,
                    editing = c,
                ),
            )
        }
    }

    /**
     * Reopens content editing for this channel. A combined channel opens the source list.
     * One source reopens the create-time picker, with filters and titles pre-checked.
     * Holiday channels have no Edit Selections.
     */
    fun editSelections() {
        fun editSingleSource(draft: EditorDraft) {
            val picked = modeFor(draft.source)
            if (picked == null) {
                updateDraft { it.copy(problem = "This channel's content cannot be edited here") }
                return
            }
            selectionsDraft = draft
            sourceTarget = SourceTarget.REPLACE_ALL
            returnToReview = false
            editIndex = 0
            mode = picked
            _step.value = EditorStep.Loading
            viewModelScope.launch {
                when (val r = loader.pickerForEdit(draft.source)) {
                    is Outcome.Success -> {
                        library = r.value.libraryOrNull()
                        _step.value = r.value
                    }
                    is Outcome.Failure -> {
                        selectionsDraft = null
                        _step.value = EditorStep.Details(draft.copy(problem = r.error.message))
                    }
                }
            }
        }

        val draft = (_step.value as? EditorStep.Details)?.draft ?: return
        when {
            draft.editing?.holiday != null -> Unit
            draft.source is ProgrammingSource.Union -> openReview(draft)
            else -> editSingleSource(draft)
        }
    }

    /** Combined-source list: add, replace one row, remove a row, or return to the form. */
    fun onSources(action: SourcesUiAction) {
        fun beginReplace(effect: SourcesEffect.Replace) {
            selectionsDraft = effect.draft
            sourceTarget = SourceTarget.REPLACE_INDEX
            editIndex = effect.index
            returnToReview = true
            mode = modeFor(effect.leaf) ?: mode
            _step.value = EditorStep.Loading
            viewModelScope.launch {
                when (val r = loader.pickerForEdit(effect.leaf)) {
                    is Outcome.Success -> {
                        library = r.value.libraryOrNull()
                        _step.value = r.value
                    }
                    is Outcome.Failure -> openReview(effect.draft, r.error.message)
                }
            }
        }

        when (val effect = EditorSourcesOps.effect(_step.value, action)) {
            is SourcesEffect.Append -> {
                selectionsDraft = effect.draft
                sourceTarget = SourceTarget.APPEND
                editIndex = 0
                returnToReview = effect.fromReview
                goLibraries()
            }
            is SourcesEffect.Replace -> beginReplace(effect)
            is SourcesEffect.Review -> if (effect.reload) {
                openReview(effect.draft, effect.problem)
            } else {
                _step.update { current ->
                    if (current is EditorStep.ReviewSources) {
                        current.copy(draft = effect.draft, problem = effect.problem)
                    } else {
                        current
                    }
                }
            }
            is SourcesEffect.Details -> {
                selectionsDraft = null
                returnToReview = false
                _step.value = EditorStep.Details(effect.draft)
            }
            SourcesEffect.Ignore -> Unit
        }
    }

    fun act(action: EditAction) {
        fun outcomeStep(r: Outcome<Channel>): EditorStep = when (r) {
            is Outcome.Success -> EditorStep.Saved(r.value.name, r.value.number)
            is Outcome.Failure -> EditorStep.Failed(r.error.message)
        }

        val c = (_step.value as? EditorStep.Details)?.draft?.editing ?: return
        val building = action == EditAction.REFRESH_LINEUP
        val message = if (building) "Building the schedule for ${c.name}…" else "Saving ${c.name}…"
        _step.value = EditorStep.Saving(c.name, building = building, message = message)
        viewModelScope.launch {
            _step.value = when (action) {
                EditAction.DELETE -> runCatching { repository.delete(c.id) }
                    .fold(
                        { EditorStep.Closed },
                        { EditorStep.Failed(it.message ?: "Could not delete the channel") },
                    )
                EditAction.REFRESH_LINEUP -> outcomeStep(repository.refreshLineup(c.id, applyNow = false))
                EditAction.RESTART_EPISODE_ONE -> outcomeStep(
                    EditorSelectionsOps.restartFromEpisodeOne(repository, c, clock.now()),
                )
            }
        }
    }

    fun updateDraft(transform: (EditorDraft) -> EditorDraft) {
        _step.update { s -> if (s is EditorStep.Details) s.copy(draft = transform(s.draft)) else s }
    }

    fun save() {
        val s = _step.value as? EditorStep.Details ?: return
        val d = s.draft
        numberOwner(d.number, d.editing)?.let { owner ->
            updateDraft { it.copy(problem = "Channel ${d.number} is already ${owner.name}. Pick a free number.") }
            return
        }
        val sourceChanged = d.editing != null && d.source != d.editing.source
        val building = d.editing == null || sourceChanged
        val message = if (building) "Building the schedule for ${d.name}…" else "Saving ${d.name}…"
        _step.value = EditorStep.Saving(d.name, building = building, message = message)
        val name = d.name.ifBlank { d.suggestedName }
        viewModelScope.launch {
            val r = d.editing?.let { c ->
                EditorSelectionsOps.persistEdit(repository, c, d, name, sourceChanged)
            } ?: repository.create(
                number = d.number,
                name = name,
                source = d.source,
                order = d.order,
                slotRounding = d.rounding,
                icon = d.icon,
                runs = d.runs,
                schedule = d.schedule,
                filler = d.filler,
            )
            _step.value = when (r) {
                is Outcome.Success -> EditorStep.Saved(r.value.name, r.value.number)
                is Outcome.Failure -> EditorStep.Failed(r.error.message)
            }
        }
    }

    private fun navigateBack(s: EditorStep) {
        when (s) {
            is EditorStep.PickLibrary -> when {
                s.pane != LibraryPane.MAIN -> _step.value = EditorLibraryOps.closePane(s)
                selectionsDraft != null -> pickerReturn.restore()
                else -> _step.value = EditorStep.ChooseMode(s.library, modesFor())
            }
            is EditorStep.PickCollection, is EditorStep.PickPlaylist -> {
                if (selectionsDraft != null) {
                    pickerReturn.restore()
                } else {
                    val lib = library ?: s.libraryOrNull() ?: return
                    _step.value = EditorStep.ChooseMode(lib, modesFor())
                }
            }
            is EditorStep.Details -> pickerReturn.backFromDetails(s.draft)
            else -> Unit
        }
    }

    private fun goLibraries() {
        _step.value = EditorStep.Loading
        viewModelScope.launch {
            when (val r = loader.libraries()) {
                is Outcome.Success -> if (r.value.isEmpty()) {
                    _step.value = EditorStep.Failed("No libraries on this server")
                } else {
                    _step.value = EditorStep.ChooseLibrary(r.value)
                }
                is Outcome.Failure -> _step.value = EditorStep.Failed(r.error.message)
            }
        }
    }

    private fun openMode(lib: Library, picked: ChannelMode) {
        if (picked == ChannelMode.RECENTLY_ADDED) {
            val source = ProgrammingSource.RecentlyAdded(providerId = lib.ref.provider, library = lib.ref)
            applySource(source, "Recently Added · ${lib.name}")
            return
        }
        val bulkAllowed = selectionsDraft == null
        _step.value = EditorStep.Loading
        viewModelScope.launch {
            val result = when (picked) {
                ChannelMode.COLLECTION -> loader.collections(lib, bulkAllowed = bulkAllowed)
                ChannelMode.LIBRARY -> loader.library(lib)
                ChannelMode.PLAYLIST -> loader.playlists(lib, bulkAllowed = bulkAllowed)
                ChannelMode.RECENTLY_ADDED -> error("Handled before launch")
            }
            _step.value = when (result) {
                is Outcome.Success -> result.value
                is Outcome.Failure -> EditorStep.Failed(result.error.message)
            }
        }
    }

    /** Create flow builds a new Details draft. A picker opened from the form patches that draft. */
    private fun applySource(source: ProgrammingSource, suggestedName: String) {
        val pending = selectionsDraft
        if (pending == null) {
            viewModelScope.launch {
                val number = repository.nextFreeNumber()
                _step.value = EditorStep.Details(EditorDraft(source, suggestedName, suggestedName, number))
            }
            return
        }
        when (sourceTarget) {
            SourceTarget.REPLACE_ALL -> {
                selectionsDraft = null
                returnToReview = false
                _step.value = EditorSelectionsOps.applyToDraft(pending, source)
            }
            SourceTarget.APPEND -> openReview(
                pending.copy(source = EditorSourcesOps.append(pending.source, source), problem = null),
            )
            SourceTarget.REPLACE_INDEX -> openReview(
                pending.copy(
                    source = EditorSourcesOps.replaceAt(pending.source, editIndex, source),
                    problem = null,
                ),
            )
        }
    }

    private fun openReview(draft: EditorDraft, problem: String? = null, fromDetailsBack: Boolean = false) {
        selectionsDraft = null
        returnToReview = false
        reviewFromDetailsBack = fromDetailsBack
        sourceTarget = SourceTarget.REPLACE_ALL
        editIndex = 0
        _step.value = EditorStep.Loading
        viewModelScope.launch {
            val items = loader.summarizeSources(draft.source)
            _step.value = EditorStep.ReviewSources(draft, items, problem)
        }
    }

    private enum class SourceTarget { REPLACE_ALL, APPEND, REPLACE_INDEX }

    /** Returns from an in-progress picker to the source list or the details form. */
    private inner class PickerReturn {
        fun restore() {
            val draft = selectionsDraft ?: return
            if (returnToReview) {
                openReview(draft)
            } else {
                selectionsDraft = null
                returnToReview = false
                _step.value = EditorStep.Details(draft)
            }
        }

        fun backFromDetails(draft: EditorDraft) {
            if (draft.editing != null) return
            if (draft.source is ProgrammingSource.Union) {
                openReview(draft, fromDetailsBack = true)
                return
            }
            val lib = library ?: return goLibraries()
            if (mode == ChannelMode.RECENTLY_ADDED) {
                _step.value = EditorStep.ChooseMode(lib, modesFor())
            } else {
                openMode(lib, mode)
            }
        }
    }
}
