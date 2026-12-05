package app.luma.feature.viewer

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.details.FakeViewerDetailsSource
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.image.ViewerImageLoader
import app.luma.feature.viewer.testing.FakeViewerImageLoader
import app.luma.feature.viewer.testing.PHONE
import app.luma.feature.viewer.transition.ViewerReturnTarget
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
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
        drawFrame()
    }

    /**
     * Robolectric's `waitForIdle` composes and lays out but does not record a draw pass. The hole
     * contract is about a drawn frame, so each assertion that expects the tile to be hidden forces
     * one; assertions that expect it visible still force nothing.
     */
    private fun drawFrame() {
        rule.onRoot().captureToImage()
    }

    @Test
    fun openingHidesTheTappedTileAndAsksForItsRect() {
        val target = RecordingTarget()
        show(target)
        drawFrame()

        assertEquals(listOf(1L), target.boundsAsked)
        assertEquals(listOf<Long?>(1L), target.hiddenCalls)
        assertTrue("nothing settled, so the grid must not move", target.followed.isEmpty())
    }

    @Test
    fun aCapturedOriginIsUsedOnlyForOpeningAndReturnStillFindsTheLiveTile() {
        val target = RecordingTarget(rect = Rect(500f, 900f, 800f, 1200f))
        show(target, openingBounds = Rect(24f, 240f, 324f, 540f))
        drawFrame()

        assertTrue("the opening must use the tap-time tile", target.boundsAsked.isEmpty())
        assertEquals(listOf<Long?>(1L), target.hiddenCalls)

        rule.onAllNodesWithContentDescription("Back")[0].performTouchInput { click() }
        settle()

        assertEquals(
            "the close must use the tile's current position",
            listOf(1L),
            target.boundsAsked,
        )
    }

    @Test
    fun aDragAsksTheGridForNothingUntilItSettles() {
        val target = RecordingTarget()
        show(target)
        drawFrame()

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

    /**
     * A downward drag that starts while the next page is still landing. The pager reports the old
     * page as settled and is still scrolling for a few frames, which used to refuse the drag and
     * hand the gesture to the pager (a swipe with any sideways drift paged again). The photo being
     * pulled down is the one arriving, so it must be the one adopted and flown home.
     */
    @Test
    fun downwardDragDuringThePageTurnDismissesTheArrivingPhoto() {
        val target = RecordingTarget()
        var closed = 0
        show(target, onBack = { closed++ })

        // Hold the clock at the swipe's release: the page turn has not landed yet.
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { swipeLeft() }
        assertTrue(
            "the turn must still be in flight: followed=${target.followed} " +
                "t=${rule.mainClock.currentTime}",
            target.followed.isEmpty(),
        )

        rule.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, 60f))
            moveBy(Offset(0f, 600f))
            up()
        }
        rule.mainClock.autoAdvance = true
        settle()

        assertEquals("a downward drag must always dismiss", 1, closed)
        assertEquals("the arriving photo is the one the grid follows", listOf(2L), target.followed)
        assertTrue("the arriving photo flies home", target.hiddenCalls.contains(2L))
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
        // Force the frame the contract is about: Robolectric does not draw on waitForIdle alone.
        drawFrame()
        assertEquals(listOf<Long?>(1L), target.hiddenCalls)

        rule.runOnIdle { mounted = false }
        rule.waitForIdle()
        assertEquals(
            "the hole must not outlive the viewer entry",
            listOf<Long?>(1L, null),
            target.hiddenCalls,
        )
    }

    /**
     * The tile may not be hidden before any frame has been drawn: the grid applies its draw-only
     * hide immediately, while this page needs composition/measure first, and that gap was the
     * one-frame blink on a cold open (D36). The open effect runs during apply, so with the clock
     * stopped the old code had already hidden the tile here; the hide now comes from the page's
     * own draw. `openingHidesTheTappedTileAndAsksForItsRect` pins that it does hide once the
     * frames run.
     */
    @Test
    fun theTileIsNotHiddenBeforeAnyFrameIsDrawn() {
        val target = RecordingTarget()
        rule.mainClock.autoAdvance = false
        try {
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
                        onBack = {},
                        returnTarget = target,
                    )
                }
            }
            rule.waitForIdle()
            assertEquals(
                "no frame has drawn yet, so the grid tile must still be drawn",
                emptyList<Long?>(),
                target.hiddenCalls,
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun noThumbnailAndASuspendedDecodeKeepTheSourceUntilRealPixelsDraw() {
        val target = RecordingTarget()
        val decoded = CompletableDeferred<Bitmap?>()
        val loader = object : ViewerImageLoader by FakeViewerImageLoader() {
            override fun peekThumbnail(item: MediaItem): Bitmap? = null
            override suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap? = decoded.await()
        }
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent {
                LumaTheme {
                    ViewerContent(
                        window = ViewerWindow.single(SampleMedia.hero),
                        initialId = SampleMedia.hero.id,
                        favourite = false,
                        images = loader,
                        detailsSource = FakeViewerDetailsSource(),
                        onPageSettled = {},
                        onToggleFavourite = {},
                        onNavigate = {},
                        onBack = {},
                        returnTarget = target,
                    )
                }
            }
            rule.mainClock.advanceTimeBy(128)
            drawFrame()
            rule.runOnIdle {
                assertTrue("a draw with no pixels must not hide the grid tile", target.hiddenCalls.isEmpty())
            }
            rule.mainClock.advanceTimeBy(1_200)
            rule.runOnIdle {
                assertTrue("finishing motion cannot invent a replacement image", target.hiddenCalls.isEmpty())
                decoded.complete(Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888))
            }
            rule.mainClock.advanceTimeBy(64)
            drawFrame()
            rule.runOnIdle { assertEquals(listOf<Long?>(1L), target.hiddenCalls) }
        } finally {
            rule.mainClock.autoAdvance = true
        }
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
