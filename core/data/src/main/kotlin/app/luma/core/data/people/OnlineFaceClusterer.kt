package app.luma.core.data.people

import app.luma.core.data.ml.FaceAnalysis
import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.model.NormBox
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure online nearest-centroid clusterer for face identity observations.
 *
 * The catalog (`CatalogPeopleRepository.ingest`) consumes one stable local cluster key per face and
 * promotes a key to a person once it holds `MIN_CLUSTER_FACES` observations. This class is the
 * missing deterministic step between a runtime `FaceAnalysis` and that ingestion: it turns boxes +
 * 512-D (or any dimension) face vectors into those keys.
 *
 * Why this shape:
 * - Online greedy assignment keeps per-photo work bounded and replayable. It is deliberately not a
 *   full HDBSCAN / Chinese-whispers re-cluster; those belong to the C4 maintenance window and can
 *   replace this behind the same output contract.
 * - The algorithm itself is dependency-free Kotlin: only stdlib types. The [FaceClusterKeys]
 *   adapter at the bottom of this file is the single bridge to `FaceAnalysis`, Room rows and
 *   `NormBox`.
 *
 * Thresholds are constants measured against the **buffalo_l ArcFace R50** space (13 November 2026;
 * the previous values were tuned on buffalo_s, whose product vectors were also produced by a broken
 * landmark correspondence, so they carried no information):
 * - [Config.DEFAULT_MATCH_THRESHOLD] = 0.45 cosine. On the library's 21 user-confirmed faces (4
 *   identities, 68 same pairs, 142 different-person pairs, 38 same-photo pairs) R50 gives same
 *   p05/p50 0.468/0.659 and different p50/p95/max 0.069/0.184/0.210, with the hardest same-photo
 *   pair at 0.42. 0.45 accepts 65/68 confirmed same pairs (95.6%), is 0.03 above the observed
 *   impostor ceiling, and 0.26 above the cross-person p95. Raising it to 0.50 loses another 4.4
 *   points of genuine pairs for no measured precision gain. `docs/features/people.md` records the
 *   full report and the (thin) label count. An observation below it always creates a new local
 *   cluster.
 * - [Config.DEFAULT_AMBIGUITY_MARGIN] = 0.04. When the best and second-best eligible clusters are
 *   this close, the assignment is still made (people must appear somewhere) but flagged for the
 *   one-at-a-time review queue, and the match is **quarantined**: it does not update the chosen
 *   cluster's centroid, exemplars or face set until the user resolves it.
 * - [Config.DEFAULT_AMBIGUITY_BAND] = 0.06. A best score this far *below* the match threshold is
 *   also flagged: it is a near-miss that a later, better vector could move. Such a face starts a
 *   new (not yet promotable) cluster; the flag enters the review queue only if that cluster later
 *   reaches `MIN_CLUSTER_FACES` and gets a person.
 *
 * Determinism:
 * - Observations are processed in a canonical order (quality, media, box, vector fingerprint,
 *   original index), so shuffling a batch does not change the grouping.
 * - A new key is a positive 63-bit FNV-1a hash of the founding normalized vector. Replaying the
 *   same vector therefore proposes the same key even before the catalog has stored it.
 * - Centroids are sums of normalized vectors, accumulated in canonical order and renormalized. Seed
 *   rows are sorted by face id so a replay produces bit-identical centroids.
 * - Ties between equal similarities are broken by the smaller cluster key.
 *
 * Constraints (Room's `face_constraints`, face -> person):
 * - A cannot-link always wins: a cluster whose person set contains that person is never eligible,
 *   and a re-observed face never stays in such a cluster. It creates/joins another cluster instead.
 * - A must-link forces the observation into the canonical cluster of that person. If no such
 *   cluster is seeded, a new cluster is created already pinned to that person.
 * - Seed clusters that share a must-linked person (or a face assignment) are joined to one
 *   canonical key by [ClusterResult.mergedClusterKeys]. Clusters with different vector dimensions
 *   are never joined: an old-model vector cannot constrain a new-model vector.
 *
 * Quality is used as a centroid weight (clamped to 0.1..1, 0.5 when absent) and as the first
 * canonical-order key, so a sharp frontal face founds a cluster before a blurry profile.
 *
 * This class makes no claim about real-photo clustering quality. It defines a reproducible
 * mechanism and the knobs to calibrate it.
 */
class OnlineFaceClusterer(private val config: Config = Config()) {

    /**
     * Matching and review thresholds. All are cosine similarities in -1..1.
     *
     * Tune these together against a labelled face set from the actual embedder; lowering
     * [matchThreshold] merges more aggressively, raising [ambiguityMargin] sends more matches to
     * review.
     */
    data class Config(
        val matchThreshold: Float = DEFAULT_MATCH_THRESHOLD,
        val ambiguityMargin: Float = DEFAULT_AMBIGUITY_MARGIN,
        val ambiguityBand: Float = DEFAULT_AMBIGUITY_BAND,
        val producer: String? = null,
    ) {
        init {
            require(matchThreshold in 0f..1f) { "matchThreshold must be in 0..1" }
            require(ambiguityMargin >= 0f) { "ambiguityMargin must be >= 0" }
            require(ambiguityBand >= 0f) { "ambiguityBand must be >= 0" }
        }

        companion object {
            const val DEFAULT_MATCH_THRESHOLD: Float = 0.45f
            const val DEFAULT_AMBIGUITY_MARGIN: Float = 0.04f
            const val DEFAULT_AMBIGUITY_BAND: Float = 0.06f

            /**
             * Strict nearest-exemplar rescue, separate from the centroid match threshold. 0.15
             * above the assignment threshold and 0.18 above the hardest observed impostor pair: a
             * blurred centroid can reject a face the person's best crop still matches decisively.
             */
            const val STRONG_EXEMPLAR_THRESHOLD: Float = 0.60f
            const val MAX_EXEMPLARS_PER_CLUSTER: Int = 24

            /** Weight for a seed/observation whose quality is absent or non-positive. */
            const val DEFAULT_QUALITY_WEIGHT: Float = 0.5f
        }
    }

    /**
     * Assigns [observations] to seeded or newly created local clusters.
     *
     * The returned assignments are in the same order as [observations]; one entry per observation,
     * including unclusterable rows (null embedding -> null key). Feed [ClusterResult.clusterKeys]
     * and [ClusterResult.ambiguous] straight into `FaceAnalysis`.
     *
     * [seeds] should be the existing face rows the catalog already knows about: at minimum the
     * current photo's rows, plus a bounded representative set from other clusters when clustering a
     * new photo. [reservedKeys] protects against key collision when the caller knows cluster ids
     * that are not present in [seeds].
     */
    fun cluster(
        observations: List<FaceObservation>,
        seeds: List<ClusterSeed> = emptyList(),
        constraints: List<FaceLinkConstraint> = emptyList(),
        reservedKeys: Set<Long> = emptySet(),
    ): ClusterResult {
        val links = LinkIndex.of(constraints)
        val usedKeys = HashSet<Long>(reservedKeys)
        seeds.mapTo(usedKeys) { it.clusterKey }

        val seeded = seedClusters(seeds, links)
        val joined = joinMustLinked(seeded)

        if (observations.isEmpty()) {
            return ClusterResult(emptyList(), joined.mergedKeys)
        }

        val results = arrayOfNulls<FaceAssignmentResult>(observations.size)
        val order = canonicalOrder(observations)
        val knownFaces = observations.filter { it.faceId != null }.groupBy { it.mediaId }
        val occupied = HashMap<Pair<Long, Long>, MutableList<FaceBox>>()
        for (seed in seeds) {
            val mediaId = seed.mediaId ?: continue
            val box = seed.box ?: continue
            val key = joined.mergedKeys[seed.clusterKey] ?: seed.clusterKey
            occupied.getOrPut(key to mediaId) { ArrayList() }.add(box)
        }
        fun record(cluster: WorkingCluster, observation: FaceObservation) {
            occupied
                .getOrPut(cluster.key to observation.mediaId) { ArrayList() }
                .add(observation.box)
        }

        for (index in order) {
            val observation = observations[index]
            val embedding = observation.embedding
            if (embedding == null) {
                results[index] = UNCLUSTERABLE
                continue
            }

            val observationFaceId = observation.faceId
            val must = observationFaceId?.let { links.must[it] }.orEmpty()
            val cannot = observationFaceId?.let { links.cannot[it] }.orEmpty()
            val weight = qualityWeight(observation.quality)

            // A re-observed face keeps its seeded cluster unless that would cross a cannot-link
            // or the vector space changed.
            var forced: WorkingCluster? = null
            var constrained = false
            if (observationFaceId != null) {
                val own =
                    joined.active.values.firstOrNull { cluster ->
                        cluster.dimension == embedding.dimension &&
                            observationFaceId in cluster.faceIds
                    }
                if (own != null && cannot.none { it in own.personIds }) forced = own
            }

            if (must.isNotEmpty()) {
                if (forced == null) {
                    forced =
                        joined.active.values
                            .filter { cluster ->
                                cluster.dimension == embedding.dimension &&
                                    must.any { it in cluster.personIds } &&
                                    cannot.none { it in cluster.personIds }
                            }
                            .minByOrNull { it.key }
                }
                if (forced != null) {
                    // The user's must-link is authoritative. Keep the cluster's person set pinned
                    // even when its vectors drift.
                    val pinned = forced
                    pinned.personIds.addAll(must - cannot)
                    constrained = true
                } else {
                    // No cluster for that person yet: start one already pinned to it.
                    val created =
                        createCluster(
                            embedding = embedding,
                            observation = observation,
                            persons = must - cannot,
                            active = joined.active,
                            usedKeys = usedKeys,
                        )
                    record(created, observation)
                    results[index] =
                        FaceAssignmentResult(
                            clusterKey = created.key,
                            ambiguous = false,
                            bestSimilarity = -1f,
                            secondSimilarity = -1f,
                            createdCluster = true,
                            constrained = true,
                        )
                    continue
                }
            }

            val forcedCluster = forced
            if (forcedCluster != null) {
                val alreadyRepresented =
                    observation.faceId != null && observation.faceId in forcedCluster.faceIds
                val similarity = dot(forcedCluster.unit, embedding)
                if (!alreadyRepresented) {
                    forcedCluster.add(embedding, weight)
                    observation.faceId?.let(forcedCluster.faceIds::add)
                }
                record(forcedCluster, observation)
                results[index] =
                    FaceAssignmentResult(
                        clusterKey = forcedCluster.key,
                        ambiguous = false,
                        bestSimilarity = similarity,
                        secondSimilarity = -1f,
                        createdCluster = false,
                        constrained = constrained,
                    )
                continue
            }

            var best: WorkingCluster? = null
            var bestSimilarity = -1f
            var secondSimilarity = -1f
            var nearest: WorkingCluster? = null
            var nearestSimilarity = -1f
            var secondNearestSimilarity = -1f
            for (cluster in joined.active.values) {
                if (cluster.dimension != embedding.dimension) continue
                if (cannot.any { it in cluster.personIds }) continue
                val distinctFaceInPhoto =
                    occupied[cluster.key to observation.mediaId].orEmpty().any {
                        it.iou(observation.box) <= FaceClusterKeys.BOX_MATCH_IOU
                    } ||
                        knownFaces[observation.mediaId].orEmpty().any {
                            it.faceId in cluster.faceIds &&
                                it.box.iou(observation.box) <= FaceClusterKeys.BOX_MATCH_IOU
                        }
                if (distinctFaceInPhoto) continue
                val similarity = dot(cluster.unit, embedding)
                val currentBest = best
                if (
                    currentBest == null ||
                        similarity > bestSimilarity ||
                        (similarity == bestSimilarity && cluster.key < currentBest.key)
                ) {
                    secondSimilarity = bestSimilarity
                    best = cluster
                    bestSimilarity = similarity
                } else if (similarity > secondSimilarity) {
                    secondSimilarity = similarity
                }
                val exemplarSimilarity = cluster.nearestExemplarSimilarity(embedding)
                if (exemplarSimilarity > nearestSimilarity) {
                    secondNearestSimilarity = nearestSimilarity
                    nearest = cluster
                    nearestSimilarity = exemplarSimilarity
                } else if (exemplarSimilarity > secondNearestSimilarity) {
                    secondNearestSimilarity = exemplarSimilarity
                }
            }

            // Centroid assignment stays at the calibrated threshold. A separate, deliberately
            // stricter nearest-exemplar rescue handles pose/age/lighting variance that diluted a
            // centroid without creating evidence for a new person. It still needs clear separation
            // from the runner-up, and never crosses a cannot-link.
            val centroidMatch =
                best
                    ?.takeIf { bestSimilarity >= config.matchThreshold }
                    ?.let {
                        Triple(it, bestSimilarity, secondSimilarity)
                    }
            val exemplarMatch =
                nearest
                    ?.takeIf {
                        nearestSimilarity >= Config.STRONG_EXEMPLAR_THRESHOLD &&
                            nearestSimilarity - secondNearestSimilarity >= config.ambiguityMargin
                    }
                    ?.let { Triple(it, nearestSimilarity, secondNearestSimilarity) }
            val matched = centroidMatch ?: exemplarMatch
            // A strong exemplar and the centroid can point to different people. Preserve the
            // suggestion for review, but neither collection should learn from that disagreement.
            val conflictingEvidence =
                centroidMatch != null &&
                    exemplarMatch != null &&
                    centroidMatch.first.key != exemplarMatch.first.key
            if (matched != null) {
                val (cluster, score, secondScore) = matched
                val ambiguous =
                    conflictingEvidence ||
                        ((score - secondScore) < config.ambiguityMargin &&
                            secondScore >= config.matchThreshold - config.ambiguityBand)
                // Ambiguity quarantine: the assignment is recorded (the face still appears with
                // its likely person and enters the one-at-a-time review queue), but the prototype
                // is not reinforced until the user resolves it. Adding the vector here would let a
                // face that is nearly equally close to two people move the winner's centroid and
                // exemplars, which is exactly the contamination the review flag is meant to avoid.
                // A newly created cluster is different: its founding vector is the only evidence it
                // has, so it is added by createCluster() and the promoted cluster stays flagged.
                if (!ambiguous) {
                    record(cluster, observation)
                    cluster.add(embedding, weight)
                    observation.faceId?.let(cluster.faceIds::add)
                }
                results[index] =
                    FaceAssignmentResult(
                        clusterKey = cluster.key,
                        ambiguous = ambiguous,
                        bestSimilarity = score,
                        secondSimilarity = secondScore,
                        createdCluster = false,
                        constrained = false,
                    )
            } else {
                val ambiguous = bestSimilarity >= config.matchThreshold - config.ambiguityBand
                val created =
                    createCluster(
                        embedding = embedding,
                        observation = observation,
                        persons = emptySet(),
                        active = joined.active,
                        usedKeys = usedKeys,
                    )
                record(created, observation)
                results[index] =
                    FaceAssignmentResult(
                        clusterKey = created.key,
                        ambiguous = ambiguous,
                        bestSimilarity = bestSimilarity,
                        secondSimilarity = secondSimilarity,
                        createdCluster = true,
                        constrained = false,
                    )
            }
        }

        return ClusterResult(results.map { requireNotNull(it) }, joined.mergedKeys)
    }

    private fun canonicalOrder(observations: List<FaceObservation>): List<Int> =
        observations.indices.sortedWith(
            compareByDescending<Int> { qualityWeight(observations[it].quality) }
                .thenBy { observations[it].mediaId }
                .thenBy { observations[it].box.top }
                .thenBy { observations[it].box.left }
                .thenBy { observations[it].box.bottom }
                .thenBy { observations[it].box.right }
                .thenBy { observations[it].embedding?.fingerprint ?: Long.MIN_VALUE }
                .thenBy { it }
        )

    private fun createCluster(
        embedding: FaceEmbedding,
        observation: FaceObservation,
        persons: Set<Long>,
        active: LinkedHashMap<Long, WorkingCluster>,
        usedKeys: MutableSet<Long>,
    ): WorkingCluster {
        var key = keyOf(embedding)
        while (key == 0L || key in usedKeys) key = nextKey(key)
        usedKeys += key
        val cluster =
            WorkingCluster.of(
                key = key,
                embedding = embedding,
                weight = qualityWeight(observation.quality),
                persons = persons,
                faces = listOfNotNull(observation.faceId),
            )
        active[key] = cluster
        return cluster
    }

    /** Seed rows grouped by their existing cluster key, independent of caller order. */
    private fun seedClusters(
        seeds: List<ClusterSeed>,
        links: LinkIndex,
    ): LinkedHashMap<Long, WorkingCluster> {
        val grouped = seeds.filter { it.clusterKey != 0L }.groupBy { it.clusterKey }
        val clusters = LinkedHashMap<Long, WorkingCluster>()
        for (key in grouped.keys.sorted()) {
            val group =
                grouped
                    .getValue(key)
                    .sortedWith(
                        compareBy<ClusterSeed> { it.faceId }.thenByDescending { it.quality }
                    )
            val dimension = group.first().embedding.dimension
            val persons = LinkedHashSet<Long>()
            val cannot = HashSet<Long>()

            for (seed in group) {
                if (seed.embedding.dimension != dimension) continue
                val seedCannot = links.cannot[seed.faceId].orEmpty()
                cannot += seedCannot
                seed.personId?.let { person ->
                    if (person !in seedCannot) persons += person
                }
                persons += links.must[seed.faceId].orEmpty()
            }
            persons -= cannot

            val cluster = WorkingCluster.empty(key, dimension)
            for (seed in group) {
                if (seed.embedding.dimension != dimension) continue
                cluster.add(seed.embedding, qualityWeight(seed.quality))
                cluster.faceIds += seed.faceId
            }
            cluster.personIds += persons
            clusters[key] = cluster
        }
        return clusters
    }

    /**
     * Joins seed clusters that share a person (same vector dimension only) and reports the
     * non-canonical -> canonical mapping. The smallest numeric key wins.
     */
    private fun joinMustLinked(clusters: Map<Long, WorkingCluster>): JoinedClusters {
        if (clusters.isEmpty()) return JoinedClusters(LinkedHashMap(), emptyMap())

        val parent = HashMap<Long, Long>()
        for (key in clusters.keys) parent[key] = key

        fun find(key: Long): Long {
            var current = key
            while (parent.getValue(current) != current) {
                current = parent.getValue(current)
            }
            var walk = key
            while (parent.getValue(walk) != walk) {
                val next = parent.getValue(walk)
                parent[walk] = current
                walk = next
            }
            return current
        }

        fun union(a: Long, b: Long) {
            val rootA = find(a)
            val rootB = find(b)
            if (rootA == rootB) return
            if (rootA < rootB) parent[rootB] = rootA else parent[rootA] = rootB
        }

        val byPersonAndDimension = HashMap<Long, MutableMap<Int, MutableList<Long>>>()
        for (cluster in clusters.values) {
            for (person in cluster.personIds) {
                byPersonAndDimension
                    .getOrPut(person) { HashMap() }
                    .getOrPut(cluster.dimension) { ArrayList() }
                    .add(cluster.key)
            }
        }
        for (dimensions in byPersonAndDimension.values) {
            for (keys in dimensions.values) {
                for (index in 1 until keys.size) union(keys[0], keys[index])
            }
        }

        val groups = LinkedHashMap<Long, MutableList<Long>>()
        for (key in clusters.keys.sorted()) {
            groups.getOrPut(find(key)) { ArrayList() }.add(key)
        }

        val active = LinkedHashMap<Long, WorkingCluster>()
        val mergedKeys = HashMap<Long, Long>()
        for (keys in groups.values) {
            val canonicalKey = keys.first()
            val canonical =
                WorkingCluster.empty(canonicalKey, clusters.getValue(canonicalKey).dimension)
            for (key in keys) canonical.absorb(clusters.getValue(key))
            active[canonicalKey] = canonical
            for (key in keys) {
                if (key != canonicalKey) mergedKeys[key] = canonicalKey
            }
        }
        return JoinedClusters(active, mergedKeys)
    }

    private fun keyOf(embedding: FaceEmbedding): Long {
        val key = embedding.fingerprint and Long.MAX_VALUE
        return faceProducerKey(if (key == 0L) 1L else key, config.producer)
    }

    private fun nextKey(start: Long): Long {
        val mixed = (start * FNV_PRIME) xor (start ushr 29)
        val key = mixed and Long.MAX_VALUE
        return if (key == 0L) 1L else key
    }

    private fun qualityWeight(quality: Float): Double =
        if (!quality.isFinite() || quality <= 0f) {
            Config.DEFAULT_QUALITY_WEIGHT.toDouble()
        } else {
            quality.coerceIn(0.1f, 1f).toDouble()
        }

    private class JoinedClusters(
        val active: LinkedHashMap<Long, WorkingCluster>,
        val mergedKeys: Map<Long, Long>,
    )

    private class WorkingCluster(
        val key: Long,
        val dimension: Int,
        private val sum: DoubleArray,
        private var weight: Double,
        var unit: FloatArray,
        val personIds: MutableSet<Long>,
        val faceIds: MutableSet<Long>,
    ) {
        private val exemplars = ArrayList<FaceEmbedding>(Config.MAX_EXEMPLARS_PER_CLUSTER)

        fun add(embedding: FaceEmbedding, weight: Double): WorkingCluster {
            embedding.accumulateInto(sum, weight)
            this.weight += weight
            unit = normalizeSum(sum)
            rememberExemplar(embedding)
            return this
        }

        fun nearestExemplarSimilarity(embedding: FaceEmbedding): Float {
            var best = -1f
            for (exemplar in exemplars) best = maxOf(best, dot(exemplar, embedding))
            return best
        }

        private fun rememberExemplar(embedding: FaceEmbedding) {
            if (exemplars.size >= Config.MAX_EXEMPLARS_PER_CLUSTER) return
            if (exemplars.any { it.fingerprint == embedding.fingerprint }) return
            exemplars += embedding
        }

        fun absorb(other: WorkingCluster) {
            require(dimension == other.dimension) {
                "cannot merge different face-vector dimensions"
            }
            for (index in sum.indices) sum[index] += other.sum[index]
            weight += other.weight
            unit = normalizeSum(sum)
            personIds += other.personIds
            faceIds += other.faceIds
            for (embedding in other.exemplars) rememberExemplar(embedding)
        }

        companion object {
            fun empty(key: Long, dimension: Int): WorkingCluster =
                WorkingCluster(
                    key = key,
                    dimension = dimension,
                    sum = DoubleArray(dimension),
                    weight = 0.0,
                    unit = FloatArray(dimension),
                    personIds = LinkedHashSet(),
                    faceIds = LinkedHashSet(),
                )

            fun of(
                key: Long,
                embedding: FaceEmbedding,
                weight: Double,
                persons: Set<Long>,
                faces: List<Long>,
            ): WorkingCluster =
                empty(key, embedding.dimension).apply {
                    add(embedding, weight)
                    personIds += persons
                    faceIds += faces
                }
        }
    }

    private class LinkIndex(
        val must: Map<Long, Set<Long>>,
        val cannot: Map<Long, Set<Long>>,
    ) {
        companion object {
            fun of(constraints: List<FaceLinkConstraint>): LinkIndex {
                val must = HashMap<Long, MutableSet<Long>>()
                val cannot = HashMap<Long, MutableSet<Long>>()
                for (constraint in constraints) {
                    val target = if (constraint.link == FaceLink.MustLink) must else cannot
                    target.getOrPut(constraint.faceId) { HashSet() }.add(constraint.personId)
                }
                return LinkIndex(must, cannot)
            }
        }
    }

    private companion object {
        val UNCLUSTERABLE =
            FaceAssignmentResult(
                clusterKey = null,
                ambiguous = false,
                bestSimilarity = -1f,
                secondSimilarity = -1f,
                createdCluster = false,
                constrained = false,
            )
    }
}

/**
 * One face observation from the runtime. [faceId] is set only when this observation re-describes an
 * existing catalog row (matched by overlap or supplied by a caller that already knows the row).
 */
data class FaceObservation(
    val mediaId: Long,
    val box: FaceBox,
    val embedding: FaceEmbedding?,
    val quality: Float = 0f,
    val faceId: Long? = null,
)

/** An existing face row used as the identity evidence for its cluster. */
data class ClusterSeed(
    val clusterKey: Long,
    val faceId: Long,
    val personId: Long? = null,
    val embedding: FaceEmbedding,
    val quality: Float = 0f,
    val mediaId: Long? = null,
    val box: FaceBox? = null,
)

/** User decisions, mirroring `face_constraints`: a face is (or is not) a person. */
enum class FaceLink {
    MustLink,
    CannotLink,
}

data class FaceLinkConstraint(val faceId: Long, val personId: Long, val link: FaceLink)

/** Normalized orthogonal box in displayed-image coordinates; only used for ordering and overlap. */
data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float
        get() = max(0f, right - left)

    val height: Float
        get() = max(0f, bottom - top)

    val area: Float
        get() = width * height

    fun iou(other: FaceBox): Float {
        val l = max(left, other.left)
        val t = max(top, other.top)
        val r = min(right, other.right)
        val b = min(bottom, other.bottom)
        val intersection = max(0f, r - l) * max(0f, b - t)
        val union = area + other.area - intersection
        return if (union <= 0f) 0f else intersection / union
    }
}

/**
 * A normalized identity vector. Construct from the runtime's int8 bytes or from floats; the
 * constructor normalizes and rejects zero / non-finite input.
 *
 * int8 is treated as signed per-dimension quantization, matching `ml-runtime.md` §15 (no per-vector
 * scale byte). If a future embedder adds a scale, apply it before calling [ofInt8].
 */
class FaceEmbedding
private constructor(
    private val unit: FloatArray,
    internal val fingerprint: Long,
) {
    val dimension: Int
        get() = unit.size

    internal fun component(index: Int): Float = unit[index]

    internal fun accumulateInto(target: DoubleArray, weight: Double) {
        require(target.size == unit.size) { "dimension mismatch" }
        for (index in unit.indices) target[index] += unit[index].toDouble() * weight
    }

    companion object {
        fun ofFloat(values: FloatArray): FaceEmbedding? {
            val unit = normalize(values) ?: return null
            return FaceEmbedding(unit, fingerprintOf(unit))
        }

        fun ofInt8(bytes: ByteArray): FaceEmbedding? {
            if (bytes.isEmpty()) return null
            val values = FloatArray(bytes.size) { bytes[it].toFloat() }
            val unit = normalize(values) ?: return null
            return FaceEmbedding(unit, fingerprintOf(unit))
        }

        private fun normalize(values: FloatArray): FloatArray? {
            if (values.isEmpty()) return null
            var sumSquares = 0.0
            for (value in values) {
                if (!value.isFinite()) return null
                sumSquares += value.toDouble() * value.toDouble()
            }
            if (sumSquares <= NORMALIZE_EPSILON) return null
            val inverse = (1.0 / sqrt(sumSquares)).toFloat()
            return FloatArray(values.size) { values[it] * inverse }
        }

        private fun fingerprintOf(unit: FloatArray): Long {
            var hash = FNV_OFFSET_BASIS
            hash = (hash xor unit.size.toLong()) * FNV_PRIME
            for (value in unit) {
                var bits = value.toRawBits()
                repeat(4) {
                    hash = (hash xor (bits and 0xFF).toLong()) * FNV_PRIME
                    bits = bits ushr 8
                }
            }
            return hash
        }
    }
}

/** One observation's result. [clusterKey] stays null when the runtime supplied no usable vector. */
data class FaceAssignmentResult(
    val clusterKey: Long?,
    val ambiguous: Boolean,
    val bestSimilarity: Float,
    val secondSimilarity: Float,
    val createdCluster: Boolean,
    val constrained: Boolean,
)

/**
 * Assignments aligned with the input observation list. [mergedClusterKeys] maps seed keys that were
 * joined by a shared person onto their canonical key; a catalog that wants a full visual merge
 * should re-point those rows, while new observations already use the canonical key.
 */
class ClusterResult(
    val assignments: List<FaceAssignmentResult>,
    val mergedClusterKeys: Map<Long, Long> = emptyMap(),
) {
    val clusterKeys: List<Long?>
        get() = assignments.map { it.clusterKey }

    val ambiguous: List<Boolean>
        get() = assignments.map { it.ambiguous }
}

/**
 * Adapter from the runtime's [FaceAnalysis] to the keys `CatalogPeopleRepository.ingest` consumes.
 *
 * This is pure: it performs no database access. The caller supplies the rows it already loaded.
 * [existingFaces] serves two purposes:
 * 1. same-media rows are matched by box overlap (IoU > [BOX_MATCH_IOU]) so a re-analysis inherits
 *    its `faceId` and therefore its must-link / cannot-link constraints;
 * 2. every row with a `cluster_id` and an embedding is a cluster seed, including rows from other
 *    photos. Cross-photo grouping depends on those seeds: a new photo has no same-media cluster
 *    rows, so an implementation that seeds only `facesIn(mediaId)` would create a fresh cluster per
 *    photo. Keep the seed set bounded (for example one to three best faces per cluster).
 *
 * `existingFaces` must contain every row of the current media (otherwise a re-analysis loses its
 * `faceId` and constraints) and may additionally contain representative rows from other clusters.
 *
 * Runtime-local `clusterKeys` are intentionally replaced: the catalog needs stable, collision-free
 * local keys. Runtime `ambiguous` flags are preserved and OR-ed with the computed flag.
 *
 * Integration inside `CatalogPeopleRepository.ingest`, after `existing` and `constraints` are
 * loaded (about four lines, no other change):
 * ```
 * val resolved = FaceClusterKeys.forAnalysis(
 *     analysis, existingFaces = seedFaces, constraints = constraints,
 * )
 * // then iterate resolved.faces / read resolved.clusterKeys / resolved.ambiguous
 * ```
 *
 * `seedFaces` must be the current photo's rows plus representative rows from other clusters; the
 * existing `dao.facesIn(media.id)` alone is not a cross-photo seed set.
 */
object FaceClusterKeys {
    const val BOX_MATCH_IOU: Float = 0.5f

    fun forAnalysis(
        analysis: FaceAnalysis,
        existingFaces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        reservedKeys: Set<Long> = emptySet(),
        clusterer: OnlineFaceClusterer =
            OnlineFaceClusterer(OnlineFaceClusterer.Config(producer = analysis.producer)),
    ): FaceAnalysis {
        val seeds =
            existingFaces
                .distinctBy { it.id }
                .mapNotNull { face ->
                    // Ambiguous rows are quarantined prototypes: they may be shown with a
                    // suggestion
                    // but must not seed (attract) a cluster until the user resolves them.
                    if (face.assignment !in 0..3 || face.ambiguous) return@mapNotNull null
                    if (
                        face.assignment < 2 &&
                            !PeopleFaceAdmission.canSeed(face.embeddingProducer, face.quality) &&
                            constraints.none {
                                it.faceId == face.id && it.kind == FaceConstraintEntity.MUST_LINK
                            }
                    )
                        return@mapNotNull null
                    val key = face.clusterId ?: return@mapNotNull null
                    val embedding =
                        face.embedding?.let { FaceEmbedding.ofInt8(it) } ?: return@mapNotNull null
                    ClusterSeed(
                        clusterKey = key,
                        faceId = face.id,
                        personId = face.personId,
                        embedding = embedding,
                        quality = face.quality ?: 0f,
                        mediaId = face.mediaId,
                        box = face.toFaceBox(),
                    )
                }
        val links = constraints.mapNotNull { it.toLink() }
        val sameMedia = existingFaces.filter { it.mediaId == analysis.mediaId.value }
        val observations =
            analysis.faces.map { detection ->
                FaceObservation(
                    mediaId = analysis.mediaId.value,
                    box = detection.box.toFaceBox(),
                    embedding =
                        detection.embedding
                            ?.takeIf {
                                PeopleFaceAdmission.canSeed(analysis.producer, detection.quality)
                            }
                            ?.let { FaceEmbedding.ofInt8(it) },
                    quality = detection.quality,
                    faceId = sameMedia.bestOverlap(detection.box)?.id,
                )
            }

        val result = clusterer.cluster(observations, seeds, links, reservedKeys)
        val ambiguous =
            result.assignments.mapIndexed { index, assignment ->
                assignment.ambiguous || analysis.ambiguous.getOrElse(index) { false }
            }
        return FaceAnalysis(
            mediaId = analysis.mediaId,
            faces = analysis.faces,
            clusterKeys = result.assignments.map { it.clusterKey },
            ambiguous = ambiguous,
            revision = analysis.revision,
            producer = analysis.producer,
        )
    }

    /**
     * Cluster a whole delivered batch against one shared seed set, then split the assignments back
     * into per-photo [FaceAnalysis] values. This is what lets people group across photos instead of
     * creating one cluster per face when a batch contains several photos.
     */
    fun forBatch(
        batch: List<FaceAnalysis>,
        existingFaces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        reservedKeys: Set<Long> = emptySet(),
        clusterer: OnlineFaceClusterer =
            OnlineFaceClusterer(
                OnlineFaceClusterer.Config(producer = batch.firstOrNull()?.producer)
            ),
    ): List<FaceAnalysis> {
        if (batch.isEmpty()) return batch
        val seeds =
            existingFaces
                .distinctBy { it.id }
                .mapNotNull { face ->
                    // Same quarantine as forAnalysis: an unresolved face is not a prototype.
                    if (face.assignment !in 0..3 || face.ambiguous) return@mapNotNull null
                    if (
                        face.assignment < 2 &&
                            !PeopleFaceAdmission.canSeed(face.embeddingProducer, face.quality) &&
                            constraints.none {
                                it.faceId == face.id && it.kind == FaceConstraintEntity.MUST_LINK
                            }
                    )
                        return@mapNotNull null
                    val key = face.clusterId ?: return@mapNotNull null
                    val embedding =
                        face.embedding?.let { FaceEmbedding.ofInt8(it) } ?: return@mapNotNull null
                    ClusterSeed(
                        clusterKey = key,
                        faceId = face.id,
                        personId = face.personId,
                        embedding = embedding,
                        quality = face.quality ?: 0f,
                        mediaId = face.mediaId,
                        box = face.toFaceBox(),
                    )
                }
        val links = constraints.mapNotNull { it.toLink() }
        val owners = ArrayList<Pair<Int, Int>>()
        val observations = ArrayList<FaceObservation>()
        batch.forEachIndexed { ai, analysis ->
            val sameMedia = existingFaces.filter { it.mediaId == analysis.mediaId.value }
            analysis.faces.forEachIndexed { fi, detection ->
                observations +=
                    FaceObservation(
                        mediaId = analysis.mediaId.value,
                        box = detection.box.toFaceBox(),
                        embedding =
                            detection.embedding
                                ?.takeIf {
                                    PeopleFaceAdmission.canSeed(
                                        analysis.producer,
                                        detection.quality,
                                    )
                                }
                                ?.let { FaceEmbedding.ofInt8(it) },
                        quality = detection.quality,
                        faceId = sameMedia.bestOverlap(detection.box)?.id,
                    )
                owners += ai to fi
            }
        }
        val result = clusterer.cluster(observations, seeds, links, reservedKeys)
        val keys = Array(batch.size) { MutableList<Long?>(batch[it].faces.size) { null } }
        val ambiguous = Array(batch.size) { BooleanArray(batch[it].faces.size) }
        result.assignments.forEachIndexed { index, assignment ->
            val (ai, fi) = owners[index]
            keys[ai][fi] = assignment.clusterKey
            ambiguous[ai][fi] = assignment.ambiguous || batch[ai].ambiguous.getOrElse(fi) { false }
        }
        return batch.mapIndexed { ai, analysis ->
            FaceAnalysis(
                mediaId = analysis.mediaId,
                faces = analysis.faces,
                clusterKeys = keys[ai],
                ambiguous = ambiguous[ai].toList(),
                revision = analysis.revision,
                producer = analysis.producer,
            )
        }
    }

    private fun FaceEntity.toFaceBox(): FaceBox = FaceBox(boxLeft, boxTop, boxRight, boxBottom)

    private fun NormBox.toFaceBox(): FaceBox = FaceBox(left, top, right, bottom)

    private fun List<FaceEntity>.bestOverlap(box: NormBox): FaceEntity? {
        var best: FaceEntity? = null
        var bestIou = BOX_MATCH_IOU
        for (face in this) {
            val iou = face.toFaceBox().iou(box.toFaceBox())
            if (iou > bestIou) {
                best = face
                bestIou = iou
            }
        }
        return best
    }

    private fun FaceConstraintEntity.toLink(): FaceLinkConstraint? =
        when (kind) {
            FaceConstraintEntity.MUST_LINK ->
                FaceLinkConstraint(faceId = faceId, personId = personId, link = FaceLink.MustLink)
            FaceConstraintEntity.CANNOT_LINK ->
                FaceLinkConstraint(
                    faceId = faceId,
                    personId = personId,
                    link = FaceLink.CannotLink,
                )
            else -> null
        }
}

// ---- vector math -----------------------------------------------------------------------------

private const val FNV_OFFSET_BASIS = -3750763034362895579L
private const val FNV_PRIME = 1099511628211L
private const val NORMALIZE_EPSILON = 1e-12
private const val CENTROID_EPSILON = 1e-18

private fun normalizeSum(sum: DoubleArray): FloatArray {
    var sumSquares = 0.0
    for (value in sum) sumSquares += value * value
    if (sumSquares <= CENTROID_EPSILON) return FloatArray(sum.size)
    val inverse = (1.0 / sqrt(sumSquares)).toFloat()
    return FloatArray(sum.size) { (sum[it] * inverse).toFloat() }
}

private fun dot(a: FaceEmbedding, b: FaceEmbedding): Float {
    var sum = 0f
    for (i in 0 until minOf(a.dimension, b.dimension)) sum += a.component(i) * b.component(i)
    return sum
}

private fun dot(unit: FloatArray, embedding: FaceEmbedding): Float {
    if (unit.size != embedding.dimension) return 0f
    var sum = 0.0
    for (index in unit.indices) {
        sum += unit[index].toDouble() * embedding.component(index).toDouble()
    }
    return sum.coerceIn(-1.0, 1.0).toFloat()
}

/** Producer identity namespaces local keys even when two models emit byte-identical vectors. */
internal fun faceProducerKey(key: Long, producer: String?): Long {
    if (producer == null) return key
    val salt =
        producer.fold(0x6eed0e9da4d94a4fL) { hash, c ->
            (hash xor c.code.toLong()) * 1099511628211L
        }
    return ((key xor salt) and Long.MAX_VALUE).coerceAtLeast(1)
}
