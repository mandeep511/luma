package app.luma.core.data

import androidx.room3.RoomRawQuery
import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.data.ml.OcrUpdate
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.MediaTextEntity
import app.luma.core.model.MediaId
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * OCR commits: current revision, idempotent replay, empty reads clear instead of writing blanks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OcrIngestionTest {
    @Test
    fun commitsOnlyCurrentRevisionAndClearsOnEmptyRead() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(3)
                val settings = settings(scope, understanding = true, readText = true)
                val bridge = bridge(c, scope, settings)
                val dao = c.db.searchDao()
                val rows = c.db.mediaDao().visibleRows(listOf(1, 2, 3)).associateBy { it.id }
                val r1 = rows.getValue(1).revision
                val r3 = rows.getValue(3).revision
                val text = "Boarding pass BLR to GOA, seat 12A, gate 4"

                // Row 3 has older text that this empty read must clear, not overwrite with "".
                dao.upsertText(MediaTextEntity(3, "Lunch menu", "ocr.old@1", TestCatalog.NOW, r3))
                dao.setFtsOcr(3, "Lunch menu")

                bridge.writeOcr(
                    listOf(
                        OcrUpdate(MediaId(1), text, "ocr.test@1", r1),
                        // Stale revision must be dropped.
                        OcrUpdate(MediaId(2), text, "ocr.test@1", r1 + 9),
                        OcrUpdate(MediaId(3), "", "ocr.test@1", r3),
                    )
                )

                assertEquals(text, dao.text(1)!!.ocrText)
                assertEquals(r1, dao.text(1)!!.revision)
                assertNull(dao.text(2))
                assertNull("An empty read is not stored as text", dao.text(3))
                assertEquals("text", ftsOcr(c, 1))
                assertEquals("cleared", ftsOcr(c, 3))

                // Replay is idempotent: the same version and text is not rewritten with a new time.
                val updatedAt = dao.text(1)!!.updatedAtMillis
                bridge.writeOcr(listOf(OcrUpdate(MediaId(1), text, "ocr.test@1", r1)))
                assertEquals(updatedAt, dao.text(1)!!.updatedAtMillis)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun committedLinesAreStoredForTheOverlayAndReplaysAreIdempotent() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val settings = settings(scope, understanding = true, readText = true)
                val bridge = bridge(c, scope, settings)
                val dao = c.db.searchDao()
                val revision = c.db.mediaDao().visibleRows(listOf(1)).single().revision
                val lines =
                    listOf(
                        app.luma.core.model.OcrLine(
                            "PNR K7QZ2M",
                            app.luma.core.model.NormBox(0.1f, 0.2f, 0.5f, 0.28f),
                            0.94f,
                            listOf(
                                app.luma.core.model.OcrWord(
                                    0,
                                    3,
                                    app.luma.core.model.NormBox(0.1f, 0.2f, 0.2f, 0.28f),
                                    0.95f,
                                )
                            ),
                        ),
                        app.luma.core.model.OcrLine(
                            "Gate 14",
                            app.luma.core.model.NormBox(0.1f, 0.3f, 0.4f, 0.38f),
                            0.91f,
                        ),
                    )
                bridge.writeOcr(
                    listOf(
                        OcrUpdate(
                            MediaId(1),
                            "PNR K7QZ2M\nGate 14",
                            "ocr.test@1",
                            revision,
                            lines,
                        )
                    )
                )
                val decoded = app.luma.core.model.OcrLineCodec.decode(dao.text(1)!!.lines)
                assertEquals(lines, decoded)

                // Replaying the identical read (with the same geometry) does not bump updated_at.
                val at = dao.text(1)!!.updatedAtMillis
                bridge.writeOcr(
                    listOf(
                        OcrUpdate(
                            MediaId(1),
                            "PNR K7QZ2M\nGate 14",
                            "ocr.test@1",
                            revision,
                            lines,
                        )
                    )
                )
                assertEquals(at, dao.text(1)!!.updatedAtMillis)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun textConsentOffCommitsNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val settings = settings(scope, understanding = true, readText = false)
                val bridge = bridge(c, scope, settings)
                val revision = c.db.mediaDao().byId(1)!!.revision

                bridge.writeOcr(listOf(OcrUpdate(MediaId(1), "hello", "ocr.test@1", revision)))

                assertNull(c.db.searchDao().text(1))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aNewRevisionClearsOldTextAndSearch() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val settings = settings(scope, understanding = true, readText = true)
                val bridge = bridge(c, scope, settings)
                val row = c.db.mediaDao().byId(1)!!
                val text = "Invoice 2041, total 1,200"
                bridge.writeOcr(listOf(OcrUpdate(MediaId(1), text, "ocr.test@1", row.revision)))
                assertEquals(text, c.db.searchDao().text(1)!!.ocrText)

                c.db.mediaDao().update(listOf(row.copy(revision = row.revision + 1)))

                assertNull(
                    "A changed file is no longer described by its old text",
                    c.db.searchDao().text(1),
                )
                assertEquals("cleared", ftsOcr(c, 1))
            } finally {
                scope.cancel()
            }
        }
    }

    /** `media_fts.ocr` for one row: the text, `""` after a clear, or "missing". */
    private suspend fun ftsOcr(c: TestCatalog, mediaId: Long): String =
        c.db
            .mediaDao()
            .count(RoomRawQuery("SELECT COUNT(*) FROM media_fts WHERE rowid = $mediaId"))
            .let { present ->
                if (present == 0) "missing"
                else if (
                    c.db
                        .mediaDao()
                        .count(
                            RoomRawQuery(
                                "SELECT COUNT(*) FROM media_fts WHERE rowid = $mediaId AND ocr = ''"
                            )
                        ) == 0
                )
                    "text"
                else "cleared"
            }

    private suspend fun settings(
        scope: CoroutineScope,
        understanding: Boolean,
        readText: Boolean,
    ) =
        SourceSettingsStore(
                InMemorySettingsSource(
                    mapOf(
                        SettingKeys.AiUnderstandEnabled.id to understanding.toString(),
                        SettingKeys.AiReadText.id to readText.toString(),
                    )
                ),
                scope,
            )
            .also { it.awaitLoaded() }

    private fun bridge(
        c: TestCatalog,
        scope: CoroutineScope,
        settings: SourceSettingsStore,
    ): MlResultsBridge {
        val clock = Clock { TestCatalog.NOW }
        val ml = UnavailableMlGateway()
        val index = FlatVectorIndex(c.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
        val people =
            CatalogPeopleRepository(c.db, ml, UndoRegistry(), clock, Dispatchers.IO, settings)
        return MlResultsBridge(c.db, ml, index, people, clock, scope, Dispatchers.IO, settings)
    }
}
