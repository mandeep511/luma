package app.luma.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.MediaRepository
import app.luma.core.data.action.PhotoActionSession
import app.luma.core.data.api.ExploreRepository
import app.luma.core.data.api.ObjectCatalogRepository
import app.luma.core.data.api.SearchRepository
import app.luma.core.data.api.ShareFactsRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.VaultRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.SearchPeopleDirectory
import app.luma.feature.search.explore.ExploreController
import app.luma.feature.search.state.SearchController
import app.luma.feature.search.things.ThingsController
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineDispatcher

/**
 * AI Search state that survives configuration changes (query, scope, results, scroll anchor via the
 * grid state the screen remembers). All work is in the controller and the repository.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SearchViewModel(
    repository: SearchRepository,
    people: SearchPeopleDirectory,
    val thumbnails: ThumbnailPipeline,
    val previews: PreviewLookup,
    doctor: app.luma.core.data.search.SearchDoctor,
    trash: TrashRepository,
    vault: VaultRepository,
    shareFacts: ShareFactsRepository,
    media: MediaRepository,
    @Dispatcher(LumaDispatcher.Default) cpu: CoroutineDispatcher,
) : ViewModel() {
    val controller = SearchController(repository, people, viewModelScope, cpu, doctor)

    /** The normal photo actions a result can carry, shared with All, Folders and People. */
    val mediaActions =
        PhotoActionSession(trash, vault, shareFacts, media, viewModelScope)
}

/** Explore root state: spaces, edit mode and resolved previews. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class ExploreViewModel(
    repository: ExploreRepository,
    people: SearchPeopleDirectory,
    previews: PreviewLookup,
    val thumbnails: ThumbnailPipeline,
) : ViewModel() {
    val controller = ExploreController(repository, people, previews, viewModelScope)
}

/** Things space state: detected labels, their counts and preview thumbnails. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class ThingsViewModel(
    objects: ObjectCatalogRepository,
    previews: PreviewLookup,
    val thumbnails: ThumbnailPipeline,
) : ViewModel() {
    val controller = ThingsController(objects, previews, viewModelScope)
}
