package app.luma.core.data

import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.SemanticSpace
import app.luma.core.data.ml.SemanticSpaceState
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.search.SearchEngine
import app.luma.core.data.util.Clock
import app.luma.core.database.model.KvEntity
import app.luma.core.ml.api.ImageVectorPage
import app.luma.core.ml.space.MemorySpaceJournal
import app.luma.core.ml.space.MigrationProgress
import app.luma.core.ml.space.SpaceGate
import app.luma.core.ml.space.SpaceState
import app.luma.core.ml.space.VectorSpace
import app.luma.core.ml.space.VectorSpaceStore
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchUnavailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The rollback path, end to end on a real catalog: a migration may drain batches, but undoing it
 * must restore the old (complete) corpus with the same rows and vectors, and only the explicit drop
 * may delete anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpaceRollbackTest {
    private val cpu =
        VectorSpace(
            producer = "embeddinggemma-2-tv-440m",
            backend = "cpu",
            model = "e301f74d",
            prep = ImageVectorPage.LEGACY_CPU_PREP,
            dims = 256,
        )
    private val gpu = cpu.copy(backend = "gpu")
    private val legacy = VectorSpaceStore.id(cpu)
    private val gpuStore = VectorSpaceStore.id(gpu)

    @Test
    fun undoRestoresTheOldCorpusWithoutWritingAVector() = runBlocking {
        TestCatalog().use { c ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val gate = SpaceGate(MemorySpaceJournal()).also { it.adopt(cpu) }
            try {
                c.seed(3)
                val index = index(c, scope)
                val engine = SearchEngine(c.db, index, SpaceAwareGateway(gate, oneHot(0)), scope, Dispatchers.IO)
                publishCpu(c, index)
                val cpuSignatures = signatures(c)
                val rowsBefore = rows(c)
                assertEquals(listOf(1L), semantic(engine).first.map { it.mediaId.value })

                // Migrate and drain exactly one target batch.
                gate.beginMigration(gpu, "gpu-1")
                index.put(gpuStore, listOf(1L to oneHot(200)), setOf(1L), activate = false)
                MigrationProgress(gate).onBatchCommitted(1)
                assertEquals(1L, gate.record()!!.completedBatches)
                assertEquals(rowsBefore + 1, rows(c))

                // While rebuilding, search keeps answering from the ACTIVE (cpu) space; the target
                // batch is never ranked. This is the "search never goes dark" contract.
                val (duringHits, duringReason) =
                    engine.semanticHits(engine.plan(SearchQuery(text = "x")), coarse = false)
                assertTrue("semantic answers during a rebuild", duringHits.isNotEmpty())
                assertNull("a rebuild is not 'unavailable'", duringReason)
                assertEquals(
                    "the answer comes from the active space, not the target",
                    listOf(1L),
                    duringHits.map { it.mediaId.value },
                )

                // Undo: no vector write, the same rows, the same corpus, searchable again.
                val seqBeforeUndo = c.db.searchDao().maxSeq()
                val restored = gate.cancel()!!
                assertEquals(SpaceState.Active, restored.state)
                assertEquals(cpu, restored.active)
                assertEquals(
                    "the restored store id is the legacy CPU id",
                    ImageVectorPage.MODEL,
                    VectorSpaceStore.id(restored.active),
                )
                assertEquals("undo writes no vectors", seqBeforeUndo, c.db.searchDao().maxSeq())
                assertEquals("undo deletes nothing", rowsBefore + 1, rows(c))
                assertEquals("the CPU bytes are untouched", cpuSignatures, signatures(c))
                assertEquals(listOf(1L), semantic(engine).first.map { it.mediaId.value })
                assertNotNull(index.vectorOf(1L))
                index.refresh()
                assertEquals(listOf(1L), semantic(engine).first.map { it.mediaId.value })

                // Only the explicit drop removes the target rows; the CPU corpus is untouched.
                assertEquals(1, index.deleteInactive())
                assertEquals(rowsBefore, rows(c))
                assertNull(c.db.searchDao().vectorOf(1L, gpuStore))
                assertNotNull(c.db.searchDao().vectorOf(1L, legacy))
                assertEquals(0, index.deleteInactive())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun onlyTheExplicitDropDeletesOldSpaceRows() = runBlocking {
        TestCatalog().use { c ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val gate = SpaceGate(MemorySpaceJournal()).also { it.adopt(cpu) }
            try {
                c.seed(3)
                val index = index(c, scope)
                publishCpu(c, index)
                val oldSpace = signatures(c)
                assertEquals(3, oldSpace.size)

                // Every forward/publication path the app can take, one after another.
                gate.beginMigration(gpu, "gpu-1")
                index.put(
                    gpuStore,
                    listOf(1L to oneHot(200), 2L to oneHot(201), 3L to oneHot(202)),
                    setOf(1L, 2L, 3L),
                    activate = false,
                )
                assertEquals("inactive target rows coexist", oldSpace, signatures(c))
                gate.recordProgress(2)
                gate.complete()
                assertEquals("completing deletes nothing", oldSpace, signatures(c))
                index.publish(gpuStore)
                index.refresh()
                index.search(oneHot(0), null, 10)
                assertEquals("publishing deletes nothing", oldSpace, signatures(c))
                index.publish(legacy)
                assertEquals("switching back deletes nothing", oldSpace, signatures(c))

                // Now the GPU store is active again; the drop removes exactly the old space.
                index.publish(gpuStore)
                assertEquals(3, index.deleteInactive())
                for (id in 1L..3L) {
                    assertNull("the old CPU row is gone only now", c.db.searchDao().vectorOf(id, legacy))
                    assertNotNull(c.db.searchDao().vectorOf(id, gpuStore))
                }
                assertEquals("dropping twice is a no-op", 0, index.deleteInactive())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aCrashBeforeTheFirstTargetBatchLeavesTheOldSpaceSearchable() = runBlocking {
        TestCatalog().use { c ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val gate = SpaceGate(MemorySpaceJournal()).also { it.adopt(cpu) }
            try {
                c.seed(3)
                val index = index(c, scope)
                val engine = SearchEngine(c.db, index, SpaceAwareGateway(gate, oneHot(0)), scope, Dispatchers.IO)
                publishCpu(c, index)
                val rowsBefore = rows(c)
                val seqBefore = c.db.searchDao().maxSeq()

                gate.beginMigration(gpu, "gpu-1")
                // Nothing durable was produced; the restart path restores instead of stranding.
                val restored = gate.rollbackUnstartedMigration()!!
                assertEquals(cpu, restored.active)
                assertEquals(SpaceState.Active, restored.state)
                assertEquals(rowsBefore, rows(c))
                assertEquals(seqBefore, c.db.searchDao().maxSeq())
                assertEquals(listOf(1L), semantic(engine).first.map { it.mediaId.value })

                // A migration with real progress is not silently rolled back.
                gate.beginMigration(gpu, "gpu-2")
                gate.recordProgress(1)
                assertNull(gate.rollbackUnstartedMigration())
            } finally {
                scope.cancel()
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun index(c: TestCatalog, scope: CoroutineScope) =
        FlatVectorIndex(c.db, Clock { TestCatalog.NOW }, scope, Dispatchers.IO, Dispatchers.Default)

    /** The corpus the device already has: three CPU-space vectors and their identities. */
    private suspend fun publishCpu(c: TestCatalog, index: FlatVectorIndex) {
        val rows = ArrayList<Pair<Long, FloatArray>>(3)
        for (id in 1L..3L) {
            val revision = c.db.mediaDao().byId(id)!!.revision
            c.db.searchDao().putKv(KvEntity(mlIdentity(id), "$legacy:$revision"))
            rows += id to oneHot((id - 1).toInt())
        }
        index.put(legacy, rows, replaceIdentities = setOf(1L, 2L, 3L), activate = true)
    }

    private suspend fun semantic(engine: SearchEngine) =
        engine.semanticHits(engine.plan(SearchQuery(text = "x")), coarse = false)

    private suspend fun rows(c: TestCatalog): Int =
        c.db.mediaDao().count(androidx.room3.RoomRawQuery("SELECT COUNT(*) FROM media_vectors"))

    /** Asset id to its exact (bits, quant) bytes, so "unchanged" is byte equality. */
    private suspend fun signatures(c: TestCatalog): Map<Long, String> {
        val out = HashMap<Long, String>()
        val dao = c.db.searchDao()
        for (id in 1L..3L) {
            val row = dao.vectorOf(id, legacy) ?: continue
            out[id] = row.bits.joinToString("") { "%02x".format(it) } + ":" +
                row.quant.joinToString("") { "%02x".format(it) }
        }
        return out
    }

    private fun mlIdentity(id: Long) = app.luma.core.data.ml.MlResultsBridge.identityKey(id)

    private fun oneHot(dim: Int): FloatArray = FloatArray(256).also { it[dim] = 1f }

    /**
     * Mirrors `CoreMlGateway.semanticSpace()` on top of the real gate, so the search engine sees the
     * same publication state the app would.
     */
    private class SpaceAwareGateway(
        private val gate: SpaceGate,
        private val vector: FloatArray,
    ) : MlGateway by UnavailableMlGateway() {
        override fun semanticSpace(): SemanticSpace {
            val record = gate.record() ?: return SemanticSpace.Unknown
            return SemanticSpace(
                state =
                    if (record.state == SpaceState.Active) SemanticSpaceState.Active
                    else SemanticSpaceState.Rebuilding,
                storeId = VectorSpaceStore.id(record.writeSpace),
                token = "${record.state}|${record.active.marker()}|${record.writeSpace.marker()}",
            )
        }

        // Mirrors CoreMlGateway: only an unreadable/absent record refuses a query. A rebuild keeps
        // answering from the active space, so the gate is about readability, not state.
        override suspend fun embedText(text: String, supersede: String?): Embedding =
            if (!semanticSpace().readable) Embedding.Unavailable(SearchUnavailable.Rebuilding)
            else Embedding.Ok(vector, ImageVectorPage.MODEL)
    }
}
