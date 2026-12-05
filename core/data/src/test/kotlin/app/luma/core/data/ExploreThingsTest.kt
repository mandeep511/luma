package app.luma.core.data

import app.luma.core.data.search.CatalogExploreRepository
import app.luma.core.data.search.CatalogObjectCatalogRepository
import app.luma.core.data.util.Clock
import app.luma.core.database.model.MediaObjectEntity
import app.luma.core.database.model.MediaTextEntity
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.MediaId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Things and Documents appear only when the catalog really holds results for them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExploreThingsTest {
    @Test
    fun thingsAppearWithCountAndPreviewOnceObjectsExist() = runTest {
        TestCatalog().use { catalog ->
            val repository =
                CatalogExploreRepository(
                    catalog.db,
                    Clock { TestCatalog.NOW },
                    Dispatchers.IO,
                    backgroundScope,
                )
            assertTrue(ExploreSpaceKind.Things !in repository.observeAddableKinds().first())

            catalog.seed(2)
            val rows = catalog.db.mediaDao().visibleRows(listOf(1, 2)).associateBy { it.id }
            catalog.db
                .objectDao()
                .upsert(
                    listOf(
                        objectRow(1, rows.getValue(1).revision, "dog", 16, 0.91f),
                        objectRow(2, rows.getValue(2).revision, "dog", 16, 0.61f),
                        objectRow(2, rows.getValue(2).revision, "cat", 15, 0.5f),
                        // Stale label never contributes a count or a preview.
                        objectRow(1, rows.getValue(1).revision + 1, "bird", 14, 0.99f),
                    )
                )

            assertTrue(
                ExploreSpaceKind.Things in
                    repository.observeAddableKinds().first { ExploreSpaceKind.Things in it }
            )
            repository.addSpace(ExploreSpaceKind.Things)
            val things =
                repository
                    .observeSpaces()
                    .first { list -> list.any { it.kind == ExploreSpaceKind.Things } }
                    .single { it.kind == ExploreSpaceKind.Things }
            assertEquals("Things", things.title)
            assertEquals(2, things.count)
            assertEquals(listOf(MediaId(1), MediaId(2)), things.previewMediaIds)

            // The Things grid reads the same rows through the repository, best preview first.
            val objects = CatalogObjectCatalogRepository(catalog.db, Dispatchers.IO)
            val dog = objects.observeTopLabels().first().first { it.label == "dog" }
            assertEquals(2, dog.photoCount)
            assertEquals(listOf(MediaId(1), MediaId(2)), dog.previewMediaIds)
            assertEquals(
                listOf("dog", "cat"),
                objects.observeLabels(MediaId(2)).first().map { it.label },
            )
        }
    }

    @Test
    fun documentsCardUsesCurrentSemanticLabels() = runTest {
        TestCatalog().use { catalog ->
            val repository =
                CatalogExploreRepository(
                    catalog.db,
                    Clock { TestCatalog.NOW },
                    Dispatchers.IO,
                    backgroundScope,
                )
            catalog.seed(2)
            val rows = catalog.db.mediaDao().visibleRows(listOf(1, 2)).associateBy { it.id }
            val dao = catalog.db.searchDao()
            assertTrue(repository.observeSpaces().first().isEmpty())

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
            // OCR text alone never creates a Documents card.
            dao.upsertText(
                MediaTextEntity(
                    2,
                    "Receipt ".repeat(8),
                    "ocr.test@1",
                    TestCatalog.NOW,
                    rows.getValue(2).revision,
                )
            )

            val documents =
                repository
                    .observeSpaces()
                    .first { list -> list.any { it.kind == ExploreSpaceKind.Documents } }
                    .single { it.kind == ExploreSpaceKind.Documents }
            assertEquals(1, documents.count)
            assertEquals(listOf(1L), documents.previewMediaIds.map { it.value })
        }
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
