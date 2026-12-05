package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.SemanticSpace
import app.luma.core.data.ml.SemanticSpaceState
import app.luma.core.data.ml.TextEncoderState
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.database.model.KvEntity
import app.luma.core.model.ImageQuery
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchUnavailable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SemanticSpaceRaceTest {
    @Test
    fun detachedOldEncodeCannotOverwriteANewerSpacesCachedQuery() = runBlocking {
        fixture { catalog, scope, index ->
            val gateway = SwitchingGateway(cold = true)
            val engine = SearchEngine(catalog.db, index, gateway, scope, Dispatchers.IO)
            val plan = engine.plan(SearchQuery(text = "shirt"))
            val old = async { engine.semanticUpdates(plan).toList() }
            gateway.started.await()
            gateway.publishNewSpace()
            assertEquals(1L, engine.semanticHits(plan, false).first.first().mediaId.value)
            gateway.release.complete(Unit)
            // Await the original subscription as well: the old application-owned encode must
            // have completed before checking that it did not overwrite the new-space cache.
            old.await()
            val replay = engine.semanticHits(plan, false)
            assertEquals(1L, replay.first.first().mediaId.value)
            assertEquals(
                "new-space query is cached, not replaced by the late old vector",
                2,
                gateway.calls,
            )
        }
    }

    @Test
    fun readyTextEncodeRejectsSpaceChangesDuringInference() = runBlocking {
        fixture { catalog, scope, index ->
            val gateway = SwitchingGateway(cold = false)
            val engine = SearchEngine(catalog.db, index, gateway, scope, Dispatchers.IO)
            val plan = engine.plan(SearchQuery(text = "shirt"))
            val result = async { engine.semanticHits(plan, false) }
            gateway.started.await()
            gateway.publishNewSpace()
            gateway.release.complete(Unit)
            val raced = result.await()
            assertEquals(SearchUnavailable.Rebuilding, raced.second)
            assertTrue(raced.first.isEmpty())
            assertEquals(1L, engine.semanticHits(plan, false).first.first().mediaId.value)
            assertEquals(2, gateway.calls)
        }
    }

    @Test
    fun readyImageEncodeRejectsSpaceChangesDuringInference() = runBlocking {
        fixture { catalog, scope, index ->
            val gateway = SwitchingGateway(cold = false)
            val engine = SearchEngine(catalog.db, index, gateway, scope, Dispatchers.IO)
            val plan = engine.plan(SearchQuery(image = ImageQuery(MediaId(3))))
            val result = async { engine.semanticHits(plan, false) }
            gateway.started.await()
            gateway.publishNewSpace()
            gateway.release.complete(Unit)
            val raced = result.await()
            assertEquals(SearchUnavailable.Rebuilding, raced.second)
            assertTrue(raced.first.isEmpty())
            assertEquals(1L, engine.semanticHits(plan, false).first.first().mediaId.value)
        }
    }

    private suspend fun fixture(
        block: suspend (TestCatalog, CoroutineScope, FlatVectorIndex) -> Unit
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            TestCatalog().use { catalog ->
                catalog.seed(3)
                for (id in 1L..2L) {
                    val revision = catalog.db.mediaDao().byId(id)!!.revision
                    catalog.db
                        .searchDao()
                        .putKv(KvEntity("ml.image.identity:$id", "test:$revision"))
                }
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                index.put("test", listOf(1L to vector(0), 2L to vector(1)))
                withTimeout(10_000) { block(catalog, scope, index) }
            }
        } finally {
            scope.cancel()
        }
    }

    private class SwitchingGateway(cold: Boolean) : MlGateway by UnavailableMlGateway() {
        @Volatile private var token = "old"
        @Volatile private var ready = !cold
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
            private set

        override fun semanticSpace() = SemanticSpace(SemanticSpaceState.Rebuilding, "test", token)

        override fun textEncoderState() =
            if (ready) TextEncoderState.Ready else TextEncoderState.Missing

        fun publishNewSpace() {
            token = "new"
            ready = true
        }

        override suspend fun embedText(text: String, supersede: String?) = encode()

        override suspend fun embedRegion(mediaId: MediaId, region: NormBox?, supersede: String?) =
            encode()

        private suspend fun encode(): Embedding {
            calls++
            if (calls == 1) {
                started.complete(Unit)
                release.await()
                return Embedding.Ok(vector(1), "test")
            }
            return Embedding.Ok(vector(0), "test")
        }
    }

    companion object {
        private fun vector(axis: Int) = FloatArray(256) { if (it == axis) 1f else 0f }
    }
}
