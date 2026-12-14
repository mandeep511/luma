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

    /**
     * Same floor as the refiner: tiny crops are background/pattern faces, not identity evidence.
     */
    private const val MIN_FACE_PX = 40
    private const val EXEMPLARS = 8

    /**
     * Fragment adoption. A large identity accumulates appearance modes (profiles, reflections,
     * collages) that dilute a small fragment's centroid below [MIN_CENTROID]. The evidence is
     * therefore asymmetric and photo-based: at least two independent photos of the small fragment
     * must match at [FRAGMENT_EDGE], and at least three photos of the large identity must match
     * back. This path can never merge two small groups, which is where siblings and lookalikes
     * live; it only folds a fragment into a substantially larger, compatible identity.
     */
    private const val FRAGMENT_SMALL_PHOTOS = 15

    private const val FRAGMENT_LARGE_PHOTOS = 30

    /**
     * A fragment's photo evidence is deliberately asymmetric, but it still has to look like the
     * same person overall. Measured on 599's over-merged cluster (26 November): the true red-beanie
     * mode sits at .468 from the host centroid, while the absorbed cap and suit identities sit at
     * .249 and .372. Below this floor the "fragment" is a different identity and must stay split
     * (the outlier pass just extracted it).
     */
    private const val FRAGMENT_CENTROID_MIN = 0.38f
    private const val FRAGMENT_EDGE = 0.50f
    private const val FRAGMENT_NEAREST = 0.55f
    private const val FRAGMENT_SMALL_SUPPORT = 2
    private const val FRAGMENT_LARGE_SUPPORT = 3
    private const val FRAGMENT_MARGIN = 0.10f

    /** A target must still look like one identity; mixed object/plant clusters stay out. */
    private const val FRAGMENT_MIN_TARGET_COHESION = 0.42f

    fun plan(
        people: List<PersonEntity>,
        faces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        owners: Map<Long, Long?> = faces.associate { it.id to it.personId },
    ): List<PersonMerge> {
        val byPerson =
            faces
                .filter {
                    it.personId != null &&
                        !it.ambiguous &&
                        it.assignment in 1..3 &&
                        it.sizePx >= MIN_FACE_PX
                }
                .groupBy { it.personId!! }
        // Include non-exemplars. Any unknown or mixed producer vetoes the pair.
        val producers = byPerson.mapValues { (_, group) ->
            group
                .asSequence()
                .filter { it.embedding != null }
                .map { it.embeddingProducer }
                .distinct()
                .singleOrNull()
        }
        val vectors = byPerson.mapValues { (_, group) -> embeddings(group) }
        val centers =
            vectors.filterValues { it.isNotEmpty() }.mapValues { (_, group) -> centroid(group) }
        val media = byPerson.mapValues { (_, group) -> group.mapTo(HashSet()) { it.mediaId } }
        // Full-strength rows for fragment evidence: exemplars lose the profile faces that are
        // precisely what a small fragment consists of.
        val fragmentRows = byPerson.mapValues { (_, group) ->
            group
                .mapNotNull { face ->
                    face.embedding?.let(FaceEmbedding::ofInt8)?.let { face to it }
                }
                .let { rows ->
                    rows.filter { it.second.dimension == rows.firstOrNull()?.second?.dimension }
                }
        }
        val vetoes =
            constraints
                .asSequence()
                .filter { it.kind == FaceConstraintEntity.CANNOT_LINK }
                .mapNotNull { rule -> owners[rule.faceId]?.let { pair(it, rule.personId) } }
                .toHashSet()
        val fragments = fragmentTargets(people, fragmentRows, vetoes)
        val candidates = ArrayList<PersonMerge>()
        for (i in people.indices) {
            val a = people[i]
            val producer = producers[a.id] ?: continue
            val aFaces = byPerson[a.id].orEmpty()
            val aEmbeddings = vectors[a.id].orEmpty()
            if (aEmbeddings.isEmpty()) continue
            for (j in i + 1 until people.size) {
                val b = people[j]
                if (producer != producers[b.id]) continue
                if (!compatibleNames(a, b)) continue
                val bFaces = byPerson[b.id].orEmpty()
                val bEmbeddings = vectors[b.id].orEmpty()
                if (bEmbeddings.isEmpty()) continue
                if (vetoes.isNotEmpty() && pair(a.id, b.id) in vetoes) continue
                if (aEmbeddings.first().dimension != bEmbeddings.first().dimension) continue
                val fragment =
                    when {
                        fragments[a.id]?.target == b.id -> fragments[a.id]
                        fragments[b.id]?.target == a.id -> fragments[b.id]
                        else -> null
                    }
                if (fragment == null) {
                    val left = media.getValue(a.id)
                    val right = media.getValue(b.id)
                    if (!java.util.Collections.disjoint(left, right)) continue
                    if (cosine(centers.getValue(a.id), centers.getValue(b.id)) < MIN_CENTROID)
                        continue
                }
                val namedVersusUnnamed = a.name.isNullOrBlank() != b.name.isNullOrBlank()
                val nearest =
                    if (fragment != null) fragment.score
                    else nearest(aEmbeddings, bEmbeddings, namedVersusUnnamed)
                if (fragment == null && nearest < MIN_NEAREST) continue
                // A fragment's target is the large identity, not whichever side happens to be
                // named. The strong path keeps its preference order.
                val target =
                    if (fragment != null) fragment.target
                    else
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
        // Deterministic strongest-first pass. Multiple fragments may fold into one survivor in a
        // single pass; what must never happen is reusing a deleted source or using a survivor as a
        // later source (that was the chained 2->1, 3->2 crash).
        val usedSources = HashSet<Long>()
        val survivors = HashSet<Long>()
        val out = ArrayList<PersonMerge>(candidates.size)
        for (merge in
            candidates.sortedWith(
                compareByDescending<PersonMerge> { it.similarity }
                    .thenBy { it.into }
                    .thenBy { it.from }
            )) {
            if (merge.from in usedSources || merge.from in survivors) continue
            if (merge.into in usedSources) continue
            usedSources += merge.from
            survivors += merge.into
            out += merge
        }
        return out
    }

    private data class FragmentEvidence(val target: Long, val score: Float)

    /**
     * Asymmetric fragment search: only a small group may adopt into a substantially larger one. Two
     * small or two medium groups are never considered here, so a pair of lookalike siblings cannot
     * be collapsed by this path.
     */
    private fun fragmentTargets(
        people: List<PersonEntity>,
        rows: Map<Long, List<Pair<FaceEntity, FaceEmbedding>>>,
        vetoes: Set<Pair<Long, Long>>,
    ): Map<Long, FragmentEvidence> {
        // Fragment rows have their own dimension filter, so preserve their exact producer set.
        val producers = rows.mapValues { (_, group) ->
            group.asSequence().map { it.first.embeddingProducer }.distinct().singleOrNull()
        }
        val photos = rows.mapValues { (_, group) ->
            group.mapTo(HashSet()) { it.first.mediaId }.size
        }
        // These two are per person, not per pair. Recomputing the large host's centroid and
        // cross-photo cohesion for every small fragment took minutes on a 17k catalog (the
        // duplicate pass after publication was 5m35s).
        val centroids = HashMap<Long, FloatArray>()
        val cohesions = HashMap<Long, Float>()
        fun centroidOf(id: Long, group: List<Pair<FaceEntity, FaceEmbedding>>): FloatArray =
            centroids.getOrPut(id) { centroidOfPairs(group) }
        fun cohesionOf(id: Long, group: List<Pair<FaceEntity, FaceEmbedding>>): Float =
            cohesions.getOrPut(id) { crossPhotoCohesion(group) }
        fun dot(a: FloatArray, b: FloatArray): Float {
            var sum = 0f
            for (d in a.indices) sum += a[d] * b[d]
            return sum
        }
        val out = HashMap<Long, FragmentEvidence>()
        for (small in people) {
            val producer = producers[small.id] ?: continue
            val smallPhotos = photos[small.id] ?: continue
            if (smallPhotos > FRAGMENT_SMALL_PHOTOS) continue
            val smallRows = rows[small.id] ?: continue
            if (smallRows.isEmpty()) continue
            val smallCentroid = centroidOf(small.id, smallRows)
            val scored = ArrayList<FragmentEvidence>()
            for (large in people) {
                if (large.id == small.id) continue
                val largePhotos = photos[large.id] ?: continue
                if (largePhotos < FRAGMENT_LARGE_PHOTOS) continue
                if (!compatibleNames(small, large)) continue
                if (producer != producers[large.id]) continue
                if (vetoes.isNotEmpty() && pair(small.id, large.id) in vetoes) continue
                val largeRows = rows[large.id] ?: continue
                if (largeRows.isEmpty()) continue
                if (smallRows.first().second.dimension != largeRows.first().second.dimension)
                    continue
                // The cheap identity check goes first; only a compatible fragment pays for the
                // host's cohesion (now cached) and the exact photo evidence.
                if (dot(smallCentroid, centroidOf(large.id, largeRows)) < FRAGMENT_CENTROID_MIN)
                    continue
                if (cohesionOf(large.id, largeRows) < FRAGMENT_MIN_TARGET_COHESION) continue
                val evidence = fragmentEvidence(large.id, smallRows, largeRows) ?: continue
                scored += evidence
            }
            scored.sortWith(compareByDescending<FragmentEvidence> { it.score }.thenBy { it.target })
            val best = scored.firstOrNull() ?: continue
            val second = scored.getOrNull(1)?.score ?: -1f
            if (best.score - second < FRAGMENT_MARGIN) continue
            out[small.id] = best
        }
        return out
    }

    private fun centroidCosine(
        small: List<Pair<FaceEntity, FaceEmbedding>>,
        large: List<Pair<FaceEntity, FaceEmbedding>>,
    ): Float {
        val a = centroidOfPairs(small)
        val b = centroidOfPairs(large)
        var dot = 0f
        for (d in a.indices) dot += a[d] * b[d]
        return dot
    }

    private fun centroidOfPairs(rows: List<Pair<FaceEntity, FaceEmbedding>>): FloatArray {
        val dimension = rows.first().second.dimension
        val out = FloatArray(dimension)
        for ((_, embedding) in rows) {
            for (d in 0 until dimension) out[d] += embedding.component(d)
        }
        var norm = 0f
        for (value in out) norm += value * value
        norm = kotlin.math.sqrt(norm)
        if (norm > 0f) for (d in 0 until dimension) out[d] /= norm
        return out
    }

    private fun fragmentEvidence(
        largeId: Long,
        small: List<Pair<FaceEntity, FaceEmbedding>>,
        large: List<Pair<FaceEntity, FaceEmbedding>>,
    ): FragmentEvidence? {
        var best = -1f
        val smallMedia = HashSet<Long>()
        val largeMedia = HashSet<Long>()
        for (s in small) for (l in large) {
            val score = cosine(s.second, l.second)
            if (score > best) best = score
            if (score >= FRAGMENT_EDGE) {
                val seedSmall =
                    PeopleFaceAdmission.canSeed(s.first.embeddingProducer, s.first.quality)
                val seedLarge =
                    PeopleFaceAdmission.canSeed(l.first.embeddingProducer, l.first.quality)
                if (seedSmall && seedLarge) {
                    smallMedia += s.first.mediaId
                    largeMedia += l.first.mediaId
                }
            }
        }
        if (best < FRAGMENT_NEAREST) return null
        if (smallMedia.size < FRAGMENT_SMALL_SUPPORT) return null
        if (largeMedia.size < FRAGMENT_LARGE_SUPPORT) return null
        return FragmentEvidence(largeId, best)
    }

    /**
     * Exact mean cross-photo cosine. Same identity as the refiner's cohort mean: (|sum(v)|^2 -
     * sum_photo |sum(v_photo)|^2) / (n^2 - sum_photo n_photo^2).
     */
    private fun crossPhotoCohesion(rows: List<Pair<FaceEntity, FaceEmbedding>>): Float {
        if (rows.size < 2) return 1f
        val dimension = rows.first().second.dimension
        val total = DoubleArray(dimension)
        val photo = HashMap<Long, DoubleArray>()
        val counts = HashMap<Long, Int>()
        for ((face, embedding) in rows) {
            val bucket = photo.getOrPut(face.mediaId) { DoubleArray(dimension) }
            counts[face.mediaId] = (counts[face.mediaId] ?: 0) + 1
            for (d in 0 until dimension) {
                val v = embedding.component(d).toDouble()
                total[d] += v
                bucket[d] += v
            }
        }
        val denominator = rows.size.toLong() * rows.size - counts.values.sumOf { it.toLong() * it }
        if (denominator == 0L) return 1f
        var sum = total.sumOf { it * it }
        for (bucket in photo.values) sum -= bucket.sumOf { it * it }
        return (sum / denominator).toFloat()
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
