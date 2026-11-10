package app.luma.feature.folders

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.api.FoldersRepository
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MoveEvent
import app.luma.core.model.MovePlan
import app.luma.core.model.SourceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Where the Organize flow is (mock 03). Each stage is one sheet or dialog, so the screen shows
 * exactly one at a time and Back steps through them.
 */
internal sealed interface OrganizeStage {
    data object Idle : OrganizeStage

    /** "Organize 3 photos": Add to collection / Move to folder / Copy to folder. */
    class Menu(val selection: SelectionSnapshot) : OrganizeStage

    /** Resolving the selection to ids, or the plan; the previous sheet stays under the spinner. */
    data object Working : OrganizeStage

    class ChooseCollection(val ids: List<MediaId>) : OrganizeStage

    class ChooseDestination(val ids: List<MediaId>, val copy: Boolean) : OrganizeStage

    /** The reviewed [MovePlan]: nothing has changed yet. */
    class Review(
        val ids: List<MediaId>,
        val plan: MovePlan,
        val destinationLabel: String,
    ) : OrganizeStage

    class Running(val plan: MovePlan, val destinationLabel: String) : OrganizeStage

    /** A move that did not fully complete. [done].failed is kept selected for a retry. */
    class Result(
        val done: MoveEvent.Done,
        val plan: MovePlan,
        val destinationLabel: String,
    ) : OrganizeStage
}

/**
 * The folder the selection came from; the only way a move can be undone is back to a place we know.
 */
internal class MoveOrigin(val sourceId: SourceId, val relativePath: String)

/**
 * Drives Add to collection, Move and Copy for one screen. Plain class owned by the ViewModel:
 * [stage] and the progress counters are snapshot state, so the screen reads each in the one leaf
 * that shows it (progress never recomposes the grid).
 *
 * Consent: MediaStore move consent, where the platform needs it, is part of the repository's
 * durable `executeMove` (see WIRING.md); this controller reports a declined or failed item as
 * `failed` and keeps it selected, never as success.
 */
@Stable
internal class OrganizeController(
    private val folders: FoldersRepository,
    private val collections: CollectionsRepository,
    private val scope: CoroutineScope,
    private val resolve: suspend (SelectionSnapshot) -> List<MediaId>,
    private val origin: () -> MoveOrigin?,
    private val emit: (FolderMessage) -> Unit,
    private val onMoved: (List<MediaId>) -> Unit,
    private val onKeepSelection: (LongArray) -> Unit,
) {
    var stage: OrganizeStage by mutableStateOf(OrganizeStage.Idle)
        private set

    /** Items finished and total, for the progress line. Coarse (the repository emits at ~4 Hz). */
    var progressDone: Long by mutableLongStateOf(0L)
        private set

    var progressTotal: Long by mutableLongStateOf(0L)
        private set

    private var job: Job? = null
    private var lastMove: LastMove? = null

    private class LastMove(val moved: List<MediaId>, val origin: MoveOrigin)

    fun open(selection: SelectionSnapshot) {
        stage = OrganizeStage.Menu(selection)
    }

    fun dismiss() {
        if (stage is OrganizeStage.Running) return // leaving mid-run is Stop, not Back
        stage = OrganizeStage.Idle
    }

    /** Back inside the flow: Review returns to the destination list, the rest close. */
    fun back() {
        when (val s = stage) {
            is OrganizeStage.Review -> stage = OrganizeStage.ChooseDestination(s.ids, s.plan.copy)
            is OrganizeStage.ChooseCollection,
            is OrganizeStage.ChooseDestination -> stage = OrganizeStage.Idle
            else -> dismiss()
        }
    }

    fun chooseCollection() {
        val menu = stage as? OrganizeStage.Menu ?: return
        stage = OrganizeStage.Working
        scope.launch { stage = OrganizeStage.ChooseCollection(resolve(menu.selection)) }
    }

    fun chooseDestination(copy: Boolean) {
        val menu = stage as? OrganizeStage.Menu ?: return
        stage = OrganizeStage.Working
        scope.launch { stage = OrganizeStage.ChooseDestination(resolve(menu.selection), copy) }
    }

    fun addTo(collection: MediaCollection) {
        val s = stage as? OrganizeStage.ChooseCollection ?: return
        stage = OrganizeStage.Working
        scope.launch {
            when (val out = collections.add(collection.id, s.ids)) {
                is Outcome.Success ->
                    emit(FolderMessage.AddedToCollection(s.ids.size, collection.name, out.value))
                is Outcome.Failure -> emit(FolderMessage.Failed(out.error))
            }
            stage = OrganizeStage.Idle
        }
    }

    fun createCollection(name: String) {
        val s = stage as? OrganizeStage.ChooseCollection ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        stage = OrganizeStage.Working
        scope.launch {
            when (val out = collections.createManual(trimmed, s.ids)) {
                is Outcome.Success -> emit(FolderMessage.CollectionCreated(trimmed))
                is Outcome.Failure -> emit(FolderMessage.Failed(out.error))
            }
            stage = OrganizeStage.Idle
        }
    }

    /** Builds the plan (reads only) and shows it. Nothing changes until [confirm]. */
    fun pickDestination(sourceId: SourceId, relativePath: String, label: String) {
        val s = stage as? OrganizeStage.ChooseDestination ?: return
        stage = OrganizeStage.Working
        scope.launch { plan(s.ids, sourceId, relativePath, s.copy, label) }
    }

    private suspend fun plan(
        ids: List<MediaId>,
        sourceId: SourceId,
        path: String,
        copy: Boolean,
        label: String,
    ) {
        when (val out = folders.planMove(ids, sourceId, path, copy)) {
            is Outcome.Success -> stage = OrganizeStage.Review(ids, out.value, label)
            is Outcome.Failure -> {
                emit(FolderMessage.Failed(out.error))
                stage = OrganizeStage.ChooseDestination(ids, copy)
            }
        }
    }

    fun confirm() {
        val s = stage as? OrganizeStage.Review ?: return
        if (s.plan.blockedReason != null || s.plan.movableCount == 0) return
        start(s.plan, s.destinationLabel)
    }

    /** Retries only what did not move (completed items are never repeated). */
    fun retryFailed() {
        val s = stage as? OrganizeStage.Result ?: return
        val failed = s.done.failed
        if (failed.isEmpty()) return
        stage = OrganizeStage.Working
        scope.launch {
            plan(
                failed,
                s.plan.destinationSourceId,
                s.plan.destinationRelativePath,
                s.plan.copy,
                s.destinationLabel,
            )
        }
    }

    private fun start(plan: MovePlan, label: String) {
        stage = OrganizeStage.Running(plan, label)
        progressDone = 0L
        progressTotal = plan.movableCount.toLong()
        job = scope.launch {
            folders.executeMove(plan).collect { event ->
                when (event) {
                    is MoveEvent.Running -> {
                        progressDone = event.progress.done
                        event.progress.total?.let { progressTotal = it }
                    }
                    is MoveEvent.Done -> finish(event, plan, label)
                }
            }
        }
    }

    /**
     * Stop: collection ends, items already moved stay moved (spec: cancellation cannot undo a
     * committed deletion), the screen reloads from the catalog.
     */
    fun stop() {
        job?.cancel()
        job = null
        if (stage is OrganizeStage.Running) stage = OrganizeStage.Idle
    }

    private fun finish(done: MoveEvent.Done, plan: MovePlan, label: String) {
        job = null
        if (!plan.copy && done.moved.isNotEmpty()) onMoved(done.moved)
        val from = origin()
        lastMove =
            if (!plan.copy && done.undo != null && from != null) LastMove(done.moved, from)
            else null
        if (done.failed.isEmpty()) {
            stage = OrganizeStage.Idle
            emit(
                FolderMessage.Moved(
                    count = done.moved.size,
                    destination = label,
                    copy = plan.copy,
                    undoable = lastMove != null,
                )
            )
        } else {
            onKeepSelection(LongArray(done.failed.size) { done.failed[it].value })
            stage = OrganizeStage.Result(done, plan, label)
        }
    }

    /** Dismisses the partial-result dialog, keeping the failed subset selected. */
    fun closeResult() {
        val s = stage as? OrganizeStage.Result ?: return
        stage = OrganizeStage.Idle
        if (s.done.moved.isNotEmpty()) {
            emit(
                FolderMessage.Moved(
                    count = s.done.moved.size,
                    destination = s.destinationLabel,
                    copy = s.plan.copy,
                    undoable = false,
                )
            )
        }
    }

    /**
     * Undo of the last move: a reviewed-free reverse move back to the folder it came from. The
     * ledger records it like any other move.
     */
    fun undoLastMove() {
        val last = lastMove ?: return
        lastMove = null
        scope.launch {
            when (
                val out =
                    folders.planMove(
                        last.moved,
                        last.origin.sourceId,
                        last.origin.relativePath,
                        false,
                    )
            ) {
                is Outcome.Failure -> emit(FolderMessage.Failed(out.error))
                is Outcome.Success -> {
                    if (out.value.blockedReason != null) return@launch
                    folders.executeMove(out.value).collect { event ->
                        if (event is MoveEvent.Done && event.failed.isNotEmpty()) {
                            onKeepSelection(LongArray(event.failed.size) { event.failed[it].value })
                        }
                    }
                }
            }
        }
    }

    /** The source the selection came from, used as the default home for a new folder. */
    fun originSourceId(): SourceId? = origin()?.sourceId

    /** True when [folder] is where the selection came from (it cannot be a move destination). */
    fun isOrigin(folder: FolderSummary): Boolean {
        val o = origin() ?: return false
        return folder.folder.sourceId == o.sourceId && folder.folder.relativePath == o.relativePath
    }
}
