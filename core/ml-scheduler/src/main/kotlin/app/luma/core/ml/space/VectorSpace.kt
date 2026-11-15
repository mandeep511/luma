package app.luma.core.ml.space

/**
 * Identity of one embedding space. Two vectors may only be compared or ranked when every field
 * matches; a 768-D (or 256-D) shape alone is not evidence of a shared space.
 *
 * The same map with a different producer (`cpu` vs `gpu`), a different prep budget or a different
 * model is a different space. Measured on device (embedding-acceleration-ledger §6):
 * CPU↔GPU is deterministic drift, not run-to-run noise, and mixing spaces at the corpus level moves
 * top-k boundary results at rank 6–7 — silently. So the identity is persisted beside the index and
 * every batch is checked against it (see [SpaceGate]).
 *
 * Lives in the pure-JVM scheduler module because the `:ml` process (writer), the catalog data layer
 * (reader of the publication record) and host tests must all agree on this one definition.
 */
public data class VectorSpace(
    public val producer: String,
    /** `cpu`, `gpu` or `npu`: the backend that produced the *index* vectors. */
    public val backend: String,
    /** Pinned model revision (e.g. `e301f74d`). */
    public val model: String,
    /** Prep budget marker (e.g. `prep-v2-txt128-img70`); a budget change is a space change. */
    public val prep: String,
    /**
     * Stored width. The corpus is Matryoshka-truncated to 256 and re-normalized, so this is 256,
     * not the model's native 768.
     */
    public val dims: Int,
) {
    init {
        require(producer.isNotBlank()) { "producer is required" }
        require(backend.isNotBlank()) { "backend is required" }
        require(model.isNotBlank()) { "model is required" }
        require(prep.isNotBlank()) { "prep is required" }
        require(dims > 0) { "dims must be positive" }
    }

    /** Stable, parseable identity: `<producer>|<backend>|<model>|<prep>|<dims>`. */
    public fun marker(): String = "$producer|$backend|$model|$prep|$dims"

    public companion object {
        public fun parse(marker: String): VectorSpace {
            val parts = marker.split('|')
            require(parts.size == 5) { "invalid space marker" }
            return VectorSpace(
                producer = parts[0],
                backend = parts[1],
                model = parts[2],
                prep = parts[3],
                dims = requireNotNull(parts[4].toIntOrNull()) { "invalid dims" },
            )
        }
    }
}

public enum class SpaceState {
    /** The active space is complete and semantic ranking is allowed. */
    Active,

    /** A migration is in progress; semantic ranking is refused and lexical search continues. */
    Rebuilding,

    /**
     * The accelerator that produces the active (or target) space went away. Nothing is appended and
     * nothing is ranked; the stream resumes when the same backend is available again. It never
     * degrades to CPU inside an existing space.
     */
    Paused,
}

/**
 * Persisted migration/publication record. [target] is the space being built; it is null only for an
 * active or active-then-paused record.
 *
 * The invariant that matters is in [allowsSemantic]: only the exact active space may be ranked, and
 * only while [state] is [SpaceState.Active]. A target is never searchable, even when every one of its
 * batches is already durable — publication is one atomic write ([SpaceMigration.complete]).
 */
public data class SpaceRecord(
    public val active: VectorSpace,
    public val target: VectorSpace? = null,
    public val state: SpaceState = SpaceState.Active,
    public val migrationId: String? = null,
    public val completedBatches: Long = 0,
    public val totalBatches: Long = 0,
) {
    init {
        require(state == SpaceState.Active || target != null || state == SpaceState.Paused) {
            "a rebuilding record needs a target space"
        }
        require(state != SpaceState.Rebuilding || target != null) {
            "a rebuilding record needs a target space"
        }
        require(state != SpaceState.Rebuilding || migrationId != null) {
            "a rebuilding record needs a migration id"
        }
    }

    /**
     * The space a writer is building: the target while a migration exists (even paused), else the
     * active space. Appends are still refused wholesale while [state] is [SpaceState.Paused].
     */
    public val writeSpace: VectorSpace
        get() = target ?: active

    /**
     * Semantic search is allowed for the exact active space. A drain does **not** black it out: the
     * active corpus is complete and untouched for the whole rebuild, and the query encoder is
     * pinned to the backend that produced it ([QuerySpaceBackend]), so answers keep coming from the
     * old space until publication.
     *
     * The one exception is a **paused accelerator-backed** space: its producer is gone, so a query
     * cannot be produced in it any more. A paused *CPU* space is still producible and stays
     * searchable. A target is never `active`, so it can never be ranked here.
     */
    public fun allowsSemantic(request: VectorSpace): Boolean =
        active == request &&
            (state != SpaceState.Paused || active.backend.equals("cpu", ignoreCase = true))

    /** Lexical, file-name and OCR search never depend on the vector space. */
    public fun lexicalAllowed(): Boolean = true
}

/** Refuse a mixed comparison instead of silently ranking two spaces together. */
public class MixedSpaceException(
    public val active: VectorSpace,
    public val requested: VectorSpace,
) :
    IllegalStateException(
        "refusing mixed vector spaces: active=${active.marker()} requested=${requested.marker()}"
    )

/**
 * The space cannot be produced or searched right now (accelerator lost, or a batch would land in a
 * different space). Distinct from [MixedSpaceException]: this is transient and resumable, never a
 * reason to compare two spaces.
 */
public class SpacePausedException(message: String) : IllegalStateException(message)

public object SpaceGuard {
    public fun requireSame(left: VectorSpace, right: VectorSpace) {
        if (left != right) throw MixedSpaceException(left, right)
    }

    public fun requireSemantic(record: SpaceRecord, requested: VectorSpace) {
        if (!record.allowsSemantic(requested)) throw MixedSpaceException(record.active, requested)
    }

    /**
     * A writer may only append in [record.writeSpace]. A vector produced in any other space (a CPU
     * fallback during a GPU migration, an old node's retry after publication) is rejected here.
     */
    public fun requireAppend(record: SpaceRecord, requested: VectorSpace) {
        if (record.state == SpaceState.Paused) {
            throw SpacePausedException("space stream paused; refusing append ${requested.marker()}")
        }
        val allowed = record.writeSpace
        if (allowed != requested) throw MixedSpaceException(allowed, requested)
    }
}

/**
 * Pure migration transitions. Persist the returned record *before* touching the vector files; the
 * order is what makes a crash recoverable. Nothing here performs I/O.
 */
public object SpaceMigration {
    /** Persist `Rebuilding` + target before invalidating anything. */
    public fun begin(
        current: SpaceRecord,
        target: VectorSpace,
        migrationId: String,
        totalBatches: Long = 0,
    ): SpaceRecord {
        require(current.state == SpaceState.Paused || current.state == SpaceState.Active) {
            "cannot begin from ${current.state}"
        }
        require(target != current.active) { "target space must differ from active" }
        return current.copy(
            target = target,
            state = SpaceState.Rebuilding,
            migrationId = migrationId,
            completedBatches = 0,
            totalBatches = totalBatches,
        )
    }

    /** Resume a crash-interrupted migration without reusing the old active space. */
    public fun resume(record: SpaceRecord): SpaceRecord {
        require(record.state == SpaceState.Paused) { "nothing to resume" }
        return if (record.target == null) {
            // The active space itself was paused (accelerator loss outside a migration).
            record.copy(state = SpaceState.Active)
        } else {
            record.copy(state = SpaceState.Rebuilding)
        }
    }

    public fun recordProgress(record: SpaceRecord, completedBatches: Long): SpaceRecord {
        require(record.state == SpaceState.Rebuilding) { "not rebuilding" }
        return record.copy(completedBatches = completedBatches.coerceAtLeast(0))
    }

    /**
     * Accelerator loss. Works for a migration (`Rebuilding` → `Paused`, target kept) and for an
     * active space (nothing else changed): the stream stops, it never continues on another backend.
     */
    public fun pause(record: SpaceRecord): SpaceRecord {
        require(record.state != SpaceState.Paused) { "already paused" }
        return record.copy(state = SpaceState.Paused)
    }

    /**
     * Publish the target only after every vector batch for it is durable. The active space is
     * replaced in one persisted write; lexical search never depended on this record. The old
     * space's vectors are kept, tagged by their store id, as rollback insurance.
     */
    public fun complete(record: SpaceRecord): SpaceRecord {
        require(record.state == SpaceState.Rebuilding)
        val target = requireNotNull(record.target) { "no target space" }
        return SpaceRecord(
            active = target,
            target = null,
            state = SpaceState.Active,
            migrationId = null,
            completedBatches = record.completedBatches,
            totalBatches = record.totalBatches,
        )
    }

    /** Abandon the target; the old active space becomes searchable again if its rows are intact. */
    public fun cancel(record: SpaceRecord): SpaceRecord {
        require(record.state == SpaceState.Rebuilding || record.state == SpaceState.Paused)
        return record.copy(
            target = null,
            state = SpaceState.Active,
            migrationId = null,
            completedBatches = 0,
            totalBatches = 0,
        )
    }
}

/**
 * Durable journal boundary. Implementations must write atomically (temp file + fsync + rename) so a
 * reader in either process sees the old record or the new one, never a partial one.
 */
public interface SpaceJournal {
    public fun read(): SpaceRecord?

    public fun write(record: SpaceRecord)
}
