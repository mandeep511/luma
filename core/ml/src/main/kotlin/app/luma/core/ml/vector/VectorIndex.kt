package app.luma.core.ml.vector

import app.luma.core.ml.api.RankedHits
import app.luma.core.ml.api.Scope
import app.luma.core.ml.space.MixedSpaceException
import app.luma.core.ml.space.VectorSpace
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Tiered flat vector index (ml-runtime.md section 6, decision D4): per item `dims`-D int8 with a
 * per-dimension scale (256 B at 256-D) plus `dims` sign bits (32 B), in append-only mmap'd
 * segments. Search is a three-stage scan:
 *
 * - Stage A: Hamming distance on sign bits (popcount over 4 longs/row) -> top [stageA];
 * - Stage B: int8 query x int8 rows -> top [stageB] (emitted as the coarse partial);
 * - Stage C: fp32 query x dequantized int8 rows -> final order (no fp16 tier, per D4).
 *
 * Exact filtering is a privacy requirement: hidden (locked/excluded) and dead (deleted/revoked)
 * rows are masked by a copy-on-write bitset *before* scoring, and the caller's [Scope] is applied
 * in stage A, so filtered vectors are never scored at all.
 *
 * Durability (section 1.6): vectors are a WAL and the ledger is the commit point. [append] writes
 * rows and returns their global seq; [flush] fsyncs once per quantum; on open, [recover] truncates
 * to the highest seq the ledger committed, so a crash never leaves an orphan vector.
 *
 * Threads: one writer (the bulk lane) and any number of readers (C0 lanes). Rows are published by a
 * volatile count after their bytes are written; masks are replaced, never mutated.
 */
public class VectorIndex(
    private val dir: File,
    public val dims: Int,
    /** Per-dimension dequantization scale (corpus max |x| / 127), from the model pack. */
    scales: FloatArray? = null,
    private val segmentRows: Int = 16_384,
    private val stageA: Int = 2_000,
    private val stageB: Int = 200,
) : AutoCloseable {
    init {
        require(dims % 64 == 0) { "dims must be a multiple of 64" }
    }

    private val words = dims / 64
    private val bitsBytes = dims / 8
    public val scale: FloatArray = scales?.copyOf() ?: FloatArray(dims) { DEFAULT_CLIP / 127f }
    private val segments = CopyOnWriteArrayList<Segment>()

    @Volatile private var count: Int = 0

    /**
     * Rows whose bytes are fsynced. [count] advances when [append] writes to the mapped segments;
     * this advances only in [recover] (already-durable rows) and after [flush] fsyncs. A recovery
     * may treat a row below this watermark as durable; a row above it is still an uncommitted WAL
     * tail even though it is readable from memory.
     */
    @Volatile private var durableRows: Int = 0
    private val rowsOf = HashMap<Long, IntArrayList>()
    private val hidden = HashSet<Long>()
    private val lock = Any()

    private inner class Segment(val index: Int) {
        private val bitsFile = File(dir, "seg-%04d.bits".format(index))
        private val i8File = File(dir, "seg-%04d.i8".format(index))
        private val idsFile = File(dir, "seg-%04d.ids".format(index))
        val bits: MappedByteBuffer = map(bitsFile, segmentRows.toLong() * bitsBytes)
        val i8: MappedByteBuffer = map(i8File, segmentRows.toLong() * dims)
        val ids: MappedByteBuffer = map(idsFile, segmentRows.toLong() * 8)

        /** Invisible rows (dead or hidden). Replaced wholesale on change (copy-on-write). */
        @Volatile var mask: LongArray = LongArray((segmentRows + 63) / 64)

        @Volatile var dirty = false

        fun force() {
            if (!dirty) return
            bits.force()
            i8.force()
            ids.force()
            dirty = false
        }
    }

    private fun map(file: File, size: Long): MappedByteBuffer =
        RandomAccessFile(file, "rw").use { raf ->
            if (raf.length() < size) raf.setLength(size)
            raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, size).also {
                it.order(ByteOrder.LITTLE_ENDIAN)
            }
        }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Opens existing segments and truncates the WAL tail. Rebuilds the id -> rows map and reapplies
     * dead/hidden sets.
     *
     * [committedRows] is the ledger's highest committed seq + 1, but it is a **lower-bound hint**,
     * never an upper one: this index also keeps its own durable watermark ([ROWS], written by
     * [flush]) and, for indexes written before that file existed, infers the last written row from
     * the segment id slots. The row count is `max(committedRows, durable)`.
     *
     * Why the hint cannot be trusted alone: the ledger's `maxPayloadRef` is global across node
     * keys, so a space migration that re-keys the ledger (or purges the old key's rows) reports 0
     * while the index still holds a complete, space-tagged corpus. Truncating to that hint is
     * exactly how an aborted migration zeroed the active index on device. Rows past the last flush
     * are still an orphan WAL tail and are dropped. Serving a row the ledger later failed to commit
     * is harmless: delivery joins the committed ledger rows, so an uncommitted vector is never
     * published.
     */
    public fun recover(committedRows: Int) {
        synchronized(lock) {
            dir.mkdirs()
            segments.clear()
            rowsOf.clear()
            val durable = readRows() ?: inferDurableRows()
            val rows = maxOf(committedRows, durable).coerceAtLeast(0)
            if (rows > committedRows) {
                android.util.Log.w(
                    "LumaIndex",
                    "vector index kept $rows durable rows (ledger hint=$committedRows): " +
                        "the ledger must not truncate a written corpus",
                )
            }
            val segCount = (rows + segmentRows - 1) / segmentRows
            for (s in 0 until maxOf(segCount, 1)) segments += Segment(s)
            // Segments past the committed tail are an uncommitted WAL: drop them.
            dir.listFiles()?.forEach { f ->
                val n =
                    f.name.removePrefix("seg-").substringBefore('.').toIntOrNull() ?: return@forEach
                if (f.name.startsWith("seg-") && n >= maxOf(segCount, 1)) f.delete()
            }
            count = rows
            // Everything below the recovered watermark was already durable before this process
            // opened the index; nothing above it exists yet.
            durableRows = rows
            for (row in 0 until rows) {
                val seg = segments[row / segmentRows]
                val id = seg.ids.getLong((row % segmentRows) * 8)
                rowsOf.getOrPut(id) { IntArrayList() }.add(row)
            }
            readIds(File(dir, HIDDEN)).forEach { hidden += it }
            val dead = readBits(File(dir, DEAD), rows)
            for (seg in segments) {
                val m = LongArray((segmentRows + 63) / 64)
                val base = seg.index * segmentRows
                for (r in 0 until segmentRows) {
                    val g = base + r
                    if (g >= rows) break
                    if (dead.get(g)) m[r ushr 6] = m[r ushr 6] or (1L shl (r and 63))
                }
                seg.mask = m
            }
            if (hidden.isNotEmpty()) applyMask(hidden.toList(), set = true)
        }
    }

    public val size: Int
        get() = count

    // ------------------------------------------------------------------ space identity

    private val spaceFile = File(dir, SPACE_HEADER)

    @Volatile private var declaredSpace: VectorSpace? = null

    /**
     * The identity this index was written in, or null before the first append. Persisted beside the
     * segments, so a restart compares the *durable* identity, not a memory copy.
     */
    public fun space(): VectorSpace? {
        declaredSpace?.let {
            return it
        }
        if (!spaceFile.exists()) return null
        val marker = runCatching { spaceFile.readText() }.getOrNull()?.trim().orEmpty()
        if (marker.isEmpty()) return null
        return VectorSpace.parse(marker).also { declaredSpace = it }
    }

    /**
     * Persist [space] as this index's identity. Written atomically (temp + fsync + rename) and
     * always before the first row of the batch, so a crash can leave an empty index with an
     * identity — never rows with no identity.
     *
     * [force] is only for publishing a migration target whose record was already persisted; a plain
     * append must never relabel a corpus.
     */
    public fun declareSpace(space: VectorSpace, force: Boolean = false) {
        synchronized(lock) {
            val current = space()
            if (current == space) return
            if (current != null && !force) throw MixedSpaceException(current, space)
            dir.mkdirs()
            val tmp = File(dir, "$SPACE_HEADER.tmp")
            RandomAccessFile(tmp, "rw").use { raf ->
                raf.setLength(0)
                raf.write(space.marker().toByteArray(Charsets.UTF_8))
                raf.fd.sync()
            }
            replaceFile(tmp, spaceFile)
            declaredSpace = space
        }
    }

    /** Refuse to rank a query from a space this index was not written in. */
    public fun requireSpace(expected: VectorSpace) {
        val current = space()
        if (current != null && current != expected) throw MixedSpaceException(current, expected)
    }

    // ------------------------------------------------------------------ writes (bulk lane)

    /**
     * Appends one row per asset id ([vector] is L2-normalized fp32, length >= [dims]). Older rows
     * of the same asset are tombstoned (re-embedding). Returns the seq of the last row written. Not
     * visible to the ledger until [flush] and the ledger commit.
     *
     * When [space] is given the batch identity is checked against (or written to) the index header
     * before a single row lands, so a CPU fallback mid-migration is rejected instead of mixing a
     * second space into the corpus.
     */
    public fun append(assetIds: List<Long>, vector: FloatArray, space: VectorSpace? = null): Long {
        if (space != null) declareSpace(space)
        synchronized(lock) {
            var last = -1L
            for (id in assetIds) {
                val row = count
                val segIndex = row / segmentRows
                while (segments.size <= segIndex) segments += Segment(segments.size)
                val seg = segments[segIndex]
                val r = row % segmentRows
                writeRow(seg, r, vector)
                seg.ids.putLong(r * 8, id)
                seg.dirty = true
                rowsOf[id]?.let { old -> markDead(old.toArray()) }
                rowsOf.getOrPut(id) { IntArrayList() }.add(row)
                if (id in hidden) setMaskBit(row, true)
                count = row + 1 // publish after the bytes are written
                last = row.toLong()
            }
            return last
        }
    }

    private fun writeRow(seg: Segment, r: Int, v: FloatArray) {
        val i8Base = r * dims
        val bitsBase = r * bitsBytes
        for (w in 0 until words) {
            var word = 0L
            for (b in 0 until 64) {
                val d = w * 64 + b
                if (v[d] > 0f) word = word or (1L shl b)
            }
            seg.bits.putLong(bitsBase + w * 8, word)
        }
        for (d in 0 until dims) {
            val q = (v[d] / scale[d]).roundToInt().coerceIn(-127, 127)
            seg.i8.put(i8Base + d, q.toByte())
        }
    }

    /** fsync once per quantum, before the ledger commit. */
    public fun flush() {
        for (s in segments) s.force()
        synchronized(lock) {
            if (deadDirty) persistDead()
            // The index's own durable high-water mark. Written after the segments are fsynced and
            // before the ledger commit, so a restart can never shrink a written corpus to a
            // misleading ledger hint (see [recover]).
            writeRows(count)
            // The segment data for every row below [count] is fsynced above; only now may a
            // recovery certify those rows without inventing durability.
            durableRows = count
        }
    }

    // ------------------------------------------------------------------ privacy masks

    /** Deleted / revoked: tombstone every row of [assetIds] (persisted). */
    public fun forget(assetIds: List<Long>) {
        synchronized(lock) {
            applyMask(assetIds, set = true, forget = true)
            hidden.removeAll(assetIds.toSet())
            persistDead()
            writeIds(File(dir, HIDDEN), hidden)
        }
    }

    /**
     * Tombstones every live row (persisted): a purge that deleted the evidence these vectors were
     * derived from. Rows already dead stay dead; rows appended after this call are untouched — they
     * are new evidence, not the purged generation.
     */
    public fun forgetAll() {
        synchronized(lock) {
            if (count == 0) return
            // Set just the published prefix. Future appends can reuse the partial last word.
            dead.set(0, count)
            deadDirty = true
            for (seg in segments) {
                val used = (count - seg.index * segmentRows).coerceIn(0, segmentRows)
                val mask = LongArray(seg.mask.size)
                mask.fill(-1L, 0, used / 64)
                if (used % 64 != 0) mask[used / 64] = (1L shl (used % 64)) - 1L
                seg.mask = mask
            }
            rowsOf.clear()
            persistDead()
        }
    }

    /** Locked / excluded: invisible to every scan, vectors kept. Applies to future rows too. */
    public fun setHidden(assetIds: List<Long>, hide: Boolean) {
        synchronized(lock) {
            if (hide) hidden.addAll(assetIds) else hidden.removeAll(assetIds.toSet())
            applyMask(assetIds, hide)
            writeIds(File(dir, HIDDEN), hidden)
        }
    }

    private val dead = java.util.BitSet()
    private var deadDirty = false

    private fun markDead(rows: IntArray) {
        deadDirty = true
        for (row in rows) {
            dead.set(row)
            setMaskBit(row, true)
        }
    }

    // Writers hold lock. Publish one complete copy per affected segment to lock-free readers.
    private fun applyMask(assetIds: List<Long>, set: Boolean, forget: Boolean = false) {
        val pending = HashMap<Segment, LongArray>()
        for (id in assetIds) {
            val rows = (if (forget) rowsOf.remove(id) else rowsOf[id]) ?: continue
            for (i in 0 until rows.size) {
                val row = rows[i]
                if (forget) {
                    dead.set(row)
                    deadDirty = true
                }
                val seg = segments[row / segmentRows]
                val local = row % segmentRows
                val word = local ushr 6
                val bit = 1L shl (local and 63)
                val on = set || dead.get(row)
                val current = (pending[seg] ?: seg.mask)[word]
                if (((current and bit) != 0L) == on) continue
                val next = pending.getOrPut(seg) { seg.mask.copyOf() }
                next[word] = if (on) current or bit else current and bit.inv()
            }
        }
        for ((seg, mask) in pending) seg.mask = mask
    }

    private fun setMaskBit(row: Int, on: Boolean) {
        val seg = segments[row / segmentRows]
        val r = row % segmentRows
        val bit = 1L shl (r and 63)
        val word = r ushr 6
        val current = seg.mask[word]
        if (((current and bit) != 0L) == on) return
        val next = seg.mask.copyOf()
        next[word] = if (on) current or bit else current and bit.inv()
        seg.mask = next
    }

    private fun persistDead() {
        val f = File(dir, DEAD)
        val tmp = File(dir, "$DEAD.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            val words = dead.toLongArray()
            out.writeInt(words.size)
            for (w in words) out.writeLong(w)
        }
        replaceFile(tmp, f)
        deadDirty = false
    }

    // ------------------------------------------------------------------ reads (any lane)

    /** Dequantized vector of the newest live row of [assetId], or null when not indexed. */
    public fun vectorOf(assetId: Long, committedThrough: Long = Long.MAX_VALUE): FloatArray? {
        val row =
            synchronized(lock) {
                rowsOf[assetId]?.let { if (it.size == 0) null else it[it.size - 1] }
            } ?: return null
        if (row >= count || row.toLong() > committedThrough) return null
        val seg = segments[row / segmentRows]
        val r = row % segmentRows
        if ((seg.mask[r ushr 6] ushr (r and 63)) and 1L != 0L) return null
        val base = r * dims
        return FloatArray(dims) { d -> seg.i8.get(base + d) * scale[d] }
    }

    /**
     * Dequantized vector at exactly [row], or null when that row is past the durable tail or
     * tombstoned/hidden. The recovery uses this instead of [vectorOf] so the vector it reads is the
     * same durable row it validated with [seqOf], never a newer unfsynced append.
     */
    public fun vectorAt(row: Long): FloatArray? {
        if (row < 0 || row >= durableRows) return null
        val idx = row.toInt()
        val seg = segments[idx / segmentRows]
        val r = idx % segmentRows
        if ((seg.mask[r ushr 6] ushr (r and 63)) and 1L != 0L) return null
        val base = r * dims
        return FloatArray(dims) { d -> seg.i8.get(base + d) * scale[d] }
    }

    /**
     * Newest live row for [assetId] that is also **durable** ([durableRows]): null when it has no
     * row, the row is tombstoned/hidden, or the row is past the fsynced tail. Allocation-free: the
     * recovery probe asks this per asset.
     */
    public fun seqOf(assetId: Long): Long? = synchronized(lock) { seqLocked(assetId) }

    private fun seqLocked(assetId: Long): Long? {
        val row =
            rowsOf[assetId]?.let { if (it.size == 0) null else it[it.size - 1] } ?: return null
        if (row >= durableRows) return null
        val seg = segments[row / segmentRows]
        val r = row % segmentRows
        if (((seg.mask[r ushr 6] ushr (r and 63)) and 1L) != 0L) return null
        return row.toLong()
    }

    /** True when [assetId] has a live (non-tombstoned, non-hidden) row. */
    public fun contains(assetId: Long): Boolean = seqOf(assetId) != null

    /**
     * Number of distinct asset ids with a live row. Unlike [size] (which counts physical rows,
     * including tombstones left by re-embedding), this is stable when the same asset is embedded
     * again and is the count a recovery can compare before and after.
     */
    public val liveAssets: Int
        get() = synchronized(lock) { rowsOf.keys.count { seqLocked(it) != null } }

    /**
     * Three-stage search. [onCoarse] receives the stage-B order (anytime partial). [query] must be
     * L2-normalized with at least [dims] values (Matryoshka-truncated by the caller). [cancelled]
     * is polled between segments so a superseded query stops scanning early.
     */
    public fun search(
        query: FloatArray,
        scope: Scope,
        k: Int,
        exclude: Long = Long.MIN_VALUE,
        cancelled: () -> Boolean = { false },
        onCoarse: ((RankedHits) -> Unit)? = null,
    ): RankedHits {
        val n = count
        if (n == 0 || k <= 0 || cancelled()) return RankedHits.Empty
        var qMax = 1e-9f
        for (d in 0 until dims) qMax = maxOf(qMax, abs(query[d]))
        val q8 = IntArray(dims) { d -> (query[d] / qMax * 127f).roundToInt() }
        val filterIds = scope.allow != null || scope.deny.size > 0 || exclude != Long.MIN_VALUE

        // Stage A (skipped for small corpora: a full int8 scan is cheaper than the extra pass).
        val candidates: IntArray
        val nCand: Int
        if (n <= stageA) {
            val all = IntArray(n)
            var c = 0
            for (row in 0 until n) {
                if ((row and 255) == 0 && cancelled()) return RankedHits.Empty
                if (visible(row, scope, filterIds, exclude)) all[c++] = row
            }
            candidates = all
            nCand = c
        } else {
            val qBits = LongArray(words)
            for (w in 0 until words) {
                var word = 0L
                for (b in 0 until 64) if (query[w * 64 + b] > 0f) word = word or (1L shl b)
                qBits[w] = word
            }
            val heap = MaxHeap(stageA)
            for (seg in segments) {
                if (cancelled()) return RankedHits.Empty
                val base = seg.index * segmentRows
                val mask = seg.mask
                val rows = minOf(segmentRows, n - base)
                for (r in 0 until rows) {
                    if ((r and 255) == 0 && cancelled()) return RankedHits.Empty
                    if ((mask[r ushr 6] ushr (r and 63)) and 1L != 0L) continue
                    if (filterIds && !scopeAdmits(seg, r, scope, exclude)) continue
                    var ham = 0
                    val off = r * bitsBytes
                    for (w in 0 until words) ham +=
                        java.lang.Long.bitCount(seg.bits.getLong(off + w * 8) xor qBits[w])
                    heap.offer(ham, base + r)
                }
            }
            candidates = heap.values()
            nCand = heap.size
        }

        // Stage B: int8 x int8.
        // Never size a heap from an unbounded caller limit or double it before clamping.
        val limit = minOf(k, nCand)
        if (limit == 0) {
            if (!cancelled()) onCoarse?.invoke(RankedHits.Empty)
            return RankedHits.Empty
        }
        val capacity = limit + minOf(limit, nCand - limit, (stageB - limit).coerceAtLeast(0))
        val top = MinHeap(capacity)
        for (i in 0 until nCand) {
            if ((i and 63) == 0 && cancelled()) return RankedHits.Empty
            val row = candidates[i]
            val seg = segments[row / segmentRows]
            val base = (row % segmentRows) * dims
            var dot = 0
            for (d in 0 until dims) dot += q8[d] * seg.i8.get(base + d)
            top.offer(dot.toFloat(), row)
        }
        if (cancelled()) return RankedHits.Empty
        val bRows = top.rowsSortedDesc()
        if (onCoarse != null) {
            val m = minOf(k, bRows.size)
            onCoarse(
                RankedHits(
                    LongArray(m) { idOf(bRows[it]) },
                    FloatArray(m) { top.scoreOfSorted(it) / (127f * 127f) },
                )
            )
        }

        // Stage C: exact fp32 query x dequantized int8.
        val m = bRows.size
        val scores = FloatArray(m)
        for (i in 0 until m) {
            if ((i and 63) == 0 && cancelled()) return RankedHits.Empty
            val row = bRows[i]
            val seg = segments[row / segmentRows]
            val base = (row % segmentRows) * dims
            var s = 0f
            for (d in 0 until dims) s += query[d] * (seg.i8.get(base + d) * scale[d])
            scores[i] = s
        }
        if (cancelled()) return RankedHits.Empty
        val order = (0 until m).sortedByDescending { scores[it] }
        val outN = minOf(k, m)
        return RankedHits(
            LongArray(outN) { idOf(bRows[order[it]]) },
            FloatArray(outN) { scores[order[it]] },
        )
    }

    private fun idOf(row: Int): Long =
        segments[row / segmentRows].ids.getLong((row % segmentRows) * 8)

    private fun visible(row: Int, scope: Scope, filterIds: Boolean, exclude: Long): Boolean {
        val seg = segments[row / segmentRows]
        val r = row % segmentRows
        if ((seg.mask[r ushr 6] ushr (r and 63)) and 1L != 0L) return false
        return !filterIds || scopeAdmits(seg, r, scope, exclude)
    }

    private fun scopeAdmits(seg: Segment, r: Int, scope: Scope, exclude: Long): Boolean {
        val id = seg.ids.getLong(r * 8)
        return id != exclude && scope.admits(id)
    }

    override fun close() {
        flush()
        segments.clear()
    }

    private fun readIds(f: File): List<Long> {
        if (!f.exists()) return emptyList()
        return DataInputStream(f.inputStream().buffered()).use { inp ->
            List(inp.readInt()) { inp.readLong() }
        }
    }

    /** Durable row count written by [flush], or null before this build ever flushed here. */
    private fun readRows(): Int? = runCatching {
        File(dir, ROWS).readText().trim().toInt()
    }
        .getOrNull()
        ?.coerceAtLeast(0)

    /** Do not silently keep an older privacy mask when the destination already exists. */
    private fun replaceFile(tmp: File, destination: File) {
        try {
            Files.move(
                tmp.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun writeRows(rows: Int) {
        val f = File(dir, ROWS)
        val tmp = File(dir, "$ROWS.tmp")
        tmp.writeText(rows.toString())
        replaceFile(tmp, f)
    }

    /**
     * Last written row + 1 inferred from the segment id slots (asset ids are positive; a
     * preallocated slot reads 0). This is the watermark for indexes written before [ROWS] existed,
     * so a legacy corpus is not destroyed by a ledger that has since forgotten it.
     */
    private fun inferDurableRows(): Int {
        var last = 0
        val buf = ByteArray(8)
        for (s in 0 until MAX_SEGMENTS) {
            val f = File(dir, "seg-%04d.ids".format(s))
            if (!f.isFile) break
            runCatching {
                RandomAccessFile(f, "r").use { raf ->
                    var r = (raf.length() / 8).toInt() - 1
                    while (r >= 0) {
                        raf.seek(r * 8L)
                        raf.readFully(buf)
                        if (
                            java.nio.ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).long > 0L
                        ) {
                            last = maxOf(last, s * segmentRows + r + 1)
                            break
                        }
                        r--
                    }
                }
            }
        }
        return last
    }

    private fun writeIds(f: File, ids: Collection<Long>) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.writeInt(ids.size)
            for (id in ids) out.writeLong(id)
        }
        replaceFile(tmp, f)
    }

    private fun readBits(f: File, limit: Int): java.util.BitSet {
        if (!f.exists()) return java.util.BitSet()
        val words =
            DataInputStream(f.inputStream().buffered()).use { inp ->
                LongArray(inp.readInt()) { inp.readLong() }
            }
        val bs = java.util.BitSet.valueOf(words)
        if (bs.length() > limit) bs.clear(limit, bs.length())
        dead.clear()
        dead.or(bs)
        return bs
    }

    public companion object {
        /** Uniform fallback clip for 256-D normalized vectors when the pack has no scales. */
        public const val DEFAULT_CLIP: Float = 0.35f
        private const val HIDDEN = "hidden.ids"
        private const val DEAD = "dead.bits"
        private const val SPACE_HEADER = "space.marker"

        /** Durable row high-water mark; see [recover]. */
        private const val ROWS = "rows.count"

        /** Hard stop for the compatibility scan in [inferDurableRows]. */
        private const val MAX_SEGMENTS = 16_384
    }
}

/** Minimal growable int list (no boxing). */
internal class IntArrayList {
    private var a = IntArray(2)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    operator fun get(i: Int): Int = a[i]

    fun toArray(): IntArray = a.copyOf(size)
}

/** Bounded max-heap on an int key keeping the [capacity] smallest keys (stage A). */
internal class MaxHeap(private val capacity: Int) {
    private val keys = IntArray(capacity)
    private val vals = IntArray(capacity)
    var size = 0
        private set

    fun offer(key: Int, value: Int) {
        if (size < capacity) {
            var i = size++
            keys[i] = key
            vals[i] = value
            while (i > 0) {
                val p = (i - 1) / 2
                if (keys[p] >= keys[i]) break
                swap(i, p)
                i = p
            }
        } else if (key < keys[0]) {
            keys[0] = key
            vals[0] = value
            siftDown(0)
        }
    }

    private fun siftDown(start: Int) {
        var i = start
        while (true) {
            val l = 2 * i + 1
            val r = l + 1
            var m = i
            if (l < size && keys[l] > keys[m]) m = l
            if (r < size && keys[r] > keys[m]) m = r
            if (m == i) return
            swap(i, m)
            i = m
        }
    }

    private fun swap(i: Int, j: Int) {
        val k = keys[i]
        keys[i] = keys[j]
        keys[j] = k
        val v = vals[i]
        vals[i] = vals[j]
        vals[j] = v
    }

    fun values(): IntArray = vals.copyOf(size)
}

/** Bounded min-heap on a float score keeping the [capacity] largest scores (stage B). */
internal class MinHeap(private val capacity: Int) {
    private val scores = FloatArray(capacity)
    private val rows = IntArray(capacity)
    private var size = 0
    private var sortedScores = FloatArray(0)

    fun offer(score: Float, row: Int) {
        if (capacity == 0) return
        if (size < capacity) {
            var i = size++
            scores[i] = score
            rows[i] = row
            while (i > 0) {
                val p = (i - 1) / 2
                if (scores[p] <= scores[i]) break
                swap(i, p)
                i = p
            }
        } else if (score > scores[0]) {
            scores[0] = score
            rows[0] = row
            var i = 0
            while (true) {
                val l = 2 * i + 1
                val r = l + 1
                var m = i
                if (l < size && scores[l] < scores[m]) m = l
                if (r < size && scores[r] < scores[m]) m = r
                if (m == i) break
                swap(i, m)
                i = m
            }
        }
    }

    private fun swap(i: Int, j: Int) {
        val s = scores[i]
        scores[i] = scores[j]
        scores[j] = s
        val r = rows[i]
        rows[i] = rows[j]
        rows[j] = r
    }

    /** Rows by descending score; [scoreOfSorted] gives the matching score. */
    fun rowsSortedDesc(): IntArray {
        val idx = (0 until size).sortedByDescending { scores[it] }
        sortedScores = FloatArray(size) { scores[idx[it]] }
        return IntArray(size) { rows[idx[it]] }
    }

    fun scoreOfSorted(i: Int): Float = sortedScores[i]
}
