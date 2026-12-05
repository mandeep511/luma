package app.luma.feature.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.Outcome
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.CollectionId
import app.luma.core.model.FolderId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Folders root. Everything it shows comes from cached catalog rows (counts, covers, preferences),
 * so opening it never walks storage. The list is partitioned once on a background dispatcher and
 * published as one immutable [FoldersUiState]; the main thread only draws.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
public class FoldersViewModel(
    private val folders: FoldersRepository,
    private val collections: CollectionsRepository,
    trash: TrashRepository,
    private val sync: LibrarySync,
    public val thumbnails: ThumbnailPipeline,
) : ViewModel(), FolderMessageSource {
    private val catalogRetry = MutableStateFlow(0L)

    private val catalog =
        combine(
            observeCatalog(catalogRetry) { folders.observeFolders() },
            observeCatalog(catalogRetry) { collections.observeCollections() },
        ) { all, cols ->
            buildFoldersState(all.rows, cols.rows, trashCount = 0)
                .copy(
                    loaded = all.loaded,
                    collectionsLoaded = cols.loaded,
                    foldersFailed = all.failed,
                    collectionsFailed = cols.failed,
                )
        }

    /**
     * The folder list must not wait for the optional trash badge. [catalog] renders as soon as the
     * folders answer; collections and the count arrive independently. A count failure keeps the
     * list usable instead of taking the whole screen down with it.
     */
    // The badge is part of the painted header, so a resubscription must replay the last real count
    // instead of zero: a visible "(N)" that disappears and returns is a repaint of the whole bar.
    private var lastTrashCount = 0
    public val state: StateFlow<FoldersUiState> =
        combine(
                catalog,
                trash
                    .observeCount()
                    .onEach { lastTrashCount = it }
                    .onStart { emit(lastTrashCount) }
                    .catch { emit(lastTrashCount) },
            ) { base, trashed ->
                base.copy(trashCount = trashed)
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FoldersUiState())

    /** Photo access and detached-source count, for the empty and partial states. */
    public val library: StateFlow<LibraryStatus> = sync.status

    private val outbox = Channel<FolderMessage>(Channel.BUFFERED)
    override val messages: Flow<FolderMessage> = outbox.receiveAsFlow()

    public fun refreshAccess() = sync.refreshAccess()

    /** Restarts failed catalog observations without requiring a new navigation entry. */
    public fun retryCatalog() {
        catalogRetry.value++
    }

    public fun setPinned(id: Long, pinned: Boolean) {
        viewModelScope.launch { report(folders.setPinned(FolderId(id), pinned)) }
    }

    /** Hides a folder from All, search and AI. Reversible: the snackbar offers Undo. */
    public fun exclude(id: Long, name: String) {
        viewModelScope.launch {
            if (report(folders.setExcluded(FolderId(id), true))) {
                outbox.trySend(FolderMessage.Excluded(id, name))
            }
        }
    }

    public fun include(id: Long) {
        viewModelScope.launch { report(folders.setExcluded(FolderId(id), false)) }
    }

    /** Display label only. Blank restores the on-disk name. Files are never renamed. */
    public fun setLabel(id: Long, label: String) {
        val trimmed = label.trim()
        viewModelScope.launch {
            report(folders.setCustomLabel(FolderId(id), trimmed.ifEmpty { null }))
        }
    }

    public fun createCollection(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            if (report(collections.createManual(trimmed))) {
                outbox.trySend(FolderMessage.CollectionCreated(trimmed))
            }
        }
    }

    public fun setCollectionPinned(id: CollectionId, pinned: Boolean) {
        viewModelScope.launch { report(collections.setPinned(id, pinned)) }
    }

    /** Deletes the arrangement only; media is untouched. Undo restores it. */
    public fun deleteCollection(id: CollectionId, name: String) {
        viewModelScope.launch {
            when (val outcome = collections.delete(id)) {
                is Outcome.Success ->
                    outbox.trySend(FolderMessage.CollectionDeleted(name, outcome.value))
                is Outcome.Failure -> outbox.trySend(FolderMessage.Failed(outcome.error))
            }
        }
    }

    override fun undo(message: FolderMessage) {
        when (message) {
            is FolderMessage.Excluded -> include(message.folderId)
            is FolderMessage.CollectionDeleted ->
                viewModelScope.launch { report(collections.undo(message.undo)) }
            else -> Unit
        }
    }

    private fun report(outcome: Outcome<*>): Boolean =
        when (outcome) {
            is Outcome.Success -> true
            is Outcome.Failure -> {
                outbox.trySend(FolderMessage.Failed(outcome.error))
                false
            }
        }
}

private data class CatalogRead<T>(
    val rows: List<T> = emptyList(),
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

/** Each tab owns its readiness; a delayed or failed sibling never blocks useful content. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun <T> observeCatalog(
    retry: Flow<Long>,
    source: () -> Flow<List<T>>,
): Flow<CatalogRead<T>> {
    // This belongs to the ViewModel's observation, not a cold collector. WhileSubscribed may
    // stop the upstream after a child task; restarting it must not clear already rendered rows.
    var last = CatalogRead<T>()
    return retry.flatMapLatest {
        flow {
            emit(last.copy(failed = false))
            source()
                .map { CatalogRead(rows = it, loaded = true) }
                .catch { emit(last.copy(failed = true)) }
                .collect {
                    last = it
                    emit(it)
                }
        }
    }
}
