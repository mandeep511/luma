package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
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

/** The Documents scope must not hide the exact filename/OCR proof of a document. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DocumentsScopeTest {
    @Test
    fun exactOcrHitSurvivesTheDocumentsScope() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(2)
                val image = catalog.db.mediaDao().byId(1)
                    ?: catalog.db.mediaDao().byId(2)
                    ?: error("seed produced no media")
                catalog.db.searchDao().setFtsOcr(image.id, "aadhar card number 1234")
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine = SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
                val plan =
                    engine.plan(
                        SearchQuery(
                            text = "aadhar",
                            scope = SearchScope(hasText = true),
                        )
                    )
                val hits = engine.textHits(plan)
                assertTrue("exact OCR hit was filtered by the Documents scope", hits.isNotEmpty())
                assertEquals(image.id, hits.first().mediaId.value)
            } finally {
                scope.cancel()
            }
        }
    }
}
