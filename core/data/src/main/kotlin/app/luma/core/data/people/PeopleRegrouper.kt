package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity

/** Builds a fresh grouping proposal without inheriting automatic identity assignments. */
internal object PeopleRegrouper {
    data class Plan(
        val rows: List<FaceEntity>,
        val anchoredPeople: Map<Long, Long>,
        /** Ingestion-only diagnostics; never used for identity. */
        val batchSummary: String = "",
    )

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
        val summaries = ArrayList<String>(1)
        for ((producer, rows) in compatible.toSortedMap()) {
            val partition = planProducer(rows, constraints, persons)
            if (partition.batchSummary.isNotEmpty()) summaries += partition.batchSummary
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
            summaries.joinToString("; "),
        )
    }

    private fun planProducer(
        faces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        persons: List<app.luma.core.database.model.PersonEntity>,
    ): Plan {
        // The batch builder owns the whole clean-rebuild grouping. It never moves anchors,
        // confirmed rows, constrained faces or crops below 40 px, and it keys each cluster by the
        // smallest face id so a replay is stable.
        val batch =
            PeopleBatch.apply(
                faces = faces,
                constraints = constraints,
                persons = persons,
                producer = faces.firstOrNull()?.embeddingProducer,
            )
        val owners = LinkedHashMap<Long, Long>()
        for (row in batch.rows) {
            if (row.assignment >= 2 && row.personId != null && row.clusterId != null) {
                owners[row.clusterId!!] = row.personId!!
            }
        }
        return Plan(
            batch.rows,
            owners,
            "comparable=${batch.comparableFaces} clusters=${batch.clusters} " +
                "separated=${batch.separated} protected=${batch.protectedPeople} " +
                "mixed=${batch.mixedSplits} fragments=${batch.fragmentsMerged} " +
                "ms=${batch.elapsedMillis}",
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
