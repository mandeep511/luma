package app.luma.core.data

import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.ViewerOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerNeighborsTest {
    private val catalog = TestCatalog()
    @After fun close() = catalog.close()

    @Test fun folderNeverLeaksOtherFoldersAndBothDirectionsRetainGridOrder() = runBlocking {
        catalog.seed(120)
        val dao = catalog.db.mediaDao()
        val rows = dao.byIds((1L..120L).toList())
        val folder = rows.first().folderId!!
        val repo = CatalogViewerNeighborsRepository(catalog.db, Dispatchers.IO)
        val ordered = rows.filter { it.folderId == folder }.sortedWith(compareByDescending<app.luma.core.database.model.MediaEntity> { it.sortTakenMillis }.thenByDescending { it.id })
        val anchorIndex = ordered.size / 2
        val anchor = MediaId(ordered[anchorIndex].id)
        assertEquals(ordered.take(anchorIndex).takeLast(3).map { it.id }, repo.neighbours(ViewerOrigin.Folder(folder), anchor, true, 3).map { it.id.value })
        assertEquals(ordered.drop(anchorIndex + 1).take(3).map { it.id }, repo.neighbours(ViewerOrigin.Folder(folder), anchor, false, 3).map { it.id.value })
        assertTrue(repo.neighbours(ViewerOrigin.Single, anchor, false, 100).isEmpty())
    }

    @Test fun allSortsUseDayKeyIdAndCountIsBounded() = runBlocking {
        catalog.seed(120)
        val repo = CatalogViewerNeighborsRepository(catalog.db, Dispatchers.IO)
        for (sort in MediaSort.entries) {
            val layout = catalog.timeline.layout(sort)
            val rows = catalog.timeline.block(layout, 0, 120, null).items
            val anchor = rows[60].id
            assertEquals(rows.subList(57, 60).map { it.id }, repo.neighbours(ViewerOrigin.All(sort), anchor, true, 3).map { it.id })
            assertEquals(rows.subList(61, 64).map { it.id }, repo.neighbours(ViewerOrigin.All(sort), anchor, false, 3).map { it.id })
            assertTrue(repo.neighbours(ViewerOrigin.All(sort), rows.first().id, false, Int.MAX_VALUE).size <= 48)
        }
    }

    @Test fun manualCollectionMembershipAndRevokedAccessBoundTheWindow() = runBlocking {
        catalog.seed(30)
        val dao = catalog.db.libraryDao()
        val id = dao.insertCollection(app.luma.core.database.model.CollectionEntity(kind = 0, name = "Trip", itemCount = 0, coverMediaId = null, coverPinned = false, createdAtMillis = 0, updatedAtMillis = 0, queryJson = null, pinned = false))
        val members = catalog.db.mediaDao().byIds(listOf(2, 7, 13, 21, 28))
        dao.insertMembers(members.map { app.luma.core.database.model.CollectionMemberEntity(id, it.id, 0, it.sortTakenMillis) })
        val ordered = members.sortedWith(compareByDescending<app.luma.core.database.model.MediaEntity> { it.sortTakenMillis }.thenByDescending { it.id })
        val anchor = MediaId(ordered[2].id)
        val repo = CatalogViewerNeighborsRepository(catalog.db, Dispatchers.IO)
        assertEquals(ordered.take(2).map { it.id }, repo.neighbours(ViewerOrigin.Collection(id), anchor, true, 24).map { it.id.value })
        assertEquals(ordered.drop(3).map { it.id }, repo.neighbours(ViewerOrigin.Collection(id), anchor, false, 24).map { it.id.value })
        assertTrue(repo.neighbours(ViewerOrigin.Collection(id), MediaId(1), false, 24).isEmpty())
        catalog.db.mediaDao().update(listOf(ordered[3].copy(accessible = 0)))
        assertEquals(listOf(ordered[4].id), repo.neighbours(ViewerOrigin.Collection(id), anchor, false, 24).map { it.id.value })
    }
}
