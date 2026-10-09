package app.luma.core.telemetry.codec

import java.io.File

enum class DefKind(val code: Int) {
    Counter(0),
    Gauge(1),
    Histogram(2),
    Event(3);

    companion object {
        fun of(code: Int): DefKind = entries.firstOrNull { it.code == code } ?: Counter
    }
}

/**
 * A persisted series or event definition. Ids never change once assigned, even though runtime slot
 * offsets can change between app versions. Self-describing, so a desktop decoder needs no app code.
 */
class SeriesDef(
    val id: Int,
    val kind: DefKind,
    val unit: String,
    val subBits: Int,
    val lo: Long,
    val hi: Long,
    val name: String,
    val labels: List<String>,
    /** Events only: survives quota eviction longest. */
    val isProtected: Boolean = false,
) {
    val key: String
        get() = if (labels.isEmpty()) name else "$name{${labels.joinToString(",")}}"
}

/**
 * Append-only `dict.bin` (section 5.1). Each entry is its own CRC frame, entry bodies are length
 * delimited, and unknown trailing fields are ignored, so a newer dictionary decodes in an older
 * reader and an old file decodes against a newer one.
 */
class Dictionary(private val file: File?) {
    private val byKey = HashMap<String, SeriesDef>()
    private val byId = HashMap<Int, SeriesDef>()
    private var nextId = 1
    private val pending = ByteSink(512)
    private val scratch = ByteSink(256)

    init {
        if (file != null && file.exists()) load(file.readBytes())
    }

    private fun load(bytes: ByteArray) {
        for (f in Framing.scan(bytes, MAGIC)) {
            if (f.version > VERSION) continue
            try {
                val d = decode(ByteSource(bytes, f.bodyOffset, f.bodyOffset + f.bodyLength))
                register(d)
            } catch (_: CodecException) {}
        }
    }

    private fun register(d: SeriesDef) {
        byKey[d.key] = d
        byId[d.id] = d
        if (d.id >= nextId) nextId = d.id + 1
    }

    val entries: Collection<SeriesDef>
        get() = byId.values.sortedBy { it.id }

    operator fun get(id: Int): SeriesDef? = byId[id]

    fun find(key: String): SeriesDef? = byKey[key]

    /** Assigns the next id the first time a series is persisted; stable afterwards. */
    fun idFor(
        kind: DefKind,
        unit: String,
        subBits: Int,
        lo: Long,
        hi: Long,
        name: String,
        labels: List<String>,
        isProtected: Boolean = false,
    ): Int {
        val key = if (labels.isEmpty()) name else "$name{${labels.joinToString(",")}}"
        byKey[key]?.let {
            return it.id
        }
        val d = SeriesDef(nextId, kind, unit, subBits, lo, hi, name, labels, isProtected)
        register(d)
        scratch.reset()
        encode(d, scratch)
        Framing.write(pending, MAGIC, VERSION, scratch)
        return d.id
    }

    /** Writes entries added since the last call. */
    fun persist(sync: Boolean = false) {
        val f = file ?: return
        if (pending.size == 0) return
        f.parentFile?.mkdirs()
        java.io.FileOutputStream(f, true).use { out ->
            out.write(pending.buf, 0, pending.size)
            out.flush()
            if (sync) out.fd.sync()
        }
        pending.reset()
    }

    /**
     * Rewrites `dict.bin` from memory (after the telemetry directory was deleted), so ids already
     * handed to the flusher stay valid for blocks written afterwards.
     */
    fun rewriteAll(sync: Boolean = false) {
        pending.reset()
        for (d in entries) {
            scratch.reset()
            encode(d, scratch)
            Framing.write(pending, MAGIC, VERSION, scratch)
        }
        file?.delete()
        persist(sync)
    }

    companion object {
        const val MAGIC = 0x44
        const val VERSION = 1

        fun encode(d: SeriesDef, out: ByteSink) {
            out.varint(d.id)
            out.u8(d.kind.code)
            out.u8(if (d.isProtected) 1 else 0)
            out.u8(d.subBits)
            out.varint(d.lo)
            out.varint(d.hi)
            out.string(d.unit)
            out.string(d.name)
            out.varint(d.labels.size)
            for (l in d.labels) out.string(l)
        }

        fun decode(s: ByteSource): SeriesDef {
            val id = s.varintInt()
            val kind = DefKind.of(s.u8())
            val flags = s.u8()
            val subBits = s.u8()
            val lo = s.varint()
            val hi = s.varint()
            val unit = s.string()
            val name = s.string()
            val n = s.varintInt()
            val labels = ArrayList<String>(n)
            for (i in 0 until n) labels.add(s.string())
            // Anything after this point was added by a newer writer; the frame length skips it.
            return SeriesDef(id, kind, unit, subBits, lo, hi, name, labels, flags and 1 != 0)
        }

        /** Decodes dictionary bytes without touching disk (desktop decoder, bundles). */
        fun fromBytes(bytes: ByteArray): Dictionary {
            val d = Dictionary(null)
            d.load(bytes)
            return d
        }
    }
}
