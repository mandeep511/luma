package app.luma.core.ml.models

import app.luma.core.ml.api.ResidencyLevel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The owner-reported bug: with the corpus draining, a search said "indexing is going on, only
 * showing exact results". The cause was not the publication boundary — it was that the index role
 * held the single engine and the query role built a *different* one, so every query paid a close +
 * open (4.9 s measured on the Pixel 9) and missed the 2.5 s semantic deadline.
 *
 * These tests pin the replacement contract: **one engine, one invoke mutex, query priority at item
 * boundaries**.
 */
class QueryPreemptionTest {
    @Test
    fun aQueryDuringAnActiveBatchGetsTheEngineInsideItsBoundAndReusesIt() {
        val engines = CountingEngines(invokeMillis = 120)
        val slot = openSlot(engines)
        // Warm the bulk path once so the engine shape is settled before the contention starts.
        slot.embedImage(byteArrayOf(0), EmbeddingRole.Index)
        val configsBefore = engines.configs.size

        val stop = AtomicBoolean(false)
        val bulkItems = AtomicInteger()
        val bulk =
            thread(name = "test-bulk") {
                while (!stop.get()) {
                    slot.embedImage(byteArrayOf(1), EmbeddingRole.Index)
                    bulkItems.incrementAndGet()
                }
            }
        awaitUntil { engines.invokesInFlight() > 0 }

        val started = System.nanoTime()
        val vector = slot.embedText("red car", EmbeddingRole.Query)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertTrue("the query returned a vector", vector.isNotEmpty())
        // One in-flight invoke (120 ms) + the encode, well inside the 2.5 s semantic deadline.
        assertTrue("query waited too long: ${elapsedMs}ms", elapsedMs < 2_000)
        // The query did not reopen the engine: it encoded on the batch's engine.
        assertEquals(
            "a query must not build a second engine shape",
            configsBefore,
            engines.configs.size,
        )
        assertEquals("exactly one live engine", 1, engines.maxLive)
        assertEquals(1, engines.live)

        stop.set(true)
        bulk.join()
        assertTrue("indexing kept making progress", bulkItems.get() > 0)
    }

    @Test
    fun theQueryPathNeverOpensASecondEngineWhileIndexing() {
        val engines = CountingEngines()
        val slot = openSlot(engines)
        slot.embedImage(byteArrayOf(1), EmbeddingRole.Index)
        assertEquals(1, engines.configs.size)

        // Text and image queries, alternating with index invokes: still one engine, never two.
        repeat(3) {
            slot.embedText("dog on a beach", EmbeddingRole.Query)
            slot.embedImage(byteArrayOf(2), EmbeddingRole.Index)
        }
        assertEquals("no reopen for either role", 1, engines.configs.size)
        assertEquals(1, engines.live)
        assertEquals(1, engines.maxLive)
        // The engine is still the accelerated shape the corpus was built with.
        assertTrue(slot.activePlan.spaceFor(EmbeddingRole.Query, vision = false, 256).backend == "gpu")
    }

    @Test
    fun aQueryGivesUpInsteadOfBlockingForeverWhenAnInvokeOutlastsTheBound() {
        // A 3 s invoke is longer than the query's bound: the query must report busy, not hang.
        val engines = CountingEngines(invokeMillis = 3_000)
        val slot = openSlot(engines)
        val bulk = thread(name = "test-slow-bulk") { slot.embedImage(byteArrayOf(1), EmbeddingRole.Index) }
        awaitUntil { engines.invokesInFlight() > 0 }

        val started = System.nanoTime()
        var busy: EmbeddingQueryBusy? = null
        try {
            slot.embedText("red car", EmbeddingRole.Query)
        } catch (e: EmbeddingQueryBusy) {
            busy = e
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("expected a busy result rather than a hang", busy != null)
        assertTrue("gave up near the bound: ${elapsedMs}ms", elapsedMs < 2_500)
        bulk.join()
        // The invoke was never cancelled and the engine is still whole.
        assertEquals(1, engines.live)
        assertEquals(1, engines.maxLive)
    }

    @Test
    fun repeatedQueriesCoalesceAndIndexingResumesWhenTheyStop() {
        val engines = CountingEngines(invokeMillis = 60)
        val slot = openSlot(engines)
        slot.embedImage(byteArrayOf(0), EmbeddingRole.Index)
        val bulkRunning = AtomicBoolean(true)
        val bulkItems = AtomicInteger()
        val bulk =
            thread(name = "test-bulk") {
                while (bulkRunning.get()) {
                    slot.embedImage(byteArrayOf(1), EmbeddingRole.Index)
                    bulkItems.incrementAndGet()
                }
            }

        repeat(8) { slot.embedText("query $it", EmbeddingRole.Query) }
        val afterQueries = bulkItems.get()
        awaitUntil(timeoutMillis = 3_000) { bulkItems.get() >= afterQueries + 2 }
        bulkRunning.set(false)
        bulk.join()

        assertEquals("no query reopened the engine", 1, engines.configs.size)
        assertTrue("indexing resumed once the queries stopped", bulkItems.get() > afterQueries)
    }

    private fun openSlot(engines: CountingEngines): EmbeddingGemmaSlot =
        EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
            .also {
                it.requestRole(EmbeddingRole.Index)
                it.stepUp(ResidencyLevel.OnDisk)
                it.stepUp(ResidencyLevel.Mapped)
            }

    private fun awaitUntil(timeoutMillis: Long = 1_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "condition not reached in ${timeoutMillis}ms" }
            Thread.sleep(2)
        }
    }
}
