package app.luma.core.data.analysis

import app.luma.core.ml.work.IndexResultAccess
import app.luma.core.model.AnalysisCursor
import app.luma.core.model.FaceBox
import app.luma.core.model.FaceRecord
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.ObjectLabel
import app.luma.core.model.ObjectPage
import app.luma.core.model.ObjectRecord
import app.luma.core.model.OcrPage
import app.luma.core.model.OcrRecord
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Cursor paging and record validation for the runtime's object/OCR transports. */
class AnalysisPagingTest {
    /** Collectors sleep while the app is hidden; tests run as a visible app. */
    @Before
    fun visible() {
        IndexResultAccess.visible = true
    }

    @Test
    fun hiddenCollectorWaitsForAWorker() = runBlocking {
        IndexResultAccess.visible = false
        val called =
            kotlinx.coroutines.channels.Channel<AnalysisCursor>(
                kotlinx.coroutines.channels.Channel.UNLIMITED
            )
        val job = launch {
            AnalysisPaging.ocr { cursor ->
                    called.trySend(cursor)
                    OcrPage(
                        AnalysisCursor(5, 10),
                        listOf(OcrRecord(1, 4, "hello", emptyList(), "ocr.test@1")),
                    )
                }
                .take(1)
                .toList()
        }
        try {
            assertNull(kotlinx.coroutines.withTimeoutOrNull(150) { called.receive() })
            IndexResultAccess.openIndexResultWindow().use {
                assertEquals(
                    AnalysisCursor.Start,
                    kotlinx.coroutines.withTimeout(3_000) { called.receive() },
                )
                kotlinx.coroutines.withTimeout(3_000) { job.join() }
            }
            org.junit.Assert.assertFalse(IndexResultAccess.canReadIndexResults)
        } finally {
            job.cancel()
            IndexResultAccess.visible = true
        }
    }

    @Test
    fun ocrPagesAdvanceTheCursorAndMapRecords() = runBlocking {
        val first =
            OcrPage(
                AnalysisCursor(5, 10),
                listOf(OcrRecord(1, 4, "hello", emptyList(), "ocr.test@1")),
            )
        val second =
            OcrPage(
                AnalysisCursor(6, 11),
                listOf(OcrRecord(2, 7, "world", emptyList(), "ocr.test@1")),
            )
        val asked = ArrayList<AnalysisCursor>()
        val updates =
            AnalysisPaging.ocr { cursor ->
                    asked += cursor
                    when (cursor) {
                        AnalysisCursor.Start -> first
                        first.cursor -> second
                        else -> null
                    }
                }
                .take(2)
                .toList()
                .flatten()

        assertEquals(listOf(MediaId(1), MediaId(2)), updates.map { it.mediaId })
        assertEquals(listOf(4L, 7L), updates.map { it.revision })
        assertEquals(AnalysisCursor.Start, asked.first())
        assertEquals(first.cursor, asked[1])
    }

    @Test
    fun ocrRecordsWithoutAVersionOrWithBadIdsAreDropped() {
        assertNull(AnalysisPaging.ocrUpdate(OcrRecord(0, 1, "x", emptyList(), "ocr.test@1")))
        assertNull(AnalysisPaging.ocrUpdate(OcrRecord(1, -1, "x", emptyList(), "ocr.test@1")))
        assertNull(AnalysisPaging.ocrUpdate(OcrRecord(1, 1, "x", emptyList(), "")))
        // A committed empty read is valid: it means "analysed, no text".
        val empty = AnalysisPaging.ocrUpdate(OcrRecord(1, 1, "", emptyList(), "ocr.test@1"))!!
        assertEquals("", empty.text)
    }

    @Test
    fun objectPagesKeepOnlyCocoLabelsAndSortByConfidence() {
        val record =
            ObjectRecord(
                assetId = 3,
                revision = 9,
                labels =
                    listOf(
                        ObjectLabel("cat", classId = 15, count = 1, bestScore = 0.6f),
                        ObjectLabel("dog", classId = 16, count = 2, bestScore = 0.9f),
                        // Not COCO.
                        ObjectLabel("unicorn", classId = 200, count = 1, bestScore = 0.99f),
                        ObjectLabel("", classId = 1, count = 1, bestScore = 0.5f),
                        ObjectLabel("bird", classId = 14, count = 0, bestScore = 0.5f),
                        ObjectLabel("bear", classId = 23, count = 1, bestScore = Float.NaN),
                    ),
                version = "objects.test@1",
            )

        val normalized = AnalysisPaging.objectRecord(record)!!

        assertEquals(listOf("dog", "cat"), normalized.labels.map { it.label })
        assertEquals(9L, normalized.revision)

        val empty = record.copy(labels = listOf(record.labels.first { it.label == "unicorn" }))
        assertNull(
            "A page with no valid labels is not a detection result",
            AnalysisPaging.objectRecord(empty),
        )
    }

    @Test
    fun objectsPageEmitsInCursorOrder() = runBlocking {
        val page =
            ObjectPage(
                AnalysisCursor(8, 3),
                listOf(
                    ObjectRecord(
                        3,
                        1,
                        listOf(ObjectLabel("dog", 16, 1, 0.8f)),
                        "objects.test@1",
                    )
                ),
            )
        val batches = AnalysisPaging.objects { page }.take(1).toList()
        assertEquals(1, batches.size)
        assertEquals(MediaId(3), batches.single().single().assetId.let(::MediaId))
    }

    @Test
    fun faceIdentitiesDecodeLittleEndianFloatBytes() {
        // :ml stores the identity as float32 little-endian (FaceResults.bytesOf). A big-endian
        // read decodes garbage and makes every face look like a different person.
        val floats = floatArrayOf(1f, -1f, 0.5f, 0f)
        val bytes =
            java.nio.ByteBuffer.allocate(floats.size * 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .apply { floats.forEach { putFloat(it) } }
                .array()
        val record =
            FaceRecord(
                assetId = 7,
                revision = 3,
                faces =
                    listOf(
                        FaceBox(
                            box = NormBox(0f, 0f, 0.2f, 0.2f),
                            landmarks = emptyList(),
                            quality = 0.9f,
                            sizePx = 100,
                            frontal = true,
                            sharp = true,
                            occluded = false,
                            embedding = bytes,
                        )
                    ),
                clusterKeys = listOf(null),
                version = "faces.test@1",
            )

        val analysis = AnalysisPaging.faceAnalysis(record)!!

        assertEquals(
            listOf<Byte>(127, -127, 64, 0),
            analysis.faces.single().embedding!!.toList(),
        )
    }
}
