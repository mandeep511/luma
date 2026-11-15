package app.luma.core.data

import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.database.model.KvEntity
import app.luma.core.ml.api.ImageVectorPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Requirement: the existing CPU-space vectors stay in their rows, tagged, so they are excluded from
 * the active GPU space but survive as rollback insurance. Publishing the new space is one write; the
 * old rows are still on disk, and only an explicit cleanup deletes them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VectorSpaceTaggingTest {
    private val cpuModel = ImageVectorPage.MODEL
    private val gpuModel =
        "${ImageVectorPage.MODEL}|embeddinggemma-2-tv-440m|gpu|e301f74d|prep-v2-txt128-img70|256"
    private val vector = FloatArray(256) { if (it == 0) 1f else 0f }

    @Test
    fun theOldSpaceStaysTaggedAndUnsearchedUntilAnExplicitDrop() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(2)
                val index =
                    FlatVectorIndex(
                        c.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                writeSpace(c, index, cpuModel, activate = true)
                index.refresh()
                assertEquals(2, index.search(vector, null, 10).size)

                // The migration writes the target tagged and inactive: nothing of it is searchable,
                // and the CPU corpus keeps answering.
                writeSpace(c, index, gpuModel, activate = false)
                index.refresh()
                assertEquals(2, index.search(vector, null, 10).size)
                assertEquals("both spaces are on disk", 4, c.vectorRowCount())

                // Publication is one explicit boundary.
                index.publish(gpuModel)
                index.refresh()
                assertEquals(2, index.search(vector, null, 10).size)
                assertEquals("the CPU rows are still there", 4, c.vectorRowCount())

                // Only the explicit cleanup drops the rollback corpus.
                assertEquals(2, index.deleteInactive())
                assertEquals(2, c.vectorRowCount())
                assertEquals(2, index.search(vector, null, 10).size)
                assertTrue(index.modelName() == gpuModel)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aPublishedSpaceWithoutItsRowsKeepsTheOldOneSearchable() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val index =
                    FlatVectorIndex(
                        c.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                writeSpace(c, index, cpuModel, activate = true)
                index.refresh()
                // Publishing a store id that was never written must not blank the corpus.
                index.publish(gpuModel)
                index.refresh()
                assertEquals(1, index.search(vector, null, 10).size)
            } finally {
                scope.cancel()
            }
        }
    }

    private suspend fun writeSpace(
        c: TestCatalog,
        index: FlatVectorIndex,
        model: String,
        activate: Boolean,
    ) {
        val rows = ArrayList<Pair<Long, FloatArray>>(2)
        for (id in 1L..2L) {
            val row = c.db.mediaDao().byId(id) ?: continue
            // Mirrors MlResultsBridge: the per-asset identity marker moves only at publication, so
            // writing an inactive target space cannot hide the old corpus.
            if (activate) {
                c.db.searchDao().putKv(KvEntity(MlResultsBridge.identityKey(id), "$model:${row.revision}"))
            }
            rows += id to vector
        }
        index.put(model, rows, replaceIdentities = rows.map { it.first }.toSet(), activate = activate)
    }

    private suspend fun TestCatalog.vectorRowCount(): Int =
        db.mediaDao()
            .count(androidx.room3.RoomRawQuery("SELECT COUNT(*) FROM media_vectors"))
}
