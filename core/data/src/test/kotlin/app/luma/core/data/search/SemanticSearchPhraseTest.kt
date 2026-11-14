package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.model.SearchQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SemanticSearchPhraseTest {
    @Test
    fun compoundDescriptionIsEmbeddedWholeAndLiteralTermsAreConjoined() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                val requests = mutableListOf<String>()
                val gateway = object : MlGateway by UnavailableMlGateway() {
                    override suspend fun embedText(text: String, supersede: String?): Embedding {
                        requests += text
                        return Embedding.Ok(FloatArray(256) { if (it == 0) 1f else 0f }, "test")
                    }
                }
                val index = FlatVectorIndex(catalog.db, Clock { TestCatalog.NOW }, scope, Dispatchers.IO, Dispatchers.Default)
                val engine = SearchEngine(catalog.db, index, gateway, scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "black tshirt"))
                assertEquals("\"black\"* \"tshirt\"*", plan.fts)
                assertEquals("black tshirt", plan.semanticText)
                engine.semanticHits(plan, coarse = false)
                assertEquals(listOf("black tshirt"), requests)
            } finally {
                scope.cancel()
            }
        }
    }
}
