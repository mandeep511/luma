package app.luma.feature.viewer.details

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsCopyTest {
    private val copy = DetailsCopy()
    private val sat = LocalDate.of(2026, 8, 24)
    private val today = LocalDate.of(2026, 10, 9)

    private fun taken(time: LocalTime?, offset: ZoneOffset? = ZoneOffset.ofHoursMinutes(5, 30)) =
        DetailsDate(DateSourceKind.CameraClock, sat, time, offset, zoneName = "India time")

    private fun place(feature: PlaceFeature, name: String = "Baga Beach") =
        PlaceFacts(name, "Goa, India", feature, 15.5553, 73.7517, 12)

    // ---------- headline ----------

    @Test
    fun heroHeadlineMatchesSpec() {
        assertEquals("Monday evening on Baga Beach", copy.headline(DetailsSamples.hero))
    }

    @Test
    fun heroDateIsLocalCameraTime() {
        val d = DetailsSamples.hero.date!!
        assertEquals(LocalDate.of(2026, 8, 24), d.date)
        assertEquals(LocalTime.of(18, 27), d.time)
    }

    @Test
    fun partOfDayBoundaries() {
        assertEquals("night", copy.partOfDay(LocalTime.of(4, 59)))
        assertEquals("morning", copy.partOfDay(LocalTime.of(5, 0)))
        assertEquals("morning", copy.partOfDay(LocalTime.of(11, 59)))
        assertEquals("afternoon", copy.partOfDay(LocalTime.of(12, 0)))
        assertEquals("afternoon", copy.partOfDay(LocalTime.of(16, 59)))
        assertEquals("evening", copy.partOfDay(LocalTime.of(17, 0)))
        assertEquals("evening", copy.partOfDay(LocalTime.of(20, 59)))
        assertEquals("night", copy.partOfDay(LocalTime.of(21, 0)))
    }

    @Test
    fun onForBeachesInForCities() {
        val sat = LocalDate.of(2026, 8, 22)
        val d = DetailsDate(DateSourceKind.CameraClock, sat, LocalTime.of(18, 27))
        assertEquals(
            "Saturday evening on Baga Beach",
            copy.headline(StoryOrigin.Camera, d, place(PlaceFeature.Beach)),
        )
        assertEquals(
            "Saturday evening in Bengaluru",
            copy.headline(StoryOrigin.Camera, d, place(PlaceFeature.City, "Bengaluru")),
        )
        assertEquals("Saturday evening", copy.headline(StoryOrigin.Camera, d, null))
    }

    @Test
    fun dateOnlyHeadlineHasNoPartOfDay() {
        val d = DetailsDate(DateSourceKind.FileName, LocalDate.of(2026, 8, 22), null)
        assertEquals(
            "Saturday, 22 Aug 2026",
            copy.headline(StoryOrigin.Camera, d, place(PlaceFeature.Beach)),
        )
    }

    @Test
    fun specialOrigins() {
        assertEquals("Screenshot from IndiGo", copy.headline(DetailsSamples.screenshot))
        assertEquals("Screenshot", copy.headline(StoryOrigin.Screenshot(null), null, null))
        assertEquals("Saved from WhatsApp", copy.headline(DetailsSamples.whatsapp))
        assertEquals("Saved to Downloads", copy.headline(DetailsSamples.aiVerified))
        assertEquals("Beach evening, studio preview", copy.headline(DetailsSamples.generated))
    }

    @Test
    fun addedDateIsNeverCalledTaken() {
        val d = DetailsDate(DateSourceKind.Added, sat, LocalTime.of(14, 0))
        assertEquals("Added on Monday afternoon", copy.headline(StoryOrigin.Camera, d, null))
        assertEquals(DateTag.Added, copy.tag(d))
        assertFalse(copy.tag(d).trusted)
    }

    // ---------- second line ----------

    @Test
    fun secondLinePeople() {
        fun n(id: String) =
            DetailsPerson(id, id.replaceFirstChar { it.uppercase() }, PersonKind.Named)
        val u = DetailsPerson("u", null, PersonKind.Unnamed)
        assertEquals("With Asha", copy.withPeople(listOf(n("asha"))).text)
        assertEquals("With Asha and Kabir", copy.withPeople(listOf(n("asha"), n("kabir"))).text)
        assertEquals(
            "With Asha and one person you haven't named",
            copy.withPeople(listOf(n("asha"), u)).text,
        )
        assertEquals(
            "With Asha and 3 others",
            copy.withPeople(listOf(n("asha"), n("kabir"), u, u)).text,
        )
    }

    @Test
    fun secondLineLinksNamedPeople() {
        val line = copy.secondLine(DetailsSamples.hero)!!
        assertEquals("With Asha and one person you haven't named", line.text)
        val link = line.links.single()
        assertEquals("Asha", line.text.substring(link.start, link.end))
        assertEquals("asha", link.target)
    }

    @Test
    fun secondLineFallbacks() {
        assertEquals("Arrived on Thursday night", copy.secondLine(DetailsSamples.whatsapp)!!.text)
        assertEquals("Added on Monday afternoon", copy.secondLine(DetailsSamples.aiVerified)!!.text)
        assertEquals(
            "Contains text you can copy or search",
            copy.secondLine(DetailsSamples.screenshot)!!.text,
        )
        val generated = copy.secondLine(DetailsSamples.generated)!!
        assertEquals("Made from 3 of your wardrobe items. View source items", generated.text)
        assertEquals("View source items", generated.text.substring(generated.links[0].start))
    }

    // ---------- when ----------

    @Test
    fun dateLineNeverShowsSecondsOrMidnight() {
        assertEquals("6:27 pm, Mon 24 Aug 2026", copy.dateLine(taken(LocalTime.of(18, 27, 34))))
        assertEquals("Mon 24 Aug 2026", copy.dateLine(taken(null)))
        assertFalse(copy.dateLine(taken(null)).contains("12:00"))
        assertEquals("12:05 am, Mon 24 Aug 2026", copy.dateLine(taken(LocalTime.of(0, 5))))
        assertEquals("12:30 pm, Mon 24 Aug 2026", copy.dateLine(taken(LocalTime.of(12, 30))))
    }

    @Test
    fun captionsPerSource() {
        assertEquals(
            "From the camera's clock, India time (UTC+5:30)",
            copy.dateCaption(taken(LocalTime.NOON)),
        )
        // Unknown offset: no zone at all, never the device's.
        assertEquals(
            "From the camera's clock. Time zone not recorded.",
            copy.dateCaption(taken(LocalTime.NOON, offset = null)),
        )
        assertEquals(
            "PNG files carry no capture date. Gallery read it from the file name.",
            copy.dateCaption(DetailsSamples.screenshot.date!!),
        )
        assertEquals(
            "PNG files carry no capture date. Gallery read it from the file name. Time unknown.",
            copy.dateCaption(DetailsDate(DateSourceKind.FileName, sat, null, formatName = "PNG")),
        )
        assertEquals(
            "Reported by Drive. Gallery will check it against the file.",
            copy.dateCaption(
                DetailsDate(DateSourceKind.Provider, sat, LocalTime.NOON, provider = "Drive")
            ),
        )
        assertEquals(
            "When it arrived on this phone, not when it was taken.",
            copy.dateCaption(DetailsSamples.whatsapp.date!!),
        )
        assertEquals(
            "Recorded by Gallery when the preview was saved",
            copy.dateCaption(DetailsSamples.generated.date!!),
        )
        assertEquals(
            "From the file's metadata",
            copy.dateCaption(DetailsDate(DateSourceKind.FileMetadata, sat, null)),
        )
        assertEquals(
            "From signed Content Credentials",
            copy.dateCaption(DetailsDate(DateSourceKind.ContentCredentials, sat, null)),
        )
        assertEquals(
            "You set this on 1 Oct 2026. Original: none.",
            copy.dateCaption(
                DetailsDate(
                    DateSourceKind.UserOverride,
                    sat,
                    null,
                    setOn = LocalDate.of(2026, 10, 1),
                )
            ),
        )
    }

    @Test
    fun tagsAndTrust() {
        assertEquals("Taken", copy.tagLabel(taken(LocalTime.NOON)))
        assertTrue(copy.tag(taken(LocalTime.NOON)).trusted)
        assertEquals("From file name", copy.tagLabel(DetailsSamples.screenshot.date!!))
        assertFalse(copy.tag(DetailsSamples.screenshot.date!!).trusted)
        assertEquals("Created", copy.tagLabel(DetailsSamples.generated.date!!))
        assertEquals(
            "Reported by Drive",
            copy.tagLabel(DetailsDate(DateSourceKind.Provider, sat, null, provider = "Drive")),
        )
        assertEquals("Date source: taken by camera", copy.tagDescription(taken(LocalTime.NOON)))
    }

    @Test
    fun flagNotes() {
        assertEquals(
            "This file has no capture date. Messaging apps usually remove it when sending.",
            copy.dateNote(DetailsSamples.whatsapp.date!!, DetailsSamples.whatsapp.origin, today),
        )
        assertNull(copy.dateNote(taken(LocalTime.NOON), StoryOrigin.Camera, today))
        val future =
            DetailsDate(DateSourceKind.CameraClock, LocalDate.of(2031, 1, 1), LocalTime.NOON)
        assertEquals(
            "This date looks wrong: the camera's clock may not have been set.",
            copy.dateNote(future, StoryOrigin.Camera, today),
        )
    }

    @Test
    fun utcOffsets() {
        assertEquals("UTC", copy.utc(ZoneOffset.UTC))
        assertEquals("UTC+5:30", copy.utc(ZoneOffset.ofHoursMinutes(5, 30)))
        assertEquals("UTC−4", copy.utc(ZoneOffset.ofHours(-4)))
    }

    // ---------- camera spec ----------

    @Test
    fun heroSpecThreeLines() {
        val s = copy.spec(DetailsSamples.hero.camera)
        assertEquals("Pixel 9", s.device)
        assertEquals("Pixel 9, main camera", s.first)
        assertEquals("25 mm equiv., ƒ/1.68, 1/1250 s, ISO 45", s.second)
        assertEquals("12.6 MP, 3.8 MB, JPEG with Ultra HDR", s.third)
    }

    @Test
    fun specOmitsUnknownTerms() {
        val c = DetailsSamples.hero.camera.copy(focal35mm = null, iso = null, aperture = 2.0)
        assertEquals("ƒ/2, 1/1250 s", copy.exposure(c))
        assertNull(copy.exposure(c.copy(aperture = null, exposureSeconds = null)))
        assertEquals("2 s", copy.shutter(2.0))
        assertEquals("1/60 s", copy.shutter(1.0 / 60))
    }

    @Test
    fun degradedSpecs() {
        val w = copy.spec(DetailsSamples.whatsapp.camera)
        assertNull(w.device)
        assertEquals("No camera information. WhatsApp removes it when sending.", w.first)
        assertEquals("1,600 × 1,200, JPEG, 214 KB", w.second)
        val s = copy.spec(DetailsSamples.screenshot.camera)
        assertEquals("Screenshot on this phone", s.first)
        assertEquals("1,080 × 2,424, PNG, 612 KB", s.second)
        val g = copy.spec(DetailsSamples.generated.camera)
        assertEquals("Flat-lay preview, OpenRouter with Gemini 3 Pro Image", g.first)
        assertEquals(
            "Camera details load with the original.",
            copy
                .spec(
                    DetailsSamples.whatsapp.camera.copy(missing = CameraMissing.LoadsWithOriginal)
                )
                .first,
        )
    }

    // ---------- place, missing, rows ----------

    @Test
    fun coordinatesCaption() {
        assertEquals(
            "15.5553° N, 73.7517° E. Within 12 m, GPS from the camera. The map is drawn on your phone; nothing is looked up online.",
            copy.coordinates(DetailsSamples.hero.place!!),
        )
        val south =
            place(PlaceFeature.City)
                .copy(latitude = -33.8688, longitude = -151.2093, accuracyMeters = null)
        assertTrue(
            copy.coordinates(south).startsWith("33.8688° S, 151.2093° W. Accuracy not recorded")
        )
    }

    @Test
    fun missingLine() {
        assertEquals(
            "No location. WhatsApp removes it when sending.",
            copy.missingLine(DetailsSamples.whatsapp),
        )
        assertEquals(
            "No location. Screenshots don't record one.",
            copy.missingLine(DetailsSamples.screenshot),
        )
        assertNull(copy.missingLine(DetailsSamples.hero))
        assertNull(copy.missingLine(DetailsSamples.generated))
    }

    @Test
    fun peoplePanelSaysScannedNotUnderstood() {
        // The People panel reports the face scan; "understood" belongs to the visual index only.
        val indexing = copy.peoplePanel(PeopleFacts.NotIndexed(4_200, 8_240))!!
        assertTrue(indexing.contains("scanned for people"))
        assertFalse(indexing.contains("understood"))
        val remote = copy.peoplePanel(PeopleFacts.AwaitingOriginal)!!
        assertFalse(remote.contains("understood"))
        // A video without indexed frames has no panel at all.
        assertNull(copy.peoplePanel(PeopleFacts.NotApplicable))
    }

    @Test
    fun rowSummaries() {
        assertEquals(
            "4 shots from the same minute. 1 exact copy in Downloads",
            copy.similarSummary(DetailsSamples.hero.similar!!),
        )
        assertNull(copy.similarSummary(SimilarFacts(0, 0)))
        assertEquals(
            "Camera, and in 2 collections",
            copy.storageSummary(DetailsSamples.hero.storage),
        )
        assertEquals(
            "Edited in Gallery on 25 Aug, 3 changes",
            copy.editsSummary(DetailsSamples.hero.edits),
        )
        assertEquals("Not edited", copy.editsSummary(EditFacts.None))
        assertEquals(
            "Showing the original. Edits kept.",
            copy.editsSummary(DetailsSamples.hero.edits.copy(reverted = true)),
        )
    }

    // ---------- AI ----------

    @Test
    fun aiLineOnlyForPositiveProvenance() {
        val base = DetailsSamples.hero.ai
        for (s in AiState.entries) {
            val line = copy.aiLine(base.copy(state = s))
            assertEquals(s.name, s.inHeader, line != null)
        }
        assertNull(copy.aiLine(base.copy(state = AiState.NO_SIGNALS)))
        assertNull(copy.aiLine(base.copy(state = AiState.CAMERA_CREDENTIALED)))
        assertNull(copy.aiLine(base.copy(state = AiState.SIGNED_UNTRUSTED)))
    }

    @Test
    fun aiRowsForEveryState() {
        val base = DetailsSamples.hero.ai
        val titles =
            mapOf(
                AiState.AI_VERIFIED to "Made with AI",
                AiState.AI_EDITED to "Edited with AI",
                AiState.AI_LUMA to "Generated in Gallery",
                AiState.AI_WATERMARK_USER to "SynthID watermark found",
                AiState.AI_TAGGED to "Labelled as AI-generated",
                AiState.CAMERA_CREDENTIALED to "Captured by Pixel 10 Pro",
                AiState.SIGNED_UNTRUSTED to "Has Content Credentials",
                AiState.NO_SIGNALS to "No AI information found",
            )
        for ((state, title) in titles) {
            val row =
                copy.aiRow(
                    base.copy(state = state, device = "Pixel 10 Pro", issuer = "X", tool = "Y")
                )
            assertEquals(title, row.title)
            assertEquals(2, row.evidence.size)
            assertEquals(state.offersCheck, row.offersCheck)
            // Banned verdict copy (§6).
            val all = row.title + row.body + row.evidence.joinToString { it.label + it.value }
            for (banned in listOf("Not AI", "Real photo", "Authentic", "Safe", "%")) assertFalse(
                "$state contains $banned",
                all.contains(banned),
            )
        }
    }

    @Test
    fun aiSamples() {
        val verified = copy.aiLine(DetailsSamples.aiVerified.ai)!!
        assertEquals("Made with AI", verified.title)
        assertEquals("Content Credentials from OpenAI, signature valid", verified.subtitle)
        assertEquals(
            "Tool: ChatGPT. Signed 5 Oct 2026, 2:10 pm.",
            copy.aiRow(DetailsSamples.aiVerified.ai).body,
        )
        val tagged = copy.aiRow(DetailsSamples.aiTagged.ai)
        assertEquals(EvidenceTier.Tagged, tagged.evidence[0].tier)
        assertTrue(tagged.body.startsWith("DigitalSourceType says trainedAlgorithmicMedia."))
        assertEquals(
            "OpenRouter, Gemini 3 Pro Image, 6 Oct 2026",
            copy.aiLine(DetailsSamples.generated.ai)!!.subtitle,
        )
        assertEquals(
            "Checked on this phone on 9 Oct 2026 (reader 1.2, trust list Sep 2026).",
            copy.aiRow(DetailsSamples.hero.ai).checkedLine,
        )
    }

    @Test
    fun banners() {
        val b = copy.banner(DetailsBanner.SourceNotConnected(2))
        assertEquals("SD card not connected", b.title)
        assertTrue(b.body.contains("2 days ago"))
        assertEquals(
            persistentListOf("Download original"),
            copy.banner(DetailsBanner.RemoteOnly("Drive", 4_404_019)).actions,
        )
        assertTrue(
            copy
                .banner(DetailsBanner.Corrupt(1_153_434, 3_774_873))
                .body
                .startsWith("The file ends early: 1.1 MB of the 3.6 MB")
        )
    }

    @Test
    fun fileSizes() {
        assertEquals("3.8 MB", copy.fileSize(3_984_211))
        assertEquals("214 KB", copy.fileSize(219_140))
        assertEquals("512 bytes", copy.fileSize(512))
    }
}
