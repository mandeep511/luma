package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.TextEncoderState
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.database.model.KvEntity
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchUnavailable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Residency is not encode time. A cold encoder load must report a calm transient state and survive
 * the query that found it cold, so the next query encodes inside the deadline instead of restarting
 * the load. Busy stays busy; the vector cache keeps a repeated query off the runtime.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SemanticPreparationTest {
    @Test
    fun coldEncoderPreparesWithoutCancellingTheLoadAndTheNextQuerySucceeds() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder = SimulatedEncoder(loadMs = 3_000, encodeMs = 40)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val index = index(catalog, scope)
                val engine = SearchEngine(catalog.db, index, encoder, scope, Dispatchers.IO)

                val first = engine.plan(SearchQuery(text = "black tshirt"))
                val startedAt = System.nanoTime()
                val (hits, reason) = engine.semanticHits(first, coarse = false)
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                assertEquals(SearchUnavailable.Preparing, reason)
                assertTrue("preparing has no semantic hits yet", hits.isEmpty())
                assertTrue(
                    "the final phase must stay bounded, was ${elapsedMs}ms",
                    elapsedMs < 5_000,
                )

                // The load was started on the engine's application scope, not the query's: it
                // finishes after the query already answered. A cancelled warm would never complete.
                withTimeout(15_000) { while (!encoder.ready) delay(20) }
                withTimeout(5_000) { while (encoder.completed.get() == 0) delay(20) }
                assertTrue("the first encode was cancelled", encoder.completed.get() > 0)

                // Same session, hot encoder: a different query encodes inside the 2.5 s budget.
                val second = engine.plan(SearchQuery(text = "blue shirt"))
                val secondAt = System.nanoTime()
                val (secondHits, secondReason) = engine.semanticHits(second, coarse = false)
                val secondMs = (System.nanoTime() - secondAt) / 1_000_000
                assertEquals(null, secondReason)
                assertEquals(1, secondHits.size)
                assertTrue(
                    "second query must fit the deadline, was ${secondMs}ms",
                    secondMs < 2_500,
                )
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun aThrottledRuntimeSurfacesBusyQuicklyAndLexicalHitsStillLand() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder =
            SimulatedEncoder(loadMs = 0, encodeMs = 0, unavailable = SearchUnavailable.RuntimeBusy)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val row = catalog.db.mediaDao().byId(1) ?: error("missing seed row")
                catalog.db
                    .mediaDao()
                    .update(
                        listOf(
                            row.copy(displayName = "black-tshirt.jpg", relativePath = "Pictures/")
                        )
                    )
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "black tshirt"))

                val startedAt = System.nanoTime()
                val (hits, reason) = engine.semanticHits(plan, coarse = false)
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                assertEquals(SearchUnavailable.RuntimeBusy, reason)
                assertTrue(hits.isEmpty())
                assertTrue("busy must surface at once, was ${elapsedMs}ms", elapsedMs < 1_000)

                // Genuine contention never blocks the literal sources.
                assertTrue(engine.lexicalHits(plan).isNotEmpty())
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun repeatedQueriesHitTheVectorCacheAndEncodeOnce() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder = CountingEncoder()
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)

                // A plain phrase (no colour+garment split) encodes once, then only the cache
                // answers.
                engine.semanticHits(engine.plan(SearchQuery(text = "sunset")), coarse = false)
                // Case and surrounding whitespace normalize to the same key.
                engine.semanticHits(engine.plan(SearchQuery(text = "Sunset")), coarse = false)
                engine.semanticHits(engine.plan(SearchQuery(text = " sunset ")), coarse = false)

                assertEquals("a repeated query must never re-encode", 1, encoder.encodes.get())
            } finally {
                scope.cancel()
            }
        }
    }

    /** One seeded photo with a committed unit vector, so semantic hits are real. */
    private suspend fun census(catalog: TestCatalog) {
        catalog.seed(1)
        val row = catalog.db.mediaDao().byId(1) ?: error("missing seed row")
        catalog.db.searchDao().putKv(KvEntity("ml.image.identity:1", "test:${row.revision}"))
    }

    private suspend fun index(catalog: TestCatalog, scope: CoroutineScope) =
        FlatVectorIndex(
                catalog.db,
                Clock { TestCatalog.NOW },
                scope,
                Dispatchers.IO,
                Dispatchers.Default,
            )
            .apply { put("test", listOf(1L to queryVector())) }

    private fun queryVector() = FloatArray(256) { if (it == 0) 1f else 0f }

    /**
     * A cold text encoder whose first encode pays the load (as the engine sees it when the pack has
     * just been verified). The load runs on this fake's own scope, so a cancelled caller would
     * leave [completed] at zero; that is how the test proves the engine did not cancel it.
     */
    private class SimulatedEncoder(
        private val loadMs: Long,
        private val encodeMs: Long,
        private val unavailable: SearchUnavailable? = null,
    ) : MlGateway by UnavailableMlGateway() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val loadLock = Any()
        private var load: Deferred<Unit>? = null

        @Volatile
        var ready = false
            private set

        val encodes = AtomicInteger()
        val completed = AtomicInteger()

        override fun textEncoderState(): TextEncoderState =
            if (unavailable != null || ready) TextEncoderState.Ready else TextEncoderState.Preparing

        override fun warmTextEncoder() = Unit

        override suspend fun embedText(text: String, supersede: String?): Embedding {
            encodes.incrementAndGet()
            if (unavailable != null) return Embedding.Unavailable(unavailable)
            loadOnce().await()
            delay(encodeMs)
            completed.incrementAndGet()
            return Embedding.Ok(queryVector(), "test")
        }

        private fun loadOnce(): Deferred<Unit> =
            synchronized(loadLock) {
                load
                    ?: scope
                        .async {
                            delay(loadMs)
                            ready = true
                        }
                        .also { load = it }
            }

        fun close() = scope.cancel()

        private fun queryVector() = FloatArray(256) { if (it == 0) 1f else 0f }
    }

    /** An always-hot encoder that refuses to answer twice for the same text. */
    private class CountingEncoder : MlGateway by UnavailableMlGateway() {
        val encodes = AtomicInteger()

        override fun textEncoderState(): TextEncoderState = TextEncoderState.Ready

        override suspend fun embedText(text: String, supersede: String?): Embedding {
            encodes.incrementAndGet()
            return Embedding.Ok(FloatArray(256) { if (it == 0) 1f else 0f }, "test")
        }
    }
}
