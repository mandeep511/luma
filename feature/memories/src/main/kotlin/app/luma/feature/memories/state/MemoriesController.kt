package app.luma.feature.memories.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.data.api.MemoriesRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MemoriesFeed
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryStory
import app.luma.core.model.MemoryType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** One snackbar. [undo] is null when the action has nothing to reverse. */
data class MemoriesMessage(val text: String, val undo: (suspend () -> Unit)? = null)

/**
 * Page state and every reversible edit. The engine owns dates, windows, membership and policy; this
 * controller only calls it and narrates the result. Reads happen on the repository's dispatchers.
 */
@Stable
class MemoriesController(
    private val repository: MemoriesRepository,
    private val showOnAllFlow: kotlinx.coroutines.flow.Flow<Boolean>,
    private val setShowOnAllValue: suspend (Boolean) -> Unit,
    private val scope: CoroutineScope,
) {
    var feed: MemoriesFeed? by mutableStateOf(null)
        private set

    var policy: MemoriesPolicy by mutableStateOf(MemoriesPolicy.Empty)
        private set

    var materializing: Boolean by mutableStateOf(false)
        private set

    var failed: Boolean by mutableStateOf(false)
        private set

    var showOnAll: Boolean by mutableStateOf(true)
        private set

    private val _messages = MutableSharedFlow<MemoriesMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<MemoriesMessage> = _messages.asSharedFlow()

    private val shown = HashSet<String>()
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch { repository.observeFeed().collectLatest { feed = it } }
        scope.launch { repository.observePolicy().collectLatest { policy = it } }
        scope.launch { showOnAllFlow.collectLatest { showOnAll = it } }
        refresh()
    }

    /** Safe on every open: the engine reuses its checkpoint and persisted selection. */
    fun refresh() {
        scope.launch {
            materializing = true
            failed = false
            val result = repository.materialize()
            materializing = false
            failed = result is Outcome.Failure
        }
    }

    /** One impression per story per controller lifetime; only called when a card composes. */
    fun impression(cardId: MemoryId) {
        if (!shown.add(cardId.value)) return
        scope.launch { repository.recordImpression(cardId) }
    }

    fun dismiss(cardId: MemoryId) {
        scope.launch {
            if (repository.dismiss(cardId) is Outcome.Success) {
                _messages.emit(
                    MemoriesMessage("Hidden from Memories") { repository.restore(cardId) }
                )
            }
        }
    }

    fun notNow(cardId: MemoryId) {
        scope.launch {
            if (repository.dismiss(cardId) is Outcome.Success) {
                _messages.emit(MemoriesMessage("Not now") { repository.restore(cardId) })
            }
        }
    }

    fun setShowOnAllEnabled(value: Boolean) {
        scope.launch {
            setShowOnAllValue(value)
            showOnAll = value
        }
    }

    fun removeItem(storyId: MemoryId, mediaId: MediaId) {
        scope.launch {
            when (val result = repository.removeItem(storyId, mediaId)) {
                is Outcome.Success ->
                    _messages.emit(
                        MemoriesMessage("Removed from this memory") {
                            repository.undo(result.value)
                        }
                    )
                is Outcome.Failure ->
                    _messages.emit(MemoriesMessage("This photo is no longer here."))
            }
        }
    }

    fun hideDateRange(startDay: Int, endDay: Int) {
        scope.launch {
            when (val result = repository.hideDateRange(startDay, endDay)) {
                is Outcome.Success ->
                    _messages.emit(
                        MemoriesMessage("These photos won't appear in Memories") {
                            repository.unhideDateRange(result.value)
                        }
                    )
                is Outcome.Failure ->
                    _messages.emit(MemoriesMessage("Those dates couldn't be hidden."))
            }
        }
    }

    fun unhideDateRange(id: Long) {
        scope.launch { repository.unhideDateRange(id) }
    }

    fun setTypeEnabled(type: MemoryType, enabled: Boolean) {
        scope.launch { repository.setTypeEnabled(type, enabled) }
    }

    fun clearSeen() {
        scope.launch {
            if (repository.clearSeen() is Outcome.Success) {
                _messages.emit(MemoriesMessage("Memories will open from the start again"))
            }
        }
    }
}

/** Story state plus its edits. Kept separate so the page owns its list and the story its pager. */
@Stable
class MemoryStoryController(
    private val repository: MemoriesRepository,
    private val scope: CoroutineScope,
) {
    var story: MemoryStory? by mutableStateOf(null)
        private set

    var loaded: Boolean by mutableStateOf(false)
        private set

    private val _messages = MutableSharedFlow<MemoriesMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<MemoriesMessage> = _messages.asSharedFlow()

    private var started = false
    private var storyId: MemoryId? = null

    fun start(id: MemoryId) {
        if (started && storyId == id) return
        started = true
        storyId = id
        scope.launch {
            repository.observeStory(id).collectLatest {
                story = it
                loaded = true
            }
        }
    }

    fun markSeen(mediaId: MediaId) {
        val id = storyId ?: return
        scope.launch { repository.markSeen(id, mediaId) }
    }

    /** Re-read the policy gate at the tap, rather than sharing a stale pager snapshot. */
    fun sharePhoto(mediaId: MediaId, onShare: suspend (MediaId) -> Unit) {
        val id = storyId ?: return
        scope.launch {
            val current = repository.story(id)
            if (current?.items?.any { it.mediaId == mediaId } == true) onShare(mediaId)
            else _messages.emit(MemoriesMessage("This photo is no longer in this memory."))
        }
    }

    fun shareUnavailable() {
        scope.launch {
            _messages.emit(MemoriesMessage("This photo couldn't be shared. Try again."))
        }
    }

    fun setCover(mediaId: MediaId) {
        val id = storyId ?: return
        scope.launch {
            when (val result = repository.setCover(id, mediaId)) {
                is Outcome.Success ->
                    _messages.emit(
                        MemoriesMessage("Cover changed") { repository.undo(result.value) }
                    )
                is Outcome.Failure -> _messages.emit(MemoriesMessage("That cover isn't available."))
            }
        }
    }

    fun resetCover() {
        val id = storyId ?: return
        scope.launch {
            when (val result = repository.setCover(id, null)) {
                is Outcome.Success ->
                    _messages.emit(
                        MemoriesMessage("Cover changed") { repository.undo(result.value) }
                    )
                is Outcome.Failure ->
                    _messages.emit(MemoriesMessage("That cover couldn't be changed."))
            }
        }
    }

    fun setTitle(title: String?) {
        val id = storyId ?: return
        scope.launch { repository.setTitle(id, title) }
    }

    fun removeItem(mediaId: MediaId) {
        val id = storyId ?: return
        scope.launch {
            when (val result = repository.removeItem(id, mediaId)) {
                is Outcome.Success ->
                    _messages.emit(
                        MemoriesMessage("Removed from this memory") {
                            repository.undo(result.value)
                        }
                    )
                is Outcome.Failure ->
                    _messages.emit(MemoriesMessage("This photo is no longer here."))
            }
        }
    }

    fun hide() {
        val id = storyId ?: return
        scope.launch {
            if (repository.dismiss(id) is Outcome.Success) {
                _messages.emit(MemoriesMessage("Hidden from Memories") { repository.restore(id) })
            }
        }
    }

    fun notNow() {
        val id = storyId ?: return
        scope.launch {
            if (repository.dismiss(id) is Outcome.Success) {
                _messages.emit(MemoriesMessage("Not now") { repository.restore(id) })
            }
        }
    }

    fun hideDates(startDay: Int, endDay: Int) {
        scope.launch {
            when (val result = repository.hideDateRange(startDay, endDay)) {
                is Outcome.Success ->
                    _messages.emit(
                        MemoriesMessage("These photos won't appear in Memories") {
                            repository.unhideDateRange(result.value)
                        }
                    )
                is Outcome.Failure ->
                    _messages.emit(MemoriesMessage("Those dates couldn't be hidden."))
            }
        }
    }
}
