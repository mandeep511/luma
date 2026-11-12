package app.luma.feature.editor.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoMomentMathTest {
    @Test
    fun frameDifferenceIsZeroForIdenticalPixelsAndGrowsWithChange() {
        val a = intArrayOf(0xFF000000.toInt(), 0xFF202020.toInt())
        assertEquals(0f, VideoMomentMath.frameDifference(a, a), 0.0001f)
        val b = intArrayOf(0xFFFFFFFF.toInt(), 0xFFE0E0E0.toInt())
        assertTrue(VideoMomentMath.frameDifference(a, b) > 0.5f)
    }

    @Test
    fun suggestionFindsTheActiveWindow() {
        val samples =
            (0 until 20).map { i ->
                val t = i * 1_000L
                val score = if (t in 8_000L..13_000L) 0.20f else 0.01f
                VideoMomentMath.MotionSample(t, score)
            }
        val suggestion = VideoMomentMath.suggestion(samples, 20_000L)
        assertNotNull(suggestion)
        val found = suggestion!!
        assertTrue(found.startMs >= 7_000L)
        assertTrue(found.endMs <= 14_000L)
        assertTrue(found.motionScore > 0.1f)
    }

    @Test
    fun staticClipGetsNoInventedMoment() {
        val samples = (0 until 20).map { VideoMomentMath.MotionSample(it * 1_000L, 0.005f) }
        assertNull(VideoMomentMath.suggestion(samples, 20_000L))
    }

    @Test
    fun tooShortOrTooFewSamplesReturnNothing() {
        assertNull(VideoMomentMath.suggestion(emptyList(), 20_000L))
        assertNull(
            VideoMomentMath.suggestion(
                listOf(
                    VideoMomentMath.MotionSample(0L, 0.5f),
                    VideoMomentMath.MotionSample(500L, 0.5f),
                ),
                1_000L,
            )
        )
        assertNull(
            VideoMomentMath.suggestion(
                listOf(
                    VideoMomentMath.MotionSample(0L, 0.5f),
                    VideoMomentMath.MotionSample(500L, 0.5f),
                    VideoMomentMath.MotionSample(1_000L, 0.5f),
                ),
                1_000L,
            )
        )
    }
}
