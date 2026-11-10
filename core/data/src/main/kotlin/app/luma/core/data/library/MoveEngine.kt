package app.luma.core.data.library

import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.bindChunks
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.MoveItemEntity
import app.luma.core.database.model.MoveOpEntity
import app.luma.core.database.model.SourceEntity
import app.luma.core.media.MediaPaths
import app.luma.core.media.mediastore.MediaStoreWriter
import app.luma.core.media.mediastore.StoreWrite
import app.luma.core.model.MediaId
import app.luma.core.model.MoveEvent
import app.luma.core.model.MovePlan
import app.luma.core.model.Progress
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Journal item states (`move_items.state`). Each advances only after its effect is durable. */
internal object MoveItemState {
    const val PLANNED = 0
    /** Pending destination row exists ([MoveItemEntity.destUri] set); bytes may be partial. */
    const val COPYING = 1
    /** Destination published and verified; the source is untouched. */
    const val COPIED = 2
    /** Finished: copy done, or move done with the original removed. */
    const val DONE = 3
    const val FAILED = 4
    /** Same-volume move: RELATIVE_PATH rewritten in place (identity kept). */
    const val MOVED_IN_PLACE = 5
    /** Cross-volume move whose original could not be removed: "Copied; original remains". */
    const val SOURCE_KEPT = 6
}

/**
 * Durable moves and copies (spec: capability-aware review, no source loss under process death).
 *
 * Protocol per item, journaled in `move_items` *before* each effect:
 * 1. Same volume and a move: rewrite RELATIVE_PATH (MediaStore moves the file atomically).
 * 2. Otherwise: insert an `IS_PENDING` destination row and journal its URI, stream bytes, verify
 *    the size, publish; only then (for a move) delete the original. A crash before publish leaves a
 *    pending row that recovery deletes; a crash after publish resumes at the delete.
 *
 * The work runs in the application scope, so leaving the screen does not stop a move halfway;
 * [execute]'s flow only reports progress (at most ~4 Hz) and the final [MoveEvent.Done]. The
 * catalog follows through MediaStore's change notifications (sync), not through this class.
 */
@Inject
@SingleIn(AppScope::class)
class MoveEngine(
    private val db: LumaDatabase,
    private val writer: MediaStoreWriter,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val dao = db.libraryDao()
    private val mediaDao = db.mediaDao()
    private val sourceDao = db.sourceDao()

    /** One op at a time: MediaStore writes are serialized anyway and order keeps names stable. */
    private val runLock = Mutex()

    fun execute(plan: MovePlan): Flow<MoveEvent> = channelFlow {
        val events = MutableSharedFlow<MoveEvent>(replay = 1, extraBufferCapacity = 4)
        scope.launch(io) {
            val opId = journal(plan)
            val done = run(opId) { p -> events.tryEmit(MoveEvent.Running(p)) }
            events.emit(done)
        }
        // The collector leaving does not cancel the launched work: committed work stays committed
        // and the
        // rest of the op finishes in the background (recovered after process death too).
        events
            .transformWhile { e ->
                emit(e)
                e !is MoveEvent.Done
            }
            .collect { send(it) }
    }

    /** Resumes every unfinished op (app start). Never deletes a source that was not verified. */
    suspend fun recover() {
        val ops = runCatchingIo { dao.runningMoveOps() } ?: return
        for (op in ops) run(op.id) {}
        runCatchingIo {
            val weekAgo = clock.now() - HISTORY_MS
            dao.pruneMoveItems(weekAgo)
            dao.pruneMoveOps(weekAgo)
        }
    }

    private suspend fun journal(plan: MovePlan): Long {
        val rows = plan.items.map { it.value }.bindChunks().flatMap { mediaDao.byIds(it) }
        return db.withWriteTransaction {
            val opId =
                dao.insertMoveOp(
                    MoveOpEntity(
                        createdAtMillis = clock.now(),
                        destSourceId = plan.destinationSourceId.value,
                        destPath = MediaPaths.normalize(plan.destinationRelativePath).orEmpty(),
                        copy = plan.copy,
                        state = 0,
                        finishedAtMillis = null,
                    )
                )
            dao.insertMoveItems(
                rows.map { r ->
                    MoveItemEntity(
                        opId = opId,
                        mediaId = r.id,
                        state = MoveItemState.PLANNED,
                        sourceUri = r.uri,
                        sourcePath = r.relativePath,
                        sourceName = r.displayName,
                        mimeType = r.mimeType,
                        video = r.kind == 1,
                        sizeBytes = r.sizeBytes,
                        destUri = null,
                        destName = null,
                        error = null,
                    )
                }
            )
            opId
        }
    }

    private suspend fun run(opId: Long, onProgress: (Progress) -> Unit): MoveEvent.Done =
        runLock.withLock {
            val op =
                dao.moveOp(opId) ?: return@withLock MoveEvent.Done(emptyList(), emptyList(), null)
            val dest = sourceDao.all().firstOrNull { it.id == op.destSourceId }
            val items = dao.moveItems(opId)
            val sameVolume = HashMap<Long, Boolean>()
            val mediaSources =
                items
                    .map { it.mediaId }
                    .bindChunks()
                    .flatMap { mediaDao.byIds(it) }
                    .associate { it.id to it.sourceId }
            val taken = HashSet<String>()
            if (dest != null) {
                taken +=
                    writer.existingNames(dest.locator, op.destPath, items.map { it.sourceName })
            }
            var lastEmit = 0L
            items.forEachIndexed { index, item ->
                val now = clock.now()
                if (now - lastEmit >= PROGRESS_MS) {
                    onProgress(Progress(index.toLong(), items.size.toLong()))
                    lastEmit = now
                }
                if (dest == null) {
                    mark(item, MoveItemState.FAILED, error = "destination unavailable")
                    return@forEachIndexed
                }
                val inPlace =
                    !op.copy &&
                        sameVolume.getOrPut(item.mediaId) { mediaSources[item.mediaId] == dest.id }
                step(op, dest, item, inPlace, taken)
            }
            onProgress(Progress(items.size.toLong(), items.size.toLong()))
            val final = dao.moveItems(opId)
            dao.finishMoveOp(opId, clock.now())
            val moved = final.filter {
                it.state == MoveItemState.DONE || it.state == MoveItemState.MOVED_IN_PLACE
            }
            val failed = final.filter {
                it.state == MoveItemState.FAILED || it.state == MoveItemState.SOURCE_KEPT
            }
            val reversible = final.filter {
                it.state == MoveItemState.MOVED_IN_PLACE ||
                    (op.copy && it.state == MoveItemState.DONE) ||
                    it.state == MoveItemState.SOURCE_KEPT
            }
            val token =
                if (reversible.isEmpty()) null else undo.register(OWNER) { revert(reversible) }
            MoveEvent.Done(
                moved = moved.map { MediaId(it.mediaId) },
                failed = failed.map { MediaId(it.mediaId) },
                undo = token,
            )
        }

    /** Advances one item from whatever state the journal says it is in. */
    private suspend fun step(
        op: MoveOpEntity,
        dest: SourceEntity,
        start: MoveItemEntity,
        inPlace: Boolean,
        taken: MutableSet<String>,
    ) {
        var item = start
        try {
            if (item.state == MoveItemState.COPYING) {
                // Interrupted mid-copy: the pending row is incomplete. Discard and start over.
                item.destUri?.let { writer.discardOwn(it) }
                item = mark(item, MoveItemState.PLANNED, destUri = null, destName = null)
            }
            if (item.state == MoveItemState.PLANNED && inPlace) {
                val name = MediaPaths.resolveConflict(item.sourceName, taken)
                when (
                    val r =
                        writer.moveInPlace(
                            item.sourceUri,
                            op.destPath,
                            name.takeIf { it != item.sourceName },
                        )
                ) {
                    StoreWrite.Done -> {
                        taken += name.lowercase()
                        mark(
                            item,
                            MoveItemState.MOVED_IN_PLACE,
                            destUri = item.sourceUri,
                            destName = name,
                        )
                    }
                    StoreWrite.NotFound -> mark(item, MoveItemState.FAILED, error = "not found")
                    // Executing a plan cannot show a consent dialog (no consent channel in
                    // MoveEvent);
                    // the original is untouched. See IMPLEMENTATION_NOTES.md.
                    is StoreWrite.NeedsConsent ->
                        mark(item, MoveItemState.FAILED, error = "needs permission")
                    is StoreWrite.Failed -> mark(item, MoveItemState.FAILED, error = r.message)
                }
                return
            }
            if (item.state == MoveItemState.PLANNED) {
                val name = MediaPaths.resolveConflict(item.sourceName, taken)
                val pending =
                    writer.createPending(dest.locator, item.video, name, item.mimeType, op.destPath)
                if (pending == null) {
                    mark(item, MoveItemState.FAILED, error = "destination refused")
                    return
                }
                taken += name.lowercase()
                item = mark(item, MoveItemState.COPYING, destUri = pending, destName = name)
                val written = writer.copyBytes(item.sourceUri, pending)
                val stored = writer.sizeOf(pending)
                val expected = item.sizeBytes
                if (
                    (expected > 0 && written != expected) || (stored != null && stored != written)
                ) {
                    writer.discardOwn(pending)
                    mark(item, MoveItemState.FAILED, destUri = null, error = "copy did not verify")
                    return
                }
                if (!writer.publish(pending)) {
                    writer.discardOwn(pending)
                    mark(item, MoveItemState.FAILED, destUri = null, error = "publish failed")
                    return
                }
                item = mark(item, MoveItemState.COPIED)
            }
            if (item.state == MoveItemState.COPIED) {
                if (op.copy) {
                    mark(item, MoveItemState.DONE)
                } else {
                    when (writer.delete(item.sourceUri)) {
                        StoreWrite.Done,
                        StoreWrite.NotFound -> mark(item, MoveItemState.DONE)
                        else -> mark(item, MoveItemState.SOURCE_KEPT, error = "original remains")
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            item.destUri
                ?.takeIf { item.state == MoveItemState.COPYING }
                ?.let { writer.discardOwn(it) }
            mark(item, MoveItemState.FAILED, destUri = null, error = e.message ?: "io")
        } catch (e: SecurityException) {
            item.destUri
                ?.takeIf { item.state == MoveItemState.COPYING }
                ?.let { writer.discardOwn(it) }
            mark(item, MoveItemState.FAILED, destUri = null, error = "permission")
        }
    }

    /**
     * Undo: in-place moves go back; copies Gallery made are deleted (they are Gallery's own rows).
     */
    private suspend fun revert(items: List<MoveItemEntity>) {
        for (item in items) {
            when (item.state) {
                MoveItemState.MOVED_IN_PLACE ->
                    writer.moveInPlace(
                        item.sourceUri,
                        item.sourcePath.orEmpty(),
                        item.sourceName.takeIf { it != item.destName },
                    )
                MoveItemState.DONE,
                MoveItemState.SOURCE_KEPT -> item.destUri?.let { writer.discardOwn(it) }
            }
        }
    }

    private suspend fun mark(
        item: MoveItemEntity,
        state: Int,
        destUri: String? = item.destUri,
        destName: String? = item.destName,
        error: String? = item.error,
    ): MoveItemEntity {
        val next = item.copy(state = state, destUri = destUri, destName = destName, error = error)
        dao.updateMoveItem(next)
        return next
    }

    private suspend inline fun <T> runCatchingIo(block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: android.database.SQLException) {
            null
        }

    private companion object {
        const val OWNER = "move"
        const val PROGRESS_MS = 250L
        const val HISTORY_MS = 7L * 24 * 60 * 60 * 1000
    }
}
