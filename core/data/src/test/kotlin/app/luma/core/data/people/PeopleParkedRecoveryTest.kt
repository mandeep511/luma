package app.luma.core.data.people

import app.luma.core.database.model.FaceEntity
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mechanism tests for the parked-face recovery pass. Vectors are directions on a plane, so cosines
 * are exact by construction. These prove the reciprocity guard, the photo rule, the size cap and
 * the veto; they are not an accuracy result.
 */
class PeopleParkedRecoveryTest {

    private val producer = "test.arcface"
    private val on = PeopleParkedRecovery.Config(enabled = true)

    @Test
    fun disabledPassReturnsTheRowsUntouched() {
        val rows = (0 until 4).map { face(id = 1L + it, media = 1L + it, vector = dir(0.0 + it * 5)) }
        val result = PeopleParkedRecovery.apply(rows, producer)
        assertEquals(rows, result.rows)
        assertEquals(0, result.groups)
    }

    @Test
    fun aDenseCrossPhotoGroupIsRecoveredIntoOneCluster() {
        val rows = (0 until 4).map { face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 10)) }
        val result = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(1, result.groups)
        assertEquals(4, result.faces)
        val keys = result.rows.mapNotNull { it.clusterId }.distinct()
        assertEquals(1, keys.size)
        assertTrue(result.rows.all { it.personId == null })
    }

    @Test
    fun facesOnTheSamePhotoAreNeverJoined() {
        val rows = (0 until 3).map { face(id = 1L + it, media = 42L, vector = dir(0.0 + it * 5)) }
        val result = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(0, result.groups)
    }

    @Test
    fun aComponentOverTheFaceCapIsRejectedWhole() {
        val rows = (0 until 8).map { face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 3)) }
        val result =
            PeopleParkedRecovery.apply(rows, producer, on.copy(maxFaces = 6))
        assertEquals(0, result.groups)
    }

    @Test
    fun theVetoCanRefuseAGroup() {
        val rows = (0 until 4).map { face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 5)) }
        val result = PeopleParkedRecovery.apply(rows, producer, on, veto = { true })
        assertEquals(0, result.groups)
    }

    @Test
    fun anAssignedPersonIsNeverTouched() {
        val rows =
            (0 until 4).map {
                face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 5), person = 9L)
            }
        val result = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(rows, result.rows)
        assertEquals(0, result.groups)
    }

    @Test
    fun reciprocityCapsAHubInsteadOfChainingEveryLeaf() {
        // One generic face at 0 degrees sits at .57 from two leaves and .5 from two more; the leaves
        // are 110+ degrees apart from each other. With k=1 the hub reciprocates one leaf, so the
        // graph is a single pair and nothing reaches the three-face promotion floor.
        val rows = ArrayList<FaceEntity>()
        rows += face(id = 1L, media = 10L, vector = dir(0.0))
        // Two leaves, 120 degrees apart from each other: each sits at .5 from the hub, so both
        // qualify, and no third leaf can be added without one of them being close to another.
        listOf(60.0, -60.0).forEachIndexed { index, degrees ->
            rows += face(id = 2L + index, media = 11L + index, vector = dir(degrees))
        }
        val capped = PeopleParkedRecovery.apply(rows, producer, on.copy(k = 1))
        assertEquals(0, capped.groups)

        // With k=2 the hub reciprocates both near leaves, which is a real three-face star: the
        // documented limitation. The veto seam, not this layer, is where shared modes are refused.
        val star = PeopleParkedRecovery.apply(rows, producer, on.copy(k = 2))
        assertEquals(1, star.groups)
        assertEquals(3, star.faces)
        val ids = star.rows.filter { it.clusterId != null }.map { it.id }
        assertEquals(listOf(1L, 2L, 3L), ids.sorted())
    }

    @Test
    fun aFaceBelowTheSizeFloorIsIgnored() {
        val rows =
            (0 until 4).map {
                face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 5), sizePx = 32)
            }
        val result = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(0, result.groups)
        assertTrue(result.rows.none { it.clusterId != null })
    }

    @Test
    fun aRecoveredClusterNeverReusesAnExistingKey() {
        val existing = -1L // a component keyed by face id 1 would want this
        val rows =
            listOf(face(id = 1L, media = 10L, vector = dir(0.0), clusterId = existing)) +
                (1 until 4).map { face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 5)) }
        val result = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(1, result.groups)
        val recovered = result.rows.filter { it.clusterId != null }.map { it.clusterId }.distinct()
        assertEquals(1, recovered.size)
        assertNotEquals(existing, recovered.single())
    }

    private fun face(
        id: Long,
        media: Long,
        vector: ByteArray,
        person: Long? = null,
        assignment: Int = 1,
        clusterId: Long? = null,
        sizePx: Int = 120,
    ): FaceEntity =
        FaceEntity(
            id = id,
            mediaId = media,
            boxLeft = 0.1f,
            boxTop = 0.1f,
            boxRight = 0.3f,
            boxBottom = 0.3f,
            quality = 0.9f,
            sizePx = sizePx,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = person,
            clusterId = clusterId,
            assignment = assignment,
            ambiguous = false,
            sortKey = media,
            embedding = vector,
            createdAtMillis = 1L,
            embeddingProducer = producer,
            embeddingRevision = 1L,
        )

    /** A unit direction at [degrees] on the first two axes; the cosine between two is cos(delta). */
    private fun dir(degrees: Double): ByteArray {
        val radians = Math.toRadians(degrees)
        val values = floatArrayOf(cos(radians).toFloat(), sin(radians).toFloat(), 0f)
        var norm = 0.0
        for (v in values) norm += v.toDouble() * v
        val scale = 127.0 / sqrt(norm)
        return ByteArray(3) { index -> (values[index] * scale).toInt().toByte() }
    }
}
