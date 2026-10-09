package app.luma.feature.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.model.MediaId
import app.luma.feature.viewer.data.ViewerActions
import app.luma.feature.viewer.data.ViewerDirection
import app.luma.feature.viewer.data.ViewerMediaSource
import app.luma.feature.viewer.details.ViewerDetailsSource
import app.luma.feature.viewer.image.ViewerImageLoader
import app.luma.feature.viewer.pager.ViewerWindow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Viewer state that must survive configuration changes: the bounded page window, the current item
 * and its favourite flag. All I/O is in the injected sources (off the main thread).
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class ViewerViewModel(
    media: ViewerMediaSource,
    actions: ViewerActions,
    val images: ViewerImageLoader,
    val details: ViewerDetailsSource,
) : ViewModel() {
    val pager = ViewerPagerController(media, actions, viewModelScope)
}

/**
 * The pager's data side, separate from the ViewModel so tests can drive it with fakes and a test
 * scope. State fields change only at transitions (a page settles, a block arrives).
 */
class ViewerPagerController(
    private val media: ViewerMediaSource,
    private val actions: ViewerActions,
    private val scope: CoroutineScope,
) {
    var window: ViewerWindow by mutableStateOf(ViewerWindow(moreBefore = false, moreAfter = false))
        private set

    var currentId: MediaId? by mutableStateOf(null)
        private set

    var favourite: Boolean by mutableStateOf(false)
        private set

    /** True when the opening item no longer exists (deleted, access revoked). */
    var missing: Boolean by mutableStateOf(false)
        private set

    private var started = false
    private var beforeJob: Job? = null
    private var afterJob: Job? = null
    private var favouriteJob: Job? = null

    /** Idempotent: rotation and returning to the entry keep the window. */
    fun start(id: MediaId) {
        if (started) return
        started = true
        currentId = id
        scope.launch {
            val item = media.item(id)
            if (item == null) {
                missing = true
                return@launch
            }
            window = ViewerWindow.single(item)
            loadFavourite(id)
            loadMore(0)
        }
    }

    /** The pager settled on [id]: remember it, refresh the favourite and extend the window. */
    fun onPageSettled(id: MediaId) {
        if (currentId == id) return
        currentId = id
        loadFavourite(id)
        val index = window.indexOf(id)
        if (index >= 0) {
            val trimmed = window.trimAround(index)
            if (trimmed !== window) window = trimmed
            loadMore(window.indexOf(id))
        }
    }

    fun toggleFavourite() {
        val id = currentId ?: return
        val next = !favourite
        favourite = next
        favouriteJob?.cancel()
        favouriteJob = scope.launch { actions.setFavourite(id, next) }
    }

    /** The item was deleted elsewhere: drop it and move to its surviving neighbour. */
    fun onRemoved(id: MediaId): MediaId? {
        val (next, neighbour) = window.remove(id)
        window = next
        if (currentId == id) currentId = neighbour
        return neighbour
    }

    private fun loadFavourite(id: MediaId) {
        scope.launch {
            val fav = actions.isFavourite(id)
            if (currentId == id) favourite = fav
        }
    }

    private fun loadMore(index: Int) {
        val w = window
        if (w.size == 0) return
        if (w.needsBefore(index) && beforeJob?.isActive != true) {
            val first = w.items.first().id
            beforeJob = scope.launch {
                val newer = media.neighbours(first, ViewerDirection.Before, ViewerWindow.PAGE_SIZE)
                window = window.prepend(newer, ViewerWindow.PAGE_SIZE)
            }
        }
        if (w.needsAfter(index) && afterJob?.isActive != true) {
            val last = w.items.last().id
            afterJob = scope.launch {
                val older = media.neighbours(last, ViewerDirection.After, ViewerWindow.PAGE_SIZE)
                window = window.append(older, ViewerWindow.PAGE_SIZE)
            }
        }
    }
}
