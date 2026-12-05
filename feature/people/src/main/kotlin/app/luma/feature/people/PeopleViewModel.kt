package app.luma.feature.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.data.action.PhotoActionOutcome
import app.luma.core.data.action.PhotoActionSession
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.ShareFacts
import app.luma.core.data.api.ShareFactsRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.VaultRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.data.PeopleIndexing
import app.luma.feature.people.data.PersonCoverResolver
import app.luma.feature.people.model.MessageKind
import app.luma.feature.people.model.PeopleCommands
import app.luma.feature.people.model.PeopleRootModel
import app.luma.feature.people.model.PersonCard
import app.luma.feature.people.model.PersonDetailModel
import app.luma.feature.people.model.ReviewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * One ViewModel for every People surface (root, person, review, "This is me", tag). Each Navigation
 * 3 entry gets its own instance; sub-models are created on demand and cancelled when replaced, so
 * an entry only pays for what it shows.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class PeopleViewModel(
    private val repo: PeopleRepository,
    private val folders: FoldersRepository,
    private val covers: PersonCoverResolver,
    indexing: PeopleIndexing,
    val faces: FaceImageLoader,
    val thumbnails: ThumbnailPipeline,
    trash: TrashRepository,
    vault: VaultRepository,
    shareFacts: ShareFactsRepository,
    media: MediaRepository,
    @Dispatcher(LumaDispatcher.Default) private val cpu: CoroutineDispatcher,
) : ViewModel() {
    val commands = PeopleCommands(repo, viewModelScope)

    /** The normal photo actions, shared with Search and All through [PhotoActionSession]. */
    val mediaActions =
        PhotoActionSession(trash, vault, shareFacts, media, viewModelScope)

    val root = PeopleRootModel(repo, folders, covers, indexing, commands, viewModelScope, cpu)

    // List-detail keeps the last few person pages warm so switching back is instant.
    private val details = LinkedHashMap<Long, PersonDetailModel>(MAX_DETAILS, 0.75f, true)
    private var review: ReviewModel? = null

    init {
        // A deleted or Locked photo is no longer this person's photo. Reload the loaded pages so
        // the grid tells the truth immediately; the person's count and cover follow on their own.
        viewModelScope.launch {
            mediaActions.outcomes.collect { outcome ->
                val changed =
                    outcome is PhotoActionOutcome.Trashed ||
                        outcome is PhotoActionOutcome.MovedToLocked
                if (changed) details.values.forEach { it.photos.refresh() }
            }
        }
    }

    suspend fun shareFacts(ids: LongArray): ShareFacts = mediaActions.shareFacts(ids)

    suspend fun shareUris(ids: LongArray): List<String> = mediaActions.shareUris(ids)

    /** Undo returns the photo to the library; the visible page reloads when the write lands. */
    suspend fun undoTrash(token: UndoToken): Outcome<Unit> {
        val result = mediaActions.undoTrash(token)
        details.values.forEach { it.photos.refresh() }
        return result
    }

    /** Undo a Move to Locked: the photo returns to the library and the page re-reads it. */
    suspend fun undoVault(token: UndoToken): Outcome<Unit> {
        val result = mediaActions.undoVault(token)
        details.values.forEach { it.photos.refresh() }
        return result
    }

    /** The page model for [id]; main thread only (called from composition via remember). */
    fun detail(id: PersonId): PersonDetailModel {
        details[id.value]?.let {
            return it
        }
        val model = PersonDetailModel(id, repo, covers, commands, viewModelScope, cpu)
        details[id.value] = model
        if (details.size > MAX_DETAILS) {
            val eldest = details.entries.iterator().next()
            if (eldest.key != id.value) {
                eldest.value.close()
                details.remove(eldest.key)
            }
        }
        return model
    }

    /** The review session for [person] (null: everyone). A different scope starts a new session. */
    fun review(person: PersonId?): ReviewModel {
        review
            ?.takeIf { it.person == person }
            ?.let {
                return it
            }
        review?.close()
        return ReviewModel(person, repo, covers, commands, viewModelScope, cpu).also { review = it }
    }

    /** The displayable uri of [mediaId], for manual tagging. */
    suspend fun mediaUri(mediaId: MediaId): String? = covers.mediaUri(mediaId)

    /**
     * Manual tag for a face the detector missed ("Added by you"; clustering never overwrites it).
     * Suspends until the correction commits, so the tag entry can pop only after the write.
     */
    suspend fun tagNow(mediaId: MediaId, box: NormBox, person: PersonCard): Boolean =
        commands.correct(
            PersonCorrection.Tag(mediaId, box, person.id),
            MessageKind.Tagged,
            person.name,
        ) != null

    /** "Name a face" from the empty state: create the person and tag the face in one correction. */
    suspend fun tagNewPersonNow(mediaId: MediaId, box: NormBox, name: String): Boolean =
        commands.tagNewPerson(mediaId, box, name)

    override fun onCleared() {
        details.values.forEach { it.close() }
        details.clear()
        review?.close()
        review = null
    }

    private companion object {
        const val MAX_DETAILS = 3
    }
}
