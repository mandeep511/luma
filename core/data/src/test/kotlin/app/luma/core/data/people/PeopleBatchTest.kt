package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic mechanism tests for the batch builder. The fixture vectors are directions on a plane,
 * so cosines are exact by construction. These prove the separation and protection rules and the
 * invariants; they are not an accuracy result.
 */
class PeopleBatchTest {

    private val producer = "test.arcface"

    @Test
    fun separatesASmallIdentityAbsorbedByALargeGroup() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(50) {
            faces += face(id++, media++, person = 1L, vector = dir(0.0 + it % 3 - 1))
        }
        repeat(6) {
            faces += face(id++, media++, person = 2L, vector = dir(63.0 + it - 2))
        }
        val result = apply(faces)
        assertEquals(2, result.clusters)
        assertTrue(result.separated >= 1)
        assertNotEquals(clusterOf(result, 1L), clusterOf(result, 51L))
        assertEquals(clusterOf(result, 53L), clusterOf(result, 56L))
    }

    @Test
    fun keepsAnAppearanceModeCloseToTheCentroid() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(50) { faces += face(id++, media++, person = 1L, vector = dir(0.0 + it % 3 - 1)) }
        repeat(10) { faces += face(id++, media++, person = 1L, vector = dir(30.0 + it % 3 - 1)) }
        val result = apply(faces)
        assertEquals(0, result.outlierSeries)
        assertEquals(1, result.clusters)
    }

    @Test
    fun outlierSeriesPredicateMatchesTheCalibratedRealClusterStats() {
        // Measured on person 599's 2,886-face cluster (26 November): a foreign 14-photo series
        // (internal .676, best cross .617, cross mean .174, centroid .249) is extracted.
        assertTrue(
            PeopleBatch.outlierSeriesEligible(
                faces = 14,
                photos = 14,
                internalMean = .676f,
                bestCross = .617f,
                crossMean = .174f,
                centroidMean = .249f,
                rest = 2872,
            )
        )
        // Mandeep's real red-beanie trip mode is tighter (internal .935) but sits at centroid
        // .468; extracting it would split one man, so it must stay.
        assertFalse(
            PeopleBatch.outlierSeriesEligible(
                faces = 4,
                photos = 4,
                internalMean = .935f,
                bestCross = .595f,
                crossMean = .330f,
                centroidMean = .468f,
                rest = 2882,
            )
        )
        // A three-photo cap/seaside series that survives inside 599 is still a separate identity.
        assertTrue(
            PeopleBatch.outlierSeriesEligible(
                faces = 3,
                photos = 3,
                internalMean = .900f,
                bestCross = .300f,
                crossMean = .100f,
                centroidMean = .064f,
                rest = 2750,
            )
        )
        // A tight series too close to the host centroid is an appearance mode, not a stranger.
        assertFalse(
            PeopleBatch.outlierSeriesEligible(
                faces = 10,
                photos = 10,
                internalMean = .800f,
                bestCross = .700f,
                crossMean = .500f,
                centroidMean = .600f,
                rest = 100,
            )
        )
    }

    @Test
    fun aSharedPhotoOnlyBlocksASplitWhenAPairCouldBeOnePerson() {
        val a = listOf(100L to floatArrayOf(1f, 0f))
        // 80 degrees: cosine .17, a different identity in one frame -> split allowed.
        assertFalse(
            PeopleBatch.sharedPhotoBlocksSplit(a, listOf(100L to floatArrayOf(.1736f, .9848f)))
        )
        // Generated grids repeat one character at .31 and above.
        assertFalse(
            PeopleBatch.sharedPhotoBlocksSplit(a, listOf(100L to floatArrayOf(.2588f, .9659f)))
        )
        assertTrue(
            PeopleBatch.sharedPhotoBlocksSplit(
                a,
                listOf(100L to floatArrayOf(.31f, .9508f)),
            )
        )
        // A reflection or a second detection of the same face.
        assertTrue(
            PeopleBatch.sharedPhotoBlocksSplit(a, listOf(100L to floatArrayOf(.5f, .866f)))
        )
        assertTrue(
            PeopleBatch.sharedPhotoBlocksSplit(a, listOf(100L to floatArrayOf(.9397f, .342f)))
        )
        // Different photos never block on this rule.
        assertFalse(
            PeopleBatch.sharedPhotoBlocksSplit(a, listOf(101L to floatArrayOf(.9397f, .342f)))
        )
    }

    @Test
    fun protectsASmallIdentitySplitBetweenTwoGroups() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(50) {
            faces += face(id++, media++, person = 1L, vector = dir(0.0 + it % 3 - 1))
        }
        // Two photos of person 7 sit at .69 from the host; four are a different pose at 120 deg.
        repeat(2) {
            faces += face(id++, media++, person = 7L, vector = dir(46.0 + it))
        }
        repeat(4) {
            faces += face(id++, media++, person = 7L, vector = dir(120.0 + it))
        }
        val result = apply(faces)
        assertTrue(result.protectedPeople >= 1)
        assertEquals(clusterOf(result, 51L), clusterOf(result, 56L))
        assertNotEquals(clusterOf(result, 1L), clusterOf(result, 51L))
    }

    @Test
    fun joinsFragmentsWithStrongCrossPhotoEvidence() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(30) {
            faces += face(id++, media++, person = 1L, vector = dir(0.0 + it % 3 - 1))
        }
        repeat(4) {
            faces += face(id++, media++, person = 2L, vector = dir(43.0 + it))
        }
        val result = apply(faces)
        assertEquals(clusterOf(result, 1L), clusterOf(result, 34L))
    }

    @Test
    fun joinsAgeGapFragmentsByCentroidNotByBestPair() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(10) {
            faces += face(id++, media++, person = 1L, vector = dir(-32.0 + it % 3 - 1))
        }
        repeat(10) {
            faces += face(id++, media++, person = 2L, vector = dir(32.0 + it % 3 - 1))
        }
        val result = apply(faces)
        assertEquals(clusterOf(result, 1L), clusterOf(result, 20L))
    }

    @Test
    fun anchorsAndSmallCropsAreNeverMoved() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(12) { faces += face(id++, media++, person = 1L, vector = dir(it.toDouble())) }
        faces +=
            face(
                id = 100L,
                mediaId = 200L,
                person = 42L,
                vector = dir(200.0),
                assignment = 2,
                clusterId = 777L,
            )
        repeat(4) {
            faces +=
                face(
                    id = 200L + it,
                    mediaId = 300L + it,
                    person = null,
                    vector = dir(0.0),
                    sizePx = 30,
                )
        }
        val result = apply(faces)
        val anchor = result.rows.first { it.id == 100L }
        assertEquals(42L, anchor.personId)
        assertNotNull(anchor.clusterId)
        assertNotEquals(clusterOf(result, 1L), anchor.clusterId)
        for (row in result.rows.drop(13)) assertNull(row.clusterId)
    }

    @Test
    fun aMustLinkFaceKeepsItsPersonAndStillGroups() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(10) { faces += face(id++, media++, person = 1L, vector = dir(0.0)) }
        faces += face(50L, 60L, person = null, vector = dir(0.0))
        val constraints =
            listOf(
                FaceConstraintEntity(
                    id = 1L,
                    faceId = 50L,
                    personId = 9L,
                    kind = FaceConstraintEntity.MUST_LINK,
                    createdAtMillis = 1L,
                )
            )
        val result =
            PeopleBatch.apply(
                faces = faces,
                constraints = constraints,
                producer = producer,
            )
        val row = result.rows.first { it.id == 50L }
        assertNotNull(row.clusterId)
        assertEquals(9L, row.personId)
        assertEquals(clusterOf(result, 1L), row.clusterId)
    }

    @Test
    fun sameSnapshotInAnyInputOrderProducesTheSameKeys() {
        val faces = ArrayList<FaceEntity>()
        var id = 1L
        var media = 1L
        repeat(20) { faces += face(id++, media++, person = 1L, vector = dir(0.0 + it % 3 - 1)) }
        repeat(8) { faces += face(id++, media++, person = 2L, vector = dir(60.0 + it % 3 - 1)) }
        repeat(8) { faces += face(id++, media++, person = 3L, vector = dir(140.0 + it % 3 - 1)) }
        val forward = apply(faces)
        val backward = apply(faces.reversed())
        for (face in faces) {
            assertEquals(clusterOf(forward, face.id), clusterOf(backward, face.id))
        }
    }

    private fun apply(faces: List<FaceEntity>): PeopleBatch.Result =
        PeopleBatch.apply(
            faces = faces,
            constraints = emptyList(),
            producer = producer,
        )

    private fun clusterOf(result: PeopleBatch.Result, faceId: Long): Long? =
        result.rows.first { it.id == faceId }.clusterId

    private fun face(
        id: Long,
        mediaId: Long,
        person: Long?,
        vector: ByteArray,
        assignment: Int = 1,
        clusterId: Long? = null,
        sizePx: Int = 120,
    ): FaceEntity =
        FaceEntity(
            id = id,
            mediaId = mediaId,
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
            sortKey = mediaId,
            embedding = vector,
            createdAtMillis = 1L,
            embeddingProducer = producer,
            embeddingRevision = 1L,
        )

    /**
     * A unit direction at [degrees] on the first two axes; the cosine between two is cos(delta).
     */
    private fun dir(degrees: Double): ByteArray {
        val radians = Math.toRadians(degrees)
        val values = floatArrayOf(cos(radians).toFloat(), sin(radians).toFloat(), 0f)
        var norm = 0.0
        for (v in values) norm += v.toDouble() * v
        val scale = 127.0 / sqrt(norm)
        return ByteArray(3) { index -> (values[index] * scale).toInt().toByte() }
    }
}
