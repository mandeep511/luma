package app.luma.core.ml.ledger

import app.luma.core.ml.models.ocr.OcrResultLine
import app.luma.core.ml.models.ocr.OcrResultLines
import app.luma.core.model.AnalysisCursor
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
    fun lineBlobRoundTripsTextConfidenceAndTheQuad() {
        val lines =
            listOf(
                OcrResultLine("Hello, world ", 0.83f, floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)),
                OcrResultLine("नमस्ते", 0.5f, floatArrayOf(0f, 0f, 0.5f, 0f, 0.5f, 0.5f, 0f, 0.5f)),
            )
        val decoded = OcrResultLines.decode(OcrResultLines.encode(lines), lines.size)
        assertEquals(2, decoded.size)
        assertEquals("Hello, world ", decoded[0].text)
        assertEquals(0.83f, decoded[0].confidence, 0f)
        assertEquals(1f, decoded[0].quad[2], 0f)
        assertEquals("नमस्ते", decoded[1].text)
        assertEquals(0f, decoded[1].box().left, 1e-6f)
        assertEquals(0.5f, decoded[1].box().right, 1e-6f)
    }
}
