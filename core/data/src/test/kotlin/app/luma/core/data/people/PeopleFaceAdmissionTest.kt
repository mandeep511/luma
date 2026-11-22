package app.luma.core.data.people

import app.luma.core.data.ml.FaceAnalysis
import app.luma.core.data.ml.FaceDetection
import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class PeopleFaceAdmissionTest {
    @Test
    fun confidenceAdmissionIsProducerSpecificAndRejectsInvalidScores() {
        assertFalse(PeopleFaceAdmission.canSeed(PRODUCER, .84f))
        assertTrue(PeopleFaceAdmission.canSeed(PRODUCER, .85f))
        assertFalse(PeopleFaceAdmission.canSeed(PRODUCER, null))
        assertFalse(PeopleFaceAdmission.canSeed(PRODUCER, Float.NaN))
        assertFalse(PeopleFaceAdmission.canSeed(PRODUCER, 1.1f))
        assertTrue(PeopleFaceAdmission.canSeed("different-detector", .5f))
    }

    @Test
    fun aCoherentWeakObjectSeriesCannotFoundAnIdentity() {
        val objects = (1L..6L).map { face(it, 90.0, .7f) }
        val valid = (7L..9L).map { face(it, 0.0, .95f) }
        val result = PeopleRegrouper.plan(objects + valid, emptyList()).rows.associateBy { it.id }
        assertTrue(
            (1L..6L).all { result.getValue(it).clusterId == null && result.getValue(it).ambiguous }
        )
        assertEquals(1, (7L..9L).map { result.getValue(it).clusterId }.distinct().size)
        assertNotNull(result.getValue(7).clusterId)
    }

    @Test
    fun weakCandidatesCanAttachWithThreeIndependentStrongPhotos() {
        val host = (1L..3L).map { face(it, 0.0, .95f) }
        val weak = face(4, 50.0, .7f)
        val result = PeopleRegrouper.plan(host + weak, emptyList()).rows
        assertEquals(result[0].clusterId, result[3].clusterId)
        assertFalse(result[3].ambiguous)
    }

    @Test
    fun confirmedWeakEvidenceKeepsItsDecision() {
        val anchor = face(1, 0.0, .7f).copy(assignment = 2, personId = 42)
        val result = PeopleRegrouper.plan(listOf(anchor), emptyList()).rows.single()
        assertEquals(42L, result.personId)
        assertEquals(2, result.assignment)
        assertNotNull(result.clusterId)
    }

    @Test
    fun weakAttachmentsRespectExplicitRejections() {
        val host = (1L..3L).map { face(it, 0.0, .95f).copy(assignment = 2, personId = 42) }
        val weak = face(4, 50.0, .7f)
        val rule = FaceConstraintEntity(1, 4, 42, FaceConstraintEntity.CANNOT_LINK, 1)
        val result = PeopleRegrouper.plan(host + weak, listOf(rule)).rows.last()
        assertNull(result.clusterId)
        assertTrue(result.ambiguous)
    }

    @Test
    fun excludedAndWeakRowsCannotActAsOnlinePrototypes() {
        val proposal =
            FaceAnalysis(
                MediaId(10),
                listOf(
                    FaceDetection(
                        NormBox(.1f, .1f, .3f, .3f),
                        .95f,
                        120,
                        true,
                        true,
                        false,
                        byteArrayOf(127, 0, 0),
                    )
                ),
                listOf(null),
                listOf(false),
                1,
                PRODUCER,
            )
        for (seed in
            listOf(
                face(1, 0.0, .95f).copy(assignment = 5),
                face(1, 0.0, .95f).copy(assignment = 4),
                face(1, 0.0, .7f),
            )) {
            val result = FaceClusterKeys.forAnalysis(proposal, listOf(seed), emptyList())
            assertNotEquals(seed.clusterId, result.clusterKeys.single())
        }
    }

    private fun face(id: Long, angle: Double, confidence: Float): FaceEntity =
        FaceEntity(
            id,
            id,
            .1f,
            .1f,
            .3f,
            .3f,
            confidence,
            120,
            true,
            true,
            false,
            7,
            1,
            1,
            false,
            id,
            byteArrayOf(
                (cos(Math.toRadians(angle)) * 127).toInt().toByte(),
                (sin(Math.toRadians(angle)) * 127).toInt().toByte(),
                0,
            ),
            1,
            PRODUCER,
            1,
        )

    private companion object {
        const val PRODUCER = "faces.yunet-arcface_r50@test"
    }
}
