package app.luma.feature.viewer.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrRevealTest {
    @Test
    fun theRampStartsAtTheMinimumAndEndsAtTheFullRendition() {
        assertEquals(0f, HdrReveal.fraction(0), 0.0001f)
        assertEquals(1f, HdrReveal.fraction(HdrReveal.DURATION_MS), 0.0001f)
        assertEquals(1f, HdrReveal.fraction(HdrReveal.DURATION_MS * 3), 0.0001f)
    }

    @Test
    fun theCurveIsAccelerateDecelerate() {
        assertEquals(0.5f, HdrReveal.fraction(HdrReveal.DURATION_MS / 2), 0.0001f)
        var previous = 0f
        for (ms in 0..HdrReveal.DURATION_MS step 25) {
            val next = HdrReveal.fraction(ms)
            assertTrue("the ramp must never go backwards at $ms ms", next >= previous)
            previous = next
        }
    }

    @Test
    fun theRatioInterpolatesPerChannel() {
        assertEquals(1f, HdrReveal.ratioAt(1f, 5f, 0f), 0.0001f)
        assertEquals(5f, HdrReveal.ratioAt(1f, 5f, 1f), 0.0001f)
        assertEquals(3f, HdrReveal.ratioAt(1f, 5f, 0.5f), 0.0001f)
        assertEquals(0.75f, HdrReveal.ratioAt(0.5f, 1f, 0.5f), 0.0001f)
    }

    @Test
    fun theDurationMatchesTheDecompiledAnimator() {
        // Google Photos: ObjectAnimator.setDuration(1500L) around the gain-map ratioMax.
        assertEquals(1_500L, HdrReveal.DURATION_MS)
    }
}
