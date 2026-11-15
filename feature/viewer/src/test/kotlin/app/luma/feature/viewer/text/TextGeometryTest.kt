package app.luma.feature.viewer.text

import app.luma.feature.viewer.details.TextLine
import app.luma.feature.viewer.details.TextWordBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextGeometryTest {
    private fun word(
        start: Int,
        end: Int,
        left: Float,
        right: Float,
        confidence: Float = 0.9f,
        top: Float = 0.10f,
        bottom: Float = 0.16f,
    ) = TextWordBox(start, end, left, top, right, bottom, confidence)

    private val line =
        TextLine(
            text = "Book the 14:20 train",
            left = 0.10f,
            top = 0.10f,
            right = 0.90f,
            bottom = 0.16f,
            confidence = 0.9f,
            words =
                listOf(
                    word(0, 4, 0.10f, 0.22f),
                    word(5, 8, 0.24f, 0.32f),
                    word(9, 14, 0.34f, 0.50f),
                    word(15, 20, 0.52f, 0.68f),
                ),
        )

    @Test
    fun layoutFiltersByConfidenceAndClampsIntoTheLineBox() {
        val layout =
            TextGeometry.layout(
                line.copy(
                    words =
                        listOf(
                            word(0, 4, 0.10f, 0.22f),
                            word(5, 8, 0.24f, 0.32f, confidence = 0.39f),
                            word(9, 14, 0.34f, 0.50f, confidence = 0.40f),
                            word(15, 20, 0.52f, 0.68f),
                        )
                ),
                0,
            )
        assertTrue(layout.sourced)
        assertEquals(3, layout.words.size)
        // The 0.39 word is a gap, not a widened neighbour.
        assertEquals("Book", line.text.substring(layout.words[0].start, layout.words[0].end))
        assertEquals("14:20", line.text.substring(layout.words[1].start, layout.words[1].end))
        assertTrue(layout.words.all { it.left in 0f..1f && it.right in 0f..1f })
    }

    @Test
    fun layoutOfALegacyLineHasNoWordsButIsMarkedUnsourced() {
        val legacy = line.copy(words = emptyList())
        val layout = TextGeometry.layout(legacy, 0)
        assertFalse(layout.sourced)
        assertTrue(layout.isEmpty)
        assertEquals(-1, layout.wordAt(0.5f))
    }

    @Test
    fun aStrictHitRejectsAFarPressAndADragClampsToTheNearestLine() {
        val words = listOf(TextGeometry.layout(line, 0))
        val near = TextGeometry.hit(listOf(line), words, 0.30f, 0.13f, strict = true)
        assertTrue(near is TextHit.Word)
        assertEquals(1, (near as TextHit.Word).ref.word)

        // Just above the line: a long press is refused, a drag keeps the nearest word.
        assertNull(TextGeometry.hit(listOf(line), words, 0.30f, 0.05f, strict = true))
        assertNotNull(TextGeometry.refAt(listOf(line), words, 0.30f, 0.05f))
    }

    @Test
    fun aLineWithWordsButNoneConfidentIsNotSelectable() {
        val words =
            listOf(
                TextGeometry.layout(
                    line.copy(words = line.words.map { it.copy(confidence = 0.1f) }),
                    0,
                )
            )
        assertNull(TextGeometry.hit(listOf(line), words, 0.3f, 0.13f, strict = true))
        assertNull(TextGeometry.refAt(listOf(line), words, 0.3f, 0.13f))
    }

    @Test
    fun screenToNormKeepsLetterboxPoints() {
        val out = FloatArray(2)
        val inside =
            TextGeometry.screenToNorm(
                x = 500f,
                y = 500f,
                fitLeft = 0f,
                fitTop = 0f,
                fitWidth = 1000f,
                fitHeight = 1000f,
                scale = 1f,
                offsetX = 0f,
                offsetY = 0f,
                out = out,
            )
        assertNotNull(inside)
        assertEquals(0.5f, inside!!.x, 0.0001f)
        assertEquals(0.5f, inside.y, 0.0001f)

        val outside =
            TextGeometry.screenToNorm(
                x = 1500f,
                y = 500f,
                fitLeft = 0f,
                fitTop = 0f,
                fitWidth = 1000f,
                fitHeight = 1000f,
                scale = 1f,
                offsetX = 0f,
                offsetY = 0f,
                out = out,
            )
        assertNotNull(outside)
        assertTrue(outside!!.x > 1f)
    }

    @Test
    fun paragraphsBreakOnGapsAndColumns() {
        val a = TextLine("a", 0.10f, 0.10f, 0.90f, 0.16f, 0.9f)
        val b = TextLine("b", 0.10f, 0.18f, 0.90f, 0.24f, 0.9f)
        val c = TextLine("c", 0.10f, 0.34f, 0.90f, 0.40f, 0.9f)
        val d = TextLine("d", 0.60f, 0.60f, 0.90f, 0.66f, 0.9f)
        val blocks = TextBlocks.of(listOf(a, b, c, d))
        assertEquals(3, blocks.countIn(0..3))
        assertEquals(0..1, blocks.startOf(0)..blocks.endOf(0))
        assertEquals(0, blocks.startOf(1))
        assertEquals(1, blocks.endOf(1))
        assertEquals(2, blocks.startOf(2))
        assertEquals(3, blocks.endOf(3))
    }

    @Test
    fun spansUseTheWordBoxOnTheEndLinesAndTheWholeLineBetween() {
        val second =
            TextLine(
                "Next line here",
                0.10f,
                0.18f,
                0.90f,
                0.24f,
                0.9f,
                listOf(
                    word(0, 4, 0.10f, 0.25f, top = 0.18f, bottom = 0.24f),
                    word(5, 9, 0.27f, 0.42f, top = 0.18f, bottom = 0.24f),
                ),
            )
        val lines = listOf(line, second)
        val words = lines.mapIndexed { i, l -> TextGeometry.layout(l, i) }
        val blocks = TextBlocks.of(lines)
        val selection = TextSelection(TextUnit.Word, WordRef(0, 1), WordRef(1, 0))
        val spans = selection.spans(lines, words, blocks)
        assertEquals(2, spans.size)
        // First line starts at "the"'s box, not the line's left edge.
        assertEquals(0.24f, spans[0].left, 0.0001f)
        // Last line ends at "Next"'s box.
        assertEquals(0.25f, spans[1].right, 0.0001f)
        assertEquals("the 14:20 train\nNext", selection.selectedText(lines, words, blocks))
    }
}
