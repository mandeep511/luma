package app.luma.feature.viewer.details

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.api.EditRepository
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.data.api.MediaDetailsRepository
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.ProvenanceRepository
import app.luma.core.model.Face
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FolderSummary
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaDetails as CatalogDetails
import app.luma.core.model.MediaItem
import app.luma.core.model.Person
import app.luma.core.model.PersonId
import app.luma.core.model.Provenance
import app.luma.core.model.RecipeState
import app.luma.core.model.RecipeVersion
import app.luma.core.model.SpaceCoverage
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * The story sheet over the shared contracts (docs/architecture/contracts.md): catalog + EXIF from
 * [MediaDetailsRepository], AI info from [ProvenanceRepository], faces and names from
 * [PeopleRepository], edits from [EditRepository], collections and folder from the library
 * repositories. Collected only while details is engaged (the viewer composes the sheet lazily).
 *
 * Every upstream is cold, distinct and does its own I/O off the main thread; the merge and the
 * mapping to sentences run on [default], so collection on Main never parses or formats.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Inject
@ContributesBinding(AppScope::class)
class RepositoryViewerDetailsSource(
    private val details: MediaDetailsRepository,
    private val provenance: ProvenanceRepository,
    private val people: PeopleRepository,
    private val edits: EditRepository,
    private val collections: CollectionsRepository,
    private val folders: FoldersRepository,
    private val indexing: IndexingStatusSource,
    private val settings: SettingsStore,
    @Dispatcher(LumaDispatcher.Default) private val default: CoroutineDispatcher,
) : ViewerDetailsSource {

    private class Faces(
        val consent: FaceGroupingConsent,
        val faces: List<Face>,
        val people: Map<PersonId, Person>,
    )

    private class Library(
        val recipe: RecipeState,
        val history: List<RecipeVersion>,
        val collectionNames: List<String>,
        val folder: FolderSummary?,
    )

    override fun observe(item: MediaItem): Flow<MediaDetails?> {
        val id = item.id
        val faces: Flow<Faces> =
            people.consent.distinctUntilChanged().flatMapLatest { consent ->
                if (consent != FaceGroupingConsent.Granted) {
                    flowOf(Faces(consent, emptyList(), emptyMap()))
                } else {
                    combine(
                        people.observeFacesIn(id),
                        people.observePeople(includeHidden = true),
                    ) { f, all ->
                        val wanted = f.mapNotNullTo(HashSet()) { it.personId }
                        Faces(
                            consent,
                            f,
                            if (wanted.isEmpty()) emptyMap()
                            else all.filter { it.id in wanted }.associateBy { it.id },
                        )
                    }
                }
            }
        val names: Flow<List<String>> =
            combine(collections.observeCollectionsOf(id), collections.observeCollections()) {
                    ids,
                    all ->
                    if (ids.isEmpty()) emptyList()
                    else {
                        val set = ids.toHashSet()
                        all.filter { it.id in set }.map { it.name }
                    }
                }
                .distinctUntilChanged()
        val folder: Flow<FolderSummary?> =
            item.folderId?.let { folders.observeFolder(it) } ?: flowOf(null)
        val library: Flow<Library> =
            combine(edits.observeState(id), edits.observeHistory(id), names, folder) {
                state,
                history,
                n,
                f ->
                Library(state, history, n, f)
            }
        val coverage: Flow<SpaceCoverage?> =
            indexing.status
                .map { s -> s.spaces.firstOrNull { it.space == IndexSpace.Faces } }
                .distinctUntilChanged()
        val removeDefault: Flow<Boolean> = settings.observe(SettingKeys.ShareRemoveLocation)

        return combine(
                details.observeDetails(id),
                provenance.observeProvenance(id),
                faces,
                library,
                combine(coverage, removeDefault) { c, r -> c to r },
            ) { d: CatalogDetails?, p: Provenance, f: Faces, l: Library, extra ->
                if (d == null) null
                else
                    storyDetails(
                        DetailsInputs(
                            item = item,
                            details = d,
                            provenance = p,
                            consent = f.consent,
                            faces = f.faces,
                            people = f.people,
                            faceCoverage = extra.first,
                            recipe = l.recipe,
                            history = l.history,
                            collectionNames = l.collectionNames,
                            folder = l.folder,
                            removeLocationDefault = extra.second,
                            ocrText = d.ocrText,
                            ocrVersion = d.ocrVersion,
                            ocrLines = d.ocrLines,
                            objects = d.objects,
                        ),
                        ZoneId.systemDefault(),
                        Instant.now(),
                    )
            }
            .flowOn(default)
            .distinctUntilChanged()
    }
}
