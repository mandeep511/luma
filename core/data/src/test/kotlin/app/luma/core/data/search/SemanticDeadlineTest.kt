package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.TextEncoderState
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchUnavailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A busy embedding runtime must never leave the query without a final state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SemanticDeadlineTest {
    @Test
    fun aHangingResidentTextEmbeddingReturnsABoundedPreparingState() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                val gateway =
                    object : MlGateway by UnavailableMlGateway() {
                        // Residency alone does not prove that inference can acquire the runtime.
                        override fun textEncoderState() = TextEncoderState.Ready

                        override suspend fun embedText(
                            text: String,
                            supersede: String?,
                        ): Embedding {
                            delay(30_000)
                            return Embedding.Ok(FloatArray(256) { 0f }, "never")
                        }
                    }
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine = SearchEngine(catalog.db, index, gateway, scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "black tshirt"))
                val started = System.nanoTime()
                val (hits, reason) = engine.semanticHits(plan, coarse = false)
                val elapsedMs = (System.nanoTime() - started) / 1_000_000
                assertEquals(SearchUnavailable.Preparing, reason)
                assertTrue("no semantic hits from a timed-out phase", hits.isEmpty())
                assertTrue("deadline must be bounded, was ${elapsedMs}ms", elapsedMs < 5_000)
            } finally {
                scope.cancel()
            }
        }
    }
}
