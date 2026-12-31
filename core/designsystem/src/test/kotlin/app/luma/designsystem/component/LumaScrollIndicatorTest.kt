package app.luma.designsystem.component

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The thumb is drawn, not composed, so this reads the rendered pixels at the trailing edge. A blank
 * list on the theme canvas makes the only non-canvas pixel in that strip the thumb itself.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-mdpi")
class LumaScrollIndicatorTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var listState: LazyListState
    private lateinit var scope: CoroutineScope
    private var rowCount: MutableState<Int>? = null

    private fun show(rows: Int, expectedItemCount: Int? = null) {
        val count = mutableStateOf(rows)
        rowCount = count
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = false) {
                Box(
                    Modifier.size(200.dp, 300.dp).background(LumaTheme.colors.canvas).testTag(HOST)
                ) {
                    val state = rememberLazyListState()
                    listState = state
                    scope = rememberCoroutineScope()
                    LazyColumn(
                        Modifier.fillMaxSize()
                            .lumaScrollIndicator(state, expectedItemCount = expectedItemCount),
                        state = state,
                    ) {
                        items(count.value) { Spacer(Modifier.fillMaxWidth().height(48.dp)) }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    private fun appendRows(rows: Int) {
        rowCount?.value = rows
    }

    private fun scrolledThumbPixels(): Boolean = thumbTop() != null

    /** First non-canvas pixel in the thumb's column, or null when the thumb is not drawn. */
    private fun thumbTop(): Int? {
        val pixels = rule.onNodeWithTag(HOST).captureToImage().toPixelMap()
        val thumbX = pixels.width - 4
        val referenceX = pixels.width - 40
        // The track starts 12dp in; a short scroll leaves the 44dp thumb near the top.
        for (y in 14 until minOf(pixels.height - 14, 260)) {
            if (pixels[thumbX, y] != pixels[referenceX, y]) return y
        }
        return null
    }

    @Test
    fun theThumbIsVisibleWhileAListScrollsAndFadesAfterTheLinger() {
        show(rows = 100)
        rule.runOnIdle {
            scope.launch { listState.animateScrollBy(120f, tween(durationMillis = 1_200)) }
        }
        // Long enough for the 120ms reveal to finish, still well inside the motion.
        rule.mainClock.advanceTimeBy(500)

        assertTrue("the thumb must be drawn while the list is moving", scrolledThumbPixels())

        // 1200ms of motion + 600ms linger + 240ms fade, with margin.
        rule.mainClock.advanceTimeBy(3_500)
        assertFalse("the thumb must leave after the linger", scrolledThumbPixels())
    }

    @Test
    fun aListThatFitsNeverDrawsTheThumb() {
        show(rows = 3)
        rule.runOnIdle {
            scope.launch { listState.animateScrollBy(120f, tween(durationMillis = 1_200)) }
        }
        rule.mainClock.advanceTimeBy(500)

        assertFalse("content that fits has no thumb", scrolledThumbPixels())
    }

    /**
     * The thumb is an instrument, not paint: a drag on the visible trailing strip jumps the list to
     * the finger. This is the behaviour a page like Folders or Search relies on.
     */
    @Test
    fun grabbingTheThumbMovesTheList() {
        show(rows = 200)
        rule.runOnIdle {
            scope.launch { listState.animateScrollBy(600f, tween(durationMillis = 300)) }
        }
        rule.mainClock.advanceTimeBy(400)
        val before = listState.firstVisibleItemIndex

        rule.onNodeWithTag(HOST).performTouchInput {
            down(Offset(width - 10f, 40f))
            moveTo(Offset(width - 10f, 200f))
            up()
        }
        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()

        assertTrue(
            "a grab must move the list (before=$before, after=${listState.firstVisibleItemIndex})",
            listState.firstVisibleItemIndex > before,
        )
    }

    @Test
    fun aSmallDownwardDragOnAPartialPageCannotSendTheListBackwards() {
        show(rows = 100, expectedItemCount = 200)
        rule.runOnIdle { scope.launch { listState.animateScrollToItem(50) } }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag(HOST).performTouchInput {
            down(Offset(width - 10f, 92f))
            moveTo(Offset(width - 10f, 115f))
            up()
        }
        rule.mainClock.advanceTimeBy(200)
        rule.runOnIdle {
            assertTrue("expected row 70, got ${listState.firstVisibleItemIndex}",
                listState.firstVisibleItemIndex in 68..72)
        }
    }

    /**
     * The page-append complaint, pinned end to end: 100 loaded rows inside a 200-row surface,
     * scrolled to row 40, then the second page lands. With the page's real total the thumb's
     * fraction is unchanged, so the drawn top must not move.
     */
    @Test
    fun aPageAppendWithAKnownTotalDoesNotMoveTheThumb() {
        show(rows = 100, expectedItemCount = 200)
        rule.runOnIdle { scope.launch { listState.animateScrollToItem(40) } }
        rule.mainClock.advanceTimeBy(1_000)

        val before = thumbTop()
        assertNotNull("the thumb must be visible before the append", before)

        appendRows(200)
        rule.mainClock.advanceTimeBy(300)

        val after = thumbTop()
        assertNotNull("the thumb must stay visible after the append", after)
        assertEquals(
            "a page append must not move the thumb",
            before!!.toFloat(),
            after!!.toFloat(),
            2f,
        )
    }

    /**
     * The control: without a known total the loaded count is the denominator, so the same append
     * visibly pulls the thumb up. The test above would pass trivially if the append never moved
     * anything; this proves the measurement has teeth.
     */
    @Test
    fun aPageAppendWithoutATotalMovesTheThumbUp() {
        show(rows = 100)
        rule.runOnIdle { scope.launch { listState.animateScrollToItem(40) } }
        rule.mainClock.advanceTimeBy(1_000)

        val before = thumbTop()
        assertNotNull("the thumb must be visible before the append", before)

        appendRows(200)
        rule.mainClock.advanceTimeBy(300)

        val after = thumbTop()
        assertNotNull("the thumb must stay visible after the append", after)
        assertTrue(
            "without a total the append should pull the thumb up (before=$before, after=$after)",
            after!! < before!! - 5,
        )
    }

    /**
     * A scrub can only move the grid over loaded items. Dragging past that edge must not put the
     * thumb at the finger and then leave it to glide back on release; it stops with a small
     * elastic give and returns at most that give. This is the paged-surface scrub contract.
     */
    @Test
    fun scrubbingBeyondLoadedContentStopsAtTheLoadedEdge() {
        show(rows = 100, expectedItemCount = 200)
        rule.runOnIdle { scope.launch { listState.animateScrollToItem(50) } }
        rule.mainClock.advanceTimeBy(1_000)

        // Thumb centre at row 50/199: trackTop 34, track 232 px at mdpi.
        rule.onNodeWithTag(HOST).performTouchInput {
            down(Offset(width - 10f, 92f))
            moveTo(Offset(width - 10f, 280f))
        }
        rule.mainClock.advanceTimeBy(50)

        val beforeRelease = thumbTop()
        assertNotNull("the thumb must be visible while scrubbing", beforeRelease)
        assertTrue(
            "the thumb must not run to the bottom of an unreachable track ($beforeRelease)",
            beforeRelease!! < 200,
        )

        rule.onNodeWithTag(HOST).performTouchInput { up() }
        rule.mainClock.advanceTimeBy(300)

        val afterRelease = thumbTop()
        assertNotNull("the thumb must still be visible after release", afterRelease)
        assertTrue(
            "release must not glide far past the loaded edge " +
                "(before=$beforeRelease, after=$afterRelease)",
            beforeRelease - afterRelease!! <= 30,
        )
    }

    private companion object {
        const val HOST = "scroll-indicator-host"
    }
}
