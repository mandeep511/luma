package app.luma.core.data

import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.search.SearchEngine
import app.luma.core.data.util.Clock
import app.luma.core.database.model.MediaObjectEntity
import app.luma.core.database.model.MediaTextEntity
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Literal object search: real labels only, revision checked, and Documents is a real scope. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ObjectSearchTest {
    @Test
    fun dogFindsOnlyPhotosWithADogLabelAndCarriesThingEvidence() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(3)
                val engine = engine(c, scope)
                val rows = c.db.mediaDao().visibleRows(listOf(1, 2, 3)).associateBy { it.id }
                val objects = c.db.objectDao()
                objects.upsert(
                    listOf(
                        objectRow(1, rows.getValue(1).revision, "dog", 16, 0.91f),
                        objectRow(2, rows.getValue(2).revision, "cat", 15, 0.88f),
                        objectRow(3, rows.getValue(3).revision, "dog", 16, 0.72f),
                        // A stale bird detection must not become searchable.
                        objectRow(2, rows.getValue(2).revision + 1, "bird", 14, 0.99f),
                    )
                )

                val dogs = engine.objectHits(engine.plan(SearchQuery(text = "dog")))
                assertEquals(setOf(1L, 3L), dogs.map { it.mediaId.value }.toSet())
                assertTrue(dogs.all { it.evidence == listOf(SearchEvidence.Thing("dog", null)) })

                val cats = engine.objectHits(engine.plan(SearchQuery(text = "cat")))
                assertEquals(listOf(2L), cats.map { it.mediaId.value })

                // "dogs" falls back to the singular COCO label.
                assertEquals(2, engine.objectHits(engine.plan(SearchQuery(text = "dogs"))).size)

                // A label the photo does not have never matches, including a stale one.
                assertTrue(engine.objectHits(engine.plan(SearchQuery(text = "bird"))).isEmpty())
                assertTrue(
                    engine.objectHits(engine.plan(SearchQuery(text = "dog hot dog"))).isEmpty()
                )

                // Suggestions come from labels the catalog really holds.
                val labels = objects.labelsLike("do", 5).map { it.label }
                assertEquals(listOf("dog"), labels)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun documentsScopeUsesOnlyCurrentSemanticLabels() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(3)
                val engine = engine(c, scope)
                val rows = c.db.mediaDao().visibleRows(listOf(1, 2, 3)).associateBy { it.id }
                val dao = c.db.searchDao()
                val long = "Boarding pass ".repeat(6)
                dao.upsertText(
                    MediaTextEntity(
                        1,
                        long,
                        "ocr.test@1",
                        TestCatalog.NOW,
                        rows.getValue(1).revision,
                    )
                )
                dao.setFtsOcr(1, long)
                dao.upsertText(
                    MediaTextEntity(
                        2,
                        "OK",
                        "ocr.test@1",
                        TestCatalog.NOW,
                        rows.getValue(2).revision,
                    )
                )
                dao.setFtsOcr(2, "OK")
                // OCR is supporting evidence only; Documents uses the semantic label table.
                dao.upsertDocument(
                    app.luma.core.database.model.MediaDocumentEntity(
                        1,
                        rows.getValue(1).revision,
                        0.7f,
                        0.4f,
                        "documents.test@1",
                        TestCatalog.NOW,
                    )
                )
                // Stale revision: a changed file no longer counts as a document.
                dao.upsertDocument(
                    app.luma.core.database.model.MediaDocumentEntity(
                        3,
                        rows.getValue(3).revision + 1,
                        0.7f,
                        0.4f,
                        "documents.test@1",
                        TestCatalog.NOW,
                    )
                )
                dao.setFtsOcr(3, long)

                val hits =
                    engine.filterHits(engine.plan(SearchQuery(scope = SearchScope(hasText = true))))

                assertEquals(listOf(1L), hits.map { it.mediaId.value })
                // Coverage counts any committed OCR text for the current revision (rows 1 and 2);
                // the stale row 3 is excluded, but the short "OK" still counts as read text.
                assertEquals(2, dao.observeTextCount().first())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun labelCandidatesAreConservative() {
        assertEquals(listOf("dog"), SearchEngine.objectLabelCandidates("  Dog "))
        assertEquals(listOf("dogs", "dog"), SearchEngine.objectLabelCandidates("dogs"))
        // Multi-word labels must be typed whole: "dog" is not a "hot dog" lookup.
        assertEquals(listOf("hot dog"), SearchEngine.objectLabelCandidates("Hot   Dog"))
        // No accidental singular of words that merely end in "ss".
        assertEquals(listOf("glass"), SearchEngine.objectLabelCandidates("glass"))
        assertTrue(SearchEngine.objectLabelCandidates("   ").isEmpty())
    }

    @Test
    fun pluralBenchesAndBusesFindTheirActualSingularLabels() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(3)
                val rows = c.db.mediaDao().visibleRows(listOf(1, 2, 3)).associateBy { it.id }
                c.db
                    .objectDao()
                    .upsert(
                        listOf(
                            objectRow(1, rows.getValue(1).revision, "bench", 13, 0.9f),
                            objectRow(2, rows.getValue(2).revision, "bus", 5, 0.9f),
                            objectRow(3, rows.getValue(3).revision, "hot dog", 58, 0.9f),
                        )
                    )
                val engine = engine(c, scope)
                assertEquals(
                    listOf(1L),
                    engine.objectHits(engine.plan(SearchQuery(text = "benches"))).map {
                        it.mediaId.value
                    },
                )
                assertEquals(
                    listOf(2L),
                    engine.objectHits(engine.plan(SearchQuery(text = "buses"))).map {
                        it.mediaId.value
                    },
                )
                assertTrue(engine.objectHits(engine.plan(SearchQuery(text = "dog"))).isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    private fun engine(c: TestCatalog, scope: CoroutineScope): SearchEngine {
        val clock = Clock { TestCatalog.NOW }
        val index = FlatVectorIndex(c.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
        return SearchEngine(c.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
    }

    private fun objectRow(
        mediaId: Long,
        revision: Long,
        label: String,
        classId: Int,
        score: Float,
    ) =
        MediaObjectEntity(
            mediaId = mediaId,
            revision = revision,
            label = label,
            classId = classId,
            count = 1,
            bestScore = score,
            version = "objects.test@1",
            updatedAtMillis = TestCatalog.NOW,
        )
}
