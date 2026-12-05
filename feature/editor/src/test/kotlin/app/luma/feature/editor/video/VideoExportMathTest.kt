package app.luma.feature.editor.video

import app.luma.core.model.MediaId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoExportMathTest {
    @Test
    fun containerFollowsTheCodecsNotTheFileName() {
        assertEquals(
            VideoContainer.Webm,
            VideoExportMath.containerFor("video/x-vnd.on2.vp9", "audio/opus"),
        )
        assertEquals(
            VideoContainer.Webm,
            VideoExportMath.containerFor("video/x-vnd.on2.vp8", null),
        )
        assertEquals(
            VideoContainer.Mp4,
            VideoExportMath.containerFor("video/avc", "audio/mp4a-latm"),
        )
        assertEquals(
            VideoContainer.Mp4,
            VideoExportMath.containerFor("video/hevc", null),
        )
        assertEquals(
            VideoContainer.Mp4,
            VideoExportMath.containerFor("video/x-vnd.on2.vp9", "audio/mp4a-latm"),
        )
    }

    @Test
    fun displayNameKeepsTheSourceStemAndAddsTrim() {
        assertEquals(
            "VID_2026-trim.mp4",
            VideoExportMath.displayName("VID_2026.mp4", VideoContainer.Mp4),
        )
        assertEquals(
            "Clip-trim.webm",
            VideoExportMath.displayName("", VideoContainer.Webm),
        )
    }

    @Test
    fun estimateNeedsARealBitrate() {
        assertEquals(1_500_000L, VideoExportMath.estimateBytes(12_000_000, 1_000L))
        assertNull(VideoExportMath.estimateBytes(null, 1_000L))
        assertNull(VideoExportMath.estimateBytes(0, 1_000L))
        assertNull(VideoExportMath.estimateBytes(1_000, 0L))
    }

    @Test
    fun relativePathFallsBackToMovies() {
        assertEquals("DCIM/Camera/", VideoExportMath.relativePath("DCIM/Camera"))
        assertEquals("Movies/Gallery/", VideoExportMath.relativePath(null))
        assertEquals("Movies/Gallery/", VideoExportMath.relativePath("  "))
    }

    @Test
    fun progressIsBounded() {
        assertEquals(0f, VideoExportMath.progressFraction(1_000L, 1_000L, 11_000L), 0.001f)
        assertEquals(0.5f, VideoExportMath.progressFraction(6_000L, 1_000L, 11_000L), 0.001f)
        assertEquals(1f, VideoExportMath.progressFraction(99_000L, 1_000L, 11_000L), 0.001f)
    }

    @Test
    fun planReportsTheRealKeyframeShiftAndDuration() {
        val plan =
            VideoTrimPlan(
                sourceId = MediaId(7),
                requestedStartMs = 10_000L,
                requestedEndMs = 20_000L,
                actualStartMs = 9_400L,
                endMs = 20_000L,
                container = VideoContainer.Mp4,
                displayName = "clip-trim.mp4",
                hasAudio = true,
                audioIncluded = false,
                estimatedBytes = 2_000_000L,
                rotationDegrees = 90,
                widthPx = 1920,
                heightPx = 1080,
            )
        assertEquals(600L, plan.keyframeShiftMs)
        assertEquals(10_600L, plan.durationMs)
    }

    @Test
    fun storageShortfallOnlyAppearsWhenTheCopyIsBiggerThanTheFreeSpace() {
        val base =
            VideoTrimPlan(
                sourceId = MediaId(7),
                requestedStartMs = 0L,
                requestedEndMs = 10_000L,
                actualStartMs = 0L,
                endMs = 10_000L,
                container = VideoContainer.Mp4,
                displayName = "clip-trim.mp4",
                hasAudio = true,
                audioIncluded = true,
                estimatedBytes = 200_000_000L,
                rotationDegrees = 0,
                widthPx = 1920,
                heightPx = 1080,
            )
        assertNull(base.storageShortfallBytes)
        assertEquals(50_000_000L, base.copy(availableBytes = 150_000_000L).storageShortfallBytes)
        assertNull(base.copy(availableBytes = 400_000_000L).storageShortfallBytes)
        assertNull(base.copy(estimatedBytes = null, availableBytes = 1L).storageShortfallBytes)
    }

    @Test
    fun theOrientationHintAddsTheEditToTheSourceRotation() {
        assertEquals(0, VideoExportMath.orientationHint(0, 0))
        assertEquals(90, VideoExportMath.orientationHint(0, 90))
        assertEquals(270, VideoExportMath.orientationHint(180, 90))
        assertEquals(0, VideoExportMath.orientationHint(90, 270))
        assertEquals(180, VideoExportMath.orientationHint(270, 270))
        assertEquals(90, VideoExportMath.orientationHint(90, 0))
    }

    @Test
    fun theRunawayCopyCeilingIsThreeTimesTheEstimateWithAFloor() {
        assertEquals(32L * 1024 * 1024, VideoExportMath.maxOutputBytes(21_000L))
        assertEquals(60_000_000L, VideoExportMath.maxOutputBytes(20_000_000L))
        assertEquals(1L shl 30, VideoExportMath.maxOutputBytes(null))
    }
}