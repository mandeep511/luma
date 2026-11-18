package app.luma.core.data.people

import app.luma.core.data.ml.FaceAnalysis
import app.luma.core.data.ml.FaceDetection
import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.model.FaceAssignment
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic unit-vector tests for [OnlineFaceClusterer] and [FaceClusterKeys]. No model, no Room
 * database, no Android runtime: the algorithm is a pure function of the observations it is given.
 *
 * The vectors are hand-built directions. The tests check grouping mechanics and constraint
 * precedence, not real-photo accuracy.
 */
class OnlineFaceClustererTest {
    private val clusterer = OnlineFaceClusterer()

    @Test
    fun samePersonAcrossPosesGroups() {
        val result =
            clusterer.cluster(
                listOf(
                    observation(vec(1f, 0f, 0f), quality = 0.9f, left = 0.1f),
                    observation(vec(0.94f, 0.34f, 0f), mediaId = 2L, quality = 0.85f, left = 0.2f),
                    observation(vec(0.92f, -0.39f, 0f), mediaId = 3L, quality = 0.8f, left = 0.3f),
                )
            )

        val key = result.assignments.first().clusterKey
        assertNotNull(key)
        assertEquals(3, result.assignments.size)
        assertTrue(result.assignments.all { it.clusterKey == key })
        assertTrue(result.assignments.none { it.ambiguous })
    }

    @Test
    fun differentPeopleStaySeparate() {
        val result =
            clusterer.cluster(
                listOf(
                    observation(vec(1f, 0f, 0f), quality = 0.9f, left = 0.1f),
                    observation(vec(0f, 1f, 0f), quality = 0.8f, left = 0.2f),
                    observation(vec(0.2f, 0.98f, 0f), mediaId = 2L, quality = 0.8f, left = 0.3f),
                )
            )

        val firstKey = result.assignments[0].clusterKey
        val secondKey = result.assignments[1].clusterKey
        assertNotNull(firstKey)
        assertNotNull(secondKey)
        assertNotEquals(firstKey, secondKey)
        assertEquals(secondKey, result.assignments[2].clusterKey)
        assertFalse(result.assignments[1].ambiguous)
    }

    @Test
    fun nearThresholdCreatesNewClusterAndFlagsReview() {
        val seeds =
            listOf(seed(key = 10L, faceId = 1L, personId = null, embedding = vec(1f, 0f, 0f)))
        val result =
            clusterer.cluster(
                listOf(
                    observation(vec(0.44f, 0.8979982f, 0f), left = 0.1f),
                    observation(vec(0f, 0f, 1f), left = 0.5f),
                ),
                seeds = seeds,
            )

        val near = result.assignments[0]
        assertNotEquals(10L, near.clusterKey)
        assertTrue(near.createdCluster)
        assertTrue(near.ambiguous)
        assertEquals(0.44f, near.bestSimilarity, 1e-4f)

        val clear = result.assignments[1]
        assertNotEquals(10L, clear.clusterKey)
        assertFalse(clear.ambiguous)
    }

    @Test
    fun strongNearestExemplarRescuesADilutedCentroid() {
        val seeds =
            listOf(
                seed(
                    key = 10L,
                    faceId = 1L,
                    personId = null,
                    embedding = vec(1f, 0f, 0f, 0f, 0f, 0f),
                ),
                seed(
                    key = 10L,
                    faceId = 2L,
                    personId = null,
                    embedding = vec(0f, 1f, 0f, 0f, 0f, 0f),
                ),
                seed(
                    key = 10L,
                    faceId = 3L,
                    personId = null,
                    embedding = vec(0f, 0f, 1f, 0f, 0f, 0f),
                ),
                seed(
                    key = 10L,
                    faceId = 4L,
                    personId = null,
                    embedding = vec(0f, 0f, 0f, 1f, 0f, 0f),
                ),
                seed(
                    key = 10L,
                    faceId = 5L,
                    personId = null,
                    embedding = vec(0f, 0f, 0f, 0f, 1f, 0f),
                ),
                seed(
                    key = 10L,
                    faceId = 6L,
                    personId = null,
                    embedding = vec(0f, 0f, 0f, 0f, 0f, 1f),
                ),
            )
        // Centroid cosine is 1/sqrt(6) = 0.408, below the 0.45 assignment threshold. The exact
        // matching exemplar is strong evidence, so this must not create a duplicate person.
        val result = clusterer.cluster(listOf(observation(vec(1f, 0f, 0f, 0f, 0f, 0f))), seeds)

        assertEquals(10L, result.assignments.single().clusterKey)
        assertFalse(result.assignments.single().createdCluster)
    }

    @Test
    fun closeTopTwoAssignsBestButFlagsReview() {
        val seeds =
            listOf(
                seed(10L, 1L, 1L, vec(0.8660254f, 0.5f, 0f)),
                seed(20L, 2L, 2L, vec(0.8660254f, -0.5f, 0f)),
            )
        val result = clusterer.cluster(listOf(observation(vec(1f, 0f, 0f))), seeds)

        val assignment = result.assignments.single()
        assertEquals(10L, assignment.clusterKey)
        assertFalse(assignment.createdCluster)
        assertTrue(assignment.ambiguous)
        assertEquals(0.866f, assignment.bestSimilarity, 1e-3f)
        assertEquals(assignment.bestSimilarity, assignment.secondSimilarity, 1e-4f)
    }

    @Test
    fun ambiguousMatchIsRecordedButDoesNotReinforceThePrototype() {
        // Two prototypes 0.6 rad apart; the observation is 0.3 rad from each, so both similarities
        // are cos(0.3) = 0.9553 and the gap is zero.
        val seeds =
            listOf(
                seed(10L, 1L, null, vec(1f, 0f, 0f)),
                seed(20L, 2L, null, vec(0.8253356f, 0.5646425f, 0f)),
            )
        val x = vec(0.9553365f, 0.2955202f, 0f)
        val result =
            clusterer.cluster(
                listOf(
                    observation(x, left = 0f),
                    // The same direction again: if the first, ambiguous match had updated the
                    // winner's centroid, this second evaluation would see a higher similarity.
                    observation(x, left = 0.5f),
                ),
                seeds = seeds,
            )

        val first = result.assignments[0]
        val second = result.assignments[1]
        assertTrue("the close second prototype must flag review", first.ambiguous)
        assertTrue(second.ambiguous)
        assertFalse(first.createdCluster)
        assertFalse(second.createdCluster)
        assertEquals(
            "the ambiguous vector did not move the centroid",
            first.bestSimilarity,
            second.bestSimilarity,
            1e-5f,
        )
        assertEquals(0.9553365f, first.bestSimilarity, 1e-4f)
    }

    @Test
    fun cannotLinkNeverAssignsAcrossTheConstraint() {
        val seeds = listOf(seed(100L, 1L, 7L, vec(1f, 0f, 0f)))
        val constraints =
            listOf(FaceLinkConstraint(faceId = 3L, personId = 7L, link = FaceLink.CannotLink))
        val result =
            clusterer.cluster(
                listOf(observation(vec(1f, 0f, 0f), faceId = 3L)),
                seeds = seeds,
                constraints = constraints,
            )

        val assignment = result.assignments.single()
        assertNotEquals(100L, assignment.clusterKey)
        assertTrue(assignment.createdCluster)
        assertFalse(assignment.constrained)

        // Control: the same vector without a constraint does join the seeded cluster.
        val control = clusterer.cluster(listOf(observation(vec(1f, 0f, 0f))), seeds)
        assertEquals(100L, control.assignments.single().clusterKey)
    }

    @Test
    fun mustLinkJoinsTheCanonicalClusterEvenWhenVectorsDrift() {
        val seeds =
            listOf(
                seed(100L, 1L, 7L, vec(1f, 0f, 0f)),
                seed(200L, 2L, null, vec(0.98f, 0.2f, 0f)),
            )
        val constraints =
            listOf(FaceLinkConstraint(faceId = 2L, personId = 7L, link = FaceLink.MustLink))
        val result =
            clusterer.cluster(
                listOf(observation(vec(0f, 1f, 0f), faceId = 2L)),
                seeds = seeds,
                constraints = constraints,
            )

        val assignment = result.assignments.single()
        assertEquals(100L, assignment.clusterKey)
        assertTrue(assignment.constrained)
        assertFalse(assignment.ambiguous)
        assertEquals(100L, result.mergedClusterKeys[200L])
    }

    @Test
    fun mustLinkWithoutSeedCreatesOnePinnedCluster() {
        val constraints =
            listOf(
                FaceLinkConstraint(faceId = 9L, personId = 8L, link = FaceLink.MustLink),
                FaceLinkConstraint(faceId = 10L, personId = 8L, link = FaceLink.MustLink),
            )
        val result =
            clusterer.cluster(
                listOf(
                    observation(vec(1f, 0f, 0f), faceId = 9L, left = 0.1f),
                    observation(vec(0f, 1f, 0f), faceId = 10L, left = 0.5f),
                ),
                constraints = constraints,
            )

        assertEquals(result.assignments[0].clusterKey, result.assignments[1].clusterKey)
        assertTrue(result.assignments.all { it.constrained })
        assertTrue(result.assignments.none { it.ambiguous })
    }

    @Test
    fun replayIsDeterministicAndStableAcrossBatchOrder() {
        val first = observation(vec(1f, 0f, 0f), quality = 0.9f, left = 0.1f)
        val second = observation(vec(0.9f, 0.44f, 0f), mediaId = 2L, quality = 0.8f, left = 0.2f)

        val forward = clusterer.cluster(listOf(first, second))
        val reversed = clusterer.cluster(listOf(second, first))

        assertEquals(forward.clusterKeys, reversed.clusterKeys.reversed())
        assertEquals(1, forward.clusterKeys.filterNotNull().distinct().size)

        val key = forward.assignments.first().clusterKey!!
        val replay =
            clusterer.cluster(
                listOf(second),
                seeds =
                    listOf(
                        ClusterSeed(
                            clusterKey = key,
                            faceId = 5L,
                            personId = null,
                            embedding = vec(1f, 0f, 0f),
                        )
                    ),
            )
        assertEquals(key, replay.assignments.single().clusterKey)
        assertFalse(replay.assignments.single().ambiguous)
    }

    @Test
    fun emptyAndSparseInputsAreSafe() {
        assertTrue(clusterer.cluster(emptyList()).assignments.isEmpty())

        val mixed =
            clusterer.cluster(
                listOf(
                    observation(null),
                    observation(vec(1f, 0f, 0f)),
                )
            )
        assertNull(mixed.assignments[0].clusterKey)
        assertFalse(mixed.assignments[0].ambiguous)
        assertNotNull(mixed.assignments[1].clusterKey)

        assertNull(FaceEmbedding.ofFloat(floatArrayOf(0f, 0f)))
        assertNull(FaceEmbedding.ofFloat(floatArrayOf(Float.NaN, 1f)))

        val dimensionMismatch =
            clusterer.cluster(
                listOf(observation(vec(1f, 0f))),
                seeds = listOf(seed(10L, 1L, null, vec(1f, 0f, 0f))),
            )
        assertNotEquals(10L, dimensionMismatch.assignments.single().clusterKey)
    }

    @Test
    fun adapterUsesCrossPhotoSeedsAndPreservesRuntimeAmbiguity() {
        val a = int8(127, 0, 0)
        val b = int8(0, 127, 0)
        val seedFace =
            faceRow(id = 1L, mediaId = 1L, clusterId = 100L, personId = 7L, embedding = a)
        val analysis =
            FaceAnalysis(
                mediaId = MediaId(2L),
                faces =
                    listOf(
                        detection(NormBox(0f, 0f, 0.2f, 0.2f), 0.9f, a),
                        detection(NormBox(0.5f, 0f, 0.7f, 0.2f), 0.8f, b),
                    ),
                clusterKeys = listOf(999L, 999L),
                ambiguous = listOf(false, true),
            )

        val resolved = FaceClusterKeys.forAnalysis(analysis, listOf(seedFace), emptyList())

        assertEquals(100L, resolved.clusterKeys[0])
        assertNotEquals(100L, resolved.clusterKeys[1])
        assertNotNull(resolved.clusterKeys[1])
        assertFalse(resolved.ambiguous[0])
        assertTrue(resolved.ambiguous[1])
        assertSame(analysis.faces, resolved.faces)
    }

    @Test
    fun ambiguousCatalogFaceDoesNotSeedNewClusters() {
        val a = int8(127, 0, 0)
        val ambiguousSeed =
            faceRow(
                id = 1L,
                mediaId = 1L,
                clusterId = 100L,
                personId = 7L,
                embedding = a,
                ambiguous = true,
            )
        val analysis =
            FaceAnalysis(
                mediaId = MediaId(2L),
                faces = listOf(detection(NormBox(0f, 0f, 0.2f, 0.2f), 0.9f, a)),
                clusterKeys = listOf(null),
                ambiguous = listOf(false),
            )

        val resolved = FaceClusterKeys.forAnalysis(analysis, listOf(ambiguousSeed), emptyList())

        // The unresolved face is not a prototype, so the identical observation founds its own
        // cluster instead of silently joining person 7's quarantined suggestion.
        assertNotNull(resolved.clusterKeys[0])
        assertNotEquals(100L, resolved.clusterKeys[0])
    }

    @Test
    fun adapterMatchesSameMediaRowSoItsConstraintsApply() {
        val a = int8(127, 0, 0)
        val existing =
            faceRow(id = 5L, mediaId = 1L, clusterId = 100L, personId = 7L, embedding = a)
        val analysis =
            FaceAnalysis(
                mediaId = MediaId(1L),
                faces = listOf(detection(NormBox(0f, 0f, 0.2f, 0.2f), 0.9f, a)),
                clusterKeys = listOf(null),
                ambiguous = listOf(false),
            )
        val constraints =
            listOf(
                FaceConstraintEntity(
                    faceId = 5L,
                    personId = 7L,
                    kind = FaceConstraintEntity.MUST_LINK,
                    createdAtMillis = 0L,
                )
            )

        val resolved = FaceClusterKeys.forAnalysis(analysis, listOf(existing), constraints)

        assertEquals(100L, resolved.clusterKeys[0])
        assertFalse(resolved.ambiguous[0])
    }

    @Test
    fun identicalVectorsAtDifferentPositionsInOnePhotoDoNotCoalesce() {
        val vector = vec(1f, 0f, 0f)
        val result =
            clusterer.cluster(listOf(observation(vector), observation(vector, left = 0.5f)))
        assertEquals(2, result.clusterKeys.filterNotNull().distinct().size)
    }

    @Test
    fun disagreedCentroidAndStrongExemplarGoToReview() {
        val seeds =
            listOf(
                seed(1, 10, 1, vec(0.7f, 0.714f)),
                seed(2, 20, 2, vec(0.9f, 0.436f)),
                seed(2, 21, 2, vec(0f, 1f)),
                seed(2, 22, 2, vec(0f, 1f)),
                seed(2, 23, 2, vec(0f, 1f)),
            )
        val result = clusterer.cluster(listOf(observation(vec(1f, 0f))), seeds)
        assertEquals(1L, result.clusterKeys.single())
        assertTrue(result.assignments.single().ambiguous)
    }

    private fun observation(
        embedding: FaceEmbedding?,
        mediaId: Long = 1L,
        quality: Float = 0.9f,
        faceId: Long? = null,
        left: Float = 0f,
    ) =
        FaceObservation(
            mediaId = mediaId,
            box = FaceBox(left, 0f, left + 0.2f, 0.2f),
            embedding = embedding,
            quality = quality,
            faceId = faceId,
        )

    private fun seed(
        key: Long,
        faceId: Long,
        personId: Long?,
        embedding: FaceEmbedding,
        quality: Float = 0.9f,
    ) =
        ClusterSeed(
            clusterKey = key,
            faceId = faceId,
            personId = personId,
            embedding = embedding,
            quality = quality,
        )

    private fun vec(vararg values: Float): FaceEmbedding =
        requireNotNull(FaceEmbedding.ofFloat(floatArrayOf(*values)))

    private fun int8(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun detection(box: NormBox, quality: Float, embedding: ByteArray?) =
        FaceDetection(
            box = box,
            quality = quality,
            sizePx = 100,
            frontal = true,
            sharp = true,
            occluded = false,
            embedding = embedding,
        )

    private fun faceRow(
        id: Long,
        mediaId: Long,
        clusterId: Long?,
        personId: Long?,
        embedding: ByteArray?,
        ambiguous: Boolean = false,
    ) =
        FaceEntity(
            id = id,
            mediaId = mediaId,
            boxLeft = 0f,
            boxTop = 0f,
            boxRight = 0.2f,
            boxBottom = 0.2f,
            quality = 0.9f,
            sizePx = 100,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = personId,
            clusterId = clusterId,
            assignment = FaceAssignment.Suggested.ordinal,
            ambiguous = ambiguous,
            sortKey = 0L,
            embedding = embedding,
            createdAtMillis = 0L,
        )
}
