package app.luma.feature.viewer.details

import app.luma.core.model.DateSource
import app.luma.feature.viewer.fake.SampleMedia
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogDetailsTest {
    private val ist = ZoneOffset.ofHoursMinutes(5, 30)
    private val today = LocalDate.of(2026, 10, 9)
    private val copy = DetailsCopy()

    @Test
    fun takenPhotoUsesWallClockWithoutZone() {
        val d = catalogDetails(SampleMedia.hero, ist, today)
        assertEquals(LocalTime.of(18, 27), d.date!!.time)
        assertNull(d.date!!.offset)
        assertEquals("From the camera's clock. Time zone not recorded.", copy.dateCaption(d.date!!))
        assertEquals("Monday evening", copy.headline(d))
        assertNull(d.place)
        assertEquals(PeopleFacts.Pending, d.people)
        assertFalse(d.ai.checked)
        assertNull(copy.aiLine(d.ai))
        assertEquals("Not checked yet", copy.aiRow(d.ai).title)
        assertEquals(
            "Camera details appear once Gallery reads the file.",
            copy.spec(d.camera).first,
        )
        assertEquals("Camera", d.storage.folder)
    }

    @Test
    fun addedDateStaysAdded() {
        val d = catalogDetails(DetailsSamples.whatsappItem, ist, today)
        assertEquals(DateSourceKind.Added, d.date!!.source)
        assertEquals("Saved from WhatsApp", copy.headline(d))
        assertEquals(
            "No camera information. WhatsApp removes it when sending.",
            copy.spec(d.camera).first,
        )
    }

    @Test
    fun screenshotOrigin() {
        val d = catalogDetails(DetailsSamples.screenshotItem, ist, today)
        assertEquals(StoryOrigin.Screenshot("IndiGo"), d.origin)
        assertEquals(FileFormat.Png, d.camera.format)
        assertEquals(NoLocationReason.Screenshot, d.noLocation)
    }

    @Test
    fun videoHasNoPeopleSectionBeforeDetailsLoad() {
        val d = catalogDetails(SampleMedia.video(3), ist, today)
        assertEquals(PeopleFacts.NotApplicable, d.people)
        assertNull(copy.peoplePanel(d.people))
    }

    @Test
    fun unknownDateHasNoDate() {
        val item = SampleMedia.hero.copy(dateSource = DateSource.Unknown)
        assertNull(catalogDetails(item, ist, today).date)
        val modified = SampleMedia.hero.copy(dateSource = DateSource.Modified)
        val d = catalogDetails(modified, ist, today).date!!
        assertEquals(DateTag.Modified, copy.tag(d))
        assertTrue(
            copy
                .dateNote(d, StoryOrigin.Camera, today)!!
                .startsWith("This file has no capture date")
        )
    }
}
