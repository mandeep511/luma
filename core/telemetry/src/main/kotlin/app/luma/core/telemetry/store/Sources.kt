package app.luma.core.telemetry.store

import app.luma.core.telemetry.codec.Accumulator
import app.luma.core.telemetry.codec.Block
import app.luma.core.telemetry.codec.ByteSink
import app.luma.core.telemetry.codec.ByteSource
import app.luma.core.telemetry.codec.Framing
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Read-only view of a telemetry directory or `.lumatel` bundle; the decoder's only I/O seam. */
interface TelemetrySource {
    /**
     * File names directly inside [dir] (`"m"`, `"h"`, `"d"`, `"ev"`, `"crash"`), or `""` for the
     * root.
     */
    fun list(dir: String): List<String>

    fun read(path: String): ByteArray?
}

class DirSource(private val root: File) : TelemetrySource {
    override fun list(dir: String): List<String> =
        (if (dir.isEmpty()) root else File(root, dir)).list()?.sorted() ?: emptyList()

    override fun read(path: String): ByteArray? =
        File(root, path)
            .takeIf { it.isFile }
            ?.let {
                try {
                    it.readBytes()
                } catch (_: java.io.IOException) {
                    null
                }
            }
}

/** A `.lumatel` zip (segments, dict, events, summary) held in memory. */
class ZipSource(input: InputStream) : TelemetrySource {
    private val files = LinkedHashMap<String, ByteArray>()

    init {
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) files[e.name.replace('\\', '/')] = zip.readBytes()
            }
        }
    }

    override fun list(dir: String): List<String> {
        val prefix = if (dir.isEmpty()) "" else "$dir/"
        return files.keys
            .filter { it.startsWith(prefix) && !it.substring(prefix.length).contains('/') }
            .map { it.substring(prefix.length) }
            .sorted()
    }

    override fun read(path: String): ByteArray? = files[path]
}

/** Decodes segment files from any [TelemetrySource]. Pure functions, no writer state. */
object SegmentReader {
    /** `2026-10-09` -> bytes, preferring the Deflated file when both forms exist. */
    fun readFiles(source: TelemetrySource, tier: Tier): List<Pair<String, ByteArray>> {
        val names = source.list(tier.dir)
        val keys =
            names
                .mapNotNull { n ->
                    when {
                        n.endsWith(Layout.CLOSED_EXT) -> n.removeSuffix(Layout.CLOSED_EXT)
                        n.endsWith(Layout.OPEN_EXT) -> n.removeSuffix(Layout.OPEN_EXT)
                        else -> null
                    }
                }
                .distinct()
                .sorted()
        val out = ArrayList<Pair<String, ByteArray>>()
        for (k in keys) {
            val z = source.read("${tier.dir}/$k${Layout.CLOSED_EXT}")
            val bytes =
                if (z != null) Layout.inflate(z)
                else source.read("${tier.dir}/$k${Layout.OPEN_EXT}")
            if (bytes != null) out.add(k to bytes)
        }
        return out
    }

    /**
     * Every valid block of [tier], oldest first. Blocks of the hour and day tiers that share a
     * start (a restart inside the period) are merged, exactly, into one.
     */
    fun readBlocks(source: TelemetrySource, tier: Tier): List<Block> {
        val all = ArrayList<Block>()
        for ((_, bytes) in readFiles(source, tier)) all.addAll(Block.decodeAll(bytes))
        all.sortBy { it.windowStartMin }
        if (tier == Tier.Minute) return all
        val merged = ArrayList<Block>()
        var i = 0
        while (i < all.size) {
            var j = i + 1
            while (j < all.size && all[j].windowStartMin == all[i].windowStartMin) j++
            merged.add(
                if (j - i == 1) all[i]
                else Accumulator.merge(all.subList(i, j), all[i].windowStartMin)
            )
            i = j
        }
        return merged
    }
}

/** One sparse event (section 5.2). */
class EventRecord(
    val tsMs: Long,
    val defId: Int,
    val packed: Long,
    val a: Long,
    val b: Long,
    val isProtected: Boolean,
)

/**
 * Events in `ev/{s,p}-NNNNNN.evt`: 64 KB files of CRC framed chunks. `p-` files hold protected
 * events (errors, crashes, exits) that are never sampled out and evicted last.
 */
class EventStore(private val root: File, private val maxFileBytes: Int = 64 * 1024) {
    private val sinks = arrayOf(ByteSink(512), ByteSink(512)) // [sampled, protected]
    private val counts = IntArray(2)
    private val bodies = arrayOf(ByteSink(512), ByteSink(512))
    private val bases = LongArray(2)

    /** Buffers an event; call [persist] to write. Timestamps within a chunk are zigzag deltas. */
    fun add(isProtected: Boolean, tsMs: Long, defId: Int, packed: Long, a: Long, b: Long) {
        val c = if (isProtected) 1 else 0
        val body = bodies[c]
        if (counts[c] == 0) bases[c] = tsMs
        body.zigzag(tsMs - bases[c])
        body.varint(defId)
        body.zigzag(packed)
        body.zigzag(a)
        body.zigzag(b)
        counts[c]++
    }

    val pendingEvents: Int
        get() = counts[0] + counts[1]

    fun persist(sync: Boolean) {
        for (c in 0..1) {
            if (counts[c] == 0) continue
            val head = ByteSink(16)
            head.varint(bases[c])
            head.varint(counts[c])
            head.bytes(bodies[c].buf, 0, bodies[c].size)
            sinks[c].reset()
            Framing.write(sinks[c], MAGIC, VERSION, head)
            val dir = File(root, Layout.EVENTS_DIR).also { it.mkdirs() }
            val prefix = if (c == 1) "p-" else "s-"
            val files =
                dir.listFiles { f -> f.name.startsWith(prefix) }?.sortedBy { it.name }
                    ?: emptyList()
            val last = files.lastOrNull()
            val target =
                if (last != null && last.length() + sinks[c].size <= maxFileBytes) last
                else
                    File(
                        dir,
                        prefix +
                            "%06d".format((last?.name?.substring(2, 8)?.toIntOrNull() ?: -1) + 1) +
                            ".evt",
                    )
            java.io.FileOutputStream(target, true).use {
                it.write(sinks[c].buf, 0, sinks[c].size)
                it.flush()
                if (sync) it.fd.sync()
            }
            bodies[c].reset()
            counts[c] = 0
        }
    }

    companion object {
        const val MAGIC = 0x45
        const val VERSION = 1

        fun read(source: TelemetrySource): List<EventRecord> {
            val out = ArrayList<EventRecord>()
            for (name in source.list(Layout.EVENTS_DIR)) {
                if (!name.endsWith(".evt")) continue
                val bytes = source.read("${Layout.EVENTS_DIR}/$name") ?: continue
                val prot = name.startsWith("p-")
                for (f in Framing.scan(bytes, MAGIC)) {
                    if (f.version > VERSION) continue
                    try {
                        val s = ByteSource(bytes, f.bodyOffset, f.bodyOffset + f.bodyLength)
                        val base = s.varint()
                        val n = s.varintInt()
                        repeat(n) {
                            val ts = base + s.zigzag()
                            val def = s.varintInt()
                            out.add(EventRecord(ts, def, s.zigzag(), s.zigzag(), s.zigzag(), prot))
                        }
                    } catch (_: app.luma.core.telemetry.codec.CodecException) {}
                }
            }
            out.sortBy { it.tsMs }
            return out
        }
    }
}
