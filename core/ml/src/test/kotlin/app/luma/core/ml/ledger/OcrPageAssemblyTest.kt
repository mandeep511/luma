package app.luma.core.ml.ledger

import app.luma.core.ml.models.ocr.OcrResultLine
import app.luma.core.ml.models.ocr.OcrResultLines
import app.luma.core.model.AnalysisCursor
import app.luma.core.model.NormBox
import app.luma.core.model.OcrWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrPageAssemblyTest {
    private fun line(text: String, left: Float = 0.1f) =
        OcrResultLine(
            text,
            0.9f,
            floatArrayOf(
                left,
                0.1f,
                left + 0.2f,
                0.1f,
                left + 0.2f,
                0.2f,
                left,
                0.2f,
            ),
        )

    private fun row(
        seq: Long,
        asset: Long,
        text: String,
        lines: List<OcrResultLine> = listOf(line("x")),
    ): CommittedOcrRow =
        CommittedOcrRow(
            seq = seq,
            assetId = asset,
            revision = 7,
            version = "ocr.ppocrv6s@3e5c5c6",
            text = text,
            lines = OcrResultLines.encode(lines),
            lineCount = lines.size,
        )

    @Test
    fun cursorAdvancesToTheLastRowAndReplayFromItIsEmpty() {
        val rows = listOf(row(1, 100, "a", listOf(line("a"))), row(2, 101, "b", listOf(line("b"))))
        val page = OcrPageAssembly.build(rows, AnalysisCursor.Start)
        assertEquals(2, page.records.size)
        assertEquals(AnalysisCursor(2, 101), page.cursor)
        assertEquals("b", page.records[1].text)
        assertEquals(0.1f, page.records[0].lines[0].box.left, 1e-6f)
        assertEquals(0.9f, page.records[0].lines[0].confidence, 1e-6f)

        val empty = OcrPageAssembly.build(rows, page.cursor)
        assertTrue(empty.records.isEmpty())
        assertEquals("an empty page leaves the cursor where it was", page.cursor, empty.cursor)
    }

    @Test
    fun rowsAtOrBeforeTheCursorAreExcludedUsingTheAssetTiebreak() {
        val rows =
            listOf(
                row(1, 100, "a", emptyList()),
                row(2, 100, "b", emptyList()),
                row(2, 101, "c", emptyList()),
            )
        val page = OcrPageAssembly.build(rows, AnalysisCursor(2, 100))
        assertEquals(listOf(101L), page.records.map { it.assetId })
        assertEquals(AnalysisCursor(2, 101), page.cursor)
    }

    @Test
    fun lineBlobRoundTripsTextConfidenceTheQuadAndWords() {
        val quad = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val words =
            listOf(
                OcrWord(0, 2, NormBox(0f, 0f, 0.4f, 1f), 0.91f),
                OcrWord(3, 4, NormBox(0.6f, 0f, 0.8f, 1f), 0.72f),
            )
        val lines = listOf(OcrResultLine("ab c", 0.83f, quad, words))
        val decoded = OcrResultLines.decode(OcrResultLines.encode(lines), lines.size)
        assertEquals(1, decoded.size)
        assertEquals("ab c", decoded[0].text)
        assertEquals(words, decoded[0].words)
        assertEquals(words, decoded[0].toOcrLine().words)
    }

    @Test
    fun aBlobWrittenBeforeWordGeometryStillDecodes() {
        val text = "PNR"
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { w ->
            w.writeInt(1)
            val bytes = text.toByteArray(Charsets.UTF_8)
            w.writeInt(bytes.size)
            w.write(bytes)
            for (v in floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)) w.writeFloat(v)
            w.writeFloat(0.9f)
        }
        val decoded = OcrResultLines.decode(out.toByteArray(), 1)
        assertEquals(1, decoded.size)
        assertEquals(text, decoded[0].text)
        assertTrue(decoded[0].words.isEmpty())
    }
}
