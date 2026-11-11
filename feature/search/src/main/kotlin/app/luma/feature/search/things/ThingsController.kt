package app.luma.feature.search.things

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.data.api.ObjectCatalogRepository
import app.luma.core.model.MediaId
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** One label with its resolved preview thumbnails. */
@Immutable
data class Thing(
    val label: String,
    val photoCount: Int,
    val previews: List<PreviewRef>,
)

/**
 * Things space: the object labels the catalog really holds, most common first. Previews resolve once
 * per label set; a new label or a re-indexed photo replaces the list, nothing re-resolves per frame.
 */
@Stable
class ThingsController(
    private val repository: ObjectCatalogRepository,
    private val previews: PreviewLookup,
    private val scope: CoroutineScope,
) {
    var things: List<Thing> by mutableStateOf(emptyList())
        private set

    /** False until the first snapshot lands (no empty-state flash on open). */
    var loaded: Boolean by mutableStateOf(false)
        private set

    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            repository.observeTopLabels().collectLatest { list ->
                val refs = HashMap<MediaId, PreviewRef>()
                for (id in list.flatMap { it.previewMediaIds }) {
                    previews.resolve(id)?.let { refs[id] = it }
                }
                things =
                    list.map { Thing(it.label, it.photoCount, it.previewMediaIds.mapNotNull(refs::get)) }
                loaded = true
            }
        }
    }
}
