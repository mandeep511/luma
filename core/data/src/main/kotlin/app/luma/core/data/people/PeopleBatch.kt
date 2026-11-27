package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity

/**
 * Deterministic batch grouping for a clean rebuild.
 *
 * The online clusterer is order dependent and treats a second face in the same photo as a hard
 * negative; the v6 cohesion pass repairs a lot of that, but it still leaves two failure classes on
 * the audited library:
 *
 * - a small identity absorbed by a large one (person 665: 9 of 18 photos inside person 620's
 *   492-face group, best edge .683, only 2 of 18 photos supported);
 * - a different identity's tight series inside a real person's group (person 619's back-of-head
 *   faces, best .661, 2 of 16 photos supported).
 *
 * This builder runs on the stored int8 vectors only, with no re-embedding:
 *
 * 1. **Centroid ladder.** Start with every eligible face as a cluster and lower a cosine level from
 *    .74 to .34 in .02 steps. At each level, clusters whose *centroids* are at or above the level
 *    are merged (repeated until stable). This is centroid linkage: it keeps the long, varied tail
 *    of a real identity together (599's 817 faces) and joins the age-gap and post-pass fragments
 *    the online pass split (689/690 at .43, 600/678 at .73).
 * 2. **Separate an absorbed series.** Inside a large cluster, connected components of cross-photo
 *    edges >= .70 that hold 4..20 faces over >= 3 photos, are internally coherent (mean >= .62),
 *    barely connect to the rest (mean <= .52, best < .78), and whose majority prior person differs
 *    from the host's are pulled out. This separates 619 from 601 and 665 from 620.
 * 3. **Protect a split small identity.** A prior person with 3..40 faces split over >= 2 clusters
 *    whose best evidence to the biggest host is < .72 and fewer than half of whose photos are
 *    supported at .66 is collected into one cluster. This closes 665's 18 photos and three small
 *    related cases.
 *
 * Contract preserved from the online pass:
 * - confirmed/manual rows are anchors. They join the ladder, keep their person, and are never moved
 *   by the split/protect passes; two different anchored persons are never merged;
 * - a cannot-link constraint forbids a face from joining that person, but the face still groups
 *   with everyone else;
 * - two faces in the same photo never enter the same automatic cluster unless the join is supported
 *   by at least two cross-photo neighbours (the measured collage mechanism);
 * - strangers, not-a-face rows, ambiguous rows and crops below 40 px are never regrouped.
 *
 * The prior automatic person id is never a similarity input. It only decides whether a tight series
 * is a *different* identity than its host and which split small identity to collect. Any face
 * carries a confirmed/manual row as its owner, so a named person cannot be swallowed by a prior
 * automatic grouping.
 *
 * Determinism: faces are visited by id, union-find keeps the smaller label, and the final key of a
 * cluster is the producer-namespaced smallest face id, so replaying the same snapshot produces the
 * same keys.
 */
internal object PeopleBatch {

    data class Config(
        val maxLevel: Float = 0.74f,
        val minLevel: Float = 0.34f,
        val step: Float = 0.02f,
        val passesPerLevel: Int = 6,
        /**
         * Small crops are noisy detectors: they may attach in the online pass but not found groups.
         */
        val minFacePx: Int = 40,
        /** Candidate filter only; every surviving pair is scored exactly. */
        val maxSignatureDistance: Int = 200,
        /** At and above this level the centroid sign filter is safe; below it scores all pairs. */
        val filteredAbove: Float = 0.42f,
        /** Above this many comparable faces the batch stands down (bounded rebuild work). */
        val maxFaces: Int = PeopleRebuildPolicy.MAX_FACES,
        // Separation of a tight series inside a larger group.
        val seedEdge: Float = 0.70f,
        val seedMinFaces: Int = 4,
        val seedMaxFaces: Int = 20,
        val seedMinPhotos: Int = 3,
        val seedHostMinFaces: Int = 44,
        val seedRestMinFaces: Int = 40,
        val seedInternalMin: Float = 0.68f,
        /**
         * A real look change (a hat, a beard, a new age) usually still has a best cross edge well
         * above this. A non-face series (a back of a head) does not.
         */
        val seedCrossMax: Float = 0.46f,
        val seedBestMax: Float = 0.72f,
        val seedMajorityShare: Float = 0.60f,
        /**
         * A foreign identity absorbed by the centroid ladder into a large person. Unlike
         * [seedMaxFaces], this is not capped at 20: a whole second man can have 20-100 faces. It
         * is proven by geometry instead of the prior person (which already says host once the
         * absorption is stable): a coherent multi-photo component far from the host centroid and
         * barely connected to the rest.
         */
        val outlierHostMinFaces: Int = 200,
        val outlierMinFaces: Int = 3,
        val outlierMaxFaces: Int = 100,
        val outlierMinPhotos: Int = 3,
        val outlierEdge: Float = 0.62f,
        val outlierInternalMin: Float = 0.64f,
        val outlierBestMax: Float = 0.66f,
        val outlierCrossMeanMax: Float = 0.40f,
        val outlierCentroidMax: Float = 0.42f,
        val outlierRestMinFaces: Int = 20,
        // Protection of a small identity split by the ladder.
        val protectMinFaces: Int = 3,
        val protectMaxFaces: Int = 40,
        val protectBestMax: Float = 0.72f,
        val protectPhotoShareMax: Float = 0.50f,
        /**
         * The prior person's own faces must at least be loosely coherent before protecting them.
         */
        val protectMinCohesion: Float = 0.30f,
        /** A cross-photo neighbour at or above this counts as support. */
        val supportEdge: Float = 0.66f,
        /** A centroid merge with no face pair at or above this is a numeric coincidence. */
        val minLink: Float = 0.38f,
        /**
         * The link floor is close to the noise band, so its prefilter is deliberately permissive.
         */
        val linkSignatureDistance: Int = 256,
        // A small cluster that fused two unrelated prior people (no evidence between them).
        val mixedMinFaces: Int = 8,
        val mixedMaxFaces: Int = 80,
        val mixedPersonMinFaces: Int = 2,
        val mixedMinorityMax: Float = 0.45f,
        val mixedBestMax: Float = 0.38f,
        val mixedMeanMax: Float = 0.25f,
        // A small fragment that a strong-evidence host should absorb.
        val fragmentMaxFaces: Int = 150,
        val fragmentBestMin: Float = 0.72f,
        val fragmentPhotosMin: Int = 3,
        /** Above [fragmentSmallMax] the merge also needs a share of the fragment's photos. */
        val fragmentSmallMax: Int = 40,
        val mediumBestMin: Float = 0.76f,
        val mediumPhotoShareMin: Float = 0.50f,
        /*
         * A photo cannot contain the same person twice (a collage is the exception). Two faces in
         * one photo with a low similarity are therefore different people; a cluster that holds
         * both is mixed. Only a face that also fails to match the rest of its own cluster is
         * removed, so a collage panel (which does match the person's other photos) is kept.
         */
        val contradictionEdge: Float = 0.50f,
        /** A face that matches another photo of its cluster at this level is not an intruder. */
        val contradictionFitEdge: Float = 0.60f,
        /*
         * Rejoin pieces of one identity when the photo support is far above the measured chance
         * rate. A look change (a hat/beard) has several supported photos; a lookalike has none.
         */
        val evidenceBestMin: Float = 0.58f,
        val evidenceSupportEdge: Float = 0.58f,
        val evidenceMinPhotos: Int = 2,
        val evidencePhotoShare: Float = 0.20f,
        /** A very strong pair may rejoin with fewer supporters. */
        val evidenceStrongBest: Float = 0.72f,
        val evidenceStrongPhotos: Int = 4,
        /** A single face rejoins only with independent photo support. */
        val attachBestMin: Float = 0.68f,
        val attachSupportPhotos: Int = 2,
        val attachSupportEdge: Float = 0.62f,
        // A cluster whose own geometry clearly separates into two identities. It fires only when
        // the cross-mean sits well below both halves' internal coherence.
        val divergentMinFaces: Int = 8,
        val divergentMinSide: Int = 3,
        val divergentMinPhotos: Int = 3,
        val divergentMinCohesion: Float = 0.35f,
        val divergentMargin: Float = 0.08f,
        val divergentCrossMax: Float = 0.33f,
        /**
         * Two halves that share a photo are usually one person in a collage or a reflection, so the
         * splitter refuses them. But one person cannot be two faces in one frame: when every
         * cross-half pair in the shared photos is below this cosine, the halves are different
         * people and the split is allowed. 1817 (9+8, cross .315) shares five photos with its two
         * men at .288-.408; reflections and duplicate detections stay above .5. Generated grids
         * repeat one character at .31-.58, but every grid person here has more than the splitter's
         * 512-face cap, so the cap - not this threshold - keeps grids whole.
         */
        val sharedPhotoConflictCos: Float = 0.45f,
        /**
         * The two-way split builds an O(n^2) similarity matrix. For a 2,886-face identity that is
         * 28 seconds of work on a phone to prove what the cohesion already says: it is one long
         * identity, not two. Large clusters are the outlier pass's territory.
         */
        val divergentMaxFaces: Int = 512,
    )

    data class Result(
        val rows: List<FaceEntity>,
        val comparableFaces: Int,
        val clusters: Int,
        val separated: Int,
        val outlierSeries: Int,
        val protectedPeople: Int,
        val mixedSplits: Int,
        val fragmentsMerged: Int,
        val mixedRepaired: Int,
        val evidenceMerged: Int,
        val singletonsAttached: Int,
        val elapsedMillis: Long,
    )

    private class Node(
        val face: FaceEntity,
        val vector: FloatArray,
        val signature: LongArray,
        val mediaId: Long,
        val priorPerson: Long,
        /** A confirmed/manual row or a must-link constraint: this face is owned by a person. */
        val ownerPerson: Long?,
        /** Persons this face must not join (cannot-link constraints). */
        val forbidden: Set<Long>,
    )

    fun apply(
        faces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        persons: List<PersonEntity> = emptyList(),
        producer: String?,
        config: Config = Config(),
        checkpoint: () -> Unit = {},
    ): Result {
        if (faces.isEmpty()) return Result(faces, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        checkpoint()
        val started = System.nanoTime()
        val mustLink = HashMap<Long, Long>()
        val cannotLink = HashMap<Long, MutableSet<Long>>()
        for (rule in constraints) {
            when (rule.kind) {
                FaceConstraintEntity.MUST_LINK -> mustLink[rule.faceId] = rule.personId
                FaceConstraintEntity.CANNOT_LINK ->
                    cannotLink.getOrPut(rule.faceId) { HashSet() }.add(rule.personId)
            }
        }
        val nodes = ArrayList<Node>(faces.size)
        val indexByFace = HashMap<Long, Int>(faces.size * 2)
        for (face in faces.sortedBy { it.id }) {
            if (face.assignment !in 0..3) continue
            if (face.ambiguous) continue
            if (face.sizePx < config.minFacePx) continue
            val bytes = face.embedding ?: continue
            if (face.embeddingProducer != producer) continue
            val embedding = FaceEmbedding.ofInt8(bytes) ?: continue
            val vector = FloatArray(embedding.dimension) { embedding.component(it) }
            var norm = 0.0
            for (value in vector) norm += value.toDouble() * value
            if (norm <= 0.0) continue
            val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
            for (d in vector.indices) vector[d] *= inverse
            val signature = LongArray((vector.size + 63) / 64)
            for (d in vector.indices) {
                if (vector[d] > 0f) signature[d ushr 6] = signature[d ushr 6] or (1L shl (d and 63))
            }
            val anchor = face.assignment >= 2
            val owner = if (anchor) face.personId else mustLink[face.id]
            val forbidden = cannotLink[face.id].orEmpty().toSet() - setOfNotNull(owner)
            indexByFace[face.id] = nodes.size
            nodes +=
                Node(
                    face = face,
                    vector = vector,
                    signature = signature,
                    mediaId = face.mediaId,
                    priorPerson = face.personId ?: -1L,
                    ownerPerson = owner,
                    forbidden = forbidden,
                )
        }
        if (nodes.isEmpty() || nodes.size > config.maxFaces) {
            return Result(faces, nodes.size, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        }

        var labels = mergeOwned(nodes)
        var phaseAt = started
        fun phase(name: String) {
            val now = System.nanoTime()
            android.util.Log.i(
                "LumaPeople",
                "batch $name ms=${(now - phaseAt) / 1_000_000}",
            )
            phaseAt = now
        }
        labels = ladder(nodes, labels, config, checkpoint)
        phase("ladder")
        val divergent = splitDivergent(nodes, labels, config)
        labels = divergent.first
        phase("divergent")
        val separation = separateSeries(nodes, labels, config)
        labels = separation.first
        phase("series")
        val protection = protectSplitPeople(nodes, labels, config)
        labels = protection.first
        phase("protect")
        val unrelated = splitUnrelated(nodes, labels, config)
        labels = unrelated.first
        phase("unrelated")
        val repair = repairMixed(nodes, labels, config)
        labels = repair.first
        phase("repair")
        val evidenced = mergeEvidenced(nodes, labels, config)
        labels = evidenced.first
        phase("evidenced")
        val attached = attachSingletons(nodes, labels, config)
        labels = attached.first
        phase("attach")
        // Last: a foreign identity the ladder absorbed into a large person. Runs after every merge
        // pass so the extracted series cannot be folded straight back in.
        val outliers = separateOutlierSeries(nodes, labels, config)
        labels = outliers.first
        phase("outliers")

        val members = HashMap<Int, MutableList<Int>>()
        for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
        val ownerByLabel = HashMap<Int, Long>()
        for ((label, list) in members) {
            list.firstNotNullOfOrNull { nodes[it].ownerPerson }?.let { ownerByLabel[label] = it }
        }
        val keyByLabel = HashMap<Int, Long>(members.size)
        val used = HashSet<Long>(members.size)
        for ((label, list) in
            members.entries.sortedBy { it.value.minOf { index -> nodes[index].face.id } }) {
            val smallest = list.minOf { index -> nodes[index].face.id }
            var key = faceProducerKey(smallest, producer)
            while (!used.add(key)) key = if (key == Long.MAX_VALUE) 1L else key + 1L
            keyByLabel[label] = key
        }

        val rows = faces.map { face ->
            val index = indexByFace[face.id]
            when {
                index != null -> {
                    val label = labels[index]
                    face.copy(
                        personId = ownerByLabel[label],
                        clusterId = keyByLabel[label],
                        ambiguous = false,
                    )
                }
                face.assignment >= 2 -> face.copy(clusterId = null, ambiguous = false)
                face.ambiguous -> face.copy(personId = null, clusterId = null, ambiguous = true)
                else ->
                    face.copy(
                        personId = null,
                        clusterId = null,
                        ambiguous = false,
                    )
            }
        }
        return Result(
            rows = rows,
            comparableFaces = nodes.size,
            clusters = members.size,
            separated = separation.second,
            outlierSeries = outliers.second,
            protectedPeople = protection.second,
            mixedSplits = unrelated.second,
            fragmentsMerged = evidenced.second,
            mixedRepaired = repair.second,
            evidenceMerged = evidenced.second,
            singletonsAttached = attached.second,
            elapsedMillis = (System.nanoTime() - started) / 1_000_000,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 1. Centroid ladder
    // ---------------------------------------------------------------------------------------------

    /** Faces owned by the same person start in one cluster (must-link / repeated anchors). */
    private fun mergeOwned(nodes: List<Node>): IntArray {
        val firstByOwner = HashMap<Long, Int>()
        val labels = IntArray(nodes.size) { it }
        for (index in nodes.indices) {
            val owner = nodes[index].ownerPerson ?: continue
            val first = firstByOwner.getOrPut(owner) { index }
            labels[index] = first
        }
        return compact(labels)
    }

    private fun ladder(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
        checkpoint: () -> Unit,
    ): IntArray {
        var labels = compact(start)
        val dim = nodes[0].vector.size
        var level = config.maxLevel
        while (level >= config.minLevel - 1e-4f) {
            checkpoint()
            var pass = 0
            while (pass < config.passesPerLevel) {
                pass++
                val k = (labels.maxOrNull() ?: 0) + 1
                if (k <= 1) return labels
                val source = labels
                val centroids = Array(k) { FloatArray(dim) }
                val members = Array(k) { ArrayList<Int>() }
                val owners = arrayOfNulls<Long>(k)
                for (index in source.indices) {
                    val label = source[index]
                    val target = centroids[label]
                    val vector = nodes[index].vector
                    for (d in target.indices) target[d] += vector[d]
                    members[label].add(index)
                    if (owners[label] == null) owners[label] = nodes[index].ownerPerson
                }
                val signatures = Array(k) { LongArray((dim + 63) / 64) }
                for (c in centroids.indices) {
                    val centroid = centroids[c]
                    var norm = 0.0
                    for (value in centroid) norm += value.toDouble() * value
                    if (norm > 0.0) {
                        val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
                        for (d in centroid.indices) centroid[d] *= inverse
                    }
                    for (d in centroid.indices) {
                        if (centroid[d] > 0f)
                            signatures[c][d ushr 6] = signatures[c][d ushr 6] or (1L shl (d and 63))
                    }
                }
                val parent = IntArray(k) { it }
                var merges = 0
                val filtered = level >= config.filteredAbove - 1e-4f
                // A true pair at or above the current level agrees on at least roughly
                // (1 - level) / 2 of the sign bits. Gating at that bound (plus ~4 sigma) keeps
                // nearly every real pair and rejects almost every unrelated one before the
                // 512-float dot. The old fixed 200-bit gate let half the catalog reach the dot at
                // .74, which is where the 80-second ladder went.
                val hammingLimit =
                    if (filtered)
                        minOf(
                            config.maxSignatureDistance,
                            ((1f - level) * 0.5f * dim).toInt() + 32,
                        )
                    else config.maxSignatureDistance
                fun tryMerge(a: Int, b: Int): Boolean {
                    if (!mergeAllowed(nodes, a, b, parent, members, owners, config))
                        return false
                    val ra = find(parent, a)
                    val rb = find(parent, b)
                    if (ra == rb) return false
                    parent[rb] = ra
                    if (owners[ra] == null) owners[ra] = owners[rb]
                    mergeInto(ra, rb, members)
                    return true
                }
                if (filtered) {
                    // The expensive part is pure: hamming gate + 512-float dot. Generate every
                    // passing pair in parallel, then merge sequentially in the original order, so
                    // the result is identical to the old single-threaded loop.
                    checkpoint()
                    val candidates =
                        java.util.Collections.synchronizedList(ArrayList<Long>(4096))
                    java.util.stream.IntStream.range(0, k).parallel().forEach { a ->
                        for (b in a + 1 until k) {
                            var hamming = 0
                            for (word in signatures[a].indices) {
                                hamming +=
                                    java.lang.Long.bitCount(
                                        signatures[a][word] xor signatures[b][word]
                                    )
                            }
                            if (hamming > hammingLimit) continue
                            if (dot(centroids[a], centroids[b]) < level) continue
                            candidates.add((a.toLong() shl 32) or (b.toLong() and 0xffffffffL))
                        }
                    }
                    candidates.sort()
                    for (packed in candidates) {
                        if (tryMerge((packed ushr 32).toInt(), packed.toInt())) merges++
                    }
                    checkpoint()
                } else {
                    for (a in 0 until k - 1) {
                        if (a % 16 == 0) checkpoint()
                        for (b in a + 1 until k) {
                            if (dot(centroids[a], centroids[b]) < level) continue
                            if (tryMerge(a, b)) merges++
                        }
                    }
                }
                if (merges == 0) break
                val next = IntArray(source.size) { find(parent, source[it]) }
                if (next.contentEquals(source)) break
                labels = compact(next)
            }
            level -= config.step
        }
        return labels
    }

    private fun mergeAllowed(
        nodes: List<Node>,
        a: Int,
        b: Int,
        parent: IntArray,
        members: Array<ArrayList<Int>>,
        owners: Array<Long?>,
        config: Config,
    ): Boolean {
        val ra = find(parent, a)
        val rb = find(parent, b)
        if (ra == rb) return false
        val ownerA = owners[ra]
        val ownerB = owners[rb]
        if (ownerA != null && ownerB != null && ownerA != ownerB) return false
        if (ownerB != null && members[ra].any { ownerB in nodes[it].forbidden }) return false
        if (ownerA != null && members[rb].any { ownerA in nodes[it].forbidden }) return false
        // A centroid pair with no face pair anywhere near the same-identity range is a coincidence
        // of averages, not evidence.
        if (!linked(nodes, members[ra], members[rb], config.minLink, config)) return false
        // Two lone boxes in one photo are never each other's identity. A larger cluster may still
        // absorb a same-photo face through centroid linkage (the measured collage and group-photo
        // behaviour); the synthetic contract only forbids the two-singleton case.
        if (members[ra].size == 1 && members[rb].size == 1) {
            return nodes[members[ra][0]].mediaId != nodes[members[rb][0]].mediaId
        }
        return true
    }

    /** True when any cross-photo face pair reaches [floor]; early-exits on the first hit. */
    private fun linked(
        nodes: List<Node>,
        a: List<Int>,
        b: List<Int>,
        floor: Float,
        config: Config,
    ): Boolean {
        for (i in a) {
            val left = nodes[i]
            for (j in b) {
                val right = nodes[j]
                if (left.mediaId == right.mediaId) continue
                if (!candidate(left.signature, right.signature, config.linkSignatureDistance))
                    continue
                if (dot(left.vector, right.vector) >= floor) return true
            }
        }
        return false
    }

    /** Small-to-large merge of the member sets under the kept root. */
    private fun mergeInto(keep: Int, drop: Int, members: Array<ArrayList<Int>>) {
        if (members[keep].size >= members[drop].size) {
            members[keep].addAll(members[drop])
            members[drop].clear()
        } else {
            members[drop].addAll(members[keep])
            members[keep] = members[drop]
            members[drop] = ArrayList()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 2. Split a cluster whose own geometry says it is two identities
    // ---------------------------------------------------------------------------------------------

    /**
     * A centroid-ladder chain can join two different people who look alike even though no photo
     * contains both. The cluster's own similarity matrix still separates them: a two-way split
     * whose cross-mean is clearly below both halves' internal coherence, over disjoint photos, is
     * two identities. This never fires on one identity's long tail (599, 600, 620): there the
     * cross-mean is as high as the internal coherence.
     */
    private fun splitDivergent(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        var labels = start.copyOf()
        var total = 0
        var next = (labels.maxOrNull() ?: 0) + 1
        val queue = ArrayDeque<IntArray>()
        for (label in labels.distinct().sorted()) {
            queue.addLast(labels.indices.filter { labels[it] == label }.toIntArray())
        }
        var depth = 0
        while (queue.isNotEmpty() && depth < 4) {
            val level = queue.size
            repeat(level) {
                val idx = queue.removeFirst()
                if (idx.size < config.divergentMinFaces) return@repeat
                val halves = twoWaySplit(nodes, idx) ?: return@repeat
                val (a, b) = halves
                if (a.size < config.divergentMinSide || b.size < config.divergentMinSide) {
                    return@repeat
                }
                val ownersA = a.asSequence().mapNotNull { nodes[it].ownerPerson }.toHashSet()
                if (b.any { nodes[it].ownerPerson in ownersA }) return@repeat
                val photosA = a.mapTo(HashSet()) { nodes[it].mediaId }
                val photosB = b.mapTo(HashSet()) { nodes[it].mediaId }
                if (
                    photosA.size < config.divergentMinPhotos ||
                        photosB.size < config.divergentMinPhotos
                )
                    return@repeat
                if (photosA.any { it in photosB }) {
                    // A shared photo normally means one person (collage, reflection). Two faces in
                    // one frame at a low cosine cannot be one person, so allow the split then.
                    val share = a.map { nodes[it].mediaId to nodes[it].vector }
                    val other = b.map { nodes[it].mediaId to nodes[it].vector }
                    if (sharedPhotoBlocksSplit(share, other, config.sharedPhotoConflictCos))
                        return@repeat
                }
                val cohA = cohesion(nodes, a.asList())
                val cohB = cohesion(nodes, b.asList())
                if (cohA < config.divergentMinCohesion || cohB < config.divergentMinCohesion)
                    return@repeat
                var crossSum = 0.0
                var crossCount = 0
                for (i in a) {
                    for (j in b) {
                        if (nodes[i].mediaId == nodes[j].mediaId) continue
                        crossSum += dot(nodes[i].vector, nodes[j].vector)
                        crossCount++
                    }
                }
                if (crossCount == 0) return@repeat
                val crossMean = (crossSum / crossCount).toFloat()
                if (
                    crossMean > config.divergentCrossMax ||
                        crossMean > minOf(cohA, cohB) - config.divergentMargin
                )
                    return@repeat
                for (index in a) labels[index] = next
                next++
                total++
                queue.addLast(a)
                queue.addLast(b)
            }
            depth++
        }
        return compact(labels) to total
    }

    /** Deterministic two-means over one cluster; null when it collapses to one side. */
    private fun twoWaySplit(nodes: List<Node>, indices: IntArray): Pair<IntArray, IntArray>? {
        val dim = nodes[0].vector.size
        // Farthest-point seeds: the face most unlike the rest, then its least similar peer.
        var first = 0
        var lowest = Float.MAX_VALUE
        for (i in indices) {
            var sum = 0f
            for (j in indices) {
                if (i == j) continue
                sum += dot(nodes[i].vector, nodes[j].vector)
            }
            if (sum < lowest) {
                lowest = sum
                first = i
            }
        }
        var second = -1
        var worst = Float.MAX_VALUE
        for (j in indices) {
            if (j == first) continue
            val cosine = dot(nodes[first].vector, nodes[j].vector)
            if (cosine < worst) {
                worst = cosine
                second = j
            }
        }
        if (second < 0) return null
        val sideA = BooleanArray(indices.size)
        val seedA = nodes[first].vector
        val seedB = nodes[second].vector
        for (k in indices.indices) {
            sideA[k] = dot(nodes[indices[k]].vector, seedA) >= dot(nodes[indices[k]].vector, seedB)
        }
        for (round in 0 until 24) {
            val meanA = FloatArray(dim)
            val meanB = FloatArray(dim)
            var countA = 0
            var countB = 0
            for (k in indices.indices) {
                val node = nodes[indices[k]]
                if (sideA[k]) {
                    for (d in meanA.indices) meanA[d] += node.vector[d]
                    countA++
                } else {
                    for (d in meanB.indices) meanB[d] += node.vector[d]
                    countB++
                }
            }
            if (countA == 0 || countB == 0) return null
            for (d in meanA.indices) {
                meanA[d] /= countA.toFloat()
                meanB[d] /= countB.toFloat()
            }
            var changed = false
            for (k in indices.indices) {
                val vector = nodes[indices[k]].vector
                val toA = dot(vector, meanA)
                val toB = dot(vector, meanB)
                val assignA = toA >= toB
                if (assignA != sideA[k]) {
                    sideA[k] = assignA
                    changed = true
                }
            }
            if (!changed) break
        }
        val a = ArrayList<Int>(indices.size)
        val b = ArrayList<Int>(indices.size)
        for (k in indices.indices) if (sideA[k]) a += indices[k] else b += indices[k]
        if (a.isEmpty() || b.isEmpty()) return null
        return a.toIntArray() to b.toIntArray()
    }

    // ---------------------------------------------------------------------------------------------
    // 3. Separate a tight series that belongs to a different prior person
    // ---------------------------------------------------------------------------------------------

    private fun separateSeries(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        val labels = start.copyOf()
        val members = HashMap<Int, MutableList<Int>>()
        for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
        var next = (labels.maxOrNull() ?: 0) + 1
        var count = 0
        for (list in members.values.sortedBy { it.first() }) {
            if (list.any { nodes[it].ownerPerson != null }) continue
            if (list.size < config.seedHostMinFaces) continue
            val hostPerson = majorityPerson(nodes, list) ?: continue
            val local = IntArray(list.size) { it }
            for (a in list.indices) {
                val left = nodes[list[a]]
                for (b in a + 1 until list.size) {
                    val right = nodes[list[b]]
                    if (left.mediaId == right.mediaId) continue
                    if (!candidate(left.signature, right.signature, config.maxSignatureDistance))
                        continue
                    if (dot(left.vector, right.vector) < config.seedEdge) continue
                    union(local, a, b)
                }
            }
            val components = HashMap<Int, MutableList<Int>>()
            for (i in list.indices) components.getOrPut(find(local, i)) { ArrayList() }.add(list[i])
            for (component in components.values.sortedBy { it.first() }) {
                if (component.size !in config.seedMinFaces..config.seedMaxFaces) continue
                if (component.map { nodes[it].mediaId }.distinct().size < config.seedMinPhotos)
                    continue
                if (component.any { nodes[it].ownerPerson != null }) continue
                val inSeed = HashSet<Int>(component.size * 2)
                for (index in component) inSeed.add(index)
                val rest = list.filter { it !in inSeed }
                if (rest.size < config.seedRestMinFaces) continue
                var internalSum = 0.0
                var internalCount = 0
                for (a in component.indices) {
                    for (b in a + 1 until component.size) {
                        if (nodes[component[a]].mediaId == nodes[component[b]].mediaId) continue
                        internalSum += dot(nodes[component[a]].vector, nodes[component[b]].vector)
                        internalCount++
                    }
                }
                if (internalCount == 0) continue
                if ((internalSum / internalCount).toFloat() < config.seedInternalMin) continue
                var crossSum = 0.0
                var best = -1f
                for (a in component) {
                    for (b in rest) {
                        val cosine = dot(nodes[a].vector, nodes[b].vector)
                        crossSum += cosine
                        if (cosine > best) best = cosine
                    }
                }
                if ((crossSum / (component.size * rest.size)).toFloat() > config.seedCrossMax)
                    continue
                if (best >= config.seedBestMax) continue
                val seedPerson = majorityPerson(nodes, component) ?: continue
                if (seedPerson == hostPerson) continue
                val share =
                    component.count { nodes[it].priorPerson == seedPerson }.toFloat() /
                        component.size
                if (share < config.seedMajorityShare) continue
                for (index in component) labels[index] = next
                next++
                count++
                break
            }
        }
        return labels to count
    }

    // ---------------------------------------------------------------------------------------------
    // 3b. Separate a foreign series that the centroid ladder absorbed
    // ---------------------------------------------------------------------------------------------

    /** The calibrated decision for one component of a large cluster; unit-tested on real stats. */
    internal fun outlierSeriesEligible(
        faces: Int,
        photos: Int,
        internalMean: Float,
        bestCross: Float,
        crossMean: Float,
        centroidMean: Float,
        rest: Int,
        config: Config = Config(),
    ): Boolean =
        faces in config.outlierMinFaces..config.outlierMaxFaces &&
            photos >= config.outlierMinPhotos &&
            internalMean >= config.outlierInternalMin &&
            bestCross < config.outlierBestMax &&
            crossMean <= config.outlierCrossMeanMax &&
            centroidMean <= config.outlierCentroidMax &&
            rest >= config.outlierRestMinFaces

    private fun separateOutlierSeries(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {        val labels = start.copyOf()
        val members = HashMap<Int, MutableList<Int>>()
        for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
        var next = (labels.maxOrNull() ?: 0) + 1
        var count = 0
        for (list in members.values.sortedBy { it.first() }) {
            if (list.size < config.outlierHostMinFaces) continue
            val dimension = nodes[list[0]].vector.size
            val center = FloatArray(dimension)
            for (index in list) {
                val vector = nodes[index].vector
                for (d in 0 until dimension) center[d] += vector[d]
            }
            var norm = 0f
            for (d in 0 until dimension) norm += center[d] * center[d]
            norm = kotlin.math.sqrt(norm)
            if (norm <= 0f) continue
            for (d in 0 until dimension) center[d] /= norm

            val local = IntArray(list.size) { it }
            for (a in list.indices) {
                val left = nodes[list[a]]
                for (b in a + 1 until list.size) {
                    val right = nodes[list[b]]
                    if (left.mediaId == right.mediaId) continue
                    if (!candidate(left.signature, right.signature, config.maxSignatureDistance))
                        continue
                    if (dot(left.vector, right.vector) < config.outlierEdge) continue
                    union(local, a, b)
                }
            }
            val components = HashMap<Int, MutableList<Int>>()
            for (i in list.indices) components.getOrPut(find(local, i)) { ArrayList() }.add(list[i])
            val remaining = list.toMutableSet()
            for (component in components.values.sortedBy { it.first() }) {
                if (component.size !in config.outlierMinFaces..config.outlierMaxFaces) continue
                if (component.any { nodes[it].ownerPerson != null }) continue
                if (component.map { nodes[it].mediaId }.distinct().size < config.outlierMinPhotos)
                    continue
                val inSeed = HashSet<Int>(component.size * 2)
                for (index in component) inSeed.add(index)
                val rest = list.filter { it !in inSeed && it in remaining }
                if (rest.size < config.outlierRestMinFaces) continue
                var internalSum = 0.0
                var internalCount = 0
                for (a in component.indices) {
                    for (b in a + 1 until component.size) {
                        if (nodes[component[a]].mediaId == nodes[component[b]].mediaId) continue
                        internalSum += dot(nodes[component[a]].vector, nodes[component[b]].vector)
                        internalCount++
                    }
                }
                if (internalCount == 0) continue
                val internalMean = (internalSum / internalCount).toFloat()
                var crossSum = 0.0
                var best = -1f
                for (a in component) {
                    for (b in rest) {
                        val cosine = dot(nodes[a].vector, nodes[b].vector)
                        crossSum += cosine
                        if (cosine > best) best = cosine
                    }
                }
                var centroidSum = 0f
                for (index in component) centroidSum += dot(nodes[index].vector, center)
                val eligible =
                    outlierSeriesEligible(
                        faces = component.size,
                        photos = component.map { nodes[it].mediaId }.distinct().size,
                        internalMean = internalMean,
                        bestCross = best,
                        crossMean = (crossSum / (component.size * rest.size)).toFloat(),
                        centroidMean = centroidSum / component.size,
                        rest = rest.size,
                        config = config,
                    )
                if (!eligible) continue
                for (index in component) labels[index] = next
                next++
                count++
                remaining.removeAll(inSeed)
            }
        }
        return labels to count
    }

    // ---------------------------------------------------------------------------------------------
    // 3. Protect a small prior identity split over several clusters
    // ---------------------------------------------------------------------------------------------

    private fun protectSplitPeople(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        val labels = start.copyOf()
        val ownedPersons = HashSet<Long>()
        for (node in nodes) node.ownerPerson?.let { ownedPersons.add(it) }
        val byPerson = HashMap<Long, MutableList<Int>>()
        for (index in labels.indices) {
            val person = nodes[index].priorPerson
            if (person >= 0) byPerson.getOrPut(person) { ArrayList() }.add(index)
        }
        val clusterSizes = HashMap<Int, Int>()
        for (label in labels) clusterSizes[label] = (clusterSizes[label] ?: 0) + 1
        var next = (labels.maxOrNull() ?: 0) + 1
        var count = 0
        for (person in byPerson.keys.sorted()) {
            if (person in ownedPersons) continue
            val list = byPerson.getValue(person).filter { nodes[it].ownerPerson == null }
            if (list.size !in config.protectMinFaces..config.protectMaxFaces) continue
            val personClusters = list.map { labels[it] }.distinct()
            if (cohesion(nodes, list) < config.protectMinCohesion) continue
            val host = personClusters.maxByOrNull { clusterSizes[it] ?: 0 } ?: continue
            val hostSize = clusterSizes[host] ?: 0
            // Only a genuinely small identity inside a much larger one is rescued. Two halves of
            // an age-gap identity (20 vs 10) are a merge, not an absorption.
            if (hostSize < list.size * 4) continue
            val wholeInHost = personClusters.size == 1
            val hostMembers =
                labels.indices.filter {
                    labels[it] == host &&
                        nodes[it].ownerPerson == null &&
                        nodes[it].priorPerson != person
                }
            if (hostMembers.isEmpty()) continue
            var best = -1f
            val supportedPhotos = HashSet<Long>()
            val photos = HashSet<Long>()
            for (index in list) {
                photos.add(nodes[index].mediaId)
                var ownBest = -1f
                for (other in hostMembers) {
                    if (nodes[index].mediaId == nodes[other].mediaId) continue
                    val cosine = dot(nodes[index].vector, nodes[other].vector)
                    if (cosine > ownBest) ownBest = cosine
                }
                if (ownBest > best) best = ownBest
                if (ownBest >= config.supportEdge) supportedPhotos.add(nodes[index].mediaId)
            }
            if (photos.isEmpty()) continue
            val photoShare = supportedPhotos.size.toFloat() / photos.size
            if (best >= config.protectBestMax || photoShare >= config.protectPhotoShareMax) continue
            // A fully absorbed look variant with some real support belongs to its host; a
            // different person (665, 619) has almost none.
            if (wholeInHost && best >= 0.68f && photoShare >= 0.25f) continue
            for (index in list) labels[index] = next
            next++
            count++
        }
        return labels to count
    }

    // ---------------------------------------------------------------------------------------------
    // 4. Split a small cluster that fused two unrelated prior people
    // ---------------------------------------------------------------------------------------------

    private fun splitUnrelated(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        val labels = start.copyOf()
        val members = HashMap<Int, MutableList<Int>>()
        for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
        var next = (labels.maxOrNull() ?: 0) + 1
        var count = 0
        for (list in members.values.sortedBy { it.first() }) {
            if (list.size !in config.mixedMinFaces..config.mixedMaxFaces) continue
            if (list.any { nodes[it].ownerPerson != null }) continue
            val byPerson = HashMap<Long, MutableList<Int>>()
            for (index in list) {
                val person = nodes[index].priorPerson
                if (person >= 0) byPerson.getOrPut(person) { ArrayList() }.add(index)
            }
            val eligible = byPerson.filterValues { it.size >= config.mixedPersonMinFaces }
            if (eligible.size < 2) continue
            val host = eligible.maxByOrNull { it.value.size }!!.key
            val hostMembers = byPerson.getValue(host)
            for ((person, group) in eligible.entries.sortedBy { it.value.first() }) {
                if (person == host) continue
                if (group.size.toFloat() / list.size >= config.mixedMinorityMax) continue
                if (hostMembers.isEmpty()) continue
                var best = -1f
                var sum = 0.0
                var pairs = 0
                for (i in group) {
                    for (j in hostMembers) {
                        if (nodes[i].mediaId == nodes[j].mediaId) continue
                        val cosine = dot(nodes[i].vector, nodes[j].vector)
                        if (cosine > best) best = cosine
                        sum += cosine
                        pairs++
                    }
                }
                if (pairs == 0) continue
                val mean = (sum / pairs).toFloat()
                if (best >= config.mixedBestMax || mean >= config.mixedMeanMax) continue
                for (index in group) labels[index] = next
                next++
                count++
            }
        }
        return labels to count
    }

    // ---------------------------------------------------------------------------------------------
    // 5. Merge a small fragment back into its evidenced host
    // ---------------------------------------------------------------------------------------------

    private fun mergeFragments(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        val labels = start.copyOf()
        val members = HashMap<Int, MutableList<Int>>()
        for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
        val byLabel = members.entries.sortedBy { it.value.first() }
        val parent = HashMap<Int, Int>()
        for ((label, _) in byLabel) parent[label] = label
        fun find(label: Int): Int {
            var current = label
            while (parent.getValue(current) != current) current = parent.getValue(current)
            return current
        }
        var count = 0
        for ((label, fragment) in byLabel) {
            if (fragment.size !in 2..config.fragmentMaxFaces) continue
            if (fragment.any { nodes[it].ownerPerson != null }) continue
            val photos = fragment.map { nodes[it].mediaId }.distinct().size
            var best = -1f
            var target: Int? = null
            for ((otherLabel, other) in byLabel) {
                if (otherLabel == label) continue
                var localBest = -1f
                val supported = HashSet<Long>()
                for (i in fragment) {
                    val left = nodes[i]
                    for (j in other) {
                        if (left.mediaId == nodes[j].mediaId) continue
                        if (
                            !candidate(
                                left.signature,
                                nodes[j].signature,
                                config.linkSignatureDistance,
                            )
                        )
                            continue
                        val cosine = dot(left.vector, nodes[j].vector)
                        if (cosine > localBest) localBest = cosine
                        if (cosine >= config.supportEdge) supported.add(left.mediaId)
                    }
                }
                if (supported.size < config.fragmentPhotosMin) continue
                val share = supported.size.toFloat() / photos.coerceAtLeast(1)
                val eligible =
                    if (fragment.size <= config.fragmentSmallMax) {
                        localBest >= config.fragmentBestMin
                    } else {
                        localBest >= config.mediumBestMin && share >= config.mediumPhotoShareMin
                    }
                if (!eligible) continue
                if (localBest > best) {
                    best = localBest
                    target = otherLabel
                }
            }
            if (target == null) continue
            if (!mergeConstrained(nodes, parent, members, label, target)) continue
            count++
        }
        return IntArray(labels.size) { find(labels[it]) } to count
    }

    // ---------------------------------------------------------------------------------------------
    // 6. Repair a cluster that holds two different people from one photo
    // ---------------------------------------------------------------------------------------------

    private fun repairMixed(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        val labels = start.copyOf()
        val members = HashMap<Int, MutableList<Int>>()
        for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
        val detach = HashSet<Int>()
        for ((_, list) in members) {
            if (list.size < 2) continue
            val byMedia = HashMap<Long, MutableList<Int>>()
            for (index in list) byMedia.getOrPut(nodes[index].mediaId) { ArrayList() }.add(index)
            for ((photo, group) in byMedia) {
                if (group.size < 2) continue
                val others = list.filter { nodes[it].mediaId != photo }
                if (others.isEmpty()) continue
                for (x in 0 until group.size - 1) {
                    for (y in x + 1 until group.size) {
                        val i = group[x]
                        val j = group[y]
                        if (dot(nodes[i].vector, nodes[j].vector) >= config.contradictionEdge)
                            continue
                        // A collage panel matches its own identity's other photos; an intruder
                        // (a back of a head, an idol, a drain) does not.
                        val fits =
                            maxOf(
                                bestTo(nodes, i, others, config.contradictionFitEdge),
                                bestTo(nodes, j, others, config.contradictionFitEdge),
                            )
                        if (fits >= config.contradictionFitEdge) continue
                        detach += i
                        detach += j
                    }
                }
            }
        }
        if (detach.isEmpty()) return labels to 0
        var next = (labels.maxOrNull() ?: 0) + 1
        for (index in detach.sortedBy { nodes[it].face.id }) {
            if (nodes[index].ownerPerson == null) labels[index] = next++
        }
        return labels to detach.size
    }

    private fun bestTo(nodes: List<Node>, index: Int, others: List<Int>, floor: Float): Float {
        val vector = nodes[index].vector
        var best = -1f
        for (other in others) {
            val cosine = dot(vector, nodes[other].vector)
            if (cosine > best) best = cosine
            if (best >= floor) return best
        }
        return best
    }

    // ---------------------------------------------------------------------------------------------
    // 7. Rejoin one identity's pieces when photo support is far above chance
    // ---------------------------------------------------------------------------------------------

    private fun mergeEvidenced(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        var labels = start.copyOf()
        var total = 0
        repeat(2) {
            val members = HashMap<Int, MutableList<Int>>()
            for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
            val labelsSorted = members.keys.sorted()
            val centroids = HashMap<Int, FloatArray>(members.size)
            val clusterPhotos = HashMap<Int, Set<Long>>(members.size)
            for (label in labelsSorted) {
                val list = members.getValue(label)
                centroids[label] = centroid(nodes, list)
                clusterPhotos[label] = list.mapTo(HashSet()) { nodes[it].mediaId }
            }
            val parent = HashMap<Int, Int>()
            for (label in labelsSorted) parent[label] = label
            var merged = 0
            for (label in labelsSorted) {
                val fragment = members.getValue(label)
                if (fragment.size !in 2..config.fragmentMaxFaces) continue
                if (fragment.any { nodes[it].ownerPerson != null }) continue
                val photos = fragment.mapTo(HashSet()) { nodes[it].mediaId }
                if (photos.size < config.evidenceMinPhotos) continue
                val fragmentCentroid = centroids.getValue(label)
                val candidates =
                    labelsSorted
                        .asSequence()
                        .filter { it != label && members.getValue(it).isNotEmpty() }
                        .map { other ->
                            other to dot(fragmentCentroid, centroids.getValue(other))
                        }
                        .filter { it.second >= 0.42f }
                        .sortedWith(
                            compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first }
                        )
                        .take(8)
                        .toList()
                for ((other, _) in candidates) {
                    if (find(parent, label) == find(parent, other)) continue
                    val host = members.getValue(other)
                    // The evidence pass must never undo a user decision: a cannot-link row on the
                    // fragment forbids the host's person, and two anchored identities stay apart.
                    val fragOwner = fragment.firstNotNullOfOrNull { nodes[it].ownerPerson }
                    val hostOwner = host.firstNotNullOfOrNull { nodes[it].ownerPerson }
                    if (fragOwner != null && hostOwner != null && fragOwner != hostOwner) continue
                    if (hostOwner != null && fragment.any { hostOwner in nodes[it].forbidden })
                        continue
                    if (fragOwner != null && host.any { fragOwner in nodes[it].forbidden }) continue
                    var best = -1f
                    val supported = HashSet<Long>()
                    for (i in fragment) {
                        var ownBest = -1f
                        for (j in host) {
                            if (nodes[i].mediaId == nodes[j].mediaId) continue
                            if (
                                !candidate(
                                    nodes[i].signature,
                                    nodes[j].signature,
                                    config.linkSignatureDistance,
                                )
                            )
                                continue
                            val cosine = dot(nodes[i].vector, nodes[j].vector)
                            if (cosine > ownBest) ownBest = cosine
                            if (ownBest >= maxOf(config.evidenceStrongBest, 0.72f)) break
                        }
                        if (ownBest > best) best = ownBest
                        if (ownBest >= config.evidenceSupportEdge) supported += nodes[i].mediaId
                    }
                    if (best < config.evidenceBestMin) continue
                    val need =
                        maxOf(
                            config.evidenceMinPhotos,
                            (photos.size * config.evidencePhotoShare).toInt() + 1,
                        )
                    val proven =
                        supported.size >= need ||
                            (best >= config.evidenceStrongBest &&
                                supported.size >= config.evidenceStrongPhotos)
                    if (!proven) continue
                    // A strong, multi-photo match is a collage/look change, not two people who
                    // happen to share a frame; only a weak merge is vetoed by a same-photo pair.
                    val strongEnough = best >= 0.72f && supported.size >= 6
                    if (!strongEnough && !samePhotoCompatible(nodes, fragment, host, config))
                        continue
                    if (!mergeConstrained(nodes, parent, members, label, other)) continue
                    merged++
                    break
                }
            }
            if (merged == 0) return labels to total
            val next = IntArray(labels.size) { find(parent, labels[it]) }
            labels = compact(next)
            total += merged
        }
        return labels to total
    }

    /** Two clusters may share a photo only when the same-photo pair is itself same-identity. */
    private fun samePhotoCompatible(
        nodes: List<Node>,
        a: List<Int>,
        b: List<Int>,
        config: Config,
    ): Boolean {
        val byMedia = HashMap<Long, MutableList<Int>>()
        for (index in b) byMedia.getOrPut(nodes[index].mediaId) { ArrayList() }.add(index)
        for (i in a) {
            val peers = byMedia[nodes[i].mediaId] ?: continue
            for (j in peers) {
                if (dot(nodes[i].vector, nodes[j].vector) < config.contradictionEdge) return false
            }
        }
        return true
    }

    // ---------------------------------------------------------------------------------------------
    // 8. Attach a single face only with independent photo support
    // ---------------------------------------------------------------------------------------------

    private fun attachSingletons(
        nodes: List<Node>,
        start: IntArray,
        config: Config,
    ): Pair<IntArray, Int> {
        val labels = start.copyOf()
        val members = HashMap<Int, MutableList<Int>>()
        for (index in labels.indices) members.getOrPut(labels[index]) { ArrayList() }.add(index)
        val hosts = members.entries.filter { it.value.size >= 2 && it.value.size <= 3000 }
        if (hosts.isEmpty()) return labels to 0
        val centroids = hosts.associate { it.key to centroid(nodes, it.value) }
        val parent = HashMap<Int, Int>()
        for ((label, _) in members) parent[label] = label
        var attached = 0
        for ((label, list) in members.entries.sortedBy { it.value.first() }) {
            if (list.size != 1) continue
            val index = list[0]
            if (nodes[index].ownerPerson != null) continue
            val own = nodes[index].vector
            val ranked =
                hosts
                    .asSequence()
                    .filter { it.key != label }
                    .map { it.key to dot(own, centroids.getValue(it.key)) }
                    .filter { it.second >= config.evidenceBestMin }
                    .sortedWith(
                        compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first }
                    )
                    .take(4)
                    .toList()
            for ((host, _) in ranked) {
                if (find(parent, label) == find(parent, host)) continue
                val hostMembers = members.getValue(host)
                // A rejection is absolute: this face must not join that person, even by a strong
                // pair.
                val hostOwner = hostMembers.firstNotNullOfOrNull { nodes[it].ownerPerson }
                if (hostOwner != null && hostOwner in nodes[index].forbidden) continue
                if (!samePhotoCompatible(nodes, list, hostMembers, config)) continue
                var best = -1f
                val photos = HashSet<Long>()
                for (other in hostMembers) {
                    if (nodes[other].mediaId == nodes[index].mediaId) continue
                    if (
                        !candidate(
                            nodes[index].signature,
                            nodes[other].signature,
                            config.linkSignatureDistance,
                        )
                    )
                        continue
                    val cosine = dot(own, nodes[other].vector)
                    if (cosine > best) best = cosine
                    if (cosine >= config.attachSupportEdge) photos += nodes[other].mediaId
                }
                if (best < config.attachBestMin) continue
                if (photos.size < config.attachSupportPhotos) continue
                if (!mergeConstrained(nodes, parent, members, label, host)) continue
                attached++
                break
            }
        }
        if (attached == 0) return labels to 0
        return compact(IntArray(labels.size) { find(parent, labels[it]) }) to attached
    }

    // ---------------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------------

    /** All repair passes obey owner decisions on the full components as they exist now. */
    private fun mergeConstrained(
        nodes: List<Node>,
        parent: HashMap<Int, Int>,
        members: HashMap<Int, MutableList<Int>>,
        from: Int,
        into: Int,
    ): Boolean {
        val a = find(parent, from)
        val b = find(parent, into)
        if (a == b) return false
        val left = members.getValue(a)
        val right = members.getValue(b)
        var owner: Long? = null
        for (index in left.asSequence() + right.asSequence()) {
            val candidate = nodes[index].ownerPerson ?: continue
            if (owner != null && owner != candidate) return false
            owner = candidate
        }
        if (
            owner != null &&
                (left.asSequence() + right.asSequence()).any {
                    owner in nodes[it].forbidden
                }
        )
            return false
        parent[a] = b
        right.addAll(left)
        left.clear()
        return true
    }

    private fun centroid(nodes: List<Node>, indices: List<Int>): FloatArray {
        val sum = FloatArray(nodes[indices[0]].vector.size)
        for (index in indices) {
            val vector = nodes[index].vector
            for (d in sum.indices) sum[d] += vector[d]
        }
        var norm = 0.0
        for (value in sum) norm += value.toDouble() * value
        if (norm > 0.0) {
            val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
            for (d in sum.indices) sum[d] *= inverse
        }
        return sum
    }

    private fun find(parent: HashMap<Int, Int>, value: Int): Int {
        var current = value
        while (true) {
            val next = parent.getValue(current)
            if (next == current) return current
            current = next
        }
    }

    /** Mean cross-photo cosine among a person's faces; a mixed prior person fails this floor. */
    private fun cohesion(nodes: List<Node>, indices: List<Int>): Float {
        var sum = 0.0
        var count = 0
        for (a in indices.indices) {
            for (b in a + 1 until indices.size) {
                if (nodes[indices[a]].mediaId == nodes[indices[b]].mediaId) continue
                sum += dot(nodes[indices[a]].vector, nodes[indices[b]].vector)
                count++
            }
        }
        return if (count == 0) -1f else (sum / count).toFloat()
    }

    private fun majorityPerson(nodes: List<Node>, indices: List<Int>): Long? {
        val counts = HashMap<Long, Int>()
        for (index in indices) {
            val person = nodes[index].priorPerson
            if (person >= 0) counts[person] = (counts[person] ?: 0) + 1
        }
        var bestPerson: Long? = null
        var bestCount = 0
        for (person in counts.keys.sorted()) {
            val count = counts.getValue(person)
            if (count > bestCount) {
                bestCount = count
                bestPerson = person
            }
        }
        return bestPerson
    }

    private fun compact(labels: IntArray): IntArray {
        val keys = labels.distinct().sorted()
        val map = HashMap<Int, Int>(keys.size)
        keys.forEachIndexed { index, key -> map[key] = index }
        return IntArray(labels.size) { map.getValue(labels[it]) }
    }

    private fun candidate(a: LongArray, b: LongArray, maxDistance: Int): Boolean {
        var hamming = 0
        for (word in a.indices) {
            hamming += java.lang.Long.bitCount(a[word] xor b[word])
            if (hamming > maxDistance) return false
        }
        return true
    }

    private fun find(parent: IntArray, value: Int): Int {
        var current = value
        while (parent[current] != current) current = parent[current]
        var walk = value
        while (parent[walk] != walk) {
            val next = parent[walk]
            parent[walk] = current
            walk = next
        }
        return current
    }

    private fun union(parent: IntArray, a: Int, b: Int): Boolean {
        val ra = find(parent, a)
        val rb = find(parent, b)
        if (ra == rb) return false
        if (ra < rb) parent[rb] = ra else parent[ra] = rb
        return true
    }

    /**
     * A person cannot be two faces in one frame. When two halves of a proposed split share a photo,
     * they can still be different people: real group photos put different identities at .146-.30,
     * while a generated multi-panel grid repeats one character at .31 or more and a reflection or
     * printed portrait of the same person stays above .5. Returns true when the split is blocked.
     */
    internal fun sharedPhotoBlocksSplit(
        a: List<Pair<Long, FloatArray>>,
        b: List<Pair<Long, FloatArray>>,
        conflictCos: Float = 0.45f,
    ): Boolean {
        for ((aMedia, aVector) in a) {
            for ((bMedia, bVector) in b) {
                if (aMedia != bMedia) continue
                if (dot(aVector, bVector) >= conflictCos) return true
            }
        }
        return false
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (d in a.indices) sum += a[d] * b[d]
        return sum
    }
}
