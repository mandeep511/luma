package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.model.FaceAssignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleStrongAttachmentsTest {
    @Test
    fun aStrongAmbiguousFaceAttachesToTheSupportedPerson() {
        val rows = hostFaces() + ambiguous(10, 4, 1f, 0f)
        val result = PeopleStrongAttachments.attach(rows, emptyList())
        assertEquals(1, result.attached)
        val row = result.rows.first { it.id == 10L }
        assertEquals(1L, row.personId)
        assertEquals(10L, row.clusterId)
        assertEquals(FaceAssignment.Suggested.ordinal, row.assignment)
        assertFalse(row.ambiguous)
    }

    @Test
    fun anAutomaticClusterHostAttachesByClusterKeyBeforePublication() {
        // Before publication an automatic cluster has no person id; the face joins the cluster and
        // publication maps it to the person. This is the production path for the 10k catalog.
        val host =
            (1L..3L).map { id ->
                face(id, id, 1f, 0f).copy(
                    personId = null,
                    clusterId = 10L,
                    assignment = FaceAssignment.Suggested.ordinal,
                )
            }
        val result = PeopleStrongAttachments.attach(host + ambiguous(10, 4, 1f, 0f), emptyList())
        assertEquals(1, result.attached)
        val row = result.rows.first { it.id == 10L }
        assertNull(row.personId)
        assertEquals(10L, row.clusterId)
        assertEquals(FaceAssignment.Suggested.ordinal, row.assignment)
    }

    @Test
    fun aWeakFaceStaysAmbiguous() {
        val rows = hostFaces() + ambiguous(10, 4, .60f, .80f)
        val result = PeopleStrongAttachments.attach(rows, emptyList())
        assertEquals(0, result.attached)
        assertTrue(result.rows.first { it.id == 10L }.ambiguous)
    }

    @Test
    fun aHostAlreadyOnThePhotoCannotTakeADuplicate() {
        val rows = hostFaces() + ambiguous(10, 1, 1f, 0f)
        val result = PeopleStrongAttachments.attach(rows, emptyList())
        assertEquals(0, result.attached)
        assertTrue(result.rows.first { it.id == 10L }.ambiguous)
    }

    @Test
    fun aCannotLinkDecisionWins() {
        val rows = hostFaces() + ambiguous(10, 4, 1f, 0f)
        val cannot = listOf(FaceConstraintEntity(0, 10, 1, FaceConstraintEntity.CANNOT_LINK, 0))
        val result = PeopleStrongAttachments.attach(rows, cannot)
        assertEquals(0, result.attached)
        assertNull(result.rows.first { it.id == 10L }.personId)
    }

    @Test
    fun twoFacesFromOnePhotoCannotBothJoinTheSameHost() {
        val rows =
            hostFaces() +
                ambiguous(10, 4, 1f, 0f) +
                ambiguous(11, 4, 1f, 0f)
        val result = PeopleStrongAttachments.attach(rows, emptyList())
        assertEquals(1, result.attached)
        assertEquals(1, result.rows.count { it.personId == 1L && it.id in 10L..11L })
    }

    /**
     * The person-level pass: a near-identical anchor may have only one photo at the strict .62
     * support edge while the rest of the identity sits at .55-.62. That is a real miss (a trip or
     * outfit changes the remainder of a large identity), so the opt-in anchor band attaches it.
     */
    @Test
    fun aVeryStrongAnchorWithTwoSoftSupportingPhotosAttaches() {
        val rows = softHostFaces() + ambiguous(10, 4, 1f, 0f)
        val result = PeopleStrongAttachments.attach(rows, emptyList(), anchorConfig())
        assertEquals(1, result.attached)
        val row = result.rows.first { it.id == 10L }
        assertEquals(1L, row.personId)
        assertFalse(row.ambiguous)
    }

    @Test
    fun theAnchorBandStaysOffForTheClusterPass() {
        val rows = softHostFaces() + ambiguous(10, 4, 1f, 0f)
        val result = PeopleStrongAttachments.attach(rows, emptyList())
        assertEquals(0, result.attached)
        assertTrue(result.rows.first { it.id == 10L }.ambiguous)
    }

    @Test
    fun aCloseSecondIdentityBlocksTheAnchorBand() {
        val rival =
            (5L..7L).map { id ->
                face(id, id, .80f, .60f).copy(
                    personId = 2L,
                    clusterId = 11L,
                    assignment = FaceAssignment.Suggested.ordinal,
                )
            }
        val rows = softHostFaces() + rival + ambiguous(10, 4, 1f, 0f)
        val result = PeopleStrongAttachments.attach(rows, emptyList(), anchorConfig())
        assertEquals(0, result.attached)
        assertTrue(result.rows.first { it.id == 10L }.ambiguous)
    }

    @Test
    fun diverseRepresentativesCoverARareModeThePrefilterWouldMiss() {
        val host =
            (
                (1L..8L).map { id -> face(id, id, 1f, 0f) } +
                    (9L..10L).map { id -> face(id, id, 0f, 1f).copy(quality = .5f) }
            ).map {
                it.copy(
                    personId = 1L,
                    clusterId = 10L,
                    assignment = FaceAssignment.Suggested.ordinal,
                )
            }
        val candidate = ambiguous(20, 20, 0f, 1f)
        val fast =
            PeopleStrongAttachments.Config(
                prefilter = .55f,
                shortlist = 8,
                diverseRepresentatives = true,
            )
        assertEquals(1, PeopleStrongAttachments.attach(host + candidate, emptyList(), fast).attached)
        // The old top-quality representatives see only mode A, so the prefilter drops the host.
        val topOnly =
            PeopleStrongAttachments.Config(
                prefilter = .55f,
                shortlist = 8,
                diverseRepresentatives = false,
            )
        assertEquals(0, PeopleStrongAttachments.attach(host + candidate, emptyList(), topOnly).attached)
    }

    private fun anchorConfig() =
        PeopleStrongAttachments.Config(
            anchorEdge = .85f,
            anchorSupportEdge = .55f,
            anchorSupportPhotos = 2,
            anchorMargin = .15f,
        )

    /** One photo at ~.90 and two at ~.57, all the same person. */
    private fun softHostFaces(): List<FaceEntity> =
        listOf(
            face(1, 1, .90f, .436f),
            face(2, 2, .58f, .815f),
            face(3, 3, .56f, .829f),
        ).map {
            it.copy(
                personId = 1L,
                clusterId = 10L,
                assignment = FaceAssignment.Suggested.ordinal,
            )
        }

    private fun hostFaces(): List<FaceEntity> =
        (1L..3L).map { id ->
            face(id, id, 1f, 0f).copy(
                personId = 1L,
                clusterId = 10L,
                assignment = FaceAssignment.Suggested.ordinal,
            )
        }

    private fun ambiguous(id: Long, media: Long, x: Float, y: Float): FaceEntity =
        face(id, media, x, y).copy(
            personId = null,
            clusterId = null,
            assignment = FaceAssignment.None.ordinal,
            ambiguous = true,
        )

    private fun face(id: Long, media: Long, x: Float, y: Float): FaceEntity =
        FaceEntity(
            id = id,
            mediaId = media,
            boxLeft = .1f,
            boxTop = .1f,
            boxRight = .3f,
            boxBottom = .3f,
            quality = .95f,
            sizePx = 120,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = null,
            clusterId = null,
            assignment = FaceAssignment.None.ordinal,
            ambiguous = false,
            sortKey = media,
            embedding = byteArrayOf((x * 127).toInt().toByte(), (y * 127).toInt().toByte(), 0),
            createdAtMillis = 0,
            embeddingProducer = "test.strong",
            embeddingRevision = 0,
        )
}
