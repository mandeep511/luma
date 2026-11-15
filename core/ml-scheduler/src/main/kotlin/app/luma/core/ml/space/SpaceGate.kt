package app.luma.core.ml.space

/**
 * The runtime's space switchboard: one persisted [SpaceRecord], one set of guards, and the migration
 * transitions. Everything a producer must do goes through here so there is exactly one place where
 * "may this vector be appended / may this query be ranked" is decided.
 *
 * Threads: the bulk lane appends, C0 queries read, and the control dispatcher writes the record.
 * All state changes are serialized; the record is cached in memory and every transition is written
 * to the [journal] before the cache is updated (so a crash can only replay, never lose a boundary).
 *
 * I/O: [journal] writes are small atomic file replacements. Call from an IO/control lane, never the
 * main thread; [requireAppend]/[requireSemantic] touch no disk.
 */
public class SpaceGate(
    private val journal: SpaceJournal,
    private val log: (String) -> Unit = {},
) {
    private val lock = Any()
    private var cached: SpaceRecord? = null
    private var loaded = false

    /** The persisted record, or null on a fresh install before [adopt] runs. */
    public fun record(): SpaceRecord? =
        synchronized(lock) {
            if (!loaded) {
                cached = journal.read()
                loaded = true
            }
            cached
        }

    /**
     * Establish the first identity on this install. The adopted space is the corpus the device
     * already has (CPU, current model and prep), so existing rows stay searchable instead of going
     * dark until the first GPU drain.
     *
     * Idempotent: an existing record always wins, even when [initial] differs — adopting by accident
     * would silently relabel a corpus.
     */
    public fun adopt(initial: VectorSpace): SpaceRecord =
        synchronized(lock) {
            val existing = recordLocked()
            if (existing != null) return existing
            val fresh = SpaceRecord(active = initial)
            journal.write(fresh)
            cached = fresh
            log("space adopted active=${initial.marker()}")
            fresh
        }

    /** Persist `Rebuilding` + target before any old index is invalidated. */
    public fun beginMigration(
        target: VectorSpace,
        migrationId: String,
        totalBatches: Long = 0,
    ): SpaceRecord =
        synchronized(lock) {
            val next =
                SpaceMigration.begin(
                    current = requireRecordLocked(),
                    target = target,
                    migrationId = migrationId,
                    totalBatches = totalBatches,
                )
            journal.write(next)
            cached = next
            log("space migration begin id=$migrationId target=${target.marker()}")
            next
        }

    /** Durable cursor: called only after the batch's vectors and ledger commit are durable. */
    public fun recordProgress(completedBatches: Long): SpaceRecord? =
        synchronized(lock) {
            val current = recordLocked() ?: return null
            if (current.state != SpaceState.Rebuilding) return current
            if (completedBatches <= current.completedBatches) return current
            val next = SpaceMigration.recordProgress(current, completedBatches)
            journal.write(next)
            cached = next
            next
        }

    /** Accelerator loss: persist `Paused` and stop. Never switches the space to another backend. */
    public fun pause(): SpaceRecord? =
        synchronized(lock) {
            val current = recordLocked() ?: return null
            if (current.state == SpaceState.Paused) return current
            val next = SpaceMigration.pause(current)
            journal.write(next)
            cached = next
            log("space paused active=${current.active.marker()} target=${current.target?.marker()}")
            next
        }

    /** The same backend is available again: resume the same migration (or the same active space). */
    public fun resume(): SpaceRecord? =
        synchronized(lock) {
            val current = recordLocked() ?: return null
            if (current.state != SpaceState.Paused) return current
            val next = SpaceMigration.resume(current)
            journal.write(next)
            cached = next
            log("space resumed state=${next.state} id=${next.migrationId}")
            next
        }

    /** Publication boundary: one write replaces the active space with a completed target. */
    public fun complete(): SpaceRecord? =
        synchronized(lock) {
            val current = recordLocked() ?: return null
            if (current.state != SpaceState.Rebuilding) return current
            val next = SpaceMigration.complete(current)
            journal.write(next)
            cached = next
            log("space published active=${next.active.marker()}")
            next
        }

    /** Abandon the target; the old active space becomes searchable again. */
    public fun cancel(): SpaceRecord? =
        synchronized(lock) {
            val current = recordLocked() ?: return null
            if (current.state == SpaceState.Active) return current
            val next = SpaceMigration.cancel(current)
            journal.write(next)
            cached = next
            log("space migration cancelled active=${next.active.marker()}")
            next
        }

    /**
     * Startup recovery for a migration that never produced a durable batch: nothing of the target
     * exists, so restore the old (still complete) space instead of stranding the user in
     * `Rebuilding` with nothing to fall back to. A migration that *did* commit batches is left
     * rebuilding (the operator's `SPACE_UNDO` is the explicit way back).
     *
     * @return the restored record, or null when there is nothing to roll back.
     */
    public fun rollbackUnstartedMigration(): SpaceRecord? =
        synchronized(lock) {
            val current = recordLocked() ?: return null
            if (current.state != SpaceState.Rebuilding || current.completedBatches > 0) return null
            val next = SpaceMigration.cancel(current)
            journal.write(next)
            cached = next
            log(
                "space migration never started (id=${current.migrationId}); restored " +
                    "active=${next.active.marker()}",
            )
            next
        }

    /** The space a writer must append in, or null before [adopt]. */
    public fun writeSpace(): VectorSpace? = record()?.writeSpace

    public fun state(): SpaceState? = record()?.state

    /** True only for the exact active space while [SpaceState.Active]. */
    public fun allowsSemantic(request: VectorSpace): Boolean =
        record()?.allowsSemantic(request) ?: false

    public fun requireSemantic(request: VectorSpace) {
        val current = record() ?: throw SpacePausedException("no space record adopted")
        SpaceGuard.requireSemantic(current, request)
    }

    public fun requireAppend(request: VectorSpace) {
        val current = record() ?: throw SpacePausedException("no space record adopted")
        SpaceGuard.requireAppend(current, request)
    }

    private fun recordLocked(): SpaceRecord? {
        if (!loaded) {
            cached = journal.read()
            loaded = true
        }
        return cached
    }

    private fun requireRecordLocked(): SpaceRecord =
        recordLocked() ?: error("space record was never adopted")

    /** The node-key token for the space currently being written. */
    public fun writeToken(): String = writeSpace()?.marker() ?: "no-space"
}

/**
 * Durable progress for a running migration. The batch itself is committed by the work ledger (the
 * vector WAL is fsynced before the ledger commit), so this cursor only has to be monotonic: if a
 * crash lands between the two writes the batch is replayed, and replay is idempotent because a
 * re-embedded asset tombstones its previous row instead of adding a second one.
 */
public class MigrationProgress(private val gate: SpaceGate) {
    @Synchronized
    public fun onBatchCommitted(assets: Int = 0): SpaceRecord? {
        if (assets <= 0) return gate.record()
        val current = gate.record() ?: return null
        if (current.state != SpaceState.Rebuilding) return current
        return gate.recordProgress(current.completedBatches + 1)
    }

    /** Batches still to drain for the persisted migration, or 0 when nothing is rebuilding. */
    public fun remaining(): Long {
        val current = gate.record() ?: return 0
        if (current.state != SpaceState.Rebuilding) return 0
        if (current.totalBatches <= 0) return Long.MAX_VALUE
        return (current.totalBatches - current.completedBatches).coerceAtLeast(0)
    }
}
