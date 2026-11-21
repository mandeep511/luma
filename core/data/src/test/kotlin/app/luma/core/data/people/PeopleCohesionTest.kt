package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The measured failure this pass exists for: one identity, one collage, groups split by the online
 * pass. These fixtures are synthetic and prove the mechanism, not accuracy.
 */
class PeopleCohesionTest {

    private val producer = "test.arcface"

    @Test
    fun collageFacesWhichShareCrossPhotoEvidenceBecomeOneComponent() {
        val faces = ArrayList<FaceEntity>()
        val a = axis(127, 0)
        // The four panels differ (0.72–0.91 to the whole-identity vector), but every panel's other
        // photos are the same identity.
        val panels = listOf(axis(91, 88), axis(100, 70), axis(110, 60), axis(115, 54))
        var id = 1L
        val collageMedia = 100L
        val groups = listOf(10L, 11L, 12L, null)
        for ((index, panel) in panels.withIndex()) {
            faces += face(id++, collageMedia, groups[index], 1, panel)
        }
        val collageIds = faces.map { it.id }
        var media = 200L
        for (group in listOf(10L, 11L, 12L)) {
            repeat(3) {
                faces += face(id++, media++, group, 1, a)
            }
        }

        val result = PeopleCohesion.apply(faces, emptyList(), emptyList(), producer)
        assertEquals("comparable faces", 13, result.comparableFaces)
        val keyById = result.rows.associate { it.id to it.clusterId }
        val collageKeys = collageIds.map { keyById.getValue(it) }.toSet()
        assertEquals("the four collage panels are one identity", 1, collageKeys.size)
        assertTrue("the merged identity has a cluster key", collageKeys.single() != null)
    }

    @Test
    fun ordinaryGroupPhotoKeepsTheThreePeopleApart() {
        val a = axis(127, 0)
        val b = axis(0, 127)
        val c = axis(-127, 0)
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 100L
        // Three different people in one photo.
        val shared = 100L
        faces += face(id++, shared, 10L, 1, a)
        faces += face(id++, shared, 11L, 1, b)
        faces += face(id++, shared, 12L, 1, c)
        // Each has three independent photos of their own.
        for (vector in listOf(a, b, c)) {
            repeat(3) {
                media++
                faces += face(id++, media, 10L + listOf(a, b, c).indexOf(vector), 1, vector)
            }
        }
        val result = PeopleCohesion.apply(faces, emptyList(), emptyList(), producer)
        val byGroup = result.rows.groupBy { it.clusterId }
        val sharedKeys = result.rows.filter { it.mediaId == shared }.map { it.clusterId }.toSet()
        assertEquals("three distinct people stay three components", 3, sharedKeys.size)
        assertTrue(byGroup.values.all { it.size == 4 })
    }

    @Test
    fun aSingleBridgeFaceCannotChainTwoIdentities() {
        val a = axis(127, 0)
        val b = axis(91, 88) // .72 to A
        val c = axis(0, 127) // .69 to B, 0 to A
        val faces = ArrayList<FaceEntity>()
        faces += face(1, 10, 100L, 1, a)
        faces += face(2, 11, 101L, 1, a)
        faces += face(3, 12, 102L, 1, a)
        faces += face(4, 20, 200L, 1, b) // one photo only: no independent witnesses
        faces += face(5, 30, 300L, 1, c)
        faces += face(6, 31, 301L, 1, c)
        faces += face(7, 32, 302L, 1, c)
        val result = PeopleCohesion.apply(faces, emptyList(), emptyList(), producer)
        val key = result.rows.associate { it.id to it.clusterId }
        assertNotEquals("A must not inherit C through one bridge face", key[1], key[5])
    }

    @Test
    fun twoNamedIdentitiesAreNeverMergedAutomatically() {
        val a = axis(127, 0)
        val people =
            listOf(
                person(1, "Asha"),
                person(2, "Bela"),
            )
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        for (media in 10L..12L) faces += face(id++, media, 10L, 1, a)
        for (media in 20L..22L) faces += face(id++, media, 11L, 1, a).copy(personId = 2)
        // One anchor on each side makes the names authoritative.
        faces[0] = faces[0].copy(assignment = 2, personId = 1)
        faces[3] = faces[3].copy(assignment = 2, personId = 2)
        val result = PeopleCohesion.apply(faces, emptyList(), people, producer)
        val keys = result.rows.map { it.clusterId }.toSet()
        assertEquals("different names are never auto-merged, even at cosine 1", 2, keys.size)
    }

    @Test
    fun anUnassignedFaceAttachesThroughTwoCrossPhotoNeighbours() {
        val a = axis(127, 0)
        val near = axis(120, 42) // .94 to A
        val faces = ArrayList<FaceEntity>()
        for (media in 10L..13L) faces += face(media - 9, media, 10L, 1, a)
        // A fifth photo's face was never promoted: the online pass left it in its own singleton
        // cluster (the real collage case), not merely unassigned.
        faces += face(99, 50, 999L, 1, near)
        val result = PeopleCohesion.apply(faces, emptyList(), emptyList(), producer)
        val attached = result.rows.first { it.id == 99L }
        assertEquals(
            "a strong unassigned face joins the group",
            result.rows.first().clusterId,
            attached.clusterId,
        )
        assertTrue(result.attachedFaces >= 1)
    }

    @Test
    fun constraintsAndAnchorsAreNotMoved() {
        val a = axis(127, 0)
        val b = axis(120, 42)
        val faces =
            listOf(
                face(1, 10, 10L, 2, a).copy(personId = 7),
                face(2, 20, 20L, 1, b),
                face(3, 30, 30L, 1, b),
                face(4, 40, 40L, 1, b),
            )
        val constraint =
            FaceConstraintEntity(
                id = 1,
                faceId = 2,
                personId = 9,
                kind = FaceConstraintEntity.CANNOT_LINK,
                createdAtMillis = 1L,
            )
        val result = PeopleCohesion.apply(faces, listOf(constraint), emptyList(), producer)
        val constrained = result.rows.first { it.id == 2L }
        assertEquals("a constrained face keeps its cluster", 20L, constrained.clusterId)
        assertEquals(
            "a confirmed anchor keeps its person",
            7L,
            result.rows.first { it.id == 1L }.personId,
        )
    }

    @Test
    fun shuffledArrivalProducesTheSamePartition() {
        val a = axis(127, 0)
        val near = axis(91, 88)
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        for (media in 10L..12L) faces += face(id++, media, 10L, 1, a)
        for (media in 20L..22L) faces += face(id++, media, 11L, 1, a)
        faces += face(id++, 30L, null, 1, near)
        val first = PeopleCohesion.apply(faces, emptyList(), emptyList(), producer)
        val second =
            PeopleCohesion.apply(
                faces.shuffled(kotlin.random.Random(7)),
                emptyList(),
                emptyList(),
                producer,
            )
        val firstById = first.rows.associate { it.id to it.clusterId }
        val secondById = second.rows.associate { it.id to it.clusterId }
        assertEquals(firstById, secondById)
    }

    @Test
    fun overwhelmingPhotoEvidenceMergesEvenWhenCentroidIsDiluted() {
        val x = axis(127, 0)
        val y = axis(0, 127)
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 100L
        // Group A is mixed: 8 real X photos plus 20 unrelated Y faces dilute its centroid.
        for (n in 0 until 8) faces += face(id++, media++, 10L, 1, x)
        for (n in 0 until 20) faces += face(id++, media++, 10L, 1, y)
        // Group B is pure X.
        for (n in 0 until 5) faces += face(id++, media++, 11L, 1, x)
        val result = PeopleCohesion.apply(faces, emptyList(), emptyList(), producer)
        val aKey = result.rows.first { it.mediaId == 100L }.clusterId
        val bFace = result.rows.last()
        assertEquals("overwhelming cross-photo evidence merges the fragment", aKey, bFace.clusterId)
        assertTrue(result.mergedGroups >= 1)
    }

    @Test
    fun aFaceBelowTheAssignmentFloorMovesToItsClearlyBetterGroup() {
        val x = axis(127, 0)
        val y = axis(0, 127)
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        // A: three X photos plus one misplaced Y face.
        for (media in 10L..12L) faces += face(id++, media, 10L, 1, x)
        faces += face(99, 50, 10L, 1, y)
        // B: three Y photos.
        for (media in 20L..22L) faces += face(id++, media, 11L, 1, y)
        val result = PeopleCohesion.apply(faces, emptyList(), emptyList(), producer)
        val bKey = result.rows.first { it.mediaId == 20L }.clusterId
        val misplaced = result.rows.first { it.id == 99L }
        assertEquals("the misplaced face follows its evidence", bKey, misplaced.clusterId)
        assertTrue(result.movedFaces >= 1)
    }

    private fun face(
        id: Long,
        mediaId: Long,
        clusterId: Long?,
        assignment: Int,
        vector: ByteArray,
        personId: Long? = null,
    ): FaceEntity =
        FaceEntity(
            id = id,
            mediaId = mediaId,
            boxLeft = 0.1f,
            boxTop = 0.1f,
            boxRight = 0.3f,
            boxBottom = 0.3f,
            quality = 0.9f,
            sizePx = 120,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = personId,
            clusterId = clusterId,
            assignment = assignment,
            ambiguous = false,
            sortKey = mediaId,
            embedding = vector,
            createdAtMillis = 1L,
            embeddingProducer = producer,
            embeddingRevision = 1L,
        )

    private fun person(id: Long, name: String) =
        PersonEntity(
            id = id,
            name = name,
            coverFaceId = null,
            coverPinned = false,
            photoCount = 0,
            isMe = false,
            hidden = false,
            pendingReview = 0,
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )

    /** A signed int8 direction. [FaceEmbedding] normalizes it, so only the angle matters. */
    private fun axis(a: Int, b: Int): ByteArray {
        val values = floatArrayOf(a.toFloat(), b.toFloat(), 0f)
        var norm = 0.0
        for (v in values) norm += v * v
        val inverse = (127.0 / sqrt(norm)).toFloat()
        return byteArrayOf(
            (values[0] * inverse).toInt().toByte(),
            (values[1] * inverse).toInt().toByte(),
            0,
        )
    }
}
