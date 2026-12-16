package app.luma.feature.editor.video

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoMotionTest {
    private val keys = listOf(MotionKey(100), MotionKey(1100, 3f, 1f, -1f))

    @Test
    fun motionHoldsAtBothEndsAndEasesBetweenSourceTimes() {
        assertEquals(MotionKey(0), keyAt(keys, 0))
        assertEquals(MotionKey(350, 1.3125f, .15625f, -.15625f), keyAt(keys, 350))
        assertEquals(MotionKey(600, 2f, .5f, -.5f), keyAt(keys, 600))
        assertEquals(keys.last().copy(sourceMs = 1400), keyAt(keys, 1400))
    }

    @Test
    fun draftRoundTripKeepsRenderAndPreviewInSync() {
        val edit = VideoTreatment(motion = keys)
        val restored = Json.decodeFromString<VideoTreatment>(Json.encodeToString(edit))
        assertTrue(restored.requiresRender)
        assertTrue(restored.samePicture(edit))
        assertFalse(restored.samePicture(VideoTreatment()))
        assertFalse(Json.decodeFromString<VideoTreatment>("{}").requiresRender)
    }

    @Test
    fun malformedTracksCannotReachRenderer() {
        assertFalse(validMotion(keys.reversed()))
        assertFalse(validMotion(keys + keys.last()))
        assertFalse(validMotion(listOf(MotionKey(0, Float.NaN))))
        assertFalse(validMotion(listOf(MotionKey(0, 1f, 1.01f))))
        assertFalse(validMotion(List(MaxMotionKeys + 1) { MotionKey(it.toLong()) }))
    }
}
