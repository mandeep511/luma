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
        /**
         * Weak (below-seed) observations may only attach; they never found a core. The labelled
         * object/mixed cohort had no host photo above .42 and at most two supporters at .40, while
         * confirmed weak faces of the duplicate identity reached three or more photos. The
         * three-photo corroboration, not a higher global seed floor, is therefore the admission
         * evidence for a weak attachment.
         */
        val weakAttachEdge: Float = .42f,
        val weakSupportEdge: Float = .42f,
        val weakSupportPhotos: Int = 3,
        val weakAmbiguityMargin: Float = .10f,
        /**
         * A same-photo contradiction forces a split only in a small core. In a large identity the
         * same contradiction usually means two detections of one face, a reflection or a collage;
         * splitting the whole identity there would destroy real evidence, as the frozen replay
         * proved (Mandeep's 1,272-face core fell to 22).
         */
        val samePhotoSplitFaces: Int = 12,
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

    private data class Match(val left: Int, val right: Int, val strength: Float)

    private data class Attachment(val index: Int, val score: Float, val margin: Float)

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
        /**
         * A single photo cannot contain the same identity twice at unrelated angles. When it does,
         * the proposal fused two people (a group photo, a family portrait) and its mean is not
         * trustworthy even if it is high. This is the split trigger that a mean-only check misses.
         */
        fun samePhotoConflict(indices: List<Int>): Boolean {
            val byPhoto = HashMap<Long, MutableList<Int>>()
            for (index in indices) {
                byPhoto.getOrPut(nodes[index].row.mediaId) { ArrayList() }.add(index)
            }
            for (group in byPhoto.values) {
                if (group.size < 2) continue
                for (left in group.indices) {
                    for (right in left + 1 until group.size) {
                        if (dot(group[left], group[right]) < .50f) return true
                    }
                }
            }
            return false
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
            val conflictSplit =
                indices.size <= config.samePhotoSplitFaces && samePhotoConflict(indices)
            if (
                indices.size < config.minimumPhotos ||
                    (cohesion(indices) >= config.weakCohesion && !conflictSplit)
            ) {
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
        // Recheck fragments created by refinement. Compare frozen cores, then take only mutual
        // clear winners. A chain of plausible pairs cannot merge three identities in one pass.
        val candidates =
            cores.indices.filter { core ->
                cores[core].indices.map { nodes[it].row.mediaId }.distinct().size >=
                    config.minimumPhotos
            }
        val means = cores.map { core ->
            val mean = FloatArray(nodes[core.indices.first()].vector.size)
            for (index in core.indices) {
                val vector = nodes[index].vector
                for (d in mean.indices) mean[d] += vector[d]
            }
            for (d in mean.indices) mean[d] /= core.indices.size
            mean
        }
        val bestMatches = arrayOfNulls<Match>(cores.size)
        val runnersUp = FloatArray(cores.size) { -1f }
        fun offer(core: Int, match: Match) {
            val previous = bestMatches[core]
            if (previous == null || match.strength > previous.strength) {
                runnersUp[core] = previous?.strength ?: -1f
                bestMatches[core] = match
            } else if (match.strength > runnersUp[core]) runnersUp[core] = match.strength
        }
        var mergeSearchComplete = true
        search@ for ((position, leftId) in candidates.withIndex()) {
            checkpoint()
            val left = cores[leftId]
            for (rightPosition in position + 1 until candidates.size) {
                val rightId = candidates[rightPosition]
                val right = cores[rightId]
                if (left.owner != null && right.owner != null && left.owner != right.owner) continue
                if (left.owner != null && right.indices.any { left.owner in nodes[it].forbidden })
                    continue
                if (right.owner != null && left.indices.any { right.owner in nodes[it].forbidden })
                    continue
                val a = means[leftId]
                val b = means[rightId]
                if (a.size != b.size) continue
                var mean = 0f
                for (d in a.indices) mean += a[d] * b[d]
                if (mean < .42f) continue
                if (
                    left.indices.size.toLong() * right.indices.size >
                        config.maxComparisons - comparisons
                ) {
                    capped = true
                    mergeSearchComplete = false
                    break@search
                }
                val leftPhotos = HashSet<Long>()
                val rightPhotos = HashSet<Long>()
                var best = -1f
                var conflict = false
                pairs@ for (i in left.indices) for (j in right.indices) {
                    val cosine = dot(i, j)
                    if (nodes[i].row.mediaId == nodes[j].row.mediaId) {
                        if (cosine < .50f) {
                            conflict = true
                            break@pairs
                        }
                        continue
                    }
                    if (cosine >= .62f) {
                        leftPhotos += nodes[i].row.mediaId
                        rightPhotos += nodes[j].row.mediaId
                    }
                    best = maxOf(best, cosine)
                }
                if (conflict || best < .72f || minOf(leftPhotos.size, rightPhotos.size) < 3)
                    continue
                val smaller =
                    minOf(
                        left.indices.map { nodes[it].row.mediaId }.distinct().size,
                        right.indices.map { nodes[it].row.mediaId }.distinct().size,
                    )
                if (minOf(leftPhotos.size, rightPhotos.size) * 4 < smaller * 3) continue
                val match = Match(leftId, rightId, mean)
                offer(leftId, match)
                offer(rightId, match)
            }
        }
        if (mergeSearchComplete) {
            for (leftId in candidates) {
                val match = bestMatches[leftId] ?: continue
                if (match.left != leftId || bestMatches[match.right] != match) continue
                if (match.strength - maxOf(runnersUp[leftId], runnersUp[match.right]) < .06f)
                    continue
                val left = cores[leftId]
                val right = cores[match.right]
                cores[leftId] = Core(left.indices + right.indices, left.owner ?: right.owner)
                cores[match.right] = Core(emptyList(), null)
            }
        }
        cores.removeAll { it.indices.isEmpty() }
        // Freeze supporters before reattachment. Tentative faces never become evidence for the next
        // face.
        val hosts = cores.filter { core ->
            core.indices.map { nodes[it].row.mediaId }.distinct().size >= config.minimumPhotos
        }
        val attachments = HashMap<Int, MutableList<Attachment>>()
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
                attachments.getOrPut(target) { ArrayList() }.add(Attachment(index, best, margin))
        }
        val replacements = HashMap<Long, FaceEntity>()
        val attached = HashSet<Int>()
        for (core in cores) {
            val hostId = hosts.indexOf(core)
            val extra = ArrayList<Int>()
            for (samePhoto in
                attachments[hostId].orEmpty().groupBy { nodes[it.index].row.mediaId }.values) {
                if (samePhoto.size == 1) {
                    extra += samePhoto.single().index
                    continue
                }
                val ordered = samePhoto.sortedByDescending { it.score }
                val eligible = ordered.filter { candidate ->
                    ordered.none { peer ->
                        if (peer == candidate || candidate.score - peer.score >= candidate.margin)
                            false
                        else if (comparisons >= config.maxComparisons) {
                            capped = true
                            true
                        } else dot(candidate.index, peer.index) < .50f
                    }
                }
                extra.addAll(eligible.map { it.index })
            }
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
