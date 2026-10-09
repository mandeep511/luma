package app.luma.feature.onboarding.hang

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Drives [FrameHangController.run] with a 60 Hz fake frame clock; [hook] sees the prior frame. */
private class StepClock(private val hook: (frameMs: Long) -> Unit = {}) : MonotonicFrameClock {
    var nanos = 0L

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
        hook(nanos / 1_000_000)
        nanos += 16_666_667L
        return onFrame(nanos)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameHangControllerTest {
    private val from = { i: Int -> Rect(10f * i, 0f, 10f * i + 80f, 100f) }

    private fun host(ready: Int = HANG_COUNT) =
        FakeFirstGridHost(
            rootWidthPx = 1080f,
            gridTopPx = 400f,
            insetPx = 21f,
            gutterPx = 10.5f,
            ready = ready,
        )

    @Test
    fun completesAndFlipsGhostsInLandingOrder() {
        val c = FrameHangController()
        val ghostsAt1000 = BooleanArray(HANG_COUNT)
        var sampled = false
        val clock = StepClock { ms ->
            if (!sampled && ms >= 1_000 && ms < 1_016) {
                sampled = true
                for (i in 0 until HANG_COUNT) ghostsAt1000[i] = c.isGhost(i)
            }
        }
        assertTrue(c.isGhost(0)) // waiting under the wall
        runBlocking(clock) { c.run(host(), from, reducedMotion = false) }
        assertTrue(c.finished)
        assertEquals(HangOutcome.Completed, c.outcome)
        assertTrue(sampled)
        // ~984ms into the hang: photo 0 (lands at 980) is down, the rest are still flying.
        assertFalse(ghostsAt1000[0])
        assertTrue(ghostsAt1000[7])
        for (i in 0 until HANG_COUNT) assertFalse(c.isGhost(i))
        assertEquals(0f, c.wallAlpha())
        assertEquals(1f, c.dockArrival())
    }

    @Test
    fun positionsPastEightAreNeverGhosts() {
        val c = FrameHangController()
        assertFalse(c.isGhost(8))
        assertFalse(c.isGhost(100))
        assertFalse(c.isGhost(-1))
    }

    @Test
    fun skipsWhenSlow() {
        val c = FrameHangController()
        var wallMid = -1f
        val clock = StepClock { ms -> if (ms in 400..415) wallMid = c.wallAlpha() }
        runBlocking(clock) { c.run(host(ready = 5), from, reducedMotion = false) }
        assertEquals(HangOutcome.SkippedSlow, c.outcome)
        assertTrue("wall mid-fade $wallMid", wallMid > 0f && wallMid < 1f)
        assertFalse(c.isGhost(0))
    }

    @Test
    fun reducedMotionSkipsImmediately() {
        val c = FrameHangController()
        val clock = StepClock()
        runBlocking(clock) { c.run(host(), from, reducedMotion = true) }
        assertEquals(HangOutcome.ReducedMotion, c.outcome)
        assertTrue(clock.nanos / 1_000_000 <= 160)
        assertFalse(c.dockRises)
    }

    @Test
    fun touchFinishesOnTheNextFrame() {
        val c = FrameHangController()
        var finishedAtMs = 0L
        val clock = StepClock { ms ->
            if (ms >= 600 && finishedAtMs == 0L) {
                c.finish()
                finishedAtMs = ms
            }
        }
        runBlocking(clock) { c.run(host(), from, reducedMotion = false) }
        assertEquals(HangOutcome.FinishedByTouch, c.outcome)
        assertTrue(clock.nanos / 1_000_000 - finishedAtMs <= 17)
        for (i in 0 until HANG_COUNT) assertFalse(c.isGhost(i))
        assertEquals(0f, c.wallAlpha())
        assertEquals(1f, c.dockArrival())
    }

    @Test
    fun finishBeforeRunMakesRunANoOp() {
        val c = FrameHangController()
        c.finish()
        runBlocking(StepClock()) { c.run(host(), from, reducedMotion = false) }
        assertEquals(HangOutcome.FinishedByTouch, c.outcome)
        assertTrue(c.finished)
    }
}
