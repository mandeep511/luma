package app.luma.feature.viewer.text

import app.luma.core.model.CommittedText
import app.luma.core.model.MediaItem
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import app.luma.core.model.OcrLine
import app.luma.core.model.OcrWord
import app.luma.feature.viewer.details.DetailsSamples
import app.luma.feature.viewer.details.TextLine
import app.luma.feature.viewer.details.TextWordBox
import app.luma.feature.viewer.fake.SampleMedia
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TextSelectionControllerTest {
    private val item = DetailsSamples.screenshotItem

    // Three lines: two with CTC word boxes (one paragraph), one legacy row with no words.
    private val lines =
        listOf(
            TextLine(
                text = "BLR GOI 6E 5312",
                left = 0.1f,
                top = 0.1f,
                right = 0.9f,
                bottom = 0.16f,
                confidence = 0.9f,
                words =
                    listOf(
                        word(0, 3, 0.10f, 0.27f, 0.10f, 0.16f),
                        word(4, 7, 0.29f, 0.44f, 0.10f, 0.16f),
                        word(8, 10, 0.46f, 0.56f, 0.10f, 0.16f),
                        word(11, 15, 0.58f, 0.78f, 0.10f, 0.16f),
                    ),
            ),
            TextLine(
                text = "Boarding 07:55",
                left = 0.1f,
                top = 0.18f,
                right = 0.8f,
                bottom = 0.24f,
                confidence = 0.88f,
                words =
                    listOf(
                        word(0, 8, 0.10f, 0.45f, 0.18f, 0.24f),
                        word(9, 14, 0.47f, 0.62f, 0.18f, 0.24f),
                    ),
            ),
            // Legacy: line geometry and text, no word geometry. A paragraph gap after line 1.
            TextLine(
                text = "PNR K7QZ2M",
                left = 0.1f,
                top = 0.34f,
                right = 0.5f,
                bottom = 0.40f,
                confidence = 0.85f,
            ),
        )

    private fun word(
        start: Int,
        end: Int,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float,
        confidence: Float = 0.9f,
    ) = TextWordBox(start, end, left, top, right, bottom, confidence)

    private fun source(
        sourceLines: List<TextLine> = lines,
        hasText: Boolean = true,
    ): ViewerTextSource {
        val facts =
            CommittedText(
                text =
                    if (hasText)
                        sourceLines.joinToString("\n") { it.text }.ifEmpty { "stored text" }
                    else null,
                version = "ocr.test@1",
                lines = if (hasText) sourceLines.map(::ocrLine) else emptyList(),
            )
        return ViewerTextSource { flowOf(facts) }
    }

    private fun ocrLine(line: TextLine) =
        OcrLine(
            text = line.text,
            box = NormBox(line.left, line.top, line.right, line.bottom),
            confidence = line.confidence,
            words =
                line.words.map {
                    OcrWord(
                        start = it.start,
                        end = it.end,
                        box = NormBox(it.left, it.top, it.right, it.bottom),
                        confidence = it.confidence,
                    )
                },
        )

    private fun followed(
        controller: TextSelectionController,
        source: ViewerTextSource = source(),
    ) {
        controller.follow(item, source)
    }

    @Test
    fun lateCatalogTextBecomesSelectableWithoutReopeningViewer() = runTest {
        val committed = kotlinx.coroutines.flow.MutableStateFlow<CommittedText?>(null)
        val controller = TextSelectionController(backgroundScope)
        controller.follow(item, ViewerTextSource { committed })
        runCurrent()
        assertFalse(controller.beginAt(item, NormPoint(.2f, .13f)))

        committed.value =
            CommittedText(lines.first().text, "ocr.test@1", listOf(ocrLine(lines.first())))
        runCurrent()

        assertTrue(controller.beginAt(item, NormPoint(.2f, .13f)))
        assertEquals("BLR", controller.copyText())
    }

    @Test
    fun unreadPhotoLongPressCanSelectTextWithoutRequestingCutout() = runTest {
        val controller = TextSelectionController(backgroundScope)
        val source =
            object : ViewerTextSource {
                override fun observe(item: MediaItem) = flowOf<CommittedText?>(null)

                override suspend fun readNow(item: MediaItem) =
                    CommittedText(lines.first().text, null, listOf(ocrLine(lines.first())))
            }
        controller.follow(item, source)
        runCurrent()
        var cutoutRequested = false
        controller.resolveLongPress(item, NormPoint(.2f, .13f), source) { cutoutRequested = true }
        runCurrent()

        assertFalse(cutoutRequested)
        assertEquals("BLR", controller.copyText())
    }

    @Test
    fun presenceIsReadyOnlyWhenWordOrLineBoxesExist() = runTest {
        val ready = TextSelectionController(backgroundScope)
        followed(ready)
        runCurrent()
        assertTrue(ready.presence.value is TextPresence.Ready)

        val noBoxes = TextSelectionController(backgroundScope)
        noBoxes.follow(item, source(sourceLines = emptyList(), hasText = true))
        runCurrent()
        assertEquals(
            TextFailure.NoBoxes,
            (noBoxes.presence.value as TextPresence.Unavailable).reason,
        )

        val noText = TextSelectionController(backgroundScope)
        noText.follow(item, source(sourceLines = emptyList(), hasText = false))
        runCurrent()
        assertEquals(TextFailure.NoText, (noText.presence.value as TextPresence.Unavailable).reason)

        val notRead = TextSelectionController(backgroundScope)
        notRead.follow(item, ViewerTextSource { flowOf(null) })
        runCurrent()
        assertEquals(
            TextFailure.NotRead,
            (notRead.presence.value as TextPresence.Unavailable).reason,
        )
    }

    @Test
    fun longPressTakesTheWordUnderTheFinger() = runTest {
        val controller = TextSelectionController(backgroundScope)
        followed(controller)
        runCurrent()

        assertTrue(controller.beginAt(item, NormPoint(0.35f, 0.13f)))
        val ui = controller.state.value as TextUi.Lines
        assertEquals(TextUnit.Word, ui.selection.unit)
        assertEquals(WordRef(0, 1), ui.selection.anchor)
        assertEquals(WordRef(0, 1), ui.selection.focus)
        assertEquals("GOI", controller.copyText())
        assertEquals(1, controller.lineCount())
    }

    @Test
    fun dragExtendsByWordAcrossLinesWithExactCharacters() = runTest {
        val controller = TextSelectionController(backgroundScope)
        followed(controller)
        runCurrent()

        assertTrue(controller.beginAt(item, NormPoint(0.15f, 0.13f)))
        controller.extendTo(NormPoint(0.55f, 0.21f))
        assertEquals("BLR GOI 6E 5312\nBoarding 07:55", controller.copyText())
        assertEquals(
            6,
            (controller.state.value as TextUi.Lines)
                .selection
                .wordCount(
                    (controller.state.value as TextUi.Lines).words,
                    (controller.state.value as TextUi.Lines).blocks,
                ),
        )
    }

    @Test
    fun widenStepsWordThenLineThenParagraph() = runTest {
        val controller = TextSelectionController(backgroundScope)
        followed(controller)
        runCurrent()

        assertTrue(controller.beginAt(item, NormPoint(0.35f, 0.13f)))
        assertTrue(controller.widen())
        assertEquals(TextUnit.Line, (controller.state.value as TextUi.Lines).selection.unit)
        assertEquals("BLR GOI 6E 5312", controller.copyText())

        assertTrue(controller.widen())
        val block = controller.state.value as TextUi.Lines
        assertEquals(TextUnit.Block, block.selection.unit)
        // Lines 0 and 1 are one paragraph; line 2 follows a paragraph gap.
        assertEquals("BLR GOI 6E 5312\nBoarding 07:55", controller.copyText())
        assertFalse(controller.widen())
    }

    @Test
    fun tapInsideHoldsAndTapOutsideDismisses() = runTest {
        val controller = TextSelectionController(backgroundScope)
        followed(controller)
        runCurrent()

        assertTrue(controller.beginAt(item, NormPoint(0.35f, 0.13f)))
        assertTrue(controller.tap(NormPoint(0.35f, 0.13f)))
        assertTrue(controller.isActive())
        assertTrue(controller.isInside(NormPoint(0.35f, 0.13f)))
        assertFalse(controller.isInside(NormPoint(0.95f, 0.8f)))

        assertTrue(controller.tap(NormPoint(0.95f, 0.8f)))
        assertEquals(TextUi.Idle, controller.state.value)
    }

    @Test
    fun aLegacyRowIsSelectedAsAWholeLineNeverGuessedIntoWords() = runTest {
        val controller = TextSelectionController(backgroundScope)
        followed(controller)
        runCurrent()

        assertTrue(controller.beginAt(item, NormPoint(0.3f, 0.37f)))
        val ui = controller.state.value as TextUi.Lines
        assertEquals(TextUnit.Line, ui.selection.unit)
        assertEquals("PNR K7QZ2M", controller.copyText())
    }

    @Test
    fun lowConfidenceWordsAreNotTargets() = runTest {
        val low = listOf(lines[0].copy(words = lines[0].words.map { it.copy(confidence = 0.2f) }))
        val controller = TextSelectionController(backgroundScope)
        followed(controller, source(sourceLines = low))
        runCurrent()

        assertFalse(controller.beginAt(item, NormPoint(0.35f, 0.13f)))
        assertEquals(TextUi.Idle, controller.state.value)
    }

    @Test
    fun onlyTheConfidentWordOnAMixedLineIsSelectable() = runTest {
        val mixed =
            listOf(
                lines[0].copy(
                    words =
                        lines[0].words.mapIndexed { i, w ->
                            if (i == 1) w.copy(confidence = 0.15f) else w
                        }
                )
            )
        val controller = TextSelectionController(backgroundScope)
        followed(controller, source(sourceLines = mixed))
        runCurrent()

        // The finger is on the rejected word; the nearest selectable word is taken.
        assertTrue(controller.beginAt(item, NormPoint(0.35f, 0.13f)))
        assertEquals("BLR", controller.copyText())
    }

    @Test
    fun menuOpenSelectsEveryLineAndStepLineMovesOneLine() = runTest {
        val controller = TextSelectionController(backgroundScope)
        controller.open(item, source())
        runCurrent()

        var ui = controller.state.value as TextUi.Lines
        assertEquals(TextUnit.Line, ui.selection.unit)
        assertEquals(3, controller.lineCount())
        assertTrue(controller.copyText().contains("PNR K7QZ2M"))

        assertTrue(controller.stepLine(-1))
        ui = controller.state.value as TextUi.Lines
        assertEquals(1, controller.lineCount())
        assertEquals("Boarding 07:55", controller.copyText())

        controller.selectAll()
        assertEquals(3, controller.lineCount())
    }

    @Test
    fun videoIsUnsupportedWithoutReading() = runTest {
        var read = false
        val controller = TextSelectionController(backgroundScope)
        val video: MediaItem = SampleMedia.video(3)
        controller.open(
            video,
            ViewerTextSource {
                read = true
                flowOf(null)
            },
        )
        runCurrent()
        assertEquals(TextFailure.Video, (controller.state.value as TextUi.Unavailable).reason)
        assertFalse(read)
    }

    @Test
    fun closeReturnsToIdleAndReleaseForgetsTheRead() = runTest {
        val controller = TextSelectionController(backgroundScope)
        followed(controller)
        runCurrent()
        assertTrue(controller.beginAt(item, NormPoint(0.35f, 0.13f)))
        controller.close()
        assertEquals(TextUi.Idle, controller.state.value)
        assertTrue(controller.presence.value is TextPresence.Ready)

        controller.release()
        assertEquals(TextPresence.Unknown, controller.presence.value)
    }

    @Test
    fun copyQueryIsCappedButCopyIsNot() = runTest {
        val long = "x".repeat(1_000)
        val single = listOf(TextLine(long, 0.1f, 0.1f, 0.9f, 0.2f, 0.9f, emptyList()))
        val controller = TextSelectionController(backgroundScope)
        followed(controller, source(sourceLines = single))
        runCurrent()
        assertTrue(controller.beginAt(item, NormPoint(0.5f, 0.15f)))
        assertEquals(1_000, controller.copyText().length)
        assertEquals(400, controller.query().length)
    }
}
