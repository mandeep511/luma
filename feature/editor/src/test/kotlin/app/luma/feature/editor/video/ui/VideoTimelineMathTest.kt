package app.luma.feature.editor.video.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTimelineMathTest {
    @Test
    fun positionMapsBothWays() {
        assertEquals(0f, VideoTimelineMath.xFor(0L, 300f, 30_000L), 0.001f)
        assertEquals(150f, VideoTimelineMath.xFor(15_000L, 300f, 30_000L), 0.001f)
        assertEquals(15_000L, VideoTimelineMath.msFor(150f, 300f, 30_000L))
    }

    @Test
    fun positionsClampToTheClip() {
        assertEquals(0f, VideoTimelineMath.xFor(-1L, 300f, 30_000L), 0.001f)
        assertEquals(300f, VideoTimelineMath.xFor(99_000L, 300f, 30_000L), 0.001f)
        assertEquals(0L, VideoTimelineMath.msFor(-10f, 300f, 30_000L))
        assertEquals(30_000L, VideoTimelineMath.msFor(999f, 300f, 30_000L))
    }

    @Test
    fun handlesWinWithinTheSlopAndTheNearestWinsWhenBothAreClose() {
        assertEquals(
            VideoTimelineMath.Target.In,
            VideoTimelineMath.targetAt(100f, 100f, 240f, 28f),
        )
        assertEquals(
            VideoTimelineMath.Target.Out,
            VideoTimelineMath.targetAt(240f, 100f, 240f, 28f),
        )
        assertEquals(
            VideoTimelineMath.Target.Out,
            VideoTimelineMath.targetAt(108f, 100f, 110f, 28f),
        )
        assertEquals(
            VideoTimelineMath.Target.Scrub,
            VideoTimelineMath.targetAt(170f, 100f, 240f, 28f),
        )
    }

    @Test
    fun theSuggestedMomentMarkerOnlyWinsInsideItsTouchTarget() {
        assertTrue(VideoTimelineMath.suggestionHit(120f, 120f, 24f))
        assertTrue(VideoTimelineMath.suggestionHit(143f, 120f, 24f))
        assertFalse(VideoTimelineMath.suggestionHit(145f, 120f, 24f))
        assertFalse(VideoTimelineMath.suggestionHit(90f, 120f, 24f))
    }

    @Test
    fun timecodesAreStableAndReadable() {
        assertEquals("0:00", VideoTimelineMath.clock(0L))
        assertEquals("1:02", VideoTimelineMath.clock(62_000L))
        assertEquals("1:02:03", VideoTimelineMath.clock(3_723_000L))
        assertEquals("0:12.4", VideoTimelineMath.precise(12_400L))
    }

    @Test
    fun timecodeParsingAcceptsSecondsAndMinutes() {
        assertEquals(12_400L, VideoTimelineMath.parseTimecode("12.4"))
        assertEquals(83_400L, VideoTimelineMath.parseTimecode("1:23.4"))
        assertEquals(83_000L, VideoTimelineMath.parseTimecode("1:23"))
        assertEquals(12_400L, VideoTimelineMath.parseTimecode("12,4"))
        assertNull(VideoTimelineMath.parseTimecode(""))
        assertNull(VideoTimelineMath.parseTimecode("1:99"))
        assertNull(VideoTimelineMath.parseTimecode("-2"))
        assertNull(VideoTimelineMath.parseTimecode("one"))
    }

    @Test
    fun editableTimecodePreservesASingleNominalFrameStep() {
        val first = 12_400L
        val next = VideoTimelineMath.timecode(first + 33L)
        assertEquals("0:12.433", next)
        assertEquals(first + 33L, VideoTimelineMath.parseTimecode(next))
        assertEquals(
            first + 66L,
            VideoTimelineMath.parseTimecode(VideoTimelineMath.timecode(first + 66L)),
        )
    }

    @Test
    fun longClipTimecodesRoundTripAndInvalidNumbersAreRejected() {
        assertEquals(
            3_723_033L,
            VideoTimelineMath.parseTimecode(VideoTimelineMath.timecode(3_723_033L)),
        )
        assertNull(VideoTimelineMath.parseTimecode("NaN"))
        assertNull(VideoTimelineMath.parseTimecode("Infinity"))
        assertNull(VideoTimelineMath.parseTimecode("1:60:00"))
        assertNull(VideoTimelineMath.parseTimecode("9999999999999999999:00"))
        assertNull(VideoTimelineMath.parseTimecode("1::00"))
    }
}
