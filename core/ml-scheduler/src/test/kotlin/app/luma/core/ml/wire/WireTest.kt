package app.luma.core.ml.wire

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.AssetSet
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.api.BulkOrigin
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.DetectKind
import app.luma.core.ml.api.Detection
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.Mask
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.Prompt
import app.luma.core.ml.api.Query
import app.luma.core.ml.api.RankedHits
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.Scope
import app.luma.core.ml.api.SegSession
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.api.Vector
import app.luma.core.model.IndexSpace
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {
    @Test
    fun boundedCommittedImagePagePreservesCursorRevisionAndVector() {
        val page =
            app.luma.core.ml.api.ImageVectorPage(
                app.luma.core.ml.api.ImageVectorCursor(9, 100),
                app.luma.core.ml.api.ImageVectorPage.MODEL,
                List(32) { i ->
                    app.luma.core.ml.api.ImageVectorRecord(
                        AssetId(i.toLong() + 1),
                        73,
                        FloatArray(256) { d -> d / 256f },
                    )
                },
            )
        val encoded = Wire.encodeImageVectorPage(page)
        assertTrue(encoded.size < 40_000)
        val decoded = Wire.decodeImageVectorPage(bb(encoded))
        assertEquals(page.cursor, decoded.cursor)
        assertEquals(page.model, decoded.model)
        assertEquals(32, decoded.records.size)
        assertEquals(73L, decoded.records.last().revision)
        org.junit.Assert.assertArrayEquals(
            page.records.last().vector,
            decoded.records.last().vector,
            0f,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun imagePageRejectsOversizedDimensionBeforeAllocation() {
        val page =
            app.luma.core.ml.api.ImageVectorPage(
                app.luma.core.ml.api.ImageVectorCursor(),
                app.luma.core.ml.api.ImageVectorPage.MODEL,
                listOf(app.luma.core.ml.api.ImageVectorRecord(AssetId(1), 2, FloatArray(256))),
            )
        val encoded = Wire.encodeImageVectorPage(page)
        val data = ByteBuffer.wrap(encoded).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val dimensionOffset = 16 + 4 + page.model.toByteArray().size + 4 + 8 + 8
        data.putInt(dimensionOffset, Int.MAX_VALUE)
        Wire.decodeImageVectorPage(bb(encoded))
    }

    @Test
    fun consentAndPowerPolicyRoundTrip() {
        val policy = app.luma.core.ml.api.IndexPolicy(70, true, false, false, false, false)
        assertEquals(policy, Wire.decodePolicy(bb(Wire.encodePolicy(policy))))
    }

    private fun bb(a: ByteArray) = ByteBuffer.wrap(a)

    private val ref =
        AssetRef(
            AssetId(9),
            "content://media/external/images/media/9",
            3,
            12345,
            99,
            90,
            "image/heic",
            "/cache/t/9.jpg",
            true,
            4032,
            3024,
            likelyText = true,
        )

    @Test
    fun requestsRoundTrip() {
        val tasks: List<MlTask<*>> =
            listOf(
                MlTask.EmbedText("red shoes", 256),
                MlTask.EmbedImage(AssetId(9), null, 256),
                MlTask.EmbedImage(AssetId(9), NormRect(0.5f, 0.5f, 0.2f, 0.3f), 256),
                MlTask.Search(
                    Query.Text("beach"),
                    Scope(AssetSet.of(longArrayOf(3, 1, 2)), AssetSet.of(longArrayOf(7))),
                    50,
                ),
                MlTask.Search(Query.Image(AssetId(9), NormRect(0.5f, 0.5f, 0.2f, 0.3f)), Scope.All),
                MlTask.Similar(AssetId(9), null, Scope.All),
                MlTask.Detect(AssetId(9), DetectKind.Faces),
                MlTask.SegmentPrepare(AssetId(9)),
                MlTask.SegmentPoint(
                    SegSession(4, AssetId(9), 3, 1024, 768),
                    listOf(
                        Prompt.Point(0.2f, 0.3f),
                        Prompt.Point(0.4f, 0.4f, false),
                        Prompt.Box(NormBox(0f, 0f, 1f, 1f)),
                    ),
                ),
                MlTask.SubjectMatte(AssetId(9)),
            )
        for (t in tasks) {
            val r =
                Wire.Request(
                    t,
                    Priority.Visible,
                    77,
                    SupersessionKey.SearchQuery,
                    stream = true,
                    refs = listOf(ref),
                )
            val back = Wire.decodeRequest(bb(Wire.encodeRequest(r)))
            assertEquals(t, back.task)
            assertEquals(Priority.Visible, back.priority)
            assertEquals(77L, back.deadlineNanos)
            assertEquals(SupersessionKey.SearchQuery, back.supersede)
            assertEquals(listOf(ref), back.refs)
        }
    }

    @Test
    fun resultsAndPartialsRoundTrip() {
        val v = Vector.truncateNormalized(floatArrayOf(1f, 2f, 3f, 4f), 4)
        assertEquals(MlResult.Ok(v), Wire.decodeResult(bb(Wire.encodeResult(MlResult.Ok(v)))))
        val hits = RankedHits(longArrayOf(5, 6), floatArrayOf(0.9f, 0.1f))
        assertEquals(MlResult.Ok(hits), Wire.decodeResult(bb(Wire.encodeResult(MlResult.Ok(hits)))))
        val dets =
            listOf(Detection(NormBox(0.1f, 0.2f, 0.3f, 0.4f), "face", 0, 0.8f, listOf(0.1f, 0.2f)))
        assertEquals(MlResult.Ok(dets), Wire.decodeResult(bb(Wire.encodeResult(MlResult.Ok(dets)))))

        val alpha = ByteBuffer.allocate(6).put(byteArrayOf(0, 1, 2, 3, 4, 5)).also { it.flip() }
        val back =
            Wire.decodePartial(
                bb(Wire.encodePartial(Partial.Value(Mask(3, 2, alpha, 0.7f, true), 1, false)))
            )
        val mask = (back as Partial.Value).value as Mask
        assertEquals(3, mask.width)
        assertEquals(5.toByte(), mask.alpha.get(5))
        assertTrue(mask.lowRes)
    }

    @Test
    fun controlMessagesRoundTrip() {
        val plan =
            BulkPlan(
                listOf(BulkItem(ref, 4)),
                setOf(IndexSpace.Visual, IndexSpace.Faces),
                BulkOrigin.Incremental,
            )
        assertEquals(plan, Wire.decodePlan(bb(Wire.encodePlan(plan))))
        val hint = Hint.EditorLikely(AssetId(9))
        assertEquals(hint, Wire.decodeHint(bb(Wire.encodeHint(hint))))
        val sig = UiSignal.FrameOverrun(1, 2)
        assertEquals(sig, Wire.decodeSignal(bb(Wire.encodeSignal(sig))))
        val st = RuntimeState.Disconnected.copy(connected = true, bulkRemaining = 12)
        assertEquals(st, Wire.decodeState(bb(Wire.encodeState(st))))
    }

    @Test
    fun coverageRoundTripKeepsSkippedPendingAndModelTruth() {
        val c =
            app.luma.core.ml.api.Coverage(
                space = IndexSpace.Visual,
                done = 3,
                total = 10,
                failed = 1,
                skipped = 2,
                pending = 4,
                skippedForMissingModel = 2,
                model = app.luma.core.ml.api.ModelPresence.OnDisk,
                supported = true,
            )
        assertEquals(c, Wire.decodeCoverage(bb(Wire.encodeCoverage(c))))
    }
}
