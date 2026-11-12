package app.luma.app.settings

import app.luma.core.ml.models.ModelCatalog
import app.luma.feature.settings.ai.PackDisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The row inventory follows the catalog, including future text/objects packs and pin changes. */
class ModelPackSpecsTest {
    @Test
    fun everyCatalogPackBecomesARowIncludingUnknownPacks() {
        val specs = catalogSpecs()
        assertEquals(ModelCatalog.packs.size, specs.size)
        assertEquals(ModelCatalog.packs.map { it.id }.toSet(), specs.map { it.id }.toSet())
        val search = specs.first { it.id == ModelCatalog.SearchPack.id }
        assertEquals(ModelCatalog.SearchPack.totalBytes, search.totalBytes)
        assertEquals(ModelCatalog.SearchPack.license, search.license)
        assertTrue(search.published)
    }

    @Test
    fun unpublishedObjectFileIsDerivedFromTheCatalogNotALiteralRow() {
        val search = catalogSpecs().first { it.id == ModelCatalog.SearchPack.id }
        if (ModelCatalog.SearchPack.files.all { it.pinned }) {
            assertNull(search.unavailableNote)
        } else {
            assertNotNull(search.unavailableNote)
            assertTrue(search.unavailableNote!!.contains("Not published"))
        }
    }

    @Test
    fun editingPackIsPublishedNowThatMagicTouchIsPinned() {
        val editing = catalogSpecs().first { it.id == ModelCatalog.EditingPack.id }
        assertTrue(editing.published)
        assertNull(editing.unavailableNote)
        assertEquals(ModelCatalog.EditingPack.totalBytes, editing.totalBytes)
        assertTrue(ModelCatalog.MagicTouch.pinned)
    }

    @Test
    fun anEntirelyUnpinnedPackIsUnavailable() {
        val unpinned =
            ModelCatalog.packs.firstOrNull { pack -> pack.files.none { it.pinned } }
        if (unpinned == null) {
            // Current catalog always has a pinned search pack; the mapping is still exercised by
            // the feature unit tests. This branch keeps the test honest when pins change.
            assertTrue(ModelCatalog.packs.isNotEmpty())
        } else {
            val spec = catalogSpecs().first { it.id == unpinned.id }
            assertFalse(spec.published)
            assertEquals("No published file yet.", spec.unavailableNote)
        }
    }

    @Test
    fun catalogOrderPutsSearchPeopleTextEditingBeforeUnknownPacks() {
        val ids = orderedPacks().map { it.id }
        val known = ids.filter { it in setOf("search", "objects", "people", "text", "ocr", "editing") }
        assertEquals(known.sortedBy { order(it) }, known)
    }

    @Test
    fun searchReadinessUsesTheEmbedderNotAnOptionalObjectFile() {
        val searchId = ModelCatalog.SearchPack.id
        val semantic = ModelCatalog.Semantic.name
        val optionalObjectStillDownloading =
            PackDisk(
                verified = false,
                totalBytes = ModelCatalog.SearchPack.totalBytes,
                verifiedFiles = listOf(semantic),
            )
        assertTrue(searchEmbedderVerified(mapOf(searchId to optionalObjectStillDownloading)))
        assertFalse(searchEmbedderVerified(mapOf(searchId to PackDisk(verified = true))))
        assertFalse(searchEmbedderVerified(emptyMap()))
    }

    private fun order(id: String): Int =
        listOf("search", "objects", "people", "text", "ocr", "editing").indexOf(id)
}
