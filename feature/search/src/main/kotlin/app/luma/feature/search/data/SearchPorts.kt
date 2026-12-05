package app.luma.feature.search.data

import androidx.compose.runtime.Immutable
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.FaceLearning
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** What Search and Explore show for a person: chip labels, Explore's People preview. */
@Immutable
data class PersonLabel(
    val id: PersonId,
    /** Null for an unnamed group ("Add name"). */
    val name: String?,
    val photoCount: Int,
    val coverMediaId: MediaId?,
)

/**
 * The narrow slice of People that Search needs (scope chip names, Explore preview). A port so the
 * feature compiles and runs before `PeopleRepository` has a binding; see WIRING.md.
 */
interface SearchPeopleDirectory {
    /** Visible (non-hidden) people; cold, distinct, main-safe. */
    fun observePeople(): Flow<List<PersonLabel>>

    /**
     * The catalog's real face counts and the rebuild signal. The default keeps pre-binding fakes
     * working; the real adapter below forwards it so Explore can say when groups are being rebuilt.
     */
    fun observeFaceLearning(): Flow<FaceLearning> = flowOf(FaceLearning(0, 0))

    /**
     * People visible in these photos. Absent ids are omitted. An empty map means "no presence
     * data", never "nobody"; the strip is simply not shown.
     */
    suspend fun peopleIn(mediaIds: List<MediaId>): Map<MediaId, List<PersonId>> = emptyMap()
}

/** The real adapter. Bind it (and delete the fake binding) once `PeopleRepository` is bound. */
class PeopleRepositoryDirectory(private val people: PeopleRepository) : SearchPeopleDirectory {
    override fun observePeople(): Flow<List<PersonLabel>> =
        people
            .observePeople(includeHidden = false)
            // The catalog emits on IO, but this projection allocates one label per person. Keep it
            // off Main: Search/Explore/Review collect it while face indexing updates counts.
            .map { list ->
                list.map { PersonLabel(it.id, it.name, it.photoCount, it.coverMediaId) }
            }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()

    override fun observeFaceLearning(): Flow<FaceLearning> = people.observeFaceLearning()

    override suspend fun peopleIn(mediaIds: List<MediaId>): Map<MediaId, List<PersonId>> =
        people.peopleIn(mediaIds)
}

/** Enough to bind a thumbnail for an id that came without a URI (Explore previews, covers). */
@Immutable
data class PreviewRef(
    val id: MediaId,
    val uri: String,
    val revision: Long,
    val orientationDegrees: Int,
    /**
     * Displayed-pixel size for region-editor aspect fitting; 0 when the source did not report it.
     */
    val widthPx: Int = 0,
    val heightPx: Int = 0,
)

/** Resolves preview ids to thumbnail refs. Main-safe (the repository moves to IO). */
fun interface PreviewLookup {
    suspend fun resolve(id: MediaId): PreviewRef?
}

/** Over the catalog's [MediaRepository] (already bound in :core:data). */
class CatalogPreviewLookup(private val media: MediaRepository) : PreviewLookup {
    override suspend fun resolve(id: MediaId): PreviewRef? =
        media.item(id)?.let {
            PreviewRef(
                id = it.id,
                uri = it.uri,
                revision = it.revision,
                orientationDegrees = it.orientationDegrees,
                widthPx = it.widthPx,
                heightPx = it.heightPx,
            )
        }
}
