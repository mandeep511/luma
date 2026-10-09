package app.luma.feature.search.data

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.ExploreRepository
import app.luma.core.data.api.SearchRepository
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher

// Stand-in bindings until :core:data implements the Search and Explore contracts (see WIRING.md).
// Each one must be deleted in the same change that adds the real `@ContributesBinding`, or the
// graph reports a duplicate binding.

/** TODO(wiring): delete when :core:data binds `SearchRepository`. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class FakeSearchRepositoryBinding(@Dispatcher(LumaDispatcher.Default) cpu: CoroutineDispatcher) :
    SearchRepository by FakeSearchRepository(cpu)

/** TODO(wiring): delete when :core:data binds `ExploreRepository`. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class FakeExploreRepositoryBinding : ExploreRepository by FakeExploreRepository()

/**
 * TODO(wiring): replace with `PeopleRepositoryDirectory` (bind it here) once `PeopleRepository` has
 * a binding.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class FakeSearchPeopleDirectoryBinding : SearchPeopleDirectory by FakeSearchPeopleDirectory()

/**
 * Resolves preview ids for Explore covers: synthetic ids from the fakes first, then the catalog.
 * TODO(wiring): when the fakes go, bind [CatalogPreviewLookup] directly.
 */
@Inject
@ContributesBinding(AppScope::class)
class SearchPreviewLookup(media: MediaRepository) : PreviewLookup {
    private val catalog = CatalogPreviewLookup(media)

    override suspend fun resolve(id: MediaId): PreviewRef? =
        SampleLibrary.item(id.value)?.let { PreviewRef(id, SampleLibrary.uri(it.id), 1L, 0) }
            ?: catalog.resolve(id)
}
