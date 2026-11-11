package app.luma.core.data

import app.luma.core.data.details.CatalogMediaDetailsRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.MediaObjectEntity
import app.luma.core.database.model.MediaTextEntity
import app.luma.core.media.metadata.MetadataSnapshot
import app.luma.core.media.metadata.MetadataSource
import app.luma.core.model.MediaId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The details sheet reads text and objects for the media row's current revision only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DetailsAnalysisTest {
    @Test
    fun detailsJoinCurrentRevisionTextAndObjects() = runBlocking {
        TestCatalog().use { c ->
            c.seed(1)
            val row = c.db.mediaDao().byId(1)!!
            c.db.searchDao().upsertText(
                MediaTextEntity(1, "Invoice 2041", "ocr.test@1", TestCatalog.NOW, row.revision)
            )
            c.db.objectDao().upsert(
                listOf(
                    objectRow("dog", 16, row.revision, 0.91f),
                    // A stale revision never reaches the sheet.
                    objectRow("cat", 15, row.revision + 1, 0.99f),
                )
            )
            val repository =
                CatalogMediaDetailsRepository(
                    c.db,
                    object : MetadataSource {
                        override suspend fun read(
                            uri: String,
                            mimeType: String,
                            video: Boolean,
                        ): MetadataSnapshot? = null
                    },
                    UndoRegistry(),
                    Clock { TestCatalog.NOW },
                    Dispatchers.IO,
                )

            val details =
                withTimeout(5_000) {
                    repository.observeDetails(MediaId(1)).first { it?.ocrText != null }
                }!!

            assertEquals("Invoice 2041", details.ocrText)
            assertEquals("ocr.test@1", details.ocrVersion)
            assertEquals(listOf("dog"), details.objects.map { it.label })

            c.db.mediaDao().update(listOf(row.copy(revision = row.revision + 1)))

            val after =
                withTimeout(5_000) {
                    repository.observeDetails(MediaId(1)).first { it != null && it.ocrText == null }
                }!!
            assertTrue("A changed file must not keep its old text", after.objects.isEmpty())
            assertNull(after.ocrText)
        }
    }

    private fun objectRow(label: String, classId: Int, revision: Long, score: Float) =
        MediaObjectEntity(
            mediaId = 1,
            revision = revision,
            label = label,
            classId = classId,
            count = 1,
            bestScore = score,
            version = "objects.test@1",
            updatedAtMillis = TestCatalog.NOW,
        )
}
