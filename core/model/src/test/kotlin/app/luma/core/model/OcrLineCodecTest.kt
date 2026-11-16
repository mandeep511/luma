package app.luma.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLineCodecTest {
    private fun line(text: String, confidence: Float = 0.91f) =
        OcrLine(text, NormBox(0.1f, 0.2f, 0.6f, 0.28f), confidence)

    @Test
    fun roundTripsBoxesAndTextIncludingDelimiters() {
        val lines =
            listOf(
                line("PNR K7QZ2M"),
                line("a|b:c 0,1,2,3"),
                line("   "),
                line("boarding 07:55"),
            )
        val decoded = OcrLineCodec.decode(OcrLineCodec.encode(lines))
        assertEquals(lines.size, decoded.size)
        lines.zip(decoded).forEach { (a, b) ->
            assertEquals(a.text, b.text)
            assertEquals(a.box, b.box)
            assertEquals(a.confidence, b.confidence, 0f)
        }
    }

    @Test
    fun emptyGeometryIsEmptyNotAnEmptyLine() {
        assertEquals("", OcrLineCodec.encode(emptyList()))
        assertTrue(OcrLineCodec.decode("").isEmpty())
    }

    @Test
    fun roundTripsWordBoxesAndKeepsOldRowsReadable() {
        val withWords =
            OcrLine(
                text = "BLR GOI",
                box = NormBox(0.1f, 0.2f, 0.6f, 0.28f),
                confidence = 0.91f,
                words =
                    listOf(
                        OcrWord(0, 3, NormBox(0.1f, 0.2f, 0.28f, 0.28f), 0.94f),
                        OcrWord(4, 7, NormBox(0.30f, 0.2f, 0.48f, 0.28f), 0.88f),
                    ),
            )
        val decoded = OcrLineCodec.decode(OcrLineCodec.encode(listOf(withWords)))
        assertEquals(listOf(withWords), decoded)

        // A row written before word geometry existed still decodes, with no fabricated words.
        val legacy = OcrLineCodec.decode("1|3:PNR|0.1,0.2,0.6,0.28,0.9|")
        assertEquals(1, legacy.size)
        assertEquals("PNR", legacy[0].text)
        assertTrue(legacy[0].words.isEmpty())
    }

    @Test
    fun aWordWhoseRangeLeavesTheLineRejectsTheWholeRow() {
        val encoded = "v2|1|3:PNR|0.1,0.2,0.6,0.28,0.9|1|0,99,0.1,0.2,0.3,0.4,0.9|"
        assertTrue(OcrLineCodec.decode(encoded).isEmpty())
    }

    @Test
    fun malformedTailIsRejectedInsteadOfPartiallyApplied() {
        val good = OcrLineCodec.encode(listOf(line("ok"), line("also ok")))
        // Cut the second line's box fields off: decode must not return the first line alone.
        val truncated = good.substring(0, good.length - 4)
        assertTrue(OcrLineCodec.decode(truncated).isEmpty())
        assertTrue(OcrLineCodec.decode("2|3:abc|not,a,box|").isEmpty())
        assertTrue(OcrLineCodec.decode("nope").isEmpty())
    }
}
