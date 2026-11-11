package app.luma.core.ml.scheduler

import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.model.IndexSpace
import java.security.MessageDigest

/**
 * Result of one node for one asset. [digest] identifies the *output* (early cutoff, section 3.4);
 * [facts] are small gate inputs for dependents (`faces=3`, `texty=1`). Both persist in the ledger's
 * `out_digest` column as `digest|k=v,k=v`.
 */
public data class NodeOutput(
    val payloadRef: Long?,
    val digest: String,
    val facts: Map<String, Int> = emptyMap(),
) {
    public fun encode(): String =
        if (facts.isEmpty()) digest
        else digest + "|" + facts.entries.joinToString(",") { "${it.key}=${it.value}" }

    public companion object {
        public fun decodeFacts(encoded: String?): Map<String, Int> {
            if (encoded == null) return emptyMap()
            val bar = encoded.indexOf('|')
            if (bar < 0) return emptyMap()
            return encoded
                .substring(bar + 1)
                .split(',')
                .mapNotNull { kv ->
                    val eq = kv.indexOf('=')
                    if (eq <= 0) null
                    else kv.substring(0, eq) to (kv.substring(eq + 1).toIntOrNull() ?: 0)
                }
                .toMap()
        }

        public fun decodeDigest(encoded: String?): String? = encoded?.substringBefore('|')
    }
}

/**
 * One DAG node (section 3.1). A node runs only when a consumer needs it and its gate passes. [gate]
 * sees the facts of the node's inputs and returns a skip reason, or null to run.
 */
public class NodeDef(
    public val id: String,
    public val model: ModelId?,
    public val preprocVersion: Int,
    public val inputs: List<String> = emptyList(),
    public val space: IndexSpace? = null,
    public val streamWeight: Double = 1.0,
    public val gate: (Map<String, Map<String, Int>>) -> String? = { null },
)

/** `node_key = H(node_id, model_id@version, preproc_version, input digests...)` (section 3.4). */
public object NodeKeys {
    public fun key(node: NodeDef, modelVersion: String?, inputDigests: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun put(s: String) {
            md.update(s.toByteArray(Charsets.UTF_8))
            md.update(0)
        }
        put(node.id)
        put(node.model?.value ?: "-")
        put(modelVersion ?: "-")
        put(node.preprocVersion.toString())
        for (d in inputDigests) put(d)
        return hex(md.digest(), 16)
    }

    public fun hex(bytes: ByteArray, take: Int = bytes.size): String {
        val chars = "0123456789abcdef"
        val sb = StringBuilder(take * 2)
        for (i in 0 until take) {
            val b = bytes[i].toInt() and 0xff
            sb.append(chars[b ushr 4]).append(chars[b and 0xf])
        }
        return sb.toString()
    }
}

/** Seeds and skip decisions produced when a node completes. */
public class DagStep(public val seeds: List<Seed>, public val skips: List<Pair<Seed, String>>)

/**
 * Static per app version, instantiated lazily per asset. Only nodes with a registered executor are
 * part of the graph, so coverage can reach 100% on builds without (say) OCR.
 */
public class AnalysisDag(
    nodes: List<NodeDef>,
    private val versionOf: (ModelId) -> String?,
) {
    public val nodes: Map<String, NodeDef> = nodes.associateBy { it.id }
    private val dependents: Map<String, List<NodeDef>> =
        nodes.flatMap { n -> n.inputs.map { it to n } }.groupBy({ it.first }, { it.second })

    public fun node(id: String): NodeDef = nodes.getValue(id)

    public fun nodeFor(space: IndexSpace): List<NodeDef> = nodes.values.filter { it.space == space }

    /** Roots relevant to [spaces] plus the roots that feed a node of those spaces. */
    public fun rootSeeds(fp: ContentFp, rank: Int, spaces: Set<IndexSpace>): List<Seed> {
        val wanted = HashSet<String>()
        fun want(n: NodeDef) {
            if (!wanted.add(n.id)) return
            for (i in n.inputs) nodes[i]?.let { want(it) }
        }
        for (n in nodes.values) if (n.space != null && n.space in spaces) want(n)
        return wanted
            .mapNotNull { nodes[it] }
            .filter { it.inputs.isEmpty() }
            .map { Seed(fp, it.id, NodeKeys.key(it, it.model?.let(versionOf), emptyList()), rank) }
    }

    /**
     * After [node] completed with [output] for [fp]: compute dependents' keys from input digests
     * (early cutoff: an upgraded upstream that reproduces the same digest leaves downstream keys,
     * and therefore results, unchanged) and evaluate their gates.
     */
    public suspend fun onComplete(
        fp: ContentFp,
        node: String,
        output: NodeOutput,
        rank: Int,
        lookup: suspend (ContentFp, String) -> WorkItem?,
    ): DagStep {
        val seeds = ArrayList<Seed>()
        val skips = ArrayList<Pair<Seed, String>>()
        for (dep in dependents[node].orEmpty()) {
            val digests = ArrayList<String>(dep.inputs.size)
            val facts = HashMap<String, Map<String, Int>>()
            var ready = true
            for (input in dep.inputs) {
                if (input == node) {
                    digests += output.digest
                    facts[input] = output.facts
                    continue
                }
                val item = lookup(fp, input)
                if (item == null || item.state != WorkState.Done) {
                    ready = false
                    break
                }
                digests += NodeOutput.decodeDigest(item.outDigest) ?: ""
                facts[input] = NodeOutput.decodeFacts(item.outDigest)
            }
            if (!ready) continue
            val seed = Seed(fp, dep.id, NodeKeys.key(dep, dep.model?.let(versionOf), digests), rank)
            val reason = dep.gate(facts)
            if (reason != null) skips += seed to reason else seeds += seed
        }
        return DagStep(seeds, skips)
    }

    public companion object {
        public const val EMBED_IMAGE: String = "embed.image"
        public const val DETECT_OBJECTS: String = "detect.obj"
        public const val DETECT_FACES: String = "detect.face"
        public const val EMBED_FACES: String = "face.embed"
        public const val OCR_LATIN: String = "ocr.latin"

        public const val FACT_FACES: String = "faces"
        public const val FACT_TEXTY: String = "texty"

        /** The shipped graph, restricted to nodes that have an executor on this build. */
        public fun standard(available: Set<String>, versionOf: (ModelId) -> String?): AnalysisDag {
            val all =
                listOf(
                    NodeDef(
                        EMBED_IMAGE,
                        ModelId("embedder.semantic"),
                        1,
                        space = IndexSpace.Visual,
                        streamWeight = 2.0,
                    ),
                    NodeDef(
                        DETECT_OBJECTS,
                        ModelId("detector.object"),
                        1,
                        space = IndexSpace.Objects,
                    ),
                    NodeDef(DETECT_FACES, ModelId("detector.face"), 1, streamWeight = 1.0),
                    NodeDef(
                        EMBED_FACES,
                        ModelId("embedder.face"),
                        1,
                        inputs = listOf(DETECT_FACES),
                        space = IndexSpace.Faces,
                        gate = { f ->
                            if ((f[DETECT_FACES]?.get(FACT_FACES) ?: 0) > 0) null
                            else SkipReasons.NO_FACES
                        },
                    ),
                    NodeDef(
                        OCR_LATIN,
                        ModelId("ocr.latin"),
                        1,
                        inputs = listOf(EMBED_IMAGE),
                        space = IndexSpace.Text,
                        gate = { f ->
                            if ((f[EMBED_IMAGE]?.get(FACT_TEXTY) ?: 0) > 0) null
                            else SkipReasons.NOT_TEXTY
                        },
                    ),
                )
            val kept = all.filter { it.id in available && it.inputs.all { i -> i in available } }
            return AnalysisDag(kept, versionOf)
        }
    }
}

/**
 * Node ids whose declared model has weights on disk. A node with no model runs on code alone.
 * Pure: the runtime uses it to rebuild its graph when a pack is verified or removed while `:ml`
 * is alive, and tests can exercise the arithmetic without a runtime.
 */
public fun AnalysisDag.availableNodeIds(levelOf: (ModelId) -> ResidencyLevel): Set<String> =
    nodes.values
        .filter { node -> node.model == null || levelOf(node.model) != ResidencyLevel.Absent }
        .map { it.id }
        .toSet()

/**
 * Decode-once fan-out (section 3.1): a decoded variant lives only until the last consumer scheduled
 * *in this pass* took it. Never holds a buffer waiting for a model that is not resident; a later
 * pass re-decodes or reuses the grid thumbnail instead.
 */
public class DecodeCache<T : Any>(private val maxBytes: Long, private val release: (T) -> Unit) {
    private class Entry<T>(val value: T, val bytes: Long, var consumers: Int)

    private val entries = LinkedHashMap<String, Entry<T>>()
    private var bytes = 0L

    /** Returns false (and releases [value]) when the budget can't hold it. */
    @Synchronized
    public fun put(key: String, value: T, sizeBytes: Long, consumers: Int): Boolean {
        if (consumers <= 0 || sizeBytes > maxBytes) {
            release(value)
            return false
        }
        while (bytes + sizeBytes > maxBytes && entries.isNotEmpty()) {
            val eldest = entries.entries.first()
            entries.remove(eldest.key)
            bytes -= eldest.value.bytes
            release(eldest.value.value)
        }
        entries.remove(key)?.let {
            bytes -= it.bytes
            release(it.value)
        }
        entries[key] = Entry(value, sizeBytes, consumers)
        bytes += sizeBytes
        return true
    }

    /** Borrow for one consumer; call [done] after use. Null if not cached. */
    @Synchronized public fun borrow(key: String): T? = entries[key]?.value

    @Synchronized
    public fun done(key: String) {
        val e = entries[key] ?: return
        e.consumers--
        if (e.consumers <= 0) {
            entries.remove(key)
            bytes -= e.bytes
            release(e.value)
        }
    }

    @Synchronized
    public fun clear() {
        for (e in entries.values) release(e.value)
        entries.clear()
        bytes = 0
    }
}

/** Pass ordering for bulk (section 3.1): model-major sweeps unless every model fits together. */
public object PassPlanner {
    public enum class Order {
        ModelMajor,
        AssetMajor,
    }

    public fun choose(
        assets: Int,
        models: List<ModelDescriptor>,
        budgetBytes: Long,
        decodeNanos: Long,
        thumbnailReuse: Boolean,
    ): Order {
        if (models.size <= 1) return Order.ModelMajor
        val hotTotal = models.sumOf { it.bytes(app.luma.core.ml.api.ResidencyLevel.Hot) }
        if (hotTotal > budgetBytes) return Order.ModelMajor
        val loads = models.sumOf { it.reloadCost(app.luma.core.ml.api.ResidencyLevel.Mapped) }
        val perDecode = if (thumbnailReuse) decodeNanos / 4 else decodeNanos
        val modelMajor = loads + assets.toLong() * models.size * perDecode
        val assetMajor = loads + assets.toLong() * perDecode
        return if (assetMajor < modelMajor) Order.AssetMajor else Order.ModelMajor
    }
}
