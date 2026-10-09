package app.luma.designsystem

import app.luma.designsystem.component.LumaDetentLatch
import app.luma.designsystem.component.LumaDetentWarp
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The de-clicked detent (motion.md 3.5) and its haptic latch. */
class WarpDetentTest {

    private val b = 100f
    private val w = 10f
    private val d = 0.85f

    @Test
    fun boundaryAndOutsideWindowAreExact() {
        assertEquals(b, LumaDetentWarp.warp(b, b, w, d, 1f), 0f)
        assertEquals(b + w, LumaDetentWarp.warp(b + w, b, w, d, 1f), 0f)
        assertEquals(b - w, LumaDetentWarp.warp(b - w, b, w, d, 1f), 0f)
        assertEquals(150f, LumaDetentWarp.warp(150f, b, w, d, 1f), 0f)
        assertEquals(42f, LumaDetentWarp.warp(42f, b, w, d, 1f), 0f)
    }

    @Test
    fun gainLingersAtBoundaryAndPeaksToCatchUp() {
        assertEquals(1f - d, LumaDetentWarp.gain(b, b, w, d, 1f), 1e-5f)
        val peak = b + LumaDetentWarp.CATCH_UP_PEAK * w
        assertEquals(1f + 0.8f * d, LumaDetentWarp.gain(peak, b, w, d, 1f), 1e-4f)
        assertEquals(1f, LumaDetentWarp.gain(b + w, b, w, d, 1f), 1e-5f)
        // The linger starts at 1/sqrt(5) of the half-width.
        val onset = b + LumaDetentWarp.LINGER_ONSET * w
        assertEquals(1f, LumaDetentWarp.gain(onset, b, w, d, 1f), 1e-4f)
    }

    @Test
    fun contentIsPulledTowardTheBoundaryNeverPast() {
        for (i in 1 until 100) {
            val y = b - w + 2f * w * i / 100f
            val f = LumaDetentWarp.warp(y, b, w, d, 1f)
            assertTrue(abs(f - b) <= abs(y - b) + 1e-4f)
            assertTrue((f - b) * (y - b) >= 0f) // same side
        }
    }

    @Test
    fun warpIsMonotonicWithNoDeadZone() {
        for (depth in floatArrayOf(0.7f, 0.8f, 0.85f, 0.9f)) {
            var prev = LumaDetentWarp.warp(b - w - 1f, b, w, depth, 1f)
            for (i in 0..2000) {
                val y = b - w - 1f + (2f * w + 2f) * i / 2000f
                val f = LumaDetentWarp.warp(y, b, w, depth, 1f)
                assertTrue("depth $depth at $y", f >= prev - 1e-5f)
                prev = f
            }
            assertTrue(LumaDetentWarp.gain(b, b, w, depth, 1f) > 0f)
        }
    }

    @Test
    fun zeroStrengthIsIdentity() {
        for (y in floatArrayOf(91f, 95f, 100f, 103f, 109f)) {
            assertEquals(y, LumaDetentWarp.warp(y, b, w, d, 0f), 0f)
            assertEquals(1f, LumaDetentWarp.gain(y, b, w, d, 0f), 0f)
        }
    }

    @Test
    fun unwarpInvertsWarp() {
        for (i in 0..200) {
            val y = b - 1.5f * w + 3f * w * i / 200f
            val f = LumaDetentWarp.warp(y, b, w, 0.8f, 1f)
            assertEquals(y, LumaDetentWarp.unwarp(f, b, w, 0.8f, 1f), 1e-3f)
        }
    }

    @Test
    fun strengthFadesWithSpeed() {
        assertEquals(1f, LumaDetentWarp.strength(40f, 80f, 240f), 0f)
        assertEquals(0f, LumaDetentWarp.strength(-300f, 80f, 240f), 0f)
        assertEquals(0.5f, LumaDetentWarp.strength(160f, 80f, 240f), 1e-5f)
    }

    @Test
    fun settleOnlyWhenSlowCloseAndShort() {
        assertTrue(LumaDetentWarp.shouldSettle(103f, b, w, 1f, 2f, 10f))
        assertFalse(LumaDetentWarp.shouldSettle(103f, b, w, 0.4f, 2f, 10f)) // too fast
        assertFalse(LumaDetentWarp.shouldSettle(106f, b, w, 1f, 2f, 10f)) // outside w/2
        assertFalse(LumaDetentWarp.shouldSettle(103f, b, w, 1f, 20f, 10f)) // too far to travel
    }

    @Test
    fun halfWidthAndDetentability() {
        assertEquals(10f, LumaDetentWarp.halfWidth(10f, 64f), 0f)
        assertEquals(7f, LumaDetentWarp.halfWidth(10f, 20f), 1e-5f)
        assertTrue(LumaDetentWarp.isDetentable(spacing = 4f, gain = 0.25f, minSpacing = 16f))
        assertFalse(LumaDetentWarp.isDetentable(spacing = 4f, gain = 1f, minSpacing = 16f))
    }

    @Test
    fun straightenWarpLingersAtZero() {
        // Editor: angle is the coordinate, w = 0.6 degrees, D = 0.8.
        val f = LumaDetentWarp.warp(0.1f, 0f, 0.6f, 0.8f, 1f)
        assertTrue(f > 0f && f < 0.03f)
        assertEquals(2f, LumaDetentWarp.warp(2f, 0f, 0.6f, 0.8f, 1f), 0f)
    }

    @Test
    fun latchFiresOnApproachOnly() {
        val latch = LumaDetentLatch(fireDistance = 0.27f, rearmDistance = 1.2f)
        latch.reset(3f, 0f)
        assertFalse(latch.update(1f, 0f))
        assertFalse(latch.update(0.5f, 0f))
        assertTrue(latch.update(0.2f, 0f)) // approaching inside the fire distance
        assertFalse(latch.update(0.1f, 0f)) // fired once
        assertFalse(latch.update(-0.2f, 0f)) // crossing again does not re-fire
        assertFalse(latch.update(0.3f, 0f)) // tremor around the detent
        assertFalse(latch.update(1.0f, 0f)) // not yet re-armed
        assertFalse(latch.update(1.3f, 0f)) // re-arms, moving away never fires
        assertFalse(latch.update(1.5f, 0f))
        assertTrue(latch.update(-2f, 0f)) // a jump across the detent fires
    }

    @Test
    fun latchStartingAtDetentStaysQuietUntilItLeaves() {
        val latch = LumaDetentLatch(fireDistance = 0.27f, rearmDistance = 1.2f)
        latch.reset(0f, 0f)
        assertFalse(latch.armed)
        assertFalse(latch.update(0.2f, 0f))
        assertFalse(latch.update(0.1f, 0f))
        assertFalse(latch.update(1.25f, 0f))
        assertTrue(latch.armed)
        assertTrue(latch.update(0.1f, 0f))
    }
}
