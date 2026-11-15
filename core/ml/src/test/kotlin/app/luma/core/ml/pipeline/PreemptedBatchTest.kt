package app.luma.core.ml.pipeline

import app.luma.core.ml.api.Scope
import app.luma.core.ml.scheduler.prefetchEach
import app.luma.core.ml.space.FileSpaceJournal
import app.luma.core.ml.space.SpaceGate
import app.luma.core.ml.space.SpaceState
import app.luma.core.ml.space.VectorSpace
import app.luma.core.ml.vector.VectorIndex
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Preemption must leave the corpus consistent at **every** boundary, not just the convenient one.
 *
 * What is exercised is the production composition the executor relies on: [QueryYield]'s item
 * boundary, [prefetchEach]'s stop semantics, and a real [VectorIndex] (append / tombstone / flush /
 * recover). The per-item body below follows `EmbedImageExecutor`'s order — decode, invoke, append,
 * then hand the outcome to the ledger — because the executor itself cannot be constructed without a
 * `ContentResolver`. The device proof covers the real executor end to end.
 */
class PreemptedBatchTest {
    @Test
    fun preemptionAtEveryBoundaryKeepsRowCountLiveIdsAndVectorsConsistent() {
        for (boundary in Boundary.entries) {
            withCorpus("preempt-$boundary") { run ->
                val reference = referenceCorpus()
                val first = runBlocking { run.batch(boundary = boundary, stopAt = 2) }
                val second = runBlocking { run.batch(boundary = null, stopAt = -1) }
                assertTrue(
                    "$boundary: the corpus finished after the query (${first.size}+${second.size})",
                    first.size + second.size >= ASSETS.size,
                )

                assertEquals(
                    "$boundary: physical rows equal successful persists",
                    run.persists,
                    run.index.size,
                )
                assertEquals(
                    "$boundary: every asset has exactly one live row",
                    ASSETS.toSet(),
                    run.liveIds(),
                )
                for (id in ASSETS) {
                    // Re-claiming re-embeds and tombstones the older row, so the final vector is the
                    // one a run that was never preempted produces — never a second copy.
                    assertEquals(
                        "$boundary: final vector of $id matches a non-preempted run",
                        reference.liveVector(id)?.toList(),
                        run.liveVector(id)?.toList(),
                    )
                    assertEquals(
                        "$boundary: $id is ranked once, never duplicated",
                        1,
                        run.occurrencesOf(id),
                    )
                }
                // The WAL watermark survives a restart: no committed row lost, no tail served.
                assertEquals(
                    "$boundary: durable rows survive a reopen",
                    run.index.size,
                    run.reopenRowCount(),
                )
            }
        }
    }

    @Test
    fun anAbortedItemIsReclaimedAndReplacesItsRowInsteadOfDuplicatingIt() {
        withCorpus("preempt-repeat") { run ->
            // Abort after the append but before the batch can hand the outcome back: a process
            // death or a cancellation at the commit boundary is exactly this shape.
            runBlocking { run.batch(boundary = Boundary.DuringPersist, stopAt = 2) }
            val persistsAfterAbort = run.persists
            assertTrue("the aborted item really appended", run.index.size > 0)
            assertEquals("two items committed before the abort", 2, run.committed.size)

            runBlocking { run.batch(boundary = null, stopAt = -1) }
            // The aborted asset was appended twice (once orphaned) and has one live row.
            assertEquals(
                "one append per claimed item, including the orphaned re-claim",
                persistsAfterAbort + (ASSETS.size - 2),
                run.persists,
            )
            assertEquals("one physical row per persist", run.persists, run.index.size)
            assertEquals(ASSETS.toSet(), run.liveIds())
            for (id in ASSETS) assertEquals("$id ranked once", 1, run.occurrencesOf(id))
        }
    }

    @Test
    fun aCrashBetweenInvokeAndCursorResumesFromTheLastDurableBatch() {
        withCorpus("preempt-crash") { run ->
            runBlocking { run.batch(boundary = null, stopAt = -1, limit = 3) }
            val durableRows = run.index.size
            assertEquals(3, durableRows)
            // An append that never reached a flush: the WAL tail a crash drops.
            run.appendOrphan(ASSETS[5])
            assertTrue(run.index.size > durableRows)

            // Kill/reopen: the index keeps its durable watermark and drops the orphan tail.
            assertEquals(durableRows, run.reopenRowCount())
        }
    }

    @Test
    fun aYieldNeverTouchesTheSpaceRecordAndAPausedSpaceStillResumes() {
        val dir = Files.createTempDirectory("preempt-space").toFile()
        try {
            val gate = SpaceGate(FileSpaceJournal.under(dir))
            gate.adopt(CPU_SPACE)
            val before = requireNotNull(gate.record())
            withCorpus("preempt-space-idx") { run ->
                runBlocking {
                    run.batch(
                        boundary = Boundary.DuringDecode,
                        stopAt = 2,
                        space = CPU_SPACE,
                        gate = gate,
                    )
                }
                // A yield is a scheduler event, not a corpus event: the record is unchanged.
                assertEquals(before, gate.record())
                gate.requireAppend(CPU_SPACE)
                gate.requireSemantic(CPU_SPACE)

                // Thermal pause during the drain, then resume: the same write space continues.
                gate.pause()
                assertEquals(SpaceState.Paused, gate.state())
                val paused = runBlocking {
                    run.batch(
                        boundary = Boundary.BeforeDecode,
                        stopAt = 0,
                        space = CPU_SPACE,
                        gate = gate,
                    )
                }
                assertEquals("nothing is appended while paused", 0, paused.size)
                gate.resume()
                assertEquals(SpaceState.Active, gate.state())
                gate.requireAppend(CPU_SPACE)
                val resumed = runBlocking {
                    run.batch(boundary = null, stopAt = -1, space = CPU_SPACE, gate = gate)
                }
                assertTrue("the drain resumed after the thermal pause", resumed.isNotEmpty())
                assertEquals(ASSETS.toSet(), run.liveIds())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun awaitingAQueryIsBoundedSoIndexingCannotStarve() {
        val waiting = AtomicBoolean(true)
        val yields = ArrayList<String>()
        val yield =
            QueryYield(
                queryWaiting = { waiting.get() },
                onYield = { yields += it },
                yieldNanos = 40_000_000L,
            )
        val started = System.nanoTime()
        runBlocking { yield.awaitClear("embed.image") }
        val waitedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("gave up waiting at the bound, not never (${waitedMs}ms)", waitedMs in 30..1_000)
        assertTrue("waited while the query was still pending", waiting.get())
        assertEquals(1, yields.size)

        // Once queries stop, the batch is never yielded and every item is processed.
        waiting.set(false)
        assertFalse(yield.stopBeforeItem(8))
        assertFalse(yield.stopBeforeItem(8))
        assertEquals(2, yield.processed)
        assertFalse(yield.yielded)
    }

    // ------------------------------------------------------------------ harness

    /** The five points the executor's item loop can be preempted at. */
    private enum class Boundary {
        /** Nothing of the batch started: the query already had the engine. */
        BeforeDecode,
        /** A query arrives while this item's bytes are being read. */
        DuringDecode,
        /** A query arrives after the previous item's outcome: this item's invoke never starts. */
        BeforeInvoke,
        /** A query arrives after this item's append: its result is valid and is kept. */
        AfterInvoke,
        /** The append is durable but the outcome never reaches the ledger (process death). */
        DuringPersist,
    }

    private inline fun withCorpus(name: String, block: (CorpusRun) -> Unit) {
        val dir = Files.createTempDirectory(name).toFile()
        try {
            block(CorpusRun(dir, dims = 64, assets = ASSETS))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** The same corpus drained with no preemption at all: the vector every run must end on. */
    private fun referenceCorpus(): CorpusRun {
        val dir = Files.createTempDirectory("preempt-reference").toFile()
        val run = CorpusRun(dir, dims = 64, assets = ASSETS)
        runBlocking { run.batch(boundary = null, stopAt = -1) }
        return run
    }

    /**
     * One corpus drained in batches. [persists] counts successful appends; the ledger commit is
     * modelled by the ids [batch] hands back — everything else stays pending for the next batch.
     */
    private class CorpusRun(
        private val dir: File,
        private val dims: Int,
        private val assets: List<Long>,
    ) {
        val index = VectorIndex(dir, dims).also { it.recover(0) }
        var persists = 0
            private set

        /** What the ledger has committed. An item is pending until it lands here. */
        val committed = LinkedHashSet<Long>()
        private val waiting = AtomicBoolean(false)

        fun expected(id: Long): FloatArray {
            val raw = FloatArray(dims) { i -> (((id * 31 + i * 17) % 97) - 48).toFloat() }
            var norm = 0.0
            for (x in raw) norm += x * x
            val n = sqrt(norm).toFloat().coerceAtLeast(1e-6f)
            return FloatArray(dims) { raw[it] / n }
        }

        suspend fun batch(
            boundary: Boundary?,
            stopAt: Int,
            limit: Int = Int.MAX_VALUE,
            space: VectorSpace? = null,
            gate: SpaceGate? = null,
        ): List<Long> {
            if (gate?.state() == SpaceState.Paused) return emptyList()
            val pending = assets.filterNot { it in committed }.take(limit)
            if (pending.isEmpty()) return emptyList()
            waiting.set(boundary == Boundary.BeforeDecode)
            val yield = QueryYield(queryWaiting = { waiting.get() }, onYield = {})
            val done = ArrayList<Long>(pending.size)
            try {
                prefetchEach(
                    pending,
                    decode = { id ->
                        if (boundary == Boundary.DuringDecode && pending.indexOf(id) == stopAt) {
                            // A query arrives while this item's bytes are being read.
                            waiting.set(true)
                        }
                        id
                    },
                    stop = { yield.stopBeforeItem(pending.size) },
                ) { i, id, _ ->
                    space?.let { gate?.requireAppend(it) }
                    index.append(listOf(id), expected(id), space)
                    persists++
                    when {
                        boundary == Boundary.DuringPersist && i == stopAt ->
                            throw SimulatedCrash()
                        boundary == Boundary.AfterInvoke && i == stopAt -> {
                            // The result is valid and durable: it is kept, and the next item yields.
                            done += id
                            waiting.set(true)
                        }
                        boundary == Boundary.BeforeInvoke && i == stopAt -> {
                            // Set after the append so the *next* item's boundary sees it; this item
                            // is still committed.
                            done += id
                            waiting.set(true)
                        }
                        else -> done += id
                    }
                }
            } catch (crash: SimulatedCrash) {
                // The batch is abandoned; items with no outcome stay pending and are re-claimed.
            }
            index.flush()
            committed += done
            return done
        }

        /** One append that is never flushed (the WAL tail a crash drops). */
        fun appendOrphan(id: Long) {
            index.append(listOf(id), expected(id))
            persists++
        }

        fun liveVector(id: Long): FloatArray? = index.vectorOf(id)

        /** Assets with a live row. Duplicates are caught by [occurrencesOf], not by this set. */
        fun liveIds(): Set<Long> = assets.filter { liveVector(it) != null }.toSet()

        /** How many live rows a search for this asset's own vector returns for it. */
        fun occurrencesOf(id: Long): Int {
            val hits = index.search(expected(id), Scope.All, k = 64)
            return (0 until hits.size).count { hits.idAt(it) == id }
        }

        /** Rows a fresh process sees after its own recovery pass. */
        fun reopenRowCount(): Int {
            val reopened = VectorIndex(dir, dims)
            try {
                reopened.recover(0)
                return reopened.size
            } finally {
                reopened.close()
            }
        }

        private class SimulatedCrash : RuntimeException("simulated process death at persist")
    }

    private companion object {
        val ASSETS = listOf(11L, 12L, 13L, 14L, 15L, 16L)

        val CPU_SPACE =
            VectorSpace(
                producer = "embeddinggemma-2-tv-440m",
                backend = "cpu",
                model = "e301f74d",
                prep = "prep-v2-txt128-img70",
                dims = 64,
            )
    }
}
