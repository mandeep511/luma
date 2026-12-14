package app.luma.core.ml.vector

import app.luma.core.ml.TestFs
import app.luma.core.ml.api.AssetSet
import app.luma.core.ml.api.Scope
import java.io.File
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorIndexTest {
    @Test
    fun batchMasksPreserveTombstonesAndFutureAppendsAcrossPartialWords() {
        val root = dir()
        val ids = (1L..132L).toList()
        val query = randomUnit(Random(7))
        VectorIndex(root, dims, segmentRows = 65).use { index ->
            index.recover(0)
            index.append(ids, query)
            index.setHidden(ids, true)
            index.forget(listOf(1L, 64L, 65L, 66L, 131L))
            index.setHidden(ids, false)
            assertEquals(127, index.search(query, Scope.All, 132).size)
            index.forgetAll()
            assertEquals(0, index.search(query, Scope.All, 132).size)
            index.append(listOf(65L), query)
            assertEquals(65L, index.search(query, Scope.All, 1).idAt(0))
        }
        VectorIndex(root, dims, segmentRows = 65).use { reopened ->
            reopened.recover(133)
            assertEquals(listOf(65L), reopened.search(query, Scope.All, 133).idsCopy().toList())
        }
    }

    @Test
    fun boundsLimitAndStopsWhenCoarseCallbackCancels() {
        VectorIndex(dir(), dims).use { index ->
            index.recover(0)
            val query = randomUnit(Random(1))
            index.append(listOf(42L), query)
            assertEquals(0, index.search(query, Scope.All, -1).size)
            assertEquals(1, index.search(query, Scope.All, Int.MAX_VALUE).size)
            var stop = false
            val result =
                index.search(query, Scope.All, 1, cancelled = { stop }) {
                    assertEquals(42L, it.idAt(0))
                    stop = true
                }
            assertTrue(stop)
            assertEquals(0, result.size)
        }
    }

    @Test
    fun publicationNeverReadsAnUncommittedReplacement() {
        val index = VectorIndex(dir(), 256)
        index.recover(0)
        index.append(listOf(9L), FloatArray(256) { if (it == 0) 1f else 0f })
        index.flush()
        assertTrue(index.vectorOf(9L, committedThrough = 0L) != null)
        index.append(listOf(9L), FloatArray(256) { if (it == 1) 1f else 0f })
        assertNull(index.vectorOf(9L, committedThrough = 0L))
        assertTrue(index.vectorOf(9L, committedThrough = 1L) != null)
        index.setHidden(listOf(9L), true)
        assertNull(index.vectorOf(9L, committedThrough = 1L))
        index.forget(listOf(9L))
        assertNull(index.vectorOf(9L, committedThrough = 1L))
    }

    private val dims = 256

    private fun dir(): File = TestFs.dir("vec")

    private fun randomUnit(r: Random): FloatArray {
        val v = FloatArray(dims) { (r.nextFloat() - 0.5f) }
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        for (i in v.indices) v[i] /= n
        return v
    }

    private fun fill(index: VectorIndex, n: Int, seed: Int = 1): List<FloatArray> {
        val r = Random(seed)
        return List(n) { i -> randomUnit(r).also { index.append(listOf(i.toLong() + 1), it) } }
    }

    @Test
    fun exactQueryRanksItselfFirstThroughAllThreeStages() {
        val index = VectorIndex(dir(), dims, segmentRows = 1_024, stageA = 300, stageB = 50)
        index.recover(0)
        val vs = fill(index, 3_000) // > stageA, so stage A runs; spans 3 segments
        var coarse = 0
        val hits = index.search(vs[1234], Scope.All, 10, onCoarse = { coarse = it.size })
        assertEquals(1235L, hits.idAt(0))
        assertEquals(10, coarse)
        assertTrue(hits.scoreAt(0) > 0.9f)
    }

    @Test
    fun hiddenAndForgottenAreNeverScored() {
        val index = VectorIndex(dir(), dims)
        index.recover(0)
        val vs = fill(index, 100)
        index.setHidden(listOf(5L), hide = true)
        assertTrue(
            (0 until index.search(vs[4], Scope.All, 100).size).none {
                index.search(vs[4], Scope.All, 100).idAt(it) == 5L
            }
        )
        index.setHidden(listOf(5L), hide = false)
        assertEquals(5L, index.search(vs[4], Scope.All, 1).idAt(0))
        index.forget(listOf(5L))
        assertNull(index.vectorOf(5L))
        assertFalse(index.search(vs[4], Scope.All, 100).idsCopy().contains(5L))
    }

    @Test
    fun scopeFiltersExactly() {
        val index = VectorIndex(dir(), dims)
        index.recover(0)
        val vs = fill(index, 200)
        val allow = AssetSet.of(longArrayOf(10, 20, 30))
        val hits = index.search(vs[9], Scope(allow = allow), 10)
        assertEquals(setOf(10L, 20L, 30L), hits.idsCopy().toSet())
        assertEquals(10L, hits.idAt(0))
        val denied = index.search(vs[9], Scope(deny = AssetSet.of(longArrayOf(10))), 1)
        assertTrue(denied.idAt(0) != 10L)
    }

    @Test
    fun recoveryTruncatesTheUncommittedTailAndKeepsMasks() {
        val d = dir()
        val index = VectorIndex(d, dims, segmentRows = 64)
        index.recover(0)
        val vs = fill(index, 100)
        index.setHidden(listOf(3L), hide = true)
        index.flush() // durable watermark = 100
        // 50 rows appended after the last flush are an orphan WAL tail: they were never made
        // durable, so the ledger's 100 must still bound them.
        for (i in 0 until 50) index.append(listOf((i + 101).toLong()), vs[i % 100])
        val reopened = VectorIndex(d, dims, segmentRows = 64)
        reopened.recover(100)
        assertEquals(100, reopened.size)
        assertNull("an unflushed row is not served", reopened.vectorOf(120L))
        assertTrue(reopened.vectorOf(50L) != null)
        assertNull("hidden survives restart", reopened.vectorOf(3L))
        assertEquals(50L, reopened.search(vs[49], Scope.All, 1).idAt(0))
    }

    @Test
    fun aLedgerThatForgotTheCorpusCannotTruncateAWrittenIndex() {
        val d = dir()
        val index = VectorIndex(d, dims, segmentRows = 64)
        index.recover(0)
        val vs = fill(index, 120)
        index.flush()
        // The regression: a space migration re-keys the ledger, so its global maxPayloadRef is -1
        // (hint 0) while the index still holds a complete, space-tagged corpus. That must never
        // zero the rows the catalog searches.
        val reopened = VectorIndex(d, dims, segmentRows = 64)
        reopened.recover(0)
        assertEquals("durable rows survive a misleading ledger hint", 120, reopened.size)
        assertEquals(1L, reopened.search(vs[0], Scope.All, 1).idAt(0))
    }

    @Test
    fun reembeddingTombstonesTheOldRow() {
        val index = VectorIndex(dir(), dims)
        index.recover(0)
        val r = Random(3)
        val a = randomUnit(r)
        val b = randomUnit(r)
        index.append(listOf(7L), a)
        index.append(listOf(7L), b)
        val hits = index.search(a, Scope.All, 10)
        assertEquals(1, hits.idsCopy().count { it == 7L })
    }

    @Test
    fun int8RoundTripStaysCloseToFp32() {
        val index = VectorIndex(dir(), dims)
        index.recover(0)
        val v = fill(index, 1)[0]
        val back = index.vectorOf(1L)!!
        var dot = 0f
        for (i in 0 until dims) dot += v[i] * back[i]
        val n = sqrt(back.sumOf { (it * it).toDouble() }).toFloat()
        assertTrue("cosine ${dot / n}", dot / n > 0.99f)
    }
}
