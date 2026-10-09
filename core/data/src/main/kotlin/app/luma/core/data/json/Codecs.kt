package app.luma.core.data.json

import app.luma.core.model.AdjustParam
import app.luma.core.model.AiFilter
import app.luma.core.model.EditNode
import app.luma.core.model.EditRecipe
import app.luma.core.model.FolderId
import app.luma.core.model.ImageQuery
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import app.luma.core.model.PersonId
import app.luma.core.model.ProvenanceSignal
import app.luma.core.model.ProvenanceTier
import app.luma.core.model.ReferenceCheck
import app.luma.core.model.ReferenceCheckResult
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SignalKind
import app.luma.core.model.SourceId
import app.luma.core.model.TimeRange
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// JSON codecs for persisted documents. They use the kotlinx.serialization JSON tree API (no
// compiler plugin, no reflection) and are pure functions: callers run them off the main thread.
// Decoding is lenient towards newer writers (unknown fields ignored, unknown nodes preserved as
// `Unsupported`) and never throws on malformed input; it returns null instead.

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull

private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

private fun parseObject(json: String): JsonObject? =
    try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private fun parseArray(json: String): JsonArray? =
    try {
        Json.parseToJsonElement(json) as? JsonArray
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

/**
 * Edit recipe document: `{"schema":1,"fp":"…","nodes":[{"op":"rotate","quarterTurns":1}, …]}`
 * with node names `rotate`, `flip`, `straighten`, `crop`, `adjust` (see [EditNode]). Adjust
 * parameters map by enum name, so the editor's own enum can mirror them.
 */
object EditRecipeCodec {
    fun encode(recipe: EditRecipe): String =
        buildJsonObject {
                put("schema", recipe.schema)
                put("fp", recipe.sourceFingerprint)
                put(
                    "nodes",
                    buildJsonArray {
                        for (node in recipe.nodes) add(encodeNode(node))
                    },
                )
            }
            .toString()

    private fun encodeNode(node: EditNode): JsonObject =
        when (node) {
            is EditNode.Rotate ->
                buildJsonObject {
                    put("op", "rotate")
                    put("quarterTurns", node.quarterTurns)
                }
            is EditNode.Flip ->
                buildJsonObject {
                    put("op", "flip")
                    put("horizontal", node.horizontal)
                }
            is EditNode.Straighten ->
                buildJsonObject {
                    put("op", "straighten")
                    put("degrees", node.degrees)
                }
            is EditNode.Crop ->
                buildJsonObject {
                    put("op", "crop")
                    put("cx", node.rect.cx)
                    put("cy", node.rect.cy)
                    put("w", node.rect.w)
                    put("h", node.rect.h)
                }
            is EditNode.Adjust ->
                buildJsonObject {
                    put("op", "adjust")
                    put("param", node.param.name)
                    put("value", node.value)
                }
            is EditNode.Unsupported -> buildJsonObject { put("op", node.op) }
        }

    /** Null only for documents that are not recipes at all. */
    fun decode(json: String): EditRecipe? {
        val root = parseObject(json) ?: return null
        val nodes = root.arr("nodes") ?: return null
        val out = ArrayList<EditNode>(nodes.size)
        for (element in nodes) {
            val o = element as? JsonObject ?: continue
            out += decodeNode(o)
        }
        return EditRecipe(
            schema = root.int("schema") ?: EditRecipe.SCHEMA,
            sourceFingerprint = root.str("fp").orEmpty(),
            nodes = out,
        )
    }

    private fun decodeNode(o: JsonObject): EditNode {
        val op = o.str("op") ?: return EditNode.Unsupported("?")
        return when (op) {
            "rotate" -> o.int("quarterTurns")?.let { EditNode.Rotate(Math.floorMod(it, 4)) }
            "flip" -> EditNode.Flip(o.bool("horizontal") ?: true)
            "straighten" -> o.float("degrees")?.let(EditNode::Straighten)
            "crop" -> {
                val cx = o.float("cx")
                val cy = o.float("cy")
                val w = o.float("w")
                val h = o.float("h")
                if (cx != null && cy != null && w != null && h != null) EditNode.Crop(NormRect(cx, cy, w, h))
                else null
            }
            "adjust" -> {
                val param = o.str("param")?.let { name -> AdjustParam.entries.firstOrNull { it.name == name } }
                val value = o.float("value")
                when {
                    param != null && value != null -> EditNode.Adjust(param, value.coerceIn(-1f, 1f))
                    else -> EditNode.Unsupported("adjust:${o.str("param")}")
                }
            }
            else -> EditNode.Unsupported(op)
        } ?: EditNode.Unsupported(op)
    }

    /** Non-neutral steps, for "N edits" badges. */
    fun stepCount(recipe: EditRecipe): Int =
        recipe.nodes.count { node ->
            when (node) {
                is EditNode.Rotate -> node.quarterTurns % 4 != 0
                is EditNode.Straighten -> node.degrees != 0f
                is EditNode.Crop -> node.rect != NormRect.Full
                is EditNode.Adjust -> node.value != 0f
                is EditNode.Flip, is EditNode.Unsupported -> true
            }
        }
}

/**
 * Saved searches (live collections, recents). Versioned (`"v":1`) so a later semantic-query
 * format can migrate old ones.
 */
object SearchQueryCodec {
    private const val VERSION = 1

    fun encode(query: SearchQuery): String = toJson(query).toString()

    fun toJson(query: SearchQuery): JsonObject =
        buildJsonObject {
            put("v", VERSION)
            query.text?.let { put("text", it) }
            query.image?.let { img ->
                put(
                    "image",
                    buildJsonObject {
                        put("media", img.mediaId.value)
                        img.region?.let { put("region", box(it)) }
                    },
                )
            }
            val s = query.scope
            if (s.people.isNotEmpty()) put("people", longs(s.people.map { it.value }))
            s.time?.let { t ->
                put(
                    "time",
                    buildJsonObject {
                        t.fromMillis?.let { put("from", it) }
                        t.toMillis?.let { put("to", it) }
                    },
                )
            }
            if (s.sources.isNotEmpty()) put("sources", longs(s.sources.map { it.value }))
            if (s.folders.isNotEmpty()) put("folders", longs(s.folders.map { it.value }))
            if (s.kinds.isNotEmpty()) put("kinds", buildJsonArray { s.kinds.sorted().forEach { add(JsonPrimitive(it.name)) } })
            if (s.favoritesOnly) put("favorites", true)
            s.ai?.let { put("ai", it.name) }
            if (s.includeAiEstimates) put("aiEstimates", true)
            if (query.moreLike.isNotEmpty()) put("more", longs(query.moreLike.map { it.value }))
            if (query.lessLike.isNotEmpty()) put("less", longs(query.lessLike.map { it.value }))
        }

    /** A stable identity for de-duplicating recents (sets sorted, text normalized). */
    fun key(query: SearchQuery): String =
        encode(query.copy(text = query.text?.trim()?.lowercase()?.replace(Regex("\\s+"), " ")))

    fun decode(json: String): SearchQuery? {
        val o = parseObject(json) ?: return null
        val image =
            o.obj("image")?.let { img ->
                val media = img.long("media") ?: return@let null
                ImageQuery(MediaId(media), img.obj("region")?.let(::unbox))
            }
        val time =
            o.obj("time")?.let { t -> TimeRange(t.long("from"), t.long("to")) }
        val kinds =
            o.arr("kinds")?.mapNotNull { e ->
                val name = (e as? JsonPrimitive)?.contentOrNull
                MediaKind.entries.firstOrNull { it.name == name }
            }?.toSet().orEmpty()
        val ai = o.str("ai")?.let { name -> AiFilter.entries.firstOrNull { it.name == name } }
        return SearchQuery(
            text = o.str("text"),
            image = image,
            scope =
                SearchScope(
                    people = o.longs("people").map(::PersonId).toSet(),
                    time = time,
                    sources = o.longs("sources").map(::SourceId).toSet(),
                    folders = o.longs("folders").map(::FolderId).toSet(),
                    kinds = kinds,
                    favoritesOnly = o.bool("favorites") ?: false,
                    ai = ai,
                    includeAiEstimates = o.bool("aiEstimates") ?: false,
                ),
            moreLike = o.longs("more").map(::MediaId),
            lessLike = o.longs("less").map(::MediaId),
        )
    }

    private fun longs(values: List<Long>): JsonArray = buildJsonArray { values.sorted().forEach { add(JsonPrimitive(it)) } }

    private fun JsonObject.longs(key: String): List<Long> =
        arr(key)?.mapNotNull { (it as? JsonPrimitive)?.longOrNull }.orEmpty()

    private fun box(b: NormBox): JsonObject =
        buildJsonObject {
            put("l", b.left)
            put("t", b.top)
            put("r", b.right)
            put("b", b.bottom)
        }

    private fun unbox(o: JsonObject): NormBox? {
        val l = o.float("l") ?: return null
        val t = o.float("t") ?: return null
        val r = o.float("r") ?: return null
        val b = o.float("b") ?: return null
        return NormBox(l, t, r, b)
    }
}

/** "Show evidence" rows stored with a provenance result. */
object ProvenanceSignalCodec {
    fun encode(signals: List<ProvenanceSignal>): String =
        buildJsonArray {
                for (s in signals) {
                    add(
                        buildJsonObject {
                            put("kind", s.kind.name)
                            put("tier", s.tier.name)
                            s.field?.let { put("field", it) }
                            s.value?.let { put("value", it) }
                            s.issuer?.let { put("issuer", it) }
                            put("present", s.present)
                            s.failure?.let { put("failure", it) }
                        }
                    )
                }
            }
            .toString()

    fun decode(json: String): List<ProvenanceSignal> {
        val arr = parseArray(json) ?: return emptyList()
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val kind = o.str("kind")?.let { n -> SignalKind.entries.firstOrNull { it.name == n } } ?: return@mapNotNull null
            val tier = o.str("tier")?.let { n -> ProvenanceTier.entries.firstOrNull { it.name == n } } ?: return@mapNotNull null
            ProvenanceSignal(
                kind = kind,
                tier = tier,
                field = o.str("field"),
                value = o.str("value"),
                issuer = o.str("issuer"),
                present = o.bool("present") ?: true,
                failure = o.str("failure"),
            )
        }
    }
}

/** Reference-photo quality checks. */
object ReferenceChecksCodec {
    fun encode(checks: List<ReferenceCheckResult>): String =
        buildJsonArray {
                for (c in checks) {
                    add(
                        buildJsonObject {
                            put("check", c.check.name)
                            put("passed", c.passed)
                            put("fix", c.fix)
                        }
                    )
                }
            }
            .toString()

    fun decode(json: String?): List<ReferenceCheckResult> {
        if (json == null) return emptyList()
        val arr = parseArray(json) ?: return emptyList()
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val check = o.str("check")?.let { n -> ReferenceCheck.entries.firstOrNull { it.name == n } } ?: return@mapNotNull null
            ReferenceCheckResult(check, o.bool("passed") ?: false, o.str("fix"))
        }
    }
}
