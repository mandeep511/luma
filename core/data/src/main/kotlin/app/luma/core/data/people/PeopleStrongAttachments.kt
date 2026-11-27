package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import kotlin.math.sqrt

/**
 * A bounded final attachment pass for observations the main refiner left ambiguous.
 *
 * The main plan is capped at 8M comparisons. On a 10k-face catalog it can reach the cap while
 * unresolved faces still have overwhelming evidence (a .98 match supported by 20 photos). This pass
 * only considers already-ambiguous faces, prefilters hosts with eight representatives, and then
 * applies the same strong rules as [PeopleEvidenceRefiner]: best >= .68, two supporting photos at
 * .62, a .06 lead, no host face on the same photo, and the stronger same-photo corroboration.
 *
 * It never moves an assigned face, a confirmed anchor, an owner constraint, or a cannot-link pair.
 * Newly attached faces cannot recruit each other; hosts are frozen before the first attachment.
 */
internal object PeopleStrongAttachments {
    data class Config(
        val edge: Float = .68f,
        val supportEdge: Float = .62f,
        val supportPhotos: Int = 2,
        val margin: Float = .06f,
        val prefilter: Float = .55f,
        val shortlist: Int = 6,
        /**
         * Second prefilter path by host centroid. Eight far-point representatives cannot cover a
         * 2,000-face identity's dense modes: on 27 November the whole shortlist was empty for 129
         * Review faces whose exact best link was up to .968. Disabled (1.1) unless a caller opts in.
         */
        val centerFloor: Float = 1.1f,
        val centerShortlist: Int = 8,
        val minFacePx: Int = 40,
        val maxComparisons: Long = 4_000_000,
        val representatives: Int = 8,
        /**
         * The person-level pass must cover the whole identity, not only its best-quality looks.
         * Farthest-point representatives let the prefilter see a rare mode (a trip, a hat) that
         * the top-quality photos miss, so the exact pass can stay shortlisted and fast.
         */
        val diverseRepresentatives: Boolean = false,
        /**
         * The person-level pass can see a whole identity, not one cluster. A near-identical
         * anchor (.85+) whose only other photos sit at .55-.62 is still the same person: a
         * different outfit or trip can pull the rest of a large identity below the .62
         * support edge. This band stays off (1.1) for the cluster pass.
         */
        val anchorEdge: Float = 1.1f,
        val anchorSupportEdge: Float = .55f,
        val anchorSupportPhotos: Int = 2,
        val anchorMargin: Float = .15f,
    )

    data class Result(
        val rows: List<FaceEntity>,
        val attached: Int,
        val comparisons: Long,
        val capped: Boolean,
    )

    private class Host(
        val cluster: Long,
        val owner: Long?,
        val faces: List<FaceEntity>,
        val vectors: List<FloatArray>,
        val representatives: List<FloatArray>,
        /** Normalized mean. The far-point representatives cover rare modes but can miss the
         * dense centre of a 2,000-face identity; this is the cheap second prefilter key. */
        val center: FloatArray,
    )

    private fun dotRaw(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (d in a.indices) sum += a[d] * b[d]
        return sum
    }

    private fun topRepresentatives(
        rows: List<Pair<FaceEntity, FloatArray>>,
        count: Int,
    ): List<FloatArray> =
        rows.sortedWith(
                compareByDescending<Pair<FaceEntity, FloatArray>> { it.first.quality ?: 0f }
                    .thenBy { it.first.id }
            )
            .distinctBy { it.first.mediaId }
            .take(count)
            .map { it.second }

    /**
     * Farthest-point sampling: start from the best-quality face, then repeatedly add the face least
     * similar to every chosen one. Eight of these cover a large person's appearance modes, which is
     * what makes the cheap prefilter trustworthy and keeps the exact shortlist small.
     */
    private fun diverseRepresentatives(
        rows: List<Pair<FaceEntity, FloatArray>>,
        count: Int,
    ): List<FloatArray> {
        if (rows.size <= count) return rows.map { it.second }
        val chosen = ArrayList<Int>(count)
        var first = 0
        for (i in rows.indices) {
            if ((rows[i].first.quality ?: 0f) > (rows[first].first.quality ?: 0f)) first = i
        }
        chosen += first
        val maxSimilarity = FloatArray(rows.size) { -2f }
        fun absorb(index: Int) {
            val vector = rows[index].second
            for (i in rows.indices) {
                val score = dotRaw(vector, rows[i].second)
                if (score > maxSimilarity[i]) maxSimilarity[i] = score
            }
        }
        absorb(first)
        while (chosen.size < count) {
            var pick = -1
            var lowest = 2f
            for (i in rows.indices) {
                if (i in chosen) continue
                if (maxSimilarity[i] < lowest) {
                    lowest = maxSimilarity[i]
                    pick = i
                }
            }
            if (pick < 0) break
            chosen += pick
            absorb(pick)
        }
        return chosen.map { rows[it].second }
    }

    fun attach(
        rows: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        config: Config = Config(),
        checkpoint: () -> Unit = {},
        sinceFaceId: Long = 0L,
    ): Result {
        val must =
            constraints
                .filter { it.kind == FaceConstraintEntity.MUST_LINK }
                .associate { it.faceId to it.personId }
        val cannot =
            constraints
                .filter { it.kind == FaceConstraintEntity.CANNOT_LINK }
                .groupBy({ it.faceId }, { it.personId })
        val models = HashMap<Long, FloatArray>()
        fun vector(face: FaceEntity): FloatArray? =
            models.getOrPut(face.id) {
                face.embedding?.let(FaceEmbedding::ofInt8)?.let { embedding ->
                    FloatArray(embedding.dimension) { embedding.component(it) }
                } ?: FloatArray(0)
            }
            .takeIf { it.isNotEmpty() }

        val hosts =
            rows
                .filter {
                    it.clusterId != null &&
                        !it.ambiguous &&
                        it.assignment in 1..3 &&
                        it.sizePx >= config.minFacePx &&
                        it.embedding != null &&
                        it.embeddingProducer != null
                }
                .groupBy { it.clusterId!! }
                .mapNotNull { (cluster, faces) ->
                    if (faces.mapTo(HashSet()) { it.mediaId }.size < 3) return@mapNotNull null
                    val vectors = faces.mapNotNull { face -> vector(face)?.let { face to it } }
                    if (vectors.size != faces.size || vectors.isEmpty()) return@mapNotNull null
                    val reps =
                        if (config.diverseRepresentatives)
                            diverseRepresentatives(vectors, config.representatives)
                        else topRepresentatives(vectors, config.representatives)
                    val center = FloatArray(vectors.first().second.size)
                    for ((_, value) in vectors) {
                        for (d in center.indices) center[d] += value[d]
                    }
                    var centerNorm = 0f
                    for (value in center) centerNorm += value * value
                    if (centerNorm > 0f) {
                        val inverse = 1f / sqrt(centerNorm)
                        for (d in center.indices) center[d] *= inverse
                    }
                    Host(
                        cluster,
                        faces.firstNotNullOfOrNull { it.personId },
                        faces,
                        vectors.map { it.second },
                        reps,
                        center,
                    )
                }
                .sortedBy { it.cluster }
        if (hosts.isEmpty()) return Result(rows, 0, 0, false)

        val decisions = HashMap<Long, Pair<Long, Long?>>()
        val attachedMediaHost = HashSet<Pair<Long, Long>>()
        var comparisons = 0L
        var capped = false
        fun dot(a: FloatArray, b: FloatArray): Float {
            comparisons++
            if (comparisons % 256L == 0L) checkpoint()
            if (a.size != b.size) return -1f
            var sum = 0f
            for (d in a.indices) sum += a[d] * b[d]
            return sum
        }
        fun blocked(face: FaceEntity, host: Host): Boolean {
            val owner = must[face.id]
            if (owner != null && owner != host.owner) return true
            if (host.owner != null && host.owner in cannot[face.id].orEmpty()) return true
            return false
        }

        val ambiguous =
            rows
                .filter {
                    it.ambiguous &&
                        it.assignment == 0 &&
                        it.id > sinceFaceId &&
                        it.sizePx >= config.minFacePx &&
                        it.embedding != null &&
                        it.embeddingProducer != null
                }
                .sortedBy { it.id }

        for (face in ambiguous) {
            val fv = vector(face) ?: continue
            // A host that already has a face on this photo is not eligible: the ambiguous face is
            // either a duplicate detection or a different person in a group photo.
            val shortlist = ArrayList<Pair<Float, Host>>(config.shortlist)
            val byCenter = ArrayList<Pair<Float, Host>>(config.centerShortlist)
            val centerOn = config.centerFloor <= 1f
            for (host in hosts) {
                if (comparisons >= config.maxComparisons) {
                    capped = true
                    break
                }
                if (blocked(face, host)) continue
                if (host.faces.any { it.mediaId == face.mediaId }) continue
                var best = -1f
                for (rep in host.representatives) {
                    val score = dot(fv, rep)
                    if (score > best) best = score
                }
                if (best >= config.prefilter) {
                    shortlist += best to host
                    if (shortlist.size > config.shortlist * 2) {
                        shortlist.sortWith(compareByDescending<Pair<Float, Host>> { it.first })
                        while (shortlist.size > config.shortlist)
                            shortlist.removeAt(shortlist.size - 1)
                    }
                }
                if (centerOn) {
                    val centerScore = dot(fv, host.center)
                    if (centerScore >= config.centerFloor) {
                        byCenter += centerScore to host
                        if (byCenter.size > config.centerShortlist * 2) {
                            byCenter.sortWith(compareByDescending<Pair<Float, Host>> { it.first })
                            while (byCenter.size > config.centerShortlist)
                                byCenter.removeAt(byCenter.size - 1)
                        }
                    }
                }
            }
            if (capped) break
            shortlist.sortWith(compareByDescending<Pair<Float, Host>> { it.first })
            while (shortlist.size > config.shortlist) shortlist.removeAt(shortlist.size - 1)
            if (byCenter.isNotEmpty()) {
                byCenter.sortWith(compareByDescending<Pair<Float, Host>> { it.first })
                while (byCenter.size > config.centerShortlist)
                    byCenter.removeAt(byCenter.size - 1)
                val seen = shortlist.mapTo(HashSet()) { it.second.cluster }
                for (candidate in byCenter) {
                    if (candidate.second.cluster !in seen) shortlist += candidate
                }
            }

            var bestHost: Host? = null
            var bestScore = -1f
            var bestPhotos = 0
            var bestSoftPhotos = 0
            var second = -1f
            for ((_, host) in shortlist) {
                if (comparisons >= config.maxComparisons) {
                    capped = true
                    break
                }
                var score = -1f
                val photos = HashSet<Long>()
                val softPhotos = HashSet<Long>()
                var conflict = false
                for (index in host.faces.indices) {
                    val other = host.faces[index]
                    val cosine = dot(fv, host.vectors[index])
                    if (other.mediaId == face.mediaId) {
                        if (cosine < .50f) conflict = true
                        continue
                    }
                    if (cosine > score) score = cosine
                    if (cosine >= config.supportEdge) photos += other.mediaId
                    if (cosine >= config.anchorSupportEdge) softPhotos += other.mediaId
                }
                if (conflict && (photos.size < 6 || score < .80f)) continue
                if (score > bestScore) {
                    second = bestScore
                    bestScore = score
                    bestHost = host
                    bestPhotos = photos.size
                    bestSoftPhotos = softPhotos.size
                } else if (score > second) {
                    second = score
                }
            }
            if (capped) break
            val host = bestHost ?: continue
            val strong =
                bestScore >= config.edge &&
                    bestPhotos >= config.supportPhotos &&
                    bestScore - second >= config.margin
            val anchored =
                config.anchorEdge <= 1f &&
                    bestScore >= config.anchorEdge &&
                    bestSoftPhotos >= config.anchorSupportPhotos &&
                    bestScore - second >= config.anchorMargin
            if (!strong && !anchored) continue
            if ((face.mediaId to host.cluster) in attachedMediaHost) continue
            attachedMediaHost += face.mediaId to host.cluster
            decisions[face.id] = host.cluster to host.owner
        }

        if (decisions.isEmpty()) return Result(rows, 0, comparisons, capped)
        val output =
            rows.map { row ->
                val decision = decisions[row.id] ?: return@map row
                row.copy(
                    personId = decision.second,
                    clusterId = decision.first,
                    assignment = 1,
                    ambiguous = false,
                )
            }
        return Result(output, decisions.size, comparisons, capped)
    }
}
