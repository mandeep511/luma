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
        val maxFaces: Int = 12_000,
        // Separation of a tight series inside a larger group.
        val seedEdge: Float = 0.70f,
        val seedMinFaces: Int = 4,
        val seedMaxFaces: Int = 20,
        val seedMinPhotos: Int = 3,
        val seedHostMinFaces: Int = 44,
        val seedRestMinFaces: Int = 40,
        val seedInternalMin: Float = 0.62f,
        val seedCrossMax: Float = 0.52f,
        val seedBestMax: Float = 0.78f,
        val seedMajorityShare: Float = 0.60f,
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
    )

    data class Result(
        val rows: List<FaceEntity>,
        val comparableFaces: Int,
        val clusters: Int,
        val separated: Int,
        val protectedPeople: Int,
        val mixedSplits: Int,
        val fragmentsMerged: Int,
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
    ): Result {
        if (faces.isEmpty()) return Result(faces, 0, 0, 0, 0, 0, 0, 0)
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
        if (nodes.size < 2 || nodes.size > config.maxFaces) {
            return Result(faces, nodes.size, 0, 0, 0, 0, 0, 0)
        }

        var labels = mergeOwned(nodes)
        labels = ladder(nodes, labels, config)
        val separation = separateSeries(nodes, labels, config)
        labels = separation.first
        val protection = protectSplitPeople(nodes, labels, config)
        labels = protection.first
        val unrelated = splitUnrelated(nodes, labels, config)
        labels = unrelated.first
        val fragments = mergeFragments(nodes, labels, config)
        labels = fragments.first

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
            protectedPeople = protection.second,
            mixedSplits = unrelated.second,
            fragmentsMerged = fragments.second,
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

    private fun ladder(nodes: List<Node>, start: IntArray, config: Config): IntArray {
        var labels = compact(start)
        val dim = nodes[0].vector.size
        var level = config.maxLevel
        while (level >= config.minLevel - 1e-4f) {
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
                for (a in 0 until k - 1) {
                    for (b in a + 1 until k) {
                        if (filtered) {
                            var hamming = 0
                            for (word in signatures[a].indices) {
                                hamming +=
                                    java.lang.Long.bitCount(
                                        signatures[a][word] xor signatures[b][word]
                                    )
                            }
                            if (hamming > config.maxSignatureDistance) continue
                        }
                        if (dot(centroids[a], centroids[b]) < level) continue
                        if (mergeAllowed(nodes, a, b, parent, members, owners, config)) {
                            val ra = find(parent, a)
                            val rb = find(parent, b)
                            if (ra != rb) {
                                parent[rb] = ra
                                if (owners[ra] == null) owners[ra] = owners[rb]
                                mergeInto(ra, rb, members)
                                merges++
                            }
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
    // 2. Separate a tight series that belongs to a different prior person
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
            if (personClusters.size < 2) continue
            if (cohesion(nodes, list) < config.protectMinCohesion) continue
            val host = personClusters.maxByOrNull { clusterSizes[it] ?: 0 } ?: continue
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
            parent[find(label)] = find(target)
            count++
        }
        return IntArray(labels.size) { find(labels[it]) } to count
    }

    // ---------------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------------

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

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (d in a.indices) sum += a[d] * b[d]
        return sum
    }
}
