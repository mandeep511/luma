package app.luma.core.data.people

import app.luma.core.database.model.FaceEntity

/**
 * Recovers identities from the faces the grouping ladder left in sub-threshold clusters.
 *
 * The rebuild treats one face at a time: a face joins an existing cluster when it is close enough
 * to the nearest centroid, and a cluster becomes a person only at three photos. That is precise but
 * it strands faces whose *only* good evidence is another stranded face - a person who appears in
 * three photos the ladder never joined because no single centroid was close. Measured on the
 * 3 December catalog this is the largest remaining algorithmic loss: 2,021 of 3,548 parked faces
 * have a cross-photo partner at cosine `.45`, but 27% of them land in one 676-face component under
 * plain single linkage because generic "hub" faces (blur, extreme pose, printed matter) sit near
 * everything.
 *
 * This pass therefore clusters only the parked faces, and only with **reciprocal** nearest
 * neighbours: an edge needs i in j's top-k *and* j in i's top-k. A hub with fifty neighbours can
 * only reciprocate its top [Config.k], so it cannot fuse unrelated people the way a single-linkage
 * union does. Components are additionally bounded by face count, photo count and a caller-supplied
 * veto, because the reciprocal graph still contains genuine shared modes (long dark hair, printed
 * deities) that no pure embedding rule can separate.
 *
 * Determinism: candidates are taken in row order, vectors are normalized with [FaceEmbedding], ties
 * in the top-k are broken by the smaller face id, components are keyed by their smallest face id,
 * and cluster ids are allocated from a negative namespace so a replay proposes the same keys.
 *
 * This is **on** ([Config.enabled]), gated per member by [FaceLikenessProbe]. Group-median gating
 * was measured and rejected: it left a 14-face group mixing real faces with food, a lantern and
 * cartoons. The per-member gate keeps 86 groups / 366 faces on the 3 December catalog and drops the
 * mixed, artwork and statue groups.
 */
internal object PeopleParkedRecovery {

    data class Config(
        val enabled: Boolean = true,
        /** Reciprocity width. 5 was the measured sweet spot: 41% of parked faces in plausible groups. */
        val k: Int = 5,
        val minCosine: Float = 0.45f,
        /** Three faces is the smallest cluster the catalog can promote to a person. */
        val minFaces: Int = 3,
        /** Three photos is `CatalogPeopleRepository.MIN_CLUSTER_FACES`. */
        val minPhotos: Int = 3,
        /** Larger components are chains or a shared appearance mode, never one identity. */
        val maxFaces: Int = 60,
        val minFacePx: Int = 40,
        /**
         * Every member must reach this fitted realness probability. Group-median gating left a
         * 14-face group mixing real faces with food, a lantern and cartoons; the per-member gate
         * removes it and the artwork/statue groups while keeping 86 groups / 366 faces on the
         * 3 December catalog. `0` disables the gate (mechanism tests).
         */
        val minRealness: Float = FaceLikenessProbe.MIN_PROBABILITY,
        /**
         * Every member must sit within this cosine of the component centroid. Hubs hold a high
         * realness score (they are real faces), so this is what removes them: the 47-face hub
         * measures `.44` and a legitimate group `.69`.
         */
        val minCentroid: Float = 0.50f,
        /**
         * The pairwise scan is O(n^2). Above this the pass is skipped whole rather than run on a
         * partial sample: a partial run would allocate different keys each time.
         */
        val maxCandidates: Int = 6_000,
    )

    data class Result(
        val rows: List<FaceEntity>,
        val groups: Int = 0,
        val faces: Int = 0,
        val skippedCandidates: Int = 0,
        /** Diagnostics: parked rows considered, and how many passed the realness gate. */
        val candidates: Int = 0,
        val realness: Int = 0,
    )

    fun apply(
        rows: List<FaceEntity>,
        producer: String?,
        config: Config = Config(),
        veto: (List<FaceEntity>) -> Boolean = { false },
    ): Result {
        if (!config.enabled) return Result(rows)
        // Only faces whose ladder cluster is too small to become a person. The plan's rows are
        // pre-persistence, so most faces still have `personId == null`; filtering on that alone
        // swept the whole library into one reciprocal blob that exceeded maxFaces and was
        // discarded, which is exactly the zero-group device run.
        val clusterPhotos = HashMap<Long, MutableSet<Long>>()
        for (row in rows) {
            val key = row.clusterId ?: continue
            clusterPhotos.getOrPut(key) { HashSet() }.add(row.mediaId)
        }
        val parked =
            rows.filter { row ->
                row.personId == null &&
                    // Review faces are included on purpose: they are the pool this pass exists for.
                    // Their `ambiguous` flag records why the ladder deferred them, not that they
                    // are ungroupable - the reciprocal graph fails closed on low realness anyway.
                    row.assignment <= 1 &&
                    // Recovery creates a new identity, so the same seed rules apply here.
                    PeopleFaceAdmission.canSeed(row.embeddingProducer, row.quality) &&
                    row.embedding != null &&
                    row.sizePx >= config.minFacePx &&
                    (row.clusterId == null ||
                        (clusterPhotos[row.clusterId]?.size ?: 0) < config.minPhotos) &&
                    (producer == null || row.embeddingProducer == producer)
            }
        val candidates =
            if (config.minRealness <= 0f) parked
            else parked.filter {
                FaceLikenessProbe.probability(it.embedding) >= config.minRealness
            }
        if (candidates.size < config.minFaces) {
            return Result(rows, candidates = parked.size, realness = candidates.size)
        }
        if (candidates.size > config.maxCandidates) {
            return Result(
                rows,
                skippedCandidates = candidates.size,
                candidates = parked.size,
                realness = candidates.size,
            )
        }

        val vectors = ArrayList<FloatArray>(candidates.size)
        for (row in candidates) {
            val unit = row.embedding?.let(FaceEmbedding::ofInt8) ?: return Result(rows)
            vectors += FloatArray(unit.dimension) { unit.component(it) }
        }
        val media = LongArray(candidates.size) { candidates[it].mediaId }

        val n = candidates.size
        val width = minOf(config.k, n - 1).coerceAtLeast(1)
        val neighbour = Array(n) { IntArray(width) { -1 } }
        val score = Array(n) { FloatArray(width) { -1f } }
        for (i in 0 until n) {
            for (j in 0 until n) {
                if (i == j || media[i] == media[j]) continue
                val cosine = dot(vectors[i], vectors[j])
                if (cosine < config.minCosine) continue
                insert(neighbour[i], score[i], j, cosine) { candidates[it].id }
            }
        }

        val parent = IntArray(n) { it }
        for (i in 0 until n) {
            for (slot in 0 until width) {
                val j = neighbour[i][slot]
                if (j < 0 || !reciprocates(neighbour, j, i)) continue
                union(parent, i, j)
            }
        }

        val members = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) members.getOrPut(find(parent, i)) { ArrayList() }.add(i)

        val used = HashSet<Long>(rows.size)
        for (row in rows) row.clusterId?.let(used::add)
        val assigned = HashMap<Int, Long>()
        var groups = 0
        var faces = 0
        for (component in members.values) {
            if (component.size !in config.minFaces..config.maxFaces) continue
            val photos = component.mapTo(HashSet()) { media[it] }
            if (photos.size < config.minPhotos) continue
            val people = component.map { candidates[it] }
            if (veto(people)) continue
            if (config.minCentroid > 0f) {
                val center = FloatArray(vectors[component.first()].size)
                for (index in component) {
                    val vector = vectors[index]
                    for (dimension in center.indices) center[dimension] += vector[dimension]
                }
                var norm = 0f
                for (value in center) norm += value * value
                norm = kotlin.math.sqrt(norm)
                if (norm <= 0f) continue
                var worst = 1f
                for (index in component) {
                    var cosine = 0f
                    for (dimension in center.indices) {
                        cosine += vectors[index][dimension] * center[dimension] / norm
                    }
                    if (cosine < worst) worst = cosine
                }
                if (worst < config.minCentroid) continue
            }
            var key = -people.minOf { it.id }
            while (!used.add(key)) key = if (key == Long.MIN_VALUE + 1) -1 else key - 1
            groups++
            faces += component.size
            for (index in component) assigned[index] = key
        }
        if (assigned.isEmpty()) {
            return Result(
                rows,
                candidates = parked.size,
                realness = candidates.size,
            )
        }

        val byFace = HashMap<Long, Long>(assigned.size)
        for ((index, key) in assigned) byFace[candidates[index].id] = key
        return Result(
            rows =
                rows.map { row ->
                    // Clearing `ambiguous` is required, not cosmetic: the catalog counts only
                    // non-ambiguous faces when deciding whether a cluster has enough photos to
                    // become a person, so a recovered Review cluster otherwise never promotes.
                    byFace[row.id]?.let { row.copy(clusterId = it, ambiguous = false) } ?: row
                },
            groups = groups,
            faces = faces,
            candidates = parked.size,
            realness = candidates.size,
        )
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (index in a.indices) sum += a[index] * b[index]
        return sum
    }

    /** Keeps the top [neighbours] by score, ties broken by the smaller face id. */
    private inline fun insert(
        neighbours: IntArray,
        scores: FloatArray,
        face: Int,
        cosine: Float,
        idOf: (Int) -> Long,
    ) {
        var slot = -1
        for (index in scores.indices) {
            val worse = cosine > scores[index] ||
                (cosine == scores[index] && neighbours[index] >= 0 && idOf(face) < idOf(neighbours[index]))
            if (scores[index] < 0f || worse) {
                slot = index
                break
            }
        }
        if (slot < 0) return
        for (index in scores.lastIndex downTo slot + 1) {
            scores[index] = scores[index - 1]
            neighbours[index] = neighbours[index - 1]
        }
        scores[slot] = cosine
        neighbours[slot] = face
    }

    private fun reciprocates(neighbours: Array<IntArray>, from: Int, target: Int): Boolean {
        for (slot in neighbours[from].indices) if (neighbours[from][slot] == target) return true
        return false
    }

    private fun find(parent: IntArray, start: Int): Int {
        var node = start
        while (parent[node] != node) {
            parent[node] = parent[parent[node]]
            node = parent[node]
        }
        return node
    }

    private fun union(parent: IntArray, a: Int, b: Int) {
        val rootA = find(parent, a)
        val rootB = find(parent, b)
        if (rootA == rootB) return
        if (rootA < rootB) parent[rootB] = rootA else parent[rootA] = rootB
    }
}
