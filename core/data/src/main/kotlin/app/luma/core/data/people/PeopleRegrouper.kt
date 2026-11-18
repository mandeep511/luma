package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity

/** Builds a fresh grouping proposal without inheriting automatic identity assignments. */
internal object PeopleRegrouper {
    data class Plan(val rows: List<FaceEntity>, val anchoredPeople: Map<Long, Long>)

    fun plan(faces: List<FaceEntity>, constraints: List<FaceConstraintEntity>): Plan {
        val explicit = constraints.mapTo(HashSet()) { it.faceId }
        val anchors = faces.filter { it.assignment in 2..3 && it.personId != null }
        val seeds = anchors.mapNotNull { face ->
            val vector = face.embedding?.let(FaceEmbedding::ofInt8) ?: return@mapNotNull null
            ClusterSeed(
                face.personId!!,
                face.id,
                face.personId,
                vector,
                face.quality ?: 0f,
                face.mediaId,
                FaceBox(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom),
            )
        }
        val eligible = faces.filter { it.assignment in 0..1 && it.id !in explicit }
        val observations = eligible.map { face ->
            FaceObservation(
                face.mediaId,
                FaceBox(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom),
                face.embedding?.let(FaceEmbedding::ofInt8),
                face.quality ?: 0f,
                face.id,
            )
        }
        val result = OnlineFaceClusterer().cluster(observations, seeds)
        val replacements =
            eligible
                .mapIndexed { index, face ->
                    val assignment = result.assignments[index]
                    face.id to
                        face.copy(
                            personId = null,
                            clusterId = assignment.clusterKey,
                            ambiguous = assignment.ambiguous,
                        )
                }
                .toMap()
        val anchorKeys = seeds.associate { it.faceId to it.clusterKey }
        return Plan(
            faces.map { face ->
                replacements[face.id]
                    ?: anchorKeys[face.id]?.let { face.copy(clusterId = it) }
                    ?: face.copy(clusterId = null)
            },
            seeds.associate { it.clusterKey to it.personId!! },
        )
    }

    fun sameSnapshot(a: List<FaceEntity>, b: List<FaceEntity>): Boolean =
        a.size == b.size &&
            a.indices.all { index ->
                val left = a[index]
                val right = b[index]
                left.copy(embedding = null) == right.copy(embedding = null) &&
                    (left.embedding?.contentEquals(right.embedding ?: byteArrayOf())
                        ?: (right.embedding == null))
            }
}
