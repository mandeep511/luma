package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity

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
        val minFacePx: Int = 40,
        val maxComparisons: Long = 4_000_000,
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
    )

    fun attach(
        rows: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        config: Config = Config(),
        checkpoint: () -> Unit = {},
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
                        faces
                            .withIndex()
                            .sortedWith(
                                compareByDescending<IndexedValue<FaceEntity>> {
                                        it.value.quality ?: 0f
                                    }
                                    .thenBy { it.value.id }
                            )
                            .distinctBy { it.value.mediaId }
                            .take(8)
                            .map { vectors[it.index].second }
                    Host(
                        cluster,
                        faces.firstNotNullOfOrNull { it.personId },
                        faces,
                        vectors.map { it.second },
                        reps,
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
                if (best < config.prefilter) continue
                shortlist += best to host
                if (shortlist.size > config.shortlist * 2) {
                    shortlist.sortWith(compareByDescending<Pair<Float, Host>> { it.first })
                    while (shortlist.size > config.shortlist) shortlist.removeAt(shortlist.size - 1)
                }
            }
            if (capped) break
            shortlist.sortWith(compareByDescending<Pair<Float, Host>> { it.first })
            while (shortlist.size > config.shortlist) shortlist.removeAt(shortlist.size - 1)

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
