package app.luma.core.data

import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.database.model.KvEntity
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageVectorLifecycleTest {
    private val vector = FloatArray(256) { if (it == 0) 1f else 0f }
    private val model = app.luma.core.ml.api.ImageVectorPage.MODEL

    @Test
    fun concurrentReplacementCannotRankUsingResidentOldPixels() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.ThreadPoolExecutor(1, 1, 0L,
            java.util.concurrent.TimeUnit.MILLISECONDS, java.util.concurrent.LinkedBlockingQueue())
        val compute = executor.asCoroutineDispatcher()
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val index = FlatVectorIndex(c.db, Clock { TestCatalog.NOW }, scope, Dispatchers.IO, compute)
                publish(c, index, 1)
                index.refresh()
                // Block only the computation lane after the old vector was loaded; publication
                // remains on IO and atomically replaces identity and bytes before scoring returns.
                executor.submit { entered.countDown(); release.await(10, java.util.concurrent.TimeUnit.SECONDS) }
                assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                val query = async { index.search(vector, null, 10) }
                // Await query dispatch without an arbitrary sleep.
                withTimeout(10_000) { while (executor.queue.isEmpty()) yield() }
                val source = c.db.mediaDao().byId(1)!!
                c.db.mediaDao().update(listOf(source.copy(revision = source.revision + 1)))
                c.db.searchDao().putKv(KvEntity(MlResultsBridge.identityKey(1), "$model:${source.revision + 1}"))
                index.put(model, listOf(1L to FloatArray(256) { if (it == 1) 1f else 0f }), setOf(1L))
                release.countDown()
                assertTrue("A newly current DB identity cannot certify old resident pixels", query.await().isEmpty())
                assertNotNull(index.vectorOf(1))
            } finally { release.countDown(); scope.cancel(); compute.close() }
        }
    }

    @Test
    fun changedRevisionImmediatelySuppressesRankedAndExampleVectors() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val index = index(c, scope)
                publish(c, index, 1)
                assertEquals(1L, index.search(vector, null, 10).single().mediaId)
                assertNotNull(index.vectorOf(1))
                val source = c.db.mediaDao().byId(1)!!
                c.db.mediaDao().update(listOf(source.copy(revision = source.revision + 1)))
                assertTrue("Old image must disappear before replacement inference", index.search(vector, null, 10).isEmpty())
                assertNull("Image query must not use obsolete pixels", index.vectorOf(1))
                publish(c, index, 1)
                assertEquals(1L, index.search(vector, null, 10).single().mediaId)
            } finally { scope.cancel() }
        }
    }

    @Test
    fun unchangedVectorReplayDoesNotAdvanceThePublicationSequence() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(1)
                val index = index(catalog, scope)
                publish(catalog, index, 1)
                val sequence = catalog.db.searchDao().maxSeq()

                assertTrue(index.put(model, listOf(1L to vector.copyOf())).isEmpty())
                assertEquals(sequence, catalog.db.searchDao().maxSeq())

                val updated = FloatArray(256) { if (it == 1) 1f else 0f }
                assertEquals(listOf(1L), index.put(model, listOf(1L to updated)))
                assertTrue(catalog.db.searchDao().maxSeq() > sequence)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sequenceSurvivesDeletionToZeroAndIndexRestart() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(3)
                val index = index(c, scope)
                publish(c, index, 1)
                assertEquals(1L, index.search(vector, null, 10).single().mediaId)
                val firstSeq = c.db.searchDao().maxSeq()
                c.db.mediaDao().deleteByIds(listOf(1L))
                assertEquals(0L, c.db.searchDao().maxSeq())
                publish(c, index, 2)
                assertTrue("Sequence must retain deleted high water", c.db.searchDao().maxSeq() > firstSeq)
                index.invalidateVisibility()
                assertEquals(2L, index.search(vector, null, 10).single().mediaId)
                val secondSeq = c.db.searchDao().maxSeq()
                c.db.mediaDao().deleteByIds(listOf(2L))
                val reopened = index(c, scope)
                publish(c, reopened, 3)
                assertTrue("New index must read durable high water", c.db.searchDao().maxSeq() > secondSeq)
                assertEquals(3L, reopened.search(vector, null, 10).single().mediaId)
            } finally { scope.cancel() }
        }
    }

    @Test
    fun legacyIdentitylessVectorsFailClosed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val index = index(c, scope)
                index.put(model, listOf(1L to vector))
                assertTrue(index.search(vector, null, 10).isEmpty())
                assertNull(index.vectorOf(1))
            } finally { scope.cancel() }
        }
    }

    @Test
    fun sequenceSurvivesCatalogCloseAndReopenAfterLastVectorDeletion() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val path =
            java.io.File.createTempFile("image-vector-lifecycle", ".db").apply {
                deleteOnExit()
            }.absolutePath
        try {
            var firstSeq = 0L
            TestCatalog(databaseName = path).use { c ->
                c.seed(2)
                publish(c, index(c, scope), 1)
                firstSeq = c.db.searchDao().maxSeq()
                c.db.mediaDao().deleteByIds(listOf(1L))
                assertEquals(0L, c.db.searchDao().maxSeq())
            }
            TestCatalog(databaseName = path).use { c ->
                val index = index(c, scope)
                publish(c, index, 2)
                assertTrue(c.db.searchDao().maxSeq() > firstSeq)
                assertEquals(2L, index.search(vector, null, 10).single().mediaId)
            }
        } finally {
            scope.cancel()
            for (suffix in listOf("", "-wal", "-shm")) java.io.File(path + suffix).delete()
        }
    }

    @Test
    fun legacyCatalogHighWaterIsRetainedBeforeItsLastRowIsDeleted() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(2)
                publish(c, index(c, scope), 1)
                val oldSeq = c.db.searchDao().maxSeq()
                // Simulate a catalog written by the previous version, before durable high water.
                c.db.searchDao().deleteIdentityKeys(listOf("ml.image.sequence"))
                val resident = index(c, scope)
                assertEquals(1L, resident.search(vector, null, 10).single().mediaId)
                c.db.mediaDao().deleteByIds(listOf(1L))
                publish(c, resident, 2)
                assertTrue("Reading an upgraded catalog must preserve its old sequence", c.db.searchDao().maxSeq() > oldSeq)
                assertEquals(2L, resident.search(vector, null, 10).single().mediaId)
            } finally { scope.cancel() }
        }
    }

    private fun index(c: TestCatalog, scope: CoroutineScope) =
        FlatVectorIndex(c.db, Clock { TestCatalog.NOW }, scope, Dispatchers.IO, Dispatchers.Default)

    private suspend fun publish(c: TestCatalog, index: FlatVectorIndex, id: Long) {
        val revision = c.db.mediaDao().byId(id)!!.revision
        c.db.searchDao().putKv(KvEntity(MlResultsBridge.identityKey(id), "$model:$revision"))
        index.put(model, listOf(id to vector), setOf(id))
    }
}
