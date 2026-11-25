package app.luma.core.data.search

import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.data.util.Clock
import app.luma.core.database.LumaDatabase
import app.luma.core.database.criticalWrite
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
 * Flat cosine scan over resident int8 vectors, with per-dimension scales folded into the query and
 * decoded-vector norms cached at refresh. Sign-only Hamming ranking is reserved for the explicitly
 * coarse image-query phase: tiny opposite coordinates must not discard cosine winners. The final
 * scan keeps only a bounded top-K heap, without allocating objects for every photo.
 *
 * A small corpus is never sampled: the old 500-candidate sign-bit prefilter silently dropped real
 * matches (127 of the owner's 627 vectors, up to 6 of the exact top 20). At 256 dimensions even the
 * full 23k-vector scan is a few million multiply-adds, so correctness wins.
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

    @Volatile private var model: String? = null
    private var scales = FloatArray(DIMS)
    private var count = 0
    private var ids = LongArray(INITIAL)
    private var sequences = LongArray(INITIAL)
    private var bits = LongArray(INITIAL * WORDS)
    private var quant = ByteArray(INITIAL * DIMS)
    private var inverseNorm = FloatArray(INITIAL)
    private val slotOf = HashMap<Long, Int>()
    private var loadedSeq = 0L

    @Volatile private var visibilityDirty = true
    private var visibility = BitSet()

    // Reused scan buffers (guarded by [lock]).
    private var heapDist = IntArray(PREFILTER_K)
    private var heapSlot = IntArray(PREFILTER_K)
    private val weights = FloatArray(DIMS)
    private val queryBits = LongArray(WORDS)
    private var rankedScores = FloatArray(256)
    private var rankedSlots = IntArray(256)

    init {
        scope.launch {
            db.invalidationTracker
                .createFlow("media", "media_vectors", "kv_state", "vector_spaces", "folder_prefs")
                .collect { visibilityDirty = true }
        }
    }

    val size: Int
        get() = count

    /** Active model id of the resident vector space; diagnostics only. */
    fun modelName(): String? = model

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
                    var normSquared = 0f
                    for (d in 0 until DIMS) {
                        val value = row.quant[d] * scales[d]
                        normSquared += value * value
                    }
                    inverseNorm[slot] = if (normSquared > 0f) 1f / sqrt(normSquared) else 0f
                }
                loadedSeq = page.last().seq
                visibilityDirty = true
            }
            if (loadedSeq > 0L) {
                // Bootstrap catalogs from versions that allocated solely from MAX(seq), before
                // their last row can disappear. Keep this independent of resident lifetime.
                //
                // Critical: this runs from `search()`, which SearchEngine wraps in its semantic
                // deadline. A plain write cancelled by that deadline can abandon the catalog's
                // only writer permit; the body is one KV upsert, so it always completes.
                db.criticalWrite {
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
            inverseNorm = inverseNorm.copyOf(n)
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
        if (count == 0 || query.size < DIMS || k <= 0) return@withLock emptyList()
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
     * Normalized stored vectors for [ids], validated against the current revision in one page per
     * 256 ids. Used by the attribute reranker after a full-phrase search has already validated the
     * candidates; it never scans or retrieves unrelated vectors.
     */
    suspend fun vectorsFor(ids: Collection<Long>): Map<Long, FloatArray> = lock.withLock {
        if (!refreshLocked()) return@withLock emptyMap()
        val activeModel = model ?: return@withLock emptyMap()
        val wanted = ids.filter { it > 0L }.distinct()
        if (wanted.isEmpty()) return@withLock emptyMap()
        val current =
            withContext(io) {
                wanted
                    .chunked(256)
                    .flatMap { page -> dao.currentImageVectors(activeModel, page) }
                    .associate { it.mediaId to it.seq }
            }
        val out = HashMap<Long, FloatArray>(wanted.size * 2)
        for (id in wanted) {
            val slot = slotOf[id] ?: continue
            if (current[id] != sequences[slot]) continue
            val inv = inverseNorm[slot]
            val vector = FloatArray(DIMS)
            val base = slot * DIMS
            for (d in 0 until DIMS) vector[d] = quant[base + d] * scales[d] * inv
            out[id] = vector
        }
        out
    }

    /**
     * Drops the visibility bitmap now (excluded folder toggled, trash) instead of on next query.
     */
    fun invalidateVisibility() {
        visibilityDirty = true
    }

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
        // Final ranking never samples: a 256-D cosine over every visible resident vector is cheap,
        // and a sign-bit prefilter is not allowed to drop real winners. Coarse is a preview only.
        if (!coarse) return cosineScanLocked(visible, allowed, k)
        val kPre = minOf(PREFILTER_K, count)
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
        // This bounded sign-only order is a preview, never the final candidate set. Short-circuit
        // the arithmetic: the caller is already on the compute dispatcher.
        val scores = FloatArray(heapSize)
        for (c in 0 until heapSize) {
            scores[c] = 1f - heapDist[c] / DIMS.toFloat() * 2f
        }
        val order = (0 until heapSize).sortedByDescending { scores[it] }
        val n = minOf(k, order.size)
        return List(n) { r -> ScoredId(ids[heapSlot[order[r]]], scores[order[r]]) }
    }

    /**
     * Exact cosine over every visible resident vector, keeping only the requested top-K. Scores are
     * normalized against each vector's cached decoded norm, so they match [vectorOf] and example
     * search; equal scores keep ascending media-ID order for a deterministic list.
     */
    private fun cosineScanLocked(
        visible: BitSet,
        allowed: BitSet?,
        requested: Int,
    ): List<ScoredId> {
        val k = minOf(requested, count)
        if (rankedScores.size < k) {
            rankedScores = FloatArray(k)
            rankedSlots = IntArray(k)
        }
        // Min-heap at the root: the root is the worst score currently retained.
        var size = 0
        for (slot in 0 until count) {
            val id = ids[slot]
            if (id > Int.MAX_VALUE || !visible.get(id.toInt())) continue
            if (allowed != null && !allowed.get(id.toInt())) continue
            var score = 0f
            val base = slot * DIMS
            for (d in 0 until DIMS) score += quant[base + d] * weights[d]
            score = (score * inverseNorm[slot]).coerceIn(-1f, 1f)
            if (size < k) {
                rankedScores[size] = score
                rankedSlots[size] = slot
                var child = size++
                while (child > 0) {
                    val parent = (child - 1) ushr 1
                    if (!rankedWorse(child, parent)) break
                    swapRanked(child, parent)
                    child = parent
                }
            } else if (
                score > rankedScores[0] || (score == rankedScores[0] && id < ids[rankedSlots[0]])
            ) {
                rankedScores[0] = score
                rankedSlots[0] = slot
                var parent = 0
                while (true) {
                    val left = parent * 2 + 1
                    if (left >= size) break
                    val right = left + 1
                    val child = if (right < size && rankedWorse(right, left)) right else left
                    if (!rankedWorse(child, parent)) break
                    swapRanked(child, parent)
                    parent = child
                }
            }
        }
        val order =
            (0 until size).sortedWith(
                compareByDescending<Int> { rankedScores[it] }.thenBy { ids[rankedSlots[it]] }
            )
        return order.map { ScoredId(ids[rankedSlots[it]], rankedScores[it]) }
    }

    /** Worst candidate at the root; equal scores retain ascending media-ID order. */
    private fun rankedWorse(a: Int, b: Int): Boolean =
        rankedScores[a] < rankedScores[b] ||
            (rankedScores[a] == rankedScores[b] && ids[rankedSlots[a]] > ids[rankedSlots[b]])

    private fun swapRanked(a: Int, b: Int) {
        val score = rankedScores[a]
        rankedScores[a] = rankedScores[b]
        rankedScores[b] = score
        val slot = rankedSlots[a]
        rankedSlots[a] = rankedSlots[b]
        rankedSlots[b] = slot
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
     * beyond the range clamp.
     *
     * [activate] is the publication flag: during a space migration the target's rows are written
     * but stay inactive, and the old space remains the searchable corpus. Rows of other models are
     * never deleted here — they are the rollback corpus, tagged by `model` and excluded by the
     * active-store filter. [deleteInactive] is the separate, explicit cleanup.
     */
    suspend fun put(
        model: String,
        updates: List<Pair<Long, FloatArray>>,
        replaceIdentities: Set<Long> = emptySet(),
        activate: Boolean = true,
    ): List<Long> {
        if (updates.isEmpty()) return emptyList()
        return withContext(io) {
            db.withWriteTransaction {
                val current = dao.activeSpace(SPACE)
                val existing = dao.spaceRow(SPACE, model)
                val base =
                    existing
                        ?: run {
                            val s = FloatArray(DIMS)
                            for ((_, v) in updates) for (d in 0 until minOf(DIMS, v.size)) s[d] =
                                maxOf(s[d], abs(v[d]))
                            for (d in 0 until DIMS) s[d] =
                                maxOf(s[d] * SCALE_HEADROOM, 1e-4f) / 127f
                            VectorSpaceEntity(SPACE, model, DIMS, encodeScales(s), active = false)
                        }
                // A space becomes searchable at publication. The first space ever written is
                // implicitly published (there is nothing else to search), which keeps a fresh
                // install working without a journal record.
                val makeActive = activate || current == null
                val row =
                    if (makeActive && (!base.active || current?.model != model)) {
                        dao.deactivateOtherModels(SPACE, model)
                        base.copy(active = true)
                    } else {
                        base
                    }
                if (row != existing) dao.upsertSpace(row)
                val sc = decodeScales(row.scales)
                // Rows can cascade-delete to zero; MAX alone loses the resident index high water.
                // This global counter is retained independently of per-media identity cleanup.
                var seq = maxOf(dao.maxSeq(), dao.kv(SEQUENCE_KEY)?.toLongOrNull() ?: 0L)
                val now = clock.now()
                val changed = updates.mapNotNull { (mediaId, v) ->
                    val norm = normalized(v)
                    val q = ByteArray(DIMS)
                    val b = ByteBuffer.allocate(WORDS * 8).order(ByteOrder.LITTLE_ENDIAN)
                    val words = LongArray(WORDS)
                    for (d in 0 until DIMS) {
                        q[d] = (norm[d] / sc[d]).roundToInt().coerceIn(-127, 127).toByte()
                        if (norm[d] > 0f) words[d ushr 6] = words[d ushr 6] or (1L shl (d and 63))
                    }
                    for (w in words) b.putLong(w)
                    val old = dao.vectorOf(mediaId, model)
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
                if (changed.isNotEmpty()) {
                    dao.upsertVectors(changed)
                    dao.putKv(KvEntity(SEQUENCE_KEY, seq.toString()))
                }
                changed.map { it.mediaId }
            }
        }
    }

    /**
     * Publication boundary for a completed migration: the store becomes the searched corpus, every
     * other model's rows stay on disk (inactive), and the per-asset identity marker moves to the
     * new store in the same transaction. A no-op when [model] has no rows.
     *
     * Moving the marker here (and not while draining) is what keeps rollback real: during a rebuild
     * every old row still answers, because its identity was never re-pointed.
     */
    suspend fun publish(model: String) {
        withContext(io) {
            db.withWriteTransaction<Unit> {
                val target = dao.spaceRow(SPACE, model) ?: return@withWriteTransaction
                if (dao.activeSpace(SPACE)?.model != model) {
                    dao.deactivateOtherModels(SPACE, model)
                    if (!target.active) dao.upsertSpace(target.copy(active = true))
                }
                dao.repointImageIdentities(model)
            }
        }
    }

    /**
     * Explicit rollback cleanup: deletes every vector row that is not the active store. This is the
     * only path that drops the old space's vectors, and it is never a side effect of writing or
     * publishing — the owner runs it once the new space is validated.
     */
    suspend fun deleteInactive(): Int =
        withContext(io) {
            var deleted = 0
            db.withWriteTransaction<Unit> {
                val active = dao.activeSpace(SPACE) ?: return@withWriteTransaction
                deleted = dao.deleteOtherModelVectors(SPACE, active.model)
                dao.deleteOtherModelSpaces(SPACE, active.model)
            }
            deleted
        }

    companion object {
        const val SPACE = "image"
        const val DIMS = 256
        internal const val SEQUENCE_KEY = "ml.image.sequence"
        private const val WORDS = DIMS / 64
        /** Candidate cap for the coarse image-query preview only; final ranking is exhaustive. */
        const val PREFILTER_K = 500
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
