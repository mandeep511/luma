package app.luma.feature.viewer.details

import app.luma.core.model.AdjustParam
import app.luma.core.model.AiInfoState
import app.luma.core.model.CameraDetails
import app.luma.core.model.DateDetails
import app.luma.core.model.DetailDateSource
import app.luma.core.model.DetailsAvailability
import app.luma.core.model.EditNode
import app.luma.core.model.EditRecipe
import app.luma.core.model.Face
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.FileDetails
import app.luma.core.model.IndexSpace
import app.luma.core.model.LocationDetails
import app.luma.core.model.MediaDetails as CatalogDetails
import app.luma.core.model.MediaItem
import app.luma.core.model.MissingReason
import app.luma.core.model.NormBox
import app.luma.core.model.Person
import app.luma.core.model.PersonId
import app.luma.core.model.Provenance
import app.luma.core.model.ProvenanceSignal
import app.luma.core.model.ProvenanceTier
import app.luma.core.model.RecipeState
import app.luma.core.model.RecipeStatus
import app.luma.core.model.RecipeVersion
import app.luma.core.model.RecipeVersionId
import app.luma.core.model.SignalKind
import app.luma.core.model.SpaceCoverage
import app.luma.feature.viewer.fake.SampleMedia
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsMapperTest {
    private val ist = ZoneOffset.ofHoursMinutes(5, 30)
    private val now = Instant.parse("2026-10-09T06:00:00Z")
    private val copy = DetailsCopy()
    private val item = SampleMedia.hero

    private fun catalog(
        source: DetailDateSource = DetailDateSource.ExifWithOffset,
        offset: Int? = 19_800,
        location: LocationDetails? =
            LocationDetails(15.5553, 73.7517, null, 12f, "Baga Beach, Goa, India", false, null),
        camera: CameraDetails? =
            CameraDetails(
                make = "Google",
                model = "Pixel 9",
                module = "main camera",
                lens = null,
                focalLengthMm = 6.9f,
                focalLength35mm = 25,
                fNumber = 1.68f,
                exposureSeconds = 0.0008,
                iso = 45,
                exposureBias = 0f,
                flashFired = false,
                whiteBalance = "Auto",
                software = null,
            ),
        cameraMissing: MissingReason? = null,
        availability: DetailsAvailability = DetailsAvailability.Full,
        metadataLoaded: Boolean = true,
    ) =
        CatalogDetails(
            mediaId = item.id,
            revision = 1,
            availability = availability,
            metadataLoaded = metadataLoaded,
            date =
                DateDetails(
                    millis = SampleMedia.HERO_TAKEN_MILLIS,
                    source = source,
                    utcOffsetSeconds = offset,
                    hasTime = true,
                    fieldName = "EXIF DateTimeOriginal",
                    providerLabel = null,
                    originalMillis = null,
                    overriddenAtMillis = null,
                    addedMillis = SampleMedia.HERO_TAKEN_MILLIS + 60_000,
                    modifiedMillis = SampleMedia.HERO_TAKEN_MILLIS + 60_000,
                ),
            file =
                FileDetails(
                    displayName = item.displayName,
                    mimeType = "image/jpeg",
                    formatLabel = "JPEG",
                    sizeBytes = 3_984_211,
                    widthPx = 3072,
                    heightPx = 4096,
                    orientationDegrees = 0,
                    colorSpace = "Display P3",
                    ultraHdr = true,
                    motionPhoto = false,
                    durationMillis = null,
                    relativePath = "DCIM/Camera/",
                    sourceLabel = "Internal storage",
                    truncatedReadableBytes = null,
                ),
            camera = camera,
            cameraMissing = cameraMissing,
            location = location,
            locationMissing = null,
            collections = emptyList(),
            favorite = false,
            recipeState = RecipeState.None,
            screenshotAppLabel = null,
        )

    private fun inputs(
        d: CatalogDetails = catalog(),
        provenance: Provenance? = null,
        consent: FaceGroupingConsent = FaceGroupingConsent.Granted,
        faces: List<Face> = emptyList(),
        people: Map<PersonId, Person> = emptyMap(),
        coverage: SpaceCoverage? = SpaceCoverage(IndexSpace.Faces, 4_200, 8_240),
        recipe: RecipeState = RecipeState.None,
        history: List<RecipeVersion> = emptyList(),
        objects: List<app.luma.core.model.ObjectLabel> = emptyList(),
        ocrText: String? = null,
        item: MediaItem = this.item,
    ) =
        DetailsInputs(
            item = item,
            details = d,
            provenance = provenance,
            consent = consent,
            faces = faces,
            people = people,
            faceCoverage = coverage,
            recipe = recipe,
            history = history,
            collectionNames = listOf("Goa 2026"),
            folder = null,
            removeLocationDefault = true,
            objects = objects,
            ocrText = ocrText,
        )

    private fun map(i: DetailsInputs = inputs()) = storyDetails(i, ist, now)

    @Test
    fun cameraPhotoTellsTheStory() {
        val d = map()
        assertEquals(StoryOrigin.Camera, d.origin)
        assertEquals(DateSourceKind.CameraClock, d.date!!.source)
        assertEquals(LocalTime.of(18, 27), d.date!!.time)
        assertEquals(ist, d.date!!.offset)
        assertEquals("Monday evening on Baga Beach", copy.headline(d))
        assertEquals("Goa, India", d.place!!.region)
        assertEquals(PlaceFeature.Beach, d.place!!.feature)
        assertEquals(12, d.place!!.accuracyMeters)
        assertTrue(d.place!!.removeFromSharedCopies)
        assertEquals(CaptureKind.Camera, d.camera.kind)
        assertEquals("Pixel 9", d.camera.device)
        assertEquals("with Ultra HDR", d.camera.formatDetail)
        assertEquals("Camera, and in 1 collection", copy.storageSummary(d.storage))
    }

    @Test
    fun recordedTimeZoneIsUsedNotTheDevices() {
        // Same instant, recorded offset UTC+2: the photo's own local time is shown.
        val d = map(inputs(catalog(offset = 7_200)))
        assertEquals(LocalTime.of(14, 57), d.date!!.time)
    }

    @Test
    fun unnamedPlaceNeverEntersTheHeadline() {
        val loc = LocationDetails(15.5553, 73.7517, null, null, null, true, false)
        val d = map(inputs(catalog(location = loc)))
        assertFalse(d.place!!.named)
        assertFalse(d.place!!.fromCamera)
        assertFalse(d.place!!.removeFromSharedCopies)
        assertEquals("Monday evening", copy.headline(d))
    }

    @Test
    fun screenshotHasNoCameraAndNoLocationClaim() {
        val d =
            map(
                inputs(
                    catalog(
                        location = null,
                        camera = null,
                        cameraMissing = MissingReason.Screenshot,
                        source = DetailDateSource.FileName,
                        offset = null,
                    )
                )
            )
        assertTrue(d.origin is StoryOrigin.Screenshot)
        assertEquals(CaptureKind.Screenshot, d.camera.kind)
        assertEquals(NoLocationReason.Screenshot, d.noLocation)
        assertEquals(DateSourceKind.FileName, d.date!!.source)
    }

    @Test
    fun groupingOffHidesFaces() {
        val face =
            Face(
                FaceId(7),
                item.id,
                NormBox(0.4f, 0.2f, 0.6f, 0.4f),
                null,
                null,
                null,
                FaceAssignment.Suggested,
            )
        val d = map(inputs(consent = FaceGroupingConsent.Declined, faces = listOf(face)))
        assertEquals(PeopleFacts.GroupingOff, d.people)
    }

    @Test
    fun facesBecomePeopleWithCorrectionIds() {
        val asha = Person(PersonId(1), "Asha", null, null, false, 412, false, false, 0)
        val faces =
            listOf(
                Face(
                    FaceId(7),
                    item.id,
                    NormBox(0.4f, 0.2f, 0.6f, 0.4f),
                    null,
                    PersonId(1),
                    null,
                    FaceAssignment.Confirmed,
                ),
                Face(
                    FaceId(8),
                    item.id,
                    NormBox(0.1f, 0.2f, 0.2f, 0.3f),
                    null,
                    null,
                    null,
                    FaceAssignment.None,
                ),
                Face(
                    FaceId(9),
                    item.id,
                    NormBox(0.7f, 0.2f, 0.8f, 0.3f),
                    null,
                    null,
                    null,
                    FaceAssignment.NotAFace,
                ),
            )
        val d = map(inputs(faces = faces, people = mapOf(PersonId(1) to asha)))
        val people = (d.people as PeopleFacts.Found).people
        assertEquals(2, people.size)
        assertEquals(PersonKind.Named, people[0].kind)
        assertEquals(7L, people[0].faceId)
        assertEquals(1L, people[0].personId)
        assertEquals(412, people[0].photoCount)
        assertEquals(PersonKind.Unnamed, people[1].kind)
        assertEquals("With Asha and one person you haven't named", copy.secondLine(d)!!.text)
    }

    @Test
    fun noFacesWhileIndexingIsNotIndexedNotNone() {
        assertEquals(PeopleFacts.NotIndexed(4_200, 8_240), map().people)
        val done = map(inputs(coverage = SpaceCoverage(IndexSpace.Faces, 10, 10)))
        assertEquals(PeopleFacts.NoneFound, done.people)
    }

    @Test
    fun videoWithoutIndexedFramesHasNoPeopleSection() {
        // The People pass reads stills; a video is not "not indexed yet".
        val video = map(inputs(item = SampleMedia.video(3)))
        assertEquals(PeopleFacts.NotApplicable, video.people)
        assertNull(copy.peoplePanel(video.people))
    }

    @Test
    fun uncheckedProvenanceNeverClaimsNone() {
        val d = map(inputs(provenance = Provenance.unchecked(item.id)))
        assertFalse(d.ai.checked)
        assertEquals("Not checked yet", copy.aiRow(d.ai).title)
    }

    @Test
    fun taggedProvenanceCarriesTheField() {
        val p =
            Provenance(
                mediaId = item.id,
                state = AiInfoState.AI_TAGGED,
                signals =
                    listOf(
                        ProvenanceSignal(
                            SignalKind.IptcDigitalSourceType,
                            ProvenanceTier.Tagged,
                            "DigitalSourceType",
                            "trainedAlgorithmicMedia",
                            null,
                            true,
                            null,
                        )
                    ),
                checkedAtMillis = now.toEpochMilli(),
                readerVersion = "1.2",
                trustListVersion = "Sep 2026",
                generated = null,
                userCheck = null,
                inheritedFromOriginal = null,
            )
        val ai = map(inputs(provenance = p)).ai
        assertEquals(AiState.AI_TAGGED, ai.state)
        assertEquals("DigitalSourceType", ai.field)
        assertEquals("trainedAlgorithmicMedia", ai.value)
        assertEquals(EvidenceTier.Tagged, copy.aiRowBadge(ai))
    }

    @Test
    fun editsShowStepsAndRevertState() {
        val recipe =
            EditRecipe(
                sourceFingerprint = "fp",
                nodes =
                    listOf(
                        EditNode.Straighten(-1.2f),
                        EditNode.Adjust(AdjustParam.Warmth, 0.08f),
                    ),
            )
        val version = RecipeVersion(RecipeVersionId(1), item.id, recipe, now.toEpochMilli(), true)
        val active =
            map(
                inputs(
                    recipe = RecipeState(RecipeStatus.Active, 2, now.toEpochMilli()),
                    history = listOf(version),
                )
            )
        assertEquals(listOf("Straighten −1.2°", "Warmth +8"), active.edits.steps.map { it.label })
        assertFalse(active.edits.reverted)
        val reverted =
            map(
                inputs(
                    recipe = RecipeState(RecipeStatus.Reverted, 2, now.toEpochMilli()),
                    history = listOf(version.copy(active = false)),
                )
            )
        assertTrue(reverted.edits.reverted)
        assertEquals("Showing the original. Edits kept.", copy.editsSummary(reverted.edits))
        val changed =
            map(
                inputs(
                    recipe = RecipeState(RecipeStatus.SourceChanged, 2, null),
                    history = listOf(version),
                )
            )
        assertEquals(
            "The file changed outside Gallery. Edits are paused.",
            copy.editsSummary(changed.edits),
        )
    }

    @Test
    fun offlineSourceShowsTheBanner() {
        val d = map(inputs(catalog(availability = DetailsAvailability.CachedOffline)))
        assertTrue(d.banner is DetailsBanner.SourceNotConnected)
        assertFalse(d.storage.connected)
    }

    @Test
    fun unknownDateHasNoDate() {
        assertNull(map(inputs(catalog(source = DetailDateSource.Unknown))).date)
    }

    @Test
    fun stepLabels() {
        assertEquals("Rotate 90°", stepLabel(EditNode.Rotate(1)))
        assertNull(stepLabel(EditNode.Rotate(0)))
        // Typographic minus (U+2212), matching the sheet's signed values.
        assertEquals("Exposure −25", stepLabel(EditNode.Adjust(AdjustParam.Exposure, -0.25f)))
        assertEquals("Crop", stepLabel(EditNode.Crop(app.luma.core.model.NormRect.Full)))
    }

    @Test
    fun committedObjectsAndTextFillTheSheet() {
        val d =
            map(
                inputs(
                    objects =
                        listOf(
                            app.luma.core.model.ObjectLabel("dog", 16, 2, 0.91f),
                            app.luma.core.model.ObjectLabel("traffic light", 9, 1, 0.7f),
                        ),
                    ocrText = "Invoice\nCard 4111 1111 1111 1111\nThanks",
                )
            )

        assertEquals(listOf("Dog", "Traffic light"), d.things)
        assertEquals("Invoice\nCard 4111 1111 1111 1111\nThanks", d.text!!.text)
        assertEquals(SensitiveKind.CardNumber, d.text!!.sensitive)
        assertEquals(listOf("4111 1111 1111 1111"), d.text!!.marks)
    }

    @Test
    fun noCommittedAnalysisLeavesThingsAndTextEmpty() {
        val d = map()
        assertTrue(d.things.isEmpty())
        assertNull(d.text)
    }
}
