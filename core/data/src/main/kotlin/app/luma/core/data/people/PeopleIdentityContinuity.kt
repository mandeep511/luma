package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity

/**
 * Display-ID continuity after solving. Prior IDs never influence similarity or cluster membership.
 */
internal object PeopleIdentityContinuity {
    private data class Overlap(val cluster: Long, val person: Long, val faces: Int)

    fun owners(
        previous: List<FaceEntity>,
        planned: List<FaceEntity>,
        anchors: Map<Long, Long>,
        people: List<PersonEntity>,
        constraints: List<FaceConstraintEntity> = emptyList(),
    ): Map<Long, Long> {
        val result = anchors.toMutableMap()
        val used = anchors.values.toHashSet()
        val existing = people.mapTo(HashSet()) { it.id }
        val prior = previous.associate { it.id to it.personId }
        val rejected =
            constraints.filter { it.kind == FaceConstraintEntity.CANNOT_LINK }.groupBy { it.faceId }
        val overlaps = ArrayList<Overlap>()
        for ((cluster, members) in planned.groupBy { it.clusterId }) {
            if (cluster == null || cluster in result) continue
            val promotable =
                members
                    .asSequence()
                    .filter {
                        !it.ambiguous && it.embedding != null && it.sizePx >= 40
                    }
                    .map { it.mediaId }
                    .distinct()
                    .take(3)
                    .count() >= 3
            if (!promotable) continue
            val votes = HashMap<Long, Int>()
            for (face in members) {
                val person = prior[face.id] ?: continue
                if (person in existing && person !in used) votes[person] = (votes[person] ?: 0) + 1
            }
            for ((person, count) in votes) {
                if (
                    members.none { face ->
                        rejected[face.id].orEmpty().any { it.personId == person }
                    }
                )
                    overlaps += Overlap(cluster, person, count)
            }
        }
        // One old person can survive in only one new component. A split retains its name/cover
        // on the largest overlap; anchors always win, including against a much larger old group.
        for (edge in
            overlaps.sortedWith(
                compareByDescending<Overlap> { it.faces }.thenBy { it.cluster }.thenBy { it.person }
            )) {
            if (edge.cluster !in result && used.add(edge.person)) result[edge.cluster] = edge.person
        }
        return result
    }
}
