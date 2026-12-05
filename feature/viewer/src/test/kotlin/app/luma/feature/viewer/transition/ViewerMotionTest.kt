package app.luma.feature.viewer.transition

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import java.lang.reflect.Proxy
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frame-clock checks for immediate startup and reversals before a flight has landed. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ViewerMotionTest {
    private val fit = Rect(0f, 300f, 1080f, 1740f)
    private val tile = Rect(100f, 200f, 400f, 500f)

    private fun TestScope.motion(reduced: Boolean = false): ViewerMotion {
        val clock =
            object : MonotonicFrameClock {
                override val key: CoroutineContext.Key<*>
                    get() = MonotonicFrameClock

                override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                    delay(16)
                    return onFrame(testScheduler.currentTime * 1_000_000)
                }
            }
        return ViewerMotion(1f, reduced, CoroutineScope(backgroundScope.coroutineContext + clock))
            .apply {
                setViewport(1080f, 2400f)
            }
    }

    private fun photo(motion: ViewerMotion): Map<String, Any?> {
        val values = HashMap<String, Any?>()
        val layer =
            Proxy.newProxyInstance(
                GraphicsLayerScope::class.java.classLoader,
                arrayOf(GraphicsLayerScope::class.java),
            ) { _, method, arguments ->
                if (method.name.startsWith("set")) values[method.name] = arguments?.firstOrNull()
                null
            } as GraphicsLayerScope
        motion.applyPhoto(layer, fit, null)
        return values
    }

    @Test
    fun aColdPreviewDoesNotHoldThePhotoAtItsTile() = runTest {
        val motion = motion()
        motion.open(tile, 4f, fit)
        val initialScale = photo(motion)["setScaleX"] as Float
        advanceTimeBy(32)
        runCurrent()
        assertTrue(
            "The photo must move in the first frames, even with no decoded preview",
            (photo(motion)["setScaleX"] as Float) > initialScale,
        )
    }

    @Test
    fun openingWithoutATileComesIntoFocusInsteadOfPopping() = runTest {
        val motion = motion()
        motion.open(null, 4f, fit)
        val first = photo(motion)
        assertTrue("the arriving photo is slightly small", (first["setScaleX"] as Float) < 1f)
        assertTrue("and transparent", (first["setAlpha"] as Float) < 1f)
        advanceTimeBy(256)
        runCurrent()
        val settled = photo(motion)
        assertEquals(1f, settled["setScaleX"] as Float, 0.0001f)
        assertEquals(1f, settled["setAlpha"] as Float, 0.0001f)
    }

    @Test
    fun losingTheReturnTileDuringOpeningPreservesTheExactDisplayedPhoto() = runTest {
        val motion = motion()
        motion.open(tile, 4f, fit)
        advanceTimeBy(80)
        runCurrent()
        val before = photo(motion)
        motion.close(fit = fit, zoom = null, target = null)
        val after = photo(motion)
        assertEquals(before["setScaleX"] as Float, after["setScaleX"] as Float, 0.00001f)
        assertEquals(before["setTranslationX"] as Float, after["setTranslationX"] as Float, 0.001f)
        assertEquals(before["setTranslationY"] as Float, after["setTranslationY"] as Float, 0.001f)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(0f, motion.canvasAlpha(), 0f)
    }

    @Test
    fun aChangedReturnTileDuringOpeningPreservesTheExactDisplayedPhoto() = runTest {
        val motion = motion()
        motion.open(tile, 4f, fit)
        advanceTimeBy(80)
        runCurrent()
        val before = photo(motion)
        motion.close(fit = fit, zoom = null, target = Rect(500f, 700f, 800f, 1000f))
        val after = photo(motion)
        assertEquals(before["setScaleX"] as Float, after["setScaleX"] as Float, 0.00001f)
        assertEquals(before["setTranslationX"] as Float, after["setTranslationX"] as Float, 0.001f)
        assertEquals(before["setTranslationY"] as Float, after["setTranslationY"] as Float, 0.001f)
    }

    @Test
    fun predictiveBackCommitPreservesCanvasOpacityAndPhotoPosition() = runTest {
        val motion = motion()
        motion.snapOpen()
        motion.backProgress(0.6f, true)
        val before = photo(motion)
        val canvas = motion.canvasAlpha()
        motion.close(fit = fit, zoom = null, target = tile)
        val after = photo(motion)
        assertEquals(canvas, motion.canvasAlpha(), 0.00001f)
        assertEquals(before["setScaleX"] as Float, after["setScaleX"] as Float, 0.00001f)
        assertEquals(before["setTranslationX"] as Float, after["setTranslationX"] as Float, 0.001f)
    }

    @Test
    fun catchingAnOpeningPhotoDoesNotSnapToFullSize() = runTest {
        val motion = motion()
        motion.open(tile, 4f, fit)
        advanceTimeBy(80)
        runCurrent()
        val before = photo(motion)
        val canvas = motion.canvasAlpha()
        motion.beginDrag(500f, 700f, 1L)
        val after = photo(motion)
        assertEquals(canvas, motion.canvasAlpha(), 0.000001f)
        assertEquals(before["setScaleX"] as Float, after["setScaleX"] as Float, 0.00001f)
        assertEquals(before["setTranslationY"] as Float, after["setTranslationY"] as Float, 0.001f)
        motion.dragBy(10f, 40f)
        motion.endDrag(0f, 0f, fit, null) { tile }
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1f, photo(motion)["setScaleX"] as Float, 0.00001f)
        assertEquals(1f, motion.canvasAlpha(), 0f)
    }

    @Test
    fun cancelledBackCannotFightANewGesture() = runTest {
        val motion = motion()
        motion.snapOpen()
        motion.backProgress(0.8f, true)
        motion.backCancelled()
        advanceTimeBy(32)
        runCurrent()
        motion.backProgress(0.6f, false)
        val before = photo(motion)
        val canvas = motion.canvasAlpha()
        advanceTimeBy(64)
        runCurrent()
        assertEquals(canvas, motion.canvasAlpha(), 0f)
        assertEquals(before["setScaleX"] as Float, photo(motion)["setScaleX"] as Float, 0f)
    }

    @Test
    fun reducedMotionCloseOnlyFades() = runTest {
        val motion = motion(reduced = true)
        motion.snapOpen()
        motion.close(fit = fit, zoom = null, target = tile)
        advanceTimeBy(64)
        runCurrent()
        val frame = photo(motion)
        assertEquals(1f, frame["setScaleX"] as Float, 0f)
        assertEquals(0f, frame["setTranslationX"] as Float, 0f)
        assertEquals(0f, frame["setTranslationY"] as Float, 0f)
        assertTrue((frame["setAlpha"] as Float) < 1f)
    }
}
