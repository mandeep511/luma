package app.luma.core.data.people

import app.luma.core.database.model.FaceEntity
import org.junit.Assert.*
import org.junit.Test

class PeopleRegrouperTest {
    @Test
    fun aProducerChangeNamespacesTheSameObservationInSeparateGenerations() {
        val observation = face(1, 1, 0)
        val first = PeopleRegrouper.plan(listOf(observation), emptyList()).rows.single()
        val second =
            PeopleRegrouper.plan(
                    listOf(observation.copy(embeddingProducer = "second-model")),
                    emptyList(),
                )
                .rows
                .single()
        assertNotNull(first.clusterId)
        assertNotNull(second.clusterId)
        assertNotEquals(first.clusterId, second.clusterId)
    }

    @Test
    fun previouslyUncertainAutomaticEvidenceCanJoinWhenNewSupportArrives() {
        val rows = listOf(face(1, 1, 0).copy(ambiguous = true), face(2, 2, 0), face(3, 3, 0))
        val result = PeopleRegrouper.plan(rows, emptyList()).rows
        assertTrue(result.all { !it.ambiguous })
        assertEquals(1, result.map { it.clusterId }.distinct().size)
    }

    @Test
    fun rejectingOnePersonDoesNotExcludeTheFaceFromAllOtherGroups() {
        val anchor = face(1, 1, 0).copy(assignment = 2, personId = 7)
        val other = face(2, 2, 1).copy(assignment = 2, personId = 8)
        val candidate = face(3, 3, 1)
        val rule =
            app.luma.core.database.model.FaceConstraintEntity(
                faceId = 3,
                personId = 7,
                kind = 1,
                createdAtMillis = 0,
            )
        val rows = PeopleRegrouper.plan(listOf(anchor, other, candidate), listOf(rule)).rows
        assertEquals(rows[1].clusterId, rows[2].clusterId)
        assertNotNull(rows[2].clusterId)
    }

    @Test
    fun rejectedPersonCannotReattractAnOtherwiseIdenticalFace() {
        val anchor = face(1, 1, 0).copy(assignment = 2, personId = 7)
        val candidate = face(2, 2, 0)
        val rule =
            app.luma.core.database.model.FaceConstraintEntity(
                faceId = 2,
                personId = 7,
                kind = 1,
                createdAtMillis = 0,
            )
        val rows = PeopleRegrouper.plan(listOf(anchor, candidate), listOf(rule)).rows
        assertNotNull(rows[1].clusterId)
        assertNotEquals(rows[0].clusterId, rows[1].clusterId)
    }

    private fun face(id: Long, media: Long, identity: Int, left: Float = 0f) =
        FaceEntity(
            id,
            media,
            left,
            0f,
            left + 0.2f,
            0.2f,
            0.9f,
            100,
            true,
            true,
            false,
            999L,
            888L,
            1,
            false,
            media,
            ByteArray(512).also { it[identity] = 100 },
            0,
            embeddingProducer = "test-producer",
            embeddingRevision = 0,
        )

    @Test
    fun differentProducersNeverShareAClusterEvenWithIdenticalVectors() {
        val a = face(1, 1, 0)
        val b = face(2, 2, 0).copy(embeddingProducer = "different-model")
        val unknown = face(3, 3, 0).copy(embeddingProducer = null)
        val rows = PeopleRegrouper.plan(listOf(a, b, unknown), emptyList()).rows
        assertNotEquals(rows[0].clusterId, rows[1].clusterId)
        assertNull(rows[2].clusterId)
        assertNull(rows[2].personId)
    }

    @Test
    fun splitsContaminatedIdentityWithoutUsingItsOldSeeds() {
        val faces = (1L..6L).map { face(it, it, if (it <= 3) 0 else 1) }
        val result = PeopleRegrouper.plan(faces, emptyList())
        val groups = result.rows.groupBy { it.clusterId }
        assertEquals(2, groups.size)
        assertTrue(groups.values.all { it.size == 3 })
        assertTrue(result.rows.all { it.personId == null })
    }

    @Test
    fun separateBoxesInOnePhotoNeverEnterTheSameAutomaticCluster() {
        val result = PeopleRegrouper.plan(listOf(face(1, 1, 0), face(2, 1, 0, 0.6f)), emptyList())
        assertNotEquals(result.rows[0].clusterId, result.rows[1].clusterId)
    }

    @Test
    fun storedSeedCannotAttractAnotherFaceFromItsOwnPhoto() {
        val vector = requireNotNull(FaceEmbedding.ofInt8(byteArrayOf(100, 0)))
        val result =
            OnlineFaceClusterer()
                .cluster(
                    listOf(FaceObservation(1, FaceBox(0.6f, 0f, 0.8f, 0.2f), vector)),
                    listOf(ClusterSeed(5, 1, null, vector, 0.9f, 1, FaceBox(0f, 0f, 0.2f, 0.2f))),
                )
        assertNotEquals(5L, result.assignments.single().clusterKey)
    }

    @Test
    fun confirmedIdentityRemainsAnAnchorButItsOldAutomaticMembersDoNot() {
        val anchor = face(1, 1, 0).copy(assignment = 2, personId = 7)
        val result = PeopleRegrouper.plan(listOf(anchor, face(2, 2, 0), face(3, 3, 1)), emptyList())
        assertEquals(7L, result.rows[0].personId)
        assertEquals(result.rows[0].clusterId, result.rows[1].clusterId)
        assertNotEquals(result.rows[0].clusterId, result.rows[2].clusterId)
    }

    @Test
    fun reorderedInputProducesTheSameMembership() {
        val faces = (1L..6L).map { face(it, it, if (it <= 3) 0 else 1) }
        val first =
            PeopleRegrouper.plan(faces, emptyList()).rows.associate { it.id to it.clusterId }
        val second =
            PeopleRegrouper.plan(faces.reversed(), emptyList()).rows.associate {
                it.id to it.clusterId
            }
        assertEquals(first, second)
    }
}
