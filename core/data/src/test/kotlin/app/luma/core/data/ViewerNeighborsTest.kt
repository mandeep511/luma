package app.luma.core.data

import app.luma.core.data.library.PageSql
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

private object OpenVault : app.luma.core.data.api.VaultSession {
    override val isUnlocked: Boolean = true

    override fun unlock() = Unit

    override fun lock() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerNeighborsTest {
    private val catalog = TestCatalog()

    @After fun close() = catalog.close()

    @Test
    fun folderNeverLeaksOtherFoldersAndBothDirectionsRetainGridOrder() = runBlocking {
        catalog.seed(120)
        val dao = catalog.db.mediaDao()
        val rows = dao.byIds((1L..120L).toList())
        val folder = rows.first().folderId!!
        val repo = CatalogViewerNeighborsRepository(catalog.db, OpenVault, Dispatchers.IO)
        val ordered =
            rows
                .filter { it.folderId == folder }
                .sortedWith(
                    compareByDescending<app.luma.core.database.model.MediaEntity> {
                            it.sortTakenMillis
                        }
                        .thenByDescending { it.id }
                )
        val anchorIndex = ordered.size / 2
        val anchor = MediaId(ordered[anchorIndex].id)
        assertEquals(
            ordered.take(anchorIndex).takeLast(3).map { it.id },
            repo.neighbours(ViewerOrigin.Folder(folder), anchor, true, 3).map { it.id.value },
        )
        assertEquals(
            ordered.drop(anchorIndex + 1).take(3).map { it.id },
            repo.neighbours(ViewerOrigin.Folder(folder), anchor, false, 3).map { it.id.value },
        )
        assertTrue(repo.neighbours(ViewerOrigin.Single, anchor, false, 100).isEmpty())
    }

    @Test
    fun allSortsUseDayKeyIdAndCountIsBounded() = runBlocking {
        catalog.seed(120)
        val repo = CatalogViewerNeighborsRepository(catalog.db, OpenVault, Dispatchers.IO)
        for (sort in MediaSort.entries) {
            val layout = catalog.timeline.layout(sort)
            val rows = catalog.timeline.block(layout, 0, 120, null).items
            val anchor = rows[60].id
            assertEquals(
                rows.subList(57, 60).map { it.id },
                repo.neighbours(ViewerOrigin.All(sort), anchor, true, 3).map { it.id },
            )
            assertEquals(
                rows.subList(61, 64).map { it.id },
                repo.neighbours(ViewerOrigin.All(sort), anchor, false, 3).map { it.id },
            )
            assertTrue(
                repo
                    .neighbours(ViewerOrigin.All(sort), rows.first().id, false, Int.MAX_VALUE)
                    .size <= 48
            )
        }
    }

    @Test
    fun documentsAndAPersonPageThroughTheirRealCatalogOrder() = runBlocking {
        catalog.seed(20)
        val media = catalog.db.mediaDao()
        val repo = CatalogViewerNeighborsRepository(catalog.db, OpenVault, Dispatchers.IO)
        val docIds = listOf(2L, 7L, 13L)
        val rows = media.byIds(docIds)
        rows.forEach { row ->
            catalog.db
                .searchDao()
                .upsertDocument(
                    app.luma.core.database.model.MediaDocumentEntity(
                        mediaId = row.id,
                        revision = row.revision,
                        score = 0.9f,
                        margin = 0.4f,
                        model = "test@1",
                        updatedAtMillis = TestCatalog.NOW,
                    )
                )
        }
        val ordered =
            rows.sortedWith(
                compareByDescending<app.luma.core.database.model.MediaEntity> { it.sortTakenMillis }
                    .thenByDescending { it.id }
            )
        val anchor = MediaId(ordered[1].id)
        assertEquals(
            listOf(ordered[0].id),
            repo.neighbours(ViewerOrigin.Documents, anchor, true, 24).map { it.id.value },
        )
        assertEquals(
            listOf(ordered[2].id),
            repo.neighbours(ViewerOrigin.Documents, anchor, false, 24).map { it.id.value },
        )

        // A person's photos are a durable set too; two faces in one photo still page it once.
        val person = 77L
        for (id in docIds) {
            repeat(2) {
                catalog.db
                    .peopleDao()
                    .insertFace(
                        app.luma.core.database.model.FaceEntity(
                            mediaId = id,
                            boxLeft = 0.1f,
                            boxTop = 0.1f,
                            boxRight = 0.4f,
                            boxBottom = 0.4f,
                            quality = 0.8f,
                            sizePx = 120,
                            frontal = true,
                            sharp = true,
                            occluded = false,
                            personId = person,
                            clusterId = null,
                            assignment = 1,
                            ambiguous = false,
                            sortKey = 0L,
                            embedding = null,
                            createdAtMillis = TestCatalog.NOW,
                        )
                    )
            }
        }
        assertEquals(
            listOf(ordered[0].id),
            repo.neighbours(ViewerOrigin.Person(person), anchor, true, 24).map { it.id.value },
        )
        assertEquals(
            listOf(ordered[2].id),
            repo.neighbours(ViewerOrigin.Person(person), anchor, false, 24).map { it.id.value },
        )
    }

    @Test
    fun aPersonPagePagesInExactlyTheGridsKeysetOrder() = runBlocking {
        catalog.seed(30)
        val media = catalog.db.mediaDao()
        val person = 88L
        val chosen = listOf(3L, 7L, 13L, 21L, 28L)
        val rows = media.byIds(chosen)
        for (row in rows) {
            // Two faces of the same person in one photo: the grid must show that photo once.
            repeat(2) { face ->
                catalog.db
                    .peopleDao()
                    .insertFace(
                        app.luma.core.database.model.FaceEntity(
                            mediaId = row.id,
                            boxLeft = 0.1f * face,
                            boxTop = 0.1f,
                            boxRight = 0.4f,
                            boxBottom = 0.4f,
                            quality = 0.8f,
                            sizePx = 120,
                            frontal = true,
                            sharp = true,
                            occluded = false,
                            personId = person,
                            clusterId = null,
                            assignment = 1,
                            ambiguous = false,
                            sortKey = row.sortTakenMillis,
                            embedding = null,
                            createdAtMillis = TestCatalog.NOW,
                        )
                    )
            }
        }
        val dao = catalog.db.peopleDao()
        // The exact grid read model, paged with a tiny keyset limit to prove the page boundary too.
        val gridOrder = mutableListOf<Long>()
        var after: app.luma.core.model.TimelineItem? = null
        while (true) {
            val page = dao.page(PageSql.person(person, after, 2))
            if (page.isEmpty()) break
            gridOrder += page.map { it.id }
            after = page.last().toItem()
        }
        assertEquals(
            "the grid shows each photo once in face-key order",
            chosen.size,
            gridOrder.size,
        )
        val repo = CatalogViewerNeighborsRepository(catalog.db, OpenVault, Dispatchers.IO)
        val anchorIndex = 2
        val anchor = MediaId(gridOrder[anchorIndex])
        assertEquals(
            gridOrder.subList(0, anchorIndex),
            repo.neighbours(ViewerOrigin.Person(person), anchor, true, 24).map { it.id.value },
        )
        assertEquals(
            gridOrder.subList(anchorIndex + 1, gridOrder.size),
            repo.neighbours(ViewerOrigin.Person(person), anchor, false, 24).map { it.id.value },
        )
    }

    @Test
    fun aCollectionPagesInItsActiveSortNotAlwaysTaken() = runBlocking {
        catalog.seed(40)
        val library = catalog.db.libraryDao()
        val id =
            library.insertCollection(
                app.luma.core.database.model.CollectionEntity(
                    kind = 0,
                    name = "Trip",
                    itemCount = 0,
                    coverMediaId = null,
                    coverPinned = false,
                    createdAtMillis = 0,
                    updatedAtMillis = 0,
                    queryJson = null,
                    pinned = false,
                )
            )
        val media = catalog.db.mediaDao()
        val chosen = listOf(2L, 7L, 13L, 21L, 28L, 35L)
        val members = media.byIds(chosen)
        library.insertMembers(
            members.map {
                app.luma.core.database.model.CollectionMemberEntity(
                    id,
                    it.id,
                    0,
                    it.sortTakenMillis,
                )
            }
        )
        val repo = CatalogViewerNeighborsRepository(catalog.db, OpenVault, Dispatchers.IO)
        for (sort in MediaSort.entries) {
            val order = media.timeline(PageSql.members(id, sort, null, 100)).map { it.id }
            // Synthetic rows keep all three keys monotonic, so assert the *set and order* the
            // collection grid's own statement produces for this sort, not a hard-coded date list.
            val anchorIndex = order.size / 2
            val anchor = MediaId(order[anchorIndex])
            assertEquals(
                "before, $sort",
                order.subList(0, anchorIndex),
                repo.neighbours(ViewerOrigin.Collection(id, sort), anchor, true, 24).map {
                    it.id.value
                },
            )
            assertEquals(
                "after, $sort",
                order.subList(anchorIndex + 1, order.size),
                repo.neighbours(ViewerOrigin.Collection(id, sort), anchor, false, 24).map {
                    it.id.value
                },
            )
        }
    }

    @Test
    fun manualCollectionMembershipAndRevokedAccessBoundTheWindow() = runBlocking {
        catalog.seed(30)
        val dao = catalog.db.libraryDao()
        val id =
            dao.insertCollection(
                app.luma.core.database.model.CollectionEntity(
                    kind = 0,
                    name = "Trip",
                    itemCount = 0,
                    coverMediaId = null,
                    coverPinned = false,
                    createdAtMillis = 0,
                    updatedAtMillis = 0,
                    queryJson = null,
                    pinned = false,
                )
            )
        val members = catalog.db.mediaDao().byIds(listOf(2, 7, 13, 21, 28))
        dao.insertMembers(
            members.map {
                app.luma.core.database.model.CollectionMemberEntity(
                    id,
                    it.id,
                    0,
                    it.sortTakenMillis,
                )
            }
        )
        val ordered =
            members.sortedWith(
                compareByDescending<app.luma.core.database.model.MediaEntity> { it.sortTakenMillis }
                    .thenByDescending { it.id }
            )
        val anchor = MediaId(ordered[2].id)
        val repo = CatalogViewerNeighborsRepository(catalog.db, OpenVault, Dispatchers.IO)
        assertEquals(
            ordered.take(2).map { it.id },
            repo.neighbours(ViewerOrigin.Collection(id), anchor, true, 24).map { it.id.value },
        )
        assertEquals(
            ordered.drop(3).map { it.id },
            repo.neighbours(ViewerOrigin.Collection(id), anchor, false, 24).map { it.id.value },
        )
        assertTrue(repo.neighbours(ViewerOrigin.Collection(id), MediaId(1), false, 24).isEmpty())
        catalog.db.mediaDao().update(listOf(ordered[3].copy(accessible = 0)))
        assertEquals(
            listOf(ordered[4].id),
            repo.neighbours(ViewerOrigin.Collection(id), anchor, false, 24).map { it.id.value },
        )
    }
}
