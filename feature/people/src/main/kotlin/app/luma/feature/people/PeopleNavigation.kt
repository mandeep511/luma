package app.luma.feature.people

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import app.luma.core.common.Outcome
import app.luma.core.data.action.PhotoActionOutcome
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken
import app.luma.designsystem.component.LumaConsentEffect
import app.luma.designsystem.component.LumaConsentRequest
import app.luma.designsystem.component.LumaPhotoFeedback
import app.luma.designsystem.component.LumaPhotoFeedbackEffect
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.photo.PhotoActionMessage
import app.luma.designsystem.photo.photoActionErrorText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.model.MessageKind
import app.luma.feature.people.model.PeopleMessage
import app.luma.feature.people.ui.ChooseMeContent
import app.luma.feature.people.ui.DetailActions
import app.luma.feature.people.ui.PeopleMessagesEffect
import app.luma.feature.people.ui.PeopleRootContent
import app.luma.feature.people.ui.PersonDetailPane
import app.luma.feature.people.ui.PersonMediaActions
import app.luma.feature.people.ui.ReviewCommands
import app.luma.feature.people.ui.ReviewContent
import app.luma.feature.people.ui.RootActions
import app.luma.feature.people.ui.TagFaceContent
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Navigation 3 keys. Ids are raw longs so the keys stay trivially serializable. */
@Serializable data object PeopleRoute : NavKey

/** One person's page (deep links; the People root can also show it in place). */
@Serializable data class PersonRoute(val personId: Long) : NavKey

/** Review matches; [personId] [ALL_PEOPLE] reviews everyone's queue. */
@Serializable
data class PeopleReviewRoute(val personId: Long = ALL_PEOPLE) : NavKey {
    companion object {
        const val ALL_PEOPLE: Long = -1L
    }
}

/** "Which one is you?" (Wardrobe setup "Choose who you are", People options). */
@Serializable data object PeopleChooseMeRoute : NavKey

/** Manual tag of a face the detector missed, in one photo (Viewer details, "Name a face"). */
@Serializable data class PeopleTagRoute(val mediaId: Long) : NavKey

/** In-place pages of [PeopleScreen] when the host doesn't route them. */
private sealed interface Page {
    data class Person(val id: Long) : Page

    data class Review(val personId: Long) : Page

    data object ChooseMe : Page
}

private val PageStackSaver: Saver<List<Page>, LongArray> =
    Saver(
        save = { pages ->
            LongArray(pages.size * 2).also { out ->
                pages.forEachIndexed { i, p ->
                    out[i * 2] =
                        when (p) {
                            is Page.Person -> 0L
                            is Page.Review -> 1L
                            Page.ChooseMe -> 2L
                        }
                    out[i * 2 + 1] =
                        when (p) {
                            is Page.Person -> p.id
                            is Page.Review -> p.personId
                            Page.ChooseMe -> 0L
                        }
                }
            }
        },
        restore = { a ->
            (0 until a.size / 2).map { i ->
                when (a[i * 2]) {
                    0L -> Page.Person(a[i * 2 + 1])
                    1L -> Page.Review(a[i * 2 + 1])
                    else -> Page.ChooseMe
                }
            }
        },
    )

/**
 * People: conservative, editable face groups (spec 07/08). Child task screen (no root dock).
 *
 * By default the person page, review and "This is me" open in place on a small internal stack that
 * shares one ViewModel and one snackbar host, so Undo survives moving between them. Pass a callback
 * to route a page through `:app`'s back stack instead (see README "Wiring"). At Expanded width (and
 * not Compact height) it is list-detail: covers 320/400dp, a divider, then the person page.
 */
@Composable
fun PeopleScreen(
    onOpenMedia: (MediaId, PersonId) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onOpenPerson: ((PersonId) -> Unit)? = null,
    onOpenReview: ((PersonId?) -> Unit)? = null,
    onChooseMe: (() -> Unit)? = null,
    onNameAFace: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    /** Nearby photos are display-only; hosts open them as single items, not a person pager. */
    onOpenNearbyMedia: ((MediaId, PersonId) -> Unit)? = null,
    /** The first-use Locked explainer; the move runs only after it completes. */
    beforeMoveToLocked: ((move: () -> Unit) -> Unit)? = null,
    viewModel: PeopleViewModel = metroViewModel(),
) {
    val vm = viewModel
    val mediaActions = personMediaActions(vm, beforeMoveToLocked)
    var stack by rememberSaveable(stateSaver = PageStackSaver) { mutableStateOf(emptyList<Page>()) }
    var selectedId by rememberSaveable { mutableStateOf(NO_SELECTION) }
    val holder = rememberSaveableStateHolder()
    val push: (Page) -> Unit = { stack = stack + it }
    val pop: () -> Unit = { stack = stack.dropLast(1) }
    BackHandler(enabled = stack.isNotEmpty()) { pop() }

    PeopleHost(vm, modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val listDetail = maxWidth >= EXPANDED_WIDTH && maxHeight >= COMPACT_HEIGHT
            val listWidth = if (maxWidth >= LARGE_WIDTH) 400.dp else 320.dp
            // Rotating into list-detail folds an open person page into the detail pane.
            LaunchedEffect(listDetail) {
                val top = stack.lastOrNull()
                if (listDetail && top is Page.Person) {
                    selectedId = top.id
                    stack = stack.dropLast(1)
                }
            }
            val openPerson: (Long) -> Unit = { id ->
                when {
                    listDetail -> selectedId = id
                    onOpenPerson != null -> onOpenPerson(PersonId(id))
                    else -> push(Page.Person(id))
                }
            }
            val openReview: (Long) -> Unit = { id ->
                if (onOpenReview != null)
                    onOpenReview(if (id == PeopleReviewRoute.ALL_PEOPLE) null else PersonId(id))
                else push(Page.Review(id))
            }
            val rootActions =
                remember(
                    vm,
                    onBack,
                    onOpenPerson,
                    onOpenReview,
                    onChooseMe,
                    onNameAFace,
                    onOpenSettings,
                    listDetail,
                ) {
                    RootActions(
                        onBack = onBack,
                        onOpenPerson = { openPerson(it.key) },
                        onReview = { openReview(PeopleReviewRoute.ALL_PEOPLE) },
                        onTurnOn = { vm.root.turnOn() },
                        onNotNow = {
                            // Await the consent write: popping the entry cancels its scope, and
                            // the gate would reappear on the next launch.
                            if (vm.root.notNowAwait()) onBack?.invoke()
                        },
                        onNameAFace = onNameAFace,
                        onOpenSettings = onOpenSettings,
                        onMerge = { from, into -> vm.root.merge(from, into) },
                        onHide = { vm.root.hide(it) },
                        onUnhide = { vm.root.unhide(it) },
                        onChooseMe = { onChooseMe?.invoke() ?: push(Page.ChooseMe) },
                        onPause = { vm.root.pauseGrouping() },
                        onResume = { vm.root.resumeGrouping() },
                        onTurnOff = { vm.root.turnOff(it) },
                        onToggleNearby = { vm.root.setNearby(it) },
                        onSetFolderIndexed = { id, indexed ->
                            vm.root.setFolderIndexed(id, indexed)
                        },
                    )
                }

            val top = stack.lastOrNull()
            // The in-place person/review pages replace the root in one composition slot. A
            // SaveableStateHolder keeps the root's saveable state (LazyGridState scroll, search
            // query, hidden filter, selection) alive across the push/pop, rotation and process
            // death, exactly like a navigation entry would. Without it the grid restarts at row 0
            // every time a person page closes.
            holder.SaveableStateProvider(
                when (top) {
                    is Page.Person -> "person:${top.id}"
                    is Page.Review -> "review:${top.personId}"
                    Page.ChooseMe -> "choose-me"
                    null -> if (listDetail) "root-list-detail" else "root"
                }
            ) {
                when (top) {
                    is Page.Review -> ReviewPane(vm, top.personId, onBack = pop)
                    Page.ChooseMe -> ChooseMePane(vm, onDone = pop)
                    is Page.Person ->
                        PersonPane(
                            vm,
                            top.id,
                            DetailActions(
                                onBack = pop,
                                onOpenMedia = { media -> onOpenMedia(media, PersonId(top.id)) },
                                onOpenNearby = { media ->
                                    (onOpenNearbyMedia ?: onOpenMedia)(media, PersonId(top.id))
                                },
                                onReview = { openReview(top.id) },
                                onGone = pop,
                            ),
                            mediaActions,
                        )
                    null ->
                        if (listDetail) {
                            val list by vm.root.list.collectAsStateWithLifecycle()
                            // Default selection is the first person; a selection the user made is
                            // never replaced by another person just because the list changed (a
                            // merge, a hide or a refresh). If that person is gone, the page reports
                            // it and clears the selection; substituting list.first would open
                            // someone else.
                            val fallback = list.people.firstOrNull()?.key ?: NO_SELECTION
                            val shown = if (selectedId != NO_SELECTION) selectedId else fallback
                            Row(Modifier.fillMaxSize()) {
                                RootPane(
                                    vm,
                                    rootActions,
                                    Modifier.width(listWidth).fillMaxHeight(),
                                    selectedId = shown,
                                )
                                Box(
                                    Modifier.width(1.dp)
                                        .fillMaxHeight()
                                        .background(LumaTheme.colors.divider)
                                )
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    if (shown != NO_SELECTION) {
                                        PersonPane(
                                            vm,
                                            shown,
                                            DetailActions(
                                                onBack = null,
                                                onOpenMedia = { media ->
                                                    onOpenMedia(media, PersonId(shown))
                                                },
                                                onOpenNearby = { media ->
                                                    (onOpenNearbyMedia ?: onOpenMedia)(
                                                        media,
                                                        PersonId(shown),
                                                    )
                                                },
                                                onReview = { openReview(shown) },
                                                onGone = { selectedId = NO_SELECTION },
                                            ),
                                            mediaActions,
                                        )
                                    }
                                }
                            }
                        } else {
                            RootPane(vm, rootActions, Modifier.fillMaxSize(), selectedId = null)
                        }
                }
            }
        }
    }
}

/** A person page as its own destination ([PersonRoute]). */
@Composable
fun PersonScreen(
    personId: PersonId,
    onBack: () -> Unit,
    onOpenMedia: (MediaId, PersonId) -> Unit,
    modifier: Modifier = Modifier,
    onOpenReview: ((PersonId) -> Unit)? = null,
    /** Nearby photos are display-only; open them as single items, not a person pager. */
    onOpenNearbyMedia: ((MediaId, PersonId) -> Unit)? = null,
    /** The first-use Locked explainer; the move runs only after it completes. */
    beforeMoveToLocked: ((move: () -> Unit) -> Unit)? = null,
    /** Collage from an explicit 2–9 photo selection on this page; null hides the action. */
    onCreateCollage: ((List<Long>) -> Unit)? = null,
    viewModel: PeopleViewModel = metroViewModel(),
) {
    val vm = viewModel
    val mediaActions = personMediaActions(vm, beforeMoveToLocked)
    var reviewing by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = reviewing) { reviewing = false }
    PeopleHost(viewModel, modifier) {
        if (reviewing) {
            ReviewPane(viewModel, personId.value, onBack = { reviewing = false })
        } else {
            PersonPane(
                viewModel,
                personId.value,
                DetailActions(
                    onBack = onBack,
                    onOpenMedia = { media -> onOpenMedia(media, personId) },
                    onOpenNearby = { media ->
                        (onOpenNearbyMedia ?: onOpenMedia)(media, personId)
                    },
                    onReview = { onOpenReview?.invoke(personId) ?: run { reviewing = true } },
                    onGone = onBack,
                    onCreateCollage = onCreateCollage,
                ),
                mediaActions,
            )
        }
    }
}

/** Review matches as its own destination ([PeopleReviewRoute]); null [personId] = everyone. */
@Composable
fun PeopleReviewScreen(
    personId: PersonId?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PeopleViewModel = metroViewModel(),
) {
    PeopleHost(viewModel, modifier) {
        ReviewPane(viewModel, personId?.value ?: PeopleReviewRoute.ALL_PEOPLE, onBack)
    }
}

/** "Which one is you?" ([PeopleChooseMeRoute]). [onDone] after a choice or back. */
@Composable
fun ChooseMeScreen(
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PeopleViewModel = metroViewModel(),
) {
    PeopleHost(viewModel, modifier) { ChooseMePane(viewModel, onDone) }
}

/** Manual face tag in one photo ([PeopleTagRoute]). [onDone] after tagging or back. */
@Composable
fun TagFaceScreen(
    mediaId: MediaId,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PeopleViewModel = metroViewModel(),
) {
    PeopleHost(
        viewModel,
        modifier,
        // Stay on the photo until the "Tagged" snackbar has had its window, so its Undo is real:
        // popping with the write completed used to throw the token away.
        onMessageClosed = { message ->
            if (message.kind == MessageKind.Tagged) onDone()
        },
    ) {
        var uri by remember(mediaId) { mutableStateOf<String?>(null) }
        var resolved by remember(mediaId) { mutableStateOf(false) }
        LaunchedEffect(mediaId) {
            uri = viewModel.mediaUri(mediaId)
            resolved = true
        }
        val list by viewModel.root.list.collectAsStateWithLifecycle()
        TagFaceContent(
            uri = uri,
            uriResolved = resolved,
            people = list.people,
            images = viewModel.faces,
            onTag = { box, person -> viewModel.tagNow(mediaId, box, person) },
            onTagNewPerson = { box, name -> viewModel.tagNewPersonNow(mediaId, box, name) },
            onDone = {},
            onBack = onDone,
        )
    }
}

// --- Panes ---------------------------------------------------------------------------------------

/** Canvas, content, and the snackbar host (the content never reads the current message). */
@Composable
private fun PeopleHost(
    vm: PeopleViewModel,
    modifier: Modifier,
    onMessageClosed: ((PeopleMessage) -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val host = remember { LumaSnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalContext.current.resources
    PeopleMessagesEffect(vm.commands, host, onMessageClosed)
    // The normal photo actions report through the same deck: one set of words for Share, Move to
    // Locked and Trash on every surface.
    LumaPhotoFeedbackEffect(
        feedback = remember(vm) { vm.mediaActions.outcomes.mapNotNull { it.toFeedback() } },
        snackbar = host,
        onUndo = { token, vault ->
            scope.launch {
                val outcome = if (vault) vm.undoVault(token) else vm.undoTrash(token)
                if (outcome is Outcome.Failure)
                    host.show(
                        photoActionErrorText(resources, outcome.error),
                        tone = LumaSnackbarTone.Error,
                    )
            }
        },
    )
    LumaConsentEffect(
        requests =
            remember(vm) {
                vm.mediaActions.consentRequests.map {
                    LumaConsentRequest(it.intentSender, it.ticket)
                }
            },
        onResult = vm.mediaActions::onConsent,
    )
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        content()
        LumaSnackbarHost(
            host,
            Modifier.align(Alignment.BottomCenter)
                // A toast must never hide behind the keyboard opened from a sheet or search.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(bottom = 4.dp),
        )
    }
}

@Composable
private fun RootPane(
    vm: PeopleViewModel,
    actions: RootActions,
    modifier: Modifier,
    selectedId: Long?,
) {
    val consent by vm.root.consent.collectAsStateWithLifecycle()
    val list by vm.root.list.collectAsStateWithLifecycle()
    val reviewCount by vm.root.reviewCount.collectAsStateWithLifecycle()
    val nearbyEnabled = vm.root.nearbyEnabled.collectAsStateWithLifecycle()
    val scope by vm.root.indexScope.collectAsStateWithLifecycle()
    // Passed as State and read only in the status line's leaves.
    val progress = vm.root.progress.collectAsStateWithLifecycle()
    val stages = vm.root.stages.collectAsStateWithLifecycle()
    PeopleRootContent(
        consent = consent,
        list = list,
        reviewCount = reviewCount,
        nearbyEnabled = nearbyEnabled,
        progress = progress,
        stages = stages,
        images = vm.faces,
        actions = actions,
        modifier = modifier,
        selectedId = selectedId,
        indexScope = scope,
    )
}

@Composable
private fun PersonPane(
    vm: PeopleViewModel,
    id: Long,
    actions: DetailActions,
    media: PersonMediaActions,
) {
    val model = remember(vm, id) { vm.detail(PersonId(id)) }
    PersonDetailPane(model, vm.faces, vm.thumbnails, actions, media = media)
}

/** The page's normal actions, with the host's Locked first-use gate kept where it belongs. */
@Composable
private fun personMediaActions(
    vm: PeopleViewModel,
    beforeMoveToLocked: ((move: () -> Unit) -> Unit)?,
): PersonMediaActions =
    remember(vm, beforeMoveToLocked) {
        PersonMediaActions(
            shareFacts = vm::shareFacts,
            shareUris = vm::shareUris,
            trash = vm.mediaActions::trash,
            moveToLocked = { ids ->
                val move = { vm.mediaActions.moveToLocked(ids) }
                beforeMoveToLocked?.invoke(move) ?: move()
            },
        )
    }

/** The runner's outcome in the design system's one feedback shape. */
private fun PhotoActionOutcome.toFeedback(): LumaPhotoFeedback? =
    when (this) {
        is PhotoActionOutcome.Trashed ->
            LumaPhotoFeedback(PhotoActionMessage.Trashed, count, undo)
        is PhotoActionOutcome.MovedToLocked ->
            when {
                moved == 0 && skippedVideos > 0 ->
                    LumaPhotoFeedback(PhotoActionMessage.VideosNotMoved)
                moved == 0 -> LumaPhotoFeedback(PhotoActionMessage.NothingMoved)
                else ->
                    LumaPhotoFeedback(
                        PhotoActionMessage.MovedToLocked,
                        moved,
                        undo,
                        undoIsVault = true,
                    )
            }
        is PhotoActionOutcome.MovedOutOfLocked ->
            if (moved == 0) LumaPhotoFeedback(PhotoActionMessage.NothingMoved)
            else LumaPhotoFeedback(PhotoActionMessage.MovedOutOfLocked, moved)
        is PhotoActionOutcome.DeletedFromLocked ->
            if (deleted == 0) LumaPhotoFeedback(PhotoActionMessage.NothingMoved)
            else LumaPhotoFeedback(PhotoActionMessage.DeletedFromLocked, deleted)
        PhotoActionOutcome.Declined -> LumaPhotoFeedback(PhotoActionMessage.NothingChanged)
        is PhotoActionOutcome.MoveFailed -> LumaPhotoFeedback(error = error)
        is PhotoActionOutcome.Failed -> LumaPhotoFeedback(error = error)
        is PhotoActionOutcome.NeedsConsent -> null
    }

@Composable
private fun ReviewPane(vm: PeopleViewModel, personId: Long, onBack: () -> Unit) {
    // Keyed like the person pane: a new review scope must never render the previous queue's item
    // while its own flow starts.
    key(personId) {
        ReviewPaneContent(vm, personId, onBack)
    }
}

@Composable
private fun ReviewPaneContent(vm: PeopleViewModel, personId: Long, onBack: () -> Unit) {
    val model =
        remember(vm, personId) {
            vm.review(if (personId == PeopleReviewRoute.ALL_PEOPLE) null else PersonId(personId))
        }
    val state by model.state.collectAsStateWithLifecycle()
    val people by model.people.collectAsStateWithLifecycle()
    val commands =
        remember(model) {
            ReviewCommands(
                confirm = model::confirm,
                skip = model::skip,
                notThisPerson = model::notThisPerson,
                stranger = model::stranger,
                notAFace = model::notAFace,
                moveTo = model::moveTo,
                moveToNewPerson = model::moveToNewPerson,
                reviewSkipped = { model.reviewSkipped() },
            )
        }
    ReviewContent(state, people, vm.faces, commands, onBack)
}

@Composable
private fun ChooseMePane(vm: PeopleViewModel, onDone: () -> Unit) {
    val consent by vm.root.consent.collectAsStateWithLifecycle()
    val list by vm.root.list.collectAsStateWithLifecycle()
    val done by rememberUpdatedState(onDone)
    ChooseMeContent(
        consent = consent,
        list = list,
        images = vm.faces,
        onChoose = {
            vm.root.chooseMe(it)
            done()
        },
        onTurnOn = { vm.root.turnOn() },
        onBack = onDone,
    )
}

private const val NO_SELECTION = Long.MIN_VALUE
private val EXPANDED_WIDTH: Dp = 840.dp
private val LARGE_WIDTH: Dp = 1200.dp
private val COMPACT_HEIGHT: Dp = 480.dp
