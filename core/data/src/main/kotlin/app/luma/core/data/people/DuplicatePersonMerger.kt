package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity
import kotlin.math.sqrt

/** One automatic, evidence-backed merge of an existing duplicate person. */
data class PersonMerge(val from: Long, val into: Long, val similarity: Float)

/**
 * Reconciles duplicate people that an online clusterer can leave behind after a cluster is
 * promoted. This is deliberately more conservative than assignment: both a strong exemplar match
 * and a compatible centroid are required. Cannot-link decisions and distinct user names always win.
 */
object DuplicatePersonMerger {
    /**
     * Deliberately kept high for the buffalo_l R50 space (13 November 2026 report): a merge needs a
     * nearest pair at ≈ the genuine-pair median (0.659) *and* a centroid at 0.58, both far above
     * the hardest observed impostor pair (0.42). The calibration sample cannot justify lowering an
     * automatic, destructive merge; only the single-face assignment thresholds moved.
     */
    const val MIN_NEAREST = 0.66f

    const val MIN_CENTROID = 0.58f
    private const val EXEMPLARS = 8

    fun plan(
        people: List<PersonEntity>,
        faces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        owners: Map<Long, Long?> = faces.associate { it.id to it.personId },
    ): List<PersonMerge> {
        val byPerson =
            faces
                .filter { it.personId != null && !it.ambiguous && it.assignment in 1..3 }
                .groupBy { it.personId!! }
        val vectors = byPerson.mapValues { (_, group) -> embeddings(group) }
        val centers =
            vectors.filterValues { it.isNotEmpty() }.mapValues { (_, group) -> centroid(group) }
        val media = byPerson.mapValues { (_, group) -> group.mapTo(HashSet()) { it.mediaId } }
        val vetoes =
            constraints
                .asSequence()
                .filter { it.kind == FaceConstraintEntity.CANNOT_LINK }
                .mapNotNull { rule -> owners[rule.faceId]?.let { pair(it, rule.personId) } }
                .toHashSet()
        val candidates = ArrayList<PersonMerge>()
        for (i in people.indices) {
            val a = people[i]
            val aFaces = byPerson[a.id].orEmpty()
            val aEmbeddings = vectors[a.id].orEmpty()
            if (aEmbeddings.isEmpty()) continue
            for (j in i + 1 until people.size) {
                val b = people[j]
                if (!compatibleNames(a, b)) continue
                val bFaces = byPerson[b.id].orEmpty()
                val bEmbeddings = vectors[b.id].orEmpty()
                if (bEmbeddings.isEmpty()) continue
                val aProducers =
                    aFaces.filter { it.embedding != null }.map { it.embeddingProducer }.toSet()
                val bProducers =
                    bFaces.filter { it.embedding != null }.map { it.embeddingProducer }.toSet()
                if (aProducers.size != 1 || null in aProducers || aProducers != bProducers) continue
                if (pair(a.id, b.id) in vetoes) continue
                if (aEmbeddings.first().dimension != bEmbeddings.first().dimension) continue
                if (media.getValue(a.id).any { it in media.getValue(b.id) }) continue
                if (cosine(centers.getValue(a.id), centers.getValue(b.id)) < MIN_CENTROID) continue
                val namedVersusUnnamed = a.name.isNullOrBlank() != b.name.isNullOrBlank()
                val nearest = nearest(aEmbeddings, bEmbeddings, namedVersusUnnamed)
                if (nearest < MIN_NEAREST) continue
                val target =
                    when {
                        a.isMe != b.isMe -> if (a.isMe) a.id else b.id
                        namedVersusUnnamed -> if (a.name.isNullOrBlank()) b.id else a.id
                        a.coverPinned != b.coverPinned -> if (a.coverPinned) a.id else b.id
                        aFaces.size > bFaces.size -> a.id
                        bFaces.size > aFaces.size -> b.id
                        else -> minOf(a.id, b.id)
                    }
                val source = if (target == a.id) b else a
                if (source.coverPinned) continue
                candidates += PersonMerge(source.id, target, nearest)
            }
        }
        // Deterministic strongest-first pass; never merge the same person twice in one pass.
        // `filter` evaluates the whole list before `onEach`, so the guard must be a sequential
        // loop: with three identical groups the old code produced chained merges (2->1, 3->2),
        // and the second merge targeted a person the first had already deleted.
        val used = HashSet<Long>()
        val out = ArrayList<PersonMerge>(candidates.size)
        for (merge in
            candidates.sortedWith(
                compareByDescending<PersonMerge> { it.similarity }
                    .thenBy { it.into }
                    .thenBy { it.from }
            )) {
            if (merge.from in used || merge.into in used) continue
            used += merge.from
            used += merge.into
            out += merge
        }
        return out
    }

    private fun compatibleNames(a: PersonEntity, b: PersonEntity): Boolean {
        val an = a.name?.trim()?.lowercase().orEmpty()
        val bn = b.name?.trim()?.lowercase().orEmpty()
        // Never collapse two identities the user deliberately named differently.
        return an.isEmpty() || bn.isEmpty() || an == bn
    }

    private fun pair(a: Long, b: Long) = minOf(a, b) to maxOf(a, b)

    private fun embeddings(faces: List<FaceEntity>): List<FaceEmbedding> =
        faces
            .asSequence()
            .filter { it.embedding != null }
            .sortedWith(compareByDescending<FaceEntity> { it.quality ?: 0f }.thenBy { it.id })
            .distinctBy { it.mediaId }
            .take(EXEMPLARS)
            .mapNotNull { it.embedding?.let(FaceEmbedding::ofInt8) }
            .toList()
            .let { rows -> rows.filter { it.dimension == rows.firstOrNull()?.dimension } }

    private fun nearest(
        a: List<FaceEmbedding>,
        b: List<FaceEmbedding>,
        corroborate: Boolean,
    ): Float {
        var best = -1f
        val strongPairs = ArrayList<Pair<Int, Int>>()
        for (i in a.indices) for (j in b.indices) {
            val score = cosine(a[i], b[j])
            best = maxOf(best, score)
            if (corroborate && score >= MIN_NEAREST) strongPairs += i to j
        }
        if (
            corroborate &&
                strongPairs.none { (i, j) ->
                    strongPairs.any { (otherI, otherJ) -> i != otherI && j != otherJ }
                }
        )
            return -1f
        return best
    }

    private fun centroid(embeddings: List<FaceEmbedding>): FloatArray {
        val out = FloatArray(embeddings.first().dimension)
        for (embedding in embeddings) {
            for (i in out.indices) out[i] += embedding.component(i)
        }
        var norm = 0f
        for (v in out) norm += v * v
        val inverse = if (norm > 0f) 1f / sqrt(norm) else 0f
        for (i in out.indices) out[i] *= inverse
        return out
    }

    private fun cosine(a: FaceEmbedding, b: FaceEmbedding): Float {
        var sum = 0f
        for (i in 0 until minOf(a.dimension, b.dimension)) sum += a.component(i) * b.component(i)
        return sum
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in 0 until minOf(a.size, b.size)) sum += a[i] * b[i]
        return sum
    }
}
