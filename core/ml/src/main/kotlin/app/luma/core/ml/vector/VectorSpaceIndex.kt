package app.luma.core.ml.vector

import app.luma.core.ml.api.ImageVectorPage
import app.luma.core.ml.api.RankedHits
import app.luma.core.ml.api.Scope
import app.luma.core.ml.space.MixedSpaceException
import app.luma.core.ml.space.VectorSpace
import java.io.File
import java.security.MessageDigest

/**
 * One [VectorIndex] per [VectorSpace], under one root directory.
 *
 * This exists because the active corpus and a migration target must never share a file set or a
 * `space.marker`. Before, a single index was re-tagged to the target at migration begin; an
 * aborted migration therefore left the *active* space's on-disk index relabelled and, once the
 * ledger's global `maxPayloadRef` had been re-keyed, truncated to zero rows while the catalog still
 * held every vector. A target that owns its directory cannot touch the active corpus: the worst an
 * abort can leave behind is an unreferenced target directory.
 *
 * Directory rule: the space whose header already lives at [root] keeps it (so an existing corpus is
 * preserved), and every other space gets `<root>/<backend>-<hash>`. The rule is deterministic, so a
 * rollback re-opens exactly the files the active space was written to.
 *
 * Threads: [bind] runs on the control/IO lane; appends use [writeIndex], scans and stored-vector
 * lookups for queries use [activeIndex]. References are volatile and never mutated in place.
 */
public class VectorSpaceIndex(
    private val root: File,
    public val dims: Int,
    private val log: (String) -> Unit = { android.util.Log.i("LumaSpace", it) },
) : AutoCloseable {
    private val lock = Any()
    private val bySpace = HashMap<String, VectorIndex>()

    @Volatile private var activeRef: VectorIndex? = null
    @Volatile private var writeRef: VectorIndex? = null

    /** The index the catalog answers from. Valid after [bind]. */
    public val activeIndex: VectorIndex
        get() = checkNotNull(activeRef) { "space index is not bound" }

    /** The index vectors are appended to and delivered from. */
    public val writeIndex: VectorIndex
        get() = checkNotNull(writeRef) { "space index is not bound" }

    /** Rows in the active space (the count a status line should report). */
    public val size: Int
        get() = activeRef?.size ?: 0

    /** Rows written for the space being built (equals [size] outside a migration). */
    public val writeSize: Int
        get() = writeRef?.size ?: 0

    /** Header of the active index, or null when nothing has been written yet. */
    public fun space(): VectorSpace? = activeRef?.space()

    /** Header of the write index; differs from [space] only while a migration drains. */
    public fun writeSpace(): VectorSpace? = writeRef?.space()

    /**
     * Point reads/writes at [active] and [write]. Opens (and recovers) each index once. Both may be
     * null before the first record exists; then nothing is wired and every accessor stays empty.
     */
    public fun bind(active: VectorSpace?, write: VectorSpace?) {
        if (active == null) {
            synchronized(lock) {
                activeRef = null
                writeRef = null
            }
            return
        }
        synchronized(lock) {
            val a = openFor(active)
            val w = if (write != null && write != active) openFor(write) else a
            if (activeRef !== a || writeRef !== w) {
                log(
                    "index bound active=${active.marker()} rows=${a.size} " +
                        "write=${(write ?: active).marker()} writeRows=${w.size}",
                )
            }
            activeRef = a
            writeRef = w
        }
    }

    private fun openFor(space: VectorSpace): VectorIndex =
        bySpace.getOrPut(space.marker()) {
            val dir = dirFor(space)
            val index = VectorIndex(dir, dims)
            // `recover(0)` is deliberate: the index's own durable watermark is authoritative for its
            // row count (see VectorIndex.recover). The ledger's global hint is not space-scoped and
            // must never shrink a corpus.
            index.recover(0)
            val current = index.space()
            if (current != space) {
                // The adopted CPU corpus owns [root] even if an older build re-tagged that header to
                // a migration target before aborting. The rows in [root] are CPU rows, so restoring
                // the header repairs the corpus instead of pushing it to an empty directory. A
                // hashed directory cannot legitimately hold another space's rows (the name is
                // marker-derived), so force-stamping is safe there too.
                if (current != null) {
                    log(
                        "index header repair dir=${dir.name}: ${current.marker()} -> ${space.marker()}",
                    )
                }
                index.declareSpace(space, force = true)
            }
            log("index open space=${space.marker()} dir=${dir.name} rows=${index.size}")
            index
        }

    /**
     * The adopted legacy CPU space always owns [root], whatever its header says: that is where the
     * corpus this install already had lives, and an aborted migration used to relabel it. Every
     * other space gets a marker-derived directory, so no two spaces can ever share a file set.
     */
    private fun dirFor(space: VectorSpace): File =
        if (isLegacyCpu(space)) root
        else File(root, "${space.backend}-${shortHash(space.marker())}")

    private fun isLegacyCpu(space: VectorSpace): Boolean =
        space.backend.equals("cpu", ignoreCase = true) &&
            space.prep == ImageVectorPage.LEGACY_CPU_PREP

    // ------------------------------------------------------------------ write lane

    /** Appends to the space being built, never to the active corpus. */
    public fun append(assetIds: List<Long>, vector: FloatArray, space: VectorSpace?): Long =
        writeIndex.append(assetIds, vector, space)

    /** Flushes both stores: the write lane's rows, and any mask change on the active corpus. */
    public fun flush() {
        val w = writeRef
        val a = activeRef
        w?.flush()
        if (a != null && a !== w) a.flush()
    }

    // ------------------------------------------------------------------ read lane

    /** Newest row of [assetId] in the space being written; the delivery path. */
    public fun vectorOf(assetId: Long, committedThrough: Long = Long.MAX_VALUE): FloatArray? =
        writeRef?.vectorOf(assetId, committedThrough)

    /**
     * Whether the space being written has a live row for [assetId]. False before [bind] and for a
     * row in any other space: only the space a re-seed is about to write may answer "already
     * present", which is what makes a new space seed everything.
     */
    public fun contains(assetId: Long): Boolean = writeRef?.contains(assetId) ?: false

    /** Newest row of [assetId] in the active space; the query path. */
    public fun activeVectorOf(assetId: Long, committedThrough: Long = Long.MAX_VALUE): FloatArray? =
        activeRef?.vectorOf(assetId, committedThrough)

    /** Newest live row for [assetId] in the **active** space; null before [bind] or when absent. */
    public fun activeSeqOf(assetId: Long): Long? = activeRef?.seqOf(assetId)

    /** Vector at exactly [row] in the **active** space; null when absent, masked or unfsynced. */
    public fun activeVectorAt(row: Long): FloatArray? = activeRef?.vectorAt(row)

    /** Distinct asset ids with a live row in the active space. Stable across re-embedding. */
    public val activeLiveAssets: Int
        get() = activeRef?.liveAssets ?: 0

    /** Ranks only against the published (active) space. */
    public fun search(
        query: FloatArray,
        scope: Scope,
        k: Int,
        exclude: Long = Long.MIN_VALUE,
        cancelled: () -> Boolean = { false },
        onCoarse: ((RankedHits) -> Unit)? = null,
    ): RankedHits =
        activeRef?.search(query, scope, k, exclude, cancelled, onCoarse) ?: RankedHits.Empty

    /** Refuse a scan whose space is not the active index's. A headerless index accepts. */
    public fun requireSpace(expected: VectorSpace) {
        activeRef?.requireSpace(expected)
    }

    // ------------------------------------------------------------------ privacy (every space)

    /** Tombstone in every opened space: revoking an asset must not leave a copy behind. */
    public fun forget(assetIds: List<Long>) {
        synchronized(lock) { bySpace.values.toList() }.forEach { it.forget(assetIds) }
    }

    public fun setHidden(assetIds: List<Long>, hide: Boolean) {
        synchronized(lock) { bySpace.values.toList() }.forEach { it.setHidden(assetIds, hide) }
    }

    override fun close() {
        synchronized(lock) { bySpace.values.toList() }.forEach { runCatching { it.close() } }
        synchronized(lock) {
            bySpace.clear()
            activeRef = null
            writeRef = null
        }
    }

    private companion object {
        /** Short, stable, filesystem-safe tag for a space marker. */
        fun shortHash(marker: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(marker.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(12)
    }
}
