package app.luma.feature.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.api.EditRepository
import app.luma.core.data.api.FavoritesRepository
import app.luma.core.data.api.MediaDetailsRepository
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.ProvenanceRepository
import app.luma.core.data.ml.MlGateway
import app.luma.core.model.FaceId
import app.luma.core.model.MediaId
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken
import app.luma.core.model.WatermarkService
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.feature.viewer.data.ViewerDirection
import app.luma.feature.viewer.data.ViewerMediaSource
import app.luma.feature.viewer.details.DetailsActions
import app.luma.feature.viewer.details.DetailsPerson
import app.luma.feature.viewer.details.PersonChoice
import app.luma.feature.viewer.details.PhotoUnderstanding
import app.luma.feature.viewer.details.PhotoUnderstandingController
import app.luma.feature.viewer.details.ViewerDetailsSource
import app.luma.feature.viewer.image.ViewerImageLoader
import app.luma.feature.viewer.pager.ViewerWindow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Viewer state that must survive configuration changes: the bounded page window, the current item
 * and its favourite flag, plus every command with a side effect (favourite, edits, corrections), so
 * they finish on the ViewModel's scope even if the user leaves at once. All I/O is in the injected
 * repositories (off the main thread, contracts.md).
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class ViewerViewModel(
    media: ViewerMediaSource,
    favorites: FavoritesRepository,
    private val mediaDetails: MediaDetailsRepository,
    private val edits: EditRepository,
    private val people: PeopleRepository,
    private val provenance: ProvenanceRepository,
    settings: SettingsStore,
    private val ml: MlGateway,
    val images: ViewerImageLoader,
    val details: ViewerDetailsSource,
    val text: app.luma.feature.viewer.text.ViewerTextSource,
    val collections: app.luma.core.data.api.CollectionsRepository,
    private val vault: app.luma.core.data.api.VaultRepository,
    /** The hint's durable memory and disk mask cache (one instance app-wide). */
    private val hintStore: app.luma.core.data.cutout.CutoutHintStore,
    @Dispatcher(LumaDispatcher.Default) private val default: CoroutineDispatcher,
) : ViewModel(), DetailsActions {
    private val noticeChannel = Channel<ViewerNotice>(Channel.BUFFERED)
    private val textChannel = Channel<MediaId>(Channel.CONFLATED)

    /** Snackbars, consumed once by the screen. */
    val notices: Flow<ViewerNotice> = noticeChannel.receiveAsFlow()

    /** "Select text" requests from the details sheet; conflated, consumed once by the viewer. */
    override fun textSelectionRequests(): Flow<MediaId> = textChannel.receiveAsFlow()

    /** Whole-image understanding for the photo the pager settled on. */
    private val understandingController =
        PhotoUnderstandingController(ml, settings, viewModelScope, ::notify)

    /** Subject cutout state. ViewModel-owned so a rotation keeps the mask and its actions. */
    val cutouts = app.luma.feature.viewer.cutout.CutoutController(ml, viewModelScope)

    /**
     * The automatic-subject hint. Default-off, and **draws nothing in production**: it only
     * prepares and seeds the mask so the first long-press is instant. The visible highlight is the
     * long-press reveal, which always leads to actions.
     */
    val hints =
        app.luma.feature.viewer.cutout.CutoutHintController(
            ml,
            hintStore,
            settings,
            cutouts,
            viewModelScope,
            glow = false,
        )

    val pager =
        ViewerPagerController(
            media,
            favorites,
            viewModelScope,
            onSettled = understandingController::onCurrentPhoto,
            onNotice = { noticeChannel.trySend(it) },
        )

    /** Settings › Appearance › Viewer background: "dark" (default) or "theme". */
    val darkBackground: StateFlow<Boolean> =
        settings
            .observe(SettingKeys.AppearanceViewerBg)
            .map { it == "dark" }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    // ---------------- DetailsActions ----------------

    override fun setRemoveLocation(id: MediaId, remove: Boolean) {
        command { mediaDetails.setStripLocationOnShare(id, remove).failed() }
    }

    override fun revertEdits(id: MediaId) {
        command {
            when (val r = edits.revert(id)) {
                is Outcome.Success ->
                    notify(ViewerNotice(NoticeKind.EditsReverted, undo = UndoRef.Edits(r.value)))
                is Outcome.Failure -> notify(ViewerNotice(NoticeKind.Failed))
            }
        }
    }

    override fun reapplyEdits(id: MediaId) {
        command {
            when (edits.reapply(id)) {
                is Outcome.Success -> notify(ViewerNotice(NoticeKind.EditsReapplied))
                is Outcome.Failure -> notify(ViewerNotice(NoticeKind.Failed))
            }
        }
    }

    override fun understandNow(id: MediaId) {
        understandingController.understandNow(id)
    }

    override fun understanding(id: MediaId): StateFlow<PhotoUnderstanding> =
        understandingController.status(id)

    override fun correct(correction: PersonCorrection, personName: String?) {
        val kind =
            when (correction) {
                is PersonCorrection.Confirm -> NoticeKind.FaceConfirmed
                is PersonCorrection.MoveFace,
                is PersonCorrection.MoveFaceToNewPerson,
                is PersonCorrection.Merge,
                is PersonCorrection.Split,
                is PersonCorrection.Tag -> NoticeKind.FaceMoved
                is PersonCorrection.NotThisPerson -> NoticeKind.FaceRemoved
                is PersonCorrection.Stranger -> NoticeKind.FaceStranger
                is PersonCorrection.NotAFace -> NoticeKind.NotAFace
            }
        command {
            when (val r = people.correct(correction)) {
                is Outcome.Success ->
                    notify(ViewerNotice(kind, personName, UndoRef.People(r.value)))
                is Outcome.Failure -> notify(ViewerNotice(NoticeKind.Failed))
            }
        }
    }

    override fun nameFace(person: DetailsPerson, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val personId = person.personId
        val faceId = person.faceId
        command {
            val r: Outcome<UndoToken> =
                when {
                    personId != null -> people.rename(PersonId(personId), trimmed)
                    faceId != null ->
                        people.correct(
                            PersonCorrection.MoveFaceToNewPerson(FaceId(faceId), trimmed)
                        )
                    else -> return@command
                }
            when (r) {
                is Outcome.Success ->
                    notify(ViewerNotice(NoticeKind.PersonNamed, trimmed, UndoRef.People(r.value)))
                is Outcome.Failure -> notify(ViewerNotice(NoticeKind.Failed))
            }
        }
    }

    override fun recordWatermarkCheck(id: MediaId, service: WatermarkService, found: Boolean) {
        command {
            when (provenance.recordUserCheck(id, service, found)) {
                is Outcome.Success -> notify(ViewerNotice(NoticeKind.WatermarkSaved))
                is Outcome.Failure -> notify(ViewerNotice(NoticeKind.Failed))
            }
        }
    }

    override fun recheck(id: MediaId) {
        command { provenance.recheck(id).failed() }
    }

    override fun selectText(id: MediaId) {
        textChannel.trySend(id)
    }

    override fun peopleChoices(): Flow<ImmutableList<PersonChoice>> =
        people
            .observePeople()
            .map { list ->
                list
                    .mapNotNull { p -> p.name?.let { PersonChoice(p.id.value, it, p.photoCount) } }
                    .toImmutableList()
            }
            .distinctUntilChanged()
            .flowOn(default)

    /** Move the settled photo between the library and Locked from the viewer's own More sheet. */
    fun moveToLocked(id: MediaId) {
        vaultCommand {
            when (val attempt = vault.moveIn(listOf(id))) {
                is app.luma.core.data.api.WriteAttempt.Completed -> {
                    attempt.value.undo?.let { token ->
                        notify(ViewerNotice(NoticeKind.MovedToLocked, undo = UndoRef.Vault(token)))
                    } ?: notify(ViewerNotice(NoticeKind.MovedToLocked))
                }
                is app.luma.core.data.api.WriteAttempt.NeedsConsent ->
                    notify(ViewerNotice(NoticeKind.VaultNeedsConsent))
                is app.luma.core.data.api.WriteAttempt.Failed ->
                    notify(ViewerNotice(NoticeKind.VaultMoveFailed))
            }
        }
    }

    fun moveOutOfLocked(id: MediaId) {
        vaultCommand {
            when (vault.moveOut(listOf(id))) {
                is Outcome.Success -> notify(ViewerNotice(NoticeKind.MovedOutOfLocked))
                is Outcome.Failure -> notify(ViewerNotice(NoticeKind.VaultMoveFailed))
            }
        }
    }

    /** Snackbar Undo. */
    fun undo(ref: UndoRef) {
        command {
            val r =
                when (ref) {
                    is UndoRef.Edits -> edits.undo(ref.token)
                    is UndoRef.People -> people.undo(ref.token)
                    is UndoRef.Vault -> vault.undo(ref.token)
                }
            r.failed()
        }
    }

    private fun command(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    /**
     * A vault move must report a write that could not land, not die with the coroutine: one calm
     * line, the photo stays where it was.
     */
    private fun vaultCommand(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                notify(ViewerNotice(NoticeKind.VaultMoveFailed))
            }
        }
    }

    private fun notify(notice: ViewerNotice) {
        noticeChannel.trySend(notice)
    }

    /** Expected failures keep what is on screen and say so once. */
    private fun Outcome<*>.failed() {
        if (this is Outcome.Failure) notify(ViewerNotice(NoticeKind.Failed))
    }
}

/**
 * The pager's data side, separate from the ViewModel so tests can drive it with fakes and a test
 * scope. State fields change only at transitions (a page settles, a block arrives, the catalog
 * changes under the photo), never per frame.
 */
class ViewerPagerController(
    private val media: ViewerMediaSource,
    private val favorites: FavoritesRepository,
    private val scope: CoroutineScope,
    /** The settled photo changed: stop per-photo observation for the previous one. */
    private val onSettled: (MediaId) -> Unit = {},
    private val onNotice: (ViewerNotice) -> Unit = {},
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

    /**
     * Reports an item that left the collection while the viewer was open. The host prunes it from a
     * selection so the grid's count cannot outlive the photo it counted.
     */
    var onItemGone: ((MediaId) -> Unit)? = null

    private var started = false
    private var origin: app.luma.core.model.ViewerOrigin = app.luma.core.model.ViewerOrigin.All()
    private var beforeJob: Job? = null
    private var afterJob: Job? = null
    private var favouriteJob: Job? = null
    private var favouriteWrite: Job? = null

    /** Idempotent: rotation and returning to the entry keep the window. */
    fun start(
        id: MediaId,
        origin: app.luma.core.model.ViewerOrigin = app.luma.core.model.ViewerOrigin.All(),
    ) {
        if (started) return
        started = true
        this.origin = origin
        currentId = id
        onSettled(id)
        scope.launch {
            val item = media.item(id)
            if (item == null) {
                missing = true
                return@launch
            }
            window = ViewerWindow.single(item)
            observeFavourite(id)
            loadMore(0)
        }
        scope.launch { media.mutations.collect { refreshCurrent() } }
    }

    /** The pager settled on [id]: remember it, follow its favourite and extend the window. */
    fun onPageSettled(id: MediaId) {
        if (currentId == id) return
        currentId = id
        onSettled(id)
        observeFavourite(id)
        val index = window.indexOf(id)
        if (index >= 0) {
            val trimmed = window.trimAround(index)
            if (trimmed !== window) window = trimmed
            loadMore(window.indexOf(id))
        }
    }

    /** Optimistic: the heart flips at once; the repository's flow then confirms the truth. */
    fun toggleFavourite() {
        val id = currentId ?: return
        val next = !favourite
        favourite = next
        favouriteWrite?.cancel()
        favouriteWrite = scope.launch {
            if (favorites.setFavorite(listOf(id), next) is Outcome.Failure) {
                if (currentId == id) favourite = !next
                onNotice(ViewerNotice(NoticeKind.Failed))
            }
        }
    }

    /** The item was deleted elsewhere: drop it and move to its surviving neighbour. */
    fun onRemoved(id: MediaId): MediaId? {
        val (next, neighbour) = window.remove(id)
        window = next
        if (currentId == id) {
            currentId = neighbour
            if (neighbour != null) {
                onSettled(neighbour)
                observeFavourite(neighbour)
            } else missing = true
        }
        onItemGone?.invoke(id)
        return neighbour
    }

    private suspend fun refreshCurrent() {
        val id = currentId ?: return
        val fresh = media.item(id)
        if (currentId != id) return
        if (fresh == null) {
            onRemoved(id)
            onNotice(ViewerNotice(NoticeKind.RemovedElsewhere))
        } else {
            val updated = window.update(fresh)
            if (updated !== window) window = updated
        }
    }

    private fun observeFavourite(id: MediaId) {
        favouriteJob?.cancel()
        favouriteJob = scope.launch {
            favorites.observeIsFavorite(id).distinctUntilChanged().collect { fav ->
                // A write in flight owns the heart until it lands.
                if (currentId == id && favouriteWrite?.isActive != true) favourite = fav
            }
        }
    }

    private fun loadMore(index: Int) {
        val w = window
        if (w.size == 0) return
        if (w.needsBefore(index) && beforeJob?.isActive != true) {
            val first = w.items.first().id
            beforeJob = scope.launch {
                val newer =
                    media.neighbours(origin, first, ViewerDirection.Before, ViewerWindow.PAGE_SIZE)
                window = window.prepend(newer, ViewerWindow.PAGE_SIZE)
            }
        }
        if (w.needsAfter(index) && afterJob?.isActive != true) {
            val last = w.items.last().id
            afterJob = scope.launch {
                val older =
                    media.neighbours(origin, last, ViewerDirection.After, ViewerWindow.PAGE_SIZE)
                window = window.append(older, ViewerWindow.PAGE_SIZE)
            }
        }
    }
}
