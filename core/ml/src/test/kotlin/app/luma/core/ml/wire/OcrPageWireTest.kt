package app.luma.core.ml.wire

import app.luma.core.model.AnalysisCursor
import app.luma.core.model.NormBox
import app.luma.core.model.OcrLine
import app.luma.core.model.OcrPage
import app.luma.core.model.OcrRecord
import app.luma.core.model.OcrWord
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrPageWireTest {
    private fun record(asset: Long) =
        OcrRecord(
            assetId = asset,
            revision = 42,
            text = "hello\nworld",
            lines =
                listOf(
                    OcrLine(
                        "hello",
                        NormBox(0.1f, 0.2f, 0.3f, 0.4f),
                        0.9f,
                        listOf(OcrWord(0, 5, NormBox(0.1f, 0.2f, 0.3f, 0.4f), 0.9f)),
                    ),
                    OcrLine("world ", NormBox(0.1f, 0.5f, 0.3f, 0.6f), 0.8f),
                ),
            version = "ocr.ppocrv6s@3e5c5c6",
        )

    @Test
    fun fullPageRoundTripsCursorRecordsLinesAndVersion() {
        val page =
            OcrPage(
                AnalysisCursor(17, 900),
                List(Wire.MAX_OCR_RECORDS) { record(it.toLong() + 1) },
            )
        val encoded = Wire.encodeOcrPage(page)
        val decoded = Wire.decodeOcrPage(ByteBuffer.wrap(encoded))
        assertEquals(page.cursor, decoded.cursor)
        assertEquals(Wire.MAX_OCR_RECORDS, decoded.records.size)
        val last = decoded.records.last()
        assertEquals(Wire.MAX_OCR_RECORDS.toLong(), last.assetId)
        assertEquals(42L, last.revision)
        assertEquals("ocr.ppocrv6s@3e5c5c6", last.version)
        assertEquals("hello\nworld", last.text)
        assertEquals("world ", last.lines[1].text)
        assertEquals(0.8f, last.lines[1].confidence, 0f)
        assertEquals(NormBox(0.1f, 0.5f, 0.3f, 0.6f), last.lines[1].box)
        assertEquals(1, last.lines[0].words.size)
        assertEquals(OcrWord(0, 5, NormBox(0.1f, 0.2f, 0.3f, 0.4f), 0.9f), last.lines[0].words[0])
        assertTrue(last.lines[1].words.isEmpty())
    }

    @Test
    fun emptyPageKeepsTheCursor() {
        val decoded =
            Wire.decodeOcrPage(
                ByteBuffer.wrap(Wire.encodeOcrPage(OcrPage(AnalysisCursor.Start, emptyList())))
            )
        assertEquals(AnalysisCursor.Start, decoded.cursor)
        assertTrue(decoded.records.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun pagesLargerThanTheBoundAreRejectedBeforeEncoding() {
        val page = OcrPage(AnalysisCursor.Start, List(Wire.MAX_OCR_RECORDS + 1) { record(1) })
        Wire.encodeOcrPage(page)
    }
}
