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
    fun aCoreThatContradictsItselfOnOnePhotoIsSplit() {
        // Two identities photographed together. Their cross-photo mean stays above the cohesion
        // floor, so a mean-only check keeps the mixed group; the same-photo contradiction must
        // force a split.
        val a = (1L..3L).map { face(it, 0.0) }
        val b = (4L..6L).map { face(it, 80.0) }
        val faces =
            a.mapIndexed { i, f -> f.copy(mediaId = 10L + i) } +
                b.mapIndexed { i, f -> f.copy(mediaId = 10L + i) }
        val result = PeopleEvidenceRefiner.refine(faces, emptyList())
        val clusters = result.rows.filter { it.clusterId != null }.groupBy { it.clusterId }
        assertEquals(2, clusters.size)
        assertTrue(clusters.values.all { members -> members.size == 3 })
        assertTrue(
            "no photographed-together pair may share a cluster",
            clusters.values.none { members -> members.any { it.id <= 3L } && members.any { it.id >= 4L } },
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

    @Test
    fun mutuallySupportedFragmentsJoinAfterRefinement() {
        val left = (1L..3L).map { face(it, 0.0) }
        val right = (4L..6L).map { face(it, 35.0).copy(clusterId = 2) }
        val plan = PeopleEvidenceRefiner.refine(left + right, emptyList())
        assertNotNull(plan.rows.first().clusterId)
        assertEquals(1, plan.rows.map { it.clusterId }.distinct().size)
    }

    @Test
    fun competingFragmentsAndDifferentConfirmedOwnersStaySeparate() {
        val left = (1L..3L).map { face(it, 0.0) }
        val right = (4L..6L).map { face(it, 35.0).copy(clusterId = 2) }
        val other = (7L..9L).map { face(it, -35.0).copy(clusterId = 3) }
        val plan = PeopleEvidenceRefiner.refine(left + right + other, emptyList())
        assertEquals(3, plan.rows.map { it.clusterId }.distinct().size)
        val anchored =
            left.map { it.copy(personId = 7, assignment = 2) } +
                right.map { it.copy(personId = 8, assignment = 2) }
        assertEquals(
            2,
            PeopleEvidenceRefiner.refine(anchored, emptyList())
                .rows
                .map { it.clusterId }
                .distinct()
                .size,
        )
    }

    @Test
    fun conflictingTentativeFacesInOnePhotoRemainUnassigned() {
        val host = (1L..3L).map { face(it, 0.0) }
        val pending =
            listOf(
                face(4, -40.0).copy(mediaId = 10, clusterId = null),
                face(5, 40.0).copy(mediaId = 10, clusterId = null),
            )
        val plan = PeopleEvidenceRefiner.refine(host + pending, emptyList())
        assertTrue(plan.rows.takeLast(2).all { it.ambiguous && it.clusterId == null })
    }

    @Test
    fun aWeakFaceNeedsThreeDistinctHostPhotosAtTheWeakBand() {
        // Host photos at 0/15/30 deg are coherent. A weak face at 50 deg is supported at >= .42 by
        // all three photos and attaches; one at 72 deg is supported by only two and stays in
        // Review.
        val host =
            listOf(0.0, 15.0, 30.0).mapIndexed { index, angle ->
                face(index + 1L, angle).copy(clusterId = 1)
            }
        val supported =
            face(4, 50.0).copy(quality = .7f, embeddingProducer = WEAK_PRODUCER, clusterId = null)
        val unsupported =
            face(5, 72.0).copy(quality = .7f, embeddingProducer = WEAK_PRODUCER, clusterId = null)
        val result = PeopleEvidenceRefiner.refine(host + supported + unsupported, emptyList())
        val attached = result.rows.first { it.id == 4L }
        val unproven = result.rows.first { it.id == 5L }
        val hostCluster = result.rows.first { it.id == 1L }.clusterId
        assertNotNull(hostCluster)
        assertEquals(hostCluster, attached.clusterId)
        assertFalse(attached.ambiguous)
        assertNull(unproven.clusterId)
        assertTrue(unproven.ambiguous)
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

    private companion object {
        const val WEAK_PRODUCER = "faces.yunet-arcface_r50@test"
    }
}
