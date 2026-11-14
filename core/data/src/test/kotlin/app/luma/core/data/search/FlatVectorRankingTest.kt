package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.util.Clock
import app.luma.core.database.model.KvEntity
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FlatVectorRankingTest {
    @Test
    fun cosineWinnerIsNotDiscardedForManyTinySignDifferences() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                // SyntheticMediaSource includes videos; seed enough images to exceed 500.
                c.seed(602)
                val index = FlatVectorIndex(c.db, Clock { TestCatalog.NOW }, scope, Dispatchers.IO, Dispatchers.Default)
                val query = FloatArray(256) { if (it == 0) 1f else .0001f }
                val winner = FloatArray(256) { if (it == 0) 1f else -.0001f }
                val decoy = FloatArray(256) { when (it) { 0 -> .1f; 1 -> 1f; else -> .0001f } }
                index.put("test", (1L..602L).map { it to if (it == 602L) winner else decoy })
                for (row in c.db.mediaDao().visibleRows((1L..602L).toList())) {
                    c.db.searchDao().putKv(KvEntity("ml.image.identity:${row.id}", "test:${row.revision}"))
                }
                assertTrue(c.db.searchDao().currentImageIdsPage("test", 0, 1_000).size > FlatVectorIndex.PREFILTER_K)
                assertEquals(602L, index.search(FlatVectorIndex.normalized(query), null, 1).single().mediaId)
            } finally { scope.cancel() }
        }
    }

    @Test
    fun rerankUsesCosineOfDecodedVectorAsExampleSearchDoes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val index = FlatVectorIndex(c.db, Clock { TestCatalog.NOW }, scope, Dispatchers.IO, Dispatchers.Default)
                val vector = FloatArray(256) { when (it) { 0 -> .6f; 1 -> .8f; else -> 0f } }
                index.put("test", listOf(1L to vector))
                val row = c.db.mediaDao().byId(1)!!
                c.db.searchDao().putKv(KvEntity("ml.image.identity:1", "test:${row.revision}"))
                val decoded = index.vectorOf(1)!!
                val expected = decoded.indices.sumOf { (decoded[it] * vector[it]).toDouble() }.toFloat()
                assertEquals(expected, index.search(vector, null, 1).single().score, .00001f)
            } finally { scope.cancel() }
        }
    }
}
