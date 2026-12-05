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
        checkpoint: () -> Unit = {},
    ): Plan {
        val compatible =
            faces.filter { it.embeddingProducer != null }.groupBy { it.embeddingProducer!! }
        val replacements = HashMap<Long, FaceEntity>()
        val owners = HashMap<Long, Long>()
        val reserved = HashSet<Long>()
        val summaries = ArrayList<String>(1)
        for ((producer, rows) in compatible.toSortedMap()) {
            val partition = planProducer(rows, constraints, persons, checkpoint)
            if (partition.batchSummary.isNotEmpty()) summaries += partition.batchSummary
            val keys = HashMap<Long, Long>()
            for (key in partition.rows.mapNotNull { it.clusterId }.distinct().sorted()) {
                // The partition solver already namespaces its keys. Applying the XOR salt twice
                // would cancel it and reuse old cluster identities after a producer change.
                var namespaced = key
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
        checkpoint: () -> Unit,
    ): Plan {
        // The batch builder owns the whole clean-rebuild grouping. It never moves anchors,
        // confirmed rows, constrained faces or crops below 40 px, and it keys each cluster by the
        // smallest face id so a replay is stable.
        val positive =
            constraints
                .filter { it.kind == FaceConstraintEntity.MUST_LINK }
                .mapTo(HashSet()) { it.faceId }
        val batch =
            PeopleBatch.apply(
                faces =
                    faces.map { face ->
                        if (face.assignment in 0..1)
                            face.copy(
                                personId = null,
                                clusterId = null,
                                ambiguous =
                                    (face.ambiguous &&
                                        (face.sizePx < 40 || face.embedding == null)) ||
                                        (!PeopleFaceAdmission.canSeed(
                                            face.embeddingProducer,
                                            face.quality,
                                        ) && face.id !in positive),
                            )
                        else face
                    },
                constraints = constraints,
                persons = persons,
                producer = faces.firstOrNull()?.embeddingProducer,
                checkpoint = checkpoint,
            )
        val refined = PeopleEvidenceRefiner.refine(batch.rows, constraints, checkpoint = checkpoint)
        // The main plan is bounded at 8M comparisons. A targeted second pass recovers observations
        // that still have overwhelming evidence when the main pass stops at its cap.
        val strong = PeopleStrongAttachments.attach(refined.rows, constraints, checkpoint = checkpoint)
        // Parked faces only: the reciprocal-kNN recovery never touches an assigned person. It is
        // disabled by default until the artwork veto has a classifier (see the pass's doc).
        val recovered = PeopleParkedRecovery.apply(strong.rows, faces.firstOrNull()?.embeddingProducer)
        val owners = LinkedHashMap<Long, Long>()
        for (row in recovered.rows) {
            if (row.assignment >= 2 && row.personId != null && row.clusterId != null) {
                owners[row.clusterId!!] = row.personId!!
            }
        }
        return Plan(
            recovered.rows,
            owners,
            "comparable=${batch.comparableFaces} clusters=${batch.clusters} " +
                "separated=${batch.separated} outliers=${batch.outlierSeries} " +
                "protected=${batch.protectedPeople} " +
                "mixed=${batch.mixedSplits} repaired=${batch.mixedRepaired} " +
                "fragments=${batch.fragmentsMerged} attachments=${batch.singletonsAttached} " +
                "ms=${batch.elapsedMillis} dismantled=${refined.dismantled} " +
                "review=${refined.review} reattached=${refined.attached} " +
                "strong=${strong.attached} strongCapped=${strong.capped} " +
                    "parkedCands=${recovered.candidates} parkedReal=${recovered.realness} " +
                    (if (recovered.groups > 0) "parked=${recovered.groups}/${recovered.faces} " else "") +
                    "comparisons=${refined.comparisons} capped=${refined.capped}",
        )
    }

    /**
     * True when every planned face is still identical. Extra faces are allowed: indexing can add
     * observations while a minute-long plan runs, and discarding the whole plan for a purely
     * additive change was the main cause of repeated, doubled refreshes. New faces stay unassigned
     * and are picked up by the next due generation.
     */
    fun sameSnapshot(planned: List<FaceEntity>, current: List<FaceEntity>): Boolean {
        if (current.size < planned.size) return false
        val byId = current.associateBy { it.id }
        return planned.all { left ->
            val right = byId[left.id] ?: return@all false
            left.copy(embedding = null) == right.copy(embedding = null) &&
                (left.embedding?.contentEquals(right.embedding ?: byteArrayOf())
                    ?: (right.embedding == null))
        }
    }
}
