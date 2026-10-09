package app.luma.core.telemetry.store

import app.luma.core.telemetry.codec.Block
import app.luma.core.telemetry.codec.ByteSink
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId

/**
 * Append-only segment files under `telemetry/` (sections 5.1, 5.2). Blocks are buffered by the
 * flusher every minute and written every few minutes; closed periods are Deflated to `.segz`. A
 * torn tail fails its CRC and is skipped by the reader. Everything here runs on `luma-telemetry`.
 */
class SegmentStore(
    val root: File,
    val zone: ZoneId = ZoneId.of("UTC"),
    private val freeSpace: () -> Long = { root.usableSpace },
    private val minFreeBytes: Long = 200L * 1024 * 1024,
) {
    private class Key(val tier: Tier, val key: String) {
        override fun equals(other: Any?) = other is Key && other.tier == tier && other.key == key

        override fun hashCode() = tier.hashCode() * 31 + key.hashCode()
    }

    private val pending = LinkedHashMap<Key, ByteSink>()
    private val scratch = ByteSink(2048)

    fun dir(tier: Tier): File = File(root, tier.dir)

    /**
     * False when the block was dropped because device storage is low (hour and day still write).
     */
    fun append(tier: Tier, block: Block): Boolean {
        if (tier == Tier.Minute && freeSpace() < minFreeBytes) return false
        val k = Key(tier, Layout.key(tier, block.windowStartMin, zone))
        val sink = pending.getOrPut(k) { ByteSink(4096) }
        Block.encode(block, sink, scratch)
        return true
    }

    /** Bytes buffered and not yet on disk. */
    val pendingBytes: Int
        get() = pending.values.sumOf { it.size }

    /** Writes buffered blocks. [sync] fsyncs, used only on `ON_STOP` and at rollover. */
    fun persist(sync: Boolean) {
        for ((k, sink) in pending) {
            if (sink.size == 0) continue
            writeOut(k.tier, k.key, sink, sync)
            sink.reset()
        }
        pending.clear()
        for (t in Tier.entries) compressClosed(t)
    }

    private fun writeOut(tier: Tier, key: String, sink: ByteSink, sync: Boolean) {
        val dir = dir(tier)
        dir.mkdirs()
        val seg = File(dir, key + Layout.OPEN_EXT)
        val segz = File(dir, key + Layout.CLOSED_EXT)
        if (!seg.exists() && segz.exists()) {
            // A closed period receives a late block (catch-up rollup): rewrite it atomically.
            val old = Layout.inflate(segz.readBytes())
            val merged = ByteSink(old.size + sink.size)
            merged.bytes(old)
            merged.bytes(sink.buf, 0, sink.size)
            writeAtomic(segz, Layout.deflate(merged.buf, 0, merged.size))
            return
        }
        FileOutputStream(seg, true).use { out ->
            out.write(sink.buf, 0, sink.size)
            out.flush()
            if (sync) out.fd.sync()
        }
    }

    /** Deflates every `.seg` older than the newest period of [tier] (day rollover, section 5.1). */
    fun compressClosed(tier: Tier) {
        val dir = dir(tier)
        val files = dir.listFiles() ?: return
        val newest = files.mapNotNull { keyOf(it) }.maxOrNull() ?: return
        for (f in files) {
            if (!f.name.endsWith(Layout.OPEN_EXT)) continue
            val key = f.name.removeSuffix(Layout.OPEN_EXT)
            if (key >= newest) continue
            val z = File(dir, key + Layout.CLOSED_EXT)
            if (!z.exists()) {
                val bytes = f.readBytes()
                writeAtomic(z, Layout.deflate(bytes))
            }
            f.delete() // also cleans up after a crash between the rename and the delete
        }
    }

    private fun keyOf(f: File): String? =
        when {
            f.name.endsWith(Layout.CLOSED_EXT) -> f.name.removeSuffix(Layout.CLOSED_EXT)
            f.name.endsWith(Layout.OPEN_EXT) -> f.name.removeSuffix(Layout.OPEN_EXT)
            else -> null
        }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use {
            it.write(bytes)
            it.flush()
            it.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** All blocks of [tier] in time order; hour and day duplicates (restarts) are merged. */
    fun readBlocks(tier: Tier): List<Block> = SegmentReader.readBlocks(DirSource(root), tier)
}
