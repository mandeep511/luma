package app.luma.feature.viewer.pager

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.luma.feature.viewer.testing.PHONE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The page's one-finger arbitration, without a pager:
 *
 * - a downward drag is still a dismiss while the pager is landing a page turn (it used to be
 *   refused because the pager was scrolling, which handed the gesture to the pager);
 * - a downward drag the viewer cannot take is consumed, so a paging ancestor cannot turn it into a
 *   sideways page move under a vertical finger.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerPageGesturesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private class Recorder(
        var dismissable: Boolean = true,
        var settling: Boolean = true,
    ) : ViewerPageGestureHandler {
        var dismissStarts = 0
        var dismissedDy = 0f

        override fun onDown() = Unit
        override fun isZoomed() = false
        override fun canPanX(dx: Float) = false
        override fun canDismiss() = dismissable
        override fun canOpenDetails() = false
        override fun isPagerSettling() = settling
        override fun onTransformStart() = Unit
        override fun onTransform(centroid: Offset, pan: Offset, zoom: Float) = Unit
        override fun onTransformEnd(centroid: Offset, velocity: Offset) = Unit
        override fun onDismissStart(at: Offset) {
            dismissStarts++
        }
        override fun onDismissDrag(delta: Offset, velocity: Float) {
            dismissedDy += delta.y
        }
        override fun onDismissEnd(velocity: Offset) = Unit
        override fun onDetailsDragStart() = Unit
        override fun onDetailsDrag(dy: Float) = Unit
        override fun onDetailsDragEnd(vy: Float) = Unit
    }

    @Test
    fun aDownwardDragDismissesWhileThePagerIsStillLanding() {
        val handler = Recorder(dismissable = true, settling = true)
        rule.setContent {
            Box(Modifier.fillMaxSize().viewerPageGestures(handler))
        }

        rule.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, 24f))
            moveBy(Offset(0f, 240f))
            up()
        }

        assertEquals("the pull must start a dismiss, not be dropped", 1, handler.dismissStarts)
        assertTrue("the photo must follow the finger", handler.dismissedDy > 0f)
    }

    @Test
    fun aDownwardDragTheViewerCannotTakeNeverPagesThePager() {
        val handler = Recorder(dismissable = false, settling = true)
        val scroll = ScrollState(0)
        rule.setContent {
            Box(Modifier.fillMaxSize().horizontalScroll(scroll)) {
                Box(Modifier.width(3000.dp).fillMaxHeight().viewerPageGestures(handler))
            }
        }

        rule.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(-20f, 140f))
            moveBy(Offset(-200f, 300f))
            up()
        }

        assertEquals("no dismiss is possible here", 0, handler.dismissStarts)
        assertEquals("a vertical drag must not page the pager", 0, scroll.value)
    }
}
