package app.luma.feature.editor.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCaptionTest {
    private val first = VideoCaption("One", 100, 500)
    private val second = VideoCaption("Two", 500, 700, TitlePosition.Top, fade = true)

    @Test
    fun sourceTimeIsPreservedAcrossCutsSpeedAndReverseSeeks() {
        val track = listOf(first, second)
        assertEquals(second, track.captionAt(captionSourceMs(200000, 100, 2f)))
        assertEquals(first, track.captionAt(captionSourceMs(200000, 100, .5f)))
        assertNull(track.captionAt(99))
        assertNull(track.captionAt(700))
        assertNull(listOf(first, second.copy(startMs = 600)).captionAt(550))
        assertEquals(0f, second.opacity(500))
        assertEquals(.5f, second.opacity(550))
        assertEquals(1f, second.opacity(600))
        assertEquals(.5f, second.opacity(650))
        assertEquals(1f, first.opacity(100))
    }

    @Test
    fun captionsPersistInDraftAndForcePictureRender() {
        val base = VideoTreatment()
        val treatment = base.copy(captions = listOf(first, second))
        assertTrue(treatment.requiresRender)
        assertFalse(base.samePicture(treatment))
        val draft =
            VideoEditDraft(
                fingerprint = "clip",
                startMs = 100,
                endMs = 610,
                muted = true,
                treatment = treatment,
            )
        assertEquals(draft, VideoDraftCodec.decode(VideoDraftCodec.encode(draft)))
        assertThrows(IllegalArgumentException::class.java) {
            base.copy(captions = listOf(second, first))
        }
    }

    @Test
    fun importsBomMultilinePlainTextAndClipsToSource() {
        val source =
            "\uFEFF1\r\n00:00:00,100 --> 00:00:00,500\r\n<i>One</i>\r\n\r\n" +
                "2\r\n00:00:00.500 --> 00:00:01.000\r\nTwo\r\nlines"
        assertEquals(
            listOf(first, VideoCaption("Two\nlines", 500, 750)),
            readSubtitles(source.byteInputStream(), 750),
        )
    }

    @Test
    fun rejectsBrokenOrOverlappingFileInsteadOfPartiallyReplacingTrack() {
        val prefix = "1\n00:00:00,100 --> 00:00:00,500\nOne\n\n"
        for (tail in listOf("2", "2\n00:00:00,499 --> 00:00:00,800\nTwo", "junk")) {
            assertThrows(IllegalArgumentException::class.java) {
                readSubtitles((prefix + tail).byteInputStream(), 1000)
            }
        }
    }
}
