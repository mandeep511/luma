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
    // minRealness/minCentroid = 0 keeps these mechanism tests on synthetic vectors; both gates have
    // their own tests.
    private val on = PeopleParkedRecovery.Config(enabled = true, minRealness = 0f, minCentroid = 0f)

    @Test
    fun disabledPassReturnsTheRowsUntouched() {
        val rows = (0 until 4).map { face(id = 1L + it, media = 1L + it, vector = dir(0.0 + it * 5)) }
        val result = PeopleParkedRecovery.apply(rows, producer)
        assertEquals(rows, result.rows)
        assertEquals(0, result.groups)
    }

    @Test
    fun weakYuNetDetectionsCannotCreateAnIdentityDuringRecovery() {
        val model = "faces.yunet-arcface_r50@test"
        val rows = (1L..4L).map {
            face(id = it, media = it, vector = dir(0.0), ambiguous = true)
                .copy(embeddingProducer = model, quality = .7f)
        }
        assertEquals(rows, PeopleParkedRecovery.apply(rows, model, on).rows)
        val strong = rows.map { it.copy(quality = .95f) }
        assertEquals(1, PeopleParkedRecovery.apply(strong, model, on).groups)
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

    @Test
    fun theProbeAcceptsItsOwnDirectionAndRejectsTheOpposite() {
        val direction = FaceLikenessProbe.direction()
        val real = quantize(direction)
        val notAFace = quantize(FloatArray(direction.size) { -direction[it] })
        assertTrue(FaceLikenessProbe.probability(real) > 0.9f)
        assertTrue(FaceLikenessProbe.probability(notAFace) < 0.1f)
        assertTrue(FaceLikenessProbe.accepts(real))
        assertTrue(!FaceLikenessProbe.accepts(notAFace))
        assertEquals(0f, FaceLikenessProbe.probability(null))
        assertEquals(0f, FaceLikenessProbe.probability(byteArrayOf()))
    }

    @Test
    fun thePassDropsFacesTheProbeRejects() {
        val direction = FaceLikenessProbe.direction()
        val real = quantize(direction)
        val notAFace = quantize(FloatArray(direction.size) { -direction[it] })
        val rows =
            (0 until 4).map { face(id = 1L + it, media = 10L + it, vector = real) } +
                (0 until 4).map { face(id = 11L + it, media = 30L + it, vector = notAFace) }
        val result = PeopleParkedRecovery.apply(rows, producer)
        assertEquals(1, result.groups)
        assertEquals(4, result.faces)
        assertTrue(result.rows.filter { it.id >= 11L }.all { it.clusterId == null })
    }

    @Test
    fun theCentroidGuardRejectsAStarOfUnrelatedFaces() {
        // Hub at 0 degrees, leaves at +-60: each leaf is .5 from the hub but the two leaves are
        // -0.5 from each other, so the group is a star, not an identity. Its own centroid is the
        // hub, and a .6 floor rejects it.
        val rows = ArrayList<FaceEntity>()
        rows += face(id = 1L, media = 10L, vector = dir(0.0))
        rows += face(id = 2L, media = 11L, vector = dir(60.0))
        rows += face(id = 3L, media = 12L, vector = dir(-60.0))
        val lax = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(1, lax.groups)
        val strict = PeopleParkedRecovery.apply(rows, producer, on.copy(minCentroid = 0.6f))
        assertEquals(0, strict.groups)
    }

    @Test
    fun reviewFacesAreRecoveredToo() {
        // The ladder marks a deferred face ambiguous; the recovery pass exists to regroup exactly
        // those, so the flag must not exclude it.
        val rows =
            (0 until 4).map {
                face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 5), ambiguous = true)
            }
        val result = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(1, result.groups)
        assertEquals(4, result.faces)
    }

    @Test
    fun facesInPromotableClustersAreNotRecovered() {
        // The pass may only touch clusters the ladder could not promote. Cluster 100 has three
        // photos (it becomes a person); cluster 200 has two (sub-threshold, so it is eligible).
        val promoted =
            (0 until 3).map {
                face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 5), clusterId = 100L)
            }
        val subThreshold =
            (0 until 3).map {
                face(
                    id = 10L + it,
                    media = 20L + it % 2,
                    vector = dir(40.0 + it * 5),
                    clusterId = 200L,
                )
            }
        val result = PeopleParkedRecovery.apply(promoted + subThreshold, producer, on)
        assertEquals(3, result.candidates)
    }

    @Test
    fun recoveredFacesStopBeingAmbiguous() {
        // The catalog promotes a cluster only when it has MIN_CLUSTER_FACES non-ambiguous photos,
        // so a recovered Review cluster must clear the flag or it never becomes a person.
        val rows =
            (0 until 4).map {
                face(id = 1L + it, media = 10L + it, vector = dir(0.0 + it * 5), ambiguous = true)
            }
        val result = PeopleParkedRecovery.apply(rows, producer, on)
        assertEquals(1, result.groups)
        assertTrue(result.rows.none { it.ambiguous })
    }

    private fun quantize(values: FloatArray): ByteArray {
        var sum = 0.0
        for (v in values) sum += v.toDouble() * v
        val scale = 127.0 / sqrt(sum)
        return ByteArray(values.size) { (values[it] * scale).toInt().toByte() }
    }

    private fun face(
        id: Long,
        media: Long,
        vector: ByteArray,
        person: Long? = null,
        assignment: Int = 1,
        clusterId: Long? = null,
        sizePx: Int = 120,
        ambiguous: Boolean = false,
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
            ambiguous = ambiguous,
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
