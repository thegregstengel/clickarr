package net.clickarr.feature.channels

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.Collection
import net.clickarr.core.model.Library
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.Playlist
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import org.junit.jupiter.api.Test

class EditorCatalogOpsTest {
    private val provider = ProviderId("test")
    private fun ref(id: String) = MediaRef(provider, NativeItemId(id))
    private val library = Library(ref("movies"), "Movies", LibraryKind.MOVIES)

    private fun collection(name: String) = Collection(ref(name), name, itemCount = 2)
    private fun playlist(name: String) = Playlist(ref(name), name, itemCount = 3)

    private fun collections(vararg names: String, selected: Set<MediaRef> = emptySet(), bulk: Boolean = true) =
        EditorStep.PickCollection(library, names.map { collection(it) }, selected, bulk)

    private fun playlists(vararg names: String, selected: Set<MediaRef> = emptySet(), bulk: Boolean = true) =
        EditorStep.PickPlaylist(library, names.map { playlist(it) }, selected, bulk)

    @Test
    fun `toggle select all and clear work for collections and playlists`() {
        val collections = collections("Alpha", "Beta", "Gamma")
        val toggled = EditorCatalogOps.applySelection(collections, CatalogUiAction.Toggle(ref("Beta")))
        (toggled as EditorStep.PickCollection).selected shouldBe setOf(ref("Beta"))
        val all = EditorCatalogOps.applySelection(toggled, CatalogUiAction.SelectAll) as EditorStep.PickCollection
        all.selected shouldBe setOf(ref("Alpha"), ref("Beta"), ref("Gamma"))
        val cleared = EditorCatalogOps.applySelection(all, CatalogUiAction.Clear) as EditorStep.PickCollection
        cleared.selected shouldBe emptySet()

        val playlists = playlists("Weekend", "Queue")
        val picked = EditorCatalogOps.applySelection(playlists, CatalogUiAction.Toggle(ref("Queue")))
        (picked as EditorStep.PickPlaylist).selected shouldBe setOf(ref("Queue"))
        val every = EditorCatalogOps.applySelection(picked, CatalogUiAction.SelectAll) as EditorStep.PickPlaylist
        every.selected shouldBe setOf(ref("Weekend"), ref("Queue"))
        val none = EditorCatalogOps.applySelection(every, CatalogUiAction.Clear) as EditorStep.PickPlaylist
        none.selected shouldBe emptySet()
    }

    @Test
    fun `selected items stay in display order for one row and for several`() {
        val one = collections("Alpha", "Beta", selected = setOf(ref("Beta")))
        EditorCatalogOps.selectedItems(one).map { it.name } shouldContainExactly listOf("Beta")
        EditorCatalogOps.selectedItems(one).single().source shouldBe ProgrammingSource.Collection(ref("Beta"))

        val many = playlists("First", "Second", "Third", selected = setOf(ref("Third"), ref("First")))
        val items = EditorCatalogOps.selectedItems(many)
        items.map { it.name } shouldContainExactly listOf("First", "Third")
        items.map { it.source } shouldContainExactly listOf(
            ProgrammingSource.Playlist(ref("First")),
            ProgrammingSource.Playlist(ref("Third")),
        )
    }

    @Test
    fun `single item finds the edit row and ignores create mode`() {
        val editing = collections("Alpha", "Beta", selected = setOf(ref("Alpha")), bulk = false)
        val found = EditorCatalogOps.singleItem(editing, ref("Alpha"))
        found!!.name shouldBe "Alpha"
        found.source shouldBe ProgrammingSource.Collection(ref("Alpha"))
        EditorCatalogOps.singleItem(editing, ref("missing")) shouldBe null

        val creating = playlists("Weekend", "Queue", bulk = false)
        EditorCatalogOps.singleItem(creating, ref("Queue"))!!.source shouldBe ProgrammingSource.Playlist(ref("Queue"))
        EditorCatalogOps.singleItem(playlists("Weekend"), ref("Weekend")) shouldBe null
    }

    @Test
    fun `create many reports progress and keeps earlier channels when one fails`() = runBlocking {
        val items = listOf(
            CatalogSelection(ProgrammingSource.Collection(ref("a")), "Alpha"),
            CatalogSelection(ProgrammingSource.Collection(ref("b")), "Beta"),
            CatalogSelection(ProgrammingSource.Playlist(ref("c")), "Gamma"),
        )
        val progress = mutableListOf<String>()
        val saved = EditorCatalogOps.createMany(items, { done, total, name -> progress += "$done/$total $name" }) {
            Outcome.Success(it.name)
        }
        progress shouldContainExactly listOf("1/3 Alpha", "2/3 Beta", "3/3 Gamma")
        saved.created shouldBe 3
        saved.failures shouldBe emptyList()

        progress.clear()
        val partial = EditorCatalogOps.createMany(items, { done, total, name -> progress += "$done/$total $name" }) {
            if (it.name == "Beta") Outcome.Failure(ClickarrError.Invalid("no room")) else Outcome.Success(it.name)
        }
        progress shouldContainExactly listOf("1/3 Alpha", "2/3 Beta", "3/3 Gamma")
        partial.created shouldBe 2
        partial.failures shouldBe listOf("Beta: no room")
    }
}
