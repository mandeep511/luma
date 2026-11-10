package app.luma.feature.search.data

import app.luma.core.data.MediaRepository
import app.luma.core.data.api.PeopleRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogSearchPeopleDirectory(people: PeopleRepository) :
    SearchPeopleDirectory by PeopleRepositoryDirectory(people)

@Inject
@ContributesBinding(AppScope::class)
class SearchPreviewLookup(media: MediaRepository) : PreviewLookup by CatalogPreviewLookup(media)
