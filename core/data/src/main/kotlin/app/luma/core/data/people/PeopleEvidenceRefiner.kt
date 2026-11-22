package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity

/**
 * Validates coarse identity proposals using current vectors, never historical automatic person IDs.
 */
internal object PeopleEvidenceRefiner {
    data class Config(
        val weakCohesion: Float = .40f,
        val neighbors: Int = 3,
        val coreEdge: Float = .62f,
        val attachEdge: Float = .68f,
        val supportEdge: Float = .62f,
        val ambiguityMargin: Float = .06f,
        val minimumPhotos: Int = 3,
        val weakAttachEdge: Float = .62f,
        val weakSupportEdge: Float = .58f,
        val weakSupportPhotos: Int = 3,
        val weakAmbiguityMargin: Float = .10f,
        val maxComparisons: Long = 8_000_000,
    )

    data class Result(
        val rows: List<FaceEntity>,
        val dismantled: Int,
        val review: Int,
        val attached: Int,
        val comparisons: Long,
        val capped: Boolean,
    )

    private class Observation(
        val row: FaceEntity,
        val vector: FloatArray,
        val owner: Long?,
        val forbidden: Set<Long>,
    )

    private class Core(val indices: List<Int>, val owner: Long?)

    fun refine(
        rows: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        config: Config = Config(),
        checkpoint: () -> Unit = {},
    ): Result {
        require(config.neighbors > 0 && config.minimumPhotos >= 2 && config.maxComparisons >= 0)
        val must =
            constraints
                .filter { it.kind == FaceConstraintEntity.MUST_LINK }
                .associate { it.faceId to it.personId }
        val cannot =
            constraints.filter { it.kind == FaceConstraintEntity.CANNOT_LINK }.groupBy { it.faceId }
        val nodes =
            rows
                .filter {
                    it.assignment in 0..3 && it.sizePx >= 40
                }
                .mapNotNull { face ->
                    val embedding =
                        face.embedding?.let(FaceEmbedding::ofInt8) ?: return@mapNotNull null
                    val owner = if (face.assignment >= 2) face.personId else must[face.id]
                    Observation(
                        face,
                        FloatArray(embedding.dimension) { embedding.component(it) },
                        owner,
                        cannot[face.id].orEmpty().mapTo(HashSet()) { it.personId } -
                            setOfNotNull(owner),
                    )
                }
                .sortedBy { it.row.id }
        if (nodes.isEmpty()) return Result(rows, 0, rows.count { it.ambiguous }, 0, 0, false)
        var comparisons = 0L
        var capped = false
        fun dot(a: Int, b: Int): Float {
            comparisons++
            if (comparisons % 256L == 0L) checkpoint()
            val x = nodes[a].vector
            val y = nodes[b].vector
            if (x.size != y.size) return -1f
            var sum = 0f
            for (d in x.indices) sum += x[d] * y[d]
            return sum
        }
        fun cohesion(indices: List<Int>): Float {
            // Sum identities: ordered cross-photo pair sum = |sum(v)|Ã‚Â² - sum_photo
            // |sum(v_photo)|Ã‚Â².
            // This is the exact mean cosine in O(n*d), without an nÃ‚Â² similarity matrix.
            val dimension = nodes[indices.first()].vector.size
            val total = DoubleArray(dimension)
            val photos = HashMap<Long, DoubleArray>()
            val counts = HashMap<Long, Long>()
            for (index in indices) {
                val node = nodes[index]
                val photo = photos.getOrPut(node.row.mediaId) { DoubleArray(dimension) }
                counts[node.row.mediaId] = (counts[node.row.mediaId] ?: 0) + 1
                for (d in total.indices) {
                    total[d] += node.vector[d]
                    photo[d] += node.vector[d]
                }
            }
            val denominator = indices.size.toLong() * indices.size - counts.values.sumOf { it * it }
            if (denominator == 0L) return 1f
            var sum = total.sumOf { it * it }
            for (photo in photos.values) sum -= photo.sumOf { it * it }
            return (sum / denominator).toFloat()
        }
        val cores = ArrayList<Core>()
        val pending = ArrayList<Int>()
        pending.addAll(
            nodes.indices.filter { nodes[it].row.clusterId == null || nodes[it].row.ambiguous }
        )
        var dismantled = 0
        for (indices in
            nodes.indices
                .filter { nodes[it].row.clusterId != null && !nodes[it].row.ambiguous }
                .groupBy { nodes[it].row.clusterId to nodes[it].vector.size }
                .values) {
            checkpoint()
            if (indices.size < config.minimumPhotos || cohesion(indices) >= config.weakCohesion) {
                cores += Core(indices, indices.firstNotNullOfOrNull { nodes[it].owner })
                continue
            }
            dismantled++
            val parent = IntArray(indices.size) { it }
            val components = Array(indices.size) { mutableListOf(it) }
            val owners = arrayOfNulls<Long>(indices.size)
            val forbidden = Array(indices.size) { nodes[indices[it]].forbidden.toMutableSet() }
            for (i in indices.indices) owners[i] = nodes[indices[i]].owner
            fun root(value: Int): Int {
                var r = value
                while (parent[r] != r) r = parent[r]
                return r
            }
            fun union(a: Int, b: Int): Boolean {
                val ra = root(a)
                val rb = root(b)
                if (ra == rb) return false
                val oa = owners[ra]
                val ob = owners[rb]
                if (oa != null && ob != null && oa != ob) return false
                if (oa != null && oa in forbidden[rb] || ob != null && ob in forbidden[ra])
                    return false
                if (oa == null || ob == null || oa != ob) {
                    for (left in components[ra]) for (right in components[rb]) {
                        val a = indices[left]
                        val b = indices[right]
                        if (nodes[a].row.mediaId != nodes[b].row.mediaId) continue
                        if (comparisons >= config.maxComparisons) {
                            capped = true
                            return false
                        }
                        if (dot(a, b) < .50f) return false
                    }
                }
                val keep = minOf(ra, rb)
                val drop = maxOf(ra, rb)
                parent[drop] = keep
                owners[keep] = oa ?: ob
                forbidden[keep].addAll(forbidden[drop])
                components[keep].addAll(components[drop])
                components[drop].clear()
                return true
            }
            val firstByOwner = HashMap<Long, Int>()
            for (i in indices.indices) nodes[indices[i]].owner?.let { owner ->
                firstByOwner.putIfAbsent(owner, i)?.let { union(it, i) }
            }
            val needed = indices.size.toLong() * (indices.size - 1) / 2
            if (needed <= config.maxComparisons - comparisons) {
                val k = minOf(config.neighbors, indices.size - 1)
                val near = Array(indices.size) { IntArray(k) { -1 } }
                val scores = Array(indices.size) { FloatArray(k) { -2f } }
                fun offer(i: Int, other: Int, score: Float) {
                    var slot = k - 1
                    if (score <= scores[i][slot]) return
                    while (slot > 0 && score > scores[i][slot - 1]) {
                        scores[i][slot] = scores[i][slot - 1]
                        near[i][slot] = near[i][slot - 1]
                        slot--
                    }
                    scores[i][slot] = score
                    near[i][slot] = other
                }
                for (i in indices.indices) for (j in i + 1 until indices.size) {
                    if (nodes[indices[i]].row.mediaId == nodes[indices[j]].row.mediaId) continue
                    val score = dot(indices[i], indices[j])
                    if (score >= config.coreEdge) {
                        offer(i, j, score)
                        offer(j, i, score)
                    }
                }
                for (i in indices.indices) for (j in near[i]) {
                    if (j > i && near[j].contains(i)) union(i, j)
                }
            } else capped = true
            for (block in indices.indices.groupBy { root(it) }.values) {
                val members = block.map { indices[it] }
                val owner = members.firstNotNullOfOrNull { nodes[it].owner }
                if (
                    owner != null ||
                        members.map { nodes[it].row.mediaId }.distinct().size >=
                            config.minimumPhotos
                )
                    cores += Core(members, owner)
                else pending.addAll(members)
            }
        }
        // Freeze supporters before reattachment. Tentative faces never become evidence for the next
        // face.
        val hosts = cores.filter { core ->
            core.indices.map { nodes[it].row.mediaId }.distinct().size >= config.minimumPhotos
        }
        val attachments = HashMap<Int, MutableList<Int>>()
        for (index in pending) {
            checkpoint()
            var best = -1f
            var second = -1f
            var target = -1
            var completeComparison = true
            for ((hostId, host) in hosts.withIndex()) {
                if (host.owner != null && host.owner in nodes[index].forbidden) continue
                if (nodes[index].owner != null && nodes[index].owner != host.owner) continue
                if (comparisons + host.indices.size > config.maxComparisons) {
                    capped = true
                    completeComparison = false
                    break
                }
                val weakCandidate =
                    !PeopleFaceAdmission.canSeed(
                        nodes[index].row.embeddingProducer,
                        nodes[index].row.quality,
                    )
                val supportEdge = if (weakCandidate) config.weakSupportEdge else config.supportEdge
                val attachEdge = if (weakCandidate) config.weakAttachEdge else config.attachEdge
                val minimumSupportPhotos = if (weakCandidate) config.weakSupportPhotos else 2
                var score = -1f
                val photos = HashSet<Long>()
                var samePhotoConflict = false
                for (other in host.indices) {
                    val cosine = dot(index, other)
                    if (nodes[index].row.mediaId == nodes[other].row.mediaId) {
                        if (cosine < .50f) samePhotoConflict = true
                        continue
                    }
                    score = maxOf(score, cosine)
                    if (cosine >= supportEdge) photos += nodes[other].row.mediaId
                }
                if (photos.size < minimumSupportPhotos || score < attachEdge) continue
                if (samePhotoConflict && (photos.size < 6 || score < .80f)) continue
                if (score > best) {
                    second = best
                    best = score
                    target = hostId
                } else if (score > second) second = score
            }
            val margin =
                if (
                    !PeopleFaceAdmission.canSeed(
                        nodes[index].row.embeddingProducer,
                        nodes[index].row.quality,
                    )
                )
                    config.weakAmbiguityMargin
                else config.ambiguityMargin
            if (completeComparison && target >= 0 && best - second >= margin)
                attachments.getOrPut(target) { ArrayList() }.add(index)
        }
        val replacements = HashMap<Long, FaceEntity>()
        val attached = HashSet<Int>()
        for (core in cores) {
            val hostId = hosts.indexOf(core)
            val extra = attachments[hostId].orEmpty()
            attached.addAll(extra)
            val members = core.indices + extra
            val first = members.minOf { nodes[it].row.id }
            val key = faceProducerKey(first, nodes[members.first()].row.embeddingProducer)
            for (index in members) {
                val face = nodes[index].row
                replacements[face.id] =
                    face.copy(
                        clusterId = key,
                        personId = if (face.assignment >= 2) face.personId else core.owner,
                        ambiguous = false,
                    )
            }
        }
        for (index in pending) if (index !in attached) {
            val face = nodes[index].row
            replacements[face.id] = face.copy(personId = null, clusterId = null, ambiguous = true)
        }
        val output = rows.map { replacements[it.id] ?: it }
        return Result(
            output,
            dismantled,
            output.count { it.ambiguous },
            attached.size,
            comparisons,
            capped,
        )
    }
}
