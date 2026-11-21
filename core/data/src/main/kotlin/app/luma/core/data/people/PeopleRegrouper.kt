package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity

/** Builds a fresh grouping proposal without inheriting automatic identity assignments. */
internal object PeopleRegrouper {
    data class Plan(val rows: List<FaceEntity>, val anchoredPeople: Map<Long, Long>)

    fun plan(
        faces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        persons: List<app.luma.core.database.model.PersonEntity> = emptyList(),
    ): Plan {
        val compatible =
            faces.filter { it.embeddingProducer != null }.groupBy { it.embeddingProducer!! }
        val replacements = HashMap<Long, FaceEntity>()
        val owners = HashMap<Long, Long>()
        val reserved = HashSet<Long>()
        for ((producer, rows) in compatible.toSortedMap()) {
            val partition = planProducer(rows, constraints, persons)
            val keys = HashMap<Long, Long>()
            for (key in partition.rows.mapNotNull { it.clusterId }.distinct().sorted()) {
                var namespaced = faceProducerKey(key, producer)
                while (!reserved.add(namespaced)) namespaced =
                    if (namespaced == Long.MAX_VALUE) 1 else namespaced + 1
                keys[key] = namespaced
            }
            for (row in partition.rows) replacements[row.id] =
                row.copy(clusterId = row.clusterId?.let(keys::get))
            for ((key, person) in partition.anchoredPeople) owners[keys.getValue(key)] = person
        }
        return Plan(
            faces.map { row ->
                replacements[row.id]
                    ?: row.copy(
                        clusterId = null,
                        personId = row.personId.takeIf { row.assignment >= 2 },
                        ambiguous = false,
                    )
            },
            owners,
        )
    }

    private fun planProducer(
        faces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        persons: List<app.luma.core.database.model.PersonEntity>,
    ): Plan {
        val explicit =
            constraints
                .filter { it.kind == FaceConstraintEntity.MUST_LINK }
                .mapTo(HashSet()) { it.faceId }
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
        val links = constraints.mapNotNull { rule ->
            val link =
                when (rule.kind) {
                    FaceConstraintEntity.MUST_LINK -> FaceLink.MustLink
                    FaceConstraintEntity.CANNOT_LINK -> FaceLink.CannotLink
                    else -> return@mapNotNull null
                }
            FaceLinkConstraint(rule.faceId, rule.personId, link)
        }
        val result = OnlineFaceClusterer().cluster(observations, seeds, links)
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
        val baseRows = faces.map { face ->
            replacements[face.id]
                ?: anchorKeys[face.id]?.let { face.copy(clusterId = it) }
                ?: face.copy(clusterId = null)
        }
        // Repair the online pass's order-dependent splits over the same stored vectors. This never
        // touches embeddings, anchors, manual tags or constraints; it only coalesces groups with
        // independent cross-photo evidence and attaches faces the greedy pass left unassigned.
        val cohesion =
            PeopleCohesion.apply(
                faces = baseRows,
                constraints = constraints,
                persons = persons,
                producer = faces.firstOrNull()?.embeddingProducer,
                previousOwner =
                    faces
                        .mapNotNull { face ->
                            face.personId?.let { face.id to it }
                        }
                        .toMap(),
            )
        val owners = LinkedHashMap<Long, Long>(cohesion.owners)
        for (row in cohesion.rows) {
            if (row.assignment >= 2 && row.personId != null && row.clusterId != null) {
                owners[row.clusterId!!] = row.personId!!
            }
        }
        return Plan(cohesion.rows, owners)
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
