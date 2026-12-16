package net.clickarr.feature.channels

import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.decadeSet

/** Names the editor could resolve. Missing entries fall back to a generic label. */
internal data class SourceNames(
    val libraries: Map<MediaRef, String> = emptyMap(),
    val collections: Map<MediaRef, String> = emptyMap(),
    val playlists: Map<MediaRef, String> = emptyMap(),
)

/** What [EditorViewModel.onSources] should do for the current step. Keeps the ViewModel branch-light. */
internal sealed interface SourcesEffect {
    data class Append(val draft: EditorDraft, val fromReview: Boolean) : SourcesEffect
    data class Replace(val draft: EditorDraft, val index: Int, val leaf: ProgrammingSource) : SourcesEffect
    data class Review(val draft: EditorDraft, val problem: String?, val reload: Boolean) : SourcesEffect
    data class Details(val draft: EditorDraft) : SourcesEffect
    data object Ignore : SourcesEffect
}

/**
 * Pure edits for [ProgrammingSource.Union]. A single source stays a single source.
 * Combined channels are a flat list of leaves, so the review screen's row index always matches.
 */
internal object EditorSourcesOps {
    /** Leaf sources in display order. Nested unions are unwrapped. */
    fun flatten(source: ProgrammingSource): List<ProgrammingSource> = when (source) {
        is ProgrammingSource.Union -> source.sources.flatMap(::flatten)
        else -> listOf(source)
    }

    /** One part stays itself. Anything else is a union, including an empty list. */
    fun combine(parts: List<ProgrammingSource>): ProgrammingSource = when (parts.size) {
        1 -> parts.single()
        else -> ProgrammingSource.Union(parts)
    }

    /** Add [added] after [existing]. Both sides are flattened so unions never nest. */
    fun append(existing: ProgrammingSource, added: ProgrammingSource): ProgrammingSource =
        combine(flatten(existing) + flatten(added))

    /**
     * Replace the leaf at [index]. A union replacement is inserted as its leaves.
     * An index outside the list leaves [existing] unchanged.
     */
    fun replaceAt(existing: ProgrammingSource, index: Int, replacement: ProgrammingSource): ProgrammingSource {
        val parts = flatten(existing).toMutableList()
        if (index !in parts.indices) return existing
        val inserted = flatten(replacement)
        if (inserted.isEmpty()) return existing
        parts.removeAt(index)
        parts.addAll(index, inserted)
        return combine(parts)
    }

    /**
     * Drop the leaf at [index]. Null when that would leave nothing.
     * One remaining leaf is returned as itself, not a union of one.
     * An index outside the list leaves [existing] unchanged.
     */
    fun removeAt(existing: ProgrammingSource, index: Int): ProgrammingSource? {
        val parts = flatten(existing).toMutableList()
        if (index !in parts.indices) return existing
        parts.removeAt(index)
        return if (parts.isEmpty()) null else combine(parts)
    }

    /** Short TV label for one source. [names] supplies library, collection, and playlist titles. */
    fun describe(source: ProgrammingSource, names: SourceNames): SourceItem {
        val (label, detail) = labeled(source, names)
        return SourceItem(source, label, detail)
    }

    /** Map a review-screen action to the next editor effect. Unknown steps are ignored. */
    fun effect(step: EditorStep, action: SourcesUiAction): SourcesEffect {
        val draft = draftOf(step) ?: return SourcesEffect.Ignore
        return when (action) {
            SourcesUiAction.AddSource -> SourcesEffect.Append(draft, fromReview = step is EditorStep.ReviewSources)
            is SourcesUiAction.EditSource -> replaceEffect(step, action.index)
            is SourcesUiAction.RemoveSource -> removeEffect(step, action.index)
            SourcesUiAction.Done -> if (step is EditorStep.ReviewSources) {
                SourcesEffect.Details(draft)
            } else {
                SourcesEffect.Ignore
            }
            SourcesUiAction.OpenReview -> if (step is EditorStep.Details && draft.source is ProgrammingSource.Union) {
                SourcesEffect.Review(draft, problem = null, reload = true)
            } else {
                SourcesEffect.Ignore
            }
        }
    }

    private fun labeled(source: ProgrammingSource, names: SourceNames): Pair<String, String?> = when (source) {
        is ProgrammingSource.Library -> {
            (names.libraries[source.library] ?: "Library") to filterDetail(source.filter, names.collections)
        }
        is ProgrammingSource.Collection -> (names.collections[source.ref] ?: "Collection") to null
        is ProgrammingSource.Playlist -> (names.playlists[source.ref] ?: "Playlist") to null
        is ProgrammingSource.Shows -> countPhrase(source.shows.size, "show", "shows") to null
        is ProgrammingSource.Explicit -> countPhrase(source.items.size, "title", "titles") to null
        is ProgrammingSource.Union -> "Combined channel" to countPhrase(flatten(source).size, "source", "sources")
        is ProgrammingSource.RecentlyAdded -> "Recently Added" to recentDetail(source, names)
    }

    /** Review-sources detail for a library filter. [names] resolves excluded collections when the editor loaded them. */
    internal fun filterDetail(filter: MediaFilter, names: Map<MediaRef, String> = emptyMap()): String? {
        val parts = buildList {
            addAll(filter.networks.sorted())
            addAll(filter.studios.sorted())
            addAll(filter.labels.sorted())
            addAll(filter.decadeSet().sorted().map { "${it}s" })
            yearSpan(filter.yearFrom, filter.yearTo)?.let(::add)
            addAll(filter.genres.sorted())
            addAll(filter.contentRatings.sorted())
            EditorLibraryFilters.runtimeSpan(filter)?.let(::add)
            exclusionDetail(filter.excludeCollections, names)?.let(::add)
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    internal fun yearSpan(from: Int?, to: Int?): String? = when {
        from != null && to != null && from == to -> from.toString()
        from != null && to != null -> "$from-$to"
        from != null -> "From $from"
        to != null -> "Through $to"
        else -> null
    }

    private fun recentDetail(source: ProgrammingSource.RecentlyAdded, names: SourceNames): String {
        val latest = "Latest ${source.limit} titles"
        val library = source.library?.let { names.libraries[it] } ?: return latest
        return "$latest from $library"
    }

    private fun exclusionDetail(refs: Set<MediaRef>, names: Map<MediaRef, String>): String? {
        if (refs.isEmpty()) return null
        val resolved = refs.map { names[it] }
        if (resolved.any { it == null }) return exclusionCount(refs.size)
        return resolved.filterNotNull().sorted().joinToString(", ")
    }

    private fun exclusionCount(count: Int): String {
        val noun = if (count == 1) "collection" else "collections"
        return "Excl. $count $noun"
    }

    private fun countPhrase(count: Int, singular: String, plural: String): String =
        if (count == 1) "1 $singular" else "$count $plural"

    private fun draftOf(step: EditorStep): EditorDraft? = when (step) {
        is EditorStep.Details -> step.draft
        is EditorStep.ReviewSources -> step.draft
        else -> null
    }

    private fun replaceEffect(step: EditorStep, index: Int): SourcesEffect {
        val review = step as? EditorStep.ReviewSources ?: return SourcesEffect.Ignore
        val leaf = flatten(review.draft.source).getOrNull(index) ?: return SourcesEffect.Ignore
        return SourcesEffect.Replace(review.draft, index, leaf)
    }

    private fun removeEffect(step: EditorStep, index: Int): SourcesEffect {
        val review = step as? EditorStep.ReviewSources ?: return SourcesEffect.Ignore
        val next = removeAt(review.draft.source, index)
            ?: return SourcesEffect.Review(review.draft, LAST_SOURCE, reload = false)
        return SourcesEffect.Review(review.draft.copy(source = next, problem = null), problem = null, reload = true)
    }

    private const val LAST_SOURCE = "A channel needs at least one source."
}
