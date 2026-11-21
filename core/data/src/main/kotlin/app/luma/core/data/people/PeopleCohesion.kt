package app.luma.core.data.people

import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity

/**
 * Conservative cross-group cohesion over the vectors the catalog already holds.
 *
 * The online clusterer is order-dependent and treats a second face in the same photo as a hard
 * negative. On the audited library that split one owner-confirmed identity across three groups and
 * left its fourth collage face unassigned, even though every face had strong cross-photo matches
 * (0.905–0.970) to the same identity. The embeddings are sound; the grouping pass is not.
 *
 * This pass repairs that specific failure without re-embedding and without lowering the destructive
 * merge bar:
 *
 * - it never creates an edge from two faces in the same photo (`co-occurrence` is context, not
 *   identity evidence), so an ordinary group photo cannot merge two different people;
 * - an automatic union needs independent corroboration: a bipartite matching of at least
 *   [Config.witnessPhotos] cross-photo edges at [Config.witnessCosine], with at least two
 *   participating faces on each side and the existing centroid bar [Config.centroidCosine];
 * - an unassigned face joins a group that already has a member in its photo only with at least
 *   [Config.samePhotoSupport] cross-photo strong neighbours — the measured collage mechanism;
 * - confirmed/manual/stranger/not-a-face rows and every constrained face keep their assignment.
 *
 * The pass is pure, deterministic (stable ordering and keys) and runs on the catalog rows only. It
 * changes cluster membership; the repository owns publication, person ids and derived counts.
 */
internal object PeopleCohesion {

    data class Config(
        /** The existing destructive merge bar; independent witness edges must clear it. */
        val witnessCosine: Float = 0.66f,
        /** Distinct photos on each side of a merge witness. */
        val witnessPhotos: Int = 3,
        /** At most this many strongest edges per group pair are considered. */
        val maxEdgesPerPair: Int = 64,
        /** Existing `DuplicatePersonMerger` centroid bar. */
        val centroidCosine: Float = 0.58f,
        /** A face's nearest cross-group face must clear this to attach. */
        val attachCosine: Float = 0.66f,
        /** Centroid attachment needs a nearest face at least this strong. */
        val attachFloor: Float = 0.55f,
        /** Runner-up separation for any automatic assignment. */
        val margin: Float = 0.06f,
        /** Below this the assignment is recorded but quarantined for review. */
        val ambiguityMargin: Float = 0.04f,
        /** Cross-photo strong neighbours required when the target already has this photo. */
        val samePhotoSupport: Int = 2,
        /** "Strong" for the same-photo override. */
        val samePhotoCosine: Float = 0.66f,
        /** Distinct photos that make a component a displayed person. */
        val promotionPhotos: Int = 3,
        /** Above this many comparable faces the pass stands down (bounded maintenance work). */
        val maxFaces: Int = 12_000,
    )

    data class Result(
        val rows: List<FaceEntity>,
        /** New cluster key -> person id, only where the component already belongs to a person. */
        val owners: Map<Long, Long>,
        val mergedGroups: Int,
        val attachedFaces: Int,
        val comparableFaces: Int,
    )

    private class Node(val face: FaceEntity, val vector: FloatArray, val group: Long?)

    private data class Edge(
        val a: Int,
        val b: Int,
        val cosine: Float,
        val mediaA: Long,
        val mediaB: Long,
    )

    fun apply(
        faces: List<FaceEntity>,
        constraints: List<FaceConstraintEntity>,
        persons: List<PersonEntity>,
        producer: String?,
        /** Display continuity only: old automatic person ids never influence similarity. */
        previousOwner: Map<Long, Long> = emptyMap(),
        config: Config = Config(),
    ): Result {
        if (faces.isEmpty()) return Result(faces, emptyMap(), 0, 0, 0)
        val constrained =
            constraints
                .filter {
                    it.kind == FaceConstraintEntity.MUST_LINK ||
                        it.kind == FaceConstraintEntity.CANNOT_LINK
                }
                .mapTo(HashSet()) { it.faceId }
        val cannot = HashMap<Long, MutableSet<Long>>()
        for (rule in constraints) {
            if (rule.kind == FaceConstraintEntity.CANNOT_LINK) {
                cannot.getOrPut(rule.faceId) { HashSet() }.add(rule.personId)
            }
        }
        val names = persons.associate { it.id to it.name }

        val nodes = ArrayList<Node>(faces.size)
        for (face in faces.sortedBy { it.id }) {
            val bytes = face.embedding ?: continue
            if (face.assignment !in 0..3) continue
            if (face.ambiguous || face.id in constrained) continue
            val embedding = FaceEmbedding.ofInt8(bytes) ?: continue
            val vector = FloatArray(embedding.dimension) { embedding.component(it) }
            nodes += Node(face, vector, face.clusterId)
        }
        if (nodes.size > config.maxFaces) {
            return Result(faces, emptyMap(), 0, 0, nodes.size)
        }

        val groups = LinkedHashMap<Long, MutableList<Int>>()
        nodes.forEachIndexed { index, node ->
            val group = node.group ?: return@forEachIndexed
            groups.getOrPut(group) { ArrayList() }.add(index)
        }
        val owners = HashMap<Long, Long>()
        val anchors = HashMap<Long, Long>()
        for ((group, members) in groups) {
            // A confirmed/manual anchor outranks an automatic member's person; otherwise the
            // previous generation's person is kept for display continuity (a name must not be lost
            // merely because its members are automatic).
            var owner: Long? = null
            for (member in members) {
                val person =
                    nodes[member].face.personId ?: previousOwner[nodes[member].face.id] ?: continue
                val isAnchor = nodes[member].face.assignment >= 2
                if (isAnchor) anchors[group] = person
                if (owner == null || isAnchor) owner = person
            }
            if (owner != null) owners[group] = owner
        }

        val parent = HashMap<Long, Long>()
        for (group in groups.keys) parent[group] = group
        val members = HashMap<Long, MutableList<Int>>()
        for ((group, list) in groups) members[group] = list
        fun membersOf(root: Long): MutableList<Int> = members.getOrPut(root) { ArrayList() }
        fun find(group: Long): Long {
            var current = group
            while (parent.getValue(current) != current) current = parent.getValue(current)
            var walk = group
            while (parent.getValue(walk) != walk) {
                val next = parent.getValue(walk)
                parent[walk] = current
                walk = next
            }
            return current
        }
        fun union(a: Long, b: Long): Long {
            val ra = find(a)
            val rb = find(b)
            if (ra == rb) return ra
            val keep = minOf(ra, rb)
            val drop = maxOf(ra, rb)
            parent[drop] = keep
            val mergedOwner =
                anchors[keep]
                    ?: anchors[drop]
                    ?: listOfNotNull(owners[keep], owners[drop]).firstOrNull { person ->
                        names[person] != null
                    }
                    ?: when {
                        owners[keep] == null -> owners[drop]
                        owners[drop] == null -> owners[keep]
                        membersOf(keep).size >= membersOf(drop).size -> owners[keep]
                        else -> owners[drop]
                    }
            if (mergedOwner != null) owners[keep] = mergedOwner
            owners.remove(drop)
            anchors[drop]?.let { anchors[keep] = anchors[keep] ?: it }
            anchors.remove(drop)
            return keep
        }

        val centroidCache = HashMap<Long, FloatArray>()
        fun centroid(root: Long): FloatArray? {
            centroidCache[root]?.let {
                return it
            }
            val best =
                membersOf(root)
                    .sortedWith(
                        compareByDescending<Int> { nodes[it].face.quality ?: 0f }
                            .thenBy { nodes[it].face.id }
                    )
                    .distinctBy { nodes[it].face.mediaId }
                    .take(8)
            val sum = FloatArray(nodes[best.first()].vector.size)
            for (index in best) {
                val vector = nodes[index].vector
                for (d in sum.indices) sum[d] += vector[d]
            }
            var norm = 0.0
            for (value in sum) norm += value.toDouble() * value
            if (norm <= 0.0) return null
            val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
            val unit = FloatArray(sum.size) { sum[it] * inverse }
            centroidCache[root] = unit
            return unit
        }

        // Every cross-group pair at or above the witness bar, in one exact pass. Same-photo pairs
        // are never proposed: that is the protection ordinary group photos rely on.
        val pairEdges = LinkedHashMap<Pair<Long, Long>, MutableList<Edge>>()
        val faceEdges = HashMap<Int, MutableList<Edge>>()
        fun addFaceEdge(index: Int, edge: Edge) {
            val list = faceEdges.getOrPut(index) { ArrayList() }
            val limit = config.maxEdgesPerPair
            if (list.size < limit) {
                list += edge
            } else {
                var weakest = 0
                for (k in 1 until list.size) {
                    if (list[k].cosine < list[weakest].cosine) weakest = k
                }
                if (edge.cosine > list[weakest].cosine) list[weakest] = edge
            }
        }
        for (i in nodes.indices) {
            val a = nodes[i]
            for (j in i + 1 until nodes.size) {
                val b = nodes[j]
                if (a.face.mediaId == b.face.mediaId) continue
                val cosine = dot(a.vector, b.vector)
                if (cosine < config.attachFloor) continue
                val groupA = a.group
                val groupB = b.group
                val edge = Edge(i, j, cosine, a.face.mediaId, b.face.mediaId)
                if (groupA != groupB) {
                    addFaceEdge(i, edge)
                    addFaceEdge(j, edge)
                }
                if (groupA != null && groupB != null && groupA != groupB) {
                    val key = minOf(groupA, groupB) to maxOf(groupA, groupB)
                    val list = pairEdges.getOrPut(key) { ArrayList() }
                    val limit = config.maxEdgesPerPair
                    if (list.size < limit) {
                        list += edge
                    } else {
                        // Keep the strongest edges, not the earliest inserted: nodes are visited by
                        // face id, and a weak .55 edge must never crowd out a .90 witness.
                        var weakest = 0
                        for (index in 1 until list.size) {
                            if (list[index].cosine < list[weakest].cosine) weakest = index
                        }
                        if (edge.cosine > list[weakest].cosine) list[weakest] = edge
                    }
                }
            }
        }

        var mergedGroups = 0
        val proposals =
            pairEdges.values
                .map { edges -> edges.sortedByDescending { it.cosine } }
                .sortedByDescending { it.first().cosine }
        for (edges in proposals) {
            val groupA = nodes[edges.first().a].group ?: continue
            val groupB = nodes[edges.first().b].group ?: continue
            val rootA = find(groupA)
            val rootB = find(groupB)
            if (rootA == rootB) continue
            val ownerA = owners[rootA]
            val ownerB = owners[rootB]
            // Two confirmed/manual identities are never auto-merged, whatever the vectors say.
            val anchorA = anchors[rootA]
            val anchorB = anchors[rootB]
            if (anchorA != null && anchorB != null && anchorA != anchorB) continue
            val nameA = ownerA?.let(names::get)
            val nameB = ownerB?.let(names::get)
            // Two different names are the owner's decision, not an automatic one.
            if (nameA != null && nameB != null && nameA != nameB) continue
            if (conflicts(cannot, membersOf(rootA), nodes, ownerB)) continue
            if (conflicts(cannot, membersOf(rootB), nodes, ownerA)) continue
            if (!witnesses(edges, config)) continue
            val centroidA = centroid(rootA) ?: continue
            val centroidB = centroid(rootB) ?: continue
            if (dot(centroidA, centroidB) < config.centroidCosine) continue
            val merged = union(rootA, rootB)
            membersOf(merged).addAll(membersOf(if (merged == rootA) rootB else rootA))
            centroidCache.remove(rootA)
            centroidCache.remove(rootB)
            mergedGroups++
        }

        // New keys are deterministic: the smallest face id in the component. Replaying the same
        // snapshot produces the same keys, and the repository owns the public person ids.
        val keyOfRoot = HashMap<Long, Long>()
        val relocated = HashMap<Long, Long>()
        for (group in groups.keys.sorted()) {
            val root = find(group)
            val key =
                keyOfRoot.getOrPut(root) {
                    faceProducerKey(
                        membersOf(root).minOf { nodes[it].face.id },
                        producer,
                    )
                }
            if (key != group) relocated[group] = key
        }
        val newOwners = LinkedHashMap<Long, Long>()
        // A display person may survive in only one component. Legacy contamination can leave the
        // same automatic person on several clusters; keeping it on all of them would merge those
        // clusters through the person id, recreating the contamination. Keep the strongest
        // claimant (anchor first, then size) and let the others become unnamed groups.
        val rootOwner = LinkedHashMap<Long, Long>()
        for ((group, owner) in owners) {
            val root = find(group)
            val existing = rootOwner[root]
            if (existing == null || (anchors[root] == owner && existing != owner)) {
                rootOwner[root] = owner
            }
        }
        val byPerson = HashMap<Long, MutableList<Long>>()
        for ((root, person) in rootOwner) byPerson.getOrPut(person) { ArrayList() }.add(root)
        for ((person, roots) in byPerson) {
            if (roots.size <= 1) continue
            val keep =
                roots.maxWithOrNull(
                    compareBy<Long> { if (anchors[it] == person) 1 else 0 }
                        .thenBy { membersOf(it).size }
                        .thenByDescending { it }
                ) ?: roots.first()
            for (root in roots) if (root != keep) rootOwner.remove(root)
        }
        for ((root, owner) in rootOwner) {
            keyOfRoot[root]?.let { newOwners[it] = owner }
        }

        val output = HashMap<Long, FaceEntity>(faces.size * 2)
        for (face in faces) {
            if (face.assignment !in 0..3 || face.embedding == null) continue
            val old = face.clusterId ?: continue
            if (old !in parent) continue
            val root = find(old)
            val key = keyOfRoot[root] ?: continue
            output[face.id] = face.copy(clusterId = key)
        }

        var attached = 0
        if (nodes.isNotEmpty()) {
            val componentOf = HashMap<Int, Long>()
            nodes.forEachIndexed { index, node ->
                node.group?.let { componentOf[index] = find(it) }
            }
            val componentMembers = HashMap<Long, MutableList<Int>>()
            for ((index, root) in componentOf) componentMembers
                .getOrPut(root) { ArrayList() }
                .add(index)
            val promoted =
                componentMembers
                    .filter { (root, members) ->
                        owners[root] != null ||
                            members.map { nodes[it].face.mediaId }.distinct().size >=
                                config.promotionPhotos
                    }
                    .keys
            val attachable =
                nodes.indices.filter { index ->
                    val node = nodes[index]
                    if (node.face.assignment !in 0..1) return@filter false
                    val group = node.group ?: return@filter true
                    find(group) !in promoted
                }
            for (faceIndex in attachable) {
                val face = nodes[faceIndex].face
                val ownRoot = nodes[faceIndex].group?.let { find(it) }
                val byComponent = HashMap<Long, Float>()
                val mediaByComponent = HashMap<Long, MutableSet<Long>>()
                for (edge in faceEdges[faceIndex].orEmpty()) {
                    val other = if (edge.a == faceIndex) edge.b else edge.a
                    val otherMedia = if (edge.a == faceIndex) edge.mediaB else edge.mediaA
                    val root = componentOf[other] ?: continue
                    if (root == ownRoot || root !in promoted) continue
                    val current = byComponent[root]
                    if (current == null || edge.cosine > current) byComponent[root] = edge.cosine
                    if (edge.cosine >= config.samePhotoCosine) {
                        mediaByComponent.getOrPut(root) { HashSet() }.add(otherMedia)
                    }
                }
                if (byComponent.isEmpty()) continue
                val ranked =
                    byComponent.entries.sortedWith(
                        compareByDescending<Map.Entry<Long, Float>> { it.value }.thenBy { it.key }
                    )
                val best = ranked.first()
                val second = ranked.getOrNull(1)?.value ?: -1f
                val root = best.key
                val owner = owners[root]
                if (owner != null && cannot[face.id]?.contains(owner) == true) continue
                val samePhoto =
                    componentMembers[root]?.any {
                        nodes[it].face.mediaId == face.mediaId
                    } == true
                if (samePhoto) {
                    val support = mediaByComponent[root].orEmpty().size
                    if (support < config.samePhotoSupport) continue
                }
                val centroidScore = centroid(root)?.let { dot(it, nodes[faceIndex].vector) } ?: -1f
                val accepted =
                    (best.value >= config.attachCosine && best.value - second >= config.margin) ||
                        (centroidScore >= config.centroidCosine &&
                            best.value >= config.attachFloor &&
                            best.value - second >= config.margin)
                if (!accepted) continue
                val key = keyOfRoot.getValue(root)
                val source = output[face.id] ?: face
                output[face.id] =
                    source.copy(
                        clusterId = key,
                        ambiguous = best.value - second < config.ambiguityMargin,
                    )
                attached++
            }
        }

        if (mergedGroups == 0 && attached == 0 && relocated.isEmpty()) {
            return Result(faces, emptyMap(), 0, 0, nodes.size)
        }
        val rows = faces.map { face ->
            output[face.id]
                ?: if (face.assignment in 0..3) {
                    val old = face.clusterId
                    if (old != null && relocated[old] != null) face.copy(clusterId = relocated[old])
                    else face
                } else face
        }
        return Result(rows, newOwners, mergedGroups, attached, nodes.size)
    }

    private fun conflicts(
        cannot: Map<Long, Set<Long>>,
        members: List<Int>,
        nodes: List<Node>,
        owner: Long?,
    ): Boolean {
        if (owner == null) return false
        return members.any { cannot[nodes[it].face.id]?.contains(owner) == true }
    }

    /**
     * At least [Config.witnessPhotos] independent cross-photo edges: each edge consumes one photo
     * on each side, so a burst or a single bridge face cannot carry a merge.
     */
    private fun witnesses(edges: List<Edge>, config: Config): Boolean {
        val usedLeft = HashSet<Long>()
        val usedRight = HashSet<Long>()
        var matched = 0
        val facesLeft = HashSet<Int>()
        val facesRight = HashSet<Int>()
        for (edge in edges) {
            if (edge.cosine < config.witnessCosine) break
            // Both endpoints must be fresh: a one-sided rejection must not consume the other
            // photo, or the greedy pass starves itself after the first cross product.
            if (edge.mediaA in usedLeft || edge.mediaB in usedRight) continue
            usedLeft += edge.mediaA
            usedRight += edge.mediaB
            facesLeft += edge.a
            facesRight += edge.b
            matched++
            if (matched >= config.witnessPhotos) break
        }
        return matched >= config.witnessPhotos && facesLeft.size >= 2 && facesRight.size >= 2
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var sum = 0f
        for (i in 0 until n) sum += a[i] * b[i]
        return sum.coerceIn(-1f, 1f)
    }
}
