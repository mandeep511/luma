package app.luma.feature.memories

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.data.api.MemoriesRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.feature.memories.state.MemoriesController
import app.luma.feature.memories.state.MemoriesLocalSettings
import app.luma.feature.memories.state.MemoryStoryController
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/** Page + Explore card state. The engine is a singleton; this is only the surface's view of it. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class MemoriesViewModel(
    repository: MemoriesRepository,
    context: Context,
    val thumbnails: ThumbnailPipeline,
) : ViewModel() {
    private val settings = MemoriesLocalSettings(context.applicationContext)
    val controller =
        MemoriesController(repository, settings.showOnAll, settings::setShowOnAll, viewModelScope)
}

/** One story. Its route id selects the story; the controller keeps the pager and edits. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class MemoryStoryViewModel(
    repository: MemoriesRepository,
    val thumbnails: ThumbnailPipeline,
) : ViewModel() {
    val controller = MemoryStoryController(repository, viewModelScope)
}
