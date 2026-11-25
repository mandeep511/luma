package app.luma.feature.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.luma.core.model.MediaId
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.details.FakeViewerDetailsSource
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.testing.FakeViewerImageLoader
import app.luma.feature.viewer.testing.PHONE
import app.luma.feature.viewer.transition.ViewerReturnTarget
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The viewer's side of the shared-element hand-off, over a recording [ViewerReturnTarget]:
 *
 * - opening hides the tapped tile and asks for its rect exactly once;
 * - a drag asks the grid for nothing (no follow, no hide, no scroll) until it settles;
 * - the settle asks for the new tile once, and does not touch the hole;
 * - closing asks for the settled tile and hides it, and the hole is cleared once the photo lands;
 * - with no rect (the photo left the catalog, the tile is not laid out, reduced motion) nothing is
 *   hidden, so a fade never leaves a hole.
 *
 * The decision rules themselves are pure and covered by `transition/ViewerFlightTest`; this pins
 * that the composable calls them at the right moments and no more often.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerReturnTargetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private class RecordingTarget(
        private val rect: Rect? = Rect(24f, 240f, 324f, 540f),
        private val atRest: Boolean = true,
    ) : ViewerReturnTarget {
        val boundsAsked = mutableListOf<Long>()
        val followed = mutableListOf<Long>()
        val hiddenCalls = mutableListOf<Long?>()

        override fun boundsOf(mediaId: Long): Rect? {
            boundsAsked += mediaId
            return rect
        }

        override fun isAtRest(mediaId: Long): Boolean = atRest

        override fun ensureVisible(mediaId: Long) {
            followed += mediaId
        }

        override fun setHidden(mediaId: Long?) {
            hiddenCalls += mediaId
        }
    }

    private val window =
        ViewerWindow(SampleMedia.library.toImmutableList(), moreBefore = false, moreAfter = false)

    private fun show(
        target: ViewerReturnTarget,
        openingBounds: Rect? = null,
        onBack: () -> Unit = {},
    ) {
        rule.setContent {
            LumaTheme {
                ViewerContent(
                    window = window,
                    initialId = MediaId(1),
                    favourite = false,
                    images = FakeViewerImageLoader(),
                    detailsSource = FakeViewerDetailsSource(),
                    onPageSettled = {},
                    onToggleFavourite = {},
                    onNavigate = {},
                    onBack = onBack,
                    returnTarget = target,
                    openingBounds = openingBounds,
                )
            }
        }
        rule.waitForIdle()
        // Past the open glide: the pager only accepts drags once the phase is Open.
        rule.mainClock.advanceTimeBy(1_200)
        rule.waitForIdle()
    }

    private fun page() = rule.onAllNodesWithContentDescription("Photo", substring = true)[0]

    private fun settle() {
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
    }

    @Test
    fun openingHidesTheTappedTileAndAsksForItsRect() {
        val target = RecordingTarget()
        show(target)

        assertEquals(listOf(1L), target.boundsAsked)
        assertEquals(listOf<Long?>(1L), target.hiddenCalls)
        assertTrue("nothing settled, so the grid must not move", target.followed.isEmpty())
    }

    @Test
    fun aCapturedOriginIsUsedOnlyForOpeningAndReturnStillFindsTheLiveTile() {
        val target = RecordingTarget(rect = Rect(500f, 900f, 800f, 1200f))
        show(target, openingBounds = Rect(24f, 240f, 324f, 540f))

        assertTrue("the opening must use the tap-time tile", target.boundsAsked.isEmpty())
        assertEquals(listOf<Long?>(1L), target.hiddenCalls)

        rule.onAllNodesWithContentDescription("Back")[0].performTouchInput { click() }
        settle()

        assertEquals("the close must use the tile's current position", listOf(1L), target.boundsAsked)
    }

    @Test
    fun aDragAsksTheGridForNothingUntilItSettles() {
        val target = RecordingTarget()
        show(target)

        // A partial drag with the finger still down: no follow, no hide, no scroll.
        page().performTouchInput {
            down(center)
            moveBy(Offset(-420f, 0f), delayMillis = 240)
        }
        rule.waitForIdle()
        assertTrue("a drag must not follow the grid", target.followed.isEmpty())
        assertEquals(
            "the hole is still the opened photo's tile",
            listOf<Long?>(1L),
            target.hiddenCalls,
        )

        // Released short of the snap: it springs back to the same page, which is not a settle.
        page().performTouchInput { up() }
        settle()
        assertTrue("a cancelled drag moves nothing", target.followed.isEmpty())

        // A real swipe settles on the next page: exactly one follow, and no extra hole.
        page().performTouchInput { swipeLeft() }
        settle()
        assertEquals(listOf(2L), target.followed)
        assertEquals(listOf<Long?>(1L), target.hiddenCalls)
    }

    @Test
    fun closingAsksForTheSettledTileAndClearsTheHoleWhenItLands() {
        val target = RecordingTarget()
        var closed = 0
        show(target, onBack = { closed++ })

        page().performTouchInput { swipeLeft() }
        settle()
        target.boundsAsked.clear()

        // The top bar's Back: the same path as the Escape key and a committed predictive back.
        rule.onAllNodesWithContentDescription("Back")[0].performTouchInput { click() }
        settle()

        assertEquals(listOf(2L), target.boundsAsked)
        // Hidden for the flight, then drawn again once the photo landed (the grid is revealed).
        assertEquals(listOf<Long?>(1L, 2L, null), target.hiddenCalls)
        assertEquals(1, closed)
    }

    @Test
    fun disposingTheViewerEntryClearsTheHoleEvenWithoutAClose() {
        val target = RecordingTarget()
        var mounted by mutableStateOf(true)
        rule.setContent {
            LumaTheme {
                if (mounted) {
                    ViewerContent(
                        window = window,
                        initialId = MediaId(1),
                        favourite = false,
                        images = FakeViewerImageLoader(),
                        detailsSource = FakeViewerDetailsSource(),
                        onPageSettled = {},
                        onToggleFavourite = {},
                        onNavigate = {},
                        onBack = {},
                        returnTarget = target,
                    )
                }
            }
        }
        rule.waitForIdle()
        assertEquals(listOf<Long?>(1L), target.hiddenCalls)

        rule.runOnIdle { mounted = false }
        rule.waitForIdle()
        assertEquals(
            "the hole must not outlive the viewer entry",
            listOf<Long?>(1L, null),
            target.hiddenCalls,
        )
    }

    @Test
    fun aFadeHidesNothing() {
        val target = RecordingTarget(rect = null)
        show(target)

        // No rect: the viewer fades in place and the tile stays drawn, so nothing is left behind.
        // (A null hole at open is already "shown"; no setHidden call is needed.)
        assertEquals(emptyList<Long?>(), target.hiddenCalls)
    }

    @Test
    fun closingFromAnOffRestTileFadesAndClearsWithoutAskingForARect() {
        val target = RecordingTarget(atRest = false)
        var closed = 0
        show(target, onBack = { closed++ })

        page().performTouchInput { swipeLeft() }
        settle()
        target.boundsAsked.clear()

        rule.onAllNodesWithContentDescription("Back")[0].performTouchInput { click() }
        settle()

        // No flight: no bounds read at close, and the opened hole is cleared rather than hidden.
        assertTrue(target.boundsAsked.isEmpty())
        assertEquals(listOf<Long?>(1L, null), target.hiddenCalls)
        assertEquals(1, closed)
    }
}
