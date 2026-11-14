package app.luma.feature.viewer.text

import app.luma.feature.viewer.details.DetailsSamples
import app.luma.feature.viewer.details.TextLine
import app.luma.feature.viewer.details.ViewerDetailsSource
import app.luma.feature.viewer.fake.SampleMedia
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TextSelectionControllerTest {
    private val lines =
        persistentListOf(
            TextLine("BLR → GOI · 6E 5312", 0.1f, 0.1f, 0.9f, 0.16f, 0.94f),
            TextLine("Boarding 07:55 · Seat 14C", 0.1f, 0.18f, 0.8f, 0.24f, 0.92f),
            TextLine("PNR K7QZ2M", 0.1f, 0.26f, 0.5f, 0.32f, 0.9f),
        )

    private fun source(withLines: Boolean = true, hasText: Boolean = true): ViewerDetailsSource {
        val base = DetailsSamples.screenshot
        val details =
            base.copy(
                text = if (hasText) base.text else null,
                textLines = if (withLines) lines else persistentListOf(),
            )
        return ViewerDetailsSource { flowOf(details) }
    }

    @Test
    fun opensWithEveryLineSelectedAndCopiesInOrder() = runTest {
        val item = DetailsSamples.screenshotItem
        val controller = TextSelectionController(backgroundScope)
        controller.open(item, source())
        runCurrent()

        val ui = controller.state.value as TextUi.Lines
        assertEquals(0, ui.first)
        assertEquals(2, ui.last)
        assertTrue(controller.query().contains("PNR K7QZ2M"))
        assertTrue(controller.query().indexOf("BLR") < controller.query().indexOf("Boarding"))
    }

    @Test
    fun tappingALineNarrowsAndHandlesExtend() = runTest {
        val controller = TextSelectionController(backgroundScope)
        controller.open(DetailsSamples.screenshotItem, source())
        runCurrent()

        controller.tapLine(1)
        var ui = controller.state.value as TextUi.Lines
        assertEquals(1, ui.first)
        assertEquals(1, ui.last)
        assertEquals("Boarding 07:55 · Seat 14C", controller.query())

        controller.dragStart(0)
        ui = controller.state.value as TextUi.Lines
        assertEquals(0, ui.first)
        assertEquals(1, ui.last)

        controller.dragEnd(2)
        ui = controller.state.value as TextUi.Lines
        assertEquals(0, ui.first)
        assertEquals(2, ui.last)

        // Dragging the start past the end clamps rather than inverting.
        controller.dragStart(2)
        ui = controller.state.value as TextUi.Lines
        assertEquals(2, ui.first)
        assertEquals(2, ui.last)
    }

    @Test
    fun noBoxesAndNoReadAreDistinctFallbacks() = runTest {
        val noBoxes = TextSelectionController(backgroundScope)
        noBoxes.open(DetailsSamples.screenshotItem, source(withLines = false, hasText = true))
        runCurrent()
        assertEquals(
            TextFailure.NoBoxes,
            (noBoxes.state.value as TextUi.Unavailable).reason,
        )

        val unread = TextSelectionController(backgroundScope)
        unread.open(DetailsSamples.screenshotItem, source(withLines = false, hasText = false))
        runCurrent()
        assertEquals(
            TextFailure.NotRead,
            (unread.state.value as TextUi.Unavailable).reason,
        )
    }

    @Test
    fun videoIsUnsupportedWithoutReadingDetails() = runTest {
        var read = false
        val controller = TextSelectionController(backgroundScope)
        controller.open(SampleMedia.video(3)) {
            read = true
            flowOf(null)
        }
        runCurrent()
        assertEquals(TextFailure.Video, (controller.state.value as TextUi.Unavailable).reason)
        assertTrue(!read)
    }

    @Test
    fun closeReturnsToIdle() = runTest {
        val controller = TextSelectionController(backgroundScope)
        controller.open(DetailsSamples.screenshotItem, source())
        runCurrent()
        controller.close()
        assertEquals(TextUi.Idle, controller.state.value)
    }
}
