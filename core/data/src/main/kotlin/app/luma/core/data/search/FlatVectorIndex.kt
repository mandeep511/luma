package app.luma.core.data.search

import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.data.util.Clock
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.KvEntity
import app.luma.core.database.model.MediaVectorEntity
import app.luma.core.database.model.VectorSpaceEntity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.BitSet
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One ranked vector hit; [score] approximates cosine similarity (both sides unit length). */
class ScoredId(val mediaId: Long, val score: Float)

/**
 * Tiered flat scan over resident vectors (ml-runtime.md §6.2, §15 D4): 256 sign bits (4 longs) for
 * a Hamming prefilter to [PREFILTER_K] candidates, then an int8 dot product rerank with the space's
 * per-dimension scales folded into the query. 288 bytes per item; 50k items ≈ 14 MB resident.
 *
 * Privacy is exact: the visibility bitmap (accessible, not trashed, not excluded) and any scope
 * filter are tested *before* a vector is scored, so hidden items never rank, not even as a side
 * effect. The bitmap is rebuilt lazily after `media` changes (Room invalidation), never per query.
 *
 * Refresh is incremental by `seq` (one index range per new batch). Scans run on the Default
 * dispatcher, allocation-free in the loop (top-K heap arrays are reused under the lock).
 */
@Inject
@SingleIn(AppScope::class)
class FlatVectorIndex(
    private val db: LumaDatabase,
    private val clock: Clock,
    @ApplicationScope scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) {
    private val dao = db.searchDao()
    private val lock = Mutex()

    private var model: String? = null
    private var scales = FloatArray(DIMS)
    private var count = 0
    private var ids = LongArray(INITIAL)
    private var sequences = LongArray(INITIAL)
    private var bits = LongArray(INITIAL * WORDS)
    private var quant = ByteArray(INITIAL * DIMS)
    private val slotOf = HashMap<Long, Int>()
    private var loadedSeq = 0L

    @Volatile private var visibilityDirty = true
    private var visibility = BitSet()

    // Reused scan buffers (guarded by [lock]).
    private var heapDist = IntArray(PREFILTER_K)
    private var heapSlot = IntArray(PREFILTER_K)
    private val weights = FloatArray(DIMS)
    private val queryBits = LongArray(WORDS)

    init {
        scope.launch {
            db.invalidationTracker
                .createFlow("media", "media_vectors", "kv_state", "vector_spaces")
                .collect { visibilityDirty = true }
        }
    }

    val size: Int
        get() = count

    /** Brings resident vectors up to date (cheap no-op when nothing new). Main-safe. */
    suspend fun refresh(): Boolean = lock.withLock { refreshLocked() }

    private suspend fun refreshLocked(): Boolean =
        withContext(io) {
            val space = dao.activeSpace(SPACE) ?: return@withContext false
            if (space.model != model) {
                model = space.model
                scales = decodeScales(space.scales)
                count = 0
                slotOf.clear()
                loadedSeq = 0
                visibilityDirty = true
            }
            if (dao.maxSeq() <= loadedSeq) return@withContext true
            while (true) {
                val page = dao.vectorsAfter(SPACE, space.model, loadedSeq, PAGE)
                if (page.isEmpty()) break
                for (row in page) {
                    if (row.bits.size != WORDS * 8 || row.quant.size != DIMS) continue
                    val slot = slotOf[row.mediaId] ?: appendSlot(row.mediaId)
                    sequences[slot] = row.seq
                    val b = ByteBuffer.wrap(row.bits).order(ByteOrder.LITTLE_ENDIAN)
                    for (w in 0 until WORDS) bits[slot * WORDS + w] = b.getLong(w * 8)
                    System.arraycopy(row.quant, 0, quant, slot * DIMS, DIMS)
                }
                loadedSeq = page.last().seq
                visibilityDirty = true
            }
            if (loadedSeq > 0L) {
                // Bootstrap catalogs from versions that allocated solely from MAX(seq), before
                // their last row can disappear. Keep this independent of resident lifetime.
                db.withWriteTransaction {
                    val persisted = dao.kv(SEQUENCE_KEY)?.toLongOrNull() ?: 0L
                    if (loadedSeq > persisted)
                        dao.putKv(KvEntity(SEQUENCE_KEY, loadedSeq.toString()))
                }
            }
            true
        }

    private fun appendSlot(mediaId: Long): Int {
        if (count == ids.size) {
            val n = ids.size * 2
            ids = ids.copyOf(n)
            sequences = sequences.copyOf(n)
            bits = bits.copyOf(n * WORDS)
            quant = quant.copyOf(n * DIMS)
        }
        val slot = count++
        ids[slot] = mediaId
        slotOf[mediaId] = slot
        return slot
    }

    private suspend fun visibleLocked(): BitSet {
        if (!visibilityDirty) return visibility
        visibilityDirty = false
        val next = BitSet()
        withContext(io) {
            var after = 0L
            while (true) {
                val activeModel = model ?: break
                val page = dao.currentImageIdsPage(activeModel, after, VISIBILITY_PAGE)
                if (page.isEmpty()) break
                for (id in page) if (id <= Int.MAX_VALUE) next.set(id.toInt())
                after = page.last()
            }
        }
        visibility = next
        return next
    }

    /**
     * Top [k] items for [query] (256-D, unit length) among visible items, intersected with
     * [allowed] when given. [coarse] skips the int8 rerank (Hamming order only).
     */
    suspend fun search(
        query: FloatArray,
        allowed: BitSet?,
        k: Int,
        coarse: Boolean = false,
    ): List<ScoredId> = lock.withLock {
        if (!refreshLocked()) return@withLock emptyList()
        if (count == 0 || query.size < DIMS) return@withLock emptyList()
        val visible = visibleLocked()
        val hits =
            withContext(compute) {
                traceSection("Search.vectorScan") { scanLocked(query, visible, allowed, k, coarse) }
            }
        val activeModel = model ?: return@withLock emptyList()
        // Room invalidations are asynchronous. Validate only ranked candidates before exposing
        // them, so a just-revised or revoked source cannot leak through the cached bitmap.
        val current =
            withContext(io) {
                hits
                    .chunked(256)
                    .flatMap { page ->
                        dao.currentImageVectors(activeModel, page.map { it.mediaId })
                    }
                    .associate { it.mediaId to it.seq }
            }
        hits.filter { hit ->
            slotOf[hit.mediaId]?.let { current[hit.mediaId] == sequences[it] } == true
        }
    }

    /** The stored vector of [mediaId], dequantized and normalized (example-image queries). */
    suspend fun vectorOf(mediaId: Long): FloatArray? = lock.withLock {
        if (!refreshLocked()) return@withLock null
        val activeModel = model ?: return@withLock null
        val slot = slotOf[mediaId] ?: return@withLock null
        if (withContext(io) { dao.currentImageSequence(activeModel, mediaId) } != sequences[slot])
            return@withLock null
        val out = FloatArray(DIMS)
        var norm = 0f
        for (d in 0 until DIMS) {
            val v = quant[slot * DIMS + d] * scales[d]
            out[d] = v
            norm += v * v
        }
        val inv = if (norm > 0f) 1f / sqrt(norm) else 0f
        for (d in 0 until DIMS) out[d] *= inv
        out
    }

    /**
     * Drops the visibility bitmap now (excluded folder toggled, trash) instead of on next query.
     */
    fun invalidateVisibility() {
        visibilityDirty = true
    }

    /**
     * Candidate count for stage A. Small corpora are reranked exactly: the sign-bit prefilter is
     * only an optimization, and dropping candidates from a few hundred committed vectors silently
     * removed real matches (up to 6 of the exact top 20 on the owner's 627-vector index). Above
     * [EXACT_SCAN_MAX] the prefilter stays bounded and scales with the requested result count.
     */
    private fun prefilterK(k: Int): Int =
        if (count <= EXACT_SCAN_MAX) count
        else minOf(count, maxOf(PREFILTER_K, k * PREFILTER_PER_RESULT))

    private fun scanLocked(
        query: FloatArray,
        visible: BitSet,
        allowed: BitSet?,
        k: Int,
        coarse: Boolean,
    ): List<ScoredId> {
        // Query sign bits and scale-folded weights.
        queryBits.fill(0L)
        for (d in 0 until DIMS) {
            if (query[d] > 0f) queryBits[d ushr 6] = queryBits[d ushr 6] or (1L shl (d and 63))
            weights[d] = query[d] * scales[d]
        }
        val kPre = prefilterK(k)
        if (heapDist.size < kPre) {
            heapDist = IntArray(kPre)
            heapSlot = IntArray(kPre)
        }
        // Stage A: max-heap of the kPre smallest Hamming distances.
        var heapSize = 0
        val q0 = queryBits[0]
        val q1 = queryBits[1]
        val q2 = queryBits[2]
        val q3 = queryBits[3]
        for (slot in 0 until count) {
            val id = ids[slot]
            if (id > Int.MAX_VALUE) continue
            val i = id.toInt()
            if (!visible.get(i)) continue
            if (allowed != null && !allowed.get(i)) continue
            val o = slot * WORDS
            val dist =
                java.lang.Long.bitCount(bits[o] xor q0) +
                    java.lang.Long.bitCount(bits[o + 1] xor q1) +
                    java.lang.Long.bitCount(bits[o + 2] xor q2) +
                    java.lang.Long.bitCount(bits[o + 3] xor q3)
            if (heapSize < kPre) {
                heapDist[heapSize] = dist
                heapSlot[heapSize] = slot
                siftUp(heapSize)
                heapSize++
            } else if (dist < heapDist[0]) {
                heapDist[0] = dist
                heapSlot[0] = slot
                siftDown(0, heapSize)
            }
        }
        if (heapSize == 0) return emptyList()
        // Stage B: int8 rerank of the candidates (or Hamming order for a coarse pass).
        val scores = FloatArray(heapSize)
        for (c in 0 until heapSize) {
            val slot = heapSlot[c]
            scores[c] =
                if (coarse) 1f - heapDist[c] / DIMS.toFloat() * 2f
                else {
                    var acc = 0f
                    val base = slot * DIMS
                    for (d in 0 until DIMS) acc += quant[base + d] * weights[d]
                    acc
                }
        }
        val order = (0 until heapSize).sortedByDescending { scores[it] }
        val n = minOf(k, order.size)
        return List(n) { r -> ScoredId(ids[heapSlot[order[r]]], scores[order[r]]) }
    }

    private fun siftUp(start: Int) {
        var i = start
        while (i > 0) {
            val p = (i - 1) ushr 1
            if (heapDist[p] >= heapDist[i]) break
            swap(p, i)
            i = p
        }
    }

    private fun siftDown(start: Int, size: Int) {
        var i = start
        while (true) {
            val l = 2 * i + 1
            if (l >= size) break
            val r = l + 1
            val m = if (r < size && heapDist[r] > heapDist[l]) r else l
            if (heapDist[i] >= heapDist[m]) break
            swap(i, m)
            i = m
        }
    }

    private fun swap(a: Int, b: Int) {
        val d = heapDist[a]
        heapDist[a] = heapDist[b]
        heapDist[b] = d
        val s = heapSlot[a]
        heapSlot[a] = heapSlot[b]
        heapSlot[b] = s
    }

    /**
     * Writes image vectors (from the ML runtime) as sign bits + per-dimension int8. The first batch
     * of a new model fixes the space's scales (corpus max |x| / 127, with headroom); later values
     * beyond the range clamp. A new model replaces the old space's vectors.
     */
    suspend fun put(
        model: String,
        updates: List<Pair<Long, FloatArray>>,
        replaceIdentities: Set<Long> = emptySet(),
    ) {
        if (updates.isEmpty()) return
        withContext(io) {
            db.withWriteTransaction {
                var space = dao.activeSpace(SPACE)
                if (space == null || space.model != model) {
                    val s = FloatArray(DIMS)
                    for ((_, v) in updates) for (d in 0 until minOf(DIMS, v.size)) s[d] =
                        maxOf(s[d], abs(v[d]))
                    for (d in 0 until DIMS) s[d] = maxOf(s[d] * SCALE_HEADROOM, 1e-4f) / 127f
                    dao.deleteOtherModelVectors(SPACE, model)
                    dao.deactivateOtherModels(SPACE, model)
                    space = VectorSpaceEntity(SPACE, model, DIMS, encodeScales(s), active = true)
                    dao.upsertSpace(space)
                }
                val sc = decodeScales(space.scales)
                // Rows can cascade-delete to zero; MAX alone loses the resident index high water.
                // This global counter is retained independently of per-media identity cleanup.
                var seq = maxOf(dao.maxSeq(), dao.kv(SEQUENCE_KEY)?.toLongOrNull() ?: 0L)
                val now = clock.now()
                dao.upsertVectors(
                    updates.mapNotNull { (mediaId, v) ->
                        val norm = normalized(v)
                        val q = ByteArray(DIMS)
                        val b = ByteBuffer.allocate(WORDS * 8).order(ByteOrder.LITTLE_ENDIAN)
                        val words = LongArray(WORDS)
                        for (d in 0 until DIMS) {
                            q[d] = (norm[d] / sc[d]).roundToInt().coerceIn(-127, 127).toByte()
                            if (norm[d] > 0f)
                                words[d ushr 6] = words[d ushr 6] or (1L shl (d and 63))
                        }
                        for (w in words) b.putLong(w)
                        val old = dao.vectorOf(mediaId)
                        if (
                            mediaId !in replaceIdentities &&
                                old != null &&
                                old.bits.contentEquals(b.array()) &&
                                old.quant.contentEquals(q)
                        )
                            return@mapNotNull null
                        check(seq < Long.MAX_VALUE) { "Image vector sequence exhausted" }
                        MediaVectorEntity(mediaId, SPACE, model, ++seq, b.array(), q, now)
                    }
                )
                dao.putKv(KvEntity(SEQUENCE_KEY, seq.toString()))
            }
        }
    }

    companion object {
        const val SPACE = "image"
        const val DIMS = 256
        internal const val SEQUENCE_KEY = "ml.image.sequence"
        private const val WORDS = DIMS / 64
        const val PREFILTER_K = 500

        /** At or below this many resident vectors, stage B reranks every candidate exactly. */
        private const val EXACT_SCAN_MAX = 8_192

        /** Above [EXACT_SCAN_MAX], the prefilter is never narrower than this many per result. */
        private const val PREFILTER_PER_RESULT = 8
        private const val INITIAL = 1024
        private const val PAGE = 4_096
        private const val VISIBILITY_PAGE = 20_000
        private const val SCALE_HEADROOM = 1.25f

        fun normalized(v: FloatArray): FloatArray {
            val out = FloatArray(DIMS)
            var norm = 0f
            for (d in 0 until minOf(DIMS, v.size)) {
                out[d] = v[d]
                norm += v[d] * v[d]
            }
            val inv = if (norm > 0f) 1f / sqrt(norm) else 0f
            for (d in 0 until DIMS) out[d] *= inv
            return out
        }

        private fun encodeScales(s: FloatArray): ByteArray {
            val b = ByteBuffer.allocate(s.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (x in s) b.putFloat(x)
            return b.array()
        }

        private fun decodeScales(bytes: ByteArray): FloatArray {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(DIMS) { if (b.remaining() >= 4) b.float else 1f / 127f }
        }
    }
}
