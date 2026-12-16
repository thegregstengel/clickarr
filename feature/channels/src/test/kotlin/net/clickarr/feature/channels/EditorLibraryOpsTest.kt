package net.clickarr.feature.channels

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import org.junit.jupiter.api.Test

class EditorLibraryOpsTest {
    private val provider = ProviderId("test")
    private fun ref(id: String) = MediaRef(provider, NativeItemId(id))
    private val movies = Library(ref("movies"), "Movies", LibraryKind.MOVIES)

    private val titles = listOf(
        LibraryTitle(
            ref("1"),
            "Goonies",
            1985,
            listOf("Adventure"),
            contentRating = "PG",
            studio = "Warner Bros.",
            labels = listOf("Comfort", "80s"),
            runtimeMinutes = 114,
        ),
        LibraryTitle(
            ref("2"),
            "Fellowship",
            2001,
            listOf("Fantasy"),
            contentRating = "PG-13",
            studio = "New Line Cinema",
            labels = listOf("Epic"),
            runtimeMinutes = 178,
        ),
        LibraryTitle(
            ref("3"),
            "Matrix",
            1999,
            listOf("Sci-Fi"),
            contentRating = "R",
            studio = "Warner Bros.",
            labels = listOf("Sci-Fi Classic"),
            runtimeMinutes = 95,
        ),
    )

    private fun state(filter: MediaFilter = MediaFilter()) = EditorStep.PickLibrary(
        library = movies,
        genres = listOf("Adventure", "Fantasy", "Sci-Fi"),
        decades = listOf(1980, 1990, 2000),
        contentRatings = listOf("PG", "PG-13", "R"),
        filter = filter,
        titles = titles,
        studios = listOf("New Line Cinema", "Warner Bros."),
        labels = listOf("80s", "Comfort", "Epic", "Sci-Fi Classic"),
    )

    @Test
    fun `content rating pane toggles ratings and filters matching titles on Apply`() {
        val opened = EditorLibraryOps.apply(state(), LibraryUiAction.OpenRatings)
        opened.pane shouldBe LibraryPane.RATINGS
        val toggled = EditorLibraryOps.apply(opened, LibraryUiAction.ToggleRating("PG"))
        val applied = EditorLibraryOps.apply(toggled, LibraryUiAction.ApplyFilters)
        applied.pane shouldBe LibraryPane.MAIN
        applied.filter.contentRatings shouldBe setOf("PG")
        EditorLibraryOps.canCreate(applied) shouldBe true
        applied.titles.filter { EditorLibraryOps.titleMatches(it, applied.filter) }.map { it.title } shouldContainExactly
            listOf("Goonies")
        val confirmed = EditorLibraryOps.confirm(applied)!!
        confirmed.first shouldBe ProgrammingSource.Library(movies.ref, MediaFilter(contentRatings = setOf("PG")))
        confirmed.second shouldBe "PG"
    }

    @Test
    fun `studio and network filters are recognized as active filters and match titles`() {
        val studioState = state(MediaFilter(studios = setOf("Warner Bros.")))
        EditorLibraryOps.hasFilter(studioState.filter) shouldBe true
        EditorLibraryOps.canCreate(studioState) shouldBe true
        studioState.titles.filter { EditorLibraryOps.titleMatches(it, studioState.filter) }.map { it.title } shouldContainExactly
            listOf("Goonies", "Matrix")
        EditorLibraryOps.confirm(studioState)!!.second shouldBe "Warner Bros."
    }

    @Test
    fun `year bounds filter titles and a null year fails when a bound is set`() {
        val undated = LibraryTitle(ref("4"), "Undated", null, emptyList())
        val rows = state().copy(titles = titles + undated)
        EditorLibraryOps.titleMatches(undated, MediaFilter()) shouldBe true
        EditorLibraryOps.titleMatches(undated, MediaFilter(yearFrom = 1980)) shouldBe false
        EditorLibraryOps.titleMatches(undated, MediaFilter(yearTo = 2020)) shouldBe false
        val from = MediaFilter(yearFrom = 1990)
        rows.titles.filter { EditorLibraryOps.titleMatches(it, from) }.map { it.title } shouldContainExactly
            listOf("Fellowship", "Matrix")
        val to = MediaFilter(yearTo = 1990)
        rows.titles.filter { EditorLibraryOps.titleMatches(it, to) }.map { it.title } shouldContainExactly
            listOf("Goonies")
        val both = MediaFilter(yearFrom = 1985, yearTo = 1999)
        rows.titles.filter { EditorLibraryOps.titleMatches(it, both) }.map { it.title } shouldContainExactly
            listOf("Goonies", "Matrix")
        EditorLibraryOps.hasFilter(both) shouldBe true
        EditorLibraryOps.confirm(state(both))!!.second shouldBe "1985-1999"
        EditorLibraryOps.confirm(state(MediaFilter(yearFrom = 1977)))!!.second shouldBe "From 1977"
        EditorLibraryOps.confirm(state(MediaFilter(yearTo = 1965)))!!.second shouldBe "Through 1965"
        EditorLibraryOps.confirm(state(MediaFilter(yearFrom = 1999, yearTo = 1999)))!!.second shouldBe "1999"
    }

    @Test
    fun `an inverted year range is not applied and years outside 1900 to 2030 are clamped`() {
        val opened = EditorLibraryOps.apply(state(), LibraryUiAction.OpenYears)
        opened.pane shouldBe LibraryPane.YEARS
        opened.draftFilter shouldBe MediaFilter()
        val high = EditorLibraryOps.apply(opened, LibraryUiAction.SetYearFrom(1999))
        val inverted = EditorLibraryOps.apply(high, LibraryUiAction.SetYearTo(1985))
        EditorLibraryOps.apply(inverted, LibraryUiAction.ApplyFilters) shouldBe inverted
        EditorLibraryOps.apply(opened, LibraryUiAction.SetYearFrom(1800)).draftFilter!!.yearFrom shouldBe 1900
        EditorLibraryOps.apply(opened, LibraryUiAction.SetYearTo(2100)).draftFilter!!.yearTo shouldBe 2030
        EditorLibraryOps.apply(high, LibraryUiAction.SetYearFrom(null)).draftFilter!!.yearFrom shouldBe null
    }

    @Test
    fun `excluding a collection is a filter and clear removes it`() {
        val box = ref("box")
        val opened = EditorLibraryOps.apply(state(), LibraryUiAction.OpenExcludeCollections)
        opened.pane shouldBe LibraryPane.EXCLUDE_COLLECTIONS
        val toggled = EditorLibraryOps.apply(opened, LibraryUiAction.ToggleExcludeCollection(box))
        toggled.draftFilter!!.excludeCollections shouldBe setOf(box)
        val off = EditorLibraryOps.apply(toggled, LibraryUiAction.ToggleExcludeCollection(box))
        off.draftFilter!!.excludeCollections shouldBe emptySet()
        val on = EditorLibraryOps.apply(off, LibraryUiAction.ToggleExcludeCollection(box))
        val applied = EditorLibraryOps.apply(on, LibraryUiAction.ApplyFilters)
        applied.pane shouldBe LibraryPane.MAIN
        applied.filter.excludeCollections shouldBe setOf(box)
        EditorLibraryOps.hasFilter(applied.filter) shouldBe true
        EditorLibraryOps.canCreate(applied) shouldBe true
        EditorLibraryOps.confirm(applied)!!.second shouldBe "Movies"
        val cleared = EditorLibraryOps.apply(applied, LibraryUiAction.ClearFilters)
        cleared.filter shouldBe MediaFilter()
        EditorLibraryOps.hasFilter(cleared.filter) shouldBe false
        EditorLibraryOps.canCreate(cleared) shouldBe true
        EditorLibraryOps.confirm(cleared) shouldBe (ProgrammingSource.Library(movies.ref, MediaFilter()) to "Movies")
        EditorLibraryOps.canCreate(cleared.copy(titles = emptyList())) shouldBe false
    }

    @Test
    fun `select all visible adds only titles matching the filter and clear selection keeps the filter`() {
        val filtered = state(MediaFilter(genres = setOf("Adventure")))
        val preselected = filtered.copy(selected = setOf(ref("3")))
        val selected = EditorLibraryOps.apply(preselected, LibraryUiAction.SelectAllVisible)
        selected.selected shouldBe setOf(ref("3"), ref("1"))
        selected.filter shouldBe preselected.filter
        val cleared = EditorLibraryOps.apply(selected, LibraryUiAction.ClearSelection)
        cleared.selected shouldBe emptySet()
        cleared.filter shouldBe selected.filter
    }

    @Test
    fun `live search filters displayed titles across metadata while preserving selected titles`() {
        val picked = EditorLibraryOps.apply(state(), LibraryUiAction.ToggleTitle(ref("1")))
        val searched = EditorLibraryOps.apply(picked, LibraryUiAction.SetQuery("new line"))
        searched.query shouldBe "new line"
        searched.titles.filter { EditorLibraryOps.queryMatches(it, searched.query) }.map { it.title } shouldContainExactly
            listOf("Fellowship")
        val pickedSecond = EditorLibraryOps.apply(searched, LibraryUiAction.ToggleTitle(ref("2")))
        EditorLibraryOps.visibleSelected(pickedSecond).map { it.title } shouldContainExactly
            listOf("Goonies", "Fellowship")
        val labelMatch = EditorLibraryOps.apply(pickedSecond, LibraryUiAction.SetQuery("comfort"))
        labelMatch.titles.filter { EditorLibraryOps.queryMatches(it, labelMatch.query) }.map { it.title } shouldContainExactly
            listOf("Goonies")
        val clearedQuery = EditorLibraryOps.apply(labelMatch, LibraryUiAction.SetQuery(""))
        EditorLibraryOps.confirm(clearedQuery)!!.first shouldBe ProgrammingSource.Explicit(listOf(ref("1"), ref("2")))
    }

    @Test
    fun `networks studios labels and runtime panes filter titles on Apply`() {
        val labelPane = EditorLibraryOps.apply(state(), LibraryUiAction.OpenLabels)
        labelPane.pane shouldBe LibraryPane.LABELS
        val labelApplied = EditorLibraryOps.apply(
            EditorLibraryOps.apply(labelPane, LibraryUiAction.ToggleLabel("Comfort")),
            LibraryUiAction.ApplyFilters,
        )
        labelApplied.titles.filter { EditorLibraryOps.titleMatches(it, labelApplied.filter) }.map { it.title } shouldContainExactly
            listOf("Goonies")

        val runtimePane = EditorLibraryOps.apply(state(), LibraryUiAction.OpenRuntime)
        runtimePane.pane shouldBe LibraryPane.RUNTIME
        val featureApplied = EditorLibraryOps.apply(
            EditorLibraryOps.apply(runtimePane, LibraryUiAction.SetRuntimeBucket(100, null)),
            LibraryUiAction.ApplyFilters,
        )
        featureApplied.titles.filter { EditorLibraryOps.titleMatches(it, featureApplied.filter) }.map { it.title } shouldContainExactly
            listOf("Goonies", "Fellowship")
        EditorLibraryOps.confirm(featureApplied)!!.second shouldBe "100m+"

        val studioPane = EditorLibraryOps.apply(state(), LibraryUiAction.OpenStudios)
        studioPane.pane shouldBe LibraryPane.STUDIOS
        val studioApplied = EditorLibraryOps.apply(
            EditorLibraryOps.apply(studioPane, LibraryUiAction.ToggleStudio("New Line Cinema")),
            LibraryUiAction.ApplyFilters,
        )
        studioApplied.titles.filter { EditorLibraryOps.titleMatches(it, studioApplied.filter) }.map { it.title } shouldContainExactly
            listOf("Fellowship")
    }
}
