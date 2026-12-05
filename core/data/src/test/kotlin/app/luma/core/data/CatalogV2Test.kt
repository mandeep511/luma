package app.luma.core.data

import androidx.room3.RoomRawQuery
import androidx.room3.withWriteTransaction
import app.luma.core.common.Outcome
import app.luma.core.data.api.WriteAttempt
import app.luma.core.data.library.CatalogCollectionsRepository
import app.luma.core.data.library.CatalogFavoritesRepository
import app.luma.core.data.library.CatalogFoldersRepository
import app.luma.core.data.library.CatalogTrashRepository
import app.luma.core.data.library.MoveEngine
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.search.SearchEngine
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.media.mediastore.MediaStoreWriter
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.UndoToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Catalog v2 behaviour on the real schema and triggers: folders, exclusion, Trash, collection
 * counts, cascades and the semantic index's visibility filter. Synthetic sources use the
 * Gallery-managed trash, so no MediaStore consent is involved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogV2Test {
    private val catalog = TestCatalog()
    private val db = catalog.db
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = Clock { TestCatalog.NOW }
    private val undo = UndoRegistry()
    private val writer = MediaStoreWriter(RuntimeEnvironment.getApplication(), Dispatchers.IO)
    private val settings =
        app.luma.core.preferences.SourceSettingsStore(
            app.luma.core.preferences.InMemorySettingsSource(),
            scope,
        )
    private val trash = CatalogTrashRepository(db, writer, undo, clock, Dispatchers.IO, settings)
    private val index = FlatVectorIndex(db, clock, scope, Dispatchers.IO, Dispatchers.Default)
    private val folders =
        CatalogFoldersRepository(
            db,
            writer,
            MoveEngine(db, writer, undo, clock, scope, Dispatchers.IO),
            UnavailableMlGateway(),
            index,
            Dispatchers.IO,
            Dispatchers.Default,
        )
    private val engine = SearchEngine(db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
    private val collections =
        CatalogCollectionsRepository(db, engine, undo, clock, Dispatchers.IO, Dispatchers.Default)
    private val favorites = CatalogFavoritesRepository(db, clock, Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
        catalog.close()
    }

    private suspend fun count(sql: String): Int = db.mediaDao().count(RoomRawQuery(sql))

    private suspend fun visible(): Int = catalog.timeline.layout(MediaSort.Taken).mediaCount

    private suspend fun folderId(): Long = db.folderDao().observeAll().first().single().id

    @Test
    fun syncCreatesFoldersAndTriggersKeepCountAndCover() = runBlocking {
        catalog.seed(500)
        val folder = db.folderDao().observeAll().first().single()
        assertEquals("DCIM/Camera", folder.relativePath)
        assertEquals("Camera", folder.displayName)
        assertEquals(500, folder.itemCount)
        val newest = count("SELECT id FROM media ORDER BY sort_taken DESC, id DESC LIMIT 1")
        assertEquals(newest.toLong(), folder.coverMediaId)
        assertEquals(0, count("SELECT COUNT(*) FROM media WHERE folder_id IS NULL"))
        // FTS rows follow the media rows.
        assertEquals(500, count("SELECT COUNT(*) FROM media_fts"))
    }

    @Test
    fun folderSummaryCarriesTheCoverCoordinatesACardDrawsInItsFirstFrame() = runBlocking {
        val source = catalog.seed(500)
        val newest = source.itemAt(0)
        val summary = folders.observeFolders().first().single()
        val cover = requireNotNull(summary.folder.cover) { "the summary lost its cover coordinates" }
        assertEquals(summary.folder.coverMediaId, cover.mediaId)
        assertEquals(newest.uri, cover.uri)
        assertEquals(newest.revision, cover.revision)
        assertEquals(newest.orientationDegrees, cover.rotationDegrees)
    }

    @Test
    fun excludingAFolderHidesItsItemsButKeepsTheFolder() = runBlocking {
        catalog.seed(200)
        val id = FolderId(folderId())
        assertTrue(folders.setExcluded(id, true) is Outcome.Success)
        assertEquals(0, visible())
        val summary = folders.observeFolder(id).first()!!
        assertTrue(summary.excluded)
        assertEquals(200, summary.folder.itemCount)
        // The folder view still pages its items.
        assertEquals(50, folders.mediaPage(id, MediaSort.Taken, null, 50).size)
        assertTrue(folders.setExcluded(id, false) is Outcome.Success)
        assertEquals(200, visible())
    }

    @Test
    fun trashHidesAtOnceAndUndoRestoresExactly() = runBlocking {
        catalog.seed(100)
        val ids = (1L..10L).map(::MediaId)
        val attempt = trash.trash(ids)
        assertTrue(attempt is WriteAttempt.Completed)
        assertEquals(90, visible())
        assertEquals(10, trash.observeCount().first())
        assertEquals(90, db.folderDao().observeAll().first().single().itemCount)
        val token: UndoToken = (attempt as WriteAttempt.Completed).value
        assertTrue(trash.undo(token) is Outcome.Success)
        assertEquals(100, visible())
        assertEquals(0, trash.observeCount().first())
        // A token is single-use.
        assertTrue(trash.undo(token) is Outcome.Failure)
    }

    /**
     * The "Keep deleted items for" setting is the deletion path's policy, not just a label:
     * Gallery-managed trash expires at trashedAt + the configured days.
     */
    @Test
    fun galleryManagedTrashExpiresAfterTheConfiguredKeepDays() = runBlocking {
        settings.set(app.luma.core.preferences.SettingKeys.LibraryTrashDays, 7)
        catalog.seed(10)
        assertTrue(trash.trash((1L..3L).map(::MediaId)) is WriteAttempt.Completed)
        val item = trash.observeTrash().first().first()
        assertEquals(7L * 24 * 60 * 60 * 1000, item.expiresAtMillis - item.trashedAtMillis)
    }

    @Test
    fun trashingMoreThanOneBindChunkStaysAtomicAndUndoable() = runBlocking {
        catalog.seed(1_000)
        val ids = (1L..1_000L).map(::MediaId)
        val attempt = trash.trash(ids)
        assertTrue(attempt is WriteAttempt.Completed)
        assertEquals(0, visible())
        assertEquals(1_000, trash.observeCount().first())
        val token: UndoToken = (attempt as WriteAttempt.Completed).value
        assertTrue(trash.undo(token) is Outcome.Success)
        assertEquals(1_000, visible())
        assertEquals(0, trash.observeCount().first())
    }

    @Test
    fun deleteForeverRemovesRowsAndSideRows() = runBlocking {
        catalog.seed(20)
        favorites.setFavorite(listOf(MediaId(1), MediaId(2)), true)
        trash.trash(listOf(MediaId(1)))
        assertTrue(trash.deleteForever(listOf(MediaId(1))) is WriteAttempt.Completed)
        assertEquals(0, count("SELECT COUNT(*) FROM media WHERE id = 1"))
        assertEquals(setOf(MediaId(2)), favorites.observeFavoriteIds().first())
        assertEquals(0, count("SELECT COUNT(*) FROM trash"))
        assertEquals(0, count("SELECT COUNT(*) FROM media_fts WHERE rowid = 1"))
    }

    @Test
    fun aThreeThousandPhotoCollectionWritesEveryMember() = runBlocking {
        // Select-all hands the whole visible library to `createManual`. SQLite caps bound variables
        // at 999, so this proves the chunked insert really writes 3,000 members in one transaction
        // instead of truncating or throwing — which is what the Create sheet asks of it.
        catalog.seed(3_000)
        val id =
            (collections.createManual("Everything", (1L..3_000L).map(::MediaId)) as Outcome.Success)
                .value
        assertEquals(3_000, collections.observeCollection(id).first()!!.itemCount)
        assertEquals(
            3_000,
            count("SELECT COUNT(*) FROM collection_members WHERE collection_id = ${id.value}"),
        )
    }

    @Test
    fun collectionCountsFollowMembershipAndVisibility() = runBlocking {
        catalog.seed(50)
        val id =
            (collections.createManual("Goa", (1L..10L).map(::MediaId)) as Outcome.Success).value
        assertEquals(10, collections.observeCollection(id).first()!!.itemCount)
        trash.trash(listOf(MediaId(1), MediaId(2), MediaId(3)))
        assertEquals(7, collections.observeCollection(id).first()!!.itemCount)
        assertEquals(7, collections.mediaPage(id, MediaSort.Taken, null, 100).size)
        val removed = (collections.remove(id, listOf(MediaId(4))) as Outcome.Success).value
        assertEquals(6, collections.observeCollection(id).first()!!.itemCount)
        collections.undo(removed)
        assertEquals(7, collections.observeCollection(id).first()!!.itemCount)
        val deleted = (collections.delete(id) as Outcome.Success).value
        collections.undo(deleted)
        assertEquals(7, collections.observeCollection(id).first()!!.itemCount)
    }

    @Test
    fun keysetPagesOfAFolderCoverItExactlyOnce() = runBlocking {
        catalog.seed(300)
        val id = FolderId(folderId())
        val seen = HashSet<Long>()
        var after: app.luma.core.model.TimelineItem? = null
        while (true) {
            val page = folders.mediaPage(id, MediaSort.Taken, after, 64)
            if (page.isEmpty()) break
            for (item in page) assertTrue(seen.add(item.id.value))
            after = page.last()
        }
        assertEquals(300, seen.size)
    }

    @Test
    fun vectorSearchRanksAndNeverReturnsHiddenItems() = runBlocking {
        catalog.seed(10)
        fun axis(i: Int) = FloatArray(256) { if (it == i) 1f else 0.01f }
        index.put("test", listOf(1L to axis(0), 2L to axis(1), 3L to axis(2)))
        for (id in 1L..3L) {
            val revision = db.mediaDao().byId(id)!!.revision
            db.searchDao()
                .putKv(
                    app.luma.core.database.model.KvEntity("ml.image.identity:$id", "test:$revision")
                )
        }
        val hits = index.search(FlatVectorIndex.normalized(axis(1)), allowed = null, k = 3)
        assertEquals(2L, hits.first().mediaId)
        trash.trash(listOf(MediaId(2)))
        index.invalidateVisibility()
        val after = index.search(FlatVectorIndex.normalized(axis(1)), allowed = null, k = 3)
        assertTrue(after.none { it.mediaId == 2L })
    }

    /**
     * The 500-candidate sign-bit prefilter used to drop 127 of the owner's 627 vectors, and up to 6
     * of the exact top 20. A corpus this small must be reranked exactly, and the returned list must
     * be one global descending order (the grid has no second page to reorder).
     */
    @Test
    fun smallCorpusIsRerankedExactlyWithoutPrefilterLoss() = runBlocking {
        catalog.seed(600)
        // About 1 in 12 synthetic items is a video; only images can hold a visual vector.
        val imageIds =
            (1L..620L)
                .mapNotNull { db.mediaDao().byId(it) }
                .filter { it.kind == 0 && it.accessible == 1 && it.hidden == 0 }
                .map { it.id }
        assertTrue(imageIds.size > 500)
        val updates = imageIds.mapIndexed { n, id ->
            val axis = n % 256
            id to FloatArray(256) { d -> if (d == axis) 1f else 0.001f }
        }
        index.put("test", updates)
        db.withWriteTransaction<Unit> {
            for (id in imageIds) {
                val revision = db.mediaDao().byId(id)!!.revision
                db.searchDao()
                    .putKv(
                        app.luma.core.database.model.KvEntity(
                            "ml.image.identity:$id",
                            "test:$revision",
                        )
                    )
            }
        }
        val q = FlatVectorIndex.normalized(FloatArray(256) { if (it == 5) 1f else 0f })
        val hits = index.search(q, allowed = null, k = 600)
        // Every resident vector is a candidate; the sign-bit prefilter must not drop any of them.
        assertEquals(imageIds.size, hits.size)
        assertTrue(hits.first().score > 0.9f)
        assertTrue(hits.zipWithNext().all { (a, b) -> a.score >= b.score })
    }

    @Test
    fun semanticFloorKeepsTheStrongBandNotAFixedCutoff() {
        // Relative to the query's own best score: 0.7 keeps >= 0.644, not everything above 0.08.
        assertEquals(
            0.7f * SearchEngine.STRONG_FLOOR_RATIO,
            SearchEngine.semanticFloor(0.7f),
            1e-6f,
        )
        assertEquals(0.08f, SearchEngine.semanticFloor(0.01f), 1e-6f)
        assertTrue(SearchEngine.semanticFloor(0.7f) > 0.6f)
    }
}
