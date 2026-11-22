package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PeopleBatchConstraintRegressionTest {
    @Test
    fun evidenceRepairCannotOverrideAFaceToPersonRejection() {
        val faces =
            (1L..3L).map { face(it, it, 10L, 0.0, if (it == 1L) 2 else 1) } +
                (4L..7L).map { face(it, it, 20L, 40.0, 1) }
        val result =
            PeopleBatch.apply(
                faces,
                listOf(FaceConstraintEntity(1L, 4L, 10L, FaceConstraintEntity.CANNOT_LINK, 1L)),
                producer = "test.constraints",
                config = PeopleBatch.Config(maxLevel = .90f, minLevel = .90f),
            )
        assertNotEquals(
            result.rows.first { it.id == 1L }.clusterId,
            result.rows.first { it.id == 4L }.clusterId,
        )
    }

    @Test
    fun samePhotoRepairCannotSplitExplicitSamePersonAnchors() {
        val faces =
            listOf(
                face(1, 1, 10, 0.0, 2),
                face(2, 1, 10, 100.0, 2),
                face(3, 2, 10, 200.0, 2),
            )
        val result = PeopleBatch.apply(faces, emptyList(), producer = "test.constraints")
        assertEquals(1, result.rows.map { it.clusterId }.distinct().size)
        assertEquals(setOf(10L), result.rows.map { it.personId }.toSet())
    }

    @Test
    fun earlyModerateSupportCannotHideAStrongLaterWitness() {
        val faces =
            listOf(
                face(1, 1, 10, 0.0, 2),
                face(2, 2, 10, 60.0, 2),
                face(3, 3, 10, 180.0, 2),
            ) + (4L..9L).map { face(it, it - 1, 20, 50.0, 1) }
        val result =
            PeopleBatch.apply(
                faces,
                emptyList(),
                producer = "test.constraints",
                config = PeopleBatch.Config(maxLevel = .999f, minLevel = .999f),
            )
        assertEquals(
            result.rows.first { it.id == 1L }.clusterId,
            result.rows.first { it.id == 4L }.clusterId,
        )
    }

    @Test
    fun unresolvedEvidenceStaysInReviewAfterARebuild() {
        val uncertain = face(1, 1, 10, 0.0, 1).copy(ambiguous = true)
        val result =
            PeopleBatch.apply(
                listOf(
                    uncertain,
                    face(2, 2, 20, 90.0, 1),
                    face(3, 3, 20, 90.0, 1),
                ),
                emptyList(),
                producer = "test.constraints",
            )
        val row = result.rows.first { it.id == 1L }
        org.junit.Assert.assertTrue(row.ambiguous)
        org.junit.Assert.assertNull(row.personId)
        org.junit.Assert.assertNull(row.clusterId)
    }

    private fun face(id: Long, media: Long, person: Long, degrees: Double, assignment: Int) =
        FaceEntity(
            id,
            media,
            .1f,
            .1f,
            .3f,
            .3f,
            .95f,
            120,
            true,
            true,
            false,
            person,
            null,
            assignment,
            false,
            media,
            byteArrayOf(
                (cos(Math.toRadians(degrees)) * 127).toInt().toByte(),
                (sin(Math.toRadians(degrees)) * 127).toInt().toByte(),
                0,
            ),
            1,
            "test.constraints",
            1,
        )
}
