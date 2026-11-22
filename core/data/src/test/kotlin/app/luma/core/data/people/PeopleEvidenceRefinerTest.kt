package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class PeopleEvidenceRefinerTest {
    @Test
    fun aWeakMixedProposalIsRebuiltWithoutItsOldPersonId() {
        val faces = (1L..5L).map { face(it, 0.0) } + (6L..10L).map { face(it, 100.0) }
        val result = PeopleEvidenceRefiner.refine(faces, emptyList())
        assertEquals(1, result.dismantled)
        assertEquals(2, result.rows.map { it.clusterId }.distinct().size)
        assertNotEquals(result.rows[0].clusterId, result.rows[5].clusterId)
        assertTrue(result.rows.all { !it.ambiguous && it.personId == null })
        val reverse = PeopleEvidenceRefiner.refine(faces.reversed(), emptyList())
        assertEquals(
            result.rows.associate { it.id to it.clusterId },
            reverse.rows.associate { it.id to it.clusterId },
        )
    }

    @Test
    fun anExplicitSamePersonDecisionSurvivesDifferentAppearanceCores() {
        val faces = (1L..5L).map { face(it, 0.0) } + (6L..10L).map { face(it, 100.0) }
        val rules =
            listOf(FaceConstraintEntity(1, 1, 42, 0, 1), FaceConstraintEntity(2, 6, 42, 0, 1))
        val result = PeopleEvidenceRefiner.refine(faces, rules)
        assertEquals(1, result.rows.map { it.clusterId }.distinct().size)
        assertTrue(result.rows.all { it.personId == 42L })
    }

    @Test
    fun tentativeAttachmentsNeverSupplySupportForTheNextFace() {
        val host = (1L..3L).map { face(it, 0.0).copy(clusterId = 1) }
        val angles = listOf(30.0, 30.0, 60.0, 150.0, 210.0, 270.0)
        val uncertain = angles.mapIndexed { i, angle -> face(i + 4L, angle).copy(clusterId = 2) }
        val result =
            PeopleEvidenceRefiner.refine(
                host + uncertain,
                emptyList(),
                PeopleEvidenceRefiner.Config(coreEdge = .99f),
            )
        assertFalse(result.rows.first { it.id == 4L }.ambiguous)
        assertFalse(result.rows.first { it.id == 5L }.ambiguous)
        assertTrue(result.rows.first { it.id == 6L }.ambiguous)
    }

    @Test
    fun aBudgetStopKeepsUnprovenFacesInReview() {
        val faces = (1L..5L).map { face(it, 0.0) } + (6L..10L).map { face(it, 100.0) }
        val result =
            PeopleEvidenceRefiner.refine(
                faces,
                emptyList(),
                PeopleEvidenceRefiner.Config(maxComparisons = 0),
            )
        assertTrue(result.capped)
        assertEquals(0, result.comparisons)
        assertTrue(result.rows.all { it.ambiguous && it.clusterId == null && it.personId == null })
    }

    @Test
    fun aRejectedIdentityCannotReenterThroughTheSupportPass() {
        val host = (1L..3L).map { face(it, 0.0).copy(clusterId = 1, assignment = 2, personId = 42) }
        val weak =
            listOf(30.0, 30.0, 60.0, 150.0, 210.0, 270.0).mapIndexed { i, a ->
                face(i + 4L, a).copy(clusterId = 2)
            }
        val rules = listOf(FaceConstraintEntity(1, 4, 42, 1, 1))
        val result =
            PeopleEvidenceRefiner.refine(
                host + weak,
                rules,
                PeopleEvidenceRefiner.Config(coreEdge = .99f),
            )
        assertTrue(result.rows.first { it.id == 4L }.ambiguous)
    }

    private fun face(id: Long, degrees: Double) =
        FaceEntity(
            id,
            id,
            .1f,
            .1f,
            .3f,
            .3f,
            .95f,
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
                (cos(Math.toRadians(degrees)) * 127).toInt().toByte(),
                (sin(Math.toRadians(degrees)) * 127).toInt().toByte(),
                0,
            ),
            1,
            "test.evidence",
            1,
        )
}
