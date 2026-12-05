package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import app.luma.designsystem.foundation.PageArrivalRequest
import app.luma.designsystem.foundation.lumaPageArrival
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The shared entrance settles the last 8% of the page by drawing the canvas over the body, which is
 * exactly what a real page fading in on its own canvas looks like: the header stays byte-identical,
 * nothing moves, and the body arrives.
 *
 * The page under test is black on the theme canvas, so "arriving" is measurable (black lifts toward
 * the canvas by 8%) and "settled" is exact (black has no colour cast).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LumaPageArrivalTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aPageArrivesFromJustOutOfFocusAndSettlesFully() {
        val request = PageArrivalRequest()
        rule.mainClock.autoAdvance = false
        rule.setContent { LumaTheme(reducedMotion = false) { ArrivingPage(request) } }
        rule.mainClock.advanceTimeByFrame()
        val first = centerPixel()

        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        val settled = centerPixel()

        assertTrue(
            "the first frame must sit below the settled page: first=${first.red}, settled=${settled.red}",
            first.red > settled.red + 0.02f,
        )
        assertEquals("the page must settle fully opaque", 0f, settled.red, 0.02f)
        assertEquals("the page must settle without a colour cast", 0f, settled.green, 0.02f)
        assertEquals("the page must settle without a colour cast", 0f, settled.blue, 0.02f)
    }

    @Test
    fun aPageWithoutAnExplicitNavigationRequestStartsAtRest() {
        rule.mainClock.autoAdvance = false
        rule.setContent { LumaTheme(reducedMotion = false) { ArrivingPage(request = null) } }
        rule.mainClock.advanceTimeByFrame()
        assertEquals("launch must be fully painted", 0f, centerPixel().red, .02f)
    }

    @Test
    fun navigationLeavesTheHeaderOpaqueWhileTheBodyArrives() {
        val request = PageArrivalRequest()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            LumaTheme(reducedMotion = false) { ArrivingPage(request, stationaryTop = 80f) }
        }
        rule.mainClock.advanceTimeByFrame()
        val pixels = rule.onRoot().captureToImage().toPixelMap()
        // Above the stationary boundary the header is untouched, byte for byte.
        assertEquals("the header must not dim", 0f, pixels[20, 20].red, 0.005f)
        assertEquals("the header must not dim", 0f, pixels[20, 20].blue, 0.005f)
        // Below it the body arrives.
        assertTrue(
            "the body must arrive",
            pixels[pixels.width / 2, pixels.height / 2].red > 0.02f,
        )
    }

    @Composable
    private fun ArrivingPage(request: PageArrivalRequest?, stationaryTop: Float = 0f) {
        // The page sits on the theme canvas in the app, so the veil blends toward that.
        Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
            Box(
                Modifier.fillMaxSize()
                    .lumaPageArrival(request) { stationaryTop }
                    .background(Color.Black)
            )
        }
    }

    private fun centerPixel(): Color =
        rule.onRoot().captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
}
